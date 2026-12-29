// Essais des compteurs (site/compteurs.js) : tout ce que la note demande, jour par jour, sans relire une critique.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  additionner, compter, compteurVide, dixCompteurs, jourDe, parJour, totaux,
} from '../site/compteurs.js';
import { CRITERES } from '../site/regles.js';
import { aPrioriDuSite, resumer, resumerLesJours } from '../site/notes.js';

const RIEN = { scenario: null, interpretation: null, imageSon: null, rythme: null };
const critique = (auteur, note, date, criteres = {}) => ({ oeuvre: 'a', auteur, note, date, criteres: { ...RIEN, ...criteres } });

test('dixCompteurs et totaux : dix nombres disent le nombre et la somme des notes', () => {
  assert.deepEqual(dixCompteurs([1, 1, 10, 5]), [2, 0, 0, 0, 1, 0, 0, 0, 0, 1]);
  assert.deepEqual(totaux(dixCompteurs([1, 1, 10, 5])), { nombre: 4, somme: 17 });
  assert.deepEqual(totaux(dixCompteurs([])), { nombre: 0, somme: 0 });
  assert.throws(() => dixCompteurs('8'), TypeError);
  for (const mauvaise of [[0], [11], [5.5], ['5'], [NaN], [null]]) {
    assert.throws(() => dixCompteurs(mauvaise), RangeError, JSON.stringify(mauvaise));
  }
  // Une liste de notes n'est pas une répartition : la confondre se voit tout de suite.
  for (const faux of [[8, 9], Array(9).fill(0), [0, 0, 0, 0, 0, 0, 0, 0, 0, -1], [0, 0, 0, 0, 0, 0, 0, 0, 0, 0.5], null]) {
    assert.throws(() => totaux(faux), RangeError, JSON.stringify(faux));
  }
});

test('compter : une critique ajoute sa note et ses seuls critères notés ; la retirer rend le compteur d’avant', () => {
  const c = compter(compteurVide(), critique('u1', 9, undefined, { scenario: 7, rythme: 10 }));
  assert.deepEqual(c.notes, dixCompteurs([9]));
  assert.deepEqual(c.criteres.scenario, { nombre: 1, somme: 7 });
  assert.deepEqual(c.criteres.interpretation, { nombre: 0, somme: 0 });
  assert.deepEqual(compter(c, critique('u1', 9, undefined, { scenario: 7, rythme: 10 }), -1), compteurVide());
  // On ne retire pas ce qui n'y est pas : le compteur serait faux sans que rien le dise.
  assert.throws(() => compter(compteurVide(), critique('u1', 9), -1), RangeError);
  assert.throws(() => compter(compter(compteurVide(), critique('u1', 9)), critique('u1', 9, undefined, { rythme: 3 }), -1),
    RangeError);
  assert.throws(() => compter(compteurVide(), critique('u1', 11)), RangeError);
  assert.throws(() => compter(compteurVide(), critique('u1', 9, undefined, { rythme: 0 })), RangeError);
});

test('jourDe : le jour de la dernière version, en temps universel ; null sans date', () => {
  assert.equal(jourDe({ date: '1970-01-02T00:00:00Z' }), 1);
  assert.equal(jourDe({ date: '1970-01-02T23:59:59Z', modifieeLe: null }), 1);
  assert.equal(jourDe({ date: '1970-01-02T00:00:00Z', modifieeLe: '1970-01-05T12:00:00Z' }), 4);
  assert.equal(jourDe({ date: 'hier' }), null);
  assert.equal(jourDe({}), null);
});

test('parJour : un compteur par jour, dans l’ordre ; leur somme est le compteur de toutes les critiques', () => {
  const critiques = [
    critique('u1', 9, '2026-12-03T10:00:00Z', { scenario: 8 }), critique('u2', 4, '2026-12-01T10:00:00Z'),
    critique('u3', 7, '2026-12-03T23:00:00Z', { scenario: 6 }), critique('u4', 5),
  ];
  const jours = parJour(critiques);
  assert.deepEqual(jours.map((j) => j.jour === null ? null : j.jour - jours[1].jour), [null, 0, 2]);
  assert.deepEqual(jours.map((j) => j.notes), [dixCompteurs([5]), dixCompteurs([4]), dixCompteurs([7, 9])]);
  const tout = additionner(jours);
  assert.deepEqual(tout.notes, dixCompteurs([9, 4, 7, 5]));
  assert.deepEqual(tout.criteres.scenario, { nombre: 2, somme: 14 });
  assert.deepEqual(additionner([]), compteurVide());
});

test('un serveur qui tient les compteurs au fil de l’eau donne les mêmes chiffres qu’un recompte complet', () => {
  // Deux mille opérations tirées au hasard (graine fixe) : écrire, modifier, supprimer. Le « serveur » ne garde que ses
  // compteurs par jour et corrige celui qui change ; la page, elle, relit tout.
  let graine = 20261222;
  const hasard = (n) => {
    graine = (graine * 48271) % 2147483647;
    return graine % n;
  };
  const vivantes = new Map();
  const jours = new Map();
  const changer = (c, sens) => {
    const jour = jourDe(c);
    if (!jours.has(jour)) {
      jours.set(jour, compteurVide());
    }
    compter(jours.get(jour), c, sens);
  };
  for (let i = 0; i < 2000; i += 1) {
    const auteur = `u${hasard(150)}`;
    const avant = vivantes.get(auteur);
    if (avant !== undefined) {
      changer(avant, -1);
      vivantes.delete(auteur);
    }
    if (hasard(4) !== 0) {
      const notes = Object.fromEntries(CRITERES.map(({ cle }) => [cle, hasard(3) === 0 ? null : 1 + hasard(10)]));
      const c = critique(auteur, 1 + hasard(10), new Date(Date.UTC(2026, 0, 1 + hasard(200))).toISOString(), notes);
      vivantes.set(auteur, c);
      changer(c, 1);
    }
  }
  const toutes = [...vivantes.values()];
  assert.ok(toutes.length > 80, String(toutes.length));
  const site = aPrioriDuSite(toutes);
  const tenus = [...jours].sort((a, b) => a[0] - b[0]).map(([jour, c]) => ({ jour, ...c }));
  assert.deepEqual(resumerLesJours(tenus, site), resumer(toutes, site));
});
