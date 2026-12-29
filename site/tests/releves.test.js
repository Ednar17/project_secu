// Essais de la boucle qui relève les notes de Trakt et de TMDB (outils/relever.js), contre un faux serveur local : jamais les vrais.
// Les clés sont inventées, le catalogue aussi, et l'horloge ne passe que quand le programme attend.
import { after, afterEach, before, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { assembler } from '../outils/catalogue/assemblage.js';
import { FRAICHEUR, ILLISIBLES_MAX, PLAFONDS } from '../outils/releves/boucle.js';
import { AGENT, ATTENTE_APRES_PANNE, ESSAIS_MAX } from '../outils/releves/client.js';
import { USAGE, lancer, lireLaCommande } from '../outils/releves/commande.js';
import { SOURCES } from '../outils/sources/index.js';

const RACINE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CLES = { TRAKT_CLIENT_ID: 'cle-inventee-trakt-0123456789', TMDB_JETON: 'jeton-invente-tmdb-0123456789' };
const DEPART = Date.parse('2026-12-23T10:00:00Z');
const JOUR = 24 * 3600_000;

let [serveur, local, dossier, demandes, repondre, maintenant, attentes, sorties] = [];

before(async () => {
  serveur = createServer((demande, reponse) => {
    demandes.push({ url: demande.url, methode: demande.method, entetes: demande.headers });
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
  dossier = mkdtempSync(path.join(tmpdir(), 'releves-'));
  [demandes, attentes, sorties, maintenant, repondre] = [[], [], [], DEPART, notes()];
  poserLeCatalogue(Array.from({ length: 8 }, (_, i) => serie(i + 1)));
  poserLesCles(CLES);
});
afterEach(() => rmSync(dossier, { recursive: true, force: true }));

const serie = (n, plus = {}) => ({ q: `Q${n}`, type: 'serie', titre: `Série ${n}`, imdb: `tt${1_000_000 + n}`, tmdb: `tv/${n}`, trakt: `shows/serie-${n}`, scores: [], ...plus });
const poserLeCatalogue = (oeuvres) => writeFileSync(path.join(dossier, 'oeuvres.jsonl'), oeuvres.map((o) => `${JSON.stringify(o)}\n`).join(''));
const poserLesCles = (cles) => writeFileSync(path.join(dossier, 'cles'), Object.entries(cles).map(([nom, valeur]) => `${nom}=${valeur}\n`).join(''));
const chez = (code, ...noms) => path.join(dossier, 'brut', 'releves', code, ...noms);
const json = (reponse, corps, statut = 200, entetes = {}) => {
  reponse.writeHead(statut, { 'Content-Type': 'application/json', ...entetes });
  reponse.end(typeof corps === 'string' ? corps : JSON.stringify(corps));
};
/** Répond comme les deux services, avec des textes et des affiches en plus. */
function notes({ note = 8.25, votes = 1200 } = {}) {
  return (demande, reponse) => json(reponse, { id: Number(demande.url.split('/').at(-1)), rating: note, votes, vote_average: note, vote_count: votes,
    overview: '<script>alert(1)</script>', poster_path: '/affiche.jpg', distribution: {} });
}
const refuser = (statut, entetes) => (demande, reponse) => json(reponse, { erreur: `non, ${CLES.TRAKT_CLIENT_ID}` }, statut, entetes);

/** Lance la commande, vers le faux serveur quoi qu'elle demande ; une autre origine que celles des deux sources fait échouer l'essai. */
const lance = (mots, plus = {}) => lancer(mots.split(' '), {
  catalogue: dossier, fichierDesCles: path.join(dossier, 'cles'), sortie: (t) => sorties.push(t), horloge: () => maintenant, hasard: () => 0,
  attendre: async (ms) => {
    attentes.push(ms);
    maintenant += ms;
  },
  envoyer: (adresse, options) => {
    const { origin, pathname, search } = new URL(adresse);
    assert.ok(['https://api.trakt.tv', 'https://api.themoviedb.org'].includes(origin), origin);
    return fetch(`${local}${pathname}${search}`, options);
  },
  ...plus });
const cache = (code) => readdirSync(chez(code)).filter((f) => /^[0-9]{4}\.jsonl$/.test(f)).sort()
  .flatMap((f) => readFileSync(chez(code, f), 'utf8').trim().split('\n').map((l) => JSON.parse(l)));
const compte = (code) => JSON.parse(readFileSync(chez(code, 'compte.json'), 'utf8'));
const dit = () => sorties.join('\n');

test('à blanc par défaut : il dit ce qu’il demanderait, n’envoie rien, n’écrit rien et n’ouvre pas les clés', async () => {
  rmSync(path.join(dossier, 'cles'));
  mkdirSync(path.join(dossier, 'cles')); // L'ouvrir échouerait.
  for (const code of ['trakt', 'tmdb']) {
    assert.equal(await lance(code), 0, dit());
  }
  assert.equal(demandes.length, 0);
  assert.ok(!existsSync(path.join(dossier, 'brut')));
  assert.match(dit(), /À blanc : rien n’est envoyé à Trakt/);
  assert.match(dit(), /GET https:\/\/api\.trakt\.tv\/shows\/serie-1\/ratings {3}\(Q1\)/);
  assert.match(dit(), /GET https:\/\/api\.themoviedb\.org\/3\/tv\/1 /);
});

test('un mot inconnu, mal écrit ou de trop arrête tout : rien ne part', async () => {
  for (const mots of ['', 'imdb', 'wikidata --envoyer', 'trakt --envoye', 'trakt --envoyer --effacer', 'trakt --max 501 --envoyer', 'trakt --max 0', 'trakt --max -1',
    'trakt --max', 'trakt --type jeu --envoyer', 'trakt tmdb --envoyer', '--envoyer trakt', 'constructor --envoyer']) {
    assert.equal(lireLaCommande(mots.split(' ')), null, mots);
    assert.equal(await lance(mots), 1);
  }
  assert.equal(demandes.length, 0);
  assert.deepEqual([...new Set(sorties)], [USAGE]);
});

test('sans clé, il s’arrête proprement et dit laquelle manque ; une clé mal copiée ne se montre pas', async () => {
  poserLesCles({ TMDB_JETON: CLES.TMDB_JETON, TRAKT_CLIENT_ID: '' });
  assert.equal(await lance('trakt --envoyer'), 1);
  assert.match(dit(), /Il manque TRAKT_CLIENT_ID.*Rien n’a été envoyé/);
  rmSync(path.join(dossier, 'cles'));
  assert.equal(await lance('tmdb --envoyer'), 1);
  assert.match(sorties.at(-1), /Il manque TMDB_JETON/);
  poserLesCles({ TRAKT_CLIENT_ID: 'une clé coupée en deux' });
  assert.equal(await lance('trakt --envoyer'), 1);
  assert.ok(!dit().includes('coupée'));
  assert.equal(demandes.length, 0);
});

test('pour de vrai : une demande par œuvre, la clé en en-tête et jamais dans l’adresse, et seulement la note, les votes et le jour', async () => {
  for (const [code, cle, valeur] of [['trakt', 'trakt-api-key', CLES.TRAKT_CLIENT_ID], ['tmdb', 'authorization', `Bearer ${CLES.TMDB_JETON}`]]) {
    demandes = [];
    assert.equal(await lance(`${code} --envoyer`), 0, dit());
    assert.equal(demandes.length, 8);
    for (const d of demandes) {
      assert.deepEqual([d.methode, d.entetes[cle], d.entetes['user-agent']], ['GET', valeur, AGENT]);
      assert.doesNotMatch(d.url, /\?|cle|jeton/);
    }
    assert.deepEqual(cache(code)[0], ['Q1', { note: '8.3/10', par: code, source: SOURCES.find((s) => s.code === code).nom, methode: null, nombre: 1200, date: '2026-12-23' }, '2026-12-23']);
    assert.ok(!readFileSync(chez(code, '0001.jsonl'), 'utf8').includes('affiche'));
  }
  assert.ok(Object.values(CLES).every((cle) => !dit().includes(cle)));
  assert.doesNotMatch(AGENT, /@|contact/);
  assert.ok(!existsSync(chez('trakt', 'verrou.json')), 'le verrou est rendu');
});

test('entre deux demandes, jamais moins que la pause de la source ; elle reste sous la moitié de ce que Trakt permet', async () => {
  await lance('trakt --envoyer');
  assert.equal(attentes.length, 7);
  const { pause } = SOURCES.find((s) => s.code === 'trakt');
  assert.ok(attentes.every((ms) => ms === pause), String(attentes));
  assert.ok((5 * 60_000) / pause <= 500 / 2);
  assert.ok(SOURCES.find((s) => s.code === 'tmdb').pause >= 1000);
});

test('ce qui est en cache ne se redemande pas avant son âge, et une source qui ne connaît pas l’œuvre s’en souvient aussi', async () => {
  repondre = (d, r) => (d.url.includes('serie-3/') ? json(r, {}, 404) : d.url.includes('serie-4/') ? json(r, { rating: 0, votes: 0 }) : notes()(d, r));
  assert.equal(await lance('trakt --envoyer'), 0);
  assert.deepEqual(cache('trakt').filter(([, releve]) => releve === null).map(([q]) => q), ['Q3', 'Q4']);
  assert.equal(await lance('trakt --envoyer'), 0);
  assert.equal(demandes.length, 8);
  maintenant = DEPART + (FRAICHEUR + 1) * JOUR;
  assert.equal(await lance('trakt --envoyer'), 0);
  assert.equal(demandes.length, 16);
});

test('le plafond d’un lancement et celui du jour tiennent, relances comprises ; le lendemain, il reprend à la suite', async () => {
  assert.equal(await lance('trakt --envoyer --max 3'), 2);
  assert.match(dit(), /Plafond de ce lancement atteint \(3 demandes\)/);
  assert.equal(await lance('trakt --envoyer --max 2'), 2);
  assert.deepEqual(demandes.map((d) => d.url), [1, 2, 3, 4, 5].map((n) => `/shows/serie-${n}/ratings`));
  writeFileSync(chez('trakt', 'compte.json'), JSON.stringify({ jour: '2026-12-23', envoyees: PLAFONDS.jour - 1, pasAvant: 0 }));
  assert.equal(await lance('trakt --envoyer'), 2);
  assert.equal(demandes.length, 6);
  assert.match(dit(), /Plafond du jour atteint/);
  maintenant += JOUR;
  assert.equal(await lance('trakt --envoyer'), 0);
  assert.equal(demandes.length, 8);
  assert.equal(new Set(demandes.map((d) => d.url)).size, 8);
});

test('un compte du jour illisible n’ouvre pas les vannes : rien ne part', async () => {
  mkdirSync(chez('trakt'), { recursive: true });
  for (const abime of ['{', '{}', '{"jour":"2026-12-23","envoyees":-5,"pasAvant":0}', '[]']) {
    writeFileSync(chez('trakt', 'compte.json'), abime);
    assert.equal(await lance('trakt --envoyer'), 2, abime);
    assert.match(sorties.at(-1), /compte\.json.*illisible/);
  }
  assert.equal(demandes.length, 0);
});

test('jamais plus d’œuvres que le plafond en tout, films et séries ensemble : ce n’est pas une copie du catalogue', async () => {
  poserLeCatalogue([...Array.from({ length: 30 }, (_, i) => serie(i + 1)), ...Array.from({ length: 30 }, (_, i) => serie(100 + i, { type: 'film', trakt: `movies/film-${i}`, tmdb: null }))]);
  mkdirSync(chez('trakt'), { recursive: true });
  // Le cache a déjà presque tout : 25 séries du catalogue, et d'autres.
  const deja = [...Array.from({ length: 25 }, (_, i) => `Q${i + 1}`), ...Array.from({ length: PLAFONDS.total - 28 }, (_, i) => `Q${9000 + i}`)];
  writeFileSync(chez('trakt', '0001.jsonl'), deja.map((q) => `${JSON.stringify([q, null, '2026-12-20'])}\n`).join(''));
  assert.equal(await lance('trakt --envoyer --type film'), 0);
  assert.equal(demandes.length, 3);
  assert.equal(await lance('trakt --envoyer'), 0);
  assert.equal(demandes.length, 3, 'le plafond est plein');
  assert.equal(new Set(cache('trakt').map(([q]) => q)).size, PLAFONDS.total);
});

test('des films, seuls ceux qui n’ont pas de note commune ; une œuvre sans identifiant ne se cherche pas par son titre', async () => {
  const s = (par) => ({ par, note: '8/10', methode: null, nombre: null, date: null });
  poserLeCatalogue([serie(1, { type: 'film', trakt: 'movies/a', scores: [s('Q37312'), s('Q31165')] }), serie(2, { type: 'film', trakt: 'movies/b', scores: [s('Q37312')] }),
    serie(3, { type: 'film', trakt: null, imdb: 'tt7654321' }), serie(4, { type: 'film', trakt: null, imdb: null }), serie(5)]);
  assert.equal(await lance('trakt --envoyer --type film'), 0);
  assert.deepEqual(demandes.map((d) => d.url), ['/movies/b/ratings', '/movies/tt7654321/ratings']);
});

test('429 : il attend ce que demande Retry-After, une minute au moins, puis reprend', async () => {
  repondre = (d, r, n) => (n === 2 ? refuser(429, { 'Retry-After': '120' })(d, r) : n === 4 ? refuser(429, { 'Retry-After': '1' })(d, r) : notes()(d, r));
  assert.equal(await lance('trakt --envoyer'), 0, dit());
  assert.deepEqual(attentes.filter((ms) => ms !== 1500), [120_000, 60_000]);
  assert.equal(cache('trakt').length, 8);
});

test('429 long ou répété : il s’arrête, et le lancement suivant respecte l’attente', async () => {
  repondre = refuser(429, { 'Retry-After': '3600' });
  assert.equal(await lance('trakt --envoyer'), 2);
  assert.equal(demandes.length, 1);
  assert.match(dit(), /à reprendre dans 60 min/);
  maintenant += 59 * 60_000;
  assert.equal(await lance('trakt --envoyer'), 2);
  assert.equal(demandes.length, 1, 'encore trop tôt');
  assert.match(sorties.at(-1), /encore 1 min/);
  maintenant += 2 * 60_000;
  repondre = refuser(429);
  assert.equal(await lance('trakt --envoyer'), 2);
  assert.equal(demandes.length, 1 + ESSAIS_MAX);
  assert.deepEqual(attentes, [60_000, 60_000]);
});

test('5xx et coupure : une attente qui double, puis il renonce ; rien de reçu n’est perdu, et il reprend à la suite', async () => {
  for (const panne of [refuser(503), (d, r) => r.destroy(), (d, r) => {
    r.writeHead(200, { 'Content-Length': '500' });
    r.write('{"rating": 8');
    setTimeout(() => r.destroy(), 5);
  }]) {
    rmSync(chez('trakt'), { recursive: true, force: true });
    [demandes, attentes, sorties] = [[], [], []];
    repondre = (d, r, n) => (n <= 2 ? notes()(d, r) : panne(d, r));
    assert.equal(await lance('trakt --envoyer'), 2, dit());
    assert.equal(demandes.length, 2 + ESSAIS_MAX);
    assert.deepEqual(attentes.filter((ms) => ms !== 1500), [30_000, 60_000]);
    assert.equal(cache('trakt').length, 2);
    assert.ok(compte('trakt').pasAvant >= maintenant + ATTENTE_APRES_PANNE);
    maintenant += ATTENTE_APRES_PANNE;
    repondre = notes();
    demandes = [];
    assert.equal(await lance('trakt --envoyer'), 0, dit());
    assert.equal(demandes.length, 6);
    assert.equal(new Set(cache('trakt').map(([q]) => q)).size, 8);
    maintenant += JOUR;
  }
});

test('clé refusée, redirection ou statut imprévu : il s’arrête sans insister, et ne répète rien de la réponse', async () => {
  for (const [statut, attendu] of [[401, /refuse la clé \(401\)/], [403, /refuse la clé \(403\)/], [420, /a répondu 420/], [400, /a répondu 400/]]) {
    demandes = [];
    repondre = refuser(statut);
    assert.equal(await lance('trakt --envoyer'), 2);
    assert.equal(demandes.length, 1, String(statut));
    assert.match(dit(), attendu);
  }
  // Une redirection emporterait la clé ailleurs : elle ne se suit pas.
  demandes = [];
  repondre = (d, r) => (d.url === '/vol' ? notes()(d, r) : json(r, '', 302, { Location: `${local}/vol` }));
  assert.equal(await lance('trakt --envoyer'), 2);
  assert.ok(demandes.every((d) => d.url !== '/vol'));
  assert.ok(!dit().includes(CLES.TRAKT_CLIENT_ID));
});

test('réponses mal formées ou hostiles : aucune n’entre, et après quelques-unes de suite il s’arrête', async () => {
  const hostiles = ['', 'null', '[]', '{"rating":8', '<html>', '{"rating":"8","votes":"9"}', '{"rating":1e999,"votes":5}', '{"rating":-3,"votes":5}', '{"rating":8,"votes":1e300}',
    '{"rating":8,"votes":3000000000}', '{"rating":8.1,"votes":2.5}', '{"__proto__":{"rating":8,"votes":9}}', '{"rating":{"toFixed":1},"votes":9}', '{"rating":null,"votes":null}'];
  for (const corps of hostiles) {
    rmSync(chez('trakt'), { recursive: true, force: true });
    demandes = [];
    repondre = (d, r) => json(r, corps);
    assert.equal(await lance('trakt --envoyer'), 2, corps);
    assert.equal(demandes.length, ILLISIBLES_MAX, corps);
    assert.ok(!existsSync(chez('trakt', '0001.jsonl')), corps);
  }
  assert.match(dit(), /réponses illisibles de suite : Trakt a dû changer de format/);
  assert.equal({}.rating, undefined);
  // Trop grosse : coupée, comptée comme une panne.
  repondre = (d, r) => json(r, `{"rating":8,"votes":9,"x":"${'y'.repeat(2 * 1024 * 1024)}"}`);
  rmSync(chez('trakt'), { recursive: true, force: true });
  assert.equal(await lance('trakt --envoyer'), 2);
  assert.ok(!existsSync(chez('trakt', '0001.jsonl')));
});

test('TMDB : une réponse sur une autre œuvre ne se lit pas ; après six mois, elle s’efface du disque', async () => {
  repondre = (d, r) => json(r, { id: d.url.endsWith('/2') ? 999 : Number(d.url.split('/').at(-1)), vote_average: 7, vote_count: 50 });
  assert.equal(await lance('tmdb --envoyer'), 0);
  assert.deepEqual(cache('tmdb').map(([q]) => q), ['Q1', 'Q3', 'Q4', 'Q5', 'Q6', 'Q7', 'Q8']);
  maintenant += 181 * JOUR;
  repondre = refuser(401);
  assert.equal(await lance('tmdb --envoyer'), 2);
  assert.ok(!existsSync(chez('tmdb', '0001.jsonl')), 'même quand la suite échoue');
});

test('--effacer retire toutes les réponses d’une source, sans rien envoyer, et garde le compte du jour', async () => {
  await lance('trakt --envoyer');
  await lance('tmdb --envoyer');
  demandes = [];
  assert.equal(await lance('trakt --effacer'), 0);
  assert.match(sorties.at(-1), /8 réponses de Trakt effacées/);
  assert.deepEqual([demandes.length, readdirSync(chez('trakt')), cache('tmdb').length], [0, ['compte.json'], 8]);
});

test('ce qu’il range est ce que la construction du catalogue sait lire, une ligne abîmée comprise dans le cache', async () => {
  mkdirSync(chez('trakt'), { recursive: true });
  writeFileSync(chez('trakt', '0001.jsonl'), '["Q1",null,"2026-12-23"]\npas du json\n[1,2]\n');
  assert.equal(await lance('trakt --envoyer'), 0);
  assert.deepEqual(readdirSync(chez('trakt')).sort(), ['0001.jsonl', '0002.jsonl', 'compte.json']);
  rmSync(chez('trakt', '0001.jsonl'));
  mkdirSync(path.join(dossier, 'brut', 'fiches'), { recursive: true });
  const fiche = { q: 'Q2', classes: ['Q5398426'], titres: { fr: 'Série 2' }, originaux: [], pays: [], realisation: [], creation: [], genres: [], minutes: [], langues: 1 };
  writeFileSync(path.join(dossier, 'brut', 'fiches', '0001.jsonl'), `${JSON.stringify(fiche)}\n`);
  const { oeuvres } = await assembler(path.join(dossier, 'brut'), '2026-12-23', ['trakt']);
  assert.deepEqual(JSON.parse(oeuvres[0]).scores.map((s) => [s.par, s.note, s.nombre]), [['trakt', '8.3/10', 1200]]);
});

test('un seul à la fois ; et sans catalogue, il le dit', async () => {
  mkdirSync(chez('trakt'), { recursive: true });
  writeFileSync(chez('trakt', 'verrou.json'), JSON.stringify({ processus: process.pid }));
  assert.equal(await lance('trakt --envoyer'), 1);
  assert.match(dit(), /déjà en cours/);
  assert.ok(existsSync(chez('trakt', 'verrou.json')), 'le verrou d’un autre ne se rend pas');
  rmSync(path.join(dossier, 'oeuvres.jsonl'));
  assert.equal(await lance('trakt'), 1);
  assert.match(sorties.at(-1), /n’est pas construit/);
  assert.equal(demandes.length, 0);
});

test('le vrai programme sans argument ne fait que dire son mode d’emploi ; le modèle des clés est vide et suivi par git, .env ne l’est pas', () => {
  const lance1 = spawnSync(process.execPath, [path.join(RACINE, 'outils', 'relever.js')], { encoding: 'utf8' });
  assert.deepEqual([lance1.status, lance1.stdout.trim()], [1, USAGE]);
  const modele = readFileSync(path.join(RACINE, '.env.exemple'), 'utf8').split(/\r?\n/).filter((l) => l !== '' && !l.startsWith('#'));
  assert.deepEqual(modele, SOURCES.flatMap((s) => s.cles).map((nom) => `${nom}=`));
  const ignores = readFileSync(path.join(RACINE, '.gitignore'), 'utf8').split(/\r?\n/);
  assert.ok(['.env', '.env.*', '!.env.exemple', 'donnees/catalogue/'].every((l) => ignores.includes(l)));
});
