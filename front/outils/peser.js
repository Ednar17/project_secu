// Peser un site : ce que le navigateur télécharge au premier affichage, brut et compressé, tel quel puis épuré de ses
// commentaires. La compression est celle des modules intégrés de Node (gzip 9, brotli 11), fichier par fichier.
//
// Lancement : node outils/peser.js [origine|point-zero|noyau]…

import { existsSync, readdirSync, readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { brotliCompressSync, constants, gzipSync } from 'node:zlib';

import { assembler } from './assembler.js';
import { epurer } from './epurer.js';
import { grapheDuPremierAffichage } from './graphe.js';
import { RACINE, VERSIONS } from './terrain.js';

export function brotli(texte) {
  return brotliCompressSync(Buffer.from(texte, 'utf8'), {
    params: { [constants.BROTLI_PARAM_QUALITY]: 11, [constants.BROTLI_PARAM_MODE]: constants.BROTLI_MODE_TEXT },
  });
}

export function gzip(texte) {
  return gzipSync(Buffer.from(texte, 'utf8'), { level: 9 });
}

/** Pèse un texte : octets bruts, gzip, brotli, puis les mêmes une fois épuré. */
export function peserUnTexte(nom, texte) {
  const epure = epurer(nom, texte);
  return {
    brut: Buffer.byteLength(texte), gzip: gzip(texte).length, brotli: brotli(texte).length,
    epure: Buffer.byteLength(epure), epureGzip: gzip(epure).length, epureBrotli: brotli(epure).length,
  };
}

/** Pèse un dossier de site : le total du premier affichage, le détail par fichier, et le JavaScript à part. */
export function peser(dossier) {
  const fichiers = grapheDuPremierAffichage(dossier)
    .map((f) => ({ nom: f.nom, role: f.role, vague: f.vague, contenu: f.contenu, ...peserUnTexte(f.nom, f.contenu) }));
  const somme = (liste, cle) => liste.reduce((total, f) => total + f[cle], 0);
  const totaux = (liste) => Object.fromEntries(['brut', 'gzip', 'brotli', 'epure', 'epureGzip', 'epureBrotli']
    .map((cle) => [cle, somme(liste, cle)]));
  const js = fichiers.filter((f) => f.role === 'module');
  // Le même JavaScript livré en un seul fichier (node outils/livrer.js … --un), si la page n'a qu'un script.
  const scripts = [...fichiers[0].contenu.matchAll(/<script\b[^>]*\ssrc="([^"]+)"/g)];
  const unSeulFichierBrotli = scripts.length === 1 ? brotli(assembler(path.resolve(dossier, scripts[0][1]))).length : null;
  return {
    requetes: fichiers.length, vagues: Math.max(...fichiers.map((f) => f.vague)), ...totaux(fichiers),
    js: { fichiers: js.length, ...totaux(js), unSeulFichierBrotli },
    fichiers: fichiers.map(({ contenu, ...reste }) => reste),
  };
}

/**
 * Pèse un dossier de modules : chaque fichier, puis le tout mis bout à bout et épuré, sans ceux qu'on compte à part.
 * @param {string} nom
 * @param {readonly string[]} [aPart]
 */
export function peserLesModules(nom, aPart = []) {
  const dossier = path.join(RACINE, nom);
  const textes = readdirSync(dossier).filter((n) => /\.(js|css)$/.test(n)).map((n) => [n, readFileSync(path.join(dossier, n), 'utf8')]);
  const communs = textes.filter(([n]) => !aPart.includes(n));
  const bout = communs.map(([n, texte]) => epurer(n, texte)).join('');
  const somme = (mesure) => communs.reduce((total, [, texte]) => total + mesure(texte), 0);
  const lignes = (texte) => texte.split('\n').length - 1;
  return {
    fichiers: Object.fromEntries(textes.map(([n, texte]) => [n, { lignes: lignes(texte), ...peserUnTexte(n, texte) }])),
    total: { lignes: somme(lignes), brut: somme((t) => Buffer.byteLength(t)), epure: Buffer.byteLength(bout),
      epureGzip: gzip(bout).length, epureBrotli: brotli(bout).length },
  };
}

if (process.argv[1] !== undefined && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const noms = process.argv.length > 2 ? process.argv.slice(2) : Object.keys(VERSIONS);
  const lignes = {};
  for (const nom of noms.filter((n) => existsSync(VERSIONS[n] ?? n))) {
    const p = peser(VERSIONS[nom] ?? nom);
    lignes[nom] = {
      requetes: p.requetes, vagues: p.vagues, brut: p.brut, brotli: p.brotli, epure: p.epure, 'epure br': p.epureBrotli,
      'js fichiers': p.js.fichiers, 'js epure br': p.js.epureBrotli, 'js 1 fichier br': p.js.unSeulFichierBrotli,
    };
  }
  console.table(lignes);
  // Ce que prend tout site, à comparer aux 4 Ko du budget ; svg.js, comme graphique/, n'est chargé que si l'on dessine.
  const noyau = peserLesModules('noyau', ['svg.js']);
  console.table({ ...noyau.fichiers, 'noyau, sans svg.js': noyau.total });
  const graphique = peserLesModules('graphique');
  console.table({ ...graphique.fichiers, 'graphique, en entier': graphique.total });
  const transitions = peserLesModules('transitions');
  console.table({ ...transitions.fichiers, 'transitions, en entier': transitions.total });
}
