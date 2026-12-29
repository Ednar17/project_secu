# Ce que coûte chaque route

En blocs de 8 Kio lus par la base (du cache ou du disque : le compte est le même). Un chiffre d'une seule machine, PostgreSQL 18.7, mais un compte de blocs ne
dépend pas de la vitesse du PC. Rejouer : `hote\base\base.ps1` (essais CT01 à CT05, CX01 à CX06). La borne de chaque ligne fait tomber l'essai si elle est
passée ; une route neuve sans mesure le fait tomber aussi.

- **Requête** : la requête de la route seule, à 25 000 puis à 50 000 critiques (et 2 500 puis 5 000 comptes, profils, œuvres), textes longs et clés
  étrangères compris. « dont plan » : ce que la base lit pour choisir l'index.
- **HTTP** : la requête HTTP entière à 50 000, avec la session, les compteurs et le cookie, 5 000 sessions ouvertes.
- **Plan** : l'index dont le plan se sert. Aucun de ces plans ne parcourt de table, ne trie, ni ne jette de ligne.

## Unisson (`exemples\unisson\critiques.lg`)

| Route | 25 000 | 50 000 | dont plan | HTTP | Plan |
|---|---|---|---|---|---|
| `GET /oeuvres`, première page | 4 | 4 | 1 | 3 | clé de `Oeuvre` (`pk$3`), 21 lignes |
| la même, au milieu | 4 | 4 | 1 | | le même |
| `GET /critiques`, première page | 27 | 27 | 4 | 23 | clé de `Critique` (`pk$4`), 21 lignes |
| la même, au milieu | 27 | 27 | 4 | | le même |
| `GET /profils`, première page | 27 | 27 | 4 | 23 | clé de `Profil` (`pk$2`), 21 lignes |
| la même, au milieu | 27 | 27 | 4 | | le même |
| `GET /oeuvres/:oeuvre/critiques`, 1 000 critiques, première page | 43 | 43 | 19 | 39 | index `(oeuvre, id)` (`ix$1`), 21 lignes |
| la même, au milieu | 43 | 43 | 19 | | le même |
| `GET /moi/critiques`, 1 000 critiques, première page | 43 | 43 | 19 | 39 | index `(auteur, id)` (`ix$2`), 21 lignes |
| la même, au milieu | 43 | 43 | 19 | | le même |
| `GET /comptes/:compte/profil` | 16 | 16 | 13 | 12 | index `(compte, id)` (`ix$3`), 1 ligne |
| `GET /moi/profil` | 16 | 16 | 13 | 31 | le même |
| `POST /critiques` | 34 | 36 | 0 | 61 | insertion : 4 index, 2 clés étrangères |
| `PATCH /critiques/:id` | 10 | 10 | 4 | 38 | clé de `Critique` (`pk$4`), 1 ligne ; aucun index changé |
| `POST /profils` | 25 | 25 | 0 | 46 | insertion : 4 index, 1 clé étrangère |
| `DELETE /critiques/:id` | 8 | 8 | 4 | 30 | clé de `Critique` (`pk$4`), 1 ligne |

`GET /oeuvres` lit peu parce que ses œuvres d'essai, insérées dans l'ordre, se suivent dans les mêmes blocs ; le pire est un bloc par ligne, comme les autres.
« dont plan » est mesuré à part, sur une connexion neuve ; un serveur chaud en a déjà lu une partie, d'où un HTTP parfois plus bas que la requête seule.

## Les routes de l'hôte

| Route | HTTP, 5 000 sessions | Plan |
|---|---|---|
| `GET /badge` | 12 | la session par sa clé, le compteur par la sienne |
| `POST /badge/login` | 30 | l'adresse par son index unique, la session, l'appareil |
| `POST /badge/logout` | 16 | la session par sa clé |
| `POST /badge/signup` | 5 | insertion : la clé et l'adresse unique |
| les fichiers de la page | 0 | gardés en mémoire : lu dans le code, pas mesuré |

## L'exemple à partages (`exemples\base\notes-badge.lg`)

| Route | 20 000 partages | 120 000 partages | Essai |
|---|---|---|---|
| `GET /notes`, 20 000 notes partagées avec moi | 197 | | CX01, au plus 400 |
| `GET /notes`, une note partagée 100 000 fois avec moi | 50 | 58 | CX02 |
| `GET /notes`, 20 000 notes à moi et 20 000 partages reçus | 352 | | CX04, au plus 400 |
| `POST /notes` | 12 | 12 | CX06, au plus 60 |
| `POST /shares` | 27 | 30 | CX06 |
| `DELETE /shares/:id` | 4 | 6 | CX06 |
| `DELETE /notes/:id` | 10 | 11 | CX06, CX03 |

## Avant, après

| Ce qui croissait | Avant | Après | Essai |
|---|---|---|---|
| Première page de `GET /critiques`, table grandie d'un coup de 2 à 25 000 lignes sous un serveur en marche | 1 787 | 23 | CT03 |
| `GET /badge` dans le même cas (2 500 sessions) | 124 | 12 | CT03 |
| `POST /critiques` dans le même cas | 276 | 54 | CT03 |
| `DELETE /critiques/:id` dans le même cas | 226 | 30 | CT03 |
| `PATCH /critiques/:id` dans le même cas, son plan gardé | 1 823 | 38 | CT03 |
| `DELETE /critiques/:id`, de même (il faut quatorze appels d'avance pour le voir) | 1 815 | 30 | CT03 |
| La recherche de l'adresse à la connexion, dans le même cas | 37 | 3 | CT03 |
| Supprimer une note, 100 000 partages (index sur `Share.note`) | un parcours de la table | 1 recherche | CX03 |
| Page d'un partage répété | 20 396 | 58 | CX02 |
| Page d'une œuvre sans index `(oeuvre, id)` | 25 111 | 3 (page vide) | UB15 |

Les sept premières lignes : une base qui n'a pas encore fait son ANALYZE automatique, soit une minute environ sur un site ordinaire, ou le temps d'un chargement du
catalogue. La base refait maintenant ces plans à chaque fois.

## Les pages et les curseurs

- Une page a 20 lignes au plus et 65 536 octets de textes (une ligne au moins). Trente critiques au plus long (20 000 octets chacune) : 3 lignes par page,
  60 929 octets au plus, 135 blocs, aucune perdue (CT04).
- Aucune requête ne choisit la taille : `taille`, `limit`, `offset`, `tri`, un curseur en double, en majuscules, tronqué, trop long ou qui contient du SQL :
  400, aucune ligne, sur les sept lectures (CT05).
- Un curseur bien écrit mais inventé, ou la clé d'une autre table, est admis : il ne fait que situer la page (200, 20 lignes au plus, toutes après lui) et ne
  montre rien que la règle de lecture ne montre déjà. Le signer n'ajouterait rien.

## Ce que ces chiffres ne disent pas

- Le contrôle du catalogue, deux fois par appel : environ 66 blocs par requête du module, qui suivent le nombre de tables et de politiques, pas celui des lignes.
  Indicatif, aucun essai ne le borne.
- Le ménage de l'état partagé, toutes les 60 s, parcourt les sessions et les compteurs. C'est une tâche de fond, pas une route ; elle suit leur nombre.
- Les lignes mortes entre deux nettoyages (VACUUM) : non comptées. La durée non plus : la charge se joue à part (`complexite.md`).
- Au-delà de 50 000 critiques, rien n'est mesuré : un index gagne un étage, donc un bloc par recherche, quand la table est multipliée par cent environ.
