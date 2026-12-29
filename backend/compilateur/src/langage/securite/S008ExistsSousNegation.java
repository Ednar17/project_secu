package langage.securite;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.syntaxe.Arbre.Comparaison;
import langage.syntaxe.Arbre.Condition;
import langage.syntaxe.Arbre.Et;
import langage.syntaxe.Arbre.Existe;
import langage.syntaxe.Arbre.Expr;
import langage.syntaxe.Arbre.Non;
import langage.syntaxe.Arbre.Ou;

/**
 * S008 : pas de `exists` sous une négation.
 *
 * Pourquoi : dans PostgreSQL, la sous-requête d'une règle passe elle-même par les règles de
 * lecture de la table consultée. `not exists Ban(note == this)` veut dire « aucun bannissement »,
 * mais la base répond « aucun bannissement QUE J'AIE LE DROIT DE VOIR ». Si personne ne lit
 * `Ban`, la sous-requête ne trouve jamais rien et la règle est toujours vraie.
 *
 * Sont refusés : `not exists ...`, à travers n'importe quel nombre de `not` et de parenthèses,
 * et tout `exists` employé comme opérande de `==` ou de `!=` (`exists T(...) == false` est une
 * négation déguisée ; `== true` est refusé aussi, il s'écrit sans comparaison). Un `exists`
 * n'est donc permis que seul, ou réuni à d'autres conditions par `and` et `or`.
 */
public final class S008ExistsSousNegation implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S008_EXISTS_SOUS_NEGATION;
    }

    @Override
    public String verifie() {
        return "aucun `exists` sous un `not`, ni comme opérande d'une comparaison (`==`, `!=`), ni dans la valeur "
                + "d'un autre `exists`";
    }

    @Override
    public String neVoitPas() {
        return "le même effet sans négation : un `exists` ou un chemin vers une table que l'utilisateur ne peut pas "
                + "lire répond non, ce qui ferme la règle (elle se ferme au lieu de s'ouvrir, mais ce n'est pas ce qui est écrit)";
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        for (InfoTable table : modele.tables.values()) {
            for (InfoRegle r : table.regles) {
                if (journal.plein()) {
                    return;
                }
                visiter(r.regle.condition(), false, journal);
            }
        }
    }

    /** interdit : vrai sous un `not`, dans une comparaison, ou dans la valeur d'un autre exists. */
    private void visiter(Expr e, boolean interdit, Journal journal) {
        if (e instanceof Existe ex) {
            if (interdit) {
                journal.erreur(code(), ex.pos(), "`exists " + Echappement.source(ex.table()) + "(...)` est placé sous "
                        + "une négation (`not`, ou une comparaison `==` / `!=`). La base ne cherche que parmi les "
                        + "lignes que l'utilisateur a le droit de lire : « il n'existe pas » serait vrai dès qu'il ne "
                        + "les voit pas. Réécris la règle sans négation, par exemple avec un champ Bool sur la ligne.");
            }
            for (Condition c : ex.conditions()) {
                visiter(c.valeur(), true, journal);
            }
        } else if (e instanceof Non n) {
            visiter(n.operande(), true, journal);
        } else if (e instanceof Comparaison c) {
            visiter(c.gauche(), true, journal);
            visiter(c.droite(), true, journal);
        } else if (e instanceof Et et) {
            for (Expr o : et.operandes()) {
                visiter(o, interdit, journal);
            }
        } else if (e instanceof Ou ou) {
            for (Expr o : ou.operandes()) {
                visiter(o, interdit, journal);
            }
        }
    }
}
