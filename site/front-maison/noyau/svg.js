// svg() : el() pour un dessin. Un module à part : un site qui ne dessine pas ne le télécharge pas.
//
// Les formes et leurs mesures seulement. Ni script, ni HTML caché dans le dessin (foreignObject), ni lien, ni animation, ni
// rien qui aille chercher quelque chose ailleurs (use, image, « url(…) »). Les couleurs viennent de la feuille de style, par
// les classes ; un mouvement se fait en liant `transform`, ou par une transition de la feuille de style.

import { creerGarnir } from './dom.js';
import { NOMS, TEXTE, creerControle, mots, table } from './regles.js';

const ESPACE = 'http://www.w3.org/2000/svg';
const ELEMENTS_DU_DESSIN = new Set(mots('svg g circle ellipse line path polygon polyline rect text tspan title desc'));

// Un calcul qui dérape donne NaN ou Infinity : ces règles les refusent. L'attribut est omis, et la console le dit.
const NOMBRE = /^-?\d+(?:\.\d+)?(?:e-?\d+)?$/;
const NOMBRES = /^[-\d., e]+$/;

const REGLES_DU_DESSIN = table([
  ['aria-* class data-* role', TEXTE],
  ['id', NOMS],
  ['cx cy dx dy height opacity pathLength r rx ry stroke-width width x x1 x2 y y1 y2', NOMBRE],
  ['points stroke-dasharray viewBox', NOMBRES],
  ['d', /^[MLHVCSQTAZ\d., e-]*$/i],
  ['transform', /^(?:(?:translate|rotate|scale|skewX|skewY|matrix)\([-\d., e]+\) ?)*$/],
  ['text-anchor', ['start', 'middle', 'end']],
  ['preserveAspectRatio', /^(?:none|x(?:Min|Mid|Max)Y(?:Min|Mid|Max)(?: (?:meet|slice))?)$/],
  ['focusable', ['false']],
]);
// Contrairement à ceux de HTML, les noms du dessin gardent leurs majuscules (viewBox) et leurs chiffres (x1).
const NOM_DU_DESSIN = /^[a-z][a-zA-Z\d]*(?:-[a-z\d]+)*$/;

/**
 * Crée une forme : les mêmes propriétés, les mêmes trous et les mêmes enfants que el().
 * @callback Svg
 * @param {'svg' | 'g' | 'circle' | 'ellipse' | 'line' | 'path' | 'polygon' | 'polyline' | 'rect' | 'text' | 'tspan' | 'title'
 *   | 'desc'} nom
 * @param {import('./dom.js').Proprietes<SVGElement>} [proprietes]
 * @param {import('./dom.js').Enfant} [enfants]
 * @returns {SVGElement}
 */

/**
 * Fabrique svg() pour un site qui veut décider du sort d'une valeur refusée : le même `siRefuse` que creerGabarits(). La table,
 * elle, ne se choisit pas.
 * @param {(nom: string, valeur: string, noeud: Element, erreur: unknown) => unknown} [siRefuse]
 * @returns {Svg}
 */
export function creerDessin(siRefuse = undefined) {
  const garnir = creerGarnir(creerControle(REGLES_DU_DESSIN, NOM_DU_DESSIN), (texte) => texte, siRefuse);
  return (nom, proprietes = {}, enfants = []) => {
    if (!ELEMENTS_DU_DESSIN.has(nom)) {
      throw new TypeError(`Élément non permis dans un dessin : ${nom}.`);
    }
    return /** @type {SVGElement} */ (garnir(document.createElementNS(ESPACE, nom), proprietes, enfants));
  };
}

export const svg = creerDessin();
