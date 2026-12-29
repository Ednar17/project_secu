// De quoi vérifier sans node:assert : les mêmes essais tournent sous Node et dans un vrai navigateur.

function montrer(valeur) {
  try {
    return typeof valeur === 'string' ? JSON.stringify(valeur) : JSON.stringify(valeur) ?? String(valeur);
  } catch {
    return String(valeur);
  }
}

function pareil(a, b) {
  if (Object.is(a, b)) {
    return true;
  }
  if (typeof a !== 'object' || typeof b !== 'object' || a === null || b === null || Array.isArray(a) !== Array.isArray(b)
    || typeof a.nodeName === 'string') {
    return false;
  }
  const cles = Object.keys(a);
  return cles.length === Object.keys(b).length && cles.every((c) => Object.hasOwn(b, c) && pareil(a[c], b[c]));
}

/** Les deux valeurs sont les mêmes : la même chose, ou des tableaux et objets de même contenu. */
export function egal(obtenu, attendu, quoi = 'valeur') {
  if (!pareil(obtenu, attendu)) {
    throw new Error(`${quoi} : obtenu ${montrer(obtenu)}, attendu ${montrer(attendu)}`);
  }
}

/** Des nombres, ou des listes de nombres, égaux à une tolérance près. NaN n'est proche de rien. */
export function proche(obtenu, attendu, tolerance, quoi = 'valeur') {
  if (Array.isArray(attendu)) {
    egal([Array.isArray(obtenu), obtenu?.length], [true, attendu.length], `${quoi} (forme)`);
    attendu.forEach((v, rang) => proche(obtenu[rang], v, tolerance, `${quoi}[${rang}]`));
  } else if (!(Math.abs(obtenu - attendu) <= tolerance)) {
    throw new Error(`${quoi} : obtenu ${obtenu}, attendu ${attendu}, écart permis ${tolerance}`);
  }
}

export function vrai(condition, quoi = 'condition') {
  if (!condition) {
    throw new Error(`${quoi} : faux`);
  }
}

/** Joue l'action et rend ce qu'elle a écrit en avertissement dans la console, sans l'y laisser. */
export function avertissements(action) {
  const avant = console.warn;
  const dits = [];
  console.warn = (...args) => dits.push(args.join(' '));
  try {
    action();
  } finally {
    console.warn = avant;
  }
  return dits;
}

/** Pour creerGabarits() : une valeur refusée arrête tout, avec son erreur. */
export { arreter as toutArreter } from '../../noyau/noyau.js';

/** L'action doit lever une erreur dont le message correspond au motif ; rend l'erreur. */
export function leve(action, motif, quoi = 'action') {
  let erreur = null;
  try {
    action();
  } catch (e) {
    erreur = e;
  }
  if (erreur === null) {
    throw new Error(`${quoi} : aucune erreur, attendu ${motif}`);
  }
  if (!motif.test(erreur.message)) {
    throw new Error(`${quoi} : « ${erreur.message} » ne correspond pas à ${motif}`);
  }
  return erreur;
}
