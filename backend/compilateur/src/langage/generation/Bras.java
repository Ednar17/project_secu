package langage.generation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import langage.Limites;
import langage.diagnostic.Echappement;
import langage.diagnostic.Position;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Type;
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
import langage.syntaxe.Arbre.Operation;
import langage.syntaxe.Arbre.Ou;
import langage.syntaxe.Arbre.Toujours;

/**
 * Sans cela, la base parcourt la table dans l'ordre de la clé et jette une à une les lignes que la règle cache :
 * une page coûte la taille de ce qui est caché.
 *
 * Un bras ne DÉCIDE rien : la politique de la table reste appliquée à chaque ligne qu'il propose (et celle de la table
 * d'un `exists` à chaque ligne qu'il y lit). Un bras faux ne peut donc que cacher une ligne, jamais en montrer une.
 *
 * Un cas de la règle a un bras s'il est :
 * - une conjonction d'atomes sur les colonnes de la table : `champ == me`, un `Bool`, ou `not` un `Bool` ;
 * - un `exists T(champ == this, ...)` seul, dont les autres conditions sont `champ == me` (au moins une) ou un `Bool`
 *   comparé à `true` ou à `false`, et dont la règle de lecture de T montre à `me` toute ligne ainsi désignée (montrees).
 *   Tout autre cas (`always`, `connected`, un chemin à travers une référence, un `exists` joint à autre chose), ou plus de
 *   MAX_BRAS cas : la table garde la requête d'une seule pièce, juste elle aussi, mais dont le coût suit les lignes cachées. Une
 *   table qu'une route rend page par page n'a cette requête que si sa règle ne cache rien (`always`, `connected`) ou cache
 *   tout (`never`) ; sinon le source est refusé (S016, sansBras).
 *
 * le coût d'une page ne suit pas non plus le nombre de lignes de T qui me désignent (les partages que j'ai reçus).
 * Trois choses le tiennent ensemble : le bras d'un `exists` va d'une clé à la clé suivante, une recherche dans
 * l'index à chaque fois (requête) ; la politique cherche sa ligne une par une, jamais en les lisant toutes
 * (GenerateurSql, OFFSET 0) ; et aucune des lignes de T que l'une ou l'autre parcourt n'est cachée (montrées). La
 * borne est écrite par recherches.
 */
public final class Bras {

    private Bras() {
    }

    /** Au-delà, la requête d'une seule pièce : chaque bras lit jusqu'à une page. */
    public static final int MAX_BRAS = 8;
    /** Le nombre de colonnes qu'un index de PostgreSQL admet. */
    static final int MAX_COLONNES_D_UN_INDEX = 32;

    /**
     * Un cas de la règle. `table` et `lien` : la table de l'`exists` et son champ comparé à `this`, ou null pour un cas
     * sur la table même. `atomes` : `author=me`, `public` ou `!public`, ceux de `me` d'abord, dans l'ordre d'un index.
     */
    record Cas(String table, String lien, List<String> atomes) {
        String ecrit() {
            String a = String.join(",", atomes);
            return table == null ? a : table + "(" + lien + "," + a + ")";
        }

        /** Les colonnes de l'index que ce bras parcourt : ses atomes, puis la clé qui donne l'ordre. */
        List<String> colonnes(String cle) {
            Set<String> l = new LinkedHashSet<>();
            for (String a : atomes) {
                l.add(a.startsWith("!") ? a.substring(1) : a.endsWith(MOI) ? a.substring(0, a.length() - MOI.length()) : a);
            }
            l.add(table == null ? cle : lien);
            return List.copyOf(l);
        }
    }

    private static final String MOI = "=me";

    /** Les cas de la règle de lecture d'une table, chacun une fois ; vide si l'un n'a pas de bras (voir la classe). */
    static List<Cas> de(Modele modele, InfoTable table) {
        Set<Cas> cas = new LinkedHashSet<>();
        for (InfoRegle r : table.regles(Operation.READ)) {
            if (!ajouter(cas, r.regle.condition(), modele, table)) {
                return List.of();
            }
        }
        return cas.size() > MAX_BRAS ? List.of() : List.copyOf(cas);
    }

    /** Le champ « bras » de la ligne `page` du manifeste : `public;author=me;Share(note,with=me)`, ou `-` sans bras. */
    public static String ecrits(Modele modele, InfoTable table) {
        List<String> l = new ArrayList<>();
        for (Cas c : de(modele, table)) {
            l.add(c.ecrit());
        }
        return l.isEmpty() ? "-" : String.join(";", l);
    }

    /** Une règle de lecture qui ne se découpe pas : son premier cas en cause (null : trop de cas), et ce qui l'empêche. */
    public record SansBras(InfoRegle regle, Position cas, String raison) {
    }

    /**
     * S016 : ce qui empêche de découper la règle de lecture de cette table, au plus une fois par règle ; vide si
     * chaque cas a un bras, ou si l'un d'eux montre toute ligne à tout utilisateur connecté (`always`, `connected`) :
     * la règle entière ne cache alors rien, et la requête d'une seule pièce ne saute aucune ligne.
     */
    public static List<SansBras> sansBras(Modele modele, InfoTable table) {
        List<SansBras> l = new ArrayList<>();
        List<InfoRegle> regles = table.regles(Operation.READ);
        Set<Cas> admis = new LinkedHashSet<>();
        for (InfoRegle r : regles) {
            SansBras premier = null;
            for (Expr cas : casDe(r.regle.condition(), new ArrayList<>())) {
                if (cas instanceof Toujours || cas instanceof Connecte) {
                    return List.of();
                }
                if (premier == null && !ajouter(admis, cas, modele, table)) {
                    premier = new SansBras(r, cas.pos(), raison(cas, modele));
                }
            }
            if (premier != null) {
                l.add(premier);
            }
        }
        if (l.isEmpty() && !regles.isEmpty()) {
            Set<Cas> cas = new LinkedHashSet<>();
            for (InfoRegle r : regles) {
                ajouter(cas, r.regle.condition(), modele, table);
            }
            if (cas.size() > MAX_BRAS) {
                l.add(new SansBras(regles.get(regles.size() - 1), null, "la règle de lecture entière, `extend` compris, a "
                        + cas.size() + " cas"));
            }
        }
        return l;
    }

    private static List<Expr> casDe(Expr e, List<Expr> cas) {
        if (e instanceof Ou ou) {
            for (Expr o : ou.operandes()) {
                casDe(o, cas);
            }
        } else {
            cas.add(e);
        }
        return cas;
    }

    /** Pourquoi ce cas n'a pas de bras, pour le message de S016. */
    private static String raison(Expr cas, Modele modele) {
        if (cas instanceof Existe ex) {
            InfoTable cible = modele.tables.get(ex.table());
            String debut = "un `exists " + Echappement.source(ex.table()) + "(...)` ";
            boolean lien = false;
            boolean moi = false;
            for (Condition c : ex.conditions()) {
                boolean ceci = c.valeur() instanceof Ceci && !lien;
                lien |= ceci;
                moi |= c.valeur() instanceof Moi;
                if (!ceci && !atome(cible.champs.get(c.champ()), c.valeur(), true, new ArrayList<>(), new ArrayList<>())) {
                    return debut + "compare " + Echappement.nom(c.champ()) + " à autre chose que `me`, `true` ou `false`";
                }
            }
            if (lien && moi && existe(ex, modele) != null) {
                return debut + "parcourt des lignes que la règle de lecture de " + Echappement.nom(ex.table())
                        + " peut cacher à `me` : aucun de ses cas ne les montre toutes (il en faut un dont chaque condition est "
                        + "déjà dans l'`exists`, comme `access read when champ == me`)";
            }
            return debut + (!lien ? "n'a pas de champ comparé à `this`" : !moi ? "n'a pas de champ comparé à `me`"
                    : "a trop de conditions");
        }
        boolean[] vu = new boolean[3];
        Arbre.parcourir(cas, e -> {
            vu[0] |= e instanceof Existe;
            vu[1] |= e instanceof Ou || e instanceof Non n && n.operande() instanceof Et;
            vu[2] |= e instanceof Chemin c && c.segments().size() > 1;
        });
        return vu[0] ? "un cas joint un `exists` à une autre condition par `and`"
                : vu[1] ? "un cas a un `or`, ou un `not` d'un `and`, à l'intérieur de parenthèses"
                : vu[2] ? "un cas suit une référence (`champ.autre`) vers une autre table"
                : "un cas compare autre chose qu'un champ à `me`, ou qu'un champ `Bool` à `true` ou `false`";
    }

    private static boolean ajouter(Set<Cas> cas, Expr e, Modele modele, InfoTable table) {
        if (e instanceof Jamais) {
            return true;
        }
        if (e instanceof Ou ou) {
            for (Expr o : ou.operandes()) {
                if (!ajouter(cas, o, modele, table)) {
                    return false;
                }
            }
            return true;
        }
        Cas c = e instanceof Existe ex ? existe(ex, modele) : propre(e, table);
        // Un cas déjà admis ne se juge pas deux fois : dix mille `exists` répétés ne relisent pas dix mille fois l'autre règle.
        if (c != null && c.table() != null && !cas.contains(c) && !montrees(modele.tables.get(c.table()), c.atomes())) {
            return false;
        }
        return c != null && (cas.add(c) || true);
    }

    private static Cas propre(Expr e, InfoTable table) {
        List<String> moi = new ArrayList<>();
        List<String> bools = new ArrayList<>();
        for (Expr o : e instanceof Et et ? et.operandes() : List.of(e)) {
            boolean oui = true;
            Expr x = o;
            while (x instanceof Non n) {
                oui = !oui;
                x = n.operande();
            }
            if (x instanceof Comparaison c) {
                boolean aDroite = c.gauche() instanceof Chemin;
                Expr autre = aDroite ? c.droite() : c.gauche();
                InfoChamp champ = champ(aDroite ? c.gauche() : c.droite(), table);
                if (champ == null || !atome(champ, autre, oui == c.egal(), moi, bools)) {
                    return null;
                }
            } else {
                InfoChamp champ = champ(x, table);
                if (champ == null || champ.type.genre != Type.Genre.BOOL) {
                    return null;
                }
                bools.add((oui ? "" : "!") + champ.nom());
            }
        }
        return cas(null, null, moi, bools);
    }

    private static Cas existe(Existe ex, Modele modele) {
        InfoTable cible = modele.tables.get(ex.table());
        String lien = null;
        List<String> moi = new ArrayList<>();
        List<String> bools = new ArrayList<>();
        for (Condition c : ex.conditions()) {
            InfoChamp champ = cible.champs.get(c.champ());
            if (c.valeur() instanceof Ceci && lien == null && champ.type.genre == Type.Genre.REF) {
                lien = champ.nom();
            } else if (!atome(champ, c.valeur(), true, moi, bools)) {
                return null;
            }
        }
        return lien == null || moi.isEmpty() ? null : cas(cible.nom(), lien, moi, bools);
    }

    /**
     * vrai si la règle de lecture de la table montre à `me` TOUTE ligne qui a ces atomes : l'un de ses cas est
     * `always` ou `connected`, ou n'a que des conditions prises parmi eux. Sinon des lignes qui me désignent peuvent
     * m'être cachées : la base les lirait et les jetterait une à une, sans borne, et c'est un autre qui les crée.
     */
    private static boolean montrees(InfoTable table, List<String> atomes) {
        for (InfoRegle r : table.regles(Operation.READ)) {
            for (Expr e : casDe(r.regle.condition(), new ArrayList<>())) {
                if (e instanceof Toujours || e instanceof Connecte) {
                    return true;
                }
                Cas c = e instanceof Existe || e instanceof Jamais ? null : propre(e, table);
                if (c != null && atomes.containsAll(c.atomes())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Range `champ == valeur` (ou `!=` si `egal` est faux) parmi les atomes ; faux si ce n'en est pas un. */
    private static boolean atome(InfoChamp champ, Expr valeur, boolean egal, List<String> moi, List<String> bools) {
        if (valeur instanceof Moi && egal && champ.type.genre == Type.Genre.REF) {
            moi.add(champ.nom() + MOI);
            return true;
        }
        if (valeur instanceof Booleen b && champ.type.genre == Type.Genre.BOOL) {
            bools.add((b.valeur() == egal ? "" : "!") + champ.nom());
            return true;
        }
        return false;
    }

    private static Cas cas(String table, String lien, List<String> moi, List<String> bools) {
        Set<String> atomes = new LinkedHashSet<>(moi);
        atomes.addAll(bools);
        return atomes.size() >= MAX_COLONNES_D_UN_INDEX ? null : new Cas(table, lien, List.copyOf(atomes));
    }

    private static InfoChamp champ(Expr e, InfoTable table) {
        return e instanceof Chemin c && c.segments().size() == 1 ? table.champs.get(c.segments().get(0).nom()) : null;
    }

    // ------------------------------------------------------------------ la requête

    /**
     * La requête d'une page, un bras par cas : chaque bras part de la clé liée (`>=` la plus petite clé pour la première
     * page, `>` le curseur ensuite), dans l'ordre de la clé, et rend au plus `lignes` lignes ; leur réunion, sans doublon,
     * en garde `lignes`.
     *
     * Le bras d'un `exists` part de la plus petite clé liée, puis cherche la plus petite clé strictement après elle,
     * et ainsi de suite, `lignes` fois au plus (la colonne n$1 les compte ; une clé NULL, la fin, arrête aussi).
     * Chaque pas est une recherche dans l'index : une ligne partagée cent mille fois avec la même personne n'en coûte
     * qu'une, et ne compte qu'une fois. Un `SELECT DISTINCT ... LIMIT` rendrait les mêmes clés, mais lirait tous les
     * doublons. La recherche compare des lignes, `("with", "note") > (me, k) AND ("with") <= (me) ORDER BY "with",
     * "note"`, et non `"with" = me AND "note" > k ORDER BY "note"`, qui veut dire la même chose : sous cette forme-ci,
     * un autre index qui commence par "note" sert aussi l'ordre, et la base peut le choisir et jeter une à une les
     * lignes des autres (CX02). L'hôte refait ce texte depuis le champ « bras » et le compare.
     */
    static String requete(InfoTable table, List<Cas> cas, List<String> colonnes, boolean suivante, int lignes) {
        String cle = Sql.identifiant(table.cle.nom());
        String apres = suivante ? " > ?" : " >= ?";
        String fin = " LIMIT " + lignes;
        List<String> citees = new ArrayList<>();
        List<String> jointes = new ArrayList<>();
        for (String c : colonnes) {
            citees.add(Sql.identifiant(c));
            jointes.add("\"t$1\"." + Sql.identifiant(c));
        }
        String liste = String.join(", ", citees);
        List<String> bras = new ArrayList<>();
        for (Cas c : cas) {
            StringBuilder ou = new StringBuilder();
            for (String a : c.atomes()) {
                ou.append(a.startsWith("!") ? "NOT " + Sql.identifiant(a.substring(1)) : a.endsWith(MOI)
                        ? Sql.identifiant(a.substring(0, a.length() - MOI.length())) + " = " + GenerateurSql.MOI
                        : Sql.identifiant(a)).append(" AND ");
            }
            if (c.table() == null) {
                bras.add("(SELECT " + liste + " FROM " + Sql.table(table.nom()) + " WHERE " + ou + cle + apres + " ORDER BY "
                        + cle + fin + ")");
            } else {
                String lien = Sql.identifiant(c.lien());
                List<String> gauche = new ArrayList<>();
                List<String> droite = new ArrayList<>();
                for (String a : c.atomes()) {
                    boolean non = a.startsWith("!");
                    boolean moi = a.endsWith(MOI);
                    gauche.add(Sql.identifiant(a.substring(non ? 1 : 0, a.length() - (moi ? MOI.length() : 0))));
                    droite.add(moi ? GenerateurSql.MOI : non ? "false" : "true");
                }
                String debut = "(SELECT " + lien;
                String ordre = String.join(", ", gauche) + ", " + lien;
                String valeurs = String.join(", ", droite);
                String ici = " FROM " + Sql.table(c.table()) + " WHERE (" + ordre + ")";
                String un = ") AND (" + String.join(", ", gauche) + ") <= (" + valeurs + ") ORDER BY " + ordre + " LIMIT 1)";
                bras.add("(SELECT " + String.join(", ", jointes) + " FROM (WITH RECURSIVE \"s$1\"(\"k$1\", \"n$1\") AS ("
                        + debut + ", 1" + ici + (suivante ? " > (" : " >= (") + valeurs + ", ?" + un + " UNION ALL SELECT " + debut + ici
                        + " > (" + valeurs + ", \"s$1\".\"k$1\"" + un
                        + ", \"s$1\".\"n$1\" + 1 FROM \"s$1\" WHERE \"s$1\".\"k$1\" IS NOT NULL AND \"s$1\".\"n$1\" < " + lignes
                        + ") SELECT \"k$1\" FROM \"s$1\") AS \"e$1\" JOIN " + Sql.table(table.nom()) + " AS \"t$1\" ON \"t$1\"."
                        + cle + " = \"e$1\".\"k$1\")");
            }
        }
        return "SELECT DISTINCT ON (" + cle + ") " + liste + " FROM (" + String.join(" UNION ALL ", bras)
                + ") AS \"p$1\" ORDER BY " + cle + fin;
    }

    /**
     * la requête d'une page d'une lecture filtrée : les lignes dont ce champ vaut la valeur liée, dans l'ordre de la
     * clé, après la clé liée. Une seule descente dans l'index (champ, clé), puis des lignes voisines : des lignes
     * comparées, et non `champ = ? AND id > ? ORDER BY id`, que l'index de la clé servirait aussi, en jetant une à une
     * les lignes des autres (la leçon de CX02). La politique de la table reste appliquée ; aucune ligne de ce champ
     * n'est cachée (toutMontre). L'hôte refait ce texte, lie la valeur (deux fois) et la clé.
     */
    public static String requeteFiltree(InfoTable table, InfoChamp champ, List<String> colonnes, boolean suivante, int lignes) {
        List<String> citees = new ArrayList<>();
        for (String c : colonnes) {
            citees.add(Sql.identifiant(c));
        }
        String c = Sql.identifiant(champ.nom());
        String ordre = c + ", " + Sql.identifiant(table.cle.nom());
        return "SELECT " + String.join(", ", citees) + " FROM " + Sql.table(table.nom()) + " WHERE (" + ordre + ")"
                + (suivante ? " > (?, ?)" : " >= (?, ?)") + " AND (" + c + ") <= (?) ORDER BY " + ordre + " LIMIT " + lignes;
    }

    /**
     * S016 pour un filtre : vrai si la règle de lecture montre à qui appelle la route TOUTE ligne qui passe le filtre.
     * Sinon la base lirait et jetterait celles qu'elle cache : une page coûterait leur nombre, et sa durée le dirait.
     */
    public static boolean toutMontre(InfoTable table, langage.semantique.Modele.InfoFiltre filtre) {
        return montrees(table, filtre.parametre() == null ? List.of(filtre.champ().nom() + MOI) : List.of());
    }

    /**
     * le plus de recherches dans un index qu'une page de cette table fait faire à la base, quel que soit le nombre de
     * lignes et de partages ; 0 si elle n'a pas de bras. Avec L = Limites.LIGNES_PAR_PAGE + 1, B bras dont E par un
     * `exists` : un bras sur la table même, une recherche ; un bras par un `exists`, L pour ses clés, L pour les
     * lignes ; et la politique, sur chacune des B x L lignes proposées, une recherche par `exists`, E au plus. Donc (B
     * - E) + 2EL + BLE. Une recherche descend l'index (sa hauteur, logarithme de la table), puis lit une ligne.
     */
    public static int recherches(Modele modele, InfoTable table) {
        List<Cas> cas = de(modele, table);
        int parExists = (int) cas.stream().filter(c -> c.table() != null).count();
        int l = Limites.LIGNES_PAR_PAGE + 1;
        return cas.size() - parExists + 2 * parExists * l + cas.size() * l * parExists;
    }

    // ------------------------------------------------------------------ les index

    /** Un index à écrire dans le schéma. */
    record Index(String table, List<String> colonnes) {
    }

    /**
     * Les index du schéma, dans un ordre fixe : pour chaque `exists` d'une règle, quelle que soit l'opération, les
     * colonnes comparées à `me`, puis à une constante, puis les autres (la jointure) ; et pour chaque table qu'une
     * route rend page par page, les colonnes de chaque bras, puis la clé ; pour chaque lecture filtrée, son champ,
     * puis la clé ; et enfin, pour chaque table dont une règle permet de supprimer une ligne, chaque référence vers
     * elle : PostgreSQL y cherche les lignes filles avant de supprimer, et parcourrait sinon la table entière. Le
     * schéma est le même avec ou sans --http : une table compte dès qu'une route `connected` la lit dans un source à
     * badge. Un index dont les colonnes commencent un autre index de la même table n'est pas écrit : l'autre sert aux
     * deux. Pas de colonne de texte (une entrée d'index est bornée par PostgreSQL, une longue adresse ferait échouer
     * l'écriture) ; rien si la clé de la table est comparée : elle a déjà son index. La liste peut dépasser
     * langage.Limites.MAX_INDEX : GenerateurSql n'écrit que les premiers, et le rapport le dit.
     */
    static List<Index> index(Modele modele) {
        Map<String, Set<List<String>>> parTable = new LinkedHashMap<>();
        for (InfoTable t : GenerateurWasm.tablesPaginees(modele, true)) {
            for (Cas c : de(modele, t)) {
                parTable.computeIfAbsent(c.table() == null ? t.nom() : c.table(), k -> new LinkedHashSet<>())
                        .add(c.colonnes(t.cle.nom()));
            }
        }
        for (langage.semantique.Modele.InfoRoute r : modele.routes.values()) {
            if (r.filtre != null && r.tableLue != null) {
                parTable.computeIfAbsent(r.tableLue.nom(), k -> new LinkedHashSet<>())
                        .add(List.of(r.filtre.champ().nom(), r.tableLue.cle.nom()));
            }
        }
        for (InfoTable t : modele.tables.values()) {
            for (InfoRegle r : t.regles) {
                Arbre.parcourir(r.regle.condition(), e -> {
                    if (e instanceof Existe ex) {
                        List<String> l = colonnesDUnExiste(ex, modele.tables.get(ex.table()));
                        if (!l.isEmpty()) {
                            parTable.computeIfAbsent(ex.table(), k -> new LinkedHashSet<>()).add(l);
                        }
                    }
                });
            }
        }
        List<Index> tous = new ArrayList<>();
        for (Map.Entry<String, Set<List<String>>> p : parTable.entrySet()) {
            Set<List<String>> debuts = new HashSet<>();
            for (List<String> l : p.getValue()) {
                for (int k = 1; k < l.size(); k++) {
                    debuts.add(l.subList(0, k));
                }
            }
            for (List<String> l : p.getValue()) {
                if (!debuts.contains(l)) {
                    tous.add(new Index(p.getKey(), l));
                }
            }
        }
        Set<List<String>> premieres = new HashSet<>();
        for (Index i : tous) {
            premieres.add(List.of(i.table(), i.colonnes().get(0)));
        }
        for (InfoTable t : modele.tables.values()) {
            for (InfoChamp c : t.champs.values()) {
                if (c.type.genre == Type.Genre.REF && seSupprime(modele.tables.get(c.type.table)) && !premieres.contains(
                        List.of(t.nom(), c.nom()))) {
                    tous.add(new Index(t.nom(), List.of(c.nom())));
                }
            }
        }
        return tous;
    }

    /** Vrai si une règle `delete` de la table peut dire oui : autre chose que `never`. */
    private static boolean seSupprime(InfoTable table) {
        return table.regles(Operation.DELETE).stream().anyMatch(r -> !(r.regle.condition() instanceof Jamais));
    }

    private static List<String> colonnesDUnExiste(Existe ex, InfoTable cible) {
        Set<String> moi = new LinkedHashSet<>();
        Set<String> constantes = new LinkedHashSet<>();
        Set<String> autres = new LinkedHashSet<>();
        for (Condition c : ex.conditions()) {
            InfoChamp champ = cible.champs.get(c.champ());
            switch (champ.type.genre) {
                case ID:
                    return List.of();
                case REF:
                case BOOL:
                case INT:
                    (c.valeur() instanceof Moi ? moi : c.valeur() instanceof Booleen ? constantes : autres).add(champ.nom());
                    break;
                default:
                    break;
            }
        }
        moi.addAll(constantes);
        moi.addAll(autres);
        List<String> l = List.copyOf(moi);
        return l.size() > MAX_COLONNES_D_UN_INDEX ? l.subList(0, MAX_COLONNES_D_UN_INDEX) : l;
    }
}
