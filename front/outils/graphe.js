// Ce que le navigateur télécharge au premier affichage : la page, ce que ses balises citent, puis les modules importés,
// de proche en proche. La « vague » d'un fichier est le nombre d'allers-retours avant de savoir qu'il existe : un
// module importé par un module n'est découvert qu'après l'avoir lu, sauf si la page l'annonce (modulepreload).

import { readFileSync } from 'node:fs';
import path from 'node:path';

import { epurerJs } from './epurer.js';

// Dans un module épuré, toute instruction commence en début de ligne : « import … from 'x' », « import 'x' »,
// « export { … } from 'x' » ou « export * from 'x' ». Un essai compare ces trouvailles à celles d'un vrai analyseur.
const IMPORT = new RegExp(String.raw`(^|\n)(import\s*(?:[^'"();=]*?\bfrom\s*)?`
  + String.raw`|export\s*(?:\{[^}'"]*\}|\*(?:\s*as\s+[\w$]+)?)\s*from\s*)(['"])([^'"\n]+)\3`, 'g');

/** Les fichiers qu'un module importe (imports statiques), tels qu'il les écrit. */
export function importsDe(source) {
  return [...epurerJs(source).matchAll(IMPORT)].map((m) => m[4]);
}

/** Change l'adresse de chaque import d'un module déjà épuré : `changer(adresse)` rend la nouvelle. */
export function changerLesImports(moduleEpure, changer) {
  return moduleEpure.replace(IMPORT, (_, debut, mots, guillemet, adresse) => (
    `${debut}${mots}${guillemet}${changer(adresse)}${guillemet}`));
}

function attributsDe(balise) {
  return Object.fromEntries([...balise.matchAll(/([a-z-]+)="([^"]*)"/g)].map((m) => [m[1], m[2]]));
}

/** Les fichiers cités par les balises d'une page : [adresse, rôle], dans l'ordre. */
export function balisesDe(html) {
  const cites = [];
  for (const [balise, nom] of html.matchAll(/<(link|script)\b[^>]*>/g)) {
    const a = attributsDe(balise);
    if (nom === 'script' && a.src !== undefined) {
      cites.push([a.src, 'module']);
    } else if (nom === 'link' && ['icon', 'stylesheet', 'modulepreload'].includes(a.rel)) {
      cites.push([a.href, a.rel === 'icon' ? 'icone' : a.rel === 'stylesheet' ? 'style' : 'module']);
    }
  }
  return cites;
}

/**
 * Le graphe d'un dossier de site, page d'entrée comprise : pour chaque fichier, son chemin, son nom relatif au dossier,
 * son rôle, sa vague, et les modules qu'il importe.
 */
export function grapheDuPremierAffichage(dossier, page = 'index.html') {
  const connus = new Map();
  let aLire = [];
  const ajouter = (chemin, role, vague) => {
    if (!connus.has(chemin)) {
      const fichier = {
        chemin, nom: path.relative(dossier, chemin).split(path.sep).join('/'), role, vague,
        contenu: readFileSync(chemin, 'utf8'), imports: [],
      };
      connus.set(chemin, fichier);
      if (role === 'module') {
        aLire.push(fichier);
      }
    }
    return connus.get(chemin);
  };
  const entree = ajouter(path.join(dossier, page), 'page', 0);
  for (const [adresse, role] of balisesDe(entree.contenu)) {
    ajouter(path.resolve(dossier, adresse), role, 1);
  }
  // Par vagues : on lit tous les modules de la vague courante avant de passer à la suivante.
  while (aLire.length > 0) {
    const vague = aLire;
    aLire = [];
    for (const module of vague) {
      module.imports = importsDe(module.contenu).map((s) => {
        if (!/^\.{1,2}\//.test(s)) {
          throw new Error(`${module.nom} importe « ${s} » : seulement des chemins relatifs, aucune dépendance.`);
        }
        return path.resolve(path.dirname(module.chemin), s);
      });
      for (const chemin of module.imports) {
        ajouter(chemin, 'module', module.vague + 1);
      }
    }
  }
  return [...connus.values()];
}
