// Les lois du mouvement : accélérer, rebondir, simuler. Module sans page ni dépendance.
//
//   acceleration   l'image : le trajet d'un train. L'horaire est fixé ; on choisit seulement comment il démarre et freine.
//   ressort        l'image : un ferme-porte. On ne lui donne pas d'horaire : il ramène la porte, d'où qu'elle parte et à
//                  quelque vitesse qu'on l'ait poussée. On peut changer d'avis en cours de route sans à-coup.
//   pasFixe        l'image : un métronome dans un train. Le train secoue, les images arrivent quand elles peuvent, mais le
//                  métronome bat toujours au même pas ; la simulation suit le métronome.

/**
 * La même courbe que `cubic-bezier(x1, y1, x2, y2)` en CSS : rend l'avancement (0 à 1, parfois au-delà) pour une part de la
 * durée.
 * @param {number} x1 @param {number} y1 @param {number} x2 @param {number} y2
 * @returns {(part: number) => number}
 */
export function acceleration(x1, y1, x2, y2) {
  if (!(Math.min(x1, x2) >= 0 && Math.max(x1, x2) <= 1)) {
    throw new RangeError('Les deux abscisses d’une accélération sont entre 0 et 1, comme dans cubic-bezier().');
  }
  /** Une cubique de 0 à 1 dont les aimants sont a et b. @param {number} a @param {number} b @param {number} t */
  const cubique = (a, b, t) => (((1 + 3 * a - 3 * b) * t + 3 * b - 6 * a) * t + 3 * a) * t;
  return (part) => {
    if (part <= 0 || part >= 1) {
      return part <= 0 ? 0 : 1;
    }
    // L'abscisse ne fait que croître : on coupe l'intervalle en deux jusqu'au bout de la précision des nombres.
    let [bas, haut] = [0, 1];
    for (let k = 0; k < 52; k += 1) {
      const milieu = (bas + haut) / 2;
      const abscisse = cubique(x1, x2, milieu);
      if (abscisse === part) {
        return cubique(y1, y2, milieu);
      }
      [bas, haut] = abscisse < part ? [milieu, haut] : [bas, milieu];
    }
    return cubique(y1, y2, haut);
  };
}

/** Où en est ce qui bouge : [écart à la cible, vitesse en unités par seconde]. @typedef {readonly [number, number]} Etat */

/**
 * Un ressort freiné : rend une fonction qui dit où l'on en est `duree` secondes après un état donné.
 *
 * La réponse est la solution exacte de l'équation, pas une suite de petits pas additionnés : le mouvement est donc le même à
 * 30, 60 ou 144 images par seconde, et il ne peut pas s'emballer après une image très longue.
 * @param {{ raideur?: number, amortissement?: number, masse?: number }} [reglages]
 * @returns {(etat: Etat, duree: number) => Etat}
 */
export function ressort({ raideur = 170, amortissement = 26, masse = 1 } = {}) {
  if (!(Math.min(raideur, amortissement, masse) > 0)) {
    throw new RangeError('La raideur, l’amortissement et la masse d’un ressort sont plus grands que zéro.');
  }
  const frein = amortissement / (2 * masse);
  const rappel = raideur / masse;
  const reste = frein * frein - rappel;
  return ([ecart, vitesse], t) => {
    // Les deux mouvements de base : `c` part de 1 sans vitesse (au frein près), `s` part de 0 avec une vitesse de 1.
    let [c, s] = [0, 0];
    if (reste < 0) {
      // Peu freiné : il oscille, de moins en moins.
      const pulsation = Math.sqrt(-reste);
      const enveloppe = Math.exp(-frein * t);
      [c, s] = [enveloppe * Math.cos(pulsation * t), (enveloppe * Math.sin(pulsation * t)) / pulsation];
    } else {
      // Très freiné : il revient sans dépasser. Écrit pour ne jamais soustraire deux nombres presque égaux.
      const b = Math.sqrt(reste);
      const enveloppe = Math.exp((-rappel / (frein + b)) * t);
      const perte = Math.expm1(-2 * b * t);
      [c, s] = [enveloppe * (1 + perte / 2), b === 0 ? enveloppe * t : (-enveloppe * perte) / (2 * b)];
    }
    return [ecart * c + (vitesse + frein * ecart) * s, vitesse * c - (rappel * ecart + frein * vitesse) * s];
  };
}

/**
 * Fait avancer une simulation toujours du même pas, quelle que soit la durée des images. Rend une fonction à qui l'on donne
 * la durée écoulée ; elle rend la part de pas qui reste, pour dessiner entre deux états.
 * @param {number} pas en secondes
 * @param {(pas: number) => unknown} avancer
 * @param {{ maximum?: number }} [reglages] le plus de pas par image : au-delà, le retard est oublié. Sinon une machine lente
 *   prendrait du retard à le rattraper, et de plus en plus.
 * @returns {(duree: number) => number}
 */
export function pasFixe(pas, avancer, { maximum = 5 } = {}) {
  let reserve = 0;
  return (duree) => {
    reserve += duree;
    for (let faits = 0; reserve >= pas; faits += 1) {
      if (faits === maximum) {
        reserve = 0;
        break;
      }
      avancer(pas);
      reserve -= pas;
    }
    return reserve / pas;
  };
}
