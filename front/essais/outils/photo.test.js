// La photo d'une page (essais/navigateur/photo.js) : ce qu'elle voit, ce qu'elle ne regarde pas, et comment elle attend.
import { afterEach, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

import { creerFauxDom } from '../../outils/faux-dom.js';
import { enLignes, photographier } from '../navigateur/photo.js';

let retirer;
beforeEach(() => {
  retirer = creerFauxDom().installer();
  globalThis.location = { hash: '' };
});
afterEach(() => {
  retirer();
  delete globalThis.location;
});

function page(...enfants) {
  document.body.replaceChildren(...enfants);
}
function creer(nom, attributs = {}, ...enfants) {
  const noeud = document.createElement(nom);
  for (const [cle, valeur] of Object.entries(attributs)) {
    noeud.setAttribute(cle, valeur);
  }
  noeud.append(...enfants);
  return noeud;
}
const VITE = { pause: 1 };
const prendre = async () => (await photographier([['ici', () => {}]], VITE)).ici;

test('deux pages qui montrent la même chose ont la même photo', async () => {
  page(creer('p', { class: 'a', id: 'x' }, 'Bonjour ', 'Ada'));
  const avant = await prendre();
  page(document.createComment('un repère'), creer('p', { id: 'x', class: 'a' }, 'Bonjour Ada', ''));
  assert.equal(await prendre(), avant, 'ni l’ordre des attributs, ni la coupe des textes, ni les commentaires ne comptent');
});

test('un texte, un attribut, un champ rempli, un titre, un dessin ou un focus différent se voit', async () => {
  const champ = creer('input', { type: 'text' });
  const toile = Object.assign(creer('canvas'), { toDataURL: () => 'data:,un' });
  page(creer('p', { class: 'a' }, 'Bonjour'), champ, toile);
  const photos = [await prendre()];
  for (const changer of [
    () => { document.querySelector('p').textContent = 'Bonsoir'; },
    () => document.querySelector('p').setAttribute('class', 'b'),
    () => { champ.value = 'saisi'; },
    () => { document.title = 'Une autre page'; },
    () => { toile.toDataURL = () => 'data:,deux'; },
    () => champ.focus(),
  ]) {
    changer();
    photos.push(await prendre());
  }
  assert.equal(new Set(photos).size, photos.length);
});

test('quand deux photos diffèrent, les lignes disent où', () => {
  page(creer('section', { id: 'une' }, creer('p', { class: 'a' }, 'Calculé en ', '11 s', creer('b', {}, '!'))));
  assert.deepEqual(enLignes(document.body), ['<body ICI>', 'body/<section id="une">', 'body/une/<p class="a">', 'body/une/p/ Calculé en 11 s',
    'body/une/p/<b>', 'body/une/p/b/ !']);
});

test('elle passe d’une ancre à l’autre, attend que la page soit calme, et dit si elle ne l’est jamais', async () => {
  page(creer('p', {}, 'chargement'));
  setTimeout(() => page(creer('p', {}, 'arrivé')), 8);
  const { '#/un': lue } = await photographier(['#/un'], { pause: 4 });
  assert.equal(location.hash, '#/un');
  page(creer('p', {}, 'arrivé'));
  assert.equal(await prendre(), lue, 'elle n’a pas pris le « chargement »');

  let tours = 0;
  Object.defineProperty(document, 'title', { configurable: true, get: () => `${tours += 1}` });
  assert.match(await prendre(), / \(bouge encore\)$/);
});

test('tout sauf la dernière ligne se colle dans une console : aucune importation, un seul export, à la fin', () => {
  const lignes = readFileSync(new URL('../navigateur/photo.js', import.meta.url), 'utf8').trimEnd().split('\n');
  assert.match(lignes.pop(), /^export \{ [\w, ]+ \};$/);
  assert.doesNotMatch(lignes.join('\n'), /^(?:import|export)\b/m);
});
