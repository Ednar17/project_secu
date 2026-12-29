// Une pastille qui glisse sous la réponse choisie. Sa feuille est elements.css (.choix).
//
// L'image : un jeton qu'on pousse d'une case à l'autre. On le voit passer : on sait ce qu'on quitte et ce qu'on prend. Et si l'on change
// d'avis en route, il dévie sans s'arrêter (elan.js).
//
//   <div class="choix" role="radiogroup" aria-label="Où partir ?">
//     <label><input type="radio" name="lieu-voulu" value="tout" checked>Partout</label> …
//   </div>
//
// Ce sont des boutons radio : les flèches du clavier, le formulaire et le lecteur d'écran marchent déjà. Sans ce module, la réponse
// choisie se colore sur place. Toutes les cases ont la même largeur : la pastille ne fait que se déplacer, elle ne se déforme pas.

import { creerElan } from './elan.js';
import { mouvementVoulu } from './reglages.js';

/**
 * @param {HTMLElement} groupe
 * @param {{ permis?: () => boolean, reglage?: import('./ressort.js').Reglage }} [reglages]
 * @returns {{ accorder: () => void, arreter: () => void }} `accorder` : à appeler quand le site a coché une case lui-même, car le navigateur ne le
 *   dit pas ; `arreter` : retire la pastille et l'écoute
 */
export function suivreLeChoix(groupe, { permis = mouvementVoulu, reglage } = {}) {
  const pastille = document.createElement('span');
  pastille.className = 'choix-pastille';
  pastille.setAttribute('aria-hidden', 'true');
  const aller = creerElan(pastille, { unite: '%', permis, reglage });
  /** Une pastille cachée ne vient de nulle part : elle se pose. */
  let cachee = true;

  const accorder = () => {
    const cases = /** @type {HTMLInputElement[]} */ ([...groupe.querySelectorAll('input')]);
    const rang = cases.findIndex((c) => c.checked);
    if (rang === -1) {
      pastille.setAttribute('hidden', '');
      cachee = true;
      return;
    }
    pastille.removeAttribute('hidden');
    pastille.style.setProperty('--choix-nombre', String(cases.length));
    // En arabe, la première case est à droite.
    const cote = getComputedStyle(groupe).direction === 'rtl' ? -1 : 1;
    aller({ x: cote * rang * 100 }, { direct: cachee });
    cachee = false;
  };

  groupe.insertBefore(pastille, groupe.firstChild);
  groupe.addEventListener('change', accorder);
  accorder();
  return {
    accorder,
    arreter() {
      groupe.removeEventListener('change', accorder);
      pastille.remove();
    },
  };
}
