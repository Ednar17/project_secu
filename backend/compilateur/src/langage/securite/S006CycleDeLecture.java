package langage.securite;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import langage.Limites;
import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Type;
import langage.syntaxe.Arbre;
import langage.syntaxe.Arbre.Chemin;
import langage.syntaxe.Arbre.Existe;
import langage.syntaxe.Arbre.Expr;
import langage.syntaxe.Arbre.Operation;

/**
 * S006 : pas de cycle entre les règles de lecture.
 *
 * Pourquoi : dans PostgreSQL, une règle qui consulte une autre table (par `exists`
 * ou par un chemin note.author) passe par la règle de lecture de cette table. Si la
 * règle de lecture de A consulte B et que celle de B consulte A, PostgreSQL installe
 * le schéma sans rien dire, puis toute requête échoue (« infinite recursion detected
 * in policy »). Une règle de lecture qui consulte sa propre table est le même cas.
 *
 * Méthode : graphe « la lecture de A consulte B », composantes fortement connexes
 * (algorithme de Kosaraju, écrit sans récursion pour ne pas dépendre de la pile).
 * Une arête dont les deux bouts sont dans la même composante est sur un cycle.
 */
public final class S006CycleDeLecture implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S006_CYCLE_DE_LECTURE;
    }

    @Override
    public String verifie() {
        return "aucun cycle dans le graphe « la règle de lecture de A consulte la table B » "
                + "(par `exists` ou par un chemin à travers une référence), `extend` compris";
    }

    @Override
    public String neVoitPas() {
        return "le comportement réel de PostgreSQL, sur lequel rien n'a été exécuté ; "
                + "ni le fait qu'une sous-requête ne voit que les lignes que l'utilisateur a le droit de lire";
    }

    /** Les tables que cette expression consulte, vue depuis `table` (hors la ligne elle-même). */
    public static Set<String> tablesConsultees(Modele modele, InfoTable table, Expr condition) {
        Set<String> resultat = new LinkedHashSet<>();
        Arbre.parcourir(condition, e -> {
            if (e instanceof Existe ex) {
                if (modele.tables.containsKey(ex.table())) {
                    resultat.add(ex.table());
                }
            } else if (e instanceof Chemin chemin) {
                List<InfoChamp> champs = modele.resoudreChemin(table, chemin, null);
                if (champs != null) {
                    // Chaque champ traversé (tous sauf le dernier) mène dans une autre table.
                    for (int k = 0; k < champs.size() - 1; k++) {
                        if (champs.get(k).type.genre == Type.Genre.REF) {
                            resultat.add(champs.get(k).type.table);
                        }
                    }
                }
            }
        });
        return resultat;
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        List<InfoTable> tables = new ArrayList<>(modele.tables.values());
        Map<String, Integer> numero = new HashMap<>();
        for (int k = 0; k < tables.size(); k++) {
            numero.put(tables.get(k).nom(), k);
        }

        // Le graphe : une arête A -> B par table B consultée dans une règle de lecture de A.
        List<List<Integer>> successeurs = new ArrayList<>();
        for (InfoTable table : tables) {
            Set<Integer> vers = new LinkedHashSet<>();
            for (InfoRegle r : table.regles(Operation.READ)) {
                for (String consultee : tablesConsultees(modele, table, r.regle.condition())) {
                    vers.add(numero.get(consultee));
                }
            }
            successeurs.add(new ArrayList<>(vers));
        }

        int[] composante = composantes(successeurs);
        boolean unCycle = false;

        for (int a = 0; a < tables.size(); a++) {
            InfoTable table = tables.get(a);
            for (InfoRegle r : table.regles(Operation.READ)) {
                if (journal.plein()) {
                    return;
                }
                for (String consultee : tablesConsultees(modele, table, r.regle.condition())) {
                    int b = numero.get(consultee);
                    if (composante[a] == composante[b]) {
                        String detail = a == b
                                ? "consulte sa propre table"
                                : "consulte la table " + Echappement.nom(consultee)
                                        + ", dont la lecture revient (directement ou non) consulter "
                                        + Echappement.nom(table.nom());
                        journal.erreur(code(), r.regle.pos(), "Cycle entre règles de lecture : la règle "
                                + "`access read` de " + Echappement.nom(table.nom()) + " " + detail
                                + ". PostgreSQL ferait échouer toute requête. Casse le cycle, par exemple en "
                                + "recopiant dans cette table le champ dont la règle a besoin.");
                        unCycle = true;
                        break; // une erreur par règle suffit
                    }
                }
            }
        }

        ecrituresQuiReviennent(modele, tables, numero, successeurs, journal);
        if (!unCycle) {
            chainesTropLongues(modele, tables, numero, successeurs, journal);
        }
    }

    /**
     * Sans cycle, la lecture de T0 peut encore consulter T1, qui consulte T2, et ainsi de suite :
     * PostgreSQL déplie toute la chaîne dans chaque requête. On la borne (erreur B007), pour ne pas
     * installer un schéma que la base refuserait d'exécuter ou mettrait un temps démesuré à servir.
     *
     * hauteur[t] = nombre de tables de la plus longue chaîne de lectures qui part de t (t comprise).
     * Le graphe est sans cycle ici : un parcours en profondeur, pile explicite, suffit.
     */
    private void chainesTropLongues(Modele modele, List<InfoTable> tables, Map<String, Integer> numero,
            List<List<Integer>> successeurs, Journal journal) {
        int n = tables.size();
        int[] hauteur = new int[n];
        int[] pile = new int[n];
        int[] prochain = new int[n];
        for (int depart = 0; depart < n; depart++) {
            if (hauteur[depart] != 0) {
                continue;
            }
            int sommet = 0;
            pile[sommet++] = depart;
            while (sommet > 0) {
                int v = pile[sommet - 1];
                List<Integer> voisins = successeurs.get(v);
                if (prochain[v] < voisins.size()) {
                    int w = voisins.get(prochain[v]++);
                    if (hauteur[w] == 0) {
                        pile[sommet++] = w;
                    }
                } else {
                    int plusLongue = 0;
                    for (int w : voisins) {
                        plusLongue = Math.max(plusLongue, hauteur[w]);
                    }
                    hauteur[v] = 1 + plusLongue;
                    sommet--;
                }
            }
        }
        for (InfoTable table : tables) {
            for (InfoRegle r : table.regles) {
                if (journal.plein()) {
                    return;
                }
                for (String consultee : tablesConsultees(modele, table, r.regle.condition())) {
                    int longueur = 1 + hauteur[numero.get(consultee)];
                    if (longueur > Limites.MAX_CHAINE_DE_LECTURES) {
                        journal.erreur(Codes.CHAINE_DE_LECTURES_TROP_LONGUE, r.regle.pos(), "La règle `access "
                                + r.regle.operation().motCle.texte + "` de " + Echappement.nom(table.nom())
                                + " consulte " + Echappement.nom(consultee) + ", dont la lecture consulte une autre "
                                + "table, et ainsi de suite sur " + longueur + " tables ; le maximum est "
                                + Limites.MAX_CHAINE_DE_LECTURES + ". La base déplierait toute la chaîne à chaque "
                                + "requête. Raccourcis-la, par exemple en recopiant le champ utile dans cette table.");
                        break;
                    }
                }
            }
        }
    }

    /**
     * Second cas, plus étroit. Une règle `write` ou `delete` de R consulte B ; la lecture de B
     * revient (directement ou non) lire R ; et la lecture de R consulte elle-même une table.
     * PostgreSQL retrouve alors R, déjà en cours de traitement, avec des sous-requêtes à
     * développer, et refuse. Si la lecture de R ne consulte rien, il n'y a rien à développer :
     * c'est permis (c'est le cas de Share dans exemples/notes.lg).
     *
     * Ce cas vient de la lecture du code de PostgreSQL de mémoire, pas d'un essai.
     */
    private void ecrituresQuiReviennent(Modele modele, List<InfoTable> tables, Map<String, Integer> numero,
            List<List<Integer>> successeurs, Journal journal) {
        int n = tables.size();
        List<List<Integer>> predecesseurs = new ArrayList<>();
        for (int v = 0; v < n; v++) {
            predecesseurs.add(new ArrayList<>());
        }
        for (int v = 0; v < n; v++) {
            for (int w : successeurs.get(v)) {
                predecesseurs.get(w).add(v);
            }
        }
        for (int r = 0; r < n; r++) {
            InfoTable table = tables.get(r);
            if (successeurs.get(r).isEmpty()) {
                continue; // la lecture de cette table ne consulte rien
            }
            boolean[] revient = null; // calculé seulement si une règle write ou delete consulte une table
            for (InfoRegle regle : table.regles) {
                if (journal.plein()) {
                    return;
                }
                if (regle.regle.operation() == Operation.READ) {
                    continue;
                }
                for (String consultee : tablesConsultees(modele, table, regle.regle.condition())) {
                    if (revient == null) {
                        revient = quiAtteint(r, predecesseurs);
                    }
                    if (revient[numero.get(consultee)]) {
                        journal.erreur(code(), regle.regle.pos(), "Cycle entre règles : la règle `access "
                                + regle.regle.operation().motCle.texte + "` de " + Echappement.nom(table.nom())
                                + " consulte la table " + Echappement.nom(consultee) + ", dont la lecture revient "
                                + "(directement ou non) lire " + Echappement.nom(table.nom()) + ", dont la lecture "
                                + "consulte elle-même une autre table. PostgreSQL ferait échouer l'opération. "
                                + "Casse le cycle, par exemple en recopiant le champ dont la règle a besoin.");
                        break;
                    }
                }
            }
        }
    }

    /** Les sommets depuis lesquels on atteint `cible` en suivant les arêtes (cible comprise). */
    private static boolean[] quiAtteint(int cible, List<List<Integer>> predecesseurs) {
        boolean[] atteint = new boolean[predecesseurs.size()];
        int[] pile = new int[predecesseurs.size()];
        int hauteur = 0;
        pile[hauteur++] = cible;
        atteint[cible] = true;
        while (hauteur > 0) {
            int v = pile[--hauteur];
            for (int w : predecesseurs.get(v)) {
                if (!atteint[w]) {
                    atteint[w] = true;
                    pile[hauteur++] = w;
                }
            }
        }
        return atteint;
    }

    /**
     * Composantes fortement connexes : rend, pour chaque sommet, le numéro de sa composante.
     * Un sommet seul sans arête vers lui-même a une composante à lui : c'est pourquoi
     * l'appelant teste l'arête (a, b), boucle a == b comprise, et non le sommet.
     */
    static int[] composantes(List<List<Integer>> successeurs) {
        int n = successeurs.size();

        // Passe 1 : ordre de fin d'un parcours en profondeur, avec une pile explicite.
        int[] ordre = new int[n];
        int nbFinis = 0;
        boolean[] vu = new boolean[n];
        int[] pile = new int[n];
        int[] prochain = new int[n];
        for (int depart = 0; depart < n; depart++) {
            if (vu[depart]) {
                continue;
            }
            int hauteur = 0;
            pile[hauteur++] = depart;
            vu[depart] = true;
            while (hauteur > 0) {
                int v = pile[hauteur - 1];
                List<Integer> voisins = successeurs.get(v);
                if (prochain[v] < voisins.size()) {
                    int w = voisins.get(prochain[v]++);
                    if (!vu[w]) {
                        vu[w] = true;
                        pile[hauteur++] = w;
                    }
                } else {
                    hauteur--;
                    ordre[nbFinis++] = v;
                }
            }
        }

        // Le graphe renversé.
        List<List<Integer>> predecesseurs = new ArrayList<>();
        for (int v = 0; v < n; v++) {
            predecesseurs.add(new ArrayList<>());
        }
        for (int v = 0; v < n; v++) {
            for (int w : successeurs.get(v)) {
                predecesseurs.get(w).add(v);
            }
        }

        // Passe 2 : dans l'ordre de fin décroissant, chaque parcours du graphe renversé donne une composante.
        int[] composante = new int[n];
        java.util.Arrays.fill(composante, -1);
        int nbComposantes = 0;
        for (int k = n - 1; k >= 0; k--) {
            int depart = ordre[k];
            if (composante[depart] != -1) {
                continue;
            }
            int hauteur = 0;
            pile[hauteur++] = depart;
            composante[depart] = nbComposantes;
            while (hauteur > 0) {
                int v = pile[--hauteur];
                for (int w : predecesseurs.get(v)) {
                    if (composante[w] == -1) {
                        composante[w] = nbComposantes;
                        pile[hauteur++] = w;
                    }
                }
            }
            nbComposantes++;
        }
        return composante;
    }
}
