English version: [README.md](README.md)

# project_secu

Trois projets dans un seul dépôt, écrits sans framework :

- **`backend/`** : un langage pour décrire les données, les règles d'accès et les routes d'un site, son compilateur, et le serveur qui joue le résultat
  sur PostgreSQL. En Java.
- **`front/`** : Nervure, un noyau d'interface pour le navigateur : des signaux, des éléments, des transitions. En JavaScript, sans dépendance.
- **`site/`** : Unisson, un site qui réunit les notes données aux films et aux séries, et montre le calcul de la note commune. En JavaScript, sans dépendance.

C'est un prototype. Il tourne sur l'ordinateur où on le lance, et il n'est pas prêt pour Internet.

Le code, les commentaires et les messages d'erreur sont en français, comme les autres documents du dépôt.

Documentation : ouvrez [`docs/index.html`](docs/index.html) dans votre navigateur. Un onglet par projet, en anglais et en français.

![La fiche d'un film dans Unisson](site/captures/fiche.png)

## Comment les trois s'assemblent

```
site/     les pages et un petit serveur de catalogue
  └─ front-maison/   une copie figée de front/version-figee
backend/  le langage
  └─ exemples/unisson/critiques.lg   les comptes et les critiques du site, dans ce langage
       └─ compilé en : un schéma PostgreSQL avec ses règles, un module WebAssembly, un manifeste
            └─ joués par hote/Serveur.java
```

Le site emploie le front, et une commande le lance entier sur le vrai backend, à une seule adresse : parcourir le catalogue, ouvrir une fiche et y lire sa
synthèse par IA, s'inscrire, écrire une critique, se déconnecter.

```
powershell -NoProfile -ExecutionPolicy Bypass -File site\essais-reels\lancer.ps1 -Site
```

Puis ouvrir `http://127.0.0.1:8420/`. Entrée ou Ctrl-C arrête tout. Il faut les outils du backend dans `outils`, ou `-Outils <dossier>`. La base est jetable :
comptes et critiques s'effacent à l'arrêt. Le détail est dans [`site/essais-reels/LISEZMOI.md`](site/essais-reels/LISEZMOI.md).

Le navigateur ne parle qu'au serveur du backend. Celui-ci sert la page et les comptes, et demande les lectures du catalogue au petit serveur Node, sur la même
machine. Lancé seul, `node site/serveur/serveur.js` montre le catalogue sans les comptes. Les essais de `npm test` jouent un faux serveur écrit d'après
[`site/CONTRAT.md`](site/CONTRAT.md).

## Lancer et vérifier

| Partie | Il faut | Lancer | Vérifier |
|---|---|---|---|
| Site | Node 18.15 ou plus | `node site/serveur/serveur.js`, puis `http://127.0.0.1:8417/` | `cd site`, puis `npm test` (1040 essais) |
| Front | Node 18 ou plus | `node front/outils/serveur.js --port 8451`, puis `http://127.0.0.1:8451/exemple/index.html` | `cd front`, puis `npm test` (523 essais) |
| Backend | Windows, un JDK 17 ou plus | `powershell -NoProfile -File backend\construire.ps1` | `powershell -NoProfile -File backend\tester.ps1` (509 tests et 36 contrôles) |

Rien ne s'installe et rien ne se télécharge tout seul. Les suites du backend qui demandent PostgreSQL ou le moteur WebAssembly se lancent à part :
[`backend/README.md`](backend/README.md) dit quoi poser et où.

L'intégration continue joue les trois commandes de vérification, relit ses propres fichiers et cherche des secrets dans l'historique. Elle ne joue ni la base,
ni le moteur WebAssembly, ni la charge.

## Plusieurs serveurs sur une seule base

Plusieurs processus du serveur peuvent servir la même base : les sessions, les quotas et les essais de connexion par compte y sont partagés. L'essai de charge
[`ChargeServeurs.java`](backend/hote/base/ChargeServeurs.java) lance trois serveurs, en arrête un en route, puis compare la base aux réponses reçues.
Les résultats sont dans [`backend/docs/complexite.md`](backend/docs/complexite.md). Tout a tourné sur une seule machine, avec une seule base : ni plusieurs
machines, ni une base répliquée n'ont été essayées.

## Passation : ce qui a été construit

- **Le langage** (`backend/compilateur`). Un fichier décrit les tables, les règles d'accès et les routes d'un site. Le compilateur le vérifie, puis écrit
  le schéma de la base, un module WebAssembly, un manifeste, et un rapport en français à relire. Trois exemples : des notes partagées, une modération, et le
  programme du site Unisson.
- **Le serveur** (`backend/hote`). Il charge le module, sert ses routes en HTTP et parle à PostgreSQL : comptes, sessions, lectures par pages, créations,
  modifications, suppressions. Plusieurs serveurs peuvent partager une base.
- **Le front** (`front`). Nervure : les signaux, les éléments, les listes, les mouvements, les transitions entre pages, les dessins sur toile, avec un guide
  de portage et des recettes.
- **Le site** (`site`). Unisson : le catalogue tiré de Wikidata, la recherche, les fiches, le barème expliqué, la comparaison de deux œuvres, l'accueil
  critique, et les comptes, ouverts quand le site tourne sur le backend.

Pour reprendre le projet dans votre propre session, avec ou sans assistant de code : [`PASSATION.fr.md`](PASSATION.fr.md).

## Sécurité

Les protections en place :

- Règles d'accès obligatoires, vérifiées à la compilation
- Contrôle des accès par la base, ligne par ligne
- Requêtes SQL écrites par le compilateur seul
- Secrets jamais rendus dans une réponse
- Mots de passe gardés sous forme d'empreinte
- Sessions et cookies protégés
- Contrôle de l'origine des requêtes
- Validation stricte des entrées
- Limites de taille, de débit et de temps
- Code des routes isolé dans un module WebAssembly
- Contrôle de l'intégrité des fichiers au démarrage
- Journal sans mot de passe ni contenu des requêtes
- Affichage des données comme du texte, jamais comme du balisage
- Politique de sécurité du contenu stricte
- Très peu de dépendances
- Recherche de secrets dans l'intégration continue

Cela réduit des risques, sans les supprimer tous. Pour signaler un problème : [`SECURITY.md`](SECURITY.md).

## Ce qui reste à faire

- Garder les comptes et les critiques d'un lancement à l'autre : la base du site entier est jetable.
- Servir en HTTPS et préparer une vraie mise en ligne.
- Faire tourner les scripts du backend ailleurs que sous Windows.
- Jouer la base dans l'intégration continue.
- Essayer plusieurs machines, et pas seulement plusieurs processus.
- Essayer Firefox, Safari, un vrai téléphone et un lecteur d'écran.

## Contribuer

Une tâche, une branche, une demande de fusion. Personne ne pousse sur `main`. Le détail est dans [`CONTRIBUTING.md`](CONTRIBUTING.md).

## Licences

Le code est sous licence MIT ([`LICENCE`](LICENCE)). Les données ne le sont pas toutes :

| Données | Source | Licence |
|---|---|---|
| Les fiches et leurs notes (`site/donnees/echantillon/`) | [Wikidata](https://www.wikidata.org/) | CC0 |
| Les extraits sur l'accueil critique (`site/site/accueil-critique-donnees.js`) | [Wikipédia](https://fr.wikipedia.org/), articles et révisions cités dans le fichier | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/deed.fr), pas MIT |
| Les notes de séries d'un catalogue construit chez soi (hors du dépôt) | [TVmaze](https://www.tvmaze.com/) | CC BY-SA 4.0 |

Le détail est dans [`site/DONNEES.md`](site/DONNEES.md).

Projet mené avec Claude Code (Anthropic).
