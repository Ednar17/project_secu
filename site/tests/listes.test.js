// Essais des premières pages gardées (serveur/listes.js) : la même réponse qu'en la calculant, octet pour octet ; des bornes que
// des demandes toutes différentes ne passent pas ; rien de gardé d'un catalogue à l'autre ; et la voie unique laissée de côté.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';

import { enJson, repondreALApi } from '../serveur/api.js';
import { PAR_PAGE, enMemoire } from '../serveur/catalogue.js';
import { Guichet } from '../serveur/guichet.js';
import { ListesGardees, MAX_LISTES, MAX_OCTETS_DE_LISTES, PAGES_GARDEES, cleDeListe } from '../serveur/listes.js';
import { HOTE, demarrer } from '../serveur/serveur.js';
import { FORMES, TRIS } from '../site/listes.js';

const oeuvres = (marque) => Array.from({ length: 4 * PAR_PAGE }, (_, i) => ({ q: `Q${i + 1}`, type: i % 3 === 0 ? 'serie' : 'film',
  formes: [], titre: `${marque} <${i}> « é »`, original: null, autre: null, annee: 1950 + (i % 70), fin: null, genres: ['drame'],
  pays: ['Japon'], par: [], role: 'realisation', minutes: null, saisons: null, episodes: null, imdb: null, tmdb: null, trakt: null,
  langues: 1 + (i % 9), scores: [] }));

const libre = () => new Guichet({ debits: { recherche: { reserve: 1e9, parSeconde: 1 }, lecture: { reserve: 1e9, parSeconde: 1 } } });

/** Toutes les demandes que le serveur garde, écrites comme la page les écrit. */
function gardables() {
  const types = [['', ''], ...Object.entries(FORMES).flatMap(([type, formes]) => ['', ...Object.keys(formes)].map((forme) => [type, forme]))];
  const demandes = [];
  for (const [type, forme] of types) {
    for (const tri of Object.keys(TRIS).filter((t) => t !== 'pertinence')) {
      for (const notees of [false, true]) {
        for (let page = 1; page <= PAGES_GARDEES; page += 1) {
          const p = new URLSearchParams({ ...(type && { type }), ...(forme && { forme }), ...(notees && { notees: 'oui' }), tri, page });
          demandes.push(`/api/oeuvres?${p}`);
        }
      }
    }
  }
  return demandes;
}

test('une liste gardée est la même, octet pour octet, que calculée ; toutes les demandes gardables tiennent ensemble', async () => {
  const catalogue = enMemoire(oeuvres('Film'));
  const gardees = new ListesGardees();
  const guichet = libre();
  const demandes = gardables();
  for (const cible of demandes) {
    const attendu = enJson((await repondreALApi(catalogue, cible, { guichet })).corps);
    const faite = await repondreALApi(catalogue, cible, { guichet, gardees });
    const reprise = await repondreALApi(catalogue, cible, { guichet, gardees });
    assert.deepEqual(faite.octets, attendu, cible);
    assert.equal(reprise.octets, faite.octets, `${cible} : le même bloc`);
    assert.deepEqual([reprise.statut, reprise.corps], [200, JSON.parse(attendu)]);
  }
  assert.equal(gardees.nombre, demandes.length);
  assert.ok(demandes.length <= MAX_LISTES, `${demandes.length} demandes pour ${MAX_LISTES} places`);
  assert.ok(gardees.octets <= MAX_OCTETS_DE_LISTES);
});

test('des variantes sans fin n’ajoutent rien : recherche, genre, pays, années, pages lointaines, écritures de la même demande', async () => {
  const catalogue = enMemoire(oeuvres('Film'));
  const gardees = new ListesGardees();
  const guichet = libre();
  const demander = (suite) => repondreALApi(catalogue, `/api/oeuvres?${suite}`, { guichet, gardees });
  await demander('type=film&page=1&tri=connues');
  // La même demande, écrite autrement : une seule entrée.
  for (const suite of ['type=film', 'page=1&type=film', 'tri=connues&type=film', 'type=fil%6D', 'type=film&&']) {
    assert.equal((await demander(suite)).statut, 200, suite);
  }
  assert.equal(gardees.nombre, 1);
  const poids = gardees.octets;
  for (let i = 0; i < 100; i += 1) {
    for (const suite of [`recherche=film${i}`, `genre=drame&page=${1 + i}`, `pays=Japon&page=${1 + i}`, `de=${1900 + i}`, `a=${1900 + i}`,
      `page=${PAGES_GARDEES + 1 + i}`, `inconnu=${i}`, `page=0${i}`, `type=film&forme=x${i}`]) {
      await demander(suite);
    }
  }
  assert.deepEqual([gardees.nombre, gardees.octets], [1, poids]);
  assert.equal(cleDeListe({ recherche: '', type: '', forme: '', genre: '', pays: '', de: null, a: null, notees: false, tri: 'connues',
    page: PAGES_GARDEES + 1 }), null);
});

test('sous une avalanche de clés, le nombre et le poids restent bornés ; le moins demandé part le premier', () => {
  const catalogue = {};
  const gardees = new ListesGardees({ listes: 5, octets: 1000 });
  assert.equal(gardees.lire(catalogue, 'a'), undefined);
  gardees.garder(catalogue, 'a', Buffer.alloc(10));
  for (let i = 0; i < 10_000; i += 1) {
    gardees.lire(catalogue, 'a'); // redemandée : elle reste
    gardees.garder(catalogue, `cle ${i}`, Buffer.alloc(i % 400));
    assert.ok(gardees.nombre <= 5 && gardees.octets <= 1000, `${gardees.nombre} listes, ${gardees.octets} octets`);
  }
  assert.equal(gardees.lire(catalogue, 'a')?.length, 10);
  assert.equal(gardees.lire(catalogue, 'cle 0'), undefined);
  const avant = [gardees.nombre, gardees.octets];
  gardees.garder(catalogue, 'trop', Buffer.alloc(1001));
  assert.deepEqual([gardees.nombre, gardees.octets], avant, 'plus lourde que la borne : pas gardée, et rien ne part pour elle');
});

test('un autre catalogue vide tout ; une liste calculée sur l’ancien n’est plus gardée', async () => {
  const [ancien, nouveau] = [enMemoire(oeuvres('Ancien')), enMemoire(oeuvres('Nouveau'))];
  const gardees = new ListesGardees();
  const titre = async (catalogue, page) => (await repondreALApi(catalogue, `/api/oeuvres?page=${page}`, { gardees })).corps.oeuvres[0].titre;
  assert.match(await titre(ancien, 1), /^Ancien/);
  assert.match(await titre(ancien, 2), /^Ancien/);
  assert.match(await titre(nouveau, 1), /^Nouveau/);
  assert.equal(gardees.nombre, 1);
  gardees.garder(ancien, 'en retard', Buffer.from('x'));
  assert.equal(gardees.nombre, 1);
});

test('une liste gardée ne prend pas la voie, même pleine ; le débit du client, lui, est toujours compté', async () => {
  const catalogue = enMemoire(oeuvres('Film'));
  const gardees = new ListesGardees();
  const guichet = new Guichet({ file: 0, debits: { recherche: { reserve: 3, parSeconde: 0.001 }, lecture: { reserve: 100, parSeconde: 1 } } });
  const demander = (suite, client = 'a') => repondreALApi(catalogue, `/api/oeuvres?${suite}`, { guichet, gardees, client });
  assert.equal((await demander('type=film')).statut, 200);
  let liberer;
  const tenue = guichet.passer(() => new Promise((resoudre) => { liberer = resoudre; }));
  assert.equal((await demander('type=film')).statut, 200);
  assert.equal((await demander('genre=drame', 'b')).statut, 429, 'pas gardée : la voie est prise');
  assert.equal((await demander('type=serie', 'b')).statut, 429, 'pas encore gardée : la voie est prise');
  assert.equal((await demander('type=film')).statut, 200);
  assert.equal((await demander('type=film')).statut, 429, 'la réserve de ce client est vide');
  liberer();
  await tenue;
});

test('le serveur sert une liste gardée sans la recalculer, avec les mêmes octets et la même longueur', async (t) => {
  const catalogue = enMemoire(oeuvres('Film'));
  const attendu = enJson(await catalogue.lister({ recherche: '', type: 'film', forme: '', genre: '', pays: '', de: null, a: null,
    notees: false, tri: 'connues', page: 1 }));
  const calculs = t.mock.method(catalogue, 'lister');
  const { serveur, port } = await demarrer({ port: 0, catalogue });
  const demander = (method) => new Promise((resoudre, rejeter) => {
    http.request({ host: HOTE, port, path: '/api/oeuvres?type=film', method, agent: false }, (reponse) => {
      const morceaux = [];
      reponse.on('data', (m) => morceaux.push(m));
      reponse.on('end', () => resoudre({ statut: reponse.statusCode, entetes: reponse.headers, corps: Buffer.concat(morceaux) }));
    }).on('error', rejeter).end();
  });
  try {
    const [faite, reprise, tete] = [await demander('GET'), await demander('GET'), await demander('HEAD')];
    for (const r of [faite, reprise]) {
      assert.deepEqual([r.statut, r.corps], [200, attendu]);
      assert.equal(r.entetes['content-type'], 'application/json; charset=utf-8');
    }
    assert.deepEqual([tete.statut, tete.entetes['content-length'], tete.corps.length], [200, `${attendu.length}`, 0]);
    assert.equal(calculs.mock.callCount(), 1);
  } finally {
    serveur.closeAllConnections();
    await new Promise((resoudre) => serveur.close(resoudre));
  }
});
