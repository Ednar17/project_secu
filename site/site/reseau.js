// Le seul endroit de la page qui parle au réseau, et seulement au serveur de la page (connect-src 'self'). Deux familles d'adresses,
// sans recouvrement (CONTRAT.md), chacune avec son propre appel :
//   demander()          le catalogue, sous api/ : en lecture, sans cookie, sans jeton, avec des paramètres connus d'avance ;
//   ouvrirLeLangage()   les comptes et les critiques : les routes du contrat, le cookie de la session et le jeton contre les
//                       requêtes forgées, qui reste dans ce module, en mémoire.
// Les réponses sont des données : leur forme est vérifiée ici (une réponse d'un autre genre est une panne), et leurs textes
// s'affichent par el(). Ce que dit un serveur en erreur n'est ni lu, ni recopié, ni écrit dans la console.

import { identifiantWikidata } from './externe.js';
import { longueur } from './regles.js';
import { lireLaReponse } from './synthese-avis.js';

/** La plus longue réponse acceptée du catalogue, en octets. */
export const OCTETS_MAX = 2 * 1024 * 1024;
const DELAI = 15_000;
const CHEMINS = /^(?:etat|accueil|oeuvres|oeuvres\/Q[1-9][0-9]{0,11}(?:\/synthese)?)$/;
/** Ce qu'une demande au catalogue peut porter (PARAMETRES, serveur/api.js) : rien qui vienne d'un compte. */
const PARAMETRES = new Set(['type', 'forme', 'genre', 'pays', 'de', 'a', 'notees', 'recherche', 'tri', 'page']);

// La forme de chaque réponse : ce que la page en lit, et de quel genre. Un champ de plus ne gêne pas.
const texte = (v) => typeof v === 'string';
const booleen = (v) => typeof v === 'boolean';
const entier = (min, max = Number.MAX_SAFE_INTEGER) => (v) => Number.isInteger(v) && v >= min && v <= max;
const parmi = (...valeurs) => (v) => valeurs.includes(v);
/** Ce qu'un serveur lancé avant une mise à jour du site ne dit pas encore. */
const absentOu = (forme) => (v) => v === undefined || forme(v);
const ouRien = (forme) => (v) => v === null || forme(v);
const liste = (forme) => (v) => Array.isArray(v) && v.every(forme);
const objet = (champs) => (v) => v !== null && typeof v === 'object' && Object.entries(champs).every(([cle, forme]) => forme(v[cle]));
const compte = entier(0);
const parType = liste(objet({ nom: texte, films: compte, series: compte }));
const CARTE = { q: (v) => texte(v) && identifiantWikidata(v) === v, type: parmi('film', 'serie'), formes: liste(texte), titre: texte, original: ouRien(texte),
  annee: ouRien(entier(0)), fin: ouRien(entier(0)), genres: liste(texte), pays: liste(texte), par: liste(texte), role: texte, note: ouRien(entier(0, 100)),
  sources: compte, ecart: ouRien(entier(0, 100)) };
const cartes = liste(objet(CARTE));
const fiche = objet({ ...CARTE, minutes: ouRien((v) => liste(entier(0))(v) && v.length === 2), saisons: ouRien(compte), episodes: ouRien(compte),
  scores: liste(objet({ note: texte, par: ouRien(texte), source: ouRien(texte), methode: ouRien(texte), nombre: ouRien(compte), date: ouRien(texte), fiche: absentOu(entier(1)) })) });
const REPONSES = Object.freeze({
  etat: objet({ releve: ouRien(objet({ de: texte, a: texte })), echantillon: booleen, films: compte, series: compte, avecScore: compte, avecNote: compte,
    seriesAvecNote: compte, seriesAvecNoteCommune: absentOu(compte), sources: liste(objet({ nom: texte, oeuvres: compte })), genres: parType, pays: parType }),
  accueil: objet({ films: cartes, series: cartes, cetteAnnee: cartes, mieuxNotees: cartes, desaccords: cartes, vedette: ouRien(fiche) }),
  oeuvres: objet({ total: compte, page: entier(1), pages: entier(1), oeuvres: cartes, corrections: liste(objet({ tape: texte, lu: texte })),
    absents: liste(texte), coupee: booleen }),
});

function aLaBonneForme(chemin, lu) {
  const [, q, suite] = chemin.split('/');
  if (suite === 'synthese') {
    return lireLaReponse(lu) !== null;
  }
  return q === undefined ? REPONSES[chemin](lu) : fiche(lu) && lu.q === q;
}

// Un serveur occupé dit dans combien de secondes revenir : on revient de soi-même, deux fois, s'il ne demande pas trop.
const RETOURS = 2;
const ATTENTE_MAX = 5;

/** `code` : 'introuvable' (rien à cette adresse, ou une demande que le serveur refuse), 'occupe' (trop de demandes) ou 'panne'. */
export class ErreurDeLApi extends Error {
  constructor(code) {
    super(`Le serveur n’a pas donné la réponse attendue (${code}).`);
    this.code = code;
  }
}

const estDuJson = (reponse) => /^application\/json\b/.test(reponse.headers.get('content-type') ?? '');

/** Le JSON d'une réponse, lu morceau par morceau : au-delà de `max` octets, la lecture s'arrête là. */
async function lireLeJson(reponse, max) {
  const lecteur = reponse.body.getReader();
  const decodeur = new TextDecoder('utf-8', { fatal: true });
  let octets = 0;
  let texteLu = '';
  for (;;) {
    const { done, value } = await lecteur.read();
    if (done) {
      return JSON.parse(texteLu + decodeur.decode());
    }
    octets += value.byteLength;
    if (octets > max) {
      lecteur.cancel().catch(() => {});
      throw new RangeError('Réponse trop longue.');
    }
    texteLu += decodeur.decode(value, { stream: true });
  }
}

async function lire(reponse, chemin) {
  if (!estDuJson(reponse)) {
    throw new ErreurDeLApi('panne');
  }
  if (reponse.status === 429) {
    throw new ErreurDeLApi('occupe');
  }
  if (!reponse.ok) {
    throw new ErreurDeLApi(reponse.status === 404 || reponse.status === 400 ? 'introuvable' : 'panne');
  }
  const lu = await lireLeJson(reponse, OCTETS_MAX);
  if (!aLaBonneForme(chemin, lu)) {
    throw new ErreurDeLApi('panne');
  }
  return lu;
}

/** Demande une réponse au serveur : 'etat', 'accueil', 'oeuvres' (avec ses paramètres ; un vide ne part pas), 'oeuvres/Q123' ou 'oeuvres/Q123/synthese'. */
export async function demander(chemin, parametres = {}) {
  if (typeof chemin !== 'string' || !CHEMINS.test(chemin) || chemin.endsWith('\n')) {
    throw new RangeError('Adresse inconnue du serveur.');
  }
  if (!Object.keys(parametres).every((nom) => PARAMETRES.has(nom))) {
    throw new RangeError('Paramètre inconnu du catalogue.');
  }
  const suite = new URLSearchParams(Object.entries(parametres).filter(([, valeur]) => valeur !== '')).toString();
  try {
    for (let retours = 0; ; retours += 1) {
      const reponse = await fetch(`api/${chemin}${suite === '' ? '' : `?${suite}`}`, { credentials: 'omit', redirect: 'error',
        referrerPolicy: 'no-referrer', cache: 'no-store', headers: { Accept: 'application/json' }, signal: AbortSignal.timeout(DELAI) });
      const attendre = /^[0-9]$/.test(reponse.headers.get('retry-after') ?? '') ? Number(reponse.headers.get('retry-after')) : Infinity;
      if (reponse.status !== 429 || retours === RETOURS || attendre > ATTENTE_MAX) {
        return await lire(reponse, chemin);
      }
      await new Promise((resoudre) => {
        setTimeout(resoudre, 1000 * attendre);
      });
    }
  } catch (erreur) {
    throw erreur instanceof ErreurDeLApi ? erreur : new ErreurDeLApi('panne');
  }
}

// ---------------------------------------------------------------------------------------------------------------
// Les comptes et les critiques, servis par le langage (CONTRAT.md).

/** La plus longue réponse acceptée du langage, en octets : une page a 65 536 octets de textes, six fois plus une fois échappés. */
export const OCTETS_MAX_DU_LANGAGE = 512 * 1024;
const LIGNES_MAX = 20;
const DATE_MAX = 253_402_300_799; // Le 31 décembre 9999, en secondes.
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const JETON = /^[A-Za-z0-9_-]{43}$/;

/** Un `Id` ou un `Ref` : un uuid en minuscules. */
export const estUneReference = (v) => texte(v) && UUID.test(v);

/** Vrai pour une adresse électronique que l'hôte admet : ASCII sans espace, un seul « @ », ni au début ni à la fin. */
export const estUnCourriel = (v) => texte(v) && v.length >= 3 && v.length <= 254 && /^[!-?A-~]+@[!-?A-~]+$/.test(v);

/** Le contrôle d'une valeur d'après son type, écrit comme dans le contrat : Int<1..10>, Text<0..140>, Bool, Ref<Oeuvre>… */
function formeDuType(type) {
  // `handle` : un nom public. Son alphabet et ses sosies ne se jugent que dans la base (CONTRAT.md, POST /profils).
  const bornes = /^(Int|Text)<(\d+)\.\.(\d+)>(?: handle)?$/.exec(type);
  if (bornes !== null) {
    const [min, max] = [Number(bornes[2]), Number(bornes[3])];
    // Un caractère tient en deux unités au plus : un texte démesuré se refuse sans être parcouru.
    return bornes[1] === 'Int' ? entier(min, max) : (v) => texte(v) && v.length <= 2 * max && longueur(v) >= min && longueur(v) <= max;
  }
  const autres = { Bool: booleen, Id: estUneReference, Email: estUnCourriel, 'Int now': entier(0, DATE_MAX), 'Int changed': entier(0, DATE_MAX) };
  return /^Ref<\w+>$/.test(type) ? estUneReference : autres[type];
}

const formesDe = (types) => Object.entries(types).map(([cle, type]) => [cle, formeDuType(type)]);

/** Les clés et les types de chaque ligne rendue, tels que le contrat les écrit (tests/langage.test.js les compare). */
export const LIGNES_DU_LANGAGE = Object.freeze({
  Oeuvre: { id: 'Id', titre: 'Text<1..300>', titre_original: 'Text<1..300>', annee: 'Int<1870..2100>', annee_fin: 'Int<0..2100>', serie: 'Bool',
    saisons: 'Int<0..100>', duree: 'Int<0..1000>', auteurs: 'Text<0..300>', pays: 'Text<0..300>', genres: 'Text<0..300>', resume: 'Text<0..600>',
    wikidata: 'Text<0..13>' },
  Critique: { id: 'Id', oeuvre: 'Ref<Oeuvre>', auteur: 'Ref<User>', saison: 'Int<0..100>', note: 'Int<1..10>', scenario: 'Int<0..10>',
    interpretation: 'Int<0..10>', image_son: 'Int<0..10>', rythme: 'Int<0..10>', pour: 'Text<0..140>', contre: 'Text<0..140>',
    texte: 'Text<200..5000>', divulgache: 'Bool', posee: 'Int now', modifiee: 'Int changed' },
  Profil: { id: 'Id', compte: 'Ref<User>', pseudo: 'Text<3..30> handle' },
});
const FORMES_DES_LIGNES = Object.fromEntries(Object.entries(LIGNES_DU_LANGAGE).map(([nom, types]) => [nom, formesDe(types)]));

const CONTENU = { saison: 'Int<0..100>', note: 'Int<1..10>', scenario: 'Int<0..10>', interpretation: 'Int<0..10>', image_son: 'Int<0..10>', rythme: 'Int<0..10>',
  pour: 'Text<0..140>', contre: 'Text<0..140>', texte: 'Text<200..5000>', divulgache: 'Bool' };
const COMPTE = { email: 'Email', password: 'Text<15..200>' };
/**
 * Toutes les routes du langage que la page connaît ; aucune autre ne part. `corps` : ses clés et leurs types ; `plafond` : en octets ;
 * `jeton` : l'en-tête Badge-Jeton est exigé ; `rend` : 'vrai', 'jeton', 'reference' ou le nom des lignes d'une page.
 */
export const ROUTES_DU_LANGAGE = Object.freeze({
  'POST /badge/signup': { corps: COMPTE, plafond: 3775, rend: 'vrai' },
  'POST /badge/login': { corps: COMPTE, plafond: 3775, rend: 'jeton' },
  'POST /badge/logout': { jeton: true, rend: 'vrai' },
  'GET /badge': { rend: 'jeton' },
  'POST /critiques': { jeton: true, plafond: 32_997, rend: 'reference', corps: { oeuvre: 'Ref<Oeuvre>', ...CONTENU } },
  'PATCH /critiques/:id': { jeton: true, plafond: 32_949, rend: 'reference', corps: CONTENU },
  'DELETE /critiques/:id': { jeton: true, rend: 'reference' },
  'POST /profils': { jeton: true, corps: { pseudo: 'Text<3..30>' }, plafond: 1218, rend: 'reference' },
  'GET /oeuvres': { rend: 'Oeuvre' },
  'GET /critiques': { rend: 'Critique' },
  'GET /profils': { rend: 'Profil' },
  'GET /oeuvres/:oeuvre/critiques': { rend: 'Critique' },
  'GET /comptes/:compte/profil': { rend: 'Profil' },
  'GET /moi/profil': { rend: 'Profil' },
  'GET /moi/critiques': { rend: 'Critique' },
});

const CODES = Object.freeze({ 400: 'refusee', 401: 'connexion', 403: 'acces', 404: 'introuvable', 405: 'methode', 408: 'lente', 414: 'grosse',
  421: 'hote', 429: 'trop', 431: 'grosse', 500: 'interne', 501: 'non-servie', 503: 'indisponible' });

/**
 * `code` : un mot de CODES, ou 'panne' (réseau coupé, délai passé, réponse mal formée).
 * `incertain` : une écriture dont on ne sait pas si elle a abouti ; il faut relire avant de renvoyer. Rien de ce que dit le serveur, ni de
 * ce qu'on lui a envoyé, n'entre dans cette erreur : elle peut finir dans la console.
 */
export class ErreurDuLangage extends Error {
  constructor(code, incertain = false) {
    super(`Le serveur des critiques n’a pas donné la réponse attendue (${code}).`);
    this.code = code;
    this.incertain = incertain;
  }
}

function adresseDuLangage(chemin, id, apres) {
  const attendu = /:\w+/.test(chemin);
  if (attendu !== (id !== undefined) || (attendu && !estUneReference(id)) || (apres !== undefined && !estUneReference(apres))) {
    throw new RangeError('Référence mal formée.');
  }
  return chemin.replace(/:\w+/, id) + (apres === undefined ? '' : `?apres=${apres}`);
}

/** Le corps en JSON, avec les clés du contrat exactement ; une faute se dit sans recopier la valeur. */
function corpsEnTexte({ corps: types, plafond }, corps) {
  if ((types === undefined) !== (corps === undefined)) {
    throw new RangeError('Cette route a un corps, ou n’en a pas : voir CONTRAT.md.');
  }
  if (types === undefined) {
    return undefined;
  }
  const formes = formesDe(types);
  if (Object.keys(corps).length !== formes.length || !formes.every(([cle, forme]) => Object.hasOwn(corps, cle)
    && forme(cle === 'password' && texte(corps[cle]) ? corps[cle].normalize('NFC') : corps[cle]))) {
    throw new RangeError('Corps hors du contrat.');
  }
  const ecrit = JSON.stringify(corps);
  if (new TextEncoder().encode(ecrit).length > plafond) {
    throw new RangeError('Corps au-delà du plafond de la route.');
  }
  return ecrit;
}

/** Une page de lignes : { lignes, suite, ecartees }. Une ligne mal formée s'écarte seule ; une page mal formée est une panne. */
function lirePage(lu, nom, apres) {
  const juste = objet({ lignes: liste((v) => v !== null && typeof v === 'object'), suite: ouRien(estUneReference) })(lu)
    && lu.lignes.length <= LIGNES_MAX && (lu.suite === null || apres === undefined || lu.suite > apres);
  if (!juste) {
    throw new ErreurDuLangage('panne');
  }
  const formes = FORMES_DES_LIGNES[nom];
  const bonnes = lu.lignes.filter((ligne) => formes.every(([cle, forme]) => Object.hasOwn(ligne, cle) && forme(ligne[cle])));
  // Les seules clés du contrat : ce qu'un serveur ajouterait n'entre pas dans la page.
  return { lignes: bonnes.map((ligne) => Object.fromEntries(formes.map(([cle]) => [cle, ligne[cle]]))), suite: lu.suite,
    ecartees: lu.lignes.length - bonnes.length };
}

/**
 * Le guichet du langage : `appeler(route, { id, apres, corps })` rend true, une référence ou une page { lignes, suite, ecartees }, ou lève
 * une ErreurDuLangage ; une demande hors du contrat lève une RangeError sans partir. Rien n'est renvoyé de soi-même : une écriture ne
 * part qu'une fois. Le jeton vit dans cette fonction, jamais rendu ; après un rechargement, il se redemande par GET /badge.
 */
export function ouvrirLeLangage() {
  let jeton = null;

  async function appeler(nom, { id, apres, corps } = {}) {
    if (!Object.hasOwn(ROUTES_DU_LANGAGE, nom)) {
      throw new RangeError('Route inconnue du langage.');
    }
    const route = ROUTES_DU_LANGAGE[nom];
    const [methode, chemin] = nom.split(' ');
    const adresse = adresseDuLangage(chemin, id, apres);
    const body = corpsEnTexte(route, corps);
    const headers = { Accept: 'application/json', ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) };
    if (route.jeton) {
      if (jeton === null) {
        await appeler('GET /badge');
      }
      headers['Badge-Jeton'] = jeton;
    }
    const ecrit = methode !== 'GET';
    try {
      // L'hôte veut notre Origin sur une écriture : avec 'no-referrer', ce mode enverrait « null ».
      const reponse = await fetch(adresse, { method: methode, headers, body, credentials: 'same-origin', mode: 'same-origin', redirect: 'error',
        referrerPolicy: 'same-origin', cache: 'no-store', signal: AbortSignal.timeout(DELAI) });
      if (reponse.status !== 200 || !estDuJson(reponse)) {
        reponse.body?.cancel().catch(() => {});
        // Une erreur qui n'est pas du JSON ne vient pas de l'hôte : son code ne veut rien dire du contrat.
        const code = (estDuJson(reponse) && CODES[reponse.status]) || 'panne';
        throw new ErreurDuLangage(code, ecrit && ['panne', 'interne'].includes(code));
      }
      const lu = await lireLeJson(reponse, OCTETS_MAX_DU_LANGAGE);
      if (Object.hasOwn(LIGNES_DU_LANGAGE, route.rend)) {
        return lirePage(lu, route.rend, apres);
      }
      if (!{ vrai: (v) => v === true, jeton: (v) => texte(v) && JETON.test(v), reference: estUneReference }[route.rend](lu)) {
        throw new ErreurDuLangage('panne', ecrit);
      }
      if (route.rend === 'jeton') {
        jeton = lu;
        return true;
      }
      return lu;
    } catch (erreur) {
      const dite = erreur instanceof ErreurDuLangage ? erreur : new ErreurDuLangage('panne', ecrit);
      if (['connexion', 'acces'].includes(dite.code)) {
        jeton = null; // Fini, ou remplacé par un autre onglet : le prochain appel en redemandera un.
      }
      throw dite;
    } finally {
      if (nom === 'POST /badge/logout') {
        jeton = null;
      }
    }
  }

  return Object.freeze({ appeler });
}
