package langage.tests;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import langage.Resultat;
import langage.diagnostic.Diagnostic;

/**
 * Un état impossible ne compte pour rien, sauf pour « ouverte sans utilisateur » : là, le compilateur garde
 * tous les cas, par prudence. Propriétés, pour en jouer d'autres : `ouverture` (le
 * nombre de règles) et `graine`.
 */
public final class TestsOuverture {

    // Les bits d'un état. Les quatre derniers décrivent l'utilisateur ; ils ne comptent que s'il est connecté.
    private static final String[] LIBRES = {"f1", "f2", "f3", "f4", "f5", "f6", "(t1 == t2)", "(f1 == true)", "(false == f2)",
        "(t2 == t1)", "exists User(id == owner, chef == true)", "exists User(id == owner, chef == false)"};
    private static final int[] BIT_DES_LIBRES = {0, 1, 2, 3, 4, 5, 6, 0, ~1, 6, 7, ~7};
    private static final String[] DE_MOI = {"(owner == me)", "(me == owner)", "exists Lien(t == this, u == me)",
        "exists Lien(u == me, t == this)", "exists User(id == me, chef == true)", "exists User(chef == true, id == me)",
        "exists User(id == me, chef == false)", "exists User(id == me, banni == true)", "exists User(id == me, banni == false)"};
    private static final int[] BIT_DE_MOI = {8, 8, 9, 9, 10, 10, ~10, 11, ~11};
    private static final int CONNECTE = 1 << 12;
    private static final int DE_L_UTILISATEUR = 1 << 10 | 1 << 11;

    // le second monde : l'égalité de chaque paire parmi owner, auteur, éditeur et `me`, puis parmi n1, n2, n3.
    private static final String[] LIEES = {"(owner == auteur)", "(auteur == editeur)", "(owner == editeur)", "(editeur == auteur)",
        "(n1 == n2)", "(n2 == n3)", "(n3 == n1)", "f1"};
    private static final int[] BIT_DES_LIEES = {2, 3, 4, 3, 8, 9, 13, 0};
    private static final String[] LIEES_A_MOI = {"(owner == me)", "(auteur == me)", "(me == editeur)",
        "exists User(id == me, chef == true)", "exists User(id == me, chef == false)", "exists User(id == me, banni == false)"};
    private static final int[] BIT_DES_LIEES_A_MOI = {5, 6, 7, 10, ~10, ~11};

    /** Un vocabulaire et ses états : `possible` dit lesquels existent ; les atomes d'avant `sansExists` vont sous un `not`. */
    private record Monde(String[] deLaLigne, int[] bitDeLaLigne, int sansExists, String[] deMoi, int[] bitDeMoi, boolean[] possible) {

        int etats() {
            return possible.length;
        }
    }

    private static final Monde INDEPENDANT = new Monde(LIBRES, BIT_DES_LIBRES, 10, DE_MOI, BIT_DE_MOI, possibles(1 << 13, new int[0][]));
    // Chaque triplet de valeurs, par les bits de ses trois égalités ; ceux où `me` entre ne valent que s'il est connecté.
    private static final Monde LIE = new Monde(LIEES, BIT_DES_LIEES, LIEES.length, LIEES_A_MOI, BIT_DES_LIEES_A_MOI,
            possibles(1 << 14, new int[][] {{2, 3, 4}, {2, 5, 6}, {3, 6, 7}, {4, 5, 7}, {8, 9, 13}}));

    /** Deux égalités vraies d'un triplet et la troisième fausse : impossible. */
    private static boolean[] possibles(int etats, int[][] triplets) {
        boolean[] p = new boolean[etats];
        for (int s = 0; s < etats; s++) {
            p[s] = true;
            for (int[] t : triplets) {
                boolean avecMoi = t[1] >= 5 && t[1] <= 7;
                int vraies = 0;
                for (int b : t) {
                    vraies += bit(s, b) ? 1 : 0;
                }
                p[s] &= vraies != 2 || avecMoi && (s & CONNECTE) == 0;
            }
        }
        return p;
    }

    /** Une condition : son texte, et sa valeur dans chaque état. */
    private record E(Monde m, String texte, List<E> dedans, boolean[] vaut) {

        boolean toujours(boolean v) {
            for (int s = 0; s < vaut.length; s++) {
                if (m.possible[s] && vaut[s] != v) {
                    return false;
                }
            }
            return true;
        }
    }

    private static boolean bit(int etat, int bit) {
        return bit < 0 ? (etat >> ~bit & 1) == 0 : (etat >> bit & 1) == 1;
    }

    private static E atome(Monde m, Random h, boolean positif) {
        boolean moi = positif && h.nextInt(5) < 3;
        int k = h.nextInt(moi ? m.deMoi.length : positif ? m.deLaLigne.length : m.sansExists);
        boolean[] v = new boolean[m.etats()];
        for (int s = 0; s < v.length; s++) {
            v[s] = moi ? (s & CONNECTE) != 0 && bit(s, m.bitDeMoi[k]) : bit(s, m.bitDeLaLigne[k]);
        }
        return new E(m, moi ? m.deMoi[k] : m.deLaLigne[k], List.of(), v);
    }

    /** positif : vrai là où ni `not` ni `==` n'est au-dessus (S005 et S008 y refusent `me` et `exists`). */
    private static E tirer(Monde m, Random h, int hauteur, boolean positif) {
        int k = hauteur == 0 ? 9 : h.nextInt(10);
        if (k >= 7) {
            return atome(m, h, positif);
        }
        List<E> l = new ArrayList<>();
        boolean[] v = new boolean[m.etats()];
        if (k < 5) {
            int n = 2 + h.nextInt(2);
            for (int i = 0; i < n; i++) {
                l.add(tirer(m, h, hauteur - 1, positif));
            }
            for (int s = 0; s < v.length; s++) {
                boolean et = true;
                boolean ou = false;
                for (E e : l) {
                    et &= e.vaut[s];
                    ou |= e.vaut[s];
                }
                v[s] = k < 3 ? et : ou;
            }
            return new E(m, "(" + String.join(k < 3 ? " and " : " or ", l.stream().map(E::texte).toList()) + ")", l, v);
        }
        l.add(tirer(m, h, hauteur - 1, false));
        if (k == 5) {
            for (int s = 0; s < v.length; s++) {
                v[s] = !l.get(0).vaut[s];
            }
            return new E(m, "(not " + l.get(0).texte + ")", l, v);
        }
        do {
            l.subList(1, l.size()).clear();
            l.add(tirer(m, h, hauteur - 1, false));
        } while (l.get(1).texte.equals(l.get(0).texte)); // `x == x` : refusé à part, par le contrôle des types
        boolean egal = h.nextBoolean();
        for (int s = 0; s < v.length; s++) {
            v[s] = (l.get(0).vaut[s] == l.get(1).vaut[s]) == egal;
        }
        return new E(m, "(" + l.get(0).texte + (egal ? " == " : " != ") + l.get(1).texte + ")", l, v);
    }

    /** Le morceau constant le plus à l'extérieur, le premier dans l'ordre de lecture ; null s'il n'y en a pas. */
    private static E constant(E e) {
        if (e.toujours(true) || e.toujours(false)) {
            return e;
        }
        for (E x : e.dedans) {
            E c = constant(x);
            if (c != null) {
                return c;
            }
        }
        return null;
    }

    private static final String TOUT = "tout connecte";
    private static final String DESIGNES = "designes";
    private static final String OUVERTE = "ouverte";
    private static final String FERMEE = "exige l'utilisateur";

    /** À qui s'ouvre cette table de vérité (ni toujours vraie, ni toujours fausse). */
    private static String classe(Monde m, boolean[] vaut) {
        boolean[] ouvre = new boolean[4];
        java.util.Arrays.fill(ouvre, true);
        for (int s = 0; s < vaut.length; s++) {
            if (vaut[s] && (s & CONNECTE) == 0) {
                return OUVERTE; // les états impossibles compris (voir la classe)
            }
            if (!vaut[s] && (s & CONNECTE) != 0 && m.possible[s]) {
                ouvre[(s & DE_L_UTILISATEUR) >> 10] = false;
            }
        }
        // 0 : ni chef ni banni, l'utilisateur tel qu'il s'inscrit.
        return ouvre[0] ? TOUT : ouvre[1] || ouvre[2] || ouvre[3] ? DESIGNES : FERMEE;
    }

    private static final int LIGNE_LUE = 34;
    private static final String AVANT = "table User {\n id: Id\n chef: Bool\n banni: Bool\n access read when id == me\n"
            + " access write when never\n access delete when never\n}\n"
            + "table Lien {\n id: Id\n t: Ref<T>\n u: Ref<User>\n access read when u == me\n access write when never\n"
            + " access delete when never\n}\n"
            + "table T {\n id: Id\n owner: Ref<User>\n f1: Bool\n f2: Bool\n f3: Bool\n f4: Bool\n f5: Bool\n f6: Bool\n"
            + " t1: Text<1..80>\n t2: Text<1..80>\n auteur: Ref<User>\n editeur: Ref<User>\n n1: Int\n n2: Int\n n3: Int\n";

    /** Le programme : T, la première règle dans la table, les autres chacune dans son `extend`. */
    private static String programme(String operation, boolean personnel, List<E> regles) {
        StringBuilder b = new StringBuilder(AVANT).append(personnel ? " mail: Email personal\n" : " mail: Email\n");
        b.append(" access ").append(operation).append(" when ").append(regles.get(0).texte).append('\n');
        for (String o : new String[] {"read", "write", "delete"}) {
            if (!o.equals(operation)) {
                b.append(" access ").append(o).append(" when never\n");
            }
        }
        b.append("}\n");
        for (E r : regles.subList(1, regles.size())) {
            b.append("extend T { access ").append(operation).append(" when ").append(r.texte).append(" }\n");
        }
        return b.toString();
    }

    /** Ce que le compilateur doit dire, une ligne par message : « code@ligne », avec ce qui le distingue. */
    private static List<String> attendu(boolean lecture, boolean personnel, List<E> regles) {
        List<String> l = new ArrayList<>();
        int n = regles.size();
        Monde m = regles.get(0).m;
        boolean[] reunie = new boolean[m.etats()];
        List<String> classes = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            E c = constant(regles.get(k));
            if (c != null) {
                l.add("T015@" + ligne(k) + (c == regles.get(k) ? " Cette règle répond " : " Ce morceau de la règle répond ")
                        + (c.toujours(true) ? "oui" : "non"));
                continue;
            }
            for (int s = 0; s < reunie.length; s++) {
                reunie[s] |= regles.get(k).vaut[s];
            }
            classes.add(classe(m, regles.get(k).vaut));
        }
        boolean saines = classes.size() == n; // une règle refusée : les autres sont jugées, pas l'ensemble
        if (saines && n > 1 && new E(m, "", List.of(), reunie).toujours(true)) {
            return List.of("T015@" + ligne(n - 1) + " réunies");
        }
        boolean lu = lecture && personnel;
        for (int k = 0, i = 0; k < n; k++) {
            if (constant(regles.get(k)) == null) {
                dire(l, classes.get(i++), ligne(k), lu);
            }
        }
        if (!saines) {
            return l;
        }
        boolean dite = classes.stream().anyMatch(c -> !c.equals(FERMEE));
        String ensemble = classe(m, reunie);
        // Une règle des seuls désignés ne cache pas que les règles réunies laissent passer tout connecté.
        if (n > 1 && (!dite || lu && ensemble.equals(TOUT) && !classes.contains(TOUT) && !classes.contains(OUVERTE))) {
            dire(l, ensemble, ligne(n - 1), lu);
        }
        return l;
    }

    private static void dire(List<String> l, String classe, int ligne, boolean lu) {
        switch (classe) {
            case OUVERTE -> l.add((lu ? "S010@" : "S002@") + ligne + " sans utilisateur connecté");
            case TOUT -> l.add((lu ? "S010@" : "S011@") + ligne + " tout utilisateur connecté");
            case DESIGNES -> {
                l.add("S011@" + ligne + " les utilisateurs désignés");
                if (lu) {
                    l.add("S012@" + ligne + " aux utilisateurs désignés");
                }
            }
            default -> {
            }
        }
    }

    private static int ligne(int k) {
        return k == 0 ? LIGNE_LUE : LIGNE_LUE + 3 + k;
    }

    private static final String[] DISTINGUE = {"Cette règle répond oui", "Cette règle répond non", "Ce morceau de la règle répond oui",
        "Ce morceau de la règle répond non", "sans utilisateur connecté", "tout utilisateur connecté", "les utilisateurs désignés",
        "aux utilisateurs désignés", "réunies"};

    private static List<String> dit(Resultat r) {
        List<String> l = new ArrayList<>();
        for (List<Diagnostic> ds : List.of(r.erreurs(), r.avertissements())) {
            for (Diagnostic d : ds) {
                if (d.code().equals("S002") && r.erreurs().stream().anyMatch(e -> e.code().equals("S010")
                        && e.position().ligne() == d.position().ligne())) {
                    continue; // la même règle, déjà refusée par S010
                }
                String quoi = "";
                for (String m : DISTINGUE) {
                    if (d.message().contains(m) && (!m.equals("réunies") || d.code().equals("T015"))) {
                        quoi = " " + m;
                        break;
                    }
                }
                l.add(d.code() + "@" + d.position().ligne() + quoi);
            }
        }
        return l;
    }

    private static final String[] OPERATIONS = {"read", "read", "write", "delete"};

    public void testChaqueRegleTireeAuHasardEstClasseeCommeLeCalculADart() {
        java.util.Map<String, Integer> vus = jouer(INDEPENDANT);
        Verif.vrai(vus.size() == 11, "chaque verdict au moins une fois : " + vus);
    }

    /** le même jugement quand les valeurs comparées sont liées par la transitivité de `==`. */
    public void testLaTransitiviteDesEgalitesEstVueCommeParLeCalculADart() {
        java.util.Map<String, Integer> vus = jouer(LIE);
        Verif.vrai(vus.size() == 11, "chaque verdict au moins une fois : " + vus);
    }

    public void testLesExemplesDeLaTransitivite() {
        String qui = "exists User(id == me, chef == false)";
        for (String morceau : List.of("(owner != auteur or auteur != editeur or owner == editeur)", "(n1 != n2 or n2 != n3 or n1 == n3)",
                "(owner != auteur or auteur != editeur or editeur != relu or owner == relu)")) {
            Resultat r = Outils.compiler(ecrire(qui + " and " + morceau));
            Verif.egal(List.of("T015@35 Ce morceau de la règle répond oui"), dit(r), morceau + " : " + r.erreurs());
        }
        Resultat jamais = Outils.compiler(ecrire("owner == me and auteur == me and owner != auteur"));
        Verif.egal(List.of("T015@35 Cette règle répond non"), dit(jamais), "toujours faux : " + jamais.erreurs());
        // Aucun morceau n'est constant : la règle entière vaut `exists User(id == me, chef == false)`, refusée (S010).
        Resultat reparti = Outils.compiler(ecrire(qui + " and owner != auteur or " + qui + " and auteur != editeur or " + qui
                + " and owner == editeur"));
        Verif.egal(List.of("S010@35 tout utilisateur connecté"), dit(reparti), "réparti : " + reparti.erreurs());
        // Un cas impossible l'ouvrait sans utilisateur : la règle est refusée.
        Resultat garde = Outils.compiler(ecrire("owner == auteur and (auteur == editeur and owner != editeur or owner == me)"));
        Verif.egal(List.of("S010@35 sans utilisateur connecté"), dit(garde), "gardé : " + garde.erreurs());
        Resultat champs = Outils.compiler(ecrire(qui + " and (owner != auteur or owner.chef == auteur.chef)"));
        Verif.egal(List.of(), dit(champs), "les champs de deux lignes égales : " + champs.erreurs());
    }

    /** La table T, avec un champ personnel et une quatrième référence, lue sous cette condition. */
    private static String ecrire(String condition) {
        return AVANT.replace(" n3: Int\n", " n3: Int\n relu: Ref<User>\n") + " mail: Email personal\n access read when " + condition
                + "\n access write when never\n access delete when never\n}\n";
    }

    /** Le nombre de règles de chaque verdict, chacune jugée comme `attendu` le calcule. */
    private static java.util.Map<String, Integer> jouer(Monde m) {
        int nombre = Integer.getInteger("ouverture", 2500);
        Random h = new Random(Long.getLong("graine", 20261223L));
        java.util.Map<String, Integer> vus = new java.util.TreeMap<>();
        for (int i = 0; i < nombre; i++) {
            String operation = OPERATIONS[h.nextInt(OPERATIONS.length)];
            boolean personnel = h.nextBoolean();
            List<E> regles = new ArrayList<>();
            for (int n = h.nextInt(4) == 0 ? 2 + h.nextInt(2) : 1; n > 0; n--) {
                regles.add(tirer(m, h, 1 + h.nextInt(3), true));
            }
            String source = programme(operation, personnel, regles);
            Resultat r = Outils.compiler(source);
            List<String> attendu = new ArrayList<>(attendu(operation.equals("read"), personnel, regles));
            List<String> vu = dit(r);
            java.util.Collections.sort(attendu);
            java.util.Collections.sort(vu);
            Verif.egal(attendu, vu, "tirage " + i + " : " + r.erreurs() + r.avertissements() + "\n" + source.substring(AVANT.length()));
            vus.merge(attendu.isEmpty() ? "rien" : attendu.get(0).replaceAll("@[0-9]+", ""), 1, Integer::sum);
        }
        return vus;
    }
}
