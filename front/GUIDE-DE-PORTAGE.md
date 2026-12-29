# Guide de portage de Nervure

Comment passer un site écrit à la main sur Nervure, vérifier que rien n'a cassé, et savoir où s'arrêter. « Le noyau », dans
ce guide, c'est Nervure. Pour lui-même, lire d'abord [`COMMENT-CA-MARCHE.md`](COMMENT-CA-MARCHE.md).

L'image : changer les pièces d'une voiture qui sert tous les jours. On la photographie, on change une pièce, on démarre. Si elle
démarre comme avant, on passe à la suivante. Si elle tousse, on remet l'ancienne.

La méthode a été jouée sur trois sites sans dépendance ; [`terrain/`](terrain/) en garde un, avant et après.

## Ce qu'on y gagne

**Un site ne s'ouvrira pas plus vite grâce au noyau.** Il pèse environ 7 Ko une fois compressé, et il s'ajoute au reste. Ce qu'il apporte est
ailleurs : une vue qui change ne refait que ce qui change, et chaque attribut passe par une liste blanche. Une page qui ne bouge pas après son
affichage n'y gagne que l'unité de la fabrique.

Un gain plus grand attend, sans noyau : **livrer sans les commentaires**. `outils/epurer.js` sait le faire sans rien changer d'autre au code.

## Deux voies

**Voie A, pour tout site : le point zéro et une seule fonction `el()`.** Un geste mécanique : la même page, les mêmes appels, une
seule fabrique d'éléments, relue et essayée une fois pour toutes. C'est l'étape 1. L'étape 2 fait pareil avec le dessin. Le point zéro,
c'est aussi compresser, retirer les commentaires et annoncer les modules à la livraison : cela ne demande pas le noyau.

**Voie B, une vue à la fois, là où un gain se mesure : les vues vivantes.** Une vue qui se redessine entière à chaque geste devient une
vue dont seuls les trous bougent.

Pour savoir si une vue mérite la voie B, trois questions :

1. Change-t-elle après son affichage ? Un article, une fiche, une page de méthode : non. **Les laisser comme elles sont.**
2. Que recrée-t-elle, et que perd-on au passage : le focus, le défilement, un rideau ouvert, une animation en cours ?
3. Combien de retouches à la main lui restent (`node ../nervure/outils/retouches.js front/*.js`) ? Chacune est une occasion
   d'oublier.

Non, rien, presque aucune ? S'arrêter à la voie A est une bonne réponse.

## Avant de commencer : la photo

1. **Les essais du site**, verts, et leur nombre noté.
2. **Le poids** : `node ../nervure/outils/peser.js site`. L'outil veut le dossier qui contient `index.html`.
3. **Une empreinte par page.** Ouvrir le site dans un navigateur, coller `essais/navigateur/photo.js` dans la console sans sa dernière
   ligne, puis `await photographier(['#/', '#/catalogue'])` avec toutes les ancres du site, et garder la réponse. Mouvements coupés,
   même taille de fenêtre. Deux empreintes égales : la page montre la même chose, champs, focus et toiles compris. Deux
   différentes : `enLignes()` dit quelle ligne regarder. Une durée affichée, une marque posée au défilement, ou
   la classe d'un fondu d'entrée peut changer d'une visite à l'autre sans que rien ne soit cassé : la
   retirer des deux côtés avant de prendre l'empreinte.
4. **Pour un dessin tiré d'une graine**, un essai qui garde l'empreinte de l'ancien générateur, écrit *avant* de le remplacer :

```js
const ancien = (jour) => [0, 1, 2].map((rang) => rangDe(`${jour} ${rang}`, 100));  // le générateur du site
const garder = (generateur) => empreinte(JSON.stringify(['2026-12-21', '2026-12-22'].map(generateur)));
garder(ancien);                    // → 3205456557
```

Le nombre se fige dans l'essai. Le nouveau générateur devra le rendre aussi.

## Les gestes

Depuis le dossier du site, un commit par étape. `<servi>` est le dossier où le site range ses modules.

```text
cp -r ../nervure/version-figee front-maison                le colis : noyau, dessin, essais, documentation
node front-maison/outils/poser.js <servi> [modules]        copie noyau/ dans le dossier servi, et les modules nommés
```

1. **La fabrique.** La fonction `el()` du site devient une enveloppe d'une ligne autour de celle du noyau ; aucun appel ne change.
2. **Le dessin**, s'il y en a : le hasard à graine, puis une seule boucle d'images.
3. **Les vues vivantes**, une à la fois, là où un gain se mesure.

Après chaque étape : les essais du site et ceux du noyau, la photo d'après, et le commit.

## Correspondance

| Dans les sites | Avec le noyau | À savoir |
| --- | --- | --- |
| `el(nom, proprietes, enfants)`, `noeud(balise, attributs, ...enfants)`, `el(doc, nom, attributs, ...enfants)` | `creerGabarits(table, typographie, siRefuse).el` | garder la fonction du site comme une enveloppe d'une ligne : aucun appel ne change. `doc` ne sert plus |
| la liste blanche d'attributs | la table, un nom et sa règle : une liste, une forme (`/^…$/`), ou une fonction qui dit vrai ou faux | partir de `REGLES`, ou de la sienne seule si elle est plus stricte |
| `estUrlSure()`, `lienPermis()` | la règle `href` de la table | elle s'applique aussi aux valeurs liées |
| `insecables()`, `insecable()`, `typographier()` | le deuxième argument de `creerGabarits` | appliquée à chaque texte, fixe ou vivant |
| `dire(noeud, texte)`, `ecrire(noeud, texte)` | `texte: () => …` | le noyau n'écrit que si le texte change : une zone d'état ne se répète pas |
| `noeud.hidden = …`, `setAttribute('aria-…', …)`, `classList.toggle(…)` | `hidden: () => …`, `'aria-…': () => …`, `classe: () => …` | sur un élément déjà dans la page : `lier(noeud, { … })` |
| `liste.replaceChildren(...)` | `liste(source, { cle, rendre })`, `si(condition, alors, sinon)` | `cle` : ce qui ne change jamais, un identifiant plutôt qu'un rang |
| `numeroDeRendu`, « si une autre page a été demandée, sortir » | `scene(vue)` rend `montrer(charger, dessiner, secours)` | `montrer` répond `false` à une vue dépassée |
| `window.addEventListener(…)` jamais retiré | `ecouter(window, { … })` dans une portée | retiré avec elle |
| `new CustomEvent('apparence')`, et ceux qui l'écoutent | un signal exporté par un module | qui le lit le suit, sans s'inscrire |
| `requestAnimationFrame(image)` | `animer(visible(section), (duree, instant) => …)` | en secondes, pas en millisecondes |
| « pas plus d'une image toutes les 31 ms » | `{ cadence: 30 }` | |
| `prefers-reduced-motion` et le bouton du site | le signal `mouvement` | le bouton y écrit |
| `preparer(toile)`, `resize`, repeindre tout | `peindre(toile, dessiner)` | la toile dort tant que rien de ce qu'elle lit ne change |
| `getComputedStyle(…)` et son cache de couleurs | `teintes(element, apparence)` | rien à déclarer depuis la 2.2.0 : `light-dark()` et `oklch()` sont calculés pour le thème de l'élément |
| `empreinte`, `graineDe`, `tirage`, `hasard` | `empreinte`, `rangDe`, `hasard` de `hasard.js` | même graine, même suite que les trois sites |
| `new Worker(new URL(…))` | `recettes/travailleurs.js` | seulement si le site porte une politique « Trusted Types » |

## Rendre une vue vivante

On ne réécrit pas la vue. On choisit la partie qui se refait pour rien, et on ne touche qu'à elle. Avant, dans le catalogue de
`terrain/` :

```js extrait
function appliquer() {
  const trouves = classement.filter(correspond).sort(tri.comparer);
  dire(compteur, `${trouves.length} œuvres`);
  resultats.replaceChildren(grilleDOeuvres(trouves));      // 43 cartes jetées, 43 cartes refaites
}
```

Après, `appliquer()` garde sa place et son compteur. La grille devient un élément qui vit seul, et `appliquer()` lui dit quoi montrer :

```js
const oeuvres = [{ id: 'dark', titre: 'Dark', note: 8 }, { id: 'roma', titre: 'Roma', note: 9 }, { id: 'yi-yi', titre: 'Yi Yi', note: 7 }];
const montrees = signal([]);
const { valeur: grille } = portee(() => el('ul', { classe: 'grille' }, liste(montrees, {
  cle: (oeuvre) => oeuvre.id,
  rendre: (oeuvre) => el('li', {}, [oeuvre.regarder().titre, si(() => oeuvre.lire().mention,
    () => el('span', { texte: () => oeuvre.lire().mention }))]),
  reserve: Infinity,
})));
const compteur = el('p');
document.body.append(compteur, grille);
function appliquer(recherche, avecLaNote = false) {
  const trouves = oeuvres.filter((o) => o.titre.includes(recherche)).sort((a, b) => b.note - a.note);
  compteur.textContent = `${trouves.length} œuvres`;
  montrees.ecrire(trouves.map((o) => ({ ...o, mention: avecLaNote ? ` ${o.note} sur 10` : null })));
}

appliquer('');
grille.textContent;                // → 'RomaDarkYi Yi'
const [roma] = grille.children;
appliquer('Dark');
grille.textContent;                // → 'Dark'
appliquer('', true);
grille.textContent;                // → 'Roma 9 sur 10Dark 8 sur 10Yi Yi 7 sur 10'
grille.children[0] === roma;       // → true
```

Ce qu'il faut voir dans cet exemple :

- Ce qui ne change pas tant que la ligne est là se lit avec `regarder()`, une fois. Ce qui change se lit avec `lire()`, dans une fonction.
- `reserve: Infinity` garde les lignes écartées : effacer sa recherche ne redessine rien. À réserver aux listes courtes ; 50 suffit
  pour une longue.
- La portée n'est pas libérée, et ce n'est pas un oubli : tout ce que la grille suit est né dans la vue et part avec elle. Dès qu'une vue
  lit un signal qui dure plus longtemps qu'elle (un thème, un compte), il lui faut une portée qu'on libère, donc `scene()`.

Le jour où toute la vue passe par des signaux, le modèle complet est [`terrain/critiques-noyau/site/app.js`](terrain/critiques-noyau/site/app.js) :
filtres, compteur, liste, formulaire et navigation, avec six retouches à la main au lieu de cinquante-deux.

## Le dessin

L'état de l'art et les raisons sont dans [`GRAPHIQUE.md`](GRAPHIQUE.md). Ici, comment porter ce que les sites dessinent déjà.

**Couvertures et affiches.** Le générateur du site reste : c'est son style. Seul le hasard change de fichier. D'abord l'essai qui fige
l'empreinte des anciens dessins, sur beaucoup de graines (des milliers), puis le
remplacement. Un seul tirage de plus ou de moins décale toute la suite : si l'empreinte diffère, chercher là d'abord.

**Boucles d'images.** Chaque `requestAnimationFrame` devient un `animer()`, avec sa condition. La question à se poser est : si la personne
arrête les animations, ceci doit-il s'arrêter ? Un décor, oui. Un calcul qu'elle a demandé, non :

```js
const section = el('section');
document.body.append(section);
let grains = 0;
let cases = 0;
const { liberer } = portee(() => {
  animer(visible(section), () => { grains += 1; }, { cadence: 30 });       // un décor
  animer(visible(section), () => { cases += 1; }, { essentiel: true });    // un calcul demandé
});
mouvement.ecrire(false);
ecran.montrer(section);            // dans cet extrait, c'est l'essai qui tient l'écran
ecran.passer(60);
[grains, cases > 0];               // → [0, true]
mouvement.ecrire(true);
liberer();
```

**Toiles.** Une fois les boucles réunies, la suite est là : `peindre(toile, dessiner)` ne repeint que si une donnée lue a
changé. Une carte immobile, un onglet fermé, une page en arrière-plan ne coûtent alors plus rien, et le zoom reste net.

**Cadrans et aiguilles.** `svg()` pour le cadran, `suivre()` pour l'aiguille : elle glisse vers sa valeur, et y saute quand les mouvements
sont coupés. Modèle : [`recettes/cadran.js`](recettes/cadran.js).

**Cartes calculées case par case.** Le dessin n'est pas le problème, le calcul l'est. Sur l'un des sites, trois modules d'une même page se
réservent chacun 5 ou 6 ms de calcul par image, puis dessinent, sans se connaître : 41 ms en tout, quand un écran en laisse 16,7. Les
réunir dans une boucle n'y change rien ; il faut sortir ces calculs du fil de la page.

## Les transitions

Pour un site déjà sur Nervure. Le pourquoi, les sources et les mesures sont dans [`TRANSITIONS.md`](TRANSITIONS.md) ; ici, les gestes.

```text
node front-maison/outils/poser.js <servi> transitions/passer transitions/glisser
```

**Couper la fonction qui affiche en deux.** Tout ce qui attend (lire une édition, construire la vue) reste avant. Tout ce qui touche la
page va dans le changement : le contenu, le titre, la place, le focus. Puis `passer(changement)`. Revérifier dans le changement que la
demande est toujours la dernière : la photo prend quelques images, et une autre navigation a pu arriver.

**Ce qui suivait l'affichage doit attendre.** `ouvrir(); titre.focus();` marchait parce que tout était immédiat. Maintenant : dans le
changement, ou après `await passer(…)`. Chercher dans le site chaque appel suivi d'une lecture ou d'un geste sur la nouvelle vue.

**`direct`**, sans fondu : à l'ouverture (rien ne précède), quand la vue ne change pas vraiment (une donnée rafraîchie), et au retour si
`ev.hasUAVisualTransition` dit que le navigateur montre déjà le sien.

**Retirer les entrées en double.** Un bloc qui part d'une opacité nulle pendant que le navigateur fond la page donne un fondu vers du
vide. `:root[data-passage] .bloc { animation: none; }` coupe ces entrées là où le fondu les remplace, et les laisse aux autres navigateurs.
Une transition CSS longue sur la page (couleurs, fond) se coupe pendant le fondu : `:root:active-view-transition { transition: none; }`.

**Le réglage du site.** `creerPassage({ permis: () => … })` lit le bouton « Arrêter les animations » à chaque passage. `glisser()` prend le
même `permis`.

## Les mouvements

Depuis la 2.1.1. Les feuilles viennent avec le premier module du dossier :

```text
node front-maison/outils/poser.js <servi> … transitions/passer mouvements/theme
```

1. **Les feuilles, avant celle du site**, dans cet ordre : `jetons.css`, `transitions.css`, `passages.css`, `defilement.css`, `elements.css`. Elles sont dans un
   calque : une règle du site gagne toujours, même plus simple. Une vieille règle oubliée gagne donc aussi ; retirer l'ancienne en posant la nouvelle.
2. **La voix** : `data-personnalite="unisson"`, `"revue"` ou `"laboratoire"` sur `<html>`. Puis remplacer les couleurs, les tailles et les durées du site par
   les jetons.
3. **Le robinet** : le bouton « moins de mouvement » du site écrit `data-mouvement="non"` sur `<html>`, et rien d'autre. `creerPassage()` reçoit
   `permis: mouvementVoulu` (`mouvements/reglages.js`).
4. **Un seul grand geste par écran**, à `--duree-recit`.

5. **L'ouverture** : `mouvements/ouverture.js` à la place du script du site, avec son `data-cle`. Le nom de la clé ne change pas, les anciens mots sont
   traduits.
6. **Les règles générales du site** (`a`, `button`, `input` sans classe) vont dans `@layer nervure.jetons { … }`. Hors calque, elles passeraient devant
   `.bouton` et `.champ`.

Pièges : un parent en `overflow: hidden` arrête une animation liée au défilement (écrire `clip`) ; un paragraphe qu'on lit ne se révèle pas, une image oui ;
`.panneau`, `.carte` et `.champ` sont des noms que le site emploie peut-être déjà.

## Les pièges

**Dans les essais du site.** C'est là que se passe l'essentiel du travail : un faux document n'imite que ce dont le site se servait.
`front-maison/outils/faux-dom.js` sait tout ce que le noyau demande et compte les nœuds créés. Une liste laisse un commentaire à la fin de son
parent : un essai qui compte les enfants doit compter les éléments.

**Dans les outils du site.**

- Un essai qui juge la façon d'écrire (il interdit `createElement`, il relit les scripts du site) doit sauter `noyau/` et `graphique/` :
  ils ont leurs propres essais, et `comparer()` vérifie qu'ils n'ont pas bougé.
- `comparer()` se fie au bordereau (`VERSION.json`) rangé dans le même dépôt. Écrire l'empreinte du bordereau dans l'essai du site : retoucher
  les deux ensemble se voit alors aussi. Elle change avec chaque version figée.
- Un outil qui suit les `import … from` doit suivre aussi les `export … from`.
- Si la page annonce ses modules (`modulepreload`), ajouter ceux du noyau. Sinon ils arrivent une vague plus tard.

**Dans la page.**

- Un `id` ou un `name` fait avec une donnée porte un préfixe fixe et un tiret : `affiche-click` passe partout, `click` est refusé à
  l'écran sur une image ou un champ, et l'attribut manque.
- Une classe, un `id` ou un `data-*` faits avec une donnée restent l'affaire du site, sauf s'il donne une règle à `class` dans sa table.
- Une valeur refusée est écartée : l'attribut manque, la vue reste, la console le dit une fois par nom d'attribut. Depuis la 2.0.0 ;
  jusqu'à la 1.1.0, sans `siRefuse`, elle lève et la vue entière tombe. Un site qui veut compter ou remplacer donne `siRefuse`.
  Un essai qui attendait l'erreur doit regarder l'attribut, ou donner `arreter` (depuis la 2.2.0).
- `scene()` ne dit rien d'une page dépassée qui échoue. Pour la voir quand même, attraper l'erreur dans `charger`.
- Sous « Trusted Types », un `Worker` demande une politique nommée. Un `import()` dynamique, lui, n'est pas concerné : c'est `script-src`
  qui le garde.
- Depuis la 2.2.0, le signal `mouvement` suit `data-mouvement` : le bouton n'écrit que l'attribut.
- `svg()` refuse un nombre raté (`NaN`, infini) et omet l'attribut : un point sans `cx` se dessine en 0. Écarter le point avant de
  dessiner, et le dire dans le dessin. (Jusqu'à la 1.1.0, il lève, et le dessin entier tombe.)

Les pièges d'écriture (lire trop tôt, modifier un tableau sur place…) sont dans [`COMMENT-CA-MARCHE.md`](COMMENT-CA-MARCHE.md#les-pièges).

## Accepté si

| Critère | Comment le vérifier |
| --- | --- |
| Les essais du site passent, aucun retiré ; ceux qui changent sont nommés, avec la raison | leur commande, le nombre noté avant, et le tableau des essais changés |
| Le noyau servi est la version figée | l'essai `noyau.test.js` que l'étape 1 ajoute |
| Toutes les pages montrent la même chose | les empreintes de `photo.js`, page par page |
| À graine égale, le même dessin | l'essai figé avant le portage |
| La politique de sécurité est au moins aussi stricte, et la console vide | l'en-tête du serveur, et la console ouverte pendant toute la visite |
| Pas plus de nœuds créés qu'avant ; une liste qu'on trie ne refait aucune ligne | `compter()` de `essais/navigateur/sonde.js` (il observe `#vue` : mettre `document.body` sur un site qui n'en a pas), ou notre faux document |
| Pas plus de temps par image, et aucune image demandée quand rien ne bouge | l'onglet Performance du navigateur ; animations coupées, la page ne doit plus rien faire, sauf un calcul demandé |
| Les mouvements se coupent, par le système et par le bouton du site | les deux, à la main |
| Le poids reste celui qu'on avait prévu | `outils/peser.js` |

Un critère manqué : on revient en arrière, on ne l'assouplit pas.

## Revenir en arrière

Une étape est un commit, donc `git revert`, en partant du dernier. Les dossiers du noyau partent avec l'étape qui les a posés.

Pour changer de version du noyau : le corriger ici, avec un essai ; figer sous un autre numéro ; reposer. Jamais de retouche dans un site.
