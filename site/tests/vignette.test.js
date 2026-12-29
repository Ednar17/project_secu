// Essais de la teinte et des parts (site/vignette.js) : les classes que la page pose à la place de tout style en ligne.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { CATALOGUE } from '../site/catalogue.js';
import {
  NOMBRE_DE_TEINTES, PARTS, classeDePart, classeDeTeinte, empreinte, teinte,
} from '../site/vignette.js';

const CSS = readFileSync(path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'site', 'styles.css'),
  'utf8');

/** Vrai si la feuille de style a une règle pour cette classe (le sélecteur exact, suivi d'une accolade). */
function definie(classe) {
  return new RegExp(`\\.${classe} \\{`).test(CSS);
}

test('les teintes ne changent pas quand le code change : l’empreinte de trois mille titres inventés', () => {
  const toutes = createHash('sha256');
  for (let i = 0; i < 3000; i += 1) toutes.update(classeDeTeinte(`Film ${i}`));
  assert.equal(toutes.digest('hex').slice(0, 16), 'b5bfbb5b42a79ff8');
});

test('la teinte est stable et dans le cercle', () => {
  assert.equal(teinte('Parasite'), teinte('Parasite'));
  assert.equal(empreinte(''), 0x811c9dc5);
  for (const o of CATALOGUE) {
    const t = teinte(o.titre);
    assert.ok(Number.isInteger(t) && t >= 0 && t < 360, o.id);
  }
  // Des titres différents ne donnent pas tous la même couleur.
  assert.ok(new Set(CATALOGUE.map((o) => teinte(o.titre))).size > CATALOGUE.length / 2);
});

test('la classe de teinte suit la teinte du titre, par pas de 10 degrés', () => {
  assert.equal(NOMBRE_DE_TEINTES, 36);
  for (const o of CATALOGUE) {
    const classe = classeDeTeinte(o.titre);
    const n = Number(classe.replace('teinte-', ''));
    assert.match(classe, /^teinte-(?:[0-9]|[12][0-9]|3[0-5])$/, o.id);
    // L'arrondi au pas le plus proche, 355 degrés et plus revenant à 0.
    const ecart = Math.abs(((teinte(o.titre) - n * 10 + 540) % 360) - 180);
    assert.ok(ecart <= 5, `${o.id} : ${teinte(o.titre)} degrés, ${classe}`);
  }
  assert.equal(classeDeTeinte('Parasite'), classeDeTeinte('Parasite'));
  assert.ok(new Set(CATALOGUE.map((o) => classeDeTeinte(o.titre))).size > CATALOGUE.length / 3);
});

test('la classe d’une part est ramenée entre part-0 et part-100', () => {
  assert.equal(PARTS, 100);
  assert.equal(classeDePart(0), 'part-0');
  assert.equal(classeDePart(1), 'part-100');
  assert.equal(classeDePart(0.736), 'part-74');
  assert.equal(classeDePart(0.005), 'part-1');
  assert.equal(classeDePart(-2), 'part-0');
  assert.equal(classeDePart(7.4), 'part-100');
  for (const rien of [NaN, Infinity, -Infinity, null, undefined, '0.5']) {
    assert.equal(classeDePart(rien), 'part-0', String(rien));
  }
});

test('styles.css définit chaque classe de dessin que vignette.js peut rendre', () => {
  for (let n = 0; n < NOMBRE_DE_TEINTES; n += 1) {
    assert.ok(definie(`teinte-${n}`), `teinte-${n}`);
  }
  for (let n = 0; n <= PARTS; n += 1) {
    assert.ok(definie(`part-${n}`), `part-${n}`);
    // La part posée vaut bien n centièmes.
    const valeur = CSS.match(new RegExp(`\\.part-${n} \\{ --part: ([0-9.]+); \\}`));
    assert.ok(valeur && Math.abs(Number(valeur[1]) - n / 100) < 1e-9, `part-${n}`);
  }
  for (let n = 0; n < NOMBRE_DE_TEINTES; n += 1) {
    assert.match(CSS, new RegExp(`\\.teinte-${n} \\{ --teinte: ${n * 10}; \\}`));
  }
});
