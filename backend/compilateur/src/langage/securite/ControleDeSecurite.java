package langage.securite;

import langage.diagnostic.Journal;
import langage.semantique.Modele;

/**
 * Un contrôle de sécurité : une classe par garantie, un code stable par classe.
 * Chaque contrôle dit aussi, pour le rapport, ce qu'il vérifie exactement et ce qu'il ne voit pas.
 */
public interface ControleDeSecurite {

    String code();

    /** Ce que le contrôle vérifie, en une phrase. */
    String verifie();

    /** Ce que le contrôle ne voit pas, en une phrase. */
    String neVoitPas();

    void verifier(Modele modele, Journal journal);
}
