// La pornographie, que ce catalogue ne montre pas. Wikidata la dit de quatre façons, et on les regarde toutes : l'identifiant d'un
// genre ou d'une classe (le plus sûr : il ne dépend ni de la langue, ni d'un nom qui manque), le nom d'un genre, le titre quand il ne
// laisse pas de doute, et une courte liste d'œuvres dont la fiche ne dit rien. Module pur.
//
// La limite retenue : tout ce que Wikidata range dans la pornographie, le film de sexe et le pinku eiga. L'érotisme, la sexploitation,
// l'animation « pour adultes » (au sens de Persepolis) et les documentaires sur le sujet restent. Le choix est au propriétaire du site.

import { motsDe } from '../../site/recherche.js';

/** Les genres et les classes pour adultes, relevés dans les fiches récupérées le 23/12/2026. */
const IDENTIFIANTS = new Set([
  // Pornographie et film pornographique, puis leurs variétés.
  'Q185529', 'Q16254232', 'Q433245', 'Q2000136', 'Q125719481', 'Q128145358', 'Q141693752', 'Q4373044', 'Q10505214', 'Q142087991',
  'Q20965835', 'Q3887864', 'Q140380310', 'Q2740356', 'Q1777448', 'Q128150456', 'Q3309896', 'Q142501085', 'Q2013521', 'Q142500833',
  'Q30927742', 'Q11237516', 'Q114051112', 'Q5520941', 'Q17379843', 'Q138020407',
  // Film de sexe, film pour adultes, blue film, stag film.
  'Q2275499', 'Q5193883', 'Q104177718', 'Q4930081', 'Q20649407',
  // Pinku eiga ; hentai.
  'Q1194365', 'Q172067', 'Q63011992',
]);

/** Des œuvres pour adultes dont la fiche n'a ni genre ni titre qui le dise à coup sûr. */
const OEUVRES = new Set(['Q39071377', 'Q116152848', 'Q106749453', 'Q16081862', 'Q50295880']);

const NOM = /\bporn(?!ochanchada)|\bhentai\b|\bpinku\b|\bfilms? de sexe\b|\b(?:films?|cinema|divertissement) pour adultes\b|\b(?:stag|blue) films?\b/;
/** « Poverty porn », « torture porn » : des façons de filmer, sans pornographie. */
const AU_FIGURE = /\b(?:poverty|torture|food|misery|ruin) porn\b/;
/** Un titre qui le dit même quand un genre dit autre chose (« parodie »). */
const TITRE = /\bxxx parod|\bporn parod|\bparodie porno|^not .+ xxx$/;
/** Des mots qui ne suffisent que si la fiche n'a aucun genre. « XXX » seul, ou « porn », ne prouve rien : des films s'appellent ainsi. */
const TITRE_SANS_GENRE = /\banal (?!kaatru)|\bgang ?bang|\bblowjobs?\b|\bcreampies?\b|\bcum ?(?:sluts?|dumpsters?)\b|\bsex orgy\b|\bmilfs?\b|\bbusty lesbians?\b/;

const simplifie = (texte) => motsDe(texte.replace(/['’-]/g, ' ')).join(' ');

/** Vrai si le nom d'un genre de Wikidata dit la pornographie. */
export function nomReserveAuxAdultes(nom) {
  const mots = simplifie(nom);
  return NOM.test(mots) && !AU_FIGURE.test(mots);
}

/** Vrai si une fiche (outils/wikidata/lecture.js), dont on donne aussi les noms connus des genres, est réservée aux adultes. */
export function estReserveeAuxAdultes({ q, genres, classes, titres, originaux }, nomsDesGenres) {
  if (OEUVRES.has(q) || [...genres, ...classes].some((id) => IDENTIFIANTS.has(id)) || nomsDesGenres.some(nomReserveAuxAdultes)) {
    return true;
  }
  return [...Object.values(titres), ...originaux].map(simplifie)
    .some((titre) => TITRE.test(titre) || (genres.length === 0 && TITRE_SANS_GENRE.test(titre)));
}
