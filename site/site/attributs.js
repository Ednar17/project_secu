// La liste blanche des attributs que la page pose par el() (dom.js) : un nom hors de la liste lève une erreur, une valeur
// hors de sa règle est réparée ou omise (reparer), jamais posée telle quelle. C'est le noyau qui lit cette table quand la page
// s'affiche ; controlerAttribut() et valeurAPoser() disent la même règle aux essais, sans page. Aucun gestionnaire `on…`,
// aucun `style`, aucune source ; un lien ne mène qu'à une route de la page (#/…), à une notice Wikidata, ou à TVmaze et à la licence
// de ses données, qu'elle demande de citer. Module pur, sans
// DOM, essayé par tests/attributs.test.js et tests/rendu.test.js.

// Une route de la page : « #/ » puis des segments faits de caractères qu'encodeURIComponent laisse ou produit
// (lettres, chiffres, « . _ ~ - » et les « %XX »), sans segment vide.
const ROUTE = /^#\/(?:[A-Za-z0-9._~%-]+(?:\/[A-Za-z0-9._~%-]+)*)?$/;
// La notice d'une œuvre sur Wikidata : exactement cette adresse, suivie d'un identifiant Q sans zéro en tête.
const WIKIDATA = /^https:\/\/www\.wikidata\.org\/wiki\/Q[1-9][0-9]*$/;

// TVmaze : son accueil ou une fiche, par son seul numéro ; et le texte de sa licence. Exactement ces adresses.
const TVMAZE = /^https:\/\/www\.tvmaze\.com\/(?:shows\/[1-9][0-9]{0,7})?$/;
const LICENCE = 'https://creativecommons.org/licenses/by-sa/4.0/deed.fr';

/** Vrai pour un lien que la page peut poser. */
export function lienPermis(href) {
  return typeof href === 'string' && (ROUTE.test(href) || WIKIDATA.test(href) || TVMAZE.test(href) || href === LICENCE);
}

const IDENTIFIANT = /^[A-Za-z][A-Za-z0-9_-]*$/;
const IDENTIFIANTS = /^[A-Za-z][A-Za-z0-9_-]*(?: [A-Za-z][A-Za-z0-9_-]*)*$/;
const NOMBRE = /^-?[0-9]+$/;
// Un texte lisible (étiquette, indication, valeur d'une option) : tout, sauf un caractère de contrôle, un séparateur de
// ligne, une commande de direction (U+202A à U+202E, U+2066 à U+2069) ou une moitié de paire isolée.
const TEXTE = /^[^\p{Cc}\p{Cs}\u2028-\u202E\u2066-\u2069]*$/u;
const HORS_TEXTE = /[\p{Cc}\p{Cs}\u2028-\u202E\u2066-\u2069]/gu;

// Pour chaque attribut permis : la liste fermée de ses valeurs, ou la forme que sa valeur doit avoir.
export const REGLES = Object.freeze({
  'aria-controls': IDENTIFIANTS,
  'aria-describedby': IDENTIFIANTS,
  'aria-disabled': ['true'],
  'aria-expanded': ['false', 'true'],
  'aria-hidden': ['true'],
  'aria-label': TEXTE,
  'aria-labelledby': IDENTIFIANTS,
  autocapitalize: ['none'],
  // Les noms que lit un gestionnaire de mots de passe : ceux des écrans de compte (vue-comptes.js).
  autocomplete: ['current-password', 'email', 'new-password', 'off', 'username'],
  dir: ['auto'],
  for: IDENTIFIANT,
  href: lienPermis,
  id: IDENTIFIANT,
  inputmode: ['numeric'],
  max: NOMBRE,
  maxlength: /^[0-9]+$/,
  min: NOMBRE,
  name: IDENTIFIANT,
  novalidate: [''],
  placeholder: TEXTE,
  referrerpolicy: ['no-referrer'],
  rel: ['noopener noreferrer'],
  role: ['alert', 'list', 'search', 'status'],
  rows: NOMBRE,
  scope: ['col', 'row'],
  // Un mot de passe montré est un texte comme un autre pour un correcteur en ligne : on ne le lui donne pas.
  spellcheck: ['false'],
  step: NOMBRE,
  tabindex: ['-1'],
  target: ['_blank'],
  type: ['button', 'checkbox', 'email', 'number', 'password', 'radio', 'search', 'submit', 'text'],
  value: TEXTE,
});

/** Les noms d'attribut permis. */
export const ATTRIBUTS_PERMIS = Object.freeze(Object.keys(REGLES));

/**
 * Lève une TypeError pour un nom d'attribut hors de la liste, une RangeError pour une valeur hors de sa règle
 * (la valeur, qui peut venir d'une donnée, n'est jamais recopiée dans le message).
 */
export function controlerAttribut(nom, valeur) {
  if (typeof nom !== 'string' || !Object.hasOwn(REGLES, nom)) {
    throw new TypeError(`Attribut non permis : ${String(nom)}.`);
  }
  const regle = REGLES[nom];
  let permise = typeof valeur === 'string';
  if (permise) {
    if (Array.isArray(regle)) {
      permise = regle.includes(valeur);
    } else if (regle instanceof RegExp) {
      permise = regle.test(valeur);
    } else {
      permise = regle(valeur);
    }
  }
  if (!permise) {
    throw new RangeError(`Valeur refusée pour l’attribut ${nom}.`);
  }
}

/**
 * Ce que la page pose pour une valeur, sans jamais lever : { valeur, refusee }. Une valeur permise est rendue telle
 * quelle. Refusée, elle vient d'une donnée, et une donnée ne doit pas faire tomber une vue ni un écouteur : un texte garde
 * ce qui se lit, un signe de remplacement (U+FFFD) à la place de chaque caractère refusé ; toute autre valeur est omise
 * (null). Un nom hors de la liste lève toujours : il est écrit dans le code, jamais dans une donnée.
 */
export function valeurAPoser(nom, valeur) {
  try {
    controlerAttribut(nom, valeur);
    return { valeur, refusee: false };
  } catch (erreur) {
    if (!(erreur instanceof RangeError)) {
      throw erreur;
    }
    return { valeur: reparer(nom, valeur), refusee: true };
  }
}

/** Vrai pour une liste de classes : des mots de lettres, de chiffres et de tirets, séparés par des espaces. */
export function classesPermises(valeur) {
  return typeof valeur === 'string' && /^[A-Za-z0-9 -]*$/.test(valeur);
}

/** Ce qui reste lisible d'un texte refusé ; rien pour toute autre valeur. */
export function reparer(nom, valeur) {
  return REGLES[nom] === TEXTE ? valeur.replace(HORS_TEXTE, '\uFFFD') : null;
}
