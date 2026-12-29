// Les compteurs : tout ce que la note d'une œuvre demande tient en dix-huit nombres par jour (dix pour les notes, deux
// par critère), sans relire une critique. Module pur, sans DOM ni horloge : la page s'en sert, un serveur pourra
// tenir les mêmes au fil de l'eau. Un essai vérifie que les deux chemins donnent les mêmes chiffres.

import { CRITERES, NOTE_MAX, NOTE_MIN, estNote } from './regles.js';

const JOUR = 24 * 60 * 60 * 1000;
const ECHELLE = NOTE_MAX - NOTE_MIN + 1;

/** Dix compteurs, un par note : l'indice 0 pour la note 1, l'indice 9 pour la note 10. */
export function dixCompteurs(notes) {
  if (!Array.isArray(notes)) {
    throw new TypeError('Un tableau de notes est attendu.');
  }
  const compte = new Array(ECHELLE).fill(0);
  for (const n of notes) {
    if (!estNote(n)) {
      throw new RangeError(`Note hors de l’échelle : ${String(n)}.`);
    }
    compte[n - NOTE_MIN] += 1;
  }
  return compte;
}

/** Le nombre et la somme des notes que disent dix compteurs. */
export function totaux(compte) {
  if (!Array.isArray(compte) || compte.length !== ECHELLE || !compte.every((n) => Number.isInteger(n) && n >= 0)) {
    throw new RangeError('Dix compteurs entiers, positifs ou nuls, sont attendus.');
  }
  let nombre = 0;
  let somme = 0;
  compte.forEach((n, i) => {
    nombre += n;
    somme += n * (i + NOTE_MIN);
  });
  return { nombre, somme };
}

/** Le compteur d'aucune critique : { notes, criteres: { scenario: { nombre, somme }, … } }. */
export function compteurVide() {
  return {
    notes: dixCompteurs([]),
    criteres: Object.fromEntries(CRITERES.map(({ cle }) => [cle, { nombre: 0, somme: 0 }])),
  };
}

/**
 * Ajoute une critique à un compteur (`sens` 1), ou l'en retire (-1) ; la modifier, c'est retirer l'ancienne puis
 * ajouter la nouvelle. Rend le compteur. Retirer une critique qui n'y est pas lève une RangeError.
 */
export function compter(compteur, critique, sens = 1) {
  const { notes, criteres } = compteur;
  if (!estNote(critique.note) || notes[critique.note - NOTE_MIN] + sens < 0) {
    throw new RangeError(`Note impossible à compter : ${String(critique.note)}.`);
  }
  notes[critique.note - NOTE_MIN] += sens;
  for (const { cle } of CRITERES) {
    const v = critique.criteres?.[cle] ?? null;
    if (v !== null) {
      const c = criteres[cle];
      if (!estNote(v) || c.nombre + sens < 0 || c.somme + sens * v < 0) {
        throw new RangeError(`Critère impossible à compter : ${String(v)}.`);
      }
      c.nombre += sens;
      c.somme += sens * v;
    }
  }
  return compteur;
}

/** La somme de plusieurs compteurs, dans un nouveau. */
export function additionner(compteurs) {
  const total = compteurVide();
  for (const { notes, criteres } of compteurs) {
    notes.forEach((n, i) => {
      total.notes[i] += n;
    });
    for (const { cle } of CRITERES) {
      total.criteres[cle].nombre += criteres[cle].nombre;
      total.criteres[cle].somme += criteres[cle].somme;
    }
  }
  return total;
}

/**
 * Le jour où une critique compte, en jours entiers depuis 1970 (temps universel) : celui de sa dernière version, pour
 * qu'une vieille critique réécrite pendant une rafale en fasse partie. null sans date lisible.
 */
export function jourDe(critique) {
  const t = Date.parse(critique.modifieeLe ?? critique.date);
  return Number.isNaN(t) ? null : Math.floor(t / JOUR);
}

/** L'instant où commence un jour compté depuis 1970, pour l'écrire en clair. */
export function dateDuJour(jour) {
  return new Date(jour * JOUR);
}

/** Les compteurs jour par jour, du plus ancien au plus récent ; les critiques sans date d'abord, au jour null. */
export function parJour(critiques) {
  const jours = new Map();
  for (const c of critiques) {
    const jour = jourDe(c);
    if (!jours.has(jour)) {
      jours.set(jour, { jour, ...compteurVide() });
    }
    compter(jours.get(jour), c);
  }
  return [...jours.values()].sort((a, b) => (a.jour ?? -Infinity) - (b.jour ?? -Infinity));
}
