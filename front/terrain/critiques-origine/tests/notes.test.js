// Essais du calcul des notes (site/notes.js) : node --test tests/
import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  CRITERES, LONGUEUR_MAX, LONGUEUR_MIN, NOTE_NEUTRE, POIDS_A_PRIORI, classer, dedoublonner, distribution,
  entierDepuisSaisie, fiabilite, formaterNote, mediane, moyenne, moyenneGenerale, moyennePonderee, resumeCriteres,
  resumer,
} from '../site/notes.js';

// Les règles d'une critique (estNote, longueur, normaliserTexte, validerCritique) sont essayées dans
// tests/regles.test.js, avec leur module.

function critique(oeuvre, auteur, note, date = '2026-12-01T10:00:00Z', criteres = {}) {
  return {
    oeuvre, auteur, note, date,
    criteres: { scenario: null, interpretation: null, imageSon: null, rythme: null, ...criteres },
  };
}

test('les constantes de l’échelle', () => {
  assert.equal(NOTE_NEUTRE, 5.5);
  assert.equal(POIDS_A_PRIORI, 5);
  assert.equal(LONGUEUR_MIN, 200);
  assert.equal(LONGUEUR_MAX, 5000);
  assert.deepEqual(CRITERES.map((c) => c.cle), ['scenario', 'interpretation', 'imageSon', 'rythme']);
});

test('entierDepuisSaisie : des chiffres seulement', () => {
  assert.equal(entierDepuisSaisie('7'), 7);
  assert.equal(entierDepuisSaisie('10'), 10);
  assert.equal(entierDepuisSaisie('0'), 0);
  for (const s of ['', ' 7', '7 ', '07', '7.0', '7,0', '1e1', '-1', '+1', '0x7', '٧', 'sept']) {
    assert.ok(Number.isNaN(entierDepuisSaisie(s)), JSON.stringify(s));
  }
  assert.ok(Number.isNaN(entierDepuisSaisie(7)));
  assert.ok(Number.isNaN(entierDepuisSaisie(null)));
});

test('zéro critique : rien à moyenner', () => {
  assert.equal(moyenne([]), null);
  assert.equal(mediane([]), null);
  assert.equal(moyennePonderee([], 6), null);
  assert.deepEqual(distribution([]), [0, 0, 0, 0, 0, 0, 0, 0, 0, 0]);
  assert.equal(moyenneGenerale([]), NOTE_NEUTRE);
  const r = resumer([]);
  assert.equal(r.nombre, 0);
  assert.equal(r.moyenne, null);
  assert.equal(r.mediane, null);
  assert.equal(r.ponderee, null);
  assert.deepEqual(r.distribution, [0, 0, 0, 0, 0, 0, 0, 0, 0, 0]);
  assert.equal(r.fiabilite.code, 'aucune');
  for (const { cle } of CRITERES) {
    assert.deepEqual(r.criteres[cle], { moyenne: null, nombre: 0 });
  }
});

test('une seule critique : la note pondérée reste près de l’a priori', () => {
  const r = resumer([critique('a', 'u1', 10)], { aPriori: 6 });
  assert.equal(r.nombre, 1);
  assert.equal(r.moyenne, 10);
  assert.equal(r.mediane, 10);
  // (5 × 6 + 10) / (5 + 1)
  assert.equal(r.ponderee, 40 / 6);
  assert.ok(r.ponderee > 6 && r.ponderee < 10);
  assert.equal(r.fiabilite.code, 'provisoire');
  assert.deepEqual(r.distribution, [0, 0, 0, 0, 0, 0, 0, 0, 0, 1]);
});

test('moyenne, médiane et répartition', () => {
  assert.equal(moyenne([1, 10]), 5.5);
  assert.equal(mediane([3, 1, 2]), 2);
  assert.equal(mediane([1, 2, 3, 4]), 2.5);
  assert.deepEqual(distribution([1, 1, 10, 5]), [2, 0, 0, 0, 1, 0, 0, 0, 0, 1]);
  // La médiane ne se laisse pas emporter par une minorité de notes extrêmes ; la moyenne, si.
  const notes = [8, 8, 9, 9, 1, 1, 1];
  assert.equal(mediane(notes), 8);
  assert.ok(moyenne(notes) < 5.5);
});

test('les notes hors de l’échelle sont refusées par les calculs', () => {
  for (const mauvaise of [[0], [11], [5.5], ['5'], [NaN], [null]]) {
    assert.throws(() => moyenne(mauvaise), RangeError);
    assert.throws(() => mediane(mauvaise), RangeError);
    assert.throws(() => distribution(mauvaise), RangeError);
    assert.throws(() => moyennePonderee(mauvaise, 6), RangeError);
  }
  assert.throws(() => moyenne('8'), TypeError);
  assert.throws(() => moyennePonderee([5], 0), RangeError);
  assert.throws(() => moyennePonderee([5], 6, -1), RangeError);
  assert.throws(() => moyennePonderee([5], NaN), RangeError);
});

test('moyennePonderee : rejoint la moyenne simple quand les critiques s’accumulent', () => {
  const beaucoup = Array(1000).fill(9);
  const p = moyennePonderee(beaucoup, 5);
  assert.ok(Math.abs(p - 9) < 0.03);
  assert.equal(moyennePonderee([7, 9], 5, 0), 8);
});

test('robuste au bourrage : une seule note à 10 ne passe pas devant vingt bonnes notes', () => {
  const oeuvres = [
    { id: 'seule', titre: 'Une seule note' },
    { id: 'reconnue', titre: 'Vingt bonnes critiques' },
    { id: 'tiede', titre: 'Vingt critiques tièdes' },
  ];
  const critiques = [critique('seule', 'u0', 10)];
  for (let i = 0; i < 20; i += 1) {
    critiques.push(critique('reconnue', `u${i + 1}`, i % 2 === 0 ? 8 : 9));
    critiques.push(critique('tiede', `u${i + 1}`, i % 2 === 0 ? 4 : 5));
  }
  // La moyenne simple mettrait la note unique en tête (10 contre 8,5).
  const parMoyenne = [...oeuvres].sort((a, b) => moyenne(critiques.filter((c) => c.oeuvre === b.id).map((c) => c.note))
    - moyenne(critiques.filter((c) => c.oeuvre === a.id).map((c) => c.note)));
  assert.equal(parMoyenne[0].id, 'seule');
  // La note pondérée la tire vers la moyenne du site (270 / 41, environ 6,6) : environ 7,2 contre 8,1.
  const classement = classer(oeuvres, critiques);
  assert.deepEqual(classement.map((x) => x.oeuvre.id), ['reconnue', 'seule', 'tiede']);
  assert.equal(classement[0].resume.fiabilite.code, 'solide');
  assert.equal(classement[1].resume.fiabilite.code, 'provisoire');
  assert.equal(formaterNote(classement[0].resume.ponderee), '8,1');
  assert.equal(formaterNote(classement[1].resume.ponderee), '7,2');
});

test('dedoublonner : une critique par compte et par œuvre, la plus récente', () => {
  const ancienne = critique('a', 'u1', 3, '2026-01-01T00:00:00Z');
  const recente = critique('a', 'u1', 9, '2026-06-01T00:00:00Z');
  const autre = critique('a', 'u2', 5);
  assert.deepEqual(dedoublonner([ancienne, autre, recente]), [autre, recente]);
  assert.deepEqual(dedoublonner([recente, autre, ancienne]), [recente, autre]);
  // À date égale, la dernière reçue l'emporte.
  const bis = critique('a', 'u1', 4, ancienne.date);
  assert.deepEqual(dedoublonner([ancienne, bis]), [bis]);
  // La même personne peut critiquer deux œuvres.
  assert.equal(dedoublonner([critique('a', 'u1', 5), critique('b', 'u1', 5)]).length, 2);
  // Le résumé ne compte qu'une fois un compte qui a écrit deux fois.
  assert.equal(resumer([ancienne, recente]).nombre, 1);
  assert.equal(resumer([ancienne, recente]).moyenne, 9);
});

test('resumeCriteres : « pas d’avis » ne compte pas', () => {
  const r = resumeCriteres([
    critique('a', 'u1', 8, undefined, { scenario: 9, rythme: 4 }),
    critique('a', 'u2', 6, undefined, { scenario: 7 }),
    critique('a', 'u3', 7),
  ]);
  assert.deepEqual(r.scenario, { moyenne: 8, nombre: 2 });
  assert.deepEqual(r.rythme, { moyenne: 4, nombre: 1 });
  assert.deepEqual(r.interpretation, { moyenne: null, nombre: 0 });
});

test('fiabilite : les seuils', () => {
  assert.equal(fiabilite(0).code, 'aucune');
  assert.equal(fiabilite(1).code, 'provisoire');
  assert.equal(fiabilite(4).code, 'provisoire');
  assert.equal(fiabilite(5).code, 'a-confirmer');
  assert.equal(fiabilite(19).code, 'a-confirmer');
  assert.equal(fiabilite(20).code, 'solide');
  assert.throws(() => fiabilite(-1), RangeError);
  assert.throws(() => fiabilite(1.5), RangeError);
});

test('classer : les œuvres sans critique à la fin, puis l’ordre des titres', () => {
  const oeuvres = [
    { id: 'z', titre: 'Zèbre' },
    { id: 'e', titre: 'Été' },
    { id: 'b', titre: 'Bleu' },
    { id: 'n', titre: 'Notée' },
  ];
  const classement = classer(oeuvres, [critique('n', 'u1', 2)]);
  assert.deepEqual(classement.map((x) => x.oeuvre.id), ['n', 'b', 'e', 'z']);
  assert.equal(classement[1].resume.ponderee, null);
});

test('classer : à note pondérée égale, le plus de critiques passe devant', () => {
  const oeuvres = [{ id: 'une', titre: 'A' }, { id: 'deux', titre: 'B' }];
  // L'a priori vaut la moyenne générale (7) : 7 et [7, 7] donnent tous deux 7.
  const classement = classer(oeuvres, [critique('une', 'u1', 7), critique('deux', 'u2', 7), critique('deux', 'u3', 7)]);
  assert.deepEqual(classement.map((x) => x.oeuvre.id), ['deux', 'une']);
});

test('classer : l’a priori est la moyenne générale du site', () => {
  const oeuvres = [{ id: 'a', titre: 'A' }, { id: 'b', titre: 'B' }];
  const classement = classer(oeuvres, [critique('a', 'u1', 10), critique('b', 'u1', 4)]);
  const a = classement.find((x) => x.oeuvre.id === 'a');
  // m = 7 ; (5 × 7 + 10) / 6 = 7,5
  assert.equal(a.resume.ponderee, 7.5);
});

test('formaterNote : à la française, une décimale', () => {
  assert.equal(formaterNote(7.44), '7,4');
  assert.equal(formaterNote(7.45), '7,5');
  assert.equal(formaterNote(10), '10,0');
  assert.equal(formaterNote(40 / 6), '6,7');
  assert.equal(formaterNote(null), '—');
  assert.equal(formaterNote(undefined), '—');
  assert.equal(formaterNote(NaN), '—');
});
