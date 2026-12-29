package langage;

/**
 * Toutes les bornes du compilateur, au même endroit.
 *
 * Le fichier source est une entrée non fiable : chaque quantité qu'il peut
 * faire grandir a ici un plafond, et chaque plafond a un test.
 */
public final class Limites {

    private Limites() {
    }

    /** Taille maximale du fichier source, en octets (1 Mo). */
    public static final int TAILLE_MAX_SOURCE = 1_048_576;

    /**
     * Longueur maximale d'un identifiant. 63 est aussi la limite de PostgreSQL :
     * au-delà il tronquerait le nom en silence, et deux tables pourraient se confondre.
     */
    public static final int LONGUEUR_MAX_IDENTIFIANT = 63;

    /** Longueur maximale d'un littéral entier, soulignés compris. 18 chiffres tiennent dans un long. */
    public static final int LONGUEUR_MAX_LITTERAL = 18;

    /** Profondeur maximale d'imbrication des expressions (parenthèses, not, exists) et des types. */
    public static final int PROFONDEUR_MAX = 64;

    /** Nombre maximal d'erreurs rapportées ; ensuite le compilateur s'arrête proprement. */
    public static final int MAX_ERREURS = 100;

    /** Nombre maximal de déclarations (table, type, extend, route) dans un fichier. */
    public static final int MAX_DECLARATIONS = 2_000;

    /** Nombre maximal de tables. */
    public static final int MAX_TABLES = 500;

    /**
     * Nombre maximal d'index écrits pour les règles (generation.Bras) : chacun est un verrou de plus jusqu'à la fin de
     * l'installation. Au-delà, les suivants ne sont pas écrits, et le rapport dit combien : la base répond juste, moins vite.
     */
    public static final int MAX_INDEX = 1_000;

    /** le plus de routes qui filtrent une lecture : l'hôte compare chaque adresse à leurs motifs. */
    public static final int MAX_LECTURES_FILTREES = 32;

    /** Nombre maximal de champs dans une table (PostgreSQL en accepte 1600). */
    public static final int MAX_CHAMPS_PAR_TABLE = 200;

    /** Nombre maximal de règles pour une table, extensions comprises. */
    public static final int MAX_REGLES_PAR_TABLE = 100;

    /** Nombre maximal d'opérandes d'un même and / or, et de conditions d'un exists. */
    public static final int MAX_OPERANDES = 100;

    /** Nombre maximal de segments d'un chemin (a.b.c). */
    public static final int MAX_SEGMENTS_CHEMIN = 8;

    /** Longueur maximale d'une chaîne d'alias (type A = B, type B = C, ...). */
    public static final int MAX_CHAINE_ALIAS = 32;

    /** Longueur maximale du chemin d'une route (`/suivant`), `/` compris. */
    public static final int LONGUEUR_MAX_CHEMIN = 100;

    /** Nombre maximal de paramètres d'une route. */
    public static final int MAX_PARAMETRES = 100;

    /**
     * Nombre maximal d'opérations (`+`, `-`, comparaisons) dans le corps d'une route, parenthèses comprises.
     * Chacune donne une variable locale, et `+` et `-` un contrôle de dépassement dans le module : la borne tient
     * le module petit, et la récursion sur le calcul peu profonde.
     */
    public static final int MAX_OPERATIONS_PAR_ROUTE = 100;

    /**
     * Le module déclare autant de pages que les textes de sa route la plus gourmande peuvent en demander, à
     * OCTETS_PAR_CARACTERE octets par caractère au plus ; au-delà de cette borne, la route est refusée. Sa taille en
     * octets doit tenir dans un `i32` positif : `reserver` la compare en `i32.const` (un test le vérifie).
     */
    public static final int MAX_PAGES_DE_MEMOIRE = 256;

    /**
     * Une page de mémoire WebAssembly, en octets : 65 536 (norme WebAssembly 1.0, « Memory Instances »). La seule
     * écriture de ce nombre dans le compilateur : la borne du Resolveur, la mémoire du module et le rapport
     * l'emploient tous.
     */
    public static final int PAGE = 65_536;

    /**
     * Le plus d'octets qu'un caractère prend en UTF-8 : 4 (Unicode, chapitre 3, table 3-7). La seule écriture de ce
     * nombre dans le compilateur : la place d'un texte dans la mémoire (Modele.octetsDesTextes) et son plafond
     * d'octets à l'entrée (GenerateurWasm.plafondDOctets) le prennent ici, pour qu'un texte permis par son plafond
     * tienne toujours dans la mémoire.
     */
    public static final int OCTETS_PAR_CARACTERE = 4;

    /**
     *  Unisson : le plus de `unique (...)` dans une table, et de champs dans un seul. Chacun est un index à tenir.
     */
    public static final int MAX_UNICITES_PAR_TABLE = 8;
    public static final int MAX_CHAMPS_D_UNE_UNICITE = 8;

    /**
     * Unisson : le plus d'octets que les textes d'un `unique (...)` prennent ensemble, au plus long. PostgreSQL refuse
     * une entrée d'index de plus d'un tiers de page (2 704 octets sur une page de 8 Kio) : au-delà, une création juste
     * échouerait.
     */
    public static final int OCTETS_DES_TEXTES_D_UNE_UNICITE = 2000;

    public static final long DATE_MAX = 253_402_300_799L;

    /** Plus grande borne acceptée pour un Text, en caractères. */
    public static final long TEXTE_MAX = 1_000_000L;

    /**
     * La mémoire d'un module servi en HTTP est calculée pour une requête de cette taille, ses textes décodés et la
     * réponse.
     */
    public static final int OCTETS_D_UNE_REQUETE_HTTP = 8192;

    public static final int ESPACES_D_UN_CORPS_JSON = 1024;

    /**
     * les octets du segment qui donne la clé d'une suppression (`/notes/:id`), un uuid écrit
     * `xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx` : exactement 36.
     */
    public static final int OCTETS_D_UN_UUID = 36;

    /** Le plus de caractères d'un `Email` : le CHECK du schéma et la place d'un `Email` lu dans la base. */
    public static final int EMAIL_MAX = 254;

    /**
     * le plus de lignes qu'une lecture de table (`Note.all()`) rend, 100, la limite `lignes` de la page d'exemple. Une
     * lecture qui en trouve plus est refusée par l'hôte, jamais tronquée ; la place de la zone des lignes, dans la
     * mémoire du module, est calculée depuis ce plafond.
     */
    public static final int LIGNES_PAR_LECTURE = 100;

    /** Une constante, que le client ne peut ni monter ni baisser. */
    public static final int LIGNES_PAR_PAGE = 20;

    /**
     * le plus d'octets que les textes d'une page prennent en tout ; une page s'arrête avant de le passer, et porte
     * toujours au moins une ligne (dont les textes, seuls, peuvent le passer : leur propre borne vaut alors). Sans
     * lui, vingt lignes aux textes longs dépasseraient le temps d'un appel, et la liste serait coupée pour tout le
     * monde, ce que la pagination vient justement empêcher (constat C06).
     */
    public static final int OCTETS_DES_TEXTES_D_UNE_PAGE = 65_536;

    /** la requête d'une page suivante, `apres=` puis la clé de la dernière ligne reçue, et rien d'autre. */
    public static final String CURSEUR = "apres=";

    /**
     * le plus de tables qu'un module lit, chacune par son import ; avec `hote.refuser`, 16 imports, le plafond de
     * l'hôte (hote\Hote.java, IMPORTS). Au-delà, B002.
     */
    public static final int MAX_TABLES_LUES = 15;

    /** Nombre maximal de conditions différentes dans une règle (et dans les règles réunies d'une opération) : 2 puissance 16 cas à essayer. */
    public static final int MAX_ATOMES = 16;

    public static final long TAILLE_MAX_SORTIES = 20L * 1024 * 1024;

    /** Au-delà, B006 : le module ne serait pas chargé. */
    public static final long OCTETS_DU_CODE_WASM = 1024L * 1024;

    /**
     * Taille maximale du corps d'une fonction de `module.wasm`, variables comprises : 64 Kio, le plafond de l'hôte
     * (OCTETS_D_UN_CORPS). Aucune route ne l'approche sous les bornes ci-dessus (8 528 octets au plus, mesuré) : un
     * dépassement serait un bogue du générateur, qui s'arrête alors (erreur interne).
     */
    public static final long OCTETS_D_UN_CORPS_WASM = 64L * 1024;

    /**
     * Taille maximale de `manifeste.txt`, en octets : 1 Mio, le plafond de l'hôte (hote\Hote.java, OCTETS_DU_MANIFESTE ;
     * l'essai I02 de l'hôte compare les deux).
     */
    public static final long OCTETS_DU_MANIFESTE = 1024L * 1024;

    /** Plus longue chaîne permise de tables dont la règle de l'une consulte la suivante. */
    public static final int MAX_CHAINE_DE_LECTURES = 16;

    /**
     * Le plus de pas (langage.BudgetDePreuve) que les contrôles qui prouvent font pour un fichier, seul ou dans un lot :
     * au-delà, B008, et rien n'est produit. Un nombre fixe, jamais réglable, ni par une option, ni par une variable
     * d'environnement, ni par un fichier : la réponse ne dépend pas de la machine.
     */
    public static final long TRAVAIL_DE_PREUVE = 1_000_000L;

    /**
     * le temps total, en millisecondes, que l'hôte donne à un client pour prendre une réponse HTTP entière ; au-delà,
     * il rompt la connexion. Le compilateur ne s'en sert pas : l'hôte, qui ne dépend pas de lui, a la même valeur
     * (Hote.DELAI_D_ECRITURE, l'essai I02 compare les deux).
     */
    public static final long DELAI_D_ECRITURE_HTTP_MS = 2_000L;

    /** Mode lot : temps maximal accordé à la compilation d'un fichier, en millisecondes. */
    public static final long TEMPS_MAX_PAR_FICHIER_MS = 10_000L;

    /** Mode lot : nombre maximal de fichiers dans un lot. */
    public static final int MAX_FICHIERS_PAR_LOT = 10_000;

    /** Mode lot : profondeur maximale des sous-dossiers parcourus avec --recursif. */
    public static final int PROFONDEUR_MAX_DES_DOSSIERS = 32;
}
