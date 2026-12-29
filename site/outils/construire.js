// Construit le catalogue du serveur depuis ce qu'outils/recuperer.js a récupéré, sans aucun appel réseau. À lancer à la main :
//   node outils/construire.js [--brut <dossier>] [--vers <dossier>]
// Il peut se relancer à tout moment, même pendant la récupération ; relancez ensuite le serveur.

import { promises as fsp } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { ecrireLeCatalogue, ouvrirCatalogue } from '../serveur/catalogue.js';
import { MENTIONS, ouvertes } from '../site/reglages.js';
import { assembler } from './catalogue/assemblage.js';

const CATALOGUE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'donnees', 'catalogue');

function option(nom, defaut) {
  const rang = process.argv.indexOf(nom);
  return path.resolve(rang === -1 ? defaut : process.argv[rang + 1] ?? defaut);
}

const logos = path.resolve(CATALOGUE, '..', '..', 'site', 'logos');
for (const code of ouvertes('montrer').filter((c) => MENTIONS[c].logo)) {
  if (!await fsp.access(path.join(logos, `${code}.svg`)).then(() => true, () => false)) {
    console.error(`${MENTIONS[code].nom} veut son logo sur le site : posez celui qu’il fournit dans site/logos/${code}.svg, ou refermez « montrer » dans site/reglages.js.`);
    process.exit(1);
  }
}
const vers = option('--vers', CATALOGUE);
const nombre = (n) => n.toLocaleString('fr-FR');
const { oeuvres, ecartees, refusees, sansNom, releve } = await assembler(option('--brut', path.join(CATALOGUE, 'brut')));
await ecrireLeCatalogue(vers, oeuvres, { releve });
const catalogue = await ouvrirCatalogue(vers);
const etat = catalogue.etat();
await catalogue.fermer();
// L'ancien fichier des fiches peut traîner, effacé, tant qu'un serveur le lit : il ne compte pas.
const tailles = await Promise.all((await fsp.readdir(vers, { withFileTypes: true })).filter((f) => f.isFile() && !f.name.endsWith('.ancien'))
  .map(async (f) => (await fsp.stat(path.join(vers, f.name))).size));
console.log(`Relevé de Wikidata du ${releve.de} au ${releve.a}.`);
console.log(`${nombre(oeuvres.length)} œuvres : ${nombre(etat.films)} films, ${nombre(etat.series)} séries.`);
console.log(`${nombre(etat.avecScore)} avec au moins un score, ${nombre(etat.avecNoteCommune)} avec une note commune, ${nombre(etat.avecNote - etat.avecNoteCommune)} avec la note d’une seule source.`);
console.log(`Séries : ${nombre(etat.seriesAvecNote)} avec une note, dont ${nombre(etat.seriesAvecNoteCommune)} communes.`);
console.log(`Sources : ${etat.sources.slice(0, 8).map((s) => `${s.nom} (${nombre(s.oeuvres)})`).join(', ')}, et ${Math.max(0, etat.sources.length - 8)} autres.`);
console.log(`${nombre(ecartees)} fiches écartées (sans titre, ou réservées aux adultes) ; ${nombre(sansNom)} œuvres dont un nom manque ; ${nombre(refusees)} lignes illisibles.`);
console.log(`${nombre(Math.round(tailles.reduce((a, b) => a + b, 0) / 1024 ** 2))} Mio dans ${vers}`);
