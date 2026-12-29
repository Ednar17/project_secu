// « Synthèse par IA », sur la fiche d'un titre : elle s'affiche à l'ouverture, sans rien demander ni attendre, car son texte est dans un
// fichier du site, écrit d'avance par un modèle local puis relu (outils/syntheses-locales/). Un titre qui n'en a pas le dit : la page
// n'invente rien. Le texte se pose en texte seul, par el(), et jamais sans la ligne qui dit qui l'a écrit, et d'après quoi.

import { el } from './dom.js';
import { SYNTHESES_LOCALES } from './syntheses-locales-donnees.js';

/**
 * L'encart d'un titre (son numéro Wikidata), toujours là. `connues` : les avis que la page montre, si ce sont ceux de la démonstration ; le
 * texte ne se montre pas s'il en manque un. Ailleurs, null : la page n'a pas ces avis, et la mention dit qu'ils sont inventés.
 */
export function encartDeLIA(q, { connues = null, preparees = SYNTHESES_LOCALES } = {}) {
  const preparee = Object.hasOwn(preparees, q) && (connues === null || preparees[q].avis.every((id) => connues.has(id))) ? preparees[q] : null;
  return el('section', { classe: 'face-a-face synthese-ia', 'aria-labelledby': 'titre-synthese-ia' }, [
    el('h2', { id: 'titre-synthese-ia', texte: 'Synthèse par IA' }),
    el('div', { classe: 'synthese-corps' }, preparee === null ? [
      el('p', { texte: 'Pas encore de synthèse par IA pour ce titre.' }),
      el('p', { classe: 'aide', texte: 'Elle s’écrit d’avance, à partir de cinq avis au moins. Personne ne l’a encore préparée ici, et le site n’en invente pas.' }),
    ] : [
      el('p', { classe: 'aide', texte: `Texte écrit par une IA, d’avance : un modèle local a lu ${preparee.avis.length} avis d’exemple, inventés pour la démonstration, puis un `
        + 'autre modèle l’a relu. Il ne compte dans aucune note.' }),
      el('p', { dir: 'auto', texte: preparee.texte }),
    ]),
  ]);
}
