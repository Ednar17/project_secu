// Livrer un site : le recopier épuré de ses commentaires, avec ses versions brotli et gzip à côté. C'est la seule étape
// entre ce qu'on écrit et ce qu'on publie, et elle n'est jamais nécessaire pour travailler. L'image : l'architecte
// efface ses notes au crayon avant de donner le plan ; le plan, lui, ne change pas.
//
// Lancement : node outils/livrer.js point-zero        (écrit dans livraison/point-zero, dossier ignoré par git)
//             node outils/livrer.js point-zero --un   (tout le JavaScript en un fichier, dans livraison/point-zero-un)

import { existsSync, mkdirSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { assembler } from './assembler.js';
import { epurer } from './epurer.js';
import { changerLesImports, grapheDuPremierAffichage } from './graphe.js';
import { brotli, gzip } from './peser.js';
import { RACINE, VERSIONS } from './terrain.js';

const MARQUE = 'LIVRAISON.txt';

function viderLaSortie(sortie) {
  if (existsSync(sortie) && readdirSync(sortie).length > 0 && !existsSync(path.join(sortie, MARQUE))) {
    throw new Error('Ce dossier contient autre chose qu’une livraison : on n’y touche pas.');
  }
  rmSync(sortie, { recursive: true, force: true });
  mkdirSync(sortie, { recursive: true });
  writeFileSync(path.join(sortie, MARQUE), 'Dossier produit par outils/livrer.js : il est vidé à chaque livraison.\n');
}

/** Le seul script de la page : sans lui, ou s'il y en a deux, « un seul fichier » n'aurait pas de sens. */
function scriptDe(page) {
  const scripts = [...page.matchAll(/<script\b[^>]*\ssrc="([^"]+)"/g)];
  if (scripts.length !== 1) {
    throw new Error(`${scripts.length} scripts dans la page : pour tout livrer en un fichier, il en faut un.`);
  }
  return scripts[0][1];
}

/**
 * Livre un dossier de site dans `sortie`. Un module pris hors du site (le noyau) est rangé dans noyau/, et les chemins
 * qui le citent suivent. Avec `enUnFichier`, le script de la page contient tous les modules, et la page n'en annonce plus
 * aucun. Rend la liste des fichiers, avec leurs poids.
 */
export function livrer(site, sortie, { enUnFichier = false } = {}) {
  let graphe = grapheDuPremierAffichage(site);
  if (enUnFichier) {
    const script = path.resolve(site, scriptDe(graphe[0].contenu));
    graphe = graphe.filter((f) => f.role !== 'module' || f.chemin === script);
  }
  const nomLivre = new Map(graphe.map((f) => [f.chemin,
    f.nom.startsWith('../') ? `noyau/${path.basename(f.chemin)}` : f.nom]));
  if (new Set(nomLivre.values()).size !== graphe.length) {
    throw new Error('Deux fichiers porteraient le même nom une fois livrés.');
  }
  /** L'adresse d'un fichier livré, vue depuis un autre. */
  const adresseDepuis = (origine, cible) => path.posix.relative(path.posix.dirname(nomLivre.get(origine)),
    nomLivre.get(cible));

  viderLaSortie(sortie);
  return graphe.map((f) => {
    let texte = epurer(f.nom, f.contenu);
    if (enUnFichier && f.role === 'module') {
      texte = assembler(f.chemin);
    } else if (f.role === 'module') {
      texte = changerLesImports(texte, (adresse) => {
        const depuis = adresseDepuis(f.chemin, path.resolve(path.dirname(f.chemin), adresse));
        return depuis.startsWith('.') ? depuis : `./${depuis}`;
      });
    } else if (f.role === 'page') {
      texte = texte.replace(/\b(href|src)="([^"#:]+)"/g, (tout, attribut, adresse) => {
        const cible = path.resolve(site, adresse);
        return nomLivre.has(cible) ? `${attribut}="${adresseDepuis(f.chemin, cible)}"` : tout;
      });
      if (enUnFichier) {
        texte = texte.replace(/^<link rel="modulepreload"[^>]*>\n/gm, '');
      }
    }
    const nom = nomLivre.get(f.chemin);
    const chemin = path.join(sortie, nom);
    mkdirSync(path.dirname(chemin), { recursive: true });
    const compresses = { br: brotli(texte), gz: gzip(texte) };
    writeFileSync(chemin, texte);
    writeFileSync(`${chemin}.br`, compresses.br);
    writeFileSync(`${chemin}.gz`, compresses.gz);
    return { nom, brut: Buffer.byteLength(texte), brotli: compresses.br.length, gzip: compresses.gz.length };
  });
}

if (process.argv[1] !== undefined && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const enUnFichier = process.argv.includes('--un');
  for (const nom of process.argv.slice(2).filter((n) => n !== '--un')) {
    if (!Object.hasOwn(VERSIONS, nom)) {
      throw new Error(`Version inconnue : ${nom}. Connues : ${Object.keys(VERSIONS).join(', ')}.`);
    }
    const dossier = enUnFichier ? `${nom}-un` : nom;
    const fichiers = livrer(VERSIONS[nom], path.join(RACINE, 'livraison', dossier), { enUnFichier });
    const somme = (cle) => fichiers.reduce((total, f) => total + f[cle], 0);
    console.log(`livraison/${dossier} : ${fichiers.length} fichiers, ${somme('brut')} octets, ${somme('brotli')} en brotli, `
      + `${somme('gzip')} en gzip.`);
  }
}
