# Mesures

Image : on pèse la valise avant de promettre qu'on voyagera léger.

Le terrain est un site réel, sans dépendance : un catalogue de films et de séries, dont trois copies figées sont dans `terrain/` (l'original,
la même page servie au mieux sans Nervure, dite « point zéro », et la version sur Nervure). Tous les poids sont en octets. **Aucun téléphone, ni
Firefox, ni Safari n'a été mesuré.**

## 1. Le point de départ : un site écrit à la main

### Le poids du premier affichage

« Niveau » : la vague de téléchargement où le fichier est découvert.

| Niveau | Fichier | Rôle | Brut | Gzip | Brotli | Sans commentaires | Idem en brotli |
|--:|---|---|--:|--:|--:|--:|--:|
| 0 | `index.html` | document | 2 664 | 1 217 | 989 | 2 494 | 964 |
| 1 | `icone.svg` | icône | 327 | 222 | 203 | 327 | 203 |
| 1 | `styles.css` | style (bloquant) | 113 250 | 26 367 | 22 124 | 82 312 | 14 446 |
| 1 | `app.js` | module | 57 523 | 16 282 | 14 703 | 47 011 | 12 072 |
| 2 | `attributs.js` | module importé | 3 085 | 1 495 | 1 338 | 1 714 | 725 |
| 2 | `source.js` | module importé | 5 799 | 2 284 | 2 123 | 3 178 | 1 194 |
| 2 | `notes.js` | module importé | 8 603 | 3 182 | 2 952 | 5 240 | 1 695 |
| 2 | `vignette.js` | module importé | 6 757 | 2 821 | 2 615 | 3 380 | 1 303 |
| 3 | `catalogue.js` | module importé | 19 088 | 8 131 | 7 238 | 17 751 | 6 850 |
| 3 | `exemples.js` | module importé | 15 662 | 6 094 | 5 565 | 14 764 | 5 341 |
| 3 | `regles.js` | module importé | 17 386 | 5 950 | 5 452 | 9 021 | 2 818 |
| | **Total (11 requêtes)** | | **250 144** | **74 045** | **65 302** | **187 192** | **47 611** |

Relevé sur l'original (`node outils/peser.js terrain/critiques-origine/site`) ; les commentaires de la copie ont été retouchés depuis, le total bouge
donc de quelques octets, et `essais/outils/peser.test.js` le tient à jour.

### Le nombre de nœuds

| Vue | Éléments | Textes | Attributs posés | Écouteurs |
|---|--:|--:|--:|--:|
| accueil | 745 | 397 | 832 | 9 |
| catalogue (43 œuvres) | 836 | 424 | 1 041 | 36 |
| une fiche | 296 | 167 | 313 | 13 |
| méthode | 58 | 31 | 46 | 1 |

Repère : Lighthouse avertit au-delà de 800 nœuds et juge excessif au-delà de 1 400 (<https://web.dev/articles/dom-size-and-interactivity>).

### Le travail demandé par un tri ou une recherche

À chaque changement de filtre ou de tri, la page jette toutes les cartes et les refabrique (`liste.replaceChildren(grilleDOeuvres(trouves))`). C'est simple, sûr, et c'est exactement ce qu'un moteur de rendu sert à éviter.

**Une recherche de huit frappes** (« r », « ro », « rom », « roma », puis effacement) :

| Saisie | Cartes avant → après | Nœuds créés aujourd'hui | Nœuds des cartes qui reviennent |
|---|--:|--:|--:|
| `r` | 43 → 42 | 1 063 | 0 |
| `ro` | 42 → 11 | 295 | 0 |
| `rom` | 11 → 1 | 24 | 0 |
| `roma` | 1 → 1 | 24 | 0 |
| `rom` | 1 → 1 | 24 | 0 |
| `ro` | 1 → 11 | 295 | 261 |
| `r` | 11 → 42 | 1 063 | 737 |
| (vide) | 42 → 43 | 1 087 | 23 |
| **Total** | | **3 875** | **1 021** |

Une liste à clés (chaque carte reconnue par son identifiant) descendrait à 1 021 nœuds créés si elle jette les cartes filtrées, et à 0 si elle les garde de côté.

**Un changement de tri** garde les mêmes 43 cartes et ne change que leur ordre :

| Tri demandé | Nœuds créés aujourd'hui | Attributs posés | Nœuds à créer en théorie | Déplacements minimaux |
|---|--:|--:|--:|--:|
| Nombre de critiques | 1 087 | 795 | 0 | 8 |
| Plus récents | 1 087 | 795 | 0 | 33 |
| Plus anciens | 1 087 | 795 | 0 | 39 |
| Titre | 1 087 | 795 | 0 | 33 |
| Note | 1 087 | 795 | 0 | 17 |

Les tris sont joués dans cet ordre, chacun à partir du précédent. « Déplacements minimaux » = 43 moins la plus longue suite de cartes déjà dans le bon ordre.

Ces deux tableaux donnent une cible vérifiable par un test automatique : **0 nœud créé pour un tri**, et pas plus de déplacements que la dernière colonne.

## 2. Le travail par tranches

`parTranches()` est branché sur le catalogue de la démonstration des critiques, sa seule vue qui soit une longue boucle : 43
cartes, 949 nœuds. Douze cartes sont posées avec la page, les autres après la première image. On ne tranche qu'à l'arrivée : un retour, un
rechargement, un filtre ou une page cachée gardent la construction d'un bloc, pour la place et le focus.

**Ce que ce paragraphe montre, et rien de plus : trancher ne réduit pas le temps de JavaScript.** Il ne montre pas que la page y gagne pour la
personne : le travail par tranches vise les tâches longues du navigateur, et l'instrument employé ici ne voit ni style, ni mise en page, ni
peinture.

Mesuré sous Node 18, dans le faux DOM des essais, médiane de 31 constructions après 10 de chauffe. Le script de mesure n'est pas dans le dépôt :
ces chiffres ne peuvent pas être rejoués d'ici.

| Catalogue | Cartes au premier écran | Premier écran posé | Toutes les cartes posées |
|---|--:|--:|--:|
| D'un bloc | 43 | 7,0 ms | 8,2 ms |
| Par tranches | 12 | 5,8 ms | 26,5 ms |

La dernière colonne ne compare pas la même chose : les 26,5 ms comptent les pauses rendues au navigateur entre les tranches, pas du travail en
plus.

**Le gain sur le JavaScript est négligeable.** Les tâches de 123 à 166 ms relevées au §4 de [`TRANSITIONS.md`](TRANSITIONS.md) viennent surtout
du navigateur (style, mise en page) ; l'effet de 12 cartes au lieu de 43 n'y a pas été mesuré. Pour conclure, il
faudrait la durée de la plus longue tâche dans un navigateur, avant et après, avec un script rangé dans le dépôt.

Les listes courtes (24 cartes par page) restent construites d'un bloc.

Poids après ce branchement, JavaScript livré des critiques, en brotli : 93 851 → 94 673 (`tranches.js` 421, `app.js` 305, `mouvement.js` 96).

## 3. Les mouvements

Rejouable : `node outils/mesurer-mouvements.js --fois 3`. Un vrai clic sur « Rejouer », une seconde et demie d'observation ; médianes de trois
passages, Edge 159.0.4402.78 sans fenêtre, sur un i5-9300H **chargé par d'autres programmes**.

| Mouvement | Réponse au clic, ms | Plus long écart entre deux images, ms | Images perdues | Tâches de plus de 50 ms | Mises en page | Calculs de style | Fil principal, ms |
|---|--:|--:|--:|--:|--:|--:|--:|
| au repos | 0 | 9,1 | 0 | 0 | 0 | 0 | 149,4 |
| `personnalites` | 32 | 16,6 | 0 | 0 | 2 | 15 | 186,6 |
| `voyage` | 40 | 25 | 0 | 0 | 45 | 65 | 397,6 |
| `sens-du-passage` | 32 | 16,6 | 0 | 0 | 8 | 66 | 293,5 |
| `liste-vivante` | 0 | 8,8 | 0 | 0 | 7 | 46 | 199,9 |
| `entre-et-sort` | 16 | 8,9 | 0 | 0 | 3 | 3 | 146,9 |
| `revelation` | 16 | 8,9 | 0 | 0 | 2 | 34 | 164,9 |
| `barre-de-lecture` | 16 | 9,5 | 0 | 0 | 2 | 28 | 191,7 |
| `entete` | 16 | 8,7 | 0 | 0 | 2 | 12 | 186,1 |
| `profondeur` | 24 | 8,9 | 0 | 0 | 2 | 40 | 198,6 |
| `cadrage` | 24 | 9,4 | 0 | 0 | 2 | 14 | 207,2 |
| `ressorts` | 24 | 8,9 | 0 | 0 | 3 | 115 | 249,8 |
| `appui` | 24 | 9,6 | 0 | 0 | 3 | 60 | 238,1 |
| `curseur` | 16 | 9,4 | 0 | 0 | 3 | 43 | 190,8 |
| `retour` | 24 | 9,1 | 0 | 0 | 3 | 46 | 192 |
| `glisser-pour-fermer` | 24 | 9,6 | 0 | 0 | 2 | 3 | 168,6 |
| `tirer-une-ligne` | 16 | 8,8 | 0 | 0 | 2 | 2 | 196,1 |
| `boutons` | 16 | 9,3 | 0 | 0 | 2 | 10 | 180,8 |
| `carte` | 32 | 9,1 | 0 | 0 | 2 | 17 | 185,3 |
| `champ` | 16 | 8,9 | 0 | 0 | 2 | 16 | 197,5 |
| `interrupteur` | 24 | 16,7 | 0 | 0 | 2 | 22 | 199 |
| `panneau` | 24 | 16,7 | 0 | 0 | 29 | 46 | 349,3 |
| `bulle` | 16 | 8,9 | 0 | 0 | 6 | 5 | 184,2 |
| `fenetre` | 64 | 41,7 | 1 | 0 | 3 | 47 | 322,1 |
| `attente` | 24 | 9 | 0 | 0 | 3 | 65 | 241 |
| `vide` | 0 | 9,3 | 0 | 0 | 3 | 6 | 216,2 |
| `couleurs` | 24 | 9 | 0 | 0 | 2 | 3 | 190 |
| `sens` | 24 | 8,9 | 0 | 0 | 2 | 2 | 179,6 |
| `textes` | 24 | 9,1 | 0 | 0 | 2 | 3 | 202,5 |
| `mesures` | 16 | 9,7 | 0 | 0 | 2 | 42 | 215,5 |
| `durees` | 24 | 8,9 | 0 | 0 | 3 | 87 | 251,3 |
| `bascule` | 56 | 33,3 | 1 | 0 | 3 | 8 | 232,4 |

- « Réponse » : du clic à l'image suivante, à 8 ms près ; 0 veut dire « moins de 16 ». « Images perdues » : les écarts de plus de 25 ms. « Fil principal »
  compte aussi l'observation : la page au repos en prend déjà 149.
- **Tout répond en 64 ms ou moins**, et aucune tâche ne dépasse 50 ms. Le seuil d'une bonne réponse est de 200 ms.
- **Deux perdaient une image**, `fenetre` et `bascule`. La cause, tracée ensuite (`--trace`) : pas le dessin, le calcul de style. Sur les 800
  éléments de cette page, le refaire partout prend de 10 à 25 ms, et une image n'en dure que 8.
  - `bascule` : nous le faisions pour toute la page quand un seul morceau changeait de thème. Corrigé : 0,3 ms au lieu d'une vingtaine. Pour la page
    entière, il était fait deux fois avant la première image ; la seconde attend maintenant qu'elle soit montrée.
  - `fenetre` : c'est le navigateur, pas nous. `showModal()` rend tout le reste intouchable, donc repasse sur tout le reste (679 éléments ici). Le retard
    tombe au clic, avant que rien ne bouge. Remesuré : réponse 32 ms, plus long écart 24,9 ms. Il grandit avec la page ; s'en passer retirerait la garde du clavier. Laissé.
  - Le reste vient de la machine : la page **au repos** perd parfois elle aussi une image. D'où la colonne « au clic » de l'outil.
    Il ferme aussi la fenêtre entre deux passages : un sur deux mesurait sa sortie.
- **D'une page à une autre** (`entre-deux-pages`, absent du tableau : la page mesurée disparaît). Du clic à la première image de la page suivante, sans
  latence, médianes de onze : 52 et 57 ms avec le passage, 48 et 50 sans. Ensuite, aucun écart de plus de 9 ms.
- **Deux refont la mise en page à chaque image**, `voyage` (un cadre qui change de taille, dans la transition de vue) et `panneau` (ce qui est dessous
  doit descendre). C'est voulu, et cela tient.
- Ni Firefox, ni Safari, ni un téléphone n'ont été mesurés.

## 4. Le budget

Les plafonds sont dans `outils/budget.js`, un seul endroit. Un plafond n'est pas un but, c'est une alarme : pour le relever, on change le nombre et
l'on écrit ici pourquoi.

**Gardé à chaque commit** (`node --test essais/budget`) : des octets et des gestes comptés, qu'une machine lente ou rapide ne change pas. L'essai
des poids échoue aussi si l'on tombe à moins de 80 % du plafond : c'est qu'il faut le baisser.

| Mesure | Relevé | Plafond |
|---|--:|--:|
| Noyau sans `svg.js`, en brotli, sans commentaires | 7 038 | 7 200 |
| `svg.js`, idem | 732 | 760 |
| Le petit exemple au premier affichage, page et style compris, idem | 11 387 | 11 550 |
| La page des recettes, idem | 24 452 | 25 000 |
| Requêtes et vagues du petit exemple | 12 et 1 | 12 et 1 |
| Mille lignes : changer un nom | 1 texte récrit | exactement cela |
| Mille lignes : en échanger deux, en ajouter une, en retirer une | 2 déplacements, 4 nœuds, 1 retrait | exactement cela |
| Mille valeurs, une change | 1 relecture | exactement cela |
| Mille allers et retours entre deux pages | 0 nœud, 0 écouteur de plus | 0 |
| Cinquante mille mises à jour et mille vues, tas de Node | 0, à 290 Ko de bruit près | 600 Ko |

**Plafonds relevés une fois.** Une seule cause : le thème sombre par défaut avec son bouton, que ces pages n'avaient pas. Le script d'ouverture (299 octets, sans lui une page claire s'ouvrirait sur un éclair sombre), `recettes/theme.js`, le bouton et ses styles.

| Page | Avant | Après | Écart | Plafond, avant puis après |
|---|--:|--:|--:|--:|
| Le petit exemple, octets | 10 649 | 11 387 | + 738 | 10 800, 11 550 |
| Le petit exemple, requêtes | 10 | 12 | + 2 | 10, 12 |
| Les recettes, octets | 23 762 | 24 452 | + 690 | 24 400, 25 000 |

Les quatre mouvements ne coûtent rien ici : le noyau, `svg.js` et ces deux pages ne les chargent pas. La page qui les montre, `exemple/carnet.html`, pèse
32 555 octets en 34 requêtes et 6 vagues, faute de `modulepreload` ; elle n'a pas de plafond.

Le noyau dépasse les **4 Ko** visés au départ : 7,0. Le plafond garde l'existant, il ne valide pas la cible.

**Gardé à la demande** (`node outils/mesurer-budget.js`, trois à cinq minutes) : ce qui demande un vrai navigateur. L'outil sort en erreur si une ligne
dépasse. Les plafonds valent à peu près deux fois le relevé, pour qu'une machine occupée ne les déclenche pas.

Edge 159.0.4402.78 sans fenêtre, i5-9300H, médianes ; deux séries le même jour.

| Mesure | Relevé, ms | Plafond, ms |
|---|--:|--:|
| Premier rendu | 1 260 et 1 792 | 3 000 |
| Contenu principal | 1 600 et 2 176 | 3 500 |
| Fabriquer mille lignes | 48 et 50 | 100 |
| Changer une ligne parmi mille | 1,7 et 1,6 | 4 |
| Changer mille lignes | 22 et 21 | 50 |
| Inverser mille lignes | 38 et 39 | 80 |

| Geste répété | Tours | Nœuds de plus | Écouteurs de plus | Ko de plus |
|---|--:|--:|--:|--:|
| exemple : changer de page | 300 | 0 | 0 | 78 |
| exemple : cocher, décocher | 1 000 | 0 | 0 | 2 |
| exemple : cacher, montrer | 1 000 | 0 | 0 | 29 à 70 |
| recettes : changer d'onglet | 300 | 0 | 0 | 67 à 130 |
| recettes : ouvrir, fermer un mot | 1 000 | 0 | 0 | 5 à 12 |
| mouvements : changer de thème | 300 | de -5 à 5 | 0 | 22 |
| témoin : une fuite exprès | 300 | 300 | 300 | 13 |

Plafonds : 30 nœuds (le bruit du navigateur ; une vraie fuite en laisserait 300), 0 écouteur, 200 Ko.

- Une troisième série, sur la même machine moins chargée : premier rendu 940 ms, contenu principal 1 424, mille lignes 40,8, une ligne 1,7 ; aucune fuite.
- « Premier rendu » : petit exemple, processeur ralenti quatre fois, 150 ms d'attente par réponse et 200 Ko/s, sources avec leurs commentaires. C'est un
  téléphone **imité**, pas un téléphone. Les 1,2 s visées au départ pour le contenu principal ne sont pas atteintes ici.
- Les temps d'une mise à jour comptent le calcul, le style et la mise en page, pas la peinture ; processeur à pleine vitesse.
- La mémoire est comptée par le navigateur après son ramasse-miettes. Un témoin (une fuite écrite exprès) prouve que l'outil la verrait.
- Aucune fuite trouvée : ni écouteur resté accroché, ni nœud détaché retenu.
- Les quelques Ko de plus se stabilisent : sept séries de 300 changements d'onglet donnent 1 337, 1 347, 1 358, 1 356, 1 359, 1 361 et 1 367 Ko.

## 5. L'accessibilité

`node outils/auditer-acces.js` ouvre douze vues (exemple, transitions, recettes, mouvements, le carnet et une fiche, un lieu) dans Edge, dans les deux thèmes, à 1 280 et à 320
points. Il mesure les contrastes sur le vrai fond, les cibles, les noms et les rôles, le parcours à la touche Tab dans les deux sens, le
débordement et le mouvement réduit. Les défauts corrigés sont gardés sans navigateur par `essais/accessibilite`.

| Défaut trouvé | Critère | Correction |
|---|---|---|
| Bord des champs trop pâle : 1,3 à 1,8 au lieu de 3 (exemple et recettes, deux thèmes) | 1.4.11 | un jeton `--bord`, de 3,4 à 4,5 |
| À 320 points, le petit exemple débordait de 16 | 1.4.10 | la colonne du champ peut rétrécir |
| Retirer une ligne, ou cocher une ligne qui se cache : le focus retombait en haut de la page | 2.4.3 | il passe à la voisine, sinon au titre |
| Glossaire : un mot dans l'étiquette d'un champ ne s'ouvrait pas au toucher (le champ prenait le focus) | 1.4.13, et l’usage au doigt | le clic du mot ne va plus au champ |
| Le titre du document ne suivait pas la page | 2.4.2 | il change avec elle |
| « Revenir à l'étagère » 22 points de haut, un curseur aussi | 2.5.8 | 44 |
| Carnet : le nom des cartes de côté du défilé, à demi transparentes : 3,4 en clair | 1.4.3 | plus d'opacité, la taille suffit |
| `.se-revele` : un texte arrêté à mi-chemin du défilement était pâle | 1.4.3 | plus de fondu, il grandit seulement ; `reveler()` aussi |
| Carnet : la fenêtre citait un titre absent avant la première ouverture | 4.1.2 | l'attribut vient avec le titre |
| Défilé : à 320 points, les points du navigateur faisaient moins de 44 de large | notre règle des 44 | ils prennent toute la ligne, les boutons passent dessous |
| Liens de navigation, marque, curseur, mot dans une étiquette : de 26 à 31 points | notre règle des 44 | 44 |

Ce que l'outil ne voit pas : un vrai lecteur d'écran, Firefox et Safari, un vrai doigt, le texte agrandi à 200 %, le mode « contraste élevé » de
Windows. Il mesure les couleurs sans mouvement, puis une seconde fois en faisant défiler la page par pas de 120 points. Les fondus lancés par
une horloge (moins d'une demi-seconde) ne sont pas mesurés.

## 6. La solidité

`essais/navigateur/solidite.js`, joué sous Node et dans Edge : chaque élément permis garde un texte en texte ; du JSON prend la place des propriétés ou
des enfants. Aucun élément, aucun attribut, aucun écouteur de plus.

**Ce que le noyau laisse au site**, parce que lui seul connaît ses données :

- les adresses https venues d'une donnée (hameçonnage, image qui piste) : resserrer `href` et `src` dans sa table ;
- les adresses du site qui agissent quand on les suit (`/deconnexion`) : le serveur n'agit que sur un POST ;
- les signes invisibles ou qui retournent la lecture : à nettoyer en entrant ;
- les classes venues d'une donnée : elles peuvent imiter ou cacher un morceau de page ;
- la longueur des textes et des listes : à borner en entrant ;
- la forme des données : un objet JSON à la place d'un texte peut faire tomber la vue (il ne s'exécute pas) ;
- les nœuds que le site fabrique lui-même, et la politique de sécurité de sa page : `trusted-types 'none'` reste le second verrou.
