// Le noyau que sert ce site est la version figée, aux fins de ligne près : une retouche « juste pour voir » se voit ici. Ses
// propres essais sont avec elle, dans front-maison/essais/, et passent avec ceux du site.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

import { comparer } from '../front-maison/outils/poser.js';

// Le bordereau est rangé à côté de ce qu'il décrit : retouchés ensemble, ils seraient encore d'accord. Son empreinte est donc
// écrite ici. Elle ne change qu'avec une nouvelle version figée, en même temps que son numéro.
const VERSION = '2.2.0';
const BORDEREAU = 'f6368bc27de8149fa10261ae227d522c5b96e8be073bcc39cbe211c98c2d9104';

test('le bordereau est celui de la version attendue', () => {
  const texte = readFileSync(new URL('../front-maison/VERSION.json', import.meta.url), 'utf8').replaceAll('\r\n', '\n');
  assert.equal(JSON.parse(texte).version, VERSION);
  assert.equal(createHash('sha256').update(texte).digest('hex'), BORDEREAU);
});

test('le noyau servi est bien la version figée', () => {
  assert.deepEqual(comparer(fileURLToPath(new URL('../site', import.meta.url))), []);
});
