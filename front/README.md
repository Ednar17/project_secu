# Nervure

Nervure est un petit noyau d'interface pour le navigateur, en JavaScript, sans dépendance ni étape de construction : des signaux, et des
éléments créés un par un derrière une liste blanche d'attributs. Autour de lui, des modules à prendre séparément pour dessiner, animer et passer d'une vue à
l'autre.

![Page d'exemple : une grille de lieux et son filtre](captures/carnet.png)

```js
const nom = signal('Ada');
const { valeur: salut } = portee(() => el('p', { texte: () => `Bonjour ${nom.lire()}` }));
document.body.append(salut);

nom.ecrire('Grace');   // seul le texte du paragraphe change
```

## Lancer

Node 18 ou plus, rien à installer.

```
node outils/serveur.js --port 8451     # sert les pages d'exemple sur 127.0.0.1 ; Ctrl+C l'arrête
```

- `http://127.0.0.1:8451/exemple/index.html` : une liste de courses, chaque notion y sert une fois ;
- `http://127.0.0.1:8451/exemple/carnet.html` : la page de la capture ;
- `http://127.0.0.1:8451/exemple/mouvements.html` et `/exemple/transitions.html` : les mouvements et les transitions ;
- `http://127.0.0.1:8451/recettes/index.html` : onglets, dessin, cadran, glossaire.

## Ce qu'il y a dedans

| Dossier | Contenu |
|---|---|
| `noyau/` | signaux, dérivés, effets, portées, `el()`, listes à clés, scènes, SVG |
| `graphique/` | hasard à graine, bruit, courbes, couleurs, boucle d'images unique, toile qui ne se repeint que si une donnée change |
| `transitions/`, `mouvements/` | passer d'une vue à l'autre, trier en glissant, ressorts, jetons de style, thèmes clair et sombre |
| `exemple/`, `recettes/` | des pages complètes à lire et à copier |
| `essais/`, `outils/` | les essais, un faux DOM, la pesée, le budget, un audit d'accessibilité |
| `terrain/` | trois copies figées d'un même site réel : l'original, la même page servie au mieux, et la version sur Nervure ; elles servent de comparaison |
| `version-figee/` | la dernière version prête à copier dans un site (2.2.0), avec l'empreinte de chaque fichier ; les sources, elles, sont en 2.3.0 |
| `faisabilite/` | deux petites études, pas faites pour servir en ligne |

La documentation commence par [`COMMENT-CA-MARCHE.md`](COMMENT-CA-MARCHE.md). Ensuite : [`GUIDE-DE-PORTAGE.md`](GUIDE-DE-PORTAGE.md),
[`TRANSITIONS.md`](TRANSITIONS.md), [`GRAPHIQUE.md`](GRAPHIQUE.md), [`CONVENTIONS-MOUVEMENT.md`](CONVENTIONS-MOUVEMENT.md) et
[`MESURES.md`](MESURES.md).

## Ce qui a été construit

### 1. Mesurer avant d'écrire

Un site réel, écrit à la main, sert de terrain. Il a été pesé, ses nœuds comptés, puis servi au mieux sans rien changer d'autre : c'est le « point zéro », la seule comparaison honnête
pour un nouveau noyau.

- *Choix* : compter des nœuds, des gestes et des octets, qui ne dépendent pas de la machine, avant de compter des millisecondes.
- *Résultat* : sur l'original, cinq tris de 43 cartes recréent 1 087 nœuds chacun alors qu'aucun n'est nécessaire. C'est la cible du noyau : zéro.

### 2. Les signaux et les éléments

Un signal sait qui le lit ; écrire une valeur ne réveille que les endroits de la page qui en dépendent. `el()` crée les éléments un par un, avec des attributs pris dans une table fermée. Une liste à clés
déplace ses lignes au lieu de les refaire.

- *Choix* : ni DOM virtuel, ni compilateur, ni gabarits en texte. Les modules se chargent tels quels, et les types sont écrits en JSDoc.
- *Essais* : parmi mille lignes, changer un nom récrit un texte ; en échanger deux fait deux déplacements ; mille allers et retours entre deux pages ne laissent ni nœud ni écouteur.

### 3. Le portage d'un vrai site

Le terrain a été réécrit sur le noyau, avec le même rendu et les mêmes adresses. Les retouches à la main de la page passent de 50 à 13 : autant d'occasions d'oubli en moins. Le noyau n'a
pas rendu l'ouverture plus rapide, et les mesures le disent.

- *Choix* : un portage par étapes réversibles, décrit dans [`GUIDE-DE-PORTAGE.md`](GUIDE-DE-PORTAGE.md), avec une empreinte de chaque page avant et après.
- *Essais* : la même visite automatique est jouée sur les trois versions du site.

### 4. Le dessin et les mathématiques

Neuf modules à part, qu'un site qui ne dessine pas ne charge jamais : hasard à graine, bruit, couleurs OKLCH, courbes, ressorts, une seule boucle d'images pour toute la page, une toile qui ne se
repeint que si une donnée lue a changé.

- *Choix* : des valeurs de référence calculées par un autre programme, et des tolérances écrites avant le code.
- *Essais* : chaque module est comparé à ces références.

### 5. Une version figée, à copier

Pas de paquet : un dossier avec le noyau, ses essais, son mode d'emploi, et l'empreinte de chaque fichier. Un outil le pose dans un site et sait dire si quelqu'un l'a retouché.

- *Choix* : la dépendance est visible dans le dépôt qui l'emploie, relisible, et ne change que si on le décide.

### 6. Les transitions

Fondu entre deux vues, cartes qui glissent à leur place, retour au même endroit et au même focus, travail coupé en tranches.

- *Choix* : l'API de transitions du navigateur là où elle existe ; ailleurs, la page change tout de suite. Une animation n'est jamais une condition pour naviguer.
- *Essais* : ordre des étapes, place, focus et mouvement réduit, puis les mêmes gestes dans un vrai navigateur.

### 7. Les mouvements et les jetons

Des couleurs, des tailles et des durées communes, deux thèmes, trois personnalités ; puis des panneaux, bulles, fenêtres, champs, ressorts, gestes, révélations au défilement, et un passage entre deux
pages séparées.

- *Choix* : le compositeur du navigateur d'abord (`transform`, `opacity`), et un état final toujours lisible sans animation.
- *Mesures* : chaque mouvement est joué par un vrai clic dans Edge ; tous répondent en 64 ms ou moins, sans tâche de plus de 50 ms.

### 8. Le budget et l'accessibilité

Des plafonds de poids, de requêtes, de gestes et de mémoire sont gardés par des essais : les dépasser les fait échouer. Un audit ouvre douze vues dans les deux thèmes, à deux largeurs, et contrôle contrastes,
cibles, noms, rôles et parcours au clavier.

- *Choix* : relever un plafond oblige à écrire pourquoi. C'est arrivé une fois, pour le bouton de thème.
- *Mesures* : 7 038 octets pour le noyau, sans commentaires et en brotli, sous un plafond de 7 200.

## Les essais

```
npm test                               # 523 essais, une minute environ, sans navigateur
node outils/essayer-au-navigateur.js   # 176 essais dans Edge sans fenêtre (NAVIGATEUR=chemin pour un autre Chromium)
```

Les extraits de code de `COMMENT-CA-MARCHE.md` et de `GUIDE-DE-PORTAGE.md` sont exécutés par ces essais, sauf ceux marqués « extrait ».

## Sécurité

Les protections en place, par type :

- **Le contenu est du texte, jamais du HTML.** Le noyau n'offre aucun moyen d'insérer du balisage à partir d'une donnée.
- **Une liste blanche** pour les éléments, les attributs et les adresses ; ni gestionnaire ni style en attribut.
- **Compatible avec une politique de sécurité du contenu stricte** : les pages d'exemple tournent sans script ni style en ligne, et sous Trusted Types.
- **Aucune requête réseau** : le noyau ne va chercher aucune donnée, ne pose aucun cookie et n'a aucune dépendance.
- **Des essais automatiques** gardent ces protections, et échouent si l'une d'elles est retirée.

Le site qui emploie Nervure reste chargé de valider ses propres données.

## Limites connues

- Le noyau n'accélère pas l'ouverture d'une page : il s'ajoute à son poids. Il évite du travail quand la page change.
- Il pèse 7 Ko ; la cible de départ était de 4.
- Mesuré et essayé dans Edge et Chrome seulement : ni Firefox, ni Safari, ni vrai téléphone.
- L'audit d'accessibilité est automatique : aucun lecteur d'écran n'a été utilisé.
- Pas de rendu côté serveur, pas de routeur, pas de paquet npm.

## Outils

Projet mené avec Claude Code (Anthropic).

## Contribuer

La règle vaut pour tout le dépôt : une tâche, une branche, une demande de fusion. Le détail est dans [`CONTRIBUTING.md`](../CONTRIBUTING.md), la licence dans [`LICENCE`](../LICENCE), et la façon de signaler un problème de sécurité dans [`SECURITY.md`](../SECURITY.md).
