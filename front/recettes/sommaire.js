// Le sommaire d'un long article : un lien par partie, et celui de la partie qu'on est en train de lire.

import { el, nettoyage, signal } from '../noyau/noyau.js';

/**
 * @param {ReadonlyArray<HTMLElement>} parties des sections qui ont un `id` et un titre h2, dans l'ordre de la page
 * @param {string} titre le nom du sommaire, pour un lecteur d'écran
 */
export function sommaire(parties, titre) {
  const lue = signal(parties[0]?.id ?? '');
  const visibles = new Set();
  // Le navigateur prévient quand une partie entre dans le haut de l'écran ou en sort ; on garde la première des visibles.
  const guetteur = new IntersectionObserver((entrees) => {
    for (const { target, isIntersecting } of entrees) {
      visibles[isIntersecting ? 'add' : 'delete'](target);
    }
    const premiere = parties.find((partie) => visibles.has(partie));
    if (premiere !== undefined) {
      lue.ecrire(premiere.id);
    }
  }, { rootMargin: '0px 0px -60% 0px' });
  parties.forEach((partie) => guetteur.observe(partie));
  nettoyage(() => guetteur.disconnect());

  return el('nav', { classe: 'sommaire', 'aria-label': titre }, el('ol', {}, parties.map((partie) => el('li', {},
    el('a', { href: `#${partie.id}`, 'aria-current': () => (lue.lire() === partie.id ? 'true' : null),
      texte: partie.querySelector('h2')?.textContent })))));
}
