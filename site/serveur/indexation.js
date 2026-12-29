// L'index du catalogue : ce que le serveur garde en mémoire pour filtrer, ranger et chercher parmi des centaines de milliers
// d'œuvres sans en relire une seule. Une œuvre y est son rang (0 : la plus connue) ; ses fiches, elles, restent sur le disque.
// Module pur : des œuvres rangées dans l'ordre, et il rend des tableaux et deux vocabulaires.

import { motsDe } from '../site/recherche.js';
import { synthese } from '../site/synthese.js';
import { GENRES } from '../outils/catalogue/genres.js';

/** Le type et les formes d'une œuvre (site/listes.js), chacun son bit dans `drapeaux`. */
export const BITS = Object.freeze({ serie: 1, animation: 2, documentaire: 4, court: 8, telefilm: 16, mini: 32, web: 64 });
export const SANS_NOTE = 255;

/** Les tableaux de l'index et leur sorte : ce qui s'écrit sur le disque, dans cet ordre. */
export const TABLEAUX = Object.freeze({ numeros: Uint32Array, rangsDesNumeros: Uint32Array, genres: Uint32Array, paysDebuts: Uint32Array,
  parTitre: Uint32Array, motsDebuts: Uint32Array, motsRangs: Uint32Array, titresDebuts: Uint32Array, titresRangs: Uint32Array,
  trigrammesDebuts: Uint32Array, trigrammesMots: Uint32Array, annees: Uint16Array, paysListe: Uint16Array, drapeaux: Uint8Array,
  notes: Uint8Array, sources: Uint8Array, ecarts: Uint8Array });

export const LONGUEUR_D_UN_MOT = 40;
const LONGUEUR_D_UN_TITRE = 100;

/** Des entiers qu'on ajoute un à un, sans un objet par entier. */
class Entiers {
  constructor() {
    this.tableau = new Uint32Array(1024);
    this.nombre = 0;
  }

  ajouter(x) {
    if (this.nombre === this.tableau.length) {
      const plusGrand = new Uint32Array(2 * this.nombre);
      plusGrand.set(this.tableau);
      this.tableau = plusGrand;
    }
    this.tableau[this.nombre] = x;
    this.nombre += 1;
  }
}

/** Un vocabulaire et, pour chacun de ses mots, les rangs des œuvres qui l'ont, du plus petit au plus grand. */
class Vocabulaire {
  constructor() {
    this.numeros = new Map();
    this.mots = new Entiers();
    this.rangs = new Entiers();
  }

  ajouter(mot, rang) {
    let numero = this.numeros.get(mot);
    if (numero === undefined) {
      numero = this.numeros.size;
      this.numeros.set(mot, numero);
    }
    this.mots.ajouter(numero);
    this.rangs.ajouter(rang);
  }

  /** { mots, debuts, rangs } : les rangs du mot i vont de debuts[i] à debuts[i + 1]. Les mots sont dans l'ordre des codes. */
  ranger() {
    const mots = [...this.numeros.keys()].sort();
    const place = new Uint32Array(mots.length);
    mots.forEach((mot, i) => {
      place[this.numeros.get(mot)] = i;
    });
    const debuts = new Uint32Array(mots.length + 1);
    for (let i = 0; i < this.mots.nombre; i += 1) {
      debuts[place[this.mots.tableau[i]] + 1] += 1;
    }
    for (let i = 0; i < mots.length; i += 1) {
      debuts[i + 1] += debuts[i];
    }
    const libre = debuts.slice(0, mots.length);
    const rangs = new Uint32Array(this.rangs.nombre);
    for (let i = 0; i < this.rangs.nombre; i += 1) {
      const mot = place[this.mots.tableau[i]];
      rangs[libre[mot]] = this.rangs.tableau[i];
      libre[mot] += 1;
    }
    return { mots, debuts, rangs };
  }
}

// Trois lettres de suite, bords compris, en un nombre : 0 pour le bord, 1 à 10 pour un chiffre, 11 à 36 pour une lettre.
const BASE = 37;
export const TRIGRAMMES = BASE ** 3;

/** Les trigrammes d'un mot, chacun une fois ; aucun pour un mot qui n'est pas en lettres latines simples ou en chiffres. */
export function trigrammesDe(mot) {
  if (!/^[a-z0-9]{3,24}$/.test(mot)) {
    return [];
  }
  const codes = [0, ...Array.from(mot, (c) => (c <= '9' ? c.charCodeAt(0) - 47 : c.charCodeAt(0) - 86)), 0];
  return [...new Set(codes.slice(2).map((c, i) => (codes[i] * BASE + codes[i + 1]) * BASE + c))];
}

function rangerLesTrigrammes(mots) {
  const debuts = new Uint32Array(TRIGRAMMES + 1);
  mots.forEach((mot) => trigrammesDe(mot).forEach((t) => {
    debuts[t + 1] += 1;
  }));
  for (let t = 0; t < TRIGRAMMES; t += 1) {
    debuts[t + 1] += debuts[t];
  }
  const libre = debuts.slice(0, TRIGRAMMES);
  const liste = new Uint32Array(debuts[TRIGRAMMES]);
  mots.forEach((mot, i) => trigrammesDe(mot).forEach((t) => {
    liste[libre[t]] = i;
    libre[t] += 1;
  }));
  return { debuts, liste };
}

/** Le titre d'une œuvre tel qu'on le cherche en entier : ses mots simplifiés, séparés d'une espace. */
export function titreSimple(texte) {
  return motsDe(texte).join(' ').slice(0, LONGUEUR_D_UN_TITRE);
}

function compter(comptes, nom, type) {
  const compte = comptes.get(nom) ?? { films: 0, series: 0 };
  compte[type === 'serie' ? 'series' : 'films'] += 1;
  comptes.set(nom, compte);
}

const enListe = (comptes) => [...comptes].map(([nom, compte]) => ({ nom, ...compte })).sort((a, b) => a.nom.localeCompare(b.nom, 'fr'));

/**
 * Indexe `nombre` œuvres : `lire(rang)` rend chacune, les plus connues d'abord, et n'est appelé qu'une fois par œuvre. Rend
 * { tableaux, mots, titres, comptes }.
 */
export function indexer(nombre, lire) {
  const t = { genres: new Uint32Array(nombre), annees: new Uint16Array(nombre), drapeaux: new Uint8Array(nombre),
    notes: new Uint8Array(nombre).fill(SANS_NOTE), sources: new Uint8Array(nombre), ecarts: new Uint8Array(nombre),
    paysDebuts: new Uint32Array(nombre + 1) };
  const numeros = new Float64Array(nombre);
  const [mots, titres, pays] = [new Vocabulaire(), new Vocabulaire(), new Entiers()];
  const nomsDesPays = new Map();
  const titresAffiches = [];
  const [comptesGenres, comptesPays, comptesSources, comptesFormes] = [new Map(), new Map(), new Map(), new Map()];
  let avecScore = 0;
  for (let rang = 0; rang < nombre; rang += 1) {
    const o = lire(rang);
    numeros[rang] = Number(o.q.slice(1));
    titresAffiches.push(o.titre);
    t.annees[rang] = o.annee ?? 0;
    t.drapeaux[rang] = o.formes.reduce((bits, forme) => bits | BITS[forme], o.type === 'serie' ? BITS.serie : 0);
    t.genres[rang] = o.genres.reduce((bits, genre) => bits | (1 << GENRES.indexOf(genre)), 0) >>> 0;
    for (const nom of o.pays) {
      if (!nomsDesPays.has(nom)) {
        nomsDesPays.set(nom, nomsDesPays.size);
      }
      pays.ajouter(nomsDesPays.get(nom));
      compter(comptesPays, nom, o.type);
    }
    t.paysDebuts[rang + 1] = pays.nombre;
    o.genres.forEach((genre) => compter(comptesGenres, genre, o.type));
    o.formes.forEach((forme) => compter(comptesFormes, forme, o.type));

    const { note, sources, ecart } = synthese(o.scores);
    t.sources[rang] = Math.min(sources, 255);
    if (note !== null) {
      t.notes[rang] = note;
      t.ecarts[rang] = ecart;
    }
    avecScore += o.scores.length > 0 ? 1 : 0;
    new Set(o.scores.map((s) => s.source).filter((nom) => nom !== null)).forEach((nom) =>
      comptesSources.set(nom, (comptesSources.get(nom) ?? 0) + 1));

    const noms = [o.titre, o.original, o.autre].filter((texte) => texte !== null);
    new Set([...noms, ...o.par].flatMap(motsDe).map((mot) => mot.slice(0, LONGUEUR_D_UN_MOT))).forEach((mot) => mots.ajouter(mot, rang));
    new Set(noms.map(titreSimple)).forEach((titre) => titre !== '' && titres.ajouter(titre, rang));
  }
  const lesMots = mots.ranger();
  const lesTitres = titres.ranger();
  const lesTrigrammes = rangerLesTrigrammes(lesMots.mots);
  const parNumero = Uint32Array.from({ length: nombre }, (_, i) => i).sort((a, b) => numeros[a] - numeros[b]);
  const { compare } = new Intl.Collator('fr', { numeric: true, ignorePunctuation: true });
  return {
    tableaux: { ...t,
      numeros: Uint32Array.from(parNumero, (rang) => numeros[rang]), rangsDesNumeros: parNumero,
      parTitre: Uint32Array.from({ length: nombre }, (_, i) => i).sort((a, b) => compare(titresAffiches[a], titresAffiches[b]) || a - b),
      paysListe: Uint16Array.from(pays.tableau.subarray(0, pays.nombre)),
      motsDebuts: lesMots.debuts, motsRangs: lesMots.rangs, titresDebuts: lesTitres.debuts, titresRangs: lesTitres.rangs,
      trigrammesDebuts: lesTrigrammes.debuts, trigrammesMots: lesTrigrammes.liste },
    mots: lesMots.mots,
    titres: lesTitres.mots,
    comptes: { avecScore, tablePays: [...nomsDesPays.keys()], genres: enListe(comptesGenres), pays: enListe(comptesPays),
      formes: enListe(comptesFormes),
      sources: [...comptesSources].map(([nom, oeuvres]) => ({ nom, oeuvres })).sort((a, b) => b.oeuvres - a.oeuvres || (a.nom < b.nom ? -1 : 1)) },
  };
}
