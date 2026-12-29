# La complexité de chaque chemin chaud

Trois parties : la borne d'une page, l'inventaire, le protocole de charge. Quatre mots, toujours dans ce sens :
**prouvé** (un essai joué tombe si c'est faux), **écrit, à jouer** (l'essai existe, il n'a pas encore été joué contre PostgreSQL),
**lu** (établi en lisant le code, sans essai), **supposé** (tient à un choix de PostgreSQL, d'Endive ou de la JVM que rien ici ne force).

## 1. Le coût d'une page

### Ce qui croîtrait sans précaution

N notes, S partages en tout, R partages que J'AI reçus, D partages d'une MÊME note avec moi. D'autres que moi choisissent R et D.

1. La politique `EXISTS (... "note" = "Note"."id" AND "with" = moi)` laisse deux plans à PostgreSQL : chercher la ligne à chaque note, ou
   lire d'avance les R partages dans une table de hachage (« hashed SubPlan »). Il prend le second quand il le croit moins cher : O(R) par
   page. Mesuré : 200 000 partages reçus, 430 à 685 ms, 4 028 blocs.
2. Le bras `SELECT DISTINCT "note" ... LIMIT 21` lit tous les doublons avant la 21e note différente : O(D). Rien n'interdit de partager
   cent mille fois la même note avec quelqu'un.
3. Si la règle de lecture de `Share` cachait à `me` des partages qui le désignent, la base les lirait et les jetterait un à un : O(R) encore.

### Ce qui est fait

1. Chaque `EXISTS` d'une politique finit par `OFFSET 0`. PostgreSQL ne simplifie pas une telle sous-requête (`simplify_EXISTS_query` rend
   faux, et le plan haché n'est construit que si elle rend vrai : `subselect.c`, branche REL_18_STABLE). Aucune ligne n'est retirée.
2. Le bras d'un `exists` va d'une clé à la suivante (`WITH RECURSIVE`, une colonne compte les pas) : une recherche par note différente.
   Elle compare des lignes, `("with", "note") > (me, k)`, pour que seul l'index `(with, note)` serve l'ordre : sinon PostgreSQL peut prendre l'index de la
   référence `note` et jeter un à un les partages des autres (vu par CX02 : 20 396 blocs au lieu de 50).
3. S016 refuse un `exists` dont la table ne montre pas à `me` toutes les lignes parcourues : il faut dans sa règle un cas dont chaque
   condition est déjà dans l'`exists` (`access read when with == me`), ou `always`, ou `connected`.

### La borne

L = 21 lignes demandées, B bras (8 au plus), dont E passent par un `exists`. Recherches dans un index, par page, au plus :

    (B - E) + 2 x E x L + B x L x E

soit 107 pour les notes (B = 3, E = 1) et 1 680 au pire permis (B = E = 8 : 336 + 1 344). Ni N, ni S, ni R, ni D n'y entrent. Une recherche descend un index :
O(log N) ou O(log S) blocs, puis une ligne. Le rapport de sécurité écrit ce nombre pour chaque table.

| Ce qui compte | Avant | Après | Sait-on ? |
|---|---|---|---|
| Lignes cachées, N | O(log N) | O(log N) | prouvé (LP14) |
| Partages reçus, R | O(R) au choix de PostgreSQL | O(log S) | la forme est prouvée (`testLeCoutDUnePageNeSuitPasLesPartages`) ; le plan, joué (CX01) |
| Doublons, D | O(D) | O(log S) | de même ; CX02 |
| Allers-retours avec la base | 8 | 8 | lu : ouvrir, entrer, contrôler, poser, la page, le temps, contrôler, annuler |

Ce que la borne ne compte pas : les lignes mortes qu'un nettoyage (VACUUM) n'a pas encore retirées ; ce que la règle de `Share` cherche
elle-même, si elle a un `exists` ou un chemin, à chaque partage lu (borné par sa propre règle seulement si ses lignes sont visibles : supposé) ;
des index absents (au-delà de 1 000, ou une base installée avant) ; et PostgreSQL reste libre de parcourir une TOUTE PETITE table.

## 2. L'inventaire

| Chemin | Borne | Prouvé ou supposé |
|---|---|---|
| Compiler : lire, analyser | O(octets du source), 1 Mio au plus ; profondeur 64 | prouvé pour les plafonds (`testFichierEnormeRefuse`, `testUnMegaoctetDeChaqueConstruction`) ; que ce soit linéaire : lu |
| Compiler : prouver les règles (T015, S011, S013) | 1 000 000 de pas, comptés, puis B008 | prouvé (`testLaLimiteEstExacteEtLeCompteNeChangePas`, `testLeCompilateurRefuseDesQueLeCompteDepasse`) |
| Compiler : S016 et les index | O(cas de la règle x cas de la règle de T), chaque cas différent une fois ; 16 conditions différentes au plus par opération | lu ; hors du budget de preuve |
| Compiler : écrire les sorties | O(taille des sorties), 20 Mio au plus ; le rapport est linéaire | prouvé (`testLesSortiesSontBorneesAVingtMegaoctets`, `testLeRapportEstLineaire`) |
| Vérifier le module | O(octets) : une lecture, puis un parcours en profondeur du graphe des appels, O(fonctions + appels) ; 4 Mio, 4 096 fonctions, une fois au démarrage | plafonds prouvés (essais C et F de `hote.ps1`) ; linéaire : lu ; ce qu'Endive en refait : supposé |
| Un appel dans le bac à sable | le module n'a ni récursion ni mémoire qui grandit ; le temps est coupé (2 s), pas les instructions comptées | coupure prouvée (F03, F04) ; qu'un module du compilateur soit linéaire en ses textes et ses lignes : lu |
| Une instance par appel | O(pages de mémoire du module), 256 pages au plus, remises à zéro | plafond prouvé (F67) ; le coût : mesuré |
| Lire une page, dans la base | partie 1 | partie 1 |
| Lire une page, dans l'hôte | O(octets de la page) : 20 lignes, 65 536 octets de textes ou une ligne ; le JSON écrit deux fois et comparé | plafonds prouvés (`testLaBorneDesTextesDUnePage`, essais PG) ; linéaire : lu |
| Contrôler la base à chaque appel | O(tables + politiques du SCHÉMA, et leur texte), DEUX fois par appel, quel que soit le nombre de lignes | lu ; aucun essai ne le borne. C'est la plus grosse part fixe d'un appel sur un grand schéma : à mesurer |
| Garder un plan | un plan choisi quand la table était minuscule la parcourrait : refait à chaque page, à chaque écriture, à chaque recherche d'une adresse et à chaque requête de l'état | joué (CT03 ; `couts.md`) |
| Droits d'une ligne | par ligne, une recherche par `exists`, une par référence d'un chemin (8 segments au plus) ; arrêt au premier cas vrai | pour une table paginée, partie 1 ; pour une autre règle, supposé : un `exists` sans index possible (texte seul) parcourt sa table |
| Créer une ligne | par index O(log), par référence une recherche, la règle `write` une fois | joué (CH05) |
| Supprimer une ligne | une recherche par la clé, la règle une fois, et par référence VERS la table, une recherche des lignes filles | joué (CX03, CH06) |
| Trouver une session | O(1) | lu |
| Ouvrir une session, purger | O(sessions ouvertes), sous un verrou, plafonné par leur nombre en tout | lu |

Deux points restent ouverts : le contrôle refait deux fois par appel (le réduire toucherait à une garantie des lectures), et le parcours
des sessions à l'ouverture (il disparaît si elles passent dans la base).

## 3. Le protocole de charge

Base jetable démarrée, machine au repos, après `construire.ps1` et une passe verte :

    powershell -NoProfile -File hote\base\mesures.ps1 -Charge

`Charge.java` remplit une base à elle : 1 000 000 de notes d'un seul auteur, environ 1,3 million de partages, 211 comptes. Résultats plus bas. Les
seuils, écrits avant tout chiffre :

| Nom | Scénario | Seuil |
|---|---|---|
| CH01 | une page (la première, une au milieu) avec 100, 10 000 et 200 000 partages reçus | 107 recherches, 600 blocs, ni parcours entier ni plan haché |
| CH02 | les mêmes, le plus cher contre le moins cher | 2 fois les blocs au plus |
| CH03 | une même note partagée 100 000 fois avec le même lecteur | comme CH01 |
| CH04 | un compte qui ne voit rien d'un million de notes | 40 blocs |
| CH05 | créer une note et la partager | 0 parcours entier de `Note` ou de `Share` |
| CH06 | retirer le partage et supprimer la note | 0 parcours entier |
| CH07 | la médiane d'une page par HTTP, 200 000 partages reçus contre 100 | 3 fois au plus |
| CH08 | le 95e centile de la victime | 500 ms (le quart du temps d'un appel) |
| CH09 | 1 000 pages de 100 comptes, à un puis huit clients | 1,5 fois le débit au moins (2,1 mesuré) |

CH01 à CH06 comptent : un dépassement est un défaut. CH07 à CH09 sont des temps d'une seule machine : un dépassement se rejoue une fois, à vide, avant
de conclure. Un seuil ne se change pas après avoir vu un chiffre ; s'il est faux, on l'écrit, avec la raison.

### Plusieurs serveurs sur une base (CH10 à CH16)

    powershell -NoProfile -File hote\base\mesures.ps1 -Serveurs

`ChargeServeurs.java` lance trois processus de la ligne de commande de `Serveur`, sur le module d'Unisson et la base jetable (47 places pour
eux et pour tout autre rôle). Chaque client tient le registre des réponses reçues : une création rendue 200 existe, une suppression rendue 200 n'existe plus, un
503 n'a rien fait. Après chaque scénario, la base est comparée au registre, ligne par ligne. Les seuils, écrits avant tout chiffre :

| Nom | Scénario | Seuil |
|---|---|---|
| CH10 | trois serveurs, 24 clients, 6 000 requêtes : 35 % les critiques d'une œuvre, 35 % les siennes, 20 % une création, 10 % une suppression, chacune à un serveur tiré au sort | 200 ou 503 seulement ; 1 % de 503 au plus ; toute page montre ses propres écritures, faites par un autre serveur ; aucune critique perdue ni en trop ; 9 s au plus |
| CH11 | la même critique demandée aux trois serveurs au même instant, 54 fois | un 200 et deux 403, une seule ligne |
| CH12 | 100 créations d'un compte, sur les trois serveurs | 60 admises, 40 refusées (429) |
| CH13 | toutes les places restantes de la base prises par d'autres ; 2 000 requêtes du même mélange ; un quatrième serveur | 200 et 503 seulement, des deux ; 9 s au plus ; rien de perdu ni en trop ; les trois vivent ; le quatrième refuse de démarrer et dit 53300 |
| CH13b | les places rendues | 240 requêtes de suite, à 24 clients, sans un refus, avant 15 s et sans redémarrer ; ensuite comme CH10 |
| CH14 | un serveur tué au tiers de 3 000 requêtes, puis un neuf à sa place | les deux autres comme CH10 ; rien de perdu ni en trop ; les mêmes sessions partout |
| CH15 | le mélange sur un serveur, 8 clients | aucun : une mesure |
| CH16 | 24 inscriptions, en tournant sur les trois serveurs | 20 admises, 20 comptes |

### Résultats

Un PC de 8 processeurs, partagé avec d'autres travaux ; Java 25 ; base jetable (`fsync` à `off`) ; clients, serveurs et base sur la même machine.

- **CH01 à CH06, tenus** : 65 recherches et de 258 à 261 blocs par page, de 100 à 200 000 partages reçus ; 9 blocs pour qui ne voit rien ; aucun parcours entier.
- **CH07 à CH09, tenus**, pendant que d'autres suites tournaient (les temps sont donc pessimistes) : médianes de 35 ms (100 partages) et 21 ms (200 000), 95e centile de 44 ms ; 11 pages par
  seconde à un client, 41 à huit.
- **CH10** : 5 937 requêtes, toutes 200, 407 par seconde ; médiane 53 ms, 95e centile 119 ms, 99e 163 ms, pire 283 ms ; 33 connexions à la base ; rien de perdu ni en trop.
- **CH11, CH12, CH16** : 54 sur 54 ; 60 admises et 40 refusées ; 20 inscriptions et 4 refusées.
- **CH13** : 1 673 réponses 200 et 323 refus 503, le pire en 1,1 s ; rien de perdu ni en trop. **CH13b** : tout sert de nouveau après 5,7 s, soit la pause de 5 s après une panne.
- **CH14** : 670 requêtes sans réponse (vers le serveur tué), 2 319 réponses 200, 5 refus 503 ; rien de perdu ni en trop. Des 203 écritures sans réponse, 55 étaient faites : un client coupé ne le sait pas.
- **CH15** : un serveur, 8 clients : 337 par seconde, médiane 21 ms. Trois serveurs ne vont pas trois fois plus vite ici : tout partage les mêmes 8 processeurs.

Ce que cela ne prouve pas : plusieurs machines (réseau, horloges), une base sur un vrai disque, une charge de plus d'une minute, des milliers de clients, une base qui tombe pendant la charge, ni la mémoire
d'un serveur sur des jours.
