// Assembler un module et tous ceux dont il dépend en un seul fichier, pour la livraison. L'image : relier des cahiers.
// Chaque cahier garde ses pages telles quelles ; on lui met une couverture (une fonction, qui garde ses noms chez lui) et,
// en première page, un renvoi vers les cahiers déjà reliés avant lui.
//
//   import { a, b as c } from './x.js';   devient   const { a, b: c } = module$0;
//   export function f() {}                devient   function f() {}  …  return { f };
//
// L'ordre est celui du navigateur : un module est joué après ceux dont il dépend, une seule fois. Ce que l'outil ne sait
// pas faire sans changer le sens (modules en rond, export let, import.meta, import()…), il le refuse.

import { readFileSync } from 'node:fs';
import path from 'node:path';
import { Script } from 'node:vm';

import { epurerJs } from './epurer.js';

const BOITE = 'module$';

/** « a, b as c, » → [['a', 'a'], ['b', 'c']] */
function paires(liste) {
  return liste.split(',').map((morceau) => morceau.trim()).filter((morceau) => morceau !== '').map((morceau) => {
    const [avant, apres = avant] = morceau.split(/\s+as\s+/);
    return [avant, apres];
  });
}

const enObjet = (liste) => liste.map(([cle, valeur]) => (cle === valeur ? cle : `${cle}: ${valeur}`)).join(', ');

/**
 * Lit un module : son code sans import ni export, ce qu'il demande ([adresse, [nom là-bas, nom ici]…]) et ce qu'il offre
 * (nom offert → ce qu'il vaut chez lui). Dans un module épuré, toute instruction commence en début de ligne.
 */
function lireUnModule(chemin) {
  const nom = path.basename(chemin);
  const demandes = [];
  const offres = new Map();
  const offrir = (nomOffert, valeur = nomOffert) => offres.set(nomOffert, valeur);
  let code = epurerJs(readFileSync(chemin, 'utf8'));
  const interdit = /\bimport\s*\(/.test(code) ? 'import()' : /\bimport\s*\.\s*meta\b/.test(code) ? 'import.meta'
    : /^export\s+(?:let|var)\b/m.test(code) ? 'export let' : code.includes(BOITE) ? BOITE : null;
  if (interdit !== null) {
    throw new Error(`${nom} emploie « ${interdit} » : ce site se livre en fichiers séparés.`);
  }
  code = code
    .replace(/^import\s*(?:\{([^}]*)\}\s*from\s*)?'([^'\n]+)';?\n/gm, (_, liste = '', adresse) => {
      demandes.push({ adresse, noms: paires(liste), renvoi: false });
      return '';
    })
    .replace(/^export\s*\{([^}]*)\}\s*from\s*'([^'\n]+)';?\n/gm, (_, liste, adresse) => {
      demandes.push({ adresse, noms: paires(liste), renvoi: true });
      return '';
    })
    .replace(/^export\s*\{([^}]*)\};?\n/gm, (_, liste) => {
      paires(liste).forEach(([ici, dehors]) => offrir(dehors, ici));
      return '';
    })
    .replace(/^export (?=(?:async function|function|class)\b\s*\*?\s*([\w$]+))/gm, (_, offert) => {
      offrir(offert);
      return '';
    })
    .replace(/^export (?=const\s*(?:\{([\w$,\s]*)\}|([\w$]+))\s*=)/gm, (_, plusieurs, un) => {
      paires(plusieurs ?? un).forEach(([offert]) => offrir(offert));
      return '';
    });
  const reste = /^(?:import|export)\b.*/m.exec(code);
  if (reste !== null) {
    throw new Error(`${nom} : l’outil ne sait pas assembler « ${reste[0].slice(0, 60)} ».`);
  }
  return { nom, code, demandes, offres };
}

/** Rend le texte d'un seul fichier équivalent au module `entree` et à tout ce qu'il importe. */
export function assembler(entree) {
  const faits = new Map();
  const enCours = [];
  let sortie = '';

  function joindre(chemin) {
    if (faits.has(chemin)) {
      return faits.get(chemin);
    }
    if (enCours.includes(chemin)) {
      throw new Error(`Des modules s’importent en rond : ${[...enCours, chemin].map((c) => path.basename(c)).join(' → ')}.`);
    }
    enCours.push(chemin);
    const module = lireUnModule(chemin);
    let renvois = '';
    // Les demandes dans l'ordre du fichier : c'est celui où le navigateur joue les modules.
    for (const { adresse, noms, renvoi } of module.demandes) {
      const autre = joindre(path.resolve(path.dirname(chemin), adresse));
      const absent = noms.find(([la]) => !autre.offres.has(la));
      if (absent !== undefined) {
        throw new Error(`${module.nom} demande « ${absent[0]} » à ${autre.nom}, qui ne l’offre pas.`);
      }
      if (renvoi) {
        noms.forEach(([la, dehors]) => module.offres.set(dehors, `${autre.boite}.${la}`));
      } else if (noms.length > 0) {
        renvois += `const { ${enObjet(noms)} } = ${autre.boite};\n`;
      }
    }
    enCours.pop();
    module.boite = `${BOITE}${faits.size}`;
    faits.set(chemin, module);
    const offres = module.offres.size > 0 ? `return { ${enObjet([...module.offres])} };\n` : '';
    sortie += `const ${module.boite} = (() => {\n${renvois}${module.code}${offres}})();\n`;
    return module;
  }

  joindre(path.resolve(entree));
  // Compiler sans jouer : une faute de syntaxe (un « await » hors de toute fonction, par exemple) se voit ici.
  new Script(`'use strict';\n${sortie}`, { filename: `${path.basename(entree)} assemblé` });
  return sortie;
}
