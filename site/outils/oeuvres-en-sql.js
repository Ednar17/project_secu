// Le SQL qui charge les œuvres de la démonstration, et avec --echantillon celles de l'échantillon du catalogue aussi, dans la table
// Oeuvre du backend (backend/critiques.lg). Il l'écrit sur la sortie, et
// c'est tout : il n'ouvre aucune base et ne lance rien. Qui le joue, et avec quels droits : CONTRAT.md, « Le chargement des œuvres ».
//
//   node outils/oeuvres-en-sql.js [--echantillon] > oeuvres.sql

import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { CATALOGUE } from '../site/catalogue.js';
import { uuidDeQ } from './langage/references.js';

const texte = (min, max) => ({ genre: 'texte', min, max });
const entier = (min, max) => ({ genre: 'entier', min, max });

/** Les colonnes de la table, dans son ordre, avec leurs bornes ; un essai les compare à backend/critiques.lg. */
export const COLONNES = Object.freeze({
  id: { genre: 'cle' },
  titre: texte(1, 300),
  titre_original: texte(1, 300),
  annee: entier(1870, 2100),
  annee_fin: entier(0, 2100),
  serie: { genre: 'booleen' },
  saisons: entier(0, 100),
  duree: entier(0, 1000),
  auteurs: texte(0, 300),
  pays: texte(0, 300),
  genres: texte(0, 300),
  resume: texte(0, 600),
  wikidata: texte(0, 13),
});

/**
 * Un texte en littéral SQL, en ASCII seulement : l'encodage du client, de la console ou du fichier n'y change rien. Une barre oblique
 * inverse ou un caractère hors de l'ASCII imprimable passe par la forme E'…', qui se lit de la même façon quel que soit le réglage
 * standard_conforming_strings. Un NUL, que PostgreSQL ne range pas, et une moitié de paire sont refusés.
 */
export function litteral(valeur) {
  if (typeof valeur !== 'string' || /[\0\p{Cs}]/u.test(valeur)) {
    throw new RangeError('Texte impossible à ranger dans la base.');
  }
  const double = valeur.replaceAll("'", "''");
  if (/^[ -[\]-~]*$/.test(double)) {
    return `'${double}'`;
  }
  const echappe = double.replace(/[^ -[\]-~]/gu, (c) => {
    const point = c.codePointAt(0);
    return c === '\\' ? '\\\\' : point > 0xFFFF ? `\\U${point.toString(16).padStart(8, '0')}` : `\\u${point.toString(16).padStart(4, '0')}`;
  });
  return `E'${echappe}'`;
}

/** Une liste rangée dans un seul texte : « a, b ». Un nom qui a une virgule s'y lirait comme deux. */
function enTexte(noms) {
  if (noms.some((nom) => nom.includes(','))) {
    throw new RangeError('Une virgule dans un nom : la liste ne se relirait pas.');
  }
  return noms.join(', ');
}

/** Une fiche de site/catalogue.js en ligne de la table : 0 pour une année de fin, des saisons ou une durée absentes. */
export function ligneDe(oeuvre) {
  return {
    id: uuidDeQ(oeuvre.wikidata), titre: oeuvre.titre, titre_original: oeuvre.titreOriginal, annee: oeuvre.annee,
    annee_fin: oeuvre.anneeFin ?? 0, serie: oeuvre.type === 'serie', saisons: oeuvre.saisons ?? 0, duree: oeuvre.duree ?? 0,
    auteurs: enTexte(oeuvre.auteurs), pays: enTexte(oeuvre.pays), genres: enTexte(oeuvre.genres), resume: oeuvre.resume,
    wikidata: oeuvre.wikidata,
  };
}

const ECHANTILLON = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'donnees', 'echantillon', 'oeuvres.jsonl');

/**
 * Une fiche de l'échantillon sous la forme de site/catalogue.js, ou null si la table la refuserait : elle veut une année, et des saisons
 * pour une série. Rien n'est inventé pour l'y faire entrer. Un nom qui a une virgule s'omet : la liste ne se relirait pas.
 */
export function depuisLEchantillon({ q, type, titre, original, annee, fin, genres, pays, par, minutes, saisons }) {
  const sansVirgule = (noms) => noms.filter((nom) => !nom.includes(','));
  if (annee === null || (type === 'serie' && saisons === null)) {
    return null;
  }
  return { wikidata: q, type, titre, titreOriginal: original ?? titre, annee, anneeFin: fin, saisons: type === 'serie' ? saisons : null, duree: minutes?.[0] ?? null,
    auteurs: sansVirgule(par), pays: sansVirgule(pays), genres: sansVirgule(genres), resume: '' };
}

/** Les œuvres de la démonstration, dont les fiches sont plus complètes, puis celles de l'échantillon qu'elle n'a pas. */
export function oeuvresDuSite() {
  const deja = new Set(CATALOGUE.map((o) => o.wikidata));
  const autres = readFileSync(ECHANTILLON, 'utf8').split('\n').filter((ligne) => ligne.trim() !== '').map((ligne) => JSON.parse(ligne));
  return [...CATALOGUE, ...autres.filter((o) => !deja.has(o.q)).map(depuisLEchantillon).filter((o) => o !== null)];
}

function valeurEnSql(colonne, valeur) {
  const { genre, min, max } = COLONNES[colonne];
  const juste = genre === 'cle' ? valeur !== null
    : genre === 'booleen' ? typeof valeur === 'boolean'
      : genre === 'entier' ? Number.isInteger(valeur) && valeur >= min && valeur <= max
        // En caractères, comme char_length dans la base.
        : typeof valeur === 'string' && [...valeur].length >= min && [...valeur].length <= max;
  if (!juste) {
    throw new RangeError(`Valeur refusée pour la colonne ${colonne}.`);
  }
  return genre === 'texte' ? litteral(valeur) : genre === 'cle' ? `'${valeur}'` : String(valeur);
}

/** Le SQL entier, une ligne par œuvre. Une seule fiche fausse, ou deux de même clé, et rien n'est écrit. */
export function sqlDesOeuvres(oeuvres) {
  const lignes = oeuvres.map(ligneDe);
  if (lignes.length === 0 || new Set(lignes.map((l) => l.id)).size !== lignes.length) {
    throw new RangeError('Aucune œuvre, ou deux œuvres de même clé.');
  }
  const colonnes = Object.keys(COLONNES);
  return [
    '-- Produit par outils/oeuvres-en-sql.js : ne pas modifier a la main. Rejouable : une oeuvre deja la reste telle quelle.',
    '-- A jouer par un role qui passe outre les regles par ligne (CONTRAT.md) : psql -v ON_ERROR_STOP=1 -f oeuvres.sql',
    'BEGIN;',
    `INSERT INTO "public"."Oeuvre" (${colonnes.map((c) => `"${c}"`).join(', ')}) VALUES`,
    lignes.map((l) => `  (${colonnes.map((c) => valeurEnSql(c, l[c])).join(', ')})`).join(',\n'),
    'ON CONFLICT ("id") DO NOTHING;',
    'COMMIT;',
    '',
  ].join('\n');
}

if (process.argv[1] !== undefined && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const options = process.argv.slice(2);
  if (options.length > 1 || (options.length === 1 && options[0] !== '--echantillon')) {
    console.error('Une seule option : node outils/oeuvres-en-sql.js [--echantillon] > oeuvres.sql');
    process.exitCode = 2;
  } else {
    process.stdout.write(sqlDesOeuvres(options.length === 0 ? CATALOGUE : oeuvresDuSite()));
  }
}
