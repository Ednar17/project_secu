// La démonstration des transitions, sur sa vraie page : elle fait ce que son texte annonce, avec et sans transition de vue.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';

import { ouvrirPage, souffler } from '../../outils/ouvrir.js';
import { installerDesPlaces, installerUnFauxPassage } from '../../outils/faux-passage.js';
import { RACINE } from '../../outils/terrain.js';

/** Ouvre la page avec un historique d'une entrée par adresse. */
async function visiter(action) {
  const entrees = [null];
  let rang = 0;
  globalThis.history = {
    get state() {
      return entrees[rang];
    },
    replaceState(etat) {
      entrees[rang] = etat;
    },
  };
  const page = await ouvrirPage(path.join(RACINE, 'exemple'), { fichier: 'transitions.html', avecEcran: true, styles: true });
  page.window.scrollTo = ({ top }) => {
    page.window.scrollY = top;
  };
  const un = (selecteur) => page.document.querySelector(selecteur);
  try {
    // L'étagère se remplit par tranches, et cède la main entre deux.
    for (let tour = 0; tour < 200 && page.document.querySelectorAll('.etagere a').length < 300; tour += 1) {
      await new Promise((resoudre) => {
        setTimeout(resoudre, 5);
      });
    }
    await action({ ...page, un, places: installerDesPlaces(page.Element, page.window),
      suivre: async (adresse) => {
        rang += 1;
        entrees.length = rang;
        entrees.push(null);
        await page.aller(adresse);
      },
      revenir: async (adresse) => {
        rang -= 1;
        await page.aller(adresse);
      } });
    assert.deepEqual(page.erreurs, []);
  } finally {
    page.fermer();
    delete globalThis.history;
  }
}

test('la démonstration sans transition de vue : ouvrir, revenir à sa place, trier', () => visiter(async ({ document, window, un, suivre, revenir, declencher }) => {
  assert.equal(document.querySelectorAll('.etagere a').length, 300, 'l’étagère s’est remplie');
  window.scrollY = 640;
  await suivre('#/carnet/7');
  assert.deepEqual([un('h1').textContent, window.scrollY, document.activeElement === un('h1')], ['Recettes 7', 0, true]);
  await revenir('#/');
  assert.deepEqual([window.scrollY, document.activeElement === un('[data-carnet="7"]')], [640, true], 'la place et le carnet d’où l’on venait');
  const boutons = document.querySelectorAll('.tris button');
  await declencher(boutons[2], 'click');
  assert.equal(un('.legende').textContent, '203 pages');
  assert.deepEqual(boutons.map((b) => b.getAttribute('aria-pressed')), ['false', 'false', 'true']);
}));

test('la démonstration avec : la couverture porte le même nom des deux côtés, à l’aller comme au retour', () => visiter(async ({ document, un, suivre, revenir }) => {
  const passage = installerUnFauxPassage(document);
  for (const [bouger, adresse] of [[suivre, '#/carnet/12'], [revenir, '#/']]) {
    await bouger(adresse);
    assert.deepEqual(passage.noms(), ['couverture']);
    await passage.dernier.capturer();
    assert.deepEqual([passage.dernier.avant, passage.dernier.apres], [['couverture'], ['couverture']], adresse);
    await passage.dernier.finir();
    await souffler();
    assert.deepEqual(passage.noms(), []);
  }
  assert.ok(un('.etagere'));
}));

test('la démonstration, animations arrêtées : tout est immédiat', () => visiter(async ({ document, un, suivre, declencher, places }) => {
  const passage = installerUnFauxPassage(document);
  await declencher(un('#mouvement'), 'click');
  assert.deepEqual([un('#mouvement').getAttribute('aria-pressed'), document.documentElement.getAttribute('data-mouvement')], ['true', 'non']);
  await declencher(document.querySelectorAll('.tris button')[1], 'click');
  await suivre('#/aide');
  assert.deepEqual([un('h1').textContent, passage.passages.length, places.animations.length], ['Ce qu’il faut regarder', 0, 0]);
}));
