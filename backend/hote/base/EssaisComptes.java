import java.io.ByteArrayOutputStream;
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
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lancés par hote\base\base.ps1, après l'installation, par la commande documentée (`psql -v ON_ERROR_STOP=1 -f
 * schema.sql`), du schéma que le compilateur écrit pour exemples\base\notes-badge.lg, rôle applicatif dv_bdg_app
 * (le rôle du badge : dv_bdg_app_badge).
 *
 * BD50 est un essai du compilateur (TestsBadge).
 *
 * Usage : java -cp &lt;classes&gt;;&lt;jar d'Endive&gt;;&lt;pilote pgjdbc&gt; EssaisComptes &lt;racine&gt; &lt;travail&gt;
 * &lt;port&gt; &lt;module notes-badge&gt;.
 * Code de retour : 0 si aucune ligne n'est ECHOUE, 1 sinon, 2 si les essais ne peuvent pas tourner.
 */
public final class EssaisComptes {

    private EssaisComptes() {
    }

    private static final String APP = "dv_bdg_app";
    private static final String BADGE = "dv_bdg_app_badge";
    private static final String WEB = "dv_bdg_web";
    private static final String CLE = "dv_bdg_cle";
    private static final String DEUX = "dv_bdg_deux";
    private static final String BASE = "dv_badge";
    private static final long TEMPS = 5000;
    private static final String MDP_A = "un mot de passe A assez long";
    private static final String MDP_B = "le mot de passe de B, 2026";
    private static final String COURT = "court";
    private static final String POLITIQUE = "ALTER POLICY \"badge$1\" ON \"public\".\"User\" USING (\"email\""
            + " = NULLIF(pg_catalog.current_setting('app.courriel', true), ''))";

    private static int reussis;
    private static int echoues;
    private static int nonVerifies;
    private static int port;
    private static Path module;
    private static Path travail;
    private static final List<String> MESSAGES = new ArrayList<>();
    private static final List<Hote> HOTES = new ArrayList<>();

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

    public static void main(String[] args) {
        if (args.length != 4) {
            System.out.println("ECHEC : il faut quatre arguments : la racine du projet, le dossier de travail, le port de"
                    + " la base jetable, le dossier de la sortie compilee de notes-badge.");
            System.exit(2);
        }
        port = Integer.parseInt(args[2]);
        module = Path.of(args[3]).toAbsolutePath().normalize();
        travail = Path.of(args[1]).toAbsolutePath().normalize();
        System.out.println("Comptes sur la base jetable 127.0.0.1:" + port + " (base " + BASE + ", roles dv_bdg_*),"
                + " Java " + System.getProperty("java.version") + ", hote minimal, temps maximal " + TEMPS + " ms");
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
            jouer(adm);
        } catch (Exception e) {
            ligne(false, "BD/X", "banc", "essai interrompu : " + e.getClass().getSimpleName() + " : " + e.getMessage());
        } finally {
            for (Hote h : HOTES) {
                h.fermerLaBase();
            }
            try {
                adm.close();
            } catch (SQLException e) {
                // Rien : base.ps1 supprime la base et les rôles.
            }
        }
        System.out.println();
        System.out.println("Comptes : " + reussis + " REUSSI, " + echoues + " ECHOUE, " + nonVerifies + " NON VERIFIE.");
        System.exit(echoues == 0 ? 0 : 1);
    }

    private static String url(String role) {
        return "jdbc:postgresql://127.0.0.1:" + port + "/" + BASE + "?user=" + role
                + "&sslmode=disable&ApplicationName=EssaisComptes";
    }

    private static Base.Configuration configuration(String role) {
        return Jetable.configuration(port, BASE, role);
    }

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static void executer(Connection adm, String... sql) throws SQLException {
        try (Statement s = adm.createStatement()) {
            for (String x : sql) {
                s.execute(x);
            }
        }
    }

    private static Hote charger() throws Hote.Refuse {
        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, null));
        HOTES.add(h);
        return h;
    }

    /** Un hôte chargé, ses deux connexions ouvertes (l'applicative par WEB, celle du badge par CLE). */
    private static Hote chargerEtOuvrir() throws Hote.Refuse {
        Hote h = charger();
        h.ouvrirLaBase(configuration(WEB));
        h.ouvrirLeBadge(configuration(CLE));
        return h;
    }

    /** Une issue du badge, son message et son texte gardés pour BD52. */
    private static Hote.IssueDuBadge garder(Hote.IssueDuBadge i) {
        MESSAGES.add(i.message());
        MESSAGES.add(i.toString());
        return i;
    }

    /** Le refus d'un démarrage, son message gardé pour BD52 ; null s'il n'y a pas de refus. */
    private static String refusDe(Demarrage d) {
        try {
            d.jouer();
            return null;
        } catch (Hote.Refuse e) {
            MESSAGES.add(e.getMessage());
            return e.getMessage();
        }
    }

    private interface Demarrage {
        void jouer() throws Hote.Refuse;
    }

    /** La ligne de User de cette adresse, lue par le superutilisateur : { id, empreinte }, ou null. */
    private static Object[] ligneDe(Connection adm, String adresse) throws SQLException {
        try (PreparedStatement p = adm.prepareStatement("SELECT \"id\", \"password\" FROM \"public\".\"User\""
                + " WHERE \"email\" = ?")) {
            p.setString(1, adresse);
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? new Object[] {r.getObject(1, UUID.class), r.getString(2)} : null;
            }
        }
    }

    private static long compte(Connection adm, String adresse) throws SQLException {
        try (PreparedStatement p = adm.prepareStatement("SELECT pg_catalog.count(*) FROM \"public\".\"User\""
                + " WHERE \"email\" = ?")) {
            p.setString(1, adresse);
            try (ResultSet r = p.executeQuery()) {
                r.next();
                return r.getLong(1);
            }
        }
    }

    private static void poserLEmpreinte(Connection adm, UUID id, String empreinte) throws SQLException {
        try (PreparedStatement p = adm.prepareStatement("UPDATE \"public\".\"User\" SET \"password\" = ? WHERE \"id\" = ?")) {
            p.setString(1, empreinte);
            p.setObject(2, id);
            p.executeUpdate();
        }
    }

    private static String etat(Connection c, String sql) {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
            return "00000";
        } catch (SQLException e) {
            return String.valueOf(e.getSQLState());
        }
    }

    /** La commande locale, la saisie donnée : { code, sortie et erreurs }. */
    private static Object[] commande(String[] args, Hote.Saisie saisie) {
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        ByteArrayOutputStream erreurs = new ByteArrayOutputStream();
        int code;
        try (PrintStream o = new PrintStream(sortie, true, StandardCharsets.UTF_8);
                PrintStream x = new PrintStream(erreurs, true, StandardCharsets.UTF_8)) {
            code = Hote.executer(args, saisie, o, x);
        }
        String dit = sortie.toString(StandardCharsets.UTF_8) + erreurs.toString(StandardCharsets.UTF_8);
        MESSAGES.add(dit);
        return new Object[] {code, dit};
    }

    /**
     * Une saisie d'essai : `masquee` comme une console attachée à un terminal (vrai) ou un tube (faux), et ces textes
     * « tapés », un par invite ; null, ou plus de texte : la saisie est interrompue.
     */
    private static Hote.Saisie saisie(boolean masquee, String... tapes) {
        return new Hote.Saisie() {
            private int k;

            @Override
            public boolean masquee() {
                return masquee;
            }

            @Override
            public char[] lire(String invite) {
                String t = k < tapes.length ? tapes[k] : null;
                k++;
                return t == null ? null : t.toCharArray();
            }
        };
    }

    /** L'empreinte du manifeste du module, celle que le rapport imprime. */
    private static String empreinteDuManifeste() {
        try {
            return Hote.sha256(Files.readAllBytes(module.resolve("manifeste.txt")));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("manifeste.txt illisible");
        }
    }

    private static String[] commandeDeCompte(String adresse) {
        return Jetable.avec("compte", module.toString(), adresse, "--port", String.valueOf(port), "--base", BASE,
            "--role", CLE, "--empreinte-du-manifeste", empreinteDuManifeste());
    }

    /** Joue une instruction dans la transaction ouverte de c, sous un point de reprise : `00000:<lignes>`, ou le SQLSTATE. */
    private static String essai(Connection c, String sql) throws SQLException {
        java.sql.Savepoint s = c.setSavepoint();
        try (Statement x = c.createStatement()) {
            x.execute(sql);
            int n = x.getUpdateCount();
            c.releaseSavepoint(s);
            return "00000:" + n;
        } catch (SQLException e) {
            c.rollback(s);
            return String.valueOf(e.getSQLState());
        }
    }

    /** Pose `app.user_id` ou `app.courriel` (nom), LOCAL, dans la transaction ouverte de c. */
    private static void poser(Connection c, String nom, String valeur) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT pg_catalog.set_config(?, ?, true)")) {
            p.setString(1, nom);
            p.setString(2, valeur);
            try (ResultSet r = p.executeQuery()) {
                r.next();
            }
        }
    }

    private static void jouer(Connection adm) throws Exception {
        executer(adm, "CREATE ROLE " + WEB + " LOGIN", "GRANT " + APP + " TO " + WEB, "CREATE ROLE " + CLE + " LOGIN",
                "GRANT " + BADGE + " TO " + CLE, "CREATE ROLE " + DEUX + " LOGIN", "GRANT " + APP + " TO " + DEUX,
                "GRANT " + BADGE + " TO " + DEUX, Jetable.ARMER);
        manifeste();
        limiteur();
        adresses();
        accesseurs();
        Hote h = charger();
        demarrage(h);
        UUID alice = comptes(adm, h);
        UUID bob = commandeLocale(adm);
        unicite(adm, h);
        connexions(h, alice, bob);
        roleDuBadge(adm, alice);
        applicationSansEmpreinte(adm, alice);
        rehachage(adm, h, alice);
        refusDeBasePuisValider(adm, alice);
        abimee(adm, h, alice);
        revocation(alice, bob);
        limiteEnVrai();
        controlesDeChaqueAppel(adm, h, alice);
        refusDuDemarrage(adm);
        autreColonne();
        secrets();
    }

    // ------------------------------------------------------------------ BD51 : la ligne badge du manifeste

    private static void manifeste() throws Exception {
        String m = Files.readString(module.resolve("manifeste.txt"), StandardCharsets.US_ASCII);
        Hote.Manifeste lu = Hote.lireLeManifeste(m.getBytes(StandardCharsets.US_ASCII));
        Hote.Badge x = lu.badge();
        ligne(x != null && x.table().equals("User") && x.cle().equals("id") && x.login().equals("email")
                && x.secret().equals("password") && x.min() == 15 && x.max() == 200 && x.session() == 43_200_000L
                && x.inactivite() == 900_000L && x.essais() == 5 && x.fenetre() == 60_000L && x.role().equals(BADGE)
                && APP.equals(lu.role()), "BD51", "manifeste", "le manifeste de notes-badge (format 2) se lit : ligne badge"
                + " User, id, email, password, Text<15..200>, 12 h, 15 min, 5 essais par minute, role " + BADGE);
        String ligne = "badge\tUser\tid\temail\tpassword\tText<15..200>\t43200000\t900000\t5\t60000\t" + BADGE + "\n";
        String[][] cas = {
            {"un autre role du badge", ligne.replace(BADGE, "autre_badge"), "n'est pas le role applicatif suivi de _badge"},
            {"une session de 24 h et 1 ms", ligne.replace("43200000", "86400001"), "hors des bornes du compilateur"},
            {"une fenetre d'une seconde", ligne.replace("\t60000\t", "\t1000\t"), "hors des bornes du compilateur"},
            {"21 essais", ligne.replace("\t5\t", "\t21\t"), "hors des bornes du compilateur"},
            {"la table Note", ligne.replace("badge\tUser", "badge\tNote"), "ne l'ecrit que sur User"},
            {"un mot de passe de 201 caracteres", ligne.replace("Text<15..200>", "Text<15..201>"), "de 1 a 200 caracteres"},
            {"la cle et le secret confondus", ligne.replace("\tpassword\t", "\tid\t"), "trois colonnes distinctes"},
        };
        int bons = 0;
        List<String> fautes = new ArrayList<>();
        for (String[] c : cas) {
            try {
                Hote.lireLeManifeste(m.replace(ligne, c[1]).getBytes(StandardCharsets.US_ASCII));
                fautes.add(c[0] + " : accepte");
            } catch (Hote.Refuse e) {
                if (e.getMessage().contains(c[2])) {
                    bons++;
                } else {
                    fautes.add(c[0] + " : " + e.getMessage());
                }
            }
        }
        ligne(m.contains(ligne) && bons == cas.length, "BD51", "manifeste", bons + " lignes badge hors de la forme du"
                + " compilateur refusees sur " + cas.length + " (role, session, fenetre, essais, table, bornes, colonnes)"
                + (fautes.isEmpty() ? "" : " ; FAUTES : " + fautes));
    }

    // ------------------------------------------------------------------ BD47 : le limiteur, seul

    private static void limiteur() {
        AtomicLong t = new AtomicLong(1_000_000L);
        Hote.Limiteur l = new Hote.Limiteur(t::get, 5, 30, 60_000L);
        boolean cinq = true;
        for (int k = 0; k < 5; k++) {
            cinq &= l.essayer("a");
        }
        boolean sixieme = l.essayer("a");
        boolean autre = l.essayer("b");
        t.addAndGet(59_999L);
        boolean avant = l.essayer("a");
        t.addAndGet(1L);
        boolean apres = l.essayer("a");
        // La fenêtre passée, b n'est plus suivie : a seule l'est.
        boolean une = l.suivies() == 1;
        Hote.Limiteur g = new Hote.Limiteur(t::get, 5, 3, 60_000L);
        boolean tous = g.essayer("x") && g.essayer("y") && g.essayer("z");
        boolean quatrieme = g.essayer("w");
        ligne(cinq && !sixieme && autre && !avant && apres && une && tous && !quatrieme, "BD47", "limiteur", "le"
                + " limiteur seul, horloge du banc : 5 essais d'une adresse admis, le 6e refuse, une autre adresse admise ;"
                + " 59 999 ms plus tard encore refuse, 60 000 ms plus tard admis (et une adresse dont la fenetre est"
                + " passee n'est plus suivie) ; au plafond en tout (3 ici, 30 dans l'hote), le 4e essai refuse quelle que"
                + " soit l'adresse");
    }

    // ------------------------------------------------------------------ BD53 : la forme d'une adresse

    private static void adresses() {
        Object[][] cas = {
            {b("Ab@Exemple.FR"), "ab@exemple.fr"},
            {b("I@x.tr"), "i@x.tr"},
            {b("\u0130@x.tr"), null},
            {b("a@"), null},
            {b("@ab"), null},
            {b("a\u0000b@c"), null},
            {b("a\tb@c"), null},
            {b("a\u007Fb@c"), null},
            // tout ce qui n'est pas en ASCII imprimable est refusé (BD89 les essaie tous), un domaine vide aussi.
            {b("ab@"), null},
            {b("a b@c"), null},
            {b("a\u0080b@c"), null},
            {b("a\u0085b@c"), null},
            {b("a\u009Fb@c"), null},
            {b("a\u00A0b@c"), null},
            {new byte[] {'a', (byte) 0xC3, '(', '@', 'b'}, null},
            {b("a".repeat(250) + "@b.c"), "a".repeat(250) + "@b.c"},
            {b("a".repeat(251) + "@b.c"), null},
            {null, null},
        };
        int bons = 0;
        for (Object[] c : cas) {
            String r = Hote.adresse((byte[]) c[0]);
            if (r == null ? c[1] == null : r.equals(c[1])) {
                bons++;
            }
        }
        ligne(bons == cas.length, "BD53", "adresse", bons + " formes sur " + cas.length + " : les lettres A a Z seules en"
                + " minuscules, 3 a 254 caracteres, un @ apres le premier, un domaine non vide, rien hors de l'ASCII"
                + " imprimable ; null refuse");
    }

    // ------------------------------------------------------------------ BD55 : les accesseurs du banc

    private static void accesseurs() throws Hote.Refuse {
        Hote public_ = Hote.charger(module, new Hote.Options(TEMPS, null, null));
        HOTES.add(public_);
        public_.ouvrirLeBadge(configuration(CLE));
        boolean rien = public_.sessions() == null && public_.empreintes() == null && public_.limiteur() == null
                && public_.baseDuBadge() == null && public_.quota() == null;
        Hote banc = chargerEtOuvrir();
        boolean tout = banc.sessions() != null && banc.empreintes() != null && banc.limiteur() != null
                && banc.baseDuBadge() != null && banc.quota() != null;
        ligne(rien && tout && !public_.chargePourLeBanc(), "BD55", "banc", "sur un hote charge par Hote.charger (celui du"
                + " serveur et de la ligne de commande), la connexion du badge ouverte : sessions(), empreintes(),"
                + " limiteur(), baseDuBadge() et quota() rendent null (personne ne peut y fabriquer"
                + " une session ni vider le quota) ; sur un hote charge pour le banc, les cinq sont la");
    }

    // ------------------------------------------------------------------ BD48 : les deux connexions restent disjointes

    private static void demarrage(Hote h) {
        String a = refusDe(() -> h.ouvrirLaBase(configuration(DEUX)));
        String b = refusDe(() -> h.ouvrirLeBadge(configuration(WEB)));
        String c = refusDe(() -> h.ouvrirLeBadge(configuration(DEUX)));
        String d = refusDe(() -> h.ouvrirLaBase(configuration(WEB)));
        String e = refusDe(() -> h.ouvrirLeBadge(configuration(CLE)));
        ligne(a != null && a.contains("membre du role du badge") && b != null
                && b.contains("n'a pas les droits du role du badge") && c != null && c.contains("d'autres droits que SELECT")
                && d == null && e == null && h.base() != null && h.baseDuBadge() != null, "BD48", "demarrage",
                "connexion applicative par " + DEUX + " (membre des deux roles) refusee ; connexion du badge par " + WEB
                + " (sans le role du badge) refusee ; par " + DEUX + " refusee (ses droits ne sont pas exactement ceux du"
                + " role du badge) ; par " + WEB + " et " + CLE + " acceptees" + (a == null || d != null || e != null
                ? " ; vu : " + a + " / " + d + " / " + e : ""));
    }

    // ------------------------------------------------------------------ BD49 : créer un compte

    private static UUID comptes(Connection adm, Hote h) throws Exception {
        Hote.IssueDuBadge c = garder(h.creerUnCompte(b("Alice@Exemple.TEST"), b(MDP_A)));
        Object[] l = ligneDe(adm, "alice@exemple.test");
        Empreintes e = new Empreintes();
        String stocke = l == null ? "" : (String) l[1];
        boolean bon = c.genre().equals("cree") && l != null && l[0].equals(c.identite()) && c.identite().version() == 4
                && stocke.startsWith("pbkdf2-sha256$600000$") && Empreintes.lire(stocke) != null
                && !stocke.contains(MDP_A) && e.verifier(b(MDP_A), stocke) == Empreintes.Verdict.BON;
        ligne(bon, "BD49", "compte", "creerUnCompte : une identite v4 tiree par l'hote, l'adresse ecrite en minuscules,"
                + " l'empreinte pbkdf2-sha256$600000$... faite par l'hote (elle verifie le mot de passe, elle ne le"
                + " contient pas), par la connexion du badge, sous la politique de la creation");
        Hote.IssueDuBadge f = garder(h.creerUnCompte(b("dora@exemple.test"), b(COURT)));
        Hote.IssueDuBadge g = garder(h.creerUnCompte(b("pas une adresse"), b(MDP_A)));
        ligne(f.genre().equals("refusee") && g.genre().equals("refusee") && f.cause() == Hote.CAUSE_FORME
                && g.cause() == Hote.CAUSE_FORME && compte(adm, "dora@exemple.test") == 0, "BD49", "compte", "un mot de"
                + " passe hors des bornes du source (15 a 200), une adresse hors de sa forme : refuses avant la base");
        return c.identite();
    }

    private static UUID commandeLocale(Connection adm) throws Exception {
        Object[] r = commande(commandeDeCompte("Bob@exemple.test"), saisie(true, MDP_B, MDP_B));
        String dit = (String) r[1];
        Object[] lb = ligneDe(adm, "bob@exemple.test");
        ligne((int) r[0] == 0 && dit.startsWith("COMPTE CREE : ") && lb != null && dit.contains(lb[0].toString())
                && new Empreintes().verifier(b(MDP_B), (String) lb[1]) == Empreintes.Verdict.BON
                && !dit.contains("exemple"), "BD49", "commande", "Hote compte <dossier> <adresse> --port --base --role"
                + " --empreinte-du-manifeste : le mot de passe tape deux fois (une saisie d'essai qui tient lieu de"
                + " console), le compte cree ; la sortie ne dit que l'identite (ni l'adresse ni le mot de passe) ; code "
                + r[0]);
        commandeRefusee(adm);
        Object[] deux = commande(commandeDeCompte("BOB@exemple.test"), saisie(true, MDP_A, MDP_A));
        String dit2 = (String) deux[1];
        ligne((int) deux[0] == 1 && dit2.startsWith("REFUSE : la base refuse le compte : l'adresse a deja un compte")
                && !dit2.toLowerCase(Locale.ROOT).contains("bob@") && compte(adm, "bob@exemple.test") == 1, "BD49",
                "commande", "la meme adresse en majuscules, par la commande : refusee (code 1), et l'operateur le voit"
                + " (deja un compte, ou une contrainte), sans que la sortie cite l'adresse ; une seule ligne");
        String[] enArgument = {"compte", module.toString(), "carole@exemple.test", MDP_B, "--port", String.valueOf(port),
            "--base", BASE, "--role", CLE, "--empreinte-du-manifeste", empreinteDuManifeste()};
        String[] enOption = {"compte", module.toString(), "carole@exemple.test", "--mot-de-passe", MDP_B};
        Object[] c1 = commande(enArgument, saisie(true));
        Object[] c2 = commande(enOption, saisie(true));
        String refus = (String) c1[1] + c2[1];
        ligne((int) c1[0] == 2 && (int) c2[0] == 2 && refus.contains("ne se donne jamais en argument")
                && refus.contains("option inconnue") && !refus.contains(MDP_B) && compte(adm, "carole@exemple.test") == 0,
                "BD49", "commande", "un mot de passe en argument, ou en option, est refuse (code 2, sans le repeter), et"
                + " aucun compte n'est cree");
        return lb == null ? null : (UUID) lb[0];
    }

    private static void commandeRefusee(Connection adm) throws SQLException {
        String a = "carole@exemple.test";
        String[] sans = {"compte", module.toString(), a, "--port", String.valueOf(port), "--base", BASE, "--role", CLE};
        String[] fausse = {"compte", module.toString(), a, "--port", String.valueOf(port), "--base", BASE, "--role", CLE,
            "--empreinte-du-manifeste", "0".repeat(64)};
        Object[] e1 = commande(sans, saisie(true, MDP_B, MDP_B));
        Object[] e2 = commande(fausse, saisie(true, MDP_B, MDP_B));
        ligne((int) e1[0] == 2 && ((String) e1[1]).contains("--empreinte-du-manifeste") && (int) e2[0] == 1
                && ((String) e2[1]).startsWith("REFUSE") && compte(adm, a) == 0, "BD49", "commande", "sans"
                + " --empreinte-du-manifeste : code " + e1[0] + " ; avec une empreinte fausse : le chargement refuse, code "
                + e2[0] + " ; aucun compte");
        Object[] t = commande(commandeDeCompte(a), saisie(false, MDP_B, MDP_B));
        Object[] d = commande(commandeDeCompte(a), saisie(true, MDP_B, MDP_A));
        Object[] m = commande(commandeDeCompte(a), saisie(true, "\uFEFF" + MDP_B, "\uFEFF" + MDP_B));
        Object[] s = commande(commandeDeCompte(a), saisie(true, MDP_B + "\uD800", MDP_B + "\uD800"));
        Object[] i = commande(commandeDeCompte(a), saisie(true, MDP_B, null));
        String tout = (String) t[1] + d[1] + m[1] + s[1] + i[1];
        ligne((int) t[0] == 2 && ((String) t[1]).contains("pas une console") && (int) d[0] == 1
                && ((String) d[1]).contains("different") && (int) m[0] == 1 && ((String) m[1]).contains("U+FEFF")
                && (int) s[0] == 1 && ((String) s[1]).contains("Unicode") && (int) i[0] == 1
                && ((String) i[1]).contains("interrompue") && compte(adm, a) == 0 && !tout.contains(MDP_A)
                && !tout.contains(MDP_B), "BD49", "commande", "depuis un tube (pas une console) : code " + t[0] + " ; deux"
                + " saisies differentes, U+FEFF en tete, une moitie de paire, une saisie interrompue : code " + d[0] + ", "
                + m[0] + ", " + s[0] + ", " + i[0] + " ; aucun compte, et le mot de passe n'est jamais repete");
        nonVerifie("BD49", "commande", "la saisie dans une vraie console (Console.readPassword, sans echo, et"
                + " Console.isTerminal sur Java 22 et plus) n'est pas jouee : les essais n'ont pas de terminal ; a faire a la main, dans une console");
    }

    // ------------------------------------------------------------------ BD44 : l'unicité de l'adresse

    private static void unicite(Connection adm, Hote h) throws Exception {
        Hote.IssueDuBadge d = garder(h.creerUnCompte(b("alice@EXEMPLE.test"), b(MDP_B)));
        ligne(d.genre().equals("refusee") && d.cause() == Hote.CAUSE_INTERDIT
                && d.message().contains("deja un compte, ou une contrainte") && compte(adm, "alice@exemple.test") == 1,
                "BD44", "unicite", "un second compte de la meme adresse, en d'autres majuscules : refuse par UNIQUE, du"
                + " message d'une contrainte (l'hote ne dit pas laquelle) ; une seule ligne");
        String vu = null;
        try (PreparedStatement p = adm.prepareStatement("INSERT INTO \"public\".\"User\" (\"id\", \"email\", \"password\")"
                + " VALUES (gen_random_uuid(), ?, 'x')")) {
            p.setString(1, "alice@exemple.test");
            p.executeUpdate();
        } catch (SQLException e) {
            vu = e.getSQLState() + " " + e.getMessage();
        }
        String sousLaPolitique = null;
        try (Connection w = DriverManager.getConnection(url(CLE))) {
            w.setAutoCommit(false);
            poser(w, "app.courriel", "alice@exemple.test");
            try (PreparedStatement p = w.prepareStatement("INSERT INTO \"public\".\"User\" (\"id\", \"email\","
                    + " \"password\") VALUES (?, ?, 'x')")) {
                p.setObject(1, UUID.randomUUID());
                p.setString(2, "alice@exemple.test");
                p.executeUpdate();
            } catch (SQLException e) {
                sousLaPolitique = e.getSQLState() + " " + e.getMessage();
            }
            w.rollback();
        }
        ligne(vu != null && vu.startsWith("23505") && vu.contains("alice@exemple.test") && sousLaPolitique != null
                && sousLaPolitique.startsWith("23505") && !sousLaPolitique.contains("alice")
                && !d.message().contains("alice"), "BD44", "unicite", "rejoue (partie 2.12) : pour la cle en double"
                + " (23505), le message de la base cite l'adresse au superutilisateur, pas au role du badge soumis a la"
                + " securite par ligne (celui de la connexion qui cree les comptes) ; et l'hote ne reprend jamais le"
                + " message de la base");
    }

    // ------------------------------------------------------------------ BD40, BD41 : se connecter, se déconnecter

    private static void connexions(Hote h, UUID alice, UUID bob) {
        Hote.IssueDuBadge o = garder(h.connecter(b("ALICE@exemple.test"), b(MDP_A)));
        Sessions.Badge s = o.genre().equals("ouverte") ? h.sessions().trouver(o.ouverture().session()) : null;
        ligne(s != null && s.identite().equals(alice) && alice.equals(o.identite()) && o.cause() == Hote.CAUSE_AUCUNE,
                "BD40", "connexion", "connecter (adresse en majuscules, bon mot de passe) : une session, dont le jeton"
                + " rend l'identite du compte de A");
        long k0 = h.empreintes().calculs();
        Hote.IssueDuBadge f1 = garder(h.connecter(b("alice@exemple.test"), b("un autre mot de passe")));
        long k1 = h.empreintes().calculs();
        Hote.IssueDuBadge f2 = garder(h.connecter(b("personne@exemple.test"), b(MDP_A)));
        long k2 = h.empreintes().calculs();
        Hote.IssueDuBadge f4 = garder(h.connecter(b("bob@exemple.test"), b(MDP_A)));
        long k4 = h.empreintes().calculs();
        Hote.IssueDuBadge f3 = garder(h.connecter(b("alice@exemple.test"), b(COURT)));
        long k3 = h.empreintes().calculs();
        boolean memes = f1.genre().equals("refusee") && f2.genre().equals("refusee") && f4.genre().equals("refusee")
                && f1.message().equals(f2.message()) && f1.message().equals(f4.message()) && f1.ouverture() == null
                && f2.ouverture() == null && f4.ouverture() == null && f1.identite() == null && f2.identite() == null
                && f4.identite() == null;
        ligne(memes && k1 - k0 == 1 && k2 - k1 == 1 && k4 - k2 == 1 && bob != null, "BD41", "connexion", "mauvais mot de"
                + " passe, adresse sans compte, adresse de B avec le mot de passe de A : la meme issue, le meme message,"
                + " et un calcul de PBKDF2 chacun (l'empreinte factice pour l'adresse sans compte) : " + (k1 - k0) + ", "
                + (k2 - k1) + ", " + (k4 - k2));
        ligne(f1.cause() == Hote.CAUSE_MAUVAIS && f2.cause() == Hote.CAUSE_INCONNUE && f4.cause() == Hote.CAUSE_MAUVAIS,
                "BD41", "cause", "le numero de cause (pour le journal, jamais pour le client) : "
                + f1.cause() + ", " + f2.cause() + ", " + f4.cause());
        ligne(f3.genre().equals("refusee") && f3.message().equals(f1.message()) && f3.cause() == Hote.CAUSE_FORME
                && k3 == k4, "BD41", "connexion", "un mot de passe hors des bornes : la meme reponse, sans calcul ni"
                + " lecture de la base");
        // BD88, avec la base : un compte créé avec « é » en deux caractères s'ouvre avec « é » en un seul.
        Hote.IssueDuBadge n1 = garder(h.creerUnCompte(b("nfc@exemple.test"), b("un e\u0301te\u0301 assez long")));
        Hote.IssueDuBadge n2 = garder(h.connecter(b("nfc@exemple.test"), b("un \u00e9t\u00e9 assez long")));
        ligne(n1.genre().equals("cree") && n2.genre().equals("ouverte") && n1.identite().equals(n2.identite()), "BD88",
                "connexion", "le meme mot de passe tape sur deux systemes (NFD, puis NFC) : le compte s'ouvre ; "
                + n1.genre() + ", " + n2.genre());
        if (n2.ouverture() != null) {
            garder(h.deconnecter(n2.ouverture().session()));
        }
        Hote.IssueDuBadge x = garder(h.deconnecter(o.ouverture().session()));
        Hote.IssueDuBadge y = garder(h.deconnecter(o.ouverture().session()));
        ligne(x.genre().equals("fermee") && h.sessions().trouver(o.ouverture().session()) == null
                && y.genre().equals("refusee"), "BD40", "deconnexion", "deconnecter : la session fermee, son jeton"
                + " n'ouvre plus rien ; une seconde deconnexion est refusee");
    }

    // ------------------------------------------------------------------ BD42, BD43 : le rôle du badge

    private static void roleDuBadge(Connection adm, UUID alice) throws SQLException {
        String ins = "INSERT INTO \"public\".\"User\" (\"id\", \"email\", \"password\") VALUES (gen_random_uuid(), ";
        try (Connection c = DriverManager.getConnection(url(CLE))) {
            // BD43 : le rôle du badge crée un compte et refait une empreinte, sur la ligne de l'adresse posée seulement ; il n'écrit
            // ni l'adresse ni la clé d'une ligne, ne supprime rien, n'écrit aucune autre table. Dans une transaction annulée à la
            // fin.
            c.setAutoCommit(false);
            String i0 = essai(c, ins + "'x@exemple.test', 'x')");
            poser(c, "app.courriel", "x@exemple.test");
            String i1 = essai(c, ins + "'y@exemple.test', 'x')");
            String i2 = essai(c, ins + "'x@exemple.test', 'x')");
            poser(c, "app.courriel", "");
            String u0 = essai(c, "UPDATE \"public\".\"User\" SET \"password\" = 'x'");
            poser(c, "app.courriel", "bob@exemple.test");
            String u1 = essai(c, "UPDATE \"public\".\"User\" SET \"password\" = 'x' WHERE \"id\" = '" + alice + "'");
            String u2 = essai(c, "UPDATE \"public\".\"User\" SET \"password\" = 'x'");
            String u3 = essai(c, "UPDATE \"public\".\"User\" SET \"email\" = 'z@exemple.test'");
            String u4 = essai(c, "UPDATE \"public\".\"User\" SET \"id\" = gen_random_uuid()");
            String d = essai(c, "DELETE FROM \"public\".\"User\"");
            String n = essai(c, "INSERT INTO \"public\".\"Note\" (\"id\", \"author\", \"title\", \"body\", \"public\")"
                    + " VALUES (gen_random_uuid(), '" + alice + "', 't', 'b', true)");
            c.rollback();
            Object[] lb = ligneDe(adm, "bob@exemple.test");
            boolean intacte = lb != null && new Empreintes().verifier(b(MDP_B), (String) lb[1]) == Empreintes.Verdict.BON
                    && compte(adm, "x@exemple.test") == 0;
            ligne(i0.equals("42501") && i1.equals("42501") && i2.equals("00000:1") && u0.equals("00000:0")
                    && u1.equals("00000:0") && u2.equals("00000:1") && u3.equals("42501") && u4.equals("42501")
                    && d.equals("42501") && n.equals("42501") && intacte, "BD43", "role", "le role du badge (par " + CLE
                    + ", a la main) : creer une ligne sans adresse posee, ou d'une autre adresse, refuse (" + i0 + ", " + i1
                    + ") ; de l'adresse posee, une ligne (" + i2 + ") ; refaire le secret sans adresse, ou d'un autre"
                    + " compte, 0 ligne (" + u0 + ", " + u1 + ") ; de l'adresse posee, sa ligne seule (" + u2 + ") ; ecrire"
                    + " l'adresse ou la cle, supprimer, ecrire Note : refuses (" + u3 + ", " + u4 + ", " + d + ", " + n
                    + ") ; tout annule, B intact");
        }
        formeEnBase(ins);
        try (Connection c = DriverManager.getConnection(url(CLE))) {
            String l = etat(c, "SELECT \"email\" FROM \"public\".\"User\"");
            String n = etat(c, "SELECT \"id\" FROM \"public\".\"Note\"");
            c.setAutoCommit(false);
            int sans = lignes(c, null);
            int avec = lignes(c, "alice@exemple.test");
            int casse = lignes(c, "Alice@exemple.test");
            UUID vu = premier(c, "alice@exemple.test");
            c.rollback();
            ligne(sans == 0 && avec == 1 && casse == 0 && alice.equals(vu) && l.equals("42501") && n.equals("42501"),
                    "BD42", "politique", "la connexion du badge, une requete ecrite a la main : sans app.courriel, 0"
                    + " ligne ; avec l'adresse de A, la seule ligne de A (" + avec + ") ; la meme adresse en d'autres"
                    + " majuscules, 0 ligne (l'hote ramene l'adresse a sa forme avant) ; l'adresse elle-meme et la table"
                    + " Note : 42501 (" + l + ", " + n + ")");
        }
    }

    /**
     * BD90 : la base refuse elle-même (CHECK, 23514) une adresse hors de la forme de l'hôte, par le rôle du badge,
     * l'adresse posée : la politique ne l'arrête pas, la contrainte si. Tout est annulé.
     */
    private static void formeEnBase(String ins) throws SQLException {
        String[] admises = {"a@b", "a@b@c", "!#$%&'*+/=?^_`{|}~.-0\\\"(),:;<>[]@x.test"};
        String[] refusees = {"ab@", "a@b@", "@ab", "A@b.test", "a b@c.test", "a\u00e9@c.test", "ae\u0301@c.test",
            "a\u00a0b@c.test", "a\u200bb@c.test", "\u0430b@c.test", "a\tb@c.test", "a\nb@c.test", "ab@c.test\n",
            "a\u007fb@c.test", "a\u0085b@c.test"};
        List<String> fautes = new ArrayList<>();
        try (Connection c = DriverManager.getConnection(url(CLE))) {
            c.setAutoCommit(false);
            for (int k = 0; k < admises.length + refusees.length; k++) {
                boolean admise = k < admises.length;
                String a = admise ? admises[k] : refusees[k - admises.length];
                poser(c, "app.courriel", a);
                String i = essai(c, ins + "'" + a.replace("'", "''") + "', 'x')");
                if (!i.equals(admise ? "00000:1" : "23514")) {
                    fautes.add(Hote.texte(a) + " : " + i);
                }
            }
            c.rollback();
        }
        ligne(fautes.isEmpty(), "BD90", "adresse", "la contrainte de la base, sans l'hote : " + admises.length
                + " adresses admises, " + refusees.length + " refusees (23514) ; fautes : " + fautes);
    }

    private static int lignes(Connection c, String adresse) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT pg_catalog.set_config('app.courriel', ?, true)")) {
            p.setString(1, adresse == null ? "" : adresse);
            try (ResultSet r = p.executeQuery()) {
                r.next();
            }
        }
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT \"id\", \"password\" FROM"
                + " \"public\".\"User\"")) {
            int n = 0;
            while (r.next()) {
                n++;
            }
            return n;
        }
    }

    // ------------------------------------------------------------------ BD57 : l'application sans empreinte

    /**
     * BD57 : le rôle applicatif ne lit ni n'écrit l'empreinte, n'écrit pas l'adresse et ne crée aucun compte ; la
     * création passe par la connexion du badge (un hôte sans elle n'en crée pas, un hôte sans la connexion applicative
     * en crée) ; le bloc final de schema.sql, rejoué, et le démarrage de l'hôte refusent un droit d'écriture donné au
     * rôle applicatif sur User.
     */
    private static void applicationSansEmpreinte(Connection adm, UUID alice) throws Exception {
        String i;
        String s;
        String a;
        String l;
        String lu;
        try (Connection w = DriverManager.getConnection(url(WEB))) {
            w.setAutoCommit(false);
            UUID neuf = UUID.randomUUID();
            poser(w, "app.user_id", neuf.toString());
            i = essai(w, "INSERT INTO \"public\".\"User\" (\"id\", \"email\", \"password\") VALUES ('" + neuf
                    + "', 'fred@exemple.test', 'x')");
            poser(w, "app.user_id", alice.toString());
            s = essai(w, "UPDATE \"public\".\"User\" SET \"password\" = 'x' WHERE \"id\" = '" + alice + "'");
            a = essai(w, "UPDATE \"public\".\"User\" SET \"email\" = 'fred@exemple.test' WHERE \"id\" = '" + alice + "'");
            l = essai(w, "SELECT \"password\" FROM \"public\".\"User\"");
            lu = essai(w, "SELECT \"id\", \"email\" FROM \"public\".\"User\"");
            w.rollback();
        }
        ligne(i.equals("42501") && s.equals("42501") && a.equals("42501") && l.equals("42501") && lu.equals("00000:-1"),
                "BD57", "application", "le role applicatif (par " + WEB + ", a la main, sous l'identite du compte que sa"
                + " regle d'ecriture admettrait) : creer un compte, ecrire le secret ou l'adresse, lire le secret : refuses"
                + " (" + i + ", " + s + ", " + a + ", " + l + ") ; lire la cle et l'adresse passe (" + lu + ")");
        Hote seul = charger();
        seul.ouvrirLeBadge(configuration(CLE));
        Hote.IssueDuBadge f = garder(seul.creerUnCompte(b("fred@exemple.test"), b(MDP_B)));
        Hote sans = charger();
        sans.ouvrirLaBase(configuration(WEB));
        Hote.IssueDuBadge g = garder(sans.creerUnCompte(b("gil@exemple.test"), b(MDP_B)));
        // La base jetable a peu de connexions : chaque hôte de passage rend les siennes tout de suite.
        seul.fermerLaBase();
        sans.fermerLaBase();
        ligne(f.genre().equals("cree") && compte(adm, "fred@exemple.test") == 1 && g.genre().equals("base")
                && g.cause() == Hote.CAUSE_BASE && Hote.SANS_BASE_DU_BADGE.equals(g.message())
                && compte(adm, "gil@exemple.test") == 0, "BD57", "creation", "un hote dont"
                + " seule la connexion du badge est ouverte cree le compte ; un hote dont seule la connexion applicative"
                + " est ouverte n'en cree pas (" + g.genre() + " : " + g.message() + ")");
        String bloc = blocFinal();
        String base = rejouerLeBloc(adm, bloc, null);
        String ins = rejouerLeBloc(adm, bloc, "GRANT INSERT (\"id\", \"email\", \"password\") ON \"public\".\"User\" TO "
                + APP);
        String sec = rejouerLeBloc(adm, bloc, "GRANT UPDATE (\"password\") ON \"public\".\"User\" TO " + APP);
        String adr = rejouerLeBloc(adm, bloc, "GRANT UPDATE (\"email\") ON \"public\".\"User\" TO " + APP);
        String attendu = "le role applicatif peut creer un compte, ou ecrire l'identifiant ou le secret du badge";
        ligne(base == null && ins != null && ins.contains(attendu) && sec != null && sec.contains(attendu) && adr != null
                && adr.contains(attendu), "BD57", "schema", "le bloc final de schema.sql rejoue par le proprietaire (dans"
                + " une transaction annulee, " + DEUX + " retire du role applicatif) : passe tel quel" + (base == null ? ""
                : " (vu : " + base + ")") + " ; refuse INSERT sur User, UPDATE du secret, UPDATE de l'adresse donnes au"
                + " role applicatif" + (ins != null && ins.contains(attendu) ? "" : " (vu : " + ins + ")"));
        executer(adm, "GRANT UPDATE (\"password\") ON \"public\".\"User\" TO " + APP);
        String r = refusDe(() -> charger().ouvrirLaBase(configuration(WEB)));
        executer(adm, "REVOKE UPDATE (\"password\") ON \"public\".\"User\" FROM " + APP);
        executer(adm, "GRANT INSERT (\"id\") ON \"public\".\"User\" TO " + APP);
        String r2 = refusDe(() -> charger().ouvrirLaBase(configuration(WEB)));
        executer(adm, "REVOKE INSERT (\"id\") ON \"public\".\"User\" FROM " + APP);
        Hote h3 = charger();
        String r3 = refusDe(() -> h3.ouvrirLaBase(configuration(WEB)));
        h3.fermerLaBase();
        ligne(r != null && r.contains("ni lire ni ecrire le secret du badge") && r.contains("UPDATE sur User.password")
                && r2 != null && r2.contains("INSERT sur User.id") && r3 == null, "BD57", "demarrage", "UPDATE du secret,"
                + " ou INSERT de la cle, donne au role applicatif apres l'installation : sa connexion refuse de demarrer ;"
                + " le droit retire, elle demarre" + (r3 == null ? "" : " (vu : " + r3 + ")"));
    }

    /** Le bloc final de schema.sql (le dernier `DO $langage$`, celui des droits), tel que le compilateur l'écrit. */
    private static String blocFinal() throws Exception {
        String schema = Files.readString(module.resolve("schema.sql"), StandardCharsets.UTF_8);
        int debut = schema.lastIndexOf("DO $langage$");
        int fin = debut < 0 ? -1 : schema.indexOf("$langage$;", debut + 12);
        if (fin < 0 || !schema.substring(debut, fin).contains("installation annulee")) {
            throw new IllegalStateException("schema.sql : le bloc final des droits est introuvable");
        }
        return schema.substring(debut, fin + "$langage$;".length());
    }

    /**
     * Rejoue le bloc final par le propriétaire, dans une transaction annulée à la fin : DEUX retiré du rôle applicatif
     * (il est membre des deux rôles pour BD48, que le bloc refuse d'abord), puis `avant` s'il n'est pas null. Rend null
     * si le bloc passe, son message sinon.
     */
    private static String rejouerLeBloc(Connection adm, String bloc, String avant) throws SQLException {
        adm.setAutoCommit(false);
        try (Statement s = adm.createStatement()) {
            s.execute("REVOKE " + APP + " FROM " + DEUX);
            if (avant != null) {
                s.execute(avant);
            }
            s.execute(bloc);
            return null;
        } catch (SQLException e) {
            return e.getSQLState() + " " + e.getMessage();
        } finally {
            adm.rollback();
            adm.setAutoCommit(true);
        }
    }

    private static UUID premier(Connection c, String adresse) throws SQLException {
        lignes(c, adresse);
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT \"id\" FROM \"public\".\"User\"")) {
            return r.next() ? r.getObject(1, UUID.class) : null;
        }
    }

    // ------------------------------------------------------------------ BD46 : le réhachage

    private static void rehachage(Connection adm, Hote h, UUID alice) throws SQLException, Hote.Refuse {
        String faible = new Empreintes(Empreintes.PLANCHER).hacher(b(MDP_A));
        poserLEmpreinte(adm, alice, faible);
        long avant = h.rehachages();
        Hote.IssueDuBadge o = garder(h.connecter(b("alice@exemple.test"), b(MDP_A)));
        Object[] l = ligneDe(adm, "alice@exemple.test");
        String neuve = l == null ? "" : (String) l[1];
        ligne(o.genre().equals("ouverte") && h.rehachages() == avant + 1 && h.rehachagesManques() == 0
                && neuve.startsWith("pbkdf2-sha256$" + Empreintes.ITERATIONS + "$") && !neuve.equals(faible)
                && new Empreintes().verifier(b(MDP_A), neuve) == Empreintes.Verdict.BON, "BD46", "rehachage", "une"
                + " empreinte a " + Empreintes.PLANCHER + " iterations et le bon mot de passe : la connexion passe, et"
                + " l'empreinte est refaite a " + Empreintes.ITERATIONS + " (un sel neuf), par la connexion du badge"
                + " (relue par le proprietaire)");
        // le réhachage ne passe jamais par la connexion applicative ; un hôte qui ne l'a pas le fait aussi.
        String faible2 = new Empreintes(Empreintes.PLANCHER).hacher(b(MDP_A));
        poserLEmpreinte(adm, alice, faible2);
        Hote seul = charger();
        seul.ouvrirLeBadge(configuration(CLE));
        Hote.IssueDuBadge o2 = garder(seul.connecter(b("alice@exemple.test"), b(MDP_A)));
        seul.fermerLaBase();
        Object[] l2 = ligneDe(adm, "alice@exemple.test");
        String neuve2 = l2 == null ? "" : (String) l2[1];
        ligne(o2.genre().equals("ouverte") && seul.base() == null && seul.rehachages() == 1
                && seul.rehachagesManques() == 0 && neuve2.startsWith("pbkdf2-sha256$" + Empreintes.ITERATIONS + "$")
                && new Empreintes().verifier(b(MDP_A), neuve2) == Empreintes.Verdict.BON, "BD46", "rehachage", "un hote"
                + " dont seule la connexion du badge est ouverte refait aussi l'empreinte (le role"
                + " applicatif n'ecrit plus le secret)");
        // un réhachage manqué ne refuse pas la connexion ; son issue le dit par un numéro fixe.
        String faible3 = new Empreintes(Empreintes.PLANCHER).hacher(b(MDP_A));
        poserLEmpreinte(adm, alice, faible3);
        Hote hm = charger();
        hm.ouvrirLeBadge(configuration(CLE));
        executer(adm, "REVOKE UPDATE (\"password\") ON \"public\".\"User\" FROM " + BADGE);
        Hote.IssueDuBadge o3 = garder(hm.connecter(b("alice@exemple.test"), b(MDP_A)));
        executer(adm, "GRANT UPDATE (\"password\") ON \"public\".\"User\" TO " + BADGE);
        Object[] l3 = ligneDe(adm, "alice@exemple.test");
        boolean perdue = hm.baseDuBadge().perdue();
        hm.fermerLaBase();
        ligne(o3.genre().equals("ouverte") && o3.cause() == Hote.CAUSE_REHACHAGE_MANQUE && hm.rehachages() == 0
                && hm.rehachagesManques() == 1 && l3 != null && faible3.equals(l3[1]) && !perdue, "BD46", "rehachage",
                "le droit UPDATE du secret retire au role du badge apres le demarrage : la connexion passe, son issue porte"
                + " la cause " + o3.cause() + " (CAUSE_REHACHAGE_MANQUE, pour le journal), l'empreinte"
                + " ancienne reste, la connexion du badge reste employee");
        // le texte du réhachage ne remplace que l'empreinte vérifiée ; joué sur la base, par la connexion du badge d'un hôte,
        // avec une autre empreinte « vérifiée » que celle en base, puis avec la bonne.
        Hote hs = charger();
        hs.ouvrirLeBadge(configuration(CLE));
        Base bb = hs.baseDuBadge();
        Hote.Colonne cle = new Hote.Colonne("id", new Hote.TypeDeColonne('U', false, 0, 0, "Id"));
        Hote.Colonne sec = new Hote.Colonne("password", new Hote.TypeDeColonne('T', true, 1, Empreintes.LONGUEUR_MAX,
                "Text<1.." + Empreintes.LONGUEUR_MAX + ">"));
        List<Hote.Colonne> cols = List.of(sec, cle, sec);
        Hote.EcritureDeRoute e = new Hote.EcritureDeRoute(Hote.ROUTE_DU_REHACHAGE, "User.rehash", "User", true, cols,
                List.of(), 0, Hote.requeteDuRehachage("User", cols));
        String neuve3 = new Empreintes().hacher(b(MDP_A));
        String g1 = aLaMain(bb, e, new Object[] {neuve3, alice, "pbkdf2-sha256$600000$une-autre$empreinte"});
        Object[] l4 = ligneDe(adm, "alice@exemple.test");
        String g2 = aLaMain(bb, e, new Object[] {neuve3, alice, faible3});
        Object[] l5 = ligneDe(adm, "alice@exemple.test");
        hs.fermerLaBase();
        ligne(e.sql().endsWith("WHERE \"id\" = ? AND \"password\" = ?") && "introuvable".equals(g1) && l4 != null
                && faible3.equals(l4[1]) && "ecrit".equals(g2) && l5 != null && neuve3.equals(l5[1]), "BD46", "rehachage",
                "le texte du rehachage (UPDATE ... WHERE cle = ? AND secret = ?) : une empreinte verifiee qui n'est plus"
                + " celle en base : aucune ligne (" + g1 + "), rien d'ecrase ; la bonne : refaite (" + g2 + ")");
    }

    /** Joue une écriture du badge par la connexion du badge, pour l'adresse de A ; rend `ecrit` ou le genre du refus. */
    private static String aLaMain(Base bb, Hote.EcritureDeRoute e, Object[] valeurs) {
        bb.commencerUneEcriture("", System.nanoTime() + TEMPS * 1_000_000L);
        try {
            bb.ecrireLeBadge(e, valeurs, "alice@exemple.test");
            bb.valider();
            return "ecrit";
        } catch (Base.Refus r) {
            bb.finir();
            return r.genre;
        }
    }

    // ------------------------------------------------------------------ BD58 : le refus de Base, puis valider

    /**
     * BD58 : une écriture du badge qui touche deux lignes. L'adresse est UNIQUE et la politique du badge ne montre que
     * la sienne : il faut retirer la contrainte, le temps de l'essai, pour l'obtenir. Base refuse (« transaction
     * annulee ») ; valider, appelée quand même, ne doit rien valider : les deux empreintes restent.
     */
    private static void refusDeBasePuisValider(Connection adm, UUID alice) throws Exception {
        Object[] avant = ligneDe(adm, "alice@exemple.test");
        String bonne = (String) avant[1];
        UUID jumelle = UUID.randomUUID();
        Hote.Colonne cle = new Hote.Colonne("id", new Hote.TypeDeColonne('U', false, 0, 0, "Id"));
        Hote.Colonne sec = new Hote.Colonne("password", new Hote.TypeDeColonne('T', true, 1, Empreintes.LONGUEUR_MAX,
                "Text<1.." + Empreintes.LONGUEUR_MAX + ">"));
        Hote.EcritureDeRoute e = new Hote.EcritureDeRoute(Hote.ROUTE_DU_REHACHAGE, "User.rehash", "User", true,
                List.of(sec, cle, sec), List.of(), 0,
                "UPDATE \"public\".\"User\" SET \"password\" = ? WHERE \"id\" = ? OR \"password\" = ?");
        Hote h = charger();
        h.ouvrirLeBadge(configuration(CLE));
        Base bb = h.baseDuBadge();
        String ecriture = "ecrite";
        String dit;
        long touchees;
        executer(adm, "ALTER TABLE \"public\".\"User\" DROP CONSTRAINT \"uq$2\"");
        try {
            executer(adm, "INSERT INTO \"public\".\"User\" (\"id\", \"email\", \"password\") VALUES ('" + jumelle
                    + "', 'alice@exemple.test', 'empreinte-jumelle')");
            bb.commencerUneEcriture("", System.nanoTime() + TEMPS * 1_000_000L);
            try {
                bb.ecrireLeBadge(e, new Object[] {"empreinte-neuve", alice, "empreinte-jumelle"}, "alice@exemple.test");
            } catch (Base.Refus r) {
                ecriture = "refusee (" + r.genre + ", " + r.getMessage() + ")";
            }
            try {
                bb.valider();
                dit = "revient normalement";
            } catch (Base.Refus r) {
                dit = "refuse (" + r.getMessage() + ")";
            }
            try (Statement s = adm.createStatement(); ResultSet r = s.executeQuery("SELECT pg_catalog.count(*) FROM"
                    + " \"public\".\"User\" WHERE \"password\" = 'empreinte-neuve'")) {
                touchees = r.next() ? r.getLong(1) : -1;
            }
        } finally {
            executer(adm, "DELETE FROM \"public\".\"User\" WHERE \"id\" = '" + jumelle + "'");
            executer(adm, "ALTER TABLE \"public\".\"User\" ADD CONSTRAINT \"uq$2\" UNIQUE (\"email\")");
            poserLEmpreinte(adm, alice, bonne);
        }
        boolean perdue = bb.perdue();
        h.fermerLaBase();
        ligne(ecriture.contains("plus d'une ligne") && dit.startsWith("refuse")
                && bb.validation() == Base.VALIDATION_PAS_PARTIE && touchees == 0 && !perdue, "BD58", "validation", "une"
                + " ecriture du badge qui touche deux lignes (la contrainte UNIQUE de l'adresse retiree le temps de"
                + " l'essai) : " + ecriture + " ; valider, appelee quand meme, " + dit + " ; validation : "
                + bb.validation() + " ; empreintes changees dans la base : " + touchees + " ; connexion gardee : "
                + !perdue);
    }

    // ------------------------------------------------------------------ BD45 : une empreinte abîmée en base

    private static void abimee(Connection adm, Hote h, UUID alice) throws SQLException {
        Object[] l = ligneDe(adm, "alice@exemple.test");
        String bonne = l == null ? null : (String) l[1];
        poserLEmpreinte(adm, alice, "pbkdf2-sha256$600000$pas-du-base64$ni-ceci");
        long k0 = h.empreintes().calculs();
        Hote.IssueDuBadge o = garder(h.connecter(b("alice@exemple.test"), b(MDP_A)));
        long k1 = h.empreintes().calculs();
        poserLEmpreinte(adm, alice, bonne);
        ligne(o.genre().equals("refusee") && o.message().equals(Hote.REFUSEE) && o.ouverture() == null
                && o.cause() == Hote.CAUSE_ABIMEE && k1 - k0 == 1 && h.empreintes().dernieresIterations()
                == Empreintes.ITERATIONS, "BD45", "abimee", "une empreinte abimee en base (ecrite par le proprietaire),"
                + " le bon mot de passe : la reponse d'un mauvais mot de passe, un calcul, sur l'empreinte factice ("
                + Empreintes.ITERATIONS + " iterations) ; le numero de cause du journal : " + o.cause());
    }

    // ------------------------------------------------------------------ BD56 : fermer les sessions d'un compte

    /** BD56 : deux sessions de A et une de B, dans un hôte neuf ; fermer celles de A laisse celle de B. */
    private static void revocation(UUID alice, UUID bob) throws Hote.Refuse {
        Hote h = chargerEtOuvrir();
        Hote.IssueDuBadge a1 = garder(h.connecter(b("alice@exemple.test"), b(MDP_A)));
        Hote.IssueDuBadge a2 = garder(h.connecter(b("alice@exemple.test"), b(MDP_A)));
        Hote.IssueDuBadge b1 = garder(h.connecter(b("bob@exemple.test"), b(MDP_B)));
        boolean ouvertes = a1.genre().equals("ouverte") && a2.genre().equals("ouverte") && b1.genre().equals("ouverte");
        int n = ouvertes ? h.fermerLesSessionsDe(alice) : -1;
        boolean aRien = ouvertes && h.sessions().trouver(a1.ouverture().session()) == null
                && h.sessions().trouver(a2.ouverture().session()) == null;
        Sessions.Badge sb = ouvertes ? h.sessions().trouver(b1.ouverture().session()) : null;
        boolean bMarche = sb != null && sb.identite().equals(bob);
        Hote.IssueDuBadge d = ouvertes ? garder(h.deconnecter(a1.ouverture().session())) : null;
        int encore = h.fermerLesSessionsDe(alice);
        ligne(ouvertes && n == 2 && aRien && bMarche && d.genre().equals("refusee") && encore == 0
                && h.sessions().ouvertes() == 1, "BD56", "revocation", "deux sessions de A et une de B (trois connexions"
                + " reussies) : fermerLesSessionsDe(A) en ferme " + n + " ; les deux jetons de A ne trouvent plus rien, et"
                + " leur deconnexion est refusee ; celui de B rend B ; une seconde fois : " + encore);
    }

    // ------------------------------------------------------------------ BD47 : le limiteur dans l'hôte

    private static void limiteEnVrai() throws Hote.Refuse {
        Hote h = chargerEtOuvrir();
        for (int k = 0; k < 5; k++) {
            garder(h.connecter(b("bob@exemple.test"), b(COURT)));
        }
        long k0 = h.empreintes().calculs();
        Hote.IssueDuBadge bon = garder(h.connecter(b("BOB@exemple.test"), b(MDP_B)));
        long k1 = h.empreintes().calculs();
        ligne(k0 == 0 && bon.genre().equals("limite") && bon.cause() == Hote.CAUSE_LIMITEUR && bon.ouverture() == null
                && k1 == k0 && h.sessions().ouvertes() == 0, "BD47", "limiteur", "dans l'hote (5 essais par minute, la"
                + " ligne badge) : 5 essais de l'adresse de B, puis le bon mot de passe (l'adresse en majuscules) :"
                + " limite, sans calcul (" + (k1 - k0) + ") ni session");
        int refusees = 0;
        for (int k = 0; k < 5; k++) {
            if (garder(h.connecter(b("limite@exemple.test"), b("un mot de passe faux " + k))).genre().equals("refusee")) {
                refusees++;
            }
        }
        long k2 = h.empreintes().calculs();
        Hote.IssueDuBadge s = garder(h.connecter(b("LIMITE@exemple.test"), b(MDP_A)));
        long k3 = h.empreintes().calculs();
        Hote.IssueDuBadge autre = garder(h.connecter(b("personne-2@exemple.test"), b(MDP_A)));
        ligne(refusees == 5 && k2 - k1 == 5 && s.genre().equals("limite") && s.message().equals(bon.message()) && k3 == k2
                && autre.genre().equals("refusee"), "BD47", "limiteur", "une adresse sans compte : 5 essais refuses apres"
                + " un calcul chacun (" + (k2 - k1) + ") ; le 6e : la meme reponse que pour l'adresse de B, sans calcul ;"
                + " une autre adresse passe encore");
        Hote g = chargerEtOuvrir();
        int formes = 0;
        for (int k = 0; k < Hote.ESSAIS_EN_TOUT; k++) {
            if (garder(g.connecter(b(String.format("g%02d@exemple.test", k)), b(COURT))).cause() == Hote.CAUSE_FORME) {
                formes++;
            }
        }
        Hote.IssueDuBadge t = garder(g.connecter(b("bob@exemple.test"), b(MDP_B)));
        ligne(formes == Hote.ESSAIS_EN_TOUT && t.genre().equals("limite") && t.cause() == Hote.CAUSE_LIMITEUR
                && g.empreintes().calculs() == 0 && g.sessions().ouvertes() == 0, "BD47", "limiteur", "le plafond en tout"
                + " (" + Hote.ESSAIS_EN_TOUT + " essais par fenetre, toutes adresses) : " + Hote.ESSAIS_EN_TOUT
                + " adresses differentes, puis B avec son bon mot de passe : limite, sans calcul ni session");
        nonVerifie("BD47", "limiteur", "l'absence de lecture de la base pour un essai limite est deduite de l'ordre du code"
                + " (le limiteur avant la recherche) et du compteur des calculs ; elle n'est pas mesuree sur la base");
    }

    // ------------------------------------------------------------------ BD54 : les contrôles de chaque appel

    private static void controlesDeChaqueAppel(Connection adm, Hote h, UUID alice) throws Exception {
        Hote h4 = charger();
        h4.ouvrirLaBase(configuration(WEB));
        executer(adm, "GRANT " + BADGE + " TO " + WEB);
        // la création d'un compte ne passe plus par la connexion applicative ; une lecture, si.
        Hote.Issue m = h4.appelerSousUneIdentiteDEssai("GET /notes", alice);
        executer(adm, "REVOKE " + BADGE + " FROM " + WEB);
        h4.fermerLaBase();
        MESSAGES.add(m.detail());
        ligne(m.genre().equals("base") && String.valueOf(m.detail()).contains("membre du role du badge"), "BD54",
                "controle", "le role de connexion applicatif devenu membre du role du badge apres le demarrage : l'appel"
                + " suivant (une lecture) est refuse (le controle de chaque appel) ; vu : " + m.genre());
        Hote h5 = chargerEtOuvrir();
        executer(adm, "ALTER POLICY \"badge$2\" ON \"public\".\"User\" WITH CHECK (true)");
        Hote.IssueDuBadge e = garder(h5.creerUnCompte(b("eve@exemple.test"), b(MDP_A)));
        executer(adm, "ALTER POLICY \"badge$2\" ON \"public\".\"User\" WITH CHECK (\"email\""
                + " = NULLIF(pg_catalog.current_setting('app.courriel', true), ''))");
        ligne(e.genre().equals("base") && e.message().contains("n'est plus celui du demarrage")
                && compte(adm, "eve@exemple.test") == 0 && h5.baseDuBadge().perdue(), "BD54", "controle", "la politique"
                + " de la creation (badge$2) changee apres le demarrage (WITH CHECK true) : la creation suivante est"
                + " refusee, rien n'est ecrit, et la connexion du badge n'est plus employee");
        executer(adm, "ALTER POLICY \"badge$1\" ON \"public\".\"User\" USING (true)");
        Hote.IssueDuBadge p = garder(h.connecter(b("bob@exemple.test"), b(MDP_B)));
        executer(adm, POLITIQUE);
        ligne(p.genre().equals("base") && p.message().contains("n'est plus celui du demarrage")
                && h.baseDuBadge().perdue(), "BD54", "controle", "la politique du badge changee apres le demarrage (USING"
                + " true) : la recherche suivante est refusee avant de lire, et la connexion du badge n'est plus employee");
        nonVerifie("BD54", "controle", "un reglage du journal change dans la session deja ouverte d'une des deux connexions"
                + " (un SET) n'est pas joue : l'hote garde ses connexions pour lui, et un ALTER ROLE ne vaut qu'a"
                + " l'ouverture d'une session ; le controle de chaque appel relit pourtant ces reglages (SQL_CONTROLE)");
    }

    // ------------------------------------------------------------------ BD48 : les refus du démarrage

    private static void refusDuDemarrage(Connection adm) throws Exception {
        Hote h = charger();
        executer(adm, "ALTER POLICY \"badge$1\" ON \"public\".\"User\" USING (true)");
        String a = refusDe(() -> h.ouvrirLeBadge(configuration(CLE)));
        executer(adm, POLITIQUE);
        executer(adm, "ALTER TABLE \"public\".\"User\" DROP CONSTRAINT \"uq$2\"");
        String u = refusDe(() -> h.ouvrirLeBadge(configuration(CLE)));
        executer(adm, "ALTER TABLE \"public\".\"User\" ADD CONSTRAINT \"uq$2\" UNIQUE (\"email\")");
        executer(adm, "GRANT SELECT (\"email\") ON \"public\".\"User\" TO " + BADGE);
        String d = refusDe(() -> h.ouvrirLeBadge(configuration(CLE)));
        executer(adm, "REVOKE SELECT (\"email\") ON \"public\".\"User\" FROM " + BADGE);
        executer(adm, "ALTER ROLE " + CLE + " SET log_parameter_max_length_on_error = -1");
        String j = refusDe(() -> h.ouvrirLeBadge(configuration(CLE)));
        executer(adm, "ALTER ROLE " + CLE + " RESET log_parameter_max_length_on_error");
        executer(adm, "ALTER ROLE " + CLE + " SET log_min_duration_statement = 0");
        String k = refusDe(() -> h.ouvrirLeBadge(configuration(CLE)));
        executer(adm, "ALTER ROLE " + CLE + " RESET log_min_duration_statement");
        executer(adm, "ALTER ROLE " + WEB + " SET log_statement = 'all'");
        String w = refusDe(() -> h.ouvrirLaBase(configuration(WEB)));
        executer(adm, "ALTER ROLE " + WEB + " RESET log_statement");
        // les arbres écrits au journal, et le module auto_explain (le vrai, chargé par la session).
        executer(adm, "ALTER ROLE " + CLE + " SET debug_print_plan = on");
        String dp = refusDe(() -> h.ouvrirLeBadge(configuration(CLE)));
        executer(adm, "ALTER ROLE " + CLE + " RESET debug_print_plan");
        executer(adm, "ALTER ROLE " + WEB + " SET debug_print_parse = on");
        String dw = refusDe(() -> h.ouvrirLaBase(configuration(WEB)));
        executer(adm, "ALTER ROLE " + WEB + " RESET debug_print_parse");
        executer(adm, "ALTER ROLE " + CLE + " SET debug_print_rewritten = on");
        String dr = refusDe(() -> h.ouvrirLeBadge(configuration(CLE)));
        executer(adm, "ALTER ROLE " + CLE + " RESET debug_print_rewritten");
        executer(adm, "ALTER ROLE " + CLE + " SET session_preload_libraries = 'auto_explain'");
        String ae = refusDe(() -> h.ouvrirLeBadge(configuration(CLE)));
        executer(adm, "ALTER ROLE " + CLE + " RESET session_preload_libraries");
        String ok = refusDe(() -> h.ouvrirLeBadge(configuration(CLE)));
        String okApp = refusDe(() -> h.ouvrirLaBase(configuration(WEB)));
        ligne(a != null && a.contains("le texte de la politique du badge"), "BD48", "demarrage", "la politique du badge"
                + " en USING (true) : la connexion du badge refuse de demarrer");
        ligne(u != null && u.contains("n'est pas UNIQUE"), "BD48", "demarrage", "sans la contrainte UNIQUE de"
                + " l'adresse : refus du demarrage");
        ligne(d != null && d.contains("d'autres droits que SELECT"), "BD48", "demarrage", "le role du badge qui peut"
                + " aussi lire l'adresse (un droit de plus) : refus du demarrage");
        ligne(j != null && j.contains("journal de la base") && k != null && k.contains("journal de la base"), "BD48",
                "demarrage", "log_parameter_max_length_on_error = -1, ou log_min_duration_statement = 0, pour le role de"
                + " connexion du badge : refus du demarrage");
        ligne(w != null && w.contains("journal de la base"), "BD48", "demarrage", "log_statement = all pour le role de"
                + " connexion applicatif d'un module qui a un badge : refus du demarrage");
        ligne(dp != null && dp.contains("journal de la base") && dw != null && dw.contains("journal de la base")
                && dr != null && dr.contains("journal de la base"), "BD48", "demarrage", "debug_print_plan ou"
                + " debug_print_rewritten = on pour le role de connexion du badge, debug_print_parse = on pour le role"
                + " applicatif : refus du demarrage");
        ligne(ae != null && ae.contains("auto_explain"), "BD48", "demarrage", "session_preload_libraries = auto_explain"
                + " pour le role de connexion du badge (le module de la distribution, charge par la session) : refus du"
                + " demarrage" + (ae == null || ae.contains("auto_explain") ? "" : " ; vu : " + ae));
        Hote.IssueDuBadge c = ok == null && okApp == null ? garder(h.connecter(b("bob@exemple.test"), b(MDP_B))) : null;
        ligne(ok == null && okApp == null && c != null && c.genre().equals("ouverte"), "BD48", "demarrage", "la base"
                + " remise en etat : les deux connexions demarrent, et B se connecte" + (ok == null ? "" : " ; vu : "
                + ok));
    }

    private static void autreColonne() throws Exception {
        String m = Files.readString(module.resolve("manifeste.txt"), StandardCharsets.US_ASCII);
        StringBuilder sb = new StringBuilder();
        int echanges = 0;
        for (String l : m.split("\n", -1)) {
            if (l.startsWith("badge\t")) {
                String[] f = l.split("\t", -1);
                String x = f[3];
                f[3] = f[4];
                f[4] = x;
                l = String.join("\t", f);
                echanges++;
            }
            sb.append(sb.length() == 0 ? "" : "\n").append(l);
        }
        Path d = travail.resolve("badge-echange");
        Files.createDirectories(d);
        Files.copy(module.resolve("module.wasm"), d.resolve("module.wasm"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.copy(module.resolve("schema.sql"), d.resolve("schema.sql"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.write(d.resolve("manifeste.txt"), sb.toString().getBytes(StandardCharsets.US_ASCII));
        Hote h = Hote.chargerPourLeBanc(d, new Hote.Options(TEMPS, null, null));
        HOTES.add(h);
        String r = refusDe(() -> h.ouvrirLeBadge(configuration(CLE)));
        h.fermerLaBase();
        ligne(echanges == 1 && r != null && r.contains("ne peut pas lire la colonne email de la table User")
                && !r.contains("SQLSTATE 53300") && h.baseDuBadge() == null, "BD48", "demarrage", "un manifeste"
                + " dont la ligne badge echange l'identifiant et le secret (charge sans son empreinte) : la connexion du"
                + " badge refuse de demarrer" + (r == null ? "" : " (" + (r.length() > 200 ? r.substring(0, 200) + "..."
                : r) + ")"));
    }

    // ------------------------------------------------------------------ BD52 : aucun secret dans un message

    private static void secrets() {
        List<String> fautes = new ArrayList<>();
        String[] secrets = {MDP_A, MDP_B, "alice@", "bob@", "pbkdf2-sha256$", "personne@", "limite@", "dora@", "eve@"};
        for (String m : MESSAGES) {
            for (String s : secrets) {
                if (m != null && m.toLowerCase(Locale.ROOT).contains(s.toLowerCase(Locale.ROOT))) {
                    fautes.add(s);
                }
            }
        }
        ligne(fautes.isEmpty() && MESSAGES.size() > 40, "BD52", "secrets", MESSAGES.size() + " messages et issues du"
                + " badge relus (connexions, comptes, commande, refus du demarrage) : aucun ne contient un mot de passe,"
                + " une adresse ni une empreinte" + (fautes.isEmpty() ? "" : " ; FAUTES : " + fautes));
    }
}
