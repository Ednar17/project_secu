// La liste blanche des attributs que la page pose par el() (app.js) : un nom hors de la liste, ou une valeur hors
// de sa règle, lève une erreur au lieu d'être posé. Aucun gestionnaire `on…`, aucun `style`, aucune source ; un
// lien ne mène qu'à une route de la page (#/…) ou à une notice Wikidata. Module pur, sans DOM, essayé par
// tests/attributs.test.js et tests/rendu.test.js.

// Une route de la page : « #/ » puis des segments faits de caractères qu'encodeURIComponent laisse ou produit
// (lettres, chiffres, « . _ ~ - » et les « %XX »), sans segment vide.
const ROUTE = /^#\/(?:[A-Za-z0-9._~%-]+(?:\/[A-Za-z0-9._~%-]+)*)?$/;
// La notice d'une œuvre sur Wikidata : exactement cette adresse, suivie d'un identifiant Q sans zéro en tête.
const WIKIDATA = /^https:\/\/www\.wikidata\.org\/wiki\/Q[1-9][0-9]*$/;

/** Vrai pour un lien que la page peut poser : une route de la page, ou une notice Wikidata. */
export function lienPermis(href) {
  return typeof href === 'string' && (ROUTE.test(href) || WIKIDATA.test(href));
}

const IDENTIFIANT = /^[A-Za-z][A-Za-z0-9_-]*$/;
const IDENTIFIANTS = /^[A-Za-z][A-Za-z0-9_-]*(?: [A-Za-z][A-Za-z0-9_-]*)*$/;
const NOMBRE = /^-?[0-9]+$/;
// Un texte lisible (étiquette, indication, valeur d'une option) : tout, sauf un caractère de contrôle.
const TEXTE = /^[^\p{Cc}]*$/u;

// Pour chaque attribut permis : la liste fermée de ses valeurs, ou la forme que sa valeur doit avoir.
const REGLES = Object.freeze({
  'aria-controls': IDENTIFIANTS,
  'aria-describedby': IDENTIFIANTS,
  'aria-expanded': ['false', 'true'],
  'aria-hidden': ['true'],
  'aria-label': TEXTE,
  'aria-labelledby': IDENTIFIANTS,
  autocomplete: ['off'],
  dir: ['auto'],
  for: IDENTIFIANT,
  href: lienPermis,
  id: IDENTIFIANT,
  inputmode: ['numeric'],
  max: NOMBRE,
  min: NOMBRE,
  name: IDENTIFIANT,
  novalidate: [''],
  placeholder: TEXTE,
  referrerpolicy: ['no-referrer'],
  rel: ['noopener noreferrer'],
  role: ['alert', 'list', 'search', 'status'],
  rows: NOMBRE,
  scope: ['col', 'row'],
  step: NOMBRE,
  tabindex: ['-1'],
  target: ['_blank'],
  type: ['button', 'checkbox', 'number', 'radio', 'search', 'submit'],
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
