// Essais du choix des titres d'une œuvre (outils/catalogue/titres.js) : celui qu'on affiche, et celui d'origine. Les fiches sont
// celles que Wikidata a rendues le 23/12/2026 ; aucune règle ne connaît une œuvre par son nom.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { titresDe } from '../outils/catalogue/titres.js';

const [ETATS_UNIS, CANADA, ROYAUME_UNI, FRANCE, ITALIE, ALLEMAGNE, JAPON, COREE, IRAN, URSS, CHINE] = ['Q30', 'Q16', 'Q145', 'Q142', 'Q38',
  'Q183', 'Q17', 'Q884', 'Q794', 'Q15180', 'Q148'];
const lire = (titres, originaux, ...pays) => {
  const { titre, original } = titresDe({ titres, originaux, pays });
  return [titre, original];
};

test('un autre titre d’origine ne remplace pas le vrai : la dernière saison de South Park, le premier nom de Friends', () => {
  assert.deepEqual(lire({ mul: 'South Park' }, ['South America', 'South Park'], ETATS_UNIS), ['South Park', null]);
  assert.deepEqual(lire({ en: 'Friends', mul: 'Friends' }, ['Friends', 'Insomnia Cafe'], ETATS_UNIS), ['Friends', null]);
  assert.deepEqual(lire({ en: 'Hannah Montana', mul: 'Hannah Montana' }, ['Hannah Montana', 'Hannah Montana Forever'], ETATS_UNIS), ['Hannah Montana', null]);
  assert.deepEqual(lire({ fr: 'Esprits criminels', en: 'Criminal Minds' }, ['Criminal Minds: Evolution', 'Criminal Minds'], ETATS_UNIS),
    ['Esprits criminels', 'Criminal Minds']);
  assert.deepEqual(lire({ fr: 'Jonas L. A.', en: 'Jonas' }, ['Jonas L.A.', 'Frații Jonas'], ETATS_UNIS), ['Jonas L. A.', null]);
});

test('le titre français, rangé par erreur parmi les titres d’origine, ne cache pas le vrai', () => {
  assert.deepEqual(lire({ fr: 'L’Arnaque', mul: 'The Sting' }, ['The Sting', 'L’Arnaque'], ETATS_UNIS), ['L’Arnaque', 'The Sting']);
  assert.deepEqual(lire({ fr: 'À travers le miroir', en: 'Through a Glass Darkly' }, ['À travers le miroir', 'Såsom i en spegel'], 'Q34'),
    ['À travers le miroir', 'Såsom i en spegel']);
});

test('un titre dans l’écriture du pays passe devant sa transcription et ses traductions', () => {
  assert.deepEqual(lire({ fr: 'Porco Rosso', en: 'Porco Rosso' }, ['Porco Rosso', '紅の豚'], JAPON), ['Porco Rosso', '紅の豚']);
  assert.deepEqual(lire({ fr: 'Hara-kiri', en: 'Harakiri' }, ['Harakiri', '切腹'], JAPON), ['Hara-kiri', '切腹']);
  assert.deepEqual(lire({ fr: 'Une séparation', en: 'A Separation' }, ['Jodāyi-e Nāder az Simin', 'جدایی نادر از سیمین'], IRAN),
    ['Une séparation', 'جدایی نادر از سیمین']);
  assert.deepEqual(lire({ fr: 'Le Père du soldat' }, ['ჯარისკაცის მამა', 'Отец солдата'], URSS), ['Le Père du soldat', 'ჯარისკაცის მამა']);
});

test('un titre dans une écriture qu’aucun de ses pays n’emploie est une traduction', () => {
  assert.deepEqual(lire({ fr: 'Star Wars, épisode III', en: 'Star Wars: Episode III' }, ['스타워즈 에피소드 3', 'Star Wars Episode III'], ETATS_UNIS),
    ['Star Wars, épisode III', 'Star Wars Episode III']);
  assert.deepEqual(lire({ fr: 'Joyeux Noël', en: 'Joyeux Noël' }, ['메리 크리스마스', 'Joyeux Noël'], FRANCE, ALLEMAGNE, ROYAUME_UNI), ['Joyeux Noël', null]);
  assert.deepEqual(lire({ fr: 'Star Wars, épisode III : La Revanche des Sith', en: 'Star Wars: Episode III – Revenge of the Sith' },
    ['Star Wars Episode III', 'Star Wars Épisode III : La revanche des Sith'], ETATS_UNIS), ['Star Wars, épisode III : La Revanche des Sith', 'Star Wars Episode III']);
  // Seul, il reste : il n'y a rien de mieux, et les pays peuvent manquer.
  assert.deepEqual(lire({ fr: 'Titre' }, ['Тарзан'], ETATS_UNIS), ['Titre', 'Тарзан']);
  assert.deepEqual(lire({ fr: 'Titre' }, ['Тарзан', 'Tarzan']), ['Titre', 'Тарзан']);
});

test('un film français garde son titre français ; ailleurs, le nom commun à toutes les langues aide à choisir', () => {
  assert.deepEqual(lire({ fr: 'Le Cinquième Élément', mul: 'The Fifth Element' }, ['The Fifth Element', 'Le Cinquième Élément'], FRANCE),
    ['Le Cinquième Élément', null]);
  assert.deepEqual(lire({ fr: 'Rivalité passionnée', en: 'Heated Rivalry' }, ['Rivalité passionnée', 'Heated Rivalry'], CANADA),
    ['Rivalité passionnée', 'Heated Rivalry']);
  assert.deepEqual(lire({ fr: 'Les Voyages de Tereza', en: 'The Blue Trail', mul: 'O último azul' }, ['Das tiefste Blau', 'The Blue Trail', 'O último azul'], 'Q155'),
    ['Les Voyages de Tereza', 'O último azul']);
  assert.deepEqual(lire({ fr: 'Malèna', en: 'Malèna' }, ['Der Zauber von Malèna', 'Malèna'], ITALIE), ['Malèna', null]);
});

test('le même titre, à la ponctuation ou à la casse près, ne se répète pas ; un accent de plus, si', () => {
  for (const [fr, original] of [['Mr Bean', 'Mr. Bean'], ['WALL-E', 'WALL•E'], ['Captain America : Civil War', 'Captain America: Civil War'], ['Red', 'RED'], ['Alien 3', 'Alien³']]) {
    assert.deepEqual(lire({ fr }, [original], ETATS_UNIS), [fr, null], fr);
  }
  assert.deepEqual(lire({ fr: 'Hôtel Rwanda' }, ['Hotel Rwanda'], ETATS_UNIS), ['Hôtel Rwanda', 'Hotel Rwanda']);
  assert.deepEqual(lire({ fr: '?' }, ['!'], ETATS_UNIS), ['?', '!'], 'deux titres sans lettre restent deux titres');
});

test('le titre affiché se lit en lettres latines dès qu’il en existe un', () => {
  assert.deepEqual(lire({ mul: '연애박사', en: 'Between Steps' }, ['연애박사'], COREE), ['Between Steps', '연애박사']);
  assert.deepEqual(lire({ fr: '扶摇', en: 'Legend of Fuyao' }, ['扶摇'], CHINE), ['Legend of Fuyao', '扶摇']);
  assert.deepEqual(lire({ mul: 'Сто дней' }, ['Сто дней'], URSS), ['Сто дней', null]);
  assert.deepEqual(lire({ mul: '1984', en: 'Nineteen' }, [], ROYAUME_UNI), ['1984', null], 'des chiffres se lisent partout');
});

test('sans nom français, un film seulement français s’affiche sous son titre d’origine', () => {
  assert.deepEqual(lire({ en: 'Drama in the Air' }, ['Un drame dans les airs'], FRANCE), ['Un drame dans les airs', null]);
  assert.deepEqual(lire({ en: 'Drama in the Air' }, ['Un drame dans les airs'], FRANCE, ITALIE), ['Drama in the Air', 'Un drame dans les airs']);
});

test('un autre nom sous lequel chercher : l’anglais, à défaut le nom commun ; aucun titre, rien', () => {
  const autre = (titres) => titresDe({ titres, originaux: [], pays: [] }).autre;
  assert.equal(autre({ fr: 'A', mul: 'B', en: 'C' }), 'C');
  assert.equal(autre({ fr: 'L’Arnaque', mul: 'The Sting' }), 'The Sting');
  assert.equal(autre({ mul: 'B', en: 'B' }), null);
  assert.equal(titresDe({ titres: {}, originaux: [], pays: [] }), null);
});
