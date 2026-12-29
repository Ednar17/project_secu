# Les transitions : ce qui saccade, ce que le navigateur sait faire, ce que nous en faisons

Changer d'écran, d'onglet ou de tri doit se lire sans effort. Ce document dit ce qui se passait dans les trois sites
qui ont servi de terrain (un site de critiques de films, un laboratoire de physique, une revue de presse), ce qui se fait de mieux, ce que fait le module `transitions/`, et ce qui a été mesuré. Le mode d'emploi est dans
[`COMMENT-CA-MARCHE.md`](COMMENT-CA-MARCHE.md#passer-dune-vue-à-lautre), les gestes de branchement dans
[`GUIDE-DE-PORTAGE.md`](GUIDE-DE-PORTAGE.md#les-transitions). Sources lues le 23 décembre 2026 ; la date donnée est celle du document.

## 1. Ce qui se passait dans les trois sites

Lu dans le code, puis regardé dans un navigateur.

| Changement | Ce qui se passait |
| --- | --- |
| Critiques : d'une page à l'autre | L'ancienne page disparaît d'un coup. La nouvelle part d'une opacité nulle et monte en 0,55 s, ses cartes à leur tour : un écran vide, puis un fondu. Le défilement repart de zéro au même instant |
| Critiques : ouvrir une fiche | La même chose, et rien ne relie la carte touchée à la grande affiche. L'anneau et les barres se remplissent pendant 1,6 s, par une propriété que le fil principal recalcule à chaque image |
| Critiques : trier | Les cartes sautent à leur nouvelle place. Rien ne dit laquelle est allée où |
| Laboratoire : changer d'onglet | Bascule sèche de `hidden`. Le texte remonte pendant 0,7 à 0,9 s, le ciel vire de couleur pendant 1,4 s : quatre dégradés plein écran repeints à chaque image. Les toiles de l'onglet se redessinent dans le même geste |
| Laboratoire : « Précédent » | Le site remonte en haut, le navigateur remet la place : selon l'ordre des deux, on arrive à l'un ou à l'autre |
| Revue : changer de rubrique ou de jour | Le panneau est remplacé, puis ses blocs réapparaissent depuis une opacité nulle, l'un après l'autre, en 0,55 à 0,75 s. Pendant ce temps les couleurs glissent (0,9 s) et l'œuvre de couverture entre (1,4 s) |

Aucun des trois n'a d'image ni de police qui arrive après coup : les affiches sont en CSS, les polices celles du système. Aucune
animation sans fin ne tourne pour rien : le laboratoire endort ses boucles, la revue suspend sa couverture hors de l'écran. Il restait une
exception, brève : à chaque rubrique, les lumières de la couverture glissaient pendant 1,6 s même quand elle n'est plus à l'écran.

**Ce que le code ne peut pas corriger.** Un navigateur ne donne aucune image à une page cachée, et y ralentit les minuteries : une fois
par seconde, et au pire une fois par minute après cinq minutes ([Chrome 88](https://developer.chrome.com/blog/timer-throttling-in-chrome-88) ;
[MDN, Page Visibility](https://developer.mozilla.org/en-US/docs/Web/API/Page_Visibility_API), 30 déc. 2025). Dans un panneau
replié ou derrière une autre fenêtre, rien ne peut donc bouger avec grâce, et rien ne le doit : la page doit être juste, tout de suite.
De même pour un PC chargé : le processeur et la carte graphique sont partagés, une image peut manquer sans faute du site. Le module fait
en sorte que ces cas-là se voient le moins possible ; il ne les supprime pas.

## 2. Ce qui se fait de mieux

**La transition de vue** (`document.startViewTransition`). Le navigateur photographie la page, laisse changer le DOM, puis fond la photo dans
la page vivante. Dans les versions courantes de Chrome, Edge, Safari et Firefox depuis octobre 2025
([MDN](https://developer.mozilla.org/en-US/docs/Web/API/Document/startViewTransition), 10 nov. 2026). La
[norme](https://drafts.csswg.org/css-view-transitions-1/) fixe les cas qui comptent ici :

- page cachée : l'animation est sautée, le changement a lieu quand même ;
- seconde transition : la première est sautée, et son changement a lieu d'abord ;
- deux éléments du même nom : l'animation est sautée ;
- entre la photo et le premier mouvement, l'affichage est suspendu : tout ce que fait le changement se paie là. Il faut
  [charger avant](https://developer.chrome.com/docs/web-platform/view-transitions/same-document) (25 sept. 2024).

**Un élément reconnu d'une vue à l'autre** porte le même `view-transition-name` avant et après. Le navigateur anime alors sa place et sa
taille ; la taille se recalcule sur le fil principal, à garder pour un ou deux éléments.

**Sous une politique stricte.** `style-src 'self'` refuse l'attribut `style` et une balise `<style>`, pas `element.style.setProperty(…)`
([MDN](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Content-Security-Policy/style-src), 15 déc. 2025). La norme des transitions
ne dit rien de cette politique ; essayé dans Edge 159 sous celle des sites (`trusted-types 'none'` compris) : nom posé, transition
animée, `Element.animate()`, aucune violation. Le témoin, `setAttribute('style', …)`, est bien refusé.
En revanche, `element.style.cssText = …` et `adoptedStyleSheets` **passent** sans violation (mesuré dans Chrome 156, le 25 décembre 2026) :
cette politique n'arrête pas un script qui écrit des styles. Le noyau n'emploie pas `cssText`, et un essai l'y interdit.

**FLIP**, le procédé d'avant, et le bon pour une liste : mesurer, changer, mesurer, puis animer seulement un déplacement
([Paul Lewis](https://aerotwist.com/blog/flip-your-animations/), 11 févr. 2015). `transform` et `opacity` sont les deux propriétés à préférer
([web.dev](https://web.dev/articles/animations-guide)). Contrairement à la transition de vue, le reste de la page n'est jamais suspendu.

**Céder la main.** Une tâche de plus de 50 ms retient les clics ; on la coupe, par tranches et non à chaque élément
([web.dev](https://web.dev/articles/optimize-long-tasks), 19 déc. 2024). `scheduler.yield()` reprend avant les autres travaux en attente ; Safari ne
l'a pas ([MDN](https://developer.mozilla.org/en-US/docs/Web/API/Scheduler/yield), 25 sept. 2025), une minuterie le remplace.

**La place et le focus.** `history.scrollRestoration = 'manual'` rend la main au site
([MDN](https://developer.mozilla.org/en-US/docs/Web/API/History/scrollRestoration), 23 mai 2025). C'est nécessaire dès que la vue change après l'annonce
du retour : le navigateur remettrait la place sur l'ancienne vue.

**Le mouvement réduit.** Ce qui gêne est le déplacement, pas un changement d'opacité ou de couleur
([WCAG 2.3.3](https://www.w3.org/WAI/WCAG22/Understanding/animation-from-interactions.html), 16 sept. 2025). Nous coupons tout de même le fondu : les trois sites
promettent « rien ne bouge » à qui le demande.

**`content-visibility: auto`** laisse le navigateur sauter ce qui est loin de l'écran ([MDN](https://developer.mozilla.org/en-US/docs/Web/CSS/content-visibility),
10 nov. 2026). Les critiques s'en servent déjà pour leurs affiches ; rien à ajouter.

**Écarté, et pourquoi.**

- *Précharger au survol.* Les trois sites sont chacun une seule page, dont tous les modules sont déjà annoncés : il n'y a rien à aller
  chercher. Les [règles de spéculation](https://developer.mozilla.org/en-US/docs/Web/API/Speculation_Rules_API) (13 nov. 2026) valent pour des
  pages séparées. Seule l'édition d'un autre jour de la revue est lue à la demande.
- *Les types de transition* (`types`), pour un aller et un retour différents : absents de Firefox 144, et un fondu n'a pas de sens.
- *Les transitions limitées à un élément* ([Chrome 147](https://developer.chrome.com/docs/css-ui/view-transitions/element-scoped-view-transitions),
  27 mars 2026) : un seul navigateur, et nos vues changent aussi de défilement.
- *La Navigation API*, disponible partout depuis janvier 2026 ([MDN](https://developer.mozilla.org/en-US/docs/Web/API/Navigation_API), 14 janv. 2026) :
  elle ferait le cœur d'un routeur, mais les trois sites ont le leur, essayé.

## 3. Ce que fait le module

Hors du noyau, qui ne le connaît pas : un site qui n'en veut pas ne charge rien de plus.

| Fichier | Ce qu'il garantit |
| --- | --- |
| `passer.js` | Le changement a toujours lieu, une seule fois, dans l'ordre des demandes. En fondu si le navigateur sait, si la page est visible et si la personne l'accepte ; tout de suite sinon. Passé 200 ms sans photo, il change sans attendre. Une faute dans le changement revient à qui l'a demandé, jamais dans la console |
| `arriver.js` | La place d'un coup, puis le focus, qui ne la défait pas ; un titre le reçoit sans entrer dans le chemin de la touche Tab. `creerPlaces()` retient le défilement par entrée de l'historique, pas par adresse. `creerAnnonceur()` parle quand le focus ne bouge pas |
| `glisser.js` | FLIP pour une liste : les lignes visibles seulement, toutes les mesures d'un côté et toutes les écritures de l'autre. Un tri en plein trajet repart d'où en est la carte |
| `tranches.js` | `parTranches()` cède la main toutes les 10 ms, abandonne une vue quittée, ne cède rien sur une page cachée. `reposerSiCachee()` suspend les animations quand on ne regarde pas |
| `voyager.js` | Depuis le 27 décembre : le même trajet sans transition de vue, par des mesures. Un voyage dépassé ne touche plus la page |
| `finir.js` | Savoir qu'une animation est finie, même ralentie, même gelée par une page cachée |
| `transitions.css` | Fondu de 240 ms, trajet de 320 ms (180 et 240 avant le 27 décembre, durées des mesures du §4), pris dans les jetons quand ils sont là ; une même courbe pour les deux photos : ce qui est pareil des deux côtés ne clignote pas. Un clic pendant le fondu va à la nouvelle vue |

**Les choix qui se discutent.**

- *Toute la page se fond, sauf l'élément partagé.* Nommer le contenu à part ferait glisser un bloc de plusieurs écrans de haut dès que le
  défilement change.
- *Le nom d'un partage est écrit dans le code*, jamais tiré d'une donnée, et contrôlé : `affiche`, pas `affiche-parasite-2019`. Un seul
  élément le porte à la fois, posé juste avant la photo, retiré juste après. Une donnée ne peut donc ni l'invalider ni le doubler.
- *`data-passage` sur `<html>`*, posé au premier fondu : la feuille du site y coupe ses propres entrées. Sans cela, la nouvelle vue se
  fondrait vers un contenu encore transparent.
- *200 ms d'attente au plus.* Dans nos mesures, la photo est prise entre 5 et 55 ms après la demande. Au-delà de 200, on préfère un
  changement sec à une page qui ne répond pas.

La démonstration : `node outils/serveur.js`, puis `http://localhost:8451/exemple/transitions.html`.

**Entre deux pages séparées** (27 décembre 2026) : `entre-pages.css` et `entre-pages.js`, pour un site qui change vraiment de page. Aucun des trois n'en est là :
ils tiennent chacun dans une page et gardent `passer()`. Le mode d'emploi est dans
[`COMMENT-CA-MARCHE.md`](COMMENT-CA-MARCHE.md). Ce que les deux lignes de CSS ne disent pas, et que l'essai avec 60 ms de latence a montré : si une autre
feuille arrive avant celle qui demande le passage, Edge 159 y renonce. Et `navigation.activation` tait l'adresse quittée quand le site envoie
`Referrer-Policy: no-referrer`, comme les nôtres : la page qui part laisse donc son adresse dans la mémoire de l'onglet, lue une fois et effacée.

## 4. Les mesures

Le 23 décembre 2026, Edge 159 sans fenêtre, 850 points de large, sur un i5-9300H chargé par d'autres programmes.
Deux copies de chaque site, l'une telle quelle, l'autre avec les transitions, visitées à tour de rôle ; vrais clics, trace du navigateur.
Médianes de quatre ou cinq visites, en millisecondes, avant → après.

| Changement | Nouvelle vue lisible | Plus rien ne bouge | Plus longue tâche | Images perdues pendant le mouvement |
| --- | --- | --- | --- | --- |
| Critiques, accueil vers catalogue | 732 → 500 | 882 → 603 | 166 → 123 | 2 → 2 |
| Critiques, catalogue vers fiche | 550 → 459 | 1888 → 928 | 202 → 166 | 0 → 0 |
| Critiques, retour au catalogue | 88 → 266 | 0 → 368 | 40 → 39 | 3 → 7 |
| Critiques, trier | 36 → 143 | 187 → 258 | 17 → 18 | 2 → 2 |
| Critiques, accueil vers méthode | 435 → 421 | 743 → 521 | 169 → 139 | 0 → 1 |
| Laboratoire, accueil vers planètes | 166 → 314 | 1576 → 712 | 145 → 131 | 0 → 0 |
| Laboratoire, accueil vers laboratoire | 249 → 510 | 1670 → 936 | 229 → 205 | 0 → 0 |
| Laboratoire, laboratoire vers GPS | 129 → 346 | 1527 → 445 | 89 → 75 | 0 → 0 |
| Laboratoire, GPS vers étape 7 | 100 → 272 | 1505 → 367 | 100 → 107 | 0 → 0 |
| Revue, rubrique depuis la couverture | 131 → 327 | 1538 → 1056 | 109 → 101 | 3 → 0 |
| Revue, rubrique dans le texte | 476 → 327 | 1727 → 814 | 100 → 110 | 2 → 2 |
| Revue, jour précédent | 376 → 326 | 1714 → 1793 | 42 → 36 | 17 → 8 |

« Lisible » : le nouveau contenu a au moins 90 % de son opacité. « Plus rien ne bouge » : fin de la dernière animation déclenchée par le
clic. « Pendant le mouvement » : les 300 ms qui suivent la pose de la nouvelle vue.

**Ce que ces nombres disent.**

- L'écran se pose plus tôt partout où des entrées s'enchaînaient : de 1,4 à 4 fois. Sur une fiche des critiques, une part du gain vient des
  barres, qui se remplissent maintenant en 0,6 s au lieu de 1,6. Changer de jour dans la revue ne se calme pas plus tôt : les lumières de
  la nouvelle couverture glissent 1,6 s, exprès.
- Le contenu est lisible plus tôt là où il partait d'une opacité nulle. **Il l'est de 100 à 260 ms plus tard là où il apparaissait d'un
  coup** : tout le laboratoire, le retour au catalogue, le tri, une rubrique ouverte depuis la couverture. C'est le prix d'un changement
  que l'œil peut suivre ; il reste sous la demi-seconde, sauf pour l'onglet Laboratoire (0,51 s).
- La réponse au clic ne se dégrade pas, à 8 ms près (la finesse de la mesure). Elle s'améliore nettement au laboratoire (accueil vers
  planètes : 184 → 40 ms jusqu'à l'image suivante), parce que l'ancienne vue reste affichée pendant le travail.
- **La plus longue tâche ne change presque pas** : construire une page reste un travail de 75 à 205 ms, au-dessus des 50 ms d'une tâche dite
  longue. Le fondu le cache, il ne le supprime pas.
- Sur la visite entière, le navigateur compte *plus* d'images perdues qu'avant dans les critiques et le laboratoire (0 à 3, puis 11 à 33) :
  ce sont celles où la photo est tenue pendant qu'on construit la page. Avant, il n'y avait rien à animer à ce moment-là. Pendant le
  mouvement lui-même, il en perd deux au plus, sauf au retour vers le catalogue (3 → 7) et en changeant de jour (17 → 8).

**Le poids**, sans commentaires et en brotli : `passer.js` 867 octets, `glisser.js` 605, `arriver.js` 499, `tranches.js` 421,
`transitions.css` 253. Soit 1 725 pour les critiques, 1 619 pour le laboratoire, 1 120 pour la revue. Servis avec leurs commentaires, comme
aujourd'hui : 4 330, 4 580 et 2 997. Le noyau, lui, n'a pas bougé : 6 771 octets.

## 5. Ce qui reste, et ce qui n'est pas vérifié

- **Les tâches longues.** Un onglet qui calcule occupe encore le fil principal environ 200 ms d'affilée à l'ouverture : ses calculs
  sont à sortir du fil ([`GUIDE-DE-PORTAGE.md`](GUIDE-DE-PORTAGE.md#le-dessin)).
- **Firefox et Safari** : rien n'y a été vu. Là où la transition de vue manque, le changement est sec, comme prévu et essayé.
- **Un téléphone, et un PC dont la carte graphique est déjà prise** : non mesurés.
- **Une page que le navigateur dit visible sans lui donner d'image** (vu dans une vue web repliée) : l'attente de 200 ms sert alors de filet. Cinq
  passages sur cinq ont changé la page, en 203 à 215 ms, place et focus justes.
