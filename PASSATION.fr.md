English version: [PASSATION.md](PASSATION.md)

# Passation

Ce document suffit pour reprendre le projet dans votre propre session, avec ou sans assistant de code. Tout ce qu'il faut est dans ce dépôt.
Le code, les commentaires et les messages d'erreur sont en français.

## 1. Le projet, et ce qui existe

Un langage pour écrire le backend d'un site, avec la sécurité vérifiée à la compilation ; un noyau d'interface ; un site qui sert d'exemple réel.
C'est un prototype : il tourne sur l'ordinateur où on le lance et n'est pas prêt pour Internet.

Les grandes étapes, déjà faites :

1. **Le langage** : les tables, les types, les règles d'accès, et un compilateur qui refuse un programme sans règle.
2. **Le schéma** : le compilateur écrit la base PostgreSQL et ses règles d'accès, ligne par ligne.
3. **Les routes** : elles sont compilées en un module WebAssembly, avec un manifeste et un rapport en français à relire.
4. **Le serveur** : il charge le module et sert ses routes en HTTP : lectures par pages, créations, modifications, suppressions.
5. **Les comptes** : inscription, connexion, sessions, quotas.
6. **Plusieurs serveurs** : ils peuvent partager une seule base.
7. **Le front, Nervure** : signaux, éléments, listes, mouvements, transitions entre pages, dessins sur toile.
8. **Le site, Unisson** : catalogue tiré de Wikidata, recherche, fiches, barème expliqué, comparaisons, accueil critique, synthèse par IA sur quelques fiches, comptes ouverts quand le site tourne sur le backend.

## 2. Le plan du dépôt

| Où | Quoi |
|---|---|
| `backend/compilateur/src` | Le compilateur : lecture, contrôles, puis écriture du schéma, du module, du manifeste et du rapport |
| `backend/compilateur/tests` | Ses tests |
| `backend/hote` | Le serveur et ses essais (`banc`, `accord`, `http`, `base`) |
| `backend/exemples` | Des programmes `.lg` ; ceux de `refuses/` doivent être refusés ; `unisson/` est le backend du site |
| `backend/docs` | Ce que coûte une requête, et la complexité de chaque opération |
| `front/noyau`, `mouvements`, `transitions`, `graphique` | Nervure |
| `front/version-figee` | La version de Nervure livrée aux sites |
| `front/essais` | Ses essais |
| `site/site` | Les pages d'Unisson |
| `site/serveur` | Le petit serveur du catalogue |
| `site/front-maison` | La copie de `front/version-figee` : ne pas la modifier à la main |
| `site/tests` | Les essais du site |
| `site/essais-reels` | Le site entier sur le vrai backend et une vraie base, en une commande ; ses essais dans un navigateur |
| `site/CONTRAT.md` | Ce que le site attend du backend |
| `docs` | La documentation, à ouvrir dans un navigateur |
| `.github` | L'intégration continue et les modèles de tâche et de demande de fusion |

## 3. Installer, construire, tester

| Partie | À installer | Commandes, depuis la racine |
|---|---|---|
| Front | Node 18 ou plus | `cd front`, puis `npm test` |
| Site | Node 18.15 ou plus | `cd site`, puis `npm test` ; pour le voir : `node site/serveur/serveur.js` depuis la racine, puis `http://127.0.0.1:8417/`. Avec les comptes : `powershell -NoProfile -ExecutionPolicy Bypass -File site\essais-reels\lancer.ps1 -Site`, puis `http://127.0.0.1:8420/` |
| Backend | Windows, PowerShell 5.1, un JDK 17 ou plus | `powershell -NoProfile -File backend\construire.ps1`, puis `powershell -NoProfile -File backend\tester.ps1` |

Le front et le site n'ont aucun paquet à installer : pas de `npm install`.

Les suites complètes du backend demandent aussi PostgreSQL, son pilote Java et le moteur WebAssembly Endive. Les versions et les dossiers sont dans
[`backend/README.md`](backend/README.md). Une fois posés : `backend\base-jetable\creer.ps1` une seule fois, puis `backend\passe.ps1`, qui demande 2 048 Mo de
mémoire libre. Ne baissez pas ce seuil.

## 4. Les règles du projet

Ce que le compilateur impose :

- chaque table dit qui lit, qui écrit et qui supprime ;
- un texte a toujours une taille maximale ;
- un champ secret ne sort jamais dans une réponse ;
- une route qui écrit demande un utilisateur connecté.

Ce que chacun respecte :

- aucune requête SQL écrite à la main dans un programme : le compilateur les écrit ;
- aucune dépendance dans le front, le site et le compilateur ;
- un essai pour chaque changement : il échoue sans lui et passe avec ;
- on n'affaiblit pas un contrôle pour faire passer un essai ;
- aucun secret, aucune donnée personnelle, aucun chemin de sa machine dans le dépôt ;
- les scripts PowerShell restent en ASCII pur ;
- personne ne pousse sur `main` : une tâche, une branche, une demande de fusion relue ([`CONTRIBUTING.md`](CONTRIBUTING.md)).

Un problème de sécurité se signale en privé : [`SECURITY.md`](SECURITY.md).

## 5. Les protections en place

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

## 6. Les tâches à prendre

- [ ] Joindre le site au backend, puis ouvrir les comptes et les critiques enregistrées.
- [ ] Servir en HTTPS et préparer une mise en ligne.
- [ ] Faire tourner les scripts du backend ailleurs que sous Windows.
- [ ] Jouer PostgreSQL et le moteur WebAssembly dans l'intégration continue.
- [ ] Essayer plusieurs machines, et pas seulement plusieurs processus.
- [ ] Langage : le changement de mot de passe, le tri par date, les champs facultatifs.
- [ ] Langage : les migrations d'une base existante.
- [ ] Essayer Firefox, Safari, un vrai téléphone et un lecteur d'écran.

Avant de commencer, ouvrez une tâche qui dit laquelle vous prenez.

## 7. Démarrer une session avec un assistant de code

Clonez le dépôt, ouvrez l'assistant à sa racine (Claude Code, par exemple), et donnez-lui d'abord ce texte :

```text
Tu reprends un projet existant. Avant toute modification :
1. Lis PASSATION.fr.md, README.fr.md et CONTRIBUTING.md, puis le README du dossier concerné (backend, front ou site).
2. Lance les essais de ce dossier et donne-moi les comptes exacts. S'ils échouent, arrête-toi et dis-le.
3. Résume en dix lignes ce que tu as compris, et propose un plan pour la tâche : <la tâche choisie>.
Attends mon accord avant de coder.
Ensuite : travaille sur une branche, un seul sujet, un essai d'abord. N'ajoute aucune dépendance, n'écris pas de SQL à la main
dans un programme, ne retire et n'affaiblis aucun contrôle. Ne pousse rien sans mon accord. À la fin, relance les essais,
donne les comptes exacts et dis ce que tu n'as pas vérifié.
```
