// La synthèse sans modèle : les « pour » et les « contre » que les auteurs ont remplis eux-mêmes. Chaque phrase est du bon côté par construction,
// rien n'est deviné ni récrit. Il reste à choisir : les plus partagées d'abord, une seule fois chacune. Les filtres sont ceux de tout le module :
// avis.js écarte avant ce qui raconte l'intrigue ou parle d'autre chose, verifier.js relit après.

import { lireUnPoint } from '../../site/synthese-avis.js';
import { LIGNES } from './avis.js';
import { CITATIONS_MAX, CITATION_MIN } from './verifier.js';

/**
 * Le moins d'auteurs qui aient rempli un point, en plus des cinq avis lisibles que demande toute synthèse (AVIS_MIN). À un ou deux, « ce qu'en
 * disent les avis » serait la voix d'une ou deux personnes ; trois est le premier nombre où aucune ne fait la moitié du texte.
 */
export const AUTEURS_MIN = 3;

// Les petits mots, et ceux qui ne font que doser : « trop long » et « un peu long » disent la même chose, du même côté.
const VIDES = new Set(('a au aux avec beaucoup bien c ce ces cet cette d dans de des du elle en est et il ils j je l la le les leur leurs mais meme mon on ou par peu plus plutot '
  + 'pour qu que qui s sa se ses si son sont sur tout toute toutes tous tres trop un une vraiment y assez').split(' '));
const NEGATIONS = new Set('aucun aucune jamais manque ne n ni non pas rien sans'.split(' '));

const plier = (texte) => texte.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().replace(/œ/g, 'oe').split(/[^\p{L}\p{N}]+/u).filter((m) => m !== '');

/** Ce qu'une ligne dit : ses mots qui comptent, sans accent ni pluriel, et si elle nie. */
function sensDe(ligne) {
  const mots = plier(ligne);
  const pleins = mots.filter((m) => !VIDES.has(m) && !NEGATIONS.has(m)).map((m) => (m.length > 3 ? m.replace(/[sx]$/, '') : m));
  return { nie: mots.some((m) => NEGATIONS.has(m)), mots: new Set(pleins.length > 0 ? pleins : [mots.join(' ')]) };
}

/** Les mêmes mots, ou deux mots communs au moins et la moitié de tous ; jamais une phrase et sa négation. Au moindre doute, deux idées. */
function seRejoignent(a, b) {
  const communs = [...a.mots].filter((m) => b.mots.has(m)).length;
  const tous = a.mots.size + b.mots.size - communs;
  return a.nie === b.nie && (communs === tous || (communs >= 2 && communs * 2 >= tous));
}

/** Vrai si deux phrases disent la même idée (voir seRejoignent). */
export const memeIdee = (a, b) => seRejoignent(sensDe(a), sensDe(b));

/** La ligne d'une sorte dans un avis, ou null si elle est vide ou ne pourrait pas s'afficher. La dernière : le texte d'un avis peut en imiter une. */
function ligneDe(texte, debut) {
  const ligne = texte.split('\n').filter((l) => l.startsWith(debut)).at(-1)?.slice(debut.length) ?? '';
  return ligne.length < CITATION_MIN || lireUnPoint(ligne) === null ? null : ligne;
}

/** Les idées d'un côté, les plus partagées d'abord ; à égalité, celles des avis les plus nets. Chacune dans les mots du plus net des siens. */
function choisir(lignes) {
  const idees = [];
  for (const ligne of lignes) {
    const sens = sensDe(ligne.citation);
    const deja = idees.find((idee) => seRejoignent(idee.sens, sens));
    if (deja === undefined) {
      idees.push({ ...ligne, sens, voix: 1 });
    } else {
      deja.voix += 1;
    }
  }
  return idees.sort((a, b) => b.voix - a.voix).slice(0, CITATIONS_MAX);
}

async function resumer({ avis }) {
  const [pour, contre] = [LIGNES.pour, LIGNES.contre].map((debut) => avis
    .map(({ note, texte }, i) => ({ note, avis: i + 1, citation: ligneDe(texte, debut) })).filter((l) => l.citation !== null));
  if (new Set([...pour, ...contre].map((l) => l.avis)).size < AUTEURS_MIN) {
    return { forts: [], faibles: [] };
  }
  // Avec son début (« Le pour : »), pour que verifier.js reprenne cette ligne, et non une phrase de l'avis qui commence pareil.
  const nommer = (idees, debut) => idees.map(({ avis: numero, citation }) => ({ avis: numero, citation: debut + citation }));
  return { forts: nommer(choisir(pour.sort((a, b) => b.note - a.note)), LIGNES.pour), faibles: nommer(choisir(contre.sort((a, b) => a.note - b.note)), LIGNES.contre) };
}

export const AUTEURS = Object.freeze({ nom: 'auteurs', version: 1, demonstration: false, gratuit: true, resumer });
