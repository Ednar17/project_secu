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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Le critère de fin de l'étape, et les lignes qui le prouvent :
 *  - une route qui écrit puis tombe sur un piège ne laisse rien en base : W20 (piège), W21 (temps), W22 (plafond
 *    d'instructions), W29 (la connexion coupée après l'écriture, avant la validation) ;
 *  - un corps JSON malformé, un champ manquant ou en trop donnent le refus du module (le 400 du serveur) : W18.
 *
 * L'identité est une identité d'ESSAI, donnée ici (A, B, C) : l'hôte minimal n'a ni authentification ni HTTP, et
 * seul ce banc l'appelle ainsi (ecrireSousUneIdentiteDEssai, même paquet, pas public). Les modules modifiés sont
 * ceux du compilateur, quelques octets changés à une seule place (le reste identique), sauf celui de W43 (la
 * seconde barrière de l'hôte), écrit ici à la main sur le manifeste de hote\base\valeurs.lg ; les données sont
 * posées par le superutilisateur (preparer) ; base.ps1 supprime les bases et les rôles à la fin. La lettre W ne
 * sert à aucun autre essai de la base (G, et Y dans EssaisHote).
 *
 * Usage : java -cp &lt;classes&gt;;&lt;jar d'Endive&gt;;&lt;pilote pgjdbc&gt; EssaisEcriture &lt;racine&gt; &lt;travail&gt;
 * &lt;psql.exe&gt; &lt;port&gt; &lt;module notes-ecriture&gt; &lt;module ecriture-au-nom&gt; &lt;schéma de b50-ref&gt;
 * &lt;module s18e&gt; &lt;module valeurs&gt;.
 * Code de retour : 0 si aucune ligne n'est ECHOUE, 1 sinon, 2 si les essais ne peuvent pas tourner.
 */
public final class EssaisEcriture {

    private EssaisEcriture() {
    }

    private static final UUID A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID B = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID C = UUID.fromString("33333333-3333-3333-3333-333333333333");
    /** Le projet de A, dans les scénarios S18. */
    private static final UUID P = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID A1 = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID B1 = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000001");
    private static final UUID B2 = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");
    private static final String APP = "dv_ecr_app";
    private static final String WEB = "dv_ecr_web";
    private static final String BASE = "dv_ecriture";
    private static final long TEMPS = 2000;
    private static final String REPOS = "idle, sans transaction, 0 verrou sur Note";
    private static final String CREATION = "INSERT INTO \"public\".\"Note\" (\"id\", \"title\", \"body\", \"public\","
            + " \"author\") VALUES (?, ?, ?, ?, ?)";

    private static int reussis;
    private static int echoues;
    private static int nonVerifies;
    private static Path racine;
    private static Path travail;
    private static String psql;
    private static int port;
    private static Path notes;
    private static Path auNom;
    private static Path s18c;
    private static Path s18e;
    private static Path valeurs;
    private static final List<Connection> OUVERTES = new ArrayList<>();
    private static int connexionsOuvertes;
    private static final List<Hote> OUVRANTS = new ArrayList<>();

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

    public static void main(String[] args) throws IOException {
        if (args.length == 6 && args[0].equals("--malade")) {
            seulMalade(args);
            return;
        }
        if (args.length != 9) {
            System.out.println("ECHEC : " + args.length + " argument(s), il en faut neuf : la racine du projet, le dossier"
                    + " de travail, psql.exe, le port de la base jetable, puis les dossiers des sorties compilees de"
                    + " notes-ecriture, ecriture-au-nom, b50-ref (le schema de S18c), s18e et valeurs.");
            System.exit(2);
        }
        racine = Path.of(args[0]).toAbsolutePath().normalize();
        travail = Path.of(args[1]).toAbsolutePath().normalize();
        psql = args[2];
        port = Integer.parseInt(args[3]);
        notes = Path.of(args[4]).toAbsolutePath().normalize();
        auNom = Path.of(args[5]).toAbsolutePath().normalize();
        s18c = Path.of(args[6]).toAbsolutePath().normalize();
        s18e = Path.of(args[7]).toAbsolutePath().normalize();
        valeurs = Path.of(args[8]).toAbsolutePath().normalize();
        Files.createDirectories(travail);
        System.out.println("Ecritures sur la base jetable 127.0.0.1:" + port + " (bases dv_ecriture, dv_ecriture_s18c,"
                + " dv_ecriture_s18e et dv_ecriture_valeurs, roles dv_ecr_*), Java " + System.getProperty("java.version")
                + ", hote minimal sur Endive 1.3.1, temps maximal " + TEMPS + " ms par defaut");
        Connection adm;
        try {
            adm = DriverManager.getConnection(url("postgres", BASE));
        } catch (SQLException e) {
            System.out.println("ECHEC : la connexion d'administration a la base jetable est refusee (SQLSTATE "
                    + e.getSQLState() + ") : les essais ne peuvent pas tourner.");
            System.exit(2);
            return;
        }
        try {
            jouer(adm);
        } catch (Exception e) {
            ligne(false, "W/X", "banc", "essai interrompu : " + e.getClass().getSimpleName() + " : " + e.getMessage());
        } finally {
            fermer(adm);
            liberer();
        }
        System.out.println();
        System.out.println("Ecriture : " + reussis + " REUSSI, " + echoues + " ECHOUE, " + nonVerifies + " NON VERIFIE.");
        System.exit(echoues == 0 ? 0 : 1);
    }

    private static void jouer(Connection adm) throws Exception {
        modules();
        preparer(adm);
        etatDeLaBase(adm);
        Hote h = charger(notes, TEMPS);
        Connection web = connexion(WEB, BASE);
        h.brancher(web);
        ligne(!web.getAutoCommit(), "W03", "demarrage", "le module de notes-ecriture, quatre routes qui ecrivent et une qui"
                + " lit : charge ; brancher(" + WEB + ") accepte (pid " + h.base().pid() + ", droits INSERT et DELETE des"
                + " tables ecrites controles) ; la connexion quitte la validation automatique");
        proprietaires(adm, h);
        valeurs(adm, h);
        deuxLecteurs(adm, h);
        liberer();
        transactions(adm);
        liberer();
        lignesTouchees(adm);
        liberer();
        derives(adm);
        liberer();
        cascades(adm);
        liberer();
        chemin(adm);
        liberer();
        demarrages(adm);
        liberer();
        scenarios();
        liberer();
        barriere();
        liberer();
        horsDuBanc(adm);
        liberer();
        malade();
        nonVerifies();
        long restantes = jusquAZero(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_stat_activity WHERE"
                + " application_name IN ('EssaisEcriture', '" + Base.APPLICATION + "') AND pid <> pg_catalog.pg_backend_pid()");
        ligne(Hote.raisonDuMalade() == null && restantes == 0, "W38", "banc", "fin des essais : aucun hote malade dans ce"
                + " processus (" + (Hote.raisonDuMalade() == null ? "sain" : Hote.raisonDuMalade()) + ") ; "
                + connexionsOuvertes + " connexion(s) d'essai ouvertes, toutes fermees : " + restantes + " encore vue(s)"
                + " par la base (pg_stat_activity), hors celle de l'administration");
    }

    // ------------------------------------------------------------------ W01, W02 : les modules, les données, les rôles

    private static void modules() throws IOException {
        String m = manifeste(notes);
        boolean ok = m.contains("\necriture\tPOST /notes\tNote.create\tid:Id,title:Text<1..200>,body:Text<0..20000>,"
                + "public:Bool,author:Ref<User>\tauthor\t122262\t" + CREATION + "\n")
                && m.contains("\necriture\tDELETE /notes\tNote.delete\tid:Id\t-\t1070\tDELETE FROM ONLY \"public\".\"Note\""
                + " WHERE \"id\" = ?\n")
                && m.contains("\necriture\tPOST /shares\tShare.create\tid:Id,note:Ref<Note>,with:Ref<User>,owner:Ref<User>"
                + "\towner\t1118\tINSERT INTO \"public\".\"Share\" (\"id\", \"note\", \"with\", \"owner\") VALUES (?, ?, ?,"
                + " ?)\n")
                && m.contains("\necriture\tDELETE /shares\tShare.delete\tid:Id\t-\t1070\tDELETE FROM ONLY"
                + " \"public\".\"Share\" WHERE \"id\" = ?\n")
                && m.contains("\nimport\thote\tNote.create\tfonction\ti32,i32,i32,i32,i32\ti64,i64\n")
                && m.contains("\nlecture\tGET /notes\tNote.all\tconnecte\n") && m.contains("\nrole\t" + APP + "\n")
                && !m.contains("RETURNING");
        ligne(ok, "W01", "module", "exemples\\base\\notes-ecriture.lg compile avec --role " + APP + " : quatre lignes"
                + " ecriture (la creation d'une note, author lie a me, plafond du corps 122262 octets ; sa suppression par"
                + " la cle ; la creation d'un partage, owner lie a me ; sa suppression), l'import hote.Note.create (i32,"
                + " i32, i32, i32, i32) -> (i64, i64), la lecture GET /notes, le role ; aucun RETURNING");
        String tables = tables(lire(racine.resolve("exemples").resolve("base").resolve("notes-lecture.lg")));
        String ecr = tables(lire(racine.resolve("exemples").resolve("base").resolve("notes-ecriture.lg")));
        String nom = tables(lire(racine.resolve("hote").resolve("base").resolve("ecriture-au-nom.lg")));
        Path rejeu = racine.resolve("compilateur").resolve("tests").resolve("sources");
        boolean c18 = lire(racine.resolve("hote").resolve("base").resolve("s18c.lg")).startsWith(
                lire(rejeu.resolve("admins.lg")));
        boolean e18 = lire(racine.resolve("hote").resolve("base").resolve("s18e.lg")).startsWith(
                lire(rejeu.resolve("sur.lg")));
        boolean memeSchema = java.util.Arrays.equals(Files.readAllBytes(notes.resolve("schema.sql")),
                Files.readAllBytes(auNom.resolve("schema.sql")));
        ligne(tables != null && tables.equals(ecr) && tables.equals(nom) && c18 && e18 && memeSchema, "W01b", "module",
                "les tables de notes-ecriture.lg et de ecriture-au-nom.lg sont celles de notes-lecture.lg, mot pour mot ;"
                + " le meme schema.sql pour les deux modules (une seule base) : " + memeSchema + " ; s18c.lg commence par"
                + " admins.lg tel quel : " + c18 + ", s18e.lg par sur.lg : " + e18);
    }

    /**
     * Le texte des tables d'un source : de « // Types qui valident » jusqu'à la dernière accolade fermante avant la
     * première route (le commentaire d'une route n'en fait pas partie).
     */
    private static String tables(String source) {
        int d = source.indexOf("// Types qui valident");
        int f = d < 0 ? -1 : source.indexOf("\nroute ", d);
        int g = f < 0 ? -1 : source.lastIndexOf("\n}\n", f);
        return g <= d ? null : source.substring(d, g + 2);
    }

    /** Les rôles d'essai et les données, posés par le superutilisateur, après l'installation des trois schémas. */
    private static void preparer(Connection adm) throws SQLException {
        String[] ordres = {
            // Le rôle de connexion ordinaire, membre du rôle applicatif, et un rôle que l'hôte doit refuser (W35).
            "CREATE ROLE " + WEB + " LOGIN",
            "GRANT " + APP + " TO " + WEB,
            "CREATE ROLE dv_ecr_bypass LOGIN BYPASSRLS",
            "GRANT " + APP + " TO dv_ecr_bypass",
            Jetable.ARMER,
            // des empreintes faites par l'hôte (Empreintes), jamais un mot de passe en clair.
            "INSERT INTO \"public\".\"User\"(\"id\", \"email\", \"password\") VALUES"
                + " ('" + A + "', 'a@exemple.test', '" + empreinte("valeur-d-essai-a") + "'),"
                + " ('" + B + "', 'b@exemple.test', '" + empreinte("valeur-d-essai-b") + "'),"
                + " ('" + C + "', 'c@exemple.test', '" + empreinte("valeur-d-essai-c") + "')",
            "INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\") VALUES"
                + " ('" + A1 + "', '" + A + "', 'note a1 privee', 'corps a1', false),"
                + " ('" + B1 + "', '" + B + "', 'note b1 privee', 'corps b1', false),"
                + " ('" + B2 + "', '" + B + "', 'note b2 publique', 'corps b2', true)",
        };
        for (String o : ordres) {
            executer(adm, o);
        }
    }

    private static void etatDeLaBase(Connection adm) throws SQLException {
        String rls = texte(adm, "SELECT pg_catalog.string_agg(c.relname::pg_catalog.text || ':' || c.relrowsecurity::"
                + "pg_catalog.text || ',' || c.relforcerowsecurity::pg_catalog.text || ',' || pg_catalog.pg_get_userbyid("
                + "c.relowner), ' ' ORDER BY c.relname) FROM pg_catalog.pg_class AS c WHERE c.oid IN"
                + " ('\"public\".\"Note\"'::pg_catalog.regclass, '\"public\".\"Share\"'::pg_catalog.regclass)");
        String attributs = texte(adm, "SELECT r.rolsuper::pg_catalog.text || ',' || r.rolbypassrls::pg_catalog.text || ','"
                + " || pg_catalog.pg_has_role(r.oid, c.relowner, 'MEMBER')::pg_catalog.text || ',' ||"
                + " pg_catalog.pg_has_role(r.oid, a.oid, 'USAGE')::pg_catalog.text FROM pg_catalog.pg_roles AS r,"
                + " pg_catalog.pg_roles AS a, pg_catalog.pg_class AS c WHERE r.rolname = '" + WEB + "' AND a.rolname = '"
                + APP + "' AND c.oid = '\"public\".\"Note\"'::pg_catalog.regclass");
        String politiques = texte(adm, "SELECT pg_catalog.string_agg(p.polname::pg_catalog.text || '/' || p.polcmd::"
                + "pg_catalog.text || '/' || (p.polwithcheck IS NOT NULL)::pg_catalog.text, ' ' ORDER BY p.polname) FROM"
                + " pg_catalog.pg_policy AS p WHERE p.polrelid = '\"public\".\"Note\"'::pg_catalog.regclass");
        ligne("Note:true,true,postgres Share:true,true,postgres".equals(rls) && "false,false,false,true".equals(attributs)
                && politiques != null && politiques.contains("insert$1/a/true") && politiques.contains("delete$1/d/false"),
                "W02", "role", "Note et Share : ENABLE, FORCE, proprietaire (" + rls + ") ; " + WEB + " (superutilisateur,"
                + " BYPASSRLS, membre du proprietaire, droits de " + APP + ") : " + attributs + " ; politiques de Note"
                + " (nom/commande/WITH CHECK) : " + politiques + " ; 3 utilisateurs, 3 notes (a1 privee, b1 privee, b2"
                + " publique), aucun partage");
    }

    // ------------------------------------------------------------------ W04 à W14 : A et B, le cloisonnement

    private static void proprietaires(Connection adm, Hote h) throws Exception {
        int pid = h.base().pid();
        long avant = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Note\"");
        Hote.Issue i = ecrire(h, "POST /notes", A, "{\"title\":\"note creee par A\",\"body\":\"corps de A\","
                + "\"public\":false}");
        UUID k = cle(i);
        String vu = k == null ? null : ligneDeNote(adm, k);
        long apres = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Note\"");
        String e = etat(adm, pid);
        ligne(k != null && k.version() == 4 && (A + "|note creee par A|corps de A|false").equals(vu) && apres == avant + 1
                && e.equals(REPOS), "W04", "proprietaire", "A cree une note (POST /notes : title, body, public ; aucun"
                + " auteur dans le corps) : " + i.dire() + " ; la cle, tiree par l'hote : uuid de version " + (k == null
                ? "?" : k.version()) + " ; la ligne vue par le superutilisateur : " + vu + " (auteur = A, lie par l'hote) ;"
                + " notes : " + avant + " puis " + apres + " ; connexion " + e);

        Hote.Issue lb = h.appelerSousUneIdentiteDEssai("GET /notes", B);
        Hote.Issue la = h.appelerSousUneIdentiteDEssai("GET /notes", A);
        Set<String> parB = ids(lb);
        Set<String> parA = ids(la);
        Set<String> directB = idsDirects(B, "Note");
        Set<String> directA = idsDirects(A, "Note");
        ligne(k != null && !parB.contains(k.toString()) && parA.contains(k.toString()) && parB.equals(directB)
                && parA.equals(directA), "W05", "proprietaire", "la note de A, privee : GET /notes sous B ne la rend pas ("
                + parB.size() + " ligne(s), " + (parB.equals(directB) ? "les memes" : "DIFFERENTES") + " que le SELECT a la"
                + " main sous B), sous A oui (" + parA.size() + " ligne(s), " + (parA.equals(directA) ? "les memes" :
                "DIFFERENTES") + " que sous A a la main)");

        String corpsK = "{\"id\":\"" + k + "\"}";
        Hote.Issue d = ecrire(h, "DELETE /notes", B, corpsK);
        String direct = direct(B, "DELETE FROM ONLY \"public\".\"Note\" WHERE \"id\" = ?", k);
        boolean reste = k != null && ligneDeNote(adm, k) != null;
        ligne(d.genre().equals("introuvable") && Base.INTROUVABLE.equals(d.detail()) && reste && "00000 0".equals(direct)
                && sansTrace(d) && etat(adm, pid).equals(REPOS), "W06", "proprietaire", "B supprime la note de A : "
                + d.dire() + " ; la note est toujours la : " + reste + " ; le meme DELETE a la main sous B : " + direct
                + " (SQLSTATE, lignes) : la regle de suppression filtre la ligne, sans erreur");

        Hote.Issue x = ecrire(h, "DELETE /notes", A, "{\"id\":\"" + UUID.randomUUID() + "\"}");
        ligne(x.genre().equals("introuvable") && x.detail().equals(d.detail()), "W07", "proprietaire", "A supprime une"
                + " cle qui n'existe pas : " + x.dire() + " ; le meme texte que pour la note de A supprimee par B :"
                + " absente et interdite ne se distinguent pas");

        Hote.Issue s = ecrire(h, "DELETE /notes", A, corpsK);
        long fin = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Note\"");
        ligne(k != null && k.equals(cle(s)) && ligneDeNote(adm, k) == null && fin == avant, "W08", "proprietaire", "A"
                + " supprime sa note : " + s.dire() + " (la cle de la ligne supprimee) ; elle n'est plus dans la base ;"
                + " notes : " + fin);

        // W09 : le module lui-même demande d'écrire au nom d'un autre (l'auteur vient du corps) : seule la base l'arrête.
        Hote ha = charger(auNom, TEMPS);
        ha.brancher(connexion(WEB, BASE));
        Hote.Issue n = ecrire(ha, "POST /notes", A, "{\"author\":\"" + B + "\",\"title\":\"au nom de B\",\"body\":\"\","
                + "\"public\":true}");
        String etatN = ha.base().dernierEtat();
        long auNomDeB = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Note\" WHERE \"title\" = 'au nom de B'");
        String directN = direct(A, CREATION.replace("(\"id\", \"title\", \"body\", \"public\", \"author\")",
                "(\"id\", \"author\", \"title\", \"body\", \"public\")"), UUID.randomUUID(), B, "au nom de B", "", true);
        Hote.Issue soi = ecrire(ha, "POST /notes", A, "{\"author\":\"" + A + "\",\"title\":\"au nom de A\",\"body\":\"\","
                + "\"public\":true}");
        UUID ks = cle(soi);
        String vuSoi = ks == null ? null : ligneDeNote(adm, ks);
        ligne(n.genre().equals("interdit") && Base.INTERDIT.equals(n.detail()) && "42501".equals(etatN) && auNomDeB == 0
                && "42501".equals(directN) && sansTrace(n) && (A + "|au nom de A||true").equals(vuSoi), "W09",
                "proprietaire", "un module dont la route prend l'auteur dans le corps (hote\\base\\ecriture-au-nom.lg) : A"
                + " cree une note au nom de B : " + n.dire() + " (SQLSTATE vu par le banc seulement : " + etatN + ", la"
                + " regle WITH CHECK) ; notes au nom de B : " + auNomDeB + " ; le meme INSERT a la main sous A : "
                + directN + " ; au nom de A, le meme module : " + soi.dire() + ", ligne " + vuSoi);
        if (ks != null) {
            executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"id\" = '" + ks + "'");
        }

        // W10 à W14 : les partages (Share : owner == me and note.author == me ; suppression : owner == me).
        long partages = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Share\"");
        Hote.Issue p = ecrire(h, "POST /shares", A, "{\"note\":\"" + B1 + "\",\"with\":\"" + A + "\"}");
        String directP = direct(A, "INSERT INTO \"public\".\"Share\" (\"id\", \"note\", \"with\", \"owner\") VALUES (?, ?,"
                + " ?, ?)", UUID.randomUUID(), B1, A, A);
        long partages2 = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Share\"");
        ligne(p.genre().equals("interdit") && Base.INTERDIT.equals(p.detail()) && "42501".equals(directP)
                && partages2 == partages, "W10", "proprietaire", "A partage avec lui-meme la note b1 de B (POST /shares) :"
                + " " + p.dire() + " ; le meme INSERT a la main sous A : " + directP + " ; partages : " + partages + " puis "
                + partages2);

        Hote.Issue q = ecrire(h, "POST /shares", A, "{\"note\":\"" + A1 + "\",\"with\":\"" + B + "\"}");
        UUID sh = cle(q);
        Set<String> lusParB = ids(h.appelerSousUneIdentiteDEssai("GET /notes", B));
        Set<String> directsB = idsDirects(B, "Note");
        String vuSh = sh == null ? null : texte(adm, "SELECT \"note\"::pg_catalog.text || '|' || \"owner\"::pg_catalog.text"
                + " || '|' || \"with\"::pg_catalog.text FROM \"public\".\"Share\" WHERE \"id\" = '" + sh + "'");
        ligne(sh != null && (A1 + "|" + A + "|" + B).equals(vuSh) && lusParB.contains(A1.toString())
                && lusParB.equals(directsB), "W11", "proprietaire", "A partage sa note a1 avec B : " + q.dire() + " ; le"
                + " partage (note|owner|with) : " + vuSh + " (owner lie a A par l'hote) ; GET /notes sous B rend"
                + " maintenant a1 (" + lusParB.size() + " ligne(s), " + (lusParB.equals(directsB) ? "les memes" :
                "DIFFERENTES") + " que le SELECT a la main sous B)");

        Hote.Issue r = ecrire(h, "DELETE /shares", B, "{\"id\":\"" + sh + "\"}");
        String directR = direct(B, "DELETE FROM ONLY \"public\".\"Share\" WHERE \"id\" = ?", sh);
        long resteSh = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Share\" WHERE \"id\" = '" + sh + "'");
        ligne(r.genre().equals("introuvable") && resteSh == 1 && "00000 0".equals(directR), "W12", "proprietaire", "B, a"
                + " qui la note est montree, supprime le partage (la regle : owner == me) : " + r.dire() + " ; partage"
                + " present : " + resteSh + " ; a la main sous B : " + directR);

        Hote.Issue t = ecrire(h, "DELETE /notes", A, "{\"id\":\"" + A1 + "\"}");
        String etatT = h.base().dernierEtat();
        String directT = direct(A, "DELETE FROM ONLY \"public\".\"Note\" WHERE \"id\" = ?", A1);
        // ON DELETE RESTRICT : PostgreSQL lève 23001 (restrict_violation), pas 23503 (foreign_key_violation) : la classe
        // 23, comme toute contrainte du schéma.
        boolean a1La = ligneDeNote(adm, A1) != null;
        ligne(t.genre().equals("interdit") && Base.INTERDIT.equals(t.detail()) && "23001".equals(etatT) && a1La
                && "23001".equals(directT), "W13", "proprietaire", "A supprime sa note a1, encore partagee : " + t.dire()
                + " (SQLSTATE vu par le banc seulement : " + etatT + ", restrict_violation, le ON DELETE RESTRICT du"
                + " partage) ; a1 est toujours la : " + a1La + " ; a la main sous A : "
                + directT);

        Hote.Issue u = ecrire(h, "DELETE /shares", A, "{\"id\":\"" + sh + "\"}");
        long finSh = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Share\"");
        ligne(sh != null && sh.equals(cle(u)) && finSh == partages, "W14", "proprietaire", "A supprime son partage : "
                + u.dire() + " ; partages : " + finSh);
    }

    // ------------------------------------------------------------------ W15 à W19b : les valeurs et le corps

    private static void valeurs(Connection adm, Hote h) throws Exception {
        int pid = h.base().pid();
        long avant = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Note\"");
        // Un titre fait pour casser un SQL assemblé, un corps avec une barre, un guillemet et un caractère de 4 octets.
        String titre = "'); DELETE FROM \"Note\"; --";
        String corps = "a\\b \"c\" \uD83D\uDE00";
        Hote.Issue i = ecrire(h, "POST /notes", A, "{\"title\":\"'); DELETE FROM \\\"Note\\\"; --\",\"body\":\"a\\\\b"
                + " \\\"c\\\" \uD83D\uDE00\",\"public\":false}");
        UUID k = cle(i);
        String vu = k == null ? null : ligneDeNote(adm, k);
        long apres = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Note\"");
        ligne(k != null && (A + "|" + titre + "|" + corps + "|false").equals(vu) && apres == avant + 1, "W15", "valeurs",
                "un titre " + titre + " et un corps avec \\, \" et un caractere de 4 octets : " + i.dire() + " ; la ligne"
                + " garde les valeurs telles quelles (liees, rien d'assemble) : " + (vu != null && vu.equals(A + "|" + titre
                + "|" + corps + "|false")) + " ; notes : " + avant + " puis " + apres + " (aucune supprimee)");
        if (k != null) {
            ecrire(h, "DELETE /notes", A, "{\"id\":\"" + k + "\"}");
        }

        Hote.Issue t = ecrire(h, "POST /notes", A, "{\"title\":\"" + "x".repeat(201) + "\",\"body\":\"\",\"public\":true}");
        long n16 = compteNotes(adm);
        ligne(t.genre().equals("refus") && t.motif() == 5 && n16 == avant, "W16", "valeurs", "un titre de 201 caracteres"
                + " (Title : 1 a 200) : " + t.dire() + " ; notes : " + avant + " avant, " + n16 + " apres");

        byte[] grand = new byte[122263];
        java.util.Arrays.fill(grand, (byte) ' ');
        Hote.Issue g = h.ecrireSousUneIdentiteDEssai("POST /notes", A, grand);
        long n17 = compteNotes(adm);
        ligne(g.genre().equals("avant") && g.detail().contains("plus que le plafond de la route (122262 octets)")
                && n17 == avant, "W17", "valeurs", "un corps de 122263 octets, un de plus que le plafond de la route : "
                + g.dire() + " ; notes : " + avant + " avant, " + n17 + " apres");

        // W18 : le corps JSON, lu par le module ; chaque refus est le 400 du serveur (Serveur.codeDe).
        Object[][] fautifs = {
            {"{\"title\":\"t\",\"body\":\"b\",\"public\":false", 7L, "un objet qui ne se ferme pas"},
            {"{\"title\":\"t\",\"body\":\"b\"}", 10L, "un champ manquant (public)"},
            {"{\"title\":\"t\",\"body\":\"b\",\"public\":false,\"author\":\"" + B + "\"}", 8L, "un champ en trop (author)"},
            {"{\"title\":\"t\",\"title\":\"u\",\"body\":\"b\",\"public\":false}", 9L, "un champ en double"},
            {"{\"title\":\"t\",\"body\":\"b\",\"public\":1}", 11L, "1 pour un Bool"},
            {"[]", 7L, "un tableau"},
            {"", 7L, "un corps vide"},
        };
        StringBuilder vus = new StringBuilder();
        boolean tous = true;
        for (Object[] f : fautifs) {
            Hote.Issue r = ecrire(h, "POST /notes", A, (String) f[0]);
            boolean bon = r.genre().equals("refus") && r.motif() == (Long) f[1];
            tous &= bon;
            vus.append(vus.length() == 0 ? "" : " ; ").append(f[2]).append(" : ").append(r.dire()).append(bon ? "" :
                    " (ATTENDU : refus " + f[1] + ")");
        }
        String e = etat(adm, pid);
        long n18 = compteNotes(adm);
        ligne(tous && n18 == avant && e.equals(REPOS), "W18", "valeurs", "le corps JSON, lu par le module : " + vus
                + " ; notes : " + avant + " avant, " + n18 + " apres ; connexion " + e);

        Hote.Issue w = ecrire(h, "DELETE /notes", A, "{\"id\":\"" + B1 + "\"}");
        Hote.Issue v = ecrire(h, "DELETE /shares", B, "{\"id\":\"" + A1 + "\"}");
        boolean restent = ligneDeNote(adm, B1) != null && ligneDeNote(adm, A1) != null;
        ligne(w.genre().equals("introuvable") && v.genre().equals("introuvable") && restent, "W19", "valeurs", "A"
                + " supprime la note b1 de B : " + w.dire() + " ; B supprime dans Share la cle d'une note (a1) : "
                + v.dire() + " ; les deux notes restent : " + restent);

        // W19b : la seconde barrière de l'hôte. Un module où `public` est remplacé par 2 avant l'appel de l'import.
        byte[] wasm = Files.readAllBytes(notes.resolve("module.wasm"));
        int c = indiceDeLImport(notes, "Note.create");
        int apres8 = apresLAppel(wasm, c);
        byte[] deux = null;
        if (apres8 >= 4 && wasm[apres8 - 4] == 0x20) {
            deux = wasm.clone();
            deux[apres8 - 4] = 0x41;
            deux[apres8 - 3] = 0x02;
        }
        Hote.Issue b = null;
        if (deux != null) {
            Hote hb = charger(modifie("W19b", notes, deux), TEMPS);
            hb.brancher(connexion(WEB, BASE));
            b = ecrire(hb, "POST /notes", A, "{\"title\":\"bool a deux\",\"body\":\"\",\"public\":true}");
        }
        long n19b = titres(adm, "bool a deux");
        ligne(b != null && b.genre().equals("hote") && b.detail().contains("(Bool) ne vaut ni 0 ni 1") && n19b == 0,
                "W19b", "valeurs", "le module du compilateur, l'argument public remplace par i32.const 2 avant l'appel de"
                + " hote.Note.create (2 octets, a la seule place) : " + (b == null ? "module non modifie" : b.dire())
                + " ; l'hote relit chaque valeur (seconde barriere) ; lignes ecrites : " + n19b);

        // W19c : la même barrière pour la zone d'un texte : la longueur du corps de la note remplacée par i32.const -1
        // (local.get $body.longueur, deux instructions avant l'appel ; 0xFFFFFFFF sans signe).
        byte[] zone = null;
        if (apres8 >= 8 && wasm[apres8 - 8] == 0x20 && wasm[apres8 - 6] == 0x20 && wasm[apres8 - 4] == 0x20) {
            zone = wasm.clone();
            zone[apres8 - 6] = 0x41;
            zone[apres8 - 5] = 0x7F;
        }
        Hote.Issue z = null;
        if (zone != null) {
            Hote hz = charger(modifie("W19c", notes, zone), TEMPS);
            hz.brancher(connexion(WEB, BASE));
            z = ecrire(hz, "POST /notes", A, "{\"title\":\"zone fausse\",\"body\":\"abc\",\"public\":true}");
        }
        long n19c = titres(adm, "zone fausse");
        ligne(z != null && z.genre().equals("hote") && z.detail().contains("zone hors de la memoire : le texte donne pour"
                + " la colonne body de Note") && n19c == 0, "W19c", "valeurs", "le module du compilateur, la longueur du"
                + " texte body remplacee par i32.const -1 avant l'appel de hote.Note.create (2 octets) : " + (z == null
                ? "module non modifie" : z.dire()) + " ; lignes ecrites : " + n19c);

        // W19d : un import d'écriture ne répond que pendant l'appel de SA route. Le module de DELETE /notes appelle
        // hote.Share.delete au lieu de hote.Note.delete (le même type ; l'indice de l'appel changé, un octet).
        int sd = apresLAppel(wasm, indiceDeLImport(notes, "Note.delete"));
        int partage = indiceDeLImport(notes, "Share.delete");
        byte[] autre = null;
        if (sd >= 2 && partage >= 0 && partage < 0x40) {
            autre = wasm.clone();
            autre[sd - 1] = (byte) partage;
        }
        UUID x = UUID.fromString("eeeeeeee-0000-0000-0000-00000000000d");
        executer(adm, "INSERT INTO \"public\".\"Share\"(\"id\", \"note\", \"owner\", \"with\") VALUES ('" + x + "', '" + A1
                + "', '" + A + "', '" + B + "')");
        Hote.Issue d = null;
        long reste;
        try {
            if (autre != null) {
                Hote hd = charger(modifie("W19d", notes, autre), TEMPS);
                hd.brancher(connexion(WEB, BASE));
                d = ecrire(hd, "DELETE /notes", A, "{\"id\":\"" + x + "\"}");
            }
            reste = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Share\" WHERE \"id\" = '" + x + "'");
        } finally {
            executer(adm, "DELETE FROM \"public\".\"Share\" WHERE \"id\" = '" + x + "'");
        }
        ligne(d != null && d.genre().equals("hote") && d.detail().contains("ecriture de Share hors de l'appel de la route"
                + " qui l'ecrit") && reste == 1, "W19d", "import", "le module de DELETE /notes appelle hote.Share.delete"
                + " (un octet change ; meme type) avec la cle d'un partage de A, sous A : " + (d == null
                ? "module non modifie" : d.dire()) + " ; le partage est toujours la : " + (reste == 1));

        // W40 : la route doit rendre la clé que l'hôte a écrite. Après l'appel de hote.Note.create, le module range la clé
        // (local.set, local.set) puis la rend (local.get haut, local.get bas) : les deux local.get échangés (deux
        // octets), la route rend (bas, haut), une autre clé ; l'hôte ne valide pas.
        int pc = apresLAppel(wasm, indiceDeLImport(notes, "Note.create"));
        byte[] echange = null;
        if (pc >= 0 && wasm[pc + 4] == 0x20 && wasm[pc + 6] == 0x20 && wasm[pc + 5] != wasm[pc + 7]) {
            echange = wasm.clone();
            echange[pc + 5] = wasm[pc + 7];
            echange[pc + 7] = wasm[pc + 5];
        }
        Hote.Issue rk = null;
        List<String> appels40 = List.of();
        if (echange != null) {
            Journal jk = new Journal(connexion(WEB, BASE));
            Hote hk = charger(modifie("W40", notes, echange), TEMPS);
            hk.brancher(jk.connexion());
            jk.appels.clear();
            rk = ecrire(hk, "POST /notes", A, corpsDeNote("rend une autre cle"));
            appels40 = List.copyOf(jk.appels);
        }
        long n40 = titres(adm, "rend une autre cle");
        ligne(rk != null && rk.genre().equals("hote") && rk.detail().contains("rend une autre cle que celle de la ligne"
                + " ecrite") && appels40.equals(List.of("rollback")) && n40 == 0, "W40", "rendu", "le module du"
                + " compilateur, les deux local.get de la cle echanges apres l'appel de hote.Note.create (2 octets) : "
                + (rk == null ? "module non modifie" : rk.dire()) + " ; appels a la connexion : " + appels40 + " ; lignes"
                + " ecrites : " + n40);
    }

    // ------------------------------------------------------------------ W20 à W29 : en entier ou pas du tout

    private static void transactions(Connection adm) throws Exception {
        byte[] wasm = Files.readAllBytes(notes.resolve("module.wasm"));
        int c = indiceDeLImport(notes, "Note.create");
        int p = apresLAppel(wasm, c);
        byte[] piege = p < 0 ? null : remplacerA(wasm, p, new byte[] {0, 0, 0, 0, 0, 0, 0, 0});
        byte[] boucle = p < 0 ? null : remplacerA(wasm, p, new byte[] {0x03, 0x40, 0x0C, 0x00, 0x0B, 0, 0, 0});
        if (piege == null) {
            ligne(false, "W20", "transaction", "l'appel de hote.Note.create suivi de ses 8 octets n'est pas a une seule"
                    + " place dans le module : les modules modifies ne sont pas faits");
            return;
        }

        // W20 : un piège juste après l'écriture.
        Journal j = new Journal(connexion(WEB, BASE));
        Hote h = charger(modifie("W20", notes, piege), TEMPS);
        h.brancher(j.connexion());
        int pid = h.base().pid();
        j.appels.clear();
        Hote.Issue i = ecrire(h, "POST /notes", A, corpsDeNote("ecrite puis piege"));
        long n = titres(adm, "ecrite puis piege");
        ligne(i.genre().equals("piege") && j.appels.equals(List.of("rollback")) && n == 0 && etat(adm, pid).equals(REPOS),
                "W20", "transaction", "le module ecrit (l'import joue l'INSERT), puis s'arrete sur un piege (unreachable,"
                + " a la place des 8 octets qui suivent l'appel) : " + i.dire() + " ; appels de l'hote a la connexion : "
                + j.appels + " (rollback seul attendu) ; lignes ecrites : " + n);
        liberer();

        // W21 : une boucle sans fin juste après l'écriture : le temps maximal.
        j = new Journal(connexion(WEB, BASE));
        h = charger(modifie("W21", notes, boucle), TEMPS);
        h.brancher(j.connexion());
        j.appels.clear();
        i = ecrire(h, "POST /notes", A, corpsDeNote("ecrite puis boucle"));
        n = titres(adm, "ecrite puis boucle");
        ligne(i.genre().equals("temps") && j.appels.equals(List.of("rollback")) && n == 0
                && Hote.raisonDuMalade() == null, "W21", "transaction", "le module ecrit puis boucle sans fin : "
                + i.dire() + " ; appels a la connexion : " + j.appels + " ; lignes ecrites : " + n + " ; hote "
                + (Hote.raisonDuMalade() == null ? "sain" : "malade"));
        liberer();

        // W22 : la même boucle, sous un plafond d'instructions bas : le plafond, pas le temps.
        j = new Journal(connexion(WEB, BASE));
        h = Hote.chargerPourLesEssais(modifie("W22", notes, boucle), new Hote.Options(TEMPS, null, null), 300_000);
        h.brancher(j.connexion());
        j.appels.clear();
        i = ecrire(h, "POST /notes", A, corpsDeNote("ecrite puis plafond"));
        n = titres(adm, "ecrite puis plafond");
        ligne(i.genre().equals("instructions") && j.appels.equals(List.of("rollback")) && n == 0, "W22", "transaction",
                "le module ecrit puis boucle, plafond de 300000 instructions : " + i.dire() + " ; appels a la connexion : "
                + j.appels + " ; lignes ecrites : " + n);
        liberer();

        // W23 : l'INSERT attend un verrou au-delà du temps maximal : statement_timeout.
        Hote ht = charger(notes, 1500);
        ht.brancher(connexion(WEB, BASE));
        Base bt = ht.base();
        Connection verrou = verrouiller();
        Hote.Issue it;
        String st;
        String et;
        try {
            it = ecrire(ht, "POST /notes", A, corpsDeNote("attend le verrou"));
            st = bt.dernierEtat();
            et = etat(adm, bt.pid());
        } finally {
            lever(verrou);
        }
        Hote.Issue apres = ecrire(ht, "POST /notes", A, corpsDeNote("apres le verrou"));
        n = titres(adm, "attend le verrou");
        ligne(it.genre().equals("temps") && "57014".equals(st) && n == 0 && et.startsWith("idle, sans transaction")
                && cle(apres) != null && titres(adm, "apres le verrou") == 1, "W23", "transaction", "temps maximal 1500"
                + " ms, Note verrouillee (ACCESS EXCLUSIVE) : " + it.dire() + " ; SQLSTATE vu par le banc seulement : " + st
                + " ; lignes ecrites : " + n + " ; connexion " + et + " ; verrou leve, l'appel suivant ecrit : "
                + apres.dire());
        executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"title\" = 'apres le verrou'");
        liberer();

        // W24, W25 : pendant que l'INSERT attend, son texte ; puis la base coupe la connexion.
        Hote hp = charger(notes, 5000);
        hp.brancher(connexion(WEB, BASE));
        Base bp = hp.base();
        verrou = verrouiller();
        AtomicReference<Hote.Issue> ip = new AtomicReference<>();
        Thread t = enFond(hp, "POST /notes", A, corpsDeNote("coupee pendant l'INSERT"), ip);
        String vu;
        boolean coupee;
        try {
            vu = attendreLeVerrou(adm, bp.pid());
            coupee = "true".equals(texte(adm, "SELECT pg_catalog.pg_terminate_backend(" + bp.pid() + ")::pg_catalog.text"));
        } finally {
            lever(verrou);
        }
        t.join(10_000);
        Hote.Issue rp = ip.get();
        ligne(numerote(CREATION).equals(vu), "W24", "requete", "pendant l'appel, pg_stat_activity.query de la connexion"
                + " de l'hote : " + montre(vu) + " ; exactement le texte de la ligne ecriture du manifeste, ses ? numerotes"
                + " $1 a $5 par le pilote (requete preparee, valeurs liees, rien d'assemble)");
        Hote.Issue ensuite = ecrire(hp, "POST /notes", A, corpsDeNote("apres la coupure"));
        n = titres(adm, "coupee pendant l'INSERT") + titres(adm, "apres la coupure");
        ligne(coupee && rp != null && rp.genre().equals("base") && Base.PANNE.equals(rp.detail()) && sansTrace(rp)
                && bp.perdue() && n == 0 && ensuite.genre().equals("avant"), "W25", "panne", "la base coupe la connexion"
                + " pendant l'INSERT : " + (rp == null ? "aucune issue" : rp.dire()) + " ; l'appel suivant, sur la"
                + " connexion donnee : " + ensuite.dire() + " (l'hote ne se reconnecte pas a une connexion donnee, et ne"
                + " rejoue rien) ; lignes ecrites par les deux appels : " + n);
        liberer();

        // W26 : la base valide, mais la réponse au COMMIT se perd (une connexion d'essai lève 08006 après le vrai commit).
        Connection vraie = connexion(WEB, BASE);
        AtomicInteger commits = new AtomicInteger();
        Connection perdante = relayer(Connection.class, vraie, (m, a) -> {
            if (appel(m, a, "commit", null)) {
                commits.incrementAndGet();
                vraie.commit();
                throw new SQLException("reponse au COMMIT perdue (simulee par le banc)", "08006");
            }
            return TRANSMETTRE;
        });
        Hote hc = charger(notes, TEMPS);
        hc.brancher(perdante);
        Hote.Issue ic = ecrire(hc, "POST /notes", A, corpsDeNote("commit sans reponse"));
        Hote.Issue ic2 = ecrire(hc, "POST /notes", A, corpsDeNote("commit sans reponse"));
        long ecrites = titres(adm, "commit sans reponse");
        ligne(ic.genre().equals("base") && Base.INCONNUE.equals(ic.detail()) && commits.get() == 1 && ecrites == 1
                && hc.base().perdue() && ic2.genre().equals("avant"), "W26", "panne", "la base valide, la reponse au"
                + " COMMIT se perd : " + ic.dire() + " ; commits demandes par l'hote : " + commits.get() + " ; lignes"
                + " dans la base : " + ecrites + " (une, ecrite une fois) ; le meme appel encore : " + ic2.dire()
                + " ; rien n'est rejoue");
        executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"title\" = 'commit sans reponse'");
        liberer();

        // W27 : la connexion meurt au moment du COMMIT, avant que la base le reçoive : rien n'est validé.
        Connection vraie2 = connexion(WEB, BASE);
        Connection morte = relayer(Connection.class, vraie2, (m, a) -> {
            if (appel(m, a, "commit", null)) {
                vraie2.abort(Runnable::run);
                throw new SQLException("connexion coupee au COMMIT (simulee par le banc)", "08006");
            }
            return TRANSMETTRE;
        });
        Hote hm = charger(notes, TEMPS);
        hm.brancher(morte);
        int pidm = hm.base().pid();
        Hote.Issue im = ecrire(hm, "POST /notes", A, corpsDeNote("commit jamais recu"));
        boolean partie = attendreLaFin(adm, pidm);
        n = titres(adm, "commit jamais recu");
        ligne(im.genre().equals("base") && Base.INCONNUE.equals(im.detail()) && partie && n == 0, "W27", "panne", "la"
                + " connexion meurt au COMMIT, avant que la base le recoive : " + im.dire() + " ; la connexion partie : "
                + partie + " ; lignes dans la base : " + n + " (la base annule une transaction sans COMMIT) : l'hote dit"
                + " l'issue inconnue dans les deux cas (W26, W27)");
        liberer();

        // W44 : la base valide, puis le pilote lève une erreur qui n'est pas un refus du serveur (XX000, ni 08 ni 57P) : l'issue
        // est dite inconnue, jamais « rien n'est écrit », et rien n'est rejoué.
        Connection vraie3 = connexion(WEB, BASE);
        AtomicInteger commits3 = new AtomicInteger();
        Connection etrange = relayer(Connection.class, vraie3, (m, a) -> {
            if (appel(m, a, "commit", null)) {
                commits3.incrementAndGet();
                vraie3.commit();
                throw new SQLException("erreur du pilote apres le COMMIT (simulee par le banc)", "XX000");
            }
            return TRANSMETTRE;
        });
        Hote he = charger(notes, TEMPS);
        he.brancher(etrange);
        Hote.Issue ie = ecrire(he, "POST /notes", A, corpsDeNote("commit puis erreur du pilote"));
        Hote.Issue ie2 = ecrire(he, "POST /notes", A, corpsDeNote("commit puis erreur du pilote"));
        long ecritesE = titres(adm, "commit puis erreur du pilote");
        ligne(ie.genre().equals("base") && Base.INCONNUE_ERREUR.equals(ie.detail()) && commits3.get() == 1
                && ecritesE == 1 && he.base().perdue() && ie2.genre().equals("avant") && sansTrace(ie), "W44", "panne",
                "la base valide, puis le pilote leve XX000 (ni 08 ni 57P, ni un refus que seul le serveur leve) : "
                + ie.dire() + " ; commits demandes : " + commits3.get() + " ; lignes dans la base : " + ecritesE
                + " (une : l'ancien message aurait dit \"rien n'est ecrit\") ; le meme appel encore : " + ie2.dire()
                + " ; rien n'est rejoue");
        executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"title\" = 'commit puis erreur du pilote'");
        liberer();

        // W44b : un refus que seul le serveur lève (40001, sans valider) : « rien n'est écrit » reste dit, et la connexion reste
        // employée.
        Connection vraie4 = connexion(WEB, BASE);
        Connection serialisee = relayer(Connection.class, vraie4, (m, a) -> {
            if (appel(m, a, "commit", null)) {
                vraie4.rollback();
                throw new SQLException("could not serialize access (simulee par le banc)", "40001");
            }
            return TRANSMETTRE;
        });
        Hote hs = charger(notes, TEMPS);
        hs.brancher(serialisee);
        Hote.Issue is = ecrire(hs, "POST /notes", A, corpsDeNote("commit refuse par le serveur"));
        long ecritesS = titres(adm, "commit refuse par le serveur");
        ligne(is.genre().equals("base") && is.detail() != null && is.detail().contains("rien n'est ecrit")
                && !hs.base().perdue() && ecritesS == 0 && sansTrace(is), "W44b", "panne", "le COMMIT refuse par une"
                + " erreur que seul le serveur leve (40001, rien de valide) : " + is.dire() + " ; lignes dans la base : "
                + ecritesS + " ; connexion encore employee : " + !hs.base().perdue());
        liberer();

        // W45 : l'écriture faite et la clé rendue, l'hôte ne vient plus (une connexion d'essai retient son COMMIT) : la base
        // ferme elle-même la session à la borne posée après l'INSERT (le temps qui reste, la grâce et la marge,
        // idle_in_transaction_session_timeout LOCAL) ; rien n'est validé, les verrous de la ligne sont levés.
        Connection vraie5 = connexion(WEB, BASE);
        AtomicInteger pid5 = new AtomicInteger();
        AtomicLong finDeLaSession = new AtomicLong(-1);
        Connection retenue = relayer(Connection.class, vraie5, (m, a) -> {
            if (appel(m, a, "commit", null)) {
                long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                while (System.nanoTime() < limite) {
                    if (nombre(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_stat_activity WHERE pid = "
                            + pid5.get()) == 0) {
                        finDeLaSession.set(System.nanoTime());
                        break;
                    }
                    Thread.sleep(20);
                }
                vraie5.commit();
                return null;
            }
            return TRANSMETTRE;
        });
        Hote hr = charger(notes, 1500);
        hr.brancher(retenue);
        pid5.set(hr.base().pid());
        long debut5 = System.nanoTime();
        Hote.Issue ir = ecrire(hr, "POST /notes", A, corpsDeNote("commit retenu"));
        long fin5 = finDeLaSession.get();
        long fermee = fin5 < 0 ? -1 : TimeUnit.NANOSECONDS.toMillis(fin5 - debut5);
        long ecritesR = titres(adm, "commit retenu");
        ligne(ir.genre().equals("base") && (Base.INCONNUE.equals(ir.detail()) || Base.INCONNUE_ERREUR.equals(ir.detail()))
                && fermee >= 3000 && fermee <= 6000 && ecritesR == 0 && hr.base().perdue() && sansTrace(ir), "W45",
                "transaction", "temps maximal 1500 ms ; l'INSERT joue, la cle rendue, puis le COMMIT retenu par la connexion"
                + " d'essai : la base a ferme la session elle-meme " + fermee + " ms apres le debut de l'appel (attendu : le"
                + " temps qui restait apres l'INSERT, plus la grace " + Hote.GRACE + " ms, plus la marge "
                + Base.MARGE_DE_LA_TRANSACTION + " ms) ; l'issue : " + ir.dire() + " ; lignes dans la base : " + ecritesR
                + " ; rien n'est rejoue");
        liberer();

        // W45b : après une écriture validée, la borne ne survit pas à la transaction (LOCAL).
        Connection vraie6 = connexion(WEB, BASE);
        Hote hn = charger(notes, TEMPS);
        hn.brancher(vraie6);
        Hote.Issue in = ecrire(hn, "POST /notes", A, corpsDeNote("borne locale"));
        String borne = texte(vraie6, "SELECT pg_catalog.current_setting('idle_in_transaction_session_timeout')");
        vraie6.rollback();
        long ecritesN = titres(adm, "borne locale");
        ligne(cle(in) != null && ecritesN == 1 && "0".equals(borne), "W45b", "transaction", "une ecriture validee : "
                + in.dire() + " ; lignes : " + ecritesN + " ; apres l'appel, idle_in_transaction_session_timeout de la"
                + " session : " + montre(borne) + " (la borne etait LOCAL a la transaction)");
        executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"title\" = 'borne locale'");
        liberer();

        // La base ferme elle-même la session, à la borne posée AVANT la requête d'écriture ; rien n'est validé. Le fil de garde
        // couperait avant elle : sa coupure est ignorée ici, pour jouer la défense qui reste si l'hôte entier ne répond plus.
        Connection vraie7 = connexion(WEB, BASE);
        AtomicInteger pid7 = new AtomicInteger();
        AtomicLong debut7 = new AtomicLong();
        AtomicLong finDeLaSession7 = new AtomicLong(-1);
        Connection lente = relayer(Connection.class, vraie7, (m, a) -> {
            if (m.getName().equals("prepareStatement") && a != null && a.length == 1 && a[0] instanceof String
                    && ((String) a[0]).startsWith("INSERT")) {
                PreparedStatement vrai = vraie7.prepareStatement((String) a[0]);
                return relayer(PreparedStatement.class, vrai, (m2, a2) -> {
                    if (appel(m2, a2, "executeUpdate", null)) {
                        int n7 = vrai.executeUpdate();
                        attendreSansInterruption(debut7.get() + TimeUnit.MILLISECONDS.toNanos(1600));
                        return n7;
                    }
                    return TRANSMETTRE;
                });
            }
            if (parLaGarde(m)) {
                return null;
            }
            if (appel(m, a, "rollback", null)) {
                long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                while (System.nanoTime() < limite) {
                    if (nombre(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_stat_activity WHERE pid = "
                            + pid7.get()) == 0) {
                        finDeLaSession7.set(System.nanoTime());
                        break;
                    }
                    attendreSansInterruption(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(20));
                }
            }
            return TRANSMETTRE;
        });
        Hote hl7 = charger(notes, 1500);
        hl7.brancher(lente);
        pid7.set(hl7.base().pid());
        debut7.set(System.nanoTime());
        Hote.Issue il7 = ecrire(hl7, "POST /notes", A, corpsDeNote("insert lent"));
        long fin7 = finDeLaSession7.get();
        long fermee7 = fin7 < 0 ? -1 : TimeUnit.NANOSECONDS.toMillis(fin7 - debut7.get());
        long ecrites7 = titres(adm, "insert lent");
        ligne(fermee7 >= 3000 && fermee7 <= 6000 && ecrites7 == 0 && hl7.base().perdue() && sansTrace(il7), "W47",
                "transaction", "temps maximal 1500 ms ; la reponse de l'INSERT retenue jusqu'a 1600 ms (apres le temps"
                + " maximal : aucune instruction ne part plus), puis le ROLLBACK retenu : la base a ferme la session"
                + " elle-meme " + fermee7 + " ms apres le debut de l'appel (attendu : la borne posee avant l'INSERT, le"
                + " temps qui restait, plus la grace " + Hote.GRACE + " ms et la marge " + Base.MARGE_DE_LA_TRANSACTION
                + " ms ; sans elle, la session resterait ouverte) ; l'issue : " + il7.dire() + " ; lignes dans la base : "
                + ecrites7);
        liberer();

        commitQuiAnnule(adm);
        refusDeBasePuisValider(adm);

        Hote ho = charger(notes, 5000);
        OUVRANTS.add(ho);
        ho.ouvrirLaBase(Jetable.configuration(port, BASE, WEB));
        Base bo = ho.base();
        verrou = verrouiller();
        AtomicReference<Hote.Issue> io = new AtomicReference<>();
        t = enFond(ho, "POST /notes", A, corpsDeNote("coupee, connexion de l'hote"), io);
        try {
            attendreLeVerrou(adm, bo.pid());
            texte(adm, "SELECT pg_catalog.pg_terminate_backend(" + bo.pid() + ")::pg_catalog.text");
        } finally {
            lever(verrou);
        }
        t.join(10_000);
        Hote.Issue ro = io.get();
        Hote.Issue ro2 = ecrire(ho, "POST /notes", A, corpsDeNote("ecrite apres la reconnexion"));
        long premiere = titres(adm, "coupee, connexion de l'hote");
        long seconde = titres(adm, "ecrite apres la reconnexion");
        ligne(ro != null && ro.genre().equals("base") && Base.PANNE.equals(ro.detail()) && cle(ro2) != null
                && premiere == 0 && seconde == 1, "W28", "panne", "l'hote ouvre lui-meme sa connexion"
                + " ; elle est coupee pendant l'INSERT : " + (ro == null ? "aucune issue" : ro.dire()) + " ;"
                + " l'appel suivant rouvre une connexion et ecrit : " + ro2.dire() + " ; lignes de l'appel coupe : "
                + premiere + ", de l'appel suivant : " + seconde + " (aucun rejeu)");
        executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"title\" = 'ecrite apres la reconnexion'");
        liberer();

        // W29 : la base coupe la connexion APRÈS l'INSERT, pendant que le module boucle, avant toute validation.
        Hote hz = charger(modifie("W29", notes, boucle), 4000);
        hz.brancher(connexion(WEB, BASE));
        Base bz = hz.base();
        AtomicReference<Hote.Issue> iz = new AtomicReference<>();
        t = enFond(hz, "POST /notes", A, corpsDeNote("ecrite puis coupee"), iz);
        boolean ecrite = attendreUneEcriture(adm, bz.pid());
        texte(adm, "SELECT pg_catalog.pg_terminate_backend(" + bz.pid() + ")::pg_catalog.text");
        t.join(10_000);
        Hote.Issue rz = iz.get();
        // La coupure tombe pendant la boucle du module : l'issue est le temps maximal, puis le ROLLBACK échoue sur la
        // connexion coupée. Rien n'est validé : la base annule la transaction de la connexion qu'elle ferme.
        n = titres(adm, "ecrite puis coupee");
        ligne(ecrite && rz != null && rz.genre().equals("temps") && n == 0 && bz.perdue(), "W29", "panne", "l'INSERT"
                + " joue (la transaction a un numero, backend_xid, et la connexion reste idle in transaction pendant que le"
                + " module boucle : " + ecrite + "), puis la base coupe la connexion : " + (rz == null ? "aucune issue"
                : rz.dire()) + " ; lignes dans la base : " + n + " ; connexion"
                + " perdue pour l'hote : " + bz.perdue());
        liberer();
    }

    // ------------------------------------------------------------------ W48 : un COMMIT qui annule

    /**
     * W48 à W48d : PostgreSQL répond à un COMMIT sur une transaction en échec par ROLLBACK, sans erreur, et le pilote
     * 42.7.15 le tait : commit() revient, rien n'est écrit. valider ne doit jamais dire FAITE alors. Joué au niveau de
     * Base : l'hôte n'appelle valider que si la route a rendu sa clé, et ces chemins ne s'atteignent pas par lui
     * aujourd'hui. W48 : l'écriture elle-même est refusée (clé en double), puis valider est appelée ; W48b :
     * l'écriture réussit, puis une instruction que Base ne voit pas échoue sur la même connexion ; W48c : la
     * transaction est fermée sous Base (ROLLBACK) : le pilote n'envoie même pas de COMMIT ; W48d : elle est fermée,
     * puis une autre est ouverte qui écrit autre chose : ce n'est pas l'écriture de l'appel que le COMMIT validerait.
     * W48 dit aussi que la connexion reste employée (le drapeau suffit) ; les trois autres, un écart, l'abandonnent.
     */
    private static void commitQuiAnnule(Connection adm) throws Exception {
        String[][] cas = {
            {"W48", "l'INSERT refuse (cle en double, 23505), puis valider appelee"},
            {"W48b", "l'INSERT joue, puis une instruction que Base ne voit pas echoue sur la connexion (22012)"},
            {"W48c", "l'INSERT joue, puis la transaction fermee sous Base (ROLLBACK)"},
            {"W48d", "l'INSERT joue, la transaction fermee, puis une autre ouverte, qui ecrit autre chose"},
        };
        for (String[] c : cas) {
            Connection vraie = connexion(WEB, BASE);
            Hote h = charger(notes, TEMPS);
            h.brancher(vraie);
            Base b = h.base();
            String titre = "commit qui annule, " + c[0];
            UUID cle = c[0].equals("W48") ? B1 : UUID.randomUUID();
            String ecriture = "jouee";
            b.commencerUneEcriture(A.toString(), System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TEMPS));
            try {
                b.ecrire(creationDeNote(), new Object[] {cle, titre, "corps", false, A});
            } catch (Base.Refus r) {
                ecriture = "refusee (" + r.genre + ")";
            }
            if (c[0].equals("W48b")) {
                try (Statement s = vraie.createStatement()) {
                    s.execute("SELECT 1/0");
                } catch (SQLException e) {
                    ecriture += ", puis " + e.getSQLState();
                }
            } else if (!c[0].equals("W48")) {
                vraie.rollback();
                if (c[0].equals("W48d")) {
                    executer(vraie, "SELECT pg_catalog.set_config('app.user_id', '" + A + "', true)");
                    executer(vraie, "INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\")"
                            + " VALUES ('" + UUID.randomUUID() + "', '" + A + "', 'une autre note, " + c[0] + "', '', false)");
                }
            }
            String dit;
            try {
                b.valider();
                dit = "revient normalement";
            } catch (Base.Refus r) {
                dit = "refuse (" + r.getMessage() + ")";
            }
            long n = titres(adm, titre) + titres(adm, "une autre note, " + c[0]);
            // Un refus ordinaire (la clé en double) garde la connexion ; un écart de la transaction l'abandonne.
            boolean gardee = !b.perdue();
            ligne(dit.startsWith("refuse") && b.validation() == Base.VALIDATION_PAS_PARTIE && n == 0
                    && gardee == c[0].equals("W48"), c[0], "validation",
                    c[1] + " : l'ecriture " + ecriture + " ; valider " + dit + " ; validation : " + b.validation()
                    + " (attendu " + Base.VALIDATION_PAS_PARTIE + ", PAS_PARTIE ; " + Base.VALIDATION_FAITE
                    + " dirait faite) ; lignes dans la base : " + n + " ; connexion gardee : " + gardee);
            executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"title\" = 'une autre note, " + c[0] + "'");
            liberer();
        }
    }

    /**
     * W48e, W48f : le refus que Base prononce ELLE-MÊME, sans erreur de la base. W48e : une suppression qui emporte
     * deux notes ; W48f : une création qui en écrit deux. L'hôte n'y mène pas aujourd'hui (il ferme la transaction sur
     * tout refus).
     */
    private static void refusDeBasePuisValider(Connection adm) throws Exception {
        String deux = "deux notes du meme titre, W48e";
        executer(adm, "INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\") VALUES"
                + " (pg_catalog.gen_random_uuid(), '" + A + "', '" + deux + "', '', false),"
                + " (pg_catalog.gen_random_uuid(), '" + A + "', '" + deux + "', '', false)");
        Hote.EcritureDeRoute creation = creationDeNote();
        Hote.EcritureDeRoute suppression = new Hote.EcritureDeRoute("DELETE /notes", "Note.delete", "Note", false,
                creation.colonnes().subList(1, 2), List.of(), 1070,
                "DELETE FROM ONLY \"public\".\"Note\" WHERE \"title\" = ?");
        validerApresLeRefusDeBase(adm, "W48e", "une suppression qui touche deux lignes", suppression,
                new Object[] {deux}, deux, 2);
        executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"title\" = '" + deux + "'");

        String neuf = "une creation double, W48f";
        Hote.EcritureDeRoute doublee = new Hote.EcritureDeRoute(creation.route(), creation.nom(), creation.table(), true,
                creation.colonnes(), creation.moi(), creation.octets(), "INSERT INTO \"public\".\"Note\" (\"id\", \"title\","
                + " \"body\", \"public\", \"author\") SELECT CASE \"k\" WHEN 1 THEN \"n\".\"id\" ELSE"
                + " pg_catalog.gen_random_uuid() END, \"n\".\"title\", \"n\".\"body\", \"n\".\"public\", \"n\".\"author\""
                + " FROM (VALUES (?, ?, ?, ?, ?)) AS \"n\"(\"id\", \"title\", \"body\", \"public\", \"author\"),"
                + " pg_catalog.generate_series(1, 2) AS \"g\"(\"k\")");
        validerApresLeRefusDeBase(adm, "W48f", "une creation qui ecrit deux lignes", doublee,
                new Object[] {UUID.randomUUID(), neuf, "corps", false, A}, neuf, 0);
        executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"title\" = '" + neuf + "'");
    }

    private static void validerApresLeRefusDeBase(Connection adm, String id, String quoi, Hote.EcritureDeRoute e,
            Object[] valeurs, String titre, long attendues) throws Exception {
        Hote h = charger(notes, TEMPS);
        h.brancher(connexion(WEB, BASE));
        Base b = h.base();
        String ecriture = "jouee";
        b.commencerUneEcriture(A.toString(), System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TEMPS));
        try {
            b.ecrire(e, valeurs);
        } catch (Base.Refus r) {
            ecriture = "refusee (" + r.genre + ", " + r.getMessage() + ")";
        }
        String dit;
        try {
            b.valider();
            dit = "revient normalement";
        } catch (Base.Refus r) {
            dit = "refuse (" + r.getMessage() + ")";
        }
        long n = titres(adm, titre);
        ligne(ecriture.contains("un autre nombre de lignes") && dit.startsWith("refuse")
                && b.validation() == Base.VALIDATION_PAS_PARTIE && n == attendues && !b.perdue(), id, "validation", quoi
                + " : l'ecriture " + ecriture + " ; valider, appelee quand meme, " + dit + " ; validation : "
                + b.validation() + " (attendu " + Base.VALIDATION_PAS_PARTIE + ", PAS_PARTIE) ; lignes dans la base : " + n
                + " (attendues : " + attendues + ") ; connexion gardee : " + !b.perdue());
        liberer();
    }

    /** La ligne `ecriture` de POST /notes, celle du manifeste de notes-ecriture (W01). */
    private static Hote.EcritureDeRoute creationDeNote() {
        return new Hote.EcritureDeRoute("POST /notes", "Note.create", "Note", true, List.of(
                new Hote.Colonne("id", new Hote.TypeDeColonne('U', false, 0, 0, "Id")),
                new Hote.Colonne("title", new Hote.TypeDeColonne('T', true, 1, 200, "Text<1..200>")),
                new Hote.Colonne("body", new Hote.TypeDeColonne('T', true, 0, 20_000, "Text<0..20000>")),
                new Hote.Colonne("public", new Hote.TypeDeColonne('B', false, 0, 0, "Bool")),
                new Hote.Colonne("author", new Hote.TypeDeColonne('U', false, 0, 0, "Ref<User>"))), List.of("author"),
                122_262, CREATION);
    }

    // ------------------------------------------------------------------ W30 : une ligne au plus par appel

    private static void lignesTouchees(Connection adm) throws Exception {
        Hote h = charger(notes, TEMPS);
        h.brancher(connexion(WEB, BASE));
        String cle = texte(adm, "SELECT conname::pg_catalog.text FROM pg_catalog.pg_constraint WHERE conrelid ="
                + " '\"public\".\"Share\"'::pg_catalog.regclass AND contype = 'p'");
        UUID x = UUID.fromString("eeeeeeee-0000-0000-0000-000000000009");
        Hote.Issue i;
        long restent;
        executer(adm, "ALTER TABLE \"public\".\"Share\" DROP CONSTRAINT \"" + cle + "\"");
        try {
            executer(adm, "INSERT INTO \"public\".\"Share\"(\"id\", \"note\", \"owner\", \"with\") VALUES ('" + x + "', '"
                    + A1 + "', '" + A + "', '" + B + "'), ('" + x + "', '" + A1 + "', '" + A + "', '" + C + "')");
            i = ecrire(h, "DELETE /shares", A, "{\"id\":\"" + x + "\"}");
            restent = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Share\" WHERE \"id\" = '" + x + "'");
        } finally {
            executer(adm, "DELETE FROM \"public\".\"Share\" WHERE \"id\" = '" + x + "'");
            executer(adm, "ALTER TABLE \"public\".\"Share\" ADD CONSTRAINT \"" + cle + "\" PRIMARY KEY (\"id\")");
        }
        ligne(i.genre().equals("base") && i.detail().contains("un autre nombre de lignes") && restent == 2, "W30",
                "lignes", "la cle de Share n'est plus unique (sa contrainte " + cle + " retiree le temps de l'essai), deux"
                + " partages de A sous la meme cle : DELETE /shares sous A : " + i.dire() + " ; partages restants : "
                + restent + " (la base en avait supprime deux : l'hote annule)");
    }

    // ------------------------------------------------------------------ W31, W32 : ce que la base ajouterait

    private static void derives(Connection adm) throws Exception {
        long avant = compteNotes(adm);
        // L'hôte démarre AVANT que le déclencheur soit posé : c'est le contrôle de chaque appel qui doit le voir.
        Hote h = charger(notes, TEMPS);
        h.brancher(connexion(WEB, BASE));
        executer(adm, "CREATE FUNCTION \"public\".\"dv_ecr_declencheur\"() RETURNS trigger LANGUAGE plpgsql SECURITY"
                + " DEFINER SET search_path = pg_catalog AS $f$ BEGIN UPDATE \"public\".\"Note\" SET \"title\" = 'touchee"
                + " par le declencheur' WHERE \"id\" = '" + B1 + "'; RETURN NULL; END $f$");
        Hote.Issue i;
        String neuf;
        try {
            executer(adm, "CREATE TRIGGER \"dv_ecr_declencheur\" AFTER INSERT ON \"public\".\"Note\" FOR EACH ROW EXECUTE"
                    + " FUNCTION \"public\".\"dv_ecr_declencheur\"()");
            i = ecrire(h, "POST /notes", A, corpsDeNote("sous un declencheur"));
            neuf = refusDuDemarrage(charger(notes, TEMPS), connexion(WEB, BASE));
        } finally {
            executer(adm, "DROP TRIGGER IF EXISTS \"dv_ecr_declencheur\" ON \"public\".\"Note\"");
            executer(adm, "DROP FUNCTION IF EXISTS \"public\".\"dv_ecr_declencheur\"()");
        }
        String b1 = ligneDeNote(adm, B1);
        long notesApres = compteNotes(adm);
        ligne(i.genre().equals("base") && i.detail().contains("un declencheur ou une regle de reecriture")
                && notesApres == avant && (B + "|note b1 privee|corps b1|false").equals(b1), "W31", "derive", "un"
                + " declencheur AFTER INSERT (SECURITY DEFINER : il modifierait la note b1 de B) pose sur Note apres le"
                + " demarrage : POST /notes sous A : " + i.dire() + " ; notes : " + avant + " avant, " + notesApres
                + " apres ; b1 (attendue intacte : " + B + "|note b1 privee|corps b1|false) : " + b1);
        ligne(neuf.contains("un declencheur ou une regle de reecriture"), "W31b", "derive", "le meme declencheur, un hote"
                + " neuf : " + neuf);
        liberer();

        long partages = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Share\"");
        h = charger(notes, TEMPS);
        h.brancher(connexion(WEB, BASE));
        Hote.Issue r;
        try {
            executer(adm, "CREATE RULE \"dv_ecr_regle\" AS ON INSERT TO \"public\".\"Share\" DO ALSO UPDATE"
                    + " \"public\".\"Note\" SET \"title\" = 'touchee par la regle' WHERE \"id\" = '" + B1 + "'");
            r = ecrire(h, "POST /shares", A, "{\"note\":\"" + A1 + "\",\"with\":\"" + B + "\"}");
        } finally {
            executer(adm, "DROP RULE IF EXISTS \"dv_ecr_regle\" ON \"public\".\"Share\"");
        }
        String b1r = ligneDeNote(adm, B1);
        long partagesApres = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Share\"");
        ligne(r.genre().equals("base") && r.detail().contains("un declencheur ou une regle de reecriture")
                && partagesApres == partages && (B + "|note b1 privee|corps b1|false").equals(b1r), "W32", "derive", "une"
                + " regle de reecriture (DO ALSO UPDATE de la note b1) posee sur Share apres le demarrage : POST /shares"
                + " sous A : " + r.dire() + " ; partages : " + partages + " avant, " + partagesApres + " apres ; b1"
                + " (attendue intacte) : " + b1r);
    }

    // ------------------------------------------------------------------ W41, W42 : cascades et héritage

    /**
     * W41, W41b : la clé étrangère de Share.note vers Note passe de ON DELETE RESTRICT à ON DELETE CASCADE après le
     * démarrage de l'hôte ; A supprime sa note a1, partagée avec B. Avec la CASCADE, la base supprimerait la note ET
     * le partage, et ne compterait qu'une ligne (la note) : le contrôle de nombre de lignes ne le voit pas. Le
     * contrôle de chaque appel compte les clés étrangères qui agissent : refusé avant le DELETE, la note et le partage
     * restent ; un hôte neuf refuse de démarrer. W42, W42b : une table qui hérite de Note (INHERITS), une ligne à A
     * dedans ; A la supprime par DELETE /notes : refusé de même, la ligne reste ; un hôte neuf refuse de démarrer.
     * Sans le contrôle de l'héritage, `DELETE FROM ONLY` ne toucherait pas la table héritière (introuvable), mais une
     * lecture de Note lirait ses lignes : le contrôle refuse la base entière. Tout est défait à la fin.
     */
    private static void cascades(Connection adm) throws Exception {
        String fk = texte(adm, "SELECT conname::pg_catalog.text FROM pg_catalog.pg_constraint WHERE conrelid ="
                + " '\"public\".\"Share\"'::pg_catalog.regclass AND confrelid = '\"public\".\"Note\"'::pg_catalog.regclass"
                + " AND contype = 'f'");
        String regle = texte(adm, "SELECT confdeltype::pg_catalog.text || confupdtype::pg_catalog.text FROM"
                + " pg_catalog.pg_constraint WHERE conname = '" + fk + "' AND conrelid = '\"public\".\"Share\"'::"
                + "pg_catalog.regclass");
        UUID x = UUID.fromString("eeeeeeee-0000-0000-0000-000000000041");
        executer(adm, "INSERT INTO \"public\".\"Share\"(\"id\", \"note\", \"owner\", \"with\") VALUES ('" + x + "', '" + A1
                + "', '" + A + "', '" + B + "')");
        Hote h = charger(notes, TEMPS);
        h.brancher(connexion(WEB, BASE));
        Hote.Issue i;
        String neuf;
        boolean noteLa;
        long partage;
        String cascade;
        try {
            executer(adm, "ALTER TABLE \"public\".\"Share\" DROP CONSTRAINT \"" + fk + "\", ADD CONSTRAINT \"" + fk + "\""
                    + " FOREIGN KEY (\"note\") REFERENCES \"public\".\"Note\" (\"id\") ON DELETE CASCADE");
            cascade = texte(adm, "SELECT confdeltype::pg_catalog.text FROM pg_catalog.pg_constraint WHERE conname = '" + fk
                    + "' AND conrelid = '\"public\".\"Share\"'::pg_catalog.regclass");
            i = ecrire(h, "DELETE /notes", A, "{\"id\":\"" + A1 + "\"}");
            noteLa = ligneDeNote(adm, A1) != null;
            partage = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Share\" WHERE \"id\" = '" + x + "'");
            neuf = refusDuDemarrage(charger(notes, TEMPS), connexion(WEB, BASE));
        } finally {
            executer(adm, "ALTER TABLE \"public\".\"Share\" DROP CONSTRAINT \"" + fk + "\", ADD CONSTRAINT \"" + fk + "\""
                    + " FOREIGN KEY (\"note\") REFERENCES \"public\".\"Note\" (\"id\") ON DELETE RESTRICT");
            executer(adm, "DELETE FROM \"public\".\"Share\" WHERE \"id\" = '" + x + "'");
        }
        String rendue = texte(adm, "SELECT confdeltype::pg_catalog.text || confupdtype::pg_catalog.text FROM"
                + " pg_catalog.pg_constraint WHERE conname = '" + fk + "' AND conrelid = '\"public\".\"Share\"'::"
                + "pg_catalog.regclass");
        String motif = "une cle etrangere qui agit";
        Base b = h.base();
        ligne("ra".equals(regle) && "c".equals(cascade) && i.genre().equals("base") && i.detail() != null
                && i.detail().contains(motif) && b.perdue() && Base.ECART.equals(b.cause()) && noteLa && partage == 1,
                "W41", "derive", "la cle etrangere " + fk + " de Share.note (actions " + regle + " : RESTRICT, NO ACTION)"
                + " passee a ON DELETE CASCADE (" + cascade + ") apres le demarrage ; A supprime sa note a1, partagee avec"
                + " B : " + i.dire() + " ; a1 encore la : " + noteLa + ", le partage encore la : " + (partage == 1)
                + " ; base perdue : " + b.perdue() + ", cause : " + b.cause());
        ligne(neuf.contains(motif) && "ra".equals(rendue), "W41b", "derive", "la meme cascade, un hote neuf : " + neuf
                + " ; la cle rendue a ON DELETE RESTRICT (" + rendue + ")");
        liberer();

        UUID y = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000042");
        Hote hh = charger(notes, TEMPS);
        hh.brancher(connexion(WEB, BASE));
        Hote.Issue j;
        String neufH;
        long fille;
        long liens;
        try {
            executer(adm, "CREATE TABLE \"public\".\"NoteFille\" () INHERITS (\"public\".\"Note\")");
            executer(adm, "INSERT INTO \"public\".\"NoteFille\"(\"id\", \"author\", \"title\", \"body\", \"public\") VALUES"
                    + " ('" + y + "', '" + A + "', 'note fille', '', false)");
            liens = nombre(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_inherits WHERE inhparent ="
                    + " '\"public\".\"Note\"'::pg_catalog.regclass");
            j = ecrire(hh, "DELETE /notes", A, "{\"id\":\"" + y + "\"}");
            fille = nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"NoteFille\" WHERE \"id\" = '" + y + "'");
            neufH = refusDuDemarrage(charger(notes, TEMPS), connexion(WEB, BASE));
        } finally {
            executer(adm, "DROP TABLE IF EXISTS \"public\".\"NoteFille\"");
        }
        Base bh = hh.base();
        long restant = nombre(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_inherits WHERE inhparent ="
                + " '\"public\".\"Note\"'::pg_catalog.regclass");
        ligne(liens == 1 && j.genre().equals("base") && j.detail() != null && j.detail().contains(motif) && bh.perdue()
                && Base.ECART.equals(bh.cause()) && fille == 1, "W42", "derive", "une table NoteFille qui herite de Note"
                + " (INHERITS, " + liens + " lien), creee apres le demarrage, une note de A dedans ; A la supprime par"
                + " DELETE /notes : " + j.dire() + " ; la ligne de NoteFille encore la : " + (fille == 1) + " ; base perdue"
                + " : " + bh.perdue() + ", cause : " + bh.cause());
        ligne(neufH.contains(motif) && restant == 0, "W42b", "derive", "le meme heritage, un hote neuf : " + neufH
                + " ; NoteFille supprimee ensuite (liens d'heritage restants : " + restant + ")");
        liberer();
    }

    // ------------------------------------------------------------------ W39 : le search_path, verrouillé comme en lecture

    /**
     * L'appel qui écrit suivant le relit (SQL_ENTREE) avant toute requête qui emploie un opérateur, donc avant
     * l'INSERT : refusé, rien n'est écrit, la connexion n'est plus employée.
     */
    private static void chemin(Connection adm) throws Exception {
        Connection web = connexion(WEB, BASE);
        Hote h = charger(notes, TEMPS);
        h.brancher(web);
        Hote.Issue avant = ecrire(h, "POST /notes", A, corpsDeNote("avant le chemin change"));
        executer(web, "SET search_path = \"$user\", public, pg_catalog");
        Hote.Issue apres = ecrire(h, "POST /notes", A, corpsDeNote("sous un autre chemin"));
        Base b = h.base();
        long n = titres(adm, "sous un autre chemin");
        ligne(cle(avant) != null && apres.genre().equals("base") && apres.detail() != null
                && apres.detail().contains(Base.change("le search_path de la session n'est plus celui de l'hote ("
                        + Base.CHEMIN + ")")) && b.perdue() && Base.ECART.equals(b.cause()) && n == 0, "W39", "chemin",
                "POST /notes sous A : " + avant.dire() + " ; puis SET search_path = \"$user\", public, pg_catalog sur la"
                + " connexion, hors de l'hote ; POST /notes sous A : " + apres.dire() + " ; lignes ecrites : " + n
                + " ; base perdue : " + b.perdue() + ", cause : " + b.cause());
        executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"title\" = 'avant le chemin change'");
    }

    // ------------------------------------------------------------------ W33 à W35 : les droits, au démarrage

    private static void demarrages(Connection adm) throws Exception {
        executer(adm, "REVOKE INSERT (\"title\") ON \"public\".\"Note\" FROM " + APP);
        String r33;
        try {
            r33 = refusDuDemarrage(charger(notes, TEMPS), connexion(WEB, BASE));
        } finally {
            executer(adm, "GRANT INSERT (\"title\") ON \"public\".\"Note\" TO " + APP);
        }
        ligne(r33.contains("le role de connexion ne peut pas inserer la colonne title de la table Note (droit INSERT)"),
                "W33", "demarrage", "le droit INSERT de " + APP + " sur Note.title retire : " + r33);
        liberer();

        executer(adm, "REVOKE DELETE ON \"public\".\"Share\" FROM " + APP);
        String r34;
        try {
            r34 = refusDuDemarrage(charger(notes, TEMPS), connexion(WEB, BASE));
        } finally {
            executer(adm, "GRANT DELETE ON \"public\".\"Share\" TO " + APP);
        }
        ligne(r34.contains("le role de connexion n'a pas le droit de supprimer dans la table Share (droit DELETE)"),
                "W34", "demarrage", "le droit DELETE de " + APP + " sur Share retire : " + r34);
        liberer();

        String r35 = refusDuDemarrage(charger(notes, TEMPS), connexion("dv_ecr_bypass", BASE));
        ligne(r35.contains("a BYPASSRLS"), "W35", "demarrage", "dv_ecr_bypass, BYPASSRLS, membre de " + APP + " : "
                + r35);
        Hote h = charger(notes, TEMPS);
        h.brancher(connexion(WEB, BASE));
        Hote.Issue i = ecrire(h, "POST /notes", A, corpsDeNote("apres les droits rendus"));
        ligne(cle(i) != null, "W35b", "demarrage", "les droits rendus, un hote neuf demarre et ecrit : " + i.dire());
        executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"title\" = 'apres les droits rendus'");
    }

    private static String refusDuDemarrage(Hote h, Connection c) {
        try {
            h.brancher(c);
            return "DEMARRE (aucun refus)";
        } catch (Hote.Refuse x) {
            return "REFUSE : " + x.getMessage();
        }
    }

    // ------------------------------------------------------------------ W36, W37 : S18 à travers les routes

    private static void scenarios() throws Exception {
        String promotionE = "INSERT INTO \"Member\"(project, \"user\", owner) VALUES ('" + P + "', '" + B + "', true);";
        s18cRefuse();
        scenario("W37", "S18e", s18e, "dv_ecriture_s18e", promotionE, "POST /members", "{\"project\":\"" + P + "\","
                + "\"owner\":true}", "42501", "interdit", 0);
    }

    /** Les données d'un scénario S18, posées par le superutilisateur : A, B, le projet de A. */
    private static Connection donneesS18(String base) throws SQLException {
        Connection adm = DriverManager.getConnection(url("postgres", base));
        OUVERTES.add(adm);
        connexionsOuvertes++;
        executer(adm, "INSERT INTO \"public\".\"User\"(\"id\", \"email\") VALUES ('" + A + "', 'a@x.fr'), ('" + B
                + "', 'b@x.fr')");
        executer(adm, "INSERT INTO \"public\".\"Project\"(\"id\", \"creator\", \"name\") VALUES ('" + P + "', '" + A
                + "', 'projet de A')");
        return adm;
    }

    /** Le texte d'une promotion, joué par psqlDirect : projets vus par B avant et après, et l'état. */
    private static String sqlDeLaPromotion(String promotion) {
        return "BEGIN;\nSET LOCAL app.user_id = '" + B + "';\n"
                + "SELECT 'vus_avant=' || pg_catalog.count(*) FROM \"public\".\"Project\";\nSAVEPOINT avant;\n" + promotion
                + "\n\\echo etat=:SQLSTATE\n\\if :ERROR\nROLLBACK TO SAVEPOINT avant;\n\\endif\n"
                + "SELECT 'vus_apres=' || pg_catalog.count(*) FROM \"public\".\"Project\";\nROLLBACK;\n";
    }

    /**
     * W36, S18c : une route par laquelle un compte se donnerait lui-même un droit est refusée à la compilation. Le compilateur est
     * lancé ici comme base.ps1 le lance (java -cp out langage.Main compiler ... --role dv_ecr_app).
     */
    private static void s18cRefuse() throws Exception {
        Path source = racine.resolve("hote").resolve("base").resolve("s18c.lg");
        Path sortie = travail.resolve("s18c-refuse");
        Path java = Path.of(System.getProperty("java.home"), "bin", "java.exe");
        if (!Files.isRegularFile(java)) {
            java = Path.of(System.getProperty("java.home"), "bin", "java");
        }
        ProcessBuilder pb = new ProcessBuilder(java.toString(), "-cp", racine.resolve("out").toString(), "langage.Main",
                "compiler", source.toString(), "--sortie", sortie.toString(), "--role", APP);
        Path sortieStandard = travail.resolve("s18c-refuse.txt");
        Path erreurs = travail.resolve("s18c-refuse.err");
        pb.redirectOutput(sortieStandard.toFile());
        pb.redirectError(erreurs.toFile());
        Process p = pb.start();
        if (!p.waitFor(120, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IllegalStateException("le compilateur ne rend pas la main en 120 s");
        }
        int code = p.exitValue();
        // Les diagnostics vont sur la sortie d'erreur ; on n'y cherche que de l'ASCII (l'encodage suit la console).
        String dits = new String(Files.readAllBytes(erreurs), StandardCharsets.ISO_8859_1);
        boolean rien = !Files.exists(sortie);
        if (!rien) {
            try (java.util.stream.Stream<Path> f = Files.list(sortie)) {
                rien = f.findAny().isEmpty();
            }
        }
        boolean refuse = code == 1 && dits.contains("s18c.lg:22:3: erreur S013:") && dits.contains("par un simple appel")
                && dits.contains("la ligne 32 en cr") && !dits.contains(":14:3: erreur") && rien;
        boolean schemaSeul = Files.isRegularFile(s18c.resolve("schema.sql")) && !Files.exists(s18c.resolve("module.wasm"));
        ligne(refuse && schemaSeul, "W36", "s18", "S18c : le schema de admins.lg s'installe sans"
                + " module : " + schemaSeul + " ; le compilateur refuse hote\\base\\s18c.lg (code " + code + ", S013 en"
                + " erreur a la ligne 22, la route POST /admins de la ligne 32 cree des lignes de Admin : " + refuse
                + "), aucune sortie ecrite : " + rien);
    }

    /**
     * En SQL direct (psql, rôle WEB, app.user_id = B, le texte d'une promotion, dans une transaction annulée) puis à
     * travers les routes (la route qui crée, et GET /projects avant et après) : le même SQLSTATE (00000 pour `rend`,
     * 42501 pour `interdit`) et le même nombre de projets vus par B, avant et après.
     */
    private static void scenario(String id, String nom, Path module, String base, String promotion, String route,
            String corps, String etatAttendu, String genreAttendu, int vusApres) throws Exception {
        donneesS18(base);
        Map<String, String> m = psqlDirect(base, nom, sqlDeLaPromotion(promotion));
        Hote h = charger(module, TEMPS);
        h.brancher(connexion(WEB, base));
        Hote.Issue avant = h.appelerSousUneIdentiteDEssai("GET /projects", B);
        Hote.Issue promu = ecrire(h, route, B, corps);
        Hote.Issue apres = h.appelerSousUneIdentiteDEssai("GET /projects", B);
        int na = avant.lignes() == null ? -1 : avant.lignes().size();
        int np = apres.lignes() == null ? -1 : apres.lignes().size();
        boolean direct = "0".equals(m.get("vus_avant")) && etatAttendu.equals(m.get("etat"))
                && String.valueOf(vusApres).equals(m.get("vus_apres"));
        boolean routes = na == 0 && promu.genre().equals(genreAttendu) && np == vusApres
                && (vusApres == 0 || apres.lignes().get(0).get(0).equals(P.toString()));
        ligne(direct && routes, id, "s18", nom + " : en SQL direct (psql, " + WEB + ", app.user_id = B, le texte"
                + " d'une promotion) : projets vus par B avant " + m.get("vus_avant") + ", promotion " + m.get("etat")
                + ", apres " + m.get("vus_apres") + " ; a travers les routes : GET /projects avant " + na + " ligne(s), "
                + route + " : " + promu.dire() + ", GET /projects apres " + np + " ligne(s) ; le meme resultat : "
                + (direct && routes));
    }

    /** Le SQL direct d'un scénario : psql, rôle WEB, sans arrêt sur erreur ; les lignes `cle=valeur` de sa sortie. */
    private static Map<String, String> psqlDirect(String base, String nom, String sql) throws IOException,
            InterruptedException {
        Path f = travail.resolve("direct-" + nom + ".sql");
        Path sortie = travail.resolve("direct-" + nom + ".txt");
        Path erreurs = travail.resolve("direct-" + nom + ".err");
        Files.write(f, sql.getBytes(StandardCharsets.US_ASCII));
        ProcessBuilder pb = new ProcessBuilder(psql, "-h", "127.0.0.1", "-p", String.valueOf(port), "-U", WEB, "-d", base,
                "-X", "-q", "-A", "-t", "-f", f.toString());
        pb.environment().put("PGCLIENTENCODING", "UTF8");
        pb.environment().remove("PGOPTIONS");
        pb.redirectOutput(sortie.toFile());
        pb.redirectError(erreurs.toFile());
        Process p = pb.start();
        if (!p.waitFor(60, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IllegalStateException("psql ne rend pas la main en 60 s");
        }
        Map<String, String> m = new LinkedHashMap<>();
        for (String l : new String(Files.readAllBytes(sortie), StandardCharsets.UTF_8).replace("\r\n", "\n").split("\n")) {
            int k = l.indexOf('=');
            if (k > 0) {
                m.put(l.substring(0, k), l.substring(k + 1));
            }
        }
        return m;
    }

    // ------------------------------------------------------------------ W43 : la seconde barrière, un module à la main

    /**
     * W43 à W43h : la seconde barrière de l'hôte (EcritureEnCours.ecrire et texteDonne dans Hote.java), jouée contre
     * la base, valeur par valeur. Le manifeste et le schéma sont ceux que le compilateur écrit pour
     * hote\base\valeurs.lg (Mesure : note `Int<0..10>`, titre `Text<1..3>`, author lié à `me` ; base
     * dv_ecriture_valeurs) ; le module est écrit ici à la main (moduleALaMain) : sans sas, il passe à
     * hote.Mesure.create une note constante et, pour le titre, le corps tel que l'hôte l'a placé. W43 : des valeurs
     * justes, la ligne est écrite (le témoin). Chaque valeur fautive (W43b à W43h) est refusée par l'hôte, issue
     * `hote` et son message, avant toute requête : la base garde la seule ligne du témoin.
     */
    private static void barriere() throws Exception {
        String base = "dv_ecriture_valeurs";
        Connection adm = DriverManager.getConnection(url("postgres", base));
        OUVERTES.add(adm);
        connexionsOuvertes++;
        executer(adm, "INSERT INTO \"public\".\"User\"(\"id\", \"email\") VALUES ('" + A + "', 'a@x.fr')");
        String compte = "SELECT pg_catalog.count(*) FROM \"public\".\"Mesure\"";
        Hote.Issue t = mesure("W43", base, 5, "abc".getBytes(StandardCharsets.US_ASCII));
        UUID k = cle(t);
        String vue = k == null ? null : texte(adm, "SELECT \"author\"::pg_catalog.text || '|' || \"note\"::pg_catalog.text"
                + " || '|' || \"titre\" FROM \"public\".\"Mesure\" WHERE \"id\" = '" + k + "'");
        long n0 = nombre(adm, compte);
        ligne(k != null && (A + "|5|abc").equals(vue) && n0 == 1, "W43", "barriere", "le module de valeurs.lg ecrit a la"
                + " main (aucun sas ; la note est une constante du module, le titre est le corps tel quel), des valeurs"
                + " justes, note 5 et titre abc : " + t.dire() + " ; la ligne (author|note|titre) : " + vue + " ; lignes : "
                + n0);
        Object[][] cas = {
            {"W43b", 11L, "abc", "est hors des bornes de Int<0..10>", "la note 11 (Int<0..10>), un titre juste"},
            {"W43c", -1L, "abc", "est hors des bornes de Int<0..10>", "la note -1, un titre juste"},
            {"W43d", 5L, "aaaaaaaaaaaaa", "fait 13 octets, plus que 4 par caractere permis (Text<1..3>)", "un titre de 13"
                + " octets ASCII (au plus 12 pour 3 caracteres)"},
            {"W43e", 5L, new byte[] {0x61, (byte) 0xFF, 0x62}, "pas de l'UTF-8 bien forme", "un titre de 3 octets, a,"
                + " 0xFF, b (0xFF n'est jamais de l'UTF-8)"},
            {"W43f", 5L, new byte[] {0x61, 0x00, 0x62}, "contient le caractere NUL", "un titre a, NUL, b"},
            {"W43g", 5L, "abcd", "a 4 caractere(s), hors des bornes de Text<1..3>", "un titre de 4 caracteres ASCII"},
            {"W43h", 5L, "", "a 0 caractere(s), hors des bornes de Text<1..3>", "un titre vide"},
        };
        for (Object[] c : cas) {
            String id = (String) c[0];
            byte[] corps = c[2] instanceof String ? ((String) c[2]).getBytes(StandardCharsets.UTF_8) : (byte[]) c[2];
            Hote.Issue i = mesure(id, base, (Long) c[1], corps);
            long n = nombre(adm, compte);
            ligne(i.genre().equals("hote") && i.detail() != null && i.detail().contains((String) c[3]) && n == 1
                    && sansTrace(i), id, "barriere", "le meme module, " + c[4] + " : " + i.dire() + " ; lignes : " + n
                    + " (le temoin seul)");
        }
        // W49 (l'ancienne ligne W/R, jamais jouée) : le même module rend deux entiers sans appeler l'import.
        Hote hr = charger(modifie("W49", valeurs, moduleALaMain(5, false)), TEMPS);
        hr.brancher(connexion(WEB, base));
        Hote.Issue r = hr.ecrireSousUneIdentiteDEssai("POST /mesures", A, "abc".getBytes(StandardCharsets.US_ASCII));
        long nr = nombre(adm, compte);
        ligne(r.genre().equals("hote") && r.detail() != null && r.detail().contains("rend une cle sans avoir ecrit") && nr == 1
                && sansTrace(r) && !hr.base().perdue(), "W49", "rendu", "le meme module rend une cle sans appeler l'import : "
                + r.dire() + " ; lignes : " + nr + " (le temoin seul) ; connexion encore employee : " + !hr.base().perdue());
    }

    // ------------------------------------------------------------------ W50 : l'écriture qui dépasse la grâce, une JVM fille

    /**
     * L'hôte devient malade, abandonne la connexion, ne valide rien : la base annule, aucune ligne, aucun verrou. Le
     * fil de garde coupe d'habitude la connexion avant la fin de la grâce, et l'hôte reste sain (PN04) ; sa coupure
     * est ignorée ici. Une JVM fille : malade, elle l'est pour tout son processus.
     */
    private static void malade() throws Exception {
        Path sortie = travail.resolve("malade.txt");
        Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx256m", "-cp",
                System.getProperty("java.class.path"), "EssaisEcriture", "--malade", racine.toString(),
                travail.resolve("malade").toString(), psql, "" + port, notes.toString()).redirectErrorStream(true)
                .redirectOutput(sortie.toFile()).start();
        if (!p.waitFor(60, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            p.waitFor(10, TimeUnit.SECONDS);
        }
        String s = Files.readString(sortie).strip();
        ligne(s.startsWith("RESULTAT ok "), "W50", "transaction", "JVM fille (-Xmx256m) : " + s);
    }

    private static void seulMalade(String[] args) throws IOException {
        racine = Path.of(args[1]);
        travail = Path.of(args[2]);
        psql = args[3];
        port = Integer.parseInt(args[4]);
        notes = Path.of(args[5]);
        Files.createDirectories(travail);
        String dit;
        try (Connection adm = DriverManager.getConnection(url("postgres", BASE))) {
            Connection vraie = connexion(WEB, BASE);
            java.util.concurrent.atomic.AtomicBoolean inseree = new java.util.concurrent.atomic.AtomicBoolean();
            Connection lente = relayer(Connection.class, vraie, (m, a) -> {
                if (parLaGarde(m)) {
                    return null;
                }
                if (!m.getName().equals("prepareStatement") || !((String) a[0]).startsWith("INSERT INTO \"public\".\"Note\"")) {
                    return TRANSMETTRE;
                }
                java.sql.PreparedStatement p = (java.sql.PreparedStatement) m.invoke(vraie, a);
                return relayer(java.sql.PreparedStatement.class, p, (m2, a2) -> {
                    if (!m2.getName().startsWith("execute")) {
                        return TRANSMETTRE;
                    }
                    Object r = m2.invoke(p, a2);
                    inseree.set(true);
                    long jusque = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                    while (System.nanoTime() < jusque && !vraie.isClosed()) {
                        try {
                            Thread.sleep(20);
                        } catch (InterruptedException x) {
                            // le pilote bloqué n'écoute pas
                        }
                    }
                    return r;
                });
            });
            Hote h = charger(notes, 1000);
            h.brancher(lente);
            int pid = h.base().pid();
            Hote.Issue i = ecrire(h, "POST /notes", A, corpsDeNote("au-dela de la grace"));
            String raison = String.valueOf(Hote.raisonDuMalade());
            long restent = jusquAZero(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_stat_activity WHERE pid = " + pid);
            long verrous = nombre(adm, "SELECT pg_catalog.count(*) FROM pg_catalog.pg_locks WHERE pid = " + pid);
            long ecrites = titres(adm, "au-dela de la grace");
            Hote.Issue suivant = ecrire(h, "POST /notes", A, corpsDeNote("apres la grace"));
            boolean ok = inseree.get() && raison.contains(Hote.MALADE_TOURNE) && restent == 0 && verrous == 0 && ecrites == 0
                    && !i.genre().equals("rend") && vraie.isClosed() && suivant.genre().equals("malade");
            dit = (ok ? "ok " : "echec ") + "la ligne inseree (" + inseree.get() + "), puis 8 s sans rendre la main, temps maximal"
                    + " 1000 ms : " + i.dire() + " ; hote malade : " + raison + " ; session encore dans la base : " + restent
                    + ", verrous : " + verrous + ", lignes ecrites : " + ecrites + " ; la creation suivante : " + suivant.dire();
        } catch (Exception e) {
            dit = "echec " + e;
        }
        System.out.println("RESULTAT " + dit);
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }

    // ------------------------------------------------------------------ W46 : l'identité libre hors du banc

    private static void horsDuBanc(Connection adm) throws Exception {
        Hote p = Hote.charger(notes, new Hote.Options(TEMPS, null, null));
        p.brancher(connexion(WEB, BASE));
        Hote.Issue e = ecrire(p, "POST /notes", A, corpsDeNote("hors du banc"));
        Hote.Issue l = p.appelerSousUneIdentiteDEssai("GET /notes", A);
        long n = titres(adm, "hors du banc");
        Hote b = charger(notes, TEMPS);
        b.brancher(connexion(WEB, BASE));
        Hote.Issue t = ecrire(b, "POST /notes", A, corpsDeNote("hors du banc, temoin"));
        long nt = titres(adm, "hors du banc, temoin");
        ligne(e.genre().equals("avant") && Hote.HORS_DU_BANC.equals(e.detail()) && l.genre().equals("avant")
                && Hote.HORS_DU_BANC.equals(l.detail()) && n == 0 && !p.chargePourLeBanc() && cle(t) != null
                && nt == 1, "W46", "banc", "le module de notes-ecriture charge par Hote.charger (celui du serveur et de la"
                + " ligne de commande), branche sur la base : POST /notes sous A : " + e.dire() + " ; GET /notes sous A : "
                + l.dire() + " ; lignes ecrites : " + n + " ; le meme dossier charge pour le banc (le temoin) : "
                + t.dire() + ", lignes : " + nt);
        executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"title\" = 'hors du banc, temoin'");
    }

    /** POST /mesures sous A, par un hôte neuf qui charge le module écrit à la main pour cette note. */
    private static Hote.Issue mesure(String id, String base, long note, byte[] corps) throws Exception {
        Hote h = charger(modifie(id, valeurs, moduleALaMain(note)), TEMPS);
        h.brancher(connexion(WEB, base));
        return h.ecrireSousUneIdentiteDEssai("POST /mesures", A, corps);
    }

    /**
     * Le module de W43, écrit ici à la main, octet par octet : le marqueur du compilateur (Hote.MARQUEUR), puis les
     * sections 1, 2, 3, 5, 7 et 10, avec les imports, les exports et la mémoire du manifeste de valeurs.lg, dans son
     * ordre (hote.refuser, hote.Mesure.create ; POST /mesures, reserver, mémoire ; une page, sans croissance). La
     * porte de POST /mesures n'a aucun sas : `i64.const note ; local.get 0 ; local.get 1 ; call 1 ; end`, la note
     * constante, et pour le titre la zone où l'hôte a placé le corps ; `reserver` rend toujours 0. Seules des
     * instructions que le compilateur émet (Hote.INSTRUCTIONS).
     */
    private static byte[] moduleALaMain(long note) {
        return moduleALaMain(note, true);
    }

    /** `ecrit` faux (W49) : la porte rend `i64.const note` deux fois, sans appeler l'import. */
    private static byte[] moduleALaMain(long note, boolean ecrit) {
        java.io.ByteArrayOutputStream m = new java.io.ByteArrayOutputStream();
        m.writeBytes(Hote.MARQUEUR);
        java.io.ByteArrayOutputStream types = new java.io.ByteArrayOutputStream();
        types.writeBytes(octets(4,
                0x60, 1, 0x7F, 0,
                0x60, 3, 0x7E, 0x7F, 0x7F, 2, 0x7E, 0x7E,
                0x60, 2, 0x7F, 0x7F, 2, 0x7E, 0x7E,
                0x60, 1, 0x7F, 1, 0x7F));
        section(m, 1, types);
        java.io.ByteArrayOutputStream imports = new java.io.ByteArrayOutputStream();
        leb(imports, 2);
        nom(imports, "hote");
        nom(imports, "refuser");
        imports.writeBytes(octets(0, 0));
        nom(imports, "hote");
        nom(imports, "Mesure.create");
        imports.writeBytes(octets(0, 1));
        section(m, 2, imports);
        java.io.ByteArrayOutputStream fonctions = new java.io.ByteArrayOutputStream();
        fonctions.writeBytes(octets(2, 2, 3));
        section(m, 3, fonctions);
        java.io.ByteArrayOutputStream memoire = new java.io.ByteArrayOutputStream();
        memoire.writeBytes(octets(1, 1, 1, 1));
        section(m, 5, memoire);
        java.io.ByteArrayOutputStream exports = new java.io.ByteArrayOutputStream();
        leb(exports, 3);
        nom(exports, "POST /mesures");
        exports.writeBytes(octets(0, 2));
        nom(exports, "reserver");
        exports.writeBytes(octets(0, 3));
        nom(exports, "memoire");
        exports.writeBytes(octets(2, 0));
        section(m, 7, exports);
        java.io.ByteArrayOutputStream porte = new java.io.ByteArrayOutputStream();
        porte.writeBytes(octets(0, 0x42));
        lebSigne(porte, note);
        if (ecrit) {
            porte.writeBytes(octets(0x20, 0, 0x20, 1, 0x10, 1, 0x0B));
        } else {
            porte.write(0x42);
            lebSigne(porte, note);
            porte.write(0x0B);
        }
        byte[] reserver = octets(0, 0x41, 0, 0x0B);
        java.io.ByteArrayOutputStream code = new java.io.ByteArrayOutputStream();
        leb(code, 2);
        leb(code, porte.size());
        code.writeBytes(porte.toByteArray());
        leb(code, reserver.length);
        code.writeBytes(reserver);
        section(m, 10, code);
        return m.toByteArray();
    }

    private static byte[] octets(int... v) {
        byte[] b = new byte[v.length];
        for (int k = 0; k < v.length; k++) {
            b[k] = (byte) v[k];
        }
        return b;
    }

    /** Un entier sans signe, en LEB128. */
    private static void leb(java.io.ByteArrayOutputStream o, long v) {
        long r = v;
        do {
            int b = (int) (r & 0x7F);
            r >>>= 7;
            o.write(r != 0 ? b | 0x80 : b);
        } while (r != 0);
    }

    /** Un entier signé, en LEB128 (la valeur de `i64.const`). */
    private static void lebSigne(java.io.ByteArrayOutputStream o, long v) {
        long r = v;
        boolean fini = false;
        while (!fini) {
            int b = (int) (r & 0x7F);
            r >>= 7;
            fini = r == 0 && (b & 0x40) == 0 || r == -1 && (b & 0x40) != 0;
            o.write(fini ? b : b | 0x80);
        }
    }

    private static void nom(java.io.ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        leb(o, b.length);
        o.writeBytes(b);
    }

    private static void section(java.io.ByteArrayOutputStream o, int id, java.io.ByteArrayOutputStream contenu) {
        o.write(id);
        leb(o, contenu.size());
        o.writeBytes(contenu.toByteArray());
    }

    private static void nonVerifies() {
        nonVerifie("W/H", "http", "les routes qui ecrivent des modules de ce banc, sans ligne badge, ne sont pas servies"
                + " en HTTP : le serveur les refuse (401, apres le controle de l'origine : HT25 a HT29 dans EssaisHttp) ; pour un module"
                + " avec badge, une creation et une suppression le sont (les JE dans EssaisBadgeHttp)");
    }

    // ------------------------------------------------------------------ HC12 : les deux lecteurs JSON

    /**
     * HC12 et HC12b : les vecteurs des deux lecteurs, écrits pour les clés `title` et `body` ; `@P` marque la place du
     * troisième paramètre de la route (rien pour le lecteur de connexion). Chacun : le texte, le verdict attendu, le
     * nom.
     */
    private static final Object[][] VECTEURS = {
            {"{\"title\":\"t1\",\"body\":\"b\"@P}", true, "le temoin"},
            {" \t\r\n{ \"title\" : \"t2\" ,\n\"body\" :\t\"b\"@P } \r\n", true, "des espaces de chaque sorte"},
            {"{\"body\":\"b\",\"title\":\"t3\"@P}", true, "les cles dans l'autre ordre"},
            {"{\"title\":\"t\\u0034\\u004A\\u004a\",\"body\":\"b\"@P}", true, "\\u0034 et \\u004A, \\u004a"},
            {"{\"title\":\"t\\/\\\"\\\\\\b\\f\\n\\r\\t\",\"body\":\"b\"@P}", true, "les huit echappements courts"},
            {"{\"title\":\"t\u00e9\uD83D\uDE00\",\"body\":\"b\"@P}", true, "de l'UTF-8 brut de 2 et 4 octets"},
            {"{\"title\":\"t\u007F\",\"body\":\"b\"@P}", true, "un DEL brut"},
            {"{\"title\":\"t\\u00e9\",\"body\":\"b\"@P}", true, "\\u00e9", "t\u00e9"},
            {"{\"title\":\"t\\u00E9\",\"body\":\"b\"@P}", true, "\\u00E9, les chiffres en majuscules", "t\u00e9"},
            {"{\"title\":\"t\\u007F\",\"body\":\"b\"@P}", true, "\\u007F, le dernier caractere d'un octet", "t\u007f"},
            {"{\"title\":\"t\\u0080\",\"body\":\"b\"@P}", true, "\\u0080, le premier de deux octets", "t\u0080"},
            {"{\"title\":\"t\\u07FF\",\"body\":\"b\"@P}", true, "\\u07FF, le dernier de deux octets", "t\u07ff"},
            {"{\"title\":\"t\\u0800\",\"body\":\"b\"@P}", true, "\\u0800, le premier de trois octets", "t\u0800"},
            {"{\"title\":\"t\\uD7FF\",\"body\":\"b\"@P}", true, "\\uD7FF, juste avant les moities de paire", "t\ud7ff"},
            {"{\"title\":\"t\\uE000\",\"body\":\"b\"@P}", true, "\\uE000, juste apres les moities de paire", "t\ue000"},
            {"{\"title\":\"t\\uFFFF\\uffff\",\"body\":\"b\"@P}", true, "\\uFFFF et \\uffff, le dernier de trois octets",
                "t\uffff\uffff"},
            {"{\"title\":\"t\\uD83D\\uDE00\",\"body\":\"b\"@P}", true, "la paire \\uD83D\\uDE00 (U+1F600), quatre octets",
                "t\uD83D\uDE00"},
            {"{\"title\":\"t\\ud83d\\ude00\",\"body\":\"b\"@P}", true, "la meme paire en minuscules", "t\uD83D\uDE00"},
            {"{\"title\":\"t\\uD800\\uDC00\",\"body\":\"b\"@P}", true, "\\uD800\\uDC00, U+10000, la premiere paire",
                "t\uD800\uDC00"},
            {"{\"title\":\"t\\uDBBF\\uDFFF\\uDBC0\\uDC00\",\"body\":\"b\"@P}", true, "U+FFFFF et U+100000, de part et"
                + " d'autre de la retenue du module", "t\uDBBF\uDFFF\uDBC0\uDC00"},
            {"{\"title\":\"t\\uDBFF\\uDFFF\",\"body\":\"b\"@P}", true, "\\uDBFF\\uDFFF, U+10FFFF, la derniere paire",
                "t\uDBFF\uDFFF"},
            {"{\"title\":\"t\\u007E\\u00A0\\uFFFD\",\"body\":\"b\"@P}", true, "\\u007E, \\u00A0, \\uFFFD, les voisins que l'hote ecrit",
                "t~\u00a0\ufffd"},
            {"{\"title\":\"t\\uDBBF\\uDFFD\\uDBC0\\uDC00\\uDBFF\\uDFFD\",\"body\":\"b\"@P}", true, "U+FFFFD, U+100000 et"
                + " U+10FFFD, que l'hote ecrit", "t\uDBBF\uDFFD\uDBC0\uDC00\uDBFF\uDFFD"},
            {"{\"title\":\"t\\/\\\"\\\\\\n\\t\",\"body\":\"b\"@P}", true, "les echappements courts que l'hote ecrit",
                "t/\"\\\n\t"},
            {"{\"title\":\"\\uD83D\\uDE00x\\u00e9\\u20AC\\n\\u0041\",\"body\":\"b\"@P}", true, "une paire en tete, un octet"
                + " brut, deux, trois octets, un echappement court, un octet : decodes en place, a la suite",
                "\uD83D\uDE00x\u00e9\u20ac\nA"},
            {"{\"title\":\"t\\u0000\",\"body\":\"b\"@P}", false, "\\u0000"},
            {"{\"title\":\"\\uD800\",\"body\":\"b\"@P}", false, "une demi-paire \\uD800"},
            {"{\"title\":\"\\uDE00x\",\"body\":\"b\"@P}", false, "une demi-paire basse \\uDE00"},
            {"{\"title\":\"t\\uD800\\uD800\",\"body\":\"b\"@P}", false, "deux moities hautes"},
            {"{\"title\":\"t\\uDC00\\uD800\",\"body\":\"b\"@P}", false, "une moitie basse en premier"},
            {"{\"title\":\"t\\uD800x\\uDC00\",\"body\":\"b\"@P}", false, "une paire coupee par un caractere"},
            {"{\"title\":\"t\\uD800\\n\",\"body\":\"b\"@P}", false, "une moitie haute suivie d'un echappement court"},
            {"{\"title\":\"t\\uD800\\u0041\",\"body\":\"b\"@P}", false, "une moitie haute suivie de \\u0041"},
            {"{\"title\":\"t\\uD800ZuDC00\",\"body\":\"b\"@P}", false, "une moitie haute suivie de ZuDC00, sans barre"},
            {"{\"title\":\"t\\uD800\\xDC00\",\"body\":\"b\"@P}", false, "une moitie haute suivie de \\xDC00, sans u"},
            {"{\"title\":\"t\\uD800\\uDBFF\",\"body\":\"b\"@P}", false, "une moitie haute suivie de \\uDBFF, juste"
                + " avant les moities basses"},
            {"{\"title\":\"t\\uD800\\uE000\",\"body\":\"b\"@P}", false, "une moitie haute suivie de \\uE000, juste"
                + " apres les moities basses"},
            {"{\"title\":\"t\\uDFFFx\",\"body\":\"b\"@P}", false, "\\uDFFF seule, la derniere moitie basse"},
            {"{\"title\":\"t\\uDBFF\",\"body\":\"b\"@P}", false, "\\uDBFF seule, la derniere moitie haute"},
            {"{\"title\":\"t\\uD800\\uDCxz\",\"body\":\"b\"@P}", false, "une moitie basse dont deux chiffres n'en sont"
                + " pas"},
            {"{\"title\":\"t\\u00g9\",\"body\":\"b\"@P}", false, "un \\u dont un chiffre n'en est pas un"},
            {"{\"title\":\"t\\u12\",\"body\":\"b\"@P}", false, "un \\u de deux chiffres"},
            {"{\"title\":\"t\\x\",\"body\":\"b\"@P}", false, "un echappement inconnu"},
            {"{\"title\":\"t\",\"title\":\"u\",\"body\":\"b\"@P}", false, "une cle en double"},
            {"{\"title\":\"t\",\"body\":\"b\",\"body\":\"c\"@P}", false, "l'autre cle en double"},
            {"{\"title\":\"t\",\"body\":\"b\",\"zz\":\"y\"@P}", false, "une cle inconnue"},
            {"{\"t\\u0069tle\":\"t\",\"body\":\"b\"@P}", false, "une cle echappee"},
            {"{\"title\":\"t\"@P}", false, "une cle manquante"},
            {"{\"title\":5,\"body\":\"b\"@P}", false, "un nombre au lieu d'un texte"},
            {"{\"title\":null,\"body\":\"b\"@P}", false, "null"},
            {"{\"title\":true,\"body\":\"b\"@P}", false, "true"},
            {"{\"title\":{},\"body\":\"b\"@P}", false, "un objet dans l'objet"},
            {"{\"title\":[\"t\"],\"body\":\"b\"@P}", false, "un tableau dans l'objet"},
            {"{\"title\":\"t\",\"body\":\"b\"@P,}", false, "une virgule finale"},
            {"{\"title\":\"t\" \"body\":\"b\"@P}", false, "une virgule manquante"},
            {"{\"title\":\"t\",\"body\":\"b\"@P", false, "un objet qui ne se ferme pas"},
            {"{\"title\":\"t\",\"body\":\"b\"@P}x", false, "un octet apres l'objet"},
            {"{\"title\":\"t\",\"body\":\"b\"@P}{}", false, "un second objet apres l'objet"},
            {"[]", false, "un tableau"},
            {"", false, "un corps vide"},
            {"{\"title\":\"t\\u12", false, "la fin du corps dans les chiffres d'un \\u"},
            {"{\"title\":\"t\\uD800", false, "la fin du corps apres une moitie haute"},
            {"{\"title\":\"t\\uD800\\", false, "la fin du corps apres la barre qui la suit"},
            {"{\"title\":\"t\\uD800\\u", false, "la fin du corps apres son \\u"},
            {"{\"title\":\"t\\uD800\\uDC0", false, "la fin du corps dans les chiffres de la moitie basse"},
            {"{\"zz\" \"t\",\"title\":\"t\",\"body\":\"b\"@P}", false, "une cle inconnue sans deux-points"},
            {"{\"title\":\"t\",\"title\" \"u\",\"body\":\"b\"@P}", false, "une cle en double sans deux-points"
                + ""},
            {"{\"title\": ", false, "la fin du corps a la place d'une valeur"},
    };

    /** HC12 et HC12b : des octets que l'on n'écrit pas dans un texte Java, chacun dans le titre du témoin. */
    private static final byte[][] BRUTS = {{0}, {9}, {(byte) 0xC3, 0x28}, {(byte) 0xED, (byte) 0xA0, (byte) 0x80},
        {(byte) 0xC0, (byte) 0xAF}, {(byte) 0xF4, (byte) 0x90, (byte) 0x80, (byte) 0x80}, {(byte) 0xFF}};
    private static final String[] NOMS_DES_BRUTS = {"un NUL brut", "une tabulation brute", "UTF-8 faux C3 28", "une"
        + " demi-paire encodee ED A0 80", "une forme trop longue C0 AF", "au-dela de U+10FFFF (F4 90 80 80)", "l'octet FF"};

    /**
     * HC12 et HC12b : les corps des vecteurs, écrits pour ces deux clés, `enPlus` à la place de `@P` ; puis les octets
     * bruts, chacun dans le titre du témoin. EssaisBadgeHttp (HC12b) les envoie à `POST /badge/login`.
     */
    static List<Object[]> corpsDesDeuxLecteurs(String cle1, String cle2, String enPlus) {
        List<Object[]> v = new ArrayList<>();
        for (Object[] x : VECTEURS) {
            String s = ((String) x[0]).replace("\"title\"", "\"" + cle1 + "\"").replace("\"body\"", "\"" + cle2 + "\"");
            v.add(new Object[] {s.replace("@P", enPlus).getBytes(StandardCharsets.UTF_8), x[1], x[2],
                x.length > 3 ? x[3] : null});
        }
        for (int k = 0; k < BRUTS.length; k++) {
            byte[] avant = ("{\"" + cle1 + "\":\"t").getBytes(StandardCharsets.US_ASCII);
            byte[] apres = ("\",\"" + cle2 + "\":\"b\"" + enPlus + "}").getBytes(StandardCharsets.US_ASCII);
            byte[] o = new byte[avant.length + BRUTS[k].length + apres.length];
            System.arraycopy(avant, 0, o, 0, avant.length);
            System.arraycopy(BRUTS[k], 0, o, avant.length, BRUTS[k].length);
            System.arraycopy(apres, 0, o, avant.length + BRUTS[k].length, apres.length);
            v.add(new Object[] {o, false, NOMS_DES_BRUTS[k], null});
        }
        return v;
    }

    /**
     * Un vecteur est écrit avec `@P`, remplacé par rien pour le lecteur et par `,"public":false` pour le module (la
     * route a un troisième paramètre).
     */
    private static void deuxLecteurs(Connection adm, Hote h) throws Exception {
        List<Object[]> pourLeLecteur = corpsDesDeuxLecteurs("title", "body", "");
        List<Object[]> pourLaPorte = corpsDesDeuxLecteurs("title", "body", ",\"public\":false");
        long avant = compteNotes(adm);
        StringBuilder vus = new StringBuilder();
        int memes = 0;
        int memesMotifs = 0;
        int refusDesDeux = 0;
        int titresAttendus = 0;
        int ecarts = 0;
        int nonEcrits = 0;
        for (int k = 0; k < pourLeLecteur.size(); k++) {
            byte[][] valeurs = new byte[2][];
            int motif = Hote.lireLaConnexion((byte[]) pourLeLecteur.get(k)[0], "title", "body", valeurs);
            Hote.Issue i = h.ecrireSousUneIdentiteDEssai("POST /notes", A, (byte[]) pourLaPorte.get(k)[0]);
            boolean lecteur = motif == 0;
            UUID cle = cle(i);
            String titre = lecteur ? new String(valeurs[0], StandardCharsets.UTF_8) : null;
            // la porte du module a admis le corps, puis l'hôte refuse d'écrire son titre (motif 13) ; exactement quand le titre
            // décodé par le lecteur a un caractère trompeur.
            boolean nonEcrit = i.genre().equals("refus") && i.motif() == Hote.MOTIF_CARACTERE;
            boolean regle = nonEcrit == (titre != null && Hote.caractereTrompeur(titre) >= 0);
            nonEcrits += nonEcrit ? 1 : 0;
            boolean porte = i.genre().equals("rend") || nonEcrit;
            boolean memeTitre = true;
            if (cle != null) {
                String vu = ligneDeNote(adm, cle);
                memeTitre = vu != null && titre != null && vu.startsWith(A + "|" + titre + "|");
                ecrire(h, "DELETE /notes", A, "{\"id\":\"" + cle + "\"}");
            }
            // le titre décodé est aussi comparé à celui qu'attend le vecteur (pas seulement d'un lecteur à l'autre) : deux lecteurs
            // faux de la même façon ne passent pas.
            String attendu = (String) pourLeLecteur.get(k)[3];
            boolean titreAttendu = attendu == null || attendu.equals(titre);
            titresAttendus += attendu != null && titreAttendu ? 1 : 0;
            boolean memeMotif = lecteur || porte || i.genre().equals("refus") && (motif == Hote.CONNEXION_FORME
                    ? i.motif() == 3 || i.motif() == 4 : i.motif() == motif);
            boolean bon = lecteur == porte && lecteur == (Boolean) pourLeLecteur.get(k)[1] && memeTitre && memeMotif
                    && titreAttendu && regle;
            memes += lecteur == porte ? 1 : 0;
            refusDesDeux += !lecteur && !porte ? 1 : 0;
            memesMotifs += !lecteur && !porte && memeMotif ? 1 : 0;
            ecarts += bon ? 0 : 1;
            vus.append(" ; ").append(pourLeLecteur.get(k)[2]).append(" : ").append(lecteur ? "admis" : "motif " + motif)
                    .append(" / ").append(porte ? nonEcrit ? "admis, non ecrit (13)" : "admis" : i.genre() + (i.genre().equals("refus") ? " " + i.motif() : ""))
                    .append(titreAttendu ? "" : " (TITRE AUTRE QUE CELUI ATTENDU)").append(bon ? "" : " (ECART)");
        }
        long apres = compteNotes(adm);
        ligne(ecarts == 0 && memes == pourLeLecteur.size() && apres == avant, "HC12", "deux lecteurs", pourLeLecteur.size()
                + " vecteurs (lecteur de connexion / porte du module de POST /notes), le meme verdict pour " + memes
                + " ; refuses des deux : " + refusDesDeux + ", le meme motif pour " + memesMotifs + " (12 du"
                + " lecteur pour 3 ou 4 du sas)) : le titre attendu pour " + titresAttendus + " ; admis du module, mais non"
                + " ecrits par l'hote (motif 13) : " + nonEcrits + " ; notes : "
                + avant + " avant, " + apres + " apres" + vus);
    }

    // ------------------------------------------------------------------ outils : les appels

    private static Hote.Issue ecrire(Hote h, String route, UUID qui, String json) {
        return h.ecrireSousUneIdentiteDEssai(route, qui, json.getBytes(StandardCharsets.UTF_8));
    }

    private static String corpsDeNote(String titre) {
        return "{\"title\":\"" + titre + "\",\"body\":\"\",\"public\":false}";
    }

    private static UUID cle(Hote.Issue i) {
        if (i == null || !"rend".equals(i.genre()) || i.valeurs() == null || i.valeurs().length != 2) {
            return null;
        }
        return new UUID(i.valeurs()[0], i.valeurs()[1]);
    }

    private static Thread enFond(Hote h, String route, UUID qui, String json, AtomicReference<Hote.Issue> issue) {
        Thread t = new Thread(() -> issue.set(ecrire(h, route, qui, json)), "essai-ecriture");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static Set<String> ids(Hote.Issue i) {
        Set<String> s = new TreeSet<>();
        if (i != null && i.lignes() != null) {
            for (List<String> l : i.lignes()) {
                s.add(l.get(0));
            }
        }
        return s;
    }

    /** Les clés de la table que le rôle WEB lit sous cette identité, à la main (SET LOCAL, puis ROLLBACK). */
    private static Set<String> idsDirects(UUID qui, String table) throws SQLException {
        Set<String> s = new TreeSet<>();
        try (Connection c = DriverManager.getConnection(urlDeLHote(WEB, BASE))) {
            c.setAutoCommit(false);
            try {
                poser(c, qui);
                try (Statement st = c.createStatement(); ResultSet r = st.executeQuery("SELECT \"id\" FROM \"public\".\""
                        + table + "\"")) {
                    while (r.next()) {
                        s.add(String.valueOf(r.getObject(1, UUID.class)));
                    }
                }
            } finally {
                c.rollback();
            }
        }
        return s;
    }

    /**
     * Le même ordre, lancé à la main : rôle WEB, une transaction, app.user_id posé LOCAL, l'ordre avec ses valeurs liées,
     * puis ROLLBACK. Rend « 00000 n » (n lignes touchées) ou le SQLSTATE du refus.
     */
    private static String direct(UUID qui, String ordre, Object... valeurs) throws SQLException {
        try (Connection c = DriverManager.getConnection(urlDeLHote(WEB, BASE))) {
            c.setAutoCommit(false);
            try {
                poser(c, qui);
                try (PreparedStatement p = c.prepareStatement(ordre)) {
                    for (int k = 0; k < valeurs.length; k++) {
                        p.setObject(k + 1, valeurs[k]);
                    }
                    return "00000 " + p.executeUpdate();
                } catch (SQLException e) {
                    return e.getSQLState();
                }
            } finally {
                c.rollback();
            }
        }
    }

    private static void poser(Connection c, UUID qui) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT pg_catalog.set_config('app.user_id', ?, true)")) {
            p.setString(1, qui.toString());
            try (ResultSet r = p.executeQuery()) {
                r.next();
            }
        }
    }

    // ------------------------------------------------------------------ outils : la base

    private static String url(String role, String base) {
        return "jdbc:postgresql://127.0.0.1:" + port + "/" + base + "?user=" + role
                + "&sslmode=disable&ApplicationName=EssaisEcriture";
    }

    /** l'empreinte d'un mot de passe d'essai, faite par l'hôte, au plancher des itérations (rapide). */
    private static String empreinte(String motDePasse) {
        return new Empreintes(Empreintes.PLANCHER).hacher(motDePasse.getBytes(StandardCharsets.UTF_8));
    }

    private static String urlDeLHote(String role, String base) {
        return url(role, base) + "&options=-c%20search_path%3Dpg_catalog%2Cpg_temp";
    }

    /** Une connexion pour l'hôte, suivie pour liberer. */
    private static Connection connexion(String role, String base) throws SQLException {
        Connection c = DriverManager.getConnection(urlDeLHote(role, base));
        OUVERTES.add(c);
        connexionsOuvertes++;
        return c;
    }

    /** Ferme les connexions d'essai ouvertes jusqu'ici, et celles que des hôtes ont ouvertes eux-mêmes. */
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

    private static long compteNotes(Connection adm) throws SQLException {
        return nombre(adm, "SELECT pg_catalog.count(*) FROM \"public\".\"Note\"");
    }

    /** Le nombre de notes de ce titre, vu par le superutilisateur (qui passe outre les règles). */
    private static long titres(Connection adm, String titre) throws SQLException {
        try (PreparedStatement p = adm.prepareStatement("SELECT pg_catalog.count(*) FROM \"public\".\"Note\" WHERE"
                + " \"title\" = ?")) {
            p.setString(1, titre);
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? r.getLong(1) : -1;
            }
        }
    }

    /** La note de cette clé, vue par le superutilisateur : « auteur|titre|corps|public », ou null. */
    private static String ligneDeNote(Connection adm, UUID id) throws SQLException {
        try (PreparedStatement p = adm.prepareStatement("SELECT \"author\", \"title\", \"body\", \"public\" FROM"
                + " \"public\".\"Note\" WHERE \"id\" = ?")) {
            p.setObject(1, id);
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? r.getObject(1, UUID.class) + "|" + r.getString(2) + "|" + r.getString(3) + "|"
                        + r.getBoolean(4) : null;
            }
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

    /** Une connexion du superutilisateur qui tient Note sous ACCESS EXCLUSIVE, jusqu'à son rollback. */
    private static Connection verrouiller() throws SQLException {
        Connection v = DriverManager.getConnection(url("postgres", BASE));
        OUVERTES.add(v);
        connexionsOuvertes++;
        v.setAutoCommit(false);
        executer(v, "LOCK TABLE \"public\".\"Note\" IN ACCESS EXCLUSIVE MODE");
        return v;
    }

    private static void lever(Connection verrou) throws SQLException {
        verrou.rollback();
        verrou.close();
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

    /**
     * Attend (3 s au plus) que la transaction de la connexion de pid ait écrit puis rendu la main au module : un numéro
     * de transaction lui est donné (backend_xid) à sa première écriture, jamais avant (les contrôles de l'hôte ne font
     * que lire) ; et la connexion reste « idle in transaction » 200 ms de suite, le même instant de changement d'état
     * (state_change) : l'hôte a fini l'INSERT et ses deux contrôles, le module boucle.
     */
    private static boolean attendreUneEcriture(Connection adm, int pid) throws SQLException, InterruptedException {
        long fin = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        String vu = null;
        while (System.nanoTime() < fin) {
            String s = texte(adm, "SELECT state_change::pg_catalog.text FROM pg_catalog.pg_stat_activity WHERE pid = "
                    + pid + " AND backend_xid IS NOT NULL AND state = 'idle in transaction'");
            if (s != null && s.equals(vu)) {
                return true;
            }
            vu = s;
            Thread.sleep(s == null ? 20 : 200);
        }
        return false;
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

    private static long jusquAZero(Connection adm, String requete) throws Exception {
        long n = nombre(adm, requete);
        for (int k = 0; k < 40 && n != 0; k++) {
            Thread.sleep(50);
            n = nombre(adm, requete);
        }
        return n;
    }

    /** Rien de l'intérieur dans ce que l'hôte dit : ni classe Java, ni pilote, ni état ou texte du serveur. */
    private static boolean sansTrace(Hote.Issue i) {
        String d = i.dire();
        for (String x : new String[] {"Exception", "org.postgresql", "SQLSTATE", "FATAL", "ERROR", "terminating", "57P",
            "08006", "42501", "23503", ".java", "violates", "policy"}) {
            if (d.contains(x)) {
                return false;
            }
        }
        return true;
    }

    private static String montre(String v) {
        return v == null ? "null" : "'" + v + "'";
    }

    /** Le texte que pgjdbc envoie pour une requête préparée : chaque `?` devient $1, $2... dans l'ordre. */
    private static String numerote(String sql) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (char c : sql.toCharArray()) {
            if (c == '?') {
                sb.append('$').append(++n);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ outils : les modules

    private static Hote charger(Path d, long tempsMax) throws Hote.Refuse {
        return Hote.chargerPourLeBanc(d, new Hote.Options(tempsMax, null, null));
    }

    private static String lire(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String manifeste(Path d) throws IOException {
        return Files.readString(d.resolve("manifeste.txt"), StandardCharsets.US_ASCII);
    }

    /** L'indice de la fonction importée hote.&lt;nom&gt; : l'ordre des lignes import du manifeste, celui du module. */
    private static int indiceDeLImport(Path d, String nom) throws IOException {
        int k = 0;
        for (String l : manifeste(d).split("\n")) {
            if (l.startsWith("import\t")) {
                if (l.startsWith("import\thote\t" + nom + "\t")) {
                    return k;
                }
                k++;
            }
        }
        return -1;
    }

    /**
     * La position des 8 octets qui suivent l'appel de l'import d'indice `importe` (call, puis local.set, local.set,
     * local.get, local.get : la clé rendue gardée puis rendue), s'il est à une seule place du module ; -1 sinon.
     */
    private static int apresLAppel(byte[] w, int importe) {
        int trouve = -1;
        int n = 0;
        for (int k = 0; k + 10 <= w.length; k++) {
            if (w[k] == 0x10 && w[k + 1] == importe && w[k + 2] == 0x21 && w[k + 4] == 0x21 && w[k + 6] == 0x20
                    && w[k + 8] == 0x20) {
                trouve = k + 2;
                n++;
            }
        }
        return n == 1 ? trouve : -1;
    }

    private static byte[] remplacerA(byte[] w, int position, byte[] octets) {
        byte[] r = w.clone();
        System.arraycopy(octets, 0, r, position, octets.length);
        return r;
    }

    /** Un dossier de module : ces octets, le manifeste du module compilé (son empreinte changée), son schema.sql. */
    private static Path modifie(String id, Path compile, byte[] wasm) throws IOException {
        Path d = travail.resolve(id);
        Files.createDirectories(d);
        Files.write(d.resolve("module.wasm"), wasm);
        String m = manifeste(compile).replaceFirst("\nempreinte\tmodule\\.wasm\t[0-9a-f]{64}\n",
                "\nempreinte\tmodule.wasm\t" + sha256(wasm) + "\n");
        Files.write(d.resolve("manifeste.txt"), m.getBytes(StandardCharsets.US_ASCII));
        Files.copy(compile.resolve("schema.sql"), d.resolve("schema.sql"), StandardCopyOption.REPLACE_EXISTING);
        return d;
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

    // ------------------------------------------------------------------ outils : des connexions d'essai

    /** La valeur d'un appel transmis tel quel à l'objet du pilote (voir relayer). */
    private static final Object TRANSMETTRE = new Object();

    /** Ce que répond un objet du pilote enveloppé (relayer) : une valeur, ou TRANSMETTRE. */
    private interface Reponse {
        Object repondre(Method m, Object[] a) throws Throwable;
    }

    /** Un objet du pilote enveloppé : `f` répond à un appel, ou rend TRANSMETTRE pour le passer à l'objet vrai. */
    @SuppressWarnings("unchecked")
    private static <T> T relayer(Class<T> type, T vrai, Reponse f) {
        return (T) Proxy.newProxyInstance(EssaisEcriture.class.getClassLoader(), new Class<?>[] {type}, (proxy, m, a) -> {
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

    /** Attend jusqu'à `limite` (System.nanoTime) sans s'arrêter à une interruption du fil, qu'il remet ensuite. */
    private static void attendreSansInterruption(long limite) {
        boolean interrompu = false;
        long reste;
        while ((reste = limite - System.nanoTime()) > 0) {
            try {
                TimeUnit.NANOSECONDS.sleep(reste);
            } catch (InterruptedException e) {
                interrompu = true;
            }
        }
        if (interrompu) {
            Thread.currentThread().interrupt();
        }
    }

    /** La coupure du fil de garde (Attentes.garder), qu'un essai ignore pour jouer la barrière d'après. */
    private static boolean parLaGarde(Method m) {
        return m.getName().equals("abort") && Thread.currentThread().getName().equals("hote-garde");
    }

    private static boolean appel(Method m, Object[] a, String nom, Object premier) {
        return m.getName().equals(nom) && (premier == null ? a == null || a.length == 0 : a != null && a.length == 1
                && premier.equals(a[0]));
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
            return (Connection) Proxy.newProxyInstance(EssaisEcriture.class.getClassLoader(),
                    new Class<?>[] {Connection.class}, this);
        }
    }
}
