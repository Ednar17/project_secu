// Essais de la clé calculée d'une œuvre (outils/langage/references.js) : Q… ↔ uuid, dans les deux sens, et tout ce qui est refusé.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { CATALOGUE } from '../site/catalogue.js';
import { identifiantWikidata } from '../site/externe.js';
import { CLES_DU_CORPS, validerCorpsCritique } from '../site/regles.js';
import { qDeUuid, uuidDeQ } from '../outils/langage/references.js';

test('aller et retour : les 43 œuvres, Q1 et un numéro de 12 chiffres', () => {
  assert.equal(uuidDeQ('Q24815'), '00000000-0000-8000-8000-000000024815');
  assert.equal(uuidDeQ('Q1'), '00000000-0000-8000-8000-000000000001');
  assert.equal(uuidDeQ('Q123456789012'), '00000000-0000-8000-8000-123456789012');
  assert.equal(CATALOGUE.length, 43);
  const tous = [...CATALOGUE.map((o) => o.wikidata), 'Q1', 'Q10', 'Q100000000000', 'Q123456789012', 'Q999999999999'];
  for (const q of tous) {
    assert.equal(qDeUuid(uuidDeQ(q)), q);
  }
  assert.equal(new Set(tous.map(uuidDeQ)).size, tous.length, 'deux œuvres n’ont jamais la même clé');
});

test('un identifiant qui n’est pas canonique ne donne aucune clé', () => {
  const refuses = ['Q0', 'Q012', 'Q000000000001', 'Q1234567890123', 'q1', 'Q', '', '1', 'Q-1', 'Q+1', 'Q1.0', 'Q1e3', ' Q1', 'Q1 ', 'Q1\n', 'Q1\nQ2',
    'Q１', 'Q١', 'http://www.wikidata.org/entity/Q1', uuidDeQ('Q1'), null, undefined, 1, 24815n, ['Q1'], { toString: () => 'Q1' }];
  for (const q of refuses) {
    assert.equal(uuidDeQ(q), null, String(q));
  }
});

test('un uuid qui n’est pas une clé calculée ne donne aucune œuvre', () => {
  const refuses = ['00000000-0000-8000-8000-000000000000', '00000000-0000-8000-8000-00000000000A', '00000000-0000-8000-8000-00000000000a',
    '00000000-0000-8000-8000-0000000024815', '00000000-0000-8000-8000-24815', '00000000-0000-4000-8000-000000024815',
    '00000000-0000-8000-9000-000000024815', '10000000-0000-8000-8000-000000024815', '6f1c2d1e-0000-4000-8000-000000000000',
    '6F1C2D1E-0000-8000-8000-000000000001', '00000000000080008000000000024815', '{00000000-0000-8000-8000-000000024815}',
    ' 00000000-0000-8000-8000-000000024815', '00000000-0000-8000-8000-000000024815\n', 'Q24815', '', null, undefined, 24815,
    ['00000000-0000-8000-8000-000000024815']];
  for (const uuid of refuses) {
    assert.equal(qDeUuid(uuid), null, String(uuid));
  }
});

test('ce module admet les mêmes identifiants que le reste du site, et sa clé passe les règles d’une critique', () => {
  for (const q of ['Q1', 'Q999999999999', 'Q0', 'Q01', 'Q1234567890123', 'q5', 'Q5 ', 'Q5\n']) {
    assert.equal(uuidDeQ(q) !== null, identifiantWikidata(q) === q, q);
  }
  const corps = Object.fromEntries(CLES_DU_CORPS.map((cle) => [cle, 0]));
  const fautes = (oeuvre) => validerCorpsCritique({ ...corps, oeuvre }).erreurs.map((e) => e.champ);
  assert.ok(!fautes(uuidDeQ('Q24815')).includes('oeuvre'));
  assert.ok(fautes('Q24815').includes('oeuvre'));
});
