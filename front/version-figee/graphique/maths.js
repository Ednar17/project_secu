// Les petites mathématiques du dessin : mélanger, borner, tourner, placer.
//
// L'image : une feuille de papier quadrillé et du papier calque. Un point est une paire [x, y] ; un vecteur, le trajet d'un
// point à un autre ; une matrice, un calque qu'on a déplacé, tourné ou agrandi, et qui sait où tombe chaque point.
//
// Les angles sont en radians, et l'axe des y descend, comme à l'écran : un angle qui grandit tourne dans le sens d'une
// montre. Module sans page ni dépendance : il sert aussi dans un Worker.

/** @typedef {readonly [number, number]} Point */
/**
 * Une matrice du plan, dans l'ordre de `matrix(a, b, c, d, e, f)` en CSS et en SVG, et de `setTransform` sur une toile.
 * @typedef {readonly [number, number, number, number, number, number]} Matrice
 */

/** Un tour complet. */
export const TOUR = 2 * Math.PI;

/** @param {number} degres */
export const radians = (degres) => (degres * Math.PI) / 180;

/** @param {number} x @param {number} [min] @param {number} [max] */
export const borner = (x, min = 0, max = 1) => Math.min(max, Math.max(min, x));

/** De `a` (t = 0) à `b` (t = 1) ; les deux bouts sont exacts. @param {number} a @param {number} b @param {number} t */
export const melanger = (a, b, t) => (1 - t) * a + t * b;

/** L'inverse : où se trouve x entre a et b. Un intervalle vide rend 0. @param {number} a @param {number} b @param {number} x */
export const situer = (a, b, x) => (a === b ? 0 : (x - a) / (b - a));

/** Un départ et une arrivée en douceur, de 0 à 1 (« smoothstep »). @param {number} t */
export function lisser(t) {
  const u = borner(t);
  return u * u * (3 - 2 * u);
}

/** Moins de décimales, et jamais « -0 » : ce qu'on écrit dans la page reste court. @param {number} x @param {number} [decimales] */
export function arrondir(x, decimales = 2) {
  const f = 10 ** decimales;
  return Math.round(x * f) / f + 0;
}

/** De l'angle a à l'angle b par le plus court chemin. @param {number} a @param {number} b @param {number} t */
export function melangerAngles(a, b, t) {
  const ecart = (b - a) % TOUR;
  return a + t * (ecart > Math.PI ? ecart - TOUR : ecart < -Math.PI ? ecart + TOUR : ecart);
}

// ---------------------------------------------------------------------------------------------------------------
// Vecteurs

/** @param {Point} u @param {Point} v @returns {Point} */
export const ajouter = ([ux, uy], [vx, vy]) => [ux + vx, uy + vy];
/** @param {Point} u @param {Point} v @returns {Point} */
export const soustraire = ([ux, uy], [vx, vy]) => [ux - vx, uy - vy];
/** @param {Point} u @param {number} k @returns {Point} */
export const grandir = ([x, y], k) => [x * k, y * k];
/** Le produit scalaire : positif quand les deux vont dans le même sens. @param {Point} u @param {Point} v */
export const scalaire = ([ux, uy], [vx, vy]) => ux * vx + uy * vy;
/** Le produit en croix : de quel côté de u part v. @param {Point} u @param {Point} v */
export const croix = ([ux, uy], [vx, vy]) => ux * vy - uy * vx;
/** Par la racine carrée, que tous les navigateurs arrondissent pareil ; Math.hypot, non. @param {Point} u */
export const longueur = ([x, y]) => Math.sqrt(x * x + y * y);
/** La même direction, de longueur 1 ; un vecteur nul reste nul. @param {Point} u @returns {Point} */
export function unitaire(u) {
  const l = longueur(u);
  return l === 0 ? [0, 0] : [u[0] / l, u[1] / l];
}
/** Le point à cet angle et à cette distance du centre. @param {number} angle @param {number} rayon @param {Point} [centre] @returns {Point} */
export const polaire = (angle, rayon, [x, y] = [0, 0]) => [x + rayon * Math.cos(angle), y + rayon * Math.sin(angle)];

// ---------------------------------------------------------------------------------------------------------------
// Matrices

/** @type {Matrice} */
export const IDENTITE = Object.freeze([1, 0, 0, 1, 0, 0]);
/** @param {number} x @param {number} y @returns {Matrice} */
export const deplacement = (x, y) => [1, 0, 0, 1, x, y];
/** @param {number} angle @returns {Matrice} */
export const rotation = (angle) => [Math.cos(angle), Math.sin(angle), -Math.sin(angle), Math.cos(angle), 0, 0];
/** @param {number} x @param {number} [y] @returns {Matrice} */
export const agrandissement = (x, y = x) => [x, 0, 0, y, 0, 0];

/**
 * Enchaîne des matrices comme `transform` en CSS : la dernière écrite agit la première sur le point.
 * @param {...Matrice} matrices
 * @returns {Matrice}
 */
export const composer = (...matrices) => matrices.reduce(([a, b, c, d, e, f], m) => [
  a * m[0] + c * m[1], b * m[0] + d * m[1], a * m[2] + c * m[3], b * m[2] + d * m[3], a * m[4] + c * m[5] + e, b * m[4] + d * m[5] + f,
], IDENTITE);

/** Où tombe un point. @param {Matrice} m @param {Point} p @returns {Point} */
export const appliquer = ([a, b, c, d, e, f], [x, y]) => [a * x + c * y + e, b * x + d * y + f];

/** De l'écran vers le dessin : pour savoir ce que la souris montre. @param {Matrice} m @returns {Matrice} */
export function inverser([a, b, c, d, e, f]) {
  const aire = a * d - b * c;
  if (!(Math.abs(aire) > 0)) {
    throw new RangeError('Cette matrice aplatit tout sur une ligne : elle n’a pas d’inverse.');
  }
  return [d / aire, -b / aire, -c / aire, a / aire, (c * f - d * e) / aire, (b * e - a * f) / aire];
}
