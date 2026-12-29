// Ce que le noyau accepte de mettre dans la page : des éléments, des attributs et des adresses en liste blanche.
//
// L'image : un vestiaire avec une liste d'invités. On ne cherche pas à reconnaître les fauteurs de trouble, il en vient
// toujours de nouveaux ; on ne laisse entrer que les noms inscrits.
//
// Trois étages :
//
//   ELEMENTS   les éléments HTML permis : ni script, ni cadre, ni ce qui agit sur toute la page (base, meta, link) ;
//   REGLES     les attributs permis, et la forme que doit avoir leur valeur ; un site peut donner sa propre table ;
//   le reste   ce qu'aucune table ne peut permettre : un gestionnaire « on… », un style, une adresse qui ne reste pas
//              dans le site et n'est pas en https, un champ dont le nom cacherait une propriété de la page (dom.js).
//
// Module sans DOM : il se vérifie sans navigateur.

/**
 * La règle d'un attribut : la liste fermée de ses valeurs, un motif, ou une fonction qui dit oui ou non.
 * @typedef {readonly string[] | RegExp | ((valeur: string) => boolean)} Regle
 */

export const mots = (texte) => texte.split(' ');

// Un texte lisible : tout, sauf un caractère de contrôle.
export const TEXTE = /^\P{Cc}*$/u;
// Un ou plusieurs identifiants, séparés par une espace.
export const NOMS = /^[A-Za-z][\w-]*(?: [A-Za-z][\w-]*)*$/;
const NOMBRE = /^-?\d+$/;
// Un attribut qui n'a pas de valeur : sa présence suffit.
const PRESENCE = /^$/;

export const ELEMENTS = new Set(mots('a abbr address article aside audio b bdi blockquote br button canvas caption cite code col '
  + 'colgroup dd del details dfn dialog div dl dt em fieldset figcaption figure footer form h1 h2 h3 h4 h5 h6 header hr i img '
  + 'input ins kbd label legend li main mark meter nav ol optgroup option output p picture pre progress q s samp search section '
  + 'select small source span strong sub summary sup table tbody td textarea tfoot th thead time tr u ul var video wbr'));

/**
 * Ceux dont le `name` ou l'`id` devient une propriété de leur formulaire ou de la page : « <input name="submit"> » cache
 * form.submit, et « <img name="cookie"> » cache document.cookie.
 */
export const NOMMES = new Set(mots('button fieldset form img input output select textarea'));

export const table = (paires) => Object.freeze(Object.fromEntries(paires.flatMap(([noms, regle]) => mots(noms).map((n) => [n, regle]))));

/** Les attributs permis quand un site ne donne pas sa propre table. « aria-* » vaut pour toute la famille. */
export const REGLES = table([
  ['alt aria-* autocomplete cite class data-* datetime href hreflang inputmode label lang max min placeholder poster rel role '
    + 'scope src step title type value', TEXTE],
  ['for headers id list name', NOMS],
  ['colspan height maxlength minlength rows rowspan start tabindex width', NOMBRE],
  ['checked controls disabled hidden inert loop multiple muted novalidate open readonly required selected', PRESENCE],
  ['dir', ['auto', 'ltr', 'rtl']],
  ['target', ['_blank']],
  ['referrerpolicy', ['no-referrer']],
]);

// Un nom d'attribut s'écrit en minuscules, sans deux-points ni espace : ce qu'on contrôle est ce que le navigateur lira.
const NOM = /^[a-z]+(?:-[a-z\d]+)*$/;
const JAMAIS = /^(?:on.*|style|srcdoc|srcset|(?:form)?action|ping|attributionsrc|is)$/;
const ADRESSES = /^(?:href|src|cite|poster|data|manifest|background|longdesc)$/;

/**
 * Une adresse du site (relative), ou en https. On la fait lire par le même analyseur que le navigateur, parce qu'il
 * efface les tabulations et les sauts de ligne : « java\nscript: » est bien « javascript: » pour lui. Et on la lit depuis
 * deux pages imaginaires, l'une en http, l'autre en https : « //ailleurs.test » ou « http:a » ne mènent pas au même
 * endroit depuis l'une et depuis l'autre, donc elles sont refusées.
 * @param {string} valeur
 */
export function adressePermise(valeur) {
  // « #… » reste toujours dans la page : c'est le cas de nos routes, autant ne pas les faire analyser.
  if (valeur.startsWith('#')) {
    return true;
  }
  try {
    return ['http://ici.invalid/', 'https://ici.invalid/'].every((page) => {
      const { href } = new URL(valeur, page);
      return href.startsWith('https://') || href.startsWith(page);
    });
  } catch {
    return false;
  }
}

/** La règle d'un attribut dans une table, ou une erreur s'il n'est pas permis. */
function regleDe(nom, regles, forme) {
  const cle = [nom, nom.replace(/-.*/, '-*')].find((n) => Object.hasOwn(regles, n));
  if (cle === undefined || !forme.test(nom) || JAMAIS.test(nom)) {
    const remede = /^on/i.test(nom) ? ' Un écouteur se donne dans « ecouter ».'
      : nom === 'style' ? ' Une apparence se donne par une classe.' : '';
    throw new TypeError(`Attribut non permis : ${nom}.${remede}`);
  }
  return regles[cle];
}

function suit(regle, valeur) {
  if (typeof regle === 'function') {
    return regle(valeur);
  }
  return Array.isArray(regle) ? regle.includes(valeur) : regle.test(valeur);
}

/**
 * Rend de quoi contrôler les attributs selon une table : `controler(nom, valeur)` lève une erreur si l'attribut ou sa
 * valeur n'est pas permis ; sans valeur, seul le nom est contrôlé. La valeur, qui peut venir d'une donnée, n'est jamais
 * recopiée dans le message.
 * @param {Readonly<Record<string, Regle>>} regles
 * @param {RegExp} [forme] à quoi ressemble un nom d'attribut
 */
export function creerControle(regles, forme = NOM) {
  // Un nom déjà jugé bon l'est pour toujours : on ne le juge qu'une fois.
  const connues = new Map();
  return function controler(nom, valeur) {
    if (!connues.has(nom)) {
      connues.set(nom, regleDe(nom, regles, forme));
    }
    if (valeur !== undefined && (typeof valeur !== 'string' || !suit(connues.get(nom), valeur)
      || (ADRESSES.test(nom) && !adressePermise(valeur)))) {
      throw new RangeError(`Valeur refusée pour l’attribut ${nom}.`);
    }
  };
}
