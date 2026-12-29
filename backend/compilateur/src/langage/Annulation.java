package langage;

/**
 * Arrêt demandé de l'extérieur (mode lot : un fichier a dépassé sa limite de temps).
 *
 * Le mode lot interrompt le fil qui compile ; les boucles longues du compilateur
 * appellent verifier(), qui lève alors CompilationAnnulee : le travail s'arrête
 * vraiment, au lieu de continuer à occuper un cœur et de la mémoire.
 */
public final class Annulation {

    private Annulation() {
    }

    /** Levée quand le fil qui compile a été interrompu. Personne ne la rattrape pour continuer. */
    public static final class CompilationAnnulee extends RuntimeException {
        private static final long serialVersionUID = 1L;

        CompilationAnnulee() {
            super("compilation annulée", null, false, false);
        }
    }

    /** Lève CompilationAnnulee si le fil courant a été interrompu ; ne coûte presque rien sinon. */
    public static void verifier() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CompilationAnnulee();
        }
    }
}
