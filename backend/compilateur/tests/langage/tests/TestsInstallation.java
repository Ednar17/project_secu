package langage.tests;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import langage.Compilateur;
import langage.Resultat;
import langage.generation.GenerateurSql;

/** Ces tests relisent le TEXTE du schéma. */
public final class TestsInstallation {

    private static String notes(String role) {
        Resultat r = Compilateur.compilerTexte("notes.lg", Outils.notes(), role);
        Verif.vrai(r.reussie(), "notes.lg compile");
        return r.schemaSql();
    }

    private static String moderation() {
        Resultat r = Compilateur.compilerTexte("moderation.lg", Outils.lire(Outils.exemples().resolve("moderation.lg")));
        Verif.vrai(r.reussie(), "moderation.lg compile");
        return r.schemaSql();
    }

    /** Le texte entre deux morceaux, le premier compris. */
    private static String entre(String texte, String debut, String fin) {
        int a = texte.indexOf(debut);
        Verif.vrai(a >= 0, "début absent : " + debut);
        int b = texte.indexOf(fin, a + debut.length());
        Verif.vrai(b >= 0, "fin absente : " + fin);
        return texte.substring(a, b);
    }

    /** Le bloc du rôle : du premier DO jusqu'au droit d'usage du schéma. */
    private static String blocDuRole(String sql) {
        return entre(sql, GenerateurSql.CHEMIN_DE_RECHERCHE + "\n\nDO $langage$\n", "\nGRANT USAGE ON SCHEMA ");
    }

    /** Le bloc final de vérification : le dernier DO, jusqu'à COMMIT. */
    private static String blocFinal(String sql) {
        int debut = sql.lastIndexOf("\nDO $langage$\n");
        Verif.vrai(debut >= 0 && sql.endsWith("$langage$;\n\nCOMMIT;\n"), "le bloc final juste avant COMMIT");
        return sql.substring(debut);
    }

    // ------------------------------------------------------------------ 41 : droits venus d'ailleurs

    public void test41LesDroitsDejaEnPlaceSontRetiresATousLesRoles() {
        String sql = notes("app");
        // Plus de liste fixe de rôles : on parcourt les ACL réelles des tables créées, colonnes comprises.
        Verif.vrai(!sql.contains("REVOKE ALL ON \"public\".\"User\" FROM PUBLIC;"), "plus de REVOKE fixe de PUBLIC");
        Verif.vrai(!sql.contains("REVOKE ALL ON \"public\".\"User\" FROM \"app\";"), "plus de REVOKE fixe du rôle");
        String retrait = entre(sql, "\nDO $langage$\nDECLARE\n  nos_tables", "\nGRANT SELECT (");
        Verif.contient(retrait, "CROSS JOIN LATERAL pg_catalog.aclexplode(c.relacl) AS a", "ACL des tables");
        Verif.contient(retrait, "CROSS JOIN LATERAL pg_catalog.aclexplode(t.attacl) AS a", "ACL des colonnes");
        Verif.contient(retrait, "WHERE e.grantee <> e.relowner", "tout bénéficiaire autre que le propriétaire");
        Verif.contient(retrait, "EXECUTE pg_catalog.format('REVOKE ALL ON TABLE %I.%I FROM %s CASCADE'", "retrait dynamique");
        Verif.contient(retrait, "RAISE NOTICE 'droit deja en place retire", "chaque retrait est dit (pas de boîte noire)");
        Verif.vrai(!retrait.contains("'app'") && !retrait.contains("\"app\""), "aucun rôle nommé : tous les bénéficiaires");
        // Le retrait vient avant nos droits, après la création de TOUTES les tables.
        Verif.vrai(sql.indexOf("DO $langage$\nDECLARE\n  nos_tables") > sql.lastIndexOf("FORCE ROW LEVEL SECURITY;"),
                "retrait après la dernière table");
        Verif.vrai(sql.indexOf("DO $langage$\nDECLARE\n  nos_tables") < sql.indexOf("\nGRANT SELECT ("), "retrait avant nos GRANT");
    }

    public void test41LeControleFinalEstUneListeBlancheDesAcl() {
        String bloc = blocFinal(notes("app"));
        Verif.vrai(!bloc.contains("a.grantee = 0"), "le contrôle ne se limite plus à PUBLIC");
        Verif.contient(bloc, "WHERE e.grantee <> e.relowner AND (e.grantee <> app OR e.is_grantable OR e.grantor <> e.relowner)",
                "seuls le propriétaire et le rôle applicatif, sans GRANT OPTION");
        Verif.contient(bloc, "CROSS JOIN LATERAL pg_catalog.aclexplode(t.attacl) AS a", "colonnes comprises");
    }

    public void test41TruncateReferencesTriggerSontControles() {
        String bloc = blocFinal(notes("app"));
        Verif.contient(bloc, "ARRAY['SELECT', 'INSERT', 'UPDATE', 'DELETE', 'TRUNCATE', 'REFERENCES', 'TRIGGER']",
                "les sept droits de table");
        Verif.contient(bloc, "pg_catalog.current_setting('server_version_num')::pg_catalog.int4 >= 170000",
                "MAINTAIN à partir de 17");
        Verif.contient(bloc, "droits := pg_catalog.array_append(droits, 'MAINTAIN');", "MAINTAIN ajouté");
        Verif.contient(bloc, "p.droit <> 'DELETE' AND pg_catalog.has_table_privilege(app, c.oid, p.droit)",
                "le rôle applicatif n'a que DELETE sur la table entière");
        Verif.contient(bloc, "pg_catalog.has_column_privilege(app, c.oid, t.attnum, 'REFERENCES')", "ni REFERENCES par colonne");
    }

    // ------------------------------------------------------------------ 42 : héritage, rôles prédéfinis, membres

    public void test42TousLesRolesQuiPeuventAgirSontControles() {
        String bloc = blocFinal(notes("app"));
        // Rôles prédéfinis (pg_read_all_data, pg_write_all_data...) : leurs membres, directs ou non, sont refusés.
        Verif.contient(bloc, "WITH RECURSIVE acces(oid, via) AS (", "appartenance aux rôles prédéfinis, récursive");
        Verif.contient(bloc, "pg_catalog.left(p.rolname, 3) = 'pg_'", "rôles prédéfinis, trouvés par leur préfixe");
        Verif.contient(bloc, "AND pg_catalog.has_table_privilege(p.oid, c.oid, x.droit)", "ceux qui donnent un droit sur nos tables");
        Verif.contient(bloc, "est membre du role predefini", "message clair");
        // Tout rôle non superutilisateur, hors propriétaires : rien de plus que le rôle applicatif, et seulement s'il en est membre.
        Verif.contient(bloc, "FROM pg_catalog.pg_roles AS o, pg_catalog.pg_class AS c, pg_catalog.unnest(droits) AS x(droit)",
                "tous les rôles, toutes nos tables, tous les droits");
        Verif.contient(bloc, "AND NOT (o.oid = ANY (membres_app) AND pg_catalog.has_table_privilege(app, c.oid, x.droit))",
                "un membre n'a que ce qu'a le rôle applicatif");
        Verif.contient(bloc, "AND NOT (o.oid = ANY (membres_app) AND pg_catalog.has_column_privilege(app, c.oid, t.attnum, x.droit))",
                "et colonne par colonne");
        Verif.contient(bloc, "SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN membres AS s ON m.roleid = s.oid",
                "membres du rôle applicatif, directs ou non");
        Verif.vrai(!bloc.contains("pg_has_role"), "jamais pg_has_role, qui tient tout superutilisateur pour membre");
    }

    // ------------------------------------------------------------------ 43 : GRANT OPTION

    public void test43AucuneGrantOptionPourUnTiers() {
        String bloc = blocFinal(notes("app"));
        Verif.contient(bloc, "e.is_grantable", "GRANT OPTION contrôlée");
        Verif.contient(bloc, "avec GRANT OPTION", "et dite dans le message");
    }

    // ------------------------------------------------------------------ 44 et 45 : propriété, CREATE

    public void test44UnRoleProprietaireOuQuiPeutCreerEstRefuse() {
        for (String role : new String[] {"app", "appli_2"}) {
            String bloc = blocDuRole(notes(role));
            Verif.contient(bloc, "SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = '" + role + "'", "le rôle et ses membres");
            Verif.contient(bloc, "membre.oid = (SELECT d.datdba FROM pg_catalog.pg_database AS d WHERE d.datname = "
                    + "pg_catalog.current_database())", "propriétaire de la base");
            Verif.contient(bloc, "(SELECT n.nspowner FROM pg_catalog.pg_namespace AS n WHERE n.nspname = 'public'), 'MEMBER')",
                    "propriétaire du schéma (ou membre de pg_database_owner)");
            Verif.contient(bloc, "IF pg_catalog.has_schema_privilege(membre.oid, 'public', 'CREATE') THEN", "CREATE sur le schéma");
            Verif.contient(bloc, "est proprietaire de la base", "message clair");
        }
    }

    public void test45CreateDePublicSurLeSchemaFaitEchouer() {
        String sql = notes("app");
        String bloc = blocDuRole(sql);
        Verif.contient(bloc, "  IF pg_catalog.has_schema_privilege('public', 'public', 'CREATE') THEN\n"
                + "    RAISE EXCEPTION 'PUBLIC peut creer des objets dans le schema public : installation annulee'",
                "échec si PUBLIC peut créer dans public");
        Verif.contient(bloc, "REVOKE CREATE ON SCHEMA public FROM PUBLIC;", "la commande à lancer est donnée");
        // Le schéma ne change pas lui-même les droits d'un objet qu'il n'a pas créé.
        Verif.egal(2, Outils.compter(sql, "REVOKE CREATE ON SCHEMA public FROM "), "deux commandes conseillées");
        Verif.egal(2, Outils.compter(sql, "Le retirer, puis relancer l''installation : REVOKE CREATE ON SCHEMA public FROM PUBLIC;'")
                + Outils.compter(sql, "pg_catalog.format('Le retirer : REVOKE CREATE ON SCHEMA public FROM %I;'"),
                "toutes deux dans un message (HINT), jamais exécutées");
    }

    // ------------------------------------------------------------------ 52 : membres SUPERUSER, BYPASSRLS ; mot de passe

    public void test52LesMembresSuperutilisateursOuBypassrlsSontRefuses() {
        String bloc = blocDuRole(notes("app"));
        Verif.contient(bloc, "WITH RECURSIVE membres(oid) AS (", "membres directs et indirects");
        Verif.contient(bloc, "    IF membre.rolsuper OR membre.rolbypassrls THEN\n", "SUPERUSER ou BYPASSRLS refusé");
        Verif.contient(bloc, "membre du role applicatif et il a SUPERUSER ou BYPASSRLS", "message clair");
        Verif.contient(bloc, "IF pg_catalog.pg_has_role(membre.oid, CURRENT_USER, 'MEMBER') THEN", "membre de celui qui installe : refusé");
    }

    public void test52UnMotDePasseSurUnRoleSansLoginEstSignale() {
        String bloc = blocDuRole(notes("app"));
        Verif.contient(bloc, "lit_les_mots_de_passe pg_catalog.bool := pg_catalog.has_table_privilege('pg_catalog.pg_authid', 'SELECT');",
                "lecture de pg_authid seulement si elle est permise");
        Verif.contient(bloc, "a.rolpassword IS NOT NULL", "mot de passe");
        Verif.contient(bloc, "RAISE WARNING 'le role % n''a pas LOGIN mais garde un mot de passe", "signalé, sans échec");
        Verif.contient(bloc, "RAISE NOTICE 'mots de passe des roles sans LOGIN non controles", "et dit quand il n'est pas contrôlé");
    }

    // ------------------------------------------------------------------ l'état RLS relu à la fin

    public void testALeBlocFinalRelitLEtatRlsEtLesPolitiques() {
        // Un déclencheur d'événement posé avant l'installation peut retirer FORCE, désactiver RLS,
        // supprimer ou changer une politique : le bloc final relit tout cela et échoue sinon.
        String sql = notes("app");
        String bloc = blocFinal(sql);
        Verif.contient(bloc, "AND NOT (c.relrowsecurity AND c.relforcerowsecurity)", "ENABLE et FORCE relus pour chaque table");
        Verif.contient(bloc, "n''est plus active sur la table", "message de l'échec RLS");
        Verif.contient(bloc, "c.relowner <> (SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = CURRENT_USER)",
                "le propriétaire des tables est celui qui installe");
        // La liste exacte des politiques : nom, commande, une par ligne, en littéral vérifié.
        Verif.contient(bloc, "  attendues pg_catalog.text[] := ARRAY[\n    'User|read$1|r',\n    'User|insert$1|a',\n"
                + "    'User|update$1|w',\n    'User|delete$1|d',\n    'Note|read$1|r',\n", "politiques attendues, dans l'ordre");
        Verif.contient(bloc, "    'Note|read$2|r',\n", "celle de l'extend aussi");
        Verif.egal(2 * Outils.compter(sql, "CREATE POLICY "), Outils.compter(entre(bloc, "  attendues", "]::pg_catalog.text[];"), "|"),
                "chaque politique créée est attendue (deux | par politique)");
        Verif.contient(bloc, "p.polpermissive AND p.polroles = ARRAY[app]::pg_catalog.oid[]", "PERMISSIVE et pour le seul rôle applicatif");
        Verif.contient(bloc, "(p.polqual IS NOT NULL) = (p.polcmd <> 'a')", "USING présent sauf pour INSERT");
        Verif.contient(bloc, "(p.polwithcheck IS NOT NULL) = (p.polcmd IN ('a', 'w'))", "WITH CHECK pour INSERT et UPDATE seulement");
        Verif.contient(bloc, "la politique attendue % manque", "une politique supprimée fait échouer");
        Verif.contient(bloc, "AND NOT t.tgisinternal", "aucun déclencheur ajouté sur nos tables");
        Verif.contient(bloc, "FROM pg_catalog.pg_rewrite AS r", "aucune règle de réécriture");
        Verif.contient(bloc, "RAISE WARNING 'declencheur d''evenement actif dans la base", "un déclencheur d'événement est signalé");
    }

    // ------------------------------------------------------------------ ce que disent les autres sorties

    public void testLesSecretsEtLAutoriteRestentControles() {
        String bloc = blocFinal(moderation());
        Verif.contient(bloc, "pg_catalog.has_column_privilege('app', '\"public\".\"User\"', 'password', 'SELECT')", "Secret");
        Verif.contient(bloc, "pg_catalog.has_column_privilege('app', '\"public\".\"User\"', 'moderator', 'INSERT, UPDATE')",
                "champ d'autorité");
    }

    public void testLeRapportDitCeQueLeRoleDeConnexionNeDoitPasAvoir() {
        Resultat r = Compilateur.compilerTexte("notes.lg", Outils.notes());
        String rapport = r.rapport();
        Verif.contient(rapport, "`pg_read_all_data`", "rôles prédéfinis nommés");
        Verif.contient(rapport, "propriétaire de la base", "propriété refusée");
        Verif.contient(rapport, "à relancer après chaque changement de rôles", "le contrôle est une photo : à relancer");
    }

    // ------------------------------------------------------------------ le dossier de travail du rejeu
}
