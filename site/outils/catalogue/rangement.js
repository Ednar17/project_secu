// Une fiche de Wikidata (outils/wikidata/lecture.js) devient une œuvre du catalogue : un titre, un type, des noms en clair. Module
// pur. Rien n'est deviné : ce que Wikidata ne dit pas reste vide.

import { CLASSES } from '../wikidata/requetes.js';
import { estReserveeAuxAdultes } from './adultes.js';
import { formesDuNom, genresDuNom } from './genres.js';
import { titresDe } from './titres.js';

/** Quelques pays que Wikidata distingue selon l'époque ou le régime, ou nomme en entier : ici, en mots de tous les jours. */
const PAYS_EN_CLAIR = Object.freeze({ Q148: 'Chine', Q19188: 'Chine', Q29520: 'Chine', Q55: 'Pays-Bas', Q29999: 'Pays-Bas',
  Q1054923: 'Hong Kong', Q16957: 'Allemagne de l’Est', Q1206012: 'Allemagne', Q7318: 'Allemagne', Q43287: 'Allemagne', Q41304: 'Allemagne',
  Q219060: 'Palestine', Q174193: 'Royaume-Uni' });

function nomDuPays(q, noms) {
  const nom = Object.hasOwn(PAYS_EN_CLAIR, q) ? PAYS_EN_CLAIR[q] : noms.get(q);
  // Un élément sans nom français peut n'avoir que son numéro.
  return nom === undefined || /^Q[0-9]+$/.test(nom) ? null : nom[0].toLocaleUpperCase('fr') + nom.slice(1);
}

const PERSONNES_MAX = 4;
const PAYS_MAX = 6;

const sansDoublon = (liste) => [...new Set(liste)];

/** L'œuvre que dit une fiche, avec ses scores ; null si elle n'a pas sa place au catalogue (sans titre, réservée aux adultes…). */
export function ranger(fiche, scores, noms) {
  const natures = fiche.classes.filter((c) => Object.hasOwn(CLASSES, c)).map((c) => CLASSES[c]);
  const nomsDesGenres = fiche.genres.map((q) => noms.get(q)).filter((nom) => nom !== undefined);
  const titres = titresDe(fiche);
  if (natures.length === 0 || titres === null || estReserveeAuxAdultes(fiche, nomsDesGenres)) {
    return null;
  }
  const serie = natures.some((n) => n.type === 'serie');
  const debuts = [fiche.sortie, serie ? fiche.debut : null].filter((a) => a !== null);
  const annee = debuts.length === 0 ? null : Math.min(...debuts);
  const cree = serie && fiche.creation.length > 0;
  const personnes = (cree ? fiche.creation : fiche.realisation).map((q) => noms.get(q)).filter((nom) => nom !== undefined);
  return {
    q: fiche.q,
    type: serie ? 'serie' : 'film',
    formes: sansDoublon([...natures.filter((n) => n.type === (serie ? 'serie' : 'film')).flatMap((n) => n.formes),
      ...nomsDesGenres.flatMap(formesDuNom).filter((f) => !serie || f !== 'court')]),
    titre: titres.titre,
    original: titres.original,
    autre: titres.autre,
    annee,
    fin: serie && fiche.fin !== null && annee !== null && fiche.fin >= annee ? fiche.fin : null,
    genres: sansDoublon(nomsDesGenres.flatMap(genresDuNom)),
    pays: sansDoublon(fiche.pays.map((q) => nomDuPays(q, noms)).filter((nom) => nom !== null)).slice(0, PAYS_MAX),
    par: sansDoublon(personnes).slice(0, PERSONNES_MAX),
    role: cree ? 'creation' : 'realisation',
    minutes: fiche.minutes.length === 0 ? null : [Math.min(...fiche.minutes), Math.max(...fiche.minutes)],
    saisons: serie ? fiche.saisons : null,
    episodes: serie ? fiche.episodes : null,
    imdb: fiche.imdb,
    tmdb: fiche.tmdb,
    trakt: fiche.trakt,
    tvmaze: fiche.tvmaze,
    langues: fiche.langues,
    scores: scores.map((s) => ({ note: s.note, par: s.par, source: noms.get(s.par) ?? null, methode: s.methode, nombre: s.nombre,
      date: s.date })),
  };
}
