// Essais de la liste blanche des attributs que la page pose (site/attributs.js, utilisée par el() dans app.js) :
// une garantie par essai.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { ATTRIBUTS_PERMIS, controlerAttribut, lienPermis } from '../site/attributs.js';

const SITE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'site');
const app = readFileSync(path.join(SITE, 'app.js'), 'utf8');

test('les attributs permis : exactement ceux que la page pose', () => {
  assert.deepEqual([...ATTRIBUTS_PERMIS].sort(), ['aria-controls', 'aria-describedby', 'aria-expanded', 'aria-hidden',
    'aria-label', 'aria-labelledby', 'autocomplete', 'dir', 'for', 'href', 'id', 'inputmode', 'max', 'min', 'name',
    'novalidate', 'placeholder', 'referrerpolicy', 'rel', 'role', 'rows', 'scope', 'step', 'tabindex', 'target', 'type',
    'value']);
  assert.ok(Object.isFrozen(ATTRIBUTS_PERMIS));
});

test('les valeurs que la page pose passent', () => {
  const permis = [
    ['aria-hidden', 'true'], ['dir', 'auto'], ['role', 'list'], ['role', 'status'], ['role', 'search'],
    ['role', 'alert'], ['type', 'search'], ['type', 'number'], ['type', 'button'], ['type', 'radio'],
    ['type', 'checkbox'], ['type', 'submit'], ['tabindex', '-1'], ['autocomplete', 'off'], ['inputmode', 'numeric'],
    ['min', '1870'], ['max', '2100'], ['step', '1'], ['rows', '9'], ['scope', 'row'], ['scope', 'col'],
    ['target', '_blank'], ['rel', 'noopener noreferrer'], ['referrerpolicy', 'no-referrer'], ['novalidate', ''],
    ['id', 'formulaire-3-note-7'], ['id', 'critique-ex-01'], ['for', 'filtre-de'], ['name', 'imageSon'],
    ['aria-labelledby', 'titre-note'], ['aria-describedby', 'formulaire-3-compteur formulaire-3-consigne'],
    ['aria-expanded', 'false'], ['aria-expanded', 'true'], ['aria-controls', 'divulgache-4'],
    ['aria-label', 'Notes par critère, sur 10'], ['placeholder', 'Titre, titre original, réalisation…'],
    ['value', ''], ['value', 'Corée du Sud'], ['href', '#/'], ['href', '#/catalogue'],
    ['href', '#/oeuvre/parasite'], ['href', '#/oeuvre/caf%C3%A9'], ['href', 'https://www.wikidata.org/wiki/Q1'],
    ['href', 'https://www.wikidata.org/wiki/Q492520'],
  ];
  for (const [nom, valeur] of permis) {
    assert.doesNotThrow(() => controlerAttribut(nom, valeur), `${nom}=${valeur}`);
  }
});

test('un attribut hors de la liste est refusé : gestionnaires, style, sources, formulaires', () => {
  for (const nom of ['onclick', 'onmouseover', 'ONCLICK', 'onfocus', 'style', 'src', 'srcdoc', 'srcset', 'action',
    'formaction', 'xlink:href', 'data-lien', 'class', 'href ', 'Href', 'is', 'popover', 'contenteditable',
    'autofocus', '__proto__', 'constructor', 'toString', 'hasOwnProperty']) {
    assert.throws(() => controlerAttribut(nom, 'x'), { name: 'TypeError', message: /^Attribut non permis/ }, nom);
  }
  for (const rien of [null, undefined, 42, Symbol('id')]) {
    assert.throws(() => controlerAttribut(rien, 'x'), { name: 'TypeError', message: /^Attribut non permis/ });
  }
});

test('un lien ne mène qu’à une route de la page ou à une notice Wikidata', () => {
  const wiki = 'https://www.wikidata.org/wiki/';
  const refuses = [
    'javascript:alert(1)', 'JavaScript:alert(1)', ' #/catalogue', '#/catalogue ', '#vue', '#', '', '#/a//b', '#/a/',
    '#/oeuvre/"x', '#/oeuvre/<x>', '#/a b', '//exemple.test/', 'https://exemple.test/', 'http://www.wikidata.org/wiki/Q1',
    'https://www.wikidata.org.exemple.test/wiki/Q1', `${wiki}Q0`, `${wiki}Q01`, `${wiki}Q1?x=1`, `${wiki}Q1#x`,
    `${wiki}Q1/`, `${wiki}Q1/../../x`, `${wiki}Property:P31`, 'https://wikidata.org/wiki/Q1', `${wiki}Q1\n`,
    'data:text/html,x', 'blob:https://exemple.test/x',
  ];
  for (const href of refuses) {
    assert.equal(lienPermis(href), false, JSON.stringify(href));
    assert.throws(() => controlerAttribut('href', href), RangeError, JSON.stringify(href));
  }
  for (const rien of [null, undefined, 42, ['#/']]) {
    assert.equal(lienPermis(rien), false, String(rien));
  }
});

test('les valeurs fermées refusent tout le reste', () => {
  const refuses = [['target', '_self'], ['target', '_top'], ['rel', 'noopener'], ['rel', 'opener'],
    ['referrerpolicy', 'unsafe-url'], ['dir', 'rtl'], ['type', 'password'], ['type', 'hidden'], ['type', 'image'],
    ['role', 'button'], ['tabindex', '0'], ['autocomplete', 'current-password'], ['aria-hidden', 'false'],
    ['novalidate', 'false'], ['id', ''], ['id', '1abc'], ['id', 'a b'], ['for', 'a"b'], ['name', 'x\u0000'],
    ['min', '1e3'], ['rows', '9px'], ['value', 'a\u0007b'], ['placeholder', 'a\u001bb'], ['aria-expanded', 'mixed'],
    ['aria-expanded', ''], ['aria-controls', 'a"b'], ['aria-controls', '']];
  for (const [nom, valeur] of refuses) {
    assert.throws(() => controlerAttribut(nom, valeur), RangeError, `${nom}=${valeur}`);
  }
  assert.throws(() => controlerAttribut('id', 42), RangeError, 'une valeur doit être un texte');
});

test('el() fait passer chaque attribut par la liste blanche avant de le poser', () => {
  const debut = app.indexOf('function el(');
  const fin = app.indexOf('\n}\n', debut);
  const corps = app.slice(debut, fin);
  assert.match(corps, /controlerAttribut\(cle, texte\);\s*noeud\.setAttribute\(cle, texte\);/);
  // Hors de el(), app.js ne pose que quatre attributs écrits en toutes lettres.
  const poses = [...app.matchAll(/\.setAttribute\(\s*([^,]+),/g)].map((m) => m[1].trim());
  assert.deepEqual(poses.filter((n) => n !== 'cle').sort(),
    ["'aria-current'", "'aria-expanded'", "'aria-invalid'", "'aria-invalid'", "'aria-label'"]);
  assert.equal(poses.filter((n) => n === 'cle').length, 1);
});
