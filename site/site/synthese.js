// La note commune d'une œuvre, à partir des scores que d'autres lui ont donnés. Module pur, sans DOM : le serveur s'en sert
// pour ranger le catalogue, la page pour écrire le calcul. Essayé par tests/synthese.test.js. La règle, en entier :
//   1. chaque score est ramené sur 100 (8,2 sur 10 donne 82 ; 3,5 sur 5 donne 70), arrondi à l'entier ;
//   2. seuls les sites et les publications connus ont une voix, et une seule : leur relevé le plus récent. Un critique seul se lit,
//      sans compter : les sites qui rassemblent la presse le comptent déjà ;
//   3. la note commune est la moyenne simple de ces voix ; il en faut deux au moins, sinon il n'y en a pas. TVmaze n'y pèse qu'une
//      demi-voix : elle ne dit jamais combien ont voté, et la règle des AVIS_MIN avis ne peut pas s'y vérifier. Relevée chez elle, à jour et
//      avec son lien, elle peut aussi se montrer seule : c'est alors sa note, dite d'une source, sans accord ni écart ;
//      une source à compte (Trakt, TMDB) n'a de voix que si le propriétaire du site l'a ouverte (reglages.js) ;
//   4. ce qui n'est pas une moyenne de notes (un pourcentage d'avis favorables, une lettre, une mention) se lit, et ne compte pas ;
//   5. TMDB s'affiche à part (`aPart`) et n'entre jamais dans la moyenne, quel que soit le réglage : ses conditions interdisent l'œuvre dérivée.

import { REGLAGES } from './reglages.js';

/** Le nombre de sources qu'il faut pour une note. */
export const SOURCES_MIN = 2;
/** Un score que Wikidata dit tiré de moins d'avis que cela ne compte pas. */
export const AVIS_MIN = 4;
/** L'écart, en points, jusqu'où l'on dit les sources à l'unisson, puis nuancées ; au-delà, c'est un débat. */
export const ECARTS_D_ACCORD = Object.freeze({ accord: 10, nuance: 20 });
/** Le plus de scores lus pour une œuvre. */
const SCORES_MAX = 40;

const PRESSE = 'critiques de presse';
const PUBLIC = 'public';
const ROTTEN = 'Q105584';
const METACRITIC = 'Q150248';
const PART_DES_FAVORABLES = 'Q108403393';
const NOTE_MOYENNE = 'Q108403540';
/**
 * Comment une note a été faite, d'après Wikidata, quand elle compte : Rotten Tomatoes et Metacritic ont aussi une note du public sous
 * le même nom, et l'une ne doit pas passer pour l'autre. Une méthode qu'on ne reconnaît pas ne compte pas ; une méthode absente, si.
 */
const METHODES = Object.freeze({ [ROTTEN]: [NOTE_MOYENNE], [METACRITIC]: ['Q106515043'] });
/** Pour les autres sources : moyenne, moyenne pondérée, critique, critique d'utilisateur, « cite IMDb ». */
const METHODES_COURANTES = Object.freeze([NOTE_MOYENNE, 'Q202785', 'Q107218751', 'Q80698083', 'Q80700183', 'Q103598310']);

/**
 * Les sources dont on connaît la nature, et l'échelle quand Wikidata oublie de l'écrire. Celles de VOIX comptent aussi, si leur
 * échelle est écrite ; la page ne dit alors pas qui y note.
 */
export const SOURCES_CONNUES = Object.freeze({
  [ROTTEN]: { nature: PRESSE, echelle: 10 },
  [METACRITIC]: { nature: PRESSE, echelle: 100 },
  Q1822317: { nature: PRESSE, echelle: null }, // Lexikon des internationalen Films
  Q477809: { nature: PRESSE, echelle: null }, // AllMovie
  Q37312: { nature: PUBLIC, echelle: 10 }, // IMDb
  Q18709181: { nature: PUBLIC, echelle: null }, // Letterboxd
  Q2972775: { nature: 'public des salles', echelle: null }, // CinemaScore
  Q1202529: { nature: 'commission de spécialistes', echelle: null }, // Deutsche Film- und Medienbewertung
  // Celles qui ne passeront pas par Wikidata (outils/sources/), sous leur nom de code.
  tvmaze: { nature: PUBLIC, echelle: 10 },
  trakt: { nature: PUBLIC, echelle: 10 },
  tmdb: { nature: PUBLIC, echelle: 10 },
});

/** Ce que pèse une voix, quand ce n'est pas 1. */
export const POIDS = Object.freeze({ tvmaze: 0.5 });
/** Les sources qui peuvent se montrer seules. */
const SEULES = Object.freeze(['tvmaze']);
/** Les voix qui se lisent à part, sans jamais entrer dans un calcul. */
const A_PART = Object.freeze(['tmdb']);

/**
 * Les autres sites et publications qui ont une voix, et son nom : deux éléments de Wikidata pour le même journal n'en font qu'une.
 * Une liste fermée, tirée des sources relevées le 23/12/2026. N'y sont pas : les personnes (Roger Ebert…), les magasins en ligne, qui
 * notent un produit (Amazon, App Store…), et les éléments trop vagues (« public », « blogue »). Une source nouvelle attend qu'on l'y mette.
 */
const VOIX = Object.freeze({
  // Sites de cinéma et de séries, où le public ou une rédaction note.
  Q31165: 'Allociné', Q16630183: 'SensaCine', Q9583664: 'AdoroCinema', Q6065124: 'Beyazperde', Q1415290: 'Filmstarts',
  Q123434360: 'nientepopcorn', Q2389071: 'Kinopoisk', Q5299559: 'Douban', Q112180497: 'Anime-Planet', Q56193019: 'AniDB', Q15065727: 'CineMagia',
  Q833424: 'Port.hu', Q3866547: 'Movieplayer.it', Q3841788: 'Mymovies.it', Q28944146: 'FilmTv.it', Q11513249: 'eiga.com', Q2638147: 'FilmAffinity',
  Q97065088: 'FilmVandaag', Q124305401: 'Moviefone', Q6926887: 'Moviefone', Q59315430: 'JustWatch', Q693730: 'Mubi', Q2158761: 'MovieMeter',
  Q64015313: 'WMOOV', Q16676060: 'SensCritique', Q1951172: 'Moviepilot', Q1142035: 'Crunchyroll', Q485639: 'Naver', Q111803605: 'Kino.de',
  Q28705482: 'KinoBaza', Q122168079: 'MyShows', Q101516370: 'Kinorium', Q3561957: 'ČSFD', Q5449163: 'Filmow',
  Q84591894: 'trakt', Q20828898: 'tmdb',
  // Publications.
  Q30588211: 'RogerEbert.com', Q117741407: 'Écran large', Q11148: 'The Guardian', Q5614018: 'The Guardian', Q115288799: 'UK Film Review',
  Q5448974: 'Film Threat', Q86539898: 'The Review Geek', Q16927792: 'Dread Central', Q21084015: 'Critikat', Q207708: 'IGN', Q1122760: 'Empire',
  Q33511: 'Rolling Stone', Q43359: 'MTV', Q1092398: 'Cinema', Q3476447: 'Screen International', Q7764640: 'The Skinny', Q2657609: 'Time Out',
  Q105452279: 'Daily Express', Q142348: 'Le Parisien', Q377629: 'Télérama', Q501461: 'Le Journal du dimanche', Q3068228: 'Femme actuelle',
  Q3553009: 'VSD', Q1230298: 'La Croix', Q3546543: 'Télé-Loisirs', Q947770: 'Closer', Q770596: 'L’Express', Q3562152: 'Voici',
  Q130706: 'Première', Q1044328: 'Le Nouvel Obs', Q7245532: '20 Minutes', Q214683: 'TF1', Q3546596: 'Télécâble Sat Hebdo',
});

/** Le nom de la voix d'une source ; null si elle n'en a pas. */
function voixDe(par) {
  if (Object.hasOwn(SOURCES_CONNUES, par)) {
    return par;
  }
  return Object.hasOwn(VOIX, par) ? VOIX[par] : null;
}

/** Pourquoi un score se lit sans compter. */
export const MOTIFS = Object.freeze({
  part: 'C’est la part d’avis favorables, pas une moyenne de notes.',
  lettre: 'C’est une lettre : aucune conversion sûre vers une note sur 100.',
  mots: 'C’est une mention, pas une note.',
  peu: `Moins de ${AVIS_MIN} avis : trop peu pour compter.`,
  echelle: 'Wikidata ne dit pas sur combien cette note est donnée.',
  anonyme: 'Wikidata ne dit pas qui a donné cette note.',
  illisible: 'Cette note ne se lit pas comme les autres de la même source.',
  methode: 'Cette note est faite autrement que celle que l’on retient pour cette source : par son public, par exemple.',
  voix: 'Ce n’est ni un site ni une publication que l’on connaît : l’avis d’une seule personne, par exemple.',
  apart: 'Cette note se lit à part : les conditions de sa source n’en permettent pas la moyenne avec d’autres.',
  reserve: 'Cette source ne compte pas encore : ses conditions d’usage restent à régler avec elle.',
});

/** Une source à compte dont le propriétaire du site n'a pas ouvert la voix. */
const reservee = (voix, reglages) => Object.hasOwn(reglages, voix) && reglages[voix].compter !== true;

const NOMBRE = '([0-9]{1,3}(?:[.,][0-9]{1,3})?)';
const SUR = new RegExp(`^${NOMBRE} ?/ ?(4|5|10|20|100)$`);
const SEUL = new RegExp(`^${NOMBRE}$`);

const refus = (motif) => ({ valeur: null, motif });

function lireNombre(note, par) {
  const sur = SUR.exec(note);
  if (sur !== null) {
    return { x: Number(sur[1].replace(',', '.')), echelle: Number(sur[2]) };
  }
  const seul = SEUL.exec(note);
  return seul === null ? null : { x: Number(seul[1].replace(',', '.')),
    echelle: Object.hasOwn(SOURCES_CONNUES, par) ? SOURCES_CONNUES[par].echelle : null };
}

/** Un score { note, par, methode, nombre }, ramené sur 100 : { valeur, motif }, l'un des deux est null. */
export function versCent({ note, par, methode = null, nombre = null }, reglages = REGLAGES) {
  if (typeof note !== 'string') {
    return refus('illisible');
  }
  if (typeof par !== 'string') {
    return refus('anonyme');
  }
  if (A_PART.includes(voixDe(par))) {
    return refus('apart');
  }
  if (methode === PART_DES_FAVORABLES || /^[0-9]{1,3}(?:[.,][0-9]+)? ?%$/.test(note)) {
    return refus('part');
  }
  if (/^[A-F][+\-\u2013\u2212]?$/.test(note)) {
    return refus('lettre');
  }
  const lu = lireNombre(note, par);
  if (lu === null) {
    return refus(/^\p{L}{3,}(?: \p{L}{3,})*$/u.test(note) ? 'mots' : 'illisible');
  }
  if (lu.echelle === null) {
    return refus('echelle');
  }
  // Metacritic note en entiers sur 100 : une décimale, ou une autre échelle, vient d'ailleurs (la note de ses lecteurs).
  if (lu.x > lu.echelle || (par === METACRITIC && (lu.echelle !== 100 || !Number.isInteger(lu.x)))) {
    return refus('illisible');
  }
  if (methode !== null && methode !== par && !(Object.hasOwn(METHODES, par) ? METHODES[par] : METHODES_COURANTES).includes(methode)) {
    return refus('methode');
  }
  // La moyenne de Rotten Tomatoes est sur 10. Sur 100, c'est sa part d'avis favorables, sauf mention contraire ; sur 5, la note du public.
  if (par === ROTTEN && lu.echelle !== 10 && !(lu.echelle === 100 && methode === NOTE_MOYENNE)) {
    return refus(lu.echelle === 100 ? 'part' : 'illisible');
  }
  if (Number.isInteger(nombre) && nombre < AVIS_MIN) {
    return refus('peu');
  }
  const voix = voixDe(par);
  if (voix === null || reservee(voix, reglages)) {
    return refus(voix === null ? 'voix' : 'reserve');
  }
  return { valeur: Math.round((lu.x / lu.echelle) * 100), motif: null };
}

/** Les mots de l'accord, écrits une fois pour la fiche, sa légende et la page « Le barème ». */
export const MOTS_DE_L_ACCORD = Object.freeze({ accord: 'Tout le monde est d’accord', nuance: 'Avis nuancés', desaccord: 'Ça fait débat' });

/** L'accord entre des sources, d'après l'écart en points entre la plus sévère et la plus généreuse. */
export function direLAccord(ecart) {
  const code = ecart <= ECARTS_D_ACCORD.accord ? 'accord' : ecart <= ECARTS_D_ACCORD.nuance ? 'nuance' : 'desaccord';
  return { code, texte: MOTS_DE_L_ACCORD[code] };
}

const poidsTotal = (comptees) => comptees.reduce((t, s) => t + s.poids, 0);
const moyenne = (comptees) => comptees.reduce((t, s) => t + s.poids * s.valeur, 0) / poidsTotal(comptees);

/** Garde, pour chaque clé, le relevé le plus récent ; à date égale ou inconnue, le premier. */
function plusRecents(scores, cle) {
  const gardes = new Map();
  for (const s of scores) {
    const deja = gardes.get(cle(s));
    if (deja === undefined || (s.date ?? '') > (deja.date ?? '')) {
      gardes.set(cle(s), s);
    }
  }
  return [...gardes.values()];
}

/**
 * Tout ce qu'on peut dire des scores d'une œuvre : `comptees`, une voix par source, de la plus généreuse à la plus sévère, avec
 * sa `valeur` sur 100 et son `poids` ; `aPart`, les notes que leur source interdit de mêler à une moyenne ; `autres`, ce qui se lit sans
 * compter, avec son `motif` ; `sources`, le nombre de voix ; `sansDate`, combien d'entre elles viennent d'un relevé sans date, donc d'un âge
 * inconnu ; et, à partir de deux, la `note`, l'`ecart` et l'`accord` (sinon null). D'une seule voix, si elle est de SEULES, `note` est la sienne.
 */
export function synthese(scores, reglages = REGLAGES) {
  const lus = scores.filter((s) => s !== null && typeof s === 'object').slice(0, SCORES_MAX).map((s) => ({ ...s, ...versCent(s, reglages) }));
  const comptees = plusRecents(lus.filter((s) => s.valeur !== null), (s) => voixDe(s.par))
    .map((s) => ({ ...s, poids: POIDS[voixDe(s.par)] ?? 1 })).sort((a, b) => b.valeur - a.valeur);
  const aPart = plusRecents(lus.filter((s) => s.motif === 'apart'), (s) => voixDe(s.par));
  const voix = new Set(comptees.map((s) => s.par));
  // Illisible alors que la même source se lit par ailleurs : un relevé raté, qui n'apprend rien.
  const autres = plusRecents(lus.filter((s) => s.valeur === null && s.motif !== 'apart' && !(s.motif === 'illisible' && voix.has(s.par))),
    (s) => `${s.par} ${s.motif}`);
  const sources = comptees.length;
  const sansDate = comptees.filter((s) => (s.date ?? null) === null).length;
  if (sources < SOURCES_MIN) {
    const note = sources === 1 && SEULES.includes(comptees[0].par) ? comptees[0].valeur : null;
    return { comptees, autres, aPart, sources, sansDate, note, ecart: null, accord: null };
  }
  const ecart = comptees[0].valeur - comptees[sources - 1].valeur;
  return { comptees, autres, aPart, sources, sansDate, note: Math.round(moyenne(comptees)), ecart, accord: direLAccord(ecart) };
}

/**
 * Le calcul d'une note commune, avec les nombres affichés : « (96 + 94 + 85) ÷ 3 = 91,7, arrondi à 92 », ou « (96 + 94 + ½ × 82) ÷ 2,5 = … » ;
 * null quand il n'y en a pas.
 */
export function ecrireLaFormule({ comptees, sources, note }) {
  if (note === null || sources < SOURCES_MIN) {
    return null;
  }
  // Un seul poids existe hors de 1, une demie : elle s'écrit « ½ ».
  const termes = comptees.map((s) => (s.poids === 1 ? s.valeur : `½ × ${s.valeur}`));
  const exacte = moyenne(comptees);
  const calcul = `(${termes.join(' + ')}) ÷ ${String(poidsTotal(comptees)).replace('.', ',')} = `;
  return Number.isInteger(exacte) ? `${calcul}${note}`
    : `${calcul}${(Math.round(exacte * 10) / 10).toFixed(1).replace('.', ',')}, arrondi à ${note}`;
}
