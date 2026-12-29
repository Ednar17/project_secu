import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ne dépend que du JDK (java.sql) : le pilote de PostgreSQL (pgjdbc) n'est que dans le classpath du banc, jamais
 * dans celui du compilateur.
 *
 * Aucun texte SQL n'est assemblé à partir d'une donnée d'un appel : les textes de cette classe sont fixes
 * (constantes SQL_...), l'identité, le temps, le rôle applicatif et les noms des tables passent en paramètres liés
 * (?), et la requête d'une lecture est le texte du manifeste, que l'hôte a refait lui-même depuis la table et les
 * colonnes et comparé au chargement (Hote.requete).
 *
 * Ce que l'hôte attend de la base vient de schema.sql, dont le manifeste donne l'empreinte (vérifiée au chargement) : la
 * liste des tables du schéma (`nos_tables`) et celle de leurs politiques, nom et commande (`attendues`), que le bloc de
 * contrôle de la fin du schéma porte déjà (GenerateurSql). Voir attendu.
 *
 * Démarrage (brancher), dans une transaction en lecture seule, annulée à la fin, le premier refus l'emportant ; l'hôte
 * refuse de démarrer avec
 *  - une connexion absente, fermée, ou hors de la validation automatique (une transaction pourrait y être ouverte) ;
 *  - un schema.sql qui ne donne pas ces deux listes ;
 *  - un `search_path` de la session autre que CHEMIN, lu avant toute requête qui emploie un opérateur ;
 *  - un rôle courant (CURRENT_USER) ou de session (SESSION_USER) superutilisateur, ou qui a BYPASSRLS ;
 *  - un rôle courant différent de celui de la session (SET ROLE, fonction SECURITY DEFINER) ;
 *  - un encodage autre que UTF8 (serveur ou client) ; `row_security` autre que `on` ;
 *  - `app.user_id` déjà posé pour la session : seul l'hôte le pose, dans chaque transaction ;
 *  - le rôle applicatif du manifeste absent, ou dont le rôle de connexion n'a pas les droits (pg_has_role USAGE) ;
 *  - pour chaque table lue : absente du schéma public ; et pour chaque colonne lue : absente, d'un autre type que celui
 *    du manifeste, sans NOT NULL, illisible pour le rôle de connexion (une colonne Secret, par exemple) ; une table lue
 *    que schema.sql ne crée pas ;
 *  - puis le contrôle de chaque appel (SQL_CONTROLE, écart), sur toutes les tables du schéma : un niveau
 *    d'isolement autre que READ COMMITTED ; un rôle de connexion ou courant membre, directement ou non, d'un rôle
 *    superutilisateur ou BYPASSRLS (SET ROLE le donne) ; une table absente, ou dont le rôle de connexion est le
 *    propriétaire ou un membre du propriétaire (pg_has_role MEMBER : il pourrait retirer la règle), ou dont la
 *    sécurité par ligne n'est pas active et forcée ; des politiques qui ne sont pas exactement celles de
 *    schema.sql (nom et commande, une de plus ou de moins), ou dont l'une n'est pas PERMISSIVE, vise un autre rôle
 *    que le rôle applicatif, ou n'a pas les clauses USING et WITH CHECK de sa commande. Le texte de chaque
 *    politique (son arbre, pg_policy.polqual et polwithcheck) est gardé au démarrage, par son empreinte SHA-256 :
 *    il n'est pas comparé à schema.sql (l'hôte ne sait pas refaire l'arbre que PostgreSQL tire du texte), mais
 *    chaque appel le compare à celui du démarrage. Refusée, la connexion est rendue (rendre) : sa transaction
 *    annulée (celle de l'hôte, ou celle que qui la donne y avait laissée), la validation automatique remise, son
 *    délai du réseau remis ; le reste de la session n'est pas touché, l'hôte ne posant rien que LOCAL. Acceptée,
 *    la validation automatique est coupée : l'hôte ouvre et ferme lui-même ses transactions. Une connexion perdue
 *    ensuite n'est ni fermée ni remise en état : elle est à qui la donne.
 *
 * Un appel, sur le fil de l'appel, sous un seul budget de temps : l'heure limite `fin` = le début de l'appel plus
 * son temps maximal, donnée par l'hôte ; avant chaque instruction, l'hôte calcule le temps qui reste, refuse
 * l'appel sans rien envoyer s'il ne reste rien, sinon pose le délai du réseau à ce temps plus la moitié de la
 * grâce, et `statement_timeout` (LOCAL) à ce temps, pour l'instruction qui suit celle qui le pose. Les
 * instructions : SQL_LECTURE_SEULE, READ COMMITTED et lecture seule (commencer ; un refus rend la connexion
 * perdue) ; puis, à la lecture, SQL_ENTREE (`app.user_id` doit être vide), le contrôle (SQL_CONTROLE, comme au
 * démarrage, et les empreintes des politiques), SQL_POSER (`app.user_id` et `statement_timeout`, LOCAL), la
 * requête (au plus LIGNES_PAR_LECTURE + 1 lignes demandées, plus de LIGNES_PAR_LECTURE refusé, rien n'est tronqué ;
 * chaque valeur contrôlée contre le manifeste, un texte mesuré en octets avant d'être décodé), SQL_TEMPS, et le
 * contrôle encore, qui vérifie aussi que `app.user_id` est toujours la valeur posée (la lecture était dans la même
 * transaction) ; enfin ROLLBACK, toujours : la transaction ne fait que lire, rien n'est à garder. Un contrôle qui
 * ne passe plus refuse l'appel, et la connexion n'est plus employée (perdue) : brancher une connexion neuve refait
 * tous les contrôles du démarrage, et prend l'état de la base de ce moment comme référence (une politique changée,
 * vue par un appel, ne l'est plus après la reconnexion). La connexion en validation automatique est refusée au
 * début de l'appel et au début de la lecture. Une erreur de la base, ou une exception inattendue du pilote,
 * devient un Refus au message fixe, sans rien de la base (ni texte du serveur, ni pile, ni SQLSTATE : celui-ci est
 * gardé à part pour le banc, dernierEtat) ; une Error du pilote rend la connexion perdue, puis suit son chemin ;
 * une connexion coupée n'est plus employée : l'hôte ne se reconnecte pas à une connexion donnée (brancher) ; celle
 * qu'il a ouverte lui-même (ouvrir), il la rouvre au début de l'appel suivant, après une panne seulement (la cause
 * de la perte est gardée : COUPURE, ECART, INATTENDU, ABANDON). Pour une route sans `connected`, le contrôle
 * d'après la lecture compare `app.user_id` à la chaîne vide, qu'il vaut aussi hors de la transaction de l'appel :
 * il n'y prouve pas que la lecture était dans cette transaction.
 *
 * Ce que le budget borne, et ce qu'il ne borne pas. `statement_timeout` arrête, côté serveur, une instruction qui attend
 * (un verrou, par exemple) au temps qui reste, à la durée près de l'instruction courte qui l'a posé. Le délai du réseau
 * borne chaque attente de lecture sur la socket (setNetworkTimeout, SO_TIMEOUT), pas la durée d'une réponse entière :
 * une base qui répondrait octet par octet, lentement, n'est bornée que par l'hôte, qui devient malade (échec fermé). Les
 * deux premières instructions (SQL_LECTURE_SEULE, SQL_ENTREE) n'ont que le délai du réseau : elles ne prennent aucun
 * verrou.
 *
 * Ce que les contrôles ne peuvent pas garantir face à qui administre la base (il peut toujours tout) : un
 * changement fait puis défait entre deux contrôles d'un même appel ; un changement de ce qu'aucun contrôle ne lit
 * (le texte des fonctions qu'appellent les politiques, current_setting compris, et toute autre table que celles du
 * schéma) ; une base qui ment (un serveur modifié). Les attributs des rôles et leurs appartenances ne prennent pas
 * ce verrou. La mesure d'un texte en octets vient après que le pilote a chargé la réponse entière : une réponse
 * plus grande que le tas rend l'hôte malade (échec fermé).
 *
 * Une route qui écrit a sa ligne `ecriture` : une requête d'une ligne, l'INSERT de toutes les colonnes de la table
 * (la clé tirée au hasard par l'hôte, les colonnes `me` liées par l'hôte à l'identité de l'appel), ou le DELETE
 * d'une ligne par sa clé, que l'hôte refait lui-même et compare au chargement (Hote.requeteDEcriture), et dont
 * toutes les valeurs passent en paramètres liés. Au démarrage, en plus des contrôles d'une lecture : chaque table
 * écrite existe, et est une table du schéma compilé ; pour une création, chaque colonne de la requête a le type du
 * manifeste, NOT NULL, et le droit INSERT du rôle de connexion ; pour une suppression, le droit DELETE sur la
 * table et celui de lire la clé. Une création touche exactement une ligne ; une suppression une au plus, et aucune :
 * `introuvable` (la ligne est absente, ou la règle l'interdit : l'hôte ne dit pas laquelle, question 3 de la
 * page d'exemple). La base refuse une création (42501 : une règle ; 23... : une contrainte du schéma) ou une
 * suppression (23001 : une ligne y renvoie, ON DELETE RESTRICT, joué par W13) : `interdit`, d'un seul message
 * fixe, pour toute la classe 23. Rien n'est validé dans ecrire : la transaction se ferme après l'appel, sur le fil
 * de l'hôte, par valider (COMMIT) si et seulement si l'appel a rendu la clé écrite, sinon par finir (ROLLBACK). Un
 * COMMIT resté sans réponse (la connexion coupée) laisse l'issue inconnue : la base a pu valider ; le refus le dit
 * (INCONNUE), la connexion n'est plus employée, et rien n'est rejoué. De même pour toute erreur au COMMIT qui
 * n'est pas un refus que seul le serveur lève (refusDuServeur, INCONNUE_ERREUR) ; « rien n'est écrit » n'est dit
 * que pour ces refus-là (classe 23, classe 40 sauf 40003, 57014).
 */
final class Base {

    static final class Refus extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final String genre;

        Refus(String genre, String message) {
            // Sans pile : le refus ne porte que son message, rien de l'intérieur de l'hôte ni du pilote.
            super(message, null, false, false);
            this.genre = genre;
        }
    }

    /** Le message d'une base qui ne répond plus (connexion coupée) : fixe, sans rien de la base ni du pilote. */
    static final String PANNE = "la base ne repond plus : appel refuse, transaction abandonnee ; la connexion n'est plus"
            + " employee ; l'hote ne se reconnecte pas a une connexion donnee, il rouvre la sienne au prochain appel apres"
            + " une panne seulement";

    /** Le message d'une exception inattendue (RuntimeException) du pilote pendant un appel : fixe. */
    static final String PILOTE = "exception inattendue du pilote (ou de l'hote) pendant la lecture de la base : appel"
            + " refuse, transaction abandonnee ; la connexion n'est plus employee";
    /** Le même, pendant un appel qui écrit. */
    static final String PILOTE_ECRITURE = "exception inattendue du pilote (ou de l'hote) pendant l'ecriture de la base :"
            + " appel refuse, transaction abandonnee, rien n'est ecrit ; la connexion n'est plus employee";

    /** la base refuse une écriture, par une règle d'accès ou une contrainte du schéma ; fixe, sans valeur. */
    static final String INTERDIT = "la base refuse l'ecriture : une regle d'acces ou une contrainte du schema l'interdit ;"
            + " appel refuse, transaction annulee, rien n'est ecrit";
    /**
     *  une suppression, ou une modification, ne touche aucune ligne ; fixe : absente et interdite ne se distinguent
     *  pas.
     */
    static final String INTROUVABLE = "aucune ligne de cette cle que l'utilisateur puisse supprimer ou modifier (absente, ou que la"
            + " regle ne lui laisse pas : l'hote ne dit pas laquelle) ; appel refuse, transaction annulee";
    /** un COMMIT resté sans réponse ; l'issue est inconnue, et l'hôte ne rejoue rien. */
    static final String INCONNUE = "la base ne repond plus pendant la validation (COMMIT) de l'ecriture : son issue est"
            + " inconnue, la base a pu la valider ; l'hote ne la rejoue pas, et la connexion n'est plus employee";
    /**
     * le COMMIT rend une erreur que le pilote a pu lever lui-même après l'avoir envoyé (pas un refus que seul le
     * serveur lève) ; l'issue est inconnue, et l'hôte ne rejoue rien.
     */
    static final String INCONNUE_ERREUR = "la validation (COMMIT) de l'ecriture rend une erreur qui ne dit pas que la base"
            + " l'a refusee : son issue est inconnue, la base a pu la valider ; l'hote ne la rejoue pas, et la connexion"
            + " n'est plus employee";
    /**
     * la transaction que le COMMIT fermerait n'est pas celle qui a écrit, ou une instruction y a échoué : PostgreSQL
     * l'annulerait en répondant ROLLBACK, sans erreur, et le pilote le tairait.
     */
    static final String TRANSACTION_EN_ECHEC = "la transaction de l'ecriture est en echec, ou n'est plus celle qui a ecrit :"
            + " l'hote n'envoie pas de COMMIT (la base annulerait sans le dire) ; appel refuse, rien n'est ecrit";

    /**
     * Ce que schema.sql attend de la base : ses tables, dans le schéma public, dans l'ordre du schéma ; et, pour chacune,
     * ses politiques, `nom|commande` (r, a, w ou d, comme pg_policy.polcmd).
     */
    record Attendu(List<String> tables, Map<String, Set<String>> politiques) {
    }

    // ------------------------------------------------------------------ les textes SQL, tous fixes

    /** Le rôle de la connexion et l'état de sa session, en une requête. */
    static final String SQL_DU_ROLE = "SELECT CURRENT_USER::pg_catalog.text, SESSION_USER::pg_catalog.text,"
            + " c.rolsuper, c.rolbypassrls, s.rolsuper, s.rolbypassrls, pg_catalog.pg_backend_pid(),"
            + " pg_catalog.current_setting('server_encoding'), pg_catalog.current_setting('client_encoding'),"
            + " pg_catalog.current_setting('row_security'), pg_catalog.current_setting('app.user_id', true)"
            + " FROM pg_catalog.pg_roles AS c, pg_catalog.pg_roles AS s"
            + " WHERE c.rolname = CURRENT_USER AND s.rolname = SESSION_USER";

    /** Le rôle applicatif du manifeste : existe-t-il, et le rôle de connexion a-t-il ses droits (héritage compris) ? */
    static final String SQL_DU_ROLE_APPLICATIF = "SELECT pg_catalog.pg_has_role(CURRENT_USER, r.oid, 'USAGE')"
            + " FROM pg_catalog.pg_roles AS r WHERE r.rolname::pg_catalog.text = ?";

    /** Une table lue existe-t-elle dans le schéma public ? (Son propriétaire et sa sécurité : SQL_CONTROLE.) */
    static final String SQL_DE_LA_TABLE = "SELECT 1"
            + " FROM pg_catalog.pg_class AS c JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace"
            + " WHERE n.nspname = 'public' AND c.relname::pg_catalog.text = ? AND c.relkind = 'r'";

    /** Une colonne lue : son type, NOT NULL, et le droit de la lire pour le rôle de connexion. */
    static final String SQL_DE_LA_COLONNE = "SELECT pg_catalog.format_type(a.atttypid, a.atttypmod), a.attnotnull,"
            + " pg_catalog.has_column_privilege(CURRENT_USER, c.oid, a.attnum, 'SELECT')"
            + " FROM pg_catalog.pg_class AS c JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace"
            + " JOIN pg_catalog.pg_attribute AS a ON a.attrelid = c.oid"
            + " WHERE n.nspname = 'public' AND c.relname::pg_catalog.text = ? AND c.relkind = 'r'"
            + " AND a.attname::pg_catalog.text = ? AND a.attnum > 0 AND NOT a.attisdropped";

    /**
     * La première instruction de chaque transaction de l'hôte : READ COMMITTED et lecture seule, quel que soit le
     * réglage de la connexion. En READ COMMITTED, chaque instruction prend une photo neuve : le contrôle d'après la
     * lecture voit ce que la lecture a suivi (en REPEATABLE READ ou SERIALIZABLE, les deux contrôles verraient la
     * photo du début de la transaction, la sécurité par ligne l'état validé). PostgreSQL refuse de CHANGER le niveau
     * d'isolement après la première requête d'une transaction (SQLSTATE 25001) : une transaction laissée ouverte à un
     * autre niveau, sa photo prise, est refusée dès cette instruction ; laissée ouverte en READ COMMITTED, elle passe,
     * mais chaque instruction y prend une photo neuve. Le contrôle relit le niveau en vigueur (la ligne `s`).
     */
    static final String SQL_LECTURE_SEULE = "SET TRANSACTION ISOLATION LEVEL READ COMMITTED, READ ONLY";

    /**
     * la première instruction de la transaction d'un appel qui écrit (commencerUneEcriture) : READ COMMITTED, comme
     * une lecture, en lecture et écriture. Une lecture garde SQL_LECTURE_SEULE : elle n'écrit jamais.
     */
    static final String SQL_ECRITURE = "SET TRANSACTION ISOLATION LEVEL READ COMMITTED, READ WRITE";

    /** une colonne écrite par une création : son type, NOT NULL, et le droit de l'insérer (INSERT). */
    static final String SQL_DE_LA_COLONNE_ECRITE = "SELECT pg_catalog.format_type(a.atttypid, a.atttypmod),"
            + " a.attnotnull, pg_catalog.has_column_privilege(CURRENT_USER, c.oid, a.attnum, 'INSERT')"
            + " FROM pg_catalog.pg_class AS c JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace"
            + " JOIN pg_catalog.pg_attribute AS a ON a.attrelid = c.oid"
            + " WHERE n.nspname = 'public' AND c.relname::pg_catalog.text = ? AND c.relkind = 'r'"
            + " AND a.attname::pg_catalog.text = ? AND a.attnum > 0 AND NOT a.attisdropped";

    /** une colonne qu'une modification change : son type, NOT NULL, et le droit de la changer (UPDATE). */
    static final String SQL_DE_LA_COLONNE_MODIFIEE = "SELECT pg_catalog.format_type(a.atttypid, a.atttypmod),"
            + " a.attnotnull, pg_catalog.has_column_privilege(CURRENT_USER, c.oid, a.attnum, 'UPDATE')"
            + " FROM pg_catalog.pg_class AS c JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace"
            + " JOIN pg_catalog.pg_attribute AS a ON a.attrelid = c.oid"
            + " WHERE n.nspname = 'public' AND c.relname::pg_catalog.text = ? AND c.relkind = 'r'"
            + " AND a.attname::pg_catalog.text = ? AND a.attnum > 0 AND NOT a.attisdropped";

    /** le droit de supprimer dans une table (DELETE), pour le rôle de connexion. */
    static final String SQL_DE_LA_SUPPRESSION = "SELECT pg_catalog.has_table_privilege(CURRENT_USER, c.oid, 'DELETE')"
            + " FROM pg_catalog.pg_class AS c JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace"
            + " WHERE n.nspname = 'public' AND c.relname::pg_catalog.text = ? AND c.relkind = 'r'";

    /**
     * Le `search_path` que la session doit avoir, exactement : posé à l'ouverture de la session par l'option
     * OPTION_DU_CHEMIN, jamais par l'hôte dans une transaction ; relu par SQL_ENTREE et par la ligne `s` du contrôle.
     */
    static final String CHEMIN = "pg_catalog,pg_temp";
    /** L'option du paquet de démarrage qui pose CHEMIN pour toute la session (la propriété `options` de pgjdbc). */
    static final String OPTION_DU_CHEMIN = "-c search_path=" + CHEMIN;

    /**
     * La deuxième : le temps qui reste, LOCAL ; `app.user_id` au début de la transaction, qui doit être vide (ou
     * jamais posé) ; et le `search_path` de la session, relu : contrôlé, pas posé), que l'hôte compare à CHEMIN avant
     * d'envoyer la moindre requête qui emploie un opérateur. Rien que des appels de fonctions qualifiées.
     */
    static final String SQL_ENTREE = "SELECT pg_catalog.set_config('statement_timeout', ?, true),"
            + " pg_catalog.current_setting('app.user_id', true), pg_catalog.current_setting('search_path')";

    static final String SQL_POSER = "SELECT pg_catalog.set_config('app.user_id', ?, true),"
            + " pg_catalog.set_config('statement_timeout', ?, true)";

    /**
     * SQL_POSER pour la lecture d'une page : la base refait le plan pour l'utilisateur et la clé de cet appel. Sans
     * cela, le plan choisi pour un utilisateur qui voit tout (parcourir la clé jusqu'à une page pleine) resterait dans
     * la connexion et servirait à un autre qui ne voit rien, pour qui il lit toute la table. LOCAL aussi ; les
     * contrôles d'après la lecture reprennent le réglage ordinaire (SQL_TEMPS_D_UNE_PAGE). Une écriture aussi (CT03) :
     * SQL_TEMPS_APRES_UNE_ECRITURE.
     */
    static final String SQL_POSER_UNE_PAGE = "SELECT pg_catalog.set_config('app.user_id', ?, true),"
            + " pg_catalog.set_config('statement_timeout', ?, true),"
            + " pg_catalog.set_config('plan_cache_mode', 'force_custom_plan', true)";

    /** SQL_TEMPS après la lecture d'une page. */
    static final String SQL_TEMPS_D_UNE_PAGE = "SELECT pg_catalog.set_config('statement_timeout', ?, true),"
            + " pg_catalog.set_config('plan_cache_mode', 'auto', true)";

    /**
     * SQL_POSER_UNE_PAGE pour une lecture filtrée, qui interdit en plus, LOCAL, le tri et le parcours de la table.
     * Seul l'index (champ, clé) rend alors les lignes dans l'ordre : sinon, avec des statistiques en retard, la base
     * passe par l'index d'un `unique` qui commence par ce champ, lit toutes les lignes du filtre et les trie (UB15).
     * SQL_TEMPS_D_UN_FILTRE remet ces réglages à leur valeur ordinaire, avant les contrôles d'après la lecture.
     */
    static final String SQL_POSER_UN_FILTRE = "SELECT pg_catalog.set_config('app.user_id', ?, true),"
            + " pg_catalog.set_config('statement_timeout', ?, true),"
            + " pg_catalog.set_config('plan_cache_mode', 'force_custom_plan', true),"
            + " pg_catalog.set_config('enable_sort', 'off', true),"
            + " pg_catalog.set_config('enable_incremental_sort', 'off', true),"
            + " pg_catalog.set_config('enable_bitmapscan', 'off', true),"
            + " pg_catalog.set_config('enable_seqscan', 'off', true)";

    /** SQL_TEMPS après une lecture filtrée. */
    static final String SQL_TEMPS_D_UN_FILTRE = "SELECT pg_catalog.set_config('statement_timeout', ?, true),"
            + " pg_catalog.set_config('plan_cache_mode', 'auto', true),"
            + " pg_catalog.set_config('enable_sort', 'on', true),"
            + " pg_catalog.set_config('enable_incremental_sort', 'on', true),"
            + " pg_catalog.set_config('enable_bitmapscan', 'on', true),"
            + " pg_catalog.set_config('enable_seqscan', 'on', true)";

    /** la clé que la première page lie à ses bras (`>=`) : la plus petite de toutes. */
    private static final UUID LA_PLUS_PETITE_CLE = new UUID(0, 0);

    /**
     * Tout serveur le tient PARTAGÉ tant que sa connexion vit ; un serveur sans --plusieurs-serveurs doit d'abord
     * l'obtenir SEUL : il refuse donc à côté de n'importe quel autre. Jamais d'attente : `try`.
     */
    static final String SQL_VERROU_SEUL = "SELECT pg_catalog.pg_try_advisory_lock(7809641727362690401)";
    static final String SQL_VERROU_PARTAGE = "SELECT pg_catalog.pg_try_advisory_lock_shared(7809641727362690401)";
    static final String SQL_VERROU_RENDU = "SELECT pg_catalog.pg_advisory_unlock(7809641727362690401)";
    /** vrai si aucune session hors de cette liste de pid ne tient le verrou de cette base. */
    static final String SQL_VERROU_A_NOUS = "SELECT NOT EXISTS (SELECT 1 FROM pg_catalog.pg_locks AS v"
            + " JOIN pg_catalog.pg_database AS d ON d.oid = v.database WHERE d.datname = pg_catalog.current_database()"
            + " AND v.locktype = 'advisory' AND v.objsubid = 1 AND v.granted"
            + " AND (v.classid::pg_catalog.int8 << 32) + v.objid::pg_catalog.int8 = 7809641727362690401"
            + " AND v.pid::pg_catalog.text <> ALL (pg_catalog.string_to_array(?, ',')))";
    /** Le temps laissé à la session d'un serveur qui vient de s'arrêter pour rendre le verrou, en millisecondes. */
    static final long ATTENTE_DU_VERROU = 1_000;

    /** Le temps qui reste, LOCAL, avant le contrôle d'après la lecture. */
    static final String SQL_TEMPS = "SELECT pg_catalog.set_config('statement_timeout', ?, true)";

    /**
     * après la requête d'une écriture, le temps qui reste (statement_timeout, comme SQL_TEMPS) et, LOCAL aussi,
     * idle_in_transaction_session_timeout : ce temps, plus la grâce, plus MARGE_DE_LA_TRANSACTION. Le module tourne
     * encore après l'import, la session attend « idle in transaction », verrous de la ligne écrite tenus ; si ni le
     * COMMIT ni le ROLLBACK n'arrivent à temps (un hôte bloqué), la base ferme elle-même la session (FATAL 25P03) : la
     * transaction est annulée, les verrous levés. LOCAL : rien ne survit à la transaction.
     */
    static final String SQL_TEMPS_D_UNE_ECRITURE = "SELECT pg_catalog.set_config('statement_timeout', ?, true),"
            + " pg_catalog.set_config('idle_in_transaction_session_timeout', ?, true),"
            + " pg_catalog.pg_current_xact_id_if_assigned()::pg_catalog.text,"
            + " pg_catalog.date_part('epoch', pg_catalog.pg_stat_get_bgwriter_stat_reset_time())::pg_catalog.text";

    /**
     * SQL_TEMPS_D_UNE_ECRITURE après la requête : les contrôles reprennent aussi le réglage ordinaire des plans.
     * `enable_seqscan` : pour SQL_POSER_LE_COURRIEL.
     */
    static final String SQL_TEMPS_APRES_UNE_ECRITURE = "SELECT pg_catalog.set_config('statement_timeout', ?, true),"
            + " pg_catalog.set_config('idle_in_transaction_session_timeout', ?, true),"
            + " pg_catalog.pg_current_xact_id_if_assigned()::pg_catalog.text,"
            + " pg_catalog.date_part('epoch', pg_catalog.pg_stat_get_bgwriter_stat_reset_time())::pg_catalog.text,"
            + " pg_catalog.set_config('plan_cache_mode', 'auto', true),"
            + " pg_catalog.set_config('enable_seqscan', 'on', true)";

    /**
     * juste avant le COMMIT, le numéro de la transaction ouverte : une transaction en échec refuse cette requête
     * (25P02), une transaction fermée ou une autre rend un autre numéro, ou NULL.
     */
    static final String SQL_DE_LA_TRANSACTION = "SELECT pg_catalog.pg_current_xact_id_if_assigned()::pg_catalog.text";

    /**
     * PostgreSQL le garde quoi qu'il soit arrivé à la connexion qui a écrit.
     *
     * sauf un arrêt brutal de la base. Un numéro donné, mais dont rien n'était encore sur le disque, est donné une
     * seconde fois après : « committed » parlerait alors de l'écriture d'un autre. La seconde colonne le voit :
     * l'heure où les statistiques de PostgreSQL ont été remises à zéro, ce qu'il fait lui-même après tout arrêt
     * brutal, jamais après un arrêt propre ; SQL_TEMPS_D_UNE_ECRITURE a lu la même pendant l'écriture. Un
     * administrateur qui les remet à zéro à la main laisse un doute de plus, jamais une fausse réponse.
     */
    static final String SQL_D_UNE_ISSUE = "SELECT pg_catalog.pg_xact_status(?::pg_catalog.xid8),"
            + " pg_catalog.date_part('epoch', pg_catalog.pg_stat_get_bgwriter_stat_reset_time())::pg_catalog.text";
    /** Le temps donné à cette question, en ms, au plus : elle passe devant l'appel qui a rouvert la connexion. */
    static final long TEMPS_DE_LA_QUESTION = 1000;

    /**
     * ce que la base attend au-delà du temps qui reste et de la grâce avant de fermer une session restée dans la
     * transaction d'une écriture : le COMMIT d'un appel qui a rendu sa clé à temps part bien avant.
     */
    static final long MARGE_DE_LA_TRANSACTION = 1000;

    /**
     * Le contrôle, au démarrage et deux fois par appel : paramètres, le rôle applicatif et les tables du schéma (`|`
     * entre elles). Aucune fonction qui verrouille (pg_get_expr le ferait) : le contrôle n'attend aucun verrou sur les
     * tables.
     */
    static final String SQL_CONTROLE = "WITH x AS (SELECT ?::pg_catalog.text AS app,"
            + " pg_catalog.string_to_array(?::pg_catalog.text, '|') AS noms, ?::pg_catalog.text AS autre),"
            + " t AS (SELECT c.oid, c.relname::pg_catalog.text AS nom, c.relkind, c.relowner, c.relrowsecurity,"
            + " c.relforcerowsecurity FROM pg_catalog.pg_class AS c JOIN pg_catalog.pg_namespace AS n"
            + " ON n.oid = c.relnamespace CROSS JOIN x"
            + " WHERE n.nspname = 'public' AND c.relname::pg_catalog.text = ANY (x.noms))"
            + " SELECT 's'::pg_catalog.text, CURRENT_USER::pg_catalog.text, SESSION_USER::pg_catalog.text,"
            + " (SELECT pg_catalog.count(*) FROM pg_catalog.pg_roles AS r WHERE (r.rolsuper OR r.rolbypassrls)"
            + " AND (pg_catalog.pg_has_role(SESSION_USER, r.oid, 'MEMBER')"
            + " OR pg_catalog.pg_has_role(CURRENT_USER, r.oid, 'MEMBER')))::pg_catalog.text,"
            + " (SELECT pg_catalog.bool_or(pg_catalog.pg_has_role(CURRENT_USER, r.oid, 'USAGE'))"
            + " FROM pg_catalog.pg_roles AS r CROSS JOIN x WHERE r.rolname::pg_catalog.text = x.app)::pg_catalog.text,"
            + " pg_catalog.current_setting('row_security'), pg_catalog.current_setting('app.user_id', true),"
            + " pg_catalog.current_setting('transaction_isolation'), pg_catalog.current_setting('search_path'),"
            + " ((SELECT pg_catalog.count(*) FROM pg_catalog.pg_trigger AS g JOIN t ON t.oid = g.tgrelid"
            + " WHERE NOT g.tgisinternal) + (SELECT pg_catalog.count(*) FROM pg_catalog.pg_rewrite AS w"
            + " JOIN t ON t.oid = w.ev_class))::pg_catalog.text,"
            + " ((SELECT pg_catalog.count(*) FROM pg_catalog.pg_constraint AS k WHERE k.contype = 'f'"
            + " AND (k.conrelid IN (SELECT t.oid FROM t) OR k.confrelid IN (SELECT t.oid FROM t))"
            + " AND (k.confdeltype NOT IN ('r', 'a') OR k.confupdtype NOT IN ('r', 'a')))"
            + " + (SELECT pg_catalog.count(*) FROM pg_catalog.pg_inherits AS h"
            + " WHERE h.inhrelid IN (SELECT t.oid FROM t) OR h.inhparent IN (SELECT t.oid FROM t)))::pg_catalog.text,"
            + " (SELECT pg_catalog.bool_or(pg_catalog.pg_has_role(SESSION_USER, r.oid, 'MEMBER')"
            + " OR pg_catalog.pg_has_role(CURRENT_USER, r.oid, 'MEMBER')) FROM pg_catalog.pg_roles AS r CROSS JOIN x"
            + " WHERE r.rolname::pg_catalog.text = x.autre)::pg_catalog.text,"
            + " pg_catalog.current_setting('app.courriel', true),"
            + " (SELECT pg_catalog.current_setting('log_statement') || '|'"
            + " || pg_catalog.current_setting('log_min_duration_statement') || '|'"
            + " || pg_catalog.current_setting('log_min_duration_sample') || '|'"
            + " || pg_catalog.current_setting('log_transaction_sample_rate') || '|'"
            + " || pg_catalog.current_setting('log_parameter_max_length_on_error') || '|'"
            + " || pg_catalog.current_setting('debug_print_parse') || '|'"
            + " || pg_catalog.current_setting('debug_print_rewritten') || '|'"
            + " || pg_catalog.current_setting('debug_print_plan') || '|'"
            + " || COALESCE(pg_catalog.current_setting('auto_explain.log_min_duration', true), '') FROM x WHERE x.autre <> '')"
            + " UNION ALL SELECT 't', t.nom, t.relkind::pg_catalog.text,"
            + " (pg_catalog.pg_has_role(SESSION_USER, t.relowner, 'MEMBER')"
            + " OR pg_catalog.pg_has_role(CURRENT_USER, t.relowner, 'MEMBER'))::pg_catalog.text,"
            + " t.relrowsecurity::pg_catalog.text, t.relforcerowsecurity::pg_catalog.text, NULL, NULL, NULL, NULL, NULL,"
            + " NULL, NULL, NULL"
            + " FROM t"
            + " UNION ALL SELECT 'p', t.nom || '|' || p.polname::pg_catalog.text || '|' || p.polcmd::pg_catalog.text,"
            + " p.polpermissive::pg_catalog.text, (p.polroles = ARRAY(SELECT r.oid FROM pg_catalog.pg_roles AS r"
            + " CROSS JOIN x WHERE r.rolname::pg_catalog.text = x.app))::pg_catalog.text,"
            + " (p.polqual IS NOT NULL)::pg_catalog.text, (p.polwithcheck IS NOT NULL)::pg_catalog.text,"
            + " pg_catalog.encode(pg_catalog.sha256(pg_catalog.convert_to(COALESCE(p.polqual::pg_catalog.text, ''),"
            + " 'UTF8')), 'hex') || '/' || pg_catalog.encode(pg_catalog.sha256(pg_catalog.convert_to("
            + "COALESCE(p.polwithcheck::pg_catalog.text, ''), 'UTF8')), 'hex'),"
            + " (p.polroles = ARRAY(SELECT r.oid FROM pg_catalog.pg_roles AS r CROSS JOIN x"
            + " WHERE r.rolname::pg_catalog.text = x.autre))::pg_catalog.text, NULL, NULL, NULL, NULL, NULL, NULL"
            + " FROM pg_catalog.pg_policy AS p JOIN t ON t.oid = p.polrelid"
            + " ORDER BY 1, 2";


    /**
     * La table du badge et sa politique, `nom|commande`, telles que schema.sql les crée (GenerateurSql.POLITIQUE_DU_BADGE) :
     * la seule politique qui vise le rôle du badge ; toutes les autres visent le rôle applicatif seul.
     */
    static final String TABLE_DU_BADGE = "User";
    static final String POLITIQUE_DU_BADGE = "badge$1|r";
    /**
     * les trois politiques du rôle du badge, `nom|commande` : la lecture (badge$1), la création d'un compte (badge$2,
     * WITH CHECK) et le réhachage (badge$3, USING et WITH CHECK), toutes sur la condition de l'adresse posée par
     * l'hôte ; toutes les autres visent le rôle applicatif seul.
     */
    static final Set<String> POLITIQUES_DU_BADGE = Set.of(POLITIQUE_DU_BADGE, "badge$2|a", "badge$3|w");
    /**
     * Une empreinte (création, réhachage) et une adresse (recherche) passent en valeurs liées. Un contrôle au mieux :
     * un superutilisateur de la base lit de toute façon les empreintes, et le journal du pilote JDBC (côté client)
     * n'est pas vu ici.
     */
    static final String JOURNAL_MUET = "none|-1|-1|0|0|off|off|off|";

    /**
     * L'adresse cherchée et le temps qui reste, LOCAL à la transaction (true) ; l'adresse relue. Le parcours de la table est
     * interdit : la recherche n'a aucun paramètre (la politique du badge lit app.courriel), la base garde donc toujours son plan ;
     * choisi quand il y a trois comptes, il parcourrait la table quand il y en a mille (CT03).
     */
    static final String SQL_POSER_LE_COURRIEL = "SELECT pg_catalog.set_config('app.courriel', ?, true),"
            + " pg_catalog.set_config('statement_timeout', ?, true),"
            + " pg_catalog.set_config('plan_cache_mode', 'force_custom_plan', true),"
            + " pg_catalog.set_config('enable_seqscan', 'off', true)";

    /**
     * Les droits effectifs du rôle de connexion sur les tables du schéma (`|` entre elles), par lui-même, par PUBLIC
     * ou par un rôle dont il est membre : un droit de colonne (SELECT, INSERT, UPDATE, REFERENCES) par ligne,
     * `table.colonne:DROIT`, puis un droit de table (SELECT, INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER),
     * `table:DROIT`. Sur la connexion applicative avec un badge : aucun droit sur le secret, ni INSERT ni UPDATE sur
     * l'identifiant, ni INSERT sur la clé, ni SELECT, INSERT ou UPDATE sur la table entière.
     */
    static final String SQL_DES_DROITS_DU_BADGE = "WITH x AS (SELECT pg_catalog.string_to_array(?::pg_catalog.text, '|')"
            + " AS noms), t AS (SELECT c.oid, c.relname::pg_catalog.text AS nom FROM pg_catalog.pg_class AS c"
            + " JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace CROSS JOIN x"
            + " WHERE n.nspname = 'public' AND c.relname::pg_catalog.text = ANY (x.noms))"
            + " SELECT t.nom || '.' || a.attname::pg_catalog.text || ':' || d.droit FROM t"
            + " JOIN pg_catalog.pg_attribute AS a ON a.attrelid = t.oid AND a.attnum > 0 AND NOT a.attisdropped"
            + " CROSS JOIN (VALUES ('SELECT'), ('INSERT'), ('UPDATE'), ('REFERENCES')) AS d (droit)"
            + " WHERE pg_catalog.has_column_privilege(CURRENT_USER, t.oid, a.attnum, d.droit)"
            + " UNION ALL SELECT t.nom || ':' || d.droit FROM t CROSS JOIN (VALUES ('SELECT'), ('INSERT'), ('UPDATE'),"
            + " ('DELETE'), ('TRUNCATE'), ('REFERENCES'), ('TRIGGER')) AS d (droit)"
            + " WHERE pg_catalog.has_table_privilege(CURRENT_USER, t.oid, d.droit)";

    /**
     * Le texte d'une politique du badge, refait par la base (pg_get_expr : au démarrage seulement, il prend un verrou
     * sur la table), comparé à celui que l'hôte attend, fait par la base depuis le nom de la colonne de l'identifiant
     * (quote_ident) : deux colonnes, l'une pour USING, l'autre pour WITH CHECK, vraies s'ils sont égaux, NULL si la
     * clause manque (badge$1 n'a que USING, badge$2 que WITH CHECK, badge$3 les deux). Ses rôles, sa commande et
     * PERMISSIVE sont contrôlés par SQL_CONTROLE ; son empreinte, à chaque appel. Troisième colonne : l'empreinte de
     * l'arbre dont ce texte est tiré, dans la même ligne, donc de la même photo, avec l'expression de SQL_CONTROLE ;
     * brancher refuse si ce n'est pas celle qu'il garde. Paramètres : la colonne, la table, la politique.
     */
    static final String SQL_DE_LA_POLITIQUE_DU_BADGE = "SELECT pg_catalog.pg_get_expr(p.polqual, p.polrelid)"
            + " OPERATOR(pg_catalog.=) e.texte, pg_catalog.pg_get_expr(p.polwithcheck, p.polrelid)"
            + " OPERATOR(pg_catalog.=) e.texte,"
            + " pg_catalog.encode(pg_catalog.sha256(pg_catalog.convert_to(COALESCE(p.polqual::pg_catalog.text, ''),"
            + " 'UTF8')), 'hex') || '/' || pg_catalog.encode(pg_catalog.sha256(pg_catalog.convert_to("
            + "COALESCE(p.polwithcheck::pg_catalog.text, ''), 'UTF8')), 'hex')"
            + " FROM pg_catalog.pg_policy AS p JOIN pg_catalog.pg_class AS c ON c.oid = p.polrelid"
            + " JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace"
            + " CROSS JOIN (SELECT '(' OPERATOR(pg_catalog.||) pg_catalog.quote_ident(?::pg_catalog.text)"
            + " OPERATOR(pg_catalog.||) ' = NULLIF(current_setting(''app.courriel''::text, true), ''''::text))'"
            + " AS texte) AS e"
            + " WHERE n.nspname = 'public' AND c.relname::pg_catalog.text = ? AND p.polname::pg_catalog.text = ?";

    /** L'identifiant est UNIQUE : une contrainte `u` de la table sur cette seule colonne. Paramètres : table, colonne. */
    static final String SQL_DE_L_UNICITE = "SELECT pg_catalog.count(*) FROM pg_catalog.pg_constraint AS k"
            + " JOIN pg_catalog.pg_class AS c ON c.oid = k.conrelid"
            + " JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace"
            + " JOIN pg_catalog.pg_attribute AS a ON a.attrelid = c.oid"
            + " WHERE n.nspname = 'public' AND c.relname::pg_catalog.text = ? AND a.attname::pg_catalog.text = ?"
            + " AND k.contype = 'u' AND k.conkey = ARRAY[a.attnum]::pg_catalog.int2[]";


    /**
     * une ligne par politique des tables du schéma (`|` entre elles) : la table, le nom, la commande, le texte de
     * USING et celui de WITH CHECK, tels que CE PostgreSQL les réécrit (pg_get_expr ; NULL si la clause manque). Au
     * démarrage seulement : pg_get_expr prend un verrou partagé sur la table. L'ordre est posé par l'hôte
     * (empreinteDesRegles), pas par la base (une collation). Une ligne est lue d'une seule photo de la base : le texte
     * et l'arbre n'y divergent pas.
     */
    static final String SQL_DU_TEXTE_DES_REGLES = "SELECT c.relname::pg_catalog.text, p.polname::pg_catalog.text,"
            + " p.polcmd::pg_catalog.text, pg_catalog.pg_get_expr(p.polqual, p.polrelid),"
            + " pg_catalog.pg_get_expr(p.polwithcheck, p.polrelid),"
            + " pg_catalog.encode(pg_catalog.sha256(pg_catalog.convert_to(COALESCE(p.polqual::pg_catalog.text, ''),"
            + " 'UTF8')), 'hex') || '/' || pg_catalog.encode(pg_catalog.sha256(pg_catalog.convert_to("
            + "COALESCE(p.polwithcheck::pg_catalog.text, ''), 'UTF8')), 'hex')"
            + " FROM pg_catalog.pg_policy AS p JOIN pg_catalog.pg_class AS c ON c.oid = p.polrelid"
            + " JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace"
            + " WHERE n.nspname = 'public'"
            + " AND c.relname::pg_catalog.text = ANY (pg_catalog.string_to_array(?::pg_catalog.text, '|'))";
    /** le temps donné à schema.sql, joué puis annulé par la commande `regles`, en millisecondes. */
    static final long TEMPS_DU_SCHEMA = 30_000;

    /**
     * l'empreinte SHA-256 du texte des règles d'accès de ces tables, sur cette connexion (son search_path est CHEMIN :
     * le même texte pour le serveur et pour la commande `regles`). Chaque champ est précédé de sa longueur en octets,
     * une clause absente s'écrit `-` : deux listes différentes n'ont jamais la même suite d'octets. Les lignes sont
     * triées ici. Refuse si une table n'a aucune politique (le schéma en crée toujours). `arbres` : les empreintes des
     * arbres gardées au branchement, ou null pour la commande `regles` (elle lit ce que sa propre transaction vient de
     * poser, que personne d'autre ne voit) ; refuse si l'arbre lu dans la ligne d'un texte n'est pas l'arbre gardé
     * (une règle relâchée, remise le temps de cette lecture, puis relâchée).
     */
    private static String empreinteDesRegles(Connection c, List<String> tables, Map<String, String> arbres)
            throws SQLException {
        TreeSet<String> lignes = new TreeSet<>();
        Set<String> vues = new java.util.HashSet<>();
        try (PreparedStatement p = c.prepareStatement(SQL_DU_TEXTE_DES_REGLES)) {
            p.setString(1, String.join("|", tables));
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    StringBuilder b = new StringBuilder();
                    for (int k = 1; k <= 5; k++) {
                        String v = r.getString(k);
                        b.append(v == null ? "-" : v.getBytes(StandardCharsets.UTF_8).length + ":" + v).append('\n');
                    }
                    lignes.add(b.toString());
                    vues.add(r.getString(1));
                    String regle = r.getString(1) + "|" + r.getString(2) + "|" + r.getString(3);
                    if (arbres != null && !r.getString(6).equals(arbres.get(regle))) {
                        throw new Refus("base", "une regle lue avec son texte n'est pas celle du demarrage : "
                                + Hote.texte(regle));
                    }
                }
            }
        }
        if (!vues.containsAll(tables)) {
            throw new Refus("base", "une table du schema n'a aucune regle d'acces dans la base");
        }
        return Hote.sha256(String.join("", lignes).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Prend le verrou de la base pour ce serveur (SQL_VERROU_SEUL), `seul` ou à côté d'autres ; faux si un autre le tient
     * encore après ATTENTE_DU_VERROU. Il dure autant que la connexion : un ROLLBACK ne le rend pas.
     */
    boolean reserver(boolean seul) throws SQLException {
        long fin = System.nanoTime() + ATTENTE_DU_VERROU * 1_000_000L;
        while (true) {
            boolean pris = seul ? oui(connexion.prepareStatement(SQL_VERROU_SEUL)) : oui(connexion.prepareStatement(SQL_VERROU_PARTAGE));
            if (pris && seul) {
                // Seul, il passe à partagé sans jamais le lâcher : un serveur qui admet les autres peut alors le rejoindre.
                pris = oui(connexion.prepareStatement(SQL_VERROU_PARTAGE)) && oui(connexion.prepareStatement(SQL_VERROU_RENDU));
            }
            connexion.rollback();
            if (pris || System.nanoTime() - fin >= 0) {
                return pris;
            }
            java.util.concurrent.locks.LockSupport.parkNanos(50_000_000L);
        }
    }

    /**
     * prend le verrou PARTAGÉ pour une connexion de plus de ce serveur, ou pour une connexion rouverte. `seul` : faux
     * si une session qui n'est pas de ce serveur (`aNous`, les pid de ses connexions, celle-ci comprise) le tient
     * encore après ATTENTE_DU_VERROU, ou `ms` si c'est moins ; elle le prend d'abord et regarde ensuite, donc deux
     * serveurs qui reviennent ensemble se voient l'un l'autre. La connexion d'un refus est à fermer : c'est ce qui
     * rend le verrou.
     */
    boolean rejoindre(boolean seul, java.util.Collection<Integer> aNous, long ms) throws SQLException {
        long fin = System.nanoTime() + Math.min(ATTENTE_DU_VERROU, ms) * 1_000_000L;
        boolean pris = false;
        while (true) {
            pris = pris || oui(connexion.prepareStatement(SQL_VERROU_PARTAGE));
            boolean bon = pris;
            if (pris && seul) {
                PreparedStatement p = connexion.prepareStatement(SQL_VERROU_A_NOUS);
                p.setString(1, String.join(",", aNous.stream().map(String::valueOf).toList()));
                bon = oui(p);
            }
            connexion.rollback();
            if (bon || System.nanoTime() - fin >= 0) {
                return bon;
            }
            java.util.concurrent.locks.LockSupport.parkNanos(50_000_000L);
        }
    }

    private static boolean oui(PreparedStatement p) throws SQLException {
        try (p; ResultSet r = p.executeQuery()) {
            return r.next() && r.getBoolean(1);
        }
    }

    /**
     * l'empreinte du texte des règles de la base ouverte, lue dans une transaction en lecture seule, entre deux
     * contrôles (les mêmes arbres qu'au démarrage), et chaque texte avec son arbre, qui doit être celui du démarrage
     * (les deux contrôles seuls ne voient pas un aller-retour entre eux) ; refuse sinon.
     */
    String empreinteDesRegles() throws Hote.Refuse {
        try {
            commencer("", System.nanoTime() + tempsMax * 1_000_000L);
            try {
                entrer();
                controler(null);
                String e = empreinteDesRegles(connexion, attendu.tables(), empreintes);
                temps(false, false);
                controler(null);
                return e;
            } catch (SQLException e) {
                throw refus(e);
            } finally {
                finir();
            }
        } catch (Refus r) {
            throw new Hote.Refuse("le texte des regles d'acces de la base ne se lit pas (" + r.getMessage() + ")");
        }
    }

    /**
     * la commande `regles` : joue schema.sql (son texte, déjà comparé au manifeste) sur cette connexion, sans son
     * `COMMIT;`, lit le texte des règles qu'il vient de poser, et annule tout, quelle que soit l'issue : la base reste
     * comme elle était. Refuse un schéma qui n'a pas la forme du compilateur : une seule ligne `BEGIN;`, une seule
     * ligne `COMMIT;`, la dernière ; une base qui a déjà ces tables (schema.sql y échoue) ; et tout ce que schema.sql
     * refuse lui-même, les rôles du serveur PostgreSQL compris (un rôle membre des deux rôles, celui de l'application
     * et celui du badge : BD86d).
     */
    static String reglesDuSchema(Connection c, byte[] schema, Attendu attendu) throws Hote.Refuse {
        List<String> corps = new ArrayList<>();
        // 0 : avant BEGIN; (des commentaires, des lignes vides) ; 1 : dans la transaction ; 2 : après COMMIT; (rien).
        int place = 0;
        for (String l : new String(schema, StandardCharsets.UTF_8).split("\n", -1)) {
            String x = sansRetour(l);
            if (place == 0 && x.equals("BEGIN;")) {
                place = 1;
            } else if (place == 1 && x.equals("COMMIT;")) {
                place = 2;
            } else if (place == 1) {
                corps.add(x);
            } else if (!x.isEmpty() && (place == 2 || !x.startsWith("--"))) {
                place = 3;
            }
        }
        if (place != 2) {
            throw new Hote.Refuse("schema.sql n'a pas la forme du compilateur (une transaction, BEGIN; ... COMMIT;) : aucune"
                    + " empreinte");
        }
        try {
            c.setAutoCommit(false);
            try (PreparedStatement p = c.prepareStatement(SQL_TEMPS); Statement s = c.createStatement()) {
                p.setString(1, Long.toString(TEMPS_DU_SCHEMA));
                p.execute();
                String texteDuSchema = String.join("\n", corps);
                s.execute(texteDuSchema);
                return empreinteDesRegles(c, attendu.tables(), null);
            } finally {
                c.rollback();
            }
        } catch (SQLException e) {
            throw new Hote.Refuse("schema.sql ne s'installe pas dans cette base (SQLSTATE "
                    + Hote.texte(String.valueOf(e.getSQLState())) + ") : elle doit etre vide de ses tables, le role"
                    + " pouvoir l'installer, et aucun role du serveur n'etre de ceux que schema.sql refuse (un role des deux"
                    + " cotes, application et badge) ; rien n'y reste, aucune empreinte");
        } catch (RuntimeException e) {
            throw new Hote.Refuse("schema.sql joue, le texte de ses regles ne se lit pas : rien ne reste, aucune empreinte");
        }
    }

    // ------------------------------------------------------------------ l'état

    private final Connection connexion;
    private final long tempsMax;
    private final int pid;
    private final String role;
    private final Attendu attendu;
    /** Les empreintes des politiques au démarrage : `table|nom|commande` vers celles de leurs deux arbres. */
    private final Map<String, String> empreintes;
    private volatile boolean perdue;
    private volatile String dernierEtat;
    private volatile String etatDeLInterdit;
    /**
     * ce que la dernière validation (valider) a laissé, pour le journal des écritures de l'hôte (Hote.creerEnHttp en
     * tire un numéro de cause, jamais un message) : VALIDATION_FAITE ; VALIDATION_PAS_PARTIE (le COMMIT n'est pas
     * parti : rien n'est écrit) ; VALIDATION_REFUSEE (la base a répondu au COMMIT par un refus que seul le serveur
     * lève : rien n'est écrit) ; VALIDATION_INCONNUE (le COMMIT est parti et sa réponse manque, ou une erreur qui ne
     * dit pas un refus : la base a pu valider). VALIDATION_PAS_DEMANDEE, posé par commencer, tant que valider n'est
     * pas appelée.
     */
    private volatile int validation;
    static final int VALIDATION_PAS_DEMANDEE = 0;
    static final int VALIDATION_FAITE = 1;
    static final int VALIDATION_PAS_PARTIE = 2;
    static final int VALIDATION_REFUSEE = 3;
    static final int VALIDATION_INCONNUE = 4;
    /** L'heure limite de l'appel en cours (System.nanoTime) et son identité : posées par commencer. */
    private long fin;
    private String moi = "";
    /** la transaction de l'appel en cours écrit (commencerUneEcriture) ; posé par commencer. */
    private boolean ecriture;
    /**
     * la base a refusé une instruction de cette transaction. Dans les deux cas, valider n'y envoie jamais de COMMIT.
     */
    private boolean enEchec;
    /** le numéro de la transaction, lu après la requête d'écriture ; null tant que rien n'est écrit. */
    private String transaction;
    /** ce que la base disait d'elle-même pendant l'écriture (vieDeLaBase). */
    private String vie;
    private final String autre;
    private final boolean duBadge;

    private Base(Connection connexion, long tempsMax, int pid, String role, Attendu attendu,
            Map<String, String> empreintes, String autre, boolean duBadge) {
        this.connexion = connexion;
        this.tempsMax = tempsMax;
        this.pid = pid;
        this.role = role;
        this.attendu = attendu;
        this.empreintes = empreintes;
        this.autre = autre;
        this.duBadge = duBadge;
    }

    /** Le numéro du processus serveur de la connexion (pg_backend_pid), lu au démarrage : pour le banc. */
    int pid() {
        return pid;
    }

    /** Vrai si la connexion est coupée, ou n'est plus sûre : l'hôte ne l'emploie plus. */
    boolean perdue() {
        return perdue;
    }

    /** Une panne : la base ne répond plus (SQLSTATE 08..., 57P..., ou la connexion fermée). Avec INATTENDU, la seule cause qui
     * admet une reconnexion automatique (seRouvre), et seulement d'une connexion que l'hôte a ouverte lui-même. */
    static final String COUPURE = "panne";
    /** Un écart : un contrôle d'un appel ne passe plus (un rôle, une table, une politique, le search_path, la validation
     * automatique, app.user_id, la première instruction refusée). Jamais de reconnexion automatique. */
    static final String ECART = "ecart";
    /** Une exception inattendue du pilote, ou une Error pendant un appel : l'échange a pu s'arrêter au milieu. */
    static final String INATTENDU = "pilote";
    /** L'hôte malade a abandonné la connexion (abandonner). */
    static final String ABANDON = "malade";

    private volatile String cause;

    /**
     * INATTENDU en est : l'état de CETTE connexion est inconnu, pas celui de la base ; elle n'est jamais réemployée,
     * et un écart de la base serait vu par les contrôles de la neuve, puis de chaque appel.
     */
    static boolean seRouvre(String cause) {
        return COUPURE.equals(cause) || INATTENDU.equals(cause);
    }

    /** Marque la connexion perdue, avec sa cause ; la première cause posée reste. */
    private synchronized void perdre(String c) {
        if (cause == null) {
            cause = c;
        }
        perdue = true;
    }

    /** La cause de la perte (COUPURE, ECART, INATTENDU, ABANDON), ou null tant que la connexion est employée. */
    String cause() {
        return cause;
    }

    /** Les empreintes des politiques prises au démarrage, pour une reconnexion automatique : Hote). */
    Map<String, String> empreintes() {
        return empreintes;
    }

    /**
     * vrai si cet SQLSTATE dit une base absente, trop lente ou sans place (08, 57P, 53, 57014), donc une panne qui
     * passe ; tout autre (un rôle ou une base qui n'existe plus, un droit retiré) est un refus.
     */
    static boolean passagere(String etat) {
        return etat != null && (etat.startsWith("08") || etat.startsWith("57P") || etat.startsWith("53") || etat.equals("57014"));
    }

    /**
     * le temps laissé à un appel après son heure limite avant que sa connexion soit coupée, en ms. Coupée ici, avant
     * la fin de la grâce, elle ne rend pas l'hôte malade.
     */
    static final long GARDE = Hote.GRACE * 3 / 4;
    private volatile java.util.concurrent.ScheduledFuture<?> garde;

    /** Coupe la connexion (une panne) dans `ms` millisecondes, sauf si relacher ou une autre garde passe avant. */
    private void garder(long ms) {
        relacher();
        garde = Attentes.garder(ms, () -> {
            perdre(COUPURE);
            fermer(connexion);
        });
    }

    private void relacher() {
        java.util.concurrent.ScheduledFuture<?> g = garde;
        garde = null;
        if (g != null) {
            g.cancel(false);
        }
    }

    /** Ferme la connexion sans rien attendre (Connection.abort) : pour l'hôte qui l'a ouverte lui-même. Ne lève rien. */
    void fermer() {
        relacher();
        perdre(ABANDON);
        try {
            connexion.abort(Runnable::run);
        } catch (SQLException | RuntimeException e) {
            // Rien de plus : elle n'est plus employée.
        }
    }

    /**
     * Le SQLSTATE de la première erreur de la base pendant le dernier appel (sa cause : l'échec du ROLLBACK qui suit une
     * connexion coupée ne le remplace pas), pour le banc seulement, jamais dans un refus ; null si cet appel n'en a eu
     * aucune.
     */
    String dernierEtat() {
        return dernierEtat;
    }

    String etatDeLInterdit() {
        return etatDeLInterdit;
    }

    /** ce que la dernière validation a laissé (voir validation) ; un numéro, jamais un message. */
    int validation() {
        return validation;
    }

    // ------------------------------------------------------------------ la connexion ouverte par l'hôte

    /**
     * L'adresse est 127.0.0.1, seule admise à cette étape ; le nom et le rôle sont des identifiants du langage (ni
     * guillemet, ni espace, ni `&`, ni `=` : rien ne peut s'ajouter à l'adresse JDBC que l'hôte écrit).
     */
    record Configuration(String adresse, int port, String base, String role, String secret) {
        Configuration(String adresse, int port, String base, String role) {
            this(adresse, port, base, role, null);
        }

        @Override
        public String toString() {
            return "Configuration[" + adresse + ":" + port + "/" + base + ", role " + role + (secret == null ? "" : ", avec un"
                    + " mot de passe") + "]";
        }

        Configuration {
            if (!"127.0.0.1".equals(adresse)) {
                throw new IllegalArgumentException("adresse de la base : 127.0.0.1 seulement a cette etape");
            }
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException("port de la base hors de 1..65535");
            }
            if (base == null || !base.matches("[A-Za-z_][A-Za-z0-9_]{0,62}") || role == null
                    || !role.matches("[A-Za-z_][A-Za-z0-9_]{0,62}")) {
                throw new IllegalArgumentException("nom de la base ou du role : un identifiant (lettres ASCII, chiffres, _)");
            }
        }
    }

    /** les bornes d'un mot de passe de la base, et du fichier qui les porte. */
    static final int SECRET_MIN = 16;
    static final int SECRET_MAX = 200;
    private static final int OCTETS_DES_SECRETS = 4096;

    /**
     * les mots de passe des rôles de connexion, lus dans un fichier donné par son chemin : une ligne par rôle, le
     * rôle, un espace, le mot de passe (de SECRET_MIN à SECRET_MAX caractères d'ASCII imprimable, sans espace). Refusé :
     * un fichier dans le dossier du module (qui se copie et se partage), trop long, une ligne d'une autre forme, un
     * rôle deux fois, et, là où le système le dit (POSIX), un fichier que d'autres comptes peuvent lire ; sous Windows
     * ce dernier point n'est PAS contrôlé. Aucun message ne cite le contenu.
     */
    static Map<String, String> lireLesSecrets(java.nio.file.Path fichier, java.nio.file.Path module) throws Hote.Refuse {
        byte[] o;
        try {
            java.nio.file.Path reel = fichier.toRealPath();
            if (reel.startsWith(module.toRealPath())) {
                throw new Hote.Refuse("le fichier des mots de passe de la base est dans le dossier du module : le garder ailleurs");
            }
            java.nio.file.attribute.PosixFileAttributeView v = java.nio.file.Files.getFileAttributeView(reel,
                    java.nio.file.attribute.PosixFileAttributeView.class);
            if (v != null && v.readAttributes().permissions().stream().anyMatch(d -> !d.name().startsWith("OWNER_"))) {
                throw new Hote.Refuse("le fichier des mots de passe de la base est ouvert a d'autres comptes (chmod 600)");
            }
            try (java.io.InputStream in = java.nio.file.Files.newInputStream(reel)) {
                o = in.readNBytes(OCTETS_DES_SECRETS + 1);
            }
        } catch (java.io.IOException e) {
            throw new Hote.Refuse("le fichier des mots de passe de la base ne se lit pas (" + e.getClass().getSimpleName() + ")");
        }
        Map<String, String> secrets = new java.util.HashMap<>();
        boolean bon = o.length <= OCTETS_DES_SECRETS;
        for (String l : new String(o, StandardCharsets.ISO_8859_1).split("\r?\n")) {
            int espace = l.indexOf(' ');
            bon &= espace > 0 && l.substring(0, espace).matches("[A-Za-z_][A-Za-z0-9_]{0,62}")
                    && l.substring(espace + 1).matches("[!-~]{" + SECRET_MIN + "," + SECRET_MAX + "}")
                    && secrets.put(l.substring(0, espace), l.substring(espace + 1)) == null;
        }
        java.util.Arrays.fill(o, (byte) 0);
        if (!bon) {
            throw new Hote.Refuse("le fichier des mots de passe de la base n'a pas sa forme : par ligne, le role, un espace, le"
                    + " mot de passe (" + SECRET_MIN + " a " + SECRET_MAX + " caracteres ASCII, sans espace), un role une fois");
        }
        return secrets;
    }

    /** L'option de développement qui laisse une ligne de commande joindre une base sans mot de passe (voir acces). */
    static final String SANS_MOT_DE_PASSE = "--developpement-base-sans-mot-de-passe";

    /**
     * Les mots de passe avec lesquels une ligne de commande (Serveur, Hote) joint la base, lus dans ce
     * fichier. Sans fichier, refusé, sauf si l'option SANS_MOT_DE_PASSE est donnée (null alors) : les règles ligne par ligne
     * se fient au rôle qui se connecte, et une base qui ne demande rien ne sait pas qui lui parle. Les deux à la fois :
     * refusé, on ne saurait pas laquelle vaut.
     */
    static Map<String, String> acces(java.nio.file.Path fichier, boolean sansMotDePasse, java.nio.file.Path module)
            throws Hote.Refuse {
        if (fichier == null && !sansMotDePasse) {
            throw new IllegalArgumentException("--secrets-de-la-base est exige : la base doit demander un mot de passe (SCRAM) a"
                    + " chaque role de connexion ; pour developper seulement, sur une base sans donnee reelle : " + SANS_MOT_DE_PASSE);
        }
        if (fichier != null && sansMotDePasse) {
            throw new IllegalArgumentException("--secrets-de-la-base et " + SANS_MOT_DE_PASSE + " ne vont pas ensemble");
        }
        return fichier == null ? null : lireLesSecrets(fichier, module);
    }

    /** la configuration de ce rôle ; avec un fichier de secrets, un rôle qui n'y est pas est refusé. */
    static Configuration configuration(int port, String base, String role, Map<String, String> secrets) throws Hote.Refuse {
        String secret = secrets == null ? null : secrets.get(role);
        if (secrets != null && secret == null) {
            throw new Hote.Refuse("un role de connexion n'a pas de mot de passe dans le fichier donne");
        }
        return new Configuration("127.0.0.1", port, base, role, secret);
    }

    /** Le nom d'application que l'hôte donne à sa propre connexion (pg_stat_activity.application_name). */
    static final String APPLICATION = "langage-hote";

    /**
     * Ouvre la connexion de l'hôte : personne d'autre n'en tient la référence ; brancher la contrôle ensuite.
     * Propriétés du pilote, toutes fixées ici : le rôle ; aucun chiffrement (127.0.0.1 seulement) ; `options` = le
     * search_path de la session (OPTION_DU_CHEMIN) ; `maxResultBuffer`, la mémoire au plus que le pilote prend pour
     * une réponse, `octetsDUneReponse`, au-delà de quoi il refuse la réponse au lieu de remplir le tas ; les délais de
     * connexion et de lecture, en secondes, du temps maximal d'un appel plus la moitié de la grâce, arrondis au-dessus
     * (chaque appel pose ensuite son propre délai du réseau, reste). Rend la connexion ; l'erreur du pilote suit son
     * chemin (Hote dit le refus, et décide si c'est une panne).
     */
    static Connection ouvrir(Configuration c, long tempsMax, long octetsDUneReponse) throws SQLException {
        return ouvrir(c, tempsMax, octetsDUneReponse, null);
    }

    static Connection ouvrir(Configuration c, long tempsMax, long octetsDUneReponse, Long reste) throws SQLException {
        return ouvrir(c, tempsMax, octetsDUneReponse, reste, OPTION_DU_CHEMIN);
    }

    /**
     * La connexion de la commande `regles` : schema.sql refuse un rôle du badge ou de l'état qui a déjà des
     * membres ; ici ils y sont d'ordinaire (l'application tourne sur ce serveur) et rien n'est jamais validé : admis.
     */
    static Connection ouvrirPourLesRegles(Configuration c, long tempsMax, long octetsDUneReponse) throws SQLException {
        return ouvrir(c, tempsMax, octetsDUneReponse, null, OPTION_DU_CHEMIN + " -c langage.roles_avec_membres=admis");
    }

    private static Connection ouvrir(Configuration c, long tempsMax, long octetsDUneReponse, Long reste, String options)
            throws SQLException {
        long secondes = Math.max(1, (tempsMax + Hote.GRACE / 2 + 999) / 1000);
        java.util.Properties p = new java.util.Properties();
        p.setProperty("user", c.role());
        p.setProperty("ApplicationName", APPLICATION);
        p.setProperty("sslmode", "disable");
        p.setProperty("gssEncMode", "disable");
        p.setProperty("options", options);
        p.setProperty("maxResultBuffer", Long.toString(octetsDUneReponse));
        p.setProperty("connectTimeout", Long.toString(secondes));
        // Le pilote lit celui-ci avec sa virgule (Driver.timeout) ; les deux autres sont des secondes entières.
        p.setProperty("loginTimeout", reste == null ? Long.toString(secondes)
                : new java.math.BigDecimal(Math.max(1, reste)).movePointLeft(3).toPlainString());
        p.setProperty("socketTimeout", Long.toString(secondes));
        p.setProperty("autosave", "never");
        p.setProperty("preferQueryMode", "extended");
        p.setProperty("logServerErrorDetail", "false");
        if (c.secret() == null) {
            p.setProperty("requireAuth", "none");
        } else {
            // SCRAM seulement. Une base qui demanderait le mot de passe en clair, ou en MD5, ou qui ne demanderait rien (`trust`),
            // est refusée ; en SCRAM, la base prouve aussi qu'elle connaît le secret.
            p.setProperty("password", c.secret());
            p.setProperty("requireAuth", "scram-sha-256");
        }
        p.setProperty("stringtype", "varchar");
        p.setProperty("convertBooleanToNumeric", "false");
        p.setProperty("allowEncodingChanges", "false");
        p.setProperty("binaryTransfer", "true");
        String url = "jdbc:postgresql://" + c.adresse() + ":" + c.port() + "/" + c.base();
        Connection x = java.sql.DriverManager.getConnection(url, p);
        if (x == null) {
            throw new SQLException("aucun pilote JDBC de PostgreSQL ne prend l'adresse de la base", "08001");
        }
        return x;
    }

    /** Ferme sans attendre une connexion que l'hôte a ouverte lui-même et qu'il n'emploie pas. Ne lève rien. */
    static void fermer(Connection x) {
        try {
            x.abort(Runnable::run);
        } catch (SQLException | RuntimeException e) {
            // Rien de plus : elle n'est plus employée.
        }
    }

    // ------------------------------------------------------------------ ce que schema.sql attend

    /** Les lignes de schema.sql qui ouvrent les deux listes, dans le dernier bloc de contrôle du schéma. */
    private static final String DEBUT_DES_TABLES = "  nos_tables pg_catalog.oid[] := ARRAY[";
    private static final String DEBUT_DES_POLITIQUES = "  attendues pg_catalog.text[] := ARRAY[";
    private static final Pattern TABLE_DU_SCHEMA = Pattern.compile("    '\"public\"\\.\"([A-Za-z_][A-Za-z0-9_]{0,62})\""
            + "'::pg_catalog\\.regclass(,|\\]::pg_catalog\\.oid\\[\\];)");
    private static final Pattern POLITIQUE_DU_SCHEMA = Pattern.compile("    '([A-Za-z_][A-Za-z0-9_]{0,62})\\|"
            + "([A-Za-z_][A-Za-z0-9_$]{0,62})\\|([rawd])'(,|\\]::pg_catalog\\.text\\[\\];)");

    /**
     * Les tables et les politiques que schema.sql attend, lues dans son bloc de contrôle final (GenerateurSql :
     * `attendues`, une seule fois dans le fichier, et la liste `nos_tables` qui la précède), ligne pour ligne, sous la
     * forme exacte que le compilateur écrit ; null si le fichier n'a pas cette forme (l'hôte refusera alors de brancher
     * une base, pas de se charger). Ne lève rien.
     */
    static Attendu attendu(byte[] schema) {
        if (schema == null) {
            return null;
        }
        try {
            String[] l = new String(schema, StandardCharsets.UTF_8).split("\n", -1);
            int p = -1;
            for (int k = 0; k < l.length; k++) {
                if (sansRetour(l[k]).equals(DEBUT_DES_POLITIQUES)) {
                    if (p >= 0) {
                        return null;
                    }
                    p = k;
                }
            }
            int t = -1;
            for (int k = p - 1; k >= 0 && t < 0; k--) {
                if (sansRetour(l[k]).equals(DEBUT_DES_TABLES)) {
                    t = k;
                }
            }
            if (p < 0 || t < 0) {
                return null;
            }
            List<String> tables = new ArrayList<>();
            for (int k = t + 1;; k++) {
                Matcher m = k < p ? TABLE_DU_SCHEMA.matcher(sansRetour(l[k])) : null;
                if (m == null || !m.matches() || tables.contains(m.group(1))) {
                    return null;
                }
                tables.add(m.group(1));
                if (!m.group(2).equals(",")) {
                    break;
                }
            }
            Map<String, Set<String>> politiques = new LinkedHashMap<>();
            for (String x : tables) {
                politiques.put(x, new TreeSet<>());
            }
            for (int k = p + 1;; k++) {
                Matcher m = k < l.length ? POLITIQUE_DU_SCHEMA.matcher(sansRetour(l[k])) : null;
                if (m == null || !m.matches()) {
                    return null;
                }
                Set<String> s = politiques.get(m.group(1));
                if (s == null || !s.add(m.group(2) + "|" + m.group(3))) {
                    return null;
                }
                if (!m.group(4).equals(",")) {
                    break;
                }
            }
            Map<String, Set<String>> figees = new LinkedHashMap<>();
            for (Map.Entry<String, Set<String>> e : politiques.entrySet()) {
                figees.put(e.getKey(), Collections.unmodifiableSet(e.getValue()));
            }
            return new Attendu(List.copyOf(tables), Collections.unmodifiableMap(figees));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String sansRetour(String s) {
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }

    // ------------------------------------------------------------------ le démarrage

    /** Le type d'une colonne dans le catalogue (format_type), selon le genre de son type du manifeste. */
    static String typeDuCatalogue(char genre) {
        return genre == 'U' ? "uuid" : genre == 'I' ? "bigint" : genre == 'B' ? "boolean" : "text";
    }

    /** Le type d'une colonne rendue par le pilote (ResultSetMetaData.getColumnTypeName : le nom de pg_type). */
    static String typeDuPilote(char genre) {
        return genre == 'U' ? "uuid" : genre == 'I' ? "int8" : genre == 'B' ? "bool" : "text";
    }

    /**
     * Contrôle la connexion et la base (voir la description de la classe) ; rend la base branchée, ou refuse. Le
     * démarrage a son propre budget : le temps maximal d'un appel. `ecritures` : les lignes `ecriture` du manifeste,
     * dont les tables et les colonnes sont contrôlées comme celles des lectures, avec le droit d'écrire.
     */
    static Base brancher(Connection c, String role, List<Hote.Requete> requetes, List<Hote.EcritureDeRoute> ecritures,
            long tempsMax, Attendu attendu) throws Hote.Refuse {
        return brancher(c, role, null, false, requetes, ecritures, null, tempsMax, attendu);
    }

    /**
     * la connexion applicative d'un module qui a un badge (`badge.role()` : le rôle du badge, l'autre). Les contrôles
     * de brancher, plus : le rôle de connexion n'est pas membre du rôle du badge, les politiques du badge visent ce
     * rôle seul, et le journal de la base n'écrit ni requête ni valeur liée (JOURNAL_MUET), au démarrage et à chaque
     * appel ; au démarrage, ses droits effectifs ne touchent ni le secret, ni l'écriture de l'identifiant, ni la
     * création d'une ligne de la table du badge (verifierLApplicationDuBadge).
     */
    static Base brancherAvecLeBadge(Connection c, String role, Hote.Badge badge, List<Hote.Requete> requetes,
            List<Hote.EcritureDeRoute> ecritures, long tempsMax, Attendu attendu) throws Hote.Refuse {
        return brancher(c, role, badge.role(), false, requetes, ecritures, badge, tempsMax, attendu);
    }

    /**
     * Au démarrage, en plus des contrôles de brancher (rôle ni superutilisateur ni BYPASSRLS, session, encodages,
     * row_security, search_path, tables, politiques) : le rôle de connexion a les droits du rôle du badge et n'est pas
     * membre du rôle applicatif ; ses droits effectifs sur les tables du schéma sont exactement ceux du rôle du badge
     * (SQL_DES_DROITS_DU_BADGE) ; le texte des trois politiques du badge est celui du schéma compilé
     * (SQL_DE_LA_POLITIQUE_DU_BADGE) ; l'identifiant est UNIQUE ; le journal de la base est muet (JOURNAL_MUET).
     * `recherche` : la requête de la recherche, faite par l'hôte depuis la ligne `badge` du manifeste (la clé, puis le
     * secret) ; `badge` : cette ligne (la table, ses colonnes, le rôle du badge).
     */
    static Base brancherLeBadge(Connection c, Hote.Badge badge, String roleApplicatif, Hote.Requete recherche,
            long tempsMax, Attendu attendu) throws Hote.Refuse {
        return brancher(c, badge.role(), roleApplicatif, true, List.of(recherche), List.of(), badge, tempsMax, attendu);
    }

    private static Base brancher(Connection c, String role, String autre, boolean duBadge, List<Hote.Requete> requetes,
            List<Hote.EcritureDeRoute> ecritures, Hote.Badge badge, long tempsMax, Attendu attendu) throws Hote.Refuse {
        if (c == null) {
            throw new Hote.Refuse("aucune connexion donnee (null) : l'hote refuse de demarrer");
        }
        // Le délai du réseau de qui donne la connexion, remis si elle est refusée.
        int delai;
        try {
            if (c.isClosed()) {
                throw new Hote.Refuse("la connexion donnee est fermee : l'hote refuse de demarrer");
            }
            if (!c.getAutoCommit()) {
                throw new Hote.Refuse("la connexion donnee n'est pas en validation automatique (autocommit) : une"
                        + " transaction pourrait y etre ouverte ; l'hote refuse de demarrer sur une connexion qui n'est"
                        + " pas neuve");
            }
            delai = c.getNetworkTimeout();
        } catch (SQLException e) {
            throw new Hote.Refuse("la base ne repond pas, ou refuse les controles du demarrage (SQLSTATE "
                    + Hote.texte(String.valueOf(e.getSQLState())) + ") : l'hote refuse de demarrer",
                    passagere(e.getSQLState()));
        } catch (RuntimeException e) {
            throw new Hote.Refuse("exception inattendue du pilote (ou de l'hote) pendant les controles du demarrage :"
                    + " l'hote refuse de demarrer");
        }
        if (attendu == null) {
            throw new Hote.Refuse("schema.sql ne donne pas, sous la forme que le compilateur ecrit, les tables et les"
                    + " politiques que le schema attend : l'hote ne peut pas controler la base ; il refuse de demarrer");
        }
        if (autre != null && !attendu.politiques().getOrDefault(TABLE_DU_BADGE, Set.of()).containsAll(POLITIQUES_DU_BADGE)) {
            throw new Hote.Refuse("le manifeste a un badge, mais schema.sql n'a pas les trois politiques du badge (lecture,"
                    + " creation, rehachage) sur la table " + TABLE_DU_BADGE + " : l'hote refuse de demarrer");
        }
        long fin = System.nanoTime() + tempsMax * 1_000_000L;
        try {
            c.setAutoCommit(false);
            reste(c, fin, tempsMax);
            try (Statement s = c.createStatement()) {
                s.execute(SQL_LECTURE_SEULE);
            }
            long r = reste(c, fin, tempsMax);
            try (PreparedStatement p = c.prepareStatement(SQL_ENTREE)) {
                p.setString(1, Long.toString(r));
                try (ResultSet x = p.executeQuery()) {
                    // app.user_id est relu par SQL_DU_ROLE, avec le message du démarrage.
                    String chemin = x.next() ? x.getString(3) : null;
                    if (!CHEMIN.equals(chemin)) {
                        String vu = Hote.texte(String.valueOf(chemin));
                        throw new Hote.Refuse("le search_path de la session est '" + (vu.length() <= 60 ? vu
                                : vu.substring(0, 60) + "...") + "', pas " + CHEMIN + " : l'hote ne le pose pas,"
                                + " il l'exige de la connexion, pose a son ouverture (option " + OPTION_DU_CHEMIN + ") ;"
                                + " il refuse de demarrer");
                    }
                }
            }
            int pid = verifierLeRole(c, fin, tempsMax);
            reste(c, fin, tempsMax);
            try (PreparedStatement p = c.prepareStatement(SQL_DU_ROLE_APPLICATIF)) {
                p.setString(1, role);
                try (ResultSet x = p.executeQuery()) {
                    String quel = duBadge ? "le role du badge " : "le role applicatif ";
                    if (!x.next()) {
                        throw new Hote.Refuse(quel + Hote.texte(role) + " du manifeste n'existe pas dans"
                                + " la base : le schema n'est pas installe ; l'hote refuse de demarrer");
                    }
                    if (!x.getBoolean(1)) {
                        throw new Hote.Refuse("le role de connexion n'a pas les droits du " + quel.substring(3)
                                + Hote.texte(role) + " du manifeste (il n'en est pas membre, ou NOINHERIT) : l'hote refuse"
                                + " de demarrer");
                    }
                }
            }
            for (Hote.Requete q : requetes) {
                verifierLaTable(c, q, fin, tempsMax);
            }
            for (Hote.EcritureDeRoute e : ecritures) {
                verifierLaTableEcrite(c, e, fin, tempsMax);
            }
            for (Hote.Requete q : requetes) {
                if (!attendu.tables().contains(q.table())) {
                    throw new Hote.Refuse("la table " + q.table() + " du manifeste n'est pas une table du schema compile"
                            + " (schema.sql) : l'hote ne peut pas en controler les politiques ; il refuse de demarrer");
                }
            }
            for (Hote.EcritureDeRoute e : ecritures) {
                if (!attendu.tables().contains(e.table())) {
                    throw new Hote.Refuse("la table " + e.table() + " ecrite par le manifeste n'est pas une table du schema"
                            + " compile (schema.sql) : l'hote ne peut pas en controler les politiques ; il refuse de"
                            + " demarrer");
                }
            }
            Map<String, String> arbresDuBadge = duBadge ? verifierLeBadge(c, requetes.get(0), badge, attendu, fin, tempsMax)
                    : Map.of();
            reste(c, fin, tempsMax);
            Vu v = voir(c, role, autre, attendu);
            String e = ecart(v, attendu, role, autre, duBadge, null, null);
            if (e != null) {
                throw new Hote.Refuse(e + " ; l'hote refuse de demarrer");
            }
            if (!duBadge && badge != null) {
                // Après l'écart : un rôle membre des deux côtés est refusé d'abord pour cela (BD48).
                verifierLApplicationDuBadge(c, badge, attendu, fin, tempsMax);
            }
            Map<String, String> empreintes = new HashMap<>();
            for (String t : attendu.tables()) {
                for (String nc : attendu.politiques().get(t)) {
                    empreintes.put(t + "|" + nc, v.politiques.get(t).get(nc)[4]);
                }
            }
            for (Map.Entry<String, String> a : arbresDuBadge.entrySet()) {
                // l'arbre gardé est celui dont le texte a été contrôlé, pas un autre posé depuis.
                if (!a.getValue().equals(empreintes.get(TABLE_DU_BADGE + "|" + a.getKey()))) {
                    throw new Hote.Refuse("la politique du badge " + a.getKey().substring(0, a.getKey().indexOf('|'))
                            + " sur la table " + TABLE_DU_BADGE + " a change pendant les controles du demarrage : l'hote"
                            + " refuse de demarrer");
                }
            }
            reste(c, fin, tempsMax);
            c.rollback();
            return new Base(c, tempsMax, pid, role, attendu, Collections.unmodifiableMap(empreintes), autre, duBadge);
        } catch (Hote.Refuse e) {
            rendre(c, delai);
            throw e;
        } catch (Refus e) {
            rendre(c, delai);
            throw new Hote.Refuse("temps maximal du demarrage (" + tempsMax + " ms) ecoule pendant les controles de la"
                    + " base : l'hote refuse de demarrer", true);
        } catch (SQLException e) {
            rendre(c, delai);
            // 08S01 : une réponse rompue au milieu (refus) ; ce n'est pas sûrement une panne.
            throw new Hote.Refuse("la base ne repond pas, ou refuse les controles du demarrage (SQLSTATE "
                    + Hote.texte(String.valueOf(e.getSQLState())) + ") : l'hote refuse de demarrer",
                    passagere(e.getSQLState()) && !"08S01".equals(e.getSQLState()));
        } catch (RuntimeException e) {
            rendre(c, delai);
            throw new Hote.Refuse("exception inattendue du pilote (ou de l'hote) pendant les controles du demarrage :"
                    + " l'hote refuse de demarrer", true);
        }
    }

    /**
     * Ce que l'hôte a changé sur une connexion refusée, remis : sa transaction annulée (celle qu'il a ouverte, ou
     * celle que celui qui la donne y avait laissée), la validation automatique, le délai du réseau qu'elle avait. Le
     * reste de la session n'a pas été touché : ce que l'hôte pose l'est LOCAL, et la transaction est annulée. Une
     * étape qui échoue n'empêche pas les suivantes ; rien n'est levé.
     */
    private static void rendre(Connection c, int delai) {
        try {
            c.rollback();
        } catch (SQLException | RuntimeException e) {
            // Rien : elle est peut-être déjà fermée, ou déjà en validation automatique.
        }
        try {
            c.setAutoCommit(true);
        } catch (SQLException | RuntimeException e) {
            // Rien de plus : l'hôte ne la garde pas.
        }
        try {
            c.setNetworkTimeout(Runnable::run, delai);
        } catch (SQLException | RuntimeException e) {
            // Rien de plus.
        }
    }

    /** Le rôle et la session (SQL_DU_ROLE), avec les messages du démarrage ; rend le pid du processus serveur. */
    private static int verifierLeRole(Connection c, long fin, long tempsMax) throws SQLException, Hote.Refuse {
        reste(c, fin, tempsMax);
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(SQL_DU_ROLE)) {
            if (!r.next()) {
                throw new Hote.Refuse("le role de la connexion est introuvable dans pg_roles : l'hote refuse de demarrer");
            }
            String courant = r.getString(1);
            String session = r.getString(2);
            boolean superCourant = r.getBoolean(3);
            boolean bypassCourant = r.getBoolean(4);
            boolean superSession = r.getBoolean(5);
            boolean bypassSession = r.getBoolean(6);
            int pid = r.getInt(7);
            String serveur = r.getString(8);
            String client = r.getString(9);
            String parLigne = r.getString(10);
            String moi = r.getString(11);
            if (superCourant || superSession) {
                throw new Hote.Refuse("le role " + Hote.texte(superCourant ? courant : session) + " de la connexion"
                        + " est superutilisateur : les regles de lecture ne s'appliqueraient pas a lui ; l'hote refuse"
                        + " de demarrer");
            }
            if (bypassCourant || bypassSession) {
                throw new Hote.Refuse("le role " + Hote.texte(bypassCourant ? courant : session) + " de la connexion"
                        + " a BYPASSRLS : les regles de lecture ne s'appliqueraient pas a lui ; l'hote refuse de"
                        + " demarrer");
            }
            if (!courant.equals(session)) {
                throw new Hote.Refuse("le role courant (" + Hote.texte(courant) + ") n'est pas celui de la session ("
                        + Hote.texte(session) + ") : SET ROLE ou une fonction SECURITY DEFINER ; l'hote refuse de"
                        + " demarrer");
            }
            if (!"UTF8".equals(serveur) || !"UTF8".equals(client)) {
                throw new Hote.Refuse("encodage " + Hote.texte(String.valueOf(serveur)) + " du serveur, "
                        + Hote.texte(String.valueOf(client)) + " du client : l'hote n'admet que UTF8 ; il refuse de"
                        + " demarrer");
            }
            if (!"on".equals(parLigne)) {
                throw new Hote.Refuse("row_security vaut " + Hote.texte(String.valueOf(parLigne)) + " pour la"
                        + " session, pas on : l'hote refuse de demarrer");
            }
            if (moi != null && !moi.isEmpty()) {
                throw new Hote.Refuse("app.user_id est deja pose pour la session (sa valeur n'est pas montree) :"
                        + " seul l'hote le pose, dans chaque transaction ; il refuse de demarrer");
            }
            return pid;
        }
    }

    private static void verifierLaTable(Connection c, Hote.Requete q, long fin, long tempsMax) throws SQLException,
            Hote.Refuse {
        String t = q.table();
        verifierQueLaTableExiste(c, t, fin, tempsMax);
        for (Hote.Colonne col : q.colonnes()) {
            verifierLaColonne(c, t, col, "SELECT", fin, tempsMax);
        }
    }

    private static void verifierQueLaTableExiste(Connection c, String t, long fin, long tempsMax) throws SQLException,
            Hote.Refuse {
        reste(c, fin, tempsMax);
        try (PreparedStatement p = c.prepareStatement(SQL_DE_LA_TABLE)) {
            p.setString(1, t);
            try (ResultSet r = p.executeQuery()) {
                if (!r.next()) {
                    throw new Hote.Refuse("la table " + t + " du manifeste est absente du schema public de la base : l'hote"
                            + " refuse de demarrer");
                }
            }
        }
    }

    /**
     * Une colonne lue (SQL_DE_LA_COLONNE : le droit SELECT) ou écrite par une création (SQL_DE_LA_COLONNE_ECRITE : le
     * droit INSERT) ou changée par une modification (SQL_DE_LA_COLONNE_MODIFIEE : UPDATE) : présente, du type du
     * manifeste, NOT NULL, et le droit du rôle de connexion.
     */
    private static void verifierLaColonne(Connection c, String t, Hote.Colonne col, String droit, long fin,
            long tempsMax) throws SQLException, Hote.Refuse {
        reste(c, fin, tempsMax);
        boolean lue = droit.equals("SELECT");
        try (PreparedStatement p = lue ? c.prepareStatement(SQL_DE_LA_COLONNE)
                : droit.equals("UPDATE") ? c.prepareStatement(SQL_DE_LA_COLONNE_MODIFIEE) : c.prepareStatement(SQL_DE_LA_COLONNE_ECRITE)) {
            p.setString(1, t);
            p.setString(2, col.nom());
            try (ResultSet r = p.executeQuery()) {
                if (!r.next()) {
                    throw new Hote.Refuse("la colonne " + col.nom() + " de la table " + t + " est absente de la base :"
                            + " l'hote refuse de demarrer");
                }
                String type = r.getString(1);
                String attendu = typeDuCatalogue(col.type().genre());
                if (!attendu.equals(type)) {
                    throw new Hote.Refuse("la colonne " + col.nom() + " de la table " + t + " est de type "
                            + Hote.texte(String.valueOf(type)) + " dans la base, le manifeste dit " + col.type().ecrit()
                            + " (" + attendu + ") : l'hote refuse de demarrer");
                }
                if (!r.getBoolean(2)) {
                    throw new Hote.Refuse("la colonne " + col.nom() + " de la table " + t + " admet NULL dans la base :"
                            + " le schema les declare NOT NULL ; l'hote refuse de demarrer");
                }
                if (!r.getBoolean(3)) {
                    throw new Hote.Refuse(lue ? "le role de connexion ne peut pas lire la colonne " + col.nom() + " de la"
                            + " table " + t + " : le manifeste demande une colonne que le schema ne donne pas a lire (une"
                            + " colonne Secret ?) ; l'hote refuse de demarrer" : "le role de connexion ne peut pas "
                            + (droit.equals("INSERT") ? "inserer" : "modifier") + " la colonne " + col.nom() + " de la table " + t
                            + " (droit " + droit + ") : le manifeste ecrit une"
                            + " colonne que le schema ne donne pas a ecrire ; l'hote refuse de demarrer");
                }
            }
        }
    }

    /**
     * une table écrite. Elle existe ; pour une création, chaque colonne de la requête (la clé comprise) a le type du
     * manifeste, NOT NULL et le droit INSERT ; pour une suppression, le rôle de connexion a le droit DELETE sur la
     * table, et celui de lire la clé (le WHERE de la requête la lit) ; pour une modification, chaque colonne changée,
     * la date comprise, a le type du manifeste, NOT NULL et le droit UPDATE, et la clé se lit.
     */
    private static void verifierLaTableEcrite(Connection c, Hote.EcritureDeRoute e, long fin, long tempsMax)
            throws SQLException, Hote.Refuse {
        String t = e.table();
        verifierQueLaTableExiste(c, t, fin, tempsMax);
        if (e.creation()) {
            for (Hote.Colonne col : e.colonnes()) {
                verifierLaColonne(c, t, col, "INSERT", fin, tempsMax);
            }
            return;
        }
        if (e.modification()) {
            for (Hote.Colonne col : e.colonnes().subList(1, e.colonnes().size())) {
                verifierLaColonne(c, t, col, "UPDATE", fin, tempsMax);
            }
            verifierLaColonne(c, t, e.colonnes().get(0), "SELECT", fin, tempsMax);
            return;
        }
        reste(c, fin, tempsMax);
        try (PreparedStatement p = c.prepareStatement(SQL_DE_LA_SUPPRESSION)) {
            p.setString(1, t);
            try (ResultSet r = p.executeQuery()) {
                if (!r.next() || !r.getBoolean(1)) {
                    throw new Hote.Refuse("le role de connexion n'a pas le droit de supprimer dans la table " + t
                            + " (droit DELETE) : le manifeste y supprime ; l'hote refuse de demarrer");
                }
            }
        }
        verifierLaColonne(c, t, e.colonnes().get(0), "SELECT", fin, tempsMax);
    }

    /**
     * les contrôles du démarrage propres à la connexion du badge (brancherLeBadge) : ses droits effectifs, le texte
     * des trois politiques du badge, l'unicité de l'identifiant. Les messages ne disent que des noms du manifeste et
     * du schéma compilé, jamais un texte de la base. Rend, par politique du badge (`nom|commande`), l'empreinte de
     * l'arbre dont le texte a été contrôlé.
     */
    private static Map<String, String> verifierLeBadge(Connection c, Hote.Requete recherche, Hote.Badge badge,
            Attendu attendu, long fin, long tempsMax) throws SQLException, Hote.Refuse {
        Map<String, String> arbres = new HashMap<>();
        String t = recherche.table();
        String login = badge.login();
        // la lecture (la clé et le secret), la création d'un compte (la clé, l'identifiant, le secret), le réhachage (le secret)
        // ; rien d'autre.
        Set<String> attendus = new TreeSet<>(List.of(t + "." + badge.cle() + ":SELECT", t + "." + badge.secret()
                + ":SELECT", t + "." + badge.cle() + ":INSERT", t + "." + login + ":INSERT", t + "." + badge.secret()
                + ":INSERT", t + "." + badge.secret() + ":UPDATE"));
        Set<String> vus = droitsEffectifs(c, attendu, fin, tempsMax);
        if (!vus.equals(attendus)) {
            throw new Hote.Refuse("le role de connexion du badge a, sur les tables du schema, d'autres droits que SELECT sur"
                    + " " + t + "." + badge.cle() + " et " + t + "." + badge.secret() + ", INSERT sur " + t + "."
                    + badge.cle() + ", " + t + "." + login + " et " + t + "." + badge.secret() + ", UPDATE sur " + t + "."
                    + badge.secret() + " (" + vus.size() + " droit(s) vu(s), par lui-meme, PUBLIC ou un role dont il est"
                    + " membre) : l'hote refuse de demarrer");
        }
        for (String nc : new TreeSet<>(POLITIQUES_DU_BADGE)) {
            char commande = nc.charAt(nc.length() - 1);
            Boolean using = commande == 'a' ? null : Boolean.TRUE;
            Boolean check = commande == 'r' ? null : Boolean.TRUE;
            reste(c, fin, tempsMax);
            try (PreparedStatement p = c.prepareStatement(SQL_DE_LA_POLITIQUE_DU_BADGE)) {
                p.setString(1, login);
                p.setString(2, t);
                p.setString(3, nc.substring(0, nc.indexOf('|')));
                try (ResultSet r = p.executeQuery()) {
                    boolean une = r.next();
                    Boolean u = une ? (Boolean) r.getObject(1) : null;
                    Boolean w = une ? (Boolean) r.getObject(2) : null;
                    arbres.put(nc, une ? r.getString(3) : "");
                    if (!une || !java.util.Objects.equals(u, using) || !java.util.Objects.equals(w, check) || r.next()) {
                        throw new Hote.Refuse("le texte de la politique du badge " + nc.substring(0, nc.indexOf('|'))
                                + " sur la table " + t + " n'est pas celui du schema compile (" + login + " egal a"
                                + " app.courriel, et rien d'autre) : l'hote refuse de demarrer");
                    }
                }
            }
        }
        reste(c, fin, tempsMax);
        try (PreparedStatement p = c.prepareStatement(SQL_DE_L_UNICITE)) {
            p.setString(1, t);
            p.setString(2, login);
            try (ResultSet r = p.executeQuery()) {
                if (!r.next() || r.getLong(1) < 1) {
                    throw new Hote.Refuse("l'identifiant " + t + "." + login + " n'est pas UNIQUE dans la base : deux"
                            + " comptes pourraient avoir la meme adresse ; l'hote refuse de demarrer");
                }
            }
        }
        return arbres;
    }

    /** Les droits effectifs du rôle de connexion sur les tables du schéma (SQL_DES_DROITS_DU_BADGE). */
    private static Set<String> droitsEffectifs(Connection c, Attendu attendu, long fin, long tempsMax)
            throws SQLException, Hote.Refuse {
        Set<String> vus = new TreeSet<>();
        reste(c, fin, tempsMax);
        try (PreparedStatement p = c.prepareStatement(SQL_DES_DROITS_DU_BADGE)) {
            p.setString(1, String.join("|", attendu.tables()));
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    vus.add(r.getString(1));
                }
            }
        }
        return vus;
    }

    /**
     * sur la connexion applicative d'un module qui a un badge, au démarrage, ses droits effectifs sur la table du
     * badge ne touchent ni le secret (aucun droit), ni l'écriture de l'identifiant, ni la création d'une ligne (INSERT
     * sur la clé), ni la table entière en lecture ou en écriture. Une ligne `badge` qui nommerait une autre colonne
     * que celle du schéma est vue ici, ou par les droits exacts de la connexion du badge.
     */
    private static void verifierLApplicationDuBadge(Connection c, Hote.Badge badge, Attendu attendu, long fin,
            long tempsMax) throws SQLException, Hote.Refuse {
        String t = badge.table();
        Set<String> interdits = Set.of(t + "." + badge.secret() + ":SELECT", t + "." + badge.secret() + ":INSERT",
                t + "." + badge.secret() + ":UPDATE", t + "." + badge.secret() + ":REFERENCES", t + "." + badge.login()
                + ":INSERT", t + "." + badge.login() + ":UPDATE", t + "." + badge.cle() + ":INSERT", t + ":SELECT",
                t + ":INSERT", t + ":UPDATE");
        for (String d : droitsEffectifs(c, attendu, fin, tempsMax)) {
            if (interdits.contains(d)) {
                throw new Hote.Refuse("le role de connexion applicatif a le droit " + d.substring(d.indexOf(':') + 1)
                        + " sur " + d.substring(0, d.indexOf(':')) + " : il ne doit ni lire ni ecrire le secret du badge,"
                        + " ni ecrire l'identifiant, ni creer un compte ; l'hote refuse de demarrer");
            }
        }
    }

    // ------------------------------------------------------------------ le contrôle (démarrage et chaque appel)

    /** Ce que SQL_CONTROLE a rendu : la ligne `s`, les lignes `t` par table, les lignes `p` par table puis politique. */
    static final class Vu {
        String[] session;
        /** Par table : relkind, propriétaire (ou membre), ENABLE, FORCE. */
        final Map<String, String[]> tables = new HashMap<>();
        /** Par table, puis `nom|commande` : PERMISSIVE, rôles, USING, WITH CHECK, empreintes. */
        final Map<String, Map<String, String[]>> politiques = new HashMap<>();
    }

    static Vu voir(Connection c, String role, String autre, Attendu attendu) throws SQLException {
        Vu v = new Vu();
        try (PreparedStatement p = c.prepareStatement(SQL_CONTROLE)) {
            p.setString(1, role);
            p.setString(2, String.join("|", attendu.tables()));
            p.setString(3, autre == null ? "" : autre);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    String g = r.getString(1);
                    String[] champs = {r.getString(3), r.getString(4), r.getString(5), r.getString(6), r.getString(7),
                        r.getString(8)};
                    if ("s".equals(g)) {
                        v.session = new String[] {r.getString(2), champs[0], champs[1], champs[2], champs[3], champs[4],
                            r.getString(8), r.getString(9), r.getString(10), r.getString(11), r.getString(12),
                            r.getString(13), r.getString(14)};
                    } else if ("t".equals(g)) {
                        v.tables.put(r.getString(2), champs);
                    } else if ("p".equals(g)) {
                        String cle = r.getString(2);
                        int i = cle.indexOf('|');
                        v.politiques.computeIfAbsent(cle.substring(0, i), x -> new HashMap<>()).put(cle.substring(i + 1),
                                champs);
                    }
                }
            }
        }
        return v;
    }

    /**
     * Ce qui ne va pas dans ce que le contrôle a vu, ou null. `empreintes` : celles du démarrage, à comparer (null au
     * démarrage) ; `moi` : la valeur que app.user_id doit encore avoir (après la lecture), ou null. Les noms dits sont
     * ceux du manifeste et du schéma compilé, jamais un texte de la base.
     *
     * `autre`, l'autre rôle (null sans badge) ; `duBadge`, vrai pour la connexion du badge, dont `moi` est la valeur
     * que app.courriel doit avoir (null : vide), app.user_id restant toujours vide. Avec un badge : le rôle de
     * connexion n'est pas membre de l'autre rôle ; la politique du badge vise le rôle du badge seul, toutes les autres
     * le rôle applicatif seul ; le journal de la base est muet ; app.courriel n'est jamais posé sur la connexion
     * applicative.
     */
    static String ecart(Vu v, Attendu attendu, String role, String autre, boolean duBadge,
            Map<String, String> empreintes, String moi) {
        String[] s = v.session;
        if (s == null) {
            return "le controle de la base n'a pas rendu l'etat de la session";
        }
        if (autre != null) {
            if (!"false".equals(s[10])) {
                return "le role de connexion est membre du " + (duBadge ? "role applicatif " : "role du badge ")
                        + Hote.texte(autre) + " (ou ce role n'existe pas) : les deux connexions doivent rester disjointes";
            }
            if (!JOURNAL_MUET.equals(s[12])) {
                return "le journal de la base pourrait ecrire des requetes ou leurs valeurs liees (log_statement,"
                        + " log_min_duration_statement, log_min_duration_sample, log_transaction_sample_rate,"
                        + " log_parameter_max_length_on_error, debug_print_parse, debug_print_rewritten, debug_print_plan"
                        + " ne sont pas ceux qu'exige le badge, ou le module auto_explain est charge : " + JOURNAL_MUET + ")";
            }
        }
        String courriel = s[11] == null ? "" : s[11];
        if (duBadge ? !courriel.equals(moi == null ? "" : moi) : !courriel.isEmpty()) {
            return duBadge ? "app.courriel n'est pas la valeur posee par l'hote (ou n'est pas vide avant la recherche)"
                    : "app.courriel est pose sur la connexion applicative : seul l'hote le pose, sur la connexion du badge";
        }
        if (duBadge && s[5] != null && !s[5].isEmpty()) {
            return "app.user_id est pose sur la connexion du badge : elle ne lit qu'au nom d'une adresse";
        }
        if (!CHEMIN.equals(s[7])) {
            // le search_path n'est jamais posé par l'hôte ; un autre que le sien, changé dans la session par celui qui tient aussi
            // la connexion (SET, RESET, set_config), ferait chercher les opérateurs ailleurs.
            return "le search_path de la session n'est pas celui de l'hote (" + CHEMIN + ") : les operateurs des requetes"
                    + " pourraient ne pas etre ceux de pg_catalog";
        }
        if (!"read committed".equals(s[6])) {
            // La première instruction de la transaction fixe READ COMMITTED ; un niveau changé ensuite (par celui qui tient aussi la
            // connexion) ferait voir au contrôle la photo du début de la transaction.
            return "le niveau d'isolement de la transaction n'est pas READ COMMITTED : le controle et la lecture"
                    + " pourraient ne pas voir le meme etat de la base";
        }
        if (s[0] == null || !s[0].equals(s[1])) {
            return "le role courant n'est pas celui de la session (SET ROLE, ou une fonction SECURITY DEFINER)";
        }
        if (!"0".equals(s[2])) {
            return "le role de connexion, ou un role dont il est membre (directement ou non), est superutilisateur ou a"
                    + " BYPASSRLS : les regles de lecture pourraient ne pas s'appliquer";
        }
        if (!"true".equals(s[3])) {
            return "le role de connexion n'a pas les droits du " + (duBadge ? "role du badge " : "role applicatif ")
                    + Hote.texte(role) + " du manifeste";
        }
        if (!"on".equals(s[4])) {
            return "row_security n'est pas on pour la session";
        }
        if (!duBadge && moi != null && !moi.equals(s[5])) {
            return "app.user_id n'est plus, apres la lecture, la valeur posee par l'hote : la lecture n'etait pas dans la"
                    + " transaction ou il l'a posee";
        }
        for (String t : attendu.tables()) {
            String[] x = v.tables.get(t);
            if (x == null || !"r".equals(x[0])) {
                return "la table " + t + " du schema compile est absente du schema public de la base, ou n'est pas une"
                        + " table";
            }
            if (!"false".equals(x[1])) {
                return "le role de connexion est proprietaire de la table " + t + ", ou membre de son proprietaire : il"
                        + " pourrait retirer la regle de lecture";
            }
            if (!"true".equals(x[2]) || !"true".equals(x[3])) {
                return "la securite par ligne n'est pas active et forcee (ENABLE et FORCE ROW LEVEL SECURITY) sur la"
                        + " table " + t;
            }
        }
        for (String t : attendu.tables()) {
            Set<String> attendues = attendu.politiques().get(t);
            Map<String, String[]> vues = v.politiques.getOrDefault(t, Map.of());
            if (!vues.keySet().equals(attendues)) {
                return "les politiques de la table " + t + " ne sont pas celles du schema compile (" + vues.size()
                        + " dans la base, " + attendues.size() + " attendues)";
            }
            for (String nc : attendues) {
                String[] y = vues.get(nc);
                String nom = nc.substring(0, nc.lastIndexOf('|'));
                char commande = nc.charAt(nc.length() - 1);
                if (!"true".equals(y[0])) {
                    return "la politique " + nom + " de la table " + t + " n'est pas PERMISSIVE (AS RESTRICTIVE)";
                }
                // la politique du badge vise le rôle du badge seul ; toute autre, le rôle applicatif seul. Sans badge (autre null),
                // chacune vise le rôle de la connexion, le rôle applicatif.
                boolean politiqueDuBadge = autre != null && t.equals(TABLE_DU_BADGE) && POLITIQUES_DU_BADGE.contains(nc);
                if (politiqueDuBadge == duBadge ? !"true".equals(y[1]) : !"true".equals(y[5])) {
                    return "la politique " + nom + " de la table " + t + " vise d'autres roles que le "
                            + (politiqueDuBadge ? "role du badge " + Hote.texte(duBadge ? role : autre)
                                    : "role applicatif " + Hote.texte(duBadge ? autre : role));
                }
                boolean using = commande != 'a';
                boolean check = commande == 'a' || commande == 'w';
                if (!String.valueOf(using).equals(y[2]) || !String.valueOf(check).equals(y[3])) {
                    return "la politique " + nom + " de la table " + t + " n'a pas les clauses USING et WITH CHECK que le"
                            + " schema compile lui donne";
                }
                if (empreintes != null && !empreintes.get(t + "|" + nc).equals(y[4])) {
                    return "le texte d'une politique de la table " + t + " n'est plus celui du demarrage : " + nom;
                }
            }
        }
        if (!"0".equals(s[8])) {
            // le code d'un déclencheur ou d'une règle s'exécuterait avec l'écriture, hors de tout contrôle.
            return "un declencheur ou une regle de reecriture est pose sur une table du schema compile (le schema n'en"
                    + " cree aucun) : une ecriture pourrait faire plus que la requete du manifeste";
        }
        if (!"0".equals(s[9])) {
            // une CASCADE (ou SET NULL, SET DEFAULT) supprimerait ou changerait d'autres lignes avec la sienne, hors du nombre de
            // lignes que la base rend ; un héritage ferait lire ou toucher d'autres tables.
            return "une cle etrangere qui agit (ON DELETE ou ON UPDATE autre que RESTRICT ou NO ACTION), ou un heritage"
                    + " (INHERITS, partition), touche une table du schema compile (le schema n'en cree aucun) : une"
                    + " ecriture pourrait toucher d'autres lignes que celle de la requete du manifeste";
        }
        return null;
    }

    /** Le refus d'un appel dont un contrôle ne passe plus : la connexion n'est plus employée. */
    static String change(String raison) {
        return "l'etat de la base ou de la connexion a change depuis le demarrage : " + raison + " ; appel refuse, et la"
                + " connexion n'est plus employee";
    }

    // ------------------------------------------------------------------ le temps

    /**
     * Le temps qui reste avant `fin`, en millisecondes, et le délai du réseau posé à ce temps plus la moitié de la grâce ;
     * Refus `temps` s'il ne reste rien : alors rien n'est envoyé à la base.
     */
    private static long reste(Connection c, long fin, long tempsMax) throws SQLException {
        long r = Math.floorDiv(fin - System.nanoTime(), 1_000_000L);
        if (r < 1) {
            throw new Refus("temps", "temps maximal de l'appel (" + tempsMax + " ms) ecoule : l'hote n'envoie plus rien"
                    + " a la base ; appel refuse, transaction annulee");
        }
        c.setNetworkTimeout(Runnable::run, (int) Math.min(Integer.MAX_VALUE, r + Hote.GRACE / 2));
        return r;
    }

    private long reste() throws SQLException {
        return reste(connexion, fin, tempsMax);
    }

    // ------------------------------------------------------------------ un appel

    /**
     * Ouvre la transaction d'un appel (SQL_LECTURE_SEULE : READ COMMITTED, lecture seule) : `identite`, le texte d'un
     * uuid, ou vide (route sans `connected`), posée à la lecture ; `fin`, l'heure limite de l'appel (System.nanoTime),
     * pour toutes ses instructions. Lève Refus si la connexion est perdue ou en validation automatique, ou si la base
     * refuse ; un refus de cette première instruction rend la connexion perdue.
     */
    void commencer(String identite, long fin) {
        commencer(identite, fin, false);
    }

    /**
     * ouvre la transaction d'un appel qui écrit (SQL_ECRITURE : READ COMMITTED, lecture et écriture) : `identite`, le
     * texte d'un uuid (une route qui écrit est toujours `connected`) ; le reste comme commencer.
     */
    void commencerUneEcriture(String identite, long fin) {
        commencer(identite, fin, true);
    }

    private void commencer(String identite, long fin, boolean ecrit) {
        dernierEtat = null;
        etatDeLInterdit = null;
        validation = VALIDATION_PAS_DEMANDEE;
        this.fin = fin;
        this.moi = identite;
        this.ecriture = ecrit;
        this.enEchec = false;
        this.transaction = null;
        this.vie = null;
        try {
            verifierLaConnexion();
            garder(reste() + GARDE);
            try (Statement s = connexion.createStatement()) {
                if (ecrit) {
                    s.execute(SQL_ECRITURE);
                } else {
                    s.execute(SQL_LECTURE_SEULE);
                }
            } catch (SQLException e) {
                Refus r = refus(e);
                if (perdue) {
                    throw r;
                }
                // La base refuse la première instruction : une transaction laissée ouverte par celui qui tient aussi la
                // connexion, à un autre niveau d'isolement et sa photo prise (25001), ou en échec (25P02), ou la session
                // n'est plus dans l'état du démarrage. Rien n'est lu ; la connexion n'est plus employée.
                perdre(ECART);
                throw new Refus("base", change("la base refuse la premiere instruction de la transaction de l'appel (le"
                        + " niveau d'isolement READ COMMITTED et " + (ecrit ? "la lecture et l'ecriture" : "la lecture seule")
                        + ") : la transaction de l'appel n'est pas"
                        + " neuve (une requete y a deja ete jouee a un autre niveau d'isolement, ou y a echoue), ou la"
                        + " session n'est plus dans l'etat du demarrage"));
            }
        } catch (SQLException e) {
            throw refus(e);
        } catch (Refus e) {
            throw e;
        } catch (RuntimeException e) {
            throw pilote();
        } catch (Error e) {
            throw perdre(e);
        }
    }

    /**
     * Une Error levée pendant un appel : la pile épuisée, que l'hôte comprend pour un appel (il reste sain), ou une
     * erreur de la JVM (il devient malade). Le pilote a pu s'arrêter au milieu d'un échange avec le serveur (une
     * requête envoyée, sa réponse pas lue) : la connexion n'est plus employée ; l'Error suit son chemin.
     */
    private Error perdre(Error e) {
        perdre(INATTENDU);
        return e;
    }

    /** Une connexion perdue n'est plus employée ; une connexion en validation automatique ne l'est plus. */
    private void verifierLaConnexion() throws SQLException {
        if (perdue) {
            throw new Refus("base", PANNE);
        }
        if (connexion.getAutoCommit()) {
            perdre(ECART);
            throw new Refus("base", change("la connexion est en validation automatique (autocommit) : ce que l'hote pose"
                    + " LOCAL n'y tiendrait pas jusqu'a la lecture"));
        }
    }

    /** Refait le contrôle du démarrage, et compare les empreintes des politiques ; refuse l'appel s'il ne passe plus. */
    private void controler(String moiAttendu) throws SQLException {
        reste();
        String e = ecart(voir(connexion, role, autre, attendu), attendu, role, autre, duBadge, empreintes, moiAttendu);
        if (e != null) {
            perdre(ECART);
            throw new Refus("base", change(e));
        }
    }

    /**
     * Joue la requête d'une lecture, entre deux contrôles, sous l'identité de l'appel, et rend ses lignes, chaque valeur
     * contrôlée : UUID, Long, Boolean ou String.
     */
    List<Object[]> lire(Hote.Requete q) {
        return lire(q, null, null, false);
    }

    /**
     * La règle est appliquée comme à toute lecture : la même transaction, la même identité posée par l'hôte, les mêmes
     * contrôles ; le curseur ne fait que retirer des lignes.
     */
    List<Object[]> lire(Hote.Requete q, UUID apres) {
        return lire(q, apres, null, true);
    }

    /**
     * la même, d'une route qui filtre : `filtre`, la valeur du champ, liée par l'hôte autour de la clé
     * (Hote.requeteFiltree : valeur, clé, valeur). Chaque ligne rendue est comparée à cette valeur par l'hôte ensuite.
     */
    List<Object[]> lire(Hote.Requete q, UUID apres, UUID filtre) {
        return lire(q, apres, filtre, true);
    }

    /**
     * `page` : une page. Elle reçoit donc les réglages d'une lecture filtrée : seul l'index de la clé rend les lignes
     * dans l'ordre, quel que soit le jour où ce plan est fait.
     */
    private List<Object[]> lire(Hote.Requete q, UUID apres, UUID filtre, boolean page) {
        boolean ordonnee = filtre != null || page && q.parametres() == 0;
        try {
            verifierLaConnexion();
            if (duBadge) {
                // la connexion du badge ne fait que chercher une adresse.
                throw new Refus("base", "lecture d'une route sur la connexion du badge : refusee, rien n'est lu");
            }
            entrer();
            controler(null);
            poser(page, ordonnee);
            List<Object[]> lignes = lireLaTable(q, apres, filtre);
            temps(page, ordonnee);
            controler(moi);
            return lignes;
        } catch (SQLException e) {
            throw refus(e);
        } catch (Refus e) {
            throw e;
        } catch (RuntimeException e) {
            throw pilote();
        } catch (Error e) {
            throw perdre(e);
        }
    }

    /**
     * sur la connexion du badge seulement, dans la transaction ouverte par commencer (lecture seule, identité vide) :
     * cherche la ligne de l'adresse `courriel` (déjà ramenée à sa forme par l'hôte), entre deux contrôles, sous
     * app.courriel posé LOCAL par l'hôte (la politique du badge ne montre que cette ligne) ; rend ses valeurs (la clé,
     * l'empreinte), contrôlées comme celles d'une lecture, ou null si aucune ligne n'a cette adresse. Plus d'une ligne :
     * refus (l'identifiant est UNIQUE). L'adresse n'entre dans aucun message.
     */
    Object[] chercher(Hote.Requete q, String courriel) {
        try {
            verifierLaConnexion();
            if (!duBadge || ecriture) {
                throw new Refus("base", "recherche d'une adresse hors de la connexion du badge, ou dans une transaction"
                        + " qui ecrit : refusee, rien n'est lu");
            }
            entrer();
            controler(null);
            poserLeCourriel(courriel);
            List<Object[]> lignes = lireLaTable(q, null, null);
            temps(false, true);
            controler(courriel);
            if (lignes.size() > 1) {
                perdre(ECART);
                throw new Refus("base", change("la recherche d'une adresse rend plus d'une ligne : l'identifiant n'est plus"
                        + " UNIQUE, ou la politique du badge n'est plus celle du schema"));
            }
            return lignes.isEmpty() ? null : lignes.get(0);
        } catch (SQLException e) {
            throw refus(e);
        } catch (Refus e) {
            throw e;
        } catch (RuntimeException e) {
            throw pilote();
        } catch (Error e) {
            throw perdre(e);
        }
    }

    /**
     * sur la connexion du badge seulement, dans la transaction ouverte par commencerUneEcriture (identité vide) : joue
     * la création d'un compte ou le réhachage (une écriture faite par l'hôte depuis la ligne `badge`, jamais une
     * route), entre deux contrôles, sous app.courriel posé LOCAL par l'hôte (les politiques du badge n'admettent que
     * la ligne de cette adresse), la borne de la transaction posée avant la requête ; exactement une ligne touchée :
     * aucune est `introuvable`, une politique ou une contrainte qui refuse est `interdit`. Ne valide rien (valider, ou
     * finir). L'adresse n'entre dans aucun message.
     */
    void ecrireLeBadge(Hote.EcritureDeRoute e, Object[] valeurs, String courriel) {
        try {
            verifierLaConnexion();
            if (!duBadge || !ecriture) {
                throw new Refus("base", "ecriture du badge hors de la connexion du badge, ou dans une transaction en lecture"
                        + " seule : refusee, rien n'est ecrit");
            }
            entrer();
            controler(null);
            poserLeCourriel(courriel);
            tempsDUneEcriture(false);
            int n = jouer(e, valeurs);
            tempsDUneEcriture(true);
            controler(courriel);
            if (n > 1) {
                throw new Refus("base", "la base dit avoir touche plus d'une ligne pour une ecriture du badge (une seule"
                        + " attendue) : refusee, transaction annulee");
            }
            if (n == 0) {
                throw new Refus("introuvable", INTROUVABLE);
            }
        } catch (SQLException x) {
            throw refus(x);
        } catch (Refus x) {
            enEchec = true;
            // la requête a pu être jouée, et la base n'a rien refusé : ce refus-ci annule aussi (valider).
            throw x;
        } catch (RuntimeException x) {
            throw pilote();
        } catch (Error x) {
            throw perdre(x);
        }
    }

    /** SQL_POSER_LE_COURRIEL : l'adresse et le temps qui reste, LOCAL ; l'adresse relue. */
    private void poserLeCourriel(String courriel) throws SQLException {
        long r = reste();
        try (PreparedStatement p = connexion.prepareStatement(SQL_POSER_LE_COURRIEL)) {
            p.setString(1, courriel);
            p.setString(2, Long.toString(r));
            try (ResultSet x = p.executeQuery()) {
                if (!x.next() || !courriel.equals(x.getString(1))) {
                    perdre(ECART);
                    throw new Refus("base", "app.courriel n'a pas pris la valeur posee par l'hote : recherche refusee, et la"
                            + " connexion n'est plus employee");
                }
            }
        }
    }

    /**
     * SQL_ENTREE, la deuxième instruction de l'appel : le temps qui reste ; `app.user_id` doit être vide au début de
     * la transaction ; le `search_path` de la session doit être CHEMIN : regardé avant toute requête qui emploie un
     * opérateur, le contrôle compris).
     */
    private void entrer() throws SQLException {
        long r = reste();
        try (PreparedStatement p = connexion.prepareStatement(SQL_ENTREE)) {
            p.setString(1, Long.toString(r));
            try (ResultSet x = p.executeQuery()) {
                boolean ligne = x.next();
                String avant = ligne ? x.getString(2) : null;
                String chemin = ligne ? x.getString(3) : null;
                if (!CHEMIN.equals(chemin)) {
                    perdre(ECART);
                    throw new Refus("base", change("le search_path de la session n'est plus celui de l'hote (" + CHEMIN
                            + ")"));
                }
                if (avant != null && !avant.isEmpty()) {
                    perdre(ECART);
                    throw new Refus("base", "app.user_id est deja pose au debut de la transaction : seul l'hote le"
                            + " pose ; appel refuse, et la connexion n'est plus employee");
                }
            }
        }
    }

    /** SQL_POSER (SQL_POSER_UNE_PAGE pour une page ou une écriture, SQL_POSER_UN_FILTRE si elle est filtrée, ou sans paramètre) : l'identité et le temps, LOCAL ; l'identité relue. */
    private void poser(boolean page, boolean filtree) throws SQLException {
        long r = reste();
        try (PreparedStatement p = filtree ? connexion.prepareStatement(SQL_POSER_UN_FILTRE)
                : page ? connexion.prepareStatement(SQL_POSER_UNE_PAGE)
                : connexion.prepareStatement(SQL_POSER)) {
            p.setString(1, moi);
            p.setString(2, Long.toString(r));
            try (ResultSet x = p.executeQuery()) {
                if (!x.next() || !moi.equals(x.getString(1))) {
                    perdre(ECART);
                    throw new Refus("base", "app.user_id n'a pas pris la valeur posee par l'hote : appel refuse, et la"
                            + " connexion n'est plus employee");
                }
            }
        }
    }

    /** SQL_TEMPS (SQL_TEMPS_D_UNE_PAGE, SQL_TEMPS_D_UN_FILTRE) : le temps qui reste, LOCAL, avant le contrôle d'après la requête. */
    private void temps(boolean page, boolean filtree) throws SQLException {
        long r = reste();
        try (PreparedStatement p = filtree ? connexion.prepareStatement(SQL_TEMPS_D_UN_FILTRE)
                : page ? connexion.prepareStatement(SQL_TEMPS_D_UNE_PAGE)
                : connexion.prepareStatement(SQL_TEMPS)) {
            p.setString(1, Long.toString(r));
            try (ResultSet x = p.executeQuery()) {
                x.next();
            }
        }
    }

    /**
     * SQL_TEMPS_D_UNE_ECRITURE : le temps qui reste, et la borne que la base met elle-même à la transaction qui attend
     * la fin de l'appel (ce temps, la grâce et la marge). `jouee` : après la requête, SQL_TEMPS_APRES_UNE_ECRITURE.
     */
    private void tempsDUneEcriture(boolean jouee) throws SQLException {
        long r = reste();
        try (PreparedStatement p = jouee ? connexion.prepareStatement(SQL_TEMPS_APRES_UNE_ECRITURE)
                : connexion.prepareStatement(SQL_TEMPS_D_UNE_ECRITURE)) {
            p.setString(1, Long.toString(r));
            p.setString(2, Long.toString(r + Hote.GRACE + MARGE_DE_LA_TRANSACTION));
            try (ResultSet x = p.executeQuery()) {
                boolean une = x.next();
                transaction = une ? x.getString(3) : null;
                vie = une ? x.getString(4) : null;
            }
        }
    }

    /**
     * joue la requête d'une écriture (une ligne `ecriture` du manifeste), entre deux contrôles, sous l'identité de
     * l'appel, dans la transaction ouverte par commencerUneEcriture ; `valeurs` : une par `?` de la requête, dans son
     * ordre (EcritureDeRoute.liees) (UUID, Long, Boolean ou String), liées en paramètres. Contrôle le nombre de lignes
     * touchées : une création en touche exactement une, une suppression ou une modification une au plus, et aucune est
     * `introuvable`. Ne valide rien : la transaction se ferme après l'appel (valider, ou finir).
     */
    void ecrire(Hote.EcritureDeRoute e, Object[] valeurs) {
        try {
            verifierLaConnexion();
            if (!ecriture || duBadge) {
                // L'hôte n'appelle ecrire que dans la transaction d'une écriture ; une lecture n'écrit jamais ; la connexion du badge
                // n'écrit que par ecrireLeBadge, jamais une route.
                throw new Refus("base", "ecriture demandee dans la transaction d'une lecture (en lecture seule) : appel"
                        + " refuse, rien n'est ecrit");
            }
            entrer();
            controler(null);
            poser(true, false);
            tempsDUneEcriture(false);
            int n = jouer(e, valeurs);
            tempsDUneEcriture(true);
            controler(moi);
            if (e.creation() ? n != 1 : n > 1) {
                throw new Refus("base", "la base dit avoir touche un autre nombre de lignes que celui de la requete (une"
                        + " creation en ecrit une, une suppression ou une modification une au plus) : appel refuse, transaction annulee");
            }
            if (n == 0) {
                throw new Refus("introuvable", INTROUVABLE);
            }
        } catch (SQLException x) {
            throw refus(x);
        } catch (Refus x) {
            enEchec = true;
            // la requête a pu être jouée, et la base n'a rien refusé : ce refus-ci annule aussi (valider).
            throw x;
        } catch (RuntimeException x) {
            throw pilote();
        } catch (Error x) {
            throw perdre(x);
        }
    }

    /**
     * La requête d'une écriture, ses valeurs liées une à une selon le type de leur colonne ; rend le nombre de lignes.
     */
    private int jouer(Hote.EcritureDeRoute ecritureDeRoute, Object[] valeurs) throws SQLException {
        List<Hote.Colonne> colonnes = ecritureDeRoute.liees();
        if (valeurs == null || valeurs.length != colonnes.size()) {
            throw new Refus("base", "l'ecriture de " + ecritureDeRoute.table() + " recoit "
                    + (valeurs == null ? 0 : valeurs.length) + " valeur(s), sa requete en lie " + colonnes.size()
                    + " : appel refuse, rien n'est ecrit");
        }
        reste();
        try (PreparedStatement p = connexion.prepareStatement(ecritureDeRoute.sql())) {
            for (int k = 0; k < valeurs.length; k++) {
                Object v = valeurs[k];
                char g = colonnes.get(k).type().genre();
                if (g == 'U' && v instanceof UUID) {
                    p.setObject(k + 1, v);
                } else if (g == 'I' && v instanceof Long) {
                    p.setLong(k + 1, (Long) v);
                } else if (g == 'B' && v instanceof Boolean) {
                    p.setBoolean(k + 1, (Boolean) v);
                } else if (g == 'T' && v instanceof String) {
                    p.setString(k + 1, (String) v);
                } else {
                    throw new Refus("base", "la valeur de la colonne " + colonnes.get(k).nom() + " de "
                            + ecritureDeRoute.table() + " n'est pas du type de sa colonne : appel refuse, rien n'est ecrit");
                }
            }
            try {
                return p.executeUpdate();
            } catch (SQLException x) {
                throw refusDeLEcriture(x);
            }
        }
    }

    /**
     * vrai si cet SQLSTATE, levé par le COMMIT d'une écriture, ne peut venir que d'une réponse d'erreur du serveur à
     * ce COMMIT ; PostgreSQL a alors annulé la transaction (une erreur après l'écriture de la validation n'est jamais
     * rendue comme une erreur : elle arrête le serveur, la connexion est coupée). Ce sont la classe 23 (une contrainte
     * différée), la classe 40 sauf 40003 (statement_completion_unknown : l'issue est inconnue par définition) et 57014
     * (l'annulation, statement_timeout compris). Lu dans le pilote 42.7.15, octet par octet (javap sur les 486 classes
     * du jar, chaque référence à un champ de PSQLState) : aucun de ces codes n'y est levé par le pilote lui-même ;
     * d'autres le sont (XX000 pour une réponse inattendue, 22023, 25P02, 55000...), y compris après l'envoi du COMMIT :
     * l'issue est alors inconnue. Un autre pilote, ou une autre version, se relit avant de changer ce choix.
     */
    static boolean refusDuServeur(String etat) {
        return etat != null && etat.length() == 5
                && (etat.startsWith("23") || etat.startsWith("40") && !etat.equals("40003") || etat.equals("57014"));
    }

    /**
     * Le refus d'une erreur de la base pendant la requête d'une écriture : une connexion coupée (PANNE) ou le temps
     * maximal (57014), comme refus ; une règle d'accès (42501 : WITH CHECK d'une création ou d'une modification) ou une contrainte du schéma
     * (classe 23 : clé étrangère, unicité, NOT NULL, CHECK ; ou ON DELETE RESTRICT d'une suppression) : `interdit`, d'un
     * seul message, sans dire laquelle ; toute autre : le refus de l'écriture.
     */
    private Refus refusDeLEcriture(SQLException e) {
        String etat = e.getSQLState();
        enEchec = true;
        if (etat != null && (etat.equals("42501") || etat.startsWith("23")) && !coupee(e)) {
            if (dernierEtat == null) {
                dernierEtat = etat;
            }
            etatDeLInterdit = etat;
            return new Refus("interdit", INTERDIT);
        }
        return refus(e);
    }

    /**
     * valide la transaction d'un appel qui écrit (COMMIT), après l'appel, sur le fil de l'hôte, sous le délai du
     * réseau du temps qui reste (au moins la moitié de la grâce). Une connexion perdue : rien n'est validé (PANNE). La
     * base répond au COMMIT par une erreur que seul le serveur lève (refusDuServeur : classe 23, classe 40 sauf 40003,
     * 57014) : elle n'a rien validé (PostgreSQL annule une transaction dont le COMMIT échoue) ; la transaction est
     * fermée (finir). Le COMMIT reste sans réponse (la connexion coupée) : l'issue est inconnue (INCONNUE). Toute
     * autre erreur (le pilote a pu la lever lui-même, après l'envoi du COMMIT), ou une exception inattendue du pilote :
     * l'issue est inconnue aussi (INCONNUE_ERREUR, INCONNUE) ; dans ces cas la connexion n'est plus employée, et
     * rien n'est rejoué. Une Error suit son chemin, la connexion perdue. Sur tout refus, la transaction est fermée ici
     * (finir : un ROLLBACK après un COMMIT déjà joué par la base n'y change rien).
     *
     * un commit() qui revient sans erreur ne prouve pas que la base a validé. Sur une transaction en échec, PostgreSQL
     * annule et répond ROLLBACK, sans erreur ; sur une transaction déjà fermée, le pilote n'envoie rien. Le pilote
     * 42.7.15 tait les deux (joué : W48 à W48d, vus FAITE sans aucune ligne avant cette correction ; l'erreur que
     * 42.2.11 levait alors a été retirée par 42.2.12). Deux gardes, avant tout COMMIT : aucune instruction de cette
     * transaction n'a été refusée (enEchec) ; la base elle-même dit que la transaction ouverte est celle qui a écrit
     * (SQL_DE_LA_TRANSACTION, comparé au numéro lu après la requête d'écriture). Sinon : PAS_PARTIE, et
     * TRANSACTION_EN_ECHEC.
     */
    void valider() {
        validation = VALIDATION_PAS_PARTIE;
        if (perdue) {
            finir();
            throw new Refus("base", PANNE);
        }
        if (!ecriture) {
            finir();
            throw new Refus("base", "validation demandee pour la transaction d'une lecture : rien n'est valide");
        }
        if (enEchec) {
            finir();
            throw new Refus("base", TRANSACTION_EN_ECHEC);
        }
        String ouverte = null;
        try {
            long r = Math.max(0, Math.floorDiv(fin - System.nanoTime(), 1_000_000L));
            connexion.setNetworkTimeout(Runnable::run, (int) Math.min(Integer.MAX_VALUE, r + Hote.GRACE / 2));
            // Deux demandes, la question et le COMMIT : chacune a tout son délai du réseau, et pas plus à elles deux.
            garder(2 * (r + Hote.GRACE / 2));
            try (Statement s = connexion.createStatement(); ResultSet x = s.executeQuery(SQL_DE_LA_TRANSACTION)) {
                ouverte = x.next() ? x.getString(1) : null;
            }
        } catch (SQLException e) {
            // Le COMMIT n'est pas parti : la transaction est fermée sans rien valider.
            Refus r = refus(e);
            if (!perdue && !r.genre.equals("temps")) {
                // La base refuse une simple lecture de cette transaction (25P02 : elle est en échec), et aucune
                // instruction de l'hôte n'y a échoué : quelqu'un d'autre s'est servi de la connexion.
                perdre(ECART);
                r = new Refus("base", TRANSACTION_EN_ECHEC);
            }
            finir();
            throw r;
        } catch (RuntimeException e) {
            perdre(INATTENDU);
            finir();
            throw new Refus("base", PILOTE_ECRITURE);
        } catch (Error e) {
            throw perdre(e);
        }
        if (transaction == null || !transaction.equals(ouverte)) {
            perdre(ECART);
            finir();
            throw new Refus("base", TRANSACTION_EN_ECHEC);
        }
        validation = VALIDATION_INCONNUE;
        try {
            connexion.commit();
        } catch (SQLException e) {
            if (dernierEtat == null) {
                dernierEtat = String.valueOf(e.getSQLState());
            }
            if (coupee(e)) {
                perdre(COUPURE);
                finir();
                throw new Refus("base", INCONNUE);
            }
            if (!refusDuServeur(e.getSQLState())) {
                // une erreur que le pilote a pu lever lui-même, le COMMIT déjà parti : l'issue est inconnue (la base a pu valider).
                // Jamais « rien n'est écrit », jamais rejouée.
                perdre(INATTENDU);
                finir();
                throw new Refus("base", INCONNUE_ERREUR);
            }
            validation = VALIDATION_REFUSEE;
            finir();
            if ("57014".equals(e.getSQLState())) {
                throw new Refus("temps", "temps maximal de l'appel (" + tempsMax + " ms) depasse pendant la validation"
                        + " de l'ecriture (statement_timeout) : rien n'est ecrit ; appel refuse");
            }
            throw new Refus("base", "la base refuse de valider l'ecriture : rien n'est ecrit ; appel refuse");
        } catch (RuntimeException e) {
            perdre(INATTENDU);
            finir();
            throw new Refus("base", INCONNUE);
        } catch (Error e) {
            throw perdre(e);
        }
        validation = VALIDATION_FAITE;
        relacher();
    }

    String numeroDeLaTransaction() {
        return transaction;
    }

    /**
     *  ce que la base disait d'elle-même pendant cette écriture (SQL_D_UNE_ISSUE, la seconde colonne), ou null.
     */
    String vieDeLaBase() {
        return vie;
    }

    // ce que l'hôte écrit au journal d'une validation dont la réponse s'était perdue. Les textes sont fixes.
    static final String APRES_COUP_VALIDEE = "validee";
    static final String APRES_COUP_ANNULEE = "annulee";
    static final String APRES_COUP_EN_COURS = "inconnue (la base la dit encore en cours)";
    static final String APRES_COUP_TROP_VIEILLE = "inconnue (la base n'a plus son numero : trop vieux)";
    static final String APRES_COUP_ARRET_BRUTAL = "inconnue (la base s'est arretee brutalement depuis : le numero a pu resservir)";
    static final String APRES_COUP_SANS_REPONSE = "inconnue (la base n'a pas repondu a la question)";

    /**
     * demande une fois à la base, sur cette connexion neuve et avant tout appel, ce qu'est devenue la transaction de
     * ce numéro, et rend un des textes APRES_COUP_*. Ne lève rien, sauf une Error, qui suit son chemin. Une connexion
     * coupée pendant la question est perdue : l'appelant (Hote.baseDeLAppel) la repose alors sur la suivante. `ms` :
     * le temps qui reste à l'appel, dont elle fait partie. `vie` : vieDeLaBase de la connexion qui a écrit.
     */
    String issueApresCoup(String numero, String vie, long ms) {
        long temps = Math.max(1, Math.min(TEMPS_DE_LA_QUESTION, ms));
        fin = System.nanoTime() + temps * 1_000_000L;
        String dit;
        try {
            verifierLaConnexion();
            garder(temps + GARDE);
            dit = demanderLIssue(connexion, numero, vie, (int) temps);
        } catch (Refus e) {
            return APRES_COUP_SANS_REPONSE;
        } catch (SQLException e) {
            if (coupee(e)) {
                perdre(COUPURE);
            }
            // Elle l'avait donné : l'arrêt brutal l'a oublié, et une écriture validée ne s'oublie pas. Rien n'a été validé.
            dit = "22023".equals(e.getSQLState()) ? APRES_COUP_ANNULEE : APRES_COUP_SANS_REPONSE;
        } catch (RuntimeException e) {
            perdre(INATTENDU);
            dit = APRES_COUP_SANS_REPONSE;
        } catch (Error e) {
            throw perdre(e);
        }
        finir();
        return dit;
    }

    /** La question de issueApresCoup, sur cette connexion : tout ce qui n'est pas une réponse connue est un doute. */
    static String demanderLIssue(Connection c, String numero, String vie, int ms) throws SQLException {
        c.setNetworkTimeout(Runnable::run, ms);
        try (PreparedStatement p = c.prepareStatement(SQL_D_UNE_ISSUE)) {
            p.setString(1, numero);
            try (ResultSet r = p.executeQuery()) {
                if (!r.next()) {
                    return APRES_COUP_SANS_REPONSE;
                }
                String etat = r.getString(1);
                if (etat == null) {
                    return APRES_COUP_TROP_VIEILLE;
                }
                switch (etat) {
                    case "committed":
                        return vie != null && vie.equals(r.getString(2)) ? APRES_COUP_VALIDEE : APRES_COUP_ARRET_BRUTAL;
                    case "aborted":
                        return APRES_COUP_ANNULEE;
                    case "in progress":
                        return APRES_COUP_EN_COURS;
                    default:
                        return APRES_COUP_SANS_REPONSE;
                }
            }
        }
    }

    private List<Object[]> lireLaTable(Hote.Requete q, UUID apres, UUID filtre) throws SQLException {
        if (filtre != null && q.parametres() != 3) {
            throw new Refus("base", "un filtre sur une requete qui n'en a pas : refusee, rien n'est lu");
        }
        reste();
        // La recherche d'une adresse (plafond 1) lit au-delà d'une ligne : c'est chercher qui juge, et qui ferme.
        int plafond = duBadge ? Hote.LIGNES_PAR_LECTURE : q.plafond();
        try (PreparedStatement p = connexion.prepareStatement(q.sql())) {
            p.setMaxRows(plafond + 1);
            for (int k = 1; k <= q.parametres(); k++) {
                p.setObject(k, filtre != null && k != 2 ? filtre : apres == null ? LA_PLUS_PETITE_CLE : apres);
            }
            try (ResultSet r = p.executeQuery()) {
                List<Hote.Colonne> colonnes = q.colonnes();
                ResultSetMetaData md = r.getMetaData();
                if (md.getColumnCount() != colonnes.size()) {
                    throw new Refus("base", "la base rend " + md.getColumnCount() + " colonne(s) pour la lecture de "
                            + q.table() + ", la requete en demande " + colonnes.size() + " : appel refuse");
                }
                for (int k = 0; k < colonnes.size(); k++) {
                    Hote.Colonne col = colonnes.get(k);
                    if (!col.nom().equals(md.getColumnLabel(k + 1))
                            || !typeDuPilote(col.type().genre()).equals(md.getColumnTypeName(k + 1))) {
                        throw new Refus("base", "la colonne " + (k + 1) + " rendue par la base pour la lecture de "
                                + q.table() + " n'est pas " + col.nom() + " de type " + typeDuPilote(col.type().genre())
                                + " : appel refuse");
                    }
                }
                List<Object[]> lignes = new ArrayList<>();
                while (r.next()) {
                    if (lignes.size() == plafond) {
                        throw new Refus("base", "la lecture de " + q.table() + " rend plus de " + plafond
                                + " lignes visibles : l'hote refuse l'appel, sans tronquer");
                    }
                    Object[] v = new Object[colonnes.size()];
                    for (int k = 0; k < colonnes.size(); k++) {
                        v[k] = valeur(r, k + 1, q, colonnes.get(k));
                    }
                    lignes.add(v);
                }
                return lignes;
            }
        }
    }

    private static Object valeur(ResultSet r, int k, Hote.Requete q, Hote.Colonne col) throws SQLException {
        Hote.TypeDeColonne t = col.type();
        switch (t.genre()) {
            case 'U': {
                UUID u = r.getObject(k, UUID.class);
                if (u == null) {
                    throw faute(q, col, "valeur absente (NULL)");
                }
                return u;
            }
            case 'I': {
                long v = r.getLong(k);
                if (r.wasNull()) {
                    throw faute(q, col, "valeur absente (NULL)");
                }
                if (t.borne() && (v < t.min() || v > t.max())) {
                    throw faute(q, col, "hors des bornes de " + t.ecrit());
                }
                return v;
            }
            case 'B': {
                boolean v = r.getBoolean(k);
                if (r.wasNull()) {
                    throw faute(q, col, "valeur absente (NULL)");
                }
                return v;
            }
            default: {
                // Les octets que la base a envoyés, tels quels (pgjdbc ne les copie pas), mesurés AVANT d'être décodés : au plus 4
                // octets par caractère en UTF-8, un texte plus long que 4 fois sa borne est refusé sans être décodé. Un texte est
                // toujours borné (Hote.typeDeColonne : Text<a..b>, Email). Le pilote a déjà chargé la réponse entière, jusqu'à 101
                // lignes : c'est leur somme qui compte pour la mémoire.
                byte[] b = r.getBytes(k);
                if (b == null) {
                    throw faute(q, col, "valeur absente (NULL)");
                }
                if (b.length > 4L * t.max()) {
                    throw faute(q, col, "hors des bornes de " + t.ecrit());
                }
                String s;
                try {
                    // Décodage strict : une suite d'octets qui n'est pas de l'UTF-8 est refusée, rien n'est remplacé.
                    s = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString();
                } catch (CharacterCodingException e) {
                    throw faute(q, col, "texte mal forme");
                }
                if (s.indexOf('\0') >= 0) {
                    throw faute(q, col, "texte mal forme");
                }
                long n = s.codePointCount(0, s.length());
                if (n < t.min() || n > t.max()) {
                    throw faute(q, col, "hors des bornes de " + t.ecrit());
                }
                return s;
            }
        }
    }

    private static Refus faute(Hote.Requete q, Hote.Colonne col, String quoi) {
        return new Refus("base", "la base rend, pour la colonne " + col.nom() + " de la table " + q.table() + ", une"
                + " valeur que le manifeste n'admet pas (" + quoi + ") : appel refuse");
    }

    /**
     * Ferme la transaction de l'appel : ROLLBACK, toujours pour une lecture, et pour une écriture que l'hôte ne valide
     * pas, sous le délai du réseau du temps qui reste plus un quart de la grâce. Ne lève rien, sauf une Error, qui suit son
     * chemin ; tout échec, Error comprise, rend la connexion perdue. La garde s'arrête ici.
     */
    void finir() {
        try {
            annuler();
        } finally {
            relacher();
        }
    }

    private void annuler() {
        try {
            long r = Math.max(0, Math.floorDiv(fin - System.nanoTime(), 1_000_000L));
            connexion.setNetworkTimeout(Runnable::run, (int) Math.min(Integer.MAX_VALUE, r + Hote.GRACE / 4));
        } catch (SQLException e) {
            perdre(coupee(e) ? COUPURE : INATTENDU);
        } catch (RuntimeException e) {
            perdre(INATTENDU);
        } catch (Error e) {
            throw perdre(e);
        }
        try {
            connexion.rollback();
        } catch (SQLException e) {
            if (dernierEtat == null) {
                dernierEtat = String.valueOf(e.getSQLState());
            }
            perdre(coupee(e) ? COUPURE : INATTENDU);
        } catch (RuntimeException e) {
            perdre(INATTENDU);
        } catch (Error e) {
            throw perdre(e);
        }
    }

    /** Vrai si l'erreur dit une connexion coupée (SQLSTATE 08..., 57P...), ou si la connexion est fermée. */
    private boolean coupee(SQLException e) {
        String etat = e.getSQLState();
        if (etat != null && (etat.startsWith("08") || etat.startsWith("57P"))) {
            return true;
        }
        try {
            return connexion.isClosed();
        } catch (SQLException | RuntimeException x) {
            return true;
        }
    }

    /**
     * Abandonne la connexion : l'hôte est malade, un fil d'appel tourne peut-être encore dessus. Connection.abort ferme la
     * connexion sans attendre ce fil. Ne lève rien.
     */
    void abandonner() {
        relacher();
        perdre(ABANDON);
        try {
            connexion.abort(Runnable::run);
        } catch (SQLException | RuntimeException e) {
            // Rien de plus à faire : la connexion n'est plus employée.
        }
    }

    /** Une exception inattendue du pilote (ou de l'hôte) : message fixe, la connexion n'est plus employée. */
    private Refus pilote() {
        perdre(INATTENDU);
        return new Refus("base", ecriture ? PILOTE_ECRITURE : PILOTE);
    }

    /** Le refus d'une erreur de la base : le temps maximal (57014), une connexion coupée (perdue), ou un refus. */
    private Refus refus(SQLException e) {
        String etat = e.getSQLState();
        enEchec = true;
        if (dernierEtat == null) {
            dernierEtat = String.valueOf(etat);
        }
        if (coupee(e)) {
            // 08S01 (COMMUNICATION_ERROR du pilote) : l'échange rompu au milieu d'une réponse, entre autres quand elle dépasse
            // maxResultBuffer (une valeur hors de ses bornes) ; ce n'est pas sûrement une panne : pas de reconnexion automatique
            // (échec fermé).
            perdre("08S01".equals(etat) ? ECART : COUPURE);
            return new Refus("base", PANNE);
        }
        if ("57014".equals(etat)) {
            return new Refus("temps", "temps maximal de l'appel (" + tempsMax + " ms) depasse pendant "
                    + (ecriture ? "l'ecriture" : "la lecture") + " de la base (statement_timeout) : appel refuse,"
                    + " transaction annulee");
        }
        return new Refus("base", ecriture ? "la base refuse l'ecriture : appel refuse, transaction annulee, rien n'est"
                + " ecrit" : "la base refuse la lecture : appel refuse, transaction annulee");
    }
}
