// Les rafales, telles qu'elles se montrent : l'avis posé sur la fiche d'une œuvre qui en subit une, et le banc d'essai
// de la page « Le barème », où chacun attaque une œuvre imaginaire. La règle et les calculs sont ceux du site
// (rafales.js, notes.js) ; ce module n'en a pas d'autres.

import { adresseDeLaMethode } from './adresses.js';
import { additionner, compter, compteurVide, dateDuJour } from './compteurs.js';
import { dire, el, pastilles } from './dom.js';
import { NOTE_MAX, NOTE_MIN, formaterNote, moyenne, resumerLesJours } from './notes.js';
import { REGLE_DES_RAFALES } from './rafales.js';
import { classeDePart } from './vignette.js';

const JOUR_EN_CLAIR = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' });

/** « Le 9 juillet 2026 », « Du 1er au 2 juillet 2026 », « Du 30 juin 2026 au 1er juillet 2026 ». */
function direLaPeriode({ debut, fin }) {
  const [a, b] = [debut, fin].map((j) => JOUR_EN_CLAIR.format(dateDuJour(j)).replace(/^1 /, '1er '));
  if (debut === fin) {
    return `Le ${a}`;
  }
  const [jour, ...reste] = a.split(' ');
  return b.endsWith(` ${reste.join(' ')}`) ? `Du ${jour} au ${b}` : `Du ${a} au ${b}`;
}

/** L'avis d'une rafale sur la fiche : quand, combien, ce que serait la note avec elle ; null s'il n'y en a pas. */
export function avisDeRafale(resume) {
  if (resume.rafales.length === 0) {
    return null;
  }
  return el('section', { classe: 'bloc avis-de-rafale', 'aria-labelledby': 'titre-rafale' }, [
    el('h2', { id: 'titre-rafale', texte: 'Une rafale de critiques, mise de côté' }),
    ...resume.rafales.map((r) => {
      const parSemaine = Math.round(r.avant.parSemaine);
      return el('p', { texte: `${direLaPeriode(r)}, ${r.nombre} critiques sont arrivées, quand il en venait `
        + `${parSemaine < 1 ? 'moins d’une' : parSemaine === 1 ? 'une' : parSemaine} par semaine : ${formaterNote(r.moyenne)} en `
        + `moyenne, contre ${formaterNote(r.avant.moyenne)} avant.` });
    }),
    el('p', {}, ['Toutes celles de ces jours-là, bonnes ou mauvaises, se lisent plus bas mais ne comptent pas, tant qu’une '
      + 'personne n’a pas dit si c’est une attaque ou un nouveau public. Avec elles, la note serait '
      + `${formaterNote(resume.avecTout.ponderee)} au lieu de ${formaterNote(resume.ponderee)}. `,
    el('a', { classe: 'lien', href: adresseDeLaMethode('rafales'), texte: 'La règle, et de quoi l’essayer' })]),
  ]);
}

/** Les réglages du banc d'essai ; le premier choix montré est `depart`. */
export const REGLAGES = Object.freeze({
  sinceres: { legende: 'En un an, l’œuvre reçoit', depart: 50,
    options: [[5, '5 critiques'], [50, '50 critiques'], [500, '500 critiques']] },
  nombre: { legende: 'L’attaque en ajoute', depart: 100, options: [[20, '20'], [100, '100'], [1000, '1 000']] },
  note: { legende: 'Toutes à', depart: 1, options: [[1, '1 sur 10'], [10, '10 sur 10']] },
  duree: { legende: 'Étalées sur', depart: 1, options: [[1, 'un jour'], [7, 'une semaine'], [180, 'six mois']] },
});

const SEMAINES = 52;
const AN = SEMAINES * 7;
/** Les notes sincères, qui reviennent dans cet ordre : 6 en moyenne, pour qu'on puisse attaquer dans les deux sens. */
const NOTES_SINCERES = [6, 7, 5, 8, 6, 4, 7, 6, 5, 6];

/** Une année de compteurs : les critiques sincères à intervalles réguliers, l'attaque à partir du milieu. */
function annee({ sinceres, nombre, note, duree }) {
  const jours = Array.from({ length: AN }, (_, jour) => ({ jour, ...compteurVide() }));
  for (let i = 0; i < sinceres; i += 1) {
    compter(jours[Math.floor((i * AN) / sinceres)], { note: NOTES_SINCERES[i % NOTES_SINCERES.length] });
  }
  for (let i = 0; i < nombre; i += 1) {
    compter(jours[AN / 2 + Math.floor((i * duree) / nombre)], { note });
  }
  return jours;
}

/**
 * Une attaque, jugée par la règle du site : le résumé de l'œuvre `sans` elle et `avec` elle, la moyenne `simple` de
 * toutes ses critiques, et l'année semaine par semaine : [{ note, simple, ecartee }].
 */
export function essayer(reglage, site) {
  const jours = annee(reglage);
  const simple = (liste) => moyenne(additionner(liste).notes);
  const avec = resumerLesJours(jours, site);
  return {
    sans: resumerLesJours(annee({ ...reglage, nombre: 0 }), site),
    avec,
    simple: simple(jours),
    semaines: Array.from({ length: SEMAINES }, (_, s) => {
      const passees = jours.slice(0, (s + 1) * 7);
      return { note: resumerLesJours(passees, site).ponderee, simple: simple(passees),
        ecartee: avec.rafales.some((r) => r.debut < (s + 1) * 7 && r.fin >= s * 7) };
    }),
  };
}

/** Ce qu'il est advenu d'une attaque, en clair : repérée ou non, pourquoi, et ce que la note est devenue. */
export function direLIssue({ sans, avec }, { sinceres, duree }) {
  const [avant, apres] = [sans, avec].map((r) => formaterNote(r.ponderee));
  const effet = avant === apres ? `la note reste à ${apres}` : `la note passe de ${avant} à ${apres}`;
  if (avec.rafales.length > 0) {
    return `Repérée : ${avec.avecTout.nombre - avec.nombre} critiques sont mises de côté, et ${effet}. Sans la règle, elle `
      + `serait à ${formaterNote(avec.avecTout.ponderee)}.`;
  }
  const raison = sinceres < REGLE_DES_RAFALES.passe ? 'avec si peu de critiques, le site ne sait pas ce qui est habituel'
    : duree > 30 ? 'étalée sur six mois, elle ressemble à un public' : 'trop petite pour se distinguer';
  return `Pas repérée : ${raison}, et ${effet}.`;
}

/**
 * Le banc d'essai : quatre réglages, le verdict, les trois chiffres, et l'année en frise (un dessin, que le verdict et
 * les chiffres disent aux lecteurs d'écran). `site` : l'a priori du site (aPrioriDuSite).
 */
export function bancDEssai(site) {
  const verdict = el('p', { classe: 'banc-verdict', role: 'status' });
  const chiffres = ['Sans l’attaque', 'Moyenne simple', 'Note du site'].map((terme) => ({ terme, valeur: el('dd') }));
  const frise = el('div', { classe: 'frise' });
  const place = (note) => classeDePart((note - NOTE_MIN) / (NOTE_MAX - NOTE_MIN));
  const montrer = () => {
    const reglage = Object.fromEntries(Object.entries(groupes).map(([cle, g]) => [cle, Number(g.value)]));
    const essai = essayer(reglage, site);
    dire(verdict, direLIssue(essai, reglage));
    [essai.sans.ponderee, essai.simple, essai.avec.ponderee].forEach((n, i) => dire(chiffres[i].valeur, formaterNote(n)));
    frise.replaceChildren(...essai.semaines.map((s) => (
      el('span', { classe: s.ecartee ? 'frise-semaine frise-ecartee' : 'frise-semaine' }, [
        el('span', { classe: `frise-simple ${place(s.simple)}` }),
        el('span', { classe: `frise-note ${place(s.note)}` }),
      ]))));
  };
  const groupes = Object.fromEntries(Object.entries(REGLAGES).map(([cle, { legende, options, depart }]) => [cle,
    pastilles(legende, `banc-${cle}`, options.map(([v, texte]) => [String(v), texte]), String(depart), 'pastilles-banc', montrer)]));
  montrer();
  return el('div', { classe: 'banc' }, [
    el('h3', { texte: 'Essayez de faire tomber une note' }),
    el('div', { classe: 'banc-reglages' }, Object.values(groupes).map((g) => g.groupe)),
    verdict,
    el('dl', { classe: 'chiffres' }, chiffres.map(({ terme, valeur }) => (
      el('div', { classe: 'chiffre' }, [el('dt', { texte: terme }), valeur])))),
    el('div', { classe: 'banc-frise', 'aria-hidden': 'true' }, [
      frise,
      el('p', { classe: 'aide', texte: 'Une année, de gauche à droite, de 1 en bas à 10 en haut : la note du site en trait '
        + 'plein, la moyenne simple en pointillé, les semaines mises de côté sur fond teinté.' }),
    ]),
    el('p', { classe: 'aide', texte: 'Une simulation : une œuvre imaginaire, des notes régulières, 6 en moyenne, et la vraie '
      + 'règle du site. Aucune vraie critique.' }),
  ]);
}
