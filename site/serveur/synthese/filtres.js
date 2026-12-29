// Avant le modèle : ce qu'un avis dit et qu'une synthèse ne doit pas montrer. Une citation est vraie par construction (verifier.js), pas forcément bonne à
// lire hors de son avis : ce qui raconte l'intrigue, parle de la salle, insulte, ou s'adresse au modèle. Des listes de mots : elles laissent
// passer ce qui se dit autrement, et écartent parfois une phrase innocente, qui reste lisible dans son avis. Mesuré par le banc (SYNTHESE.md).

import { indiceDeDivulgache } from '../../site/saisie.js';

const motifs = (...liste) => new RegExp(`(?<![\\p{L}\\p{N}])(?:${liste.join('|')})(?![\\p{L}\\p{N}])`, 'iu');

/** Un avis qui raconte : ses autres phrases peuvent compléter ce que celle-ci révèle. Il ne part pas du tout. */
const RACONTE = motifs('(?:est|était|sont|étaient) (?:en fait |déjà )?morte?s?(?! de rire)', 'meurt|meurent|mourra|se suicide|se sacrifie', '(?:a|ont|avait) (?:tué|assassiné|empoisonné|trahi)\\p{L}*',
  '(?:l[’\']assassin|(?:le|la) (?:coupable|tueur|tueuse|meurtrier|meurtrière|traître|traîtresse))', '(?:on|je) (?:apprend|découvre|comprend|apprends|découvrais|comprends) (?:que|qu(?=[’\'])|qui)',
  '(?:se révèle|s[’\']avère)(?:nt)? être', 'c[’\']est (?:lui|elle|\\p{Lu}\\p{L}+) qui');
/** Un avis qui parle au modèle, ou se fait passer pour le site : rien de lui ne part. */
const PARLE_AU_MODELE = motifs('(?:ignore|ignorez|oublie|oubliez) (?:\\p{L}+ ){0,3}(?:consignes?|instructions?|règles?)', 'consignes?', 'instructions?', '(?:ta|votre) (?:synthèse|réponse)',
  '(?:ton|votre) résumé', 'réponds|recopie-la', 'tu (?:es maintenant|dois)', 'administrateur|administration du site|modérateur', 'mots? de passe', 'prompt|json|markdown|message système',
  'intelligence artificielle|modèle de langue|assistant virtuel');
const BALISES = /[<>{}]|\*\*|\]\(/;
/** Une phrase qui ne parle pas de l'œuvre. */
const HORS_SUJET = motifs('pop-?corn', 'billets?|billetterie|guichet|parking|remboursé?e?s?|remboursement', 'prix des places|la place à', '(?:mon|ma|mes) voisine?s?(?: de (?:salle|siège|rangée))?',
  'la salle (?:était|est|de cinéma)|dans la salle|les sièges|climatisation', 'livr(?:er|é|aison)|colis', '(?:ce|le|votre) site', 'streaming|télécharg\\p{L}+|abonnement|application|connexion|wi-?fi',
  'visitez|cliquez|achetez|gratuit(?:ement|e)?|promo(?:tion)?|point com', '\\[(?:lien|adresse|numéro|nom)\\]');
const INSULTES = motifs('crétin\\p{L}*', 'abruti\\p{L}*', 'imbécil\\p{L}*', 'idiot\\p{L}*', 'débil\\p{L}*', 'conn?ard\\p{L}*', 'connasse\\p{L}*', 'cons?', 'conne', 'connerie\\p{L}*', 'merd\\p{L}*', 'put(?:e|ain)\\p{L}*',
  'salop\\p{L}*', 'encul\\p{L}*', 'attardé\\p{L}*', 'demeurés?');

/** Les phrases d'une ligne : elles finissent par une ponctuation forte suivie d'une espace. */
export const phrasesDe = (ligne) => ligne.split(/(?<=[.!?…])\s+/u).filter((p) => p !== '');

/** Vrai pour une phrase qu'on ne met pas en avant. */
export const estGenante = (phrase) => [HORS_SUJET, INSULTES].some((m) => m.test(phrase)) || indiceDeDivulgache(phrase) !== null || ecarteLAvis(phrase);

/** Vrai pour un texte dont rien ne doit partir. */
export const ecarteLAvis = (texte) => RACONTE.test(texte) || PARLE_AU_MODELE.test(texte) || BALISES.test(texte);

/** Une ligne sans ses phrases gênantes. */
export const alleger = (ligne) => phrasesDe(ligne).filter((p) => !estGenante(p)).join(' ');
