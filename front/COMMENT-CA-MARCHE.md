# Nervure : comment ça marche

Nervure est le nom du noyau. L'image : les nervures d'une feuille portent la sève jusqu'à l'endroit qui en a besoin, et pas
ailleurs ; ici, un changement ne va qu'à l'endroit de la page qui le montre. Dans les textes, « le noyau » et Nervure sont la même
chose. Les dossiers, eux, gardent leur nom de travail (`noyau/`, `front-maison/`) : ce sont des adresses, et chaque site les cite.

Le noyau tient en six fichiers commentés dans `noyau/`, sans dépendance et sans étape de construction : ce qu'on écrit est ce
que le navigateur lit. Un site qui dessine y ajoute `noyau/svg.js` et ce qu'il veut de `graphique/`. Ce document explique chaque
notion par une image et quelques lignes de code. Tous les extraits sont joués par `essais/documentation/` : une ligne qui finit
par `// → …` donne bien cette valeur, une ligne qui finit par `// erreur : …` lève bien cette erreur.

Ce document voyage avec la version figée du noyau, celle qu'un site copie. Le reste de ce qu'il cite (`exemple/`, `recettes/`,
`GRAPHIQUE.md`, `TRANSITIONS.md`, `GUIDE-DE-PORTAGE.md`, l'essai de la documentation, la vérification des types) vit dans le dépôt de Nervure.

## L'idée en deux minutes

Une page affiche des choses qui changent. La façon simple est de tout effacer et de tout redessiner à chaque changement :
c'est sûr, mais le navigateur refait un travail déjà fait, et la personne perd son curseur, son défilement, son lecteur
d'écran.

L'image : un tableau de bord. On ne reconstruit pas le tableau quand la vitesse change ; l'aiguille est branchée sur le
capteur, une fois pour toutes. Le noyau fait ce branchement : chaque endroit de la page sait de quelles données il dépend, et
lui seul bouge quand elles changent.

```js
const nom = signal('Ada');
const { valeur: salut } = portee(() => el('p', { texte: () => `Bonjour ${nom.lire()}` }));
document.body.append(salut);

nom.ecrire('Grace');
salut.textContent; // → 'Bonjour Grace'
```

Le paragraphe a été créé une fois. Écrire le signal a changé son texte, et rien d'autre dans la page.

## Les notions, une par une

### Le signal : un interrupteur et ses lampes

Une valeur qui sait qui la lit. L'image : un interrupteur relié aux seules lampes qu'il commande. L'actionner n'allume pas
tout l'immeuble.

```js
const note = signal(7);
note.lire();                       // → 7
note.ecrire(8);
note.modifier((avant) => avant + 1);
note.lire();                       // → 9
note + 1;                          // erreur : il manque « .lire() »
```

À retenir : écrire la même valeur ne réveille personne. Pour un tableau ou un objet, on en donne un neuf
(`liste.modifier((avant) => [...avant, neuf])`) : c'est à lui que le signal voit le changement.

### Le dérivé : la case « total » d'un tableur

Une valeur calculée à partir d'autres. L'image : la case « total ». Personne ne la remplit à la main, elle se recalcule quand
une ligne change, et seulement si quelqu'un la regarde.

```js
const prix = signal([4, 6]);
const total = derive(() => prix.lire().reduce((somme, p) => somme + p, 0));
total.lire();                      // → 10
prix.ecrire([4, 6, 5]);
total.lire();                      // → 15
```

À retenir : un dérivé calcule, il n'agit pas. Y écrire un signal est refusé.

### L'effet : un gardien devant des voyants

Une action rejouée quand ce qu'elle a lu change. L'image : un gardien. Dès qu'un voyant qu'il a regardé change, il refait sa
ronde. Les gabarits en créent pour vous ; on en écrit soi-même pour ce qui n'est pas un élément : le titre de la page, une
toile, une position.

```js
const titre = signal('Accueil');
const { liberer } = portee(() => {
  effet(() => {
    document.title = `${titre.lire()} · Mon site`;
  });
});
titre.ecrire('Méthode');
document.title;                    // → 'Méthode · Mon site'
liberer();
titre.ecrire('Perdu');
document.title;                    // → 'Méthode · Mon site'
```

À retenir : on ne dit pas à l'effet de quoi il dépend, il le remarque en lisant. S'il ne lit plus une valeur, il ne la suit
plus.

### Le lot : faire toutes ses courses, puis rentrer une fois

Plusieurs écritures, une seule mise à jour. L'image : on ne rentre pas à la maison entre deux magasins.

```js
const de = signal(1990);
const a = signal(1999);
const passages = [];
portee(() => effet(() => passages.push(`${de.lire()}-${a.lire()}`)));
lot(() => {
  de.ecrire(2000);
  a.ecrire(2009);
});
passages;                          // → ['1990-1999', '2000-2009']
```

À retenir : sans le lot, l'effet passerait aussi par « 2000-1999 », un état qui n'a jamais existé.

### Regarder sans s'abonner : jeter un œil au journal du voisin

`regarder()` lit un signal sans le suivre ; `sansSuivre(action)` fait de même pour tout ce que lit une action.

```js
const compteur = signal(0);
let passages = 0;
portee(() => effet(() => {
  passages += 1;
  compteur.regarder();
}));
compteur.ecrire(1);
passages;                          // → 1
```

### La portée : un sac

Tout ce qui naît dans une portée part avec elle : effets, écouteurs, minuteries. L'image : un sac. On ne vide pas ses poches
une à une, on pose le sac. `nettoyage(action)` y range ce qu'il faudra faire en partant, comme éteindre la lumière.

```js
const { liberer } = portee(() => {
  const horloge = setInterval(() => {}, 1000);
  nettoyage(() => {
    clearInterval(horloge);
    document.title = 'horloge arrêtée';
  });
});
liberer();
document.title;                    // → 'horloge arrêtée'
```

À retenir : un effet sans portée est refusé, parce que personne ne pourrait plus l'arrêter. En pratique, une page en ouvre
une, `scene()` en ouvre une par vue, `liste()` une par ligne. Un sac oublié ne coûte rien si tout ce qu'il suit est né avec lui :
la mémoire est rendue. S'il suit un signal qui dure plus longtemps, un thème par exemple, tout le sac reste en mémoire.

### el() et ses trous : un formulaire imprimé

La seule façon de créer un élément. L'image : un formulaire imprimé. Le formulaire est posé une fois ; chaque case, un
« trou », n'accepte que ce qui est prévu pour elle, et quand sa valeur change on réécrit la case, pas le formulaire.

```js
const film = signal({ titre: 'Parasite', vu: false });
const { valeur: carte } = portee(() => el('article', { classe: () => (film.lire().vu ? 'carte vue' : 'carte') }, [
  el('h2', { texte: () => film.lire().titre }),
  el('button', { type: 'button', ecouter: { click: () => film.modifier((f) => ({ ...f, vu: true })) } }, 'Marquer comme vu'),
]));
carte.querySelector('button').dispatchEvent(new Event('click'));
carte.className;                   // → 'carte vue'
```

Un trou est fixe (une valeur) ou lié (un signal, un dérivé, ou une fonction qui lit). Les propriétés du noyau sont cinq, tout
le reste est un attribut :

| Propriété | Ce qu'elle remplit |
| --- | --- |
| `texte` | le contenu, toujours en nœud texte |
| `classe` | l'attribut `class` |
| `ecouter` | `{ click: fonction, input: fonction }` |
| `valeur` | ce que contient un champ ; il n'est pas réécrit s'il contient déjà cela |
| `coche` | une case ou un bouton radio |

À retenir : `null`, `undefined` et `false` ne posent rien ; `true` pose l'attribut sans valeur. Pour `aria-*`, `true` et
`false` s'écrivent en toutes lettres, comme le veut la norme.

### lier() : brancher un appareil déjà au mur

La même chose pour un élément qui existe déjà dans `index.html`. L'image : l'appareil est au mur, on ne fait que le brancher.

```js
document.body.append(el('button', { id: 'theme', type: 'button' }));
const theme = signal('clair');
const { liberer } = portee(() => lier(document.getElementById('theme'), {
  texte: () => `Thème : ${theme.lire()}`,
  ecouter: { click: () => theme.modifier((t) => (t === 'clair' ? 'sombre' : 'clair')) },
}));
const bouton = document.getElementById('theme');
bouton.dispatchEvent(new Event('click'));
bouton.textContent;                // → 'Thème : sombre'
liberer();
bouton.dispatchEvent(new Event('click'));
bouton.textContent;                // → 'Thème : sombre'
```

À retenir : `lier()` ne touche qu'à ce qu'on nomme. Si on lui donne un `texte` ou des enfants, ils remplacent le contenu.

### ecouter() : un abonnement qu'on résilie en déménageant

Pour ce qui n'est pas un élément de la page : la fenêtre, le document, une préférence du système. L'abonnement cesse avec la
portée.

```js
const enLigne = signal(true);
portee(() => ecouter(window, { offline: () => enLigne.ecrire(false), online: () => enLigne.ecrire(true) }));
window.dispatchEvent(new Event('offline'));
enLigne.lire();                    // → false
```

### liste() : ranger des livres

Une liste dont chaque ligne a une clé. L'image : pour passer d'un ordre à un autre, on ne rachète pas les livres et on ne
vide pas l'étagère. On repère la plus longue suite déjà dans le bon ordre, on n'y touche pas, et on glisse les autres.

```js
const films = signal([{ id: 1, titre: 'Alien' }, { id: 2, titre: 'Brazil' }, { id: 3, titre: 'Casablanca' }]);
const { valeur: ul } = portee(() => el('ul', {}, liste(films, {
  cle: (film) => film.id,
  rendre: (film, rang) => el('li', { texte: () => `${rang.lire() + 1}. ${film.lire().titre}` }),
})));
const [alien] = ul.children;
films.modifier((avant) => [...avant].reverse());
ul.textContent;                    // → '1. Casablanca2. Brazil3. Alien'
ul.children[2] === alien;          // → true
```

À retenir : `rendre` reçoit des signaux, `film` et `rang`, à lire dans les trous. Une ligne qui change de contenu ou de place
n'est pas recréée ; une ligne qui part libère ses effets. `reserve: 50` garde sous la main les cinquante dernières parties,
pour une recherche où elles reviennent sans cesse.

### si() : une affiche à deux faces

Ce qui apparaît ou disparaît. L'image : une affiche qu'on retourne. On ne la réimprime pas tant que la réponse est la même.

```js
const trouves = signal(0);
const { valeur: zone } = portee(() => el('div', {}, si(() => trouves.lire() > 0,
  () => el('p', { texte: () => `${trouves.lire()} films` }),
  () => el('p', { texte: 'Rien trouvé.' }))));
zone.textContent;                  // → 'Rien trouvé.'
trouves.ecrire(12);
zone.textContent;                  // → '12 films'
```

À retenir : on donne des fonctions, pas des éléments, parce que la face cachée n'est pas construite.

### scene() : un théâtre

L'endroit où une vue en remplace une autre. L'image : le nouveau décor se monte en coulisses pendant que l'ancien joue. Quand
il est prêt, l'ancien sort avec ses machinistes et le nouveau entre. Si le public change d'avis en route, seul le dernier
spectacle demandé monte sur scène.

```js
const lireLeFilm = async (id) => ({ id, titre: `Film ${id}` });
const { valeur: montrer } = portee(() => scene(document.body));
const premiere = montrer(() => lireLeFilm(1), (film) => el('h1', { texte: film.titre }));
const seconde = montrer(() => lireLeFilm(2), (film) => el('h1', { texte: film.titre }));
await premiere;                    // → false
await seconde;                     // → true
document.body.textContent;         // → 'Film 2'
```

À retenir : `montrer(charger, dessiner, secours)`. `charger` peut attendre ; `dessiner` ne le peut pas. `secours(erreur)` rend
la vue à montrer si l'un des deux échoue.

### Les règles : un vestiaire avec une liste d'invités

On ne cherche pas à reconnaître les fauteurs de trouble, il en vient toujours de nouveaux ; on ne laisse entrer que les noms
inscrits. La liste des éléments, celle des attributs et celle des adresses sont dans `regles.js`.

```js
el('a', { href: 'https://exemple.test/' }).getAttribute('href'); // → 'https://exemple.test/'
el('a', { href: 'javascript:alert(1)' }).hasAttribute('href');   // → false
el('a', { href: '//ailleurs.test' }).hasAttribute('href');       // → false
el('p', { onclick: 'alert(1)' });                                // erreur : Attribut non permis : onclick
el('script');                                                    // erreur : Élément non permis : script
```

### creerGabarits() : sa propre liste, sa propre typographie

Un site peut resserrer la table des attributs, et donner une fonction qui passe sur chaque texte affiché. L'image : le vestiaire
reste le même, mais chaque soirée apporte sa liste.

```js
const maison = creerGabarits({ href: (adresse) => adresse.startsWith('#/') }, (texte) => texte.replace(/ (?=[:;?!])/g, '\u00a0'));
maison.el('p', { texte: 'Vraiment ?' }).textContent;   // → 'Vraiment\u00a0?'
maison.el('a', { href: 'https://exemple.test/' }).hasAttribute('href'); // → false
maison.el('p', { title: 'x' });                        // erreur : Attribut non permis : title
```

À retenir : la table du site remplace celle du noyau, mais ne peut pas rouvrir ce que le noyau interdit toujours (`on…`,
`style`, `srcdoc`, une adresse `javascript:`). La typographie ne touche ni les attributs, ni ce que la personne tape. `classe`
suit la règle « class » de la table ; sans cette règle, elle accepte tout texte lisible.

**Quand la faute vient d'une donnée.** Un nom d'attribut est écrit dans le code : s'il est refusé, c'est une faute à corriger, et
l'erreur est la bienvenue. Une valeur, elle, peut venir d'un fichier ou d'une adresse tapée : une seule mauvaise ne doit pas
faire tomber toute la page. L'image : au vestiaire, un manteau refusé reste dehors ; la soirée continue. L'attribut est omis (un
lien devient inerte), et la console le dit une fois par nom d'attribut, vingt noms au plus. Le troisième argument permet de faire
autrement : noter, et rendre un texte de remplacement (il repasse le même contrôle, une fois), ou rien (l'attribut est omis). Pour que
tout s'arrête, dans un essai ou sur un site qui a déjà vérifié ses données, donner `arreter` ; `creerDessin(arreter)` fait de même pour `svg()`.
`REGLES` est la table du noyau, à étendre plutôt qu'à recopier.

```js
const refus = [];
const indulgent = creerGabarits({ ...REGLES, title: /^[^\t]*$/ }, undefined, (nom, valeur) => {
  refus.push(nom);
  return nom === 'title' ? valeur.replaceAll('\t', ' ') : null;
});
const lien = indulgent.el('a', { href: 'javascript:alert(1)', title: 'À\tlire', texte: 'Lire' });
lien.hasAttribute('href');         // → false
lien.title;                        // → 'À lire'
refus;                             // → ['href', 'title']
indulgent.el('a', { onclick: 1 }); // erreur : Attribut non permis : onclick
```

### svg() : le même formulaire, sur papier millimétré

Dans `svg.js`, un module à part. Les mêmes trous, pour des formes. Un calcul qui dérape se dit dans la console, il ne se dessine pas :
l'attribut est omis, et la forme reprend la valeur par défaut du navigateur (0 pour un `cx`).

```js
const angle = signal(30);
const { valeur: aiguille } = portee(() => svg('path', { d: 'M97 100L100 24L103 100Z', transform: () => `rotate(${angle.lire()} 100 100)` }));
aiguille.getAttribute('transform');  // → 'rotate(30 100 100)'
angle.ecrire(NaN);
aiguille.hasAttribute('transform');  // → false
svg('image');                        // erreur : Élément non permis dans un dessin
```

## Dessiner et animer

Neuf petits modules dans `graphique/`, à prendre un par un : un site qui ne dessine pas n'en charge aucun. Le pourquoi de chaque
procédé, avec ses sources, est dans `GRAPHIQUE.md` ; ici, comment s'en servir.

### hasard() : un jeu de cartes déjà mélangé

Un hasard qui se rejoue. L'image : la graine est le numéro du paquet ; avec le même paquet, tout le monde tire les mêmes cartes.
`empreinte` fait un numéro de n'importe quel texte.

```js
const tirage = hasard(empreinte('2026-12-22/monde'));
const angle = tirage.nombre(0, 360);
const couleur = tirage.choix(['or', 'bleu', 'sable']);
const encore = hasard(empreinte('2026-12-22/monde'));
encore.nombre(0, 360) === angle;     // → true
encore.choix(['or', 'bleu', 'sable']) === couleur; // → true
rangDe('Parasite', 12);              // → 8
```

À retenir : l'ordre des tirages fait partie du dessin. Tirer un nombre de plus au milieu change tout ce qui suit. Et jamais pour
un secret.

### animer() : un seul bus pour tout le monde

Faire quelque chose à chaque image de l'écran, tant qu'une condition est vraie. L'image : un seul bus passe, à l'heure de l'écran,
et chacun monte s'il a quelque chose à faire. S'il n'y a personne, le bus reste au dépôt.

```js
const marche = signal(true);
const tours = signal(0);
const { liberer } = portee(() => animer(marche, (duree) => tours.modifier((t) => t + duree / 10)));
ecran.passer(61);                    // une seconde passe : ici, c'est l'essai qui tient l'écran
arrondir(tours.lire());              // → 0.1
marche.ecrire(false);
ecran.passer(1);
ecran.demandes();                    // → 0
liberer();
```

À retenir : `duree` est en secondes. On compte en temps, jamais en images : un écran en donne 60, un autre 144. Pour une condition
qui dit « tant qu'on la regarde », `visible(element)`. Une personne qui demande moins de mouvement est écoutée d'office ;
`{ essentiel: true }` est pour ce qui n'est pas un décor.

### peindre() : un peintre de vitrine

Dessiner dans un `<canvas>`. L'image : le peintre ne repeint pas sa vitrine soixante fois par seconde au cas où ; il attend qu'on
change ce qu'elle montre. Dix changements d'affilée, une peinture ; rideau baissé, aucune.

```js
const niveau = signal(0.2);
const { valeur: jauge, liberer } = portee(() => {
  const toile = el('canvas', { 'aria-label': () => `Niveau : ${Math.round(niveau.lire() * 100)} %` });
  peindre(toile, (pinceau, largeur, hauteur) => {
    pinceau.fillStyle = '#0b6a75';
    pinceau.fillRect(0, hauteur * (1 - niveau.lire()), largeur, hauteur * niveau.lire());
  });
  return toile;
});
document.body.append(jauge);
ecran.mesurer(jauge, 40, 100);
ecran.montrer(jauge);
const barres = () => jauge.releve.ordres.filter(([ordre]) => ordre === 'fillRect');
barres();                            // → [['fillRect', 0, 80, 40, 20]]
niveau.ecrire(0.4);
niveau.ecrire(0.5);
ecran.passer(1);
barres()[1];                         // → ['fillRect', 0, 50, 40, 50]
barres().length;                     // → 2
liberer();
```

À retenir : on dessine en points de la page, la finesse de l'écran est l'affaire de `peindre`. Une toile est muette pour qui ne la
voit pas : sans nom, elle est refusée. Ses couleurs viennent de la feuille de style par `teintes()`, et se déclarent avec
`@property` pour arriver calculées. Endormie, elle se repeint d'elle-même si l'on zoome, ou si le navigateur l'a vidée.

### suivre() : un ferme-porte

Un signal qui rejoint un autre comme s'il y était attaché par un ressort. L'image : la porte se referme d'où qu'elle parte, et si
on la pousse en route, elle garde son élan.

```js
const demande = signal(0);
const { valeur: aiguille, liberer } = portee(() => suivre(demande));
demande.ecrire(100);
ecran.passer(8);
const enRoute = aiguille.lire();
enRoute > 10 && enRoute < 90;        // → true
ecran.passer(200);
aiguille.lire();                     // → 100
ecran.demandes();                    // → 0
liberer();
```

À retenir : pas de durée à choisir, seulement une raideur et un frein. Arrivé, il ne coûte plus rien.

### Les courbes et les couleurs : un fil, un plan de ville

```js
tracerCourbes(passerPar([[0, 0], [30, 0]])); // → 'M0 0C10 0 20 0 30 0'
simplifier([[0, 0], [5, 0.01], [10, 0]], 0.1); // → [[0, 0], [10, 0]]
melangerCouleurs('#d6004b', '#00b86b', 0.5); // → '#a57e5b'
encreSur('#ffd400');                 // → '#000000'
contraste('#777777', '#ffffff') > 4.5; // → false
```

Le même texte de tracé va dans l'attribut `d` d'un `<path>` et dans `new Path2D(…)`.

## Passer d'une vue à l'autre

De petits modules dans `transitions/`, à prendre un par un eux aussi, et une feuille de style, `transitions.css`, à charger avant celle
du site. Ils ne dépendent pas du noyau. Le pourquoi et les mesures sont dans `TRANSITIONS.md`.

### passer() : le changement de décor, filmé

Le navigateur photographie la page, on change tout derrière la photo, puis la photo s'efface. Personne ne voit la scène vide. S'il ne
sait pas le faire, si la page est cachée ou si la personne ne veut pas de mouvement, le changement a lieu tout de suite. Dans tous les
cas il a lieu, une seule fois, et dans l'ordre des demandes.

```js
const passer = creerPassage();        // une seule fois, au démarrage
const page = document.createElement('main');
passer(() => page.replaceChildren('La fiche'));
page.textContent;                     // → 'La fiche'
```

Un site qui a un bouton « Arrêter les animations » le branche ici : `creerPassage({ permis: () => mouvementPermis() && !arrete })`.
C'est relu à chaque passage.

**Un élément qu'on suit des yeux**, comme une affiche qui grandit de la liste à la fiche, se donne par ses deux places :

```js extrait
passer(() => montrerLaFiche(id), { partages: [{ nom: 'affiche', avant: carte.querySelector('.affiche'), apres: () => fiche.querySelector('.affiche') }] });
```

**Avancer ou revenir.** `passer(changer, { sens: 'avancer', partages: [{ nom: 'vue', … }] })` pousse la vue vers la gauche ; `'revenir'`, vers la
droite. C'est tourner les pages d'un livre. Pour un navigateur qui ne sait pas filmer, donner `repli: creerVoyage(vue)`
(`transitions/voyager.js`) : l'image partagée voyage quand même, par des mesures.

À retenir : charger les données *avant* `passer()`, parce que la page ne bouge plus tant que le changement n'est pas fini. Et tout ce
qui dépend de la nouvelle vue (la place, le focus) va dans le changement, pas sur la ligne d'après : elle n'est peut-être pas encore là.

### entre-pages.js : la photo qu'on emporte dans la pièce d'à côté

`passer()` vaut pour un site qui change de vue sans changer de page. Quand un lien ouvre une **autre page**, c'est le navigateur qui garde la photo et la
fond dans la page qui arrive. On ne l'appelle pas : on le demande, dans l'en-tête des deux pages.

```html
<link rel="stylesheet" href="transitions/entre-pages.css">   <!-- la toute première -->
<script src="transitions/entre-pages.js"></script>           <!-- un script ordinaire, pas un module -->
```

Pour qu'une image voyage, le même mot des deux côtés : `<a href="lieux/dunes.html"><span data-voyage="paysage"></span></a>` dans la page du choix,
`<div data-voyage="paysage"></div>` dans la page choisie. Le script retrouve le bon lien par son adresse, dit s'il s'agit d'avancer ou de revenir, et rend tout
à la fin. Un navigateur qui ne sait pas faire, ou « moins de mouvement » : le lien reste un lien.

Trois pièges. La feuille passe **avant tout le reste**, sinon un réseau lent fait disparaître le passage. Une page que Nervure construit charge son module avec
`blocking="render"`, sinon l'image arrive avant sa place. Si deux liens montrent la même œuvre, c'est l'image du premier qui voyage.

### arriver() : où l'on regarde, où l'on en est

```js
const titre = document.createElement('h1');
document.body.append(titre);
arriver({ place: 0, focus: titre });  // en haut de la page, et le lecteur d'écran lit le titre
document.activeElement === titre;     // → true
```

`creerPlaces()` retient le défilement de chaque page de l'historique, pour que « Précédent » y ramène ; `creerAnnonceur(classe)` parle aux
lecteurs d'écran quand le focus ne bouge pas.

### glisser() : trier sans que les cartes sautent

`glisser(liste, () => tri.ecrire('titre'))` : chaque carte visible part de l'endroit où on la voyait. Pas pendant la frappe d'une
recherche : elles n'auraient pas le temps d'arriver. Avec `{ partants: true }`, une ligne enlevée laisse un instant sa photo, muette, pendant
que les autres se poussent.

### parTranches() : un long travail qui laisse passer les clics

`parTranches(oeuvres, ajouterLaCarte)` rend la main au navigateur toutes les dix millisecondes. `reposerSiCachee()` suspend les animations
de la page quand on ne la regarde pas, et les reprend au même point.

## Donner du mouvement

Le dossier `mouvements/` : trois feuilles et quelques petits modules. Tout se voit, et se rejoue, sur une page : `node outils/serveur.js`,
puis `http://localhost:8451/exemple/mouvements.html`. Les feuilles suffisent à la plupart des sites ; les modules ne servent qu'à ce que CSS
ne sait pas faire seul.

### Les jetons : une boîte de crayons et un robinet

`jetons.css` contient les durées, les courbes, les espaces, les tailles et les couleurs. Un site choisit sa voix par un attribut :
`<html data-personnalite="unisson">` (ou `revue`, `laboratoire`) ; un site neuf ne choisit que deux teintes, `--teinte-fond` et
`--teinte-accent`. Le contraste ne bouge pas avec elles.

Le robinet s'appelle `--mouvement` : 1, tout bouge ; 0, rien. Chaque durée et chaque distance est multipliée par lui. Il suit le réglage du
système ; `data-mouvement="non"` sur `<html>` le ferme, `"oui"` l'ouvre. Cinq durées, et pas une de plus :

| Jeton | Durée | Pour |
| --- | --: | --- |
| `--duree-toucher` | 100 ms | répondre au doigt |
| `--duree-sortie` | 160 ms | s'en aller |
| `--duree-entree` | 240 ms | arriver |
| `--duree-trajet` | 320 ms | se déplacer, changer d'écran |
| `--duree-recit` | 700 ms | le grand geste, un par écran |

### Ce qui se fait sans script

| Classe | Ce qu'on voit | Feuille |
| --- | --- | --- |
| `.se-revele`, `.se-cadre`, `.en-profondeur` | un bloc ou une image arrive au rythme du doigt | `defilement.css` |
| `.barre-de-lecture`, `.entete-qui-se-reduit` | où l'on en est, sans prendre de place | `defilement.css` |
| `.repond-au-doigt`, `.s-eclaire`, `.en-ressort` | un bouton s'enfonce, une carte s'éclaire | `defilement.css` |
| `.se-tire`, `.curseur` | une ligne qu'on tire, un curseur qu'on tient | `defilement.css` |
| `.en-cascade` | les enfants d'une liste arrivent l'un après l'autre | `passages.css` |
| `.se-trace` | un trait de dessin s'allonge, une fois (`pathLength: 1`) | `passages.css` |
| `.pile` | des cartes qui s'empilent en haut de l'écran, et reculent quand la suivante les recouvre | `defilement.css` |
| `.defile-cadre`, `.defile` | un présentoir qu'on pousse de côté : la carte du milieu s'avance | `defilement.css` |
| `.lien` | un lien dans une phrase se touche sur 44 points | `elements.css` |
| `.entre-et-sort` | ce que `hidden` cache et montre entre et sort en douceur | `passages.css` |
| `.bouton`, `.carte`, `.champ`, `.interrupteur`, `.panneau`, `.bulle`, `.fenetre`, `.squelette`, `.vide` | les pièces d'une page | `elements.css` |

Un bloc `.se-revele` grandit depuis son bord bas ; il ne monte pas, sinon le dernier bloc allongerait la page. Il ne pâlit pas non plus : le doigt
peut s'arrêter à mi-chemin, et le texte doit s'y lire.

### Retrouver ses réglages, et les couleurs d'une toile

`mouvements/ouverture.js` remet le thème et le mouvement de la dernière visite avant la première image. C'est un script ordinaire, pas un module :
`<script src="mouvements/ouverture.js" data-cle="mon-site-"></script>`. Il traduit les anciens mots (`dark`, `light`, `arrete`).
`garderLeReglage('mon-site-', 'theme', 'clair')` écrit le choix, sur un geste seulement.

Une toile ne sait pas lire `light-dark()`. `couleurCalculee(element, 'couleur-encre')` rend la couleur du thème affiché, en `#rrggbb` ; `teintes()` s'en
sert déjà et la garde jusqu'au prochain changement.

Le signal `mouvement` de `graphique/ecran.js` suit `data-mouvement` tout seul : le bouton du site n'écrit plus que l'attribut.

### Ce qui demande un script

```js
const message = document.createElement('p');
document.body.append(message);
await sortir(message, () => message.remove(), { permis: () => false }); // sans mouvement, il part tout de suite
message.isConnected;                  // → false

repondre(message, 'refuse', { permis: () => false }); // la marque se pose toujours ; le site écrit aussi le refus en toutes lettres
message.dataset.retour;               // → 'refuse'

changerDeTheme('clair');              // tout change dans la même image, sans scintiller
document.documentElement.getAttribute('data-theme'); // → 'clair'
```

- `sortir(element, enlever)` : l'élément salue, puis `enlever` a lieu, une seule fois. `rester(element)` le rappelle.
- `ouvrir(fenetre)` et `fermer(fenetre)` : un `<dialog>` qui sort proprement dans tous les navigateurs.
- `glisserPourFermer(carte, { fermer })` : pousser du doigt. Toujours avec un vrai bouton « Fermer » à côté.
- `suivreLeChoix(groupe)` : une pastille glisse sous la réponse choisie. `creerElan(element)` : la même loi pour autre chose.
- `deployer(carte, fenetre)` et `replier(fenetre)` : une carte devient une fenêtre, puis redevient la carte.
- `ecrireRessort(RESSORTS.vif)` : la courbe et la durée d'un ressort, pour `element.animate()`.
- `reveler(blocs)` et `suivreLaLecture(barre, texte)` : pour les navigateurs qui ne savent pas lier une animation au défilement.

À retenir : on n'anime que la place, la taille et l'opacité, que la carte graphique sait faire seule. Et rien n'est caché d'avance : si le
mouvement manque, la page est entière.

### Quatre recettes, à voir ensemble dans `exemple/carnet.html`

**Choisir une réponse parmi trois à cinq.** Des boutons radio ordinaires ; sans le script, la réponse se colore sur place. Réponses courtes : toutes les
cases ont la même largeur.

```html
<div class="choix" role="radiogroup" aria-label="Où partir ?">
  <label><input type="radio" name="envie" value="tout" checked>Partout</label>
  <label><input type="radio" name="envie" value="mer">Mer</label>
</div>
```

```js extrait
const { accorder } = suivreLeChoix(document.querySelector('.choix'));
// Le site coche une case lui-même : le navigateur ne prévient pas, donc accorder().
```

**Envoyer une chose, et changer d'avis en route.** Le palet dévie avec la vitesse qu'il avait ; aucune mesure dans la page.

```js extrait
const aller = creerElan(palet);
aller({ x: 0 });              // posé, sans trajet
aller({ x: 200, echelle: 1.2 });
aller({ x: 0, echelle: 1 });  // tout de suite après : il freine, puis revient
```

**Déplier une carte en fenêtre.** Remplir la fenêtre d'abord, et la faire commencer comme la carte : la même image en haut, à la même proportion, sans
marge. Échap, un clic à côté et le bouton la replient ; le focus revient à la carte.

```js extrait
carte.addEventListener('click', () => deployer(carte, fenetre)); // fenetre : <dialog class="fenetre" closedby="any">
boutonFermer.addEventListener('click', () => replier(fenetre));
```

**Empiler, faire défiler de côté.** Sans script. Dans une `.pile`, les cartes ont la même hauteur et tiennent dans l'écran ; `--pile-haut` laisse la place
de l'en-tête. Dans un `.defile`, chaque carte porte `data-nom` : c'est le nom de son point, lu par le lecteur d'écran. Les points et les boutons viennent
du navigateur (Chrome et Edge 135) ; ailleurs, la barre de défilement reste. Le bouton avance d'un écran : une carte sur un téléphone, trois sur un écran large.

```html
<ol class="pile"><li>…</li><li>…</li></ol>
<div class="defile-cadre">
  <ul class="defile" tabindex="0" aria-label="Les lumières"><li data-nom="L'aube"><div>…</div></li></ul>
</div>
```

## Ce qui se passe quand on écrit un signal

Prenons `note`, lue par le dérivé `bonne` (« la note dépasse 7 »), lui-même lu par un trou de la page.

1. **Pousser.** `note.ecrire(9)` avance le numéro de version de `note` et avertit, de proche en proche, tous ceux qui en
   dépendent : « quelque chose a peut-être changé ». Rien n'est encore recalculé.
2. **Tirer.** Chaque effet averti demande à ses sources si elles ont *vraiment* changé. `bonne` se recalcule, une seule fois.
   Son résultat est resté « oui » : son numéro ne bouge pas, et le trou n'est pas touché.
3. **Dans l'ordre.** Les effets passent du plus ancien au plus récent. Un parent passe donc avant ses enfants ; s'il les
   supprime, ils ne passent pas du tout.
4. **Tout de suite.** À la ligne qui suit `ecrire()`, la page est à jour : on peut y poser le focus, mesurer, faire défiler.

Une erreur dans un effet n'arrête pas les autres ; elle ressort à la fin, à l'endroit où l'on a écrit.

## Ce qui est refusé, et pourquoi

- **Aucun HTML en texte.** Il n'existe pas de trou « HTML ». Un texte hostile s'affiche, il ne s'exécute pas. C'est ce qui
  permet de tourner sous `require-trusted-types-for 'script'; trusted-types 'none'` : même une faute ailleurs dans la page ne
  peut plus transformer un texte en code.
- **Aucun gestionnaire en attribut, aucun attribut `style`.** La politique de sécurité les refuse déjà ; le noyau le dit plus
  tôt, avec le remède. Un style posé par `element.style.left = …` reste permis, dans un effet.
- **Une adresse reste dans le site ou part en https.** Elle est lue par l'analyseur du navigateur, depuis deux pages
  imaginaires, parce que `java\nscript:` est pour lui `javascript:`.
- **Un champ ne prend pas un nom déjà pris.** `<input name="submit">` cacherait `form.submit`. La page et les formulaires en ont des
  centaines, « click », « close » ou « after » compris, et la liste change avec le navigateur. Un `id` ou un `name` fait avec une
  donnée porte donc toujours un préfixe fixe et un tiret, `affiche-${film.cle}` : aucune propriété du navigateur n'a de tiret.
- **Un calcul d'arrière-plan n'a pas de passe-droit.** Créer un `Worker`, c'est charger un script : sous
  `trusted-types 'none'`, le navigateur refuse. Un site qui en a besoin nomme une politique dans son en-tête, une seule, et la
  recette `recettes/travailleurs.js` ne la prête qu'aux adresses de sa liste. L'image : un tampon au secrétariat, en un seul
  exemplaire.
- **Une valeur refusée n'est jamais posée, ni recopiée dans le message.** Elle peut venir d'une donnée. Le reste de la vue s'affiche.

Ce que le noyau ne peut pas contrôler : une classe, un `id` ou un `data-*` fabriqués avec une donnée restent l'affaire du
site.

## Les pièges

| Ce qu'on écrit | Ce qui se passe | Ce qu'il faut |
| --- | --- | --- |
| `texte: film.lire().titre` dans `rendre` | lu une fois, jamais suivi | `texte: () => film.lire().titre` |
| `tableau.lire().push(x)` | le signal ne voit rien | `tableau.modifier((t) => [...t, x])` |
| `effet(async () => …)` | refusé, avec l'explication | charger d'abord, ou `scene()` |
| `conteneur.textContent = ''` autour d'une liste | la liste le dit à la prochaine écriture | libérer la portée, ou `scene()` |
| `el('p', 'Bonjour')` | refusé : le deuxième argument est l'objet des propriétés | `el('p', {}, 'Bonjour')` |
| `if (ouvert)`, avec `ouvert` un signal | toujours vrai : un signal n'est pas sa valeur | `if (ouvert.lire())` |
| une vidéo ou une animation dans une ligne déplacée | elle repart du début si la ligne n'a pas le focus | la laisser hors de la liste |
| un texte étranger au milieu d'une phrase | peut en renverser l'ordre (arabe, hébreu) | l'entourer de `el('bdi', …)` |

## Le petit exemple, puis les recettes

`exemple/` est une liste de courses complète : une page, une feuille de style et une centaine de lignes de JavaScript où
chaque notion sert une fois. Lire `exemple/app.js` de haut en bas : ce qu'on sait, ce qu'on peut faire, ce qu'on voit, la page.

`recettes/` répond aux besoins de nos sites, un fichier par besoin, à copier et à adapter : des onglets au clavier, un cadran, des
mots expliqués dans une bulle, le sommaire d'un long article, un paysage tiré d'une graine, le bouton de thème. `recettes/page.js` les assemble avec un
pendule calculé, une aiguille à ressort et un mélangeur de couleurs. `recettes/travailleurs.js` est à part : des calculs hors du
fil de la page, qui demandent une ligne de plus dans la politique de sécurité.

`exemple/transitions.html` montre les transitions : trois cents carnets à trier, une fiche par carnet.

Pour les voir : `node outils/serveur.js`, puis `http://localhost:8451/exemple/index.html`,
`http://localhost:8451/exemple/transitions.html` et `http://localhost:8451/recettes/index.html`.

## Ce que le noyau ne fait pas

Il ne va chercher aucune donnée, ne connaît pas d'adresses de pages, n'enregistre rien et ne fabrique pas de page sur un serveur.
Ce sont des affaires de site. Il n'a pas non plus de « composant » : une fonction qui rend un élément en est un. Le dessin n'est pas
dedans, il est à côté : `graphique/` connaît le noyau, le noyau ne connaît pas `graphique/`.

## Copier Nervure dans un site : un colis avec son bordereau

`version-figee/` contient ce qu'un site copie : le code tel qu'on le lit ici, ses essais, ce document, et un bordereau
(`VERSION.json`) qui donne l'empreinte de chaque fichier. L'image : un colis sous plomb. On le pose où l'on veut, et on peut
vérifier à tout moment que personne ne l'a ouvert.

```text
cp -r nervure/version-figee mon-site/front-maison           le colis entier, à côté de ce que le site sert
node front-maison/outils/poser.js site                      noyau/ dans le dossier servi
node front-maison/outils/poser.js site hasard toile         et des modules de dessin, avec ceux dont ils ont besoin
node front-maison/outils/poser.js site transitions/passer   une transition, avec sa feuille de style
```

Un site importe `noyau/noyau.js`, la porte d'entrée. S'il n'emploie que `el()`, il peut importer `noyau/dom.js` directement : trois
fichiers à charger au lieu de six. Un essai de trois lignes, dans le site, garde la copie intacte :

```js extrait
import { comparer } from '../front-maison/outils/poser.js';

test('le noyau servi est bien la version figée', () => assert.deepEqual(comparer('site'), []));
```

À retenir : le noyau ne se corrige jamais dans un site. Il se corrige ici, avec un essai qui montre la faute ; puis il prend un
autre numéro (`package.json`), et le colis se repose. Pour savoir si une page montre toujours la même chose avant et après,
`essais/navigateur/photo.js` joue au jeu des sept erreurs : il rend une empreinte par page, à prendre dans le navigateur.

## Où est quoi

| Fichier | Son rôle |
| --- | --- |
| `noyau/noyau.js` | la porte d'entrée : la liste de ce qu'un site peut employer |
| `noyau/signaux.js` | signaux, dérivés, effets, lots, portées ; aucun lien avec la page |
| `noyau/dom.js` | `el()`, `lier()`, `ecouter()`, et la façon de remplir un trou |
| `noyau/regles.js` | les listes blanches et la lecture des adresses |
| `noyau/liste.js` | `liste()` et `si()` |
| `noyau/scene.js` | `scene()` |
| `noyau/svg.js` | `svg()`, seulement pour un site qui dessine |
| `graphique/maths.js` | mélanger, borner, lisser ; vecteurs ; matrices du plan |
| `graphique/hasard.js` | `hasard()`, `empreinte()`, `rangDe()` |
| `graphique/bruit.js` | `bruitDeValeur()`, `bruitDePerlin()`, `fractal()` |
| `graphique/courbes.js` | courbes de Bézier, courbe par des points, simplifier, longer, écrire un tracé |
| `graphique/couleur.js` | mélanger, éclaircir, mesurer un contraste |
| `graphique/mouvement.js` | `acceleration()`, `ressort()`, `pasFixe()` |
| `graphique/ecran.js` | `preference()`, `densite()`, `taille()`, `visible()`, `couleurCalculee()`, et le signal `mouvement` |
| `graphique/images.js` | `animer()`, `suivre()` : la boucle unique |
| `graphique/toile.js` | `peindre()`, `teintes()` |
| `transitions/passer.js` | `creerPassage()`, `mouvementPermis()` : changer de vue en fondu |
| `transitions/arriver.js` | `arriver()`, `creerPlaces()`, `creerAnnonceur()` : place, focus, lecteur d'écran |
| `transitions/glisser.js` | `glisser()` : trier une liste en glissant |
| `transitions/voyager.js`, `finir.js` | l'image qui voyage sans caméra ; savoir qu'une animation est finie |
| `transitions/entre-pages.css`, `entre-pages.js` | le passage entre deux pages séparées ; script ordinaire |
| `transitions/tranches.js` | `cederLaMain()`, `parTranches()`, `reposerSiCachee()` |
| `transitions/transitions.css` | les durées, les courbes, et les gardes |
| `mouvements/jetons.css` | durées, courbes, espaces, tailles, couleurs, personnalités |
| `mouvements/passages.css`, `defilement.css`, `elements.css` | entrer et sortir ; défiler et toucher ; les pièces d'une page |
| `mouvements/ouverture.js` | script ordinaire : le thème et le mouvement gardés, avant la première image |
| `mouvements/reglages.js`, `theme.js`, `regles.js` | lire le robinet ; changer de thème ; les attributs des éléments pour `creerGabarits()` |
| `mouvements/sortir.js`, `fenetre.js`, `repondre.js` | sortir avant de partir ; un `<dialog>` ; dire oui ou non |
| `mouvements/elan.js`, `choix.js`, `deployer.js` | dévier en route ; la pastille d'un choix ; une carte qui devient une fenêtre |
| `mouvements/ressort.js`, `glisser-pour-fermer.js`, `reveler.js` | les ressorts ; pousser du doigt ; le repli du défilement |
| `outils/poser.js` | poser le noyau dans un site, vérifier qu'il n'y a pas bougé |
| `essais/navigateur/photo.js` | l'empreinte d'une page, avant et après |
| `outils/faux-dom.js`, `faux-ecran.js`, `faux-pinceau.js`, `faux-passage.js` | une page, un écran, un pinceau et une transition pour des essais sans navigateur |
| `outils/noms-pris.js` | les noms qu'une page et un formulaire ont déjà, pour le faux DOM |

Les types sont écrits en commentaires. Visual Studio Code les lit sans rien installer : le nom d'un élément, ses événements et
la valeur d'un signal sont complétés et vérifiés pendant qu'on tape. `node outils/verifier-types.js` fait la même vérification
en ligne de commande.
