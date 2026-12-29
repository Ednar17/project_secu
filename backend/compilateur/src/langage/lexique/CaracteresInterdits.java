package langage.lexique;

import langage.diagnostic.Codes;
import langage.diagnostic.Journal;
import langage.diagnostic.Position;

/**
 * Premier passage sur le texte, avant le lexer : refuse les caractères invisibles
 * PARTOUT, commentaires compris.
 *
 * Pourquoi : un caractère bidirectionnel ou de largeur nulle fait lire à l'humain une autre règle que celle que
 * lit le compilateur ; un caractère de contrôle peut piloter le terminal.
 *
 * La table est figée ici : l'acceptation d'un source ne dépend pas des tables Unicode du JDK qui compile. Un
 * caractère de format ajouté par une version suivante d'Unicode est accepté tant que la table n'est pas refaite ;
 * TestsLexique la compare au JDK courant, sur les caractères connus à sa date.
 */
public final class CaracteresInterdits {

    private static final int CONTROLE = 0;
    private static final int FORMAT = 1;
    private static final int SEPARATEUR = 2;
    private static final int MOITIE = 3;
    private static final int VIDE = 4;

    private static final String[] RAISONS = {
        "caractère de contrôle",
        "caractère de format : bidirectionnel ou de largeur nulle",
        "séparateur de ligne Unicode",
        "moitié de caractère isolée",
        "remplisseur : il se dessine vide",
    };

    /** {premier, dernier, raison}, dans l'ordre, sans recouvrement. */
    private static final int[][] TABLE = {
        {0x0000, 0x001F, CONTROLE}, {0x007F, 0x009F, CONTROLE}, {0x00AD, 0x00AD, FORMAT}, {0x034F, 0x034F, VIDE},
        {0x0600, 0x0605, FORMAT}, {0x061C, 0x061C, FORMAT}, {0x06DD, 0x06DD, FORMAT}, {0x070F, 0x070F, FORMAT},
        {0x0890, 0x0891, FORMAT}, {0x08E2, 0x08E2, FORMAT}, {0x115F, 0x1160, VIDE}, {0x180E, 0x180E, FORMAT},
        {0x200B, 0x200F, FORMAT}, {0x2028, 0x2029, SEPARATEUR}, {0x202A, 0x202E, FORMAT}, {0x2060, 0x2064, FORMAT},
        {0x2066, 0x206F, FORMAT}, {0x2800, 0x2800, VIDE}, {0x3164, 0x3164, VIDE}, {0xD800, 0xDFFF, MOITIE},
        {0xFEFF, 0xFEFF, FORMAT}, {0xFFA0, 0xFFA0, VIDE}, {0xFFF9, 0xFFFB, FORMAT}, {0x110BD, 0x110BD, FORMAT},
        {0x110CD, 0x110CD, FORMAT}, {0x13430, 0x1343F, FORMAT}, {0x1BCA0, 0x1BCA3, FORMAT}, {0x1D173, 0x1D17A, FORMAT},
        {0xE0001, 0xE0001, FORMAT}, {0xE0020, 0xE007F, FORMAT},
    };

    private CaracteresInterdits() {
    }

    /** Signale dans le journal les caractères interdits du source (invisibles, retour chariot seul). */
    public static void verifier(String fichier, String texte, Journal journal) {
        int ligne = 1;
        int colonne = 1;
        int i = 0;
        while (i < texte.length() && !journal.plein()) {
            int point = texte.codePointAt(i);
            int largeur = Character.charCount(point);
            String raison = raison(point);
            if (point == '\r' && (i + 1 >= texte.length() || texte.charAt(i + 1) != '\n')) {
                // Un retour chariot seul : certains écrans y voient une nouvelle ligne, le lexer non.
                // Ce qui suit un « // » resterait alors un commentaire pour le compilateur seulement.
                raison = "retour chariot seul, sans saut de ligne";
            }
            if (raison != null) {
                journal.erreur(Codes.CARACTERE_INVISIBLE, new Position(fichier, ligne, colonne),
                        String.format("Caractère invisible interdit : U+%04X (%s). Retire-le ; "
                                + "il est refusé partout, même dans un commentaire.", point, raison));
            }
            if (point == '\n') {
                ligne++;
                colonne = 1;
            } else {
                colonne += largeur;
            }
            i += largeur;
        }
    }

    /** La raison du refus, ou null si le caractère est accepté. */
    private static String raison(int point) {
        if (point == '\t' || point == '\r' || point == '\n') {
            return null;
        }
        if (point >= 0x20 && point < 0x7F) {
            return null; // l'ASCII imprimable : presque tout un source
        }
        for (int[] l : TABLE) {
            if (point <= l[1]) {
                return point >= l[0] ? RAISONS[l[2]] : null;
            }
        }
        return null;
    }
}
