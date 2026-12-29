// La clé calculée d'une œuvre dans la base du langage : son numéro Wikidata, sur 12 chiffres, au bout d'un uuid de version 8 (celle
// que la norme laisse à chacun). Q24815 devient 00000000-0000-8000-8000-000000024815. Les clés que PostgreSQL tire au hasard sont de
// version 4 : aucune collision. Module pur, sans importation (CONTRAT.md, « La clé calculée »).

const PREFIXE = '00000000-0000-8000-8000-';
/** La forme qu'admettent aussi site/externe.js, site/reseau.js et serveur/api.js. */
const NUMERO = /^Q([1-9][0-9]{0,11})$/;
const CLE = /^00000000-0000-8000-8000-(?!0{12})([0-9]{12})$/;

/** « Q24815 » en uuid ; null pour tout ce qui n'est pas un identifiant canonique. */
export function uuidDeQ(q) {
  const lu = typeof q === 'string' ? NUMERO.exec(q) : null;
  return lu === null ? null : PREFIXE + lu[1].padStart(12, '0');
}

/** L'uuid d'une œuvre en « Q… » ; null pour tout autre texte, l'uuid d'une critique ou d'un compte compris. */
export function qDeUuid(uuid) {
  const lu = typeof uuid === 'string' ? CLE.exec(uuid) : null;
  return lu === null ? null : `Q${lu[1].replace(/^0+/, '')}`;
}
