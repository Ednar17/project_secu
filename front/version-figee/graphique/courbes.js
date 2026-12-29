// Les courbes : les calculer, les couper, les ramener à des segments, les faire passer par des points.
//
// L'image : une courbe de Bézier est un fil tiré par des aimants. Il part du premier point, arrive au dernier, et ceux du
// milieu l'attirent sans qu'il les touche. Deux aimants entre les bouts : c'est la courbe « C » d'un tracé SVG.

import { ajouter, borner, grandir, arrondir, longueur, melanger, scalaire, soustraire } from './maths.js';

/** @typedef {import('./maths.js').Point} Point */

/** @param {Point} a @param {Point} b @param {number} t @returns {Point} */
const entre = (a, b, t) => [melanger(a[0], b[0], t), melanger(a[1], b[1], t)];

/**
 * Coupe une courbe en deux à la part t, par la construction de De Casteljau : on relie les points voisins, on marque chaque
 * segment à la même part, et on recommence avec les marques jusqu'à n'en avoir qu'une. La première et la dernière marque de
 * chaque tour sont les points des deux moitiés.
 * @param {readonly Point[]} points
 * @param {number} t
 * @returns {[Point[], Point[]]}
 */
export function couperBezier(points, t) {
  const gauche = [];
  const droite = [];
  for (let marques = points; marques.length > 0; marques = marques.slice(1).map((p, i) => entre(marques[i], p, t))) {
    gauche.push(marques[0]);
    droite.unshift(marques[marques.length - 1]);
  }
  return [gauche, droite];
}

/** Le point d'une courbe à la part t. @param {readonly Point[]} points @param {number} t @returns {Point} */
export const surBezier = (points, t) => couperBezier(points, t)[1][0];

/** La distance d'un point au segment [a, b]. @param {Point} p @param {Point} a @param {Point} b */
function distanceAuSegment(p, a, b) {
  const [ab, ap] = [soustraire(b, a), soustraire(p, a)];
  return longueur(soustraire(ap, grandir(ab, borner(scalaire(ap, ab) / (scalaire(ab, ab) || 1)))));
}

/**
 * Remplace une courbe par des segments qui ne s'en écartent pas de plus de `tolerance`. On coupe en deux tant qu'un aimant
 * est trop loin du segment qui joint les bouts : la courbe reste toujours entre ses aimants, elle est donc encore plus près.
 * @param {readonly Point[]} points
 * @param {number} [tolerance]
 * @returns {Point[]}
 */
export function aplatir(points, tolerance = 0.25) {
  /** @param {readonly Point[]} morceau @param {number} coupes @returns {Point[]} les points, sans le premier */
  const suite = (morceau, coupes) => {
    const [a, b] = [morceau[0], morceau[morceau.length - 1]];
    if (coupes === 0 || morceau.every((p) => distanceAuSegment(p, a, b) <= tolerance)) {
      return [b];
    }
    const [gauche, droite] = couperBezier(morceau, 0.5);
    return [...suite(gauche, coupes - 1), ...suite(droite, coupes - 1)];
  };
  return [points[0], ...suite(points, 16)];
}

/** Un tracé ordinaire se coupe en une vingtaine d'étages ; au-delà de celui-ci, la coupe tombe toujours au bord. */
const ETAGES = 50;

/**
 * Enlève les points d'un long tracé qui ne se voient pas : ce qui reste ne s'écarte pas de l'original de plus de `tolerance`
 * (Ramer, Douglas et Peucker). On tend un fil entre les bouts, on garde le point qui en est le plus loin, et on recommence de
 * part et d'autre.
 *
 * Sur un tracé régulier (une oscillation), le plus loin est souvent au bord : on éplucherait un point à la fois, et le temps
 * serait le carré de leur nombre. Au-delà de cinquante étages, on coupe donc au milieu : l'écart permis est toujours tenu, au prix de
 * quelques points gardés en trop, et le travail reste proportionnel au nombre de points (à un logarithme près).
 * @param {readonly Point[]} points
 * @param {number} tolerance
 * @returns {Point[]}
 */
export function simplifier(points, tolerance) {
  const gardes = new Set([0, points.length - 1]);
  // Une pile plutôt que des appels emboîtés : un tracé de simulation a des dizaines de milliers de points.
  const aVoir = [[0, points.length - 1, 0]];
  while (aVoir.length > 0) {
    const [debut, fin, etage] = /** @type {number[]} */ (aVoir.pop());
    let [loin, distance] = [0, tolerance];
    for (let i = debut + 1; i < fin; i += 1) {
      const d = distanceAuSegment(points[i], points[debut], points[fin]);
      if (d > distance) {
        [loin, distance] = [i, d];
      }
    }
    if (loin > 0) {
      const coupe = etage < ETAGES ? loin : (debut + fin) >> 1;
      gardes.add(coupe);
      aVoir.push([debut, coupe, etage + 1], [coupe, fin, etage + 1]);
    }
  }
  return points.filter((_, i) => gardes.has(i));
}

/**
 * Une courbe lisse qui passe par tous les points : une cubique par intervalle, [départ, aimant, aimant, arrivée]. C'est la
 * courbe de Catmull et Rom, réglée sur la racine de la distance entre les points (« centripète ») : le seul réglage qui ne
 * fait ni boucle ni crochet entre deux points mal espacés (Yuksel, Schaefer et Keyser, 2011).
 * @param {readonly Point[]} points
 * @param {{ ferme?: boolean }} [reglages]
 * @returns {Point[][]}
 */
export function passerPar(points, { ferme = false } = {}) {
  const suite = points.filter((p, i) => i === 0 || longueur(soustraire(p, points[i - 1])) > 0);
  if (ferme && suite.length > 1 && longueur(soustraire(suite[0], suite[suite.length - 1])) === 0) {
    // Un tour qui répète son départ : ce point y est déjà.
    suite.pop();
  }
  const n = suite.length;
  if (n < 2) {
    return [];
  }
  /** Le point de rang i ; au-delà des bouts, un point imaginaire dans l'alignement, ou le tour suivant. @param {number} i @returns {Point} */
  const lire = (i) => {
    if (ferme) {
      return suite[(i + n) % n];
    }
    return i < 0 ? soustraire(grandir(suite[0], 2), suite[1]) : i >= n ? soustraire(grandir(suite[n - 1], 2), suite[n - 2]) : suite[i];
  };
  /** L'aimant qui suit `b` sur le chemin a → b → c. @param {Point} a @param {Point} b @param {Point} c @returns {Point} */
  const aimant = (a, b, c) => {
    // da et dc : les racines des distances ; leurs carrés sont les distances elles-mêmes.
    const [da, dc] = [Math.sqrt(longueur(soustraire(b, a))), Math.sqrt(longueur(soustraire(c, b)))];
    const pente = ajouter(grandir(soustraire(c, b), da * da), grandir(soustraire(b, a), dc * dc));
    return ajouter(b, grandir(pente, 1 / (3 * da * (da + dc))));
  };
  return Array.from({ length: ferme ? n : n - 1 }, (_, i) => {
    const [avant, depart, arrivee, apres] = [lire(i - 1), lire(i), lire(i + 1), lire(i + 2)];
    return [depart, aimant(avant, depart, arrivee), aimant(apres, arrivee, depart), arrivee];
  });
}

/**
 * De quoi avancer le long d'un tracé à vitesse constante : une fonction de la part parcourue (0 au départ, 1 à l'arrivée).
 * @param {readonly Point[]} points
 * @returns {(part: number) => Point}
 */
export function leLongDe(points) {
  const parcouru = [0];
  for (let i = 1; i < points.length; i += 1) {
    parcouru.push(parcouru[i - 1] + longueur(soustraire(points[i], points[i - 1])));
  }
  const total = parcouru[points.length - 1];
  return (part) => {
    const but = borner(part) * total;
    // Le premier point à cette distance ou plus loin, par dichotomie.
    let [bas, haut] = [0, points.length - 1];
    while (bas < haut) {
      const milieu = (bas + haut) >> 1;
      [bas, haut] = parcouru[milieu] < but ? [milieu + 1, haut] : [bas, milieu];
    }
    return haut === 0 ? points[0] : entre(points[haut - 1], points[haut], (but - parcouru[haut - 1]) / (parcouru[haut] - parcouru[haut - 1]));
  };
}

// ---------------------------------------------------------------------------------------------------------------
// Écrire un tracé : le même texte sert à l'attribut `d` d'un <path> et à `new Path2D(…)` sur une toile.

/** @param {number} decimales */
const ecrireAvec = (decimales) => (/** @type {readonly Point[]} */ points) => points.flat().map((x) => arrondir(x, decimales)).join(' ');

/** Une ligne brisée. @param {readonly Point[]} points @param {{ ferme?: boolean, decimales?: number }} [reglages] */
export function tracer(points, { ferme = false, decimales = 1 } = {}) {
  const ecrire = ecrireAvec(decimales);
  return points.map((p, i) => `${i === 0 ? 'M' : 'L'}${ecrire([p])}`).join('') + (ferme && points.length > 0 ? 'Z' : '');
}

/** Des cubiques qui se suivent, comme en rend passerPar(). @param {readonly (readonly Point[])[]} courbes @param {{ ferme?: boolean, decimales?: number }} [reglages] */
export function tracerCourbes(courbes, { ferme = false, decimales = 1 } = {}) {
  const ecrire = ecrireAvec(decimales);
  return courbes.map((c, i) => `${i === 0 ? `M${ecrire([c[0]])}` : ''}C${ecrire(c.slice(1))}`).join('') + (ferme && courbes.length > 0 ? 'Z' : '');
}
