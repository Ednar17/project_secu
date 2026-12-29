// Essais du serveur local (serveur/serveur.js). Il est démarré sur un port libre de 127.0.0.1, interrogé par des
// requêtes brutes (pour envoyer des chemins que fetch ou http.request corrigeraient), puis arrêté. Le dossier de
// travail est créé sous tests/ (ignoré par git) et effacé à la fin.
import { after, before, test } from 'node:test';
import assert from 'node:assert/strict';
import {
  mkdirSync, mkdtempSync, readdirSync, readFileSync, rmdirSync, rmSync, symlinkSync, unlinkSync, writeFileSync,
} from 'node:fs';
import { promises as fsp } from 'node:fs';
import http from 'node:http';
import net from 'node:net';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import {
  HOTE, LONGUEUR_MAX_CIBLE, MAX_CONNEXIONS, TYPES, analyserCible, demarrer, resoudreLaRacine,
} from '../serveur/serveur.js';
import { Guichet, REGLAGES } from '../serveur/guichet.js';

const ICI = path.dirname(fileURLToPath(import.meta.url));
let travail;
let racine;
let lien = null;
let serveur;
let port;

before(async () => {
  travail = mkdtempSync(path.join(ICI, '.travail-'));
  racine = path.join(travail, 'racine');
  const dehors = path.join(travail, 'dehors');
  mkdirSync(path.join(racine, 'sous'), { recursive: true });
  mkdirSync(path.join(racine, 'dossier.js'), { recursive: true });
  mkdirSync(dehors, { recursive: true });
  writeFileSync(path.join(racine, 'index.html'), '<!doctype html><title>essai</title>');
  writeFileSync(path.join(racine, 'app.js'), 'export const essai = 1;\n');
  writeFileSync(path.join(racine, 'styles.css'), 'body { color: black; }\n');
  writeFileSync(path.join(racine, 'sous', 'page.html'), '<p>sous</p>');
  // Les fichiers à protéger ont un type servi (.html) : seule la garde essayée peut les refuser, pas leur extension.
  writeFileSync(path.join(racine, '.secret.html'), 'caché');
  writeFileSync(path.join(racine, 'notes.md'), 'pas servi');
  writeFileSync(path.join(racine, 'note.txt'), 'une note posée là par mégarde');
  writeFileSync(path.join(racine, 'favicon.ico'), 'pas une icône');
  writeFileSync(path.join(dehors, 'secret.html'), 'hors de la racine');
  try {
    symlinkSync(dehors, path.join(racine, 'lien'), 'junction');
    lien = path.join(racine, 'lien');
  } catch {
    lien = null;
  }
  ({ serveur, port } = await demarrer({ racine, port: 0 }));
});

after(async () => {
  if (serveur) {
    await new Promise((resoudre) => {
      serveur.close(resoudre);
      serveur.closeAllConnections?.();
    });
  }
  // La jonction est retirée d'abord, seule : l'effacement du dossier de travail ne la traverse jamais.
  if (lien !== null) {
    try {
      unlinkSync(lien);
    } catch {
      rmdirSync(lien);
    }
  }
  if (travail) {
    rmSync(travail, { recursive: true, force: true });
  }
});

/** Envoie une requête HTTP/1.1 brute et rend { statut, entetes, corps }. */
function requete(cible, { methode = 'GET', hote = `${HOTE}:${port}`, entetes = [] } = {}) {
  return new Promise((resoudre, rejeter) => {
    const socket = net.createConnection({ host: HOTE, port });
    const morceaux = [];
    socket.setTimeout(5000, () => socket.destroy(new Error('délai dépassé')));
    socket.on('data', (m) => morceaux.push(m));
    socket.on('error', rejeter);
    socket.on('close', () => {
      const brut = Buffer.concat(morceaux).toString('utf8');
      const fin = brut.indexOf('\r\n\r\n');
      const tete = fin === -1 ? brut : brut.slice(0, fin);
      const [ligne, ...lignes] = tete.split('\r\n');
      const statut = Number((ligne.match(/^HTTP\/1\.[01] (\d{3})/) ?? [])[1]);
      const entetesLus = {};
      for (const l of lignes) {
        const deuxPoints = l.indexOf(':');
        if (deuxPoints > 0) {
          entetesLus[l.slice(0, deuxPoints).trim().toLowerCase()] = l.slice(deuxPoints + 1).trim();
        }
      }
      resoudre({ statut, entetes: entetesLus, corps: fin === -1 ? '' : brut.slice(fin + 4) });
    });
    const lignesHote = hote === null ? [] : [`Host: ${hote}`];
    // write et non end : le serveur ferme lui-même la connexion après sa réponse (Connection: close) ; une
    // demi-fermeture côté client couperait une réponse encore en préparation.
    socket.write([`${methode} ${cible} HTTP/1.1`, ...lignesHote, 'Connection: close', ...entetes, '', ''].join('\r\n'));
  });
}

test('il écoute sur 127.0.0.1 seulement', () => {
  const adresse = serveur.address();
  assert.equal(adresse.address, '127.0.0.1');
  assert.equal(adresse.family, 'IPv4');
});

test('la page d’accueil est servie avec les en-têtes de sécurité', async () => {
  const r = await requete('/');
  assert.equal(r.statut, 200);
  assert.equal(r.entetes['content-type'], 'text/html; charset=utf-8');
  assert.equal(r.corps, '<!doctype html><title>essai</title>');
  assert.match(r.entetes['content-security-policy'], /default-src 'none'/);
  assert.match(r.entetes['content-security-policy'], /frame-ancestors 'none'/);
  assert.equal(r.entetes['x-content-type-options'], 'nosniff');
  assert.equal(r.entetes['referrer-policy'], 'no-referrer');
  assert.equal(r.entetes['cache-control'], 'no-store');
  assert.equal((await requete('/index.html')).statut, 200);
  assert.equal((await requete('/?q=1')).statut, 200);
});

test('les types servis', async () => {
  const js = await requete('/app.js');
  assert.equal(js.statut, 200);
  assert.equal(js.entetes['content-type'], 'text/javascript; charset=utf-8');
  const css = await requete('/styles.css');
  assert.equal(css.entetes['content-type'], 'text/css; charset=utf-8');
  assert.equal((await requete('/sous/page.html')).statut, 200);
});

test('HEAD donne les en-têtes sans le corps ; les autres méthodes sont refusées', async () => {
  const tete = await requete('/styles.css', { methode: 'HEAD' });
  assert.equal(tete.statut, 200);
  assert.equal(tete.corps, '');
  assert.equal(tete.entetes['content-length'], String(Buffer.byteLength('body { color: black; }\n')));
  for (const methode of ['POST', 'PUT', 'DELETE', 'OPTIONS', 'PATCH']) {
    const r = await requete('/', { methode, entetes: ['Content-Length: 0'] });
    assert.equal(r.statut, 405, methode);
    assert.equal(r.entetes.allow, 'GET, HEAD');
  }
});

test('aucune remontée de chemin, sous aucune forme', async () => {
  assert.ok(Object.hasOwn(TYPES, '.html'), 'la cible doit avoir un type servi, sinon l’essai ne prouve rien');
  const essais = [
    '/../dehors/secret.html',
    '/sous/../../dehors/secret.html',
    '/%2e%2e/dehors/secret.html',
    '/%2E%2E%2Fdehors%2Fsecret.html',
    '/sous%2f..%2f..%2fdehors%2fsecret.html',
    '/..%5cdehors%5csecret.html',
    '/%252e%252e/dehors/secret.html',
    '/sous/./page.html',
    '/.%2e/dehors/secret.html',
    '/C:/Windows/win.ini',
    '/%43%3A%5CWindows%5Cwin.ini',
  ];
  for (const cible of essais) {
    const r = await requete(cible);
    assert.ok(r.statut === 400 || r.statut === 404, `${cible} : ${r.statut}`);
    assert.doesNotMatch(r.corps, /hors de la racine/, cible);
  }
});

test('ni fichier caché, ni flux NTFS, ni nom réservé, ni octet nul', async () => {
  const essais = ['/.secret.html', '/%2esecret.html', '/index.html.', '/index.html%20', '/index.html::$DATA',
    '/index.html%3A%3A%24DATA', '/index.html%00.js', '/CON.html', '/nul.js', '/INDEX~1.HTM', '/%E9.html'];
  for (const cible of essais) {
    const r = await requete(cible);
    assert.ok(r.statut === 400 || r.statut === 404, `${cible} : ${r.statut}`);
    assert.doesNotMatch(r.corps, /caché/, cible);
  }
});

test('seuls les types du site sont servis : ni .txt ni .ico', async () => {
  assert.deepEqual(Object.keys(TYPES).sort(), ['.css', '.html', '.js', '.svg']);
  // Les extensions servies sont exactement celles des fichiers du site.
  const site = path.resolve(ICI, '..', 'site');
  const presentes = [...new Set(readdirSync(site, { recursive: true }).map((f) => path.extname(f)).filter(Boolean))].sort();
  assert.deepEqual(presentes, Object.keys(TYPES).sort());
  for (const cible of ['/note.txt', '/favicon.ico']) {
    const r = await requete(cible);
    assert.equal(r.statut, 404, cible);
    assert.doesNotMatch(r.corps, /mégarde|icône/, cible);
  }
});

test('au plus 32 connexions ouvertes à la fois', async () => {
  const { serveur: s, port: p } = await demarrer({ racine, port: 0 });
  const ouvertes = [];
  try {
    assert.equal(s.maxConnections, MAX_CONNEXIONS);
    assert.equal(MAX_CONNEXIONS, 32);
    for (let i = 0; i < MAX_CONNEXIONS; i += 1) {
      ouvertes.push(await new Promise((resoudre, rejeter) => {
        // Quatre adresses de l'ordinateur, huit connexions chacune : c'est le plafond de tous qu'on essaie ici.
        const socket = net.createConnection({ host: HOTE, port: p, localAddress: `127.0.0.${2 + (i % 4)}` }, () => resoudre(socket));
        socket.on('error', rejeter);
      }));
    }
    // Les 32 premières sont acceptées par le serveur avant la suivante.
    await new Promise((resoudre) => {
      const attendre = () => s.getConnections((e, n) => (n >= MAX_CONNEXIONS ? resoudre() : setTimeout(attendre, 10)));
      attendre();
    });
    // La suivante est fermée aussitôt, sans réponse.
    const derniere = await new Promise((resoudre) => {
      const socket = net.createConnection({ host: HOTE, port: p });
      const morceaux = [];
      socket.on('data', (m) => morceaux.push(m));
      socket.on('error', () => {});
      socket.on('connect', () => socket.write(`GET / HTTP/1.1\r\nHost: ${HOTE}:${p}\r\nConnection: close\r\n\r\n`));
      socket.on('close', () => resoudre(Buffer.concat(morceaux).toString('utf8')));
      socket.setTimeout(3000, () => socket.destroy());
    });
    assert.equal(derniere, '');
  } finally {
    for (const socket of ouvertes) {
      socket.destroy();
    }
    await new Promise((resoudre) => {
      s.close(resoudre);
      s.closeAllConnections?.();
    });
  }
});

test('pas de listage de dossier, pas de type inconnu', async () => {
  assert.equal((await requete('/sous/')).statut, 404);
  assert.equal((await requete('/sous')).statut, 404);
  assert.equal((await requete('/dossier.js')).statut, 404);
  assert.equal((await requete('/notes.md')).statut, 404);
  assert.equal((await requete('/absent.html')).statut, 404);
  assert.equal((await requete('//index.html')).statut, 400);
});

test('un lien qui sort de la racine n’est pas suivi', { skip: false }, async (t) => {
  if (lien === null) {
    t.skip('jonction impossible à créer ici');
    return;
  }
  const r = await requete('/lien/secret.html');
  assert.equal(r.statut, 404);
  assert.doesNotMatch(r.corps, /hors de la racine/);
});

test('seuls 127.0.0.1 et localhost sont des noms de ce serveur', async () => {
  assert.equal((await requete('/', { hote: `localhost:${port}` })).statut, 200);
  for (const hote of ['exemple.test', `exemple.test:${port}`, `127.0.0.1:${port + 1}`, '127.0.0.1']) {
    assert.equal((await requete('/', { hote })).statut, 421, hote);
  }
  const sansHote = await requete('/', { hote: null });
  assert.ok(sansHote.statut === 400 || sansHote.statut === 421, String(sansHote.statut));
});

test('une autre page ne déclenche rien ici : seule la page du serveur, ou une adresse ouverte à la main', async () => {
  const chez = `http://${HOTE}:${port}`;
  for (const cible of ['/', '/app.js', '/api/etat', '/api/oeuvres?recherche=a']) {
    const libre = (await requete(cible)).statut;
    assert.notEqual(libre, 403, cible);
    for (const entetes of [['Sec-Fetch-Site: none'], ['Sec-Fetch-Site: same-origin'], ['Sec-Fetch-Site: same-origin', `Origin: ${chez}`], [`Origin: ${chez}`]]) {
      assert.equal((await requete(cible, { entetes })).statut, libre, `${cible} ${entetes}`);
    }
    // Une autre page du web, une autre page de cet ordinateur (un autre port), un cadre sans origine, un en-tête répété ou inventé.
    for (const entetes of [['Sec-Fetch-Site: cross-site'], ['Sec-Fetch-Site: same-site'], ['Sec-Fetch-Site: '], ['Sec-Fetch-Site: autre'],
      ['Sec-Fetch-Site: same-origin', 'Sec-Fetch-Site: cross-site'], ['Origin: https://pirate.test'], ['Origin: null'], ['Origin: '],
      [`Origin: http://${HOTE}:${port + 1}`], [`Origin: https://${HOTE}:${port}`], [`Origin: http://localhost:${port}`],
      ['Sec-Fetch-Site: none', 'Origin: https://pirate.test']]) {
      const r = await requete(cible, { entetes });
      assert.equal(r.statut, 403, `${cible} ${entetes}`);
      assert.equal(r.entetes['access-control-allow-origin'], undefined);
      assert.doesNotMatch(r.corps, /pirate/);
    }
  }
  const memeNom = await requete('/', { hote: `localhost:${port}`, entetes: [`Origin: http://localhost:${port}`] });
  assert.equal(memeNom.statut, 200, 'l’origine est celle du nom demandé');
});

/** Les en-têtes qu'un navigateur met quand une autre page suit un lien (Dest « document ») ou charge autre chose. */
const depuis = (site, mode, dest, plus = []) => [`Sec-Fetch-Site: ${site}`, `Sec-Fetch-Mode: ${mode}`, `Sec-Fetch-Dest: ${dest}`, ...plus];
const lienSuivi = (plus) => depuis('cross-site', 'navigate', 'document', plus);

test('un lien vers une page, cliqué depuis un autre site, s’ouvre', async () => {
  for (const site of ['cross-site', 'same-site']) {
    for (const cible of ['/', '/index.html?x=1', '/sous/page.html']) {
      const r = await requete(cible, { entetes: depuis(site, 'navigate', 'document', ['Sec-Fetch-User: ?1']) });
      assert.equal(r.statut, 200, `${site} ${cible}`);
      assert.equal(r.entetes['content-type'], 'text/html; charset=utf-8');
      assert.equal(r.entetes['x-frame-options'], 'DENY');
    }
  }
});

test('d’un autre site, ni l’API ni un autre fichier ne s’ouvrent, même par un lien', async () => {
  for (const cible of ['/api/etat', '/api/oeuvres?recherche=a', '/api/oeuvres/Q1', '/app.js', '/styles.css', '/absent.js', '/sous/']) {
    for (const entetes of [lienSuivi(), depuis('same-site', 'navigate', 'document'), depuis('cross-site', 'cors', 'empty'),
      depuis('cross-site', 'no-cors', 'empty')]) {
      assert.equal((await requete(cible, { entetes })).statut, 403, `${cible} ${entetes}`);
    }
  }
});

test('d’un autre site, la page ne se charge ni en image, ni en script, ni en cadre, ni autrement que par un lien', async () => {
  const refuses = [
    ...['image', 'script', 'style'].map((dest) => depuis('cross-site', 'no-cors', dest)),
    ...['iframe', 'frame', 'object', 'embed'].map((dest) => depuis('cross-site', 'navigate', dest)),
    ...['image', 'script', 'empty'].map((dest) => depuis('cross-site', 'navigate', dest)),
    ...['no-cors', 'cors'].map((mode) => depuis('cross-site', mode, 'document')),
    lienSuivi(['Sec-Purpose: prefetch']),
    lienSuivi(['Sec-Purpose: prefetch;prerender']),
    lienSuivi(['Origin: https://pirate.test']),
    lienSuivi(['Origin: null']),
    // Un en-tête répété, un en-tête manquant.
    lienSuivi(['Sec-Fetch-Dest: iframe']),
    lienSuivi(['Sec-Fetch-Mode: cors']),
    ['Sec-Fetch-Site: cross-site', 'Sec-Fetch-Mode: navigate'],
    ['Sec-Fetch-Site: cross-site', 'Sec-Fetch-Dest: document'],
    depuis('autre', 'navigate', 'document'),
  ];
  for (const entetes of refuses) {
    assert.equal((await requete('/', { entetes })).statut, 403, String(entetes));
  }
  assert.equal((await requete('/', { methode: 'HEAD', entetes: lienSuivi() })).statut, 403, 'HEAD n’est pas un lien');
  for (const methode of ['POST', 'PUT', 'DELETE', 'OPTIONS', 'PATCH']) {
    const r = await requete('/', { methode, entetes: lienSuivi(['Origin: https://pirate.test', 'Content-Length: 0']) });
    assert.equal(r.statut, 405, methode);
  }
});

test('une cible absolue, trop longue ou avec un corps est refusée', async () => {
  assert.equal((await requete(`http://${HOTE}:${port}/`)).statut, 400);
  assert.equal((await requete(`/${'a'.repeat(LONGUEUR_MAX_CIBLE)}.html`)).statut, 414);
  assert.equal((await requete('/', { entetes: ['Content-Length: 5', '', 'abcde'] })).statut, 400);
});

test('un corps annoncé par Transfer-Encoding est refusé, comme par Content-Length', async () => {
  // Un corps découpé en morceaux, bien formé : seul le contrôle du serveur peut le refuser.
  const r = await requete('/', { entetes: ['Transfer-Encoding: chunked', '', '5', 'abcde', '0', ''] });
  assert.equal(r.statut, 400);
  const tete = await requete('/', { methode: 'HEAD', entetes: ['Transfer-Encoding: chunked', '', '0', ''] });
  assert.equal(tete.statut, 400);
});

test('les délais et le nombre d’en-têtes sont bornés', () => {
  assert.equal(serveur.headersTimeout, 5000);
  assert.equal(serveur.requestTimeout, 10000);
  assert.equal(serveur.keepAliveTimeout, 2000);
  assert.equal(serveur.maxHeadersCount, 50);
});

test('un en-tête de plus de 8 Kio est refusé (431), un de 7 Kio passe', async () => {
  const gros = await requete('/', { entetes: [`X-Remplissage: ${'a'.repeat(9 * 1024)}`] });
  assert.equal(gros.statut, 431);
  const moyen = await requete('/', { entetes: [`X-Remplissage: ${'a'.repeat(7 * 1024)}`] });
  assert.equal(moyen.statut, 200);
});

test('analyserCible, sans réseau', () => {
  assert.deepEqual(analyserCible('/'), { segments: ['index.html'] });
  assert.deepEqual(analyserCible('/a/b.js?x=1'), { segments: ['a', 'b.js'] });
  assert.deepEqual(analyserCible('/caf%C3%A9.js'), { statut: 400 });
  assert.deepEqual(analyserCible('relatif.js'), { statut: 400 });
  assert.deepEqual(analyserCible(''), { statut: 400 });
  assert.deepEqual(analyserCible('/a b.js'), { statut: 400 });
  assert.deepEqual(analyserCible('/x.exe'), { statut: 404 });
});

test('le vrai site est servi par défaut', async () => {
  const site = path.resolve(ICI, '..', 'site');
  const { serveur: s, port: p } = await demarrer({ racine: site, port: 0 });
  try {
    const r = await new Promise((resoudre, rejeter) => {
      const socket = net.createConnection({ host: HOTE, port: p });
      const morceaux = [];
      socket.on('data', (m) => morceaux.push(m));
      socket.on('error', rejeter);
      socket.on('close', () => resoudre(Buffer.concat(morceaux).toString('utf8')));
      socket.write(`GET / HTTP/1.1\r\nHost: ${HOTE}:${p}\r\nConnection: close\r\n\r\n`);
    });
    assert.match(r, /^HTTP\/1\.1 200/);
    assert.ok(r.endsWith(readFileSync(path.join(site, 'index.html'), 'utf8')));
  } finally {
    await new Promise((resoudre) => s.close(resoudre));
  }
});

/** Un serveur à part sur la racine d'essai, le temps d'un essai. */
async function avecServeur(options, faire) {
  const { serveur: s, port: p } = await demarrer({ racine, port: 0, ...options });
  try {
    await faire(s, p);
  } finally {
    s.closeAllConnections?.();
    await new Promise((resoudre) => s.close(resoudre));
  }
}

/** `nombre` demandes envoyées d'un bloc sur une connexion qui ne lit rien : vrai si le serveur la ferme avant `ms`. */
function sansLire(s, p, cible, nombre, ms = 2000) {
  return new Promise((resoudre) => {
    let client;
    s.once('connection', (prise) => {
      const minuterie = setTimeout(() => {
        resoudre(false);
        client.destroy();
      }, ms);
      prise.once('close', () => {
        clearTimeout(minuterie);
        resoudre(true);
        client.destroy();
      });
    });
    client = net.createConnection({ host: HOTE, port: p });
    client.on('error', () => {});
    client.pause();
    client.write(`GET ${cible} HTTP/1.1\r\nHost: ${HOTE}:${p}\r\n\r\n`.repeat(nombre));
  });
}

function interroger(p, cible, methode = 'GET') {
  return new Promise((resoudre, rejeter) => {
    const demande = http.request({ host: HOTE, port: p, path: cible, method: methode, agent: false }, (reponse) => {
      const morceaux = [];
      reponse.on('data', (m) => morceaux.push(m));
      reponse.on('end', () => resoudre({ statut: reponse.statusCode, entetes: reponse.headers, corps: Buffer.concat(morceaux).toString('utf8') }));
    });
    demande.on('error', rejeter);
    demande.end();
  });
}

test('des demandes envoyées d’affilée sans lire : la connexion est fermée et la mémoire ne s’empile pas', async () => {
  writeFileSync(path.join(racine, 'lourd.js'), 'x'.repeat(150_000));
  await avecServeur({}, async (s, p) => {
    const avant = process.memoryUsage().arrayBuffers;
    assert.ok(await sansLire(s, p, '/lourd.js', 300), 'la connexion reste ouverte');
    const pris = process.memoryUsage().arrayBuffers - avant;
    assert.ok(pris < 2_000_000, `${pris} octets de plus`);
  });
  // Les réponses sans fichier s'empilent aussi : mêmes bornes.
  await avecServeur({}, async (s, p) => {
    assert.ok(await sansLire(s, p, '/absent.html', 300), 'les refus aussi');
  });
});

test('un fichier n’est relu que s’il a changé : les réponses partagent une seule copie', async (t) => {
  const fichier = path.join(racine, 'copie.js');
  writeFileSync(fichier, 'un');
  const lectures = t.mock.method(fsp, 'readFile');
  await avecServeur({}, async (s, p) => {
    const reponses = await Promise.all(Array.from({ length: 6 }, () => interroger(p, '/copie.js')));
    for (let i = 0; i < 4; i += 1) {
      reponses.push(await interroger(p, '/copie.js'));
    }
    assert.deepEqual(reponses.map((r) => r.corps), Array(10).fill('un'));
    assert.equal(lectures.mock.callCount(), 1);
    writeFileSync(fichier, 'deux');
    assert.equal((await interroger(p, '/copie.js')).corps, 'deux');
    assert.equal(lectures.mock.callCount(), 2);
  });
});

test('les fichiers du site sont comptés au guichet : au-delà de la réserve, 429 ; l’API garde la sienne', async () => {
  assert.equal(REGLAGES.debits.fichier?.reserve, 400);
  const debits = { ...REGLAGES.debits, fichier: { reserve: 3, parSeconde: 0.001 } };
  await avecServeur({ guichet: new Guichet({ debits }) }, async (s, p) => {
    assert.equal((await interroger(p, '/app.js')).statut, 200);
    assert.equal((await interroger(p, '/styles.css', 'HEAD')).statut, 200);
    assert.equal((await interroger(p, '/absent.html')).statut, 404);
    const trop = await interroger(p, '/app.js');
    assert.equal(trop.statut, 429);
    assert.match(trop.entetes['retry-after'], /^[1-9][0-9]*$/);
    assert.match(trop.entetes['content-security-policy'], /default-src 'none'/);
    assert.equal((await interroger(p, '/api/etat')).statut, 503, 'sans catalogue, mais pas refusée pour le débit');
  });
});

/** Une prise brute, qui n'envoie que ce qu'on lui donne ; `fermee` se résout quand la connexion tombe. */
function prise(p, { depuis = HOTE, envoi } = {}) {
  const c = net.createConnection({ host: HOTE, port: p, localAddress: depuis });
  c.on('error', () => {});
  c.fermee = new Promise((resoudre) => c.once('close', resoudre));
  c.ouverte = new Promise((resoudre) => c.once('connect', resoudre));
  if (envoi !== undefined) {
    c.write(envoi);
  }
  c.resume();
  return c;
}

const avantLeTerme = (promesse, ms) => new Promise((resoudre) => {
  const minuterie = setTimeout(() => resoudre(false), ms);
  promesse.then(() => {
    clearTimeout(minuterie);
    resoudre(true);
  });
});

test('une connexion muette est fermée en moins de 7 secondes', { timeout: 20_000 }, async () => {
  await avecServeur({}, async (s, p) => {
    const muette = prise(p);
    try {
      assert.ok(await avantLeTerme(muette.fermee, 7000), 'toujours ouverte après 7 s');
    } finally {
      muette.destroy();
    }
  });
});

test('une adresse n’a que 8 connexions à la fois, et les rend en les fermant', async () => {
  await avecServeur({}, async (s, p) => {
    const muettes = Array.from({ length: MAX_CONNEXIONS }, () => prise(p));
    const autres = [];
    try {
      await Promise.all(muettes.map((c) => c.ouverte));
      await new Promise((resoudre) => setTimeout(resoudre, 200));
      assert.equal(muettes.filter((c) => !c.destroyed && !c.readableEnded).length, 8);
      const demande = `GET / HTTP/1.1\r\nHost: ${HOTE}:${p}\r\nConnection: close\r\n\r\n`;
      const statut = async (depuis) => {
        const c = prise(p, { depuis, envoi: demande });
        autres.push(c);
        const recu = [];
        c.on('data', (m) => recu.push(m));
        assert.ok(await avantLeTerme(c.fermee, 3000));
        return Buffer.concat(recu).toString('latin1').split('\r\n')[0];
      };
      assert.equal(await statut('127.0.0.2'), 'HTTP/1.1 200 OK', 'une autre adresse passe');
      assert.equal(await statut(HOTE), '', 'la neuvième est fermée');
      for (const c of muettes) {
        c.destroy();
      }
      await new Promise((resoudre) => setTimeout(resoudre, 200));
      assert.equal(await statut(HOTE), 'HTTP/1.1 200 OK', 'les places sont rendues');
    } finally {
      for (const c of [...muettes, ...autres]) {
        c.destroy();
      }
    }
  });
});

test('une réponse a une échéance totale, et une connexion où rien n’avance est fermée', async () => {
  const jamais = () => new Promise(() => {});
  const catalogue = { connait: () => true, lister: jamais, fiche: jamais, etat: () => ({}), accueil: jamais };
  for (const delais of [{ reponse: 500, inactivite: 60_000 }, { inactivite: 500, reponse: 60_000 }]) {
    await avecServeur({ catalogue, delais }, async (s, p) => {
      const c = prise(p, { envoi: `GET /api/oeuvres/Q1 HTTP/1.1\r\nHost: ${HOTE}:${p}\r\n\r\n` });
      try {
        assert.ok(await avantLeTerme(c.fermee, 2500), `toujours ouverte : ${JSON.stringify(delais)}`);
      } finally {
        c.destroy();
      }
    });
  }
});

test('qui lit ses réponses l’une après l’autre garde sa connexion, au-delà de 256 Ko', async () => {
  writeFileSync(path.join(racine, 'gros.js'), 'x'.repeat(300_000));
  await avecServeur({}, async (s, p) => {
    const c = prise(p);
    let recus = 0;
    let arrive = () => {};
    c.on('data', (m) => {
      recus += m.length;
      arrive();
    });
    try {
      for (let i = 1; i <= 12; i += 1) {
        c.write(`GET /gros.js HTTP/1.1\r\nHost: ${HOTE}:${p}\r\n\r\n`);
        while (recus < i * 300_000) {
          assert.ok(await avantLeTerme(new Promise((r) => { arrive = r; }), 3000), `réponse ${i} : ${recus} octets`);
        }
        await new Promise((r) => setTimeout(r, 30));
      }
      assert.equal(c.destroyed, false);
    } finally {
      c.destroy();
    }
  });
});

test('un lien de fichier vers un type non servi n’est pas servi sous un nom permis', async (t) => {
  const cible = path.join(racine, 'brouillon.txt');
  const pose = path.join(racine, 'brouillon.js');
  writeFileSync(cible, 'à ne pas servir');
  try {
    symlinkSync(cible, pose, 'file');
  } catch {
    t.skip('lien de fichier impossible à créer ici');
    return;
  }
  try {
    await avecServeur({}, async (s, p) => {
      const r = await interroger(p, '/brouillon.js');
      assert.equal(r.statut, 404);
      assert.doesNotMatch(r.corps, /à ne pas servir/);
    });
  } finally {
    unlinkSync(pose);
  }
});

test('une racine absente, ou qui n’est pas un dossier, est refusée avant tout', async () => {
  await assert.rejects(resoudreLaRacine(path.join(racine, 'pas-de-livraison')), { code: 'ENOENT' });
  await assert.rejects(resoudreLaRacine(path.join(racine, 'app.js')), /doit être un dossier/);
  assert.ok(await resoudreLaRacine(racine));
});

test('une demande qui a plus d’en-têtes que le serveur n’en lit est refusée (431), pas tronquée', async () => {
  const plus = (n) => Array.from({ length: n }, (_, i) => `X-${i}: a`);
  assert.equal((await requete('/', { entetes: plus(40) })).statut, 200);
  for (const n of [48, 60, 200]) {
    assert.equal((await requete('/', { entetes: [...plus(n), 'Sec-Fetch-Site: cross-site'] })).statut, 431, `${n}`);
  }
});
