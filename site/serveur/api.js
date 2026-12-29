// Ce que le serveur répond à la page, en JSON, sous /api/ : l'état du catalogue, l'accueil, une page d'œuvres, une fiche, la
// synthèse de ses avis (synthese/). Rien ne s'y écrit. Chaque paramètre est dans une liste fermée ou dans ses bornes, donné une fois : tout le reste est refusé. De ce
// qu'on lui envoie, la réponse ne répète que les mots cherchés que rien ne connaît, simplifiés (des lettres et des chiffres) et coupés
// à quarante caractères.

import { estUneAnnee } from '../site/adresses.js';
import { LONGUEUR_DE_RECHERCHE, nettoyerRecherche } from '../site/recherche.js';
import { FORMES, TRIS } from '../site/listes.js';
import { Guichet, Refus } from './guichet.js';
import { cleDeListe } from './listes.js';

const refus = (statut, erreur) => ({ statut, corps: { erreur } });
const MAUVAIS = refus(400, 'Cette demande n’a pas la forme attendue.');
const INTROUVABLE = refus(404, 'Rien à cette adresse.');
const TROP = refus(429, 'Trop de demandes à la fois : réessayez dans un instant.');
const TROP_LONG = refus(503, 'La recherche a pris trop de temps : réessayez dans un instant.');
const SANS_CATALOGUE = refus(503, 'Le serveur n’a pas de catalogue.');

/** Ce que chaque paramètre d'une liste accepte : rend la valeur lue, ou undefined pour un refus. */
const PARAMETRES = Object.freeze({
  recherche: (brut) => (brut.length <= 4 * LONGUEUR_DE_RECHERCHE ? nettoyerRecherche(brut) || undefined : undefined),
  type: (brut) => (Object.hasOwn(FORMES, brut) ? brut : undefined),
  forme: (brut, lus) => (lus.type !== '' && Object.hasOwn(FORMES[lus.type], brut) ? brut : undefined),
  genre: (brut, _, catalogue) => (catalogue.connait('genre', brut) ? brut : undefined),
  pays: (brut, _, catalogue) => (catalogue.connait('pays', brut) ? brut : undefined),
  de: (brut) => (estUneAnnee(brut) ? Number(brut) : undefined),
  a: (brut) => (estUneAnnee(brut) ? Number(brut) : undefined),
  notees: (brut) => (brut === 'oui' ? true : undefined),
  tri: (brut, lus) => (Object.hasOwn(TRIS, brut) && (brut !== 'pertinence' || lus.recherche !== '') ? brut : undefined),
  page: (brut) => (/^[1-9][0-9]{0,5}$/.test(brut) ? Number(brut) : undefined),
});

/** Les filtres que dit la partie « ? » d'une adresse, ou null si elle n'a pas la forme attendue. */
function lireLesFiltres(requete, catalogue) {
  const donnes = [...new URLSearchParams(requete)];
  const bruts = new Map(donnes);
  if (bruts.size !== donnes.length || donnes.some(([cle]) => !Object.hasOwn(PARAMETRES, cle))) {
    return null;
  }
  const lus = { recherche: '', type: '', forme: '', genre: '', pays: '', de: null, a: null, notees: false, tri: null, page: 1 };
  // Dans l'ordre de PARAMETRES : la forme dépend du type, et l'ordre de la recherche.
  for (const [cle, lire] of Object.entries(PARAMETRES)) {
    if (bruts.has(cle)) {
      lus[cle] = lire(bruts.get(cle), lus, catalogue);
      if (lus[cle] === undefined) {
        return null;
      }
    }
  }
  return { ...lus, tri: lus.tri ?? (lus.recherche === '' ? 'connues' : 'pertinence') };
}

/** Vrai si une cible de requête s'adresse à l'API. */
export function estPourLApi(cible) {
  return /^\/api(?:[/?]|$)/.test(cible);
}

/**
 * La réponse à une cible déjà reçue pour l'API : { statut, corps, entetes }, le corps étant un objet à écrire en JSON ; null quand le
 * client est parti avant son tour. `guichet` compte les demandes de `client` et fait les recherches une à une. `gardees` (listes.js)
 * garde les premières pages des listes : leur réponse porte aussi ses `octets`, déjà écrits. `syntheses` (synthese/syntheses.js) : sans
 * elles, cette adresse n'existe pas.
 */
export async function repondreALApi(catalogue, cible, { guichet = new Guichet(), client = '', encoreLa, gardees = null, syntheses = null } = {}) {
  try {
    return await lireLApi(catalogue, cible, { guichet, client, encoreLa, gardees, syntheses });
  } catch (erreur) {
    if (erreur instanceof Refus) {
      return { ...(erreur.statut === 429 ? TROP : TROP_LONG), entetes: { 'Retry-After': String(erreur.attendre) } };
    }
    throw erreur;
  }
}

// Une liste gardée : ses octets tels qu'ils partiront ; `corps` ne se relit que si on le demande.
const prete = (octets) => ({ statut: 200, octets, get corps() { return JSON.parse(octets); } });

/** Une page d'œuvres. Gardée, elle est rendue sans prendre la voie ; sinon elle attend son tour, et se garde si elle est de celles-là. */
function lister(catalogue, filtres, { guichet, encoreLa, gardees }) {
  const cle = gardees === null ? null : cleDeListe(filtres);
  if (cle === null) {
    return guichet.passer(async () => ({ statut: 200, corps: await catalogue.lister(filtres) }), encoreLa);
  }
  const deja = gardees.lire(catalogue, cle);
  if (deja !== undefined) {
    return prete(deja);
  }
  return guichet.passer(async () => {
    // Celui qui était devant a pu la faire.
    let octets = gardees.lire(catalogue, cle);
    if (octets === undefined) {
      octets = enJson(await catalogue.lister(filtres));
      gardees.garder(catalogue, cle, octets);
    }
    return prete(octets);
  }, encoreLa);
}

async function lireLApi(catalogue, cible, { guichet, client, encoreLa, gardees, syntheses }) {
  const [chemin, ...suite] = cible.split('?');
  const requete = suite.join('?');
  guichet.compter(client, 'lecture');
  // Les avis ne viennent pas du catalogue : leur synthèse s'en passe.
  const [, titre] = /^\/api\/oeuvres\/(Q[1-9][0-9]{0,11})\/synthese$/.exec(chemin) ?? [];
  if (titre !== undefined && syntheses !== null) {
    return suite.length > 0 ? MAUVAIS : { statut: 200, corps: await syntheses.pour(titre) };
  }
  if (titre !== undefined) {
    return INTROUVABLE;
  }
  if (catalogue === null) {
    return SANS_CATALOGUE;
  }
  if (chemin === '/api/oeuvres') {
    const filtres = lireLesFiltres(requete, catalogue);
    if (filtres === null) {
      return MAUVAIS;
    }
    guichet.compter(client, 'recherche');
    return lister(catalogue, filtres, { guichet, encoreLa, gardees });
  }
  if (suite.length > 0) {
    return MAUVAIS;
  }
  if (chemin === '/api/etat') {
    return { statut: 200, corps: catalogue.etat() };
  }
  if (chemin === '/api/accueil') {
    return { statut: 200, corps: await catalogue.accueil() };
  }
  const [, q] = /^\/api\/oeuvres\/(Q[1-9][0-9]{0,11})$/.exec(chemin) ?? [];
  const fiche = q === undefined ? null : await catalogue.fiche(q);
  return fiche === null ? INTROUVABLE : { statut: 200, corps: fiche };
}

/** Un corps en JSON, sans un seul chevron ni séparateur de ligne d'Unicode : aucun lecteur ne peut le prendre pour une page. */
export function enJson(corps) {
  return Buffer.from(JSON.stringify(corps).replace(/[<>\u2028\u2029]/g, (c) => `\\u${c.charCodeAt(0).toString(16).padStart(4, '0')}`), 'utf8');
}
