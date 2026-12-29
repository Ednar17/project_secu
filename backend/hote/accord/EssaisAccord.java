import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

import langage.Compilateur;
import langage.Resultat;
import langage.diagnostic.Diagnostic;

/**
 * Les autres suites jouent des modules choisis à la main ; celle-ci en tire PROGRAMMES, valides par construction,
 * à graine fixe (un échec se rejoue à l'identique, et son source est rangé dans le dossier de travail), et vérifie :
 *
 *  - AC01 : le compilateur n'en refuse aucun, sauf pour une borne (codes B...) : pas de refus d'un programme juste ;
 *  - AC02 : tout module qu'il écrit, l'hôte le charge (Hote.charger) : leurs plafonds, écrits deux fois,
 *    s'accordent ;
 *  - AC04 : la même chose par l'export HTTP (requête brute en entrée, JSON en sortie), pour les modules `--http` ;
 *  - AC05 : l'essai lui-même : chaque issue de l'oracle a été rencontrée assez souvent, et chaque sorte de route tirée ;
 *    sans cette ligne, un générateur devenu pauvre laisserait les quatre autres réussir sans rien prouver.
 *
 * AC06 est dans hote\base\base.ps1, qui a une base : il y installe, chacun dans une transaction annulée, les schema.sql
 * que `--schemas` écrit ici (les noms tirés sont souvent des mots du SQL).
 *
 * Il ne dépend que du compilateur (out\), de l'hôte et des deux jar d'Endive ; ni base, ni réseau.
 *
 * Usage : java -cp &lt;classes&gt; EssaisAccord &lt;dossier de travail&gt; [graine] [programmes]
 * java -cp &lt;classes&gt; EssaisAccord --schemas &lt;dossier&gt; &lt;nombre&gt; &lt;role&gt;
 * Code de retour : 0 si aucune ligne n'est ECHOUE, 1 sinon, 2 si les essais ne peuvent pas tourner.
 */
public final class EssaisAccord {

    private EssaisAccord() {
    }

    private static final long GRAINE = 20261222L;
    private static final int PROGRAMMES = 200;
    /** Appels de chaque route qui calcule : le premier avec des arguments admis, les autres une fois sur trois fautifs. */
    private static final int APPELS_PAR_ROUTE = 5;
    private static final BigInteger PETIT = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger GRAND = BigInteger.valueOf(Long.MAX_VALUE);
    /** Le plus grand littéral du langage : 18 chiffres. */
    private static final long LITTERAL_MAX = 999_999_999_999_999_999L;

    private static int reussis;
    private static int echoues;

    private static void ligne(boolean ok, String id, String texte) {
        if (ok) {
            reussis++;
        } else {
            echoues++;
        }
        System.out.println(String.format("%-7s %-5s [accord] %s", ok ? "REUSSI" : "ECHOUE", id, Hote.texte(texte)));
    }

    // ------------------------------------------------------------------ l'arbre d'un calcul, et son oracle

    /** Le calcul dépasse les 64 bits, ou son résultat sort des bornes : l'appel doit s'arrêter. */
    private static final class Arret extends Exception {
        private static final long serialVersionUID = 1L;

        Arret(String quoi) {
            super(quoi, null, false, false);
        }
    }

    /** Une expression : un littéral, un paramètre, ou deux expressions et un `+` ou un `-`. */
    private record Expr(char genre, long valeur, int parametre, Expr gauche, Expr droite) {

        String ecrite(List<Param> params) {
            if (genre == 'n') {
                return String.valueOf(valeur);
            }
            if (genre == 'p') {
                return params.get(parametre).nom();
            }
            // `+` et `-` se lisent de gauche à droite : seule une opération à droite a besoin de ses parenthèses.
            String d = droite.ecrite(params);
            return gauche.ecrite(params) + " " + genre + " " + (droite.gauche() == null ? d : "(" + d + ")");
        }

        BigInteger evaluer(List<Object> arguments) throws Arret {
            if (genre == 'n') {
                return BigInteger.valueOf(valeur);
            }
            if (genre == 'p') {
                return BigInteger.valueOf((Long) arguments.get(parametre));
            }
            BigInteger a = gauche.evaluer(arguments);
            BigInteger b = droite.evaluer(arguments);
            BigInteger r = genre == '+' ? a.add(b) : a.subtract(b);
            if (r.compareTo(PETIT) < 0 || r.compareTo(GRAND) > 0) {
                throw new Arret("depassement");
            }
            return r;
        }
    }

    /** Un paramètre : genre I, B ou T ; ses bornes (un `Int` nu : tout un i64). */
    private record Param(String nom, char genre, boolean borne, long min, long max) {
        String type() {
            return genre == 'B' ? "Bool" : (genre == 'I' ? "Int" : "Text") + (borne ? "<" + min + ".." + max + ">" : "");
        }
    }

    /** Une route qui calcule : `gauche` seule, `gauche comparaison droite`, ou un paramètre rendu tel quel (rendu). */
    private record Route(String chemin, List<Param> params, Expr gauche, String comparaison, Expr droite, int rendu,
            String resultat, boolean borne, long min, long max) {
        String ecrite() {
            List<String> p = new ArrayList<>();
            for (Param x : params) {
                p.add(x.nom() + ": " + x.type());
            }
            String corps = rendu >= 0 ? params.get(rendu).nom() : gauche.ecrite(params)
                    + (comparaison == null ? "" : " " + comparaison + " " + droite.ecrite(params));
            return "route GET " + chemin + " " + (p.isEmpty() ? "" : "(" + String.join(", ", p) + ") ") + "-> " + resultat
                    + " { return " + corps + " }\n";
        }

        /** Ce que la route doit rendre pour des arguments que le sas admet : un Long, un Boolean ou des octets. */
        Object attendu(List<Object> arguments) throws Arret {
            if (rendu >= 0) {
                Object v = arguments.get(rendu);
                return params.get(rendu).genre() == 'B' ? (Object) ((Long) v == 1) : v;
            }
            BigInteger g = gauche.evaluer(arguments);
            if (comparaison == null) {
                if (borne && (g.compareTo(BigInteger.valueOf(min)) < 0 || g.compareTo(BigInteger.valueOf(max)) > 0)) {
                    throw new Arret("bornes");
                }
                return g.longValueExact();
            }
            int c = g.compareTo(droite.evaluer(arguments));
            switch (comparaison) {
                case "<":
                    return c < 0;
                case "<=":
                    return c <= 0;
                case ">":
                    return c > 0;
                case ">=":
                    return c >= 0;
                case "==":
                    return c == 0;
                default:
                    return c != 0;
            }
        }
    }

    // ------------------------------------------------------------------ le tirage d'un programme

    /** Des noms permis au langage, mais mots du SQL, de l'hôte ou du module, à tirer de temps en temps. */
    private static final String[] NOMS = {"select", "from", "where", "null", "user_", "order", "public", "grant", "text",
        "uuid", "app", "json", "http", "reserver", "memoire", "libre", "refuser", "hote", "all", "create", "per", "minute",
        "login", "secret", "session", "idle", "attempts", "x1", "_"};

    private static String nom(Random r, Set<String> pris, String base) {
        while (true) {
            int t = r.nextInt(8);
            String n = t == 0 ? base + "_".repeat(1 + r.nextInt(3)) + r.nextInt(50)
                    : t == 1 ? base + "x".repeat(63 - base.length())
                    : t == 2 ? NOMS[r.nextInt(NOMS.length)] : base + r.nextInt(1000);
            if (pris.add(n.toLowerCase(Locale.ROOT))) {
                return n;
            }
        }
    }

    private static long litteral(Random r) {
        int t = r.nextInt(6);
        return t == 0 ? LITTERAL_MAX : t == 1 ? 0 : r.nextInt(100_000);
    }

    /** Un calcul d'au plus `reste[0]` opérations, sur les paramètres `Int` de la route. */
    private static Expr calcul(Random r, List<Integer> entiers, int[] reste, int profondeur) {
        Expr e = terme(r, entiers, reste, profondeur);
        for (int n = r.nextInt(profondeur > 3 ? 2 : 4); n > 0 && reste[0] > 0; n--) {
            reste[0]--;
            char op = r.nextBoolean() ? '+' : '-';
            e = new Expr(op, 0, -1, e, terme(r, entiers, reste, profondeur));
        }
        return e;
    }

    private static Expr terme(Random r, List<Integer> entiers, int[] reste, int profondeur) {
        int t = r.nextInt(5);
        if (t == 0 && profondeur < 20 && reste[0] > 0) {
            return calcul(r, entiers, reste, profondeur + 1);
        }
        if (t <= 1 || entiers.isEmpty()) {
            return new Expr('n', litteral(r), -1, null, null);
        }
        return new Expr('p', 0, entiers.get(r.nextInt(entiers.size())), null, null);
    }

    private static Param entier(Random r, String nom) {
        if (r.nextInt(3) == 0) {
            return new Param(nom, 'I', false, Long.MIN_VALUE, Long.MAX_VALUE);
        }
        long a = r.nextInt(4) == 0 ? -LITTERAL_MAX : r.nextInt(2000) - 1000;
        long b = r.nextInt(4) == 0 ? LITTERAL_MAX : a + r.nextInt(3000);
        return new Param(nom, 'I', true, a, b);
    }

    private static Param texte(Random r, String nom) {
        long a = r.nextInt(3);
        return new Param(nom, 'T', true, a, a + (r.nextInt(8) == 0 ? r.nextInt(20_000) : r.nextInt(300)));
    }

    private static Route route(Random r, int numero, Set<String> tables) {
        Set<String> pris = new HashSet<>(tables);
        List<Param> params = new ArrayList<>();
        List<Integer> entiers = new ArrayList<>();
        List<Integer> autres = new ArrayList<>();
        for (int n = r.nextInt(r.nextInt(15) == 0 ? 60 : 5); n > 0; n--) {
            String nom = nom(r, pris, "a");
            int t = r.nextInt(5);
            params.add(t == 0 ? new Param(nom, 'B', false, 0, 1) : t == 1 ? texte(r, nom) : entier(r, nom));
            (t <= 1 ? autres : entiers).add(params.size() - 1);
        }
        String chemin = "/r" + numero + (r.nextInt(5) == 0 ? "/" + "a-b_".repeat(r.nextInt(20)) + "z" : "");
        if (!autres.isEmpty() && r.nextInt(3) == 0) {
            int k = autres.get(r.nextInt(autres.size()));
            Param p = params.get(k);
            String type = p.genre() == 'T' && r.nextBoolean() ? "Text" : p.type();
            return new Route(chemin, params, null, null, null, k, type, false, 0, 0);
        }
        int[] reste = {r.nextInt(10) == 0 ? 90 : 8};
        Expr g = calcul(r, entiers, reste, 0);
        if (r.nextInt(3) == 0) {
            String c = new String[] {"<", "<=", ">", ">=", "==", "!="}[r.nextInt(6)];
            // Une fois sur trois, deux côtés égaux : sinon `==`, `<=` et `>=` ne verraient presque jamais l'égalité.
            Expr d = r.nextInt(3) == 0 ? g : calcul(r, entiers, reste, 0);
            return new Route(chemin, params, g, c, d, -1, "Bool", false, 0, 0);
        }
        Param borne = entier(r, "resultat");
        return new Route(chemin, params, g, null, null, -1, borne.type(), borne.borne(), borne.min(), borne.max());
    }

    private record Programme(String source, List<Route> calculs, Map<String, Integer> sortes) {
    }

    /** Un programme valide : des tables et leurs routes (lecture, création, suppression), un badge, des calculs. */
    private static Programme programme(Random r) {
        List<String> blocs = new ArrayList<>();
        Map<String, Integer> sortes = new TreeMap<>();
        Set<String> tables = new HashSet<>(List.of("user"));
        boolean avecTables = r.nextInt(4) != 0;
        if (avecTables) {
            boolean badge = r.nextBoolean();
            blocs.add("table User {\n  id: Id\n  email: Email personal\n  password: Secret<Text<" + Math.max(badge ? 15 : 1, 1 + r.nextInt(12)) + ".."
                    + Math.max(15, 12 + r.nextInt(189)) + ">>\n" + (badge ? "" : "  nick: Text<0..9>\n") + "  access read when id == me\n"
                    + "  access write when id == me\n  access delete when never\n}\n");
            if (badge) {
                sortes.merge("badge", 1, Integer::sum);
                blocs.add("badge { table: User login: email secret: password session: " + (1 + r.nextInt(24)) + " h idle: "
                        + (1 + r.nextInt(60)) + " min attempts: " + (1 + r.nextInt(20)) + " per "
                        + (r.nextBoolean() ? "minute" : "hour") + " }\n");
            }
            List<String> noms = new ArrayList<>();
            // Tous les noms de tables d'abord : un paramètre ne peut pas porter celui d'une table, même déclarée après.
            for (int n = 1 + r.nextInt(r.nextInt(10) == 0 ? 15 : 4); n > 0; n--) {
                noms.add(nom(r, tables, "Tab"));
            }
            for (int k = 0; k < noms.size(); k++) {
                table(r, noms.get(k), noms.subList(0, k), tables, badge, blocs, sortes);
            }
        }
        List<Route> calculs = new ArrayList<>();
        for (int n = r.nextInt(r.nextInt(12) == 0 ? 40 : 5) + (avecTables ? 0 : 1); n > 0; n--) {
            Route x = route(r, calculs.size(), tables);
            calculs.add(x);
            blocs.add(x.ecrite());
        }
        Collections.shuffle(blocs, r);
        return new Programme(String.join(r.nextBoolean() ? "\n" : " ", blocs), calculs, sortes);
    }

    private static void table(Random r, String t, List<String> avant, Set<String> tables, boolean badge, List<String> blocs,
            Map<String, Integer> sortes) {
        Set<String> pris = new HashSet<>();
        String cle = nom(r, pris, "id");
        String proprietaire = nom(r, pris, "owner");
        List<String[]> champs = new ArrayList<>();
        champs.add(new String[] {proprietaire, "Ref<User>"});
        for (int n = r.nextInt(r.nextInt(15) == 0 ? 60 : 6); n > 0; n--) {
            String c = nom(r, pris, "c");
            int g = r.nextInt(6);
            champs.add(new String[] {c, g == 0 ? "Bool" : g <= 2 ? entier(r, c).type() : g == 3 && !avant.isEmpty()
                    ? "Ref<" + avant.get(r.nextInt(avant.size())) + ">" : "Text<" + r.nextInt(3) + ".." + (3 + r.nextInt(300))
                    + ">"});
        }
        String moi = proprietaire + " == me";
        List<String> regles = new ArrayList<>(List.of("read when " + (r.nextInt(4) == 0 ? "always" : moi), "write when " + moi,
                "delete when " + (r.nextInt(4) == 0 ? "never" : moi)));
        Collections.shuffle(regles, r);
        StringBuilder sb = new StringBuilder("table " + t + " {\n  " + cle + ": Id\n");
        for (String[] c : champs) {
            sb.append("  ").append(c[0]).append(": ").append(c[1]).append('\n');
        }
        for (String x : regles) {
            sb.append("  access ").append(x).append('\n');
        }
        blocs.add(sb.append("}\n").toString());
        String debut = " /t" + avant.size() + " connected ";
        if (r.nextInt(2) == 0) {
            sortes.merge("lecture", 1, Integer::sum);
            blocs.add("route GET" + debut + "-> List<" + t + "> { return " + t + ".all() }\n");
        }
        if (r.nextInt(2) == 0) {
            sortes.merge("creation", 1, Integer::sum);
            Set<String> p = new HashSet<>(tables);
            List<String> params = new ArrayList<>();
            List<String> valeurs = new ArrayList<>();
            for (String[] c : champs) {
                if (c[1].equals("Ref<User>") && r.nextInt(3) != 0) {
                    valeurs.add(c[0] + ": me");
                    continue;
                }
                String n = nom(r, p, "p");
                params.add(n + ": " + c[1]);
                valeurs.add(c[0] + ": " + n);
            }
            blocs.add("route POST" + debut + (params.isEmpty() ? "" : "(" + String.join(", ", params) + ") ") + "-> Ref<" + t
                    + "> { return " + t + ".create { " + String.join(", ", valeurs) + " } }\n");
        }
        if (r.nextInt(2) == 0) {
            sortes.merge("suppression", 1, Integer::sum);
            String n = nom(r, new HashSet<>(tables), "cle");
            blocs.add("route DELETE" + (badge ? debut.replace(" connected", "/:" + n + " connected") : debut) + "(" + n
                    + ": Ref<" + t + ">) -> Ref<" + t + "> { return " + t + ".delete(" + n + ") }\n");
        }
    }

    // ------------------------------------------------------------------ les arguments, et leur refus attendu

    /** Des arguments, et le motif du refus attendu du sas (0 : tous admis) : une seule faute au plus par appel. */
    private record Donnees(List<Object> arguments, int motif, boolean parHttp) {
    }

    private static Donnees donnees(Random r, List<Param> params, boolean fautif) {
        List<Object> a = new ArrayList<>();
        for (Param p : params) {
            a.add(admis(r, p));
        }
        if (!fautif || params.isEmpty()) {
            return new Donnees(a, 0, true);
        }
        int k = r.nextInt(params.size());
        Param p = params.get(k);
        if (p.genre() == 'B') {
            // Ni 0 ni 1 : un nombre pour le banc ; l'export HTTP ne lit que `true` et `false` (motif 11, TestsHttp, HT).
            a.set(k, (long) (2 + r.nextInt(1000)));
            return new Donnees(a, 2, false);
        }
        if (p.genre() == 'I') {
            if (!p.borne()) {
                return new Donnees(a, 0, true);
            }
            a.set(k, r.nextBoolean() ? p.min() - 1 - r.nextInt(3) : p.max() + 1 + r.nextInt(3));
            return new Donnees(a, 1, true);
        }
        byte[] t = (byte[]) a.get(k);
        int genre = r.nextInt(4);
        if (genre == 0 && p.min() > 0) {
            a.set(k, new byte[0]);
            return new Donnees(a, 5, true);
        }
        if (genre >= 2 && t.length > 0) {
            // Un NUL, ou un octet qu'aucune suite UTF-8 ne contient : la place du premier caractère, le reste intact.
            byte[] m = t.clone();
            m[0] = genre == 2 ? 0 : (byte) 0xFF;
            if (t[0] < 0) {
                return new Donnees(a, 0, true);
            }
            a.set(k, m);
            return new Donnees(a, genre == 2 ? 4 : 3, true);
        }
        byte[] long1 = new byte[(int) p.max() + 1];
        Arrays.fill(long1, (byte) 'z');
        a.set(k, long1);
        return new Donnees(a, 5, true);
    }

    private static final String[] CARACTERES = {"a", "Z", "0", " ", "\"", "\\", "%", "&", "=", "+", "/", "\u0001", "\n",
        "\u001f", "\u007f", "\u00e9", "\u20ac", "\ud83d\ude00"};

    private static Object admis(Random r, Param p) {
        if (p.genre() == 'B') {
            return (long) r.nextInt(2);
        }
        if (p.genre() == 'I') {
            int t = r.nextInt(5);
            if (t == 0) {
                return p.min();
            }
            if (t == 1) {
                return p.max();
            }
            long petit = r.nextInt(2000) - 1000;
            return t == 2 && petit >= p.min() && petit <= p.max() ? (Long) petit
                    : (Long) (p.borne() ? p.min() + Math.floorMod(r.nextLong(), p.max() - p.min() + 1) : r.nextLong());
        }
        long n = r.nextInt(4) == 0 ? p.min() : p.min() + r.nextInt((int) Math.min(p.max() - p.min(), 200) + 1);
        if (p.max() <= 200 && r.nextInt(4) == 0) {
            n = p.max();
        }
        StringBuilder sb = new StringBuilder();
        for (long k = 0; k < n; k++) {
            sb.append(CARACTERES[r.nextInt(CARACTERES.length)]);
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** La requête HTTP de ces arguments : les paires dans un ordre tiré au hasard, chaque octet hors de `a-z0-9` en `%XX`. */
    private static byte[] requete(Random r, List<Param> params, List<Object> arguments) {
        List<String> paires = new ArrayList<>();
        for (int k = 0; k < params.size(); k++) {
            Param p = params.get(k);
            Object v = arguments.get(k);
            StringBuilder sb = new StringBuilder(p.nom()).append('=');
            if (p.genre() == 'B') {
                sb.append((Long) v == 1);
            } else if (p.genre() == 'I') {
                sb.append(v);
            } else {
                for (byte b : (byte[]) v) {
                    if (b >= '0' && b <= '9' || b >= 'a' && b <= 'z') {
                        sb.append((char) b);
                    } else {
                        sb.append(String.format("%%%02X", b & 0xFF));
                    }
                }
            }
            paires.add(sb.toString());
        }
        Collections.shuffle(paires, r);
        return String.join("&", paires).getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] json(Object v) {
        if (!(v instanceof byte[])) {
            return String.valueOf(v).getBytes(StandardCharsets.US_ASCII);
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write('"');
        for (byte b : (byte[]) v) {
            if (b == '"' || b == '\\') {
                o.write('\\');
                o.write(b);
            } else if (b >= 0 && b < 0x20) {
                o.writeBytes(String.format("\\u%04x", (int) b).getBytes(StandardCharsets.US_ASCII));
            } else {
                o.write(b);
            }
        }
        o.write('"');
        return o.toByteArray();
    }

    // ------------------------------------------------------------------ l'essai

    /** Les écarts d'une ligne : leur nombre, et les premiers, en clair. */
    private static final class Ecarts {
        int nombre;
        final List<String> premiers = new ArrayList<>();

        void noter(String quoi) {
            nombre++;
            if (premiers.size() < 3) {
                premiers.add(quoi.length() > 500 ? quoi.substring(0, 500) + "..." : quoi);
            }
        }

        String dire() {
            return nombre == 0 ? "aucun ecart" : nombre + " ecart(s) : " + String.join(" | ", premiers);
        }
    }

    // ------------------------------------------------------------------ AC06

    /** AC06 : `nombre` schema.sql de programmes tirés (graine GRAINE + 2), s-000.sql et la suite, dans `dossier`. */
    private static void schemas(Path dossier, int nombre, String role) throws IOException {
        Random r = new Random(GRAINE + 2);
        int faits = 0;
        while (faits < nombre) {
            Programme p = programme(r);
            Resultat x = Compilateur.compilerOctets("schema.lg", p.source().getBytes(StandardCharsets.UTF_8), role, false);
            if (x.reussie() && x.schemaSql() != null) {
                Files.writeString(dossier.resolve(String.format("s-%03d.sql", faits)), x.schemaSql(), StandardCharsets.UTF_8);
                Files.writeString(dossier.resolve(String.format("s-%03d.lg", faits)), p.source(), StandardCharsets.UTF_8);
                faits++;
            }
        }
        System.out.println(faits + " schemas de programmes tires, dans " + dossier);
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 4 && args[0].equals("--schemas") && Files.isDirectory(Path.of(args[1]))) {
            schemas(Path.of(args[1]), Integer.parseInt(args[2]), args[3]);
            return;
        }
        if (args.length < 1 || args.length > 3 || !Files.isDirectory(Path.of(args[0]))) {
            System.out.println("ECHEC : il faut le dossier de travail (puis, au choix, une graine et un nombre de programmes).");
            System.exit(2);
        }
        Path travail = Path.of(args[0]).toAbsolutePath().normalize();
        long graine = args.length > 1 ? Long.parseLong(args[1]) : GRAINE;
        int programmes = args.length > 2 ? Integer.parseInt(args[2]) : PROGRAMMES;
        System.out.println("Accord du compilateur et de l'hote : " + programmes + " programmes, graine " + graine);
        long debut = System.nanoTime();
        Random r = new Random(graine);
        Ecarts refuses = new Ecarts();
        Ecarts charges = new Ecarts();
        Ecarts calculs = new Ecarts();
        Ecarts http = new Ecarts();
        Map<String, Integer> vus = new TreeMap<>();
        int modules = 0;
        int appels = 0;
        int appelsHttp = 0;
        Path dossier = travail.resolve("module");
        for (int k = 0; k < programmes; k++) {
            Programme p = programme(r);
            boolean avecHttp = r.nextInt(3) != 0;
            int avant = refuses.nombre + charges.nombre + calculs.nombre + http.nombre;
            Resultat x = Compilateur.compilerOctets("accord.lg", p.source().getBytes(StandardCharsets.UTF_8), "app_role",
                    avecHttp);
            if (!x.reussie()) {
                Diagnostic d = x.erreurs().get(0);
                vus.merge("borne du compilateur", 1, Integer::sum);
                if (!d.code().startsWith("B")) {
                    refuses.noter("programme " + k + " : " + d);
                }
            } else if (x.moduleWasm() != null) {
                Hote h = null;
                try {
                    ecrire(dossier, x);
                    h = Hote.charger(dossier, Hote.Options.parDefaut());
                    modules++;
                    p.sortes().forEach((s, n) -> vus.merge(s, n, Integer::sum));
                } catch (Hote.Refuse e) {
                    charges.noter("programme " + k + " : " + e.getMessage());
                }
                for (Route t : h == null ? List.<Route>of() : p.calculs()) {
                    for (int n = 0; n < APPELS_PAR_ROUTE; n++) {
                        Donnees d = donnees(r, t.params(), n > 0 && r.nextInt(3) == 0);
                        Object attendu = null;
                        String genre = d.motif() == 0 ? "rend" : "refus";
                        try {
                            attendu = d.motif() == 0 ? t.attendu(d.arguments()) : null;
                            vus.merge(d.motif() == 0 ? "rend" : "refus " + d.motif(), 1, Integer::sum);
                        } catch (Arret e) {
                            genre = "piege";
                            vus.merge("arret, " + e.getMessage(), 1, Integer::sum);
                        }
                        String quoi = "programme " + k + ", GET " + t.chemin() + ", appel " + n;
                        appels++;
                        List<Hote.Valeur> valeurs = new ArrayList<>();
                        for (Object v : d.arguments()) {
                            valeurs.add(v instanceof byte[] ? Hote.Valeur.t((byte[]) v) : Hote.Valeur.n((Long) v));
                        }
                        Hote.Issue i = h.appeler("GET " + t.chemin(), valeurs);
                        if (!conforme(i, genre, d.motif(), attendu, false)) {
                            calculs.noter(quoi + " : " + i.dire() + " ; l'oracle dit " + genre + " " + d.motif() + " "
                                    + montrer(attendu));
                        }
                        byte[] q = requete(r, t.params(), d.arguments());
                        if (avecHttp && d.parHttp() && q.length <= Hote.OCTETS_D_UNE_REQUETE) {
                            appelsHttp++;
                            Hote.Issue j = h.appelerEnHttp("GET " + t.chemin(), q);
                            if (!conforme(j, genre, d.motif(), attendu, true)) {
                                http.noter(quoi + " : " + j.dire() + " ; l'oracle dit " + genre + " " + d.motif() + " "
                                        + montrer(attendu));
                            }
                        }
                    }
                }
            }
            if (refuses.nombre + charges.nombre + calculs.nombre + http.nombre > avant) {
                Files.writeString(travail.resolve("ecart-" + k + ".lg"), p.source(), StandardCharsets.UTF_8);
            }
        }
        long ms = (System.nanoTime() - debut) / 1_000_000;
        ligne(refuses.nombre == 0, "AC01", "aucun programme juste n'est refuse, sauf pour une borne du compilateur (codes B) : "
                + refuses.dire());
        ligne(charges.nombre == 0 && modules > 0, "AC02", modules + " modules ecrits par le compilateur, tous charges par"
                + " l'hote : " + charges.dire());
        ligne(calculs.nombre == 0 && appels > 0, "AC03", appels + " appels, chacun compare a l'oracle : " + calculs.dire());
        ligne(http.nombre == 0 && appelsHttp > 0, "AC04", appelsHttp + " appels par l'export HTTP, chacun compare a"
                + " l'oracle : " + http.dire());
        List<String> pauvres = new ArrayList<>();
        // Ce que le tirage doit au moins avoir joué, pour PROGRAMMES programmes : bien moins que ce qu'il donne.
        String[] exiges = {"rend", "arret, depassement", "arret, bornes", "refus 1", "refus 2", "refus 3", "refus 4", "refus 5",
            "lecture", "creation", "suppression", "badge"};
        for (String e : exiges) {
            if (vus.getOrDefault(e, 0) * (long) PROGRAMMES < 10L * programmes) {
                pauvres.add(e);
            }
        }
        ligne(pauvres.isEmpty() && modules * 10L >= programmes * 7L, "AC05", "l'essai exerce chaque issue et chaque sorte de"
                + " route" + (pauvres.isEmpty() ? "" : ", SAUF " + pauvres) + " : " + vus);
        System.out.println();
        System.out.println("Accord : " + reussis + " REUSSI, " + echoues + " ECHOUE, 0 NON VERIFIE, en " + ms + " ms.");
        System.exit(echoues == 0 ? 0 : 1);
    }

    private static String montrer(Object v) {
        return v instanceof byte[] ? Hote.montrer((byte[]) v) : String.valueOf(v);
    }

    /** Ce que l'hôte dit d'un `unreachable` atteint (Endive 1.3.1, Hote.simple). */
    private static final String UNREACHABLE = "TrapException : Trapped on unreachable instruction";

    /** Vrai si l'issue est celle de l'oracle : son genre, le motif d'un refus, la valeur rendue octet pour octet. */
    private static boolean conforme(Hote.Issue i, String genre, int motif, Object attendu, boolean enJson) {
        if (!i.genre().equals(genre)) {
            return false;
        }
        if (genre.equals("refus")) {
            return i.motif() == motif;
        }
        if (genre.equals("piege")) {
            // un arrêt voulu est un `unreachable`, jamais un autre piège (un accès hors de la mémoire). Lequel des contrôles l'a
            // voulu, l'hôte ne le sait pas : la même instruction pour tous.
            return UNREACHABLE.equals(i.detail());
        }
        if (enJson) {
            return Arrays.equals(i.octets(), json(attendu));
        }
        if (attendu instanceof byte[]) {
            return Arrays.equals(i.octets(), (byte[]) attendu);
        }
        long v = attendu instanceof Boolean ? ((Boolean) attendu ? 1 : 0) : (Long) attendu;
        return i.octets() == null && i.valeurs().length == 1 && i.valeurs()[0] == v;
    }

    /** Le dossier que le compilateur écrit : le module, le manifeste, le schéma s'il y en a un, et rien d'autre. */
    private static void ecrire(Path dossier, Resultat x) throws IOException {
        Files.createDirectories(dossier);
        Files.write(dossier.resolve(Hote.NOM_DU_MODULE), x.moduleWasm());
        Files.writeString(dossier.resolve(Hote.NOM_DU_MANIFESTE), x.manifeste(), StandardCharsets.UTF_8);
        if (x.schemaSql() == null) {
            Files.deleteIfExists(dossier.resolve(Hote.NOM_DU_SCHEMA));
        } else {
            Files.writeString(dossier.resolve(Hote.NOM_DU_SCHEMA), x.schemaSql(), StandardCharsets.UTF_8);
        }
    }
}
