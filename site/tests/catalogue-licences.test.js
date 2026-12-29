// Essais du rangement des données par licence : celles de TVmaze (CC BY-SA 4.0) ne se mêlent pas au fichier des fiches, qui reste
// d'après Wikidata seul (CC0) ; le serveur les réunit en lisant.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

import { ecrireLeCatalogue, enMemoire, ouvrirCatalogue } from '../serveur/catalogue.js';

const score = (par, note, plus = {}) => ({ note, par, source: par, methode: null, nombre: null, date: '2026-12-23', ...plus });
const oeuvre = (n, scores, type = 'serie') => ({ q: `Q${n}`, type, formes: [], titre: `Titre ${n}`, original: null, autre: null, annee: 2000, fin: null, genres: [],
  pays: [], par: [], role: 'realisation', minutes: null, saisons: null, episodes: null, imdb: null, tmdb: null, trakt: null, tvmaze: null, langues: 100 - n, scores });
const OEUVRES = [oeuvre(1, [score('Q150248', '90/100'), score('tvmaze', '8.0/10', { fiche: 12 })]), oeuvre(2, [score('tvmaze', '8.2/10', { fiche: 13 })]),
  oeuvre(3, [score('Q150248', '70/100')], 'film'), oeuvre(4, [])];

async function dansUnDossier(faire) {
  const dossier = mkdtempSync(path.join(tmpdir(), 'licences-'));
  try {
    await ecrireLeCatalogue(dossier, OEUVRES.map((o) => JSON.stringify(o)));
    await faire(dossier, (nom) => readFileSync(path.join(dossier, nom), 'utf8'));
  } finally {
    rmSync(dossier, { recursive: true, force: true });
  }
}

test('les relevés de TVmaze ont leur fichier et leur licence ; celui des fiches n’en dit rien', () => dansUnDossier(async (dossier, lire) => {
  assert.doesNotMatch(lire('oeuvres.jsonl'), /"par":"tvmaze"|"fiche"/);
  assert.deepEqual(lire('tvmaze.jsonl').trim().split('\n').map((l) => JSON.parse(l)).map(([q, scores]) => [q, scores[0].fiche]), [['Q1', 12], ['Q2', 13]]);
  assert.match(lire('LICENCE-tvmaze.txt'), /CC BY-SA 4\.0.*tableaux\.bin/s);
}));

test('le serveur les réunit : la même fiche et la même note que si tout était ensemble', () => dansUnDossier(async (dossier) => {
  const [ouvert, ensemble] = [await ouvrirCatalogue(dossier), enMemoire(OEUVRES)];
  try {
    for (const { q } of OEUVRES) {
      assert.deepEqual(await ouvert.fiche(q), await ensemble.fiche(q), q);
    }
    const [deux, seule] = [await ouvert.fiche('Q1'), await ouvert.fiche('Q2')];
    assert.deepEqual([deux.note, deux.sources, deux.ecart], [87, 2, 10]);
    assert.deepEqual([seule.note, seule.sources, seule.ecart], [82, 1, null], 'une source : pas d’écart');
    const etat = ouvert.etat();
    assert.deepEqual([etat.avecNote, etat.avecNoteCommune, etat.seriesAvecNote, etat.seriesAvecNoteCommune], [2, 1, 2, 1]);
  } finally {
    await ouvert.fermer();
  }
}));

test('un fichier de relevés abîmé ou coupé refuse le catalogue : ses notes ne seraient plus expliquées', () => dansUnDossier(async (dossier, lire) => {
  writeFileSync(path.join(dossier, 'tvmaze.jsonl'), lire('tvmaze.jsonl').split('\n')[0]);
  await assert.rejects(ouvrirCatalogue(dossier), /tvmaze.*construire/);
}));
