// Essais du rangement d'une fiche de Wikidata en une œuvre du catalogue (outils/catalogue/), sans réseau.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { estReserveeAuxAdultes, nomReserveAuxAdultes } from '../outils/catalogue/adultes.js';
import { GENRES, genresDuNom, formesDuNom } from '../outils/catalogue/genres.js';
import { ranger } from '../outils/catalogue/rangement.js';

const fiche = (plus = {}) => ({ q: 'Q5', classes: ['Q11424'], titres: { fr: 'Parasite' }, originaux: ['기생충'], sortie: 2019,
  debut: null, fin: null, pays: ['Q884'], realisation: ['Q495980'], creation: [], genres: ['Q1', 'Q2'], minutes: [132],
  saisons: null, episodes: null, imdb: 'tt6751668', tmdb: 'movie/496243', trakt: null, tvmaze: null, langues: 101, ...plus });
const NOMS = new Map([['Q884', 'Corée du Sud'], ['Q495980', 'Bong Joon-ho'], ['Q1', 'comédie noire'], ['Q2', 'film ou téléfilm à énigme'],
  ['Q3', 'film pornographique'], ['Q4', 'film documentaire'], ['Q150248', 'Metacritic'], ['Q106515043', 'Metascore']]);

test('le nom d’un genre de Wikidata se range dans une liste courte, en mots simples', () => {
  const cas = { drame: ['drame'], 'comédie dramatique': ['comédie', 'drame'], 'comédie romantique': ['comédie', 'romance'],
    'film ou téléfilm à énigme': ['mystère'], "film ou téléfilm d'horreur": ['horreur'], 'film et téléfilm de guerre': ['guerre'],
    'cinéma de science-fiction': ['science-fiction'], "film d'horreur de science-fiction": ['horreur', 'science-fiction'],
    'film de copains policiers': ['policier'], "film et téléfilm d'action": ['action'], 'western spaghetti': ['western'],
    'film et téléfilm de fantasy': ['fantastique'], 'film ou téléfilm criminel': ['policier'], 'film musical': ['musical'],
    'film anti-guerre': ['guerre'], 'drame historique': ['drame', 'historique'], 'film ou téléfilm familial': ['famille'],
    'film noir': ['film noir'], 'film ou téléfilm de sport': ['sport'], "drame d'époque": ['drame', 'historique'],
    "film ou téléfilm d'amour": ['romance'], 'police procedural film': ['policier'], 'film indépendant': [], fiction: [] };
  for (const [nom, attendu] of Object.entries(cas)) {
    assert.deepEqual(genresDuNom(nom).sort((a, b) => a.localeCompare(b, 'fr')), attendu, nom);
  }
  assert.ok(GENRES.length <= 31, 'un bit chacun');
  assert.deepEqual(formesDuNom('film documentaire'), ['documentaire']);
  assert.deepEqual(formesDuNom('documentaire parodique'), [], 'un faux documentaire est une fiction');
  assert.deepEqual(formesDuNom("animé et manga d'horreur"), ['animation']);
  assert.deepEqual(formesDuNom('film live / animé'), []);
});

test('ce qui est réservé aux adultes n’entre pas au catalogue', () => {
  for (const nom of ['film pornographique', 'hentai', 'alt porn', 'pinku eiga', 'film de sexe', 'film pour adultes', 'divertissement pour adultes', 'gay porn film', 'pornographie soft']) {
    assert.ok(nomReserveAuxAdultes(nom), nom);
  }
  // Un mot voisin ne suffit pas : ce sont des genres du cinéma ordinaire.
  for (const nom of ['film érotique', 'pornochanchada', 'poverty porn', 'torture porn', "série télévisée d'animation pour adultes", 'film sur le passage à l’âge adulte',
    'littérature pour jeunes adultes', 'sexploitation', 'ecchi', 'comédie de mœurs']) {
    assert.ok(!nomReserveAuxAdultes(nom), nom);
  }
  assert.equal(ranger(fiche({ genres: ['Q3'] }), [], NOMS), null);
});

test('un genre ou une classe pour adultes s’écarte par son identifiant, même quand son nom manque', () => {
  // Pornographie, alt porn, pinku eiga, film de sexe, hentai, stag film : aucun de leurs noms n'est connu ici.
  for (const q of ['Q185529', 'Q433245', 'Q1194365', 'Q2275499', 'Q172067', 'Q20649407']) {
    assert.ok(!NOMS.has(q));
    assert.equal(ranger(fiche({ genres: ['Q1', q] }), [], NOMS), null, `genre ${q}`);
    assert.equal(ranger(fiche({ classes: ['Q11424', q] }), [], NOMS), null, `classe ${q}`);
  }
  assert.notEqual(ranger(fiche({ genres: ['Q1', 'Q424242'] }), [], NOMS), null, 'un genre inconnu ne condamne pas une œuvre');
});

test('un titre qui dit ce que la fiche tait : une parodie pornographique toujours, les autres mots crus sans genre seulement', () => {
  const garde = (titre, plus = {}) => !estReserveeAuxAdultes(fiche({ titres: { en: titre }, originaux: [], genres: [], ...plus }), []);
  for (const titre of ['Un feuilleton: A XXX Parody', 'The Quiz XXX: A Porn Parody', 'Not the Neighbours XXX']) {
    assert.ok(!garde(titre) && !garde(titre, { genres: ['Q1'] }), titre);
  }
  for (const titre of ['Anal Camp 3', 'Hardball 19: Reverse Gang Bang Edition', 'Creampie Diaries']) {
    assert.ok(!garde(titre), titre);
    assert.ok(garde(titre, { genres: ['Q1'] }), 'un genre dit ce que c’est');
  }
  // Un mot seul ne prouve rien : ce sont des titres possibles de films ordinaires.
  for (const titre of ['xXx', 'xXx: Reactivated', 'Black XXX-Mas', 'Anal Kaatru', 'Analyse d’un crime', 'Banal', 'The Canal', 'Sex and the City', 'Porn Star', 'Milford']) {
    assert.ok(garde(titre), titre);
  }
  // Le titre relevé à part, et le titre original, comptent aussi.
  assert.ok(estReserveeAuxAdultes(fiche({ titres: { fr: 'Un titre' }, originaux: ['A XXX Parody'] }), []));
});

test('les œuvres désignées une par une restent dehors, quoi que leur fiche devienne', () => {
  for (const q of ['Q116152848', 'Q106749453', 'Q39071377', 'Q16081862', 'Q50295880']) {
    assert.equal(ranger(fiche({ q }), [], NOMS), null, q);
  }
});

test('une fiche devient une œuvre : noms en clair, scores avec leur source', () => {
  const scores = [{ note: '96/100', par: 'Q150248', methode: 'Q106515043', nombre: 52, date: '2024-05-18' },
    { note: '9/10', par: 'Q999', methode: null, nombre: null, date: null }];
  assert.deepEqual(ranger(fiche(), scores, NOMS), { q: 'Q5', type: 'film', formes: [], titre: 'Parasite', original: '기생충', autre: null,
    annee: 2019, fin: null, genres: ['comédie', 'mystère'], pays: ['Corée du Sud'], par: ['Bong Joon-ho'], role: 'realisation',
    minutes: [132, 132], saisons: null, episodes: null, imdb: 'tt6751668', tmdb: 'movie/496243', trakt: null, tvmaze: null, langues: 101,
    scores: [{ note: '96/100', par: 'Q150248', source: 'Metacritic', methode: 'Q106515043', nombre: 52, date: '2024-05-18' },
      { note: '9/10', par: 'Q999', source: null, methode: null, nombre: null, date: null }] });
});

test('le titre : français, sinon commun, sinon anglais, sinon original ; sans titre, pas d’œuvre', () => {
  const titre = (titres, originaux = []) => ranger(fiche({ titres, originaux }), [], NOMS);
  assert.equal(titre({ fr: 'A', mul: 'B', en: 'C' }).titre, 'A');
  assert.equal(titre({ fr: 'A', mul: 'B', en: 'C' }).autre, 'C');
  assert.equal(titre({ mul: 'B', en: 'C' }).titre, 'B');
  assert.equal(titre({ en: 'C' }).titre, 'C');
  assert.equal(titre({}, ['D']).titre, 'D');
  assert.equal(titre({}, ['D']).original, null, 'le même titre ne se répète pas');
  assert.equal(titre({}), null);
});

test('une série l’emporte sur un film, et ses années sont celles de sa diffusion', () => {
  const serie = ranger(fiche({ classes: ['Q11424', 'Q5398426', 'Q1259759'], sortie: 2008, debut: 2009, fin: 2013, realisation: ['Q495980'],
    creation: ['Q884'], saisons: 5, episodes: 62, minutes: [47, 50, 44] }), [], NOMS);
  assert.deepEqual([serie.type, serie.formes, serie.annee, serie.fin, serie.saisons, serie.episodes, serie.minutes, serie.role],
    ['serie', ['mini'], 2008, 2013, 5, 62, [44, 50], 'creation']);
  // Une fin avant le début est une erreur de saisie : elle ne se montre pas.
  assert.equal(ranger(fiche({ classes: ['Q5398426'], debut: 2009, fin: 1990, sortie: null }), [], NOMS).fin, null);
  assert.equal(ranger(fiche({ classes: ['Q5'] }), [], NOMS), null, 'ni film ni série');
  assert.equal(ranger(fiche({ classes: ['Q11424'], saisons: 3 }), [], NOMS).saisons, null, 'un film n’a pas de saisons');
  assert.deepEqual(ranger(fiche({ genres: ['Q4'] }), [], NOMS).formes, ['documentaire']);
});

test('une personne sans nom connu ne s’affiche pas en numéro', () => {
  assert.deepEqual(ranger(fiche({ realisation: ['Q495980', 'Q424242'] }), [], NOMS).par, ['Bong Joon-ho']);
});

test('un pays se dit en mots de tous les jours', () => {
  const noms = new Map([...NOMS, ['Q148', 'république populaire de Chine'], ['Q55', 'royaume des Pays-Bas'], ['Q9', 'Q9']]);
  assert.deepEqual(ranger(fiche({ pays: ['Q148', 'Q55', 'Q884', 'Q404'] }), [], noms).pays, ['Chine', 'Pays-Bas', 'Corée du Sud']);
});

test('une comédie sur le sexe est une comédie, pas une œuvre érotique', () => {
  // « comédie érotique » est le nom français, dans Wikidata, de la « sex comedy » : American Pie, SuperGrave.
  assert.deepEqual(genresDuNom('comédie érotique'), ['comédie']);
  assert.deepEqual(genresDuNom('comédie érotique à l’italienne'), ['comédie', 'érotique']);
  assert.deepEqual(genresDuNom('comédie érotique l\'italienne'), ['comédie', 'érotique']);
  assert.deepEqual(genresDuNom('thriller érotique'), ['érotique', 'thriller']);
  for (const nom of ['film érotique', 'érotisme', 'erotic drama film', 'série télévisée érotique', 'sexploitation']) {
    assert.ok(genresDuNom(nom).includes('érotique'), nom);
  }
});
