// Récolte, dans Wikipédia, ce que la section « Accueil critique » de l'article français dit de chaque œuvre ou, à défaut, la section
// « Critical response » de l'article anglais. À lancer à la main :
//   node outils/accueil-critique/recolter.js [--max 2000]    demande ce qui manque, puis écrit le fichier du site
//   node outils/accueil-critique/recolter.js --brut          demande seulement, sans toucher au fichier du site
//   node outils/accueil-critique/recolter.js --sans-reseau   refait ce fichier avec les articles déjà reçus (ailleurs : --recus <dossier>, jamais écrit)
// Les œuvres : les premières du catalogue construit (donnees/catalogue/, ou --catalogue <oeuvres.jsonl>), sinon celles de l'échantillon.
// Les articles reçus se gardent dans donnees/catalogue/brut/accueil-critique/ (hors de git) : relancé après un arrêt, il reprend où il en
// était, mais pas avant la fin de l'attente que laisse un refus. Pour rafraîchir, effacer ce dossier. Le site, lui, n'appelle personne : il ne lit que site/accueil-critique-donnees.js.

import { createReadStream, existsSync, readFileSync } from 'node:fs';
import path from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';

import { ordreDeNotoriete } from '../../serveur/notoriete.js';
import { synthese } from '../../site/synthese.js';
import { ecrire, lireJson, poserLeVerrou, rendreLeVerrou } from '../fichiers.js';
import { Arret, LANGUES, PAR_DEMANDE, creerClient } from './client.js';
import { accueilDe, enModule } from './texte.js';

const DEPOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
const ECHANTILLON = path.join(DEPOT, 'donnees', 'echantillon', 'oeuvres.jsonl');
const BRUT = path.join(DEPOT, 'donnees', 'catalogue', 'brut', 'accueil-critique');
const ATTENTE = path.join(BRUT, 'attente.json');
const SORTIE = path.join(DEPOT, 'site', 'accueil-critique-donnees.js');
const CATALOGUE = path.join(DEPOT, 'donnees', 'catalogue', 'oeuvres.jsonl');
const MAX = 2000;
/** Le plus gros fichier que la page puisse avoir à charger, en octets. */
export const POIDS_MAX = 3_000_000;

/** Les œuvres les plus connues, dans l'ordre du site. */
export function lesPlusConnues(oeuvres, max) {
  const places = ordreDeNotoriete(oeuvres.map(({ q, type, annee, tmdb, langues, scores }) => (
    { numero: Number(q.slice(1)), type, annee, tmdb, langues, sources: synthese(scores).sources })));
  return places.slice(0, max).map((place) => oeuvres[place].q);
}

const lireArticle = (dossier, q, langue) => lireJson(path.join(dossier, langue === 'fr' ? `${q}.json` : `${q}.${langue}.json`));

/**
 * Ce que l'on sait d'une œuvre : { accueil, manque }. L'article français d'abord ; l'anglais seulement s'il ne dit rien. `manque` : la
 * langue de l'article à demander, null si l'on a tout ce qu'il faut.
 */
async function etatDe(dossier, q) {
  const recus = [];
  for (const langue of LANGUES) {
    const recu = await lireArticle(dossier, q, langue);
    if (recu === null) {
      return { accueil: null, recus, manque: langue };
    }
    recus.push(recu);
    const accueil = recu.article === null ? null : accueilDe({ ...recu, langue });
    if (accueil !== null) {
      return { accueil, recus, manque: null };
    }
  }
  return { accueil: null, recus, manque: null };
}

/** Demande ce qui manque au dossier : les noms d'articles, par paquets, puis les articles, un par un, chacun écrit dès qu'il arrive. */
export async function recevoir({ qs, dossier, client, jour, dire = () => {} }) {
  for (let i = 0; i < qs.length; i += PAR_DEMANDE) {
    const manquants = [];
    for (const q of qs.slice(i, i + PAR_DEMANDE)) {
      if ((await etatDe(dossier, q)).manque !== null) {
        manquants.push(q);
      }
    }
    const noms = manquants.length === 0 ? new Map() : await client.articles(manquants);
    for (const q of manquants) {
      for (let { manque } = await etatDe(dossier, q); manque !== null; { manque } = await etatDe(dossier, q)) {
        const nom = noms.get(q)[manque];
        const lu = nom === null ? null : await client.article(nom, manque);
        await ecrire(path.join(dossier, manque === 'fr' ? `${q}.json` : `${q}.${manque}.json`), JSON.stringify({ q, date: jour, ...lu ?? { article: null } }));
      }
    }
    if (manquants.length > 0) {
      dire(`${i + PAR_DEMANDE} sur ${qs.length}`);
    }
  }
}

/** Ce que le site affichera de chaque œuvre reçue, et le compte de ce qui manque. Au-delà du poids permis, les moins connues restent dehors. */
export async function assembler({ qs, dossier, poidsMax = POIDS_MAX }) {
  const accueils = {};
  const compte = { demandees: qs.length, francais: 0, anglais: 0, sansArticle: 0, sansSection: 0, pasRecues: 0, horsPoids: 0 };
  let poids = 0;
  for (const q of qs) {
    const { accueil, recus, manque } = await etatDe(dossier, q);
    if (accueil === null) {
      compte[manque !== null ? 'pasRecues' : recus.every((r) => r.article === null) ? 'sansArticle' : 'sansSection'] += 1;
      continue;
    }
    poids += Buffer.byteLength(JSON.stringify(accueil)) + q.length + 8;
    if (poids > poidsMax) {
      compte.horsPoids += 1;
      continue;
    }
    accueils[q] = accueil;
    compte[accueil.langue === 'fr' ? 'francais' : 'anglais'] += 1;
  }
  return { accueils, compte };
}

/** Les `max` premières œuvres d'un catalogue construit : ses lignes sont déjà rangées, les plus connues d'abord. */
async function premieresDe(fichier, max) {
  const qs = [];
  const lignes = createInterface({ input: createReadStream(fichier, 'utf8'), crlfDelay: Infinity });
  for await (const ligne of lignes) {
    qs.push(JSON.parse(ligne).q);
    if (qs.length === max) {
      break;
    }
  }
  lignes.close();
  return qs;
}

async function lancer(args) {
  const rang = args.indexOf('--max');
  const max = rang === -1 ? MAX : Number(args[rang + 1]);
  if (!Number.isInteger(max) || max < 1 || max > MAX) {
    console.error(`--max attend un nombre de 1 à ${MAX}.`);
    return 1;
  }
  const ou = args.indexOf('--catalogue');
  const catalogue = ou === -1 ? CATALOGUE : path.resolve(args[ou + 1] ?? '');
  if (ou !== -1 && !existsSync(catalogue)) {
    console.error('--catalogue attend le fichier oeuvres.jsonl d’un catalogue construit.');
    return 1;
  }
  const qs = existsSync(catalogue) ? await premieresDe(catalogue, max)
    : lesPlusConnues(readFileSync(ECHANTILLON, 'utf8').split('\n').filter((l) => l !== '').map((l) => JSON.parse(l)), max);
  const rangRecus = args.indexOf('--recus');
  const recus = rangRecus === -1 ? BRUT : path.resolve(args[rangRecus + 1] ?? '');
  if (rangRecus !== -1 && (!args.includes('--sans-reseau') || !existsSync(recus))) {
    console.error('--recus attend un dossier d’articles reçus, avec --sans-reseau.');
    return 1;
  }
  let code = 0;
  if (!args.includes('--sans-reseau')) {
    const reste = Math.ceil(((await lireJson(ATTENTE))?.jusqua - Date.now()) / 1000);
    if (reste > 0) {
      console.error(`Le service a refusé il y a peu : relancer dans ${reste} secondes.`);
      return 2;
    }
    await poserLeVerrou(path.join(BRUT, 'verrou.json'));
    process.once('SIGINT', () => {
      rendreLeVerrou(BRUT);
      process.exit(130);
    });
    const client = creerClient();
    try {
      await recevoir({ qs, dossier: BRUT, client, jour: new Date().toISOString().slice(0, 10), dire: console.log });
    } catch (erreur) {
      if (!(erreur instanceof Arret)) {
        throw erreur;
      }
      await ecrire(ATTENTE, JSON.stringify({ jusqua: Date.now() + 1000 * erreur.attente }));
      console.error(`Arrêt : ${erreur.message} Ce qui est reçu est gardé ; relancer plus tard reprend à la suite.`);
      code = 2;
    } finally {
      rendreLeVerrou(BRUT);
    }
    console.log(`${client.compte.demandes} demandes envoyées.`);
  }
  if (args.includes('--brut')) {
    return code;
  }
  const { accueils, compte } = await assembler({ qs, dossier: recus });
  if (compte.pasRecues === qs.length) {
    console.error('Aucun article reçu : le fichier du site reste tel quel.');
    return code || 2;
  }
  await ecrire(SORTIE, enModule(accueils));
  console.log(JSON.stringify(compte));
  return code;
}

if (process.argv[1] !== undefined && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  process.exitCode = await lancer(process.argv.slice(2));
}
