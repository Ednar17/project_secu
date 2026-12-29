# Rapport de sécurité du schéma

Produit par le compilateur du langage, version `etape-1`, à partir de `notes.lg`.

Ce rapport liste ce que le compilateur a contrôlé et ce qu'il n'a pas contrôlé. Il ne dit pas que les règles sont justes : c'est à un humain de les relire, ci-dessous.

- Empreinte SHA-256 du fichier source (ses octets, tels quels) : `a6e10b82a0e8b85df2b0ac7900b400fff2928b87205a1edd38e70ca3ea70613e`
- Empreinte SHA-256 de `schema.sql` : `69f94570c9e52884d1a1f54ca81c52886d4b65c18dc7c20ae63fe55c12b7038c`
- Tables : 3
- Règles d'accès : 10, traduites en 13 politiques SQL
- Index pour ces règles : 2
- Champs `Secret` : 1 ; champs `personal` : 1 ; champs d'autorité : 0
- Routes : 0
- Avertissements : 1

## Conditions de déploiement

Les règles ci-dessous ne valent que si ces conditions sont tenues. Le compilateur ne peut pas les vérifier.

1. L'application ne doit JAMAIS se connecter en superutilisateur ni en propriétaire des tables (sinon les règles ne s'appliquent pas). Elle se connecte avec un rôle ordinaire, membre du rôle `app`, sans `BYPASSRLS`. Ce rôle ne reçoit que des droits par colonne (voir chaque table), et DELETE sur les tables. Le rôle de connexion ne doit rien recevoir d'autre que cette appartenance : ni droit sur ces tables, ni rôle prédéfini (`pg_read_all_data`, `pg_write_all_data`), ni propriété de la base ou du schéma `public`, ni `CREATE` sur ce schéma, ni `SUPERUSER`, ni `BYPASSRLS`. L'installation échoue si un membre du rôle a l'un d'eux ; ce contrôle est fait à l'installation seulement, il est à relancer après chaque changement de rôles (requêtes 4 et 5 plus bas).
2. L'application pose elle-même l'utilisateur vérifié, DANS une transaction, par `SET LOCAL` : `set_config('app.user_id', ..., true)` (le `true` final vaut `LOCAL`). Un `SET` sans `LOCAL` garde l'identité pour toute la session, donc pour la requête suivante d'un autre utilisateur sur la même connexion. Sans cette variable, chaque comparaison avec `me` répond non ; une règle qui a d'autres conditions peut rester ouverte (sa classe le dit ci-dessous). Qui peut exécuter du SQL libre peut changer cette variable.
3. `schema.sql` s'installe par `psql -v ON_ERROR_STOP=1 -f schema.sql`, en une seule transaction, dans une base qui ne contient pas ces tables. Sans `ON_ERROR_STOP`, psql rend 0 même après des erreurs : la transaction unique fait que rien ne s'installe, mais le code de retour ment. Il suppose PostgreSQL 13 ou plus et le schéma `public`. Tout droit déjà en place sur ces tables à leur création (droits par défaut de la base, pour PUBLIC ou pour n'importe quel rôle) est retiré, et chaque retrait est dit (NOTICE). Un bloc final fait échouer l'installation si un rôle autre que le propriétaire et le rôle applicatif garde un droit sur une table ou une colonne, si un droit porte une `GRANT OPTION`, si un rôle non superutilisateur peut agir avec un droit que le rôle applicatif n'a pas (`TRUNCATE`, `REFERENCES`, `TRIGGER` compris, directement, par un rôle intermédiaire ou par un rôle prédéfini comme `pg_read_all_data`), si le rôle peut lire une colonne `Secret` ou écrire un champ d'autorité, et, relu en dernier (un déclencheur d'événement de la base peut agir pendant l'installation), si une table n'a plus `ENABLE` et `FORCE ROW LEVEL SECURITY`, n'appartient plus à celui qui installe, porte un déclencheur ou une règle de réécriture, ou si ses politiques ne sont pas exactement celles du schéma (nom, commande, rôle). Le texte des conditions des politiques n'est pas relu : un déclencheur d'événement actif est signalé par un `WARNING`. Elle échoue aussi si PUBLIC peut créer des objets dans `public` (le défaut des versions 13 et 14) : `REVOKE CREATE ON SCHEMA public FROM PUBLIC;` avant d'installer.
4. Le rôle `app` appartient au serveur entier, pas à une base. Le schéma le crée s'il manque. S'il existe déjà, l'installation échoue quand il a `LOGIN`, `SUPERUSER`, `BYPASSRLS`, `CREATEROLE`, `CREATEDB` ou `REPLICATION`, ou quand il est membre d'un autre rôle. Elle échoue aussi quand lui ou l'un de ses membres, directs ou non, est propriétaire de la base ou du schéma `public`, peut créer des objets dans ce schéma, ou est membre du rôle qui installe, et quand un de ses membres a `SUPERUSER` ou `BYPASSRLS`. Un mot de passe resté sur l'un de ces rôles sans `LOGIN` est signalé (WARNING). Sinon il est réutilisé, et deux applications installées avec le même nom de rôle le partagent. L'option `--role <nom>` du compilateur donne un rôle à chaque application.
5. Le rôle `app` ne lit jamais une colonne `Secret` : `SELECT *` et `RETURNING *` échouent sur une table qui en porte une. L'application nomme ses colonnes ; la vérification d'un secret passera par une fonction de l'hôte, étape suivante.
6. Le schéma généré n'a été exécuté sur aucun PostgreSQL par ce compilateur. Tant que ce n'est pas fait, rien n'est prouvé.

## Table `User`

| Champ | Type écrit | Marques |
|---|---|---|
| `id` | `Id` | clé |
| `email` | `Email` | personal |
| `password` | `Secret<Password>` | Secret |

Droits du rôle `app`, colonne par colonne (une règle choisit des lignes ; ce sont ces droits qui choisissent les colonnes) :

- lire (SELECT) : `id`, `email`
- remplir à la création (INSERT) : `id`, `email`, `password`
- modifier (UPDATE) : `email`, `password`

### `User` : lire (`access read`)

Règle finale : `id == me`

- Classe de la règle finale : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

Règle de la ligne 17 (dans la table) : `id == me`

- En clair : le champ `id` de cette ligne est égal à l'utilisateur connecté.
- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

```sql
CREATE POLICY "read$1" ON "public"."User" FOR SELECT TO "app" USING (("User"."id" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid));
```

### `User` : écrire (créer et modifier) (`access write`)

Règle finale : `id == me`

- Classe de la règle finale : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

- Modifier une ligne exige aussi de pouvoir la lire : la condition `USING` de la politique UPDATE est (règle de lecture finale de `User`) ET (cette règle). Créer une ligne (INSERT) ne l'exige pas.

Règle de la ligne 18 (dans la table) : `id == me`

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

Règle de la ligne 19 (dans la table) : `never`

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

Règle de la ligne 30 (dans la table) : `public or author == me`

- En clair : le champ `public` de cette ligne est vrai OU le champ `author` de cette ligne est égal à l'utilisateur connecté.
- Classe : ouverte sans utilisateur : elle peut dire oui à quelqu'un qui n'est pas connecté (il existe un cas où elle est vraie alors que toutes ses conditions sur `me` sont fausses).

```sql
CREATE POLICY "read$1" ON "public"."Note" FOR SELECT TO "app" USING (("Note"."public" OR ("Note"."author" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
```

Règle de la ligne 52 (dans un bloc `extend`) : `exists Share(note == this, with == me)`

- En clair : il existe une ligne de `Share` où le champ `note` de `Share` est égal à cette ligne et où le champ `with` de `Share` est égal à l'utilisateur connecté.
- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

```sql
CREATE POLICY "read$2" ON "public"."Note" FOR SELECT TO "app" USING (EXISTS (SELECT 1 FROM "public"."Share" AS "e$1" WHERE ("e$1"."note" = "Note"."id") AND ("e$1"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OFFSET 0));
```

### `Note` : écrire (créer et modifier) (`access write`)

Règle finale : `author == me`

- Classe de la règle finale : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

- Modifier une ligne exige aussi de pouvoir la lire : la condition `USING` de la politique UPDATE est (règle de lecture finale de `Note`) ET (cette règle). Créer une ligne (INSERT) ne l'exige pas.

Règle de la ligne 31 (dans la table) : `author == me`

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

Règle de la ligne 32 (dans la table) : `author == me`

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

Règle de la ligne 44 (dans la table) : `with == me or owner == me`

- En clair : le champ `with` de cette ligne est égal à l'utilisateur connecté OU le champ `owner` de cette ligne est égal à l'utilisateur connecté.
- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

```sql
CREATE POLICY "read$1" ON "public"."Share" FOR SELECT TO "app" USING ((("Share"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OR ("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
```

### `Share` : écrire (créer et modifier) (`access write`)

Règle finale : `owner == me and note.author == me`

- Classe de la règle finale : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

- Modifier une ligne exige aussi de pouvoir la lire : la condition `USING` de la politique UPDATE est (règle de lecture finale de `Share`) ET (cette règle). Créer une ligne (INSERT) ne l'exige pas.

Règle de la ligne 46 (dans la table) : `owner == me and note.author == me`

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

Règle de la ligne 47 (dans la table) : `owner == me`

- En clair : le champ `owner` de cette ligne est égal à l'utilisateur connecté.
- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté (dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse).

```sql
CREATE POLICY "delete$1" ON "public"."Share" FOR DELETE TO "app" USING ((((("Share"."with" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid) OR ("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)))) AND (("Share"."owner" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid)));
```

## Champs d'autorité

Un champ de `User` lu par une règle d'accès donne un droit à qui le possède. Si chacun pouvait le modifier sur sa propre ligne, chacun pourrait se donner ce droit. Le rôle `app` ne reçoit donc ni INSERT ni UPDATE sur ces colonnes, et elles valent `false` par défaut : **seul un administrateur de la base peut les changer.**

Aucun champ d'autorité dans ce source.

## Champs `Secret` et données personnelles

**Les règles filtrent des lignes, pas des colonnes.** Ce sont les droits par colonne qui cachent une colonne : le rôle `app` ne reçoit jamais SELECT sur une colonne `Secret` (`SELECT *` et `RETURNING *` échouent donc sur ces tables : l'application nomme ses colonnes). Un champ `personal`, lui, reste lisible par quiconque passe une règle de lecture de sa table. À cette étape rien n'est haché : un `Secret` est stocké tel que l'application l'envoie, et l'administrateur de la base le lit.

- `User`.`email` (personal) : lisible par quiconque passe une règle de lecture de `User` (ligne 17).
- `User`.`password` (Secret) : illisible pour le rôle applicatif (pas de droit SELECT sur la colonne).

## Références entre tables

Une contrainte de référence ne passe pas par les règles : insérer une référence vers une ligne réussit ou échoue selon que cette ligne existe, même si on n'a pas le droit de la lire. Chaque référence ci-dessous révèle donc l'existence d'une ligne. Supprimer une ligne encore référencée échoue (`ON DELETE RESTRICT`) : celui qui crée une ligne qui en désigne une autre empêche de supprimer cette autre, même si son propriétaire ne voit pas la ligne qui le bloque.

- `Note`.`author` vers `User` : révèle l'existence d'une ligne de `User` ; tant qu'une ligne de `Note` la désigne, cette ligne de `User` ne peut pas être supprimée.
- `Share`.`note` vers `Note` : révèle l'existence d'une ligne de `Note` ; tant qu'une ligne de `Share` la désigne, cette ligne de `Note` ne peut pas être supprimée.
- `Share`.`owner` vers `User` : révèle l'existence d'une ligne de `User` ; tant qu'une ligne de `Share` la désigne, cette ligne de `User` ne peut pas être supprimée.
- `Share`.`with` vers `User` : révèle l'existence d'une ligne de `User` ; tant qu'une ligne de `Share` la désigne, cette ligne de `User` ne peut pas être supprimée.

## Avertissements

Tous les avertissements sont listés (ils ne sont pas plafonnés).

- S002, ligne 30 : La règle `access read` de la table `Note` peut dire oui sans utilisateur connecté : une partie de la condition ne dépend pas de `me`. Vérifie que c'est voulu.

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
6. `Secret` ne hache rien à cette étape, et rien n'est authentifié. Les bornes d'un `Secret<Text<a..b>>` portent sur la valeur avant hachage et ne sont pas contrôlées par la base. Aucune route ne touche la base, et il n'y a ni session, ni limite de débit.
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
17. Les pages, les dépendances, le gardien et le badge ne sont pas encore pris en charge. Les routes ne le sont qu'en partie (étape 2 de WebAssembly) : un calcul sur des entiers, des `Bool` et des textes reçus, sans HTTP, sans base, sans utilisateur.

## Base de confiance

Ce sur quoi on s'appuie sans l'avoir écrit ni vérifié :

- le JDK (Java 17) qui exécute le compilateur, et la machine qui compile ;
- le compilateur lui-même : ses tests cherchent à le casser, ils ne prouvent pas qu'il est juste ;
- PostgreSQL : la sécurité par lignes, les droits par colonne, les rôles, `current_setting`, `gen_random_uuid` (version 13 ou plus) ;
- l'administrateur de la base : il lit tout, `Secret` compris, et lui seul change les champs d'autorité ;
- l'application et son hébergement : la connexion à la base, la pose de `app.user_id`, les sauvegardes.
