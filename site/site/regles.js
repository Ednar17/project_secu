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

/**
 * Les deux points d'une critique, facultatifs : en une ligne, ce qui marche et ce qui coince. La fiche les met face à
 * face. `cle` est le nom du champ, ici comme dans le corps du langage.
 */
export const POINTS = Object.freeze([
  Object.freeze({ cle: 'pour', nom: 'Le pour' }),
  Object.freeze({ cle: 'contre', nom: 'Le contre' }),
]);

/** Un point : au moins 8 caractères visibles (« Trop long » : une raison, pas un mot), au plus 140 caractères. */
export const POINT_MIN = 8;
export const POINT_MAX = 140;

/** Le plus de saisons qu'une série puisse avoir, comme le type `Int<0..100>` du langage (0 : un film). */
export const SAISONS_MAX = 100;

/** Vrai pour un entier de l'échelle (un nombre, jamais un texte). */
export function estNote(n) {
  return Number.isInteger(n) && n >= NOTE_MIN && n <= NOTE_MAX;
}

/** Nombre de caractères d'un texte, compté en points de code Unicode (comme le langage du projet les compte). */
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
 * Contrôle un point (le pour ou le contre) : la règle des caractères de controlerTexte, sur une seule ligne (chaque
 * suite d'espaces ou de sauts de ligne devient une espace). Rend { valeur, faute } : absent, vide ou blanc, un point
 * vaut null, et ce n'est pas une faute.
 */
export function controlerPoint(brut) {
  if (brut === undefined || brut === null) {
    return { valeur: null, faute: null };
  }
  if (typeof brut !== 'string') {
    return { valeur: null, faute: 'une ligne de texte, ou rien.' };
  }
  const controle = controlerTexte(brut);
  if (controle.valeur === null || controle.faute !== null) {
    return { valeur: null, faute: controle.faute };
  }
  const ligne = controle.valeur.replace(/[\s\u2800]+/gu, ' ').trim();
  if (ligne === '') {
    return { valeur: null, faute: null };
  }
  if (controle.visibles < POINT_MIN) {
    return { valeur: null, faute: `une raison plutôt qu’un mot, ${POINT_MIN} caractères visibles au moins `
      + `(ici : ${controle.visibles}).` };
  }
  if (longueur(ligne) > POINT_MAX) {
    return { valeur: null, faute: `une ligne, ${POINT_MAX} caractères au plus (ici : ${longueur(ligne)}).` };
  }
  return { valeur: ligne, faute: null };
}

/**
 * La faute d'une critique qui dit mal jusqu'où son auteur a vu l'œuvre, ou null. `saisons` : le nombre de saisons de
 * l'œuvre, 0 pour un film. La critique d'une série dit la dernière saison vue ; celle d'un film n'en dit aucune (null).
 * Un serveur la refait avec le nombre de saisons de sa base : rien dans le corps reçu ne le prouve.
 */
export function fauteDeSaison(saison, saisons) {
  if (saisons === 0) {
    return saison === null ? null : 'Un film n’a pas de saison.';
  }
  return Number.isInteger(saison) && saison >= 1 && saison <= saisons ? null
    : `La dernière saison vue : un entier de 1 à ${saisons}.`;
}

/**
 * Contrôle une critique saisie et rend sa forme gardée. `saisons` : le nombre de saisons de l'œuvre, 0 pour un film.
 * Entrée : { saison, note, criteres: { scenario, interpretation, imageSon, rythme }, pour, contre, texte, divulgache }
 *   - saison : la dernière saison vue d'une série (fauteDeSaison), null ou absente pour un film ;
 *   - note : entier de 1 à 10, obligatoire ;
 *   - chaque critère : entier de 1 à 10, ou null (ou absent) pour « pas d'avis » ;
 *   - pour, contre : une ligne chacun (controlerPoint), ou null (ou absent, ou vide) ;
 *   - texte : la règle des caractères (controlerTexte), au moins LONGUEUR_MIN caractères visibles utiles, au plus
 *     LONGUEUR_MAX caractères ;
 *   - divulgache : un booléen, obligatoire.
 * Sortie : { ok: true, valeur } ou { ok: false, erreurs: [{ champ, message }] } (toutes les fautes, dans l'ordre).
 */
export function validerCritique(saisie, saisons = 0) {
  if (saisie === null || typeof saisie !== 'object' || Array.isArray(saisie)) {
    return { ok: false, erreurs: [{ champ: 'critique', message: 'Aucune critique reçue.' }] };
  }
  const erreurs = [];
  const { note, texte, divulgache } = saisie;
  const criteres = saisie.criteres === undefined ? {} : saisie.criteres;

  const saison = saisie.saison ?? null;
  const fauteDeLaSaison = fauteDeSaison(saison, saisons);
  if (fauteDeLaSaison !== null) {
    erreurs.push({ champ: 'saison', message: fauteDeLaSaison });
  }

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

  const pointsGardes = {};
  for (const { cle, nom } of POINTS) {
    const { valeur, faute } = controlerPoint(saisie[cle]);
    pointsGardes[cle] = valeur;
    if (faute !== null) {
      erreurs.push({ champ: cle, message: `${nom} : ${faute}` });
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
  return { ok: true, valeur: { saison, note, criteres: criteresGardes, ...pointsGardes, texte: texteGarde, divulgache } };
}

// ---------------------------------------------------------------------------------------------------------------
// Le corps de la route POST /critiques de backend/critiques.lg, contrôlé comme le serveur devra le faire.

/** Les clés exactes du corps de la route POST /critiques, dans l'ordre de la route (backend/critiques.lg). */
export const CLES_DU_CORPS = Object.freeze([
  'oeuvre', 'saison', 'note', 'scenario', 'interpretation', 'image_son', 'rythme', 'pour', 'contre', 'texte', 'divulgache',
]);

/** Le nom d'un critère dans le corps du langage, qui écrit `image_son`. */
export function cleDuLangage(cle) {
  return cle === 'imageSon' ? 'image_son' : cle;
}

/** Une référence de la base : un uuid sous sa forme canonique, en minuscules. */
const REFERENCE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/**
 * Contrôle un corps de la route POST /critiques tel que le serveur le reçoit, après JSON.parse :
 * { oeuvre, saison, note, scenario, interpretation, image_son, rythme, pour, contre, texte, divulgache }, ces clés
 * exactement.
 *   - oeuvre : une référence (uuid en minuscules) ;
 *   - saison : entier de 0 à SAISONS_MAX, 0 pour un film ; que l'œuvre soit une série, et qu'elle ait autant de saisons,
 *     se vérifie dans la base (fauteDeSaison) ;
 *   - note : entier de 1 à 10 ; le 0 « pas d'avis » n'y est jamais permis ;
 *   - chaque critère : entier de 0 à 10, 0 pour « pas d'avis » (le langage n'a pas de champ facultatif) ;
 *   - pour et contre : un texte, vide pour « rien à dire » (même raison), jamais null ;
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
  const saisonJuste = Number.isInteger(corps.saison) && corps.saison >= 0 && corps.saison <= SAISONS_MAX;
  if (!saisonJuste) {
    erreurs.push({ champ: 'saison', message: `La saison : un entier de 0 (un film) à ${SAISONS_MAX}.` });
  }
  const saison = saisonJuste && corps.saison !== 0 ? corps.saison : null;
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
  const points = {};
  for (const { cle, nom } of POINTS) {
    if (typeof corps[cle] === 'string') {
      points[cle] = corps[cle];
    } else {
      erreurs.push({ champ: cle, message: `${nom} : un texte, vide s’il n’y a rien à dire.` });
    }
  }
  const page = validerCritique({
    saison, note: corps.note === 0 ? NOTE_MIN : corps.note, criteres, ...points, texte: corps.texte,
    divulgache: corps.divulgache,
  }, saison === null ? 0 : SAISONS_MAX);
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
  const garde = { oeuvre: corps.oeuvre, saison: valeur.saison ?? 0, note: valeur.note };
  for (const { cle } of CRITERES) {
    garde[cleDuLangage(cle)] = valeur.criteres[cle] === null ? 0 : valeur.criteres[cle];
  }
  for (const { cle } of POINTS) {
    garde[cle] = valeur[cle] ?? '';
  }
  garde.texte = valeur.texte;
  garde.divulgache = valeur.divulgache;
  return { ok: true, corps: garde };
}
