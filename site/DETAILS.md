# Unisson, en détail

Le tour rapide est dans [`README.md`](README.md). Ici : les données à récupérer, l'API, ce que fait chaque page, l'organisation, la sécurité et les limites.

## Le catalogue : le récupérer, le construire, le reprendre

```
export CONTACT_WIKIDATA=…               # obligatoire : où joindre le propriétaire (DONNEES.md) ; PowerShell : $env:CONTACT_WIKIDATA = '…'
node outils/recuperer.js                # demande à Wikidata, une requête à la fois ; Ctrl+C l'arrête sans rien abîmer
node outils/recuperer.js --minutes 60   # le même, une heure au plus ; relancé, il reprend où il en était
node outils/construire.js               # range ce qui est là et l'indexe ; sans aucun appel réseau
```

Puis relancer le serveur : il garde l'ancien catalogue jusque-là. Tout se range dans `donnees/catalogue/`, hors de git : 449 Mio. Pour repartir de zéro et rafraîchir
les données, renommer ou supprimer `donnees/catalogue/brut/` avant de relancer la récupération (deux heures et demie le 23/12/2026, pauses et incidents du service compris) ; la
construction prend une à trois minutes.

## TVmaze : les notes des séries

```
node outils/relever.js tvmaze                          # à blanc : dit ce qu'il demanderait
node outils/relever.js tvmaze --envoyer --max 3000     # les plus connues d'abord ; une heure et quart, relancé il continue plus loin
node outils/relever.js tvmaze --effacer                # efface toutes ses réponses du disque
node outils/construire.js                              # puis relancer le serveur
```

Ni compte ni clé. 3 000 séries au plus par lancement, 20 000 appels par jour. Il reste dans le quota de TVmaze, s'arrête de lui-même si on le lui
demande, et Ctrl+C ne perd rien.

## Trakt et TMDB : la marche à suivre

Le programme n'envoie rien sans `--envoyer`. Ce que disent leurs conditions, avec les adresses : `DONNEES.md`.

1. **Les comptes.** Trakt : un compte, relié à un compte GitHub vérifié, puis une application (`https://app.trakt.tv/settings/apps`) ; copier
   son « Client ID », pas son secret. Une application sans usage pendant 30 jours est supprimée. TMDB : un compte, une demande de clé pour un
   usage non commercial (`https://www.themoviedb.org/settings/api`) ; copier le « API Read Access Token ».
2. **Les clés.** Copier `.env.exemple` sous le nom `.env`, à la racine du dépôt, et coller chaque valeur après son `=`. Git l'ignore.
3. **À blanc**, puis **pour de vrai** :

   ```
   node outils/relever.js trakt                        # dit ce qu'il demanderait ; n'envoie rien, n'ouvre pas .env
   node outils/relever.js trakt --envoyer --max 5      # cinq demandes, pour voir
   node outils/relever.js trakt --envoyer              # 500 au plus, 13 minutes ; relancé, il reprend à la suite
   node outils/relever.js trakt --envoyer --type film  # les films sans note commune ; sans --type, les séries
   node outils/relever.js trakt --effacer              # efface toutes ses réponses du disque
   ```

   De même avec `tmdb`. Plafonds, écrits dans le code : 500 demandes par lancement, 1 000 par jour, 2 000 œuvres en tout, par source,
   films et séries ensemble : relever 2 000 séries ne laisse plus de place aux films.
4. **Montrer, compter.** Dans `site/reglages.js`, `montrer` fait entrer ses notes au catalogue et sa mention sur la page « Le barème » ; `compter`
   leur donne une voix. Les deux sont fermés. Pour TMDB, `montrer` demande d'abord son logo officiel dans `site/logos/tmdb.svg` ; il n'y a pas
   de `compter` : sa note se lit à part de la moyenne. Un essai vérifie que tout est fermé : l'ouvrir, c'est aussi le changer.
5. `node outils/construire.js`, puis relancer le serveur.

## L'API de l'agrégateur

`serveur/api.js`, en lecture, sans compte. Tout paramètre inconnu, répété ou hors de ses bornes est refusé (400).

| Route | Réponse |
|---|---|
| `GET /api/etat` | Combien de films, de séries, de notes ; les sources, genres, formes et pays avec leurs comptes. |
| `GET /api/accueil` | Les rangées de l'accueil, 12 œuvres au plus chacune, et l'œuvre du jour. |
| `GET /api/oeuvres?type&forme&genre&pays&de&a&notees&recherche&tri&page` | Une page de 24 œuvres, leur nombre total, les fautes de frappe corrigées. |
| `GET /api/oeuvres/Q24815` | Une œuvre et ses scores, ou 404. |
| `GET /api/oeuvres/Q24815/synthese` | Ce qu'en disent les avis : `aucune`, `indisponible` ou `prete` avec ses textes ([`SYNTHESE.md`](SYNTHESE.md)). |

## Essais

```
node --test tests/                          # le site
node --test tests/ front-maison/essais/    # le site et son noyau (npm test)
```

Sans dépendance, ceux du noyau compris :
- l'agrégateur : le client de Wikidata (une requête à la fois, attente sur refus, reprise), la boucle de Trakt et TMDB contre un faux serveur, les textes venus d'ailleurs, le
  rangement des fiches, la synthèse des scores, l'index comparé à une recherche naïve, chaque paramètre de l'API, les vues
  remplies par la vraie API avec des titres à chevrons, les réponses arrivées trop tard, des clés qui ne se montrent jamais ;
- la complexité, en comptant les opérations plutôt que le temps : `classer`, `faceAFace`, une page de liste, une recherche, une faute de frappe ;
- calcul des notes et de chaque critère, données de démonstration, couche d'accès aux données ;
- fourchette d'une note : 12 000 œuvres imaginaires tirées au hasard, elle contient la vraie moyenne neuf fois sur dix ;
  chances d'un ordre entre deux œuvres : les mêmes que par tirage au hasard ;
- compteurs : 2 000 écritures au hasard donnent les chiffres d'un recompte ; rafales : attaques repérées et fausses
  alertes comptées sur des histoires tirées au hasard, à graine fixe ;
- recherche : 50 requêtes justes, 35 fautives, et chaque titre du catalogue avec une faute de frappe tirée au hasard ;
- adresses : lues puis réécrites à l'identique, une adresse mal formée refusée ; œuvres voisines ;
- affiches typographiques : les mêmes classes pour un même titre, chaque famille de classes dans ses bornes ;
- règle des textes (invisibles, signes empilés, sélecteurs de variante, taille brute) ;
- ce qu'on écrit avant de publier : brouillons, fautes par champ, repères, rappel sur l'intrigue ;
- corps envoyé au serveur : 5 000 saisies tirées au hasard, aucune ne donne un corps que le serveur refuserait ;
- liste blanche des attributs, et ce qui remplace une valeur refusée ;
- entrées hostiles (commandes, renversements d'écriture, moitiés de paire, 500 000 caractères…) sur chaque vue, dans le
  champ de recherche et sur la page où l'on écrit : aucune ne fait tomber la page ;
- la page rendue dans un faux DOM : toutes les vues, le calcul de chaque note refait avec les nombres affichés, le
  pour et le contre sans rien d'un divulgâchis, l'ordre et le filtre des critiques, les rangs ex æquo, les filtres du
  catalogue et leur adresse, celle de chaque critique, le tri par critère, le retour à sa place, la comparaison de deux
  œuvres, le rideau d'un divulgâchis, la page où l'on écrit (rien des autres avis, une critique refusée, publiée,
  supprimée, reprise en brouillon), l'arrivée en fondu d'une page, aucune ligne qui commence par une ponctuation ;
- contrôles statiques de la page : politique de sécurité, aucun HTML injecté, aucun style posé par les scripts du site, aucun
  gestionnaire ni lien posé hors de la liste, l'historique du navigateur tenu à des adresses contrôlées, un seul module qui
  appelle le serveur, rien de gardé dans le navigateur que le thème, aucun mot de passe ;
- le thème et le mouvement : sombre par défaut et retenu, rien d'animé hors de `transform`, `opacity` et du trait d'un dessin, seules les
  cartes à l'écran s'animent, rien ne bouge quand le système demande moins d'animations, rien ne se lit plus tard que 300 ms ;
- la feuille de style, lue sans navigateur : contrastes AA des deux thèmes recalculés sur ses valeurs (textes,
  lumières, couleurs de chaque teinte d'œuvre, pastilles, photogrammes du barème), chaque classe posée par la
  page a sa règle et aucune règle ne vise une classe morte, colonnes étroites qui tiennent sur un téléphone, focus
  jamais caché sous l'en-tête, boutons radio posés sur leur étiquette, mouvement coupé sur demande, barres et arcs
  redessinés à l'impression et en couleurs forcées ;
- serveur local : remontées de chemin, fichiers cachés, liens qui sortent de la racine, méthodes, noms d'hôte, types
  servis, corps refusés, taille des en-têtes, délais, nombre de connexions.

## Ce qu'il y a dans la page

L'agrégateur :

- **Accueil** : la recherche, les chiffres du catalogue, une œuvre en exemple (ses sources côte à côte et leur moyenne), puis
  les films et les séries les plus connus, les sorties de l'année, les mieux notés, et là où ça fait débat.
- **Films** et **Séries** : recherche tolérante (accents, fautes légères, espaces mal placées, « 7 » pour « sept », titre original), trois
  boutons (« Genre », « Autres filtres », « Trier »), formes (animation, documentaires, courts métrages, téléfilms ; mini-séries,
  web-séries), genres, pays, années, « seulement avec une note », quatre ordres. Le serveur envoie 24 œuvres à la fois ;
  chaque état a son adresse (`#/series/forme/mini/tri/note`).
- **Fiche** (`#/titre/Q24815`) : la note commune sur 100 et son calcul, l'accord entre les sources en un mot, avec sa légende (« À l'unisson »,
  « Nuancé », « Débat »), puis chaque source avec sa
  valeur sur 100, la note telle que Wikidata l'a relevée, la date et le nombre d'avis ; ce qui se lit sans compter, et
  pourquoi. Avec moins de deux sources : « pas assez de sources », et pas de note ; sans aucune, « en attente de notes ». Une série que TVmaze est
  seule à noter montre sa note, dite « 1 source », sans mot d'accord.
- **Le barème** (`#/methode`) : d'où viennent les données, l'échelle commune, la note, l'accord, et ce que la note ne dit pas.
- **Une carte** ne dit le titre qu'une fois : sur son affiche ou, dans la liste du téléphone, à côté ; le titre original en petit, s'il diffère.

La démonstration :

- **Accueil**, composé comme une une : le titre en grand, l'œuvre la mieux notée à l'affiche avec une citation, puis
  les mieux notés (note pondérée, même rang pour une même note affichée ; un lien par critère), les dernières critiques
  (un divulgâchis n'y est jamais montré), les séries et les œuvres les plus récentes. Chaque extrait mène à sa critique.
- **Catalogue** : recherche tolérante (titre, titre original, transcription, signature, pays, genre, époque ; un mot mal
  tapé est corrigé et la page le dit), pastilles de type, de genre et de tri, filtres par pays et années ; tri par note,
  par critère (scénario, interprétation, image et son, rythme), nombre de critiques, désaccord, année ou titre ; chaque
  filtre posé se retire d'un clic ; une salle vide dessinée quand rien ne correspond, avec une sortie.
- **Une adresse par état** : la recherche et les filtres sont dans l'adresse (`#/catalogue/genre/drame`), donc à garder
  en signet, à partager, et à défaire par le bouton Précédent ; revenir d'une fiche rend la place où l'on était. Chaque
  critique a aussi la sienne (`#/oeuvre/dark/critiques/ex-17`), sous sa date : elle s'ouvre sur cette critique-là.
- **Comparer deux œuvres** : un verdict qui dit ses chances (« 7 chances sur 10 que cet ordre tienne »), les deux
  fourchettes sur la même règle, chaque critère face à face, le pour et le contre de chacune, avec leur auteur.
- **Fiche d'une œuvre** : faits, résumé, avis de rafale s'il y en a une, note du site dans son anneau avec sa
  fourchette et trois témoins de fiabilité, « Pourquoi 8,8 et pas 9,0 ? » (la note refaite avec les nombres de
  l'œuvre), le pour et le contre face à face, répartition des notes (chaque colonne mène à ses critiques) et désaccord,
  moyennes par critère, critiques dans l'ordre au choix (un divulgâchis reste derrière un rideau qu'un vrai bouton
  ouvre), œuvres voisines avec ce qu'elles ont en commun. Près de chaque nom : jusqu'où l'auteur a vu la série, et sa
  note habituelle ; dire où l'on en est n'ouvre que les divulgâchis qui ne vont pas plus loin. Une œuvre sans critique
  tient en un bloc, qui invite à écrire la première.
- **Écrire sa critique** : une page à elle, sans la note du site ni les autres avis ; le pour et le contre, le texte, les
  critères en un clic, et la note en dernier. Chaque faute se lit à côté de son champ, le brouillon se retrouve, une
  suppression se rattrape, et la fiche dit de combien la note a bougé. Tout reste en mémoire.
- **Le barème** : chaque calcul expliqué en clair, une règle par photogramme d'une pellicule, chacune avec son adresse
  (`#/methode/rafales`) ; un banc d'essai où l'on attaque une note ; ce que le site vérifie, et ce qu'il ne vérifie pas.
- Téléphone et ordinateur ; sur un téléphone, le titre, la note et le résumé d'une œuvre tiennent sur le premier écran
  (42 fiches sur 43). Thème sombre par défaut, quel que soit le réglage du système ; thème clair ou celui du système au choix,
  retenu d'une visite à l'autre.

## Apparence

Une question par écran, une seule couleur vive, et la règle de 0 à 100 comme image du site. Deux thèmes : un
noir chaud, celui de tout le monde, et un clair franc. Les couleurs, les espaces, les sept tailles de texte et les durées viennent des
jetons de Nervure (`site/mouvements/jetons.css`, personnalité « unisson ») ; `styles.css` les emploie et n'en ajoute pas. Aucune police
ni affiche téléchargée, aucune image hors l'icône et le logo que TMDB demande : pour chaque œuvre, un aplat et une forme tirés de son
titre, toujours les mêmes, sans aucun texte dessus. Ces choix sont des classes calculées par `site/vignette.js`, jamais un style en ligne.

Une fiche dit d'une phrase si les sources se rejoignent. L'écart se compte entre la plus sévère et la plus généreuse :
« Tout le monde est d'accord », de 0 à 10 points ; « Avis nuancés », de 11 à 20 ; « Ça fait débat », 21 ou plus.

Un seul grand geste : les points quittent la moyenne et vont à leur place, à la première vue ; un appui le finit. La feuille dessine
l'état final, un mouvement ne fait qu'y mener : quand le système en demande moins, tout est en place tout de suite, avec les mêmes
gestes possibles. Ce qui se touche fait au moins 44 px. Une erreur a une phrase et un bord de 3 px, parce que sur le thème clair la
couleur du site ressemble au rouge d'une faute. Les contrastes sont recalculés par `tests/style.test.js`, pour toutes les teintes.

## Organisation

| Chemin | Rôle |
|---|---|
| `site/index.html`, `site/styles.css`, `site/icone.svg` | La page, sans police, image ni script extérieurs. |
| `site/app.js` | Le routeur sur l'ancre, et les vues de la démonstration (`#/catalogue`, `#/oeuvre/<id>`…). |
| `site/vue-agregateur.js` | Les vues de l'agrégateur : accueil, listes, fiche, « D'où viennent les notes ». |
| `site/vue-comptes.js` | Les écrans de compte : `#/inscription`, `#/connexion`, `#/profil`, `#/deconnexion`, et ce qui se dit quand le serveur des critiques refuse. Sur la démonstration, ils disent que les comptes ne sont pas ouverts ; essayés par `tests/comptes.test.js`. |
| `site/mouvement.js` | Ce qui arrive en bougeant, la première fois : les points de la règle et la cascade des cartes ; et l'appui qui les finit. |
| `site/pieces.js`, `site/listes.js` | Les pièces que toutes les vues partagent ; les formes et les ordres d'une liste, écrits une fois pour la page et le serveur. |
| `site/lectures.js` | Ce que chaque vue de la démonstration lit : toutes les critiques en mémoire, ou, sur le langage, celles d'une œuvre et les siennes seulement. |
| `maquettes/compte/` | Maquette des écrans de compte, hors du site : rien n'y est branché. À servir depuis la racine du dépôt ; elle emprunte les feuilles de `site/`. |
| `site/reseau.js` | Le seul fichier qui parle au réseau : le catalogue sous `/api/`, sans cookie ; les comptes et les critiques, aux routes de `CONTRAT.md`. |
| `site/synthese.js` | De plusieurs scores à une note : échelle, une voix par source, accord, formule ; module pur, essayé par `tests/synthese.test.js`. |
| `site/synthese-avis.js`, `site/vue-synthese.js` | « Ce qu'en disent les avis » : la forme admise d'une synthèse, relue par le serveur et par la page ; et l'encart de la fiche. Rien à voir avec `site/synthese.js`. |
| `site/vue-synthese-ia.js`, `site/syntheses-locales-donnees.js` | « Synthèse par IA » : l'encart des deux fiches, et ses 15 textes écrits d'avance ([`SYNTHESE.md`](SYNTHESE.md#les-textes-préparés-davance)). |
| `site/externe.js` | Ce qu'un texte ou un identifiant venu d'ailleurs a le droit d'être ; module pur, essayé par `tests/externe.test.js`. |
| `site/ecrire.js` | La page où l'on écrit une critique (`#/ecrire/<id>`) ; elle ne reçoit ni la note du site ni les autres avis. |
| `site/saisie.js` | Ce qu'on écrit avant que ce soit une critique : brouillons, fautes par champ, repères, rappel sur l'intrigue ; module pur, essayé par `tests/saisie.test.js`. |
| `site/dom.js` | La seule fabrique des éléments du site : `el()` vient du noyau, avec la liste blanche du site et ses espaces insécables ; chaque bouton radio y est posé sur son étiquette. |
| `site/noyau/`, `site/graphique/`, `site/transitions/`, `site/mouvements/` | La copie servie de Nervure : le noyau (`el()`, les signaux, les listes), son hasard, ses transitions (une page se fond dans l'autre, les cartes glissent à leur place), ses jetons, ses éléments (boutons, champs, squelettes, liens de 44 px) et `mouvements/ouverture.js`, qui repose le thème gardé avant le premier affichage. Ne pas y toucher : `tests/noyau.test.js` les compare à `front-maison/`, dont il tient aussi l'empreinte. |
| `front-maison/` | Nervure, version figée 2.2.0, avec ses essais et son mode d'emploi (`COMMENT-CA-MARCHE.md`). Jamais servi. |
| `site/adresses.js` | Les adresses de la page, lues et écrites à un seul endroit ; module pur, essayé par `tests/adresses.test.js`. |
| `site/recherche.js` | La recherche tolérante aux fautes et ce qu'elle a compris ; module pur, essayé par `tests/recherche.test.js`. |
| `site/voisines.js` | Les œuvres voisines, d'après ce qu'elles ont en commun de rare, et les face-à-face proposés ; module pur, essayé par `tests/voisines.test.js`. |
| `site/source.js` | La seule couche d'accès aux données : démonstration en mémoire, ou backend du langage (`SOURCE_DES_CRITIQUES`, `site/reglages.js` : éteint dans le dépôt, allumé par `essais-reels/lancer.ps1` dans sa copie). |
| `site/regles.js` | Les règles d'une critique (échelle, critères, règle des textes) : un module pur, sans importation ni DOM, qu'un serveur peut reprendre tel quel ; essayé par `tests/regles.test.js`. |
| `site/attributs.js` | La liste blanche des attributs que la page pose, et des liens permis ; essayée par `tests/attributs.test.js`. |
| `site/notes.js` | Le calcul des notes à partir des compteurs, sans DOM, essayé par `tests/notes.test.js`. |
| `site/compteurs.js` | Ce que le calcul lit d'une œuvre et d'un jour : dix compteurs de notes, quatre critères ; module pur, essayé par `tests/compteurs.test.js`. |
| `site/rafales.js` | La règle qui repère une rafale de critiques ; module pur, essayé par `tests/rafales.test.js`. |
| `site/vue-rafales.js` | L'avis de rafale d'une fiche, et le banc d'essai du barème. |
| `site/vignette.js` | Les dessins tirés des données, rendus en classes de `styles.css` : teinte, initiales et composition de l'affiche de chaque œuvre (d'après son titre), ton de chaque genre, longueur des barres. |
| `site/catalogue.js`, `site/exemples.js` | Les 43 œuvres et les 36 critiques d'exemple. |
| `serveur/serveur.js`, `serveur/api.js` | Le serveur local ; ses réponses en JSON, en lecture seule. |
| `serveur/indexation.js`, `serveur/catalogue.js` | L'index du catalogue (tableaux compacts, mots, trigrammes) et ce qu'on lui demande. |
| `serveur/chercheur.js`, `serveur/ensembles.js` | La recherche et les filtres, par croisement d'ensembles : jamais un passage sur tout le catalogue, un coût plafonné. |
| `serveur/guichet.js` | Une recherche à la fois, une file courte, un débit par client ; au-delà, 429 et `Retry-After`. |
| `serveur/listes.js` | Les premières pages des listes, gardées en mémoire et servies sans prendre la voie. |
| `serveur/critiques-du-langage.js` | Les critiques d'un titre, lues auprès du serveur du langage pour la synthèse (`--langage`) : deux routes publiques, sur `127.0.0.1`, sans cookie. |
| `serveur/synthese/` | La synthèse des avis d'un titre : ce qui part et ce qui est filtré, la consigne, les adaptateurs, la recherche de chaque citation dans son avis, la mémoire et les plafonds ; un modèle local est à l'essai, éteint par défaut ([`SYNTHESE.md`](SYNTHESE.md)). |
| `outils/recuperer.js`, `outils/wikidata/` | La récupération depuis Wikidata. |
| `outils/construire.js`, `outils/catalogue/` | Des fiches brutes au catalogue : chaque ligne relue, la pornographie écartée, puis genres, formes, noms. |
| `outils/sources/` | Une interface par source : quoi demander, comment lire la réponse, les clés. |
| `outils/relever.js`, `outils/releves/` | La boucle qui interroge TVmaze, Trakt ou TMDB ; à blanc par défaut, lancée pour de vrai avec TVmaze seule. |
| `site/reglages.js` | Le nom du site et son accroche ; ce que le propriétaire ouvre de chaque source : TVmaze ouverte, Trakt et TMDB fermées. |
| `serveur/notoriete.js` | L'ordre « les plus connus ». |
| `donnees/echantillon/` | L'échantillon figé, servi quand le catalogue n'est pas construit. |
| `backend/critiques.lg` | Le module du site dans un langage maison, décrit par `CONTRAT.md`. |
| `site/references.js` | La clé calculée d'une œuvre, `Q…` ↔ uuid ; module pur, repris par `outils/langage/references.js`, essayé par `tests/references.test.js`. |
| `outils/oeuvres-en-sql.js` | Écrit sur la sortie le SQL qui charge les 43 œuvres dans le backend, ou 295 avec `--echantillon` ; n'ouvre aucune base. |
| `tests/` | Les essais (`node --test`). |
| `essais-reels/` | Le site entier sur le vrai backend et une vraie base, et ses essais dans un navigateur ([`LISEZMOI.md`](essais-reels/LISEZMOI.md)) ; hors de `npm test`. |

## Sécurité

Les types de protections en place sont décrits dans le [`README.md`](README.md#sécurité).

## Limites connues

- **Pas d'hébergement** : le site tourne sur l'ordinateur où on le lance.
- **La démonstration** : tout y vit dans la page, et disparaît quand on la recharge.
- **L'agrégateur** : ses limites (couverture de Wikidata, dates des relevés, « connu ») sont dans `DONNEES.md` et sur la page
  « Le barème ». L'index tient en mémoire : le serveur occupe environ 275 Mo pour tout le catalogue.
- **Ce que la règle des rafales coûte** : elle gèle aussi les critiques sincères de la période, sans délai, tant que
  personne ne tranche ; et son repère (le rythme, la moyenne d'avant) dérive avec tout ce qu'elle n'a pas repéré. Que
  faire d'une rafale que personne n'examine reste une question ouverte.
- **Avoir vu l'œuvre** : l'auteur le dit, le site ne le vérifie pas, et l'écrit au-dessus de ses critiques.
- **Ce qui compte comme visible** : la ponctuation, les symboles et chaque émoji d'une séquence comptent, si bien
  que 200 points d'exclamation passent. Ne compter que les lettres et les chiffres
  est un choix de produit, encore ouvert.
- **Signes combinés** : 4 au plus sur une même lettre, car le birman en empile 4.
- **Drapeaux de régions** : les drapeaux d'Angleterre, d'Écosse et du pays de Galles sont refusés, car ils sont
  faits de caractères étiquettes.
- **Cas rares de la règle des textes** : un sélecteur `U+FE00` après un symbole mathématique est refusé. Un texte
  envoyé décomposé (NFD) peut dépasser les 32 Kio bruts avant d'être recomposé : 5 000 syllabes coréennes
  décomposées sont refusées. Les caractères d'usage privé ou non attribués sont acceptés et comptent.
- **Pseudonymes** : leur règle (caractères permis, unicité sur un « squelette », préfixes réservés) est une question ouverte.
- **Vitesse** : la page tient en 63 fichiers, 2,6 Mo (672 Ko en brotli), annoncés d'un coup. La démonstration affiche ses 43 œuvres d'un coup :
  un essai refuse qu'elle dépasse 60 sans pagination. Le serveur local ne
  compresse pas ; un futur hébergement devra compresser, et parler HTTP/2 pour que les fichiers n'attendent pas leur
  tour. Les commentaires font environ 33 % de ce qui voyage : une étape de publication pourrait les retirer.
- **Le backend maison** : la page est essayée contre un faux serveur écrit d'après `CONTRAT.md`, et, par `essais-reels/`, contre le vrai, sur une seule machine et une base jetable. La source « langage » reste éteinte dans le dépôt.
