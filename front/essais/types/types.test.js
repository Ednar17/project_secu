// Les types écrits en commentaires disent vrai : c'est TypeScript qui le vérifie, celui que Visual Studio Code apporte.
// Sans lui, cet essai est sauté, et le dit.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { verifierLesTypes } from '../../outils/verifier-types.js';

test('le noyau, le dessin, leurs usages et l’exemple : aucune faute de type, et chaque faute écrite exprès est vue', (t) => {
  const releve = verifierLesTypes();
  if (releve === null) {
    t.skip('TypeScript n’est pas sur cette machine.');
    return;
  }
  assert.deepEqual(releve.fautes, []);
});
