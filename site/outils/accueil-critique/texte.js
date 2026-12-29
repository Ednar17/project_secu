// Du texte brut d'un article de Wikipédia à ce que la fiche en montre : la section qui dit l'accueil de la critique, nettoyée, coupée à
// la fin d'une phrase. Module pur. Rien de ce qui arrive n'est fiable (site/externe.js) ; ce que le site en garde s'affiche en texte seul.

import { TITRE_MAX, texteExterne } from '../../site/externe.js';

/** Le plus de caractères gardés d'une section. */
export const TEXTE_MAX = 1200;
/** En dessous, ce n'est pas un accueil : une phrase d'attente, un reste de tableau. */
export const TEXTE_MIN = 80;
/** En dessous, la ligne qui suit « : » est un titre de liste, pas une citation. */
const CITATION_MIN = 40;

const simple = (titre) => titre.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim();

// Ce qui suit vaut pour l'article français ; ANGLAIS, plus bas, en est le pendant.
// Le nom de la section : d'abord celle qui parle de la critique ou de la presse, sinon « Accueil » tout court.
const PRECISE = /\b(?:critiques?|presse)\b/;
const AUTRE_SUJET = /controvers|polemi|distinction|recompense|\bprix\b|conference|dossier|social|societe|politique|religi|capitalis|analyse|theme|edition|bibliographie|budget/;
const GENERALE = /^(?:sortie et )?(?:accueil|reception)(?: et (?:sortie|succes|posterite))?$/;
// Une sous-section qui ne dit pas ce que la presse a pensé.
const AILLEURS = /box office|audience|commercial|recette|entrees|distinction|recompense|nomination|controvers|polemi|public|spectateur|sortie|posterite|classement/;
// Un paragraphe qui parle de la presse ou d'une note ; dans une section qui lui est consacrée, une citation suffit.
const EN_PARLE = /critiques?(?!\p{L})|(?<!\p{L})presse(?!\p{L})|journalistes?(?!\p{L})|Rotten Tomatoes|Metacritic|Allociné|SensCritique|note moyenne|étoiles/iu;
// Dans « Accueil » tout court, il faut plus que le mot : un avis, ou un site qui les rassemble.
const DIT_L_AVIS = /(?:accueil|réception|succès|avis|salué|encensé|acclamé|positi|négati|mitigé|élogieu|favorable|partagé)[^.]{0,80}critiques?(?!\p{L})|critiques?(?!\p{L})[^.]{0,80}(?:positi|négati|mitigé|élogieu|favorable|partagé|salue|encense|unanime)|Rotten Tomatoes|Metacritic|Allociné/iu;
const CITE = /«[^»]{12,}/;
// Une phrase qui rapporte vraiment un avis : quelqu'un de la presse, ou un site qui la rassemble, et un jugement ; une citation, si la phrase dit de qui.
const PRESSE = /(?<!\p{L})(?:critiques?|presse|journalistes?|journa(?:l|ux)|quotidiens?|magazines?|hebdomadaires?|revues?|chroniqueurs?|consensus|Times|Post|Variety|Télérama|Première|Libération|Figaro|Monde|Inrockuptibles|Cahiers du cinéma|Positif|Empire|Guardian|Hollywood Reporter|Entertainment Weekly|Rolling Stone|Ebert|Siskel)(?!\p{L})/u;
const JUGE = /positi[fv]|contrast|plébiscit|unisson|triomph|moyennes|moins (?:bon|bien)|négati[fv]|mitigé|mixte|élog|favorable|partagé|salu[eé]|encens|acclam|(?<!\p{L})lou(?:e|é|ent|ant)(?!\p{L})|unanim|enthousias|dithyramb|appréci|(?<!\p{L})aim(?:e|é|ent)(?!\p{L})|regrett|reproch|(?<!\p{L})ju(?:ge|gé|gent|gea)|qualifi|considér|meilleur|chef[- ]d['’œ]|réussi|raté|déce[vp]|(?:succès|échec|triomphe) (?:auprès de la |pour la )?critique|(?:bien|mal|mieux|bon|mauvais|excellent|froid|tiède) (?:re[çc]u|accueil)|accueil|boud|démoli|divis|nuanc|médiocre|excellent|impressionn|étoiles?|(?<!\p{L})not(?:e|é|ée|es)(?!\p{L})|(?:bonnes?|mauvaises?|vives) critiques|échos|violent|conquis|vant(?:e|é|ent)|(?<!\p{L})compar|soulign|trouv|détest|préfér|critiqué|écri(?:t|vent|vit)|décri|estim|déclar|affirm|résum|parle d|défend|raill|accus|sévère|pointé|remarqu/iu;
const SITE = /Rotten Tomatoes|Metacritic|Allociné|note moyenne/iu;
const DIT_DE_QUI = /(?:selon|pour|d['’]après|écri|déclar|décri|qualifi|parle|juge|estim|not[eé]|affirm|ajout|évoque|salu|trouve|conclu|résum|consensus|avis|considèr|note|donne|:)/iu;
// Ce qui n'est jamais la presse : les notes du public, les reproches d'autres que des critiques.
const PAS_LA_PRESSE = /^Note ?:|Internet Movie Database|IMDb|SensCritique|Sens Critique|CinemaScore|PostTrak|(?:critiques?|critiqué|reproches?)[^.]{0,60}(?:historiens?|féministes?|associations?)/iu;
// Ce qui ne l'est que si la même phrase dit aussi un avis de la presse : l'argent, la polémique, les fans.
const A_COTE = /box[- ]office|recettes|millions d['’](?:entrées|euros)|millions de dollars|publicités? pour|controverses?|polémiques?|(?<!\p{L})fans(?!\p{L})/iu;
// Une phrase qui commence ainsi ne se comprend pas sans celle d'avant.
const RENVOIE = /^(?:Ce dernier|Cette dernière|Celui-ci|Celle-ci|Selon (?:lui|elle)|Pour (?:lui|elle)|Il (?:ajoute|écrit|estime|juge|conclut|note|déclare)|Elle (?:ajoute|écrit|estime|juge|conclut|note|déclare))(?!\p{L})/u;
const FRANCAIS = { PRECISE, AUTRE_SUJET, GENERALE, AILLEURS, EN_PARLE, DIT_L_AVIS, CITE, PRESSE, JUGE, SITE, DIT_DE_QUI, PAS_LA_PRESSE, A_COTE, RENVOIE };

const ANGLAIS = {
  PRECISE: /\b(?:critical|critics?|reviews?|press)\b/,
  AUTRE_SUJET: /controvers|award|accolade|analysis|social|politic|release|conference|bibliograph|further reading|theme|audience/,
  GENERALE: /^(?:release and |broadcast and )?reception(?: and (?:legacy|impact|influence|release))?$/,
  AILLEURS: /box office|audience|viewership|ratings|accolade|award|nomination|controvers|commercial|home media|legacy|release|theatrical|broadcast|impact|influence|music|lawsuit|sales|top ten|year end/,
  EN_PARLE: /(?<!\p{L})(?:critics?|critical(?:ly)?|reviews?|reviewers?|reviewed|praised|criticized|criticised)(?!\p{L})|Rotten Tomatoes|Metacritic|CinemaScore/iu,
  DIT_L_AVIS: /(?:positive|negative|mixed|favou?rable|acclaim|praise|universal|unanim)[^.]{0,80}(?:critics?|reviews?|reviewers?)(?!\p{L})|(?:critics?|reviews?|critical)(?!\p{L})[^.]{0,80}(?:positive|negative|mixed|favou?rable|acclaim|praise)|Rotten Tomatoes|Metacritic/iu,
  CITE: /["“][^"”]{12,}/,
  PRESSE: /(?<!\p{L})(?:critics?|critical|critically|reviews?|reviewers?|reviewed|reviewing|newspapers?|magazines?|journalists?|columnists?|press|consensus|Times|Post|Variety|Guardian|Empire|Hollywood Reporter|Entertainment Weekly|Rolling Stone|Newsweek|Tribune|Ebert|Siskel|Crowther|Kael|Canby|Maltin)(?!\p{L})/iu,
  JUGE: /positive|award|dismiss|poor|negative|mixed|favou?rabl|acclaim|prais|laud|unanim|enthusias|criticiz|criticis|applaud|hail|panned|disappoint|masterpiece|(?<!\p{L})(?:best|worst|greatest|finest|success|failure|stars?|rat(?:ed|ing)|score[ds]?|grade|called|wrote|writes|writing|describ\w+|said|says|stat(?:ed|es|ing)|felt|found|noted|considered|compared|liked|loved|disliked|enjoyed|gave|gives|commend\w+|compliment\w+|recommend\w+|well[- ]received|reception|thought|argued|opined|complained|dismissed|singled|reads?|approval)(?!\p{L})/iu,
  SITE: /Rotten Tomatoes|Metacritic/iu,
  DIT_DE_QUI: /(?<!\p{L})(?:wrote|writes|writing|said|says|saying|lauded|awarded|gave|call(?:ed|s|ing)|describ\w+|stat(?:ed|es|ing)|prais\w+|declar\w+|not(?:ed|es|ing)|reads?|consider\w+|comment\w+|according|conclud\w+|add(?:ed|s|ing)|felt|found|opined|critici\w+|consensus|review\w*)(?!\p{L})/iu,
  PAS_LA_PRESSE: /Internet Movie Database|IMDb|CinemaScore|PostTrak|National Film Registry|viewers per episode|Nielsen/iu,
  A_COTE: /box[- ]office|grossed|(?<!\p{L})(?:controvers\w+|boycott\w*|lawsuit|fans)(?!\p{L})/iu,
  RENVOIE: /^(?:He|She|They|The latter|His|Her|Their)(?!\p{L})/u,
};
const REGLES = Object.freeze({ fr: FRANCAIS, en: ANGLAIS });

/** Les sections d'un article en texte brut : { niveau, titre, lignes }, dans l'ordre. */
export function sections(extrait) {
  const lues = [];
  for (const ligne of extrait.split(/\r?\n/)) {
    const titre = /^(={2,6})\s*(.+?)\s*\1\s*$/.exec(ligne);
    if (titre !== null) {
      lues.push({ niveau: titre[1].length, titre: titre[2], lignes: [] });
    } else {
      lues.at(-1)?.lignes.push(ligne);
    }
  }
  return lues;
}

/** Un renvoi vers une autre page ou une autre section : il ne mène nulle part ici. */
const RENVOI = /^(?:Articles? détaillés?|Pour (?:les|plus de) détails|Voir aussi|Main articles?|See also|Further information)(?!\p{L})/u;

/** Un motif retiré tant qu'il en reste : un modèle peut en contenir un autre. */
function sans(texte, motif) {
  let [avant, net] = [null, texte];
  while (net !== avant) {
    avant = net;
    net = net.replace(motif, '');
  }
  return net;
}

/** Un texte sans références, modèles ni balises ; un paragraphe par ligne. */
export function nettoyer(brut) {
  let net = brut.replace(/<!--[\s\S]*?-->/g, '').replace(/<ref\b[^>]*\/>/gi, '').replace(/<ref\b[^>]*>[\s\S]*?<\/ref\s*>/gi, '')
    .replace(/<(script|style)\b[^>]*>[\s\S]*?<\/\1\s*>/gi, '');
  net = sans(net, /\{\{[^{}]*\}\}/g);
  net = sans(net, /<\/?[a-z][^<>]*>/gi)
    .replace(/\[\[(?:[^[\]|]*\|)?([^[\]|]*)\]\]/g, '$1')
    .replace(/\s*\[(?:[0-9]{1,3}|[a-z]|(?:note|n|N) [0-9]{1,3}|réf\.[^[\]]*|citation nécessaire|source insuffisante|non neutre|pas clair|précision nécessaire)\]/gi, '')
    .replace(/'{2,}/g, '');
  return net.split('\n').map((ligne) => texteExterne(ligne, 20_000).replace(/ +([,.)])/g, '$1')).filter((ligne) => ligne !== '' && !RENVOI.test(ligne)).join('\n');
}

// La fin d'une phrase : sa ponctuation, après un mot de deux signes au moins (ni « J. » ni « M. »), avec le guillemet ou la parenthèse
// qui la suit, puis une espace ou la fin.
const FIN = /(?<=[\p{L}\p{N}")%]{2}|»)(?:[.!?…]+|\s[!?]+)(?:\s?[»")])*(?=\s|$)/gu;
const ABREGE = /(?:^|[\s(])(?:Mme|Mlle|vs|Dr|Sr|Jr|St|Mr|Mrs|vol|env|cf|etc|no|p)\.$/i;

/** Le texte, `max` caractères au plus, coupé à la fin d'une phrase ; à défaut, d'un mot, et « … » le dit. */
export function tronquer(texte, max = TEXTE_MAX) {
  if (texte.length <= max) {
    return texte;
  }
  let fin = 0;
  for (const m of texte.matchAll(FIN)) {
    const ici = m.index + m[0].length;
    if (ici > max) {
      break;
    }
    if (!ABREGE.test(texte.slice(0, ici))) {
      fin = ici;
    }
  }
  if (fin >= TEXTE_MIN) {
    return texte.slice(0, fin);
  }
  const debut = texte.slice(0, max - 1);
  return `${debut.slice(0, Math.max(debut.search(/\s\S*$/), 0) || debut.length).replace(/[\s\uD800-\uDBFF]+$/u, '')}…`;
}

/** Les phrases d'un paragraphe ; une citation de plusieurs phrases n'est pas coupée. */
export function phrasesDe(paragraphe) {
  const phrases = [];
  let debut = 0;
  for (const m of paragraphe.matchAll(FIN)) {
    const ici = m.index + m[0].length;
    const phrase = paragraphe.slice(debut, ici);
    // Une minuscule après : la phrase continue.
    if (ABREGE.test(phrase) || /^\s*\p{Ll}/u.test(paragraphe.slice(ici)) || compter(phrase, /[«“]/g) !== compter(phrase, /[»”]/g) || compter(phrase, /"/g) % 2 === 1 || compter(phrase, /\(/g) !== compter(phrase, /\)/g)) {
      continue;
    }
    phrases.push(phrase.trim());
    debut = ici;
  }
  const reste = paragraphe.slice(debut).trim();
  return reste === '' ? phrases : [...phrases, reste];
}

const compter = (texte, motif) => texte.match(motif)?.length ?? 0;

/** Une phrase dit-elle ce que la presse a pensé ? */
function ditUnAvis(phrase, regles) {
  return !regles.PAS_LA_PRESSE.test(phrase) && (regles.SITE.test(phrase) || (regles.PRESSE.test(phrase) && regles.JUGE.test(phrase))
    || (!regles.A_COTE.test(phrase) && regles.CITE.test(phrase) && regles.DIT_DE_QUI.test(phrase)));
}

/**
 * Un paragraphe sans ce qui, à ses deux bouts, n'est pas un avis de la presse ; null s'il n'en rapporte aucun. Le milieu reste : une phrase sans mot
 * de la presse y continue souvent l'avis d'avant.
 */
function resserrer(paragraphe, regles) {
  const phrases = phrasesDe(paragraphe).filter((p) => !regles.PAS_LA_PRESSE.test(p) && (!regles.A_COTE.test(p) || ditUnAvis(p, regles)));
  let premiere = phrases.findIndex((p) => ditUnAvis(p, regles));
  if (premiere === -1) {
    return null;
  }
  while (premiere > 0 && regles.RENVOIE.test(phrases[premiere])) {
    premiere -= 1;
  }
  // Après la dernière phrase qui nomme la presse, celles qui jugent encore ; dès qu'une ne juge plus, on s'arrête.
  let fin = phrases.findLastIndex((p) => ditUnAvis(p, regles)) + 1;
  while (fin < phrases.length && (regles.JUGE.test(phrases[fin]) || regles.CITE.test(phrases[fin]))) {
    fin += 1;
  }
  return phrases.slice(premiere, fin).join(' ');
}

/** Les paragraphes qui rapportent un avis de la presse, resserrés. Celui qui annonce une citation (« Il écrit : ») garde la ligne qu'il annonce, ou s'en va. */
function paragraphesDAvis(lignes, motif, precise, regles) {
  const gardes = [];
  for (const ligne of lignes) {
    const annoncee = gardes.at(-1)?.endsWith(':') === true;
    if (annoncee && ligne.length >= CITATION_MIN && /[.!?…»”")]$/.test(ligne) && !regles.PAS_LA_PRESSE.test(ligne) && !regles.A_COTE.test(ligne)) {
      gardes.push(ligne);
      continue;
    }
    if (annoncee) {
      gardes.pop();
    }
    const net = motif.test(ligne) || (precise && regles.CITE.test(ligne)) ? resserrer(ligne, regles) : null;
    if (net !== null) {
      gardes.push(net);
    }
  }
  return gardes.at(-1)?.endsWith(':') === true ? gardes.slice(0, -1) : gardes;
}

/** Le texte de la section qui dit l'accueil de la critique ; null s'il n'y en a pas. */
export function sectionDAccueil(extrait, langue = 'fr') {
  const regles = REGLES[langue];
  const lues = sections(extrait);
  for (const precise of [true, false]) {
    for (const [i, section] of lues.entries()) {
      const titre = simple(section.titre);
      if (precise ? !regles.PRECISE.test(titre) || regles.AUTRE_SUJET.test(titre) : !regles.GENERALE.test(titre)) {
        continue;
      }
      const morceaux = [section.lignes];
      let ecarte = Infinity;
      for (const dessous of lues.slice(i + 1)) {
        if (dessous.niveau <= section.niveau) {
          break;
        }
        // Une sous-section écartée emporte les siennes.
        if (dessous.niveau <= ecarte) {
          ecarte = regles.AILLEURS.test(simple(dessous.titre)) ? dessous.niveau : Infinity;
        }
        if (ecarte === Infinity) {
          morceaux.push(dessous.lignes);
        }
      }
      // Les paragraphes sur la presse seulement : ces sections disent aussi les recettes, la sortie ou les produits dérivés.
      const lignes = nettoyer(morceaux.flat().join('\n')).split('\n');
      const motif = precise ? regles.EN_PARLE : regles.DIT_L_AVIS;
      const debut = lignes.findIndex((l) => motif.test(l));
      const texte = debut === -1 ? '' : paragraphesDAvis(lignes.slice(debut), motif, precise, regles).join('\n');
      if (texte.length >= TEXTE_MIN) {
        return texte;
      }
    }
  }
  return null;
}

/** Ce que le site garde d'un article reçu : { texte, langue, article, revision, date } ; null si rien n'y dit l'accueil de la critique. */
export function accueilDe({ langue = 'fr', article, revision, date, extrait }) {
  const texte = sectionDAccueil(extrait, langue);
  const nom = texteExterne(article, TITRE_MAX);
  return texte === null || nom === '' ? null : { texte: tronquer(texte), langue, article: nom, revision, date };
}

/** Le fichier du site : un module qui ne contient que des données, une œuvre par ligne. */
export function enModule(accueils) {
  // En JSON, un texte ne peut pas finir sa chaîne ; « < » s'y écrit en code, pour qu'aucune balise n'existe dans un fichier servi.
  const lignes = Object.entries(accueils).map(([q, accueil]) => `  ${q}: ${JSON.stringify(accueil).replaceAll('<', '\\u003c')},\n`);
  return '// SPDX-License-Identifier: CC-BY-SA-4.0\n'
    + '// Ce que des articles de Wikipédia, en français ou à défaut en anglais, disent de l’accueil critique de chaque œuvre : textes de leurs contributeurs, raccourcis,\n'
    + '// sans leurs références. L’article, sa langue, sa révision et le jour de la récolte sont avec chaque texte. Fichier écrit par un programme\n'
    + `// (outils/accueil-critique/recolter.js) : ne pas le retoucher à la main.\n\nexport const ACCUEILS = Object.freeze({\n${lignes.join('')}});\n`;
}
