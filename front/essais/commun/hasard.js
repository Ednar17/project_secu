// Un hasard qui se rejoue : la même graine donne la même suite. Un essai qui échoue dit sa graine, et on le rejoue.

/** Générateur « mulberry32 » : 32 bits d'état, bien assez pour tirer des cas d'essai (jamais pour de la sécurité). */
export function creerHasard(graine) {
  let etat = graine >>> 0;
  const suivant = () => {
    etat = (etat + 0x6d2b79f5) >>> 0;
    let t = etat;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
  const entier = (min, max) => min + Math.floor(suivant() * (max - min + 1));
  return {
    entier,
    /** Vrai avec la probabilité donnée. */
    chance: (p) => suivant() < p,
    choisir: (liste) => liste[entier(0, liste.length - 1)],
    /** Une copie de la liste, mélangée (Fisher-Yates). */
    melanger: (liste) => {
      const copie = [...liste];
      for (let i = copie.length - 1; i > 0; i -= 1) {
        const j = entier(0, i);
        [copie[i], copie[j]] = [copie[j], copie[i]];
      }
      return copie;
    },
  };
}
