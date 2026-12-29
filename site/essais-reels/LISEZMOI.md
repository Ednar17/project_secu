# Unisson entier, sur le vrai backend

Depuis la racine du dépôt.

**Ouvrir le site** (une demi-minute), puis aller à `http://127.0.0.1:8420/` (`127.0.0.1`, pas `localhost`) :

```
powershell -NoProfile -ExecutionPolicy Bypass -File site\essais-reels\lancer.ps1 -Site
```

On y parcourt le catalogue, on ouvre une fiche, on s'inscrit, on écrit, on modifie, on supprime, on se déconnecte. Entrée ou Ctrl-C arrête tout et efface la
base : les comptes et les critiques d'un lancement ne se retrouvent pas au suivant.

**Jouer les essais** (une à deux minutes) : la même commande, sans `-Site`.

 Il faut le dossier `outils` décrit dans [`backend/README.md`](../../backend/README.md) (PostgreSQL 18.7, sa base
créée une fois par `backend\base-jetable\creer.ps1`, Endive, le pilote JDBC, un JDK), Node 18.15, Edge, et 2 048 Mo de mémoire libre. Rien ne s'installe, rien ne
sort de la machine. Un dossier `outils` rangé ailleurs se donne par `-Outils <dossier>`.

Ce que fait `lancer.ps1` :

1. **Hors verrou**, dans un dossier neuf (`-Travail`) : il construit le compilateur et l'hôte depuis les sources de `backend/`, compile
   `critiques.lg`, copie `site/`, le serveur du catalogue et son échantillon, et met cette copie sur la source `langage`. Le dossier `backend/` n'est que lu ; `site/reglages.js` reste sur `demonstration`.
2. **Sous le verrou** (un dossier `verrou-suite-lourde` à côté d'`outils` : une seule suite à la fois) : il démarre la base jetable (port 54329), crée la base `essai_unisson` et les rôles `essai_uni_*`, charge les
   œuvres et 25 critiques d'essai (aucune avec `-Site`), puis lance l'hôte, qui sert les routes **et** la page, et le serveur Node du catalogue, à qui l'hôte
   demande les lectures de `/api/`. Le navigateur n'a qu'une adresse, celle de l'hôte.
   La base demande un mot de passe : chaque rôle a le sien, tiré à chaque passage, dans `secrets.txt` (dossier du passage), effacé à la fin.
3. `echanges.js` envoie les mêmes demandes au vrai serveur et au faux (`tests/faux-langage.js`), compare chaque réponse à `CONTRAT.md`, puis joue
   `site/source.js` : s'inscrire, se connecter, écrire, relire, modifier, supprimer, se déconnecter.
4. `navigateur.js` refait le parcours dans la vraie page, avec Edge sans fenêtre, puis visite le site entier : l'accueil, la recherche, la fiche du Parrain et sa
   synthèse par IA, l'inscription, une critique relue sur la fiche, la déconnexion.
5. Il arrête l'hôte, le catalogue et la base, efface base et rôles, rend le verrou, même après un échec ou un Ctrl-C (l'étape en cours finit d'abord). Fermer la
   fenêtre, elle, ne laisse pas le temps de ce ménage : `outils\postgresql-18.7\arreter.ps1` arrête la base, le passage suivant efface base et rôles.

| Option | Effet |
|---|---|
| `-Site` | ouvre le site sans jouer les étapes 3 et 4 ; le verrou reste pris tant qu'il est ouvert |
| `-Port 8430` | une autre adresse que 8420 ; le catalogue prend le numéro suivant |
| `-Preparer` | l'étape 1 seulement : ni verrou, ni base |
| `-Attendre 60` | attend le verrou et la mémoire jusqu'à 60 minutes ; sans elle, l'un des deux manque et tout s'arrête |
| `-SansNavigateur` | sans l'étape 4 |
| `-Ouvert` | garde le site ouvert jusqu'à Entrée ou Ctrl-C, pour le regarder ; le verrou reste pris : 30 minutes au plus |
| `-DeveloppementLocal` | cookies sans `Secure`, si un navigateur les refuse sur `http://127.0.0.1` |

Code de retour : 0 tout passe, 1 un écart ou un échec, 2 la préparation a échoué, 3 le verrou, la base ou la mémoire manque. Les traces (journal de l'hôte,
captures d'écran) restent dans le dossier du passage, écrit à la dernière ligne.
