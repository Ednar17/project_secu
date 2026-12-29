// Essais du client du service de requêtes de Wikidata (outils/wikidata/client.js), sans réseau : une fausse réponse, une
// fausse horloge. Ce qui compte ici est la politesse : une requête à la fois, une pause, et l'arrêt quand on nous le demande.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir, userInfo } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import {
  ATTENTE_APRES_ERREUR, ESSAIS_MAX, PAUSE_MIN, SERVICE, ServiceIndisponible, agentAvec, creerClient, lireRetryAfter,
} from '../outils/wikidata/client.js';

/** Un moyen d'être joint, inventé : le vrai n'est écrit nulle part dans ce dépôt. */
const CONTACT = 'https://exemple.test/robot';

/** Un faux service : chaque appel rend la réponse suivante, et prend `duree` millisecondes à la fausse horloge. */
function fauxService(reponses, duree = 1000) {
  const vus = [];
  const attentes = [];
  let maintenant = 0;
  let ouvertes = 0;
  let plusOuvertes = 0;
  const client = creerClient({
    contact: CONTACT,
    horloge: () => maintenant,
    attendre: async (ms) => {
      attentes.push(ms);
      maintenant += ms;
    },
    envoyer: async (adresse, options) => {
      ouvertes += 1;
      plusOuvertes = Math.max(plusOuvertes, ouvertes);
      vus.push({ adresse, options, quand: maintenant });
      await new Promise((resoudre) => setImmediate(resoudre));
      maintenant += duree;
      ouvertes -= 1;
      const r = reponses.length > 1 ? reponses.shift() : reponses[0];
      if (r instanceof Error) {
        throw r;
      }
      return new Response(r.corps ?? '{"results":{"bindings":[]}}', { status: r.statut ?? 200, headers: r.entetes ?? {} });
    },
  });
  return { client, vus, attentes, plusOuvertes: () => plusOuvertes };
}

test('une requête part en POST vers le service officiel, avec un agent qui se nomme et sans rien de personnel', async () => {
  const { client, vus } = fauxService([{}]);
  assert.deepEqual(await client.demander('SELECT ?a WHERE { }'), []);
  assert.equal(SERVICE, 'https://query.wikidata.org/sparql');
  const [{ adresse, options }] = vus;
  assert.equal(adresse, SERVICE);
  assert.equal(options.method, 'POST');
  assert.equal(options.redirect, 'error');
  assert.equal(options.credentials, 'omit');
  assert.equal(options.headers['User-Agent'], agentAvec(CONTACT));
  assert.match(options.headers['Accept-Encoding'], /gzip/);
  assert.ok(options.signal instanceof AbortSignal, 'un délai');
  const agent = agentAvec(CONTACT);
  assert.match(agent, /^[A-Za-z]+Bot\/[0-9.]+ \([\x20-\x7e]+\) node\/[0-9]+\.[0-9]+\.[0-9]+$/);
  assert.ok(agent.includes(`contact : ${CONTACT})`) && agent.endsWith(` node/${process.versions.node}`));
  assert.doesNotMatch(agent.replace(CONTACT, ''), /@|https?:/);
  for (const nom of userInfo().username.split(/[^\p{L}]+/u).filter((n) => n.length >= 4)) {
    assert.ok(!agent.toLowerCase().includes(nom.toLowerCase()), 'un nom de personne');
  }
});

test('sans un moyen d’être joint, donné par le propriétaire, aucune requête ne part', () => {
  for (const contact of [undefined, null, '', ' ', 'x', 'une personne', 'http://exemple.test/', 'a@b', 'robot@exemple.test) Mozilla/5.0 (', 'robot@exemple.test\r\nX: 1', `robot@${'a'.repeat(200)}.test`]) {
    assert.throws(() => agentAvec(contact), /CONTACT_WIKIDATA/, String(contact));
    assert.throws(() => creerClient({ contact, envoyer: () => assert.fail('une requête est partie') }), /CONTACT_WIKIDATA/);
  }
  for (const contact of ['robot@exemple.test', 'https://www.wikidata.org/wiki/User:Exemple']) {
    assert.ok(agentAvec(contact).includes(contact));
  }
});

test('outils/recuperer.js refuse de démarrer sans CONTACT_WIKIDATA, et ne touche à rien', () => {
  const depot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
  const dossier = path.join(mkdtempSync(path.join(tmpdir(), 'contact-')), 'brut');
  // Le réseau est remplacé avant que le programme ne démarre : la première requête s'écrit, et tout s'arrête là.
  const sansReseau = 'data:text/javascript,globalThis.fetch=(a,o)=>{console.log(o.headers["User-Agent"]);process.exit(7)}';
  const lancer = (contact) => {
    const { CONTACT_WIKIDATA: _, ...env } = process.env;
    return spawnSync(process.execPath, ['--import', sansReseau, path.join(depot, 'outils', 'recuperer.js'), '--dossier', dossier],
      { env: contact === undefined ? env : { ...env, CONTACT_WIKIDATA: contact }, encoding: 'utf8', timeout: 20_000 });
  };
  try {
    for (const contact of [undefined, '', 'personne']) {
      const r = lancer(contact);
      assert.equal(r.status, 1, `${contact} : ${r.stdout}`);
      assert.match(r.stderr, /CONTACT_WIKIDATA/);
      assert.equal(r.stdout, '');
      assert.ok(!existsSync(dossier));
    }
    const oui = lancer(CONTACT);
    assert.equal(oui.status, 7);
    assert.ok(oui.stdout.includes(agentAvec(CONTACT)));
  } finally {
    rmSync(path.dirname(dossier), { recursive: true, force: true });
  }
});

test('Ctrl+C rend le verrou, et l’attente demandée est notée dès qu’elle est reçue', async () => {
  const depot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
  const dossier = mkdtempSync(path.join(tmpdir(), 'arret-'));
  try {
    // À la première requête, le verrou est là ; le programme reçoit alors un Ctrl+C.
    const arret = 'data:text/javascript,import{existsSync}from"node:fs";globalThis.fetch=()=>{console.log(existsSync(process.env.VERROU));process.emit("SIGINT")}';
    const r = spawnSync(process.execPath, ['--import', arret, path.join(depot, 'outils', 'recuperer.js'), '--dossier', dossier],
      { env: { ...process.env, CONTACT_WIKIDATA: CONTACT, VERROU: path.join(dossier, 'verrou.json') }, encoding: 'utf8', timeout: 20_000 });
    assert.deepEqual([r.stdout.trim(), r.status], ['true', 130]);
    assert.ok(!existsSync(path.join(dossier, 'verrou.json')));
  } finally {
    rmSync(dossier, { recursive: true, force: true });
  }
  const notees = [];
  let maintenant = 1e12;
  const client = creerClient({ contact: CONTACT, horloge: () => maintenant, noter: (quand) => notees.push(quand - maintenant), attendre: async (ms) => {
    maintenant += ms;
  }, envoyer: async () => (notees.length === 0 ? new Response('', { status: 429, headers: { 'Retry-After': '600' } }) : new Response('non', { status: 503 })) });
  await assert.rejects(client.demander('a'), ServiceIndisponible);
  assert.deepEqual(notees, [600_000, ATTENTE_APRES_ERREUR]);
});

test('le code ne donne aucun contact à la place du propriétaire', () => {
  const depot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
  // Ni adresse ni contact par défaut dans le code : seul le propriétaire en donne un.
  for (const nom of ['recuperer.js', 'wikidata/client.js']) {
    const code = readFileSync(path.join(depot, 'outils', nom), 'utf8');
    assert.doesNotMatch(code, /[\w.]+@[\w-]+\.[a-z]/i, nom);
    assert.doesNotMatch(code, /CONTACT_WIKIDATA[^\n]*(?:\?\?|\|\|)/, nom);
  }
});

test('jamais deux requêtes à la fois, et une pause au moins aussi longue que la requête d’avant', async () => {
  const { client, vus, plusOuvertes } = fauxService([{}], 4000);
  await Promise.all([1, 2, 3, 4].map((n) => client.demander(`SELECT ${n}`)));
  assert.equal(plusOuvertes(), 1);
  for (let i = 1; i < vus.length; i += 1) {
    assert.ok(vus[i].quand - (vus[i - 1].quand + 4000) >= 4000, 'moins de la moitié du temps de calcul permis');
  }
  const rapide = fauxService([{}], 10);
  await rapide.client.demander('a');
  await rapide.client.demander('b');
  assert.ok(rapide.vus[1].quand - rapide.vus[0].quand >= PAUSE_MIN + 10);
  assert.ok(PAUSE_MIN >= 1000);
});

test('sur 429, le client attend ce que le service demande, puis renvoie la même requête', async () => {
  const { client, vus, attentes } = fauxService([{ statut: 429, entetes: { 'Retry-After': '120' } }, {}]);
  await client.demander('SELECT 1');
  assert.equal(vus.length, 2);
  assert.ok(attentes.some((ms) => ms >= 120_000), String(attentes));
  // Sans délai annoncé, une minute au moins.
  const muet = fauxService([{ statut: 429 }, {}]);
  await muet.client.demander('SELECT 1');
  assert.ok(muet.attentes.some((ms) => ms >= 60_000), String(muet.attentes));
});

test('le client renonce après quelques refus, au lieu d’insister', async () => {
  const { client, vus } = fauxService([{ statut: 429, entetes: { 'Retry-After': '1' } }]);
  await assert.rejects(client.demander('SELECT 1'), ServiceIndisponible);
  assert.equal(vus.length, ESSAIS_MAX);
  assert.ok(ESSAIS_MAX <= 4);
  // Un refus définitif ne se rejoue pas : la requête est fausse, ou nous ne sommes pas les bienvenus.
  for (const statut of [400, 403]) {
    const refus = fauxService([{ statut }]);
    await assert.rejects(refus.client.demander('SELECT 1'), ServiceIndisponible, String(statut));
    assert.equal(refus.vus.length, 1);
  }
});

test('sur une erreur du service ou un délai dépassé, une longue attente, et l’appelant le sait', async () => {
  for (const panne of [{ statut: 500, corps: 'java.util.concurrent.TimeoutException' }, { statut: 503 },
    Object.assign(new Error('délai'), { name: 'TimeoutError' })]) {
    const { client, vus, attentes } = fauxService([panne]);
    await assert.rejects(client.demander('SELECT 1'), (e) => e instanceof ServiceIndisponible && e.tropLourde === true);
    assert.equal(vus.length, 1, 'la même requête, trop lourde, ne se renvoie pas');
    await client.demander('SELECT 2').catch(() => {});
    assert.ok(attentes.some((ms) => ms >= ATTENTE_APRES_ERREUR), 'la suivante attend');
  }
  assert.ok(ATTENTE_APRES_ERREUR >= 5 * 60_000);
});

test('une réponse démesurée ou mal formée ne passe pas', async () => {
  const gros = creerClient({ contact: CONTACT, envoyer: async () => new Response('x'.repeat(5000)), attendre: async () => {}, octetsMax: 4000 });
  await assert.rejects(gros.demander('SELECT 1'), /trop grosse/);
  for (const corps of ['<html>', '[]', '{"results":{}}', '{"results":{"bindings":3}}']) {
    const { client } = fauxService([{ corps }]);
    await assert.rejects(client.demander('SELECT 1'), ServiceIndisponible, corps);
  }
});

test('Retry-After : des secondes ou une date, jamais une valeur folle', () => {
  assert.equal(lireRetryAfter('30', 0), 60_000, 'une minute au moins');
  assert.equal(lireRetryAfter('300', 0), 300_000);
  assert.equal(lireRetryAfter('Thu, 01 Jan 1970 00:10:00 GMT', 0), 600_000);
  assert.equal(lireRetryAfter('n’importe quoi', 0), 60_000);
  assert.equal(lireRetryAfter(null, 0), 60_000);
  assert.equal(lireRetryAfter('999999999', 0), 6 * 3600_000, 'au-delà de six heures, on renonce plutôt que d’attendre');
});

test('après un 429, le client ralentit pour de bon : attendre puis reprendre la même allure le ferait refuser encore', async () => {
  const { client, vus } = fauxService([{}, { statut: 429, entetes: { 'Retry-After': '60' } }, {}], 3000);
  for (const requete of ['a', 'b', 'c', 'd']) {
    await client.demander(requete);
  }
  const ecarts = vus.slice(1).map((v, i) => v.quand - vus[i].quand - 3000);
  assert.equal(ecarts[0], 3000, 'avant : une pause aussi longue que la requête');
  assert.ok(ecarts[1] >= 60_000);
  assert.ok(ecarts[2] >= 6000 && ecarts[3] >= 6000, `après : deux fois plus longue (${ecarts})`);
  // Refusé sans cesse, il ralentit jusqu'à une limite, et ne s'arrête pas de lui-même entre deux requêtes acceptées.
  const souvent = fauxService([{ statut: 429 }, {}, { statut: 429 }, {}, { statut: 429 }, {}, { statut: 429 }, {}, {}], 1000);
  for (let i = 0; i < 6; i += 1) {
    await souvent.client.demander('x');
  }
  const [avant, apres] = souvent.vus.slice(-2);
  assert.equal(apres.quand - avant.quand, 9000);
});
