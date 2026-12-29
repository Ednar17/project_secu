// Essais de la construction du catalogue (outils/catalogue/assemblage.js) depuis des tranches brutes, même incomplètes.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, rmSync, utimesSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { assembler } from '../outils/catalogue/assemblage.js';
import { ouvrirCatalogue } from '../serveur/catalogue.js';

const fiche = (q, plus = {}) => ({ q, classes: ['Q11424'], titres: { fr: `Titre ${q}` }, originaux: [], sortie: 2000, debut: null, fin: null,
  pays: [], realisation: ['Q50'], creation: [], genres: [], minutes: [], saisons: null, episodes: null, imdb: null, tmdb: null,
  trakt: null, langues: 1, ...plus });

test('les tranches s’assemblent : fiches, scores et noms ; ce qui n’entre pas se compte', async () => {
  const dossier = mkdtempSync(path.join(tmpdir(), 'assemblage-'));
  try {
    const poser = (nom, lignes) => {
      mkdirSync(path.join(dossier, path.dirname(nom)), { recursive: true });
      writeFileSync(path.join(dossier, nom), lignes.map((l) => `${JSON.stringify(l)}\n`).join(''));
    };
    poser('fiches/0001.jsonl', [fiche('Q1'), fiche('Q2', { titres: {} }), fiche('Q3', { genres: ['Q60'] })]);
    poser('fiches/0002.jsonl', [fiche('Q4'), fiche('Q5', { titres: {} }), fiche('Q1', { titres: { fr: 'En double' } })]);
    poser('scores/0001.jsonl', [{ q: 'Q1', scores: [{ note: '8/10', par: 'Q51', methode: null, nombre: null, date: null }] }]);
    poser('titres/0001.jsonl', [['Q5', 'Der Titel'], ['Q1', 'Un autre']]);
    poser('noms/0001.jsonl', [['Q50', 'Une personne'], ['Q51', 'Une source'], ['Q60', 'film pornographique']]);
    writeFileSync(path.join(dossier, 'fiches', '0003.jsonl.partiel'), '{"q":');
    const { oeuvres, ecartees, sansNom } = await assembler(dossier);
    const lues = oeuvres.map((o) => JSON.parse(o));
    assert.deepEqual(lues.map((o) => o.titre), ['Titre Q1', 'Titre Q4', 'Der Titel']);
    assert.deepEqual([lues[0].par, lues[0].scores[0].source], [['Une personne'], 'Une source']);
    assert.deepEqual([ecartees, sansNom], [2, 0]);
  } finally {
    rmSync(dossier, { recursive: true, force: true });
  }
});

test('les relevés d’une autre source s’ajoutent, le dernier d’abord, et s’effacent passé leur délai', async () => {
  const dossier = mkdtempSync(path.join(tmpdir(), 'releves-'));
  try {
    const releve = (par, note, date) => ({ note, par, source: par, methode: null, nombre: 50, date });
    for (const [nom, lignes] of [['fiches/0001', [fiche('Q1'), fiche('Q2')]],
      ['releves/tmdb/0001', [['Q1', releve('tmdb', '7.0/10', '2026-11-01')], ['Q2', releve('tmdb', '6.0/10', '2026-01-01')]]],
      ['releves/tmdb/0002', [['Q1', releve('tmdb', '7.2/10', '2026-12-01')]]], ['releves/autre/0001', [['Q1', releve('autre', '1/10', '2026-12-01')]]]]) {
      mkdirSync(path.join(dossier, path.dirname(nom)), { recursive: true });
      writeFileSync(path.join(dossier, `${nom}.jsonl`), lignes.map((l) => `${JSON.stringify(l)}\n`).join(''));
    }
    const lues = (await assembler(dossier, '2026-12-23', ['trakt', 'tmdb'])).oeuvres.map((o) => JSON.parse(o).scores.map((s) => s.note));
    assert.deepEqual(lues, [['7.2/10'], []]);
    for (const montrees of [undefined, ['trakt']]) {
      const fermees = await assembler(dossier, '2026-12-23', montrees);
      assert.deepEqual(fermees.oeuvres.map((o) => JSON.parse(o).scores), [[], []], 'rien de TMDB tant que le réglage ne l’ouvre pas');
    }
  } finally {
    rmSync(dossier, { recursive: true, force: true });
  }
});

test('l’assemblage ne croit pas les tranches sur parole : tout repasse par les gardes de site/externe.js', async () => {
  const dossier = mkdtempSync(path.join(tmpdir(), 'gardes-'));
  try {
    const poser = (nom, lignes) => {
      mkdirSync(path.join(dossier, path.dirname(nom)), { recursive: true });
      writeFileSync(path.join(dossier, nom), lignes.map((l) => `${JSON.stringify(l)}\n`).join(''));
    };
    const beaucoup = Array.from({ length: 500 }, (_, i) => `Q${i + 1000}`);
    poser('fiches/0001.jsonl', [
      fiche('Q1', { titres: { fr: `\u202E${'x'.repeat(5000)}`, en: 'Love&#39;s', de: 'Nein' }, originaux: ['a\u0000b', 7], sortie: '2000', debut: 3,
        realisation: ['Q50', '../x', null], genres: beaucoup, minutes: [90, -1, 'x', 1e9], saisons: 1e9, imdb: 'javascript:1', tmdb: 'movie/1', langues: 'x', intrus: '<b>' }),
      fiche('Q2/../..'), null, 'texte', [], { q: 'Q3' }, fiche('Q4', { titres: 'Titre', classes: 'Q11424' }),
    ]);
    const score = (note, plus = {}) => ({ note, par: 'Q51', methode: null, nombre: null, date: null, ...plus });
    poser('scores/0001.jsonl', [{ q: 'Q1', scores: [score('8\u202E/10', { par: 'x', methode: 3, nombre: -4, date: 'hier' }), score({}), null, score('y'.repeat(900)),
      ...Array.from({ length: 300 }, () => score('1/10'))] }, { q: 'Q1' }, { q: 'Q9', scores: 'x' }, 4]);
    poser('noms/0001.jsonl', [['Q50', `Une\u0000 personne ${'z'.repeat(900)}`], ['pas un q', 'x'], ['Q51', 9], null, [[], []]]);
    poser('titres/0001.jsonl', [['Q1', {}], 'x']);
    const releve = (note, date, plus = {}) => ['Q1', { note, par: 'trakt', source: '<b>Autre nom', methode: null, nombre: 50, date, ...plus }];
    poser('releves/trakt/0001.jsonl', [releve('7.0/10', '2026-12-01'), releve('99/10', '2026-12-02'), releve('8.0/10', '2027-01-01'), releve('8.0/10', 'x'),
      releve('8.0/10', '2026-12-03', { par: 'Q51' }), releve('8.0/10', '2026-12-03', { nombre: '3' }), ['Q1', null], null]);
    const { oeuvres, ecartees, refusees } = await assembler(dossier, '2026-12-23', ['trakt']);
    const lues = oeuvres.map((o) => JSON.parse(o));
    assert.deepEqual(lues.map((o) => o.q), ['Q1']);
    const [o] = lues;
    assert.deepEqual([Array.from(o.titre).length, o.titre[0], o.autre, o.original, o.annee], [200, 'x', 'Love\'s', 'ab', null]);
    assert.deepEqual([o.minutes, o.saisons, o.imdb, o.tmdb, o.langues, o.intrus], [[90, 90], null, null, 'movie/1', 0, undefined]);
    assert.deepEqual([o.par.length, Array.from(o.par[0]).length], [1, 80]);
    assert.ok(o.scores.length <= 50, String(o.scores.length));
    assert.deepEqual(o.scores[0], { note: '8/10', par: null, source: null, methode: null, nombre: null, date: null });
    assert.ok(o.scores.every((s) => s.note.length <= 40));
    assert.deepEqual(o.scores.filter((s) => s.par === 'trakt'), [{ note: '7.0/10', par: 'trakt', source: 'Trakt', methode: null, nombre: 50, date: '2026-12-01' }]);
    assert.deepEqual([refusees, ecartees], [4, 2], 'ce qui n’est pas une fiche ; les fiches sans titre');
  } finally {
    rmSync(dossier, { recursive: true, force: true });
  }
});

test('la date du relevé est celle de la récupération, jamais celle de la construction', async () => {
  const dossier = mkdtempSync(path.join(tmpdir(), 'dates-'));
  try {
    mkdirSync(path.join(dossier, 'fiches'));
    for (const [nom, jour] of [['0001', '2025-03-02'], ['0002', '2025-03-09'], ['0003', '2025-03-05']]) {
      writeFileSync(path.join(dossier, 'fiches', `${nom}.jsonl`), `${JSON.stringify(fiche(`Q${Number(nom)}`))}\n`);
      utimesSync(path.join(dossier, 'fiches', `${nom}.jsonl`), new Date(`${jour}T12:00:00Z`), new Date(`${jour}T12:00:00Z`));
    }
    const releve = async () => (await assembler(dossier, '2026-12-23')).releve;
    assert.deepEqual(await releve(), { de: '2025-03-02', a: '2025-03-09' }, 'en cours : ce que disent les tranches');
    writeFileSync(path.join(dossier, 'etat.json'), JSON.stringify({ fini: true, quand: '2025-03-10T08:00:00.000Z' }));
    assert.deepEqual(await releve(), { de: '2025-03-02', a: '2025-03-10' }, 'la fin que la récupération a notée');
    writeFileSync(path.join(dossier, 'etat.json'), JSON.stringify({ fini: true, depuis: '2025-02-28T08:00:00.000Z', quand: '2025-03-10T08:00:00.000Z' }));
    assert.deepEqual(await releve(), { de: '2025-02-28', a: '2025-03-10' });
    writeFileSync(path.join(dossier, 'etat.json'), '{"quand":"<b>","depuis":7}');
    assert.deepEqual(await releve(), { de: '2025-03-02', a: '2025-03-09' }, 'un état abîmé ne dit rien');
  } finally {
    rmSync(dossier, { recursive: true, force: true });
  }
});

test('outils/construire.js va au bout, même quand un serveur lit encore l’ancien catalogue', async () => {
  const dossier = mkdtempSync(path.join(tmpdir(), 'construire-'));
  const [brut, vers] = [path.join(dossier, 'brut'), path.join(dossier, 'catalogue')];
  const outil = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'outils', 'construire.js');
  const construire = () => spawnSync(process.execPath, [outil, '--brut', brut, '--vers', vers], { encoding: 'utf8', timeout: 30_000 });
  let ouvert = null;
  try {
    mkdirSync(path.join(brut, 'fiches'), { recursive: true });
    writeFileSync(path.join(brut, 'fiches', '0001.jsonl'), `${JSON.stringify(fiche('Q1'))}\n`);
    assert.equal(construire().status, 0);
    ouvert = await ouvrirCatalogue(vers);
    const r = construire();
    assert.equal(r.status, 0, r.stderr);
    assert.match(r.stdout, /1 œuvres : 1 films/);
    assert.equal((await ouvert.fiche('Q1')).titre, 'Titre Q1');
  } finally {
    await ouvert?.fermer();
    rmSync(dossier, { recursive: true, force: true });
  }
});

test('sans aucune tranche, un message clair', async () => {
  await assert.rejects(assembler(path.join(tmpdir(), 'nulle-part-ici')), /recuperer/);
});
