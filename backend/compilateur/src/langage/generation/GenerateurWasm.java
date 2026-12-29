package langage.generation;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import langage.Limites;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoParametre;
import langage.semantique.Modele.InfoRoute;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Type;
import langage.syntaxe.Afficheur;
import langage.syntaxe.Arbre.Addition;
import langage.syntaxe.Arbre.Calcul;
import langage.syntaxe.Arbre.ComparaisonDEntiers;
import langage.syntaxe.Arbre.Creation;
import langage.syntaxe.Arbre.Lecture;
import langage.syntaxe.Arbre.Litteral;
import langage.syntaxe.Arbre.Soustraction;
import langage.syntaxe.Arbre.Modification;
import langage.syntaxe.Arbre.Suppression;

/**
 * Produit `module.wasm`, écrit octet par octet sans outil externe, et `module.wat`, son listing : tous deux sont
 * tirés de la MÊME liste d'instructions, fonction par fonction, arguments compris (type des blocs, décalage et
 * alignement d'une lecture), et des mêmes tables : les noms des fonctions et des globales par numéro, les exports
 * dans l'ordre de la section 7, écrits à la fin du listing. Le listing est lu par l'humain, jamais par la chaîne.
 *
 * Un `Int` y est un i64, un `Bool` un i32 qui vaut 0 ou 1, un `Text` deux i32 : le début et la longueur, en
 * octets, d'une zone de la mémoire du module, en UTF-8. Un `Text` rendu l'est de même (une fonction à deux
 * résultats).
 *
 * Ce que le module contient, et seulement s'il en a besoin :
 *  - l'import `hote.refuser(motif)`, la fonction 0, s'il a une entrée à refuser (un paramètre `Int` borné, un
 *    `Bool`, un `Text`) : le refus avec motif. Chaque refus est `i32.const motif ; call 0 ; unreachable` : le
 *    module s'arrête même si l'hôte rend la main ;
 *  - une mémoire, exportée sous `memoire`, de taille fixe (minimum et maximum égaux), une variable globale `libre`
 *    et la fonction exportée `reserver`, s'il a un paramètre `Text` : l'hôte y réserve la place de chaque texte
 *    reçu, y écrit ses octets, puis appelle la route avec (début, longueur). Rien n'est libéré, l'hôte crée une
 *    instance neuve par appel ; la taille est calculée depuis les bornes des textes, 4 octets par caractère au
 *    plus ;
 *  - la fonction interne `$texte`, avec la mémoire : elle contrôle un texte reçu et rend son nombre de caractères ;
 *    la route lui donne la zone (début, longueur) et le plafond d'octets du paramètre ;
 *  - pour chaque table qu'une route lit (`return Note.all()`) : l'import `hote.Note.all(début, taille) -> nombre`,
 *    après `hote.refuser`, et la mémoire exportée. L'hôte exécute la requête préparée que le manifeste écrit pour
 *    cet import, écrit les lignes dans la zone, et rend leur nombre ; la route rend (début, nombre). Jamais de
 *    table de fonctions, ni d'autre import ou export.
 *
 *  2. chaque `+` : r = a + b est un dépassement si r n'a le signe ni de a ni de b, soit ((a ^ r) &amp; (b ^ r))
 *     &lt; 0 ; chaque `-` : r = a - b est un dépassement si a et b sont de signes contraires et que r n'a pas
 *     celui de a, soit ((a ^ b) &amp; (a ^ r)) &lt; 0 (un dépassement arrête l'appel, `i64.add` et `i64.sub`
 *     calculant sinon modulo 2^64 sans rien dire) ;
 *  3. si le type rendu est borné, le résultat (ou son nombre de caractères) entre ses bornes avant de sortir ;
 *  4. dans `$texte`, la zone reçue doit tenir dans la place déjà réservée ; dans `reserver`, la place demandée dans
 *     la mémoire qui reste (refus 6).
 *     Les contrôles 2, 3 et la zone de 4 s'arrêtent sur `unreachable` seul, sans motif : ce n'est pas une entrée refusée,
 *     c'est un bogue (de la route, ou de l'hôte qui donne une zone qu'il n'a pas réservée). Aucun contrôle n'est retiré,
 *     même quand les bornes le rendent inutile : une seule règle simple vaut partout.
 *
 * Binaire : l'en-tête, la section personnalisée `langage:genere` (le marqueur), puis les sections 1 (types), 2
 * (imports), 3 (fonctions), 5 (mémoire), 6 (globales), 7 (exports) et 10 (code), dans cet ordre, chacune seulement
 * si elle a un contenu (norme WebAssembly 1.0, format binaire ; plusieurs résultats : extension « multi-value »,
 * intégrée à la norme 2.0). Même source, mêmes octets. La taille des sorties est comptée dans le budget commun.
 *
 * Le manifeste (`manifeste.txt`) : ce que l'hôte doit trouver dans le module, ni plus ni moins. Ses lignes
 * d'imports, d'exports et de mémoire sont écrites par generer() depuis les MÊMES tables que les sections 2, 5 et 7
 * (la liste des imports, la liste des exports, le nombre de pages, le type de chaque fonction), au même moment ;
 * ses lignes de routes, depuis les types résolus des routes, dont generer() tire aussi les types des fonctions.
 * manifeste() y ajoute les empreintes du source, du module et du schéma. Format : voir manifeste().
 */
public final class GenerateurWasm {

    /** Le nom de la section personnalisée qui marque nos modules. */
    public static final String NOM_DU_MARQUEUR = "langage:genere";

    /** Première ligne de tout listing produit : sert à reconnaître nos propres fichiers. */
    public static final String MARQUEUR_WAT = ";; langage:genere module.wat";

    /** Ce que porte la section du marqueur, après son nom. */
    private static final String CONTENU_DU_MARQUEUR = "module.wasm";

    /** L'import du refus avec motif : le module de l'hôte, et sa fonction. */
    public static final String MODULE_DE_L_HOTE = "hote";
    public static final String FONCTION_DE_REFUS = "refuser";

    /** Les exports de la mémoire : la fonction de réservation, et la mémoire elle-même. */
    public static final String FONCTION_DE_RESERVATION = "reserver";
    public static final String NOM_DE_LA_MEMOIRE = "memoire";

    public static final String PREFIXE_HTTP = "http ";

    /** Première ligne de tout manifeste produit : sert à reconnaître nos propres fichiers. */
    public static final String MARQUEUR_MANIFESTE = "# langage:genere manifeste.txt";
    public static final int FORMAT_DU_MANIFESTE = 1;
    /** le format d'un manifeste qui porte la ligne `badge`. */
    public static final int FORMAT_AVEC_BADGE = 2;

    public enum Motif {
        ENTIER_HORS_BORNES(1, "un `Int` hors des bornes de son paramètre"),
        BOOL_INVALIDE(2, "un `Bool` qui ne vaut ni 0 ni 1"),
        UTF8_INVALIDE(3, "un texte qui n'est pas de l'UTF-8 bien formé"),
        NUL(4, "un texte qui contient le caractère NUL"),
        TEXTE_HORS_BORNES(5, "un texte hors des bornes de son paramètre : plus de " + Limites.OCTETS_PAR_CARACTERE
                + " octets par caractère permis, ou un nombre de caractères hors des bornes"),
        PLACE_REFUSEE(6, "une place demandée à `reserver` qui ne tient pas dans la mémoire qui reste"),
        REQUETE_MAL_FORMEE(7, "une requête HTTP mal formée : plus de " + Limites.OCTETS_D_UNE_REQUETE_HTTP
                + " octets, une paire vide ou sans `=` ; ou un corps JSON mal formé : plus long que son plafond, ou autre "
                + "chose qu'un seul objet `{\"nom\": valeur, ...}`"),
        PARAMETRE_INCONNU(8, "un paramètre de la requête, ou une clé du corps JSON, que la route n'a pas, son nom comparé "
                + "octet par octet (une clé écrite avec `\\` n'est jamais reconnue)"),
        PARAMETRE_EN_DOUBLE(9, "un paramètre donné deux fois dans la requête ou dans le corps JSON"),
        PARAMETRE_MANQUANT(10, "un paramètre de la route absent de la requête ou du corps JSON"),
        VALEUR_MAL_ECRITE(11, "une valeur mal écrite dans la requête : un `Int` hors de la forme `-?(0|[1-9][0-9]*)` "
                + "(sans `-0`), un `Bool` ni `true` ni `false`, un texte avec un octet hors de `A-Z a-z 0-9 - . _ ~` qui "
                + "n'est pas écrit `%XX` ; ou dans le corps JSON : un `Int` ou un `Bool` ainsi mal écrit, un texte qui "
                + "n'est pas une chaîne JSON (un octet de contrôle brut, un échappement inconnu, un `\\u` dont les quatre "
                + "chiffres ne sont pas hexadécimaux, une moitié de paire `\\uD800` à `\\uDFFF` sans l'autre), une "
                + "référence qui n'est pas un uuid entre guillemets, en chiffres hexadécimaux ; ou un segment de chemin "
                + "(`/notes/:id`) qui n'est pas un uuid de 36 octets en minuscules");

        public final int code;
        public final String sens;

        Motif(int code, String sens) {
            this.code = code;
            this.sens = sens;
        }
    }

    /**
     * Un contrôle émis dans une route, avec son `unreachable` : le rapport imprime la liste de ceux que le générateur
     * a écrits, dans l'ordre où le module les exécute, et non une liste refaite depuis le modèle. Chaque contrôle est
     * noté par refuserSi() ou piege() au moment même où ils écrivent son arrêt, et generer() vérifie que le corps de
     * la route a autant d'`unreachable` que de contrôles notés.
     *
     * @param motif le motif du refus (ENTREE), ou null pour un arrêt sans motif
     * @param parametre le paramètre contrôlé (ENTREE), sinon null
     * @param operation le `+` ou le `-` contrôlé (DEPASSEMENT), sinon null
     */
    public record Controle(Genre genre, Motif motif, InfoParametre parametre, Calcul operation) {

        public enum Genre {
            /** À l'entrée, le sas : un `Int` borné (refus 1), un `Bool` (2), un `Text` (son nombre de caractères, 5). */
            ENTREE,
            /** Un `+` ou un `-` : pas de dépassement des 64 bits, sinon arrêt sans motif. */
            DEPASSEMENT,
            /** À la sortie : le résultat dans les bornes du type rendu, sinon arrêt sans motif. */
            RESULTAT,
            /**
             * le nombre de lignes que rend l'import d'une lecture, au plus Limites.LIGNES_PAR_LECTURE, sinon arrêt sans motif
             * (le module ne croit pas l'hôte sur parole).
             */
            LIGNES,
            /** l'export direct d'une lecture filtrée s'arrête toujours : elle ne se sert que par pages. */
            FILTREE
        }

        static Controle entree(InfoParametre p, Motif motif) {
            return new Controle(Genre.ENTREE, motif, p, null);
        }

        static Controle depassement(Calcul operation) {
            return new Controle(Genre.DEPASSEMENT, null, null, operation);
        }

        static Controle resultat() {
            return new Controle(Genre.RESULTAT, null, null, null);
        }

        static Controle filtree() {
            return new Controle(Genre.FILTREE, null, null, null);
        }

        static Controle lignes() {
            return new Controle(Genre.LIGNES, null, null, null);
        }
    }

    private static final byte[] EN_TETE = {0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00};

    private static final int I32 = 0x7F;
    private static final int I64 = 0x7E;
    private static final int TYPE_FONCTION = 0x60;
    private static final int BLOC_VIDE = 0x40;
    /** Le genre d'un import ou d'un export : une fonction, ou une mémoire. */
    private static final int GENRE_FONCTION = 0x00;
    private static final int GENRE_MEMOIRE = 0x02;
    /** Des limites de mémoire avec un minimum ET un maximum. */
    private static final int LIMITES_MIN_ET_MAX = 0x01;
    private static final int GLOBALE_MODIFIABLE = 0x01;
    /** Le numéro de la fonction importée `hote.refuser`, et de la globale `libre`. */
    private static final int REFUSER = 0;
    private static final int LIBRE = 0;
    /** Les noms de `$texte` et de `$reserver` dans le listing ; leurs numéros sont vérifiés sur la liste des fonctions. */
    private static final String NOM_DE_TEXTE = "$texte";
    private static final String NOM_DE_RESERVER = "$" + FONCTION_DE_RESERVATION;
    /**
     * L'alignement de `i32.load8_u`, en puissance de 2 : 2^0, un octet, l'alignement naturel d'un octet lu. Écrit dans
     * le binaire tel quel, et dans le listing en octets (`align=1`) ; le décalage est l'argument de l'instruction.
     */
    private static final int ALIGNEMENT_D_UN_OCTET = 0;

    /**
     * Ce qui suit le code d'une instruction dans le binaire. SIGNE32 : un s32, borné (CodeurWasm.signe32) ; SIGNE64 :
     * un s64.
     */
    private enum Suite {
        RIEN, BLOC, INDICE, MEMOIRE, SIGNE32, SIGNE64
    }

    /** Les instructions employées, avec leur code (norme, « Instructions », format binaire). */
    enum Op {
        UNREACHABLE(0x00, "unreachable", Suite.RIEN),
        BLOCK(0x02, "block", Suite.BLOC),
        LOOP(0x03, "loop", Suite.BLOC),
        IF(0x04, "if", Suite.BLOC),
        END(0x0B, "end", Suite.RIEN),
        BR(0x0C, "br", Suite.INDICE),
        BR_IF(0x0D, "br_if", Suite.INDICE),
        CALL(0x10, "call", Suite.INDICE),
        LOCAL_GET(0x20, "local.get", Suite.INDICE),
        LOCAL_SET(0x21, "local.set", Suite.INDICE),
        GLOBAL_GET(0x23, "global.get", Suite.INDICE),
        GLOBAL_SET(0x24, "global.set", Suite.INDICE),
        I32_LOAD8_U(0x2D, "i32.load8_u", Suite.MEMOIRE),
        I32_STORE8(0x3A, "i32.store8", Suite.MEMOIRE),
        I32_CONST(0x41, "i32.const", Suite.SIGNE32),
        I64_CONST(0x42, "i64.const", Suite.SIGNE64),
        I32_EQZ(0x45, "i32.eqz", Suite.RIEN),
        I32_EQ(0x46, "i32.eq", Suite.RIEN),
        I32_LT_U(0x49, "i32.lt_u", Suite.RIEN),
        I32_GT_U(0x4B, "i32.gt_u", Suite.RIEN),
        I32_GE_U(0x4F, "i32.ge_u", Suite.RIEN),
        I64_EQ(0x51, "i64.eq", Suite.RIEN),
        I64_NE(0x52, "i64.ne", Suite.RIEN),
        I64_LT_S(0x53, "i64.lt_s", Suite.RIEN),
        I64_GT_S(0x55, "i64.gt_s", Suite.RIEN),
        I64_LE_S(0x57, "i64.le_s", Suite.RIEN),
        I64_GE_S(0x59, "i64.ge_s", Suite.RIEN),
        I32_ADD(0x6A, "i32.add", Suite.RIEN),
        I32_SUB(0x6B, "i32.sub", Suite.RIEN),
        I32_OR(0x72, "i32.or", Suite.RIEN),
        I64_ADD(0x7C, "i64.add", Suite.RIEN),
        I64_SUB(0x7D, "i64.sub", Suite.RIEN),
        I64_AND(0x83, "i64.and", Suite.RIEN),
        I64_XOR(0x85, "i64.xor", Suite.RIEN),
        I64_EXTEND_I32_U(0xAD, "i64.extend_i32_u", Suite.RIEN);

        final int code;
        final String texte;
        final Suite suite;

        Op(int code, String texte, Suite suite) {
            this.code = code;
            this.texte = texte;
            this.suite = suite;
        }
    }

    /**
     * Une ligne de la liste : une instruction et son argument, ou un commentaire (op null), qui n'a aucun octet.
     * L'argument est tout ce que l'instruction porte dans le binaire : un numéro, une constante, le type d'un bloc
     * (BLOC_VIDE), le décalage d'une lecture en mémoire ; les deux écritures le prennent ici.
     */
    private record Instruction(Op op, long argument, String commentaire) {
    }

    /** Un export du module : son nom, son genre (une fonction ou la mémoire) et son numéro dans ce genre. */
    private record Export(String nom, int genre, int numero) {
    }

    /** Un import du module (une fonction de l'hôte) : son module, son nom et son type. */
    private record Import(String module, String nom, Signature signature) {
    }

    /** Une variable globale, modifiable : son nom dans le listing, son genre et sa valeur de départ. */
    private record Globale(String nom, int genre, long depart) {
    }

    /** Le type d'une fonction : les genres (I32, I64) de ses paramètres et de ses résultats. */
    private record Signature(List<Integer> parametres, List<Integer> resultats) {
    }

    /** Le type d'un import de lecture : (début, taille de la zone des lignes) -> nombre de lignes écrites. */
    private static final Signature TYPE_D_UNE_LECTURE = new Signature(List.of(I32, I32), List.of(I32));
    /** le type de l'import d'une page : (début, taille, après une clé ?, la clé) -> (nombre, suite ?). */
    private static final Signature TYPE_D_UNE_PAGE = new Signature(List.of(I32, I32, I32, I64, I64), List.of(I32, I32));

    /** Le corps d'une fonction en construction : ses variables (paramètres d'abord), ses résultats, ses instructions. */
    private static final class Corps {
        final List<String> noms = new ArrayList<>();
        final List<Integer> genres = new ArrayList<>();
        final List<Integer> resultats = new ArrayList<>();
        final List<Instruction> code = new ArrayList<>();
        /** Les contrôles d'une route, notés à l'écriture de leur arrêt ; vide pour les autres fonctions. */
        final List<Controle> controles = new ArrayList<>();
        int nbParametres = -1;

        /** Une variable de plus : un paramètre tant que fermerLesParametres() n'est pas appelé, une locale ensuite. */
        int variable(String nom, int genre) {
            noms.add(nom);
            genres.add(genre);
            return noms.size() - 1;
        }

        void fermerLesParametres() {
            nbParametres = noms.size();
        }

        Signature signature() {
            return new Signature(List.copyOf(genres.subList(0, nbParametres)), List.copyOf(resultats));
        }

        void ajouter(Op op, long argument) {
            code.add(new Instruction(op, argument, null));
        }

        /** Une instruction sans argument écrit : un bloc reçoit le type vide (BLOC_VIDE), une lecture le décalage 0. */
        void ajouter(Op op) {
            ajouter(op, op.suite == Suite.BLOC ? BLOC_VIDE : 0);
        }

        void commentaire(String texte) {
            code.add(new Instruction(null, 0, texte));
        }
    }

    /** Une fonction définie par le module ; nom (`$reserver`) et export peuvent manquer. */
    private record Fonction(String commentaire, String nom, String export, Corps corps) {
    }

    /**
     * Une valeur qu'on peut relire sans la recalculer : un nombre écrit dans le source, ou des variables locales (un
     * `Int` ou un `Bool` : une ; un `Text` : son début, sa longueur et, après le sas, son nombre de caractères).
     */
    private record Valeur(Type.Genre genre, boolean constante, long nombre, int locale, int longueur, int caracteres) {
        static Valeur constante(long v) {
            return new Valeur(Type.Genre.INT, true, v, -1, -1, -1);
        }

        static Valeur entier(int locale) {
            return new Valeur(Type.Genre.INT, false, 0, locale, -1, -1);
        }

        static Valeur bool(int locale) {
            return new Valeur(Type.Genre.BOOL, false, 0, locale, -1, -1);
        }

        static Valeur texte(int debut, int longueur) {
            return new Valeur(Type.Genre.TEXT, false, 0, debut, longueur, -1);
        }

        /** la clé d'une ligne, un uuid, en deux locales i64 : ses 64 premiers bits (locale), les 64 derniers. */
        static Valeur cle(int haut, int bas) {
            return new Valeur(Type.Genre.REF, false, 0, haut, bas, -1);
        }

        Valeur avecCaracteres(int locale) {
            return new Valeur(genre, false, 0, this.locale, longueur, locale);
        }
    }

    /** Les octets du marqueur : l'en-tête, puis la section `langage:genere`. Tout module produit commence par eux. */
    public static byte[] marqueurWasm() {
        CodeurWasm contenu = new CodeurWasm().nom(NOM_DU_MARQUEUR)
                .octets(CONTENU_DU_MARQUEUR.getBytes(StandardCharsets.UTF_8));
        return new CodeurWasm().octets(EN_TETE).section(0, contenu).enOctets();
    }

    // ------------------------------------------------------------------ ce que le module contient, depuis le modèle

    /** Vrai si une route a une entrée à refuser (un `Int` borné, un `Bool`, un `Text`) : le module importe le refus. */
    public static boolean importeLeRefus(Modele modele) {
        return importeLeRefus(modele, false);
    }

    /** Avec l'option --http : une route servie en HTTP refuse toujours une requête mal formée (motif 7). */
    public static boolean importeLeRefus(Modele modele, boolean http) {
        return !motifsDuModule(modele, http).isEmpty();
    }

    /** Vrai si la route a un export HTTP : option --http, aucune table lue, sans `connected`. */
    public static boolean serviceHttp(InfoRoute route, boolean http) {
        return http && route.tableLue == null && !route.connecte();
    }

    /** Les routes qui ont un export HTTP, dans l'ordre du modèle ; vide sans l'option --http. */
    public static List<InfoRoute> routesHttp(Modele modele, boolean http) {
        List<InfoRoute> r = new ArrayList<>();
        for (InfoRoute route : modele.routes.values()) {
            if (serviceHttp(route, http)) {
                r.add(route);
            }
        }
        return r;
    }

    /** Jamais la table des comptes : ses adresses et ses champs d'autorité (S009) ne sortent pas en liste. */
    public static boolean servieParPages(Modele modele, InfoRoute route, boolean http) {
        return http && modele.badge != null && route.tableLue != null && (route.connecte() || luParTous(route.tableLue))
                && route.tableLue != modele.badge.table();
    }

    private static boolean luParTous(InfoTable table) {
        return table.regles(langage.syntaxe.Arbre.Operation.READ).stream()
                .anyMatch(r -> r.regle.condition() instanceof langage.syntaxe.Arbre.Toujours);
    }

    /** les tables qu'une route rend page par page, chacune une fois, dans l'ordre de Modele.tablesLues. */
    public static List<InfoTable> tablesPaginees(Modele modele, boolean http) {
        List<InfoTable> r = new ArrayList<>();
        for (InfoTable t : modele.tablesLues()) {
            for (InfoRoute route : modele.routes.values()) {
                if (route.tableLue == t && servieParPages(modele, route, http)) {
                    r.add(t);
                    break;
                }
            }
        }
        return r;
    }

    /**
     * Vrai si le module a `reserver`, la globale `libre` et une mémoire où la réserver : une route reçoit un texte, ou
     * une route est servie en HTTP (l'hôte y place la requête).
     */
    public static boolean reserveDeLaPlace(Modele modele, boolean http) {
        return recoitDesTextes(modele) || !routesHttp(modele, http).isEmpty() || !modele.routesQuiEcrivent().isEmpty()
                || !tablesPaginees(modele, http).isEmpty();
    }

    /**
     * Les motifs que le module peut passer à `hote.refuser`, tirés du modèle seul : 1 si une route a un paramètre
     * `Int` borné, 2 un `Bool`, et 3, 4, 5 et 6 un `Text` (son contrôle, puis sa réservation). generer() vérifie que
     * ce sont exactement ceux qu'il émet ; le rapport et le listing donnent ceux-là, et eux seuls.
     */
    public static Set<Motif> motifsDuModule(Modele modele) {
        return motifsDuModule(modele, false);
    }

    /**
     * Avec l'option --http, en plus : 6 (`reserver` existe toujours), 7 et 8 pour toute route servie en HTTP ; 9, 10
     * et 11 pour une route servie qui a des paramètres ; 1 pour un `Int`, même sans bornes (un nombre au-delà des 64
     * bits est hors des bornes de son paramètre).
     */
    public static Set<Motif> motifsDuModule(Modele modele, boolean http) {
        Set<Motif> motifs = EnumSet.noneOf(Motif.class);
        for (InfoRoute r : modele.routes.values()) {
            for (InfoParametre p : r.parametres.values()) {
                if (p.type.genre == Type.Genre.BOOL) {
                    motifs.add(Motif.BOOL_INVALIDE);
                } else if (p.type.genre == Type.Genre.TEXT) {
                    motifs.addAll(EnumSet.of(Motif.UTF8_INVALIDE, Motif.NUL, Motif.TEXTE_HORS_BORNES, Motif.PLACE_REFUSEE));
                } else if (p.type.borne) {
                    motifs.add(Motif.ENTIER_HORS_BORNES);
                }
            }
            // la requête d'une page est vide, ou un curseur : sa forme (7), sa clé (11), et la place demandée.
            if (servieParPages(modele, r, http)) {
                motifs.addAll(EnumSet.of(Motif.PLACE_REFUSEE, Motif.REQUETE_MAL_FORMEE, Motif.VALEUR_MAL_ECRITE));
            }
            // la porte de chemin d'une suppression (`/notes/:id`) n'a ni objet JSON, ni noms à lire : la place demandée, et le
            // segment.
            if (r.ecriture != null && r.parChemin()) {
                motifs.addAll(EnumSet.of(Motif.PLACE_REFUSEE, Motif.VALEUR_MAL_ECRITE));
                continue;
            }
            // la porte JSON d'une route qui écrit refuse comme l'export HTTP d'une route servie.
            if (serviceHttp(r, http) || r.ecriture != null) {
                motifs.addAll(EnumSet.of(Motif.PLACE_REFUSEE, Motif.REQUETE_MAL_FORMEE, Motif.PARAMETRE_INCONNU));
                if (!r.parametres.isEmpty()) {
                    motifs.addAll(EnumSet.of(Motif.PARAMETRE_EN_DOUBLE, Motif.PARAMETRE_MANQUANT, Motif.VALEUR_MAL_ECRITE));
                }
                for (InfoParametre p : r.parametres.values()) {
                    if (p.type.genre == Type.Genre.INT) {
                        motifs.add(Motif.ENTIER_HORS_BORNES);
                    }
                }
            }
        }
        return motifs;
    }

    /**
     *  le nom de l'import qui écrit pour une route : `Note.create`, `Note.update` ou `Note.delete`, sous le module
     *  `hote`.
     */
    public static String importDEcriture(Modele.Ecriture e) {
        return e.table().nom() + "." + e.sorte().methode;
    }

    /**
     * le texte de la requête préparée d'une écriture, écrit ici une fois, aucune valeur dedans (l'hôte le refait
     * depuis la ligne `ecriture` du manifeste et refuse le module s'il diffère). Une création : `INSERT INTO
     * "public"."Note" ("id", <les colonnes du module>, <les colonnes de `me`>) VALUES (?, ...)`, la clé tirée au
     * hasard par l'hôte, les colonnes de `me` liées par lui à l'utilisateur de l'appel ; sans `RETURNING` (il lirait
     * la ligne sous la règle de lecture). Une suppression : `DELETE FROM ONLY "public"."Note" WHERE "id" = ?`, une
     * ligne au plus, par sa clé ; `ONLY` : jamais dans une table qui hériterait de celle-ci (l'hôte refuse aussi toute
     * base où une table du schéma hérite ou est héritée). Une modification : `UPDATE ONLY "public"."Note" SET "title"
     * = ?, ..., "modifiee" = <l'heure de la transaction> WHERE "id" = ?`, la clé, que l'hôte lit dans l'adresse, liée
     * en dernier. La règle d'écriture ou de suppression est la politique de la table, appliquée par PostgreSQL.
     */
    public static String requeteDEcriture(Modele.Ecriture e) {
        String table = Sql.table(e.table().nom());
        if (e.modification()) {
            StringBuilder s = new StringBuilder("UPDATE ONLY " + table + " SET ");
            for (InfoChamp c : e.colonnes()) {
                s.append(Sql.identifiant(c.nom())).append(" = ?, ");
            }
            return s + Sql.identifiant(e.table().changee.nom()) + " = " + GenerateurSql.HEURE_DE_LA_TRANSACTION + " WHERE "
                    + Sql.identifiant(e.table().cle.nom()) + " = ?";
        }
        if (!e.creation()) {
            return "DELETE FROM ONLY " + table + " WHERE " + Sql.identifiant(e.colonnes().get(0).nom()) + " = ?";
        }
        List<String> colonnes = new ArrayList<>();
        colonnes.add(Sql.identifiant(e.table().cle.nom()));
        for (InfoChamp c : e.colonnes()) {
            colonnes.add(Sql.identifiant(c.nom()));
        }
        for (InfoChamp c : e.moi()) {
            colonnes.add(Sql.identifiant(c.nom()));
        }
        return "INSERT INTO " + table + " (" + String.join(", ", colonnes) + ") VALUES ("
                + String.join(", ", java.util.Collections.nCopies(colonnes.size(), "?")) + ")";
    }

    /**
     * le type de l'import d'une écriture : les valeurs des colonnes que le module donne, dans l'ordre de la ligne
     * `ecriture` (une création, une modification), ou la clé (une suppression) ; il rend la clé de la ligne écrite,
     * deux i64.
     */
    private static Signature signatureDEcriture(Modele.Ecriture e) {
        List<Integer> parametres = new ArrayList<>();
        for (InfoChamp c : e.colonnes()) {
            parametres.addAll(genresDe(c.type));
        }
        return new Signature(List.copyOf(parametres), List.of(I64, I64));
    }

    /**
     * les colonnes d'une écriture, pour le manifeste, avec leurs types, dans l'ordre de sa requête préparée : pour une
     * création, la clé (que l'hôte tire au hasard), les colonnes que le module donne, puis celles que l'hôte lie à
     * l'utilisateur de l'appel (`id:Id,title:Text<1..200>,public:Bool,author:Ref<User>`) ; pour une suppression, la
     * clé seule (`id:Id`) ; pour une modification, la clé, les colonnes changées, puis la date de la modification.
     * L'hôte refait la requête depuis ces colonnes, et contrôle chacune dans la base au démarrage.
     */
    static String colonnesDEcriture(Modele.Ecriture e) {
        List<String> colonnes = new ArrayList<>();
        if (e.creation() || e.modification()) {
            colonnes.add(e.table().cle.nom() + ":" + typeDeColonne(e.table().cle.type));
        }
        for (InfoChamp c : e.colonnes()) {
            colonnes.add(c.nom() + ":" + typeDeColonne(c.type));
        }
        for (InfoChamp c : e.moi()) {
            colonnes.add(c.nom() + ":" + typeDeColonne(c.type));
        }
        if (e.modification()) {
            colonnes.add(e.table().changee.nom() + ":" + typeDeColonne(e.table().changee.type));
        }
        return String.join(",", colonnes);
    }

    /**
     * les colonnes que l'hôte lie à l'utilisateur de l'appel, pour le manifeste : `author`, ou `-` ; pour une
     * modification, qui n'en a pas, celle que la requête date elle-même.
     */
    static String colonnesDeMoi(Modele.Ecriture e) {
        if (e.modification()) {
            return e.table().changee.nom();
        }
        List<String> colonnes = new ArrayList<>();
        for (InfoChamp c : e.moi()) {
            colonnes.add(c.nom());
        }
        return colonnes.isEmpty() ? "-" : String.join(",", colonnes);
    }

    /**
     * Le plafond d'un texte reçu, en octets : Limites.OCTETS_PAR_CARACTERE (4) par caractère permis, soit 4 fois la
     * borne haute (UTF-8), le même nombre que la place des textes dans la mémoire (Modele.octetsDesTextes). Au-delà,
     * le texte est refusé (5) avant d'être lu. Il tient dans un i32 : la borne est d'au plus Limites.TEXTE_MAX (un
     * test le vérifie), et l'écriture de l'`i32.const` le contrôle encore.
     */
    public static long plafondDOctets(Type texte) {
        return Math.multiplyExact((long) Limites.OCTETS_PAR_CARACTERE, texte.max);
    }

    /** Vrai si une route reçoit un texte : le module a alors `reserver`, `$texte` et la globale `libre`. */
    public static boolean recoitDesTextes(Modele modele) {
        for (InfoRoute r : modele.routes.values()) {
            for (InfoParametre p : r.parametres.values()) {
                if (p.type.genre == Type.Genre.TEXT) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Le nom de l'import qui lit une table : `Note.all`, sous le module `hote`. */
    public static String importDeLecture(InfoTable table) {
        return table.nom() + ".all";
    }

    /**
     * Le texte de la requête préparée d'une lecture (maillon 2) : ses colonnes nommées, jamais `*`, toutes sauf les
     * `Secret` (Modele.colonnesLues), dans l'ordre de la déclaration, et la table qualifiée par son schéma. Texte
     * fixe, écrit ici une fois, aucune valeur dedans : l'hôte le prépare tel quel, et le refuse s'il diffère de celui
     * qu'il refait lui-même depuis les colonnes du manifeste. Ni `WHERE` (la règle est la politique de la table,
     * appliquée par PostgreSQL), ni `LIMIT` (l'hôte demande au plus une ligne de plus que le plafond, et refuse s'il
     * la reçoit). L'ordre d'un `uuid` est celui de ses 16 octets ; il vient de la classe d'opérateurs par défaut du
     * type, et non d'un opérateur cherché par son nom dans le `search_path`.
     */
    public static String requeteDeLecture(InfoTable table) {
        List<String> colonnes = new ArrayList<>();
        String cle = null;
        for (InfoChamp c : Modele.colonnesLues(table)) {
            colonnes.add(Sql.identifiant(c.nom()));
            if (c.type.genre == Type.Genre.ID) {
                if (cle != null) {
                    throw new IllegalStateException("table " + table.nom() + " : deux colonnes Id lues");
                }
                cle = c.nom();
            }
        }
        if (cle == null) {
            throw new IllegalStateException("table " + table.nom() + " : aucune colonne Id lue");
        }
        return "SELECT " + String.join(", ", colonnes) + " FROM " + Sql.table(table.nom()) + " ORDER BY "
                + Sql.identifiant(cle);
    }

    /** le nom de l'import qui lit une page d'une table : `Note.page`, sous le module `hote`. */
    public static String importDUnePage(InfoTable table) {
        return table.nom() + ".page";
    }

    /**
     * le texte de la requête préparée d'une page, écrit ici, que l'hôte refait et compare. Une ligne de plus que la
     * page : elle dit seulement qu'il y a une suite, et ne sort jamais. Dans l'ordre de la clé, et pour une page
     * suivante après celle du curseur, liée : la base entre dans l'index à sa place, sans relire ce qui précède
     * (jamais d'`OFFSET`). La règle de lecture est la politique de la table : le texte ne fait que retirer des lignes.
     */
    public static String requeteDUnePage(Modele modele, InfoTable table, boolean suivante) {
        List<Bras.Cas> cas = Bras.de(modele, table);
        if (!cas.isEmpty()) {
            List<String> colonnes = new ArrayList<>();
            for (InfoChamp c : Modele.colonnesLues(table)) {
                colonnes.add(c.nom());
            }
            return Bras.requete(table, cas, colonnes, suivante, Limites.LIGNES_PAR_PAGE + 1);
        }
        String tout = requeteDeLecture(table);
        String cle = Sql.identifiant(table.cle.nom());
        String ordre = " ORDER BY " + cle;
        if (!tout.endsWith(ordre)) {
            throw new IllegalStateException("lecture sans l'ordre de la clé : " + tout);
        }
        return tout.substring(0, tout.length() - ordre.length()) + (suivante ? " WHERE " + cle + " > ?" : "") + ordre
                + " LIMIT " + (Limites.LIGNES_PAR_PAGE + 1);
    }

    /**
     * la requête d'une page de cette route filtrée. Le module appelle l'import de la table, comme pour une page sans
     * filtre ; c'est l'hôte qui sait que la route filtre (ligne `filtre`), et par quoi.
     */
    public static String requeteFiltree(InfoRoute route, boolean suivante) {
        List<String> colonnes = new ArrayList<>();
        for (InfoChamp c : Modele.colonnesLues(route.tableLue)) {
            colonnes.add(c.nom());
        }
        return Bras.requeteFiltree(route.tableLue, route.filtre.champ(), colonnes, suivante, Limites.LIGNES_PAR_PAGE + 1);
    }

    /** Les colonnes d'une lecture, pour le manifeste : `id:Id,author:Ref<User>,title:Text<1..200>,public:Bool`. */
    static String colonnesDuManifeste(InfoTable table) {
        List<String> colonnes = new ArrayList<>();
        for (InfoChamp c : Modele.colonnesLues(table)) {
            colonnes.add(c.nom() + ":" + typeDeColonne(c.type));
        }
        return String.join(",", colonnes);
    }

    /** Le type d'une colonne lue, pour le manifeste : `Id`, `Ref<T>`, `Int`, `Int<a..b>`, `Bool`, `Text<a..b>`, `Email`. */
    static String typeDeColonne(Type type) {
        switch (type.genre) {
            case ID:
                return "Id";
            case REF:
                return "Ref<" + type.table + ">";
            case EMAIL:
                return "Email";
            case INT:
            case BOOL:
            case TEXT:
                return typeDuManifeste(type);
            default:
                throw new IllegalStateException("colonne de type " + type.decrire() + " dans une lecture");
        }
    }

    /** Le nombre de pages de la mémoire du module, sans l'option --http. */
    public static int pagesDeMemoire(Modele modele) {
        return pagesDeMemoire(modele, false);
    }

    /** Avec l'option --http : au moins la place d'un appel HTTP de chaque route servie (octetsDUnAppelHttp). */
    public static int pagesDeMemoire(Modele modele, boolean http) {
        boolean memoire = false;
        long octets = 0;
        for (InfoRoute r : modele.routes.values()) {
            for (InfoParametre p : r.parametres.values()) {
                memoire |= p.type.genre == Type.Genre.TEXT;
            }
            octets = Math.max(octets, r.octetsDesTextes());
            if (r.tableLue != null) {
                memoire = true;
                octets = Math.max(octets, Modele.octetsDUneLecture(r.tableLue));
            }
            if (serviceHttp(r, http)) {
                memoire = true;
                octets = Math.max(octets, octetsDUnAppelHttp(r));
            }
            if (servieParPages(modele, r, http)) {
                memoire = true;
                octets = Math.max(octets, octetsDUnePageHttp(r.tableLue));
            }
            // l'hôte place le corps JSON (au plus son plafond) ; ses textes y sont décodés en place.
            if (r.ecriture != null) {
                memoire = true;
                octets = Math.max(octets, r.octetsDuCorps());
            }
        }
        if (!memoire) {
            return 0;
        }
        long pages = Math.max(1, (octets + Limites.PAGE - 1) / Limites.PAGE);
        if (pages > Limites.MAX_PAGES_DE_MEMOIRE) {
            throw new IllegalStateException("mémoire de " + pages + " pages : le Resolveur aurait dû refuser la route");
        }
        return (int) pages;
    }

    /**
     * La taille de la mémoire en octets, pages × Limites.PAGE, calculée en long : `reserver` la compare en
     * `i32.const`, elle doit donc tenir dans un i32 positif. Au-delà, c'est un bogue (Limites.MAX_PAGES_DE_MEMOIRE
     * l'empêche, un test le vérifie) : le générateur s'arrête au lieu d'écrire un nombre tronqué.
     */
    public static int octetsDeLaMemoire(int pages) {
        long octets = Math.multiplyExact((long) pages, Limites.PAGE);
        if (pages < 0 || octets > Integer.MAX_VALUE) {
            throw new IllegalStateException("mémoire de " + pages + " pages, " + octets + " octets : hors d'un i32 positif");
        }
        return (int) octets;
    }

    /**
     * La place d'un appel HTTP de cette route, en octets : la requête (Limites.OCTETS_D_UNE_REQUETE_HTTP au plus), ses
     * textes décodés (pas plus longs que leurs octets bruts, donc la même place au plus, s'il y en a), et la réponse :
     * 20 octets pour un `Int` (`-9223372036854775808`), 5 pour un `Bool` (`false`), et pour un texte 6 octets par
     * octet décodé (la forme `\\u00XX`, la plus longue) plus les deux guillemets.
     */
    public static long octetsDUnAppelHttp(InfoRoute route) {
        long requete = Limites.OCTETS_D_UNE_REQUETE_HTTP;
        boolean textes = route.parametres.values().stream().anyMatch(p -> p.type.genre == Type.Genre.TEXT);
        long reponse;
        switch (route.resultat.genre) {
            case INT:
                reponse = 20;
                break;
            case BOOL:
                reponse = 5;
                break;
            case TEXT:
                reponse = 6 * requete + 2;
                break;
            default:
                throw new IllegalStateException("route servie en HTTP de type " + route.resultat.decrire());
        }
        return requete + (textes ? requete : 0) + reponse;
    }

    /** la place d'un appel qui rend une page : la requête, la zone des lignes, puis le JSON. */
    public static long octetsDUnePageHttp(InfoTable table) {
        return Limites.OCTETS_D_UNE_REQUETE_HTTP + Modele.octetsDeLaZoneDUnePage(table) + Modele.octetsDuJsonDUnePage(table);
    }

    /** Le nombre d'imports du module : `hote.refuser` s'il est importé, puis une lecture par table lue. */
    public static int nombreDImports(Modele modele) {
        return nombreDImports(modele, false);
    }

    public static int nombreDImports(Modele modele, boolean http) {
        return (importeLeRefus(modele, http) ? 1 : 0) + modele.tablesLues().size() + modele.routesQuiEcrivent().size()
                + tablesPaginees(modele, http).size();
    }

    /**
     *  le numéro de la fonction importée qui lit une page de cette table : après les lectures et les écritures.
     */
    public static int numeroDeLaPage(Modele modele, InfoTable table, boolean http) {
        int rang = tablesPaginees(modele, http).indexOf(table);
        if (rang < 0) {
            throw new IllegalStateException("table sans page : " + table.nom());
        }
        return (importeLeRefus(modele, http) ? 1 : 0) + modele.tablesLues().size() + modele.routesQuiEcrivent().size()
                + rang;
    }

    /**
     * le numéro de la fonction importée qui écrit pour cette route : après `hote.refuser` et les lectures, dans
     * l'ordre des routes qui écrivent.
     */
    public static int numeroDeLEcriture(Modele modele, InfoRoute route, boolean http) {
        int rang = modele.routesQuiEcrivent().indexOf(route);
        if (rang < 0) {
            throw new IllegalStateException("route qui n'écrit pas : " + route.nom());
        }
        return (importeLeRefus(modele, http) ? 1 : 0) + modele.tablesLues().size() + rang;
    }

    /** Le numéro de la fonction importée qui lit cette table : après `hote.refuser`, dans l'ordre de Modele.tablesLues. */
    public static int numeroDeLImport(Modele modele, InfoTable table) {
        return numeroDeLImport(modele, table, false);
    }

    public static int numeroDeLImport(Modele modele, InfoTable table, boolean http) {
        int rang = modele.tablesLues().indexOf(table);
        if (rang < 0) {
            throw new IllegalStateException("table non lue : " + table.nom());
        }
        return (importeLeRefus(modele, http) ? 1 : 0) + rang;
    }

    /** Le numéro de la fonction d'une route dans le module : après les imports, s'il y en a. */
    public static int numeroDeLaRoute(Modele modele, int rang) {
        return numeroDeLaRoute(modele, rang, false);
    }

    public static int numeroDeLaRoute(Modele modele, int rang, boolean http) {
        return nombreDImports(modele, http) + rang;
    }

    /** « (i64, i64) -> i64 », « (i32, i32) -> (i32, i32) » : le type de la fonction d'une route, pour le rapport. */
    public static String typeDeLaRoute(InfoRoute route) {
        List<Integer> parametres = new ArrayList<>();
        for (InfoParametre p : route.parametres.values()) {
            parametres.addAll(genresDe(p.type));
        }
        List<Integer> resultats = genresDe(route.resultat);
        String rendu = String.join(", ", nomsDesGenres(resultats));
        return "(" + String.join(", ", nomsDesGenres(parametres)) + ") -> " + (resultats.size() == 1 ? rendu : "(" + rendu + ")");
    }

    /**
     * Les genres WebAssembly d'une valeur de ce type : `Int` un i64, `Bool` un i32, `Text` deux i32, une liste de
     * lignes deux i32 aussi, le début de ses blocs et leur nombre.
     */
    private static List<Integer> genresDe(Type type) {
        switch (type.genre) {
            case INT:
                return List.of(I64);
            case BOOL:
                return List.of(I32);
            case TEXT:
            case LISTE:
                return List.of(I32, I32);
            case ID:
            case REF:
                // la clé d'une ligne, un uuid : ses 64 premiers bits, puis les 64 derniers.
                return List.of(I64, I64);
            default:
                throw new IllegalStateException("type de route inattendu : " + type.decrire());
        }
    }

    private static List<String> nomsDesGenres(List<Integer> genres) {
        List<String> noms = new ArrayList<>();
        for (int g : genres) {
            noms.add(nomDuGenre(g));
        }
        return noms;
    }

    /**
     * « i64 » ou « i32 » : le nom d'un genre de valeur, pour le listing et le rapport, en un seul endroit. Un autre
     * genre est un bogue du générateur : il s'arrête, au lieu d'écrire « i32 » pour lui.
     */
    private static String nomDuGenre(int genre) {
        if (genre == I64) {
            return "i64";
        }
        if (genre == I32) {
            return "i32";
        }
        throw new IllegalStateException("genre de valeur inconnu : 0x" + Integer.toHexString(genre));
    }

    // ------------------------------------------------------------------ génération

    private final Modele modele;
    private final Tampon.Budget budget;
    /** Le rôle applicatif du schéma (option --role) : le manifeste le nomme quand une route lit la base. */
    private final String role;
    /** L'option --http : chaque route qui ne lit pas la base a aussi son export HTTP. */
    private final boolean http;
    private byte[] binaire;
    private String listing;
    /**
     * Les lignes du manifeste qui décrivent le module (mémoire, imports, exports, routes), écrites par generer() depuis
     * les tables du binaire ; manifeste() y ajoute l'en-tête et les empreintes.
     */
    private List<String> lignesDuManifeste;
    /** Les motifs que le module peut passer à `hote.refuser`, relevés pendant la génération. */
    private final Set<Motif> motifs = EnumSet.noneOf(Motif.class);
    /** Les contrôles émis dans chaque route, dans l'ordre du module, relevés pendant la génération. */
    private final Map<InfoRoute, List<Controle>> controlesDesRoutes = new LinkedHashMap<>();
    private final Map<InfoRoute, Integer> portes = new LinkedHashMap<>();

    /** le numéro de la porte (JSON, ou de chemin) de cette route qui écrit, l'export qui porte son nom. */
    public int porteDe(InfoRoute route) {
        if (binaire == null) {
            generer();
        }
        Integer numero = portes.get(route);
        if (numero == null) {
            throw new IllegalStateException("route sans porte : " + route.nom());
        }
        return numero;
    }

    public GenerateurWasm(Modele modele, Tampon.Budget budget, String role) {
        this(modele, budget, role, false);
    }

    public GenerateurWasm(Modele modele, Tampon.Budget budget, String role, boolean http) {
        this.modele = modele;
        this.budget = budget;
        this.role = role;
        this.http = http;
    }

    /** L'option --http : le rapport le dit, avec les exports HTTP. */
    public boolean http() {
        return http;
    }

    /** Les octets du module, générés au premier appel. */
    public byte[] binaire() {
        if (binaire == null) {
            generer();
        }
        return binaire;
    }

    /**
     * Les contrôles émis dans cette route, dans l'ordre où le module les exécute : ceux que generer() a écrits, chacun
     * avec son `unreachable`, ce qu'il vérifie. Le rapport les imprime d'ici.
     */
    public List<Controle> controlesDe(InfoRoute route) {
        if (binaire == null) {
            generer();
        }
        List<Controle> controles = controlesDesRoutes.get(route);
        if (controles == null) {
            throw new IllegalStateException("route absente du module : " + route.nom());
        }
        return controles;
    }

    /** Le listing texte du module, généré au premier appel. */
    public String listing() {
        if (listing == null) {
            generer();
        }
        return listing;
    }

    /** Le nom du module dans le manifeste, et celui du schéma : les noms de fichier que la ligne de commande écrit. */
    public static final String NOM_DU_MODULE = "module.wasm";
    public static final String NOM_DU_SCHEMA = "schema.sql";

    /**
     * Le manifeste, écrit dans le budget commun.
     * # langage:genere manifeste.txt
     * format  1 compilateur   &lt;version&gt; empreinte       source  &lt;SHA-256 des octets du source&gt; empreinte
     * module.wasm     &lt;SHA-256 du module&gt; empreinte     schema.sql      &lt;SHA-256 du schéma, ou « aucun »&gt;
     * memoire &lt;pages minimum&gt;   &lt;pages maximum&gt;      (ou : memoire        aucune) import  hote    refuser
     * fonction        i32     -          (zéro ou plus, dans l'ordre de la section 2) export  GET /suivant    fonction
     * i64     i64           (un ou plus, dans l'ordre de la section 7) export memoire memoire route   GET /suivant
     * n:Int&lt;0..1000&gt;    Int     anonyme        (une par route, dans l'ordre des exports) requete        Note.all
     * Note    100     49      id:Id,author:Ref&lt;User&gt;,... SELECT "id", ... FROM "public"."Note" ORDER BY "id"
     * lecture    GET /notes      Note.all        connecte                (ou anonyme) badge      User    id      email
     * password        Text&lt;15..200&gt;     43200000        900000  5       60000   app_badge   (format 2) role
     * app fin </pre> La ligne `badge` n'existe que si le source a un bloc `badge` ; le format est alors 2, et la ligne
     * `role` est toujours écrite. Ses champs : la table des comptes, sa clé, l'identifiant, le secret, les bornes du
     * mot de passe, la durée d'une session, celle de l'inactivité (en millisecondes), le nombre d'essais par adresse,
     * leur fenêtre (en millisecondes), le rôle du badge. Un type de fonction s'écrit par ses genres séparés par des
     * virgules (`i32,i32`), `-` s'il n'y en a aucun ; les paramètres d'une route par `nom:Type`, séparés par des
     * virgules, `-` s'il n'y en a aucun ; un type de route par son nom résolu (`Int`, `Int<a..b>`, `Bool`, `Text`,
     * `Text<a..b>`, `List<Table>`), sans alias ; le dernier champ d'une ligne `route`, `connecte` si la route porte
     * `connected`, `anonyme` sinon, qu'elle lise la base ou non (l'hôte le lit d'abord, et ne sert jamais sans badge
     * une route `connecte`). Un champ qui contiendrait une tabulation, une fin de ligne ou un caractère hors de
     * l'ASCII imprimable est un bogue : le générateur s'arrête.
     *
     * `page &lt;Table&gt;.page &lt;Table&gt; 20 &lt;octets de textes au plus&gt; &lt;première page&gt; &lt;page
     * suivante&gt;`, une ligne par import de page, entre les lignes `lecture` et `ecriture` ; seulement si une route
     * rend des pages (rendDesPages).
     *
     * `requete` : une par import de lecture, dans l'ordre des imports ; l'import, la table, le plafond de lignes, la
     * taille du bloc d'une ligne en octets, les colonnes lues (`nom:Type`, dans l'ordre du bloc : `Id`, `Ref<T>`,
     * `Int`, `Int<a..b>`, `Bool`, `Text<a..b>`, `Email`) et le texte exact de la requête préparée (requeteDeLecture).
     * `lecture` : une par route qui lit, dans l'ordre des routes ; la route, son import, et `connecte` (l'hôte pose un
     * utilisateur) ou `anonyme` (aucun). `role` : le rôle applicatif du schéma, dont le rôle de connexion de l'hôte
     * doit être membre.
     *
     * @param empreinteDuSource SHA-256 des octets du source, celle du rapport
     * @param schemaSql le schéma produit, ou null s'il n'y en a pas
     */
    public String manifeste(String version, String empreinteDuSource, String schemaSql) {
        if (binaire == null) {
            generer();
        }
        Tampon t = new Tampon(budget);
        t.ligne(MARQUEUR_MANIFESTE);
        t.ligne(champs("format", String.valueOf(modele.badge != null ? FORMAT_AVEC_BADGE : FORMAT_DU_MANIFESTE)));
        t.ligne(champs("compilateur", version));
        t.ligne(champs("empreinte", "source", empreinteDuSource));
        t.ligne(champs("empreinte", NOM_DU_MODULE, GenerateurRapport.sha256(binaire)));
        t.ligne(champs("empreinte", NOM_DU_SCHEMA,
                schemaSql == null ? "aucun" : GenerateurRapport.sha256(schemaSql.getBytes(StandardCharsets.UTF_8))));
        for (String ligne : lignesDuManifeste) {
            t.ligne(ligne);
        }
        t.ligne("fin");
        String texte = t.toString();
        // le plafond de l'hôte sur le manifeste (Limites.OCTETS_DU_MANIFESTE). Le manifeste est en ASCII : un caractère, un
        // octet. Au-delà, l'hôte refuserait de charger le module : B006, rien n'est produit.
        long octets = texte.getBytes(StandardCharsets.UTF_8).length;
        if (octets > Limites.OCTETS_DU_MANIFESTE) {
            throw new Tampon.SortieTropGrosse("Ce source ferait un manifeste de " + octets + " octets, plus que "
                    + (Limites.OCTETS_DU_MANIFESTE / (1024 * 1024)) + " Mio (" + Limites.OCTETS_DU_MANIFESTE + " octets), le"
                    + " plafond de l'hôte : ses routes ont trop de paramètres, ou sont trop nombreuses. Réduis-les, ou"
                    + " découpe le source.");
        }
        return texte;
    }

    /**
     * Une ligne du manifeste : ses champs, séparés par une tabulation. Chaque champ est non vide et en ASCII imprimable
     * (de l'espace au tilde) ; sinon c'est un bogue (les noms de routes et de paramètres sont ainsi faits, l'analyseur
     * le garantit), et le générateur s'arrête au lieu d'écrire une ligne que l'hôte lirait autrement.
     */
    private static String champs(String... champs) {
        for (String c : champs) {
            if (c == null || c.isEmpty()) {
                throw new IllegalStateException("champ vide dans le manifeste : " + List.of(champs));
            }
            for (int k = 0; k < c.length(); k++) {
                char x = c.charAt(k);
                if (x < 0x20 || x > 0x7E) {
                    throw new IllegalStateException("caractère 0x" + Integer.toHexString(x) + " dans un champ du manifeste : "
                            + c);
                }
            }
        }
        return String.join("\t", champs);
    }

    /** « i32,i64 », ou « - » : des genres de valeur, pour le manifeste. */
    private static String genresDuManifeste(List<Integer> genres) {
        return genres.isEmpty() ? "-" : String.join(",", nomsDesGenres(genres));
    }

    /** « Int<0..1000> », « Bool », « Text » : le type résolu d'un paramètre ou d'un résultat, pour le manifeste. */
    static String typeDuManifeste(Type type) {
        switch (type.genre) {
            case INT:
                return type.borne ? "Int<" + type.min + ".." + type.max + ">" : "Int";
            case BOOL:
                return "Bool";
            case TEXT:
                return type.borne ? "Text<" + type.min + ".." + type.max + ">" : "Text";
            case LISTE:
                return "List<" + type.table + ">";
            case REF:
                return "Ref<" + type.table + ">";
            default:
                throw new IllegalStateException("type de route inattendu dans le manifeste : " + type.decrire());
        }
    }

    /** « n:Int<0..1000>,b:Bool », ou « - » : les paramètres d'une route, pour le manifeste. */
    private static String parametresDuManifeste(InfoRoute route) {
        List<String> parametres = new ArrayList<>();
        // la clé d'une route PATCH y est, à sa place dans le source : l'hôte sait par le chemin que c'est la sienne.
        for (langage.syntaxe.Arbre.Parametre d : route.decl.parametres()) {
            InfoParametre cle = route.cleDuChemin;
            InfoParametre p = cle != null && cle.nom().equals(d.nom()) ? cle : route.parametres.get(d.nom());
            parametres.add(p.nom() + ":" + typeDuManifeste(p.type));
        }
        return parametres.isEmpty() ? "-" : String.join(",", parametres);
    }

    private void generer() {
        List<InfoRoute> routes = new ArrayList<>(modele.routes.values());
        boolean refus = importeLeRefus(modele, http);
        boolean textes = recoitDesTextes(modele);
        List<InfoRoute> servies = routesHttp(modele, http);
        boolean reservation = reserveDeLaPlace(modele, http);
        List<InfoTable> lues = modele.tablesLues();
        List<InfoRoute> ecritures = modele.routesQuiEcrivent();
        List<InfoTable> paginees = tablesPaginees(modele, http);
        int pages = pagesDeMemoire(modele, http);
        int nbImports = nombreDImports(modele, http);
        // Les numéros des fonctions : les imports (le refus, puis les lectures), les routes, puis la réservation et le contrôle
        // des textes ; avec --http, puis les fonctions de la requête et de la réponse, puis un export HTTP par route servie.
        int numeroDeReserver = nbImports + routes.size();
        int numeroDeTexte = numeroDeReserver + 1;

        List<Fonction> fonctions = new ArrayList<>();
        int rang = 0;
        for (InfoRoute route : routes) {
            Corps corps = corpsDeRoute(route, numeroDeTexte);
            // un contrôle noté par arrêt écrit, ni plus ni moins ; le rapport imprime cette liste.
            long arrets = corps.code.stream().filter(i -> i.op() == Op.UNREACHABLE).count();
            if (arrets != corps.controles.size()) {
                throw new IllegalStateException("route " + route.nom() + " : " + arrets + " arrêts émis, "
                        + corps.controles.size() + " contrôles notés");
            }
            controlesDesRoutes.put(route, List.copyOf(corps.controles));
            // Une route servie en HTTP est appelée par son export HTTP : le listing la nomme alors, `$route0`. Une route qui écrit
            // est appelée par sa porte JSON, qui seule porte son nom à l'export.
            boolean ecrit = route.ecriture != null;
            fonctions.add(new Fonction(Afficheur.signature(route.decl) + "  (source, ligne " + route.decl.pos().ligne()
                    + ")" + (ecrit ? " ; non exportée : sa porte " + (route.parChemin() ? "de chemin" : "JSON")
                    + " l'appelle" : ""), servies.isEmpty()
                    && ecritures.isEmpty() ? null : "$route" + rang, ecrit ? null : route.nom(), corps));
            rang++;
        }
        if (reservation) {
            fonctions.add(new Fonction("réserve la place d'un texte reçu" + (servies.isEmpty() ? "" : ", de la requête "
                    + "HTTP ou de sa réponse") + ", pour l'hôte ; refus " + Motif.PLACE_REFUSEE.code + " si elle ne tient "
                    + "pas dans la mémoire qui reste", NOM_DE_RESERVER, FONCTION_DE_RESERVATION, corpsDeReserver(pages)));
        }
        if (textes) {
            fonctions.add(new Fonction("contrôle un texte reçu : au plus `plafond` octets (sinon refus "
                    + Motif.TEXTE_HORS_BORNES.code + ", sans le lire), de l'UTF-8 bien formé (sinon refus "
                    + Motif.UTF8_INVALIDE.code + "), sans NUL (sinon refus " + Motif.NUL.code + "), la première faute lue "
                    + "donnant le motif ; rend son nombre de caractères", NOM_DE_TEXTE, null, corpsDeTexte()));
        }
        if (!servies.isEmpty() || !ecritures.isEmpty() || !paginees.isEmpty()) {
            ajouterLeServiceHttp(fonctions, servies, ecritures, nbImports, numeroDeReserver);
        }
        // le rapport annonce les motifs tirés du modèle. Ce sont ceux que le module emploie, ou rien.
        if (!motifs.equals(motifsDuModule(modele, http))) {
            throw new IllegalStateException("motifs émis " + motifs + ", attendus " + motifsDuModule(modele, http));
        }

        // ce que le listing nomme, le binaire le numérote, et les deux le prennent dans ces tables, tirées de la liste des
        // fonctions : les noms des fonctions par numéro (l'import, puis chaque fonction définie ; une route n'en a pas), les
        // globales, les exports dans l'ordre de la section 7 (les routes, puis `reserver`, puis la mémoire). Un appel ou une
        // globale sans nom y est un bogue, et le listing s'arrête au lieu d'écrire `null`.
        List<String> nomsDesFonctions = new ArrayList<>();
        if (refus) {
            nomsDesFonctions.add("$" + FONCTION_DE_REFUS);
        }
        for (InfoTable t : lues) {
            nomsDesFonctions.add("$" + importDeLecture(t));
        }
        for (InfoRoute r : ecritures) {
            nomsDesFonctions.add("$" + importDEcriture(r.ecriture));
        }
        for (InfoTable t : paginees) {
            nomsDesFonctions.add("$" + importDUnePage(t));
        }
        for (Fonction f : fonctions) {
            nomsDesFonctions.add(f.nom());
        }
        if ((reservation && !NOM_DE_RESERVER.equals(nomsDesFonctions.get(numeroDeReserver)))
                || (textes && !NOM_DE_TEXTE.equals(nomsDesFonctions.get(numeroDeTexte)))) {
            throw new IllegalStateException("numéros de " + NOM_DE_RESERVER + " (" + numeroDeReserver + ") et de "
                    + NOM_DE_TEXTE + " (" + numeroDeTexte + ") faux : " + nomsDesFonctions);
        }
        for (InfoTable t : lues) {
            if (!("$" + importDeLecture(t)).equals(nomsDesFonctions.get(numeroDeLImport(modele, t, http)))) {
                throw new IllegalStateException("numéro de l'import de " + t.nom() + " faux : " + nomsDesFonctions);
            }
        }
        for (InfoRoute r : ecritures) {
            if (!("$" + importDEcriture(r.ecriture)).equals(nomsDesFonctions.get(numeroDeLEcriture(modele, r, http)))) {
                throw new IllegalStateException("numéro de l'écriture de " + r.nom() + " faux : " + nomsDesFonctions);
            }
        }
        for (InfoTable t : paginees) {
            if (!("$" + importDUnePage(t)).equals(nomsDesFonctions.get(numeroDeLaPage(modele, t, http)))) {
                throw new IllegalStateException("numéro de la page de " + t.nom() + " faux : " + nomsDesFonctions);
            }
        }
        List<Globale> globales = reservation ? List.of(new Globale("$libre", I32, 0)) : List.of();
        List<String> nomsDesGlobales = new ArrayList<>();
        for (Globale g : globales) {
            nomsDesGlobales.add(g.nom());
        }
        // Les routes d'abord, dans l'ordre du source, chacune sous son nom : la fonction de la route, ou sa porte JSON si elle
        // écrit ; puis les autres exports, dans l'ordre des fonctions.
        List<Export> exports = new ArrayList<>();
        for (int k = 0; k < routes.size(); k++) {
            InfoRoute route = routes.get(k);
            exports.add(new Export(route.nom(), GENRE_FONCTION, route.ecriture != null ? portes.get(route) : nbImports + k));
        }
        for (int k = routes.size(); k < fonctions.size(); k++) {
            if (fonctions.get(k).export() != null && !portes.containsValue(nbImports + k)) {
                exports.add(new Export(fonctions.get(k).export(), GENRE_FONCTION, nbImports + k));
            }
        }
        for (int k = 0; k < routes.size(); k++) {
            String attendu = routes.get(k).ecriture != null ? null : routes.get(k).nom();
            if (!java.util.Objects.equals(attendu, fonctions.get(k).export())) {
                throw new IllegalStateException("export de la route " + routes.get(k).nom() + " faux : "
                        + fonctions.get(k).export());
            }
        }
        if (pages > 0) {
            exports.add(new Export(NOM_DE_LA_MEMOIRE, GENRE_MEMOIRE, 0));
        }

        // Les imports : la liste dont la section 2 ET le manifeste sont tirés. Le refus d'abord, puis une lecture par table lue,
        // de type (début, taille de la zone) -> nombre de lignes.
        Signature typeDuRefus = new Signature(List.of(I32), List.of());
        List<Import> imports = new ArrayList<>();
        if (refus) {
            imports.add(new Import(MODULE_DE_L_HOTE, FONCTION_DE_REFUS, typeDuRefus));
        }
        for (InfoTable t : lues) {
            imports.add(new Import(MODULE_DE_L_HOTE, importDeLecture(t), TYPE_D_UNE_LECTURE));
        }
        for (InfoRoute r : ecritures) {
            imports.add(new Import(MODULE_DE_L_HOTE, importDEcriture(r.ecriture), signatureDEcriture(r.ecriture)));
        }
        for (InfoTable t : paginees) {
            imports.add(new Import(MODULE_DE_L_HOTE, importDUnePage(t), TYPE_D_UNE_PAGE));
        }
        if (imports.size() != nbImports) {
            throw new IllegalStateException(imports.size() + " imports, " + nbImports + " comptés pour les numéros");
        }

        // Les types, dans l'ordre des fonctions qui les emploient (les imports d'abord), sans doublon.
        Map<Signature, Integer> types = new LinkedHashMap<>();
        for (Import i : imports) {
            types.putIfAbsent(i.signature(), types.size());
        }
        for (Fonction f : fonctions) {
            types.putIfAbsent(f.corps().signature(), types.size());
        }

        // Le manifeste, depuis les mêmes tables que les sections 2, 5 et 7 : le nombre de pages, la liste des imports, la liste
        // des exports, et le type de chaque fonction (celui que la section 3 numérote).
        List<String> manifeste = new ArrayList<>();
        manifeste.add(pages > 0 ? champs("memoire", String.valueOf(pages), String.valueOf(pages)) : champs("memoire", "aucune"));
        for (Import i : imports) {
            manifeste.add(champs("import", i.module(), i.nom(), "fonction", genresDuManifeste(i.signature().parametres()),
                    genresDuManifeste(i.signature().resultats())));
        }
        for (Export e : exports) {
            if (e.genre() == GENRE_FONCTION) {
                Signature s = e.numero() < nbImports ? imports.get(e.numero()).signature()
                        : fonctions.get(e.numero() - nbImports).corps().signature();
                manifeste.add(champs("export", e.nom(), "fonction", genresDuManifeste(s.parametres()),
                        genresDuManifeste(s.resultats())));
            } else if (e.genre() == GENRE_MEMOIRE) {
                manifeste.add(champs("export", e.nom(), "memoire"));
            } else {
                throw new IllegalStateException("genre d'export inconnu pour le manifeste : " + e.genre());
            }
        }
        // chaque ligne `route` dit si la route est `connected`, qu'elle lise la base ou non ; l'hôte le lit avant de regarder si
        // elle a un export HTTP, et ne sert jamais sans badge une route `connecte`.
        for (InfoRoute route : routes) {
            manifeste.add(champs("route", route.nom(), parametresDuManifeste(route), typeDuManifeste(route.resultat),
                    route.connecte() ? "connecte" : "anonyme"));
        }
        // seulement si une route lit la base : la requête préparée de chaque import de lecture, la lecture de chaque route (avec
        // ou sans utilisateur), puis le rôle applicatif du schéma. Voir manifeste().
        for (InfoTable t : lues) {
            manifeste.add(champs("requete", importDeLecture(t), t.nom(), String.valueOf(Limites.LIGNES_PAR_LECTURE),
                    String.valueOf(Modele.octetsDUnBloc(t)), colonnesDuManifeste(t), requeteDeLecture(t)));
        }
        for (InfoRoute route : routes) {
            if (route.tableLue != null) {
                manifeste.add(champs("lecture", route.nom(), importDeLecture(route.tableLue),
                        route.connecte() ? "connecte" : "anonyme"));
            }
        }
        // seulement avec --http et un badge : une ligne par table rendue page par page (ses colonnes sont celles de sa ligne
        // `requete`). Voir manifeste().
        for (InfoTable t : paginees) {
            manifeste.add(champs("page", importDUnePage(t), t.nom(), String.valueOf(Limites.LIGNES_PAR_PAGE),
                    String.valueOf(Modele.octetsDesTextesDUnePage(t)), requeteDUnePage(modele, t, false),
                    requeteDUnePage(modele, t, true), Bras.ecrits(modele, t)));
        }
        // une ligne par route qui filtre sa lecture, dans l'ordre des routes. Voir manifeste().
        for (InfoRoute route : routes) {
            if (route.filtre != null) {
                manifeste.add(champs("filtre", route.nom(), route.filtre.champ().nom(), route.filtre.parametre() == null ? "me"
                        : ":" + route.filtre.parametre().nom(), requeteFiltree(route, false), requeteFiltree(route, true)));
            }
        }
        // seulement si une route écrit : une ligne par route qui écrit, dans l'ordre des routes. Voir manifeste().
        for (InfoRoute route : ecritures) {
            manifeste.add(champs("ecriture", route.nom(), importDEcriture(route.ecriture),
                    colonnesDEcriture(route.ecriture), colonnesDeMoi(route.ecriture),
                    String.valueOf(route.octetsDuCorps()), requeteDEcriture(route.ecriture)));
        }
        // seulement si le source a un bloc `badge` (le manifeste passe alors au format 2) : la table des comptes, sa clé,
        // l'identifiant, le secret et ses bornes, la session, l'inactivité, les essais et leur fenêtre (en millisecondes), le
        // rôle du badge. L'hôte refait lui-même les textes SQL du badge depuis ces noms.
        Modele.InfoBadge badge = modele.badge;
        if (badge != null) {
            manifeste.add(champs("badge", badge.table().nom(), badge.cle().nom(), badge.login().nom(),
                    badge.secret().nom(), "Text<" + badge.minimum() + ".." + badge.maximum() + ">",
                    String.valueOf(badge.decl().session()), String.valueOf(badge.decl().inactivite()),
                    String.valueOf(badge.decl().essais()), String.valueOf(badge.decl().fenetre()),
                    GenerateurSql.roleDuBadge(role)));
        }
        if (!lues.isEmpty() || !ecritures.isEmpty() || badge != null) {
            manifeste.add(champs("role", role));
        }

        // Le listing est écrit au fil de l'eau dans le budget : c'est lui qui arrête un module démesuré, avant que
        // le binaire (trois à cinq fois plus petit) n'ait grossi.
        Tampon wat = new Tampon(budget);
        wat.ligne(MARQUEUR_WAT);
        wat.ligne(";; Listing de module.wasm, tiré des mêmes instructions que le binaire, pour la relecture.");
        wat.ligne(";; En tête du binaire, juste après l'en-tête, la section personnalisée `" + NOM_DU_MARQUEUR
                + "` (le marqueur) : elle n'a pas d'équivalent dans ce listing.");
        if (!lues.isEmpty()) {
            List<String> nomsLus = new ArrayList<>();
            for (InfoTable t : lues) {
                nomsLus.add(MODULE_DE_L_HOTE + "." + importDeLecture(t));
            }
            wat.ligne(";; Imports : " + (refus ? MODULE_DE_L_HOTE + "." + FONCTION_DE_REFUS + ", pour refuser une entrée "
                    + "en donnant un motif, puis " : "") + "une lecture par table lue : "
                    + String.join(", ", nomsLus) + " ; une mémoire de taille fixe, exportée" + (reservation
                    ? ", et une globale" : "") + " ; aucune table de fonctions.");
            for (Motif m : motifs) {
                wat.ligne(";; Refus " + m.code + " : " + m.sens + ".");
            }
            wat.ligne(";; Une lecture : l'hôte exécute la requête préparée du manifeste, sous la règle de lecture de la "
                    + "table, avec l'utilisateur qu'il pose lui-même, écrit les lignes dans la zone que le module lui "
                    + "donne (début, taille), et rend leur nombre.");
            boolean calculs = routes.stream().anyMatch(r -> r.tableLue == null);
            wat.ligne(";; Un arrêt sans motif (unreachable seul) n'est pas une entrée refusée : " + (calculs
                    ? "un dépassement, un résultat hors de ses bornes, " : "") + (textes ? "une zone de texte hors de la "
                    + "place réservée, " : "") + "un nombre de lignes au-delà de " + Limites.LIGNES_PAR_LECTURE
                    + ", soit un bogue.");
        } else if (!refus) {
            wat.ligne(";; Aucun import, aucune mémoire, aucune table, aucune globale.");
        } else {
            wat.ligne(";; Un import, " + MODULE_DE_L_HOTE + "." + FONCTION_DE_REFUS + ", pour refuser une entrée en "
                    + "donnant un motif ; " + (pages == 0 ? "aucune mémoire, aucune table, aucune globale."
                            : "une mémoire de taille fixe, exportée, et une globale ; aucune table."));
            for (Motif m : motifs) {
                wat.ligne(";; Refus " + m.code + " : " + m.sens + ".");
            }
            wat.ligne(";; Un arrêt sans motif (unreachable seul) n'est pas une entrée refusée : un dépassement, un résultat "
                    + "hors de ses bornes" + (pages == 0 ? "" : ", une zone de texte hors de la place réservée")
                    + ", soit un bogue.");
        }
        if (!ecritures.isEmpty()) {
            List<String> nomsEcrits = new ArrayList<>();
            for (InfoRoute r : ecritures) {
                nomsEcrits.add(MODULE_DE_L_HOTE + "." + importDEcriture(r.ecriture));
            }
            wat.ligne(";; Étape 6 : une écriture par route qui écrit, importée : " + String.join(", ", nomsEcrits)
                    + ". L'export d'une telle route est sa porte JSON, de type (i32, i32) -> (i64, i64) : l'hôte y place le "
                    + "corps JSON par `" + FONCTION_DE_RESERVATION + "`, le module le lit lui-même (motifs 7 à 11), appelle "
                    + "la route, qui fait son sas puis appelle l'écriture, et rend la clé de la ligne écrite.");
            if (ecritures.stream().anyMatch(InfoRoute::parChemin)) {
                wat.ligne(";; Une suppression dont le chemin donne la clé (`/notes/:id`) n'a pas de corps ; son "
                        + "export, du même type, est sa porte de chemin : l'hôte y place le segment brut de l'adresse, le "
                        + "module le lit lui-même (un uuid de 36 octets, en minuscules, sinon motif "
                        + Motif.VALEUR_MAL_ECRITE.code + ").");
            }
            if (ecritures.stream().anyMatch(r -> r.cleDuChemin != null)) {
                wat.ligne(";; Une modification (`PATCH /notes/:id`) passe par une porte JSON ; la clé de son chemin "
                        + "n'arrive pas au module : l'hôte la lit, la lie à la requête, et rend celle de la ligne modifiée.");
            }
        }
        if (!servies.isEmpty()) {
            wat.ligne(";; Étape 5 (option --http) : chaque route qui ne lit pas la base a aussi un export `"
                    + PREFIXE_HTTP + "<route>`, de type (i32, i32) -> (i32, i32). L'hôte place les octets bruts de la "
                    + "requête (ce qui suit `?`, au plus " + Limites.OCTETS_D_UNE_REQUETE_HTTP + ") par `"
                    + FONCTION_DE_RESERVATION + "` ; le module y lit lui-même les paires `nom=valeur`, refuse ce qui ne va "
                    + "pas (motifs 7 à 11, puis ceux de la route), appelle la route et rend la zone du JSON de son résultat.");
        }
        if (!paginees.isEmpty()) {
            List<String> nomsDesPages = new ArrayList<>();
            for (InfoTable t : paginees) {
                nomsDesPages.add(MODULE_DE_L_HOTE + "." + importDUnePage(t));
            }
            wat.ligne(";; (option --http, un bloc badge) : une route `connected` qui lit une table a aussi un export `"
                    + PREFIXE_HTTP + "<route>`, de type (i32, i32) -> (i32, i32), qui rend une page : la requête est vide "
                    + "(la première page) ou `" + Limites.CURSEUR + "<clé>` (les lignes après cette clé), rien d'autre "
                    + "(motifs 7 et 11). Une lecture de page par table, importée : " + String.join(", ", nomsDesPages)
                    + ", au plus " + Limites.LIGNES_PAR_PAGE + " lignes ; le module écrit lui-même leur JSON, "
                    + "{\"lignes\":[...],\"suite\":<la clé de la dernière, ou null>}, que l'hôte refait et compare.");
        }
        wat.ligne("(module");
        CodeurWasm sectionTypes = new CodeurWasm().sansSigne(types.size());
        for (Map.Entry<Signature, Integer> t : types.entrySet()) {
            Signature s = t.getKey();
            sectionTypes.octet(TYPE_FONCTION).sansSigne(s.parametres().size());
            StringBuilder texte = new StringBuilder();
            for (int g : s.parametres()) {
                sectionTypes.octet(g);
                texte.append(" (param ").append(nomDuGenre(g)).append(')');
            }
            sectionTypes.sansSigne(s.resultats().size());
            for (int g : s.resultats()) {
                sectionTypes.octet(g);
                texte.append(" (result ").append(nomDuGenre(g)).append(')');
            }
            wat.ligne("  (type $t" + t.getValue() + " (func" + texte + "))");
        }

        CodeurWasm sectionImports = null;
        if (!imports.isEmpty()) {
            sectionImports = new CodeurWasm().sansSigne(imports.size());
            for (Import i : imports) {
                sectionImports.nom(i.module()).nom(i.nom()).octet(GENRE_FONCTION).sansSigne(types.get(i.signature()));
            }
            for (int k = 0; k < imports.size(); k++) {
                Import i = imports.get(k);
                if (refus && k == REFUSER) {
                    wat.ligne("  ;; fonction 0, importée : l'hôte arrête l'appel en donnant le motif ; si jamais il rend "
                            + "la main, le module s'arrête quand même (unreachable)");
                } else if (k >= nbImports - paginees.size()) {
                    InfoTable t = paginees.get(k - (nbImports - paginees.size()));
                    wat.ligne("  ;; fonction " + k + ", importée : lit une page de la table " + t.nom() + " par "
                            + "l'une des deux requêtes préparées du manifeste, après la clé (haut, bas) si apres vaut 1, sous "
                            + "la règle de la table ; écrit au plus " + Limites.LIGNES_PAR_PAGE + " lignes dans la zone "
                            + "(début, taille) ; rend leur nombre, puis 1 s'il y a une suite");
                } else if (k - (refus ? 1 : 0) >= lues.size()) {
                    InfoRoute r = ecritures.get(k - (refus ? 1 : 0) - lues.size());
                    wat.ligne("  ;; fonction " + k + ", importée : " + (r.ecriture.creation() ? "crée une ligne"
                            : r.ecriture.modification() ? "modifie la ligne dont l'hôte lie la clé" : "supprime la ligne de cette clé") + " de la table " + r.ecriture.table().nom() + " par la "
                            + "requête préparée du manifeste, sous la règle de la table, avec l'utilisateur que l'hôte pose "
                            + "lui-même ; rend la clé de la ligne, ou l'hôte arrête l'appel");
                } else {
                    InfoTable t = lues.get(k - (refus ? 1 : 0));
                    wat.ligne("  ;; fonction " + k + ", importée : lit la table " + t.nom() + " par la requête préparée "
                            + "du manifeste, au plus " + Limites.LIGNES_PAR_LECTURE + " lignes de " + Modele.octetsDUnBloc(t)
                            + " octets plus leurs textes, écrites dans la zone (début, taille) ; rend leur nombre");
                }
                wat.ligne("  (import \"" + texteDuListing(i.module()) + "\" \"" + texteDuListing(i.nom()) + "\" (func $"
                        + i.nom() + " (type $t" + types.get(i.signature()) + ")))");
            }
        }
        CodeurWasm sectionMemoire = null;
        CodeurWasm sectionGlobales = null;
        if (pages > 0) {
            sectionMemoire = new CodeurWasm().sansSigne(1).octet(LIMITES_MIN_ET_MAX).sansSigne(pages).sansSigne(pages);
            String ecrit = textes && lues.isEmpty() ? "les textes reçus" : textes ? "les textes reçus et les lignes lues"
                    : lues.isEmpty() ? "" : "les lignes lues";
            if (!servies.isEmpty() || !paginees.isEmpty()) {
                ecrit = ecrit.isEmpty() ? "la requête HTTP" : ecrit + ", et la requête HTTP";
            }
            for (boolean parChemin : new boolean[] {false, true}) {
                if (ecritures.stream().anyMatch(r -> r.parChemin() == parChemin)) {
                    String quoi = parChemin ? "le segment de chemin d'une suppression" : "le corps JSON d'une écriture";
                    ecrit = ecrit.isEmpty() ? quoi : ecrit + ", et " + quoi;
                }
            }
            wat.ligne("  ;; la mémoire 0 : " + pages + " page(s) de " + Limites.PAGE + " octets, minimum et maximum (elle ne "
                    + "grandit pas) ; l'hôte y écrit " + ecrit + " ; exportée à la fin, après les fonctions");
            wat.ligne("  (memory " + pages + " " + pages + ")");
        }
        if (!globales.isEmpty()) {
            sectionGlobales = new CodeurWasm().sansSigne(globales.size());
            wat.ligne("  ;; libre : le début de la place libre de la mémoire ; elle ne fait qu'avancer");
            for (Globale g : globales) {
                if (g.genre() != I32) {
                    throw new IllegalStateException("globale " + g.nom() + " d'un autre genre que i32");
                }
                sectionGlobales.octet(g.genre()).octet(GLOBALE_MODIFIABLE).octet(Op.I32_CONST.code).signe32(g.depart())
                        .octet(Op.END.code);
                wat.ligne("  (global " + g.nom() + " (mut " + nomDuGenre(g.genre()) + ") (" + Op.I32_CONST.texte + " "
                        + g.depart() + "))");
            }
        }

        CodeurWasm sectionFonctions = new CodeurWasm().sansSigne(fonctions.size());
        CodeurWasm sectionCode = new CodeurWasm().sansSigne(fonctions.size());
        for (int k = 0; k < fonctions.size(); k++) {
            Fonction f = fonctions.get(k);
            Corps corps = f.corps();
            int numero = nbImports + k;
            int type = types.get(corps.signature());
            sectionFonctions.sansSigne(type);

            // Le binaire de la fonction : ses variables locales en plus des paramètres, par groupes de même genre
            // dans l'ordre, puis les instructions, puis `end`.
            List<int[]> groupes = new ArrayList<>();
            for (int v = corps.nbParametres; v < corps.genres.size(); v++) {
                int genre = corps.genres.get(v);
                if (!groupes.isEmpty() && groupes.get(groupes.size() - 1)[1] == genre) {
                    groupes.get(groupes.size() - 1)[0]++;
                } else {
                    groupes.add(new int[] {1, genre});
                }
            }
            CodeurWasm octets = new CodeurWasm().sansSigne(groupes.size());
            for (int[] g : groupes) {
                octets.sansSigne(g[0]).octet(g[1]);
            }
            for (Instruction i : corps.code) {
                coder(octets, i);
            }
            octets.octet(Op.END.code);
            if (octets.taille() > Limites.OCTETS_D_UN_CORPS_WASM) {
                if (portes.containsValue(numero)) {
                    // Atteignable aussi : la porte JSON d'une écriture compare chaque clé octet par octet.
                    throw new Tampon.SortieTropGrosse("La route " + f.export() + " ferait une porte JSON de "
                            + octets.taille() + " octets de code, plus que le plafond de "
                            + (Limites.OCTETS_D_UN_CORPS_WASM / 1024) + " Kio par fonction de l'hôte : elle compare le nom "
                            + "de chaque paramètre octet par octet. Raccourcis les noms de ses paramètres, ou retire-en.");
                }
                if (f.export() != null && f.export().startsWith(PREFIXE_HTTP)) {
                    if (modele.routes.get(f.export().substring(PREFIXE_HTTP.length())).tableLue != null) {
                        // atteignable aussi : l'export d'une page écrit le nom de chaque colonne octet par octet.
                        throw new Tampon.SortieTropGrosse("La route " + f.export().substring(PREFIXE_HTTP.length())
                                + " ferait un export HTTP de " + octets.taille() + " octets de code, plus que le plafond "
                                + "de " + (Limites.OCTETS_D_UN_CORPS_WASM / 1024) + " Kio par fonction de l'hôte : il écrit "
                                + "le nom de chaque colonne octet par octet. Raccourcis les noms des champs de la table, ou "
                                + "retire-en.");
                    }
                    // Atteignable, lui : l'export HTTP compare le nom de chaque paramètre octet par octet.
                    throw new Tampon.SortieTropGrosse("La route " + f.export().substring(PREFIXE_HTTP.length())
                            + " ferait un export HTTP de " + octets.taille() + " octets de code, plus que le plafond de "
                            + (Limites.OCTETS_D_UN_CORPS_WASM / 1024) + " Kio par fonction de l'hôte : il compare le nom "
                            + "de chaque paramètre octet par octet. Raccourcis les noms de ses paramètres, ou retire-en.");
                }
                // Inatteignable sous les bornes du langage (Limites) : un corps aussi gros est un bogue du générateur.
                throw new IllegalStateException("corps de " + octets.taille() + " octets, plus que "
                        + Limites.OCTETS_D_UN_CORPS_WASM);
            }
            sectionCode.sansSigne(octets.taille()).octets(octets.enOctets());

            // Le listing de la même fonction, depuis la même liste.
            wat.ligne("  ;; fonction " + numero + " : " + f.commentaire());
            StringBuilder entete = new StringBuilder("  (func");
            if (f.nom() != null) {
                entete.append(' ').append(f.nom());
            }
            entete.append(" (type $t").append(type).append(')');
            for (int v = 0; v < corps.genres.size(); v++) {
                if (v == corps.nbParametres) {
                    for (int r : corps.resultats) {
                        entete.append(" (result ").append(nomDuGenre(r)).append(')');
                    }
                }
                entete.append(v < corps.nbParametres ? " (param $" : " (local $").append(corps.noms.get(v)).append(' ')
                        .append(nomDuGenre(corps.genres.get(v))).append(')');
            }
            if (corps.nbParametres == corps.genres.size()) {
                for (int r : corps.resultats) {
                    entete.append(" (result ").append(nomDuGenre(r)).append(')');
                }
            }
            wat.ligne(entete.toString());
            ecrire(wat, corps, nomsDesFonctions, nomsDesGlobales);
            wat.ligne("  )");
        }

        // Le plafond de l'hôte sur la section du code : au-delà, le module ne serait pas chargé.
        if (sectionCode.taille() > Limites.OCTETS_DU_CODE_WASM) {
            throw new Tampon.SortieTropGrosse("Ce source ferait un module dont le code passe "
                    + (Limites.OCTETS_DU_CODE_WASM / (1024 * 1024)) + " Mio (" + sectionCode.taille() + " octets), le"
                    + " plafond de l'hôte : ses routes sont trop grosses ou trop nombreuses. Simplifie-les, ou découpe"
                    + " le source.");
        }

        // Les exports, de la même liste et dans le même ordre que la section 7.
        CodeurWasm sectionExports = new CodeurWasm().sansSigne(exports.size());
        wat.ligne("  ;; les exports, dans l'ordre du binaire : " + (reservation ? "les routes" + (ecritures.isEmpty() ? ""
                : " dans l'ordre du source (la porte de celles qui écrivent)") + ", puis `"
                + FONCTION_DE_RESERVATION + "`" + (servies.isEmpty() && paginees.isEmpty() ? "" : ", puis les exports HTTP") + ", puis la mémoire"
                : pages > 0 ? "les routes, puis la mémoire" : "les routes"));
        for (Export e : exports) {
            sectionExports.nom(e.nom()).octet(e.genre()).sansSigne(e.numero());
            wat.ligne("  (export \"" + texteDuListing(e.nom()) + "\" (" + genreDExport(e.genre()) + " " + e.numero() + "))");
        }
        wat.ligne(")");

        CodeurWasm module = new CodeurWasm().octets(marqueurWasm());
        module.section(1, sectionTypes);
        if (sectionImports != null) {
            module.section(2, sectionImports);
        }
        module.section(3, sectionFonctions);
        if (sectionMemoire != null) {
            module.section(5, sectionMemoire);
        }
        if (sectionGlobales != null) {
            module.section(6, sectionGlobales);
        }
        module.section(7, sectionExports);
        module.section(10, sectionCode);
        byte[] octets = module.enOctets();
        budget.prendre(octets.length);
        binaire = octets;
        listing = wat.toString();
        lignesDuManifeste = List.copyOf(manifeste);
    }

    // ------------------------------------------------------------------ une route

    /** Elle ne lit pas les lignes : c'est l'hôte qui les a écrites, et qui les relit et les contrôle. */
    private Corps corpsDeLecture(InfoRoute route) {
        Corps f = new Corps();
        if (route.filtre != null) {
            // une lecture filtrée ne se sert que par son export HTTP, page par page, où l'hôte lie le filtre.
            if (route.filtre.parametre() != null) {
                f.variable(route.filtre.parametre().nom() + ".haut", I64);
                f.variable(route.filtre.parametre().nom() + ".bas", I64);
            }
            f.fermerLesParametres();
            f.resultats.addAll(genresDe(route.resultat));
            f.commentaire("lecture filtrée : servie par son export HTTP seulement ; cet export-ci s'arrête toujours, il ne "
                    + "rend jamais la table entière");
            f.ajouter(Op.I32_CONST, 1);
            piege(f, Controle.filtree());
            f.ajouter(Op.I32_CONST, 0);
            f.ajouter(Op.I32_CONST, 0);
            return f;
        }
        f.fermerLesParametres();
        f.resultats.addAll(genresDe(route.resultat));
        int nombre = f.variable("nombre", I32);
        long zone = Modele.octetsDUneLecture(route.tableLue);
        f.commentaire("lit la table " + route.tableLue.nom() + " : la zone des lignes commence à 0 et fait " + zone
                + " octets (" + Limites.LIGNES_PAR_LECTURE + " lignes au plus, leurs textes au plus long) ; l'hôte y écrit "
                + "les lignes que la règle de lecture laisse voir, et rend leur nombre");
        f.ajouter(Op.I32_CONST, 0);
        f.ajouter(Op.I32_CONST, zone);
        f.ajouter(Op.CALL, numeroDeLImport(modele, route.tableLue, http));
        f.ajouter(Op.LOCAL_SET, nombre);
        f.commentaire("le nombre de lignes rendu doit être d'au plus " + Limites.LIGNES_PAR_LECTURE + " (sans signe), "
                + "sinon arrêt sans motif");
        f.ajouter(Op.LOCAL_GET, nombre);
        f.ajouter(Op.I32_CONST, Limites.LIGNES_PAR_LECTURE);
        f.ajouter(Op.I32_GT_U);
        piege(f, Controle.lignes());
        f.commentaire("le résultat : le début des blocs des lignes, puis leur nombre");
        f.ajouter(Op.I32_CONST, 0);
        f.ajouter(Op.LOCAL_GET, nombre);
        return f;
    }

    /** Le corps d'une route : le sas, le calcul, le contrôle du résultat, puis le résultat sur la pile. */
    private Corps corpsDeRoute(InfoRoute route, int numeroDeTexte) {
        if (route.tableLue != null) {
            return corpsDeLecture(route);
        }
        Corps f = new Corps();
        Map<String, Valeur> valeurs = new HashMap<>();
        for (InfoParametre p : route.parametres.values()) {
            switch (p.type.genre) {
                case INT:
                    valeurs.put(p.nom(), Valeur.entier(f.variable(p.nom(), I64)));
                    break;
                case BOOL:
                    valeurs.put(p.nom(), Valeur.bool(f.variable(p.nom(), I32)));
                    break;
                case TEXT:
                    valeurs.put(p.nom(), Valeur.texte(f.variable(p.nom() + ".debut", I32),
                            f.variable(p.nom() + ".longueur", I32)));
                    break;
                case REF:
                    // une route qui écrit : la clé d'une ligne, ses deux moitiés de 64 bits.
                    valeurs.put(p.nom(), Valeur.cle(f.variable(p.nom() + ".haut", I64), f.variable(p.nom() + ".bas", I64)));
                    break;
                default:
                    throw new IllegalStateException("paramètre de route inattendu : " + p.type.decrire());
            }
        }
        f.fermerLesParametres();
        f.resultats.addAll(genresDe(route.resultat));

        for (InfoParametre p : route.parametres.values()) {
            Valeur v = valeurs.get(p.nom());
            switch (p.type.genre) {
                case INT:
                    if (p.type.borne) {
                        f.commentaire("le sas : " + p.nom() + " doit être entre " + p.type.min + " et " + p.type.max
                                + ", sinon refus " + Motif.ENTIER_HORS_BORNES.code);
                        horsBornes(f, v, p.type.min, p.type.max);
                        refuserSi(f, Motif.ENTIER_HORS_BORNES, Controle.entree(p, Motif.ENTIER_HORS_BORNES));
                    }
                    break;
                case BOOL:
                    f.commentaire("le sas : " + p.nom() + " doit valoir 0 ou 1, sinon refus " + Motif.BOOL_INVALIDE.code);
                    f.ajouter(Op.LOCAL_GET, v.locale());
                    f.ajouter(Op.I32_CONST, 1);
                    f.ajouter(Op.I32_GT_U);
                    refuserSi(f, Motif.BOOL_INVALIDE, Controle.entree(p, Motif.BOOL_INVALIDE));
                    break;
                case REF:
                    // Toute suite de 128 bits est un uuid : rien à contrôler ici. La règle de la table, appliquée par la
                    // base, juge la ligne qu'elle désigne.
                    break;
                default: {
                    Valeur t = v.avecCaracteres(f.variable(p.nom() + ".caracteres", I32));
                    valeurs.put(p.nom(), t);
                    long plafond = plafondDOctets(p.type);
                    f.commentaire("le sas : " + p.nom() + " doit avoir au plus " + plafond + " octets (sinon refus "
                            + Motif.TEXTE_HORS_BORNES.code + ", dans $texte, sans rien lire), être de l'UTF-8 bien formé "
                            + "sans NUL (sinon refus " + Motif.UTF8_INVALIDE.code + " ou " + Motif.NUL.code + ", dans "
                            + "$texte, la première faute lue l'emportant), avoir de " + p.type.min + " à " + p.type.max
                            + " caractères (sinon refus " + Motif.TEXTE_HORS_BORNES.code + ")");
                    f.ajouter(Op.LOCAL_GET, t.locale());
                    f.ajouter(Op.LOCAL_GET, t.longueur());
                    f.ajouter(Op.I32_CONST, plafond);
                    f.ajouter(Op.CALL, numeroDeTexte);
                    f.ajouter(Op.LOCAL_SET, t.caracteres());
                    caracteresHorsBornes(f, t, p.type.min, p.type.max);
                    refuserSi(f, Motif.TEXTE_HORS_BORNES, Controle.entree(p, Motif.TEXTE_HORS_BORNES));
                    break;
                }
            }
        }
        Valeur resultat = calcul(f, valeurs, route.decl.calcul(), new int[2]);
        if (route.resultat.borne) {
            if (resultat.genre() == Type.Genre.TEXT) {
                f.commentaire("le résultat doit avoir de " + route.resultat.min + " à " + route.resultat.max
                        + " caractères, sinon arrêt sans motif");
                caracteresHorsBornes(f, resultat, route.resultat.min, route.resultat.max);
            } else {
                f.commentaire("le résultat doit être entre " + route.resultat.min + " et " + route.resultat.max
                        + ", sinon arrêt sans motif");
                horsBornes(f, resultat, route.resultat.min, route.resultat.max);
            }
            piege(f, Controle.resultat());
        }
        pousser(f, resultat);
        return f;
    }

    /** valeur &lt; min ou valeur &gt; max, sur un `Int` : laisse la condition (un i32) sur la pile. */
    private static void horsBornes(Corps f, Valeur v, long min, long max) {
        pousser(f, v);
        f.ajouter(Op.I64_CONST, min);
        f.ajouter(Op.I64_LT_S);
        pousser(f, v);
        f.ajouter(Op.I64_CONST, max);
        f.ajouter(Op.I64_GT_S);
        f.ajouter(Op.I32_OR);
    }

    /** caractères &lt; min ou caractères &gt; max, sur un texte déjà contrôlé : laisse la condition sur la pile. */
    private static void caracteresHorsBornes(Corps f, Valeur t, long min, long max) {
        // Les bornes d'un texte tiennent dans un i32 : 0 à Limites.TEXTE_MAX caractères (Resolveur).
        f.ajouter(Op.LOCAL_GET, t.caracteres());
        f.ajouter(Op.I32_CONST, min);
        f.ajouter(Op.I32_LT_U);
        f.ajouter(Op.LOCAL_GET, t.caracteres());
        f.ajouter(Op.I32_CONST, max);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.I32_OR);
    }

    /** Produit le code d'un calcul et rend de quoi relire sa valeur. Les opérandes sont calculés avant l'opération. */
    private Valeur calcul(Corps f, Map<String, Valeur> valeurs, Calcul c, int[] compteurs) {
        if (c instanceof Litteral l) {
            return Valeur.constante(l.valeur());
        }
        if (c instanceof Lecture l) {
            return valeurs.get(l.nom());
        }
        if (c instanceof Addition a) {
            Valeur g = calcul(f, valeurs, a.gauche(), compteurs);
            Valeur d = calcul(f, valeurs, a.droite(), compteurs);
            int r = f.variable("r." + ++compteurs[0], I64);
            f.commentaire(texte(a) + " (ligne " + a.pos().ligne() + ") : arrêt sans motif si le signe du résultat "
                    + "diffère de celui des deux opérandes");
            pousser(f, g);
            pousser(f, d);
            f.ajouter(Op.I64_ADD);
            f.ajouter(Op.LOCAL_SET, r);
            pousser(f, g);
            f.ajouter(Op.LOCAL_GET, r);
            f.ajouter(Op.I64_XOR);
            pousser(f, d);
            f.ajouter(Op.LOCAL_GET, r);
            f.ajouter(Op.I64_XOR);
            f.ajouter(Op.I64_AND);
            f.ajouter(Op.I64_CONST, 0);
            f.ajouter(Op.I64_LT_S);
            piege(f, Controle.depassement(a));
            return Valeur.entier(r);
        }
        if (c instanceof Soustraction s) {
            Valeur g = calcul(f, valeurs, s.gauche(), compteurs);
            Valeur d = calcul(f, valeurs, s.droite(), compteurs);
            int r = f.variable("r." + ++compteurs[0], I64);
            f.commentaire(texte(s) + " (ligne " + s.pos().ligne() + ") : arrêt sans motif si les deux opérandes sont "
                    + "de signes contraires et que le résultat n'a pas le signe du premier");
            pousser(f, g);
            pousser(f, d);
            f.ajouter(Op.I64_SUB);
            f.ajouter(Op.LOCAL_SET, r);
            pousser(f, g);
            pousser(f, d);
            f.ajouter(Op.I64_XOR);
            pousser(f, g);
            f.ajouter(Op.LOCAL_GET, r);
            f.ajouter(Op.I64_XOR);
            f.ajouter(Op.I64_AND);
            f.ajouter(Op.I64_CONST, 0);
            f.ajouter(Op.I64_LT_S);
            piege(f, Controle.depassement(s));
            return Valeur.entier(r);
        }
        if (c instanceof ComparaisonDEntiers k) {
            Valeur g = calcul(f, valeurs, k.gauche(), compteurs);
            Valeur d = calcul(f, valeurs, k.droite(), compteurs);
            int r = f.variable("c." + ++compteurs[1], I32);
            f.commentaire(texte(k) + " (ligne " + k.pos().ligne() + ") : 1 si c'est vrai, 0 sinon");
            pousser(f, g);
            pousser(f, d);
            f.ajouter(comparaison(k));
            f.ajouter(Op.LOCAL_SET, r);
            return Valeur.bool(r);
        }
        if (c instanceof Creation || c instanceof Modification || c instanceof Suppression) {
            // le corps entier d'une route qui écrit (le Resolveur l'a résolu dans route.ecriture), après son sas. L'import reçoit
            // les valeurs des colonnes que le module donne, dans l'ordre de la ligne `ecriture` du manifeste (une création), ou la
            // clé (une suppression) ; l'hôte pose lui-même l'utilisateur, la clé créée, et ce que `me` remplit. Il rend la clé de la
            // ligne écrite, ou arrête l'appel.
            InfoRoute route = routeDe(c);
            Modele.Ecriture e = route.ecriture;
            List<String> donnees = new ArrayList<>();
            for (int k = 0; k < e.colonnes().size(); k++) {
                donnees.add(e.colonnes().get(k).nom() + " = " + e.valeurs().get(k).nom());
            }
            f.commentaire((e.creation() ? "crée une ligne de " : e.modification() ? "modifie la ligne, dont l'hôte lie la clé, de "
                    : "supprime la ligne de cette clé de ") + e.table().nom()
                    + " : " + String.join(", ", donnees) + (e.moi().isEmpty() ? "" : " ; " + colonnesDeMoi(e)
                    + " = l'utilisateur, posé par l'hôte") + (e.creation() ? " ; la clé, tirée par l'hôte" : "")
                    + " ; l'import rend la clé de la ligne écrite");
            for (InfoParametre p : e.valeurs()) {
                pousser(f, valeurs.get(p.nom()));
            }
            f.ajouter(Op.CALL, numeroDeLEcriture(modele, route, http));
            int bas = f.variable("cle.bas", I64);
            int haut = f.variable("cle.haut", I64);
            f.ajouter(Op.LOCAL_SET, bas);
            f.ajouter(Op.LOCAL_SET, haut);
            return Valeur.cle(haut, bas);
        }
        throw new IllegalStateException("calcul inconnu : " + c.getClass());
    }

    /** La route dont ce calcul est le corps entier (une écriture). */
    private InfoRoute routeDe(Calcul c) {
        for (InfoRoute r : modele.routes.values()) {
            if (r.decl.calcul() == c && r.ecriture != null) {
                return r;
            }
        }
        throw new IllegalStateException("écriture sans route résolue : " + Afficheur.calcul(c));
    }

    /** L'instruction d'une comparaison d'entiers signés de 64 bits ; elle rend un i32, 0 ou 1. */
    private static Op comparaison(ComparaisonDEntiers k) {
        switch (k.comparateur()) {
            case EGAL:
                return Op.I64_EQ;
            case DIFFERENT:
                return Op.I64_NE;
            case INFERIEUR:
                return Op.I64_LT_S;
            case INFERIEUR_OU_EGAL:
                return Op.I64_LE_S;
            case SUPERIEUR:
                return Op.I64_GT_S;
            default:
                return Op.I64_GE_S;
        }
    }

    private static String texte(Calcul c) {
        String texte = Afficheur.calcul(c);
        return texte.length() > 120 ? texte.substring(0, 120) + "..." : texte;
    }

    private static void pousser(Corps f, Valeur v) {
        if (v.constante()) {
            f.ajouter(Op.I64_CONST, v.nombre());
            return;
        }
        f.ajouter(Op.LOCAL_GET, v.locale());
        if (v.genre() == Type.Genre.TEXT || v.genre() == Type.Genre.REF) {
            f.ajouter(Op.LOCAL_GET, v.longueur());
        }
    }

    /**
     * if ; unreachable ; end : la condition sur la pile est vraie, l'appel s'arrête sans motif (un bogue). Dans une
     * route, `controle` est noté au même moment ; ailleurs, il est null.
     */
    private static void piege(Corps f, Controle controle) {
        if (controle != null) {
            f.controles.add(controle);
        }
        f.ajouter(Op.IF);
        f.ajouter(Op.UNREACHABLE);
        f.ajouter(Op.END);
    }

    /**
     * if ; i32.const motif ; call $refuser ; unreachable ; end : la condition sur la pile est vraie, l'entrée est
     * refusée avec ce motif, et le module s'arrête même si l'hôte rend la main. Dans une route, `controle` est noté au
     * même moment ; ailleurs, il est null.
     */
    private void refuserSi(Corps f, Motif motif, Controle controle) {
        if (controle != null) {
            if (controle.motif() != motif) {
                throw new IllegalStateException("contrôle noté avec le motif " + controle.motif() + ", émis avec " + motif);
            }
            f.controles.add(controle);
        }
        motifs.add(motif);
        f.ajouter(Op.IF);
        f.ajouter(Op.I32_CONST, motif.code);
        f.ajouter(Op.CALL, REFUSER);
        f.ajouter(Op.UNREACHABLE);
        f.ajouter(Op.END);
    }

    // ------------------------------------------------------------------ la réservation, et le contrôle des textes

    /** reserver(taille) : rend le début d'une place de `taille` octets, jamais libérée ; refus 6 sinon. */
    private Corps corpsDeReserver(int pages) {
        Corps f = new Corps();
        int taille = f.variable("taille", I32);
        f.fermerLesParametres();
        f.resultats.add(I32);
        int octets = octetsDeLaMemoire(pages);
        f.commentaire("la place doit tenir dans ce qui reste : taille > " + octets + " - libre (sans signe), refus "
                + Motif.PLACE_REFUSEE.code);
        f.ajouter(Op.LOCAL_GET, taille);
        f.ajouter(Op.I32_CONST, octets);
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_GT_U);
        refuserSi(f, Motif.PLACE_REFUSEE, null);
        f.commentaire("rend libre, le début de la place ; puis libre avance de taille, et ne recule jamais");
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.LOCAL_GET, taille);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.GLOBAL_SET, LIBRE);
        return f;
    }

    /** Rend le nombre de caractères. */
    private Corps corpsDeTexte() {
        Corps f = new Corps();
        int debut = f.variable("debut", I32);
        int longueur = f.variable("longueur", I32);
        int plafond = f.variable("plafond", I32);
        f.fermerLesParametres();
        f.resultats.add(I32);
        int p = f.variable("p", I32);
        int fin = f.variable("fin", I32);
        int n = f.variable("n", I32);
        int b = f.variable("b", I32);
        int k = f.variable("k", I32);
        int bas = f.variable("bas", I32);
        int haut = f.variable("haut", I32);

        f.commentaire("la zone doit tenir dans la place réservée : longueur > libre, ou debut > libre - longueur (sans "
                + "signe), arrêt sans motif");
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.I32_OR);
        piege(f, null);
        f.commentaire("avant de rien lire : plus de plafond octets (4 par caractère permis au paramètre), refus "
                + Motif.TEXTE_HORS_BORNES.code);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.LOCAL_GET, plafond);
        f.ajouter(Op.I32_GT_U);
        refuserSi(f, Motif.TEXTE_HORS_BORNES, null);
        f.commentaire("p parcourt la zone jusqu'à fin, n compte les caractères");
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_SET, p);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, fin);
        f.ajouter(Op.I32_CONST, 0);
        f.ajouter(Op.LOCAL_SET, n);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.commentaire("au bout de la zone : sortie (br_if 1 sort du block, br 0 reprend la loop)");
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_GE_U);
        f.ajouter(Op.BR_IF, 1);
        f.commentaire("b : l'octet de tête d'un caractère");
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.I32_LOAD8_U);
        f.ajouter(Op.LOCAL_SET, b);
        f.commentaire("le caractère NUL : refus " + Motif.NUL.code);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_EQZ);
        refuserSi(f, Motif.NUL, null);
        f.commentaire("k : les octets de suite attendus ; le premier entre bas et haut, les autres entre 128 et 191 "
                + "(0x80 et 0xBF)");
        f.ajouter(Op.I32_CONST, 0);
        f.ajouter(Op.LOCAL_SET, k);
        f.ajouter(Op.I32_CONST, 0x80);
        f.ajouter(Op.LOCAL_SET, bas);
        f.ajouter(Op.I32_CONST, 0xBF);
        f.ajouter(Op.LOCAL_SET, haut);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, 0x80);
        f.ajouter(Op.I32_GE_U);
        f.ajouter(Op.IF);
        f.commentaire("128 à 193 (0x80 à 0xC1 : octet de suite, forme trop longue) et 245 à 255 (0xF5 à 0xFF : au-delà "
                + "de U+10FFFF) ne commencent aucun caractère : refus " + Motif.UTF8_INVALIDE.code);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, 0xC2);
        f.ajouter(Op.I32_LT_U);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, 0xF4);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.I32_OR);
        refuserSi(f, Motif.UTF8_INVALIDE, null);
        f.commentaire("k = 1, plus 1 dès 224 (0xE0), plus 1 dès 240 (0xF0)");
        f.ajouter(Op.I32_CONST, 1);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, 0xE0);
        f.ajouter(Op.I32_GE_U);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, 0xF0);
        f.ajouter(Op.I32_GE_U);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, k);
        limite(f, b, 0xE0, bas, 0xA0, "224 (0xE0) : suite dès 160 (0xA0), sinon forme trop longue");
        limite(f, b, 0xED, haut, 0x9F, "237 (0xED) : suite jusqu'à 159 (0x9F), sinon U+D800 à U+DFFF");
        limite(f, b, 0xF0, bas, 0x90, "240 (0xF0) : suite dès 144 (0x90), sinon forme trop longue");
        limite(f, b, 0xF4, haut, 0x8F, "244 (0xF4) : suite jusqu'à 143 (0x8F), sinon au-delà de U+10FFFF");
        f.ajouter(Op.END);
        f.commentaire("un caractère coupé par la fin de la zone (k >= fin - p) : refus " + Motif.UTF8_INVALIDE.code);
        f.ajouter(Op.LOCAL_GET, k);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_GE_U);
        refuserSi(f, Motif.UTF8_INVALIDE, null);
        f.commentaire("les k octets de suite, chacun entre bas et haut, sinon refus " + Motif.UTF8_INVALIDE.code);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, k);
        f.ajouter(Op.I32_EQZ);
        f.ajouter(Op.BR_IF, 1);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.I32_CONST, 1);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, p);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.I32_LOAD8_U);
        f.ajouter(Op.LOCAL_SET, b);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.LOCAL_GET, bas);
        f.ajouter(Op.I32_LT_U);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.LOCAL_GET, haut);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.I32_OR);
        refuserSi(f, Motif.UTF8_INVALIDE, null);
        f.ajouter(Op.I32_CONST, 0x80);
        f.ajouter(Op.LOCAL_SET, bas);
        f.ajouter(Op.I32_CONST, 0xBF);
        f.ajouter(Op.LOCAL_SET, haut);
        f.ajouter(Op.LOCAL_GET, k);
        f.ajouter(Op.I32_CONST, 1);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.LOCAL_SET, k);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        f.commentaire("un caractère de plus, puis l'octet suivant");
        f.ajouter(Op.LOCAL_GET, n);
        f.ajouter(Op.I32_CONST, 1);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, n);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.I32_CONST, 1);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, p);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, n);
        return f;
    }

    /** Si l'octet de tête b vaut `tete`, la borne (bas ou haut) du premier octet de suite devient `valeur`. */
    private static void limite(Corps f, int b, int tete, int borne, int valeur, String pourquoi) {
        f.commentaire(pourquoi);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, tete);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.IF);
        f.ajouter(Op.I32_CONST, valeur);
        f.ajouter(Op.LOCAL_SET, borne);
        f.ajouter(Op.END);
    }

    // ------------------------------------------------------------------ les deux écritures de la même liste

    /** Le type d'un bloc : seul le type vide (BLOC_VIDE, aucun résultat) est employé ; un autre est un bogue. */
    private static int typeDeBloc(long type) {
        if (type != BLOC_VIDE) {
            throw new IllegalStateException("type de bloc inattendu : " + type);
        }
        return BLOC_VIDE;
    }

    /** « func » ou « memory » : le genre d'un export, dans le listing ; un autre genre est un bogue. */
    private static String genreDExport(int genre) {
        if (genre == GENRE_FONCTION) {
            return "func";
        }
        if (genre == GENRE_MEMOIRE) {
            return "memory";
        }
        throw new IllegalStateException("genre d'export inconnu : " + genre);
    }

    /**
     * Un nom d'export entre guillemets dans le listing : de l'ASCII imprimable sans `"` ni `\` (les routes sont ainsi
     * faites, l'analyseur le garantit). Un autre texte est un bogue : le listing s'arrête au lieu d'écrire une chaîne
     * qu'un outil lirait autrement que le binaire.
     */
    private static String texteDuListing(String nom) {
        for (int k = 0; k < nom.length(); k++) {
            char c = nom.charAt(k);
            if (c < 0x20 || c > 0x7E || c == '"' || c == '\\') {
                throw new IllegalStateException("nom d'export à échapper dans le listing : " + nom);
            }
        }
        return nom;
    }


    /** Les octets ASCII dont le module se sert pour lire la requête et écrire la réponse. */
    private static final int ET = '&';
    private static final int EGAL = '=';
    private static final int POURCENT = '%';
    private static final int MOINS = '-';
    private static final int ZERO = '0';
    private static final int GUILLEMET = '"';
    private static final int BARRE = '\\';

    /**
     * Sans route qui écrit, rien ne change. Les numéros sont fixés avant les corps : une fonction en appelle une autre
     * par son numéro.
     */
    private void ajouterLeServiceHttp(List<Fonction> fonctions, List<InfoRoute> servies, List<InfoRoute> ecritures,
            int nbImports, int reserver) {
        boolean entiers = false;
        boolean booleens = false;
        boolean textes = false;
        Set<Type.Genre> rendus = EnumSet.noneOf(Type.Genre.class);
        for (InfoRoute r : servies) {
            for (InfoParametre p : r.parametres.values()) {
                entiers |= p.type.genre == Type.Genre.INT;
                booleens |= p.type.genre == Type.Genre.BOOL;
                textes |= p.type.genre == Type.Genre.TEXT;
            }
            rendus.add(r.resultat.genre);
        }
        // ce que les portes JSON des routes qui écrivent emploient en plus. Sans route qui écrit, rien ne change : les mêmes
        // fonctions, aux mêmes numéros.
        boolean chaines = false;
        boolean cles = false;
        boolean jetons = false;
        boolean corpsJson = false;
        for (InfoRoute r : ecritures) {
            corpsJson |= !r.parChemin();
            for (InfoParametre p : r.parametres.values()) {
                entiers |= p.type.genre == Type.Genre.INT;
                booleens |= p.type.genre == Type.Genre.BOOL;
                jetons |= p.type.genre == Type.Genre.INT || p.type.genre == Type.Genre.BOOL;
                chaines |= p.type.genre == Type.Genre.TEXT;
                cles |= p.type.genre == Type.Genre.REF;
            }
        }
        // l'export d'une page lit un uuid (le curseur) et écrit les valeurs des lignes.
        List<InfoTable> paginees = tablesPaginees(modele, http);
        cles |= !paginees.isEmpty();
        Set<Type.Genre> ecrits = EnumSet.noneOf(Type.Genre.class);
        for (InfoTable t : paginees) {
            for (InfoChamp c : Modele.colonnesLues(t)) {
                ecrits.add(c.type.genre == Type.Genre.EMAIL ? Type.Genre.TEXT : c.type.genre);
            }
        }
        int n = nbImports + fonctions.size();
        int hexa = textes || chaines || cles ? n++ : -1;
        int decoder = textes ? n++ : -1;
        int entier = entiers ? n++ : -1;
        int booleen = booleens ? n++ : -1;
        int jsonEntier = rendus.contains(Type.Genre.INT) ? n++ : -1;
        int jsonBooleen = rendus.contains(Type.Genre.BOOL) ? n++ : -1;
        int jsonTexte = rendus.contains(Type.Genre.TEXT) ? n++ : -1;
        int blancs = corpsJson ? n++ : -1;
        int jeton = jetons ? n++ : -1;
        int chaine = chaines ? n++ : -1;
        int uuid = cles ? n++ : -1;
        int pageCle = !paginees.isEmpty() ? n++ : -1;
        int pageEntier = ecrits.contains(Type.Genre.INT) ? n++ : -1;
        int pageBooleen = ecrits.contains(Type.Genre.BOOL) ? n++ : -1;
        int lire32 = ecrits.contains(Type.Genre.TEXT) ? n++ : -1;
        int pageTexte = ecrits.contains(Type.Genre.TEXT) ? n++ : -1;
        if (hexa >= 0) {
            fonctions.add(new Fonction("la valeur d'un chiffre hexadécimal (0-9, A-F, a-f) d'un `%XX`" + (chaines || cles
                    ? ", d'un `\\uXXXX` ou d'un uuid" : "") + " ; refus " + Motif.VALEUR_MAL_ECRITE.code + " sinon",
                    "$hexa", null, corpsDeHexa()));
        }
        if (textes) {
            fonctions.add(new Fonction("décode un texte de la requête dans une place réservée : un octet de `A-Z a-z 0-9 "
                    + "- . _ ~` tel quel, `%XX` en l'octet XX, refus " + Motif.VALEUR_MAL_ECRITE.code + " pour tout le "
                    + "reste (un `+` brut compris) ; rend la zone décodée, que la route contrôle ensuite",
                    "$decoder", null, corpsDeDecoder(reserver, hexa)));
        }
        String ou = ecritures.isEmpty() ? "" : " ou du corps JSON";
        if (entiers) {
            fonctions.add(new Fonction("lit un `Int` de la requête" + ou + " : `-?(0|[1-9][0-9]*)`, sans `-0`, sinon refus "
                    + Motif.VALEUR_MAL_ECRITE.code + " ; au-delà des 64 bits, refus " + Motif.ENTIER_HORS_BORNES.code
                    + " (les bornes de la route viennent ensuite)", "$entier", null, corpsDEntier()));
        }
        if (booleens) {
            fonctions.add(new Fonction("lit un `Bool` de la requête" + ou + " : `true` (1) ou `false` (0), sinon refus "
                    + Motif.VALEUR_MAL_ECRITE.code, "$booleen", null, corpsDeBooleen()));
        }
        if (jsonEntier >= 0) {
            fonctions.add(new Fonction("écrit un `Int` en JSON, en décimal, dans une place réservée (20 octets) ; rend "
                    + "sa zone", "$json_entier", null, corpsDuJsonEntier(reserver)));
        }
        if (jsonBooleen >= 0) {
            fonctions.add(new Fonction("écrit un `Bool` en JSON, `true` ou `false`, dans une place réservée ; rend sa "
                    + "zone", "$json_booleen", null, corpsDuJsonBooleen(reserver)));
        }
        if (jsonTexte >= 0) {
            fonctions.add(new Fonction("écrit un texte en chaîne JSON dans une place réservée (6 octets par octet, plus "
                    + "deux) : `\\\"` et `\\\\` pour le guillemet et la barre, `\\u00XX` pour un octet de 0x00 à 0x1F, tout "
                    + "autre octet tel quel (le texte est de l'UTF-8 déjà contrôlé) ; rend sa zone", "$json_texte", null,
                    corpsDuJsonTexte(reserver)));
        }
        if (blancs >= 0) {
            fonctions.add(new Fonction("étape 6 : passe les espaces JSON (espace, tabulation, fins de ligne) à partir de p, "
                    + "sans dépasser fin ; rend la position du premier octet qui n'en est pas une", "$blancs", null,
                    corpsDeBlancs()));
        }
        if (jeton >= 0) {
            fonctions.add(new Fonction("étape 6 : la fin de la valeur nue (un `Int` ou un `Bool`) qui commence à p : le "
                    + "premier `,`, `}` ou espace, ou fin", "$jeton", null, corpsDeJeton()));
        }
        if (chaine >= 0) {
            fonctions.add(new Fonction("étape 6 : décode en place une chaîne JSON qui commence à debut (après son "
                    + "guillemet) : un octet de contrôle brut, refus " + Motif.VALEUR_MAL_ECRITE.code + " ; `\\\"` `\\\\` "
                    + "`\\/` `\\b` `\\f` `\\n` `\\r` `\\t` en leur octet ; `\\u0000` à `\\uFFFF` en UTF-8, une paire "
                    + "`\\uD800`-`\\uDBFF` `\\uDC00`-`\\uDFFF` en quatre octets ; une moitié de paire seule, tout "
                    + "autre échappement, refus " + Motif.VALEUR_MAL_ECRITE.code + " ; la fin du corps avant le guillemet "
                    + "fermant, refus " + Motif.REQUETE_MAL_FORMEE.code + " ; rend la longueur décodée et la position "
                    + "après le guillemet fermant (la route contrôle ensuite le texte)", "$chaine", null,
                    corpsDeChaine(hexa)));
        }
        if (uuid >= 0) {
            fonctions.add(new Fonction("étape 6 : les 36 octets d'un uuid à debut, `xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx`"
                    + " en chiffres hexadécimaux, sinon refus " + Motif.VALEUR_MAL_ECRITE.code + " ; rend ses 64 premiers "
                    + "bits, puis les 64 derniers", "$uuid", null, corpsDUuid(hexa)));
        }
        if (pageCle >= 0) {
            fonctions.add(new Fonction("écrit à w la clé dont les 16 octets sont à a, un uuid en minuscules entre "
                    + "guillemets ; rend la position après elle", "$page_cle", null, corpsDUneCleDePage()));
        }
        if (pageEntier >= 0) {
            fonctions.add(new Fonction("écrit à w, en décimal, l'`Int` dont les 8 octets (petit-boutistes) sont à a "
                    + "; rend la position après lui", "$page_entier", null, corpsDUnEntierDePage()));
        }
        if (pageBooleen >= 0) {
            fonctions.add(new Fonction("écrit à w `true` ou `false`, le `Bool` de l'octet à a ; rend la position "
                    + "après lui", "$page_booleen", null, corpsDUnBooleenDePage()));
        }
        if (lire32 >= 0) {
            fonctions.add(new Fonction("l'i32 petit-boutiste des 4 octets à a", "$lire32", null,
                    corpsDeLire32()));
        }
        if (pageTexte >= 0) {
            fonctions.add(new Fonction("écrit à w, en chaîne JSON, le texte dont l'adresse puis la longueur (deux "
                    + "i32) sont à a ; plus de `plafond` octets, arrêt sans motif ; les échappements de $json_texte ; rend la "
                    + "position après elle", "$page_texte", null, corpsDUnTexteDePage(lire32)));
        }
        if (n != nbImports + fonctions.size()) {
            throw new IllegalStateException("numéros des fonctions HTTP faux : " + n + " pour "
                    + (nbImports + fonctions.size()));
        }
        int rang = 0;
        for (InfoRoute r : modele.routes.values()) {
            int numero = numeroDeLaRoute(modele, rang++, http);
            if (!serviceHttp(r, http)) {
                continue;
            }
            int ecrire = r.resultat.genre == Type.Genre.INT ? jsonEntier : r.resultat.genre == Type.Genre.BOOL
                    ? jsonBooleen : jsonTexte;
            fonctions.add(new Fonction("l'export HTTP de " + r.nom() + " : lit les paires `nom=valeur` "
                    + "de la requête, appelle la route (fonction " + numero + ") avec leurs valeurs, rend la zone du JSON de "
                    + "son résultat", null, PREFIXE_HTTP + r.nom(),
                    corpsHttp(r, numero, entier, booleen, decoder, ecrire)));
        }
        for (InfoRoute r : modele.routes.values()) {
            if (servieParPages(modele, r, http)) {
                fonctions.add(new Fonction("l'export HTTP de " + r.nom() + " : lit le curseur de la "
                        + "requête, demande une page à l'hôte, écrit son JSON et en rend la zone", null,
                        PREFIXE_HTTP + r.nom(), corpsDUnePage(r.tableLue, reserver, uuid, pageCle, pageEntier, pageBooleen,
                        pageTexte)));
            }
        }
        rang = 0;
        for (InfoRoute r : modele.routes.values()) {
            int numero = numeroDeLaRoute(modele, rang++, http);
            if (r.ecriture == null) {
                continue;
            }
            portes.put(r, nbImports + fonctions.size());
            if (r.parChemin()) {
                fonctions.add(new Fonction("la porte de chemin de " + r.nom() + " : lit le segment "
                        + "brut de l'adresse, un uuid de " + Limites.OCTETS_D_UN_UUID + " octets en minuscules, appelle la "
                        + "route (fonction " + numero + ") avec cette clé, rend la clé de la ligne supprimée", null, r.nom(),
                        corpsDUnSegment(numero, uuid)));
                continue;
            }
            fonctions.add(new Fonction("la porte JSON de " + r.nom() + " : lit le corps JSON, un objet "
                    + "`{\"nom\": valeur, ...}`, appelle la route (fonction " + numero + ") avec ses valeurs, rend la clé de "
                    + "la ligne écrite", null, r.nom(), corpsDEcriture(r, numero, entier, booleen, blancs, jeton, chaine,
                    uuid)));
        }
    }

    /** i32.const motif ; call $refuser ; unreachable : un refus sans condition. */
    private void refuser(Corps f, Motif motif) {
        motifs.add(motif);
        f.ajouter(Op.I32_CONST, motif.code);
        f.ajouter(Op.CALL, REFUSER);
        f.ajouter(Op.UNREACHABLE);
    }

    /** Pousse l'octet à l'adresse de la locale, plus le décalage (un i32 de 0 à 255). */
    private static void lireOctet(Corps f, int adresse, int decalage) {
        f.ajouter(Op.LOCAL_GET, adresse);
        if (decalage != 0) {
            f.ajouter(Op.I32_CONST, decalage);
            f.ajouter(Op.I32_ADD);
        }
        f.ajouter(Op.I32_LOAD8_U);
    }

    /** Pousse l'adresse de la locale, plus le décalage : la première moitié d'un `i32.store8`. */
    private static void adresse(Corps f, int adresse, int decalage) {
        f.ajouter(Op.LOCAL_GET, adresse);
        if (decalage != 0) {
            f.ajouter(Op.I32_CONST, decalage);
            f.ajouter(Op.I32_ADD);
        }
    }

    /** Écrit un octet constant à l'adresse de la locale, plus le décalage. */
    private static void ecrireOctet(Corps f, int adresse, int decalage, int octet) {
        adresse(f, adresse, decalage);
        f.ajouter(Op.I32_CONST, octet);
        f.ajouter(Op.I32_STORE8);
    }

    /** Écrit l'octet de la locale `valeur` à l'adresse de la locale `adresse`, plus le décalage. */
    private static void ecrireLocale(Corps f, int adresse, int decalage, int valeur) {
        adresse(f, adresse, decalage);
        f.ajouter(Op.LOCAL_GET, valeur);
        f.ajouter(Op.I32_STORE8);
    }

    /** locale = locale + n, en i32. */
    private static void avancer(Corps f, int locale, int n) {
        f.ajouter(Op.LOCAL_GET, locale);
        f.ajouter(Op.I32_CONST, n);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, locale);
    }

    /** locale = locale + locale, en i32 (le double, sans multiplication : le module n'en a pas). */
    private static void doubler(Corps f, int locale) {
        f.ajouter(Op.LOCAL_GET, locale);
        f.ajouter(Op.LOCAL_GET, locale);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, locale);
    }

    /** Pousse 1 si l'octet de la locale est de a à a + n (sans signe), 0 sinon. */
    private static void entre(Corps f, int octet, int a, int n) {
        f.ajouter(Op.LOCAL_GET, octet);
        f.ajouter(Op.I32_CONST, a);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_CONST, n);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.I32_EQZ);
    }

    /** $hexa(c) : la valeur du chiffre hexadécimal c, de 0 à 15 ; refus 11 si c n'en est pas un. */
    private Corps corpsDeHexa() {
        Corps f = new Corps();
        int c = f.variable("c", I32);
        f.fermerLesParametres();
        f.resultats.add(I32);
        int h = f.variable("h", I32);
        f.ajouter(Op.BLOCK);
        f.commentaire("0 à 9");
        f.ajouter(Op.LOCAL_GET, c);
        f.ajouter(Op.I32_CONST, '0');
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.LOCAL_SET, h);
        entre(f, h, 0, 9);
        f.ajouter(Op.BR_IF, 0);
        f.commentaire("A à F : 10 à 15");
        f.ajouter(Op.LOCAL_GET, c);
        f.ajouter(Op.I32_CONST, 'A' - 10);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.LOCAL_SET, h);
        entre(f, h, 10, 5);
        f.ajouter(Op.BR_IF, 0);
        f.commentaire("a à f : 10 à 15");
        f.ajouter(Op.LOCAL_GET, c);
        f.ajouter(Op.I32_CONST, 'a' - 10);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.LOCAL_SET, h);
        entre(f, h, 10, 5);
        f.ajouter(Op.BR_IF, 0);
        f.commentaire("ni l'un ni l'autre : refus " + Motif.VALEUR_MAL_ECRITE.code);
        refuser(f, Motif.VALEUR_MAL_ECRITE);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, h);
        return f;
    }

    /**
     * $decoder(debut, longueur) : décode la valeur de la requête dans une place réservée de `longueur` octets (un
     * texte décodé n'est jamais plus long) ; rend (début, longueur) de la zone décodée. RFC 3986, 2.3 : les octets non
     * réservés passent tels quels ; tout autre octet doit être écrit `%XX`.
     */
    private Corps corpsDeDecoder(int reserver, int hexa) {
        Corps f = new Corps();
        int debut = f.variable("debut", I32);
        int longueur = f.variable("longueur", I32);
        f.fermerLesParametres();
        f.resultats.addAll(List.of(I32, I32));
        int p = f.variable("p", I32);
        int fin = f.variable("fin", I32);
        int q = f.variable("q", I32);
        int d = f.variable("d", I32);
        int b = f.variable("b", I32);
        int h = f.variable("h", I32);
        f.commentaire("la place du texte décodé : réservée, `longueur` octets");
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.CALL, reserver);
        f.ajouter(Op.LOCAL_SET, d);
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.LOCAL_SET, q);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_SET, p);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, fin);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        lireOctet(f, p, 0);
        f.ajouter(Op.LOCAL_SET, b);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.BLOCK);
        f.commentaire("`%XX` : deux chiffres hexadécimaux doivent suivre, sinon refus " + Motif.VALEUR_MAL_ECRITE.code);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, POURCENT);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.BR_IF, 0);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_CONST, 3);
        f.ajouter(Op.I32_LT_U);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        lireOctet(f, p, 1);
        f.ajouter(Op.CALL, hexa);
        f.ajouter(Op.LOCAL_SET, h);
        f.commentaire("h × 16, par quatre doublements");
        for (int k = 0; k < 4; k++) {
            doubler(f, h);
        }
        lireOctet(f, p, 2);
        f.ajouter(Op.CALL, hexa);
        f.ajouter(Op.LOCAL_GET, h);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, h);
        ecrireLocale(f, q, 0, h);
        avancer(f, q, 1);
        avancer(f, p, 3);
        f.ajouter(Op.BR, 1);
        f.ajouter(Op.END);
        f.commentaire("un octet non réservé (A-Z a-z 0-9 - . _ ~) passe tel quel, sinon refus "
                + Motif.VALEUR_MAL_ECRITE.code);
        entre(f, b, '0', 9);
        entre(f, b, 'A', 25);
        f.ajouter(Op.I32_OR);
        entre(f, b, 'a', 25);
        f.ajouter(Op.I32_OR);
        for (int c : new int[] {'-', '.', '_', '~'}) {
            f.ajouter(Op.LOCAL_GET, b);
            f.ajouter(Op.I32_CONST, c);
            f.ajouter(Op.I32_EQ);
            f.ajouter(Op.I32_OR);
        }
        f.ajouter(Op.I32_EQZ);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        ecrireLocale(f, q, 0, b);
        avancer(f, q, 1);
        avancer(f, p, 1);
        f.ajouter(Op.END);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        f.commentaire("la zone décodée");
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.LOCAL_GET, q);
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.I32_SUB);
        return f;
    }

    /**
     * $entier(debut, longueur) : un `Int` écrit en décimal, sous sa seule forme canonique `-?(0|[1-9][0-9]*)` (ni `+`,
     * ni zéro en tête, ni `-0`, ni `%XX`), sinon refus 11.
     */
    private Corps corpsDEntier() {
        Corps f = new Corps();
        int debut = f.variable("debut", I32);
        int longueur = f.variable("longueur", I32);
        f.fermerLesParametres();
        f.resultats.add(I64);
        int p = f.variable("p", I32);
        int fin = f.variable("fin", I32);
        int negatif = f.variable("negatif", I32);
        int b = f.variable("b", I32);
        int v = f.variable("v", I64);
        int t = f.variable("t", I64);
        int d = f.variable("d", I64);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_SET, p);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, fin);
        f.commentaire("une valeur vide : refus " + Motif.VALEUR_MAL_ECRITE.code);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_EQZ);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        f.commentaire("le signe `-`, puis au moins un chiffre");
        lireOctet(f, p, 0);
        f.ajouter(Op.I32_CONST, MOINS);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.IF);
        f.ajouter(Op.I32_CONST, 1);
        f.ajouter(Op.LOCAL_SET, negatif);
        avancer(f, p, 1);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        f.commentaire("un zéro en tête : seul, et sans signe (ni `01`, ni `-0`)");
        lireOctet(f, p, 0);
        f.ajouter(Op.I32_CONST, ZERO);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.IF);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.I32_CONST, 1);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.I32_EQZ);
        f.ajouter(Op.LOCAL_GET, negatif);
        f.ajouter(Op.I32_OR);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        f.ajouter(Op.END);
        f.commentaire("les chiffres : v = 10 v - chiffre, v restant négatif ou nul");
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        lireOctet(f, p, 0);
        f.ajouter(Op.I32_CONST, ZERO);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.LOCAL_SET, b);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, 9);
        f.ajouter(Op.I32_GT_U);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I64_EXTEND_I32_U);
        f.ajouter(Op.LOCAL_SET, d);
        f.commentaire("10 v doit tenir dans les 64 bits : v >= " + (Long.MIN_VALUE / 10) + ", sinon refus "
                + Motif.ENTIER_HORS_BORNES.code);
        f.ajouter(Op.LOCAL_GET, v);
        f.ajouter(Op.I64_CONST, Long.MIN_VALUE / 10);
        f.ajouter(Op.I64_LT_S);
        refuserSi(f, Motif.ENTIER_HORS_BORNES, null);
        f.commentaire("t = 10 v : 2 v, puis 5 v, puis 10 v");
        f.ajouter(Op.LOCAL_GET, v);
        f.ajouter(Op.LOCAL_GET, v);
        f.ajouter(Op.I64_ADD);
        f.ajouter(Op.LOCAL_SET, t);
        f.ajouter(Op.LOCAL_GET, t);
        f.ajouter(Op.LOCAL_GET, t);
        f.ajouter(Op.I64_ADD);
        f.ajouter(Op.LOCAL_GET, v);
        f.ajouter(Op.I64_ADD);
        f.ajouter(Op.LOCAL_SET, t);
        f.ajouter(Op.LOCAL_GET, t);
        f.ajouter(Op.LOCAL_GET, t);
        f.ajouter(Op.I64_ADD);
        f.ajouter(Op.LOCAL_SET, t);
        f.commentaire("t - chiffre doit tenir dans les 64 bits : t >= " + Long.MIN_VALUE + " + chiffre, sinon refus "
                + Motif.ENTIER_HORS_BORNES.code);
        f.ajouter(Op.LOCAL_GET, t);
        f.ajouter(Op.I64_CONST, Long.MIN_VALUE);
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.I64_ADD);
        f.ajouter(Op.I64_LT_S);
        refuserSi(f, Motif.ENTIER_HORS_BORNES, null);
        f.ajouter(Op.LOCAL_GET, t);
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.I64_SUB);
        f.ajouter(Op.LOCAL_SET, v);
        avancer(f, p, 1);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        f.commentaire("sans signe : l'opposé, qui n'existe pas pour " + Long.MIN_VALUE + " (refus "
                + Motif.ENTIER_HORS_BORNES.code + ")");
        f.ajouter(Op.LOCAL_GET, negatif);
        f.ajouter(Op.I32_EQZ);
        f.ajouter(Op.IF);
        f.ajouter(Op.LOCAL_GET, v);
        f.ajouter(Op.I64_CONST, Long.MIN_VALUE);
        f.ajouter(Op.I64_EQ);
        refuserSi(f, Motif.ENTIER_HORS_BORNES, null);
        f.ajouter(Op.I64_CONST, 0);
        f.ajouter(Op.LOCAL_GET, v);
        f.ajouter(Op.I64_SUB);
        f.ajouter(Op.LOCAL_SET, v);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, v);
        return f;
    }

    /** Compare les octets de [début, début + longueur) à ceux du mot : br_if 0 (le bloc ouvert) s'ils diffèrent. */
    private static void sinonSortir(Corps f, int debut, int longueur, byte[] mot) {
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_CONST, mot.length);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.BR_IF, 0);
        for (int j = 0; j < mot.length; j++) {
            lireOctet(f, debut, j);
            f.ajouter(Op.I32_CONST, mot[j] & 0xFF);
            f.ajouter(Op.I32_SUB);
            f.ajouter(Op.BR_IF, 0);
        }
    }

    /** $booleen(debut, longueur) : `true` rend 1, `false` 0 ; tout le reste, refus 11. */
    private Corps corpsDeBooleen() {
        Corps f = new Corps();
        int debut = f.variable("debut", I32);
        int longueur = f.variable("longueur", I32);
        f.fermerLesParametres();
        f.resultats.add(I32);
        int r = f.variable("r", I32);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.BLOCK);
        f.commentaire("`true`");
        sinonSortir(f, debut, longueur, "true".getBytes(StandardCharsets.US_ASCII));
        f.ajouter(Op.I32_CONST, 1);
        f.ajouter(Op.LOCAL_SET, r);
        f.ajouter(Op.BR, 1);
        f.ajouter(Op.END);
        f.ajouter(Op.BLOCK);
        f.commentaire("`false`");
        sinonSortir(f, debut, longueur, "false".getBytes(StandardCharsets.US_ASCII));
        f.ajouter(Op.I32_CONST, 0);
        f.ajouter(Op.LOCAL_SET, r);
        f.ajouter(Op.BR, 1);
        f.ajouter(Op.END);
        f.commentaire("ni l'un ni l'autre : refus " + Motif.VALEUR_MAL_ECRITE.code);
        refuser(f, Motif.VALEUR_MAL_ECRITE);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, r);
        return f;
    }

    /**
     * $json_entier(v) : v en décimal, avec `-` s'il est négatif, sans zéro en tête. Sans division (le module n'en a
     * pas) : v est rendu négatif ou nul, puis chaque puissance de dix, de 10^18 à 1, est ajoutée tant qu'elle tient ;
     * le nombre de fois est le chiffre.
     */
    private Corps corpsDuJsonEntier(int reserver) {
        Corps f = new Corps();
        int v = f.variable("v", I64);
        f.fermerLesParametres();
        f.resultats.addAll(List.of(I32, I32));
        int d = f.variable("d", I32);
        int q = f.variable("q", I32);
        int c = f.variable("c", I32);
        int ecrit = f.variable("ecrit", I32);
        f.ajouter(Op.I32_CONST, 20);
        f.ajouter(Op.CALL, reserver);
        f.ajouter(Op.LOCAL_SET, d);
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.LOCAL_SET, q);
        decimal(f, v, q, c, ecrit);
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.LOCAL_GET, q);
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.I32_SUB);
        return f;
    }

    /** Écrit v (écrasé) en décimal à partir de q, qui avance ; c et écrit : deux locales i32, écrit à 0. */
    private static void decimal(Corps f, int v, int q, int c, int ecrit) {
        f.commentaire("négatif : `-` ; positif ou nul : v devient -v, qui ne dépasse pas");
        f.ajouter(Op.LOCAL_GET, v);
        f.ajouter(Op.I64_CONST, 0);
        f.ajouter(Op.I64_LT_S);
        f.ajouter(Op.IF);
        ecrireOctet(f, q, 0, MOINS);
        avancer(f, q, 1);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, v);
        f.ajouter(Op.I64_CONST, 0);
        f.ajouter(Op.I64_GE_S);
        f.ajouter(Op.IF);
        f.ajouter(Op.I64_CONST, 0);
        f.ajouter(Op.LOCAL_GET, v);
        f.ajouter(Op.I64_SUB);
        f.ajouter(Op.LOCAL_SET, v);
        f.ajouter(Op.END);
        long puissance = 1_000_000_000_000_000_000L;
        while (puissance >= 1) {
            f.commentaire("le chiffre des " + puissance);
            f.ajouter(Op.I32_CONST, 0);
            f.ajouter(Op.LOCAL_SET, c);
            f.ajouter(Op.BLOCK);
            f.ajouter(Op.LOOP);
            f.ajouter(Op.LOCAL_GET, v);
            f.ajouter(Op.I64_CONST, -puissance);
            f.ajouter(Op.I64_GT_S);
            f.ajouter(Op.BR_IF, 1);
            f.ajouter(Op.LOCAL_GET, v);
            f.ajouter(Op.I64_CONST, puissance);
            f.ajouter(Op.I64_ADD);
            f.ajouter(Op.LOCAL_SET, v);
            avancer(f, c, 1);
            f.ajouter(Op.BR, 0);
            f.ajouter(Op.END);
            f.ajouter(Op.END);
            if (puissance > 1) {
                f.ajouter(Op.LOCAL_GET, c);
                f.ajouter(Op.LOCAL_GET, ecrit);
                f.ajouter(Op.I32_OR);
                f.ajouter(Op.IF);
            }
            adresse(f, q, 0);
            f.ajouter(Op.LOCAL_GET, c);
            f.ajouter(Op.I32_CONST, ZERO);
            f.ajouter(Op.I32_ADD);
            f.ajouter(Op.I32_STORE8);
            avancer(f, q, 1);
            if (puissance > 1) {
                f.ajouter(Op.I32_CONST, 1);
                f.ajouter(Op.LOCAL_SET, ecrit);
                f.ajouter(Op.END);
            }
            puissance /= 10;
        }
    }

    /** $json_booleen(b) : `true` si b vaut 1, `false` s'il vaut 0 (la route l'a déjà contrôlé). */
    private Corps corpsDuJsonBooleen(int reserver) {
        Corps f = new Corps();
        int b = f.variable("b", I32);
        f.fermerLesParametres();
        f.resultats.addAll(List.of(I32, I32));
        int d = f.variable("d", I32);
        int n = f.variable("n", I32);
        f.ajouter(Op.I32_CONST, 5);
        f.ajouter(Op.CALL, reserver);
        f.ajouter(Op.LOCAL_SET, d);
        for (boolean vrai : new boolean[] {true, false}) {
            byte[] mot = (vrai ? "true" : "false").getBytes(StandardCharsets.US_ASCII);
            f.ajouter(Op.LOCAL_GET, b);
            if (!vrai) {
                f.ajouter(Op.I32_EQZ);
            }
            f.ajouter(Op.IF);
            for (int j = 0; j < mot.length; j++) {
                ecrireOctet(f, d, j, mot[j]);
            }
            f.ajouter(Op.I32_CONST, mot.length);
            f.ajouter(Op.LOCAL_SET, n);
            f.ajouter(Op.END);
        }
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.LOCAL_GET, n);
        return f;
    }

    /** $json_texte(debut, longueur) : la chaîne JSON du texte (RFC 8259, 7), dans une place de 6 longueur + 2 octets. */
    private Corps corpsDuJsonTexte(int reserver) {
        Corps f = new Corps();
        int debut = f.variable("debut", I32);
        int longueur = f.variable("longueur", I32);
        f.fermerLesParametres();
        f.resultats.addAll(List.of(I32, I32));
        int d = f.variable("d", I32);
        int q = f.variable("q", I32);
        int p = f.variable("p", I32);
        int fin = f.variable("fin", I32);
        int b = f.variable("b", I32);
        int h = f.variable("h", I32);
        int x = f.variable("x", I32);
        f.commentaire("la place : 6 longueur + 2 (2 longueur, puis 6 longueur, par additions)");
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.LOCAL_SET, h);
        doubler(f, h);
        f.ajouter(Op.LOCAL_GET, h);
        f.ajouter(Op.LOCAL_GET, h);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_GET, h);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.I32_CONST, 2);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.CALL, reserver);
        f.ajouter(Op.LOCAL_SET, d);
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.LOCAL_SET, q);
        chaineJson(f, debut, longueur, q, p, fin, b, h, x);
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.LOCAL_GET, q);
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.I32_SUB);
        return f;
    }

    /**
     * Écrit à partir de q, qui avance, la chaîne JSON du texte (début, longueur) : `\"`, `\\`, `\\u00XX` pour un octet de
     * 0x00 à 0x1F, tout autre octet tel quel ; p, fin, b, h et x : des locales i32 écrasées.
     */
    private static void chaineJson(Corps f, int debut, int longueur, int q, int p, int fin, int b, int h, int x) {
        ecrireOctet(f, q, 0, GUILLEMET);
        avancer(f, q, 1);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_SET, p);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, fin);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        lireOctet(f, p, 0);
        f.ajouter(Op.LOCAL_SET, b);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.BLOCK);
        f.commentaire("le guillemet et la barre : précédés d'une barre");
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, GUILLEMET);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, BARRE);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.I32_OR);
        f.ajouter(Op.I32_EQZ);
        f.ajouter(Op.BR_IF, 0);
        ecrireOctet(f, q, 0, BARRE);
        ecrireLocale(f, q, 1, b);
        avancer(f, q, 2);
        f.ajouter(Op.BR, 1);
        f.ajouter(Op.END);
        f.ajouter(Op.BLOCK);
        f.commentaire("un octet de 0x00 à 0x1F : `\\u00` puis ses deux chiffres hexadécimaux, en minuscules");
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, 0x20);
        f.ajouter(Op.I32_GE_U);
        f.ajouter(Op.BR_IF, 0);
        ecrireOctet(f, q, 0, BARRE);
        ecrireOctet(f, q, 1, 'u');
        ecrireOctet(f, q, 2, ZERO);
        ecrireOctet(f, q, 3, ZERO);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, 16);
        f.ajouter(Op.I32_GE_U);
        f.ajouter(Op.LOCAL_SET, h);
        adresse(f, q, 4);
        f.ajouter(Op.LOCAL_GET, h);
        f.ajouter(Op.I32_CONST, ZERO);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.I32_STORE8);
        f.commentaire("le chiffre faible : b - 16 h, de 0 à 15");
        f.ajouter(Op.LOCAL_GET, h);
        f.ajouter(Op.LOCAL_SET, x);
        for (int k = 0; k < 4; k++) {
            doubler(f, x);
        }
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.LOCAL_GET, x);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.LOCAL_SET, x);
        f.ajouter(Op.LOCAL_GET, x);
        f.ajouter(Op.I32_CONST, ZERO);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, h);
        f.ajouter(Op.LOCAL_GET, x);
        f.ajouter(Op.I32_CONST, 9);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.IF);
        f.ajouter(Op.LOCAL_GET, h);
        f.ajouter(Op.I32_CONST, 'a' - ZERO - 10);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, h);
        f.ajouter(Op.END);
        ecrireLocale(f, q, 5, h);
        avancer(f, q, 6);
        f.ajouter(Op.BR, 1);
        f.ajouter(Op.END);
        f.commentaire("tout autre octet, tel quel");
        ecrireLocale(f, q, 0, b);
        avancer(f, q, 1);
        f.ajouter(Op.END);
        avancer(f, p, 1);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        ecrireOctet(f, q, 0, GUILLEMET);
        avancer(f, q, 1);
    }


    /** $lire32(a) : les 4 octets à a, petit-boutistes, sans décalage (le module n'en a pas) : ×256 par huit additions. */
    private Corps corpsDeLire32() {
        Corps f = new Corps();
        int a = f.variable("a", I32);
        f.fermerLesParametres();
        f.resultats.add(I32);
        int v = f.variable("v", I32);
        for (int k = 3; k >= 0; k--) {
            for (int j = 0; j < 8 && k < 3; j++) {
                doubler(f, v);
            }
            f.ajouter(Op.LOCAL_GET, v);
            lireOctet(f, a, k);
            f.ajouter(Op.I32_ADD);
            f.ajouter(Op.LOCAL_SET, v);
        }
        f.ajouter(Op.LOCAL_GET, v);
        return f;
    }

    /** Écrit à l'adresse q le chiffre hexadécimal n (0 à 15), en minuscules, et avance q ; h est écrasé. */
    private static void chiffreHexa(Corps f, int q, int n, int h) {
        f.ajouter(Op.LOCAL_GET, n);
        f.ajouter(Op.I32_CONST, ZERO);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, h);
        f.ajouter(Op.LOCAL_GET, n);
        f.ajouter(Op.I32_CONST, 9);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.IF);
        avancer(f, h, 'a' - ZERO - 10);
        f.ajouter(Op.END);
        ecrireLocale(f, q, 0, h);
        avancer(f, q, 1);
    }

    /** $page_cle(w, a) : `"`, les 16 octets à a en 32 chiffres, un `-` avant les octets 4, 6, 8 et 10, `"`. */
    private Corps corpsDUneCleDePage() {
        Corps f = new Corps();
        int w = f.variable("w", I32);
        int a = f.variable("a", I32);
        f.fermerLesParametres();
        f.resultats.add(I32);
        int i = f.variable("i", I32);
        int b = f.variable("b", I32);
        int n = f.variable("n", I32);
        int h = f.variable("h", I32);
        ecrireOctet(f, w, 0, GUILLEMET);
        avancer(f, w, 1);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, i);
        f.ajouter(Op.I32_CONST, 16);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        for (int tiret = 4; tiret <= 10; tiret += 2) {
            f.ajouter(Op.LOCAL_GET, i);
            f.ajouter(Op.I32_CONST, tiret);
            f.ajouter(Op.I32_EQ);
            if (tiret > 4) {
                f.ajouter(Op.I32_OR);
            }
        }
        f.ajouter(Op.IF);
        ecrireOctet(f, w, 0, MOINS);
        avancer(f, w, 1);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, a);
        f.ajouter(Op.LOCAL_GET, i);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.I32_LOAD8_U);
        f.ajouter(Op.LOCAL_SET, b);
        f.commentaire("le chiffre fort : le nombre de fois que 16 tient dans l'octet ; le chiffre faible : ce qui reste");
        f.ajouter(Op.I32_CONST, 0);
        f.ajouter(Op.LOCAL_SET, n);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, 16);
        f.ajouter(Op.I32_LT_U);
        f.ajouter(Op.BR_IF, 1);
        avancer(f, b, -16);
        avancer(f, n, 1);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        chiffreHexa(f, w, n, h);
        chiffreHexa(f, w, b, h);
        avancer(f, i, 1);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        ecrireOctet(f, w, 0, GUILLEMET);
        avancer(f, w, 1);
        f.ajouter(Op.LOCAL_GET, w);
        return f;
    }

    /** $page_entier(w, a) : les 8 octets à a, petit-boutistes (×256 par huit additions, modulo 2^64), puis décimal. */
    private Corps corpsDUnEntierDePage() {
        Corps f = new Corps();
        int w = f.variable("w", I32);
        int a = f.variable("a", I32);
        f.fermerLesParametres();
        f.resultats.add(I32);
        int v = f.variable("v", I64);
        int c = f.variable("c", I32);
        int ecrit = f.variable("ecrit", I32);
        for (int k = 7; k >= 0; k--) {
            for (int j = 0; j < 8 && k < 7; j++) {
                doubler64(f, v);
            }
            f.ajouter(Op.LOCAL_GET, v);
            lireOctet(f, a, k);
            f.ajouter(Op.I64_EXTEND_I32_U);
            f.ajouter(Op.I64_ADD);
            f.ajouter(Op.LOCAL_SET, v);
        }
        decimal(f, v, w, c, ecrit);
        f.ajouter(Op.LOCAL_GET, w);
        return f;
    }

    /** $page_booleen(w, a) : `false` si l'octet à a vaut 0, `true` sinon (l'hôte écrit 0 ou 1, et compare le JSON). */
    private Corps corpsDUnBooleenDePage() {
        Corps f = new Corps();
        int w = f.variable("w", I32);
        int a = f.variable("a", I32);
        f.fermerLesParametres();
        f.resultats.add(I32);
        int b = f.variable("b", I32);
        lireOctet(f, a, 0);
        f.ajouter(Op.LOCAL_SET, b);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.IF);
        ecrireMot(f, w, "true");
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_EQZ);
        f.ajouter(Op.IF);
        ecrireMot(f, w, "false");
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, w);
        return f;
    }

    /** $page_texte(w, a, plafond) : le texte que désignent les deux i32 à a, en chaîne JSON. */
    private Corps corpsDUnTexteDePage(int lire32) {
        Corps f = new Corps();
        int w = f.variable("w", I32);
        int a = f.variable("a", I32);
        int plafond = f.variable("plafond", I32);
        f.fermerLesParametres();
        f.resultats.add(I32);
        int debut = f.variable("debut", I32);
        int longueur = f.variable("longueur", I32);
        int p = f.variable("p", I32);
        int fin = f.variable("fin", I32);
        int b = f.variable("b", I32);
        int h = f.variable("h", I32);
        int x = f.variable("x", I32);
        f.ajouter(Op.LOCAL_GET, a);
        f.ajouter(Op.CALL, lire32);
        f.ajouter(Op.LOCAL_SET, debut);
        f.ajouter(Op.LOCAL_GET, a);
        f.ajouter(Op.I32_CONST, 4);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.CALL, lire32);
        f.ajouter(Op.LOCAL_SET, longueur);
        f.commentaire("pas plus long que la borne de sa colonne : sinon arrêt sans motif, l'hôte ne l'écrit pas");
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.LOCAL_GET, plafond);
        f.ajouter(Op.I32_GT_U);
        piege(f, null);
        chaineJson(f, debut, longueur, w, p, fin, b, h, x);
        f.ajouter(Op.LOCAL_GET, w);
        return f;
    }

    /** Écrit ces octets ASCII à l'adresse w, et l'avance. */
    private static void ecrireMot(Corps f, int w, String mot) {
        for (int k = 0; k < mot.length(); k++) {
            ecrireOctet(f, w, k, mot.charAt(k));
        }
        avancer(f, w, mot.length());
    }

    /**
     * L'export `http <route>` d'une route `connected` qui lit une table (le module lit la requête et écrit la réponse) :
     * (début, longueur) -&gt; (début, longueur du JSON). La zone de la requête doit être dans la place réservée
     * (sinon arrêt sans motif). Vide : la première page ; sinon exactement `apres=` puis un uuid de 36 octets (sinon
     * refus 7), sans majuscule, bien écrit (sinon refus 11) : rien d'autre n'est lu, ni taille de page, ni tri. La
     * page est demandée à l'hôte, qui rend le nombre de lignes (au plus Limites.LIGNES_PAR_PAGE) et s'il y a une suite
     * (0 ou 1, et jamais 1 sans ligne) : sinon arrêt sans motif. Puis le JSON : `{"lignes":[...],"suite":...}`, chaque
     * ligne un objet, ses colonnes dans l'ordre de la déclaration ; la suite est la clé de la dernière ligne rendue.
     */
    private Corps corpsDUnePage(InfoTable table, int reserver, int uuid, int pageCle, int pageEntier, int pageBooleen,
            int pageTexte) {
        Corps f = new Corps();
        int debut = f.variable("debut", I32);
        int longueur = f.variable("longueur", I32);
        f.fermerLesParametres();
        f.resultats.addAll(List.of(I32, I32));
        int apres = f.variable("apres", I32);
        int haut = f.variable("haut", I64);
        int bas = f.variable("bas", I64);
        int n = f.variable("n", I32);
        int i = f.variable("i", I32);
        int zone = f.variable("zone", I32);
        int nombre = f.variable("nombre", I32);
        int suite = f.variable("suite", I32);
        int d = f.variable("d", I32);
        int w = f.variable("w", I32);
        int a = f.variable("a", I32);
        f.commentaire("la zone de la requête doit être dans la place réservée, [0, libre) : sinon arrêt sans motif");
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.I32_OR);
        piege(f, null);
        f.commentaire("une requête vide : la première page ; sinon `" + Limites.CURSEUR + "` et " + Limites.OCTETS_D_UN_UUID
                + " octets, refus " + Motif.REQUETE_MAL_FORMEE.code + " sinon");
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.IF);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_CONST, Limites.CURSEUR.length() + Limites.OCTETS_D_UN_UUID);
        f.ajouter(Op.I32_SUB);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        for (int k = 0; k < Limites.CURSEUR.length(); k++) {
            lireOctet(f, debut, k);
            f.ajouter(Op.I32_CONST, Limites.CURSEUR.charAt(k));
            f.ajouter(Op.I32_SUB);
            refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        }
        avancer(f, debut, Limites.CURSEUR.length());
        f.ajouter(Op.I32_CONST, Limites.OCTETS_D_UN_UUID);
        f.ajouter(Op.LOCAL_SET, n);
        aucuneMajuscule(f, debut, n, i);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.CALL, uuid);
        f.ajouter(Op.LOCAL_SET, bas);
        f.ajouter(Op.LOCAL_SET, haut);
        f.ajouter(Op.I32_CONST, 1);
        f.ajouter(Op.LOCAL_SET, apres);
        f.ajouter(Op.END);
        long octets = Modele.octetsDeLaZoneDUnePage(table);
        f.commentaire("la page : " + Limites.LIGNES_PAR_PAGE + " lignes au plus, " + octets + " octets au plus");
        f.ajouter(Op.I32_CONST, octets);
        f.ajouter(Op.CALL, reserver);
        f.ajouter(Op.LOCAL_SET, zone);
        f.ajouter(Op.LOCAL_GET, zone);
        f.ajouter(Op.I32_CONST, octets);
        f.ajouter(Op.LOCAL_GET, apres);
        f.ajouter(Op.LOCAL_GET, haut);
        f.ajouter(Op.LOCAL_GET, bas);
        f.ajouter(Op.CALL, numeroDeLaPage(modele, table, http));
        f.ajouter(Op.LOCAL_SET, suite);
        f.ajouter(Op.LOCAL_SET, nombre);
        f.commentaire("au plus " + Limites.LIGNES_PAR_PAGE + " lignes, une suite de 0 ou 1, et jamais de suite sans ligne : "
                + "sinon arrêt sans motif");
        f.ajouter(Op.LOCAL_GET, nombre);
        f.ajouter(Op.I32_CONST, Limites.LIGNES_PAR_PAGE);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.LOCAL_GET, suite);
        f.ajouter(Op.I32_CONST, 1);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.I32_OR);
        f.ajouter(Op.LOCAL_GET, suite);
        f.ajouter(Op.LOCAL_GET, nombre);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.I32_OR);
        piege(f, null);
        f.ajouter(Op.I32_CONST, Modele.octetsDuJsonDUnePage(table));
        f.ajouter(Op.CALL, reserver);
        f.ajouter(Op.LOCAL_SET, d);
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.LOCAL_SET, w);
        ecrireMot(f, w, "{\"lignes\":[");
        f.ajouter(Op.LOCAL_GET, zone);
        f.ajouter(Op.LOCAL_SET, a);
        f.ajouter(Op.I32_CONST, 0);
        f.ajouter(Op.LOCAL_SET, i);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, i);
        f.ajouter(Op.LOCAL_GET, nombre);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        f.ajouter(Op.LOCAL_GET, i);
        f.ajouter(Op.IF);
        ecrireMot(f, w, ",");
        f.ajouter(Op.END);
        int decalage = 0;
        int decalageDeLaCle = -1;
        String avant = "{";
        for (InfoChamp c : Modele.colonnesLues(table)) {
            f.commentaire("la colonne " + c.nom());
            ecrireMot(f, w, avant + "\"" + c.nom() + "\":");
            avant = ",";
            f.ajouter(Op.LOCAL_GET, w);
            adresse(f, a, decalage);
            switch (c.type.genre) {
                case ID:
                    decalageDeLaCle = decalage;
                    f.ajouter(Op.CALL, pageCle);
                    break;
                case REF:
                    f.ajouter(Op.CALL, pageCle);
                    break;
                case INT:
                    f.ajouter(Op.CALL, pageEntier);
                    break;
                case BOOL:
                    f.ajouter(Op.CALL, pageBooleen);
                    break;
                default:
                    f.ajouter(Op.I32_CONST, Modele.octetsDuTexte(c.type));
                    f.ajouter(Op.CALL, pageTexte);
                    break;
            }
            f.ajouter(Op.LOCAL_SET, w);
            decalage += Modele.octetsDansLeBloc(c.type);
        }
        ecrireMot(f, w, "}");
        avancer(f, a, decalage);
        avancer(f, i, 1);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        ecrireMot(f, w, "],\"suite\":");
        f.commentaire("la suite : la clé de la dernière ligne écrite, ou null");
        f.ajouter(Op.LOCAL_GET, suite);
        f.ajouter(Op.IF);
        f.ajouter(Op.LOCAL_GET, w);
        adresse(f, a, decalageDeLaCle - decalage);
        f.ajouter(Op.CALL, pageCle);
        f.ajouter(Op.LOCAL_SET, w);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, suite);
        f.ajouter(Op.I32_EQZ);
        f.ajouter(Op.IF);
        ecrireMot(f, w, "null");
        f.ajouter(Op.END);
        ecrireMot(f, w, "}");
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.LOCAL_GET, w);
        f.ajouter(Op.LOCAL_GET, d);
        f.ajouter(Op.I32_SUB);
        return f;
    }

    /**
     * L'export `http <route>`(début, longueur) : la zone de la requête doit être dans la place réservée (sinon arrêt sans
     * motif : l'hôte ne l'a pas réservée) et faire au plus Limites.OCTETS_D_UNE_REQUETE_HTTP octets (refus 7). Puis,
     * paire par paire (`&` entre deux paires, aucune vide ; `=` dans chacune, refus 7 sinon) : son nom, comparé octet
     * par octet à ceux des paramètres (refus 8 s'il n'en est aucun, 9 s'il revient) ; puis chaque paramètre doit être là
     * (refus 10) ; puis les valeurs sont lues dans l'ordre des paramètres ($entier, $booleen, $decoder : refus 11 ou 1),
     * la route est appelée, et elle fait son propre sas ; puis le JSON de son résultat.
     */
    private Corps corpsHttp(InfoRoute route, int numeroDeLaRoute, int entier, int booleen, int decoder, int ecrire) {
        Corps f = new Corps();
        int debut = f.variable("debut", I32);
        int longueur = f.variable("longueur", I32);
        f.fermerLesParametres();
        f.resultats.addAll(List.of(I32, I32));
        int p = f.variable("p", I32);
        int fin = f.variable("fin", I32);
        int ns = f.variable("nom", I32);
        int nl = f.variable("nom.longueur", I32);
        int vs = f.variable("valeur", I32);
        int vl = f.variable("valeur.longueur", I32);
        int b = f.variable("b", I32);
        List<InfoParametre> parametres = new ArrayList<>(route.parametres.values());
        int[] vu = new int[parametres.size()];
        int[] vd = new int[parametres.size()];
        int[] vn = new int[parametres.size()];
        for (int k = 0; k < parametres.size(); k++) {
            String nom = parametres.get(k).nom();
            vu[k] = f.variable(nom + ".vu", I32);
            vd[k] = f.variable(nom + ".valeur", I32);
            vn[k] = f.variable(nom + ".valeur.longueur", I32);
        }
        f.commentaire("la zone de la requête doit être dans la place réservée, [0, libre) : sinon arrêt sans motif");
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.I32_OR);
        piege(f, null);
        f.commentaire("au plus " + Limites.OCTETS_D_UNE_REQUETE_HTTP + " octets, sinon refus "
                + Motif.REQUETE_MAL_FORMEE.code);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_CONST, Limites.OCTETS_D_UNE_REQUETE_HTTP);
        f.ajouter(Op.I32_GT_U);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_SET, p);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, fin);
        f.commentaire("les paires ; une requête vide n'en a aucune");
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_EQZ);
        f.ajouter(Op.BR_IF, 0);
        f.ajouter(Op.LOOP);
        f.commentaire("le nom, jusqu'au `=` ; la fin de la requête ou un `&` avant lui : refus "
                + Motif.REQUETE_MAL_FORMEE.code);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_SET, ns);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        lireOctet(f, p, 0);
        f.ajouter(Op.LOCAL_SET, b);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, ET);
        f.ajouter(Op.I32_EQ);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, EGAL);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        avancer(f, p, 1);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, ns);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.LOCAL_SET, nl);
        avancer(f, p, 1);
        f.commentaire("la valeur, jusqu'au `&` ou à la fin de la requête");
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_SET, vs);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        lireOctet(f, p, 0);
        f.ajouter(Op.I32_CONST, ET);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        avancer(f, p, 1);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, vs);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.LOCAL_SET, vl);
        f.ajouter(Op.BLOCK);
        for (int k = 0; k < parametres.size(); k++) {
            InfoParametre prm = parametres.get(k);
            f.commentaire("le nom `" + prm.nom() + "` ? Déjà vu : refus " + Motif.PARAMETRE_EN_DOUBLE.code);
            f.ajouter(Op.BLOCK);
            sinonSortir(f, ns, nl, prm.nom().getBytes(StandardCharsets.UTF_8));
            f.ajouter(Op.LOCAL_GET, vu[k]);
            refuserSi(f, Motif.PARAMETRE_EN_DOUBLE, null);
            f.ajouter(Op.I32_CONST, 1);
            f.ajouter(Op.LOCAL_SET, vu[k]);
            f.ajouter(Op.LOCAL_GET, vs);
            f.ajouter(Op.LOCAL_SET, vd[k]);
            f.ajouter(Op.LOCAL_GET, vl);
            f.ajouter(Op.LOCAL_SET, vn[k]);
            f.ajouter(Op.BR, 1);
            f.ajouter(Op.END);
        }
        f.commentaire("aucun paramètre de ce nom : refus " + Motif.PARAMETRE_INCONNU.code);
        refuser(f, Motif.PARAMETRE_INCONNU);
        f.ajouter(Op.END);
        f.commentaire("la fin de la requête ; sinon un `&`, suivi d'une paire (un `&` final : refus "
                + Motif.REQUETE_MAL_FORMEE.code + ")");
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        avancer(f, p, 1);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        for (int k = 0; k < parametres.size(); k++) {
            f.commentaire("`" + parametres.get(k).nom() + "` doit être dans la requête, sinon refus "
                    + Motif.PARAMETRE_MANQUANT.code);
            f.ajouter(Op.LOCAL_GET, vu[k]);
            f.ajouter(Op.I32_EQZ);
            refuserSi(f, Motif.PARAMETRE_MANQUANT, null);
        }
        for (int k = 0; k < parametres.size(); k++) {
            InfoParametre prm = parametres.get(k);
            f.commentaire("la valeur de `" + prm.nom() + "`, " + prm.type.decrire());
            f.ajouter(Op.LOCAL_GET, vd[k]);
            f.ajouter(Op.LOCAL_GET, vn[k]);
            switch (prm.type.genre) {
                case INT:
                    f.ajouter(Op.CALL, entier);
                    break;
                case BOOL:
                    f.ajouter(Op.CALL, booleen);
                    break;
                case TEXT:
                    f.ajouter(Op.CALL, decoder);
                    break;
                default:
                    throw new IllegalStateException("paramètre servi en HTTP de type " + prm.type.decrire());
            }
        }
        f.commentaire("la route, qui fait son sas, puis le JSON de son résultat");
        f.ajouter(Op.CALL, numeroDeLaRoute);
        f.ajouter(Op.CALL, ecrire);
        return f;
    }


    private static final int ACCOLADE_OUVRANTE = '{';
    private static final int ACCOLADE_FERMANTE = '}';
    private static final int VIRGULE = ',';
    private static final int DEUX_POINTS = ':';

    /** Pousse 1 si l'octet de la locale est une espace JSON (espace, tabulation, fin de ligne LF ou CR), 0 sinon. */
    private static void estBlanc(Corps f, int octet) {
        int[] blancs = {0x20, 0x09, 0x0A, 0x0D};
        for (int k = 0; k < blancs.length; k++) {
            f.ajouter(Op.LOCAL_GET, octet);
            f.ajouter(Op.I32_CONST, blancs[k]);
            f.ajouter(Op.I32_EQ);
            if (k > 0) {
                f.ajouter(Op.I32_OR);
            }
        }
    }

    /** locale = locale + locale, en i64 (×2 sans multiplication). */
    private static void doubler64(Corps f, int locale) {
        f.ajouter(Op.LOCAL_GET, locale);
        f.ajouter(Op.LOCAL_GET, locale);
        f.ajouter(Op.I64_ADD);
        f.ajouter(Op.LOCAL_SET, locale);
    }

    /** L'octet attendu à p : la fin du corps, refus `fin` ; un autre octet, refus `autre` ; sinon p avance d'un octet. */
    private void attendreOctet(Corps f, int p, int fin, int octet, Motif motifFin, Motif autre) {
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        refuserSi(f, motifFin, null);
        lireOctet(f, p, 0);
        f.ajouter(Op.I32_CONST, octet);
        f.ajouter(Op.I32_SUB);
        refuserSi(f, autre, null);
        avancer(f, p, 1);
    }

    /** $blancs(p, fin) : la position du premier octet, à partir de p, qui n'est pas une espace JSON, ou fin. */
    private Corps corpsDeBlancs() {
        Corps f = new Corps();
        int p = f.variable("p", I32);
        int fin = f.variable("fin", I32);
        f.fermerLesParametres();
        f.resultats.add(I32);
        int b = f.variable("b", I32);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        lireOctet(f, p, 0);
        f.ajouter(Op.LOCAL_SET, b);
        estBlanc(f, b);
        f.ajouter(Op.I32_EQZ);
        f.ajouter(Op.BR_IF, 1);
        avancer(f, p, 1);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, p);
        return f;
    }

    /** $jeton(p, fin) : la fin de la valeur nue qui commence à p, le premier `,`, `}` ou espace JSON, ou fin. */
    private Corps corpsDeJeton() {
        Corps f = new Corps();
        int p = f.variable("p", I32);
        int fin = f.variable("fin", I32);
        f.fermerLesParametres();
        f.resultats.add(I32);
        int b = f.variable("b", I32);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        lireOctet(f, p, 0);
        f.ajouter(Op.LOCAL_SET, b);
        estBlanc(f, b);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, VIRGULE);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.I32_OR);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, ACCOLADE_FERMANTE);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.I32_OR);
        f.ajouter(Op.BR_IF, 1);
        avancer(f, p, 1);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, p);
        return f;
    }

    /**
     * $chaine(debut, fin) : décode en place la chaîne JSON qui commence à début (juste après son guillemet ouvrant) ;
     * un texte décodé n'est jamais plus long que son écriture (un octet pour un, un pour les deux d'un échappement
     * court, au plus trois pour les six d'un `\\uXXXX`, quatre pour les douze d'une paire), il s'écrit donc
     * par-dessus, de début en avant. Rend (longueur décodée, position après le guillemet fermant). Un octet de
     * contrôle brut (0x00 à 0x1F), refus 11 (RFC 8259, 7) ; les échappements `\"` `\\` `\/` `\b` `\f` `\n` `\r` `\t`
     * donnent leur octet. La première faute, de gauche à droite, l'emporte, dans le même ordre que le lecteur de
     * connexion de l'hôte (Hote.lireLObjet ; HC12). Le module n'a ni multiplication, ni décalage, ni masque : l'UTF-8
     * se calcule sur les quatre chiffres (de 0 à 15), par additions et comparaisons (quart, resteDeQuatre).
     */
    private Corps corpsDeChaine(int hexa) {
        Corps f = new Corps();
        int debut = f.variable("debut", I32);
        int fin = f.variable("fin", I32);
        f.fermerLesParametres();
        f.resultats.addAll(List.of(I32, I32));
        int r = f.variable("r", I32);
        int w = f.variable("w", I32);
        int b = f.variable("b", I32);
        int e = f.variable("e", I32);
        int h = f.variable("h", I32);
        int[] c = {f.variable("c0", I32), f.variable("c1", I32), f.variable("c2", I32), f.variable("c3", I32)};
        int m = f.variable("m", I32);
        int l = f.variable("l", I32);
        int q = f.variable("q", I32);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_SET, r);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_SET, w);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.commentaire("la fin du corps avant le guillemet fermant : refus " + Motif.REQUETE_MAL_FORMEE.code);
        f.ajouter(Op.LOCAL_GET, r);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        lireOctet(f, r, 0);
        f.ajouter(Op.LOCAL_SET, b);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, GUILLEMET);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        f.commentaire("un octet de contrôle brut : refus " + Motif.VALEUR_MAL_ECRITE.code);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, 0x20);
        f.ajouter(Op.I32_LT_U);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        f.ajouter(Op.BLOCK);
        f.commentaire("un octet qui n'est pas `\\` : tel quel");
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, BARRE);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.I32_EQZ);
        f.ajouter(Op.IF);
        avancer(f, r, 1);
        f.ajouter(Op.BR, 1);
        f.ajouter(Op.END);
        f.commentaire("un échappement : `\\` et au moins un octet après lui, sinon refus " + Motif.REQUETE_MAL_FORMEE.code);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.LOCAL_GET, r);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_CONST, 2);
        f.ajouter(Op.I32_LT_U);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        lireOctet(f, r, 1);
        f.ajouter(Op.LOCAL_SET, e);
        avancer(f, r, 2);
        f.ajouter(Op.BLOCK);
        int[][] simples = {{'"', '"'}, {'\\', '\\'}, {'/', '/'}, {'b', 0x08}, {'f', 0x0C}, {'n', 0x0A}, {'r', 0x0D},
            {'t', 0x09}};
        for (int[] s : simples) {
            f.ajouter(Op.LOCAL_GET, e);
            f.ajouter(Op.I32_CONST, s[0]);
            f.ajouter(Op.I32_EQ);
            f.ajouter(Op.IF);
            f.ajouter(Op.I32_CONST, s[1]);
            f.ajouter(Op.LOCAL_SET, b);
            f.ajouter(Op.BR, 1);
            f.ajouter(Op.END);
        }
        f.commentaire("`\\u` et quatre chiffres : un caractère de U+0000 à U+FFFF en UTF-8, ou une paire en quatre "
                + "octets ; le corps qui finit avant, refus " + Motif.REQUETE_MAL_FORMEE.code + " ; une moitié de paire "
                + "seule, refus " + Motif.VALEUR_MAL_ECRITE.code);
        f.ajouter(Op.LOCAL_GET, e);
        f.ajouter(Op.I32_CONST, 'u');
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.IF);
        quatreChiffres(f, r, fin, hexa, c, h);
        f.commentaire("une moitié basse (DC00 à DFFF) en premier : refus " + Motif.VALEUR_MAL_ECRITE.code);
        entre(f, h, 0xDC00, 0x3FF);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        f.commentaire("une moitié haute (D800 à DBFF) : une moitié basse doit suivre aussitôt ; le caractère en quatre "
                + "octets");
        entre(f, h, 0xD800, 0x3FF);
        f.ajouter(Op.IF);
        paire(f, r, w, fin, hexa, c, h, e, m, l, q, b);
        f.ajouter(Op.BR, 2);
        f.ajouter(Op.END);
        f.commentaire("U+0000 à U+007F : un octet (`\\u0000` donne NUL, que le sas refuse ensuite : motif " + Motif.NUL.code
                + ")");
        f.ajouter(Op.LOCAL_GET, h);
        f.ajouter(Op.I32_CONST, 0x80);
        f.ajouter(Op.I32_LT_U);
        f.ajouter(Op.IF);
        f.ajouter(Op.LOCAL_GET, h);
        f.ajouter(Op.LOCAL_SET, b);
        f.ajouter(Op.BR, 2);
        f.ajouter(Op.END);
        f.commentaire("m = 4 c1 + (c2 >> 2) et l = 16 (c2 & 3) + c3 : les six bits du milieu et les six derniers ; le "
                + "dernier octet, 0x80 + l, dans b");
        f.ajouter(Op.LOCAL_GET, c[1]);
        f.ajouter(Op.LOCAL_SET, m);
        doubler(f, m);
        doubler(f, m);
        f.ajouter(Op.LOCAL_GET, m);
        quart(f, c[2]);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, m);
        resteDeQuatre(f, c[2], q, l);
        for (int k = 0; k < 4; k++) {
            doubler(f, l);
        }
        f.ajouter(Op.LOCAL_GET, l);
        f.ajouter(Op.LOCAL_GET, c[3]);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.I32_CONST, 0x80);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, b);
        f.commentaire("U+0080 à U+07FF : deux octets, 0xC0 + m, puis b");
        f.ajouter(Op.LOCAL_GET, h);
        f.ajouter(Op.I32_CONST, 0x800);
        f.ajouter(Op.I32_LT_U);
        f.ajouter(Op.IF);
        f.ajouter(Op.LOCAL_GET, m);
        f.ajouter(Op.I32_CONST, 0xC0);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, e);
        ecrireLocale(f, w, 0, e);
        avancer(f, w, 1);
        f.ajouter(Op.BR, 2);
        f.ajouter(Op.END);
        f.commentaire("U+0800 à U+FFFF, hors des moitiés : trois octets, 0xE0 + c0, 0x80 + m, puis b");
        f.ajouter(Op.LOCAL_GET, c[0]);
        f.ajouter(Op.I32_CONST, 0xE0);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, e);
        f.ajouter(Op.LOCAL_GET, m);
        f.ajouter(Op.I32_CONST, 0x80);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, m);
        ecrireLocale(f, w, 0, e);
        ecrireLocale(f, w, 1, m);
        avancer(f, w, 2);
        f.ajouter(Op.BR, 1);
        f.ajouter(Op.END);
        f.commentaire("tout autre échappement : refus " + Motif.VALEUR_MAL_ECRITE.code);
        refuser(f, Motif.VALEUR_MAL_ECRITE);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        f.commentaire("l'octet décodé, écrit à w (jamais après r)");
        ecrireLocale(f, w, 0, b);
        avancer(f, w, 1);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, w);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.LOCAL_GET, r);
        f.ajouter(Op.I32_CONST, 1);
        f.ajouter(Op.I32_ADD);
        return f;
    }

    /**
     * dans $chaine : les quatre chiffres d'un `\\u` à r, de l'une ou l'autre casse. Moins de quatre octets avant fin,
     * refus 7 ; un octet qui n'est pas un chiffre hexadécimal, refus 11 ($hexa) ; sinon c[0] à c[3] reçoivent leurs
     * valeurs (de 0 à 15), h celle de l'échappement (de 0 à 0xFFFF : seize fois la précédente, par quatre doublements,
     * plus le chiffre suivant), et r avance de quatre. Rien n'est écrit avant que tout l'échappement soit lu : le
     * décodage en place n'écrase aucun octet qui reste à lire.
     */
    private void quatreChiffres(Corps f, int r, int fin, int hexa, int[] c, int h) {
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.LOCAL_GET, r);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_CONST, 4);
        f.ajouter(Op.I32_LT_U);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        for (int k = 0; k < 4; k++) {
            lireOctet(f, r, k);
            f.ajouter(Op.CALL, hexa);
            f.ajouter(Op.LOCAL_SET, c[k]);
        }
        f.ajouter(Op.LOCAL_GET, c[0]);
        f.ajouter(Op.LOCAL_SET, h);
        for (int k = 1; k < 4; k++) {
            for (int j = 0; j < 4; j++) {
                doubler(f, h);
            }
            f.ajouter(Op.LOCAL_GET, h);
            f.ajouter(Op.LOCAL_GET, c[k]);
            f.ajouter(Op.I32_ADD);
            f.ajouter(Op.LOCAL_SET, h);
        }
        avancer(f, r, 4);
    }

    /**
     * Sur les chiffres, sans multiplication ni décalage : de la haute, m = 4 c2 + (c3 >> 2) + 16 et la retenue t = (m
     * >= 64) ; le premier octet, 0xF0 + (c1 - 8) + t ; le deuxième, 0x80 + m - 64 t ; puis, de la basse (D, c1 de C à
     * F, c2, c3), le troisième, 0x80 + 16 (c3 & 3 de la haute) + 4 (c1 - 12) + (c2 >> 2) ; le quatrième, 0x80 + 16 (c2
     * & 3) + c3. Ainsi U+1F600 (`\\uD83D\\uDE00`) : F0 9F 98 80.
     */
    private void paire(Corps f, int r, int w, int fin, int hexa, int[] c, int h, int e, int m, int l, int q, int b) {
        f.commentaire("la moitié haute : m = 4 c2 + (c3 >> 2) + 16 ; e = 0xF0 + (c1 - 8) + (m >= 64) ; m moins 64 s'il "
                + "atteint 64, plus 0x80 ; l = c3 & 3");
        f.ajouter(Op.LOCAL_GET, c[2]);
        f.ajouter(Op.LOCAL_SET, m);
        doubler(f, m);
        doubler(f, m);
        f.ajouter(Op.LOCAL_GET, m);
        quart(f, c[3]);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.I32_CONST, 16);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, m);
        f.ajouter(Op.LOCAL_GET, c[1]);
        f.ajouter(Op.I32_CONST, 0xF0 - 8);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_GET, m);
        f.ajouter(Op.I32_CONST, 64);
        f.ajouter(Op.I32_GE_U);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, e);
        f.ajouter(Op.LOCAL_GET, m);
        f.ajouter(Op.I32_CONST, 64);
        f.ajouter(Op.I32_GE_U);
        f.ajouter(Op.IF);
        f.ajouter(Op.LOCAL_GET, m);
        f.ajouter(Op.I32_CONST, 64);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.LOCAL_SET, m);
        f.ajouter(Op.END);
        avancer(f, m, 0x80);
        resteDeQuatre(f, c[3], q, l);
        f.commentaire("la moitié basse : `\\` puis `u`, sinon refus " + Motif.VALEUR_MAL_ECRITE.code + " ; la fin du "
                + "corps avant eux, refus " + Motif.REQUETE_MAL_FORMEE.code);
        f.ajouter(Op.LOCAL_GET, r);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        lireOctet(f, r, 0);
        f.ajouter(Op.I32_CONST, BARRE);
        f.ajouter(Op.I32_SUB);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.LOCAL_GET, r);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_CONST, 2);
        f.ajouter(Op.I32_LT_U);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        lireOctet(f, r, 1);
        f.ajouter(Op.I32_CONST, 'u');
        f.ajouter(Op.I32_SUB);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        avancer(f, r, 2);
        quatreChiffres(f, r, fin, hexa, c, h);
        f.commentaire("une autre valeur qu'une moitié basse (DC00 à DFFF) : refus " + Motif.VALEUR_MAL_ECRITE.code);
        entre(f, h, 0xDC00, 0x3FF);
        f.ajouter(Op.I32_EQZ);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        f.commentaire("l = 0x80 + 16 l + 4 (c1 - 12) + (c2 >> 2) ; b = 0x80 + 16 (c2 & 3) + c3 ; e, m, l écrits à w");
        for (int k = 0; k < 4; k++) {
            doubler(f, l);
        }
        f.ajouter(Op.LOCAL_GET, c[1]);
        f.ajouter(Op.I32_CONST, 12);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.LOCAL_SET, h);
        doubler(f, h);
        doubler(f, h);
        f.ajouter(Op.LOCAL_GET, l);
        f.ajouter(Op.LOCAL_GET, h);
        f.ajouter(Op.I32_ADD);
        quart(f, c[2]);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.I32_CONST, 0x80);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, l);
        resteDeQuatre(f, c[2], q, b);
        for (int k = 0; k < 4; k++) {
            doubler(f, b);
        }
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.LOCAL_GET, c[3]);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.I32_CONST, 0x80);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, b);
        ecrireLocale(f, w, 0, e);
        ecrireLocale(f, w, 1, m);
        ecrireLocale(f, w, 2, l);
        avancer(f, w, 3);
    }

    /** Pousse d >> 2 pour un chiffre d de 0 à 15 : (d >= 4) + (d >= 8) + (d >= 12), sans décalage (le module n'en a pas). */
    private static void quart(Corps f, int d) {
        for (int k = 4; k <= 12; k += 4) {
            f.ajouter(Op.LOCAL_GET, d);
            f.ajouter(Op.I32_CONST, k);
            f.ajouter(Op.I32_GE_U);
            if (k > 4) {
                f.ajouter(Op.I32_ADD);
            }
        }
    }

    /** locale = d & 3 pour un chiffre d de 0 à 15 : d - 4 (d >> 2), sans masque (le module n'en a pas) ; q est écrasé. */
    private static void resteDeQuatre(Corps f, int d, int q, int locale) {
        quart(f, d);
        f.ajouter(Op.LOCAL_SET, q);
        f.ajouter(Op.LOCAL_GET, d);
        for (int k = 0; k < 4; k++) {
            f.ajouter(Op.LOCAL_GET, q);
            f.ajouter(Op.I32_SUB);
        }
        f.ajouter(Op.LOCAL_SET, locale);
    }

    /**
     * $uuid(debut) : les 36 octets à début, `xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx` (un `-` aux places 8, 13, 18 et 23,
     * un chiffre hexadécimal partout ailleurs, de l'une ou l'autre casse), sinon refus 11 ; rend les 64 premiers bits de
     * l'uuid, puis les 64 derniers, chacun accumulé chiffre par chiffre (×16 par quatre additions, modulo 2^64 : seize
     * chiffres font exactement 64 bits). Le module ne contrôle rien d'autre : toute suite de 128 bits est un uuid.
     */
    private Corps corpsDUuid(int hexa) {
        Corps f = new Corps();
        int debut = f.variable("debut", I32);
        f.fermerLesParametres();
        f.resultats.addAll(List.of(I64, I64));
        int i = f.variable("i", I32);
        int haut = f.variable("haut", I64);
        int bas = f.variable("bas", I64);
        for (int tiret : new int[] {8, 13, 18, 23}) {
            lireOctet(f, debut, tiret);
            f.ajouter(Op.I32_CONST, MOINS);
            f.ajouter(Op.I32_SUB);
            refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        }
        int[][] groupes = {{0, 8}, {9, 13}, {14, 18}, {19, 23}, {24, 36}};
        for (int g = 0; g < groupes.length; g++) {
            int acc = g < 3 ? haut : bas;
            f.commentaire("les chiffres " + groupes[g][0] + " à " + (groupes[g][1] - 1) + " : " + (g < 3 ? "haut" : "bas")
                    + " = 16 × " + (g < 3 ? "haut" : "bas") + " + chiffre");
            f.ajouter(Op.I32_CONST, groupes[g][0]);
            f.ajouter(Op.LOCAL_SET, i);
            f.ajouter(Op.BLOCK);
            f.ajouter(Op.LOOP);
            f.ajouter(Op.LOCAL_GET, i);
            f.ajouter(Op.I32_CONST, groupes[g][1]);
            f.ajouter(Op.I32_EQ);
            f.ajouter(Op.BR_IF, 1);
            for (int k = 0; k < 4; k++) {
                doubler64(f, acc);
            }
            f.ajouter(Op.LOCAL_GET, acc);
            f.ajouter(Op.LOCAL_GET, debut);
            f.ajouter(Op.LOCAL_GET, i);
            f.ajouter(Op.I32_ADD);
            f.ajouter(Op.I32_LOAD8_U);
            f.ajouter(Op.CALL, hexa);
            f.ajouter(Op.I64_EXTEND_I32_U);
            f.ajouter(Op.I64_ADD);
            f.ajouter(Op.LOCAL_SET, acc);
            avancer(f, i, 1);
            f.ajouter(Op.BR, 0);
            f.ajouter(Op.END);
            f.ajouter(Op.END);
        }
        f.ajouter(Op.LOCAL_GET, haut);
        f.ajouter(Op.LOCAL_GET, bas);
        return f;
    }

    /**
     * La zone du segment doit être dans la place réservée (sinon arrêt sans motif : l'hôte ne l'a pas réservée) ; le
     * segment fait exactement Limites.OCTETS_D_UN_UUID octets, sinon refus 11 ; aucune lettre majuscule (une clé n'a
     * qu'une adresse : refus 11, alors que le corps JSON admet les deux casses) ; puis $uuid (refus 11 : un autre
     * octet, un `%2D`). La route est appelée avec cette clé.
     */
    private Corps corpsDUnSegment(int numeroDeLaRoute, int uuid) {
        Corps f = new Corps();
        int debut = f.variable("debut", I32);
        int longueur = f.variable("longueur", I32);
        f.fermerLesParametres();
        f.resultats.addAll(List.of(I64, I64));
        int i = f.variable("i", I32);
        f.commentaire("la zone du segment doit être dans la place réservée, [0, libre) : sinon arrêt sans motif");
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.I32_OR);
        piege(f, null);
        f.commentaire("exactement " + Limites.OCTETS_D_UN_UUID + " octets, sinon refus " + Motif.VALEUR_MAL_ECRITE.code);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_CONST, Limites.OCTETS_D_UN_UUID);
        f.ajouter(Op.I32_SUB);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        aucuneMajuscule(f, debut, longueur, i);
        f.commentaire("l'uuid, puis la route, qui supprime ; elle rend la clé de la ligne supprimée");
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.CALL, uuid);
        f.ajouter(Op.CALL, numeroDeLaRoute);
        return f;
    }

    /** Refus 11 si l'un des `longueur` octets à début est une lettre majuscule ; i, à 0, est écrasé. */
    private void aucuneMajuscule(Corps f, int debut, int longueur, int i) {
        f.commentaire("aucune lettre majuscule (0x41 à 0x5A), sinon refus " + Motif.VALEUR_MAL_ECRITE.code);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, i);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_GET, i);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.I32_LOAD8_U);
        f.ajouter(Op.I32_CONST, 'A');
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_CONST, 26);
        f.ajouter(Op.I32_LT_U);
        refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
        avancer(f, i, 1);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
    }

    /**
     * La porte JSON d'une route qui écrit (le module lit lui-même le corps), exportée sous le nom de la route, (début,
     * longueur) -&gt; (i64, i64) : la zone du corps doit être dans la place réservée (sinon arrêt sans motif : l'hôte
     * ne l'a pas réservée) et faire au plus le plafond de la route (Modele.InfoRoute.octetsDuCorps, refus 7). Le corps
     * est un seul objet JSON, des espaces permises autour de chaque élément : `{`, puis des membres `"clé": valeur`
     * séparés par `,`, puis `}` (toute autre forme, refus 7). Chaque clé est comparée octet par octet aux noms des
     * paramètres (une clé qui contient `\` : refus 8, comme une clé inconnue ; un octet de contrôle : refus 7) ;
     * revenue, refus 9. Sa valeur est lue selon le type du paramètre : un `Int` ($entier) ou un `Bool` ($booleen),
     * nus, jusqu'au premier `,`, `}` ou espace ; un texte, une chaîne JSON décodée en place ($chaine) ; un `Ref<T>`,
     * un uuid entre guillemets ($uuid) ; refus 11 si elle est mal écrite (1 pour un `Int` au-delà des 64 bits). Puis
     * chaque paramètre doit avoir été donné (refus 10), et la route est appelée : elle fait son sas, puis l'écriture.
     */
    private Corps corpsDEcriture(InfoRoute route, int numeroDeLaRoute, int entier, int booleen, int blancs, int jeton,
            int chaine, int uuid) {
        Corps f = new Corps();
        int debut = f.variable("debut", I32);
        int longueur = f.variable("longueur", I32);
        f.fermerLesParametres();
        f.resultats.addAll(List.of(I64, I64));
        int p = f.variable("p", I32);
        int fin = f.variable("fin", I32);
        int ks = f.variable("cle", I32);
        int kl = f.variable("cle.longueur", I32);
        int b = f.variable("b", I32);
        int t = f.variable("t", I32);
        List<InfoParametre> parametres = new ArrayList<>(route.parametres.values());
        int[] vu = new int[parametres.size()];
        int[] v1 = new int[parametres.size()];
        int[] v2 = new int[parametres.size()];
        for (int k = 0; k < parametres.size(); k++) {
            InfoParametre prm = parametres.get(k);
            vu[k] = f.variable(prm.nom() + ".vu", I32);
            switch (prm.type.genre) {
                case INT:
                    v1[k] = f.variable(prm.nom(), I64);
                    break;
                case BOOL:
                    v1[k] = f.variable(prm.nom(), I32);
                    break;
                case TEXT:
                    v1[k] = f.variable(prm.nom() + ".debut", I32);
                    v2[k] = f.variable(prm.nom() + ".longueur", I32);
                    break;
                case REF:
                    v1[k] = f.variable(prm.nom() + ".haut", I64);
                    v2[k] = f.variable(prm.nom() + ".bas", I64);
                    break;
                default:
                    throw new IllegalStateException("paramètre d'une écriture de type " + prm.type.decrire());
            }
        }
        long plafond = route.octetsDuCorps();
        f.commentaire("la zone du corps doit être dans la place réservée, [0, libre) : sinon arrêt sans motif");
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.GLOBAL_GET, LIBRE);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.I32_GT_U);
        f.ajouter(Op.I32_OR);
        piege(f, null);
        f.commentaire("au plus " + plafond + " octets (le plafond du corps de cette route), sinon refus "
                + Motif.REQUETE_MAL_FORMEE.code);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_CONST, plafond);
        f.ajouter(Op.I32_GT_U);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_SET, p);
        f.ajouter(Op.LOCAL_GET, debut);
        f.ajouter(Op.LOCAL_GET, longueur);
        f.ajouter(Op.I32_ADD);
        f.ajouter(Op.LOCAL_SET, fin);
        sauterLesBlancs(f, p, fin, blancs);
        f.commentaire("`{`, sinon refus " + Motif.REQUETE_MAL_FORMEE.code);
        attendreOctet(f, p, fin, ACCOLADE_OUVRANTE, Motif.REQUETE_MAL_FORMEE, Motif.REQUETE_MAL_FORMEE);
        sauterLesBlancs(f, p, fin, blancs);
        f.ajouter(Op.BLOCK);
        f.commentaire("`}` tout de suite : un objet vide");
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        lireOctet(f, p, 0);
        f.ajouter(Op.I32_CONST, ACCOLADE_FERMANTE);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.IF);
        avancer(f, p, 1);
        f.ajouter(Op.BR, 1);
        f.ajouter(Op.END);
        f.ajouter(Op.LOOP);
        f.commentaire("un membre : la clé, entre guillemets ; `\\` dans la clé, refus " + Motif.PARAMETRE_INCONNU.code
                + " ; un octet de contrôle ou la fin du corps, refus " + Motif.REQUETE_MAL_FORMEE.code);
        attendreOctet(f, p, fin, GUILLEMET, Motif.REQUETE_MAL_FORMEE, Motif.REQUETE_MAL_FORMEE);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_SET, ks);
        f.ajouter(Op.BLOCK);
        f.ajouter(Op.LOOP);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        lireOctet(f, p, 0);
        f.ajouter(Op.LOCAL_SET, b);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, GUILLEMET);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.BR_IF, 1);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, BARRE);
        f.ajouter(Op.I32_EQ);
        refuserSi(f, Motif.PARAMETRE_INCONNU, null);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, 0x20);
        f.ajouter(Op.I32_LT_U);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        avancer(f, p, 1);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, ks);
        f.ajouter(Op.I32_SUB);
        f.ajouter(Op.LOCAL_SET, kl);
        avancer(f, p, 1);
        sauterLesBlancs(f, p, fin, blancs);
        f.commentaire("`:`, sinon refus " + Motif.REQUETE_MAL_FORMEE.code);
        attendreOctet(f, p, fin, DEUX_POINTS, Motif.REQUETE_MAL_FORMEE, Motif.REQUETE_MAL_FORMEE);
        sauterLesBlancs(f, p, fin, blancs);
        f.ajouter(Op.BLOCK);
        for (int k = 0; k < parametres.size(); k++) {
            InfoParametre prm = parametres.get(k);
            f.commentaire("la clé `" + prm.nom() + "` ? Déjà vue : refus " + Motif.PARAMETRE_EN_DOUBLE.code
                    + " ; sa valeur, " + prm.type.decrire());
            f.ajouter(Op.BLOCK);
            sinonSortir(f, ks, kl, prm.nom().getBytes(StandardCharsets.UTF_8));
            f.ajouter(Op.LOCAL_GET, vu[k]);
            refuserSi(f, Motif.PARAMETRE_EN_DOUBLE, null);
            f.ajouter(Op.I32_CONST, 1);
            f.ajouter(Op.LOCAL_SET, vu[k]);
            valeurJson(f, prm, p, fin, t, v1[k], v2[k], entier, booleen, jeton, chaine, uuid);
            f.ajouter(Op.BR, 1);
            f.ajouter(Op.END);
        }
        f.commentaire("aucun paramètre de ce nom : refus " + Motif.PARAMETRE_INCONNU.code);
        refuser(f, Motif.PARAMETRE_INCONNU);
        f.ajouter(Op.END);
        sauterLesBlancs(f, p, fin, blancs);
        f.commentaire("`}` : la fin de l'objet ; `,` : un autre membre ; tout autre octet, ou la fin du corps : refus "
                + Motif.REQUETE_MAL_FORMEE.code);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_EQ);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        lireOctet(f, p, 0);
        f.ajouter(Op.LOCAL_SET, b);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, ACCOLADE_FERMANTE);
        f.ajouter(Op.I32_EQ);
        f.ajouter(Op.IF);
        avancer(f, p, 1);
        f.ajouter(Op.BR, 2);
        f.ajouter(Op.END);
        f.ajouter(Op.LOCAL_GET, b);
        f.ajouter(Op.I32_CONST, VIRGULE);
        f.ajouter(Op.I32_SUB);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        avancer(f, p, 1);
        sauterLesBlancs(f, p, fin, blancs);
        f.ajouter(Op.BR, 0);
        f.ajouter(Op.END);
        f.ajouter(Op.END);
        sauterLesBlancs(f, p, fin, blancs);
        f.commentaire("rien après l'objet que des espaces, sinon refus " + Motif.REQUETE_MAL_FORMEE.code);
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.I32_SUB);
        refuserSi(f, Motif.REQUETE_MAL_FORMEE, null);
        for (int k = 0; k < parametres.size(); k++) {
            f.commentaire("`" + parametres.get(k).nom() + "` doit être dans le corps, sinon refus "
                    + Motif.PARAMETRE_MANQUANT.code);
            f.ajouter(Op.LOCAL_GET, vu[k]);
            f.ajouter(Op.I32_EQZ);
            refuserSi(f, Motif.PARAMETRE_MANQUANT, null);
        }
        f.commentaire("la route, qui fait son sas, puis l'écriture ; elle rend la clé de la ligne écrite");
        for (int k = 0; k < parametres.size(); k++) {
            f.ajouter(Op.LOCAL_GET, v1[k]);
            Type.Genre g = parametres.get(k).type.genre;
            if (g == Type.Genre.TEXT || g == Type.Genre.REF) {
                f.ajouter(Op.LOCAL_GET, v2[k]);
            }
        }
        f.ajouter(Op.CALL, numeroDeLaRoute);
        return f;
    }

    /** p = $blancs(p, fin). */
    private static void sauterLesBlancs(Corps f, int p, int fin, int blancs) {
        f.ajouter(Op.LOCAL_GET, p);
        f.ajouter(Op.LOCAL_GET, fin);
        f.ajouter(Op.CALL, blancs);
        f.ajouter(Op.LOCAL_SET, p);
    }

    /** La valeur JSON d'un paramètre, à p : lue selon son type, rangée dans ses locales ; p avance après elle. */
    private void valeurJson(Corps f, InfoParametre prm, int p, int fin, int t, int v1, int v2, int entier, int booleen,
            int jeton, int chaine, int uuid) {
        switch (prm.type.genre) {
            case INT:
            case BOOL:
                f.ajouter(Op.LOCAL_GET, p);
                f.ajouter(Op.LOCAL_SET, t);
                f.ajouter(Op.LOCAL_GET, p);
                f.ajouter(Op.LOCAL_GET, fin);
                f.ajouter(Op.CALL, jeton);
                f.ajouter(Op.LOCAL_SET, p);
                f.ajouter(Op.LOCAL_GET, t);
                f.ajouter(Op.LOCAL_GET, p);
                f.ajouter(Op.LOCAL_GET, t);
                f.ajouter(Op.I32_SUB);
                f.ajouter(Op.CALL, prm.type.genre == Type.Genre.INT ? entier : booleen);
                f.ajouter(Op.LOCAL_SET, v1);
                break;
            case TEXT:
                attendreOctet(f, p, fin, GUILLEMET, Motif.REQUETE_MAL_FORMEE, Motif.VALEUR_MAL_ECRITE);
                f.ajouter(Op.LOCAL_GET, p);
                f.ajouter(Op.LOCAL_SET, v1);
                f.ajouter(Op.LOCAL_GET, p);
                f.ajouter(Op.LOCAL_GET, fin);
                f.ajouter(Op.CALL, chaine);
                f.ajouter(Op.LOCAL_SET, p);
                f.ajouter(Op.LOCAL_SET, v2);
                break;
            case REF:
                f.ajouter(Op.LOCAL_GET, fin);
                f.ajouter(Op.LOCAL_GET, p);
                f.ajouter(Op.I32_SUB);
                f.ajouter(Op.I32_CONST, 38);
                f.ajouter(Op.I32_LT_U);
                refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
                for (int k : new int[] {0, 37}) {
                    lireOctet(f, p, k);
                    f.ajouter(Op.I32_CONST, GUILLEMET);
                    f.ajouter(Op.I32_SUB);
                    refuserSi(f, Motif.VALEUR_MAL_ECRITE, null);
                }
                adresse(f, p, 1);
                f.ajouter(Op.CALL, uuid);
                f.ajouter(Op.LOCAL_SET, v2);
                f.ajouter(Op.LOCAL_SET, v1);
                avancer(f, p, 38);
                break;
            default:
                throw new IllegalStateException("paramètre d'une écriture de type " + prm.type.decrire());
        }
    }

    /** Le nom d'une fonction ou d'une globale, par son numéro ; un numéro sans nom est un bogue. */
    private static String nomDansLaTable(List<String> noms, long numero, String quoi) {
        if (numero < 0 || numero >= noms.size() || noms.get((int) numero) == null) {
            throw new IllegalStateException(quoi + " " + numero + " sans nom dans le listing : " + noms);
        }
        return noms.get((int) numero);
    }

    private static void coder(CodeurWasm octets, Instruction i) {
        if (i.op() == null) {
            return; // un commentaire n'a pas d'octet
        }
        octets.octet(i.op().code);
        switch (i.op().suite) {
            case BLOC:
                octets.octet(typeDeBloc(i.argument()));
                break;
            case INDICE:
                octets.sansSigne(i.argument());
                break;
            case MEMOIRE:
                octets.sansSigne(ALIGNEMENT_D_UN_OCTET).sansSigne(i.argument()); // l'alignement, puis le décalage
                break;
            case SIGNE32:
                octets.signe32(i.argument());
                break;
            case SIGNE64:
                octets.signe(i.argument());
                break;
            default:
                break;
        }
    }

    /**
     * Le listing d'un corps, depuis la même liste que coder() : chaque argument que le binaire reçoit y est écrit, ou
     * nommé depuis les tables de generer(). Un bloc n'a que le type vide, qui s'écrit sans rien.
     */
    private static void ecrire(Tampon wat, Corps corps, List<String> fonctions, List<String> globales) {
        int profondeur = 0;
        for (Instruction i : corps.code) {
            if (i.op() == Op.END) {
                profondeur--;
            }
            String marge = "    " + "  ".repeat(profondeur);
            if (i.op() == null) {
                wat.ligne(marge + ";; " + i.commentaire());
                continue;
            }
            switch (i.op().suite) {
                case BLOC:
                    typeDeBloc(i.argument());
                    wat.ligne(marge + i.op().texte);
                    break;
                case MEMOIRE:
                    wat.ligne(marge + i.op().texte + " offset=" + i.argument() + " align=" + (1 << ALIGNEMENT_D_UN_OCTET));
                    break;
                case INDICE:
                    if (i.op() == Op.LOCAL_GET || i.op() == Op.LOCAL_SET) {
                        wat.ligne(marge + i.op().texte + " $" + corps.noms.get((int) i.argument()));
                    } else if (i.op() == Op.GLOBAL_GET || i.op() == Op.GLOBAL_SET) {
                        wat.ligne(marge + i.op().texte + " " + nomDansLaTable(globales, i.argument(), "globale"));
                    } else if (i.op() == Op.CALL) {
                        wat.ligne(marge + i.op().texte + " " + nomDansLaTable(fonctions, i.argument(), "fonction"));
                    } else {
                        wat.ligne(marge + i.op().texte + " " + i.argument());
                    }
                    break;
                case SIGNE32:
                case SIGNE64:
                    wat.ligne(marge + i.op().texte + " " + i.argument());
                    break;
                default:
                    wat.ligne(marge + i.op().texte);
                    break;
            }
            if (i.op().suite == Suite.BLOC) {
                profondeur++;
            }
        }
    }
}
