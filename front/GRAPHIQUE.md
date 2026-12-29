# Le graphique : procédés, calculs, et ce que nous en faisons

Ce que l'informatique graphique apporte à un site, notion par notion : une image pour comprendre, ce qu'il faut savoir,
ce que cela change chez nous, la source. Puis ce que dessinent les trois sites sans dépendance qui ont servi de terrain
(une revue de presse, un site de critiques de films, un laboratoire de physique), le module qui en est tiré (`graphique/`), et les preuves. Sources lues le 22 décembre 2026 ; la date donnée est celle du document. « Essayé » veut dire : joué dans
Chrome 156, sous notre politique de sécurité, par `essais/navigateur/graphique.js`.

Sommaire : [1. Une image arrive à l'écran](#1-comment-une-image-arrive-à-lécran) ·
[2. Où dessiner](#2-où-dessiner) · [3. Les procédés](#3-les-procédés) · [4. Les mathématiques](#4-les-mathématiques) ·
[5. Pour tout le monde](#5-pour-tout-le-monde-et-sans-vider-la-batterie) · [6. Inventaire](#6-ce-que-les-trois-sites-font-déjà) ·
[7. Le module](#7-ce-que-nous-avons-fait) · [8. Les preuves](#8-les-preuves) · [9. WebGL et WebGPU](#9-le-besoin-de-webgl-et-de-webgpu) ·
[10. Non mesuré](#10-ce-qui-nest-pas-mesuré)

## 1. Comment une image arrive à l'écran

### Le budget d'une image : un train qui part à l'heure

Le train part toutes les 16,7 ms (écran à 60 images par seconde) ou 8,3 ms (120). Qui n'est pas sur le quai attend le suivant,
et l'œil voit un à-coup. Le navigateur a besoin d'une partie de ce temps : il en reste environ 10 ms à la page à 60 Hz.

*Chez nous* : l'écran de mesure passe de 60 à 120 Hz selon les moments (mesuré). On ne compte donc jamais en images, toujours en secondes.
Source : [web.dev, Rendering performance](https://web.dev/articles/rendering-performance) ;
[MDN, requestAnimationFrame](https://developer.mozilla.org/en-US/docs/Web/API/Window/requestAnimationFrame) (21/08/2026).

### La chaîne : une affiche qu'on imprime

Choisir les caractères (**style**), placer les blocs (**mise en page**), encrer chaque feuille (**peinture**), poser les feuilles
transparentes les unes sur les autres (**composition**). Changer le texte fait tout refaire ; glisser une feuille déjà encrée, non.

| Ce qu'on change | Ce qui est refait |
| --- | --- |
| la largeur, la police, le texte, `top` | mise en page, peinture, composition |
| une couleur, une ombre | peinture, composition |
| `transform`, `opacity` | la composition seule, sans passer par le fil où tourne notre JavaScript |

*Chez nous* : un décor qui bouge sans fin est une animation CSS de `transform` ou d'`opacity` (la revue et les critiques le font
déjà). Le JavaScript ne sert que si le mouvement se calcule.
Source : [web.dev, Compositor-only properties](https://web.dev/articles/stick-to-compositor-only-properties-and-manage-layer-count) ;
[Chrome, RenderingNG](https://developer.chrome.com/docs/chromium/renderingng-architecture) ;
[Firefox, Rendering overview](https://source.firefox.dev/docs/gfx/RenderingOverview.html).

### Les couches et `will-change` : des calques, qui prennent de la place

Une couche est une feuille à part, gardée par la carte graphique. La glisser ne coûte presque rien ; la garder, si : une fenêtre
de 846 × 949 points prend 3,2 Mo, et 12,8 Mo sur un écran deux fois plus fin (largeur × hauteur × 4 octets). `will-change`
demande une couche d'avance. Trois pièges : il change l'ordre d'empilement, il devient le repère des éléments `fixed` qu'il
contient, et posé partout il annule son propre effet. À poser juste avant, à retirer juste après.
Source : [CSS Will Change 1](https://www.w3.org/TR/css-will-change-1/) (05/05/2022).

### `content-visibility` : les pages d'un livre fermé

On n'encre pas les pages que personne ne regarde. `content-visibility: auto` laisse de côté le style, la mise en page et la
peinture de ce qui est hors de l'écran ; `contain-intrinsic-size` dit la hauteur à réserver, sans quoi l'ascenseur saute.

*Chez nous* : une ligne de CSS sur les affiches du catalogue (`.affiche`).
Source : [web.dev, content-visibility](https://web.dev/articles/content-visibility) (05/08/2020 ; dans tous les navigateurs depuis le
15/09/2025).

### `requestAnimationFrame` : un seul bus

On monte dans le prochain bus au lieu d'en appeler un chacun. Le navigateur appelle toutes les fonctions inscrites juste avant de
fabriquer l'image, avec la même heure pour toutes, et n'appelle personne si l'onglet est caché. Mais une page où dix boucles
montent à chaque fois « au cas où » empêche l'ordinateur de se reposer.

*Chez nous* : `graphique/images.js`, une boucle pour toute la page, qui s'endort quand rien ne bouge.
Source : [HTML, animation frames](https://html.spec.whatwg.org/multipage/imagebitmap-and-animations.html) ;
[WebKit, How Web Content Can Affect Power Usage](https://webkit.org/blog/8970/how-web-content-can-affect-power-usage/) (27/08/2019).

### Worker et `OffscreenCanvas` : une arrière-cuisine

Un long calcul se fait dans l'arrière-cuisine ; la salle continue de servir. Un Worker n'a pas accès à la page ; il peut dessiner
dans une toile qu'on lui confie (`transferControlToOffscreen`) ou rendre une image finie.

*Chez nous* : `maths`, `hasard`, `bruit`, `courbes`, `couleur` et `mouvement` ne touchent pas la page et servent tels quels dans
un Worker. Mais notre politique `trusted-types 'none'` **refuse** `new Worker(…)` (essayé) : l'adresse d'un Worker est une chaîne
qui devient du code. Le laboratoire, qui en a deux, demandera une politique nommée, étroite (`GUIDE-DE-PORTAGE.md`).
Source : [MDN, OffscreenCanvas](https://developer.mozilla.org/en-US/docs/Web/API/OffscreenCanvas) (26/10/2024) ;
[MDN, Trusted Types](https://developer.mozilla.org/en-US/docs/Web/API/Trusted_Types_API) (03/12/2026).

## 2. Où dessiner

| Surface | L'image | À prendre pour | À éviter pour | Sous notre politique |
| --- | --- | --- | --- | --- |
| **CSS** | la peinture des murs | fonds, affiches, transitions, décors sans fin | une forme qui se calcule | des classes ; jamais d'attribut `style` |
| **SVG** | un puzzle : chaque pièce a un nom | formes qu'on lit, qu'on touche, qui s'agrandissent ; quelques centaines de pièces | des milliers de pièces qui changent à chaque image | nœud par nœud, par `svg()` |
| **Canvas 2D** | un tableau noir : on n'y voit que le résultat | des milliers de traits par image, un calcul point par point | du texte à lire, des boutons : il est muet | rien à autoriser |
| **WebGL 2** | une chaîne de montage à triangles | des centaines de milliers de formes | un petit dessin : tout est à refaire, même un trait épais | accepté tel quel (essayé) |
| **WebGPU** | la même usine, refaite à neuf, qui calcule aussi | un calcul massif et son image | un site pour tous : pas encore partout | accepté tel quel (essayé) |

La règle courte : CSS d'abord ; SVG si une pièce a un sens ; toile si les pièces n'en ont plus une par une ; carte graphique
seulement quand une mesure le réclame.

### Les programmes de la carte graphique et la politique de sécurité

WebGL et WebGPU reçoivent leurs programmes (« shaders ») sous forme de texte. Ce n'est pas du JavaScript : il ne lit ni la page, ni
les cookies, et le navigateur le vérifie avant de le traduire. Les textes disent la même chose de trois côtés : `unsafe-eval` ne
concerne que la compilation de JavaScript ; la liste des puits de Trusted Types ne cite ni toile, ni WebGL, ni WebGPU ;
`shaderSource` prend une chaîne ordinaire. **Essayé** sous `script-src 'self'; trusted-types 'none'` : un programme WebGL 2 est
compilé, peint un triangle et on relit la bonne couleur ; un programme WebGPU calcule quatre carrés, on relit 0, 1, 4, 9. Aucune
violation, aucun `unsafe-eval`.
Source : [WebGL 1](https://registry.khronos.org/webgl/specs/latest/1.0/) et [2](https://registry.khronos.org/webgl/specs/latest/2.0/)
(30/06/2026) ; [WebGPU](https://www.w3.org/TR/webgpu/) (16/11/2026) ; [CSP 3](https://www.w3.org/TR/CSP3/) ;
[MDN, CSP](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Content-Security-Policy).

### WebGPU, fin 2026

| Navigateur | État |
| --- | --- |
| Chrome, Edge | Windows x86, macOS, ChromeOS depuis 113 ; Android 12 et plus depuis 121 ; Linux en partie (144, 147) ; Windows ARM64 derrière un réglage |
| Firefox | Windows depuis 141, macOS ARM depuis 145 ; Linux en version d'essai ; Android derrière un réglage |
| Safari | depuis la version 26 |

Il n'est pas « Baseline », et demande une page en https (ou locale).
Source : [Implementation status](https://github.com/gpuweb/gpuweb/wiki/Implementation-Status) (02/10/2026) ;
[MDN, WebGPU](https://developer.mozilla.org/en-US/docs/Web/API/WebGPU_API) (02/09/2026).

### Trois outils de CSS

- **`@property`** : dire au navigateur qu'une variable est une couleur. Il sait alors l'animer, et la donne *calculée* à qui la lit.
  C'est ce qu'il faut à une toile : sans cela, elle reçoit le texte `light-dark(…)`, qu'un pinceau refuse sans rien dire (essayé).
  Source : [MDN](https://developer.mozilla.org/en-US/docs/Web/CSS/Reference/At-rules/@property) (partout depuis juillet 2024).
- **Animations pilotées par le défilement** (`animation-timeline`) : une animation dont l'aiguille des secondes est l'ascenseur. Sans
  JavaScript. Source : [MDN](https://developer.mozilla.org/en-US/docs/Web/CSS/Reference/Properties/animation-timeline) (16/09/2026 ;
  partout depuis octobre 2026). La revue l'emploie déjà, sous `@supports`.
- **Houdini Paint** : un petit programme qui peint un fond. Accepté sous notre politique (essayé), mais Chromium seulement : écarté.
  Source : [MDN](https://developer.mozilla.org/en-US/docs/Web/API/CSS_Painting_API) (05/08/2025).

## 3. Les procédés

### Rastériser : colorier un carrelage

Une forme est exacte, l'écran est un carrelage. On colorie les carreaux dont le **centre** est dans la forme. Quand un centre
tombe pile sur le bord commun de deux triangles, une règle fixe l'attribue à un seul : ni trou, ni double couche.
Source : [Microsoft, Rasterization rules](https://learn.microsoft.com/en-us/windows/win32/direct3d11/d3d10-graphics-programming-guide-rasterizer-stage-rules) (08/09/2026).

### L'anticrénelage : un carreau à moitié couvert, peint à moitié

Un bord oblique fait un escalier. On donne à chaque carreau une couleur proportionnée à la part couverte. Le piège : deux formes
qui se touchent à mi-carreau donnent chacune la moitié, et le fond transparaît en un fil clair. Le remède : les faire se
chevaucher d'un point (`recettes/page.js`, les cases de couleurs) ou les placer sur des points entiers.
Source : [SVG 2, peinture](https://www.w3.org/TR/SVG2/painting.html) (06/10/2026), propriété `shape-rendering`.

### Remplir : compter les clôtures qu'on traverse

Suis-je dans le pré ? Je marche droit vers l'horizon et je compte les clôtures. Règle « pair-impair » : un nombre impair, je suis
dedans. Règle « non nul », celle par défaut : on ajoute 1 si la clôture va vers la droite, on retire 1 si elle va vers la gauche ;
autre chose que zéro, je suis dedans. Les deux ne diffèrent que si le tracé se recoupe (une étoile). (Même source.)

### La courbe de Bézier : un fil tiré par des aimants

Le fil part du premier point, arrive au dernier ; ceux du milieu l'attirent sans qu'il les touche. Le point à la part *t* se trouve
par la **construction de De Casteljau** : relier les points voisins, marquer chaque segment à la part *t*, recommencer avec les
marques jusqu'à n'en avoir qu'une. En chemin, on a les deux moitiés de la courbe ; et comme une courbe reste toujours entre ses
aimants, couper jusqu'à ce qu'ils touchent presque la corde donne des segments aussi fidèles qu'on veut.

*Chez nous* : `couperBezier`, `surBezier`, `aplatir(points, tolerance)`.
Source : [Pomax, A Primer on Bézier Curves](https://pomax.github.io/bezierinfo/).

### Passer par des points : une route qui traverse tous les villages

La courbe de Catmull et Rom passe par chaque point, avec une direction donnée par ses voisins. Réglée sur la distance entre les
points, elle peut faire une boucle entre deux villages trop proches ; réglée sur la **racine** de la distance (« centripète »),
jamais. *Chez nous* : `passerPar(points)`, et un essai qui cherche la boucle.
Source : [Yuksel, Schaefer et Keyser](http://www.cemyuksel.com/research/catmullrom_param/) (2011).

### Simplifier : tendre une corde

Une simulation donne vingt mille points ; l'œil n'en voit que quelques centaines. On tend une corde entre les bouts, on garde le
point qui s'en écarte le plus, on recommence de part et d'autre (Ramer, Douglas et Peucker). *Chez nous* : `simplifier`. Une
spirale de 20 000 points tient en 789, à un dixième de point près. Un tracé régulier (dents de scie) ferait couper toujours au bord, et
coûterait le carré du nombre de points : au-delà de cinquante étages, on coupe au milieu. L'écart permis est tenu ; il reste
un peu plus de points (18 % sur une oscillation serrée, aucun sur la spirale).

### L'alpha : des vitres teintées

L'opacité dit quelle part de la lumière la vitre arrête. Poser une vitre sur une autre se calcule en une ligne si l'on range la
couleur **déjà multipliée** par son opacité : `résultat = dessus + dessous × (1 − opacité du dessus)`. C'est aussi la seule façon
juste d'interpoler : entre un rouge plein et un transparent (qui est un « noir absent »), une moyenne naïve passe par un gris sale.
Source : [Compositing and Blending 1](https://www.w3.org/TR/compositing-1/) (21/03/2024).

### Le dégradé : une rampe, pas un escalier

Entre deux couleurs, tout dépend du plan sur lequel on trace la ligne droite. Sur les numéros de l'écran, le milieu d'un rouge et
d'un vert est un brun sombre : la clarté tombe de 0,56 à 0,48 avant de remonter à 0,69. Dans Oklab, elle monte d'un pas régulier
(`recettes/`, onglet « Le dessin »). *Chez nous* : `melangerCouleurs`, ou quelques arrêts calculés qu'on donne au dégradé du
navigateur (`recettes/paysage.js`).

### Le bruit : un drap posé sur des piquets

Un hasard brut fait de la neige de télévision. Un **bruit** est un hasard sans secousses.

- *Bruit de valeur* : des piquets de hauteurs tirées au sort, un drap entre eux. Simple ; on devine un peu la grille.
- *Bruit de Perlin* : tous les piquets à la même hauteur, c'est la **pente** du drap qu'on tire au sort. Plus naturel.
- *Bruit simplex* : la même idée sur une grille de triangles ; moins de piquets à consulter dès la 3D. Son brevet a expiré le
  8 janvier 2022. Pas codé : en 2D, l'écart ne se voit pas.
- *Fractal* : le même bruit superposé, chaque fois deux fois plus serré et deux fois plus faible. Les montagnes, puis les rochers,
  puis les cailloux.

*Chez nous* : `bruitDeValeur` (identique à celui du laboratoire), `bruitDePerlin`, `fractal`.
Source : [Perlin, Improved Noise](https://mrl.cs.nyu.edu/~perlin/noise/) (2002) ; [brevet US6867776B2](https://patents.google.com/patent/US6867776B2/en).

### Le hasard à graine : un jeu de cartes déjà mélangé

La graine est le numéro du paquet. Même paquet, mêmes cartes : la couverture du 22 décembre est la même pour tous, sans rien
enregistrer. *Chez nous* : `empreinte` (un texte devient un nombre : FNV-1a), `hasard` (mulberry32). Les deux étaient déjà
dans deux sites, copiés. Leurs limites, à savoir : jamais pour un secret, et mulberry32 ne produit pas toutes les valeurs
possibles (son auteur le dit) ; pour des étoiles, cela ne se voit pas.
Source : [RFC 9923](https://www.rfc-editor.org/rfc/rfc9923.html) (février 2026) ;
[mulberry32](https://gist.github.com/tommyettinger/46a874533244883189143505d203312c) (domaine public).

### Le champ de distance : un mètre ruban

Pour chaque point, la distance au bord de la forme, négative dedans. Un disque : `longueur(p) − rayon`. Avec cette seule valeur on
fait un bord net à toute échelle, un halo, un contour, la fusion de deux formes. C'est l'outil des programmes de carte graphique ;
sur une toile ordinaire, `arc()` et un dégradé font le même travail pour moins cher. Pas codé.
Source : [Quilez, 2D distance functions](https://iquilezles.org/articles/distfunctions2d/).

### Les particules : une poignée de confettis

Le feu, la pluie, la poussière n'ont pas de surface. On lance beaucoup de grains simples : chacun naît, bouge, change, meurt.
*Chez nous* : une boucle, `hasard` pour les tirer et `pasFixe` pour les faire avancer ; aucun module à part.
Source : [Reeves, Particle Systems](https://history.siggraph.org/?p=106060) (SIGGRAPH 1983 ; fiche et résumé lus, pas l'article).

### Lisser une trajectoire : la main qui tremble

Suivre une main de trop près montre ses tremblements, de trop loin la fait traîner. Le filtre « 1 € » regarde la vitesse : lent, il
lisse beaucoup ; rapide, il suit. Aucun de nos sites ne dessine à la main : pas codé. Pour une aiguille ou une vue qui rejoint sa
cible, un ressort suffit (`suivre`). Source : [Casiez, Roussel et Vogel](https://gery.casiez.net/1euro/) (CHI 2012).

## 4. Les mathématiques

### Vecteurs : des trajets

« Trois pas à droite, deux vers le bas. » On les ajoute, on les allonge. Le **produit scalaire** dit si deux trajets vont dans le
même sens ; le **produit en croix**, de quel côté l'un part de l'autre. *Chez nous* : `ajouter`, `soustraire`, `grandir`,
`scalaire`, `croix`, `longueur`, `unitaire`, `polaire`. La longueur passe par `Math.sqrt`, la même partout, et non par
`Math.hypot`, dont la précision dépend du navigateur.
Source : [MDN, Math](https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/Math) (10/07/2025).

### Matrices : des feuilles de calque

Déplacer, tourner, agrandir : six nombres suffisent, et enchaîner deux gestes donne encore six nombres. L'ordre compte : tourner
puis avancer n'est pas avancer puis tourner. La troisième ligne, toujours `0 0 1` et qu'on n'écrit pas, est l'astuce des
**coordonnées homogènes** : c'est elle qui permet au déplacement d'être une multiplication comme les autres. *Chez nous* :
`composer` dans l'ordre de `transform` en CSS, `appliquer`, et `inverser`, pour savoir ce que la souris montre dans un dessin
déplacé. Source : [CSS Transforms 1](https://www.w3.org/TR/css-transforms-1/) (14/02/2019).

### La perspective : des rails de chemin de fer

Loin, les rails se rapprochent : on divise la largeur par la distance. En coordonnées homogènes, la distance se range dans le
quatrième nombre, et la division vient à la fin. *Chez nous* : CSS le fait (`perspective`), et le paysage des recettes s'en passe :
ce qui est loin est plus pâle, l'œil fait le reste. Source : [CSS Transforms 2](https://www.w3.org/TR/css-transforms-2/) (09/11/2021).

### Les quaternions : une boussole pour les rotations en 3D

Mélanger deux orientations en 3D angle par angle fait vriller l'objet. Un quaternion range l'axe et l'angle en quatre nombres, et le
chemin le plus court se suit sur une sphère (« slerp »). *Chez nous* : aucun site ne tourne un objet en 3D. Pas codé. Dans le plan,
le besoin est réel et tient en une ligne : `melangerAngles` va de 350° à 10° en passant par 0°, pas par 180°. (Même source.)

### Interpoler : un curseur entre deux valeurs

`melanger(a, b, t)` va de `a` à `b`. Écrit `(1 − t)·a + t·b`, il arrive exactement à `b` ; écrit `a + t·(b − a)`, pas toujours
(de 100 à 0,1, il s'arrête à 0,09999999999999432). `situer` fait l'inverse, `lisser` adoucit départ et arrivée.

### L'accélération : un train à horaire fixe

L'heure de départ et l'heure d'arrivée sont fixées ; la courbe dit comment on démarre et comment on freine. `cubic-bezier(x1, y1, x2,
y2)` est une courbe de Bézier dont l'abscisse est le temps : à une heure donnée, il faut d'abord retrouver *t*, par dichotomie.
*Chez nous* : `acceleration`, la même courbe que CSS à un millionième près, pour animer sur une toile ce que CSS anime ailleurs.
Source : [CSS Easing 2](https://www.w3.org/TR/css-easing-2/) (29/08/2024).

### Le ressort : un ferme-porte

Pas d'horaire : la porte revient d'où qu'elle parte, et si on la repousse en route, elle repart de là avec son élan. C'est ce
qui manque à une courbe d'accélération, qui saute quand la cible change. L'équation (raideur, frein, masse) a une solution
exacte : *Chez nous*, `ressort` la calcule d'un coup, donc le mouvement est le même à 30, 60 ou 144 images par seconde, et rien ne
peut s'emballer. `suivre(source)` en fait un signal.
Mécanisme comparé à [WebKit, SpringSolver](https://raw.githubusercontent.com/WebKit/WebKit/main/Source/WebCore/platform/graphics/SpringSolver.h).

### Le pas fixe : un métronome dans un train

Une simulation (un pendule, une orbite) avance par petits pas. Si le pas est la durée de l'image, elle change avec l'écran, et une
image très longue la fait exploser. Le métronome, lui, bat toujours pareil : on met le temps écoulé dans une réserve, on y prend
autant de pas entiers qu'elle en contient, et le reste sert à dessiner entre deux états. Au-delà de quelques pas par image, on
oublie le retard : le rattraper en créerait davantage (la « spirale de la mort »). *Chez nous* : `pasFixe`.
Source : [Fiedler, Fix Your Timestep!](https://gafferongames.com/post/fix_your_timestep/) (10/06/2004).

### Les couleurs : un nuancier, une quantité, un plan de ville

- **sRGB** : `#808080` est un numéro sur un nuancier, pas la moitié de la lumière. Les numéros sont serrés dans les tons foncés, où
  l'œil distingue mieux : c'est la **correction gamma**.
- **Linéaire** : la vraie quantité de lumière. Il faut y revenir pour additionner ou mesurer (`versLineaire`, `versSrgb`).
- **Oklab** : un plan où deux pas égaux ont l'air égaux. C'est là que CSS mélange par défaut les couleurs modernes. **OkLCh** est
  le même plan en clarté, vivacité et teinte.
- **P3** : une boîte de crayons plus vifs. Certains écrans l'ont, pas celui-ci (mesuré). Une toile le demande par
  `{ colorSpace: 'display-p3' }`. Pas utilisé : nos couleurs tiennent dans sRGB.
- **Hors de l'écran** : une couleur trop vive se coupe (elle change de teinte) ou pâlit (elle la garde). `depuisOklch` pâlit.

Source : [Ottosson, Oklab](https://bottosson.github.io/posts/oklab/) (matrices du 25/01/2021, domaine public) ;
[CSS Color 4](https://www.w3.org/TR/css-color-4/) (17/12/2026) ;
[MDN, getContext](https://developer.mozilla.org/en-US/docs/Web/API/HTMLCanvasElement/getContext) (02/07/2025).

### Le contraste : lire au soleil

Le rapport entre la lumière du fond et celle de l'encre, de 1 à 21 : 4,5 au moins pour un texte, 3 pour un grand titre, sans
arrondir. *Chez nous* : `contraste`, et `encreSur(fond)` qui choisit l'encre. **APCA**, souvent annoncé comme son remplaçant,
n'est pas une norme : le brouillon de WCAG 3 dit que l'algorithme reste à choisir. Pas codé.
Source : [WCAG 2.2, contraste](https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html) ;
[WCAG 3, brouillon](https://www.w3.org/TR/wcag-3.0/) (10/09/2026).

### Les nombres à virgule : une règle graduée

Entre deux graduations, on arrondit. Le danger n'est pas une petite erreur, c'est de **soustraire deux nombres presque égaux** : il ne
reste que l'erreur. Le ressort très freiné est écrit pour l'éviter (`Math.expm1`). Et comme les navigateurs peuvent différer au
dernier chiffre, on arrondit *avant* de comparer deux images. Source : [Goldberg](https://docs.oracle.com/cd/E19957-01/806-3568/ncg_goldberg.html) (1991).

## 5. Pour tout le monde, et sans vider la batterie

- **Une toile est muette.** Pour un lecteur d'écran, c'est un rectangle. `peindre` refuse une toile sans nom, sauf si elle se dit
  décor (`aria-hidden`). Source : [HTML, canvas](https://html.spec.whatwg.org/multipage/canvas.html) ;
  [SVG-AAM](https://www.w3.org/TR/svg-aam-1.0/) (16/12/2026).
- **Le mouvement se refuse.** `prefers-reduced-motion` dit ce que veut la personne ; et tout ce qui bouge seul plus de cinq secondes à
  côté d'un texte doit pouvoir s'arrêter (WCAG 2.2.2, niveau A). *Chez nous* : un signal, `mouvement`, pour les deux ; `animer` lui
  obéit, sauf si l'on écrit `essentiel: true`.
  Source : [WCAG, Pause, Stop, Hide](https://www.w3.org/WAI/WCAG22/Understanding/pause-stop-hide.html).
- **Au repos, zéro.** Une page où rien ne bouge ne doit rien demander au processeur : ni boucle qui tourne à vide, ni toile
  repeinte pour rien, ni dessin hors de l'écran. Source : WebKit (2019), cité plus haut.

## 6. Ce que les trois sites font déjà

Relevé le 22 décembre 2026 sur un PC portable, fenêtre de 846 × 949, un point d'écran par point de page. **Ce n'est pas un téléphone.** Le temps d'une toile est celui des
ordres donnés, pas celui de la carte graphique.

| Site | Technique | Ampleur mesurée |
| --- | --- | --- |
| **Revue** `front/art.js` | une couverture SVG par jour et par rubrique, tirée d'une graine ; animée en CSS | sur 365 jours, de 60 à 402 nœuds par couverture ; composer 0,2 à 2,6 ms, créer les nœuds 2,2 à 5,2 ms, mettre en page 1,7 à 3,8 ms (médianes) ; 13 animations CSS |
| **Critiques** `site/vignette.js` et CSS | affiches et marquise entièrement en classes CSS, tirées du titre ; ni toile ni SVG | catalogue : 43 affiches, 372 dégradés, 119 ombres, 45 animations d'arrivée |
| **Laboratoire** `page/*.js` | 54 toiles, 14 scènes animées, cadrans SVG, ciel en bruit, 3 Workers | 388 à 7 359 ordres par image ; voir ci-dessous |

Le laboratoire a **neuf boucles d'images** (`app`, `cartes`, `couvertures`, `dilatation`, `laboratoire`, `lagrange`, `libration`,
`lumiere`, `photons`). Chacune redemande une image sans condition : neuf rappels par image dans tous les onglets, même section
cachée, même après « Arrêter les animations ».

| Onglet | ms par image, médiane (95 % sous) | Onglet | ms par image, médiane (95 % sous) |
| --- | --- | --- | --- |
| Accueil | 1,0 (3,9) | Lumière | 2,4 (30,7) |
| Mercure | 7,8 (18,2) | Libration | 4,2 (17,5) |
| Dilatation | 1,3 (14,9) | GPS | 0,5 (3,7) |
| Laboratoire | 32 à 50 tant que ses cartes se calculent : au-dessus des 16,7 ms | | |

**Pourquoi l'onglet Laboratoire dépasse.** Chaque module se réserve sagement 5 ou 6 ms de calcul par image, puis dessine. Mais ils ne se
connaissent pas : `laboratoire` prend 13,1 ms, `cartes` 15,2, `photons` 8,0 (médianes d'une seconde mesure, 40,8 ms en tout). Trois
budgets raisonnables, additionnés, n'en font plus un.

**Ce qui est écrit plusieurs fois** : l'empreinte FNV-1a (revue, critiques) ; le tirage mulberry32 (revue, laboratoire) ; la lecture d'une
couleur `#rrggbb` (trois fois dans le laboratoire) ; l'adoucissement `3t² − 2t³` (deux fois) ; créer un nœud SVG (revue avec liste
blanche, laboratoire sans) ; un angle et un rayon donnent un point (au moins trois fois) ; avancer le long d'un tracé (deux fois) ;
la même accélération `0.2, 0.7, 0.2, 1` dans les trois sites.

## 7. Ce que nous avons fait

Neuf petits modules dans `graphique/`, à côté du noyau. **Rien n'entre dans le noyau** : un site qui ne dessine pas n'en charge pas un
octet.

| Module | Ce qu'il donne | brotli | Page ? |
| --- | --- | ---: | --- |
| `maths.js` | mélanger, borner, lisser ; vecteurs ; matrices du plan | 833 | non |
| `hasard.js` | empreinte d'un texte, tirage à graine | 436 | non |
| `bruit.js` | valeur, Perlin, fractal | 716 | non |
| `courbes.js` | Bézier, courbe par des points, simplifier, longer, écrire un tracé | 1 320 | non |
| `couleur.js` | sRGB, linéaire, Oklab, OkLCh, contraste | 1 242 | non |
| `mouvement.js` | accélération, ressort, pas fixe | 779 | non |
| `ecran.js` | préférence, finesse, taille, visibilité, mouvement permis, en signaux | 519 | oui |
| `images.js` | `animer`, `suivre` : la boucle unique | 876 | oui |
| `toile.js` | `peindre`, `teintes` : la couche Canvas 2D | 881 | oui |
| **les neuf** | | **6 318** | |

La couche SVG existait : `noyau/svg.js` (677 octets), une liste blanche de noms et de formes de valeurs, jamais de texte HTML.

Ce que chargerait chaque site, en plus du noyau et livré en un fichier : critiques 369 octets (`hasard`) ; revue 369 aussi, 840 si elle
prend `svg` ; laboratoire 2 108 pour ses cadrans et la boucle unique, 5 353 s'il prend tout sauf `courbes`.

**La boucle.** Une animation s'inscrit avec sa condition : `animer(visible(toile), (duree) => …)`. S'il y a un inscrit, la page demande
une image ; s'il n'y en a plus, plus rien. Dans une image, d'abord ce qui bouge, puis ce qui se repeint : le mouvement et sa
peinture tiennent dans la même image. Une animation qui échoue s'arrête et le dit ; les autres continuent.

**La toile.** `peindre(toile, dessiner)` suit les signaux que le dessin lit, comme un trou de la page. Cinquante écritures dans la même
image font une seule peinture ; hors de l'écran, zéro. Une toile qui dort doit pourtant se réveiller seule dans deux cas qu'une boucle
sans fin ne connaît pas. Quand on zoome, sa taille dans la page ne change pas, mais ses points ne sont plus ceux de l'écran : sans
rien faire elle reste floue, et le navigateur ne prévient que si on lui pose la question
([MDN, devicePixelRatio](https://developer.mozilla.org/en-US/docs/Web/API/Window/devicePixelRatio), 13/11/2026). Et il peut la vider,
puis la rendre blanche ([MDN, contextrestored](https://developer.mozilla.org/en-US/docs/Web/API/HTMLCanvasElement/contextrestored_event),
26/10/2026 ; Chrome et Firefox). C'est le prix du sommeil, payé une fois pour toutes dans `toile.js`.

**Ce que nous n'avons pas fait, et pourquoi** : simplex, quaternions, champs de distance, filtre 1 €, APCA (aucun besoin relevé, ou
pas une norme) ; WebGL et WebGPU (section 9) ; une « scène » d'objets à dessiner, qui serait un second DOM.

## 8. Les preuves

**Les nombres.** Les valeurs attendues ont été calculées à part (`essais/graphique/references.py` : Python, 50 chiffres, d'autres
méthodes) et les tolérances écrites, puis enregistrées dans git, *avant* le code. L'essai a servi dans les deux sens : la référence
du ressort très freiné était fausse (ses termes montent à 10³⁵⁰ avant de s'annuler : il fallait 500 chiffres).

| Quoi | Tolérance écrite d'avance | Second juge, dans le navigateur |
| --- | --- | --- |
| hasard, empreintes, bruit de valeur | aucune : exact | |
| Bézier, Perlin, Oklab, contraste | 10⁻¹² | `color-mix()`, `oklch()` : à un octet près |
| ressort | 10⁻⁹ | |
| accélération | 10⁻⁶ | `cubic-bezier()` de ce navigateur |
| matrices | | `DOMMatrix`, 300 suites au hasard |
| tracés | | `getTotalLength`, `getPointAtLength`, `Path2D` |

**Même graine, même image.** Sans navigateur, un faux pinceau note les ordres et en rend une empreinte ; dans le navigateur, on
compare tous les points de l'écran. Sur les trois sites :

| Porté sur nos modules (copies jetables) | Résultat |
| --- | --- |
| Revue : les 1 825 couvertures d'une année (365 jours × 5 rubriques) | identiques, caractère par caractère ; dans `art.js`, 27 lignes retirées, 4 ajoutées |
| Critiques : les affiches de 1 455 textes du site, puis de 3 000 titres tirés au hasard (cet essai-là reste : `essais/terrain/`) | mêmes classes, toutes |
| Laboratoire : 700 000 tirages, la poussière du ciel (64 000 points) | identiques |
| Laboratoire : ses neuf boucles remplacées par `animer` ; onze fichiers touchés, 37 lignes retirées, 32 ajoutées | dessins identiques, point par point : animations coupées, les sept onglets et toutes leurs toiles ; en mouvement, cinq instants pour deux scènes et deux pour l'accueil |

`GUIDE-DE-PORTAGE.md` dit comment porter un site.

**Le travail par image**, mesuré sur un PC portable (pas un téléphone) :

| | Avant | Après |
| --- | --- | --- |
| Laboratoire, rappels par image dans un onglet animé | 9 | 1 |
| Laboratoire, animations arrêtées (accueil, GPS, lumière) | 9 | 0 |
| Laboratoire, temps par image (Mercure ; libration), à dessin égal | 5,3 ; 3,2 ms | 5,0 ; 2,7 ms : pareil, au bruit de mesure près |
| Page des recettes : pendule calculé 240 fois par seconde, toile et cadran | | 0,6 ms (95 % sous 1,5) |
| Page des recettes : repeindre le paysage (1 599 ordres) | | 1,6 à 3,8 ms |

Le module ne dessine pas plus vite que le code d'avant : il **évite de dessiner pour rien**. Le gain est au repos et hors de l'écran.

## 9. Le besoin de WebGL et de WebGPU

**Non, d'après l'inventaire.** Le seul onglet au-dessus du budget l'est parce que trois modules calculent en même temps sur le fil de la
page et redessinent leur carte à chaque image, même quand elle n'a pas changé (section 6). Pour `laboratoire`, mesuré à part :
6,5 ms de calcul, 4,5 ms de dessin. Les remèdes sont un Worker, que le site emploie déjà pour trois autres calculs, et `peindre`, qui
ne redessine que ce qui a changé ; pas une carte graphique. Tout le reste tient sous 8 ms en médiane avec des toiles ordinaires.

**Ce que cela coûterait.** L'essai qui peint un seul triangle uni prend une vingtaine de lignes en WebGL 2. Il faudrait refaire ce que la
toile donne : traits épais, texte, dégradés, dessin perdu quand la carte se remet à zéro, et toujours un repli en 2D.

**Ce qui ferait changer d'avis** : une nuée de plus de cent mille grains, un champ calculé point par point à chaque image (un
fluide, une lentille gravitationnelle en direct), ou un vrai objet en 3D. On prendrait alors WebGL 2 d'abord, présent partout depuis
septembre 2021 ([MDN](https://developer.mozilla.org/en-US/docs/Web/API/WebGL2RenderingContext), 16/10/2024), et WebGPU pour du calcul,
avec repli. Côté sécurité, rien ne s'y oppose : c'est vérifié.

## 10. Ce qui n'est pas mesuré

- **Un téléphone.** Tous les temps viennent d'un PC portable, chargé par d'autres programmes.
- **Les couches, les repeintures, la mémoire de la carte graphique** : l'outil de mesure ne les compte pas. Les outils de développement de
  Chrome le font (Rendu, « Paint flashing » et « Layer borders ») ; c'est à regarder à la main.
- **La consommation d'énergie** : ce sont des rappels évités qui sont mesurés, pas des watts.
- **Firefox et Safari** : les essais du navigateur n'ont tourné que dans Chrome 156. La page `essais/navigateur/index.html` s'ouvre
  dans n'importe lequel.
- **Lus en partie ou pas du tout** : les longues normes ont été lues aux passages utiles. Trois références classiques n'étaient pas
  accessibles (l'article de Valve sur les champs de distance, celui de Gustavson sur le simplex, le site du livre *Physically Based
  Rendering*) : rien ici ne s'appuie dessus.
