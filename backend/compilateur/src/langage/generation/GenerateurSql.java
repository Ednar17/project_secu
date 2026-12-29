package langage.generation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import langage.Limites;
import langage.securite.S009ChampDAutorite;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Type;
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
 * Produit schema.sql pour PostgreSQL à partir du modèle vérifié.
 *
 * NON TESTÉ CONTRE UN VRAI POSTGRESQL par ce compilateur : le fichier le dit dans son
 * en-tête, le rapport aussi. Il est écrit pour s'installer dans une base vide par
 * `psql -v ON_ERROR_STOP=1 -f schema.sql` (PostgreSQL 13 ou plus, aucune extension).
 *
 * Règles du générateur :
 *  - tout tient dans UNE transaction ; aucune table n'est créée « si elle manque » ;
 *  - ENABLE puis FORCE ROW LEVEL SECURITY juste après chaque CREATE TABLE ;
 *  - toute table est écrite avec son schéma ("public"."Note") : jamais une table du système ;
 *  - tout nom que le générateur invente (contrainte, index de clé, politique, alias) contient
 *    un « $ », qu'aucun nom du source ne peut contenir : aucune collision possible avec une
 *    table que l'auteur nommerait « Note_pkey » ;
 *  - un rôle applicatif sans privilège, qui ne reçoit que des droits PAR COLONNE : jamais
 *    SELECT sur une colonne Secret, jamais INSERT ni UPDATE sur un champ d'autorité (S009),
 *    jamais UPDATE sur une clé ;
 *  - chaque politique a un FOR explicite : read donne SELECT (USING) ; write donne
 *    INSERT (WITH CHECK) et UPDATE (USING et WITH CHECK) ; delete donne DELETE (USING) ;
 *  - le USING d'un UPDATE ou d'un DELETE est (règle de lecture finale) AND (la règle) : on ne
 *    modifie ni ne supprime une ligne qu'on ne peut pas lire ;
 *  - aucun texte du source n'est recopié : les noms passent par Sql.identifiant,
 *    les nombres sont réécrits depuis leur valeur, les expressions depuis l'arbre,
 *    toujours entre parenthèses ;
 *  - `me` devient NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid : variable
 *    absente ou vide donne NULL, et une comparaison avec NULL refuse. Jamais de
 *    COALESCE ni de IS DISTINCT FROM, qui changeraient ce NULL en oui ou en non.
 *
 * La sortie ne dépend que du source : pas de date, pas d'ordre de table de hachage.
 * Sa taille est bornée (Tampon) : un source d'un mégaoctet ne peut pas en produire des centaines.
 */
public final class GenerateurSql {

    /** Première ligne de tout schema.sql produit : sert à reconnaître nos propres fichiers. */
    public static final String MARQUEUR = "-- langage:genere schema.sql";

    /** Le rôle applicatif créé par le schéma quand l'option --role n'est pas donnée. */
    public static final String ROLE_APPLICATIF = "app";

    /** Des noms que PostgreSQL réserve ou qui désignent un compte trop puissant : jamais pour le rôle applicatif. */
    private static final List<String> ROLES_REFUSES = List.of("postgres", "public", "none");

    /**
     * Dit pourquoi ce nom ne peut pas être celui du rôle applicatif, ou rend null s'il convient.
     * Mêmes règles que les identifiants du langage (lettres ASCII, chiffres, souligné, pas de chiffre
     * en tête, 63 caractères au plus) : le nom ne peut donc porter ni guillemet, ni apostrophe, ni espace.
     */
    public static String refusDuRole(String nom) {
        String refus = refusDeLaForme(nom);
        if (refus != null) {
            return refus;
        }
        // Ces noms sont ceux que le schéma tire du rôle applicatif d'une autre application du même serveur.
        String minuscules = nom.toLowerCase(java.util.Locale.ROOT);
        for (String fin : new String[] {roleDuBadge(""), roleDeLEtat("")}) {
            if (minuscules.endsWith(fin)) {
                return "Le nom du rôle ne peut pas finir par `" + fin + "` : c'est ainsi que se nomment les rôles de l'hôte "
                        + "(badge, état partagé), et une autre application du même serveur PostgreSQL peut déjà avoir celui-ci.";
            }
        }
        return null;
    }

    /** La même chose pour un nom que le compilateur tire lui-même (roleDuBadge, roleDeLEtat) : la forme seule. */
    public static String refusDeLaForme(String nom) {
        if (nom == null || nom.isEmpty()) {
            return "Le nom du rôle est vide.";
        }
        if (nom.length() > Limites.LONGUEUR_MAX_IDENTIFIANT) {
            return "Le nom du rôle dépasse " + Limites.LONGUEUR_MAX_IDENTIFIANT + " caractères.";
        }
        for (int k = 0; k < nom.length(); k++) {
            char ch = nom.charAt(k);
            boolean lettre = (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || ch == '_';
            boolean chiffre = ch >= '0' && ch <= '9';
            if (!(lettre || (chiffre && k > 0))) {
                return "Le nom du rôle suit les règles des identifiants du langage : lettres sans accent, chiffres "
                        + "et `_`, sans chiffre en tête.";
            }
        }
        String minuscules = nom.toLowerCase(java.util.Locale.ROOT);
        if (minuscules.startsWith("pg_")) {
            return "Le nom du rôle ne peut pas commencer par `pg_` : ce préfixe est celui des rôles internes de PostgreSQL.";
        }
        if (ROLES_REFUSES.contains(minuscules)) {
            return "Le nom du rôle ne peut pas être `" + minuscules + "` : c'est un nom réservé par PostgreSQL, ou "
                    + "celui de son administrateur.";
        }
        return null;
    }

    /** La phrase exigée, identique dans schema.sql et dans le rapport. */
    public static final String PHRASE_ROLE = "L'application ne doit JAMAIS se connecter en superutilisateur ni en "
            + "propriétaire des tables (sinon les règles ne s'appliquent pas).";

    public static final String COMMANDE_D_INSTALLATION = "psql -v ON_ERROR_STOP=1 -f schema.sql";

    /**
     * Le réglage de session par lequel celui qui installe dit, à `admis`, que les membres déjà en place des rôles du badge et
     * de l'état sont ceux de cette application (une seconde base, une réinstallation) ; `Hote regles`, qui annule tout, le pose.
     */
    public static final String REGLAGE_DES_MEMBRES = "langage.roles_avec_membres";

    /**
     * Le premier ordre de la transaction. Un nom sans schéma (un opérateur, un type) ne se cherche
     * que dans le catalogue de PostgreSQL, jamais dans un schéma où quelqu'un aurait posé un homonyme ; `pg_temp`, nommé,
     * passe en dernier. Les politiques, les CHECK et les index gardent la fonction trouvée ce jour-là, pour toujours.
     */
    public static final String CHEMIN_DE_RECHERCHE = "SET LOCAL search_path = pg_catalog, pg_temp;";

    /** L'utilisateur courant, ou NULL s'il n'y en a pas. */
    static final String MOI = "NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid";

    /** `connected` : il y a un utilisateur courant. Sans lui la comparaison répond faux : c'est fermé. */
    static final String CONNECTE = "(" + MOI + " IS NOT NULL)";

    /**
     * le nom du rôle du badge, tiré de celui du rôle applicatif. Le compilateur refuse un rôle applicatif dont ce nom
     * dépasserait 63 caractères quand le source a un bloc `badge`.
     */
    public static String roleDuBadge(String role) {
        return role + "_badge";
    }

    /**
     * le nom du rôle de l'état partagé (sessions, compteurs, jetons d'appareil), tiré de même ; plus court que celui
     * du badge, dont la longueur est déjà contrôlée.
     */
    public static String roleDeLEtat(String role) {
        return role + "_etat";
    }

    public static final String VARIABLE_DE_L_ADRESSE = "app.courriel";
    /** Écrits un par un : aucune classe ni plage, dont le sens dépendrait d'une collation. */
    static final String CARACTERES_D_UN_IDENTIFIANT = "!\"#$%&'()*+,-./0123456789:;<=>?@[\\]^_`"
            + "abcdefghijklmnopqrstuvwxyz{|}~";
    public static final String POLITIQUE_DU_BADGE = "badge$1";
    public static final String POLITIQUE_DE_LA_CREATION = "badge$2";
    public static final String POLITIQUE_DU_REHACHAGE = "badge$3";

    /** La condition de la politique du badge : la ligne de l'adresse posée par l'hôte, aucune sans elle. */
    public static String conditionDuBadge(InfoChamp login) {
        return Sql.identifiant(login.nom()) + " = NULLIF(pg_catalog.current_setting('" + VARIABLE_DE_L_ADRESSE + "', true), '')";
    }

    private final Modele modele;
    /** le bloc `badge` résolu, ou null. */
    private final Modele.InfoBadge badge;
    private final Tampon sb;
    /** Le nom du rôle applicatif, déjà vérifié par refusDuRole. */
    private final String nomDuRole;
    /** Les champs d'autorité (S009) : ni INSERT ni UPDATE pour le rôle applicatif, FALSE par défaut. */
    private final Set<InfoChamp> autorite;
    /** Pour le rapport : où se trouve, dans le schéma, le texte de chaque politique d'une règle. */
    private final Map<InfoRegle, List<int[]>> politiques = new IdentityHashMap<>();
    /** Pour le bloc final : les politiques créées, table par table, dans l'ordre (« Table|nom|commande »). */
    private final Map<InfoTable, List<String>> nomsDesPolitiques = new java.util.LinkedHashMap<>();
    private String schema;
    private int nbPolitiques;
    private int nbUnicites;
    /** Numérote les alias de sous-requêtes à l'intérieur d'une règle. */
    private int compteurAlias;

    public GenerateurSql(Modele modele, Tampon.Budget budget) {
        this(modele, budget, ROLE_APPLICATIF);
    }

    public GenerateurSql(Modele modele, Tampon.Budget budget, String role) {
        if (refusDuRole(role) != null) {
            // Le compilateur a déjà refusé ce nom : arriver ici est un bogue, et on n'écrit rien avec.
            throw new IllegalStateException("nom de rôle refusé arrivé jusqu'au générateur");
        }
        this.nomDuRole = role;
        this.modele = modele;
        this.badge = modele.badge;
        if (badge != null && refusDeLaForme(roleDuBadge(role)) != null) {
            throw new IllegalStateException("rôle du badge refusé arrivé jusqu'au générateur");
        }
        this.sb = new Tampon(budget);
        this.autorite = S009ChampDAutorite.champsDAutorite(modele).keySet();
    }

    /** Les politiques SQL émises pour cette règle (après generer()). */
    public List<String> politiques(InfoRegle regle) {
        List<String> textes = new ArrayList<>();
        for (int[] place : politiques.get(regle)) {
            textes.add(schema.substring(place[0], place[1]));
        }
        return textes;
    }

    public int nbPolitiques() {
        return nbPolitiques;
    }

    /** Le nom du rôle applicatif de ce schéma. */
    public String role() {
        return nomDuRole;
    }

    /** Vrai si ce champ est un champ d'autorité. */
    public boolean estDAutorite(InfoChamp champ) {
        return autorite.contains(champ);
    }

    /**
     * Les colonnes que le rôle applicatif peut lire : toutes sauf les Secret. La même liste que les colonnes des
     * requêtes préparées du module : Modele.colonnesLues, une seule écriture de la règle.
     */
    public List<InfoChamp> lisibles(InfoTable table) {
        return Modele.colonnesLues(table);
    }

    /**
     * Une seule écriture : la politique UPDATE et la requête d'une modification (GenerateurWasm.requeteDEcriture)
     * comparent et écrivent le même nombre.
     */
    public static final String HEURE_DE_LA_TRANSACTION = "pg_catalog.floor(extract(epoch FROM pg_catalog.transaction_timestamp()))::bigint";

    /**
     * Les colonnes que le rôle applicatif peut remplir à la création : toutes sauf les champs d'autorité et les dates
     * `now` et `changed`.
     */
    public List<InfoChamp> creables(InfoTable table) {
        List<InfoChamp> resultat = new ArrayList<>();
        if (badge != null && table == badge.table()) {
            return resultat;
        }
        for (InfoChamp c : table.champs.values()) {
            if (!autorite.contains(c) && !c.decl.heure()) {
                resultat.add(c);
            }
        }
        return resultat;
    }

    /** Les colonnes qu'une modification de cette table peut écrire. */
    public List<InfoChamp> modifiables(InfoTable table) {
        if (table.changee != null) {
            for (Modele.InfoRoute r : modele.routes.values()) {
                if (r.ecriture != null && r.ecriture.modification() && r.ecriture.table() == table) {
                    List<InfoChamp> changees = new ArrayList<>(r.ecriture.colonnes());
                    changees.add(table.changee);
                    return changees;
                }
            }
            return List.of();
        }
        List<InfoChamp> resultat = new ArrayList<>();
        for (InfoChamp c : table.champs.values()) {
            boolean duBadge = badge != null && (c == badge.login() || c == badge.secret());
            if (!autorite.contains(c) && !c.decl.date() && c.type.genre != Type.Genre.ID && !duBadge) {
                resultat.add(c);
            }
        }
        return resultat;
    }

    /** Écrit le texte de schema.sql. */
    public String generer() {
        String role = Sql.identifiant(nomDuRole);

        sb.ligne(MARQUEUR);
        sb.ligne("-- Produit par le compilateur du langage. Ne pas modifier à la main.");
        sb.ligne("-- ATTENTION : généré, non testé contre un vrai PostgreSQL.");
        sb.ligne("--");
        sb.ligne("-- Installation, dans une base vide de ces tables, par un administrateur de la base :");
        sb.ligne("--     " + COMMANDE_D_INSTALLATION);
        sb.ligne("--   Sans ON_ERROR_STOP, psql rend 0 même après des erreurs : la transaction unique fait que");
        sb.ligne("--   rien ne s'installe, mais le code de retour ment.");
        sb.ligne("--   Suppose : PostgreSQL 13 ou plus (gen_random_uuid sans extension), le schéma \"public\",");
        sb.ligne("--   et le droit de créer un rôle. Tout est dans une transaction : une erreur n'installe rien.");
        sb.ligne("--");
        sb.ligne("-- Conditions pour que les règles d'accès s'appliquent :");
        sb.ligne("--  1. " + PHRASE_ROLE);
        sb.ligne("--     Elle se connecte avec un rôle ordinaire, membre du rôle " + role + ", sans BYPASSRLS.");
        sb.ligne("--     Ce rôle de connexion ne reçoit rien d'autre : ni droit sur ces tables, ni rôle prédéfini");
        sb.ligne("--     (pg_read_all_data...), ni propriété de la base ou du schéma. L'installation le vérifie et");
        sb.ligne("--     échoue sinon ; un rôle ajouté plus tard n'est pas vu (le rapport donne les requêtes).");
        sb.ligne("--  2. L'application pose elle-même l'utilisateur vérifié, DANS une transaction, par SET LOCAL :");
        sb.ligne("--     SELECT pg_catalog.set_config('app.user_id', <identifiant>, true);   -- true = LOCAL");
        sb.ligne("--     Un SET sans LOCAL garde l'identité pour toute la session, donc pour la requête suivante");
        sb.ligne("--     d'un autre utilisateur sur la même connexion.");
        sb.ligne("--     Sans cette variable, chaque comparaison avec `me` répond non. Une règle qui a d'autres");
        sb.ligne("--     conditions peut rester ouverte : le rapport dit lesquelles.");
        sb.ligne("--  3. Le rôle " + role + " ne reçoit que des droits par colonne : jamais SELECT sur une colonne");
        sb.ligne("--     Secret, jamais INSERT ni UPDATE sur un champ d'autorité, jamais UPDATE sur une clé.");
        sb.ligne("--     `SELECT *` et `RETURNING *` échouent donc sur une table qui porte un Secret :");
        sb.ligne("--     l'application nomme ses colonnes. Elle ne peut pas lire un Secret du tout : la");
        sb.ligne("--     vérification d'un secret passera par une fonction de l'hôte (étape suivante).");
        sb.ligne("--  4. Modifier ou supprimer une ligne exige aussi de pouvoir la lire : la condition USING des");
        sb.ligne("--     politiques UPDATE et DELETE est (règle de lecture) AND (règle d'écriture ou de suppression).");
        if (badge != null) {
            String roleDuBadge = Sql.identifiant(roleDuBadge(nomDuRole));
            sb.ligne("--  5. Le badge : le rôle " + roleDuBadge + ", sans LOGIN, ne lit que la clé et le");
            sb.ligne("--     secret de " + Sql.table(badge.table().nom()) + ", et seulement la ligne de l'adresse que l'hôte");
            sb.ligne("--     pose, dans une transaction : SELECT pg_catalog.set_config('" + VARIABLE_DE_L_ADRESSE + "', <adresse>, true);");
            sb.ligne("--     Sur cette même ligne seulement, il crée le compte (la clé, l'identifiant, le secret) et en");
            sb.ligne("--     refait le secret ; le rôle " + role + " n'écrit ni l'identifiant ni le secret.");
            sb.ligne("--     Son rôle de connexion n'est membre que de lui, jamais du rôle " + role + " :");
            sb.ligne("--     l'installation le vérifie. L'identifiant est UNIQUE, en ASCII imprimable et en minuscules.");
            String etat = Sql.identifiant(roleDeLEtat(nomDuRole));
            sb.ligne("--  6. L'état partagé : le rôle " + etat + ", sans LOGIN, a seul des droits sur les tables");
            sb.ligne("--     \"etat$...\" (sessions, compteurs, jetons d'appareil, clé des cookies), et aucun ailleurs. Aucun");
            sb.ligne("--     jeton n'y est écrit : son empreinte SHA-256 seulement. Son rôle de connexion n'est membre que de");
            sb.ligne("--     lui : l'installation le vérifie. Aucun programme ne peut nommer ces tables (« $ »).");
        }
        sb.ligne("");
        sb.ligne("BEGIN;");
        sb.ligne("");
        sb.ligne(CHEMIN_DE_RECHERCHE);
        sb.ligne("");

        String texteDuRole = "'" + nomDuRole + "'";
        creerLeRole(nomDuRole, "role applicatif", false);
        sb.ligne("GRANT USAGE ON SCHEMA " + Sql.identifiant(Sql.SCHEMA) + " TO " + role + ";");
        if (badge != null) {
            // le rôle du badge, créé et contrôlé comme le rôle applicatif.
            creerLeRole(roleDuBadge(nomDuRole), "role du badge", true);
            sb.ligne("GRANT USAGE ON SCHEMA " + Sql.identifiant(Sql.SCHEMA) + " TO " + Sql.identifiant(roleDuBadge(nomDuRole))
                    + ";");
            // le rôle de l'état partagé, créé et contrôlé comme les deux autres.
            creerLeRole(roleDeLEtat(nomDuRole), "role de l''etat partage", true);
            sb.ligne("GRANT USAGE ON SCHEMA " + Sql.identifiant(Sql.SCHEMA) + " TO " + Sql.identifiant(roleDeLEtat(nomDuRole))
                    + ";");
        }
        sb.ligne("");

        int numero = 0;
        for (InfoTable table : modele.tables.values()) {
            creerTable(table, ++numero);
        }
        retirerLesDroitsDejaEnPlace();
        for (InfoTable table : modele.tables.values()) {
            donnerLesDroits(table, role);
        }
        if (badge != null) {
            String t = Sql.table(badge.table().nom());
            String r = Sql.identifiant(roleDuBadge(nomDuRole));
            String cle = Sql.identifiant(badge.cle().nom());
            String login = Sql.identifiant(badge.login().nom());
            String secret = Sql.identifiant(badge.secret().nom());
            sb.ligne("GRANT SELECT (" + cle + ", " + secret + ") ON " + t + " TO " + r + ";");
            sb.ligne("GRANT INSERT (" + cle + ", " + login + ", " + secret + ") ON " + t + " TO " + r + ";");
            sb.ligne("GRANT UPDATE (" + secret + ") ON " + t + " TO " + r + ";");
            sb.ligne("");
        }
        return finir(role, texteDuRole);
    }

    /**
     * Un rôle appartient au serveur entier, pas à une base : il peut déjà exister. On le crée
     * s'il manque ; s'il existe, on refuse de s'appuyer sur un rôle trop puissant, ou dont les
     * droits viennent d'ailleurs (membre d'un autre rôle). Jamais de réutilisation en silence.
     * Le nom ne contient que des lettres, des chiffres et « _ » (refusDuRole) : il ne peut pas
     * sortir de ses apostrophes ni de ses guillemets.
     *
     * @param qui « role applicatif » ou « role du badge », pour les messages ; sans accent, comme eux
     * @param deLHote vrai pour les rôles du badge et de l'état : déjà là avec des membres, refusé (REGLAGE_DES_MEMBRES)
     */
    private void creerLeRole(String nomDuRole, String qui, boolean deLHote) {
        String role = Sql.identifiant(nomDuRole);
        String texteDuRole = "'" + nomDuRole + "'";
        sb.ligne("DO $langage$");
        sb.ligne("DECLARE");
        sb.ligne("  membre record;");
        sb.ligne("  lit_les_mots_de_passe pg_catalog.bool := pg_catalog.has_table_privilege('pg_catalog.pg_authid', 'SELECT');");
        sb.ligne("BEGIN");
        sb.ligne("  IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = " + texteDuRole + ") THEN");
        sb.ligne("    CREATE ROLE " + role + " NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;");
        sb.ligne("  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = " + texteDuRole);
        // LOGIN aussi (essai k7) : le rôle applicatif ne se connecte jamais ; un rôle de connexion en est membre.
        sb.ligne("      AND (rolcanlogin OR rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb OR rolreplication)) THEN");
        sb.ligne("    RAISE EXCEPTION 'le role " + nomDuRole + " existe deja avec un privilege refuse (LOGIN ou contournement des regles)';");
        sb.ligne("  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_auth_members AS m");
        sb.ligne("      JOIN pg_catalog.pg_roles AS r ON r.oid = m.member WHERE r.rolname = " + texteDuRole + ") THEN");
        sb.ligne("    RAISE EXCEPTION 'le role " + nomDuRole + " existe deja et il est membre d''un autre role';");
        if (deLHote) {
            // Un rôle vaut pour tout le serveur PostgreSQL. Celui de l'hôte, déjà là avec des membres, est
            // peut-être celui d'une autre application, dont les connexions liraient alors ces tables. Celui qui installe est
            // mis à part : PostgreSQL 16 le rend membre du rôle qu'il a créé.
            sb.ligne("  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_auth_members AS m JOIN pg_catalog.pg_roles AS r ON r.oid = m.roleid");
            sb.ligne("      JOIN pg_catalog.pg_roles AS o ON o.oid = m.member WHERE r.rolname = " + texteDuRole
                    + " AND o.rolname <> CURRENT_USER) THEN");
            sb.ligne("    IF COALESCE(pg_catalog.current_setting('" + REGLAGE_DES_MEMBRES + "', true), '') <> 'admis' THEN");
            sb.ligne("      RAISE EXCEPTION 'le role " + nomDuRole + " (" + qui + ") existe deja et il a des membres : une autre "
                    + "application de ce serveur s''en sert peut-etre ; installation annulee'");
            sb.ligne("        USING HINT = 'Compiler avec un autre --role. Si ces membres sont bien ceux de cette application : SET "
                    + REGLAGE_DES_MEMBRES + " = ''admis''; dans la session qui installe.';");
            sb.ligne("    END IF;");
            sb.ligne("    RAISE WARNING 'le role " + nomDuRole + " (" + qui + ") existe deja et il a des membres : admis par celui "
                    + "qui installe';");
        }
        sb.ligne("  END IF;");
        // CREATE sur le schéma pour PUBLIC (le défaut des versions 13 et 14). Le schéma ne change pas les droits d'un objet
        // qu'il n'a pas créé : il échoue et donne la commande.
        sb.ligne("  IF pg_catalog.has_schema_privilege('public', 'public', 'CREATE') THEN");
        sb.ligne("    RAISE EXCEPTION 'PUBLIC peut creer des objets dans le schema public : installation annulee'");
        sb.ligne("      USING DETAIL = 'Tout role pourrait poser des objets a cote des tables (defaut des versions 13 et 14).',");
        sb.ligne("        HINT = 'Le retirer, puis relancer l''installation : REVOKE CREATE ON SCHEMA public FROM PUBLIC;';");
        sb.ligne("  END IF;");
        // Le rôle applicatif et ses membres, directs ou non (les rôles de connexion de l'application),
        // sauf celui qui installe : il sera le propriétaire des tables, et PostgreSQL 16 le rend membre
        // du rôle qu'il crée (ADMIN OPTION). Par pg_auth_members : pg_has_role tient tout
        // superutilisateur pour membre.
        sb.ligne("  FOR membre IN");
        sb.ligne("    WITH RECURSIVE membres(oid) AS (");
        sb.ligne("        SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = " + texteDuRole);
        sb.ligne("      UNION");
        sb.ligne("        SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN membres AS s ON m.roleid = s.oid)");
        sb.ligne("    SELECT o.oid, o.rolname, o.rolsuper, o.rolbypassrls, o.rolcanlogin");
        sb.ligne("      FROM membres AS s JOIN pg_catalog.pg_roles AS o ON o.oid = s.oid");
        sb.ligne("      WHERE o.rolname <> CURRENT_USER ORDER BY o.rolname");
        sb.ligne("  LOOP");
        // un membre superutilisateur ou BYPASSRLS passe à côté de toutes les règles.
        sb.ligne("    IF membre.rolsuper OR membre.rolbypassrls THEN");
        sb.ligne("      RAISE EXCEPTION 'le role % est membre du " + qui + " et il a SUPERUSER ou BYPASSRLS : les regles "
                + "ne s''appliqueraient pas a lui ; installation annulee', membre.rolname;");
        sb.ligne("    END IF;");
        sb.ligne("    IF pg_catalog.pg_has_role(membre.oid, CURRENT_USER, 'MEMBER') THEN");
        sb.ligne("      RAISE EXCEPTION 'le role % (" + qui + " ou membre) est membre du role qui installe, %, qui sera "
                + "proprietaire des tables : il pourrait retirer les regles ; installation annulee', membre.rolname, CURRENT_USER;");
        sb.ligne("    END IF;");
        // propriétaire de la base ou du schéma (il supprime les tables), ou CREATE sur le schéma.
        sb.ligne("    IF membre.oid = (SELECT d.datdba FROM pg_catalog.pg_database AS d WHERE d.datname = pg_catalog.current_database()) THEN");
        sb.ligne("      RAISE EXCEPTION 'le role % (" + qui + " ou membre) est proprietaire de la base % : il pourrait "
                + "supprimer les tables ; installation annulee', membre.rolname, pg_catalog.current_database();");
        sb.ligne("    END IF;");
        sb.ligne("    IF pg_catalog.pg_has_role(membre.oid,");
        sb.ligne("        (SELECT n.nspowner FROM pg_catalog.pg_namespace AS n WHERE n.nspname = 'public'), 'MEMBER') THEN");
        sb.ligne("      RAISE EXCEPTION 'le role % (" + qui + " ou membre) possede le schema public, ou il est membre de "
                + "son proprietaire : il pourrait supprimer les tables ; installation annulee', membre.rolname;");
        sb.ligne("    END IF;");
        sb.ligne("    IF pg_catalog.has_schema_privilege(membre.oid, 'public', 'CREATE') THEN");
        sb.ligne("      RAISE EXCEPTION 'le role % (" + qui + " ou membre) peut creer des objets dans le schema public : "
                + "installation annulee', membre.rolname");
        sb.ligne("        USING HINT = pg_catalog.format('Le retirer : REVOKE CREATE ON SCHEMA public FROM %I;', membre.rolname);");
        sb.ligne("    END IF;");
        // second point : un mot de passe resté sur un rôle sans LOGIN est signalé, pas refusé.
        sb.ligne("    IF NOT membre.rolcanlogin AND lit_les_mots_de_passe THEN");
        sb.ligne("      IF EXISTS (SELECT 1 FROM pg_catalog.pg_authid AS a WHERE a.oid = membre.oid AND a.rolpassword IS NOT NULL) THEN");
        sb.ligne("        RAISE WARNING 'le role % n''a pas LOGIN mais garde un mot de passe : sans effet tant que personne ne lui "
                + "rend LOGIN', membre.rolname");
        sb.ligne("          USING HINT = pg_catalog.format('Le retirer : ALTER ROLE %I PASSWORD NULL;', membre.rolname);");
        sb.ligne("      END IF;");
        sb.ligne("    END IF;");
        sb.ligne("  END LOOP;");
        sb.ligne("  IF NOT lit_les_mots_de_passe THEN");
        sb.ligne("    RAISE NOTICE 'mots de passe des roles sans LOGIN non controles : % ne peut pas lire pg_authid', CURRENT_USER;");
        sb.ligne("  END IF;");
        sb.ligne("END");
        sb.ligne("$langage$;");
    }

    /** La suite de generer(), après les rôles, les tables et les droits : les clés étrangères, les politiques, le bloc final. */
    private String finir(String role, String texteDuRole) {
        boolean uneReference = false;
        for (InfoTable table : modele.tables.values()) {
            int position = 0;
            for (InfoChamp champ : table.champs.values()) {
                position++;
                if (champ.type.genre == Type.Genre.REF) {
                    InfoTable cible = tableExistante(champ.type.table);
                    // RESTRICT : supprimer une ligne encore référencée échoue ; rien ne part en cascade
                    // sans passer par la règle `delete` des lignes filles.
                    sb.ligne("ALTER TABLE " + Sql.table(table.nom()) + " ADD CONSTRAINT "
                            + Sql.identifiant("fk$" + position) + " FOREIGN KEY (" + Sql.identifiant(champ.nom()) + ")"
                            + " REFERENCES " + Sql.table(cible.nom()) + " (" + Sql.identifiant(cle(cible).nom()) + ")"
                            + " ON DELETE RESTRICT;");
                    uneReference = true;
                }
            }
        }
        if (uneReference) {
            sb.ligne("");
        }

        // les index que les règles et les bras d'une page parcourent. Le numéro nomme l'index dans le schéma, comme celui d'une
        // clé primaire ; « $ » n'est dans aucun nom du source.
        List<Bras.Index> index = Bras.index(modele);
        for (int k = 0; k < Math.min(index.size(), Limites.MAX_INDEX); k++) {
            List<String> colonnes = new ArrayList<>();
            for (String c : index.get(k).colonnes()) {
                colonnes.add(Sql.identifiant(c));
            }
            sb.ligne("CREATE INDEX " + Sql.identifiant("ix$" + (k + 1)) + " ON " + Sql.table(index.get(k).table()) + " ("
                    + String.join(", ", colonnes) + ");");
        }
        if (!index.isEmpty()) {
            sb.ligne("");
        }

        for (InfoTable table : modele.tables.values()) {
            creerPolitiques(table, role);
        }
        if (badge != null) {
            // Avant le bloc final : un déclencheur d'événement que ces CREATE réveilleraient est vu par lui.
            creerLEtatPartage();
        }

        verifierLesDroits(texteDuRole);

        sb.ligne("COMMIT;");
        schema = sb.toString();
        return schema;
    }

    // ------------------------------------------------------------------ l'état partagé

    /** Les tables de l'état partagé, et les droits de son rôle sur chacune (table entière), dans l'ordre de leur création. */
    private static final String[][] TABLES_DE_L_ETAT = {
        {"etat$session", "SELECT, INSERT, UPDATE, DELETE"},
        {"etat$compte", "SELECT, INSERT, UPDATE, DELETE"},
        {"etat$appareil", "SELECT, INSERT, UPDATE, DELETE"},
        {"etat$cle", "SELECT, INSERT"},
    };

    /**
     * ce que plusieurs serveurs partagent, pour un source qui a un bloc `badge`. Une session : l'empreinte SHA-256 de
     * son jeton (jamais le jeton), l'identité, l'ouverture, le dernier usage. Un compteur : les heures des appels d'un
     * compte, une ligne par genre et par clé (une identité, ou l'empreinte d'une adresse ou d'un jeton d'appareil). Un
     * jeton d'appareil : son empreinte, celle de l'adresse, sa pose, et la connexion qui s'en sert. La clé qui signe
     * les cookies, une seule ligne, tirée par le premier serveur. Le `$` des noms : aucun programme ne peut les
     * prendre ni les lire. Le rôle de l'état seul y a des droits ; ENABLE et FORCE, une politique pour ce rôle seul :
     * un GRANT de trop ne suffirait pas à lire une ligne. Aucune clé étrangère vers la table des comptes : une session
     * d'un compte supprimé vit jusqu'à son échéance, comme avant.
     */
    private void creerLEtatPartage() {
        String r = Sql.identifiant(roleDeLEtat(nomDuRole));
        sb.ligne("CREATE TABLE \"public\".\"etat$session\" (");
        sb.ligne("  \"empreinte\" bytea NOT NULL,");
        sb.ligne("  \"identite\" uuid NOT NULL,");
        sb.ligne("  \"ouverte\" timestamptz NOT NULL,");
        sb.ligne("  \"vue\" timestamptz NOT NULL,");
        sb.ligne("  CONSTRAINT \"etat$pk1\" PRIMARY KEY (\"empreinte\"),");
        sb.ligne("  CONSTRAINT \"etat$ck1\" CHECK (pg_catalog.octet_length(\"empreinte\") = 32)");
        sb.ligne(");");
        sb.ligne("CREATE INDEX \"etat$ix1\" ON \"public\".\"etat$session\" (\"identite\");");
        sb.ligne("CREATE TABLE \"public\".\"etat$compte\" (");
        sb.ligne("  \"genre\" text NOT NULL,");
        sb.ligne("  \"cle\" text NOT NULL,");
        sb.ligne("  \"instants\" timestamptz[] NOT NULL,");
        sb.ligne("  CONSTRAINT \"etat$pk2\" PRIMARY KEY (\"genre\", \"cle\"),");
        sb.ligne("  CONSTRAINT \"etat$ck2\" CHECK (\"genre\" IN ('ecriture', 'lecture', 'essai', 'appareil')");
        sb.ligne("    AND pg_catalog.char_length(\"cle\") BETWEEN 1 AND 64 AND pg_catalog.cardinality(\"instants\") BETWEEN 1 AND 1000)");
        sb.ligne(");");
        sb.ligne("CREATE TABLE \"public\".\"etat$appareil\" (");
        sb.ligne("  \"empreinte\" text NOT NULL,");
        sb.ligne("  \"adresse\" text NOT NULL,");
        sb.ligne("  \"pose\" timestamptz NOT NULL,");
        sb.ligne("  \"prise\" timestamptz, -- NULL : aucune connexion ne s'en sert");
        sb.ligne("  CONSTRAINT \"etat$pk3\" PRIMARY KEY (\"empreinte\"),");
        sb.ligne("  CONSTRAINT \"etat$ck3\" CHECK (pg_catalog.char_length(\"empreinte\") = 64 AND pg_catalog.char_length(\"adresse\") = 64)");
        sb.ligne(");");
        sb.ligne("CREATE INDEX \"etat$ix3\" ON \"public\".\"etat$appareil\" (\"adresse\");");
        sb.ligne("CREATE TABLE \"public\".\"etat$cle\" (");
        sb.ligne("  \"seule\" boolean NOT NULL,");
        sb.ligne("  \"cle\" bytea NOT NULL,");
        sb.ligne("  CONSTRAINT \"etat$pk4\" PRIMARY KEY (\"seule\"),");
        sb.ligne("  CONSTRAINT \"etat$ck4\" CHECK (\"seule\" AND pg_catalog.octet_length(\"cle\") = 32)");
        sb.ligne(");");
        for (String[] t : TABLES_DE_L_ETAT) {
            String nom = "\"public\".\"" + t[0] + "\"";
            sb.ligne("ALTER TABLE " + nom + " ENABLE ROW LEVEL SECURITY;");
            sb.ligne("ALTER TABLE " + nom + " FORCE ROW LEVEL SECURITY;");
            sb.ligne("CREATE POLICY \"etat$1\" ON " + nom + " FOR ALL TO " + r + " USING (TRUE) WITH CHECK (TRUE);");
        }
        sb.ligne("");
        // Les droits déjà en place (droits par défaut de la base) : retirés, à tout bénéficiaire autre que le propriétaire.
        sb.ligne("DO $langage$");
        sb.ligne("DECLARE");
        declarerLesTablesDeLEtat();
        sb.ligne("  d record;");
        sb.ligne("BEGIN");
        sb.ligne("  FOR d IN SELECT DISTINCT c.relname, CASE WHEN a.grantee = 0 THEN 'PUBLIC'");
        sb.ligne("        ELSE pg_catalog.quote_ident(pg_catalog.pg_get_userbyid(a.grantee)) END AS qui");
        sb.ligne("      FROM pg_catalog.pg_class AS c CROSS JOIN LATERAL pg_catalog.aclexplode(c.relacl) AS a");
        sb.ligne("      WHERE c.oid = ANY (tables_etat) AND a.grantee <> c.relowner ORDER BY 1, 2");
        sb.ligne("  LOOP");
        sb.ligne("    RAISE NOTICE 'droit deja en place retire a % sur la table %', d.qui, d.relname;");
        sb.ligne("    EXECUTE pg_catalog.format('REVOKE ALL ON TABLE public.%I FROM %s CASCADE', d.relname, d.qui);");
        sb.ligne("  END LOOP;");
        sb.ligne("END");
        sb.ligne("$langage$;");
        for (String[] t : TABLES_DE_L_ETAT) {
            sb.ligne("GRANT " + t[1] + " ON \"public\".\"" + t[0] + "\" TO " + r + ";");
        }
        sb.ligne("");
        verifierLEtatPartage();
    }

    private void declarerLesTablesDeLEtat() {
        List<String> tables = new ArrayList<>();
        for (String[] t : TABLES_DE_L_ETAT) {
            tables.add("'\"public\".\"" + t[0] + "\"'::pg_catalog.regclass");
        }
        sb.ligne("  tables_etat pg_catalog.oid[] := ARRAY[" + String.join(",\n    ", tables) + "]::pg_catalog.oid[];");
    }

    /**
     * Le contrôle de ces tables, relu dans le catalogue après les GRANT, comme verifierLesDroits pour celles du source :
     * 1. ENABLE, FORCE, et le propriétaire est celui qui installe ; 2. leurs droits, exactement ceux du rôle de l'état ;
     * 3. personne d'autre (hors superutilisateurs, propriétaires et membres de ce rôle) n'y a un droit, même hérité ;
     * 4. personne n'est à la fois du côté de ce rôle et de l'un des deux autres ; 5. une politique par table, celle-là ;
     * 6. ni déclencheur ni règle de réécriture.
     */
    private void verifierLEtatPartage() {
        String app = "'" + nomDuRole + "'";
        String duBadge = "'" + roleDuBadge(nomDuRole) + "'";
        String deLEtat = "'" + roleDeLEtat(nomDuRole) + "'";
        List<String> droits = new ArrayList<>();
        for (String[] t : TABLES_DE_L_ETAT) {
            for (String d : t[1].split(", ")) {
                droits.add("'" + t[0] + "|" + d + "'");
            }
        }
        sb.ligne("DO $langage$");
        sb.ligne("DECLARE");
        declarerLesTablesDeLEtat();
        sb.ligne("  droits_etat pg_catalog.text[] := ARRAY[" + String.join(", ", droits) + "]::pg_catalog.text[];");
        sb.ligne("  etat pg_catalog.oid := (SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = " + deLEtat + ");");
        sb.ligne("  proprietaires pg_catalog.oid[];");
        sb.ligne("  membres_etat pg_catalog.oid[];");
        sb.ligne("  membres_autres pg_catalog.oid[];");
        sb.ligne("  d record;");
        sb.ligne("BEGIN");
        sb.ligne("  SELECT c.relname INTO d FROM pg_catalog.pg_class AS c WHERE c.oid = ANY (tables_etat)");
        sb.ligne("    AND NOT (c.relrowsecurity AND c.relforcerowsecurity AND c.relowner = (SELECT o.oid FROM pg_catalog.pg_roles AS o");
        sb.ligne("      WHERE o.rolname = CURRENT_USER)) LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'la table % de l''etat partage n''a plus la securite par lignes, ou plus son proprietaire : "
                + "installation annulee', d.relname;");
        sb.ligne("  END IF;");
        sb.ligne("  WITH RECURSIVE p(oid) AS (SELECT c.relowner FROM pg_catalog.pg_class AS c WHERE c.oid = ANY (tables_etat)");
        sb.ligne("    UNION SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN p ON m.roleid = p.oid)");
        sb.ligne("  SELECT pg_catalog.array_agg(p.oid) INTO proprietaires FROM p;");
        sb.ligne("  WITH RECURSIVE s(oid) AS (SELECT etat");
        sb.ligne("    UNION SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN s ON m.roleid = s.oid)");
        sb.ligne("  SELECT pg_catalog.array_agg(s.oid) INTO membres_etat FROM s;");
        sb.ligne("  WITH RECURSIVE s(oid) AS (SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname IN (" + app + ", " + duBadge + ")");
        sb.ligne("    UNION SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN s ON m.roleid = s.oid)");
        sb.ligne("  SELECT pg_catalog.array_agg(s.oid) INTO membres_autres FROM s;");
        sb.ligne("  SELECT c.relname INTO d FROM pg_catalog.pg_class AS c CROSS JOIN LATERAL pg_catalog.aclexplode(c.relacl) AS a");
        sb.ligne("    WHERE c.oid = ANY (tables_etat) AND a.grantee <> c.relowner AND NOT (a.grantee = etat AND NOT a.is_grantable");
        sb.ligne("      AND a.grantor = c.relowner AND (c.relname || '|' || a.privilege_type) = ANY (droits_etat)) LIMIT 1;");
        sb.ligne("  IF FOUND OR EXISTS (SELECT 1 FROM pg_catalog.pg_attribute AS t WHERE t.attrelid = ANY (tables_etat) AND t.attacl IS NOT NULL)");
        sb.ligne("    OR (SELECT pg_catalog.count(*) FROM pg_catalog.pg_class AS c CROSS JOIN LATERAL pg_catalog.aclexplode(c.relacl) AS a");
        sb.ligne("      WHERE c.oid = ANY (tables_etat) AND a.grantee = etat) <> pg_catalog.cardinality(droits_etat) THEN");
        sb.ligne("    RAISE EXCEPTION 'les droits sur les tables de l''etat partage ne sont pas ceux du schema : installation annulee';");
        sb.ligne("  END IF;");
        sb.ligne("  SELECT o.rolname, c.relname INTO d FROM pg_catalog.pg_roles AS o, pg_catalog.pg_class AS c");
        sb.ligne("    WHERE c.oid = ANY (tables_etat) AND NOT o.rolsuper AND pg_catalog.left(o.rolname, 3) <> 'pg_'");
        sb.ligne("      AND o.oid <> ALL (proprietaires) AND o.oid <> ALL (membres_etat)");
        sb.ligne("      AND (pg_catalog.has_table_privilege(o.oid, c.oid, 'SELECT, INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER')");
        sb.ligne("        OR pg_catalog.has_any_column_privilege(o.oid, c.oid, 'SELECT, INSERT, UPDATE, REFERENCES')) ORDER BY 1, 2 LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'le role % a un droit sur la table % de l''etat partage : installation annulee', d.rolname, d.relname;");
        sb.ligne("  END IF;");
        sb.ligne("  SELECT o.rolname INTO d FROM pg_catalog.pg_roles AS o WHERE o.oid = ANY (membres_etat) AND o.oid = ANY (membres_autres)");
        sb.ligne("    AND o.oid <> ALL (proprietaires) ORDER BY 1 LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'le role % est du cote du role de l''etat partage et de celui de l''application ou du badge : il "
                + "pourrait fabriquer une session ; installation annulee', d.rolname;");
        sb.ligne("  END IF;");
        sb.ligne("  IF (SELECT pg_catalog.count(*) FROM pg_catalog.pg_policy AS p WHERE p.polrelid = ANY (tables_etat)) <> "
                + TABLES_DE_L_ETAT.length);
        sb.ligne("    OR EXISTS (SELECT 1 FROM pg_catalog.pg_policy AS p WHERE p.polrelid = ANY (tables_etat)");
        sb.ligne("      AND NOT (p.polname = 'etat$1' AND p.polcmd = '*' AND p.polpermissive AND p.polroles = ARRAY[etat]::pg_catalog.oid[])) THEN");
        sb.ligne("    RAISE EXCEPTION 'les politiques des tables de l''etat partage ne sont pas celles du schema : installation annulee';");
        sb.ligne("  END IF;");
        sb.ligne("  IF EXISTS (SELECT 1 FROM pg_catalog.pg_trigger AS t WHERE t.tgrelid = ANY (tables_etat) AND NOT t.tgisinternal)");
        sb.ligne("    OR EXISTS (SELECT 1 FROM pg_catalog.pg_rewrite AS w WHERE w.ev_class = ANY (tables_etat)) THEN");
        sb.ligne("    RAISE EXCEPTION 'un declencheur ou une regle de reecriture est pose sur une table de l''etat partage : installation annulee';");
        sb.ligne("  END IF;");
        sb.ligne("END");
        sb.ligne("$langage$;");
        sb.ligne("");
    }

    // ------------------------------------------------------------------ tables

    /**
     * @param numero le rang de la table dans le source, à partir de 1 : il nomme sa clé primaire
     *               (« pk$3 »), dont l'index partage l'espace de noms des tables du schéma
     */
    private void creerTable(InfoTable table, int numero) {
        String nom = Sql.table(table.nom());
        // Les lignes entre les parenthèses : d'abord les colonnes, puis les contraintes, toutes nommées.
        List<String> definitions = new ArrayList<>();
        List<String> commentaires = new ArrayList<>();
        List<String> contraintes = new ArrayList<>();
        int position = 0;
        for (InfoChamp champ : table.champs.values()) {
            position++;
            definitions.add(colonne(champ));
            String commentaire = "";
            if (badge != null && champ == badge.secret()) {
                commentaire += " -- Secret du badge : l'empreinte faite par l'hôte ; illisible pour le rôle applicatif,"
                        + " lue par le rôle du badge seul";
            } else if (champ.type.genre == Type.Genre.SECRET) {
                commentaire += " -- Secret : rien n'est haché à cette étape ; illisible pour le rôle applicatif";
            }
            if (champ.decl.personnel()) {
                commentaire += " -- donnée personnelle";
            }
            if (autorite.contains(champ)) {
                commentaire += " -- champ d'autorité : seul un administrateur de la base le change";
            }
            if (champ.decl.changee()) {
                commentaire += " -- date de la dernière modification, en secondes depuis 1970 (UTC), 0 avant : la politique UPDATE exige"
                        + " l'heure de la transaction";
            }
            if (champ.decl.date()) {
                commentaire += " -- date posée par la base, en secondes depuis 1970 (UTC) : le rôle applicatif ne l'écrit pas";
            }
            if (champ.decl.pseudo()) {
                commentaire += " -- nom public : alphabet restreint, comparé sans casse, accent, séparateur ni sosie";
            }
            commentaires.add(commentaire);
            String verification = verification(champ);
            if (champ.decl.pseudo()) {
                verification += " AND " + FormeDuPseudo.verification(Sql.identifiant(champ.nom()));
            }
            if (champ.type.genre == Type.Genre.ID) {
                contraintes.add("CONSTRAINT " + Sql.identifiant("pk$" + numero) + " PRIMARY KEY ("
                        + Sql.identifiant(champ.nom()) + ")");
            } else if (verification != null) {
                if (badge != null && champ == badge.login()) {
                    // l'identifiant est en minuscules ASCII (translate ne dépend d'aucune collation), et UNIQUE : deux comptes ne diffèrent
                    // jamais par les seules majuscules ASCII, quel que soit celui qui écrit la ligne.
                    String colonne = Sql.identifiant(champ.nom());
                    verification += " AND " + colonne + " = pg_catalog.translate(" + colonne + ", 'ABCDEFGHIJKLMNOPQRSTUVWXYZ', "
                            + "'abcdefghijklmnopqrstuvwxyz') AND pg_catalog.translate(" + colonne + ", '"
                            + CARACTERES_D_UN_IDENTIFIANT.replace("'", "''") + "', '') = '' AND pg_catalog.right(" + colonne
                            + ", 1) <> '@'";
                }
                contraintes.add("CONSTRAINT " + Sql.identifiant("ck$" + position) + " CHECK (" + verification + ")");
                if (badge != null && champ == badge.login()) {
                    contraintes.add("CONSTRAINT " + Sql.identifiant("uq$" + position) + " UNIQUE ("
                            + Sql.identifiant(champ.nom()) + ")");
                }
            }
        }
        List<String> parLaForme = new ArrayList<>();
        for (Modele.InfoUnicite unicite : table.unicites) {
            // Le nom d'une contrainte UNIQUE est celui de son index, donc unique dans tout le schéma : un numéro pour toutes.
            List<String> colonnes = new ArrayList<>();
            boolean pseudo = false;
            for (InfoChamp c : unicite.champs()) {
                String colonne = Sql.identifiant(c.nom());
                colonnes.add(c.decl.pseudo() ? "(" + FormeDuPseudo.formeSql(colonne) + ")" : colonne);
                pseudo |= c.decl.pseudo();
            }
            if (pseudo) {
                // Une contrainte ne compare que des colonnes : la forme d'un pseudo demande un index unique, qui refuse pareil (23505).
                parLaForme.add("CREATE UNIQUE INDEX " + Sql.identifiant("un$" + ++nbUnicites) + " ON " + nom + " ("
                        + String.join(", ", colonnes) + ");");
                continue;
            }
            contraintes.add("CONSTRAINT " + Sql.identifiant("un$" + ++nbUnicites) + " UNIQUE (" + String.join(", ", colonnes)
                    + ")");
        }
        sb.ligne("CREATE TABLE " + nom + " (");
        int total = definitions.size() + contraintes.size();
        for (int k = 0; k < total; k++) {
            boolean estColonne = k < definitions.size();
            String texte = estColonne ? definitions.get(k) : contraintes.get(k - definitions.size());
            sb.ligne("  " + texte + (k < total - 1 ? "," : "") + (estColonne ? commentaires.get(k) : ""));
        }
        sb.ligne(");");
        parLaForme.forEach(sb::ligne);
        sb.ligne("ALTER TABLE " + nom + " ENABLE ROW LEVEL SECURITY;");
        sb.ligne("ALTER TABLE " + nom + " FORCE ROW LEVEL SECURITY;");
        sb.ligne("");
    }

    /** Nos droits sur une table : par colonne, jamais sur la table entière (sauf DELETE, qui n'a pas de colonne). */
    private void donnerLesDroits(InfoTable table, String role) {
        String nom = Sql.table(table.nom());
        droit("SELECT", lisibles(table), nom, role);
        droit("INSERT", creables(table), nom, role);
        droit("UPDATE", modifiables(table), nom, role);
        sb.ligne("GRANT DELETE ON " + nom + " TO " + role + ";");
        sb.ligne("");
    }

    /** Le tableau de nos tables, pour la déclaration d'un bloc : une table par ligne, en littéral vérifié. */
    private void declarerNosTables() {
        List<String> tables = new ArrayList<>();
        for (InfoTable table : modele.tables.values()) {
            tables.add("'" + Sql.table(Sql.litteralDeNom(table.nom())) + "'::pg_catalog.regclass");
        }
        sb.ligne("  nos_tables pg_catalog.oid[] := ARRAY[");
        sb.ligne("    " + String.join(",\n    ", tables) + "]::pg_catalog.oid[];");
    }

    /**
     * Après la création de TOUTES les tables, avant nos droits : retire tout droit déjà en place sur elles, à tout
     * bénéficiaire autre que leur propriétaire (PUBLIC, le rôle applicatif, un rôle tiers), tables et colonnes. On
     * parcourt les ACL réelles, pas une liste de rôles. Chaque retrait est dit par un NOTICE : rien en silence.
     */
    private void retirerLesDroitsDejaEnPlace() {
        sb.ligne("DO $langage$");
        sb.ligne("DECLARE");
        declarerNosTables();
        sb.ligne("  d record;");
        sb.ligne("BEGIN");
        sb.ligne("  FOR d IN");
        sb.ligne("    SELECT e.nspname, e.relname, e.grantee, CASE WHEN e.grantee = 0 THEN 'PUBLIC'");
        sb.ligne("        ELSE pg_catalog.quote_ident(pg_catalog.pg_get_userbyid(e.grantee)) END AS qui,");
        sb.ligne("        pg_catalog.string_agg(DISTINCT e.privilege_type, ', ' ORDER BY e.privilege_type) AS quoi");
        sb.ligne("      FROM (SELECT n.nspname, c.relname, c.relowner, a.grantee, a.privilege_type");
        sb.ligne("          FROM pg_catalog.pg_class AS c JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace");
        sb.ligne("          CROSS JOIN LATERAL pg_catalog.aclexplode(c.relacl) AS a WHERE c.oid = ANY (nos_tables)");
        sb.ligne("        UNION ALL");
        sb.ligne("        SELECT n.nspname, c.relname, c.relowner, a.grantee, a.privilege_type");
        sb.ligne("          FROM pg_catalog.pg_attribute AS t JOIN pg_catalog.pg_class AS c ON c.oid = t.attrelid");
        sb.ligne("          JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace");
        sb.ligne("          CROSS JOIN LATERAL pg_catalog.aclexplode(t.attacl) AS a WHERE c.oid = ANY (nos_tables)) AS e");
        sb.ligne("      WHERE e.grantee <> e.relowner");
        sb.ligne("      GROUP BY e.nspname, e.relname, e.grantee ORDER BY e.relname, qui");
        sb.ligne("  LOOP");
        sb.ligne("    RAISE NOTICE 'droit deja en place retire a % sur la table % : % (droits par defaut de la base, ou "
                + "GRANT pose pendant l''installation)', d.qui, d.relname, d.quoi;");
        sb.ligne("    EXECUTE pg_catalog.format('REVOKE ALL ON TABLE %I.%I FROM %s CASCADE', d.nspname, d.relname, d.qui);");
        sb.ligne("  END LOOP;");
        sb.ligne("END");
        sb.ligne("$langage$;");
        sb.ligne("");
    }

    /**
     * Le bloc de fin : relit dans le catalogue les droits réellement en place, après tous les GRANT,
     * et fait échouer l'installation (donc annule la transaction) si l'un d'eux contredit le schéma.
     * Échec fermé : un droit venu d'ailleurs (droits par défaut, rôle préparé à la main) n'installe rien.
     *  1. une entrée d'ACL d'une de nos tables ou colonnes vise un autre rôle que le propriétaire et le rôle
     *     applicatif (PUBLIC compris), ou porte une GRANT OPTION ;
     *  2. le rôle applicatif a un droit sur la table entière autre que DELETE, ou REFERENCES ;
     *  3. un rôle qui peut agir est membre d'un rôle prédéfini qui donne un droit sur nos tables (42) ;
     *  4. un rôle non superutilisateur, hors propriétaires, a un droit que le rôle applicatif n'a pas,
     *     ou un droit quelconque sans être membre du rôle applicatif (41, 42 ; tables et colonnes) ;
     *  5. le rôle applicatif peut lire une colonne Secret, ou remplir ou modifier un champ d'autorité. Les noms y sont
     *     des littéraux : ce sont des identifiants du langage (lettres ASCII, chiffres, « _ »), vérifiés encore une
     *     fois par Sql.litteralDeNom, qui ne peuvent pas sortir de leurs apostrophes.
     */
    private void verifierLesDroits(String texteDuRole) {
        sb.ligne("DO $langage$");
        sb.ligne("DECLARE");
        declarerNosTables();
        sb.ligne("  app pg_catalog.oid := (SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = " + texteDuRole + ");");
        sb.ligne("  droits pg_catalog.text[] := ARRAY['SELECT', 'INSERT', 'UPDATE', 'DELETE', 'TRUNCATE', 'REFERENCES', 'TRIGGER'];");
        sb.ligne("  proprietaires pg_catalog.oid[];");
        sb.ligne("  membres_app pg_catalog.oid[];");
        if (badge != null) {
            sb.ligne("  badge pg_catalog.oid := (SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = '"
                    + roleDuBadge(nomDuRole) + "');");
            sb.ligne("  membres_badge pg_catalog.oid[];");
        }
        List<String> attendues = new ArrayList<>();
        for (List<String> deLaTable : nomsDesPolitiques.values()) {
            for (String p : deLaTable) {
                attendues.add("'" + p + "'");
            }
        }
        sb.ligne("  attendues pg_catalog.text[] := ARRAY[");
        sb.ligne("    " + String.join(",\n    ", attendues) + "]::pg_catalog.text[];");
        sb.ligne("  d record;");
        sb.ligne("BEGIN");
        sb.ligne("  IF pg_catalog.current_setting('server_version_num')::pg_catalog.int4 >= 170000 THEN");
        sb.ligne("    droits := pg_catalog.array_append(droits, 'MAINTAIN');");
        sb.ligne("  END IF;");
        // Les propriétaires des tables (celui qui installe) et leurs membres : ils peuvent tout, et
        // ne sont pas des rôles de l'application. Les membres du rôle applicatif, directs ou non.
        // Toujours par pg_auth_members : pg_has_role tient tout superutilisateur pour membre.
        sb.ligne("  WITH RECURSIVE p(oid) AS (");
        sb.ligne("      SELECT c.relowner FROM pg_catalog.pg_class AS c WHERE c.oid = ANY (nos_tables)");
        sb.ligne("    UNION");
        sb.ligne("      SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN p ON m.roleid = p.oid)");
        sb.ligne("  SELECT pg_catalog.array_agg(p.oid) INTO proprietaires FROM p;");
        sb.ligne("  WITH RECURSIVE membres(oid) AS (");
        sb.ligne("      SELECT app");
        sb.ligne("    UNION");
        sb.ligne("      SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN membres AS s ON m.roleid = s.oid)");
        sb.ligne("  SELECT pg_catalog.array_agg(membres.oid) INTO membres_app FROM membres;");
        if (badge != null) {
            sb.ligne("  WITH RECURSIVE membres(oid) AS (");
            sb.ligne("      SELECT badge");
            sb.ligne("    UNION");
            sb.ligne("      SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN membres AS s ON m.roleid = s.oid)");
            sb.ligne("  SELECT pg_catalog.array_agg(membres.oid) INTO membres_badge FROM membres;");
            verifierLeBadge();
        }
        // 1. Les ACL de nos tables et colonnes : seuls le propriétaire et le rôle applicatif, sans GRANT OPTION, avec des droits
        //    donnés par le propriétaire (liste blanche).
        sb.ligne("  SELECT e.relname, e.attname, e.privilege_type, e.is_grantable,");
        sb.ligne("      CASE WHEN e.grantee = 0 THEN 'PUBLIC' ELSE pg_catalog.pg_get_userbyid(e.grantee)::pg_catalog.text END AS qui");
        sb.ligne("    INTO d FROM (");
        sb.ligne("      SELECT c.relname, NULL::pg_catalog.name AS attname, c.relowner, a.grantor, a.grantee, a.privilege_type, a.is_grantable");
        sb.ligne("        FROM pg_catalog.pg_class AS c CROSS JOIN LATERAL pg_catalog.aclexplode(c.relacl) AS a");
        sb.ligne("        WHERE c.oid = ANY (nos_tables)");
        sb.ligne("      UNION ALL");
        sb.ligne("      SELECT c.relname, t.attname, c.relowner, a.grantor, a.grantee, a.privilege_type, a.is_grantable");
        sb.ligne("        FROM pg_catalog.pg_attribute AS t JOIN pg_catalog.pg_class AS c ON c.oid = t.attrelid");
        sb.ligne("        CROSS JOIN LATERAL pg_catalog.aclexplode(t.attacl) AS a WHERE c.oid = ANY (nos_tables)) AS e");
        sb.ligne("    WHERE e.grantee <> e.relowner AND (e.grantee <> app OR e.is_grantable OR e.grantor <> e.relowner)");
        if (badge != null) {
            // SELECT sur la clé et le secret, INSERT sur la clé, l'identifiant et le secret, UPDATE sur le secret ; rien d'autre.
            String cle = "'" + Sql.litteralDeNom(badge.cle().nom()) + "'";
            String login = "'" + Sql.litteralDeNom(badge.login().nom()) + "'";
            String secret = "'" + Sql.litteralDeNom(badge.secret().nom()) + "'";
            sb.ligne("      AND NOT (e.grantee = badge AND NOT e.is_grantable AND e.grantor = e.relowner AND e.relname = '"
                    + Sql.litteralDeNom(badge.table().nom()) + "'");
            sb.ligne("        AND (e.privilege_type = 'SELECT' AND e.attname IN (" + cle + ", " + secret + ")");
            sb.ligne("          OR e.privilege_type = 'INSERT' AND e.attname IN (" + cle + ", " + login + ", " + secret + ")");
            sb.ligne("          OR e.privilege_type = 'UPDATE' AND e.attname = " + secret + "))");
        }
        sb.ligne("    ORDER BY e.relname, e.attname NULLS FIRST, qui LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'le role % a le droit % sur la table % : seuls le proprietaire et le role applicatif, "
                + "sans GRANT OPTION, doivent en avoir ; installation annulee', d.qui, d.privilege_type,");
        sb.ligne("      d.relname || CASE WHEN d.attname IS NULL THEN '' ELSE ' (colonne ' || d.attname || ')' END");
        sb.ligne("        || CASE WHEN d.is_grantable THEN ', avec GRANT OPTION' ELSE '' END;");
        sb.ligne("  END IF;");
        // 2. Le rôle applicatif : DELETE seul sur la table entière, rien en REFERENCES.
        sb.ligne("  SELECT c.relname, p.droit INTO d FROM pg_catalog.pg_class AS c, pg_catalog.unnest(droits) AS p(droit)");
        sb.ligne("    WHERE c.oid = ANY (nos_tables) AND p.droit <> 'DELETE' AND pg_catalog.has_table_privilege(app, c.oid, p.droit)");
        sb.ligne("    ORDER BY c.relname, p.droit LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'le role applicatif a le droit % sur toute la table % : il ne doit avoir que DELETE et des "
                + "droits par colonne ; installation annulee', d.droit, d.relname;");
        sb.ligne("  END IF;");
        sb.ligne("  SELECT c.relname, t.attname INTO d FROM pg_catalog.pg_attribute AS t JOIN pg_catalog.pg_class AS c ON c.oid = t.attrelid");
        sb.ligne("    WHERE c.oid = ANY (nos_tables) AND t.attnum > 0 AND NOT t.attisdropped");
        sb.ligne("      AND pg_catalog.has_column_privilege(app, c.oid, t.attnum, 'REFERENCES') LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'le role applicatif a le droit REFERENCES sur la colonne % de la table % : installation annulee', "
                + "d.attname, d.relname;");
        sb.ligne("  END IF;");
        // 3. Les rôles prédéfinis qui donnent un droit sur nos tables (pg_read_all_data, pg_write_all_data, pg_maintain...) :
        //    aucun de leurs membres, directs ou non, ne doit pouvoir agir. Le schéma ne retire pas une appartenance : il échoue
        //    et dit laquelle.
        sb.ligne("  WITH RECURSIVE acces(oid, via) AS (");
        sb.ligne("      SELECT m.member, m.roleid FROM pg_catalog.pg_auth_members AS m");
        sb.ligne("        JOIN pg_catalog.pg_roles AS p ON p.oid = m.roleid WHERE pg_catalog.left(p.rolname, 3) = 'pg_'");
        sb.ligne("    UNION");
        sb.ligne("      SELECT m.member, s.via FROM pg_catalog.pg_auth_members AS m JOIN acces AS s ON m.roleid = s.oid)");
        sb.ligne("  SELECT o.rolname AS qui, p.rolname AS via, c.relname, x.droit INTO d");
        sb.ligne("    FROM acces AS s JOIN pg_catalog.pg_roles AS o ON o.oid = s.oid JOIN pg_catalog.pg_roles AS p ON p.oid = s.via,");
        sb.ligne("      pg_catalog.pg_class AS c, pg_catalog.unnest(droits) AS x(droit)");
        sb.ligne("    WHERE c.oid = ANY (nos_tables) AND NOT o.rolsuper AND pg_catalog.left(o.rolname, 3) <> 'pg_'");
        sb.ligne("      AND o.oid <> ALL (proprietaires)");
        sb.ligne("      AND pg_catalog.has_table_privilege(p.oid, c.oid, x.droit)");
        sb.ligne("    ORDER BY o.rolname, p.rolname, c.relname, x.droit LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'le role % est membre du role predefini %, qui donne % sur toutes les tables (dont %) : "
                + "il passerait a cote des droits par colonne ; installation annulee', d.qui, d.via, d.droit, d.relname");
        sb.ligne("      USING HINT = 'Retirer cette appartenance (directe, ou par un role intermediaire), puis relancer "
                + "l''installation. Un role de sauvegarde qui doit tout lire ne peut pas partager le serveur avec ces tables.';");
        sb.ligne("  END IF;");
        // 4. Tout rôle non superutilisateur, hors propriétaires et rôles prédéfinis : rien de plus que le rôle applicatif, et
        //    seulement s'il en est membre ; tables et colonnes.
        sb.ligne("  SELECT v.qui, v.relname, v.attname, v.droit INTO d FROM (");
        sb.ligne("      SELECT o.rolname AS qui, c.relname, NULL::pg_catalog.name AS attname, x.droit");
        sb.ligne("        FROM pg_catalog.pg_roles AS o, pg_catalog.pg_class AS c, pg_catalog.unnest(droits) AS x(droit)");
        sb.ligne("        WHERE c.oid = ANY (nos_tables) AND NOT o.rolsuper AND pg_catalog.left(o.rolname, 3) <> 'pg_'");
        sb.ligne("          AND o.oid <> ALL (proprietaires) AND pg_catalog.has_table_privilege(o.oid, c.oid, x.droit)");
        sb.ligne("          AND NOT (o.oid = ANY (membres_app) AND pg_catalog.has_table_privilege(app, c.oid, x.droit))");
        sb.ligne("      UNION ALL");
        sb.ligne("      SELECT o.rolname, c.relname, t.attname, x.droit");
        sb.ligne("        FROM pg_catalog.pg_roles AS o, pg_catalog.pg_attribute AS t, pg_catalog.pg_class AS c,");
        sb.ligne("          pg_catalog.unnest(ARRAY['SELECT', 'INSERT', 'UPDATE', 'REFERENCES']) AS x(droit)");
        sb.ligne("        WHERE c.oid = t.attrelid AND c.oid = ANY (nos_tables) AND t.attnum > 0 AND NOT t.attisdropped");
        sb.ligne("          AND NOT o.rolsuper AND pg_catalog.left(o.rolname, 3) <> 'pg_' AND o.oid <> ALL (proprietaires)");
        sb.ligne("          AND pg_catalog.has_column_privilege(o.oid, c.oid, t.attnum, x.droit)");
        if (badge == null) {
            sb.ligne("          AND NOT (o.oid = ANY (membres_app) AND pg_catalog.has_column_privilege(app, c.oid, t.attnum, x.droit))) AS v");
        } else {
            // un membre du rôle du badge (son rôle de connexion) a ce que ce rôle a, rien de plus ; les deux familles de membres
            // sont disjointes (verifierLeBadge).
            sb.ligne("          AND NOT (o.oid = ANY (membres_app) AND pg_catalog.has_column_privilege(app, c.oid, t.attnum, x.droit))");
            sb.ligne("          AND NOT (o.oid = ANY (membres_badge) AND pg_catalog.has_column_privilege(badge, c.oid, t.attnum, x.droit))) AS v");
        }
        sb.ligne("    ORDER BY v.qui, v.relname, v.attname NULLS FIRST, v.droit LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'le role % a le droit % sur la table % sans en avoir besoin (droit direct, ou herite d''un "
                + "role dont il est membre) ; installation annulee', d.qui, d.droit,");
        sb.ligne("      d.relname || CASE WHEN d.attname IS NULL THEN '' ELSE ' (colonne ' || d.attname || ')' END;");
        sb.ligne("  END IF;");
        // 5. Ce que le rôle applicatif, et donc chacun de ses membres, ne doit jamais avoir.
        for (InfoTable table : modele.tables.values()) {
            String nomDeTable = "'" + Sql.table(Sql.litteralDeNom(table.nom())) + "'";
            for (InfoChamp c : table.champs.values()) {
                String colonne = "'" + Sql.litteralDeNom(c.nom()) + "'";
                if (c.type.genre == Type.Genre.SECRET) {
                    sb.ligne("  IF pg_catalog.has_column_privilege(" + texteDuRole + ", " + nomDeTable + ", " + colonne
                            + ", 'SELECT') THEN");
                    sb.ligne("    RAISE EXCEPTION 'une colonne Secret est lisible par le role applicatif : installation annulee';");
                    sb.ligne("  END IF;");
                }
                if (autorite.contains(c)) {
                    sb.ligne("  IF pg_catalog.has_column_privilege(" + texteDuRole + ", " + nomDeTable + ", " + colonne
                            + ", 'INSERT, UPDATE') THEN");
                    sb.ligne("    RAISE EXCEPTION 'un champ d''autorite est modifiable par le role applicatif : installation annulee';");
                    sb.ligne("  END IF;");
                }
                if (c.decl.changee()) {
                    sb.ligne("  IF pg_catalog.has_column_privilege(" + texteDuRole + ", " + nomDeTable + ", " + colonne
                            + ", 'INSERT') THEN");
                    sb.ligne("    RAISE EXCEPTION 'une date de modification est remplie a la creation par le role applicatif : installation annulee';");
                    sb.ligne("  END IF;");
                }
                if (c.decl.date()) {
                    sb.ligne("  IF pg_catalog.has_column_privilege(" + texteDuRole + ", " + nomDeTable + ", " + colonne
                            + ", 'INSERT, UPDATE') THEN");
                    sb.ligne("    RAISE EXCEPTION 'une date posee par la base est modifiable par le role applicatif : installation annulee';");
                    sb.ligne("  END IF;");
                }
                if (badge != null && table == badge.table()) {
                    // le rôle applicatif ne crée aucun compte, n'écrit ni l'identifiant ni le secret.
                    String droits = c == badge.login() || c == badge.secret() ? "'INSERT, UPDATE'" : "'INSERT'";
                    sb.ligne("  IF pg_catalog.has_column_privilege(" + texteDuRole + ", " + nomDeTable + ", " + colonne
                            + ", " + droits + ") THEN");
                    sb.ligne("    RAISE EXCEPTION 'le role applicatif peut creer un compte, ou ecrire l''identifiant ou le "
                            + "secret du badge : installation annulee';");
                    sb.ligne("  END IF;");
                }
            }
        }
        verifierLEtatRls();
        sb.ligne("END");
        sb.ligne("$langage$;");
        sb.ligne("");
    }

    /**
     * Aucun rôle, hors propriétaires, n'est membre à la fois du rôle applicatif et du rôle du badge (l'un des deux
     * compris) : l'application ne lit jamais une empreinte. 2.
     * 3. Il n'a aucun autre droit sur une colonne de nos tables. 4. Il n'a aucun droit sur une table entière.
     */
    private void verifierLeBadge() {
        String table = "'" + Sql.table(Sql.litteralDeNom(badge.table().nom())) + "'";
        String cle = "'" + Sql.litteralDeNom(badge.cle().nom()) + "'";
        String login = "'" + Sql.litteralDeNom(badge.login().nom()) + "'";
        String secret = "'" + Sql.litteralDeNom(badge.secret().nom()) + "'";
        sb.ligne("  SELECT o.rolname AS qui INTO d FROM pg_catalog.pg_roles AS o");
        sb.ligne("    WHERE o.oid = ANY (membres_app) AND o.oid = ANY (membres_badge) AND o.oid <> ALL (proprietaires)");
        sb.ligne("    ORDER BY o.rolname LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'le role % est a la fois du cote du role applicatif et du cote du role du badge (membre, ou "
                + "l''un des deux) : l''application lirait les empreintes ; installation annulee', d.qui;");
        sb.ligne("  END IF;");
        sb.ligne("  IF NOT (pg_catalog.has_column_privilege(badge, " + table + ", " + cle + ", 'SELECT')");
        sb.ligne("      AND pg_catalog.has_column_privilege(badge, " + table + ", " + secret + ", 'SELECT')");
        sb.ligne("      AND pg_catalog.has_column_privilege(badge, " + table + ", " + cle + ", 'INSERT')");
        sb.ligne("      AND pg_catalog.has_column_privilege(badge, " + table + ", " + login + ", 'INSERT')");
        sb.ligne("      AND pg_catalog.has_column_privilege(badge, " + table + ", " + secret + ", 'INSERT')");
        sb.ligne("      AND pg_catalog.has_column_privilege(badge, " + table + ", " + secret + ", 'UPDATE')) THEN");
        sb.ligne("    RAISE EXCEPTION 'le role du badge n''a pas SELECT sur la cle et le secret, INSERT sur la cle, "
                + "l''identifiant et le secret, UPDATE sur le secret de la table des comptes : installation annulee';");
        sb.ligne("  END IF;");
        sb.ligne("  SELECT c.relname, t.attname, x.droit INTO d");
        sb.ligne("    FROM pg_catalog.pg_attribute AS t JOIN pg_catalog.pg_class AS c ON c.oid = t.attrelid,");
        sb.ligne("      pg_catalog.unnest(ARRAY['SELECT', 'INSERT', 'UPDATE', 'REFERENCES']) AS x(droit)");
        sb.ligne("    WHERE c.oid = ANY (nos_tables) AND t.attnum > 0 AND NOT t.attisdropped");
        sb.ligne("      AND pg_catalog.has_column_privilege(badge, c.oid, t.attnum, x.droit)");
        sb.ligne("      AND NOT (c.oid = " + table + "::pg_catalog.regclass AND (x.droit = 'SELECT' AND t.attname IN (" + cle
                + ", " + secret + ")");
        sb.ligne("        OR x.droit = 'INSERT' AND t.attname IN (" + cle + ", " + login + ", " + secret + ")");
        sb.ligne("        OR x.droit = 'UPDATE' AND t.attname = " + secret + "))");
        sb.ligne("    ORDER BY c.relname, t.attname, x.droit LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'le role du badge a le droit % sur la table % (colonne %) : il n''a que SELECT sur la cle "
                + "et le secret, INSERT sur la cle, l''identifiant et le secret, UPDATE sur le secret ; installation "
                + "annulee', d.droit, d.relname, d.attname;");
        sb.ligne("  END IF;");
        sb.ligne("  SELECT c.relname, x.droit INTO d FROM pg_catalog.pg_class AS c, pg_catalog.unnest(droits) AS x(droit)");
        sb.ligne("    WHERE c.oid = ANY (nos_tables) AND pg_catalog.has_table_privilege(badge, c.oid, x.droit)");
        sb.ligne("    ORDER BY c.relname, x.droit LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'le role du badge a le droit % sur toute la table % : installation annulee', d.droit, "
                + "d.relname;");
        sb.ligne("  END IF;");
    }

    /**
     * Fin du bloc final (point A) : un déclencheur d'événement posé dans la base avant l'installation s'exécute au
     * milieu de notre transaction et peut défaire ce qu'elle vient de poser. On relit donc, en dernier : 6. ENABLE et
     * FORCE ROW LEVEL SECURITY sur chaque table ; 7. le propriétaire des tables (celui qui installe) ; 8. la liste
     * EXACTE des politiques (nom, commande, PERMISSIVE, rôle applicatif seul, présence de USING et de WITH CHECK), ni
     * une de plus ni une de moins ; 9. aucun déclencheur ni règle de réécriture ajouté sur nos tables.
     */
    private void verifierLEtatRls() {
        sb.ligne("  SELECT c.relname INTO d FROM pg_catalog.pg_class AS c");
        sb.ligne("    WHERE c.oid = ANY (nos_tables) AND NOT (c.relrowsecurity AND c.relforcerowsecurity) ORDER BY c.relname LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'la securite par lignes (ENABLE et FORCE ROW LEVEL SECURITY) n''est plus active sur la table % : "
                + "installation annulee', d.relname");
        sb.ligne("      USING HINT = 'Un declencheur d''evenement de la base l''a sans doute retiree pendant l''installation.';");
        sb.ligne("  END IF;");
        sb.ligne("  SELECT c.relname, pg_catalog.pg_get_userbyid(c.relowner) AS qui INTO d FROM pg_catalog.pg_class AS c");
        sb.ligne("    WHERE c.oid = ANY (nos_tables)");
        sb.ligne("      AND c.relowner <> (SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = CURRENT_USER) ORDER BY c.relname LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'la table % appartient a %, pas au role qui installe : installation annulee', d.relname, d.qui;");
        sb.ligne("  END IF;");
        sb.ligne("  SELECT c.relname, p.polname INTO d FROM pg_catalog.pg_policy AS p JOIN pg_catalog.pg_class AS c ON c.oid = p.polrelid");
        if (badge == null) {
            sb.ligne("    WHERE p.polrelid = ANY (nos_tables) AND NOT (p.polpermissive AND p.polroles = ARRAY[app]::pg_catalog.oid[]");
        } else {
            sb.ligne("    WHERE p.polrelid = ANY (nos_tables) AND NOT (p.polpermissive AND p.polroles = ARRAY[CASE WHEN c.relname = '"
                    + Sql.litteralDeNom(badge.table().nom()) + "' AND p.polname IN ('" + POLITIQUE_DU_BADGE + "', '"
                    + POLITIQUE_DE_LA_CREATION + "', '" + POLITIQUE_DU_REHACHAGE + "') THEN badge ELSE app END]::pg_catalog.oid[]");
        }
        sb.ligne("      AND (p.polqual IS NOT NULL) = (p.polcmd <> 'a') AND (p.polwithcheck IS NOT NULL) = (p.polcmd IN ('a', 'w'))");
        sb.ligne("      AND (c.relname || '|' || p.polname || '|' || p.polcmd::pg_catalog.text) = ANY (attendues))");
        sb.ligne("    ORDER BY c.relname, p.polname LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'la politique % de la table % n''est pas une de celles du schema (nom, commande, PERMISSIVE, role "
                + "applicatif seul) : installation annulee', d.polname, d.relname;");
        sb.ligne("  END IF;");
        sb.ligne("  SELECT a.politique INTO d FROM pg_catalog.unnest(attendues) AS a(politique)");
        sb.ligne("    WHERE a.politique <> ALL (ARRAY(SELECT c.relname || '|' || p.polname || '|' || p.polcmd::pg_catalog.text");
        sb.ligne("      FROM pg_catalog.pg_policy AS p JOIN pg_catalog.pg_class AS c ON c.oid = p.polrelid WHERE p.polrelid = ANY (nos_tables)))");
        sb.ligne("    ORDER BY a.politique LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'la politique attendue % manque (table|nom|commande) : installation annulee', d.politique;");
        sb.ligne("  END IF;");
        sb.ligne("  SELECT v.relname, v.quoi INTO d FROM (");
        sb.ligne("      SELECT c.relname, t.tgname AS quoi FROM pg_catalog.pg_trigger AS t JOIN pg_catalog.pg_class AS c ON c.oid = t.tgrelid");
        sb.ligne("        WHERE t.tgrelid = ANY (nos_tables) AND NOT t.tgisinternal");
        sb.ligne("      UNION ALL");
        sb.ligne("      SELECT c.relname, r.rulename FROM pg_catalog.pg_rewrite AS r JOIN pg_catalog.pg_class AS c ON c.oid = r.ev_class");
        sb.ligne("        WHERE r.ev_class = ANY (nos_tables)) AS v");
        sb.ligne("    ORDER BY v.relname, v.quoi LIMIT 1;");
        sb.ligne("  IF FOUND THEN");
        sb.ligne("    RAISE EXCEPTION 'un declencheur ou une regle de reecriture (%) est pose sur la table % : le schema n''en cree "
                + "aucun ; installation annulee', d.quoi, d.relname;");
        sb.ligne("  END IF;");
        sb.ligne("  SELECT pg_catalog.string_agg(pg_catalog.quote_ident(e.evtname), ', ' ORDER BY e.evtname) AS quoi INTO d");
        sb.ligne("    FROM pg_catalog.pg_event_trigger AS e WHERE e.evtenabled <> 'D';");
        sb.ligne("  IF d.quoi IS NOT NULL THEN");
        sb.ligne("    RAISE WARNING 'declencheur d''evenement actif dans la base (%) : etat RLS, proprietaires et liste des politiques "
                + "relus, mais pas le texte des conditions des politiques', d.quoi");
        sb.ligne("      USING HINT = 'Verifier ce que fait ce declencheur, ou le desactiver pendant l''installation.';");
        sb.ligne("  END IF;");
    }

    private void droit(String commande, List<InfoChamp> champs, String nom, String role) {
        if (champs.isEmpty()) {
            return; // aucune colonne : le droit n'est pas donné du tout
        }
        List<String> colonnes = new ArrayList<>();
        for (InfoChamp c : champs) {
            colonnes.add(Sql.identifiant(c.nom()));
        }
        sb.ligne("GRANT " + commande + " (" + String.join(", ", colonnes) + ") ON " + nom + " TO " + role + ";");
    }

    /** La définition d'une colonne. Toutes les colonnes sont NOT NULL ; les contraintes sont nommées à part. */
    private String colonne(InfoChamp champ) {
        String nom = Sql.identifiant(champ.nom());
        switch (champ.type.genre) {
            case ID:
                return nom + " uuid DEFAULT pg_catalog.gen_random_uuid() NOT NULL";
            case REF:
                return nom + " uuid NOT NULL";
            case BOOL:
                // Un champ d'autorité ne peut pas être fourni par l'application : il lui faut une valeur, la plus fermée.
                return nom + (autorite.contains(champ) ? " boolean DEFAULT FALSE NOT NULL" : " boolean NOT NULL");
            case INT:
                return nom + (champ.decl.date() ? " bigint DEFAULT " + HEURE_DE_LA_TRANSACTION + " NOT NULL"
                        : champ.decl.changee() ? " bigint DEFAULT 0 NOT NULL"
                        : " bigint NOT NULL");
            case TEXT:
            case EMAIL:
            case SECRET:
                return nom + " text NOT NULL";
            default:
                throw new IllegalStateException("type en erreur arrivé jusqu'au générateur");
        }
    }

    /** La condition CHECK d'une colonne, ou null si elle n'en a pas. */
    private String verification(InfoChamp champ) {
        String nom = Sql.identifiant(champ.nom());
        Type type = champ.type;
        switch (type.genre) {
            case INT:
                return type.borne ? nom + " BETWEEN " + nombre(type.min) + " AND " + nombre(type.max) : null;
            case TEXT:
                if (!type.borne) {
                    throw new IllegalStateException("Text sans borne arrivé jusqu'au générateur (S004 aurait dû refuser)");
                }
                return "pg_catalog.char_length(" + nom + ") BETWEEN " + nombre(type.min) + " AND " + nombre(type.max);
            case EMAIL:
                return "pg_catalog.char_length(" + nom + ") BETWEEN 3 AND " + Limites.EMAIL_MAX + " AND position('@' IN " + nom + ") > 1";
            case SECRET:
                // La colonne recevra un haché (étape suivante) : sa taille est fixée ici,
                // les bornes du source portent sur la valeur avant hachage.
                return "pg_catalog.char_length(" + nom + ") BETWEEN 1 AND 255";
            default:
                return null;
        }
    }

    /** Un nombre, réécrit depuis sa valeur ; un négatif est mis entre parenthèses (jamais « - - »). */
    private static String nombre(long valeur) {
        return valeur < 0 ? "(" + valeur + ")" : Long.toString(valeur);
    }

    // ------------------------------------------------------------------ politiques

    private void creerPolitiques(InfoTable table, String role) {
        String nom = Sql.table(table.nom());
        Map<String, Integer> numeros = new HashMap<>();
        nomsDesPolitiques.put(table, new ArrayList<>());

        // La règle de lecture finale de la table (ses règles `read` réunies par OR), écrite une fois. Elle entre dans le USING
        // de chaque politique UPDATE et DELETE : on ne modifie ni ne supprime jamais une ligne qu'on ne peut pas lire.
        compteurAlias = 0;
        Tampon l = new Tampon(new Tampon.Budget(Limites.TAILLE_MAX_SORTIES));
        int nbLectures = 0;
        for (InfoRegle r : table.regles) {
            if (r.regle.operation() == Operation.READ) {
                l.ajouter(nbLectures++ == 0 ? "(" : " OR (");
                condition(l, r.regle.condition(), table);
                l.ajouter(")");
            }
        }
        if (nbLectures == 0) {
            throw new IllegalStateException("table sans règle de lecture arrivée jusqu'au générateur (S001 aurait dû refuser)");
        }
        String lecture = l.toString();
        int aliasDeLaLecture = compteurAlias;

        for (InfoRegle r : table.regles) {
            Operation operation = r.regle.operation();
            // Les alias d'une règle d'écriture ou de suppression continuent après ceux de la lecture,
            // avec laquelle elle partage le USING : chaque alias reste unique dans sa politique.
            compteurAlias = operation == Operation.READ ? 0 : aliasDeLaLecture;
            // La condition est écrite une fois, dans un tampon borné à part, puis recopiée
            // (trois fois pour `write`) dans le schéma, où chaque copie est comptée.
            Tampon t = new Tampon(new Tampon.Budget(Limites.TAILLE_MAX_SORTIES));
            condition(t, r.regle.condition(), table);
            String condition = t.toString();
            List<int[]> places = new ArrayList<>();
            String debut = " ON " + nom + " FOR %s TO " + role;
            switch (operation) {
                case READ:
                    emettre(places, "CREATE POLICY " + nomDePolitique(table, "read", 'r', numeros) + String.format(debut, "SELECT"),
                            " USING (", null, condition, null);
                    break;
                case WRITE:
                    emettre(places, "CREATE POLICY " + nomDePolitique(table, "insert", 'a', numeros) + String.format(debut, "INSERT"),
                            " WITH CHECK (", null, condition, null);
                    emettre(places, "CREATE POLICY " + nomDePolitique(table, "update", 'w', numeros) + String.format(debut, "UPDATE"),
                            " USING (", lecture, condition, table.changee == null ? condition : "(" + condition + ") AND "
                                    + Sql.identifiant(table.changee.nom()) + " = " + HEURE_DE_LA_TRANSACTION);
                    break;
                case DELETE:
                    emettre(places, "CREATE POLICY " + nomDePolitique(table, "delete", 'd', numeros) + String.format(debut, "DELETE"),
                            " USING (", lecture, condition, null);
                    break;
                default:
                    throw new IllegalStateException("opération inconnue");
            }
            politiques.put(r, places);
            nbPolitiques += places.size();
        }
        if (badge != null && table == badge.table()) {
            // les politiques du rôle du badge, les seules qui le visent. Sans l'adresse posée par l'hôte, la comparaison avec NULL
            // répond non : aucune ligne lue, créée ni refaite.
            String r = Sql.identifiant(roleDuBadge(nomDuRole));
            String condition = conditionDuBadge(badge.login());
            nomsDesPolitiques.get(table).add(Sql.litteralDeNom(table.nom()) + "|" + POLITIQUE_DU_BADGE + "|r");
            sb.ligne("CREATE POLICY " + Sql.identifiant(POLITIQUE_DU_BADGE) + " ON " + nom + " FOR SELECT TO " + r
                    + " USING (" + condition + ");");
            nomsDesPolitiques.get(table).add(Sql.litteralDeNom(table.nom()) + "|" + POLITIQUE_DE_LA_CREATION + "|a");
            sb.ligne("CREATE POLICY " + Sql.identifiant(POLITIQUE_DE_LA_CREATION) + " ON " + nom + " FOR INSERT TO " + r
                    + " WITH CHECK (" + condition + ");");
            nomsDesPolitiques.get(table).add(Sql.litteralDeNom(table.nom()) + "|" + POLITIQUE_DU_REHACHAGE + "|w");
            sb.ligne("CREATE POLICY " + Sql.identifiant(POLITIQUE_DU_REHACHAGE) + " ON " + nom + " FOR UPDATE TO " + r
                    + " USING (" + condition + ") WITH CHECK (" + condition + ");");
        }
        sb.ligne("");
    }

    /**
     * Écrit une politique sur une ligne et retient où elle se trouve.
     *
     * @param lecture la règle de lecture finale à exiger en plus dans la première clause, ou null
     * @param controle la condition du WITH CHECK d'un UPDATE, ou null : la même, et, si la table a un champ `changed`
     * (
     *                 Aucun UPDATE du rôle applicatif ne passe alors sans dater la ligne, même écrit par une autre
     *                 voie que l'hôte.
     */
    private void emettre(List<int[]> places, String debut, String clause, String lecture, String condition,
            String controle) {
        int depart = sb.longueur();
        sb.ajouter(debut).ajouter(clause);
        if (lecture != null) {
            sb.ajouter("(").ajouter(lecture).ajouter(") AND (").ajouter(condition).ajouter(")");
        } else {
            sb.ajouter(condition);
        }
        sb.ajouter(")");
        if (controle != null) {
            sb.ajouter(" WITH CHECK (").ajouter(controle).ajouter(")");
        }
        sb.ajouter(";");
        places.add(new int[] {depart, sb.longueur()});
        sb.ajouter("\n");
    }

    /**
     * Un nom de politique est unique par table dans PostgreSQL : « read$1 », « read$2 »...
     * suffisent, ne dépendent d'aucun nom du source et restent très loin des 63 octets.
     */
    private String nomDePolitique(InfoTable table, String genre, char commande, Map<String, Integer> numeros) {
        int numero = numeros.merge(genre, 1, Integer::sum);
        // Retenu pour le bloc final, qui relit la liste exacte des politiques :
        // « Table|nom|commande », commande comme dans pg_policy.polcmd.
        nomsDesPolitiques.get(table).add(Sql.litteralDeNom(table.nom()) + "|" + genre + "$" + numero + "|" + commande);
        return Sql.identifiant(genre + "$" + numero);
    }

    // ------------------------------------------------------------------ expressions

    private void condition(Tampon t, Expr e, InfoTable table) {
        if (e instanceof Jamais) {
            t.ajouter("FALSE");
        } else if (e instanceof Toujours) {
            t.ajouter("TRUE");
        } else if (e instanceof Connecte) {
            t.ajouter(CONNECTE);
        } else {
            expr(t, e, table);
        }
    }

    /** Toute sous-expression composée est écrite entre parenthèses : la priorité vient de l'arbre, pas du SQL. */
    private void expr(Tampon t, Expr e, InfoTable table) {
        if (e instanceof Booleen b) {
            t.ajouter(b.valeur() ? "TRUE" : "FALSE");
        } else if (e instanceof Moi) {
            t.ajouter(MOI);
        } else if (e instanceof Ceci) {
            t.ajouter(Sql.colonne(table.nom(), cle(table).nom()));
        } else if (e instanceof Chemin c) {
            chemin(t, c, table);
        } else if (e instanceof Comparaison c) {
            t.ajouter("(");
            expr(t, c.gauche(), table);
            t.ajouter(c.egal() ? " = " : " <> ");
            expr(t, c.droite(), table);
            t.ajouter(")");
        } else if (e instanceof Non n) {
            t.ajouter("(NOT ");
            expr(t, n.operande(), table);
            t.ajouter(")");
        } else if (e instanceof Et et) {
            joindre(t, et.operandes(), " AND ", table);
        } else if (e instanceof Ou ou) {
            joindre(t, ou.operandes(), " OR ", table);
        } else if (e instanceof Existe ex) {
            InfoTable cible = tableExistante(ex.table());
            // L'alias contient « $ », qu'aucun nom du source ne peut contenir : pas de collision possible.
            String alias = Sql.identifiant("e$" + (++compteurAlias));
            t.ajouter("EXISTS (SELECT 1 FROM " + Sql.table(cible.nom()) + " AS " + alias + " WHERE ");
            boolean premiere = true;
            for (Condition c : ex.conditions()) {
                champExistant(cible, c.champ());
                t.ajouter((premiere ? "(" : " AND (") + alias + "." + Sql.identifiant(c.champ()) + " = ");
                expr(t, c.valeur(), table);
                t.ajouter(")");
                premiere = false;
            }
            // OFFSET 0 ne retire aucune ligne, mais PostgreSQL ne réécrit pas une telle sous-requête : il cherche la ligne à chaque
            // fois, par l'index, et n'a pas le choix de lire d'avance toutes celles de `me` (« hashed SubPlan »), dont d'autres
            // comptes décident le nombre.
            t.ajouter(" OFFSET 0)");
        } else {
            throw new IllegalStateException("expression inattendue : " + e.getClass());
        }
    }

    private void joindre(Tampon t, List<Expr> operandes, String operateur, InfoTable table) {
        t.ajouter("(");
        for (int k = 0; k < operandes.size(); k++) {
            if (k > 0) {
                t.ajouter(operateur);
            }
            expr(t, operandes.get(k), table);
        }
        t.ajouter(")");
    }

    /**
     * a.b.c : la colonne a de la ligne, puis une sous-requête par référence traversée.
     * Exemple, depuis Share : note.author devient
     * (SELECT "p$1"."author" FROM "public"."Note" AS "p$1" WHERE "p$1"."id" = "Share"."note")
     * La sous-requête la plus extérieure est écrite d'abord ; la plus intérieure porte le plus petit numéro.
     */
    private void chemin(Tampon t, Chemin c, InfoTable table) {
        List<InfoChamp> champs = modele.resoudreChemin(table, c, null);
        if (champs == null) {
            throw new IllegalStateException("chemin faux arrivé jusqu'au générateur");
        }
        int base = compteurAlias;
        compteurAlias += champs.size() - 1;
        for (int k = champs.size() - 1; k >= 1; k--) {
            InfoTable cible = tableExistante(champs.get(k - 1).type.table);
            String alias = Sql.identifiant("p$" + (base + k));
            t.ajouter("(SELECT " + alias + "." + Sql.identifiant(champs.get(k).nom()) + " FROM "
                    + Sql.table(cible.nom()) + " AS " + alias + " WHERE " + alias + "."
                    + Sql.identifiant(cle(cible).nom()) + " = ");
        }
        t.ajouter(Sql.colonne(table.nom(), champs.get(0).nom()));
        for (int k = 1; k < champs.size(); k++) {
            t.ajouter(")");
        }
    }

    // ------------------------------------------------------------------ garde-fous

    // Le générateur ne tourne que sur un modèle sans erreur. Si une de ces vérifications
    // échoue, c'est un bogue du compilateur : on lève, et la compilation échoue (erreur I001)
    // au lieu d'écrire un SQL douteux.

    private InfoTable tableExistante(String nom) {
        InfoTable table = nom == null ? null : modele.tables.get(nom);
        if (table == null) {
            throw new IllegalStateException("table inconnue arrivée jusqu'au générateur");
        }
        return table;
    }

    private static InfoChamp cle(InfoTable table) {
        if (table.cle == null) {
            throw new IllegalStateException("table sans clé arrivée jusqu'au générateur");
        }
        return table.cle;
    }

    private static void champExistant(InfoTable table, String nom) {
        if (!table.champs.containsKey(nom)) {
            throw new IllegalStateException("champ inconnu arrivé jusqu'au générateur");
        }
    }
}
