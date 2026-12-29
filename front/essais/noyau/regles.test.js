// Les règles, sans DOM : qui entre, qui n'entre pas.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';

import { ELEMENTS, REGLES, adressePermise, creerControle } from '../../noyau/regles.js';
import { epurerJs } from '../../outils/epurer.js';
import { ADRESSES_HONNETES, ADRESSES_REFUSEES } from '../commun/adresses.js';

const NOYAU = new URL('../../noyau/', import.meta.url);
const controler = (nom, valeur, regles) => creerControle(regles)(nom, valeur);

test('les adresses : relatives ou en https, rien d’autre', () => {
  for (const a of ADRESSES_HONNETES) {
    assert.equal(adressePermise(a), true, JSON.stringify(a));
  }
  for (const a of ADRESSES_REFUSEES) {
    assert.equal(adressePermise(a), false, JSON.stringify(a));
  }
});

test('les éléments : ni script, ni cadre, ni ce qui agit sur toute la page', () => {
  for (const nom of ['script', 'style', 'iframe', 'frame', 'frameset', 'object', 'embed', 'applet', 'base', 'link', 'meta',
    'template', 'noscript', 'svg', 'math', 'portal', 'fencedframe', 'title', 'head', 'body', 'html', 'SCRIPT', 'x-widget', '']) {
    assert.equal(ELEMENTS.has(nom), false, nom);
  }
  for (const nom of ['a', 'article', 'button', 'dialog', 'h1', 'input', 'li', 'option', 'table', 'textarea', 'time', 'ul']) {
    assert.equal(ELEMENTS.has(nom), true, nom);
  }
});

test('les attributs : une liste blanche, et des noms refusés quoi qu’un site inscrive dans la sienne', () => {
  // Un gestionnaire, un style, une adresse qui envoie des données : jamais. Une majuscule, un deux-points, un espace : le
  // navigateur lirait un autre nom que celui qu'on a contrôlé, donc jamais non plus.
  for (const nom of ['onclick', 'onmouseover', 'on', 'style', 'srcdoc', 'srcset', 'action', 'formaction', 'ping', 'attributionsrc',
    'is', 'onClick', 'STYLE', 'Href', 'xlink:href', 'hr ef', 'a\n', '', '-a', 'data-', 'aria-*', '__proto__', 'toString']) {
    assert.throws(() => controler(nom, 'x', REGLES), /non permis/, JSON.stringify(nom));
    const laxistes = Object.fromEntries([nom, nom.toLowerCase(), nom.trim()].map((n) => [n, /./s]));
    assert.throws(() => controler(nom, 'x', laxistes), /non permis/, `inscrit par le site : ${JSON.stringify(nom)}`);
  }
  // Hors de la liste, tout simplement ; un nom que tout objet possède (function Object() { [native code] }) n'y est pas par accident.
  for (const nom of ['inconnu', 'content', 'http-equiv', 'sizes', 'xmlns', 'accesskey', 'constructor']) {
    assert.throws(() => controler(nom, 'x', REGLES), /non permis/, nom);
    controler(nom, 'x', { [nom]: /./s });
  }
});

test('les valeurs : chaque attribut a la forme attendue, et une valeur refusée n’est pas recopiée', () => {
  const permises = [['id', 'champ-1'], ['aria-labelledby', 'a b-2'], ['title', 'L’été, « déjà » <b>'], ['tabindex', '-1'],
    ['hidden', ''], ['aria-expanded', 'true'], ['data-section', 'monde'], ['href', '#/a'], ['min', '1870'], ['min', '2026-12-22'],
    ['type', 'search'], ['target', '_blank'], ['dir', 'auto'], ['label', 'Décembre 2026']];
  for (const [nom, valeur] of permises) {
    controler(nom, valeur, REGLES);
  }
  for (const [nom, valeur] of [['id', '1a'], ['id', 'a<b'], ['id', ''], ['title', 'a\u0000secret'], ['title', 'a\nsecret'], ['tabindex', 'secret'],
    ['hidden', 'secret'], ['href', 'javascript:secret'], ['src', 'data:secret'], ['target', 'secret'], ['title', 12]]) {
    assert.throws(() => controler(nom, valeur, REGLES), (e) => /refusée/.test(e.message) && !e.message.includes('secret'), nom);
  }
});

test('une adresse reste contrôlée même si la règle du site est trop large', () => {
  for (const nom of ['href', 'src', 'cite', 'poster', 'data', 'manifest', 'background', 'longdesc']) {
    assert.throws(() => controler(nom, 'javascript:x', { [nom]: /./s }), /refusée/, nom);
    controler(nom, '#/a', { [nom]: /./s });
  }
});

test('un site peut resserrer : liste fermée, motif ou fonction', () => {
  const regles = { type: ['button', 'submit'], name: /^[a-z]+$/, href: (v) => v.startsWith('#/') };
  controler('type', 'button', regles);
  controler('name', 'note', regles);
  controler('href', '#/x', regles);
  for (const [nom, valeur] of [['type', 'image'], ['name', 'Note'], ['href', 'https://exemple.test/']]) {
    assert.throws(() => controler(nom, valeur, regles), /refusée/, nom);
  }
  assert.throws(() => controler('title', 'x', regles), /non permis/);
});

test('le noyau n’emploie aucun puits interdit et n’importe que lui-même', () => {
  const fichiers = readdirSync(NOYAU).filter((n) => n.endsWith('.js'));
  assert.ok(fichiers.length >= 2);
  const INTERDITS = ['innerHTML', 'outerHTML', 'insertAdjacentHTML', 'setHTMLUnsafe', 'parseFromString', 'createContextualFragment',
    'document.write', 'eval(', 'Function(', 'setTimeout', 'setInterval', '.style', 'cssText', 'srcdoc =', 'import(', 'fetch(',
    'localStorage', 'sessionStorage', 'cookie', 'postMessage', 'createPolicy'];
  for (const nom of fichiers) {
    const code = epurerJs(readFileSync(new URL(nom, NOYAU), 'utf8'));
    for (const mot of INTERDITS) {
      assert.ok(!code.includes(mot), `${nom} contient ${mot}`);
    }
    for (const [, source] of code.matchAll(/from '([^']+)'/g)) {
      assert.match(source, /^\.\/[a-z-]+\.js$/, `${nom} importe ${source}`);
    }
  }
});
