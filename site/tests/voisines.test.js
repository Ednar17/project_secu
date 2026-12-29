// Essais des œuvres voisines (site/voisines.js) : des points communs vrais, dits, et pesés par leur rareté.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { CATALOGUE } from '../site/catalogue.js';
import { faceAFace, voisines } from '../site/voisines.js';

const o = (id, changes = {}) => ({ id, type: 'film', annee: 1900, anneeFin: null, genres: [], pays: [], auteurs: [], ...changes });
const ids = (resultat) => resultat.map((v) => v.oeuvre.id);

test('la même signature d’abord, puis un genre rare avant un genre courant', () => {
  const depart = o('depart', { genres: ['drame', 'western'], auteurs: ['Ada'], annee: 1950 });
  const oeuvres = [
    depart,
    o('courant', { genres: ['drame'], annee: 1910 }),
    o('courant-2', { genres: ['drame'], annee: 1920 }),
    o('courant-3', { genres: ['drame'], annee: 1930 }),
    o('rare', { genres: ['western'], annee: 1970 }),
    o('signature', { genres: ['comédie'], auteurs: ['Ada'], annee: 1980 }),
    o('sans-rapport', { genres: ['comédie'], annee: 1990 }),
  ];
  assert.deepEqual(ids(voisines(depart, oeuvres, 10)), ['signature', 'rare', 'courant', 'courant-2', 'courant-3']);
  assert.deepEqual(voisines(depart, oeuvres, 10)[0].communs, ['Ada']);
  assert.deepEqual(ids(voisines(depart, oeuvres, 2)), ['signature', 'rare']);
});

test('un pays et une époque départagent, mais ne suffisent pas à faire une voisine', () => {
  const depart = o('depart', { genres: ['drame'], pays: ['Japon'], annee: 1953 });
  const oeuvres = [
    depart,
    o('drame', { genres: ['drame'], annee: 1990 }),
    o('drame-japonais', { genres: ['drame'], pays: ['Japon'], annee: 1959 }),
    o('compatriote', { genres: ['comédie'], pays: ['Japon'], annee: 1953 }),
    o('ailleurs', { genres: ['comédie'], annee: 1980 }),
  ];
  assert.deepEqual(ids(voisines(depart, oeuvres, 10)), ['drame-japonais', 'drame']);
  assert.deepEqual(new Set(voisines(depart, oeuvres, 10)[0].communs), new Set(['drame', 'Japon', 'années 1950']));
});

test('à égalité, l’ordre reçu est gardé : les mieux notées d’abord si la page les donne ainsi', () => {
  const depart = o('depart', { genres: ['drame'] });
  const autres = ['c', 'a', 'b'].map((id) => o(id, { genres: ['drame'], annee: 1950 }));
  const loin = o('loin', { genres: ['comédie'] });
  assert.deepEqual(ids(voisines(depart, [...autres, depart, loin], 10)), ['c', 'a', 'b']);
});

test('une « comédie dramatique » est aussi une comédie', () => {
  const depart = o('depart', { genres: ['comédie dramatique'] });
  const oeuvres = [depart, o('comedie', { genres: ['comédie'], annee: 1950 }), o('drame', { genres: ['drame'], annee: 1960 })];
  assert.deepEqual(voisines(depart, oeuvres, 10), [{ oeuvre: oeuvres[1], communs: ['comédie'] }]);
  // Deux comédies dramatiques : le point commun se dit, et se compte, une fois.
  const jumelle = o('jumelle', { genres: ['comédie dramatique'], annee: 1950 });
  assert.deepEqual(voisines(depart, [depart, jumelle], 10)[0].communs, ['comédie dramatique']);
});

test('des face-à-face à essayer : des voisines, toutes deux notées, chacune une seule fois', () => {
  const note = (oeuvre, nombre) => ({ oeuvre, resume: { nombre } });
  const [a, b, c, d, e] = ['a', 'b', 'c', 'd', 'e'].map((id) => o(id, { genres: ['drame'] }));
  const seule = o('seule', { genres: ['western'] });
  // b n'a pas de critique, et rien ne ressemble à « seule ».
  const paires = faceAFace([note(seule, 9), note(a, 3), note(b, 0), note(c, 2), note(d, 1), note(e, 1)], 5);
  assert.deepEqual(paires.map((p) => [p.a.id, p.b.id]), [['a', 'c'], ['d', 'e']]);
  assert.deepEqual(paires[0].communs, ['drame', 'années 1900']);
  assert.equal(faceAFace([note(a, 3), note(c, 2), note(d, 1), note(e, 1)], 1).length, 1);
  assert.deepEqual(faceAFace([], 3), []);
});

test('sur tout le catalogue : des voisines pour chacune, jamais elle-même, et des points communs vrais des deux côtés', () => {
  const vraie = (oeuvre, point) => oeuvre.auteurs.includes(point) || oeuvre.pays.includes(point)
    || oeuvre.genres.some((g) => g === point || g.split(' ')[0] === point)
    || point === `années ${Math.floor(oeuvre.annee / 10) * 10}`;
  for (const oeuvre of CATALOGUE) {
    const trouvees = voisines(oeuvre, CATALOGUE, 6);
    assert.ok(trouvees.length >= 2 && trouvees.length <= 6, `${oeuvre.id} : ${trouvees.length}`);
    assert.ok(!ids(trouvees).includes(oeuvre.id), oeuvre.id);
    assert.equal(new Set(ids(trouvees)).size, trouvees.length, oeuvre.id);
    for (const v of trouvees) {
      assert.ok(v.communs.length >= 1 && v.communs.length <= 3, `${oeuvre.id} et ${v.oeuvre.id}`);
      for (const point of v.communs) {
        assert.ok(vraie(oeuvre, point) && vraie(v.oeuvre, point), `${oeuvre.id} et ${v.oeuvre.id} : ${point}`);
      }
    }
  }
  // Deux parentés que tout le monde donnerait.
  const premiere = (id) => voisines(CATALOGUE.find((x) => x.id === id), CATALOGUE, 1)[0].oeuvre.id;
  assert.equal(premiere('rashomon'), 'sept-samourais');
  assert.equal(premiere('bataille-d-alger'), 'chronique-des-annees-de-braise');
});
