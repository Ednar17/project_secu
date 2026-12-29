// L'assemblage : les tranches récupérées (fiches, scores, noms) deviennent la liste des œuvres du catalogue. Il accepte une
// récupération en cours : ce qui manque manquera, rien d'autre. Les scores relevés auprès d'une autre source (outils/sources/) s'y
// ajoutent, tant que ses conditions permettent de les garder. Aucune tranche n'est crue sur parole : chaque ligne se relit (relecture.js).

import { promises as fsp } from 'node:fs';
import path from 'node:path';

import { SOURCES, garderLesFrais } from '../sources/index.js';
import { TITRE_MAX } from '../../site/externe.js';
import { ouvertes } from '../../site/reglages.js';
import { ranger } from './rangement.js';
import { relireFiche, relireNom, relireReleve, relireScores } from './relecture.js';

/** Les tranches d'un dossier, dans l'ordre ; aucune s'il n'existe pas. */
async function tranches(dossier) {
  try {
    return (await fsp.readdir(dossier)).filter((f) => /^[0-9]{4}\.jsonl$/.test(f)).sort().map((f) => path.join(dossier, f));
  } catch (erreur) {
    if (erreur.code === 'ENOENT') {
      return [];
    }
    throw erreur;
  }
}

/**
 * Quand Wikidata a été relevé : { de, a }, deux jours. C'est ce que la récupération a noté (etat.json) ; à défaut, la date de la plus
 * ancienne et de la plus récente tranche.
 */
async function datesDuReleve(dossier) {
  const etat = await fsp.readFile(path.join(dossier, 'etat.json'), 'utf8').then(JSON.parse).catch(() => null);
  const dates = await Promise.all([...await tranches(path.join(dossier, 'fiches')), ...await tranches(path.join(dossier, 'scores'))]
    .map(async (fichier) => (await fsp.stat(fichier)).mtimeMs));
  const jour = (dite, ms) => (/^[0-9]{4}-[0-9]{2}-[0-9]{2}T/.test(dite) ? String(dite) : new Date(ms).toISOString()).slice(0, 10);
  return dates.length === 0 ? null : { de: jour(etat?.depuis, dates.reduce((a, b) => Math.min(a, b))), a: jour(etat?.quand, dates.reduce((a, b) => Math.max(a, b))) };
}

async function* lignes(dossier) {
  for (const fichier of await tranches(dossier)) {
    for (const ligne of (await fsp.readFile(fichier, 'utf8')).split('\n')) {
      if (ligne !== '') {
        yield JSON.parse(ligne);
      }
    }
  }
}

/**
 * Assemble les tranches de `dossier`. Rend { oeuvres, ecartees, refusees, sansNom, releve } : les œuvres, chacune en JSON ; combien de fiches
 * n'entrent pas au catalogue (sans titre, réservées aux adultes) et combien de lignes n'en sont pas ; combien d'œuvres ont une personne dont le nom manque encore ; de quand à
 * quand Wikidata a été relevé.
 * `jour` : celui où l'on assemble, qui décide des relevés trop vieux ; `montrees` : les autres sources dont les relevés entrent.
 */
export async function assembler(dossier, jour = new Date().toISOString().slice(0, 10), montrees = ouvertes('montrer')) {
  const noms = new Map();
  for await (const ligne of lignes(path.join(dossier, 'noms'))) {
    noms.set(...relireNom(ligne) ?? [null]);
  }
  noms.delete(null);
  const titres = new Map();
  for await (const ligne of lignes(path.join(dossier, 'titres'))) {
    titres.set(...relireNom(ligne, TITRE_MAX) ?? [null]);
  }
  titres.delete(null);
  const scores = new Map();
  for await (const ligne of lignes(path.join(dossier, 'scores'))) {
    scores.set(...relireScores(ligne) ?? [null]);
  }
  const releves = new Map();
  for (const source of SOURCES.filter((s) => montrees.includes(s.code))) {
    for await (const ligne of lignes(path.join(dossier, 'releves', source.code))) {
      const [q, releve] = relireReleve(ligne, source, jour) ?? [null];
      if (q !== null) {
        releves.set(q, [...(releves.get(q) ?? []).filter((r) => r.par !== releve.par), releve]);
      }
    }
  }
  const [oeuvres, vues] = [[], new Set()];
  let [ecartees, refusees, sansNom] = [0, 0, 0];
  for await (const ligne of lignes(path.join(dossier, 'fiches'))) {
    const fiche = relireFiche(ligne);
    if (fiche === null) {
      refusees += 1;
      continue;
    }
    if (vues.has(fiche.q)) {
      continue;
    }
    vues.add(fiche.q);
    if (Object.keys(fiche.titres).length === 0 && fiche.originaux.length === 0 && titres.has(fiche.q)) {
      fiche.titres.mul = titres.get(fiche.q);
    }
    const oeuvre = ranger(fiche, scores.get(fiche.q) ?? [], noms);
    if (oeuvre === null) {
      ecartees += 1;
      continue;
    }
    sansNom += [...fiche.realisation, ...fiche.creation].some((q) => !noms.has(q)) ? 1 : 0;
    oeuvre.scores.push(...garderLesFrais(releves.get(fiche.q) ?? [], jour));
    // En texte : des centaines de milliers d'objets prendraient plusieurs fois plus de mémoire.
    oeuvres.push(JSON.stringify(oeuvre));
  }
  if (oeuvres.length === 0) {
    throw new Error('Aucune œuvre récupérée : lancez d’abord node outils/recuperer.js.');
  }
  return { oeuvres, ecartees, refusees, sansNom, releve: await datesDuReleve(dossier) };
}
