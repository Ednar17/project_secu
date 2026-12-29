import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * la base lente, muette, coupée ou absente, et la foule, devant le vrai serveur des notes
 * (exemples\base\notes-badge.lg). Aucune base : un pilote d'essai (FausseBase) répond aux textes SQL fixes de Base
 * comme le ferait une base saine, et tombe en panne sur commande. L'hôte passe par son vrai chemin : ouvrirLaBase,
 * reserverLaBase (8 connexions), ouvrirLeBadge, la réouverture. Ce que ce double ne prouve pas : les SQLSTATE et
 * les délais du vrai pgjdbc, ceux d'un vrai PostgreSQL ; EssaisBadgeHttp et EssaisFils les jouent, sur la base
 * jetable.
 *
 * Usage : java -cp ... EssaisPanne <module des notes, compile avec --http> <module d'Unisson, compile avec --http>
 */
final class EssaisPanne {
    private static final UUID A = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");
    private static final String ADRESSE = "a@exemple.test";
    private static final String MDP = "un-mot-de-passe-d-essai";
    private static final int TEMPS = 1000;
    private static int reussis;
    private static int echoues;

    private EssaisPanne() {
    }

    private static void ligne(boolean ok, String id, String texte) {
        if (ok) {
            reussis++;
        } else {
            echoues++;
        }
        System.out.println(String.format("%-7s %-5s [panne] %s", ok ? "REUSSI" : "ECHOUE", id, Hote.texte(texte)));
    }

    // ------------------------------------------------------------------ la fausse base

    /** Ce que fait la fausse base d'une instruction. */
    private enum Panne {
        /** La réponse n'arrive pas : le délai du réseau de la connexion la rompt (08006), comme pgjdbc. */
        MUETTE,
        /** La réponse arrive octet par octet : aucun délai du réseau ne la voit ; seule une coupure de la connexion l'arrête. */
        GOUTTE,
        /** La connexion est rompue pendant l'instruction (08006). */
        COUPURE,
        /** Le pilote lève une exception qu'il n'annonce pas. */
        EXCEPTION,
        /** Une Error de la JVM pendant l'instruction. */
        ERREUR
    }

    /** Un pilote JDBC d'essai, enregistré pour `jdbc:postgresql:` : celui de PostgreSQL n'est pas dans ce classpath. */
    private static final class FausseBase implements Driver {
        final Base.Attendu attendu;
        final String empreinte;
        final AtomicInteger demandes = new AtomicInteger();
        /** Les instructions reçues, de toutes les connexions. */
        final AtomicInteger instructions = new AtomicInteger();
        final AtomicInteger pids = new AtomicInteger(100);
        final List<Fausse> vivantes = java.util.Collections.synchronizedList(new ArrayList<>());
        /** Le SQLSTATE de toute ouverture, ou null : elle marche. */
        volatile String refus;
        /** Ce que valent les politiques de la base : changer ce texte est un écart. */
        volatile String politique = "p/p";
        volatile Panne panne;
        /** L'instruction que la panne vise (un bout de son texte, ou <ROLLBACK>, <COMMIT>), et combien de fois elle frappe. */
        volatile String cible = "";
        final AtomicInteger fois = new AtomicInteger();
        /** Le temps que prend la lecture d'une page, en ms : une base lente, mais qui répond. */
        volatile long lenteur;
        /** Le temps que prend l'ouverture d'une connexion, puis chaque instruction, en ms : une base lente à se rouvrir. */
        volatile long ouverture;
        volatile long traine;
        /** Ce que la base dit d'une transaction dont le COMMIT est resté sans réponse, et l'âge de ses statistiques. */
        volatile String issue = "committed";
        volatile String vie = "1000";
        /** Les lignes modifiées (PATCH). */
        final AtomicInteger modifications = new AtomicInteger();

        FausseBase(Base.Attendu attendu, String empreinte) {
            this.attendu = attendu;
            this.empreinte = empreinte;
        }

        void frapper(Panne p, String ou, int n) {
            cible = ou;
            panne = p;
            fois.set(n);
        }

        /** PostgreSQL redémarre : toutes les connexions sont rompues, sans que l'hôte le sache encore. */
        void couperTout() {
            for (Fausse f : vivantes.toArray(new Fausse[0])) {
                f.rompre();
            }
        }

        @Override
        public Connection connect(String url, Properties p) throws SQLException {
            if (!acceptsURL(url)) {
                return null;
            }
            demandes.incrementAndGet();
            String r = refus;
            if (r != null) {
                throw new SQLException("essai : ouverture refusee", r);
            }
            // Comme pgjdbc : loginTimeout, en secondes, à virgule, borne l'ouverture entière.
            long borne = (long) (Float.parseFloat(p.getProperty("loginTimeout")) * 1000);
            try {
                Thread.sleep(Math.min(ouverture, borne));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (ouverture > borne) {
                throw new SQLException("essai : ouverture trop longue", "08001");
            }
            Fausse f = new Fausse(this, p.getProperty("user"));
            vivantes.add(f);
            return f.mandataire(Connection.class, f);
        }

        @Override
        public boolean acceptsURL(String url) {
            return url.startsWith("jdbc:postgresql:");
        }

        @Override
        public DriverPropertyInfo[] getPropertyInfo(String url, Properties p) {
            return new DriverPropertyInfo[0];
        }

        @Override
        public int getMajorVersion() {
            return 1;
        }

        @Override
        public int getMinorVersion() {
            return 0;
        }

        @Override
        public boolean jdbcCompliant() {
            return false;
        }

        @Override
        public java.util.logging.Logger getParentLogger() {
            return java.util.logging.Logger.getGlobal();
        }
    }

    /** Une connexion de la fausse base ; les méthodes que l'hôte n'appelle pas lèvent. */
    private static final class Fausse implements InvocationHandler {
        private final FausseBase base;
        private final String role;
        private final int pid;
        private volatile boolean rompue;
        private volatile int delai;
        private boolean auto = true;
        private String moi = "";
        private String courriel = "";
        private String transaction;

        Fausse(FausseBase base, String role) {
            this.base = base;
            this.role = role;
            this.pid = base.pids.incrementAndGet();
        }

        <T> T mandataire(Class<T> c, InvocationHandler h) {
            return c.cast(Proxy.newProxyInstance(EssaisPanne.class.getClassLoader(), new Class<?>[] {c}, h));
        }

        synchronized void rompre() {
            rompue = true;
            base.vivantes.remove(this);
            notifyAll();
        }

        private static SQLException coupee() {
            return new SQLException("essai : connexion rompue", "08006");
        }

        /** Une instruction part : la panne prévue, ou rien ; puis la connexion doit encore vivre. */
        private void instruction(String sql) throws SQLException {
            base.instructions.incrementAndGet();
            if (rompue) {
                throw coupee();
            }
            if (base.traine > 0) {
                dormir(base.traine);
            }
            Panne p = base.panne;
            if (p != null && sql.contains(base.cible) && base.fois.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                switch (p) {
                    case MUETTE:
                        dormir(delai == 0 ? 60_000 : delai);
                        rompre();
                        throw coupee();
                    case GOUTTE:
                        dormir(30_000);
                        break;
                    case COUPURE:
                        rompre();
                        throw coupee();
                    case ERREUR:
                        throw new StackOverflowError("essai");
                    default:
                        throw new IllegalStateException("valeur-temoin-4242");
                }
            }
            if (rompue) {
                throw coupee();
            }
        }

        /** Comme une lecture du réseau : une interruption du fil n'y fait rien, une rupture la réveille. */
        private synchronized void dormir(long ms) {
            long fin = System.nanoTime() + ms * 1_000_000L;
            boolean interrompu = false;
            while (!rompue && System.nanoTime() - fin < 0) {
                try {
                    wait(Math.max(1, (fin - System.nanoTime()) / 1_000_000L));
                } catch (InterruptedException e) {
                    interrompu = true;
                }
            }
            if (interrompu) {
                Thread.currentThread().interrupt();
            }
        }

        private void finDeTransaction() {
            moi = "";
            courriel = "";
            transaction = null;
        }

        @Override
        public Object invoke(Object x, Method m, Object[] a) throws Throwable {
            switch (m.getName()) {
                case "isClosed":
                    return rompue;
                case "getAutoCommit":
                    return auto;
                case "setAutoCommit":
                    auto = (Boolean) a[0];
                    return null;
                case "getNetworkTimeout":
                    return delai;
                case "setNetworkTimeout":
                    if (rompue) {
                        throw coupee();
                    }
                    delai = (Integer) a[1];
                    return null;
                case "abort":
                case "close":
                    rompre();
                    return null;
                case "rollback":
                    instruction("<ROLLBACK>");
                    finDeTransaction();
                    return null;
                case "commit":
                    instruction("<COMMIT>");
                    finDeTransaction();
                    return null;
                case "createStatement":
                    return mandataire(Statement.class, new Instruction(null));
                case "prepareStatement":
                    return mandataire(PreparedStatement.class, new Instruction((String) a[0]));
                case "toString":
                    return "Fausse " + pid;
                default:
                    throw new UnsupportedOperationException(m.getName());
            }
        }

        private final class Instruction implements InvocationHandler {
            private final String sql;
            private final Map<Integer, Object> valeurs = new TreeMap<>();

            Instruction(String sql) {
                this.sql = sql;
            }

            @Override
            public Object invoke(Object x, Method m, Object[] a) throws Throwable {
                String quoi = sql != null ? sql : a != null && a.length > 0 && a[0] instanceof String ? (String) a[0] : "";
                switch (m.getName()) {
                    case "setString":
                    case "setObject":
                    case "setLong":
                    case "setBoolean":
                    case "setBytes":
                        valeurs.put((Integer) a[0], a[1]);
                        return null;
                    case "setMaxRows":
                    case "close":
                        return null;
                    case "execute":
                        instruction(quoi);
                        return false;
                    case "executeUpdate":
                        instruction(quoi);
                        if (quoi.startsWith("UPDATE ONLY")) {
                            base.modifications.incrementAndGet();
                        }
                        transaction = String.valueOf(700 + pid);
                        return 1;
                    case "executeQuery":
                        instruction(quoi);
                        return mandataire(ResultSet.class, new Lignes(repondre(quoi, valeurs)));
                    default:
                        throw new UnsupportedOperationException(m.getName());
                }
            }
        }

        private static Object[] l(Object... v) {
            return v;
        }

        private static List<Object[]> une(Object... v) {
            return List.<Object[]>of(v);
        }

        /** La réponse d'une base saine à un texte de l'hôte. */
        private List<Object[]> repondre(String sql, Map<Integer, Object> v) throws SQLException {
            boolean cle = role.equals("r_cle");
            if (sql.equals(Etat.SQL_CONTROLE_DE_L_ETAT)) {
                return une("");
            }
            if (sql.equals(Etat.SQL_LIRE_LA_CLE)) {
                return une((Object) new byte[32]);
            }
            if (sql.equals(Etat.SQL_PLACES_PRISES)) {
                dormir(base.lenteur);
                if (rompue) {
                    throw coupee();
                }
                return une(0L);
            }
            if (sql.equals(Base.SQL_ENTREE)) {
                return une(v.get(1), moi, Base.CHEMIN);
            }
            if (sql.equals(Base.SQL_DU_ROLE)) {
                return une(role, role, false, false, false, false, pid, "UTF8", "UTF8", "on", null);
            }
            if (sql.equals(Base.SQL_DU_ROLE_APPLICATIF) || sql.equals(Base.SQL_DE_LA_TABLE)
                    || sql.equals(Base.SQL_DE_LA_SUPPRESSION) || sql.contains("advisory") && !sql.contains("set_config")) {
                return une(true);
            }
            if (sql.equals(Base.SQL_DE_LA_COLONNE) || sql.equals(Base.SQL_DE_LA_COLONNE_ECRITE)
                    || sql.equals(Base.SQL_DE_LA_COLONNE_MODIFIEE)) {
                String c = (String) v.get(2);
                return une(types.get(v.get(1) + "." + c), true, true);
            }
            if (sql.equals(Base.SQL_CONTROLE)) {
                return controle(!"".equals(v.get(3)));
            }
            if (sql.equals(Base.SQL_DES_DROITS_DU_BADGE)) {
                return !cle ? List.of() : List.of(l("User.id:SELECT"), l("User.password:SELECT"), l("User.id:INSERT"),
                        l("User.email:INSERT"), l("User.password:INSERT"), l("User.password:UPDATE"));
            }
            if (sql.equals(Base.SQL_DE_LA_POLITIQUE_DU_BADGE)) {
                return une("badge$2".equals(v.get(3)) ? null : true, "badge$1".equals(v.get(3)) ? null : true, base.politique);
            }
            if (sql.equals(Base.SQL_DE_L_UNICITE)) {
                return une(1L);
            }
            if (sql.equals(Base.SQL_POSER) || sql.equals(Base.SQL_POSER_UNE_PAGE) || sql.equals(Base.SQL_POSER_UN_FILTRE)) {
                moi = (String) v.get(1);
                return une(moi);
            }
            if (sql.equals(Base.SQL_POSER_LE_COURRIEL)) {
                courriel = (String) v.get(1);
                return une(courriel);
            }
            if (sql.equals(Base.SQL_TEMPS_D_UNE_ECRITURE) || sql.equals(Base.SQL_TEMPS_APRES_UNE_ECRITURE)) {
                return une(v.get(1), v.get(2), transaction, base.vie, "auto");
            }
            if (sql.equals(Base.SQL_DE_LA_TRANSACTION)) {
                return une(transaction);
            }
            if (sql.equals(Base.SQL_D_UNE_ISSUE)) {
                if (base.issue.equals("22023")) {
                    throw new SQLException("essai : numero a venir", "22023");
                }
                return une(base.issue, base.vie);
            }
            if (sql.startsWith("SELECT pg_catalog.set_config('statement_timeout'")) {
                return une(v.get(1), "auto");
            }
            if (sql.contains("\"password\"")) {
                return courriel.equals(ADRESSE) ? une(A, base.empreinte) : List.of();
            }
            if (sql.contains("\"Profil\"")) {
                return une(new UUID(8, 8), A, "un pseudo");
            }
            if (sql.contains("\"Note\"")) {
                dormir(base.lenteur);
                if (rompue) {
                    throw coupee();
                }
                return une(new UUID(7, 7), A, "un titre", "un corps", false);
            }
            throw new SQLException("essai : texte SQL que la fausse base ne connait pas : " + sql, "42601");
        }

        private List<Object[]> controle(boolean avecBadge) {
            List<Object[]> r = new ArrayList<>();
            r.add(l("s", role, role, "0", "true", "on", moi, "read committed", Base.CHEMIN, "0", "0", "false", courriel,
                    avecBadge ? Base.JOURNAL_MUET : null));
            for (String t : base.attendu.tables()) {
                r.add(l("t", t, "r", "false", "true", "true", null, null, null, null, null, null, null, null));
                for (String nc : base.attendu.politiques().get(t)) {
                    char c = nc.charAt(nc.length() - 1);
                    r.add(l("p", t + "|" + nc, "true", "true", String.valueOf(c != 'a'), String.valueOf(c == 'a' || c == 'w'),
                            base.politique, "true", null, null, null, null, null, null));
                }
            }
            return r;
        }
    }

    private static final class Lignes implements InvocationHandler {
        private final List<Object[]> lignes;
        private int k = -1;
        private boolean nulle;

        Lignes(List<Object[]> lignes) {
            this.lignes = lignes;
        }

        @Override
        public Object invoke(Object x, Method m, Object[] a) {
            switch (m.getName()) {
                case "next":
                    return ++k < lignes.size();
                case "close":
                    return null;
                case "wasNull":
                    return nulle;
                case "getMetaData":
                    return Proxy.newProxyInstance(EssaisPanne.class.getClassLoader(), new Class<?>[] {ResultSetMetaData.class},
                            (y, n, b) -> colonne(n.getName(), b));
                default:
                    break;
            }
            Object v = lignes.get(k)[(Integer) a[0] - 1];
            nulle = v == null;
            switch (m.getName()) {
                case "getString":
                    return v == null ? null : v.toString();
                case "getObject":
                    return v;
                case "getBytes":
                    return v == null ? null : v.toString().getBytes(StandardCharsets.UTF_8);
                case "getBoolean":
                    return v != null && (Boolean) v;
                case "getInt":
                    return v == null ? 0 : ((Number) v).intValue();
                case "getLong":
                    return v == null ? 0L : ((Number) v).longValue();
                default:
                    throw new UnsupportedOperationException(m.getName());
            }
        }

        /** Une page de notes a cinq colonnes, une de profils trois, la recherche d'un compte deux (même vide). */
        private Object colonne(String quoi, Object[] b) {
            int large = lignes.isEmpty() ? 2 : lignes.get(0).length;
            List<String> noms = large == 5 ? List.of("id", "author", "title", "body", "public") : large == 3
                    ? List.of("id", "compte", "pseudo") : List.of("id", "password");
            if (quoi.equals("getColumnCount")) {
                return noms.size();
            }
            String nom = noms.get((Integer) b[0] - 1);
            return quoi.equals("getColumnLabel") ? nom : Set.of("id", "author", "compte").contains(nom) ? "uuid"
                    : nom.equals("public") ? "bool" : "text";
        }
    }

    // ------------------------------------------------------------------ un serveur et ses clients

    private static Path module;
    private static Base.Attendu attendu;
    private static String empreinteDuMdp;
    /** Le type de chaque colonne (`Table.colonne`), lu dans le schema.sql du module joué. */
    private static final Map<String, String> types = new TreeMap<>();

    /** Le module que les bancs suivants jouent. */
    private static void prendre(Path m) throws IOException {
        module = m;
        byte[] schema = Files.readAllBytes(m.resolve("schema.sql"));
        attendu = Base.attendu(schema);
        types.clear();
        String table = "";
        for (String l : new String(schema, StandardCharsets.UTF_8).split("\n")) {
            java.util.regex.Matcher t = java.util.regex.Pattern.compile("CREATE TABLE \"public\"\\.\"([^\"]+)\" \\(").matcher(l);
            java.util.regex.Matcher c = java.util.regex.Pattern.compile("  \"([^\"]+)\" ([a-z]+)\\b.*").matcher(l);
            if (t.matches()) {
                table = t.group(1);
            } else if (c.matches()) {
                types.putIfAbsent(table + "." + c.group(1), c.group(2));
            }
        }
    }

    private static final class Banc implements AutoCloseable {
        final FausseBase base = new FausseBase(attendu, empreinteDuMdp);
        final Hote h;
        final Serveur v;
        final ByteArrayOutputStream octets = new ByteArrayOutputStream();
        final Sessions.Ouverture session;

        Banc() throws Exception {
            this(TEMPS);
        }

        Banc(int temps) throws Exception {
            this(temps, Serveur.Ouvertures.AUCUNE);
        }

        Banc(int temps, Serveur.Ouvertures ouvertures) throws Exception {
            DriverManager.registerDriver(base);
            h = Hote.chargerPourLeBanc(module, new Hote.Options(temps, null, Hote.sha256(Files.readAllBytes(module.resolve(
                    "manifeste.txt")))));
            h.ouvrirLaBase(new Base.Configuration("127.0.0.1", 5432, "essai", "r_web"));
            h.reserverLaBase(false);
            h.ouvrirLeBadge(new Base.Configuration("127.0.0.1", 5432, "essai", "r_cle"));
            champ(Hote.class, "reglesControlees").set(h, true);
            PrintStream p = new PrintStream(octets, true, StandardCharsets.UTF_8);
            v = Serveur.demarrer(h, 0, p, false, p, ouvertures);
            session = h.sessions().ouvrir(A);
        }

        String journal() {
            return octets.toString(StandardCharsets.UTF_8);
        }

        Reponse page() {
            return envoyer(v.port(), tete("GET /notes", v.port()) + badge() + "\r\n");
        }

        Reponse creer() {
            String corps = "{\"title\":\"un titre\",\"body\":\"un corps\",\"public\":false}";
            return envoyer(v.port(), tete("POST /notes", v.port()) + badge() + "Badge-Jeton: " + session.jeton() + "\r\n"
                    + json(corps));
        }

        Reponse connexion(String mdp) {
            return envoyer(v.port(), tete("POST /badge/login", v.port()) + json("{\"email\":\"" + ADRESSE + "\",\"password\":\""
                    + mdp + "\"}"));
        }

        private String badge() {
            return "Cookie: __Host-badge=" + session.session() + "\r\n";
        }

        List<Integer> pages(int n) {
            List<Integer> c = new ArrayList<>();
            for (int k = 0; k < n; k++) {
                c.add(page().code);
            }
            return c;
        }

        /** Des pages jusqu'à la première servie ; rend le temps écoulé, ou -1 après `ms`. */
        long jusquAUneBonnePage(long ms) throws InterruptedException {
            long debut = System.nanoTime();
            while (depuis(debut) < ms) {
                if (page().code == 200) {
                    return depuis(debut);
                }
                Thread.sleep(100);
            }
            return -1;
        }

        @Override
        public void close() throws SQLException {
            base.couperTout();
            v.close();
            h.fermerLaBase();
            DriverManager.deregisterDriver(base);
        }
    }

    private static String tete(String quoi, int port) {
        return quoi + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nOrigin: http://127.0.0.1:" + port + "\r\n";
    }

    private static String json(String corps) {
        return "Content-Type: application/json\r\nContent-Length: " + corps.length() + "\r\n\r\n" + corps;
    }

    private static long depuis(long debut) {
        return (System.nanoTime() - debut) / 1_000_000;
    }

    private static java.lang.reflect.Field champ(Class<?> c, String nom) throws ReflectiveOperationException {
        java.lang.reflect.Field f = c.getDeclaredField(nom);
        f.setAccessible(true);
        return f;
    }

    /** Une réponse : le code (0 : aucune, `corps` dit pourquoi), le corps, la durée. */
    private static final class Reponse {
        final int code;
        final String corps;
        final long ms;

        Reponse(int code, String corps, long ms) {
            this.code = code;
            this.corps = corps;
            this.ms = ms;
        }

        /** Un refus ne dit que son texte fixe : celui de son code, octet pour octet. */
        boolean refus(int c) {
            return code == c && corps.equals(new String(Serveur.generique(c), StandardCharsets.UTF_8));
        }

        @Override
        public String toString() {
            return code + " en " + ms + " ms" + (code == 0 ? " (" + corps + ")" : "");
        }
    }

    private static Reponse envoyer(int port, String requete) {
        long debut = System.nanoTime();
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port), 5000);
            s.setSoTimeout(30_000);
            s.getOutputStream().write(requete.getBytes(StandardCharsets.UTF_8));
            String t = new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int fin = t.indexOf("\r\n\r\n");
            return fin < 0 ? new Reponse(0, "reponse vide", depuis(debut)) : new Reponse(Integer.parseInt(t.substring(9, 12)),
                    t.substring(fin + 4), depuis(debut));
        } catch (IOException e) {
            return new Reponse(0, e.getClass().getSimpleName() + " " + e.getMessage(), depuis(debut));
        }
    }

    private static final String LA_PAGE = "\"title\"";

    // ------------------------------------------------------------------ les essais

    public static void main(String[] args) throws Exception {
        prendre(Path.of(args[0]));
        empreinteDuMdp = new Empreintes().hacher(MDP.getBytes(StandardCharsets.UTF_8));
        attentes();
        disjoncteur();
        file();
        saine();
        lenteEtCoupee();
        reouvertureLente();
        absente();
        sansPlace();
        badgeApresUnRedemarrage();
        exceptionDuPilote();
        unSeulBudget();
        douteGarde();
        arretBrutal();
        etatEnPause();
        attenteEchue();
        rafale();
        arretSousLaFoule();
        prendre(Path.of(args[1]));
        sansCompte();
        modifierUnTexteTrompeur();
        prendre(Path.of(args[0]));
        goutte();
        ligne(!Hote.estMalade(), "PN99", "aucun de ces essais n'a rendu l'hote malade : " + Hote.raisonDuMalade());
        System.out.println("Panne : " + reussis + " REUSSI, " + echoues + " ECHOUE.");
        System.exit(echoues == 0 ? 0 : 1);
    }

    /** PN01 : la fausse base saine : le vrai chemin de l'hôte y sert une connexion, une page, une création. */
    private static void saine() throws Exception {
        try (Banc b = new Banc()) {
            Reponse c = b.connexion(MDP);
            Reponse faux = b.connexion("un-autre-mot-de-passe");
            Reponse p = b.page();
            Reponse n = b.creer();
            ligne(c.code == 200 && faux.refus(401) && p.code == 200 && p.corps.contains("un titre") && n.code == 200
                    && n.corps.length() == 38, "PN01", "la fausse base saine : connexion " + c + ", mauvais mot de passe " + faux
                    + ", page " + p + ", creation " + n);
        }
    }

    /** PN02 : la base ne répond plus à une page ; PN03 : la connexion est coupée pendant une page, puis pendant un COMMIT. */
    private static void lenteEtCoupee() throws Exception {
        try (Banc b = new Banc()) {
            b.base.frapper(Panne.MUETTE, LA_PAGE, 1);
            Reponse r = b.page();
            List<Integer> suite = b.pages(9);
            ligne(r.refus(500) && r.ms < TEMPS + 1500 && suite.equals(java.util.Collections.nCopies(9, 200)), "PN02",
                    "une base muette pendant une page : " + r + ", texte fixe ; les neuf suivantes " + suite);
            b.base.frapper(Panne.COUPURE, LA_PAGE, 1);
            Reponse c = b.page();
            List<Integer> s2 = b.pages(9);
            b.base.frapper(Panne.COUPURE, "<COMMIT>", 1);
            Reponse e = b.creer();
            List<Integer> s3 = b.pages(9);
            String j = b.journal();
            ligne(c.refus(500) && c.ms < 1000 && s2.equals(java.util.Collections.nCopies(9, 200)) && e.refus(500)
                    && s3.equals(java.util.Collections.nCopies(9, 200)) && j.contains(" cause 21")
                    && j.contains(" apres coup : validee"), "PN03", "la base coupee pendant une page : " + c + ", puis " + s2
                    + " ; pendant un COMMIT : " + e + ", puis " + s3 + " ; le journal dit l'issue inconnue, puis validee");
        }
    }

    /**
     * PN04 : une base qui répond octet par octet, qu'aucun délai du réseau ne voit : pendant la page, l'annulation, le
     * COMMIT, la recherche d'un compte. Le fil de garde coupe : la réponse part à temps, et l'hôte reste sain.
     */
    private static void goutte() throws Exception {
        try (Banc b = new Banc()) {
            for (String ou : new String[] {LA_PAGE, "<ROLLBACK>", "<COMMIT>", "\"password\"", Base.SQL_LECTURE_SEULE}) {
                b.base.frapper(Panne.GOUTTE, ou, 1);
                Reponse r = ou.equals("<COMMIT>") ? b.creer() : ou.equals("\"password\"") ? b.connexion(MDP) : b.page();
                boolean rendue = ou.equals("<ROLLBACK>") ? r.refus(500) : ou.equals("\"password\"") ? r.refus(503) : r.refus(500);
                long max = ou.equals("<COMMIT>") ? 2 * (TEMPS + 500) + 500 : TEMPS + Base.GARDE + 500;
                b.base.panne = null;
                List<Integer> suite = b.pages(9);
                boolean sain = !Hote.estMalade();
                ligne(rendue && r.ms < max && sain && suite.equals(java.util.Collections.nCopies(9, 200)), "PN04",
                        "une base qui repond octet par octet pendant " + (ou.length() > 30 ? "une lecture" : ou) + " : " + r
                        + " (au plus " + max + "), hote sain " + sain + " ; les neuf pages suivantes " + suite);
            }
            Reponse c = b.connexion(MDP);
            ligne(c.code == 200, "PN04b", "la connexion par mot de passe, apres sa propre coupure : " + c);
        }
    }

    /** PN05 : une réouverture dont les contrôles traînent octet par octet : bornée, dite 503, et réessayée. */
    private static void reouvertureLente() throws Exception {
        try (Banc b = new Banc()) {
            b.base.couperTout();
            List<Integer> coupees = b.pages(8);
            b.base.frapper(Panne.GOUTTE, "pg_has_role(CURRENT_USER, r.oid, 'USAGE') FROM pg_catalog.pg_roles", 1);
            Reponse r = b.page();
            b.base.panne = null;
            List<Integer> suite = b.pages(9);
            long max = TEMPS + Base.ATTENTE_DU_VERROU + Base.GARDE + 500;
            ligne(coupees.equals(java.util.Collections.nCopies(8, 500)) && r.refus(503) && r.ms < max
                    && suite.equals(java.util.Collections.nCopies(9, 200)), "PN05", "les huit voies coupees : " + coupees
                    + " ; la reouverture traine : " + r + " (au plus " + max + ") ; puis " + suite);
        }
    }

    /**
     * PN06 : la base absente. Après trois réouvertures manquées, plus rien ne lui est demandé, et tout est refusé tout de
     * suite ; elle revient : une seule demande la trouve, et tout repart sans redémarrage. Une voie saine n'est jamais refusée.
     */
    private static void absente() throws Exception {
        try (Banc b = new Banc()) {
            b.base.refus = "08001";
            b.base.couperTout();
            List<Integer> coupees = b.pages(8);
            List<Integer> manquees = b.pages(3);
            int avant = b.base.demandes.get();
            long pire = 0;
            Set<String> vues = new TreeSet<>();
            for (int k = 0; k < 40; k++) {
                Reponse r = k % 4 == 0 ? b.creer() : b.page();
                pire = Math.max(pire, r.ms);
                vues.add(r.refus(503) ? "503" : r.toString());
            }
            int demandees = b.base.demandes.get() - avant;
            b.base.refus = null;
            long retour = b.jusquAUneBonnePage(7000);
            List<Integer> suite = b.pages(9);
            String j = b.journal();
            ligne(coupees.equals(java.util.Collections.nCopies(8, 500)) && manquees.equals(List.of(503, 503, 503))
                    && vues.equals(Set.of("503")) && demandees == 0 && pire < 1000, "PN06", "la base absente : " + coupees
                    + ", trois reouvertures manquees " + manquees + ", puis 40 requetes " + vues + ", la plus longue en " + pire
                    + " ms, ouvertures demandees a la base : " + demandees);
            ligne(retour >= 0 && retour <= Attentes.Disjoncteur.PAUSE + 1000 && suite.equals(java.util.Collections.nCopies(9, 200))
                    && compter(j, "reouvertures manquees de suite") == 1 && compter(j, "elle repond de nouveau") == 1, "PN06b",
                    "la base revenue : une page servie apres " + retour + " ms, puis " + suite + " ; une ligne au journal pour la"
                    + " pause, une pour le retour");
        }
        try (Banc b = new Banc()) {
            // Sept voies perdues, une saine, la pause ouverte : la saine sert.
            for (int k = 0; k < 3; k++) {
                Attentes.Disjoncteur d = (Attentes.Disjoncteur) champ(Hote.class, "disjoncteur").get(b.h);
                d.echec();
            }
            int saine = b.h.pidsDesAppels().get(3);
            for (Fausse f : b.base.vivantes.toArray(new Fausse[0])) {
                if (f.role.equals("r_web") && f.pid != saine) {
                    f.rompre();
                }
            }
            List<Integer> codes = b.pages(20);
            int bonnes = java.util.Collections.frequency(codes, 200);
            ligne(bonnes >= 13 && codes.subList(8, 20).equals(java.util.Collections.nCopies(12, 200)), "PN06c", "pause ouverte,"
                    + " sept voies perdues sur huit : une fois les pertes vues, la voie saine sert tout : " + codes);
        }
    }

    private static int compter(String t, String quoi) {
        return (t.length() - t.replace(quoi, "").length()) / quoi.length();
    }

    /**
     *  PN07 : la base sans place (53300) passe ; PN07b : un rôle refusé (28000) reste un refus jusqu'au redémarrage.
     */
    private static void sansPlace() throws Exception {
        for (String etat : new String[] {"53300", "28000"}) {
            try (Banc b = new Banc()) {
                b.base.refus = etat;
                b.base.couperTout();
                b.pages(8);
                Reponse r = b.page();
                b.base.refus = null;
                List<Integer> suite = b.pages(9);
                boolean passe = etat.equals("53300");
                ligne(r.refus(passe ? 503 : 500) && suite.equals(java.util.Collections.nCopies(9, passe ? 200 : 500)), passe
                        ? "PN07" : "PN07b", "la reouverture refusee par " + etat + " : " + r + " ; la base remise : " + suite);
            }
        }
    }

    /** PN08b : des politiques changées pendant la coupure les ferment pour de bon. */
    private static void badgeApresUnRedemarrage() throws Exception {
        try (Banc b = new Banc()) {
            Reponse avant = b.connexion(MDP);
            b.base.couperTout();
            Reponse coupee = b.connexion(MDP);
            Reponse apres = b.connexion(MDP);
            Hote.Fermeture f = b.h.fermerLesSessionsDeLAdresse(ADRESSE.getBytes(StandardCharsets.UTF_8));
            ligne(avant.code == 200 && coupee.refus(503) && apres.code == 200 && f.genre().equals("fermees") && f.nombre() == 3,
                    "PN08", "la connexion par mot de passe : avant " + avant + ", la coupure vue " + coupee + ", ensuite " + apres
                    + " ; fermer <adresse> : " + f);
        }
        try (Banc b = new Banc()) {
            b.base.politique = "q/q";
            b.base.couperTout();
            b.connexion(MDP);
            Reponse change = b.connexion(MDP);
            b.base.politique = "p/p";
            Reponse remise = b.connexion(MDP);
            ligne(change.refus(503) && remise.refus(503) && b.journal().contains(" base "), "PN08b", "les politiques changees"
                    + " pendant la coupure : " + change + ", et remises : " + remise + " (jamais apres un ecart)");
        }
    }

    private static void exceptionDuPilote() throws Exception {
        try (Banc b = new Banc()) {
            List<Integer> pids = b.h.pidsDesAppels();
            b.base.frapper(Panne.EXCEPTION, LA_PAGE, 1);
            Reponse r = b.page();
            List<Integer> suite = b.pages(9);
            // Les huit voies l'une après l'autre : chacune se rouvre.
            b.base.frapper(Panne.EXCEPTION, LA_PAGE, 7);
            List<Integer> autres = b.pages(7);
            List<Integer> rouvertes = b.pages(20);
            List<Integer> neufs = new ArrayList<>(b.h.pidsDesAppels());
            neufs.removeAll(pids);
            b.base.frapper(Panne.EXCEPTION, "\"password\"", 1);
            Reponse c1 = b.connexion(MDP);
            Reponse c2 = b.connexion(MDP);
            ligne(r.refus(500) && suite.equals(java.util.Collections.nCopies(9, 200)) && autres.equals(java.util.Collections.nCopies(7, 500))
                    && rouvertes.equals(java.util.Collections.nCopies(20, 200)) && !neufs.isEmpty() && c1.refus(503)
                    && c2.code == 200 && !b.journal().contains("4242"), "PN09", "une exception imprevue du pilote sur une"
                    + " voie : " + r + ", puis " + suite + " ; sur les sept autres : " + autres + ", puis "
                    + rouvertes + ", connexions rouvertes " + neufs.size() + " ; sur celle du badge : "
                    + c1 + ", puis " + c2);
        }
        try (Banc b = new Banc()) {
            b.base.politique = "q/q";
            Reponse r = b.page();
            b.base.politique = "p/p";
            List<Integer> suite = b.pages(9);
            ligne(r.refus(500) && suite.equals(java.util.Collections.nCopies(9, 500)), "PN09b", "un ecart vu par une voie : " + r
                    + " ; la politique remise, toutes refusent encore : " + suite);
        }
    }

    /**
     * PN14b : rouverte trop tard pour cet appel, la connexion reste pour le suivant ; PN14c : la même borne pour le
     * badge.
     */
    private static void unSeulBudget() throws Exception {
        try (Banc b = new Banc()) {
            b.base.couperTout();
            b.pages(8);
            b.base.ouverture = 900;
            b.base.traine = 100;
            Reponse r = b.page();
            ligne(r.refus(503) && r.ms < TEMPS + 600, "PN14", "une reouverture qui prendrait deux fois le temps maximal ("
                    + TEMPS + " ms) : " + r + ", au plus " + (TEMPS + 600));
        }
        try (Banc b = new Banc(2 * TEMPS)) {
            b.base.couperTout();
            b.pages(8);
            b.base.ouverture = 1100;
            Reponse tard = b.page();
            int demandes = b.base.demandes.get();
            Reponse suivante = b.page();
            int neuves = b.base.demandes.get() - demandes;
            b.base.ouverture = 0;
            List<Integer> suite = b.pages(9);
            ligne(tard.refus(503) && suivante.code == 200 && neuves == 0
                    && suite.equals(java.util.Collections.nCopies(9, 200)), "PN14b", "rouverte apres plus de la moitie du temps : "
                    + tard + " ; l'appel suivant l'emploie, sans rien rouvrir : " + suivante + ", ouvertures " + neuves + " ; puis "
                    + suite);
        }
        try (Banc b = new Banc()) {
            b.base.couperTout();
            b.connexion(MDP);
            b.base.ouverture = 900;
            b.base.traine = 100;
            Reponse r = b.connexion(MDP);
            b.base.ouverture = 0;
            b.base.traine = 0;
            Reponse suite = b.connexion(MDP);
            // Le calcul de l'empreinte, qui a sa propre borne, ne compte pas : la recherche vient avant lui.
            ligne(r.refus(503) && r.ms < TEMPS + 600 && suite.code == 200, "PN14c", "la connexion du badge, rouverte aussi"
                    + " lentement : " + r + ", au plus " + (TEMPS + 600) + " ; puis " + suite);
        }
    }

    /** Une création dont la réponse au COMMIT se perd, et le journal vidé de ce qui précède. */
    private static Banc avecUnDoute() throws Exception {
        Banc b = new Banc();
        b.base.frapper(Panne.COUPURE, "<COMMIT>", 1);
        if (!b.creer().refus(500) || !b.journal().contains(" cause 21")) {
            throw new IllegalStateException("le doute de l'essai n'est pas pose");
        }
        return b;
    }

    private static List<String> apresCoup(Banc b) {
        List<String> l = new ArrayList<>();
        for (String x : b.journal().split("\n")) {
            if (x.contains(" apres coup : ")) {
                l.add(x.substring(x.indexOf(" cle ") + 5).trim());
            }
        }
        return l;
    }

    /**
     * PN15 (C5) : le doute d'une écriture sans réponse survit à ce qui interrompt sa question : la base retombée (PN15), une
     * Error (PN15b) ; il est dit une fois, juste. PN15c : une question qui échoue toujours s'arrête, dite inconnue.
     */
    private static void douteGarde() throws Exception {
        try (Banc b = avecUnDoute()) {
            b.base.frapper(Panne.COUPURE, "pg_xact_status", 1);
            Reponse r = b.page();
            List<String> pendant = apresCoup(b);
            List<Integer> suite = b.pages(9);
            List<String> l = apresCoup(b);
            ligne(r.refus(503) && pendant.isEmpty() && suite.equals(java.util.Collections.nCopies(9, 200)) && l.size() == 1
                    && !l.get(0).startsWith("?") && l.get(0).endsWith(" : validee"), "PN15", "la base retombe pendant la question : "
                    + r + ", lignes " + pendant + " ; puis " + suite + ", lignes " + l);
        }
        try (Banc b = avecUnDoute()) {
            b.base.frapper(Panne.ERREUR, "pg_xact_status", 1);
            String levee;
            try {
                levee = b.h.lireUnePagePourLeBanc("GET /notes", A).genre();
            } catch (StackOverflowError e) {
                levee = "Error";
            }
            List<Integer> suite = b.pages(9);
            List<String> l = apresCoup(b);
            ligne(levee.equals("Error") && suite.equals(java.util.Collections.nCopies(9, 200)) && l.size() == 1
                    && l.get(0).endsWith(" : validee"), "PN15b", "une Error pendant la question : " + levee + " ; puis " + suite
                    + ", lignes " + l);
        }
        try (Banc b = avecUnDoute()) {
            b.base.frapper(Panne.COUPURE, "pg_xact_status", 1000);
            List<Integer> codes = b.pages(12);
            List<String> l = apresCoup(b);
            int restees = 1000 - b.base.fois.get();
            ligne(codes.subList(3, 12).equals(java.util.Collections.nCopies(9, 200)) && restees == 3 && l.size() == 1
                    && l.get(0).startsWith("?") && l.get(0).endsWith(" : " + Base.APRES_COUP_SANS_REPONSE), "PN15c", "la question"
                    + " echoue toujours : posee " + restees + " fois, les pages " + codes + ", lignes " + l);
        }
    }

    /**
     * PN16 : la base s'est arrêtée brutalement entre l'écriture et la question : le numéro d'une transaction jamais arrivée au
     * disque peut resservir ; « committed » ne prouve plus rien, « aborted » reste sûr, et un numéro à venir aussi.
     */
    private static void arretBrutal() throws Exception {
        String[][] cas = {{"committed", "?", Base.APRES_COUP_ARRET_BRUTAL}, {"aborted", "", Base.APRES_COUP_ANNULEE},
            {"22023", "", Base.APRES_COUP_ANNULEE}};
        StringBuilder vus = new StringBuilder();
        boolean bon = true;
        for (String[] c : cas) {
            try (Banc b = avecUnDoute()) {
                b.base.vie = "2000";
                b.base.issue = c[0];
                List<Integer> suite = b.pages(9);
                List<String> l = apresCoup(b);
                bon &= suite.equals(java.util.Collections.nCopies(9, 200)) && l.size() == 1 && l.get(0).startsWith("?") == !c[1].isEmpty()
                        && l.get(0).endsWith(" : " + c[2]);
                vus.append(" ; ").append(c[0]).append(" : ").append(l).append(", pages ").append(suite);
            }
        }
        ligne(bon, "PN16", "la base repartie apres un arret brutal, la reponse a la question" + vus);
    }

    /** Une question à l'état partagé : son issue (`rendu`, ou la fin du message de la Panne) et sa durée. */
    private static String question(Etat e, long[] ms) {
        long debut = System.nanoTime();
        try {
            e.quota("lecture", 60, 3_600_000).de(A);
            return "rendu";
        } catch (Etat.Panne p) {
            return p.getMessage().equals(Hote.BASE_EN_PAUSE) ? "pause" : p.getMessage();
        } finally {
            ms[0] = depuis(debut);
        }
    }

    /**
     * PN17 : rendue avant 500 ms, elle sert aussi à la seconde question ; PN17b : rendue plus tard, 503 à 500 ms,
     * jamais plus ; PN17c : rompue pendant ce temps, ou aucune connexion : 503 tout de suite, rien demandé à la base.
     */
    private static void etatEnPause() throws Exception {
        FausseBase base = new FausseBase(attendu, empreinteDuMdp);
        DriverManager.registerDriver(base);
        Attentes.Disjoncteur d = new Attentes.Disjoncteur();
        Etat e = new Etat(new Base.Configuration("127.0.0.1", 5432, "essai", "r_etat"), "r_web", "r_cle", d);
        try {
            for (int k = 0; k < Attentes.Disjoncteur.ECHECS; k++) {
                d.echec();
            }
            int demandes = base.demandes.get();
            String[][] vus = new String[3][2];
            long[][] ms = new long[3][1];
            long[] lenteurs = {150, 900, 30_000};
            for (int k = 0; k < 3; k++) {
                base.lenteur = lenteurs[k];
                int n = k;
                Thread t = new Thread(() -> vus[n][0] = question(e, new long[1]), "essai-etat");
                t.start();
                java.util.Deque<?> libres = (java.util.Deque<?>) champ(Etat.class, "libres").get(e);
                for (int w = 0; w < 400; w++) {
                    synchronized (libres) {
                        if (libres.isEmpty()) {
                            break;
                        }
                    }
                    Thread.sleep(5);
                }
                Thread coupe = new Thread(() -> {
                    try {
                        Thread.sleep(150);
                    } catch (InterruptedException x) {
                        return;
                    }
                    base.couperTout();
                }, "essai-coupe");
                if (k == 2) {
                    coupe.start();
                }
                vus[k][1] = question(e, ms[k]);
                t.join(5000);
                coupe.join(5000);
            }
            long[] seule = {0};
            String aucune = question(e, seule);
            int ouvertes = base.demandes.get() - demandes;
            boolean pause = d.enPause();
            ligne(vus[0][0].equals("rendu") && vus[0][1].equals("rendu") && ms[0][0] < Etat.DELAI && pause, "PN17", "en pause, la seule"
                    + " connexion saine de l'etat occupee 150 ms : la question qui la tient, " + vus[0][0] + " ; la seconde l'attend : "
                    + vus[0][1] + " en " + ms[0][0] + " ms");
            ligne(vus[1][0].equals("rendu") && vus[1][1].equals("pause") && ms[1][0] >= Etat.DELAI - 20 && ms[1][0] < Etat.DELAI + 350,
                    "PN17b", "occupee 900 ms : " + vus[1][0] + " ; la seconde : " + vus[1][1] + " en " + ms[1][0] + " ms (" + Etat.DELAI
                    + " prevus)");
            ligne(!vus[2][0].equals("rendu") && vus[2][1].equals("pause") && ms[2][0] < Etat.DELAI - 50 && aucune.equals("pause")
                    && seule[0] < 100 && ouvertes == 0, "PN17c", "rompue apres 150 ms : la seconde : " + vus[2][1] + " en " + ms[2][0]
                    + " ms ; plus aucune connexion : " + aucune + " en " + seule[0] + " ms ; ouvertures demandees a la base : " + ouvertes);
        } finally {
            e.fermer();
            DriverManager.deregisterDriver(base);
        }
    }

    private static void modifierUnTexteTrompeur() throws Exception {
        try (Banc b = new Banc()) {
            String cle = new UUID(9, 9).toString();
            String juste = "{\"saison\":0,\"note\":5,\"scenario\":0,\"interpretation\":0,\"image_son\":0,\"rythme\":0,\"pour\":\"POUR\","
                    + "\"contre\":\"CONTRE\",\"texte\":\"Un texte" + " de critique".repeat(20) + ", borne basse passee.\",\"divulgache\":false}";
            List<String> vus = new ArrayList<>();
            boolean refus = true;
            for (String[] x : new String[][] {{"POUR", "a\\u202eb"}, {"CONTRE", "a\\u200bb"}, {"Un texte", "Un\\u2066 texte"},
                {"borne basse", "borne\\u0007 basse"}}) {
                Reponse r = modifier(b, cle, juste.replace(x[0], x[1]));
                refus &= r.refus(400) && b.journal().contains("motif " + Hote.MOTIF_CARACTERE);
                vus.add(r.toString());
            }
            int ecrites = b.base.modifications.get();
            Reponse bon = modifier(b, cle, juste);
            ligne(refus && ecrites == 0 && bon.code == 200 && b.base.modifications.get() == 1, "PN18", "une modification, un caractere"
                    + " trompeur dans pour, contre et texte : " + vus + ", lignes modifiees " + ecrites + " ; sans lui : " + bon
                    + ", lignes modifiees " + b.base.modifications.get());
        }
    }

    private static Reponse modifier(Banc b, String cle, String corps) {
        return envoyer(b.v.port(), tete("PATCH /critiques/" + cle, b.v.port()) + b.badge() + "Badge-Jeton: " + b.session.jeton()
                + "\r\n" + json(corps));
    }

    /** PN10 : toutes les places prises : une page, une connexion et une recherche de compte rendent la main à l'échéance. */
    private static void attenteEchue() throws Exception {
        try (Banc b = new Banc()) {
            Semaphore places = (Semaphore) champ(Class.forName("Hote$Voies"), "places").get(champ(Hote.class, "voies").get(b.h));
            Semaphore calculs = (Semaphore) champ(Hote.class, "calculs").get(b.h);
            ReentrantLock verrou = (ReentrantLock) champ(Hote.class, "verrouDuBadge").get(b.h);
            byte[] a = ADRESSE.getBytes(StandardCharsets.UTF_8);
            byte[] m = MDP.getBytes(StandardCharsets.UTF_8);
            List<String> vus = new ArrayList<>();
            places.acquire(Hote.APPELS);
            vus.add(borne(() -> {
                Hote.PageServie p = b.h.lireEnHttp("GET /notes", b.session.session(), new byte[0]);
                return p.issue().genre() + " " + p.cause();
            }));
            places.release(Hote.APPELS);
            calculs.acquire(Hote.CALCULS);
            vus.add(borne(() -> {
                Hote.IssueDuBadge i = b.h.connecter(a, m);
                return i.genre() + " " + i.cause();
            }));
            calculs.release(Hote.CALCULS);
            Thread tient = new Thread(() -> {
                verrou.lock();
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    // rendu
                } finally {
                    verrou.unlock();
                }
            });
            tient.start();
            while (!verrou.isLocked()) {
                Thread.sleep(5);
            }
            vus.add(borne(() -> {
                Hote.IssueDuBadge i = b.h.connecter(a, m);
                return i.genre() + " " + i.cause();
            }));
            tient.interrupt();
            tient.join();
            Reponse apres = b.page();
            ligne(vus.equals(List.of("indisponible 40", "indisponible 40", "indisponible 40")) && apres.code == 200, "PN10",
                    "les voies, les calculs, la connexion du badge, tous pris : " + vus + ", chacun a son echeance de 300 ms ;"
                    + " rendus : " + apres);
        }
    }

    /**
     * Une lecture sans compte et une inscription suivent les mêmes bornes que le reste : l'échéance quand les voies
     * sont prises, la pause quand la base est absente. Une panne ne prend aucune des places d'inscription de l'heure.
     */
    private static void sansCompte() throws Exception {
        Inscriptions places = new Inscriptions();
        try (Banc b = new Banc(TEMPS, new Serveur.Ouvertures(null, places))) {
            Reponse saine = envoyer(b.v.port(), tete("GET /profils", b.v.port()) + "\r\n");
            Semaphore voies = (Semaphore) champ(Class.forName("Hote$Voies"), "places").get(champ(Hote.class, "voies").get(b.h));
            voies.acquire(Hote.APPELS);
            String prise = borne(() -> {
                try {
                    Hote.PageServie p = b.h.lireSansCompte("GET /profils", new byte[0]);
                    return p.issue().genre() + " " + p.cause();
                } catch (RuntimeException e) {
                    return e.getClass().getSimpleName();
                }
            });
            voies.release(Hote.APPELS);
            Reponse apres = envoyer(b.v.port(), tete("GET /profils", b.v.port()) + "\r\n");
            ligne(saine.code == 200 && saine.corps.contains("un pseudo") && prise.equals("indisponible 40") && apres.code == 200,
                    "PN13", "une lecture sans compte : " + saine + " ; toutes les voies prises : " + prise + " ; rendues : " + apres);
            b.base.refus = "08001";
            b.base.couperTout();
            Set<String> lues = new TreeSet<>();
            for (int k = 0; k < 11; k++) {
                envoyer(b.v.port(), tete("GET /profils", b.v.port()) + "\r\n");
            }
            int avant = b.base.demandes.get();
            // La connexion du badge est perdue aussi : une inscription le voit (et compte), la pause vaut pour les suivantes.
            String corps = "{\"email\":\"b@exemple.test\",\"password\":\"" + MDP + "\"}";
            envoyer(b.v.port(), tete("POST /badge/signup", b.v.port()) + json(corps));
            for (int k = 0; k < 2 * Inscriptions.PAR_HEURE; k++) {
                Reponse r = envoyer(b.v.port(), k % 2 == 0 ? tete("GET /profils", b.v.port()) + "\r\n"
                        : tete("POST /badge/signup", b.v.port()) + json(corps));
                lues.add(r.refus(503) && r.ms < 1000 ? "503" : r.toString());
            }
            int demandees = b.base.demandes.get() - avant;
            int restantes = 0;
            while (places.commencer()) {
                places.finir(false);
                restantes++;
            }
            ligne(lues.equals(Set.of("503")) && demandees == 0 && restantes >= Inscriptions.PAR_HEURE - 1, "PN13b", "la base absente,"
                    + " la pause ouverte : " + Inscriptions.PAR_HEURE + " lectures sans compte et " + Inscriptions.PAR_HEURE
                    + " inscriptions : " + lues + ", ouvertures demandees a la base : " + demandees + " ; places de l'heure encore"
                    + " libres : " + restantes);
        }
    }

    /** Joue avec une échéance de 300 ms, et dit si elle n'a pas été tenue. */
    private static String borne(java.util.concurrent.Callable<String> c) throws Exception {
        long debut = System.nanoTime();
        Attentes.poser(debut + 300_000_000L);
        try {
            String s = c.call();
            long ms = depuis(debut);
            return ms >= 290 && ms < 1500 ? s : s + " en " + ms + " ms";
        } finally {
            Attentes.oter();
        }
    }

    private static List<Reponse> foule(int n, java.util.function.Supplier<Reponse> requete) throws InterruptedException {
        List<Reponse> r = java.util.Collections.synchronizedList(new ArrayList<>());
        List<Thread> fils = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            Thread t = new Thread(() -> r.add(requete.get()), "essai-client");
            t.start();
            fils.add(t);
        }
        for (Thread t : fils) {
            t.join(40_000);
        }
        return r;
    }

    /**
     * PN11 : 200 clients d'un coup sur une base lente (900 ms la page) : 32 lecteurs, 64 en file, les autres refusés tout de
     * suite ; ceux que l'échéance rattrape aussi. Chacun a sa réponse, entière, 200 ou 503 ; le serveur sert encore après.
     */
    private static void rafale() throws Exception {
        try (Banc b = new Banc(2000)) {
            b.base.lenteur = 900;
            int n = 200;
            List<Reponse> r = foule(n, b::page);
            b.base.lenteur = 0;
            int bonnes = 0;
            int vite = 0;
            int tard = 0;
            long pire = 0;
            List<String> autres = new ArrayList<>();
            for (Reponse x : r) {
                pire = Math.max(pire, x.ms);
                if (x.code == 200) {
                    bonnes++;
                } else if (!x.refus(503)) {
                    autres.add(x.toString());
                } else if (x.ms < 3000) {
                    vite++;
                } else {
                    tard++;
                }
            }
            List<Integer> suite = b.pages(9);
            String j = b.journal();
            ligne(r.size() == n && autres.isEmpty() && bonnes >= 32 && vite >= n - 32 - Serveur.FILE - 40 && vite > 0 && tard > 0
                    && pire < Attentes.DELAI + 5000 && suite.equals(java.util.Collections.nCopies(9, 200))
                    && j.contains("connexion(s) refusee(s) sans etre lues"), "PN11", n + " clients d'un coup, 900 ms la page : "
                    + bonnes + " servis, " + vite + " refuses en moins de 3 s, " + tard + " a leur echeance, autres " + autres
                    + ", la plus longue attente " + pire + " ms ; ensuite " + suite);
        }
    }

    /** PN12 : le serveur s'arrête pendant la foule : chaque client déjà accepté a une réponse, et close() rend la main. */
    private static void arretSousLaFoule() throws Exception {
        try (Banc b = new Banc(2000)) {
            b.base.lenteur = 900;
            long[] ms = {-1};
            Thread arret = new Thread(() -> {
                try {
                    Thread.sleep(700);
                } catch (InterruptedException e) {
                    return;
                }
                long debut = System.nanoTime();
                b.v.close();
                ms[0] = depuis(debut);
            });
            arret.start();
            List<Reponse> r = foule(80, b::page);
            arret.join(40_000);
            Set<String> vues = new TreeSet<>();
            for (Reponse x : r) {
                vues.add(x.code == 200 ? "200" : x.refus(503) ? "503" : x.toString());
            }
            ligne(r.size() == 80 && vues.equals(Set.of("200", "503")) && ms[0] >= 0 && ms[0] < Attentes.DELAI + 5000, "PN12",
                    "un arret pendant que 80 clients attendent : reponses " + vues + ", close() en " + ms[0] + " ms");
        }
    }

    // ------------------------------------------------------------------ les classes seules

    private static void attentes() throws Exception {
        Semaphore s = new Semaphore(1, true);
        Attentes.poser(System.nanoTime() - 1);
        boolean echue = Attentes.echue() && !Attentes.prendre(s) && s.availablePermits() == 1;
        Attentes.poser(System.nanoTime() + 10_000_000_000L);
        boolean prise = !Attentes.echue() && Attentes.prendre(s) && s.availablePermits() == 0;
        Thread.currentThread().interrupt();
        Attentes.poser(System.nanoTime() + 200_000_000L);
        long debut = System.nanoTime();
        boolean refusee = !Attentes.prendre(s);
        long ms = depuis(debut);
        boolean gardee = Thread.interrupted();
        Attentes.oter();
        s.release();
        boolean sans = !Attentes.echue() && Attentes.prendre(s);
        ligne(echue && prise && refusee && ms >= 190 && ms < 1500 && gardee && sans, "AT01", "une echeance passee refuse meme une"
                + " place libre (" + echue + ") ; une place se prend (" + prise + ") ; interrompu, le fil attend son echeance (" + ms
                + " ms) et garde son interruption (" + gardee + ") ; sans echeance, elle se prend (" + sans + ")");
    }

    private static void disjoncteur() throws Exception {
        Attentes.Disjoncteur d = new Attentes.Disjoncteur();
        boolean deux = !d.echec() && !d.echec() && d.tenter() && !d.enPause();
        d.reussite();
        boolean remis = !d.echec() && !d.echec() && !d.enPause();
        boolean ouvre = d.echec() && d.enPause() && !d.tenter() && !d.echec();
        champ(Attentes.Disjoncteur.class, "jusqua").setLong(d, System.nanoTime() - 1);
        AtomicInteger passes = new AtomicInteger();
        List<Thread> fils = new ArrayList<>();
        for (int k = 0; k < 16; k++) {
            Thread t = new Thread(() -> passes.addAndGet(d.tenter() ? 1 : 0));
            t.start();
            fils.add(t);
        }
        for (Thread t : fils) {
            t.join();
        }
        boolean ferme = d.reussite() && !d.enPause() && d.tenter() && !d.reussite();
        ligne(deux && remis && ouvre && passes.get() == 1 && ferme, "AT02", "deux echecs ne coupent rien (" + deux + "), une"
                + " reussite remet a zero (" + remis + "), le troisieme de suite ouvre la pause (" + ouvre + ") ; finie, un seul de"
                + " 16 fils tente (" + passes + ") ; une reussite la leve (" + ferme + ")");
    }

    private static void file() throws Exception {
        Attentes.File<Integer> f = new Attentes.File<>(2);
        boolean bornee = f.deposer(1) && f.deposer(2) && !f.deposer(3) && f.prendre() == 1 && f.deposer(4);
        List<Integer> reste = f.fermer();
        Attentes.File<Integer> g = new Attentes.File<>(2);
        List<Thread> fils = new ArrayList<>();
        for (int k = 0; k < 8; k++) {
            Thread t = new Thread(g::prendre);
            t.setDaemon(true);
            t.start();
            fils.add(t);
        }
        Thread.sleep(100);
        g.fermer();
        int vivants = 0;
        for (Thread t : fils) {
            t.join(2000);
            vivants += t.isAlive() ? 1 : 0;
        }
        ligne(bornee && reste.equals(List.of(2, 4)) && !f.deposer(5) && f.prendre() == null && vivants == 0, "AT03", "une file de"
                + " deux refuse la troisieme, garde l'ordre (" + bornee + ") ; fermee, elle rend ce qui restait " + reste
                + ", refuse, et reveille huit fils sur huit (" + vivants + " dorment encore)");
    }
}
