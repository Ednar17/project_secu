// Essais des réglages des sources à compte (site/reglages.js) : tout est fermé dans le dépôt, et ce qui est fermé ne compte nulle part.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

import { SOURCES } from '../outils/sources/index.js';
import { ecrireLeCatalogue, ouvrirCatalogue } from '../serveur/catalogue.js';
import { MENTIONS, REGLAGES, ouvertes } from '../site/reglages.js';
import { synthese, versCent } from '../site/synthese.js';

const score = (par, note) => ({ par, note, methode: null, nombre: 500, date: '2026-12-01' });

test('seule TVmaze, sous licence ouverte, est ouverte : ni Trakt ni TMDB ne se montrent, ni ne comptent', () => {
  assert.deepEqual(REGLAGES, { tvmaze: { montrer: true, compter: true }, trakt: { montrer: false, compter: false }, tmdb: { montrer: false } });
  assert.deepEqual([ouvertes('montrer'), ouvertes('compter')], [['tvmaze'], ['tvmaze']]);
  assert.deepEqual(SOURCES.filter((s) => s.adresse !== undefined).map((s) => s.code), Object.keys(REGLAGES), 'chaque source qu’on interroge a son réglage');
  SOURCES.filter((s) => s.adresse !== undefined).forEach((s) => assert.equal(s.mention, MENTIONS[s.code].texte));
});

test('TMDB n’entre dans aucune moyenne, même rapportée par Wikidata, quel que soit le réglage : elle se lit à part ; Trakt compte une fois ouverte', () => {
  const scores = [score('Q150248', '80/100'), score('Q37312', '7.0/10'), score('tmdb', '1.0/10'), score('Q20828898', '1.0/10'), score('trakt', '1.0/10'), score('Q84591894', '1.0/10')];
  const fermee = synthese(scores);
  assert.deepEqual([fermee.note, fermee.sources, fermee.ecart], [75, 2, 10]);
  assert.deepEqual(fermee.autres.map((s) => [s.par, s.motif]), ['trakt', 'Q84591894'].map((par) => [par, 'reserve']));
  assert.deepEqual(fermee.aPart.map((s) => [s.par, s.note, s.valeur, s.motif]), [['tmdb', '1.0/10', null, 'apart']], 'une seule fois, même quand Wikidata la rapporte aussi');
  assert.equal(synthese(scores.slice(1, 4)).note, null, 'elle ne fait pas non plus la deuxième source');
  const ouverte = synthese(scores, { ...REGLAGES, trakt: { montrer: true, compter: true } });
  assert.deepEqual([ouverte.sources, ouverte.note], [3, 53]);
  for (const presque of [{ trakt: {} }, { trakt: { compter: 'oui' } }, { trakt: { montrer: true } }]) {
    assert.equal(versCent(score('trakt', '8.0/10'), presque).motif, 'reserve');
  }
  for (const force of [{}, { tmdb: { montrer: true } }, { tmdb: { montrer: true, compter: true } }]) {
    const r = synthese(scores.slice(1, 3), force);
    assert.deepEqual([r.note, r.sources, r.aPart.length], [null, 1, 1]);
  }
});

test('un catalogue construit avec d’autres réglages se refuse : ses listes ne diraient pas la note des fiches', async () => {
  const dossier = mkdtempSync(path.join(tmpdir(), 'reglages-'));
  try {
    const oeuvre = { q: 'Q1', type: 'film', formes: [], titre: 'Titre', original: null, autre: null, annee: 2000, fin: null, genres: [], pays: [],
      par: [], role: 'realisation', minutes: null, saisons: null, episodes: null, imdb: null, tmdb: null, trakt: null, langues: 1, scores: [] };
    await ecrireLeCatalogue(dossier, [JSON.stringify(oeuvre)]);
    await (await ouvrirCatalogue(dossier)).fermer();
    const sommaire = JSON.parse(readFileSync(path.join(dossier, 'catalogue.json'), 'utf8'));
    writeFileSync(path.join(dossier, 'catalogue.json'), JSON.stringify({ ...sommaire, voix: ['tmdb'] }));
    await assert.rejects(ouvrirCatalogue(dossier), /réglages des sources/);
  } finally {
    rmSync(dossier, { recursive: true, force: true });
  }
});
