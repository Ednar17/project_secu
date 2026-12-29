// La récupération du catalogue depuis Wikidata : des listes d'identifiants, puis les fiches et les scores par tranches, puis les
// noms (personnes, pays, genres, sources) et les titres qui n'existent que dans une autre langue. Chaque tranche est un fichier, écrit d'un coup : interrompue, elle reprend à la
// première qui manque. Les œuvres qui ont au moins un score passent d'abord : arrêtée en route, elle laisse l'essentiel.

import { mkdirSync, writeFileSync, promises as fsp } from 'node:fs';
import path from 'node:path';

import { ecrire, lireJson, poserLeVerrou, rendreLeVerrou } from '../fichiers.js';
import { ATTENTE_MAX, ServiceIndisponible } from './client.js';
import { lireFiches, lireIdentifiants, lireNoms, lireScores, lireTitres } from './lecture.js';
import {
  CLASSES, IDENTIFIANTS_PAR_LISTE, requeteDeListe, requeteDeListeDesScores, requeteDesFiches, requeteDesNoms, requeteDesScores,
  requeteDesTitres,
} from './requetes.js';

export { rendreLeVerrou };

/** Elle s'arrête quand il reste moins de 4 Gio sur le disque. */
export const PLACE_MIN = 4 * 1024 ** 3;
/** Une tranche trop lourde se coupe en deux, puis encore en deux, pas plus : au-delà, c'est le service qui ne va pas. */
const DECOUPES_MAX = 2;

class Arret extends Error {}

const enLignes = (objets) => objets.map((o) => `${JSON.stringify(o)}\n`).join('');

/** Garde l'instant avant lequel le service ne veut plus rien recevoir : relancé, le programme le respecte. */
export function noterLAttente(dossier, instant) {
  mkdirSync(dossier, { recursive: true });
  writeFileSync(path.join(dossier, 'pas-avant.json'), JSON.stringify(instant));
}

async function placeSurLeDisque(dossier) {
  const { bavail, bsize } = await fsp.statfs(dossier);
  return bavail * bsize;
}

/**
 * Récupère, ou reprend. Rend { fini, raison, oeuvres, tranches }. `minutes` : le temps donné, au-delà duquel elle s'arrête
 * proprement entre deux requêtes.
 */
export async function recuperer({ client, dossier, parRequete = 1500, parListe = IDENTIFIANTS_PAR_LISTE, minutes = Infinity,
  horloge = Date.now, placeLibre = placeSurLeDisque, dire = () => {} }) {
  const chemin = (...noms) => path.join(dossier, ...noms);
  const debut = horloge();
  await poserLeVerrou(chemin('verrou.json'));
  const instant = await lireJson(chemin('pas-avant.json')).catch(() => null);
  const pasAvant = Number.isFinite(instant) && instant - debut <= ATTENTE_MAX ? instant : 0;

  async function demander(requete) {
    if (horloge() < pasAvant) {
      throw new Arret(`Le service a demandé d’attendre : encore ${Math.ceil((pasAvant - horloge()) / 60_000)} min.`);
    }
    if (await placeLibre(dossier) < PLACE_MIN) {
      throw new Arret('Il reste trop peu de place sur le disque.');
    }
    if (horloge() - debut > minutes * 60_000) {
      throw new Arret('Le temps donné est passé.');
    }
    return client.demander(requete);
  }

  /** Une liste entière, demandée par tranches ; gardée une fois complète. */
  async function liste(nom, requete) {
    const fichier = chemin('listes', `${nom}.json`);
    const gardee = await lireJson(fichier);
    if (gardee !== null) {
      return gardee;
    }
    const ids = new Set();
    for (let decalage = 0; ; decalage += parListe) {
      const lus = await demander(requete(decalage, parListe));
      lireIdentifiants(lus).forEach((q) => ids.add(q));
      if (lus.length < parListe) {
        break;
      }
    }
    await ecrire(fichier, JSON.stringify([...ids]));
    dire(`Liste ${nom} : ${ids.size}.`);
    return [...ids];
  }

  /** Les lignes d'une tranche ; trop lourde, elle se coupe en deux. */
  async function lignesDe(requete, ids, decoupes = 0) {
    try {
      return await demander(requete(ids));
    } catch (erreur) {
      if (!(erreur instanceof ServiceIndisponible) || !erreur.tropLourde || decoupes >= DECOUPES_MAX || ids.length < 2) {
        throw erreur;
      }
      dire(`Tranche trop lourde (${erreur.message}) : coupée en deux.`);
      const milieu = Math.ceil(ids.length / 2);
      const premiere = await lignesDe(requete, ids.slice(0, milieu), decoupes + 1);
      return premiere.concat(await lignesDe(requete, ids.slice(milieu), decoupes + 1));
    }
  }

  /** Tous les identifiants d'une liste, par tranches, un fichier chacune ; celles qui existent déjà ne se redemandent pas. */
  async function parTranches(nom, ids, requete, lire) {
    const nombre = Math.ceil(ids.length / parRequete);
    for (let i = 0; i < nombre; i += 1) {
      const fichier = chemin(nom, `${String(i + 1).padStart(4, '0')}.jsonl`);
      if (await fsp.access(fichier).then(() => false, () => true)) {
        const lot = ids.slice(i * parRequete, (i + 1) * parRequete);
        await ecrire(fichier, enLignes(lire(await lignesDe(requete, lot), new Set(lot))));
        if ((i + 1) % 10 === 0 || i + 1 === nombre) {
          dire(`${nom} : ${i + 1} tranches sur ${nombre}.`);
        }
      }
    }
    return nombre;
  }

  async function* lignesGardees(nom, nombre) {
    for (let i = 1; i <= nombre; i += 1) {
      const texte = await fsp.readFile(chemin(nom, `${String(i).padStart(4, '0')}.jsonl`), 'utf8');
      for (const ligne of texte.split('\n')) {
        if (ligne !== '') {
          yield JSON.parse(ligne);
        }
      }
    }
  }

  /** L'ordre des œuvres, fixé une fois : les tranches déjà écrites restent les bonnes à chaque reprise. */
  async function ordreDesOeuvres() {
    const garde = await lireJson(chemin('ordre.json'));
    if (garde !== null) {
      return garde;
    }
    const avecScore = new Set(await liste('avec-score', requeteDeListeDesScores));
    const toutes = new Set();
    for (const classe of Object.keys(CLASSES)) {
      (await liste(classe, (d, n) => requeteDeListe(classe, d, n))).forEach((q) => toutes.add(q));
    }
    // Les dernières venues dans Wikidata d'abord : un ordre quelconque, mais toujours le même.
    const rang = (q) => (avecScore.has(q) ? 1e15 : 0) + Number(q.slice(1));
    const oeuvres = [...toutes].sort((a, b) => rang(b) - rang(a));
    const ordre = { avecScore: oeuvres.filter((q) => avecScore.has(q)).length, parRequete, oeuvres };
    await ecrire(chemin('ordre.json'), JSON.stringify(ordre));
    return ordre;
  }

  // Reprise, elle garde le jour où elle a commencé : c'est l'âge des plus vieux relevés.
  const depuis = (await lireJson(chemin('etat.json')))?.depuis ?? new Date(debut).toISOString();
  const etat = { fini: false, raison: null, oeuvres: 0, avecScore: 0 };
  try {
    const { avecScore, oeuvres, parRequete: taille } = await ordreDesOeuvres();
    if (taille !== parRequete) {
      throw new Arret(`Le catalogue a été commencé par tranches de ${taille} : reprenez avec la même taille.`);
    }
    Object.assign(etat, { oeuvres: oeuvres.length, avecScore });
    dire(`${oeuvres.length} œuvres, dont ${avecScore} avec un score.`);
    const scores = await parTranches('scores', oeuvres.slice(0, avecScore), requeteDesScores, lireScores);
    const fiches = await parTranches('fiches', oeuvres, requeteDesFiches, lireFiches);
    const [aNommer, sansTitre] = [new Set(), []];
    for await (const { scores: siens } of lignesGardees('scores', scores)) {
      siens.forEach(({ par, methode }) => [par, methode].forEach((q) => q !== null && aNommer.add(q)));
    }
    for await (const f of lignesGardees('fiches', fiches)) {
      [f.pays, f.realisation, f.creation, f.genres].flat().forEach((q) => aNommer.add(q));
      if (Object.keys(f.titres).length === 0 && f.originaux.length === 0) {
        sansTitre.push(f.q);
      }
    }
    // Rangés par numéro : la liste est la même à chaque reprise, tant que les fiches n'ont pas changé.
    const elements = [...aNommer].sort((a, b) => a.slice(1) - b.slice(1));
    dire(`${elements.length} noms à lire.`);
    await parTranches('noms', elements, requeteDesNoms, lireNoms);
    dire(`${sansTitre.length} titres à lire dans une autre langue.`);
    await parTranches('titres', sansTitre, requeteDesTitres, lireTitres);
    etat.fini = true;
  } catch (erreur) {
    if (!(erreur instanceof Arret) && !(erreur instanceof ServiceIndisponible)) {
      throw erreur;
    }
    etat.raison = erreur.message;
  } finally {
    rendreLeVerrou(dossier);
  }
  await ecrire(chemin('etat.json'), JSON.stringify({ ...etat, depuis, quand: new Date(horloge()).toISOString() }));
  return etat;
}
