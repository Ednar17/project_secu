package langage.securite;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Ouverture;
import langage.semantique.Type;
import langage.syntaxe.Arbre;
import langage.syntaxe.Arbre.Ceci;
import langage.syntaxe.Arbre.Chemin;
import langage.syntaxe.Arbre.Condition;
import langage.syntaxe.Arbre.Existe;

/**
 * S007 : un `exists` doit parler de la ligne sur laquelle porte la règle.
 *
 * `exists Share(note == this, with == me)` : « on m'a partagé CETTE note ».
 * `exists Share(with == me)` : « on m'a partagé une note, n'importe laquelle ». La seconde
 * forme donne la même réponse pour toutes les lignes : un seul partage ouvre toute la table.
 * C'est l'oubli le plus probable, et il compile sans rien dire si on ne le cherche pas.
 *
 * Règle : chaque `exists T(...)` contient au moins une condition dont la valeur désigne la
 * ligne courante : `champ == this`, ou `champ == <champ de la ligne>` quand ce champ est une
 * référence ou la clé (un chemin `a.b` à travers des références compte aussi).
 *
 * Une seule autre forme est permise, parce qu'elle dit explicitement qu'elle ne parle pas de
 * la ligne mais de l'utilisateur : `exists User(id == me, <autre champ> == ...)`, « je suis
 * un utilisateur qui a telle qualité ». Les champs ainsi lus sont des champs d'autorité (S009).
 * `exists User(id == me)` seul veut dire « tout utilisateur connecté » : il s'écrit `connected`.
 */
public final class S007ExistsSansLien implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S007_EXISTS_SANS_LIEN;
    }

    @Override
    public String verifie() {
        return "chaque `exists T(...)` contient une condition `champ == this` ou `champ == <référence ou clé de la "
                + "ligne>` ; seule exception, `exists User(id == me, autre champ == ...)` qui interroge l'utilisateur";
    }

    @Override
    public String neVoitPas() {
        return "si le lien choisi est le bon (`exists Share(owner == author)` est lié à la ligne, pas forcément "
                + "comme l'auteur le croit)";
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        for (InfoTable table : modele.tables.values()) {
            for (InfoRegle r : table.regles) {
                if (journal.plein()) {
                    return;
                }
                if (r.malTypee) {
                    continue; // un nom ou un type est faux : l'erreur est déjà dite, et le lien ne peut pas être jugé
                }
                Arbre.parcourir(r.regle.condition(), e -> {
                    if (e instanceof Existe ex && !estLie(modele, table, ex) && !interrogeLUtilisateur(modele, ex)) {
                        journal.erreur(code(), ex.pos(), "Ce `exists " + Echappement.source(ex.table()) + "(...)` ne "
                                + "parle pas de la ligne : il donne la même réponse pour toutes les lignes de "
                                + Echappement.nom(table.nom()) + ". Ajoute une condition qui le lie à la ligne, par "
                                + "exemple `champ == this`. Pour dire « tout utilisateur connecté », écris `when connected`.");
                    }
                });
            }
        }
    }

    /** Vrai si une condition de l'exists compare un champ à la ligne courante ou à une de ses références. */
    static boolean estLie(Modele modele, InfoTable table, Existe ex) {
        for (Condition c : ex.conditions()) {
            if (c.valeur() instanceof Ceci) {
                return true;
            }
            if (c.valeur() instanceof Chemin chemin) {
                Type type = modele.typeDuChemin(table, chemin);
                if (type != null && type.designeUneLigne()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Vrai pour `exists User(id == me, autre == ...)` : la clé comparée à `me`, et au moins un autre champ. */
    static boolean interrogeLUtilisateur(Modele modele, Existe ex) {
        // Une seule définition, partagée avec le classement : une telle règle, si rien d'autre ne la
        // lie à la ligne, est classée `connected` (S011, S012).
        return Ouverture.interrogeLUtilisateur(modele, ex);
    }
}
