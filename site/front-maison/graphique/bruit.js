// Le bruit : un hasard sans secousses, pour les nuages, l'eau, le grain d'un papier.
//
// L'image : un drap posé sur des piquets de hauteurs tirées au sort. Aux piquets, la hauteur est celle du hasard ; entre
// deux, le tissu passe en douceur. Avec le bruit de Perlin, tous les piquets ont la même hauteur, et c'est la pente du drap
// qui est tirée au sort : le résultat a moins l'air d'un damier.
//
// Un bruit est une fonction (x, y) → nombre : le même point rend toujours la même valeur, sans rien garder en mémoire de
// l'image. On l'appelle des centaines de milliers de fois pour une seule image : ici, pas de tableau fabriqué en route.

import { hasard } from './hasard.js';
import { lisser, melanger } from './maths.js';

/** @typedef {(x: number, y: number) => number} Bruit */

/** De 0 à 1 ; se répète tous les `cote` pas. @param {number} graine @param {number} [cote] @returns {Bruit} */
export function bruitDeValeur(graine, cote = 64) {
  const grille = Float32Array.from({ length: cote * cote }, hasard(graine).suivant);
  /** Le rang dans la grille, qui se répète aussi à gauche de zéro. @param {number} n */
  const rang = (n) => ((n % cote) + cote) % cote;
  return (x, y) => {
    const i = Math.floor(x);
    const j = Math.floor(y);
    const u = lisser(x - i);
    const gauche = rang(i);
    const droite = rang(i + 1);
    const haut = rang(j) * cote;
    const bas = rang(j + 1) * cote;
    return melanger(melanger(grille[haut + gauche], grille[haut + droite], u), melanger(grille[bas + gauche], grille[bas + droite], u),
      lisser(y - j));
  };
}

// Huit pentes de même raideur, une par direction de la rose des vents : leurs parts en x, puis en y.
const D = Math.SQRT1_2;
const PENTES_X = [1, D, 0, -D, -1, -D, 0, D];
const PENTES_Y = [0, D, 1, D, 0, -D, -1, -D];

/**
 * De −1 à 1, nul à chaque coin de la grille ; se répète tous les 256 pas. D'après Ken Perlin, « Improving Noise » (2002) :
 * son adoucissement, une table de rangs mélangée, et huit pentes puisqu'on est dans le plan.
 * @param {number} graine
 * @returns {Bruit}
 */
export function bruitDePerlin(graine) {
  const { entier } = hasard(graine);
  const rangs = Uint8Array.from({ length: 256 }, (_, i) => i);
  for (let i = 255; i > 0; i -= 1) {
    const j = entier(0, i);
    [rangs[i], rangs[j]] = [rangs[j], rangs[i]];
  }
  /** @param {number} t */
  const doux = (t) => t * t * t * (t * (t * 6 - 15) + 10);
  /** La hauteur du drap tendu depuis le piquet (i, j), à (dx, dy) de lui. @param {number} i @param {number} j @param {number} dx @param {number} dy */
  const pente = (i, j, dx, dy) => {
    const sens = rangs[(rangs[i & 255] + j) & 255] & 7;
    return PENTES_X[sens] * dx + PENTES_Y[sens] * dy;
  };
  return (x, y) => {
    const i = Math.floor(x);
    const j = Math.floor(y);
    const dx = x - i;
    const dy = y - j;
    const u = doux(dx);
    return Math.SQRT2 * melanger(melanger(pente(i, j, dx, dy), pente(i + 1, j, dx - 1, dy), u),
      melanger(pente(i, j + 1, dx, dy - 1), pente(i + 1, j + 1, dx - 1, dy - 1), u), doux(dy));
  };
}

/**
 * Superpose le même bruit de plus en plus fin et de plus en plus faible : les grandes formes, puis les détails.
 * @param {Bruit} bruit
 * @param {{ octaves?: number, faiblesse?: number, finesse?: number }} [reglages] chaque couche est `faiblesse` fois moins
 *   haute et `finesse` fois plus serrée que la précédente ; la première compte pour moitié.
 * @returns {Bruit}
 */
export function fractal(bruit, { octaves = 5, faiblesse = 0.5, finesse = 2 } = {}) {
  return (x, y) => {
    let somme = 0;
    let hauteur = 0.5;
    let serre = 1;
    for (let k = 0; k < octaves; k += 1) {
      somme += hauteur * bruit(x * serre, y * serre);
      hauteur *= faiblesse;
      serre *= finesse;
    }
    return somme;
  };
}
