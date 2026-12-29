// L'écran que le faux DOM n'a pas : la cadence des images, la taille et la visibilité des éléments, les préférences du
// système et les couleurs de la feuille de style. Ici, rien n'arrive tout seul : l'essai tient la manette.

/** Pose le faux écran à la place des fonctions du navigateur. Rend de quoi le commander, et `retirer()`. */
export function installerUnFauxEcran({ densite = 1 } = {}) {
  const demandes = new Map();
  const reponses = new Map();
  const styles = new Map();
  const vivants = new Set();
  let numero = 0;
  let instant = 1000;

  class Guetteur {
    constructor(prevenir) {
      this.prevenir = prevenir;
      this.cibles = new Set();
      vivants.add(this);
    }

    observe(cible) {
      this.cibles.add(cible);
    }

    disconnect() {
      this.cibles.clear();
      vivants.delete(this);
    }
  }
  class FauxResizeObserver extends Guetteur {}
  class FauxIntersectionObserver extends Guetteur {}

  const prevenir = (Sorte, target, details) => {
    for (const guetteur of [...vivants].filter((g) => g instanceof Sorte && g.cibles.has(target))) {
      guetteur.prevenir([{ target, ...details }], guetteur);
    }
  };

  /** Une question de feuille de style, la même pour tous ceux qui la posent. */
  const demanderAuSysteme = (question) => {
    if (!reponses.has(question)) {
      const ecouteurs = new Set();
      reponses.set(question, {
        matches: false,
        ecouteurs,
        addEventListener: (_type, ecouteur, { signal } = {}) => {
          ecouteurs.add(ecouteur);
          signal?.addEventListener('abort', () => ecouteurs.delete(ecouteur));
        },
        removeEventListener: (_type, ecouteur) => ecouteurs.delete(ecouteur),
      });
    }
    return reponses.get(question);
  };

  const faux = {
    requestAnimationFrame: (action) => {
      numero += 1;
      demandes.set(numero, action);
      return numero;
    },
    cancelAnimationFrame: (n) => demandes.delete(n),
    ResizeObserver: FauxResizeObserver,
    IntersectionObserver: FauxIntersectionObserver,
    matchMedia: demanderAuSysteme,
    devicePixelRatio: densite,
    getComputedStyle: (element) => ({ getPropertyValue: (nom) => styles.get(element)?.[nom] ?? '' }),
  };
  const lieux = [...new Set([globalThis, globalThis.window ?? globalThis])];
  const avant = lieux.map((lieu) => Object.keys(faux).map((nom) => [nom, Object.getOwnPropertyDescriptor(lieu, nom)]));
  for (const lieu of lieux) {
    for (const [nom, value] of Object.entries(faux)) {
      Object.defineProperty(lieu, nom, { value, configurable: true, writable: true });
    }
  }

  return {
    /** Combien d'images sont demandées en ce moment : 0 quand rien ne bouge. */
    demandes: () => demandes.size,
    /** Combien de guetteurs (taille, visibilité) sont encore branchés. */
    guetteurs: () => vivants.size,
    /** Laisse passer des images, `ms` millisecondes chacune. Rend combien de fois la page en avait demandé une. */
    passer(combien = 1, ms = 1000 / 60) {
      let servies = 0;
      for (let k = 0; k < combien; k += 1) {
        instant += ms;
        const actions = [...demandes.values()];
        demandes.clear();
        servies += actions.length;
        actions.forEach((action) => action(instant));
      }
      return servies;
    },
    mesurer: (element, width, height) => prevenir(FauxResizeObserver, element, { contentRect: { width, height } }),
    montrer: (element, isIntersecting = true) => prevenir(FauxIntersectionObserver, element, { isIntersecting }),
    styler: (element, proprietes) => styles.set(element, proprietes),
    repondre(question, matches) {
      const reponse = demanderAuSysteme(question);
      reponse.matches = matches;
      [...reponse.ecouteurs].forEach((ecouteur) => ecouteur({ matches }));
    },
    /** Le zoom, ou une fenêtre qui passe sur un autre écran : la finesse change, et la question « est-ce toujours N ? » répond non. */
    zoomer(points) {
      const question = `(resolution: ${globalThis.devicePixelRatio}dppx)`;
      lieux.forEach((lieu) => {
        lieu.devicePixelRatio = points;
      });
      this.repondre(question, false);
    },
    retirer() {
      lieux.forEach((lieu, i) => avant[i].forEach(([nom, descripteur]) => {
        delete lieu[nom];
        if (descripteur !== undefined) {
          Object.defineProperty(lieu, nom, descripteur);
        }
      }));
    },
  };
}
