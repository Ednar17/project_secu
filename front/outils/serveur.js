// Le petit serveur des mesures et des essais à l'écran : 127.0.0.1 seulement, GET et HEAD seulement, et rien que les
// dossiers nommés ci-dessous. Le contrôle des adresses est celui du serveur des critiques, déjà éprouvé.
//
// Lancement : node outils/serveur.js [--port 8451] [--latence 150] [--debit 200]
//   --latence : attente avant chaque réponse, en millisecondes ; --debit : débit partagé par toutes, en Ko/s.
//   Ensemble, ils imitent un réseau de téléphone : les vagues et les octets se voient enfin sur une machine locale.

import { promises as fsp } from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import { performance } from 'node:perf_hooks';
import { fileURLToPath } from 'node:url';

import { POLITIQUE, TYPES, analyserCible } from '../terrain/critiques-origine/serveur/serveur.js';
import { RACINE } from './terrain.js';

export { POLITIQUE };

export const DOSSIERS_SERVIS = Object.freeze(['noyau', 'graphique', 'transitions', 'mouvements', 'exemple', 'recettes', 'livraison', 'essais/navigateur',
  'essais/commun', 'essais/graphique', 'essais/transitions', 'terrain/critiques-origine/site', 'terrain/critiques-point-zero/site', 'terrain/critiques-noyau/site']);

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

/** Un tuyau de débit limité, partagé : chaque envoi en cours avance à son tour, d'un paquet à la fois. */
function creerTuyau(debit) {
  const PAQUET = 1460;
  const envois = [];
  let credit = 0;
  let dernierPassage = 0;
  let enMarche = false;

  function passer() {
    const maintenant = performance.now();
    credit += (maintenant - dernierPassage) * debit;
    dernierPassage = maintenant;
    while (envois.length > 0 && credit > 0) {
      const envoi = envois.shift();
      const paquet = envoi.corps.subarray(envoi.rang, envoi.rang + PAQUET);
      credit -= paquet.length;
      envoi.rang += paquet.length;
      envoi.reponse.write(paquet);
      if (envoi.rang < envoi.corps.length) {
        envois.push(envoi);
      } else {
        envoi.reponse.end();
      }
    }
    enMarche = envois.length > 0;
    if (enMarche) {
      setTimeout(passer, 4);
    }
  }

  return (reponse, corps) => {
    envois.push({ reponse, corps, rang: 0 });
    if (!enMarche) {
      enMarche = true;
      credit = 0;
      dernierPassage = performance.now();
      setTimeout(passer, 4);
    }
  };
}

function attendre(ms) {
  return new Promise((resoudre) => {
    setTimeout(resoudre, ms);
  });
}

/** Le fichier demandé s'il est servi (chemin réel vérifié), sinon null. */
async function trouver(racine, segments) {
  const demande = segments.join('/');
  if (!DOSSIERS_SERVIS.some((d) => demande.startsWith(`${d}/`))) {
    return null;
  }
  try {
    const reel = await fsp.realpath(path.join(racine, ...segments));
    // Un lien qui sort de la racine n'est pas suivi.
    return reel.startsWith(racine + path.sep) && (await fsp.stat(reel)).isFile() ? reel : null;
  } catch {
    return null;
  }
}

/** La version compressée posée à côté du fichier par livrer.js, si le navigateur la lit : [contenu, codage]. */
async function lireAuMieux(chemin, demande, accepte) {
  if (demande.startsWith('livraison/')) {
    const codages = String(accepte ?? '').split(',').map((c) => c.split(';')[0].trim());
    for (const [codage, extension] of [['br', '.br'], ['gzip', '.gz']]) {
      if (codages.includes(codage)) {
        try {
          return [await fsp.readFile(chemin + extension), codage];
        } catch {
          // Pas de version compressée : on sert le fichier.
        }
      }
    }
  }
  return [await fsp.readFile(chemin), null];
}

/** Démarre le serveur. Rend { serveur, port, adresse }. */
export async function demarrer({ racine = RACINE, port = 8451, latence = 0, debit = 0 } = {}) {
  const racineReelle = await fsp.realpath(racine);
  const envoyer = debit > 0 ? creerTuyau(debit) : (reponse, corps) => reponse.end(corps);

  const serveur = http.createServer({ maxHeaderSize: 8192 }, async (requete, reponse) => {
    const repondre = (statut, corps, entetes = {}) => {
      reponse.writeHead(statut, { ...ENTETES_COMMUNS, ...entetes, 'Content-Length': corps.length });
      if (requete.method === 'HEAD' || corps.length === 0) {
        reponse.end();
      } else {
        envoyer(reponse, corps);
      }
    };
    const refuser = (statut) => repondre(statut, Buffer.from(`${statut}\n`), { 'Content-Type': 'text/plain' });
    try {
      if (latence > 0) {
        await attendre(latence);
      }
      const { port: monPort } = serveur.address();
      if (requete.method !== 'GET' && requete.method !== 'HEAD') {
        refuser(405);
      } else if (![`127.0.0.1:${monPort}`, `localhost:${monPort}`].includes(requete.headers.host)) {
        refuser(421);
      } else {
        const cible = analyserCible(requete.url);
        const chemin = cible.segments === undefined ? null : await trouver(racineReelle, cible.segments);
        if (chemin === null) {
          refuser(cible.statut ?? 404);
          return;
        }
        const demande = cible.segments.join('/');
        const [corps, codage] = await lireAuMieux(chemin, demande, requete.headers['accept-encoding']);
        repondre(200, corps, {
          'Content-Type': TYPES[path.extname(demande)],
          ...(demande.startsWith('livraison/') ? { Vary: 'Accept-Encoding' } : {}),
          ...(codage === null ? {} : { 'Content-Encoding': codage }),
        });
      }
    } catch {
      if (reponse.headersSent) {
        reponse.destroy();
      } else {
        refuser(500);
      }
    }
  });
  serveur.headersTimeout = 5000;
  serveur.requestTimeout = 10000;
  serveur.keepAliveTimeout = 2000;
  serveur.maxConnections = 32;
  await new Promise((resoudre, rejeter) => {
    serveur.once('error', rejeter);
    serveur.listen(port, '127.0.0.1', resoudre);
  });
  const { port: ouvert } = serveur.address();
  return { serveur, port: ouvert, adresse: `http://127.0.0.1:${ouvert}` };
}

if (process.argv[1] !== undefined && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const lire = (nom, defaut) => {
    const rang = process.argv.indexOf(`--${nom}`);
    return rang === -1 ? defaut : Number(process.argv[rang + 1]);
  };
  const { adresse } = await demarrer({ port: lire('port', 8451), latence: lire('latence', 0), debit: lire('debit', 0) });
  console.log(`${adresse}  (processus ${process.pid})`);
}
