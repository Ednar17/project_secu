// La lecture des réponses de Wikidata : module pur. Rien de ce qui arrive n'est fiable (site/externe.js) : une ligne mal formée
// s'écarte seule, une valeur hors de ses bornes s'omet, et une œuvre n'a jamais plus de quelques valeurs par propriété.

import {
  NOM_MAX, SCORE_MAX, TITRE_MAX, entierExterne, identifiantDe, identifiantWikidata, texteExterne,
} from '../../site/externe.js';

const DIRECTE = 'http://www.wikidata.org/prop/direct/';
/** Le plus de valeurs gardées pour une même propriété d'une œuvre. */
export const VALEURS_MAX = 12;
/** Le plus de scores gardés pour une œuvre. */
export const SCORES_MAX = 4 * VALEURS_MAX;
// Les bornes de chaque nombre : hors d'elles, c'est une erreur, et il s'omet.
export const ANNEE_MIN = 1870;
export const ANNEE_MAX = 2100;
export const MINUTES_MAX = 1440;
export const SAISONS_MAX = 200;
export const EPISODES_MAX = 20_000;
export const NOMBRE_MAX = 100_000_000;
export const LIENS_MAX = 10_000;
/** Les langues d'un titre : le français, l'anglais et celui qui vaut pour toutes. */
export const LANGUES = new Set(['fr', 'en', 'mul']);

const lien = (terme) => (terme?.type === 'uri' ? identifiantWikidata(terme.value) : null);
const mots = (terme) => (terme?.type === 'literal' && typeof terme.value === 'string' ? terme.value : null);

function annee(terme) {
  const lu = /^\+?([0-9]{4})-/.exec(mots(terme) ?? '');
  return lu === null ? null : entierExterne(lu[1], ANNEE_MIN, ANNEE_MAX);
}

function jour(terme) {
  const lu = /^((?:19|20)[0-9]{2}-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12][0-9]|3[01]))T/.exec(mots(terme) ?? '');
  return lu === null ? null : lu[1];
}

function ajouter(liste, valeur) {
  if (valeur !== null && valeur !== '' && liste.length < VALEURS_MAX && !liste.includes(valeur)) {
    liste.push(valeur);
  }
}

const plusPetit = (a, b) => (a === null || (b !== null && b < a) ? b : a);
const plusGrand = (a, b) => (a === null || (b !== null && b > a) ? b : a);

/** Ce que chaque propriété apporte à une œuvre. */
const PROPRIETES = Object.freeze({
  [`${DIRECTE}P31`]: (o, v) => ajouter(o.classes, lien(v)),
  // Une œuvre sort plusieurs fois, un pays après l'autre : on garde la première année.
  [`${DIRECTE}P577`]: (o, v) => { o.sortie = plusPetit(o.sortie, annee(v)); },
  [`${DIRECTE}P580`]: (o, v) => { o.debut = plusPetit(o.debut, annee(v)); },
  [`${DIRECTE}P582`]: (o, v) => { o.fin = plusGrand(o.fin, annee(v)); },
  [`${DIRECTE}P495`]: (o, v) => ajouter(o.pays, lien(v)),
  [`${DIRECTE}P57`]: (o, v) => ajouter(o.realisation, lien(v)),
  [`${DIRECTE}P170`]: (o, v) => ajouter(o.creation, lien(v)),
  [`${DIRECTE}P136`]: (o, v) => ajouter(o.genres, lien(v)),
  // En secondes ; plus de 24 heures, c'est la durée de toute une série ou une erreur.
  [`${DIRECTE}P2047`]: (o, v) => {
    const lu = /^\+?([0-9]{1,6})(?:\.[0-9]+)?$/.exec(mots(v) ?? '');
    const minutes = lu === null ? 0 : Math.round(Number(lu[1]) / 60);
    ajouter(o.minutes, minutes >= 1 && minutes <= MINUTES_MAX ? minutes : null);
  },
  [`${DIRECTE}P2437`]: (o, v) => { o.saisons = plusGrand(o.saisons, entierExterne(mots(v), 1, SAISONS_MAX)); },
  [`${DIRECTE}P1113`]: (o, v) => { o.episodes = plusGrand(o.episodes, entierExterne(mots(v), 1, EPISODES_MAX)); },
  [`${DIRECTE}P345`]: (o, v) => { o.imdb ??= identifiantDe('imdb', mots(v)); },
  [`${DIRECTE}P4947`]: (o, v) => { o.tmdb ??= identifiantDe('tmdb', `movie/${mots(v)}`); },
  [`${DIRECTE}P4983`]: (o, v) => { o.tmdb ??= identifiantDe('tmdb', `tv/${mots(v)}`); },
  [`${DIRECTE}P8013`]: (o, v) => { o.trakt ??= identifiantDe('trakt', mots(v)); },
  [`${DIRECTE}P8600`]: (o, v) => { o.tvmaze ??= identifiantDe('tvmaze', mots(v)); },
  [`${DIRECTE}P1476`]: (o, v) => ajouter(o.originaux, texteExterne(mots(v), TITRE_MAX)),
  'http://wikiba.se/ontology#sitelinks': (o, v) => { o.langues = entierExterne(mots(v), 0, LIENS_MAX) ?? 0; },
  'http://www.w3.org/2000/01/rdf-schema#label': (o, v) => {
    const titre = texteExterne(mots(v), TITRE_MAX);
    if (titre !== '' && LANGUES.has(v['xml:lang'])) {
      o.titres[v['xml:lang']] = titre;
    }
  },
});

const oeuvreVide = (q) => ({ q, classes: [], titres: {}, originaux: [], sortie: null, debut: null, fin: null, pays: [],
  realisation: [], creation: [], genres: [], minutes: [], saisons: null, episodes: null, imdb: null, tmdb: null, trakt: null,
  tvmaze: null, langues: 0 });

/** Les œuvres que disent des lignes { f, p, v }, parmi celles qu'on a demandées. */
export function lireFiches(lignes, demandees) {
  const oeuvres = new Map();
  for (const l of lignes) {
    const q = lien(l?.f);
    const propriete = l?.p?.value;
    if (q === null || !demandees.has(q) || typeof propriete !== 'string' || !Object.hasOwn(PROPRIETES, propriete)) {
      continue;
    }
    if (!oeuvres.has(q)) {
      oeuvres.set(q, oeuvreVide(q));
    }
    PROPRIETES[propriete](oeuvres.get(q), l.v);
  }
  return [...oeuvres.values()];
}

/**
 * Les scores de chaque œuvre, tels que Wikidata les donne ; n'entrent ni une affirmation dépréciée, ni le score d'une saison
 * ou d'une partie, qui n'est pas celui de l'œuvre.
 */
export function lireScores(lignes, demandees) {
  const oeuvres = new Map();
  for (const l of lignes) {
    const q = lien(l?.f);
    const affirmation = l?.s?.value;
    const note = texteExterne(mots(l?.note), SCORE_MAX);
    if (q === null || !demandees.has(q) || typeof affirmation !== 'string' || note === ''
      || !/#(?:Normal|Preferred)Rank$/.test(l.rang?.value ?? '') || (l.partie ?? null) !== null) {
      continue;
    }
    if (!oeuvres.has(q)) {
      oeuvres.set(q, new Map());
    }
    const siennes = oeuvres.get(q);
    const date = jour(l.date) ?? jour(l.vu);
    const deja = siennes.get(affirmation);
    if (deja !== undefined) {
      deja.date = plusGrand(deja.date, date);
    } else if (siennes.size < SCORES_MAX) {
      siennes.set(affirmation, { note, par: lien(l.par), methode: lien(l.methode),
        nombre: entierExterne(mots(l.nombre), 1, NOMBRE_MAX), date });
    }
  }
  return [...oeuvres].map(([q, scores]) => ({ q, scores: [...scores.values()] }));
}

/** Le nom de chaque élément demandé : en français, à défaut commun à toutes les langues, à défaut en anglais. */
export function lireNoms(lignes, demandes) {
  const noms = new Map();
  for (const l of lignes) {
    const q = lien(l?.e);
    const nom = texteExterne(mots(l?.nom), NOM_MAX);
    const langue = l?.nom?.['xml:lang'];
    if (q !== null && demandes.has(q) && nom !== '' && LANGUES.has(langue)) {
      noms.set(q, { ...noms.get(q), [langue]: nom });
    }
  }
  return [...noms].map(([q, { fr, mul, en }]) => [q, fr ?? mul ?? en]);
}

/** Les identifiants d'une liste, sans doublon. */
export function lireIdentifiants(lignes) {
  return [...new Set(lignes.map((l) => lien(l?.f)).filter((q) => q !== null))];
}

// Les langues les plus proches d'un lecteur français, dans l'ordre où l'on prend un titre qui n'existe pas en français.
const AUTRES_LANGUES = ['es', 'it', 'pt', 'de', 'nl', 'ca', 'ro', 'sv', 'da', 'nb', 'fi', 'pl', 'cs', 'hu', 'tr', 'id'];

/** Un titre pour chaque œuvre demandée, dans la langue la plus lisible qu'on ait. */
export function lireTitres(lignes, demandes) {
  const titres = new Map();
  for (const l of lignes) {
    const q = lien(l?.e);
    const titre = texteExterne(mots(l?.nom), TITRE_MAX);
    const langue = l?.nom?.['xml:lang'];
    if (q === null || !demandes.has(q) || titre === '' || typeof langue !== 'string') {
      continue;
    }
    const place = AUTRES_LANGUES.indexOf(langue);
    // Une autre écriture latine passe avant les autres écritures ; puis l'ordre de l'alphabet, pour que le choix soit stable.
    const rang = `${place === -1 ? 90 : 10 + place}${/^\p{Script=Latin}/u.test(titre) ? 0 : 1}${langue}`;
    const deja = titres.get(q);
    if (deja === undefined || rang < deja.rang) {
      titres.set(q, { rang, titre });
    }
  }
  return [...titres].map(([q, { titre }]) => [q, titre]);
}
