// Une fenêtre qui entre et qui sort proprement, dans tous les navigateurs. Sa feuille est elements.css (.fenetre).
//
// L'image : raccompagner un visiteur. Quand on ferme un <dialog>, le navigateur éteint la lumière tout de suite ; dans Firefox et
// Safari, on ne voit donc pas la fenêtre partir. Ici on lui dit d'abord « vous pouvez sortir » (l'attribut data-part, que la feuille
// anime), on attend qu'elle ait passé la porte, et seulement alors on éteint.
//
// Pour un élément ordinaire qu'on retire de la page, c'est sortir.js. Une fenêtre a en plus sa vitre, la touche Échap et le focus à rendre.
//
// Rien n'est animé en JavaScript : les durées et les distances sont dans la feuille. Si elle ne bouge rien, il n'y a rien à attendre.

import { mouvementVoulu } from './reglages.js';

/** Les fenêtres qui sont en train de sortir, et la promesse de leur sortie. @type {WeakMap<HTMLDialogElement, Promise<void>>} */
const sorties = new WeakMap();
/** Celles dont on écoute déjà la touche Échap. @type {WeakSet<HTMLDialogElement>} */
const ecoutees = new WeakSet();
/** Au-delà, on ferme sans attendre : une page cachée ne donne plus d'images, et sa sortie ne finirait jamais. */
const PATIENCE = 600;

/**
 * Ouvre la fenêtre au-dessus de la page. Le navigateur y met le focus, l'y garde, et le rendra à la fin.
 * @param {HTMLDialogElement} fenetre
 * @param {{ permis?: () => boolean }} [reglages] sert à la sortie demandée par la touche Échap
 */
export function ouvrir(fenetre, { permis = mouvementVoulu } = {}) {
  if (!ecoutees.has(fenetre)) {
    ecoutees.add(fenetre);
    // Échap, le geste « retour » d'un téléphone, ou un clic à côté (closedby="any") : le navigateur prévient avant de fermer.
    fenetre.addEventListener('cancel', (evenement) => {
      // Un <input type="file"> dans la fenêtre envoie aussi un « cancel », qui remonte jusqu'ici.
      if (evenement.target === fenetre && evenement.cancelable) {
        evenement.preventDefault();
        fermer(fenetre, { permis });
      }
    });
  }
  // Rouverte pendant qu'elle sortait : elle fait demi-tour, et la sortie en cours le verra.
  fenetre.removeAttribute('data-part');
  if (!fenetre.open) {
    if (typeof fenetre.showModal === 'function') {
      fenetre.showModal();
    } else {
      // Avant 2022 : elle s'affiche, sans vitre derrière.
      fenetre.setAttribute('open', '');
    }
  }
}

/** @param {HTMLDialogElement} fenetre @param {string} [reponse] */
function eteindre(fenetre, reponse) {
  if (typeof fenetre.close === 'function') {
    fenetre.close(reponse);
  } else {
    fenetre.removeAttribute('open');
  }
  fenetre.removeAttribute('data-part');
}

/**
 * Raccompagne la fenêtre, puis la ferme. Demandé deux fois, c'est la même sortie.
 * @param {HTMLDialogElement} fenetre
 * @param {{ permis?: () => boolean, reponse?: string }} [reglages] `reponse` : ce qu'on lira dans fenetre.returnValue
 * @returns {Promise<void>} tenue quand la fenêtre est fermée, ou quand on l'a rouverte entre-temps
 */
export function fermer(fenetre, { permis = mouvementVoulu, reponse } = {}) {
  const enCours = sorties.get(fenetre);
  if (enCours !== undefined && fenetre.hasAttribute('data-part')) {
    return enCours;
  }
  if (!fenetre.open && !fenetre.hasAttribute('open')) {
    return Promise.resolve();
  }
  if (!permis() || document.visibilityState === 'hidden' || typeof fenetre.getAnimations !== 'function') {
    eteindre(fenetre, reponse);
    return Promise.resolve();
  }
  fenetre.setAttribute('data-part', '');
  // « subtree » compte aussi la vitre. On ne garde que ce qui a une fin : un squelette qui respire dedans ne retient personne.
  const depart = fenetre.getAnimations({ subtree: true }).filter((a) => /** @type {Element} */ (/** @type {KeyframeEffect} */ (a.effect).target) === fenetre);
  /** @type {ReturnType<typeof setTimeout> | undefined} */
  let minuterie;
  const sortie = Promise.race([
    Promise.allSettled(depart.map((animation) => animation.finished)),
    new Promise((resoudre) => {
      minuterie = setTimeout(resoudre, PATIENCE);
    }),
  ]).then(() => {
    clearTimeout(minuterie);
    // Une sortie plus récente a pris la suite : c'est elle qui fermera. Rouverte : on ne ferme plus.
    if (sorties.get(fenetre) === sortie) {
      sorties.delete(fenetre);
      if (fenetre.hasAttribute('data-part')) {
        eteindre(fenetre, reponse);
      }
    }
  });
  sorties.set(fenetre, sortie);
  return sortie;
}
