package langage.securite;

import langage.diagnostic.Codes;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.syntaxe.Arbre.Comparaison;
import langage.syntaxe.Arbre.Condition;
import langage.syntaxe.Arbre.Et;
import langage.syntaxe.Arbre.Existe;
import langage.syntaxe.Arbre.Expr;
import langage.syntaxe.Arbre.Moi;
import langage.syntaxe.Arbre.Non;
import langage.syntaxe.Arbre.Ou;

/**
 * S005 : `me` n'apparaît jamais sous une négation.
 *
 * Pourquoi : sans utilisateur connecté, `me` vaut NULL en SQL. Une comparaison
 * directe (`author == me`) donne alors NULL et la ligne est refusée : c'est fermé.
 * Mais `not exists Share(with == me)` donne « rien trouvé », donc faux, puis le
 * `not` donne vrai : la règle s'ouvre aux anonymes.
 *
 * Sont donc refusés : `me` sous un `not`, `me` dans un `!=`, et `me` enfoui dans
 * l'opérande d'une comparaison (`(exists T(x == me)) == false` est une négation déguisée).
 * Seule forme permise : `me` opérande direct d'un `==`, hors de toute négation.
 */
public final class S005MoiSousNegation implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S005_ME_SOUS_NEGATION;
    }

    @Override
    public String verifie() {
        return "`me` n'apparaît que comme opérande direct d'un `==`, jamais sous `not`, dans un `!=` "
                + "ou à l'intérieur de l'opérande d'une comparaison";
    }

    @Override
    public String neVoitPas() {
        return "les négations sans `me` (un `exists` sous une négation est refusé à part, par S008)";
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

    /** interdit : vrai si l'on est sous une négation (ou dans l'opérande d'une comparaison). */
    private void visiter(Expr e, boolean interdit, Journal journal) {
        if (e instanceof Moi m) {
            if (interdit) {
                refuser(m, journal);
            }
        } else if (e instanceof Non n) {
            visiter(n.operande(), true, journal);
        } else if (e instanceof Et et) {
            for (Expr o : et.operandes()) {
                visiter(o, interdit, journal);
            }
        } else if (e instanceof Ou ou) {
            for (Expr o : ou.operandes()) {
                visiter(o, interdit, journal);
            }
        } else if (e instanceof Comparaison c) {
            operande(c.gauche(), interdit || !c.egal(), journal);
            operande(c.droite(), interdit || !c.egal(), journal);
        } else if (e instanceof Existe ex) {
            for (Condition c : ex.conditions()) {
                operande(c.valeur(), interdit, journal);
            }
        }
    }

    /** Un opérande de comparaison : `me` lui-même est permis (sauf négation), tout ce qui est plus profond est interdit. */
    private void operande(Expr o, boolean interdit, Journal journal) {
        if (o instanceof Moi m) {
            if (interdit) {
                refuser(m, journal);
            }
        } else {
            visiter(o, true, journal);
        }
    }

    private void refuser(Moi m, Journal journal) {
        journal.erreur(code(), m.pos(), "`me` est placé sous une négation (`not`, `!=`, ou une comparaison "
                + "imbriquée). Sans utilisateur connecté `me` est vide, et la négation ouvrirait l'accès aux "
                + "anonymes. Réécris la règle pour que `me` n'apparaisse que sous la forme `champ == me`.");
    }
}
