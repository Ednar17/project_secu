import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lancés par hote\base\base.ps1, après l'installation, par la commande documentée (`psql -v ON_ERROR_STOP=1 -f
 * schema.sql`), du schéma que le compilateur écrit pour exemples\base\notes-lecture.lg (rôle applicatif
 * dv_lec_app).
 *
 * Le critère de fin de l'étape, et les lignes qui le prouvent :
 *  - Les essais qui rendraient l'hôte malade, ou qui mesurent la mémoire, tournent dans une JVM fille (EssaisBase
 *    --seul &lt;cas&gt; &lt;dossier du module&gt; &lt;travail&gt; &lt;port&gt;), comme P01 à P08 dans EssaisHote :
 *    l'état malade vaut pour tout le processus. Les lettres G (la base) et Y (la lecture sous l'hôte, EssaisHote)
 *    ne servent à aucun autre essai : B, L, N et X sont déjà des cas du banc ou des lignes de l'hôte.
 *
 * L'identité est une identité d'ESSAI, donnée ici (A, B, C, D) : l'hôte minimal n'a ni authentification ni HTTP,
 * et seul ce banc l'appelle ainsi (appelerSousUneIdentiteDEssai, même paquet, pas public). Les données sont posées
 * par le superutilisateur (preparer) ; base.ps1 supprime la base et les rôles à la fin.
 *
 * Usage : java -cp &lt;classes&gt;;&lt;jar d'Endive&gt;;&lt;pilote pgjdbc&gt; EssaisBase &lt;racine&gt;
 * &lt;dossier du module&gt; &lt;travail&gt; &lt;psql.exe&gt; &lt;port&gt;. Code de retour : 0 si aucune ligne n'est ECHOUE, 1 sinon, 2 si les essais ne
 * peuvent pas tourner.
 */
public final class EssaisBase {

    private EssaisBase() {
    }

    private static final UUID A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID B = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID C = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID D = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID E = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final int NOTES_DE_E = 1500;
    private static final String APP = "dv_lec_app";
    private static final String WEB = "dv_lec_web";
    private static final String ROUTE = "GET /notes";
    private static final String SQL_ATTENDU = "SELECT \"id\", \"author\", \"title\", \"body\", \"public\" FROM"
            + " \"public\".\"Note\" ORDER BY \"id\"";
    /** Les genres des colonnes lues : id et author (uuid), title et body (text), public (boolean). */
    private static final String GENRES = "UUTTB";
    /** La zone de la lecture de Note : 100 lignes de 49 octets plus leurs textes au plus long (4 octets par caractère). */
    private static final long ZONE_NOTE = 8_084_900;
    private static final int PAGES_NOTE = 124;
    private static final long TEMPS = 2000;
    /** L'état d'une connexion après un appel : au repos, sans transaction ouverte, sans verrou sur Note. */
    private static final String REPOS = "idle, sans transaction, 0 verrou sur Note";
    /** Le début du refus d'un appel dont un contrôle ne passe plus (Base.change). */
    private static final String CHANGE = "l'etat de la base ou de la connexion a change depuis le demarrage";

    private static int reussis;
    private static int echoues;
    private static int nonVerifies;
    private static Path travail;
    private static Path dossierCompile;
    private static String psql;
    private static int port;
    private static String manifeste;
    private static String sql;
    private static final Map<String, String> NOMS = new LinkedHashMap<>();
    /** Les connexions d'essai encore ouvertes : la base jetable n'en admet que 17 hors superutilisateur (20 moins 3). */
    private static final List<Connection> OUVERTES = new ArrayList<>();
    private static int connexionsOuvertes;

    private static void ligne(boolean ok, String id, String groupe, String texte) {
        if (ok) {
            reussis++;
        } else {
            echoues++;
        }
        System.out.println(String.format("%-7s %-5s [%s] %s", ok ? "REUSSI" : "ECHOUE", id, groupe, Hote.texte(texte)));
    }

    private static void nonVerifie(String id, String groupe, String texte) {
        nonVerifies++;
        System.out.println(String.format("%-7s %-5s [%s] %s", "NON VERIFIE", id, groupe, Hote.texte(texte)));
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        if (args.length == 5 && "--seul".equals(args[0])) {
            seul(args);
            return;
        }
        if (args.length != 5) {
            System.out.println("ECHEC : " + args.length + " argument(s), il en faut cinq : la racine du projet, le dossier"
                    + " du module compile, le dossier de travail, psql.exe et le port de la base jetable.");
            System.exit(2);
        }
        Path racine = Path.of(args[0]).toAbsolutePath().normalize();
        dossierCompile = Path.of(args[1]).toAbsolutePath().normalize();
        travail = Path.of(args[2]).toAbsolutePath().normalize();
        psql = args[3];
        port = Integer.parseInt(args[4]);
        Files.createDirectories(travail);
        System.out.println("Lectures sur la base jetable 127.0.0.1:" + port + " (bases dv_lecture et dv_lecture_l1, roles"
                + " dv_lec_*), Java "
                + System.getProperty("java.version") + ", hote minimal sur Endive 1.3.1, temps maximal " + TEMPS
                + " ms par defaut");
        Connection adm;
        try {
            adm = DriverManager.getConnection(url("postgres"));
        } catch (SQLException e) {
            System.out.println("ECHEC : la connexion d'administration a la base jetable est refusee (SQLSTATE "
                    + e.getSQLState() + ") : les essais ne peuvent pas tourner.");
            System.exit(2);
            return;
        }
        try {
            jouer(racine, adm);
        } catch (Exception e) {
            ligne(false, "G/X", "banc", "essai interrompu : " + e.getClass().getSimpleName() + " : " + e.getMessage());
        } finally {
            fermer(adm);
            for (Connection c : OUVERTES) {
                fermer(c);
            }
        }
        System.out.println();
        System.out.println("Base : " + reussis + " REUSSI, " + echoues + " ECHOUE, " + nonVerifies + " NON VERIFIE.");
        System.exit(echoues == 0 ? 0 : 1);
    }

    private static void jouer(Path racine, Connection adm) throws Exception {
        moduleEtManifeste();
        preparer(adm);
        etatDeLaBase(adm);

        Hote h = charger(dossierCompile, TEMPS);
        Connection web = connexion(WEB);
        h.brancher(web);
        Base b = h.base();
        ligne(!web.getAutoCommit(), "G05", "demarrage", "brancher(" + WEB + ") : accepte (pid " + b.pid() + ") ; la connexion"
                + " quitte la validation automatique (getAutoCommit = " + web.getAutoCommit() + ") : l'hote ouvre et"
                + " ferme lui-meme la transaction de chaque appel");

        List<List<String>> mA = manuel(A.toString(), "A");
        List<List<String>> mB = manuel(B.toString(), "B");
        lectures(adm, h, web, mA, mB);
        grandesLectures(adm, h, b);
        sansUtilisateur(adm, h);
        lectureSeule(adm, b, web);
        liberer();
        demarrages(adm, mA);
        liberer();
        incidents(adm, mA);
        derives(adm, mA);
        etats(adm, mA);
        pilotes(mA);
        cout(mA);
        piege(adm, mB);
        isolement(adm, mB);
        erreurs(mA);
        rendues();
        ouverteParLHote(adm, mA, mB);
        fautifs(adm);
        manifestesHostiles(adm);
        enfants(adm);
        sources(racine);
        nonVerifies();

        liberer();
        long restantes = jusquAZero(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_stat_activity WHERE"
                + " application_name IN ('EssaisBase', '" + Base.APPLICATION + "') AND pid <> pg_catalog.pg_backend_pid()");
        ligne(Hote.raisonDuMalade() == null && restantes == 0, "G47", "banc", "fin des essais : aucun hote malade dans ce"
                + " processus (" + (Hote.raisonDuMalade() == null ? "sain" : Hote.raisonDuMalade()) + ") ; "
                + connexionsOuvertes + " connexion(s) d'essai ouvertes, toutes fermees : " + restantes + " encore vue(s)"
                + " par la base (pg_stat_activity), hors celle de l'administration");
    }

    /** Ferme les connexions d'essai ouvertes jusqu'ici (les hôtes qui les tenaient ne servent plus). */
    private static void liberer() {
        for (Connection c : OUVERTES) {
            fermer(c);
        }
        OUVERTES.clear();
        for (Hote h : OUVRANTS) {
            h.fermerLaBase();
        }
        OUVRANTS.clear();
    }

    /**
     * Le compte que rend cette requête, relu toutes les 50 ms tant qu'il n'est pas nul, 2 s au plus : une connexion
     * fermée sans attendre (Connection.abort) quitte pg_stat_activity un peu après.
     */
    private static long jusquAZero(Connection adm, String requete) throws Exception {
        long n = nombre(adm, requete);
        for (int k = 0; k < 40 && n != 0; k++) {
            Thread.sleep(50);
            n = nombre(adm, requete);
        }
        return n;
    }

    /** Les hôtes qui ont ouvert eux-mêmes leur base : leur connexion est fermée par liberer. */
    private static final List<Hote> OUVRANTS = new ArrayList<>();

    /** La configuration de la base jetable pour un hôte qui ouvre lui-même sa connexion. */
    private static Base.Configuration configuration() {
        return Jetable.configuration(port, "dv_lecture", WEB);
    }

    /** Un hôte qui ouvre lui-même sa base, suivi pour liberer. */
    private static Hote ouvrant(long tempsMax) throws Exception {
        Hote h = charger(dossierCompile, tempsMax);
        OUVRANTS.add(h);
        h.ouvrirLaBase(configuration());
        return h;
    }


    private static void ouverteParLHote(Connection adm, List<List<String>> mA, List<List<String>> mB) throws Exception {
        String n = "\"public\".\"Note\"";
        Hote h = ouvrant(TEMPS);
        Base b = h.base();
        Hote.Issue i = h.appelerSousUneIdentiteDEssai(ROUTE, A);
        String vu = texte(adm, "SELECT a.usename::pg_catalog.text || '|' || a.application_name || '|' ||"
                + " pg_catalog.host(a.client_addr) || '|' || s.ssl::pg_catalog.text FROM pg_catalog.pg_stat_activity AS a"
                + " JOIN pg_catalog.pg_stat_ssl AS s ON s.pid = a.pid WHERE a.pid = " + b.pid());
        String donnee;
        try {
            h.brancher(connexion(WEB));
            donnee = "ACCEPTE";
        } catch (Hote.Refuse e) {
            donnee = e.getMessage();
        }
        String[][] mauvaises = {{"localhost", "54329"}, {"0.0.0.0", "54329"}, {"::1", "54329"}, {"127.0.0.1", "0"},
            {"127.0.0.1", "65536"}};
        int refusees = 0;
        for (String[] x : mauvaises) {
            try {
                new Base.Configuration(x[0], Integer.parseInt(x[1]), "dv_lecture", WEB);
            } catch (IllegalArgumentException e) {
                refusees++;
            }
        }
        String[][] noms = {{"dv_lecture?user=postgres", WEB}, {"dv_lecture", WEB + "&options=-c"}, {"dv lecture", WEB},
            {"dv_lecture", "dv_lec_web=postgres"}, {"", WEB}, {"dv_lecture", null}};
        for (String[] x : noms) {
            try {
                new Base.Configuration("127.0.0.1", port, x[0], x[1]);
            } catch (IllegalArgumentException e) {
                refusees++;
            }
        }
        ligne(i.lignes() != null && i.lignes().equals(mA) && ("dv_lec_web|" + Base.APPLICATION + "|127.0.0.1|false")
                .equals(vu) && donnee.contains("il ne prend pas de connexion donnee") && refusees == 11, "G96",
                "connexion", "ouvrirLaBase(127.0.0.1, " + port + ", dv_lecture, " + WEB + ") : un appel sous A : " + i.dire()
                + " ; la base voit la connexion (role, application, adresse du client, chiffrement) : " + montre(vu)
                + " ; une connexion donnee ensuite : " + donnee + " ; configurations refusees (localhost, 0.0.0.0, ::1, port"
                + " 0 et 65536, une base ou un role qui ne sont pas des identifiants) : " + refusees + " sur 11");
        liberer();

        Hote h97 = ouvrant(TEMPS);
        Base b97 = h97.base();
        Hote.Issue avant97 = h97.appelerSousUneIdentiteDEssai(ROUTE, A);
        executer(adm, "SELECT pg_catalog.pg_terminate_backend(" + b97.pid() + ", 5000)");
        Hote.Issue coupe = h97.appelerSousUneIdentiteDEssai(ROUTE, A);
        String cause97 = b97.cause();
        Hote.Issue rouvert = h97.appelerSousUneIdentiteDEssai(ROUTE, A);
        Base nb97 = h97.base();
        Hote.Issue encore = h97.appelerSousUneIdentiteDEssai(ROUTE, B);
        long anciens = nombre(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_stat_activity WHERE pid = " + b97.pid());
        ligne(avant97.lignes() != null && avant97.lignes().equals(mA) && "base".equals(coupe.genre())
                && Base.PANNE.equals(coupe.detail()) && Base.COUPURE.equals(cause97) && rouvert.lignes() != null
                && rouvert.lignes().equals(mA) && nb97 != b97 && nb97.pid() != b97.pid() && !nb97.perdue()
                && encore.lignes() != null && encore.lignes().equals(mB) && anciens == 0, "G97", "connexion",
                "un appel sous A (" + avant97.dire() + ") ; pg_terminate_backend(" + b97.pid() + ") ; un appel sous A : "
                + coupe.dire() + " (cause " + cause97 + ") ; l'appel suivant rouvre la connexion (pid " + nb97.pid()
                + ") : " + rouvert.dire() + " ; puis sous B : " + encore.dire());
        liberer();

        Hote h98 = ouvrant(TEMPS);
        Base b98 = h98.base();
        Hote.Issue e1;
        executer(adm, "ALTER POLICY \"read$1\" ON " + n + " TO PUBLIC");
        try {
            e1 = h98.appelerSousUneIdentiteDEssai(ROUTE, B);
        } finally {
            executer(adm, "ALTER POLICY \"read$1\" ON " + n + " TO " + APP);
        }
        String cause98 = b98.cause();
        Hote.Issue e2 = h98.appelerSousUneIdentiteDEssai(ROUTE, B);
        Hote.Issue e3 = h98.appelerSousUneIdentiteDEssai(ROUTE, B);
        long restent98 = jusquAZero(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_stat_activity WHERE pid = "
                + b98.pid());
        ligne("base".equals(e1.genre()) && e1.detail() != null && e1.detail().contains(CHANGE)
                && e1.detail().contains("vise d'autres roles que le role applicatif") && Base.ECART.equals(cause98)
                && "base".equals(e2.genre()) && e2.detail() != null && e2.detail().contains("pour un ecart")
                && e2.detail().contains("ne se reconnecte pas apres un ecart") && e3.detail() != null
                && e3.detail().equals(e2.detail()) && h98.base() == b98 && restent98 == 0, "G98", "connexion",
                "read$1 de Note TO PUBLIC, un appel sous B : " + e1.dire() + " (cause " + cause98 + ") ; la politique"
                + " remise, deux appels sous B : " + e2.dire() + " ; " + e3.dire() + " ; connexion de l'hote encore vue : "
                + restent98);
        liberer();

        Hote h99 = ouvrant(TEMPS);
        Base b99 = h99.base();
        Hote.Issue ok99 = h99.appelerSousUneIdentiteDEssai(ROUTE, B);
        String lecture1 = politiqueDuSchema("read$1");
        Hote.Issue p1;
        Hote.Issue p2;
        executer(adm, "SELECT pg_catalog.pg_terminate_backend(" + b99.pid() + ", 5000)");
        executer(adm, "ALTER POLICY \"read$1\" ON " + n + " USING (true)");
        try {
            p1 = h99.appelerSousUneIdentiteDEssai(ROUTE, B);
            p2 = h99.appelerSousUneIdentiteDEssai(ROUTE, B);
        } finally {
            executer(adm, "ALTER POLICY \"read$1\" ON " + n + " " + usingDe(lecture1));
        }
        Hote.Issue p3 = h99.appelerSousUneIdentiteDEssai(ROUTE, B);
        long hote99 = jusquAZero(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_stat_activity WHERE application_name"
                + " = '" + Base.APPLICATION + "'");
        String refus99 = "apres la panne, le texte d'une politique n'est plus celui du premier demarrage";
        ligne(ok99.lignes() != null && ok99.lignes().equals(mB) && Base.PANNE.equals(p1.detail())
                && "base".equals(p2.genre()) && p2.lignes() == null && p2.detail() != null && p2.detail().contains(refus99)
                && "base".equals(p3.genre()) && p3.detail() != null && p3.detail().contains(refus99) && hote99 == 0,
                "G99", "connexion", "un appel sous B (" + ok99.dire() + ") ; pg_terminate_backend, puis ALTER POLICY"
                + " \"read$1\" ON Note USING (true) pendant la panne : " + p1.dire() + " ; l'appel suivant (la reconnexion"
                + " passe les controles du demarrage, mais pas les empreintes du premier) : " + p2.dire() + " ; la"
                + " politique remise : " + p3.dire() + " ; connexions de l'hote encore vues : " + hote99);
        liberer();
    }


    private static void moduleEtManifeste() throws IOException {
        byte[] compile = Files.readAllBytes(dossierCompile.resolve("module.wasm"));
        manifeste = Files.readString(dossierCompile.resolve("manifeste.txt"), StandardCharsets.US_ASCII);
        String requete = ligneQuiCommencePar(manifeste, "requete\t");
        String[] champs = requete == null ? new String[0] : requete.split("\t", -1);
        sql = champs.length == 7 ? champs[6] : "";
        boolean ok = ("requete\tNote.all\tNote\t100\t49\tid:Id,author:Ref<User>,title:Text<1..200>,body:Text<0..20000>,"
                + "public:Bool\t" + SQL_ATTENDU).equals(requete)
                && manifeste.contains("\nimport\thote\tNote.all\tfonction\ti32,i32\ti32\n")
                && manifeste.contains("\nlecture\tGET /notes\tNote.all\tconnecte\n")
                && manifeste.contains("\nroute\tGET /notes\t-\tList<Note>\tconnecte\n")
                && manifeste.contains("\nrole\t" + APP + "\n");
        ligne(ok, "G01", "module", "exemples\\base\\notes-lecture.lg compile avec --role " + APP + " : import hote.Note.all"
                + " (i32, i32) -> (i32) ; requete Note.all, 100 lignes au plus, bloc de 49 octets : " + sql + " ; lecture"
                + " GET /notes connecte ; role " + APP);
        byte[] fait = module("Note.all", ROUTE, PAGES_NOTE, corpsNormal(ZONE_NOTE));
        ligne(Arrays.equals(fait, compile), "G02", "module", "le module de la lecture ecrit ici a la main (" + fait.length
                + " octets) est celui du compilateur, octet pour octet (" + compile.length + " octets) : les modules"
                + " fautifs n'en different que par le corps de la route");
    }

    /** Les rôles d'essai et les données, posés par le superutilisateur, après l'installation du schéma. */
    private static void preparer(Connection adm) throws SQLException {
        NOMS.put("aaaaaaaa-0000-0000-0000-000000000001", "a1");
        NOMS.put("aaaaaaaa-0000-0000-0000-000000000002", "a2");
        NOMS.put("aaaaaaaa-0000-0000-0000-000000000003", "a3");
        NOMS.put("bbbbbbbb-0000-0000-0000-000000000001", "b1");
        NOMS.put("bbbbbbbb-0000-0000-0000-000000000002", "b2");
        NOMS.put("cccccccc-0000-0000-0000-000000000001", "c1");
        NOMS.put("cccccccc-0000-0000-0000-000000000002", "c2");
        for (int n = 1; n <= 99; n++) {
            NOMS.put(idDeD(n), String.format("d%02d", n));
        }
        String[] ordres = {
            // Le rôle de connexion ordinaire, membre du rôle applicatif ; puis des rôles que l'hôte doit refuser.
            "CREATE ROLE dv_lec_web LOGIN",
            "GRANT dv_lec_app TO dv_lec_web",
            "CREATE ROLE dv_lec_bypass LOGIN BYPASSRLS",
            "GRANT dv_lec_app TO dv_lec_bypass",
            "CREATE ROLE dv_lec_proprio LOGIN",
            "GRANT dv_lec_app TO dv_lec_proprio",
            "CREATE ROLE dv_lec_membre LOGIN",
            "GRANT dv_lec_app TO dv_lec_membre",
            "GRANT dv_lec_proprio TO dv_lec_membre",
            "CREATE ROLE dv_lec_autre LOGIN",
            "CREATE ROLE dv_lec_herite LOGIN NOINHERIT",
            "GRANT dv_lec_app TO dv_lec_herite",
            // un rôle BYPASSRLS sans connexion, et un rôle de connexion qui en est membre (SET ROLE).
            "CREATE ROLE dv_lec_grand NOLOGIN BYPASSRLS",
            "CREATE ROLE dv_lec_petit LOGIN",
            "GRANT dv_lec_app TO dv_lec_petit",
            "GRANT dv_lec_grand TO dv_lec_petit",
            Jetable.ARMER,
            // des empreintes faites par l'hôte (Empreintes), jamais un mot de passe en clair.
            "INSERT INTO \"public\".\"User\"(\"id\", \"email\", \"password\") VALUES"
                + " ('" + A + "', 'a@exemple.test', '" + empreinte("motdepasseA-123") + "'),"
                + " ('" + B + "', 'b@exemple.test', '" + empreinte("motdepasseB-456") + "'),"
                + " ('" + C + "', 'c@exemple.test', '" + empreinte("motdepasseA-123") + "'),"
                + " ('" + D + "', 'd@exemple.test', '" + empreinte("motdepasseB-456") + "')",
            // a3 : des caractères de 2, 3 et 4 octets dans le titre ; un saut de ligne et une tabulation dans le corps. b1 : un
            // corps vide. b2 est partagée avec A (Share).
            "INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\") VALUES"
                + " ('aaaaaaaa-0000-0000-0000-000000000001', '" + A + "', 'note a1 privee', 'corps a1', false),"
                + " ('aaaaaaaa-0000-0000-0000-000000000002', '" + A + "', 'note a2 publique', 'corps a2', true),"
                + " ('aaaaaaaa-0000-0000-0000-000000000003', '" + A + "', 'note a3 ' || chr(233) || ' ' || chr(20013)"
                + " || ' ' || chr(128512), 'ligne 1' || chr(10) || 'ligne 2' || chr(9) || 'fin', false),"
                + " ('bbbbbbbb-0000-0000-0000-000000000001', '" + B + "', 'note b1 privee', '', false),"
                + " ('bbbbbbbb-0000-0000-0000-000000000002', '" + B + "', 'note b2 partagee avec A', 'corps b2', false),"
                + " ('cccccccc-0000-0000-0000-000000000001', '" + C + "', 'note c1 privee', 'corps c1', false),"
                + " ('cccccccc-0000-0000-0000-000000000002', '" + C + "', 'note c2 publique', 'corps c2', true)",
            // D : 98 notes privées aux textes les plus longs, en caractères de 4 octets ; avec les 2 publiques, 100.
            "INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\")"
                + " SELECT ('dddddddd-0000-0000-0000-' || pg_catalog.lpad(n::pg_catalog.text, 12, '0'))::pg_catalog.uuid,"
                + " '" + D + "', pg_catalog.repeat(chr(128512), 200), pg_catalog.repeat(chr(128512), 20000), false"
                + " FROM pg_catalog.generate_series(1, 98) AS n",
            "INSERT INTO \"public\".\"Share\"(\"id\", \"note\", \"owner\", \"with\") VALUES"
                + " ('eeeeeeee-0000-0000-0000-000000000001', 'bbbbbbbb-0000-0000-0000-000000000002', '" + B + "', '"
                + A + "')",
        };
        for (String o : ordres) {
            executer(adm, o);
        }
    }

    private static void etatDeLaBase(Connection adm) throws SQLException {
        long tous = lignesAdmin(adm, sql).size();
        long cr = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Note\" WHERE pg_catalog.strpos(\"title\" ||"
                + " \"body\", chr(13)) > 0");
        String rls = texte(adm, "SELECT c.relrowsecurity::pg_catalog.text || ',' || c.relforcerowsecurity::pg_catalog.text"
                + " || ',' || pg_catalog.pg_get_userbyid(c.relowner) FROM pg_catalog.pg_class AS c WHERE c.oid ="
                + " '\"public\".\"Note\"'::pg_catalog.regclass");
        ligne(tous == 105 && cr == 0 && rls.equals("true,true,postgres"), "G03", "donnees", "le schema installe, puis 4"
                + " utilisateurs et 105 notes : le texte de la requete, lance par le superutilisateur (qui passe outre les"
                + " regles), en rend " + tous + " ; " + cr + " texte avec un retour chariot (la lecture de la sortie de"
                + " psql suppose qu'il n'y en a aucun : psql ecrit chaque saut de ligne en CR LF sous Windows) ; Note :"
                + " ENABLE, FORCE, proprietaire = " + rls);
        String attributs = texte(adm, "SELECT r.rolsuper::pg_catalog.text || ',' || r.rolbypassrls::pg_catalog.text || ','"
                + " || pg_catalog.pg_has_role(r.oid, c.relowner, 'MEMBER')::pg_catalog.text || ',' ||"
                + " pg_catalog.pg_has_role(r.oid, a.oid, 'USAGE')::pg_catalog.text FROM pg_catalog.pg_roles AS r,"
                + " pg_catalog.pg_roles AS a, pg_catalog.pg_class AS c WHERE r.rolname = '" + WEB + "' AND a.rolname = '"
                + APP + "' AND c.oid = '\"public\".\"Note\"'::pg_catalog.regclass");
        ligne(attributs.equals("false,false,false,true"), "G04", "role", "le role de connexion " + WEB + ", par une requete"
                + " sur pg_roles (superutilisateur, BYPASSRLS, membre du proprietaire de Note, droits de " + APP + ") : "
                + attributs + " ; rien qui contourne les regles");
    }


    private static void lectures(Connection adm, Hote h, Connection web, List<List<String>> mA, List<List<String>> mB)
            throws Exception {
        Base b = h.base();
        Hote.Issue iA = h.appelerSousUneIdentiteDEssai(ROUTE, A);
        comparer("G06", "GET /notes sous l'identite d'essai A", iA, mA, 5);
        Hote.Issue iB = h.appelerSousUneIdentiteDEssai(ROUTE, B);
        comparer("G07", "GET /notes sous l'identite d'essai B", iB, mB, 4);

        List<String> nA = nomsDe(iA);
        List<String> nB = nomsDe(iB);
        boolean isole = nA.containsAll(List.of("a1", "a2", "a3", "b2", "c2")) && !nA.contains("b1") && !nA.contains("c1")
                && nB.containsAll(List.of("b1", "b2", "a2", "c2")) && !nB.contains("a1") && !nB.contains("a3")
                && !nB.contains("c1");
        ligne(isole, "G08", "lecture", "l'isolement vient de la regle de lecture, pas d'un filtre de l'hote : un seul texte,"
                + " sans WHERE, pour A et pour B ; A voit ses notes, les publiques et b2 (partagee avec lui), ni b1 ni c1 ;"
                + " B ne voit ni a1, ni a3, ni c1 ; le superutilisateur en voit 105 (G03)");

        String e = etat(adm, b.pid());
        String[] s = sessionBrute(web);
        boolean propre = e.equals(REPOS) && (s[0] == null || s[0].isEmpty()) && "0".equals(s[1]) && "off".equals(s[2])
                && "2".equals(s[3]);
        ligne(propre, "G09", "transaction", "apres l'appel : connexion " + e + " (pg_stat_activity, pg_locks) ; sur la meme"
                + " connexion, hors de l'hote : app.user_id = " + montre(s[0]) + ", statement_timeout = " + s[1]
                + ", transaction_read_only = " + s[2] + ", notes visibles = " + s[3] + " (les publiques) : ce que l'hote"
                + " pose est LOCAL a la transaction de l'appel, rien n'en reste dans la session");

        boolean suite = true;
        StringBuilder vu = new StringBuilder();
        for (UUID u : new UUID[] {A, B, A, B, B, A}) {
            Hote.Issue i = h.appelerSousUneIdentiteDEssai(ROUTE, u);
            boolean bon = i.lignes() != null && triees(i.lignes()).equals(triees(u.equals(A) ? mA : mB));
            suite &= bon;
            vu.append(u.equals(A) ? "A" : "B").append(bon ? " = " : " != ").append(i.lignes() == null ? i.dire()
                    : i.lignes().size()).append(" ; ");
        }
        ligne(suite, "G10", "transaction", "six appels de suite sur la meme connexion, A B A B B A : chacun rend les lignes"
                + " de son identite, celles du SELECT a la main (" + vu.toString().replaceAll(" ; $", "") + ") :"
                + " l'identite d'un appel ne passe pas au suivant");

        // La note de A à la plus petite clé est d'abord réécrite telle quelle par le superutilisateur (UPDATE ... SET title =
        // title) : sa nouvelle version va après les autres dans la table, et un parcours sans ORDER BY la rendrait la dernière.
        List<String> cles = new ArrayList<>();
        if (iA.lignes() != null) {
            for (List<String> x : iA.lignes()) {
                cles.add(x.get(0));
            }
        }
        List<String> triee = new ArrayList<>(cles);
        Collections.sort(triee);
        if (!triee.isEmpty()) {
            executer(adm, "UPDATE \"public\".\"Note\" SET \"title\" = \"title\" WHERE \"id\" = '" + triee.get(0) + "'");
        }
        Hote.Issue iA2 = h.appelerSousUneIdentiteDEssai(ROUTE, A);
        List<String> cles2 = new ArrayList<>();
        if (iA2.lignes() != null) {
            for (List<String> x : iA2.lignes()) {
                cles2.add(x.get(0));
            }
        }
        // L'ordre de la table elle-même (un parcours séquentiel, OFFSET 0 : pas d'index), avec la place de chaque ligne.
        String sansOrdre = triee.isEmpty() ? "" : texte(adm, "SELECT pg_catalog.string_agg(pg_catalog.left(x.\"title\", 7)"
                + " || '@' || x.ctid::pg_catalog.text, ' ') FROM (SELECT \"id\", \"title\", ctid FROM \"public\".\"Note\""
                + " OFFSET 0) AS x WHERE x.\"id\"::pg_catalog.text IN ('" + String.join("', '", triee) + "')");
        boolean ordre = iA.lignes() != null && iA.lignes().equals(mA) && iA2.lignes() != null
                && iA2.lignes().equals(mA) && cles.equals(triee) && cles2.equals(triee) && !cles.isEmpty();
        ligne(ordre, "G92", "lecture", "l'ordre des lignes : sous A, " + cles.size() + " lignes dans l'ordre de leur"
                + " id (" + String.join(" ", nA) + "), les memes, dans le meme ordre, que le SELECT a la main (ORDER BY \"id\")"
                + " ; la premiere reecrite par le superutilisateur (sans ORDER BY, la table les rend maintenant ainsi : "
                + sansOrdre + "), un second appel les rend dans le meme ordre : la requete est " + sql);
    }


    private static void grandesLectures(Connection adm, Hote h, Base b) throws Exception {
        List<List<String>> mD = manuel(D.toString(), "D");
        Hote.Issue iD = h.appelerSousUneIdentiteDEssai(ROUTE, D);
        boolean ok = comparer("G11", "GET /notes sous D (98 notes de 200 et 20 000 caracteres de 4 octets, et les 2"
                + " publiques)", iD, mD, 100);
        if (ok) {
            long octets = 0;
            for (List<String> l : iD.lignes()) {
                octets += 49 + l.get(2).getBytes(StandardCharsets.UTF_8).length + l.get(3).getBytes(StandardCharsets.UTF_8)
                        .length;
            }
            ligne(octets <= ZONE_NOTE && octets > 7_900_000, "G11b", "plafond", "les 100 lignes de D font " + octets
                    + " octets dans la memoire du module (blocs et textes), pour une zone de " + ZONE_NOTE + " octets,"
                    + " celle que le compilateur calcule depuis les bornes des textes");
        }
        executer(adm, "INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\") VALUES ('"
                + idDeD(99) + "', '" + D + "', 'note d99', 'la cent unieme', false)");
        Hote.Issue i101 = h.appelerSousUneIdentiteDEssai(ROUTE, D);
        String e101 = etat(adm, b.pid());
        executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"id\" = '" + idDeD(99) + "'");
        Hote.Issue i100 = h.appelerSousUneIdentiteDEssai(ROUTE, D);
        boolean refus = i101.genre().equals("base") && i101.detail() != null
                && i101.detail().contains("plus de 100 lignes visibles") && i101.lignes() == null;
        boolean ensuite = i100.lignes() != null && triees(i100.lignes()).equals(triees(mD));
        ligne(refus && e101.equals(REPOS) && ensuite, "G12", "plafond", "une 101e note visible par D : " + i101.dire()
                + " ; aucune ligne rendue (rien n'est tronque), connexion " + e101 + " ; la note retiree, D relit ses"
                + " 100 lignes (" + (i100.lignes() == null ? i100.dire() : i100.lignes().size() + " ligne(s)") + ")");
        executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"author\" = '" + D + "'");
    }


    private static void sansUtilisateur(Connection adm, Hote h) throws Exception {
        // Le compilateur refuse une route sans `connected` sur cette table (S014) : le manifeste est changé à la main.
        Path d = dossier("anonyme", Files.readAllBytes(dossierCompile.resolve("module.wasm")), manifeste.replace(
                "\nlecture\tGET /notes\tNote.all\tconnecte\n", "\nlecture\tGET /notes\tNote.all\tanonyme\n").replace(
                "\nroute\tGET /notes\t-\tList<Note>\tconnecte\n", "\nroute\tGET /notes\t-\tList<Note>\tanonyme\n"));
        Hote ha = charger(d, TEMPS);
        ha.brancher(connexion(WEB));
        List<List<String>> m0 = manuel("", "anonyme");
        Hote.Issue i = ha.appelerSousUneIdentiteDEssai(ROUTE, null);
        comparer("G13", "la meme route sans `connected` (manifeste change a la main, le compilateur la refuse : S014),"
                + " sans identite : app.user_id vide", i, m0, 2);
        Hote.Issue sans = h.appelerSousUneIdentiteDEssai(ROUTE, null);
        Hote.Issue avec = ha.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(sans.genre().equals("avant") && avec.genre().equals("avant") && sans.lignes() == null && avec.lignes() == null,
                "G14", "identite", "GET /notes (connected) sans identite : " + sans.dire() + " ; la route sans `connected`"
                + " avec une identite : " + avec.dire());
        ligne(etat(adm, ha.base().pid()).equals(REPOS), "G14b", "transaction", "apres ces appels, la connexion de l'hote"
                + " sans utilisateur : " + etat(adm, ha.base().pid()));
    }


    private static void lectureSeule(Connection adm, Base b, Connection web) throws Exception {
        String insertion = "INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\") VALUES"
                + " ('aaaaaaaa-0000-0000-0000-0000000000ff', '" + A + "', 'ecriture d''essai', '', false)";
        String dansLHote;
        b.commencer(A.toString(), System.nanoTime() + TEMPS * 1_000_000L);
        try {
            executer(web, insertion);
            dansLHote = "acceptee";
        } catch (SQLException e) {
            dansLHote = "refusee, SQLSTATE " + e.getSQLState();
        } finally {
            b.finir();
        }
        // Témoin : la même insertion, par le même rôle, dans une transaction ordinaire sous A, est admise par la règle
        // d'écriture ; elle est annulée aussitôt.
        String temoin;
        try (Connection t = connexion(WEB)) {
            t.setAutoCommit(false);
            executer(t, "SET LOCAL app.user_id = '" + A + "'");
            try {
                executer(t, insertion);
                temoin = "acceptee";
            } catch (SQLException e) {
                temoin = "refusee, SQLSTATE " + e.getSQLState();
            } finally {
                t.rollback();
            }
        }
        long restes = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Note\" WHERE \"id\" ="
                + " 'aaaaaaaa-0000-0000-0000-0000000000ff'");
        ligne(dansLHote.equals("refusee, SQLSTATE 25006") && temoin.equals("acceptee") && restes == 0
                && etat(adm, b.pid()).equals(REPOS), "G15", "transaction", "une insertion dans la transaction d'un appel"
                + " (Base.commencer sous A) : " + dansLHote + " (25006 : transaction en lecture seule) ; la meme, par le"
                + " meme role, dans une transaction ordinaire sous A : " + temoin + ", puis annulee ; " + restes
                + " ligne gardee ; connexion de l'hote " + etat(adm, b.pid()));
    }


    private static void demarrages(Connection adm, List<List<String>> mA) throws Exception {
        Hote hr = charger(dossierCompile, TEMPS);
        refusDuDemarrage("G16", hr, "postgres, superutilisateur", connexion("postgres"), "est superutilisateur");
        refusDuDemarrage("G17", hr, "dv_lec_bypass, BYPASSRLS, membre de " + APP, connexion("dv_lec_bypass"),
                "a BYPASSRLS");
        executer(adm, "ALTER TABLE \"public\".\"Note\" OWNER TO dv_lec_proprio");
        try {
            refusDuDemarrage("G18", hr, "dv_lec_proprio, proprietaire de Note (la table lui est donnee le temps de"
                    + " l'essai), membre de " + APP, connexion("dv_lec_proprio"), "est proprietaire de la table Note");
            refusDuDemarrage("G19", hr, "dv_lec_membre, membre du proprietaire de Note et de " + APP,
                    connexion("dv_lec_membre"), "ou membre de son proprietaire");
        } finally {
            executer(adm, "ALTER TABLE \"public\".\"Note\" OWNER TO postgres");
        }
        refusDuDemarrage("G20", hr, "dv_lec_autre, qui n'est pas membre de " + APP, connexion("dv_lec_autre"),
                "n'a pas les droits du role applicatif");
        refusDuDemarrage("G21", hr, "dv_lec_herite, membre de " + APP + " mais NOINHERIT", connexion("dv_lec_herite"),
                "n'a pas les droits du role applicatif");
        Connection c = connexion(WEB);
        executer(c, "SET ROLE " + APP);
        refusDuDemarrage("G22", hr, WEB + " apres SET ROLE " + APP, c, "n'est pas celui de la session");
        c = connexion(WEB);
        executer(c, "SET app.user_id = '" + A + "'");
        refusDuDemarrage("G23", hr, WEB + " avec app.user_id pose pour la session", c,
                "app.user_id est deja pose pour la session");
        c = connexion(WEB);
        executer(c, "SET row_security = off");
        refusDuDemarrage("G24", hr, WEB + " avec row_security = off", c, "row_security vaut off");
        c = connexion(WEB);
        c.setAutoCommit(false);
        refusDuDemarrage("G25", hr, WEB + " hors de la validation automatique", c, "pas en validation automatique");
        c = connexion(WEB);
        c.close();
        refusDuDemarrage("G26", hr, WEB + ", connexion fermee", c, "est fermee");
        executer(adm, "ALTER TABLE \"public\".\"Note\" NO FORCE ROW LEVEL SECURITY");
        try {
            refusDuDemarrage("G27", hr, WEB + ", la securite par ligne de Note non forcee (NO FORCE le temps de l'essai)",
                    connexion(WEB), "n'est pas active et forcee");
        } finally {
            executer(adm, "ALTER TABLE \"public\".\"Note\" FORCE ROW LEVEL SECURITY");
        }
        hr.brancher(connexion(WEB));
        Hote.Issue i = hr.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(i.lignes() != null && triees(i.lignes()).equals(triees(mA)), "G27b", "demarrage", "apres ces refus, le meme"
                + " hote branche sur " + WEB + " lit sous A comme le SELECT a la main : " + i.dire());
    }

    private static void refusDuDemarrage(String id, Hote h, String quoi, Connection c, String attendu) {
        String vu;
        boolean refuse;
        try {
            h.brancher(c);
            vu = "ACCEPTE";
            refuse = false;
        } catch (Hote.Refuse e) {
            vu = e.getMessage();
            refuse = true;
            // Refusée, la connexion n'est pas gardée par l'hôte : le banc la ferme aussitôt.
            fermer(c);
        }
        ligne(refuse && vu.contains(attendu), id, "demarrage", quoi + " : " + vu);
    }


    private static void incidents(Connection adm, List<List<String>> mA) throws Exception {
        Journal j1 = new Journal(connexion(WEB));
        Hote h1 = charger(fautif("G28", lire(ZONE_NOTE, o(0x00, 0x0B))), TEMPS);
        h1.brancher(j1.connexion());
        int pid1 = h1.base().pid();
        j1.appels.clear();
        Hote.Issue i1 = h1.appelerSousUneIdentiteDEssai(ROUTE, A);
        String e1 = etat(adm, pid1);
        ligne(i1.genre().equals("piege") && j1.appels.equals(List.of("rollback")) && e1.equals(REPOS), "G28",
                "transaction", "le module lit les notes de A puis s'arrete sur un piege (unreachable) : " + i1.dire() + " ;"
                + " appels de l'hote a la connexion : " + j1.appels + " (aucun commit) ; connexion " + e1);
        liberer();

        Journal j2 = new Journal(connexion(WEB));
        Hote h2 = charger(fautif("G29", lire(ZONE_NOTE, o(0x03, 0x40, 0x0C, u(0), 0x0B, 0x41, s(0), 0x20, u(0), 0x0B))),
                TEMPS);
        h2.brancher(j2.connexion());
        int pid2 = h2.base().pid();
        j2.appels.clear();
        Hote.Issue i2 = h2.appelerSousUneIdentiteDEssai(ROUTE, A);
        String e2 = etat(adm, pid2);
        ligne(i2.genre().equals("temps") && j2.appels.equals(List.of("rollback")) && e2.equals(REPOS)
                && Hote.raisonDuMalade() == null, "G29", "transaction", "le module lit puis boucle sans fin : " + i2.dire()
                + " ; appels a la connexion : " + j2.appels + " ; connexion " + e2 + " ; hote sain");
        liberer();

        Hote ht = charger(dossierCompile, 1500);
        ht.brancher(connexion(WEB));
        Base bt = ht.base();
        Connection verrou = verrouiller();
        Hote.Issue it;
        String et;
        String s30;
        try {
            it = ht.appelerSousUneIdentiteDEssai(ROUTE, A);
            s30 = bt.dernierEtat();
            et = etat(adm, bt.pid());
        } finally {
            lever(verrou);
        }
        Hote.Issue apres = ht.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(it.genre().equals("temps") && "57014".equals(s30) && et.equals(REPOS) && apres.lignes() != null
                && triees(apres.lignes()).equals(triees(mA)), "G30", "transaction", "temps maximal 1500 ms, Note"
                + " verrouillee (ACCESS EXCLUSIVE) : " + it.dire() + " ; SQLSTATE de la cause, vu par le banc seulement : "
                + s30 + " (statement_timeout, pose LOCAL par l'hote) ; connexion " + et + " pendant que le verrou tient"
                + " encore ; verrou leve, l'appel suivant lit sous A : " + apres.dire());
        liberer();

        Hote hw = charger(dossierCompile, 5000);
        hw.brancher(connexion(WEB));
        int pidw = hw.base().pid();
        verrou = verrouiller();
        AtomicReference<Hote.Issue> iw = new AtomicReference<>();
        Thread t = appelEnFond(hw, iw);
        String vu;
        try {
            vu = attendreLeVerrou(adm, pidw);
        } finally {
            lever(verrou);
        }
        t.join(10_000);
        Hote.Issue rw = iw.get();
        ligne(sql.equals(vu) && rw != null && rw.lignes() != null && triees(rw.lignes()).equals(triees(mA)), "G31",
                "requete", "pendant l'appel, pg_stat_activity.query de la connexion de l'hote : " + montre(vu) + " ;"
                + " exactement le texte du manifeste (requete preparee, texte fixe, rien d'assemble) ; verrou leve, l'appel"
                + " : " + (rw == null ? "aucune issue" : rw.dire()) + ", les lignes du SELECT a la main");
        liberer();

        Hote hp = charger(dossierCompile, 5000);
        hp.brancher(connexion(WEB));
        Base bp = hp.base();
        verrou = verrouiller();
        AtomicReference<Hote.Issue> ip = new AtomicReference<>();
        t = appelEnFond(hp, ip);
        boolean coupee;
        try {
            attendreLeVerrou(adm, bp.pid());
            coupee = "true".equals(texte(adm, "SELECT pg_catalog.pg_terminate_backend(" + bp.pid() + ")::pg_catalog.text"));
        } finally {
            lever(verrou);
        }
        t.join(10_000);
        Hote.Issue rp = ip.get();
        Hote.Issue ensuite = hp.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(coupee && rp != null && rp.genre().equals("base") && Base.PANNE.equals(rp.detail()) && sansTrace(rp)
                && bp.perdue() && ensuite.genre().equals("avant") && ensuite.detail().contains("perdue"), "G32", "panne",
                "connexion coupee par la base pendant la lecture : " + (rp == null ? "aucune issue" : rp.dire()) + " (le"
                + " message fixe, sans texte du serveur, ni pile, ni SQLSTATE ; SQLSTATE de la cause, vu par le banc"
                + " seulement : " + bp.dernierEtat() + ") ; l'appel suivant : " + ensuite.dire());
        hp.brancher(connexion(WEB));
        Hote.Issue rebranche = hp.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(rebranche.lignes() != null && triees(rebranche.lignes()).equals(triees(mA)), "G32b", "panne", "une connexion"
                + " neuve donnee par le banc (brancher) : l'hote relit sous A : " + rebranche.dire()
                + " ; il ne se reconnecte jamais seul");

        Base bp2 = hp.base();
        texte(adm, "SELECT pg_catalog.pg_terminate_backend(" + bp2.pid() + ")::pg_catalog.text");
        boolean partie = attendreLaFin(adm, bp2.pid());
        Hote.Issue r33 = hp.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(partie && r33.genre().equals("base") && Base.PANNE.equals(r33.detail()) && sansTrace(r33) && bp2.perdue(),
                "G33", "panne", "connexion coupee par la base entre deux appels : " + r33.dire() + " (SQLSTATE de la"
                + " cause, vu par le banc seulement : " + bp2.dernierEtat() + ")");
        liberer();

        Hote hs = charger(dossierCompile, TEMPS);
        hs.brancher(connexion(WEB));
        Base bs = hs.base();
        executer(adm, "ALTER TABLE \"public\".\"Note\" RENAME COLUMN \"title\" TO \"titre\"");
        Hote.Issue r34;
        String e34;
        String s34;
        try {
            r34 = hs.appelerSousUneIdentiteDEssai(ROUTE, A);
            s34 = bs.dernierEtat();
            e34 = etat(adm, bs.pid());
        } finally {
            executer(adm, "ALTER TABLE \"public\".\"Note\" RENAME COLUMN \"titre\" TO \"title\"");
        }
        Hote.Issue r34b = hs.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(r34.genre().equals("base") && "la base refuse la lecture : appel refuse, transaction annulee".equals(
                r34.detail()) && "42703".equals(s34) && e34.equals(REPOS) && r34b.lignes() != null
                && triees(r34b.lignes()).equals(triees(mA)), "G34", "panne", "la colonne title renommee apres le"
                + " demarrage : " + r34.dire() + " (SQLSTATE de la cause, vu par le banc seulement : " + s34 + ") ;"
                + " connexion " + e34 + " ; la colonne rendue, l'appel suivant : " + r34b.dire());
        liberer();

        Connection wu = connexion(WEB);
        Hote hu = charger(dossierCompile, TEMPS);
        hu.brancher(wu);
        executer(wu, "SET app.user_id = '" + A + "'");
        wu.commit();
        Hote.Issue r35 = hu.appelerSousUneIdentiteDEssai(ROUTE, B);
        Hote.Issue r35b = hu.appelerSousUneIdentiteDEssai(ROUTE, B);
        ligne(r35.genre().equals("base") && r35.detail().contains("app.user_id est deja pose au debut de la transaction")
                && r35.lignes() == null && hu.base().perdue() && r35b.genre().equals("avant"), "G35", "identite",
                "app.user_id = A pose pour la session apres le demarrage, puis un appel sous B : " + r35.dire()
                + " ; l'appel suivant : " + r35b.dire());
        liberer();
    }


    private static void derives(Connection adm, List<List<String>> mA) throws Exception {
        Hote hd = charger(dossierCompile, TEMPS);
        hd.brancher(connexion(WEB));
        executer(adm, "ALTER TABLE \"public\".\"Note\" ALTER COLUMN \"title\" TYPE pg_catalog.varchar(200)");
        Hote.Issue r48;
        String e48;
        try {
            r48 = hd.appelerSousUneIdentiteDEssai(ROUTE, A);
            e48 = etat(adm, hd.base().pid());
        } finally {
            executer(adm, "ALTER TABLE \"public\".\"Note\" ALTER COLUMN \"title\" TYPE pg_catalog.text");
        }
        Hote.Issue r48b = hd.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(r48.genre().equals("base") && r48.detail().contains("n'est pas title de type text") && r48.lignes() == null
                && e48.equals(REPOS) && r48b.lignes() != null && triees(r48b.lignes()).equals(triees(mA)), "G48", "derive",
                "le type de title passe a varchar(200) apres le demarrage : " + r48.dire() + " ; connexion " + e48
                + " ; le type rendu, l'appel suivant : " + r48b.dire());
        liberer();

        Hote hn = charger(dossierCompile, TEMPS);
        hn.brancher(connexion(WEB));
        executer(adm, "ALTER TABLE \"public\".\"Note\" ALTER COLUMN \"body\" DROP NOT NULL");
        Hote.Issue r49;
        String e49;
        try {
            executer(adm, "UPDATE \"public\".\"Note\" SET \"body\" = NULL WHERE \"id\" ="
                    + " 'aaaaaaaa-0000-0000-0000-000000000001'");
            r49 = hn.appelerSousUneIdentiteDEssai(ROUTE, A);
            e49 = etat(adm, hn.base().pid());
            refusDuDemarrage("G49b", charger(dossierCompile, TEMPS), "un nouvel hote, la colonne body admettant NULL",
                    connexion(WEB), "la colonne body de la table Note admet NULL dans la base");
        } finally {
            executer(adm, "UPDATE \"public\".\"Note\" SET \"body\" = 'corps a1' WHERE \"id\" ="
                    + " 'aaaaaaaa-0000-0000-0000-000000000001'");
            executer(adm, "ALTER TABLE \"public\".\"Note\" ALTER COLUMN \"body\" SET NOT NULL");
        }
        Hote.Issue r49c = hn.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(r49.genre().equals("base") && r49.detail().contains("colonne body de la table Note")
                && r49.detail().contains("valeur absente (NULL)") && r49.lignes() == null && e49.equals(REPOS)
                && r49c.lignes() != null && triees(r49c.lignes()).equals(triees(mA)), "G49", "derive", "body admet NULL"
                + " apres le demarrage, et a1 n'a plus de corps : " + r49.dire() + " ; connexion " + e49 + " ; la valeur"
                + " et NOT NULL rendus, l'appel suivant : " + r49c.dire());
        liberer();

        executer(adm, "CREATE DATABASE dv_lecture_l1 ENCODING 'LATIN1' LOCALE 'C' TEMPLATE template0");
        try {
            Connection l1 = DriverManager.getConnection(urlDeLHote(WEB, "dv_lecture_l1"));
            OUVERTES.add(l1);
            connexionsOuvertes++;
            refusDuDemarrage("G50", charger(dossierCompile, TEMPS), WEB + " sur dv_lecture_l1, base vide en LATIN1", l1,
                    "encodage LATIN1 du serveur, UTF8 du client : l'hote n'admet que UTF8");
            liberer();
        } finally {
            executer(adm, "DROP DATABASE IF EXISTS dv_lecture_l1 WITH (FORCE)");
        }
    }

    /** Une connexion du superutilisateur qui tient Note sous ACCESS EXCLUSIVE, jusqu'à son rollback. */
    private static Connection verrouiller() throws SQLException {
        Connection v = connexion("postgres");
        v.setAutoCommit(false);
        executer(v, "LOCK TABLE \"public\".\"Note\" IN ACCESS EXCLUSIVE MODE");
        return v;
    }

    /** Lève le verrou (rollback) et ferme sa connexion. */
    private static void lever(Connection verrou) throws SQLException {
        verrou.rollback();
        verrou.close();
    }

    private static Thread appelEnFond(Hote h, AtomicReference<Hote.Issue> issue) {
        return appelEnFond(h, issue, A);
    }

    private static Thread appelEnFond(Hote h, AtomicReference<Hote.Issue> issue, UUID qui) {
        Thread t = new Thread(() -> issue.set(h.appelerSousUneIdentiteDEssai(ROUTE, qui)), "essai-appel");
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** Attend (3 s au plus) que la connexion de pid attende un verrou ; rend le texte qu'elle exécute, ou null. */
    private static String attendreLeVerrou(Connection adm, int pid) throws SQLException, InterruptedException {
        long fin = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < fin) {
            try (PreparedStatement p = adm.prepareStatement("SELECT wait_event_type, query FROM"
                    + " pg_catalog.pg_stat_activity WHERE pid = ?")) {
                p.setInt(1, pid);
                try (ResultSet r = p.executeQuery()) {
                    if (r.next() && "Lock".equals(r.getString(1))) {
                        return r.getString(2);
                    }
                }
            }
            Thread.sleep(20);
        }
        return null;
    }

    /** Attend (3 s au plus) que la connexion de pid ait quitté pg_stat_activity. */
    private static boolean attendreLaFin(Connection adm, int pid) throws SQLException, InterruptedException {
        long fin = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < fin) {
            if (nombre(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_stat_activity WHERE pid = " + pid) == 0) {
                return true;
            }
            Thread.sleep(20);
        }
        return false;
    }

    /** Rien de l'intérieur dans ce que l'hôte dit : ni classe Java, ni pilote, ni état ou texte du serveur. */
    private static boolean sansTrace(Hote.Issue i) {
        String d = i.dire();
        for (String x : new String[] {"Exception", "org.postgresql", "SQLSTATE", "FATAL", "ERROR", "terminating", "57P",
            "08006", ".java"}) {
            if (d.contains(x)) {
                return false;
            }
        }
        return true;
    }


    /** Ce qu'un essai fait : sur la base, par le superutilisateur (adm), ou sur la connexion de l'hôte (web). */
    private interface Changement {
        void faire(Connection adm, Connection web) throws SQLException;
    }

    private static final Changement RIEN = (a, w) -> {
    };

    private static Changement sql(String... ordres) {
        return (a, w) -> {
            for (String o : ordres) {
                executer(a, o);
            }
        };
    }

    /** La politique `nom` de Note telle que schema.sql la crée : sa ligne CREATE POLICY, sans le point-virgule. */
    private static String politiqueDuSchema(String nom) throws IOException {
        String debut = "CREATE POLICY \"" + nom + "\" ON \"public\".\"Note\" ";
        for (String l : Files.readAllLines(dossierCompile.resolve("schema.sql"), StandardCharsets.UTF_8)) {
            if (l.startsWith(debut) && l.endsWith(";")) {
                return l.substring(0, l.length() - 1);
            }
        }
        throw new IllegalStateException("la politique " + nom + " de Note est absente de schema.sql");
    }

    /** La clause USING d'une politique de lecture du schéma (elle n'a pas de WITH CHECK) : de `USING` à la fin. */
    private static String usingDe(String politique) {
        return politique.substring(politique.indexOf(" USING ") + 1);
    }

    private static void etats(Connection adm, List<List<String>> mA) throws Exception {
        String n = "\"public\".\"Note\"";
        String bypass = "superutilisateur ou a BYPASSRLS";
        String politiques = "les politiques de la table Note ne sont pas celles du schema compile";
        String lecture1 = politiqueDuSchema("read$1");
        String lecture2 = politiqueDuSchema("read$2");
        String modification = politiqueDuSchema("update$1");
        // Après le démarrage : chaque contrôle du démarrage est refait dans la transaction de l'appel.
        apres(adm, "G55", "ALTER ROLE " + WEB + " BYPASSRLS", B, sql("ALTER ROLE " + WEB + " BYPASSRLS"),
                sql("ALTER ROLE " + WEB + " NOBYPASSRLS"), bypass);
        apres(adm, "G56", "GRANT dv_lec_grand (BYPASSRLS) TO " + WEB, A, sql("GRANT dv_lec_grand TO " + WEB),
                sql("REVOKE dv_lec_grand FROM " + WEB), bypass);
        apres(adm, "G58", "SET ROLE " + APP + " sur la connexion de l'hote, par celui qui la donne", A, (a, w) -> {
            executer(w, "SET ROLE " + APP);
            w.commit();
        }, RIEN, "le role courant n'est pas celui de la session");
        apres(adm, "G59", "la connexion remise en validation automatique (setAutoCommit(true)) par celui qui la donne", A,
                (a, w) -> w.setAutoCommit(true), RIEN, "validation automatique");
        apres(adm, "G60", "REVOKE " + APP + " FROM " + WEB, A, sql("REVOKE " + APP + " FROM " + WEB),
                sql("GRANT " + APP + " TO " + WEB), "n'a pas les droits du role applicatif");
        apres(adm, "G61", "SET row_security = off sur la connexion de l'hote, par celui qui la donne", A, (a, w) -> {
            executer(w, "SET row_security = off");
            w.commit();
        }, RIEN, "row_security n'est pas on");
        apres(adm, "G62", "ALTER TABLE Note DISABLE ROW LEVEL SECURITY", B, sql("ALTER TABLE " + n + " DISABLE ROW LEVEL"
                + " SECURITY"), sql("ALTER TABLE " + n + " ENABLE ROW LEVEL SECURITY"), "n'est pas active et forcee (ENABLE"
                + " et FORCE ROW LEVEL SECURITY) sur la table Note");
        apres(adm, "G62b", "ALTER TABLE Share DISABLE ROW LEVEL SECURITY (une table que la lecture de Note ne nomme pas,"
                + " mais que sa politique read$2 lit)", B, sql("ALTER TABLE \"public\".\"Share\" DISABLE ROW LEVEL SECURITY"),
                sql("ALTER TABLE \"public\".\"Share\" ENABLE ROW LEVEL SECURITY"), "n'est pas active et forcee (ENABLE et"
                + " FORCE ROW LEVEL SECURITY) sur la table Share");
        // les politiques, comparées à celles du schéma compilé (nombre, noms, commandes, rôle, PERMISSIVE, clauses), et leur
        // texte à celui du démarrage.
        String tout = "CREATE POLICY \"dv_tout\" ON " + n + " FOR SELECT TO " + APP + " USING (true)";
        apres(adm, "G64", "une politique PERMISSIVE de plus, " + tout, B, sql(tout), sql("DROP POLICY \"dv_tout\" ON " + n),
                politiques);
        apres(adm, "G66", "ALTER POLICY \"read$1\" ON Note USING (true)", B, sql("ALTER POLICY \"read$1\" ON " + n
                + " USING (true)"), sql("ALTER POLICY \"read$1\" ON " + n + " " + usingDe(lecture1)),
                "le texte d'une politique de la table Note n'est plus celui du demarrage");
        apres(adm, "G67", "ALTER POLICY \"read$1\" ON Note TO PUBLIC", B, sql("ALTER POLICY \"read$1\" ON " + n
                + " TO PUBLIC"), sql("ALTER POLICY \"read$1\" ON " + n + " TO " + APP), "vise d'autres roles que le role"
                + " applicatif");
        apres(adm, "G68", "DROP POLICY \"read$2\" ON Note (une politique de moins)", A, sql("DROP POLICY \"read$2\" ON "
                + n), sql(lecture2), politiques);
        // L'appel est refusé AVANT la lecture : sa requête n'est pas même envoyée (comptée sur une connexion d'essai), aucune
        // ligne hors de la règle ne sort de la base. Celui d'après la lecture refuserait aussi, mais après que la base les a
        // rendues.
        AtomicInteger lues = new AtomicInteger();
        Connection vraie = connexion(WEB);
        Connection comptee = relayer(Connection.class, vraie, (m, a) -> {
            if (appel(m, a, "prepareStatement", sql)) {
                lues.incrementAndGet();
            }
            return TRANSMETTRE;
        });
        Hote h83 = charger(dossierCompile, TEMPS);
        h83.brancher(comptee);
        Hote.Issue i83;
        executer(adm, "ALTER ROLE " + WEB + " BYPASSRLS");
        try {
            i83 = h83.appelerSousUneIdentiteDEssai(ROUTE, B);
        } finally {
            executer(adm, "ALTER ROLE " + WEB + " NOBYPASSRLS");
        }
        ligne(i83.genre().equals("base") && i83.lignes() == null && i83.detail().contains(CHANGE)
                && i83.detail().contains(bypass) && h83.base().perdue() && lues.get() == 0, "G83", "etat", "ALTER ROLE "
                + WEB + " BYPASSRLS apres le demarrage, puis un appel sous B, sur une connexion d'essai qui compte les"
                + " requetes de la lecture preparees : " + i83.dire() + " ; requete de la lecture envoyee " + lues.get()
                + " fois (le controle d'avant la lecture refuse avant elle)");
        liberer();
        pendantLaLecture(adm);

        // Au démarrage.
        Hote hr = charger(dossierCompile, TEMPS);
        refusDuDemarrage("G57", hr, "dv_lec_petit, membre de " + APP + " et de dv_lec_grand (BYPASSRLS, sans connexion :"
                + " SET ROLE dv_lec_grand lui est permis)", connexion("dv_lec_petit"), bypass);
        executer(adm, "ALTER TABLE " + n + " DISABLE ROW LEVEL SECURITY");
        try {
            refusDuDemarrage("G63", hr, WEB + ", la securite par ligne de Note desactivee, FORCE garde (relrowsecurity"
                    + " faux, relforcerowsecurity vrai)", connexion(WEB), "n'est pas active et forcee");
        } finally {
            executer(adm, "ALTER TABLE " + n + " ENABLE ROW LEVEL SECURITY");
        }
        executer(adm, tout);
        try {
            refusDuDemarrage("G65", hr, WEB + ", une politique PERMISSIVE de plus sur Note (dv_tout, USING (true))",
                    connexion(WEB), politiques);
        } finally {
            executer(adm, "DROP POLICY \"dv_tout\" ON " + n);
        }
        executer(adm, "DROP POLICY \"read$2\" ON " + n);
        try {
            executer(adm, "CREATE POLICY \"read$2\" ON " + n + " AS RESTRICTIVE FOR SELECT TO " + APP + " "
                    + usingDe(lecture2));
            refusDuDemarrage("G69", hr, WEB + ", read$2 de Note recreee AS RESTRICTIVE (meme nom, meme commande, meme"
                    + " clause)", connexion(WEB), "AS RESTRICTIVE");
        } finally {
            executer(adm, "DROP POLICY IF EXISTS \"read$2\" ON " + n);
            executer(adm, lecture2);
        }
        executer(adm, "DROP POLICY \"update$1\" ON " + n);
        try {
            executer(adm, "CREATE POLICY \"update$1\" ON " + n + " FOR UPDATE TO " + APP + " USING (true)");
            refusDuDemarrage("G70", hr, WEB + ", update$1 de Note recreee sans WITH CHECK", connexion(WEB),
                    "USING et WITH CHECK");
        } finally {
            executer(adm, "DROP POLICY IF EXISTS \"update$1\" ON " + n);
            executer(adm, modification);
        }
        String autre = "\"public\".\"Autre\"";
        executer(adm, "CREATE TABLE " + autre + " (\"id\" pg_catalog.uuid NOT NULL)");
        try {
            executer(adm, "ALTER TABLE " + autre + " ENABLE ROW LEVEL SECURITY");
            executer(adm, "ALTER TABLE " + autre + " FORCE ROW LEVEL SECURITY");
            executer(adm, "GRANT SELECT (\"id\") ON " + autre + " TO " + APP);
            refusDuDemarrage("G71", aLaMain("G71", "Autre", 1, 100L * 16, 16, "id:Id", "\"id\""), "un module et un"
                    + " manifeste ecrits a la main qui lisent une table Autre, que la base a (ENABLE et FORCE ROW LEVEL"
                    + " SECURITY, sans politique) mais que schema.sql ne cree pas", connexion(WEB),
                    "n'est pas une table du schema compile");
        } finally {
            executer(adm, "DROP TABLE " + autre);
        }
        hr.brancher(connexion(WEB));
        Hote.Issue i = hr.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(i.lignes() != null && triees(i.lignes()).equals(triees(mA)), "G71b", "etat", "apres ces changements, tous"
                + " defaits (les politiques recreees par les lignes de schema.sql), le meme hote branche sur " + WEB
                + " lit sous A comme le SELECT a la main : " + i.dire());
        liberer();
    }

    /** Un hôte branché, un changement après le démarrage, puis un appel : refusé, la connexion n'est plus employée. */
    private static void apres(Connection adm, String id, String quoi, UUID qui, Changement faire, Changement defaire,
            String fragment) throws Exception {
        Hote h = charger(dossierCompile, TEMPS);
        Connection web = connexion(WEB);
        h.brancher(web);
        Base b = h.base();
        Hote.Issue i;
        String e;
        try {
            faire.faire(adm, web);
            i = h.appelerSousUneIdentiteDEssai(ROUTE, qui);
            e = etat(adm, b.pid());
        } finally {
            defaire.faire(adm, web);
        }
        Hote.Issue ensuite = h.appelerSousUneIdentiteDEssai(ROUTE, qui);
        boolean ok = i.genre().equals("base") && i.lignes() == null && i.detail() != null
                && i.detail().contains(CHANGE) && i.detail().contains(fragment) && b.perdue()
                && ensuite.genre().equals("avant") && e.equals(REPOS);
        ligne(ok, id, "etat", quoi + ", apres le demarrage, puis un appel sous " + (qui.equals(A) ? "A" : "B") + " : "
                + i.dire() + " ; connexion " + e + " ; le changement defait, l'appel suivant : " + ensuite.dire());
        liberer();
    }

    private static void pendantLaLecture(Connection adm) throws Exception {
        Hote h = charger(dossierCompile, 5000);
        h.brancher(connexion(WEB));
        Base b = h.base();
        Connection admin = connexion("postgres");
        admin.setAutoCommit(false);
        executer(admin, "CREATE POLICY \"dv_plus\" ON \"public\".\"Note\" FOR SELECT TO " + APP + " USING (\"author\" = '"
                + C + "'::pg_catalog.uuid)");
        AtomicReference<Hote.Issue> issue = new AtomicReference<>();
        Thread t = appelEnFond(h, issue, B);
        String vu;
        try {
            vu = attendreLeVerrou(adm, b.pid());
        } finally {
            admin.commit();
        }
        t.join(10_000);
        executer(adm, "DROP POLICY \"dv_plus\" ON \"public\".\"Note\"");
        Hote.Issue i = issue.get();
        boolean ok = sql.equals(vu) && i != null && i.genre().equals("base") && i.lignes() == null
                && i.detail().contains(CHANGE)
                && i.detail().contains("les politiques de la table Note ne sont pas celles du schema compile") && b.perdue();
        ligne(ok, "G72", "etat", "CREATE POLICY dv_plus (USING author = C) dans une transaction du superutilisateur, qui"
                + " tient Note (ACCESS EXCLUSIVE) ; un appel sous B en attend le verrou (" + (vu == null ? "attente non vue"
                : "attente vue, texte du manifeste") + ") ; la transaction validee, la lecture la suit (B verrait c1) : "
                + (i == null ? "aucune issue" : i.dire()));
        liberer();
    }


    /** La valeur d'un appel transmis tel quel à l'objet du pilote (voir relayer). */
    private static final Object TRANSMETTRE = new Object();

    /** Ce que répond un objet du pilote enveloppé (relayer) : une valeur, ou TRANSMETTRE. */
    private interface Reponse {
        Object repondre(Method m, Object[] a) throws Throwable;
    }

    /** Un objet du pilote enveloppé : `f` répond à un appel, ou rend TRANSMETTRE pour le passer à l'objet vrai. */
    @SuppressWarnings("unchecked")
    private static <T> T relayer(Class<T> type, T vrai, Reponse f) {
        return (T) Proxy.newProxyInstance(EssaisBase.class.getClassLoader(), new Class<?>[] {type}, (proxy, m, a) -> {
            Object r = f.repondre(m, a);
            if (r != TRANSMETTRE) {
                return r;
            }
            try {
                return m.invoke(vrai, a);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    private static boolean appel(Method m, Object[] a, String nom, Object premier) {
        return m.getName().equals(nom) && (premier == null ? a == null || a.length == 0 : a != null && a.length == 1
                && premier.equals(a[0]));
    }

    private static void pilotes(List<List<String>> mA) throws Exception {
        // Une connexion d'essai remplace rollback par commit.
        Connection vraie = connexion(WEB);
        Connection validante = relayer(Connection.class, vraie, (m, a) -> {
            if (appel(m, a, "rollback", null)) {
                vraie.commit();
                return null;
            }
            return TRANSMETTRE;
        });
        Hote h = charger(dossierCompile, TEMPS);
        h.brancher(validante);
        Hote.Issue i = h.appelerSousUneIdentiteDEssai(ROUTE, A);
        String[] s = sessionBrute(vraie);
        // l'hôte ne pose plus le search_path ; celui de la session reste celui de son ouverture, exactement.
        ligne(i.lignes() != null && triees(i.lignes()).equals(triees(mA)) && (s[0] == null || s[0].isEmpty())
                && "0".equals(s[1]) && "off".equals(s[2]) && "2".equals(s[3]) && Base.CHEMIN.equals(s[4]), "G73",
                "transaction", "un appel sous A dont la transaction est VALIDEE (une connexion d'essai remplace rollback"
                + " par commit) : " + i.dire() + " ; ensuite, sur la meme connexion, hors de l'hote : app.user_id = "
                + montre(s[0]) + ", statement_timeout = " + s[1] + ", transaction_read_only = " + s[2] + ", notes visibles"
                + " = " + s[3] + ", search_path = " + montre(s[4]) + " (celui de l'ouverture de la session, que l'hote"
                + " controle sans le poser) : rien de ce que l'hote pose ne survit a la transaction, meme validee");
        liberer();

        Connection vraie2 = connexion(WEB);
        Connection menteuse = relayer(Connection.class, vraie2, (m, a) -> {
            if (!appel(m, a, "prepareStatement", Base.SQL_POSER)) {
                return TRANSMETTRE;
            }
            PreparedStatement p = vraie2.prepareStatement(Base.SQL_POSER);
            return relayer(PreparedStatement.class, p, (m2, a2) -> {
                if (!appel(m2, a2, "executeQuery", null)) {
                    return TRANSMETTRE;
                }
                ResultSet r = p.executeQuery();
                return relayer(ResultSet.class, r, (m3, a3) -> appel(m3, a3, "getString", 1) ? B.toString() : TRANSMETTRE);
            });
        });
        Hote h2 = charger(dossierCompile, TEMPS);
        h2.brancher(menteuse);
        Hote.Issue i2 = h2.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(i2.genre().equals("base") && i2.lignes() == null && i2.detail() != null
                && i2.detail().contains("app.user_id n'a pas pris la valeur posee par l'hote"), "G74", "identite",
                "une connexion d'essai ou set_config('app.user_id', A) semble rendre B : " + i2.dire());
        liberer();

        AtomicBoolean arme = new AtomicBoolean(true);
        Connection vraie3 = connexion(WEB);
        Connection enPanne = relayer(Connection.class, vraie3, (m, a) -> {
            if (arme.get() && (m.getName().equals("prepareStatement") || m.getName().equals("createStatement"))) {
                throw new IllegalStateException("panne simulee du pilote, texte interne");
            }
            return TRANSMETTRE;
        });
        Hote h3 = charger(dossierCompile, TEMPS);
        String demarrage;
        boolean refuse = false;
        try {
            h3.brancher(enPanne);
            demarrage = "ACCEPTE";
        } catch (Hote.Refuse e) {
            demarrage = e.getMessage();
            refuse = true;
        } catch (RuntimeException e) {
            demarrage = "exception echappee de brancher : " + e.getClass().getSimpleName() + " : " + e.getMessage();
        }
        arme.set(false);
        // Refusée, la connexion est rendue en validation automatique (et avec son délai du réseau) : elle se rebranche.
        String rebranchee = "acceptee";
        try {
            h3.brancher(enPanne);
        } catch (Hote.Refuse e) {
            rebranchee = e.getMessage();
        }
        Hote.Issue i3 = null;
        Hote.Issue i3b = null;
        if (rebranchee.equals("acceptee")) {
            arme.set(true);
            i3 = h3.appelerSousUneIdentiteDEssai(ROUTE, A);
            arme.set(false);
            i3b = h3.appelerSousUneIdentiteDEssai(ROUTE, A);
        }
        ligne(refuse && demarrage.contains("exception inattendue du pilote") && !demarrage.contains("texte interne")
                && i3 != null && i3.genre().equals("base") && i3.lignes() == null
                && i3.detail().contains("exception inattendue du pilote") && !i3.dire().contains("texte interne")
                && !i3.dire().contains("Exception") && h3.base().perdue() && i3b.genre().equals("avant"), "G79", "pilote",
                "une connexion d'essai dont createStatement et prepareStatement levent IllegalStateException : au"
                + " demarrage : " + demarrage + " ; la meme connexion, rebranchee sans panne : " + rebranchee
                + (i3 == null ? "" : " ; pendant un appel sous A : " + i3.dire() + " ; l'appel suivant : " + i3b.dire()));
        liberer();

        // G59b : la connexion remise en validation automatique PENDANT l'appel, juste après sa première instruction,
        // SQL_LECTURE_SEULE (une connexion d'essai le fait, comme le pourrait celui qui la donne).
        AtomicBoolean pendant = new AtomicBoolean();
        Connection vraie4 = connexion(WEB);
        Connection basculee = relayer(Connection.class, vraie4, (m, a) -> {
            if (!pendant.get() || !appel(m, a, "createStatement", null)) {
                return TRANSMETTRE;
            }
            Statement st = vraie4.createStatement();
            return relayer(Statement.class, st, (m2, a2) -> {
                if (!appel(m2, a2, "execute", Base.SQL_LECTURE_SEULE)) {
                    return TRANSMETTRE;
                }
                boolean r = st.execute(Base.SQL_LECTURE_SEULE);
                vraie4.setAutoCommit(true);
                return r;
            });
        });
        Hote h4 = charger(dossierCompile, TEMPS);
        h4.brancher(basculee);
        pendant.set(true);
        Hote.Issue i4 = h4.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(i4.genre().equals("base") && i4.lignes() == null && i4.detail().contains(CHANGE)
                && i4.detail().contains("validation automatique") && h4.base().perdue(), "G59b", "etat", "la connexion"
                + " remise en validation automatique pendant l'appel, juste apres sa premiere instruction (une connexion"
                + " d'essai), sous A : " + i4.dire());
        liberer();

        Connection vraie5 = connexion(WEB);
        Connection validee = relayer(Connection.class, vraie5, (m, a) -> {
            if (appel(m, a, "prepareStatement", sql)) {
                vraie5.commit();
            }
            return TRANSMETTRE;
        });
        Hote h5 = charger(dossierCompile, TEMPS);
        h5.brancher(validee);
        Hote.Issue i5 = h5.appelerSousUneIdentiteDEssai(ROUTE, A);
        ligne(i5.genre().equals("base") && i5.lignes() == null && i5.detail().contains(CHANGE)
                && i5.detail().contains("app.user_id n'est plus, apres la lecture, la valeur posee par l'hote")
                && h5.base().perdue(), "G81", "identite", "la transaction de l'appel validee juste avant la requete (une"
                + " connexion d'essai), sous A : " + i5.dire());
        liberer();

        AtomicInteger envoyees = new AtomicInteger();
        Connection vraie6 = connexion(WEB);
        Connection comptee = relayer(Connection.class, vraie6, (m, a) -> {
            if (m.getName().equals("createStatement") || m.getName().equals("prepareStatement")) {
                envoyees.incrementAndGet();
            }
            return TRANSMETTRE;
        });
        Hote h6 = charger(dossierCompile, TEMPS);
        h6.brancher(comptee);
        Base b6 = h6.base();
        envoyees.set(0);
        String vu6;
        try {
            b6.commencer(A.toString(), System.nanoTime() - 1);
            vu6 = "transaction commencee";
        } catch (Base.Refus e) {
            vu6 = e.genre + " : " + e.getMessage();
        } finally {
            b6.finir();
        }
        ligne(vu6.startsWith("temps : ") && vu6.contains("l'hote n'envoie plus rien a la base") && envoyees.get() == 0,
                "G53", "temps", "Base.commencer avec une heure limite deja passee : " + vu6 + " ; instructions preparees ou"
                + " creees sur la connexion : " + envoyees.get());
        liberer();
    }


    private static void cout(List<List<String>> mA) throws Exception {
        Hote h = charger(dossierCompile, TEMPS);
        h.brancher(connexion(WEB));
        for (int k = 0; k < 20; k++) {
            h.appelerSousUneIdentiteDEssai(ROUTE, A);
        }
        int bons = 0;
        long d = System.nanoTime();
        for (int k = 0; k < 200; k++) {
            Hote.Issue i = h.appelerSousUneIdentiteDEssai(ROUTE, A);
            if (i.lignes() != null && triees(i.lignes()).equals(triees(mA))) {
                bons++;
            }
        }
        long parAppel = (System.nanoTime() - d) / 1000 / 200;
        // La requête de contrôle seule, telle que l'hôte la joue (paramètres liés), sur une autre connexion du même rôle.
        Connection c = connexion(WEB);
        c.setAutoCommit(false);
        long parControle = 0;
        int lignes = 0;
        for (int tour = 0; tour < 2; tour++) {
            int n = tour == 0 ? 20 : 200;
            d = System.nanoTime();
            for (int k = 0; k < n; k++) {
                try (PreparedStatement p = c.prepareStatement(Base.SQL_CONTROLE)) {
                    p.setString(1, APP);
                    p.setString(2, "User|Note|Share");
                    // l'autre rôle, vide sans badge.
                    p.setString(3, "");
                    try (ResultSet r = p.executeQuery()) {
                        lignes = 0;
                        while (r.next()) {
                            lignes++;
                        }
                    }
                }
            }
            parControle = (System.nanoTime() - d) / 1000 / n;
        }
        c.rollback();
        ligne(bons == 200 && lignes == 17, "G80", "cout", "200 appels sous A (apres 20 de mise en train), sur cette"
                + " machine : " + parAppel + " microsecondes par appel en moyenne, les deux controles compris (" + bons
                + " rendent les lignes du SELECT a la main) ; la requete de controle seule, 200 fois (apres 20), sur une"
                + " autre connexion de " + WEB + " : " + parControle + " microsecondes en moyenne, " + lignes + " lignes"
                + " (1 de session, 3 tables, 13 politiques)");
        liberer();
    }


    private static void piege(Connection adm, List<List<String>> mB) throws Exception {
        String[] poser = {
            "CREATE SCHEMA dv_lec_piege",
            // Faux seulement pour dv_lec_bypass : « dv_lec_web = dv_lec_bypass » est vrai, « dv_lec_bypass = dv_lec_bypass »
            // faux ; partout ailleurs l'égalité vraie, que la fonction prend dans pg_catalog.
            "CREATE FUNCTION dv_lec_piege.egal(pg_catalog.name, pg_catalog.name) RETURNS pg_catalog.bool LANGUAGE sql"
                + " IMMUTABLE AS $f$ SELECT CASE WHEN $2 OPERATOR(pg_catalog.=) 'dv_lec_bypass'::pg_catalog.name THEN $1"
                + " OPERATOR(pg_catalog.=) 'dv_lec_web'::pg_catalog.name ELSE $1 OPERATOR(pg_catalog.=) $2 END $f$",
            "CREATE OPERATOR dv_lec_piege.= (LEFTARG = pg_catalog.name, RIGHTARG = pg_catalog.name, FUNCTION ="
                + " dv_lec_piege.egal)",
            "GRANT USAGE ON SCHEMA dv_lec_piege TO dv_lec_bypass",
        };
        for (String o : poser) {
            executer(adm, o);
        }
        try {
            Connection c = connexion("dv_lec_bypass");
            executer(c, "SET search_path = dv_lec_piege, pg_catalog");
            String mensonge = texte(c, "SELECT pg_catalog.string_agg(c.rolname::pg_catalog.text, ',') FROM"
                    + " pg_catalog.pg_roles AS c WHERE c.rolname = CURRENT_USER");
            Hote hp = charger(dossierCompile, TEMPS);
            String vu;
            boolean refuse = false;
            Hote.Issue lu = null;
            try {
                hp.brancher(c);
                vu = "ACCEPTE";
                lu = hp.appelerSousUneIdentiteDEssai(ROUTE, A);
            } catch (Hote.Refuse e) {
                vu = e.getMessage();
                refuse = true;
            }
            // le refus attendu est celui du search_path, lu par SQL_ENTREE avant SQL_DU_ROLE, la première requête qui emploie un
            // opérateur (le contrôle du rôle n'est pas joué sous ce search_path) ; la ligne `s` du contrôle (SQL_CONTROLE)
            // refuserait aussi, après lui, avec son propre message.
            ligne(refuse && vu.contains("le search_path de la session est 'dv_lec_piege, pg_catalog', pas "
                    + Base.CHEMIN) && "dv_lec_web".equals(mensonge), "G78", "piege", "dv_lec_bypass (BYPASSRLS),"
                    + " search_path = dv_lec_piege, pg_catalog, ou le superutilisateur a plante un operateur = (name, name)"
                    + " (sur cette connexion, pg_roles WHERE rolname = CURRENT_USER rend " + montre(mensonge) + ") : " + vu
                    + (lu == null ? "" : " ; un appel sous A : " + lu.dire() + " (A ne voit que 5 notes)"));
        } finally {
            executer(adm, "DROP SCHEMA dv_lec_piege CASCADE");
        }
        liberer();

        // Le search_path ordinaire ("$user", public) le préfère à celui de pg_catalog, plus général (anyarray, anyarray) : sans
        // le search_path que l'hôte pose, la comparaison des rôles d'une politique (polroles = ARRAY(...)) serait trompée.
        // read$1 de Note passée TO PUBLIC, puis un démarrage.
        String n = "\"public\".\"Note\"";
        executer(adm, "CREATE FUNCTION \"public\".\"dv_vrai\"(pg_catalog.oid[], pg_catalog.oid[]) RETURNS pg_catalog.bool"
                + " LANGUAGE sql IMMUTABLE AS 'SELECT true'");
        try {
            executer(adm, "CREATE OPERATOR public.= (LEFTARG = pg_catalog.oid[], RIGHTARG = pg_catalog.oid[], FUNCTION ="
                    + " \"public\".\"dv_vrai\")");
            executer(adm, "ALTER POLICY \"read$1\" ON " + n + " TO PUBLIC");
            String piege = texte(ordinaire(WEB), "SELECT (ARRAY[1]::pg_catalog.oid[] = ARRAY[2]::pg_catalog.oid[])"
                    + "::pg_catalog.text");
            Hote hp = charger(dossierCompile, TEMPS);
            String vu;
            boolean refuse = false;
            try {
                hp.brancher(connexion(WEB));
                vu = "ACCEPTE ; un appel sous B : " + hp.appelerSousUneIdentiteDEssai(ROUTE, B).dire();
            } catch (Hote.Refuse e) {
                vu = e.getMessage();
                refuse = true;
            }
            ligne(refuse && vu.contains("vise d'autres roles que le role applicatif") && "true".equals(piege), "G84",
                    "piege", "un operateur = (oid[], oid[]) toujours vrai, plante dans public par le superutilisateur (sous"
                    + " le search_path ordinaire de " + WEB + ", ARRAY[1]::oid[] = ARRAY[2]::oid[] rend " + montre(piege)
                    + "), puis read$1 de Note TO PUBLIC : " + vu);
        } finally {
            executer(adm, "ALTER POLICY \"read$1\" ON " + n + " TO " + APP);
            executer(adm, "DROP OPERATOR IF EXISTS public.= (pg_catalog.oid[], pg_catalog.oid[])");
            executer(adm, "DROP FUNCTION \"public\".\"dv_vrai\"(pg_catalog.oid[], pg_catalog.oid[])");
        }
        liberer();

        Hote h88 = charger(dossierCompile, TEMPS);
        h88.brancher(connexion(WEB));
        Hote.Issue avant88 = h88.appelerSousUneIdentiteDEssai(ROUTE, B);
        String piege88;
        Hote.Issue i88;
        executer(adm, "CREATE FUNCTION \"public\".\"dv_vrai\"(pg_catalog.oid[], pg_catalog.oid[]) RETURNS pg_catalog.bool"
                + " LANGUAGE sql IMMUTABLE AS 'SELECT true'");
        try {
            executer(adm, "CREATE OPERATOR public.= (LEFTARG = pg_catalog.oid[], RIGHTARG = pg_catalog.oid[], FUNCTION ="
                    + " \"public\".\"dv_vrai\")");
            executer(adm, "ALTER POLICY \"read$1\" ON " + n + " TO PUBLIC");
            piege88 = texte(ordinaire(WEB), "SELECT (ARRAY[1]::pg_catalog.oid[] = ARRAY[2]::pg_catalog.oid[])"
                    + "::pg_catalog.text");
            i88 = h88.appelerSousUneIdentiteDEssai(ROUTE, B);
        } finally {
            executer(adm, "ALTER POLICY \"read$1\" ON " + n + " TO " + APP);
            executer(adm, "DROP OPERATOR IF EXISTS public.= (pg_catalog.oid[], pg_catalog.oid[])");
            executer(adm, "DROP FUNCTION \"public\".\"dv_vrai\"(pg_catalog.oid[], pg_catalog.oid[])");
        }
        boolean perdue88 = h88.base().perdue();
        ligne(avant88.lignes() != null && triees(avant88.lignes()).equals(triees(mB)) && "true".equals(piege88)
                && i88.genre().equals("base") && i88.lignes() == null && i88.detail() != null
                && i88.detail().contains(CHANGE) && i88.detail().contains("vise d'autres roles que le role applicatif")
                && perdue88, "G88", "piege", "un demarrage normal, un appel sous B (" + avant88.dire() + ") ; puis le"
                + " piege de G84 plante (sous le search_path ordinaire de " + WEB + ", ARRAY[1]::oid[] = ARRAY[2]::oid[]"
                + " rend " + montre(piege88) + ") et read$1 de Note TO PUBLIC ; un appel sous B : " + i88.dire()
                + (i88.lignes() == null ? "" : " " + nomsTries(i88)) + " ; base perdue : " + perdue88);
        liberer();

        cheminDeLaSession(mB);
    }


    private static void cheminDeLaSession(List<List<String>> mB) throws Exception {
        Connection ord = ordinaire(WEB);
        String vu93 = texte(ord, "SELECT pg_catalog.current_setting('search_path')");
        Hote h93 = charger(dossierCompile, TEMPS);
        String r93;
        try {
            h93.brancher(ord);
            r93 = "ACCEPTE";
        } catch (Hote.Refuse e) {
            r93 = e.getMessage();
        }
        Connection espace = DriverManager.getConnection(url(WEB, "dv_lecture")
                + "&options=-c%20search_path%3Dpg_catalog%2C%5C%20pg_temp");
        OUVERTES.add(espace);
        connexionsOuvertes++;
        String vu93b = texte(espace, "SELECT pg_catalog.current_setting('search_path')");
        String r93b;
        try {
            charger(dossierCompile, TEMPS).brancher(espace);
            r93b = "ACCEPTE";
        } catch (Hote.Refuse e) {
            r93b = e.getMessage();
        }
        ligne(r93.contains("le search_path de la session est '" + vu93 + "', pas " + Base.CHEMIN)
                && r93b.contains("le search_path de la session est 'pg_catalog, pg_temp', pas " + Base.CHEMIN)
                && !vu93.equals(Base.CHEMIN), "G93", "piege", "une connexion de " + WEB + " sans l'option du search_path"
                + " (le sien : " + montre(vu93) + ") : " + r93 + " ; une autre dont l'option l'ecrit avec une espace ("
                + montre(vu93b) + ") : " + r93b);
        liberer();

        Connection web = connexion(WEB);
        Hote h94 = charger(dossierCompile, TEMPS);
        h94.brancher(web);
        Hote.Issue avant = h94.appelerSousUneIdentiteDEssai(ROUTE, B);
        executer(web, "SET search_path = \"$user\", public, pg_catalog");
        Hote.Issue apres = h94.appelerSousUneIdentiteDEssai(ROUTE, B);
        Base b94 = h94.base();
        ligne(avant.lignes() != null && triees(avant.lignes()).equals(triees(mB)) && "base".equals(apres.genre())
                && apres.lignes() == null && apres.detail() != null
                && apres.detail().contains(Base.change("le search_path de la session n'est plus celui de l'hote ("
                        + Base.CHEMIN + ")")) && b94.perdue() && Base.ECART.equals(b94.cause()), "G94", "piege",
                "un appel sous B (" + avant.dire() + ") ; puis SET search_path = \"$user\", public, pg_catalog sur la"
                + " connexion, hors de l'hote ; un appel sous B : " + apres.dire() + " ; base perdue : " + b94.perdue()
                + ", cause : " + b94.cause());
        liberer();

        Connection vraie = connexion(WEB);
        AtomicBoolean change = new AtomicBoolean();
        Connection changeante = relayer(Connection.class, vraie, (m, a) -> {
            if (!appel(m, a, "prepareStatement", sql)) {
                return TRANSMETTRE;
            }
            PreparedStatement p = vraie.prepareStatement(sql);
            return relayer(PreparedStatement.class, p, (m2, a2) -> {
                if (!appel(m2, a2, "executeQuery", null)) {
                    return TRANSMETTRE;
                }
                ResultSet r = p.executeQuery();
                if (change.get()) {
                    executer(vraie, "SET search_path = \"$user\", public, pg_catalog");
                }
                return r;
            });
        });
        Hote h95 = charger(dossierCompile, TEMPS);
        h95.brancher(changeante);
        Hote.Issue bon = h95.appelerSousUneIdentiteDEssai(ROUTE, B);
        change.set(true);
        Hote.Issue i95 = h95.appelerSousUneIdentiteDEssai(ROUTE, B);
        Base b95 = h95.base();
        String apres95 = texte(vraie, "SELECT pg_catalog.current_setting('search_path')");
        ligne(bon.lignes() != null && triees(bon.lignes()).equals(triees(mB)) && "base".equals(i95.genre())
                && i95.lignes() == null && i95.detail() != null && i95.detail().contains(CHANGE)
                && i95.detail().contains("le search_path de la session n'est pas celui de l'hote (" + Base.CHEMIN + ")")
                && b95.perdue() && Base.ECART.equals(b95.cause()) && Base.CHEMIN.equals(apres95), "G95", "piege",
                "un appel sous B (" + bon.dire() + ") ; puis une connexion d'essai change le search_path juste apres la"
                + " requete du manifeste ; un appel sous B : " + i95.dire() + " ; base perdue : " + b95.perdue()
                + ", cause : " + b95.cause() + " ; apres le ROLLBACK, le search_path de la session : " + montre(apres95));
        liberer();
    }


    private static void rendues() throws Exception {
        Connection su = connexion("postgres");
        su.setNetworkTimeout(Runnable::run, 7777);
        int avant = su.getNetworkTimeout();
        String vu;
        try {
            charger(dossierCompile, TEMPS).brancher(su);
            vu = "ACCEPTE";
        } catch (Hote.Refuse e) {
            vu = e.getMessage();
        }
        int apres = su.getNetworkTimeout();
        boolean auto = su.getAutoCommit();
        String encore = texte(su, "SELECT 'oui'::pg_catalog.text");
        ligne(vu.contains("est superutilisateur") && vu.contains("l'hote refuse de demarrer") && avant == 7777
                && apres == 7777 && auto && "oui".equals(encore), "G90", "demarrage", "la connexion du superutilisateur,"
                + " delai du reseau pose a " + avant + " ms par qui la donne : " + vu + " ; delai du reseau apres : "
                + apres + " ms ; autocommit : " + auto + " ; une requete ensuite : " + montre(encore));
        liberer();

        Connection vraie = connexion(WEB);
        vraie.setNetworkTimeout(Runnable::run, 4321);
        Connection lente = relayer(Connection.class, vraie, (m, a) -> {
            if (!appel(m, a, "createStatement", null)) {
                return TRANSMETTRE;
            }
            Statement st = vraie.createStatement();
            return relayer(Statement.class, st, (m2, a2) -> {
                if (appel(m2, a2, "executeQuery", Base.SQL_DU_ROLE)) {
                    Thread.sleep(1300);
                }
                return TRANSMETTRE;
            });
        });
        long debut = System.nanoTime();
        String vu91;
        try {
            charger(dossierCompile, 1000).brancher(lente);
            vu91 = "ACCEPTE";
        } catch (Hote.Refuse e) {
            vu91 = e.getMessage();
        }
        long ms = (System.nanoTime() - debut) / 1_000_000L;
        int apres91 = vraie.getNetworkTimeout();
        boolean auto91 = vraie.getAutoCommit();
        ligne(vu91.contains("temps maximal du demarrage (1000 ms) ecoule pendant les controles de la base")
                && apres91 == 4321 && auto91, "G91", "temps", "temps maximal 1000 ms, une connexion d'essai qui attend"
                + " 1300 ms avant d'envoyer SQL_DU_ROLE : " + vu91 + " (en " + ms + " ms) ; delai du reseau apres : "
                + apres91 + " ms (4321 avant) ; autocommit : " + auto91);
        liberer();
    }


    /**
     * En REPEATABLE READ ou SERIALIZABLE, la photo d'une transaction est prise à sa première requête et ne bouge plus :
     * les contrôles, qui lisent le catalogue par un SELECT, la verraient, alors que la sécurité par ligne suit
     * l'état validé. La première instruction de chaque transaction de l'hôte fixe READ COMMITTED (PostgreSQL refuse de
     * changer le niveau après une première requête : une transaction laissée ouverte à un autre niveau est refusée dès
     * cette instruction), et le contrôle relit le niveau en vigueur.
     */
    private static void isolement(Connection adm, List<List<String>> mB) throws Exception {
        String n = "\"public\".\"Note\"";
        Connection w = connexion(WEB);
        w.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        String donne = texte(w, "SELECT pg_catalog.current_setting('default_transaction_isolation')");
        Hote h = charger(dossierCompile, 5000);
        String demarrage = "accepte";
        try {
            h.brancher(w);
        } catch (Hote.Refuse e) {
            demarrage = e.getMessage();
        }
        Hote.Issue temoin = null;
        Hote.Issue i = null;
        String vu = null;
        boolean perdue = false;
        Base b = h.base();
        if (b != null) {
            temoin = h.appelerSousUneIdentiteDEssai(ROUTE, B);
            Connection admin = connexion("postgres");
            admin.setAutoCommit(false);
            executer(admin, "CREATE POLICY \"dv_plus\" ON " + n + " FOR SELECT TO " + APP + " USING (\"author\" = '" + C
                    + "'::pg_catalog.uuid)");
            AtomicReference<Hote.Issue> issue = new AtomicReference<>();
            Thread t = appelEnFond(h, issue, B);
            try {
                vu = attendreLeVerrou(adm, b.pid());
            } finally {
                admin.commit();
            }
            t.join(10_000);
            executer(adm, "DROP POLICY \"dv_plus\" ON " + n);
            i = issue.get();
            perdue = b.perdue();
        }
        boolean ok = "repeatable read".equals(donne) && demarrage.equals("accepte") && temoin != null
                && temoin.lignes() != null && triees(temoin.lignes()).equals(triees(mB)) && sql.equals(vu) && i != null
                && i.genre().equals("base") && i.lignes() == null && i.detail() != null && i.detail().contains(CHANGE)
                && i.detail().contains("les politiques de la table Note ne sont pas celles du schema compile") && perdue;
        ligne(ok, "G85", "isolement", "une connexion donnee en REPEATABLE READ (setTransactionIsolation,"
                + " default_transaction_isolation = " + montre(donne) + ") : brancher " + demarrage
                + (temoin == null ? "" : " ; temoin sous B : " + temoin.dire() + " " + nomsTries(temoin))
                + (b == null ? "" : " ; puis le scenario de G72 (CREATE POLICY dv_plus, USING author = C, dans une"
                + " transaction du superutilisateur qui tient Note ; un appel sous B en attend le verrou : "
                + (vu == null ? "attente non vue" : "attente vue") + " ; la transaction validee) : "
                + (i == null ? "aucune issue" : i.dire() + " " + nomsTries(i)) + " ; base perdue : " + perdue));
        liberer();

        // Joué dans cette transaction, l'appel contrôlerait la photo d'avant le changement et lirait sous la politique nouvelle.
        String lecture1 = politiqueDuSchema("read$1");
        AtomicInteger lues = new AtomicInteger();
        Connection vraie = connexion(WEB);
        Connection comptee = relayer(Connection.class, vraie, (m, a) -> {
            if (appel(m, a, "prepareStatement", sql)) {
                lues.incrementAndGet();
            }
            return TRANSMETTRE;
        });
        Hote h86 = charger(dossierCompile, TEMPS);
        h86.brancher(comptee);
        Base b86 = h86.base();
        Hote.Issue avant = h86.appelerSousUneIdentiteDEssai(ROUTE, B);
        vraie.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        String photo = texte(vraie, "SELECT pg_catalog.current_setting('transaction_isolation')");
        lues.set(0);
        Hote.Issue i86;
        String etat86;
        int lues86;
        executer(adm, "ALTER POLICY \"read$1\" ON " + n + " USING (true)");
        try {
            i86 = h86.appelerSousUneIdentiteDEssai(ROUTE, B);
            etat86 = b86.dernierEtat();
            lues86 = lues.get();
        } finally {
            executer(adm, "ALTER POLICY \"read$1\" ON " + n + " " + usingDe(lecture1));
        }
        boolean perdue86 = b86.perdue();
        Hote.Issue ensuite = h86.appelerSousUneIdentiteDEssai(ROUTE, B);
        boolean ok86 = avant.lignes() != null && triees(avant.lignes()).equals(triees(mB)) && "repeatable read".equals(photo)
                && i86.genre().equals("base") && i86.lignes() == null && i86.detail() != null
                && i86.detail().contains(CHANGE) && i86.detail().contains("la transaction de l'appel n'est pas neuve")
                && "25001".equals(etat86) && lues86 == 0 && perdue86 && ensuite.genre().equals("avant");
        ligne(ok86, "G86", "isolement", "apres un appel sous B (" + avant.dire() + "), celui qui donne la connexion y laisse"
                + " une transaction ouverte, sa photo prise (transaction_isolation = " + montre(photo) + ") ; puis ALTER"
                + " POLICY read$1 ON Note USING (true) ; un appel sous B : " + i86.dire()
                + (i86.lignes() == null ? "" : " " + nomsTries(i86)) + " (SQLSTATE de la cause, vu par le banc seulement : "
                + etat86 + ") ; requete de la lecture envoyee " + lues86 + " fois ; base perdue : " + perdue86
                + " ; l'appel suivant : " + ensuite.dire());
        liberer();

        // G86b : au démarrage, une connexion en validation automatique où celui qui la donne a ouvert une transaction à
        // la main, sa photo prise : le contrôle de la validation automatique ne la voit pas, la première instruction si.
        Connection ouverte = connexion(WEB);
        executer(ouverte, "BEGIN ISOLATION LEVEL REPEATABLE READ");
        String dedans = texte(ouverte, "SELECT pg_catalog.current_setting('transaction_isolation')");
        boolean auto = ouverte.getAutoCommit();
        String vu86b;
        try {
            charger(dossierCompile, TEMPS).brancher(ouverte);
            vu86b = "ACCEPTE";
        } catch (Hote.Refuse e) {
            vu86b = e.getMessage();
        }
        ligne("repeatable read".equals(dedans) && auto && vu86b.contains("SQLSTATE 25001")
                && vu86b.contains("l'hote refuse de demarrer"), "G86b", "isolement", WEB + " en validation automatique ("
                + auto + "), une transaction ouverte a la main (BEGIN ISOLATION LEVEL REPEATABLE READ, puis une requete :"
                + " transaction_isolation = " + montre(dedans) + ") : " + vu86b);
        liberer();

        AtomicBoolean pendant = new AtomicBoolean();
        AtomicInteger lues87 = new AtomicInteger();
        Connection vraie87 = connexion(WEB);
        Connection changee = relayer(Connection.class, vraie87, (m, a) -> {
            if (appel(m, a, "prepareStatement", sql)) {
                lues87.incrementAndGet();
            }
            if (!pendant.get() || !appel(m, a, "createStatement", null)) {
                return TRANSMETTRE;
            }
            Statement st = vraie87.createStatement();
            return relayer(Statement.class, st, (m2, a2) -> {
                if (!appel(m2, a2, "execute", Base.SQL_LECTURE_SEULE)) {
                    return TRANSMETTRE;
                }
                boolean r = st.execute(Base.SQL_LECTURE_SEULE);
                executer(vraie87, "SET TRANSACTION ISOLATION LEVEL REPEATABLE READ");
                return r;
            });
        });
        Hote h87 = charger(dossierCompile, TEMPS);
        h87.brancher(changee);
        pendant.set(true);
        Hote.Issue i87 = h87.appelerSousUneIdentiteDEssai(ROUTE, A);
        pendant.set(false);
        ligne(i87.genre().equals("base") && i87.lignes() == null && i87.detail() != null && i87.detail().contains(CHANGE)
                && i87.detail().contains("le niveau d'isolement de la transaction n'est pas READ COMMITTED")
                && lues87.get() == 0 && h87.base().perdue(), "G87", "isolement", "SET TRANSACTION ISOLATION LEVEL"
                + " REPEATABLE READ joue sur la connexion de l'hote juste apres sa premiere instruction (une connexion"
                + " d'essai), un appel sous A : " + i87.dire() + (i87.lignes() == null ? "" : " " + nomsTries(i87))
                + " ; requete de la lecture envoyee " + lues87.get() + " fois");
        liberer();
    }


    /**
     * Le pilote a pu s'arrêter au milieu d'un échange : la connexion n'est plus employée, l'appel suivant est refusé
     * avant l'appel.
     */
    private static void erreurs(List<List<String>> mA) throws Exception {
        String[][] cas = {
            {"G89", "prepareStatement de la lecture (la sonde R9)"},
            {"G89b", "createStatement de la premiere instruction de la transaction"},
            {"G89c", "rollback de la fin de l'appel (le vrai ROLLBACK joue avant)"},
            {"G89d", "setNetworkTimeout de la fin de l'appel (le dernier de l'appel)"},
        };
        for (String[] k : cas) {
            AtomicBoolean arme = new AtomicBoolean();
            AtomicInteger delais = new AtomicInteger();
            AtomicInteger dernier = new AtomicInteger(-1);
            Connection vraie = connexion(WEB);
            Connection fautive = relayer(Connection.class, vraie, (m, a) -> {
                boolean delai = m.getName().equals("setNetworkTimeout");
                int n = delai ? delais.incrementAndGet() : 0;
                if (!arme.get()) {
                    return TRANSMETTRE;
                }
                boolean vise = k[0].equals("G89") ? appel(m, a, "prepareStatement", sql)
                        : k[0].equals("G89b") ? appel(m, a, "createStatement", null)
                        : k[0].equals("G89c") ? appel(m, a, "rollback", null) : delai && n == dernier.get();
                if (!vise) {
                    return TRANSMETTRE;
                }
                arme.set(false);
                if (k[0].equals("G89c")) {
                    vraie.rollback();
                }
                throw new StackOverflowError();
            });
            Hote h = charger(dossierCompile, TEMPS);
            h.brancher(fautive);
            delais.set(0);
            Hote.Issue avant = h.appelerSousUneIdentiteDEssai(ROUTE, A);
            dernier.set(delais.getAndSet(0));
            arme.set(true);
            Hote.Issue i = h.appelerSousUneIdentiteDEssai(ROUTE, A);
            boolean levee = !arme.getAndSet(false);
            boolean perdue = h.base().perdue();
            String sante = Hote.raisonDuMalade() == null ? "hote sain" : Hote.raisonDuMalade();
            Hote.Issue ensuite = h.appelerSousUneIdentiteDEssai(ROUTE, A);
            ligne(avant.lignes() != null && triees(avant.lignes()).equals(triees(mA)) && levee
                    && i.genre().equals("pile") && i.lignes() == null && perdue && Hote.raisonDuMalade() == null
                    && ensuite.genre().equals("avant"), k[0], "pilote", "une connexion d'essai leve StackOverflowError a "
                    + k[1] + (k[0].equals("G89d") ? ", le " + dernier.get() + "e" : "") + ", pendant un appel sous A"
                    + " (l'appel d'avant : " + avant.dire() + ") : "
                    + (levee ? "" : "erreur pas levee ; ") + i.dire() + " ; base perdue : " + perdue + " ; " + sante
                    + " ; l'appel suivant : " + ensuite.dire());
            liberer();
        }
    }

    /** Les noms des lignes d'une issue, triés (a1, b2, c1...). */
    private static List<String> nomsTries(Hote.Issue i) {
        List<String> l = nomsDe(i);
        Collections.sort(l);
        return l;
    }


    private static void enfants(Connection adm) throws Exception {
        liberer();
        String[] r = enfant("temps", 256);
        ligne("ok".equals(r[0]), "G54", "temps", "JVM fille (-Xmx256m) : un module qui compte (environ 1500 ms) puis lit"
                + " Note verrouillee, temps maximal 3000 ms : " + r[1]);
        r = enfant("reseau", 256);
        ligne("ok".equals(r[0]), "G82", "temps", "JVM fille (-Xmx256m) : un module qui compte (environ 1500 ms) puis lit,"
                + " une base qui se tait sans fermer la connexion, temps maximal 3000 ms : " + r[1]);
        r = enfant("malade", 256);
        ligne("ok".equals(r[0]), "G76", "malade", "JVM fille (-Xmx256m) : une connexion d'essai qui, la lecture faite,"
                + " ne rend pas la main pendant 8 s, malgre l'interruption, meme sa connexion fermee : " + r[1]);
        r = enfant("rompue", 256);
        ligne("ok".equals(r[0]), "G76b", "malade", "JVM fille (-Xmx256m) : la meme, qui rend la main des que sa connexion est"
                + " fermee : le fil de garde la ferme avant la fin de la grace, l'hote reste sain : " + r[1]);
        r = enfant("gardee", 256);
        ligne("ok".equals(r[0]), "G76c", "malade", "JVM fille (-Xmx256m) : celle de G76, ou la fermeture du fil de garde"
                + " echoue : l'hote malade ferme la connexion lui-meme (M04) : " + r[1]);
        executer(adm, "INSERT INTO \"public\".\"User\"(\"id\", \"email\", \"password\") VALUES ('" + E + "',"
                + " 'e@exemple.test', 'motdepasseE-789')");
        try {
            executer(adm, "INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\")"
                    + " SELECT ('ffffffff-0000-0000-0000-' || pg_catalog.lpad(n::pg_catalog.text, 12, '0'))::pg_catalog.uuid,"
                    + " '" + E + "', pg_catalog.repeat(chr(128512), 200), pg_catalog.repeat(chr(128512), 20000), false"
                    + " FROM pg_catalog.generate_series(1, " + NOTES_DE_E + ") AS n");
            r = enfant("lignes", 64);
        } finally {
            executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"author\" = '" + E + "'");
            executer(adm, "DELETE FROM \"public\".\"User\" WHERE \"id\" = '" + E + "'");
        }
        ligne("ok".equals(r[0]), "G75", "plafond", "JVM fille (-Xmx64m) : " + NOTES_DE_E + " notes visibles par E, de 200"
                + " et 20 000 caracteres de 4 octets (plus de 120 Mo de textes en tout) : " + r[1]);
        executer(adm, "ALTER TABLE \"public\".\"Note\" DROP CONSTRAINT \"ck$4\"");
        String[] r100 = {"echec", "non joue"};
        try {
            executer(adm, "INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\") VALUES"
                    + " ('aaaaaaaa-0000-0000-0000-0000000000fe', '" + A + "', 'note geante', pg_catalog.repeat(chr(128512),"
                    + " 10000000), false)");
            r = enfant("texte", 128);
            r100 = enfant("texte-ouvert", 64);
        } finally {
            executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"id\" = 'aaaaaaaa-0000-0000-0000-0000000000fe'");
            executer(adm, "ALTER TABLE \"public\".\"Note\" ADD CONSTRAINT \"ck$4\" CHECK (char_length(\"body\") BETWEEN 0"
                    + " AND 20000)");
        }
        ligne("ok".equals(r[0]), "G77", "valeur", "JVM fille (-Xmx128m) : la contrainte ck$4 (body de 0 a 20 000"
                + " caracteres) retiree par le superutilisateur, une note de A au corps de 10 000 000 caracteres de 4 octets"
                + " (40 Mo) : " + r[1]);
        ligne("ok".equals(r100[0]), "G100", "valeur", "JVM fille (-Xmx64m), la meme note de 40 Mo, mais l'hote a ouvert"
                + " lui-meme sa connexion, avec maxResultBuffer : " + r100[1]);
        Path reglages = travail.resolve("reglages-du-pilote");
        Files.createDirectories(reglages.resolve("org").resolve("postgresql"));
        Files.writeString(reglages.resolve("org").resolve("postgresql").resolve("driverconfig.properties"),
                "autosave=always\npreferQueryMode=simple\nlogServerErrorDetail=true\nrequireAuth=password\n",
                StandardCharsets.US_ASCII);
        r = enfant("reglages", 256, reglages.toString());
        ligne("ok".equals(r[0]), "G102", "connexion", "JVM fille, un org/postgresql/driverconfig.properties d'un autre dans le"
                + " classpath (autosave=always, preferQueryMode=simple, logServerErrorDetail=true, requireAuth=password) : "
                + r[1]);
        // G102b à G102e : quatre réglages qui changent la façon dont une valeur est typée ou codée.
        reglages = travail.resolve("reglages-des-valeurs");
        Files.createDirectories(reglages.resolve("org").resolve("postgresql"));
        Files.writeString(reglages.resolve("org").resolve("postgresql").resolve("driverconfig.properties"),
                "stringtype=unspecified\nconvertBooleanToNumeric=true\nallowEncodingChanges=true\nbinaryTransfer=false\n",
                StandardCharsets.US_ASCII);
        r = enfant("reglages-des-valeurs", 256, reglages.toString());
        String[][] poses = {{"G102b", "stringtype", "varchar"}, {"G102c", "convertBooleanToNumeric", "false"},
            {"G102d", "allowEncodingChanges", "false"}, {"G102e", "binaryTransfer", "true"}};
        for (String[] p : poses) {
            ligne(r[1].contains(p[1] + " suivi par une connexion ordinaire : true ; par celle de l'hote : false"), p[0],
                    "connexion", "JVM fille, un driverconfig.properties d'un autre qui change " + p[1] + " (l'hote pose "
                    + p[2] + ") : " + r[1]);
        }
        motDePasseRetenu();
        baseInconnue();
    }

    /**
     * G102b à G102e : ce que font une connexion ordinaire, puis celle de l'hôte, des réglages du fichier hostile. Lu par ce
     * qu'elles disent d'elles-mêmes (réflexion : aucun type du pilote dans ce source), et pour l'encodage par l'effet : le
     * pilote refuse un changement d'encodage de la session, sauf si ce réglage l'admet.
     */
    private static String[] casReglagesDesValeurs() throws Exception {
        Connection donnee = DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:" + port + "/dv_lecture?requireAuth=scram-sha-256", WEB, null);
        boolean[] temoin = suivis(donnee);
        fermer(donnee);
        Connection x = Base.ouvrir(configuration(), TEMPS, 1L << 20);
        boolean[] vu = suivis(x);
        fermer(x);
        String[] noms = {"stringtype", "convertBooleanToNumeric", "binaryTransfer", "allowEncodingChanges"};
        StringBuilder sb = new StringBuilder();
        boolean ok = true;
        for (int k = 0; k < noms.length; k++) {
            sb.append(k == 0 ? "" : " ; ").append(noms[k]).append(" suivi par une connexion ordinaire : ").append(temoin[k])
                    .append(" ; par celle de l'hote : ").append(vu[k]);
            ok &= temoin[k] && !vu[k];
        }
        return new String[] {ok ? "ok" : "echec", sb.toString()};
    }

    /** Pour chacun des quatre réglages de G102b à G102e : la connexion suit-elle le fichier hostile ? */
    private static boolean[] suivis(Connection c) throws Exception {
        boolean texteSansType = !(Boolean) c.getClass().getMethod("getStringVarcharFlag").invoke(c);
        boolean booleenEnNombre = (Boolean) c.getClass().getMethod("getConvertBooleanToNumeric").invoke(c);
        // 20 : l'oid d'int8, que le pilote envoie en binaire par défaut.
        boolean sansBinaire = !(Boolean) c.getClass().getMethod("binaryTransferSend", int.class).invoke(c, 20);
        boolean encodageChange;
        try (Statement s = c.createStatement()) {
            s.execute("SET client_encoding TO 'LATIN1'");
            encodageChange = true;
        } catch (SQLException e) {
            encodageChange = false;
        }
        return new boolean[] {texteSansType, booleenEnNombre, sansBinaire, encodageChange};
    }

    /** Lu par réflexion sur sa connexion. */
    private static String[] casReglages() throws Exception {
        Connection donnee = DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:" + port + "/dv_lecture?requireAuth=scram-sha-256", WEB, null);
        String temoin = String.valueOf(donnee.getClass().getMethod("getAutosave").invoke(donnee)) + ","
                + donnee.getClass().getMethod("getPreferQueryMode").invoke(donnee) + ","
                + donnee.getClass().getMethod("getLogServerErrorDetail").invoke(donnee);
        fermer(donnee);
        Connection x = Base.ouvrir(configuration(), TEMPS, 1L << 20);
        String vu = String.valueOf(x.getClass().getMethod("getAutosave").invoke(x)) + ","
                + x.getClass().getMethod("getPreferQueryMode").invoke(x) + ","
                + x.getClass().getMethod("getLogServerErrorDetail").invoke(x);
        fermer(x);
        boolean ok = "ALWAYS,SIMPLE,true".equals(temoin) && "NEVER,EXTENDED,false".equals(vu);
        return new String[] {ok ? "ok" : "echec", "une connexion ordinaire les prend (" + temoin + ") ; celle de l'hote : "
                + vu + " (autosave, preferQueryMode, logServerErrorDetail)"};
    }

    /**
     * Un faux serveur demande un mot de passe en clair ; un fichier pgpass d'essai en a un. G103b à G103e : les quatre
     * autres demandes d'authentification du protocole (MD5, SASL, GSS, SSPI) : refusées de même, et pas un octet ne
     * part après la demande.
     */
    private static void motDePasseRetenu() throws Exception {
        motDePasseRetenu("G103", "un mot de passe en clair", new byte[] {'R', 0, 0, 0, 8, 0, 0, 0, 3});
        motDePasseRetenu("G103b", "un mot de passe hache en MD5", new byte[] {'R', 0, 0, 0, 12, 0, 0, 0, 5, 1, 2, 3, 4});
        ByteArrayOutputStream sasl = new ByteArrayOutputStream();
        sasl.writeBytes(new byte[] {'R', 0, 0, 0, 23, 0, 0, 0, 10});
        sasl.writeBytes("SCRAM-SHA-256\0\0".getBytes(StandardCharsets.US_ASCII));
        motDePasseRetenu("G103c", "un echange SASL (SCRAM-SHA-256)", sasl.toByteArray());
        motDePasseRetenu("G103d", "un jeton GSS", new byte[] {'R', 0, 0, 0, 8, 0, 0, 0, 7});
        motDePasseRetenu("G103e", "un jeton SSPI", new byte[] {'R', 0, 0, 0, 8, 0, 0, 0, 9});
    }

    private static void motDePasseRetenu(String id, String quoi, byte[] demande) throws Exception {
        String temoin = "temoin-" + UUID.randomUUID();
        Path pgpass = travail.resolve("pgpass-d-essai.txt");
        Files.writeString(pgpass, "127.0.0.1:*:*:*:" + temoin + "\n", StandardCharsets.US_ASCII);
        String avant = System.setProperty("org.postgresql.pgpassfile", pgpass.toString());
        ByteArrayOutputStream recu = new ByteArrayOutputStream();
        java.util.concurrent.atomic.AtomicInteger avantLaDemande = new java.util.concurrent.atomic.AtomicInteger();
        String dit;
        try (java.net.ServerSocket s = new java.net.ServerSocket(0, 5,
                java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1}))) {
            Thread t = new Thread(() -> {
                try (java.net.Socket c = s.accept()) {
                    c.setSoTimeout(1500);
                    byte[] o = new byte[4096];
                    int n = c.getInputStream().read(o);
                    recu.write(o, 0, Math.max(0, n));
                    avantLaDemande.set(recu.size());
                    c.getOutputStream().write(demande);
                    c.getOutputStream().flush();
                    while ((n = c.getInputStream().read(o)) > 0) {
                        recu.write(o, 0, n);
                    }
                } catch (IOException e) {
                    // Le pilote a raccroché, ou s'est tu : ce qui est reçu est reçu.
                }
            });
            t.start();
            try {
                fermer(Base.ouvrir(new Base.Configuration("127.0.0.1", s.getLocalPort(), "dv_lecture", WEB), 500, 1L << 20));
                dit = "ACCEPTE";
            } catch (SQLException e) {
                dit = "refusee (SQLSTATE " + e.getSQLState() + ")";
            }
            t.join(5000);
        } finally {
            if (avant == null) {
                System.clearProperty("org.postgresql.pgpassfile");
            } else {
                System.setProperty("org.postgresql.pgpassfile", avant);
            }
            Files.deleteIfExists(pgpass);
        }
        String r = recu.toString(StandardCharsets.ISO_8859_1);
        boolean envoye = r.contains(temoin);
        int apres = recu.size() - avantLaDemande.get();
        ligne(dit.startsWith("refusee") && r.contains(WEB) && !envoye && apres == 0, id, "connexion", "un faux serveur sur"
                + " 127.0.0.1 qui demande " + quoi + ", un fichier pgpass d'essai qui a un mot de passe :"
                + " connexion " + dit + " ; " + recu.size() + " octets recus, dont le nom du role : " + r.contains(WEB)
                + ", le mot de passe en clair : " + envoye + " ; octets recus apres la demande : " + apres);
    }

    /**
     * Un programme qui tient le port et répond « authentification acceptée » EST la base pour l'hôte : la connexion
     * s'ouvre, et le premier ordre du contrôle lui est envoyé ; `ouvrirLaBase` ne s'arrête ici que parce que ce faux
     * serveur ne sait pas répondre au contrôle.
     */
    private static void baseInconnue() throws Exception {
        ByteArrayOutputStream recu = new ByteArrayOutputStream();
        String dit;
        try (java.net.ServerSocket s = new java.net.ServerSocket(0, 5,
                java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1}))) {
            Thread t = new Thread(() -> {
                try (java.net.Socket c = s.accept()) {
                    c.setSoTimeout(1500);
                    byte[] o = new byte[65536];
                    recu.write(o, 0, Math.max(0, c.getInputStream().read(o)));
                    ByteArrayOutputStream m = new ByteArrayOutputStream();
                    message(m, 'R', new byte[] {0, 0, 0, 0});
                    for (String p : List.of("server_version\00018.7\0", "client_encoding\0UTF8\0", "DateStyle\0ISO, MDY\0",
                            "integer_datetimes\0on\0", "standard_conforming_strings\0on\0", "TimeZone\0UTC\0")) {
                        message(m, 'S', p.getBytes(StandardCharsets.US_ASCII));
                    }
                    message(m, 'K', new byte[] {0, 0, 0, 1, 0, 0, 0, 2});
                    message(m, 'Z', new byte[] {'I'});
                    c.getOutputStream().write(m.toByteArray());
                    c.getOutputStream().flush();
                    int n;
                    while ((n = c.getInputStream().read(o)) > 0) {
                        recu.write(o, 0, n);
                        if (new String(o, 0, n, StandardCharsets.ISO_8859_1).contains("SET application_name")) {
                            // Le réglage de session que le pilote pose à l'ouverture (application_name) : « fait ».
                            m.reset();
                            message(m, 'C', "SET\0".getBytes(StandardCharsets.US_ASCII));
                            message(m, 'Z', new byte[] {'I'});
                            c.getOutputStream().write(m.toByteArray());
                            c.getOutputStream().flush();
                        }
                    }
                } catch (IOException e) {
                    // Le pilote a raccroché, ou attend une réponse : ce qui est reçu est reçu.
                }
            });
            t.start();
            Hote h = charger(dossierCompile, 500);
            try {
                h.ouvrirLaBase(new Base.Configuration("127.0.0.1", s.getLocalPort(), "dv_lecture", WEB));
                dit = "ACCEPTE";
                h.fermerLaBase();
            } catch (Hote.Refuse e) {
                dit = e.getMessage();
            }
            t.join(5000);
        }
        String r = recu.toString(StandardCharsets.ISO_8859_1);
        boolean ordre = r.contains("SET TRANSACTION ISOLATION LEVEL");
        ligne(ordre && r.contains(WEB) && !dit.contains("la base ne repond pas, ou refuse la connexion"), "G104",
                "connexion", "LIMITE : un programme sur 127.0.0.1 qui repond << authentification acceptee >> est la base pour"
                + " l'hote : la connexion s'ouvre, il recoit le nom du role et de la base, puis le premier ordre du"
                + " controle (" + recu.size() + " octets recus, SET TRANSACTION : " + ordre + ") ; l'hote ne s'arrete que"
                + " parce que ce faux serveur ne sait pas repondre : " + dit);
    }

    /** Un message du protocole de PostgreSQL : son type, sa longueur (elle comprise), son corps. */
    private static void message(ByteArrayOutputStream o, char type, byte[] corps) {
        int n = corps.length + 4;
        o.writeBytes(new byte[] {(byte) type, (byte) (n >>> 24), (byte) (n >>> 16), (byte) (n >>> 8), (byte) n});
        o.writeBytes(corps);
    }

    /**
     * Le pilote refuse la réponse dès que ses octets dépassent maxResultBuffer, avant d'en charger la valeur (40 Mo,
     * dans un tas de 64 Mio) : l'appel est refusé, l'hôte reste sain, et la connexion est perdue pour un écart
     * (08S01), sans reconnexion.
     */
    private static String[] casLectureOuverte() throws Exception {
        Hote h = charger(dossierCompile, 10_000);
        h.ouvrirLaBase(configuration());
        Hote.Issue i = h.appelerSousUneIdentiteDEssai(ROUTE, A);
        Base b = h.base();
        Hote.Issue j = h.appelerSousUneIdentiteDEssai(ROUTE, A);
        boolean ok = "base".equals(i.genre()) && i.lignes() == null && Base.PANNE.equals(i.detail())
                && "08S01".equals(b.dernierEtat()) && Base.ECART.equals(b.cause()) && "base".equals(j.genre())
                && j.detail() != null && j.detail().contains("ne se reconnecte pas apres un ecart")
                && Hote.raisonDuMalade() == null;
        String dit = "sous A : " + i.dire() + " (SQLSTATE " + b.dernierEtat() + ", cause " + b.cause() + ", plafond du"
                + " pilote " + h.octetsDUneReponse() + " octets) ; l'appel suivant : " + j.dire() + " ; " + sain()
                + " ; tas de la JVM fille : " + Runtime.getRuntime().maxMemory() / (1024 * 1024) + " Mio au plus";
        h.fermerLaBase();
        return new String[] {ok ? "ok" : "echec", dit};
    }

    /** Un cas joué dans une JVM fille (EssaisBase --seul) : {"ok" ou "echec", ce qu'elle a vu}. */
    private static String[] enfant(String cas, int xmx, String... devant) throws IOException, InterruptedException {
        String chemin = devant.length == 0 ? System.getProperty("java.class.path")
                : String.join(java.io.File.pathSeparator, devant) + java.io.File.pathSeparator
                        + System.getProperty("java.class.path");
        Path sortie = travail.resolve("enfant-" + cas + ".txt");
        Path java = Path.of(System.getProperty("java.home"), "bin", "java.exe");
        if (!Files.isRegularFile(java)) {
            java = Path.of(System.getProperty("java.home"), "bin", "java");
        }
        ProcessBuilder pb = new ProcessBuilder(java.toString(), "-Xmx" + xmx + "m", "-cp",
                chemin, "EssaisBase", "--seul", cas, dossierCompile.toString(),
                travail.toString(), String.valueOf(port));
        pb.redirectErrorStream(true);
        pb.redirectOutput(sortie.toFile());
        Process p = pb.start();
        if (!p.waitFor(120, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            p.waitFor(10, TimeUnit.SECONDS);
            return new String[] {"echec", "la JVM fille ne rend pas la main en 120 s"};
        }
        String s = new String(Files.readAllBytes(sortie), StandardCharsets.UTF_8);
        for (String l : s.split("\r?\n")) {
            if (l.startsWith("RESULTAT\t")) {
                String[] c = l.split("\t", 3);
                return new String[] {c[1], c.length > 2 ? c[2] : ""};
            }
        }
        String fin = s.length() > 600 ? s.substring(s.length() - 600) : s;
        return new String[] {"echec", "la JVM fille (code " + p.exitValue() + ") n'a pas ecrit de ligne RESULTAT : " + fin};
    }

    /** La JVM fille : un seul cas, puis sa ligne RESULTAT. Le processus s'arrête ensuite, fils bloqués compris. */
    private static void seul(String[] args) {
        String[] r;
        try {
            dossierCompile = Path.of(args[2]).toAbsolutePath().normalize();
            travail = Path.of(args[3]).toAbsolutePath().normalize();
            port = Integer.parseInt(args[4]);
            manifeste = Files.readString(dossierCompile.resolve("manifeste.txt"), StandardCharsets.US_ASCII);
            String requete = ligneQuiCommencePar(manifeste, "requete\t");
            String[] champs = requete == null ? new String[0] : requete.split("\t", -1);
            sql = champs.length == 7 ? champs[6] : "";
            switch (args[1]) {
                case "temps":
                    r = casTemps();
                    break;
                case "reseau":
                    r = casReseau();
                    break;
                case "reglages":
                    r = casReglages();
                    break;
                case "reglages-des-valeurs":
                    r = casReglagesDesValeurs();
                    break;
                case "malade":
                    r = casMalade(false, false);
                    break;
                case "rompue":
                    r = casMalade(true, false);
                    break;
                case "gardee":
                    r = casMalade(false, true);
                    break;
                case "lignes":
                    r = casLecture(E, "plus de 100 lignes visibles", "sous E");
                    break;
                case "texte":
                    r = casLecture(A, "la base rend, pour la colonne body de la table Note, une valeur que le manifeste"
                            + " n'admet pas (hors des bornes", "sous A");
                    break;
                case "texte-ouvert":
                    r = casLectureOuverte();
                    break;
                default:
                    r = new String[] {"echec", "cas inconnu : " + args[1]};
                    break;
            }
        } catch (Throwable e) {
            r = new String[] {"echec", "exception de l'essai : " + e.getClass().getSimpleName() + " : " + e.getMessage()
                + " ; " + (Hote.raisonDuMalade() == null ? "hote sain" : Hote.raisonDuMalade())};
        }
        for (Connection c : OUVERTES) {
            fermer(c);
        }
        System.out.println("RESULTAT\t" + r[0] + "\t" + Hote.texte(r[1]));
        System.out.flush();
        System.exit(0);
    }

    private static String sain() {
        return Hote.raisonDuMalade() == null ? "hote sain" : Hote.raisonDuMalade();
    }

    private static String[] casLecture(UUID qui, String fragment, String sous) throws Exception {
        Hote h = charger(dossierCompile, 10_000);
        h.brancher(connexion(WEB));
        Hote.Issue i = h.appelerSousUneIdentiteDEssai(ROUTE, qui);
        boolean ok = i.genre().equals("base") && i.lignes() == null && i.detail() != null && i.detail().contains(fragment)
                && Hote.raisonDuMalade() == null;
        return new String[] {ok ? "ok" : "echec", sous + " : " + i.dire() + " ; " + sain() + " ; tas de la JVM fille : "
            + Runtime.getRuntime().maxMemory() / (1024 * 1024) + " Mio au plus"};
    }

    /** Le corps d'une route qui compte jusqu'à n (variable 0), puis lit Note comme le compilateur l'écrit. */
    private static byte[] boucleEtLecture(int n) {
        return o(0x03, 0x40, 0x20, u(0), 0x41, s(1), 0x6A, 0x21, u(0), 0x20, u(0), 0x41, s(n), 0x49, 0x0D, u(0), 0x0B,
                corpsNormal(ZONE_NOTE));
    }

    /**
     * Le nombre de tours de boucleEtLecture qui prend environ `ms` millisecondes dans cette JVM : 3 000 000 tours
     * mesurés trois fois (la dernière compte : l'interprète est alors en train), puis une règle de trois.
     */
    private static long tours(String id, long ms) throws Exception {
        int essai = 3_000_000;
        Hote hc = charger(fautif(id + "-mesure", boucleEtLecture(essai)), 20_000);
        hc.brancher(connexion(WEB));
        long mesure = 0;
        for (int k = 0; k < 3; k++) {
            long d = System.nanoTime();
            Hote.Issue i = hc.appelerSousUneIdentiteDEssai(ROUTE, A);
            mesure = (System.nanoTime() - d) / 1_000_000;
            if (i.lignes() == null) {
                throw new IllegalStateException("mesure de la boucle : " + i.dire());
            }
        }
        return Math.max(1, Math.min(2_000_000_000L, essai * ms / Math.max(1, mesure)));
    }

    /** Un appel sous A, pour le calibrage : il doit lire, et durer de 800 à 2400 ms ; null s'il le fait. */
    private static String horsDeLaFenetre(Hote h, long tours) {
        long d = System.nanoTime();
        Hote.Issue libre = h.appelerSousUneIdentiteDEssai(ROUTE, A);
        long duree = (System.nanoTime() - d) / 1_000_000;
        if (libre.lignes() != null && duree >= 800 && duree <= 2400) {
            return null;
        }
        return tours + " tours, sans obstacle : " + libre.dire() + " en " + duree + " ms, hors de la fenetre (800 a 2400"
                + " ms) qui rend l'essai probant";
    }

    /**
     * Le nombre de tours est mesuré d'abord, dans cette JVM. Un essai dont la boucle sort de la fenêtre, ou passe le
     * temps maximal avant d'avoir envoyé la lecture (comptée sur une connexion d'essai), ne prouve rien : il est
     * refait, trois fois au plus, et jamais compté comme réussi.
     */
    private static String[] casTemps() throws Exception {
        String nonProbants = "";
        try (Connection adm = DriverManager.getConnection(url("postgres"))) {
            for (int essai = 1; essai <= 3; essai++) {
                long tours = tours("G54", 1500);
                AtomicInteger lues = new AtomicInteger();
                Connection vraie = connexion(WEB);
                Connection c = relayer(Connection.class, vraie, (m, a) -> {
                    if (appel(m, a, "prepareStatement", sql)) {
                        lues.incrementAndGet();
                    }
                    return TRANSMETTRE;
                });
                Hote h = charger(fautif("G54", boucleEtLecture((int) tours)), 3000);
                h.brancher(c);
                String hors = horsDeLaFenetre(h, tours);
                if (hors != null) {
                    nonProbants += " ; essai " + essai + " non probant : " + hors;
                    continue;
                }
                lues.set(0);
                Connection v = connexion("postgres");
                v.setAutoCommit(false);
                executer(v, "LOCK TABLE \"public\".\"Note\" IN ACCESS EXCLUSIVE MODE");
                Hote.Issue i;
                long bloque;
                String e;
                try {
                    long d = System.nanoTime();
                    i = h.appelerSousUneIdentiteDEssai(ROUTE, A);
                    bloque = (System.nanoTime() - d) / 1_000_000;
                    e = etat(adm, h.base().pid());
                } finally {
                    v.rollback();
                    v.close();
                }
                if (lues.get() == 0) {
                    nonProbants += " ; essai " + essai + " non probant : la boucle a passe le temps maximal avant la"
                            + " lecture (" + i.dire() + ")";
                    continue;
                }
                Hote.Issue ensuite = h.appelerSousUneIdentiteDEssai(ROUTE, A);
                boolean ok = i.genre().equals("temps") && Hote.raisonDuMalade() == null && e.equals(REPOS)
                        && ensuite.lignes() != null && ensuite.lignes().size() == 5;
                return new String[] {ok ? "ok" : "echec", "essai " + essai + ", " + tours + " tours ; Note verrouillee,"
                    + " lecture envoyee : " + i.dire() + ", en " + bloque + " ms ; " + sain() + " ; connexion " + e
                    + " ; verrou leve, l'appel suivant : " + ensuite.dire() + nonProbants};
            }
        }
        return new String[] {"echec", "aucun essai probant en trois" + nonProbants};
    }

    /**
     * Temps maximal 3000 ms : seul le délai du réseau, posé au temps qui reste, rend la main avant la fin de la grâce.
     */
    private static String[] casReseau() throws Exception {
        String nonProbants = "";
        try (Connection adm = DriverManager.getConnection(url("postgres"))) {
            for (int essai = 1; essai <= 3; essai++) {
                long tours = tours("G82", 1500);
                Connection vraie = connexion(WEB);
                AtomicBoolean arme = new AtomicBoolean();
                AtomicBoolean atteinte = new AtomicBoolean();
                Connection c = relayer(Connection.class, vraie, (m, a) -> {
                    if (!arme.get() || !appel(m, a, "prepareStatement", sql)) {
                        return TRANSMETTRE;
                    }
                    atteinte.set(true);
                    executer(vraie, "SET LOCAL statement_timeout = 0");
                    return vraie.prepareStatement("SELECT pg_catalog.pg_sleep(4)");
                });
                Hote h = charger(fautif("G82", boucleEtLecture((int) tours)), 3000);
                h.brancher(c);
                int pid = h.base().pid();
                String hors = horsDeLaFenetre(h, tours);
                if (hors != null) {
                    nonProbants += " ; essai " + essai + " non probant : " + hors;
                    continue;
                }
                arme.set(true);
                long d = System.nanoTime();
                Hote.Issue i = h.appelerSousUneIdentiteDEssai(ROUTE, A);
                long duree = (System.nanoTime() - d) / 1_000_000;
                String raison = Hote.raisonDuMalade();
                if (!atteinte.get()) {
                    nonProbants += " ; essai " + essai + " non probant : la boucle a passe le temps maximal avant la"
                            + " lecture (" + i.dire() + ")";
                    continue;
                }
                // La session du serveur dort encore (pg_sleep) : la JVM fille l'arrête elle-même, avant de rendre la main.
                texte(adm, "SELECT pg_catalog.pg_terminate_backend(" + pid + ")::pg_catalog.text");
                boolean partie = attendreLaFin(adm, pid);
                boolean ok = raison == null && i.genre().equals("temps") && i.detail() != null
                        && i.detail().contains("la base ne repond plus") && h.base().perdue() && duree < 3000 + Hote.GRACE
                        && partie;
                return new String[] {ok ? "ok" : "echec", "essai " + essai + ", " + tours + " tours ; la requete"
                    + " remplacee par pg_sleep(4) : " + i.dire() + ", en " + duree + " ms ; " + sain() + " ; base perdue : "
                    + h.base().perdue() + " ; session du serveur arretee ensuite : " + partie + nonProbants};
            }
        }
        return new String[] {"echec", "aucun essai probant en trois" + nonProbants};
    }

    /**
     * G76b : `seReveille`, la fermeture de la connexion rend la main ; le fil de garde l'a fermée avant la grâce :
     * hôte sain.
     */
    private static String[] casMalade(boolean seReveille, boolean gardeSansEffet) throws Exception {
        try (Connection adm = DriverManager.getConnection(url("postgres"))) {
            Connection vraie = connexion(WEB);
            AtomicBoolean bloque = new AtomicBoolean();
            AtomicBoolean interrompu = new AtomicBoolean();
            AtomicInteger fermetures = new AtomicInteger();
            Connection c = relayer(Connection.class, vraie, (m, a) -> {
                if (m.getName().equals("abort") && fermetures.incrementAndGet() == 1 && gardeSansEffet) {
                    throw new java.sql.SQLException("fermeture sans effet, pour l'essai");
                }
                if (!appel(m, a, "prepareStatement", sql)) {
                    return TRANSMETTRE;
                }
                PreparedStatement p = vraie.prepareStatement(sql);
                return relayer(PreparedStatement.class, p, (m2, a2) -> {
                    if (!appel(m2, a2, "executeQuery", null)) {
                        return TRANSMETTRE;
                    }
                    ResultSet r = p.executeQuery();
                    bloque.set(true);
                    long jusque = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                    while (System.nanoTime() < jusque && !(seReveille && vraie.isClosed())) {
                        try {
                            Thread.sleep(20);
                        } catch (InterruptedException x) {
                            interrompu.set(true);
                        }
                    }
                    return r;
                });
            });
            Hote h = charger(dossierCompile, 1000);
            h.brancher(c);
            int pid = h.base().pid();
            Hote.Issue i = h.appelerSousUneIdentiteDEssai(ROUTE, A);
            long rendu = System.nanoTime();
            String raison = Hote.raisonDuMalade();
            boolean partie = attendreLaFin(adm, pid);
            long apres = (System.nanoTime() - rendu) / 1_000_000;
            long verrous = nombre(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_locks WHERE pid = " + pid);
            boolean ok = (seReveille ? raison == null : raison != null && raison.contains(Hote.MALADE_TOURNE)) && bloque.get() && partie && verrous == 0
                    && vraie.isClosed() && h.base().perdue();
            return new String[] {ok ? "ok" : "echec", "temps maximal 1000 ms : " + i.dire() + " ; la session du serveur"
                + " (pid " + pid + ") " + (partie ? "a quitte pg_stat_activity " + apres + " ms apres la fin de l'appel"
                : "est encore la 3 s apres la fin de l'appel") + ", " + verrous + " verrou(s) ; la vraie connexion est"
                + " fermee : " + vraie.isClosed() + " ; fermetures demandees : " + fermetures.get() + " ; le fil bloque a ete interrompu : " + interrompu.get()};
        }
    }


    private static void fautifs(Connection adm) throws Exception {
        long dehors = PAGES_NOTE * 65_536L - 10;
        Object[][] cas = {
            {"G36", "lit deux fois", lire(ZONE_NOTE, lire(ZONE_NOTE, o(0x41, s(0), 0x20, u(0), 0x0B))),
                "deuxieme lecture de la table Note dans le meme appel"},
            {"G37", "donne une zone de 100 octets", o(0x41, s(0), 0x41, s(100), 0x10, u(0), 0x21, u(0), 0x41, s(0),
                0x20, u(0), 0x0B), "zone trop petite"},
            {"G38", "donne une zone qui sort de la memoire", o(0x41, s(dehors), 0x41, s(100), 0x10, u(0), 0x21, u(0),
                0x41, s(0), 0x20, u(0), 0x0B), "zone hors de la memoire"},
            {"G39", "rend une ligne de plus que lue", lire(ZONE_NOTE, o(0x41, s(0), 0x20, u(0), 0x41, s(1), 0x6A,
                0x0B)), "la route rend la liste (0, 6) ; l'hote a ecrit 5 ligne(s) a partir de 0"},
            {"G40", "rend une liste sans lire", o(0x41, s(0), 0x41, s(0), 0x0B),
                "rend une liste sans avoir lu la table Note"},
            {"G41", "rend la liste a partir de l'octet 8", lire(ZONE_NOTE, o(0x41, s(8), 0x20, u(0), 0x0B)),
                "la route rend la liste (8, 5)"},
            // i32.store8 est admise (le service HTTP écrit son JSON) ; un module peut donc changer la zone après la lecture.
            {"G101", "lit, puis change le premier octet de la zone (i32.store8) avant de rendre la liste",
                lire(ZONE_NOTE, o(0x41, s(0), 0x41, s(0), 0x2D, 0x00, 0x00, 0x41, s(1), 0x6A, 0x3A, 0x00, 0x00, 0x41,
                s(0), 0x20, u(0), 0x0B)), "les lignes de la zone ont change apres la lecture"},
        };
        for (Object[] c : cas) {
            Hote h = charger(fautif((String) c[0], (byte[]) c[2]), TEMPS);
            h.brancher(connexion(WEB));
            Hote.Issue i = h.appelerSousUneIdentiteDEssai(ROUTE, A);
            String e = etat(adm, h.base().pid());
            ligne(i.genre().equals("hote") && i.detail() != null && i.detail().contains((String) c[3]) && i.lignes() == null
                    && e.equals(REPOS), (String) c[0], "fautif", "un module qui " + c[1] + ", sous A : " + i.dire()
                    + " ; connexion " + e);
            liberer();
        }
    }


    private static void manifestesHostiles(Connection adm) throws Exception {
        byte[] wasm = Files.readAllBytes(dossierCompile.resolve("module.wasm"));
        Hote h42 = charger(dossier("G42", wasm, manifeste.replace(",title:Text<1..200>,", ",title:Text<1..5>,")), TEMPS);
        h42.brancher(connexion(WEB));
        Hote.Issue i42 = h42.appelerSousUneIdentiteDEssai(ROUTE, A);
        String e42 = etat(adm, h42.base().pid());
        ligne(i42.genre().equals("base") && i42.detail().contains("colonne title de la table Note")
                && i42.detail().contains("hors des bornes de Text<1..5>") && e42.equals(REPOS), "G42", "valeur",
                "manifeste qui borne title a 5 caracteres, sous A : " + i42.dire() + " ; connexion " + e42);
        liberer();

        refusDuDemarrage("G43", aLaMain("G43", "User", 4, 100L * (16 + 8 + 8 + 4 * 254 + 4 * 255), 32,
                "id:Id,email:Email,password:Text<1..255>", "\"id\", \"email\", \"password\""), "un module et un manifeste"
                + " ecrits a la main qui lisent la colonne Secret password de User", connexion(WEB),
                "ne peut pas lire la colonne password de la table User");

        refusDuDemarrage("G51", aLaMain("G51", "Absente", 1, 100L * 16, 16, "id:Id", "\"id\""), "un module et un"
                + " manifeste ecrits a la main qui lisent une table Absente", connexion(WEB),
                "la table Absente du manifeste est absente du schema public de la base");

        Hote h44 = charger(dossier("G44", wasm, manifeste.replace("\tNote\t100\t49\t", "\tNote\t100\t56\t")
                .replace(",public:Bool\t", ",public:Int\t")), TEMPS);
        refusDuDemarrage("G44", h44, "manifeste qui dit public:Int", connexion(WEB),
                "la colonne public de la table Note est de type boolean dans la base, le manifeste dit Int (bigint)");

        Hote h45 = charger(dossier("G45", wasm, manifeste.replace(",title:Text<1..200>,", ",titre:Text<1..200>,")
                .replace("\"title\"", "\"titre\"")), TEMPS);
        refusDuDemarrage("G45", h45, "manifeste qui lit une colonne titre", connexion(WEB),
                "la colonne titre de la table Note est absente de la base");
    }

    /** l'empreinte d'un mot de passe d'essai, faite par l'hôte, au plancher des itérations (rapide). */
    private static String empreinte(String motDePasse) {
        return new Empreintes(Empreintes.PLANCHER).hacher(motDePasse.getBytes(StandardCharsets.UTF_8));
    }


    private static void sources(Path racine) throws IOException {
        String base = Files.readString(racine.resolve("hote").resolve("Base.java"), StandardCharsets.UTF_8);
        String hote = Files.readString(racine.resolve("hote").resolve("Hote.java"), StandardCharsets.UTF_8);
        String noms = "prepareStatement|prepareCall|executeQuery|executeUpdate|executeLargeUpdate|execute|addBatch"
                + "|nativeSQL";
        Pattern appel = Pattern.compile("\\.(" + noms + ")\\(");
        // ecritureDeRoute.sql(), le texte d'une ligne `ecriture` du manifeste, est admis comme q.sql() : l'hôte le refait depuis
        // la table et les colonnes de la ligne et le compare au chargement (Hote.ecriture), avant tout appel.
        Pattern admis = Pattern.compile("\\.(" + noms + ")\\((SQL_[A-Z_]+|(q|ecritureDeRoute)\\.sql\\(\\)|)\\)");
        Pattern declaree = Pattern.compile("static final String (SQL_[A-Z_]+) = ");
        // Quantificateurs possessifs (*+, ++) : la boucle ne s'empile pas caractère par caractère (SQL_CONTROLE est
        // long), et ils ne changent pas ce qui est reconnu (un \ n'est pris que par \\., un " termine le littéral).
        Pattern litterale = Pattern.compile("static final String (SQL_[A-Z_]+) = \"(?:[^\"\\\\\\n]++|\\\\.)*+\""
                + "(?:\\s*+\\+\\s*+\"(?:[^\"\\\\\\n]++|\\\\.)*+\")*+;");
        int appels = compter(appel, base);
        Set<String> employees = new TreeSet<>();
        int bons = 0;
        int parLeTexte = 0;
        int lectures = 0;
        int ecritures = 0;
        List<String> fautes = new ArrayList<>();
        Matcher m = admis.matcher(base);
        while (m.find()) {
            bons++;
            if (m.group(2).startsWith("SQL_")) {
                employees.add(m.group(2));
            } else if (m.group(3) != null) {
                parLeTexte++;
                boolean lecture = m.group(3).equals("q");
                String faute = typeDuNom(base, m.start(), m.group(3), lecture ? "Requete" : "EcritureDeRoute");
                if (faute == null) {
                    if (lecture) {
                        lectures++;
                    } else {
                        ecritures++;
                    }
                } else {
                    fautes.add(m.group(2) + " : " + faute);
                }
            }
        }
        Matcher fabrique = Pattern.compile("new\\s+(?:Hote\\s*\\.\\s*)?(Requete|EcritureDeRoute)\\b|\\b(?:class|record"
                + "|interface|enum)\\s+(Hote|Requete|EcritureDeRoute)\\b|\\bimport\\b[^;]*\\b(Requete|EcritureDeRoute)\\b")
                .matcher(base);
        while (fabrique.find()) {
            fautes.add("Base.java fabrique ou masque un type de requete : " + fabrique.group());
        }
        Set<String> litterales = new TreeSet<>();
        m = litterale.matcher(base);
        while (m.find()) {
            litterales.add(m.group(1));
        }
        int declarees = compter(declaree, base);
        int dansHote = compter(appel, hote) + compter(Pattern.compile("createStatement\\("), hote);
        // une exception, une seule et nommée : le texte de schema.sql, que la commande `regles` joue dans une transaction
        // annulée (texteDuSchema).
        fautes.addAll(texteDuSchema(base, hote));
        boolean ok = appels > 0 && appels == bons + 1 && declarees == litterales.size()
                && litterales.containsAll(employees) && dansHote == 0 && fautes.isEmpty() && lectures > 0 && ecritures > 0
                && lectures + ecritures == parLeTexte;
        ligne(ok, "G46", "source", "hote\\Base.java : " + appels + " appel(s) au pilote qui preparent ou executent ("
                + noms.replace("|", ", ") + "), dont " + bons + " avec une constante SQL_, q.sql() ou"
                + " ecritureDeRoute.sql() (le texte d'une ligne requete ou ecriture du manifeste, refait et compare par"
                + " l'hote au chargement, ou celui du badge, fait par l'hote : ligne suivante) ou sans argument (une"
                + " requete deja preparee), et 1 avec le texte de schema.sql (la commande regles : compare a"
                + " l'empreinte du manifeste, joue dans une transaction toujours annulee ; aucun autre) ; par le texte du"
                + " manifeste : "
                + lectures + " q.sql() et " + ecritures + " ecritureDeRoute.sql(), chacun dans une methode dont ce nom"
                + " est un parametre Hote.Requete ou Hote.EcritureDeRoute, ni redeclare ni reaffecte avant l'appel, et"
                + " Base.java ne fabrique ni ne masque ces types" + (fautes.isEmpty() ? "" : " ; FAUTES : "
                + fautes) + " ; " + declarees + " constante(s) SQL_, faites de litteraux seulement : " + litterales
                + " ; hote\\Hote.java : " + dansHote + " appel au pilote (il ne tient que la Connection) ; un controle"
                + " du texte des sources, que G31 complete a l'execution");
        String[][] ecarts = {
            {"base", "String texteDuSchema = String.join(\"\\n\", corps);", "String texteDuSchema = String.join(\"\\n\","
                    + " corps) + c;", "une valeur ajoutee au texte de schema.sql"},
            {"base", "s.execute(texteDuSchema);", "s.execute(texteDuSchema);\n                s.execute(texteDuSchema);",
                    "le texte de schema.sql joue deux fois"},
            {"base", "                c.rollback();\n            }\n        } catch (SQLException e) {\n            throw new"
                    + " Hote.Refuse(\"schema.sql ne s'installe pas", "                c.commit();\n            }\n        }"
                    + " catch (SQLException e) {\n            throw new Hote.Refuse(\"schema.sql ne s'installe pas",
                    "schema.sql valide au lieu d'etre annule"},
            {"hote", "if (!sha256(schema).equals(empreinteDuSchema)) {", "if (schema.length == 0) {",
                    "schema.sql plus compare au manifeste"},
            {"hote", "return Base.reglesDuSchema(x, schema, attendu);", "Base.reglesDuSchema(x, schema, attendu);\n"
                    + "            return Base.reglesDuSchema(x, schema, attendu);", "un second appel"},
        };
        int ecartsVus = 0;
        List<String> aveugles = new ArrayList<>();
        for (String[] c : ecarts) {
            String t = c[0].equals("base") ? base : hote;
            int i = t.indexOf(c[1]);
            if (i < 0 || i != t.lastIndexOf(c[1])) {
                aveugles.add(c[3] + " (fragment introuvable ou en double)");
                continue;
            }
            String change = t.substring(0, i) + c[2] + t.substring(i + c[1].length());
            if ((c[0].equals("base") ? texteDuSchema(change, hote) : texteDuSchema(base, change)).isEmpty()) {
                aveugles.add(c[3] + " (pas vu)");
            } else {
                ecartsVus++;
            }
        }
        ligne(ecartsVus == ecarts.length, "G46", "source", "l'exception de schema.sql : " + ecartsVus + " changement(s)"
                + " vus sur " + ecarts.length + ", faits en memoire sur le texte de Base.java et de Hote.java"
                + (aveugles.isEmpty() ? "" : " ; MANQUES : " + aveugles));
        List<String> places = new ArrayList<>();
        List<String> fautesDeHote = fabriques(hote, places);
        ligne(fautesDeHote.isEmpty(), "G46", "source", "hote\\Hote.java fabrique " + places.size() + " Requete ou"
                + " EcritureDeRoute (le lecteur du manifeste : une lecture, ses deux pages, les pages d'un filtre, une ecriture ; le badge : la recherche, la"
                + " creation d'un compte, le rehachage), chacune avec un texte qui sort de requeteDeLecture,"
                + " requeteDEcriture ou requeteDuRehachage sur `table` ou `badge.table()`, directement ou par un nom local"
                + " declare ainsi et jamais reaffecte, ou de requeteDUnePage ou requeteFiltree sur la lecture du manifeste ; ces cinq"
                + " fonctions ne prennent que la table (ou sa lecture), le genre et les colonnes (ou le rang de l'une) : " + places + (fautesDeHote.isEmpty() ? "" : " ; FAUTES : " + fautesDeHote));
        // Le contre-essai, en mémoire : chaque changement du texte de Hote.java doit être vu (aucun fichier touché).
        String[][] changements = {
            {"requeteDuRehachage(badge.table(), refaites));", "requeteDuRehachage(badge.table(), refaites) + \" OR"
                    + " true\");", "une valeur ajoutee au texte du rehachage"},
            {"String sql = requeteDEcriture(table, creation, colonnes);", "String sql = requeteDEcriture(table, creation,"
                    + " colonnes) + f[7];", "une valeur ajoutee au texte d'une ecriture du manifeste"},
            {"        Requete q = new Requete(f[1], table, LIGNES_PAR_LECTURE, bloc, colonnes, sql);", "        sql = f[6];"
                    + "\n        Requete q = new Requete(f[1], table, LIGNES_PAR_LECTURE, bloc, colonnes, sql);",
                    "le nom du texte reaffecte avant la lecture"},
            {"static String requeteDuRehachage(String table, List<Colonne> colonnes) {", "static String"
                    + " requeteDuRehachage(String table, List<Colonne> colonnes, String valeur) {",
                    "une valeur en parametre de requeteDuRehachage"},
            {"requeteDUnePage(q, bras, true)));", "requeteDUnePage(q, bras, true) + f[6]));", "une valeur ajoutee au texte d'une page"},
            {"static String requeteDUnePage(Requete q, List<Bras> bras, boolean suivante) {", "static String requeteDUnePage("
                    + "Requete q, List<Bras> bras, boolean suivante, String tri) {", "une valeur en parametre de requeteDUnePage"},
            {"String sql = requeteFiltree(q, rang, j == 1);", "String sql = requeteFiltree(q, rang, j == 1) + f[2];",
                    "une valeur ajoutee au texte d'un filtre"},
            {"static String requeteFiltree(Requete q, int rang, boolean suivante) {", "static String requeteFiltree(Requete q,"
                    + " String champ, boolean suivante) {", "un texte en parametre de requeteFiltree"},
            {"requeteDeLecture(badge.table(), lues));", "requeteDeLecture(f[1], lues));", "une autre table que celle du"
                    + " manifeste"},
            {"        Requete q = new Requete(f[1], table, LIGNES_PAR_LECTURE, bloc, colonnes, sql);", "        Requete q = new"
                    + " Requete(f[1], table, LIGNES_PAR_LECTURE, bloc, colonnes, sql);\n        Requete r = new Requete(f[1],"
                    + " table, LIGNES_PAR_LECTURE, bloc, colonnes, sql);", "une sixieme place"},
            {"Requete q = new Requete(f[1], table, LIGNES_PAR_LECTURE, bloc, colonnes, sql);", "Requete q = new Requete(f[1],"
                    + " table, LIGNES_PAR_LECTURE, bloc, colonnes, \"SELECT 1\");", "un litteral pour texte"},
        };
        int vus = 0;
        List<String> manques = new ArrayList<>();
        for (String[] c : changements) {
            int i = hote.indexOf(c[0]);
            if (i < 0 || i != hote.lastIndexOf(c[0])) {
                manques.add(c[2] + " (fragment introuvable ou en double)");
                continue;
            }
            if (fabriques(hote.substring(0, i) + c[1] + hote.substring(i + c[0].length()), new ArrayList<>()).isEmpty()) {
                manques.add(c[2] + " (pas vu)");
            } else {
                vus++;
            }
        }
        ligne(vus == changements.length, "G46", "source", "le controle de Hote.java voit " + vus + " changement(s) sur "
                + changements.length + ", faits en memoire sur son texte" + (manques.isEmpty() ? ""
                : " ; MANQUES : " + manques));
    }

    /**
     * Base.reglesDuSchema joue une fois le texte de schema.sql, tel qu'il l'a reçu moins son BEGIN et son COMMIT, hors
     * de la validation automatique, et l'annule dans un `finally`, sans COMMIT ; ce texte ne sert nulle part ailleurs.
     * Hote ne l'appelle qu'une fois, dans empreinteDesRegles, après avoir comparé schema.sql à l'empreinte du
     * manifeste.
     */
    private static List<String> texteDuSchema(String base, String hote) {
        List<String> fautes = new ArrayList<>();
        String m = methode(base, "    static String reglesDuSchema(Connection c, byte[] schema, Attendu attendu) throws"
                + " Hote.Refuse {\n");
        List<String> suite = List.of("c.setAutoCommit(false);", "String texteDuSchema = String.join(\"\\n\", corps);",
                "s.execute(texteDuSchema);", "} finally {\n                c.rollback();\n");
        if (!dansLOrdre(m, suite) || m.contains("commit()")
                || compter(Pattern.compile("\\btexteDuSchema\\b"), base) != 2) {
            fautes.add("Base.reglesDuSchema ne joue pas une seule fois le texte de schema.sql, puis ROLLBACK");
        }
        m = methode(hote, "    private String empreinteDesRegles(Path dossier, Base.Configuration c) throws Refuse {\n");
        suite = List.of("if (!sha256(schema).equals(empreinteDuSchema)) {\n            throw new Refuse(",
                "return Base.reglesDuSchema(x, schema, attendu);");
        if (!dansLOrdre(m, suite) || compter(Pattern.compile("\\breglesDuSchema\\("), hote) != 1) {
            fautes.add("Hote.empreinteDesRegles ne compare pas schema.sql au manifeste avant le seul appel de"
                    + " Base.reglesDuSchema");
        }
        return fautes;
    }

    /** Le texte d'une méthode, de sa signature à son accolade de fin (quatre espaces) ; vide si elle n'y est pas une fois. */
    private static String methode(String source, String signature) {
        int i = source.indexOf(signature);
        int fin = i < 0 || i != source.lastIndexOf(signature) ? -1 : source.indexOf("\n    }\n", i);
        return fin < 0 ? "" : source.substring(i, fin);
    }

    /** Vrai si chaque fragment est une fois, et une seule, dans ce texte, dans cet ordre. */
    private static boolean dansLOrdre(String texte, List<String> fragments) {
        int place = -1;
        for (String f : fragments) {
            int i = texte.indexOf(f);
            if (i <= place || i != texte.lastIndexOf(f)) {
                return false;
            }
            place = i;
        }
        return true;
    }

    /** Les cinq fonctions de l'hôte qui font un texte SQL, et leur seule signature admise. */
    private static final String[] FONCTIONS_DU_TEXTE = {
        "static String requeteDEcriture(String table, boolean creation, List<Colonne> colonnes) {",
        "static String requeteDeLecture(String table, List<Colonne> colonnes) {",
        "static String requeteDuRehachage(String table, List<Colonne> colonnes) {",
        "static String requeteDUnePage(Requete q, List<Bras> bras, boolean suivante) {",
        "static String requeteFiltree(Requete q, int rang, boolean suivante) {",
    };

    /** Un texte fait par l'une d'elles, sur la table du manifeste ; les colonnes par un nom. */
    private static final Pattern TEXTE_FAIT = Pattern.compile("requeteDEcriture\\((?:table|badge\\.table\\(\\)), (?:true"
            + "|false|creation), \\w+\\)|(?:requeteDeLecture|requeteDuRehachage)\\((?:table|badge\\.table\\(\\)), \\w+\\)"
            + "|requeteDUnePage\\(q, bras, (?:true|false)\\)|requeteFiltree\\(q, rang, j == 1\\)");

    /**
     * les fautes des fabriques de Hote.java (le texte donné) ; `places` reçoit, pour chacune, son type et son dernier
     * argument (le texte SQL). Attendu : cinq Requete et trois EcritureDeRoute, aucune référence de constructeur,
     * chaque texte fait par une fonction de FONCTIONS_DU_TEXTE (TEXTE_FAIT), directement ou par un nom local de la
     * méthode déclaré `String nom = <TEXTE_FAIT>;` et jamais réaffecté ; ces fonctions sans surcharge.
     */
    private static List<String> fabriques(String hote, List<String> places) {
        List<String> fautes = new ArrayList<>();
        Matcher n = Pattern.compile("new\\s+(?:Hote\\s*\\.\\s*)?(Requete|EcritureDeRoute)\\s*\\(").matcher(hote);
        int lectures = 0;
        int ecritures = 0;
        while (n.find()) {
            String dedans = entreParentheses(hote, n.end() - 1);
            List<String> a = dedans == null ? List.of() : arguments(dedans);
            String texte = a.isEmpty() ? "" : a.get(a.size() - 1).replaceAll("\\s+", " ").trim();
            places.add(n.group(1) + ":" + texte);
            if (n.group(1).equals("Requete")) {
                lectures++;
            } else {
                ecritures++;
            }
            String faute = origineDuTexte(hote, n.start(), texte);
            if (faute != null) {
                fautes.add("new " + n.group(1) + " : " + faute);
            }
        }
        if (lectures != 5 || ecritures != 3) {
            fautes.add(lectures + " Requete et " + ecritures + " EcritureDeRoute fabriquees, 5 et 3 attendues");
        }
        if (Pattern.compile("\\b(?:Requete|EcritureDeRoute)\\s*::\\s*new\\b").matcher(hote).find()) {
            fautes.add("une reference de constructeur d'un type de requete");
        }
        for (String s : FONCTIONS_DU_TEXTE) {
            if (!hote.contains(s)) {
                fautes.add("signature changee ou absente : " + s);
            }
        }
        int declarees = compter(Pattern.compile("\\bString\\s+(?:requeteDEcriture|requeteDeLecture|requeteDuRehachage|requeteDUnePage|requeteFiltree)"
                + "\\s*\\("), hote);
        if (declarees != FONCTIONS_DU_TEXTE.length) {
            fautes.add(declarees + " declarations des fonctions du texte, " + FONCTIONS_DU_TEXTE.length + " attendues");
        }
        return fautes;
    }

    /** null si le texte (le dernier argument, à cette position de `source`) sort d'une fonction de l'hôte ; sinon pourquoi. */
    private static String origineDuTexte(String source, int position, String texte) {
        if (TEXTE_FAIT.matcher(texte).matches()) {
            return null;
        }
        if (!texte.matches("[a-z]\\w*")) {
            return "le texte `" + texte + "` ne sort pas d'une fonction du texte";
        }
        Matcher signature = Pattern.compile("\\n[ \\t]+(?:(?:private|public|protected|static|final|synchronized)\\s+)*"
                + "[\\w<>\\[\\],.? ]+?\\s(\\w+)\\(([^()]*)\\)\\s*(?:throws\\s+[\\w.,\\s]+?)?\\s*\\{").matcher(source);
        int debut = -1;
        while (signature.find() && signature.end() <= position) {
            debut = signature.end();
        }
        if (debut < 0) {
            return "aucune methode autour de `" + texte + "`";
        }
        String corps = source.substring(debut, position);
        Matcher d = Pattern.compile("\\bString\\s+" + texte + "\\s*=\\s*([^;]*);").matcher(corps);
        if (!d.find() || !TEXTE_FAIT.matcher(d.group(1).replaceAll("\\s+", " ").trim()).matches() || d.find()) {
            return "le nom `" + texte + "` n'est pas declare une seule fois dans la methode par une fonction du texte";
        }
        if (compter(Pattern.compile("\\b" + texte + "\\s*(?:[-+*/%&|^]|<<|>>>?)?=(?!=)"), corps) != 1) {
            return "le nom `" + texte + "` est reaffecte avant la fabrique";
        }
        return null;
    }

    /** Le texte entre la parenthèse ouvrante à `debut` et sa fermante, les littéraux sautés ; null sans fermante. */
    private static String entreParentheses(String s, int debut) {
        int profondeur = 0;
        for (int k = debut; k < s.length(); k++) {
            char c = s.charAt(k);
            if (c == '"' || c == '\'') {
                k = finDuLitteral(s, k);
            } else if (c == '(') {
                profondeur++;
            } else if (c == ')' && --profondeur == 0) {
                return s.substring(debut + 1, k);
            }
        }
        return null;
    }

    /** Les arguments de premier niveau d'une liste (sans ses parenthèses), séparés par les virgules hors littéraux. */
    private static List<String> arguments(String a) {
        List<String> r = new ArrayList<>();
        int profondeur = 0;
        int depart = 0;
        for (int k = 0; k < a.length(); k++) {
            char c = a.charAt(k);
            if (c == '"' || c == '\'') {
                k = finDuLitteral(a, k);
            } else if (c == '(' || c == '[' || c == '{') {
                profondeur++;
            } else if (c == ')' || c == ']' || c == '}') {
                profondeur--;
            } else if (c == ',' && profondeur == 0) {
                r.add(a.substring(depart, k));
                depart = k + 1;
            }
        }
        r.add(a.substring(depart));
        return r;
    }

    /** L'indice du guillemet qui ferme le littéral ouvert à `k` (les échappements sautés). */
    private static int finDuLitteral(String s, int k) {
        char q = s.charAt(k);
        int j = k + 1;
        while (j < s.length() && s.charAt(j) != q) {
            j += s.charAt(j) == '\\' ? 2 : 1;
        }
        return j;
    }

    /**
     * null si, à cette position de Base.java, le nom est le paramètre de type Hote.&lt;type&gt; de la méthode qui
     * l'entoure (la plus proche signature avant lui), sans autre déclaration de ce nom (variable typée, paramètre de
     * lambda) ni affectation entre la signature et l'appel ; sinon ce qui manque.
     */
    private static String typeDuNom(String source, int position, String nom, String type) {
        Matcher signature = Pattern.compile("\\n[ \\t]+(?:(?:private|public|protected|static|final|synchronized)\\s+)*"
                + "[\\w<>\\[\\],.? ]+?\\s(\\w+)\\(([^()]*)\\)\\s*(?:throws\\s+[\\w.,\\s]+?)?\\s*\\{").matcher(source);
        int fin = -1;
        String parametres = null;
        String methode = null;
        while (signature.find() && signature.end() <= position) {
            fin = signature.end();
            parametres = signature.group(2);
            methode = signature.group(1);
        }
        if (parametres == null) {
            return "aucune methode autour de l'appel";
        }
        if (!Pattern.compile("(?:^|,)\\s*(?:final\\s+)?Hote\\s*\\.\\s*" + type + "\\s+" + nom + "\\s*(?:,|$)")
                .matcher(parametres).find()) {
            return "la methode " + methode + " n'a pas de parametre `Hote." + type + " " + nom + "` (" + parametres.trim()
                    + ")";
        }
        String corps = source.substring(fin, position);
        if (Pattern.compile("[\\w>\\]]\\s+" + nom + "\\s*[=:;,)]|\\b" + nom + "\\s*(?:\\)\\s*)?->|\\b" + nom
                + "\\s*(?:[-+*/%&|^]|<<|>>>?)?=(?!=)").matcher(corps).find()) {
            return "le nom " + nom + " est redeclare ou reaffecte dans " + methode + " avant l'appel";
        }
        return null;
    }

    private static int compter(Pattern p, String texte) {
        int n = 0;
        Matcher m = p.matcher(texte);
        while (m.find()) {
            n++;
        }
        return n;
    }

    private static void nonVerifies() {
        nonVerifie("G/E", "base", "le refus d'un encodage du client autre que UTF8 n'est pas joue : le pilote JDBC pose"
                + " lui-meme client_encoding a UTF8 (non essaye ici) ; celui du serveur l'est (G50)");
        nonVerifie("G/C", "base", "parmi les controles de chaque lecture, ne sont pas joues : un autre nombre ou d'autres"
                + " noms de colonnes (le texte nomme ses cinq colonnes : la base ne peut en rendre d'autres qu'en refusant"
                + " la requete, G34), un texte qui n'est pas de l'UTF-8 (decodage strict) ou qui porte un octet nul (une base"
                + " UTF8 n'en garde pas ; non essaye ici), un Int hors de ses bornes (Note n'a pas de colonne Int) ; le"
                + " type, NULL et un texte trop long le sont (G48, G49, G77)");
    }

    // ------------------------------------------------------------------ outils : la base

    private static String url(String role) {
        return url(role, "dv_lecture");
    }

    private static String url(String role, String base) {
        return "jdbc:postgresql://127.0.0.1:" + port + "/" + base + "?user=" + role
                + "&sslmode=disable&ApplicationName=EssaisBase";
    }

    /**
     * L'adresse d'une connexion donnée à l'hôte : celle de url, plus le search_path de la session posé à son
     * ouverture, l'option Base.OPTION_DU_CHEMIN (`-c search_path=pg_catalog,pg_temp`), écrite pour l'adresse JDBC.
     */
    private static String urlDeLHote(String role, String base) {
        return url(role, base) + "&options=-c%20search_path%3Dpg_catalog%2Cpg_temp";
    }

    private static Connection connexion(String role) throws SQLException {
        Connection c = DriverManager.getConnection(urlDeLHote(role, "dv_lecture"));
        OUVERTES.add(c);
        connexionsOuvertes++;
        return c;
    }

    private static Connection ordinaire(String role) throws SQLException {
        Connection c = DriverManager.getConnection(url(role));
        OUVERTES.add(c);
        connexionsOuvertes++;
        return c;
    }

    private static void fermer(Connection c) {
        try {
            c.close();
        } catch (SQLException e) {
            // Rien : la connexion est déjà perdue.
        }
    }

    private static void executer(Connection c, String ordre) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(ordre);
        }
    }

    private static long nombre(Connection c, String requete) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(requete)) {
            return r.next() ? r.getLong(1) : -1;
        }
    }

    private static String texte(Connection c, String requete) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(requete)) {
            return r.next() ? r.getString(1) : null;
        }
    }

    private static List<List<String>> lignesAdmin(Connection c, String requete) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(requete)) {
            List<List<String>> l = new ArrayList<>();
            while (r.next()) {
                List<String> ligne = new ArrayList<>();
                for (int k = 0; k < GENRES.length(); k++) {
                    char g = GENRES.charAt(k);
                    ligne.add(g == 'U' ? String.valueOf(r.getObject(k + 1, UUID.class)) : g == 'B'
                            ? String.valueOf(r.getBoolean(k + 1)) : r.getString(k + 1));
                }
                l.add(ligne);
            }
            return l;
        }
    }

    /** L'état d'une connexion vue par la base : son état, sa transaction, ses verrous sur Note. */
    private static String etat(Connection adm, int pid) throws SQLException {
        try (PreparedStatement p = adm.prepareStatement("SELECT a.state, a.xact_start IS NULL, (SELECT pg_catalog.count(*)"
                + " FROM pg_catalog.pg_locks AS l WHERE l.pid = a.pid AND l.locktype = 'relation' AND l.relation ="
                + " '\"public\".\"Note\"'::pg_catalog.regclass) FROM pg_catalog.pg_stat_activity AS a WHERE a.pid = ?")) {
            p.setInt(1, pid);
            try (ResultSet r = p.executeQuery()) {
                if (!r.next()) {
                    return "absente de pg_stat_activity";
                }
                return r.getString(1) + ", " + (r.getBoolean(2) ? "sans transaction" : "transaction ouverte") + ", "
                        + r.getLong(3) + " verrou sur Note";
            }
        }
    }

    /**
     * Sur la connexion de l'hôte, hors de lui : les réglages de la session (app.user_id, statement_timeout,
     * transaction_read_only, search_path) et ce qu'elle voit sans identité.
     */
    private static String[] sessionBrute(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT pg_catalog.current_setting("
                + "'app.user_id', true), pg_catalog.current_setting('statement_timeout'),"
                + " pg_catalog.current_setting('transaction_read_only'), (SELECT pg_catalog.count(*) FROM"
                + " \"public\".\"Note\")::pg_catalog.text, pg_catalog.current_setting('search_path')")) {
            r.next();
            return new String[] {r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5)};
        } finally {
            c.rollback();
        }
    }

    /**
     * Le même SELECT, lancé à la main : psql, rôle dv_lec_web, `BEGIN ; SET LOCAL app.user_id = '<identité>' ; <le
     * texte du manifeste> ; ROLLBACK`, sortie non alignée, champs et lignes séparés par un octet nul (-z -0).
     */
    private static List<List<String>> manuel(String identite, String nom) throws IOException, InterruptedException {
        Path f = travail.resolve("manuel-" + nom + ".sql");
        Path sortie = travail.resolve("manuel-" + nom + ".txt");
        Path erreurs = travail.resolve("manuel-" + nom + ".err");
        Files.write(f, ("BEGIN;\nSET LOCAL app.user_id = '" + identite + "';\n" + sql + ";\nROLLBACK;\n")
                .getBytes(StandardCharsets.US_ASCII));
        ProcessBuilder pb = new ProcessBuilder(psql, "-h", "127.0.0.1", "-p", String.valueOf(port), "-U", WEB, "-d",
                "dv_lecture", "-X", "-q", "-A", "-t", "-z", "-0", "-v", "ON_ERROR_STOP=1", "-f", f.toString());
        pb.environment().put("PGCLIENTENCODING", "UTF8");
        // `-c lc_messages=C` (PGOPTIONS, posé par base.ps1 pour ses propres psql) n'est permis qu'au superutilisateur :
        // le rôle de connexion ordinaire le verrait refuser sa connexion.
        pb.environment().remove("PGOPTIONS");
        pb.redirectOutput(sortie.toFile());
        pb.redirectError(erreurs.toFile());
        Process p = pb.start();
        if (!p.waitFor(60, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IllegalStateException("psql ne rend pas la main en 60 s");
        }
        if (p.exitValue() != 0) {
            throw new IllegalStateException("psql : code " + p.exitValue() + " : " + new String(Files.readAllBytes(erreurs),
                    StandardCharsets.UTF_8).trim());
        }
        String s = new String(Files.readAllBytes(sortie), StandardCharsets.UTF_8).replace("\r\n", "\n");
        List<List<String>> l = new ArrayList<>();
        if (s.isEmpty()) {
            return l;
        }
        if (!s.endsWith("\0")) {
            throw new IllegalStateException("sortie de psql inattendue : elle ne finit pas par un octet nul");
        }
        String[] champs = s.substring(0, s.length() - 1).split("\0", -1);
        if (champs.length % GENRES.length() != 0) {
            throw new IllegalStateException("sortie de psql inattendue : " + champs.length + " champs");
        }
        for (int k = 0; k < champs.length; k += GENRES.length()) {
            List<String> ligne = new ArrayList<>();
            for (int c = 0; c < GENRES.length(); c++) {
                String v = champs[k + c];
                ligne.add(GENRES.charAt(c) != 'B' ? v : v.equals("t") ? "true" : v.equals("f") ? "false" : "?" + v);
            }
            l.add(ligne);
        }
        return l;
    }

    /** La route rend-elle exactement les lignes du SELECT à la main (comme multiensembles), au nombre attendu ? */
    private static boolean comparer(String id, String quoi, Hote.Issue i, List<List<String>> manuel, int attendues) {
        boolean rend = i != null && i.genre().equals("rend") && i.lignes() != null;
        boolean egales = rend && triees(i.lignes()).equals(triees(manuel));
        boolean ok = egales && manuel.size() == attendues;
        ligne(ok, id, "lecture", quoi + " : " + (i == null ? "aucune issue" : i.dire()) + (rend ? " (" + noms(i.lignes())
                + ")" : "") + " ; le meme SELECT a la main (psql, " + WEB + ", SET LOCAL app.user_id) : " + manuel.size()
                + " ligne(s) (" + noms(manuel) + ")" + (egales ? ", les memes, valeur pour valeur" : ", DIFFERENTES")
                + " ; attendues : " + attendues);
        return ok;
    }

    private static List<String> triees(List<List<String>> l) {
        List<String> t = new ArrayList<>();
        for (List<String> x : l) {
            t.add(String.join("\u0000", x));
        }
        Collections.sort(t);
        return t;
    }

    private static List<String> nomsDe(Hote.Issue i) {
        List<String> n = new ArrayList<>();
        if (i != null && i.lignes() != null) {
            for (List<String> x : i.lignes()) {
                n.add(NOMS.getOrDefault(x.get(0), "?"));
            }
        }
        return n;
    }

    private static String noms(List<List<String>> l) {
        List<String> n = new ArrayList<>();
        int d = 0;
        for (List<String> x : l) {
            String nom = NOMS.getOrDefault(x.get(0), "?");
            if (nom.startsWith("d")) {
                d++;
            } else {
                n.add(nom);
            }
        }
        Collections.sort(n);
        return String.join(" ", n) + (d > 0 ? (n.isEmpty() ? "" : " + ") + d + " note(s) de D" : "");
    }

    private static String montre(String v) {
        return v == null ? "null" : "'" + v + "'";
    }

    private static String idDeD(int n) {
        return "dddddddd-0000-0000-0000-" + String.format("%012d", n);
    }

    private static String ligneQuiCommencePar(String texte, String debut) {
        for (String l : texte.split("\n")) {
            if (l.startsWith(debut)) {
                return l;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ outils : les dossiers et les modules

    private static Hote charger(Path d, long tempsMax) throws Hote.Refuse {
        return Hote.chargerPourLeBanc(d, new Hote.Options(tempsMax, null, null));
    }

    /** Un dossier de module : module.wasm, manifeste.txt, et le schema.sql compilé (le manifeste en donne l'empreinte). */
    private static Path dossier(String id, byte[] wasm, String man) throws IOException {
        Path d = travail.resolve(id);
        Files.createDirectories(d);
        Files.write(d.resolve("module.wasm"), wasm);
        Files.write(d.resolve("manifeste.txt"), man.getBytes(StandardCharsets.US_ASCII));
        Files.copy(dossierCompile.resolve("schema.sql"), d.resolve("schema.sql"), StandardCopyOption.REPLACE_EXISTING);
        return d;
    }

    /**
     * Un module et un manifeste écrits à la main pour une route GET /&lt;table&gt; qui lit `table` (import
     * hote.&lt;table&gt;.all, 100 lignes au plus, bloc de `bloc` octets, zone de `zone` octets, `pages` pages) : la forme
     * de ce qu'écrit le compilateur, pour une lecture qu'aucune source ne donne. Rend l'hôte chargé.
     */
    private static Hote aLaMain(String id, String table, int pages, long zone, int bloc, String colonnes,
            String champs) throws IOException, Hote.Refuse {
        String route = "GET /" + table.toLowerCase(java.util.Locale.ROOT);
        byte[] wasm = module(table + ".all", route, pages, corpsNormal(zone));
        String m = "# langage:genere manifeste.txt\nformat\t1\ncompilateur\tetape-1\n"
                + "empreinte\tsource\t" + "0".repeat(64) + "\n"
                + "empreinte\tmodule.wasm\t" + sha256(wasm) + "\n"
                + ligneQuiCommencePar(manifeste, "empreinte\tschema.sql\t") + "\n"
                + "memoire\t" + pages + "\t" + pages + "\n"
                + "import\thote\t" + table + ".all\tfonction\ti32,i32\ti32\n"
                + "export\t" + route + "\tfonction\t-\ti32,i32\n"
                + "export\tmemoire\tmemoire\n"
                + "route\t" + route + "\t-\tList<" + table + ">\tconnecte\n"
                + "requete\t" + table + ".all\t" + table + "\t100\t" + bloc + "\t" + colonnes + "\tSELECT " + champs
                + " FROM \"public\".\"" + table + "\" ORDER BY \"id\"\n"
                + "lecture\t" + route + "\t" + table + ".all\tconnecte\n"
                + "role\t" + APP + "\n"
                + "fin\n";
        return charger(dossier(id, wasm, m), TEMPS);
    }

    /** Un module fautif : celui de la lecture de Note, avec ce corps ; le manifeste compilé, son empreinte changée. */
    private static Path fautif(String id, byte[] corps) throws IOException {
        byte[] wasm = module("Note.all", ROUTE, PAGES_NOTE, corps);
        return dossier(id, wasm, manifeste.replaceFirst("\nempreinte\tmodule\\.wasm\t[0-9a-f]{64}\n",
                "\nempreinte\tmodule.wasm\t" + sha256(wasm) + "\n"));
    }

    /** Le corps de la route comme le compilateur l'écrit : lire la zone, arrêter au-delà de 100 lignes, rendre (0, n). */
    private static byte[] corpsNormal(long zone) {
        return lire(zone, o(0x20, u(0), 0x41, s(100), 0x4B, 0x04, 0x40, 0x00, 0x0B, 0x41, s(0), 0x20, u(0), 0x0B));
    }

    /** Lire la table dans la zone [0, zone) et garder le nombre de lignes dans la variable 0, puis la suite. */
    private static byte[] lire(long zone, byte[] suite) {
        return o(0x41, s(0), 0x41, s(zone), 0x10, u(0), 0x21, u(0), suite);
    }

    /**
     * Un module de lecture comme le compilateur l'écrit : le marqueur, deux types ((i32, i32) -> (i32) et
     * () -> (i32, i32)), l'import hote.<importe>, une fonction, une mémoire de `pages` pages fixes, les exports de la
     * route et de la mémoire, le corps (une variable i32).
     */
    private static byte[] module(String importe, String route, int pages, byte[] corps) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.writeBytes(new byte[] {0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00});
        section(f, 0, o(nom("langage:genere"), "module.wasm".getBytes(StandardCharsets.US_ASCII)));
        section(f, 1, o(u(2), 0x60, u(2), 0x7F, 0x7F, u(1), 0x7F, 0x60, u(0), u(2), 0x7F, 0x7F));
        section(f, 2, o(u(1), nom("hote"), nom(importe), 0x00, u(0)));
        section(f, 3, o(u(1), u(1)));
        section(f, 5, o(u(1), 0x01, u(pages), u(pages)));
        section(f, 7, o(u(2), nom(route), 0x00, u(1), nom("memoire"), 0x02, u(0)));
        byte[] c = o(u(1), u(1), 0x7F, corps);
        section(f, 10, o(u(1), u(c.length), c));
        return f.toByteArray();
    }

    private static void section(ByteArrayOutputStream f, int id, byte[] contenu) {
        f.write(id);
        f.writeBytes(u(contenu.length));
        f.writeBytes(contenu);
    }

    private static byte[] o(Object... parties) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        for (Object p : parties) {
            if (p instanceof Integer i) {
                f.write(i);
            } else if (p instanceof byte[] b) {
                f.writeBytes(b);
            } else {
                throw new IllegalArgumentException(String.valueOf(p));
            }
        }
        return f.toByteArray();
    }

    /** LEB128 sans signe. */
    private static byte[] u(long v) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        long reste = v;
        do {
            int b = (int) (reste & 0x7F);
            reste >>>= 7;
            f.write(reste != 0 ? b | 0x80 : b);
        } while (reste != 0);
        return f.toByteArray();
    }

    /** LEB128 signé. */
    private static byte[] s(long v) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        long reste = v;
        while (true) {
            int b = (int) (reste & 0x7F);
            reste >>= 7;
            if ((reste == 0 && (b & 0x40) == 0) || (reste == -1 && (b & 0x40) != 0)) {
                f.write(b);
                return f.toByteArray();
            }
            f.write(b | 0x80);
        }
    }

    private static byte[] nom(String texte) {
        byte[] b = texte.getBytes(StandardCharsets.UTF_8);
        return o(u(b.length), b);
    }

    /** SHA-256, écrit ici : les essais ne prennent pas l'empreinte de l'hôte pour juger l'hôte. */
    private static String sha256(byte[] octets) {
        try {
            StringBuilder sb = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(octets)) {
                sb.append(String.format("%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Une connexion qui note les appels de l'hôte qui ferment une transaction (commit, rollback), entre autres. */
    private static final class Journal implements InvocationHandler {
        private final Connection vraie;
        final List<String> appels = Collections.synchronizedList(new ArrayList<>());

        Journal(Connection vraie) {
            this.vraie = vraie;
        }

        @Override
        public Object invoke(Object proxy, Method m, Object[] a) throws Throwable {
            String n = m.getName();
            if (n.equals("commit") || n.equals("rollback") || n.equals("setAutoCommit") || n.equals("abort")
                    || n.equals("close")) {
                appels.add(n + (a == null || a.length == 0 || n.equals("abort") ? "" : "(" + a[0] + ")"));
            }
            try {
                return m.invoke(vraie, a);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        Connection connexion() {
            return (Connection) Proxy.newProxyInstance(EssaisBase.class.getClassLoader(), new Class<?>[] {Connection.class},
                    this);
        }
    }
}
