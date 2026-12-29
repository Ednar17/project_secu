// Essais de complexité : on compte des opérations, on ne chronomètre pas (un ordinateur chargé ne fait pas rougir un essai).
// Chacun double la taille de l'entrée et vérifie que le travail double aussi, au lieu de quadrupler.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { bornesDesAnnees } from '../site/adresses.js';
import { classer } from '../site/notes.js';
import { faceAFace } from '../site/voisines.js';

/** Combien d'éléments de tableaux ont été parcourus ou recopiés par un itérateur (« ... », for…of) pendant `faire`. */
function elementsParcourus(faire) {
  const origine = Array.prototype[Symbol.iterator];
  let nombre = 0;
  // eslint-disable-next-line no-extend-native
  Array.prototype[Symbol.iterator] = function* compter() {
    for (let i = 0; i < this.length; i += 1) {
      nombre += 1;
      yield this[i];
    }
  };
  try {
    faire();
  } finally {
    Array.prototype[Symbol.iterator] = origine;
  }
  return nombre;
}

const critique = (i) => ({ id: `c-${i}`, oeuvre: 'une', auteur: `compte-${i}`, note: (i % 10) + 1, texte: 'x', pour: null,
  contre: null, date: '2026-01-01T00:00:00Z', criteres: { recit: null, jeu: null, image: null, son: null }, divulgache: false });

test('classer : k critiques d’une même œuvre coûtent k, pas k au carré', () => {
  const oeuvre = { id: 'une', titre: 'Une' };
  const cout = (k) => elementsParcourus(() => classer([oeuvre], Array.from({ length: k }, (_, i) => critique(i))));
  const [petit, grand] = [cout(500), cout(1000)];
  assert.ok(grand < 2.5 * petit, `${petit} éléments parcourus, puis ${grand}`);
});

test('faceAFace s’arrête dès que les paires demandées sont trouvées', () => {
  // Chaque lecture des auteurs d'une œuvre est un passage dans le calcul des voisines.
  const cout = (n) => {
    let lectures = 0;
    const classement = Array.from({ length: n }, (_, i) => ({ resume: { nombre: 3 }, oeuvre: { id: `o-${i}`, type: 'film',
      annee: 1950, genres: ['drame'], pays: [], get auteurs() { lectures += 1; return []; } } }));
    assert.equal(faceAFace(classement, 4).length, 4);
    return lectures;
  };
  const [petit, grand] = [cout(50), cout(100)];
  assert.ok(grand <= 2.2 * petit, `${petit} lectures, puis ${grand}`);
});

test('les bornes des années se lisent en un passage, même sur des centaines de milliers d’œuvres', () => {
  const oeuvres = Array.from({ length: 300_000 }, (_, i) => ({ annee: 1900 + (i % 100), anneeFin: i === 7 ? 2024 : null }));
  assert.deepEqual(bornesDesAnnees(oeuvres), [1900, 2024]);
  assert.deepEqual(bornesDesAnnees([]), [null, null]);
});
