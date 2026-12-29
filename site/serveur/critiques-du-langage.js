// Les critiques d'un titre, lues auprès du serveur du langage (GET /oeuvres/:oeuvre/critiques, CONTRAT.md) pour en tirer la synthèse.
// Le serveur a son propre lecteur, et n'emprunte pas celui de la page (site/reseau.js), qui porte les mots de passe et le jeton : celui-ci
// ne sait que lire deux routes publiques, sur cet ordinateur, sans compte ni cookie. Ce que valent les lignes, site/source.js le contrôle,
// comme pour la page ; il reçoit ce lecteur-ci et n'ouvre pas le sien.

import { longueur } from '../site/regles.js';
import { creerSource } from '../site/source.js';

/** Combien de temps une lecture sert, en millisecondes : une critique supprimée peut rester citée jusque-là, sans son bouton. */
const GARDE = 60_000;
/** Le catalogue du langage change peu : il se relit toutes les dix minutes. */
const GARDE_DU_CATALOGUE = 10 * GARDE;

/** Le temps d'une demande, réponse lue comprise, en millisecondes. */
export const DELAI = 15_000;
/** La plus longue réponse acceptée, en octets : une page a 65 536 octets de textes, six fois plus une fois échappés. */
export const OCTETS_MAX = 512 * 1024;
const LIGNES_MAX = 20;
const DATE_MAX = 253_402_300_799; // Le 31 décembre 9999, en secondes.
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** Les deux seules lectures, et les lignes que chacune rend. */
const ROUTES = Object.freeze({ 'GET /oeuvres': 'Oeuvre', 'GET /oeuvres/:oeuvre/critiques': 'Critique' });

/** Les clés et les types de ces lignes, tels que le contrat les écrit (un essai les compare à ceux de la page). */
export const LIGNES = Object.freeze({
  Oeuvre: { id: 'Id', titre: 'Text<1..300>', titre_original: 'Text<1..300>', annee: 'Int<1870..2100>', annee_fin: 'Int<0..2100>', serie: 'Bool',
    saisons: 'Int<0..100>', duree: 'Int<0..1000>', auteurs: 'Text<0..300>', pays: 'Text<0..300>', genres: 'Text<0..300>', resume: 'Text<0..600>',
    wikidata: 'Text<0..13>' },
  Critique: { id: 'Id', oeuvre: 'Ref<Oeuvre>', auteur: 'Ref<User>', saison: 'Int<0..100>', note: 'Int<1..10>', scenario: 'Int<0..10>',
    interpretation: 'Int<0..10>', image_son: 'Int<0..10>', rythme: 'Int<0..10>', pour: 'Text<0..140>', contre: 'Text<0..140>',
    texte: 'Text<200..5000>', divulgache: 'Bool', posee: 'Int now', modifiee: 'Int changed' },
});

const estUneReference = (v) => typeof v === 'string' && UUID.test(v);
const entreBornes = (v, min, max) => Number.isInteger(v) && v >= min && v <= max;

function estDuType(type, v) {
  const [, sorte, min, max] = /^(Int|Text)<(\d+)\.\.(\d+)>$/.exec(type) ?? [];
  if (sorte === 'Int') {
    return entreBornes(v, Number(min), Number(max));
  }
  if (sorte === 'Text') {
    // Un caractère tient en deux unités au plus : un texte démesuré se refuse sans être parcouru.
    return typeof v === 'string' && v.length <= 2 * Number(max) && entreBornes(longueur(v), Number(min), Number(max));
  }
  if (type === 'Bool') {
    return typeof v === 'boolean';
  }
  return ['Int now', 'Int changed'].includes(type) ? entreBornes(v, 0, DATE_MAX) : estUneReference(v);
}

/** Une panne, sans rien recopier de ce que dit l'autre serveur : elle finit dans la console. */
const panne = (raison) => new Error(`Le serveur des critiques n’a pas donné la réponse attendue (${raison}).`);

/** Le corps d'une réponse, tant que `signal` court : selon la version de Node, celui donné à fetch ne couvre pas toujours cette lecture. */
async function lireLeJson(reponse, signal) {
  signal.throwIfAborted();
  const morceaux = [];
  let taille = 0;
  const lecteur = reponse.body.getReader();
  const arreter = () => { lecteur.cancel(signal.reason).catch(() => {}); };
  signal.addEventListener('abort', arreter, { once: true });
  try {
    for (let lu = await lecteur.read(); !lu.done; lu = await lecteur.read()) {
      taille += lu.value.length;
      if (taille > OCTETS_MAX) {
        arreter();
        throw panne('trop longue');
      }
      morceaux.push(lu.value);
    }
  } finally {
    signal.removeEventListener('abort', arreter);
  }
  signal.throwIfAborted(); // Arrêtée, la lecture finit comme si la réponse était complète.
  return JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(Buffer.concat(morceaux)));
}

/** Une page de lignes : { lignes, suite, ecartees }. Une ligne mal formée s'écarte seule ; une page mal formée est une panne. */
function lirePage(lu, types, apres) {
  if (!Array.isArray(lu?.lignes) || lu.lignes.length > LIGNES_MAX
    || !(lu.suite === null || (estUneReference(lu.suite) && (apres === undefined || lu.suite > apres)))) {
    throw panne('mal formée');
  }
  const cles = Object.keys(types);
  const bonnes = lu.lignes.filter((ligne) => ligne !== null && typeof ligne === 'object'
    && cles.every((cle) => Object.hasOwn(ligne, cle) && estDuType(types[cle], ligne[cle])));
  // Les seules clés du contrat.
  return { lignes: bonnes.map((ligne) => Object.fromEntries(cles.map((cle) => [cle, ligne[cle]]))), suite: lu.suite,
    ecartees: lu.lignes.length - bonnes.length };
}

/** Le lecteur des deux routes, sur le port donné de cet ordinateur : un port, jamais une adresse. `delai` : pour les essais. */
export function lecteurDesRoutes(port, { delai = DELAI } = {}) {
  if (!Number.isInteger(port) || port < 1 || port > 65_535) {
    throw new RangeError('Port du langage invalide.');
  }
  return Object.freeze({
    async appeler(route, { id, apres } = {}) {
      if (!Object.hasOwn(ROUTES, route)) {
        throw new RangeError('Le serveur ne lit que le catalogue et les critiques d’un titre.');
      }
      const chemin = route.slice('GET '.length);
      if (chemin.includes(':') !== (id !== undefined) || ![id, apres].every((v) => v === undefined || estUneReference(v))) {
        throw new RangeError('Référence mal formée.');
      }
      const signal = AbortSignal.timeout(delai);
      const reponse = await fetch(`http://127.0.0.1:${port}${chemin.replace(':oeuvre', id)}${apres === undefined ? '' : `?apres=${apres}`}`,
        { method: 'GET', credentials: 'omit', redirect: 'error', referrerPolicy: 'no-referrer', cache: 'no-store',
          headers: { Accept: 'application/json' }, signal });
      if (reponse.status !== 200 || !/^application\/json\b/.test(reponse.headers.get('content-type') ?? '')) {
        reponse.body?.cancel().catch(() => {});
        throw panne(reponse.status);
      }
      return lirePage(await lireLeJson(reponse, signal), LIGNES[ROUTES[route]], apres);
    },
  });
}

/** `port` : celui du serveur du langage. Rend ce que Syntheses attend : lireLesCritiques(q). */
export function lecteurDuLangage(port, { horloge = () => performance.now() } = {}) {
  const langage = lecteurDesRoutes(port);
  const lues = new Map(); // Q… -> { jusqua, critiques : une promesse }
  let source = null;
  let sourceJusqua = 0;

  async function lire(q) {
    const { critiques, complete } = await source.critiquesDe(q);
    // Une partie des critiques ne dit rien de toutes : la fiche n'en tire pas de note non plus.
    return complete ? critiques : [];
  }

  return async (q) => {
    if (source === null || horloge() >= sourceJusqua) {
      source = creerSource({ mode: 'langage', langage });
      sourceJusqua = horloge() + GARDE_DU_CATALOGUE;
    }
    // Seuls les titres du catalogue se demandent, et se gardent : une adresse inventée ne coûte rien.
    if (await source.lireOeuvre(q) === null) {
      return [];
    }
    const lue = lues.get(q);
    if (lue !== undefined && horloge() < lue.jusqua) {
      return lue.critiques;
    }
    const entree = { jusqua: horloge() + GARDE, critiques: lire(q) };
    lues.set(q, entree);
    entree.critiques.catch(() => {
      if (lues.get(q) === entree) {
        lues.delete(q);
      }
    });
    return entree.critiques;
  };
}
