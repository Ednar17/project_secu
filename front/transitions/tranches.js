// Un long travail qui laisse passer les clics, et une page cachée qui se repose.
//
// L'image : une caisse de supermarché. Un chariot plein n'empêche pas de laisser passer celui qui n'a qu'un article : toutes les
// quelques secondes, le caissier lève les yeux. Ici, toutes les dix millisecondes, le navigateur peut répondre à un clic ou
// donner une image.

/** Rend la main au navigateur ; la suite reprend dès qu'il a fini, avant les autres travaux en attente s'il sait le faire. */
export function cederLaMain() {
  const ordonnanceur = /** @type {{ scheduler?: { yield?: () => Promise<void> } }} */ (globalThis).scheduler;
  return typeof ordonnanceur?.yield === 'function' ? ordonnanceur.yield() : new Promise((resoudre) => {
    setTimeout(resoudre, 0);
  });
}

/**
 * Fait `action` pour chaque élément, en rendant la main dès qu'une tranche est pleine. La première tranche est faite tout de
 * suite : ce qu'on voit d'abord n'attend pas.
 * @template E
 * @param {Iterable<E>} elements
 * @param {(element: E, rang: number) => unknown} action
 * @param {{ tranche?: number, tantQue?: () => boolean }} [reglages] `tranche` en millisecondes ; `tantQue` : relu après chaque
 *   reprise, pour abandonner une vue que la personne a déjà quittée
 * @returns {Promise<boolean>} vrai si tout est fait
 */
export async function parTranches(elements, action, { tranche = 10, tantQue = () => true } = {}) {
  let rang = 0;
  let debut = performance.now();
  for (const element of elements) {
    // Avant l'élément, et non après : on ne cède pas pour rien à la fin. Page cachée, personne n'attend.
    if (performance.now() - debut >= tranche && document.visibilityState !== 'hidden') {
      await cederLaMain();
      if (!tantQue()) {
        return false;
      }
      debut = performance.now();
    }
    action(element, rang);
    rang += 1;
  }
  return true;
}

/**
 * Dit à la page si on la regarde : `data-cachee` sur la racine, que transitions.css lit pour suspendre toutes les animations, et
 * `prevenir`, pour ce qui tourne par minuterie. Le navigateur arrête déjà les images d'une page cachée ; ceci fait qu'au
 * retour, les animations reprennent où elles en étaient, sans saut.
 * @param {(cachee: boolean) => unknown} [prevenir] appelé tout de suite, puis à chaque changement
 * @returns {() => void} pour tout débrancher
 */
export function reposerSiCachee(prevenir = () => {}) {
  const racine = document.documentElement;
  const dire = () => {
    const cachee = document.visibilityState === 'hidden';
    if (cachee) {
      racine.dataset.cachee = '';
    } else {
      delete racine.dataset.cachee;
    }
    prevenir(cachee);
  };
  document.addEventListener('visibilitychange', dire);
  dire();
  return () => {
    document.removeEventListener('visibilitychange', dire);
    delete racine.dataset.cachee;
  };
}
