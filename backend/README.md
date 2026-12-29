# Le langage et son serveur

Un petit langage pour écrire le backend d'un site. Un fichier `.lg` décrit les tables, les types, les règles d'accès et
les routes. Le compilateur le vérifie, puis écrit :

- `schema.sql` : le schéma PostgreSQL, avec les règles d'accès posées dans la base, ligne par ligne ;
- `module.wasm` : le code des routes, en WebAssembly, et `module.wat`, son listing lisible ;
- `manifeste.txt` : ce que le module a le droit de demander, et l'empreinte de chaque fichier ;
- `rapport-securite.md` : une page en français qui dit ce que le programme laisse faire, à relire par un humain.

Le serveur (`hote\Serveur.java`) charge le module et le manifeste, puis sert les routes en HTTP. Le tout est en Java 17,
sans bibliothèque pour le compilateur, avec deux pour le serveur : le moteur WebAssembly Endive et le pilote JDBC de
PostgreSQL.

## Un exemple

```
type Title = Text<1..200>

table User {
  id: Id
  email: Email personal
  password: Secret<Text<15..200>>
  access read when id == me
  access write when id == me
  access delete when never
}

table Note {
  id: Id
  author: Ref<User>
  title: Title
  public: Bool
  access read when public or author == me
  access write when author == me
  access delete when author == me
}

route GET /notes connected -> List<Note> {
  return Note.all()
}
```

`Note.all()` ne rend pas toutes les notes : il rend celles que la règle de lecture laisse voir à la personne connectée. La
règle est écrite une fois, dans la table, et la base l'applique à chaque requête.

Ce que le compilateur exige :

- chaque table dit qui lit, qui écrit et qui supprime ; une règle qui manque est une erreur ;
- un texte a toujours une taille maximale ;
- un champ `Secret` ne sort jamais dans une réponse ;
- une route qui écrit demande un utilisateur connecté ;
- aucune requête SQL ne s'écrit à la main : le compilateur écrit chacune d'elles, et l'hôte lie les valeurs à part.

D'autres programmes sont dans `exemples\`. Ceux de `exemples\refuses\` sont refusés exprès : la première ligne de chacun
donne le code d'erreur attendu. `exemples\unisson\critiques.lg` est le backend du site de ce dépôt.

## Construire et tester

Il faut Windows et PowerShell 5.1 (les scripts), et un JDK 17 ou plus récent.

```
powershell -NoProfile -File construire.ps1
powershell -NoProfile -File tester.ps1
```

`construire.ps1` compile tout dans `out\`. `tester.ps1` lance les tests du compilateur, sans base ni réseau.

Compiler l'exemple :

```
java -cp out langage.Main compiler exemples\notes.lg --sortie out\notes
```

`--http` ajoute au module ce qu'il faut pour servir ses routes.

## Les suites qui demandent des outils

Rien ne se télécharge tout seul. Les scripts cherchent ces outils dans un dossier `outils` à la racine du dépôt (git
l'ignore) :

| Outil | Version | Dossier |
| --- | --- | --- |
| JDK (Temurin), facultatif : sinon le Java du `PATH` | 25.0.5.1+2 | `outils\java25\jdk-25.0.5.1+2` |
| Endive, le moteur WebAssembly (`runtime` et `wasm`) | 1.3.1 | `outils\endive-1.3.1` |
| pgjdbc, le pilote PostgreSQL | 42.7.15 | `outils\pgjdbc-42.7.15` |
| PostgreSQL, l'archive décompressée | 18.7 | `outils\postgresql-18.7\pgsql` |

| Commande | Ce qu'elle joue | Ce qu'elle demande |
| --- | --- | --- |
| `tester.ps1 -AvecBanc` | les tests, puis les modules dans Endive, l'hôte, et l'accord des deux | Endive |
| `hote\http\http.ps1` | le serveur HTTP, sans base | Endive, pgjdbc |
| `base-jetable\creer.ps1` | crée une fois la base des essais, sur `127.0.0.1` | PostgreSQL |
| `hote\base\base.ps1` | les règles d'accès, les comptes, les écritures et le site sur une vraie base | tout, la base démarrée |
| `hote\base\mesures.ps1 -Serveurs` | la charge à plusieurs serveurs sur une seule base | tout, la base démarrée |
| `passe.ps1` | tout sauf les mesures ; démarre et arrête la base elle-même | tout, 2 048 Mo de mémoire libre |

La base jetable demande un mot de passe (SCRAM) à chaque connexion. `creer.ps1` le tire au hasard et le range dans
`outils\postgresql-18.7\mot-de-passe.pgpass`, que seul le compte qui lance le script peut lire ; il n'est jamais affiché, et
les scripts le trouvent là. Pour s'y connecter à la main : donner ce chemin à la variable `PGPASSFILE`, puis lancer `psql`. Une
base sans ce fichier est refusée : l'arrêter, renommer son dossier `donnees`, puis relancer `creer.ps1`. Jamais de vraies
données dedans.

## Les routes des comptes

Pour un module avec un bloc `badge`, l'hôte sert lui-même `POST /badge/login`, `POST /badge/logout` et `GET /badge`, qui rend le
jeton à renvoyer dans l'en-tête `Badge-Jeton`. Avec `--inscriptions`, aussi `POST /badge/signup`. La déconnexion n'a pas de
corps : aucun `Content-Length`, ou un seul qui vaut `0`, ce qu'un navigateur envoie ; toute autre annonce est refusée (400).

## Un catalogue derrière la même adresse

Avec `--page <dossier>` et `--catalogue <port>`, l'hôte demande cinq lectures à un serveur de catalogue de la même machine, sur
`127.0.0.1` : `GET /api/etat`, `/api/accueil`, `/api/oeuvres`, `/api/oeuvres/Q…` et `/api/oeuvres/Q…/synthese`. Le navigateur ne
connaît donc qu'une adresse. L'hôte écrit lui-même la demande : aucun en-tête du visiteur, ni cookie ni jeton, n'est transmis. Il
n'accepte en retour que du JSON de 2 Mio au plus. Quatre demandes à la fois, dix secondes au plus ; sinon, 503. Sans l'option,
`/api/` répond 404, comme avant. Le site s'en sert : `site/essais-reels/LISEZMOI.md`.

## Les mots de passe de la base

Pour servir un module avec badge, `Serveur` exige `--secrets-de-la-base <fichier>` ; `Hote compte`, `Hote regles` et
`Hote fermer` aussi. Ce fichier est hors du dossier du module. Il a une ligne par rôle de connexion : le rôle, un espace, son
mot de passe (16 à 200 caractères d'ASCII imprimable, sans espace). La base doit demander SCRAM. Sans ce fichier, le programme
s'arrête avec le code 2, avant toute connexion.

Pour développer seulement, sur une base jetable qui ne demande rien : `--developpement-base-sans-mot-de-passe` à la place du
fichier. Tout programme de la machine peut alors entrer dans la base ; le serveur le dit au démarrage.

Un rôle PostgreSQL vaut pour tout le serveur de base de données : donner à chaque application son `--role`. Un nom qui finit
par `_badge` ou `_etat` est refusé, car l'hôte nomme ainsi ses propres rôles. Si ces rôles existent déjà avec un membre,
l'installation de `schema.sql` échoue. Pour une seconde base de la même application, poser d'abord
`SET langage.roles_avec_membres = 'admis';` dans la session qui installe.

## Plusieurs serveurs sur une seule base

Avec l'option `--plusieurs-serveurs`, plusieurs processus servent la même base. Les sessions, les quotas et les essais de
connexion par compte sont dans la base, donc communs. Les essais : `hote\base\EssaisEtat.java` (deux serveurs) et
`hote\base\ChargeServeurs.java` (trois serveurs, dont un arrêté en pleine charge). Tout a été joué sur une seule machine,
jamais sur plusieurs. Rien ne contrôle que tous les serveurs jouent le même programme. Les chiffres sont dans
`docs\complexite.md`.

## Les motifs de refus d'un module

Quand un module refuse une entrée, il donne un numéro :

- 1, un `Int` hors des bornes de son paramètre ;
- 2, un `Bool` qui ne vaut ni 0 ni 1 ;
- 3, un texte qui n'est pas de l'UTF-8 bien formé ;
- 4, un texte qui contient le caractère NUL ;
- 5, un texte hors des bornes de son paramètre : plus de 4 octets par caractère permis, ou un nombre de caractères hors des bornes ;
- 6, une place demandée à `reserver` qui ne tient pas dans la mémoire qui reste ;
- 7, une requête HTTP mal formée : plus de 8192 octets, une paire vide ou sans `=` ; ou un corps JSON mal formé : plus long que son plafond, ou autre chose qu'un seul objet `{"nom": valeur, ...}` ;
- 8, un paramètre de la requête, ou une clé du corps JSON, que la route n'a pas, son nom comparé octet par octet (une clé écrite avec `\` n'est jamais reconnue) ;
- 9, un paramètre donné deux fois dans la requête ou dans le corps JSON ;
- 10, un paramètre de la route absent de la requête ou du corps JSON ;
- 11, une valeur mal écrite dans la requête : un `Int` hors de la forme `-?(0|[1-9][0-9]*)` (sans `-0`), un `Bool` ni `true` ni `false`, un texte avec un octet hors de `A-Z a-z 0-9 - . _ ~` qui n'est pas écrit `%XX` ; ou dans le corps JSON : un `Int` ou un `Bool` ainsi mal écrit, un texte qui n'est pas une chaîne JSON (un octet de contrôle brut, un échappement inconnu, un `\u` dont les quatre chiffres ne sont pas hexadécimaux, une moitié de paire `\uD800` à `\uDFFF` sans l'autre), une référence qui n'est pas un uuid entre guillemets, en chiffres hexadécimaux ; ou un segment de chemin (`/notes/:id`) qui n'est pas un uuid de 36 octets en minuscules.

## Organisation

- `compilateur\src` : le compilateur ; `compilateur\tests` : ses tests.
- `hote` : l'hôte (`Hote.java`), le serveur (`Serveur.java`), les sessions, les comptes ; `hote\banc`, `hote\accord`,
  `hote\http` et `hote\base` : leurs essais.
- `base-jetable` : les scripts de la base des essais.
- `docs` : ce que coûte une requête (`couts.md`) et la complexité de chaque opération (`complexite.md`).

## Ce qui n'est pas fait

- Le serveur n'écoute que sur `127.0.0.1` et ne fait pas de TLS. Il n'est pas prêt pour Internet.
- Les scripts ne tournent que sous Windows.
- Pas de changement de mot de passe, pas de tri par date dans une lecture, pas de champ facultatif.
- Pas de migration : `schema.sql` s'installe sur une base neuve.
