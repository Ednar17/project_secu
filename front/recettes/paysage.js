// Un paysage de montagnes qui se rejoue : la même graine donne la même image, partout et toujours.
//
// Du fond vers l'avant, comme un peintre : le ciel, les étoiles, puis les crêtes, de la plus lointaine à la plus proche. Ce
// qui est loin se fond dans la couleur du ciel ; c'est ce qui donne la profondeur, sans aucun calcul de perspective.

import { bruitDePerlin, fractal } from '../graphique/bruit.js';
import { melangerCouleurs } from '../graphique/couleur.js';
import { hasard } from '../graphique/hasard.js';
import { TOUR } from '../graphique/maths.js';

const CRETES = 5;
/** Un point de crête tous les tant de points de page : au-dessous de trois, l'œil n'y gagne rien. */
const PAS = 3;

/**
 * @param {CanvasRenderingContext2D} pinceau
 * @param {number} largeur
 * @param {number} hauteur
 * @param {{ graine: number, haut: string, bas: string, terre: string, etoile: string }} reglages quatre couleurs « #rrggbb »
 */
export function paysage(pinceau, largeur, hauteur, { graine, haut, bas, terre, etoile }) {
  const tirage = hasard(graine);
  const relief = fractal(bruitDePerlin(graine));

  const ciel = pinceau.createLinearGradient(0, 0, 0, hauteur);
  // Un dégradé du navigateur mélange les numéros des couleurs ; quelques arrêts calculés dans Oklab lui montrent le chemin.
  for (let k = 0; k <= 6; k += 1) {
    ciel.addColorStop(k / 6, melangerCouleurs(haut, bas, k / 6));
  }
  pinceau.fillStyle = ciel;
  pinceau.fillRect(0, 0, largeur, hauteur);

  pinceau.fillStyle = etoile;
  for (let k = 0; k < 140; k += 1) {
    // Tirées au carré, elles sont plus nombreuses en haut, et presque toutes petites.
    const [x, y, rayon] = [tirage.nombre(0, largeur), hauteur * 0.7 * tirage.suivant() ** 2, 0.3 + 1.1 * tirage.suivant() ** 4];
    pinceau.globalAlpha = tirage.nombre(0.3, 1) * (1 - y / hauteur);
    pinceau.beginPath();
    pinceau.arc(x, y, rayon, 0, TOUR);
    pinceau.fill();
  }
  pinceau.globalAlpha = 1;

  for (let rang = 1; rang <= CRETES; rang += 1) {
    const pres = rang / CRETES;
    pinceau.fillStyle = melangerCouleurs(bas, terre, pres ** 0.8);
    pinceau.beginPath();
    pinceau.moveTo(0, hauteur);
    for (let x = 0; x < largeur + PAS; x += PAS) {
      // Chaque crête lit le même bruit à un autre endroit ; les proches sont plus larges et plus hautes.
      const h = relief((x / largeur) * (5 - 2.5 * pres) + rang * 17.3, rang * 5.1);
      pinceau.lineTo(x, hauteur * (0.42 + 0.44 * pres - 0.42 * h));
    }
    pinceau.lineTo(largeur + PAS, hauteur);
    pinceau.closePath();
    pinceau.fill();
  }
}
