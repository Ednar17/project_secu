// Une carte qui devient une fenêtre, et la fenêtre qui redevient la carte.
//
// L'image : une carte routière. On la déplie, elle grandit sous les mains ; on la replie, elle retourne à sa place dans la boîte à gants. On
// ne se demande jamais d'où vient la fenêtre, ni où elle est passée.
//
// Pourquoi pas une transition de vue, comme `voyage` (transitions/passer.js) ? Elle change la taille d'un cadre, donc refait une mise en page
// à chaque image, elle fige la page le temps des photos, et on ne peut pas faire demi-tour. Ici la fenêtre est ouverte pour de bon dès le
// départ, à sa taille ; on la montre réduite et découpée aux mesures de la carte, puis on la laisse grandir. Seuls `translate`, `scale`
// et `clip-path` bougent : jamais de mise en page.
//
// Pour que l'illusion tienne, la fenêtre commence comme la carte : même image en haut, à la même proportion, sans marge autour.
//
// Sans `element.animate`, mouvement coupé, page cachée, ou carte hors de l'écran : c'est une fenêtre ordinaire (fenetre.js).

import { quandFinie } from '../transitions/finir.js';
import { fermer, ouvrir } from './fenetre.js';
import { mouvementVoulu } from './reglages.js';

/** La place laissée à l'ombre de la fenêtre, une fois ouverte : la découpe ne doit pas la couper. */
const OUVERTE = Object.freeze({ translate: '0px 0px', scale: '1', clipPath: 'inset(-6rem -6rem -6rem -6rem round 0px)' });

/** `focus` : ce qui l'avait avant l'ouverture. @typedef {{ carte: HTMLElement, focus: Element | null, fin: AbortController, aller: Animation | null, sortie: Promise<void> | null }} Depliage */
/** @type {WeakMap<HTMLDialogElement, Depliage>} */
const depliages = new WeakMap();

/** @param {DOMRect} place */
const visible = ({ top, bottom, left, right, width, height }) => width > 0 && height > 0 && bottom > 0 && top < window.innerHeight && right > 0
  && left < window.innerWidth;

/**
 * La fenêtre, vue à la place de la carte. Une seule échelle : rien n'est écrasé. Ce qui dépasse en bas est découpé.
 * @param {HTMLElement} carte @param {DOMRect} depuis @param {DOMRect} vers la fenêtre ouverte, au repos
 * @returns {Keyframe}
 */
function commeLaCarte(carte, depuis, vers) {
  const echelle = depuis.width / vers.width;
  const coupe = Math.max(0, vers.height - depuis.height / echelle);
  const rayon = parseFloat(getComputedStyle(carte).getPropertyValue('border-top-left-radius')) || 0;
  // Un élément grandit autour de son centre : on ramène son bord haut, et son milieu, sur ceux de la carte.
  const x = (depuis.left + depuis.right - vers.left - vers.right) / 2;
  const y = depuis.top - vers.top - (vers.height * (1 - echelle)) / 2;
  return { translate: `${x}px ${y}px`, scale: String(echelle), clipPath: `inset(0px 0px ${coupe}px 0px round ${rayon / echelle}px)` };
}

/** @param {HTMLDialogElement} fenetre @param {() => boolean} permis */
const peutBouger = (fenetre, permis) => permis() && document.visibilityState !== 'hidden' && typeof fenetre.animate === 'function';

/**
 * Déplie la carte en fenêtre. Échap et le clic à côté (closedby="any") la replient. Le focus va dans la fenêtre, puis revient.
 * @param {HTMLElement} carte
 * @param {HTMLDialogElement} fenetre avec la classe `.fenetre` ; déjà remplie : elle est mesurée tout de suite
 * @param {{ permis?: () => boolean, duree?: number, courbe?: string }} [reglages] les mêmes valeurs que `--duree-trajet` et `--courbe-trajet`
 */
export function deployer(carte, fenetre, { permis = mouvementVoulu, duree = 320, courbe = 'cubic-bezier(0.4, 0, 0.2, 1)' } = {}) {
  if (depliages.has(fenetre)) {
    // Encore ouverte, ou en train de se replier : on finit d'abord, d'un coup.
    fenetre.close();
    ranger(fenetre);
  }
  const focus = document.activeElement;
  const depuis = carte.getBoundingClientRect();
  const bouge = peutBouger(fenetre, permis) && visible(depuis);
  if (bouge) {
    // Lu par la feuille : la fenêtre n'a pas à faire en plus son entrée ordinaire. La vitre, si.
    fenetre.setAttribute('data-deployee', '');
  }
  ouvrir(fenetre, { permis });
  const fin = new AbortController();
  /** @type {Depliage} */
  const depliage = { carte, focus, fin, aller: null, sortie: null };
  depliages.set(fenetre, depliage);
  // Avant l'écoute de fenetre.js, qui la ferait sortir sans la replier.
  fenetre.addEventListener('cancel', (evenement) => {
    if (evenement.target === fenetre && evenement.cancelable) {
      evenement.preventDefault();
      evenement.stopImmediatePropagation();
      replier(fenetre, { permis });
    }
  }, { capture: true, signal: fin.signal });
  // Fermée autrement (un formulaire, le site, un second Échap) : la carte revient quand même. Le navigateur le dit un peu tard : si la
  // fenêtre est ouverte, il parle de la fois d'avant.
  fenetre.addEventListener('close', () => {
    if (!fenetre.open) {
      ranger(fenetre);
    }
  }, { signal: fin.signal });
  if (bouge) {
    const depart = commeLaCarte(carte, depuis, fenetre.getBoundingClientRect());
    depliage.aller = fenetre.animate([depart, OUVERTE], { duration: duree, easing: courbe });
  }
  // La carte est dans les mains : sa place reste, vide. Lu par la feuille.
  carte.setAttribute('data-depliee', '');
}

/** Rend sa place à la carte, et oublie ce dépliage. @param {HTMLDialogElement} fenetre */
function ranger(fenetre) {
  const depliage = depliages.get(fenetre);
  if (depliage !== undefined) {
    depliages.delete(fenetre);
    depliage.fin.abort();
    depliage.carte.removeAttribute('data-depliee');
    fenetre.removeAttribute('data-deployee');
    fenetre.removeAttribute('data-part');
    // Fermée sans prévenir, la fenêtre a voulu rendre le focus à une carte encore cachée : il s'est perdu, ou il est resté dedans.
    if (document.activeElement === document.body || fenetre.contains(document.activeElement)) {
      /** @type {HTMLElement | null} */ (depliage.focus)?.focus({ preventScroll: true });
    }
  }
}

/**
 * Replie la fenêtre à la place de sa carte, puis la ferme. Demandé deux fois, c'est le même geste ; demandé en plein dépliage, elle fait
 * demi-tour depuis l'endroit où on la voit.
 * @param {HTMLDialogElement} fenetre
 * @param {{ permis?: () => boolean, duree?: number, courbe?: string, reponse?: string }} [reglages] `duree` : celle de `--duree-entree`, on
 *   rentre plus vite qu'on ne sort ; `reponse` : ce qu'on lira dans fenetre.returnValue
 * @returns {Promise<void>} tenue quand la fenêtre est fermée
 */
export function replier(fenetre, { permis = mouvementVoulu, duree = 240, courbe = 'cubic-bezier(0.4, 0, 0.2, 1)', reponse } = {}) {
  const depliage = depliages.get(fenetre);
  if (depliage?.sortie) {
    return depliage.sortie;
  }
  const { carte } = depliage ?? {};
  // Relue maintenant : la page a pu défiler, ou la liste changer.
  const place = carte?.getBoundingClientRect();
  if (depliage === undefined || carte === undefined || place === undefined || !visible(place) || !peutBouger(fenetre, permis)) {
    fenetre.removeAttribute('data-deployee');
    // Cachée, elle ne pourrait pas reprendre le focus que la fenêtre lui rend.
    carte?.removeAttribute('data-depliee');
    return fermer(fenetre, { permis, reponse });
  }
  // En plein dépliage, on note où on la voit, puis on la mesure au repos : tout cela entre deux images, personne ne le voit.
  /** @type {Keyframe} */
  let ici = OUVERTE;
  if (depliage.aller?.playState === 'running') {
    const { translate, scale, clipPath } = getComputedStyle(fenetre);
    ici = { translate, scale, clipPath };
  }
  depliage.aller?.cancel();
  const repos = fenetre.getBoundingClientRect();
  fenetre.setAttribute('data-deployee', '');
  fenetre.setAttribute('data-part', '');
  const retour = fenetre.animate([ici, commeLaCarte(carte, place, repos)], { duration: duree, easing: courbe, fill: 'forwards' });
  depliage.sortie = new Promise((resoudre) => {
    const renoncer = quandFinie(retour, duree, () => finir());
    const finir = () => {
      renoncer();
      depliage.fin.signal.removeEventListener('abort', finir);
      if (depliages.get(fenetre) === depliage) {
        // La carte d'abord : cachée, elle ne pourrait pas reprendre le focus que la fenêtre lui rend.
        carte.removeAttribute('data-depliee');
        fenetre.close(reponse);
        ranger(fenetre);
      }
      // Après la fermeture, sinon la fenêtre reparaîtrait en grand le temps d'une image.
      retour.cancel();
      resoudre();
    };
    depliage.fin.signal.addEventListener('abort', finir);
  });
  return depliage.sortie;
}
