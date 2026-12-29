// L'ouverture : le choix de la dernière visite est remis avant la première image, et rien d'autre n'entre dans la page.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

import { garderLeReglage } from '../../mouvements/reglages.js';

const SCRIPT = readFileSync(new URL('../../mouvements/ouverture.js', import.meta.url), 'utf8');

/** Joue le script comme le ferait une page. Rend les attributs de <html>. */
function ouvrir(garde, { cle = 'site-', depart = { 'data-theme': 'sombre' } } = {}) {
  const attributs = { ...depart };
  const page = { setAttribute: (nom, valeur) => {
    attributs[nom] = valeur;
  } };
  const memoire = { getItem: (nom) => {
    if (garde === null) {
      throw new Error('pas de mémoire');
    }
    return garde[nom] ?? null;
  } };
  new Function('document', 'localStorage', SCRIPT)({ documentElement: page, currentScript: { getAttribute: () => cle } }, memoire);
  return attributs;
}

test('le choix gardé est posé, sous le nom du site seulement', () => {
  assert.deepEqual(ouvrir({ 'site-theme': 'clair', 'site-mouvement': 'non' }), { 'data-theme': 'clair', 'data-mouvement': 'non' });
  assert.deepEqual(ouvrir({ 'autre-theme': 'clair' }), { 'data-theme': 'sombre' });
});

test('les mots d’avant décembre 2026 sont traduits', () => {
  for (const [ancien, nouveau] of [['light', 'clair'], ['dark', 'sombre']]) {
    assert.equal(ouvrir({ 'site-theme': ancien }, { depart: {} })['data-theme'], nouveau);
  }
  assert.equal(ouvrir({ 'site-mouvement': 'arrete' })['data-mouvement'], 'non');
});

test('un mot inconnu, un mot de l’autre réglage, une mémoire fermée : la page reste comme elle est écrite', () => {
  for (const garde of [{ 'site-theme': '"><b>' }, { 'site-theme': 'non' }, { 'site-theme': 'constructor' }, {}, null]) {
    assert.deepEqual(ouvrir(garde), { 'data-theme': 'sombre' });
  }
});

test('garderLeReglage : écrit sous le même nom, et se passe de mémoire', () => {
  const vraie = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
  const garde = {};
  try {
    globalThis.localStorage = { setItem: (nom, valeur) => {
      garde[nom] = valeur;
    } };
    garderLeReglage('site-', 'theme', 'clair');
    assert.equal(ouvrir(garde)['data-theme'], 'clair');
    globalThis.localStorage = { setItem: () => {
      throw new Error('pleine');
    } };
    garderLeReglage('site-', 'theme', 'sombre');
  } finally {
    delete globalThis.localStorage;
    if (vraie) {
      Object.defineProperty(globalThis, 'localStorage', vraie);
    }
  }
});
