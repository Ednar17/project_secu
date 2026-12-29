// Un long rendu qui laisse passer les clics, et une page cachée qui se repose.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { creerFauxDom } from '../../outils/faux-dom.js';
import { cederLaMain, parTranches, reposerSiCachee } from '../../transitions/tranches.js';

/** Une page, un ordonnanceur qui compte, et une horloge que l'essai avance à la main. */
async function visiter(action, { sansOrdonnanceur = false } = {}) {
  const dom = creerFauxDom();
  const retirer = dom.installer();
  document.visibilityState = 'visible';
  const vraie = Object.getOwnPropertyDescriptor(globalThis, 'performance');
  let heure = 0;
  let cessions = 0;
  Object.defineProperty(globalThis, 'performance', { value: { now: () => heure }, configurable: true, writable: true });
  if (!sansOrdonnanceur) {
    globalThis.scheduler = { yield: async () => {
      cessions += 1;
    } };
  }
  try {
    await action({ dom, avancer: (ms) => {
      heure += ms;
    }, cessions: () => cessions });
  } finally {
    Object.defineProperty(globalThis, 'performance', vraie);
    delete globalThis.scheduler;
    retirer();
  }
}

test('parTranches : tout est fait, dans l’ordre, en cédant la main dès que la tranche est pleine', () => visiter(async ({ avancer, cessions }) => {
  const faits = [];
  const fini = await parTranches([1, 2, 3, 4, 5, 6], (n, rang) => {
    faits.push([n, rang]);
    avancer(4);
  }, { tranche: 8 });
  assert.equal(fini, true);
  assert.deepEqual(faits, [[1, 0], [2, 1], [3, 2], [4, 3], [5, 4], [6, 5]]);
  assert.equal(cessions(), 2, 'après la deuxième et la quatrième ; rien ne sert de céder à la fin');
}));

test('parTranches : la première tranche est faite tout de suite, sans attendre', () => visiter(async ({ avancer }) => {
  const faits = [];
  const promesse = parTranches([1, 2, 3], (n) => {
    faits.push(n);
    avancer(5);
  }, { tranche: 8 });
  assert.deepEqual(faits, [1, 2]);
  await promesse;
}));

test('parTranches : une vue dépassée s’arrête, et le dit', () => visiter(async ({ avancer }) => {
  const faits = [];
  let encore = true;
  const fini = await parTranches([1, 2, 3, 4], (n) => {
    faits.push(n);
    avancer(10);
    encore = n < 2;
  }, { tranche: 8, tantQue: () => encore });
  assert.deepEqual([fini, faits], [false, [1, 2]]);
}));

test('parTranches : page cachée, on ne cède rien : personne n’attend, et les minuteries y sont ralenties', () => visiter(async ({ avancer, cessions }) => {
  document.visibilityState = 'hidden';
  let faits = 0;
  await parTranches([1, 2, 3], () => {
    faits += 1;
    avancer(50);
  });
  assert.deepEqual([faits, cessions()], [3, 0]);
}));

test('parTranches : une faute remonte à l’appelant', () => visiter(async () => {
  await assert.rejects(parTranches([1], () => {
    throw new Error('carte impossible');
  }), /carte impossible/);
}));

test('cederLaMain : sans scheduler.yield, une minuterie, et le reste du travail attend bien', () => visiter(async () => {
  const ordre = [];
  setTimeout(() => ordre.push('un clic'), 0);
  await cederLaMain();
  ordre.push('la suite');
  assert.deepEqual(ordre, ['un clic', 'la suite']);
}, { sansOrdonnanceur: true }));

test('reposerSiCachee : la racine le dit, la feuille de style suspend, et tout se débranche', () => visiter(async ({ dom }) => {
  const racine = document.documentElement;
  const vus = [];
  const arreter = reposerSiCachee((cachee) => vus.push(cachee));
  assert.deepEqual([racine.hasAttribute('data-cachee'), vus], [false, [false]]);
  document.visibilityState = 'hidden';
  await dom.declencher(document, 'visibilitychange');
  assert.deepEqual([racine.hasAttribute('data-cachee'), vus], [true, [false, true]]);
  document.visibilityState = 'visible';
  await dom.declencher(document, 'visibilitychange');
  assert.equal(racine.hasAttribute('data-cachee'), false);
  document.visibilityState = 'hidden';
  await dom.declencher(document, 'visibilitychange');
  arreter();
  assert.equal(racine.hasAttribute('data-cachee'), false, 'débranchée, la page ne reste pas figée');
  await dom.declencher(document, 'visibilitychange');
  assert.deepEqual(vus, [false, true, false, true]);
}));
