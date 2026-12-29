// Sortir avant de partir : le geste final a toujours lieu, une fois et une seule.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { rester, sortir } from '../../mouvements/sortir.js';
import { creerFauxDom } from '../../outils/faux-dom.js';
import { installerUnFauxEcran } from '../../outils/faux-ecran.js';
import { installerDesPlaces } from '../../outils/faux-passage.js';

const patienter = (ms) => new Promise((resoudre) => {
  setTimeout(resoudre, ms);
});

async function visiter(action) {
  const dom = creerFauxDom({ styles: true });
  const retirer = dom.installer();
  const ecran = installerUnFauxEcran();
  document.visibilityState = 'visible';
  const { animations } = installerDesPlaces(dom.Element, window);
  const { animate } = Element.prototype;
  Element.prototype.animate = function animer(...details) {
    const animation = animate.apply(this, details);
    animation.reverse = () => {
      animation.retournee = true;
    };
    return animation;
  };
  const message = document.createElement('p');
  document.body.append(message);
  let faits = 0;
  try {
    await action({ message, animations, ecran, enlever: () => {
      faits += 1;
      message.remove();
    }, faits: () => faits });
  } finally {
    ecran.retirer();
    retirer();
  }
}

test('sortir : l’élément reste le temps du salut, puis le geste a lieu une fois, sans attendre la fin de l’animation', () => visiter(async ({ message, animations, enlever, faits }) => {
  const promesse = sortir(message, enlever, { duree: 10 });
  assert.deepEqual([faits(), message.isConnected, animations.length], [0, true, 1]);
  assert.deepEqual(animations[0].images, [{}, { opacity: 0, translate: '0px 0.5rem' }], 'il part de là où il est');
  assert.equal(await promesse, true);
  assert.deepEqual([faits(), message.isConnected, animations[0].annulee], [1, false, true]);
}));

test('sortir : deux demandes, une seule sortie, une seule réponse', () => visiter(async ({ message, animations, enlever, faits }) => {
  const [une, deux] = [sortir(message, enlever, { duree: 5 }), sortir(message, enlever, { duree: 5 })];
  assert.equal(une, deux);
  await une;
  assert.deepEqual([faits(), animations.length], [1, 1]);
}));

test('rester : rappelé en pleine sortie, il revient sur ses pas ; il pourra ressortir', () => visiter(async ({ message, animations, enlever, faits }) => {
  assert.equal(rester(message), false, 'il ne sortait pas');
  const promesse = sortir(message, enlever, { duree: 10 });
  assert.equal(rester(message), true);
  assert.equal(await promesse, false);
  await patienter(25);
  assert.deepEqual([faits(), message.isConnected, animations[0].retournee], [0, true, true]);
  assert.equal(await sortir(message, enlever, { duree: 5 }), true);
  assert.equal(faits(), 1);
}));

test('sortir : mouvement refusé, page cachée, navigateur sans animations : le geste a lieu tout de suite', async () => {
  for (const cas of ['refus', 'cachée', 'ancien', 'système', 'robinet']) {
    await visiter(async ({ message, animations, ecran, enlever, faits }) => {
      if (cas === 'cachée') {
        document.visibilityState = 'hidden';
      } else if (cas === 'ancien') {
        delete Element.prototype.animate;
      } else if (cas === 'système') {
        ecran.repondre('(prefers-reduced-motion: reduce)', true);
      } else if (cas === 'robinet') {
        document.documentElement.setAttribute('data-mouvement', 'non');
      }
      const promesse = sortir(message, enlever, cas === 'refus' ? { permis: () => false } : {});
      assert.deepEqual([faits(), animations.length], [1, 0], cas);
      assert.equal(await promesse, true);
    });
  }
});

test('sortir : une faute dans le geste revient dans la promesse, animée ou non, et l’élément peut ressortir', () => visiter(async ({ message, enlever, faits }) => {
  const rater = () => {
    throw new Error('geste impossible');
  };
  await assert.rejects(sortir(message, rater, { duree: 5 }), /geste impossible/);
  await assert.rejects(sortir(message, rater, { permis: () => false }), /geste impossible/);
  await sortir(message, enlever, { duree: 5 });
  assert.equal(faits(), 1);
}));

test('sortir : la transition de la feuille de style ne rejoue pas la sortie ; une animation sans fin n’est pas touchée', () => visiter(async ({ message }) => {
  const finies = [];
  message.getAnimations = () => [{ transitionProperty: 'opacity', finish: () => finies.push('transition') }, { finish: () => finies.push('autre') }];
  await sortir(message, () => message.setAttribute('hidden', ''), { duree: 5 });
  assert.deepEqual(finies, ['transition']);
}));
