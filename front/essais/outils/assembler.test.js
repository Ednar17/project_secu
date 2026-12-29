// La livraison en un seul fichier : les mêmes modules, dans l'ordre où le navigateur les aurait joués, chacun dans sa boîte.
// Ce que l'outil ne sait pas faire sans rien changer au sens, il le refuse.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

import { assembler } from '../../outils/assembler.js';
import { grapheDuPremierAffichage, importsDe } from '../../outils/graphe.js';
import { livrer } from '../../outils/livrer.js';
import { VERSIONS } from '../../outils/terrain.js';
import { visiter } from '../terrain/visite.js';

async function dansUnDossierTemporaire(action) {
  const dossier = mkdtempSync(path.join(tmpdir(), 'assembler-'));
  try {
    return await action(dossier);
  } finally {
    rmSync(dossier, { recursive: true, force: true });
  }
}

/** Écrit des modules, les assemble, joue le résultat, et rend ce qu'ils ont noté dans `globalThis.releve`. */
function jouer(modules) {
  return dansUnDossierTemporaire(async (dossier) => {
    for (const [nom, texte] of Object.entries(modules)) {
      writeFileSync(path.join(dossier, nom), texte);
    }
    const assemble = assembler(path.join(dossier, 'app.js'));
    assert.deepEqual(importsDe(assemble), []);
    writeFileSync(path.join(dossier, 'assemble.mjs'), assemble);
    globalThis.releve = [];
    try {
      await import(pathToFileURL(path.join(dossier, 'assemble.mjs')).href);
      return globalThis.releve;
    } finally {
      delete globalThis.releve;
    }
  });
}

const lignes = (...textes) => `${textes.join('\n')}\n`;

test('chaque module est joué une fois, après ceux dont il dépend, sans mélanger leurs noms', async () => {
  const releve = await jouer({
    'app.js': lignes(
      "import { a, doubler as fois2 } from './a.js';",
      'import {', '  B,', '  renomme,', "} from './b.js';",
      "import './effet.js';",
      "const prive = 'app'; // le même nom que dans les autres",
      'releve.push(prive, a, fois2(4), new B().nom, renomme, texte());',
      "function texte() { return 'export const faux = 1;'; }",
    ),
    'a.js': lignes(
      "import { compte } from './commun.js';",
      "const prive = 'a';",
      "export const a = prive + ' ' + compte();",
      'export function doubler(n) { return 2 * n; }',
      'export const { x, y } = { x: 1, y: 2 };',
    ),
    'b.js': lignes(
      "import { x, y } from './a.js';",
      "import { compte } from './commun.js';",
      "const prive = 'b';",
      "export class B { nom = [prive, x + y, compte()].join(' '); }",
      "const interne = 'renommé';",
      'export { interne as renomme };',
    ),
    'commun.js': lignes(
      "releve.push('commun');",
      'let appels = 0;',
      'export async function inutile() {}',
      'export const compte = () => { appels += 1; return appels; };',
    ),
    'effet.js': "releve.push('effet');\n",
  });
  assert.deepEqual(releve, ['commun', 'effet', 'app', 'a 1', 8, 'b 3 2', 'renommé', 'export const faux = 1;']);
});

test('une porte d’entrée qui ne fait que passer', async () => {
  const releve = await jouer({
    'app.js': "import { deux, un } from './porte.js';\nreleve.push(un, deux);\n",
    'porte.js': "export { un, autre as deux } from './fond.js';\n",
    'fond.js': 'export const un = 1;\nexport const autre = 2;\n',
  });
  assert.deepEqual(releve, [1, 2]);
});

test('ce qui changerait de sens est refusé, avec le nom du module', async () => {
  for (const [modules, message] of [
    [{ 'app.js': "import { a } from './a.js';\nexport const b = 1;\na();\n", 'a.js': "import { b } from './app.js';\nexport const a = () => b;\n" }, /en rond/],
    [{ 'app.js': "import { n } from './a.js';\nn;\n", 'a.js': 'export let n = 1;\n' }, /a\.js.*export let/],
    [{ 'app.js': "import a from './a.js';\na;\n", 'a.js': 'export const b = 1;\n' }, /app\.js/],
    [{ 'app.js': "import * as a from './a.js';\na;\n", 'a.js': 'export const b = 1;\n' }, /app\.js/],
    [{ 'app.js': "import { a } from './a.js';\na;\n", 'a.js': 'export default 1;\n' }, /a\.js/],
    [{ 'app.js': "export * from './a.js';\n", 'a.js': 'export const b = 1;\n' }, /app\.js/],
    [{ 'app.js': "import('./a.js');\n", 'a.js': 'export const b = 1;\n' }, /import\(\)/],
    [{ 'app.js': 'new Worker(new URL("./a.js", import.meta.url));\n', 'a.js': '' }, /import\.meta/],
    [{ 'app.js': "import { absent } from './a.js';\nabsent;\n", 'a.js': 'export const b = 1;\n' }, /absent/],
  ]) {
    await assert.rejects(async () => jouer(modules), message, JSON.stringify(modules));
  }
});

test('le site livré en un fichier : une seule vague, et la même visite que l’origine, étape par étape', async () => {
  const origine = await visiter('origine');
  for (const version of ['point-zero', 'noyau']) {
    await dansUnDossierTemporaire(async (base) => {
      const sortie = path.join(base, 'site');
      mkdirSync(sortie);
      livrer(VERSIONS[version], sortie, { enUnFichier: true });
      const graphe = grapheDuPremierAffichage(sortie);
      assert.deepEqual(graphe.filter((f) => f.role === 'module').map((f) => [f.nom, f.vague]), [['app.js', 1]]);
      assert.doesNotMatch(readFileSync(path.join(sortie, 'index.html'), 'utf8'), /modulepreload/);
      writeFileSync(path.join(base, 'package.json'), '{ "type": "module" }');
      const livree = await visiter(sortie);
      const visible = ({ releve }) => Object.entries(releve).map(([etape, r]) => [etape, r.page, r.titre, r.focus]);
      assert.deepEqual(visible(livree), visible(origine), version);
      assert.deepEqual(livree.erreurs, []);
    });
  }
});
