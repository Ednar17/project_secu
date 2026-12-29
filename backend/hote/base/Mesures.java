import java.io.IOException;
import java.io.OutputStream;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Un vrai serveur sur 127.0.0.1, la base jetable, des clients dans la même JVM (ils prennent donc du processeur au
 * serveur) : le temps d'un appel qui calcule, d'une page de 20 lignes, d'une petite écriture validée ; les
 * requêtes servies par seconde à 1, 2, 4, 8 et 12 clients (au-delà, le système refuse des connexions :
 * Serveur.FILE_D_ATTENTE) ; une page pendant qu'une connexion vérifie son mot de passe. Lancé par mesures.ps1, à
 * côté. Les sessions viennent du magasin de l'hôte (chargé pour un banc), une par compte : ni le limiteur des
 * connexions, ni les quotas (300 pages et 60 écritures par compte) ne bornent la mesure. Toute réponse autre que
 * 200 arrête le programme : une mesure de refus n'en est pas une.
 */
final class Mesures {

    private Mesures() {
    }

    private static final int COMPTES = 200;
    private static final int[] CLIENTS = {1, 2, 4, 8, 12};
    private static final String MDP = "un mot de passe de mesure assez long";

    static int port;

    static Hote hote(Path module, String base) throws Exception {
        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(5000, null, Hote.sha256(Files.readAllBytes(module.resolve(
                "manifeste.txt")))));
        h.ouvrirLaBase(Jetable.configuration(port, base, "dv_mes_web"));
        h.reserverLaBase(true);
        h.ouvrirLeBadge(Jetable.configuration(port, base, "dv_mes_cle"));
        return h;
    }

    static String une(Connection adm, String sql) throws SQLException {
        try (Statement s = adm.createStatement(); ResultSet r = s.executeQuery(sql)) {
            r.next();
            return r.getString(1);
        }
    }

    /** Envoie une requête et lit tout ; rend sa durée en microsecondes ; lève si ce n'est pas un 200. */
    static long demander(int p, String tete, byte[] corps) throws IOException {
        long t = System.nanoTime();
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), p), 10_000);
            s.setSoTimeout(30_000);
            byte[] a = tete.getBytes(StandardCharsets.ISO_8859_1);
            byte[] tout = Arrays.copyOf(a, a.length + corps.length);
            System.arraycopy(corps, 0, tout, a.length, corps.length);
            s.getOutputStream().write(tout);
            byte[] lu = s.getInputStream().readAllBytes();
            String debut = new String(lu, 0, Math.min(lu.length, 12), StandardCharsets.ISO_8859_1);
            if (!debut.equals("HTTP/1.1 200")) {
                throw new IOException("reponse inattendue : " + debut);
            }
        }
        return (System.nanoTime() - t) / 1000;
    }

    static String tete(int p, String ligne, String session, String jeton, int corps) {
        return ligne + " HTTP/1.1\r\nHost: 127.0.0.1:" + p + "\r\nOrigin: http://127.0.0.1:" + p + "\r\n"
                + (session == null ? "" : "Cookie: __Host-badge=" + session + "\r\n")
                + (jeton == null ? "" : "Badge-Jeton: " + jeton + "\r\n")
                + (corps == 0 ? "" : "Content-Type: application/json\r\nContent-Length: " + corps + "\r\n") + "\r\n";
    }

    private interface Requete {
        long jouer(int numero) throws IOException;
    }

    /** Joue `total` requêtes à `clients` clients à la fois ; écrit la médiane, le 95e centile et le débit. */
    private static void debit(String quoi, int clients, int total, Requete r) throws Exception {
        long[] durees = new long[total];
        AtomicInteger suivant = new AtomicInteger();
        List<Throwable> fautes = new ArrayList<>();
        Thread[] f = new Thread[clients];
        long t = System.nanoTime();
        for (int k = 0; k < clients; k++) {
            f[k] = new Thread(() -> {
                try {
                    for (int n = suivant.getAndIncrement(); n < total; n = suivant.getAndIncrement()) {
                        durees[n] = r.jouer(n);
                    }
                } catch (IOException | RuntimeException e) {
                    synchronized (fautes) {
                        fautes.add(e);
                    }
                }
            }, "mesure-" + k);
            f[k].start();
        }
        for (Thread x : f) {
            x.join();
        }
        double secondes = (System.nanoTime() - t) / 1e9;
        if (!fautes.isEmpty()) {
            throw new IllegalStateException(quoi + ", " + clients + " client(s) : " + fautes.get(0));
        }
        Arrays.sort(durees);
        System.out.println(String.format(java.util.Locale.ROOT, "%-34s %2d client(s) : mediane %8.2f ms, 95e centile %8.2f ms,"
                + " %7.1f requetes/s (%d requetes)", quoi, clients, durees[total / 2] / 1000.0, durees[total * 95 / 100] / 1000.0,
                total / secondes, total));
    }

    public static void main(String[] args) throws Exception {
        port = Integer.parseInt(args[0]);
        Path pages = Path.of(args[1]).toAbsolutePath().normalize();
        Path calcule = Path.of(args[2]).toAbsolutePath().normalize();
        String base = args[3];
        System.out.println("Java " + System.getProperty("java.version") + ", " + Runtime.getRuntime().availableProcessors()
                + " processeurs, tas de " + (Runtime.getRuntime().maxMemory() >> 20) + " Mio au plus ; clients dans la meme JVM");
        PrintStream muet = new PrintStream(OutputStream.nullOutputStream());
        try (Connection adm = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + base
                + "?user=postgres&sslmode=disable")) {
            Hote h = hote(pages, base);
            Hote c = hote(calcule, base);
            try {
                if (!h.creerUnCompte("mesure@essai.fr".getBytes(StandardCharsets.UTF_8), MDP.getBytes(StandardCharsets.UTF_8))
                        .genre().equals("cree")) {
                    throw new IllegalStateException("le compte de mesure n'est pas cree");
                }
                try (Statement s = adm.createStatement()) {
                    s.execute("INSERT INTO \"public\".\"User\"(\"id\", \"email\", \"password\") SELECT"
                            + " pg_catalog.gen_random_uuid(), 'm' || k || '@essai.fr', u.\"password\" FROM \"public\".\"User\" AS u,"
                            + " pg_catalog.generate_series(1, " + COMPTES + ") AS k WHERE u.\"email\" = 'mesure@essai.fr'");
                    s.execute("INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\") SELECT"
                            + " pg_catalog.gen_random_uuid(), u.\"id\", 'note ' || k, pg_catalog.repeat('corps ', 20), false FROM"
                            + " \"public\".\"User\" AS u, pg_catalog.generate_series(1, 100) AS k");
                    s.execute("ANALYZE");
                }
                String[] sessions = new String[COMPTES];
                String[] jetons = new String[COMPTES];
                for (int k = 0; k < COMPTES; k++) {
                    Sessions.Ouverture o = h.sessions().ouvrir(UUID.fromString(une(adm, "SELECT \"id\"::text FROM"
                            + " \"public\".\"User\" WHERE \"email\" = 'm" + (k + 1) + "@essai.fr'")));
                    sessions[k] = o.session();
                    jetons[k] = o.jeton();
                }
                // Les pages demandent le contrôle du texte des règles : l'empreinte lue sur cette base même suffit à une mesure ; elle
                // ne prouverait rien dans un essai.
                h.controlerLesRegles(h.base().empreinteDesRegles());
                try (Serveur v = Serveur.demarrer(h, 0, muet, false); Serveur w = Serveur.demarrer(c, 0, muet, false)) {
                    int p = v.port();
                    int q = w.port();
                    Requete appel = n -> demander(q, tete(q, "GET /double?n=" + n % 11, null, null, 0), new byte[0]);
                    Requete page = n -> demander(p, tete(p, "GET /notes", sessions[n % COMPTES], null, 0), new byte[0]);
                    byte[] corps = "{\"title\":\"mesure\",\"body\":\"petite\",\"public\":false}".getBytes(StandardCharsets.UTF_8);
                    Requete ecrit = n -> demander(p, tete(p, "POST /notes", sessions[n % COMPTES], jetons[n % COMPTES],
                            corps.length), corps);
                    // La mise en route de la JVM, hors mesure.
                    for (int n = 0; n < 400; n++) {
                        appel.jouer(n);
                        page.jouer(n);
                    }
                    for (int n = 0; n < 200; n++) {
                        ecrit.jouer(n);
                    }
                    for (int n : CLIENTS) {
                        debit("un appel qui calcule, sans base", n, 2000, appel);
                    }
                    for (int n : CLIENTS) {
                        debit("une page de 20 lignes", n, 2000, page);
                    }
                    for (int n : CLIENTS) {
                        debit("une petite ecriture validee", n, 1000, ecrit);
                    }
                    pendantUneConnexion(p, page);
                    Runtime r = Runtime.getRuntime();
                    r.gc();
                    System.out.println("memoire apres un ramassage : " + ((r.totalMemory() - r.freeMemory()) >> 20) + " Mio");
                }
            } finally {
                h.fermerLaBase();
                c.fermerLaBase();
            }
        }
    }

    /** La plus longue page demandée pendant qu'une connexion au bon mot de passe se fait, trois fois. */
    private static void pendantUneConnexion(int p, Requete page) throws Exception {
        byte[] corps = ("{\"email\":\"mesure@essai.fr\",\"password\":\"" + MDP + "\"}").getBytes(StandardCharsets.UTF_8);
        for (int essai = 1; essai <= 3; essai++) {
            long[] connexion = {-1};
            Thread f = new Thread(() -> {
                try {
                    connexion[0] = demander(p, tete(p, "POST /badge/login", null, null, corps.length), corps);
                } catch (IOException e) {
                    connexion[0] = -2;
                }
            }, "mesure-connexion");
            f.start();
            Thread.sleep(50);
            long pire = 0;
            int n = 0;
            while (f.isAlive()) {
                pire = Math.max(pire, page.jouer(n++));
            }
            f.join();
            System.out.println("pendant une connexion de " + connexion[0] / 1000 + " ms : " + n + " page(s) servie(s), la plus"
                    + " longue en " + pire / 1000 + " ms");
        }
    }
}
