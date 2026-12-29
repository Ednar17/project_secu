// Essais des futures sources (outils/sources/) : ce qu'on leur demandera, ce qu'on lira de leur réponse, et des clés qui ne se
// montrent jamais. Aucun appel : les réponses et les clés d'ici sont inventées.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { inspect } from 'node:util';

import { Cle, lireLesCles } from '../outils/sources/cles.js';
import { SOURCES, etatDesSources, garderLesFrais } from '../outils/sources/index.js';
import { synthese } from '../site/synthese.js';

const INVENTEE = 'cle-inventee-pour-l-essai-0123456789';
const source = (code) => SOURCES.find((s) => s.code === code);
const film = { q: 'Q1', imdb: 'tt0111161', tmdb: 'movie/278', trakt: 'movies/the-shawshank-redemption-1994' };

test('une clé ne se montre pas : ni en texte, ni en JSON, ni dans la console, ni dans une erreur', () => {
  const cle = new Cle(INVENTEE);
  const montrer = [String(cle), `${cle}`, JSON.stringify({ cle }), inspect(cle, { showHidden: true, depth: 9 }), inspect({ a: [cle] }),
    Object.keys(cle).join(), JSON.stringify(Object.getOwnPropertyDescriptors(cle))];
  for (const texte of montrer) {
    assert.ok(!texte.includes(INVENTEE), 'la clé est écrite en clair');
  }
  assert.equal(cle.cacherDans(`a ${INVENTEE} b ${INVENTEE}`), 'a [clé] b [clé]');
  assert.equal(cle.poser('Bearer '), `Bearer ${INVENTEE}`);
  for (const mauvaise of ['', 'courte', `${INVENTEE}\r\nX: y`, `${INVENTEE} `, 'é'.repeat(30), 'x'.repeat(5000), null]) {
    assert.throws(() => new Cle(mauvaise), (e) => e instanceof RangeError && !e.message.includes(String(mauvaise || 'rien')));
  }
});

test('un fichier de clés : seuls les noms attendus se lisent ; une faute dit sa ligne, jamais son contenu', () => {
  const cles = lireLesCles(`# commentaire\n\nTRAKT_CLIENT_ID=${INVENTEE}\nMOT_DE_PASSE=secret\nTMDB_JETON="${INVENTEE}x"\r\n`, ['TRAKT_CLIENT_ID', 'TMDB_JETON']);
  assert.deepEqual([...cles.keys()], ['TRAKT_CLIENT_ID', 'TMDB_JETON']);
  assert.equal(cles.get('TMDB_JETON').poser(''), `${INVENTEE}x`);
  assert.deepEqual([...lireLesCles('TRAKT_CLIENT_ID=\n', ['TRAKT_CLIENT_ID']).keys()], [], 'une clé pas encore remplie');
  assert.throws(() => lireLesCles(`\nTRAKT_CLIENT_ID=pas bon ${INVENTEE}`, ['TRAKT_CLIENT_ID']),
    (e) => /ligne 2/.test(e.message) && !e.message.includes(INVENTEE));
});

test('Wikidata et TVmaze sont actives sans clé ; Trakt et TMDB attendent leur clé, et disent laquelle', () => {
  const etat = etatDesSources(new Map());
  assert.deepEqual(etat.map((s) => [s.code, s.active, s.manque]), [['wikidata', true, []], ['tvmaze', true, []], ['trakt', false, ['TRAKT_CLIENT_ID']],
    ['tmdb', false, ['TMDB_JETON']]]);
  const avec = etatDesSources(new Map([['TRAKT_CLIENT_ID', new Cle(INVENTEE)]]));
  assert.equal(avec.find((s) => s.code === 'trakt').active, true);
  assert.ok(!JSON.stringify(avec).includes(INVENTEE));
});

test('ce qu’on demandera : une adresse https de la source, faite du seul identifiant ; rien sans identifiant', () => {
  assert.equal(source('trakt').adresse(film), 'https://api.trakt.tv/movies/the-shawshank-redemption-1994/ratings');
  assert.equal(source('trakt').adresse({ ...film, trakt: null, type: 'serie' }), 'https://api.trakt.tv/shows/tt0111161/ratings');
  assert.equal(source('tmdb').adresse(film), 'https://api.themoviedb.org/3/movie/278');
  assert.equal(source('trakt').adresse({ q: 'Q1', imdb: null, trakt: null }), null);
  // Un film chez elles, une série chez nous : ce n'est pas la même œuvre.
  assert.equal(source('tmdb').adresse({ type: 'serie', tmdb: 'movie/278' }), null);
  assert.equal(source('tmdb').adresse({ type: 'film', tmdb: 'tv/278' }), null);
  assert.equal(source('trakt').adresse({ type: 'serie', trakt: 'movies/x', imdb: null }), null);
  assert.equal(source('tmdb').adresse({ type: 'serie', tmdb: 'tv/1399' }), 'https://api.themoviedb.org/3/tv/1399');
  for (const piege of ['movie/278?x=1', 'movie/../account', '//pirate.test/', 'movie/1#']) {
    assert.equal(source('tmdb').adresse({ ...film, tmdb: piege }), null, piege);
  }
});

test('ce qu’on lira : la note sur 10 et son nombre de votes, dans la forme des autres scores', () => {
  const trakt = source('trakt').lire({ rating: 8.71234, votes: 9001, distribution: {} }, '2026-12-23');
  const tmdb = source('tmdb').lire({ vote_average: 8.7, vote_count: 27000, title: '<b>' }, '2026-12-23');
  assert.deepEqual(trakt, { note: '8.7/10', par: 'trakt', source: 'Trakt', methode: null, nombre: 9001, date: '2026-12-23' });
  assert.deepEqual(tmdb, { note: '8.7/10', par: 'tmdb', source: 'TMDB', methode: null, nombre: 27000, date: '2026-12-23' });
  assert.deepEqual(synthese([trakt, tmdb], { trakt: { compter: true } }).comptees.map((s) => s.valeur), [87], 'TMDB, à part');
  assert.equal(source('tmdb').lire({ id: 12, vote_average: 8.7, vote_count: 270 }, '2026-12-23', film), null, 'la réponse parle d’une autre œuvre');
  assert.equal(source('tmdb').lire({ id: 278, vote_average: 8.7, vote_count: 270 }, '2026-12-23', film).nombre, 270);
  assert.deepEqual([{ votes: 0, vote_count: 0 }, { votes: 3, vote_count: 3 }, null, [], {}].map((c) => [source('trakt').sansNote(c), source('tmdb').sansNote(c)]),
    [[true, true], [false, false], [false, false], [false, false], [false, false]]);
  for (const code of ['trakt', 'tmdb']) {
    for (const corps of [null, {}, [], 'x', { rating: '9', votes: 3, vote_average: '9', vote_count: 3 }, { rating: 11, votes: 5, vote_average: -1, vote_count: 5 },
      { rating: 0, votes: 0, vote_average: 0, vote_count: 0 }, { rating: NaN, votes: 9, vote_average: Infinity, vote_count: 9 }]) {
      assert.equal(source(code).lire(corps, '2026-12-23'), null, `${code} ${JSON.stringify(corps)}`);
    }
  }
});

test('un relevé trop vieux pour les conditions de sa source ne se montre plus', () => {
  const releve = (par, date) => ({ note: '8/10', par, source: par, methode: null, nombre: 10, date });
  const releves = [releve('tmdb', '2026-12-01'), releve('tmdb', '2026-05-01'), releve('trakt', '2020-01-01'), releve('inconnue', '2026-12-01')];
  assert.deepEqual(garderLesFrais(releves, '2026-12-23').map((r) => [r.par, r.date]), [['tmdb', '2026-12-01'], ['trakt', '2020-01-01']]);
});

test('aucune source en attente n’est appelée, et aucun fichier de clés n’est ouvert', () => {
  const dossier = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'outils', 'sources');
  for (const nom of readdirSync(dossier)) {
    const code = readFileSync(path.join(dossier, nom), 'utf8');
    assert.doesNotMatch(code, /\bfetch\b|node:https?|node:net|readFile|process\.env|console\./, nom);
  }
});
