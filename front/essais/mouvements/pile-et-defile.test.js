// La pile, le défilé, le choix : ce que les feuilles promettent quand le navigateur sait moins, ou que la personne veut moins.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const lire = (nom) => readFileSync(new URL(`../../mouvements/${nom}`, import.meta.url), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '').replace(/\s+/g, ' ');
const DEFILEMENT = lire('defilement.css');
const ELEMENTS = lire('elements.css');

/** Le contenu du premier bloc qui commence par `tete`. */
function bloc(texte, tete) {
  const debut = texte.indexOf(tete);
  assert.ok(debut >= 0, tete);
  let [fin, niveau] = [texte.indexOf('{', debut), 0];
  do {
    niveau += { '{': 1, '}': -1 }[texte[fin]] ?? 0;
    fin += 1;
  } while (niveau > 0);
  return texte.slice(debut, fin);
}

test('la pile ne colle que si l’écran est assez haut, et une carte où entre le clavier repasse dessus', () => {
  const haut = bloc(DEFILEMENT, '@media screen and (height >= 34rem)');
  assert.match(haut, /position: sticky/);
  assert.match(haut, /\.pile > :focus-within \{ z-index: 1; \}/);
  assert.doesNotMatch(bloc(DEFILEMENT, '.pile {'), /sticky|animation/);
});

test('le défilé ne perd sa barre de défilement que là où des points et des boutons la remplacent', () => {
  const points = bloc(DEFILEMENT, '@supports (scroll-marker-group: after)');
  assert.match(points, /\.defile \{ scroll-marker-group: after; scrollbar-width: none; \}/);
  assert.match(bloc(DEFILEMENT, '.defile {'), /scrollbar-width: thin/);
  assert.match(points, /content: '' \/ attr\(data-nom\)/, 'un point a un nom');
  for (const sens of ['inline-start', 'inline-end']) {
    assert.match(points, new RegExp(`::scroll-button\\(${sens}\\) \\{ grid-area: [^;]+; content: '.' / '(?:Précédent|Suivant)'`), sens);
  }
});

test('le défilé ne glisse tout seul que si le mouvement est voulu', () => {
  const regles = [...DEFILEMENT.matchAll(/([^{}]*)\{ scroll-behavior: smooth; \}/g)].map(([, qui]) => qui.trim());
  assert.deepEqual(regles, [":root:not([data-mouvement='non']) .defile", ":root[data-mouvement='oui'] .defile"]);
  assert.match(bloc(DEFILEMENT, '@media (prefers-reduced-motion: no-preference)'), /:root:not\(\[data-mouvement='non'\]\) \.defile/);
});

test('le choix : la réponse se voit sans pastille ; elle ne perd son fond que si la pastille est là', () => {
  assert.match(ELEMENTS, /\.choix > label:has\(:checked\) \{ background-color: var\(--couleur-accent\)/);
  assert.match(ELEMENTS, /\.choix > \.choix-pastille:not\(\[hidden\]\) ~ label:has\(:checked\) \{ background-color: transparent; \}/);
  assert.doesNotMatch(bloc(ELEMENTS, '.choix input {'), /display: none|visibility/, 'le lecteur d’écran le trouve encore');
});

for (const [fichier, defauts] of [['deployer.js', ['trajet', 'entree']]]) {
  test(`${fichier} : ses durées sont celles des jetons`, () => {
    const jetons = lire('jetons.css');
    const ms = [...readFileSync(new URL(`../../mouvements/${fichier}`, import.meta.url), 'utf8').matchAll(/duree = (\d+)/g)].map(([, n]) => n);
    assert.deepEqual(ms, defauts.map((nom) => new RegExp(`--duree-${nom}: calc\\((\\d+)ms`).exec(jetons)[1]));
  });
}
