// Pousser une carte ou un message sur le côté pour s'en débarrasser.
//
// L'image : une feuille sur une table. Elle suit le doigt ; poussée assez loin ou assez fort, elle tombe du bord ; sinon un ressort la
// ramène, en repartant de la vitesse qu'avait la main.
//
// Ce geste est un raccourci, jamais le seul chemin : l'élément garde un vrai bouton « Fermer », pour le clavier, le lecteur d'écran
// et ceux qui n'ont pas deviné. Le défilement vertical reste au navigateur (`touch-action: pan-y`, dans defilement.css).

import { mouvementVoulu } from './reglages.js';
import { RESSORTS, revenirEnRessort } from './ressort.js';

/** Avant ces quelques points, c'est peut-être un clic, ou un défilement : on ne prend pas encore la main. */
const HESITATION = 8;
/** La vitesse de la main se mesure sur ses cent dernières millisecondes. Immobile plus longtemps, elle a renoncé à son élan. */
const ELAN = 100;
/** On juge là où la carte serait dans 150 ms si on ne la retenait pas : un petit coup sec suffit donc. */
const PREVISION = 0.15;
/** La carte part déjà lancée par la main : sa sortie freine, au lieu d'accélérer depuis l'arrêt comme le veut `--courbe-sortie`. */
const SORTIE = 160;

/** Ce qui a son propre geste : le doigt y choisit du texte ou une valeur. */
const A_ELLE = 'input, textarea, select, [contenteditable]';

/**
 * @param {HTMLElement} element
 * @param {{ fermer: () => unknown, permis?: () => boolean, seuil?: number }} reglages `fermer` retire l'élément de la page ; appelée une
 *   seule fois par geste réussi ; `seuil` : la part de la largeur à parcourir
 * @returns {() => void} débranche le geste
 */
export function glisserPourFermer(element, { fermer, permis = mouvementVoulu, seuil = 0.4 }) {
  const fin = new AbortController();
  /** Le doigt posé. @type {{ id: number, x: number, y: number, depuis: number, pris: boolean, traces: [number, number][] } | null} */
  let main = null;
  /** Le retour en cours. @type {{ animation: Animation, positions: number[], duree: number } | null} */
  let retour = null;
  /** Termine la sortie en cours, s'il y en a une. @type {(() => void) | null} */
  let sortir = null;
  let position = 0;
  let clicATaire = false;

  /** @param {number} x */
  const poser = (x) => {
    position = x;
    element.style.setProperty('translate', `${x}px 0`);
  };
  const nettoyer = () => {
    position = 0;
    element.style.removeProperty('translate');
    delete element.dataset.glisse;
  };

  /** Attrapée pendant son retour, la carte s'arrête sous le doigt, là où on la voit. */
  const attraper = () => {
    if (retour === null) {
      return 0;
    }
    const { animation, positions, duree } = retour;
    const rang = Math.min(1, Number(animation.currentTime ?? 0) / duree) * (positions.length - 1);
    const [avant, apres] = [positions[Math.floor(rang)], positions[Math.ceil(rang)]];
    animation.cancel();
    retour = null;
    return avant + (apres - avant) * (rang % 1);
  };

  /** @param {number} vitesse en points par seconde */
  const ramener = (vitesse) => {
    const depart = position;
    nettoyer();
    if (depart !== 0 && permis()) {
      const { positions, duree } = revenirEnRessort(depart, vitesse, RESSORTS.vif);
      const animation = element.animate(positions.map((x) => ({ translate: `${x}px 0` })), { duration: duree });
      retour = { animation, positions, duree };
      animation.onfinish = () => {
        retour = null;
      };
    }
  };

  const partir = () => {
    const bord = Math.sign(position) * (element.offsetWidth + 40);
    /** @type {Animation | undefined} */
    let animation;
    /** @type {ReturnType<typeof setTimeout> | undefined} */
    let minuterie;
    const conclure = () => {
      if (sortir === conclure) {
        sortir = null;
        clearTimeout(minuterie);
        // Remise à neuf et retirée dans le même souffle : l'œil ne voit que le retrait, et un site qui garde l'élément le retrouve sain.
        nettoyer();
        animation?.cancel();
        fermer();
      }
    };
    sortir = conclure;
    if (!permis() || document.visibilityState === 'hidden') {
      conclure();
      return;
    }
    animation = element.animate([{ translate: `${position}px 0`, opacity: 1 }, { translate: `${bord}px 0`, opacity: 0 }],
      { duration: SORTIE, easing: 'ease-out', fill: 'forwards' });
    animation.onfinish = conclure;
    // Une page qu'on cache en plein geste ne reçoit plus d'images : la minuterie, elle, arrive toujours.
    minuterie = setTimeout(conclure, SORTIE + 200);
  };

  /** @param {PointerEvent} e */
  const appuyer = (e) => {
    clicATaire = false;
    const cible = /** @type {Element} */ (e.target);
    if (main === null && sortir === null && e.isPrimary && e.button === 0 && cible.closest(A_ELLE) === null) {
      main = { id: e.pointerId, x: e.clientX, y: e.clientY, depuis: 0, pris: false, traces: [] };
      if (retour !== null) {
        main.depuis = attraper();
        poser(main.depuis);
      }
    }
  };

  /** @param {PointerEvent} e */
  const bouger = (e) => {
    if (main === null || e.pointerId !== main.id) {
      return;
    }
    if (e.buttons === 0) {
      // Relâché hors de l'élément avant qu'on ait pris la main : personne ne nous l'a dit.
      lacher(e);
      return;
    }
    const [dx, dy] = [e.clientX - main.x, e.clientY - main.y];
    if (!main.pris) {
      if (Math.max(Math.abs(dx), Math.abs(dy)) < HESITATION) {
        return;
      }
      if (Math.abs(dy) >= Math.abs(dx)) {
        main = null;
        ramener(0);
        return;
      }
      main.pris = true;
      // La carte part d'ici, sans rattraper d'un bond les points d'hésitation.
      main.x = e.clientX;
      element.dataset.glisse = '';
      element.setPointerCapture(e.pointerId);
    }
    poser(main.depuis + e.clientX - main.x);
    main.traces = [...main.traces.filter(([quand]) => e.timeStamp - quand <= ELAN), [e.timeStamp, position]];
  };

  /** @param {PointerEvent} e */
  const lacher = (e) => {
    if (main === null || e.pointerId !== main.id) {
      return;
    }
    const { pris, traces } = main;
    main = null;
    clicATaire = pris;
    const [premiere] = traces.filter(([quand]) => e.timeStamp - quand <= ELAN);
    const vitesse = premiere && e.timeStamp > premiere[0] ? ((position - premiere[1]) * 1000) / (e.timeStamp - premiere[0]) : 0;
    const prevue = position + vitesse * PREVISION;
    if (pris && e.type === 'pointerup' && prevue * position > 0 && Math.abs(prevue) > seuil * element.offsetWidth) {
      partir();
    } else {
      ramener(vitesse);
    }
  };

  /** Le clic que le navigateur envoie à la fin d'un glissement n'en est pas un. @param {Event} e */
  const taire = (e) => {
    if (clicATaire) {
      clicATaire = false;
      e.preventDefault();
      e.stopPropagation();
    }
  };

  const { signal } = fin;
  element.classList.add('se-glisse');
  element.addEventListener('pointerdown', appuyer, { signal });
  element.addEventListener('pointermove', bouger, { signal });
  element.addEventListener('pointerup', lacher, { signal });
  element.addEventListener('pointercancel', lacher, { signal });
  element.addEventListener('click', taire, { signal, capture: true });
  // Une image ou un lien se laisserait emporter par le navigateur, à la place de la carte.
  element.addEventListener('dragstart', (e) => e.preventDefault(), { signal });
  return () => {
    fin.abort();
    main = null;
    attraper();
    nettoyer();
    element.classList.remove('se-glisse');
    // Une carte déjà partie s'en va : la débrancher n'annule pas ce que la personne a fait.
    sortir?.();
  };
}
