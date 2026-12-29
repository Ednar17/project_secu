// Essais des ensembles de l'index (serveur/ensembles.js) : chaque opération est comparée à la même sur un Set, petites et grandes
// tailles mêlées, et son coût reste sous sa borne.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { Calcul, enBits, tailleMax } from '../serveur/ensembles.js';

/** Un hasard qui rend toujours la même suite. */
function hasard(graine) {
  let x = graine;
  return (m) => (x = (x * 48271) % 2147483647) % m;
}

const N = 3200;
const liste = (ensemble, calcul) => Array.from(calcul.page([ensemble], 0, N));

test('réunir, croiser, retirer : les mêmes œuvres qu’avec des Set, quelles que soient les tailles', () => {
  const tirer = hasard(11);
  for (const [a, b] of [[5, 8], [5, 900], [900, 5], [900, 1200], [90, 95], [0, 7], [0, 900], [3200, 40], [100, 1]]) {
    for (let essai = 0; essai < 5; essai += 1) {
      const [sa, sb] = [a, b].map((taille) => new Set(Array.from({ length: taille }, () => tirer(N))));
      const c = new Calcul(N);
      const faire = (s) => (s.size > tailleMax(N) ? enBits(N, s) : c.deListe(Uint32Array.from([...s, ...[...s].slice(0, 2)])));
      const attendu = (f) => f.sort((x, y) => x - y);
      assert.deepEqual(liste(c.et(faire(sa), faire(sb)), c), attendu([...sa].filter((x) => sb.has(x))), `et ${a} ${b}`);
      assert.deepEqual(liste(c.ou(faire(sa), faire(sb)), c), attendu([...new Set([...sa, ...sb])]), `ou ${a} ${b}`);
      assert.deepEqual(liste(c.sauf(faire(sa), faire(sb)), c), attendu([...sa].filter((x) => !sb.has(x))), `sauf ${a} ${b}`);
      assert.equal(c.ou(faire(sa), faire(sb)).nombre, new Set([...sa, ...sb]).size);
    }
  }
});

test('un ensemble de l’index ne change jamais, quoi qu’on en fasse', () => {
  const c = new Calcul(N);
  const fixe = enBits(N, Array.from({ length: 1000 }, (_, i) => 3 * i));
  const avant = fixe.bits.slice();
  c.et(fixe, enBits(N, [1, 2, 3]));
  c.ou(fixe, c.deListe(Uint32Array.of(1, 2)));
  c.sauf(fixe, c.deListe(Uint32Array.of(0, 3)));
  c.page([fixe], 0, 10);
  assert.deepEqual(fixe.bits, avant);
  assert.equal(fixe.nombre, 1000);
});

test('null veut dire « toutes les œuvres » : croiser avec tout ne change rien et ne coûte rien', () => {
  const c = new Calcul(N);
  const e = c.deListe(Uint32Array.of(4, 9));
  const avant = c.pas;
  assert.equal(c.et(null, e), e);
  assert.equal(c.et(e, null), e);
  assert.equal(c.et(null, null), null);
  assert.equal(c.pas, avant);
  assert.deepEqual(Array.from(c.page([null], 3190, 24)), Array.from({ length: 10 }, (_, i) => 3190 + i));
});

test('une page se prend à travers plusieurs morceaux, dans leur ordre', () => {
  const c = new Calcul(N);
  const [a, b, d] = [c.deListe(Uint32Array.of(50, 7, 300)), enBits(N, Array.from({ length: 500 }, (_, i) => i * 5)), c.deListe(Uint32Array.of(1))];
  const tout = [7, 50, 300, ...Array.from({ length: 500 }, (_, i) => i * 5), 1];
  for (const debut of [0, 2, 3, 100, 490, 502, 503, 504, 4000]) {
    assert.deepEqual(Array.from(c.page([a, b, d], debut, 24)), tout.slice(debut, debut + 24), String(debut));
  }
});

test('le coût d’une opération : la plus petite liste quand il y en a une, un pas pour 32 œuvres au pire', () => {
  const coutDe = (n, faire) => {
    const c = new Calcul(n);
    const [petit, grand] = [Uint32Array.from({ length: 50 }, (_, i) => i * 7), enBits(n, Array.from({ length: n / 2 }, (_, i) => 2 * i))];
    const avant = c.pas;
    faire(c, petit, grand);
    return c.pas - avant;
  };
  const petite = (c, petit, grand) => c.et(c.deListe(petit), grand);
  assert.equal(coutDe(32_000, petite), coutDe(320_000, petite), 'dix fois plus d’œuvres, le même coût');
  assert.ok(coutDe(320_000, petite) <= 2 * 50);
  const grande = (c, _, grand) => c.et(grand, { ...grand });
  assert.equal(coutDe(320_000, grande), 10_000);
});
