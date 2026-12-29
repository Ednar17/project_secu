// Essais des gardes sur les données venues d'ailleurs (site/externe.js) : un titre, un nom ou un identifiant lus dans une
// base que tout le monde peut modifier n'ont droit à rien de plus qu'un texte d'une ligne, court, sans rien d'invisible.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  TITRE_MAX, entierExterne, identifiantDe, identifiantWikidata, texteExterne,
} from '../site/externe.js';

const INTERDITS = /[\p{Cc}\p{Cs}\p{Noncharacter_Code_Point}\u2028\u2029\u200B\u200E\u200F\u202A-\u202E\u2060-\u206F\uFEFF\u{E0000}-\u{E007F}]/u;

test('un texte ordinaire passe tel quel, dans toutes les écritures', () => {
  for (const titre of ['Le Voyage dans la Lune', '東京物語', 'جدایی نادر از سیمین', 'Летят журавли', 'WALL·E', '8½', 'M*A*S*H',
    'Les Quatre Cents Coups', 'पथेर पांचाली', 'Se7en', '$9.99', '👁️ Eye']) {
    assert.equal(texteExterne(titre, TITRE_MAX), titre);
  }
  assert.equal(texteExterne('  Le   Mépris \n', TITRE_MAX), 'Le Mépris');
});

test('un texte venu d’ailleurs devient une ligne courte et visible, ou rien', () => {
  const bruts = ['a\u0000b', '\u202Etxet', 'a\u2028b', 'x\u200By', 'z'.repeat(1e6), `a${'\u0301'.repeat(5000)}`,
    '\uD800', '\u{E0041}\u{E0042}', '\uFFFE', 'a\r\nb\tc', '\u2066iso\u2069'];
  for (const brut of bruts) {
    const net = texteExterne(brut, TITRE_MAX);
    assert.doesNotMatch(net, INTERDITS, JSON.stringify(brut.slice(0, 30)));
    assert.ok(Array.from(net).length <= TITRE_MAX);
    assert.doesNotMatch(net, /\p{M}{5}/u);
    assert.equal(texteExterne(net, TITRE_MAX), net, 'le repasser ne change rien');
  }
  // Une balise reste ce qu'elle est : des caractères à lire, que la page pose en texte.
  assert.equal(texteExterne('<b>gras</b>', TITRE_MAX), '<b>gras</b>');
  for (const rien of [null, undefined, 3, {}, [], '', ' \t', '\u200B\u2060', '\u0301']) {
    assert.equal(texteExterne(rien, TITRE_MAX), '');
  }
});

test('un caractère écrit en code de page web, ou un retour à la ligne en balise, se lit comme il devait s’écrire', () => {
  assert.equal(texteExterne('Love&#39;s Labors Lost', TITRE_MAX), 'Love\'s Labors Lost');
  assert.equal(texteExterne('Alles Verbrecher –<br />Leiche im Keller', TITRE_MAX), 'Alles Verbrecher – Leiche im Keller');
  assert.equal(texteExterne('a<BR>b<br/>c&#x27;d&#233;', TITRE_MAX), 'a b c\'dé');
  // Ce qui se cache derrière un code passe par les mêmes gardes, même en poupées russes ; et le repasser ne change rien.
  for (const brut of ['a&#8238;b', 'a&#0;b', 'a&#xD800;b', 'a&#99999999;b', 'a&#1114112;b', 'a&#38;#8238;b', 'a&#3\u200B9;b', 'a&#39\u037Eb', 'a<b&#114;>b',
    '&#38;'.repeat(400), `a${'&#769;'.repeat(50)}`, '&#10;', 'a&#8232;b']) {
    const net = texteExterne(brut, TITRE_MAX);
    assert.doesNotMatch(net, INTERDITS, brut.slice(0, 30));
    assert.doesNotMatch(net, /\p{M}{5}/u);
    assert.equal(texteExterne(net, TITRE_MAX), net, brut.slice(0, 30));
  }
  assert.equal(texteExterne('a&#38;#8238;b', TITRE_MAX), 'ab');
  // Une esperluette ordinaire n'est pas un code.
  for (const titre of ['Tango & Cash', 'R&B; la suite', '&#;', 'C# &#a;']) {
    assert.equal(texteExterne(titre, TITRE_MAX), titre);
  }
});

test('un texte trop long se coupe, et cela se voit', () => {
  const coupe = texteExterne('é'.repeat(500), 40);
  assert.equal(Array.from(coupe).length, 40);
  assert.ok(coupe.endsWith('…'));
  // La coupe ne sépare pas une paire, et ne laisse pas d'espace avant les points.
  assert.equal(texteExterne('🎬'.repeat(50), 4), '🎬🎬🎬…');
  assert.equal(texteExterne(`abc ${'d'.repeat(20)}`, 5), 'abc…');
});

test('un identifiant Wikidata : Q et un nombre, rien d’autre', () => {
  assert.equal(identifiantWikidata('Q123'), 'Q123');
  assert.equal(identifiantWikidata('http://www.wikidata.org/entity/Q42'), 'Q42');
  for (const faux of ['', 'q1', 'Q0', 'Q01', 'Q', 'P31', 'Q1/../x', 'Q1?x', 'Q1 ', ' Q1', 'Q12345678901234', 'javascript:Q1',
    'https://www.wikidata.org.pirate.test/entity/Q1', 'http://www.wikidata.org/entity/statement/Q1-x', null, 12, ['Q1']]) {
    assert.equal(identifiantWikidata(faux), null, String(faux));
  }
});

test('un entier : dans ses bornes, ou rien', () => {
  assert.equal(entierExterne('1999', 1870, 2100), 1999);
  assert.equal(entierExterne('+3', 0, 10), 3);
  assert.equal(entierExterne('90.0', 0, 1000), 90);
  assert.equal(entierExterne(12, 0, 100), 12);
  for (const faux of ['', 'abc', '1e3', '-5', '101', 'Infinity', NaN, Infinity, null, undefined, '12abc', '0x10', '4.5', 4.5, [], ['7']]) {
    assert.equal(entierExterne(faux, 0, 100), null, String(faux));
  }
});

test('les identifiants d’autres sites : seulement la forme connue de chacun', () => {
  assert.equal(identifiantDe('imdb', 'tt0111161'), 'tt0111161');
  assert.equal(identifiantDe('tmdb', 'movie/278'), 'movie/278');
  assert.equal(identifiantDe('trakt', 'movies/the-godfather-1972'), 'movies/the-godfather-1972');
  assert.equal(identifiantDe('trakt', 'shows/dark'), 'shows/dark');
  for (const [site, faux] of [['imdb', 'nm0000151'], ['imdb', 'tt1/../../x'], ['imdb', '<script>'], ['tmdb', 'movie/-1'], ['tmdb', '278'], ['tmdb', 'tv/1;DROP'],
    ['tmdb', 'tv/12345678901'], ['trakt', '../x'], ['trakt', 'movies/a b'], ['trakt', 'https://trakt.tv/movies/x'],
    ['trakt', `movies/${'a'.repeat(500)}`], ['imdb', null]]) {
    assert.equal(identifiantDe(site, faux), null, `${site} ${faux}`);
  }
  assert.throws(() => identifiantDe('autre', '1'), RangeError);
});
