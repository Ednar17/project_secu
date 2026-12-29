import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Les serveurs écoutent sur 127.0.0.1, sur un port choisi par le système.
 *
 * HC12 (les deux lecteurs JSON) est joué dans EssaisEcriture, contre la porte d'une route qui écrit ; HC12b envoie
 * ses vecteurs à `POST /badge/login` (EssaisEcriture est compilé avec cette classe pour cela). JE18, JE18b, JE18c
 * et JE19 rendent l'hôte malade, un état de tout le processus : chacun tourne dans une JVM fille (EssaisBadgeHttp
 * --seul), lancée l'une après l'autre, au tas borné, qui écrit sa ligne RESULTAT dans le dossier de travail.
 *
 * les lectures servies page par page, LP01 à LP18, sont dans EssaisLectures.
 *
 * Usage : java -cp &lt;classes&gt;;&lt;jar d'Endive&gt;;&lt;pilote pgjdbc&gt; EssaisBadgeHttp &lt;racine&gt; &lt;travail&gt;
 * &lt;port de la base&gt; &lt;module notes-badge&gt; &lt;module sans badge&gt; &lt;module avec badge qui calcule&gt;
 * &lt;le même, avec --http&gt; &lt;module notes-badge, avec --http&gt;. La JVM fille : EssaisBadgeHttp --seul &lt;cas&gt; &lt;port de la base&gt; &lt;module notes-badge&gt; &lt;travail&gt;.
 * Code de retour : 0 si aucune ligne n'est ECHOUE, 1 sinon, 2 si les essais ne peuvent pas tourner.
 */
public final class EssaisBadgeHttp {

    private EssaisBadgeHttp() {
    }

    private static final String APP = "dv_bdg_app";
    private static final String BADGE = "dv_bdg_app_badge";
    static final String HWEB = "dv_bdg_hweb";
    static final String HCLE = "dv_bdg_hcle";
    /** le rôle de connexion de l'état partagé, membre du seul rôle `<role>_etat`. */
    static final String HETAT = "dv_bdg_hetat";
    /** L'administration, pour vider les compteurs partagés entre deux serveurs d'essai (compteursAZero). */
    private static Connection administration;
    /**
     * BD85 : un rôle de connexion à lui, membre du rôle applicatif, CONNECTION LIMIT 1 (l'épuisement voulu) ; base.ps1
     * tient pour voulus les refus du journal de la base qui le nomment, et seulement eux.
     */
    private static final String HPL = "dv_bdg_hpl";
    /**
     *  BD86d : un rôle membre du rôle applicatif et de celui du badge, que schema.sql refuse ; retiré aussitôt.
     */
    private static final String HDEUX = "dv_bdg_hdeux";
    static final String BASE = "dv_badge";
    /** la base vide où `Hote regles` joue schema.sql sans rien y laisser ; base.ps1 la crée. */
    private static final String VIDE = "dv_badge_vide";
    /** Les JVM filles de JE29 : l'empreinte des règles, dans le dossier de travail. */
    private static final String FICHIER_DES_REGLES = "regles.txt";
    private static final long TEMPS = 5000;
    static final String MDP = "un mot de passe http assez long";
    private static final String FAUX = "un autre mot de passe assez long";
    private static final String A = "http-a@essai.fr";
    private static final String B = "http-b@essai.fr";
    private static final String C = "http-c@essai.fr";
    private static final String D = "http-d@essai.fr";
    private static final String E = "http-e@essai.fr";
    private static final String F = "http-f@essai.fr";
    /** BD80b : un compte dont l'empreinte est au plafond des itérations (une vérification lente). */
    private static final String G = "http-g@essai.fr";
    private static final String U = "http-inconnu@essai.fr";
    static final String SESSION = "__Host-badge";
    private static final String APPAREIL = "__Host-appareil";
    private static final String ATTRIBUTS = "; Path=/; Secure; HttpOnly; SameSite=Strict";

    private static int reussis;
    private static int echoues;
    private static int nonVerifies;
    private static int port;
    private static Path module;
    private static Path sansBadge;
    /** Le badge et une route qui calcule, `GET /double` : compilé sans --http, puis avec. */
    private static Path calcule;
    private static Path calculeEnHttp;
    /** notes-badge.lg compilé avec --http : ses lectures sont servies (EssaisLectures). */
    private static Path enHttp;
    /** Le dossier de travail (le second argument) : la sortie des JVM filles de JE18, JE18b, JE18c et JE19. */
    static Path travail;
    /** La racine du projet : ses exemples, et le compilateur construit dans out. */
    static Path racine;
    /** l'empreinte du texte des règles, écrite par `Hote regles` (reglesDeLaBase). */
    private static String regles;
    static final List<Hote> HOTES = new ArrayList<>();
    private static final List<Serveur> SERVEURS = new ArrayList<>();
    private static final List<Reponse> REPONSES = java.util.Collections.synchronizedList(new ArrayList<>());
    /** Tout jeton vu (session, appareil, requêtes forgées) et tout secret envoyé : HC13 les cherche au journal. */
    static final List<String> SECRETS = new ArrayList<>();
    private static final List<ByteArrayOutputStream> JOURNAUX = new ArrayList<>();

    static void ligne(boolean ok, String id, String groupe, String texte) {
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
        if (args.length == 5 && "--seul".equals(args[0])) {
            seul(args);
            return;
        }
        if (args.length != 8) {
            System.out.println("ECHEC : il faut huit arguments : la racine du projet, le dossier de travail, le port de la"
                    + " base jetable, le module de notes-badge, un module sans badge, les tables et le badge de notes-badge"
                    + " avec une route qui calcule, sans --http puis avec, et le module de notes-badge avec --http.");
            System.exit(2);
        }
        racine = Path.of(args[0]).toAbsolutePath().normalize();
        port = Integer.parseInt(args[2]);
        module = Path.of(args[3]).toAbsolutePath().normalize();
        sansBadge = Path.of(args[4]).toAbsolutePath().normalize();
        calcule = Path.of(args[5]).toAbsolutePath().normalize();
        calculeEnHttp = Path.of(args[6]).toAbsolutePath().normalize();
        enHttp = Path.of(args[7]).toAbsolutePath().normalize();
        travail = Path.of(args[1]).toAbsolutePath().normalize();
        System.out.println("Badge par HTTP sur la base jetable 127.0.0.1:" + port + " (base " + BASE + ", roles "
                + HWEB + " et " + HCLE + "), Java " + System.getProperty("java.version") + ", serveurs sur 127.0.0.1");
        Connection adm;
        try {
            adm = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + BASE
                    + "?user=postgres&sslmode=disable&ApplicationName=EssaisBadgeHttp");
        } catch (SQLException e) {
            System.out.println("ECHEC : la connexion d'administration a la base jetable est refusee (SQLSTATE "
                    + e.getSQLState() + ") : les essais ne peuvent pas tourner.");
            System.exit(2);
            return;
        }
        administration = adm;
        try {
            jouer(adm);
        } catch (Exception e) {
            ligne(false, "BH/X", "banc", "essai interrompu : " + e.getClass().getSimpleName() + " : " + e.getMessage() + " "
                    + java.util.stream.Stream.of(e.getStackTrace()).filter(x -> x.getClassName().startsWith("Essais")).toList());
        } finally {
            for (Serveur v : SERVEURS) {
                v.close();
            }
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
        System.out.println("BadgeHttp : " + reussis + " REUSSI, " + echoues + " ECHOUE, " + nonVerifies + " NON VERIFIE.");
        System.exit(echoues == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ outils

    static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static long ms(long debut) {
        return (System.nanoTime() - debut) / 1_000_000;
    }

    static Base.Configuration conf(String role) {
        return Jetable.configuration(port, BASE, role);
    }

    /** L'adresse JDBC de la base des essais pour ce rôle (une connexion d'essai, hors de l'hôte). */
    static String urlDe(String role) {
        return "jdbc:postgresql://127.0.0.1:" + port + "/" + BASE + "?user=" + role
                + "&sslmode=disable&ApplicationName=EssaisBadgeHttp";
    }

    /**
     * Le compte que rend cette requête de l'administration, relu toutes les 50 ms tant qu'il n'est pas nul, 2 s au plus :
     * une connexion fermée quitte pg_stat_activity un peu après.
     */
    private static long jusquAZero(Connection adm, String requete) throws Exception {
        long n = Long.parseLong(valeur(adm, requete));
        for (int k = 0; k < 40 && n != 0; k++) {
            Thread.sleep(50);
            n = Long.parseLong(valeur(adm, requete));
        }
        return n;
    }

    private static String empreinte(Path dossier) throws IOException {
        return Hote.sha256(Files.readAllBytes(dossier.resolve("manifeste.txt")));
    }

    /** Un hôte chargé comme le serveur le charge (Hote.charger, l'empreinte du manifeste), ses deux connexions ouvertes. */
    private static Hote publique() throws Exception {
        Hote h = Hote.charger(module, new Hote.Options(TEMPS, null, empreinte(module)));
        HOTES.add(h);
        h.ouvrirLaBase(conf(HWEB));
        h.ouvrirLeBadge(conf(HCLE));
        h.ouvrirLEtat(conf(HETAT));
        compteursAZero();
        return h;
    }

    /**
     * les essais et les quotas d'un compte sont communs à tous les serveurs de la base, et un serveur neuf ne les
     * remet pas à zéro (ET14 le joue) ; ces essais-ci, écrits serveur par serveur, repartent de zéro à chaque
     * démarrage.
     */
    static void compteursAZero() throws SQLException {
        executer(administration, "DELETE FROM public.\"etat$compte\"");
    }

    /** Le même, chargé pour le banc, son état en mémoire (sans ouvrirLEtat) : le limiteur se lit (BD77d). */
    private static Hote duBanc() throws Exception {
        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, empreinte(module)));
        HOTES.add(h);
        h.ouvrirLaBase(conf(HWEB));
        h.ouvrirLeBadge(conf(HCLE));
        return h;
    }

    static Serveur demarrer(Hote h, ByteArrayOutputStream journal, boolean developpement) throws Exception {
        JOURNAUX.add(journal);
        Serveur v = Serveur.demarrer(h, 0, new PrintStream(journal, true, StandardCharsets.UTF_8), developpement);
        SERVEURS.add(v);
        return v;
    }

    /** La dernière ligne d'un journal (le serveur l'écrit avant la réponse). */
    static String derniere(ByteArrayOutputStream j) {
        String[] l = j.toString(StandardCharsets.UTF_8).split("\r?\n");
        return l.length == 0 ? "" : l[l.length - 1];
    }

    record Reponse(int code, List<String[]> entetes, byte[] corps, String brut, long ms) {
        String entete(String nom) {
            for (String[] e : entetes) {
                if (e[0].equals(nom)) {
                    return e[1];
                }
            }
            return null;
        }

        List<String> toutes(String nom) {
            List<String> v = new ArrayList<>();
            for (String[] e : entetes) {
                if (e[0].equals(nom)) {
                    v.add(e[1]);
                }
            }
            return v;
        }

        String texte() {
            return new String(corps, StandardCharsets.UTF_8);
        }

        /** La réponse entière, sauf la valeur de `Date` : ce qui se compare octet pour octet. */
        String sansDate() {
            return brut.replaceFirst("\r\nDate: [A-Za-z0-9:, ]{29}\r\n", "\r\nDate: -\r\n");
        }

        String dire() {
            return code + " en " + ms + " ms";
        }
    }

    private static Reponse lire(byte[] tout, long ms) {
        String s = new String(tout, StandardCharsets.ISO_8859_1);
        int fin = s.indexOf("\r\n\r\n");
        if (fin < 0) {
            return new Reponse(-1, List.of(), new byte[0], s, ms);
        }
        String[] lignes = s.substring(0, fin).split("\r\n");
        int code = -1;
        try {
            code = Integer.parseInt(lignes[0].split(" ")[1]);
        } catch (RuntimeException e) {
            // code -1 : la ligne d'état est mal formée, l'essai le dit ECHOUE
        }
        List<String[]> en = new ArrayList<>();
        for (int k = 1; k < lignes.length; k++) {
            int d = lignes[k].indexOf(':');
            en.add(new String[] {lignes[k].substring(0, Math.max(d, 0)).toLowerCase(Locale.ROOT),
                lignes[k].substring(d + 1).trim()});
        }
        Reponse r = new Reponse(code, en, Arrays.copyOfRange(tout, fin + 4, tout.length), s, ms);
        REPONSES.add(r);
        return r;
    }

    /** Envoie ces morceaux, chacun à son heure (ms depuis la connexion), puis lit tout jusqu'à la fermeture. */
    private static Reponse envoyer(int p, byte[][] morceaux, long[] heures) throws Exception {
        long debut = System.nanoTime();
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), p), 2000);
            s.setSoTimeout(15_000);
            OutputStream out = s.getOutputStream();
            for (int k = 0; k < morceaux.length; k++) {
                long reste = heures[k] - ms(debut);
                if (reste > 0) {
                    Thread.sleep(reste);
                }
                if (k > 0 && s.getInputStream().available() > 0) {
                    break; // le serveur a répondu : ne plus écrire (une écriture après sa fermeture ferait un RST)
                }
                try {
                    out.write(morceaux[k]);
                    out.flush();
                } catch (IOException x) {
                    break; // le serveur a déjà répondu et fermé : lire ce qu'il a dit
                }
            }
            byte[] tout;
            try {
                tout = s.getInputStream().readAllBytes();
            } catch (SocketTimeoutException | java.net.SocketException e) {
                tout = new byte[0];
            }
            return lire(tout, ms(debut));
        }
    }

    static Reponse envoyer(int p, byte[] requete) throws Exception {
        return envoyer(p, new byte[][] {requete}, new long[] {0});
    }

    static String tete(int p, String methode, String cible, String... entetes) {
        StringBuilder t = new StringBuilder(methode + " " + cible + " HTTP/1.1\r\nHost: 127.0.0.1:" + p + "\r\n");
        for (String e : entetes) {
            t.append(e).append("\r\n");
        }
        return t.append("\r\n").toString();
    }

    private static byte[] octets(String tete, byte[] corps) {
        byte[] t = tete.getBytes(StandardCharsets.ISO_8859_1);
        byte[] o = Arrays.copyOf(t, t.length + corps.length);
        System.arraycopy(corps, 0, o, t.length, corps.length);
        return o;
    }

    static String origine(int p) {
        return "Origin: http://127.0.0.1:" + p;
    }

    /** Une connexion de même origine : Origin, Content-Type JSON, Content-Length exact, et ces en-têtes en plus. */
    static byte[] connexion(int p, byte[] corps, String... enPlus) {
        List<String> e = new ArrayList<>(List.of(origine(p), "Content-Type: application/json", "Content-Length: "
                + corps.length));
        e.addAll(List.of(enPlus));
        return octets(tete(p, "POST", "/badge/login", e.toArray(new String[0])), corps);
    }

    static byte[] corpsDe(String adresse, String mdp) {
        return b("{\"email\":\"" + adresse + "\",\"password\":\"" + mdp + "\"}");
    }

    /** La valeur d'un cookie posé par cette réponse (le premier `Set-Cookie` de ce nom), ou null. */
    static String pose(Reponse r, String nom) {
        for (String v : r.toutes("set-cookie")) {
            if (v.startsWith(nom + "=")) {
                int f = v.indexOf(';');
                String x = v.substring(nom.length() + 1, f < 0 ? v.length() : f);
                SECRETS.add(x);
                return x;
            }
        }
        return null;
    }

    /** Le jeton contre les requêtes forgées d'un corps `"..."`, ou null. */
    static String jetonDu(Reponse r) {
        String t = r.texte();
        if (t.length() == 45 && t.startsWith("\"") && t.endsWith("\"")) {
            SECRETS.add(t.substring(1, 44));
            return t.substring(1, 44);
        }
        return null;
    }

    /** Un jeton de la forme d'une session, que personne n'a tiré. */
    private static String invente(char c) {
        return String.valueOf(c).repeat(Sessions.CARACTERES_D_UN_JETON);
    }

    static Reponse jeton(int p, String... entetes) throws Exception {
        return envoyer(p, b(tete(p, "GET", "/badge", entetes)));
    }

    static void executer(Connection adm, String... sql) throws SQLException {
        try (Statement s = adm.createStatement()) {
            for (String x : sql) {
                s.execute(x);
            }
        }
    }

    /** une création, POST sur cette cible, Content-Type JSON, Content-Length exact, et ces en-têtes en plus. */
    static byte[] poste(int p, String cible, byte[] corps, String... enPlus) {
        List<String> e = new ArrayList<>(List.of("Content-Type: application/json", "Content-Length: " + corps.length));
        e.addAll(List.of(enPlus));
        return octets(tete(p, "POST", cible, e.toArray(new String[0])), corps);
    }

    /**
     * le corps de POST /notes, le titre et le corps écrits tels quels dans le JSON (un échappement y reste) ; l'un et
     * l'autre vont aux secrets : aucun journal ne doit porter une valeur (JE09, HC13).
     */
    static byte[] note(String titre, String corps) {
        SECRETS.add(titre);
        SECRETS.add(corps);
        return b("{\"title\":\"" + titre + "\",\"body\":\"" + corps + "\",\"public\":false}");
    }

    /** la clé d'une création réussie, le corps `"<uuid>"` (un uuid de version 4, en minuscules), ou null. */
    private static String cleDu(Reponse r) {
        String t = r.texte();
        return t.matches("\"[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\"") ? t.substring(1, 37)
                : null;
    }

    /** Une valeur lue par la connexion d'administration (le superutilisateur, hors des règles d'accès), ou null. */
    static String valeur(Connection adm, String sql, String... parametres) throws SQLException {
        try (PreparedStatement ps = adm.prepareStatement(sql)) {
            for (int k = 0; k < parametres.length; k++) {
                ps.setString(k + 1, parametres[k]);
            }
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    static String identite(Connection adm, String adresse) throws SQLException {
        return valeur(adm, "SELECT \"id\"::text FROM \"public\".\"User\" WHERE \"email\" = ?", adresse);
    }

    private static int notesDe(Connection adm, String identite) throws SQLException {
        return Integer.parseInt(valeur(adm, "SELECT count(*)::text FROM \"public\".\"Note\" WHERE \"author\" = ?::uuid",
                identite));
    }

    private static int partages(Connection adm) throws SQLException {
        return Integer.parseInt(valeur(adm, "SELECT count(*)::text FROM \"public\".\"Share\""));
    }

    /** Les lignes d'un journal qui contiennent ce texte. */
    static List<String> lignesAvec(ByteArrayOutputStream j, String texte) {
        List<String> v = new ArrayList<>();
        for (String l : j.toString(StandardCharsets.UTF_8).split("\r?\n")) {
            if (l.contains(texte)) {
                v.add(l);
            }
        }
        return v;
    }

    /** les lignes d'écriture d'un journal qui contiennent ce texte et disent une issue (pas « demandée »). */
    private static List<String> issues(ByteArrayOutputStream j, String texte) {
        List<String> v = lignesAvec(j, texte);
        v.removeIf(l -> !l.contains(" ecriture ") || !l.contains(" issue "));
        return v;
    }

    /** les lignes « demandée » d'un journal qui contiennent ce texte. */
    private static List<String> demandees(ByteArrayOutputStream j, String texte) {
        List<String> v = lignesAvec(j, texte);
        v.removeIf(l -> !l.contains(" ecriture ") || !l.endsWith(" demandee"));
        return v;
    }

    // ------------------------------------------------------------------ les essais

    private static void jouer(Connection adm) throws Exception {
        executer(adm, "CREATE ROLE " + HWEB + " LOGIN", "GRANT " + APP + " TO " + HWEB, "CREATE ROLE " + HCLE + " LOGIN",
                "GRANT " + BADGE + " TO " + HCLE, "CREATE ROLE " + HETAT + " LOGIN", "GRANT " + APP + "_etat TO " + HETAT, Jetable.ARMER);
        SECRETS.addAll(List.of(MDP, FAUX, A, B, C, D, E, F, G, U));
        Hote h = publique();
        for (String a : new String[] {A, B, C, D, E, F, G}) {
            Hote.IssueDuBadge i = h.creerUnCompte(b(a), b(MDP));
            if (!i.genre().equals("cree")) {
                throw new IllegalStateException("le compte d'essai n'est pas cree : " + i);
            }
        }
        // BD80b : l'empreinte de G, remplacée par le superutilisateur, au plafond des itérations (le double des courantes : une
        // vérification, sans complément, qui dure plus que le plancher sur ce PC).
        byte[] sel = new byte[16];
        byte[] auHasard = new byte[32];
        java.security.SecureRandom alea = new java.security.SecureRandom();
        alea.nextBytes(sel);
        alea.nextBytes(auHasard);
        try (PreparedStatement ps = adm.prepareStatement("UPDATE \"public\".\"User\" SET \"password\" = ? WHERE"
                + " \"email\" = ?")) {
            ps.setString(1, Empreintes.ecrire(Empreintes.PLAFOND, sel, auHasard));
            ps.setString(2, G);
            if (ps.executeUpdate() != 1) {
                throw new IllegalStateException("l'empreinte du compte d'essai G n'est pas posee");
            }
        }
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        tete(p, h, j);
        connexions(p, h, j);
        delais(p, j);
        limiteur();
        appareils();
        memeOrigineDesRoutes();
        reglesDeLaBase(adm);
        EssaisLectures.unServeurParBase(adm, enHttp, regles, port);
        ecritures(adm);
        suppressions(adm);
        formesEtGardes(adm);
        quotaDesSuppressions(adm);
        demandeAvantLaTransaction(adm);
        suppressionPerdue(adm);
        revocation(adm);
        arreterLesCommandes();
        validationPerdue(adm);
        apresCoup(adm);
        maladesDansUneJvmFille();
        journalEnPanne(adm);
        journalEnPanneAuDemarrage(adm);
        arreterLesCommandes();
        compteSupprime(adm);
        corpsNonRecus(adm);
        sessionsEtJetons(adm);
        quotaEtSecondControle(adm);
        epuisement(adm);
        deuxLecteursParHttp();
        developpement(p);
        commande();
        arreterLesCommandes();
        rendreLesConnexions();
        campagne(adm);
        arreterLesCommandes();
        lesReglesALaLigneDeCommande(adm);
        arreterLesCommandes();
        reglesQuiVontEtViennent(adm);
        rendreLesConnexions();
        EssaisLectures.jouer(adm, enHttp, regles, port);
        arreterLesCommandes();
        EssaisFils.jouer(adm, enHttp, regles, port);
        journalSansSecret();
        int vus = 0;
        for (Reponse r : REPONSES) {
            for (String[] e : r.entetes()) {
                vus += e[0].startsWith("access-control-") ? 1 : 0;
            }
        }
        ligne(vus == 0 && REPONSES.size() > 50, "BD78", "badge", REPONSES.size() + " reponses lues ; en-tetes"
                + " Access-Control-* : " + vus);
    }

    /**
     * Les serveurs d'avant rendent leurs connexions : chacun des suivants en tient jusqu'à onze, et la base n'en a que
     * 47 pour les rôles d'essai.
     */
    private static void rendreLesConnexions() {
        for (Serveur x : SERVEURS) {
            x.close();
        }
        for (Hote x : HOTES) {
            x.fermerLaBase();
        }
    }

    /** HC02 à HC05, HC08, HC09, HC14 : la tête d'une connexion, refusée avant tout octet du corps. */
    private static void tete(int p, Hote h, ByteArrayOutputStream j) throws Exception {
        String o = origine(p);
        String json = "Content-Type: application/json";
        byte[] c = corpsDe(D, FAUX);
        String n = "Content-Length: " + c.length;
        Reponse r1 = envoyer(p, octets(tete(p, "POST", "/badge/login", o, json, n, n), c));
        Reponse r2 = envoyer(p, octets(tete(p, "POST", "/badge/login", o, json, "Content-Length: " + c.length,
                "Content-Length: " + (c.length + 1)), c));
        Reponse r3 = envoyer(p, octets(tete(p, "POST", "/badge/login", o, json, "Content-Length: " + c.length + ", "
                + c.length), c));
        ligne(r1.code() == 400 && r2.code() == 400 && r3.code() == 400, "HC02", "corps", "deux Content-Length egaux : "
                + r1.dire() + " ; differents : " + r2.dire() + " ; une liste `n, n` : " + r3.dire());

        String[] fautes = {"+5", "05", "5,5", "5 5", "", "0", "12345678901234567890"};
        StringBuilder vus = new StringBuilder();
        boolean tous = true;
        for (String f : fautes) {
            Reponse r = envoyer(p, octets(tete(p, "POST", "/badge/login", o, json, "Content-Length: " + f), c));
            boolean bon = r.code() == 400 && derniere(j).contains("Content-Length non canonique");
            tous &= bon;
            vus.append(" [").append(f).append("] ").append(r.code()).append(bon ? "" : " (faux)");
        }
        ligne(tous, "HC03", "corps", "Content-Length non canonique, 400 sans lire le corps :" + vus);

        long plafond = h.octetsDeLaConnexion();
        Reponse r4 = envoyer(p, b(tete(p, "POST", "/badge/login", o, json, "Content-Length: " + (plafond + 1))));
        String j4 = derniere(j);
        byte[] espaces = new byte[(int) plafond];
        Arrays.fill(espaces, (byte) ' ');
        Reponse r4b = envoyer(p, octets(tete(p, "POST", "/badge/login", o, json, "Content-Length: " + plafond), espaces));
        String j4b = derniere(j);
        ligne(plafond == 3775 && r4.code() == 400 && r4.ms() < 1500 && j4.contains("plafond") && r4b.code() == 400
                && j4b.contains("motif 7"), "HC04", "corps", "plafond " + plafond + " octets (Hote.octetsDeLaConnexion,"
                + " 3 775 attendus) : un de plus, sans corps envoye : " + r4.dire() + " (rien lu : pas d'attente du"
                + " corps) ; le plafond juste, " + plafond + " espaces : lu, puis refuse par le lecteur (" + r4b.dire()
                + ", motif 7 au journal)");

        Reponse r5 = envoyer(p, octets(tete(p, "POST", "/badge/login", o, json, "Transfer-Encoding: chunked"), c));
        Reponse r5b = envoyer(p, octets(tete(p, "POST", "/badge/login", o, json, n, "Transfer-Encoding: chunked"), c));
        ligne(r5.code() == 400 && r5b.code() == 400 && derniere(j).contains("Transfer-Encoding"), "HC05", "corps",
                "Transfer-Encoding seul : " + r5.dire() + " ; avec Content-Length : " + r5b.dire());

        Reponse t1 = envoyer(p, octets(tete(p, "POST", "/badge/login", o, n), c));
        Reponse t2 = envoyer(p, octets(tete(p, "POST", "/badge/login", o, json, json, n), c));
        Reponse t3 = envoyer(p, octets(tete(p, "POST", "/badge/login", o, "Content-Type: text/plain", n), c));
        Reponse t4 = envoyer(p, octets(tete(p, "POST", "/badge/login", o, "Content-Type: application/json;charset=utf-8",
                n), c));
        Reponse t5 = envoyer(p, octets(tete(p, "POST", "/badge/login", o, "Content-Type: Application/JSON", n), c));
        byte[] vide = b("{}");
        Reponse t6 = envoyer(p, octets(tete(p, "POST", "/badge/login", o, "Content-Type: application/json;"
                + " charset=utf-8", "Content-Length: 2"), vide));
        ligne(t1.code() == 400 && t2.code() == 400 && t3.code() == 400 && t4.code() == 400 && t5.code() == 400
                && t6.code() == 400 && derniere(j).contains("motif 10"), "HC08", "corps", "Content-Type absent : "
                + t1.dire() + " ; double : " + t2.dire() + " ; text/plain : " + t3.dire() + " ; sans espace avant charset : "
                + t4.dire() + " ; Application/JSON : " + t5.dire() + " ; temoin `application/json; charset=utf-8` et le"
                + " corps {} : lu, refuse par le lecteur, motif 10 (" + t6.dire() + ")");

        Reponse x = envoyer(p, octets(tete(p, "POST", "/badge/login", o, json, n, "Expect: 100-continue"), c));
        ligne(x.code() == 400 && derniere(j).contains("Expect"), "HC09", "corps", "Expect: 100-continue : " + x.dire());

        long n0 = h.instanciations();
        Reponse g1 = envoyer(p, b(tete(p, "POST", "/notes", o, json, "Content-Length: 1000000")));
        Reponse g2 = envoyer(p, b(tete(p, "GET", "/notes", "Sec-Fetch-Site: same-origin", "Content-Length: 1000000")));
        Reponse g3 = envoyer(p, b(tete(p, "DELETE", "/notes/" + java.util.UUID.randomUUID(), o, "Content-Length:"
                + " 1000000")));
        ligne(g1.code() == 401 && g2.code() == 401 && g3.code() == 401 && g1.ms() < 1500 && g2.ms() < 1500
                && g3.ms() < 1500 && "Badge".equals(g1.entete("www-authenticate")) && h.instanciations() == n0, "HC14",
                "corps", "sans session, un corps de 1 000 000 octets annonce et non envoye : POST /notes " + g1.dire()
                + ", GET /notes " + g2.dire() + ", DELETE /notes/<uuid> " + g3.dire() + " (rien lu ; WWW-Authenticate: "
                + g1.entete("www-authenticate") + ") ; instances du module : " + n0 + " puis " + h.instanciations());
    }

    /** BD70, HC01, BD79, BD73, BD74, BD75 à BD75d, BD72, BD76, BD80, BD81, HC07, HC10, HC15. */
    private static void connexions(int p, Hote h, ByteArrayOutputStream j) throws Exception {
        String o = origine(p);
        String meme = "Sec-Fetch-Site: same-origin";
        Reponse r = envoyer(p, connexion(p, corpsDe(A, MDP)));
        List<String> sc = r.toutes("set-cookie");
        String sA = pose(r, SESSION);
        pose(r, APPAREIL);
        String jA = jetonDu(r);
        boolean exact = sc.size() == 2 && sc.get(0).matches("__Host-badge=[A-Za-z0-9_-]{86}; Path=/; Secure; HttpOnly;"
                + " SameSite=Strict") && sc.get(1).matches("__Host-appareil=[A-Za-z0-9_-]{86}; Max-Age=2592000; Path=/;"
                + " Secure; HttpOnly; SameSite=Strict");
        ligne(r.code() == 200 && exact && jA != null && !jA.equals(sA) && !r.texte().contains(sA)
                && "no-store".equals(r.entete("cache-control")) && derniere(j).contains("cause 0"), "BD70", "badge",
                "A se connecte par HTTP : " + r.dire() + " ; deux Set-Cookie aux attributs exacts (l'appareil) : " + exact + " ; le corps est le jeton contre les requetes forgees (43 caracteres, autre que la"
                + " session, qui n'est dans aucun corps) : " + (jA != null) + " ; Cache-Control: no-store");

        byte[] espace = b(" { \"password\" :\t\"" + MDP + "\" ,\r\n \"email\" : \"http-b\\u0040essai.fr\" } \n");
        Reponse r1 = envoyer(p, connexion(p, espace));
        String sB = pose(r1, SESSION);
        String jB = jetonDu(r1);
        ligne(r1.code() == 200 && sB != null && jB != null, "HC01", "corps", "un corps exact, les cles dans l'autre"
                + " ordre, des espaces de chaque sorte et un echappement \\u0040 dans l'adresse : " + r1.dire());

        Reponse k1 = jeton(p, meme);
        Reponse k2 = jeton(p, meme, "Cookie: " + SESSION + "=" + sA);
        Reponse k3 = jeton(p, o, "Cookie: " + SESSION + "=" + sA);
        Reponse k4 = jeton(p, "Cookie: " + SESSION + "=" + sA);
        Reponse k5 = jeton(p, "Sec-Fetch-Site: none", "Cookie: " + SESSION + "=" + sA);
        ligne(k1.code() == 401 && "Badge".equals(k1.entete("www-authenticate")) && k2.code() == 200
                && k2.texte().equals("\"" + jA + "\"") && k3.code() == 200 && k4.code() == 403 && k5.code() == 403
                && "no-store".equals(k2.entete("cache-control")), "BD79", "badge", "GET /badge sans session : " + k1.dire()
                + " ; avec la session de A et Sec-Fetch-Site: same-origin : " + k2.dire() + ", le jeton de la connexion ;"
                + " avec Origin : " + k3.dire() + " ; sans l'un ni l'autre : " + k4.dire() + " ; Sec-Fetch-Site: none : "
                + k5.dire());

        String invente = invente('Q');
        Reponse f1 = envoyer(p, connexion(p, corpsDe(C, MDP), "Cookie: " + SESSION + "=" + invente));
        String sC1 = pose(f1, SESSION);
        jetonDu(f1);
        Reponse f2 = jeton(p, meme, "Cookie: " + SESSION + "=" + invente);
        ligne(f1.code() == 200 && sC1 != null && !sC1.equals(invente) && f2.code() == 401, "BD73", "badge", "la fixation :"
                + " un cookie invente presente a la connexion (" + f1.dire() + ") : la reponse en pose un autre ; l'invente"
                + " reste sans valeur (GET /badge : " + f2.dire() + ")");

        Reponse f3 = envoyer(p, connexion(p, corpsDe(C, MDP), "Cookie: " + SESSION + "=" + sC1));
        String sC2 = pose(f3, SESSION);
        String jC = jetonDu(f3);
        Reponse f4 = jeton(p, meme, "Cookie: " + SESSION + "=" + sC1);
        Reponse f5 = jeton(p, meme, "Cookie: " + SESSION + "=" + sC2);
        ligne(f3.code() == 200 && sC2 != null && !sC2.equals(sC1) && f4.code() == 401 && f5.code() == 200, "BD74",
                "badge", "se reconnecter avec la session ouverte presentee (" + f3.dire() + ") : l'ancienne est fermee"
                + " (GET /badge : " + f4.dire() + "), la neuve vaut (" + f5.dire() + ") ; condition 4");

        String cA = "Cookie: " + SESSION + "=" + sA;
        Reponse d1 = envoyer(p, b(tete(p, "POST", "/badge/logout", o, cA)));
        Reponse d1b = jeton(p, meme, cA);
        Reponse d2 = envoyer(p, b(tete(p, "POST", "/badge/logout", o, cA, "Badge-Jeton: " + invente('Z'))));
        Reponse d3 = envoyer(p, b(tete(p, "POST", "/badge/logout", cA, "Badge-Jeton: " + jA)));
        Reponse d4 = envoyer(p, octets(tete(p, "POST", "/badge/logout", o, cA, "Badge-Jeton: " + jA, "Content-Length: 2"),
                b("{}")));
        Reponse d5 = envoyer(p, b(tete(p, "POST", "/badge/logout", o, cA, "Badge-Jeton: " + jA)));
        List<String> efface = d5.toutes("set-cookie");
        Reponse d6 = jeton(p, meme, cA);
        Reponse d7 = envoyer(p, b(tete(p, "POST", "/badge/logout", o, cA, "Badge-Jeton: " + jA)));
        ligne(d1.code() == 403 && d1b.code() == 200 && d2.code() == 403 && d3.code() == 403 && d4.code() == 400
                && d5.code() == 200 && efface.equals(List.of(SESSION + "=; Max-Age=0" + ATTRIBUTS)) && d6.code() == 401
                && d7.code() == 401, "BD75", "badge", "la deconnexion : sans jeton " + d1.dire() + " (la session reste : "
                + d1b.dire() + ") ; un autre jeton " + d2.dire() + " ; sans Origin ni Sec-Fetch-Site " + d3.dire() + " ; avec"
                + " un corps " + d4.dire() + " ; avec le jeton " + d5.dire() + " et " + efface + " ; ensuite le cookie : "
                + d6.dire() + " ; une seconde deconnexion : " + d7.dire());

        // Un navigateur envoie `Content-Length: 0` sur un POST sans corps : la déconnexion, et elle seule, l'admet.
        String cC = "Cookie: " + SESSION + "=" + sC2;
        String xC = "Badge-Jeton: " + jC;
        String[][] refusees = {{"Content-Length: 2", "{}"}, {"Content-Length: 2", ""}, {"Content-Length: 1", "0"},
            {"Content-Length: 0\r\nContent-Length: 0", ""}, {"Content-Length: 0\r\nContent-Length: 2", "{}"},
            {"Content-Length: 2\r\nContent-Length: 0", "{}"}, {"Content-Length: 0, 0", ""}, {"Content-Length: 0,2", "{}"},
            {"Content-Length: 00", ""}, {"Content-Length: +0", ""}, {"Content-Length: -0", ""}, {"Content-Length: 0x0", ""},
            {"Content-Length: 0 0", ""}, {"Content-Length: 0.0", ""}, {"Content-Length:", ""},
            {"Transfer-Encoding: chunked", "2\r\n{}\r\n0\r\n\r\n"}, {"Transfer-Encoding: identity", ""},
            {"Content-Length: 0\r\nTransfer-Encoding: chunked", "0\r\n\r\n"}};
        StringBuilder admises = new StringBuilder();
        for (String[] x : refusees) {
            Reponse z = envoyer(p, octets(tete(p, "POST", "/badge/logout", o, cC, xC, x[0]), b(x[1])));
            if (z.code() != 400 || !z.toutes("set-cookie").isEmpty()) {
                admises.append(" ; ").append(x[0].replace("\r\n", " | ")).append(" : ").append(z.code());
            }
        }
        Reponse d8 = jeton(p, meme, cC);
        Reponse d9 = jeton(p, meme, cC, "Content-Length: 0");
        Reponse d10 = envoyer(p, b(tete(p, "GET", "/notes", meme, cC, "Content-Length: 0")));
        ligne(admises.length() == 0 && d8.code() == 200 && d9.code() == 400 && d10.code() == 400, "BD75b", "badge", "la"
                + " deconnexion, la session et le jeton bons, refuse (400, aucun cookie efface) " + refusees.length + " annonces"
                + " de longueur : autre que 0, repetee, a plusieurs valeurs, 0 ecrit autrement, vide, Transfer-Encoding ;"
                + " admises a tort : " + (admises.length() == 0 ? "aucune" : admises.substring(3)) + " ; la session vit encore : "
                + d8.dire() + " ; Content-Length: 0 ailleurs : GET /badge " + d9.dire() + ", GET /notes " + d10.dire());
        Reponse d11 = envoyer(p, b(tete(p, "POST", "/badge/logout", o, cC, "Content-Length: 0")));
        Reponse d12 = envoyer(p, b(tete(p, "POST", "/badge/logout", cC, xC, "Content-Length: 0")));
        Reponse d13 = envoyer(p, b(tete(p, "POST", "/badge/logout", o, cC, xC, "Content-Length: 0")));
        Reponse d14 = jeton(p, meme, cC);
        ligne(d11.code() == 403 && d12.code() == 403 && d13.code() == 200 && d13.texte().equals("true")
                && d13.toutes("set-cookie").equals(List.of(SESSION + "=; Max-Age=0" + ATTRIBUTS)) && d14.code() == 401, "BD75c",
                "badge", "la deconnexion comme un navigateur l'envoie (un seul Content-Length: 0) : sans jeton " + d11.dire()
                + " ; sans Origin ni Sec-Fetch-Site " + d12.dire() + " ; avec les deux " + d13.dire() + ", le cookie efface ;"
                + " ensuite le cookie : " + d14.dire());
        // Rien de ce qui suit la tête n'est lu comme un corps ni comme une requête : la seconde fermerait la session de B.
        Reponse f6 = envoyer(p, connexion(p, corpsDe(C, MDP)));
        String cC3 = "Cookie: " + SESSION + "=" + pose(f6, SESSION);
        String xC3 = "Badge-Jeton: " + jetonDu(f6);
        String deB = tete(p, "POST", "/badge/logout", o, "Cookie: " + SESSION + "=" + sB, "Badge-Jeton: " + jB);
        Reponse d15 = envoyer(p, b(tete(p, "POST", "/badge/logout", o, cC3, xC3, "Content-Length: 0") + deB));
        int etats = d15.brut().split("HTTP/1\\.1 ", -1).length - 1;
        Reponse d16 = jeton(p, meme, "Cookie: " + SESSION + "=" + sB);
        // Les espaces autour de la valeur n'en font pas partie (RFC 9110, 5.5) : Serveur.entete les ôte pour tout en-tête.
        Reponse d17 = envoyer(p, b(tete(p, "POST", "/badge/logout", o, "Content-Length:  0 ")));
        ligne(f6.code() == 200 && d15.code() == 200 && etats == 1 && "close".equals(d15.entete("connection"))
                && d16.code() == 200 && d17.code() == 401, "BD75d", "badge", "Content-Length: 0 suivi, dans le meme envoi, de"
                + " la deconnexion de B : " + d15.dire() + " ; lignes d'etat recues : " + etats + ", Connection: "
                + d15.entete("connection") + " ; la session de B vit encore : " + d16.dire() + " ; des espaces autour du 0"
                + " (hors de la valeur, RFC 9110) : " + d17.dire() + ", refusee faute de session");

        long n0 = h.instanciations();
        String cB = "Cookie: " + SESSION + "=" + sB;
        // une route connected exige la preuve de même origine, GET compris (BD84) ; ces requêtes la donnent, pour atteindre la
        // session.
        Reponse b1 = envoyer(p, b(tete(p, "GET", "/notes", meme)));
        Reponse b2 = envoyer(p, b(tete(p, "GET", "/notes", meme, "Cookie: " + SESSION + "=" + invente('R'))));
        Reponse b3 = envoyer(p, b(tete(p, "GET", "/notes", meme, "Cookie: " + SESSION + "=" + sB.substring(1))));
        Reponse b4 = envoyer(p, b(tete(p, "GET", "/notes", meme, "Cookie: " + SESSION + "=" + invente('R') + "; "
                + SESSION + "=" + sB)));
        Reponse b5 = envoyer(p, b(tete(p, "GET", "/notes", meme, "Cookie: __host-badge=" + sB)));
        Reponse b6 = envoyer(p, b(tete(p, "GET", "/notes", meme, "Cookie: autre=1", cB)));
        Reponse b7 = envoyer(p, b(tete(p, "GET", "/notes", meme, cA)));
        Reponse b8 = envoyer(p, b(tete(p, "GET", "/notes", meme, "Cookie: autre=1; " + SESSION + "=" + sB + "; x=y")));
        Reponse b9 = envoyer(p, b(tete(p, "POST", "/notes", o, cB)));
        Reponse b10 = envoyer(p, b(tete(p, "POST", "/notes", o, cB, "Badge-Jeton: " + jB)));
        long n1 = h.instanciations();
        // POST /notes est servi ; avec le jeton et sans corps, 400 (un corps est exigé), le module pas appelé.
        ligne(b1.code() == 401 && "Badge".equals(b1.entete("www-authenticate")) && b2.code() == 401 && b3.code() == 401
                && b4.code() == 400 && b5.code() == 400 && b6.code() == 400 && b7.code() == 401 && b8.code() == 501
                && b9.code() == 403 && b10.code() == 400 && n1 == n0, "BD72", "badge", "GET /notes (connected) : sans"
                + " cookie " + b1.dire() + " ; inconnu " + b2.dire() + " ; mal forme (42 caracteres) " + b3.dire() + " ; en"
                + " double " + b4.dire() + " (400) ; le nom en"
                + " minuscules " + b5.dire() + " ; deux en-tetes Cookie " + b6.dire() + " ; ferme " + b7.dire() + " ; la"
                + " session de B parmi d'autres cookies " + b8.dire() + " (admise, pas servie : un module sans --http) ; POST"
                + " /notes sans jeton " + b9.dire() + ", avec le jeton et sans corps " + b10.dire() + " (servie,"
                + " le corps exige) ; instances du module : " + n0 + " puis " + n1);
        nonVerifie("BD72e", "badge", "un cookie echu (12 h, ou 15 min sans usage) : pas joue ICI par HTTP (il"
                + " faudrait attendre) ; mesure une fois, sur une variante (session 2 min,"
                + " inactivite 1 min) : 401 a 115 s apres 70 s sans requete ; avec une requete toutes les 25 s, vivante a"
                + " 116 s, 401 a 123 s ; l'echeance est jouee sur le magasin, horloges donnees (EssaisBadge, tester.ps1), et le"
                + " serveur ne lit la session que par Sessions.trouver (lu dans le source, EC61)");

        Reponse a1 = envoyer(p, octets(tete(p, "POST", "/badge/login", "Origin: http://127.0.0.1:" + (p == 1 ? 2 : 1),
                "Content-Type: application/json", "Content-Length: " + corpsDe(A, MDP).length), corpsDe(A, MDP)));
        Reponse a2 = envoyer(p, octets(tete(p, "POST", "/badge/login", "Sec-Fetch-Site: same-site",
                "Content-Type: application/json", "Content-Length: " + corpsDe(A, MDP).length), corpsDe(A, MDP)));
        Reponse a3 = envoyer(p, octets(tete(p, "POST", "/badge/login", "Content-Type: application/json",
                "Content-Length: " + corpsDe(A, MDP).length), corpsDe(A, MDP)));
        ligne(a1.code() == 403 && a2.code() == 403 && a3.code() == 403 && a1.toutes("set-cookie").isEmpty(), "BD76",
                "badge", "la connexion controle l'origine : un Origin d'un autre port " + a1.dire() + " ; Sec-Fetch-Site:"
                + " same-site " + a2.dire() + " ; ni l'un ni l'autre " + a3.dire());

        Reponse e1 = envoyer(p, connexion(p, corpsDe(U, MDP)));
        String j1 = derniere(j);
        Reponse e2 = envoyer(p, connexion(p, corpsDe(D, FAUX)));
        String j2 = derniere(j);
        Reponse e3 = envoyer(p, connexion(p, corpsDe(D, "court")));
        String j3 = derniere(j);
        long plancher = Serveur.PLANCHER_D_UN_REFUS;
        ligne(e1.code() == 401 && e1.sansDate().equals(e2.sansDate()) && e2.sansDate().equals(e3.sansDate()) && e1.ms() >= plancher
                && e2.ms() >= plancher && e3.ms() >= plancher && j1.contains("cause 2") && j2.contains("cause 3")
                && j3.contains("cause 1"), "BD80", "badge", "une adresse sans compte " + e1.dire() + ", un mauvais mot de"
                + " passe " + e2.dire() + ", un mot de passe trop court " + e3.dire() + " : la meme reponse, octet pour"
                + " octet (" + e1.brut().length() + " octets), chacune apres la duree plancher de " + plancher + " ms ;"
                + " le journal seul dit les causes 2, 3 et 1");

        long pas = Serveur.PAS_D_UN_REFUS;
        long[][] table = {{0, 1000}, {999, 1000}, {1000, 1000}, {1001, 1500}, {1100, 1500}, {1300, 1500}, {1418, 1500},
            {1500, 1500}, {1501, 2000}, {2400, 2500}, {4999, 5000}};
        boolean dansLaTable = true;
        for (long[] c : table) {
            dansLaTable &= Serveur.finDUnRefus(c[0]) == c[1];
        }
        boolean partout = true;
        for (long x = 0; x <= 6000; x++) {
            long f = Serveur.finDUnRefus(x);
            partout &= f >= Math.max(x, plancher) && (f - plancher) % pas == 0 && (x <= plancher || f - x < pas);
        }
        byte[] selDeMesure = new byte[16];
        new java.security.SecureRandom().nextBytes(selDeMesure);
        long m0 = System.nanoTime();
        Empreintes.deriver(b(FAUX), selDeMesure, Empreintes.PLAFOND, 32);
        long mesure = ms(m0);
        Reponse g1 = envoyer(p, connexion(p, corpsDe(G, FAUX)));
        String jg = derniere(j);
        long auPalier = (g1.ms() - plancher) % pas;
        ligne(dansLaTable && partout && g1.code() == 401 && g1.sansDate().equals(e2.sansDate()) && jg.contains("cause 3")
                && g1.ms() >= plancher && auPalier < 100, "BD80b", "badge", "le depart d'un refus (Serveur.finDUnRefus) : la table et 0 a 6 000 ms, le palier de " + pas + " ms au-dessus, " + plancher + " au"
                + " moins : " + (dansLaTable && partout) + " ; mesure : une verification a " + Empreintes.PLAFOND
                + " iterations prend ici " + mesure + " ms (le palier attendu : " + Serveur.finDUnRefus(mesure) + " ms) ;"
                + " G, empreinte au plafond, un mauvais mot de passe : " + g1.dire() + ", " + auPalier + " ms apres un"
                + " palier, la meme reponse que BD80 octet pour octet, cause 3 au journal");

        Reponse q1 = jeton(p, meme, "X-Rien: 1");
        Reponse q2 = envoyer(p, b(tete(p, "GET", "/badge?session=" + sB, meme)));
        Reponse q3 = envoyer(p, b(tete(p, "GET", "/notes?session=" + sB, meme)));
        ligne(q1.code() == 401 && q2.code() == 404 && q3.code() == 401, "BD81", "badge", "une session dans l'adresse n'est"
                + " jamais lue : GET /badge?session=<celle de B> " + q2.dire() + " (pas la route fixe : egalite exacte) ;"
                + " GET /notes?session=<celle de B> " + q3.dire());

        byte[] seconde = b(tete(p, "GET", "/badge", meme, cB));
        byte[] premiere = connexion(p, corpsDe(D, MDP));
        Reponse s1 = envoyer(p, octets(new String(premiere, StandardCharsets.ISO_8859_1), seconde));
        pose(s1, SESSION);
        jetonDu(s1);
        int lignesDEtat = s1.brut().split("HTTP/1\\.1 ", -1).length - 1;
        ligne(s1.code() == 200 && lignesDEtat == 1, "HC07", "corps", "une connexion suivie, dans le meme envoi, d'une"
                + " seconde requete : " + s1.dire() + " ; lignes d'etat recues : " + lignesDEtat + " (Connection: close ;"
                + " la seconde n'est jamais lue comme une requete)");

        Reponse c1 = envoyer(p, octets(tete(p, "GET", "/badge", meme, cB, "Content-Length: 2"), b("{}")));
        Reponse c2 = envoyer(p, octets(tete(p, "GET", "/notes", meme, cB, "Content-Length: 2"), b("{}")));
        ligne(c1.code() == 400 && c2.code() == 400, "HC10", "corps", "un corps sur GET /badge : " + c1.dire() + " ; sur GET"
                + " /notes avec la session de B : " + c2.dire() + " (le module n'en lit pas)");

        String[] autres = {"GET /badge/login", "POST /badge", "POST /badge/login/", "POST /BADGE/LOGIN",
            "POST /badge/login?x=1", "GET /badge/", "DELETE /badge/logout", "POST /badge/Logout"};
        StringBuilder vus = new StringBuilder();
        boolean tous = true;
        byte[] corps = corpsDe(D, MDP);
        for (String x : autres) {
            String[] mc = x.split(" ");
            Reponse z = envoyer(p, octets(tete(p, mc[0], mc[1], o, "Content-Type: application/json", "Content-Length: "
                    + corps.length), corps));
            boolean bon = z.code() == 404 && !derniere(j).contains("cause");
            tous &= bon;
            vus.append(" ; ").append(x).append(" ").append(z.code()).append(bon ? "" : " (faux)");
        }
        ligne(tous, "HC15", "corps", "l'hote ne sert aucune autre route a lui et ne lit aucun autre corps : chaque voisine"
                + " des routes fixes, avec un corps de connexion, est 404 sans appel du badge" + vus);
    }

    /** HC06, HC11, HC16 : les délais. */
    private static void delais(int p, ByteArrayOutputStream j) throws Exception {
        byte[] corps = corpsDe(D, MDP);
        String t = tete(p, "POST", "/badge/login", origine(p), "Content-Type: application/json", "Content-Length: "
                + corps.length);
        Reponse r1 = envoyer(p, new byte[][] {octets(t, Arrays.copyOf(corps, 10))}, new long[] {0});
        String j1 = derniere(j);
        ligne(r1.code() == 408 && r1.ms() >= Serveur.DELAI_DE_LA_TETE - 100 && j1.contains("corps non recu")
                && !j1.contains("cause"), "HC06", "corps", "un corps plus court qu'annonce (10 octets sur " + corps.length
                + ") : " + r1.dire() + " ; rien n'est appele (aucune cause au journal)");

        byte[][] morceaux = new byte[11][];
        long[] heures = new long[11];
        morceaux[0] = b(t);
        for (int k = 0; k < 10; k++) {
            morceaux[k + 1] = Arrays.copyOfRange(corps, k * corps.length / 10, (k + 1) * corps.length / 10);
            heures[k + 1] = 900L * (k + 1);
        }
        Reponse r2 = envoyer(p, morceaux, heures);
        ligne(r2.code() == 408 && r2.ms() >= Serveur.DELAI_DE_LA_TETE - 100 && r2.ms() < Serveur.DELAI_DE_LA_TETE + 2000,
                "HC11", "corps", "la tete tout de suite, puis le corps en dix morceaux, un toutes les 900 ms : " + r2.dire()
                + " (le delai de " + Serveur.DELAI_DE_LA_TETE + " ms couvre la tete et le corps ensemble)");

        Reponse r3 = envoyer(p, new byte[][] {new byte[0]}, new long[] {0});
        ligne(r3.code() == 408 && r3.ms() >= Serveur.DELAI_DU_PREMIER_OCTET - 50 && r3.ms() < 2000
                && derniere(j).contains("aucun octet en"), "HC16", "corps", "une connexion qui n'envoie rien, avec badge : " + r3.dire()
                + " (" + Serveur.DELAI_DU_PREMIER_OCTET + " ms pour le premier octet)");
        connexionsMuettes(p);
    }

    /** Une connexion muette. */
    static Socket muette(int p) throws Exception {
        for (int essai = 0;; essai++) {
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), p), 2000);
                return s;
            } catch (java.net.ConnectException e) {
                s.close();
                if (essai == 20) {
                    throw e;
                }
                Thread.sleep(5);
            }
        }
    }

    /** Tous les lecteurs sont tenus : elle attend le délai du premier octet (0,5 s), et rien de plus. */
    private static void connexionsMuettes(int p) throws Exception {
        List<Socket> muettes = new ArrayList<>();
        try {
            for (int k = 0; k < Serveur.LECTEURS; k++) {
                Socket s = muette(p);
                muettes.add(s);
                s.setSoTimeout(5000);
            }
            Reponse r = envoyer(p, b(tete(p, "GET", "/nulle-part")));
            int dites = 0;
            for (Socket s : muettes) {
                dites += lire(s.getInputStream().readAllBytes(), 0).code() == 408 ? 1 : 0;
            }
            ligne(r.code() == 404 && r.ms() >= Serveur.DELAI_DU_PREMIER_OCTET - 200 && r.ms() < 2 * Serveur.DELAI_DU_PREMIER_OCTET - 100
                    && dites == Serveur.LECTEURS, "HC16b",
                    "corps", Serveur.LECTEURS + " connexions muettes laissees ouvertes, puis une requete ordinaire : " + r.dire()
                    + " (de 300 a 900 attendues) ; 408 recus par les muettes : " + dites);
        } finally {
            for (Socket s : muettes) {
                s.close();
            }
        }
    }

    /** BD76b, BD77 à BD77e : le limiteur par HTTP, sur un hôte du banc (son limiteur se lit). */
    private static void limiteur() throws Exception {
        Hote h = duBanc();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        Hote.Limiteur lim = h.limiteur();
        int n0 = lim.enTout();
        byte[] corps = corpsDe(E, MDP);
        int refusees = 0;
        for (int k = 0; k < 25; k++) {
            String entete = k < 10 ? "Origin: http://127.0.0.1:" + (p == 1 ? 2 : 1) : k < 20 ? "Sec-Fetch-Site: same-site"
                    : "X-Rien: 1";
            Reponse r = envoyer(p, octets(tete(p, "POST", "/badge/login", entete, "Content-Type: application/json",
                    "Content-Length: " + corps.length), corps));
            refusees += r.code() == 403 ? 1 : 0;
        }
        ligne(refusees == 25 && lim.enTout() == n0, "BD76b", "limiteur", "25 connexions dont l'origine est refusee (10"
                + " Origin d'un autre port, 10 Sec-Fetch-Site: same-site, 5 sans l'un ni l'autre) : " + refusees + " fois 403"
                + " ; essais comptes en tout : " + n0 + " puis " + lim.enTout() + " (condition 1 : aucun)");

        Reponse ok = envoyer(p, connexion(p, corpsDe(E, MDP)));
        String dE = pose(ok, APPAREIL);
        pose(ok, SESSION);
        jetonDu(ok);
        int refus = 0;
        for (int k = 0; k < 4; k++) {
            refus += envoyer(p, connexion(p, corpsDe(E, FAUX))).code() == 401 ? 1 : 0;
        }
        Reponse l1 = envoyer(p, connexion(p, corpsDe(E, FAUX)));
        int inconnus = 0;
        for (int k = 0; k < 5; k++) {
            inconnus += envoyer(p, connexion(p, corpsDe(U, FAUX))).code() == 401 ? 1 : 0;
        }
        Reponse l2 = envoyer(p, connexion(p, corpsDe(U, FAUX)));
        ligne(ok.code() == 200 && dE != null && refus == 4 && l1.code() == 429 && inconnus == 5 && l2.code() == 429
                && l1.sansDate().equals(l2.sansDate()), "BD77", "limiteur", "E se connecte (" + ok.dire() + "), puis 4 mauvais"
                + " mots de passe (401) : le 6e essai de son adresse " + l1.dire() + " ; une adresse sans compte, 5 essais"
                + " (401), le 6e " + l2.dire() + " : la meme reponse, octet pour octet");

        Reponse w1 = envoyer(p, connexion(p, corpsDe(E, MDP), "Cookie: " + APPAREIL + "=" + dE));
        String dE2 = pose(w1, APPAREIL);
        pose(w1, SESSION);
        jetonDu(w1);
        ligne(w1.code() == 200 && dE2 != null && !dE2.equals(dE), "BD77b", "limiteur", "la file de l'adresse de E pleine :"
                + " E avec son jeton d'appareil se connecte (" + w1.dire() + ") ; le jeton est remplace");

        Reponse w2 = envoyer(p, connexion(p, corpsDe(E, MDP), "Cookie: " + APPAREIL + "=" + dE));
        Reponse w3 = envoyer(p, connexion(p, corpsDe(F, MDP), "Cookie: " + APPAREIL + "=" + dE2));
        pose(w3, SESSION);
        pose(w3, APPAREIL);
        jetonDu(w3);
        ligne(w2.code() == 429 && w3.code() == 200, "BD77c", "limiteur", "l'ancien jeton d'appareil de E ne vaut plus : "
                + w2.dire() + " (la file de l'adresse) ; le jeton de E pour une autre adresse (F) ne donne pas sa file a"
                + " lui : compte dans celle de F et en tout, " + w3.dire());

        int k = 0;
        while (lim.aDeLaPlace()) {
            lim.essayer("remplissage-" + k++);
        }
        int plein = lim.enTout();
        Reponse x1 = envoyer(p, b(tete(p, "POST", "/badge/login", origine(p), "Content-Type: application/json",
                "Content-Length: 60")));
        ligne(x1.code() == 429 && x1.ms() < 1500 && lim.enTout() == plein && derniere(j).contains("corps non lu"), "BD77d",
                "limiteur", "le plafond en tout plein (" + plein + " essais) : une connexion sans jeton d'appareil, son"
                + " corps annonce et non envoye, " + x1.dire() + " : refusee avant le corps (rien lu), rien compte ; essais en tout ensuite : " + lim.enTout());

        Reponse x2 = envoyer(p, connexion(p, corpsDe(E, MDP), "Cookie: " + APPAREIL + "=" + dE2));
        pose(x2, SESSION);
        pose(x2, APPAREIL);
        jetonDu(x2);
        ligne(x2.code() == 200, "BD77e", "limiteur", "le plafond en tout plein : E avec son jeton d'appareil se connecte"
                + " encore (" + x2.dire() + ") : un tiers qui remplit le seau n'empeche pas sa reconnexion");
    }

    /**
     * BD77f et BD77g, sur un hôte du banc neuf : une suite de connexions réussies, chacune avec les cookies rendus par
     * la précédente, reste dans UNE file (la 6e répond 429, sans calcul) ; la voie des appareils a son plafond en
     * tout, à part de l'autre, et un essai qu'il refuse ne passe pas par l'autre voie.
     */
    private static void appareils() throws Exception {
        Hote h = duBanc();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        Hote.Limiteur lim = h.limiteur();
        Empreintes e = h.empreintes();
        Reponse r0 = envoyer(p, connexion(p, corpsDe(E, MDP)));
        String s = pose(r0, SESSION);
        String d = pose(r0, APPAREIL);
        jetonDu(r0);
        long c0 = e.calculs();
        int reussies = 0;
        int n = 0;
        Reponse rn = r0;
        for (int k = 1; k <= 20 && n == 0; k++) {
            rn = envoyer(p, connexion(p, corpsDe(E, MDP), "Cookie: " + SESSION + "=" + s + "; " + APPAREIL + "=" + d));
            if (rn.code() == 200) {
                reussies++;
                s = pose(rn, SESSION);
                d = pose(rn, APPAREIL);
                jetonDu(rn);
            } else {
                n = k;
            }
        }
        String jn = derniere(j);
        long calculs = e.calculs() - c0;
        ligne(r0.code() == 200 && reussies == 5 && n == 6 && rn.code() == 429 && jn.contains("cause 5") && calculs == 5
                && lim.parLesAppareils() == 5 && lim.enTout() == 1, "BD77f", "limiteur", "E se connecte sans jeton ("
                + r0.dire() + "), puis jusqu'a 20 fois avec les cookies rendus par la connexion precedente : " + reussies
                + " reussies, la " + n + "e " + rn.dire() + " (" + jn.substring(Math.max(0, jn.indexOf("cause"))) + ") ;"
                + " calculs pendant la suite : " + calculs + " (aucun pour le 429) ; essais de la voie des appareils : "
                + lim.parLesAppareils() + ", essais en tout sans jeton : " + lim.enTout() + " (le jeton"
                + " neuf herite de la file de l'ancien)");

        Reponse f0 = envoyer(p, connexion(p, corpsDe(F, MDP)));
        pose(f0, SESSION);
        String dF = pose(f0, APPAREIL);
        jetonDu(f0);
        int k = 0;
        while (lim.aDeLaPlacePourLesAppareils()) {
            lim.essayerParLAppareil("remplissage-appareil-" + k++);
        }
        long c1 = e.calculs();
        Reponse y1 = envoyer(p, connexion(p, corpsDe(F, MDP), "Cookie: " + APPAREIL + "=" + dF));
        String j1 = derniere(j);
        boolean autreVoie = lim.aDeLaPlace();
        long c2 = e.calculs();
        while (lim.aDeLaPlace()) {
            lim.essayer("remplissage-" + k++);
        }
        Reponse y2 = envoyer(p, b(tete(p, "POST", "/badge/login", origine(p), "Content-Type: application/json",
                "Content-Length: 60", "Cookie: " + APPAREIL + "=" + dF)));
        String j2 = derniere(j);
        ligne(f0.code() == 200 && dF != null && y1.code() == 429 && j1.contains("cause 5") && autreVoie && c2 == c1
                && y2.code() == 429 && y2.ms() < 1500 && j2.contains("corps non lu") && lim.parLesAppareils() == 30,
                "BD77g", "limiteur", "la voie des appareils pleine (" + lim.parLesAppareils() + " essais dans la minute)"
                + " : F, avec le jeton d'appareil que sa connexion vient de poser, " + y1.dire() + " (cause 5, aucun"
                + " calcul) alors que le plafond sans jeton a de la place (" + autreVoie + ") : l'essai ne passe pas par"
                + " l'autre voie ; les deux pleines : " + y2.dire() + ", refusee avant le corps");
    }

    /**
     * BD84, sur un hôte du banc neuf : une route `connected` en GET exige la preuve de même origine avant tout : sans
     * elle, 403, ni le cookie ni la session ne sont lus (l'échéance d'inactivité ne bouge pas), le module n'est pas
     * appelé ; avec elle (Sec-Fetch-Site: same-origin, ou notre Origin), la session, puis 501.
     */
    private static void memeOrigineDesRoutes() throws Exception {
        Hote h = duBanc();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        Sessions magasin = h.sessions();
        Reponse r = envoyer(p, connexion(p, corpsDe(A, MDP)));
        String s = pose(r, SESSION);
        pose(r, APPAREIL);
        jetonDu(r);
        String c = "Cookie: " + SESSION + "=" + s;
        long n0 = h.instanciations();
        long u0 = magasin.dernierUsage(s);
        Thread.sleep(30);
        String[][] sans = {{c}, {c, "Sec-Fetch-Site: none"}, {c, "Sec-Fetch-Site: same-origin",
            "Sec-Fetch-Site: same-origin"}, {"Cookie: " + SESSION + "=" + s + "; " + SESSION + "=" + s}};
        String[] noms = {"sans Origin ni Sec-Fetch-Site", "Sec-Fetch-Site: none (une adresse tapee)", "deux"
            + " Sec-Fetch-Site: same-origin", "sans preuve, le cookie de session en double (400 avant : l'origine passe"
            + " avant le cookie)"};
        StringBuilder vus = new StringBuilder();
        boolean refuses = true;
        for (int k = 0; k < sans.length; k++) {
            Reponse x = envoyer(p, b(tete(p, "GET", "/notes", sans[k])));
            String jx = derniere(j);
            boolean bon = x.code() == 403 && jx.contains("sans Origin") && !jx.contains("cause")
                    && x.toutes("set-cookie").isEmpty() && x.entete("www-authenticate") == null;
            refuses &= bon;
            vus.append(" ; ").append(noms[k]).append(" : ").append(x.dire()).append(bon ? "" : " (faux)");
        }
        long u1 = magasin.dernierUsage(s);
        Reponse a1 = envoyer(p, b(tete(p, "GET", "/notes", c, "Sec-Fetch-Site: same-origin")));
        long u2 = magasin.dernierUsage(s);
        Thread.sleep(30);
        Reponse a2 = envoyer(p, b(tete(p, "GET", "/notes", c, origine(p))));
        long u3 = magasin.dernierUsage(s);
        long n1 = h.instanciations();
        ligne(r.code() == 200 && refuses && u0 > 0 && u1 == u0 && a1.code() == 501 && u2 > u1 && a2.code() == 501
                && u3 > u2 && n1 == n0, "BD84", "badge", "GET /notes (connected) avec la session de A, sans preuve de"
                + " meme origine" + vus + " (403, la raison au journal, aucune cause : la session n'est"
                + " pas lue) ; son dernier usage ensuite : " + (u1 == u0 ? "inchange" : "BOUGE") + " ; avec Sec-Fetch-Site:"
                + " same-origin " + a1.dire() + ", avec notre Origin " + a2.dire() + " (la session lue, son echeance"
                + " repoussee : " + (u2 > u1 && u3 > u2) + ") ; instances du module : " + n0 + " puis " + n1);
    }

    /**
     * JE02b (Hote.creerEnHttp appelé directement : le jeton y est recontrôlé) et JE12 (la tête d'une création, refusée
     * avant tout octet du corps) sont ajoutés ici.
     */
    private static void ecritures(Connection adm) throws Exception {
        Hote h = duBanc();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        String o = origine(p);
        String json = "Content-Type: application/json";
        String cinqCents = "Content-Length: 500";
        Reponse ra = envoyer(p, connexion(p, corpsDe(A, MDP)));
        String sA = pose(ra, SESSION);
        pose(ra, APPAREIL);
        String jA = jetonDu(ra);
        Reponse rb = envoyer(p, connexion(p, corpsDe(B, MDP)));
        String sB = pose(rb, SESSION);
        pose(rb, APPAREIL);
        String jB = jetonDu(rb);
        if (ra.code() != 200 || rb.code() != 200 || jA == null || jB == null) {
            throw new IllegalStateException("A ou B ne se connecte pas : " + ra.dire() + ", " + rb.dire());
        }
        String cA = "Cookie: " + SESSION + "=" + sA;
        String cB = "Cookie: " + SESSION + "=" + sB;
        String xA = "Badge-Jeton: " + jA;
        String xB = "Badge-Jeton: " + jB;
        String idA = identite(adm, A);
        String idB = identite(adm, B);
        String sqlAuteur = "SELECT \"author\"::text FROM \"public\".\"Note\" WHERE \"id\" = ?::uuid";
        String sqlTitre = "SELECT \"title\" FROM \"public\".\"Note\" WHERE \"id\" = ?::uuid";

        // JE01 : le cas admis de la deuxième partie du critère.
        int a0 = notesDe(adm, idA);
        long n0 = h.instanciations();
        Reponse w1 = envoyer(p, poste(p, "/notes", note("le titre de JE01, une valeur", "le corps de JE01, une valeur"),
                o, cA, xA));
        String l1 = derniere(j);
        String cle1 = cleDu(w1);
        long n1 = h.instanciations();
        int a1 = notesDe(adm, idA);
        String auteur = cle1 == null ? null : valeur(adm, sqlAuteur, cle1);
        String titre = cle1 == null ? null : valeur(adm, sqlTitre, cle1);
        ligne(w1.code() == 200 && cle1 != null && a1 == a0 + 1 && idA.equals(auteur) && "le titre de JE01, une valeur"
                .equals(titre) && n1 == n0 + 1 && "no-store".equals(w1.entete("cache-control"))
                && l1.contains(" POST /notes 200 rend ") && l1.endsWith(" : cause 0") && !l1.contains(idA), "JE01",
                "ecriture", "POST /notes par A, avec sa session, son jeton et un corps JSON : " + w1.dire() + " ; le corps de"
                + " la reponse est la cle creee (un uuid de version 4 entre guillemets) : " + (cle1 != null) + " ; notes de"
                + " A : " + a0 + " puis " + a1 + ", d'auteur A (l'identite de la session) : " + idA.equals(auteur) + ", le"
                + " titre envoye : " + (titre != null) + " ; instances du module : +" + (n1 - n0) + " ; la ligne de la"
                + " requete au journal, sans l'identite : " + !l1.contains(idA));

        // JE02 : le jeton absent, vide, faux, celui d'une autre session, en double ; la tête seule (un corps annoncé,
        // jamais envoyé) : le refus part avant tout octet du corps, le module n'est pas appelé.
        String[] nomsJ = {"sans jeton", "un jeton vide", "un jeton invente", "le jeton de la session de B", "le jeton en"
            + " double"};
        Reponse[] z = {envoyer(p, b(tete(p, "POST", "/notes", o, cA, json, cinqCents))),
            envoyer(p, b(tete(p, "POST", "/notes", o, cA, "Badge-Jeton: ", json, cinqCents))),
            envoyer(p, b(tete(p, "POST", "/notes", o, cA, "Badge-Jeton: " + invente('J'), json, cinqCents))),
            envoyer(p, b(tete(p, "POST", "/notes", o, cA, xB, json, cinqCents))),
            envoyer(p, b(tete(p, "POST", "/notes", o, cA, xA, xA, json, cinqCents)))};
        int[] attendus = {403, 403, 403, 403, 400};
        boolean tous = true;
        StringBuilder vus = new StringBuilder();
        for (int k = 0; k < z.length; k++) {
            boolean bon = z[k].code() == attendus[k] && z[k].ms() < 1500;
            tous &= bon;
            vus.append(" ; ").append(nomsJ[k]).append(" ").append(z[k].dire()).append(bon ? "" : " (faux)");
        }
        long n2 = h.instanciations();
        int a2 = notesDe(adm, idA);
        ligne(tous && n2 == n1 && a2 == a1, "JE02", "jeton", "POST /notes avec la session de A, la tete seule (500 octets"
                + " annonces, aucun envoye)" + vus + " (en double : 400, la regle de lecture d'un en-tete) ; instances du module : " + n1 + " puis " + n2 + " ; notes de A : " + a1
                + " puis " + a2);

        // JE02b : Hote.creerEnHttp, appelé directement, recontrôle la session et le jeton avant le module.
        Hote.Creation d1 = h.creerEnHttp("POST /notes", sA, invente('J'), note("le titre de JE02b", "le corps de JE02b"),
                l -> true);
        Hote.Creation d2 = h.creerEnHttp("POST /notes", sA, jB, note("le titre de JE02b, deux", "le corps de JE02b, 2"),
                l -> true);
        Hote.Creation d3 = h.creerEnHttp("POST /notes", invente('S'), jA, note("le titre de JE02b, 3", "le corps JE02b 3"),
                l -> true);
        long n3 = h.instanciations();
        ligne(d1.issue().genre().equals("jeton") && d1.cause() == Hote.CAUSE_JETON && d1.identite() == null
                && d2.issue().genre().equals("jeton") && d3.issue().genre().equals("refusee")
                && d3.cause() == Hote.CAUSE_SANS_SESSION && n3 == n2 && notesDe(adm, idA) == a1, "JE02b", "jeton",
                "Hote.creerEnHttp appele directement, la session de A : un jeton invente " + d1 + ", celui de B " + d2 + " ;"
                + " une session inventee, le jeton de A " + d3 + " ; instances du module : " + n2 + " puis " + n3);

        // JE03 : un bon jeton sans session.
        Reponse t1 = envoyer(p, b(tete(p, "POST", "/notes", o, xA, json, cinqCents)));
        Reponse t2 = envoyer(p, b(tete(p, "POST", "/notes", o, "Cookie: " + SESSION + "=" + invente('S'), xA, json,
                cinqCents)));
        ligne(t1.code() == 401 && "Badge".equals(t1.entete("www-authenticate")) && t2.code() == 401 && t1.ms() < 1500
                && t2.ms() < 1500 && h.instanciations() == n3, "JE03", "jeton", "le jeton de A sans cookie : " + t1.dire()
                + " (WWW-Authenticate: " + t1.entete("www-authenticate") + ") ; avec une session inventee : " + t2.dire());

        // JE04 : le jeton dans la requête ou dans le corps n'est jamais lu ; l'en-tête seul compte.
        Reponse q1 = envoyer(p, b(tete(p, "POST", "/notes?Badge-Jeton=" + jA, o, cA, json, cinqCents)));
        String lq1 = derniere(j);
        SECRETS.add("le titre de JE04");
        byte[] dansLeCorps = b("{\"title\":\"le titre de JE04\",\"body\":\"b\",\"public\":false,\"Badge-Jeton\":\"" + jA
                + "\"}");
        Reponse q2 = envoyer(p, poste(p, "/notes", dansLeCorps, o, cA));
        String lq2 = derniere(j);
        Reponse q3 = envoyer(p, b(tete(p, "POST", "/notes?x=1", o, cA, xA, json, cinqCents)));
        String lq3 = derniere(j);
        ligne(q1.code() == 403 && lq1.endsWith("cause " + Hote.CAUSE_JETON) && q2.code() == 403
                && lq2.endsWith("cause " + Hote.CAUSE_JETON) && q3.code() == 400 && lq3.contains("requete apres ?")
                && h.instanciations() == n3 && notesDe(adm, idA) == a1, "JE04", "jeton", "le jeton de A dans la requete"
                + " (POST /notes?Badge-Jeton=...) sans l'en-tete : " + q1.dire() + " ; dans le corps, sans l'en-tete : "
                + q2.dire() + " (refuse comme absent, cause " + Hote.CAUSE_JETON + ") ; avec l'en-tete et une requete apres"
                + " ? : " + q3.dire() + " (le corps seul porte les valeurs)");

        // JE05 : avec un bon jeton) reste exigée.
        Reponse o1 = envoyer(p, b(tete(p, "POST", "/notes", "Origin: http://127.0.0.1:" + (p == 1 ? 2 : 1), cA, xA, json,
                cinqCents)));
        Reponse o2 = envoyer(p, b(tete(p, "POST", "/notes", "Sec-Fetch-Site: same-site", cA, xA, json, cinqCents)));
        Reponse o3 = envoyer(p, b(tete(p, "POST", "/notes", cA, xA, json, cinqCents)));
        ligne(o1.code() == 403 && o2.code() == 403 && o3.code() == 403 && o1.ms() < 1500 && o3.ms() < 1500
                && h.instanciations() == n3 && notesDe(adm, idA) == a1, "JE05", "jeton", "la session et le jeton de A, un"
                + " Origin d'un autre port : " + o1.dire() + " ; Sec-Fetch-Site: same-site : " + o2.dire() + " ; ni l'un"
                + " ni l'autre : " + o3.dire());

        // JE06 : la base refuse, l'hôte dit `interdit`, le serveur 403 ; B ne peut pas non plus nommer un auteur.
        int p0 = partages(adm);
        int b0 = notesDe(adm, idB);
        Reponse s1 = envoyer(p, poste(p, "/shares", b("{\"note\":\"" + cle1 + "\",\"with\":\"" + idB + "\"}"), o, cA, xA));
        Reponse s2 = envoyer(p, poste(p, "/shares", b("{\"note\":\"" + cle1 + "\",\"with\":\"" + idB + "\"}"), o, cB, xB));
        String absent = java.util.UUID.randomUUID().toString();
        Reponse s3 = envoyer(p, poste(p, "/shares", b("{\"note\":\"" + cle1 + "\",\"with\":\"" + absent + "\"}"), o, cA,
                xA));
        SECRETS.add("le titre de JE06");
        Reponse s4 = envoyer(p, poste(p, "/notes", b("{\"title\":\"le titre de JE06\",\"body\":\"b\",\"public\":false,"
                + "\"author\":\"" + idA + "\"}"), o, cB, xB));
        String l4 = derniere(j);
        int p1 = partages(adm);
        long n4 = h.instanciations();
        ligne(s1.code() == 200 && cleDu(s1) != null && s2.code() == 403 && s3.code() == 403 && s2.sansDate().equals(s3.sansDate())
                && s4.code() == 400 && l4.contains("motif 8") && p1 == p0 + 1 && n4 == n3 + 4 && notesDe(adm, idA) == a1
                && notesDe(adm, idB) == b0, "JE06", "ecriture", "A partage sa note avec B (le temoin) : " + s1.dire() + " ;"
                + " B partage la note de A (la regle d'ecriture de Share) : " + s2.dire() + " ; A la partage avec un"
                + " utilisateur qui n'existe pas (la cle etrangere ; l'issue dit qu'il n'existe pas) : " + s3.dire()
                + " ; les deux 403 octet pour octet : " + s2.sansDate().equals(s3.sansDate()) + " ; B nomme un auteur (author: A)"
                + " dans POST /notes : " + s4.dire() + ", motif 8 (cle inconnue de la porte) ; partages : " + p0 + " puis "
                + p1 + " ; instances du module : +" + (n4 - n3));
        // JE06b : le corps de tout 403 (l'origine, le jeton, la règle) est le même et ne nomme aucune de ses causes, ni ne dit
        // si la ligne visée existe.
        String corps403 = s2.texte();
        boolean neutre = Arrays.equals(s2.corps(), o1.corps()) && Arrays.equals(s2.corps(), z[0].corps())
                && Arrays.equals(s2.corps(), Serveur.generique(403)) && !corps403.contains("origine")
                && !corps403.contains("jeton") && !corps403.contains("regle") && !corps403.contains("existe");
        ligne(neutre, "JE06b", "ecriture", "le corps du 403 de la regle d'ecriture (B partage la note de A),"
                + " de l'origine (JE05) et du jeton absent (JE02) : le meme, " + corps403 + " ; il ne nomme ni l'origine, ni"
                + " le jeton, ni la regle : " + neutre);

        // JE07 : `introuvable` (une suppression seulement : JE07b).
        boolean codes = Serveur.codeDe("introuvable") == 404 && Serveur.codeDe("interdit") == 403
                && Serveur.codeDe("limite") == 429 && Serveur.codeDe("rend") == 200 && Serveur.codeDe("refus") == 400
                && Serveur.codeDe("malade") == 503 && Serveur.codeDe("base") == 500 && Serveur.codeDe("indisponible") == 503
                && Serveur.codeDe("forme") == 400 && Serveur.codeDe("journal") == 503;
        ligne(codes, "JE07", "ecriture", "Serveur.codeDe, appele directement : introuvable "
                + Serveur.codeDe("introuvable") + ", interdit " + Serveur.codeDe("interdit") + ", limite "
                + Serveur.codeDe("limite") + " ; forme " + Serveur.codeDe("forme") + ", journal " + Serveur.codeDe(
                "journal") + ", indisponible " + Serveur.codeDe("indisponible") + " ; rend, refus, malade et base comme avant");

        // JE08 : le quota, sur un compte à lui (F) : N créations admises, la N + 1e refusée, aucune ligne de plus ; la tête
        // seule de la N + 2e : 429 avant le corps ; un autre utilisateur crée encore.
        Reponse rf = envoyer(p, connexion(p, corpsDe(F, MDP)));
        String cF = "Cookie: " + SESSION + "=" + pose(rf, SESSION);
        pose(rf, APPAREIL);
        String xF = "Badge-Jeton: " + jetonDu(rf);
        String idF = identite(adm, F);
        int f0 = notesDe(adm, idF);
        int admises = 0;
        for (int k = 0; k < Hote.CREATIONS_PAR_HEURE; k++) {
            admises += envoyer(p, poste(p, "/notes", note("le titre du quota, numero " + k, "le corps du quota, numero "
                    + k), o, cF, xF)).code() == 200 ? 1 : 0;
        }
        long n5 = h.instanciations();
        Reponse k1 = envoyer(p, poste(p, "/notes", note("le titre du quota, de trop", "le corps du quota, de trop"), o, cF,
                xF));
        String lk1 = derniere(j);
        Reponse k2 = envoyer(p, b(tete(p, "POST", "/notes", o, cF, xF, json, cinqCents)));
        int f1 = notesDe(adm, idF);
        long n6 = h.instanciations();
        Reponse k3 = envoyer(p, poste(p, "/notes", note("le titre de JE08, B", "le corps de JE08, B"), o, cB, xB));
        int dansLeQuota = h.quota().de(java.util.UUID.fromString(idF));
        ligne(admises == Hote.CREATIONS_PAR_HEURE && k1.code() == 429 && lk1.contains("quota") && k2.code() == 429
                && k2.ms() < 1500 && f1 == f0 + Hote.CREATIONS_PAR_HEURE && n6 == n5 && dansLeQuota == 60
                && k3.code() == 200, "JE08", "quota", "F cree " + admises + " notes de suite (" + Hote.CREATIONS_PAR_HEURE
                + " par heure) ; la suivante : " + k1.dire() + " ; la tete seule de l'autre suivante : "
                + k2.dire() + " (rien lu, rien compte) ; notes de F : " + f0 + " puis " + f1 + " ; instances du module"
                + " pendant les refus : " + n5 + " puis " + n6 + " ; creations de F dans le quota : " + dansLeQuota + " ;"
                + " B cree encore : " + k3.dire());

        // JE09 : le journal des écritures : l'identité, le motif de la route, la clé, l'issue, sans aucune valeur ; la cause
        // d'un `interdit` ; l'identité dans ces lignes seulement.
        List<String> e1 = lignesAvec(j, " ecriture POST /notes identite " + idA + " cle " + cle1 + " ");
        List<String> e2 = lignesAvec(j, " ecriture POST /shares identite " + idB + " cle - issue interdit ");
        List<String> e3 = lignesAvec(j, " ecriture POST /shares identite " + idA + " cle - issue interdit ");
        List<String> e4 = lignesAvec(j, " ecriture POST /notes identite " + idB + " cle - issue refus motif 8 cause 0");
        boolean premiere = e1.size() == 1 && e1.get(0).endsWith(" issue rend cause 0");
        boolean regle = e2.size() == 1 && e2.get(0).endsWith(" cause " + Hote.CAUSE_REGLE);
        boolean reference = e3.size() == 1 && e3.get(0).endsWith(" cause " + Hote.CAUSE_REFERENCE_ABSENTE);
        boolean seule = true;
        for (String id : new String[] {idA, idB, idF}) {
            for (String l : lignesAvec(j, id)) {
                seule &= l.contains(" ecriture ");
            }
        }
        int ecrites = issues(j, " ecriture POST /").size();
        int demandees = demandees(j, " ecriture POST /").size();
        String tout = j.toString(StandardCharsets.UTF_8);
        boolean sansValeur = !tout.contains("le titre de JE0") && !tout.contains("le corps de JE0")
                && !tout.contains("du quota, numero") && !tout.contains(absent);
        // JE01, JE06 (quatre), les créations de F dans le quota, celle de B : la 61e de F, refusée avant le corps, n'en écrit
        // pas.
        ligne(premiere && regle && reference && e4.size() == 1 && seule && sansValeur
                && ecrites == 1 + 4 + Hote.CREATIONS_PAR_HEURE + 1 && demandees == ecrites,
                "JE09", "journal", "la creation de JE01 : " + (e1.isEmpty() ? "aucune ligne" : e1.get(0).substring(
                e1.get(0).indexOf(" ecriture ") + 1)) + " ; B et la regle de Share : cause " + Hote.CAUSE_REGLE + " : "
                + regle + " ; A et la reference absente : cause " + Hote.CAUSE_REFERENCE_ABSENTE + " : " + reference
                + " (le client recoit le meme 403) ; le refus de la porte (motif 8) : " + (e4.size() == 1) + " ; "
                + ecrites + " lignes d'issue (une par creation demandee sous une session, le quota refuse avant le"
                + " corps excepte), " + demandees + " lignes demandees ; l'identite dans ces lignes seulement : " + seule + " ; aucun titre, corps ni cle"
                + " donnee au journal : " + sansValeur);

        Reponse u1 = envoyer(p, poste(p, "/notes", note("caf\\u00e9 de JE10", "le corps de JE10, un"), o, cA, xA));
        Reponse u2 = envoyer(p, poste(p, "/notes", note("\\uD83D\\uDE00 de JE10", "le corps de JE10, deux"), o, cA, xA));
        Reponse u3 = envoyer(p, poste(p, "/notes", note("JE10, \\uD800 seule", "le corps de JE10, trois"), o, cA, xA));
        String lu3 = derniere(j);
        String tu1 = cleDu(u1) == null ? null : valeur(adm, sqlTitre, cleDu(u1));
        String tu2 = cleDu(u2) == null ? null : valeur(adm, sqlTitre, cleDu(u2));
        ligne(u1.code() == 200 && "caf\u00e9 de JE10".equals(tu1) && u2.code() == 200 && "\uD83D\uDE00 de JE10".equals(tu2)
                && u3.code() == 400 && lu3.contains("motif 11"), "JE10", "ecriture", "un titre avec \\u00e9 : " + u1.dire()
                + ", ecrit en base tel que decode : " + "caf\u00e9 de JE10".equals(tu1) + " ; une paire \\uD83D\\uDE00 : "
                + u2.dire() + ", un seul caractere en base : " + "\uD83D\uDE00 de JE10".equals(tu2) + " ; une moitie seule"
                + " \\uD800 : " + u3.dire() + ", motif 11 au journal");

        // JE11 : un GET ne change rien, même avec un jeton.
        long n7 = h.instanciations();
        int a7 = notesDe(adm, idA);
        Reponse g1 = envoyer(p, b(tete(p, "GET", "/notes", o, cA, xA)));
        Reponse g2 = envoyer(p, b(tete(p, "GET", "/notes", "Sec-Fetch-Site: same-origin", cA, xA)));
        ligne(g1.code() == 501 && g2.code() == 501 && h.instanciations() == n7 && notesDe(adm, idA) == a7, "JE11",
                "ecriture", "GET /notes avec la session et le jeton de A : " + g1.dire() + " ; avec Sec-Fetch-Site: "
                + g2.dire() + " (pas servie : un module sans --http) ; le module n'est pas appele, aucune ligne ne change");

        // JE12 : la tête d'une création, contrôlée avant tout octet du corps.
        long plafond = h.octetsDuCorpsDe("POST /notes");
        Reponse h1 = envoyer(p, b(tete(p, "POST", "/notes", o, cA, xA, json)));
        String lh1 = derniere(j);
        Reponse h2 = envoyer(p, b(tete(p, "POST", "/notes", o, cA, xA, json, "Content-Length: 05")));
        Reponse h3 = envoyer(p, b(tete(p, "POST", "/notes", o, cA, xA, json, "Content-Length: 0")));
        Reponse h4 = envoyer(p, b(tete(p, "POST", "/notes", o, cA, xA, json, "Content-Length: " + (plafond + 1))));
        String lh4 = derniere(j);
        Reponse h5 = envoyer(p, b(tete(p, "POST", "/notes", o, cA, xA, json, cinqCents, cinqCents)));
        Reponse h6 = envoyer(p, b(tete(p, "POST", "/notes", o, cA, xA, "Content-Type: text/plain", cinqCents)));
        String lh6 = derniere(j);
        long n8 = h.instanciations();
        byte[] espaces = new byte[(int) plafond];
        Arrays.fill(espaces, (byte) ' ');
        Reponse h7 = envoyer(p, octets(tete(p, "POST", "/notes", o, cA, xA, json, "Content-Length: " + plafond),
                espaces));
        String lh7 = derniere(j);
        long n9 = h.instanciations();
        boolean vite = h1.ms() < 1500 && h2.ms() < 1500 && h3.ms() < 1500 && h4.ms() < 1500 && h5.ms() < 1500
                && h6.ms() < 1500;
        ligne(plafond == 122_262 && h1.code() == 400 && lh1.contains("sans Content-Length") && h2.code() == 400
                && h3.code() == 400 && h4.code() == 400 && lh4.contains("plafond") && h5.code() == 400 && h6.code() == 400
                && lh6.contains("Content-Type") && vite && n8 == n7 && h7.code() == 400 && lh7.contains("motif 7")
                && n9 == n8 + 1, "JE12", "corps", "POST /notes avec la session et le jeton de A, la tete seule : sans"
                + " Content-Length " + h1.dire() + " ; 05 " + h2.dire() + " ; 0 " + h3.dire() + " ; le plafond de la route"
                + " (Hote.octetsDuCorpsDe : " + plafond + " octets, 122 262 attendus) plus un " + h4.dire() + " ; deux"
                + " Content-Length " + h5.dire() + " ; text/plain " + h6.dire() + " ; le module pas appele (" + n7
                + " puis " + n8 + ") ; le plafond juste, " + plafond + " espaces : lu, puis refuse par la porte du"
                + " module (" + h7.dire() + ", motif 7 au journal, une instance)");
        v.close();
        h.fermerLaBase();
    }

    private static Connection perdante(List<Connection> vraies, int maniere) throws SQLException {
        Connection vraie = Base.ouvrir(conf(HWEB), TEMPS, 1L << 20);
        vraies.add(vraie);
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(EssaisBadgeHttp.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, m, a) -> {
                    boolean commit = m.getName().equals("commit") && (a == null || a.length == 0);
                    if (commit && maniere == 1) {
                        vraie.commit();
                        throw new SQLException("reponse au COMMIT perdue (simulee par le banc)", "08006");
                    }
                    if (commit && maniere == 2) {
                        vraie.abort(Runnable::run);
                        throw new SQLException("connexion coupee au COMMIT (simulee par le banc)", "08006");
                    }
                    if (commit && maniere == 3) {
                        vraie.commit();
                        throw new SQLException("erreur du pilote apres le COMMIT (simulee par le banc)", "XX000");
                    }
                    if (commit && maniere == 4) {
                        vraie.rollback();
                        throw new SQLException("could not serialize access (simulee par le banc)", "40001");
                    }
                    if (maniere == 6 && m.getName().equals("setNetworkTimeout")
                            && Thread.currentThread().getName().equals("hote-http")) {
                        vraie.rollback();
                    }
                    if (maniere == 5 && m.getName().equals("setNetworkTimeout")
                            && Thread.currentThread().getName().equals("hote-http")) {
                        throw new SQLException("delai du reseau refuse avant le COMMIT (simule par le banc)", "08006");
                    }
                    try {
                        return m.invoke(vraie, a);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /** JE13 : la dernière ligne d'issue d'une écriture, dans un journal (celle de la dernière demandée), ou "". */
    private static String derniereEcriture(ByteArrayOutputStream j) {
        List<String> l = issues(j, "");
        return l.isEmpty() ? "" : l.get(l.size() - 1);
    }

    /** JE13 : la clé marquée `?` d'une ligne d'écriture (`cle ?<uuid>`), ou null. */
    private static String candidate(String ligne) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(" cle \\?([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}"
                + "-[0-9a-f]{4}-[0-9a-f]{12}) ").matcher(ligne);
        return m.find() ? m.group(1) : null;
    }

    /**
     * JE13 : la validation (COMMIT) d'une création servie échoue, par HTTP. Un hôte du banc neuf, sa connexion
     * applicative donnée par l'essai (brancher ; une neuve pour chaque manière : l'hôte ne reprend jamais une
     * connexion donnée et perdue), celle du badge ouverte par lui. Le COMMIT parti sans réponse sûre (manières 1 à 3) :
     * 500, la ligne d'écriture dit `issue inconnue cause 21` et donne la clé marquée `?`, que l'administration
     * retrouve en base quand la base a validé (1 et 3), et ne retrouve pas sinon (2) ; le COMMIT pas parti (5) :
     * `issue base cause 23`, aucune clé ; refusé par la base (4) : `issue base cause 22`, aucune clé, la connexion
     * reste employée. La ligne de la requête porte la même cause, jamais l'identité.
     */
    private static void validationPerdue(Connection adm) throws Exception {
        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, empreinte(module)));
        HOTES.add(h);
        List<Connection> vraies = new ArrayList<>();
        h.brancher(perdante(vraies, 1));
        h.ouvrirLeBadge(conf(HCLE));
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        String o = origine(p);
        Reponse ra = envoyer(p, connexion(p, corpsDe(A, MDP)));
        String sA = pose(ra, SESSION);
        pose(ra, APPAREIL);
        String jA = jetonDu(ra);
        if (ra.code() != 200 || jA == null) {
            throw new IllegalStateException("A ne se connecte pas (JE13) : " + ra.dire());
        }
        String cA = "Cookie: " + SESSION + "=" + sA;
        String xA = "Badge-Jeton: " + jA;
        String idA = identite(adm, A);
        String sqlAuteur = "SELECT \"author\"::text FROM \"public\".\"Note\" WHERE \"id\" = ?::uuid";
        String sqlTitres = "SELECT count(*)::text FROM \"public\".\"Note\" WHERE \"title\" = ?";
        int[] manieres = {1, 2, 3, 5, 4};
        String[] noms = {"la reponse au COMMIT perdue apres le commit", "la connexion morte au COMMIT, avant la base",
            "XX000 apres le commit", "le delai du reseau refuse avant le COMMIT", "40001, un refus du serveur"};
        String[] lignes = new String[manieres.length];
        String[] requetes = new String[manieres.length];
        String[] cles = new String[manieres.length];
        String[] auteurs = new String[manieres.length];
        int[] codes = new int[manieres.length];
        int[] ecrites = new int[manieres.length];
        boolean gardee = false;
        for (int k = 0; k < manieres.length; k++) {
            if (k > 0) {
                h.brancher(perdante(vraies, manieres[k]));
            }
            String titre = "le titre de JE13, maniere " + manieres[k];
            Reponse w = envoyer(p, poste(p, "/notes", note(titre, "le corps de JE13, maniere " + manieres[k]), o, cA, xA));
            codes[k] = w.code();
            lignes[k] = derniereEcriture(j);
            requetes[k] = derniere(j);
            cles[k] = candidate(lignes[k]);
            auteurs[k] = cles[k] == null ? null : valeur(adm, sqlAuteur, cles[k]);
            ecrites[k] = Integer.parseInt(valeur(adm, sqlTitres, titre));
            if (manieres[k] == 4) {
                gardee = !h.base().perdue();
            }
        }
        String debut = " ecriture POST /notes identite " + idA + " cle ";
        boolean inconnues = true;
        for (int k = 0; k < 3; k++) {
            inconnues &= codes[k] == 500 && cles[k] != null && lignes[k].contains(debut + "?" + cles[k] + " issue inconnue"
                    + " cause " + Hote.CAUSE_VALIDATION_INCONNUE) && lignes[k].endsWith(" cause "
                    + Hote.CAUSE_VALIDATION_INCONNUE) && requetes[k].endsWith(" : cause " + Hote.CAUSE_VALIDATION_INCONNUE);
        }
        boolean trouvees = idA.equals(auteurs[0]) && ecrites[0] == 1 && auteurs[1] == null && ecrites[1] == 0
                && idA.equals(auteurs[2]) && ecrites[2] == 1;
        boolean pasPartie = codes[3] == 500 && lignes[3].endsWith(debut + "- issue base cause "
                + Hote.CAUSE_VALIDATION_PAS_PARTIE) && requetes[3].endsWith(" : cause " + Hote.CAUSE_VALIDATION_PAS_PARTIE)
                && ecrites[3] == 0;
        boolean refusee = codes[4] == 500 && lignes[4].endsWith(debut + "- issue base cause "
                + Hote.CAUSE_VALIDATION_REFUSEE) && requetes[4].endsWith(" : cause " + Hote.CAUSE_VALIDATION_REFUSEE)
                && ecrites[4] == 0 && gardee;
        boolean anonymes = true;
        for (String r : requetes) {
            anonymes &= !r.contains(idA) && !r.contains(" ecriture ");
        }
        StringBuilder vus = new StringBuilder();
        for (int k = 0; k < manieres.length; k++) {
            vus.append(" ; ").append(noms[k]).append(" : ").append(codes[k]).append(", ").append(lignes[k].isEmpty() ? "aucune"
                    + " ligne" : lignes[k].substring(lignes[k].indexOf(" ecriture ") + 1).replace(idA, "<A>")).append(", en"
                    + " base : ").append(ecrites[k]);
        }
        v.close();
        h.fermerLaBase();
        for (Connection c : vraies) {
            c.close();
        }
        ligne(inconnues && trouvees && pasPartie && refusee && anonymes, "JE13", "journal", "la validation"
                + " d'une creation servie qui echoue, une connexion d'essai neuve par maniere" + vus + " ; la connexion"
                + " reste employee apres le refus du serveur : " + gardee + " ; la ligne de la requete porte la meme"
                + " cause, jamais l'identite : " + anonymes);
    }

    /**
     * JE30 : la réponse au COMMIT d'une création se perd sur la connexion que l'hôte a ouverte lui-même. Un relais
     * entre lui et la base coupe au moment du COMMIT : (a) après l'avoir donné à la base ; (b) sans le lui donner ;
     * (c) comme (a), puis la base injoignable le temps d'un appel ; (d) comme (a), les droits sur pg_xact_status
     * retirés avant la reconnexion. Le client a son 500 (503 pour l'appel que la base injoignable refuse) ; l'appel
     * suivant (une création, 200) rouvre la connexion, et le journal a une seule seconde ligne : validée (a, c),
     * annulée (b), le doute (d) ; ce qu'elle dit est ce que la base contient.
     */
    private static void apresCoup(Connection adm) throws Exception {
        String idA = identite(adm, A);
        String[] noms = {"le COMMIT recu, la reponse perdue", "le COMMIT jamais recu", "comme la premiere, puis la base"
                + " injoignable pendant un appel", "comme la premiere, la question refusee par la base"};
        String[] attendues = {Base.APRES_COUP_VALIDEE, Base.APRES_COUP_ANNULEE, Base.APRES_COUP_VALIDEE,
            Base.APRES_COUP_SANS_REPONSE};
        boolean conforme = true;
        StringBuilder vus = new StringBuilder();
        for (int k = 0; k < noms.length; k++) {
            try (Relais relais = new Relais(port)) {
                Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, empreinte(module)));
                HOTES.add(h);
                h.ouvrirLaBase(Jetable.configuration(relais.port(), BASE, HWEB));
                h.ouvrirLeBadge(conf(HCLE));
                ByteArrayOutputStream j = new ByteArrayOutputStream();
                Serveur v = demarrer(h, j, false);
                int p = v.port();
                Qui a = session(p, A, "JE30");
                // Le premier COMMIT de cette connexion : le pilote en envoie le texte cette fois-la, puis seulement son nom.
                relais.couper(k != 1);
                int perdue = envoyer(p, poste(p, "/notes", note("le titre de JE30 " + k + ", perdue", "le corps de JE30"),
                        origine(p), a.cookie(), a.contre())).code();
                String cle = candidate(derniereEcriture(j));
                int sansBase = 0;
                if (k == 2) {
                    relais.refuser(true);
                    sansBase = envoyer(p, poste(p, "/notes", note("le titre de JE30 2, sans base", "le corps de JE30"), origine(p),
                            a.cookie(), a.contre())).code();
                    relais.refuser(false);
                }
                Relais.pause(300); // la base voit la connexion fermée, et annule ce qui n'était pas valide
                int pendant = lignesAvec(j, " apres coup : ").size();
                if (k == 3) {
                    executer(adm, "REVOKE EXECUTE ON FUNCTION pg_catalog.pg_xact_status(xid8) FROM PUBLIC");
                }
                try {
                    noteDe(p, a, "le titre de JE30 " + k + ", apres");
                } finally {
                    if (k == 3) {
                        executer(adm, "GRANT EXECUTE ON FUNCTION pg_catalog.pg_xact_status(xid8) TO PUBLIC");
                    }
                }
                noteDe(p, a, "le titre de JE30 " + k + ", encore");
                List<String> secondes = lignesAvec(j, " apres coup : ");
                boolean enBase = cle != null && enBase(adm, "Note", cle);
                String attendue = "ecriture POST /notes identite " + idA + " cle " + (k == 3 ? "?" : "") + cle + " apres coup : "
                        + attendues[k];
                boolean bon = perdue == 500 && pendant == 0 && (k != 2 || sansBase == 503) && secondes.size() == 1
                        && sansHeure(secondes.get(0)).equals(attendue) && enBase == (k != 1) && sansDemande(j).isEmpty();
                conforme &= bon;
                vus.append(" ; ").append(noms[k]).append(" : ").append(perdue).append(", ").append(secondes.size() == 1
                        ? sansHeure(secondes.get(0)).replace(idA, "<A>") : secondes.size() + " seconde(s) ligne(s)")
                        .append(", en base : ").append(enBase).append(bon ? "" : " (FAUX)");
                v.close();
                h.fermerLaBase();
            }
        }
        ligne(conforme, "JE30", "journal", "une creation dont la reponse au COMMIT se perd, sur la connexion ouverte par"
                + " l'hote : la question posee une fois a la reconnexion, une seconde ligne au journal, rien de change pour le"
                + " client" + vus);
    }

    /** JE30 : un relais TCP de 127.0.0.1 vers la base ; armé, il coupe la connexion au premier message qui porte COMMIT. */
    static final class Relais implements AutoCloseable {
        private final java.net.ServerSocket ecoute = new java.net.ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress());
        private final int versLaBase;
        private final List<java.net.Socket> ouverts = java.util.Collections.synchronizedList(new ArrayList<>());
        /** 0 : il transmet tout ; 1 : il donne le COMMIT à la base, puis coupe ; 2 : il coupe sans le donner. */
        private volatile int arme;
        private volatile boolean refuse;
        /** Les connexions encore admises ; les suivantes sont fermées aussitôt (FL08). */
        private volatile int admises = Integer.MAX_VALUE;
        /** Les connexions fermées aussitôt, depuis le début (ET23). */
        final java.util.concurrent.atomic.AtomicInteger refusees = new java.util.concurrent.atomic.AtomicInteger();

        Relais(int versLaBase) throws java.io.IOException {
            this.versLaBase = versLaBase;
            fil(() -> {
                while (true) {
                    java.net.Socket client = ecoute.accept();
                    if (refuse || admises <= 0) {
                        refusees.incrementAndGet();
                        client.close();
                        continue;
                    }
                    admises--;
                    java.net.Socket serveur = new java.net.Socket(java.net.InetAddress.getLoopbackAddress(), this.versLaBase);
                    ouverts.add(client);
                    ouverts.add(serveur);
                    java.util.concurrent.atomic.AtomicBoolean muet = new java.util.concurrent.atomic.AtomicBoolean();
                    fil(() -> transmettre(client, serveur, true, muet));
                    fil(() -> transmettre(serveur, client, false, muet));
                }
            });
        }

        private interface Travail {
            void faire() throws java.io.IOException;
        }

        private static void fil(Travail t) {
            Thread f = new Thread(() -> {
                try {
                    t.faire();
                } catch (java.io.IOException e) {
                    // une connexion fermée : ce fil a fini
                }
            }, "relais-JE30");
            f.setDaemon(true);
            f.start();
        }

        private void transmettre(java.net.Socket de, java.net.Socket vers, boolean versLaBase,
                java.util.concurrent.atomic.AtomicBoolean muet) throws java.io.IOException {
            byte[] o = new byte[1 << 16];
            try {
                int n = de.getInputStream().read(o);
                while (n >= 0) {
                    if (versLaBase && arme != 0 && new String(o, 0, n, StandardCharsets.ISO_8859_1).contains("\0COMMIT\0")) {
                        boolean donne = arme == 1;
                        arme = 0;
                        muet.set(true);
                        if (donne) {
                            vers.getOutputStream().write(o, 0, n);
                            // La base répond au COMMIT : la réponse est lue par l'autre fil, et jetée.
                            pause(300);
                        }
                        return;
                    }
                    if (versLaBase || !muet.get()) {
                        vers.getOutputStream().write(o, 0, n);
                    }
                    n = de.getInputStream().read(o);
                }
            } finally {
                de.close();
                vers.close();
            }
        }

        private static void pause(long ms) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        int port() {
            return ecoute.getLocalPort();
        }

        /** Coupe au prochain COMMIT, donné à la base ou non. */
        void couper(boolean donne) {
            arme = donne ? 1 : 2;
        }

        /** N'admet plus que ce nombre de connexions neuves. */
        void admettre(int n) {
            admises = n;
        }

        void refuser(boolean oui) {
            refuse = oui;
        }

        /** Rompt toutes les connexions ouvertes ; l'écoute reste. */
        void rompre() throws java.io.IOException {
            for (java.net.Socket s : List.copyOf(ouverts)) {
                s.close();
            }
        }

        @Override
        public void close() throws java.io.IOException {
            ecoute.close();
            for (java.net.Socket s : List.copyOf(ouverts)) {
                s.close();
            }
        }
    }


    /** JE18, JE18b, JE18c et JE19 : chacun dans sa JVM fille, l'état malade valant pour tout un processus. */
    private static void maladesDansUneJvmFille() throws Exception {
        String[] r = enfant("validee-puis-malade");
        ligne("ok".equals(r[0]), "JE18", "journal", r[1]);
        r = enfant("erreur-apres-le-commit");
        ligne("ok".equals(r[0]), "JE18b", "journal", r[1]);
        r = enfant("erreur-avant-le-commit");
        ligne("ok".equals(r[0]), "JE18c", "journal", r[1]);
        r = enfant("malade-pendant-l-appel");
        ligne("ok".equals(r[0]), "JE19", "journal", r[1]);
        Files.writeString(travail.resolve(FICHIER_DES_REGLES), regles);
        r = enfant("supprimee-puis-malade");
        ligne("ok".equals(r[0]), "JE29", "journal", r[1]);
        r = enfant("erreur-pendant-le-commit-d-une-suppression");
        ligne("ok".equals(r[0]), "JE29b", "journal", r[1]);
    }

    /**
     * Un cas joué dans une JVM fille (EssaisBadgeHttp --seul, le classpath et le Java de ce processus, -Xmx128m, 120 s
     * au plus), sa sortie dans le dossier de travail : {"ok" ou "echec", ce qu'elle a vu}.
     */
    private static String[] enfant(String cas) throws IOException, InterruptedException {
        Files.createDirectories(travail);
        Path sortie = travail.resolve("enfant-" + cas + ".txt");
        Path java = Path.of(System.getProperty("java.home"), "bin", "java.exe");
        if (!Files.isRegularFile(java)) {
            java = Path.of(System.getProperty("java.home"), "bin", "java");
        }
        ProcessBuilder pb = new ProcessBuilder(java.toString(), "-Xmx128m", "-cp", System.getProperty("java.class.path"),
                "EssaisBadgeHttp", "--seul", cas, String.valueOf(port), module.toString(), travail.toString());
        pb.redirectErrorStream(true);
        pb.redirectOutput(sortie.toFile());
        Process p = pb.start();
        if (!p.waitFor(120, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            p.waitFor(10, TimeUnit.SECONDS);
            return new String[] {"echec", "la JVM fille (" + cas + ") ne rend pas la main en 120 s"};
        }
        String s = new String(Files.readAllBytes(sortie), StandardCharsets.UTF_8);
        for (String l : s.split("\r?\n")) {
            if (l.startsWith("RESULTAT\t")) {
                String[] c = l.split("\t", 3);
                return new String[] {c[1], c.length > 2 ? c[2] : ""};
            }
        }
        String fin = s.length() > 600 ? s.substring(s.length() - 600) : s;
        return new String[] {"echec", "la JVM fille (" + cas + ", code " + p.exitValue() + ") n'a pas ecrit de ligne"
                + " RESULTAT : " + fin};
    }

    /**
     * La JVM fille : un seul cas (JE18, JE18b, JE18c, JE19), puis sa ligne RESULTAT ; ses serveurs, ses hôtes et sa
     * connexion d'administration fermés d'abord, puis le processus s'arrête (System.exit), fils de l'hôte compris.
     */
    private static void seul(String[] args) {
        String[] r;
        Connection adm = null;
        try {
            port = Integer.parseInt(args[2]);
            module = Path.of(args[3]).toAbsolutePath().normalize();
            travail = Path.of(args[4]).toAbsolutePath().normalize();
            adm = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + BASE
                    + "?user=postgres&sslmode=disable&ApplicationName=EssaisBadgeHttp");
            switch (args[1]) {
                case "validee-puis-malade":
                    r = valideePuisMalade(adm);
                    break;
                case "erreur-apres-le-commit":
                    r = erreurPendantLaValidation(adm, true);
                    break;
                case "erreur-avant-le-commit":
                    r = erreurPendantLaValidation(adm, false);
                    break;
                case "malade-pendant-l-appel":
                    r = maladePendantLAppel(adm);
                    break;
                case "supprimee-puis-malade":
                    r = suppressionPuisMalade(adm, false);
                    break;
                case "erreur-pendant-le-commit-d-une-suppression":
                    r = suppressionPuisMalade(adm, true);
                    break;
                default:
                    r = new String[] {"echec", "cas inconnu : " + args[1]};
                    break;
            }
        } catch (Throwable e) {
            r = new String[] {"echec", "exception de l'essai : " + e.getClass().getSimpleName() + " : " + e.getMessage()
                + " ; " + (Hote.raisonDuMalade() == null ? "hote sain" : Hote.raisonDuMalade())};
        } finally {
            for (Serveur v : SERVEURS) {
                v.close();
            }
            for (Hote h : HOTES) {
                h.fermerLaBase();
            }
            if (adm != null) {
                try {
                    adm.close();
                } catch (SQLException e) {
                    // Rien : la connexion meurt avec le processus.
                }
            }
        }
        System.out.println("RESULTAT\t" + r[0] + "\t" + Hote.texte(r[1]));
        System.out.flush();
        System.exit(0);
    }

    /**
     * JE18, dans une JVM fille : un hôte du banc neuf, ses deux connexions ouvertes par lui. Une création servie dont
     * la validation (COMMIT) RÉUSSIT, puis une Error levée juste après par le point d'essai de l'hôte
     * (Hote.apresLaValidation) : 200 et la clé ; la ligne d'écriture `cle <uuid> issue rend cause 25` (la clé sans
     * `?`) ; la ligne de la requête `cause 25`, sans l'identité ; la note en base, à cette clé, pour auteur A ; l'hôte
     * malade ensuite (OutOfMemoryError), et la création suivante 503, sans note.
     */
    private static String[] valideePuisMalade(Connection adm) throws Exception {
        Hote h = duBanc();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        String o = origine(p);
        Reponse ra = envoyer(p, connexion(p, corpsDe(A, MDP)));
        String sA = pose(ra, SESSION);
        pose(ra, APPAREIL);
        String jA = jetonDu(ra);
        if (ra.code() != 200 || jA == null) {
            return new String[] {"echec", "A ne se connecte pas (JE18) : " + ra.dire()};
        }
        String cA = "Cookie: " + SESSION + "=" + sA;
        String xA = "Badge-Jeton: " + jA;
        String idA = identite(adm, A);
        String sqlTitres = "SELECT count(*)::text FROM \"public\".\"Note\" WHERE \"title\" = ?";
        String titre = "le titre de JE18, validee puis malade";
        String suivant = "le titre de JE18, la creation suivante";
        h.apresLaValidation(() -> {
            throw new OutOfMemoryError("simulee par le banc, juste apres le COMMIT (JE18)");
        });
        Reponse w = envoyer(p, poste(p, "/notes", note(titre, "le corps de JE18"), o, cA, xA));
        String l = derniereEcriture(j);
        String r = derniere(j);
        String cle = cleDu(w);
        String auteur = cle == null ? null : valeur(adm, "SELECT \"author\"::text FROM \"public\".\"Note\" WHERE \"id\""
                + " = ?::uuid", cle);
        int ecrites = Integer.parseInt(valeur(adm, sqlTitres, titre));
        String malade = String.valueOf(Hote.raisonDuMalade());
        Reponse w2 = envoyer(p, poste(p, "/notes", note(suivant, "le corps de JE18, apres"), o, cA, xA));
        int suivantes = Integer.parseInt(valeur(adm, sqlTitres, suivant));
        // La tête d'une création sans son corps, l'erreur de 5 s évitée.
        List<Reponse> reste = List.of(envoyer(p, b(tete(p, "GET", "/badge", o, cA))), envoyer(p, connexion(p, corpsDe(A, MDP))),
                envoyer(p, b(tete(p, "GET", "/notes", o, cA))), envoyer(p, b(tete(p, "POST", "/notes", o, cA, xA,
                "Content-Type: application/json", "Content-Length: 60"))), envoyer(p, b(tete(p, "POST", "/badge/logout", o, cA, xA))));
        List<Integer> codes = reste.stream().map(Reponse::code).toList();
        boolean ok = codes.equals(List.of(503, 503, 503, 503, 200)) && reste.get(3).ms() < 1000 && w.code() == 200 && cle != null
                && l.endsWith(" ecriture POST /notes identite " + idA + " cle " + cle
                + " issue rend cause " + Hote.CAUSE_VALIDEE_PUIS_MALADE) && r.contains(" POST /notes 200 rend ")
                && r.endsWith(" : cause " + Hote.CAUSE_VALIDEE_PUIS_MALADE) && !r.contains(idA) && idA.equals(auteur)
                && ecrites == 1 && malade.contains("(OutOfMemoryError)")
                && w2.code() == 503 && suivantes == 0;
        return new String[] {ok ? "ok" : "echec", "une creation dont le COMMIT reussit, puis une Error"
            + " juste apres (le point d'essai de l'hote) : " + w.dire() + ", la cle rendue : " + (cle != null) + " ; la"
            + " ligne d'ecriture : " + (l.isEmpty() ? "aucune" : l.substring(l.indexOf(" ecriture ") + 1).replace(idA,
            "<A>")) + " ; la ligne de la requete : " + r.substring(r.indexOf(' ') + 1) + " ; en base : " + ecrites
            + ", auteur A : " + idA.equals(auteur) + " ; " + malade + " ; la creation suivante " + w2.dire()
            + ", en base : " + suivantes + " ; malade, GET /badge, la connexion, GET /notes, la tete seule d'une creation et la"
            + " deconnexion : " + codes};
    }

    /**
     * JE18b et JE18c : une connexion de HWEB, ouverte comme l'hôte ouvre la sienne (Base.ouvrir), gardée dans `vraies`,
     * enveloppée : son premier COMMIT lève une Error de la JVM, APRÈS le vrai COMMIT (`apres` : la base a validé, le
     * pilote n'a pas pu le dire) ou AVANT lui (rien n'est parti : la base n'a rien validé). Vu de Base.valider, les deux
     * se ressemblent. `posee` dit que l'Error a été levée.
     */
    private static Connection erreurAuCommit(List<Connection> vraies, boolean apres, AtomicBoolean posee)
            throws SQLException {
        Connection vraie = Base.ouvrir(conf(HWEB), TEMPS, 1L << 20);
        vraies.add(vraie);
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(EssaisBadgeHttp.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, m, a) -> {
                    if (m.getName().equals("commit") && (a == null || a.length == 0) && posee.compareAndSet(false, true)) {
                        if (apres) {
                            vraie.commit();
                        }
                        throw new OutOfMemoryError("simulee par le banc, pendant le COMMIT (JE18b, JE18c)");
                    }
                    try {
                        return m.invoke(vraie, a);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /**
     * JE18b et JE18c, dans une JVM fille : un hôte du banc neuf, sa connexion applicative donnée par l'essai
     * (erreurAuCommit), celle du badge ouverte par lui. Une Error de la JVM PENDANT le COMMIT d'une création servie :
     * l'hôte ne sait pas si la base a validé. Dans les deux cas, la même réponse et la même trace : 503 et son corps
     * générique, l'hôte malade ; la ligne d'écriture `cle ?<uuid> issue malade cause 21` ; la ligne de la requête
     * `cause 21`, sans l'identité ; la création suivante 503, sans note. JE18b, l'Error après le vrai COMMIT : la note
     * est en base, à la clé marquée `?`, pour auteur A : on la retrouve par le journal. JE18c, l'Error avant lui : la
     * clé marquée `?` n'existe pas (le doute, du côté sûr). Jamais `cause 23` (« le COMMIT n'est pas parti, rien n'est
     * écrit »), ni une ligne sans clé.
     */
    private static String[] erreurPendantLaValidation(Connection adm, boolean apres) throws Exception {
        String id = apres ? "JE18b" : "JE18c";
        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, empreinte(module)));
        HOTES.add(h);
        List<Connection> vraies = new ArrayList<>();
        AtomicBoolean posee = new AtomicBoolean();
        h.brancher(erreurAuCommit(vraies, apres, posee));
        h.ouvrirLeBadge(conf(HCLE));
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        String o = origine(p);
        Reponse ra = envoyer(p, connexion(p, corpsDe(A, MDP)));
        String sA = pose(ra, SESSION);
        pose(ra, APPAREIL);
        String jA = jetonDu(ra);
        if (ra.code() != 200 || jA == null) {
            return new String[] {"echec", "A ne se connecte pas (" + id + ") : " + ra.dire()};
        }
        String cA = "Cookie: " + SESSION + "=" + sA;
        String xA = "Badge-Jeton: " + jA;
        String idA = identite(adm, A);
        String sqlTitres = "SELECT count(*)::text FROM \"public\".\"Note\" WHERE \"title\" = ?";
        String titre = "le titre de " + id + ", une Error pendant le COMMIT";
        String suivant = "le titre de " + id + ", la creation suivante";
        boolean avant = posee.get();
        Reponse w = envoyer(p, poste(p, "/notes", note(titre, "le corps de " + id), o, cA, xA));
        String l = derniereEcriture(j);
        String r = derniere(j);
        String cle = candidate(l);
        String auteur = cle == null ? null : valeur(adm, "SELECT \"author\"::text FROM \"public\".\"Note\" WHERE \"id\""
                + " = ?::uuid", cle);
        int ecrites = Integer.parseInt(valeur(adm, sqlTitres, titre));
        String malade = String.valueOf(Hote.raisonDuMalade());
        Reponse w2 = envoyer(p, poste(p, "/notes", note(suivant, "le corps de " + id + ", apres"), o, cA, xA));
        int suivantes = Integer.parseInt(valeur(adm, sqlTitres, suivant));
        v.close();
        h.fermerLaBase();
        for (Connection c : vraies) {
            c.close();
        }
        boolean enBase = apres ? idA.equals(auteur) && ecrites == 1 : auteur == null && ecrites == 0;
        boolean ok = !avant && posee.get() && w.code() == 503 && Arrays.equals(w.corps(), Serveur.generique(503))
                && cle != null && l.endsWith(" ecriture POST /notes identite " + idA + " cle ?" + cle + " issue malade cause "
                + Hote.CAUSE_VALIDATION_INCONNUE) && r.contains(" POST /notes 503 malade ")
                && r.endsWith(" : cause " + Hote.CAUSE_VALIDATION_INCONNUE) && !r.contains(idA) && enBase
                && malade.contains("(OutOfMemoryError)") && w2.code() == 503 && suivantes == 0;
        return new String[] {ok ? "ok" : "echec", "une Error pendant le COMMIT d'une creation, "
            + (apres ? "apres que la base a valide" : "avant que le COMMIT parte") + " (levee : " + posee.get() + ") : "
            + w.dire() + " ; la ligne d'ecriture : " + (l.isEmpty() ? "aucune" : l.substring(l.indexOf(" ecriture ") + 1)
            .replace(idA, "<A>")) + " ; la ligne de la requete : " + r.substring(r.indexOf(' ') + 1) + " ; en base : "
            + ecrites + (apres ? ", a cette cle pour auteur A : " + idA.equals(auteur) : ", cette cle absente : "
            + (cle != null && auteur == null)) + " ; " + malade + " ; la creation suivante " + w2.dire() + ", en base : "
            + suivantes};
    }

    /**
     * JE19 : une connexion de HWEB, ouverte comme l'hôte ouvre la sienne (Base.ouvrir), gardée dans `vraies`,
     * enveloppée : à la préparation de l'INSERT, sur le fil de l'appel, un AUTRE fil de l'hôte lève une Error de la JVM
     * (Hote.executer, comme P02 dans EssaisHote) et rend l'hôte malade ; puis l'INSERT se joue. `posee` le dit.
     */
    private static Connection maladeAuMilieu(List<Connection> vraies, AtomicBoolean posee) throws SQLException {
        Connection vraie = Base.ouvrir(conf(HWEB), TEMPS, 1L << 20);
        vraies.add(vraie);
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(EssaisBadgeHttp.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, m, a) -> {
                    if (m.getName().equals("prepareStatement") && a != null && a.length > 0 && a[0] instanceof String
                            && ((String) a[0]).startsWith("INSERT ") && Thread.currentThread().getName()
                            .equals("hote-appel") && posee.compareAndSet(false, true)) {
                        Hote.executer(() -> {
                            throw new OutOfMemoryError("simulee par le banc, sur un autre fil, pendant l'appel (JE19)");
                        }, 2000, Hote.FIL);
                    }
                    try {
                        return m.invoke(vraie, a);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /**
     * JE19, dans une JVM fille : un hôte du banc neuf, sa connexion applicative donnée par l'essai (maladeAuMilieu),
     * celle du badge ouverte par lui. L'hôte devient malade PENDANT l'appel d'une création, puis l'appel écrit la note
     * et rend sa clé : rien n'est validé (la connexion abandonnée), 503 et son corps générique ; la ligne d'écriture
     * `cle - issue malade cause 23` ; la ligne de la requête `cause 23` ; aucune note en base ; une instance de plus
     * (l'appel a eu lieu).
     */
    private static String[] maladePendantLAppel(Connection adm) throws Exception {
        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, empreinte(module)));
        HOTES.add(h);
        List<Connection> vraies = new ArrayList<>();
        AtomicBoolean posee = new AtomicBoolean();
        h.brancher(maladeAuMilieu(vraies, posee));
        h.ouvrirLeBadge(conf(HCLE));
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        String o = origine(p);
        Reponse ra = envoyer(p, connexion(p, corpsDe(A, MDP)));
        String sA = pose(ra, SESSION);
        pose(ra, APPAREIL);
        String jA = jetonDu(ra);
        if (ra.code() != 200 || jA == null) {
            return new String[] {"echec", "A ne se connecte pas (JE19) : " + ra.dire()};
        }
        String cA = "Cookie: " + SESSION + "=" + sA;
        String xA = "Badge-Jeton: " + jA;
        String idA = identite(adm, A);
        String titre = "le titre de JE19, malade pendant l'appel";
        long n0 = h.instanciations();
        Reponse w = envoyer(p, poste(p, "/notes", note(titre, "le corps de JE19"), o, cA, xA));
        long n1 = h.instanciations();
        String l = derniereEcriture(j);
        String r = derniere(j);
        int ecrites = Integer.parseInt(valeur(adm, "SELECT count(*)::text FROM \"public\".\"Note\" WHERE \"title\" = ?",
                titre));
        String malade = String.valueOf(Hote.raisonDuMalade());
        v.close();
        h.fermerLaBase();
        for (Connection c : vraies) {
            c.close();
        }
        boolean ok = posee.get() && n1 == n0 + 1 && w.code() == 503 && Arrays.equals(w.corps(), Serveur.generique(503))
                && l.endsWith(" ecriture POST /notes identite " + idA + " cle - issue malade cause "
                + Hote.CAUSE_VALIDATION_PAS_PARTIE) && r.endsWith(" : cause " + Hote.CAUSE_VALIDATION_PAS_PARTIE)
                && !r.contains(idA) && ecrites == 0 && malade.contains("(OutOfMemoryError)");
        return new String[] {ok ? "ok" : "echec", "l'hote rendu malade par un autre fil pendant l'appel"
            + " d'une creation (a la preparation de l'INSERT : " + posee.get() + ", instances " + n0 + " puis " + n1
            + "), l'appel ecrit et rend sa cle : " + w.dire() + " ; la ligne d'ecriture : " + (l.isEmpty() ? "aucune"
            : l.substring(l.indexOf(" ecriture ") + 1).replace(idA, "<A>")) + " ; la ligne de la requete : "
            + r.substring(r.indexOf(' ') + 1) + " ; en base : " + ecrites + " ; " + malade};
    }

    /**
     * JE14 : un flux du journal qui écrit dans `dans`, puis, armé, lève IOException à chaque écriture (un disque
     * plein). JE14b : `garde`, il garde aussi ce qui échoue, et l'essai y lit ce que le serveur a voulu écrire.
     */
    private static final class FluxEnPanne extends OutputStream {
        private final ByteArrayOutputStream dans;
        private final boolean garde;
        private volatile boolean armee;
        private volatile boolean apresUneDemande;

        FluxEnPanne(ByteArrayOutputStream dans) {
            this(dans, false);
        }

        /** `garde` : en panne dès sa première écriture. */
        FluxEnPanne(ByteArrayOutputStream dans, boolean garde) {
            this.dans = dans;
            this.garde = garde;
            this.armee = garde;
        }

        @Override
        public void write(int b) throws IOException {
            if (!armee || garde) {
                dans.write(b);
            }
            if (armee) {
                throw new IOException("disque plein (simule par le banc)");
            }
        }

        @Override
        public void write(byte[] b, int o, int n) throws IOException {
            if (!armee || garde) {
                dans.write(b, o, n);
            }
            if (armee) {
                throw new IOException("disque plein (simule par le banc)");
            }
            if (apresUneDemande && new String(b, o, n, StandardCharsets.UTF_8).contains(" demandee")) {
                apresUneDemande = false;
                armee = true;
            }
        }
    }

    /**
     * JE14 : une écriture du journal qui échoue. Un hôte du banc neuf, son serveur sur un journal que l'essai met en
     * panne (FluxEnPanne).
     */
    private static void journalEnPanne(Connection adm) throws Exception {
        Hote h = duBanc();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        JOURNAUX.add(j);
        ByteArrayOutputStream al = new ByteArrayOutputStream();
        JOURNAUX.add(al);
        FluxEnPanne flux = new FluxEnPanne(j);
        Serveur v = Serveur.demarrer(h, 0, new PrintStream(flux, true, StandardCharsets.UTF_8), false,
                new PrintStream(al, true, StandardCharsets.UTF_8));
        SERVEURS.add(v);
        int p = v.port();
        String o = origine(p);
        Reponse ra = envoyer(p, connexion(p, corpsDe(A, MDP)));
        String sA = pose(ra, SESSION);
        pose(ra, APPAREIL);
        String jA = jetonDu(ra);
        if (ra.code() != 200 || jA == null) {
            throw new IllegalStateException("A ne se connecte pas (JE14) : " + ra.dire());
        }
        String cA = "Cookie: " + SESSION + "=" + sA;
        String xA = "Badge-Jeton: " + jA;
        String idA = identite(adm, A);
        String sqlTitres = "SELECT count(*)::text FROM \"public\".\"Note\" WHERE \"title\" = ?";
        String perdu = "le titre de JE14, la ligne perdue";
        Reponse w1 = envoyer(p, poste(p, "/notes", note("le titre de JE14, avant la panne", "le corps de JE14, avant"),
                o, cA, xA));
        int e1 = lignesAvec(j, " ecriture ").size();
        int alertes1 = lignesAvec(al, " ALERTE : ").size();
        flux.apresUneDemande = true;
        Reponse w2 = envoyer(p, poste(p, "/notes", note(perdu, "le corps de JE14, la ligne perdue"), o, cA, xA));
        List<String> restees = lignesAvec(j, " ecriture ");
        boolean demandeeReste = flux.armee && restees.size() == e1 + 1 && restees.get(e1).endsWith(" ecriture POST /notes"
                + " identite " + idA + " cle - demandee");
        int alertes2 = lignesAvec(al, " ALERTE : ").size();
        int ecrite = Integer.parseInt(valeur(adm, sqlTitres, perdu));
        int a2 = notesDe(adm, idA);
        long n2 = h.instanciations();
        Reponse w3 = envoyer(p, b(tete(p, "POST", "/notes", o, cA, xA, "Content-Type: application/json",
                "Content-Length: 500")));
        int a3 = notesDe(adm, idA);
        long n3 = h.instanciations();
        // l'empreinte de A est à refaire ; la connexion servie sur ce journal mort la refait : elle ÉCRIT en base, sans aucune
        // ligne. C'est ce que dit l'alerte ; joué, et plus seulement lu.
        String faible = new Empreintes(Empreintes.PLANCHER).hacher(b(MDP));
        try (PreparedStatement ps = adm.prepareStatement("UPDATE \"public\".\"User\" SET \"password\" = ? WHERE"
                + " \"email\" = ?")) {
            ps.setString(1, faible);
            ps.setString(2, A);
            if (ps.executeUpdate() != 1) {
                throw new IllegalStateException("l'empreinte de A n'est pas posee (JE14)");
            }
        }
        int t3 = j.size();
        Reponse k1 = envoyer(p, connexion(p, corpsDe(A, MDP)));
        String refaite = valeur(adm, "SELECT \"password\" FROM \"public\".\"User\" WHERE \"email\" = ?", A);
        boolean ecritSansLigne = !faible.equals(refaite) && refaite.startsWith("pbkdf2-sha256$" + Empreintes.ITERATIONS + "$")
                && j.size() == t3;
        String sK = pose(k1, SESSION);
        pose(k1, APPAREIL);
        String jK = jetonDu(k1);
        Reponse k2 = envoyer(p, b(tete(p, "POST", "/badge/logout", o, "Cookie: " + SESSION + "=" + sK, "Badge-Jeton: "
                + jK)));
        boolean badgeSansLigne = k1.code() == 200 && sK != null && jK != null && k2.code() == 200 && j.size() == t3;
        flux.armee = false;
        int t4 = j.size();
        Reponse w4 = envoyer(p, poste(p, "/notes", note("le titre de JE14, apres la reparation", "le corps de JE14,"
                + " apres"), o, cA, xA));
        String l4 = derniere(j);
        int a4 = notesDe(adm, idA);
        long n4 = h.instanciations();
        int e4 = lignesAvec(j, " ecriture ").size();
        Reponse d5 = envoyer(p, b(tete(p, "DELETE", "/notes/" + cleDu(w1), o, cA, xA)));
        String l5 = derniere(j);
        Reponse g = envoyer(p, b(tete(p, "GET", "/badge", o, cA)));
        v.close();
        h.fermerLaBase();
        List<String> alertes = lignesAvec(al, " ALERTE : ");
        String alerte = alertes.isEmpty() ? "" : alertes.get(0);
        boolean sans = w3.code() == 503 && w3.ms() < 1500 && Arrays.equals(w3.corps(), Serveur.generique(503))
                && a3 == a2 && n3 == n2;
        boolean encore = w4.code() == 503 && Arrays.equals(w4.corps(), Serveur.generique(503)) && j.size() > t4
                && l4.contains(" POST /notes 503 journal ") && l4.contains("journal en echec") && !l4.contains(idA)
                && a4 == a2 && n4 == n2 && e4 == e1 + 1;
        boolean suppression = d5.code() == 503 && Arrays.equals(d5.corps(), Serveur.generique(503))
                && l5.contains(" DELETE /notes/:id 503 journal ") && !l5.contains(idA)
                && valeur(adm, "SELECT \"title\" FROM \"public\".\"Note\" WHERE \"id\" = ?::uuid", cleDu(w1)) != null;
        boolean uneAlerte = alertes1 == 0 && alertes2 == 1 && alertes.size() == 1
                && alerte.contains("le journal du serveur est en echec") && !alerte.contains(idA) && !alerte.contains(sA)
                && !alerte.contains(jA) && !alerte.contains(perdu);
        // l'alerte ne dit refusées que les routes du module qui écrivent.
        boolean ditVrai = alerte.contains(" : toute requete d'une route du module qui ecrit est refusee (503) jusqu'au"
                + " redemarrage du serveur ; le reste n'est pas refuse pour cette raison et ses lignes peuvent se perdre :"
                + " une lecture et, avec un badge, la deconnexion et la connexion, qui peut ecrire dans la base (le"
                + " rehachage d'une empreinte)") && !alerte.contains("toute requete qui ecrit")
                && !alerte.contains("est servi");
        ligne(w1.code() == 200 && e1 == 2 && w2.code() == 200 && ecrite == 1 && demandeeReste && sans && encore && suppression
                && uneAlerte && ditVrai && badgeSansLigne && ecritSansLigne && g.code() == 200, "JE14", "journal",
                "une ecriture du journal qui echoue : une creation avant la panne " + w1.dire() + ", ses lignes : "
                + e1 + " ; le journal en panne apres la ligne demandee de la creation suivante " + w2.dire() + " (validee :"
                + " la note en base " + ecrite + " fois ; sa ligne d'issue perdue, rien ne la defait ; sa demandee reste,"
                + " " + demandeeReste + ") ; la tete seule de celle d'apres " + w3.dire()
                + " (corps generique : " + Arrays.equals(w3.corps(), Serveur.generique(503)) + ", instances " + n2
                + " puis " + n3 + ", notes de A " + a2 + " puis " + a3 + ") ; une connexion du badge " + k1.dire()
                + " puis sa deconnexion " + k2.dire() + ", servies et leurs lignes perdues : " + badgeSansLigne
                + ", et cette connexion a refait l'empreinte de A en base, sans ligne : " + ecritSansLigne + " ; le"
                + " journal repare, une creation " + w4.dire() + " (jusqu'au redemarrage), sa ligne de requete : "
                + l4.substring(l4.indexOf(' ') + 1) + " ; lignes d'ecriture : " + e1 + " puis " + e4 + " ; DELETE /notes/:id "
                + d5.dire() + " (" + l5.substring(l5.indexOf(' ') + 1) + ") ; lignes d'alerte : " + alertes1 + " avant la"
                + " panne, " + alertes2 + " apres la ligne perdue, " + alertes.size() + " a la fin, et elle dit vrai"
                + " : " + ditVrai + " ; la voici : " + alerte.substring(alerte.indexOf(' ') + 1)
                + " ; GET /badge " + g.dire());
    }

    /**
     * JE20 (l'ASVS 5.0.0, 7.4.2) : une LIMITE, jouée pour qu'elle soit dite juste : un compte supprimé en base, à la
     * main, garde sa session jusqu'à son échéance (`fermer <adresse>` ne le trouve plus, `fermer tout` si : JE28b). Ce
     * que la base en garde : sa création est refusée (la note n'aurait plus d'auteur), et il ne se reconnecte pas.
     */
    private static void compteSupprime(Connection adm) throws Exception {
        Hote h = duBanc();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        String o = origine(p);
        String parti = "http-parti@essai.fr";
        if (!h.creerUnCompte(b(parti), b(MDP)).genre().equals("cree")) {
            throw new IllegalStateException("le compte de JE20 n'est pas cree");
        }
        Reponse r = envoyer(p, connexion(p, corpsDe(parti, MDP)));
        String s = pose(r, SESSION);
        pose(r, APPAREIL);
        String jeton = jetonDu(r);
        String c = "Cookie: " + SESSION + "=" + s;
        String id = identite(adm, parti);
        int supprimes;
        try (PreparedStatement ps = adm.prepareStatement("DELETE FROM \"public\".\"User\" WHERE \"email\" = ?")) {
            ps.setString(1, parti);
            supprimes = ps.executeUpdate();
        }
        Reponse g = envoyer(p, b(tete(p, "GET", "/badge", o, c)));
        Reponse w = envoyer(p, poste(p, "/notes", note("le titre de JE20", "le corps de JE20"), o, c, "Badge-Jeton: "
                + jeton));
        String lw = derniere(j);
        int n = notesDe(adm, id);
        Reponse r2 = envoyer(p, connexion(p, corpsDe(parti, MDP)));
        Reponse f = envoyer(p, b(tete(p, "POST", "/badge/logout", o, c, "Badge-Jeton: " + jeton)));
        Reponse g2 = envoyer(p, b(tete(p, "GET", "/badge", o, c)));
        v.close();
        h.fermerLaBase();
        ligne(r.code() == 200 && supprimes == 1 && g.code() == 200 && w.code() == 403 && n == 0 && r2.code() == 401
                && f.code() == 200 && g2.code() == 401, "JE20", "badge", "LIMITE (ASVS 7.4.2), un compte supprime en"
                + " base pendant sa session : GET /badge " + g.dire() + " (la session vit encore) ; sa creation " + w.dire()
                + " (" + lw.substring(lw.indexOf(' ') + 1) + "), ses notes : " + n + " ; une nouvelle connexion " + r2.dire()
                + " ; sa deconnexion " + f.dire() + ", puis GET /badge " + g2.dire());
    }

    /**
     * JE14b (point 5) : un journal en échec DÈS LE DÉMARRAGE, le disque encore plein au redémarrage. (1) La ligne de
     * commande, sur une sortie dont chaque écriture échoue (FluxEnPanne, qui la garde) : la ligne `SERT :` échoue, et
     * l'alerte part sur le flux d'erreur sans attendre une requête ; la connexion et `GET /badge` sont servies, une
     * création répond 503, sa tête seule, sans aucune note ; une seule alerte à la fin. (2) Le mode de développement
     * local : sa bannière échoue, et l'alerte est là quand Serveur.demarrer rend la main (un hôte sans base : aucune
     * requête n'est envoyée).
     */
    private static void journalEnPanneAuDemarrage(Connection adm) throws Exception {
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        ByteArrayOutputStream al = new ByteArrayOutputStream();
        JOURNAUX.add(sortie);
        JOURNAUX.add(al);
        PrintStream enPanne = new PrintStream(new FluxEnPanne(sortie, true), true, StandardCharsets.UTF_8);
        PrintStream erreurs = new PrintStream(al, true, StandardCharsets.UTF_8);
        String[] args = Jetable.avec(module.toString(), "--empreinte-du-manifeste", empreinte(module), "--port", "0",
            "--port-de-la-base", String.valueOf(port), "--base", BASE, "--role", HWEB, "--role-du-badge", HCLE,
            "--role-de-l-etat", HETAT, "--plusieurs-serveurs");
        Thread t = new Thread(() -> Serveur.executer(args, enPanne, erreurs), "essai-journal-en-panne-au-demarrage");
        t.setDaemon(true);
        t.start();
        int p = portDe(ligneSert(sortie));
        long debut = System.nanoTime();
        while (ms(debut) < 2_000 && lignesAvec(al, " ALERTE : ").isEmpty()) {
            Thread.sleep(50);
        }
        int avant = lignesAvec(al, " ALERTE : ").size();
        String vu = "le serveur ne demarre pas";
        boolean servi = false;
        if (p > 0) {
            String o = origine(p);
            Reponse ra = envoyer(p, connexion(p, corpsDe(A, MDP)));
            String sA = pose(ra, SESSION);
            pose(ra, APPAREIL);
            String jA = jetonDu(ra);
            String idA = identite(adm, A);
            int n1 = notesDe(adm, idA);
            Reponse w = envoyer(p, b(tete(p, "POST", "/notes", o, "Cookie: " + SESSION + "=" + sA, "Badge-Jeton: " + jA,
                    "Content-Type: application/json", "Content-Length: 500")));
            int n2 = notesDe(adm, idA);
            Reponse g = envoyer(p, b(tete(p, "GET", "/badge", o, "Cookie: " + SESSION + "=" + sA)));
            servi = ra.code() == 200 && w.code() == 503 && w.ms() < 1500 && Arrays.equals(w.corps(), Serveur.generique(503))
                    && lignesAvec(sortie, " POST /notes 503 journal ").size() == 1 && n2 == n1 && g.code() == 200;
            vu = "la connexion " + ra.dire() + ", la tete seule d'une creation " + w.dire() + " (notes de A " + n1 + " puis "
                    + n2 + "), GET /badge " + g.dire();
        }
        int apres = lignesAvec(al, " ALERTE : ").size();

        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, empreinte(module)));
        HOTES.add(h);
        ByteArrayOutputStream dev = new ByteArrayOutputStream();
        ByteArrayOutputStream alDev = new ByteArrayOutputStream();
        Serveur v = Serveur.demarrer(h, 0, new PrintStream(new FluxEnPanne(dev, true), true, StandardCharsets.UTF_8), true,
                new PrintStream(alDev, true, StandardCharsets.UTF_8));
        int alertesDev = lignesAvec(alDev, " ALERTE : ").size();
        v.close();
        boolean banniere = dev.toString(StandardCharsets.UTF_8).startsWith("MODE DE DEVELOPPEMENT LOCAL");
        ligne(p > 0 && avant == 1 && servi && apres == 1 && banniere && alertesDev == 1, "JE14b", "journal", "un journal en echec des le demarrage : la ligne de commande, sa ligne SERT perdue, l'alerte avant"
                + " toute requete : " + avant + " ; " + vu + " ; lignes d'alerte a la fin : " + apres + " ; le mode de"
                + " developpement local, sa banniere perdue (" + banniere + "), l'alerte quand demarrer rend la main : "
                + alertesDev);
    }

    /**
     * JE15 : envoie cette tête seule (son corps annoncé, jamais envoyé), puis : `couper`, attend 500 ms et coupe la
     * connexion (RST : SO_LINGER à 0) sans rien lire (null) ; sinon ferme l'envoi (FIN) et lit la réponse : le serveur
     * lit la fin du flux au lieu du corps.
     */
    private static Reponse sansLeCorps(int p, String tete, boolean couper) throws Exception {
        long debut = System.nanoTime();
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), p), 2000);
            s.setSoTimeout(15_000);
            OutputStream out = s.getOutputStream();
            out.write(tete.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            if (couper) {
                Thread.sleep(500);
                s.setSoLinger(true, 0);
                return null;
            }
            s.shutdownOutput();
            byte[] tout;
            try {
                tout = s.getInputStream().readAllBytes();
            } catch (SocketTimeoutException | java.net.SocketException e) {
                tout = new byte[0];
            }
            return lire(tout, ms(debut));
        }
    }

    /**
     * JE15 : un corps annoncé qui n'arrive pas, la session et le jeton contrôlés, compte dans le quota et laisse sa
     * ligne d'écriture (qui l'a fait), sans aucune valeur. La ligne de la requête porte la même cause, jamais
     * l'identité.
     */
    private static void corpsNonRecus(Connection adm) throws Exception {
        Hote h = duBanc();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        String o = origine(p);
        Reponse ra = envoyer(p, connexion(p, corpsDe(A, MDP)));
        String sA = pose(ra, SESSION);
        pose(ra, APPAREIL);
        String jA = jetonDu(ra);
        if (ra.code() != 200 || jA == null) {
            throw new IllegalStateException("A ne se connecte pas (JE15) : " + ra.dire());
        }
        String cA = "Cookie: " + SESSION + "=" + sA;
        String xA = "Badge-Jeton: " + jA;
        String idA = identite(adm, A);
        java.util.UUID uA = java.util.UUID.fromString(idA);
        String json = "Content-Type: application/json";
        String cinqCents = "Content-Length: 500";
        int a0 = notesDe(adm, idA);
        long n0 = h.instanciations();
        Reponse faux = envoyer(p, b(tete(p, "POST", "/notes", o, cA, "Badge-Jeton: " + invente('J'), json, cinqCents)));
        int q0 = h.quota().de(uA);
        String seule = tete(p, "POST", "/notes", o, cA, xA, json, cinqCents);
        Reponse lente = envoyer(p, b(seule));
        int q1 = h.quota().de(uA);
        sansLeCorps(p, seule, true);
        int fermees = 0;
        long plusLongue = 0;
        for (int k = 0; k < Hote.CREATIONS_PAR_HEURE - 2; k++) {
            Reponse f = sansLeCorps(p, seule, false);
            fermees += f.code() == 400 ? 1 : 0;
            plusLongue = Math.max(plusLongue, f.ms());
        }
        int q2 = h.quota().de(uA);
        Reponse deTrop = envoyer(p, b(seule));
        int q3 = h.quota().de(uA);
        v.close();
        h.fermerLaBase();
        String attendue = " ecriture POST /notes identite " + idA + " cle - issue corps cause " + Hote.CAUSE_CORPS_NON_RECU;
        List<String> ecritures = lignesAvec(j, " ecriture ");
        int dites = 0;
        for (String l : ecritures) {
            dites += l.endsWith(attendue) ? 1 : 0;
        }
        List<String> l408 = lignesAvec(j, " POST /notes 408 ");
        List<String> l400 = lignesAvec(j, " POST /notes 400 ");
        List<String> coupee = lignesAvec(j, " POST /notes 0 ");
        boolean requetes = l408.size() == 1 && l408.get(0).endsWith(" ; cause " + Hote.CAUSE_CORPS_NON_RECU)
                && l400.size() == Hote.CREATIONS_PAR_HEURE - 2 && coupee.size() == 1
                && coupee.get(0).contains("connexion : ");
        for (String l : l400) {
            requetes &= l.endsWith(" ; cause " + Hote.CAUSE_CORPS_NON_RECU) && !l.contains(idA);
        }
        boolean rien = notesDe(adm, idA) == a0 && h.instanciations() == n0;
        ligne(faux.code() == 403 && q0 == 0 && lente.code() == 408 && lente.ms() >= 5000 && q1 == 1
                && fermees == Hote.CREATIONS_PAR_HEURE - 2 && q2 == Hote.CREATIONS_PAR_HEURE && deTrop.code() == 429
                && deTrop.ms() < 1500 && q3 == q2 && ecritures.size() == Hote.CREATIONS_PAR_HEURE
                && dites == Hote.CREATIONS_PAR_HEURE && requetes && rien, "JE15", "quota", "la tete seule"
                + " d'une creation de A, son corps jamais envoye : au faux jeton " + faux.dire() + " (dans le quota : " + q0
                + ") ; gardee ouverte " + lente.dire() + " (dans le quota : " + q1 + ") ; coupee (RST) ; fermee (FIN) "
                + fermees + " fois, 400, la plus longue en " + plusLongue + " ms ; dans le quota : " + q2 + " ; la tete"
                + " suivante " + deTrop.dire() + " (rien lu, rien compte : " + q3 + ") ; lignes d'ecriture : "
                + ecritures.size() + ", dont " + dites + " `cle - issue corps cause " + Hote.CAUSE_CORPS_NON_RECU + "` ;"
                + " lignes de requete : 408 " + l408.size() + ", 400 " + l400.size() + ", coupee " + coupee.size()
                + " (la cause, jamais l'identite : " + requetes + ") ; notes et instances inchangees : " + rien);
    }

    /**
     * JE16, sur un hôte du banc neuf. Hote.peutCreer, appelé directement : `admise` avec la session, sans repousser
     * son dernier usage ; `refusee` (cause 11) pour une session inventée ou absente, et non « quota » ; `limite`
     * (cause 13) le quota plein (rempli par l'essai, directement).
     */
    private static void sessionsEtJetons(Connection adm) throws Exception {
        Hote h = duBanc();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        String o = origine(p);
        Sessions magasin = h.sessions();
        Reponse ra = envoyer(p, connexion(p, corpsDe(A, MDP)));
        String sA = pose(ra, SESSION);
        pose(ra, APPAREIL);
        String jA = jetonDu(ra);
        if (ra.code() != 200 || jA == null) {
            throw new IllegalStateException("A ne se connecte pas (JE16) : " + ra.dire());
        }
        String cA = "Cookie: " + SESSION + "=" + sA;
        String xA = "Badge-Jeton: " + jA;
        String faux = "Badge-Jeton: " + invente('J');
        String json = "Content-Type: application/json";
        String cinqCents = "Content-Length: 500";
        long u0 = magasin.dernierUsage(sA);
        Thread.sleep(30);
        Reponse w1 = envoyer(p, b(tete(p, "POST", "/notes", o, cA, faux, json, cinqCents)));
        Reponse w2 = envoyer(p, b(tete(p, "POST", "/badge/logout", o, cA, faux)));
        long u1 = magasin.dernierUsage(sA);
        Thread.sleep(30);
        Reponse w3 = envoyer(p, poste(p, "/notes", note("le titre de JE16", "le corps de JE16"), o, cA, xA));
        long u2 = magasin.dernierUsage(sA);
        Thread.sleep(30);
        Reponse w4 = envoyer(p, b(tete(p, "GET", "/notes", o, cA)));
        long u3 = magasin.dernierUsage(sA);
        Thread.sleep(30);
        Hote.IssueDuBadge e1 = h.peutCreer(sA);
        long u4 = magasin.dernierUsage(sA);
        Hote.IssueDuBadge e2 = h.peutCreer(invente('S'));
        Hote.IssueDuBadge e3 = h.peutCreer(null);
        java.util.UUID uA = java.util.UUID.fromString(identite(adm, A));
        int remplies = 0;
        while (h.quota().essayer(uA)) {
            remplies++;
        }
        Hote.IssueDuBadge e4 = h.peutCreer(sA);
        v.close();
        h.fermerLaBase();
        boolean http = w1.code() == 403 && w1.ms() < 1500 && w2.code() == 403 && u0 > 0 && u1 == u0 && w3.code() == 200
                && u2 > u1 && w4.code() == 501 && u3 > u2;
        boolean place = e1.genre().equals("admise") && uA.equals(e1.identite()) && u4 == u3
                && e2.genre().equals("refusee") && e2.cause() == Hote.CAUSE_SANS_SESSION && e3.genre().equals("refusee")
                && e4.genre().equals("limite") && e4.cause() == Hote.CAUSE_QUOTA;
        ligne(http && place, "JE16", "jeton", "la session de A : une creation au faux jeton " + w1.dire()
                + ", une deconnexion au faux jeton " + w2.dire() + " : son dernier usage " + (u1 == u0 ? "inchange"
                : "REPOUSSE") + " ; une creation au bon jeton " + w3.dire() + " : repousse " + (u2 > u1) + " ; une lecture "
                + w4.dire() + " : repousse " + (u3 > u2) + " ; Hote.peutCreer appele directement : avec la session "
                + e1.genre() + " (dernier usage inchange : " + (u4 == u3) + "), une session inventee " + e2.genre()
                + " cause " + e2.cause() + ", sans cookie " + e3.genre() + ", le quota rempli (" + remplies + " de plus) "
                + e4.genre() + " cause " + e4.cause());
    }

    /**
     * JE17, le quota par HTTP : une création refusée (par le module : 400 ; par la règle d'écriture : 403) compte ;
     * `POST /notes` et `POST /shares` ont une seule file (60 en tout, puis 429 sur l'une et l'autre, la tête seule,
     * sans attendre de corps ; un 429 ne compte pas). JE17b, le second contrôle de la session dans Hote.creerEnHttp :
     * la tête d'une création de B, puis son corps 900 ms plus tard ; l'essai ferme les sessions de B une fois la tête
     * contrôlée (son dernier usage repoussé par le bon jeton) : 401 cause 11, rien n'est écrit, compté ni appelé,
     * aucune ligne d'écriture.
     */
    private static void quotaEtSecondControle(Connection adm) throws Exception {
        Hote h = duBanc();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        String o = origine(p);
        String json = "Content-Type: application/json";
        String cinqCents = "Content-Length: 500";
        Reponse ra = envoyer(p, connexion(p, corpsDe(A, MDP)));
        String sA = pose(ra, SESSION);
        pose(ra, APPAREIL);
        String jA = jetonDu(ra);
        Reponse rb = envoyer(p, connexion(p, corpsDe(B, MDP)));
        String sB = pose(rb, SESSION);
        pose(rb, APPAREIL);
        String jB = jetonDu(rb);
        if (ra.code() != 200 || rb.code() != 200 || jA == null || jB == null) {
            throw new IllegalStateException("A ou B ne se connecte pas (JE17) : " + ra.dire() + ", " + rb.dire());
        }
        String cA = "Cookie: " + SESSION + "=" + sA;
        String cB = "Cookie: " + SESSION + "=" + sB;
        String xA = "Badge-Jeton: " + jA;
        String xB = "Badge-Jeton: " + jB;
        String idA = identite(adm, A);
        String idB = identite(adm, B);
        java.util.UUID uA = java.util.UUID.fromString(idA);
        java.util.UUID uB = java.util.UUID.fromString(idB);
        Hote.Quota quota = h.quota();

        // JE17 : une création refusée compte, une seule file pour les deux routes.
        Reponse w0 = envoyer(p, poste(p, "/notes", note("le titre de JE17, B", "le corps de JE17, B"), o, cB, xB));
        String kB = cleDu(w0);
        int q0 = quota.de(uA);
        SECRETS.add("le titre de JE17, un auteur");
        Reponse w1 = envoyer(p, poste(p, "/notes", b("{\"title\":\"le titre de JE17, un auteur\",\"body\":\"b\",\"public\""
                + ":false,\"author\":\"" + idA + "\"}"), o, cA, xA));
        int q1 = quota.de(uA);
        Reponse w2 = envoyer(p, poste(p, "/shares", b("{\"note\":\"" + kB + "\",\"with\":\"" + idA + "\"}"), o, cA, xA));
        int q2 = quota.de(uA);
        byte[] corpsA = note("le titre de JE17, A", "le corps de JE17, A");
        int admises = 0;
        String kA = null;
        for (int k = 0; k < 57; k++) {
            Reponse w = envoyer(p, poste(p, "/notes", corpsA, o, cA, xA));
            if (w.code() == 200) {
                admises++;
                kA = kA == null ? cleDu(w) : kA;
            }
        }
        int q3 = quota.de(uA);
        Reponse w3 = envoyer(p, poste(p, "/shares", b("{\"note\":\"" + kA + "\",\"with\":\"" + idB + "\"}"), o, cA, xA));
        int q4 = quota.de(uA);
        Reponse w4 = envoyer(p, b(tete(p, "POST", "/shares", o, cA, xA, json, cinqCents)));
        Reponse w5 = envoyer(p, b(tete(p, "POST", "/notes", o, cA, xA, json, cinqCents)));
        int q5 = quota.de(uA);
        int lignesA = issues(j, " identite " + idA + " ").size();
        ligne(w0.code() == 200 && kB != null && q0 == 0 && w1.code() == 400 && q1 == 1 && w2.code() == 403 && q2 == 2
                && admises == 57 && q3 == 59 && w3.code() == 200 && q4 == 60 && w4.code() == 429 && w4.ms() < 1500
                && w5.code() == 429 && w5.ms() < 1500 && q5 == 60 && lignesA == 60, "JE17", "quota", "le quota de A par"
                + " HTTP : " + q0 + " ; POST /notes nommant un auteur " + w1.dire() + " : " + q1 + " ; POST /shares de la"
                + " note de B " + w2.dire() + " : " + q2 + " (les refus comptent) ; 57 POST /notes, " + admises
                + " admises : " + q3 + " ; POST /shares de sa note " + w3.dire() + " : " + q4 + " ; puis la tete seule de"
                + " POST /shares " + w4.dire() + " et de POST /notes " + w5.dire() + " (une seule file) : " + q5 + " ;"
                + " lignes d'ecriture de A : " + lignesA);

        // JE17b : la session de B se ferme pendant la lecture du corps ; creerEnHttp la recontrôle.
        Sessions magasin = h.sessions();
        byte[] corpsB = note("le titre de JE17b", "le corps de JE17b");
        byte[] teteB = b(tete(p, "POST", "/notes", o, cB, xB, json, "Content-Length: " + corpsB.length));
        int lignesB = lignesAvec(j, " identite " + idB + " ").size();
        int notesB = notesDe(adm, idB);
        int qB = quota.de(uB);
        long n0 = h.instanciations();
        Thread.sleep(30);
        long avant = magasin.dernierUsage(sB);
        long debut = System.nanoTime();
        int[] fermees = {-1};
        long[] fermeA = {-1};
        Thread fermeuse = new Thread(() -> {
            try {
                while (magasin.dernierUsage(sB) == avant && ms(debut) < 5000) {
                    Thread.sleep(5);
                }
                Thread.sleep(200);
                fermeA[0] = ms(debut);
                fermees[0] = h.fermerLesSessionsDe(uB);
            } catch (InterruptedException x) {
                Thread.currentThread().interrupt();
            }
        }, "essai-JE17b");
        fermeuse.start();
        Reponse r = envoyer(p, new byte[][] {teteB, corpsB}, new long[] {0, 900});
        fermeuse.join(10_000);
        String lr = derniere(j);
        boolean rien = lignesAvec(j, " identite " + idB + " ").size() == lignesB && notesDe(adm, idB) == notesB
                && quota.de(uB) == qB && h.instanciations() == n0;
        v.close();
        h.fermerLaBase();
        ligne(r.code() == 401 && "Badge".equals(r.entete("www-authenticate")) && fermees[0] == 1 && fermeA[0] >= 0
                && fermeA[0] < 900 && r.ms() >= 900 && lr.contains("POST /notes 401 refusee") && lr.endsWith("cause "
                + Hote.CAUSE_SANS_SESSION) && rien, "JE17b", "jeton", "la tete d'une creation de B, son corps a 900 ms ;"
                + " ses sessions fermees par l'essai a " + fermeA[0] + " ms (" + fermees[0] + ") : " + r.dire() + " ; la"
                + " ligne de la requete : " + lr.substring(Math.max(0, lr.indexOf("POST /notes"))) + " ; rien d'ecrit, de"
                + " compte ni d'appele, aucune ligne d'ecriture : " + rien);
    }

    /**
     * Un hôte neuf refuse de démarrer et dit 53300. Un hôte qui sert, sa connexion coupée par la base puis sa place
     * prise : la création suivante répond 500 (la coupure, issue `base`) ; celle d'après, 503, la reconnexion refusée
     * faute de place ; la raison, lue par un appel direct de creerEnHttp, dit 53300 ; la place rendue, l'hôte se
     * reconnecte et écrit (le manque de place passe) ; aucune des trois
     * autres n'écrit, et aucune connexion du rôle ne reste. base.ps1 tient pour voulus les refus du journal de la base
     * qui nomment HPL, et pour une faute tout autre refus faute de place.
     */
    private static void epuisement(Connection adm) throws Exception {
        executer(adm, "CREATE ROLE " + HPL + " LOGIN CONNECTION LIMIT 1", "GRANT " + APP + " TO " + HPL,
                Jetable.ARMER);
        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, empreinte(module)));
        HOTES.add(h);
        h.ouvrirLaBase(conf(HPL));
        h.ouvrirLeBadge(conf(HCLE));
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        String o = origine(p);
        Reponse ra = envoyer(p, connexion(p, corpsDe(A, MDP)));
        String sA = pose(ra, SESSION);
        pose(ra, APPAREIL);
        String jA = jetonDu(ra);
        if (ra.code() != 200 || jA == null) {
            throw new IllegalStateException("A ne se connecte pas (BD85) : " + ra.dire());
        }
        String cA = "Cookie: " + SESSION + "=" + sA;
        String xA = "Badge-Jeton: " + jA;
        String idA = identite(adm, A);
        Reponse w0 = envoyer(p, poste(p, "/notes", note("le titre de BD85, avant", "le corps de BD85, avant"), o, cA, xA));
        String cle0 = cleDu(w0);
        // Un hôte neuf, pendant que h tient la seule place du rôle.
        Hote neuf = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, empreinte(module)));
        HOTES.add(neuf);
        String demarrage = "DEMARRE (aucun refus)";
        try {
            neuf.ouvrirLaBase(conf(HPL));
        } catch (Hote.Refuse e) {
            demarrage = e.getMessage();
        }
        // La connexion de h coupée par la base, puis sa place prise par une connexion d'essai, avant lui (chaque essai
        // refusé d'ici est un refus voulu, qui nomme HPL au journal de la base).
        String coupee = valeur(adm, "SELECT pg_catalog.pg_terminate_backend(" + h.base().pid() + ")::text");
        Connection place = null;
        int refusDeLaBoucle = 0;
        long debut = System.nanoTime();
        while (place == null && ms(debut) < 5000) {
            try {
                place = DriverManager.getConnection(urlDe(HPL));
            } catch (SQLException e) {
                if ("53300".equals(e.getSQLState())) {
                    refusDeLaBoucle++;
                }
                Thread.sleep(50);
            }
        }
        int a0 = notesDe(adm, idA);
        Reponse w1 = envoyer(p, poste(p, "/notes", note("le titre de BD85, un", "le corps de BD85, un"), o, cA, xA));
        Reponse w2 = envoyer(p, poste(p, "/notes", note("le titre de BD85, deux", "le corps de BD85, deux"), o, cA, xA));
        Hote.Creation c3 = h.creerEnHttp("POST /notes", sA, jA, note("le titre de BD85, trois", "le corps BD85, trois"),
                l -> true);
        if (place != null) {
            place.close();
        }
        Reponse w4 = envoyer(p, poste(p, "/notes", note("le titre de BD85, quatre", "le corps de BD85, 4"), o, cA, xA));
        int a1 = notesDe(adm, idA);
        String raison = String.valueOf(c3.issue().detail());
        v.close();
        h.fermerLaBase();
        neuf.fermerLaBase();
        long restantes = jusquAZero(adm, "SELECT pg_catalog.count(*)::text FROM pg_catalog.pg_stat_activity WHERE usename"
                + " = '" + HPL + "'");
        // les refus voulus que BD85 a provoqués, un par connexion refusée (base.ps1 les compte au journal).
        int annonces = (demarrage.contains("(SQLSTATE 53300)") ? 1 : 0) + refusDeLaBoucle + (w2.code() == 503 ? 1 : 0)
                + (raison.contains("(SQLSTATE 53300)") ? 1 : 0);
        ligne(w0.code() == 200 && cle0 != null && demarrage.contains("(SQLSTATE 53300)")
                && demarrage.contains("l'hote refuse de demarrer") && "true".equals(coupee) && place != null
                && w1.code() == 500 && w2.code() == 503 && c3.issue().genre().equals("indisponible")
                && raison.contains("(SQLSTATE 53300)") && w4.code() == 200
                && a1 == a0 + 1 && restantes == 0, "BD85", "epuisement", "un role de connexion a lui (" + HPL + ", CONNECTION"
                + " LIMIT 1) : une creation avant " + w0.dire() + " ; un hote neuf pendant que la place est tenue : "
                + demarrage + " ; la connexion de l'hote coupee par la base (" + coupee + ") et sa place prise ("
                + (place != null) + ") : la creation suivante " + w1.dire() + ", celle d'apres " + w2.dire() + " ; un"
                + " appel direct : " + c3.issue().genre() + ", " + raison + " ; la place rendue : " + w4.dire() + " ; notes"
                + " de A : " + a0 + " puis " + a1 + " ; connexions du role restantes : " + restantes + " ; refus voulus"
                + " annonces : " + annonces + " (le demarrage refuse, " + refusDeLaBoucle + " dans la boucle qui prend la"
                + " place, les deux reconnexions refusees)");
    }

    /**
     * HC12b, sur un hôte du banc neuf : les vecteurs de HC12 (EssaisEcriture.corpsDesDeuxLecteurs, écrits pour les
     * clés de la connexion) envoyés à `POST /badge/login`. Un corps que Hote.lireLaConnexion, appelé directement,
     * refuse : 400 et le même motif au journal, rien de joué ; un corps qu'il admet : la connexion jouée (401 et une
     * cause au journal ; ou 429, cause 5, au-delà de 5 : les valeurs des vecteurs ne sont pas des adresses, elles
     * partagent une file du limiteur). Le corps vide ne s'envoie pas (Content-Length 0 est refusé dans la tête). Puis
     * les clés dans l'autre ordre, avec un vrai compte : 200 (chaque valeur lue par le nom de sa clé).
     */
    private static void deuxLecteursParHttp() throws Exception {
        Hote h = duBanc();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        String[] cles = h.clesDeLaConnexion();
        List<Object[]> corps = EssaisEcriture.corpsDesDeuxLecteurs(cles[0], cles[1], "");
        StringBuilder vus = new StringBuilder();
        int envoyes = 0;
        int ecarts = 0;
        int refuses = 0;
        int joues = 0;
        for (Object[] c : corps) {
            byte[] o = (byte[]) c[0];
            if (o.length == 0) {
                vus.append(" ; ").append(c[2]).append(" : non envoye (Content-Length 0)");
                continue;
            }
            byte[][] valeurs = new byte[2][];
            int motif = Hote.lireLaConnexion(o, cles[0], cles[1], valeurs);
            for (byte[] x : valeurs) {
                if (x != null) {
                    Arrays.fill(x, (byte) 0);
                }
            }
            Reponse r = envoyer(p, connexion(p, o));
            String l = derniere(j);
            envoyes++;
            // Admis : 401 ; ou 429, cause 5 (Hote.connecter a compté l'essai : les valeurs des vecteurs ne sont pas des
            // adresses, et toutes partagent la file des formes fausses, 5 essais par fenêtre).
            boolean bon = motif != 0 ? r.code() == 400 && l.endsWith(", motif " + motif) && !l.contains(" : cause ")
                    : (r.code() == 401 && l.contains(" : cause ") || r.code() == 429 && l.endsWith(" : cause 5"))
                    && !l.contains(" motif ");
            refuses += motif != 0 && bon ? 1 : 0;
            joues += motif == 0 && bon ? 1 : 0;
            ecarts += bon ? 0 : 1;
            vus.append(" ; ").append(c[2]).append(" : ").append(motif == 0 ? "admis" : "motif " + motif).append(" / ")
                    .append(r.dire()).append(bon ? "" : " (ECART)");
        }
        Reponse ordre = envoyer(p, connexion(p, b("{\"" + cles[1] + "\":\"" + MDP + "\",\"" + cles[0] + "\":\"" + E
                + "\"}")));
        boolean ouverte = ordre.code() == 200 && pose(ordre, SESSION) != null && pose(ordre, APPAREIL) != null
                && jetonDu(ordre) != null;
        ligne(ecarts == 0 && envoyes == corps.size() - 1 && refuses > 30 && joues == 25 && ouverte
                && Arrays.equals(cles, new String[] {"email", "password"}), "HC12b", "deux lecteurs", envoyes
                + " corps de HC12 envoyes a POST /badge/login (cles " + String.join(", ", cles) + ") : " + refuses
                + " refuses, 400 et le motif du lecteur appele directement ; " + joues + " admis, la connexion jouee (401,"
                + " une cause ; ou 429, cause 5 : ces valeurs ne sont pas des adresses et partagent la file des formes"
                + " fausses) ; ecarts : " + ecarts + " ; les cles dans l'autre ordre, avec le compte E : " + ordre.dire()
                + vus);
    }

    /** BD82 : le mode de développement local. */
    private static void developpement(int pNormal) throws Exception {
        Hote h = publique();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, true);
        int p = v.port();
        boolean banniere = j.toString(StandardCharsets.UTF_8).startsWith("MODE DE DEVELOPPEMENT LOCAL");
        Reponse r = envoyer(p, connexion(p, corpsDe(A, MDP)));
        List<String> sc = r.toutes("set-cookie");
        String s = pose(r, "badge");
        pose(r, "appareil");
        jetonDu(r);
        boolean exact = sc.size() == 2 && sc.get(0).matches("badge=[A-Za-z0-9_-]{86}; Path=/; HttpOnly; SameSite=Strict")
                && sc.get(1).matches("appareil=[A-Za-z0-9_-]{86}; Max-Age=2592000; Path=/; HttpOnly; SameSite=Strict");
        String meme = "Sec-Fetch-Site: same-origin";
        Reponse k1 = jeton(p, meme, "Cookie: badge=" + s);
        Reponse k2 = jeton(p, meme, "Cookie: " + SESSION + "=" + s);
        Reponse k3 = jeton(p, meme, "Cookie: Badge=" + s);
        Reponse k4 = jeton(pNormal, meme, "Cookie: badge=" + s);
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        ByteArrayOutputStream erreurs = new ByteArrayOutputStream();
        int code;
        try (PrintStream o = new PrintStream(sortie, true, StandardCharsets.UTF_8);
                PrintStream x = new PrintStream(erreurs, true, StandardCharsets.UTF_8)) {
            code = Serveur.executer(new String[] {sansBadge.toString(), "--empreinte-du-manifeste", empreinte(sansBadge),
                "--developpement-local"}, o, x);
        }
        ligne(banniere && r.code() == 200 && exact && k1.code() == 200 && k2.code() == 401 && k3.code() == 400
                && k4.code() == 401 && code == 2, "BD82", "developpement", "le mode est ecrit au journal des le"
                + " demarrage : " + banniere + " ; la connexion " + r.dire() + " pose badge= et appareil= sans Secure ni"
                + " prefixe : " + exact + " ; GET /badge avec badge= " + k1.dire() + ", avec __Host-badge= " + k2.dire()
                + " (ce mode ne lit que son nom), avec Badge= " + k3.dire() + " ; le serveur normal ignore badge= : "
                + k4.dire() + " ; --developpement-local pour un module sans badge : code " + code);
    }

    /**
     * BD83 : la ligne de commande du serveur, et une connexion sur le serveur qu'elle démarre. BD83b : la même en mode
     * de développement local, que la ligne `SERT :` dit ; la ligne de BD83 ne le dit pas.
     */
    private static void commande() throws Exception {
        String e = empreinte(module);
        Object[] r1 = serveur(module.toString(), "--empreinte-du-manifeste", e);
        Object[] r2 = serveur(Jetable.avec(module.toString(), "--empreinte-du-manifeste", e, "--port-de-la-base",
                String.valueOf(port), "--base", BASE, "--role", HWEB, "--role-du-badge", HWEB,
                "--role-de-l-etat", HETAT, "--plusieurs-serveurs"));
        Object[] r3 = serveur(sansBadge.toString(), "--empreinte-du-manifeste", empreinte(sansBadge), "--base", BASE);
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        PrintStream o = new PrintStream(sortie, true, StandardCharsets.UTF_8);
        JOURNAUX.add(sortie);
        String[] args = Jetable.avec(module.toString(), "--empreinte-du-manifeste", e, "--port", "0", "--port-de-la-base",
            String.valueOf(port), "--base", BASE, "--role", HWEB, "--role-du-badge", HCLE,
            "--role-de-l-etat", HETAT, "--plusieurs-serveurs");
        Thread t = new Thread(() -> Serveur.executer(args, o, o), "essai-ligne-de-commande");
        t.setDaemon(true);
        t.start();
        String sert = ligneSert(sortie);
        int p = portDe(sert);
        Reponse r = p < 0 ? null : envoyer(p, connexion(p, corpsDe(A, MDP)));
        String s = r == null ? null : pose(r, SESSION);
        if (r != null) {
            pose(r, APPAREIL);
            jetonDu(r);
        }
        boolean exact = r != null && r.toutes("set-cookie").size() == 2 && r.toutes("set-cookie").get(0).equals(SESSION
                + "=" + s + ATTRIBUTS);
        ligne((Integer) r1[0] == 2 && ((String) r1[1]).contains("--role-de-l-etat sont exiges") && (Integer) r2[0] == 1
                && ((String) r2[1]).startsWith("REFUSE") && ((String) r2[1]).contains("n'a pas les droits du role du badge")
                && (Integer) r3[0] == 2 && r != null && r.code() == 200 && exact,
                "BD83", "commande", "Serveur sans les options de la base, pour un module avec badge : code " + r1[0] + " ;"
                + " le role du badge mal choisi (" + HWEB + ") : code " + r2[0] + " (" + debutDuRefus((String) r2[1])
                + ") ; --base pour un module sans badge :"
                + " code " + r3[0] + " ; le serveur demarre par la ligne de commande (Hote.charger, les deux connexions) :"
                + " la connexion de A " + (r == null ? "sans reponse" : r.dire()) + ", Set-Cookie exact : " + exact
                + " (le serveur reste ouvert jusqu'a la fin du groupe)");

        ByteArrayOutputStream sortieDev = new ByteArrayOutputStream();
        PrintStream od = new PrintStream(sortieDev, true, StandardCharsets.UTF_8);
        JOURNAUX.add(sortieDev);
        String[] argsDev = Arrays.copyOf(args, args.length + 1);
        argsDev[args.length] = "--developpement-local";
        Thread td = new Thread(() -> Serveur.executer(argsDev, od, od), "essai-ligne-de-commande-dev");
        td.setDaemon(true);
        td.start();
        String sertDev = ligneSert(sortieDev);
        int pDev = portDe(sertDev);
        Reponse k = pDev < 0 ? null : jeton(pDev, "Sec-Fetch-Site: same-origin");
        boolean marque = sertDev != null && sertDev.startsWith("SERT : http://127.0.0.1:" + pDev + "/ (MODE DE DEVELOPPEMENT"
                + " LOCAL) ; routes : ");
        boolean sansMarque = sert != null && sert.startsWith("SERT : http://127.0.0.1:" + p + "/ ; routes : ")
                && !sert.contains("DEVELOPPEMENT");
        boolean banniere = sortieDev.toString(StandardCharsets.UTF_8).startsWith("MODE DE DEVELOPPEMENT LOCAL");
        ligne(marque && sansMarque && banniere && k != null && k.code() == 401, "BD83b", "commande", "la"
                + " ligne de commande avec --developpement-local ecrit " + debutDe(sertDev) + " (le mode dit : " + marque
                + ", apres sa banniere au demarrage : " + banniere + ") ; GET /badge sans session : " + (k == null
                ? "sans reponse" : k.dire()) + " ; sans l'option (BD83) : " + debutDe(sert) + " (le mode tu : "
                + sansMarque + ")");
        String sansControle = " ; creations servies sans ce controle (--empreinte-des-regles)";
        String fin = sansControle + " ; suppressions pas servies (--empreinte-des-regles)";
        boolean dit = sert != null && sert.endsWith(fin) && sertDev != null && sertDev.endsWith(fin)
                && sert.indexOf(sansControle) == sert.lastIndexOf(sansControle) && sert.indexOf(" ; routes : ") < sert.indexOf(sansControle);
        ligne(dit, "BD83c", "commande", "les lignes SERT de BD83 et de BD83b finissent par" + fin + " : " + dit);

        // BD83d (campagne 2) : les cinq options de la base, une à la fois manquante ; BD83 les retire toutes ensemble.
        String[] options = {"--port-de-la-base", String.valueOf(port), "--base", BASE, "--role", HWEB, "--role-du-badge",
            HCLE, "--role-de-l-etat", HETAT};
        String exigees = "ERREUR : module avec badge : --port-de-la-base, --base, --role, --role-du-badge et --role-de-l-etat"
                + " sont exiges";
        List<String> admises = new ArrayList<>();
        for (int i = 0; i < options.length; i += 2) {
            List<String> l = new ArrayList<>(List.of(module.toString(), "--empreinte-du-manifeste", e));
            for (int m = 0; m < options.length; m += 2) {
                if (m != i) {
                    l.add(options[m]);
                    l.add(options[m + 1]);
                }
            }
            Object[] sans = serveur(l.toArray(new String[0]));
            if ((Integer) sans[0] != 2 || !((String) sans[1]).startsWith(exigees)
                    || !((String) sans[1]).contains(Serveur.usage())) {
                admises.add(options[i] + " : code " + sans[0] + " (" + debutDuRefus((String) sans[1]) + ")");
            }
        }
        ligne(admises.isEmpty(), "BD83d", "commande", "chacune des cinq options de la base, manquante seule : code 2, la"
                + " phrase qui les nomme toutes, puis l'usage ; ecarts : " + admises);

        // BD83f : sans fichier de mots de passe ni option de développement, aucune ligne de commande ne
        // joint la base ; les deux à la fois non plus.
        List<String> entier = new ArrayList<>(List.of(module.toString(), "--empreinte-du-manifeste", e, "--port", "0"));
        entier.addAll(List.of(options));
        String[] hote = {"--port", String.valueOf(port), "--base", BASE, "--role", HCLE, "--empreinte-du-manifeste", e};
        List<String> refus = new ArrayList<>();
        refus.add(serveur(entier.toArray(new String[0]))[0] + "");
        entier.addAll(List.of("--secrets-de-la-base", "aucun-fichier", Base.SANS_MOT_DE_PASSE));
        refus.add(serveur(entier.toArray(new String[0]))[0] + "");
        int nommes = 0;
        for (String[] c : new String[][] {{"compte", module.toString(), "bd83f@essai.fr"}, {"regles", module.toString()},
            {"fermer", module.toString(), "--role-de-l-etat", HETAT}}) {
            String[] a = Arrays.copyOf(c, c.length + hote.length);
            System.arraycopy(hote, 0, a, c.length, hote.length);
            Object[] x = regles(a);
            refus.add(x[0] + "");
            nommes += ((String) x[1]).startsWith("ERREUR : --secrets-de-la-base est exige") ? 1 : 0;
        }
        ligne(refus.equals(List.of("2", "2", "2", "2", "2")) && nommes == 3, "BD83f", "commande", "sans --secrets-de-la-base ni "
                + Base.SANS_MOT_DE_PASSE + " : le serveur, puis avec les deux, puis compte, regles et fermer"
                + " sans aucun des deux : codes " + refus + ", la phrase qui nomme l'option : " + nommes);
    }

    /** La ligne de commande qui sert ce module sur la base des essais ; la ligne `SERT :` (null sans elle). */
    private static String sert(Path m) throws Exception {
        return sert(m, new ByteArrayOutputStream());
    }

    /** La même, ce flux pour journal. */
    private static String sert(Path m, ByteArrayOutputStream sortie) throws Exception {
        PrintStream o = new PrintStream(sortie, true, StandardCharsets.UTF_8);
        JOURNAUX.add(sortie);
        String[] a = enPlus(m, "--role-du-badge", HCLE);
        Thread t = new Thread(() -> Serveur.executer(a, o, o), "essai-ligne-de-commande-campagne");
        t.setDaemon(true);
        t.start();
        return ligneSert(sortie);
    }

    private static String[] enPlus(Path m, String... options) throws IOException {
        List<String> l = new ArrayList<>(List.of(m.toString(), "--empreinte-du-manifeste", empreinte(m), "--port-de-la-base",
                String.valueOf(port), "--base", BASE, "--role", HWEB, "--temps-max", "10000", "--plusieurs-serveurs",
                "--role-de-l-etat", HETAT));
        l.addAll(List.of(options));
        return Jetable.avec(l.toArray(new String[0]));
    }

    private static void campagne(Connection adm) throws Exception {
        String double4 = "GET /double?n=4";
        // SV16 : un module avec badge et une route qui calcule. Sans --http : aucune route servie à ce chemin.
        Hote h = Hote.charger(calcule, new Hote.Options(TEMPS, null, empreinte(calcule)));
        HOTES.add(h);
        h.ouvrirLaBase(conf(HWEB));
        h.ouvrirLeBadge(conf(HCLE));
        h.ouvrirLEtat(conf(HETAT));
        int p = demarrer(h, new ByteArrayOutputStream(), false).port();
        String s1 = sert(calculeEnHttp);
        int q = portDe(s1);
        List<String> vu = new ArrayList<>();
        vu.add("sans --http " + envoyer(p, b(tete(p, "GET", "/double?n=4"))).code());
        for (String[] e : new String[][] {{}, {"Content-Length: 0"}, {"Content-Length: 1"}, {"Transfer-Encoding: chunked"}}) {
            Reponse x = envoyer(q, b(tete(q, "GET", "/double?n=4", e)));
            vu.add(String.join("", e) + " " + x.code() + (x.code() == 200 ? " " + x.texte() : ""));
        }
        String attendu = "[sans --http 404,  200 8, Content-Length: 0 400, Content-Length: 1 400, Transfer-Encoding: chunked"
                + " 400]";
        ligne(attendu.equals(vu.toString()) && s1 != null && s1.endsWith(" ; routes : GET /double (http) ; plusieurs serveurs"
                + " admis sur cette base (--plusieurs-serveurs), sans controle qu'ils jouent le meme programme"), "SV16",
                "campagne", double4 + " d'un module avec badge : " + vu + " ; " + (s1 == null ? "aucune ligne SERT"
                : s1.substring(Math.max(0, s1.indexOf(" ; routes")))));

        // SV17 : le nom du cookie, sans `=` (ni valeur) : 400, comme sa casse différente (HC05), jamais « pas de cookie ».
        List<Integer> codes = new ArrayList<>();
        codes.add(jeton(q, "Sec-Fetch-Site: same-origin", "Cookie: " + SESSION).code());
        codes.add(jeton(q, "Sec-Fetch-Site: same-origin", "Cookie: a=b; " + SESSION + " ; c=d").code());
        codes.add(jeton(q, "Sec-Fetch-Site: same-origin", "Cookie: " + SESSION + "=").code());
        codes.add(envoyer(q, connexion(q, corpsDe(A, MDP), "Cookie: " + APPAREIL)).code());
        ligne("[400, 400, 401, 400]".equals(codes.toString()), "SV17", "campagne", "le nom d'un cookie du badge sans `=`,"
                + " seul ou entre deux autres, puis avec `=` et rien, puis celui de l'appareil sans `=` a la connexion : "
                + codes);

        // SV18, SV19 : par la ligne de commande, les deux connexions : une création, une autre avec le jeu de caractères nommé ;
        // puis une suppression, par une ligne de commande sans --empreinte-des-regles : pas servie (501), elle ne supprime rien
        // et ne s'inscrit pas au journal des écritures.
        ByteArrayOutputStream jc = new ByteArrayOutputStream();
        int c = portDe(sert(module, jc));
        Reponse r = envoyer(c, connexion(c, corpsDe(D, MDP)));
        String cookie = "Cookie: " + SESSION + "=" + pose(r, SESSION);
        pose(r, APPAREIL);
        String contre = "Badge-Jeton: " + jetonDu(r);
        String moi = identite(adm, D);
        int avant = notesDe(adm, moi);
        byte[] corps = note("campagne", "campagne corps");
        Reponse r1 = envoyer(c, poste(c, "/notes", corps, origine(c), cookie, contre));
        codes.clear();
        for (String type : new String[] {"application/json; charset=utf-8", "application/json; charset=latin1",
            "application/json;charset=utf-8", "text/plain"}) {
            codes.add(envoyer(c, octets(tete(c, "POST", "/notes", "Content-Type: " + type, "Content-Length: "
                    + corps.length, origine(c), cookie, contre), corps)).code());
        }
        int faites = notesDe(adm, moi) - avant;
        ligne(r1.code() == 200 && cleDu(r1) != null && "[200, 400, 400, 400]".equals(codes.toString()) && faites == 2, "SV18",
                "campagne", "par la ligne de commande, une creation : " + r1.code() + " ; avec un type qui nomme UTF-8, un"
                + " autre jeu, UTF-8 sans l'espace, un autre type : " + codes + " ; lignes en base : " + faites);
        Reponse s = envoyer(c, b(tete(c, "DELETE", "/notes/" + cleDu(r1), origine(c), cookie, contre)));
        String ls = derniere(jc);
        int restent = notesDe(adm, moi) - avant;
        int suppressions = lignesAvec(jc, " ecriture DELETE ").size();
        ligne(s.code() == 501 && restent == 2 && ls.contains(" DELETE /notes/:id 501 ") && ls.contains("--empreinte-des-regles")
                && suppressions == 0, "SV19", "campagne", "une suppression, la session et le jeton bons, par un"
                + " serveur demarre sans --empreinte-des-regles : " + s.code() + " ; sa ligne : " + ls.substring(
                ls.indexOf(' ') + 1) + " ; lignes en base : " + restent + " ; lignes d'ecriture DELETE : " + suppressions);

        // SV20 : un démarrage refusé après l'ouverture de la base (le rôle du badge, un port privilégié, un port pris)
        // referme ses connexions, que la ligne de commande rend la main ou finisse le processus.
        String tenues = " FROM pg_catalog.pg_stat_activity WHERE usename IN ('" + HWEB + "', '" + HCLE + "', '"
                + HETAT + "')";
        String avantEux = valeur(adm, "SELECT pg_catalog.count(*)::text" + tenues);
        codes.clear();
        List<Long> enTrop = new ArrayList<>();
        List<String> raisons = new ArrayList<>();
        for (String[] args : new String[][] {enPlus(module, "--role-du-badge", HWEB),
            enPlus(module, "--role-du-badge", HCLE, "--port", "80"),
            enPlus(module, "--role-du-badge", HCLE, "--port", String.valueOf(c))}) {
            Object[] rendu = serveur(args);
            codes.add((Integer) rendu[0]);
            raisons.add(debutDuRefus((String) rendu[1]));
            enTrop.add(jusquAZero(adm, "SELECT (pg_catalog.count(*) - " + avantEux + ")::text" + tenues));
        }
        boolean pourCela = raisons.get(0).contains("n'a pas les droits du role du badge")
                && raisons.get(1).startsWith("REFUSE : port 80 ") && raisons.get(2).startsWith("REFUSE : le serveur ne peut pas ecouter");
        ligne("[1, 1, 1]".equals(codes.toString()) && "[0, 0, 0]".equals(enTrop.toString()) && pourCela, "SV20", "campagne", "trois"
                + " demarrages refuses, la base deja ouverte : codes " + codes + ", chacun pour sa raison : " + (pourCela ? "oui"
                : "NON, " + raisons) + " ; connexions laissees ouvertes apres chacun : "
                + enTrop);
    }


    /** Une session par HTTP : l'en-tête Cookie, l'en-tête Badge-Jeton, la session et le jeton nus. */
    record Qui(String cookie, String contre, String session, String jeton) {
    }

    static Qui session(int p, String adresse, String pourQuoi) throws Exception {
        return quiDe(envoyer(p, connexion(p, corpsDe(adresse, MDP))), pourQuoi);
    }

    /** La session que cette réponse à une connexion ouvre ; lève si elle n'en ouvre pas. */
    static Qui quiDe(Reponse r, String pourQuoi) {
        String s = pose(r, SESSION);
        pose(r, APPAREIL);
        String j = jetonDu(r);
        if (r.code() != 200 || s == null || j == null) {
            throw new IllegalStateException("la connexion ne se fait pas (" + pourQuoi + ") : " + r.dire());
        }
        return new Qui("Cookie: " + SESSION + "=" + s, "Badge-Jeton: " + j, s, j);
    }

    /** Un hôte du banc neuf, ses deux connexions, et le texte des règles de la base contrôlé. */
    private static Hote controlee() throws Exception {
        Hote h = duBanc();
        h.controlerLesRegles(regles);
        return h;
    }

    /** `DELETE` à ce chemin, par `qui`, même origine, sans corps, et ces en-têtes en plus. */
    static Reponse supprime(int p, String chemin, Qui qui, String... enPlus) throws Exception {
        List<String> e = new ArrayList<>(List.of(origine(p), qui.cookie(), qui.contre()));
        e.addAll(List.of(enPlus));
        return envoyer(p, b(tete(p, "DELETE", chemin, e.toArray(new String[0]))));
    }

    /** `PATCH` à ce chemin, ce corps JSON, ces en-têtes en plus (l'origine, le cookie, le jeton). */
    static Reponse modifie(int p, String chemin, String corps, String... enPlus) throws Exception {
        byte[] c = b(corps);
        List<String> e = new ArrayList<>(List.of("Content-Type: application/json", "Content-Length: " + c.length));
        e.addAll(List.of(enPlus));
        return envoyer(p, octets(tete(p, "PATCH", chemin, e.toArray(new String[0])), c));
    }

    /** La clé d'une note que `qui` crée par HTTP ; lève si elle n'est pas créée. */
    static String noteDe(int p, Qui qui, String titre) throws Exception {
        String cle = cleDu(envoyer(p, poste(p, "/notes", note(titre, "le corps : " + titre), origine(p), qui.cookie(),
                qui.contre())));
        if (cle == null) {
            throw new IllegalStateException("la note d'un essai n'est pas creee : " + titre);
        }
        return cle;
    }

    /** La clé d'une note de cet auteur, écrite par l'administration (quand la connexion de l'hôte est en faute). */
    private static String noteEnBase(Connection adm, String auteur, String titre) throws SQLException {
        SECRETS.add(titre);
        return valeur(adm, "INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\") VALUES"
                + " (pg_catalog.gen_random_uuid(), ?::uuid, ?, '', false) RETURNING \"id\"::text", auteur, titre);
    }

    private static boolean enBase(Connection adm, String table, String cle) throws SQLException {
        return "1".equals(valeur(adm, "SELECT count(*)::text FROM \"public\".\"" + table + "\" WHERE \"id\" = ?::uuid",
                cle));
    }

    /** Une ligne du journal sans son heure ; "aucune" sans ligne. */
    private static String sansHeure(String l) {
        return l.isEmpty() ? "aucune" : l.substring(l.indexOf(' ') + 1);
    }

    /**
     * les écarts d'un journal : chaque ligne d'issue d'une écriture jouée (toute cause, sauf 13, 24, 26 et 27 : rien
     * n'est joué) suit immédiatement une ligne « demandée » de la même route, de la même identité, et de la même clé
     * (une création : `-`).
     */
    private static List<String> sansDemande(ByteArrayOutputStream j) {
        java.util.regex.Pattern issue = java.util.regex.Pattern.compile("[^ ]+ (ecriture [A-Z]+ [^ ]+ identite [^ ]+ cle )"
                + "\\??([^ ]+) issue ([a-z]+).* cause ([0-9]+)");
        List<String> ecarts = new ArrayList<>();
        String avant = "";
        for (String l : j.toString(StandardCharsets.UTF_8).split("\r?\n")) {
            java.util.regex.Matcher m = issue.matcher(l);
            if (m.matches() && !List.of("13", "24", "26", "27").contains(m.group(4))) {
                boolean creation = m.group(1).startsWith("ecriture POST ");
                java.util.regex.Matcher d = java.util.regex.Pattern.compile("[^ ]+ " + java.util.regex.Pattern.quote(
                        m.group(1)) + "([^ ]+) demandee").matcher(avant);
                if (!d.matches() || creation && !d.group(1).equals("-")
                        || !creation && !m.group(2).equals("-") && !d.group(1).equals(m.group(2))) {
                    ecarts.add(sansHeure(l) + " apres " + sansHeure(avant));
                }
            }
            avant = l;
        }
        return ecarts;
    }

    /**
     * BD86, BD86b, BD86d : la commande `Hote regles` écrit l'empreinte du texte des règles que schema.sql donne sur ce
     * PostgreSQL, dans une base vide de ses tables, et n'y laisse rien ; elle refuse la base de l'application (les
     * tables y sont) sans rien y changer. L'hôte ne contrôle le texte des règles que par elle : la bonne empreinte ;
     * une autre, une mal formée, aucune base ouverte : refusées, et rien n'est tenu pour contrôlé.
     */
    private static void reglesDeLaBase(Connection adm) throws Exception {
        String e = empreinte(module);
        String[] args = Jetable.avec("regles", module.toString(), "--port", String.valueOf(port), "--base", VIDE, "--role",
            "postgres", "--empreinte-du-manifeste", e);
        // schema.sql juge aussi les rôles du serveur PostgreSQL : EssaisComptes, joué avant sur la même base, y laisse
        // exprès un rôle des deux côtés (dv_bdg_deux). Il est retiré, et le refus qu'il causait est joué par un à nous.
        executer(adm, "DROP ROLE IF EXISTS dv_bdg_deux", "CREATE ROLE " + HDEUX, "GRANT " + APP + " TO " + HDEUX,
                "GRANT " + BADGE + " TO " + HDEUX);
        Object[] deux;
        try {
            deux = regles(args);
        } finally {
            executer(adm, "DROP ROLE " + HDEUX);
        }
        ligne((Integer) deux[0] == 1 && ((String) deux[1]).startsWith("REFUSE : schema.sql ne s'installe pas dans cette base"
                + " (SQLSTATE P0001)"), "BD86d", "regles", "la commande regles quand un role est membre du role"
                + " applicatif et de celui du badge : code " + deux[0] + " (" + debutDuRefus((String) deux[1]) + ")");
        Object[] r1 = regles(args);
        Object[] r2 = regles(args);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("REGLES : ([0-9a-f]{64})\\s*").matcher((String) r1[1]);
        regles = m.matches() ? m.group(1) : null;
        String restes;
        try (Connection vide = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + VIDE
                + "?user=postgres&sslmode=disable&ApplicationName=EssaisBadgeHttp")) {
            restes = valeur(vide, "SELECT (SELECT pg_catalog.count(*) FROM pg_catalog.pg_class WHERE relnamespace ="
                    + " 'public'::regnamespace) || ' et ' || (SELECT pg_catalog.count(*) FROM pg_catalog.pg_policy)");
        }
        String politiques = "SELECT pg_catalog.string_agg(polname || pg_catalog.pg_get_expr(polqual, polrelid), '|' ORDER BY"
                + " polname, polrelid) FROM pg_catalog.pg_policy";
        String avant = valeur(adm, politiques);
        String[] surLApplication = args.clone();
        surLApplication[5] = BASE;
        Object[] r3 = regles(surLApplication);
        boolean intacte = avant.equals(valeur(adm, politiques));
        String manquantes = "";
        for (String option : new String[] {"--port", "--base", "--role", "--empreinte-du-manifeste"}) {
            List<String> l = new ArrayList<>(List.of(args));
            int k = l.indexOf(option);
            l.remove(k + 1);
            l.remove(k);
            manquantes += regles(l.toArray(new String[0]))[0] + " ";
        }
        ligne((Integer) r1[0] == 0 && regles != null && r1[1].equals(r2[1]) && "0 et 0".equals(restes) && (Integer) r3[0] == 1
                && ((String) r3[1]).startsWith("REFUSE : schema.sql ne s'installe pas dans cette base (SQLSTATE 42P07)")
                && intacte && manquantes.equals("2 2 2 2 "), "BD86", "regles", "la commande regles sur une base vide ("
                + VIDE + ") : code " + r1[0] + ", une empreinte : " + (regles != null ? "true" : "false, "
                + debutDuRefus((String) r1[1])) + ", la meme deux fois : "
                + r1[1].equals(r2[1]) + " ; tables et politiques qui y restent : " + restes + " ; sur la base de"
                + " l'application : code " + r3[0] + " (" + debutDuRefus((String) r3[1]) + "), ses politiques intactes : "
                + intacte + " ; une option manquante a la fois : codes " + manquantes);
        if (regles == null) {
            throw new IllegalStateException("aucune empreinte des regles : les suppressions ne se jouent pas");
        }

        Hote h = duBanc();
        List<String> refus = new ArrayList<>();
        for (String x : new String[] {(regles.startsWith("0") ? "1" : "0") + regles.substring(1), regles.toUpperCase(
                Locale.ROOT), "", null}) {
            refus.add(refusDesRegles(h, x));
        }
        boolean aucune = !h.reglesControlees();
        // Sans le contrôle, l'hôte ne supprime rien, même appelé directement (l'ordre : avant la session).
        Hote.Creation d = h.supprimerEnHttp("DELETE /notes/:id", invente('S'), invente('J'), b(
                java.util.UUID.randomUUID().toString()), true, l -> true);
        String bonne = refusDesRegles(h, regles);
        boolean faite = h.reglesControlees();
        Hote sansBase = Hote.charger(module, new Hote.Options(TEMPS, null, e));
        String sans = refusDesRegles(sansBase, regles);
        h.fermerLaBase();
        ligne(refus.get(0).contains("n'est pas celui que schema.sql donne") && refus.get(0).contains(regles)
                && refus.get(1).contains("64 chiffres") && refus.get(2).contains("64 chiffres")
                && refus.get(3).contains("64 chiffres") && aucune && d.issue().genre().equals("avant")
                && d.issue().detail().contains("n'a pas ete controle : aucune suppression") && bonne.equals("admise") && faite && sans.contains("aucune base"),
                "BD86b", "regles", "l'hote : une autre empreinte, la meme en majuscules, vide, absente : " + refus
                + " ; rien n'est tenu pour controle : " + aucune + ", et une suppression demandee directement : " + d
                + " ; la bonne : " + bonne + ", controlee : " + faite + " ; sans base ouverte : " + sans);
    }

    private static Object[] regles(String... args) {
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        int code;
        try (PrintStream o = new PrintStream(sortie, true, StandardCharsets.UTF_8)) {
            code = Hote.executer(args, o, o);
        }
        return new Object[] {code, sortie.toString(StandardCharsets.UTF_8)};
    }

    private static String refusDesRegles(Hote h, String empreinte) {
        try {
            h.controlerLesRegles(empreinte);
            return "admise";
        } catch (Hote.Refuse e) {
            return e.getMessage();
        }
    }

    /**
     * JE07b, JE21, JE22 : la suppression servie. JE21 : A supprime sa note : 200, la clé rendue, la ligne disparue ;
     * une seconde fois : 404 ; au journal, la clé est dans les lignes d'écriture, jamais dans celle de la requête, qui
     * porte `/notes/:id`. JE07b : une clé absente, la note privée d'un autre, sa note publique (A la lit, sans pouvoir
     * la supprimer), une note déjà supprimée : la même réponse, octet pour octet, et le même chemin (une instance, une
     * place du quota, les mêmes lignes) ; rien ne disparaît. JE22, `ON DELETE RESTRICT` : A supprime sa note partagée :
     * 403 (une autre ligne la désigne), et la note et le partage restent (aucune cascade) ; B, à qui elle est
     * partagée, la vise : 404 comme une clé absente, et non 403 ; A supprime le partage, puis la note : 200.
     */
    private static void suppressions(Connection adm) throws Exception {
        Hote h = controlee();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        Qui a = session(p, A, "JE21, A");
        Qui bb = session(p, B, "JE21, B");
        String idA = identite(adm, A);
        String idB = identite(adm, B);
        java.util.UUID uA = java.util.UUID.fromString(idA);
        String mienne = noteDe(p, a, "le titre de JE21, supprimee");
        String partagee = noteDe(p, a, "le titre de JE22, partagee");
        String deB = noteDe(p, bb, "le titre de JE07b, privee de B");
        SECRETS.add("le titre de JE07b, publique");
        String publique = cleDu(envoyer(p, poste(p, "/notes", b("{\"title\":\"le titre de JE07b, publique\",\"body\":\"b\","
                + "\"public\":true}"), origine(p), bb.cookie(), bb.contre())));

        long n0 = h.instanciations();
        int a0 = notesDe(adm, idA);
        Reponse r1 = supprime(p, "/notes/" + mienne, a);
        String l1 = derniere(j);
        long n1 = h.instanciations();
        boolean partie = !enBase(adm, "Note", mienne);
        int a1 = notesDe(adm, idA);
        Reponse r2 = supprime(p, "/notes/" + mienne, a);
        List<String> lignes = lignesAvec(j, mienne);
        String debut = "ecriture DELETE /notes/:id identite " + idA + " cle " + mienne;
        List<String> vues = new ArrayList<>();
        for (String l : lignes.subList(1, lignes.size())) {
            vues.add(sansHeure(l));
        }
        boolean creee = sansHeure(lignes.get(0)).equals("ecriture POST /notes identite " + idA + " cle " + mienne
                + " issue rend cause 0");
        String l2 = derniereEcriture(j);
        ligne(r1.code() == 200 && r1.texte().equals("\"" + mienne + "\"") && "no-store".equals(r1.entete("cache-control"))
                && partie && a1 == a0 - 1 && n1 == n0 + 1 && r2.code() == 404 && creee && vues.toString().equals("[" + debut
                + " demandee, " + debut + " issue rend cause 0, " + debut + " demandee]")
                && l2.contains(" ecriture DELETE /notes/:id identite " + idA + " cle - issue introuvable cause ")
                && l1.contains(" DELETE /notes/:id 200 rend ") && l1.endsWith(" : cause 0") && !l1.contains(idA),
                "JE21", "suppression", "A supprime sa note, DELETE /notes/<uuid> : " + r1.dire() + ", la cle rendue ; en base,"
                + " elle a disparu : " + partie + " (notes de A " + a0 + " puis " + a1 + ") ; instances : +" + (n1 - n0)
                + " ; une seconde fois : " + r2.dire() + " ; les lignes qui portent la cle, apres celle de sa creation : " + vues.toString().replace(idA,
                "<A>").replace(mienne, "<cle>") + " ; la derniere issue : " + sansHeure(l2).replace(idA, "<A>") + " ; la ligne"
                + " de la requete porte le motif, ni la cle ni l'identite : " + sansHeure(l1));

        String absente = java.util.UUID.randomUUID().toString();
        String[] cles = {absente, deB, publique, mienne};
        String[] noms = {"une cle absente", "la note privee de B", "la note publique de B", "sa note deja supprimee"};
        List<Reponse> r = new ArrayList<>();
        List<String> chemins = new ArrayList<>();
        for (String cle : cles) {
            long i0 = h.instanciations();
            int q0 = h.quota().de(uA);
            int t0 = j.toString(StandardCharsets.UTF_8).length();
            r.add(supprime(p, "/notes/" + cle, a));
            String trace = j.toString(StandardCharsets.UTF_8).substring(t0).replace(cle, "<cle>").replaceAll(
                    "(?m)^[^ ]+ ", "").replaceAll(" en [0-9]+ ms| [0-9]+ ms", "").replaceAll(":[0-9]{4,5} ", " ");
            chemins.add("instances +" + (h.instanciations() - i0) + ", quota +" + (h.quota().de(uA) - q0) + ", " + trace);
        }
        boolean memes = true;
        for (int k = 0; k < cles.length; k++) {
            memes &= r.get(k).code() == 404 && r.get(k).sansDate().equals(r.get(0).sansDate())
                    && chemins.get(k).equals(chemins.get(0));
        }
        ligne(memes && chemins.get(0).startsWith("instances +1, quota +1, ") && enBase(adm, "Note", deB)
                && enBase(adm, "Note", publique), "JE07b", "suppression", "A vise " + String.join(", ", noms) + " : "
                + r.get(0).dire() + ", " + r.get(1).dire() + ", " + r.get(2).dire() + ", " + r.get(3).dire() + " ; la meme"
                + " reponse octet pour octet et la meme trace : " + memes + (memes ? "" : " " + chemins) + " ; les deux notes"
                + " de B restent : " + (enBase(adm, "Note", deB) && enBase(adm, "Note", publique)));

        String partage = cleDu(envoyer(p, poste(p, "/shares", b("{\"note\":\"" + partagee + "\",\"with\":\"" + idB + "\"}"),
                origine(p), a.cookie(), a.contre())));
        Reponse s1 = supprime(p, "/notes/" + partagee, bb);
        Reponse s2 = supprime(p, "/notes/" + partagee, a);
        String ls2 = derniereEcriture(j);
        Reponse s3 = supprime(p, "/shares/" + partage, bb);
        boolean restent = enBase(adm, "Note", partagee) && enBase(adm, "Share", partage);
        Reponse s4 = supprime(p, "/shares/" + partage, a);
        Reponse s5 = supprime(p, "/notes/" + partagee, a);
        boolean parties = !enBase(adm, "Note", partagee) && !enBase(adm, "Share", partage);
        List<String> ecarts = sansDemande(j);
        v.close();
        h.fermerLaBase();
        ligne(partage != null && s1.code() == 404 && s1.sansDate().equals(r.get(0).sansDate()) && s2.code() == 403
                && Arrays.equals(s2.corps(), Serveur.generique(403)) && ls2.endsWith(" cle - issue interdit cause "
                + Hote.CAUSE_RESTRICT) && s3.code() == 404 && restent && s4.code() == 200 && s5.code() == 200 && parties,
                "JE22", "suppression", "ON DELETE RESTRICT : B vise la note que A lui a partagee " + s1.dire() + " (la reponse"
                + " d'une cle absente : " + s1.sansDate().equals(r.get(0).sansDate()) + ") ; A la supprime " + s2.dire()
                + ", cause " + Hote.CAUSE_RESTRICT + " au journal seulement ; B vise le partage de A " + s3.dire() + " ; la"
                + " note et le partage restent : " + restent + " ; A supprime le partage " + s4.dire() + ", puis la note "
                + s5.dire() + " ; parties : " + parties);
        ligne(ecarts.isEmpty() && demandees(j, " ecriture DELETE ").size() == 11, "JE21b", "journal", "chaque issue"
                + " d'une ecriture suit immediatement sa ligne demandee (meme route, meme identite, meme cle) : ecarts "
                + ecarts + " ; suppressions demandees : " + demandees(j, " ecriture DELETE ").size());
    }

    /**
     * JE23 (la forme) et JE24 (les gardes) d'une suppression, chacun sur une note de A qui doit rester. JE23 : un uuid
     * en majuscules, trop court, un segment de 36 octets qui n'en est pas un, le nom du motif à la lettre : 400, motif
     * 11 (le module les lit) ; un tiret écrit `%2D` ou un octet de trop : 400, cause 27, sans module (plus long que 36
     * octets) ; quelque chose après `?`, un corps, un corps de zéro octet annoncé : 400, cause 27 ; chacun compte dans
     * le quota ; un segment de plus, un segment vide, aucun segment, un autre préfixe : 404, aucune route, rien n'est
     * compté. Le journal ne porte jamais l'adresse demandée.
     */
    private static void formesEtGardes(Connection adm) throws Exception {
        Hote h = controlee();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        Qui a = session(p, A, "JE23, A");
        Qui bb = session(p, B, "JE23, B");
        java.util.UUID uA = java.util.UUID.fromString(identite(adm, A));
        String n = noteDe(p, a, "le titre de JE23, elle reste");
        String[][] formes = {
            {"en majuscules", "/notes/" + n.toUpperCase(Locale.ROOT), "", "motif 11, "},
            {"trop court", "/notes/" + n.substring(0, 35), "", "motif 11, "},
            {"un g pour un chiffre", "/notes/g" + n.substring(1), "", "motif 11, "},
            {"36 octets dont un %2D", "/notes/" + n.substring(0, 8) + "%2D" + n.substring(9, 34), "", "motif 11, "},
            {"le motif a la lettre", "/notes/:id", "", "motif 11, "},
            {"un tiret ecrit %2D", "/notes/" + n.replaceFirst("-", "%2D"), "", "cause 27"},
            {"un octet de trop", "/notes/" + n + "0", "", "cause 27"},
            {"une requete apres ?", "/notes/" + n + "?x=1", "", "cause 27"},
            {"un ? seul", "/notes/" + n + "?", "", "cause 27"},
            {"un corps", "/notes/" + n, "Content-Length: 2", "cause 27"},
            {"un corps de zero octet", "/notes/" + n, "Content-Length: 0", "cause 27"},
        };
        List<String> ecarts = new ArrayList<>();
        long i0 = h.instanciations();
        int q0 = h.quota().de(uA);
        for (String[] f : formes) {
            Reponse r = f[2].isEmpty() ? supprime(p, f[1], a) : envoyer(p, octets(tete(p, "DELETE", f[1], origine(p),
                    a.cookie(), a.contre(), f[2]), f[2].endsWith("2") ? b("{}") : new byte[0]));
            String l = derniere(j);
            String e = derniereEcriture(j);
            boolean bon = r.code() == 400 && Arrays.equals(r.corps(), Serveur.generique(400))
                    && l.contains(" DELETE /notes/:id 400 ") && l.contains(f[3]) && e.contains(" cle - issue ")
                    && e.contains(f[3].startsWith("motif") ? " issue refus motif 11 " : " issue forme cause 27");
            if (!bon) {
                ecarts.add(f[0] + " : " + r.dire() + ", " + sansHeure(l) + ", " + sansHeure(e));
            }
        }
        int comptees = h.quota().de(uA) - q0;
        long appels = h.instanciations() - i0;
        int demandees = demandees(j, " ecriture DELETE ").size();
        String[][] sansRoute = {{"/notes/" + n + "/", "404"}, {"/notes/" + n + "/x", "404"}, {"/notes/", "404"},
            {"/notes", "404"}, {"//notes/" + n, "404"}, {"/x/notes/" + n, "404"}, {"/Notes/" + n, "404"},
            {"/note/" + n, "404"}, {"/notes/x/" + n, "404"}, {"/", "404"}};
        for (String[] f : sansRoute) {
            Reponse r = supprime(p, f[0], a);
            String l = derniere(j);
            if (r.code() != 404 || l.contains(n) || !l.contains("aucune route servie a ce chemin")) {
                ecarts.add(f[0].replace(n, "<cle>") + " : " + r.dire() + ", " + sansHeure(l).replace(n, "<cle>"));
            }
        }
        // Une autre méthode à ce chemin : aucune route.
        Reponse g = envoyer(p, b(tete(p, "GET", "/notes/" + n, "Sec-Fetch-Site: same-origin", a.cookie(), a.contre())));
        Reponse w = envoyer(p, poste(p, "/notes/" + n, note("le titre de JE23, un autre", "le corps de JE23"), origine(p), a.cookie(),
                a.contre()));
        String tout = j.toString(StandardCharsets.UTF_8);
        int dites = tout.split(java.util.regex.Pattern.quote(n), -1).length - 1;
        // La clé n'est au journal qu'une fois : la ligne d'issue de sa création.
        boolean propre = dites == 1 && tout.indexOf(n) == tout.indexOf(n.substring(1)) - 1 && !tout.contains("%2D")
                && !tout.contains(n.toUpperCase(Locale.ROOT));
        boolean reste = enBase(adm, "Note", n);
        ligne(ecarts.isEmpty() && g.code() == 404 && w.code() == 404 && comptees == formes.length && appels == 5
                && demandees == 5 && h.quota().de(uA) - q0 == formes.length && propre && reste, "JE23", "suppression",
                "la forme d'une suppression de A, " + formes.length + " cles ou requetes mal formees (400) et "
                + sansRoute.length + " adresses sans route (404) ; ecarts : " + ecarts + " ; GET et POST /notes/<uuid> "
                + g.code() + ", " + w.code() + " ; comptees dans le quota : " + comptees + ", puis "
                + (h.quota().de(uA) - q0) + " ; appels du module : " + appels + " ; lignes demandees : " + demandees
                + " ; le journal ne porte aucune de ces adresses : " + propre + " ; la note reste : " + reste);

        ecarts.clear();
        // Une note à lui : JE24 ne dépend pas de ce que JE23 a fait de la sienne.
        String gardee = noteDe(p, a, "le titre de JE24");
        int demandeesAvant = demandees(j, " ecriture DELETE ").size();
        int q1 = h.quota().de(uA);
        long i1 = h.instanciations();
        String[] moi = {a.cookie(), a.contre()};
        String o = origine(p);
        String ici = "/notes/" + gardee;
        String[][] gardes = {
            {"sans session", "401", o, moi[1]},
            {"une session inventee", "401", o, "Cookie: " + SESSION + "=" + invente('S'), moi[1]},
            {"sans jeton", "403", o, moi[0]},
            {"un jeton invente", "403", o, moi[0], "Badge-Jeton: " + invente('J')},
            {"le jeton de B", "403", o, moi[0], bb.contre()},
            {"le jeton deux fois", "400", o, moi[0], moi[1], moi[1]},
            {"une autre origine", "403", "Origin: http://127.0.0.1:1", moi[0], moi[1]},
            {"aucune origine", "403", moi[0], moi[1]},
            {"Sec-Fetch-Site: same-site", "403", "Sec-Fetch-Site: same-site", moi[0], moi[1]},
        };
        for (String[] f : gardes) {
            Reponse r = envoyer(p, b(tete(p, "DELETE", ici, Arrays.copyOfRange(f, 2, f.length))));
            if (r.code() != Integer.parseInt(f[1])) {
                ecarts.add(f[0] + " : " + r.dire());
            }
        }
        byte[] cle = b(gardee);
        List<String> demandes = new ArrayList<>();
        Hote.Creation d1 = h.supprimerEnHttp("DELETE /notes/:id", a.session(), invente('J'), cle, true, demandes::add);
        Hote.Creation d2 = h.supprimerEnHttp("DELETE /notes/:id", a.session(), bb.jeton(), cle, true, demandes::add);
        Hote.Creation d3 = h.supprimerEnHttp("DELETE /notes/:id", invente('S'), a.jeton(), cle, true, demandes::add);
        Hote.Creation d4 = h.supprimerEnHttp("POST /notes", a.session(), a.jeton(), cle, true, demandes::add);
        Hote.Creation d5 = h.supprimerEnHttp("DELETE /notes/:id", a.session(), a.jeton(), cle, true, null);
        boolean directs = d1.issue().genre().equals("jeton") && d2.issue().genre().equals("jeton")
                && d3.issue().genre().equals("refusee") && d4.issue().genre().equals("avant")
                && d5.issue().genre().equals("avant") && demandes.isEmpty();
        boolean rien = h.quota().de(uA) == q1 && h.instanciations() == i1
                && demandees(j, " ecriture DELETE ").size() == demandeesAvant;
        reste = enBase(adm, "Note", gardee);
        v.close();
        h.fermerLaBase();
        ligne(ecarts.isEmpty() && directs && rien && reste, "JE24", "suppression", "les gardes d'une suppression, "
                + gardes.length + " requetes (401, 403 ou 400) ; ecarts : " + ecarts + " ; Hote.supprimerEnHttp appele"
                + " directement, un jeton invente " + d1 + ", celui de B " + d2 + ", une session inventee " + d3
                + ", une route qui cree " + d4 + ", sans journal " + d5 + " ; rien de compte, de demande ni d'appele : " + rien
                + " ; la note reste : " + reste);
    }

    /** Une ligne d'issue pour chacune, aucune « demandée » pour le 429. */
    private static void quotaDesSuppressions(Connection adm) throws Exception {
        Hote h = controlee();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        Qui a = session(p, A, "JE25");
        String idA = identite(adm, A);
        java.util.UUID uA = java.util.UUID.fromString(idA);
        String reste = noteDe(p, a, "le titre de JE25, elle reste");
        String faite = noteDe(p, a, "le titre de JE25, supprimee");
        int q0 = h.quota().de(uA);
        Reponse r1 = supprime(p, "/notes/" + faite, a);
        int q1 = h.quota().de(uA);
        Reponse r2 = supprime(p, "/notes/" + faite + "?", a);
        int q2 = h.quota().de(uA);
        int absentes = 0;
        while (h.quota().de(uA) < Hote.CREATIONS_PAR_HEURE && absentes < 100) {
            absentes += supprime(p, "/notes/" + java.util.UUID.randomUUID(), a).code() == 404 ? 1 : 100;
        }
        long i0 = h.instanciations();
        int d0 = demandees(j, " ecriture ").size();
        Reponse r3 = supprime(p, "/notes/" + reste, a);
        String l3 = derniere(j);
        Reponse r4 = envoyer(p, b(tete(p, "POST", "/notes", origine(p), a.cookie(), a.contre(),
                "Content-Type: application/json", "Content-Length: 500")));
        Hote.Creation d = h.supprimerEnHttp("DELETE /notes/:id", a.session(), a.jeton(), b(reste), true, l -> true);
        boolean rien = h.instanciations() == i0 && demandees(j, " ecriture ").size() == d0 && enBase(adm, "Note", reste);
        int q3 = h.quota().de(uA);
        v.close();
        h.fermerLaBase();
        ligne(q0 == 2 && r1.code() == 200 && q1 == 3 && r2.code() == 400 && q2 == 4
                && absentes == Hote.CREATIONS_PAR_HEURE - 4 && r3.code() == 429 && l3.contains(" DELETE /notes/:id 429 ")
                && l3.endsWith("cause " + Hote.CAUSE_QUOTA) && r4.code() == 429 && d.issue().genre().equals("limite") && rien
                && q3 == Hote.CREATIONS_PAR_HEURE, "JE25", "quota", "deux creations de A : " + q0 + " ; une suppression faite "
                + r1.dire() + " : " + q1 + " ; une mal formee " + r2.dire() + " : " + q2 + " ; " + absentes + " cles absentes"
                + " (404) ; puis la suppression de sa note " + r3.dire() + ", une creation " + r4.dire() + ", un appel direct "
                + d.issue().genre() + " ; ni appel, ni ligne demandee, la note reste : " + rien + " ; dans le quota : " + q3);
    }

    /**
     * Appelé directement : au moment où l'hôte la demande, le module n'est pas appelé et la ligne visée est là (une
     * suppression) ou n'existe pas (une création) ; l'inscription refusée : issue `journal`, cause 26, rien d'appelé,
     * rien d'écrit. Par HTTP, sur un journal qui échoue à cette ligne même : 503, la note reste ; une création, sur un
     * autre serveur du même hôte et un autre journal en panne : 503, aucune note.
     */
    private static void demandeAvantLaTransaction(Connection adm) throws Exception {
        Hote h = controlee();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        Qui a = session(v.port(), A, "JE26");
        String idA = identite(adm, A);
        String n1 = noteDe(v.port(), a, "le titre de JE26, un");
        String n2 = noteDe(v.port(), a, "le titre de JE26, deux");
        String route = "DELETE /notes/:id";
        long i0 = h.instanciations();
        List<String> vu = new ArrayList<>();
        Hote.Demande regarde = l -> {
            try {
                vu.add(l + " ; instances +" + (h.instanciations() - i0) + ", la note : " + enBase(adm, "Note", n1)
                        + ", notes de JE26 : " + valeur(adm, "SELECT count(*)::text FROM \"public\".\"Note\" WHERE \"title\""
                        + " LIKE 'le titre de JE26%'"));
                return true;
            } catch (SQLException e) {
                vu.add("exception " + e.getSQLState());
                return false;
            }
        };
        Hote.Creation d1 = h.creerEnHttp("POST /notes", a.session(), a.jeton(), note("le titre de JE26, trois", "le corps de JE26, 3"),
                regarde);
        Hote.Creation d2 = h.supprimerEnHttp(route, a.session(), a.jeton(), b(n1), true, regarde);
        String attendu = "[ecriture POST /notes identite " + idA + " cle - demandee ; instances +0, la note : true, notes de"
                + " JE26 : 2, ecriture DELETE /notes/:id identite " + idA + " cle " + n1 + " demandee ; instances +1, la note :"
                + " true, notes de JE26 : 3]";
        boolean avant = vu.toString().equals(attendu) && d1.issue().genre().equals("rend") && d2.issue().genre().equals("rend")
                && !enBase(adm, "Note", n1);
        long i1 = h.instanciations();
        int a1 = notesDe(adm, idA);
        Hote.Creation d3 = h.creerEnHttp("POST /notes", a.session(), a.jeton(), note("le titre de JE26, quatre", "le corps de JE26, 4"),
                l -> false);
        Hote.Creation d4 = h.supprimerEnHttp(route, a.session(), a.jeton(), b(n2), true, l -> false);
        boolean refusees = d3.issue().genre().equals("journal") && d3.cause() == Hote.CAUSE_JOURNAL && d3.cle() == null
                && d4.issue().genre().equals("journal") && d4.cause() == Hote.CAUSE_JOURNAL && d4.cle() == null
                && h.instanciations() == i1 && notesDe(adm, idA) == a1 && enBase(adm, "Note", n2);

        List<String> parHttp = new ArrayList<>();
        boolean http = true;
        for (boolean suppression : new boolean[] {true, false}) {
            ByteArrayOutputStream garde = new ByteArrayOutputStream();
            FluxEnPanne flux = new FluxEnPanne(garde, true);
            flux.armee = false;
            JOURNAUX.add(garde);
            ByteArrayOutputStream al = new ByteArrayOutputStream();
            Serveur s = Serveur.demarrer(h, 0, new PrintStream(flux, true, StandardCharsets.UTF_8), false,
                    new PrintStream(al, true, StandardCharsets.UTF_8));
            SERVEURS.add(s);
            flux.armee = true;
            Reponse r = suppression ? supprime(s.port(), "/notes/" + n2, a) : envoyer(s.port(), poste(s.port(), "/notes",
                    note("le titre de JE26, cinq", "le corps de JE26, 5"), origine(s.port()), a.cookie(), a.contre()));
            List<String> ecrites = new ArrayList<>();
            for (String l : garde.toString(StandardCharsets.UTF_8).split("\r?\n")) {
                if (l.contains(" ecriture ") || l.contains(" /notes")) {
                    ecrites.add(sansHeure(l));
                }
            }
            http &= r.code() == 503 && Arrays.equals(r.corps(), Serveur.generique(503)) && ecrites.size() == 3
                    && ecrites.get(0).endsWith(suppression ? " cle " + n2 + " demandee" : " cle - demandee")
                    && ecrites.get(1).endsWith(" cle - issue journal cause " + Hote.CAUSE_JOURNAL)
                    && ecrites.get(2).contains(" 503 journal ") && lignesAvec(al, " ALERTE : ").size() == 1;
            parHttp.add(r.dire() + " " + ecrites.toString().replace(idA, "<A>").replace(n2, "<cle>"));
            s.close();
        }
        boolean intactes = h.instanciations() == i1 && notesDe(adm, idA) == a1 && enBase(adm, "Note", n2);
        v.close();
        h.fermerLaBase();
        ligne(avant && refusees && http && intactes, "JE26", "journal", "ce que l'hote voit quand il demande la ligne : "
                + vu.toString().replace(idA, "<A>").replace(n1, "<cle>") + " (conforme : " + avant + ") ; l'inscription"
                + " refusee, une creation " + d3 + ", une suppression " + d4 + ", rien d'appele ni d'ecrit : " + refusees
                + " ; par HTTP, le journal en panne a cette ligne, une suppression puis une creation : " + parHttp
                + " ; rien d'appele ni d'ecrit : " + intactes);
    }

    /**
     * Le COMMIT parti sans réponse sûre : 500, `cle ?<uuid> issue inconnue cause 21` ; si la base avait validé, un
     * second essai du client répond 404 (il ne prouve donc pas que la suppression a échoué : la clé marquée `?` le dit
     * à qui lit le journal) ; sinon la note est encore là. Pas parti (le délai du réseau, la transaction fermée) :
     * cause 23 ; refusé : cause 22 ; aucune clé, la note reste.
     */
    private static void suppressionPerdue(Connection adm) throws Exception {
        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, empreinte(module)));
        HOTES.add(h);
        List<Connection> vraies = new ArrayList<>();
        h.brancher(perdante(vraies, 1));
        h.ouvrirLeBadge(conf(HCLE));
        h.controlerLesRegles(regles);
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        Qui a = session(p, A, "JE27");
        String idA = identite(adm, A);
        int[] manieres = {1, 2, 3, 5, 6, 4};
        String[] noms = {"la reponse au COMMIT perdue apres le commit", "la connexion morte au COMMIT, avant la base",
            "XX000 apres le commit", "le delai du reseau refuse avant le COMMIT", "la transaction fermee sous Base avant le"
            + " COMMIT (185)", "40001, un refus du serveur"};
        String[] attendues = {"?<cle> issue inconnue cause 21, false", "?<cle> issue inconnue cause 21, true",
            "?<cle> issue inconnue cause 21, false", "- issue base cause 23, true", "- issue base cause 23, true",
            "- issue base cause 22, true"};
        boolean conforme = true;
        StringBuilder vus = new StringBuilder();
        int second = -1;
        String premiere = null;
        for (int k = 0; k < manieres.length; k++) {
            String n = noteEnBase(adm, idA, "le titre de JE27, maniere " + manieres[k]);
            if (k > 0) {
                h.brancher(perdante(vraies, manieres[k]));
            }
            if (k == 1) {
                // Le second essai du client, sur une connexion neuve (rien à valider : aucun COMMIT).
                second = supprime(p, "/notes/" + premiere, a).code();
            }
            premiere = k == 0 ? n : premiere;
            Reponse r = supprime(p, "/notes/" + n, a);
            String e = sansHeure(derniereEcriture(j)).replace("ecriture DELETE /notes/:id identite " + idA + " cle ", "")
                    .replace(n, "<cle>") + ", " + enBase(adm, "Note", n);
            String l = derniere(j);
            boolean bon = r.code() == 500 && e.equals(attendues[k]) && l.contains(" DELETE /notes/:id 500 ")
                    && !l.contains(n) && !l.contains(idA) && l.endsWith(attendues[k].replaceAll(".*(cause [0-9]+).*", "$1"));
            conforme &= bon;
            vus.append(" ; ").append(noms[k]).append(" : ").append(r.code()).append(", cle ").append(e).append(bon ? ""
                    : " (faux : " + sansHeure(l) + ")");
        }
        List<String> ecarts = sansDemande(j);
        v.close();
        h.fermerLaBase();
        for (Connection c : vraies) {
            c.close();
        }
        ligne(conforme && second == 404 && ecarts.isEmpty(), "JE27", "journal", "la validation d'une suppression servie qui"
                + " echoue (la cle, l'issue, puis : la note est-elle encore en base)" + vus + " ; un second essai apres la"
                + " premiere (la note est partie) : " + second + " ; chaque issue suit sa ligne demandee : ecarts " + ecarts);
    }

    /**
     * `fermer <adresse>` ferme les deux sessions de A (401 ensuite, une suppression comprise), pas celle de B ; A se
     * reconnecte ; l'adresse peut être écrite en majuscules ; une adresse mal formée, sans compte, une autre ligne,
     * une ligne trop longue : rien n'est fermé, et la suivante est lue. Ni l'adresse, ni l'identité, ni la ligne ne
     * sont au journal. Le limiteur des connexions ne la refuse pas. `fermer tout` ferme tout, la base fermée comprise
     * (hôte du banc, sessions en mémoire ; sessions en base : ET15 et ET17). JE28b : par la ligne de commande
     * (l'entrée standard) ; et un compte supprimé en base garde sa session malgré `fermer <adresse>` : `fermer tout`
     * seul la ferme (LIMITE, jouée).
     */
    private static void revocation(Connection adm) throws Exception {
        Hote h = controlee();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        java.io.PipedOutputStream clavier = new java.io.PipedOutputStream();
        v.commander(new java.io.PipedInputStream(clavier, 1 << 13));
        Qui a1 = session(p, A, "JE28, A");
        Qui a2 = session(p, A, "JE28, A encore");
        Qui bb = session(p, B, "JE28, B");
        String n = noteDe(p, a1, "le titre de JE28, elle reste");
        List<String> dits = new ArrayList<>();
        dits.add(taper(clavier, j, "fermer " + A + "\n"));
        int[] codes = {etat(p, a1), etat(p, a2), etat(p, bb), supprime(p, "/notes/" + n, a1).code()};
        boolean reste = enBase(adm, "Note", n);
        Qui a3 = session(p, A, "JE28, A reconnecte");
        dits.add(taper(clavier, j, "fermer " + A.toUpperCase(Locale.ROOT) + "\r\n"));
        int apres = etat(p, a3);
        dits.add(taper(clavier, j, "\n\r\nfermer pas une adresse\n"));
        dits.add(taper(clavier, j, "fermer " + U + "\n"));
        dits.add(taper(clavier, j, "Fermer " + B + "\n"));
        dits.add(taper(clavier, j, "fermer " + "x".repeat(4000) + "\n"));
        int bEncore = etat(p, bb);
        // Le limiteur plein pour B (cinq mauvais mots de passe) : sa connexion est refusée, la commande non.
        int refusees = 0;
        for (int k = 0; k < 6; k++) {
            refusees += envoyer(p, connexion(p, corpsDe(B, FAUX))).code() == 429 ? 1 : 0;
        }
        dits.add(taper(clavier, j, "fermer " + B + "\n"));
        int bFerme = etat(p, bb);
        Qui d = session(p, D, "JE28, D");
        h.fermerLaBase();
        dits.add(taper(clavier, j, "fermer " + D + "\n"));
        int dEncore = etat(p, d);
        dits.add(taper(clavier, j, "fermer tout\n"));
        int dFerme = etat(p, d);
        clavier.close();
        Thread.sleep(100);
        int sert = etat(p, d);
        v.close();
        String debut = "commande : fermer un compte : ";
        List<String> attendus = List.of(debut + "2 session(s) fermee(s)", debut + "1 session(s) fermee(s)",
                debut + "adresse mal formee, rien n'est ferme", debut + "aucun compte de cette adresse, rien n'est ferme",
                "commande : inconnue : rien n'est fait (fermer <adresse>, ou fermer tout)",
                "commande : ligne trop longue : rien n'est fait", debut + "1 session(s) fermee(s)",
                debut + "rien n'est ferme (base) ; sans la base, aucune requete n'est admise non plus",
                "commande : fermer tout : 1 session(s) fermee(s)");
        String commandes = String.join("|", lignesAvec(j, " commande : "));
        boolean muet = !commandes.contains("@") && !commandes.contains("xxxx") && !commandes.contains(identite(adm, A));
        ligne(dits.equals(attendus) && lignesAvec(j, " commande : ").size() == attendus.size() && Arrays.equals(codes,
                new int[] {401, 401, 200, 401}) && reste && apres == 401 && bEncore == 200 && refusees >= 1 && bFerme == 401
                && dEncore == 200 && dFerme == 401 && sert == 401 && muet, "JE28", "revocation", "les commandes : " + dits
                + " ; apres la premiere, GET /badge des deux sessions de A et de celle de B, une suppression de A : "
                + Arrays.toString(codes) + ", la note reste : " + reste + " ; A reconnecte puis ferme : " + apres + " ; B avant"
                + " et apres la sienne, son limiteur plein (" + refusees + " refus) : " + bEncore + ", " + bFerme + " ; D, la"
                + " base fermee : " + dEncore + ", puis " + dFerme + " ; l'entree finie, le serveur sert encore : " + sert
                + " ; ni adresse, ni identite, ni ligne au journal : " + muet);

        // JE28b : l'entrée standard de la ligne de commande ; un compte supprimé en base.
        String parti = "http-ferme@essai.fr";
        SECRETS.add(parti);
        Hote cree = publique();
        boolean compte = cree.creerUnCompte(b(parti), b(MDP)).genre().equals("cree");
        cree.fermerLaBase();
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        PrintStream o = new PrintStream(sortie, true, StandardCharsets.UTF_8);
        JOURNAUX.add(sortie);
        java.io.PipedOutputStream clavier2 = new java.io.PipedOutputStream();
        java.io.PipedInputStream entree = new java.io.PipedInputStream(clavier2, 1 << 13);
        String[] args = enPlus(module, "--role-du-badge", HCLE);
        Thread t = new Thread(() -> Serveur.executer(args, entree, o, o), "essai-ligne-de-commande-fermer");
        t.setDaemon(true);
        t.start();
        int q = portDe(ligneSert(sortie));
        executer(adm, "DELETE FROM public.\"etat$session\"");
        Qui c = session(q, parti, "JE28b");
        int supprimes;
        try (PreparedStatement ps = adm.prepareStatement("DELETE FROM \"public\".\"User\" WHERE \"email\" = ?")) {
            ps.setString(1, parti);
            supprimes = ps.executeUpdate();
        }
        String d1 = taper(clavier2, sortie, "fermer " + parti + "\n");
        int e1 = etat(q, c);
        String d2 = taper(clavier2, sortie, "fermer tout\n");
        int e2 = etat(q, c);
        ligne(compte && supprimes == 1 && d1.equals(attendus.get(3)) && e1 == 200 && d2.equals(attendus.get(8)) && e2 == 401,
                "JE28b", "revocation", "par l'entree standard de la ligne de commande, LIMITE : un compte supprime en base"
                + " pendant sa session ; fermer <son adresse> : " + d1 + ", GET /badge " + e1 + " ; fermer tout : " + d2
                + ", GET /badge " + e2);
    }

    /** tape cette ligne et rend ce que le journal en dit, sans l'heure (10 s au plus ; "" sans ligne neuve). */
    private static String taper(OutputStream clavier, ByteArrayOutputStream j, String ligne) throws Exception {
        int avant = lignesAvec(j, " commande : ").size();
        clavier.write(b(ligne));
        clavier.flush();
        long debut = System.nanoTime();
        while (ms(debut) < 10_000) {
            String tout = j.toString(StandardCharsets.UTF_8);
            List<String> l = lignesAvec(j, " commande : ");
            if (l.size() > avant && tout.endsWith("\n")) {
                return sansHeure(l.get(l.size() - 1));
            }
            Thread.sleep(10);
        }
        return "";
    }

    /** Le code de `GET /badge` pour cette session. */
    private static int etat(int p, Qui qui) throws Exception {
        return jeton(p, origine(p), qui.cookie()).code();
    }

    /**
     * BD83e, BD86c : la ligne de commande avec `--empreinte-des-regles` : elle le dit à la fin de sa ligne `SERT :`,
     * et sert une suppression (200) ; une empreinte fausse : code 1, `REFUSE`, aucune connexion laissée ; mal formée :
     * code
     * 2. BD86c, une politique de suppression assouplie avant le démarrage (`USING (true)`, par le superutilisateur ; les
     *    mêmes nom, commande, rôle et clauses) : sans l'option, le serveur démarre et ne sert pas la suppression (501) ; avec,
     *    il refuse de démarrer ; la politique remise, il démarre. Le même refus pour la politique d'une création (`WITH CHECK
     *    (true)`) et pour celle d'une lecture.
     */
    private static void lesReglesALaLigneDeCommande(Connection adm) throws Exception {
        ByteArrayOutputStream jc = new ByteArrayOutputStream();
        String[] bonne = {"--role-du-badge", HCLE, "--empreinte-des-regles", regles};
        String s = sertAvec(jc, bonne);
        int p = portDe(s);
        Qui d = session(p, D, "BD83e");
        String n = noteDe(p, d, "le titre de BD83e");
        Reponse r = supprime(p, "/notes/" + n, d);
        boolean partie = !enBase(adm, "Note", n);
        String fin = " ; regles de la base controlees";
        String tenues = "SELECT pg_catalog.count(*)::text FROM pg_catalog.pg_stat_activity WHERE usename IN ('" + HWEB
                + "', '" + HCLE + "')";
        String avant = valeur(adm, tenues);
        String autre = (regles.startsWith("0") ? "1" : "0") + regles.substring(1);
        Object[] r1 = serveur(enPlus(module, "--role-du-badge", HCLE, "--empreinte-des-regles", autre));
        Object[] r2 = serveur(enPlus(module, "--role-du-badge", HCLE, "--empreinte-des-regles", "abc"));
        long enTrop = jusquAZero(adm, "SELECT (pg_catalog.count(*) - " + avant + ")::text FROM pg_catalog.pg_stat_activity"
                + " WHERE usename IN ('" + HWEB + "', '" + HCLE + "')");
        ligne(s != null && s.endsWith(fin) && !s.contains("sans ce controle") && !s.contains("pas servies") && r.code() == 200 && partie
                && (Integer) r1[0] == 1 && ((String) r1[1]).startsWith("REFUSE : le texte des regles d'acces de la base")
                && (Integer) r2[0] == 2 && ((String) r2[1]).contains("64 chiffres") && enTrop == 0, "BD83e", "commande",
                "--empreinte-des-regles : la ligne SERT finit par" + fin + " : " + (s != null && s.endsWith(fin))
                + " ; une suppression par ce serveur " + r.dire() + ", la note partie : " + partie + " ; une autre empreinte :"
                + " code " + r1[0] + " (" + debutDuRefus((String) r1[1]) + ") ; mal formee : code " + r2[0]
                + " ; connexions laissees : " + enTrop);

        arreterLesCommandes();
        String[][] politiques = {{"delete$1", "USING", "polqual"}, {"insert$1", "WITH CHECK", "polwithcheck"},
            {"read$1", "USING", "polqual"}};
        List<String> ecarts = new ArrayList<>();
        StringBuilder vus = new StringBuilder();
        for (String[] x : politiques) {
            String texte = valeur(adm, "SELECT pg_catalog.pg_get_expr(" + x[2] + ", polrelid) FROM pg_catalog.pg_policy WHERE"
                    + " polname = ? AND polrelid = '\"public\".\"Note\"'::regclass", x[0]);
            String altere = "ALTER POLICY \"" + x[0] + "\" ON \"public\".\"Note\" " + x[1] + " (";
            int sans;
            Object[] avec;
            try {
                executer(adm, altere + "true)");
                avec = serveur(enPlus(module, bonne));
                int q = portDe(sertAvec(new ByteArrayOutputStream(), "--role-du-badge", HCLE));
                sans = q < 0 ? -1 : supprime(q, "/notes/" + java.util.UUID.randomUUID(), session(q, D, "BD86c")).code();
            } finally {
                executer(adm, altere + texte + ")");
            }
            vus.append(" ; ").append(x[0]).append(" : code ").append(avec[0]).append(", sans l'option une suppression ")
                    .append(sans);
            if ((Integer) avec[0] != 1 || !((String) avec[1]).startsWith("REFUSE : le texte des regles d'acces de la base")
                    || sans != 501) {
                ecarts.add(x[0] + " : " + debutDuRefus((String) avec[1]));
            }
            arreterLesCommandes();
        }
        Hote remise = duBanc();
        String fini = refusDesRegles(remise, regles);
        remise.fermerLaBase();
        ligne(ecarts.isEmpty() && fini.equals("admise"), "BD86c", "regles", "une politique de Note assouplie (true) avant"
                + " le demarrage, l'empreinte donnee : le serveur refuse de demarrer" + vus + " ; ecarts : " + ecarts
                + " ; les politiques remises : " + fini);
    }

    /**
     * une connexion de ce rôle, ouverte comme l'hôte ouvre la sienne, gardée dans `vraies`, enveloppée :
     * l'administration joue `avant` juste avant que l'hôte prépare cette requête, et `apres` dès qu'il l'a fermée (son
     * résultat lu). Un changement de règle tombe ainsi toujours au même instant, sans course. `fois` compte les
     * fermetures. Une chaîne vide : rien.
     */
    private static Connection allerRetour(Connection adm, List<Connection> vraies, String role, String requete,
            String avant, String apres, int[] fois) throws SQLException {
        Connection vraie = Base.ouvrir(conf(role), TEMPS, 1L << 20);
        vraies.add(vraie);
        ClassLoader ici = EssaisBadgeHttp.class.getClassLoader();
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(ici, new Class<?>[] {Connection.class},
                (proxy, m, a) -> {
                    boolean visee = m.getName().equals("prepareStatement") && a.length == 1 && requete.equals(a[0]);
                    if (visee && !avant.isEmpty()) {
                        executer(adm, avant);
                    }
                    Object rendu = invoquer(vraie, m, a);
                    if (!visee) {
                        return rendu;
                    }
                    return java.lang.reflect.Proxy.newProxyInstance(ici, new Class<?>[] {PreparedStatement.class},
                            (p2, m2, a2) -> {
                                Object r = invoquer(rendu, m2, a2);
                                if (m2.getName().equals("close")) {
                                    fois[0]++;
                                    if (!apres.isEmpty()) {
                                        executer(adm, apres);
                                    }
                                }
                                return r;
                            });
                });
    }

    private static Object invoquer(Object cible, java.lang.reflect.Method m, Object[] a) throws Throwable {
        try {
            return m.invoke(cible, a);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Object champ(Hote h, String nom) throws ReflectiveOperationException {
        java.lang.reflect.Field f = Hote.class.getDeclaredField(nom);
        f.setAccessible(true);
        return f.get(h);
    }

    /**
     * BD86e, l'aller-retour : une règle de User relâchée avant le branchement reprend son texte d'origine le temps de
     * la requête du texte, puis est relâchée de nouveau : les arbres d'avant et d'après sont les mêmes, le texte lu
     * est bon, et l'hôte doit refuser quand même. BD86f, les trois règles du badge : leur texte est lu bon, puis la
     * règle est relâchée avant que l'hôte garde les arbres : la connexion du badge doit refuser. Sur User : aucune
     * règle d'une autre table ne la cite, le changement n'attend donc aucun verrou de la transaction de l'hôte. Les
     * témoins : la même enveloppe, sans aucun changement, est admise.
     */
    private static void reglesQuiVontEtViennent(Connection adm) throws Exception {
        List<Connection> vraies = new ArrayList<>();
        List<String> ecarts = new ArrayList<>();
        StringBuilder vus = new StringBuilder();
        executer(adm, "SET lock_timeout = '3s'");
        try {
            for (String[] x : new String[][] {{"", "", ""}, {"delete$1", "USING", "polqual"}, {"read$1", "USING", "polqual"},
                {"insert$1", "WITH CHECK", "polwithcheck"}}) {
                String[] sql = relacheeEtRemise(adm, x);
                int[] fois = {0};
                Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, empreinte(module)));
                String dit;
                try {
                    executer(adm, sql[0]);
                    h.brancher(allerRetour(adm, vraies, HWEB, Base.SQL_DU_TEXTE_DES_REGLES, sql[1], sql[0], fois));
                    dit = refusDesRegles(h, regles);
                } finally {
                    executer(adm, sql[1]);
                }
                boolean bon = x[0].isEmpty() ? dit.equals("admise") && h.reglesControlees()
                        : dit.contains("n'est pas celle du demarrage : User|" + x[0]) && !h.reglesControlees();
                vus.append(" ; ").append(x[0].isEmpty() ? "temoin" : x[0]).append(" : ").append(dit);
                if (!bon || fois[0] != 1) {
                    ecarts.add((x[0].isEmpty() ? "temoin" : x[0]) + " (" + fois[0] + " lecture)");
                }
            }
            ligne(ecarts.isEmpty(), "BD86e", "regles", "une regle de User relachee, remise le temps que l'hote en lise"
                    + " le texte, puis relachee : refusee" + vus + " ; ecarts : " + ecarts);

            ecarts.clear();
            vus.setLength(0);
            for (String[] x : new String[][] {{"", "", ""}, {"badge$1", "USING", "polqual"}, {"badge$2", "WITH CHECK",
                "polwithcheck"}, {"badge$3", "USING", "polqual"}, {"badge$3", "WITH CHECK", "polwithcheck"}}) {
                String[] sql = relacheeEtRemise(adm, x);
                int[] fois = {0};
                Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, empreinte(module)));
                String dit = "admise";
                try {
                    Base.brancherLeBadge(allerRetour(adm, vraies, HCLE, Base.SQL_DE_LA_POLITIQUE_DU_BADGE, sql[1], sql[0],
                            fois), (Hote.Badge) champ(h, "badge"), (String) champ(h, "role"), (Hote.Requete) champ(h,
                            "recherche"), TEMPS, (Base.Attendu) champ(h, "attendu"));
                } catch (Hote.Refuse e) {
                    dit = e.getMessage();
                } finally {
                    executer(adm, sql[1]);
                }
                String nom = x[0].isEmpty() ? "temoin" : x[0] + " " + x[1];
                vus.append(" ; ").append(nom).append(" : ").append(dit);
                if (!(x[0].isEmpty() ? dit.equals("admise") : dit.contains("la politique du badge " + x[0]
                        + " sur la table User a change")) || fois[0] != 3) {
                    ecarts.add(nom + " (" + fois[0] + " lectures)");
                }
            }
            ligne(ecarts.isEmpty(), "BD86f", "regles", "une regle du badge relachee juste apres la lecture de"
                    + " son texte : la connexion du badge refuse de demarrer" + vus + " ; ecarts : " + ecarts);
        } finally {
            executer(adm, "RESET lock_timeout");
            for (Connection c : vraies) {
                c.close();
            }
        }
    }

    /** Les deux ordres pour cette règle de User (nom, clause, colonne de pg_policy) : relâchée, puis comme avant. */
    private static String[] relacheeEtRemise(Connection adm, String[] x) throws SQLException {
        if (x[0].isEmpty()) {
            return new String[] {"SELECT 1", "SELECT 1"};
        }
        String ordre = "ALTER POLICY \"" + x[0] + "\" ON \"public\".\"User\" " + x[1] + " (";
        return new String[] {ordre + "true)", ordre + valeur(adm, "SELECT pg_catalog.pg_get_expr(" + x[2] + ", polrelid) FROM"
                + " pg_catalog.pg_policy WHERE polname = ? AND polrelid = '\"public\".\"User\"'::regclass", x[0]) + ")"};
    }

    /** La ligne de commande qui sert le module sur la base des essais, avec ces options ; sa ligne `SERT :`. */
    private static String sertAvec(ByteArrayOutputStream sortie, String... options) throws Exception {
        return sertDe(module, sortie, options);
    }

    /** La même, pour ce module. */
    static String sertDe(Path m, ByteArrayOutputStream sortie, String... options) throws Exception {
        PrintStream o = new PrintStream(sortie, true, StandardCharsets.UTF_8);
        JOURNAUX.add(sortie);
        String[] a = enPlus(m, options);
        Thread t = new Thread(() -> Serveur.executer(a, o, o), "essai-ligne-de-commande-regles");
        t.setDaemon(true);
        t.start();
        return ligneSert(sortie);
    }

    /**
     * JE29 et JE29b, chacun dans une JVM fille (comme JE18 et JE18b), pour une suppression : l'Error juste APRÈS le COMMIT :
     * 200, `cle <uuid> issue rend cause 25`, la note partie ; l'Error PENDANT le COMMIT, la base ayant validé : 503, `cle
     * ?<uuid> issue malade cause 21`, la note partie. Dans les deux cas, l'hôte malade ensuite (503) ; et `fermer tout`
     * ferme encore les sessions.
     */
    private static String[] suppressionPuisMalade(Connection adm, boolean pendant) throws Exception {
        regles = Files.readString(travail.resolve(FICHIER_DES_REGLES)).trim();
        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(TEMPS, null, empreinte(module)));
        HOTES.add(h);
        List<Connection> vraies = new ArrayList<>();
        AtomicBoolean posee = new AtomicBoolean();
        if (pendant) {
            h.brancher(erreurAuCommit(vraies, true, posee));
        } else {
            h.ouvrirLaBase(conf(HWEB));
        }
        h.ouvrirLeBadge(conf(HCLE));
        h.controlerLesRegles(regles);
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        Serveur v = demarrer(h, j, false);
        int p = v.port();
        Qui a = session(p, A, "JE29");
        String idA = identite(adm, A);
        String n = noteEnBase(adm, idA, "le titre de JE29");
        String reste = noteEnBase(adm, idA, "le titre de JE29, la suivante");
        if (!pendant) {
            h.apresLaValidation(() -> {
                posee.set(true);
                throw new OutOfMemoryError("simulee par le banc, juste apres le COMMIT (JE29)");
            });
        }
        Reponse r = supprime(p, "/notes/" + n, a);
        String l = sansHeure(derniereEcriture(j)).replace(n, "<cle>").replace(idA, "<A>");
        String q = derniere(j);
        boolean partie = !enBase(adm, "Note", n);
        String malade = String.valueOf(Hote.raisonDuMalade());
        Reponse r2 = supprime(p, "/notes/" + reste, a);
        boolean la = enBase(adm, "Note", reste);
        Hote.Fermeture un = h.fermerLesSessionsDeLAdresse(b(A));
        Hote.Fermeture tout = h.fermerToutesLesSessions();
        v.close();
        h.fermerLaBase();
        for (Connection c : vraies) {
            c.close();
        }
        String attendue = "ecriture DELETE /notes/:id identite <A> cle " + (pendant ? "?<cle> issue malade cause "
                + Hote.CAUSE_VALIDATION_INCONNUE : "<cle> issue rend cause " + Hote.CAUSE_VALIDEE_PUIS_MALADE);
        boolean ok = posee.get() && r.code() == (pendant ? 503 : 200) && l.equals(attendue) && partie && !q.contains(n)
                && malade.contains("(OutOfMemoryError)") && r2.code() == 503 && la && un.genre().equals("malade")
                && tout.genre().equals("fermees") && tout.nombre() == 1 && sansDemande(j).isEmpty();
        return new String[] {ok ? "ok" : "echec", "une suppression, une Error " + (pendant ? "pendant le COMMIT, que la base a"
            + " valide" : "juste apres le COMMIT") + " : " + r.dire() + " ; " + l + " ; la note partie : " + partie + " ; "
            + malade + " ; la suppression suivante " + r2.dire() + ", la note reste : " + la + " ; l'hote malade, fermer un"
            + " compte : " + un.genre() + ", fermer tout : " + tout.nombre() + " session(s)"};
    }

    /**
     * La ligne `SERT :` d'une ligne de commande, entière, attendue 120 s au plus (une machine chargée) ; sans elle, ou si
     * le serveur refuse, une erreur qui dit ce qu'il a écrit.
     */
    private static String ligneSert(ByteArrayOutputStream sortie) throws InterruptedException {
        long debut = System.nanoTime();
        while (ms(debut) < 120_000) {
            String s = sortie.toString(StandardCharsets.UTF_8);
            int i = s.indexOf("SERT : http://127.0.0.1:");
            int f = i < 0 ? -1 : s.indexOf('\n', i);
            if (f > 0) {
                try {
                    compteursAZero();
                } catch (SQLException e) {
                    throw new IllegalStateException("les compteurs ne se vident pas : " + e.getSQLState());
                }
                return s.substring(i, f).trim();
            }
            if (s.startsWith("REFUSE : ") && s.indexOf('\n') > 0) {
                throw new IllegalStateException("le serveur d'essai refuse de demarrer : " + debutDuRefus(s));
            }
            Thread.sleep(50);
        }
        throw new IllegalStateException("aucune ligne SERT en 120 s : " + debutDuRefus(sortie.toString(
                StandardCharsets.UTF_8)));
    }

    /**
     * arrête les serveurs lancés par la ligne de commande dans ce processus (leur fil est interrompu) : chacun tient
     * neuf connexions à la base, qui n'a pas la place de tous les garder jusqu'à la fin de la suite.
     */
    static void arreterLesCommandes() throws InterruptedException {
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.getName().startsWith("essai-ligne-de-commande") || t.getName().equals("essai-journal-en-panne-au-demarrage")) {
                t.interrupt();
                t.join(20_000);
            }
        }
    }

    /** Le port d'une ligne `SERT :` (entre `SERT : http://127.0.0.1:` et la barre qui suit), ou -1. */
    private static int portDe(String sert) {
        int f = sert == null ? -1 : sert.indexOf('/', 24);
        return f < 0 ? -1 : Integer.parseInt(sert.substring(24, f));
    }

    /** BD83 : la première ligne d'une sortie de la ligne de commande, 160 caractères au plus. */
    private static String debutDuRefus(String sortie) {
        String l = sortie.split("\r?\n", 2)[0];
        return l.length() > 160 ? l.substring(0, 160) + "..." : l;
    }

    /** Le début d'une ligne `SERT :`, jusqu'à la liste des routes. */
    private static String debutDe(String sert) {
        int f = sert == null ? -1 : sert.indexOf(" ; routes : ");
        return sert == null ? "aucune ligne SERT" : f < 0 ? sert : sert.substring(0, f);
    }

    /**
     * La ligne de commande du serveur, qui doit rendre la main sans servir : son code et sa sortie. Si elle sert encore au
     * bout de 30 s, elle est laissée à son fil et le code est -1 : la suite finit, l'essai qui l'attend refusée tombe.
     */
    static Object[] serveur(String... args) throws InterruptedException {
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        PrintStream o = new PrintStream(sortie, true, StandardCharsets.UTF_8);
        int[] code = {-1};
        Thread t = new Thread(() -> {
            int c = Serveur.executer(args, o, o);
            synchronized (code) {
                code[0] = c;
            }
        }, "essai-ligne-de-commande-refusee");
        t.setDaemon(true);
        t.start();
        t.join(30_000);
        synchronized (code) {
            return new Object[] {code[0], sortie.toString(StandardCharsets.UTF_8)};
        }
    }

    /** HC13 : aucun journal ne porte un octet d'un corps, une adresse, un mot de passe ni un jeton. */
    private static void journalSansSecret() {
        StringBuilder tout = new StringBuilder();
        for (ByteArrayOutputStream j : JOURNAUX) {
            tout.append(j.toString(StandardCharsets.UTF_8)).append('\n');
        }
        String t = tout.toString();
        List<String> vus = new ArrayList<>();
        for (String s : SECRETS) {
            if (t.contains(s)) {
                vus.add(s.length() > 12 ? s.substring(0, 6) + "..." : s);
            }
        }
        int connexions = 0;
        int numerotees = 0;
        for (String l : t.split("\n")) {
            if (l.contains(" POST /badge/login ")) {
                connexions++;
                numerotees += l.contains("cause ") || l.contains("motif ") ? 1 : 0;
            }
        }
        ligne(vus.isEmpty() && SECRETS.size() > 30 && connexions > 30 && numerotees >= 25, "HC13", "corps",
                SECRETS.size() + " secrets cherches (adresses, mots de passe, jetons de session, d'appareil et contre les"
                + " requetes forgees) dans " + JOURNAUX.size() + " journaux : trouves " + vus + " ; " + connexions + " lignes"
                + " de la route de connexion, dont " + numerotees + " avec un numero (la cause d'une issue du badge, le"
                + " motif du lecteur) ; les autres portent la raison fixe d'un refus de la tete");
    }
}
