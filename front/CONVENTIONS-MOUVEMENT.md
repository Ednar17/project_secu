# Conventions des mouvements

Pour qui ajoute un mouvement ou un jeton à Nervure. Une page, à lire avant d'écrire. Les sources sur les
transitions sont dans [`TRANSITIONS.md`](TRANSITIONS.md).

## Où vont les fichiers

`noyau/` ne change pas pour un mouvement. Tout vit à côté, dans `mouvements/`, et se prend morceau par morceau.

| Famille | Ses fichiers |
|---|---|
| les passages | `mouvements/passages.css`, `mouvements/sortir.js`, `transitions/*`, `exemple/vignettes/passages.{js,css}`, `essais/mouvements/passages.test.js`, `essais/transitions/*` |
| le défilement et les gestes | `mouvements/defilement.css`, `mouvements/ressort.js`, les autres `mouvements/*.js` de gestes, `exemple/vignettes/defilement.{js,css}`, `essais/mouvements/defilement.test.js` |
| les jetons et les pièces | `mouvements/jetons.css`, `mouvements/elements.css`, leurs `mouvements/*.js`, `exemple/vignettes/elements.{js,css}`, `essais/mouvements/{jetons,elements}.test.js` |

## Nommer

En français, en minuscules, sans accent, avec des tirets.

- **Un mouvement** est une classe qui dit ce que fait l'élément : `.entre-et-sort`, `.se-revele`, `.en-cascade`, `.panneau`, `.bulle`. Pas son moyen
  (`.fade-in`), pas son apparence.
- **Des images-clés** commencent par `nervure-` : `@keyframes nervure-entrer`. Leur nom est global.
- **Un jeton** : famille, puis rôle. `--duree-entree`, `--courbe-sortie`, `--pas-court`, `--espace-4`, `--rayon-moyen`, `--ombre-…`, `--texte-…`,
  `--couleur-accent`. Ceux qui sont déjà dans `jetons.css` gardent leur nom : leurs valeurs peuvent changer, on peut en ajouter.
- Un ressort est une paire : `--courbe-ressort-…` et `--duree-ressort-…`.
- **Une fonction** est un verbe à l'infinitif, en français : `sortir()`, `glisser()`.

## Écrire une feuille

1. La première ligne est toujours `@layer nervure.jetons, nervure.mouvements, nervure.demonstration;`. Les règles vont dans `nervure.mouvements` ; celles d'une
   vignette, dans `nervure.demonstration`. La feuille d'un site, hors calque, gagne alors sans `!important`.
2. Aucune durée, courbe ni couleur écrite à la main : un jeton. Un essai le vérifie.
3. On anime `translate`, `scale`, `rotate` et `opacity`. Autre chose se justifie en commentaire. Jamais de `will-change`.
4. La politique de sécurité interdit l'attribut `style` : depuis JavaScript, une classe, un attribut `data-`, `element.animate()` ou
   `element.style.setProperty()`.

## Tout couper

Un seul robinet : `--mouvement`, 1 ou 0. Il suit le système, et `data-mouvement="oui"` ou `"non"` sur `<html>` passe devant.

- **En CSS**, il n'y a rien à écrire si l'on emploie les jetons : durées et distances (`--pas-…`) sont déjà multipliées. Une opacité de départ
  s'écrit `opacity: calc(1 - var(--mouvement))`, une échelle `calc(1 - 0.05 * var(--mouvement))`. C'est indispensable pour une animation liée au
  défilement : elle n'a pas de durée, elle ne se coupe que par ses valeurs.
- **En JavaScript**, une fonction qui anime prend `{ permis = mouvementVoulu }` (`mouvements/reglages.js`) et le relit à chaque appel.
- **Coupé veut dire une seule chose : la page qu'on aurait une fois tout arrivé, tout de suite, et la même action faite.** Le départ de l'animation
  vaut alors son arrivée. On ne cache donc rien, on n'enlève rien, on ne remplace pas une scène par une autre. Ce que le doigt fait avancer lui-même
  (une barre de lecture, un curseur) continue de le suivre, sans ressort ni élan : ce n'est pas une animation, c'est une réponse.
- Aucune information ne passe par le seul mouvement.

## Ce qui se touche

Une seule règle : **44 points** (`--cible`), lien dans une phrase compris. La norme se contente de 24 et excepte ces liens-là ; nous non, parce
qu'un doigt ne sait pas qu'il est dans une phrase. Un bouton prend `min-block-size: var(--cible)` ; un lien dans un texte, la classe `.lien`, qui
agrandit ce qui se touche sans écarter les lignes. Deux liens l'un sous l'autre se recouvrent alors un peu : en faire une liste.

## Quand une phrase juge un écart

« Les avis sont partagés », « presque pareil » : la phrase tranche, donc elle a un seuil. Il est nommé dans le code, à un seul endroit, avec son unité ; il
est écrit à l'écran, près de la phrase ou dans son explication ; un essai joue la valeur juste en dessous, l'égalité et juste au-dessus. Sans seuil
écrit, donner les nombres et ne pas juger.

## Le repli

Le contenu d'abord, le mouvement par-dessus : sans la fonction, la page est juste, elle ne bouge pas.

- Une propriété inconnue est ignorée toute seule : c'est le meilleur repli. `@supports` seulement si la règle, sans sa voisine, cacherait quelque
  chose. Exemple : une opacité de départ à 0 va toujours *dans* `@supports (animation-timeline: view())`.
- En JavaScript, demander si la fonction existe, jamais quel est le navigateur. L'action passée a lieu une fois et une seule, même page
  cachée, même si l'animation est annulée ou n'arrive jamais.
- Dire le repli dans un commentaire, avec les navigateurs concernés. Seul Edge a servi aux mesures : Firefox et Safari se disent « non essayés ».

## Un essai

`essais/mouvements/<famille>.test.js`, avec `node:test`, sans navigateur (`outils/faux-dom.js`, `faux-ecran.js`, `faux-passage.js`). À couvrir pour chaque
fonction : le cas normal, le mouvement refusé, la page cachée, le navigateur qui ne sait pas, l'interruption en plein milieu, une faute dans
l'action. Il n'ouvre pas la page de démonstration : ces essais-là vont dans `essais/exemple/vignettes-<famille>.test.js`, parce que
la version figée n'emporte pas `exemple/`. Rien n'y dépend d'une attente juste : on attend que ce soit vrai, pas 120 ms. `essais/mouvements/feuilles.test.js` contrôle déjà les feuilles. Avant de rendre : `node --test essais/` en entier (une minute
environ).

## Une vignette

Dans `exemple/vignettes/<famille>.js`, un objet par mouvement dans le tableau `vignettes` ; le type est dans `vignette.js`.

```js extrait
{
  nom: 'panneau',                                    // l'ancre et la classe : .scene-panneau
  titre: 'Un panneau qui s’ouvre',
  phrase: 'Comme un tiroir : il s’ouvre juste assez pour ce qu’il contient.',
  comment: ['Ce qui bouge : …', 'Qui s’en charge : …', 'Sans cela : …'],
  monter(scene) {
    scene.append(…);                                 // avec el(), jamais de HTML en texte
    return () => { … };                              // « rejouer » : repart du début, même en plein milieu
  },
}
```

La scène fait 12 rem de haut au moins et doit tenir dans 18 rem de large. Elle marche au clavier, dans les deux thèmes, et ne bouge pas seule plus de cinq
secondes. Pour voir : `node outils/serveur.js --port 0`, puis l'adresse affichée suivie de `/exemple/mouvements.html`.
