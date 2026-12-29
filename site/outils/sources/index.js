// Les sources de scores, une entrée par fournisseur, toutes de la même forme. Wikidata est en service (outils/wikidata/), et TVmaze,
// ouverte sans clé ni compte, donne les notes des séries. Trakt et TMDB sont prêtes et n'ont jamais été appelées : elles attendent des clés que seul le propriétaire du site peut créer, donc
// accepter leurs conditions (DONNEES.md). Module pur : il dit quoi demander et sait lire la réponse, il n'appelle personne ; la
// boucle qui les appelle est dans outils/releves/.
//
//   code, nom       son nom de code et celui qui s'affiche ;
//   cles            les noms des clés qu'il lui faut (jamais leurs valeurs) ;
//   mention         ce que ses conditions obligent à écrire sur le site, mot pour mot, ou null ;
//   conservation    combien de jours un relevé peut se garder, ou null sans limite ;
//   origine         le seul serveur à qui la clé s'envoie ;
//   pause           le temps laissé entre deux demandes, en millisecondes ;
//   adresse(o)      ce qu'on lui demandera pour une œuvre du catalogue, ou null si l'on ne sait pas comment elle l'appelle ;
//   entetes(cles)   les en-têtes de la demande ;
//   sansNote(corps, o) la réponse est bien formée, mais personne n'a encore voté ;
//   lire(corps, j, o)  le score que dit sa réponse pour l'œuvre o, relevé le jour j, dans la forme de ceux de Wikidata ; null s'il
//                   n'y en a pas, ou s'il ne tient pas debout. Rien d'autre de la réponse n'est repris.
// Et, si la source en a besoin :
//   types           les types d'œuvres qu'elle connaît (les deux, sinon) ;
//   plafonds        les siens, à la place de ceux de la boucle ; `appels` : le plus d'appels qu'une œuvre demande (un, sinon) ;
//   suivre(vers)    l'adresse où sa réponse renvoie, si c'est bien une des siennes, ou null ; sans elle, un renvoi arrête tout ;
//   numeroDe(corps) le numéro que l'œuvre a chez elle ;
//   sansNombre      elle ne dit jamais combien ont voté ;
//   licence         celle de ses données, écrite à côté d'elles.

import { identifiantDe } from '../../site/externe.js';
import { MENTIONS } from '../../site/reglages.js';
import { LICENCES } from './licences.js';

/** Une moyenne sur 10 et son nombre de votes, en score ; null si l'une des deux ne tient pas debout. */
function surDix(par, source, moyenne, votes, date) {
  if (typeof moyenne !== 'number' || !(moyenne > 0 && moyenne <= 10) || !Number.isSafeInteger(votes) || votes < 1) {
    return null;
  }
  return { note: `${moyenne.toFixed(1)}/10`, par, source, methode: null, nombre: votes, date };
}

/** Le chemin d'une œuvre chez une source, s'il est bien du même genre qu'elle : la note d'un film ne va pas à une série. */
function cheminDe(site, valeur, type, { film, serie }) {
  const chemin = identifiantDe(site, valeur);
  const autre = { film: serie, serie: film }[type];
  return chemin === null || chemin.startsWith(`${autre}/`) ? null : chemin;
}

const estUnObjet = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);

const wikidata = {
  code: 'wikidata',
  nom: 'Wikidata',
  cles: [],
  mention: null,
  conservation: null,
};

const trakt = {
  code: 'trakt',
  nom: 'Trakt',
  cles: ['TRAKT_CLIENT_ID'],
  mention: MENTIONS.trakt.texte,
  conservation: null,
  origine: 'https://api.trakt.tv',
  // 500 demandes par 5 minutes sont permises : 200 au plus ici.
  pause: 1500,
  adresse({ type, trakt: chemin, imdb }) {
    const connu = cheminDe('trakt', chemin, type, { film: 'movies', serie: 'shows' });
    const parImdb = identifiantDe('imdb', imdb);
    const suite = connu ?? (parImdb === null ? null : `${type === 'serie' ? 'shows' : 'movies'}/${parImdb}`);
    return suite === null ? null : `https://api.trakt.tv/${suite}/ratings`;
  },
  entetes: (cles) => ({ 'trakt-api-version': '2', 'trakt-api-key': cles.get('TRAKT_CLIENT_ID').poser('') }),
  sansNote: (corps) => estUnObjet(corps) && corps.votes === 0,
  lire: (corps, jour) => surDix('trakt', 'Trakt', corps?.rating, corps?.votes, jour),
};

const tmdb = {
  code: 'tmdb',
  nom: 'TMDB',
  cles: ['TMDB_JETON'],
  mention: MENTIONS.tmdb.texte,
  // « Cache » de six mois au plus.
  conservation: 180,
  origine: 'https://api.themoviedb.org',
  // Une quarantaine de demandes par seconde serait permise : une seule ici.
  pause: 1000,
  adresse({ type, tmdb: chemin }) {
    const connu = cheminDe('tmdb', chemin, type, { film: 'movie', serie: 'tv' });
    return connu === null ? null : `https://api.themoviedb.org/3/${connu}`;
  },
  entetes: (cles) => ({ Authorization: cles.get('TMDB_JETON').poser('Bearer ') }),
  sansNote: (corps) => estUnObjet(corps) && corps.vote_count === 0,
  // Sa réponse dit de quelle œuvre elle parle : une autre que la nôtre ne se lit pas.
  lire: (corps, jour, o) => (o !== undefined && `${corps?.id}` !== o.tmdb.split('/')[1] ? null
    : surDix('tmdb', 'TMDB', corps?.vote_average, corps?.vote_count, jour)),
};

const FICHE_TVMAZE = /^https:\/\/api\.tvmaze\.com\/shows\/[1-9][0-9]{0,7}$/;
/** La fiche rendue est-elle celle de l'œuvre ? L'un des deux identifiants doit le dire : le titre ne prouve rien. */
const estLaMeme = (corps, { imdb = null, tvmaze = null }) => estUnObjet(corps) && identifiantDe('tvmaze', `${corps.id}`) !== null
  && (`${corps.id}` === tvmaze || (imdb !== null && corps.externals?.imdb === imdb));

const tvmaze = {
  code: 'tvmaze',
  nom: 'TVmaze',
  cles: [],
  mention: MENTIONS.tvmaze.texte,
  conservation: null,
  origine: 'https://api.tvmaze.com',
  types: ['serie'],
  // 20 appels par 10 secondes sont permis ; 16 au plus ici, et ceux qui suivent un renvoi comptent.
  pause: 625,
  // Sa licence permet d'en garder une copie : ses plafonds ne ménagent que son service.
  plafonds: { execution: 3000, jour: 20_000, total: Infinity },
  appels: 2,
  sansNombre: true,
  licence: LICENCES.tvmaze,
  adresse({ type, tvmaze: numero, imdb }) {
    const [connu, parImdb] = [identifiantDe('tvmaze', numero), identifiantDe('imdb', imdb)];
    if (type !== 'serie' || (connu === null && parImdb === null)) {
      return null;
    }
    return connu === null ? `https://api.tvmaze.com/lookup/shows?imdb=${parImdb}` : `https://api.tvmaze.com/shows/${connu}`;
  },
  entetes: () => ({}),
  suivre: (vers) => (typeof vers === 'string' && FICHE_TVMAZE.test(vers) ? vers : null),
  numeroDe: (corps) => corps.id,
  sansNote: (corps, o) => estLaMeme(corps, o) && estUnObjet(corps.rating) && corps.rating.average === null,
  lire(corps, jour, o) {
    const moyenne = corps?.rating?.average;
    return !estLaMeme(corps, o) || typeof moyenne !== 'number' || !(moyenne > 0 && moyenne <= 10) ? null
      : { note: `${moyenne.toFixed(1)}/10`, par: 'tvmaze', source: 'TVmaze', methode: null, nombre: null, date: jour, fiche: corps.id };
  },
};

export const SOURCES = Object.freeze([wikidata, tvmaze, trakt, tmdb].map(Object.freeze));

/** Où en est chaque source, d'après les clés qu'on a : `manque` nomme celles qu'il lui faut encore. */
export function etatDesSources(cles) {
  return SOURCES.map(({ code, nom, cles: voulues }) => {
    const manque = voulues.filter((c) => !cles.has(c));
    return { code, nom, active: manque.length === 0, manque };
  });
}

const JOUR = 24 * 3600 * 1000;

/** Les relevés de ces sources que l'on peut encore montrer le jour `aujourdhui` : pas plus vieux que ce qu'elles permettent. */
export function garderLesFrais(releves, aujourdhui) {
  return releves.filter(({ par, date }) => {
    const source = SOURCES.find((s) => s.code === par);
    return source !== undefined && (source.conservation === null
      || Date.parse(aujourdhui) - Date.parse(date) <= source.conservation * JOUR);
  });
}
