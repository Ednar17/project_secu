// Des mots expliqués dans une bulle : au survol, au clavier, au toucher ; Échap referme.

import { derive, ecouter, effet, el, lier, nettoyage, signal } from '../noyau/noyau.js';

// Le temps d'aller du mot à la bulle sans qu'elle se ferme : on doit pouvoir la survoler (WCAG 2.2, critère 1.4.13).
const DELAI = 200;

/**
 * Donne vie aux mots de la page (des éléments `data-mot`), et rend la bulle, à poser à la fin de la page.
 * @param {Iterable<HTMLElement>} mots
 * @param {ReadonlyMap<string, string>} definitions
 */
export function glossaire(mots, definitions) {
  const survole = signal(/** @type {HTMLElement | null} */ (null));
  const epingle = signal(/** @type {HTMLElement | null} */ (null));
  const montre = derive(() => epingle.lire() ?? survole.lire());
  const fermer = () => {
    epingle.ecrire(null);
    survole.ecrire(null);
  };
  /** @type {ReturnType<typeof setTimeout> | undefined} */
  let depart;
  const rester = () => clearTimeout(depart);
  const quitter = () => {
    rester();
    depart = setTimeout(() => survole.ecrire(null), DELAI);
  };
  nettoyage(rester);

  const bulle = el('div', { id: 'bulle', classe: 'bulle', role: 'tooltip', hidden: () => montre.lire() === null,
    ecouter: { mouseenter: rester, mouseleave: quitter }, texte: () => definitions.get(montre.lire()?.dataset.mot ?? '') });

  for (const mot of mots) {
    const survoler = () => {
      rester();
      survole.ecrire(mot);
    };
    const epingler = () => (epingle.regarder() === mot ? fermer() : epingle.ecrire(mot));
    lier(mot, { tabindex: 0, role: 'button', 'aria-describedby': () => (montre.lire() === mot ? 'bulle' : null), ecouter: {
      mouseenter: survoler,
      mouseleave: quitter,
      focus: survoler,
      blur: fermer,
      click: (evenement) => {
        // Un mot dans l'étiquette d'un champ : sans cela, le champ prendrait le focus, et la bulle se refermerait aussitôt.
        evenement.preventDefault();
        epingler();
      },
      keydown: (evenement) => {
        if (evenement.key === 'Enter' || evenement.key === ' ') {
          evenement.preventDefault();
          epingler();
        }
      },
    } });
  }
  ecouter(document, {
    keydown: (evenement) => evenement.key === 'Escape' && fermer(),
    click: (evenement) => !evenement.target.closest('[data-mot], .bulle') && epingle.ecrire(null),
  });

  // Placer la bulle : des propriétés de style posées une par une, ce que la politique permet (l'attribut « style », non).
  const mouvements = signal(0);
  const bouger = () => mouvements.modifier((n) => n + 1);
  ecouter(window, { scroll: bouger, resize: bouger });
  effet(() => {
    const mot = montre.lire();
    mouvements.lire();
    if (mot !== null) {
      const place = mot.getBoundingClientRect();
      const { offsetWidth, offsetHeight } = bulle;
      const gauche = Math.min(document.documentElement.clientWidth - offsetWidth - 8, place.left + (place.width - offsetWidth) / 2);
      const dessus = place.top - offsetHeight - 8;
      bulle.style.left = `${Math.max(8, gauche)}px`;
      bulle.style.top = `${dessus >= 8 ? dessus : place.bottom + 8}px`;
    }
  });
  return bulle;
}
