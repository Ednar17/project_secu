// Essais de TVmaze (outils/sources/index.js, outils/releves/) : la seule source ouverte sans clé que le programme appelle. Contre un
// faux serveur local, jamais le vrai. Ce que ses conditions demandent (DONNEES.md) : 20 appels par 10 secondes au plus, reculer sur
// 429, la citer avec un lien, et garder ses données sous sa licence, CC BY-SA 4.0.
import { after, afterEach, before, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import path from 'node:path';

import { relireReleve } from '../outils/catalogue/relecture.js';
import { AGENT } from '../outils/releves/client.js';
import { lancer, lireLaCommande } from '../outils/releves/commande.js';
import { SOURCES } from '../outils/sources/index.js';

const TVMAZE = SOURCES.find((s) => s.code === 'tvmaze');
const DEPART = Date.parse('2026-12-23T10:00:00Z');
let [serveur, local, dossier, demandes, repondre, maintenant, attentes, sorties, instants] = [];

before(async () => {
  serveur = createServer((demande, reponse) => {
    demandes.push({ url: demande.url, methode: demande.method, entetes: demande.headers });
    instants.push(maintenant);
    repondre(demande, reponse, demandes.length);
  });
  await new Promise((r) => serveur.listen(0, '127.0.0.1', r));
  local = `http://127.0.0.1:${serveur.address().port}`;
});
after(() => {
  serveur.closeAllConnections?.();
  serveur.close();
});
beforeEach(() => {
  dossier = mkdtempSync(path.join(tmpdir(), 'tvmaze-'));
  [demandes, attentes, sorties, instants, maintenant, repondre] = [[], [], [], [], DEPART, commeTvmaze()];
  poserLeCatalogue(Array.from({ length: 6 }, (_, i) => serie(i + 1)));
});
afterEach(() => rmSync(dossier, { recursive: true, force: true }));

const imdb = (n) => `tt${1_000_000 + n}`;
const serie = (n, plus = {}) => ({ q: `Q${n}`, type: 'serie', titre: `Série ${n}`, imdb: imdb(n), tmdb: null, trakt: null, scores: [], ...plus });
const poserLeCatalogue = (oeuvres) => writeFileSync(path.join(dossier, 'oeuvres.jsonl'), oeuvres.map((o) => `${JSON.stringify(o)}\n`).join(''));
const chez = (...noms) => path.join(dossier, 'brut', 'releves', 'tvmaze', ...noms);
const json = (reponse, corps, statut = 200, entetes = {}) => {
  reponse.writeHead(statut, { 'Content-Type': 'application/json', ...entetes });
  reponse.end(typeof corps === 'string' ? corps : JSON.stringify(corps));
};
/** Répond comme TVmaze : la recherche par IMDb renvoie ailleurs (301), et la fiche dit bien plus que ce qu'on garde. */
function commeTvmaze({ note = 8.2, connues = () => true, fiche = {} } = {}) {
  return (demande, reponse) => {
    const cherche = /^\/lookup\/shows\?imdb=tt([0-9]+)$/.exec(demande.url);
    if (cherche !== null) {
      const n = Number(cherche[1]) - 1_000_000;
      return connues(n) ? json(reponse, 'null', 301, { Location: `https://api.tvmaze.com/shows/${500 + n}` }) : json(reponse, 'null', 404);
    }
    const id = Number(demande.url.split('/').at(-1));
    return json(reponse, { id, name: 'Un nom', summary: '<p>Un résumé</p>', image: { medium: 'x.jpg' }, rating: { average: note },
      externals: { imdb: imdb(id - 500) }, ...fiche });
  };
}
const lance = (mots, plus = {}) => lancer(mots.split(' '), {
  catalogue: dossier, fichierDesCles: path.join(dossier, 'cles-absentes'), sortie: (t) => sorties.push(t), horloge: () => maintenant, hasard: () => 0,
  attendre: async (ms) => {
    attentes.push(ms);
    maintenant += ms;
  },
  envoyer: (adresse, options) => {
    const { origin, pathname, search } = new URL(adresse);
    assert.equal(origin, 'https://api.tvmaze.com');
    return fetch(`${local}${pathname}${search}`, options);
  },
  ...plus });
const cache = () => readdirSync(chez()).filter((f) => /^[0-9]{4}\.jsonl$/.test(f)).sort()
  .flatMap((f) => readFileSync(chez(f), 'utf8').trim().split('\n').map((l) => JSON.parse(l)));
const dit = () => sorties.join('\n');

test('à blanc par défaut : rien ne part et rien ne s’écrit, et il dit sa cadence', async () => {
  assert.equal(await lance('tvmaze'), 0, dit());
  assert.equal(demandes.length, 0);
  assert.ok(!existsSync(path.join(dossier, 'brut')));
  assert.match(dit(), /À blanc : rien n’est envoyé à TVmaze/);
  assert.match(dit(), /GET https:\/\/api\.tvmaze\.com\/lookup\/shows\?imdb=tt1000001 /);
  assert.doesNotMatch(dit(), /clé|\.env/, 'aucune clé : rien à en dire');
});

test('ses plafonds : 3 000 séries par lancement ; des films, jamais', () => {
  assert.equal(lireLaCommande(['tvmaze', '--envoyer', '--max', '3000']).max, 3000);
  assert.equal(lireLaCommande(['tvmaze', '--max', '3001']), null);
  assert.equal(lireLaCommande(['tvmaze', '--type', 'film']), null);
  assert.equal(lireLaCommande(['trakt', '--max', '501']), null, 'ceux de Trakt ne bougent pas');
});

test('pour de vrai : la série par son identifiant IMDb, puis sa fiche ; on n’en garde que la note, le numéro et le jour', async () => {
  assert.equal(await lance('tvmaze --envoyer'), 0, dit());
  assert.deepEqual(demandes.slice(0, 2).map((d) => d.url), ['/lookup/shows?imdb=tt1000001', '/shows/501']);
  assert.equal(demandes.length, 12);
  assert.ok(demandes.every((d) => d.methode === 'GET' && d.entetes['user-agent'] === AGENT && d.entetes.cookie === undefined));
  assert.deepEqual(cache()[0], ['Q1', { note: '8.2/10', par: 'tvmaze', source: 'TVmaze', methode: null, nombre: null, date: '2026-12-23', fiche: 501 }, '2026-12-23', 501]);
  assert.doesNotMatch(readFileSync(chez('0001.jsonl'), 'utf8'), /résumé|x\.jpg|Un nom/);
  assert.match(readFileSync(chez('LICENCE.txt'), 'utf8'), /TVmaze.*CC BY-SA 4\.0.*https:\/\/creativecommons\.org\/licenses\/by-sa\/4\.0\//s);
});

test('le numéro TVmaze que donne Wikidata évite la recherche ; sans aucun identifiant, la série ne se cherche pas par son titre', async () => {
  poserLeCatalogue([serie(1, { tvmaze: '501' }), serie(2, { imdb: null }), serie(3, { type: 'film' }), serie(4, { imdb: null, tvmaze: '1/../x' })]);
  assert.equal(await lance('tvmaze --envoyer'), 0, dit());
  assert.deepEqual(demandes.map((d) => d.url), ['/shows/501']);
});

test('jamais plus de 20 appels sur dix secondes, renvois et relances compris', async () => {
  poserLeCatalogue(Array.from({ length: 60 }, (_, i) => serie(i + 1)));
  const normal = commeTvmaze();
  repondre = (d, r, n) => (n === 31 ? json(r, 'null', 429) : normal(d, r));
  assert.equal(await lance('tvmaze --envoyer'), 0, dit());
  assert.equal(demandes.length, 121);
  instants.forEach((debut, i) => assert.ok(instants.filter((t) => t >= debut && t <= debut + 10_000).length <= 20, `à partir de l’appel ${i}`));
  assert.ok(attentes.some((ms) => ms >= 30_000), 'il a reculé sur 429');
});

test('--max compte des séries ; relancé, il reprend à la suivante', async () => {
  assert.equal(await lance('tvmaze --envoyer --max 2'), 2);
  assert.deepEqual(cache().map(([q]) => q), ['Q1', 'Q2']);
  assert.match(dit(), /Plafond de ce lancement atteint/);
  assert.equal(await lance('tvmaze --envoyer'), 0);
  assert.deepEqual(cache().map(([q]) => q), ['Q1', 'Q2', 'Q3', 'Q4', 'Q5', 'Q6']);
  assert.equal(demandes.length, 12, 'rien n’est demandé deux fois');
});

test('une série que TVmaze ne connaît pas, une autre sans note : retenues, et distinguées', async () => {
  repondre = (d, r) => commeTvmaze({ connues: (n) => n !== 2, note: d.url === '/shows/503' ? null : 7 })(d, r);
  assert.equal(await lance('tvmaze --envoyer'), 0, dit());
  assert.deepEqual(cache().slice(0, 3).map(([, releve, , numero]) => [releve?.note ?? null, numero]), [['7.0/10', 501], [null, null], [null, 503]]);
  assert.match(dit(), /4 notes, 1 œuvres sans note, 1 inconnues/);
});

test('un renvoi vers ailleurs ne se suit pas ; un 403 arrête tout', async () => {
  for (const vers of ['https://pirate.test/shows/1', 'http://api.tvmaze.com/shows/1', 'https://api.tvmaze.com/shows/1?x=1', 'https://api.tvmaze.com/people/1', '']) {
    demandes = [];
    repondre = (d, r) => json(r, 'null', 301, vers === '' ? {} : { Location: vers });
    assert.equal(await lance('tvmaze --envoyer'), 2, vers);
    assert.equal(demandes.length, 1, vers);
  }
  demandes = [];
  repondre = (d, r) => json(r, 'null', 403);
  assert.equal(await lance('tvmaze --envoyer'), 2);
  assert.equal(demandes.length, 1);
  assert.match(sorties.at(-1), /TVmaze refuse la demande \(403\)/);
  // Une fiche qui renvoie encore ailleurs : un seul renvoi, pas une chaîne.
  demandes = [];
  repondre = (d, r) => json(r, 'null', 301, { Location: 'https://api.tvmaze.com/shows/1' });
  assert.equal(await lance('tvmaze --envoyer'), 2);
  assert.equal(demandes.length, 2);
});

test('la fiche d’une autre série, ou une note qui ne tient pas debout, ne se lit pas', async () => {
  for (const fiche of [{ externals: { imdb: 'tt9999999' } }, { externals: null }, { rating: { average: '8' } }, { rating: { average: 11 } }, { rating: { average: 0 } }, { rating: null },
    { id: 'x' }, { id: -4 }]) {
    rmSync(chez(), { recursive: true, force: true });
    repondre = commeTvmaze({ fiche });
    assert.equal(await lance('tvmaze --envoyer'), 2, JSON.stringify(fiche));
    assert.ok(!existsSync(chez('0001.jsonl')), JSON.stringify(fiche));
  }
});

test('à la relecture, un relevé de TVmaze a son numéro et pas de nombre d’avis', () => {
  const bon = { note: '8.2/10', par: 'tvmaze', source: 'x', methode: null, nombre: null, date: '2026-12-23', fiche: 501 };
  assert.deepEqual(relireReleve(['Q1', bon], TVMAZE, '2026-12-23'), ['Q1', { ...bon, source: 'TVmaze' }]);
  for (const plus of [{ nombre: 4 }, { fiche: null }, { fiche: 'x' }, { fiche: 0 }, { note: '82/100' }, { date: '2027-01-01' }]) {
    assert.equal(relireReleve(['Q1', { ...bon, ...plus }], TVMAZE, '2026-12-23'), null, JSON.stringify(plus));
  }
});
