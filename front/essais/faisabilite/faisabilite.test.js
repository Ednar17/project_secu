// Les deux études de faisabilité (faisabilite/) : assez d'essais pour croire leurs chiffres, pas pour s'en servir en ligne.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { ecrireHtml } from '../../faisabilite/ecrire-html.js';
import { fautes, lireLesRegles } from '../../faisabilite/regles-du-langage.js';
import { el } from '../../noyau/noyau.js';
import { creerFauxDom } from '../../outils/faux-dom.js';

/** Joue `action` avec un faux document en place. */
function dansUnFauxDocument(action) {
  const retirer = creerFauxDom().installer();
  try {
    return action();
  } finally {
    retirer();
  }
}

test('ce que el() construit s’écrit en HTML', () => dansUnFauxDocument(() => {
  const page = el('section', { classe: 'une', 'aria-label': 'L’actu "du jour" & co' }, [
    el('h2', { texte: 'Prix < 3 €' }), el('a', { href: 'https://exemple.test/?a=1&b=2', texte: 'Lire' }), el('br'),
    el('input', { type: 'checkbox', disabled: true }), null, el('p'),
  ]);
  assert.equal(ecrireHtml(page), '<section class="une" aria-label="L’actu &quot;du jour&quot; &amp; co"><h2>Prix &lt; 3 €</h2>'
    + '<a href="https://exemple.test/?a=1&amp;b=2">Lire</a><br><input type="checkbox" disabled><p></p></section>');
}));

test('des chevrons et des guillemets restent du texte, dans la page comme dans un attribut', () => dansUnFauxDocument(() => {
  assert.equal(ecrireHtml(el('p', { title: '<b> "a" & b', texte: '<b> "a" & b' })), '<p title="&lt;b&gt; &quot;a&quot; &amp; b">&lt;b&gt; "a" &amp; b</p>');
  const script = document.createElement('script');
  script.append('const a = "</script><img src=x>";');
  assert.throws(() => ecrireHtml(script), /script/);
}));

const BORDEREAU = [
  'format\t2',
  'route\tPOST /critiques\toeuvre:Ref<Oeuvre>,note:Int<1..10>,texte:Text<3..12>,divulgache:Bool\tRef<Critique>\tconnecte',
  'route\tGET /oeuvres\t-\tList<Oeuvre>\tanonyme',
].join('\n');
const BONNE = Object.freeze({ oeuvre: '6f1c2d1e-0000-4000-8000-000000000000', note: 7, texte: 'Un beau film', divulgache: false });

test('D1 : le bordereau du langage devient des règles pour la page', () => {
  const regles = lireLesRegles(BORDEREAU);
  assert.deepEqual(Object.keys(regles), ['POST /critiques', 'GET /oeuvres']);
  assert.deepEqual(regles['POST /critiques'].note, { type: 'Int', min: 1, max: 10 });
  assert.deepEqual(regles['GET /oeuvres'], {});
  assert.throws(() => lireLesRegles(BORDEREAU.replace('\t2', '\t3')), /Format/);
  assert.throws(() => lireLesRegles(BORDEREAU.replace('Bool', 'Date')), /Date/);
});

test('D1 : une saisie est jugée champ par champ, aux bornes près', () => {
  const champs = lireLesRegles(BORDEREAU)['POST /critiques'];
  const juger = (retouche) => fautes({ ...BONNE, ...retouche }, champs);
  assert.deepEqual([juger({}), juger({ note: 1 }), juger({ note: 10 }), juger({ texte: 'été' })], [[], [], [], []]);
  for (const note of [0, 11, 7.5, '7', NaN, null]) {
    assert.deepEqual(juger({ note }), ['note'], String(note));
  }
  // Un emoji compte pour un caractère, comme dans le langage.
  assert.deepEqual([juger({ texte: '\u{1F39E}'.repeat(12) }), juger({ texte: '\u{1F39E}'.repeat(13) }), juger({ texte: 'ab' })], [[], ['texte'], ['texte']]);
  assert.deepEqual([juger({ oeuvre: 'x' }), juger({ divulgache: 1 }), juger({ note: 0, texte: '' })], [['oeuvre'], ['divulgache'], ['note', 'texte']]);
  const { note, ...sansNote } = BONNE;
  assert.deepEqual([juger({ enPlus: 1 }), fautes(sansNote, champs), fautes(null, champs), fautes([], champs)], [['corps'], ['corps'], ['corps'], ['corps']]);
  assert.equal(note, 7);
});
