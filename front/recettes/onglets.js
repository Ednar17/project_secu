// Des onglets : un seul panneau à la fois, à la souris comme au clavier (flèches, Début, Fin).

import { lier, signal } from '../noyau/noyau.js';

/**
 * Donne vie à des onglets déjà écrits dans la page. Rend le signal de l'onglet ouvert (l'identifiant de son panneau) :
 * l'écrire change d'onglet ; le lire dit à une animation si elle doit tourner, ou à l'adresse ce qu'elle doit montrer.
 * @param {ReadonlyArray<readonly [bouton: HTMLElement, panneau: HTMLElement]>} paires
 * @param {import('../noyau/noyau.js').Ecriture<string>} [ouvert]
 */
export function onglets(paires, ouvert = signal(paires[0][1].id)) {
  paires.forEach(([bouton, panneau], rang) => {
    const actif = () => ouvert.lire() === panneau.id;
    lier(bouton, {
      'aria-selected': actif,
      // Un seul onglet s'atteint avec Tab ; les flèches font le reste.
      tabindex: () => (actif() ? 0 : -1),
      ecouter: {
        click: () => ouvert.ecrire(panneau.id),
        keydown: (evenement) => {
          const vers = new Map([['ArrowRight', rang + 1], ['ArrowLeft', rang - 1], ['Home', 0], ['End', paires.length - 1]])
            .get(evenement.key);
          if (vers !== undefined) {
            evenement.preventDefault();
            const [autreBouton, autrePanneau] = paires[(vers + paires.length) % paires.length];
            ouvert.ecrire(autrePanneau.id);
            autreBouton.focus();
          }
        },
      },
    });
    lier(panneau, { hidden: () => !actif() });
  });
  return ouvert;
}
