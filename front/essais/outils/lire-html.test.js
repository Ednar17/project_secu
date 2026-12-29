// Un vrai index.html s'ouvre dans le faux DOM : les essais d'un site partent de sa vraie page, pas d'une page refaite à la
// main qui finirait par ne plus lui ressembler. Le lecteur est volontairement strict : ce qu'il ne comprend pas, il le dit.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';

import { creerFauxDom, enTexte } from '../../outils/faux-dom.js';
import { ouvrirLaPage } from '../../outils/lire-html.js';
import { VERSIONS } from '../../outils/terrain.js';

function ouvrir(corps, options) {
  const dom = creerFauxDom(options);
  ouvrirLaPage(dom.document, `<!doctype html>\n<html lang="fr"><head><title>Un &amp; deux</title></head><body>${corps}</body></html>`);
  return dom.document;
}

test('éléments, attributs, textes et commentaires, chacun à sa place', () => {
  const document = ouvrir('<p class="a b" id=x hidden>Un <b>mot</b> &laquo;&nbsp;cité&nbsp;&raquo; &#233; &#xE9;</p><!-- rien --><br><input type=\'text\' value="a>b">');
  assert.equal(document.title, 'Un & deux');
  assert.equal(document.documentElement.lang, 'fr');
  const [p, commentaire, br, champ] = document.body.childNodes;
  assert.deepEqual([p.className, p.id, p.hidden, p.textContent], ['a b', 'x', true, 'Un mot «\u00a0cité\u00a0» é é']);
  assert.deepEqual([commentaire.nodeName, br.nodeName, br.childNodes.length, champ.value], ['#comment', 'BR', 0, 'a>b']);
});

test('un script, un style ou un noscript ne donnent qu’un texte ; un dessin garde son espace de noms', () => {
  const document = ouvrir('<script type="module">if (a < b) { }</script><noscript><p>Sans script</p></noscript>'
    + '<svg viewBox="0 0 1 1"><path d="M0 0"/><g></g></svg><i></i>');
  const [script, sans, dessin, i] = document.body.childNodes;
  assert.deepEqual([script.textContent, sans.children.length], ['if (a < b) { }', 0]);
  assert.deepEqual([dessin.namespaceURI, dessin.getAttribute('viewBox'), dessin.childNodes.length],
    ['http://www.w3.org/2000/svg', '0 0 1 1', 2]);
  assert.equal(i.namespaceURI, 'http://www.w3.org/1999/xhtml');
});

test('ce qui n’est pas compris est refusé : balise mal fermée, entité inconnue, style ou gestionnaire en ligne', () => {
  for (const [corps, message] of [['<p>a</b>', /fermée/], ['<p>a', /fermée/], ['&bidule;', /Entité/], ['a & b', /Entité/],
    ['<p style="color: red">', /Puits/], ['<p onclick="x()">', /Puits/], ['<p <b>', /Balise/]]) {
    assert.throws(() => ouvrir(corps), message, corps);
  }
});

test('l’indentation du fichier ne compte pas dans la comparaison, un blanc écrit exprès si', () => {
  const document = ouvrir('\n  <ul>\n    <li>Un\n      deux</li>\n  </ul>\n  <p><b>a</b> <i>b</i></p>\n');
  assert.equal(enTexte(document.body), '<body>\n  <ul>\n    <li>\n      "Un deux"\n  <p>\n    <b>\n      "a"\n    " "\n    <i>\n      "b"\n');
});

test('la vraie page des trois versions du terrain s’ouvre, avec ce dont app.js a besoin', () => {
  for (const dossier of Object.values(VERSIONS)) {
    const { document } = creerFauxDom();
    ouvrirLaPage(document, readFileSync(path.join(dossier, 'index.html'), 'utf8'));
    assert.equal(document.getElementById('vue').localName, 'main');
    assert.equal(document.querySelectorAll('.navigation a[data-lien]').length, 3);
    assert.match(document.getElementById('bouton-theme').textContent, /Thème/);
  }
});
