// La relecture des tranches avant l'assemblage : module pur. Elles ont été bornées quand Wikidata a répondu (outils/wikidata/lecture.js),
// mais des règles ont pu changer depuis, un fichier s'abîmer, une autre source écrire les siennes. Tout repasse donc par
// site/externe.js, comme si cela venait d'arriver : une valeur mal formée s'omet, une ligne sans identifiant s'écarte.

import { NOM_MAX, SCORE_MAX, TITRE_MAX, entierExterne, identifiantDe, identifiantWikidata, texteExterne } from '../../site/externe.js';
import { ANNEE_MAX, ANNEE_MIN, EPISODES_MAX, LANGUES, LIENS_MAX, MINUTES_MAX, NOMBRE_MAX, SAISONS_MAX, SCORES_MAX, VALEURS_MAX } from '../wikidata/lecture.js';

/** Le plus grand numéro de fiche d'une autre source, celui que sait écrire `identifiantDe`. */
const NUMERO_MAX = 99_999_999;

const estUnObjet = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
const identifiant = (v) => (typeof v === 'string' && identifiantWikidata(v) === v ? v : null);
const entier = (v, min, max) => (typeof v === 'number' ? entierExterne(v, min, max) : null);

function plusieurs(brut, lire, max = VALEURS_MAX) {
  return Array.isArray(brut) ? [...new Set(brut.slice(0, 4 * max).map(lire).filter((v) => v !== null && v !== ''))].slice(0, max) : [];
}

/** Un jour écrit « 2026-12-23 », ou null. */
function jour(brut) {
  const lu = typeof brut === 'string' && /^(?:19|20)[0-9]{2}-[0-9]{2}-[0-9]{2}$/.test(brut) ? new Date(`${brut}T00:00:00Z`) : null;
  return lu !== null && !Number.isNaN(lu.getTime()) && lu.toISOString().startsWith(brut) ? brut : null;
}

/** Une fiche, telle que la lecture de Wikidata l'aurait rendue ; null si ce n'en est pas une. */
export function relireFiche(brut) {
  const q = estUnObjet(brut) ? identifiant(brut.q) : null;
  if (q === null) {
    return null;
  }
  const titres = estUnObjet(brut.titres) ? brut.titres : {};
  const annee = (v) => entier(v, ANNEE_MIN, ANNEE_MAX);
  return {
    q,
    classes: plusieurs(brut.classes, identifiant),
    titres: Object.fromEntries([...LANGUES].filter((l) => Object.hasOwn(titres, l)).map((l) => [l, texteExterne(titres[l], TITRE_MAX)])
      .filter(([, titre]) => titre !== '')),
    originaux: plusieurs(brut.originaux, (v) => texteExterne(v, TITRE_MAX)),
    sortie: annee(brut.sortie),
    debut: annee(brut.debut),
    fin: annee(brut.fin),
    pays: plusieurs(brut.pays, identifiant),
    realisation: plusieurs(brut.realisation, identifiant),
    creation: plusieurs(brut.creation, identifiant),
    genres: plusieurs(brut.genres, identifiant),
    minutes: plusieurs(brut.minutes, (v) => entier(v, 1, MINUTES_MAX)),
    saisons: entier(brut.saisons, 1, SAISONS_MAX),
    episodes: entier(brut.episodes, 1, EPISODES_MAX),
    imdb: identifiantDe('imdb', brut.imdb),
    tmdb: identifiantDe('tmdb', brut.tmdb),
    trakt: identifiantDe('trakt', brut.trakt),
    tvmaze: identifiantDe('tvmaze', brut.tvmaze),
    langues: entier(brut.langues, 0, LIENS_MAX) ?? 0,
  };
}

/** Les scores d'une œuvre : [q, scores] ; null si la ligne n'en est pas une. */
export function relireScores(brut) {
  const q = estUnObjet(brut) ? identifiant(brut.q) : null;
  if (q === null || !Array.isArray(brut.scores)) {
    return null;
  }
  return [q, brut.scores.slice(0, SCORES_MAX).filter(estUnObjet).map((s) => ({ note: texteExterne(s.note, SCORE_MAX), par: identifiant(s.par),
    methode: identifiant(s.methode), nombre: entier(s.nombre, 1, NOMBRE_MAX), date: jour(s.date) })).filter((s) => s.note !== '')];
}

/** Un couple [identifiant, texte] : le nom d'un élément, ou le titre d'une œuvre ; null si ce n'en est pas un. */
export function relireNom(brut, max = NOM_MAX) {
  const [q, nom] = Array.isArray(brut) ? [identifiant(brut[0]), texteExterne(brut[1], max)] : [null, ''];
  return q === null || nom === '' ? null : [q, nom];
}

/**
 * Le relevé d'une autre source (outils/sources/) : [q, relevé] ; null s'il n'a pas la forme que cette source donne aux siens. Son nom
 * est celui que l'on connaît, et sa date ne peut pas être à venir : elle dit combien de temps on a le droit de le garder. Une source qui
 * ne dit jamais son nombre de votes (`sansNombre`) donne à la place le numéro de sa fiche, pour le lien.
 */
export function relireReleve(brut, { code, nom, sansNombre = false }, aujourdhui) {
  const [q, r] = Array.isArray(brut) ? [identifiant(brut[0]), brut[1]] : [null, null];
  if (q === null || !estUnObjet(r) || r.par !== code || typeof r.note !== 'string' || !/^(?:10\.0|[0-9]\.[0-9])\/10$/.test(r.note)) {
    return null;
  }
  const [nombre, date, fiche] = [entier(r.nombre, 1, NOMBRE_MAX), jour(r.date), entier(r.fiche, 1, NUMERO_MAX)];
  if (date === null || date > aujourdhui || (sansNombre ? (r.nombre ?? null) !== null || fiche === null : nombre === null)) {
    return null;
  }
  return [q, { note: r.note, par: code, source: nom, methode: null, nombre, date, ...(sansNombre ? { fiche } : {}) }];
}
