package langage.diagnostic;

/** Les codes d'erreur. Ils sont stables : les tests et les fichiers d'exemple s'y réfèrent. */
public final class Codes {

    private Codes() {
    }

    // --- Lexical et lecture du fichier ---
    public static final String CARACTERE_INATTENDU = "L001";
    public static final String ENTIER_INVALIDE = "L002";
    public static final String IDENTIFIANT_TROP_LONG = "L003";
    public static final String UTF8_INVALIDE = "L004";
    public static final String SOURCE_TROP_GROS = "L005";
    public static final String FICHIER_ILLISIBLE = "L006";
    public static final String CARACTERE_INVISIBLE = "L007";

    // --- Syntaxe ---
    public static final String SYNTAXE = "P001";

    public static final String PAS_ENCORE_PRIS_EN_CHARGE = "X001";

    // --- Noms et types ---
    public static final String TYPE_INCONNU = "T001";
    public static final String NOM_EN_DOUBLE = "T002";
    public static final String CHAMP_EN_DOUBLE = "T003";
    public static final String REGLE_EN_DOUBLE = "T004";
    public static final String REF_TABLE_INCONNUE = "T005";
    public static final String CHAMP_INCONNU = "T006";
    public static final String REGLE_NON_BOOLEENNE = "T007";
    public static final String TYPES_INCOMPATIBLES = "T008";
    public static final String ME_SANS_TABLE_USER = "T009";
    public static final String BORNES_INVALIDES = "T010";
    public static final String CYCLE_D_ALIAS = "T011";
    public static final String EXTEND_TABLE_INCONNUE = "T012";
    public static final String CLE_ID = "T013";
    public static final String TYPE_MAL_EMPLOYE = "T014";
    public static final String CONDITION_CONSTANTE = "T015";
    public static final String NOM_REFUSE_PAR_POSTGRESQL = "T016";
    /** Dans le corps d'une route : un nom qui n'est pas un de ses paramètres. */
    public static final String NOM_INCONNU = "T017";
    /** Deux paramètres d'une route portent le même nom (à la casse près). */
    public static final String PARAMETRE_EN_DOUBLE = "T018";
    /** Deux routes ont la même méthode et le même chemin. */
    public static final String ROUTE_EN_DOUBLE = "T019";
    /** une création (`Table.create {...}`) ne donne pas un champ de la table (la clé à part). */
    public static final String CHAMP_MANQUANT = "T020";
    /**
     * le bloc `badge` est en double, nomme une autre table que `User`, un champ absent ou d'un autre type, une table
     * qui a d'autres champs, une durée ou un nombre d'essais hors des bornes ; ou une route est sous `/badge`.
     */
    public static final String BADGE_INVALIDE = "T021";
    /** Unisson : un `unique (...)` en double, vide, trop large, ou sur un champ qui ne s'y met pas. */
    public static final String UNICITE_INVALIDE = "T022";
    /** Unisson : `now` sur un champ qui ne peut pas porter l'heure, ou un champ `now` donné par une création. */
    public static final String DATE_INVALIDE = "T023";
    /** `handle` sur autre chose qu'un `Text` borné d'un caractère au moins, ou hors de tout `unique (...)`. */
    public static final String PSEUDO_INVALIDE = "T025";

    // --- Contrôles de sécurité ---
    public static final String S001_REGLE_MANQUANTE = "S001";
    public static final String S002_ACCES_TOUJOURS = "S002";
    public static final String S003_SECRET_COMPARE = "S003";
    public static final String S004_TEXTE_SANS_BORNE = "S004";
    public static final String S005_ME_SOUS_NEGATION = "S005";
    public static final String S006_CYCLE_DE_LECTURE = "S006";
    public static final String S007_EXISTS_SANS_LIEN = "S007";
    public static final String S008_EXISTS_SOUS_NEGATION = "S008";
    public static final String S009_CHAMP_D_AUTORITE = "S009";
    public static final String S010_PERSONNEL_OUVERT = "S010";
    /** Avertissement : `connected`, tout utilisateur connecté. */
    public static final String S011_TOUT_CONNECTE = "S011";
    /** Avertissement : lecture `connected` d'une table qui porte un champ `personal`. */
    public static final String S012_PERSONNEL_A_TOUT_CONNECTE = "S012";
    public static final String S013_AUTO_PROMOTION = "S013";
    /**
     * ERREUR : une route sans `connected` lit une table dont la règle de lecture exige l'utilisateur (`me` ou
     * `connected`, directement ou par une table consultée).
     */
    public static final String S014_REQUETE_SOUS_REGLE = "S014";
    /**
     * ERREUR : une route qui écrit (`Table.create {...}`, `Table.delete(p)`) sans `connected`. Aucune écriture sans
     * identité : émis par le Resolveur, avec la route, et non par une classe de securite\.
     */
    public static final String S015_ECRITURE_SANS_CONNECTED = "S015";
    /** ERREUR : une table rendue page par page, dont la règle de lecture ne se découpe pas en bras. */
    public static final String S016_LECTURE_SANS_BRAS = "S016";
    /**
     *  Unisson, ERREUR : une unicité dont le refus dirait qu'existe une ligne que l'utilisateur ne peut pas lire.
     */
    public static final String S017_UNICITE_BAVARDE = "S017";

    // --- Bornes du compilateur ---
    public static final String IMBRICATION_TROP_PROFONDE = "B001";
    public static final String TROP_D_ELEMENTS = "B002";
    public static final String CHAINE_D_ALIAS_TROP_LONGUE = "B003";
    public static final String TROP_D_ERREURS = "B004";
    public static final String REGLE_TROP_COMPLEXE = "B005";
    public static final String SORTIE_TROP_GROSSE = "B006";
    public static final String CHAINE_DE_LECTURES_TROP_LONGUE = "B007";
    /** les contrôles qui prouvent demanderaient plus de Limites.TRAVAIL_DE_PREUVE pas. */
    public static final String PREUVE_TROP_COUTEUSE = "B008";

    // --- Sorties et erreurs internes ---
    public static final String ECRITURE_SORTIE = "E001";
    /** Une option de la ligne de commande a une valeur refusée (nom de rôle). */
    public static final String OPTION_INVALIDE = "E002";
    public static final String ERREUR_INTERNE = "I001";
}
