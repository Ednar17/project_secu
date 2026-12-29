package langage.tests;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import langage.Compilateur;
import langage.Resultat;
import langage.diagnostic.Diagnostic;
import langage.generation.GenerateurSql;

/** Ce que les tests partagent : petits programmes de base, compilation, vérifications, dossiers temporaires. */
final class Outils {

    private Outils() {
    }

    /** Le dossier du projet, donné au lanceur. */
    static Path racine;

    // ------------------------------------------------------------------ programmes de base

    /** Une table User complète : lignes 1 à 6. */
    static final String USER = "table User {\n id: Id\n access read when id == me\n access write when id == me\n"
            + " access delete when never\n}\n";

    /** Les trois règles obligatoires, fermées. */
    static final String FERME = " access read when never\n access write when never\n access delete when never\n";

    /** Les champs de la table T de regle() : lignes 9 à 15. */
    static final String CHAMPS = " owner: Ref<User>\n title: Text<1..9>\n flag: Bool\n n: Int\n mail: Email\n"
            + " pw: Secret<Text<8..64>>\n other: Ref<T>\n";

    /** Ligne de la règle de lecture dans regle(). */
    static final int LIGNE_REGLE = 16;

    /** User, puis une table T { id: Id, corps, trois règles fermées }. Le corps commence ligne 9. */
    static String table(String corps) {
        return USER + "table T {\n id: Id\n" + corps + FERME + "}\n";
    }

    /** User, puis une table T avec les champs de CHAMPS et cette condition de lecture, ligne 16. */
    static String regle(String condition) {
        return USER + "table T {\n id: Id\n" + CHAMPS + " access read when " + condition
                + "\n access write when never\n access delete when never\n}\n";
    }

    // ------------------------------------------------------------------ compilation et vérifications

    static Resultat compiler(String texte) {
        return Compilateur.compilerTexte("test.lg", texte);
    }

    static List<String> codes(Resultat r) {
        List<String> codes = new ArrayList<>();
        for (Diagnostic d : r.erreurs()) {
            codes.add(d.code() + "@" + d.position().ligne());
        }
        return codes;
    }

    /** Le programme compile sans erreur et produit ses deux sorties. */
    static Resultat accepte(String texte) {
        Resultat r = compiler(texte);
        Verif.vrai(r.erreurs().isEmpty(), "aucune erreur attendue, obtenu : " + r.erreurs());
        Verif.vrai(r.reussie() && r.schemaSql() != null && r.rapport() != null, "les deux sorties sont produites");
        return r;
    }

    /** Le programme est refusé par exactement UNE erreur, avec ce code et cette ligne ; aucune sortie. */
    static Resultat refuseSeul(String texte, String code, int ligne) {
        Resultat r = compiler(texte);
        Verif.egal(List.of(code + "@" + ligne), codes(r), "erreurs pour :\n" + texte);
        Verif.vrai(r.schemaSql() == null && r.rapport() == null, "aucune sortie quand il y a une erreur");
        return r;
    }

    /** Le programme est refusé ; toutes les erreurs ont ce code, et l'une d'elles est à cette ligne. */
    static Resultat refuse(String texte, String code, int ligne) {
        Resultat r = compiler(texte);
        List<String> codes = codes(r);
        Verif.vrai(!codes.isEmpty(), "une erreur " + code + " était attendue pour :\n" + texte);
        for (Diagnostic d : r.erreurs()) {
            Verif.egal(code, d.code(), "code inattendu (" + d + ") pour :\n" + texte);
        }
        Verif.vrai(codes.contains(code + "@" + ligne), "erreur " + code + " attendue ligne " + ligne + ", obtenu " + codes);
        Verif.vrai(r.schemaSql() == null && r.rapport() == null, "aucune sortie quand il y a une erreur");
        return r;
    }

    // ------------------------------------------------------------------ lecture critique du SQL

    /** Les seuls mots que le générateur a le droit d'écrire hors des guillemets. */
    private static final java.util.Set<String> MOTS_SQL = java.util.Set.of(
            "BEGIN", "COMMIT", "INDEX", "CREATE", "ROLE", "NOLOGIN", "NOSUPERUSER", "NOCREATEDB", "NOCREATEROLE",
            "NOREPLICATION", "NOBYPASSRLS", "TABLE", "uuid", "PRIMARY", "KEY", "DEFAULT", "gen_random_uuid",
            "text", "NOT", "NULL", "CHECK", "char_length", "BETWEEN", "AND", "position", "IN", "pg_catalog", "bigint",
            "boolean", "ALTER", "ENABLE", "FORCE", "ROW", "LEVEL", "SECURITY", "GRANT", "SELECT", "INSERT",
            "UPDATE", "DELETE", "ON", "TO", "ADD", "FOREIGN", "REFERENCES", "RESTRICT", "POLICY", "FOR",
            "USING", "WITH", "EXISTS", "OFFSET", "FROM", "AS", "WHERE", "OR", "NULLIF", "current_setting", "true",
            "TRUE", "FALSE", "CONSTRAINT", "SCHEMA", "USAGE", "IS", "REVOKE", "ALL", "PUBLIC");

    // Les trois blocs de code du schéma, recopiés ici à la main depuis le générateur : un test exige
    // qu'ils soient là tels quels. Seuls changent le nom du rôle (@ROLE@), la liste des tables
    // (@TABLES@ : une ligne par table) et les contrôles des colonnes Secret et d'autorité (@COLONNES@).

    /** Le bloc du rôle, juste après BEGIN : création ou refus du rôle, contrôles de ses membres (44, 45, 52). */
    static final String BLOC_DU_ROLE = blocDuRole("app");

    /** Le bloc attendu pour ce nom de rôle : seul le nom change. */
    static String blocDuRole(String role) {
        return MODELE_DU_ROLE.replace("@ROLE@", role);
    }

    /**
     * Le bloc attendu pour un rôle de l'hôte (badge, état partagé) : celui du rôle applicatif, renommé, et l'arrêt quand ce
     * rôle existe déjà avec des membres.
     */
    static String blocDuRoleDeLHote(String role, String qui) {
        String avant = "    RAISE EXCEPTION 'le role " + role + " existe deja et il est membre d''un autre role';\n";
        String bloc = blocDuRole(role).replace("role applicatif", qui);
        Verif.egal(1, compter(bloc, avant), "l'endroit de l'arrêt");
        return bloc.replace(avant, avant + """
  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_auth_members AS m JOIN pg_catalog.pg_roles AS r ON r.oid = m.roleid
      JOIN pg_catalog.pg_roles AS o ON o.oid = m.member WHERE r.rolname = '@ROLE@' AND o.rolname <> CURRENT_USER) THEN
    IF COALESCE(pg_catalog.current_setting('langage.roles_avec_membres', true), '') <> 'admis' THEN
      RAISE EXCEPTION 'le role @ROLE@ (@QUI@) existe deja et il a des membres : une autre application de ce serveur s''en sert peut-etre ; installation annulee'
        USING HINT = 'Compiler avec un autre --role. Si ces membres sont bien ceux de cette application : SET langage.roles_avec_membres = ''admis''; dans la session qui installe.';
    END IF;
    RAISE WARNING 'le role @ROLE@ (@QUI@) existe deja et il a des membres : admis par celui qui installe';
""".replace("@ROLE@", role).replace("@QUI@", qui));
    }

    /** Exige les trois blocs de code (rôle, retrait des droits, vérification finale), et rend le schéma sans eux. */
    static String sansLeBlocDuRole(String sql) {
        return sansLeBlocDuRole(sql, "app");
    }

    static String sansLeBlocDuRole(String sql, String role) {
        if (!sql.contains("BEGIN;")) {
            return sql; // un morceau de SQL donné par un test, pas un schéma entier
        }
        String bloc = blocDuRole(role);
        String debut = "\nBEGIN;\n\n" + GenerateurSql.CHEMIN_DE_RECHERCHE + "\n\n" + bloc;
        Verif.egal(1, compter(sql, debut), "le chemin de recherche, puis le bloc du rôle, tels quels, juste après BEGIN");
        String reste = sansLeBlocDeRetrait(sansLeBlocDeVerification(sql.replace(bloc, "").replace(GenerateurSql.CHEMIN_DE_RECHERCHE + "\n\n", ""), role), role);
        Verif.vrai(!reste.contains("$langage$") && !reste.contains("DO "), "aucun autre bloc de code");
        return reste;
    }

    private static final String DEBUT_DE_BLOC_DES_TABLES = "\nDO $langage$\nDECLARE\n  nos_tables";
    private static final String NOM = "[A-Za-z_][A-Za-z0-9_]*";
    private static final String LIGNE_DE_TABLE = "    '\"public\"\\.\"" + NOM + "\"'::pg_catalog\\.regclass";

    /** Exige que le bloc suive son modèle, ligne à ligne ; les lignes variables ne portent qu'un nom du langage. */
    private static void conforme(String bloc, String modele, String role, String quoi) {
        String[] lignes = bloc.split("\n", -1);
        int i = 0;
        for (String attendue : modele.replace("@ROLE@", role).split("\n", -1)) {
            if (attendue.equals("@TABLES@")) {
                while (i < lignes.length && lignes[i].matches(LIGNE_DE_TABLE + ",")) {
                    i++;
                }
                Verif.vrai(i < lignes.length && lignes[i].matches(LIGNE_DE_TABLE + "\\]::pg_catalog\\.oid\\[\\];"),
                        quoi + " : fin de la liste des tables attendue, obtenu " + (i < lignes.length ? lignes[i] : "rien"));
                i++;
            } else if (attendue.equals("@POLITIQUES@")) {
                String politique = "    '" + NOM + "\\|(read|insert|update|delete)\\$[0-9]+\\|[rawd]'";
                while (i < lignes.length && lignes[i].matches(politique + ",")) {
                    i++;
                }
                Verif.vrai(i < lignes.length && lignes[i].matches(politique + "\\]::pg_catalog\\.text\\[\\];"),
                        quoi + " : fin de la liste des politiques attendue, obtenu " + (i < lignes.length ? lignes[i] : "rien"));
                i++;
            } else if (attendue.equals("@COLONNES@")) {
                while (i + 2 < lignes.length && lignes[i].matches("  IF pg_catalog\\.has_column_privilege\\('" + role
                        + "', '\"public\"\\.\"" + NOM + "\"', '" + NOM + "', '(SELECT|INSERT, UPDATE)'\\) THEN")) {
                    boolean secret = lignes[i].endsWith("'SELECT') THEN");
                    Verif.egal(secret
                            ? "    RAISE EXCEPTION 'une colonne Secret est lisible par le role applicatif : installation annulee';"
                            : "    RAISE EXCEPTION 'un champ d''autorite est modifiable par le role applicatif : installation annulee';",
                            lignes[i + 1], quoi + " : message du contrôle de colonne");
                    Verif.egal("  END IF;", lignes[i + 2], quoi + " : fin du contrôle de colonne");
                    i += 3;
                }
            } else {
                Verif.egal(attendue, i < lignes.length ? lignes[i] : null, quoi + " : ligne " + (i + 1));
                i++;
            }
        }
        Verif.egal(lignes.length, i, quoi + " : rien après le modèle");
    }

    /**
     * Exige le bloc final de vérification des droits, une fois, juste avant COMMIT, conforme à son modèle ;
     * rend le schéma sans lui.
     */
    static String sansLeBlocDeVerification(String sql, String role) {
        String fin = "$langage$;\n\nCOMMIT;\n";
        Verif.vrai(sql.endsWith(fin), "le bloc de vérification des droits termine le schéma, juste avant COMMIT");
        int debut = sql.lastIndexOf(DEBUT_DE_BLOC_DES_TABLES);
        Verif.vrai(debut >= 0, "le bloc de vérification des droits est là");
        conforme(sql.substring(debut + 1, sql.length() - "\nCOMMIT;\n".length()), MODELE_DE_VERIFICATION, role, "vérification");
        return sql.substring(0, debut + 1) + "COMMIT;\n";
    }

    /** Exige le bloc de retrait des droits déjà en place (le premier bloc sur nos tables), conforme à son modèle. */
    static String sansLeBlocDeRetrait(String sql, String role) {
        int debut = sql.indexOf(DEBUT_DE_BLOC_DES_TABLES);
        Verif.vrai(debut >= 0, "le bloc de retrait des droits est là");
        int fin = sql.indexOf("$langage$;\n", debut) + "$langage$;\n".length();
        conforme(sql.substring(debut + 1, fin), MODELE_DU_RETRAIT, role, "retrait");
        return sql.substring(0, debut + 1) + sql.substring(fin);
    }

    private static final String MODELE_DU_ROLE = """
DO $langage$
DECLARE
  membre record;
  lit_les_mots_de_passe pg_catalog.bool := pg_catalog.has_table_privilege('pg_catalog.pg_authid', 'SELECT');
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = '@ROLE@') THEN
    CREATE ROLE "@ROLE@" NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = '@ROLE@'
      AND (rolcanlogin OR rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb OR rolreplication)) THEN
    RAISE EXCEPTION 'le role @ROLE@ existe deja avec un privilege refuse (LOGIN ou contournement des regles)';
  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_auth_members AS m
      JOIN pg_catalog.pg_roles AS r ON r.oid = m.member WHERE r.rolname = '@ROLE@') THEN
    RAISE EXCEPTION 'le role @ROLE@ existe deja et il est membre d''un autre role';
  END IF;
  IF pg_catalog.has_schema_privilege('public', 'public', 'CREATE') THEN
    RAISE EXCEPTION 'PUBLIC peut creer des objets dans le schema public : installation annulee'
      USING DETAIL = 'Tout role pourrait poser des objets a cote des tables (defaut des versions 13 et 14).',
        HINT = 'Le retirer, puis relancer l''installation : REVOKE CREATE ON SCHEMA public FROM PUBLIC;';
  END IF;
  FOR membre IN
    WITH RECURSIVE membres(oid) AS (
        SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = '@ROLE@'
      UNION
        SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN membres AS s ON m.roleid = s.oid)
    SELECT o.oid, o.rolname, o.rolsuper, o.rolbypassrls, o.rolcanlogin
      FROM membres AS s JOIN pg_catalog.pg_roles AS o ON o.oid = s.oid
      WHERE o.rolname <> CURRENT_USER ORDER BY o.rolname
  LOOP
    IF membre.rolsuper OR membre.rolbypassrls THEN
      RAISE EXCEPTION 'le role % est membre du role applicatif et il a SUPERUSER ou BYPASSRLS : les regles ne s''appliqueraient pas a lui ; installation annulee', membre.rolname;
    END IF;
    IF pg_catalog.pg_has_role(membre.oid, CURRENT_USER, 'MEMBER') THEN
      RAISE EXCEPTION 'le role % (role applicatif ou membre) est membre du role qui installe, %, qui sera proprietaire des tables : il pourrait retirer les regles ; installation annulee', membre.rolname, CURRENT_USER;
    END IF;
    IF membre.oid = (SELECT d.datdba FROM pg_catalog.pg_database AS d WHERE d.datname = pg_catalog.current_database()) THEN
      RAISE EXCEPTION 'le role % (role applicatif ou membre) est proprietaire de la base % : il pourrait supprimer les tables ; installation annulee', membre.rolname, pg_catalog.current_database();
    END IF;
    IF pg_catalog.pg_has_role(membre.oid,
        (SELECT n.nspowner FROM pg_catalog.pg_namespace AS n WHERE n.nspname = 'public'), 'MEMBER') THEN
      RAISE EXCEPTION 'le role % (role applicatif ou membre) possede le schema public, ou il est membre de son proprietaire : il pourrait supprimer les tables ; installation annulee', membre.rolname;
    END IF;
    IF pg_catalog.has_schema_privilege(membre.oid, 'public', 'CREATE') THEN
      RAISE EXCEPTION 'le role % (role applicatif ou membre) peut creer des objets dans le schema public : installation annulee', membre.rolname
        USING HINT = pg_catalog.format('Le retirer : REVOKE CREATE ON SCHEMA public FROM %I;', membre.rolname);
    END IF;
    IF NOT membre.rolcanlogin AND lit_les_mots_de_passe THEN
      IF EXISTS (SELECT 1 FROM pg_catalog.pg_authid AS a WHERE a.oid = membre.oid AND a.rolpassword IS NOT NULL) THEN
        RAISE WARNING 'le role % n''a pas LOGIN mais garde un mot de passe : sans effet tant que personne ne lui rend LOGIN', membre.rolname
          USING HINT = pg_catalog.format('Le retirer : ALTER ROLE %I PASSWORD NULL;', membre.rolname);
      END IF;
    END IF;
  END LOOP;
  IF NOT lit_les_mots_de_passe THEN
    RAISE NOTICE 'mots de passe des roles sans LOGIN non controles : % ne peut pas lire pg_authid', CURRENT_USER;
  END IF;
END
$langage$;
""";

    private static final String MODELE_DU_RETRAIT = """
DO $langage$
DECLARE
  nos_tables pg_catalog.oid[] := ARRAY[
@TABLES@
  d record;
BEGIN
  FOR d IN
    SELECT e.nspname, e.relname, e.grantee, CASE WHEN e.grantee = 0 THEN 'PUBLIC'
        ELSE pg_catalog.quote_ident(pg_catalog.pg_get_userbyid(e.grantee)) END AS qui,
        pg_catalog.string_agg(DISTINCT e.privilege_type, ', ' ORDER BY e.privilege_type) AS quoi
      FROM (SELECT n.nspname, c.relname, c.relowner, a.grantee, a.privilege_type
          FROM pg_catalog.pg_class AS c JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace
          CROSS JOIN LATERAL pg_catalog.aclexplode(c.relacl) AS a WHERE c.oid = ANY (nos_tables)
        UNION ALL
        SELECT n.nspname, c.relname, c.relowner, a.grantee, a.privilege_type
          FROM pg_catalog.pg_attribute AS t JOIN pg_catalog.pg_class AS c ON c.oid = t.attrelid
          JOIN pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace
          CROSS JOIN LATERAL pg_catalog.aclexplode(t.attacl) AS a WHERE c.oid = ANY (nos_tables)) AS e
      WHERE e.grantee <> e.relowner
      GROUP BY e.nspname, e.relname, e.grantee ORDER BY e.relname, qui
  LOOP
    RAISE NOTICE 'droit deja en place retire a % sur la table % : % (droits par defaut de la base, ou GRANT pose pendant l''installation)', d.qui, d.relname, d.quoi;
    EXECUTE pg_catalog.format('REVOKE ALL ON TABLE %I.%I FROM %s CASCADE', d.nspname, d.relname, d.qui);
  END LOOP;
END
$langage$;
""";

    private static final String MODELE_DE_VERIFICATION = """
DO $langage$
DECLARE
  nos_tables pg_catalog.oid[] := ARRAY[
@TABLES@
  app pg_catalog.oid := (SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = '@ROLE@');
  droits pg_catalog.text[] := ARRAY['SELECT', 'INSERT', 'UPDATE', 'DELETE', 'TRUNCATE', 'REFERENCES', 'TRIGGER'];
  proprietaires pg_catalog.oid[];
  membres_app pg_catalog.oid[];
  attendues pg_catalog.text[] := ARRAY[
@POLITIQUES@
  d record;
BEGIN
  IF pg_catalog.current_setting('server_version_num')::pg_catalog.int4 >= 170000 THEN
    droits := pg_catalog.array_append(droits, 'MAINTAIN');
  END IF;
  WITH RECURSIVE p(oid) AS (
      SELECT c.relowner FROM pg_catalog.pg_class AS c WHERE c.oid = ANY (nos_tables)
    UNION
      SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN p ON m.roleid = p.oid)
  SELECT pg_catalog.array_agg(p.oid) INTO proprietaires FROM p;
  WITH RECURSIVE membres(oid) AS (
      SELECT app
    UNION
      SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN membres AS s ON m.roleid = s.oid)
  SELECT pg_catalog.array_agg(membres.oid) INTO membres_app FROM membres;
  SELECT e.relname, e.attname, e.privilege_type, e.is_grantable,
      CASE WHEN e.grantee = 0 THEN 'PUBLIC' ELSE pg_catalog.pg_get_userbyid(e.grantee)::pg_catalog.text END AS qui
    INTO d FROM (
      SELECT c.relname, NULL::pg_catalog.name AS attname, c.relowner, a.grantor, a.grantee, a.privilege_type, a.is_grantable
        FROM pg_catalog.pg_class AS c CROSS JOIN LATERAL pg_catalog.aclexplode(c.relacl) AS a
        WHERE c.oid = ANY (nos_tables)
      UNION ALL
      SELECT c.relname, t.attname, c.relowner, a.grantor, a.grantee, a.privilege_type, a.is_grantable
        FROM pg_catalog.pg_attribute AS t JOIN pg_catalog.pg_class AS c ON c.oid = t.attrelid
        CROSS JOIN LATERAL pg_catalog.aclexplode(t.attacl) AS a WHERE c.oid = ANY (nos_tables)) AS e
    WHERE e.grantee <> e.relowner AND (e.grantee <> app OR e.is_grantable OR e.grantor <> e.relowner)
    ORDER BY e.relname, e.attname NULLS FIRST, qui LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'le role % a le droit % sur la table % : seuls le proprietaire et le role applicatif, sans GRANT OPTION, doivent en avoir ; installation annulee', d.qui, d.privilege_type,
      d.relname || CASE WHEN d.attname IS NULL THEN '' ELSE ' (colonne ' || d.attname || ')' END
        || CASE WHEN d.is_grantable THEN ', avec GRANT OPTION' ELSE '' END;
  END IF;
  SELECT c.relname, p.droit INTO d FROM pg_catalog.pg_class AS c, pg_catalog.unnest(droits) AS p(droit)
    WHERE c.oid = ANY (nos_tables) AND p.droit <> 'DELETE' AND pg_catalog.has_table_privilege(app, c.oid, p.droit)
    ORDER BY c.relname, p.droit LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'le role applicatif a le droit % sur toute la table % : il ne doit avoir que DELETE et des droits par colonne ; installation annulee', d.droit, d.relname;
  END IF;
  SELECT c.relname, t.attname INTO d FROM pg_catalog.pg_attribute AS t JOIN pg_catalog.pg_class AS c ON c.oid = t.attrelid
    WHERE c.oid = ANY (nos_tables) AND t.attnum > 0 AND NOT t.attisdropped
      AND pg_catalog.has_column_privilege(app, c.oid, t.attnum, 'REFERENCES') LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'le role applicatif a le droit REFERENCES sur la colonne % de la table % : installation annulee', d.attname, d.relname;
  END IF;
  WITH RECURSIVE acces(oid, via) AS (
      SELECT m.member, m.roleid FROM pg_catalog.pg_auth_members AS m
        JOIN pg_catalog.pg_roles AS p ON p.oid = m.roleid WHERE pg_catalog.left(p.rolname, 3) = 'pg_'
    UNION
      SELECT m.member, s.via FROM pg_catalog.pg_auth_members AS m JOIN acces AS s ON m.roleid = s.oid)
  SELECT o.rolname AS qui, p.rolname AS via, c.relname, x.droit INTO d
    FROM acces AS s JOIN pg_catalog.pg_roles AS o ON o.oid = s.oid JOIN pg_catalog.pg_roles AS p ON p.oid = s.via,
      pg_catalog.pg_class AS c, pg_catalog.unnest(droits) AS x(droit)
    WHERE c.oid = ANY (nos_tables) AND NOT o.rolsuper AND pg_catalog.left(o.rolname, 3) <> 'pg_'
      AND o.oid <> ALL (proprietaires)
      AND pg_catalog.has_table_privilege(p.oid, c.oid, x.droit)
    ORDER BY o.rolname, p.rolname, c.relname, x.droit LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'le role % est membre du role predefini %, qui donne % sur toutes les tables (dont %) : il passerait a cote des droits par colonne ; installation annulee', d.qui, d.via, d.droit, d.relname
      USING HINT = 'Retirer cette appartenance (directe, ou par un role intermediaire), puis relancer l''installation. Un role de sauvegarde qui doit tout lire ne peut pas partager le serveur avec ces tables.';
  END IF;
  SELECT v.qui, v.relname, v.attname, v.droit INTO d FROM (
      SELECT o.rolname AS qui, c.relname, NULL::pg_catalog.name AS attname, x.droit
        FROM pg_catalog.pg_roles AS o, pg_catalog.pg_class AS c, pg_catalog.unnest(droits) AS x(droit)
        WHERE c.oid = ANY (nos_tables) AND NOT o.rolsuper AND pg_catalog.left(o.rolname, 3) <> 'pg_'
          AND o.oid <> ALL (proprietaires) AND pg_catalog.has_table_privilege(o.oid, c.oid, x.droit)
          AND NOT (o.oid = ANY (membres_app) AND pg_catalog.has_table_privilege(app, c.oid, x.droit))
      UNION ALL
      SELECT o.rolname, c.relname, t.attname, x.droit
        FROM pg_catalog.pg_roles AS o, pg_catalog.pg_attribute AS t, pg_catalog.pg_class AS c,
          pg_catalog.unnest(ARRAY['SELECT', 'INSERT', 'UPDATE', 'REFERENCES']) AS x(droit)
        WHERE c.oid = t.attrelid AND c.oid = ANY (nos_tables) AND t.attnum > 0 AND NOT t.attisdropped
          AND NOT o.rolsuper AND pg_catalog.left(o.rolname, 3) <> 'pg_' AND o.oid <> ALL (proprietaires)
          AND pg_catalog.has_column_privilege(o.oid, c.oid, t.attnum, x.droit)
          AND NOT (o.oid = ANY (membres_app) AND pg_catalog.has_column_privilege(app, c.oid, t.attnum, x.droit))) AS v
    ORDER BY v.qui, v.relname, v.attname NULLS FIRST, v.droit LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'le role % a le droit % sur la table % sans en avoir besoin (droit direct, ou herite d''un role dont il est membre) ; installation annulee', d.qui, d.droit,
      d.relname || CASE WHEN d.attname IS NULL THEN '' ELSE ' (colonne ' || d.attname || ')' END;
  END IF;
@COLONNES@
  SELECT c.relname INTO d FROM pg_catalog.pg_class AS c
    WHERE c.oid = ANY (nos_tables) AND NOT (c.relrowsecurity AND c.relforcerowsecurity) ORDER BY c.relname LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'la securite par lignes (ENABLE et FORCE ROW LEVEL SECURITY) n''est plus active sur la table % : installation annulee', d.relname
      USING HINT = 'Un declencheur d''evenement de la base l''a sans doute retiree pendant l''installation.';
  END IF;
  SELECT c.relname, pg_catalog.pg_get_userbyid(c.relowner) AS qui INTO d FROM pg_catalog.pg_class AS c
    WHERE c.oid = ANY (nos_tables)
      AND c.relowner <> (SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = CURRENT_USER) ORDER BY c.relname LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'la table % appartient a %, pas au role qui installe : installation annulee', d.relname, d.qui;
  END IF;
  SELECT c.relname, p.polname INTO d FROM pg_catalog.pg_policy AS p JOIN pg_catalog.pg_class AS c ON c.oid = p.polrelid
    WHERE p.polrelid = ANY (nos_tables) AND NOT (p.polpermissive AND p.polroles = ARRAY[app]::pg_catalog.oid[]
      AND (p.polqual IS NOT NULL) = (p.polcmd <> 'a') AND (p.polwithcheck IS NOT NULL) = (p.polcmd IN ('a', 'w'))
      AND (c.relname || '|' || p.polname || '|' || p.polcmd::pg_catalog.text) = ANY (attendues))
    ORDER BY c.relname, p.polname LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'la politique % de la table % n''est pas une de celles du schema (nom, commande, PERMISSIVE, role applicatif seul) : installation annulee', d.polname, d.relname;
  END IF;
  SELECT a.politique INTO d FROM pg_catalog.unnest(attendues) AS a(politique)
    WHERE a.politique <> ALL (ARRAY(SELECT c.relname || '|' || p.polname || '|' || p.polcmd::pg_catalog.text
      FROM pg_catalog.pg_policy AS p JOIN pg_catalog.pg_class AS c ON c.oid = p.polrelid WHERE p.polrelid = ANY (nos_tables)))
    ORDER BY a.politique LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'la politique attendue % manque (table|nom|commande) : installation annulee', d.politique;
  END IF;
  SELECT v.relname, v.quoi INTO d FROM (
      SELECT c.relname, t.tgname AS quoi FROM pg_catalog.pg_trigger AS t JOIN pg_catalog.pg_class AS c ON c.oid = t.tgrelid
        WHERE t.tgrelid = ANY (nos_tables) AND NOT t.tgisinternal
      UNION ALL
      SELECT c.relname, r.rulename FROM pg_catalog.pg_rewrite AS r JOIN pg_catalog.pg_class AS c ON c.oid = r.ev_class
        WHERE r.ev_class = ANY (nos_tables)) AS v
    ORDER BY v.relname, v.quoi LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'un declencheur ou une regle de reecriture (%) est pose sur la table % : le schema n''en cree aucun ; installation annulee', d.quoi, d.relname;
  END IF;
  SELECT pg_catalog.string_agg(pg_catalog.quote_ident(e.evtname), ', ' ORDER BY e.evtname) AS quoi INTO d
    FROM pg_catalog.pg_event_trigger AS e WHERE e.evtenabled <> 'D';
  IF d.quoi IS NOT NULL THEN
    RAISE WARNING 'declencheur d''evenement actif dans la base (%) : etat RLS, proprietaires et liste des politiques relus, mais pas le texte des conditions des politiques', d.quoi
      USING HINT = 'Verifier ce que fait ce declencheur, ou le desactiver pendant l''installation.';
  END IF;
END
$langage$;
""";

    /** Les seuls littéraux de texte que le générateur a le droit d'écrire. */
    private static final java.util.Set<String> LITTERAUX_SQL = java.util.Set.of("app.user_id", "@", "");

    /**
     * Relit un schema.sql comme le ferait PostgreSQL pour le découpage : retire les commentaires,
     * les littéraux et les noms entre guillemets, puis exige que tout ce qui reste soit fait de
     * mots connus du générateur. Un texte du source qui aurait fui hors des guillemets est donc vu.
     * Rend la liste des noms entre guillemets, dans l'ordre.
     */
    static List<String> verifierSql(String sql) {
        sql = sansLeBlocDuRole(sql);
        List<String> noms = new ArrayList<>();
        StringBuilder reste = new StringBuilder();
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                while (i < n && sql.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '"' || c == '\'') {
                StringBuilder contenu = new StringBuilder();
                int j = i + 1;
                boolean ferme = false;
                while (j < n) {
                    if (sql.charAt(j) == c) {
                        if (j + 1 < n && sql.charAt(j + 1) == c) {
                            contenu.append(c);
                            j += 2;
                            continue;
                        }
                        ferme = true;
                        break;
                    }
                    contenu.append(sql.charAt(j));
                    j++;
                }
                Verif.vrai(ferme, "guillemet jamais refermé dans le SQL, position " + i);
                String texte = contenu.toString();
                if (c == '"') {
                    Verif.vrai(!texte.isEmpty() && texte.getBytes(StandardCharsets.UTF_8).length <= 63,
                            "nom SQL vide ou de plus de 63 octets : " + texte);
                    Verif.vrai(texte.chars().allMatch(ch -> ch >= 0x20 && ch != 0x7F), "caractère de contrôle dans un nom SQL");
                    noms.add(texte);
                    reste.append(" TRUE "); // remplacé par un mot neutre
                } else {
                    Verif.vrai(LITTERAUX_SQL.contains(texte), "littéral SQL inattendu : '" + texte + "'");
                    reste.append(" TRUE ");
                }
                i = j + 1;
            } else {
                reste.append(c);
                i++;
            }
        }
        for (int k = 0; k < reste.length(); k++) {
            char c = reste.charAt(k);
            boolean permis = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || " \n_(),;.=<>:-".indexOf(c) >= 0;
            Verif.vrai(permis, "caractère inattendu hors guillemets dans le SQL : U+" + Integer.toHexString(c));
        }
        for (String mot : reste.toString().split("[^A-Za-z0-9_]+")) {
            if (mot.isEmpty() || mot.chars().allMatch(Character::isDigit)) {
                continue;
            }
            Verif.vrai(MOTS_SQL.contains(mot), "mot hors guillemets dans le SQL : " + mot);
        }
        return noms;
    }

    static int compter(String texte, String morceau) {
        int nb = 0;
        for (int k = texte.indexOf(morceau); k >= 0; k = texte.indexOf(morceau, k + morceau.length())) {
            nb++;
        }
        return nb;
    }

    // ------------------------------------------------------------------ fichiers

    static String lire(Path fichier) {
        try {
            return new String(Files.readAllBytes(fichier), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError("lecture impossible : " + fichier + " (" + e + ")");
        }
    }

    static Path exemples() {
        return racine.resolve("exemples");
    }

    static String notes() {
        return lire(exemples().resolve("notes.lg")).replace("\r\n", "\n");
    }

    /** notes.lg sans sa seule règle ouverte (les notes publiques) : un programme accepté sans aucun avertissement. */
    static String notesSansAvertissement() {
        String notes = notes();
        String ouverte = "  access read when public or author == me\n";
        Verif.egal(1, compter(notes, ouverte), "la règle ouverte de notes.lg");
        return notes.replace(ouverte, "  access read when author == me\n");
    }

    /** Un dossier de travail vide, sous out/ (donc dans le projet, et ignoré par git). */
    static Path dossierDeTravail(String nom) {
        Path dossier = racine.resolve("out").resolve("tests-tmp").resolve(nom);
        try {
            supprimer(dossier);
            Files.createDirectories(dossier);
        } catch (IOException e) {
            throw new AssertionError("dossier de travail impossible : " + dossier + " (" + e + ")");
        }
        return dossier;
    }

    static void supprimer(Path dossier) throws IOException {
        if (!Files.exists(dossier)) {
            return;
        }
        if (!dossier.normalize().startsWith(racine.resolve("out").normalize())) {
            throw new AssertionError("refus de supprimer hors de out/ : " + dossier);
        }
        Files.walkFileTree(dossier, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                Files.delete(f);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    static List<String> fichiersDe(Path dossier) {
        List<String> noms = new ArrayList<>();
        if (Files.isDirectory(dossier)) {
            try (var flux = Files.list(dossier)) {
                flux.forEach(p -> noms.add(p.getFileName().toString()));
            } catch (IOException e) {
                throw new AssertionError("liste impossible : " + dossier);
            }
        }
        noms.sort(null);
        return noms;
    }

    // ------------------------------------------------------------------ scripts de Windows PowerShell

    /** Ce qu'a rendu un script : son code de retour, et sa sortie (stdout et stderr réunis). */
    record Lancement(int code, String sortie) {
    }

    /**
     * Lance un script de Windows PowerShell (`banc.ps1`) : un seul processus, sans réseau, 60 s au
     * plus. Les scripts n'écrivent que de l'ASCII ; seuls des morceaux ASCII de leur sortie sont cherchés.
     */
    static Lancement lancerScript(Path travail, Path script, String... arguments) throws IOException {
        return lancerScriptAvec(travail, Map.of(), script, arguments);
    }

    /**
     * Le même, avec ces variables d'environnement pour le script : une valeur vide (« ») retire la variable, pour que
     * le script ne la trouve pas même si la session qui lance les tests l'a.
     */
    static Lancement lancerScriptAvec(Path travail, Map<String, String> environnement, Path script, String... arguments)
            throws IOException {
        if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("windows")) {
            Verif.nonVerifie(script.getFileName() + " est un script de Windows PowerShell : il n'a pas été essayé ici");
        }
        List<String> commande = new ArrayList<>(List.of("powershell.exe", "-NoProfile", "-NonInteractive", "-File",
                script.toString()));
        commande.addAll(List.of(arguments));
        Path sortie = travail.resolve("sortie-du-script.txt");
        Process p;
        try {
            ProcessBuilder pb = new ProcessBuilder(commande).redirectErrorStream(true).redirectOutput(sortie.toFile());
            for (Map.Entry<String, String> v : environnement.entrySet()) {
                if (v.getValue().isEmpty()) {
                    pb.environment().remove(v.getKey());
                } else {
                    pb.environment().put(v.getKey(), v.getValue());
                }
            }
            p = pb.start();
        } catch (IOException e) {
            Verif.nonVerifie("powershell.exe n'a pas pu être lancé (" + e.getClass().getSimpleName() + ") ; "
                    + script.getFileName() + " n'a pas été essayé");
            return new Lancement(-1, "");
        }
        try {
            p.getOutputStream().close();
            if (!p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new AssertionError(script.getFileName() + " ne s'est pas arrêté en 60 s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrompu");
        }
        String texte = new String(Files.readAllBytes(sortie), StandardCharsets.ISO_8859_1);
        Files.delete(sortie);
        return new Lancement(p.exitValue(), texte);
    }

    /**
     * Une jonction `lien` vers `cible`, toutes deux dans le dossier de travail d'un test : `mklink /J`, une seule
     * commande du système, sans réseau. L'appelant la retire avec Files.deleteIfExists(lien), qui retire la jonction
     * et non ce qu'elle désigne.
     */
    static void jonction(Path lien, Path cible) throws IOException {
        if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("windows")) {
            Verif.nonVerifie("les jonctions n'existent que sous Windows");
        }
        try {
            Process p = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", lien.toString(), cible.toString())
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            if (!p.waitFor(20, java.util.concurrent.TimeUnit.SECONDS) || p.exitValue() != 0 || !Files.exists(lien)) {
                Verif.nonVerifie("la jonction " + lien.getFileName() + " n'a pas pu être créée (mklink)");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrompu");
        }
    }

    /** Retire une jonction faite par jonction(), sans toucher à ce qu'elle désigne ; un échec est dit, pas levé. */
    static void retirerJonction(Path lien) {
        try {
            Files.deleteIfExists(lien);
        } catch (IOException e) {
            System.out.println("    jonction de travail non retiree : " + lien + " (" + e + ")");
        }
    }
}
