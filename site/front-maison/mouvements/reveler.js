// Le repli du défilement : pour les navigateurs qui n'ont pas `animation-timeline` (Firefox avant 159, Safari avant 26).
// Ailleurs, defilement.css fait tout, et ces deux fonctions ne font rien.
//
// L'image : une sonnette de porte de magasin. On ne regarde pas la porte sans arrêt (écouter le défilement à chaque image) ; elle
// sonne quand quelqu'un passe (IntersectionObserver), et l'on ne se lève qu'à ce moment-là.

import { mouvementVoulu } from './reglages.js';

const saitSuivre = () => globalThis.CSS?.supports?.('animation-timeline: view()') === true;
const saitGuetter = () => typeof IntersectionObserver === 'function';

/** L'arrivée d'un bloc : la même allure que `.se-revele` dans la feuille, mais en temps, et une seule fois. */
const ARRIVEE = Object.freeze({ duration: 240, easing: 'cubic-bezier(0.2, 0.7, 0.2, 1)' });

/**
 * Révèle les blocs quand ils entrent par le bas de l'écran. Rien n'est jamais caché d'avance : si ce script manque ou se trompe, la
 * page est entière. Un bloc déjà bien visible, ou qui revient par le haut, ne bouge pas : l'effacer pour le remontrer clignoterait.
 * @param {Iterable<Element>} blocs en général `document.querySelectorAll('.se-revele')`
 * @param {{ permis?: () => boolean }} [reglages]
 * @returns {() => void} arrête de guetter
 */
export function reveler(blocs, { permis = mouvementVoulu } = {}) {
  if (saitSuivre() || !saitGuetter()) {
    return () => {};
  }
  /** Ceux qu'on a vus sous l'écran, et qui n'y sont pas encore entrés. @type {Set<Element>} */
  const dessous = new Set();
  const guetteur = new IntersectionObserver((nouvelles) => {
    for (const { target, isIntersecting, intersectionRatio, boundingClientRect } of nouvelles) {
      if (!isIntersecting) {
        if (boundingClientRect.top > 0) {
          dessous.add(target);
        }
        continue;
      }
      guetteur.unobserve(target);
      if (dessous.delete(target) && intersectionRatio < 0.5 && boundingClientRect.top > 0 && permis()) {
        target.animate([{ opacity: 0, scale: '0.92', transformOrigin: '50% 100%' }, { opacity: 1, scale: '1', transformOrigin: '50% 100%' }], ARRIVEE);
      }
    }
  });
  for (const bloc of blocs) {
    guetteur.observe(bloc);
  }
  return () => guetteur.disconnect();
}

/**
 * Fait avancer une `.barre-de-lecture` par paliers : un par morceau du texte (un paragraphe, une image) arrivé à l'écran. Moins fin que
 * la vraie, qui suit le doigt au point près, et elle compte ce qui est à l'écran comme lu.
 * @param {HTMLElement} barre
 * @param {Element} texte celui dont les enfants sont les paliers
 * @returns {() => void} arrête de guetter
 */
export function suivreLaLecture(barre, texte) {
  const paliers = [...texte.children];
  if (saitSuivre() || !saitGuetter() || paliers.length === 0) {
    return () => {};
  }
  /** Les rangs des paliers à l'écran. @type {Set<number>} */
  const visibles = new Set();
  const guetteur = new IntersectionObserver((nouvelles) => {
    for (const { target, isIntersecting } of nouvelles) {
      visibles[isIntersecting ? 'add' : 'delete'](paliers.indexOf(target));
    }
    // Entre deux paliers, il peut n'y en avoir aucun à l'écran : la barre attend.
    if (visibles.size > 0) {
      barre.style.setProperty('scale', `${(Math.max(...visibles) + 1) / paliers.length} 1`);
    }
  });
  paliers.forEach((palier) => guetteur.observe(palier));
  return () => guetteur.disconnect();
}
