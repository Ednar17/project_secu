import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** Joués par EssaisHttp, dans son bilan ; aucune base. Chaque serveur d'ici a son propre journal. */
final class EssaisServeur {

    private EssaisServeur() {
    }

    private static final String GROUPE = "campagne";

    private static void ligne(boolean ok, String id, String texte) {
        EssaisHttp.ligne(ok, id, GROUPE, texte);
    }

    /** Des écarts à dire sur la ligne ; aucun : l'essai réussit. */
    private static final class Ecarts {
        final List<String> tous = new ArrayList<>();
        int cas;

        void egal(Object attendu, Object vu, String quoi) {
            cas++;
            if (!attendu.equals(vu)) {
                tous.add(quoi + " : attendu [" + attendu + "], vu [" + vu + "]");
            }
        }

        void vrai(boolean b, String quoi) {
            egal(true, b, quoi);
        }

        void dire(String id, String quoi) {
            ligne(tous.isEmpty() && cas > 0, id, quoi + " : " + cas + " cas, ecarts : " + tous);
        }
    }

    /** Un journal à soi. */
    private static final class Journal {
        final ByteArrayOutputStream octets = new ByteArrayOutputStream();
        final PrintStream flux = new PrintStream(octets, true, StandardCharsets.UTF_8);

        List<String> lignes() {
            return octets.toString(StandardCharsets.UTF_8).lines().toList();
        }

        /** Les lignes, une fois qu'il y en a `n` (2 s au plus) : une ligne écrite après la réponse se fait attendre. */
        List<String> auMoins(int n) throws InterruptedException {
            for (int k = 0; k < 100 && lignes().size() < n; k++) {
                Thread.sleep(20);
            }
            return lignes();
        }
    }

    private static Socket connecter(int port) throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port), 2000);
        s.setSoTimeout(10_000);
        return s;
    }

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String bonne(int port) {
        return "GET /suivant?n=41 HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n\r\n";
    }

    /** Envoie sans fermer le sens de l'envoi, et rend le code et le corps (« 200 42 »), ou ce qui l'a empêché. */
    private static String envoyer(Socket s, String requete) {
        try {
            s.getOutputStream().write(b(requete));
            return lire(s);
        } catch (IOException e) {
            return e.getClass().getSimpleName();
        }
    }

    private static String lire(Socket s) throws IOException {
        String t = new String(s.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
        int fin = t.indexOf("\r\n\r\n");
        return fin < 0 ? "[" + t + "]" : t.substring(9, 12) + " " + t.substring(fin + 4);
    }

    /** Une connexion, une requête ; un serveur qui ne répond plus est un écart de l'essai, pas la fin de la suite. */
    private static String une(int port, String requete) {
        try (Socket s = connecter(port)) {
            return envoyer(s, requete);
        } catch (IOException e) {
            return e.getClass().getSimpleName();
        }
    }

    private static Thread filDe(Serveur v) throws ReflectiveOperationException {
        Field f = Serveur.class.getDeclaredField("fil");
        f.setAccessible(true);
        return (Thread) f.get(v);
    }

    /** Un serveur sur cette écoute (le constructeur privé, comme HT34), ses fils lancés. */
    private static Serveur sur(Hote h, ServerSocket ecoute, PrintStream journal) throws ReflectiveOperationException {
        Constructor<Serveur> c = Serveur.class.getDeclaredConstructor(Hote.class, ServerSocket.class, PrintStream.class,
                boolean.class, PrintStream.class);
        c.setAccessible(true);
        Serveur v = c.newInstance(h, ecoute, journal, false, System.err);
        java.lang.reflect.Method lancer = Serveur.class.getDeclaredMethod("lancer");
        lancer.setAccessible(true);
        lancer.invoke(v);
        return v;
    }

    static void jouer(Hote h, Path service, String empreinte, String source) throws Exception {
        arguments(h);
        fermeture(h);
        ecouteFermeeEtPauses(h);
        erreurDuFil(h, service, empreinte);
        unClient(h);
        laFinDuneReponse(h);
        tables();
        journalEnPanne(h);
        verrous(h);
        commande(h, service, empreinte);
        source(source);
    }


    private static Field champ(Class<?> c, String nom) throws ReflectiveOperationException {
        Field f = c.getDeclaredField(nom);
        f.setAccessible(true);
        return f;
    }

    /** Une écoute dont chaque accept() dure 5 ms puis échoue, et qui compte combien de lecteurs y sont à la fois. */
    private static final class Etroite extends ParUnCanal {
        final AtomicInteger dedans = new AtomicInteger();
        final AtomicInteger auPlus = new AtomicInteger();
        final AtomicInteger appels = new AtomicInteger();

        Etroite() throws IOException {
        }

        @Override
        public Socket accept() throws IOException {
            auPlus.accumulateAndGet(dedans.incrementAndGet(), Math::max);
            appels.incrementAndGet();
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            dedans.decrementAndGet();
            throw new SocketException("essai : accept echoue");
        }
    }

    /** Un journal en échec, dont chaque contrôle attend les autres fils (EssaisVerrous.RendezVous). */
    private static final class JournalLent extends PrintStream {
        private final EssaisVerrous.RendezVous h = new EssaisVerrous.RendezVous();

        JournalLent() {
            super(OutputStream.nullOutputStream(), false, StandardCharsets.UTF_8);
            h.armer();
        }

        @Override
        public boolean checkError() {
            h.getAsLong();
            return true;
        }
    }

    /**
     * SV27 : des appels ajoutent des secondes lignes (Hote.baseDeLAppel) pendant que des lecteurs les prennent pour le
     * journal : chacune sort une fois. SV28 : les 32 lecteurs et l'accueil lancés, l'accueil seul attend une
     * connexion, et le serveur s'arrête au dixième échec de suite, pas après. SV29 : seize fils voient ensemble le
     * journal en échec : une seule alerte.
     */
    private static void verrous(Hote h) throws Exception {
        EssaisVerrous.Bilan b = (ok, id, groupe, texte) -> EssaisHttp.ligne(ok, id, groupe, texte);
        Class<?> classeDeVoie = Class.forName("Hote$Voie");
        Constructor<?> voie = classeDeVoie.getDeclaredConstructor();
        voie.setAccessible(true);
        Field doute = champ(classeDeVoie, "doute");
        java.lang.reflect.Method ajouter = Hote.class.getDeclaredMethod("baseDeLAppel", classeDeVoie);
        ajouter.setAccessible(true);
        Field sansReconnexion = champ(Hote.class, "sansReconnexion");
        int lignes = 40;
        sansReconnexion.set(h, "essai SV27");
        try {
            EssaisVerrous.juger(b, "SV27", "les secondes lignes du journal, ajoutees par huit fils et prises par huit autres :"
                    + " chacune sort une fois", 200, () -> {
                        h.lignesApresCoup(); // ce qu'un tour faux a laissé
                        List<String> prises = java.util.Collections.synchronizedList(new ArrayList<>());
                        EssaisVerrous.ensemble(k -> {
                            for (int n = 0; n < lignes; n++) {
                                if (k % 2 == 0) {
                                    Object v = voie.newInstance();
                                    doute.set(v, new Hote.Doute("POST /notes", new UUID(1, k), new UUID(k, n), "1", "2"));
                                    ajouter.invoke(h, v);
                                } else {
                                    prises.addAll(h.lignesApresCoup());
                                }
                            }
                            return 0;
                        });
                        prises.addAll(h.lignesApresCoup());
                        int voulues = EssaisVerrous.FILS / 2 * lignes;
                        int distinctes = new java.util.HashSet<>(prises).size();
                        return prises.size() == voulues && distinctes == voulues ? null : prises.size() + " lignes, "
                                + distinctes + " distinctes, au lieu de " + voulues;
                    });
        } finally {
            sansReconnexion.set(h, null);
        }

        Constructor<Serveur> neuf = Serveur.class.getDeclaredConstructor(Hote.class, ServerSocket.class, PrintStream.class,
                boolean.class, PrintStream.class);
        neuf.setAccessible(true);
        Journal j = new Journal();
        Etroite ecoute = new Etroite();
        Serveur v = neuf.newInstance(h, ecoute, j.flux, false, new Journal().flux);
        java.lang.reflect.Method lancer = Serveur.class.getDeclaredMethod("lancer");
        lancer.setAccessible(true);
        lancer.invoke(v);
        int vivants = 0;
        for (Thread f : (Thread[]) champ(Serveur.class, "fils").get(v)) {
            f.join(10_000);
            vivants += f.isAlive() ? 1 : 0;
        }
        v.close();
        ligne(vivants == 0 && ecoute.auPlus.get() == 1 && ecoute.appels.get() == Serveur.ECHECS_D_ACCEPT
                && j.lignes().size() == Serveur.ECHECS_D_ACCEPT, "SV28", Serveur.LECTEURS + " lecteurs sur une ecoute qui"
                + " echoue toujours : " + ecoute.auPlus + " a la fois dans accept(), " + ecoute.appels + " appels, "
                + j.lignes().size() + " lignes au journal, lecteurs encore en vie " + vivants);

        java.lang.reflect.Method enEchec = Serveur.class.getDeclaredMethod("journalEnEchec");
        enEchec.setAccessible(true);
        try (ServerSocket autre = new ParUnCanal()) {
            EssaisVerrous.juger(b, "SV29", "le journal en echec vu par tous : une seule alerte", 400, () -> {
                Journal alertes = new Journal();
                Serveur x = neuf.newInstance(h, autre, new JournalLent(), false, alertes.flux);
                EssaisVerrous.ensemble(k -> (Boolean) enEchec.invoke(x) ? 1 : 0);
                int n = alertes.lignes().size();
                return n == 1 ? null : n + " alertes";
            });
        }
    }

    // ------------------------------------------------------------------ demarrer

    private static String demarrer(Hote h, int port, PrintStream journal, PrintStream alerte) {
        return demarrer(h, port, journal, false, alerte);
    }

    private static String demarrer(Hote h, int port, PrintStream journal, boolean developpement, PrintStream alerte) {
        try (Serveur v = Serveur.demarrer(h, port, journal, developpement, alerte)) {
            return v.port() > 0 ? "sert" : "aucun port";
        } catch (Hote.Refuse e) {
            return "REFUSE : " + e.getMessage();
        } catch (IOException e) {
            return "port pris";
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    private static void arguments(Hote h) throws Exception {
        Ecarts e = new Ecarts();
        Journal j = new Journal();
        String absents = "REFUSE : hote, journal ou flux d'alerte absents (null)";
        e.egal(absents, demarrer(null, 0, j.flux, j.flux), "hote null");
        e.egal(absents, demarrer(h, 0, null, j.flux), "journal null");
        e.egal(absents, demarrer(h, 0, j.flux, null), "alerte null");
        e.egal("REFUSE : --developpement-local : ce module n'a pas de ligne badge, il n'a aucun cookie",
                demarrer(h, 0, j.flux, true, j.flux), "les cookies de developpement sans badge");
        e.dire("SV01", "Serveur.demarrer refuse chacun de ses arguments absents, un a la fois, et l'option de "
                + "developpement sans badge");

        e = new Ecarts();
        for (int p : new int[] {Integer.MIN_VALUE, -1, 1, 80, 1023, 65536, Integer.MAX_VALUE}) {
            e.egal("REFUSE : port " + p + " : de 1024 a 65535 (aucun port privilegie), ou 0", demarrer(h, p, j.flux, j.flux),
                    "port " + p);
        }
        for (int p : new int[] {0, 1024, 65535}) {
            // 1024 et 65535 peuvent être pris par un autre programme : l'essai ne regarde que l'absence de refus.
            e.vrai(!demarrer(h, p, j.flux, j.flux).startsWith("REFUSE"), "port " + p + " admis");
        }
        try (Serveur v = Serveur.demarrer(h, 0, j.flux)) {
            e.egal("port pris", demarrer(h, v.port(), j.flux, j.flux), "le port d'un serveur qui tourne");
            e.egal("200 42", une(v.port(), bonne(v.port())), "ce serveur sert encore");
        }
        e.dire("SV02", "les ports au bord (1023 et 65536 refuses, 1024 et 65535 admis), et un port pris");
    }

    // ------------------------------------------------------------------ la fermeture

    /**
     * Attend qu'un lecteur lise la tête d'une requête (5 s au plus). Une attente fixe de 200 ms ne suffisait pas sur un PC chargé :
     * l'écoute se fermait avant que la connexion soit acceptée, et SV04 tombait sans que le serveur ait un défaut.
     */
    private static void attendreQuIlLise() throws InterruptedException {
        for (int k = 0; k < 500; k++) {
            for (java.util.Map.Entry<Thread, StackTraceElement[]> t : Thread.getAllStackTraces().entrySet()) {
                if (t.getKey().getName().equals("hote-http")
                        && java.util.Arrays.stream(t.getValue()).anyMatch(x -> x.getMethodName().equals("lireLaTete"))) {
                    return;
                }
            }
            Thread.sleep(10);
        }
    }

    private static void fermeture(Hote h) throws Exception {
        Ecarts e = new Ecarts();
        Journal j = new Journal();
        Serveur v = Serveur.demarrer(h, 0, j.flux);
        Thread fil = filDe(v);
        e.vrai(fil.isDaemon(), "le fil du serveur ne retient pas la JVM");
        v.close();
        e.vrai(!fil.isAlive(), "le fil est fini quand close() rend la main");
        // Une fermeture voulue n'est pas un échec de l'écoute : aucune ligne « accept ».
        e.egal(List.of(), j.lignes(), "le journal d'un serveur ferme sans une requete");
        e.dire("SV03", "close() : le fil fini, rien au journal");

        e = new Ecarts();
        Journal j2 = new Journal();
        Serveur v2 = Serveur.demarrer(h, 0, j2.flux);
        String[] dit = {""};
        try (Socket s = connecter(v2.port())) {
            String r = bonne(v2.port());
            s.getOutputStream().write(b(r.substring(0, 20)));
            Thread suite = new Thread(() -> {
                try {
                    Thread.sleep(600);
                } catch (InterruptedException x) {
                    Thread.currentThread().interrupt();
                }
                dit[0] = envoyer(s, r.substring(20));
            });
            suite.start();
            attendreQuIlLise();
            v2.close();
            e.vrai(j2.lignes().size() == 1 && j2.lignes().get(0).contains(" GET /suivant 200 "), "la requete en cours est"
                    + " finie et notee quand close() rend la main ; journal : " + j2.lignes());
            suite.join(10_000);
        }
        e.egal("200 42", dit[0], "et servie");
        // Fermé par un fil interrompu : close() rend la main tout de suite, et l'interruption n'est pas perdue.
        Serveur v3 = Serveur.demarrer(h, 0, j2.flux);
        try (Socket s = connecter(v3.port())) {
            s.getOutputStream().write(b("GET /"));
            attendreQuIlLise();
            long debut = System.nanoTime();
            Thread.currentThread().interrupt();
            v3.close();
            e.vrai(Thread.interrupted(), "l'interruption reste posee apres close()");
            e.vrai((System.nanoTime() - debut) / 1_000_000 < 2000, "close() n'attend pas quand on l'interrompt");
        }
        filDe(v3).join(10_000);
        e.dire("SV04", "close() attend la requete en cours, sauf interrompu");
    }

    // ------------------------------------------------------------------ l'écoute

    /**
     * Une écoute d'essai sur 127.0.0.1 dont les connexions ont un canal, comme celles du serveur, qui n'écrit pas sans :
     * elle passe tout à une vraie. Java ne laisse pas étendre l'écoute d'un canal elle-même.
     */
    static class ParUnCanal extends ServerSocket {
        private final ServerSocket vraie;

        ParUnCanal() throws IOException {
            vraie = ServerSocketChannel.open().socket();
            vraie.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0), 16);
        }

        @Override
        public Socket accept() throws IOException {
            return vraie.accept();
        }

        @Override
        public int getLocalPort() {
            return vraie.getLocalPort();
        }

        @Override
        public boolean isClosed() {
            return vraie.isClosed();
        }

        @Override
        public void close() throws IOException {
            vraie.close();
        }
    }

    /** Une écoute dont chaque connexion est précédée de `echecs` accept() qui échouent. */
    private static final class ParVagues extends ParUnCanal {
        private final int echecs;
        private int restent;

        ParVagues(int echecs) throws IOException {
            this.echecs = echecs;
            this.restent = echecs;
        }

        @Override
        public Socket accept() throws IOException {
            if (restent > 0) {
                restent--;
                throw new SocketException("essai : accept echoue");
            }
            Socket s = super.accept();
            restent = echecs;
            return s;
        }
    }

    private static void ecouteFermeeEtPauses(Hote h) throws Exception {
        Ecarts e = new Ecarts();
        Journal j = new Journal();
        ServerSocket ecoute = new ServerSocket(0, 16, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}));
        Serveur v = sur(h, ecoute, j.flux);
        Thread.sleep(100);
        ecoute.close(); // l'écoute meurt sans que personne ait demandé au serveur de s'arrêter
        filDe(v).join(5000);
        e.vrai(!filDe(v).isAlive(), "le fil s'arrete");
        e.vrai(j.lignes().size() == 1 && j.lignes().get(0).endsWith("accept : SocketException ; 1 echecs de suite : le"
                + " serveur s'arrete"), "une seule ligne, qui le dit : " + j.lignes());
        e.dire("SV05", "l'ecoute fermee sous le serveur");

        e = new Ecarts();
        Journal j2 = new Journal();
        long debut = System.nanoTime();
        try (Serveur w = sur(h, new ParVagues(6), j2.flux)) {
            for (int k = 1; k <= 3; k++) {
                e.egal("200 42", une(w.port(), bonne(w.port())), "connexion " + k + ", apres six echecs d'accept()");
            }
            long ms = (System.nanoTime() - debut) / 1_000_000;
            // Dix-huit échecs en tout, jamais dix de suite ; une pause de 100 ms après chacun.
            e.vrai(ms >= 1700 && ms < 6000, "dix-huit pauses de 100 ms : " + ms + " ms");
        }
        e.dire("SV06", "le compte des echecs d'accept() repart de zero apres une connexion, avec une pause entre deux");
    }

    /** Une écoute dont chaque connexion lève une Error dès que le serveur la lit. */
    private static final class QuiPiege extends ServerSocket {
        QuiPiege() throws IOException {
            super(0, 16, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}));
        }

        @Override
        public Socket accept() throws IOException {
            Socket s = new Socket() {
                @Override
                public InputStream getInputStream() {
                    throw new OutOfMemoryError("valeur-temoin-4242");
                }
            };
            implAccept(s);
            return s;
        }
    }

    /** Un journal dont une ligne qui contient `mot` lève une Error, une fois (toujours, si `toujours`). */
    private static PrintStream journalQuiPiege(Journal j, String mot, boolean toujours) {
        return new PrintStream(j.octets, true, StandardCharsets.UTF_8) {
            private boolean leve;

            @Override
            public void println(String ligne) {
                if (leve && toujours || !leve && ligne.contains(mot)) {
                    leve = true;
                    throw new OutOfMemoryError("valeur-temoin-4242");
                }
                super.println(ligne);
            }
        };
    }

    /**
     * SV21 : une Error sur le fil du serveur hors d'un appel de module : la lecture d'une connexion. SV22 : la même
     * dans le journal, et le code que rend la ligne de commande, même quand le journal ne prend plus rien.
     */
    private static void erreurDuFil(Hote h, Path service, String empreinte) throws Exception {
        String attendue = "\\S+Z - - 0 - 0 ms : fil du serveur : OutOfMemoryError ; le serveur s'arrete";
        Ecarts e = new Ecarts();
        Journal j = new Journal();
        QuiPiege ecoute = new QuiPiege();
        try (Serveur v = sur(h, ecoute, j.flux)) {
            String dit = une(v.port(), bonne(v.port()));
            e.vrai(!dit.startsWith("200"), "la connexion est rompue sans reponse : " + dit);
            filDe(v).join(5000);
            e.vrai(!filDe(v).isAlive() && ecoute.isClosed(), "le fil et l'ecoute sont finis");
            e.vrai(j.lignes().size() == 1 && j.lignes().get(0).matches(attendue), "une ligne, sans rien de la requete ni"
                    + " du message de l'erreur : " + j.lignes());
        }
        e.dire("SV21", "une Error sur le fil du serveur, dans la lecture d'une connexion");

        e = new Ecarts();
        for (boolean toujours : new boolean[] {false, true}) {
            Journal o = new Journal();
            int[] code = {-1};
            Thread t = new Thread(() -> code[0] = Serveur.executer(new String[] {"--empreinte-du-manifeste", empreinte,
                service.toString()}, journalQuiPiege(o, " GET /suivant 200 ", toujours), new Journal().flux), "essai-erreur");
            t.setDaemon(true);
            t.start();
            String sert = String.join("", o.auMoins(1));
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("127\\.0\\.0\\.1:([0-9]+)/").matcher(sert);
            e.vrai(m.find(), "la ligne SERT : " + sert);
            int port = Integer.parseInt(m.group(1));
            String dit = une(port, bonne(port));
            e.vrai(!dit.startsWith("200"), "la connexion est rompue sans reponse : " + dit);
            t.join(5000);
            e.egal(3, code[0], "le code de retour, le journal " + (toujours ? "ne prenant plus rien" : "reprenant"));
            List<String> l = o.lignes();
            e.vrai(toujours ? l.size() == 1 : l.size() == 2 && l.get(1).matches(attendue), "le journal : " + l);
        }
        e.dire("SV22", "une Error dans le journal du serveur : la ligne de commande rend 3");

        // Dix échecs d'accept() de suite : le serveur s'arrête seul aussi, et le code de retour le dira.
        e = new Ecarts();
        Journal j3 = new Journal();
        try (Serveur v = sur(h, new ParVagues(20), j3.flux)) {
            filDe(v).join(5000);
            e.vrai(!filDe(v).isAlive() && v.tombe(), "arrete seul");
        }
        Serveur ferme = Serveur.demarrer(h, 0, j3.flux);
        ferme.close();
        e.vrai(!ferme.tombe(), "une fermeture demandee n'est pas une chute");
        e.dire("SV23", "un arret apres dix echecs d'accept() compte comme une chute, close() non");
    }

    // ------------------------------------------------------------------ une connexion

    private static void unClient(Hote h) throws Exception {
        Journal j = new Journal();
        try (Serveur v = Serveur.demarrer(h, 0, j.flux)) {
            int port = v.port();
            Ecarts e = new Ecarts();
            try (Socket s = connecter(port)) {
                e.egal("200 42", envoyer(s, bonne(port)), "la requete");
                e.vrai(j.lignes().get(0).matches("\\S+Z 127\\.0\\.0\\.1:" + s.getLocalPort() + " GET /suivant 200 rend"
                        + " [0-9]+ ms"), "la ligne du journal nomme le client, son port, la route, le code et la duree : "
                        + j.lignes());
                // Le serveur a fermé sa connexion, pas seulement son envoi : écrire encore finit par échouer (RST).
                boolean ferme = false;
                for (int k = 0; k < 150 && !ferme; k++) {
                    try {
                        s.getOutputStream().write('x');
                        Thread.sleep(20);
                    } catch (IOException x) {
                        ferme = true;
                    }
                }
                e.vrai(ferme, "la connexion est fermee par le serveur apres sa reponse");
            }
            // Un client qui rompt sa connexion au milieu de la tête (RST) : une ligne au journal, sans code, et pas d'arrêt.
            int deja = j.lignes().size();
            Socket rompu = connecter(port);
            rompu.getOutputStream().write(b("GET /suivant"));
            Thread.sleep(100);
            rompu.setSoLinger(true, 0);
            rompu.close();
            List<String> apres = j.auMoins(deja + 1);
            e.vrai(apres.size() == deja + 1 && apres.get(deja).matches("\\S+Z 127\\.0\\.0\\.1:[0-9]+ - 0 - [0-9]+ ms : connexion :"
                    + " SocketException"), "une connexion rompue : " + apres.subList(deja, apres.size()));
            e.egal("200 42", une(port, bonne(port)), "la suivante");
            e.dire("SV07", "une connexion servie : sa ligne au journal, puis sa fermeture ; une connexion rompue");

            e = new Ecarts();
            // Le client attend, sans rien envoyer de plus : la réponse part au vu de ces seuls octets.
            String[][] seuls = {
                {"\r\n\r\n", "ligne de requete mal formee"},
                {"\n", "fin de ligne autre que CRLF"},
                {"GET /suivant?n=41 HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nX: a\rb\r\n\r\n", "fin de ligne autre que CRLF"},
                {"GET /suivant?n=41 HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n\rX: a\r\n\r\n", "fin de ligne autre que CRLF"},
                {"GET /suivant#x HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n\r\n", "cible autre que /chemin?requete"},
                {"GET /inconnu?a#x HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n\r\n", "cible autre que /chemin?requete"},
            };
            for (String[] c : seuls) {
                int avant = j.lignes().size();
                long debut = System.nanoTime();
                e.egal("400 {\"erreur\":\"requete refusee\"}", une(port, c[0]), Hote.texte(c[0]));
                e.vrai((System.nanoTime() - debut) / 1_000_000 < 3000, "sans attendre le delai de la tete");
                List<String> l = j.lignes();
                e.vrai(l.size() == avant + 1 && l.get(avant).endsWith(" ms : " + c[1]), "journal (" + c[1] + ") : " + l
                        .subList(avant, l.size()));
            }
            e.dire("SV08", "des tetes fautives courtes, chacune avec sa raison");

            e = new Ecarts();
            try (Socket s = connecter(port)) {
                Thread.sleep(Serveur.DELAI_DU_PREMIER_OCTET + 2 * Serveur.DELAI_D_UNE_LECTURE);
                e.egal("200 42", envoyer(s, bonne(port)), "un premier octet tardif : le delai court ne vaut"
                        + " que pour un module avec badge");
            }
            // Un octet toutes les 100 ms : aucune lecture ne dépasse son délai, la tête si.
            long debut = System.nanoTime();
            String dit = "";
            try (Socket s = connecter(port)) {
                s.getOutputStream().write(b("GET /suivant?n=41 HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nX: "));
                while (s.getInputStream().available() == 0 && (System.nanoTime() - debut) / 1_000_000 < 9000) {
                    s.getOutputStream().write('a');
                    Thread.sleep(100);
                }
                dit = s.getInputStream().available() == 0 ? "aucune reponse" : lire(s);
            } catch (IOException x) {
                dit = x.getClass().getSimpleName();
            }
            long ms = (System.nanoTime() - debut) / 1_000_000;
            e.egal("408 {\"erreur\":\"requete trop lente\"}", dit, "une tete envoyee octet par octet");
            e.vrai(ms >= Serveur.DELAI_DE_LA_TETE - 200 && ms < Serveur.DELAI_DE_LA_TETE + 1500, "arretee au delai de la"
                    + " tete : " + ms + " ms");
            e.dire("SV09", "les delais de la tete");
        }
    }

    // ------------------------------------------------------------------ la fin d'une réponse (Serveur.ecrire)

    /** Envoie la requête, puis `n` octets par morceaux de `morceau`, `pause` ms entre deux, jusqu'à ce que ça échoue. */
    private static Thread bavard(Socket s, int n, int morceau, long pause) {
        Thread t = new Thread(() -> {
            byte[] x = new byte[morceau];
            java.util.Arrays.fill(x, (byte) 'x');
            try {
                for (int k = 0; k < n; k += morceau) {
                    s.getOutputStream().write(x);
                    if (pause > 0) {
                        Thread.sleep(pause);
                    }
                }
            } catch (IOException | InterruptedException e) {
                // le serveur a fermé, ou l'essai est fini
            }
        }, "essai-bavard");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void laFinDuneReponse(Hote h) throws Exception {
        Journal j = new Journal();
        try (Serveur v = Serveur.demarrer(h, 0, j.flux)) {
            int port = v.port();
            Ecarts e = new Ecarts();
            // Le client ne ferme pas : il voit pourtant la fin de la réponse tout de suite, et non au bout de l'attente de
            // ce qu'il enverrait encore (DELAI_D_UNE_LECTURE). Le meilleur de cinq : une machine chargée ralentit tout.
            long mieux = Long.MAX_VALUE;
            for (int k = 0; k < 5; k++) {
                long debut = System.nanoTime();
                e.egal("200 42", une(port, bonne(port)), "requete " + k);
                mieux = Math.min(mieux, (System.nanoTime() - debut) / 1_000_000);
                Thread.sleep(20);
            }
            e.vrai(mieux < Serveur.DELAI_D_UNE_LECTURE - 100, "la fin de la reponse vue en " + mieux + " ms");
            // 30 000 octets de trop, partis avant que la réponse soit lue : le serveur les jette, sinon sa fermeture
            // ferait un RST, qui efface la réponse chez le client.
            for (int k = 0; k < 5; k++) {
                try (Socket s = connecter(port)) {
                    s.getOutputStream().write(b(bonne(port) + "x".repeat(30_000)));
                    Thread.sleep(150);
                    e.egal("200 42", lire(s), "30 000 octets apres la requete, essai " + k);
                } catch (IOException x) {
                    e.egal("200 42", x.getClass().getSimpleName(), "30 000 octets apres la requete, essai " + k);
                }
            }
            // Les mêmes, partis après la réponse, qui n'est lue qu'ensuite : la connexion est encore là pour les recevoir.
            for (int k = 0; k < 5; k++) {
                try (Socket s = connecter(port)) {
                    s.getOutputStream().write(b(bonne(port)));
                    for (int n = 0; n < 6; n++) {
                        Thread.sleep(30);
                        s.getOutputStream().write(b("x".repeat(5000)));
                    }
                    Thread.sleep(50);
                    e.egal("200 42", lire(s), "30 000 octets apres la reponse, essai " + k);
                } catch (IOException x) {
                    e.egal("200 42", x.getClass().getSimpleName(), "30 000 octets apres la reponse, essai " + k);
                }
            }
            // Un client qui parle sans fin : à peine plus de 64 Kio jetés s'il va vite, 500 ms d'attente s'il va lentement ;
            // puis le serveur sert le suivant (il traite une connexion à la fois).
            try (Socket s = connecter(port)) {
                s.getOutputStream().write(b(bonne(port)));
                long debut = System.nanoTime();
                bavard(s, Integer.MAX_VALUE, 8192, 0);
                Thread.sleep(20);
                e.egal("200 42", une(port, bonne(port)), "apres un client qui envoie sans fin, vite");
                long ms = (System.nanoTime() - debut) / 1_000_000;
                e.vrai(ms < Serveur.DELAI_D_UNE_LECTURE - 100, "le serveur le lache apres 64 Kio, sans attendre la fin du"
                        + " delai : " + ms + " ms");
            }
            try (Socket s = connecter(port)) {
                s.getOutputStream().write(b(bonne(port)));
                long debut = System.nanoTime();
                bavard(s, Integer.MAX_VALUE, 1, 50);
                Thread.sleep(20);
                e.egal("200 42", une(port, bonne(port)), "apres un client qui envoie sans fin, lentement");
                long ms = (System.nanoTime() - debut) / 1_000_000;
                e.vrai(ms < 4L * Serveur.DELAI_D_UNE_LECTURE, "le serveur le lache au bout du delai : " + ms + " ms");
            }
            e.dire("SV11", "la fin d'une reponse : vue tout de suite, jamais effacee, et un client bavard ne tient pas le"
                    + " serveur");
        }
    }

    // ------------------------------------------------------------------ les tables de codes, la date

    private static void tables() {
        Ecarts e = new Ecarts();
        Map<Integer, String[]> codes = new TreeMap<>();
        codes.put(200, new String[] {"OK", null});
        codes.put(400, new String[] {"Bad Request", "requete refusee"});
        codes.put(401, new String[] {"Unauthorized", "connexion requise"});
        codes.put(403, new String[] {"Forbidden", "acces refuse"});
        codes.put(404, new String[] {"Not Found", "introuvable"});
        codes.put(405, new String[] {"Method Not Allowed", "methode non permise"});
        codes.put(408, new String[] {"Request Timeout", "requete trop lente"});
        codes.put(414, new String[] {"URI Too Long", "requete trop grosse"});
        codes.put(421, new String[] {"Misdirected Request", "hote inattendu"});
        codes.put(429, new String[] {"Too Many Requests", "trop de requetes"});
        codes.put(431, new String[] {"Request Header Fields Too Large", "requete trop grosse"});
        codes.put(500, new String[] {"Internal Server Error", "erreur interne"});
        codes.put(501, new String[] {"Not Implemented", "route non servie"});
        codes.put(503, new String[] {"Service Unavailable", "service indisponible"});
        codes.put(505, new String[] {"HTTP Version Not Supported", "version HTTP non prise en charge"});
        codes.put(599, new String[] {"Internal Server Error", "erreur interne"}); // un code imprévu : comme 500
        codes.forEach((c, d) -> {
            e.egal(d[0], String.valueOf(Serveur.raisonDe(c)), "la phrase d'etat de " + c);
            if (d[1] != null) {
                e.egal("{\"erreur\":\"" + d[1] + "\"}", new String(Serveur.generique(c), StandardCharsets.UTF_8), "le corps"
                        + " de " + c);
            }
        });
        String[][] issues = {{"rend", "200"}, {"refus", "400"}, {"interdit", "403"}, {"introuvable", "404"}, {"limite", "429"},
            {"malade", "503"}, {"piege", "500"}, {"temps", "500"}, {"base", "500"}, {"indisponible", "503"},
            {"une issue imprevue", "500"}};
        for (String[] i : issues) {
            e.egal(i[1], String.valueOf(Serveur.codeDe(i[0])), "le code de l'issue " + i[0]);
        }
        String[][] dates = {{"1994-11-06T08:49:37Z", "Sun, 06 Nov 1994 08:49:37 GMT"}, // l'exemple de la RFC 9110, 5.6.7
            {"2027-01-04T00:00:00.999Z", "Mon, 04 Jan 2027 00:00:00 GMT"}, {"2024-02-29T23:59:59Z",
                "Thu, 29 Feb 2024 23:59:59 GMT"}, {"2026-12-22T09:08:07Z", "Tue, 22 Dec 2026 09:08:07 GMT"}};
        for (String[] d : dates) {
            e.egal(d[1], Serveur.date(Instant.parse(d[0])), "la date " + d[0]);
        }
        e.dire("SV10", "la phrase d'etat et le corps de chaque code, le code de chaque issue, la date d'une reponse");
    }

    // ------------------------------------------------------------------ la ligne de commande

    private record Sortie(int code, String sortie, String erreurs) {
    }

    /** Ces arguments, qui doivent rendre la main ; s'ils se mettent à servir, la ligne de commande est interrompue (-1). */
    private static Sortie ici(String... arguments) throws InterruptedException {
        Journal o = new Journal();
        Journal e = new Journal();
        int[] code = {-1};
        Thread t = new Thread(() -> {
            int c = Serveur.executer(arguments, o.flux, e.flux);
            code[0] = Thread.currentThread().isInterrupted() ? -1 : c;
        }, "essai-usage");
        t.setDaemon(true);
        t.start();
        t.join(5000);
        t.interrupt();
        t.join(1000);
        return new Sortie(code[0], String.join("\n", o.lignes()), String.join("\n", e.lignes()));
    }

    private static void commande(Hote h, Path service, String empreinte) throws Exception {
        Ecarts e = new Ecarts();
        String d = service.toString();
        String pour = "--port-de-la-base, --base, --role, --role-du-badge, --role-de-l-etat, --secrets-de-la-base, "
                + Base.SANS_MOT_DE_PASSE + ", --empreinte-des-regles, --plusieurs-serveurs et --developpement-local ne valent que pour un module qui a une ligne badge";
        String regles = "0123456789abcdef".repeat(4);
        List<String[]> usages = new ArrayList<>(List.of(
                new String[] {"dossier du module absent"},
                new String[] {"dossier du module absent", "--empreinte-du-manifeste", empreinte},
                new String[] {"--empreinte-du-manifeste est obligatoire pour servir", d},
                new String[] {"option ou argument inattendu : autre", d, "autre", "--empreinte-du-manifeste", empreinte},
                new String[] {"option ou argument inattendu : --inconnue", "--inconnue", d},
                new String[] {"option ou argument inattendu : --inconnue", d, "--inconnue"},
                new String[] {"For input string: \"x\"", d, "--port", "x"},
                new String[] {pour, d, "--empreinte-du-manifeste", empreinte, "--developpement-local"}));
        // l'empreinte des règles, mal formée, ou donnée à un module sans badge.
        for (String x : new String[] {"", "abc", regles.toUpperCase(java.util.Locale.ROOT), regles + "0", regles.substring(1),
            " " + regles.substring(1)}) {
            usages.add(new String[] {"empreinte des regles : 64 chiffres hexadecimaux en minuscules", d,
                "--empreinte-des-regles", x});
        }
        usages.add(new String[] {pour, d, "--empreinte-du-manifeste", empreinte, "--empreinte-des-regles", regles});
        usages.add(new String[] {pour, d, "--empreinte-du-manifeste", empreinte, "--plusieurs-serveurs"});
        usages.add(new String[] {pour, d, "--empreinte-du-manifeste", empreinte, Base.SANS_MOT_DE_PASSE});
        for (String o : new String[] {"--empreinte-du-manifeste", "--port", "--temps-max", "--source", "--port-de-la-base",
            "--base", "--role", "--role-du-badge", "--role-de-l-etat", "--secrets-de-la-base",
            "--empreinte-des-regles"}) {
            usages.add(new String[] {"valeur manquante apres " + o, d, o});
        }
        for (String o : new String[] {"--port-de-la-base", "--base", "--role", "--role-du-badge", "--role-de-l-etat",
            "--secrets-de-la-base"}) {
            usages.add(new String[] {pour, d, "--empreinte-du-manifeste", empreinte, o, "54329"});
        }
        for (String[] c : usages) {
            String[] a = java.util.Arrays.copyOfRange(c, 1, c.length);
            Sortie s = ici(a);
            String quoi = String.join(" ", a).replace(d, "<dossier>");
            e.egal(2, s.code(), "code de : " + quoi);
            e.egal("ERREUR : " + c[0] + "\nUsage : java -cp", s.erreurs().substring(0, Math.min(s.erreurs().length(),
                    c[0].length() + 26)), "erreur de : " + quoi);
            e.egal("", s.sortie(), "sortie de : " + quoi);
        }
        e.vrai(Serveur.usage().contains("Code de retour : 1 module refuse ou port pris, 2 mauvaise utilisation, 3 serveur arrete par"
                + " une erreur apres avoir servi "), "l'usage"
                + " dit les codes de retour");
        try (Serveur v = Serveur.demarrer(h, 0, new Journal().flux)) {
            Sortie s = ici(d, "--empreinte-du-manifeste", empreinte, "--port", String.valueOf(v.port()));
            e.egal(1, s.code(), "code, un port pris");
            e.egal("REFUSE : le serveur ne peut pas ecouter sur 127.0.0.1:" + v.port() + " (BindException)", s.sortie(),
                    "un port pris");
        }
        Sortie s = ici(d, "--empreinte-du-manifeste", empreinte, "--source", service.resolve("manifeste.txt").toString());
        e.vrai(s.code() == 1 && s.sortie().startsWith("REFUSE : ") && s.sortie().contains("source"), "un autre source : "
                + s);
        e.dire("SV12", "la ligne de commande du serveur : chaque mauvaise utilisation, un port pris, un autre source");

        // La même, qui sert, jusqu'à ce qu'on l'interrompe.
        e = new Ecarts();
        Journal o = new Journal();
        Journal err = new Journal();
        int[] code = {-1};
        boolean[] interrompu = {false};
        Thread t = new Thread(() -> {
            code[0] = Serveur.executer(new String[] {"--empreinte-du-manifeste", empreinte, d}, o.flux, err.flux);
            interrompu[0] = Thread.interrupted();
        }, "essai-ligne-de-commande");
        t.setDaemon(true);
        t.start();
        o.auMoins(1);
        String premiere = o.lignes().isEmpty() ? "" : o.lignes().get(0);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("SERT : http://127\\.0\\.0\\.1:([0-9]+)/ ; routes : (.*)")
                .matcher(premiere);
        boolean sert = m.matches();
        e.vrai(sert, "la ligne SERT : " + premiere);
        if (sert) {
            List<String> routes = new ArrayList<>();
            h.routes().keySet().forEach(r -> routes.add(r + " (" + h.serviceDe(r) + ")"));
            e.vrai(routes.size() == 3 && m.group(2).equals(String.join(" ; ", routes)), "les routes, chacune avec son"
                    + " service, et rien d'autre : " + m.group(2));
            int port = Integer.parseInt(m.group(1));
            e.egal("200 42", une(port, bonne(port)), "une requete");
            e.vrai(o.auMoins(2).get(1).contains(" GET /suivant 200 "), "le journal est sa sortie : " + o.lignes());
        }
        Thread.sleep(100);
        e.vrai(t.isAlive(), "elle sert tant qu'on ne l'arrete pas");
        t.interrupt();
        t.join(5000);
        e.vrai(!t.isAlive() && code[0] == 0 && interrompu[0], "interrompue : code " + code[0] + ", l'interruption gardee : "
                + interrompu[0]);
        e.egal(List.of(), err.lignes(), "rien sur le flux d'erreur");
        // Une sortie déjà en panne : la ligne SERT est perdue, et cela se dit sans attendre une première requête.
        Thread u = new Thread(() -> Serveur.executer(new String[] {"--empreinte-du-manifeste", empreinte, d}, enPanne(),
                err.flux), "essai-ligne-de-commande-2");
        u.setDaemon(true);
        u.start();
        List<String> l = err.auMoins(1);
        e.vrai(l.size() == 1 && l.get(0).contains(" ALERTE : le journal du serveur est en echec "),
                "une sortie en panne des le demarrage : " + l);
        u.interrupt();
        u.join(5000);
        e.vrai(!u.isAlive(), "arretee elle aussi");
        e.dire("SV13", "la ligne de commande du serveur, qui sert, ou dont la sortie est en panne");
    }

    // ------------------------------------------------------------------ lu dans le source

    /** Le texte d'une méthode de ce source : de sa première ligne à l'accolade qui la ferme. */
    private static String methode(String source, String debut) {
        int p = source.indexOf("    " + debut);
        int q = p < 0 ? -1 : source.indexOf("\n    }\n", p);
        return q < 0 ? "" : source.substring(p, q);
    }

    private static PrintStream enPanne() {
        return new PrintStream(new OutputStream() {
            @Override
            public void write(int o) throws IOException {
                throw new IOException("en panne");
            }
        }, true, StandardCharsets.UTF_8);
    }

    /**
     * SV15 : un journal en panne, sans aucune route qui écrit (celles-là, JE14) : une ligne d'alerte dès la première ligne
     * perdue, partie tout de suite sur un flux qui tamponne, une seule pour toutes, et le service continue.
     */
    private static void journalEnPanne(Hote h) throws Exception {
        Ecarts e = new Ecarts();
        PrintStream enPanne = enPanne();
        ByteArrayOutputStream alertes = new ByteArrayOutputStream();
        PrintStream alerte = new PrintStream(new BufferedOutputStream(alertes), false, StandardCharsets.UTF_8);
        try (Serveur v = Serveur.demarrer(h, 0, enPanne, false, alerte)) {
            e.egal("", alertes.toString(StandardCharsets.UTF_8), "au demarrage, rien n'est encore perdu");
            for (int k = 1; k <= 3; k++) {
                e.egal("200 42", une(v.port(), bonne(v.port())), "requete " + k);
                List<String> l = alertes.toString(StandardCharsets.UTF_8).lines().toList();
                e.vrai(l.size() == 1 && l.get(0).matches("\\S+Z ALERTE : le journal du serveur est en echec .*"),
                        "une alerte apres la requete " + k + " : " + l);
            }
        }
        e.dire("SV15", "un journal en panne : une alerte des la premiere ligne perdue, une seule, et le service continue");
    }

    /**
     * SV14 : ce qu'aucun essai ne peut voir, un tableau effacé après son dernier usage (condition 2) : chaque méthode
     * de Serveur qui tient des octets du réseau ou d'une réponse les efface dans un `finally`.
     */
    private static void source(String source) {
        String t = source.replace("\r\n", "\n");
        String[][] attendus = {
            {"private void traiter(", "in.effacer();"},
            {"private Fin connexion(", "java.util.Arrays.fill(corps, (byte) 0);"},
            {"private Fin connexion(", "java.util.Arrays.fill(v, (byte) 0);"},
            {"private Fin creation(", "java.util.Arrays.fill(corps, (byte) 0);"},
            {"private Tete lireLaTete(", "java.util.Arrays.fill(b, (byte) 0);"},
            {"private void ecrire(", "java.util.Arrays.fill(tete, (byte) 0);"},
            {"private void ecrire(", "java.util.Arrays.fill(jete, (byte) 0);"},
        };
        Ecarts e = new Ecarts();
        for (String[] a : attendus) {
            String m = methode(t, a[0]);
            int k = m.indexOf(a[1]);
            // Une seule fois, et le bloc ouvert le plus proche au-dessus, à une indentation de moins, est un `finally`
            // (ou le `for` ou le `if` qui le porte).
            e.vrai(k >= 0 && m.indexOf(a[1], k + 1) < 0 && m.lastIndexOf("} finally {", k) > m.lastIndexOf("} catch", k)
                    && m.lastIndexOf("} finally {", k) > m.lastIndexOf("try {", k), a[0] + " " + a[1]);
        }
        String effacer = t.substring(Math.max(0, t.indexOf("synchronized void effacer() {")));
        e.vrai(effacer.replaceAll("\\s+", " ").startsWith("synchronized void effacer() { if (buf != null) {"
                + " java.util.Arrays.fill(buf, (byte) 0); } }"), "Tampon.effacer");
        e.dire("SV14", "lu dans le source : les tableaux de Serveur.java effaces dans un finally");
    }
}
