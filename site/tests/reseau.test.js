// Essais du seul endroit où la page appelle le serveur (site/reseau.js) : quelques adresses sous api/, rien d'autre, et une
// réponse qui n'a pas la forme attendue ne passe pas.
import { afterEach, test } from 'node:test';
import assert from 'node:assert/strict';

import { enMemoire } from '../serveur/catalogue.js';
import { ErreurDeLApi, OCTETS_MAX, demander } from '../site/reseau.js';

const PAGE_VIDE = '{"total":0,"page":1,"pages":1,"oeuvres":[],"corrections":[],"absents":[],"coupee":false}';
const releve = (par, source, note) => ({ par, source, note, methode: null, nombre: null, date: '2024-05-02' });
const OEUVRE = { q: 'Q5', type: 'film', formes: [], titre: 'Cinq', original: 'Five', autre: null, annee: 2000, fin: null, genres: ['drame'], pays: ['France'],
  par: ['Une Personne'], role: 'realisation', minutes: [90, 90], saisons: null, episodes: null, imdb: null, tmdb: null, trakt: null, langues: 3,
  scores: [releve('Q150248', 'Metacritic', '80/100'), releve('Q37312', 'IMDb', '7/10'), releve('Q105584', 'Rotten Tomatoes', '7.5/10')] };

const vraiFetch = globalThis.fetch;
afterEach(() => {
  globalThis.fetch = vraiFetch;
});

function repondre(corps, { statut = 200, type = 'application/json; charset=utf-8', entetes = {} } = {}) {
  const vus = [];
  globalThis.fetch = async (adresse, options) => {
    vus.push({ adresse, options });
    return new Response(corps, { status: statut, headers: { 'Content-Type': type, ...entetes } });
  };
  return vus;
}

test('une demande part vers le serveur de la page, sans témoin ni redirection', async () => {
  const vus = repondre(PAGE_VIDE);
  assert.deepEqual(await demander('oeuvres', { type: 'film', recherche: 'a&b=c #é', page: '2', genre: '' }), JSON.parse(PAGE_VIDE));
  const [{ adresse, options }] = vus;
  assert.equal(adresse, 'api/oeuvres?type=film&recherche=a%26b%3Dc+%23%C3%A9&page=2');
  assert.equal(options.method ?? 'GET', 'GET');
  assert.deepEqual([options.credentials, options.redirect, options.referrerPolicy, options.cache], ['omit', 'error', 'no-referrer', 'no-store']);
  assert.ok(options.signal instanceof AbortSignal);
  const etat = repondre(JSON.stringify(enMemoire([OEUVRE]).etat()));
  await demander('etat');
  assert.equal(etat[0].adresse, 'api/etat');
});

test('aucune autre adresse ne se demande', async () => {
  const vus = repondre('{}');
  for (const chemin of ['', '/etat', '../secret', 'https://pirate.test/', '//pirate.test', 'oeuvres/', 'oeuvres/Q0', 'oeuvres/Q1/..', 'oeuvres/Q1?x=1', null, 'etat\n']) {
    await assert.rejects(demander(chemin), RangeError, String(chemin));
  }
  assert.equal(vus.length, 0);
});

test('chaque panne a son nom, et rien de ce que dit le serveur ne s’y recopie', async () => {
  const code = async () => demander('etat').then(() => 'rien', (e) => (e instanceof ErreurDeLApi ? e.code : e));
  repondre('{"erreur":"<b>"}', { statut: 404 });
  assert.equal(await code(), 'introuvable');
  repondre('{"erreur":"x"}', { statut: 400 });
  assert.equal(await code(), 'introuvable');
  repondre('{"erreur":"x"}', { statut: 500 });
  assert.equal(await code(), 'panne');
  repondre('{"erreur":"x"}', { statut: 429, entetes: { 'Retry-After': '0' } });
  assert.equal(await code(), 'occupe');
  repondre('Introuvable.', { statut: 404, type: 'text/plain' });
  assert.equal(await code(), 'panne', 'un serveur d’avant, qui n’a pas d’api');
  repondre('<!doctype html>', { type: 'text/html' });
  assert.equal(await code(), 'panne');
  repondre('{"total":');
  assert.equal(await code(), 'panne');
  repondre('"texte"');
  assert.equal(await code(), 'panne', 'un objet est attendu');
  repondre('null');
  assert.equal(await code(), 'panne');
  repondre(`{"a":"${'x'.repeat(OCTETS_MAX)}"}`);
  assert.equal(await code(), 'panne', 'une réponse démesurée');
  globalThis.fetch = async () => {
    throw new TypeError('secret');
  };
  assert.equal(await code(), 'panne');
});

test('un serveur occupé (429) : la page revient d’elle-même quand il le dit, deux fois au plus et jamais très longtemps après', async () => {
  let appels = 0;
  const repondreAinsi = (...statuts) => {
    appels = 0;
    globalThis.fetch = async () => {
      const [statut, apres] = statuts[Math.min(appels, statuts.length - 1)];
      appels += 1;
      return new Response(PAGE_VIDE, { status: statut, headers: { 'Content-Type': 'application/json', ...(apres === undefined ? {} : { 'Retry-After': apres }) } });
    };
  };
  repondreAinsi([429, '0'], [200]);
  assert.deepEqual(await demander('oeuvres'), JSON.parse(PAGE_VIDE));
  assert.equal(appels, 2);
  repondreAinsi([429, '0']);
  await assert.rejects(demander('oeuvres'), { code: 'occupe' });
  assert.equal(appels, 3);
  // Une attente mal dite, ou démesurée : on ne la croit pas, on renonce tout de suite.
  for (const apres of ['3600', '-1', 'demain', '', undefined]) {
    repondreAinsi([429, apres]);
    await assert.rejects(demander('oeuvres'), { code: 'occupe' });
    assert.equal(appels, 1, String(apres));
  }
});

test('une réponse du serveur qui n’a pas la forme attendue est une panne, pas une erreur dans la vue', async () => {
  const catalogue = enMemoire([OEUVRE]);
  const vraies = { etat: catalogue.etat(), accueil: await catalogue.accueil(), oeuvres: await catalogue.lister({ recherche: '', type: '', forme: '', genre: '', pays: '',
    de: null, a: null, notees: false, tri: 'connues', page: 1 }), 'oeuvres/Q5': await catalogue.fiche('Q5') };
  assert.equal(vraies.oeuvres.oeuvres.length, 1);
  assert.notEqual(vraies.accueil.vedette, null);
  for (const [chemin, vraie] of Object.entries(vraies)) {
    repondre(JSON.stringify(vraie));
    assert.deepEqual(await demander(chemin), JSON.parse(JSON.stringify(vraie)), chemin);
    // Une réponse à laquelle manque un des champs que la page lit, ou qui en a un d'un autre genre.
    for (const cle of Object.keys(vraie).filter((c) => !['autre', 'imdb', 'tmdb', 'trakt', 'langues', 'avecNoteCommune'].includes(c) && !(c === 'formes' && chemin === 'etat'))) {
      // Un serveur d'avant TVmaze ne le dit pas : la page s'en passe.
      for (const faux of [...(cle === 'seriesAvecNoteCommune' ? [] : [undefined]), { a: 1 }, [null]]) {
        repondre(JSON.stringify({ ...vraie, [cle]: faux }));
        await assert.rejects(demander(chemin), { code: 'panne' }, `${chemin} ${cle} ${JSON.stringify(faux)}`);
      }
    }
  }
  const page = (plus) => JSON.stringify({ ...vraies.oeuvres, oeuvres: [{ ...vraies.oeuvres.oeuvres[0], ...plus }] });
  for (const plus of [{ q: 'Q5/../..' }, { q: 'javascript:1' }, { type: 'autre' }, { note: 101 }, { note: '90' }, { annee: 1.5 }, { par: 'texte' }]) {
    repondre(page(plus));
    await assert.rejects(demander('oeuvres'), { code: 'panne' }, JSON.stringify(plus));
  }
  // Une autre œuvre que celle demandée.
  repondre(JSON.stringify(vraies['oeuvres/Q5']));
  await assert.rejects(demander('oeuvres/Q6'), { code: 'panne' });
});
