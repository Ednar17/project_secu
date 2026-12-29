// Essais de la couche d'accès aux données (site/source.js) et de son accord avec l'esquisse du backend.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { CATALOGUE } from '../site/catalogue.js';
import { EXEMPLES } from '../site/exemples.js';
import { VISITEUR, corpsPourLeLangage, creerSource } from '../site/source.js';
import { validerCorpsCritique, validerCritique } from '../site/regles.js';

const RACINE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const TEXTE = 'Une critique de démonstration, écrite pour les essais, assez longue pour compter dans la moyenne. '
  .repeat(3);

function horlogeFixe(...instants) {
  let rang = 0;
  return () => new Date(instants[Math.min(rang++, instants.length - 1)]);
}

function saisie(changements = {}) {
  return { note: 7, criteres: { scenario: 8, interpretation: null, imageSon: null, rythme: 6 }, texte: TEXTE,
    divulgache: false, ...changements };
}

test('le catalogue et les exemples sont lus en copies', async () => {
  const source = creerSource();
  const oeuvres = await source.listerOeuvres();
  assert.equal(oeuvres.length, CATALOGUE.length);
  oeuvres[0].titre = 'changé';
  assert.notEqual((await source.listerOeuvres())[0].titre, 'changé');
  const parasite = await source.lireOeuvre('parasite');
  assert.equal(parasite.titre, 'Parasite');
  assert.equal(await source.lireOeuvre('inconnue'), null);
  const critiques = await source.listerCritiques({ oeuvre: 'parasite' });
  assert.equal(critiques.length, EXEMPLES.filter((c) => c.oeuvre === 'parasite').length);
  critiques[0].note = 1;
  assert.notEqual((await source.listerCritiques({ oeuvre: 'parasite' }))[0].note, 1);
  assert.equal((await source.listerCritiques()).length, EXEMPLES.length);
});

test('le compte courant est le visiteur fictif, sans secret', async () => {
  const source = creerSource();
  assert.deepEqual(await source.compteCourant(), { id: 'visiteur-demo', nom: 'vous (démonstration)' });
  assert.equal(source.estUneDemonstration, true);
});

test('une critique est créée puis remplacée : une seule par compte et par œuvre', async () => {
  const source = creerSource({ horloge: horlogeFixe('2026-12-22T10:00:00Z', '2026-12-22T11:30:00Z') });
  const premiere = await source.enregistrerCritique('roma', saisie());
  assert.equal(premiere.ok, true);
  assert.equal(premiere.creee, true);
  assert.equal(premiere.critique.auteur, VISITEUR.id);
  assert.equal(premiere.critique.exemple, false);
  assert.equal(premiere.critique.date, '2026-12-22T10:00:00.000Z');
  assert.equal(premiere.critique.modifieeLe, null);
  assert.equal(premiere.critique.texte, TEXTE.trim());

  const seconde = await source.enregistrerCritique('roma', saisie({ note: 9, divulgache: true }));
  assert.equal(seconde.ok, true);
  assert.equal(seconde.creee, false);
  assert.equal(seconde.critique.id, premiere.critique.id);
  assert.equal(seconde.critique.note, 9);
  assert.equal(seconde.critique.date, premiere.critique.date);
  assert.equal(seconde.critique.modifieeLe, '2026-12-22T11:30:00.000Z');
  const deRoma = await source.listerCritiques({ oeuvre: 'roma' });
  assert.equal(deRoma.filter((c) => c.auteur === VISITEUR.id).length, 1);
  assert.equal((await source.maCritique('roma')).note, 9);
  assert.equal(await source.maCritique('parasite'), null);
});

test('une critique refusée n’est pas gardée', async () => {
  const source = creerSource();
  const avant = (await source.listerCritiques()).length;
  const courte = await source.enregistrerCritique('roma', saisie({ texte: 'Trop court.' }));
  assert.equal(courte.ok, false);
  assert.deepEqual(courte.erreurs.map((e) => e.champ), ['texte']);
  const horsBornes = await source.enregistrerCritique('roma', saisie({ note: 11 }));
  assert.equal(horsBornes.ok, false);
  const inconnue = await source.enregistrerCritique('pas-au-catalogue', saisie());
  assert.deepEqual(inconnue.erreurs.map((e) => e.champ), ['oeuvre']);
  assert.equal((await source.listerCritiques()).length, avant);
});

test('seul l’auteur supprime sa critique', async () => {
  const source = creerSource();
  const { critique } = await source.enregistrerCritique('dark', saisie());
  const exemple = EXEMPLES.find((c) => c.oeuvre === 'dark');
  const refus = await source.supprimerCritique(exemple.id);
  assert.equal(refus.ok, false);
  assert.match(refus.erreurs[0].message, /Seul l’auteur/);
  assert.ok((await source.listerCritiques()).some((c) => c.id === exemple.id));
  assert.deepEqual(await source.supprimerCritique(critique.id), { ok: true });
  assert.equal(await source.maCritique('dark'), null);
  assert.equal((await source.supprimerCritique(critique.id)).ok, false);
});

test('deux pages ne partagent rien : chaque source a sa mémoire', async () => {
  const une = creerSource();
  const autre = creerSource();
  await une.enregistrerCritique('roma', saisie());
  assert.equal(await autre.maCritique('roma'), null);
});

test('la source « langage » n’est pas encore branchée, et le dit', () => {
  assert.throws(() => creerSource({ mode: 'langage' }), /pas encore branchée/);
  assert.throws(() => creerSource({ mode: 'autre' }), /inconnu/);
});

test('le corps envoyé au backend a exactement les clés de la route POST /critiques', () => {
  const lg = readFileSync(path.join(RACINE, 'backend', 'critiques.lg'), 'utf8');
  const route = lg.match(/route POST \/critiques connected \(([^)]*)\)/);
  assert.ok(route, 'route POST /critiques dans backend/critiques.lg');
  const attendues = route[1].split(',').map((p) => p.trim().split(':')[0].trim()).sort();

  const { valeur } = validerCritique(saisie());
  const corps = corpsPourLeLangage('6f1c2d1e-0000-4000-8000-000000000000', valeur);
  assert.deepEqual(Object.keys(corps).sort(), attendues);
  assert.equal(corps.interpretation, 0, 'pas d’avis s’écrit 0');
  assert.equal(corps.image_son, 0);
  assert.equal(corps.scenario, 8);
  assert.equal(corps.texte, valeur.texte);
  assert.equal(corps.divulgache, false);
  assert.deepEqual(JSON.parse(JSON.stringify(corps)), corps);
  // Les bornes du texte dans le langage sont celles du site.
  assert.match(lg, /type Argument = Text<200\.\.5000>/);
  assert.match(lg, /type NoteGlobale = Int<1\.\.10>/);
});

// ---------------------------------------------------------------------------------------------------------------
// source.js ne peut pas construire un corps que les règles du serveur refuseraient.

const UUID = '6f1c2d1e-0000-4000-8000-000000000000';
/** Le plafond du corps de la route POST /critiques calculé par le compilateur du langage. */
const OCTETS_MAX_CORPS_LANGAGE = 31265;

/** Un tirage reproductible (mulberry32) : la même graine donne toujours les mêmes cas. */
function tirage(graine) {
  let a = graine >>> 0;
  const suivant = () => {
    a = (a + 0x6D2B79F5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
  return {
    entier: (n) => Math.floor(suivant() * n),
    parmi: (liste) => liste[Math.floor(suivant() * liste.length)],
    vrai: (p) => suivant() < p,
  };
}

const MORCEAUX_SAINS = [
  'Une mise en scène d’une précision rare, chaque plan raconte quelque chose. ',
  'Les acteurs sont justes 👏🏽 et la musique accompagne sans écraser ❤️. ',
  'Je le reverrai en famille 👨‍👩‍👧, note 1️⃣0️⃣ 🇫🇷. ',
  'فيلم رائع بكل المقاييس، الإخراج دقيق والتصوير جميل جدا (2019)\u200F! ',
  '黒澤明の傑作。雨の中の決戦は今見ても圧倒的で、構図と編集の見事さに息をのむ。',
  'این فیلم را می‌خواهم دوباره ببینم. ',
  'लगान एक शानदार फ़िल्म है। ',
  'ကြွေး ',
  '葛\u{E0100}城の場面。',
  '\r\n', '\n\n\n\n', '\t', '  ', '"guillemets" et \\barres\\ ',
  '\u200B', '\u00AD', '\uFEFF', 'e\u0301te\u0301 ', `x${'\u0301'.repeat(4)} `,
];
function texteAuHasard(t) {
  const morceaux = [];
  const nombre = 6 + t.entier(18);
  for (let i = 0; i < nombre; i += 1) {
    morceaux.push(t.parmi(MORCEAUX_SAINS));
  }
  if (t.vrai(0.05)) {
    morceaux.push('Très long. '.repeat(400 + t.entier(200)));
  }
  return morceaux.join('');
}

function critereAuHasard(t) {
  return t.vrai(0.9) ? t.parmi([null, 1, 2, 5, 9, 10]) : t.parmi([0, 11, -1, 4.5, '5', undefined]);
}

test('tout corps construit par source.js est accepté par les règles du serveur (5 000 tirages)', () => {
  const t = tirage(20261222);
  let acceptees = 0;
  let refusees = 0;
  for (let i = 0; i < 5000; i += 1) {
    const saisieTiree = {
      note: t.vrai(0.9) ? 1 + t.entier(10) : t.parmi([0, 11, -1, 7.5, '8', null]),
      criteres: { scenario: critereAuHasard(t), interpretation: critereAuHasard(t), imageSon: critereAuHasard(t),
        rythme: critereAuHasard(t) },
      texte: texteAuHasard(t),
      divulgache: t.vrai(0.97) ? t.vrai(0.5) : 'oui',
    };
    const r = validerCritique(saisieTiree);
    if (!r.ok) {
      refusees += 1;
      continue;
    }
    acceptees += 1;
    const corpsConstruit = corpsPourLeLangage(UUID, r.valeur);
    const controle = validerCorpsCritique(corpsConstruit);
    assert.equal(controle.ok, true, `tirage ${i} : ${JSON.stringify(controle.erreurs)}`);
    assert.deepEqual(controle.corps, corpsConstruit, `tirage ${i} : le serveur garde ce que la page envoie`);
    const octets = Buffer.byteLength(JSON.stringify(corpsConstruit), 'utf8');
    assert.ok(octets <= OCTETS_MAX_CORPS_LANGAGE, `tirage ${i} : ${octets} octets`);
  }
  // Les deux branches sont bien parcourues.
  assert.ok(acceptees >= 1000, `${acceptees} acceptées`);
  assert.ok(refusees >= 1000, `${refusees} refusées`);
});

test('les textes les plus lourds tiennent sous le plafond du corps du langage', () => {
  for (const texte of ['😀'.repeat(5000), '"'.repeat(5000), '\\'.repeat(5000), '😀"'.repeat(2500),
    `${'a\n'.repeat(2499)}a`]) {
    const r = validerCritique(saisie({ texte }));
    assert.equal(r.ok, true, JSON.stringify(r.erreurs));
    const octets = Buffer.byteLength(JSON.stringify(corpsPourLeLangage(UUID, r.valeur)), 'utf8');
    assert.ok(octets <= OCTETS_MAX_CORPS_LANGAGE, `${octets} octets`);
  }
});

test('une valeur qui contourne validerCritique ne donne aucun corps', () => {
  const { valeur } = validerCritique(saisie());
  const fausses = [
    { ...valeur, note: 0 },
    { ...valeur, note: 11 },
    { ...valeur, note: '7' },
    { ...valeur, criteres: { ...valeur.criteres, rythme: 11 } },
    { ...valeur, criteres: { ...valeur.criteres, rythme: undefined } },
    { ...valeur, texte: 'trop court' },
    { ...valeur, texte: `${valeur.texte}\u{E0041}` },
    { ...valeur, texte: `${valeur.texte}\u202E` },
    { ...valeur, texte: `x${'\u0301'.repeat(400)}${valeur.texte}` },
    { ...valeur, divulgache: 'non' },
  ];
  for (const fausse of fausses) {
    assert.throws(() => corpsPourLeLangage(UUID, fausse), RangeError, JSON.stringify(fausse).slice(0, 80));
  }
  assert.throws(() => corpsPourLeLangage('parasite', valeur), RangeError, 'une œuvre doit être une référence');
});
