// Essais du serveur local (serveur/serveur.js). Il est démarré sur un port libre de 127.0.0.1, interrogé par des
// requêtes brutes (pour envoyer des chemins que fetch ou http.request corrigeraient), puis arrêté. Le dossier de
// travail est créé sous tests/ (ignoré par git) et effacé à la fin.
import { after, before, test } from 'node:test';
import assert from 'node:assert/strict';
import {
  mkdirSync, mkdtempSync, readdirSync, readFileSync, rmdirSync, rmSync, symlinkSync, unlinkSync, writeFileSync,
} from 'node:fs';
import net from 'node:net';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import {
  HOTE, LONGUEUR_MAX_CIBLE, MAX_CONNEXIONS, TYPES, analyserCible, demarrer,
} from '../serveur/serveur.js';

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
  const presentes = [...new Set(readdirSync(site).map((f) => path.extname(f)))].sort();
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
        const socket = net.createConnection({ host: HOTE, port: p }, () => resoudre(socket));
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
