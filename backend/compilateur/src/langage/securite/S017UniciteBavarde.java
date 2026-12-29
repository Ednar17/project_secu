package langage.securite;

import java.util.List;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Modele.InfoUnicite;
import langage.semantique.Type;
import langage.syntaxe.Arbre.Chemin;
import langage.syntaxe.Arbre.Comparaison;
import langage.syntaxe.Arbre.Connecte;
import langage.syntaxe.Arbre.Et;
import langage.syntaxe.Arbre.Expr;
import langage.syntaxe.Arbre.Jamais;
import langage.syntaxe.Arbre.Moi;
import langage.syntaxe.Arbre.Operation;
import langage.syntaxe.Arbre.Toujours;

/**
 * S017 (Unisson) : un `unique (...)` ne renseigne pas. PostgreSQL tient l'unicité sur TOUTES les lignes, celles
 * que la règle de lecture cache comprises : le refus d'une création dit alors qu'une ligne invisible a ces
 * valeurs. Il ne dit rien de neuf dans trois cas, les seuls admis : tout connecté lit la table (`always` ou
 * `connected`, seuls) ; la règle d'écriture oblige un champ du `unique` à être `me` (la ligne en double est à
 * celui qui crée) ; ou personne n'écrit la table (`never`).
 */
public final class S017UniciteBavarde implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S017_UNICITE_BAVARDE;
    }

    @Override
    public String verifie() {
        return "un `unique (...)` ne révèle pas une ligne cachée : tout connecté lit la table, ou l'unique règle d'écriture "
                + "oblige un champ du `unique` à valoir `me`, ou personne n'écrit la table";
    }

    @Override
    public String neVoitPas() {
        return "deux textes qui se ressemblent sans être égaux (majuscules, accents, lettres sosies) : l'unicité compare les "
                + "caractères exacts";
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        for (InfoTable table : modele.tables.values()) {
            if (table.unicites.isEmpty() || tousLisent(table) || personneNEcrit(table)) {
                continue;
            }
            for (InfoUnicite unicite : table.unicites) {
                if (journal.plein()) {
                    return;
                }
                if (unicite.champs().stream().noneMatch(c -> estMoi(table, c))) {
                    journal.erreur(code(), unicite.pos(), "Un `unique` de la table "
                            + Echappement.nom(table.nom()) + " porte aussi sur des lignes que l'utilisateur ne peut pas lire : une "
                            + "création refusée lui dirait qu'une ligne cachée a ces valeurs. Mets dans le `unique` un champ que "
                            + "la règle d'écriture, seule, oblige à être `me` (`access write when auteur == me`), ou ouvre la "
                            + "lecture à tout connecté.");
                }
            }
        }
    }

    private static boolean tousLisent(InfoTable table) {
        return table.regles(Operation.READ).stream().anyMatch(r -> r.regle.condition() instanceof Toujours
                || r.regle.condition() instanceof Connecte);
    }

    private static boolean personneNEcrit(InfoTable table) {
        return table.regles(Operation.WRITE).stream().allMatch(r -> r.regle.condition() instanceof Jamais);
    }

    /** Vrai si la seule règle d'écriture ne laisse créer qu'une ligne où ce champ vaut `me`. */
    private static boolean estMoi(InfoTable table, InfoChamp champ) {
        List<InfoRegle> ecritures = table.regles(Operation.WRITE);
        if (ecritures.size() != 1 || champ.type.genre != Type.Genre.REF) {
            return false;
        }
        Expr condition = ecritures.get(0).regle.condition();
        List<Expr> exigees = condition instanceof Et et ? et.operandes() : List.of(condition);
        return exigees.stream().anyMatch(e -> e instanceof Comparaison c && c.egal()
                && (est(c.gauche(), champ) && c.droite() instanceof Moi || est(c.droite(), champ) && c.gauche() instanceof Moi));
    }

    private static boolean est(Expr e, InfoChamp champ) {
        return e instanceof Chemin c && c.segments().size() == 1 && c.segments().get(0).nom().equals(champ.nom());
    }
}
