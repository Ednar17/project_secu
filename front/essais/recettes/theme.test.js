// Le bouton de thème : sombre d'abord, le choix gardé, et une toile qui se repeint dans ses nouvelles couleurs.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';

import { creerPinceau } from '../../outils/faux-pinceau.js';
import { ouvrirPage } from '../../outils/ouvrir.js';
import { RACINE } from '../../outils/terrain.js';

/** Ouvre une page avec une mémoire qui tient dans l'objet `garde`, ou qui refuse tout. */
async function visiter([dossier, fichier], garde, action) {
  const avant = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
  const refuser = () => {
    throw new Error('refusé');
  };
  const memoire = garde === null ? { getItem: refuser, setItem: refuser }
    : { getItem: (nom) => garde[nom] ?? null, setItem: (nom, valeur) => {
      garde[nom] = valeur;
    } };
  Object.defineProperty(globalThis, 'localStorage', { value: memoire, configurable: true, writable: true });
  // transitions.html y range la place où l'on était ; le faux DOM n'en a pas.
  globalThis.history = { state: null, replaceState() {} };
  let page;
  try {
    page = await ouvrirPage(path.join(RACINE, dossier), { fichier, styles: true, avecEcran: true, creerPinceau });
    const bouton = page.document.getElementById('theme');
    await action({ ...page, bouton, theme: () => page.document.documentElement.getAttribute('data-theme'), basculer: () => page.declencher(bouton, 'click') });
    assert.deepEqual(page.erreurs, []);
  } finally {
    page?.fermer();
    delete globalThis.history;
    delete globalThis.localStorage;
    if (avant !== undefined) {
      Object.defineProperty(globalThis, 'localStorage', avant);
    }
  }
}

for (const page of [['exemple', 'index.html'], ['exemple', 'transitions.html'], ['exemple', 'carnet.html'], ['recettes', 'index.html']]) {
  test(`${page.join('/')} : sombre d’abord, le bouton passe en clair, et la visite suivante s’en souvient`, async () => {
    const garde = {};
    await visiter(page, garde, async ({ bouton, theme, basculer }) => {
      assert.deepEqual([theme(), bouton.textContent, garde], ['sombre', 'Passer en clair', {}], 'rien n’est gardé tant qu’on n’a rien choisi');
      await basculer();
      assert.deepEqual([theme(), bouton.textContent, garde], ['clair', 'Passer en sombre', { 'nervure-theme': 'clair' }]);
    });
    await visiter(page, garde, async ({ bouton, theme, basculer }) => {
      assert.deepEqual([theme(), bouton.textContent], ['clair', 'Passer en sombre']);
      await basculer();
      assert.deepEqual([theme(), garde], ['sombre', { 'nervure-theme': 'sombre' }]);
    });
    await visiter(page, null, async ({ theme, basculer }) => {
      await basculer();
      assert.equal(theme(), 'clair', 'sans mémoire, le choix vaut pour cette visite');
    });
  });
}

test('la page des recettes : le pendule se repeint dans les couleurs du nouveau thème, même en pause', () => visiter(['recettes', 'index.html'], {}, async ({ document, ecran, declencher, basculer }) => {
  const toile = document.getElementById('toile');
  const { ordres } = toile.releve;
  ecran.mesurer(toile, 600, 300);
  ecran.styler(document.documentElement, { '--accent': 'rgb(104, 200, 211)' });
  ecran.montrer(toile);
  ecran.passer(2);
  await declencher(document.getElementById('marche'), 'click');
  ecran.passer(2);
  assert.match(JSON.stringify(ordres), /104, 200, 211/);
  ordres.length = 0;
  ecran.styler(document.documentElement, { '--accent': 'rgb(11, 106, 117)' });
  await basculer();
  ecran.passer(1);
  assert.match(JSON.stringify(ordres), /11, 106, 117/);
  assert.doesNotMatch(JSON.stringify(ordres), /104, 200, 211/);
}));
