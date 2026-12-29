// La livraison (outils/livrer.js) : le même site, moins les commentaires. La preuve : les mêmes fichiers, le même arbre
// syntaxique pour chaque script (l'analyseur que Node embarque), et chaque module livré se charge comme sa source.
import { after, test } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

import { DOSSIERS, epurerFichier, fichiersDe, livrer } from '../outils/livrer.js';

const DEPOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const sortie = mkdtempSync(path.join(os.tmpdir(), 'livraison-'));
after(() => rmSync(sortie, { recursive: true, force: true }));
const ecrits = await livrer(sortie);
writeFileSync(path.join(sortie, 'package.json'), '{ "type": "module" }');
const scripts = ecrits.filter((f) => f.endsWith('.js'));
const lire = (racine, relatif) => readFileSync(path.join(racine, relatif), 'utf8');

test('la livraison a les mêmes fichiers que les sources, et pèse moins', async () => {
  const attendus = [];
  for (const dossier of DOSSIERS) attendus.push(...await fichiersDe(DEPOT, dossier));
  assert.deepEqual(ecrits, attendus);
  // Sans les extraits de Wikipédia : des données, où il n'y a rien à épurer.
  const code = scripts.filter((f) => f !== 'site/accueil-critique-donnees.js');
  assert.equal(code.length, scripts.length - 1);
  const poids = (racine) => code.reduce((total, f) => total + lire(racine, f).length, 0);
  assert.ok(poids(sortie) < 0.85 * poids(DEPOT));
});

test('chaque script livré a le même arbre syntaxique que sa source', () => {
  const programme = `
    const { parse } = require('internal/deps/acorn/acorn/dist/acorn');
    const enTexte = (code) => JSON.stringify(parse(code, { ecmaVersion: 'latest', sourceType: 'module' }),
      (cle, v) => (cle === 'start' || cle === 'end' ? undefined : typeof v === 'bigint' || v instanceof RegExp ? String(v) : v));
    let entree = '';
    process.stdin.setEncoding('utf8'); // Sinon un caractère coupé entre deux morceaux se perd.
    process.stdin.on('data', (m) => { entree += m; }).on('end', () => {
      process.stdout.write(JSON.stringify(JSON.parse(entree).filter(([, a, b]) => enTexte(a) !== enTexte(b)).map(([nom]) => nom)));
    });`;
  const paires = scripts.map((f) => [f, lire(DEPOT, f), lire(sortie, f)]);
  assert.ok(paires.length > 10);
  assert.deepEqual(JSON.parse(execFileSync(process.execPath, ['--expose-internals', '-e', programme],
    { input: JSON.stringify(paires), encoding: 'utf8' })), []);
});

test('chaque module livré se charge comme sa source, avec les mêmes exports', async () => {
  const charger = async (racine, f) => {
    try {
      const module = await import(pathToFileURL(path.join(racine, f)).href);
      return Object.entries(module).map(([nom, valeur]) => [nom, typeof valeur,
        typeof valeur === 'function' ? valeur.length : JSON.stringify(valeur)]);
    } catch (erreur) {
      return erreur.constructor.name; // Un module qui veut une page échoue pareil des deux côtés.
    }
  };
  let charges = 0;
  for (const f of scripts) {
    const [source, livre] = [await charger(DEPOT, f), await charger(sortie, f)];
    assert.deepEqual(livre, source, f);
    charges += Array.isArray(livre) ? 1 : 0;
  }
  assert.ok(charges > 10);
});

test('les commentaires partent, pas ce qui leur ressemble ; un en-tête de licence reste', () => {
  assert.equal(epurerFichier('a.js', "const u = '//'; // non\nconst s = \"/* */\", r = /\\/\\*/, d = (u) / 2;\n"),
    "const u = '//';\nconst s = \"/* */\", r = /\\/\\*/, d = (u) / 2;\n");
  assert.equal(epurerFichier('a.js', '// SPDX-License-Identifier: MIT\n// suite\nlet a; // non\n'),
    '// SPDX-License-Identifier: MIT\n// suite\nlet a;\n');
});

// Le bordereau (front-maison/VERSION.json, essayé par noyau.test.js) couvre les sources : la copie livrée du noyau, du dessin et
// des transitions doit en être l'épuration exacte.
test('le noyau livré est la version figée, épurée', () => {
  let compares = 0;
  for (const partie of ['noyau', 'graphique', 'transitions']) {
    for (const nom of readdirSync(path.join(sortie, 'site', partie)).filter((n) => n.endsWith('.js'))) {
      assert.equal(lire(sortie, `site/${partie}/${nom}`), epurerFichier(nom, lire(DEPOT, `front-maison/${partie}/${nom}`).replaceAll('\r\n', '\n')),
        `${partie}/${nom}`);
      compares += 1;
    }
  }
  assert.ok(compares > 5);
});
