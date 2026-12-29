package langage.semantique;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import langage.Limites;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoTable;
import langage.syntaxe.Afficheur;
import langage.syntaxe.Arbre;
import langage.syntaxe.Arbre.Booleen;
import langage.syntaxe.Arbre.Ceci;
import langage.syntaxe.Arbre.Chemin;
import langage.syntaxe.Arbre.Comparaison;
import langage.syntaxe.Arbre.Condition;
import langage.syntaxe.Arbre.Connecte;
import langage.syntaxe.Arbre.Et;
import langage.syntaxe.Arbre.Existe;
import langage.syntaxe.Arbre.Expr;
import langage.syntaxe.Arbre.Jamais;
import langage.syntaxe.Arbre.Moi;
import langage.syntaxe.Arbre.Non;
import langage.syntaxe.Arbre.Ou;
import langage.syntaxe.Arbre.Toujours;

/**
 * À qui une règle s'ouvre-t-elle ? Réponse calculée, pas devinée à la présence de `me`.
 *
 * Méthode : chaque condition élémentaire devient une variable vrai/faux (un « atome ») :
 * un champ Bool, une comparaison `a == b` entre deux valeurs, un `exists`. `a != b` est
 * la négation de l'atome `a == b` ; `x == true` vaut x, `x == false` vaut non x ; une
 * comparaison entre deux conditions est une équivalence. On essaie ensuite TOUTES les
 * combinaisons vrai/faux des atomes (table de vérité, 16 atomes au plus) :
 *
 *  - vraie dans tous les cas : tautologie (la règle vaut `always`) ;
 *  - fausse dans tous les cas : contradiction (la règle vaut `never`) ;
 *  - vraie dans un cas où tous les atomes qui dépendent de `me` sont faux : la règle peut
 *    laisser passer quelqu'un qui n'est pas connecté (« ouverte sans utilisateur ») ;
 *  - vraie, pour une certaine réponse aux `exists User(id == me, ...)` qui ne parlent pas de la
 *    ligne, dans tous les cas des autres atomes : elle laisse passer tout utilisateur connecté
 *    qui remplit une condition sur lui-même, quelle que soit la ligne : classée `connected` ;
 *  - sinon elle exige un utilisateur connecté.
 *
 * Sans utilisateur, `me` vaut NULL : toute comparaison avec `me` et tout `exists` qui
 * contient `me` répondent non. C'est pourquoi « atomes de `me` tous faux » représente
 * l'anonyme. (Le contrôle S005 garantit que `me` n'est jamais sous une négation.)
 *
 * Cette transitivité ne sert qu'à voir PLUS de règles constantes ou ouvertes à tout connecté : pour « ouverte sans
 * utilisateur », les cas d'avant restent comptés, pour qu'aucune règle refusée ne devienne acceptée.
 *
 * Limite assumée : les autres liens entre atomes ne sont pas vus (deux littéraux différents, un `exists` qui en implique un
 * autre). Le calcul peut donc dire « ouverte » pour une règle que ces liens ferment en réalité, ou ne pas voir qu'ils
 * rendent un morceau constant. Les vérités dues aux clés (`author.id == author`) sont refusées à part, par ControleDesRegles.
 */
public final class Ouverture {

    public enum Classe {
        /** `never`. */
        JAMAIS,
        /** `always`. */
        TOUJOURS,
        /** `connected`. */
        CONNECTE,
        /** Vraie dans tous les cas : refusée (T015). */
        TAUTOLOGIE,
        /** Fausse dans tous les cas : refusée (T015). */
        CONTRADICTION,
        /** Peut être vraie sans utilisateur connecté. */
        OUVERTE_SANS_UTILISATEUR,
        /** Ne peut être vraie que pour un utilisateur connecté. */
        EXIGE_L_UTILISATEUR,
        /** Plus de Limites.MAX_ATOMES conditions différentes : refusée (B005). */
        TROP_COMPLEXE
    }

    // Motifs des six premiers atomes dans un mot de 64 cas : le bit j est à 1 si le bit i de j est à 1.
    private static final long[] MOTIFS = {
        0xAAAAAAAAAAAAAAAAL, 0xCCCCCCCCCCCCCCCCL, 0xF0F0F0F0F0F0F0F0L,
        0xFF00FF00FF00FF00L, 0xFFFF0000FFFF0000L, 0xFFFFFFFF00000000L,
    };

    private final Modele modele;
    private final InfoTable table;
    /** forme canonique de l'atome -> son numéro. */
    private final Map<String, Integer> atomes = new LinkedHashMap<>();
    private final List<Boolean> dependDeMoi = new ArrayList<>();
    /** Les atomes `exists User(id == me, ...)` qui ne disent rien de la ligne (voir neParleQueDeLUtilisateur). */
    private final java.util.Set<Integer> atomesDeLUtilisateur = new java.util.TreeSet<>();
    private boolean tropDAtomes;
    private final Map<Integer, String> tableDeLExists = new LinkedHashMap<>();
    private final Map<Integer, Map<String, String>> conditionsDeLExists = new LinkedHashMap<>();
    /** Les atomes `exists` dont la clé désigne UNE ligne existante (`id == this`, `id == author`) ou `me`. */
    private final Map<Integer, Boolean> cleSurMoi = new LinkedHashMap<>();
    /** chaque égalité entre deux valeurs différentes : valeur -> autre valeur -> numéro de l'atome. */
    private final Map<String, Map<String, Integer>> egalites = new java.util.TreeMap<>();
    /** Les cas possibles de la table de vérité (tous, sauf ceux qu'interdisent les atomes liés). */
    private long[] possible;
    /** le `exists User(id == me, ...)` de chaque atome sur l'utilisateur seul. */
    private final Map<Integer, Existe> existeDeLUtilisateur = new LinkedHashMap<>();
    /** Les champs d'autorité (lus par les règles, `false` à l'inscription, que nul ne change) ; null : pas demandé. */
    private java.util.Set<String> autorite;
    private boolean ouvrePourLUtilisateurOrdinaire;
    private final java.util.Set<String> designants = new java.util.TreeSet<>();
    private final java.util.Set<String> defauts = new java.util.TreeSet<>();
    /** Nombre de mots de 64 cas de la table de vérité, fixé après le compte des atomes. */
    private int mots;

    private Ouverture(Modele modele, InfoTable table) {
        this.modele = modele;
        this.table = table;
    }

    /** La classe d'une règle seule. */
    public static Classe classer(Modele modele, InfoTable table, Expr condition) {
        if (condition instanceof Jamais) {
            return Classe.JAMAIS;
        }
        if (condition instanceof Toujours) {
            return Classe.TOUJOURS;
        }
        if (condition instanceof Connecte) {
            return Classe.CONNECTE;
        }
        return new Ouverture(modele, table).juger(List.of(condition));
    }

    /**
     * La classe de plusieurs règles réunies par OU (celles d'une même opération, `extend` compris).
     * Sert à voir une tautologie répartie sur deux règles : `flag` ici, `not flag` dans un `extend`.
     */
    public static Classe classerReunies(Modele modele, InfoTable table, List<Expr> conditions) {
        for (Expr condition : conditions) {
            if (condition instanceof Toujours) {
                return Classe.TOUJOURS; // dit en toutes lettres : déjà averti, rien à découvrir
            }
        }
        return new Ouverture(modele, table).juger(conditions);
    }

    private Classe juger(List<Expr> disjonction) {
        for (Expr e : disjonction) {
            valeur(e, false); // premier passage : compter les atomes
        }
        if (tropDAtomes) {
            return Classe.TROP_COMPLEXE;
        }
        int n = atomes.size();
        mots = n <= 6 ? 1 : 1 << (n - 6);
        long[] resultat = new long[mots];
        for (Expr e : disjonction) {
            long[] v = valeur(e, true);
            for (int k = 0; k < mots; k++) {
                resultat[k] |= v[k];
            }
        }
        long plein = n >= 6 ? -1L : (1L << (1 << n)) - 1;
        possible = possibles();
        long[] sansTransitivite = possible.clone();
        ecarterLesEgalitesIntransitives();
        boolean toujours = true;
        boolean jamais = true;
        boolean sansUtilisateur = false;
        // Les cas « anonymes » : ceux où chaque atome qui dépend de `me` est faux.
        long[] anonyme = constante(true);
        for (int i = 0; i < n; i++) {
            if (dependDeMoi.get(i)) {
                long[] a = atome(i);
                for (int k = 0; k < mots; k++) {
                    anonyme[k] &= ~a[k];
                }
            }
        }
        for (int k = 0; k < mots; k++) {
            long possibles = possible[k] & plein;
            long cas = resultat[k] & possibles;
            toujours &= cas == possibles;
            jamais &= cas == 0;
            // les cas d'avant la transitivité, pour ne rien accepter de plus.
            sansUtilisateur |= (resultat[k] & sansTransitivite[k] & plein & anonyme[k]) != 0;
        }
        if (toujours) {
            return Classe.TAUTOLOGIE;
        }
        if (jamais) {
            return Classe.CONTRADICTION;
        }
        if (sansUtilisateur) {
            return Classe.OUVERTE_SANS_UTILISATEUR;
        }
        return pourUnUtilisateurToutesLesLignes(resultat) ? Classe.CONNECTE : Classe.EXIGE_L_UTILISATEUR;
    }

    /**
     * Vrai s'il existe une réponse aux questions sur l'utilisateur seul (`exists User(id == me, ...)` sans rien de la
     * ligne) pour laquelle la règle dit oui QUELLES QUE SOIENT les autres conditions : un utilisateur connecté qui
     * remplit cette condition sur lui-même passe alors pour toutes les lignes. `author == me or exists User(id == me,
     * banned == false)` : tout utilisateur non banni lit tout.
     */
    private boolean pourUnUtilisateurToutesLesLignes(long[] resultat) {
        if (atomesDeLUtilisateur.isEmpty()) {
            return false;
        }
        int n = atomes.size();
        int masque = 0;
        for (int i : atomesDeLUtilisateur) {
            masque |= 1 << i;
        }
        int cas = 1 << n;
        modele.preuve.compter(cas / 64);
        boolean[] refuse = new boolean[cas];
        boolean[] existe = new boolean[cas];
        for (int c = 0; c < cas; c++) {
            if (((possible[c >>> 6] >>> (c & 63)) & 1L) == 0) {
                continue; // un cas impossible (atomes liés) ne compte pas
            }
            existe[c & masque] = true;
            if (((resultat[c >>> 6] >>> (c & 63)) & 1L) == 0) {
                refuse[c & masque] = true;
            }
        }
        boolean ouvre = false;
        for (int c = 0; c < cas; c++) {
            if ((c & ~masque) != 0 || !existe[c] || refuse[c]) {
                continue;
            }
            ouvre = true;
            if (autorite == null) {
                break;
            }
            // cette réponse est-elle celle d'un utilisateur ordinaire (champs d'autorité à `false`) ?
            boolean ordinaire = true;
            for (int i : atomesDeLUtilisateur) {
                Boolean parDefaut = valeurParDefaut(existeDeLUtilisateur.get(i));
                if (parDefaut != null && parDefaut != (((c >>> i) & 1) == 1)) {
                    ordinaire = false;
                }
                if (((c >>> i) & 1) == 1) {
                    designants.addAll(champsA(existeDeLUtilisateur.get(i), "true"));
                }
            }
            ouvrePourLUtilisateurOrdinaire |= ordinaire;
            if (ordinaire) {
                for (int i : atomesDeLUtilisateur) {
                    if (((c >>> i) & 1) == 1) {
                        defauts.addAll(champsA(existeDeLUtilisateur.get(i), "false"));
                    }
                }
            }
        }
        return ouvre;
    }

    /** Ce que dit un `exists User(id == me, ...)` pour un utilisateur ordinaire ; null si ça dépend d'un champ libre. */
    private Boolean valeurParDefaut(Existe ex) {
        InfoTable utilisateurs = modele.tables.get(Modele.TABLE_DES_UTILISATEURS);
        boolean libre = false;
        for (Condition c : ex.conditions()) {
            if (c.champ().equals(utilisateurs.cle.nom())) {
                continue;
            }
            String forme = Formes.forme(modele, table, c.valeur());
            if (!autorite.contains(c.champ()) || !(forme.equals("true") || forme.equals("false"))) {
                libre = true;
            } else if (forme.equals("true")) {
                return Boolean.FALSE;
            }
        }
        return libre ? null : Boolean.TRUE;
    }

    private java.util.List<String> champsA(Existe ex, String valeur) {
        java.util.List<String> noms = new ArrayList<>();
        for (Condition c : ex.conditions()) {
            if (autorite.contains(c.champ()) && Formes.forme(modele, table, c.valeur()).equals(valeur)) {
                noms.add(c.champ());
            }
        }
        return noms;
    }

    /**
     * pour une règle (ou des règles réunies) classée `connected` à cause d'un `exists User(id == me, ...)` : qui passe
     * pour toutes les lignes ? `ordinaire` : un utilisateur dont les champs d'autorité valent `false` (leur valeur à
     * l'inscription, qu'il ne peut changer), donc chacun ; sinon seulement ceux qu'un administrateur a désignés, et
     * `designants` nomme les champs d'autorité à `true` qui le permettent.
     */
    public record Portee(boolean ordinaire, java.util.List<String> designants, java.util.List<String> defauts) {
    }

    /** Dit si ces conditions ouvrent la table à un utilisateur ordinaire, et qui elles désignent. */
    public static Portee portee(Modele modele, InfoTable table, List<Expr> conditions, java.util.Set<String> autorite) {
        Ouverture o = new Ouverture(modele, table);
        o.autorite = autorite;
        Classe c = o.juger(conditions);
        if (c != Classe.CONNECTE) {
            return new Portee(true, List.of(), List.of());
        }
        return new Portee(o.ouvrePourLUtilisateurOrdinaire, List.copyOf(o.designants), List.copyOf(o.defauts));
    }

    /**
     * Vrai pour `exists User(id == me, autre == ...)` : la clé comparée à `me`, et au moins un autre
     * champ. Cette forme interroge l'utilisateur connecté, pas la ligne (exception du contrôle S007).
     */
    public static boolean interrogeLUtilisateur(Modele modele, Existe ex) {
        InfoTable utilisateurs = modele.tables.get(Modele.TABLE_DES_UTILISATEURS);
        if (utilisateurs == null || utilisateurs.cle == null || !ex.table().equals(utilisateurs.nom())) {
            return false;
        }
        boolean cleEgaleMoi = false;
        boolean autreChamp = false;
        for (Condition c : ex.conditions()) {
            if (c.champ().equals(utilisateurs.cle.nom())) {
                cleEgaleMoi |= c.valeur() instanceof Moi;
            } else {
                autreChamp = true;
            }
        }
        return cleEgaleMoi && autreChamp;
    }

    /**
     * Vrai pour un `exists User(id == me, ...)` dont aucune valeur ne mentionne la ligne (ni `this`, ni
     * un de ses champs) : sa réponse est la même pour toutes les lignes, elle ne dépend que de l'utilisateur.
     */
    public static boolean neParleQueDeLUtilisateur(Modele modele, Existe ex) {
        if (!interrogeLUtilisateur(modele, ex)) {
            return false;
        }
        boolean[] ligne = {false};
        for (Condition c : ex.conditions()) {
            Arbre.parcourir(c.valeur(), x -> {
                if (x instanceof Ceci || x instanceof Chemin || x instanceof Existe) {
                    ligne[0] = true;
                }
            });
        }
        return !ligne[0];
    }

    // ------------------------------------------------------------------ la formule

    /**
     * La table de vérité de e (si calcul est vrai), ou seulement l'inscription de ses atomes
     * (si calcul est faux : rend null). La récursion est bornée par la profondeur du source.
     */
    private long[] valeur(Expr e, boolean calcul) {
        modele.preuve.compter(1 + mots / 16); // au premier passage, `mots` vaut 0
        if (e instanceof Jamais) {
            return calcul ? constante(false) : null;
        }
        if (e instanceof Toujours) {
            return calcul ? constante(true) : null;
        }
        if (e instanceof Connecte) {
            return feuille("connected", true, calcul);
        }
        if (e instanceof Booleen b) {
            return calcul ? constante(b.valeur()) : null;
        }
        if (e instanceof Non n) {
            long[] v = valeur(n.operande(), calcul);
            if (calcul) {
                for (int k = 0; k < mots; k++) {
                    v[k] = ~v[k];
                }
            }
            return v;
        }
        if (e instanceof Et et) {
            return reunir(et.operandes(), true, calcul);
        }
        if (e instanceof Ou ou) {
            return reunir(ou.operandes(), false, calcul);
        }
        if (e instanceof Comparaison c) {
            if (estCondition(c.gauche()) && estCondition(c.droite())) {
                // Deux conditions comparées : « == » est une équivalence, « != » un ou exclusif.
                long[] g = valeur(c.gauche(), calcul);
                long[] d = valeur(c.droite(), calcul);
                if (calcul) {
                    for (int k = 0; k < mots; k++) {
                        g[k] = c.egal() ? ~(g[k] ^ d[k]) : g[k] ^ d[k];
                    }
                }
                return g;
            }
            // Deux valeurs comparées : un atome, le même dans les deux sens d'écriture.
            String g = Formes.forme(modele, table, c.gauche());
            String d = Formes.forme(modele, table, c.droite());
            String cle = g.compareTo(d) <= 0 ? g + " == " + d : d + " == " + g;
            long[] v = feuille(cle, contientMoi(c), calcul);
            if (!calcul && atomes.containsKey(cle) && !g.equals(d)) {
                egalites.computeIfAbsent(g, x -> new java.util.TreeMap<>()).put(d, atomes.get(cle));
                egalites.computeIfAbsent(d, x -> new java.util.TreeMap<>()).put(g, atomes.get(cle));
            }
            if (calcul && !c.egal()) {
                for (int k = 0; k < mots; k++) {
                    v[k] = ~v[k];
                }
            }
            return v;
        }
        if (e instanceof Existe ex) {
            List<String> conditions = new ArrayList<>();
            for (Condition c : ex.conditions()) {
                conditions.add(c.champ() + " == " + Formes.forme(modele, table, c.valeur()));
            }
            conditions.sort(null); // l'ordre des conditions d'un exists ne change pas son sens
            String cle = "exists " + ex.table() + "(" + String.join(", ", conditions) + ")";
            long[] v = feuille(cle, contientMoi(ex), calcul);
            if (!calcul && atomes.containsKey(cle) && neParleQueDeLUtilisateur(modele, ex)) {
                atomesDeLUtilisateur.add(atomes.get(cle));
                existeDeLUtilisateur.put(atomes.get(cle), ex);
            }
            if (!calcul && atomes.containsKey(cle)) {
                noterLExists(atomes.get(cle), ex);
            }
            return v;
        }
        // Un champ (Bool s'il est bien typé), ou une valeur mal placée déjà refusée ailleurs.
        return feuille(Formes.forme(modele, table, e), contientMoi(e), calcul);
    }

    /**
     * Retient un `exists` dont une condition porte sur la clé de sa table et désigne une seule ligne : `this`
     * (dans une règle de la même table), une référence vers cette table (`author`, `author.id`), ou `me`.
     */
    private void noterLExists(int numero, Existe ex) {
        InfoTable cible = modele.tables.get(ex.table());
        if (cible == null || cible.cle == null || tableDeLExists.containsKey(numero)) {
            return;
        }
        Map<String, String> conditions = new java.util.TreeMap<>();
        Boolean surMoi = null;
        for (Condition c : ex.conditions()) {
            String forme = Formes.forme(modele, table, c.valeur());
            if (conditions.put(c.champ(), forme) != null) {
                return; // un champ deux fois : on ne raisonne pas dessus
            }
            if (c.champ().equals(cible.cle.nom())) {
                if (c.valeur() instanceof Moi) {
                    surMoi = cible.nom().equals(Modele.TABLE_DES_UTILISATEURS) ? Boolean.TRUE : null;
                } else if (designeUneLigneDe(c.valeur(), cible)) {
                    surMoi = Boolean.FALSE;
                }
            }
        }
        if (surMoi != null) {
            tableDeLExists.put(numero, cible.nom());
            conditionsDeLExists.put(numero, conditions);
            cleSurMoi.put(numero, surMoi);
        }
    }

    /** Vrai si la valeur désigne une ligne existante de la cible : `this`, ou une référence (ou sa clé) vers elle. */
    private boolean designeUneLigneDe(Expr valeur, InfoTable cible) {
        if (valeur instanceof Ceci) {
            return cible == table;
        }
        if (valeur instanceof Chemin c) {
            List<InfoChamp> champs = modele.resoudreChemin(table, c, null);
            if (champs == null) {
                return false;
            }
            InfoChamp dernier = champs.get(champs.size() - 1);
            if (dernier.type.genre == Type.Genre.REF) {
                return cible.nom().equals(dernier.type.table);
            }
            return dernier.type.genre == Type.Genre.ID && dernier.table == cible;
        }
        return false;
    }

    /**
     * Une ligne n'a qu'une valeur : les deux ne sont jamais vrais ensemble. Si la ligne existe forcément (la ligne
     * elle-même, ou une référence, toujours remplie), l'un des deux est vrai : `exists User(id == owner, banned ==
     * false) or exists User(id == owner, banned == true)` ne dit rien. C'est la même hypothèse que T015 pour `exists
     * T(id == author)` : la ligne désignée est lisible ; une règle de lecture plus fermée sur cette table peut rendre
     * les deux faux à l'exécution, et le calcul avertit alors à tort (jamais l'inverse). Pour `me`, l'utilisateur peut
     * ne pas avoir de ligne (ou ne pas être connecté) : seule l'exclusion vaut.
     */
    private long[] possibles() {
        long[] p = constante(true);
        List<Integer> numeros = new ArrayList<>(tableDeLExists.keySet());
        for (int x = 0; x < numeros.size(); x++) {
            for (int y = x + 1; y < numeros.size(); y++) {
                modele.preuve.compter(1 + mots / 16);
                int i = numeros.get(x);
                int j = numeros.get(y);
                if (!tableDeLExists.get(i).equals(tableDeLExists.get(j))) {
                    continue;
                }
                Map<String, String> a = conditionsDeLExists.get(i);
                Map<String, String> b = conditionsDeLExists.get(j);
                if (!a.keySet().equals(b.keySet())) {
                    continue;
                }
                String different = null;
                int nb = 0;
                for (String champ : a.keySet()) {
                    if (!a.get(champ).equals(b.get(champ))) {
                        different = champ;
                        nb++;
                    }
                }
                InfoTable cible = modele.tables.get(tableDeLExists.get(i));
                InfoChamp champ = nb == 1 ? cible.champs.get(different) : null;
                if (champ == null || champ.type.genre != Type.Genre.BOOL
                        || !java.util.Set.of(a.get(different), b.get(different)).equals(java.util.Set.of("true", "false"))) {
                    continue;
                }
                long[] ai = atome(i);
                long[] aj = atome(j);
                boolean surMoi = cleSurMoi.get(i);
                for (int k = 0; k < mots; k++) {
                    p[k] &= surMoi ? ~(ai[k] & aj[k]) : (ai[k] ^ aj[k]);
                }
            }
        }
        return p;
    }

    /**
     * Seuls les cycles sans corde sont parcourus : une corde coupe le cycle en deux plus petits, dont l'un a déjà
     * exactement une égalité fausse. Il y a au plus Limites.MAX_ATOMES égalités, donc peu de cycles.
     */
    private void ecarterLesEgalitesIntransitives() {
        for (String depart : egalites.keySet()) {
            List<String> chemin = new ArrayList<>(List.of(depart));
            suivreLeCycle(chemin, new ArrayList<>());
        }
    }

    /** Prolonge ce chemin sans corde d'une valeur, plus grande que la première (chaque cycle n'est vu que de sa plus petite). */
    private void suivreLeCycle(List<String> chemin, List<Integer> aretes) {
        String premier = chemin.get(0);
        for (Map.Entry<String, Integer> e : egalites.get(chemin.get(chemin.size() - 1)).entrySet()) {
            String v = e.getKey();
            modele.preuve.compter(1);
            if (v.compareTo(premier) <= 0 || chemin.contains(v)) {
                continue;
            }
            Map<String, Integer> voisins = egalites.get(v);
            boolean corde = false;
            for (int k = 1; k < chemin.size() - 1; k++) {
                corde |= voisins.containsKey(chemin.get(k));
            }
            if (corde) {
                continue;
            }
            aretes.add(e.getValue());
            Integer retour = chemin.size() >= 2 ? voisins.get(premier) : null;
            if (retour == null) {
                chemin.add(v);
                suivreLeCycle(chemin, aretes);
                chemin.remove(chemin.size() - 1);
            } else if (chemin.get(1).compareTo(v) < 0) { // l'autre sens du même cycle est vu aussi : un seul suffit
                aretes.add(retour);
                ecarterUneSeuleFausse(aretes);
                aretes.remove(aretes.size() - 1);
            }
            aretes.remove(aretes.size() - 1);
        }
    }

    /** Les cas où exactement une de ces égalités est fausse n'existent pas. */
    private void ecarterUneSeuleFausse(List<Integer> aretes) {
        modele.preuve.compter(aretes.size() * (1L + mots / 16));
        long[] aucune = constante(true);
        long[] une = constante(false);
        for (int i : aretes) {
            long[] a = atome(i);
            for (int k = 0; k < mots; k++) {
                une[k] = une[k] & a[k] | aucune[k] & ~a[k];
                aucune[k] &= a[k];
            }
        }
        for (int k = 0; k < mots; k++) {
            possible[k] &= ~une[k];
        }
    }

    private long[] reunir(List<Expr> operandes, boolean et, boolean calcul) {
        long[] resultat = calcul ? constante(et) : null;
        for (Expr o : operandes) {
            long[] v = valeur(o, calcul);
            if (calcul) {
                for (int k = 0; k < mots; k++) {
                    resultat[k] = et ? resultat[k] & v[k] : resultat[k] | v[k];
                }
            }
        }
        return resultat;
    }

    /** Vrai si e répond par oui ou par non (et se décompose donc en formule). */
    private boolean estCondition(Expr e) {
        if (e instanceof Chemin c) {
            Type type = modele.typeDuChemin(table, c);
            return type != null && type.genre == Type.Genre.BOOL;
        }
        return e instanceof Booleen || e instanceof Comparaison || e instanceof Non || e instanceof Et
                || e instanceof Ou || e instanceof Existe;
    }

    private static boolean contientMoi(Expr e) {
        boolean[] moi = {false};
        Arbre.parcourir(e, x -> {
            if (x instanceof Moi) {
                moi[0] = true;
            }
        });
        return moi[0];
    }

    private long[] feuille(String cle, boolean moi, boolean calcul) {
        Integer numero = atomes.get(cle);
        if (numero == null) {
            if (calcul) {
                throw new IllegalStateException("atome inconnu au second passage");
            }
            if (atomes.size() >= Limites.MAX_ATOMES) {
                tropDAtomes = true;
                return null;
            }
            numero = atomes.size();
            atomes.put(cle, numero);
            dependDeMoi.add(moi);
        } else if (moi && !calcul) {
            dependDeMoi.set(numero, true);
        }
        return calcul ? atome(numero) : null;
    }

    private long[] atome(int i) {
        long[] v = new long[mots];
        if (i < 6) {
            Arrays.fill(v, MOTIFS[i]);
        } else {
            for (int k = 0; k < mots; k++) {
                v[k] = ((k >> (i - 6)) & 1) == 1 ? -1L : 0L;
            }
        }
        return v;
    }

    private long[] constante(boolean vrai) {
        long[] v = new long[mots];
        if (vrai) {
            Arrays.fill(v, -1L);
        }
        return v;
    }

    // ------------------------------------------------------------------ formes canoniques

    /** Les formes canoniques des valeurs : deux écritures de la même chose donnent le même texte. */
    public static final class Formes {

        private Formes() {
        }

        /**
         * `this` et la clé de la table sont la même chose ; `author.id` (la clé de la ligne
         * désignée par `author`) et `author` aussi. Tout le reste garde sa forme source canonique.
         */
        public static String forme(Modele modele, InfoTable table, Expr e) {
            modele.preuve.compter(1);
            if (e instanceof Ceci) {
                return "this";
            }
            if (e instanceof Chemin c) {
                List<InfoChamp> champs = modele.resoudreChemin(table, c, null);
                if (champs == null) {
                    return Afficheur.source(e);
                }
                int fin = champs.size();
                if (champs.get(fin - 1).type.genre == Type.Genre.ID) {
                    fin--; // la clé de la ligne désignée, c'est cette ligne
                }
                if (fin == 0) {
                    return "this";
                }
                StringBuilder sb = new StringBuilder();
                for (int k = 0; k < fin; k++) {
                    sb.append(k == 0 ? "" : ".").append(champs.get(k).nom());
                }
                return sb.toString();
            }
            String texte = Afficheur.source(e);
            modele.preuve.compter(texte.length() / 16);
            return texte;
        }
    }
}
