// Savoir qu'une animation est finie : à l'heure, plus tard si elle est ralentie, et quand même si elle est gelée.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { quandFinie } from '../../transitions/finir.js';

const attendre = (ms) => new Promise((resoudre) => {
  setTimeout(resoudre, ms);
});
/** Un PC chargé répond tard : on attend que ce soit vrai, trois secondes au plus. */
const jusqua = async (vrai) => {
  for (let tour = 0; tour < 300 && !vrai(); tour += 1) {
    await attendre(10);
  }
};

test('finie à l’heure, en pause, ou gelée par une page cachée : l’action a lieu une fois', async () => {
  for (const animation of [{ playState: 'finished', currentTime: 10 }, { playState: 'paused', currentTime: 4 }, { playState: 'running', currentTime: 0 },
    { playState: 'running', currentTime: 6 }, { playState: 'running', currentTime: null }]) {
    let faits = 0;
    quandFinie(animation, 10, () => {
      faits += 1;
    });
    assert.equal(faits, 0);
    await jusqua(() => faits > 0);
    await attendre(40);
    assert.equal(faits, 1, JSON.stringify(animation));
  }
});

test('ralentie : on attend sa vraie fin', async () => {
  const animation = { playState: 'running', get currentTime() {
    return performance.now();
  } };
  let faits = 0;
  quandFinie(animation, 10, () => {
    faits += 1;
  });
  await attendre(120);
  assert.equal(faits, 0, 'elle avance encore');
  animation.playState = 'finished';
  await jusqua(() => faits > 0);
  assert.equal(faits, 1);
});

test('renoncer : l’action n’a pas lieu', async () => {
  let faits = 0;
  quandFinie({ playState: 'finished', currentTime: 0 }, 5, () => {
    faits += 1;
  })();
  await attendre(40);
  assert.equal(faits, 0);
});
