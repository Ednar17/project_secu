package langage;

import langage.diagnostic.Position;

/**
 * Le travail des contrôles qui PROUVENT quelque chose (T015 et les classes de règles, S011, S013), compté et borné :
 * un source de 1 Ko peut leur demander des minutes, et la commande `compiler <fichier>` n'a pas d'autre limite.
 *
 * Un compte, jamais un chronomètre : le même source donne la même réponse sur toutes les machines, seul ou dans un lot. Un pas
 * vaut à peu près une condition jugée ; ce qui coûte davantage (une table de vérité, une réponse gardée à comparer, un nom à
 * écrire) compte davantage. Au-delà de Limites.TRAVAIL_DE_PREUVE, rien n'est prouvé : le programme est REFUSÉ (B008).
 */
public final class BudgetDePreuve {

    /**
     * Le budget est épuisé. Le compilateur en fait l'erreur B008 ; personne d'autre ne rattrape celle du programme.
     */
    public static final class PreuveTropCouteuse extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient Position ici;

        PreuveTropCouteuse(Position ici) {
            super("preuve trop coûteuse", null, false, false);
            this.ici = ici;
        }

        /** La règle en cours de preuve, ou null. */
        public Position ici() {
            return ici;
        }
    }

    private final long maximum;
    private long fait;
    private Position ici;

    public BudgetDePreuve(long maximum) {
        this.maximum = maximum;
    }

    /** La règle que les pas suivants jugent, pour le message. */
    public void regle(Position position) {
        ici = position;
    }

    /** Ajoute des pas au travail fait ; au-delà du maximum, la preuve est arrêtée (PreuveTropCouteuse). */
    public void compter(long pas) {
        Annulation.verifier();
        fait += pas;
        if (fait > maximum) {
            throw new PreuveTropCouteuse(ici);
        }
    }

    /** Les pas faits jusqu'ici. */
    public long fait() {
        return fait;
    }
}
