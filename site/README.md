# Unisson

Unisson réunit les notes que plusieurs sources ont données à un film ou à une série, les ramène sur 100, en tire une note commune dont le calcul est affiché, et dit si
les sources sont d'accord ou si l'œuvre fait débat. C'est un prototype en JavaScript, page et serveur, sans aucune dépendance à installer.

![La fiche d'un film : l'illustration dessinée par le site, la note commune, l'écart entre les sources et la synthèse par IA](captures/fiche.png)

## Lancer

Node 18.15 ou plus, rien à installer.

```
node serveur/serveur.js            # puis ouvrir http://127.0.0.1:8417/
node serveur/serveur.js --port 9000
```

C'est le catalogue seul. Le site entier, avec les comptes et les critiques sur le vrai backend, se lance depuis la racine du dépôt :

```
powershell -NoProfile -ExecutionPolicy Bypass -File site\essais-reels\lancer.ps1 -Site
```

Puis ouvrir `http://127.0.0.1:8420/` ; Entrée ou Ctrl-C arrête tout, et efface la base d'essai. Ce qu'il faut : [`essais-reels/LISEZMOI.md`](essais-reels/LISEZMOI.md).

Le site s'ouvre sur un échantillon de 267 œuvres. Construire le catalogue complet (548 795 œuvres au 23/12/2026) se fait depuis Wikidata : la marche à suivre est
dans [`DETAILS.md`](DETAILS.md).

## Ce qu'on y trouve

- **Une recherche tolérante** : accents, fautes légères, titre original ; des filtres et des tris qui ont chacun leur adresse.
- **Une fiche par œuvre** : la note, l'écart entre la source la plus sévère et la plus généreuse, chaque source avec sa date, le calcul en clair.
- **Une synthèse par IA**, dès l'ouverture d'une fiche : un texte écrit d'avance par un modèle local, d'après des avis d'exemple inventés, et la page le dit. 5 des
  267 œuvres de l'échantillon en ont une ; les autres fiches disent qu'il n'y en a pas encore.
- **Ce qu'en dit la presse** : sur une partie des fiches, un extrait de Wikipédia, avec le lien vers l'article et sa licence.
- **Une démonstration de critiques** (`#/demonstration`) : écrire un avis argumenté, comprendre une note, comparer deux œuvres, voir une rafale de votes mise de côté. Ses avis
  sont des exemples inventés, et rien n'y est enregistré.

## Ce qui a été construit

### 1. Un site de critiques, et des notes qui s'expliquent

Le point de départ : 43 œuvres, des critiques d'au moins 200 caractères visibles, une note de 1 à 10 et quatre critères. Le parti pris est de montrer tout le calcul. Une fiche répond à
« Pourquoi 8,8 et pas 9,0 ? » avec les nombres de l'œuvre, donne la fourchette de la note, et classe ex æquo ce que les votes ne savent pas départager.

- *Choix* : les calculs sont des modules purs, sans page ni horloge, donc essayables seuls et réutilisables par un serveur.
- *Essais* : sur 12 000 œuvres imaginaires tirées au hasard, la fourchette contient la vraie moyenne neuf fois sur dix.

### 2. Lire et écrire un avis

Le pour et le contre se font face, l'ordre des critiques se choisit, un divulgâchis reste derrière un rideau. Pour écrire, une page à part ne montre ni la note du site ni les autres avis,
et la note se donne en dernier, pour ne pas orienter le jugement.

- *Choix* : l'état de la page est dans son adresse. Un filtre, une critique, une comparaison se gardent en signet, et le bouton Précédent rend la place où l'on était.
- *Essais* : 5 000 saisies tirées au hasard ne donnent jamais un corps que le serveur refuserait.

### 3. Une recherche qui pardonne

Elle comprend les accents oubliés, les fautes légères, les espaces mal placées, les titres originaux, « 7 » pour « sept », et dit ce qu'elle a corrigé.

- *Choix* : une faute de frappe se compare à quelques mots seulement, choisis par leurs trigrammes, au lieu de tout le dictionnaire.
- *Essais* : 50 requêtes justes, 35 fautives, et chaque titre avec une faute tirée au hasard.

### 4. Les rafales de votes

Quand une œuvre reçoit d'un coup beaucoup de critiques qui déplacent sa moyenne, la période est mise de côté, dans les deux sens, et la fiche le dit.

- *Choix* : la règle ne lit que des compteurs par jour, jamais un avis choisi. Dix-huit nombres par œuvre et par jour suffisent à toute la note : rien n'est relu.
- *Essais* : 2 000 écritures au hasard donnent les mêmes chiffres qu'un recompte complet ; les rafales et les fausses alertes sont comptées sur des histoires à graine fixe.

### 5. L'agrégateur

Le site change d'échelle : 441 486 films et 107 309 séries, d'après Wikidata, choisi pour sa licence CC0 et ses identifiants stables. Une note commune demande deux sources au moins ;
chacune a une voix, son relevé le plus récent. 10 878 œuvres en ont une sans compter TVmaze.

- *Choix* : la récupération se fait une requête à la fois, s'arrête et reprend. Le catalogue est un index compact en mémoire ; recherches et filtres croisent des ensembles au lieu de
  parcourir les œuvres, et seules les 24 fiches affichées sont lues sur le disque.
- *Essais* : l'index est comparé à une recherche naïve, et le coût se compte en opérations, avec un plafond, plutôt qu'en millisecondes.

### 6. Les notes des séries

Wikidata n'en donnait qu'à 53 séries. Avec TVmaze, dont la licence permet la réutilisation, 2 453 en ont une.

- *Choix* : TVmaze ne dit pas combien de personnes ont voté ; sa voix compte donc pour une demie, et la formule affichée le dit. Ses données restent dans un fichier à part, avec leur licence.
- *Essais* : les règles de débit et la reprise sont jouées contre un faux serveur, jamais contre le vrai.

### 7. Le passage sur Nervure

La page repose désormais sur Nervure, un noyau de signaux et d'éléments créés un par un. La grille du catalogue garde ses cartes au lieu de les refaire, une page se fond dans l'autre, les
cartes glissent à leur place.

- *Choix* : une copie figée est posée dans le dépôt, sans gestionnaire de paquets, et son empreinte est vérifiée.
- *Essais* : ceux du noyau tournent avec ceux du site.

### 8. Une apparence tirée des données

Une question par écran, une seule couleur vive, et une règle de 0 à 100 qui sert d'image au site : les points des sources s'y placent autour de la moyenne. Il n'y a aucune affiche de film :
des scènes dessinées en SVG pour quelques œuvres de la démonstration, et pour les autres une forme et une teinte calculées d'après le titre, toujours les mêmes.

- *Choix* : ces dessins sont des classes de la feuille de style, jamais des styles posés par un script.
- *Essais* : les contrastes des deux thèmes sont recalculés sur la feuille, pour chaque teinte ; rien ne bouge quand le système demande moins de mouvement.

### 9. Le contrat avec un backend maison

Les comptes et les critiques enregistrées iront à un serveur écrit dans un langage maison. Le module, ses routes, ses types et ses plafonds sont décrits dans [`CONTRAT.md`](CONTRAT.md), et la
page sait déjà leur parler.

- *Choix* : les écrans d'inscription, de connexion et de profil s'ouvrent quand le site tourne sur le backend ; servi par Node seul, un réglage les ferme.
- *Essais* : le document est comparé au module, clé par clé ; la page est essayée contre un faux serveur écrit d'après le contrat,
  puis, à part, contre le vrai backend et une vraie base ([`essais-reels/`](essais-reels/LISEZMOI.md)).

### 10. Ce qu'en disent les avis

À partir de cinq avis, la fiche de la démonstration montre les points forts et les points faibles les plus partagés, chacun avec un bouton vers sa critique.

- *Choix* : l'extraction plutôt que la rédaction. Chaque phrase affichée a été écrite par un auteur, et se retrouve dans son avis.
- *Essais* : une citation introuvable, coupée ou répétée est jetée.

## Les essais

```
npm test                                    # 1040 essais, une minute environ
```

701 portent sur le site, 339 sur la copie de Nervure. Ils tournent sans navigateur, dans un faux DOM ; la page a été regardée à part, dans Edge.

## Sécurité

Les protections en place, par type :

- **Le contenu est du texte, jamais du HTML.** Rien de ce qui vient d'une donnée ne devient du balisage.
- **Une liste blanche** pour les attributs et pour les adresses des liens.
- **Une politique de sécurité du contenu stricte** : aucun script ni style en ligne, Trusted Types exigés.
- **Aucune requête vers un autre site depuis la page**, aucun traceur ; le catalogue se lit sans cookie.
- **L'origine des requêtes est contrôlée** par le serveur. Pour les comptes, le contrat du backend demande un cookie de session protégé et une preuve de même origine.
- **Les entrées sont validées côté serveur**, avec des limites de taille et de débit.
- **Des essais automatiques** gardent ces protections, et échouent si l'une d'elles est retirée.

## Limites connues

- Pas d'hébergement : le site tourne sur l'ordinateur où on le lance.
- Le site entier tourne sur une base jetable : comptes et critiques s'effacent à l'arrêt. Il n'a été essayé que sur une machine ([`essais-reels/`](essais-reels/LISEZMOI.md)).
- Peu de synthèses par IA : 15 textes, dont 5 pour des œuvres de l'échantillon.
- Les avis de la démonstration sont inventés.
- La couverture de Wikidata est inégale : peu de séries y ont une note, et certains relevés ont plusieurs années.
- Regardé dans Edge seulement : ni Firefox, ni Safari, ni vrai téléphone, ni lecteur d'écran.

Les limites de chaque règle sont dans [`DETAILS.md`](DETAILS.md#limites-connues).

## Suite prévue

Par défaut, la synthèse des avis regroupe et cite les « pour » et les « contre » des critiques, sans modèle. Des synthèses écrites d'avance par un modèle local
se préparent avec `outils/syntheses-locales/`.

Le serveur sait aussi interroger un modèle local (Ollama, sur la machine seulement) ; c'est éteint par défaut. Les premiers essais n'étaient pas montrables : quand le modèle rédigeait, il
disait une chose fausse dans 7 synthèses sur 20 ; limité à choisir des citations, il n'invente plus, mais 8 points sur 49 restaient à ne pas afficher (intrigue révélée,
ironie prise au mot, avis hors sujet). Le détail est dans [`SYNTHESE.md`](SYNTHESE.md).

Reste à faire : garder les comptes et les critiques d'un lancement à l'autre, et écrire des synthèses par IA à partir de vrais avis.

## Données et licences

Les fiches et leurs notes viennent de [Wikidata](https://www.wikidata.org/), sous CC0, y compris l'échantillon ([`SOURCES.md`](donnees/echantillon/SOURCES.md)). Dans un catalogue complet, la
plupart des notes de séries viennent de [TVmaze](https://www.tvmaze.com/), sous CC BY-SA 4.0.
Les extraits de Wikipédia (`site/accueil-critique-donnees.js`) sont aussi sous CC BY-SA 4.0 : la licence MIT du code ne les couvre pas. Aucune page d'un site de notes n'est lue ni copiée. Le détail est dans
[`DONNEES.md`](DONNEES.md).

`front-maison/` est une copie de Nervure, le noyau d'interface du site ; `site/noyau/` et ses voisins en sont la part servie.

## Documents

[`DETAILS.md`](DETAILS.md) : pages, organisation, API, limites. [`MODELE.md`](MODELE.md) : les objets et leurs règles. [`DONNEES.md`](DONNEES.md) : les sources.
[`CONTRAT.md`](CONTRAT.md) : les routes attendues du backend. [`SYNTHESE.md`](SYNTHESE.md) : la synthèse des avis.

## Outils

Projet mené avec Claude Code (Anthropic).

## Contribuer

La règle vaut pour tout le dépôt : une tâche, une branche, une demande de fusion. Le détail est dans [`CONTRIBUTING.md`](../CONTRIBUTING.md), la licence dans [`LICENCE`](../LICENCE), et la façon de signaler un problème de sécurité dans [`SECURITY.md`](../SECURITY.md).
