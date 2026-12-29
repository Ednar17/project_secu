// Les adresses du site : un module pur, sans DOM, essayé par tests/adresses.test.js. Chaque état de la page a la
// sienne, dans l'ancre (jamais envoyée à un serveur) :
//   #/                          l'accueil
//   #/films, #/series, #/tout   les œuvres, puis leurs filtres deux par deux :
//                               #/films/recherche/kurosawa/genre/drame/de/1950/a/1959/tri/note/page/2
//   #/titre/<Q…>                une œuvre et ses scores, par son identifiant Wikidata
//   #/methode                   d'où viennent les données, et ce que la note veut dire
//   #/inscription, #/connexion, #/profil, #/deconnexion : les écrans de compte (vue-comptes.js)
// La démonstration, où l'on écrit des critiques, est à part :
//   #/demonstration             son accueil ; #/demonstration/methode, toutes les règles de ses notes
//   #/catalogue                 tout son catalogue, puis ses filtres deux par deux :
//                               #/catalogue/recherche/kurosawa/type/film/de/1950/a/1959/tri/titre
//   #/oeuvre/<id>               la fiche d'une œuvre ; #/oeuvre/<id>/critiques mène à ses critiques, et
//                               #/oeuvre/<id>/critiques/<id de la critique> à l'une d'elles
//   #/ecrire/<id>               la page où l'on écrit sa critique
//   #/comparer/<id>/<id>        deux œuvres face à face (une seule, ou aucune : à choisir)
//   #/methode/<sujet>           l'une des règles de ses notes
// Toute autre adresse est « introuvable » : on ne montre jamais autre chose que ce que l'adresse dit. Le texte cherché
// est le seul qu'elle fait afficher sans qu'il soit au catalogue : il est nettoyé à la lecture comme à l'écriture.

import { identifiantWikidata } from './externe.js';
import { FORMES, TRIS } from './listes.js';
import { nettoyerRecherche } from './recherche.js';

export const ANNEE_MIN = 1870;
export const ANNEE_MAX = 2100;

/** Les écrans de compte : chacun son adresse, sans rien derrière ; une adresse ne porte jamais ce qu'on y tape. */
export const ECRANS_DE_COMPTE = Object.freeze(['inscription', 'connexion', 'profil', 'deconnexion']);

/** Les règles de la page « Le barème » (son adresse reste #/methode), dans l'ordre où elle les donne. */
export const SUJETS_DE_LA_METHODE = Object.freeze(['note', 'fourchette', 'rafales', 'desaccord', 'argument', 'criteres',
  'divulgachis', 'confiance']);

/** Les filtres du catalogue quand il n'y en a aucun ; `tri` : l'ordre par défaut. */
export const FILTRES_VIDES = Object.freeze({ texte: '', type: '', genre: '', pays: '', de: '', a: '', tri: 'note' });

/** Les filtres d'une liste de l'agrégateur quand il n'y en a aucun ; un ordre vide : celui qui va de soi. */
export const LISTE_VIDE = Object.freeze({ type: '', recherche: '', forme: '', genre: '', pays: '', de: '', a: '', notees: '', tri: '',
  page: '1' });

/** Une année tapée dans un filtre ou dans une adresse : quatre chiffres, de ANNEE_MIN à ANNEE_MAX. */
export function estUneAnnee(texte) {
  return /^[0-9]{4}$/.test(texte) && Number(texte) >= ANNEE_MIN && Number(texte) <= ANNEE_MAX;
}

/**
 * La première et la dernière année d'une liste d'œuvres ; null pour une liste vide. En un passage : Math.min(...années)
 * reçoit un argument par œuvre, et lève une erreur au-delà de quelque cent mille.
 */
export function bornesDesAnnees(oeuvres) {
  let [debut, fin] = [null, null];
  for (const { annee, anneeFin } of oeuvres) {
    const derniere = anneeFin ?? annee;
    debut = debut === null || annee < debut ? annee : debut;
    fin = fin === null || derniere > fin ? derniere : fin;
  }
  return [debut, fin];
}

// Le mot de l'adresse, le filtre qu'il dit, et ce que sa valeur peut être ; l'ordre est celui de l'écriture.
const quelconque = (texte) => texte !== '';
const nettoyer = (cle, valeur) => (cle === 'texte' || cle === 'recherche' ? nettoyerRecherche(valeur) : valeur);
const FILTRES = Object.freeze([
  ['recherche', 'texte', quelconque],
  ['type', 'type', (texte) => texte === 'film' || texte === 'serie'],
  ['genre', 'genre', quelconque],
  ['pays', 'pays', quelconque],
  ['de', 'de', estUneAnnee],
  ['a', 'a', estUneAnnee],
  ['tri', 'tri', quelconque],
]);

// Les listes de l'agrégateur : le mot de l'adresse et le type d'œuvre ; puis leurs filtres.
const LISTES = Object.freeze({ films: 'film', series: 'serie', tout: '' });
const FILTRES_DE_LISTE = Object.freeze([
  ['recherche', 'recherche', quelconque],
  ['forme', 'forme', (texte, { type }) => type !== '' && Object.hasOwn(FORMES[type], texte)],
  ['genre', 'genre', quelconque],
  ['pays', 'pays', quelconque],
  ['de', 'de', estUneAnnee],
  ['a', 'a', estUneAnnee],
  ['notees', 'notees', (texte) => texte === 'oui'],
  ['tri', 'tri', (texte, { recherche }) => Object.hasOwn(TRIS, texte) && (texte !== 'pertinence' || recherche !== '')],
  ['page', 'page', (texte) => /^[1-9][0-9]{0,5}$/.test(texte)],
]);

/** Un segment d'adresse : encodeURIComponent, plus les cinq signes qu'il laisse et que la règle des liens refuse. */
function segment(texte) {
  return encodeURIComponent(texte.replace(/\p{Cs}/gu, ''))
    .replace(/[!'()*]/g, (signe) => `%${signe.charCodeAt(0).toString(16).toUpperCase()}`);
}

/** L'adresse de la fiche d'une œuvre. */
export function adresseDUneOeuvre(id) {
  return `#/oeuvre/${segment(id)}`;
}

/** L'adresse des critiques d'une œuvre, ou de l'une d'elles : un lien mène à ce dont il parle, pas en haut de la fiche. */
export function adresseDesCritiques(oeuvre, critique = null) {
  return [adresseDUneOeuvre(oeuvre), 'critiques', ...(critique === null ? [] : [segment(critique)])].join('/');
}

/** L'adresse de l'écran où l'on écrit la critique d'une œuvre. */
export function adresseDEcriture(id) {
  return `#/ecrire/${segment(id)}`;
}

/** L'adresse d'une comparaison ; sans la seconde œuvre, ou sans aucune, la page propose de choisir. */
export function adresseDeComparaison(...ids) {
  return ['#/comparer', ...ids.map(segment)].join('/');
}

/** L'adresse d'une règle de la page « Le barème » : un lien mène à celle dont il parle, pas en haut d'une longue page. */
export function adresseDeLaMethode(sujet) {
  if (!SUJETS_DE_LA_METHODE.includes(sujet)) {
    throw new RangeError(`Règle inconnue : ${sujet}`);
  }
  return `#/methode/${sujet}`;
}

/** Les segments que disent des filtres ; un filtre vide, ou à sa valeur de départ, ne s'écrit pas. */
function ecrireFiltres(filtres, regles, vides) {
  return regles.flatMap(([mot, cle]) => {
    const valeur = nettoyer(cle, filtres[cle]).trim();
    return valeur === '' || valeur === vides[cle] ? [] : [mot, segment(valeur)];
  });
}

/** L'adresse du catalogue de la démonstration avec ses filtres. */
export function adresseDuCatalogue(filtres) {
  return ['#/catalogue', ...ecrireFiltres(filtres, FILTRES, FILTRES_VIDES)].join('/');
}

/** L'adresse d'une liste de l'agrégateur, avec ses filtres et sa page. */
export function adresseDUneListe(filtres) {
  const [liste] = Object.entries(LISTES).find(([, type]) => type === filtres.type);
  return [`#/${liste}`, ...ecrireFiltres(filtres, FILTRES_DE_LISTE, LISTE_VIDE)].join('/');
}

/** L'adresse d'une œuvre de l'agrégateur, par son identifiant Wikidata. */
export function adresseDUnTitre(q) {
  if (identifiantWikidata(q) !== q) {
    throw new RangeError('Identifiant mal formé.');
  }
  return `#/titre/${q}`;
}

function lireFiltres(segments, regles, vides) {
  const filtres = { ...vides };
  const lus = new Set();
  for (let i = 0; i < segments.length; i += 2) {
    const [mot, valeur = ''] = [segments[i], segments[i + 1]];
    const connu = regles.find(([m]) => m === mot);
    if (connu === undefined || lus.has(mot) || !connu[2](valeur, filtres)) {
      return null;
    }
    lus.add(mot);
    filtres[connu[1]] = nettoyer(connu[1], valeur);
  }
  return filtres;
}

/**
 * La page que dit une adresse (location.hash) : { nom, … }, ou { nom: 'introuvable' }. Pour une fiche, `critique` est ce
 * qu'elle demande de lire : null, rien en particulier ; '', ses critiques ; sinon l'identifiant de l'une d'elles.
 */
export function lireAdresse(ancre) {
  const introuvable = { nom: 'introuvable' };
  if (ancre !== '' && !ancre.startsWith('#/')) {
    return introuvable;
  }
  let segments;
  try {
    segments = ancre.slice(2).split('/').filter((s) => s !== '').map((s) => decodeURIComponent(s));
  } catch {
    return introuvable;
  }
  const [nom, ...suite] = segments;
  if (nom === undefined) {
    return { nom: 'accueil' };
  }
  if (ECRANS_DE_COMPTE.includes(nom) && suite.length === 0) {
    return { nom };
  }
  if (nom === 'catalogue') {
    const filtres = lireFiltres(suite, FILTRES, FILTRES_VIDES);
    return filtres === null ? introuvable : { nom, filtres };
  }
  if (Object.hasOwn(LISTES, nom)) {
    const filtres = lireFiltres(suite, FILTRES_DE_LISTE, { ...LISTE_VIDE, type: LISTES[nom] });
    return filtres === null ? introuvable : { nom: 'liste', filtres };
  }
  if (nom === 'titre' && suite.length === 1 && identifiantWikidata(suite[0]) === suite[0]) {
    return { nom, q: suite[0] };
  }
  if (nom === 'demonstration' && (suite.length === 0 || (suite.length === 1 && suite[0] === 'methode'))) {
    return { nom, page: suite[0] ?? null };
  }
  if (nom === 'methode' && (suite.length === 0 || (suite.length === 1 && SUJETS_DE_LA_METHODE.includes(suite[0])))) {
    return { nom, sujet: suite[0] ?? null };
  }
  if (nom === 'ecrire' && suite.length === 1) {
    return { nom, id: suite[0] };
  }
  if (nom === 'oeuvre' && suite.length >= 1 && suite.length <= 3 && (suite[1] ?? 'critiques') === 'critiques') {
    return { nom, id: suite[0], critique: suite.length === 1 ? null : suite[2] ?? '' };
  }
  if (nom === 'comparer' && suite.length <= 2 && new Set(suite).size === suite.length) {
    return { nom, ids: suite };
  }
  return introuvable;
}
