// Dire d'un geste qu'il a réussi ou qu'il est refusé, là où la personne regarde déjà.
//
// L'image : une tête. Elle hoche pour dire oui, elle se secoue pour dire non. Mais une tête ne suffit pas : on parle aussi. Le site
// écrit donc toujours le résultat en toutes lettres ; ce mouvement ne fait qu'attirer l'œil dessus.

import { mouvementVoulu } from './reglages.js';
import { RESSORTS, revenirEnRessort } from './ressort.js';

/** @typedef {'reussi' | 'refuse'} Reponse */

/** @typedef {{ reglage: import('./ressort.js').Reglage, vitesse: number, ecrire: (x: number) => Keyframe }} Geste */

/**
 * « Oui » : un petit gonflement, lancé comme une balle et ramené par un ressort. « Non » : la même chose, de côté.
 * @type {Readonly<Record<Reponse, Geste>>}
 */
const GESTES = Object.freeze({
  reussi: { reglage: RESSORTS.vif, vitesse: 1300, ecrire: (x) => ({ scale: String(1 + x / 1000) }) },
  refuse: { reglage: { raideur: 1400, amortissement: 18 }, vitesse: 420, ecrire: (x) => ({ translate: `${x}px 0` }) },
});

/** @type {WeakMap<Element, Animation>} */
const enCours = new WeakMap();

/**
 * Marque l'élément (`data-retour`, que la feuille colore) et le fait hocher ou se secouer. Rappelée en plein mouvement, elle repart du
 * début. Pour effacer la marque : `delete element.dataset.retour`.
 * @param {HTMLElement} element
 * @param {Reponse} reponse
 * @param {{ permis?: () => boolean }} [reglages]
 */
export function repondre(element, reponse, { permis = mouvementVoulu } = {}) {
  if (!Object.hasOwn(GESTES, reponse)) {
    throw new RangeError('Une réponse est « reussi » ou « refuse ».');
  }
  element.dataset.retour = reponse;
  enCours.get(element)?.cancel();
  enCours.delete(element);
  if (typeof element.animate !== 'function' || document.visibilityState === 'hidden' || !permis()) {
    return;
  }
  const { reglage, vitesse, ecrire } = GESTES[reponse];
  const { positions, duree } = revenirEnRessort(0, vitesse, reglage);
  enCours.set(element, element.animate(positions.map(ecrire), { duration: duree }));
}
