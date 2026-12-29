// Faire sortir un élément avant de l'enlever de la page.
//
// L'image : au théâtre, un acteur salue avant de quitter la scène. Sans cela, le régisseur l'escamote. Ici, `enlever` est le geste du
// régisseur : il a toujours lieu, une seule fois, même si le salut est coupé.
//
// Pour ce qu'on cache avec `hidden`, la classe `.entre-et-sort` (passages.css) suffit dans Chrome et Safari. Cette fonction sert à
// ce qu'on retire vraiment de la page, et à Firefox, qui n'anime pas encore une sortie vers `display: none`. Les deux ensemble vont bien.
// Si l'élément tient de la place parmi d'autres, employer plutôt glisser(…, { partants: true }) : ses voisins glisseront.

import { quandFinie } from '../transitions/finir.js';
import { mouvementVoulu } from './reglages.js';

/** Les sorties en cours. @type {WeakMap<Element, { promesse: Promise<boolean>, finir: (partie: boolean) => void }>} */
const sorties = new WeakMap();

/**
 * @param {Element} element
 * @param {() => unknown} enlever le geste final, sans promesse : `() => element.remove()`, ou un signal à écrire
 * @param {{ permis?: () => boolean, duree?: number, courbe?: string, pas?: string }} [reglages] les mêmes valeurs que `--duree-sortie`,
 *   `--courbe-sortie` et `--pas-court` : JavaScript ne sait pas lire une durée calculée dans une variable
 * @returns {Promise<boolean>} vrai : il est parti ; faux : rester() l'a retenu. Une faute dans `enlever` revient ici
 */
export function sortir(element, enlever, { permis = mouvementVoulu, duree = 160, courbe = 'cubic-bezier(0.4, 0, 1, 1)', pas = '0.5rem' } = {}) {
  const enCours = sorties.get(element);
  if (enCours) {
    // Deux clics sur « fermer » : il ne sort qu'une fois.
    return enCours.promesse;
  }
  if (document.visibilityState === 'hidden' || typeof element.animate !== 'function' || !permis()) {
    return new Promise((resoudre) => {
      enlever();
      resoudre(true);
    });
  }
  const salut = element.animate([{}, { opacity: 0, translate: `0px ${pas}` }], { duration: duree, easing: courbe, fill: 'forwards' });
  /** @type {(partie: boolean) => void} */
  let finir = () => {};
  /** @type {Promise<boolean>} */
  const promesse = new Promise((resoudre, rejeter) => {
    finir = (partie) => {
      renoncer();
      sorties.delete(element);
      try {
        if (partie) {
          enlever();
          // Caché plutôt que retiré, il peut avoir une sortie à lui (`.entre-et-sort`) : elle est déjà jouée.
          const transitions = (element.getAnimations?.() ?? []).filter((animation) => 'transitionProperty' in animation);
          transitions.forEach((transition) => transition.finish());
        }
        resoudre(partie);
      } catch (erreur) {
        rejeter(erreur);
      } finally {
        // Parti : on lâche l'animation, après le geste, sinon l'élément reparaîtrait le temps d'une image. Retenu : il revient sur ses pas.
        salut[partie ? 'cancel' : 'reverse']();
      }
    };
    const renoncer = quandFinie(salut, duree, () => finir(true));
  });
  sorties.set(element, { promesse, finir });
  return promesse;
}

/** Retient un élément qui était en train de sortir ; il revient sur ses pas. Rend faux s'il ne sortait pas. @param {Element} element */
export function rester(element) {
  const sortie = sorties.get(element);
  sortie?.finir(false);
  return sortie !== undefined;
}
