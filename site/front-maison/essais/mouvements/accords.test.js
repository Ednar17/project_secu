// JavaScript ne sait pas lire une durée calculée dans une variable CSS : les mêmes valeurs sont donc écrites aux deux endroits. Cet
// essai les tient d'accord, et la feuille des passages aussi, pour le site qui n'a pas chargé les jetons.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const lire = (nom) => readFileSync(new URL(`../../${nom}`, import.meta.url), 'utf8');
const jetons = lire('mouvements/jetons.css');
const duree = (nom) => Number(new RegExp(`--duree-${nom}: calc\\((\\d+)ms`).exec(jetons)[1]);
const courbe = (nom) => new RegExp(`--courbe-${nom}: (cubic-bezier\\([^)]+\\))`).exec(jetons)[1];

for (const [fichier, nom] of [['transitions/glisser.js', 'trajet'], ['transitions/voyager.js', 'trajet'], ['mouvements/sortir.js', 'sortie']]) {
  test(`${fichier} : la durée et la courbe de « ${nom} »`, () => {
    const [, ms, trace] = /duree = (\d+), courbe = '([^']+)'/.exec(lire(fichier));
    assert.deepEqual([Number(ms), trace], [duree(nom), courbe(nom)]);
  });
}

test('transitions.css : seule, elle a les valeurs des jetons', () => {
  const feuille = lire('transitions/transitions.css');
  assert.ok(feuille.includes(`var(--duree-entree, ${duree('entree')}ms)`));
  assert.ok(feuille.includes(`var(--duree-trajet, ${duree('trajet')}ms)`));
  assert.ok(feuille.includes(`var(--courbe-trajet, ${courbe('trajet')})`));
});
