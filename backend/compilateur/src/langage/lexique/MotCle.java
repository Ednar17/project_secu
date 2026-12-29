package langage.lexique;

import java.util.HashMap;
import java.util.Map;

/**
 * LA table des mots-clés : c'est le seul endroit où leur orthographe est écrite.
 * Passer au français (ou à autre chose) se fait en changeant les chaînes ci-dessous.
 *
 * Les mots-clés sont réservés : aucun ne peut servir de nom de table, de type ou de champ.
 */
public enum MotCle {

    TABLE("table"),
    TYPE("type"),
    EXTEND("extend"),
    ACCESS("access"),
    READ("read"),
    WRITE("write"),
    DELETE("delete"),
    WHEN("when"),
    OR("or"),
    AND("and"),
    NOT("not"),
    EXISTS("exists"),
    ME("me"),
    THIS("this"),
    NEVER("never"),
    ALWAYS("always"),
    TRUE("true"),
    FALSE("false"),
    PERSONAL("personal"),
    CONNECTED("connected"),
    ROUTE("route"),
    RETURN("return"),
    /** le bloc `badge { ... }`, qui ne donne que des paramètres. */
    BADGE("badge"),
    /**
     *  Unisson : `unique (a, b)` dans une table, et un champ `Int` que la base remplit elle-même (`posee: Int now`).
     */
    UNIQUE("unique"),
    NOW("now"),
    /**
     *  un champ `Text` qui porte un nom public (`pseudo: Pseudo handle`) : alphabet restreint, comparé sans casse ni
     *  sosie.
     */
    HANDLE("handle"),
    /**
     *  un champ `Int` où la base exige l'heure de la dernière modification (`modifiee: Int changed`) ; 0 : jamais.
     */
    CHANGED("changed"),

    // --- Réservés pour les étapes suivantes ---
    PAGE("page", true),
    USE("use", true),
    GUARD("guard", true),
    GUARDIAN("guardian", true),
    UNSAFE("unsafe", true),
    LIMITS("limits", true);

    /** Le mot tel qu'il s'écrit dans un source. */
    public final String texte;

    /** Vrai si le mot est réservé pour une étape suivante. */
    public final boolean futur;

    MotCle(String texte) {
        this(texte, false);
    }

    MotCle(String texte, boolean futur) {
        this.texte = texte;
        this.futur = futur;
    }

    private static final Map<String, MotCle> PAR_TEXTE = new HashMap<>();

    static {
        for (MotCle m : values()) {
            if (PAR_TEXTE.put(m.texte, m) != null) {
                throw new IllegalStateException("mot-clé écrit deux fois : " + m.texte);
            }
        }
    }

    /** Le mot-clé qui s'écrit ainsi (la casse compte), ou null. */
    public static MotCle chercher(String texte) {
        return PAR_TEXTE.get(texte);
    }

    /**
     * Le mot-clé d'aujourd'hui dont ce nom ne diffère que par les majuscules (`Always`, `Me`), ou null. Un tel nom se
     * lirait comme le mot-clé : il est refusé.
     */
    public static MotCle sosie(String nom) {
        MotCle m = PAR_TEXTE.get(nom.toLowerCase(java.util.Locale.ROOT));
        return m != null && !m.futur && !m.texte.equals(nom) ? m : null;
    }
}
