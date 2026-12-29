// Calcul des notes : un module sans DOM et sans dépendance extérieure, chargé par la page et par les essais
// (`node --test`). Chaque formule est expliquée en clair sur la page « Méthode » du site.
// Les règles d'une critique (échelle, critères, contrôle du texte) vivent dans regles.js, le module pur partagé
// avec un futur serveur ; elles sont reprises ici telles quelles pour la page.

import { CRITERES, NOTE_MAX, NOTE_MIN, estNote } from './regles.js';

export {
  CRITERES, LONGUEUR_MAX, LONGUEUR_MIN, NOTE_MAX, NOTE_MIN, estNote, longueur, longueurUtile, normaliserTexte,
  validerCritique,
} from './regles.js';

/**
 * Le poids de l'a priori de la note pondérée : tout se passe comme si chaque œuvre recevait d'avance
 * POIDS_A_PRIORI notes égales à la moyenne générale. À régler quand il y aura de vrais volumes.
 */
export const POIDS_A_PRIORI = 5;

/** La moyenne générale quand il n'existe encore aucune critique : le milieu de l'échelle. */
export const NOTE_NEUTRE = (NOTE_MIN + NOTE_MAX) / 2;

/** Seuils de la fiabilité affichée à côté d'une note : selon le nombre de critiques. */
export const SEUILS_DE_FIABILITE = Object.freeze({ provisoire: 1, aConfirmer: 5, solide: 20 });

/**
 * Lit un entier tapé dans un formulaire : des chiffres seulement, sans signe, espace, zéro en tête ni décimale.
 * Rend NaN pour tout le reste (« 08 », « 8.0 », « 1e1 », « 8 », « »).
 */
export function entierDepuisSaisie(s) {
  if (typeof s !== 'string' || !/^(?:0|[1-9][0-9]{0,8})$/.test(s)) {
    return NaN;
  }
  return Number(s);
}

function verifierNotes(notes) {
  if (!Array.isArray(notes)) {
    throw new TypeError('Un tableau de notes est attendu.');
  }
  for (const n of notes) {
    if (!estNote(n)) {
      throw new RangeError(`Note hors de l’échelle : ${String(n)}.`);
    }
  }
}

/** Moyenne simple, ou null sans aucune note. */
export function moyenne(notes) {
  verifierNotes(notes);
  if (notes.length === 0) {
    return null;
  }
  let somme = 0;
  for (const n of notes) {
    somme += n;
  }
  return somme / notes.length;
}

/** Médiane (la moyenne des deux notes du milieu pour un nombre pair), ou null sans aucune note. */
export function mediane(notes) {
  verifierNotes(notes);
  if (notes.length === 0) {
    return null;
  }
  const triees = [...notes].sort((a, b) => a - b);
  const milieu = Math.floor(triees.length / 2);
  return triees.length % 2 === 1 ? triees[milieu] : (triees[milieu - 1] + triees[milieu]) / 2;
}

/** Répartition : dix compteurs, l'indice 0 pour la note 1, l'indice 9 pour la note 10. */
export function distribution(notes) {
  verifierNotes(notes);
  const compte = new Array(NOTE_MAX - NOTE_MIN + 1).fill(0);
  for (const n of notes) {
    compte[n - NOTE_MIN] += 1;
  }
  return compte;
}

/**
 * Note pondérée (moyenne bayésienne) : (poids × aPriori + somme des notes) / (poids + nombre de notes).
 * Peu de notes : le résultat reste près de l'a priori ; beaucoup de notes : il rejoint la moyenne simple.
 * Rend null sans aucune note (on n'affiche pas de note pour une œuvre que personne n'a notée).
 */
export function moyennePonderee(notes, aPriori, poids = POIDS_A_PRIORI) {
  verifierNotes(notes);
  if (!(Number.isFinite(aPriori) && aPriori >= NOTE_MIN && aPriori <= NOTE_MAX)) {
    throw new RangeError('L’a priori doit être dans l’échelle.');
  }
  if (!(Number.isFinite(poids) && poids >= 0)) {
    throw new RangeError('Le poids de l’a priori doit être positif ou nul.');
  }
  if (notes.length === 0) {
    return null;
  }
  let somme = 0;
  for (const n of notes) {
    somme += n;
  }
  return (poids * aPriori + somme) / (poids + notes.length);
}

function horodatage(critique) {
  const t = typeof critique.date === 'string' ? Date.parse(critique.date) : NaN;
  return Number.isNaN(t) ? -Infinity : t;
}

/**
 * Une seule critique par compte et par œuvre, même si la source en livre plusieurs (le langage n'a pas encore de
 * contrainte d'unicité) : on garde la plus récente ; à date égale ou absente, la dernière reçue. L'ordre d'arrivée
 * des critiques gardées est conservé.
 */
export function dedoublonner(critiques) {
  const gardees = new Map();
  critiques.forEach((c, rang) => {
    const cle = JSON.stringify([c.oeuvre, c.auteur]);
    const deja = gardees.get(cle);
    if (deja === undefined || horodatage(c) >= horodatage(deja.critique)) {
      gardees.set(cle, { critique: c, rang });
    }
  });
  return [...gardees.values()].sort((a, b) => a.rang - b.rang).map((x) => x.critique);
}

/** Moyenne générale de toutes les critiques (une par compte et par œuvre), ou NOTE_NEUTRE s'il n'y en a aucune. */
export function moyenneGenerale(critiques) {
  const m = moyenne(dedoublonner(critiques).map((c) => c.note));
  return m === null ? NOTE_NEUTRE : m;
}

/** Pour chaque critère : la moyenne des critiques qui l'ont noté et leur nombre (« pas d'avis » ne compte pas). */
export function resumeCriteres(critiques) {
  const resultat = {};
  for (const { cle } of CRITERES) {
    const valeurs = [];
    for (const c of critiques) {
      const v = c.criteres ? c.criteres[cle] : null;
      if (v !== null && v !== undefined) {
        valeurs.push(v);
      }
    }
    resultat[cle] = { moyenne: moyenne(valeurs), nombre: valeurs.length };
  }
  return resultat;
}

/** La fiabilité d'une note, selon le nombre de critiques : un code et une phrase. */
export function fiabilite(nombre) {
  if (!Number.isInteger(nombre) || nombre < 0) {
    throw new RangeError('Un nombre de critiques est attendu.');
  }
  if (nombre < SEUILS_DE_FIABILITE.provisoire) {
    return { code: 'aucune', texte: 'aucune critique' };
  }
  if (nombre < SEUILS_DE_FIABILITE.aConfirmer) {
    return { code: 'provisoire', texte: `note provisoire : moins de ${SEUILS_DE_FIABILITE.aConfirmer} critiques` };
  }
  if (nombre < SEUILS_DE_FIABILITE.solide) {
    return { code: 'a-confirmer', texte: `note à confirmer : moins de ${SEUILS_DE_FIABILITE.solide} critiques` };
  }
  return { code: 'solide', texte: `note solide : ${SEUILS_DE_FIABILITE.solide} critiques ou plus` };
}

/**
 * Tout ce qu'une fiche affiche, pour les critiques d'UNE œuvre : nombre, moyenne, médiane, note pondérée,
 * répartition, critères et fiabilité. `aPriori` est la moyenne générale du site (moyenneGenerale).
 */
export function resumer(critiques, { aPriori = NOTE_NEUTRE, poids = POIDS_A_PRIORI } = {}) {
  const uniques = dedoublonner(critiques);
  const notes = uniques.map((c) => c.note);
  return {
    nombre: notes.length,
    moyenne: moyenne(notes),
    mediane: mediane(notes),
    ponderee: moyennePonderee(notes, aPriori, poids),
    distribution: distribution(notes),
    criteres: resumeCriteres(uniques),
    fiabilite: fiabilite(notes.length),
  };
}

function comparerTitres(a, b) {
  return a.oeuvre.titre.localeCompare(b.oeuvre.titre, 'fr') || a.oeuvre.id.localeCompare(b.oeuvre.id);
}

/**
 * Ordre « mieux notés » : la note pondérée décroissante, puis le plus de critiques, puis le titre ;
 * les œuvres sans critique à la fin.
 */
export function comparerParNote(a, b) {
  const pa = a.resume.ponderee;
  const pb = b.resume.ponderee;
  if (pa === null || pb === null) {
    if (pa === null && pb === null) {
      return comparerTitres(a, b);
    }
    return pa === null ? 1 : -1;
  }
  if (pb !== pa) {
    return pb - pa;
  }
  if (b.resume.nombre !== a.resume.nombre) {
    return b.resume.nombre - a.resume.nombre;
  }
  return comparerTitres(a, b);
}

/**
 * Le classement du site : chaque œuvre avec son résumé, la moyenne générale servant d'a priori, dans l'ordre
 * comparerParNote. Une critique d'une œuvre absente du catalogue est ignorée pour l'œuvre, mais compte dans la
 * moyenne générale.
 */
export function classer(oeuvres, critiques, { poids = POIDS_A_PRIORI } = {}) {
  const uniques = dedoublonner(critiques);
  const aPriori = moyenneGenerale(uniques);
  const parOeuvre = new Map();
  for (const c of uniques) {
    if (!parOeuvre.has(c.oeuvre)) {
      parOeuvre.set(c.oeuvre, []);
    }
    parOeuvre.get(c.oeuvre).push(c);
  }
  return oeuvres
    .map((oeuvre) => ({ oeuvre, resume: resumer(parOeuvre.get(oeuvre.id) ?? [], { aPriori, poids }) }))
    .sort(comparerParNote);
}

/** Écrit une note à la française, une décimale : 7,4 ; un tiret quand il n'y a rien à écrire. */
export function formaterNote(x) {
  if (x === null || x === undefined || !Number.isFinite(x)) {
    return '—';
  }
  return (Math.round(x * 10) / 10).toFixed(1).replace('.', ',');
}
