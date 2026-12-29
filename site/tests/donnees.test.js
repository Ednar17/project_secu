// Essais des données de démonstration : le catalogue écrit à la main et les critiques d'exemple.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { CATALOGUE, GENRES } from '../site/catalogue.js';
import { EXEMPLES } from '../site/exemples.js';
import { CRITERES, dedoublonner, longueur, validerCritique } from '../site/notes.js';
import { controlerTexte } from '../site/regles.js';

const CLES_D_UNE_OEUVRE = ['id', 'type', 'titre', 'titreOriginal', 'transcription', 'annee', 'anneeFin', 'role',
  'auteurs', 'pays', 'duree', 'saisons', 'episodes', 'genres', 'wikidata', 'resume'].sort();
const CLES_D_UN_EXEMPLE = ['id', 'oeuvre', 'auteur', 'exemple', 'date', 'modifieeLe', 'saison', 'note', 'criteres', 'pour',
  'contre', 'divulgache', 'texte'].sort();

function phrases(texte) {
  return (texte.match(/[.!?…](?=\s|$)/gu) ?? []).length;
}

test('le catalogue compte 30 à 50 œuvres, films et séries', () => {
  assert.ok(CATALOGUE.length >= 30 && CATALOGUE.length <= 50, `${CATALOGUE.length} œuvres`);
  const films = CATALOGUE.filter((o) => o.type === 'film').length;
  const series = CATALOGUE.filter((o) => o.type === 'serie').length;
  assert.equal(films + series, CATALOGUE.length);
  assert.ok(films >= 20 && series >= 8, `${films} films, ${series} séries`);
});

test('chaque œuvre a exactement les champs attendus, bien typés', () => {
  for (const o of CATALOGUE) {
    const ou = o.id;
    assert.deepEqual(Object.keys(o).sort(), CLES_D_UNE_OEUVRE, ou);
    assert.match(o.id, /^[a-z0-9]+(?:-[a-z0-9]+)*$/, ou);
    for (const champ of ['titre', 'titreOriginal']) {
      assert.equal(typeof o[champ], 'string', ou);
      assert.ok(o[champ].length > 0 && longueur(o[champ]) <= 300, ou);
      assert.equal(o[champ], o[champ].trim(), ou);
    }
    assert.equal(typeof o.transcription, 'string', ou);
    assert.ok(Number.isInteger(o.annee) && o.annee >= 1870 && o.annee <= 2100, ou);
    assert.ok(Array.isArray(o.auteurs) && o.auteurs.length > 0 && o.auteurs.every((a) => typeof a === 'string'), ou);
    assert.ok(Array.isArray(o.pays) && o.pays.length > 0, ou);
    assert.ok(o.duree === null || (Number.isInteger(o.duree) && o.duree > 0 && o.duree <= 1000), ou);
    assert.ok(Array.isArray(o.genres) && o.genres.length > 0 && o.genres.every((g) => GENRES.includes(g)), ou);
    assert.equal(new Set(o.genres).size, o.genres.length, ou);
    if (o.type === 'film') {
      assert.equal(o.role, 'realisation', ou);
      assert.equal(o.anneeFin, null, ou);
      assert.equal(o.saisons, null, ou);
      assert.equal(o.episodes, null, ou);
    } else {
      assert.equal(o.type, 'serie', ou);
      assert.ok(['creation', 'realisation'].includes(o.role), ou);
      assert.ok(Number.isInteger(o.anneeFin) && o.anneeFin >= o.annee, ou);
      assert.ok(Number.isInteger(o.saisons) && o.saisons >= 1, ou);
      assert.ok(Number.isInteger(o.episodes) && o.episodes >= o.saisons, ou);
    }
  }
});

test('les titres et les résumés suivent la règle des caractères des critiques', () => {
  for (const o of CATALOGUE) {
    for (const [champ, max, vide] of [['titre', 300, false], ['titreOriginal', 300, false],
      ['transcription', 300, true], ['resume', 600, false]]) {
      const r = controlerTexte(o[champ]);
      assert.equal(r.faute, null, `${o.id}.${champ}`);
      assert.equal(r.valeur, o[champ], `${o.id}.${champ} : déjà sous sa forme gardée`);
      assert.ok(r.longueur <= max, `${o.id}.${champ}`);
      assert.ok(vide || r.visibles >= 1, `${o.id}.${champ}`);
    }
  }
});

test('les identifiants sont uniques ; un identifiant Wikidata est vide ou de la forme Q123', () => {
  assert.equal(new Set(CATALOGUE.map((o) => o.id)).size, CATALOGUE.length);
  const wikidata = CATALOGUE.map((o) => o.wikidata).filter((q) => q !== '');
  for (const q of CATALOGUE.map((o) => o.wikidata)) {
    assert.match(q, /^(?:Q[1-9][0-9]*)?$/);
  }
  assert.equal(new Set(wikidata).size, wikidata.length);
});

test('des pays et des époques variés', () => {
  const pays = new Set(CATALOGUE.flatMap((o) => o.pays));
  assert.ok(pays.size >= 15, `${pays.size} pays`);
  const decennies = new Set(CATALOGUE.map((o) => Math.floor(o.annee / 10)));
  assert.ok(decennies.size >= 8, `${decennies.size} décennies`);
});

test('chaque résumé tient en deux phrases, sans lien', () => {
  for (const o of CATALOGUE) {
    assert.equal(phrases(o.resume), 2, o.id);
    assert.ok(longueur(o.resume) <= 600, o.id);
    assert.doesNotMatch(o.resume, /https?:|www\./i, o.id);
  }
});

test('aucune image ni adresse dans les données', () => {
  const interdites = /^(?:affiche|poster|image|img|photo|vignette|url|lien|bande)/i;
  for (const objet of [...CATALOGUE, ...EXEMPLES]) {
    for (const [cle, valeur] of Object.entries(objet)) {
      assert.doesNotMatch(cle, interdites, cle);
      if (typeof valeur === 'string') {
        assert.doesNotMatch(valeur, /https?:\/\/|www\.|\.(?:jpe?g|png|gif|webp|avif)\b/i, `${objet.id}.${cle}`);
      }
    }
  }
});

test('les critiques d’exemple sont marquées et signées par des comptes fictifs évidents', () => {
  assert.ok(EXEMPLES.length >= 20, `${EXEMPLES.length} exemples`);
  const ids = new Set(CATALOGUE.map((o) => o.id));
  for (const c of EXEMPLES) {
    assert.deepEqual(Object.keys(c).sort(), CLES_D_UN_EXEMPLE, c.id);
    assert.equal(c.exemple, true, c.id);
    assert.match(c.auteur, /^compte-demo-[1-9][0-9]*$/, c.id);
    assert.ok(ids.has(c.oeuvre), c.id);
    assert.match(c.date, /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$/, c.id);
    assert.ok(!Number.isNaN(Date.parse(c.date)), c.id);
    assert.equal(c.modifieeLe, null, c.id);
  }
  assert.equal(new Set(EXEMPLES.map((c) => c.id)).size, EXEMPLES.length);
});

test('les critiques d’exemple respectent les règles du site', () => {
  for (const c of EXEMPLES) {
    const { saisons } = CATALOGUE.find((o) => o.id === c.oeuvre);
    const r = validerCritique({ saison: c.saison, note: c.note, criteres: c.criteres, pour: c.pour, contre: c.contre,
      texte: c.texte, divulgache: c.divulgache }, saisons ?? 0);
    assert.equal(r.ok, true, `${c.id} : ${JSON.stringify(r.erreurs)}`);
    // Qui parle de la fin d'une série l'a vue jusqu'au bout.
    assert.ok(!c.divulgache || c.saison === saisons, c.id);
    // Déjà sous leur forme gardée : rien à normaliser.
    assert.deepEqual([r.valeur.texte, r.valeur.pour, r.valeur.contre], [c.texte, c.pour, c.contre], c.id);
    assert.deepEqual(Object.keys(c.criteres).sort(), CRITERES.map((k) => k.cle).sort(), c.id);
  }
  // Une seule critique par compte et par œuvre.
  assert.equal(dedoublonner(EXEMPLES).length, EXEMPLES.length);
});

test('la démonstration montre aussi les cas limites : œuvres sans critique, divulgâchis', () => {
  const parOeuvre = new Map();
  for (const c of EXEMPLES) {
    parOeuvre.set(c.oeuvre, (parOeuvre.get(c.oeuvre) ?? 0) + 1);
  }
  assert.ok(CATALOGUE.some((o) => !parOeuvre.has(o.id)), 'une œuvre sans critique');
  assert.ok(EXEMPLES.some((c) => c.divulgache), 'un divulgâchis');
  assert.ok(EXEMPLES.some((c) => Object.values(c.criteres).some((v) => v === null)), 'un critère sans avis');
  assert.ok(EXEMPLES.some((c) => c.pour !== null && c.contre !== null), 'une critique qui dit le pour et le contre');
  assert.ok(EXEMPLES.some((c) => c.contre === null), 'une critique sans réserve');
  const saisons = new Map(CATALOGUE.map((o) => [o.id, o.saisons]));
  assert.ok(EXEMPLES.some((c) => c.saison < saisons.get(c.oeuvre)), 'une série arrêtée en route');
});
