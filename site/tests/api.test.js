// Essais de ce que le serveur répond à la page (serveur/api.js), par de vraies requêtes : tout paramètre est dans une liste fermée
// ou dans ses bornes, et un titre piégé traverse sans jamais devenir autre chose qu'un texte.
import { after, before, test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';

import { PAR_PAGE, enMemoire } from '../serveur/catalogue.js';
import { HOTE, POLITIQUE, demarrer } from '../serveur/serveur.js';

const PIEGE = '</script><img src=x onerror=alert(1)>\u2028';
const oeuvre = (q, plus = {}) => ({ q: `Q${q}`, type: 'film', formes: [], titre: `Titre ${q}`, original: null, autre: null, annee: 2000,
  fin: null, genres: ['drame'], pays: ['Japon'], par: [], role: 'realisation', minutes: null, saisons: null, episodes: null, imdb: null,
  tmdb: null, trakt: null, langues: 1, scores: [], ...plus });
let serveur;
let port;

before(async () => {
  const catalogue = enMemoire([...Array.from({ length: 60 }, (_, i) => oeuvre(i + 1)), oeuvre(100, { titre: PIEGE, langues: 9 }),
    oeuvre(101, { type: 'serie', formes: ['mini'], titre: 'Une série' })]);
  ({ serveur, port } = await demarrer({ port: 0, catalogue }));
});
after(() => new Promise((resoudre) => {
  serveur.close(resoudre);
  serveur.closeAllConnections?.();
}));

function demander(chemin, options = {}) {
  return new Promise((resoudre, rejeter) => {
    const requete = http.request({ host: HOTE, port, path: chemin, agent: false, ...options }, (reponse) => {
      const morceaux = [];
      reponse.on('data', (m) => morceaux.push(m));
      reponse.on('end', () => {
        const texte = Buffer.concat(morceaux).toString('utf8');
        resoudre({ statut: reponse.statusCode, entetes: reponse.headers, texte, lu: () => JSON.parse(texte) });
      });
    });
    requete.on('error', rejeter);
    requete.end();
  });
}

test('l’état, l’accueil, une liste et une fiche', async () => {
  const etat = await demander('/api/etat');
  assert.equal(etat.statut, 200);
  assert.equal(etat.entetes['content-type'], 'application/json; charset=utf-8');
  assert.equal(etat.entetes['content-security-policy'], POLITIQUE);
  assert.equal(etat.entetes['x-content-type-options'], 'nosniff');
  assert.equal(etat.entetes['cross-origin-resource-policy'], 'same-origin');
  assert.equal(etat.entetes['access-control-allow-origin'], undefined);
  assert.deepEqual([etat.lu().films, etat.lu().series], [61, 1]);
  assert.ok('vedette' in (await demander('/api/accueil')).lu());
  const liste = (await demander('/api/oeuvres?type=film&page=2')).lu();
  assert.deepEqual([liste.oeuvres.length, liste.page, liste.pages, liste.total], [PAR_PAGE, 2, 3, 61]);
  assert.equal((await demander('/api/oeuvres/Q101')).lu().titre, 'Une série');
  assert.deepEqual((await demander('/api/oeuvres?type=serie&forme=mini&genre=drame&pays=Japon&de=1990&a=2010&tri=titre')).lu().oeuvres.map((o) => o.q), ['Q101']);
  assert.equal((await demander(`/api/oeuvres?recherche=${encodeURIComponent('une série')}`)).lu().oeuvres[0].q, 'Q101');
});

test('un paramètre inconnu, répété, vide ou hors de ses bornes est refusé', async () => {
  for (const suite of ['?inconnu=1', '?type=film&type=serie', '?type=', '?type=livre', '?type=__proto__', '?forme=mini', '?type=film&forme=mini',
    '?forme=constructor&type=film', '?genre=Drame', '?genre=toString', '?pays=Atlantide', '?pays=__proto__', '?de=1', '?de=99999', '?a=2e3',
    '?a=-2000', '?notees=non', '?tri=prix', '?tri=pertinence', '?tri=constructor', '?page=0', '?page=-1', '?page=1.5', '?page=01', '?page=1e3',
    '?page=99999999', '?page=2%00', '?recherche=', '?recherche=%00', '?recherche=%E2%80%AE', '?__proto__=1', '?constructor=1', '?page', '?=1',
    `?recherche=${'a'.repeat(700)}`]) {
    const r = await demander(`/api/oeuvres${suite}`);
    assert.equal(r.statut, 400, suite);
    assert.match(r.lu().erreur, /^[^<>]{5,80}$/, suite);
    assert.ok(!r.texte.includes('__proto__') && !r.texte.includes('Atlantide'), 'la réponse ne répète pas ce qu’on lui a dit');
  }
  assert.equal((await demander('/api/etat?x=1')).statut, 400);
  assert.equal((await demander('/api/oeuvres?')).statut, 200);
});

test('un mot que rien ne connaît revient coupé à quarante lettres, et simplifié : seule chose tapée que la réponse répète', async () => {
  const r = (await demander(`/api/oeuvres?recherche=${encodeURIComponent(`${'Éx'.repeat(50)}`)}`)).lu();
  assert.deepEqual(r.absents, ['ex'.repeat(20)]);
  const piege = (await demander(`/api/oeuvres?recherche=${encodeURIComponent('"><b>zqxj</b> javascript:zqxk()')}`)).lu();
  assert.match([...piege.absents, ...piege.corrections.map((c) => c.tape)].join(' '), /^[a-z0-9 ]+$/);
});

test('une adresse inconnue, un identifiant mal formé ou absent : introuvable', async () => {
  for (const chemin of ['/api', '/api/', '/api/autre', '/api/oeuvres/', '/api/oeuvres/1', '/api/oeuvres/Q0', '/api/oeuvres/Q', '/api/oeuvres/q1',
    '/api/oeuvres/Q1/scores', '/api/oeuvres/Q999999', '/api/oeuvres/Q4294967297', '/api/oeuvres/Q1%2F..', '/api/oeuvres/..%2F..%2Fserveur',
    '/API/etat', '/api/oeuvres.jsonl', '/api/oeuvres/__proto__']) {
    const r = await demander(chemin);
    assert.ok([400, 404].includes(r.statut), `${chemin} : ${r.statut}`);
  }
});

test('le reste du serveur s’applique aussi ici : méthodes, nom d’hôte, HEAD', async () => {
  assert.equal((await demander('/api/etat', { method: 'POST' })).statut, 405);
  assert.equal((await demander('/api/etat', { headers: { Host: `pirate.test:${port}` } })).statut, 421);
  const tete = await demander('/api/etat', { method: 'HEAD' });
  assert.deepEqual([tete.statut, tete.texte], [200, '']);
});

test('un titre piégé voyage en JSON sans un seul chevron, et revient tel quel', async () => {
  const r = await demander('/api/oeuvres/Q100');
  assert.ok(!r.texte.includes('<') && !r.texte.includes('\u2028'));
  assert.equal(r.lu().titre, PIEGE);
});

test('une très grande page demandée est vide, sans rien lire', async () => {
  const r = (await demander('/api/oeuvres?page=999999')).lu();
  assert.deepEqual([r.oeuvres, r.total], [[], 62]);
});

test('sans catalogue, le serveur le dit au lieu de tomber', async () => {
  const sans = await demarrer({ port: 0 });
  try {
    const r = await new Promise((resoudre) => http.get({ host: HOTE, port: sans.port, path: '/api/etat', agent: false }, (x) => resoudre(x.resume())));
    assert.equal(r.statusCode, 503);
  } finally {
    sans.serveur.closeAllConnections?.();
    await new Promise((resoudre) => sans.serveur.close(resoudre));
  }
});

/** Un serveur au catalogue factice, le temps d'un essai : `lister` y dure ce qu'on veut. */
async function avecCatalogue(lister, faire, options = {}) {
  const factice = { connait: () => true, lister, fiche: async (q) => ({ q }), etat: () => ({}), accueil: async () => ({}) };
  const s = await demarrer({ port: 0, catalogue: factice, ...options });
  try {
    await faire((chemin, options) => demander(chemin, { port: s.port, ...options }));
  } finally {
    s.serveur.closeAllConnections?.();
    await new Promise((resoudre) => s.serveur.close(resoudre));
  }
}

test('trop de recherches à la fois : une seule travaille, les autres attendent ou sont priées de revenir, et une fiche passe toujours', { timeout: 20_000 }, async () => {
  let [enCours, plusFort, liberer] = [0, 0, null];
  const porte = new Promise((resoudre) => {
    liberer = resoudre;
  });
  await avecCatalogue(async () => {
    enCours += 1;
    plusFort = Math.max(plusFort, enCours);
    await porte;
    enCours -= 1;
    return { total: 0 };
  }, async (vers) => {
    // Chacune d'une adresse de l'ordinateur à part : une seule adresse n'a que 8 connexions à la fois.
    const recherches = Array.from({ length: 20 }, (_, i) => vers('/api/oeuvres?recherche=a', { localAddress: `127.0.0.${2 + i}` }));
    // Les refus arrivent tout de suite, pendant que la première travaille encore.
    const premiere = await Promise.any(recherches);
    assert.equal(premiere.statut, 429);
    assert.match(premiere.entetes['retry-after'], /^[1-9]$/);
    assert.match(premiere.lu().erreur, /^[^<>]{5,80}$/);
    assert.equal((await vers('/api/oeuvres/Q1')).statut, 200);
    assert.equal((await vers('/api/etat')).statut, 200);
    liberer();
    const statuts = (await Promise.all(recherches)).map((r) => r.statut);
    assert.deepEqual([statuts.filter((x) => x === 200).length, statuts.filter((x) => x === 429).length], [9, 11]);
    assert.equal(plusFort, 1);
  });
});

test('un client qui insiste est freiné : 429 après sa réserve, sans toucher au catalogue', async () => {
  let appels = 0;
  await avecCatalogue(async () => {
    appels += 1;
    return { total: 0 };
  }, async (vers) => {
    const statuts = [];
    for (let i = 0; i < 60; i += 1) {
      // Une page lointaine : les premières sont gardées (tests/listes.test.js) et ne se recalculent pas.
      statuts.push((await vers('/api/oeuvres?page=4')).statut);
    }
    assert.ok(statuts.includes(429));
    assert.deepEqual(statuts.slice(0, 30), Array(30).fill(200), 'personne ne tourne trente pages d’un coup');
    assert.equal(appels, statuts.filter((x) => x === 200).length);
    assert.equal((await vers('/api/oeuvres/Q1')).statut, 200);
  });
});
