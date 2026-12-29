// L'affiche typographique d'une œuvre, dessinée en CSS : aucune image, aucune affiche reprise (droits d'auteur).
// Sa palette, sa composition abstraite, ses initiales et la taille de son titre sont tirées du titre, toujours les
// mêmes pour un même titre. Module sans DOM, essayé par `node --test`.
//
// Les classes de dessin : la page ne pose jamais de style en ligne, ni par attribut ni par script. Une teinte, une
// composition d'affiche, la taille d'un titre, le ton d'un genre ou la longueur d'une jauge sont des classes,
// toutes définies dans styles.css (un essai le vérifie) : teinte-0 à teinte-35, ecart-0 à ecart-5, compo-0 à
// compo-11, pos-0 à pos-3, tour-0 à tour-3, affiche-titre-1 à affiche-titre-5, ton-rose…, part-0 à part-100.

/** Empreinte FNV-1a sur 32 bits des unités du texte : un entier positif, stable d'un navigateur à l'autre. */
export function empreinte(texte) {
  let h = 0x811c9dc5;
  for (let i = 0; i < texte.length; i += 1) {
    h ^= texte.charCodeAt(i);
    h = Math.imul(h, 0x01000193) >>> 0;
  }
  return h >>> 0;
}

/**
 * Un tirage de 0 à n − 1 tiré du titre. Le sel sépare les tirages, et le brassage final (celui de MurmurHash3)
 * mêle tous les bits de l'empreinte : sans lui, les bits du bas de FNV-1a, les seuls qu'un petit modulo lit,
 * donneraient des tirages presque liés d'un sel à l'autre, et des teintes regroupées.
 */
function tirage(titre, sel, n) {
  let h = empreinte(`${titre}\u0000${sel}`);
  h ^= h >>> 16;
  h = Math.imul(h, 0x85ebca6b);
  h ^= h >>> 13;
  h = Math.imul(h, 0xc2b2ae35);
  h ^= h >>> 16;
  return (h >>> 0) % n;
}

/** La teinte de l'affiche, de 0 à 359 degrés. */
export function teinte(titre) {
  return tirage(titre, 'teinte', 360);
}

// Mots qu'on saute pour les initiales : articles, prépositions et liaisons courants en français et en anglais.
const MOTS_VIDES = new Set([
  'le', 'la', 'les', 'l', 'un', 'une', 'des', 'de', 'du', 'd', 'à', 'a', 'au', 'aux', 'et', 'en', 'pour',
  'the', 'an', 'of', 'and',
]);

/** Une ou deux initiales en capitales, tirées des premiers mots qui comptent du titre. */
export function initiales(titre) {
  const mots = titre
    .replace(/[’‘']/g, ' ')
    .split(/[^\p{L}\p{N}]+/u)
    .filter((m) => m.length > 0);
  const utiles = mots.filter((m) => !MOTS_VIDES.has(m.toLowerCase()));
  const choisis = (utiles.length > 0 ? utiles : mots).slice(0, 2);
  return choisis.map((m) => String.fromCodePoint(m.codePointAt(0)).toLocaleUpperCase('fr')).join('');
}

/** L'écart entre deux teintes d'affiche, en degrés : 36 teintes, une classe chacune. */
export const PAS_DE_TEINTE = 10;
export const NOMBRE_DE_TEINTES = 360 / PAS_DE_TEINTE;

/** La classe de la teinte tirée du titre : teinte-0 (0 degré) à teinte-35 (350 degrés). */
export function classeDeTeinte(titre) {
  return `teinte-${Math.round(teinte(titre) / PAS_DE_TEINTE) % NOMBRE_DE_TEINTES}`;
}

/** Le nombre de tailles du titre composé sur une affiche : affiche-titre-1 (la plus grande) à affiche-titre-5. */
export const TAILLES_DE_TITRE = 5;

// Les seuils, en caractères : la longueur du titre entier, puis celle de son plus long mot (au-delà du dernier
// seuil, la plus petite taille).
const SEUILS_DU_TITRE = Object.freeze([9, 15, 22, 30]);
const SEUILS_DU_MOT = Object.freeze([6, 8, 10, 12]);

function rangDansLesSeuils(n, seuils) {
  const rang = seuils.findIndex((s) => n <= s);
  return rang === -1 ? seuils.length + 1 : rang + 1;
}

/**
 * La taille du titre composé sur une affiche : plus petite quand le titre est long, et quand son plus long mot
 * l'est, pour qu'un mot tienne sur une ligne de l'affiche. Les mots se coupent aux espaces et aux traits d'union.
 */
export function classeDeTitre(titre) {
  const mots = titre.split(/[\s\u2010\u2011-]+/u).filter((m) => m.length > 0);
  const total = Array.from(titre.trim()).length;
  const plusLong = Math.max(0, ...mots.map((m) => Array.from(m).length));
  const rang = Math.max(rangDansLesSeuils(total, SEUILS_DU_TITRE), rangDansLesSeuils(plusLong, SEUILS_DU_MOT));
  return `affiche-titre-${rang}`;
}

/** Les compositions abstraites d'une affiche : compo-0 à compo-11 (soleil rayé, cible, rayons, diagonales…). */
export const COMPOSITIONS = 12;
/** L'écart entre la teinte principale d'une affiche et la seconde, en degrés : ecart-0 à ecart-5. */
export const ECARTS = Object.freeze([35, 75, 120, 160, 200, 250]);
/** Les positions du motif (pos-0 à pos-3) et ses orientations (tour-0 à tour-3). */
export const POSITIONS = 4;
export const ORIENTATIONS = 4;

/**
 * Toutes les classes de l'affiche d'un titre, toujours les mêmes pour un même titre : sa teinte, l'écart de sa
 * seconde teinte, sa composition, la position et l'orientation du motif, la taille du titre.
 */
export function classesDAffiche(titre) {
  return [
    classeDeTeinte(titre),
    `ecart-${tirage(titre, 'ecart', ECARTS.length)}`,
    `compo-${tirage(titre, 'composition', COMPOSITIONS)}`,
    `pos-${tirage(titre, 'position', POSITIONS)}`,
    `tour-${tirage(titre, 'orientation', ORIENTATIONS)}`,
    classeDeTitre(titre),
  ];
}

/** Vrai si un titre original se compose en colonne sur l'affiche : un titre en chinois, en japonais ou en coréen. */
export function titreEnColonne(texte) {
  return /[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}\p{Script=Hangul}]/u.test(texte);
}

/** Les huit tons nommés des genres, chacun une classe (ton-rose…), définis pour les deux thèmes. */
export const TONS = Object.freeze(['rose', 'corail', 'ambre', 'lime', 'turquoise', 'cyan', 'bleu', 'violet']);

export const TONS_DES_GENRES = Object.freeze({
  action: 'corail', animation: 'ambre', aventure: 'turquoise', comédie: 'lime', 'comédie dramatique': 'ambre',
  drame: 'violet', espionnage: 'bleu', fantastique: 'cyan', guerre: 'corail', historique: 'ambre', horreur: 'lime',
  musical: 'rose', mystère: 'bleu', policier: 'cyan', romance: 'rose', satire: 'turquoise',
  'science-fiction': 'cyan', sport: 'turquoise', thriller: 'bleu', western: 'corail',
});

/** La classe du ton d'un genre : celui de la liste, sinon un ton tiré du nom (un genre nouveau a quand même le sien). */
export function classeDeTon(genre) {
  const ton = Object.hasOwn(TONS_DES_GENRES, genre) ? TONS_DES_GENRES[genre] : TONS[empreinte(genre) % TONS.length];
  return `ton-${ton}`;
}

/** Le nombre de parts d'une jauge : part-0 (vide) à part-100 (pleine), au centième près. */
export const PARTS = 100;

/** La classe d'une part entre 0 et 1 (barre, jauge, anneau) ; une valeur hors de l'intervalle y est ramenée. */
export function classeDePart(part) {
  const p = Number.isFinite(part) ? Math.min(1, Math.max(0, part)) : 0;
  return `part-${Math.round(p * PARTS)}`;
}
