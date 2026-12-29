// La recherche du catalogue : un module pur, sans DOM ni dépendance, essayé par tests/recherche.test.js.
//
// On cherche mot à mot, dans n'importe quel ordre : l'œuvre doit avoir tous les mots tapés, dans son titre, son titre
// original, sa transcription, ses auteurs, ses pays, ses genres, son type ou ses années. Chaque mot est pris au plus
// sûr de ces quatre sens, et la page dit lequel quand il ne va pas de soi :
//   « juste »   le mot entier, à défaut un début de mot (on tape encore) ;
//   « resume »  à défaut, un mot du résumé (sauf si un autre mot ne se trouve nulle part : c'est un titre absent) ;
//   « proche »  à défaut, le mot le plus proche, à une ou deux fautes de frappe près ;
//   « absent »  rien : le mot est laissé de côté.
// Un mot entier l'emporte sur un début de mot (« roma » n'est pas « romance »), et rien ne se cherche au milieu d'un
// mot (« ran » n'est pas dans « Francis »), sauf dans une écriture sans espaces.

/** Au-delà, la recherche est coupée : personne ne tape un titre de cent caractères. */
export const LONGUEUR_DE_RECHERCHE = 100;

// Ce qui ne se voit pas : commandes, moitiés de paire isolées, non-caractères, invisibles. Restent les antiliants et les
// sélecteurs de variante, dont le persan, les écritures indiennes et les émojis composés ont besoin.
const INVISIBLES = new RegExp('(?![\\u200C\\u200D\\p{Variation_Selector}])'
  + '[\\p{Cc}\\p{Cf}\\p{Cs}\\p{Noncharacter_Code_Point}\\p{Default_Ignorable_Code_Point}]', 'gu');
const VISIBLE = /[\p{L}\p{N}\p{P}\p{S}]/u;

/**
 * Le texte cherché, tel que la page le garde, l'affiche et l'écrit dans son adresse, qu'il vienne du champ ou d'une
 * adresse que n'importe qui a pu forger : une ligne, sans commande ni renversement d'écriture (U+202E), en NFC, quatre
 * signes au plus par lettre, LONGUEUR_DE_RECHERCHE caractères au plus ; '' s'il n'y reste rien à voir. La seule fonction
 * qui le nettoie ; la repasser ne change rien.
 */
export function nettoyerRecherche(texte) {
  const net = texte.slice(0, 10 * LONGUEUR_DE_RECHERCHE).replace(/[\t-\r\u2028\u2029]/g, ' ').replace(INVISIBLES, '')
    .replace(/[\s\u2800]+/gu, ' ').normalize('NFC').replace(/(\p{M}{4})\p{M}+/gu, '$1').trim();
  const court = Array.from(net).slice(0, LONGUEUR_DE_RECHERCHE).join('').trim();
  return VISIBLE.test(court) ? court : '';
}

/**
 * Comment on nomme aussi un pays ou un genre. L'adjectif d'un pays est au féminin : le masculin en est un début de mot
 * (« japonais » de « japonaise »).
 */
export const AUTREMENT_DIT = Object.freeze({
  Algérie: ['algérienne'],
  Allemagne: ['allemande'],
  Australie: ['australienne'],
  Brésil: ['brésilienne'],
  'Corée du Sud': ['coréenne'],
  Espagne: ['espagnole'],
  'États-Unis': ['américaine', 'USA'],
  France: ['française'],
  'Hong Kong': ['hongkongaise'],
  Inde: ['indienne'],
  Iran: ['iranienne'],
  Italie: ['italienne'],
  Japon: ['japonaise'],
  Mauritanie: ['mauritanienne'],
  Mexique: ['mexicaine'],
  'Royaume-Uni': ['britannique', 'anglaise'],
  Suède: ['suédoise'],
  URSS: ['soviétique', 'russe'],
  animation: ['dessin animé'],
  horreur: ['épouvante'],
  policier: ['policière', 'polar'],
  romance: ['amour', 'romantique'],
  'science-fiction': ['SF'],
});

// Les lettres que la décomposition d'Unicode laisse entières.
const LETTRES = Object.freeze({ œ: 'oe', æ: 'ae', ß: 'ss', ø: 'o', ł: 'l', đ: 'd', ð: 'd', þ: 'th', ı: 'i' });

// Articles et prépositions : ignorés, sauf s'il n'y a qu'eux.
export const MOTS_VIDES = new Set(['a', 'an', 'and', 'au', 'aux', 'avec', 'd', 'dans', 'de', 'des', 'du', 'en', 'et', 'for',
  'in', 'l', 'la', 'le', 'les', 'of', 'par', 'pour', 'sur', 'the', 'un', 'une']);

// « 7 samouraïs » trouve « Les Sept Samouraïs », « de cinq à sept » trouve « de 5 à 7 ».
const EN_LETTRES = ['zero', 'un', 'deux', 'trois', 'quatre', 'cinq', 'six', 'sept', 'huit', 'neuf', 'dix', 'onze',
  'douze'];

const ANNEE_MIN = 1870;
const ANNEE_MAX = 2100;
const MOT = /[\p{L}\p{N}][\p{L}\p{N}\p{M}\p{Cf}]*/gu;
const SANS_ESPACES = /[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}\p{Script=Thai}]/u;

function simplifier(texte) {
  return texte.normalize('NFKD').toLowerCase().replace(/[\p{M}\p{Cf}]/gu, '')
    .replace(/[œæßøłđðþı]/g, (lettre) => LETTRES[lettre]).replace(/[^\p{L}\p{N}]/gu, '');
}

/** Les mots d'un texte : tels qu'ils sont écrits (`forme`), et simplifiés pour la recherche (`mot`). */
function decouper(texte) {
  return (texte.normalize('NFC').match(MOT) ?? []).map((forme) => ({ forme, mot: simplifier(forme) }))
    .filter(({ mot }) => mot !== '');
}

/** Les mots d'un texte, sans accents, ligatures, casse ni ponctuation : « L’Œuvre » → l, oeuvre. */
export function motsDe(texte) {
  return decouper(texte).map(({ mot }) => mot);
}

/**
 * Ce qui sépare le mot `a`, en entier, de chaque début du mot `b` : l'indice j de la ligne rendue vaut pour les j
 * premières lettres de `b`. Une lettre en trop, oubliée ou changée, ou deux voisines inversées, comptent chacune
 * pour 1 (Damerau, 1964).
 */
function ecartsAuxDebuts(a, b) {
  let avant = [];
  let ligne = Array.from({ length: b.length + 1 }, (_, j) => j);
  for (let i = 1; i <= a.length; i += 1) {
    const suivante = [i];
    for (let j = 1; j <= b.length; j += 1) {
      let ecart = Math.min(ligne[j] + 1, suivante[j - 1] + 1, ligne[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
      if (i > 1 && j > 1 && a[i - 1] === b[j - 2] && a[i - 2] === b[j - 1]) {
        ecart = Math.min(ecart, avant[j - 2] + 1);
      }
      suivante.push(ecart);
    }
    avant = ligne;
    ligne = suivante;
  }
  return ligne;
}

/** La distance entre deux mots, en fautes de frappe. */
export function distance(a, b) {
  return ecartsAuxDebuts(a, b)[b.length];
}

/** Prépare la recherche dans une liste d'œuvres : le vocabulaire de leurs noms, celui de leurs résumés, leurs années. */
export function indexer(oeuvres) {
  const noms = new Map();
  const resumes = new Map();
  const ajouter = (vocabulaire, mot, forme, id) => {
    if (!vocabulaire.has(mot)) {
      vocabulaire.set(mot, { forme, ids: new Set() });
    }
    vocabulaire.get(mot).ids.add(id);
  };
  const ajouterUnNom = (nom, id) => {
    for (const { forme, mot } of decouper(nom)) {
      ajouter(noms, mot, forme, id);
      const nombre = EN_LETTRES.indexOf(mot);
      if (nombre !== -1) {
        ajouter(noms, String(nombre), forme, id);
      } else if (/^[0-9]{1,2}$/.test(mot) && EN_LETTRES[Number(mot)] !== undefined) {
        ajouter(noms, EN_LETTRES[Number(mot)], forme, id);
      }
    }
    // Les mêmes, collés : « joonho » pour « Joon-ho », « oldboy » pour « Old Boy ».
    for (const morceau of [...nom.split(/\s+/u), nom]) {
      if (decouper(morceau).length > 1) {
        ajouter(noms, simplifier(morceau), morceau, id);
      }
    }
  };
  for (const o of oeuvres) {
    for (const nom of [o.titre, o.titreOriginal, o.transcription, ...o.auteurs, o.type === 'serie' ? 'série' : 'film']) {
      ajouterUnNom(nom, o.id);
    }
    for (const nom of [...o.pays, ...o.genres]) {
      for (const dit of [nom, ...(AUTREMENT_DIT[nom] ?? [])]) {
        ajouterUnNom(dit, o.id);
      }
    }
    for (const { forme, mot } of decouper(o.resume)) {
      if (mot.length >= 4) {
        ajouter(resumes, mot, forme, o.id);
      }
    }
  }
  return { noms, resumes, annees: oeuvres.map((o) => ({ id: o.id, de: o.annee, a: o.anneeFin ?? o.annee })) };
}

function reunir(entrees) {
  return new Set(entrees.flatMap(({ ids }) => [...ids]));
}

function entreLesAnnees(index, de, a) {
  return new Set(index.annees.filter((o) => o.de <= a && o.a >= de).map((o) => o.id));
}

/** Le mot dans un vocabulaire : entier d'abord (au besoin sans la marque du pluriel), à défaut comme début de mot. */
function motsJustes(vocabulaire, mot, enCours) {
  const singulier = mot.length > 3 && /[sx]$/.test(mot) ? mot.slice(0, -1) : mot;
  for (const entier of [mot, singulier]) {
    if (vocabulaire.has(entier)) {
      return [vocabulaire.get(entier)];
    }
  }
  if (SANS_ESPACES.test(mot)) {
    return [...vocabulaire].filter(([candidat]) => candidat.includes(mot)).map(([, entree]) => entree);
  }
  // Un mot très court n'est un début de mot que si on le tape encore : c'est le dernier.
  return mot.length < 3 && !enCours ? []
    : [...vocabulaire].filter(([candidat]) => candidat.startsWith(singulier)).map(([, entree]) => entree);
}

/**
 * Les mots les plus proches d'un mot que rien ne connaît : à une faute près de cinq à sept lettres, à deux fautes près
 * au-delà ; plus court, tout se ressemble. Un mot entier l'emporte sur un début de mot, pris à une faute près quand on
 * a déjà tapé six lettres.
 */
function motsProches(vocabulaire, mot) {
  if (mot.length < 5 || /[0-9]/.test(mot)) {
    return [];
  }
  const permis = mot.length < 8 ? 1 : 2;
  let mieux = Infinity;
  let choisis = [];
  for (const [candidat, entree] of vocabulaire) {
    if (candidat.length < 4 || candidat.length < mot.length - permis) {
      continue;
    }
    const ecarts = ecartsAuxDebuts(mot, candidat);
    const entier = ecarts[candidat.length];
    const debut = Math.min(...ecarts);
    let rang = Infinity;
    if (entier <= permis) {
      rang = entier;
    } else if (mot.length >= 6 && debut <= 1) {
      rang = permis + 1;
    }
    if (rang < mieux) {
      mieux = rang;
      choisis = [];
    }
    if (rang === mieux && rang !== Infinity) {
      choisis.push(entree);
    }
  }
  return choisis;
}

/** « années 50 », « années 1950 » : la décennie qui commence au rang `i` des mots, ou null. */
function decennie(mots, i) {
  if (!['annee', 'annees'].includes(mots[i].mot) || !/^(?:1[89]|20)?[0-9]0$/.test(mots[i + 1]?.mot ?? '')) {
    return null;
  }
  const n = Number(mots[i + 1].mot);
  if (n >= 100) {
    return n;
  }
  return n < 30 ? 2000 + n : 1900 + n;
}

function comprendre(index, { forme, mot }, enCours) {
  const annee = /^[0-9]{4}$/.test(mot) ? Number(mot) : 0;
  if (annee >= ANNEE_MIN && annee <= ANNEE_MAX) {
    const ids = new Set([...entreLesAnnees(index, annee, annee), ...(index.noms.get(mot)?.ids ?? [])]);
    return { mot: forme, sens: ids.size === 0 ? 'absent' : 'juste', compris: [], ids };
  }
  const justes = motsJustes(index.noms, mot, enCours);
  if (justes.length > 0) {
    return { mot: forme, sens: 'juste', compris: [], ids: reunir(justes) };
  }
  const duResume = mot.length < 4 ? [] : motsJustes(index.resumes, mot, enCours);
  if (duResume.length > 0) {
    return { mot: forme, sens: 'resume', compris: [], ids: reunir(duResume) };
  }
  const proches = motsProches(index.noms, mot);
  return { mot: forme, sens: proches.length === 0 ? 'absent' : 'proche', compris: [...new Set(proches.map((p) => p.forme))],
    ids: reunir(proches) };
}

/**
 * Cherche dans un index. Rend `trouves`, l'ensemble des identifiants des œuvres qui ont tous les mots, ou null si la
 * recherche est vide (rien à filtrer) ; et `mots`, le sens donné à chaque mot, que direLaRecherche met en phrases.
 */
export function chercher(index, requete) {
  if (typeof requete !== 'string') {
    throw new TypeError('Un texte est attendu.');
  }
  const tapes = decouper(Array.from(requete.slice(0, 2 * LONGUEUR_DE_RECHERCHE)).slice(0, LONGUEUR_DE_RECHERCHE).join(''));
  if (tapes.length === 0) {
    return { trouves: null, mots: [] };
  }
  const pleins = tapes.filter(({ mot }) => !MOTS_VIDES.has(mot));
  const utiles = pleins.length === 0 ? tapes : pleins;
  let compris = [];
  for (let i = 0; i < utiles.length; i += 1) {
    const de = decennie(utiles, i);
    if (de === null) {
      compris.push(comprendre(index, utiles[i], utiles[i] === tapes[tapes.length - 1]));
    } else {
      compris.push({ mot: `${utiles[i].forme} ${utiles[i + 1].forme}`, sens: 'annees', compris: [de, de + 9],
        ids: entreLesAnnees(index, de, de + 9) });
      i += 1;
    }
  }
  // Un mot introuvable, et des mots banals trouvés seulement dans des résumés : l'œuvre cherchée n'est pas au catalogue.
  if (compris.some(({ sens }) => sens === 'absent') && !compris.some(({ sens }) => ['juste', 'proche', 'annees'].includes(sens))) {
    compris = compris.map((m) => ({ ...m, sens: 'absent' }));
  }
  const connus = compris.filter(({ sens }) => sens !== 'absent');
  const trouves = new Set(connus.length === 0 ? []
    : [...connus[0].ids].filter((id) => connus.every(({ ids }) => ids.has(id))));
  // Tous les mots collés, si c'est ainsi que le nom s'écrit : « flea bag » trouve « Fleabag ».
  const colle = tapes.map(({ mot }) => mot).join('');
  if (tapes.length > 1 && colle.length >= 5) {
    const colles = [...reunir([...index.noms].filter(([candidat]) => candidat.startsWith(colle)).map(([, e]) => e))];
    if (colles.length > 0) {
      colles.forEach((id) => trouves.add(id));
      compris = connus;
    }
  }
  return { trouves, mots: compris.map(({ mot, sens, compris: formes }) => ({ mot, sens, compris: formes })) };
}

function guillemets(texte) {
  return `« ${texte} »`;
}

/** Ce qu'il faut dire d'une recherche : les mots corrigés, ceux qu'aucune œuvre n'a ; '' quand tout va de soi. */
export function direLaRecherche({ trouves, mots }) {
  const phrases = [];
  for (const { mot, sens, compris } of mots) {
    if (sens === 'proche') {
      phrases.push(`${guillemets(mot)} : compris ${compris.slice(0, 3).map(guillemets).join(' ou ')}.`);
    } else if (sens === 'annees') {
      phrases.push(`${guillemets(mot)} : de ${compris[0]} à ${compris[1]}.`);
    } else if (sens === 'resume') {
      phrases.push(`${guillemets(mot)} : trouvé dans le résumé.`);
    }
  }
  const absents = mots.filter(({ sens }) => sens === 'absent').map(({ mot }) => guillemets(mot));
  if (absents.length > 0) {
    const dernier = absents.pop();
    phrases.push(`Rien au catalogue pour ${absents.length === 0 ? dernier : `${absents.join(', ')} ni ${dernier}`}.`);
  }
  if (trouves?.size === 0 && mots.filter(({ sens }) => sens !== 'absent').length > 1) {
    phrases.push('Aucune œuvre n’a tous ces mots à la fois.');
  }
  return phrases.join(' ');
}
