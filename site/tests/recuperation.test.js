// Essais de la récupération du catalogue (outils/wikidata/recuperation.js) avec un faux service : elle reprend où elle s'est
// arrêtée, commence par les œuvres qui ont un score, demande moins quand c'est trop lourd, et s'arrête quand la place manque.
import { afterEach, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

import { ServiceIndisponible } from '../outils/wikidata/client.js';
import { PLACE_MIN, noterLAttente, recuperer, rendreLeVerrou } from '../outils/wikidata/recuperation.js';
import { CLASSES } from '../outils/wikidata/requetes.js';

const E = 'http://www.wikidata.org/entity/';
const uri = (value) => ({ type: 'uri', value });
const texte = (value, langue) => ({ type: 'literal', value, ...(langue === undefined ? {} : { 'xml:lang': langue }) });
let dossier;

beforeEach(() => {
  dossier = mkdtempSync(path.join(tmpdir(), 'recuperation-'));
});
afterEach(() => rmSync(dossier, { recursive: true, force: true }));

/** Un faux Wikidata : 25 films (Q1 à Q25) et 5 séries (Q101 à Q105) ; Q20, Q103 et un jeu, Q900, ont un score. */
function fauxWikidata({ refuser = () => null } = {}) {
  const demandes = [];
  const films = Array.from({ length: 25 }, (_, i) => `Q${i + 1}`);
  const series = Array.from({ length: 5 }, (_, i) => `Q${i + 101}`);
  return {
    demandes,
    async demander(requete) {
      demandes.push(requete);
      const refus = refuser(requete, demandes.length);
      if (refus !== null) {
        throw refus;
      }
      const ids = [...requete.matchAll(/wd:(Q[0-9]+)/g)].map((m) => m[1]);
      if (/bd:slice/.test(requete)) {
        const [decalage, limite] = ['offset', 'limit'].map((m) => Number(new RegExp(`slice\\.${m} ([0-9]+)`).exec(requete)[1]));
        const tous = /p:P444/.test(requete) ? ['Q20', 'Q103', 'Q900'] : ids[0] === 'Q11424' ? films : ids[0] === 'Q5398426' ? series : [];
        return tous.slice(decalage, decalage + limite).map((q) => ({ f: uri(E + q) }));
      }
      if (/p:P444/.test(requete)) {
        return ids.map((q) => ({ f: uri(E + q), s: uri(`${E}statement/${q}`), note: texte('80%'), par: uri(`${E}Q500`),
          rang: uri('http://wikiba.se/ontology#NormalRank') }));
      }
      if (/\?nom/.test(requete) && !/LANG/.test(requete)) {
        return ids.map((q) => ({ e: uri(E + q), nom: texte(`Titel ${q}`, 'de') }));
      }
      if (/\?nom/.test(requete)) {
        return ids.map((q) => ({ e: uri(E + q), nom: texte(`Nom de ${q}`, 'fr') }));
      }
      return ids.flatMap((q) => [
        // Q7 n'a de titre ni en français, ni en anglais.
        ...(q === 'Q7' ? [] : [{ f: uri(E + q), p: uri('http://www.w3.org/2000/01/rdf-schema#label'), v: texte(`Titre ${q}`, 'fr') }]),
        { f: uri(E + q), p: uri('http://www.wikidata.org/prop/direct/P57'), v: uri(`${E}Q777`) }]);
    },
  };
}

const options = (client, plus = {}) => ({ client, dossier, parRequete: 10, parListe: 20, placeLibre: async () => 50e9, ...plus });
const lire = (...noms) => readFileSync(path.join(dossier, ...noms), 'utf8');
const oeuvresRangees = () => readdirSync(path.join(dossier, 'fiches')).sort()
  .flatMap((f) => lire('fiches', f).trim().split('\n').map((l) => JSON.parse(l).q));

test('tout est récupéré, les œuvres qui ont un score d’abord', async () => {
  const etat = await recuperer(options(fauxWikidata()));
  assert.equal(etat.fini, true);
  const ordre = oeuvresRangees();
  assert.equal(ordre.length, 30);
  assert.deepEqual(new Set(ordre.slice(0, 2)), new Set(['Q20', 'Q103']));
  assert.ok(!ordre.includes('Q900'), 'un jeu n’est pas au catalogue');
  assert.deepEqual(lire('scores', '0001.jsonl').trim().split('\n').map((l) => JSON.parse(l).q).sort(), ['Q103', 'Q20']);
  const noms = new Map(readdirSync(path.join(dossier, 'noms')).flatMap((f) => lire('noms', f).trim().split('\n').map((l) => JSON.parse(l))));
  assert.equal(noms.get('Q777'), 'Nom de Q777');
  assert.equal(noms.get('Q500'), 'Nom de Q500', 'la source d’un score');
  assert.deepEqual(lire('titres', '0001.jsonl'), '["Q7","Titel Q7"]\n', 'un titre dans une autre langue, pour celle qui n’en a pas');
  assert.ok(Object.keys(CLASSES).length > 20);
});

test('elle note quand elle a commencé, même reprise des jours plus tard, et quand elle a fini', async () => {
  const jour = (j) => () => Date.parse(`2026-12-${j}T10:00:00Z`);
  await recuperer(options(fauxWikidata({ refuser: (_, n) => (n === 5 ? new ServiceIndisponible('non') : null) }), { horloge: jour('01') }));
  await recuperer(options(fauxWikidata(), { horloge: jour('04') }));
  const etat = JSON.parse(lire('etat.json'));
  assert.deepEqual([etat.fini, etat.depuis, etat.quand], [true, '2026-12-01T10:00:00.000Z', '2026-12-04T10:00:00.000Z']);
});

test('interrompue, elle reprend sans redemander ce qu’elle a déjà', async () => {
  let fiches = 0;
  const coupure = fauxWikidata({ refuser: (r) => (/P1476/.test(r) && (fiches += 1) === 2
    ? new ServiceIndisponible('Le service refuse encore', { statut: 429 }) : null) });
  const arret = await recuperer(options(coupure));
  assert.equal(arret.fini, false);
  assert.match(arret.raison, /refuse encore/);
  assert.equal(oeuvresRangees().length, 10);
  const suite = fauxWikidata();
  assert.equal((await recuperer(options(suite))).fini, true);
  assert.equal(oeuvresRangees().length, 30);
  assert.equal(new Set(oeuvresRangees()).size, 30);
  assert.equal(suite.demandes.filter((r) => /P1476/.test(r)).length, 2, 'seulement les tranches qui manquent');
  assert.equal(suite.demandes.filter((r) => /bd:slice/.test(r)).length, 0, 'les listes sont gardées');
  const rien = fauxWikidata();
  assert.equal((await recuperer(options(rien))).fini, true);
  assert.equal(rien.demandes.length, 0);
});

test('une requête trop lourde se coupe en deux, et une œuvre qui résiste ne bloque pas les autres', async () => {
  const lourd = fauxWikidata({ refuser: (r) => {
    const ids = [...r.matchAll(/wd:(Q[0-9]+)/g)].map((m) => m[1]);
    return /P1476/.test(r) && ids.length > 5 ? new ServiceIndisponible('500', { tropLourde: true, statut: 500 }) : null;
  } });
  assert.equal((await recuperer(options(lourd))).fini, true);
  assert.equal(oeuvresRangees().length, 30);
  // Mais un service en panne n'est pas harcelé : quelques découpes, puis on s'arrête.
  rmSync(dossier, { recursive: true, force: true });
  const enPanne = fauxWikidata({ refuser: (r) => (/P1476/.test(r) ? new ServiceIndisponible('500', { tropLourde: true }) : null) });
  assert.equal((await recuperer(options(enPanne))).fini, false);
  assert.ok(enPanne.demandes.filter((r) => /P1476/.test(r)).length <= 4, String(enPanne.demandes.length));
});

test('elle s’arrête avant de remplir le disque, et quand le temps donné est passé', async () => {
  assert.equal(PLACE_MIN, 4 * 1024 ** 3);
  const client = fauxWikidata();
  const plein = await recuperer(options(client, { placeLibre: async () => 3.9 * 1024 ** 3 }));
  assert.equal(plein.fini, false);
  assert.match(plein.raison, /place/);
  assert.equal(client.demandes.length, 0);
  let maintenant = 0;
  const presse = await recuperer(options(fauxWikidata(), { horloge: () => (maintenant += 60_000), minutes: 5 }));
  assert.equal(presse.fini, false);
  assert.match(presse.raison, /temps/);
});

test('deux récupérations ne tournent jamais ensemble', async () => {
  writeFileSync(path.join(dossier, 'verrou.json'), JSON.stringify({ processus: process.pid }));
  const client = fauxWikidata();
  await assert.rejects(recuperer(options(client)), /déjà en cours/);
  assert.equal(client.demandes.length, 0);
  // Le verrou d'un programme qui n'existe plus ne bloque pas.
  writeFileSync(path.join(dossier, 'verrou.json'), JSON.stringify({ processus: 2 ** 22 + 7 }));
  assert.equal((await recuperer(options(client))).fini, true);
  assert.ok(!existsSync(path.join(dossier, 'verrou.json')), 'le verrou est rendu');
});

test('l’attente demandée par le service vaut aussi pour le lancement suivant', async () => {
  const debut = Date.parse('2026-12-23T10:00:00Z');
  noterLAttente(dossier, debut + 20 * 60_000);
  const client = fauxWikidata();
  const trop = await recuperer(options(client, { horloge: () => debut + 60_000 }));
  assert.equal(trop.fini, false);
  assert.match(trop.raison, /demandé d’attendre.*19 min/);
  assert.equal(client.demandes.length, 0, 'rien ne part');
  assert.ok(!existsSync(path.join(dossier, 'verrou.json')));
  assert.equal((await recuperer(options(client, { horloge: () => debut + 21 * 60_000 }))).fini, true);
  // Une note abîmée, ou plus longue que ce que le client accepte d'attendre, ne bloque pas pour toujours.
  for (const contenu of ['{', '"demain"', String(debut + 400 * 86_400_000), 'null']) {
    writeFileSync(path.join(dossier, 'pas-avant.json'), contenu);
    assert.equal((await recuperer(options(fauxWikidata(), { horloge: () => debut }))).fini, true, contenu);
  }
});

test('le verrou se rend à la main, et seulement le sien', () => {
  const verrou = path.join(dossier, 'verrou.json');
  rendreLeVerrou(dossier);
  writeFileSync(verrou, JSON.stringify({ processus: process.pid + 1 }));
  rendreLeVerrou(dossier);
  assert.ok(existsSync(verrou), 'celui d’un autre programme reste');
  writeFileSync(verrou, JSON.stringify({ processus: process.pid }));
  rendreLeVerrou(dossier);
  assert.ok(!existsSync(verrou));
});
