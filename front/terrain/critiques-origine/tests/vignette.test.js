// Essais des affiches typographiques (site/vignette.js) : la palette, la composition, les initiales et la taille
// du titre tirées du titre, le ton des genres, et les classes de dessin que la page pose à la place de tout style
// en ligne.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { CATALOGUE, GENRES } from '../site/catalogue.js';
import {
  COMPOSITIONS, ECARTS, NOMBRE_DE_TEINTES, ORIENTATIONS, PARTS, POSITIONS, TAILLES_DE_TITRE, TONS, TONS_DES_GENRES,
  classeDePart, classeDeTeinte, classeDeTitre, classeDeTon, classesDAffiche, empreinte, initiales, teinte,
  titreEnColonne,
} from '../site/vignette.js';

const CSS = readFileSync(path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'site', 'styles.css'),
  'utf8');

/** Vrai si la feuille de style a une règle pour cette classe (le sélecteur exact, suivi d'une accolade). */
function definie(classe) {
  return new RegExp(`\\.${classe} \\{`).test(CSS);
}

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

test('les initiales sautent les articles et les liaisons', () => {
  assert.equal(initiales('Le Voyage de Chihiro'), 'VC');
  assert.equal(initiales('Les Temps modernes'), 'TM');
  assert.equal(initiales('À bout de souffle'), 'BS');
  assert.equal(initiales('Le Fabuleux Destin d’Amélie Poulain'), 'FD');
  assert.equal(initiales('The Wire'), 'W');
  assert.equal(initiales('Parasite'), 'P');
  assert.equal(initiales('élan vital'), 'ÉV');
  // Un titre fait seulement de mots vides garde ses propres initiales.
  assert.equal(initiales('Le La'), 'LL');
});

test('chaque œuvre du catalogue a une ou deux initiales', () => {
  for (const o of CATALOGUE) {
    const i = initiales(o.titre);
    assert.ok(i.length >= 1 && Array.from(i).length <= 2, `${o.id} : ${i}`);
  }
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

test('la taille du titre d’une affiche baisse avec sa longueur et celle de son plus long mot', () => {
  assert.equal(TAILLES_DE_TITRE, 5);
  assert.equal(classeDeTitre('Dark'), 'affiche-titre-1');
  assert.equal(classeDeTitre('Parasite'), 'affiche-titre-2');
  assert.equal(classeDeTitre('Les Sept Samouraïs'), 'affiche-titre-3');
  assert.equal(classeDeTitre('Le Voleur de bicyclette'), 'affiche-titre-4');
  assert.equal(classeDeTitre('Le Fabuleux Destin d’Amélie Poulain'), 'affiche-titre-5');
  // Un titre court mais fait d'un seul long mot prend la taille de ce mot.
  assert.equal(classeDeTitre('Anticonstitutionnellement'), 'affiche-titre-5');
  // Un trait d'union est un endroit où couper la ligne.
  assert.equal(classeDeTitre('Science-fiction'), classeDeTitre('Science fiction'));
  assert.equal(classeDeTitre(''), 'affiche-titre-1');
  for (const o of CATALOGUE) {
    assert.match(classeDeTitre(o.titre), /^affiche-titre-[1-5]$/, o.id);
  }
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

test('les classes d’une affiche : six tirages stables, dans leurs bornes', () => {
  const motifs = [/^teinte-(?:[0-9]|[12][0-9]|3[0-5])$/, /^ecart-[0-5]$/, /^compo-(?:[0-9]|1[01])$/, /^pos-[0-3]$/,
    /^tour-[0-3]$/, /^affiche-titre-[1-5]$/];
  for (const o of CATALOGUE) {
    const classes = classesDAffiche(o.titre);
    assert.deepEqual(classes, classesDAffiche(o.titre), o.id);
    assert.equal(classes.length, motifs.length, o.id);
    classes.forEach((c, i) => assert.match(c, motifs[i], `${o.id} : ${c}`));
    assert.equal(classes[0], classeDeTeinte(o.titre));
    assert.equal(classes[5], classeDeTitre(o.titre));
  }
});

test('les affiches du catalogue sont variées : compositions, palettes et mises en page', () => {
  const tirages = CATALOGUE.map((o) => classesDAffiche(o.titre));
  const compter = (i) => {
    const n = new Map();
    for (const t of tirages) {
      n.set(t[i], (n.get(t[i]) ?? 0) + 1);
    }
    return n;
  };
  const compositions = compter(2);
  // Au moins dix des douze compositions servent, et aucune ne revient sur plus d'une affiche sur six.
  assert.ok(compositions.size >= 10, `${compositions.size} compositions`);
  assert.ok(Math.max(...compositions.values()) <= Math.ceil(CATALOGUE.length / 6), [...compositions].join(' '));
  assert.ok(compter(0).size >= CATALOGUE.length / 2, 'teintes');
  assert.ok(compter(1).size === ECARTS.length, 'écarts');
  // Deux œuvres n'ont presque jamais la même affiche : composition, position et orientation ensemble.
  assert.ok(new Set(tirages.map((t) => t.slice(0, 5).join(' '))).size === CATALOGUE.length);
  assert.ok(new Set(tirages.map((t) => t.slice(2, 5).join(' '))).size >= CATALOGUE.length - 3);
});

test('un titre original en chinois, japonais ou coréen se compose en colonne, les autres non', () => {
  for (const colonne of ['羅生門', '東京物語', '七人の侍', '火垂るの墓', '花樣年華', 'カウボーイビバップ', '기생충', '킹덤']) {
    assert.equal(titreEnColonne(colonne), true, colonne);
  }
  for (const ligne of ['Vertigo', 'Летят журавли', 'وقائع سنين الجمر', 'جدایی نادر از سیمین', 'পথের পাঁচালী', 'लगान',
    '']) {
    assert.equal(titreEnColonne(ligne), false, ligne);
  }
});

test('chaque genre du catalogue a son ton, choisi et non tiré au hasard ; un genre nouveau en reçoit un', () => {
  assert.deepEqual(Object.keys(TONS_DES_GENRES).sort(), [...GENRES].sort());
  for (const g of GENRES) {
    assert.ok(TONS.includes(TONS_DES_GENRES[g]), g);
    assert.equal(classeDeTon(g), `ton-${TONS_DES_GENRES[g]}`);
  }
  // Tous les tons servent.
  assert.equal(new Set(Object.values(TONS_DES_GENRES)).size, TONS.length);
  assert.match(classeDeTon('péplum'), new RegExp(`^ton-(?:${TONS.join('|')})$`));
  assert.equal(classeDeTon('péplum'), classeDeTon('péplum'));
  // Un nom hérité d'Object ne passe pas pour un genre connu.
  assert.match(classeDeTon('constructor'), new RegExp(`^ton-(?:${TONS.join('|')})$`));
});

test('styles.css définit chaque classe de dessin que vignette.js peut rendre', () => {
  for (let n = 0; n < NOMBRE_DE_TEINTES; n += 1) {
    assert.ok(definie(`teinte-${n}`), `teinte-${n}`);
  }
  ECARTS.forEach((ecart, n) => assert.match(CSS, new RegExp(`\\.ecart-${n} \\{ --ecart: ${ecart}; \\}`)));
  for (let n = 0; n < COMPOSITIONS; n += 1) {
    assert.ok(definie(`compo-${n}`), `compo-${n}`);
  }
  for (let n = 0; n < POSITIONS; n += 1) {
    assert.match(CSS, new RegExp(`\\.pos-${n} \\{ --x: [0-9]+%; --y: [0-9]+%; \\}`));
  }
  for (let n = 0; n < ORIENTATIONS; n += 1) {
    assert.match(CSS, new RegExp(`\\.tour-${n} \\{ --angle: -?[0-9]+deg; \\}`));
  }
  for (const ton of TONS) {
    assert.ok(definie(`ton-${ton}`), `ton-${ton}`);
  }
  for (let n = 1; n <= TAILLES_DE_TITRE; n += 1) {
    assert.ok(definie(`affiche-titre-${n}`), `affiche-titre-${n}`);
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
