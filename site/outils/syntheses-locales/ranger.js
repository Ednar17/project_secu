// Écrit site/syntheses-locales-donnees.js avec les paires relues de donnees/syntheses-locales/paires.jsonl. Sans réseau ni modèle :
//   node outils/syntheses-locales/ranger.js
// Une paire dont les avis ne sont plus ceux de site/exemples.js, ou dont le texte n'a plus la bonne forme, arrête tout : elle est à refaire.

import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { EXEMPLES } from '../../site/exemples.js';
import { ecrire } from '../fichiers.js';
import { avisLisibles, enModule, reprochesDe } from './texte.js';

const DEPOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
export const PAIRES = path.join(DEPOT, 'donnees', 'syntheses-locales', 'paires.jsonl');
const SORTIE = path.join(DEPOT, 'site', 'syntheses-locales-donnees.js');

export const lirePaires = (fichier = PAIRES) => readFileSync(fichier, 'utf8').split('\n').filter((l) => l !== '').map((l) => JSON.parse(l));

/** Ce qu'une paire garde d'un avis : jamais son auteur. */
export const avisDePaire = ({ id, texte, pour, contre }) => ({ id, texte, pour, contre });

/** Ce qui empêche une paire d'être montrée ; null si rien. */
export function refusDe({ oeuvre, avis, synthese }, critiques = EXEMPLES) {
  const lisibles = avisLisibles(critiques.filter((c) => c.oeuvre === oeuvre));
  if (lisibles === null || JSON.stringify(lisibles.map(avisDePaire)) !== JSON.stringify(avis)) {
    return 'les avis ont changé';
  }
  return reprochesDe(synthese)[0] ?? null;
}

if (process.argv[1] !== undefined && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const paires = lirePaires();
  const refusees = paires.map((p) => [p.oeuvre, refusDe(p)]).filter(([, refus]) => refus !== null);
  if (refusees.length > 0) {
    console.error(refusees.map((r) => r.join(' : ')).join('\n'));
    process.exitCode = 1;
  } else {
    await ecrire(SORTIE, enModule(paires));
    console.log(`${paires.length} synthèses.`);
  }
}
