package langage.generation;

import langage.Annulation;
import langage.Limites;

/**
 * Un texte en construction dont la taille est bornée.
 *
 * Le source est borné à 1 Mo, mais ce qu'il fait produire ne l'était pas : un chemin de
 * quinze caractères devient sept sous-requêtes. Tout ce que les générateurs écrivent
 * passe donc par ici, et un Budget commun compte les octets (UTF-8) des deux sorties.
 * Au-delà de la limite, SortieTropGrosse est levée et la compilation finit en erreur B006 :
 * on n'attend pas d'avoir rempli la mémoire pour s'en apercevoir.
 */
public final class Tampon {

    /** Le compte commun à plusieurs tampons. */
    public static final class Budget {
        private long reste;

        public Budget(long octets) {
            this.reste = octets;
        }

        public static Budget desSorties() {
            return new Budget(Limites.TAILLE_MAX_SORTIES);
        }

        void prendre(long octets) {
            reste -= octets;
            if (reste < 0) {
                throw new SortieTropGrosse();
            }
        }
    }

    /**
     * Les sorties dépasseraient Limites.TAILLE_MAX_SORTIES ; ou, avec une raison, une partie d'elles dépasserait son
     * propre plafond (la section du code du module : Limites.OCTETS_DU_CODE_WASM). Dans les deux cas : B006.
     */
    public static final class SortieTropGrosse extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String raison;

        SortieTropGrosse() {
            super("sorties trop grosses", null, false, false);
            this.raison = null;
        }

        SortieTropGrosse(String raison) {
            super(raison, null, false, false);
            this.raison = raison;
        }

        /** Le message à donner à l'utilisateur, ou null pour celui du budget des sorties réunies. */
        public String raison() {
            return raison;
        }
    }

    private final StringBuilder sb = new StringBuilder();
    private final Budget budget;

    public Tampon(Budget budget) {
        this.budget = budget;
    }

    public Tampon ajouter(String texte) {
        Annulation.verifier();
        budget.prendre(octets(texte));
        sb.append(texte);
        return this;
    }

    public Tampon ligne(String texte) {
        return ajouter(texte).ajouter("\n");
    }

    public int longueur() {
        return sb.length();
    }

    @Override
    public String toString() {
        return sb.toString();
    }

    /** Taille en UTF-8 (un caractère hors du plan de base compte pour six au lieu de quatre : borne haute). */
    static long octets(String texte) {
        long n = 0;
        for (int k = 0; k < texte.length(); k++) {
            char c = texte.charAt(k);
            n += c < 0x80 ? 1 : c < 0x800 ? 2 : 3;
        }
        return n;
    }
}
