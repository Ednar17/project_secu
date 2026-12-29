// Nervure, le noyau : tout ce qu'un site a le droit d'en utiliser, et rien d'autre. Un site n'importe que ce fichier, plus
// svg.js s'il dessine. L'explication, avec une image par notion : COMMENT-CA-MARCHE.md.

export { derive, effet, lot, nettoyage, nombreDeLecteurs, portee, sansSuivre, signal } from './signaux.js';
export { arreter, creerGabarits, ecouter, el, lier } from './dom.js';
export { liste, si } from './liste.js';
export { scene } from './scene.js';
export { REGLES } from './regles.js';

// Les types, pour les commentaires d'un site : « @type {import('./noyau/noyau.js').Ecriture<string>} ».
/**
 * @template T
 * @typedef {import('./signaux.js').Lecture<T>} Lecture
 */
/**
 * @template T
 * @typedef {import('./signaux.js').Ecriture<T>} Ecriture
 */
/**
 * @template T
 * @typedef {import('./dom.js').Trou<T>} Trou
 */
/** @typedef {import('./dom.js').Enfant} Enfant */
/** @typedef {import('./dom.js').Proprietes} Proprietes */
