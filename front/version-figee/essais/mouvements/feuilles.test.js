// Les feuilles de mouvements tiennent les conventions : un seul robinet, un seul calque, et rien que des jetons connus.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';

const DOSSIER = new URL('../../mouvements/', import.meta.url);
const FEUILLES = readdirSync(DOSSIER).filter((nom) => nom.endsWith('.css'))
  .map((nom) => [nom, readFileSync(new URL(nom, DOSSIER), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '')]);
const jetons = FEUILLES.find(([nom]) => nom === 'jetons.css')[1];
const DEFINIS = new Set([...jetons.matchAll(/(--[a-z\d-]+)\s*:/g)].map(([, nom]) => nom));

test('chaque durée et chaque distance de mouvement des jetons passe par le robinet', () => {
  for (const [, nom, valeur] of jetons.matchAll(/(--(?:duree|pas)-[a-z\d-]+)\s*:\s*([^;]+);/g)) {
    assert.match(valeur, /var\(--mouvement\)/, nom);
  }
});

for (const [nom, texte] of FEUILLES) {
  test(`${nom} : l’ordre des calques en tête, pas de « !important », pas de « will-change »`, () => {
    assert.match(texte.trimStart(), /^@layer nervure\.jetons, nervure\.mouvements, nervure\.demonstration;/);
    assert.doesNotMatch(texte, /!important|will-change/);
  });

  if (nom !== 'jetons.css') {
    test(`${nom} : aucune durée ni couleur écrite à la main, aucun jeton inconnu`, () => {
      assert.doesNotMatch(texte, /(?<![\w-])\d*\.?\d+m?s\b/, 'une durée se prend dans les jetons');
      assert.doesNotMatch(texte, /#[\da-f]{3,8}\b(?=[^{]*[;}])|\brgb\(|\bhsl\(/i, 'une couleur se prend dans les jetons');
      const locaux = new Set([...texte.matchAll(/(--[a-z\d-]+)\s*:/g)].map(([, n]) => n));
      for (const [, lu, suite] of texte.matchAll(/var\(\s*(--[a-z\d-]+)\s*([,)])/g)) {
        assert.ok(DEFINIS.has(lu) || locaux.has(lu) || suite === ',', `${lu} n’est défini nulle part`);
      }
    });
  }
}
