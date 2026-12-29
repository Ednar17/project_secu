// Petit serveur local du prototype, sans dépendance : il écoute sur 127.0.0.1 seulement et sert le dossier site/
// (ou le dossier donné), rien d'autre. Pas de listage de dossier, pas de fichier caché, pas de remontée de chemin,
// seulement GET et HEAD, seulement quelques types de fichiers. Lancement : node serveur/serveur.js [--port 8417]
// (Ctrl+C pour l'arrêter). Il ne tourne que tant qu'on le lance à la main.

import http from 'node:http';
import { promises as fsp } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export const HOTE = '127.0.0.1';
export const PORT_PAR_DEFAUT = 8417;
export const RACINE_PAR_DEFAUT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'site');

/** Plus longue cible de requête acceptée (chemin et requête), en octets. */
export const LONGUEUR_MAX_CIBLE = 2048;
/** Plus gros fichier servi, en octets. */
export const TAILLE_MAX_FICHIER = 4 * 1024 * 1024;
/** Plus grand nombre de connexions ouvertes à la fois ; au-delà, une nouvelle connexion est fermée aussitôt. */
export const MAX_CONNEXIONS = 32;

// Les seuls types servis : ceux des fichiers du site, rien de plus. Une note .txt ou une icône .ico posée dans
// site/ par mégarde ne devient pas publique (un essai vérifie que la liste suit les fichiers du site).
export const TYPES = Object.freeze({
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.svg': 'image/svg+xml',
});

/** La même politique que la balise meta de index.html, plus ce qu'une balise meta ne peut pas dire. */
export const POLITIQUE = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; "
  + "connect-src 'none'; base-uri 'none'; form-action 'none'; object-src 'none'; frame-ancestors 'none'; "
  + "require-trusted-types-for 'script'; trusted-types 'none'";

const ENTETES_COMMUNS = Object.freeze({
  'Content-Security-Policy': POLITIQUE,
  'X-Content-Type-Options': 'nosniff',
  'X-Frame-Options': 'DENY',
  'Referrer-Policy': 'no-referrer',
  'Cross-Origin-Opener-Policy': 'same-origin',
  'Cross-Origin-Resource-Policy': 'same-origin',
  'Permissions-Policy': 'camera=(), microphone=(), geolocation=(), payment=(), usb=()',
  'Cache-Control': 'no-store',
});

// Un segment de chemin servi : lettres ASCII, chiffres, point, tiret et soulignement, sans point au début ni à la
// fin. Cela écarte « .. », les fichiers cachés (.git, .env), « : » (flux NTFS), « ~ » (noms courts), « \ », les
// espaces et tout caractère de contrôle, une fois le segment décodé.
const SEGMENT_PERMIS = /^[A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9_-])?$/;
// Les noms de périphériques de Windows, avec ou sans extension.
const NOM_RESERVE = /^(?:con|prn|aux|nul|com[0-9]|lpt[0-9])(?:\..*)?$/i;

/**
 * Traduit la cible d'une requête en segments de chemin sous la racine, ou rend un refus { statut }.
 * La cible doit être un chemin absolu (« /… ») ; la partie après « ? » est ignorée.
 */
export function analyserCible(cible) {
  if (typeof cible !== 'string' || cible.length === 0) {
    return { statut: 400 };
  }
  if (Buffer.byteLength(cible, 'utf8') > LONGUEUR_MAX_CIBLE) {
    return { statut: 414 };
  }
  if (!cible.startsWith('/') || cible.startsWith('//')) {
    return { statut: 400 };
  }
  // Rien que des caractères ASCII visibles dans la cible brute (le navigateur encode le reste).
  if (!/^[\x21-\x7e]*$/.test(cible) || cible.includes('#') || cible.includes('\\')) {
    return { statut: 400 };
  }
  const chemin = cible.split('?', 1)[0];
  const bruts = chemin.slice(1).split('/');
  // « / » donne [''] : la page d'accueil. Un segment vide ailleurs (« /a//b », « /dossier/ ») n'est pas servi.
  if (bruts.length === 1 && bruts[0] === '') {
    return { segments: ['index.html'] };
  }
  const segments = [];
  for (const brut of bruts) {
    if (brut === '') {
      return { statut: 404 };
    }
    let segment;
    try {
      segment = decodeURIComponent(brut);
    } catch {
      return { statut: 400 };
    }
    if (!SEGMENT_PERMIS.test(segment) || NOM_RESERVE.test(segment)) {
      return { statut: 400 };
    }
    segments.push(segment);
  }
  const extension = path.extname(segments[segments.length - 1]);
  if (!Object.hasOwn(TYPES, extension)) {
    return { statut: 404 };
  }
  return { segments };
}

const MESSAGES = Object.freeze({
  400: 'Requête refusée.',
  403: 'Accès refusé.',
  404: 'Introuvable.',
  405: 'Méthode non permise : GET et HEAD seulement.',
  414: 'Adresse trop longue.',
  421: 'Ce serveur ne répond qu’à 127.0.0.1 et localhost.',
  500: 'Erreur du serveur.',
});

function repondre(reponse, statut, entetes, corps, sansCorps) {
  reponse.writeHead(statut, { ...ENTETES_COMMUNS, ...entetes, 'Content-Length': corps.length });
  reponse.end(sansCorps ? undefined : corps);
}

function refuser(reponse, statut, sansCorps, entetes = {}) {
  const corps = Buffer.from(`${MESSAGES[statut] ?? 'Refusé.'}\n`, 'utf8');
  repondre(reponse, statut, { 'Content-Type': 'text/plain; charset=utf-8', ...entetes }, corps, sansCorps);
}

function estSousLaRacine(racineReelle, chemin) {
  return chemin === racineReelle || chemin.startsWith(racineReelle.endsWith(path.sep) ? racineReelle
    : racineReelle + path.sep);
}

/** Crée le serveur (sans l'écouter) pour une racine dont le chemin réel est déjà résolu. */
export function creerServeur(racineReelle) {
  const serveur = http.createServer({ maxHeaderSize: 8192 }, async (requete, reponse) => {
    const sansCorps = requete.method === 'HEAD';
    try {
      if (requete.method !== 'GET' && requete.method !== 'HEAD') {
        refuser(reponse, 405, false, { Allow: 'GET, HEAD' });
        return;
      }
      // Contre le « DNS rebinding » : seuls 127.0.0.1:<port> et localhost:<port> sont des noms de ce serveur.
      const adresse = serveur.address();
      const port = adresse && typeof adresse === 'object' ? adresse.port : null;
      const hote = requete.headers.host;
      if (port === null || (hote !== `${HOTE}:${port}` && hote !== `localhost:${port}`)) {
        refuser(reponse, 421, sansCorps);
        return;
      }
      // Une requête GET ou HEAD n'a pas de corps ici.
      if (requete.headers['transfer-encoding'] !== undefined
        || (requete.headers['content-length'] !== undefined && requete.headers['content-length'] !== '0')) {
        refuser(reponse, 400, sansCorps);
        return;
      }
      const analyse = analyserCible(requete.url);
      if (analyse.statut !== undefined) {
        refuser(reponse, analyse.statut, sansCorps);
        return;
      }
      const demande = path.join(racineReelle, ...analyse.segments);
      let reel;
      try {
        reel = await fsp.realpath(demande);
      } catch {
        refuser(reponse, 404, sansCorps);
        return;
      }
      // Un lien (symbolique ou jonction) qui sort de la racine n'est pas suivi.
      if (!estSousLaRacine(racineReelle, reel)) {
        refuser(reponse, 404, sansCorps);
        return;
      }
      const infos = await fsp.stat(reel);
      if (!infos.isFile() || infos.size > TAILLE_MAX_FICHIER) {
        refuser(reponse, 404, sansCorps);
        return;
      }
      const contenu = await fsp.readFile(reel);
      repondre(reponse, 200, { 'Content-Type': TYPES[path.extname(reel)] ?? TYPES[path.extname(demande)] },
        contenu, sansCorps);
    } catch {
      if (!reponse.headersSent) {
        refuser(reponse, 500, sansCorps);
      } else {
        reponse.destroy();
      }
    }
  });
  serveur.headersTimeout = 5000;
  serveur.requestTimeout = 10000;
  serveur.keepAliveTimeout = 2000;
  serveur.maxHeadersCount = 50;
  serveur.maxConnections = MAX_CONNEXIONS;
  return serveur;
}

/** Résout la racine, crée le serveur et l'écoute sur 127.0.0.1. Rend { serveur, port, adresse }. */
export async function demarrer({ racine = RACINE_PAR_DEFAUT, port = PORT_PAR_DEFAUT } = {}) {
  if (!Number.isInteger(port) || port < 0 || port > 65535) {
    throw new RangeError('Port invalide.');
  }
  const racineReelle = await fsp.realpath(racine);
  const infos = await fsp.stat(racineReelle);
  if (!infos.isDirectory()) {
    throw new Error('La racine à servir doit être un dossier.');
  }
  const serveur = creerServeur(racineReelle);
  await new Promise((resoudre, rejeter) => {
    serveur.once('error', rejeter);
    serveur.listen({ host: HOTE, port, exclusive: true }, () => {
      serveur.off('error', rejeter);
      resoudre();
    });
  });
  const { port: portReel } = serveur.address();
  return { serveur, port: portReel, adresse: `http://${HOTE}:${portReel}/` };
}

function lirePort(args) {
  const rang = args.indexOf('--port');
  if (rang === -1) {
    return PORT_PAR_DEFAUT;
  }
  const brut = args[rang + 1] ?? '';
  if (!/^[1-9][0-9]{3,4}$/.test(brut) || Number(brut) > 65535) {
    throw new RangeError('Donnez un port de 1000 à 65535 : --port 8417.');
  }
  return Number(brut);
}

/** Vrai quand ce fichier est le script lancé (node serveur/serveur.js), faux quand il est importé (essais). */
function estLeScriptLance() {
  if (process.argv[1] === undefined) {
    return false;
  }
  const ici = fileURLToPath(import.meta.url);
  const lance = path.resolve(process.argv[1]);
  return process.platform === 'win32' ? ici.toLowerCase() === lance.toLowerCase() : ici === lance;
}

if (estLeScriptLance()) {
  try {
    const { adresse } = await demarrer({ port: lirePort(process.argv.slice(2)) });
    console.log(`Site servi sur ${adresse} (127.0.0.1 seulement). Ctrl+C pour arrêter.`);
  } catch (erreur) {
    console.error(`Impossible de démarrer : ${erreur.message}`);
    process.exitCode = 1;
  }
}
