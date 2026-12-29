// Essais du lecteur des critiques du langage, côté Node (serveur/critiques-du-langage.js) : ce qu'il demande et ce qu'il garde, contre le faux serveur ;
// ses bornes, contre un vrai serveur HTTP de cet ordinateur, avec le vrai fetch de Node.
import { afterEach, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import http from 'node:http';
import { setFlagsFromString } from 'node:v8';
import { runInNewContext } from 'node:vm';

import { LIGNES, OCTETS_MAX, lecteurDesRoutes, lecteurDuLangage } from '../serveur/critiques-du-langage.js';
import { creerSyntheses } from '../serveur/synthese/syntheses.js';
import { CATALOGUE } from '../site/catalogue.js';
import { uuidDeQ } from '../site/references.js';
import { LIGNES_DU_LANGAGE } from '../site/reseau.js';
import { fauxServeur, json } from './faux-langage.js';

const ROMA = CATALOGUE.find((o) => o.id === 'roma').wikidata;
const vraiFetch = globalThis.fetch;
let serveur;
let maintenant;
let lire;
beforeEach(() => {
  serveur = fauxServeur();
  maintenant = 0;
  // Le port du faux serveur.
  lire = lecteurDuLangage(8000, { horloge: () => maintenant });
});
afterEach(() => {
  globalThis.fetch = vraiFetch;
});
const fiches = () => serveur.routes().filter((r) => r === 'GET /oeuvres/:id/critiques').length;

test('il lit toutes les pages d’un titre, sans cookie, sur cet ordinateur seulement', async () => {
  for (let i = 0; i < 25; i += 1) {
    serveur.poser();
  }
  const critiques = await lire(ROMA);
  assert.equal(critiques.length, 25);
  assert.deepEqual(new Set(critiques.map((c) => c.id)), new Set(serveur.tables.Critique.map((c) => c.id)));
  for (const { adresse, options, entetes } of serveur.vus) {
    assert.match(adresse, /^http:\/\/127\.0\.0\.1:8000\/oeuvres/);
    assert.deepEqual([[...entetes.keys()], options.credentials, options.redirect, options.signal instanceof AbortSignal], [['accept'], 'omit', 'error', true]);
  }
  assert.deepEqual([...new Set(serveur.routes())], ['GET /oeuvres', 'GET /oeuvres/:id/critiques']);
  for (const port of [0, 65_536, '8000', 80.5, undefined, 'http://ailleurs.test', '8000@ailleurs.test', { origine: 'http://ailleurs.test' }]) {
    assert.throws(() => lecteurDuLangage(port), RangeError, String(port));
  }
});

test('une lecture sert une minute, et à tous ceux qui la demandent ensemble ; un échec ne se garde pas', async () => {
  serveur.poser();
  await Promise.all([lire(ROMA), lire(ROMA), lire(ROMA)]);
  assert.equal(fiches(), 1);
  serveur.poser();
  maintenant = 59_999;
  assert.equal((await lire(ROMA)).length, 1);
  maintenant = 60_000;
  assert.equal((await lire(ROMA)).length, 2);
  maintenant = 200_000;
  serveur.detourner('GET /oeuvres/:id/critiques', () => json(503, { erreur: 'non' }));
  await assert.rejects(lire(ROMA));
  assert.equal((await lire(ROMA)).length, 2);
});

test('un titre que le catalogue n’a pas ne se demande pas ; une liste trop longue ne se résume pas', async () => {
  for (let n = 1; n < 40; n += 1) {
    assert.deepEqual(await lire(`Q${n}`), []);
  }
  assert.equal(fiches(), 0);
  assert.equal(serveur.routes().length, 3, 'le catalogue, une fois');
  for (let i = 0; i < 205; i += 1) {
    serveur.poser();
  }
  assert.deepEqual(await lire(ROMA), []);
});

test('un serveur des critiques en panne : la synthèse est indisponible, et revient avec lui', async () => {
  for (let i = 0; i < 5; i += 1) {
    serveur.poser({ note: 5 + i, pour: `Une belle lumière ${i}`, contre: 'Un rythme trop lent' });
  }
  const syntheses = creerSyntheses({ mode: 'auteurs', lireLesCritiques: lire });
  serveur.detourner('GET /oeuvres', () => { throw new TypeError('coupé'); });
  const vraieErreur = console.error;
  console.error = () => {};
  try {
    assert.deepEqual(await syntheses.pour(ROMA), { etat: 'indisponible' });
  } finally {
    console.error = vraieErreur;
  }
  const lue = await syntheses.pour(ROMA);
  assert.deepEqual([lue.etat, lue.avis, lue.demonstration], ['prete', 5, false]);
});

test('il n’a que deux routes, en lecture : rien d’un compte ne peut partir par lui', async () => {
  const { appeler } = lecteurDesRoutes(8000);
  const id = uuidDeQ(ROMA);
  for (const route of ['POST /badge/login', 'GET /badge', 'POST /critiques', 'DELETE /critiques/:id', 'GET /moi/critiques', 'GET /critiques', 'constructor', undefined]) {
    await assert.rejects(appeler(route, { id }), RangeError, String(route));
  }
  await assert.rejects(appeler('GET /oeuvres/:oeuvre/critiques'), RangeError);
  await assert.rejects(appeler('GET /oeuvres', { id }), RangeError);
  for (const faux of ['../badge', `${id}/..`, `${id}\n`, '//ailleurs.test', 'ABCDEF00-0000-8000-8000-000000000001', 7, null]) {
    await assert.rejects(appeler('GET /oeuvres/:oeuvre/critiques', { id: faux }), RangeError, String(faux));
    await assert.rejects(appeler('GET /oeuvres', { apres: faux }), RangeError, String(faux));
  }
  assert.equal(serveur.vus.length, 0);
});

test('une ligne mal formée s’écarte seule, une clé en trop n’entre pas, une page mal formée est une panne', async () => {
  const { appeler } = lecteurDesRoutes(8000);
  const id = uuidDeQ(ROMA);
  const bonne = serveur.poser();
  const lireUnePage = (page, apres) => {
    serveur.detourner('GET /oeuvres/:id/critiques', () => json(200, page));
    return appeler('GET /oeuvres/:oeuvre/critiques', { id, apres });
  };
  const mauvaises = [null, 7, [], {}, { ...bonne, note: 11 }, { ...bonne, note: '6' }, { ...bonne, texte: 'court' }, { ...bonne, texte: 'x'.repeat(10_001) },
    { ...bonne, divulgache: 0 }, { ...bonne, auteur: 'moi' }, { ...bonne, posee: -1 }, { ...bonne, modifiee: -1 }];
  assert.deepEqual(await lireUnePage({ lignes: [{ ...bonne, admin: true }, ...mauvaises], suite: null }), { lignes: [bonne], suite: null, ecartees: mauvaises.length });
  for (const page of [null, [], true, {}, { lignes: {}, suite: null }, { lignes: [] }, { lignes: [], suite: 'x' }, { lignes: Array(21).fill(bonne), suite: null }]) {
    await assert.rejects(lireUnePage(page), /mal formée/, JSON.stringify(page)?.slice(0, 60));
  }
  // Une suite qui n'avance pas ferait relire la même page.
  await assert.rejects(lireUnePage({ lignes: [], suite: bonne.id }, bonne.id), /mal formée/);
});

test('les lignes sont celles du contrat, comme la page les connaît', () => {
  assert.deepEqual(LIGNES, { Oeuvre: LIGNES_DU_LANGAGE.Oeuvre, Critique: LIGNES_DU_LANGAGE.Critique });
});

test('contre un vrai serveur : ni redirection, ni réponse trop longue, trop lente ou d’un autre genre, ni cookie', async (t) => {
  globalThis.fetch = vraiFetch;
  const recues = [];
  let repondre;
  const vrai = http.createServer((requete, reponse) => {
    recues.push({ url: requete.url, methode: requete.method, entetes: requete.headers });
    repondre(reponse);
  });
  await new Promise((resoudre) => { vrai.listen(0, '127.0.0.1', resoudre); });
  t.after(() => new Promise((resoudre) => {
    vrai.close(resoudre);
    vrai.closeAllConnections();
  }));
  const { port } = vrai.address();
  const { appeler } = lecteurDesRoutes(port, { delai: 300 });
  const page = JSON.stringify({ lignes: [], suite: null });
  const enJson = { 'Content-Type': 'application/json; charset=utf-8', 'Set-Cookie': 'temoin=1' };

  repondre = (r) => r.writeHead(200, enJson).end(page);
  for (let i = 0; i < 2; i += 1) {
    assert.deepEqual(await appeler('GET /oeuvres'), { lignes: [], suite: null, ecartees: 0 });
  }
  for (const { url, methode, entetes } of recues) {
    assert.deepEqual([url, methode, entetes.host, entetes.cookie, entetes.authorization, entetes.origin, entetes.referer],
      ['/oeuvres', 'GET', `127.0.0.1:${port}`, undefined, undefined, undefined, undefined]);
  }

  recues.length = 0;
  repondre = (r) => r.writeHead(302, { ...enJson, Location: '/ailleurs' }).end(page);
  await assert.rejects(appeler('GET /oeuvres'));
  assert.deepEqual(recues.map((r) => r.url), ['/oeuvres'], 'la redirection n’est pas suivie');

  // Juste à la borne, puis un octet de plus.
  repondre = (r) => r.writeHead(200, enJson).end(page.padEnd(OCTETS_MAX));
  assert.equal((await appeler('GET /oeuvres')).suite, null);
  repondre = (r) => r.writeHead(200, enJson).end(page.padEnd(OCTETS_MAX + 1));
  await assert.rejects(appeler('GET /oeuvres'), /trop longue/);

  // Muet, puis arrêté au milieu de sa réponse : le délai vaut pour les deux.
  repondre = () => {};
  await assert.rejects(appeler('GET /oeuvres'), { name: 'TimeoutError' });
  repondre = (r) => r.writeHead(200, enJson).write('{');
  await assert.rejects(appeler('GET /oeuvres'), { name: 'TimeoutError' });
  // Le ramasse-miettes, qui passe quand il veut, ne doit pas emporter le délai avec la demande.
  setFlagsFromString('--expose-gc');
  const ramasser = setInterval(runInNewContext('gc'), 20);
  try {
    await assert.rejects(appeler('GET /oeuvres'), { name: 'TimeoutError' });
  } finally {
    clearInterval(ramasser);
  }

  repondre = (r) => r.writeHead(200, { 'Content-Type': 'text/html' }).end(page);
  await assert.rejects(appeler('GET /oeuvres'), /attendue \(200\)/);
  repondre = (r) => r.writeHead(503, enJson).end('{"erreur":"un secret"}');
  await assert.rejects(appeler('GET /oeuvres'), (erreur) => /\(503\)/.test(erreur.message) && !/secret/.test(erreur.message));
});

test('le serveur n’emprunte pas le guichet de la page, et ne parle qu’à cet ordinateur', () => {
  const racine = new URL('../serveur/', import.meta.url);
  const fichiers = [...readdirSync(racine), ...readdirSync(new URL('synthese/', racine)).map((nom) => `synthese/${nom}`)].filter((nom) => nom.endsWith('.js'));
  const code = new Map(fichiers.map((nom) => [nom, readFileSync(new URL(nom, racine), 'utf8').replace(/\/\*[\s\S]*?\*\/|^\s*\/\/.*$/gm, '')]));
  assert.deepEqual(fichiers.filter((nom) => /(?<!sec-)\bfetch\b/.test(code.get(nom))), ['critiques-du-langage.js', 'synthese/local.js']);
  assert.deepEqual(fichiers.filter((nom) => /reseau\.js|ouvrirLeLangage/.test(code.get(nom))), []);
  const lecteur = code.get('critiques-du-langage.js');
  assert.equal(lecteur.match(/\bfetch\b/g).length, 1);
  assert.match(lecteur, /await fetch\(`http:\/\/127\.0\.0\.1:\$\{port\}\$\{chemin/);
  assert.equal(lecteur.match(/https?:/g).length, 1);
});
