// Les titres d'une œuvre : celui qu'on affiche, celui d'origine, et un autre sous lequel la chercher. Module pur. Wikidata donne
// parfois plusieurs « titres » (P1476) à une œuvre : l'original, des traductions, un nom de travail, celui d'une saison. Les tranches
// récupérées ne disent pas leur langue ; il reste les pays de l'œuvre, l'écriture de chaque titre, et ses noms dans Wikidata.

/** Les écritures des pays qui n'emploient pas d'abord les lettres latines. */
const ECRITURES = [
  [['Q17'], /[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}]/u], // Japon
  [['Q148', 'Q19188', 'Q29520', 'Q13426199', 'Q8646', 'Q1054923', 'Q865', 'Q14773'], /\p{Script=Han}/u], // Chine, Hong Kong, Taïwan, Macao
  [['Q884', 'Q423'], /[\p{Script=Hangul}\p{Script=Han}]/u], // les deux Corées
  [['Q15180'], /[\p{Script=Cyrillic}\p{Script=Georgian}\p{Script=Armenian}]/u], // URSS
  // Russie, Ukraine, Biélorussie, Bulgarie, Macédoine du Nord, Serbie, Bosnie, Monténégro, Yougoslavie, Asie centrale, Mongolie.
  [['Q159', 'Q34266', 'Q139319', 'Q133356', 'Q212', 'Q184', 'Q219', 'Q221', 'Q403', 'Q225', 'Q236', 'Q37024', 'Q36704', 'Q83286',
    'Q232', 'Q813', 'Q863', 'Q265', 'Q711'], /\p{Script=Cyrillic}/u],
  [['Q41', 'Q229'], /\p{Script=Greek}/u], // Grèce, Chypre
  // Du Maroc au Pakistan.
  [['Q79', 'Q262', 'Q1028', 'Q948', 'Q1016', 'Q1049', 'Q810', 'Q822', 'Q858', 'Q796', 'Q817', 'Q851', 'Q805', 'Q842', 'Q846', 'Q398', 'Q878',
    'Q219060', 'Q794', 'Q889', 'Q843'], /\p{Script=Arabic}/u],
  [['Q801'], /\p{Script=Hebrew}/u], // Israël
  // Inde, Bangladesh, Népal, Sri Lanka.
  [['Q668', 'Q902', 'Q837', 'Q854'], new RegExp('[\\p{Script=Devanagari}\\p{Script=Bengali}\\p{Script=Gurmukhi}\\p{Script=Gujarati}\\p{Script=Oriya}'
    + '\\p{Script=Tamil}\\p{Script=Telugu}\\p{Script=Kannada}\\p{Script=Malayalam}\\p{Script=Sinhala}\\p{Script=Arabic}]', 'u')],
  [['Q869'], /\p{Script=Thai}/u], [['Q424'], /\p{Script=Khmer}/u], [['Q819'], /\p{Script=Lao}/u], [['Q836'], /\p{Script=Myanmar}/u],
  [['Q917'], /\p{Script=Tibetan}/u], [['Q230'], /\p{Script=Georgian}/u], [['Q399'], /\p{Script=Armenian}/u], [['Q115', 'Q986'], /\p{Script=Ethiopic}/u],
];
const ECRITURE_DU_PAYS = new Map(ECRITURES.flatMap(([pays, ecriture]) => pays.map((q) => [q, ecriture])));

// États-Unis, Royaume-Uni, Canada, Australie, Nouvelle-Zélande, Irlande ; France, Belgique, Suisse, Luxembourg, Canada.
const ANGLOPHONES = new Set(['Q30', 'Q145', 'Q16', 'Q408', 'Q664', 'Q27']);
const FRANCOPHONES = new Set(['Q142', 'Q31', 'Q39', 'Q32', 'Q16']);
const FRANCE = 'Q142';

/** Vrai si le titre se lit en lettres latines ; un titre en chiffres aussi. */
const enLatin = (titre) => /\p{Script=Latin}/u.test(titre) || !/\p{L}/u.test(titre);

/** Un titre sans sa casse ni sa ponctuation ; ses accents restent. Fait seulement de signes, il reste tel quel. */
function nu(titre) {
  const lettres = titre.normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{M}\p{N}]+/gu, '');
  return lettres === '' ? titre : lettres;
}

const trouver = (candidats, titre) => (titre === undefined ? undefined : candidats.find((c) => nu(c) === nu(titre)));

/** Celui qui commence le titre, ou que le titre commence : « Star Wars Episode III », « Star Wars: Episode III – Revenge of the Sith ». */
const trouverLeDebut = (candidats, titre) => (titre === undefined ? undefined
  : candidats.find((c) => nu(c).startsWith(nu(titre)) || nu(titre).startsWith(nu(c))));

/** Le titre d'origine parmi plusieurs ; sans indice, le premier que donne Wikidata. */
function choisirLOriginal(originaux, { fr, mul, en }, pays, titre) {
  const propre = (t) => pays.some((q) => ECRITURE_DU_PAYS.get(q)?.test(t));
  const plausibles = originaux.filter((t) => pays.length === 0 || enLatin(t) || propre(t));
  const candidats = plausibles.length === 0 ? originaux : plausibles;
  if (candidats.length < 2) {
    return candidats[0];
  }
  const dansSonEcriture = pays.length > 0 && pays.every((q) => ECRITURE_DU_PAYS.has(q)) ? candidats.find(propre) : undefined;
  const anglophone = pays.some((q) => ANGLOPHONES.has(q));
  const nomme = dansSonEcriture
    ?? (anglophone ? trouver(candidats, en ?? mul) ?? trouverLeDebut(candidats, en ?? mul) : undefined)
    ?? (pays.some((q) => FRANCOPHONES.has(q)) ? trouver(candidats, fr) : undefined)
    ?? (mul === en ? undefined : trouver(candidats, mul));
  if (nomme !== undefined) {
    return nomme;
  }
  // Le titre affiché est l'original si l'œuvre porte ce nom partout, ou vient d'un pays anglophone ; sinon, c'est sa traduction française.
  const affiche = trouver(candidats, titre);
  return affiche !== undefined && (anglophone || [mul, en].some((nom) => nom !== undefined && nu(nom) === nu(titre))) ? affiche
    : candidats.find((c) => c !== affiche);
}

/**
 * Les titres d'une fiche { titres: { fr, mul, en }, originaux, pays } : { titre, original, autre }, les deux derniers null quand ils
 * n'apprennent rien ; null si elle n'a aucun titre.
 */
export function titresDe({ titres, originaux, pays }) {
  const { fr, mul, en } = titres;
  const seulementFrancais = pays.length > 0 && pays.every((q) => q === FRANCE);
  const noms = [fr, ...seulementFrancais ? originaux : [], mul, en, ...originaux].filter((t) => t !== undefined);
  if (noms.length === 0) {
    return null;
  }
  const titre = noms.find(enLatin) ?? noms[0];
  const original = choisirLOriginal(originaux, titres, pays, titre);
  return { titre, original: original === undefined || nu(original) === nu(titre) ? null : original,
    autre: [en, mul].find((nom) => nom !== undefined && nom !== titre) ?? null };
}
