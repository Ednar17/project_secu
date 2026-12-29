// Qui choisit les phrases de la synthèse. Un adaptateur : { nom, version, demonstration, gratuit, delai, resumer({ avis, langue }, { signal }) }, où `avis` est
// une liste de { note, texte } ; il rend { forts, faibles }, des listes de { avis : son numéro depuis 1, citation : un passage copié }. Il n'écrit rien :
// verifier.js cherche chaque citation dans son avis. Le contrat est dans SYNTHESE.md.
// `gratuit` : le calcul ne coûte rien, les plafonds du jour ne le concernent pas. Seul `local` appelle un modèle, sur cet ordinateur (local.js) ; aucun fournisseur extérieur n'est choisi.

import { AUTEURS } from './auteurs.js';
import { LIGNES } from './avis.js';
import { creerLocal } from './local.js';
import { CITATIONS_MAX } from './verifier.js';

/** Les lignes d'une sorte, dans les avis les plus nets d'abord, chacune une fois. */
function lignesDe(avis, debut, ordre) {
  const lignes = avis.flatMap(({ note, texte }, i) => texte.split('\n').slice(1).filter((l) => l.startsWith(debut))
    .map((l) => ({ note, avis: i + 1, citation: l.slice(debut.length) }))).sort(ordre);
  return lignes.filter((l, i) => lignes.findIndex((x) => x.citation === l.citation) === i).slice(0, CITATIONS_MAX).map(({ avis: n, citation }) => ({ avis: n, citation }));
}

/** Les pour et les contre des avis eux-mêmes : mêmes avis, même synthèse. */
async function choisirEnDemonstration({ avis }) {
  return { forts: lignesDe(avis, LIGNES.pour, (a, b) => b.note - a.note), faibles: lignesDe(avis, LIGNES.contre, (a, b) => a.note - b.note) };
}

/** Les adaptateurs, par le nom qu'en donne SYNTHESE_DES_AVIS (site/reglages.js) ; `aucun` éteint tout. */
export const ADAPTATEURS = Object.freeze({
  aucun: null,
  auteurs: AUTEURS,
  demonstration: Object.freeze({ nom: 'demonstration', version: 2, demonstration: true, resumer: choisirEnDemonstration }),
  local: creerLocal(),
});
