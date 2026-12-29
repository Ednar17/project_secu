// Un cadran à aiguille, dessiné en SVG. Le boîtier et les graduations sont posés une fois ; l'aiguille et les textes sont
// liés : faire bouger le cadran ne crée aucun nœud.

import { svg } from '../noyau/svg.js';

const CENTRE = 100;
const OUVERTURE = 120;

/** Un point du cadran, à `angle` degrés de la verticale. @param {number} angle @param {number} rayon */
function point(angle, rayon) {
  const a = ((angle - 90) * Math.PI) / 180;
  return [CENTRE + rayon * Math.cos(a), CENTRE + rayon * Math.sin(a)].map((n) => Math.round(n * 100) / 100);
}

/**
 * @param {{ titre: string, valeur: import('../noyau/noyau.js').Lecture<number>, min: number, max: number, pas: number,
 *   ecrire?: (valeur: number) => string }} reglages `ecrire` met la valeur en mots, pour l'œil et pour un lecteur d'écran ;
 *   elle reçoit NaN tant que rien n'est mesuré, et l'aiguille reste alors au repos.
 */
export function cadran({ titre, valeur, min, max, pas, ecrire = String }) {
  /** @param {number} v */
  const angle = (v) => (Number.isNaN(v) ? -OUVERTURE
    : -OUVERTURE + (2 * OUVERTURE * (Math.min(max, Math.max(min, v)) - min)) / (max - min));
  const graduations = Array.from({ length: Math.round((max - min) / pas) + 1 }, (_, rang) => min + rang * pas);
  return svg('svg', { viewBox: '0 0 200 200', classe: 'cadran', role: 'img', 'aria-label': () => `${titre} : ${ecrire(valeur.lire())}` }, [
    svg('circle', { cx: CENTRE, cy: CENTRE, r: 96, classe: 'cadran-face' }),
    graduations.map((v) => {
      const [[x1, y1], [x2, y2], [x, y]] = [80, 90, 66].map((rayon) => point(angle(v), rayon));
      return [svg('line', { x1, y1, x2, y2 }), svg('text', { x, y: y + 4, 'text-anchor': 'middle' }, v)];
    }),
    svg('path', { classe: 'cadran-aiguille', d: `M${CENTRE - 3} ${CENTRE}L${CENTRE} 24L${CENTRE + 3} ${CENTRE}Z`,
      transform: () => `rotate(${angle(valeur.lire()).toFixed(2)} ${CENTRE} ${CENTRE})` }),
    svg('circle', { cx: CENTRE, cy: CENTRE, r: 6, classe: 'cadran-moyeu' }),
    svg('text', { x: CENTRE, y: 150, classe: 'cadran-valeur', 'text-anchor': 'middle', texte: () => ecrire(valeur.lire()) }),
  ]);
}
