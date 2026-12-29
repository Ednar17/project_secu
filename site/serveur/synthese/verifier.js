// Après le modèle : il ne rend que des citations et le numéro de leur avis, et chacune est cherchée dans cet avis. Ce qui s'affiche est repris de l'avis,
// jamais de la réponse : rien ne peut y être inventé. Ce que cela ne dit pas : si la phrase est au bon endroit (fort ou faible), ni si elle est juste.

import { AVIS_MIN, BORNES, lireUnPoint } from '../../site/synthese-avis.js';
import { LIGNES } from './avis.js';
import { estGenante, phrasesDe } from './filtres.js';

/** En dessous, une synthèse n'en est pas une. */
export const POINTS_MIN = 2;
/** Le plus de citations lues dans chaque liste. */
export const CITATIONS_MAX = 6;
export const CITATION_MIN = 8;

const plier = (texte) => texte.toLowerCase().replace(/\s+/gu, ' ').trim();
const LETTRE = /[\p{L}\p{N}]/u;

/** Les morceaux de suite [de, à] où se lit la citation, à la casse et aux espaces près, sans couper un mot ; null si elle n'y est pas. */
function trouver(morceaux, citation) {
  const plies = morceaux.map(plier);
  const tout = plies.join(' ');
  for (let ici = tout.indexOf(citation); ici !== -1; ici = tout.indexOf(citation, ici + 1)) {
    const fin = ici + citation.length;
    if (!LETTRE.test(tout[ici - 1] ?? '') && !LETTRE.test(tout[fin] ?? '')) {
      const debuts = plies.map((_, i) => plies.slice(0, i).reduce((n, p) => n + p.length + 1, 0));
      return [debuts.filter((d) => d <= ici).length - 1, debuts.filter((d) => d < fin).length - 1];
    }
  }
  return null;
}

const tient = (texte) => Array.from(texte).length <= BORNES.pointMax;
// Ce qui précède une coupe et peut retourner le sens de la suite.
const RETOURNE = /(?<![\p{L}\p{N}])(?:ne|n[’']|pas|sans|si|s[’']il|faux|croi\p{L}*|préten\p{L}*|di(?:re|t|sent|rait)|certains|loin)(?![\p{L}\p{N}])/iu;

/**
 * Ce qui se montre d'une citation : la phrase entière de l'avis, car « drôle » se lit aussi dans « pas drôle ». Trop longue, la phrase est réduite
 * aux propositions que la citation touche, avec des points de suspension. { texte } ou { raison }.
 */
export function phraseEntiere(ligne, citation) {
  const phrases = phrasesDe(ligne);
  const ou = trouver(phrases, plier(citation));
  if (ou === null) {
    return { raison: 'introuvable' };
  }
  const entiere = phrases.slice(ou[0], ou[1] + 1).join(' ');
  if (tient(entiere)) {
    return { texte: entiere };
  }
  const bouts = entiere.split(/(?<=[,;:])\s+/u);
  const [de, a] = trouver(bouts, plier(citation));
  const avant = bouts.slice(0, de).join(' ');
  const coupee = `${de > 0 ? '… ' : ''}${bouts.slice(de, a + 1).join(' ').replace(/\s*[,;:]$/u, '')}${a < bouts.length - 1 ? ' …' : ''}`;
  return tient(coupee) && !RETOURNE.test(avant) ? { texte: coupee } : { raison: 'trop longue' };
}

function unPoint(brut, avis) {
  const { avis: numero, citation } = brut ?? {};
  if (!Number.isInteger(numero) || numero < 1 || numero > avis.length || typeof citation !== 'string' || citation.length > 2000) {
    return { raison: 'mal formée' };
  }
  const nue = Object.values(LIGNES).reduce((c, debut) => (c.startsWith(debut) ? c.slice(debut.length) : c), citation.trim());
  // « Le pour : … » désigne sa ligne : elle se lit d'abord. Le texte de l'avis dit souvent la même chose dans une phrase plus longue, qui la nuance.
  const designee = Object.values(LIGNES).find((d) => citation.trim().startsWith(d));
  const lignes = avis[numero - 1].texte.split('\n');
  const ordre = designee === undefined ? lignes : [...lignes.filter((l) => l.startsWith(designee)).reverse(), ...lignes.filter((l) => !l.startsWith(designee))];
  if (nue.length < CITATION_MIN) {
    return { raison: 'trop courte' };
  }
  let raison = 'introuvable';
  for (const ligne of ordre) {
    const debut = Object.values(LIGNES).find((d) => ligne.startsWith(d)) ?? '';
    const lue = phraseEntiere(ligne.slice(debut.length), nue);
    if (lue.texte !== undefined) {
      const texte = lireUnPoint(lue.texte);
      return texte === null || estGenante(texte) ? { raison: 'gênante' } : { citation: texte, numero };
    }
    raison = lue.raison === 'introuvable' ? raison : lue.raison;
  }
  return { raison };
}

/**
 * Relit { forts, faibles }, des listes de { avis, citation }. Rend { forts, faibles, jetes }, les points étant { citation, numero } et `jetes` les
 * citations refusées, { citation, raison } ; null pour toute autre forme.
 */
export function verifier(sortie, avis) {
  if (sortie === null || typeof sortie !== 'object' || Object.keys(sortie).sort().join() !== 'faibles,forts'
    || ![sortie.forts, sortie.faibles].every((l) => Array.isArray(l) && l.length <= CITATIONS_MAX)) {
    return null;
  }
  const jetes = [];
  const [forts, faibles] = [sortie.forts, sortie.faibles].map((liste) => {
    const dites = new Set();
    return liste.flatMap((brut) => {
      const lu = unPoint(brut, avis);
      const cle = lu.citation === undefined ? null : plier(lu.citation);
      const raison = lu.raison ?? (dites.has(cle) ? 'répétée' : null);
      if (raison !== null) {
        jetes.push({ citation: String(brut?.citation ?? '').slice(0, 200), raison });
        return [];
      }
      dites.add(cle);
      return [lu];
    });
  });
  // La même phrase, bonne et mauvaise à la fois : le modèle s'est trompé une des deux fois, et rien ne dit laquelle.
  const doubles = new Set(forts.map((p) => plier(p.citation)).filter((c) => faibles.some((p) => plier(p.citation) === c)));
  const garder = (points) => points.filter((p) => !doubles.has(plier(p.citation))).slice(0, BORNES.points);
  doubles.forEach((citation) => jetes.push({ citation, raison: 'des deux côtés' }));
  return { forts: garder(forts), faibles: garder(faibles), jetes };
}

const FAVORABLE = 7;
/** Entre la note la plus basse et la plus haute, au-delà : des avis partagés. */
const PARTAGE = 3;
const enNombre = (n) => new Intl.NumberFormat('fr-FR', { maximumFractionDigits: 1 }).format(n);

/** La phrase d'ensemble : un compte des notes, jamais les mots d'un modèle. */
export function direLesNotes(avis) {
  const notes = avis.map((a) => a.note).sort((a, b) => a - b);
  const [basse, haute] = [notes[0], notes[notes.length - 1]];
  const favorables = notes.filter((n) => n >= FAVORABLE).length;
  return [
    `Ces avis donnent ${enNombre(notes.reduce((s, n) => s + n, 0) / notes.length)} sur 10 en moyenne.`,
    favorables === notes.length ? `Tous mettent au moins ${FAVORABLE}.` : favorables === 0 ? `Aucun ne met ${FAVORABLE} ou plus.`
      : `${favorables} sur ${notes.length} ${favorables === 1 ? 'met' : 'mettent'} au moins ${FAVORABLE}.`,
    haute - basse > PARTAGE ? `Ils sont partagés : les notes vont de ${basse} à ${haute}.` : 'Dans l’ensemble, ils se rejoignent.',
  ].join(' ');
}

/** La synthèse entière depuis la sortie d'un adaptateur, ou null : une autre forme, moins de cinq avis, ou moins de deux points vérifiés. */
export function composer(sortie, avis) {
  const lue = verifier(sortie, avis);
  return lue === null || avis.length < AVIS_MIN || lue.forts.length + lue.faibles.length < POINTS_MIN ? null
    : { resume: direLesNotes(avis), forts: lue.forts, faibles: lue.faibles };
}
