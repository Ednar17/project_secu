package langage.securite;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import langage.BudgetDePreuve;

/**
 * La mémoire de S013 : un calcul récursif, coupé aux cercles, dont chaque réponse n'est calculée qu'une fois.
 *
 * Elle ne change AUCUNE réponse. Deux choses l'exigent :
 *  - deux problèmes sont le même quand seuls les NOMS des données qu'ils reçoivent changent : le calcul ne fait que comparer
 *    ces noms et les prolonger (`a` donne `a.b`). Un problème est donc une forme, où chaque nom est remplacé par le rang de
 *    sa racine et ce qui la suit, et la liste de ces racines. L'égalité des deux est l'égalité des problèmes ;
 *  - un problème qui se contient lui-même répond non (`null`). Une réponse dépend donc aussi des problèmes en cours
 *    au-dessus d'elle : ceux qui y ont coupé le calcul, et ceux qui l'auraient coupé s'ils avaient été en cours. Une réponse
 *    gardée porte les deux listes ; elle ne resert que là où les mêmes coupes, et aucune autre, auraient eu lieu.
 */
final class MemoireDesSauts<R> {

    /**
     * Un problème. `racines` : les noms de données reçus, chacun sous sa forme la plus courte, dans l'ordre où la forme les
     * nomme (`~0`, `~1`) ; aucun n'est le début d'un autre. Dans une réponse gardée, les racines sont elles-mêmes écrites
     * depuis celles du problème répondu (`~0.owner`) : on les relit pour un autre problème de même forme.
     */
    record Probleme(String forme, List<String> racines) {
    }

    private static final class Appel {
        final Probleme probleme;
        /** Les problèmes calculés en dessous, et les coupes qu'un problème en cours au-dessus y a faites. */
        final Set<Probleme> vus = new HashSet<>();
        final Set<Probleme> coupes = new HashSet<>();

        Appel(Probleme probleme) {
            this.probleme = probleme;
        }
    }

    private record Gardee<R>(R reponse, Set<Probleme> vus, Set<Probleme> coupes) {
    }

    private final BudgetDePreuve budget;
    private final List<Appel> enCours = new ArrayList<>();
    private final Map<String, List<Gardee<R>>> gardees = new HashMap<>();

    MemoireDesSauts(BudgetDePreuve budget) {
        this.budget = budget;
    }

    /** La réponse au problème, à cette profondeur ; `null` s'il est déjà en cours (un cercle). */
    R repondre(Probleme p, int profondeur, Supplier<R> calcul) {
        Appel dessus = enCours.isEmpty() ? null : enCours.get(enCours.size() - 1);
        int noms = 1 + p.racines().size(); // comparer ou transposer un problème, c'est relire tous ses noms
        budget.compter(1 + (long) enCours.size() * noms * noms / 4);
        Set<Probleme> autour = new HashSet<>();
        for (Appel a : enCours) {
            if (a.probleme.equals(p)) {
                if (a != dessus) {
                    dessus.coupes.add(exigee(depuis(p, dessus.probleme)));
                }
                return null;
            }
            Probleme vuDIci = depuis(a.probleme, p);
            if (vuDIci != null) {
                autour.add(vuDIci);
            }
        }
        List<Gardee<R>> memeForme = gardees.computeIfAbsent(profondeur + " " + p.forme(), k -> new ArrayList<>());
        for (Gardee<R> g : memeForme) {
            budget.compter(1 + (g.coupes().size() + autour.size()) * noms); // des milliers de réponses gardées, parfois
            if (autour.containsAll(g.coupes()) && autour.stream().noneMatch(g.vus()::contains)) {
                remonter(dessus, p, g.vus(), g.coupes());
                return g.reponse();
            }
        }
        Appel appel = new Appel(p);
        enCours.add(appel);
        R reponse;
        try {
            reponse = calcul.get();
        } finally {
            enCours.remove(enCours.size() - 1);
        }
        memeForme.add(new Gardee<>(reponse, appel.vus, appel.coupes));
        remonter(dessus, p, appel.vus, appel.coupes);
        return reponse;
    }

    /** Ce qui a été vu et coupé sous p l'a été aussi sous le problème qui l'a demandé. */
    private void remonter(Appel dessus, Probleme p, Set<Probleme> vus, Set<Probleme> coupes) {
        if (dessus == null) {
            return;
        }
        budget.compter(1 + (long) (vus.size() + coupes.size()) * (1 + p.racines().size()));
        List<String> racines = new ArrayList<>();
        for (String r : p.racines()) {
            racines.add(depuis(r, dessus.probleme.racines()));
        }
        ajouter(dessus.vus, new Probleme(p.forme(), racines));
        for (Probleme v : vus) {
            ajouter(dessus.vus, transposer(v, racines));
        }
        for (Probleme c : coupes) {
            // Une coupe faite par `dessus` lui-même est chez lui : elle a lieu quoi qu'il y ait au-dessus de lui.
            if (!transposer(c, p.racines()).equals(dessus.probleme)) {
                dessus.coupes.add(exigee(transposer(c, racines)));
            }
        }
    }

    /** Un problème dont une racine ne vient pas d'en haut porte le nom d'une ligne née ici : rien au-dessus ne l'a. */
    private static void ajouter(Set<Probleme> liste, Probleme p) {
        if (!p.racines().contains(null)) {
            liste.add(p);
        }
    }

    /** Un problème qui a coupé vient d'au-dessus : ses noms sont nés avant, chacun vient d'une racine de celui d'ici. */
    private static Probleme exigee(Probleme p) {
        if (p == null || p.racines().contains(null)) {
            throw new IllegalStateException("une coupe dont le nom ne vient pas d'en haut");
        }
        return p;
    }

    /** Un problème écrit depuis des racines `~k`, relu avec celles-ci. */
    private static Probleme transposer(Probleme p, List<String> racines) {
        List<String> l = new ArrayList<>();
        for (String r : p.racines()) {
            int point = r.indexOf('.');
            String racine = racines.get(Integer.parseInt(r.substring(1, point < 0 ? r.length() : point)));
            l.add(racine == null || point < 0 ? racine : racine + r.substring(point));
        }
        return new Probleme(p.forme(), l);
    }

    /** Le problème p, ses racines écrites depuis celles de l'autre ; null si l'une n'en vient pas. */
    private static Probleme depuis(Probleme p, Probleme autre) {
        List<String> l = new ArrayList<>();
        for (String r : p.racines()) {
            String s = depuis(r, autre.racines());
            if (s == null) {
                return null;
            }
            l.add(s);
        }
        return new Probleme(p.forme(), l);
    }

    /** Un nom écrit depuis la racine dont il vient (`~1.owner`), ou null. Au plus une convient. */
    static String depuis(String nom, List<String> racines) {
        for (int k = 0; k < racines.size(); k++) {
            String r = racines.get(k);
            if (nom.startsWith(r) && (nom.length() == r.length() || nom.charAt(r.length()) == '.')) {
                return "~" + k + nom.substring(r.length());
            }
        }
        return null;
    }
}
