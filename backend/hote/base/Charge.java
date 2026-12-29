import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lancé par `mesures.ps1 -Charge`, sur la base jetable ; passe.ps1 ne le joue pas. Les seuils sont ici, écrits
 * d'avance, et dans ce document : on ne les change pas après avoir vu un chiffre. CH01 à CH06 comptent des
 * recherches, des blocs et des parcours : un dépassement est un défaut du programme. CH07 à CH09 mesurent des
 * temps, comparés entre eux sur la même machine : un dépassement demande une seconde passe, à vide, avant de
 * conclure. Rend 1 si un seuil est dépassé.
 */
final class Charge {

    private Charge() {
    }

    private static final int NOTES = 1_000_000;
    private static final int[] RECUS = {100, 10_000, 200_000};
    /** Les partages de plus d'une seule et même note avec le quatrième lecteur. */
    private static final int DOUBLONS = 100_000;
    private static final int PAGES = 200;

    static final int RECHERCHES_D_UNE_PAGE = 107;
    static final int BLOCS_D_UNE_PAGE = 600;
    static final int BLOCS_D_UNE_PAGE_VIDE = 40;
    static final double RAPPORT_DES_BLOCS = 2.0;
    static final double RAPPORT_DES_MEDIANES = 3.0;
    static final long CENTILE_95_MS = 500;
    static final double GAIN_A_HUIT_CLIENTS = 1.5;

    private static final String ZERO = "00000000-0000-0000-0000-000000000000";
    private static int depasses;

    private static void juger(String nom, boolean tenu, String dit) {
        depasses += tenu ? 0 : 1;
        System.out.println((tenu ? "TENU    " : "DEPASSE ") + nom + " : " + dit);
    }

    private static int somme(String motif, String plan, boolean premier) {
        int n = 0;
        for (Matcher m = Pattern.compile(motif).matcher(plan); m.find();) {
            for (int k = 1; k <= m.groupCount(); k++) {
                n += m.group(k) == null ? 0 : Integer.parseInt(m.group(k));
            }
            if (premier) {
                return n;
            }
        }
        return n;
    }

    private static int recherches(String plan) {
        return somme("Index Searches: ([0-9]+)", plan, false);
    }

    private static int blocs(String plan) {
        return somme("Buffers: shared(?: hit=([0-9]+))?(?: read=([0-9]+))?", plan, true);
    }

    private static boolean sansParcours(String plan) {
        return !plan.contains("Seq Scan") && !plan.contains("hashed SubPlan") && recherches(plan) > 0 && blocs(plan) > 0;
    }

    /** Le plan joué de la requête du manifeste, sous la règle, par le rôle applicatif, comme l'hôte. */
    private static String plan(Connection web, String moi, String sql, String apres) throws SQLException {
        StringBuilder b = new StringBuilder();
        try (Statement s = web.createStatement()) {
            s.execute("SET LOCAL plan_cache_mode = force_custom_plan");
            s.execute("SELECT pg_catalog.set_config('app.user_id', '" + moi + "', true)");
            s.execute("PREPARE ch(uuid) AS " + sql.replace("?", "$1"));
            try (ResultSet r = s.executeQuery("EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, SUMMARY OFF) EXECUTE ch('" + apres + "')")) {
                while (r.next()) {
                    b.append(r.getString(1)).append('\n');
                }
            }
        } finally {
            web.rollback();
            try (Statement s = web.createStatement()) {
                s.execute("DEALLOCATE ALL");
            }
            web.commit();
        }
        return b.toString();
    }

    private static void remplir(Connection adm, String[] u) throws SQLException {
        try (Statement s = adm.createStatement()) {
            // u[0] à u[2] : les lecteurs de RECUS ; u[3] : les doublons ; u[4] : ne voit rien ; u[5] : l'auteur de tout.
            s.execute("INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\") SELECT"
                    + " pg_catalog.gen_random_uuid(), '" + u[5] + "', 'note ' || k, 'corps', false FROM pg_catalog.generate_series(1, "
                    + NOTES + ") AS k");
            for (int k = 0; k < RECUS.length; k++) {
                partager(s, u[5], u[k], "SELECT \"id\" FROM \"public\".\"Note\" ORDER BY pg_catalog.md5(\"id\"::text) LIMIT " + RECUS[k]);
            }
            // Un million de partages à d'autres : la table des partages a la taille de celle des notes.
            s.execute("INSERT INTO \"public\".\"Share\"(\"id\", \"note\", \"owner\", \"with\") SELECT pg_catalog.gen_random_uuid(),"
                    + " n.\"id\", '" + u[5] + "', a.\"id\" FROM (SELECT \"id\", 6 + (pg_catalog.row_number() OVER ()) % 194 AS rang FROM"
                    + " \"public\".\"Note\") AS n JOIN (SELECT \"id\", pg_catalog.row_number() OVER (ORDER BY \"id\") AS rang FROM"
                    + " \"public\".\"User\" WHERE \"id\"::text <> ALL ('{" + String.join(",", u) + "}')) AS a ON a.rang = n.rang");
            partager(s, u[5], u[3], "SELECT n.\"id\" FROM (SELECT \"id\" FROM \"public\".\"Note\" ORDER BY \"id\" LIMIT 1) AS n,"
                    + " pg_catalog.generate_series(1, " + DOUBLONS + ") AS k");
            partager(s, u[5], u[3], "SELECT \"id\" FROM \"public\".\"Note\" ORDER BY \"id\" DESC LIMIT 100");
            s.execute("VACUUM ANALYZE");
        }
    }

    private static void partager(Statement s, String auteur, String avec, String notes) throws SQLException {
        s.execute("INSERT INTO \"public\".\"Share\"(\"id\", \"note\", \"owner\", \"with\") SELECT pg_catalog.gen_random_uuid(),"
                + " x.\"id\", '" + auteur + "', '" + avec + "' FROM (" + notes + ") AS x");
    }

    /** Les parcours entiers de Note et de Share (User tient en quelques blocs) faits par cette transaction, et ses recherches par un index. */
    private static long[] parcours(Statement s) throws SQLException {
        try (ResultSet r = s.executeQuery("SELECT pg_catalog.sum(seq_scan), pg_catalog.sum(idx_scan) FROM"
                + " pg_catalog.pg_stat_xact_user_tables WHERE relname = ANY ('{Note,Share}')")) {
            r.next();
            return new long[] {r.getLong(1), r.getLong(2)};
        }
    }

    private static long[] durees(int p, String[] sessions, int clients, int total) throws Exception {
        long[] d = new long[total + 1];
        AtomicInteger suivant = new AtomicInteger();
        AtomicInteger fautes = new AtomicInteger();
        Thread[] f = new Thread[clients];
        long t = System.nanoTime();
        for (int k = 0; k < clients; k++) {
            f[k] = new Thread(() -> {
                for (int n = suivant.getAndIncrement(); n < total; n = suivant.getAndIncrement()) {
                    try {
                        d[n] = Mesures.demander(p, Mesures.tete(p, "GET /notes", sessions[n % sessions.length], null, 0), new byte[0]);
                    } catch (java.io.IOException e) {
                        fautes.incrementAndGet();
                    }
                }
            }, "charge-" + k);
            f[k].start();
        }
        for (Thread x : f) {
            x.join();
        }
        long duree = (System.nanoTime() - t) / 1000;
        if (fautes.get() != 0) {
            throw new IllegalStateException(fautes + " reponse(s) autre(s) que 200 : une mesure de refus n'en est pas une");
        }
        long[] triees = Arrays.copyOf(d, total);
        Arrays.sort(triees);
        // médiane, 95e centile, durée totale, en microsecondes.
        return new long[] {triees[total / 2], triees[total * 95 / 100], duree};
    }

    public static void main(String[] args) throws Exception {
        Mesures.port = Integer.parseInt(args[0]);
        Path module = Path.of(args[1]).toAbsolutePath().normalize();
        String base = args[3];
        String url = "jdbc:postgresql://127.0.0.1:" + args[0] + "/" + base + "?sslmode=disable&user=";
        String[] page = Files.readString(module.resolve("manifeste.txt"), StandardCharsets.UTF_8).lines().filter(l -> l.startsWith(
                "page\tNote.page\t")).findFirst().orElseThrow().split("\t");
        try (Connection adm = DriverManager.getConnection(url + "postgres"); Connection web = DriverManager.getConnection(url
                + "dv_mes_web")) {
            web.setAutoCommit(false);
            Hote h = Mesures.hote(module, base);
            try {
                if (!h.creerUnCompte("charge@essai.fr".getBytes(StandardCharsets.UTF_8), "un mot de passe de charge assez long"
                        .getBytes(StandardCharsets.UTF_8)).genre().equals("cree")) {
                    throw new IllegalStateException("le compte de charge n'est pas cree");
                }
                try (Statement s = adm.createStatement()) {
                    s.execute("INSERT INTO \"public\".\"User\"(\"id\", \"email\", \"password\") SELECT pg_catalog.gen_random_uuid(),"
                            + " 'c' || k || '@essai.fr', u.\"password\" FROM \"public\".\"User\" AS u,"
                            + " pg_catalog.generate_series(1, 210) AS k WHERE u.\"email\" = 'charge@essai.fr'");
                }
                String[] u = new String[6];
                for (int k = 0; k < u.length; k++) {
                    u[k] = Mesures.une(adm, "SELECT \"id\"::text FROM \"public\".\"User\" WHERE \"email\" = 'c" + (k + 1) + "@essai.fr'");
                }
                remplir(adm, u);
                compter(adm, web, page, u);
                mesurer(adm, h, u);
            } finally {
                h.fermerLaBase();
            }
        }
        System.out.println(depasses == 0 ? "PROTOCOLE TENU" : "PROTOCOLE DEPASSE : " + depasses + " seuil(s)");
        System.exit(depasses == 0 ? 0 : 1);
    }

    private static void compter(Connection adm, Connection web, String[] page, String[] u) throws SQLException {
        String milieu = Mesures.une(adm, "SELECT \"id\"::text FROM \"public\".\"Note\" ORDER BY \"id\" OFFSET " + NOTES / 2 + " LIMIT 1");
        int moins = Integer.MAX_VALUE;
        int plus = 0;
        for (int k = 0; k < RECUS.length; k++) {
            for (String apres : new String[] {ZERO, milieu}) {
                String x = plan(web, u[k], page[apres.equals(ZERO) ? 5 : 6], apres);
                juger("CH01", sansParcours(x) && recherches(x) <= RECHERCHES_D_UNE_PAGE && blocs(x) <= BLOCS_D_UNE_PAGE, RECUS[k]
                        + " partages recus, " + (apres.equals(ZERO) ? "premiere page" : "au milieu") + " : " + recherches(x)
                        + " recherches (" + RECHERCHES_D_UNE_PAGE + " au plus), " + blocs(x) + " blocs (" + BLOCS_D_UNE_PAGE + " au plus)");
                moins = Math.min(moins, blocs(x));
                plus = Math.max(plus, blocs(x));
            }
        }
        juger("CH02", plus <= RAPPORT_DES_BLOCS * moins, "de " + RECUS[0] + " a " + RECUS[2] + " partages recus, de " + moins + " a "
                + plus + " blocs (rapport de " + RAPPORT_DES_BLOCS + " au plus)");
        String x = plan(web, u[3], page[5], ZERO);
        juger("CH03", sansParcours(x) && recherches(x) <= RECHERCHES_D_UNE_PAGE && blocs(x) <= BLOCS_D_UNE_PAGE, "une note partagee "
                + DOUBLONS + " fois avec le meme lecteur : " + recherches(x) + " recherches, " + blocs(x) + " blocs");
        x = plan(web, u[4], page[5], ZERO);
        juger("CH04", sansParcours(x) && blocs(x) <= BLOCS_D_UNE_PAGE_VIDE, NOTES + " notes cachees, aucune visible : " + blocs(x)
                + " blocs (" + BLOCS_D_UNE_PAGE_VIDE + " au plus)");
        try (Statement s = web.createStatement()) {
            s.execute("SELECT pg_catalog.set_config('app.user_id', '" + u[5] + "', true)");
            String note = UUID.randomUUID().toString();
            s.execute("INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\") VALUES ('" + note + "', '" + u[5]
                    + "', 'charge', 'corps', false)");
            s.execute("INSERT INTO \"public\".\"Share\"(\"id\", \"note\", \"owner\", \"with\") VALUES ('" + UUID.randomUUID() + "', '" + note
                    + "', '" + u[5] + "', '" + u[4] + "')");
            long[] v = parcours(s);
            juger("CH05", v[0] == 0 && v[1] > 0, "creer une note, puis la partager : " + v[0] + " parcours entier (0), " + v[1]
                    + " recherches");
            s.execute("DELETE FROM \"public\".\"Share\" WHERE \"note\" = '" + note + "'");
            int n = s.executeUpdate("DELETE FROM \"public\".\"Note\" WHERE \"id\" = '" + note + "'");
            v = parcours(s);
            juger("CH06", n == 1 && v[0] == 0, "supprimer le partage, puis la note : " + v[0] + " parcours entier (0), " + v[1]
                    + " recherches");
        } finally {
            web.rollback();
        }
    }

    private static void mesurer(Connection adm, Hote h, String[] u) throws Exception {
        h.controlerLesRegles(h.base().empreinteDesRegles());
        PrintStream muet = new PrintStream(OutputStream.nullOutputStream());
        try (Serveur v = Serveur.demarrer(h, 0, muet, false)) {
            int p = v.port();
            String peu = h.sessions().ouvrir(UUID.fromString(u[0])).session();
            String enorme = h.sessions().ouvrir(UUID.fromString(u[2])).session();
            // Le quota est de 300 pages par heure et par compte : 50 de mise en route, puis PAGES.
            durees(p, new String[] {peu, enorme}, 1, 100);
            long[] a = durees(p, new String[] {peu}, 1, PAGES);
            long[] b = durees(p, new String[] {enorme}, 1, PAGES);
            juger("CH07", b[0] <= RAPPORT_DES_MEDIANES * a[0], "mediane d'une page par HTTP : " + a[0] / 1000.0 + " ms avec " + RECUS[0]
                    + " partages recus, " + b[0] / 1000.0 + " ms avec " + RECUS[2] + " (rapport de " + RAPPORT_DES_MEDIANES + " au plus)");
            juger("CH08", b[1] <= CENTILE_95_MS * 1000, "95e centile avec " + RECUS[2] + " partages recus : " + b[1] / 1000.0 + " ms ("
                    + CENTILE_95_MS + " au plus)");
            String[] foule = new String[100];
            for (int k = 0; k < foule.length; k++) {
                foule[k] = h.sessions().ouvrir(UUID.fromString(Mesures.une(adm, "SELECT \"id\"::text FROM \"public\".\"User\" WHERE"
                        + " \"email\" = 'c" + (k + 7) + "@essai.fr'"))).session();
            }
            long[] un = durees(p, foule, 1, 1000);
            long[] huit = durees(p, foule, 8, 1000);
            juger("CH09", un[2] >= GAIN_A_HUIT_CLIENTS * huit[2], "1 000 pages de 100 comptes : " + 1_000_000_000L / un[2]
                    + " par seconde a un client, " + 1_000_000_000L / huit[2] + " a huit (gain de " + GAIN_A_HUIT_CLIENTS + " au moins)");
        }
    }
}
