// Compter les retouches : les endroits où un code change la page à la main. Chacun est une occasion d'oublier : la donnée a
// changé, la page non. C'est ce qu'un portage remplace par des trous liés, donc la mesure de ce qui reste à faire.
//
// Le compte se fait sur le texte, sans comprendre le code : il dit l'ordre de grandeur, et si l'on avance.
//
// Lancement : node outils/retouches.js chemin/app.js chemin/rendu.js …

import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { epurer } from './epurer.js';

// Une propriété de la page qu'on écrit (« = », mais pas « == »), ou une fonction qui change la page.
const PROPRIETES = 'textContent hidden className value checked disabled selected title open tabIndex htmlFor href lang id';
const FONCTIONS = 'setAttribute setAttributeNS removeAttribute toggleAttribute append prepend before after appendChild insertBefore '
  + 'replaceChildren replaceWith removeChild remove setProperty';
const ou = (noms) => noms.split(' ').join('|');
const RETOUCHE = new RegExp(`\\.(?:(${ou(PROPRIETES)}|dataset\\.\\w+|style\\.\\w+)\\s*=(?!=)|(${ou(FONCTIONS)}|classList\\.\\w+)\\()`, 'g');

/** Compte les retouches d'un fichier : le total, et combien de chaque sorte. */
export function compterLesRetouches(nom, texte) {
  const detail = {};
  for (const [, propriete, fonction] of epurer(nom, texte).matchAll(RETOUCHE)) {
    const sorte = (propriete ?? fonction).replace(/^(style|dataset|classList)\..*/, '$1');
    detail[sorte] = (detail[sorte] ?? 0) + 1;
  }
  return { total: Object.values(detail).reduce((somme, n) => somme + n, 0), detail };
}

if (process.argv[1] !== undefined && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  let somme = 0;
  for (const chemin of process.argv.slice(2)) {
    const { total, detail } = compterLesRetouches(path.basename(chemin), readFileSync(chemin, 'utf8'));
    somme += total;
    console.log(`${String(total).padStart(4)}  ${path.basename(chemin)}  ${Object.entries(detail).map(([s, n]) => `${s} ${n}`).join(', ')}`);
  }
  console.log(`${String(somme).padStart(4)}  en tout`);
}
