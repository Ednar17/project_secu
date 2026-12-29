-- Le role de chargement d'une table que l'application ne peut pas ecrire (`access write when never`), le catalogue d'Unisson
-- par exemple. A jouer UNE fois, apres schema.sql, par un superutilisateur :
--
--   psql -v ON_ERROR_STOP=1 -v chargeur=app_chargeur -v tableau=Oeuvre -d <base> -f hote\chargement.sql
--
-- puis, pour chaque chargement, toujours par un superutilisateur, qui abandonne ses droits avant la premiere ligne du fichier :
--
--   psql -v ON_ERROR_STOP=1 -d <base> -c "SET ROLE app_chargeur" -f oeuvres.sql
--
-- Ce que ce role peut : inserer dans cette table, et lire sa colonne "id" (qu'exige ON CONFLICT ("id") DO NOTHING). Rien
-- d'autre : ni lire le reste, ni modifier, ni supprimer, ni toucher une autre table. BYPASSRLS leve les regles de lignes,
-- jamais les GRANT ci-dessous : FORCE ROW LEVEL SECURITY et toutes les politiques restent en place, pour tous les autres.
-- NOLOGIN, sans mot de passe : personne ne se connecte avec lui, et le serveur ne le connait pas. Ne jamais le donner
-- (GRANT) a un role de connexion du serveur : l'hote refuserait de demarrer.
-- Limite : un fichier peut ecrire RESET ROLE et retrouver le superutilisateur. Ne charger qu'un fichier que l'on a relu.
BEGIN;
SET LOCAL search_path = pg_catalog, pg_temp;
CREATE ROLE :"chargeur" NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOINHERIT BYPASSRLS;
GRANT USAGE ON SCHEMA "public" TO :"chargeur";
GRANT INSERT, SELECT ("id") ON TABLE "public".:"tableau" TO :"chargeur";
COMMIT;
