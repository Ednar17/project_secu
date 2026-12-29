// Les règles d'une critique : un module pur, sans DOM, sans importation ni dépendance, sans horloge ni hasard.
// La page le charge (par notes.js et source.js), les essais aussi (`node --test`), et un serveur pourra l'importer
// tel quel pour refaire, côté serveur, exactement les mêmes contrôles.

/** L'échelle : des entiers de 1 à 10. */
export const NOTE_MIN = 1;
export const NOTE_MAX = 10;

/**
 * Une critique argumentée : au moins 200 caractères visibles utiles (voir longueurUtile), au plus 5 000 caractères
 * comptés en points de code, comme le type `Text<200..5000>` du langage.
 */
export const LONGUEUR_MIN = 200;
export const LONGUEUR_MAX = 5000;

/**
 * Le plus gros texte brut examiné, en octets UTF-8, avant toute normalisation : au-delà, il est refusé sans être
 * lu. Un texte gardé de 5 000 caractères pèse au plus 20 000 octets ; la marge couvre les formes décomposées.
 */
export const OCTETS_MAX_TEXTE = 32 * 1024;

/**
 * Le plus de signes combinés (accents, points voyelles, sélecteurs de variante) qu'un même caractère peut porter.
 * Quatre suffisent aux écritures courantes (le birman en pose jusqu'à quatre sur une consonne, l'hébreu ponctué
 * trois ou quatre) ; au-delà, c'est un texte « zalgo » qui déborde sur ses voisins.
 */
export const MARQUES_MAX = 4;

/** Les quatre critères, tous facultatifs ; `cle` est le nom du champ dans une critique. */
export const CRITERES = Object.freeze([
  Object.freeze({ cle: 'scenario', nom: 'Scénario' }),
  Object.freeze({ cle: 'interpretation', nom: 'Interprétation' }),
  Object.freeze({ cle: 'imageSon', nom: 'Image et son' }),
  Object.freeze({ cle: 'rythme', nom: 'Rythme' }),
]);
const CLES_DES_CRITERES = new Set(CRITERES.map((c) => c.cle));

/** Vrai pour un entier de l'échelle (un nombre, jamais un texte). */
export function estNote(n) {
  return Number.isInteger(n) && n >= NOTE_MIN && n <= NOTE_MAX;
}

/** Nombre de caractères d'un texte, compté en points de code Unicode (comme le backend les compte). */
export function longueur(texte) {
  let n = 0;
  for (const _ of texte) {
    n += 1;
  }
  return n;
}

/** Taille d'un texte en octets UTF-8, sans rien allouer (une moitié de paire isolée compte comme U+FFFD). */
export function octetsUtf8(texte) {
  let n = 0;
  for (let i = 0; i < texte.length; i += 1) {
    const u = texte.charCodeAt(i);
    if (u < 0x80) {
      n += 1;
    } else if (u < 0x800) {
      n += 2;
    } else if (u >= 0xD800 && u <= 0xDBFF && i + 1 < texte.length
      && texte.charCodeAt(i + 1) >= 0xDC00 && texte.charCodeAt(i + 1) <= 0xDFFF) {
      n += 4;
      i += 1;
    } else {
      n += 3;
    }
  }
  return n;
}

// ---------------------------------------------------------------------------------------------------------------
// La règle des caractères, la même pour tout texte venu d'un auteur (une critique aujourd'hui ; un titre ou un
// pseudonyme demain). Elle est décrite en clair dans MODELE.md. Les classes Unicode viennent du moteur JavaScript.

// Retirés de la forme gardée, sans refus : ils sont invisibles, n'ont aucun sens dans une critique et arrivent
// souvent par copier-coller (trait d'union conditionnel U+00AD, espace sans chasse U+200B, gluon de mots U+2060,
// U+FEFF).
const RETIRES = /[\u00AD\u200B\u2060\uFEFF]/gu;

// Les seuls invisibles permis, un à la fois : antiliant et liant (U+200C, U+200D : persan, écritures indiennes,
// émojis composés) et marques de direction (U+200E, U+200F, U+061C : textes de droite à gauche).
const INVISIBLE_PERMIS = /[\u200C-\u200F\u061C]/u;

// Refusés : caractères de contrôle (sauf tabulation et saut de ligne), séparateurs U+2028 et U+2029, moitiés de
// paire isolées, non-caractères, tout caractère de format (\p{Cf} : commandes de direction U+202A à U+202E et
// U+2066 à U+2069, caractères étiquettes U+E0001 et U+E0020 à U+E007F…) hors des invisibles permis, et tout autre
// caractère « ignorable par défaut » (remplissages hangûl, U+034F, plages réservées U+E0000 à U+E0FFF…) qui n'est
// pas un sélecteur de variante.
const REFUSE = new RegExp([
  '[\\u0000-\\u0008\\u000B-\\u001F\\u007F-\\u009F\\u2028\\u2029\\uD800-\\uDFFF]',
  '\\p{Noncharacter_Code_Point}',
  '(?![\\u200C-\\u200F\\u061C])\\p{Cf}',
  '(?!\\p{Variation_Selector})(?![\\u200C-\\u200F\\u061C])\\p{Default_Ignorable_Code_Point}',
].join('|'), 'u');

const ESPACE = /[\s\u2800]/u;
const MARQUE = /\p{M}/u;
const MARQUE_ESPACEE = /\p{Mc}/u;
const SELECTEUR = /\p{Variation_Selector}/u;
const EMOJI = /\p{Emoji}/u;
const IDEOGRAMME = /\p{Ideographic}/u;
const MONGOL = /\p{Script=Mongolian}/u;

// Une ligne qui ne montre rien : des espaces, des invisibles permis, des signes non espacés sans lettre.
const LIGNE_SANS_RIEN = /^[\s\u2800\u200C-\u200F\u061C\p{Mn}\p{Me}]*$/u;

function pointDeCode(c) {
  return `U+${c.codePointAt(0).toString(16).toUpperCase().padStart(4, '0')}`;
}

/** Un sélecteur de variante ne précise que certains caractères : émojis, idéogrammes, lettres mongoles. */
function selecteurConvient(selecteur, base) {
  const cp = selecteur.codePointAt(0);
  if (cp === 0xFE0E || cp === 0xFE0F) {
    return EMOJI.test(base);
  }
  if ((cp >= 0xFE00 && cp <= 0xFE0D) || (cp >= 0xE0100 && cp <= 0xE01EF)) {
    return IDEOGRAMME.test(base);
  }
  return MONGOL.test(base);
}

/**
 * Parcourt un texte point de code par point de code. Rend { visibles, faute } : le nombre de caractères visibles
 * utiles et la première faute (un message), ou null.
 *   - Comptent : chaque caractère qui se voit (lettre, chiffre, ponctuation, symbole, émoji, signe espacé), et
 *     une fois chaque suite d'espaces placée entre deux d'entre eux.
 *   - Ne comptent pas : les signes combinés non espacés (ils se posent sur le caractère d'avant), les invisibles.
 *   - Fautes : un caractère refusé ; plus de MARQUES_MAX signes sur un même caractère ; deux invisibles permis de
 *     suite ; un sélecteur de variante qui ne suit pas directement le caractère qu'il précise.
 */
function parcourir(texte) {
  let visibles = 0;
  let espaceEnAttente = false;
  let marques = 0;
  let invisibles = 0;
  let base = null;
  let rang = 0;
  let faute = null;
  const fauter = (message) => {
    if (faute === null) {
      faute = message;
    }
  };
  const compter = () => {
    if (espaceEnAttente) {
      visibles += 1;
    }
    visibles += 1;
    espaceEnAttente = false;
  };
  for (const c of texte) {
    rang += 1;
    const ou = `vers le caractère ${rang}`;
    if (REFUSE.test(c)) {
      fauter(`Le texte contient un caractère invisible ou de commande refusé (${pointDeCode(c)}), ${ou}.`);
      base = null;
    } else if (ESPACE.test(c)) {
      espaceEnAttente = visibles > 0;
      marques = 0;
      invisibles = 0;
      base = null;
    } else if (MARQUE.test(c)) {
      marques += 1;
      if (marques > MARQUES_MAX) {
        fauter(`Trop de signes combinés sur un même caractère (plus de ${MARQUES_MAX}), ${ou}.`);
      }
      if (SELECTEUR.test(c) && (base === null || !selecteurConvient(c, base))) {
        fauter(`Un sélecteur de variante (${pointDeCode(c)}) ne suit pas le caractère qu’il précise, ${ou}.`);
      }
      if (MARQUE_ESPACEE.test(c)) {
        compter();
      }
      base = null;
    } else if (INVISIBLE_PERMIS.test(c)) {
      invisibles += 1;
      if (invisibles > 1) {
        fauter(`Deux caractères invisibles se suivent (${pointDeCode(c)}), ${ou}.`);
      }
      base = null;
    } else {
      compter();
      marques = 0;
      invisibles = 0;
      base = c;
    }
  }
  return { visibles, faute };
}

/**
 * Caractères visibles utiles d'un texte : ce qui se voit, chaque suite d'espaces (sauts de ligne compris) comptant
 * pour un seul caractère entre deux mots. Les signes combinés non espacés et les invisibles ne comptent pas. Pour
 * un texte ordinaire, c'est sa longueur une fois les espaces répétés réduits à un seul.
 */
export function longueurUtile(texte) {
  return parcourir(texte).visibles;
}

/**
 * Forme gardée d'un texte : fins de ligne en `\n` ; retrait des invisibles sans usage (RETIRES) ; composition
 * Unicode NFC (un « é » tapé de deux façons compte pareil) ; une ligne qui ne montre rien est vidée, et deux lignes
 * vides de suite au plus deviennent une seule ; espaces retirés au début et à la fin.
 */
export function normaliserTexte(texte) {
  return texte
    .replace(/\r\n?/g, '\n')
    .replace(RETIRES, '')
    .normalize('NFC')
    .split('\n')
    .map((ligne) => (LIGNE_SANS_RIEN.test(ligne) ? '' : ligne))
    .join('\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();
}

/**
 * Contrôle un texte venu d'un auteur, sans juger sa longueur (l'appelant a ses bornes et ses messages).
 * Rend { valeur, visibles, longueur, faute } :
 *   - valeur : la forme gardée (normaliserTexte), ou null pour un texte absent ou plus gros que OCTETS_MAX_TEXTE,
 *     refusé alors avant toute normalisation ;
 *   - visibles : les caractères visibles utiles (longueurUtile) ; longueur : en points de code (longueur) ;
 *   - faute : null, ou le message de la première faute (caractère refusé, signes empilés, invisibles en suite,
 *     sélecteur de variante mal placé). Le caractère fautif est désigné par son point de code, jamais recopié.
 */
export function controlerTexte(brut) {
  if (typeof brut !== 'string') {
    return { valeur: null, visibles: 0, longueur: 0, faute: 'Le texte est obligatoire.' };
  }
  // Chaque unité UTF-16 pèse au moins un octet : la première comparaison écarte un texte énorme sans le parcourir.
  if (brut.length > OCTETS_MAX_TEXTE || octetsUtf8(brut) > OCTETS_MAX_TEXTE) {
    return {
      valeur: null, visibles: 0, longueur: 0,
      faute: `Le texte reçu est trop volumineux (plus de ${OCTETS_MAX_TEXTE / 1024} Kio).`,
    };
  }
  const valeur = normaliserTexte(brut);
  const { visibles, faute } = parcourir(valeur);
  return { valeur, visibles, longueur: longueur(valeur), faute };
}

/**
 * Contrôle une critique saisie et rend sa forme gardée.
 * Entrée : { note, criteres: { scenario, interpretation, imageSon, rythme }, texte, divulgache }
 *   - note : entier de 1 à 10, obligatoire ;
 *   - chaque critère : entier de 1 à 10, ou null (ou absent) pour « pas d'avis » ;
 *   - texte : la règle des caractères (controlerTexte), au moins LONGUEUR_MIN caractères visibles utiles, au plus
 *     LONGUEUR_MAX caractères ;
 *   - divulgache : un booléen, obligatoire.
 * Sortie : { ok: true, valeur } ou { ok: false, erreurs: [{ champ, message }] } (toutes les fautes, dans l'ordre).
 */
export function validerCritique(saisie) {
  if (saisie === null || typeof saisie !== 'object' || Array.isArray(saisie)) {
    return { ok: false, erreurs: [{ champ: 'critique', message: 'Aucune critique reçue.' }] };
  }
  const erreurs = [];
  const { note, texte, divulgache } = saisie;
  const criteres = saisie.criteres === undefined ? {} : saisie.criteres;

  if (!estNote(note)) {
    erreurs.push({ champ: 'note', message: `La note globale doit être un entier de ${NOTE_MIN} à ${NOTE_MAX}.` });
  }

  const criteresGardes = {};
  if (criteres === null || typeof criteres !== 'object' || Array.isArray(criteres)) {
    erreurs.push({ champ: 'criteres', message: 'Les critères doivent être donnés un par un.' });
  } else {
    for (const cle of Object.keys(criteres)) {
      if (!CLES_DES_CRITERES.has(cle)) {
        erreurs.push({ champ: 'criteres', message: 'Un critère inconnu a été reçu.' });
        break;
      }
    }
    for (const { cle, nom } of CRITERES) {
      const v = criteres[cle];
      if (v === undefined || v === null) {
        criteresGardes[cle] = null;
      } else if (estNote(v)) {
        criteresGardes[cle] = v;
      } else {
        erreurs.push({ champ: cle, message: `${nom} : un entier de ${NOTE_MIN} à ${NOTE_MAX}, ou « pas d’avis ».` });
      }
    }
  }

  let texteGarde = '';
  const controle = controlerTexte(texte);
  if (typeof texte !== 'string') {
    erreurs.push({ champ: 'texte', message: 'Le texte de la critique est obligatoire.' });
  } else if (controle.valeur === null) {
    erreurs.push({ champ: 'texte', message: `${controle.faute} Une critique compte au plus `
      + `${LONGUEUR_MAX.toLocaleString('fr-FR')} caractères.` });
  } else {
    texteGarde = controle.valeur;
    if (controle.faute !== null) {
      erreurs.push({ champ: 'texte', message: controle.faute });
    }
    if (controle.visibles < LONGUEUR_MIN) {
      erreurs.push({
        champ: 'texte',
        message: `Une critique argumentée compte au moins ${LONGUEUR_MIN} caractères visibles `
          + `(ici : ${controle.visibles}).`,
      });
    }
    if (controle.longueur > LONGUEUR_MAX) {
      erreurs.push({
        champ: 'texte',
        message: `Une critique compte au plus ${LONGUEUR_MAX.toLocaleString('fr-FR')} caractères.`,
      });
    }
  }

  if (typeof divulgache !== 'boolean') {
    erreurs.push({ champ: 'divulgache', message: 'Dites si la critique révèle des éléments de l’intrigue.' });
  }

  if (erreurs.length > 0) {
    return { ok: false, erreurs };
  }
  return { ok: true, valeur: { note, criteres: criteresGardes, texte: texteGarde, divulgache } };
}

// ---------------------------------------------------------------------------------------------------------------
// Le corps de la route POST /critiques de backend/critiques.lg, contrôlé comme le serveur devra le faire.

/** Les clés exactes du corps de la route POST /critiques, dans l'ordre de la route (backend/critiques.lg). */
export const CLES_DU_CORPS = Object.freeze([
  'oeuvre', 'note', 'scenario', 'interpretation', 'image_son', 'rythme', 'texte', 'divulgache',
]);

/** Le nom d'un critère dans le corps du langage, qui écrit `image_son`. */
export function cleDuLangage(cle) {
  return cle === 'imageSon' ? 'image_son' : cle;
}

/** Une référence de la base : un uuid sous sa forme canonique, en minuscules. */
const REFERENCE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/**
 * Contrôle un corps de la route POST /critiques tel que le serveur le reçoit, après JSON.parse :
 * { oeuvre, note, scenario, interpretation, image_son, rythme, texte, divulgache }, ces clés exactement.
 *   - oeuvre : une référence (uuid en minuscules) ;
 *   - note : entier de 1 à 10 ; le 0 « pas d'avis » n'y est jamais permis ;
 *   - chaque critère : entier de 0 à 10, 0 pour « pas d'avis » (le langage n'a pas de champ facultatif) ;
 *   - texte et divulgache : exactement les règles de la page (validerCritique, donc controlerTexte).
 * Sortie : { ok: true, corps } (le texte sous sa forme gardée, les clés dans l'ordre de la route) ou
 * { ok: false, erreurs: [{ champ, message }] }, avec les noms de champ du corps.
 * Ce module ne voit pas les octets reçus : borner le corps, refuser une clé en double (JSON.parse garde la
 * dernière sans rien dire) et vérifier l'origine restent au serveur.
 */
export function validerCorpsCritique(corps) {
  const refus = (champ, message) => ({ ok: false, erreurs: [{ champ, message }] });
  if (corps === null || typeof corps !== 'object' || Array.isArray(corps)) {
    return refus('corps', 'Le corps doit être un objet JSON.');
  }
  const prototype = Object.getPrototypeOf(corps);
  const cles = Object.keys(corps);
  if ((prototype !== Object.prototype && prototype !== null) || cles.length !== CLES_DU_CORPS.length
    || !cles.every((cle) => CLES_DU_CORPS.includes(cle))) {
    return refus('corps', `Le corps doit avoir exactement les clés ${CLES_DU_CORPS.join(', ')}.`);
  }

  const erreurs = [];
  if (typeof corps.oeuvre !== 'string' || !REFERENCE.test(corps.oeuvre)) {
    erreurs.push({ champ: 'oeuvre', message: 'L’œuvre doit être une référence (uuid en minuscules).' });
  }
  if (corps.note === 0) {
    erreurs.push({ champ: 'note', message: 'La note globale ne peut pas valoir 0 : « pas d’avis » n’est permis que '
      + 'pour un critère.' });
  }
  // Un critère du corps est un entier de 0 à 10 : 0 devient « pas d'avis », le reste passe par validerCritique.
  const criteres = {};
  for (const { cle } of CRITERES) {
    const v = corps[cleDuLangage(cle)];
    if (!Number.isInteger(v)) {
      erreurs.push({ champ: cleDuLangage(cle), message: `${cleDuLangage(cle)} : un entier de 0 à ${NOTE_MAX}.` });
      criteres[cle] = null;
    } else {
      criteres[cle] = v === 0 ? null : v;
    }
  }
  const page = validerCritique({
    note: corps.note === 0 ? NOTE_MIN : corps.note, criteres, texte: corps.texte, divulgache: corps.divulgache,
  });
  if (!page.ok) {
    for (const e of page.erreurs) {
      erreurs.push({ champ: cleDuLangage(e.champ), message: e.message });
    }
  }
  if (erreurs.length > 0) {
    // Dans l'ordre des clés de la route.
    erreurs.sort((a, b) => CLES_DU_CORPS.indexOf(a.champ) - CLES_DU_CORPS.indexOf(b.champ));
    return { ok: false, erreurs };
  }
  const { valeur } = page;
  const garde = { oeuvre: corps.oeuvre, note: valeur.note };
  for (const { cle } of CRITERES) {
    garde[cleDuLangage(cle)] = valeur.criteres[cle] === null ? 0 : valeur.criteres[cle];
  }
  garde.texte = valeur.texte;
  garde.divulgache = valeur.divulgache;
  return { ok: true, corps: garde };
}
