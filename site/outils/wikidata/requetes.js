// Les requêtes envoyées à Wikidata, et les classes d'œuvres qu'on y prend. Module pur : il écrit des textes, il n'envoie rien.
// Une requête ne contient que des identifiants vérifiés un à un et des nombres bornés, jamais un texte venu d'ailleurs.

import { identifiantWikidata } from '../../site/externe.js';

const film = (...formes) => Object.freeze({ type: 'film', formes: Object.freeze(formes) });
const serie = (...formes) => Object.freeze({ type: 'serie', formes: Object.freeze(formes) });

/**
 * Les classes récupérées (« nature de l'élément », P31), d'après le compte des œuvres de chacune le 23/12/2026. Écartées exprès :
 * épisodes et saisons, clips, publicités, bandes-annonces, albums vidéo, projets jamais sortis, émissions de plateau
 * (« programme de télévision »), suites de films : ce ne sont ni des films ni des séries.
 */
export const CLASSES = Object.freeze({
  Q11424: film(), // film
  Q24869: film(), // long métrage
  Q12912091: film(), // film de fiction
  Q226730: film(), // film muet
  Q130232: film(), // film dramatique
  Q120243801: film(), // film sorti directement en vidéo
  Q370630: film(), // film pour le web
  Q336144: film(), // film à sketches
  Q202866: film('animation'), // film d'animation
  Q29168811: film('animation'), // long métrage d'animation
  Q20650540: film('animation'), // film d'animation japonais
  Q93204: film('documentaire'), // film documentaire
  Q3566966: film('documentaire'), // webdocumentaire
  Q24862: film('court'), // court métrage
  Q20667187: film('court'), // court métrage muet
  Q17517379: film('animation', 'court'), // court métrage d'animation
  Q117209498: film('animation', 'court'), // court métrage d'animation japonais
  Q121742706: film('documentaire', 'court'), // court métrage documentaire
  Q506240: film('telefilm'), // téléfilm
  Q98701476: film('telefilm'), // téléfilm en deux parties
  Q122914758: film('telefilm'), // téléfilm en trois parties
  Q98807719: film('telefilm', 'animation'), // téléfilm d'animation
  Q5398426: serie(), // série télévisée
  Q1366112: serie(), // série dramatique
  Q7724161: serie(), // feuilleton
  Q23745: serie(), // télénovela
  Q23739: serie(), // soap opera
  Q170238: serie(), // sitcom
  Q1273568: serie(), // série pour enfants
  Q1658957: serie(), // série thaïlandaise
  Q28195059: serie(), // série chinoise
  Q9335576: serie(), // série comique
  Q140159753: serie(), // série de marionnettes
  Q1259759: serie('mini'), // mini-série
  Q63952888: serie('animation'), // série d'animation japonaise
  Q117467246: serie('animation'), // série télévisée d'animation
  Q581714: serie('animation'), // série d'animation
  Q113687694: serie('animation'), // série d'animation sortie en vidéo
  Q113671041: serie('animation', 'web'), // série d'animation sortie en ligne
  Q137723542: serie('animation'), // série d'animation coréenne
  Q117467240: serie('animation', 'web'), // web-série d'animation
  Q526877: serie('web'), // web-série
  Q89273633: serie('web'), // série diffusée sur une plateforme de vidéos
  Q24855895: serie('web'), // web-série dramatique
  Q137613441: serie('documentaire'), // série documentaire
  Q133731271: serie('documentaire'), // série télévisée documentaire
});

/** Le plus d'œuvres qu'une requête puisse demander, et le plus d'identifiants qu'une liste puisse rendre d'un coup. */
export const OEUVRES_PAR_REQUETE = 2000;
export const IDENTIFIANTS_PAR_LISTE = 50_000;

function valeurs(ids) {
  if (!Array.isArray(ids) || ids.length === 0 || ids.length > OEUVRES_PAR_REQUETE) {
    throw new RangeError('Nombre d’identifiants hors des bornes.');
  }
  return ids.map((id) => {
    if (typeof id !== 'string' || identifiantWikidata(id) !== id) {
      throw new RangeError('Identifiant mal formé.');
    }
    return `wd:${id}`;
  }).join(' ');
}

function tranche(motif, decalage, limite) {
  if (!Number.isInteger(decalage) || decalage < 0 || !Number.isInteger(limite) || limite < 1 || limite > IDENTIFIANTS_PAR_LISTE) {
    throw new RangeError('Tranche hors des bornes.');
  }
  return `SELECT ?f WHERE { SERVICE bd:slice { ${motif} bd:serviceParam bd:slice.offset ${decalage} . `
    + `bd:serviceParam bd:slice.limit ${limite} . } }`;
}

/** Les œuvres d'une classe, par tranches : un parcours d'index, qui ne coûte presque rien au service. */
export function requeteDeListe(classe, decalage, limite) {
  return tranche(`?f wdt:P31 ${valeurs([classe])} .`, decalage, limite);
}

/** Tout ce qui porte au moins un « score de critique » (P444), œuvre ou non : on croise ensuite avec le catalogue. */
export function requeteDeListeDesScores(decalage, limite) {
  return tranche('?f p:P444 ?s .', decalage, limite);
}

/**
 * Les faits de quelques œuvres : une ligne par œuvre, propriété et valeur. La durée est convertie en secondes par Wikidata. Le titre
 * d'une partie (P518 : « South America », la saison 29 de South Park) n'est pas celui de l'œuvre : il reste là-bas.
 */
export function requeteDesFiches(ids) {
  return `SELECT ?f ?p ?v WHERE { VALUES ?f { ${valeurs(ids)} }
  { VALUES ?p { wdt:P31 wdt:P577 wdt:P580 wdt:P582 wdt:P495 wdt:P57 wdt:P170 wdt:P136 wdt:P2437 wdt:P1113 wdt:P345 wdt:P4947
      wdt:P4983 wdt:P8013 wdt:P8600 wikibase:sitelinks } ?f ?p ?v }
  UNION { ?f p:P1476 ?t . ?t a wikibase:BestRank ; ps:P1476 ?v . FILTER NOT EXISTS { ?t pq:P518 ?partie } BIND(wdt:P1476 AS ?p) }
  UNION { ?f rdfs:label ?v . FILTER(LANG(?v) IN ("fr", "en", "mul")) BIND(rdfs:label AS ?p) }
  UNION { ?f p:P2047/psn:P2047/wikibase:quantityAmount ?v . BIND(wdt:P2047 AS ?p) } }`;
}

/** Les scores de critique de quelques œuvres : la note, qui l'a donnée, comment, sur combien d'avis, quand, et pour quelle partie. */
export function requeteDesScores(ids) {
  return `SELECT ?f ?s ?note ?par ?date ?methode ?nombre ?rang ?vu ?partie WHERE { VALUES ?f { ${valeurs(ids)} }
  ?f p:P444 ?s . ?s ps:P444 ?note ; wikibase:rank ?rang .
  OPTIONAL { ?s pq:P447 ?par } OPTIONAL { ?s pq:P585 ?date } OPTIONAL { ?s pq:P459 ?methode } OPTIONAL { ?s pq:P7887 ?nombre }
  OPTIONAL { ?s pq:P518|pq:P4908 ?partie } OPTIONAL { ?s prov:wasDerivedFrom/pr:P813 ?vu } }`;
}

/** Le nom de quelques éléments (personnes, pays, genres, sources), en français, commun à toutes les langues ou en anglais. */
export function requeteDesNoms(ids) {
  return `SELECT ?e ?nom WHERE { VALUES ?e { ${valeurs(ids)} } ?e rdfs:label ?nom . FILTER(LANG(?nom) IN ("fr", "en", "mul")) }`;
}

/** Le nom de quelques œuvres dans toutes les langues : pour celles qui n'en ont ni en français, ni en anglais. */
export function requeteDesTitres(ids) {
  return `SELECT ?e ?nom WHERE { VALUES ?e { ${valeurs(ids)} } ?e rdfs:label ?nom . }`;
}
