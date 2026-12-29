// La teinte d'une œuvre, tirée de son titre, toujours la même pour un même titre, et la part d'une barre. Module sans DOM, essayé par
// `node --test`. (L'image d'une œuvre, elle, est dans scenes.js.)
//
// La page ne pose jamais de style en ligne, ni par attribut ni par script : une teinte ou la longueur d'une jauge sont des classes, toutes
// définies dans styles.css (un essai le vérifie) : teinte-0 à teinte-35, part-0 à part-100.

import { empreinte, rangDe } from './graphique/hasard.js';

export { empreinte };

/** La teinte d'une œuvre, de 0 à 359 degrés. */
export function teinte(titre) {
  return rangDe(`${titre}\u0000teinte`, 360);
}

/** L'écart entre deux teintes, en degrés : 36 teintes, une classe chacune. */
export const PAS_DE_TEINTE = 10;
export const NOMBRE_DE_TEINTES = 360 / PAS_DE_TEINTE;

/** La classe de la teinte tirée du titre : teinte-0 (0 degré) à teinte-35 (350 degrés). */
export function classeDeTeinte(titre) {
  return `teinte-${Math.round(teinte(titre) / PAS_DE_TEINTE) % NOMBRE_DE_TEINTES}`;
}

/** Le nombre de parts d'une jauge : part-0 (vide) à part-100 (pleine), au centième près. */
export const PARTS = 100;

/** La classe d'une part entre 0 et 1 (barre, jauge, anneau) ; une valeur hors de l'intervalle y est ramenée. */
export function classeDePart(part) {
  const p = Number.isFinite(part) ? Math.min(1, Math.max(0, part)) : 0;
  return `part-${Math.round(p * PARTS)}`;
}
