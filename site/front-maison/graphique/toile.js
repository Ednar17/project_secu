// Peindre dans un <canvas> : quand il le faut, là où l'on regarde, et une fois par image au plus.
//
// L'image : un peintre de vitrine. Il ne repeint pas la vitrine soixante fois par seconde au cas où ; il attend qu'on change
// ce qu'elle montre. Si on change dix choses d'affilée, il repeint une fois, et si le rideau est baissé, pas du tout.
//
// Une toile est une image sans contenu pour qui ne la voit pas : elle doit porter un nom, ou dire qu'elle n'est qu'un décor.

import { derive, ecouter, effet, signal } from '../noyau/noyau.js';
import { couleurCalculee, densite, taille, visible } from './ecran.js';
import { aLaProchaineImage } from './images.js';

/** @param {HTMLCanvasElement} toile */
function exigerUnNom(toile) {
  if (toile.closest('[aria-hidden="true"]') === null && toile.childNodes.length === 0
    && !toile.hasAttribute('aria-label') && !toile.hasAttribute('aria-labelledby')) {
    throw new TypeError('Une toile est muette pour qui ne la voit pas : donnez-lui un « aria-label » ou un texte de secours, ou '
      + '« aria-hidden » si ce n’est qu’un décor.');
  }
}

/**
 * Peint une toile, et la repeint quand un signal lu par `dessiner` change, quand sa taille ou le zoom change, ou quand elle
 * revient sous les yeux. `dessiner` compte en points de la page ; la toile est effacée avant, et le pinceau est neuf à chaque
 * fois.
 * @param {HTMLCanvasElement} toile
 * @param {(pinceau: CanvasRenderingContext2D, largeur: number, hauteur: number) => unknown} dessiner
 * @param {{ finesse?: number }} [reglages] `finesse` : points d'écran par point de page, au plus. À 3, une toile de
 *   téléphone coûte neuf fois celle d'un écran ordinaire.
 */
export function peindre(toile, dessiner, { finesse = 2 } = {}) {
  const pinceau = /** @type {CanvasRenderingContext2D} */ (toile.getContext('2d'));
  const vue = visible(toile);
  const place = taille(toile);
  const points = densite();
  // Le numéro de la peinture demandée, et celui de la dernière faite.
  const demandee = signal(0);
  let faite = -1;
  const suivante = () => demandee.modifier((n) => n + 1);
  // À court de mémoire, le navigateur peut vider une toile, puis la rendre, blanche.
  ecouter(toile, { contextrestored: suivante });

  effet(() => {
    const numero = demandee.lire();
    if (!vue.lire()) {
      return;
    }
    if (numero === faite) {
      // Quelque chose a bougé depuis la dernière peinture. On en demande une, et d'ici là on ne suit plus rien d'autre :
      // les quarante-neuf écritures suivantes ne réveilleront personne.
      aLaProchaineImage(suivante);
      return;
    }
    const [largeur, hauteur] = place.lire();
    if (largeur * hauteur === 0) {
      return;
    }
    if (faite < 0) {
      exigerUnNom(toile);
    }
    faite = numero;
    const echelle = Math.min(finesse, points.lire());
    const [colonnes, lignes] = [Math.round(largeur * echelle), Math.round(hauteur * echelle)];
    if (toile.width !== colonnes || toile.height !== lignes) {
      toile.width = colonnes;
      toile.height = lignes;
    }
    // Effacer en vrais points d'écran : à l'échelle, le bord d'une largeur à virgule ne serait effacé qu'à moitié.
    pinceau.setTransform(1, 0, 0, 1, 0, 0);
    pinceau.clearRect(0, 0, colonnes, lignes);
    pinceau.setTransform(echelle, 0, 0, echelle, 0, 0);
    pinceau.save();
    try {
      dessiner(pinceau, largeur, hauteur);
    } finally {
      pinceau.restore();
    }
  });
}

/**
 * Les couleurs de la feuille de style, pour une toile qui ne les connaît pas : `teinte('encre')` rend la valeur de --encre,
 * calculée pour le thème de l'élément (couleurCalculee(), dans ecran.js). Elles sont lues une fois, puis relues quand `apparence` change (le thème), et la toile se repeint.
 * @param {Element} element
 * @param {import('../noyau/noyau.js').Lecture<unknown>} apparence
 * @returns {(nom: string) => string}
 */
export function teintes(element, apparence) {
  const lues = derive(() => {
    apparence.lire();
    return new Map();
  });
  return (nom) => {
    const connues = lues.lire();
    if (!connues.has(nom)) {
      const valeur = couleurCalculee(element, nom);
      if (valeur === '') {
        throw new RangeError(`La feuille de style ne donne pas --${nom}.`);
      }
      connues.set(nom, valeur);
    }
    return connues.get(nom);
  };
}
