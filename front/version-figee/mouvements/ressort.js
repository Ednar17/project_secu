// Les ressorts : une réponse vivante à ce que le doigt vient de faire.
//
// L'image : un ferme-porte. Mou, la porte dépasse un peu et revient ; dur, elle se pose sans rebond. Le calcul exact du ressort est
// dans graphique/mouvement.js. Ici on le met par écrit, pour que le navigateur le joue sans nous : on relève la porte à quelques
// instants bien choisis, et on relie les points. C'est ce que lit `linear()` en CSS.
//
// La feuille defilement.css contient déjà les trois ressorts nommés : un site qui n'a pas de geste n'a pas besoin de ce fichier.
//
// Safari 26 jouait `linear()` sur le fil principal : la courbe est juste, mais une page occupée la fait hoqueter. Pour Safari 27.3, ce
// n'est pas vérifié. Il sait en revanche confier à la carte graphique une suite de positions : c'est ce que rend revenirEnRessort().

import { simplifier } from '../graphique/courbes.js';
import { ressort } from '../graphique/mouvement.js';

/** @typedef {{ raideur: number, amortissement: number }} Reglage */

/** `souple` rebondit et prend son temps, `vif` rebondit à peine et vite, `ferme` se pose sans dépasser. */
export const RESSORTS = Object.freeze({
  souple: Object.freeze({ raideur: 130, amortissement: 14.5 }),
  vif: Object.freeze({ raideur: 380, amortissement: 27 }),
  ferme: Object.freeze({ raideur: 760, amortissement: 54 }),
});

/** Au-delà, ce n'est plus une réponse, c'est un pendule. En secondes. */
const PATIENCE = 4;

/**
 * L'écart à la cible, relevé `cadence` fois par seconde, jusqu'à ce qu'il ne dépasse plus `calme`.
 * @param {number} ecart @param {number} vitesse @param {Reglage} reglage @param {number} calme @param {number} cadence
 */
function relever(ecart, vitesse, reglage, calme, cadence) {
  const avancer = ressort(reglage);
  const ecarts = Array.from({ length: PATIENCE * cadence + 1 }, (_, rang) => avancer([ecart, vitesse], rang / cadence)[0]);
  let fin = ecarts.length;
  while (fin > 0 && Math.abs(ecarts[fin - 1]) <= calme) {
    fin -= 1;
  }
  if (fin === ecarts.length) {
    throw new RangeError('Ce ressort bouge encore après quatre secondes : l’amortir davantage.');
  }
  return ecarts.slice(0, fin + 1);
}

/**
 * Le ressort écrit pour une feuille de style ou pour `element.animate()` : sa courbe, et sa durée en millisecondes. Les deux vont
 * ensemble. À calculer une fois, au démarrage (quelques millisecondes). La courbe dépasse 1 quand le ressort dépasse sa cible : à
 * réserver aux déplacements et aux tailles.
 * @param {Reglage} reglage
 * @returns {{ courbe: string, duree: number }}
 */
export function ecrireRessort(reglage) {
  const ecarts = relever(1, 0, reglage, 0.002, 1000);
  const fin = ecarts.length - 1;
  const points = simplifier(ecarts.map((ecart, rang) => /** @type {const} */ ([rang / fin, 1 - ecart])), 0.002);
  const milieu = points.slice(1, -1).map(([part, valeur]) => `${Number(valeur.toFixed(3))} ${Number((part * 100).toFixed(1))}%`);
  return { courbe: `linear(${['0', ...milieu, '1'].join(', ')})`, duree: fin };
}

/**
 * Le retour à zéro d'une chose qu'on vient de lâcher en plein élan : une position tous les soixantièmes de seconde. Une courbe toute
 * faite ne suffit pas ici, elle repartirait toujours à l'arrêt ; on sentirait un accroc sous le doigt.
 * @param {number} ecart où elle est, en points
 * @param {number} vitesse en points par seconde
 * @param {Reglage} [reglage]
 * @returns {{ positions: number[], duree: number }} `duree` en millisecondes ; la dernière position est zéro
 */
export function revenirEnRessort(ecart, vitesse, reglage = RESSORTS.vif) {
  const positions = relever(ecart, vitesse, reglage, 0.5, 60);
  if (positions.length === 1) {
    return { positions: [ecart, 0], duree: 1000 / 60 };
  }
  positions[positions.length - 1] = 0;
  return { positions, duree: ((positions.length - 1) * 1000) / 60 };
}
