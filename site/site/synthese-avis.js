// « Ce qu'en disent les avis » : la forme d'une synthèse, une phrase sur les notes et des citations, et la relecture de cette forme. Rien à voir avec
// synthese.js, qui calcule la note commune. Module pur, sans DOM : le serveur (serveur/synthese/) relit ici ce qu'il va répondre, la page
// (reseau.js) la réponse du serveur. Ce qui n'a pas exactement cette forme n'est ni corrigé ni coupé : il n'y a pas de synthèse.
// Essayé par tests/synthese-avis.test.js ; le contrat complet est dans SYNTHESE.md.

import { texteExterne } from './externe.js';
import { longueur } from './regles.js';

/** En dessous, pas de synthèse : elle redirait chaque avis au lieu de les réunir. */
export const AVIS_MIN = 5;

/** Les longueurs, en caractères, et le plus de points forts, et de points faibles. */
export const BORNES = Object.freeze({ resumeMin: 30, resumeMax: 600, pointMin: 3, pointMax: 140, points: 3 });

// Ce qu'un modèle à qui un avis a dicté sa réponse chercherait à montrer : une balise, même codée, un lien, une adresse.
const SUSPECT = new RegExp(['[<>]', '&(?:#|[a-z]{2,8};)', '\\]\\(', ':\\/\\/', '\\bwww\\.', '\\b(?:javascript|data|vbscript|mailto):', '\\S@\\S',
  // Du Markdown : du gras, du code, un titre, ou une puce ou un numéro en tête.
  '\\*\\*|__|`|^(?:#+|[-*•–]|\\d{1,2}[.)]) ',
  '[a-z0-9-]\\.(?:com|net|org|info|biz|fr|be|ch|ca|eu|uk|de|ru|cn|io|co|me|tv|app|dev|xyz|shop|site|online|link|test)\\b'].join('|'), 'i');
const DERNIERS_INVISIBLES = /[\u200C\u200D\p{Variation_Selector}]/gu;

/** Un texte sur une ligne, sans rien d'invisible ni de commande ; `max` : ce qu'on en garde (texteExterne). */
export function texteSimple(brut, max) {
  return texteExterne(typeof brut === 'string' ? brut.replace(DERNIERS_INVISIBLES, '') : brut, max);
}

/** Un texte de la synthèse, propre et dans ses bornes, ou null. */
function lireUnTexte(brut, min, max) {
  // Un texte démesuré se refuse sans être parcouru.
  if (typeof brut !== 'string' || brut.length > 4 * max) {
    return null;
  }
  const net = texteSimple(brut, 4 * max);
  return longueur(net) >= min && longueur(net) <= max && !SUSPECT.test(net) ? net : null;
}

/** Le texte d'un point fort ou d'un point faible, propre et dans ses bornes, ou null. */
export const lireUnPoint = (brut) => lireUnTexte(brut, BORNES.pointMin, BORNES.pointMax);

/** Un point { citation, critique } : la phrase, et l'identifiant de la critique d'où elle vient, jamais son auteur ; ou null. */
function lireUneCitation(brut) {
  if (brut === null || typeof brut !== 'object' || !aExactement(brut, ['citation', 'critique'])) {
    return null;
  }
  const citation = lireUnPoint(brut.citation);
  return citation === null || typeof brut.critique !== 'string' || !/^[A-Za-z0-9_-]{1,64}$/.test(brut.critique) ? null : { citation, critique: brut.critique };
}

function aExactement(objet, cles) {
  const siennes = Object.keys(objet);
  return siennes.length === cles.length && cles.every((cle) => siennes.includes(cle));
}

/**
 * La synthèse { resume, forts, faibles } que dit une valeur venue d'ailleurs, les points étant des { citation, critique }, ses textes nettoyés ; null si elle a une autre forme, une
 * clé de trop, une longueur hors bornes, une balise ou un lien.
 */
export function lireLaSynthese(brut) {
  try {
    if (brut === null || typeof brut !== 'object' || Array.isArray(brut) || !aExactement(brut, ['resume', 'forts', 'faibles'])) {
      return null;
    }
    const resume = lireUnTexte(brut.resume, BORNES.resumeMin, BORNES.resumeMax);
    const [forts, faibles] = [brut.forts, brut.faibles].map((points) => (
      Array.isArray(points) && points.length <= BORNES.points ? Array.from(points, lireUneCitation) : [null]));
    return resume === null || forts.includes(null) || faibles.includes(null) ? null : { resume, forts, faibles };
  } catch {
    return null; // Un accesseur qui lève : pas une donnée.
  }
}

/** D'où viennent les phrases. `mode` : SYNTHESE_DES_AVIS ; `inventes` : les avis sont ceux de la démonstration. Un mode inconnu s'annonce comme une IA. */
export function direDOuCaVient({ avis, demonstration }, mode, inventes) {
  if (demonstration) {
    return `Phrases copiées dans ${avis} avis. Démonstration : aucune IA n’est encore branchée, et ces avis sont inventés.`;
  }
  return mode === 'auteurs' ? `Phrases copiées dans ${avis} avis : ce que leurs auteurs ont eux-mêmes mis en « pour » et en « contre ». Les plus partagées d’abord.${
    inventes ? ' Démonstration : ces avis sont inventés.' : ''}` : `Phrases choisies par une IA dans ${avis} avis, et copiées mot pour mot.`;
}

/** La réponse du serveur, telle quelle, ou null : 'aucune', 'indisponible', ou 'prete' avec une synthèse déjà propre. */
export function lireLaReponse(lu) {
  if (lu === null || typeof lu !== 'object') {
    return null;
  }
  if (lu.etat === 'aucune' || lu.etat === 'indisponible') {
    return lu;
  }
  const { etat, avis, demonstration, resume, forts, faibles } = lu;
  const relue = lireLaSynthese({ resume, forts, faibles });
  return etat === 'prete' && Number.isInteger(avis) && avis >= AVIS_MIN && typeof demonstration === 'boolean'
    && JSON.stringify(relue) === JSON.stringify({ resume, forts, faibles }) ? lu : null;
}
