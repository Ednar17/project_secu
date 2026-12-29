package langage.diagnostic;

/**
 * Un endroit du source. Ligne et colonne commencent à 1.
 * La colonne compte des unités UTF-16 (un caractère hors du plan de base compte pour deux).
 */
public record Position(String fichier, int ligne, int colonne) {

    @Override
    public String toString() {
        return fichier + ":" + ligne + ":" + colonne;
    }
}
