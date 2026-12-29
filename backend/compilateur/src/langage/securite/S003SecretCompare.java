package langage.securite;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Type;
import langage.syntaxe.Afficheur;
import langage.syntaxe.Arbre;
import langage.syntaxe.Arbre.Chemin;
import langage.syntaxe.Arbre.Comparaison;
import langage.syntaxe.Arbre.Condition;
import langage.syntaxe.Arbre.Existe;
import langage.syntaxe.Arbre.Expr;

/**
 * S003 : un champ Secret n'est jamais comparé dans une règle.
 *
 * Pourquoi : une règle qui compare un secret sert d'oracle. Il suffit de
 * regarder si la ligne apparaît pour deviner le secret, essai après essai.
 *
 * Le contrôle regarde le type RÉSOLU : un Secret caché derrière un alias, atteint
 * par un chemin (author.password) ou placé dans un `exists` est vu de la même façon.
 * Les champs `personal`, eux, restent permis dans les règles (notés dans le rapport).
 */
public final class S003SecretCompare implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S003_SECRET_COMPARE;
    }

    @Override
    public String verifie() {
        return "aucune comparaison (`==`, `!=`, condition d'un `exists`) ne porte sur un champ `Secret`, "
                + "même atteint par un alias, un chemin ou un `extend`";
    }

    @Override
    public String neVoitPas() {
        return "les champs `personal`, qui donnent le même genre d'indice et restent permis ; "
                + "et la lecture directe de la colonne en SQL (la sécurité par lignes ne masque pas les colonnes)";
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        for (InfoTable table : modele.tables.values()) {
            for (InfoRegle r : table.regles) {
                if (journal.plein()) {
                    return;
                }
                Arbre.parcourir(r.regle.condition(), e -> {
                    if (e instanceof Comparaison c) {
                        refuserSiSecret(modele, table, c.gauche(), journal);
                        refuserSiSecret(modele, table, c.droite(), journal);
                    } else if (e instanceof Existe ex) {
                        InfoTable cible = modele.tables.get(ex.table());
                        for (Condition c : ex.conditions()) {
                            InfoChamp champ = cible == null ? null : cible.champs.get(c.champ());
                            if (champ != null && champ.type.genre == Type.Genre.SECRET) {
                                journal.erreur(code(), c.pos(), message(c.champ()));
                            }
                            refuserSiSecret(modele, table, c.valeur(), journal);
                        }
                    }
                });
            }
        }
    }

    private void refuserSiSecret(Modele modele, InfoTable table, Expr operande, Journal journal) {
        if (operande instanceof Chemin chemin) {
            Type type = modele.typeDuChemin(table, chemin);
            if (type != null && type.genre == Type.Genre.SECRET) {
                journal.erreur(code(), chemin.pos(), message(Afficheur.chemin(chemin)));
            }
        }
    }

    private static String message(String champ) {
        return "Le champ " + Echappement.nom(champ) + " est un Secret : il ne peut pas être comparé dans une règle "
                + "(on pourrait le deviner en regardant si la ligne apparaît). Retire cette comparaison.";
    }
}
