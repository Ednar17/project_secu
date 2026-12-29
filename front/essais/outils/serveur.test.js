// Le petit serveur des mesures : fermé par défaut, local seulement, avec la même politique que les sites.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import http from 'node:http';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { performance } from 'node:perf_hooks';
import { brotliDecompressSync, gunzipSync } from 'node:zlib';

import { livrer } from '../../outils/livrer.js';
import { DOSSIERS_SERVIS, POLITIQUE, demarrer } from '../../outils/serveur.js';
import { VERSIONS } from '../../outils/terrain.js';

/** Une requête brute (fetch corrige les adresses avant de les envoyer, ce qui cacherait les remontées de chemin). */
function demander(port, chemin, { methode = 'GET', entetes = {} } = {}) {
  return new Promise((resoudre, rejeter) => {
    const requete = http.request({ host: '127.0.0.1', port, path: chemin, method: methode, headers: entetes }, (r) => {
      const morceaux = [];
      r.on('data', (m) => morceaux.push(m));
      r.on('end', () => resoudre({ statut: r.statusCode, entetes: r.headers, corps: Buffer.concat(morceaux) }));
    });
    requete.on('error', rejeter);
    requete.end();
  });
}

async function avecUnServeur(action, options = {}) {
  const racine = mkdtempSync(path.join(tmpdir(), 'serveur-'));
  for (const d of ['noyau', 'livraison', '.git', 'essais/noyau']) {
    mkdirSync(path.join(racine, d), { recursive: true });
  }
  writeFileSync(path.join(racine, 'noyau', 'a.js'), 'export const a = 1;\n');
  writeFileSync(path.join(racine, 'noyau', 'note.txt'), 'non servi');
  writeFileSync(path.join(racine, 'secret.js'), 'non servi');
  writeFileSync(path.join(racine, '.git', 'config.js'), 'non servi');
  writeFileSync(path.join(racine, 'essais', 'noyau', 'a.test.js'), 'non servi');
  livrer(VERSIONS.origine, path.join(racine, 'livraison', 'origine'));
  const { serveur, port } = await demarrer({ racine, port: 0, ...options });
  try {
    await action(port, serveur);
  } finally {
    await new Promise((resoudre) => {
      serveur.close(resoudre);
      serveur.closeAllConnections?.();
    });
    rmSync(racine, { recursive: true, force: true });
  }
}

test('n’écoute que sur la machine, et ne sert que des dossiers nommés', async () => {
  assert.ok(!DOSSIERS_SERVIS.some((d) => d === '' || d.startsWith('.')));
  await avecUnServeur(async (port, serveur) => {
    assert.equal(serveur.address().address, '127.0.0.1');
    assert.equal((await demander(port, '/noyau/a.js')).statut, 200);
    for (const chemin of ['/', '/secret.js', '/.git/config.js', '/noyau/note.txt', '/noyau/', '/noyau',
      '/essais/noyau/a.test.js', '/noyau/../secret.js', '/noyau/%2e%2e/secret.js', '/noyau/..%5csecret.js', '//a.js',
      '/noyau/a.js%00', '/noyauX/a.js', '/livraison/origine/app.js.br']) {
      const { statut, corps } = await demander(port, chemin);
      assert.ok(statut === 404 || statut === 400, `${chemin} : ${statut}`);
      assert.ok(!corps.toString('utf8').includes('non servi'), chemin);
    }
  });
});

test('GET et HEAD seulement, et seulement sous son propre nom', async () => {
  await avecUnServeur(async (port) => {
    assert.equal((await demander(port, '/noyau/a.js', { methode: 'POST' })).statut, 405);
    const tete = await demander(port, '/noyau/a.js', { methode: 'HEAD' });
    assert.deepEqual([tete.statut, tete.corps.length, tete.entetes['content-length']], [200, 0, '20']);
    assert.equal((await demander(port, '/noyau/a.js', { entetes: { Host: 'autre.test' } })).statut, 421);
  });
});

test('la politique de sécurité est sur chaque réponse, sans aucun unsafe', async () => {
  assert.ok(!POLITIQUE.includes('unsafe'));
  assert.match(POLITIQUE, /require-trusted-types-for 'script'; trusted-types 'none'/);
  await avecUnServeur(async (port) => {
    for (const chemin of ['/noyau/a.js', '/livraison/origine/index.html', '/absent.js']) {
      const { entetes } = await demander(port, chemin);
      assert.equal(entetes['content-security-policy'], POLITIQUE, chemin);
      assert.equal(entetes['x-content-type-options'], 'nosniff');
      assert.equal(entetes['cache-control'], 'no-store');
    }
  });
});

test('la livraison part compressée quand le navigateur le demande, avec le bon type et Vary', async () => {
  await avecUnServeur(async (port) => {
    const chemin = '/livraison/origine/app.js';
    const brut = await demander(port, chemin);
    const br = await demander(port, chemin, { entetes: { 'Accept-Encoding': 'gzip, deflate, br, zstd' } });
    const gz = await demander(port, chemin, { entetes: { 'Accept-Encoding': 'gzip' } });
    assert.equal(brut.entetes['content-encoding'], undefined);
    assert.equal(br.entetes['content-encoding'], 'br');
    assert.equal(gz.entetes['content-encoding'], 'gzip');
    for (const r of [brut, br, gz]) {
      assert.equal(r.entetes['content-type'], 'text/javascript; charset=utf-8');
      assert.equal(r.entetes.vary, 'Accept-Encoding');
    }
    assert.deepEqual(brotliDecompressSync(br.corps), brut.corps);
    assert.deepEqual(gunzipSync(gz.corps), brut.corps);
    // Hors de la livraison, rien n'est compressé : on sert les fichiers tels qu'ils sont écrits.
    const noyau = await demander(port, '/noyau/a.js', { entetes: { 'Accept-Encoding': 'br' } });
    assert.equal(noyau.entetes['content-encoding'], undefined);
  });
});

test('un réseau lent simulé : une attente par requête, et un tuyau partagé par toutes', async () => {
  await avecUnServeur(async (port) => {
    const debut = performance.now();
    const { corps } = await demander(port, '/noyau/a.js');
    assert.ok(performance.now() - debut >= 75, 'une latence de 80 ms au moins');
    assert.equal(corps.length, 20);
    // 57 523 octets de app.js deviennent 47 012 épurés : à 200 Ko/s, deux envois à la file prennent près d'une
    // demi-seconde, même demandés en même temps.
    const avant = performance.now();
    await Promise.all([1, 2].map(() => demander(port, '/livraison/origine/app.js')));
    assert.ok(performance.now() - avant >= 450, `${performance.now() - avant} ms`);
  }, { latence: 80, debit: 200 });
});
