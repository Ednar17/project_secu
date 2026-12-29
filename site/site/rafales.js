// Les rafales : des critiques qui arrivent d'un coup et tirent la note loin de ce qu'elle était. Une note pondérée ne
// s'en défend pas (trente critiques sincères à 8,5, puis cent à 1, et elle tombe vers 3) : il faut les voir venir.
//
// La règle est publique et ne regarde que des compteurs par jour (compteurs.js), jamais une note choisie : toutes les
// critiques de la période attendent, dans les deux sens. Elle met de côté, elle ne supprime rien : dire si c'est une
// attaque ou un nouveau public revient à une personne. Ses effets et ses limites (des critiques sincères gelées sans
// délai, un repère qui bouge) sont dans tests/rafales.test.js.

import { totaux } from './compteurs.js';

/**
 * Une rafale : en `fenetre` jours, au moins `minimum` critiques, au moins `fois` fois le rythme habituel, et une
 * moyenne à `ecart` points ou plus de celle d'avant. « Avant » : au moins `passe` critiques, sur `passeJours` jours au
 * moins ; sans ce passé, rien n'est habituel, et rien n'est repéré.
 */
export const REGLE_DES_RAFALES = Object.freeze({
  fenetre: 7, minimum: 10, fois: 2, ecart: 2, passe: 10, passeJours: 14,
});

/** Vrai si un jour tombe dans l'une des périodes. */
export function estPendant(periodes, jour) {
  return jour !== null && periodes.some((p) => jour >= p.debut && jour <= p.fin);
}

/**
 * Les rafales d'une œuvre, depuis ses compteurs par jour ([{ jour, notes }], du plus ancien au plus récent) :
 * [{ debut, fin, nombre, moyenne, avant: { moyenne, parSemaine } }], `debut` et `fin` compris. Le passé qui sert de
 * repère laisse les rafales déjà vues de côté, et deux rafales à moins d'une fenêtre l'une de l'autre n'en font qu'une.
 */
export function rafales(jours) {
  const { fenetre, minimum, fois, ecart, passe, passeJours } = REGLE_DES_RAFALES;
  const dates = jours.filter((j) => j.jour !== null).map(({ jour, notes }) => ({ jour, ...totaux(notes), avant: null }));
  const avant = { nombre: 0, somme: 0 };
  const dedans = { nombre: 0, somme: 0 };
  const deplacer = (tas, j, sens) => {
    tas.nombre += sens * j.nombre;
    tas.somme += sens * j.somme;
  };
  let premier = 0; // le premier jour de la fenêtre qui se termine au jour courant
  dates.forEach((j, dernier) => {
    deplacer(dedans, j, 1);
    for (; dates[premier].jour <= j.jour - fenetre; premier += 1) {
      deplacer(dedans, dates[premier], -1);
      if (dates[premier].avant === null) {
        deplacer(avant, dates[premier], 1);
      }
    }
    const recul = j.jour - fenetre + 1 - dates[0].jour;
    if (dedans.nombre < minimum || avant.nombre < passe || recul < passeJours) {
      return;
    }
    const rythme = avant.nombre / recul;
    const moyenneDAvant = avant.somme / avant.nombre;
    if (dedans.nombre < fois * rythme * fenetre || Math.abs(dedans.somme / dedans.nombre - moyenneDAvant) < ecart) {
      return;
    }
    // Les jours calmes du bord de la fenêtre n'en font pas partie.
    for (const x of dates.slice(premier, dernier + 1)) {
      if (x.nombre >= Math.max(2, fois * rythme)) {
        x.avant ??= { moyenne: moyenneDAvant, parSemaine: rythme * 7 };
      }
    }
  });

  const periodes = [];
  for (const j of dates.filter((x) => x.avant !== null)) {
    const derniere = periodes.at(-1);
    if (derniere !== undefined && j.jour - derniere.fin <= fenetre) {
      derniere.fin = j.jour;
    } else {
      periodes.push({ debut: j.jour, fin: j.jour, avant: j.avant });
    }
  }
  return periodes.map(({ debut, fin, avant: repere }) => {
    const total = { nombre: 0, somme: 0 };
    dates.filter((j) => j.jour >= debut && j.jour <= fin).forEach((j) => deplacer(total, j, 1));
    return { debut, fin, nombre: total.nombre, moyenne: total.somme / total.nombre, avant: repere };
  });
}
