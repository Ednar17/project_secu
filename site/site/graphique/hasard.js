// Un hasard qui se rejoue : la même graine donne la même suite, donc le même dessin, aujourd'hui et dans un an.
//
// L'image : un jeu de cartes mélangé une fois pour toutes. On ne sait pas ce qui va sortir, mais deux personnes qui ont le
// même paquet tirent les mêmes cartes. La graine est le numéro du paquet.
//
// Pour dessiner, jamais pour un secret : on devine la suite entière à partir de quelques tirages.

/** L'empreinte d'un texte, un entier de 32 bits : FNV-1a (RFC 9923), sur les unités du texte. @param {string} texte */
export function empreinte(texte) {
  let h = 0x811c9dc5;
  for (let i = 0; i < texte.length; i += 1) {
    h = Math.imul(h ^ texte.charCodeAt(i), 0x01000193);
  }
  return h >>> 0;
}

/**
 * Répand chaque bit d'un entier sur tous les autres (la fin de MurmurHash3) : après une empreinte, deux textes voisins
 * ne donnent plus deux nombres voisins.
 * @param {number} h
 */
export function disperser(h) {
  let x = h ^ (h >>> 16);
  x = Math.imul(x, 0x85ebca6b);
  x ^= x >>> 13;
  x = Math.imul(x, 0xc2b2ae35);
  return (x ^ (x >>> 16)) >>> 0;
}

/** Un rang de 0 à nombre − 1, toujours le même pour un même texte. @param {string} texte @param {number} nombre */
export const rangDe = (texte, nombre) => disperser(empreinte(texte)) % nombre;

/** Un tirage qui se rejoue (mulberry32 : 32 bits d'état). @param {number} graine */
export function hasard(graine) {
  let etat = graine;
  /** Un nombre de 0 (compris) à 1 (exclu). */
  const suivant = () => {
    etat = (etat + 0x6d2b79f5) | 0;
    let t = Math.imul(etat ^ (etat >>> 15), etat | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
  return {
    suivant,
    /** @param {number} min @param {number} max */
    nombre: (min, max) => min + (max - min) * suivant(),
    /** Les deux bornes comprises. @param {number} min @param {number} max */
    entier: (min, max) => min + Math.floor((max - min + 1) * suivant()),
    /** @template T @param {readonly T[]} liste @returns {T} */
    choix: (liste) => liste[Math.floor(suivant() * liste.length)],
    /** Vrai avec cette probabilité. @param {number} probabilite */
    vrai: (probabilite) => suivant() < probabilite,
  };
}
