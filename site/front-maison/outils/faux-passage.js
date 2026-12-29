// La transition de vue que le faux DOM n'a pas : `document.startViewTransition`, telle que la décrit CSS View Transitions 1
// (<https://drafts.csswg.org/css-view-transitions-1/>). Ici non plus, rien n'arrive tout seul : l'essai dit quand le navigateur
// photographie l'ancienne vue, quand il anime, quand il a fini. C'est ce qui permet d'essayer « une seconde navigation arrive
// pendant la première » à l'instant précis où elle gêne.

const refus = (nom, message) => Object.assign(new Error(message), { name: nom });

/** Pose la fausse transition sur `document`. `styles: true` est nécessaire au faux DOM. Rend de quoi la commander, et `retirer()`. */
export function installerUnFauxPassage(document) {
  const passages = [];

  /** Les noms posés sur des éléments de la page ; deux fois le même, et le navigateur renonce à animer. */
  const noms = () => [...document.querySelectorAll('*')].map((e) => e.style.getPropertyValue('view-transition-name')).filter((n) => n !== '');

  function demarrer(changer) {
    passages.findLast((p) => p.phase !== 'finie')?.sauter(refus('AbortError', 'une autre transition commence'));
    const promesses = {};
    const tenir = Object.fromEntries(['ready', 'updateCallbackDone', 'finished'].map((nom) => {
      let tenirCelleCi;
      promesses[nom] = new Promise((resoudre, rejeter) => {
        tenirCelleCi = { resoudre, rejeter };
      });
      return [nom, tenirCelleCi];
    }));
    const passage = {
      phase: 'demandee', avant: null, apres: null, saute: null,
      async changer() {
        if (passage.phase !== 'demandee') {
          return;
        }
        passage.phase = 'change';
        try {
          await changer();
          tenir.updateCallbackDone.resoudre();
        } catch (erreur) {
          tenir.updateCallbackDone.rejeter(erreur);
          passage.sauter(erreur);
          tenir.finished.rejeter(erreur);
          passage.phase = 'finie';
        }
      },
      sauter(raison) {
        if (passage.saute === null && passage.phase !== 'finie') {
          passage.saute = raison;
          tenir.ready.rejeter(raison);
          // Sautée, elle change la page quand même, un peu plus tard, et sans attendre d'image.
          Promise.resolve().then(passage.changer).then(() => {
            passage.phase = 'finie';
            tenir.finished.resoudre();
          });
        }
      },
      /** Le navigateur photographie l'ancienne vue, puis demande le changement, puis photographie la nouvelle. */
      async capturer() {
        passage.avant = noms();
        if (new Set(passage.avant).size < passage.avant.length) {
          passage.sauter(refus('InvalidStateError', 'deux éléments du même nom'));
        }
        await passage.changer();
        if (passage.saute === null) {
          passage.apres = noms();
          passage.phase = 'anime';
          tenir.ready.resoudre();
        }
      },
      async finir() {
        passage.phase = 'finie';
        tenir.finished.resoudre();
        await promesses.finished;
      },
    };
    passages.push(passage);
    if (document.visibilityState === 'hidden') {
      passage.sauter(refus('InvalidStateError', 'page cachée'));
    }
    return { ...promesses, skipTransition: () => passage.sauter(refus('AbortError', 'sautée')) };
  }

  document.startViewTransition = demarrer;
  document.visibilityState ??= 'visible';
  return {
    /** Toutes les transitions demandées, dans l'ordre. */
    passages,
    get dernier() {
      return passages[passages.length - 1];
    },
    noms,
    retirer() {
      delete document.startViewTransition;
    },
  };
}

/**
 * Donne au faux DOM ce qu'il n'a pas : une mise en page dictée par l'essai (`placer`), et des animations qu'il relève sans les
 * jouer. `place(element)` dit où en est un élément, animation comprise : comme dans un navigateur, un élément à mi-chemin
 * se mesure à mi-chemin.
 */
export function installerDesPlaces(Element, fenetre) {
  const places = new Map();
  const animations = [];
  const enRoute = (element) => animations.find((a) => a.element === element && !a.annulee && !a.finie);
  Object.assign(fenetre, { innerWidth: 850, innerHeight: 900 });
  Element.prototype.getBoundingClientRect = function mesurer() {
    const [left, top, width = 100, height = 100] = places.get(this) ?? [0, 0, 0, 0];
    const [dx, dy] = enRoute(this)?.decalage ?? [0, 0];
    return { left: left + dx, top: top + dy, width, height, right: left + dx + width, bottom: top + dy + height };
  };
  Element.prototype.animate = function animer(images, reglages) {
    const animation = { element: this, images, reglages, annulee: false, finie: false, decalage: [0, 0],
      cancel() {
        animation.annulee = true;
      } };
    animations.push(animation);
    return animation;
  };
  return { animations, placer: (element, ...place) => places.set(element, place), enRoute };
}
