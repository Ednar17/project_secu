package langage.tests;

import java.util.Objects;

/** Les vérifications des tests. Un échec lève une AssertionError que le lanceur compte. */
final class Verif {

    private Verif() {
    }

    /** Levée par un test qui n'a pas pu vérifier ce qu'il annonce : compté à part, ni réussi ni échoué. */
    static final class NonVerifie extends RuntimeException {
        private static final long serialVersionUID = 1L;

        NonVerifie(String raison) {
            super(raison);
        }
    }

    /** À appeler quand la machine ne permet pas l'essai (lien symbolique impossible à créer, par exemple). */
    static void nonVerifie(String raison) {
        throw new NonVerifie(raison);
    }

    static void vrai(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    static void egal(Object attendu, Object obtenu, String message) {
        if (!Objects.equals(attendu, obtenu)) {
            throw new AssertionError(message + "\n    attendu : " + attendu + "\n    obtenu  : " + obtenu);
        }
    }

    static void contient(String texte, String morceau, String message) {
        if (texte == null || !texte.contains(morceau)) {
            throw new AssertionError(message + "\n    morceau absent : " + morceau);
        }
    }
}
