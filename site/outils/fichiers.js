// Les fichiers d'un programme qui peut s'arrêter à tout moment : écrits d'un coup, et un seul programme à la fois par dossier.

import { readFileSync, rmSync, promises as fsp } from 'node:fs';
import path from 'node:path';

/** Le contenu d'un fichier JSON ; null s'il n'existe pas, une erreur s'il est illisible. */
export async function lireJson(fichier) {
  try {
    return JSON.parse(await fsp.readFile(fichier, 'utf8'));
  } catch (erreur) {
    if (erreur.code === 'ENOENT') {
      return null;
    }
    throw erreur;
  }
}

/** Écrit un fichier d'un coup : coupé au milieu, il n'existe pas, et la tranche se redemande. */
export async function ecrire(fichier, contenu) {
  await fsp.mkdir(path.dirname(fichier), { recursive: true });
  await fsp.writeFile(`${fichier}.partiel`, contenu);
  await fsp.rename(`${fichier}.partiel`, fichier);
}

function vivant(processus) {
  try {
    process.kill(processus, 0);
    return true;
  } catch (erreur) {
    return erreur.code === 'EPERM';
  }
}

/** Pose le verrou d'une récupération ; refuse si le processus qui l'a posé vit encore. */
export async function poserLeVerrou(fichier) {
  const pose = await lireJson(fichier).catch(() => null);
  if (Number.isInteger(pose?.processus) && vivant(pose.processus)) {
    throw new Error('Une récupération est déjà en cours.');
  }
  await fsp.mkdir(path.dirname(fichier), { recursive: true });
  await fsp.writeFile(fichier, JSON.stringify({ processus: process.pid }));
}

/** Rend le verrou de ce programme, et seulement le sien ; sans attendre, pour servir aussi quand on l'arrête par Ctrl+C. */
export function rendreLeVerrou(dossier) {
  const fichier = path.join(dossier, 'verrou.json');
  try {
    if (JSON.parse(readFileSync(fichier, 'utf8')).processus === process.pid) {
      rmSync(fichier, { force: true });
    }
  } catch {
    // Pas de verrou, ou un verrou illisible, que le prochain lancement remplacera.
  }
}
