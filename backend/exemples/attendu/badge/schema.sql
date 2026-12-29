-- langage:genere schema.sql
-- Produit par le compilateur du langage. Ne pas modifier à la main.
-- ATTENTION : généré, non testé contre un vrai PostgreSQL.
--
-- Installation, dans une base vide de ces tables, par un administrateur de la base :
--     psql -v ON_ERROR_STOP=1 -f schema.sql
--   Sans ON_ERROR_STOP, psql rend 0 même après des erreurs : la transaction unique fait que
--   rien ne s'installe, mais le code de retour ment.
--   Suppose : PostgreSQL 13 ou plus (gen_random_uuid sans extension), le schéma "public",
--   et le droit de créer un rôle. Tout est dans une transaction : une erreur n'installe rien.
--
-- Conditions pour que les règles d'accès s'appliquent :
--  1. L'application ne doit JAMAIS se connecter en superutilisateur ni en propriétaire des tables (sinon les règles ne s'appliquent pas).
--     Elle se connecte avec un rôle ordinaire, membre du rôle "app", sans BYPASSRLS.
--     Ce rôle de connexion ne reçoit rien d'autre : ni droit sur ces tables, ni rôle prédéfini
--     (pg_read_all_data...), ni propriété de la base ou du schéma. L'installation le vérifie et
--     échoue sinon ; un rôle ajouté plus tard n'est pas vu (le rapport donne les requêtes).
--  2. L'application pose elle-même l'utilisateur vérifié, DANS une transaction, par SET LOCAL :
--     SELECT pg_catalog.set_config('app.user_id', <identifiant>, true);   -- true = LOCAL
--     Un SET sans LOCAL garde l'identité pour toute la session, donc pour la requête suivante
--     d'un autre utilisateur sur la même connexion.
--     Sans cette variable, chaque comparaison avec `me` répond non. Une règle qui a d'autres
--     conditions peut rester ouverte : le rapport dit lesquelles.
--  3. Le rôle "app" ne reçoit que des droits par colonne : jamais SELECT sur une colonne
--     Secret, jamais INSERT ni UPDATE sur un champ d'autorité, jamais UPDATE sur une clé.
--     `SELECT *` et `RETURNING *` échouent donc sur une table qui porte un Secret :
--     l'application nomme ses colonnes. Elle ne peut pas lire un Secret du tout : la
--     vérification d'un secret passera par une fonction de l'hôte (étape suivante).
--  4. Modifier ou supprimer une ligne exige aussi de pouvoir la lire : la condition USING des
--     politiques UPDATE et DELETE est (règle de lecture) AND (règle d'écriture ou de suppression).
--  5. Le badge : le rôle "app_badge", sans LOGIN, ne lit que la clé et le
--     secret de "public"."User", et seulement la ligne de l'adresse que l'hôte
--     pose, dans une transaction : SELECT pg_catalog.set_config('app.courriel', <adresse>, true);
--     Sur cette même ligne seulement, il crée le compte (la clé, l'identifiant, le secret) et en
--     refait le secret ; le rôle "app" n'écrit ni l'identifiant ni le secret.
--     Son rôle de connexion n'est membre que de lui, jamais du rôle "app" :
--     l'installation le vérifie. L'identifiant est UNIQUE, en ASCII imprimable et en minuscules.
--  6. L'état partagé : le rôle "app_etat", sans LOGIN, a seul des droits sur les tables
--     "etat$..." (sessions, compteurs, jetons d'appareil, clé des cookies), et aucun ailleurs. Aucun
--     jeton n'y est écrit : son empreinte SHA-256 seulement. Son rôle de connexion n'est membre que de
--     lui : l'installation le vérifie. Aucun programme ne peut nommer ces tables (« $ »).

BEGIN;

SET LOCAL search_path = pg_catalog, pg_temp;

DO $langage$
DECLARE
  membre record;
  lit_les_mots_de_passe pg_catalog.bool := pg_catalog.has_table_privilege('pg_catalog.pg_authid', 'SELECT');
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'app') THEN
    CREATE ROLE "app" NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'app'
      AND (rolcanlogin OR rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb OR rolreplication)) THEN
    RAISE EXCEPTION 'le role app existe deja avec un privilege refuse (LOGIN ou contournement des regles)';
  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_auth_members AS m
      JOIN pg_catalog.pg_roles AS r ON r.oid = m.member WHERE r.rolname = 'app') THEN
    RAISE EXCEPTION 'le role app existe deja et il est membre d''un autre role';
  END IF;
  IF pg_catalog.has_schema_privilege('public', 'public', 'CREATE') THEN
    RAISE EXCEPTION 'PUBLIC peut creer des objets dans le schema public : installation annulee'
      USING DETAIL = 'Tout role pourrait poser des objets a cote des tables (defaut des versions 13 et 14).',
        HINT = 'Le retirer, puis relancer l''installation : REVOKE CREATE ON SCHEMA public FROM PUBLIC;';
  END IF;
  FOR membre IN
    WITH RECURSIVE membres(oid) AS (
        SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = 'app'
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
GRANT USAGE ON SCHEMA "public" TO "app";
DO $langage$
DECLARE
  membre record;
  lit_les_mots_de_passe pg_catalog.bool := pg_catalog.has_table_privilege('pg_catalog.pg_authid', 'SELECT');
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'app_badge') THEN
    CREATE ROLE "app_badge" NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'app_badge'
      AND (rolcanlogin OR rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb OR rolreplication)) THEN
    RAISE EXCEPTION 'le role app_badge existe deja avec un privilege refuse (LOGIN ou contournement des regles)';
  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_auth_members AS m
      JOIN pg_catalog.pg_roles AS r ON r.oid = m.member WHERE r.rolname = 'app_badge') THEN
    RAISE EXCEPTION 'le role app_badge existe deja et il est membre d''un autre role';
  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_auth_members AS m JOIN pg_catalog.pg_roles AS r ON r.oid = m.roleid
      JOIN pg_catalog.pg_roles AS o ON o.oid = m.member WHERE r.rolname = 'app_badge' AND o.rolname <> CURRENT_USER) THEN
    IF COALESCE(pg_catalog.current_setting('langage.roles_avec_membres', true), '') <> 'admis' THEN
      RAISE EXCEPTION 'le role app_badge (role du badge) existe deja et il a des membres : une autre application de ce serveur s''en sert peut-etre ; installation annulee'
        USING HINT = 'Compiler avec un autre --role. Si ces membres sont bien ceux de cette application : SET langage.roles_avec_membres = ''admis''; dans la session qui installe.';
    END IF;
    RAISE WARNING 'le role app_badge (role du badge) existe deja et il a des membres : admis par celui qui installe';
  END IF;
  IF pg_catalog.has_schema_privilege('public', 'public', 'CREATE') THEN
    RAISE EXCEPTION 'PUBLIC peut creer des objets dans le schema public : installation annulee'
      USING DETAIL = 'Tout role pourrait poser des objets a cote des tables (defaut des versions 13 et 14).',
        HINT = 'Le retirer, puis relancer l''installation : REVOKE CREATE ON SCHEMA public FROM PUBLIC;';
  END IF;
  FOR membre IN
    WITH RECURSIVE membres(oid) AS (
        SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = 'app_badge'
      UNION
        SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN membres AS s ON m.roleid = s.oid)
    SELECT o.oid, o.rolname, o.rolsuper, o.rolbypassrls, o.rolcanlogin
      FROM membres AS s JOIN pg_catalog.pg_roles AS o ON o.oid = s.oid
      WHERE o.rolname <> CURRENT_USER ORDER BY o.rolname
  LOOP
    IF membre.rolsuper OR membre.rolbypassrls THEN
      RAISE EXCEPTION 'le role % est membre du role du badge et il a SUPERUSER ou BYPASSRLS : les regles ne s''appliqueraient pas a lui ; installation annulee', membre.rolname;
    END IF;
    IF pg_catalog.pg_has_role(membre.oid, CURRENT_USER, 'MEMBER') THEN
      RAISE EXCEPTION 'le role % (role du badge ou membre) est membre du role qui installe, %, qui sera proprietaire des tables : il pourrait retirer les regles ; installation annulee', membre.rolname, CURRENT_USER;
    END IF;
    IF membre.oid = (SELECT d.datdba FROM pg_catalog.pg_database AS d WHERE d.datname = pg_catalog.current_database()) THEN
      RAISE EXCEPTION 'le role % (role du badge ou membre) est proprietaire de la base % : il pourrait supprimer les tables ; installation annulee', membre.rolname, pg_catalog.current_database();
    END IF;
    IF pg_catalog.pg_has_role(membre.oid,
        (SELECT n.nspowner FROM pg_catalog.pg_namespace AS n WHERE n.nspname = 'public'), 'MEMBER') THEN
      RAISE EXCEPTION 'le role % (role du badge ou membre) possede le schema public, ou il est membre de son proprietaire : il pourrait supprimer les tables ; installation annulee', membre.rolname;
    END IF;
    IF pg_catalog.has_schema_privilege(membre.oid, 'public', 'CREATE') THEN
      RAISE EXCEPTION 'le role % (role du badge ou membre) peut creer des objets dans le schema public : installation annulee', membre.rolname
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
GRANT USAGE ON SCHEMA "public" TO "app_badge";
DO $langage$
DECLARE
  membre record;
  lit_les_mots_de_passe pg_catalog.bool := pg_catalog.has_table_privilege('pg_catalog.pg_authid', 'SELECT');
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'app_etat') THEN
    CREATE ROLE "app_etat" NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'app_etat'
      AND (rolcanlogin OR rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb OR rolreplication)) THEN
    RAISE EXCEPTION 'le role app_etat existe deja avec un privilege refuse (LOGIN ou contournement des regles)';
  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_auth_members AS m
      JOIN pg_catalog.pg_roles AS r ON r.oid = m.member WHERE r.rolname = 'app_etat') THEN
    RAISE EXCEPTION 'le role app_etat existe deja et il est membre d''un autre role';
  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_auth_members AS m JOIN pg_catalog.pg_roles AS r ON r.oid = m.roleid
      JOIN pg_catalog.pg_roles AS o ON o.oid = m.member WHERE r.rolname = 'app_etat' AND o.rolname <> CURRENT_USER) THEN
    IF COALESCE(pg_catalog.current_setting('langage.roles_avec_membres', true), '') <> 'admis' THEN
      RAISE EXCEPTION 'le role app_etat (role de l''etat partage) existe deja et il a des membres : une autre application de ce serveur s''en sert peut-etre ; installation annulee'
        USING HINT = 'Compiler avec un autre --role. Si ces membres sont bien ceux de cette application : SET langage.roles_avec_membres = ''admis''; dans la session qui installe.';
    END IF;
    RAISE WARNING 'le role app_etat (role de l''etat partage) existe deja et il a des membres : admis par celui qui installe';
  END IF;
  IF pg_catalog.has_schema_privilege('public', 'public', 'CREATE') THEN
    RAISE EXCEPTION 'PUBLIC peut creer des objets dans le schema public : installation annulee'
      USING DETAIL = 'Tout role pourrait poser des objets a cote des tables (defaut des versions 13 et 14).',
        HINT = 'Le retirer, puis relancer l''installation : REVOKE CREATE ON SCHEMA public FROM PUBLIC;';
  END IF;
  FOR membre IN
    WITH RECURSIVE membres(oid) AS (
        SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = 'app_etat'
      UNION
        SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN membres AS s ON m.roleid = s.oid)
    SELECT o.oid, o.rolname, o.rolsuper, o.rolbypassrls, o.rolcanlogin
      FROM membres AS s JOIN pg_catalog.pg_roles AS o ON o.oid = s.oid
      WHERE o.rolname <> CURRENT_USER ORDER BY o.rolname
  LOOP
    IF membre.rolsuper OR membre.rolbypassrls THEN
      RAISE EXCEPTION 'le role % est membre du role de l''etat partage et il a SUPERUSER ou BYPASSRLS : les regles ne s''appliqueraient pas a lui ; installation annulee', membre.rolname;
    END IF;
    IF pg_catalog.pg_has_role(membre.oid, CURRENT_USER, 'MEMBER') THEN
      RAISE EXCEPTION 'le role % (role de l''etat partage ou membre) est membre du role qui installe, %, qui sera proprietaire des tables : il pourrait retirer les regles ; installation annulee', membre.rolname, CURRENT_USER;
    END IF;
    IF membre.oid = (SELECT d.datdba FROM pg_catalog.pg_database AS d WHERE d.datname = pg_catalog.current_database()) THEN
      RAISE EXCEPTION 'le role % (role de l''etat partage ou membre) est proprietaire de la base % : il pourrait supprimer les tables ; installation annulee', membre.rolname, pg_catalog.current_database();
    END IF;
    IF pg_catalog.pg_has_role(membre.oid,
        (SELECT n.nspowner FROM pg_catalog.pg_namespace AS n WHERE n.nspname = 'public'), 'MEMBER') THEN
      RAISE EXCEPTION 'le role % (role de l''etat partage ou membre) possede le schema public, ou il est membre de son proprietaire : il pourrait supprimer les tables ; installation annulee', membre.rolname;
    END IF;
    IF pg_catalog.has_schema_privilege(membre.oid, 'public', 'CREATE') THEN
      RAISE EXCEPTION 'le role % (role de l''etat partage ou membre) peut creer des objets dans le schema public : installation annulee', membre.rolname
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
GRANT USAGE ON SCHEMA "public" TO "app_etat";

CREATE TABLE "public"."User" (
  "id" uuid DEFAULT pg_catalog.gen_random_uuid() NOT NULL,
  "email" text NOT NULL, -- donnée personnelle
  "password" text NOT NULL, -- Secret du badge : l'empreinte faite par l'hôte ; illisible pour le rôle applicatif, lue par le rôle du badge seul
  CONSTRAINT "pk$1" PRIMARY KEY ("id"),
  CONSTRAINT "ck$2" CHECK (pg_catalog.char_length("email") BETWEEN 3 AND 254 AND position('@' IN "email") > 1 AND "email" = pg_catalog.translate("email", 'ABCDEFGHIJKLMNOPQRSTUVWXYZ', 'abcdefghijklmnopqrstuvwxyz') AND pg_catalog.translate("email", '!"#$%&''()*+,-./0123456789:;<=>?@[\]^_`abcdefghijklmnopqrstuvwxyz{|}~', '') = '' AND pg_catalog.right("email", 1) <> '@'),
  CONSTRAINT "uq$2" UNIQUE ("email"),
  CONSTRAINT "ck$3" CHECK (pg_catalog.char_length("password") BETWEEN 1 AND 255)
);
ALTER TABLE "public"."User" ENABLE ROW LEVEL SECURITY;
ALTER TABLE "public"."User" FORCE ROW LEVEL SECURITY;

CREATE TABLE "public"."Note" (
  "id" uuid DEFAULT pg_catalog.gen_random_uuid() NOT NULL,
  "author" uuid NOT NULL,
  "title" text NOT NULL,
  "body" text NOT NULL,
  "public" boolean NOT NULL,
  CONSTRAINT "pk$2" PRIMARY KEY ("id"),
  CONSTRAINT "ck$3" CHECK (pg_catalog.char_length("title") BETWEEN 1 AND 200),
  CONSTRAINT "ck$4" CHECK (pg_catalog.char_length("body") BETWEEN 0 AND 20000)
);
ALTER TABLE "public"."Note" ENABLE ROW LEVEL SECURITY;
ALTER TABLE "public"."Note" FORCE ROW LEVEL SECURITY;

CREATE TABLE "public"."Share" (
  "id" uuid DEFAULT pg_catalog.gen_random_uuid() NOT NULL,
  "note" uuid NOT NULL,
  "owner" uuid NOT NULL,
  "with" uuid NOT NULL,
  CONSTRAINT "pk$3" PRIMARY KEY ("id")
);
ALTER TABLE "public"."Share" ENABLE ROW LEVEL SECURITY;
ALTER TABLE "public"."Share" FORCE ROW LEVEL SECURITY;

DO $langage$
DECLARE
  nos_tables pg_catalog.oid[] := ARRAY[
    '"public"."User"'::pg_catalog.regclass,
    '"public"."Note"'::pg_catalog.regclass,
    '"public"."Share"'::pg_catalog.regclass]::pg_catalog.oid[];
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

GRANT SELECT ("id", "email") ON "public"."User" TO "app";
GRANT DELETE ON "public"."User" TO "app";

GRANT SELECT ("id", "author", "title", "body", "public") ON "public"."Note" TO "app";
GRANT INSERT ("id", "author", "title", "body", "public") ON "public"."Note" TO "app";
GRANT UPDATE ("author", "title", "body", "public") ON "public"."Note" TO "app";
GRANT DELETE ON "public"."Note" TO "app";

GRANT SELECT ("id", "note", "owner", "with") ON "public"."Share" TO "app";
GRANT INSERT ("id", "note", "owner", "with") ON "public"."Share" TO "app";
GRANT UPDATE ("note", "owner", "with") ON "public"."Share" TO "app";
GRANT DELETE ON "public"."Share" TO "app";

GRANT SELECT ("id", "password") ON "public"."User" TO "app_badge";
GRANT INSERT ("id", "email", "password") ON "public"."User" TO "app_badge";
GRANT UPDATE ("password") ON "public"."User" TO "app_badge";

ALTER TABLE "public"."Note" ADD CONSTRAINT "fk$2" FOREIGN KEY ("author") REFERENCES "public"."User" ("id") ON DELETE RESTRICT;
ALTER TABLE "public"."Share" ADD CONSTRAINT "fk$2" FOREIGN KEY ("note") REFERENCES "public"."Note" ("id") ON DELETE RESTRICT;
ALTER TABLE "public"."Share" ADD CONSTRAINT "fk$3" FOREIGN KEY ("owner") REFERENCES "public"."User" ("id") ON DELETE RESTRICT;
ALTER TABLE "public"."Share" ADD CONSTRAINT "fk$4" FOREIGN KEY ("with") REFERENCES "public"."User" ("id") ON DELETE RESTRICT;

CREATE INDEX "ix$1" ON "public"."Note" ("public", "id");
CREATE INDEX "ix$2" ON "public"."Note" ("author", "id");
CREATE INDEX "ix$3" ON "public"."Share" ("with", "note");
CREATE INDEX "ix$4" ON "public"."Share" ("note");

CREATE POLICY "read$1" ON "public"."User" FOR SELECT TO "app" USING (("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid));
CREATE POLICY "insert$1" ON "public"."User" FOR INSERT TO "app" WITH CHECK (("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid));
CREATE POLICY "update$1" ON "public"."User" FOR UPDATE TO "app" USING (((("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid))) AND (("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid))) WITH CHECK (("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid));
CREATE POLICY "delete$1" ON "public"."User" FOR DELETE TO "app" USING (((("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid))) AND (FALSE));
CREATE POLICY "badge$1" ON "public"."User" FOR SELECT TO "app_badge" USING ("email" = NULLIF(pg_catalog.current_setting('app.courriel', true), ''));
CREATE POLICY "badge$2" ON "public"."User" FOR INSERT TO "app_badge" WITH CHECK ("email" = NULLIF(pg_catalog.current_setting('app.courriel', true), ''));
CREATE POLICY "badge$3" ON "public"."User" FOR UPDATE TO "app_badge" USING ("email" = NULLIF(pg_catalog.current_setting('app.courriel', true), '')) WITH CHECK ("email" = NULLIF(pg_catalog.current_setting('app.courriel', true), ''));

CREATE POLICY "read$1" ON "public"."Note" FOR SELECT TO "app" USING (("Note"."public" OR ("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
CREATE POLICY "insert$1" ON "public"."Note" FOR INSERT TO "app" WITH CHECK (("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid));
CREATE POLICY "update$1" ON "public"."Note" FOR UPDATE TO "app" USING (((("Note"."public" OR ("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid))) OR (EXISTS (SELECT 1 FROM "public"."Share" AS "e$1" WHERE ("e$1"."note" = "Note"."id") AND ("e$1"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OFFSET 0))) AND (("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid))) WITH CHECK (("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid));
CREATE POLICY "delete$1" ON "public"."Note" FOR DELETE TO "app" USING (((("Note"."public" OR ("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid))) OR (EXISTS (SELECT 1 FROM "public"."Share" AS "e$1" WHERE ("e$1"."note" = "Note"."id") AND ("e$1"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OFFSET 0))) AND (("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
CREATE POLICY "read$2" ON "public"."Note" FOR SELECT TO "app" USING (EXISTS (SELECT 1 FROM "public"."Share" AS "e$1" WHERE ("e$1"."note" = "Note"."id") AND ("e$1"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OFFSET 0));

CREATE POLICY "read$1" ON "public"."Share" FOR SELECT TO "app" USING ((("Share"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OR ("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
CREATE POLICY "insert$1" ON "public"."Share" FOR INSERT TO "app" WITH CHECK ((("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) AND ((SELECT "p$1"."author" FROM "public"."Note" AS "p$1" WHERE "p$1"."id" = "Share"."note") = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
CREATE POLICY "update$1" ON "public"."Share" FOR UPDATE TO "app" USING ((((("Share"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OR ("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)))) AND ((("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) AND ((SELECT "p$1"."author" FROM "public"."Note" AS "p$1" WHERE "p$1"."id" = "Share"."note") = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)))) WITH CHECK ((("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) AND ((SELECT "p$1"."author" FROM "public"."Note" AS "p$1" WHERE "p$1"."id" = "Share"."note") = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
CREATE POLICY "delete$1" ON "public"."Share" FOR DELETE TO "app" USING ((((("Share"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OR ("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)))) AND (("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));

CREATE TABLE "public"."etat$session" (
  "empreinte" bytea NOT NULL,
  "identite" uuid NOT NULL,
  "ouverte" timestamptz NOT NULL,
  "vue" timestamptz NOT NULL,
  CONSTRAINT "etat$pk1" PRIMARY KEY ("empreinte"),
  CONSTRAINT "etat$ck1" CHECK (pg_catalog.octet_length("empreinte") = 32)
);
CREATE INDEX "etat$ix1" ON "public"."etat$session" ("identite");
CREATE TABLE "public"."etat$compte" (
  "genre" text NOT NULL,
  "cle" text NOT NULL,
  "instants" timestamptz[] NOT NULL,
  CONSTRAINT "etat$pk2" PRIMARY KEY ("genre", "cle"),
  CONSTRAINT "etat$ck2" CHECK ("genre" IN ('ecriture', 'lecture', 'essai', 'appareil')
    AND pg_catalog.char_length("cle") BETWEEN 1 AND 64 AND pg_catalog.cardinality("instants") BETWEEN 1 AND 1000)
);
CREATE TABLE "public"."etat$appareil" (
  "empreinte" text NOT NULL,
  "adresse" text NOT NULL,
  "pose" timestamptz NOT NULL,
  "prise" timestamptz, -- NULL : aucune connexion ne s'en sert
  CONSTRAINT "etat$pk3" PRIMARY KEY ("empreinte"),
  CONSTRAINT "etat$ck3" CHECK (pg_catalog.char_length("empreinte") = 64 AND pg_catalog.char_length("adresse") = 64)
);
CREATE INDEX "etat$ix3" ON "public"."etat$appareil" ("adresse");
CREATE TABLE "public"."etat$cle" (
  "seule" boolean NOT NULL,
  "cle" bytea NOT NULL,
  CONSTRAINT "etat$pk4" PRIMARY KEY ("seule"),
  CONSTRAINT "etat$ck4" CHECK ("seule" AND pg_catalog.octet_length("cle") = 32)
);
ALTER TABLE "public"."etat$session" ENABLE ROW LEVEL SECURITY;
ALTER TABLE "public"."etat$session" FORCE ROW LEVEL SECURITY;
CREATE POLICY "etat$1" ON "public"."etat$session" FOR ALL TO "app_etat" USING (TRUE) WITH CHECK (TRUE);
ALTER TABLE "public"."etat$compte" ENABLE ROW LEVEL SECURITY;
ALTER TABLE "public"."etat$compte" FORCE ROW LEVEL SECURITY;
CREATE POLICY "etat$1" ON "public"."etat$compte" FOR ALL TO "app_etat" USING (TRUE) WITH CHECK (TRUE);
ALTER TABLE "public"."etat$appareil" ENABLE ROW LEVEL SECURITY;
ALTER TABLE "public"."etat$appareil" FORCE ROW LEVEL SECURITY;
CREATE POLICY "etat$1" ON "public"."etat$appareil" FOR ALL TO "app_etat" USING (TRUE) WITH CHECK (TRUE);
ALTER TABLE "public"."etat$cle" ENABLE ROW LEVEL SECURITY;
ALTER TABLE "public"."etat$cle" FORCE ROW LEVEL SECURITY;
CREATE POLICY "etat$1" ON "public"."etat$cle" FOR ALL TO "app_etat" USING (TRUE) WITH CHECK (TRUE);

DO $langage$
DECLARE
  tables_etat pg_catalog.oid[] := ARRAY['"public"."etat$session"'::pg_catalog.regclass,
    '"public"."etat$compte"'::pg_catalog.regclass,
    '"public"."etat$appareil"'::pg_catalog.regclass,
    '"public"."etat$cle"'::pg_catalog.regclass]::pg_catalog.oid[];
  d record;
BEGIN
  FOR d IN SELECT DISTINCT c.relname, CASE WHEN a.grantee = 0 THEN 'PUBLIC'
        ELSE pg_catalog.quote_ident(pg_catalog.pg_get_userbyid(a.grantee)) END AS qui
      FROM pg_catalog.pg_class AS c CROSS JOIN LATERAL pg_catalog.aclexplode(c.relacl) AS a
      WHERE c.oid = ANY (tables_etat) AND a.grantee <> c.relowner ORDER BY 1, 2
  LOOP
    RAISE NOTICE 'droit deja en place retire a % sur la table %', d.qui, d.relname;
    EXECUTE pg_catalog.format('REVOKE ALL ON TABLE public.%I FROM %s CASCADE', d.relname, d.qui);
  END LOOP;
END
$langage$;
GRANT SELECT, INSERT, UPDATE, DELETE ON "public"."etat$session" TO "app_etat";
GRANT SELECT, INSERT, UPDATE, DELETE ON "public"."etat$compte" TO "app_etat";
GRANT SELECT, INSERT, UPDATE, DELETE ON "public"."etat$appareil" TO "app_etat";
GRANT SELECT, INSERT ON "public"."etat$cle" TO "app_etat";

DO $langage$
DECLARE
  tables_etat pg_catalog.oid[] := ARRAY['"public"."etat$session"'::pg_catalog.regclass,
    '"public"."etat$compte"'::pg_catalog.regclass,
    '"public"."etat$appareil"'::pg_catalog.regclass,
    '"public"."etat$cle"'::pg_catalog.regclass]::pg_catalog.oid[];
  droits_etat pg_catalog.text[] := ARRAY['etat$session|SELECT', 'etat$session|INSERT', 'etat$session|UPDATE', 'etat$session|DELETE', 'etat$compte|SELECT', 'etat$compte|INSERT', 'etat$compte|UPDATE', 'etat$compte|DELETE', 'etat$appareil|SELECT', 'etat$appareil|INSERT', 'etat$appareil|UPDATE', 'etat$appareil|DELETE', 'etat$cle|SELECT', 'etat$cle|INSERT']::pg_catalog.text[];
  etat pg_catalog.oid := (SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = 'app_etat');
  proprietaires pg_catalog.oid[];
  membres_etat pg_catalog.oid[];
  membres_autres pg_catalog.oid[];
  d record;
BEGIN
  SELECT c.relname INTO d FROM pg_catalog.pg_class AS c WHERE c.oid = ANY (tables_etat)
    AND NOT (c.relrowsecurity AND c.relforcerowsecurity AND c.relowner = (SELECT o.oid FROM pg_catalog.pg_roles AS o
      WHERE o.rolname = CURRENT_USER)) LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'la table % de l''etat partage n''a plus la securite par lignes, ou plus son proprietaire : installation annulee', d.relname;
  END IF;
  WITH RECURSIVE p(oid) AS (SELECT c.relowner FROM pg_catalog.pg_class AS c WHERE c.oid = ANY (tables_etat)
    UNION SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN p ON m.roleid = p.oid)
  SELECT pg_catalog.array_agg(p.oid) INTO proprietaires FROM p;
  WITH RECURSIVE s(oid) AS (SELECT etat
    UNION SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN s ON m.roleid = s.oid)
  SELECT pg_catalog.array_agg(s.oid) INTO membres_etat FROM s;
  WITH RECURSIVE s(oid) AS (SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname IN ('app', 'app_badge')
    UNION SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN s ON m.roleid = s.oid)
  SELECT pg_catalog.array_agg(s.oid) INTO membres_autres FROM s;
  SELECT c.relname INTO d FROM pg_catalog.pg_class AS c CROSS JOIN LATERAL pg_catalog.aclexplode(c.relacl) AS a
    WHERE c.oid = ANY (tables_etat) AND a.grantee <> c.relowner AND NOT (a.grantee = etat AND NOT a.is_grantable
      AND a.grantor = c.relowner AND (c.relname || '|' || a.privilege_type) = ANY (droits_etat)) LIMIT 1;
  IF FOUND OR EXISTS (SELECT 1 FROM pg_catalog.pg_attribute AS t WHERE t.attrelid = ANY (tables_etat) AND t.attacl IS NOT NULL)
    OR (SELECT pg_catalog.count(*) FROM pg_catalog.pg_class AS c CROSS JOIN LATERAL pg_catalog.aclexplode(c.relacl) AS a
      WHERE c.oid = ANY (tables_etat) AND a.grantee = etat) <> pg_catalog.cardinality(droits_etat) THEN
    RAISE EXCEPTION 'les droits sur les tables de l''etat partage ne sont pas ceux du schema : installation annulee';
  END IF;
  SELECT o.rolname, c.relname INTO d FROM pg_catalog.pg_roles AS o, pg_catalog.pg_class AS c
    WHERE c.oid = ANY (tables_etat) AND NOT o.rolsuper AND pg_catalog.left(o.rolname, 3) <> 'pg_'
      AND o.oid <> ALL (proprietaires) AND o.oid <> ALL (membres_etat)
      AND (pg_catalog.has_table_privilege(o.oid, c.oid, 'SELECT, INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER')
        OR pg_catalog.has_any_column_privilege(o.oid, c.oid, 'SELECT, INSERT, UPDATE, REFERENCES')) ORDER BY 1, 2 LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'le role % a un droit sur la table % de l''etat partage : installation annulee', d.rolname, d.relname;
  END IF;
  SELECT o.rolname INTO d FROM pg_catalog.pg_roles AS o WHERE o.oid = ANY (membres_etat) AND o.oid = ANY (membres_autres)
    AND o.oid <> ALL (proprietaires) ORDER BY 1 LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'le role % est du cote du role de l''etat partage et de celui de l''application ou du badge : il pourrait fabriquer une session ; installation annulee', d.rolname;
  END IF;
  IF (SELECT pg_catalog.count(*) FROM pg_catalog.pg_policy AS p WHERE p.polrelid = ANY (tables_etat)) <> 4
    OR EXISTS (SELECT 1 FROM pg_catalog.pg_policy AS p WHERE p.polrelid = ANY (tables_etat)
      AND NOT (p.polname = 'etat$1' AND p.polcmd = '*' AND p.polpermissive AND p.polroles = ARRAY[etat]::pg_catalog.oid[])) THEN
    RAISE EXCEPTION 'les politiques des tables de l''etat partage ne sont pas celles du schema : installation annulee';
  END IF;
  IF EXISTS (SELECT 1 FROM pg_catalog.pg_trigger AS t WHERE t.tgrelid = ANY (tables_etat) AND NOT t.tgisinternal)
    OR EXISTS (SELECT 1 FROM pg_catalog.pg_rewrite AS w WHERE w.ev_class = ANY (tables_etat)) THEN
    RAISE EXCEPTION 'un declencheur ou une regle de reecriture est pose sur une table de l''etat partage : installation annulee';
  END IF;
END
$langage$;

DO $langage$
DECLARE
  nos_tables pg_catalog.oid[] := ARRAY[
    '"public"."User"'::pg_catalog.regclass,
    '"public"."Note"'::pg_catalog.regclass,
    '"public"."Share"'::pg_catalog.regclass]::pg_catalog.oid[];
  app pg_catalog.oid := (SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = 'app');
  droits pg_catalog.text[] := ARRAY['SELECT', 'INSERT', 'UPDATE', 'DELETE', 'TRUNCATE', 'REFERENCES', 'TRIGGER'];
  proprietaires pg_catalog.oid[];
  membres_app pg_catalog.oid[];
  badge pg_catalog.oid := (SELECT o.oid FROM pg_catalog.pg_roles AS o WHERE o.rolname = 'app_badge');
  membres_badge pg_catalog.oid[];
  attendues pg_catalog.text[] := ARRAY[
    'User|read$1|r',
    'User|insert$1|a',
    'User|update$1|w',
    'User|delete$1|d',
    'User|badge$1|r',
    'User|badge$2|a',
    'User|badge$3|w',
    'Note|read$1|r',
    'Note|insert$1|a',
    'Note|update$1|w',
    'Note|delete$1|d',
    'Note|read$2|r',
    'Share|read$1|r',
    'Share|insert$1|a',
    'Share|update$1|w',
    'Share|delete$1|d']::pg_catalog.text[];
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
  WITH RECURSIVE membres(oid) AS (
      SELECT badge
    UNION
      SELECT m.member FROM pg_catalog.pg_auth_members AS m JOIN membres AS s ON m.roleid = s.oid)
  SELECT pg_catalog.array_agg(membres.oid) INTO membres_badge FROM membres;
  SELECT o.rolname AS qui INTO d FROM pg_catalog.pg_roles AS o
    WHERE o.oid = ANY (membres_app) AND o.oid = ANY (membres_badge) AND o.oid <> ALL (proprietaires)
    ORDER BY o.rolname LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'le role % est a la fois du cote du role applicatif et du cote du role du badge (membre, ou l''un des deux) : l''application lirait les empreintes ; installation annulee', d.qui;
  END IF;
  IF NOT (pg_catalog.has_column_privilege(badge, '"public"."User"', 'id', 'SELECT')
      AND pg_catalog.has_column_privilege(badge, '"public"."User"', 'password', 'SELECT')
      AND pg_catalog.has_column_privilege(badge, '"public"."User"', 'id', 'INSERT')
      AND pg_catalog.has_column_privilege(badge, '"public"."User"', 'email', 'INSERT')
      AND pg_catalog.has_column_privilege(badge, '"public"."User"', 'password', 'INSERT')
      AND pg_catalog.has_column_privilege(badge, '"public"."User"', 'password', 'UPDATE')) THEN
    RAISE EXCEPTION 'le role du badge n''a pas SELECT sur la cle et le secret, INSERT sur la cle, l''identifiant et le secret, UPDATE sur le secret de la table des comptes : installation annulee';
  END IF;
  SELECT c.relname, t.attname, x.droit INTO d
    FROM pg_catalog.pg_attribute AS t JOIN pg_catalog.pg_class AS c ON c.oid = t.attrelid,
      pg_catalog.unnest(ARRAY['SELECT', 'INSERT', 'UPDATE', 'REFERENCES']) AS x(droit)
    WHERE c.oid = ANY (nos_tables) AND t.attnum > 0 AND NOT t.attisdropped
      AND pg_catalog.has_column_privilege(badge, c.oid, t.attnum, x.droit)
      AND NOT (c.oid = '"public"."User"'::pg_catalog.regclass AND (x.droit = 'SELECT' AND t.attname IN ('id', 'password')
        OR x.droit = 'INSERT' AND t.attname IN ('id', 'email', 'password')
        OR x.droit = 'UPDATE' AND t.attname = 'password'))
    ORDER BY c.relname, t.attname, x.droit LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'le role du badge a le droit % sur la table % (colonne %) : il n''a que SELECT sur la cle et le secret, INSERT sur la cle, l''identifiant et le secret, UPDATE sur le secret ; installation annulee', d.droit, d.relname, d.attname;
  END IF;
  SELECT c.relname, x.droit INTO d FROM pg_catalog.pg_class AS c, pg_catalog.unnest(droits) AS x(droit)
    WHERE c.oid = ANY (nos_tables) AND pg_catalog.has_table_privilege(badge, c.oid, x.droit)
    ORDER BY c.relname, x.droit LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'le role du badge a le droit % sur toute la table % : installation annulee', d.droit, d.relname;
  END IF;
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
      AND NOT (e.grantee = badge AND NOT e.is_grantable AND e.grantor = e.relowner AND e.relname = 'User'
        AND (e.privilege_type = 'SELECT' AND e.attname IN ('id', 'password')
          OR e.privilege_type = 'INSERT' AND e.attname IN ('id', 'email', 'password')
          OR e.privilege_type = 'UPDATE' AND e.attname = 'password'))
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
          AND NOT (o.oid = ANY (membres_app) AND pg_catalog.has_column_privilege(app, c.oid, t.attnum, x.droit))
          AND NOT (o.oid = ANY (membres_badge) AND pg_catalog.has_column_privilege(badge, c.oid, t.attnum, x.droit))) AS v
    ORDER BY v.qui, v.relname, v.attname NULLS FIRST, v.droit LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'le role % a le droit % sur la table % sans en avoir besoin (droit direct, ou herite d''un role dont il est membre) ; installation annulee', d.qui, d.droit,
      d.relname || CASE WHEN d.attname IS NULL THEN '' ELSE ' (colonne ' || d.attname || ')' END;
  END IF;
  IF pg_catalog.has_column_privilege('app', '"public"."User"', 'id', 'INSERT') THEN
    RAISE EXCEPTION 'le role applicatif peut creer un compte, ou ecrire l''identifiant ou le secret du badge : installation annulee';
  END IF;
  IF pg_catalog.has_column_privilege('app', '"public"."User"', 'email', 'INSERT, UPDATE') THEN
    RAISE EXCEPTION 'le role applicatif peut creer un compte, ou ecrire l''identifiant ou le secret du badge : installation annulee';
  END IF;
  IF pg_catalog.has_column_privilege('app', '"public"."User"', 'password', 'SELECT') THEN
    RAISE EXCEPTION 'une colonne Secret est lisible par le role applicatif : installation annulee';
  END IF;
  IF pg_catalog.has_column_privilege('app', '"public"."User"', 'password', 'INSERT, UPDATE') THEN
    RAISE EXCEPTION 'le role applicatif peut creer un compte, ou ecrire l''identifiant ou le secret du badge : installation annulee';
  END IF;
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
    WHERE p.polrelid = ANY (nos_tables) AND NOT (p.polpermissive AND p.polroles = ARRAY[CASE WHEN c.relname = 'User' AND p.polname IN ('badge$1', 'badge$2', 'badge$3') THEN badge ELSE app END]::pg_catalog.oid[]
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

COMMIT;
