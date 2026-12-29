// Ce qu'est une vignette de la démonstration, et comment on la pose dans la page. Une vignette montre un seul mouvement.

import { el } from '../../noyau/noyau.js';

/**
 * @typedef {object} Vignette
 * @property {string} nom celui du mouvement, sans accent : il sert d'ancre dans la page
 * @property {string} titre en français simple
 * @property {string} phrase une phrase, avec une image de la vie courante
 * @property {readonly [string, string, string]} comment trois lignes : ce qui bouge, qui s'en charge, ce qui se passe sans
 * @property {(scene: HTMLElement) => (() => unknown) | null} monter remplit la scène, et rend la fonction « rejouer » ; null si le geste
 *   du lecteur suffit
 */

/** @param {Vignette} vignette @param {string} famille */
export function poserVignette({ nom, titre, phrase, comment, monter }, famille) {
  const scene = el('div', { classe: `scene scene-${nom}` });
  const rejouer = monter(scene);
  return el('article', { classe: 'vignette se-revele', id: nom, 'data-famille': famille }, [
    el('header', { classe: 'vignette-tete' }, [
      el('h3', { texte: titre }),
      rejouer && el('button', { type: 'button', classe: 'rejouer', texte: 'Rejouer', 'aria-label': `Rejouer : ${titre}`, ecouter: { click: () => {
        rejouer();
      } } }),
    ]),
    el('p', { classe: 'vignette-phrase', texte: phrase }),
    scene,
    el('details', { classe: 'panneau' }, [
      el('summary', { texte: 'Comment ça marche' }),
      el('ol', { classe: 'panneau-contenu' }, comment.map((texte) => el('li', { texte }))),
    ]),
  ]);
}

/** Refait partir les animations d'un élément et de ce qu'il contient. @param {Element} element */
export function relancer(element) {
  for (const animation of element.getAnimations({ subtree: true })) {
    animation.cancel();
    animation.play();
  }
}
