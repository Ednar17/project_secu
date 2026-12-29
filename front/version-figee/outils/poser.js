// Poser Nervure, le noyau, dans un site, et vérifier qu'il n'y a pas bougé. Cet outil voyage avec la version figée : il ne marche que
// depuis elle.
//
// L'image : une pièce livrée sous plomb. Le bordereau (VERSION.json) dit ce que contient la caisse, à l'octet près. Le site
// monte la pièce où il veut, et vérifie quand il veut que le plomb est intact.
//
//   node front-maison/outils/poser.js site                  pose noyau/ dans le dossier que le site sert
//   node front-maison/outils/poser.js site hasard toile     plus ces modules de graphique/, et ceux dont ils ont besoin
//   node front-maison/outils/poser.js site transitions/passer   un module d'un autre dossier se donne avec son dossier
//
// Et dans les essais du site, un essai de trois lignes, parce qu'une copie se retouche vite « juste pour voir » :
//
//   import { comparer } from '../front-maison/outils/poser.js';
//   test('le noyau servi est bien la version figée', () => assert.deepEqual(comparer('site'), []));

import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const RACINE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const lire = (dossier, nom) => readFileSync(path.join(dossier, nom), 'utf8');
const lireLeBordereau = () => JSON.parse(lire(RACINE, 'VERSION.json'));

/** L'empreinte d'un texte, quelles que soient ses fins de ligne : un dépôt peut les écrire à la manière de Windows. */
export const empreinteDuTexte = (texte) => createHash('sha256').update(texte.replaceAll('\r\n', '\n')).digest('hex');

const duNoyau = (fichiers) => Object.keys(fichiers).filter((nom) => nom.startsWith('noyau/'));

/** Les dossiers dont un site ne prend que ce qui lui sert. */
const AU_CHOIX = ['graphique', 'transitions', 'mouvements'];
/** Les feuilles de style qui accompagnent un module ; le site ne charge que celles dont il se sert. */
const feuillesDe = (dossier, fichiers) => Object.keys(fichiers).filter((nom) => nom.startsWith(`${dossier}/`) && nom.endsWith('.css'));

/** Des modules au choix, avec ceux qu'ils importent, de proche en proche ; et les feuilles de style du même dossier. */
function avecLeursBesoins(modules, fichiers) {
  const retenus = new Set();
  const retenir = (nom) => {
    if (!Object.hasOwn(fichiers, nom) || !AU_CHOIX.some((dossier) => nom.startsWith(`${dossier}/`))) {
      throw new Error(`Module inconnu : ${nom}.`);
    }
    if (!retenus.has(nom)) {
      retenus.add(nom);
      for (const [, voisin] of lire(RACINE, nom).matchAll(/\bfrom '(\.\.?\/[a-z/-]+\.js)'/g)) {
        const besoin = path.posix.join(path.posix.dirname(nom), voisin);
        // Le noyau est toujours posé en entier : rien à retenir.
        if (!besoin.startsWith('noyau/')) {
          retenir(besoin);
        }
      }
      if (!nom.endsWith('.css')) {
        feuillesDe(path.posix.dirname(nom), fichiers).forEach(retenir);
      }
    }
  };
  modules.forEach(retenir);
  return [...retenus];
}

/**
 * Copie noyau/, et les modules demandés, dans le dossier que le site sert. N'efface rien, ne touche à rien d'autre.
 * @param {string} dossier
 * @param {readonly string[]} [modules] leur nom seul pour le dessin : 'hasard', 'toile'… ; sinon avec le dossier : 'transitions/passer'
 * @returns {string[]} les fichiers écrits
 */
export function poser(dossier, modules = []) {
  if (!existsSync(dossier)) {
    throw new Error(`Le dossier « ${dossier} » n’existe pas.`);
  }
  const { fichiers } = lireLeBordereau();
  const noms = [...duNoyau(fichiers), ...avecLeursBesoins(modules.map((nom) => `${nom.includes('/') ? '' : 'graphique/'}${nom}.js`), fichiers)];
  const textes = noms.map((nom) => {
    const texte = lire(RACINE, nom);
    if (empreinteDuTexte(texte) !== fichiers[nom]) {
      throw new Error(`${nom} n’est plus celui de la version figée : la reprendre avant de poser.`);
    }
    return texte;
  });
  noms.forEach((nom, i) => {
    mkdirSync(path.join(dossier, path.dirname(nom)), { recursive: true });
    writeFileSync(path.join(dossier, nom), textes[i]);
  });
  return noms;
}

/**
 * Ce qui distingue la copie d'un site de la version figée : une ligne par écart, donc rien si tout est en place.
 * @param {string} dossier celui que le site sert
 * @returns {string[]}
 */
export function comparer(dossier) {
  const { fichiers } = lireLeBordereau();
  const trouves = new Map();
  for (const partie of ['noyau', ...AU_CHOIX].filter((nom) => existsSync(path.join(dossier, nom)))) {
    for (const entree of readdirSync(path.join(dossier, partie), { withFileTypes: true })) {
      const nom = `${partie}/${entree.name}`;
      trouves.set(nom, entree.isFile() && Object.hasOwn(fichiers, nom));
    }
  }
  const connus = [...trouves.keys()].filter((nom) => trouves.get(nom));
  const attendus = [...duNoyau(fichiers), ...avecLeursBesoins(connus.filter((nom) => !nom.startsWith('noyau/')), fichiers)];
  return [
    ...attendus.filter((nom) => !trouves.get(nom)).map((nom) => `absent : ${nom}`),
    ...connus.filter((nom) => empreinteDuTexte(lire(dossier, nom)) !== fichiers[nom]).map((nom) => `modifié : ${nom}`),
    ...[...trouves.keys()].filter((nom) => !trouves.get(nom)).map((nom) => `en trop : ${nom}`),
  ];
}

if (process.argv[1] !== undefined && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const [dossier, ...modules] = process.argv.slice(2);
  try {
    if (dossier === undefined) {
      throw new Error('Il manque le dossier que le site sert : node outils/poser.js site [hasard toile…]');
    }
    const poses = poser(dossier, modules);
    console.log(`${poses.length} fichiers posés, Nervure version ${lireLeBordereau().version}.`);
    for (const ecart of comparer(dossier)) {
      console.log(ecart);
    }
  } catch (erreur) {
    console.error(erreur.message);
    process.exitCode = 1;
  }
}
