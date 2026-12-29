package langage.securite;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Ouverture;

/**
 * S002 : avertissement (pas une erreur) pour toute règle qui peut laisser passer
 * quelqu'un qui n'est pas connecté.
 *
 * Deux cas :
 *  - `when always` : tout le monde passe ;
 *  - une règle classée « ouverte sans utilisateur » par le calcul d'Ouverture : il existe
 *    un cas où elle dit oui alors que toutes ses conditions sur `me` sont fausses.
 *    `public or author == me` en est un : les notes publiques se lisent sans être connecté.
 *
 * La présence de `me` dans la règle ne suffit donc pas à faire taire l'avertissement.
 * L'avertissement n'empêche pas de compiler ; il est affiché et repris dans le rapport.
 */
public final class S002RegleOuverte implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S002_ACCES_TOUJOURS;
    }

    @Override
    public String verifie() {
        return "avertit pour chaque règle `when always` et pour chaque règle qui peut être vraie sans utilisateur "
                + "connecté (calcul par table de vérité : tous les cas vrai/faux des conditions sont essayés)";
    }

    @Override
    public String neVoitPas() {
        return "les liens entre conditions (le calcul les tient pour indépendantes : il peut avertir pour une règle "
                + "que les données ferment en pratique, jamais l'inverse), ni ce que valent les données réelles";
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        for (InfoTable table : modele.tables.values()) {
            for (InfoRegle r : table.regles) {
                String regle = "La règle `access " + r.regle.operation().motCle.texte + "` de la table "
                        + Echappement.nom(table.nom());
                if (r.classe == Ouverture.Classe.TOUJOURS) {
                    journal.avertissement(code(), r.regle.pos(), regle + " laisse passer tout le monde "
                            + "(`always`), y compris sans être connecté. Vérifie que c'est voulu.");
                } else if (r.classe == Ouverture.Classe.OUVERTE_SANS_UTILISATEUR) {
                    journal.avertissement(code(), r.regle.pos(), regle + " peut dire oui sans utilisateur connecté : "
                            + "une partie de la condition ne dépend pas de `me`. Vérifie que c'est voulu.");
                }
            }
        }
    }
}
