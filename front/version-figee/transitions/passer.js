// Changer d'écran en fondu : l'ancienne vue reste à l'écran jusqu'à ce que la nouvelle soit prête, puis l'une devient l'autre.
//
// L'image : le changement de décor au théâtre, mais filmé. Le navigateur photographie la scène, on change tout derrière la photo,
// puis la photo s'efface sur le nouveau décor. Personne ne voit la scène vide, et un objet présent dans les deux décors (une
// affiche) glisse de sa place d'avant à sa place d'après.
//
// C'est le navigateur qui filme (« View Transitions »). Ce module garantit le reste : le changement a TOUJOURS lieu, une seule
// fois, dans l'ordre des demandes, même si le navigateur ne sait pas filmer, si la page est cachée, si aucune image n'arrive, ou
// si une seconde demande arrive pendant la première.
//
// Le passage peut avoir un sens, `avancer` ou `revenir`. L'image : les pages d'un livre. La suivante vient de la droite, la
// précédente de la gauche, et l'on sait où l'on est sans lire de titre. En arabe, tout s'inverse, comme le livre.
//
// Il ne dépend pas du noyau : un site peut le prendre seul. Sa feuille de style est transitions.css.

/**
 * Un élément qu'on doit reconnaître d'une vue à l'autre. `avant` est dans la vue qu'on quitte, `apres()` le retrouve dans la
 * nouvelle ; si l'un des deux manque, l'autre apparaît ou s'efface sur place. `nom` est écrit dans le code, jamais tiré d'une
 * donnée : un seul élément le porte à la fois, il n'y a donc pas besoin d'un nom par œuvre.
 * @typedef {{ nom: string, avant?: Element | null, apres?: () => Element | null | undefined }} Partage
 */

/** @typedef {'avancer' | 'revenir'} Sens */
/**
 * Ce qu'on fait faire à un navigateur qui ne sait pas filmer ; voyager.js en donne un. `changer` rend une promesse, tenue quand la page a changé.
 * @typedef {(changer: () => Promise<void>, details: { partages: readonly Partage[], sens?: Sens }) => Promise<void>} Repli
 */

/** Le nom de partage qui désigne la partie de l'écran qui change : c'est elle, et non toute la page, qui prend le sens. */
export const VUE = 'vue';

const NOM = 'view-transition-name';
/** Ce que CSS lirait autrement qu'un nom. */
const RESERVES = new Set(['none', 'auto', 'root', 'match-element', 'inherit', 'initial', 'unset', 'revert', 'revert-layer', 'default']);

/** Le système de la personne accepte-t-il le mouvement ? Relu à chaque appel. */
export const mouvementPermis = () => !window.matchMedia('(prefers-reduced-motion: reduce)').matches;

/** @param {readonly Partage[]} partages */
function verifier(partages) {
  const vus = new Set();
  for (const { nom } of partages) {
    // Un nom répété, et le navigateur renonce à toute l'animation sans le dire à l'écran : autant le dire ici.
    if (typeof nom !== 'string' || !/^[a-z][a-z0-9-]*$/.test(nom) || RESERVES.has(nom) || vus.has(nom)) {
      throw new RangeError('Nom de partage : des minuscules, des chiffres et des tirets, une seule fois par passage, et pas un mot de CSS.');
    }
    vus.add(nom);
  }
}

/** Dit à la feuille de style ce qui se passe. @param {readonly Partage[]} partages @param {Sens | undefined} sens */
function annoncer(partages, sens) {
  const { dataset } = document.documentElement;
  // La feuille du site peut couper ses animations d'arrivée : le fondu les remplace.
  dataset.passage = '';
  delete dataset.sens;
  if (sens !== undefined) {
    dataset.sens = partages.some(({ nom }) => nom === VUE) ? `${sens} ${VUE}` : sens;
  }
}

/**
 * Prépare les passages d'une page ; une page n'en a qu'un.
 * @param {{ permis?: () => boolean, attente?: number, repli?: Repli }} [reglages] `permis` : relu à chaque passage, à brancher sur le bouton
 *   « Arrêter les animations » du site ; `attente` : combien de millisecondes laisser au navigateur pour photographier l'ancienne
 *   vue. Au-delà (panneau replié qui se dit visible, machine chargée), on change sans lui ; `repli` : `creerVoyage()` de voyager.js,
 *   pour un navigateur qui ne sait pas filmer. Sans lui, la page y change d'un coup.
 */
export function creerPassage({ permis = mouvementPermis, attente = 200, repli } = {}) {
  /** Termine le passage en cours, s'il y en a un, comme si personne n'avait filmé. */
  let finirLePrecedent = () => {};

  /**
   * Fait `changer` dans une transition si c'est possible et permis, tout de suite sinon. Une faute dans `changer` revient dans la
   * promesse, jamais ailleurs.
   * @param {() => unknown} changer change la page ; peut rendre une promesse, mais la page est figée tant qu'elle dure : charger avant
   * @param {{ partages?: readonly Partage[], direct?: boolean, sens?: Sens }} [reglages] `direct` : sans transition cette fois ;
   *   `sens` : par où l'on va ; un partage nommé « vue » limite ce mouvement à une partie de la page
   * @returns {Promise<void>} tenue quand la page a changé ; l'animation, elle, commence à peine
   */
  return function passer(changer, { partages = [], direct = false, sens } = {}) {
    verifier(partages);
    if (sens !== undefined && sens !== 'avancer' && sens !== 'revenir') {
      throw new RangeError('Sens d’un passage : « avancer » ou « revenir ».');
    }
    finirLePrecedent();
    finirLePrecedent = () => {};

    let applique = false;
    /** @type {(suite: Promise<unknown>) => void} */
    let tenir;
    const fait = new Promise((resoudre) => {
      tenir = resoudre;
    }).then(() => {});
    const appliquer = () => {
      if (!applique) {
        applique = true;
        tenir(new Promise((resoudre) => {
          resoudre(changer());
        }));
      }
      return fait;
    };
    const saitFilmer = typeof document.startViewTransition === 'function';
    if (direct || (!saitFilmer && !repli) || document.visibilityState === 'hidden' || !permis()) {
      return appliquer();
    }
    if (!saitFilmer && repli) {
      annoncer(partages, sens);
      return repli(appliquer, { partages, sens });
    }

    /** Les éléments qui portent un nom en ce moment. @type {Set<HTMLElement>} */
    const nommes = new Set();
    /** @param {Element | null | undefined} element @param {string} nom */
    const nommer = (element, nom) => {
      if (element) {
        const nomme = /** @type {HTMLElement} */ (element);
        // Posé par le CSSOM : la politique « style-src 'self' » refuse l'attribut style, pas cela.
        nomme.style.setProperty(NOM, nom);
        nommes.add(nomme);
      }
    };
    const rendreLesNoms = () => {
      for (const element of nommes) {
        element.style.removeProperty(NOM);
        if (element.getAttribute('style') === '') {
          element.removeAttribute('style');
        }
      }
      nommes.clear();
    };

    let fini = false;
    /** @type {ViewTransition | undefined} */
    let transition;
    const finir = () => {
      if (!fini) {
        fini = true;
        clearTimeout(minuterie);
        rendreLesNoms();
        transition?.skipTransition();
        // Au plus tard ici : celui qui attendait une image du navigateur n'en attend plus.
        appliquer();
      }
    };
    const minuterie = setTimeout(finir, attente);
    finirLePrecedent = finir;

    try {
      partages.forEach(({ nom, avant }) => nommer(avant, nom));
      annoncer(partages, sens);
      transition = document.startViewTransition(async () => {
        clearTimeout(minuterie);
        rendreLesNoms();
        await appliquer();
        if (!fini) {
          partages.forEach(({ nom, apres }) => nommer(apres?.(), nom));
        }
      });
      // Sautée, elle le dit dans trois promesses : ce n'est une faute pour personne.
      transition.ready.catch(() => {});
      transition.updateCallbackDone.catch(() => {});
      transition.finished.then(finir, finir);
    } catch {
      finir();
    }
    return fait;
  };
}
