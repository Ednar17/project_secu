import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * la charge à plusieurs serveurs sur une base (docs\complexite.md, CH10 à CH16). Chaque serveur
 * est un vrai processus, la ligne de commande de Serveur sur le module d'exemples/unisson/critiques.lg ; les
 * clients sont ici. Lancé par `mesures.ps1 -Serveurs`, sur la base jetable (50 connexions, 47 pour les rôles
 * d'essai) ; passe.ps1 ne le joue pas.
 *
 * Chaque client tient le registre de ce que le serveur lui a dit : une création rendue 200 existe, une suppression rendue 200
 * n'existe plus, un 503 n'a rien fait ; tout autre écart (aucune réponse, un autre code) laisse la ligne incertaine. À la fin de
 * chaque scénario, la base est comparée au registre, ligne par ligne. Les seuils sont écrits avant la première mesure. Rend 1 si un seuil
 * est dépassé.
 */
final class ChargeServeurs {

    private ChargeServeurs() {
    }

    private static final int SERVEURS = 3;
    private static final int CLIENTS = 24;
    private static final int COMPTES = 240;
    private static final int OEUVRES = 500;
    private static final int REQUETES = 6_000;
    private static final int REQUETES_SANS_PLACE = 2_000;

    /** CH10, CH14 : un refus propre (503) de plus d'une requête sur cent est un défaut quand les places suffisent. */
    static final double REFUS_ADMIS = 0.01;
    /** Une réponse, même un refus, vient avant ce temps (l'échéance d'une requête est de 8 s). */
    static final long REPONSE_MS = 9_000;
    /** CH13 : les places rendues, les trois serveurs servent de nouveau avant ce temps. */
    static final long RETOUR_MS = 15_000;

    private static final String WEB = "dv_mes_web";
    private static final String CLE = "dv_mes_cle";
    private static final String TENUE = "dv_mes_tenue";
    private static final String MDP = "un mot de passe de charge assez long";
    private static final String TEXTE = "Une critique de charge, assez longue pour la regle. ".repeat(5);

    private static int port;
    private static String base;
    private static Path module;
    private static Path travail;
    private static String manifeste;
    private static String regles;
    private static int tas;
    private static Connection adm;
    private static int depasses;
    private static int lances;
    private static final List<Process> PROCESSUS = new ArrayList<>();

    private static void juger(String nom, boolean tenu, String dit) {
        depasses += tenu ? 0 : 1;
        System.out.println((tenu ? "TENU    " : "DEPASSE ") + nom + " : " + Hote.texte(dit));
    }

    // ------------------------------------------------------------------ les serveurs

    private record Lance(Process processus, Path sortie, int port) {
        String dit() throws IOException {
            return Files.readString(sortie, StandardCharsets.UTF_8);
        }
    }

    /** Un serveur de plus, dans son processus ; son port, ou 0 s'il a refusé de démarrer. */
    private static Lance lancer() throws Exception {
        Path sortie = travail.resolve("serveur-" + ++lances + ".txt");
        Process p = new ProcessBuilder(Jetable.avec(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx" + tas + "m", "-cp",
                System.getProperty("java.class.path"), "Serveur", module.toString(), "--empreinte-du-manifeste", manifeste, "--port",
                "0", "--port-de-la-base", "" + port, "--base", base, "--role", WEB, "--role-du-badge", CLE, "--role-de-l-etat", TENUE,
                "--empreinte-des-regles", regles, "--plusieurs-serveurs", "--inscriptions")).redirectErrorStream(true)
                .redirectOutput(sortie.toFile()).start();
        PROCESSUS.add(p);
        Pattern sert = Pattern.compile("SERT : http://127\\.0\\.0\\.1:([0-9]+)/");
        for (int k = 0; k < 600; k++) {
            Matcher m = sert.matcher(Files.readString(sortie, StandardCharsets.UTF_8));
            if (m.find()) {
                return new Lance(p, sortie, Integer.parseInt(m.group(1)));
            }
            if (!p.isAlive()) {
                break;
            }
            Thread.sleep(50);
        }
        return new Lance(p, sortie, 0);
    }

    private static List<Lance> lancerTous(int n) throws Exception {
        List<Lance> l = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            Lance s = lancer();
            if (s.port() == 0) {
                throw new IllegalStateException("un serveur ne demarre pas : " + s.dit());
            }
            l.add(s);
        }
        return l;
    }

    private static void arreter(List<Lance> l) throws Exception {
        for (Lance s : l) {
            s.processus().destroyForcibly();
            s.processus().waitFor(10, TimeUnit.SECONDS);
        }
        // Les connexions d'un processus tué se ferment du côté de la base : attendues, pour ne pas fausser le scénario suivant.
        for (int k = 0; k < 200 && connexions() != 0; k++) {
            Thread.sleep(50);
        }
    }

    private static int connexions() throws SQLException {
        return Integer.parseInt(Mesures.une(adm, "SELECT count(*)::text FROM pg_stat_activity WHERE usename IN ('" + WEB + "', '" + CLE
                + "', '" + TENUE + "')"));
    }

    // ------------------------------------------------------------------ une requête

    /** `code` : 0 si aucune réponse n'est venue (connexion refusée ou coupée). */
    private record Reponse(int code, String corps, long us) {
    }

    private static Reponse demander(int p, String ligne, Compte c, String corps) {
        long t = System.nanoTime();
        byte[] octets = corps.getBytes(StandardCharsets.UTF_8);
        byte[] tete = Mesures.tete(p, ligne, c == null ? null : c.session, c == null ? null : c.jeton, octets.length)
                .getBytes(StandardCharsets.ISO_8859_1);
        byte[] tout = Arrays.copyOf(tete, tete.length + octets.length);
        System.arraycopy(octets, 0, tout, tete.length, octets.length);
        int code = 0;
        String lu = "";
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), p), 10_000);
            s.setSoTimeout(30_000);
            s.getOutputStream().write(tout);
            String r = new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int fin = r.indexOf("\r\n\r\n");
            if (r.startsWith("HTTP/1.1 ") && fin > 0) {
                code = Integer.parseInt(r.substring(9, 12));
                lu = r.substring(fin + 4);
            }
        } catch (IOException e) {
            code = 0;
        }
        return new Reponse(code, lu, (System.nanoTime() - t) / 1000);
    }

    private static String oeuvre(int n) {
        return String.format("00000000-0000-8000-8000-%012d", n);
    }

    private static String critique(int oeuvre) {
        return "{\"oeuvre\":\"" + oeuvre(oeuvre) + "\",\"saison\":0,\"note\":" + (1 + oeuvre % 10) + ",\"scenario\":7,\"interpretation\":0,"
                + "\"image_son\":0,\"rythme\":5,\"pour\":\"une belle image\",\"contre\":\"\",\"texte\":\"" + TEXTE + "\",\"divulgache\":false}";
    }

    // ------------------------------------------------------------------ le registre

    /** Un compte, à un seul client à la fois ; ce que les serveurs lui ont dit de ses critiques. */
    private static final class Compte {
        final String id;
        final String session;
        final String jeton;
        /** L'œuvre, puis la clé rendue. */
        final Map<Integer, String> ecrites = new HashMap<>();
        final Set<Integer> incertaines = new HashSet<>();

        Compte(String id, Sessions.Ouverture o) {
            this.id = id;
            this.session = o.session();
            this.jeton = o.jeton();
        }
    }

    private static final Pattern ID = Pattern.compile("\\{\"id\":\"([0-9a-f-]{36})\"");

    private static Set<String> cles(String page) {
        Set<String> s = new HashSet<>();
        for (Matcher m = ID.matcher(page); m.find();) {
            s.add(m.group(1));
        }
        return s;
    }

    /** Ce qu'une charge a vu : les codes, les durées, et les pages qui contredisent le registre. */
    private static final class Vu {
        final Map<Integer, Integer> codes = new TreeMap<>();
        final List<Long> durees = new ArrayList<>();
        final List<String> fautes = new ArrayList<>();
        double secondes;

        synchronized void ajouter(Reponse r, String faute) {
            codes.merge(r.code(), 1, Integer::sum);
            durees.add(r.us());
            if (faute != null) {
                fautes.add(faute);
            }
        }

        int de(int code) {
            return codes.getOrDefault(code, 0);
        }

        boolean seulement(Integer... admis) {
            return Arrays.asList(admis).containsAll(codes.keySet());
        }

        long centile(int c) {
            List<Long> l = new ArrayList<>(durees);
            l.sort(null);
            return l.get(Math.min(l.size() - 1, l.size() * c / 100));
        }

        long pire() {
            return centile(100) / 1000;
        }

        String dire() {
            return String.format(java.util.Locale.ROOT, "%d requetes, codes %s, %.0f par seconde, mediane %.1f ms, 95e centile %.1f ms, 99e"
                    + " %.1f ms, pire %d ms ; pages contraires au registre : %s", durees.size(), codes, durees.size() / secondes,
                    centile(50) / 1000.0, centile(95) / 1000.0, centile(99) / 1000.0, pire(), fautes.size() > 3 ? fautes.size() + ", "
                    + fautes.subList(0, 3) : fautes);
        }
    }

    /** Une requête du mélange : 35 % les critiques d'une œuvre, 35 % les siennes, 20 % une création, 10 % une suppression. */
    private static void uneRequete(Random h, List<Lance> serveurs, Compte c, Vu vu) {
        int p = serveurs.get(h.nextInt(serveurs.size())).port();
        int de = h.nextInt(100);
        if (de < 35) {
            vu.ajouter(demander(p, "GET /oeuvres/" + oeuvre(1 + h.nextInt(OEUVRES)) + "/critiques", null, ""), null);
        } else if (de < 70) {
            Reponse r = demander(p, "GET /moi/critiques", c, "");
            // Ses propres écritures, faites par n'importe quel serveur, sont dans la page de n'importe quel autre.
            boolean juste = r.code() != 200 || !c.incertaines.isEmpty() || cles(r.corps()).equals(new HashSet<>(c.ecrites.values()));
            vu.ajouter(r, juste ? null : "attendu " + c.ecrites.values() + ", lu " + cles(r.corps()));
        } else if (de < 90 && c.ecrites.size() < 15) {
            int o = 1 + h.nextInt(OEUVRES);
            while (c.ecrites.containsKey(o) || c.incertaines.contains(o)) {
                o = 1 + h.nextInt(OEUVRES);
            }
            Reponse r = demander(p, "POST /critiques", c, critique(o));
            vu.ajouter(r, null);
            if (r.code() == 200) {
                c.ecrites.put(o, r.corps().replace("\"", ""));
            } else if (r.code() != 503) {
                c.incertaines.add(o);
            }
        } else if (!c.ecrites.isEmpty()) {
            int o = c.ecrites.keySet().iterator().next();
            Reponse r = demander(p, "DELETE /critiques/" + c.ecrites.get(o), c, "");
            vu.ajouter(r, null);
            if (r.code() == 200) {
                c.ecrites.remove(o);
            } else if (r.code() != 503) {
                c.ecrites.remove(o);
                c.incertaines.add(o);
            }
        }
    }

    private static Vu melange(List<Lance> serveurs, List<Compte> comptes, int clients, int total, long graine, Runnable auTiers)
            throws Exception {
        Vu vu = new Vu();
        AtomicInteger suivant = new AtomicInteger();
        Thread[] f = new Thread[clients];
        List<Throwable> casses = new ArrayList<>();
        long t = System.nanoTime();
        for (int k = 0; k < clients; k++) {
            int moi = k;
            f[k] = new Thread(() -> {
                Random h = new Random(graine * 1_000 + moi);
                try {
                    for (int n = suivant.getAndIncrement(); n < total; n = suivant.getAndIncrement()) {
                        if (n == total / 3 && auTiers != null) {
                            auTiers.run();
                        }
                        // Les comptes de ce client, à lui seul : son registre n'a pas de verrou.
                        int rang = h.nextInt(comptes.size() / clients) * clients + moi;
                        uneRequete(h, serveurs, comptes.get(rang), vu);
                    }
                } catch (RuntimeException | Error e) {
                    synchronized (casses) {
                        casses.add(e);
                    }
                }
            }, "client-" + k);
            f[k].start();
        }
        for (Thread x : f) {
            x.join();
        }
        vu.secondes = (System.nanoTime() - t) / 1e9;
        if (!casses.isEmpty()) {
            throw new IllegalStateException("un client s'est arrete", casses.get(0));
        }
        return vu;
    }

    /** La base contre le registre : {perdues, en trop, incertaines restées, incertaines absentes}. */
    private static int[] comparer(List<Compte> comptes) throws SQLException {
        Map<String, Map<Integer, String>> lues = new HashMap<>();
        try (Statement s = adm.createStatement(); ResultSet r = s.executeQuery("SELECT \"auteur\"::text, right(\"oeuvre\"::text, 12),"
                + " \"id\"::text FROM public.\"Critique\"")) {
            while (r.next()) {
                lues.computeIfAbsent(r.getString(1), k -> new HashMap<>()).put(Integer.parseInt(r.getString(2)), r.getString(3));
            }
        }
        int[] n = new int[4];
        for (Compte c : comptes) {
            Map<Integer, String> siennes = lues.getOrDefault(c.id, new HashMap<>());
            lues.remove(c.id);
            for (Map.Entry<Integer, String> e : c.ecrites.entrySet()) {
                n[0] += e.getValue().equals(siennes.remove(e.getKey())) ? 0 : 1;
            }
            for (int o : c.incertaines) {
                n[siennes.remove(o) != null ? 2 : 3]++;
            }
            n[1] += siennes.size();
        }
        for (Map<Integer, String> autres : lues.values()) {
            n[1] += autres.size();
        }
        return n;
    }

    private static String dire(int[] n) {
        return "critiques perdues " + n[0] + ", en trop " + n[1] + " ; sans reponse nette, faites " + n[2] + ", pas faites " + n[3];
    }

    private static boolean exact(int[] n) {
        return n[0] == 0 && n[1] == 0;
    }

    private static boolean tousVivants(List<Lance> l) {
        return l.stream().allMatch(s -> s.processus().isAlive());
    }

    // ------------------------------------------------------------------ les scénarios

    public static void main(String[] args) throws Exception {
        port = Integer.parseInt(args[0]);
        Mesures.port = port;
        module = Path.of(args[1]).toAbsolutePath().normalize();
        base = args[2];
        travail = Path.of(args[4]).toAbsolutePath().normalize();
        manifeste = Hote.sha256(Files.readAllBytes(module.resolve("manifeste.txt")));
        Thread fin = new Thread(() -> PROCESSUS.forEach(Process::destroyForcibly));
        Runtime.getRuntime().addShutdownHook(fin);
        try {
            adm = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + base + "?sslmode=disable&user=postgres");
            regles = empreinteDesRegles(args[3]);
            List<Compte> comptes = preparer();
            List<Lance> trois = lancerTous(SERVEURS);
            System.out.println("Java " + System.getProperty("java.version") + ", " + Runtime.getRuntime().availableProcessors()
                    + " processeurs ; " + SERVEURS + " serveurs de " + tas + " Mio de tas, chacun son processus ; " + CLIENTS + " clients ici ; "
                    + COMPTES + " comptes, " + OEUVRES + " oeuvres ; places de la base : " + Mesures.une(adm, "SELECT"
                    + " (current_setting('max_connections')::int - current_setting('superuser_reserved_connections')::int)::text"));
            // Les premiers comptes servent à CH11 et CH12, qui les remplissent ; le mélange a les autres, 20 critiques au plus chacun.
            List<Compte> meles = comptes.subList(CLIENTS, COMPTES);
            melanges(trois, meles);
            uneSeule(trois, comptes.get(0), comptes.get(1), comptes.get(3));
            quota(trois, comptes.get(2));
            inscriptions(trois);
            arreter(trois);
            sansPlace(comptes, meles);
            unServeurTue(comptes, meles);
        } finally {
            PROCESSUS.forEach(Process::destroyForcibly);
            for (Process p : PROCESSUS) {
                p.waitFor(10, TimeUnit.SECONDS);
            }
            if (adm != null) {
                adm.close();
            }
        }
        System.out.println(depasses == 0 ? "PROTOCOLE TENU" : "PROTOCOLE DEPASSE : " + depasses + " seuil(s)");
        System.exit(depasses == 0 ? 0 : 1);
    }

    /** L'empreinte des règles, comme un administrateur la prend : `Hote regles` sur une base vide. */
    private static String empreinteDesRegles(String vide) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        PrintStream s = new PrintStream(o, true, StandardCharsets.UTF_8);
        Hote.executer(Jetable.avec("regles", module.toString(), "--port", "" + port, "--base", vide, "--role", "postgres",
            "--empreinte-du-manifeste", manifeste), null, new ByteArrayInputStream(new byte[0]), s, s);
        String[] mots = o.toString(StandardCharsets.UTF_8).trim().split("\\s+");
        return mots[mots.length - 1];
    }

    private static List<Compte> preparer() throws Exception {
        Hote h = Hote.charger(module, new Hote.Options(5_000, null, manifeste));
        tas = (int) (h.tasNecessaire() * 3 / 2 + 63) / 64 * 64;
        h.ouvrirLeBadge(Jetable.configuration(port, base, CLE));
        try {
            if (!h.creerUnCompte("charge@essai.fr".getBytes(StandardCharsets.UTF_8), MDP.getBytes(StandardCharsets.UTF_8)).genre()
                    .equals("cree")) {
                throw new IllegalStateException("le compte de charge n'est pas cree");
            }
        } finally {
            h.fermerLaBase();
        }
        try (Statement s = adm.createStatement()) {
            s.execute("INSERT INTO public.\"User\"(\"id\", \"email\", \"password\") SELECT gen_random_uuid(), 'c' || k || '@essai.fr',"
                    + " u.\"password\" FROM public.\"User\" AS u, generate_series(1, " + COMPTES + ") AS k WHERE u.\"email\" ="
                    + " 'charge@essai.fr'");
            s.execute("INSERT INTO public.\"Oeuvre\"(\"id\", \"titre\", \"titre_original\", \"annee\", \"annee_fin\", \"serie\","
                    + " \"saisons\", \"duree\", \"auteurs\", \"pays\", \"genres\", \"resume\", \"wikidata\") SELECT"
                    + " ('00000000-0000-8000-8000-' || lpad(k::text, 12, '0'))::uuid, 'titre ' || k, 'original', 1999, 0, false, 0, 100,"
                    + " '', '', '', '', 'Q' || k FROM generate_series(1, " + OEUVRES + ") AS k");
            s.execute("ANALYZE");
        }
        // Les sessions par le magasin partagé, comme un serveur les ouvre après une connexion : 240 mots de passe prendraient 2 min.
        Etat e = new Etat(Jetable.configuration(port, base, TENUE), "dv_mes_app", "dv_mes_app_badge");
        List<Compte> l = new ArrayList<>();
        try {
            Sessions sessions = e.sessions(Duration.ofHours(12), Duration.ofMinutes(15), 5);
            for (int k = 1; k <= COMPTES; k++) {
                String id = Mesures.une(adm, "SELECT \"id\"::text FROM public.\"User\" WHERE \"email\" = 'c" + k + "@essai.fr'");
                l.add(new Compte(id, sessions.ouvrir(UUID.fromString(id))));
            }
        } finally {
            e.fermer();
        }
        return l;
    }

    /** CH10 : le mélange sur trois serveurs ; CH15, qui ne juge rien : le même travail, un serveur et 8 clients d'abord. */
    private static void melanges(List<Lance> trois, List<Compte> comptes) throws Exception {
        melange(trois, comptes, CLIENTS, 600, 1, null);
        Vu un = melange(trois.subList(0, 1), comptes, 8, 1_500, 2, null);
        Vu vu = melange(trois, comptes, CLIENTS, REQUETES, 3, null);
        int tenues = connexions();
        int[] n = comparer(comptes);
        juger("CH10", vu.seulement(200, 503) && vu.de(503) <= REFUS_ADMIS * vu.durees.size() && vu.fautes.isEmpty() && exact(n)
                && vu.pire() <= REPONSE_MS && tousVivants(trois), SERVEURS + " serveurs, " + CLIENTS + " clients, lectures et ecritures"
                + " melees : " + vu.dire() + " ; " + dire(n) + " ; connexions a la base : " + tenues);
        System.out.println("MESURE  CH15 : un serveur, 8 clients : " + un.dire());
    }

    /** CH11 : la même critique, demandée au même instant aux trois serveurs ; 18 par compte, le quota admettant 60 écritures. */
    private static void uneSeule(List<Lance> trois, Compte... comptes) throws Exception {
        Map<String, Integer> issues = new TreeMap<>();
        int essais = 0;
        int faux = 0;
        for (Compte c : comptes) {
            for (int o = 1; o <= 18; o++) {
                essais++;
                Reponse[] r = new Reponse[trois.size()];
                CountDownLatch depart = new CountDownLatch(1);
                Thread[] f = new Thread[r.length];
                for (int k = 0; k < r.length; k++) {
                    int moi = k;
                    String corps = critique(o);
                    f[k] = new Thread(() -> {
                        try {
                            depart.await();
                        } catch (InterruptedException e) {
                            return;
                        }
                        r[moi] = demander(trois.get(moi).port(), "POST /critiques", c, corps);
                    });
                    f[k].start();
                }
                depart.countDown();
                List<Integer> codes = new ArrayList<>();
                for (int k = 0; k < r.length; k++) {
                    f[k].join();
                    codes.add(r[k].code());
                    if (r[k].code() == 200) {
                        c.ecrites.put(o, r[k].corps().replace("\"", ""));
                    }
                }
                codes.sort(null);
                issues.merge(codes.toString(), 1, Integer::sum);
                String lignes = Mesures.une(adm, "SELECT count(*)::text FROM public.\"Critique\" WHERE \"auteur\" = '" + c.id
                        + "' AND \"oeuvre\" = '" + oeuvre(o) + "'");
                faux += lignes.equals("1") ? 0 : 1;
            }
        }
        juger("CH11", essais == 54 && faux == 0 && issues.keySet().equals(Set.of("[200, 403, 403]")), essais + " critiques, chacune"
                + " demandee aux trois serveurs au meme instant : " + issues + " ; oeuvres qui n'ont pas exactement une ligne : " + faux);
    }

    /** CH12 : cent créations d'un compte neuf de tout compteur, six clients sur les trois serveurs : le quota de l'heure, exact. */
    private static void quota(List<Lance> trois, Compte c) throws Exception {
        try (Statement s = adm.createStatement()) {
            s.execute("DELETE FROM public.\"etat$compte\" WHERE cle = '" + c.id + "'");
        }
        int libres = 100;
        List<Integer> oeuvres = new ArrayList<>();
        for (int o = 1; oeuvres.size() < libres; o++) {
            if (!c.ecrites.containsKey(o) && !c.incertaines.contains(o)) {
                oeuvres.add(o);
            }
        }
        Vu vu = new Vu();
        AtomicInteger suivant = new AtomicInteger();
        Thread[] f = new Thread[6];
        long t = System.nanoTime();
        for (int k = 0; k < f.length; k++) {
            f[k] = new Thread(() -> {
                for (int n = suivant.getAndIncrement(); n < libres; n = suivant.getAndIncrement()) {
                    Reponse r = demander(trois.get(n % trois.size()).port(), "POST /critiques", c, critique(oeuvres.get(n)));
                    vu.ajouter(r, null);
                    synchronized (c) {
                        if (r.code() == 200) {
                            c.ecrites.put(oeuvres.get(n), r.corps().replace("\"", ""));
                        }
                    }
                }
            });
            f[k].start();
        }
        for (Thread x : f) {
            x.join();
        }
        vu.secondes = (System.nanoTime() - t) / 1e9;
        juger("CH12", vu.de(200) == Hote.CREATIONS_PAR_HEURE && vu.de(429) == libres - Hote.CREATIONS_PAR_HEURE, libres
                + " creations d'un seul compte sur les trois serveurs : " + vu.dire() + " (" + Hote.CREATIONS_PAR_HEURE + " admises)");
    }

    /** CH16 : quatre inscriptions de plus que la limite, en tournant sur les trois processus. */
    private static void inscriptions(List<Lance> trois) throws Exception {
        String comptes = "SELECT count(*)::text FROM public.\"User\"";
        int avant = Integer.parseInt(Mesures.une(adm, comptes));
        Vu vu = new Vu();
        long t = System.nanoTime();
        for (int k = 0; k < Inscriptions.PAR_HEURE + 4; k++) {
            vu.ajouter(demander(trois.get(k % trois.size()).port(), "POST /badge/signup", null, "{\"email\":\"neuf" + k
                    + "@essai.fr\",\"password\":\"" + MDP + "\"}"), null);
        }
        vu.secondes = (System.nanoTime() - t) / 1e9;
        int crees = Integer.parseInt(Mesures.une(adm, comptes)) - avant;
        juger("CH16", vu.de(200) == Inscriptions.PAR_HEURE && vu.de(429) == 4 && crees == Inscriptions.PAR_HEURE, "inscriptions sur les"
                + " trois serveurs : " + vu.dire() + " ; comptes crees : " + crees + " (" + Inscriptions.PAR_HEURE + " au plus)");
    }

    /**
     * CH13 : trois serveurs neufs, puis toutes les places qui restent dans la base prises par d'autres : chacun ne garde que ce qu'il
     * a déjà ouvert, et toute ouverture de plus est refusée (53300). Un quatrième serveur refuse de démarrer. Puis les places
     * rendues : tout sert de nouveau, sans redémarrer.
     */
    private static void sansPlace(List<Compte> comptes, List<Compte> meles) throws Exception {
        List<Lance> trois = lancerTous(SERVEURS);
        int tenues = connexions();
        List<Connection> autres = new ArrayList<>();
        String refus = "aucun";
        try {
            while (autres.size() < 60) {
                autres.add(DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + base + "?sslmode=disable&user="
                        + WEB));
            }
        } catch (SQLException e) {
            refus = e.getSQLState();
        }
        Vu vu;
        Lance quatrieme;
        int[] n;
        int gardees;
        try {
            vu = melange(trois, meles, CLIENTS, REQUETES_SANS_PLACE, 4, null);
            gardees = connexions() - autres.size();
            n = comparer(comptes);
            quatrieme = lancer();
        } finally {
            for (Connection c : autres) {
                c.close();
            }
        }
        long t = System.nanoTime();
        // Revenus : 240 requêtes du mélange, à 24 clients, sans un seul 503. Une requête à la fois ne le dirait pas : elle passe
        // par la connexion restée ouverte pendant que la pause refuse encore les autres.
        int salves = 0;
        int refusees = 0;
        boolean revenus = false;
        while (!revenus && (System.nanoTime() - t) / 1_000_000 < 2 * RETOUR_MS) {
            Vu salve = melange(trois, meles, CLIENTS, 240, 100 + salves++, null);
            refusees += salve.de(503);
            revenus = salve.seulement(200);
        }
        long retour = (System.nanoTime() - t) / 1_000_000;
        Vu apres = melange(trois, meles, CLIENTS, 1_000, 5, null);
        int[] m = comparer(comptes);
        String dit = quatrieme.dit();
        juger("CH13", refus.equals("53300") && vu.seulement(200, 503) && vu.de(200) > 0 && vu.de(503) > 0 && vu.fautes.isEmpty()
                && exact(n) && vu.pire() <= REPONSE_MS && tousVivants(trois) && quatrieme.port() == 0 && dit.contains("53300"),
                "la base pleine (" + autres.size() + " places prises par d'autres, " + tenues + " tenues par les trois serveurs au depart, "
                + gardees + " a la fin ; refus " + refus + ") : " + vu.dire() + " ; " + dire(n) + " ; un quatrieme serveur : "
                + (quatrieme.port() == 0 ? dit.strip() : "DEMARRE"));
        juger("CH13b", revenus && retour <= RETOUR_MS && apres.seulement(200, 503) && apres.de(503) <= REFUS_ADMIS * apres.durees.size()
                && apres.fautes.isEmpty() && exact(m) && tousVivants(trois), "les places rendues : 240 requetes sans refus apres " + retour + " ms ("
                + RETOUR_MS + " au plus ; " + refusees + " refus propres avant) ; ensuite " + apres.dire() + " ; " + dire(m));
        arreter(trois);
    }

    /** CH14 : un des trois serveurs tué au tiers de la charge ; les deux autres continuent ; un neuf reprend les mêmes sessions. */
    private static void unServeurTue(List<Compte> comptes, List<Compte> meles) throws Exception {
        List<Lance> trois = lancerTous(SERVEURS);
        List<Lance> vivants = java.util.Collections.synchronizedList(new ArrayList<>(trois));
        Lance victime = trois.get(1);
        Vu vu = melange(vivants, meles, CLIENTS, REQUETES / 2, 6, () -> victime.processus().destroyForcibly());
        int sansReponse = vu.de(0);
        // Le même mélange, sur les deux qui restent et un neuf : tout doit y répondre.
        List<Lance> ensuite = new ArrayList<>(List.of(trois.get(0), trois.get(2), lancer()));
        int[] n = comparer(comptes);
        Vu apres = melange(ensuite, meles, CLIENTS, 1_500, 7, null);
        int[] m = comparer(comptes);
        juger("CH14", vu.seulement(0, 200, 503) && vu.de(503) <= REFUS_ADMIS * vu.durees.size() && sansReponse > 0 && vu.fautes.isEmpty()
                && exact(n) && apres.seulement(200, 503) && apres.de(503) <= REFUS_ADMIS * apres.durees.size() && apres.fautes.isEmpty()
                && exact(m) && tousVivants(ensuite), "un serveur tue au tiers de la charge : " + vu.dire() + " (0 : sans reponse) ; "
                + dire(n) + " ; un neuf a sa place, les memes sessions : " + apres.dire() + " ; " + dire(m));
        arreter(ensuite);
    }
}
