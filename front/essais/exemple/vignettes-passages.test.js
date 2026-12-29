// Les vignettes des passages, manipulées sur la vraie page. Cet essai cherche `exemple/`, que la version figée n'emporte pas : il est ici.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';

import { installerDesPlaces, installerUnFauxPassage } from '../../outils/faux-passage.js';
import { ouvrirPage, souffler } from '../../outils/ouvrir.js';
import { RACINE } from '../../outils/terrain.js';

const patienter = (ms) => new Promise((resoudre) => {
  setTimeout(resoudre, ms);
});
const jusqua = async (vrai) => {
  for (let tour = 0; tour < 300 && !vrai(); tour += 1) {
    await patienter(10);
  }
};

/** La vraie page des mouvements ; `film: false` imite un navigateur sans transition de vue. */
async function ouvrir(action, { film = true } = {}) {
  // La page demande au navigateur ce qu'il sait faire ; celui-ci ne sait rien.
  globalThis.CSS = { supports: () => false };
  const page = await ouvrirPage(path.join(RACINE, 'exemple'), { fichier: 'mouvements.html', avecEcran: true, styles: true });
  const places = installerDesPlaces(page.Element, page.window);
  page.Element.prototype.getAnimations = () => [];
  page.document.visibilityState = 'visible';
  const passage = film ? installerUnFauxPassage(page.document) : null;
  try {
    const cliquer = (cible) => page.declencher(typeof cible === 'string' ? page.document.querySelector(cible) : cible, 'click');
    const boutonDit = (scene, texte) => page.document.querySelectorAll(`${scene} button`).find((b) => b.textContent === texte);
    await action({ ...page, passage, places, cliquer, boutonDit });
    assert.deepEqual(page.erreurs, []);
  } finally {
    page.fermer();
    delete globalThis.CSS;
  }
}

test('la vignette du voyage : l’image et le titre portent leur nom des deux côtés, le sens s’inverse au retour, le focus suit', () => ouvrir(async ({ document, passage, cliquer, boutonDit }) => {
  const racine = document.documentElement;
  await cliquer('[data-lieu="dunes"]');
  await passage.dernier.capturer();
  const noms = ['paysage', 'voyage-titre', 'vue'];
  assert.deepEqual([passage.dernier.avant.sort(), passage.dernier.apres.sort(), racine.getAttribute('data-sens')], [noms, noms, 'avancer vue']);
  assert.equal(document.activeElement.textContent, 'Les dunes');
  await cliquer(boutonDit('.scene-voyage', 'Revenir aux cartes'));
  await passage.dernier.capturer();
  assert.deepEqual([passage.dernier.apres.sort(), racine.getAttribute('data-sens')], [noms, 'revenir vue']);
  assert.equal(document.activeElement.getAttribute('data-lieu'), 'dunes');
}));

test('la vignette du voyage sans transition de vue : la même fiche, l’image voyage par les mesures', () => ouvrir(async ({ document, Element, places, cliquer }) => {
  Element.prototype.getBoundingClientRect = () => ({ left: 0, top: 0, width: 100, height: 100, right: 100, bottom: 100 });
  await cliquer('[data-lieu="baie"]');
  await souffler();
  assert.equal(document.querySelector('.voyage-fiche h4').textContent, 'La baie');
  assert.ok(places.animations.some(({ images }) => 'scale' in images[0]));
}, { film: false }));

test('la vignette du sens : on avance, on revient, et le bout ne fait rien sans perdre le focus', () => ouvrir(async ({ document, passage, cliquer, boutonDit }) => {
  const [precedent, suivant] = ['Précédent', 'Suivant'].map((texte) => boutonDit('.scene-sens-du-passage', texte));
  await cliquer(precedent);
  assert.deepEqual([passage.passages.length, precedent.getAttribute('aria-disabled')], [0, 'true']);
  for (const [cible, sens, numero] of [[suivant, 'avancer vue', '2'], [precedent, 'revenir vue', '1']]) {
    await cliquer(cible);
    await passage.dernier.capturer();
    assert.deepEqual([document.documentElement.getAttribute('data-sens'), document.querySelector('.sens-numero').textContent], [sens, numero]);
  }
}));

test('la vignette de la liste : ajouter, ranger, filtrer, retirer ; le compte est toujours juste', () => ouvrir(async ({ document, cliquer, boutonDit }) => {
  const noms = () => document.querySelectorAll('.fruit').filter((li) => li.closest('[data-partants]') === null).map((li) => li.textContent.slice(0, -1));
  const dire = (texte) => cliquer(boutonDit('.scene-liste-vivante', texte));
  await dire('Ajouter');
  assert.equal(noms()[0], 'Raisin');
  await dire('Ranger');
  assert.deepEqual(noms(), ['Abricot', 'Datte', 'Figue', 'Grenade', 'Pêche', 'Raisin']);
  await dire('Noms courts');
  assert.deepEqual(noms(), ['Datte', 'Figue', 'Pêche', 'Raisin']);
  await cliquer('.fruit button');
  assert.deepEqual([noms().length, document.querySelector('.fruits-compte').textContent], [3, 'Fruits dans le panier : 3']);
}));

test('la vignette du message : caché, montré, rappelé en pleine sortie, puis vraiment parti', () => ouvrir(async ({ document, Element, cliquer, boutonDit }) => {
  const { animate } = Element.prototype;
  Element.prototype.animate = function animer(...details) {
    return Object.assign(animate.apply(this, details), { reverse() {} });
  };
  const message = document.querySelector('.message');
  const dire = (texte) => cliquer(boutonDit('.scene-entre-et-sort', texte));
  assert.equal(message.hasAttribute('hidden'), true);
  await dire('Montrer');
  await dire('Cacher');
  assert.equal(message.hasAttribute('hidden'), false, 'il salue');
  await dire('Montrer');
  await patienter(200);
  assert.equal(message.hasAttribute('hidden'), false, 'il est resté');
  await dire('Cacher');
  await jusqua(() => message.hasAttribute('hidden'));
  assert.equal(message.hasAttribute('hidden'), true);
}));
