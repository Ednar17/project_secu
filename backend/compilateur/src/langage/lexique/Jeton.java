package langage.lexique;

import langage.diagnostic.Echappement;

/**
 * Un jeton du source.
 *
 * Un jeton de genre ERREUR porte un code (L001...) et, dans texte, le message :
 * le lexer ne rapporte rien lui-même, c'est l'analyseur syntaxique qui décide
 * (il rapporte l'erreur s'il tombe dessus, il l'ignore s'il est en train de
 * sauter une construction déjà refusée).
 */
public record Jeton(Genre genre, String texte, MotCle motCle, long valeur, int ligne, int colonne, String code) {

    public enum Genre {
        IDENT, MOT_CLE, ENTIER,
        ACCOLADE_OUVRANTE, ACCOLADE_FERMANTE, PARENTHESE_OUVRANTE, PARENTHESE_FERMANTE,
        INFERIEUR, SUPERIEUR, DEUX_POINTS, VIRGULE, POINT, POINT_POINT,
        EGAL, EGAL_EGAL, DIFFERENT, MOINS,
        /** `+`, seulement dans le corps d'une route. */
        PLUS,
        INFERIEUR_EGAL, SUPERIEUR_EGAL,
        /** `->`, entre les paramètres d'une route et le type de son résultat. */
        FLECHE,
        /** Le chemin d'une route (`/suivant`), lu seulement juste après `route` et la méthode. */
        CHEMIN,
        ERREUR, FIN
    }

    static Jeton simple(Genre genre, String texte, int ligne, int colonne) {
        return new Jeton(genre, texte, null, 0, ligne, colonne, null);
    }

    static Jeton motCle(MotCle motCle, int ligne, int colonne) {
        return new Jeton(Genre.MOT_CLE, motCle.texte, motCle, 0, ligne, colonne, null);
    }

    static Jeton entier(String texte, long valeur, int ligne, int colonne) {
        return new Jeton(Genre.ENTIER, texte, null, valeur, ligne, colonne, null);
    }

    static Jeton erreur(String code, String message, int ligne, int colonne) {
        return new Jeton(Genre.ERREUR, message, null, 0, ligne, colonne, code);
    }

    public boolean est(MotCle m) {
        return genre == Genre.MOT_CLE && motCle == m;
    }

    /** Pour les messages : « le nom `x` », « le mot-clé `table` », « la fin du fichier »... */
    public String decrire() {
        switch (genre) {
            case IDENT:
                return "le nom " + Echappement.nom(texte);
            case MOT_CLE:
                return "le mot-clé " + Echappement.nom(texte);
            case ENTIER:
                return "le nombre " + Echappement.nom(texte);
            case CHEMIN:
                return "le chemin " + Echappement.nom(texte);
            case FIN:
                return "la fin du fichier";
            case ERREUR:
                return "un texte illisible";
            default:
                return "`" + texte + "`"; // symbole fixe du langage, pas un texte libre
        }
    }
}
