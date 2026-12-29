// Essais de la liste blanche des attributs que la page pose (site/attributs.js, utilisée par el() dans dom.js) :
// une garantie par essai.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { ATTRIBUTS_PERMIS, classesPermises, controlerAttribut, lienPermis, valeurAPoser } from '../site/attributs.js';

const SITE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'site');
const lire = (nom) => readFileSync(path.join(SITE, nom), 'utf8');

test('les attributs permis : exactement ceux que la page pose', () => {
  assert.deepEqual([...ATTRIBUTS_PERMIS].sort(), ['aria-controls', 'aria-describedby', 'aria-disabled', 'aria-expanded', 'aria-hidden',
    'aria-label', 'aria-labelledby', 'autocapitalize', 'autocomplete', 'dir', 'for', 'href', 'id', 'inputmode', 'max', 'maxlength', 'min', 'name',
    'novalidate', 'placeholder', 'referrerpolicy', 'rel', 'role', 'rows', 'scope', 'spellcheck', 'step', 'tabindex', 'target', 'type',
    'value']);
  assert.ok(Object.isFrozen(ATTRIBUTS_PERMIS));
});

test('les valeurs que la page pose passent', () => {
  const permis = [
    ['aria-hidden', 'true'], ['dir', 'auto'], ['role', 'list'], ['role', 'status'], ['role', 'search'],
    ['role', 'alert'], ['type', 'search'], ['type', 'number'], ['type', 'button'], ['type', 'radio'],
    ['type', 'checkbox'], ['type', 'submit'], ['tabindex', '-1'], ['autocomplete', 'off'], ['inputmode', 'numeric'],
    ['min', '1870'], ['max', '2100'], ['maxlength', '100'], ['step', '1'], ['rows', '9'], ['scope', 'row'], ['scope', 'col'],
    ['target', '_blank'], ['rel', 'noopener noreferrer'], ['referrerpolicy', 'no-referrer'], ['novalidate', ''],
    ['id', 'formulaire-3-note-7'], ['id', 'critique-ex-01'], ['for', 'filtre-de'], ['name', 'imageSon'],
    ['aria-labelledby', 'titre-note'], ['aria-describedby', 'formulaire-3-compteur formulaire-3-consigne'],
    ['aria-expanded', 'false'], ['aria-expanded', 'true'], ['aria-controls', 'divulgache-4'],
    ['aria-label', 'Notes par critère, sur 10'], ['placeholder', 'Titre, titre original, réalisation…'],
    ['value', ''], ['value', 'Corée du Sud'], ['href', '#/'], ['href', '#/catalogue'],
    ['href', '#/oeuvre/parasite'], ['href', '#/oeuvre/caf%C3%A9'], ['href', 'https://www.wikidata.org/wiki/Q1'],
    ['href', 'https://www.wikidata.org/wiki/Q492520'],
    // Les écrans de compte.
    ['type', 'email'], ['type', 'password'], ['type', 'text'], ['autocomplete', 'email'], ['autocomplete', 'username'],
    ['autocomplete', 'new-password'], ['autocomplete', 'current-password'], ['autocapitalize', 'none'], ['spellcheck', 'false'],
    ['aria-disabled', 'true'],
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

test('un lien ne mène qu’à une route de la page, à une notice Wikidata, à une fiche TVmaze ou à sa licence', () => {
  for (const href of ['https://www.tvmaze.com/', 'https://www.tvmaze.com/shows/169', 'https://creativecommons.org/licenses/by-sa/4.0/deed.fr']) {
    assert.equal(lienPermis(href), true, href);
  }
  const wiki = 'https://www.wikidata.org/wiki/';
  const refuses = [
    'javascript:alert(1)', 'JavaScript:alert(1)', ' #/catalogue', '#/catalogue ', '#vue', '#', '', '#/a//b', '#/a/',
    '#/oeuvre/"x', '#/oeuvre/<x>', '#/a b', '//exemple.test/', 'https://exemple.test/', 'http://www.wikidata.org/wiki/Q1',
    'https://www.wikidata.org.exemple.test/wiki/Q1', `${wiki}Q0`, `${wiki}Q01`, `${wiki}Q1?x=1`, `${wiki}Q1#x`,
    `${wiki}Q1/`, `${wiki}Q1/../../x`, `${wiki}Property:P31`, 'https://wikidata.org/wiki/Q1', `${wiki}Q1\n`,
    'https://www.tvmaze.com/shows/0', 'https://www.tvmaze.com/shows/1/x', 'https://www.tvmaze.com/shows/1?x', 'https://www.tvmaze.com.pirate.test/',
    'https://api.tvmaze.com/shows/1', 'http://www.tvmaze.com/shows/1', 'https://www.tvmaze.com/shows/1\n', 'https://creativecommons.org/',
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
    ['referrerpolicy', 'unsafe-url'], ['dir', 'rtl'], ['type', 'hidden'], ['type', 'file'], ['type', 'image'],
    ['role', 'button'], ['tabindex', '0'], ['autocomplete', 'cc-number'], ['spellcheck', 'true'], ['aria-disabled', 'false'], ['aria-hidden', 'false'],
    ['novalidate', 'false'], ['id', ''], ['id', '1abc'], ['id', 'a b'], ['for', 'a"b'], ['name', 'x\u0000'],
    ['min', '1e3'], ['rows', '9px'], ['value', 'a\u0007b'], ['aria-label', 'a\tb'], ['aria-label', 'x\u202Ey'], ['aria-label', 'x\u2066y'],
    ['placeholder', 'x\ud800'], ['value', 'x\u2028y'], ['maxlength', '-1'], ['placeholder', 'a\u001bb'], ['aria-expanded', 'mixed'],
    ['aria-expanded', ''], ['aria-controls', 'a"b'], ['aria-controls', '']];
  for (const [nom, valeur] of refuses) {
    assert.throws(() => controlerAttribut(nom, valeur), RangeError, `${nom}=${valeur}`);
  }
  assert.throws(() => controlerAttribut('id', 42), RangeError, 'une valeur doit être un texte');
});

test('une valeur refusée se répare ou s’omet, sans lever ; un nom inconnu lève toujours', () => {
  assert.deepEqual(valeurAPoser('aria-label', 'Notes par critère'), { valeur: 'Notes par critère', refusee: false });
  // Un texte garde ce qui se lit : le signe de remplacement montre où quelque chose manque.
  for (const nom of ['aria-label', 'placeholder', 'value']) {
    const brut = 'a\tb\u202Ec\ud800d\u2028\u2069';
    const repare = valeurAPoser(nom, brut);
    assert.deepEqual(repare, { valeur: 'a\uFFFDb\uFFFDc\uFFFDd\uFFFD\uFFFD', refusee: true });
    assert.doesNotThrow(() => controlerAttribut(nom, repare.valeur), nom);
  }
  // Tout le reste s'omet : un lien, un identifiant ou un type deviné vaudrait pire que rien.
  for (const [nom, valeur] of [['href', 'javascript:alert(1)'], ['id', 'critique-a b'], ['for', ''], ['type', 'hidden'],
    ['tabindex', '0'], ['maxlength', 'x']]) {
    assert.deepEqual(valeurAPoser(nom, valeur), { valeur: null, refusee: true }, nom);
  }
  // Un nom vient toujours du code, jamais d'une donnée : l'erreur doit se voir en l'écrivant.
  assert.throws(() => valeurAPoser('onclick', 'x'), TypeError);
  assert.throws(() => valeurAPoser('__proto__', 'x'), TypeError);
});

test('les classes : des mots simples, séparés par des espaces', () => {
  for (const permise of ['', 'carte', 'affiche affiche-serie teinte-3', 'barre-remplissage  part-0']) {
    assert.equal(classesPermises(permise), true, permise);
  }
  for (const refusee of ['a"b', 'a<b', 'a\tb', 'a\u202Eb', 'é', null, 42]) {
    assert.equal(classesPermises(refusee), false, String(refusee));
  }
});

test('el() est celui du noyau, avec la table du site', () => {
  assert.match(lire('dom.js'), /export const \{ el, lier \} = creerGabarits\(\{ \.\.\.REGLES, class: classesPermises \}, insecables, /);
  // Hors du noyau, la page ne pose que six attributs écrits en toutes lettres ; aucun script du site ne crée d'élément.
  const poses = readdirSync(SITE).filter((nom) => nom.endsWith('.js'))
    .flatMap((nom) => [...lire(nom).matchAll(/\.setAttribute\(\s*([^,]+),/g)].map((m) => [nom, m[1].trim()]));
  assert.deepEqual([...new Set(poses.map(([, attribut]) => attribut))].sort(),
    ["'aria-current'", "'aria-disabled'", "'aria-expanded'", "'aria-invalid'", "'aria-label'", "'type'"]);
  const seulsA = (motif) => readdirSync(SITE).filter((nom) => nom.endsWith('.js') && motif.test(lire(nom)));
  assert.deepEqual(seulsA(/\.createElement(?:NS)?\(/), []);
  // Un texte n'entre dans la page que par el() et dire() : ni autre écriture de textContent, ni autre nœud texte.
  assert.deepEqual(seulsA(/\.textContent\s*=(?!=)|createTextNode\(/), ['dom.js']);
  assert.deepEqual(seulsA(/\.(?:innerText|nodeValue)\b|insertAdjacentText/), []);
});
