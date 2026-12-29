// Après un changement d'écran : la place dans la page, le focus, et ce qu'entend une personne qui ne voit pas l'écran.
//
// L'image : descendre d'un train. L'ancien quai a disparu ; il faut poser les pieds quelque part (le focus), savoir où l'on est
// (le titre, ou l'annonce), et retrouver sa place si l'on revient. Un navigateur le fait quand on change de page ; quand c'est
// la page qui se change elle-même, personne ne le fait à sa place.

/**
 * À appeler dans le changement lui-même (passer.js), quand la nouvelle vue est en place : la photo de l'arrivée est alors prise
 * au bon endroit.
 * @param {{ place?: number, focus?: HTMLElement | null }} [ou] `place` : le défilement, en points ; `focus` : ce qui le reçoit, en
 *   général le titre de la vue, que le lecteur d'écran lit aussitôt
 */
export function arriver({ place, focus } = {}) {
  if (place !== undefined) {
    // D'un coup, même si la feuille de style demande de défiler en douceur : on change d'endroit, on ne s'y promène pas.
    window.scrollTo({ top: place, left: 0, behavior: 'instant' });
  }
  if (focus) {
    focus.focus({ preventScroll: true });
    if (document.activeElement !== focus && !focus.hasAttribute('tabindex')) {
      // Un titre ne reçoit pas le focus de lui-même. « -1 » : par le script, jamais par la touche Tab.
      focus.setAttribute('tabindex', '-1');
      focus.focus({ preventScroll: true });
    }
  }
}

/**
 * Pour une vue qui change sans que le focus bouge : une zone d'état, lue quand elle change. À créer au démarrage : une zone qui
 * arrive en même temps que son texte n'est souvent pas lue. Des onglets n'en ont pas besoin, leur état se lit déjà.
 * @param {string} classe celle qui, dans le site, cache à l'œil sans cacher au lecteur d'écran
 * @returns {(texte: string) => void}
 */
export function creerAnnonceur(classe) {
  const zone = document.createElement('p');
  zone.setAttribute('role', 'status');
  zone.className = classe;
  document.body.append(zone);
  return (texte) => {
    // Le même texte ne serait pas un changement : une espace insécable en fait un, qui ne se lit pas.
    zone.textContent = zone.textContent === texte ? `${texte}\u00a0` : texte;
  };
}

/**
 * La place où l'on en était dans chaque page de l'historique, le temps de la visite. À n'employer que si la vue change après le
 * navigateur (« hashchange ») : lui remet la place aussitôt, sur l'ancienne vue. À créer au démarrage.
 */
export function creerPlaces() {
  /** @type {Map<string, number>} */
  const places = new Map();
  /** Marque l'entrée courante de l'historique, sans toucher à ce que le site y a rangé. */
  const marquer = () => {
    const marque = String(Math.random());
    history.replaceState({ ...history.state, placeDansLaPage: marque }, '');
    return marque;
  };
  /** @param {ScrollRestoration} qui */
  const confier = (qui) => {
    history.scrollRestoration = qui;
  };
  confier('manual');
  // Au rechargement, ou au retour d'un autre site, c'est au navigateur de rendre la place.
  window.addEventListener('pagehide', () => confier('auto'));
  window.addEventListener('pageshow', () => confier('manual'));
  let courante = marquer();
  return {
    /**
     * À appeler une fois par changement d'adresse, avant de changer la page. `retour` : la personne est venue par « Précédent » ou
     * « Suivant », et `place` est le défilement qu'elle y avait ; sinon c'est une page neuve, qui commence en haut.
     */
    changer() {
      places.set(courante, window.scrollY);
      const connue = history.state?.placeDansLaPage;
      const retour = typeof connue === 'string';
      courante = retour ? connue : marquer();
      return { retour, place: places.get(courante) ?? 0 };
    },
  };
}
