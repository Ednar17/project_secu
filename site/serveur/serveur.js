// Petit serveur local du prototype, sans dépendance : il écoute sur 127.0.0.1 seulement, sert le dossier site/ (ou le
// dossier donné) et répond à la page sous /api/ (api.js), rien d'autre. Pas de listage de dossier, pas de fichier caché, pas de remontée de chemin,
// seulement GET et HEAD, seulement quelques types de fichiers. Lancement : node serveur/serveur.js [--port 8417] [--langage 8000]
// (Ctrl+C pour l'arrêter). Il ne tourne que tant qu'on le lance à la main.

import http from 'node:http';
import { promises as fsp } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { enJson, estPourLApi, repondreALApi } from './api.js';
import { chargerLeCatalogue } from './catalogue.js';
import { Guichet, Refus } from './guichet.js';
import { ListesGardees } from './listes.js';
import { SOURCE_DES_CRITIQUES } from '../site/reglages.js';
import { lecteurDuLangage } from './critiques-du-langage.js';
import { creerSyntheses } from './synthese/syntheses.js';

export const HOTE = '127.0.0.1';
export const PORT_PAR_DEFAUT = 8417;
export const RACINE_PAR_DEFAUT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'site');

/** Nombre d'en-têtes que Node lit ; les suivants, il les oublie sans rien dire. */
const MAX_EN_TETES = 50;
/** Plus longue cible de requête acceptée (chemin et requête), en octets. */
export const LONGUEUR_MAX_CIBLE = 2048;
/** Plus gros fichier servi, en octets. */
export const TAILLE_MAX_FICHIER = 4 * 1024 * 1024;
/** Plus grand nombre de connexions ouvertes à la fois ; au-delà, une nouvelle connexion est fermée aussitôt. */
export const MAX_CONNEXIONS = 32;
/** Un navigateur ouvre six connexions par site. Sans ce plafond, une seule adresse prend les 32 places. */
export const MAX_CONNEXIONS_PAR_ADRESSE = 8;
/**
 * Les délais, en millisecondes. `entetes` et `requete` : le temps d'arriver. `repos` : entre deux requêtes. `inactivite` : rien
 * n'avance, ni lecture ni écriture. `reponse` : en tout, pour qui lit au compte-gouttes. `ronde` : le passage de Node qui fait
 * respecter `entetes` et `requete` ; sans ce réglage, il n'a lieu que toutes les 30 secondes.
 */
export const DELAIS = Object.freeze({ entetes: 5000, requete: 10_000, repos: 2000, inactivite: 15_000, reponse: 30_000, ronde: 1000 });
// Ce qu'une connexion peut faire garder en mémoire. Un navigateur n'envoie pas de demandes à la suite sans attendre les réponses :
// au-delà de quelques réponses, ou de 256 Ko, encore en attente, la connexion est fermée. Et elle sert 100 demandes au plus.
export const MAX_REPONSES_EN_ATTENTE = 8;
export const MAX_OCTETS_EN_ATTENTE = 256 * 1024;
export const MAX_DEMANDES_PAR_CONNEXION = 100;
/** Les fichiers gardés en mémoire, une copie chacun, que toutes les réponses partagent : leur nombre et leur poids, au plus. */
export const MAX_COPIES = 200;
export const MAX_OCTETS_DE_COPIES = 8 * 1024 * 1024;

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
  + "connect-src 'self'; base-uri 'none'; form-action 'none'; object-src 'none'; frame-ancestors 'none'; "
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
  403: 'Refusé : cette demande vient d’une autre page. Ouvrez l’adresse du site directement.',
  404: 'Introuvable.',
  405: 'Méthode non permise : GET et HEAD seulement.',
  414: 'Adresse trop longue.',
  421: 'Ce serveur ne répond qu’à 127.0.0.1 et localhost.',
  429: 'Trop de demandes à la fois : réessayez dans un instant.',
  431: 'Trop d’en-têtes.',
  500: 'Erreur du serveur.',
});

/**
 * Vrai si une demande vient d'ailleurs que de la page servie ici : une autre page du web, ou de cet ordinateur, sur un autre port.
 * Elle ne pourrait pas lire la réponse, mais elle ferait travailler le serveur. Un navigateur dit d'où vient une demande
 * (Sec-Fetch-Site, parfois Origin), et une page ne peut pas le changer ; une adresse ouverte à la main dit « none » ; un programme ne dit rien.
 */
function vientDAilleurs({ host, origin, 'sec-fetch-site': site }) {
  return (site !== undefined && site !== 'same-origin' && site !== 'none') || (origin !== undefined && origin !== `http://${host}`);
}

/**
 * Un lien suivi depuis un autre site (messagerie, webmail, autre page) : le navigateur ouvre la page dans l'onglet même. Seulement une
 * navigation de premier niveau en GET vers une page HTML : ni les données, ni un autre fichier, ni un cadre, ni un chargement d'avance.
 * Avec un en-tête Origin, qu'un tel lien ne met pas, la demande reste refusée.
 */
function estUnLienVersUnePage({ method, url, headers }) {
  return method === 'GET' && (headers['sec-fetch-site'] === 'cross-site' || headers['sec-fetch-site'] === 'same-site')
    && headers['sec-fetch-mode'] === 'navigate' && headers['sec-fetch-dest'] === 'document'
    && headers['sec-purpose'] === undefined && headers.origin === undefined
    && analyserCible(url).segments?.at(-1).endsWith('.html') === true;
}

/** Les réponses préparées et pas encore parties, et leurs octets, par connexion. */
const enAttente = new WeakMap();

function laFile(prise) {
  let file = enAttente.get(prise);
  if (file === undefined) {
    file = { reponses: 0, octets: 0 };
    enAttente.set(prise, file);
  }
  return file;
}

/** Compte une demande de la connexion jusqu'au départ de sa réponse ; faux, et la connexion est fermée, s'il y en a trop. */
function admettre(prise, reponse) {
  if (prise.destroyed) {
    return false;
  }
  const file = laFile(prise);
  if (file.reponses >= MAX_REPONSES_EN_ATTENTE || file.octets > MAX_OCTETS_EN_ATTENTE) {
    prise.destroy();
    return false;
  }
  file.reponses += 1;
  reponse.once('finish', () => {
    file.reponses -= 1;
  });
  return true;
}

function repondre(reponse, statut, entetes, corps, sansCorps) {
  const prise = reponse.req.socket;
  if (prise.destroyed) {
    return;
  }
  // Des demandes d'une même connexion se préparent ensemble : les octets se recomptent au moment d'écrire.
  const file = laFile(prise);
  if (file.octets > MAX_OCTETS_EN_ATTENTE) {
    prise.destroy();
    return;
  }
  const octets = sansCorps ? 0 : corps.length;
  file.octets += octets;
  reponse.once('finish', () => {
    file.octets -= octets;
  });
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

/**
 * Lit les fichiers du site en gardant une copie de chacun, reprise quand la date ou la taille change : mille réponses en attente au même
 * fichier pointent vers le même bloc. C'est la lecture elle-même qui est gardée : des demandes arrivées ensemble n'en font qu'une.
 */
function creerLecteur() {
  const copies = new Map(); // chemin réel -> { date, taille, contenu }
  let poids = 0;
  const oublier = (reel) => {
    poids -= copies.get(reel)?.taille ?? 0;
    copies.delete(reel);
  };
  return (reel, { mtimeMs: date, size: taille }) => {
    const gardee = copies.get(reel);
    if (gardee !== undefined && gardee.date === date && gardee.taille === taille) {
      return gardee.contenu;
    }
    oublier(reel);
    const contenu = fsp.readFile(reel);
    if (copies.size < MAX_COPIES && poids + taille <= MAX_OCTETS_DE_COPIES) {
      const copie = { date, taille, contenu };
      copies.set(reel, copie);
      poids += taille;
      contenu.catch(() => {
        if (copies.get(reel) === copie) {
          oublier(reel);
        }
      });
    }
    return contenu;
  };
}

/** Crée le serveur (sans l'écouter) pour une racine dont le chemin réel est déjà résolu, un catalogue (ou null), son guichet et ses synthèses. */
export function creerServeur(racineReelle, catalogue = null, guichet = new Guichet(), delais = {}, syntheses = creerSyntheses()) {
  const lireLeFichier = creerLecteur();
  const gardees = new ListesGardees();
  const temps = { ...DELAIS, ...delais };
  const ouvertes = new Map(); // connexions ouvertes, par adresse
  const echeances = new WeakMap(); // minuteries des réponses, par connexion
  const serveur = http.createServer({ maxHeaderSize: 8192, connectionsCheckingInterval: temps.ronde }, async (requete, reponse) => {
    const sansCorps = requete.method === 'HEAD';
    const client = requete.socket.remoteAddress ?? '';
    const texte = (contenu) => repondre(reponse, 200, { 'Content-Type': 'text/plain; charset=utf-8' }, Buffer.from(contenu, 'utf8'), sansCorps);
    try {
      if (!admettre(requete.socket, reponse)) {
        return;
      }
      const attendus = echeances.get(requete.socket);
      const echeance = setTimeout(() => requete.socket.destroy(), temps.reponse);
      attendus.add(echeance);
      reponse.once('close', () => {
        clearTimeout(echeance);
        attendus.delete(echeance);
      });
      // Au plafond, des en-têtes ont pu être oubliés, et les contrôles qui suivent ne les verraient pas : refus.
      if (requete.rawHeaders.length >= 2 * MAX_EN_TETES) {
        refuser(reponse, 431, sansCorps);
        return;
      }
      // Contre le « DNS rebinding » : seuls 127.0.0.1:<port> et localhost:<port> sont des noms de ce serveur.
      const adresse = serveur.address();
      const port = adresse && typeof adresse === 'object' ? adresse.port : null;
      const hote = requete.headers.host;
      const pourNous = port !== null && (hote === `${HOTE}:${port}` || hote === `localhost:${port}`);
      if (requete.method !== 'GET' && requete.method !== 'HEAD') {
        refuser(reponse, 405, sansCorps, { Allow: 'GET, HEAD' });
        return;
      }
      if (!pourNous) {
        refuser(reponse, 421, sansCorps);
        return;
      }
      if (vientDAilleurs(requete.headers) && !estUnLienVersUnePage(requete)) {
        refuser(reponse, 403, sansCorps);
        return;
      }
      // Une requête GET ou HEAD n'a pas de corps ici.
      if (requete.headers['transfer-encoding'] !== undefined
        || (requete.headers['content-length'] !== undefined && requete.headers['content-length'] !== '0')) {
        refuser(reponse, 400, sansCorps);
        return;
      }
      if (requete.url === '/robots.txt') {
        texte('User-agent: *\nAllow: /\n');
        return;
      }
      const analyse = analyserCible(requete.url);
      // Une adresse mal formée ou trop longue est refusée avant tout ; 404 veut seulement dire qu'aucun fichier n'y répond.
      if (estPourLApi(requete.url) && (analyse.statut ?? 404) === 404) {
        const lue = await repondreALApi(catalogue, requete.url, { guichet, client,
          encoreLa: () => !requete.socket.destroyed, gardees, syntheses });
        if (lue === null) {
          reponse.destroy();
          return;
        }
        repondre(reponse, lue.statut, { 'Content-Type': 'application/json; charset=utf-8', ...lue.entetes }, lue.octets ?? enJson(lue.corps), sansCorps);
        return;
      }
      if (analyse.statut !== undefined) {
        refuser(reponse, analyse.statut, sansCorps);
        return;
      }
      // Un fichier se compte comme le reste, avec sa propre réserve : ouvrir la page en demande une quarantaine.
      try {
        guichet.compter(client, 'fichier');
      } catch (erreur) {
        if (!(erreur instanceof Refus)) {
          throw erreur;
        }
        refuser(reponse, erreur.statut, sansCorps, { 'Retry-After': String(erreur.attendre) });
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
      // Le type est celui du fichier réel : un lien au nom permis vers un fichier d'un autre type n'est pas servi.
      const type = TYPES[path.extname(reel)];
      if (type === undefined || !infos.isFile() || infos.size > TAILLE_MAX_FICHIER) {
        refuser(reponse, 404, sansCorps);
        return;
      }
      const contenu = await lireLeFichier(reel, infos);
      repondre(reponse, 200, { 'Content-Type': type }, contenu, sansCorps);
    } catch {
      if (!reponse.headersSent) {
        refuser(reponse, 500, sansCorps);
      } else {
        reponse.destroy();
      }
    }
  });
  serveur.headersTimeout = temps.entetes;
  serveur.requestTimeout = temps.requete;
  serveur.keepAliveTimeout = temps.repos;
  serveur.timeout = temps.inactivite;
  serveur.maxHeadersCount = MAX_EN_TETES;
  serveur.maxConnections = MAX_CONNEXIONS;
  serveur.maxRequestsPerSocket = MAX_DEMANDES_PAR_CONNEXION;
  serveur.on('connection', (prise) => {
    const adresse = prise.remoteAddress ?? '';
    const deja = ouvertes.get(adresse) ?? 0;
    if (deja >= MAX_CONNEXIONS_PAR_ADRESSE) {
      prise.destroy();
      return;
    }
    ouvertes.set(adresse, deja + 1);
    const minuteries = new Set();
    echeances.set(prise, minuteries);
    prise.once('close', () => {
      // Une réponse qui attendait son tour ne dit pas qu'elle est close : la connexion le fait pour elle.
      minuteries.forEach(clearTimeout);
      const reste = ouvertes.get(adresse) - 1;
      if (reste === 0) {
        ouvertes.delete(adresse);
      } else {
        ouvertes.set(adresse, reste);
      }
    });
  });
  return serveur;
}

/** Le chemin réel du dossier à servir ; une erreur s'il n'existe pas ou n'est pas un dossier. */
export async function resoudreLaRacine(racine) {
  const reelle = await fsp.realpath(racine);
  if (!(await fsp.stat(reelle)).isDirectory()) {
    throw new Error('La racine à servir doit être un dossier.');
  }
  return reelle;
}

/** Résout la racine, crée le serveur et l'écoute sur 127.0.0.1. Rend { serveur, port, adresse }. */
export async function demarrer({ racine = RACINE_PAR_DEFAUT, port = PORT_PAR_DEFAUT, catalogue = null, guichet, delais, syntheses } = {}) {
  if (!Number.isInteger(port) || port < 0 || port > 65535) {
    throw new RangeError('Port invalide.');
  }
  const racineReelle = await resoudreLaRacine(racine);
  const serveur = creerServeur(racineReelle, catalogue, guichet, delais, syntheses);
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

function lirePort(args, option, sinon) {
  const rang = args.indexOf(option);
  if (rang === -1) {
    return sinon;
  }
  const brut = args[rang + 1] ?? '';
  if (!/^[1-9][0-9]{3,4}$/.test(brut) || Number(brut) > 65535) {
    throw new RangeError(`Donnez un port de 1000 à 65535 : ${option} 8417.`);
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
    const port = lirePort(process.argv, '--port', PORT_PAR_DEFAUT);
    // Le serveur des critiques, sur cet ordinateur : sans lui, la source « langage » n'a pas de synthèse.
    const duLangage = lirePort(process.argv, '--langage', null);
    if (duLangage !== null && SOURCE_DES_CRITIQUES !== 'langage') {
      throw new Error('--langage ne sert qu’avec SOURCE_DES_CRITIQUES = \'langage\' (site/reglages.js).');
    }
    const syntheses = duLangage === null ? creerSyntheses() : creerSyntheses({ lireLesCritiques: lecteurDuLangage(duLangage) });
    // La copie épurée (node outils/livrer.js), si on la demande.
    const racine = process.argv.includes('--livraison') ? path.resolve(RACINE_PAR_DEFAUT, '..', 'livraison', 'site') : RACINE_PAR_DEFAUT;
    // Avant le catalogue, long à ouvrir : une livraison jamais faite se dit tout de suite.
    await resoudreLaRacine(racine);
    const { catalogue, message } = await chargerLeCatalogue();
    console.log(message);
    const { adresse } = await demarrer({ racine, port, catalogue, syntheses });
    console.log(`Site servi sur ${adresse} (127.0.0.1 seulement). Ctrl+C pour arrêter.`);
  } catch (erreur) {
    console.error(`Impossible de démarrer : ${erreur.message}`);
    process.exitCode = 1;
  }
}
