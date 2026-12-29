// Récupère le catalogue depuis Wikidata (CC0), ou reprend là où il s'était arrêté. À lancer à la main :
//   node outils/recuperer.js [--minutes 60] [--dossier <chemin>]
// Il refuse de démarrer sans la variable CONTACT_WIKIDATA : une adresse ou une page où joindre le propriétaire (DONNEES.md).
// Il range ses tranches dans donnees/catalogue/brut/ (hors de git), puis outils/construire.js en fait le catalogue du serveur.
// Ctrl+C l'arrête sans rien abîmer : la tranche en cours se redemandera. Relancé trop tôt après un refus, il s'arrête et dit combien
// de temps le service a demandé d'attendre.

import { promises as fsp } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { creerClient } from './wikidata/client.js';
import { noterLAttente, recuperer, rendreLeVerrou } from './wikidata/recuperation.js';

const DOSSIER = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'donnees', 'catalogue', 'brut');

/** Une longue récupération laisse au service trois fois la durée de chaque requête : à une fois, il finit par refuser. */
const LENTEUR = 3;

function option(nom, defaut) {
  const rang = process.argv.indexOf(nom);
  return rang === -1 ? defaut : process.argv[rang + 1] ?? defaut;
}

const minutes = Number(option('--minutes', 'Infinity'));
const dossier = path.resolve(option('--dossier', DOSSIER));
if (!(minutes > 0)) {
  console.error('--minutes attend un nombre de minutes.');
  process.exit(1);
}
const dire = (texte) => console.log(`${new Date().toLocaleTimeString('fr-FR')}  ${texte}`);
let client;
try {
  client = creerClient({ contact: process.env.CONTACT_WIKIDATA, dire, lenteur: LENTEUR, noter: (instant) => noterLAttente(dossier, instant) });
} catch (erreur) {
  console.error(erreur.message);
  process.exit(1);
}
await fsp.mkdir(dossier, { recursive: true });
process.once('SIGINT', () => {
  rendreLeVerrou(dossier);
  process.exit(130);
});
const etat = await recuperer({ client, dossier, minutes, dire });
dire(etat.fini ? 'Tout est là. Suite : node outils/construire.js'
  : `Arrêt : ${etat.raison} Relancez la même commande pour reprendre.`);
process.exitCode = etat.fini ? 0 : 2;
