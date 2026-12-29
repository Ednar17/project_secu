// Essais du catalogue du serveur (serveur/indexation.js, serveur/catalogue.js) : ce qu'il rend est comparé, filtre par filtre, à une
// recherche naïve sur les mêmes œuvres ; et l'on compte ce qu'une demande lui coûte.
import { afterEach, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

import { GENRES } from '../outils/catalogue/genres.js';
import { PAR_PAGE, enMemoire, ecrireLeCatalogue, ouvrirCatalogue } from '../serveur/catalogue.js';
import { FORMES, TRIS } from '../site/listes.js';
import { synthese } from '../site/synthese.js';

const PAYS = ['France', 'États-Unis', 'Japon'];
const oeuvre = (q, plus = {}) => ({ q: `Q${q}`, type: 'film', formes: [], titre: `Titre ${q}`, original: null, autre: null, annee: 2000,
  fin: null, genres: [], pays: [], par: [], role: 'realisation', minutes: null, saisons: null, episodes: null, imdb: null, tmdb: null,
  trakt: null, langues: 1, scores: [], ...plus });
const s = (source, note) => ({ note, par: source, source: `Source ${source}`, methode: null, nombre: null, date: null });
const VIDE = { recherche: '', type: '', forme: '', genre: '', pays: '', de: null, a: null, notees: false, tri: 'connues', page: 1 };

const PETIT = [
  oeuvre(1, { titre: 'Parasite', original: '기생충', annee: 2019, genres: ['drame', 'thriller'], pays: ['États-Unis'], par: ['Bong Joon-ho'],
    scores: [s('Q31165', '96/100'), s('Q1822317', '9.4/10')], langues: 101 }),
  oeuvre(2, { titre: 'Parasites urbains', annee: 1999, genres: ['horreur'], pays: ['France'], langues: 3 }),
  oeuvre(3, { titre: 'Les Sept Samouraïs', original: '七人の侍', autre: 'Seven Samurai', annee: 1954, genres: ['aventure'], pays: ['Japon'],
    par: ['Akira Kurosawa'], scores: [s('Q31165', '98/100'), s('Q1822317', '9.6/10'), s('Q477809', '2/5')], langues: 80 }),
  oeuvre(4, { titre: 'Rashōmon', annee: 1950, pays: ['Japon', 'États-Unis'], par: ['Akira Kurosawa'], scores: [s('Q31165', '98/100')], langues: 70 }),
  oeuvre(5, { type: 'serie', formes: ['mini'], titre: 'Tchernobyl', autre: 'Chernobyl', annee: 2019, fin: 2019, genres: ['drame', 'historique'],
    pays: ['États-Unis'], scores: [s('Q31165', '82/100'), s('Q1822317', '9/10')], langues: 60 }),
  oeuvre(6, { titre: 'Sans année', annee: null, langues: 2 }),
];
const petit = () => enMemoire(PETIT);
const qs = (resultat) => resultat.oeuvres.map((o) => o.q);
let dossier;

beforeEach(() => {
  dossier = mkdtempSync(path.join(tmpdir(), 'catalogue-'));
});
afterEach(() => rmSync(dossier, { recursive: true, force: true }));

test('les plus connues d’abord ; une page dit combien il y en a en tout', async () => {
  const c = petit();
  const r = await c.lister(VIDE);
  assert.deepEqual(qs(r), ['Q1', 'Q3', 'Q4', 'Q5', 'Q2', 'Q6']);
  assert.deepEqual([r.total, r.page, r.pages], [6, 1, 1]);
  const [premiere] = r.oeuvres;
  assert.deepEqual([premiere.titre, premiere.original, premiere.note, premiere.sources, premiere.pays], ['Parasite', '기생충', 95, 2, ['États-Unis']]);
  assert.equal(r.oeuvres.find((o) => o.q === 'Q4').note, null, 'une seule source : pas de note');
  assert.equal(premiere.scores, undefined, 'une liste ne porte pas les scores');
});

test('à égalité de renom, l’œuvre que le plus de sources ont notée passe d’abord ; dix relevés d’une même source n’en font qu’une', async () => {
  const c = enMemoire([
    oeuvre(1, { langues: 9, scores: Array.from({ length: 10 }, (_, i) => s('Q31165', `${60 + i}/100`)) }),
    oeuvre(2, { langues: 9, scores: [s('Q31165', '60/100'), s('Q1822317', '6/10')] }),
    oeuvre(3, { langues: 9 }),
    oeuvre(4, { langues: 10 }),
  ]);
  assert.deepEqual(qs(await c.lister(VIDE)), ['Q4', 'Q2', 'Q1', 'Q3']);
});

test('la fiche rend tout, avec les scores ; un identifiant inconnu ne rend rien', async () => {
  const c = petit();
  const f = await c.fiche('Q3');
  assert.equal(f.scores.length, 3);
  assert.deepEqual([f.note, f.sources, f.pays], [synthese(f.scores).note, 3, ['Japon']]);
  assert.equal(await c.fiche('Q999'), null);
  assert.equal(await c.fiche('Q4294967297'), null, 'un numéro trop grand ne fait pas le tour');
});

test('la recherche : le titre exact, puis un début de titre, puis les mots ; personnes, autres titres et fautes de frappe', async () => {
  const c = petit();
  const chercher = async (recherche, plus = {}) => c.lister({ ...VIDE, recherche, tri: 'pertinence', ...plus });
  assert.deepEqual(qs(await chercher('parasite')), ['Q1', 'Q2']);
  assert.deepEqual(qs(await chercher('PARASITES')), ['Q2']);
  assert.deepEqual(qs(await chercher('kurosawa')), ['Q3', 'Q4']);
  assert.deepEqual(qs(await chercher('kurosawa akira')), ['Q3', 'Q4']);
  assert.deepEqual(qs(await chercher('seven samurai')), ['Q3']);
  assert.deepEqual(qs(await chercher('七人の侍')), ['Q3']);
  assert.deepEqual(qs(await chercher('rashomon')), ['Q4']);
  assert.deepEqual(qs(await chercher('kurosawa 1950')), ['Q4'], 'une année tapée compte');
  assert.deepEqual(qs(await chercher('les sept')), ['Q3']);
  assert.deepEqual(qs(await chercher('kurosa')), ['Q3', 'Q4'], 'un mot qu’on n’a pas fini de taper');
  const faute = await chercher('kurozawa');
  assert.deepEqual(qs(faute), ['Q3', 'Q4']);
  assert.deepEqual(faute.corrections, [{ tape: 'kurozawa', lu: 'kurosawa' }]);
  const absent = await chercher('kurosawa xqzwvk');
  assert.deepEqual([qs(absent), absent.absents], [['Q3', 'Q4'], ['xqzwvk']]);
  assert.deepEqual([qs(await chercher('xqzwvk')), qs(await chercher('…'))], [[], []]);
  assert.deepEqual(qs(await chercher('kurosawa', { tri: 'titre' })), ['Q3', 'Q4'], 'un autre ordre, les mêmes œuvres');
});

/** Un catalogue tiré au sort (toujours le même), et ce qu'une recherche naïve en rend. */
function grand(n) {
  let x = 7;
  const tirer = (m) => (x = (x * 48271) % 2147483647) % m;
  const choisir = (liste) => liste.filter(() => tirer(4) === 0);
  return Array.from({ length: n }, (_, i) => {
    const type = tirer(5) === 0 ? 'serie' : 'film';
    return oeuvre(i + 1, { type, formes: choisir(Object.keys(FORMES[type])), titre: `Mot${tirer(400)} mot${tirer(400)}`, annee: tirer(20) === 0 ? null : 1900 + tirer(130),
      genres: choisir(GENRES), pays: choisir(PAYS), langues: tirer(50),
      scores: ['Q31165', 'Q1822317', 'Q477809', 'Q1415290'].filter(() => tirer(3) === 0).map((p) => s(p, `${tirer(101)}/100`)) });
  });
}

test('chaque filtre rend ce qu’une lecture de tout le catalogue rendrait, page après page', async () => {
  const oeuvres = grand(700);
  // Assez tard pour que rien ne soit « à venir » : cet ordre-là a son essai.
  const c = enMemoire(oeuvres, { cetteAnnee: 2100 });
  const note = new Map(oeuvres.map((o) => [o.q, synthese(o.scores)]));
  const demandes = [{}, { type: 'film' }, { type: 'serie', forme: 'mini' }, { genre: 'drame' }, { genre: 'western', type: 'serie' },
    { pays: 'Japon' }, { de: 1950, a: 1959 }, { de: 2001 }, { a: 1920 }, { notees: true }, { type: 'film', forme: 'animation', genre: 'action', pays: 'France', notees: true }];
  for (const demande of demandes) {
    const attendues = oeuvres.filter((o) => (!demande.type || o.type === demande.type) && (!demande.forme || o.formes.includes(demande.forme))
      && (!demande.genre || o.genres.includes(demande.genre)) && (!demande.pays || o.pays.includes(demande.pays))
      && (!demande.de || (o.annee !== null && o.annee >= demande.de)) && (!demande.a || (o.annee !== null && o.annee <= demande.a))
      && (!demande.notees || note.get(o.q).note !== null));
    for (const tri of Object.keys(TRIS).filter((t) => t !== 'pertinence')) {
      const lues = [];
      const { pages, total } = await c.lister({ ...VIDE, ...demande, tri });
      for (let page = 1; page <= pages; page += 1) {
        const r = await c.lister({ ...VIDE, ...demande, tri, page });
        assert.ok(r.oeuvres.length <= PAR_PAGE);
        lues.push(...r.oeuvres);
      }
      assert.equal(total, attendues.length, JSON.stringify(demande));
      assert.deepEqual(lues.map((o) => o.q).sort(), attendues.map((o) => o.q).sort(), `${tri} ${JSON.stringify(demande)}`);
      const langues = new Map(oeuvres.map((o) => [o.q, o.langues]));
      const cle = { note: (o) => -(o.note ?? -1), connues: (o) => -langues.get(o.q), recentes: (o) => -(o.annee ?? 0) }[tri];
      if (cle === undefined) {
        assert.deepEqual(lues.map((o) => o.titre), lues.map((o) => o.titre).sort((a, b) => a.localeCompare(b, 'fr', { numeric: true })));
      } else {
        assert.deepEqual(lues.map(cle), lues.map(cle).sort((a, b) => a - b), tri);
      }
    }
  }
});

test('les plus récentes : celles déjà sorties d’abord, puis celles à venir, puis celles sans année', async () => {
  const c = enMemoire([oeuvre(1, { annee: 2026 }), oeuvre(2, { annee: 2031 }), oeuvre(3, { annee: null }), oeuvre(4, { annee: 1999 })], { cetteAnnee: 2026 });
  assert.deepEqual(qs(await c.lister({ ...VIDE, tri: 'recentes' })), ['Q1', 'Q4', 'Q2', 'Q3']);
});

test('une page qui n’existe pas est vide, et ne fait rien tomber', async () => {
  const r = await petit().lister({ ...VIDE, page: 4000 });
  assert.deepEqual([r.oeuvres, r.total, r.pages], [[], 6, 1]);
});

test('ce que coûte une demande : jamais un passage sur le catalogue, moins encore à la page suivante ; une faute de frappe ne se compare pas à tout le vocabulaire', async () => {
  for (const n of [1500, 3000]) {
    const c = enMemoire(grand(n));
    const demande = { ...VIDE, genre: 'drame', pays: 'France', tri: 'note' };
    await c.lister(demande);
    const premiere = c.cout.operations;
    assert.ok(premiere > 0 && premiere < n, `${premiere} opérations pour ${n} œuvres`);
    assert.ok(c.cout.lues <= PAR_PAGE);
    await c.lister(demande);
    assert.ok(c.cout.operations < premiere, 'le résultat est gardé : il ne se cherche pas de nouveau');
    await c.lister({ ...demande, page: 3 });
    assert.equal(c.resultatsGardes, 1, 'la page 3 se prend dans le même résultat');
    assert.ok(c.cout.operations < n);
    assert.ok(c.cout.lues <= PAR_PAGE);
    await c.lister({ ...VIDE, recherche: 'mto123', tri: 'pertinence' });
    assert.ok(c.cout.comparees > 0 && c.cout.comparees <= 64, `${c.cout.comparees} mots comparés`);
  }
});

test('les résultats gardés sont comptés : des demandes toutes différentes n’emplissent pas la mémoire', async () => {
  const c = petit();
  for (let i = 1900; i < 2000; i += 1) {
    await c.lister({ ...VIDE, de: i });
  }
  assert.ok(c.resultatsGardes <= 16);
});

test('l’accueil et l’état : des comptes exacts, et des rangées qui tiennent leur promesse', async () => {
  const oeuvres = grand(900);
  const c = enMemoire(oeuvres, { cetteAnnee: 2020 });
  const etat = c.etat();
  const compte = (f) => oeuvres.filter(f).length;
  assert.equal(etat.films, compte((o) => o.type === 'film'));
  assert.equal(etat.series, compte((o) => o.type === 'serie'));
  assert.equal(etat.avecScore, compte((o) => o.scores.length > 0));
  assert.equal(etat.avecNote, compte((o) => synthese(o.scores).note !== null));
  assert.equal(etat.seriesAvecNote, compte((o) => o.type === 'serie' && synthese(o.scores).note !== null));
  assert.equal(etat.sources.find((x) => x.nom === 'Source Q1822317').oeuvres, compte((o) => o.scores.some((x) => x.par === 'Q1822317')));
  assert.equal(etat.genres.find((g) => g.nom === 'drame').films, compte((o) => o.type === 'film' && o.genres.includes('drame')));
  assert.equal(etat.pays.find((p) => p.nom === 'Japon').series, compte((o) => o.type === 'serie' && o.pays.includes('Japon')));
  const accueil = await c.accueil();
  assert.ok(accueil.cetteAnnee.every((o) => o.annee === 2020));
  assert.ok(accueil.films.every((o) => o.type === 'film' && o.note !== null) && accueil.series.every((o) => o.type === 'serie'));
  assert.ok(accueil.desaccords.every((o) => o.sources >= 3 && o.ecart > 20));
  assert.ok(accueil.vedette.scores.length >= 3);
});

test('l’état se compte une fois, à l’ouverture : le redemander ne coûte rien', () => {
  const c = enMemoire(grand(900));
  const etat = c.etat();
  assert.equal(c.etat(), etat, 'le même objet');
  assert.ok(Object.isFrozen(etat));
});

test('refaire le catalogue sous un serveur ouvert : lui garde l’ancien, entier, jusqu’à ce qu’on le relance', async () => {
  await ecrireLeCatalogue(dossier, PETIT);
  const ancien = await ouvrirCatalogue(dossier);
  for (const tour of [1, 2]) {
    await ecrireLeCatalogue(dossier, grand(300));
    assert.equal((await ancien.fiche('Q3')).titre, 'Les Sept Samouraïs', `tour ${tour}`);
  }
  const neuf = await ouvrirCatalogue(dossier);
  assert.equal(neuf.nombre, 300);
  await Promise.all([ancien.fermer(), neuf.fermer()]);
  assert.deepEqual(readdirSync(dossier).sort(), ['LICENCE-tvmaze.txt', 'catalogue.json', 'mots.txt', 'oeuvres.jsonl', 'tableaux.bin', 'titres.txt', 'tvmaze.jsonl'], 'et rien ne traîne');
});

test('écrit puis relu, c’est le même catalogue ; abîmé ou d’une autre version, il se refuse', async () => {
  const oeuvres = grand(300);
  await ecrireLeCatalogue(dossier, oeuvres, { releve: { de: '2026-12-22', a: '2026-12-23' } });
  const relu = await ouvrirCatalogue(dossier);
  const memoire = enMemoire(oeuvres);
  for (const demande of [{}, { recherche: 'mot12', tri: 'pertinence' }, { genre: 'drame', tri: 'titre', page: 2 }]) {
    assert.deepEqual(await relu.lister({ ...VIDE, ...demande }), await memoire.lister({ ...VIDE, ...demande }));
  }
  assert.deepEqual(await relu.fiche('Q12'), await memoire.fiche('Q12'));
  assert.deepEqual(relu.etat().releve, { de: '2026-12-22', a: '2026-12-23' });
  await relu.fermer();
  assert.equal(await ouvrirCatalogue(path.join(dossier, 'absent')), null);
  writeFileSync(path.join(dossier, 'tableaux.bin'), 'court');
  await assert.rejects(ouvrirCatalogue(dossier), /abîmé/);
  assert.ok(existsSync(path.join(dossier, 'oeuvres.jsonl')));
});

test('les fiches d’une page sont lues ensemble, et rendues dans l’ordre', async () => {
  let [enCours, plusFort] = [0, 0];
  const rangees = ['Q1', 'Q3', 'Q4', 'Q5', 'Q2', 'Q6'].map((q) => PETIT.find((o) => o.q === q));
  const c = enMemoire(PETIT, { lireFiche: async (rang) => {
    enCours += 1;
    plusFort = Math.max(plusFort, enCours);
    // La première demandée finit la dernière.
    await new Promise((resoudre) => setTimeout(resoudre, 5 * (6 - rang)));
    enCours -= 1;
    return rangees[rang];
  } });
  const r = await c.lister(VIDE);
  assert.deepEqual(qs(r), ['Q1', 'Q3', 'Q4', 'Q5', 'Q2', 'Q6']);
  assert.equal(c.cout.lues, 6);
  assert.equal(plusFort, 6, 'la voie du guichet reste prise le temps d’une lecture, pas de vingt-quatre');
});
