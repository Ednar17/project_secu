// Ce que l'écran sait, en signaux : une préférence de la personne, sa finesse, la taille d'un élément, s'il est sous les yeux.
//
// L'image : des fenêtres de guichet. On ne va pas demander toutes les secondes s'il y a du nouveau ; on laisse son numéro,
// et le navigateur appelle quand quelque chose change. Tout se débranche avec la portée.

import { ecouter, effet, nettoyage, signal } from '../noyau/noyau.js';

/** @template T @typedef {import('../noyau/noyau.js').Lecture<T>} Lecture */
/** @template T @typedef {import('../noyau/noyau.js').Ecriture<T>} Ecriture */

/**
 * Une question de feuille de style : preference('(prefers-color-scheme: dark)').
 * @param {string} question
 * @returns {Lecture<boolean>}
 */
export function preference(question) {
  const reponse = window.matchMedia(question);
  const oui = signal(reponse.matches);
  ecouter(reponse, { change: () => oui.ecrire(reponse.matches) });
  return oui;
}

/**
 * Combien de points de l'écran font un point de la page. Cela change quand on zoome, ou quand la fenêtre passe sur un autre
 * écran, sans que rien n'ait changé de taille dans la page.
 * @returns {Lecture<number>}
 */
export function densite() {
  const points = signal(window.devicePixelRatio);
  // Le navigateur sait seulement dire « ce n'est plus cette finesse-là » : après chaque réponse, on repose la question.
  effet(() => ecouter(window.matchMedia(`(resolution: ${points.lire()}dppx)`), { change: () => points.ecrire(window.devicePixelRatio) }));
  return points;
}

/** @param {{ observe(cible: Element): void, disconnect(): void }} guetteur @param {Element} element */
function brancher(guetteur, element) {
  guetteur.observe(element);
  nettoyage(() => guetteur.disconnect());
}

/**
 * La place d'un élément, [largeur, hauteur] en points de la page ; [0, 0] tant qu'il n'est pas affiché.
 * @param {Element} element
 * @returns {Lecture<readonly [number, number]>}
 */
export function taille(element) {
  const place = signal(/** @type {readonly [number, number]} */ ([0, 0]), { egal: (a, b) => a[0] === b[0] && a[1] === b[1] });
  brancher(new ResizeObserver(([{ contentRect }]) => place.ecrire([contentRect.width, contentRect.height])), element);
  return place;
}

/**
 * Un élément est-il sous les yeux, ou sur le point d'y être ?
 * @param {Element} element
 * @param {string} [marge]
 * @returns {Lecture<boolean>}
 */
export function visible(element, marge = '60px') {
  const vu = signal(false);
  brancher(new IntersectionObserver((vues) => vu.ecrire(vues[vues.length - 1].isIntersecting), { rootMargin: marge }), element);
  return vu;
}

const calme = globalThis.matchMedia?.('(prefers-reduced-motion: reduce)');
const page = globalThis.document?.documentElement;

/** La même réponse que le robinet de mouvements/jetons.css : le choix fait dans la page d'abord, le système sinon. */
function repondre() {
  const choix = page?.getAttribute('data-mouvement');
  return choix === 'oui' || (choix !== 'non' && calme?.matches !== true);
}

/**
 * Le mouvement est-il permis ? Une seule réponse pour toute la page : non si le système demande moins d'animations, sauf si la
 * personne en décide autrement dans la page. Un bouton « Arrêter les animations » écrit `data-mouvement` sur <html>, et le signal
 * suit ; ou il écrit le signal. Les règles d'accessibilité demandent ce bouton dès qu'un mouvement dure plus de cinq secondes
 * (WCAG 2.2.2).
 * @type {Ecriture<boolean>}
 */
export const mouvement = signal(repondre());
calme?.addEventListener('change', () => mouvement.ecrire(repondre()));
if (page && typeof MutationObserver === 'function') {
  new MutationObserver(() => mouvement.ecrire(repondre())).observe(page, { attributes: true, attributeFilter: ['data-mouvement'] });
}

/** Ce qu'une feuille sait calculer, et qu'un pinceau ou un calcul de contraste ne sait pas toujours lire. */
const A_CALCULER = /^(?:light-dark|color-mix|color|ok(?:lch|lab)|l(?:ch|ab)|hsla?|hwb)\(/i;
const deux = (/** @type {number} */ part) => Math.round(Math.min(1, Math.max(0, part)) * 255).toString(16).padStart(2, '0');

/**
 * La couleur que montre vraiment un élément pour une variable de la feuille : `couleurCalculee(page, 'couleur-encre')` rend
 * « #ebf2ef » dans le thème sombre, « #0b1511 » dans le clair. Une variable écrite avec light-dark() ou oklch() se lit sinon telle
 * quelle, les deux thèmes à la fois. Une valeur ordinaire (« #112233 », une police) est rendue comme elle est écrite.
 *
 * L'image : demander à un peintre de poser une touche, et regarder la touche, au lieu de lire la recette sur le pot.
 * @param {Element} element son thème est celui qui compte
 * @param {string} nom sans les deux tirets
 * @returns {string} « #rrggbb », ou « #rrggbbaa » si elle est transparente ; vide si la feuille ne la donne pas
 */
export function couleurCalculee(element, nom) {
  const ecrite = getComputedStyle(element).getPropertyValue(`--${nom}`).trim();
  if (!A_CALCULER.test(ecrite)) {
    return ecrite;
  }
  const touche = document.createElement('span');
  // Mélanger une couleur avec elle-même ne la change pas, mais oblige à la rendre en rouge, vert, bleu.
  touche.style.setProperty('color', `color-mix(in srgb, var(--${nom}), var(--${nom}))`);
  touche.style.setProperty('transition', 'none');
  element.append(touche);
  const rendue = getComputedStyle(touche).color;
  touche.remove();
  const [, canaux] = /^color\(srgb ([^)]+)\)$/.exec(rendue) ?? [];
  if (canaux === undefined) {
    throw new RangeError(`--${nom} n’est pas une couleur.`);
  }
  const [rouge, vert, bleu, voile = 1] = canaux.split(/[\s/]+/).map((n) => (n === 'none' ? 0 : Number(n)));
  return `#${[rouge, vert, bleu, ...(voile < 1 ? [voile] : [])].map(deux).join('')}`;
}
