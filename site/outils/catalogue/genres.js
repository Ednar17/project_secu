// Les genres du catalogue : une liste courte, en mots simples. Wikidata en a plus de mille, souvent très fins (« film de chasse
// au trésor ») ou nés d'une langue ; chacun se range ici d'après les mots de son nom. Module pur.

import { motsDe } from '../../site/recherche.js';

/** Chaque genre, et ce qu'un nom de Wikidata contient pour y entrer (sans accents ni majuscules). Un nom peut en dire deux. */
const REGLES = Object.freeze([
  ['action', /\baction\b|\bbuddy cop\b|\bgirls with guns\b|\bvigilante\b|\bcatastrophe\b/],
  ['arts martiaux', /\barts martiaux\b|\bmartial\b|\bkung fu\b|\bwuxia\b|\bchanbara\b|\bninja\b|\bsamourai/],
  ['aventure', /\baventures?\b|\badventure\b|\bpirates\b|\bcape et d epee\b|\bpeplum\b|\bepique\b|\btresor\b|\bsurvie\b/],
  ['biographie', /\bbiograph|\bbiopic\b/],
  ['comédie', /\bcomed|\bcomique|\bcomic|\bsitcom\b|\bparod|\bburlesque\b|\bhumour|\bhumoristique|\bsatir|\bslapstick\b/],
  ['drame', /\bdrama|\bdrame|\bdocudrame\b|\bmelodram|\bsoap opera\b|\btelenovela\b|\btrag(?:i|edi)/],
  // « Comédie érotique » est le nom que Wikidata donne à la comédie sur le sexe (« American Pie ») ; seule celle à l'italienne l'est.
  ['érotique', /(?<!\bcomedie )\beroti|\berotique (?:a )?l italienne\b|\bsexploitation\b|\becchi\b|\bpornochanchada\b/],
  ['espionnage', /\bespion|\bspy\b/],
  ['famille', /\bfamil|\benfants?\b|\bjeunesse\b|\bchildren/],
  ['fantastique', /\bfantas(?:y|tique)\b|\bsurnaturel|\bsupernatural\b|\bconte|\bvampire|\bfantome|\bmagique\b|\bloup garou\b/],
  ['film noir', /\bfilm noir\b|\bneo noir\b/],
  ['guerre', /\bguerre\b|\bwar\b|\bmilitaire\b|\bpartisans\b/],
  ['historique', /\bhistori|\bepoque\b|\bjidai ?geki\b|\bmoyen age\b|\bpeplum\b/],
  ['horreur', /\bhorr|\bslasher\b|\bzombie|\bgore\b|\bgiallo\b|\bfound footage\b|\bsatanique\b|\bvampire|\bmonstre|\bepouvante\b/],
  ['LGBT', /\blgbt|\blesbien|\bgay\b|\btransidentite\b/],
  ['musical', /\bmusical|\bmusique\b|\bmusic\b|\bconcert\b|\bdanse\b|\brockument/],
  ['mystère', /\benigme|\bmyster|\bwhodunit\b/],
  ['policier', /\bpolic|\bcrim|\bdetective|\bgangster|\bcasse\b|\benquete|\bproces\b|\bgiallo\b/],
  ['romance', /\broman(?:ce|ti)|\bamour\b/],
  ['science-fiction', /\bscience fiction\b|\bcyberpunk\b|\bdystopi|\bapocalyp|\bextraterrestre|\bspace opera\b|\bmecha\b|\bvoyage dans le temps\b/],
  ['sport', /\bsport|\bboxe\b|\bfootball\b|\bbasket/],
  ['super-héros', /\bsuper ?hero/],
  ['thriller', /\bthriller\b|\bsuspense\b/],
  ['western', /\bwestern/],
]);

/** Les genres du catalogue, dans l'ordre de l'alphabet : leur rang est leur bit dans l'index du serveur. */
export const GENRES = Object.freeze(REGLES.map(([genre]) => genre));

const simplifie = (nom) => motsDe(nom.replace(/['’-]/g, ' ')).join(' ');

/** Les genres du catalogue que dit le nom d'un genre de Wikidata ; aucun s'il n'en dit pas (« cinéma indépendant »). */
export function genresDuNom(nom) {
  const mots = simplifie(nom);
  return REGLES.filter(([, motif]) => motif.test(mots)).map(([genre]) => genre);
}

/** La forme que dit le nom d'un genre : animation, documentaire ou court métrage. */
export function formesDuNom(nom) {
  const mots = simplifie(nom);
  return [
    /\banim(?:e|es|ation)\b/.test(mots) && !/\blive\b/.test(mots) ? 'animation' : null,
    /\bdocument(?:aire|aires|ary)\b/.test(mots) && !/\bfaux\b|\bparod/.test(mots) ? 'documentaire' : null,
    /\bcourt metrage\b/.test(mots) ? 'court' : null,
  ].filter((forme) => forme !== null);
}
