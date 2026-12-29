// Essais des motifs animés des affiches (site/animation.js et site/affiches.css), sans navigateur.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

import {
  GENRES_DES_MOTIFS, MOTIFS, REGLAGES_DE_MOTIF, classesDeMotif, descriptionDeLAffiche, estAncienne, motifDe, surveiller,
} from '../site/animation.js';
import { CATALOGUE, GENRES } from '../site/catalogue.js';
import { sceneDe } from '../site/scenes.js';

const lire = (nom) => readFileSync(new URL(`../site/${nom}`, import.meta.url), 'utf8').replaceAll('\r\n', '\n');
const CSS = lire('affiches.css').replace(/\/\*[\s\S]*?\*\//g, '');

test('le motif et ses réglages ne dépendent que de la fiche et de son identifiant', () => {
  for (const o of CATALOGUE) {
    assert.deepEqual(classesDeMotif(o), classesDeMotif({ ...o, genres: [...o.genres].reverse() }), o.id);
  }
  const fiche = { titre: 'Un titre', genres: ['policier'], annee: 2001, pays: [] };
  assert.deepEqual(classesDeMotif({ ...fiche, q: 'Q42' }), classesDeMotif({ ...fiche, q: 'Q42', titre: 'Un autre' }));
  // Deux films du même genre ne sont pas pour autant identiques.
  assert.ok(new Set(Array.from({ length: 40 }, (_, i) => classesDeMotif({ ...fiche, q: `Q${i}` }).join(' '))).size > 20);
});

test('chaque genre du catalogue mène à un motif ; le drame laisse décider l’année puis le pays', () => {
  const connus = new Set(GENRES_DES_MOTIFS.map(([g]) => g));
  assert.deepEqual(GENRES.filter((g) => g !== 'drame' && !connus.has(g)), []);
  for (const genre of GENRES) {
    assert.ok(Object.hasOwn(MOTIFS, motifDe({ genres: [genre] })), genre);
  }
  assert.equal(motifDe({ genres: ['drame', 'western'], annee: 1950 }), 'poussiere');
  assert.equal(motifDe({ genres: ['drame'], annee: 1950, pays: ['Japon'] }), 'grain');
  assert.equal(motifDe({ genres: ['drame'], annee: 2011, pays: ['Japon'] }), 'petales');
  assert.equal(motifDe({ genres: ['drame'], annee: 2011, pays: ['Iran'] }), 'reflets');
  assert.equal(motifDe({ genres: [], annee: null, pays: [] }), 'reflets');
  assert.equal(motifDe({}), 'reflets');
  assert.deepEqual([estAncienne({ annee: 1959 }), estAncienne({ annee: 1960 }), estAncienne({ annee: null })], [true, false, false]);
});

test('les genres du catalogue mènent à huit motifs au moins, et chaque affiche a sa description', () => {
  assert.ok(new Set(CATALOGUE.map(motifDe)).size >= 8);
  for (const o of CATALOGUE) {
    assert.match(descriptionDeLAffiche(o, sceneDe(o)), /^Affiche dessinée par le site : .+\.$/, o.id);
  }
});

test('affiches.css dessine chaque motif et chaque réglage', () => {
  const nombre = Object.keys(MOTIFS).length;
  assert.ok(nombre >= 8 && nombre <= 12);
  for (const motif of Object.keys(MOTIFS)) {
    assert.match(CSS, new RegExp(`\\.motif-${motif} \\.motif-a[ ,][^\\n]*--boucle: motif-`), motif);
  }
  for (const [nom, n] of Object.entries(REGLAGES_DE_MOTIF)) {
    for (let i = 0; i < n; i += 1) assert.match(CSS, new RegExp(`\\.${nom}-${i} \\{`), `${nom}-${i}`);
  }
});

test('les boucles n’animent que translate, scale, rotate et opacity, et partent de l’image fixe', () => {
  const images = [...CSS.matchAll(/@keyframes ([a-z-]+) \{ from \{([^}]*)\} \}/g)];
  assert.equal(images.length, CSS.split('@keyframes').length - 1);
  for (const [, nom, corps] of images) {
    assert.match(nom, /^motif-/, 'mouvement.js reconnaît les boucles à leur nom');
    for (const [, propriete, valeur] of corps.matchAll(/([a-z-]+): ([^;]+);/g)) {
      assert.ok(['translate', 'scale', 'rotate', 'opacity'].includes(propriete), `${nom} : ${propriete}`);
      assert.match(valeur, /var\(--mouvement\)/, nom);
    }
  }
  assert.doesNotMatch(CSS, /transition|url\(|gradient\(|@import/);
});

test('rien ne bouge hors de l’écran, ni quand on demande moins d’animations', () => {
  // Une seule règle lance les boucles : à l'écran ou sous le pointeur.
  const lancements = [...CSS.matchAll(/([^{}]+)\{[^{}]*\banimation: (?!none)/g)].map((m) => m[1].trim());
  assert.deepEqual(lancements, [':is(.affiche.a-l-ecran, .affiche:hover, .carte:hover .affiche) > .motif > span']);
  assert.match(CSS, /@media \(prefers-reduced-motion: reduce\) \{\s+\.motif > span \{ animation: none !important; \}/);
  assert.match(CSS, /:root\[data-mouvement='non'\] \.motif > span \{ animation: none !important; \}/);
});

test('l’affiche n’est marquée à l’écran que tant qu’elle y est ; sans observateur, rien ne casse', () => {
  const noeud = { classes: new Set(), classList: { toggle: (c, oui) => (oui ? noeud.classes.add(c) : noeud.classes.delete(c)) } };
  assert.equal(surveiller(noeud), noeud);
  let voir;
  globalThis.IntersectionObserver = class {
    constructor(f) { voir = f; }
    observe() {}
  };
  surveiller(noeud);
  voir([{ target: noeud, isIntersecting: true }]);
  assert.ok(noeud.classes.has('a-l-ecran'));
  voir([{ target: noeud, isIntersecting: false }]);
  assert.ok(!noeud.classes.has('a-l-ecran'));
  delete globalThis.IntersectionObserver;
});
