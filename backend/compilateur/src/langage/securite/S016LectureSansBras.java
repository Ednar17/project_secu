package langage.securite;

import java.util.List;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.diagnostic.Position;
import langage.generation.Bras;
import langage.generation.GenerateurWasm;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoRoute;
import langage.semantique.Modele.InfoTable;

/**
 * Sinon la base saute une à une les lignes cachées : le coût d'une page suit la taille de ce qui est caché, et des
 * comptes ordinaires, dans leur quota, suffisent à l'occuper. Une règle qui ne cache rien à un utilisateur
 * connecté (`always`, `connected`) est admise sans bras : il n'y a pas de ligne à sauter.
 *
 * Le verdict est le même avec ou sans --http, comme les index du schéma : un source ne devient pas refusé le jour où on le
 * sert. Il ne se dit que d'un source juste par ailleurs (ce contrôle est le dernier).
 */
public final class S016LectureSansBras implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S016_LECTURE_SANS_BRAS;
    }

    @Override
    public String verifie() {
        return "une table qu'une route `connected` lit, dans un source qui a un bloc `badge` (elle est rendue par pages), a "
                + "une règle de lecture (table et `extend`) faite d'au plus " + Bras.MAX_BRAS + " cas simples, chacun parcouru par "
                + "un index dont aucune ligne ne lui est cachée, ou qui ne cache rien à un utilisateur connecté ; une lecture "
                + "filtrée (`Table.where`) ne parcourt que des lignes que la règle montre à l'appelant";
    }

    @Override
    public String neVoitPas() {
        return "ce que cherche, à chaque ligne lue, la règle de lecture de la table d'un `exists` quand elle a elle-même un "
                + "`exists` ou un chemin ; ni les index que `schema.sql` n'écrit plus au-delà de 1 000 ; ni une lecture sans "
                + "bloc `badge`, que l'hôte ne sert pas";
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        if (journal.aDesErreurs()) {
            return;
        }
        filtres(modele, journal);
        for (InfoTable table : GenerateurWasm.tablesPaginees(modele, true)) {
            for (Bras.SansBras s : Bras.sansBras(modele, table)) {
                if (journal.plein()) {
                    return;
                }
                Position cas = s.cas();
                journal.erreur(code(), s.regle().regle.pos(), "Cette règle `access read` de la table "
                        + Echappement.nom(table.nom()) + " ne se découpe pas en cas simples, et la route "
                        + Echappement.nom(route(modele, table).nom()) + " rend cette table page par page : " + s.raison()
                        + (cas == null ? "" : " (ligne " + cas.ligne() + ", colonne " + cas.colonne() + ")")
                        + ". Refusé, car la base sauterait une à une les lignes que la règle cache : chaque page coûterait la "
                        + "taille de ce qui est caché, et quelques comptes suffiraient à l'occuper. Écris la règle en cas "
                        + "séparés par `or`, au plus " + Bras.MAX_BRAS + " avec ceux des `extend`. Un cas est, soit des "
                        + "conditions sur les champs de la table jointes par `and` (`champ == me`, un champ `Bool`, `not` un "
                        + "champ `Bool`), soit un seul `exists T(champ == this, autre == me)`, avec au besoin des champs `Bool` "
                        + "de T comparés à `true` ou `false`, si la règle de lecture de T montre ces lignes à `me`. Ce qu'un cas lit ailleurs se recopie dans un champ de la table "
                        + "ou de T.");
            }
        }
    }

    /** une lecture filtrée ne parcourt que des lignes que la règle de lecture montre à qui l'appelle. */
    private void filtres(Modele modele, Journal journal) {
        for (InfoRoute r : modele.routes.values()) {
            if (r.filtre == null || Bras.toutMontre(r.tableLue, r.filtre) || journal.plein()) {
                continue;
            }
            String champ = Echappement.nom(r.filtre.champ().nom());
            journal.erreur(code(), r.decl.pos(), "La route " + Echappement.nom(r.nom()) + " filtre la table "
                    + Echappement.nom(r.tableLue.nom()) + " par " + champ + ", et la règle de lecture de cette table peut cacher à "
                    + "l'appelant des lignes qui passent ce filtre. Refusé : la base les lirait et les jetterait une à une, et la "
                    + "durée de la réponse dirait leur nombre. Il faut un cas de la règle qui montre toutes ces lignes : `always`, "
                    + "`connected`, ou" + (r.filtre.parametre() == null ? " `" + r.filtre.champ().nom() + " == me` seul." : ", pour "
                    + "les siennes, le filtre `" + r.filtre.champ().nom() + " == me`."));
        }
    }

    private static InfoRoute route(Modele modele, InfoTable table) {
        List<InfoRoute> l = modele.routes.values().stream()
                .filter(r -> r.tableLue == table && GenerateurWasm.servieParPages(modele, r, true)).toList();
        return l.get(0);
    }
}
