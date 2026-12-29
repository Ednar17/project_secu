package langage.securite;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import langage.BudgetDePreuve;
import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoRoute;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Ouverture;
import langage.semantique.Type;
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
import langage.syntaxe.Arbre.Operation;
import langage.syntaxe.Arbre.Ou;
import langage.syntaxe.Arbre.Toujours;

/**
 * La question posée, sur le fond : un utilisateur SANS AUCUN LIEN avec une ligne peut-il, par une
 * insertion ou une modification que les règles lui permettent, changer une valeur dont dépend une
 * règle qui lui donne un droit sur cette ligne ?
 *
 * Deux sortes de dépendance :
 *  - un `exists U(c == v, ...)` d'une règle de la table T : l'intrus peut-il faire exister une ligne de U
 *    qui le satisfait ? En CRÉANT une ligne (la règle `write` de U, jugée comme son WITH CHECK, doit
 *    pouvoir dire oui sur la ligne aux colonnes fixées par le `exists`, les autres étant libres ; la ligne
 *    doit lui rester lisible, sinon le `exists` ne la voit pas), ou, si le `exists` fixe la clé de U (une
 *    ligne précise), en MODIFIANT cette ligne (lecture et écriture de U sur l'ancienne ligne, écriture sur
 *    la nouvelle, colonnes modifiables seulement). Une clé lue par une référence qu'il choisit (`id == m.n`) ne dit pas
 *    quelle ligne : les deux sont alors examinées ;
 *  - un chemin `a.b` : la ligne désignée par `a` est fixée par la ligne lue ; l'intrus peut-il la modifier ?
 *
 * Pour juger une règle d'écriture de U, chaque valeur a une origine : l'intrus (`me`), une constante, une colonne
 * qu'il choisit (LIBRE), une donnée fixée par la ligne visée ou par une ligne existante (DONNÉE). Une comparaison
 * avec une colonne libre peut dire oui ou non ; `me == me` dit oui ; une donnée de la ligne visée comparée à `me`
 * dit non : c'est un LIEN avec la ligne, que l'intrus n'a pas par hypothèse. Un cercle (pour créer X il faut un X)
 * dit non : personne ne commence. Au-delà de PROFONDEUR_MAX sauts, ou d'un chemin de plus de deux segments, le
 * calcul répond « possible ».
 *
 * Une désignation par un administrateur (`exists User(id == X, chef == true)`) dit non si X est l'intrus : il n'a
 * pas été désigné. Si X est un AUTRE, il lui suffit de le nommer : possible, dès que la règle de lecture de `User`
 * peut lui montrer la ligne de cet autre. X est l'intrus quand la clé est `me`, ou une valeur que la même
 * conjonction compare à `me` (`par == me and exists User(id == par, chef == true)`). De même par un chemin (`par
 * == me and par.chef`) : le champ d'autorité de sa propre ligne vaut `false`.
 *
 * Erreurs possibles, toujours du côté de la prudence (aucun silence sur les formes connues) : il peut
 * signaler à tort (conditions tenues pour indépendantes, un utilisateur réellement lié à la ligne, une
 * donnée qui ne prend jamais la valeur voulue).
 *
 * AVERTISSEMENT dans tous les autres cas : une ligne de lien écrite par des références seules
 * (adhésion libre, `Member(project, user)` ; une table `Admin` sans autre champ), un champ lu par les règles de sa
 * propre table (une autre ligne, ou la ligne elle-même), une règle qui exige déjà un lien avec la ligne (`owner ==
 * me and exists ...`). (Un `exists` n'est jamais sous `not` : S008 le refuse ; le forcer à vrai ne change donc
 * rien d'autre que le coût du calcul.) Un refus à tort, toujours possible par prudence, oblige à réécrire les
 * règles : le message le dit.
 *
 * La cause se juge en refaisant le calcul comme si chaque règle d'écriture exigeait la désignation de l'intrus
 * lui-même (Calcul.exigeant) : si une règle ne lui donne alors plus rien, c'était elle. L'adhésion libre écrite
 * telle quelle (`user == me`) reste un avertissement ; `user == me or exists User(id == par, ...)` aussi, sauf si
 * l'autre lui ouvre un droit de plus (modifier la ligne d'adhésion de quelqu'un, quand il peut la lire). Prudent
 * dans l'autre sens : s'il n'est pas sûr que l'autre soit la seule cause, il avertit. Le même appui écrit par un
 * chemin (`par.chef`) n'est pas vu ici : il garde les verdicts d'avant.
 *
 * Le refus donne alors la forme acceptée, essayée d'abord par ce même calcul (Calcul.formeDeMemeSens).
 *
 * La condition est celle de l'avertissement, toute entière (créer la ligne dont dépend la règle, ou la modifier :
 * le plus prudent, même si une route ne modifie rien à cette étape), plus l'existence de la route ; une route qui
 * supprime, ou qui crée dans une autre table, n'y change rien. Sans route, rien ne change : le schéma seul reste
 * averti.
 */
public final class S013AutoPromotion implements ControleDeSecurite {

    /** Au-delà, le calcul dit « possible » (prudence). */
    static final int PROFONDEUR_MAX = 4;

    /** Le début du nom d'une expression composée, et le plus long de ces noms, en caractères. */
    private static final String EXPR = "expr:";
    private static final int NOM_MAX = 4_000;

    /** Le plus long message : sous 600 caractères, noms de 63 compris. */
    private static final int MESSAGE_MAX = 599;

    /**
     * le plus de pas que les essais d'une autre écriture prennent, pour tout le fichier. Ils ont ce budget à eux :
     * chercher un conseil ne doit jamais changer un verdict (B008). Au-delà, le message se passe de la forme acceptée.
     */
    private static final long ESSAIS_MAX = 100_000;

    @Override
    public String code() {
        return Codes.S013_AUTO_PROMOTION;
    }

    @Override
    public String verifie() {
        return "signale quand un utilisateur sans lien avec une ligne peut, par une insertion ou une modification "
                + "que les règles lui permettent (directement ou en créant d'abord d'autres lignes), rendre vrai un "
                + "`exists` ou changer une valeur lue par un chemin, dont dépend une règle qui lui donne un droit sur "
                + "cette ligne ; quels que soient le type du champ (Bool, Int, référence) et la table qui le lit. "
                + "ERREUR quand il fixe ainsi la valeur d'un champ qui n'est pas une référence, lue par une règle "
                + "d'une autre table qui peut alors lui donner le droit sans autre lien avec la ligne (`owner = true`) ; "
                + "avertissement dans les autres cas : une ligne de lien créée par des références seules (adhésion libre), "
                + "une valeur lue par les règles de sa propre table, une règle qui exige déjà un lien avec la ligne "
                + "(`owner == me and ...`) ; mais ERREUR aussi dès qu'une route du module crée des lignes "
                + "dans la table de cette règle d'écriture : l'auto-promotion se jouerait par un simple appel ; et ERREUR "
                + " dès que l'écriture ne lui est ouverte que par un AUTRE utilisateur désigné, qu'il nomme et dont "
                + "il peut lire la ligne (`exists User(id == par, chef == true)`)";
    }

    @Override
    public String neVoitPas() {
        return "une promotion qui passe par autre chose que les règles (une fonction de l'hôte, un administrateur), "
                + "et la différence entre « possible » et « voulu » : une adhésion libre est signalée comme une "
                + "auto-promotion (avertissement). Il peut signaler à tort, refus compris (conditions tenues pour "
                + "indépendantes, chemins de plus de deux segments et plus de " + PROFONDEUR_MAX + " sauts tenus pour "
                + "possibles)";
    }

    // ------------------------------------------------------------------ origines des valeurs

    private enum Genre { MOI, CONSTANTE, LIBRE, DONNEE, LIBRE_PAR_REFERENCE, AUTRE }

    /**
     * L'origine d'une valeur. DONNEE : `cle` est sa forme canonique (deux données de même clé sont égales),
     * `deMoi` dit qu'elle vient de la ligne de l'intrus lui-même. LIBRE_PAR_REFERENCE : un champ d'une ligne
     * de `table` que l'intrus choisit librement (`team.creator` quand il choisit `team`), `reste` les champs lus.
     * AUTRE : un autre utilisateur que lui, celui qu'il veut ; tout le reste de cette ligne-là est libre.
     */
    private record Origine(Genre genre, boolean valeur, String cle, boolean deMoi, InfoTable table, List<String> reste) {
        static final Origine MOI = new Origine(Genre.MOI, false, null, false, null, null);
        static final Origine LIBRE = new Origine(Genre.LIBRE, false, null, false, null, null);
        static final Origine AUTRE = new Origine(Genre.AUTRE, false, null, false, null, null);

        static Origine constante(boolean v) {
            return new Origine(Genre.CONSTANTE, v, null, false, null, null);
        }

        /** Le champ d'autorité de sa propre ligne de `User` : `false`, il n'a pas été désigné. */
        static final Origine PAS_DESIGNE = new Origine(Genre.CONSTANTE, false, null, true, null, null);

        static Origine donnee(String cle, boolean deMoi) {
            return new Origine(Genre.DONNEE, false, cle, deMoi, null, null);
        }

        String signature() {
            switch (genre) {
                case CONSTANTE:
                    return "c:" + valeur;
                case DONNEE:
                    return "d:" + cle + (deMoi ? "!" : "");
                default:
                    return genre.name();
            }
        }
    }

    /** Réponse possible d'une condition : peut-elle être vraie, peut-elle être fausse. */
    private static final int VRAI = 1;
    private static final int FAUX = 2;
    private static final int LES_DEUX = VRAI | FAUX;

    private static int non(int r) {
        return ((r & VRAI) != 0 ? FAUX : 0) | ((r & FAUX) != 0 ? VRAI : 0);
    }

    /** Une ligne de U telle que la voit la règle jugée : les colonnes fixées, et l'origine des autres. */
    private static final class Ligne {
        final InfoTable table;
        final Map<String, Origine> fixees;
        final boolean autresLibres;
        final String prefixe;
        /** Les valeurs (Ouverture.Formes) que la conjonction en cours compare à `me` : là, elles sont l'intrus. */
        final Set<String> egalesAMoi;

        Ligne(InfoTable table, Map<String, Origine> fixees, boolean autresLibres, String prefixe) {
            this(table, fixees, autresLibres, prefixe, Set.of());
        }

        private Ligne(InfoTable table, Map<String, Origine> fixees, boolean autresLibres, String prefixe,
                Set<String> egalesAMoi) {
            this.table = table;
            this.fixees = fixees;
            this.autresLibres = autresLibres;
            this.prefixe = prefixe;
            this.egalesAMoi = egalesAMoi;
        }

        /** La même ligne, vue d'une conjonction qui compare aussi ces valeurs à `me`. */
        Ligne ou(Set<String> formes) {
            if (formes.isEmpty()) {
                return this;
            }
            Set<String> toutes = new HashSet<>(egalesAMoi);
            toutes.addAll(formes);
            return new Ligne(table, fixees, autresLibres, prefixe, toutes);
        }

        Origine de(String champ) {
            Origine o = fixees.get(champ);
            if (o != null) {
                return o;
            }
            return autresLibres ? Origine.LIBRE : Origine.donnee(prefixe + champ, false);
        }
    }

    // ------------------------------------------------------------------ le calcul

    private final class Calcul {
        final Modele modele;
        final Set<InfoChamp> autorite;
        /** Ce que escalade() a déjà répondu, et les problèmes en cours : un cercle y dit non. */
        final MemoireDesSauts<InfoRegle> memoire;
        /** Ce que visible() a déjà répondu, par ligne. */
        final Map<String, Boolean> dejaVues = new HashMap<>();
        /** Le nom de chaque expression composée, et le même, ses opérandes rangés : `ok == b` et `b == ok` sont égales. */
        final Map<String, String> rangees = new HashMap<>();
        int compteur;
        long jugees;
        /** ce que les essais d'une autre écriture peuvent coûter, à eux tous. */
        final BudgetDePreuve essais = new BudgetDePreuve(ESSAIS_MAX);
        /** pour le conseil du message : les conditions où la même VALEUR que la ligne visée ne lie pas l'intrus. */
        final Set<Expr> memeValeur = Collections.newSetFromMap(new IdentityHashMap<>());
        /** Les `exists User(...)` où c'est un autre que lui qui est désigné. */
        final Set<Expr> autreDesigne = Collections.newSetFromMap(new IdentityHashMap<>());
        /** l'atome (un `exists` de la règle jugée par donneLeDroit) que l'intrus rend vrai lui-même, ou null. */
        Expr force;
        /** la règle que ce calcul essaie avec une autre condition, et cette condition ; null hors d'un essai. */
        final InfoRegle essayee;
        final Expr autreCondition;
        /**
         * les `exists` écrits dans une règle d'écriture, dans le calcul où ils exigent que ce soit l'intrus qui soit
         * désigné ; null dans le calcul ordinaire. Ce que consulte une règle de LECTURE n'en est pas : elle n'exige rien
         * de celui qui écrit. Une propriété de l'expression, pas du chemin qui y mène : la mémoire des sauts reste juste.
         */
        private final Set<Expr> exigeants;
        private Calcul exigeant;

        Calcul(Modele modele) {
            this(modele, S009ChampDAutorite.champsDAutorite(modele).keySet(), null, null);
        }

        private Calcul(Modele modele, Set<InfoChamp> autorite, InfoRegle essayee, Expr autreCondition) {
            this(modele, autorite, essayee, autreCondition, null);
        }

        private Calcul(Modele modele, Set<InfoChamp> autorite, InfoRegle essayee, Expr autreCondition, Set<Expr> exigeants) {
            this.exigeants = exigeants;
            this.modele = modele;
            this.memoire = new MemoireDesSauts<>(modele.preuve);
            this.autorite = autorite;
            this.essayee = essayee;
            this.autreCondition = autreCondition;
        }

        /** La condition de cette règle, ou celle qu'un essai met à sa place. */
        Expr condition(InfoRegle r) {
            return r == essayee ? autreCondition : r.regle.condition();
        }

        /**
         * l'intrus, qui peut faire exister cette ligne de U (escalade), ne le peut-il que parce qu'un AUTRE est désigné ?
         * Le même calcul, où chaque désignation qu'exige une règle d'écriture doit être la sienne, dit alors non. Il n'est
         * refait que si un autre désigné a été vu, et il compte dans le budget du programme.
         */
        boolean parUnAutreDesigne(InfoTable u, Map<String, Origine> fixees) {
            if (autreDesigne.isEmpty()) {
                return false;
            }
            if (exigeant == null) {
                Set<Expr> ecrits = Collections.newSetFromMap(new IdentityHashMap<>());
                for (InfoTable t : modele.tables.values()) {
                    for (InfoRegle w : t.regles(Operation.WRITE)) {
                        Arbre.parcourir(condition(w), e -> {
                            modele.preuve.compter(1);
                            if (e instanceof Existe) {
                                ecrits.add(e);
                            }
                        });
                    }
                }
                exigeant = new Calcul(modele, autorite, essayee, autreCondition, ecrits);
            }
            return exigeant.escalade(u, fixees, 0) == null;
        }

        /**
         * la règle r peut-elle donner son droit à un intrus SANS LIEN avec la ligne visée, une fois qu'il a rendu vrai
         * lui-même l'atome `atome` (un `exists` ; pour un chemin, la valeur lue est déjà tenue pour quelconque) ? Les
         * champs de la ligne visée sont des données qui ne sont pas à lui : `owner == me` y dit non.
         */
        boolean donneLeDroit(InfoRegle r, Expr atome) {
            force = atome instanceof Existe ? atome : null;
            try {
                return (juger(condition(r), new Ligne(r.table, Map.of(), false, "visee:"), 0) & VRAI) != 0;
            } finally {
                force = null;
            }
        }

        /** La règle d'écriture de U qui laisse l'intrus faire exister cette ligne, ou null. */
        InfoRegle escalade(InfoTable u, Map<String, Origine> fixees, int profondeur) {
            modele.preuve.compter(1);
            if (profondeur > PROFONDEUR_MAX) {
                List<InfoRegle> w = ecritures(u);
                return w.isEmpty() ? null : w.get(0); // prudence : tenu pour possible
            }
            // Une expression composée a un nom neuf à chaque ligne : un cercle qui passe par elle ne se retrouverait jamais.
            // Si aucune valeur, quelle qu'elle soit, n'y suffit, celle-là non plus (le cercle, lui, se voit).
            Map<String, Origine> quelconques = new TreeMap<>(fixees);
            quelconques.replaceAll((champ, o) -> o.genre == Genre.DONNEE && o.cle.startsWith(EXPR) ? Origine.LIBRE : o);
            if (!quelconques.equals(fixees) && escalade(u, quelconques, profondeur) == null) {
                return null;
            }
            Origine cle = u.cle == null ? null : fixees.get(u.cle.nom());
            // null aussi pour un cercle : pour créer cette ligne il en faudrait déjà une.
            MemoireDesSauts.Probleme p = probleme(u, fixees);
            modele.preuve.compter(p.forme().length() / 16 + fixees.size() * fixees.size() / 4);
            return memoire.repondre(p, profondeur, () -> {
                InfoRegle w = cle != null && cle.genre != Genre.LIBRE ? modifier(u, fixees, profondeur) : null;
                // Une clé lue par une référence qu'il choisit (`id == m.n`) ne fixe aucune ligne : il peut aussi créer celle-ci,
                // puis choisir un `m` qui la désigne. Qu'il ait ce `m` est tenu pour possible, comme dans comparer.
                return w == null && (cle == null || cle.genre == Genre.LIBRE || cle.genre == Genre.LIBRE_PAR_REFERENCE)
                        ? creer(u, fixees, profondeur) : w;
            });
        }

        private InfoRegle creer(InfoTable u, Map<String, Origine> fixees, int profondeur) {
            for (Map.Entry<String, Origine> f : fixees.entrySet()) {
                InfoChamp c = u.champs.get(f.getKey());
                // Un champ d'autorité ne se remplit pas : il vaut `false`.
                if (c != null && autorite.contains(c)
                        && !(f.getValue().genre == Genre.CONSTANTE && !f.getValue().valeur)) {
                    return null;
                }
            }
            Ligne nouvelle = new Ligne(u, fixees, true, "creee#" + (++compteur) + ":" + u.nom() + ".");
            if (!lisible(u, nouvelle, profondeur)) {
                return null; // la ligne créée lui resterait invisible : le `exists` ne la verrait pas
            }
            for (InfoRegle w : ecritures(u)) {
                if ((juger(condition(w), nouvelle, profondeur) & VRAI) != 0) {
                    return w;
                }
            }
            return null;
        }

        private InfoRegle modifier(InfoTable u, Map<String, Origine> fixees, int profondeur) {
            for (String f : fixees.keySet()) {
                InfoChamp c = u.champs.get(f);
                if (c != null && c != u.cle && (autorite.contains(c) || c.type.genre == Type.Genre.ID)) {
                    return null; // une colonne que le rôle applicatif ne modifie pas
                }
            }
            String prefixe = "ancienne#" + (++compteur) + ":" + u.nom() + ".";
            Map<String, Origine> cle = new HashMap<>();
            cle.put(u.cle.nom(), fixees.get(u.cle.nom()));
            Ligne ancienne = new Ligne(u, cle, false, prefixe);
            Map<String, Origine> apres = new HashMap<>();
            for (InfoChamp c : u.champs.values()) {
                boolean modifiable = c != u.cle && !autorite.contains(c) && c.type.genre != Type.Genre.ID;
                apres.put(c.nom(), fixees.containsKey(c.nom()) ? fixees.get(c.nom())
                        : modifiable ? Origine.LIBRE : ancienne.de(c.nom()));
            }
            Ligne nouvelle = new Ligne(u, apres, false, prefixe);
            if (!lisible(u, ancienne, profondeur) || !lisible(u, nouvelle, profondeur)) {
                return null;
            }
            for (InfoRegle w : ecritures(u)) {
                if ((juger(condition(w), ancienne, profondeur) & VRAI) != 0
                        && (juger(condition(w), nouvelle, profondeur) & VRAI) != 0) {
                    return w;
                }
            }
            return null;
        }

        private boolean lisible(InfoTable u, Ligne ligne, int profondeur) {
            for (InfoRegle r : u.regles(Operation.READ)) {
                if (!r.malTypee && r.classe != null && (juger(r.regle.condition(), ligne, profondeur) & VRAI) != 0) {
                    return true;
                }
            }
            return false;
        }

        private List<InfoRegle> ecritures(InfoTable u) {
            List<InfoRegle> resultat = new ArrayList<>();
            for (InfoRegle w : u.regles(Operation.WRITE)) {
                if (!w.malTypee && w.classe != null && w.classe != Ouverture.Classe.JAMAIS) {
                    resultat.add(w);
                }
            }
            return resultat;
        }

        /** Ce que peut répondre la condition e, vue depuis la ligne donnée. */
        int juger(Expr e, Ligne ligne, int profondeur) {
            modele.preuve.compter(1);
            jugees++;
            if (profondeur == 0 && e == force) {
                return VRAI; // seulement dans la règle jugée elle-même, pas dans les règles visitées en chemin
            }
            if (e instanceof Jamais) {
                return FAUX;
            }
            if (e instanceof Toujours || e instanceof Connecte) {
                return VRAI; // l'intrus est connecté
            }
            if (e instanceof Booleen b) {
                return b.valeur() ? VRAI : FAUX;
            }
            if (e instanceof Non n) {
                return non(juger(n.operande(), ligne, profondeur));
            }
            if (e instanceof Et et) {
                int r = VRAI;
                Ligne ici = ligne.ou(comparesAMoi(et, ligne.table));
                for (Expr o : et.operandes()) {
                    int x = juger(o, ici, profondeur);
                    r = ((r & VRAI) != 0 && (x & VRAI) != 0 ? VRAI : 0) | ((r & FAUX) != 0 || (x & FAUX) != 0 ? FAUX : 0);
                }
                return r;
            }
            if (e instanceof Ou ou) {
                int r = FAUX;
                for (Expr o : ou.operandes()) {
                    int x = juger(o, ligne, profondeur);
                    r = ((r & VRAI) != 0 || (x & VRAI) != 0 ? VRAI : 0) | ((r & FAUX) != 0 && (x & FAUX) != 0 ? FAUX : 0);
                }
                return r;
            }
            if (e instanceof Comparaison c) {
                int r;
                if (estComposee(c.gauche()) || estComposee(c.droite())) {
                    int g = juger(c.gauche(), ligne, profondeur);
                    int d = juger(c.droite(), ligne, profondeur);
                    boolean peutVrai = ((g & VRAI) != 0 && (d & VRAI) != 0) || ((g & FAUX) != 0 && (d & FAUX) != 0);
                    boolean peutFaux = ((g & VRAI) != 0 && (d & FAUX) != 0) || ((g & FAUX) != 0 && (d & VRAI) != 0);
                    r = (peutVrai ? VRAI : 0) | (peutFaux ? FAUX : 0);
                } else {
                    Origine a = origine(c.gauche(), ligne);
                    Origine b = origine(c.droite(), ligne);
                    if (a.deMoi && b.genre == Genre.DONNEE && !b.deMoi || b.deMoi && a.genre == Genre.DONNEE && !a.deMoi) {
                        memeValeur.add(e);
                    }
                    r = comparer(a, b, profondeur);
                }
                return c.egal() ? r : non(r);
            }
            if (e instanceof Existe ex) {
                return existe(ex, ligne, profondeur);
            }
            if (e instanceof Chemin) {
                Origine o = origine(e, ligne);
                return o.genre == Genre.CONSTANTE ? (o.valeur ? VRAI : FAUX) : LES_DEUX;
            }
            return LES_DEUX;
        }

        /** Les valeurs que cette conjonction compare à `me`, chacune par sa forme canonique (`par`, pour `par.id == me`). */
        private Set<String> comparesAMoi(Et et, InfoTable table) {
            Set<String> formes = new HashSet<>();
            for (Expr o : et.operandes()) {
                if (o instanceof Comparaison c && c.egal() && (c.gauche() instanceof Moi || c.droite() instanceof Moi)) {
                    formes.add(Ouverture.Formes.forme(modele, table, c.gauche() instanceof Moi ? c.droite() : c.gauche()));
                }
            }
            return formes;
        }

        private boolean estComposee(Expr e) {
            return e instanceof Comparaison || e instanceof Et || e instanceof Ou || e instanceof Non || e instanceof Existe;
        }

        private int comparer(Origine a, Origine b, int profondeur) {
            if (a.genre == Genre.LIBRE || b.genre == Genre.LIBRE) {
                return LES_DEUX;
            }
            if (a.genre == Genre.LIBRE_PAR_REFERENCE || b.genre == Genre.LIBRE_PAR_REFERENCE) {
                return LES_DEUX;
            }
            if (a.genre == Genre.MOI && b.genre == Genre.MOI) {
                return VRAI;
            }
            if (a.genre == Genre.CONSTANTE && b.genre == Genre.CONSTANTE) {
                return a.valeur == b.valeur ? VRAI : FAUX;
            }
            if (a.genre == Genre.DONNEE && b.genre == Genre.DONNEE) {
                // Deux données peuvent être égales, même quand l'une est à l'intrus (`qui.actif == t.ouvert`) : un champ de
                // `User` lu par une règle est un `Bool` (S009), et avoir le même que la ligne n'est pas un lien avec elle.
                return rangees.getOrDefault(a.cle, a.cle).equals(rangees.getOrDefault(b.cle, b.cle)) ? VRAI : LES_DEUX;
            }
            if (a.genre == Genre.MOI || b.genre == Genre.MOI) {
                Origine autre = a.genre == Genre.MOI ? b : a;
                // Une donnée de la ligne visée égale à l'intrus : c'est un lien, qu'il n'a pas. Un autre : par définition.
                return autre.genre == Genre.AUTRE || autre.genre == Genre.DONNEE && !autre.deMoi ? FAUX : LES_DEUX;
            }
            return LES_DEUX; // une constante face à une donnée : la donnée peut valoir n'importe quoi
        }

        private int existe(Existe ex, Ligne ligne, int profondeur) {
            InfoTable x = modele.tables.get(ex.table());
            if (x == null) {
                return LES_DEUX;
            }
            Map<String, Origine> f = new TreeMap<>();
            boolean moi = false;
            boolean donnee = false;
            boolean designe = false;
            boolean lui = false;
            boolean valeur = false;
            for (Condition c : ex.conditions()) {
                Origine o = origine(c.valeur(), ligne);
                f.put(c.champ(), o);
                InfoChamp champ = x.champs.get(c.champ());
                moi |= o.genre == Genre.MOI; // pas un de ses champs (`qui.actif`) : un `Bool` ne le désigne pas Ni un `Bool` ni un nombre ne lie (même raison), ni
                                             // une référence de SA ligne (`qui.parrain`).
                donnee |= o.genre == Genre.DONNEE && !o.deMoi && !deValeur(champ);
                valeur |= o.genre == Genre.DONNEE && !o.deMoi;
                designe |= champ != null && autorite.contains(champ) && o.genre == Genre.CONSTANTE && o.valeur;
                lui |= champ != null && champ == x.cle && (o.genre == Genre.MOI
                        || ligne.egalesAMoi.contains(Ouverture.Formes.forme(modele, ligne.table, c.valeur())));
            }
            if (escalade(x, f, profondeur + 1) != null) {
                return LES_DEUX;
            }
            // Il ne peut pas la faire exister lui-même. Elle existe déjà pour lui s'il a un lien : avec la ligne visée (une
            // référence fixée par elle face à `me`) ou une désignation par un administrateur (SA ligne de `User`, un champ
            // d'autorité à `true`), ce qu'on suppose faux. La ligne d'un AUTRE, désigné, existe sans lui : il ne lui manque que de
            // la voir.
            boolean exigeLui = exigeants != null && exigeants.contains(ex); // un autre n'y suffit pas
            if ((designe && (lui || exigeLui || !visible(x, f, profondeur))) || (moi && donnee)) {
                return FAUX;
            }
            if (designe) {
                autreDesigne.add(ex);
            } else if (moi && valeur) {
                memeValeur.add(ex);
            }
            return LES_DEUX;
        }

        /**
         * Ce qu'il faut écrire à la place, quand la règle w dépend déjà d'une ligne que l'intrus ne contrôle pas, mais qui
         * ne le lie pas à la ligne visée ; sinon, le conseil ordinaire. L'exemple porte les noms du programme : recopié à
         * la place de la condition en cause, il compile et il suffit. Il n'est donné que si le conseil tient alors dans
         * `place` caractères ; sans lui, 80 au plus. `parUnAutre` : la cause est un autre désigné, c'est de lui qu'on
         * parle, même si une autre condition ne lie pas non plus.
         */
        String conseil(InfoRegle w, InfoRegle lecteur, String ordinaire, boolean parUnAutre, int place) {
            Expr[] vu = new Expr[2];
            Arbre.parcourir(w.regle.condition(), e -> {
                vu[0] = vu[0] == null && !parUnAutre && memeValeur.contains(e) ? e : vu[0];
                vu[1] = vu[1] == null && autreDesigne.contains(e) ? e : vu[1];
            });
            return vu[0] != null ? avecExemple("Avoir la même valeur ne relie pas à la ligne : compare une référence",
                            exempleDeLien(w.table, lecteur, vu[0]), place)
                    : vu[1] != null ? avecExemple("Qu'un autre soit désigné ne suffit pas : exige-le de l'utilisateur",
                            exempleDeDesignation((Existe) vu[1]), place)
                    : ordinaire;
        }

        /**
         * la phrase qui donne une forme acceptée de même sens que la règle refusée w, ou null. Un morceau de sa
         * conjonction est récrit : `par.chef` en `exists User(id == par, chef == true)`, ou `x == y` en `x == me` quand un
         * autre morceau dit `y == me`. La phrase n'est donnée que si le calcul, refait avec cette écriture, ne dit plus
         * rien de w, et rien de plus des autres règles. `avant` : ce qu'il dit du programme tel qu'il est.
         */
        String formeDeMemeSens(InfoRegle w, Map<InfoRegle, List<Dependance>> avant) {
            Expr entiere = w.regle.condition();
            List<Expr> morceaux = entiere instanceof Et et ? et.operandes() : List.of(entiere);
            Set<String> luiMeme = entiere instanceof Et et ? comparesAMoi(et, w.table) : Set.of();
            long[] taille = new long[1];
            for (InfoTable t : modele.tables.values()) {
                for (InfoRegle r : t.regles) {
                    Arbre.parcourir(r.regle.condition(), e -> taille[0]++);
                }
            }
            BudgetDePreuve leVrai = modele.preuve;
            modele.preuve = essais;
            try {
                for (int k = 0; k < morceaux.size(); k++) {
                    for (Expr autre : autresEcritures(morceaux.get(k), w.table, luiMeme)) {
                        essais.compter(taille[0]); // chaque essai relit toutes les règles
                        List<Expr> recrits = new ArrayList<>(morceaux);
                        recrits.set(k, autre);
                        Expr condition = recrits.size() == 1 ? autre : new Et(entiere.pos(), recrits);
                        Map<InfoRegle, List<Dependance>> apres = dependances(new Calcul(modele, autorite, w, condition));
                        if (!apres.containsKey(w) && apres.entrySet().stream().allMatch(
                                a -> avant.getOrDefault(a.getKey(), List.of()).containsAll(a.getValue()))) {
                            return "Forme acceptée de même sens : `" + Afficheur.source(autre) + "` à la place de `"
                                    + Afficheur.source(morceaux.get(k)) + "`.";
                        }
                    }
                }
                return null;
            } catch (BudgetDePreuve.PreuveTropCouteuse e) {
                return null; // le budget des essais, pas celui du programme : le verdict est déjà rendu
            } finally {
                modele.preuve = leVrai;
            }
        }

        /** Les écritures de même sens, pour ce morceau d'une conjonction qui compare déjà les valeurs `luiMeme` à `me`. */
        private List<Expr> autresEcritures(Expr morceau, InfoTable table, Set<String> luiMeme) {
            if (morceau instanceof Comparaison c && c.egal()) {
                if (c.droite() instanceof Booleen b && b.valeur()) {
                    return autresEcritures(c.gauche(), table, luiMeme); // `par.chef == true`
                }
                if (c.gauche() instanceof Booleen b && b.valeur()) {
                    return autresEcritures(c.droite(), table, luiMeme);
                }
                List<Expr> autres = new ArrayList<>();
                if (!(c.gauche() instanceof Moi) && !(c.droite() instanceof Moi)) {
                    if (luiMeme.contains(Ouverture.Formes.forme(modele, table, c.droite()))) {
                        autres.add(new Comparaison(c.pos(), c.gauche(), true, new Moi(c.pos())));
                    }
                    if (luiMeme.contains(Ouverture.Formes.forme(modele, table, c.gauche()))) {
                        autres.add(new Comparaison(c.pos(), c.droite(), true, new Moi(c.pos())));
                    }
                }
                return autres;
            }
            if (morceau instanceof Chemin chemin && chemin.segments().size() > 1) {
                List<InfoChamp> champs = modele.resoudreChemin(table, chemin, null);
                InfoChamp lu = champs == null ? null : champs.get(champs.size() - 1);
                // Un champ d'autorité seulement : ailleurs, S013 juge un `exists` comme un chemin.
                if (lu != null && lu.type.genre == Type.Genre.BOOL && autorite.contains(lu) && lu.table.cle != null) {
                    Chemin ligneLue = new Chemin(chemin.pos(), chemin.segments().subList(0, chemin.segments().size() - 1));
                    return List.of(new Existe(chemin.pos(), lu.table.nom(), List.of(
                            new Condition(chemin.pos(), lu.table.cle.nom(), ligneLue),
                            new Condition(chemin.pos(), lu.nom(), new Booleen(chemin.pos(), true)))));
                }
            }
            return List.of();
        }

        private static String avecExemple(String conseil, String exemple, int place) {
            String avec = conseil + " (`" + exemple + "`).";
            return exemple == null || avec.length() > place ? conseil + "." : avec;
        }

        /**
         * `exists N(t == t, qui == me)` : une ligne de N à l'intrus, pour la même ligne que celle qu'écrit la règle de M. Le champ
         * de M est celui par lequel la règle du lecteur la relie à sa ligne (`exists M(t == this, ...)`) ; N est la table du
         * `exists` en cause. Sans `exists`, `t.owner == me`. null si le programme n'a pas ces champs.
         */
        private String exempleDeLien(InfoTable m, InfoRegle lecteur, Expr enCause) {
            InfoChamp[] lien = new InfoChamp[1];
            Arbre.parcourir(lecteur.regle.condition(), e -> {
                if (e instanceof Existe ex && ex.table().equals(m.nom())) {
                    for (Condition c : ex.conditions()) {
                        InfoChamp champ = m.champs.get(c.champ());
                        if (lien[0] == null && champ != null && champ.type.genre == Type.Genre.REF && !(c.valeur() instanceof Moi)) {
                            lien[0] = champ;
                        }
                    }
                }
            });
            if (lien[0] == null) {
                return null;
            }
            String visee = lien[0].type.table;
            if (enCause instanceof Existe ex) {
                InfoChamp meme = premiereReference(modele.tables.get(ex.table()), visee);
                InfoChamp lui = premiereReference(modele.tables.get(ex.table()), Modele.TABLE_DES_UTILISATEURS);
                return meme == null || lui == null || meme == lui ? null
                        : "exists " + ex.table() + "(" + meme.nom() + " == " + lien[0].nom() + ", " + lui.nom() + " == me)";
            }
            InfoChamp lui = premiereReference(modele.tables.get(visee), Modele.TABLE_DES_UTILISATEURS);
            return lui == null ? null : lien[0].nom() + "." + lui.nom() + " == me";
        }

        private InfoChamp premiereReference(InfoTable de, String vers) {
            for (InfoChamp c : de.champs.values()) {
                if (c.type.genre == Type.Genre.REF && vers.equals(c.type.table)) {
                    return c;
                }
            }
            return null;
        }

        /** `exists User(id == me, chef == true)` : le même champ d'autorité que le `exists` en cause, demandé à l'intrus. */
        private String exempleDeDesignation(Existe enCause) {
            InfoTable u = modele.tables.get(enCause.table());
            for (Condition c : enCause.conditions()) {
                InfoChamp champ = u.champs.get(c.champ());
                if (autorite.contains(champ) && c.valeur() instanceof Booleen b && b.valeur()) {
                    return "exists " + u.nom() + "(" + u.cle.nom() + " == me, " + champ.nom() + " == true)";
                }
            }
            return null;
        }

        /**
         * la règle de lecture de `User` peut-elle montrer à l'intrus la ligne d'un AUTRE utilisateur, aux colonnes fixées
         * par f ? La clé est celle que fixe la ligne visée (`t.owner`), ou n'importe quel autre. Jugée au dernier saut
         * permis : ce que cette règle consulte à son tour est tenu pour possible.
         */
        private boolean visible(InfoTable u, Map<String, Origine> f, int profondeur) {
            if (profondeur >= PROFONDEUR_MAX || u.cle == null) {
                return true;
            }
            Map<String, Origine> autre = new TreeMap<>(f);
            Origine cle = f.get(u.cle.nom());
            boolean auChoix = cle == null || cle.genre != Genre.DONNEE;
            if (auChoix) {
                autre.put(u.cle.nom(), Origine.AUTRE);
            }
            String nom = u.nom() + signature(autre);
            modele.preuve.compter(nom.length() / 16);
            return dejaVues.computeIfAbsent(nom, k -> lisible(u, new Ligne(u, autre, auChoix,
                    "designe:" + k + "."), PROFONDEUR_MAX));
        }

        /** L'origine d'une valeur écrite dans une règle de ligne.table. */
        private Origine origine(Expr e, Ligne ligne) {
            InfoTable u = ligne.table;
            if (e instanceof Moi) {
                return Origine.MOI;
            }
            if (e instanceof Booleen b) {
                return Origine.constante(b.valeur());
            }
            if (e instanceof Ceci) {
                return u.cle == null ? Origine.LIBRE : ligne.de(u.cle.nom());
            }
            if (e instanceof Chemin chemin) {
                List<InfoChamp> champs = modele.resoudreChemin(u, chemin, null);
                if (champs == null) {
                    return Origine.LIBRE;
                }
                int fin = champs.size();
                while (fin > 1 && champs.get(fin - 1).type.genre == Type.Genre.ID) {
                    fin--; // `user.id`, c'est `user`
                }
                Origine debut = ligne.de(champs.get(0).nom());
                if (fin == 1) {
                    return debut;
                }
                List<String> reste = new ArrayList<>();
                for (int k = 1; k < fin; k++) {
                    reste.add(champs.get(k).nom());
                }
                String ligneLue = joindre(champs.get(0).nom(), reste.subList(0, fin - 2)); // `par` pour `par.chef`
                // Un `Bool` seulement : une référence de sa ligne (`qui.parrain`), qu'aucun droit ne lit (S009), n'est pas `false`.
                if (autorite.contains(champs.get(fin - 1)) && champs.get(fin - 1).type.genre == Type.Genre.BOOL
                        && (fin == 2 && debut.genre == Genre.MOI || ligne.egalesAMoi.contains(ligneLue))) {
                    return Origine.PAS_DESIGNE;
                }
                switch (debut.genre) {
                    case MOI:
                        return Origine.donnee("me." + String.join(".", reste), true);
                    case DONNEE:
                        return Origine.donnee(joindre(debut.cle, reste), debut.deMoi);
                    case LIBRE:
                        return new Origine(Genre.LIBRE_PAR_REFERENCE, false, null, false,
                                modele.tables.get(champs.get(0).type.table), reste);
                    default:
                        return Origine.LIBRE;
                }
            }
            return composee(e, x -> {
                Origine o = origine(x, ligne);
                // Une valeur libre l'est une fois pour toutes dans SA ligne : elle porte le nom de cette ligne-là.
                return o.genre == Genre.MOI || o.genre == Genre.CONSTANTE || o.genre == Genre.DONNEE ? o
                        : Origine.donnee(ligne.prefixe + Ouverture.Formes.forme(modele, u, x), false);
            });
        }

        /**
         * une expression composée (`ok == b`) est nommée par sa structure et par l'origine de chacune de ses valeurs,
         * jamais par son texte : `ok` d'une ligne de M n'est pas `ok` d'une ligne de N. Chaque nom de donnée y est entre
         * accolades, pour que la mémoire des sauts le retrouve (voir problème). Un nom trop long devient un nom à lui
         * seul, égal à aucun autre : prudent.
         */
        private Origine composee(Expr e, Function<Expr, Origine> valeur) {
            String nom = nommer(e, valeur, false);
            if (nom == null) {
                return Origine.donnee("expr#" + (++compteur), false);
            }
            rangees.computeIfAbsent(EXPR + nom, k -> nommer(e, valeur, true));
            return Origine.donnee(EXPR + nom, false);
        }

        /**
         * Les opérandes dans l'ordre du source, ou rangés : `==`, `!=`, `and` et `or` se lisent dans les deux sens. null dès
         * que le nom dépasse NOM_MAX : un nom en cite d'autres, et leur longueur se multiplierait à chaque saut.
         */
        private String nommer(Expr e, Function<Expr, Origine> valeur, boolean ranger) {
            modele.preuve.compter(1);
            List<Expr> operandes = e instanceof Comparaison c ? List.of(c.gauche(), c.droite()) : e instanceof Et et ? et.operandes()
                    : e instanceof Ou ou ? ou.operandes() : e instanceof Non n ? List.of(n.operande()) : null;
            if (operandes == null) {
                Origine o = e instanceof Existe || e instanceof Connecte || e instanceof Toujours || e instanceof Jamais
                        ? Origine.donnee("expr#" + (++compteur), false) : valeur.apply(e); // les premiers : refusés ailleurs (S008)
                return o.genre == Genre.MOI ? "me" : o.genre == Genre.CONSTANTE ? String.valueOf(o.valeur) : o.deMoi ? o.cle
                        : !o.cle.startsWith(EXPR) ? "{" + o.cle + "}" : ranger ? rangees.get(o.cle) : o.cle.substring(EXPR.length());
            }
            List<String> noms = new ArrayList<>();
            int longueur = 0;
            for (Expr o : operandes) {
                String nom = nommer(o, valeur, ranger);
                longueur += nom == null ? 0 : nom.length();
                if (nom == null || longueur > NOM_MAX) {
                    return null;
                }
                noms.add(nom);
            }
            modele.preuve.compter(longueur / 16);
            if (ranger) {
                noms.sort(null);
            }
            return "(" + (e instanceof Non ? "not " : "") + String.join(e instanceof Comparaison c ? c.egal() ? " == " : " != "
                    : e instanceof Et ? " and " : " or ", noms) + ")";
        }

        /** L'origine, vue depuis la ligne visée (table T), d'une valeur d'un `exists` d'une règle de T. */
        Origine origineDansLaLigneVisee(InfoTable t, Expr e) {
            if (e instanceof Moi) {
                return Origine.MOI;
            }
            if (e instanceof Booleen b) {
                return Origine.constante(b.valeur());
            }
            if (e instanceof Ceci || e instanceof Chemin) {
                // Tout nom d'une donnée de la ligne visée part de `this` : `owner` est `this.owner`.
                String forme = Ouverture.Formes.forme(modele, t, e);
                return Origine.donnee(forme.equals("this") ? forme : "this." + forme, false);
            }
            return composee(e, x -> origineDansLaLigneVisee(t, x));
        }
    }

    private static String joindre(String cle, List<String> reste) {
        return reste.isEmpty() ? cle : cle + "." + String.join(".", reste);
    }

    /**
     * Le problème « faire exister une ligne de U aux colonnes ainsi fixées », ses données nommées par leur racine (voir
     * MemoireDesSauts), celles que cite une expression composée comprises. Un nom qui veut dire la même chose partout
     * (`me.chef`) reste tel quel.
     */
    private static MemoireDesSauts.Probleme probleme(InfoTable u, Map<String, Origine> fixees) {
        Map<String, Origine> parChamp = new TreeMap<>(fixees);
        List<String> donnees = new ArrayList<>();
        for (Origine o : parChamp.values()) {
            if (o.genre == Genre.DONNEE && !o.deMoi) {
                remplacer(o.cle, nom -> {
                    donnees.add(nom);
                    return nom;
                });
            }
        }
        List<String> racines = new ArrayList<>();
        for (String d : donnees) {
            if (!racines.contains(d) && donnees.stream().noneMatch(x -> d.length() > x.length() && d.charAt(x.length()) == '.'
                    && d.startsWith(x))) {
                racines.add(d);
            }
        }
        StringBuilder forme = new StringBuilder(u.nom()).append('(');
        for (Map.Entry<String, Origine> f : parChamp.entrySet()) {
            Origine o = f.getValue();
            forme.append(f.getKey()).append('=').append(o.genre == Genre.DONNEE && !o.deMoi
                    ? remplacer(o.cle, nom -> MemoireDesSauts.depuis(nom, racines)) : o.signature()).append(';');
        }
        return new MemoireDesSauts.Probleme(forme.append(')').toString(), racines);
    }

    /** Ce nom de donnée, remplacé ; pour une expression composée, chacun de ceux qu'elle cite. */
    private static String remplacer(String cle, UnaryOperator<String> par) {
        if (!cle.startsWith(EXPR)) {
            return par.apply(cle);
        }
        StringBuilder sb = new StringBuilder();
        int fait = 0;
        for (int k = cle.indexOf('{'); k >= 0; k = cle.indexOf('{', fait)) {
            int fin = cle.indexOf('}', k);
            sb.append(cle, fait, k + 1).append(par.apply(cle.substring(k + 1, fin)));
            fait = fin;
        }
        return sb.append(cle.substring(fait)).toString();
    }

    private static String signature(Map<String, Origine> fixees) {
        StringBuilder sb = new StringBuilder("(");
        for (Map.Entry<String, Origine> f : new TreeMap<>(fixees).entrySet()) {
            sb.append(f.getKey()).append('=').append(f.getValue().signature()).append(';');
        }
        return sb.append(')').toString();
    }

    // ------------------------------------------------------------------ le contrôle

    /** Un champ de VALEUR : ni une référence ni une clé, il ne désigne aucune ligne. */
    private static boolean deValeur(InfoChamp c) {
        return c != null && c.type.genre != Type.Genre.REF && c.type.genre != Type.Genre.ID;
    }

    /** le champ de VALEUR de `u` dont dépend une règle de la table `lectrice`, ou null. */
    private static String champDeValeur(InfoTable lectrice, InfoTable u, List<String> champs) {
        if (u == null || u == lectrice) {
            return null;
        }
        for (String nom : champs) {
            InfoChamp c = u.champs.get(nom);
            if (deValeur(c)) {
                return nom;
            }
        }
        return null;
    }

    /**
     * Une règle qui dépend d'une règle d'écriture : la règle, son texte pour le message, et le champ de valeur par
     * lequel elle en dépend, ou null. `autre` : la ligne ne lui est ouverte que par un autre désigné.
     */
    private record Dependance(InfoRegle lecteur, String texte, String valeur, boolean autre) {
    }

    /** La clé d'une dépendance par la valeur d'un champ, pour la noter une fois de plus que la dépendance simple. */
    private record ParValeur(InfoRegle lecteur) {
    }

    /** De même, pour une dépendance ouverte par un autre désigné. */
    private record ParUnAutre(InfoRegle lecteur) {
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        calculer(modele, journal);
    }

    /** Combien de conditions le contrôle juge pour ce modèle : ce qu'un essai peut borner sans chronomètre. */
    public long conditionsJugees(Modele modele) {
        Calcul calcul = calculer(modele, new Journal());
        return calcul.jugees + (calcul.exigeant == null ? 0 : calcul.exigeant.jugees);
    }

    /** Pour chaque règle d'écriture qui laisse faire : les règles qui en dépendent, dans l'ordre du source. */
    private static Map<InfoRegle, List<Dependance>> dependances(Calcul calcul) {
        Modele modele = calcul.modele;
        Map<InfoRegle, List<Dependance>> lecteurs = new LinkedHashMap<>();
        Map<InfoRegle, Set<Object>> dejaDits = new HashMap<>();
        for (InfoTable t : modele.tables.values()) {
            for (InfoRegle r : t.regles) {
                if (r.malTypee || r.classe == null || r.classe == Ouverture.Classe.JAMAIS) {
                    continue;
                }
                modele.preuve.regle(r.regle.pos());
                Arbre.parcourir(calcul.condition(r), e -> {
                    if (e instanceof Existe ex && modele.tables.containsKey(ex.table())) {
                        Map<String, Origine> f = new TreeMap<>();
                        List<String> fixes = new ArrayList<>();
                        for (Condition c : ex.conditions()) {
                            f.put(c.champ(), calcul.origineDansLaLigneVisee(t, c.valeur()));
                            fixes.add(c.champ());
                        }
                        InfoTable u = modele.tables.get(ex.table());
                        InfoRegle w = calcul.escalade(u, f, 0);
                        String valeur = w == null ? null : champDeValeur(t, u, fixes);
                        noter(lecteurs, dejaDits, w, r, valeur != null && calcul.donneLeDroit(r, ex) ? valeur : null,
                                w != null && calcul.parUnAutreDesigne(u, f));
                    } else if (e instanceof Chemin chemin) {
                        List<InfoChamp> champs = modele.resoudreChemin(t, chemin, null);
                        if (champs == null) {
                            return;
                        }
                        // k = 0 : un champ de la ligne visée elle-même (`owner` de `delete when owner == me`) ;
                        // k > 0 : un champ d'une ligne désignée par une référence (`board.owner`).
                        for (int k = 0; k < champs.size(); k++) {
                            InfoChamp lu = champs.get(k);
                            InfoTable u = lu.table;
                            if (u.cle == null || lu.type.genre == Type.Genre.ID || calcul.autorite.contains(lu)) {
                                continue;
                            }
                            Map<String, Origine> f = new TreeMap<>();
                            f.put(u.cle.nom(), Origine.donnee("chemin:" + Afficheur.source(chemin) + "#" + k, false));
                            f.put(lu.nom(), Origine.LIBRE);
                            InfoRegle w = calcul.escalade(u, f, 0);
                            String valeur = w == null || k == 0 ? null : champDeValeur(t, u, List.of(lu.nom()));
                            noter(lecteurs, dejaDits, w, r, valeur != null && calcul.donneLeDroit(r, chemin) ? valeur : null,
                                    w != null && calcul.parUnAutreDesigne(u, f));
                        }
                    }
                });
            }
        }
        return lecteurs;
    }

    private Calcul calculer(Modele modele, Journal journal) {
        Calcul calcul = new Calcul(modele);
        Map<InfoRegle, List<Dependance>> lecteurs = dependances(calcul);
        // les tables dans lesquelles une route du module crée des lignes, et la première route qui le fait.
        Map<InfoTable, InfoRoute> creees = new HashMap<>();
        for (InfoRoute route : modele.routesQuiEcrivent()) {
            if (route.ecriture.creation()) {
                creees.putIfAbsent(route.ecriture.table(), route);
            }
        }
        for (Map.Entry<InfoRegle, List<Dependance>> entree : lecteurs.entrySet()) {
            InfoRegle w = entree.getKey();
            List<Dependance> qui = entree.getValue();
            Dependance valeur = qui.stream().filter(d -> d.valeur() != null).findFirst().orElse(null);
            if (valeur != null) {
                // Une règle nommée, les autres comptées : le message reste sous 600 caractères, noms de 63 compris.
                long autres = qui.stream().map(Dependance::lecteur).distinct().filter(l -> l != valeur.lecteur()).count();
                dire(journal, lecteurs, calcul, w, valeur.lecteur(), false, "La règle `access write` de " + Echappement.nom(w.table.nom())
                        + " laisse un utilisateur sans lien avec une ligne fixer lui-même " + Echappement.nom(valeur.valeur())
                        + " ; or " + valeur.texte() + " en dépend" + (autres == 0 ? "" : ", et " + autres + " autre(s) règle(s)")
                        + " : il s'accorde ce droit (auto-promotion, refusée). ", "Fixe cette valeur "
                        + "dans la règle, ou fais dépendre l'écriture d'une ligne qu'il ne contrôle pas.");
                continue;
            }
            InfoRoute route = creees.get(w.table);
            if (route != null) {
                // Une règle nommée, les autres comptées, la route par sa ligne : le message reste sous 600 caractères, noms de 63
                // compris.
                Dependance premiere = qui.get(0);
                long autres = qui.stream().map(Dependance::lecteur).distinct().filter(l -> l != premiere.lecteur()).count();
                dire(journal, lecteurs, calcul, w, premiere.lecteur(), false, "La règle `access write` de " + Echappement.nom(w.table.nom())
                        + " laisse un utilisateur sans lien avec une ligne créer ou modifier la ligne de cette table dont "
                        + "dépend " + premiere.texte() + (autres == 0 ? "" : ", et " + autres + " autre(s) règle(s)")
                        + " ; or la route de la ligne " + route.decl.pos().ligne() + " en crée : l'auto-promotion se joue "
                        + "par un simple appel (refusée). ", "Fais dépendre l'écriture d'une ligne qu'il ne "
                        + "contrôle pas, ou retire la route.");
                continue;
            }
            Dependance parUnAutre = qui.stream().filter(Dependance::autre).findFirst().orElse(null);
            if (parUnAutre != null) {
                // Une règle nommée, les autres comptées : le message reste sous 600 caractères, noms de 63 compris.
                long autres = qui.stream().map(Dependance::lecteur).distinct().filter(l -> l != parUnAutre.lecteur()).count();
                dire(journal, lecteurs, calcul, w, parUnAutre.lecteur(), true, "La règle `access write` de "
                        + Echappement.nom(w.table.nom()) + " demande qu'un utilisateur soit désigné, mais pas que ce soit celui qui "
                        + "écrit : un AUTRE, dont il peut lire la ligne, lui suffit, et il s'accorde " + parUnAutre.texte()
                        + (autres == 0 ? "" : " et " + autres + " autre(s) règle(s)") + " (auto-promotion, refusée). Pour "
                        + "une adhésion libre, retire cette exigence. ", "La règle en cause est celle d'une table qu'elle consulte : exige-le de l'utilisateur.");
                continue;
            }
            // Deux règles nommées au plus : le message reste court (moins de 600 caractères, noms de 63 compris).
            List<String> textes = new ArrayList<>();
            for (Dependance d : qui) {
                textes.add(d.texte());
            }
            String liste = String.join(", ", textes.subList(0, Math.min(2, textes.size())))
                    + (textes.size() > 2 ? " et " + (textes.size() - 2) + " autre(s)" : "");
            dire(journal, null, calcul, w, qui.get(0).lecteur(), false, "La règle `access write` de " + Echappement.nom(w.table.nom())
                    + " laisse un utilisateur sans lien avec une ligne créer ou modifier lui-même la ligne de cette table "
                    + "dont dépend " + liste
                    + " : il s'accorde ce droit (auto-promotion). ", "Si ce n'est pas voulu (adhésion libre), fais dépendre "
                    + "l'écriture d'une ligne qu'il ne contrôle pas.");
        }
        return calcul;
    }

    /**
     * Le message entier : ce qui ne va pas, le conseil (avec un exemple s'il reste de la place), et la prudence du
     * calcul. `refusees` : pour un refus, ce que le calcul dit du programme (la forme acceptée de même sens s'ajoute
     * au conseil, ou le remplace si la place manque) ; null pour un avertissement. `parUnAutre` : la cause est un
     * autre désigné.
     */
    private void dire(Journal journal, Map<InfoRegle, List<Dependance>> refusees, Calcul calcul, InfoRegle w, InfoRegle lecteur, boolean parUnAutre,
            String constat, String conseilOrdinaire) {
        boolean erreur = refusees != null;
        String fin = " Calcul prudent : peut " + (erreur ? "refuser" : "avertir") + " à tort.";
        int place = MESSAGE_MAX - constat.length() - fin.length();
        String conseil = calcul.conseil(w, lecteur, conseilOrdinaire, parUnAutre, place);
        String memeSens = erreur ? calcul.formeDeMemeSens(w, refusees) : null;
        if (memeSens != null && memeSens.length() <= place) {
            conseil = conseil.length() + 1 + memeSens.length() <= place ? conseil + " " + memeSens : memeSens;
        }
        String message = constat + conseil + fin;
        if (erreur) {
            journal.erreur(code(), w.regle.pos(), message);
        } else {
            journal.avertissement(code(), w.regle.pos(), message);
        }
    }

    /**
     * Note qu'une règle `lecteur` dépend de la règle d'écriture `w` ; une fois par couple, et une fois de plus si
     * c'est par la valeur d'un champ, ou par un autre désigné : l'erreur ne dépend pas de l'ordre où les dépendances
     * sont vues.
     */
    private static void noter(Map<InfoRegle, List<Dependance>> lecteurs, Map<InfoRegle, Set<Object>> dejaDits, InfoRegle w,
            InfoRegle lecteur, String valeur, boolean autre) {
        if (w == null) {
            return;
        }
        String texte = "`access " + lecteur.regle.operation().motCle.texte + "` de " + Echappement.nom(lecteur.table.nom())
                + " (ligne " + lecteur.regle.pos().ligne() + ")";
        Set<Object> dits = dejaDits.computeIfAbsent(w, k -> new HashSet<>());
        List<Dependance> liste = lecteurs.computeIfAbsent(w, k -> new ArrayList<>());
        boolean neuve = dits.add(lecteur);
        neuve |= valeur != null && dits.add(new ParValeur(lecteur));
        neuve |= autre && dits.add(new ParUnAutre(lecteur));
        if (neuve) {
            liste.add(new Dependance(lecteur, texte, valeur, autre));
        }
    }
}
