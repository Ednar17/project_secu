package langage.generation;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Un champ `handle` : un nom public, un pseudo. Deux règles, tenues par la base et par elle seule :
 *
 * - L'ALPHABET : des lettres latines (l'ASCII, et les lettres accentuées ou liées des langues d'Europe rangées plus bas), des
 *   chiffres, et cinq séparateurs (espace, `-`, `_`, `.`, apostrophe droite ou courbe), jamais au début, à la fin, ni deux de
 *   suite. Une lettre d'un autre alphabet, un caractère invisible, un accent posé à part n'y sont pas : rien à comparer.
 * - LA FORME COMPARÉE : dans un `unique (...)`, un champ `handle` se compare par elle. Sans casse, sans accent, sans séparateur ;
 *   une seule lettre pour `i`, `l` et `1`, une seule pour `o` et `0` ; `m` vaut `rn` et `w` vaut `vv` ; `œ`, `æ`, `ß` valent deux
 *   lettres. Deux pseudos de même forme ne coexistent pas. La forme ne sort jamais de l'index : la base garde et rend le pseudo
 *   tel qu'il a été écrit.
 *
 * La table est figée ici, comme celle de CaracteresInterdits : ni la version d'Unicode de la base, ni sa collation, ni celles du
 * JDK n'y changent rien. `m` et `w` s'écrivent en deux lettres, et non l'inverse : `vvv` et `vw` ont alors la même forme, quel que
 * soit l'endroit où l'on coupe.
 */
public final class FormeDuPseudo {

    private FormeDuPseudo() {
    }

    /** Les séparateurs, le premier (`-`) les remplace tous quand on cherche deux séparateurs de suite. */
    static final String SEPARATEURS = "-_. '\u2019";

    /** La lettre gardée, puis tout ce qui s'y ramène. */
    private static final String[] CLASSES = {
        "aA\u00C0\u00C1\u00C2\u00C3\u00C4\u00C5\u00E0\u00E1\u00E2\u00E3\u00E4\u00E5\u0100\u0101\u0102\u0103\u0104\u0105",
        "bB",
        "cC\u00C7\u00E7\u0106\u0107\u0108\u0109\u010A\u010B\u010C\u010D",
        "dD\u00D0\u00F0\u010E\u010F\u0110\u0111",
        "eE\u00C8\u00C9\u00CA\u00CB\u00E8\u00E9\u00EA\u00EB\u0112\u0113\u0114\u0115\u0116\u0117\u0118\u0119\u011A\u011B",
        "fF",
        "gG\u011C\u011D\u011E\u011F\u0120\u0121\u0122\u0123",
        "hH\u0124\u0125\u0126\u0127",
        "jJ\u0134\u0135",
        "kK\u0136\u0137\u0138",
        // i, l et 1 : la majuscule I et la minuscule l se dessinent pareil dans beaucoup de polices.
        "lL1iI\u00CC\u00CD\u00CE\u00CF\u00EC\u00ED\u00EE\u00EF\u0128\u0129\u012A\u012B\u012C\u012D\u012E\u012F\u0130\u0131"
                + "\u0139\u013A\u013B\u013C\u013D\u013E\u0141\u0142",
        "mM",
        "nN\u00D1\u00F1\u0143\u0144\u0145\u0146\u0147\u0148\u014A\u014B",
        "oO0\u00D2\u00D3\u00D4\u00D5\u00D6\u00D8\u00F2\u00F3\u00F4\u00F5\u00F6\u00F8\u014C\u014D\u014E\u014F\u0150\u0151",
        "pP\u00DE\u00FE",
        "qQ",
        "rR\u0154\u0155\u0156\u0157\u0158\u0159",
        "sS\u015A\u015B\u015C\u015D\u015E\u015F\u0160\u0161\u0218\u0219",
        "tT\u0162\u0163\u0164\u0165\u0166\u0167\u021A\u021B",
        "uU\u00D9\u00DA\u00DB\u00DC\u00F9\u00FA\u00FB\u00FC\u0168\u0169\u016A\u016B\u016C\u016D\u016E\u016F\u0170\u0171\u0172"
                + "\u0173",
        "vV",
        "wW\u0174\u0175",
        "xX",
        "yY\u00DD\u00FD\u00FF\u0176\u0177\u0178",
        "zZ\u0179\u017A\u017B\u017C\u017D\u017E",
        "2", "3", "4", "5", "6", "7", "8", "9",
        // Ramenées à une seule écriture, puis à deux lettres (DOUBLES).
        "\u0153\u0152", "\u00E6\u00C6", "\u00DF\u1E9E",
    };

    /** Après les classes, dans cet ordre : ce qui s'écrit en deux lettres. */
    private static final Map<String, String> DOUBLES = new LinkedHashMap<>();

    static {
        DOUBLES.put("\u0153", "oe");
        DOUBLES.put("\u00E6", "ae");
        DOUBLES.put("\u00DF", "ss");
        DOUBLES.put("m", "rn");
        DOUBLES.put("w", "vv");
    }

    /** Tous les caractères admis, séparateurs compris. */
    static String alphabet() {
        return String.join("", CLASSES) + SEPARATEURS;
    }

    /** Ce qui s'ajoute au CHECK de la colonne ; `colonne` est déjà un identifiant SQL. */
    static String verification(String colonne) {
        String s = litteral(SEPARATEURS);
        String f = "pg_catalog.";
        return f + "translate(" + colonne + ", " + litteral(alphabet()) + ", '') = '' AND " + f + "strpos(" + s + ", " + f + "left("
                + colonne + ", 1)) = 0 AND " + f + "strpos(" + s + ", " + f + "right(" + colonne + ", 1)) = 0 AND " + f + "strpos("
                + f + "translate(" + colonne + ", " + s + ", '" + "-".repeat(SEPARATEURS.length()) + "'), '--') = 0";
    }

    /** La forme comparée, en SQL : des fonctions IMMUTABLE qui ne dépendent d'aucune collation. */
    static String formeSql(String colonne) {
        StringBuilder de = new StringBuilder();
        StringBuilder vers = new StringBuilder();
        for (String c : CLASSES) {
            for (int k = 1; k < c.length(); k++) {
                de.append(c.charAt(k));
                vers.append(c.charAt(0));
            }
        }
        // Sans caractère en face, translate retire : les séparateurs viennent en dernier.
        String sql = "pg_catalog.translate(" + colonne + ", " + litteral(de + SEPARATEURS) + ", " + litteral(vers.toString()) + ")";
        for (Map.Entry<String, String> d : DOUBLES.entrySet()) {
            sql = "pg_catalog.replace(" + sql + ", " + litteral(d.getKey()) + ", " + litteral(d.getValue()) + ")";
        }
        return sql;
    }

    /** La même forme en Java, pour les essais : la base seule décide. Null si le pseudo est hors de l'alphabet. */
    public static String forme(String pseudo) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < pseudo.length(); k++) {
            char x = pseudo.charAt(k);
            if (SEPARATEURS.indexOf(x) >= 0) {
                continue;
            }
            String classe = null;
            for (String c : CLASSES) {
                if (c.indexOf(x) >= 0) {
                    classe = c;
                }
            }
            if (classe == null) {
                return null;
            }
            String l = classe.substring(0, 1);
            sb.append(DOUBLES.getOrDefault(l, l));
        }
        return sb.toString();
    }

    /**
     * Un littéral SQL en ASCII pur, `U&'...'` dès qu'un caractère n'en est pas : l'encodage du client qui joue schema.sql ne peut
     * pas le changer. Une base qui n'a pas le caractère, ou `standard_conforming_strings` à off, refuse l'installation.
     */
    private static String litteral(String s) {
        StringBuilder sb = new StringBuilder();
        boolean ascii = true;
        for (int k = 0; k < s.length(); k++) {
            char x = s.charAt(k);
            if (x == '\\') {
                throw new IllegalStateException("barre oblique inverse dans la table des pseudos");
            }
            if (x >= 0x7F) {
                ascii = false;
                sb.append(String.format("\\%04X", (int) x));
            } else {
                sb.append(x == '\'' ? "''" : String.valueOf(x));
            }
        }
        return (ascii ? "'" : "U&'") + sb + "'";
    }
}
