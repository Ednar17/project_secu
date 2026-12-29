# Rapport de sécurité du schéma

Produit par le compilateur du langage, version `etape-1`, à partir de `notes-badge.lg`.

Ce rapport liste ce que le compilateur a contrôlé et ce qu'il n'a pas contrôlé. Il ne dit pas que les règles sont justes : c'est à un humain de les relire, ci-dessous.

- Empreinte SHA-256 du fichier source (ses octets, tels quels) : `921f3fb57e35c4d32ddae7110bb1ae793df31e4f4b66962e7d1d654647464a7b`
- Empreinte SHA-256 de `schema.sql` : `61f3e069370747536b42a8033749c5632c323bcac8c0a81afeab08c39d7bc8ba`
- Empreinte SHA-256 de `module.wasm` : `684218b6d28db55cb76e6afe2e0d9b742fd3942ff54720e83889ccccfeaf5d66`
- Empreinte SHA-256 de `module.wat` : `e6d71e068237a808116216d6e0a27c2a17a62aad44642ca6af30173558d54c22`
- Empreinte SHA-256 de `manifeste.txt` : `b7b93c7a86491b8598cdfdd1958136992ac7ffea88270dbff7853718a6abd459`
- Tables : 3
- Règles d'accès : 10, traduites en 13 politiques SQL
- Index pour ces règles : 4
- Champs `Secret` : 1 ; champs `personal` : 1 ; champs d'autorité : 0
- Routes : 5
- Avertissements : 1

## Conditions de déploiement

Les règles ci-dessous ne valent que si ces conditions sont tenues. Le compilateur ne peut pas les vérifier.

1. L'application ne doit JAMAIS se connecter en superutilisateur ni en propriétaire des tables (sinon les règles ne s'appliquent pas). Elle se connecte avec un rôle ordinaire, membre du rôle `app`, sans `BYPASSRLS`. Ce rôle ne reçoit que des droits par colonne (voir chaque table), et DELETE sur les tables. Le rôle de connexion ne doit rien recevoir d'autre que cette appartenance : ni droit sur ces tables, ni rôle prédéfini (`pg_read_all_data`, `pg_write_all_data`), ni propriété de la base ou du schéma `public`, ni `CREATE` sur ce schéma, ni `SUPERUSER`, ni `BYPASSRLS`. L'installation échoue si un membre du rôle a l'un d'eux ; ce contrôle est fait à l'installation seulement, il est à relancer après chaque changement de rôles (requêtes 4 et 5 plus bas).
2. L'application pose elle-même l'utilisateur vérifié, DANS une transaction, par `SET LOCAL` : `set_config('app.user_id', ..., true)` (le `true` final vaut `LOCAL`). Un `SET` sans `LOCAL` garde l'identité pour toute la session, donc pour la requête suivante d'un autre utilisateur sur la même connexion. Sans cette variable, chaque comparaison avec `me` répond non ; une règle qui a d'autres conditions peut rester ouverte (sa classe le dit ci-dessous). Qui peut exécuter du SQL libre peut changer cette variable.
3. `schema.sql` s'installe par `psql -v ON_ERROR_STOP=1 -f schema.sql`, en une seule transaction, dans une base qui ne contient pas ces tables. Sans `ON_ERROR_STOP`, psql rend 0 même après des erreurs : la transaction unique fait que rien ne s'installe, mais le code de retour ment. Il suppose PostgreSQL 13 ou plus et le schéma `public`. Tout droit déjà en place sur ces tables à leur création (droits par défaut de la base, pour PUBLIC ou pour n'importe quel rôle) est retiré, et chaque retrait est dit (NOTICE). Un bloc final fait échouer l'installation si un rôle autre que le propriétaire et le rôle applicatif garde un droit sur une table ou une colonne, si un droit porte une `GRANT OPTION`, si un rôle non superutilisateur peut agir avec un droit que le rôle applicatif n'a pas (`TRUNCATE`, `REFERENCES`, `TRIGGER` compris, directement, par un rôle intermédiaire ou par un rôle prédéfini comme `pg_read_all_data`), si le rôle peut lire une colonne `Secret` ou écrire un champ d'autorité, et, relu en dernier (un déclencheur d'événement de la base peut agir pendant l'installation), si une table n'a plus `ENABLE` et `FORCE ROW LEVEL SECURITY`, n'appartient plus à celui qui installe, porte un déclencheur ou une règle de réécriture, ou si ses politiques ne sont pas exactement celles du schéma (nom, commande, rôle). Le texte des conditions des politiques n'est pas relu : un déclencheur d'événement actif est signalé par un `WARNING`. Elle échoue aussi si PUBLIC peut créer des objets dans `public` (le défaut des versions 13 et 14) : `REVOKE CREATE ON SCHEMA public FROM PUBLIC;` avant d'installer.
4. Le rôle `app` appartient au serveur entier, pas à une base. Le schéma le crée s'il manque. S'il existe déjà, l'installation échoue quand il a `LOGIN`, `SUPERUSER`, `BYPASSRLS`, `CREATEROLE`, `CREATEDB` ou `REPLICATION`, ou quand il est membre d'un autre rôle. Elle échoue aussi quand lui ou l'un de ses membres, directs ou non, est propriétaire de la base ou du schéma `public`, peut créer des objets dans ce schéma, ou est membre du rôle qui installe, et quand un de ses membres a `SUPERUSER` ou `BYPASSRLS`. Un mot de passe resté sur l'un de ces rôles sans `LOGIN` est signalé (WARNING). Sinon il est réutilisé, et deux applications installées avec le même nom de rôle le partagent. L'option `--role <nom>` du compilateur donne un rôle à chaque application. Les rôles `app_badge` et `app_etat`, eux, ne sont jamais partagés en silence : s'ils existent déjà avec un membre (hors celui qui installe), l'installation échoue, sauf si la session dit `SET langage.roles_avec_membres = 'admis';`, et un `WARNING` le rappelle alors. Un `--role` qui finit par `_badge` ou `_etat` est refusé à la compilation.
5. Le rôle `app` ne lit jamais une colonne `Secret` : `SELECT *` et `RETURNING *` échouent sur une table qui en porte une. L'application nomme ses colonnes ; la vérification du mot de passe est faite par l'hôte, sous le rôle du badge.
6. Le schéma généré n'a été exécuté sur aucun PostgreSQL par ce compilateur. Tant que ce n'est pas fait, rien n'est prouvé.

## Table `User`

| Champ | Type écrit | Marques |
|---|---|---|
| `id` | `Id` | clé |
| `email` | `Email` | personal |
| `password` | `Secret<Password>` | Secret |

Droits du rôle `app`, colonne par colonne (une règle choisit des lignes ; ce sont ces droits qui choisissent les colonnes) :

- lire (SELECT) : `id`, `email`
- remplir à la création (INSERT) : aucune colonne
- modifier (UPDATE) : aucune colonne

### `User` : lire (`access read`)

Règle finale : `id == me`

- Classe de la règle finale : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

Règle de la ligne 18 (dans la table) : `id == me`

- En clair : le champ `id` de cette ligne est égal à l'utilisateur connecté.
- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

```sql
CREATE POLICY "read$1" ON "public"."User" FOR SELECT TO "app" USING (("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid));
```

### `User` : écrire (créer et modifier) (`access write`)

Règle finale : `id == me`

- Classe de la règle finale : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

- Modifier une ligne exige aussi de pouvoir la lire : la condition `USING` de la politique UPDATE est (règle de lecture finale de `User`) ET (cette règle). Créer une ligne (INSERT) ne l'exige pas.

Règle de la ligne 19 (dans la table) : `id == me`

- En clair : le champ `id` de cette ligne est égal à l'utilisateur connecté.
- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

```sql
CREATE POLICY "insert$1" ON "public"."User" FOR INSERT TO "app" WITH CHECK (("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid));
CREATE POLICY "update$1" ON "public"."User" FOR UPDATE TO "app" USING (((("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid))) AND (("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid))) WITH CHECK (("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid));
```

### `User` : supprimer (`access delete`)

Règle finale : `never`

- Classe de la règle finale : fermée à tous (`never`).

- Supprimer une ligne exige aussi de pouvoir la lire : la condition `USING` de la politique DELETE est (règle de lecture finale de `User`) ET (cette règle).

Règle de la ligne 20 (dans la table) : `never`

- En clair : personne ; l'opération est interdite à tous.
- Classe : fermée à tous (`never`).

```sql
CREATE POLICY "delete$1" ON "public"."User" FOR DELETE TO "app" USING (((("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid))) AND (FALSE));
```

## Table `Note`

| Champ | Type écrit | Marques |
|---|---|---|
| `id` | `Id` | clé |
| `author` | `Ref<User>` | référence vers `User` |
| `title` | `Title` |  |
| `body` | `Body` |  |
| `public` | `Bool` |  |

Droits du rôle `app`, colonne par colonne (une règle choisit des lignes ; ce sont ces droits qui choisissent les colonnes) :

- lire (SELECT) : `id`, `author`, `title`, `body`, `public`
- remplir à la création (INSERT) : `id`, `author`, `title`, `body`, `public`
- modifier (UPDATE) : `author`, `title`, `body`, `public`

### `Note` : lire (`access read`)

Règle finale, après addition des 2 règles (élargie par extend) : `(public or author == me) or (exists Share(note == this, with == me))`

- Classe de la règle finale : ouverte sans utilisateur : elle peut dire oui à quelqu'un qui n'est pas connecté (il existe un cas où elle est vraie alors que toutes ses conditions sur `me` sont fausses).
- Les règles s'ajoutent : l'opération est permise dès que L'UNE d'elles dit oui. Aucune ne peut en restreindre une autre.

Règle de la ligne 42 (dans la table) : `public or author == me`

- En clair : le champ `public` de cette ligne est vrai OU le champ `author` de cette ligne est égal à l'utilisateur connecté.
- Classe : ouverte sans utilisateur : elle peut dire oui à quelqu'un qui n'est pas connecté (il existe un cas où elle est vraie alors que toutes ses conditions sur `me` sont fausses).

```sql
CREATE POLICY "read$1" ON "public"."Note" FOR SELECT TO "app" USING (("Note"."public" OR ("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
```

Règle de la ligne 60 (dans un bloc `extend`) : `exists Share(note == this, with == me)`

- En clair : il existe une ligne de `Share` où le champ `note` de `Share` est égal à cette ligne et où le champ `with` de `Share` est égal à l'utilisateur connecté.
- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

```sql
CREATE POLICY "read$2" ON "public"."Note" FOR SELECT TO "app" USING (EXISTS (SELECT 1 FROM "public"."Share" AS "e$1" WHERE ("e$1"."note" = "Note"."id") AND ("e$1"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OFFSET 0));
```

### `Note` : écrire (créer et modifier) (`access write`)

Règle finale : `author == me`

- Classe de la règle finale : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

- Modifier une ligne exige aussi de pouvoir la lire : la condition `USING` de la politique UPDATE est (règle de lecture finale de `Note`) ET (cette règle). Créer une ligne (INSERT) ne l'exige pas.

Règle de la ligne 43 (dans la table) : `author == me`

- En clair : le champ `author` de cette ligne est égal à l'utilisateur connecté.
- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

```sql
CREATE POLICY "insert$1" ON "public"."Note" FOR INSERT TO "app" WITH CHECK (("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid));
CREATE POLICY "update$1" ON "public"."Note" FOR UPDATE TO "app" USING (((("Note"."public" OR ("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid))) OR (EXISTS (SELECT 1 FROM "public"."Share" AS "e$1" WHERE ("e$1"."note" = "Note"."id") AND ("e$1"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OFFSET 0))) AND (("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid))) WITH CHECK (("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid));
```

### `Note` : supprimer (`access delete`)

Règle finale : `author == me`

- Classe de la règle finale : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

- Supprimer une ligne exige aussi de pouvoir la lire : la condition `USING` de la politique DELETE est (règle de lecture finale de `Note`) ET (cette règle).

Règle de la ligne 44 (dans la table) : `author == me`

- En clair : le champ `author` de cette ligne est égal à l'utilisateur connecté.
- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

```sql
CREATE POLICY "delete$1" ON "public"."Note" FOR DELETE TO "app" USING (((("Note"."public" OR ("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid))) OR (EXISTS (SELECT 1 FROM "public"."Share" AS "e$1" WHERE ("e$1"."note" = "Note"."id") AND ("e$1"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OFFSET 0))) AND (("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
```

## Table `Share`

| Champ | Type écrit | Marques |
|---|---|---|
| `id` | `Id` | clé |
| `note` | `Ref<Note>` | référence vers `Note` |
| `owner` | `Ref<User>` | référence vers `User` |
| `with` | `Ref<User>` | référence vers `User` |

Droits du rôle `app`, colonne par colonne (une règle choisit des lignes ; ce sont ces droits qui choisissent les colonnes) :

- lire (SELECT) : `id`, `note`, `owner`, `with`
- remplir à la création (INSERT) : `id`, `note`, `owner`, `with`
- modifier (UPDATE) : `note`, `owner`, `with`

### `Share` : lire (`access read`)

Règle finale : `with == me or owner == me`

- Classe de la règle finale : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

Règle de la ligne 54 (dans la table) : `with == me or owner == me`

- En clair : le champ `with` de cette ligne est égal à l'utilisateur connecté OU le champ `owner` de cette ligne est égal à l'utilisateur connecté.
- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

```sql
CREATE POLICY "read$1" ON "public"."Share" FOR SELECT TO "app" USING ((("Share"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OR ("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
```

### `Share` : écrire (créer et modifier) (`access write`)

Règle finale : `owner == me and note.author == me`

- Classe de la règle finale : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

- Modifier une ligne exige aussi de pouvoir la lire : la condition `USING` de la politique UPDATE est (règle de lecture finale de `Share`) ET (cette règle). Créer une ligne (INSERT) ne l'exige pas.

Règle de la ligne 55 (dans la table) : `owner == me and note.author == me`

- En clair : le champ `owner` de cette ligne est égal à l'utilisateur connecté ET le champ `note`.`author` de cette ligne est égal à l'utilisateur connecté.
- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

```sql
CREATE POLICY "insert$1" ON "public"."Share" FOR INSERT TO "app" WITH CHECK ((("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) AND ((SELECT "p$1"."author" FROM "public"."Note" AS "p$1" WHERE "p$1"."id" = "Share"."note") = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
CREATE POLICY "update$1" ON "public"."Share" FOR UPDATE TO "app" USING ((((("Share"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OR ("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)))) AND ((("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) AND ((SELECT "p$1"."author" FROM "public"."Note" AS "p$1" WHERE "p$1"."id" = "Share"."note") = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)))) WITH CHECK ((("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) AND ((SELECT "p$1"."author" FROM "public"."Note" AS "p$1" WHERE "p$1"."id" = "Share"."note") = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
```

### `Share` : supprimer (`access delete`)

Règle finale : `owner == me`

- Classe de la règle finale : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

- Supprimer une ligne exige aussi de pouvoir la lire : la condition `USING` de la politique DELETE est (règle de lecture finale de `Share`) ET (cette règle).

Règle de la ligne 56 (dans la table) : `owner == me`

- En clair : le champ `owner` de cette ligne est égal à l'utilisateur connecté.
- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

```sql
CREATE POLICY "delete$1" ON "public"."Share" FOR DELETE TO "app" USING ((((("Share"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OR ("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)))) AND (("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
```

## Champs d'autorité

Un champ de `User` lu par une règle d'accès donne un droit à qui le possède. Si chacun pouvait le modifier sur sa propre ligne, chacun pourrait se donner ce droit. Le rôle `app` ne reçoit donc ni INSERT ni UPDATE sur ces colonnes, et elles valent `false` par défaut : **seul un administrateur de la base peut les changer.**

Aucun champ d'autorité dans ce source.

## Champs `Secret` et données personnelles

**Les règles filtrent des lignes, pas des colonnes.** Ce sont les droits par colonne qui cachent une colonne : le rôle `app` ne reçoit jamais SELECT sur une colonne `Secret` (`SELECT *` et `RETURNING *` échouent donc sur ces tables : l'application nomme ses colonnes). Un champ `personal`, lui, reste lisible par quiconque passe une règle de lecture de sa table. Le `Secret` du badge ne reçoit que l'empreinte faite par l'hôte ; tout autre `Secret` est stocké tel que l'application l'envoie, et l'administrateur de la base le lit.

- `User`.`email` (personal) : lisible par quiconque passe une règle de lecture de `User` (ligne 18).
- `User`.`password` (Secret) : illisible pour le rôle applicatif (pas de droit SELECT sur la colonne).

## Références entre tables

Une contrainte de référence ne passe pas par les règles : insérer une référence vers une ligne réussit ou échoue selon que cette ligne existe, même si on n'a pas le droit de la lire. Chaque référence ci-dessous révèle donc l'existence d'une ligne. Supprimer une ligne encore référencée échoue (`ON DELETE RESTRICT`) : celui qui crée une ligne qui en désigne une autre empêche de supprimer cette autre, même si son propriétaire ne voit pas la ligne qui le bloque.

- `Note`.`author` vers `User` : révèle l'existence d'une ligne de `User` ; tant qu'une ligne de `Note` la désigne, cette ligne de `User` ne peut pas être supprimée.
- `Share`.`note` vers `Note` : révèle l'existence d'une ligne de `Note` ; tant qu'une ligne de `Share` la désigne, cette ligne de `Note` ne peut pas être supprimée.
- `Share`.`owner` vers `User` : révèle l'existence d'une ligne de `User` ; tant qu'une ligne de `Share` la désigne, cette ligne de `User` ne peut pas être supprimée.
- `Share`.`with` vers `User` : révèle l'existence d'une ligne de `User` ; tant qu'une ligne de `Share` la désigne, cette ligne de `User` ne peut pas être supprimée.

## Badge

Le bloc `badge` (ligne 25) fait connecter des lignes de `User` par l'hôte :

- Routes fixes de l'hôte : `POST /badge/login`, `POST /badge/logout`, `GET /badge`. Aucune route du source ne peut être sous `/badge`. Le mot de passe n'entre jamais dans le module.
- Identifiant : `email` (`Email`), UNIQUE, en minuscules (l'hôte les met avant d'écrire et de chercher), en ASCII imprimable seulement (ni espace, ni accent, ni autre écriture), le domaine non vide ; l'hôte et la base refusent chacun une autre forme.
- Secret : `password`, un mot de passe de 15 à 200 caractères, haché par l'hôte (PBKDF2-HMAC-SHA256, sel de 16 octets, format `pbkdf2-sha256$<itérations>$<sel>$<empreinte>`). La colonne ne reçoit que l'empreinte.
- Session : 12 h au plus, fermée après 15 min sans requête ; 5 essais de connexion par adresse par minute, en plus du plafond global de l'hôte.
- Qui lit et écrit l'empreinte : le rôle `app_badge` seul, sans LOGIN. Il a SELECT sur `id` et `password`, INSERT sur `id`, `email` et `password` (la création d'un compte, par une commande locale de l'hôte seulement), UPDATE sur `password` (le réhachage après une connexion), rien d'autre. Ses politiques `badge$1`, `badge$2` et `badge$3` ne lui donnent que la ligne de l'adresse posée par l'hôte : `"email" = NULLIF(pg_catalog.current_setting('app.courriel', true), '')`. Le bloc de fin de `schema.sql` refuse l'installation si un rôle est à la fois du côté du rôle applicatif et de celui du badge.
- Le rôle applicatif ne lit jamais l'empreinte, et n'écrit ni `email` ni `password` : aucune route ne crée un compte ni ne change un mot de passe ; la règle d'écriture de `User` ne s'applique pas à la création d'un compte, que fait l'hôte.
- L'état partagé par les serveurs d'une même base (sessions, compteurs, jetons d'appareil, clé des cookies) : quatre tables `etat$...` écrites par `schema.sql`, que le rôle `app_etat` seul lit et écrit. Elles gardent l'empreinte SHA-256 de chaque jeton, jamais le jeton ; l'identité et les heures y sont en clair. Aucune route du source ne peut les nommer. Qui prend ce rôle peut fabriquer une session.

## Routes

`module.wasm` est un module WebAssembly (format binaire, version 1, avec des fonctions à deux résultats pour rendre un texte). Chaque route y est une fonction exportée sous le texte de la route ; un `Int` y est un entier signé de 64 bits (`i64`), un `Bool` un `i32` qui vaut 0 ou 1, un `Text` deux `i32` : le début et la longueur, en octets, d'une zone de sa mémoire, en UTF-8. `module.wat` en est le listing, tiré des mêmes instructions, pour la relecture. Avec le bloc `badge`, le serveur local de l'hôte sert, sur `127.0.0.1`, la création d'une ligne à un utilisateur dont la session est ouverte ; de même, la suppression d'une ligne dont le chemin donne la clé (`/notes/:id`), mais seulement quand le texte des règles de la base a été comparé à celui que ce `schema.sql` donne (option `--empreinte-des-regles` de `Serveur`, tirée par la commande `Hote regles`) ; une route qui supprime par un corps JSON n'y est pas encore servie.

Avec le bloc `badge` et l'option `--http`, une route `connected` qui lit une table (autre que celle des comptes, dont la liste n'est jamais servie) a aussi un export `http <route>`, qui rend ses lignes page par page : au plus 20 lignes, dans l'ordre de la clé, et au plus 65536 octets de textes (toujours au moins une ligne) ; le client ne choisit ni l'un ni l'autre. La requête est vide, ou `apres=<clé>` : les lignes après cette clé (motifs 7 et 11 sinon). La réponse est `{"lignes":[...],"suite":...}`, `suite` la clé de la dernière ligne s'il en reste, `null` sinon. Le curseur n'est pas une autorisation : la base applique la règle de lecture à chaque page, à l'utilisateur de la session ; il ne fait que retirer des lignes. L'hôte lit lui-même le curseur, refait le JSON de la page depuis les lignes lues et ses colonnes, et n'envoie rien si celui du module en diffère d'un octet. Ces lectures ne sont servies que quand le texte des règles de la base a été comparé à celui que ce `schema.sql` donne (`--empreinte-des-regles`).

`manifeste.txt` dit à l'hôte ce qu'il doit trouver dans le module, ni plus ni moins : ses imports et ses exports avec leur type, sa mémoire, ses routes avec les types de leurs paramètres et de leur résultat, et les empreintes SHA-256 du source, du module et du schéma. Il est tiré des mêmes tables que le binaire. L'hôte minimal (`hote\`) refuse un module qui n'est pas exactement celui-là.

Quand une route lit la base, le manifeste donne aussi, pour chaque import de lecture, le texte exact de sa requête préparée, ses colonnes et leurs types, le plafond de lignes et la taille d'un bloc ; pour chaque route qui lit, si elle est `connected` ; et le rôle applicatif du schéma, `app`, dont le rôle de connexion de l'hôte doit être membre. L'hôte refait le texte de chaque requête depuis ses colonnes et refuse le module s'il diffère.

Quand une route écrit, le manifeste donne, pour chacune, une ligne `ecriture` : son import, les colonnes de sa requête et leurs types (la clé, que l'hôte tire au hasard pour une création, puis les colonnes que le module donne), celles que l'hôte lie lui-même à l'utilisateur de l'appel (`me`), le plafond de son corps JSON en octets (36, la longueur d'une clé, pour une suppression dont le chemin la donne) et le texte exact de sa requête préparée ; et le rôle applicatif du schéma, `app`. L'hôte refait chaque requête depuis ces colonnes et refuse le module si elle diffère. Une route qui écrit est toujours `connected` (S015) : l'hôte ne l'appelle qu'avec un utilisateur, ne la sert jamais en HTTP sans badge, tire lui-même au hasard la clé d'une ligne créée, contrôle encore chaque valeur reçue du module, écrit au plus une ligne, et ne valide la transaction que si l'appel rend sa clé ; sinon il l'annule, et il ne rejoue jamais une écriture.

- Import : `hote.refuser`, de type `(i32) -> ()`, la fonction 0 du module : le module l'appelle pour refuser une entrée en donnant un motif, puis s'arrête sur un piège (`unreachable`), même si l'hôte lui rend la main. Motifs que ce module emploie : 2, un `Bool` qui ne vaut ni 0 ni 1 ; 3, un texte qui n'est pas de l'UTF-8 bien formé ; 4, un texte qui contient le caractère NUL ; 5, un texte hors des bornes de son paramètre : plus de 4 octets par caractère permis, ou un nombre de caractères hors des bornes ; 6, une place demandée à `reserver` qui ne tient pas dans la mémoire qui reste ; 7, une requête HTTP mal formée : plus de 8192 octets, une paire vide ou sans `=` ; ou un corps JSON mal formé : plus long que son plafond, ou autre chose qu'un seul objet `{"nom": valeur, ...}` ; 8, un paramètre de la requête, ou une clé du corps JSON, que la route n'a pas, son nom comparé octet par octet (une clé écrite avec `\` n'est jamais reconnue) ; 9, un paramètre donné deux fois dans la requête ou dans le corps JSON ; 10, un paramètre de la route absent de la requête ou du corps JSON ; 11, une valeur mal écrite dans la requête : un `Int` hors de la forme `-?(0|[1-9][0-9]*)` (sans `-0`), un `Bool` ni `true` ni `false`, un texte avec un octet hors de `A-Z a-z 0-9 - . _ ~` qui n'est pas écrit `%XX` ; ou dans le corps JSON : un `Int` ou un `Bool` ainsi mal écrit, un texte qui n'est pas une chaîne JSON (un octet de contrôle brut, un échappement inconnu, un `\u` dont les quatre chiffres ne sont pas hexadécimaux, une moitié de paire `\uD800` à `\uDFFF` sans l'autre), une référence qui n'est pas un uuid entre guillemets, en chiffres hexadécimaux ; ou un segment de chemin (`/notes/:id`) qui n'est pas un uuid de 36 octets en minuscules. Une entrée qui a plusieurs fautes reçoit le motif de la première, dans l'ordre des contrôles de sa route (provisoire).
- Import : `hote.Note.all`, de type `(i32, i32) -> i32`, la fonction 1 du module (étape 4) : l'hôte exécute la requête préparée `SELECT "id", "author", "title", "body", "public" FROM "public"."Note" ORDER BY "id"`, écrite par le compilateur et recopiée dans le manifeste, sous la règle de lecture de `Note` et avec l'utilisateur qu'il pose lui-même ; il écrit au plus 100 lignes dans la zone (début, taille) que le module lui donne, chacune un bloc de 49 octets (`id` 16, `author` 16, `title` 8, `body` 8, `public` 1), leurs textes à la suite ; il rend leur nombre. Les colonnes `Secret` ne sont jamais lues : le rôle applicatif n'en a pas le droit.
- Import : `hote.Note.create`, la fonction 2 du module : l'hôte exécute la requête préparée `INSERT INTO "public"."Note" ("id", "title", "body", "public", "author") VALUES (?, ?, ?, ?, ?)`, sous la règle d'écriture de `Note`, la clé tirée au hasard par lui, `author` lié par lui à l'utilisateur de l'appel ; il rend la clé de la ligne créée, ou arrête l'appel (une ligne au plus).
- Import : `hote.Note.delete`, la fonction 3 du module : l'hôte exécute la requête préparée `DELETE FROM ONLY "public"."Note" WHERE "id" = ?`, sous la règle de suppression de `Note` ; il rend la clé de la ligne supprimée, ou arrête l'appel (une ligne au plus).
- Import : `hote.Share.create`, la fonction 4 du module : l'hôte exécute la requête préparée `INSERT INTO "public"."Share" ("id", "note", "with", "owner") VALUES (?, ?, ?, ?)`, sous la règle d'écriture de `Share`, la clé tirée au hasard par lui, `owner` lié par lui à l'utilisateur de l'appel ; il rend la clé de la ligne créée, ou arrête l'appel (une ligne au plus).
- Import : `hote.Share.delete`, la fonction 5 du module : l'hôte exécute la requête préparée `DELETE FROM ONLY "public"."Share" WHERE "id" = ?`, sous la règle de suppression de `Share` ; il rend la clé de la ligne supprimée, ou arrête l'appel (une ligne au plus).
- Import : `hote.Note.page`, de type `(i32, i32, i32, i64, i64) -> (i32, i32)`, la fonction 6 du module : l'hôte exécute `SELECT DISTINCT ON ("id") "id", "author", "title", "body", "public" FROM ((SELECT "id", "author", "title", "body", "public" FROM "public"."Note" WHERE "public" AND "id" >= ? ORDER BY "id" LIMIT 21) UNION ALL (SELECT "id", "author", "title", "body", "public" FROM "public"."Note" WHERE "author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid AND "id" >= ? ORDER BY "id" LIMIT 21) UNION ALL (SELECT "t$1"."id", "t$1"."author", "t$1"."title", "t$1"."body", "t$1"."public" FROM (WITH RECURSIVE "s$1"("k$1", "n$1") AS ((SELECT "note", 1 FROM "public"."Share" WHERE ("with", "note") >= (NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid, ?) AND ("with") <= (NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) ORDER BY "with", "note" LIMIT 1) UNION ALL SELECT (SELECT "note" FROM "public"."Share" WHERE ("with", "note") > (NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid, "s$1"."k$1") AND ("with") <= (NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) ORDER BY "with", "note" LIMIT 1), "s$1"."n$1" + 1 FROM "s$1" WHERE "s$1"."k$1" IS NOT NULL AND "s$1"."n$1" < 21) SELECT "k$1" FROM "s$1") AS "e$1" JOIN "public"."Note" AS "t$1" ON "t$1"."id" = "e$1"."k$1")) AS "p$1" ORDER BY "id" LIMIT 21`, ou, après un curseur, `SELECT DISTINCT ON ("id") "id", "author", "title", "body", "public" FROM ((SELECT "id", "author", "title", "body", "public" FROM "public"."Note" WHERE "public" AND "id" > ? ORDER BY "id" LIMIT 21) UNION ALL (SELECT "id", "author", "title", "body", "public" FROM "public"."Note" WHERE "author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid AND "id" > ? ORDER BY "id" LIMIT 21) UNION ALL (SELECT "t$1"."id", "t$1"."author", "t$1"."title", "t$1"."body", "t$1"."public" FROM (WITH RECURSIVE "s$1"("k$1", "n$1") AS ((SELECT "note", 1 FROM "public"."Share" WHERE ("with", "note") > (NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid, ?) AND ("with") <= (NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) ORDER BY "with", "note" LIMIT 1) UNION ALL SELECT (SELECT "note" FROM "public"."Share" WHERE ("with", "note") > (NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid, "s$1"."k$1") AND ("with") <= (NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) ORDER BY "with", "note" LIMIT 1), "s$1"."n$1" + 1 FROM "s$1" WHERE "s$1"."k$1" IS NOT NULL AND "s$1"."n$1" < 21) SELECT "k$1" FROM "s$1") AS "e$1" JOIN "public"."Note" AS "t$1" ON "t$1"."id" = "e$1"."k$1")) AS "p$1" ORDER BY "id" LIMIT 21`, sous la règle de lecture de `Note` ; il écrit au plus 20 lignes, leurs textes au plus 80800 octets, dans la zone (début, taille), en blocs comme ceux de `Note.all`, et rend leur nombre et s'il en reste. La ligne de plus que la requête demande ne sort jamais : elle dit seulement qu'il y a une suite. Un bras par cas de la règle de lecture : une page ne parcourt pas les lignes cachées. Au plus 107 recherches dans un index par page, quel que soit le nombre de lignes et de partages.
- Mémoire : 124 page(s) de 65536 octets, minimum et maximum (elle ne grandit pas), calculée depuis les bornes des textes reçus, la place des lignes lues, et la place d'un appel HTTP : la requête (au plus 8192 octets), ses textes décodés et le JSON de la réponse (6 octets par octet d'un texte rendu, au pire) ; exportée sous `memoire`. La fonction exportée `reserver`, de type `(i32) -> i32`, y réserve la place d'un texte reçu ou de la requête ; une variable globale, `libre`, garde le début de la place libre. Rien n'est libéré pendant un appel : l'hôte doit créer une instance neuve à chaque appel.
- Corps JSON : l'hôte place le corps d'une écriture dans la mémoire par `reserver` (122262 octets au plus, la mémoire en tient compte), et le module y décode ses textes en place.
- Segment de chemin : pour une suppression dont le chemin donne la clé, l'hôte place de même le dernier segment de l'adresse, brut (ni décodé, ni mis en minuscules) ; le module n'admet que les 36 octets d'un uuid en minuscules.
- Aucune table de fonctions. Un arrêt sans motif (`unreachable` seul) n'est jamais une entrée refusée : c'est un dépassement, un résultat hors de ses bornes, une zone de texte que l'hôte n'a pas réservée, ou un nombre de lignes rendu au-delà de 100, soit un bogue.

### Route `POST /notes`

`route POST /notes connected (title: Title, body: Body, public: Bool) -> Ref<Note>` (ligne 63)

- Nom exporté : `POST /notes`, sa porte JSON, fonction 25 du module, de type `(i32, i32) -> (i64, i64)` : elle lit le corps JSON (motifs 7 à 11) et appelle la route, fonction 7, non exportée, de type `(i32, i32, i32, i32, i32) -> (i64, i64)`.
- Paramètres : `title` (`Title`), `body` (`Body`), `public` (`Bool`).
- Résultat : `Ref<Note>`.
- Calcul rendu : `Note.create { author: me, title: title, body: body, public: public }`.
- Écriture : crée une ligne de `Note`, par l'import `hote.Note.create`, dans une transaction par appel, validée seulement si l'appel rend la clé, annulée sinon. `connected` : l'hôte pose lui-même l'utilisateur dans `app.user_id`, local à la transaction ; le module ne le voit ni ne le change.
- Contrôles émis, exécutés à chaque appel, dans cet ordre (le premier qui échoue arrête l'appel) :
  - à l'entrée, `title` : la zone dans la place réservée (sinon arrêt sans motif), au plus 800 octets, 4 par caractère permis (sinon refus 5, avant toute lecture), de l'UTF-8 bien formé sans NUL, lu dans l'ordre (à la première faute, refus 3, ou refus 4 si c'est un NUL), de 1 à 200 caractères (sinon refus 5) (le sas).
  - à l'entrée, `body` : la zone dans la place réservée (sinon arrêt sans motif), au plus 80000 octets, 4 par caractère permis (sinon refus 5, avant toute lecture), de l'UTF-8 bien formé sans NUL, lu dans l'ordre (à la première faute, refus 3, ou refus 4 si c'est un NUL), de 0 à 20000 caractères (sinon refus 5) (le sas).
  - à l'entrée, `public` vaut 0 ou 1, sinon refus 2 (le sas).

### Route `DELETE /notes/:id`

`route DELETE /notes/:id connected (id: Ref<Note>) -> Ref<Note>` (ligne 67)

- Nom exporté : `DELETE /notes/:id`, sa porte de chemin, fonction 26 du module, de type `(i32, i32) -> (i64, i64)` : elle lit le dernier segment de l'adresse (motif 11) et appelle la route, fonction 8, non exportée, de type `(i64, i64) -> (i64, i64)`.
- Paramètres : `id` (`Ref<Note>`).
- Résultat : `Ref<Note>`.
- Calcul rendu : `Note.delete(id)`.
- Écriture : supprime une ligne de `Note`, par l'import `hote.Note.delete`, dans une transaction par appel, validée seulement si l'appel rend la clé, annulée sinon. `connected` : l'hôte pose lui-même l'utilisateur dans `app.user_id`, local à la transaction ; le module ne le voit ni ne le change.
- Contrôles émis, exécutés à chaque appel, dans cet ordre (le premier qui échoue arrête l'appel) :
  - aucun : ni paramètre à contrôler, ni `+` ni `-`, ni résultat borné.

### Route `POST /shares`

`route POST /shares connected (note: Ref<Note>, with: Ref<User>) -> Ref<Share>` (ligne 71)

- Nom exporté : `POST /shares`, sa porte JSON, fonction 27 du module, de type `(i32, i32) -> (i64, i64)` : elle lit le corps JSON (motifs 7 à 11) et appelle la route, fonction 9, non exportée, de type `(i64, i64, i64, i64) -> (i64, i64)`.
- Paramètres : `note` (`Ref<Note>`), `with` (`Ref<User>`).
- Résultat : `Ref<Share>`.
- Calcul rendu : `Share.create { note: note, owner: me, with: with }`.
- Écriture : crée une ligne de `Share`, par l'import `hote.Share.create`, dans une transaction par appel, validée seulement si l'appel rend la clé, annulée sinon. `connected` : l'hôte pose lui-même l'utilisateur dans `app.user_id`, local à la transaction ; le module ne le voit ni ne le change.
- Contrôles émis, exécutés à chaque appel, dans cet ordre (le premier qui échoue arrête l'appel) :
  - aucun : ni paramètre à contrôler, ni `+` ni `-`, ni résultat borné.

### Route `DELETE /shares/:id`

`route DELETE /shares/:id connected (id: Ref<Share>) -> Ref<Share>` (ligne 75)

- Nom exporté : `DELETE /shares/:id`, sa porte de chemin, fonction 28 du module, de type `(i32, i32) -> (i64, i64)` : elle lit le dernier segment de l'adresse (motif 11) et appelle la route, fonction 10, non exportée, de type `(i64, i64) -> (i64, i64)`.
- Paramètres : `id` (`Ref<Share>`).
- Résultat : `Ref<Share>`.
- Calcul rendu : `Share.delete(id)`.
- Écriture : supprime une ligne de `Share`, par l'import `hote.Share.delete`, dans une transaction par appel, validée seulement si l'appel rend la clé, annulée sinon. `connected` : l'hôte pose lui-même l'utilisateur dans `app.user_id`, local à la transaction ; le module ne le voit ni ne le change.
- Contrôles émis, exécutés à chaque appel, dans cet ordre (le premier qui échoue arrête l'appel) :
  - aucun : ni paramètre à contrôler, ni `+` ni `-`, ni résultat borné.

### Route `GET /notes`

`route GET /notes connected -> List<Note>` (ligne 79)

- Nom exporté : `GET /notes`, fonction 11 du module, de type `() -> (i32, i32)`.
- Paramètres : aucun.
- Résultat : `List<Note>`.
- Calcul rendu : `Note.all()`.
- Lecture : la table `Note`, par l'import `hote.Note.all`, dans une transaction par appel, annulée si l'appel s'arrête. `connected` : l'hôte n'appelle la route qu'avec un utilisateur, qu'il pose lui-même dans `app.user_id`, local à la transaction ; le module ne le voit ni ne le change.
- Contrôles émis, exécutés à chaque appel, dans cet ordre (le premier qui échoue arrête l'appel) :
  - après la lecture, le nombre de lignes rendu par l'hôte au plus 100, sinon arrêt sans motif (le module ne croit pas l'hôte sur parole).

## Avertissements

Tous les avertissements sont listés (ils ne sont pas plafonnés).

- S002, ligne 42 : La règle `access read` de la table `Note` peut dire oui sans utilisateur connecté : une partie de la condition ne dépend pas de `me`. Vérifie que c'est voulu.

## Contrôles appliqués

Ce source a passé ces contrôles. Pour chacun : ce qu'il vérifie exactement, et ce qu'il ne voit pas.

- **S001** vérifie : chaque table porte, dans son propre bloc, une règle `access read`, une `access write` et une `access delete` (`never` est une réponse acceptée). Il ne voit pas : si la règle écrite est la bonne : une règle trop large passe ce contrôle.
- **S002** vérifie : avertit pour chaque règle `when always` et pour chaque règle qui peut être vraie sans utilisateur connecté (calcul par table de vérité : tous les cas vrai/faux des conditions sont essayés). Il ne voit pas : les liens entre conditions (le calcul les tient pour indépendantes : il peut avertir pour une règle que les données ferment en pratique, jamais l'inverse), ni ce que valent les données réelles.
- **S003** vérifie : aucune comparaison (`==`, `!=`, condition d'un `exists`) ne porte sur un champ `Secret`, même atteint par un alias, un chemin ou un `extend`. Il ne voit pas : les champs `personal`, qui donnent le même genre d'indice et restent permis ; et la lecture directe de la colonne en SQL (la sécurité par lignes ne masque pas les colonnes).
- **S004** vérifie : chaque champ `Text` (direct, par alias ou dans un `Secret`) a des bornes, et la borne est émise en `CHECK` dans le SQL ; chaque paramètre `Text` d'une route aussi, et le module la contrôle à chaque appel. Il ne voit pas : si la borne choisie est raisonnable (`Text<0..1000000>` passe), ni la taille des valeurs envoyées à la base autrement que par une route (leur `CHECK` ne les refuse qu'à l'arrivée).
- **S005** vérifie : `me` n'apparaît que comme opérande direct d'un `==`, jamais sous `not`, dans un `!=` ou à l'intérieur de l'opérande d'une comparaison. Il ne voit pas : les négations sans `me` (un `exists` sous une négation est refusé à part, par S008).
- **S006** vérifie : aucun cycle dans le graphe « la règle de lecture de A consulte la table B » (par `exists` ou par un chemin à travers une référence), `extend` compris. Il ne voit pas : le comportement réel de PostgreSQL, sur lequel rien n'a été exécuté ; ni le fait qu'une sous-requête ne voit que les lignes que l'utilisateur a le droit de lire.
- **S007** vérifie : chaque `exists T(...)` contient une condition `champ == this` ou `champ == <référence ou clé de la ligne>` ; seule exception, `exists User(id == me, autre champ == ...)` qui interroge l'utilisateur. Il ne voit pas : si le lien choisi est le bon (`exists Share(owner == author)` est lié à la ligne, pas forcément comme l'auteur le croit).
- **S008** vérifie : aucun `exists` sous un `not`, ni comme opérande d'une comparaison (`==`, `!=`), ni dans la valeur d'un autre `exists`. Il ne voit pas : le même effet sans négation : un `exists` ou un chemin vers une table que l'utilisateur ne peut pas lire répond non, ce qui ferme la règle (elle se ferme au lieu de s'ouvrir, mais ce n'est pas ce qui est écrit).
- **S009** vérifie : tout champ de `User` (hors sa clé) lu par une règle d'accès est un champ d'autorité : il doit être un Bool, le rôle applicatif ne peut ni le créer ni le modifier, et il vaut `false` par défaut. Il ne voit pas : le même piège ailleurs que dans `User` : un champ d'une autre table, lu par une règle, que la personne concernée a le droit de modifier (une table d'adhésions avec un champ `role`, par exemple).
- **S010** vérifie : aucune règle de lecture `always` ou ouverte sans utilisateur sur une table qui porte un champ `personal` ; ni (jugé avec S011) une lecture qui laisse passer tout utilisateur connecté par une condition sur lui-même remplie dès l'inscription (`exists User(id == me, banned == false)`), seule ou réunie par `extend`. Il ne voit pas : une donnée personnelle rangée dans un champ qui n'est pas marqué `personal`, ni une lecture écrite `connected` en clair ou ouverte aux seuls utilisateurs désignés (`moderator == true`) : avertissements S011 et S012 seulement.
- **S011** vérifie : avertit pour chaque règle `when connected`, et pour chaque règle qui laisse passer, quelle que soit la ligne, tout utilisateur qui remplit une condition sur lui-même (`exists User(id == me, ...)` sans lien avec la ligne) (S011) ; une seconde fois (S012) quand c'est la lecture d'une table qui porte un champ `personal` ; le message dit qui passe : tout utilisateur connecté (condition remplie dès l'inscription, `banned == false`) ou seulement les utilisateurs désignés (un champ d'autorité à `true`, `moderator == true`). En lecture d'une table qui porte un champ `personal`, la forme déguisée qui laisse passer tout utilisateur connecté (`banned == false`), seule ou réunie par `extend`, n'avertit pas : elle est refusée (S010). Il ne voit pas : qui peut devenir un utilisateur connecté : si l'inscription est libre, `connected` vaut presque `always`.
- **S013** vérifie : signale quand un utilisateur sans lien avec une ligne peut, par une insertion ou une modification que les règles lui permettent (directement ou en créant d'abord d'autres lignes), rendre vrai un `exists` ou changer une valeur lue par un chemin, dont dépend une règle qui lui donne un droit sur cette ligne ; quels que soient le type du champ (Bool, Int, référence) et la table qui le lit. ERREUR quand il fixe ainsi la valeur d'un champ qui n'est pas une référence, lue par une règle d'une autre table qui peut alors lui donner le droit sans autre lien avec la ligne (`owner = true`) ; avertissement dans les autres cas : une ligne de lien créée par des références seules (adhésion libre), une valeur lue par les règles de sa propre table, une règle qui exige déjà un lien avec la ligne (`owner == me and ...`) ; mais ERREUR aussi dès qu'une route du module crée des lignes dans la table de cette règle d'écriture : l'auto-promotion se jouerait par un simple appel ; et ERREUR  dès que l'écriture ne lui est ouverte que par un AUTRE utilisateur désigné, qu'il nomme et dont il peut lire la ligne (`exists User(id == par, chef == true)`). Il ne voit pas : une promotion qui passe par autre chose que les règles (une fonction de l'hôte, un administrateur), et la différence entre « possible » et « voulu » : une adhésion libre est signalée comme une auto-promotion (avertissement). Il peut signaler à tort, refus compris (conditions tenues pour indépendantes, chemins de plus de deux segments et plus de 4 sauts tenus pour possibles).
- **S014** vérifie : une route sans `connected` ne lit aucune table dont la règle de lecture (table et `extend`) emploie `me` ou `connected`, ou consulte, par `exists` ou par un chemin, une table dont la règle de lecture les emploie, de proche en proche. Il ne voit pas : si l'utilisateur que l'hôte pose est le bon (avec un bloc `badge`, celui de la session ; sans lui, une identité du banc d'essai) ; ni ce que PostgreSQL rend vraiment, que seuls les essais de l'étape 4 comparent.
- **S017** vérifie : un `unique (...)` ne révèle pas une ligne cachée : tout connecté lit la table, ou l'unique règle d'écriture oblige un champ du `unique` à valoir `me`, ou personne n'écrit la table. Il ne voit pas : deux textes qui se ressemblent sans être égaux (majuscules, accents, lettres sosies) : l'unicité compare les caractères exacts.
- **S016** vérifie : une table qu'une route `connected` lit, dans un source qui a un bloc `badge` (elle est rendue par pages), a une règle de lecture (table et `extend`) faite d'au plus 8 cas simples, chacun parcouru par un index dont aucune ligne ne lui est cachée, ou qui ne cache rien à un utilisateur connecté ; une lecture filtrée (`Table.where`) ne parcourt que des lignes que la règle montre à l'appelant. Il ne voit pas : ce que cherche, à chaque ligne lue, la règle de lecture de la table d'un `exists` quand elle a elle-même un `exists` ou un chemin ; ni les index que `schema.sql` n'écrit plus au-delà de 1 000 ; ni une lecture sans bloc `badge`, que l'hôte ne sert pas.

S'ajoutent les contrôles de noms et de types : tables, champs et types connus et sans doublon (même à la casse près), références vers des tables existantes, comparaisons entre types compatibles (une ligne de `A` ne se compare pas à une ligne de `B`), conditions booléennes, bornes valides, pas de cycle d'alias, aucune règle qui réponde toujours oui ou toujours non (table de vérité), aucun `exists` vrai par la seule clé.

Pour les routes, à la compilation : aucune route en double (même méthode et même chemin), paramètres sans doublon (même à la casse près), chaque nom du corps est un paramètre de la route, paramètres et résultat de type `Int`, `Bool` ou `Text` seulement, bornés ou non, mais chaque paramètre `Text` borné (S004), bornes valides, `+`, `-` et les comparaisons sur des `Int` seulement, un résultat du type que la route déclare, des textes qui tiennent dans 16 Mio de mémoire, nombres de 18 chiffres au plus (ils tiennent dans 64 bits). Ces contrôles ne voient pas les valeurs : ce sont les contrôles émis dans le module (partie « Routes ») qui jugent chaque appel.

Pour une route qui lit une table : `Table.all()` est son corps entier, sans paramètre, la table existe, le résultat déclaré est `List<` cette table `>`, `connected` suppose la table `User`, ses lignes (100 au plus, leurs textes au plus long) tiennent dans 16 Mio de mémoire, et un module lit au plus 15 tables ; sans `connected`, S014 ci-dessus.

Pour une route qui écrit : `Table.create {...}` ou `Table.delete(p)` est son corps entier, dans une route `POST` ou `DELETE` ; elle porte `connected` (S015 : aucune écriture sans utilisateur) ; la table existe et n'est pas `User` ; le résultat déclaré est `Ref<` cette table `>` ; une création donne chaque champ sauf la clé, une fois, par un paramètre dont le type tient dans celui du champ, ou par `me` pour un champ `Ref<User>` ; une suppression prend un seul paramètre, `Ref<` la table `>`, celui que le chemin nomme s'il finit par `:nom` ; aucune autre route `DELETE` ne reconnaît la même adresse ; une seule route crée et une seule supprime dans chaque table ; le corps JSON le plus long tient dans 16 Mio de mémoire.

## À contrôler après l'installation

Cinq requêtes à lancer sur la base installée. Les contrôles de l'installation sont une photo : les requêtes 3 à 5 sont à relancer après chaque changement de rôles (un `GRANT` de rôle, des droits par défaut, un nouveau rôle de connexion). Elles n'ont pas été exécutées par ce compilateur.

```sql
-- 1. Avec le rôle de connexion de l'application : les deux colonnes doivent être fausses.
SELECT rolname, rolsuper, rolbypassrls FROM pg_catalog.pg_roles WHERE rolname = current_user;
-- 2. Chaque table du schéma : les deux colonnes doivent être vraies.
SELECT relname, relrowsecurity, relforcerowsecurity FROM pg_catalog.pg_class
  WHERE relnamespace = 'public'::regnamespace AND relkind = 'r';
-- 3. Les droits donnés : seuls le propriétaire et le rôle app doivent apparaître.
SELECT grantee, table_name, privilege_type FROM information_schema.role_table_grants
  WHERE table_schema = 'public';
SELECT grantee, table_name, column_name, privilege_type FROM information_schema.role_column_grants
  WHERE table_schema = 'public';
-- 4. Les membres du rôle app, directs ou non : les deux colonnes doivent être fausses.
WITH RECURSIVE m(oid) AS (SELECT oid FROM pg_catalog.pg_roles WHERE rolname = 'app'
  UNION SELECT a.member FROM pg_catalog.pg_auth_members AS a JOIN m ON a.roleid = m.oid)
SELECT r.rolname, r.rolsuper, r.rolbypassrls FROM m JOIN pg_catalog.pg_roles AS r ON r.oid = m.oid;
-- 5. Les membres directs des rôles prédéfinis qui lisent ou écrivent toutes les tables : aucune ligne.
SELECT r.rolname, g.rolname AS predefini FROM pg_catalog.pg_auth_members AS a
  JOIN pg_catalog.pg_roles AS r ON r.oid = a.member JOIN pg_catalog.pg_roles AS g ON g.oid = a.roleid
  WHERE g.rolname IN ('pg_read_all_data', 'pg_write_all_data');
```

## Ce que ce compilateur ne vérifie pas encore

1. Une règle fausse reste fausse. Le compilateur applique la règle ; il ne sait pas si elle est juste.
2. Le schéma généré n'a été exécuté sur aucun PostgreSQL par ce compilateur : ni sa syntaxe, ni l'effet réel des politiques et des droits par colonne, ni l'absence de récursion à l'exécution n'ont été essayés.
3. Les règles ne valent que si l'application se connecte avec un rôle qui n'est ni superutilisateur, ni `BYPASSRLS`, ni propriétaire des tables.
4. Elles ne valent que si l'application pose `app.user_id` elle-même, dans chaque transaction, depuis une session vérifiée.
5. Les règles filtrent des lignes, pas des colonnes : un champ `personal` d'une ligne lisible reste lisible en SQL. Seules les colonnes `Secret` sont retirées des droits de lecture.
6. Un `Secret` autre que celui du badge n'est pas haché. Les bornes d'un `Secret<Text<a..b>>` portent sur la valeur avant hachage et ne sont pas contrôlées par la base. Les routes de ce module écrivent dans la base et la lisent.
7. `write` couvre la création et la modification : une même condition pour INSERT et pour UPDATE. On ne peut pas encore dire « tout le monde crée, seul le propriétaire modifie ».
8. L'auto-promotion n'est refusée que dans quatre cas : un champ d'autorité de `User` (S009) ; la valeur d'un champ, autre qu'une référence, qu'un utilisateur sans lien avec la ligne fixe lui-même et qu'une règle d'une AUTRE table lit (S013) ; une ligne que seul un AUTRE utilisateur désigné, qu'il nomme, lui permet d'écrire (S013) ; une table en cause où une route du module crée des lignes (S013). Ailleurs, S013 ne fait qu'avertir : une adhésion libre par des références seules, une valeur lue par les règles de sa propre table. Son calcul est approché : il peut avertir, ou refuser, à tort.
9. Modifier ou supprimer exige de pouvoir lire la ligne : la règle de lecture est ajoutée au `USING` des politiques UPDATE et DELETE. C'est plus fermé que la règle écrite : une table dont la lecture est `never` ne peut être ni modifiée ni vidée par l'application. Créer une ligne (INSERT) reste possible sans pouvoir la lire, et on ne peut pas encore écrire une règle `write` ou `delete` plus large que `read`.
10. Une sous-requête (`exists`, chemin à travers une référence) ne voit que les lignes que l'utilisateur a le droit de lire dans l'autre table. Le résultat d'une règle dépend donc aussi des règles de lecture des tables consultées.
11. Les contraintes de clé et de référence révèlent l'existence de lignes invisibles. Un client peut aussi choisir lui-même l'identifiant d'une ligne qu'il crée.
12. TRUNCATE, les sauvegardes, les réplicas et les vues du propriétaire ne passent pas par les règles.
13. Le classement des règles ne voit que deux liens entre leurs conditions : un `Bool` comparé à `true` et à `false`, et `==` suivi de proche en proche (`a == b`, `b == c`, donc `a == c`). Une règle dite « ouverte sans utilisateur » peut être fermée par les données, et une règle toujours vraie à cause d'un autre lien n'est pas reconnue.
14. La validité d'une adresse `Email` : seule la longueur (3 à 254) et la présence d'un `@` sont contrôlées.
15. Les canaux cachés : temps de réponse, compteurs, courses entre transactions.
16. Tout ce qui est changé à la main dans la base après l'installation, et toute migration d'une base existante.
17. Le module n'a été chargé dans aucun moteur par ce compilateur. Le banc d'essai (`hote\banc`) et l'hôte minimal (`hote\`) chargent les modules des exemples de `exemples\wasm` dans Endive 1.3.1, appellent leurs routes et comparent les résultats ; un module produit depuis un autre source n'a été essayé dans aucun moteur.
18. Le serveur local de l'hôte n'écoute que sur `127.0.0.1`, sans chiffrement ; il limite les essais de connexion et, pour chaque utilisateur, les créations et les suppressions, comptées ensemble, et à part les lectures, pas les autres requêtes. Seul un programme qui charge le module peut appeler ses fonctions, avec des nombres et des zones de sa mémoire ; l'hôte minimal pose un temps maximal à chaque appel, la limite n'est pas dans le module.
19. `manifeste.txt` n'est pas signé : l'hôte y vérifie l'empreinte du module, ce qui arrête un module changé seul, mais pas un module et un manifeste changés ensemble. L'empreinte du manifeste, en tête de ce rapport, est à comparer par qui installe le module.
20. Un motif de refus dit la sorte d'entrée refusée, pas le paramètre ; un arrêt sans motif ne dit pas lequel des contrôles l'a causé (le banc d'essai le retrouve en suivant les instructions exécutées).
21. Les contrôles émis supposent un moteur conforme à la norme WebAssembly, et un hôte qui donne chaque `i32` sous sa forme canonique (entre -2147483648 et 2147483647) : Endive 1.3.1 ne la contrôle pas, et un `Bool` reçu sous une autre forme peut passer le sas (constaté sur le banc d'essai). Un bogue du moteur, ou de l'hôte, n'est pas vu par le compilateur.
22. L'hôte ne doit pas croire un module sur parole : avant de se servir d'un texte rendu, il doit vérifier que sa zone est dans la mémoire, et qu'il est de l'UTF-8 bien formé sans NUL (le banc d'essai le fait, et refuse un module écrit à la main qui rend une zone hors de la mémoire).
23. L'utilisateur qu'une route `connected` voit est celui de la session du badge ; dans les bancs d'essai de l'hôte (`hote\base`), une identité d'essai. Hors de ces bancs, l'hôte n'appelle aucune route qui supprime par un corps JSON, et il ne sert une création, une suppression par chemin ou une lecture page par page qu'en HTTP, sous une session.
24. Les lignes rendues sont celles que PostgreSQL laisse voir au rôle de connexion, sous les politiques du schéma, avec `app.user_id` posé par l'hôte : c'est l'hôte qui vérifie au démarrage que ce rôle ne contourne pas la RLS (ni superutilisateur, ni `BYPASSRLS`, ni propriétaire), pas le compilateur. Les essais de l'étape 4 le comparent sur PostgreSQL 18.7 seulement.
25. Les lignes sont rendues dans l'ordre de leur clé (`ORDER BY` la colonne `Id`) ; au-delà de 100 lignes lisibles, l'appel est refusé par l'hôte, rien n'est tronqué (plafond provisoire, en attendant les limites du gardien).
26. Une liste servie page par page n'est pas un instantané : chaque page est lue à part, telle qu'est la base à ce moment. Une ligne créée ou devenue lisible entre deux pages n'y est que si sa clé, tirée au hasard, suit le curseur ; une ligne supprimée ou devenue illisible n'y est plus. Une ligne présente et lisible du début à la fin y est une fois exactement.
27. Une écriture ne passe que par la règle de sa table, appliquée par PostgreSQL : `WITH CHECK` de la politique INSERT pour une création, `USING` de la politique DELETE pour une suppression. Le compilateur ne sait pas si la règle est juste ; l'hôte ne relit pas la ligne écrite (pas de `RETURNING`, qui la lirait sous la règle de lecture). Les essais de l'étape 6 le comparent sur PostgreSQL 18.7 seulement.
28. Une création qui désigne une autre ligne (`Ref`) passe par la contrainte de référence, hors des règles : son échec ou son succès dit si la ligne désignée existe, même illisible ; et la ligne désignée ne peut plus être supprimée (`ON DELETE RESTRICT`).
29. Une écriture dont la validation (`COMMIT`) reste sans réponse a une issue inconnue : l'hôte la compte comme un échec et ne la rejoue jamais (provisoire) ; il n'y a pas de clé d'idempotence.
30. Modifier une ligne n'est pas encore possible ; la table `User`, et une table qui a un champ `Email` ou `Secret`, ne se remplissent pas encore par une route.
31. Les pages, les dépendances et le gardien ne sont pas encore pris en charge. Les routes ne le sont qu'en partie : un calcul sur des entiers, des `Bool` et des textes reçus, la lecture de toutes les lignes d'une table, la création ou la suppression d'une ligne, sans modification d'une ligne ; de celles qui touchent la base, le serveur ne sert que les créations, les suppressions par chemin et les lectures page par page, sans filtre, sans autre tri que la clé, sans une ligne seule.

## Base de confiance

Ce sur quoi on s'appuie sans l'avoir écrit ni vérifié :

- le JDK (Java 17) qui exécute le compilateur, et la machine qui compile ;
- le compilateur lui-même : ses tests cherchent à le casser, ils ne prouvent pas qu'il est juste ;
- PostgreSQL : la sécurité par lignes, les droits par colonne, les rôles, `current_setting`, `gen_random_uuid` (version 13 ou plus) ;
- l'administrateur de la base : il lit tout, `Secret` compris, et lui seul change les champs d'autorité ;
- le moteur WebAssembly qui valide, charge et exécute `module.wasm` : sur le banc d'essai et dans l'hôte minimal, Endive 1.3.1 (deux jar de Maven Central, en Java), avec le même JDK ; un autre moteur n'a pas été essayé ;
- le pilote JDBC de PostgreSQL par lequel l'hôte minimal lit la base (pgjdbc 42.7.15, un jar de Maven Central) ;
- l'application et son hébergement : la connexion à la base, la pose de `app.user_id`, les sauvegardes.
