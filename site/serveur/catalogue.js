// Le catalogue du serveur : il s'ouvre depuis donnees/catalogue/ (outils/construire.js l'y écrit), ou se fait en mémoire d'un
// petit échantillon. Filtrer, ranger et chercher se fait sur l'index, sans jamais le parcourir (chercheur.js) ; seules les fiches
// d'une page se lisent sur le disque. Un résultat est gardé : sa page suivante ne se cherche pas de nouveau.

import { randomUUID } from 'node:crypto';
import { createWriteStream, promises as fsp } from 'node:fs';
import { once } from 'node:events';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { ouvertes } from '../site/reglages.js';
import { ECARTS_D_ACCORD, SOURCES_MIN, synthese } from '../site/synthese.js';
import { GENRES } from '../outils/catalogue/genres.js';
import { LICENCES } from '../outils/sources/licences.js';
import { Chercheur, nouveauCalcul, premierAPartirDe } from './chercheur.js';
import { BITS, SANS_NOTE, TABLEAUX, indexer } from './indexation.js';
import { ordreDeNotoriete } from './notoriete.js';

export { MOTS_CHERCHES, VOISINS_COMPARES, plafondDOperations } from './chercheur.js';

/** Le nombre d'œuvres d'une page. */
export const PAR_PAGE = 24;
/** Les rangées de l'accueil : leur longueur, et ce qu'il faut de sources pour y entrer. */
export const RANGEE = 12;
export const SOURCES_DES_MIEUX_NOTEES = 4;
export const SOURCES_DES_DESACCORDS = 3;

/** À augmenter dès qu'un catalogue déjà construit ne dirait plus la même chose que le code : le serveur demande alors de le refaire. */
const VERSION = 4;
const RESULTATS_GARDES = 16;

const numeroDe = (q) => Number(q.slice(1));

class Catalogue {
  #index;
  #chercheur;
  #lireFiche;
  #fermer;
  #cetteAnnee;
  #etat;
  #resultats = new Map();
  #accueil = null;
  #communes;
  /** Ce qu'a coûté la dernière demande : opérations sur l'index (ensembles.js), fiches lues, mots comparés à une faute de frappe. */
  cout = { operations: 0, lues: 0, comparees: 0 };

  constructor({ tableaux, mots, titres, comptes, lireFiche, fermer = async () => {}, releve = null, echantillon = false,
    cetteAnnee = new Date().getFullYear() }) {
    this.#index = tableaux;
    this.#lireFiche = lireFiche;
    this.#fermer = fermer;
    this.#cetteAnnee = cetteAnnee;
    const { annees, notes, sources } = tableaux;
    const rangs = Uint32Array.from({ length: this.nombre }, (_, i) => i);
    // Sorties, de la plus récente à la plus ancienne ; puis à venir, de la plus proche à la plus lointaine ; puis sans année.
    const parAnnee = (rang) => (annees[rang] === 0 ? 1e6 : annees[rang] > cetteAnnee ? 1e5 + annees[rang] : cetteAnnee - annees[rang]);
    const notees = rangs.filter((r) => notes[r] !== SANS_NOTE).sort((a, b) => notes[b] - notes[a] || sources[b] - sources[a] || a - b);
    const communes = notees.filter((r) => sources[r] >= SOURCES_MIN);
    this.#communes = { toutes: communes.length, series: communes.filter((r) => (tableaux.drapeaux[r] & BITS.serie) !== 0).length };
    const parNote = new Uint32Array(this.nombre);
    parNote.set(notees);
    parNote.set(rangs.filter((r) => notes[r] === SANS_NOTE), notees.length);
    const recentes = rangs.sort((a, b) => parAnnee(a) - parAnnee(b) || a - b);
    this.#chercheur = new Chercheur({ index: tableaux, mots, titres, tablePays: comptes.tablePays, ordres: { note: parNote, titre: tableaux.parTitre, recentes } });
    this.#etat = Object.freeze(this.#compter(releve, echantillon, comptes));
  }

  get nombre() {
    return this.#index.annees.length;
  }

  get resultatsGardes() {
    return this.#resultats.size;
  }

  fermer() {
    return this.#fermer();
  }

  /** Vrai si ce genre, ou ce pays, est au catalogue. */
  connait(sorte, nom) {
    return sorte === 'genre' ? GENRES.includes(nom) : this.#chercheur.connaitLePays(nom);
  }

  /** Ce que contient le catalogue, en comptes faits une fois, à l'ouverture. */
  etat() {
    return this.#etat;
  }

  #compter(releve, echantillon, { avecScore, genres, pays, formes, sources }) {
    const series = this.#chercheur.combien('serie');
    return { releve, echantillon, films: this.nombre - series, series, avecScore,
      avecNote: this.#chercheur.combien('notees'), seriesAvecNote: this.#chercheur.combien('notees', 'serie'),
      avecNoteCommune: this.#communes.toutes, seriesAvecNoteCommune: this.#communes.series, sources, genres, pays, formes };
  }

  /** L'œuvre d'un identifiant Wikidata, avec ses scores ; null si elle n'est pas au catalogue. */
  async fiche(q) {
    const { numeros, rangsDesNumeros } = this.#index;
    const numero = numeroDe(q);
    const place = premierAPartirDe(numeros, numero);
    if (numeros[place] !== numero) {
      return null;
    }
    return this.#entiere(rangsDesNumeros[place]);
  }

  /** Une œuvre avec tout ce qu'on en sait : sa note, puis ce que dit sa fiche. */
  async #entiere(rang) {
    const fiche = await this.#lireFiche(rang);
    return { ...this.#enTete(fiche, rang), ...fiche };
  }

  #enTete({ q, type, formes, titre, original, annee, fin, genres, pays, par, role }, rang) {
    const { notes, sources, ecarts } = this.#index;
    const notee = notes[rang] !== SANS_NOTE;
    return { q, type, formes, titre, original, annee, fin, genres, pays, par, role, note: notee ? notes[rang] : null,
      sources: sources[rang], ecart: notee && sources[rang] >= SOURCES_MIN ? ecarts[rang] : null };
  }

  // Les fiches d'une page se lisent ensemble : la voie du guichet (guichet.js) reste prise le temps de la plus lente, pas de toutes.
  async #enTetes(rangs) {
    this.cout.lues += rangs.length;
    const fiches = await Promise.all(Array.from(rangs, (rang) => this.#lireFiche(rang)));
    return fiches.map((fiche, i) => this.#enTete(fiche, rangs[i]));
  }

  /**
   * Une page d'œuvres. Les filtres : `recherche`, `type` ('film', 'serie' ou ''), `forme`, `genre`, `pays`, `de` et `a` (années ou
   * null), `notees` (seulement celles qui ont une note), `tri` (une clé de TRIS, site/listes.js) et `page`. Rend { total, page, pages, oeuvres,
   * corrections, absents, coupee } ; `coupee` : la recherche avait plus de MOTS_CHERCHES mots, les derniers n'ont pas servi.
   */
  async lister({ page, ...filtres }) {
    this.cout = { operations: 0, lues: 0, comparees: 0 };
    const calcul = nouveauCalcul(this.nombre);
    const cle = JSON.stringify(Object.entries(filtres).sort());
    const resultat = this.#resultats.get(cle) ?? this.#chercheur.chercher(calcul, filtres);
    // Le dernier demandé passe en dernier : c'est le premier qu'on oublie quand il y en a trop.
    this.#resultats.delete(cle);
    this.#resultats.set(cle, resultat);
    if (this.#resultats.size > RESULTATS_GARDES) {
      this.#resultats.delete(this.#resultats.keys().next().value);
    }
    const { total, corrections, absents, coupee } = resultat;
    const rangs = this.#chercheur.page(calcul, resultat, filtres.tri, (page - 1) * PAR_PAGE, PAR_PAGE);
    Object.assign(this.cout, { operations: calcul.pas, comparees: calcul.comparees });
    return { total, page, pages: Math.max(1, Math.ceil(total / PAR_PAGE)), oeuvres: await this.#enTetes(rangs), corrections, absents, coupee };
  }

  /** Les premières œuvres d'un ordre qui répondent à une condition : on s'arrête dès qu'elles y sont. */
  #premieres(ordre, condition, combien = RANGEE) {
    const trouvees = [];
    const rangs = this.#chercheur.ordres[ordre]?.rangs;
    for (let place = 0; place < this.nombre; place += 1) {
      const rang = rangs === undefined ? place : rangs[place];
      if (condition(rang)) {
        trouvees.push(rang);
        if (trouvees.length === combien) {
          break;
        }
      }
    }
    return trouvees;
  }

  /** Les rangées de l'accueil, et l'œuvre qui montre, sources côte à côte, comment se fait une note ; une autre chaque jour. */
  async accueil(jour = Math.floor(Date.now() / 86_400_000)) {
    this.#accueil ??= (async () => {
      const { drapeaux, notes, sources, annees, ecarts } = this.#index;
      const serie = (rang) => (drapeaux[rang] & BITS.serie) !== 0;
      const notee = (rang) => notes[rang] !== SANS_NOTE;
      const rangees = {
        films: this.#premieres('connues', (r) => notee(r) && !serie(r)),
        series: this.#premieres('connues', (r) => notee(r) && serie(r)),
        cetteAnnee: this.#premieres('connues', (r) => annees[r] === this.#cetteAnnee),
        mieuxNotees: this.#premieres('note', (r) => notee(r) && sources[r] >= SOURCES_DES_MIEUX_NOTEES),
        desaccords: this.#premieres('connues', (r) => sources[r] >= SOURCES_DES_DESACCORDS && notee(r) && ecarts[r] > ECARTS_D_ACCORD.nuance),
      };
      const vedettes = this.#premieres('connues', (r) => notee(r) && sources[r] >= SOURCES_DES_MIEUX_NOTEES, 60);
      return { rangees: Object.fromEntries(await Promise.all(Object.entries(rangees).map(async ([nom, rangs]) => [nom, await this.#enTetes(rangs)]))),
        vedettes: vedettes.length > 0 ? vedettes : this.#premieres('connues', (r) => notee(r) && sources[r] >= SOURCES_DES_DESACCORDS, 60) };
    })();
    const { rangees, vedettes } = await this.#accueil;
    const rang = vedettes[jour % vedettes.length];
    return { ...rangees, vedette: rang === undefined ? null : await this.#entiere(rang) };
  }
}

const enObjet = (oeuvre) => (typeof oeuvre === 'string' ? JSON.parse(oeuvre) : oeuvre);

/** L'ordre des œuvres, les plus connues d'abord : leurs places dans la liste donnée. */
function ranger(oeuvres) {
  return ordreDeNotoriete(oeuvres.map((oeuvre) => {
    const { q, type, annee, tmdb, langues, scores } = enObjet(oeuvre);
    return { numero: numeroDe(q), type, annee, tmdb, langues, sources: synthese(scores).sources };
  }));
}

/** Un catalogue gardé tout entier en mémoire : pour un échantillon, ou un essai. `oeuvres` : des objets, ou leur JSON. */
export function enMemoire(oeuvres, options = {}) {
  const ordre = ranger(oeuvres);
  const lire = (rang) => enObjet(oeuvres[ordre[rang]]);
  return new Catalogue({ ...indexer(oeuvres.length, lire), lireFiche: async (rang) => lire(rang), ...options });
}

async function ecrireAuFur(fichier, morceaux) {
  const flux = createWriteStream(fichier);
  for (const morceau of morceaux) {
    if (!flux.write(morceau)) {
      await once(flux, 'drain');
    }
  }
  flux.end();
  await once(flux, 'close');
}

/**
 * Ôte un fichier qu'un serveur lit peut-être encore : il garde le sien, entier, jusqu'à ce qu'on le relance. Il change d'abord de nom,
 * car Windows ne libère le nom d'un fichier effacé qu'une fois tout le monde sorti.
 */
async function ecarter(fichier) {
  const ailleurs = `${fichier}.${randomUUID()}.ancien`;
  try {
    await fsp.rename(fichier, ailleurs);
  } catch (erreur) {
    if (erreur.code === 'ENOENT') {
      return;
    }
    throw erreur;
  }
  await fsp.rm(ailleurs, { force: true });
}

/** Les sources dont la licence s'impose à leurs données : chacune a son fichier, `<code>.jsonl`, et sa licence à côté. */
const SOUS_LICENCE = Object.keys(LICENCES);
const fichierDe = (code) => `${code}.jsonl`;

/** Une œuvre sans les scores de ces sources, et ces scores : [œuvre, Map de code à scores]. */
function separer(oeuvre) {
  const siens = new Map(SOUS_LICENCE.map((code) => [code, oeuvre.scores.filter((s) => s.par === code)]).filter(([, scores]) => scores.length > 0));
  return [siens.size === 0 ? oeuvre : { ...oeuvre, scores: oeuvre.scores.filter((s) => !siens.has(s.par)) }, siens];
}

/**
 * Écrit un catalogue dans un dossier : les fiches, une par ligne, puis les scores des sources sous licence, chacune dans son fichier, puis
 * l'index, puis le sommaire, qui le rend valable. `releve` : { de, a }, les jours où ces données ont été relevées à leur source.
 */
export async function ecrireLeCatalogue(dossier, oeuvres, { releve = null } = {}) {
  await fsp.mkdir(dossier, { recursive: true });
  const chemin = (nom) => path.join(dossier, nom);
  await fsp.rm(chemin('catalogue.json'), { force: true });
  const ordre = ranger(oeuvres);
  const debuts = new Uint32Array(oeuvres.length + 1);
  await ecarter(chemin('oeuvres.jsonl'));
  const flux = createWriteStream(chemin('oeuvres.jsonl'));
  const lignesAPart = new Map(SOUS_LICENCE.map((code) => [code, []]));
  const index = indexer(oeuvres.length, (rang) => {
    const oeuvre = enObjet(oeuvres[ordre[rang]]);
    const [reste, siens] = separer(oeuvre);
    siens.forEach((scores, code) => lignesAPart.get(code).push(`${JSON.stringify([oeuvre.q, scores])}\n`));
    const ligne = Buffer.from(`${JSON.stringify(reste)}\n`, 'utf8');
    debuts[rang + 1] = debuts[rang] + ligne.length;
    flux.write(ligne);
    return oeuvre;
  });
  flux.end();
  await once(flux, 'close');
  for (const [code, lignes] of lignesAPart) {
    await fsp.writeFile(chemin(fichierDe(code)), lignes.join(''));
    await fsp.writeFile(chemin(`LICENCE-${code}.txt`), `${LICENCES[code]}\nFichiers concernés : ${fichierDe(code)}, et ce qui en est calculé dans tableaux.bin et `
      + 'catalogue.json (les notes, le nombre de sources, les écarts).\nLes fiches (oeuvres.jsonl) viennent de Wikidata seule, versée au domaine public (CC0).\n');
  }
  const tableaux = { ...index.tableaux, debuts };
  await ecrireAuFur(chemin('tableaux.bin'), [...Object.keys(TABLEAUX), 'debuts']
    .map((nom) => Buffer.from(tableaux[nom].buffer, tableaux[nom].byteOffset, tableaux[nom].byteLength))
    .flatMap((octets) => [octets, Buffer.alloc((4 - (octets.length % 4)) % 4)]));
  await fsp.writeFile(chemin('mots.txt'), index.mots.join('\n'));
  await fsp.writeFile(chemin('titres.txt'), index.titres.join('\n'));
  await fsp.writeFile(chemin('catalogue.json'), JSON.stringify({ version: VERSION, voix: ouvertes('compter'), releve, genres: GENRES, comptes: index.comptes,
    aPart: Object.fromEntries([...lignesAPart].map(([code, lignes]) => [code, lignes.length])),
    longueurs: Object.fromEntries(Object.entries(tableaux).map(([nom, tableau]) => [nom, tableau.length])) }));
  return index.comptes;
}

/** Les lignes [œuvre, scores] d'une source sous licence. */
async function lireLesScores(fichier) {
  return (await fsp.readFile(fichier, 'utf8')).split('\n').filter((ligne) => ligne !== '').map((ligne) => JSON.parse(ligne));
}

/** Ouvre le catalogue d'un dossier ; null s'il n'y en a pas, une erreur s'il est abîmé ou d'une autre version. */
export async function ouvrirCatalogue(dossier, options = {}) {
  const chemin = (nom) => path.join(dossier, nom);
  let sommaire;
  try {
    sommaire = JSON.parse(await fsp.readFile(chemin('catalogue.json'), 'utf8'));
  } catch (erreur) {
    if (erreur.code === 'ENOENT') {
      return null;
    }
    throw new Error('Le sommaire du catalogue est abîmé : relancez node outils/construire.js.');
  }
  const abime = (quoi) => new Error(`Le catalogue est abîmé ou d’une autre version (${quoi}) : relancez node outils/construire.js.`);
  if (sommaire.version !== VERSION || JSON.stringify(sommaire.genres) !== JSON.stringify(GENRES)) {
    throw abime('version');
  }
  // Une voix ouverte ou fermée depuis change des notes : celles des listes ne seraient plus celles des fiches.
  if (JSON.stringify(sommaire.voix) !== JSON.stringify(ouvertes('compter'))) {
    throw abime('réglages des sources');
  }
  const octets = await fsp.readFile(chemin('tableaux.bin'));
  const memoire = octets.buffer.slice(octets.byteOffset, octets.byteOffset + octets.byteLength);
  const tableaux = {};
  let place = 0;
  for (const [nom, Sorte] of [...Object.entries(TABLEAUX), ['debuts', Uint32Array]]) {
    const longueur = sommaire.longueurs[nom];
    if (!Number.isInteger(longueur) || place + longueur * Sorte.BYTES_PER_ELEMENT > memoire.byteLength) {
      throw abime(nom);
    }
    tableaux[nom] = new Sorte(memoire, place, longueur);
    place = 4 * Math.ceil((place + longueur * Sorte.BYTES_PER_ELEMENT) / 4);
  }
  const { debuts, ...index } = tableaux;
  const lignes = async (nom, nombre) => {
    const mots = (await fsp.readFile(chemin(nom), 'utf8')).split('\n');
    if (mots.length !== nombre && !(nombre === 0 && mots[0] === '')) {
      throw abime(nom);
    }
    return nombre === 0 ? [] : mots;
  };
  const mots = await lignes('mots.txt', index.motsDebuts.length - 1);
  const titres = await lignes('titres.txt', index.titresDebuts.length - 1);
  const scoresAPart = new Map();
  for (const code of SOUS_LICENCE) {
    const lues = await lireLesScores(chemin(fichierDe(code))).catch(() => null);
    if (lues === null || lues.length !== sommaire.aPart?.[code]) {
      throw abime(fichierDe(code));
    }
    lues.forEach(([q, scores]) => scoresAPart.set(q, [...(scoresAPart.get(q) ?? []), ...scores]));
  }
  const fiches = await fsp.open(chemin('oeuvres.jsonl'), 'r');
  if (place !== memoire.byteLength || debuts.length !== index.annees.length + 1 || (await fiches.stat()).size !== debuts[debuts.length - 1]) {
    await fiches.close();
    throw abime('taille');
  }
  const lireFiche = async (rang) => {
    const ligne = Buffer.alloc(debuts[rang + 1] - debuts[rang]);
    await fiches.read(ligne, 0, ligne.length, debuts[rang]);
    const fiche = JSON.parse(ligne.toString('utf8'));
    fiche.scores.push(...scoresAPart.get(fiche.q) ?? []);
    return fiche;
  };
  return new Catalogue({ tableaux: index, mots, titres, comptes: sommaire.comptes, lireFiche, fermer: () => fiches.close(),
    releve: sommaire.releve, ...options });
}

const DONNEES = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'donnees');

/**
 * Le catalogue à servir : celui qu'on a construit, à défaut l'échantillon du dépôt (et la page le dit). Rend { catalogue, message } ;
 * un catalogue abîmé n'empêche pas le site de s'ouvrir.
 */
export async function chargerLeCatalogue({ dossier = path.join(DONNEES, 'catalogue'), echantillon = path.join(DONNEES, 'echantillon', 'oeuvres.jsonl') } = {}) {
  let raison = 'Pas encore de catalogue construit.';
  try {
    const catalogue = await ouvrirCatalogue(dossier);
    if (catalogue !== null) {
      return { catalogue, message: `Catalogue ouvert : ${catalogue.nombre.toLocaleString('fr-FR')} œuvres.` };
    }
  } catch (erreur) {
    raison = erreur.message;
  }
  const lignes = (await fsp.readFile(echantillon, 'utf8')).split('\n').filter((ligne) => ligne !== '');
  return { catalogue: enMemoire(lignes, { echantillon: true }),
    message: `${raison} Le site s’ouvre sur l’échantillon de ${lignes.length} œuvres (voir DETAILS.md).` };
}
