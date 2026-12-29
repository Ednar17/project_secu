package langage.securite;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.syntaxe.Arbre.Operation;

/** S001 : toute table dit elle-même qui lit, qui écrit et qui supprime. */
public final class S001RegleManquante implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S001_REGLE_MANQUANTE;
    }

    @Override
    public String verifie() {
        return "chaque table porte, dans son propre bloc, une règle `access read`, une `access write` "
                + "et une `access delete` (`never` est une réponse acceptée)";
    }

    @Override
    public String neVoitPas() {
        return "si la règle écrite est la bonne : une règle trop large passe ce contrôle";
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        for (InfoTable table : modele.tables.values()) {
            for (Operation operation : Operation.values()) {
                if (journal.plein()) {
                    return;
                }
                boolean presente = false;
                for (InfoRegle r : table.regles) {
                    if (r.regle.operation() == operation && !r.parExtension) {
                        presente = true;
                    }
                }
                if (!presente) {
                    String mot = operation.motCle.texte;
                    journal.erreur(code(), table.decl.pos(), "La table " + Echappement.nom(table.nom())
                            + " n'a pas de règle `access " + mot + "`. Écris-la dans la table, "
                            + "ou interdis l'opération avec `access " + mot + " when never`.");
                }
            }
        }
    }
}
