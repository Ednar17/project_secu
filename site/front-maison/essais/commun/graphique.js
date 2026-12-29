// Les essais des calculs de graphique/, joués sous Node et dans un vrai navigateur. Deux juges : des valeurs calculées à
// part (essais/graphique/references.py : autre langage, 50 chiffres, autres méthodes) et des propriétés qui doivent tenir
// pour des cas tirés au hasard. Les tolérances sont dans references.py, écrites avant le code.

import { bruitDePerlin, bruitDeValeur, fractal } from '../../graphique/bruit.js';
import { contraste, depuisOklab, depuisOklch, ecrireHexa, encreSur, lireCouleur, melangerCouleurs, oklab, oklch } from '../../graphique/couleur.js';
import { aplatir, couperBezier, leLongDe, passerPar, simplifier, surBezier, tracer, tracerCourbes } from '../../graphique/courbes.js';
import { disperser, empreinte, hasard, rangDe } from '../../graphique/hasard.js';
import {
  IDENTITE, TOUR, agrandissement, ajouter, appliquer, arrondir, borner, composer, croix, deplacement, grandir, inverser, lisser,
  longueur, melanger, melangerAngles, polaire, radians, rotation, scalaire, situer, soustraire, unitaire,
} from '../../graphique/maths.js';
import { acceleration, pasFixe, ressort } from '../../graphique/mouvement.js';
import { REFERENCES } from '../graphique/references.js';
import { creerHasard } from './hasard.js';
import { egal, leve, proche, vrai } from './verifier.js';

const T = REFERENCES.tolerances;

/** La distance d'un point à une suite de segments. */
function distanceA(ligne, p) {
  return Math.min(...ligne.slice(1).map((b, i) => {
    const ab = soustraire(b, ligne[i]);
    const ap = soustraire(p, ligne[i]);
    const t = borner(scalaire(ap, ab) / (scalaire(ab, ab) || 1));
    return longueur(soustraire(ap, grandir(ab, t)));
  }));
}

export function essaisDuGraphique({ test }) {
  // ------------------------------------------------------------------------------------------------ nombres

  test('maths : mélanger, situer, borner, lisser, arrondir', () => {
    egal([melanger(3, 9, 0), melanger(3, 9, 1), melanger(3, 9, 0.5), melanger(100, 0.1, 1)], [3, 9, 6, 0.1], 'les deux bouts sont exacts');
    egal([situer(10, 20, 15), situer(20, 10, 15), situer(5, 5, 5)], [0.5, 0.5, 0], 'situer ; un intervalle vide ne donne pas NaN');
    egal([borner(-1), borner(0.4), borner(7), borner(7, 2, 5)], [0, 0.4, 1, 5]);
    egal([lisser(-2), lisser(0), lisser(0.5), lisser(1), lisser(3)], [0, 0, 0.5, 1, 1]);
    egal([arrondir(1.005, 1), arrondir(-0.04, 1), arrondir(12.3456), arrondir(1e21, 1)], [1, 0, 12.35, 1e21], 'ni -0, ni chiffres de trop');
    vrai(Object.is(arrondir(-0.001), 0), 'pas de zéro négatif');
  });

  test('maths : deux angles se mélangent par le plus court chemin', () => {
    proche(melangerAngles(radians(350), radians(10), 0.5), radians(360), T.calcul, 'par-dessus zéro');
    proche(melangerAngles(radians(10), radians(350), 0.5), radians(0), T.calcul, 'dans l’autre sens');
    proche(melangerAngles(1, 1 + 3 * TOUR, 1), 1, T.calcul, 'des tours entiers ne comptent pas');
    const h = creerHasard(1);
    for (let k = 0; k < 500; k += 1) {
      const [a, b] = [h.entier(-2000, 2000) / 100, h.entier(-2000, 2000) / 100];
      vrai(Math.abs(melangerAngles(a, b, 1) - a) <= Math.PI + T.calcul, `${a} vers ${b} : jamais plus d’un demi-tour`);
      proche(Math.cos(melangerAngles(a, b, 1) - b), 1, T.calcul, 'on arrive bien au même angle');
    }
  });

  test('maths : vecteurs', () => {
    egal([ajouter([1, 2], [3, 4]), soustraire([1, 2], [3, 5]), grandir([1, -2], 3)], [[4, 6], [-2, -3], [3, -6]]);
    egal([scalaire([1, 2], [3, 4]), croix([1, 0], [0, 1]), croix([0, 1], [1, 0]), longueur([3, 4])], [11, 1, -1, 5]);
    egal([unitaire([0, 0]), unitaire([0, -8])], [[0, 0], [0, -1]], 'un vecteur nul reste nul, il ne devient pas NaN');
    proche(polaire(radians(90), 10, [5, 5]), [5, 15], T.calcul, 'l’axe des y descend, comme à l’écran');
  });

  test('maths : matrices du plan, dans l’ordre de matrix() ; composer, c’est appliquer l’une après l’autre', () => {
    const m = composer(deplacement(10, 20), rotation(radians(90)), agrandissement(2));
    proche(appliquer(m, [1, 0]), [10, 22], T.calcul, 'agrandir, puis tourner, puis déplacer');
    egal([composer(), appliquer(IDENTITE, [7, -3])], [[...IDENTITE], [7, -3]]);
    const h = creerHasard(2);
    const nombre = () => h.entier(-500, 500) / 100;
    const auHasard = () => composer(deplacement(nombre(), nombre()), rotation(nombre()), agrandissement(nombre() || 1, nombre() || 1));
    for (let k = 0; k < 300; k += 1) {
      const [a, b, p] = [auHasard(), auHasard(), [nombre(), nombre()]];
      proche(appliquer(composer(a, b), p), appliquer(a, appliquer(b, p)), 1e-10, 'composer');
      proche(appliquer(inverser(a), appliquer(a, p)), p, 1e-8, 'inverser');
    }
    leve(() => inverser(agrandissement(0, 1)), /aplatit/, 'une matrice qui aplatit n’a pas d’inverse');
  });

  // ------------------------------------------------------------------------------------------------ hasard

  test('hasard : les empreintes de la RFC 9923, la même suite pour la même graine', () => {
    for (const [texte, attendu] of REFERENCES.empreintes) {
      egal(empreinte(texte), attendu, `empreinte de ${JSON.stringify(texte)}`);
    }
    for (const [h, attendu] of REFERENCES.disperses) {
      egal(disperser(h), attendu, `disperser ${h}`);
    }
    for (const [graine, attendus] of REFERENCES.tirages) {
      const { suivant } = hasard(graine);
      egal(attendus.map(() => suivant() * 4294967296), attendus, `graine ${graine}`);
    }
  });

  test('hasard : nombre, entier, choix et vrai restent dans leurs bornes, et les atteignent', () => {
    const t = hasard(7);
    const entiers = Array.from({ length: 6000 }, () => t.entier(-2, 3));
    const comptes = [-2, -1, 0, 1, 2, 3].map((v) => entiers.filter((x) => x === v).length);
    egal(comptes.reduce((a, b) => a + b, 0), 6000, 'rien hors des bornes');
    vrai(comptes.every((n) => n > 880 && n < 1120), `à peu près autant de chaque : ${comptes}`);
    const nombres = Array.from({ length: 1000 }, () => t.nombre(5, 6));
    vrai(nombres.every((x) => x >= 5 && x < 6) && Math.min(...nombres) < 5.02 && Math.max(...nombres) > 5.98, 'nombre');
    egal(new Set(Array.from({ length: 100 }, () => t.choix(['a', 'b', 'c']))).size, 3, 'choix');
    const oui = Array.from({ length: 4000 }, () => t.vrai(0.25)).filter(Boolean).length;
    vrai(oui > 880 && oui < 1120, `vrai une fois sur quatre : ${oui}`);
    egal([t.vrai(0), t.vrai(1)], [false, true]);
  });

  test('hasard : un rang tiré d’un texte ne bouge pas, et se répartit', () => {
    egal(rangDe('Dark', 12), rangDe('Dark', 12));
    const comptes = Array(10).fill(0);
    for (let k = 0; k < 5000; k += 1) {
      comptes[rangDe(`titre ${k}`, 10)] += 1;
    }
    vrai(comptes.every((n) => n > 400 && n < 600), `à peu près autant de chaque : ${comptes}`);
  });

  test('bruit : les valeurs de référence, les bornes, et aucune cassure', () => {
    for (const [graine, x, y, attendu] of REFERENCES.bruitDeValeur) {
      proche(bruitDeValeur(graine)(x, y), attendu, T.calcul, `valeur ${graine} ${x} ${y}`);
    }
    for (const [graine, x, y, attendu] of REFERENCES.bruitDePerlin) {
      proche(bruitDePerlin(graine)(x, y), attendu, T.calcul, `Perlin ${graine} ${x} ${y}`);
    }
    const h = creerHasard(3);
    for (const [bruit, min] of [[bruitDeValeur(5), 0], [bruitDePerlin(5), -1], [fractal(bruitDePerlin(5)), -1]]) {
      for (let k = 0; k < 4000; k += 1) {
        const [x, y] = [h.entier(-90000, 90000) / 997, h.entier(-90000, 90000) / 997];
        const v = bruit(x, y);
        vrai(v >= min && v <= 1, `${v} hors des bornes en ${x}, ${y}`);
        vrai(Math.abs(bruit(x + 1e-6, y) - v) < 1e-4, `cassure en ${x}, ${y}`);
      }
    }
    egal([0, 1, -7, 400].map((k) => Math.abs(bruitDePerlin(9)(k, 3 - k))), [0, 0, 0, 0], 'Perlin est nul aux coins de sa grille');
  });

  // ------------------------------------------------------------------------------------------------ courbes

  test('courbes : De Casteljau dit la même chose que les polynômes de Bernstein, et coupe sans rien changer', () => {
    for (const [points, t, attendu] of REFERENCES.bezier) {
      proche(surBezier(points, t), attendu, T.calcul * 100, `t = ${t}`);
      const [gauche, droite] = couperBezier(points, t);
      egal([gauche[0], droite[points.length - 1]], [points[0], points[points.length - 1]], 'les bouts restent en place');
      for (const u of [0, 0.3, 1]) {
        proche(surBezier(gauche, u), surBezier(points, u * t), T.calcul * 100, 'première moitié');
        proche(surBezier(droite, u), surBezier(points, t + u * (1 - t)), T.calcul * 100, 'seconde moitié');
      }
    }
  });

  test('courbes : aplatir reste à la tolérance demandée, sans points inutiles, même pour une courbe tordue', () => {
    const h = creerHasard(4);
    const cas = [[[0, 0], [0, 0], [0, 0], [0, 0]], [[0, 0], [10, 0], [20, 0], [30, 0]], [[0, 0], [100, 100], [0, 100], [100, 0]],
      [[0, 0], [200, 0], [-50, 0], [40, 0]], [[0, 0], [90, 0], [0, 0]],
      ...Array.from({ length: 60 }, () => Array.from({ length: h.entier(3, 4) }, () => [h.entier(-400, 400), h.entier(-400, 400)]))];
    for (const points of cas) {
      const ligne = aplatir(points, 0.25);
      egal([ligne[0], ligne[ligne.length - 1]], [points[0], points[points.length - 1]]);
      for (let k = 0; k <= 200; k += 1) {
        vrai(distanceA(ligne, surBezier(points, k / 200)) <= 0.25 + 1e-9, `écart trop grand pour ${JSON.stringify(points)}`);
      }
      vrai(ligne.length < 130, `${ligne.length} points pour ${JSON.stringify(points)}`);
    }
    egal(aplatir([[0, 0], [10, 0], [20, 0], [30, 0]]).length, 2, 'une droite tient en deux points');
  });

  test('courbes : simplifier garde les bouts, et ne s’écarte jamais plus que permis', () => {
    egal(simplifier([[0, 0], [1, 0.001], [2, 0], [3, 5], [4, 0]], 0.01), [[0, 0], [2, 0], [3, 5], [4, 0]]);
    egal(simplifier([[0, 0], [1, 0], [2, 0], [3, 0], [4, 5], [5, 0]], 0.1), [[0, 0], [3, 0], [4, 5], [5, 0]], 'aucun point de trop');
    egal([simplifier([], 1), simplifier([[1, 2]], 1), simplifier([[1, 2], [1, 2]], 1)], [[], [[1, 2]], [[1, 2], [1, 2]]]);
    const spirale = Array.from({ length: 20000 }, (_, k) => polaire(k / 400, k / 100));
    const court = simplifier(spirale, 0.1);
    // Le minimum, calculé sur les flèches des arcs, est de 527 segments ; la méthode ne le garantit pas, mais elle en est près.
    vrai(court.length < 2 * 527, `${court.length} points gardés sur 20 000`);
    for (let k = 0; k < spirale.length; k += 97) {
      vrai(distanceA(court, spirale[k]) <= 0.1 + 1e-9, `point ${k}`);
    }
    // Un aller et retour, sur place ou plus loin que l'arrivée : le sommet compte, même dans l'alignement des bouts.
    egal(simplifier([[0, 0], [5, 5], [0, 0]], 0.1), [[0, 0], [5, 5], [0, 0]]);
    egal(simplifier([[0, 0], [10, 0], [5, 0]], 0.1), [[0, 0], [10, 0], [5, 0]]);
  });

  test('courbes : simplifier un tracé régulier ne coûte pas le carré du nombre de points, et tient l’écart permis', () => {
    const n = 10000;
    for (const [nom, tolerance, hauteur] of [['dents de scie, tout garder', 0, (i) => i % 2], ['oscillation', 0.5, (i) => 50 * Math.sin(i / 3)],
      ['oscillation qui s’éteint', 0.5, (i) => 500 * Math.exp(-i / 5000) * Math.sin(i / 3)]]) {
      const trace = Array.from({ length: n }, (_, i) => [i, hauteur(i)]);
      const debut = performance.now();
      const court = simplifier(trace, tolerance);
      const duree = performance.now() - debut;
      // Mesuré avant : de 14 à 17 secondes pour les dents de scie.
      vrai(duree < 4000, `${nom} : ${Math.round(duree)} ms`);
      egal([court[0], court[court.length - 1]], [trace[0], trace[n - 1]], nom);
      // Chaque point contre le segment qui le remplace.
      let rang = 1;
      for (const p of trace) {
        while (court[rang][0] < p[0]) {
          rang += 1;
        }
        vrai(distanceA([court[rang - 1], court[rang]], p) <= tolerance + 1e-9, `${nom}, point ${p[0]}`);
      }
    }
  });

  test('courbes : passer par des points, sans angle ; tracer pour un <path> ou un Path2D', () => {
    const points = [[0, 0], [10, 20], [30, 5], [60, 40]];
    const courbes = passerPar([points[0], points[1], points[1], ...points.slice(2)]);
    egal(courbes.map((c) => [c[0], c[3]]), points.slice(1).map((p, i) => [points[i], p]), 'passe par chacun, dans l’ordre, une seule fois');
    for (let i = 0; i + 1 < courbes.length; i += 1) {
      const [arrive, repart] = [soustraire(courbes[i][3], courbes[i][2]), soustraire(courbes[i + 1][1], courbes[i + 1][0])];
      proche(croix(unitaire(arrive), unitaire(repart)), 0, 1e-9, `pas d’angle au point ${i + 1}`);
    }
    egal(passerPar([[0, 0], [4, 0], [4, 4]], { ferme: true }).map((c) => c[3]), [[4, 0], [4, 4], [0, 0]]);
    egal([passerPar([]), passerPar([[1, 1]])], [[], []]);
    const carre = [[0, 0], [10, 0], [10, 10], [0, 10]];
    egal(passerPar([...carre, [0, 0], [0, 0]], { ferme: true }), passerPar(carre, { ferme: true }), 'un tour qui répète son départ');
    egal(passerPar([[2, 3], [2, 3]], { ferme: true }), []);
    egal(tracer([[0, 0], [1.26, -0.04], [3, 1e-9]]), 'M0 0L1.3 0L3 0');
    egal(tracer([[0, 0], [1.26, -0.04]], { ferme: true, decimales: 2 }), 'M0 0L1.26 -0.04Z');
    egal([tracer([]), tracerCourbes([])], ['', '']);
    egal(tracerCourbes(passerPar([[0, 0], [30, 0]])), 'M0 0C10 0 20 0 30 0');
  });

  test('courbes : entre deux points très inégalement espacés, la courbe ne fait ni boucle ni crochet', () => {
    const h = creerHasard(8);
    for (let k = 0; k < 80; k += 1) {
      const [x, y] = [h.entier(0, 300), h.entier(0, 300)];
      const points = [[h.entier(0, 300), h.entier(0, 300)], [x, y], [x + h.entier(1, 9), y + h.entier(-9, 9)], [h.entier(0, 300), h.entier(0, 300)]];
      const ligne = Array.from({ length: 41 }, (_, i) => surBezier(passerPar(points)[1], i / 40));
      for (let i = 0; i < 40; i += 1) {
        for (let j = i + 2; j < 40; j += 1) {
          const [a, b, c, d] = [ligne[i], ligne[i + 1], ligne[j], ligne[j + 1]];
          const cote = (p, q, r) => croix(soustraire(q, p), soustraire(r, p));
          vrai(cote(a, b, c) * cote(a, b, d) >= 0 || cote(c, d, a) * cote(c, d, b) >= 0, `boucle pour ${JSON.stringify(points)}`);
        }
      }
    }
  });

  test('courbes : avancer le long d’un tracé, à vitesse constante', () => {
    const ou = leLongDe([[0, 0], [10, 0], [10, 0], [10, 30]]);
    egal([ou(0), ou(0.25), ou(0.5), ou(1), ou(-1), ou(2)], [[0, 0], [10, 0], [10, 10], [10, 30], [0, 0], [10, 30]]);
    egal([leLongDe([[3, 4]])(0.7), leLongDe([[3, 4], [3, 4]])(0.7)], [[3, 4], [3, 4]], 'un tracé sans longueur');
  });

  // ------------------------------------------------------------------------------------------------ couleurs

  test('couleur : Oklab et contraste, contre un calcul à 50 chiffres', () => {
    for (const [hexa, attendu] of REFERENCES.oklab) {
      proche(oklab(hexa), attendu, T.calcul, hexa);
    }
    for (const [a, b, attendu] of REFERENCES.contrastes) {
      proche(contraste(a, b), attendu, T.calcul * 100, `${a} sur ${b}`);
      egal(contraste(a, b), contraste(b, a), 'dans les deux sens');
    }
  });

  test('couleur : lire, écrire, aller et revenir', () => {
    egal([lireCouleur('#ff8000'), lireCouleur('#F80')], [[1, 128 / 255, 0], [1, 136 / 255, 0]]);
    egal(lireCouleur('rgb(255, 128, 0)'), [1, 128 / 255, 0], 'telle que la rend getComputedStyle');
    egal(ecrireHexa([1, 0.5, -3]), '#ff8000', 'un canal hors de l’écran y est ramené');
    for (const faux of ['red', '#12', '#12345g', 'rgb(1,2,3)', '', '#1234567']) {
      leve(() => lireCouleur(faux), /#rrggbb/, faux);
    }
    const h = creerHasard(5);
    for (let k = 0; k < 3000; k += 1) {
      const hexa = `#${h.entier(0, 0xffffff).toString(16).padStart(6, '0')}`;
      egal(depuisOklab(oklab(hexa)), hexa);
      egal(depuisOklch(oklch(hexa)), hexa);
    }
  });

  test('couleur : une couleur que l’écran n’a pas perd de sa vivacité, ni sa clarté ni sa teinte', () => {
    for (const [clarte, vivacite, teinte] of [[0.7, 0.4, 0.5], [0.9, 0.3, 4], [0.4, 0.35, 2], [0.64, 0.2, 5.5]]) {
      const [l, c, t] = oklch(depuisOklch([clarte, vivacite, teinte]));
      proche(l, clarte, 0.01, 'clarté');
      proche(Math.cos(t - teinte), 1, 0.001, 'teinte');
      vrai(c > 0.05 && c <= vivacite + 0.005, `vivacité ${c}`);
    }
    egal([depuisOklch([1, 0.3, 1]), depuisOklch([0, 0.3, 1])], ['#ffffff', '#000000']);
    egal(depuisOklch([0.5, 1e308, 1]), depuisOklch([0.5, 1, 1]), 'une vivacité démesurée');
  });

  test('couleur : un infini ou un NaN se dit, au lieu de figer la page ou de rendre un gris', () => {
    for (const rate of [Infinity, -Infinity, NaN, undefined]) {
      for (const rang of [0, 1, 2]) {
        const lch = [0.5, 0.1, 1];
        lch[rang] = rate;
        leve(() => depuisOklch(lch), /trois nombres finis/, `${rate} au rang ${rang}`);
      }
    }
  });

  test('couleur : mélanger, et choisir l’encre qui se lit', () => {
    egal([melangerCouleurs('#3b2f8f', '#b57b1e', 0), melangerCouleurs('#3b2f8f', '#b57b1e', 1)], ['#3b2f8f', '#b57b1e']);
    const [l] = oklab(melangerCouleurs('#000000', '#ffffff', 0.5));
    proche(l, 0.5, 0.005, 'le milieu du noir et du blanc a l’air au milieu');
    egal([encreSur('#ffee88'), encreSur('#112255'), encreSur('#112255', ['#223366', '#334477'])], ['#000000', '#ffffff', '#334477']);
    const h = creerHasard(6);
    for (let k = 0; k < 500; k += 1) {
      const fond = `#${h.entier(0, 0xffffff).toString(16).padStart(6, '0')}`;
      vrai(contraste(fond, encreSur(fond)) >= 4.5, `noir ou blanc se lit toujours, ici sur ${fond}`);
    }
  });

  // ------------------------------------------------------------------------------------------------ mouvement

  test('mouvement : la même accélération que cubic-bezier() en CSS', () => {
    for (const [nom, reglages, paires] of REFERENCES.accelerations) {
      const courbe = acceleration(...reglages);
      egal([courbe(0), courbe(1), courbe(-1), courbe(2)], [0, 1, 0, 1], `${nom} : les bouts`);
      for (const [x, y] of paires) {
        proche(courbe(x), y, T.acceleration, `${nom} en ${x}`);
      }
    }
    leve(() => acceleration(-0.1, 0, 1, 1), /entre 0 et 1/);
    leve(() => acceleration(0.2, 0, NaN, 1), /entre 0 et 1/);
  });

  test('mouvement : le ressort, contre la série de Taylor de son équation', () => {
    for (const [nom, [raideur, amortissement, masse], cas] of REFERENCES.ressorts) {
      const avancer = ressort({ raideur, amortissement, masse });
      for (const [ecart, vitesse, t, attendu] of cas) {
        proche(avancer([ecart, vitesse], t), attendu, T.ressort, `${nom}, ${ecart} ${vitesse}, ${t} s`);
      }
    }
  });

  test('mouvement : le ressort ne dépend pas du nombre d’images, et finit toujours par se poser', () => {
    for (const [nom, [raideur, amortissement, masse]] of REFERENCES.ressorts) {
      const avancer = ressort({ raideur, amortissement, masse });
      const parImages = (n) => Array.from({ length: n }).reduce((etat) => avancer(etat, 1 / n), [-1, 3]);
      proche(parImages(60), avancer([-1, 3], 1), T.ressort, `${nom} à 60 images par seconde`);
      proche(parImages(144), parImages(24), T.ressort, `${nom} à 144 comme à 24`);
      proche(avancer([-1, 3], 1e4), [0, 0], T.ressort, `${nom} au bout du compte`);
      egal(avancer([-1, 3], 0), [-1, 3], `${nom} au départ`);
    }
    for (const faux of [{ amortissement: 0 }, { raideur: -1 }, { masse: 0 }, { raideur: NaN }]) {
      leve(() => ressort(faux), /plus grands? que zéro/, JSON.stringify(faux));
    }
  });

  test('mouvement : à pas fixe, la simulation avance pareil quelle que soit la cadence des images', () => {
    const jouer = (cadence, secondes = 2) => {
      const pas = [];
      const avancer = pasFixe(1 / 100, (dt) => pas.push(dt));
      let reste = 0;
      for (let k = 0; k < cadence * secondes; k += 1) {
        reste = avancer(1 / cadence);
        vrai(reste >= 0 && reste < 1, `le reste est une part de pas : ${reste}`);
      }
      return pas;
    };
    // À un pas près : le dernier peut tomber juste avant ou juste après la dernière image.
    vrai([24, 30, 60, 144].map((c) => jouer(c).length).every((n) => Math.abs(n - 200) <= 1), 'autant de pas');
    vrai(jouer(60).every((dt) => dt === 1 / 100), 'toujours le même pas');
    const pas = [];
    const avancer = pasFixe(0.01, () => pas.push(1), { maximum: 8 });
    egal([avancer(5), pas.length], [0, 8], 'après une longue pause : au plus huit pas, et le retard est oublié');
    avancer(0.015);
    egal(pas.length, 9);
  });
}
