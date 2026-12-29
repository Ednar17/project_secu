// Trier une liste sans que les cartes sautent : chacune glisse de son ancienne place à la nouvelle.
//
// L'image : un tour de cartes filmé à l'envers. Les cartes sont déjà rangées dans le nouvel ordre ; on les dessine d'abord là où
// on les voyait, puis on les laisse rejoindre leur vraie place. C'est le procédé FLIP (First, Last, Invert, Play).
//
// Il marche dans tous les navigateurs, n'arrête ni les clics ni le reste de la page, et ne demande au navigateur qu'un
// déplacement, que la carte graphique sait faire seule. Pour changer d'écran entier : passer.js.
//
// Et ce qui s'en va ? Une ligne retirée n'est plus dans la page : plus rien à animer. Avec `partants: true`, on laisse une photo
// d'elle à l'endroit exact où elle était, et la photo pâlit pendant que les autres prennent la place. L'image : on décroche un
// tableau, on voit un instant sa trace sur le mur. La photo ne compte pas dans la mise en page, donc rien ne saute.

import { quandFinie } from './finir.js';
import { mouvementPermis } from './passer.js';

/** Moins d'un demi-point : personne ne le voit. @param {number} x @param {number} y */
const bouge = (x, y) => Math.abs(x) >= 0.5 || Math.abs(y) >= 0.5;

/** @param {DOMRect} place */
const aLEcran = ({ top, bottom, left, right }) => bottom > 0 && top < window.innerHeight && right > 0 && left < window.innerWidth;

/** Le trajet en cours de chaque ligne. @type {WeakMap<Element, Animation>} */
const trajets = new WeakMap();

/** La photo d'une ligne partie, pour la décrocher si la ligne revient. @type {WeakMap<Element, Element>} */
const photos = new WeakMap();
const CADRE = 'data-partants';

/** @param {Element} element @param {Record<string, string>} regles */
function poserLeStyle(element, regles) {
  for (const [nom, valeur] of Object.entries(regles)) {
    // Par le CSSOM : la politique « style-src 'self' » refuse l'attribut style, pas cela.
    /** @type {HTMLElement} */ (element).style.setProperty(nom, valeur);
  }
}

/**
 * Une copie sans identité : ni `id` ni `name`, qui seraient en double dans la page.
 * @param {Element} element @param {boolean} entiere avec ce qu'il contient
 */
function photographier(element, entiere) {
  const copie = /** @type {Element} */ (element.cloneNode(entiere));
  for (const morceau of [copie, ...copie.querySelectorAll('[id], [name]')]) {
    morceau.removeAttribute('id');
    morceau.removeAttribute('name');
  }
  copie.removeAttribute('hidden');
  return copie;
}

/**
 * Accroche les photos des lignes parties, dans un cadre vide qui a les classes de la liste : les règles « .liste > li » y valent aussi.
 * @param {Element} liste @param {[Element, DOMRect][]} partis @param {number} duree @param {string} courbe
 */
function laisserPartir(liste, partis, duree, courbe) {
  const cadre = photographier(liste, false);
  // Un décor : ni le clavier, ni la souris, ni le lecteur d'écran ne doivent le trouver.
  cadre.setAttribute(CADRE, '');
  cadre.setAttribute('inert', '');
  cadre.setAttribute('aria-hidden', 'true');
  poserLeStyle(cadre, { position: 'absolute', inset: '0 auto auto 0', margin: '0', padding: '0', border: '0', 'min-height': '0',
    background: 'none', 'box-shadow': 'none', overflow: 'visible', 'pointer-events': 'none' });
  // Juste après la liste, jamais dedans : ses lignes appartiennent à liste(), qui les compte.
  /** @type {Node} */ (liste.parentNode).insertBefore(cadre, liste.nextSibling);
  const coin = cadre.getBoundingClientRect();
  /** @type {Animation | undefined} */
  let dernier;
  for (const [ligne, vue] of partis) {
    const photo = photographier(ligne, true);
    poserLeStyle(photo, { position: 'absolute', 'box-sizing': 'border-box', margin: '0', left: `${vue.left - coin.left}px`,
      top: `${vue.top - coin.top}px`, width: `${vue.width}px`, height: `${vue.height}px` });
    photos.set(ligne, photo);
    cadre.append(photo);
    dernier = photo.animate([{ opacity: 1 }, { opacity: 0 }], { duration: duree, easing: courbe, fill: 'forwards' });
  }
  if (dernier) {
    quandFinie(dernier, duree, () => cadre.remove());
  }
}

/**
 * Fait `changer`, qui range, ajoute ou retire des enfants de `liste`, puis montre le chemin parcouru.
 * @template T
 * @param {Element} liste
 * @param {() => T} changer d'un seul coup, sans promesse
 * @param {{ permis?: () => boolean, duree?: number, courbe?: string, partants?: boolean }} [reglages] `permis` : comme dans passer.js ;
 *   `duree` en millisecondes ; `partants` : ce qui s'en va (retiré, ou `hidden`) pâlit sur place, et ce qui suit la liste dans son
 *   parent glisse aussi, au lieu de remonter d'un coup. Pas pour les lignes d'un `<table>` : une photo y perdrait ses colonnes
 * @returns {T}
 */
export function glisser(liste, changer, { permis = mouvementPermis, duree = 320, courbe = 'cubic-bezier(0.4, 0, 0.2, 1)',
  partants = false } = {}) {
  if (document.visibilityState === 'hidden' || typeof liste.animate !== 'function' || !permis()) {
    return changer();
  }
  /** Les lignes, puis ce qui suit la liste si on le demande ; jamais nos propres cadres. */
  const suivis = () => {
    const freres = partants ? [...(liste.parentNode?.children ?? [])] : [];
    return [...liste.children, ...freres.slice(freres.indexOf(liste) + 1).filter((frere) => !frere.hasAttribute(CADRE))];
  };
  const lignes = new Set(liste.children);
  // Toutes les mesures, puis le changement, puis toutes les mesures : jamais l'un dans l'autre, ce serait une mise en page par carte.
  /** @type {Map<Element, DOMRect>} */
  const avant = new Map();
  for (const ligne of suivis()) {
    avant.set(ligne, ligne.getBoundingClientRect());
  }
  for (const ligne of avant.keys()) {
    // Mesurée en plein trajet, la ligne repart de là ; l'ancien trajet fausserait la mesure d'arrivée.
    trajets.get(ligne)?.cancel();
  }
  const rendu = changer();
  const departs = suivis().map((ligne) => ({ ligne, apres: ligne.getBoundingClientRect(), vue: avant.get(ligne) }));
  if (partants) {
    const presents = new Set(departs.filter(({ apres }) => apres.width > 0 || apres.height > 0).map(({ ligne }) => ligne));
    presents.forEach((ligne) => photos.get(ligne)?.remove());
    const partis = [...avant].filter(([ligne, vue]) => lignes.has(ligne) && !presents.has(ligne) && aLEcran(vue));
    if (partis.length > 0 && liste.isConnected && !/^(TABLE|THEAD|TBODY|TFOOT|TR)$/.test(liste.nodeName)) {
      laisserPartir(liste, partis, duree, courbe);
    }
  }
  for (const { ligne, apres, vue } of departs) {
    if (!aLEcran(apres)) {
      continue;
    }
    const venueDeLEcran = vue !== undefined && aLEcran(vue);
    const [dx, dy] = venueDeLEcran ? [vue.left - apres.left, vue.top - apres.top] : [0, 0];
    if (!venueDeLEcran || bouge(dx, dy)) {
      trajets.set(ligne, ligne.animate(
        venueDeLEcran ? [{ transform: `translate(${dx}px, ${dy}px)` }, { transform: 'none' }] : [{ opacity: 0 }, { opacity: 1 }],
        { duration: duree, easing: courbe },
      ));
    }
  }
  return rendu;
}
