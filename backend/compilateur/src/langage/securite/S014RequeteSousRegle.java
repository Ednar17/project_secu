package langage.securite;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoRoute;
import langage.semantique.Modele.InfoTable;
import langage.syntaxe.Arbre;
import langage.syntaxe.Arbre.Connecte;
import langage.syntaxe.Arbre.Moi;
import langage.syntaxe.Arbre.Operation;

/**
 * S014 : une requête sous règle. Une route sans `connected` ne lit pas une table dont la lecture exige
 * l'utilisateur : la règle de lecture de la table (celle de la table et celles de ses `extend`) emploie `me` ou
 * `connected`, ou consulte (par `exists` ou par un chemin à travers une référence) une table dont la règle de
 * lecture l'exige, de proche en proche.
 *
 * Pourquoi : sans utilisateur, l'hôte pose `app.user_id` vide, `me` vaut NULL en SQL et chaque comparaison avec lui
 * répond non. La route rendrait alors, sans un mot, autre chose que ce que la règle décrit pour un utilisateur : la page
 * d'exemple refuse ce cas à la compilation (« La règle de Note dépend de `moi`, mais cette route n'a pas d'utilisateur
 * connecté »). Une route `connected` est toujours permise : c'est l'hôte seul qui pose l'utilisateur.
 */
public final class S014RequeteSousRegle implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S014_REQUETE_SOUS_REGLE;
    }

    @Override
    public String verifie() {
        return "une route sans `connected` ne lit aucune table dont la règle de lecture (table et `extend`) emploie `me` "
                + "ou `connected`, ou consulte, par `exists` ou par un chemin, une table dont la règle de lecture les "
                + "emploie, de proche en proche";
    }

    @Override
    public String neVoitPas() {
        return "si l'utilisateur que l'hôte pose est le bon (avec un bloc `badge`, celui de la "
                + "session ; sans lui, une identité du banc d'essai) ; ni ce que PostgreSQL rend vraiment, que seuls "
                + "les essais de l'étape 4 comparent";
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        Map<InfoTable, InfoTable> cause = new LinkedHashMap<>();
        for (InfoRoute route : modele.routes.values()) {
            if (journal.plein()) {
                return;
            }
            if (route.tableLue == null || route.connecte()) {
                continue;
            }
            InfoTable source = exigeLUtilisateur(modele, route.tableLue, cause);
            if (source == null) {
                continue;
            }
            // Le chemin des tables consultées, de la table lue jusqu'à celle dont la règle emploie `me` ou `connected`.
            List<String> chemin = new ArrayList<>();
            for (InfoTable t = source; t != route.tableLue; t = cause.get(t)) {
                chemin.add(0, Echappement.nom(t.nom()));
            }
            String pourquoi = chemin.isEmpty()
                    ? "La règle de lecture de " + Echappement.nom(route.tableLue.nom()) + " dépend de `me` ou de "
                            + "`connected`"
                    : "La règle de lecture de " + Echappement.nom(route.tableLue.nom()) + " consulte "
                            + String.join(", puis ", chemin) + ", dont la règle de lecture dépend de `me` ou de "
                            + "`connected`";
            journal.erreur(code(), route.decl.pos(), pourquoi + ", mais la route " + Echappement.nom(route.nom())
                    + " n'a pas d'utilisateur connecté : sans lui, `me` est vide et la route ne rendrait pas ce que "
                    + "la règle décrit. Ajoute `connected` après son chemin (`route " + route.decl.methode() + " "
                    + Echappement.source(route.decl.chemin()) + " connected -> ...`).");
        }
    }

    /**
     * La première table, en partant de `depart` puis en suivant les tables consultées par les règles de lecture, dont une
     * règle de lecture emploie `me` ou `connected` ; null s'il n'y en a pas. Parcours en largeur, sans récursion, chaque
     * table une fois : un cycle (refusé par S006, qui tourne avec les autres contrôles) ne le fait pas boucler. `vues`
     * reçoit, pour chaque table atteinte, celle qui l'a fait atteindre (`depart` pour elle-même) : le chemin du message.
     */
    static InfoTable exigeLUtilisateur(Modele modele, InfoTable depart, Map<InfoTable, InfoTable> vues) {
        vues.clear();
        Deque<InfoTable> file = new ArrayDeque<>();
        file.add(depart);
        vues.put(depart, depart);
        while (!file.isEmpty()) {
            InfoTable t = file.poll();
            for (InfoRegle r : t.regles(Operation.READ)) {
                boolean[] trouve = {false};
                Arbre.parcourir(r.regle.condition(), e -> trouve[0] |= e instanceof Moi || e instanceof Connecte);
                if (trouve[0]) {
                    return t;
                }
                for (String consultee : S006CycleDeLecture.tablesConsultees(modele, t, r.regle.condition())) {
                    InfoTable suivante = modele.tables.get(consultee);
                    if (suivante != null && !vues.containsKey(suivante)) {
                        vues.put(suivante, t);
                        file.add(suivante);
                    }
                }
            }
        }
        return null;
    }
}
