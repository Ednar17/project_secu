// La boucle qui relève les notes d'une source (TVmaze, Trakt, TMDB), œuvre par œuvre, les plus connues d'abord. Elle range dans
// brut/releves/<source>/ des tranches de lignes [œuvre, relevé ou null, jour, son numéro chez la source, si elle en a un] : c'est aussi le cache, et ce qui y est frais ne se
// redemande pas. Chaque réponse s'écrit aussitôt : arrêtée n'importe quand, elle reprend à la suivante.
//
// Les plafonds sont dans le code, et aucune option ne les relève. Trakt interdit de recopier son catalogue, même par morceaux : on ne
// lui demande que les œuvres les plus connues, 2 000 en tout. Davantage se demande à Trakt, pas au programme. La licence de TVmaze, elle, permet la copie : ses plafonds
// (outils/sources/index.js) ne ménagent que son service.

import { promises as fsp } from 'node:fs';
import path from 'node:path';

import { synthese } from '../../site/synthese.js';
import { relireReleve } from '../catalogue/relecture.js';
import { ecrire, lireJson, poserLeVerrou, rendreLeVerrou } from '../fichiers.js';
import { ATTENTE_MAX } from '../wikidata/client.js';
import { Arret, creerClient } from './client.js';

/** Demandes envoyées au plus par lancement et par jour (UTC), et œuvres gardées au plus, par source. */
export const PLAFONDS = Object.freeze({ execution: 500, jour: 1000, total: 2000 });
export const plafondsDe = (source) => source.plafonds ?? PLAFONDS;
/** Le plus d'œuvres d'une tranche : chaque réponse récrit la sienne. */
const PAR_TRANCHE = 500;
/** L'âge, en jours, où une réponse se redemande. */
export const FRAICHEUR = 90;
/** Des réponses illisibles de suite : la source a changé de format, on n'insiste pas. */
export const ILLISIBLES_MAX = 5;

const JOUR = 24 * 3600 * 1000;
const enJour = (ms) => new Date(ms).toISOString().slice(0, 10);
const age = (date, jour) => (Date.parse(jour) - Date.parse(date)) / JOUR;
const enLignes = (lignes) => lignes.map((l) => `${JSON.stringify(l)}\n`).join('');

async function tranches(dossier) {
  const noms = await fsp.readdir(dossier).catch((erreur) => {
    if (erreur.code === 'ENOENT') {
      return [];
    }
    throw erreur;
  });
  return noms.filter((nom) => /^[0-9]{4}\.jsonl$/.test(nom)).sort();
}

/** Les lignes [œuvre, relevé, jour] d'une tranche ; ce qui n'en est pas une s'ignore, et se redemandera. */
async function lignesDe(fichier) {
  return (await fsp.readFile(fichier, 'utf8')).split('\n').flatMap((ligne) => {
    try {
      const lue = JSON.parse(ligne);
      return Array.isArray(lue) && typeof lue[0] === 'string' && /^20[0-9]{2}-[0-9]{2}-[0-9]{2}$/.test(lue[2]) ? [lue] : [];
    } catch {
      return [];
    }
  });
}

/** Les œuvres déjà demandées, et le jour de leur dernière réponse. */
export async function lireLeCache(dossier) {
  const cache = new Map();
  for (const nom of await tranches(dossier)) {
    for (const [q, , jour] of await lignesDe(path.join(dossier, nom))) {
      cache.set(q, jour);
    }
  }
  return cache;
}

/** Efface du disque les réponses que les conditions de la source ne permettent plus de garder ; toutes, si `tout`. */
export async function effacer(dossier, { conservation }, jour, tout = false) {
  let effacees = 0;
  for (const nom of await tranches(dossier)) {
    const fichier = path.join(dossier, nom);
    const lignes = await lignesDe(fichier);
    const gardees = tout ? [] : lignes.filter(([, , date]) => conservation === null || age(date, jour) <= conservation);
    effacees += lignes.length - gardees.length;
    if (gardees.length === 0) {
      await fsp.rm(fichier);
    } else if (gardees.length < lignes.length) {
      await ecrire(fichier, enLignes(gardees));
    }
  }
  return effacees;
}

/** Ce qu'il faut d'une œuvre pour la demander : des dizaines de milliers de fiches entières prendraient trop de mémoire. */
const enBref = ({ q, type, imdb, tmdb, trakt, tvmaze }) => ({ q, type, imdb, tmdb, trakt, tvmaze });

/**
 * Les œuvres à demander, dans l'ordre du catalogue (les plus connues d'abord), sous le plafond en tout. Des films, seuls ceux qui
 * n'ont pas de note de synthèse. `oeuvres` se lit jusqu'où il faut, pas plus loin.
 */
export async function choisir({ oeuvres, source, cache, type, jour }) {
  const aDemander = [];
  const { total } = plafondsDe(source);
  let [sansAdresse, fraiches, neuves, revues] = [0, 0, 0, 0];
  for await (const o of oeuvres) {
    // Le plafond est plein, et tout le cache a été revu : la suite du catalogue n'apprendrait rien.
    if (cache.size + neuves >= total && revues >= cache.size) {
      break;
    }
    const connue = cache.get(o.q);
    revues += connue === undefined ? 0 : 1;
    if (o.type !== type || (connue === undefined && type === 'film' && synthese(o.scores).note !== null)) {
      continue;
    }
    if (connue !== undefined && age(connue, jour) < FRAICHEUR) {
      fraiches += 1;
    } else if (source.adresse(o) === null) {
      sansAdresse += 1;
    } else if (connue !== undefined) {
      aDemander.push(enBref(o));
    } else if (cache.size + neuves < total) {
      neuves += 1;
      aDemander.push(enBref(o));
    }
  }
  return { aDemander, sansAdresse, fraiches };
}

/** Ce qui a été envoyé ce jour, et l'instant avant lequel ne rien envoyer. Illisible, on n'envoie rien : on ne sait plus où l'on en est. */
export async function lireLeCompte(dossier, maintenant) {
  const lu = await lireJson(path.join(dossier, 'compte.json')).catch(() => undefined);
  const { jour, envoyees, pasAvant } = lu ?? {};
  if (lu !== null && !(typeof jour === 'string' && Number.isSafeInteger(envoyees) && envoyees >= 0 && Number.isFinite(pasAvant))) {
    throw new Arret('compte.json, qui compte les demandes du jour, est illisible : rien n’est envoyé. Effacez-le demain pour repartir.');
  }
  const attente = lu !== null && pasAvant - maintenant <= ATTENTE_MAX ? pasAvant : 0;
  return { jour: enJour(maintenant), envoyees: jour === enJour(maintenant) ? envoyees : 0, pasAvant: attente };
}

/**
 * Relève, pour de vrai, `max` œuvres au plus. Rend { envoyees, notees, sansNote, inconnues, illisibles, effacees, raison } ; `raison` est null si
 * tout est fait.
 */
export async function relever({ source, cles, dossier, oeuvres, type, max = plafondsDe(source).execution, horloge = Date.now, dire = () => {}, ...reseau }) {
  const bilan = { envoyees: 0, notees: 0, sansNote: 0, inconnues: 0, illisibles: 0, effacees: 0, raison: null };
  const [plafonds, appels] = [plafondsDe(source), source.appels ?? 1];
  const plein = () => new Arret(`Plafond de ce lancement atteint (${bilan.envoyees} demandes).`);
  await poserLeVerrou(path.join(dossier, 'verrou.json'));
  try {
    const compte = await lireLeCompte(dossier, horloge());
    if (horloge() < compte.pasAvant) {
      throw new Arret(`${source.nom} a demandé d’attendre : encore ${Math.ceil((compte.pasAvant - horloge()) / 60_000)} min.`);
    }
    const garder = () => ecrire(path.join(dossier, 'compte.json'), JSON.stringify(compte));
    bilan.effacees = await effacer(dossier, source, enJour(horloge()));
    const { aDemander } = await choisir({ oeuvres, source, cache: await lireLeCache(dossier), type, jour: enJour(horloge()) });
    const client = creerClient({ source, cles, horloge, dire, ...reseau,
      async compter() {
        if (compte.jour !== enJour(horloge())) {
          Object.assign(compte, { jour: enJour(horloge()), envoyees: 0 });
        }
        if (bilan.envoyees >= appels * Math.min(max, plafonds.execution)) {
          throw plein();
        }
        if (compte.envoyees >= plafonds.jour) {
          throw new Arret(`Plafond du jour atteint (${compte.envoyees} demandes) : à reprendre demain.`);
        }
        // Comptée avant de partir : coupé au milieu, on en compte une de trop, jamais une de moins.
        compte.envoyees += 1;
        bilan.envoyees += 1;
        await garder();
      },
      async noter(instant) {
        compte.pasAvant = instant;
        await garder();
      } });
    if (source.licence !== undefined) {
      await ecrire(path.join(dossier, 'LICENCE.txt'), source.licence);
    }
    let derniere = Number((await tranches(dossier)).at(-1)?.slice(0, 4) ?? 0);
    let lignes = [];
    let [deSuite, faites] = [0, 0];
    for (const o of aDemander) {
      if (faites >= max) {
        throw plein();
      }
      faites += 1;
      const { releve = null, numero, inconnue, illisible } = await client.demander(o, () => enJour(horloge()));
      // Relu comme le relira la construction du catalogue : ce qu'elle refuserait ne s'écrit pas.
      if (illisible === true || (releve !== null && relireReleve([o.q, releve], source, enJour(horloge())) === null)) {
        bilan.illisibles += 1;
        deSuite += 1;
        if (deSuite >= ILLISIBLES_MAX) {
          throw new Arret(`${deSuite} réponses illisibles de suite : ${source.nom} a dû changer de format.`);
        }
        continue;
      }
      deSuite = 0;
      bilan[inconnue === true ? 'inconnues' : releve === null ? 'sansNote' : 'notees'] += 1;
      if (lignes.length === PAR_TRANCHE) {
        derniere += 1;
        lignes = [];
      }
      lignes.push([o.q, releve, enJour(horloge()), ...(source.numeroDe === undefined ? [] : [numero ?? null])]);
      await ecrire(path.join(dossier, `${String(derniere + 1).padStart(4, '0')}.jsonl`), enLignes(lignes));
    }
  } catch (erreur) {
    if (!(erreur instanceof Arret)) {
      throw erreur;
    }
    bilan.raison = erreur.message;
  } finally {
    rendreLeVerrou(dossier);
  }
  return bilan;
}
