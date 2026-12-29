// Le voyage sans caméra : ce que passer.js fait faire au navigateur, refait à la main pour ceux qui ne savent pas filmer (Firefox
// avant 144, Safari avant 18). À lui donner : `creerPassage({ repli: creerVoyage(() => document.querySelector('main')) })`.
//
// L'image : un déménagement. On note où était le meuble, on change de maison, on note où il doit aller ; puis on le montre qui
// part de l'ancienne place et rejoint la nouvelle. Le reste de la maison apparaît autour. C'est FLIP (First, Last, Invert, Play),
// le procédé de glisser.js, avec la taille en plus.
//
// Ce qu'on perd face au vrai film : l'ancienne vue ne pâlit pas, elle n'est déjà plus là. Ce qu'on garde : l'objet qu'on suit
// des yeux, et le sens.

import { VUE } from './passer.js';

/** @param {DOMRect} place */
const visible = ({ top, bottom, left, right, width }) => width > 0 && bottom > 0 && top < window.innerHeight && right > 0 && left < window.innerWidth;

/**
 * Tout ce que contient `boite`, sauf ces éléments et ceux qui les portent : si l'on faisait pâlir un parent, le meuble pâlirait avec.
 * @param {Element} boite @param {readonly Element[]} saufs @returns {Element[]}
 */
const autour = (boite, saufs) => [...boite.children].flatMap((enfant) => {
  if (saufs.includes(enfant)) {
    return [];
  }
  return saufs.some((sauf) => enfant.contains(sauf)) ? autour(enfant, saufs) : [enfant];
});

/**
 * @param {() => Element | null} vue la partie de la page qui change ; un partage nommé « vue » passe devant
 * @param {{ duree?: number, courbe?: string, pas?: number }} [reglages] `duree` en millisecondes, `pas` en points ; à accorder avec transitions.css
 * @returns {import('./passer.js').Repli}
 */
export function creerVoyage(vue, { duree = 320, courbe = 'cubic-bezier(0.4, 0, 0.2, 1)', pas = 32 } = {}) {
  /** Les trajets du dernier voyage. @type {Animation[]} */
  let trajets = [];
  let numero = 0;

  return async function voyager(changer, { partages, sens }) {
    numero += 1;
    const monNumero = numero;
    const meubles = partages.filter(({ nom }) => nom !== VUE);
    // Mesuré avant d'annuler le voyage précédent : un meuble en route repart de là où on le voit.
    const departs = meubles.map(({ avant }) => avant?.getBoundingClientRect());
    trajets.forEach((trajet) => trajet.cancel());
    trajets = [];
    await changer();
    // Un autre voyage a commencé pendant celui-ci : la page est à lui.
    if (monNumero !== numero || typeof Element.prototype.animate !== 'function') {
      return;
    }
    // La page a changé, et c'est ce qui était promis : une faute dans le décor ne doit pas faire croire le contraire.
    try {
      const boite = partages.find(({ nom }) => nom === VUE)?.apres?.() ?? vue();
      const arrives = meubles.map(({ apres }, rang) => ({ element: apres?.() ?? null, depart: departs[rang] }));
      const saufs = arrives.flatMap(({ element }) => (element ? [element] : []));
      const decor = boite ? autour(boite, saufs) : [];
      // Toutes les mesures, puis toutes les écritures.
      const places = new Map([...saufs, ...decor].map((element) => [element, element.getBoundingClientRect()]));
      const cote = (sens === 'revenir' ? -1 : 1) * (document.documentElement.getAttribute('dir') === 'rtl' ? -1 : 1);
      const elan = sens === undefined ? '0px 0px' : `${cote * pas}px 0px`;
      /** @param {Element} element @param {Keyframe} debut @param {Keyframe} fin */
      const partir = (element, debut, fin) => trajets.push(element.animate([debut, fin], { duration: duree, easing: courbe }));

      for (const element of decor.filter((e) => visible(/** @type {DOMRect} */ (places.get(e))))) {
        partir(element, { opacity: 0, translate: elan }, { opacity: 1, translate: '0px 0px' });
      }
      for (const { element, depart } of arrives) {
        const arrivee = element && places.get(element);
        if (!element || !arrivee || !visible(arrivee)) {
          continue;
        }
        if (depart && visible(depart)) {
          // De centre à centre, parce qu'un élément grandit autour de son centre. Une seule échelle : l'image n'est jamais écrasée.
          const dx = (depart.left + depart.right - arrivee.left - arrivee.right) / 2;
          const dy = (depart.top + depart.bottom - arrivee.top - arrivee.bottom) / 2;
          partir(element, { translate: `${dx}px ${dy}px`, scale: String(depart.width / arrivee.width) }, { translate: '0px 0px', scale: '1' });
        } else {
          partir(element, { opacity: 0 }, { opacity: 1 });
        }
      }
    } catch (erreur) {
      console.error(erreur);
    }
  };
}
