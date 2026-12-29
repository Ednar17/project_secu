package langage.diagnostic;

/**
 * LA fonction d'échappement pour tout texte venu du source (ou du nom du fichier)
 * et recopié vers le terminal ou vers le rapport Markdown.
 *
 * Elle ne laisse passer que des caractères inertes dans les deux mondes :
 * lettres et chiffres ASCII, espace, et _ . - / \ :
 * Tout le reste (séquences d'échappement du terminal, sauts de ligne, accent grave,
 * crochets, chevrons, dièse, barre verticale, caractères bidirectionnels...) devient \\u{code}.
 * Le texte est coupé à 120 caractères.
 *
 * Le SQL a sa propre fonction : generation.Sql.identifiant.
 */
public final class Echappement {

    private Echappement() {
    }

    public static final int LONGUEUR_MAX = 120;

    public static String source(String texte) {
        return source(texte, LONGUEUR_MAX);
    }

    /** La même fonction, avec une autre longueur de coupe (chemin). */
    public static String source(String texte, int longueurMax) {
        if (texte == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int ecrits = 0;
        int i = 0;
        while (i < texte.length()) {
            if (ecrits >= longueurMax) {
                sb.append("...");
                break;
            }
            int point = texte.codePointAt(i);
            i += Character.charCount(point);
            if (estInerte(point)) {
                sb.append((char) point);
            } else {
                sb.append("\\u{").append(Integer.toHexString(point).toUpperCase()).append('}');
            }
            ecrits++;
        }
        return sb.toString();
    }

    /**
     * Un chemin de fichier, donné par qui compile : entier (jusqu'à 1 000 caractères), car sa fin est ce qui sert, le
     * nom du fichier. Coupé à LONGUEUR_MAX, il le perdait dès que le dossier était profond.
     */
    public static String chemin(String texte) {
        return source(texte, 1000);
    }

    /** Un nom du source, échappé et entre accents graves : la forme utilisée dans les messages et le rapport. */
    public static String nom(String texte) {
        return "`" + source(texte) + "`";
    }

    private static boolean estInerte(int c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                || c == ' ' || c == '_' || c == '.' || c == '-' || c == '/' || c == '\\' || c == ':';
    }
}
