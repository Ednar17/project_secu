// La livraison : les mêmes fichiers, sans commentaires, avec leurs versions compressées. Rien d'autre ne doit changer.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { brotliDecompressSync, gunzipSync } from 'node:zlib';

import { epurer } from '../../outils/epurer.js';
import { grapheDuPremierAffichage } from '../../outils/graphe.js';
import { livrer } from '../../outils/livrer.js';
import { VERSIONS } from '../../outils/terrain.js';

function dansUnDossierTemporaire(action) {
  const dossier = mkdtempSync(path.join(tmpdir(), 'livrer-'));
  try {
    return action(dossier);
  } finally {
    rmSync(dossier, { recursive: true, force: true });
  }
}

test('chaque fichier du site est livré épuré, et ses versions compressées redonnent les mêmes octets', () => {
  dansUnDossierTemporaire((sortie) => {
    const rendu = livrer(VERSIONS.origine, sortie);
    const noms = grapheDuPremierAffichage(VERSIONS.origine).map((f) => f.nom).sort();
    assert.deepEqual(rendu.map((f) => f.nom).sort(), noms);
    for (const nom of noms) {
      const livre = readFileSync(path.join(sortie, nom), 'utf8');
      assert.equal(livre, epurer(nom, readFileSync(path.join(VERSIONS.origine, nom), 'utf8')), nom);
      assert.equal(brotliDecompressSync(readFileSync(path.join(sortie, `${nom}.br`))).toString('utf8'), livre, nom);
      assert.equal(gunzipSync(readFileSync(path.join(sortie, `${nom}.gz`))).toString('utf8'), livre, nom);
    }
  });
});

test('un module pris hors du site entre dans la livraison, et les chemins suivent', () => {
  dansUnDossierTemporaire((base) => {
    for (const d of ['noyau', 'terrain/essai/site', 'sortie']) {
      mkdirSync(path.join(base, d), { recursive: true });
    }
    writeFileSync(path.join(base, 'noyau', 'noyau.js'), "export { a } from './a.js'; // le noyau\n");
    writeFileSync(path.join(base, 'noyau', 'a.js'), "export const a = '../../../noyau/noyau.js';\n");
    const site = path.join(base, 'terrain', 'essai', 'site');
    writeFileSync(path.join(site, 'app.js'), "import { a } from '../../../noyau/noyau.js';\nconsole.log(a);\n");
    writeFileSync(path.join(site, 'index.html'), '<!doctype html>\n'
      + '<link rel="modulepreload" href="../../../noyau/a.js">\n<script type="module" src="app.js"></script>\n');
    const sortie = path.join(base, 'sortie');
    livrer(site, sortie);
    assert.deepEqual(grapheDuPremierAffichage(sortie).map((f) => f.nom).sort(),
      ['app.js', 'index.html', 'noyau/a.js', 'noyau/noyau.js']);
    // Seul le chemin de l'import change ; le même texte dans une chaîne ordinaire n'est pas un import.
    assert.equal(readFileSync(path.join(sortie, 'app.js'), 'utf8'),
      "import { a } from './noyau/noyau.js';\nconsole.log(a);\n");
    assert.equal(readFileSync(path.join(sortie, 'noyau', 'a.js'), 'utf8'),
      "export const a = '../../../noyau/noyau.js';\n");
    assert.match(readFileSync(path.join(sortie, 'index.html'), 'utf8'), /href="noyau\/a\.js"/);
  });
});

test('livrer deux fois ne laisse pas de restes, et refuse d’écrire dans un dossier qui n’est pas une livraison', () => {
  dansUnDossierTemporaire((base) => {
    const sortie = path.join(base, 'sortie');
    livrer(VERSIONS.origine, sortie);
    writeFileSync(path.join(sortie, 'vieux.js'), '');
    livrer(VERSIONS.origine, sortie);
    assert.ok(!readdirSync(sortie).includes('vieux.js'));
    const autre = path.join(base, 'autre');
    mkdirSync(autre);
    writeFileSync(path.join(autre, 'precieux.txt'), 'à garder');
    assert.throws(() => livrer(VERSIONS.origine, autre), /livraison/);
    assert.equal(readFileSync(path.join(autre, 'precieux.txt'), 'utf8'), 'à garder');
  });
});
