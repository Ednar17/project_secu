// Essais de l'ordre « les plus connus » (serveur/notoriete.js), sur des chiffres relevés dans Wikidata le 23/12/2026 : l'année, le
// numéro TMDB et le nombre de liens de vraies séries, parmi des séries inventées de la même année.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { COHORTE_MIN, ordreDeNotoriete } from '../serveur/notoriete.js';

const oeuvre = (nom, langues, plus = {}) => ({ nom, type: 'serie', annee: 2010, tmdb: null, langues, sources: 0, numero: 1, ...plus });
const noms = (oeuvres) => ordreDeNotoriete(oeuvres).map((place) => oeuvres[place].nom).filter((nom) => nom !== 'foule');
/** Cent séries peu connues d'une année, aux numéros TMDB répartis de `de` à `a`. */
const foule = (annee, de, a) => Array.from({ length: 100 }, (_, i) => oeuvre('foule', 2, { annee, numero: 1000 + i, tmdb: `tv/${de + Math.round((i * (a - de)) / 99)}` }));

test('une série traduite partout mais entrée tard dans les bases passe après celles que le public y a mises tôt', () => {
  const oeuvres = [...foule(2009, 1500, 120_000), ...foule(2011, 1400, 90_000), ...foule(2008, 1300, 90_000), ...foule(2013, 40_000, 120_000),
    oeuvre('As Aventuras de Gui & Estopa', 107, { annee: 2009, tmdb: 'tv/96844' }), oeuvre('Liv et Maddie', 118, { annee: 2013, tmdb: 'tv/59375' }),
    oeuvre('Le Trône de fer', 139, { annee: 2011, tmdb: 'tv/1399' }), oeuvre('Breaking Bad', 104, { annee: 2008, tmdb: 'tv/1396' })];
  assert.deepEqual(noms(oeuvres), ['Le Trône de fer', 'Breaking Bad', 'Liv et Maddie', 'As Aventuras de Gui & Estopa']);
});

test('le numéro ne se compare qu’à ceux de la même année : une série récente n’est pas pénalisée d’être récente', () => {
  const oeuvres = [...foule(1997, 500, 80_000), ...foule(2021, 90_000, 220_000), oeuvre('ancienne', 90, { annee: 1997, tmdb: 'tv/2190' }),
    oeuvre('Squid Game', 110, { annee: 2021, tmdb: 'tv/93405' })];
  assert.deepEqual(noms(oeuvres), ['Squid Game', 'ancienne']);
});

test('sans numéro, une série passe après une autre aussi liée ; le numéro d’un film n’en est pas un', () => {
  const oeuvres = [...foule(2010, 1000, 90_000), oeuvre('sans', 40), oeuvre('film', 40, { tmdb: 'movie/12', numero: 2 }), oeuvre('avec', 20, { tmdb: 'tv/1000' })];
  assert.deepEqual(noms(oeuvres), ['avec', 'sans', 'film']);
});

test('trop peu de séries la même année pour comparer : seuls les liens comptent', () => {
  const peu = foule(2010, 1000, 90_000).slice(0, COHORTE_MIN - 3);
  assert.deepEqual(noms([...peu, oeuvre('tardive', 30, { tmdb: 'tv/80000' }), oeuvre('précoce', 29, { tmdb: 'tv/900' })]), ['tardive', 'précoce']);
  assert.deepEqual(noms([...foule(2010, 1000, 90_000), oeuvre('sans année, sans numéro', 30, { annee: null })]), ['sans année, sans numéro']);
});

test('un film ne se range que par ses liens, puis ses sources, puis l’ancienneté de sa fiche', () => {
  const film = (nom, langues, plus) => oeuvre(nom, langues, { type: 'film', ...plus });
  const beaucoup = foule(2010, 1000, 90_000).map((o) => ({ ...o, type: 'film', tmdb: o.tmdb.replace('tv', 'movie') }));
  assert.deepEqual(noms([...beaucoup, film('a', 50, { tmdb: 'movie/99999' }), film('b', 50, { sources: 3 }), film('c', 51), film('d', 50, { numero: 0 })]),
    ['c', 'b', 'd', 'a']);
});

test('un même catalogue donne toujours le même ordre, et chaque œuvre une fois', () => {
  const oeuvres = foule(2010, 5, 5);
  assert.deepEqual(ordreDeNotoriete(oeuvres), Array.from({ length: 100 }, (_, i) => i));
  assert.deepEqual(ordreDeNotoriete([]), []);
});
