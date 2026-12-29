// Livrer le site : recopier site/ dans livraison/, le JavaScript épuré de ses commentaires et de ses lignes
// vides (front-maison/outils/epurer.js ne renomme rien). Le reste est recopié tel quel. Les sources ne changent pas, et travailler n'en a pas besoin.
//
//   node outils/livrer.js                 écrit livraison/ (ignoré par git, vidé à chaque fois)
//   node serveur/serveur.js --livraison   sert cette copie au lieu de site/

import { existsSync } from 'node:fs';
import { mkdir, readdir, readFile, rm, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { epurerJs } from '../front-maison/outils/epurer.js';

const DEPOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
export const DOSSIERS = ['site'];
export const SORTIE = path.join(DEPOT, 'livraison');
/** Les types que le serveur sert ; le reste ne part pas. */
const SERVIS = /\.(?:html|css|js|svg)$/;
const MARQUE = 'LIVRAISON.txt';
/** Un en-tête de licence ou d'attribution, s'il ouvre un fichier, reste. */
const ENTETE = /^(?:\/\*[\s\S]*?\*\/|(?:\/\/[^\n]*\n)+)/;
const ATTRIBUTION = /SPDX|@license|@preserve|copyright|©/i;

/** Épure un fichier .js avant de le livrer, en gardant son en-tête de licence ; les autres passent tels quels. */
export function epurerFichier(nom, texte) {
  const epurer = nom.endsWith('.js') ? epurerJs : null;
  if (epurer === null) return texte;
  const entete = ENTETE.exec(texte)?.[0] ?? '';
  return (ATTRIBUTION.test(entete) ? `${entete.trimEnd()}\n` : '') + epurer(texte);
}

/** Les fichiers livrables d'un dossier, en chemins relatifs « / » ; rien de caché. */
export async function fichiersDe(racine, dossier) {
  const liste = [];
  for (const entree of await readdir(path.join(racine, dossier), { withFileTypes: true })) {
    if (entree.name.startsWith('.')) continue;
    const relatif = `${dossier}/${entree.name}`;
    if (entree.isDirectory()) liste.push(...await fichiersDe(racine, relatif));
    else if (entree.isFile() && SERVIS.test(entree.name)) liste.push(relatif);
  }
  return liste.sort();
}

/** Écrit la livraison dans `sortie` et rend les chemins écrits. Un dossier qui n'est pas une livraison n'est pas touché. */
export async function livrer(sortie = SORTIE) {
  if (existsSync(sortie) && (await readdir(sortie)).length > 0 && !existsSync(path.join(sortie, MARQUE))) {
    throw new Error('Ce dossier contient autre chose qu’une livraison : on n’y touche pas.');
  }
  await rm(sortie, { recursive: true, force: true });
  await mkdir(sortie, { recursive: true });
  await writeFile(path.join(sortie, MARQUE), 'Dossier produit par outils/livrer.js : il est vidé à chaque livraison.\n');
  const ecrits = [];
  for (const dossier of DOSSIERS) {
    for (const relatif of await fichiersDe(DEPOT, dossier)) {
      const cible = path.join(sortie, relatif);
      await mkdir(path.dirname(cible), { recursive: true });
      const octets = await readFile(path.join(DEPOT, relatif));
      await writeFile(cible, /\.js$/.test(relatif) ? epurerFichier(relatif, octets.toString('utf8')) : octets);
      ecrits.push(relatif);
    }
  }
  return ecrits;
}

if (process.argv[1] !== undefined && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const ecrits = await livrer();
  console.log(`livraison/ : ${ecrits.length} fichiers.`);
}
