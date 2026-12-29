import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * la vraie base tombe, puis revient, sous deux serveurs qui écrivent. Joué par EssaisEtat, en tout dernier, sur
 * ses deux serveurs et sa base dv_etat : ces essais ARRÊTENT et redémarrent la base jetable (pg_ctl, puis son
 * demarrer.ps1). Ce que le client a reçu, ce que la base contient et ce que le journal dit sont comparés, écriture
 * par écriture.
 */
final class EssaisReprise {

    private EssaisReprise() {
    }

    interface Juge {
        void ligne(boolean ok, String id, String texte);
    }

    private static final String BASE = "dv_etat";
    private static final String WEB = "dv_etat_web";
    private static final String CLE = "dv_etat_cle";
    private static final String TENUE = "dv_etat_tenue";
    private static final String MEME = "Sec-Fetch-Site: same-origin";

    private static Juge juge;
    private static int port;
    private static Path module;
    private static String regles;
    private static Path travail;
    /** Le dossier de la base jetable (pgsql, données, demarrer.ps1), dit par la base elle-même. */
    private static Path jetable;

    static void jouer(Juge j, int portDeLaBase, Path leModule, String lesRegles, Path leTravail, int p1, int p2,
            ByteArrayOutputStream j1, ByteArrayOutputStream j2) throws Exception {
        juge = j;
        port = portDeLaBase;
        module = leModule;
        regles = lesRegles;
        travail = leTravail;
        try (Connection adm = adm()) {
            jetable = Path.of(EssaisBadgeHttp.valeur(adm, "SHOW data_directory")).getParent();
        }
        unServeurMalade(p2);
        arretBrutal(p1, p2, j1, j2);
        arretPropre();
        numeroQuiRessert();
    }

    // ------------------------------------------------------------------ outils

    private static Connection adm() throws SQLException {
        return DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + BASE + "?user=postgres&sslmode=disable");
    }

    private static String note(String titre) {
        return "{\"title\":\"" + titre + "\",\"body\":\"un corps\",\"public\":false}";
    }

    /** Le code d'une création, ou 0 si la connexion au serveur se rompt sans réponse. */
    private static int creer(int p, EssaisBadgeHttp.Qui q, String titre) throws Exception {
        try {
            return EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.poste(p, "/notes", EssaisBadgeHttp.b(note(titre)),
                    EssaisBadgeHttp.origine(p), q.cookie(), q.contre())).code();
        } catch (IOException e) {
            return 0;
        }
    }

    private static int page(int p, EssaisBadgeHttp.Qui q) throws Exception {
        return EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "GET", "/notes", MEME, q.cookie()))).code();
    }

    private static int connexion(int p, String adresse) throws Exception {
        return EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.connexion(p, EssaisBadgeHttp.corpsDe(adresse, EssaisBadgeHttp.MDP))).code();
    }

    private static int sortir(int p, EssaisBadgeHttp.Qui q) throws Exception {
        return EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "POST", "/badge/logout",
                EssaisBadgeHttp.origine(p), q.cookie(), q.contre()))).code();
    }

    private static void compteursAZero(Connection adm) throws SQLException {
        EssaisBadgeHttp.executer(adm, "DELETE FROM public.\"etat$compte\"");
    }

    /** Un programme, attendu 60 s ; ses sorties sont jetées : la base qu'il lance ne doit rien tenir de ce processus. */
    private static void programme(String... c) throws Exception {
        Process p = new ProcessBuilder(c).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!p.waitFor(60, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IllegalStateException("ne rend pas la main en 60 s : " + c[0]);
        }
        if (p.exitValue() != 0) {
            throw new IllegalStateException("code " + p.exitValue() + " : " + c[0]);
        }
    }

    /** `immediate` : aucun point de reprise, aucun adieu, comme un arrêt brutal ; `fast` : un arrêt propre. */
    private static void arreterLaBase(String mode) throws Exception {
        programme(jetable.resolve("pgsql").resolve("bin").resolve("pg_ctl.exe").toString(), "-D", jetable.resolve("donnees").toString(),
                "-m", mode, "-w", "stop");
    }

    /** Le script du projet, qui ne fait pas tourner ici le journal de la base (le contrôle 53300 de base.ps1 le relit). */
    private static void demarrerLaBase() throws Exception {
        programme("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", jetable.resolve("demarrer.ps1").toString(),
                "-Port", "" + port, "-TailleMax", "" + (1L << 50));
    }

    /** Les notes de ces titres : le nombre de lignes de chaque titre, et la clé de chaque ligne. */
    private static Map<String, List<String>> notes(Connection adm, String debut) throws SQLException {
        Map<String, List<String>> m = new TreeMap<>();
        try (PreparedStatement p = adm.prepareStatement("SELECT title, id::text FROM public.\"Note\" WHERE title LIKE ? || '%'")) {
            p.setString(1, debut);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    m.computeIfAbsent(r.getString(1), k -> new ArrayList<>()).add(r.getString(2));
                }
            }
        }
        return m;
    }

    /** Ferme une connexion morte avec la base : sa fermeture échoue, sans rien vouloir dire. */
    private static void fermerLaMorte(Connection c) {
        try {
            c.close();
        } catch (SQLException e) {
            // La base est partie avant elle.
        }
    }

    /** Un verrou sur la ligne d'un compte : toute note écrite en son nom attend au milieu de son INSERT (sa clé étrangère). */
    private static Connection tenir(String adresse) throws SQLException {
        Connection c = adm();
        c.setAutoCommit(false);
        EssaisBadgeHttp.valeur(c, "SELECT id::text FROM public.\"User\" WHERE email = ? FOR UPDATE", adresse);
        return c;
    }

    /** Attend que `n` écritures soient arrêtées sur un verrou, au milieu de leur transaction ; rend leur nombre. */
    private static int auMilieu(Connection adm, int n) throws Exception {
        int vues = 0;
        for (int k = 0; k < 200 && vues < n; k++) {
            Thread.sleep(20);
            vues = Integer.parseInt(EssaisBadgeHttp.valeur(adm, "SELECT count(*)::text FROM pg_stat_activity WHERE usename = '" + WEB
                    + "' AND wait_event_type = 'Lock' AND query LIKE 'INSERT %'"));
        }
        return vues;
    }

    private static final class Demande {
        final String titre;
        volatile int code = -1;
        volatile long ms;
        final long debut = System.nanoTime();

        Demande(String titre) {
            this.titre = titre;
        }

        void jouer(int p, EssaisBadgeHttp.Qui q) {
            try {
                code = creer(p, q, titre);
            } catch (Exception e) {
                code = -2;
            }
            ms = (System.nanoTime() - debut) / 1_000_000;
        }
    }

    private static Thread lancer(Runnable r) {
        Thread t = new Thread(r, "essai-reprise");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static List<Thread> bloquees(List<Demande> d, int n, String debut, EssaisBadgeHttp.Qui q, int... ports) {
        List<Thread> l = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            Demande x = new Demande(debut + k);
            int p = ports[k % ports.length];
            d.add(x);
            l.add(lancer(() -> x.jouer(p, q)));
        }
        return l;
    }

    // ------------------------------------------------------------------ RP01 : un serveur sur deux est malade

    /** Ce que la JVM fille a écrit, et son port une fois qu'elle sert. */
    private static int portDe(Process fille, Path sortie) throws Exception {
        Matcher m = Pattern.compile("SERT ([0-9]+)").matcher("");
        for (int k = 0; k < 600; k++) {
            m.reset(Files.readString(sortie));
            if (m.find()) {
                return Integer.parseInt(m.group(1));
            }
            if (!fille.isAlive()) {
                break;
            }
            Thread.sleep(50);
        }
        throw new IllegalStateException("la JVM fille ne sert pas : " + Files.readString(sortie));
    }

    /**
     * Le serveur qui tombera malade, dans son processus (l'état malade vaut pour tout le processus) : le même module, la même
     * base ; une Error simulée juste après le COMMIT de sa première écriture validée.
     */
    public static void main(String[] a) throws Exception {
        port = Integer.parseInt(a[0]);
        module = Path.of(a[1]);
        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(5_000, null, Hote.sha256(Files.readAllBytes(module.resolve("manifeste.txt")))));
        ouvrir(h, port, a[2]);
        h.apresLaValidation(() -> {
            throw new OutOfMemoryError("simulee par le banc, juste apres le COMMIT (RP01)");
        });
        Serveur v = Serveur.demarrer(h, 0, new PrintStream(System.out, true, StandardCharsets.UTF_8), false);
        System.out.println("SERT " + v.port());
        System.in.read();
        v.close();
        h.fermerLaBase();
        System.exit(0);
    }

    private static void ouvrir(Hote h, int p, String lesRegles) throws Exception {
        h.ouvrirLaBase(Jetable.configuration(p, BASE, WEB));
        h.reserverLaBase(true);
        h.controlerLesRegles(lesRegles);
        h.ouvrirLeBadge(Jetable.configuration(p, BASE, CLE));
        h.ouvrirLEtat(Jetable.configuration(p, BASE, TENUE));
    }

    /**
     * RP01 : deux serveurs, l'un devient malade (Hote.estMalade) juste après avoir validé une écriture, trois autres au milieu.
     * Il refuse tout, sauf une déconnexion ; l'autre sert les mêmes sessions. Rien n'est perdu ni doublé : l'écriture validée est
     * là une fois, les trois autres n'y sont pas, et le client qui les redemande au serveur sain les a une fois.
     */
    private static void unServeurMalade(int sain) throws Exception {
        Path sortie = travail.resolve("malade.txt");
        Process fille = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx256m", "-cp",
                System.getProperty("java.class.path"), "EssaisReprise", "" + port, module.toString(), regles)
                .redirectErrorStream(true).redirectOutput(sortie.toFile()).start();
        try (Connection adm = adm()) {
            compteursAZero(adm);
            int p = portDe(fille, sortie);
            EssaisBadgeHttp.Qui a = EssaisBadgeHttp.session(sain, "a@essai.fr", "RP01");
            EssaisBadgeHttp.Qui b = EssaisBadgeHttp.session(sain, "b@essai.fr", "RP01");
            List<Integer> avant = List.of(page(p, a), page(sain, a));
            List<Demande> milieu = new ArrayList<>();
            int arretees;
            int fatale;
            List<Integer> malade;
            List<Integer> autre;
            try (Connection verrou = tenir("b@essai.fr")) {
                List<Thread> fils = bloquees(milieu, 3, "RP01-milieu-", b, p);
                arretees = auMilieu(adm, 3);
                fatale = creer(p, a, "RP01-fatale");
                malade = List.of(page(p, a), creer(p, a, "RP01-refusee"), connexion(p, "c@essai.fr"));
                autre = List.of(page(sain, a), creer(sain, a, "RP01-saine"), connexion(sain, "c@essai.fr"));
                verrou.rollback();
                for (Thread t : fils) {
                    t.join(20_000);
                }
            }
            List<Integer> codes = milieu.stream().map(d -> d.code).toList();
            Map<String, List<String>> pendant = notes(adm, "RP01-");
            List<Integer> rejouees = new ArrayList<>();
            for (Demande d : milieu) {
                rejouees.add(creer(sain, b, d.titre));
            }
            Map<String, List<String>> apres = notes(adm, "RP01-");
            int sortieDuMalade = sortir(p, a);
            int fermee = page(sain, a);
            String dit = Files.readString(sortie);
            String cle = pendant.containsKey("RP01-fatale") ? pendant.get("RP01-fatale").get(0) : "aucune";
            boolean dite = dit.contains(" cle " + cle + " issue rend cause " + Hote.CAUSE_VALIDEE_PUIS_MALADE);
            juge.ligne(avant.equals(List.of(200, 200)) && arretees == 3 && fatale == 200 && malade.equals(List.of(503, 503, 503))
                    && autre.equals(List.of(200, 200, 200)) && codes.stream().allMatch(c -> c == 500 || c == 503)
                    && pendant.keySet().equals(Set.of("RP01-fatale", "RP01-saine")) && rejouees.equals(List.of(200, 200, 200))
                    && apres.size() == 5 && apres.values().stream().allMatch(l -> l.size() == 1) && dite && sortieDuMalade == 200
                    && fermee == 401, "RP01", "un serveur sur deux devient malade juste apres un COMMIT (" + fatale + ", la cle au"
                    + " journal : " + dite + "), " + arretees + " ecritures au milieu : " + codes + " ; en base " + pendant.keySet()
                    + " ; page, creation, connexion, chez lui " + malade + ", chez l'autre " + autre + " ; les trois redemandees a"
                    + " l'autre " + rejouees + ", une ligne chacune ; une deconnexion chez le malade " + sortieDuMalade
                    + " vaut chez l'autre (" + fermee + ")");
        } finally {
            fille.destroyForcibly();
            fille.waitFor(10, TimeUnit.SECONDS);
        }
    }

    // ------------------------------------------------------------------ RP02 à RP04 : la base s'arrête brutalement

    private static final Pattern ECRITURE = Pattern.compile("[^ ]+ ecriture POST /notes identite [^ ]+ cle (\\??)([^ ]+)"
            + " (demandee|issue ([a-z]+).* cause ([0-9]+)|apres coup : (.*))");

    /**
     * RP02 : la base s'arrête (immédiate) pendant que deux serveurs écrivent, trois écritures arrêtées au milieu ; elle reste
     * absente, les clients insistent ; elle revient. Chaque écriture : un 200 est en base, une fois ; un 503 n'y est pas ; aucune
     * n'y est deux fois ; celles du milieu n'y sont pas. RP03 : le journal des deux serveurs dit la même chose que la base.
     * RP04 : l'absence est courte à dire, une session fermée juste avant le reste, et tout revient seul.
     */
    private static void arretBrutal(int p1, int p2, ByteArrayOutputStream j1, ByteArrayOutputStream j2) throws Exception {
        int[] ports = {p1, p2};
        int d1 = j1.size();
        int d2 = j2.size();
        List<Demande> toutes = java.util.Collections.synchronizedList(new ArrayList<>());
        List<Demande> milieu = new ArrayList<>();
        String[] adresses = {"a@essai.fr", "b@essai.fr", "c@essai.fr"};
        EssaisBadgeHttp.Qui[] qui = new EssaisBadgeHttp.Qui[3];
        AtomicBoolean fini = new AtomicBoolean();
        AtomicBoolean absente = new AtomicBoolean();
        AtomicBoolean revenue = new AtomicBoolean();
        AtomicInteger bonnesAvant = new AtomicInteger();
        AtomicInteger[] bonnesApres = {new AtomicInteger(), new AtomicInteger()};
        AtomicLong pire = new AtomicLong();
        AtomicLong pireEnAbsence = new AtomicLong();
        int arretees;
        int fermee;
        int sortie;
        EssaisBadgeHttp.Qui partie;
        List<Thread> fils = new ArrayList<>();
        long absence;
        Connection adm = adm();
        try {
            compteursAZero(adm);
            for (int k = 0; k < qui.length; k++) {
                qui[k] = EssaisBadgeHttp.session(ports[k % 2], adresses[k], "RP02");
            }
            partie = EssaisBadgeHttp.session(p1, "d@essai.fr", "RP02");
            EssaisBadgeHttp.Qui d = EssaisBadgeHttp.session(p2, "d@essai.fr", "RP02");
            // Le verrou meurt avec la base.
            Connection verrou = tenir("d@essai.fr");
            List<Thread> bloques = bloquees(milieu, 3, "RP02-milieu-", d, p1, p2);
            arretees = auMilieu(adm, 3);
            for (int f = 0; f < 6; f++) {
                int moi = f;
                fils.add(lancer(() -> {
                    for (int n = 0; !fini.get(); n++) {
                        Demande x = new Demande("RP02-" + moi + "-" + n);
                        toutes.add(x);
                        int s = (moi + n) % 2;
                        boolean pendant = absente.get();
                        boolean apres = revenue.get();
                        x.jouer(ports[s], qui[moi % 3]);
                        pire.accumulateAndGet(x.ms, Math::max);
                        if (pendant && absente.get()) {
                            pireEnAbsence.accumulateAndGet(x.ms, Math::max);
                        }
                        if (x.code == 200) {
                            (apres ? bonnesApres[s] : bonnesAvant).incrementAndGet();
                        }
                        try {
                            Thread.sleep(150);
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                }));
            }
            long debut = System.nanoTime();
            while (bonnesAvant.get() < 20 && System.nanoTime() - debut < 20_000_000_000L) {
                Thread.sleep(10);
            }
            sortie = sortir(p1, partie);
            absence = System.nanoTime();
            arreterLaBase("immediate");
            Thread.sleep(1_000); // les premières découvertes ; ensuite, la pause
            absente.set(true);
            Thread.sleep(2_000);
            absente.set(false);
            fermerLaMorte(verrou);
            for (Thread t : bloques) {
                t.join(20_000);
            }
            try {
                demarrerLaBase();
            } finally {
                revenue.set(true);
            }
        } finally {
            fermerLaMorte(adm);
        }
        long retour = System.nanoTime();
        absence = (retour - absence) / 1_000_000;
        while ((bonnesApres[0].get() < 6 || bonnesApres[1].get() < 6) && System.nanoTime() - retour < 40_000_000_000L) {
            Thread.sleep(20);
        }
        long reprise = (System.nanoTime() - retour) / 1_000_000;
        fini.set(true);
        for (Thread t : fils) {
            t.join(30_000);
        }
        int[] motsDePasse = new int[2];
        for (int s = 0; s < 2; s++) {
            // Une page prend d'abord la voie qui a un doute : dix de suite les ont toutes levées.
            for (int k = 0; k < 10; k++) {
                page(ports[s], qui[0]);
            }
            for (int k = 0; k < 3 && motsDePasse[s] != 200; k++) {
                motsDePasse[s] = connexion(ports[s], "b@essai.fr");
            }
        }
        fermee = page(p2, partie);

        toutes.addAll(milieu);
        Map<String, List<String>> enBase;
        try (Connection neuve = adm()) {
            enBase = notes(neuve, "RP02-");
        }
        Map<Integer, Integer> codes = new TreeMap<>();
        List<String> fautes = new ArrayList<>();
        int validees = 0;
        for (Demande x : toutes) {
            codes.merge(x.code, 1, Integer::sum);
            int n = enBase.getOrDefault(x.titre, List.of()).size();
            if (x.code == 200 && n == 1) {
                validees++;
            }
            if (n > 1 || x.code == 200 && n != 1 || x.code == 503 && n != 0 || !Set.of(200, 500, 503).contains(x.code)) {
                fautes.add(x.titre + " : " + x.code + ", " + n + " ligne(s)");
            }
        }
        int auMilieu = 0;
        for (Demande x : milieu) {
            auMilieu += enBase.getOrDefault(x.titre, List.of()).size();
        }
        juge.ligne(arretees == 3 && bonnesAvant.get() >= 20 && fautes.isEmpty() && auMilieu == 0 && codes.getOrDefault(503, 0) > 0
                && bonnesApres[0].get() >= 6 && bonnesApres[1].get() >= 6, "RP02", "la base arretee brutalement sous deux serveurs qui"
                + " ecrivent : " + toutes.size() + " ecritures demandees, reponses " + codes + ", " + enBase.size() + " en base ; "
                + validees + " reponses 200, chacune en base une fois ; " + arretees + " arretees au milieu, " + auMilieu
                + " en base ; fautes " + fautes);
        journal(new String[] {suite(j1, d1), suite(j2, d2)}, enBase);
        juge.ligne(sortie == 200 && fermee == 401 && pireEnAbsence.get() < 1_000 && pire.get() < Attentes.DELAI + 5_000
                && reprise < 20_000 && motsDePasse[0] == 200 && motsDePasse[1] == 200, "RP04", "la base absente " + absence + " ms : une"
                + " ecriture refusee en " + pireEnAbsence + " ms au plus pendant la pause, " + pire + " ms au plus en tout ; revenue, six"
                + " ecritures par serveur en " + reprise + " ms, sans rien redemarrer ; la connexion par mot de passe "
                + java.util.Arrays.toString(motsDePasse) + " ; une session fermee juste avant l'arret (" + sortie + ") l'est encore : "
                + fermee);
    }

    private static String suite(ByteArrayOutputStream j, int debut) {
        byte[] o = j.toByteArray();
        return new String(o, debut, o.length - debut, StandardCharsets.UTF_8);
    }

    /** RP03 : chaque journal contre la base : une issue par demande, chaque ligne de la base dite, et rien de plus. */
    private static void journal(String[] journaux, Map<String, List<String>> enBase) {
        Set<String> base = new HashSet<>();
        enBase.values().forEach(base::addAll);
        List<String> fautes = new ArrayList<>();
        Set<String> dites = new HashSet<>();
        Map<String, Integer> doutes = new HashMap<>();
        Map<String, Integer> secondes = new TreeMap<>();
        int demandees = 0;
        int issues = 0;
        for (String j : journaux) {
            for (String l : j.split("\r?\n")) {
                Matcher m = ECRITURE.matcher(l);
                if (!m.matches()) {
                    if (l.contains(" ecriture ")) {
                        fautes.add("ligne inconnue : " + l);
                    }
                    continue;
                }
                String cle = m.group(2);
                if (m.group(3).equals("demandee")) {
                    demandees++;
                } else if (m.group(6) != null) {
                    String dit = m.group(6);
                    secondes.merge(dit, 1, Integer::sum);
                    if (doutes.merge(cle, 1, Integer::sum) != 1) {
                        fautes.add("seconde ligne sans doute, ou de trop : " + cle);
                    }
                    if (dit.equals(Base.APRES_COUP_VALIDEE) != base.contains(cle) && !dit.startsWith("inconnue")) {
                        fautes.add(cle + " dite " + dit + ", en base : " + base.contains(cle));
                    }
                    dites.add(cle);
                } else {
                    issues++;
                    if (m.group(4).equals("rend")) {
                        dites.add(cle);
                        if (!base.contains(cle)) {
                            fautes.add(cle + " dite faite, absente de la base");
                        }
                    } else if (!m.group(1).isEmpty()) {
                        doutes.put(cle, 0);
                    } else if (base.contains(cle)) {
                        fautes.add(cle + " dite pas faite, en base");
                    }
                }
            }
        }
        for (Map.Entry<String, Integer> d : doutes.entrySet()) {
            if (d.getValue() != 1) {
                fautes.add(d.getKey() + " : " + d.getValue() + " seconde ligne");
            }
        }
        Set<String> tues = new HashSet<>(base);
        tues.removeAll(dites);
        juge.ligne(fautes.isEmpty() && tues.isEmpty() && demandees > 0 && issues >= demandees, "RP03", "le journal des deux serveurs"
                + " apres la reprise : " + demandees + " demandees, " + issues + " issues ; les " + base.size() + " lignes de la base y"
                + " sont toutes ; " + doutes.size() + " COMMIT sans reponse, leur seconde ligne : " + secondes + " ; fautes " + fautes
                + ", lignes que le journal ne dit pas " + tues);
    }

    // ------------------------------------------------------------------ RP05, RP06 : la question d'après coup et les arrêts

    /** RP05 : la réponse d'un COMMIT perdue, puis un arrêt PROPRE de la base : la question a encore sa réponse exacte. */
    private static void arretPropre() throws Exception {
        try (EssaisBadgeHttp.Relais r = new EssaisBadgeHttp.Relais(port)) {
            Hote h = Hote.charger(module, new Hote.Options(5_000, null, Hote.sha256(Files.readAllBytes(module.resolve("manifeste.txt")))));
            ByteArrayOutputStream j = new ByteArrayOutputStream();
            Serveur v = null;
            try {
                try (Connection adm = adm()) {
                    compteursAZero(adm);
                }
                ouvrir(h, r.port(), regles);
                v = Serveur.demarrer(h, 0, new PrintStream(j, true, StandardCharsets.UTF_8), false);
                EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(v.port(), "a@essai.fr", "RP05");
                // Le premier COMMIT après ceux de l'état partagé : l'écriture elle-même est jouée derrière un verrou, puis armée.
                int perdue;
                Demande x = new Demande("RP05-perdue");
                try (Connection adm = adm(); Connection verrou = tenir("a@essai.fr")) {
                    int p = v.port();
                    Thread t = lancer(() -> x.jouer(p, q));
                    int arretee = auMilieu(adm, 1);
                    r.couper(true);
                    verrou.rollback();
                    t.join(20_000);
                    perdue = arretee == 1 ? x.code : -1;
                }
                arreterLaBase("fast");
                demarrerLaBase();
                List<Integer> suite = new ArrayList<>();
                for (int k = 0; k < 60 && EssaisBadgeHttp.lignesAvec(j, " apres coup : ").isEmpty(); k++) {
                    suite.add(page(v.port(), q));
                    Thread.sleep(100);
                }
                List<String> secondes = EssaisBadgeHttp.lignesAvec(j, " apres coup : ");
                int enBase;
                try (Connection adm = adm()) {
                    enBase = notes(adm, "RP05-").size();
                }
                juge.ligne(perdue == 500 && enBase == 1 && secondes.size() == 1 && secondes.get(0).endsWith(" : "
                        + Base.APRES_COUP_VALIDEE), "RP05", "la reponse d'un COMMIT perdue (" + perdue + "), puis la base arretee"
                        + " proprement et redemarree : pages " + suite + " ; la seconde ligne : " + (secondes.isEmpty() ? "aucune"
                        : secondes.get(0).substring(secondes.get(0).indexOf(" apres coup : ") + 14)) + " ; en base : " + enBase);
            } finally {
                if (v != null) {
                    v.close();
                }
                h.fermerLaBase();
            }
        }
    }

    /**
     * RP06 : un numéro de transaction donné, jamais arrivé au disque, puis un arrêt brutal : la base le donne une seconde fois.
     * `pg_xact_status` seul dit alors « committed » pour l'écriture perdue ; la question de l'hôte ne s'y trompe pas.
     */
    private static void numeroQuiRessert() throws Exception {
        String numero;
        String vie;
        Connection c = adm();
        c.setAutoCommit(false);
        try (PreparedStatement p = c.prepareStatement(Base.SQL_TEMPS_D_UNE_ECRITURE)) {
            numero = EssaisBadgeHttp.valeur(c, "SELECT pg_catalog.pg_current_xact_id()::text");
            p.setString(1, "5000");
            p.setString(2, "5000");
            try (ResultSet r = p.executeQuery()) {
                r.next();
                vie = r.getString(4);
            }
        }
        arreterLaBase("immediate");
        demarrerLaBase();
        fermerLaMorte(c);
        try (Connection adm = adm()) {
            adm.setAutoCommit(false);
            String avenir;
            try {
                avenir = Base.demanderLIssue(adm, numero, vie, 1_000);
            } catch (SQLException e) {
                avenir = e.getSQLState();
            }
            adm.rollback();
            adm.setAutoCommit(true);
            String seule = null;
            try (Statement s = adm.createStatement()) {
                for (int k = 0; k < 1_000; k++) {
                    try (ResultSet r = s.executeQuery("SELECT pg_catalog.pg_current_xact_id()::text")) {
                        r.next();
                        if (r.getString(1).equals(numero)) {
                            break;
                        }
                    }
                }
                try (ResultSet r = s.executeQuery("SELECT pg_catalog.pg_xact_status('" + numero + "'::xid8)")) {
                    r.next();
                    seule = r.getString(1);
                }
            }
            String dit = Base.demanderLIssue(adm, numero, vie, 1_000);
            juge.ligne("22023".equals(avenir) && "committed".equals(seule) && Base.APRES_COUP_ARRET_BRUTAL.equals(dit), "RP06", "une"
                    + " transaction jamais validee, puis un arret brutal : sa question " + avenir + " (un numero a venir) ; le numero"
                    + " redonne a une autre, pg_xact_status dit \"" + seule + "\" ; l'hote dit : " + dit);
        }
    }
}
