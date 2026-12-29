// Une seule boucle d'images pour toute la page, et qui dort quand rien ne bouge.
//
// L'image : un chauffeur de bus et ses arrêts. Un seul bus passe, à l'heure de l'écran, et chacun monte s'il a quelque
// chose à faire. Dix bus vides qui tournent pour vérifier que personne n'attend, c'est ce que fait une page où chaque dessin
// a sa propre boucle.
//
// Dans une image, on fait deux choses dans l'ordre : d'abord ce qui BOUGE (les animations écrivent des signaux), puis ce qui
// se REPEINT à cause de ce mouvement (les toiles). Un mouvement et sa peinture tiennent donc dans la même image.

import { lire } from '../noyau/dom.js';
import { effet, lot, nettoyage, signal } from '../noyau/noyau.js';
import { relancer } from '../noyau/signaux.js';
import { mouvement } from './ecran.js';
import { ressort } from './mouvement.js';

/** @template T @typedef {import('../noyau/noyau.js').Trou<T>} Trou */

/** Le plus long temps qu'une image peut compter, en secondes : au retour d'un onglet caché, on reprend où l'on était. */
const PLUS_LONGUE_IMAGE = 0.1;
/** L'écran n'est jamais exactement à l'heure : une image en avance de deux millisecondes est une image à l'heure. */
const AVANCE_PERMISE = 0.002;

/** @type {Set<(instant: number) => void>} */
const animations = new Set();
/** @type {Set<() => void>} */
const peintures = new Set();
let demandee = false;

function demander() {
  if (!demandee && animations.size + peintures.size > 0) {
    demandee = true;
    requestAnimationFrame(passer);
  }
}

/** @param {number} instant en millisecondes */
function passer(instant) {
  demandee = false;
  /** @type {unknown[]} */
  const erreurs = [];
  /** @param {() => void} action @param {() => void} [siErreur] */
  const essayer = (action, siErreur) => {
    try {
      action();
    } catch (erreur) {
      siErreur?.();
      erreurs.push(erreur);
    }
  };
  essayer(() => lot(() => {
    // Un Set se parcourt au présent : une animation retirée par une autre dans la même image ne passe pas.
    for (const animation of animations) {
      // Celle qui échoue s'arrête : mieux vaut une erreur que soixante par seconde.
      essayer(() => animation(instant), () => animations.delete(animation));
    }
  }));
  const aPeindre = [...peintures];
  peintures.clear();
  aPeindre.forEach((peinture) => essayer(peinture));
  demander();
  relancer(erreurs);
}

/**
 * Demande une peinture à la prochaine image, une seule même si on la demande dix fois. Interne à graphique/.
 * @param {() => void} peinture
 */
export function aLaProchaineImage(peinture) {
  peintures.add(peinture);
  demander();
}

/**
 * Joue `image` à chaque image de l'écran tant que `active` est vraie. Dès qu'elle ne l'est plus, ou que la portée est
 * libérée, plus rien ne tourne. Si la personne a demandé moins de mouvement, elle ne joue pas, sauf si elle est `essentiel`.
 * @param {Trou<unknown>} active
 * @param {(duree: number, instant: number) => unknown} image reçoit la durée depuis la précédente (0 au départ) et
 *   l'instant, en secondes ; ce qu'elle lit n'abonne personne, ce qu'elle écrit se voit en une fois
 * @param {{ cadence?: number, essentiel?: boolean }} [reglages] `cadence` : images par seconde au plus
 */
export function animer(active, image, { cadence = Infinity, essentiel = false } = {}) {
  effet(() => {
    if (!(essentiel || mouvement.lire()) || !lire(active)) {
      return;
    }
    /** @type {number | null} */
    let avant = null;
    /** @param {number} instant */
    const animation = (instant) => {
      const duree = avant === null ? 0 : (instant - avant) / 1000;
      if (avant === null || duree + AVANCE_PERMISE >= 1 / cadence) {
        avant = instant;
        image(Math.min(duree, PLUS_LONGUE_IMAGE), instant / 1000);
      }
    };
    animations.add(animation);
    demander();
    nettoyage(() => animations.delete(animation));
  });
}

/**
 * Un signal qui rejoint `source` comme s'il y était attaché par un ressort, même si elle change en route. Posé, il ne coûte
 * plus rien. Sans mouvement permis, il y est tout de suite.
 * @param {Trou<number>} source
 * @param {{ raideur?: number, amortissement?: number, masse?: number, precision?: number }} [reglages] `precision` : l'écart
 *   qui ne se voit plus, dans l'unité de la source
 * @returns {import('../noyau/noyau.js').Lecture<number>}
 */
export function suivre(source, { precision = 0.001, ...reglages } = {}) {
  const avancer = ressort(reglages);
  const position = signal(NaN);
  const enRoute = signal(false);
  let cible = NaN;
  let vitesse = 0;
  const seFixer = () => {
    vitesse = 0;
    position.ecrire(cible);
    enRoute.ecrire(false);
  };
  effet(() => {
    cible = /** @type {number} */ (lire(source));
    // Depuis une valeur qui n'existe pas, ou vers elle, il n'y a pas de chemin.
    if (mouvement.lire() && Number.isFinite(cible) && Number.isFinite(position.regarder())) {
      enRoute.ecrire(true);
    } else {
      seFixer();
    }
  });
  animer(enRoute, (duree) => {
    const [ecart, nouvelle] = avancer([position.regarder() - cible, vitesse], duree);
    if (Math.abs(ecart) < precision && Math.abs(nouvelle) < precision) {
      seFixer();
    } else {
      vitesse = nouvelle;
      position.ecrire(cible + ecart);
    }
  });
  return position;
}
