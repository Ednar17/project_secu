// Les données venues d'ailleurs (Wikidata aujourd'hui, d'autres sources demain) ne sont pas fiables : tout le monde peut y
// écrire. Ce module pur, sans DOM, dit ce qui a le droit d'entrer ; il sert quand le programme les récupère, puis quand il les
// assemble en catalogue. La page, elle, vérifie la forme de ce qu'elle reçoit (reseau.js) et n'affiche que du texte (el()). Ce qui
// ne passe pas est omis, jamais affiché tel quel. Essayé par tests/externe.test.js.

/** Le plus de caractères d'un titre, d'un nom (personne, genre, pays, source) et d'un score écrit tel que Wikidata le donne. */
export const TITRE_MAX = 200;
export const NOM_MAX = 80;
export const SCORE_MAX = 40;

// Ce qui ne se voit pas. Restent l'antiliant, le liant et les sélecteurs de variante, dont le persan, les écritures
// indiennes et les émojis composés ont besoin (la même liste que nettoyerRecherche).
const INVISIBLES = new RegExp('(?![\\u200C\\u200D\\p{Variation_Selector}])'
  + '[\\p{Cc}\\p{Cf}\\p{Cs}\\p{Noncharacter_Code_Point}\\p{Default_Ignorable_Code_Point}]', 'gu');
const VISIBLE = /[\p{L}\p{N}\p{P}\p{S}]/u;

// « &#39; » et « <br /> » : des restes de pages web, que des contributeurs ont recopiés dans des titres.
const CODE = /&#(?:([0-9]{1,8})|x([0-9a-f]{1,6}));/gi;
const RETOUR = /<br ?\/?>/gi;

function decoder(_, decimal, hexa) {
  const point = decimal === undefined ? parseInt(hexa, 16) : Number(decimal);
  return point <= 0x10FFFF ? String.fromCodePoint(point) : '';
}

/** Une ligne en clair, sans rien d'invisible. Un code peut en cacher un autre : on recommence tant que cela change (et raccourcit). */
function uneLigne(brut) {
  let [avant, net] = ['', brut];
  while (net !== avant) {
    avant = net;
    net = net.replace(/[\t-\r\u0085\u2028\u2029]/g, ' ').replace(INVISIBLES, '').replace(/[\s\u2800]+/gu, ' ').normalize('NFC')
      .replace(CODE, decoder).replace(RETOUR, ' ');
  }
  return net;
}

/**
 * Un texte venu d'ailleurs, tel que le site peut le garder et l'afficher : une ligne, sans commande, sans renversement
 * d'écriture, en NFC, quatre signes au plus par lettre, `max` caractères au plus (coupé, il finit par « … »). '' quand ce
 * n'est pas un texte ou qu'il ne montre rien.
 */
export function texteExterne(brut, max) {
  if (typeof brut !== 'string') {
    return '';
  }
  const net = uneLigne(brut.slice(0, 10 * max)).replace(/(\p{M}{4})\p{M}+/gu, '$1').trim();
  if (!VISIBLE.test(net)) {
    return '';
  }
  const signes = Array.from(net);
  return signes.length <= max ? net : `${signes.slice(0, max - 1).join('').trimEnd()}…`;
}

/** « Q42 », seul ou au bout de l'adresse que rend le service de requêtes ; null pour tout le reste. */
export function identifiantWikidata(brut) {
  const lu = typeof brut === 'string' ? /^(?:http:\/\/www\.wikidata\.org\/entity\/)?(Q[1-9][0-9]{0,11})$/.exec(brut) : null;
  return lu === null ? null : lu[1];
}

/** Un entier entre deux bornes, donné en nombre ou en texte (« +3 », « 90.0 ») ; null pour tout le reste. */
export function entierExterne(brut, min, max) {
  const lu = typeof brut === 'number' ? brut
    : typeof brut === 'string' && /^\+?[0-9]{1,12}(?:\.0+)?$/.test(brut) ? Number(brut) : NaN;
  return Number.isInteger(lu) && lu >= min && lu <= max ? lu : null;
}

// Les identifiants d'autres sites, gardés pour raccorder un jour leurs données : de simples références, jamais des liens.
const FORMES = Object.freeze({
  imdb: /^tt[0-9]{5,12}$/,
  tmdb: /^(?:movie|tv)\/[1-9][0-9]{0,9}$/,
  trakt: /^(?:movies|shows)\/[a-z0-9][a-z0-9-]{0,150}$/,
  tvmaze: /^[1-9][0-9]{0,7}$/,
});

/** L'identifiant d'une œuvre sur un autre site, s'il a la forme que ce site leur donne ; sinon null. */
export function identifiantDe(site, brut) {
  if (!Object.hasOwn(FORMES, site)) {
    throw new RangeError('Site inconnu.');
  }
  return typeof brut === 'string' && FORMES[site].test(brut) ? brut : null;
}
