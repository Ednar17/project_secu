// Essais des requêtes écrites pour Wikidata et de la lecture de ses réponses, sans réseau.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  CLASSES, requeteDeListe, requeteDeListeDesScores, requeteDesFiches, requeteDesNoms, requeteDesScores, requeteDesTitres,
} from '../outils/wikidata/requetes.js';
import { lireFiches, lireIdentifiants, lireNoms, lireScores, lireTitres } from '../outils/wikidata/lecture.js';

const E = 'http://www.wikidata.org/entity/';
const P = 'http://www.wikidata.org/prop/direct/';
const uri = (value) => ({ type: 'uri', value });
const texte = (value, langue) => ({ type: 'literal', value, ...(langue === undefined ? {} : { 'xml:lang': langue }) });
const ligne = (q, propriete, v) => ({ f: uri(E + q), p: uri(propriete), v });
const LABEL = 'http://www.w3.org/2000/01/rdf-schema#label';

test('une requête ne contient que des identifiants vérifiés et des nombres', () => {
  assert.match(requeteDesFiches(['Q1', 'Q22']), /VALUES \?f \{ wd:Q1 wd:Q22 \}/);
  // Le titre d'une saison ou d'une partie n'est pas demandé : « South America » passait pour le titre original de South Park.
  assert.match(requeteDesFiches(['Q1']), /ps:P1476 \?v \. FILTER NOT EXISTS \{ \?t pq:P518 \?partie \}/);
  assert.doesNotMatch(requeteDesFiches(['Q1']), /wdt:P1476 wikibase/);
  for (const piege of ['Q1 } DELETE WHERE { ?a ?b ?c', 'Q1 wd:Q2', '', 'P31', null, 'Q0', { toString: () => 'Q1' }]) {
    for (const requete of [requeteDesFiches, requeteDesScores, requeteDesNoms]) {
      assert.throws(() => requete(['Q1', piege]), RangeError, String(piege));
    }
    assert.throws(() => requeteDeListe(piege, 0, 10), RangeError);
  }
  for (const [decalage, limite] of [[-1, 10], [0, 0], [0.5, 10], ['0', 10], [0, 1e9], [NaN, 5]]) {
    assert.throws(() => requeteDeListe('Q11424', decalage, limite), RangeError);
    assert.throws(() => requeteDeListeDesScores(decalage, limite), RangeError);
  }
  assert.throws(() => requeteDesFiches([]), RangeError);
  assert.throws(() => requeteDesFiches(Array.from({ length: 5000 }, (_, i) => `Q${i + 1}`)), RangeError);
});

test('les classes récupérées : films et séries, jamais un épisode, une saison, un clip ni une publicité', () => {
  const toutes = Object.keys(CLASSES);
  for (const exclue of ['Q21191270', 'Q3464665', 'Q193977', 'Q10590726', 'Q854995', 'Q622550', 'Q18011172', 'Q15416', 'Q24856']) {
    assert.ok(!toutes.includes(exclue), exclue);
  }
  for (const { type, formes } of Object.values(CLASSES)) {
    assert.ok(['film', 'serie'].includes(type));
    assert.ok(formes.every((f) => ['animation', 'documentaire', 'court', 'telefilm', 'mini', 'web'].includes(f)));
  }
  assert.deepEqual(CLASSES.Q11424, { type: 'film', formes: [] });
  assert.deepEqual(CLASSES.Q1259759, { type: 'serie', formes: ['mini'] });
});

test('une œuvre se lit de ses lignes, dans le désordre et avec des doublons', () => {
  const [oeuvre, ...reste] = lireFiches([
    ligne('Q5', `${P}P577`, texte('2019-06-05T00:00:00Z')),
    ligne('Q5', `${P}P577`, texte('2019-05-21T00:00:00Z')),
    ligne('Q5', LABEL, texte('Parasite', 'fr')),
    ligne('Q5', LABEL, texte('Parasite', 'en')),
    ligne('Q5', `${P}P1476`, texte('기생충', 'ko')),
    ligne('Q5', `${P}P31`, uri(`${E}Q11424`)),
    ligne('Q5', `${P}P495`, uri(`${E}Q884`)),
    ligne('Q5', `${P}P495`, uri(`${E}Q884`)),
    ligne('Q5', `${P}P57`, uri(`${E}Q495980`)),
    ligne('Q5', `${P}P136`, uri(`${E}Q859369`)),
    ligne('Q5', `${P}P2047`, texte('7920')),
    ligne('Q5', `${P}P345`, texte('tt6751668')),
    ligne('Q5', `${P}P4947`, texte('496243')),
    ligne('Q5', 'http://wikiba.se/ontology#sitelinks', texte('101')),
  ], new Set(['Q5']));
  assert.equal(reste.length, 0);
  assert.deepEqual(oeuvre, { q: 'Q5', classes: ['Q11424'], titres: { fr: 'Parasite', en: 'Parasite' }, originaux: ['기생충'],
    sortie: 2019, debut: null, fin: null, pays: ['Q884'], realisation: ['Q495980'], creation: [], genres: ['Q859369'],
    minutes: [132], saisons: null, episodes: null, imdb: 'tt6751668', tmdb: 'movie/496243', trakt: null, tvmaze: null, langues: 101 });
});

test('une ligne piégée ou mal formée s’écarte seule', () => {
  const pieges = [null, 3, {}, { f: uri('javascript:1') }, ligne('Q5', `${P}P9999`, texte('x')), ligne('Q6', LABEL, texte('pas demandée', 'fr')),
    ligne('Q5', LABEL, texte('\u202Epiège\u0000', 'fr')), ligne('Q5', LABEL, texte('langue inconnue', '__proto__')),
    ligne('Q5', `${P}P577`, texte('-0050-01-01T00:00:00Z')), ligne('Q5', `${P}P577`, texte('9999-01-01T00:00:00Z')),
    ligne('Q5', `${P}P577`, { type: 'bnode', value: 't1' }), ligne('Q5', `${P}P57`, uri('http://www.wikidata.org/.well-known/genid/abc')),
    ligne('Q5', `${P}P2047`, texte('-60')), ligne('Q5', `${P}P2047`, texte('1e99')), ligne('Q5', `${P}P2047`, texte('99999999999')),
    ligne('Q5', `${P}P345`, texte('"><script>')), ligne('Q5', `${P}P2437`, texte('100000')), ligne('Q5', `${P}P495`, texte('Q884'))];
  const [oeuvre, ...reste] = lireFiches([...pieges, ligne('Q5', `${P}P31`, uri(`${E}Q11424`))], new Set(['Q5']));
  assert.equal(reste.length, 0);
  assert.deepEqual(oeuvre, { q: 'Q5', classes: ['Q11424'], titres: { fr: 'piège' }, originaux: [], sortie: null, debut: null,
    fin: null, pays: [], realisation: [], creation: [], genres: [], minutes: [], saisons: null, episodes: null, imdb: null,
    tmdb: null, trakt: null, tvmaze: null, langues: 0 });
  assert.equal({}.pris, undefined);
});

test('une avalanche de valeurs sur une seule œuvre est bornée', () => {
  const lignes = Array.from({ length: 5000 }, (_, i) => ligne('Q5', `${P}P57`, uri(`${E}Q${i + 1}`)));
  const [oeuvre] = lireFiches(lignes, new Set(['Q5']));
  assert.ok(oeuvre.realisation.length <= 12, String(oeuvre.realisation.length));
});

test('les scores : la note telle quelle, sa source, sa méthode, sa date ; les valeurs dépréciées n’entrent pas', () => {
  const score = (q, s, note, plus = {}) => ({ f: uri(E + q), s: uri(`${E}statement/${s}`), note: texte(note),
    rang: uri('http://wikiba.se/ontology#NormalRank'), ...plus });
  const lus = lireScores([
    score('Q5', 'a', '96/100', { par: uri(`${E}Q150248`), methode: uri(`${E}Q106515043`), nombre: texte('52'), date: texte('2024-05-18T00:00:00Z') }),
    // Deux références : la même affirmation revient deux fois, on garde la plus récente des dates de consultation.
    score('Q5', 'b', '99%', { par: uri(`${E}Q105584`), vu: texte('2020-01-02T00:00:00Z') }),
    score('Q5', 'b', '99%', { par: uri(`${E}Q105584`), vu: texte('2021-03-04T00:00:00Z') }),
    { ...score('Q5', 'c', '10%', { par: uri(`${E}Q105584`) }), rang: uri('http://wikiba.se/ontology#DeprecatedRank') },
    score('Q5', 'd', '\u202E\u0000', { par: uri(`${E}Q1`) }),
    score('Q7', 'e', '5/5'),
    null,
  ], new Set(['Q5']));
  assert.deepEqual(lus, [{ q: 'Q5', scores: [
    { note: '96/100', par: 'Q150248', methode: 'Q106515043', nombre: 52, date: '2024-05-18' },
    { note: '99%', par: 'Q105584', methode: null, nombre: null, date: '2021-03-04' },
  ] }]);
});

test('le score d’une saison ou d’une partie n’est pas celui de l’œuvre', () => {
  const score = (s, note, plus = {}) => ({ f: uri(E + 'Q5'), s: uri(`${E}statement/${s}`), note: texte(note), par: uri(`${E}Q150248`),
    rang: uri('http://wikiba.se/ontology#NormalRank'), ...plus });
  const [{ scores }] = lireScores([score('a', '80/100'), score('b', '95/100', { partie: uri(`${E}Q900`) }), score('c', '60/100', { partie: texte('saison 3') })], new Set(['Q5']));
  assert.deepEqual(scores.map((x) => x.note), ['80/100']);
  // « S'applique à la partie » (P518) et « saison » (P4908), lus avec le score.
  assert.match(requeteDesScores(['Q5']), /OPTIONAL \{ \?s pq:P518\|pq:P4908 \?partie \}/);
  assert.match(requeteDesScores(['Q5']), /^SELECT [^{]*\?partie/);
});

test('les noms : le français d’abord, puis le nom commun à toutes les langues, puis l’anglais', () => {
  const nom = (q, v, l) => ({ e: uri(E + q), nom: texte(v, l) });
  const noms = lireNoms([nom('Q1', 'South Korea', 'en'), nom('Q1', 'Corée du Sud', 'fr'), nom('Q2', 'Bong Joon-ho', 'mul'),
    nom('Q2', 'Bong', 'en'), nom('Q3', '\u0000', 'fr'), nom('Q3', 'x\u202Ey', 'en'), nom('Q4', 'non demandé', 'fr'), {}],
  new Set(['Q1', 'Q2', 'Q3']));
  assert.deepEqual(noms, [['Q1', 'Corée du Sud'], ['Q2', 'Bong Joon-ho'], ['Q3', 'xy']]);
});

test('une liste d’identifiants ne garde que des identifiants', () => {
  assert.deepEqual(lireIdentifiants([{ f: uri(`${E}Q9`) }, { f: uri(`${E}Q9`) }, { f: uri('http://pirate.test/Q1') }, {}, null,
    { f: uri(`${E}Q3`) }]), ['Q9', 'Q3']);
});

test('un titre dans une autre langue, quand il n’y en a ni en français ni en anglais : une écriture latine d’abord', () => {
  const nom = (q, v, l) => ({ e: uri(E + q), nom: texte(v, l) });
  assert.deepEqual(lireTitres([nom('Q1', 'العنوان', 'ar'), nom('Q1', 'Der Titel', 'de'), nom('Q1', 'A cím', 'hu'), nom('Q2', '標題', 'zh'),
    nom('Q2', '題名', 'ja'), nom('Q3', '\u0000', 'de'), nom('Q4', 'non demandé', 'de'), {}], new Set(['Q1', 'Q2', 'Q3'])),
  [['Q1', 'Der Titel'], ['Q2', '題名']]);
  assert.match(requeteDesTitres(['Q1']), /rdfs:label/);
  assert.doesNotMatch(requeteDesTitres(['Q1']), /LANG/);
});
