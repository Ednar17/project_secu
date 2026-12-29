// Essais du SQL de chargement (outils/oeuvres-en-sql.js). Aucune base : le texte produit est relu par un petit lecteur de PostgreSQL
// écrit ici (littéraux '…' et E'…', nombres, booléens), qui refuse tout ce qu'il ne connaît pas, puis comparé aux fiches.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { COLONNES, depuisLEchantillon, ligneDe, litteral, oeuvresDuSite, sqlDesOeuvres } from '../outils/oeuvres-en-sql.js';
import { qDeUuid } from '../outils/langage/references.js';
import { CATALOGUE } from '../site/catalogue.js';
import { PAGES_DES_OEUVRES } from '../site/source.js';

const RACINE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const OUTIL = path.join(RACINE, 'outils', 'oeuvres-en-sql.js');

/** Coupe un SQL en jetons ; un texte devient { texte }. Une barre oblique inverse dans un littéral simple est une faute : son sens dépend d'un réglage. */
function jetons(sql) {
  const lus = [];
  const forme = /\s+|--[^\n]*\n|(E?)'((?:[^'\\]|''|\\(?:\\|u[0-9a-f]{4}|U[0-9a-f]{8}))*)'|"(\w+)"|(\w+)|([(),;.])/y;
  while (forme.lastIndex < sql.length) {
    const ou = forme.lastIndex;
    const m = forme.exec(sql);
    assert.ok(m, `rien de connu à la position ${ou}`);
    if (m[2] !== undefined) {
      assert.ok(m[1] === 'E' || !m[2].includes('\\'), 'barre oblique inverse hors de E\'…\'');
      lus.push({ texte: m[2].replace(/''|\\\\|\\u(.{4})|\\U(.{8})/g, (tout, court, long) => (tout === "''" ? "'" : tout === '\\\\' ? '\\'
        : String.fromCodePoint(parseInt(court ?? long, 16)))) });
    } else if (m[3] !== undefined || m[4] !== undefined || m[5] !== undefined) {
      lus.push(m[3] === undefined ? m[4] ?? m[5] : `"${m[3]}"`);
    }
  }
  return lus;
}

/** Les lignes que le SQL insère ; tout ce qui n'est pas exactement la commande attendue fait échouer l'essai. */
function relire(sql) {
  const lus = jetons(sql);
  const prendre = (...attendus) => attendus.forEach((a) => assert.deepEqual(lus.shift(), a));
  const colonnes = Object.keys(COLONNES);
  prendre('BEGIN', ';', 'INSERT', 'INTO', '"public"', '.', '"Oeuvre"', '(', ...colonnes.flatMap((c, i) => (i === 0 ? [`"${c}"`] : [',', `"${c}"`])), ')', 'VALUES');
  const lignes = [];
  do {
    prendre('(');
    lignes.push(Object.fromEntries(colonnes.map((c, i) => {
      if (i > 0) {
        prendre(',');
      }
      const v = lus.shift();
      return [c, typeof v === 'object' ? v.texte : v === 'true' || v === 'false' ? v === 'true' : /^\d+$/.test(v) ? Number(v) : assert.fail(v)];
    })));
    prendre(')');
  } while (lus[0] === ',' && lus.shift());
  prendre('ON', 'CONFLICT', '(', '"id"', ')', 'DO', 'NOTHING', ';', 'COMMIT', ';');
  assert.deepEqual(lus, [], 'rien après');
  return lignes;
}

const fiche = (plus = {}) => ({ ...CATALOGUE[0], ...plus });

test('l’outil écrit les 43 œuvres, et rien d’autre qu’une insertion rejouable', () => {
  const { status, stdout, stderr } = spawnSync(process.execPath, [OUTIL], { encoding: 'utf8' });
  assert.deepEqual([status, stderr], [0, '']);
  assert.equal(stdout, sqlDesOeuvres(CATALOGUE), 'le même texte à chaque fois');
  assert.match(stdout, /^[\n -~]*$/, 'de l’ASCII seulement');
  const lignes = relire(stdout);
  assert.equal(lignes.length, 43);
  assert.equal(new Set(lignes.map((l) => l.id)).size, 43);
  assert.deepEqual(lignes, CATALOGUE.map(ligneDe));
  assert.deepEqual(lignes.map((l) => qDeUuid(l.id)), CATALOGUE.map((o) => o.wikidata));
});

test('rejoué, il ne double ni ne change rien', () => {
  // La table d'une base, réduite à sa clé : ON CONFLICT ("id") DO NOTHING garde la ligne déjà là. Le vrai rejeu, sur PostgreSQL, reste à faire.
  const table = new Map();
  const jouer = (sql) => relire(sql).forEach((l) => table.has(l.id) || table.set(l.id, l));
  jouer(sqlDesOeuvres(CATALOGUE));
  const avant = structuredClone([...table]);
  jouer(sqlDesOeuvres(CATALOGUE));
  assert.equal(table.size, 43);
  assert.deepEqual([...table], avant);
});

test('un 0 pour ce qu’on ne sait pas, et les listes en un texte', () => {
  const de = (id) => ligneDe(CATALOGUE.find((o) => o.id === id));
  assert.equal(de('pather-panchali').duree, 0);
  assert.deepEqual([de('parasite').annee_fin, de('parasite').saisons, de('parasite').serie], [0, 0, false]);
  assert.deepEqual([de('dark').annee_fin, de('dark').saisons, de('dark').serie, de('dark').auteurs], [2020, 3, true, 'Baran bo Odar, Jantje Friese']);
});

test('un texte hostile reste un texte', () => {
  const hostiles = ["L'Été", "'); DROP TABLE \"Oeuvre\"; --", "''", "'", "\\'; DROP TABLE x; --", '\\', "\\\\'", "E'\\u0027", '$$ ; $$', '/* */ --', ':titre :\'titre\'', '%s {0}',
    'a\nCOMMIT;\nb', '\\.\n\\! dir', '\t\r\u0008\u001B[2J', '\u202Etxt', '\u02BC\uFF07\u2019', '\u00BF\u5C27', '🎬 \u{10FFFF}'];
  for (const hostile of hostiles) {
    const lignes = relire(sqlDesOeuvres([fiche({ titre: hostile, resume: hostile, genres: [hostile.replaceAll(',', '')] }), CATALOGUE[1]]));
    assert.equal(lignes.length, 2);
    assert.deepEqual([lignes[0].titre, lignes[0].resume], [hostile, hostile]);
    assert.deepEqual(lignes[1], ligneDe(CATALOGUE[1]));
  }
  assert.equal(litteral("L'Été"), "E'L''\\u00c9t\\u00e9'");
  assert.equal(litteral("aujourd'hui"), "'aujourd''hui'");
});

test('une fiche que la table refuserait arrête tout : aucun SQL', () => {
  const fausses = [{ titre: '' }, { titre: 'x'.repeat(301) }, { titre: 'a\0b' }, { titre: '\uD800' }, { titre: null }, { annee: 1869 }, { annee: '1936' },
    { annee: 1936.5 }, { annee: null }, { duree: 1001 }, { duree: -1 }, { saisons: 101 }, { resume: 'x'.repeat(601) }, { auteurs: ['Un, deux'] },
    { wikidata: 'Q0' }, { wikidata: '' }, { wikidata: "Q1'" }, { wikidata: 'Q1234567890123' }];
  for (const plus of fausses) {
    assert.throws(() => sqlDesOeuvres([CATALOGUE[1], fiche(plus)]), RangeError, JSON.stringify(plus));
  }
  assert.throws(() => sqlDesOeuvres([CATALOGUE[0], CATALOGUE[0]]), RangeError);
  assert.throws(() => sqlDesOeuvres([]), RangeError);
  // Les bornes comptent des caractères, comme char_length : 300 emojis font 600 unités de JavaScript.
  assert.equal(relire(sqlDesOeuvres([fiche({ titre: '🎬'.repeat(300) })])).length, 1);
});

test('les colonnes et leurs bornes sont celles de la table Oeuvre du module', () => {
  const lg = readFileSync(path.join(RACINE, 'backend', 'critiques.lg'), 'utf8').replace(/\/\/.*$/gm, '');
  const types = new Map([...lg.matchAll(/^type (\w+) = (.+)$/gm)].map(([, nom, forme]) => [nom, forme.trim()]));
  const [, corps] = /^table Oeuvre \{([\s\S]*?)^\}/m.exec(lg);
  const duModule = [...corps.matchAll(/^\s*(\w+): (.+)$/gm)].map(([, c, type]) => [c, types.get(type.trim()) ?? type.trim()]);
  const dite = ({ genre, min, max }) => ({ cle: 'Id', booleen: 'Bool', texte: `Text<${min}..${max}>`, entier: `Int<${min}..${max}>` })[genre];
  assert.deepEqual(Object.entries(COLONNES).map(([c, forme]) => [c, dite(forme)]), duModule);
});

test('l’outil n’a qu’une option, et le dit', () => {
  for (const options of [['--base'], ['--echantillon', 'x'], ['']]) {
    const { status, stdout, stderr } = spawnSync(process.execPath, [OUTIL, ...options], { encoding: 'utf8' });
    assert.deepEqual([status, stdout], [2, '']);
    assert.match(stderr, /Une seule option/);
  }
});

test('avec --echantillon : les 43 fiches telles quelles, puis celles de l’échantillon que la table admet, sans rien inventer', () => {
  const { status, stdout, stderr } = spawnSync(process.execPath, [OUTIL, '--echantillon'], { encoding: 'utf8' });
  assert.deepEqual([status, stderr], [0, '']);
  const lignes = relire(stdout);
  const oeuvres = oeuvresDuSite();
  assert.deepEqual(lignes, oeuvres.map(ligneDe));
  assert.deepEqual(oeuvres.slice(0, 43), CATALOGUE);
  assert.equal(new Set(lignes.map((l) => l.id)).size, lignes.length);
  // La page lit jusqu'à 400 œuvres (site/source.js) : au-delà, sa liste se dirait incomplète.
  assert.equal(lignes.length, 295);
  assert.ok(lignes.length <= 20 * PAGES_DES_OEUVRES);
  assert.ok(oeuvres.slice(43).every((o) => o.resume === ''));

  const ligne = { q: 'Q9', type: 'serie', titre: 'T', original: null, annee: 2001, fin: null, genres: ['a', 'b, c'], pays: [], par: [], minutes: null, saisons: 2 };
  assert.deepEqual([depuisLEchantillon(ligne).genres, depuisLEchantillon(ligne).titreOriginal], [['a'], 'T']);
  assert.equal(depuisLEchantillon({ ...ligne, saisons: null }), null);
  assert.equal(depuisLEchantillon({ ...ligne, annee: null }), null);
});
