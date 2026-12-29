// Ce qu'on écrit, avant que ce soit une critique : un module pur, sans DOM, essayé par tests/saisie.test.js. La saisie
// brute d'un formulaire, les brouillons de la visite, et les phrases qui aident à noter sans rien imposer.

import {
  LONGUEUR_MIN, NOTE_MAX, NOTE_MIN, entierDepuisSaisie, formaterNote, longueurUtile, normaliserTexte, validerCritique,
} from './notes.js';
import { CRITERES, OCTETS_MAX_TEXTE, POINTS } from './regles.js';

const parCritere = (valeur) => Object.fromEntries(CRITERES.map(({ cle }) => [cle, valeur(cle)]));

const ouVide = (valeur) => (valeur === null ? '' : String(valeur));

/**
 * La saisie d'un formulaire vide : des textes, comme les champs les donnent ; '' pour « rien de choisi ». `saison` : la
 * dernière saison vue d'une série, quand on la connaît déjà (il n'y en a qu'une, ou on l'a dite sur la fiche).
 */
export function saisieVide(saison = null) {
  return { saison: ouVide(saison), note: '', criteres: parCritere(() => ''), pour: '', contre: '', texte: '',
    divulgache: false };
}

/** La saisie qui redonnerait cette critique. */
export function saisieDe({ saison, note, criteres, pour, contre, texte, divulgache }) {
  return { saison: ouVide(saison), note: String(note), criteres: parCritere((cle) => ouVide(criteres[cle])),
    pour: pour ?? '', contre: contre ?? '', texte, divulgache };
}

/** Ce que validerCritique attend : une note mal tapée devient NaN, jamais une note devinée. */
export function critiqueDe(saisie) {
  return {
    saison: saisie.saison === '' ? null : entierDepuisSaisie(saisie.saison),
    note: entierDepuisSaisie(saisie.note),
    criteres: parCritere((cle) => (saisie.criteres[cle] === '' ? null : entierDepuisSaisie(saisie.criteres[cle]))),
    pour: saisie.pour, contre: saisie.contre, texte: saisie.texte, divulgache: saisie.divulgache,
  };
}

/**
 * Vrai pour un texte si gros qu'il sera refusé sans être lu (OCTETS_MAX_TEXTE) : la page ne le parcourt pas non plus à
 * chaque frappe. Chaque unité UTF-16 pèse au moins un octet, sa longueur suffit donc à le savoir.
 */
export function estDemesure(texte) {
  return texte.length > OCTETS_MAX_TEXTE;
}

/** La première faute de chaque champ : la suivante viendra d'elle-même, si elle tient toujours. */
export function fautesParChamp(erreurs) {
  const fautes = new Map();
  for (const { champ, message } of erreurs) {
    if (!fautes.has(champ)) {
      fautes.set(champ, message);
    }
  }
  return fautes;
}

/** Les fautes d'une saisie, une par champ ; une note ou une saison oubliée dit quoi faire, pas ce que c'est. */
export function fautesDe(saisie, saisons = 0) {
  const controle = validerCritique(critiqueDe(saisie), saisons);
  const fautes = fautesParChamp(controle.ok ? [] : controle.erreurs);
  if (saisie.note === '') {
    fautes.set('note', `Choisissez votre note, de ${NOTE_MIN} à ${NOTE_MAX}.`);
  }
  if (saisie.saison === '' && saisons > 0) {
    fautes.set('saison', 'Dites jusqu’où vous avez vu la série.');
  }
  return fautes;
}

/** Vrai si deux saisies ont le même contenu. */
export function memeSaisie(a, b) {
  return a.saison === b.saison && a.note === b.note && a.texte === b.texte && a.divulgache === b.divulgache
    && POINTS.every(({ cle }) => a[cle] === b[cle]) && CRITERES.every(({ cle }) => a.criteres[cle] === b.criteres[cle]);
}

/**
 * Les brouillons de la visite, un par œuvre, en mémoire seulement. `quandCaChange(enCours)` est appelée quand il y en a
 * un premier, puis quand il n'en reste plus : c'est le moment de prévenir, ou non, avant de quitter la page.
 */
export function creerBrouillons(quandCaChange = () => {}) {
  const gardes = new Map();
  // Une saisie ne contient que des textes et une case : la copier ne recopie aucun texte, même énorme.
  const copie = (saisie) => ({ ...saisie, criteres: { ...saisie.criteres } });
  const suivre = (changer) => {
    const avant = gardes.size > 0;
    changer();
    if (avant !== gardes.size > 0) {
      quandCaChange(!avant);
    }
  };
  return Object.freeze({
    lire: (id) => (gardes.has(id) ? copie(gardes.get(id)) : null),
    /** Garde une saisie, sauf si elle ne dit rien de plus que `publiee`. */
    garder: (id, saisie, publiee) => suivre(() => {
      if (memeSaisie(saisie, publiee)) {
        gardes.delete(id);
      } else {
        gardes.set(id, copie(saisie));
      }
    }),
    oublier: (id) => suivre(() => gardes.delete(id)),
    /** Plus rien de personne : pour quand on se déconnecte. */
    toutOublier: () => suivre(() => gardes.clear()),
    enCours: () => gardes.size > 0,
  });
}

/** Ce qui manque encore pour publier : un texte assez long, une note et, pour une série, jusqu'où on l'a vue. */
export function direCeQuiManque(saisie, saisons = 0) {
  if (estDemesure(saisie.texte)) {
    return 'Votre texte est bien trop long.';
  }
  const visibles = longueurUtile(normaliserTexte(saisie.texte));
  const reste = LONGUEUR_MIN - visibles;
  const manques = saisons > 0 && saisie.saison === '' ? ['la dernière saison vue'] : [];
  if (visibles === 0) {
    manques.push(`votre texte (${LONGUEUR_MIN} caractères au moins)`);
  } else if (reste > 0) {
    manques.push(`${reste} caractère${reste === 1 ? '' : 's'}`);
  }
  if (saisie.note === '') {
    manques.push('votre note');
  }
  return manques.length === 0 ? 'Tout y est.' : `Il manque ${enumerer(manques)}.`;
}

/** Les critères déjà notés, rappelés au moment de choisir la note ; '' tant qu'il n'y en a pas deux. */
export function direLesCriteres(criteres) {
  const notes = CRITERES.map(({ cle }) => criteres[cle]).filter((v) => v !== '').map(Number);
  if (notes.length < 2) {
    return '';
  }
  const [bas, haut] = [Math.min(...notes), Math.max(...notes)];
  const moyenne = notes.reduce((somme, n) => somme + n, 0) / notes.length;
  return `Vos critères ${bas === haut ? `sont à ${bas}` : `vont de ${bas} à ${haut}, ${formaterNote(moyenne)} en moyenne`}`
    + ' : votre note peut s’en écarter.';
}

/** « A », « A et B », « A, B et C », « A, B et 3 autres ». */
function enumerer(noms) {
  const montres = noms.length <= 3 ? noms : [...noms.slice(0, 2), `${noms.length - 2} autres`];
  return montres.length === 1 ? montres[0] : `${montres.slice(0, -1).join(', ')} et ${montres.at(-1)}`;
}

/**
 * Une note, comparée à celles que la même personne a déjà mises (`autres` : [{ titre, note }]) : ses propres œuvres
 * servent de repères, pour qu'un 8 veuille dire la même chose d'une fois à l'autre. '' si c'est la première.
 */
export function direLesReperes(note, autres) {
  const a = (n) => enumerer(autres.filter((x) => x.note === n).map((x) => x.titre));
  const notes = autres.map((x) => x.note);
  if (notes.includes(note)) {
    return `Dans vos critiques : autant que ${a(note)}.`;
  }
  const dessous = Math.max(...notes.filter((n) => n < note));
  const dessus = Math.min(...notes.filter((n) => n > note));
  const reperes = [
    ...(Number.isFinite(dessous) ? [`plus que ${a(dessous)} (${dessous})`] : []),
    ...(Number.isFinite(dessus) ? [`moins que ${a(dessus)} (${dessus})`] : []),
  ];
  return reperes.length === 0 ? '' : `Dans vos critiques : ${reperes.join(', ')}.`;
}

/** Ce qu'une critique publiée, modifiée ou supprimée a changé à la note du site (deux résumés de notes.js). */
export function direLEffet(avant, apres) {
  if (apres.nombre === 0) {
    return 'Cette œuvre n’a plus de note.';
  }
  const [ancienne, nouvelle] = [avant, apres].map((resume) => formaterNote(resume.ponderee));
  if (avant.nombre === 0) {
    return `C’est la première : la note du site est de ${nouvelle}.`;
  }
  return ancienne === nouvelle ? `La note du site reste à ${nouvelle}.`
    : `La note du site passe de ${ancienne} à ${nouvelle}.`;
}

// Des mots qui annoncent souvent qu'on raconte la fin. Réglés sur les 33 exemples du site, donc sur peu de chose : ils
// ne servent qu'à rappeler la case à cocher, jamais à décider à la place de l'auteur.
const INDICES = new RegExp(`(?<![\\p{L}\\p{N}])(?:${[
  'meurt|meurent|mourra|mourront|se suicide|se sacrifie',
  '(?:l[’\']assassin|le tueur|la tueuse|le coupable|la coupable|le meurtrier|la meurtrière|le traître) (?:est|c[’\']est|n[’\']est)',
  'on (?:apprend|découvre|comprend) (?:que|qu(?=[’\']))',
  '(?:se révèle|s[’\']avère)(?:nt)? être',
  '(?:de|à|dans|sur|vers) la (?:toute )?fin(?! d)',
  '(?:scène|séquence|image|épisode|plan|chapitre|acte|révélation|confrontation|escalade|bataille) finale?',
  'derni(?:er|ère|ers|ères) (?:scènes?|images?|séquences?|minutes?|saisons?|épisodes?|plans?|actes?|chapitres?)',
  '(?:seconde|deuxième) moitié',
  'dénouement|retournements?|twist|épilogue',
].join('|')})(?![\\p{L}\\p{N}])`, 'iu');

/** Le premier passage qui pourrait révéler l'intrigue, tel qu'il est écrit, ou null. */
export function indiceDeDivulgache(texte) {
  return texte.match(INDICES)?.[0] ?? null;
}
