// Une chose qu'on envoie quelque part, et qu'on peut renvoyer ailleurs avant qu'elle soit arrivée, sans à-coup.
//
// L'image : un palet sur la glace. Un second coup de crosse ne l'arrête pas d'abord : il dévie, avec la vitesse qu'il avait. Une
// transition CSS, elle, repart à l'arrêt à chaque changement d'avis, et l'œil sent l'accroc.
//
// On ne mesure rien dans la page. Le ressort a une solution exacte (graphique/mouvement.js) : l'heure de l'animation suffit pour savoir où
// l'on en est et à quelle vitesse. Le trajet est écrit d'avance, puis confié à la carte graphique : seuls `translate` et `scale` bougent.
//
// Navigateurs : tous depuis 2022. Sans `element.animate`, ou mouvement coupé, la chose est à sa place tout de suite.

import { ressort } from '../graphique/mouvement.js';
import { mouvementVoulu } from './reglages.js';
import { RESSORTS } from './ressort.js';

/** @typedef {{ x?: number, y?: number, echelle?: number }} Place */
/** @typedef {'x' | 'y' | 'echelle'} Axe */
/** @type {readonly Axe[]} */
const AXES = ['x', 'y', 'echelle'];
/** En dessous de cet écart, personne ne voit plus rien bouger. */
const CALME = { x: 0.5, y: 0.5, echelle: 0.005 };
const CADENCE = 60;
/** Au-delà, ce n'est plus une réponse, c'est un pendule. En secondes. */
const PATIENCE = 4;

/**
 * @param {HTMLElement} element ses propriétés `translate` et `scale` nous appartiennent
 * @param {{ reglage?: import('./ressort.js').Reglage, unite?: 'px' | '%', permis?: () => boolean }} [reglages] `unite` : « % » compte en
 *   largeurs et hauteurs de l'élément ; la place reste alors juste quand la page change de taille
 * @returns {(vers: Place, comment?: { direct?: boolean }) => void} envoie l'élément ; ce qu'on ne dit pas ne change pas. Le premier envoi le
 *   pose, sans trajet : il ne vient de nulle part
 */
export function creerElan(element, { reglage = RESSORTS.vif, unite = 'px', permis = mouvementVoulu } = {}) {
  const avancer = ressort(reglage);
  const cible = { x: 0, y: 0, echelle: 1 };
  let grandit = false;
  let pose = false;
  /** Le trajet en cours : l'état de départ de chaque axe. @type {{ animation: Animation, departs: Record<Axe, readonly [number, number]> } | null} */
  let course = null;

  /** @param {Record<Axe, number>} place @returns {Record<string, string>} */
  const ecrire = ({ x, y, echelle }) => ({ translate: `${x}${unite} ${y}${unite}`, ...(grandit ? { scale: String(echelle) } : {}) });

  /** La place et la vitesse à cet instant. @param {Axe} axe @returns {readonly [number, number]} */
  const etat = (axe) => {
    if (course === null || course.animation.playState === 'finished') {
      return [cible[axe], 0];
    }
    const [ecart, vitesse] = avancer(course.departs[axe], Number(course.animation.currentTime ?? 0) / 1000);
    return [cible[axe] + ecart, vitesse];
  };

  return function aller(vers, { direct = false } = {}) {
    if (AXES.some((axe) => vers[axe] !== undefined && !Number.isFinite(vers[axe]))) {
      throw new RangeError('Une place se donne en nombres finis : x, y, echelle.');
    }
    const [x, y, echelle] = AXES.map(etat);
    const avant = { x, y, echelle };
    Object.assign(cible, Object.fromEntries(Object.entries(vers).filter(([, valeur]) => valeur !== undefined)));
    grandit ||= vers.echelle !== undefined;
    for (const [nom, valeur] of Object.entries(ecrire(cible))) {
      // Par le CSSOM : la politique « style-src 'self' » refuse l'attribut style, pas cela.
      element.style.setProperty(nom, valeur);
    }
    course?.animation.cancel();
    course = null;
    const premier = !pose;
    pose = true;
    if (premier || direct || document.visibilityState === 'hidden' || typeof element.animate !== 'function' || !permis()) {
      return;
    }
    /** @param {Axe} axe @returns {readonly [number, number]} */
    const depart = (axe) => [avant[axe][0] - cible[axe], avant[axe][1]];
    const departs = { x: depart('x'), y: depart('y'), echelle: depart('echelle') };
    const releve = Array.from({ length: PATIENCE * CADENCE }, (_, rang) => {
      const [dx, dy, de] = AXES.map((axe) => avancer(departs[axe], rang / CADENCE)[0]);
      return { x: dx, y: dy, echelle: de };
    });
    let combien = releve.length;
    while (combien > 0 && AXES.every((axe) => Math.abs(releve[combien - 1][axe]) <= CALME[axe])) {
      combien -= 1;
    }
    // Un coup donné à une chose déjà arrivée la fait partir d'un écart nul : c'est le relevé, et non le départ, qui dit s'il y a un trajet.
    if (combien === 0) {
      return;
    }
    const images = releve.slice(0, combien).map((ecarts) => ecrire({ x: cible.x + ecarts.x, y: cible.y + ecarts.y, echelle: cible.echelle + ecarts.echelle }));
    course = { departs, animation: element.animate([...images, ecrire(cible)], { duration: (combien * 1000) / CADENCE }) };
  };
}
