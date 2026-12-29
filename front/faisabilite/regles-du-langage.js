// Étude : la page applique les règles déjà écrites pour le serveur, dans un langage maison. Le compilateur les note dans son bordereau
// (manifeste.txt, format 2) ; on les lit ici au lieu de les recopier à la main.
//
// L'image : la même liste d'invités à l'entrée du parking et à la porte. Celle du parking évite un détour ; seule la porte, le
// serveur, décide.

const REFERENCE = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const entre = (nombre, { min, max }) => nombre >= min && nombre <= max;
const TYPES = {
  Int: (v, regle) => Number.isInteger(v) && entre(v, regle),
  Text: (v, regle) => typeof v === 'string' && entre([...v].length, regle),
  Bool: (v) => typeof v === 'boolean',
  Ref: (v) => typeof v === 'string' && REFERENCE.test(v),
};

function lireUnChamp(texte) {
  const [, nom, type, min, max] = /^(\w+):(\w+)(?:<(?:(\d+)\.\.(\d+)|\w+)>)?$/.exec(texte) ?? [];
  if (!Object.hasOwn(TYPES, type ?? '')) {
    throw new Error(`Champ inconnu dans le bordereau : « ${texte} ».`);
  }
  return [nom, min === undefined ? { type } : { type, min: Number(min), max: Number(max) }];
}

/** Le texte du bordereau → { 'POST /critiques': { note: { type: 'Int', min: 1, max: 10 }, … }, … } */
export function lireLesRegles(bordereau) {
  const lignes = bordereau.split('\n').map((ligne) => ligne.split('\t'));
  if (!lignes.some(([quoi, numero]) => quoi === 'format' && numero === '2')) {
    throw new Error('Format de bordereau inconnu : seul le 2 est lu.');
  }
  return Object.fromEntries(lignes.filter(([quoi]) => quoi === 'route')
    .map(([, route, corps]) => [route, corps === '-' ? {} : Object.fromEntries(corps.split(',').map(lireUnChamp))]));
}

/** Les noms des champs fautifs, ou « corps » si la forme elle-même ne va pas. Rien : la saisie peut partir. */
export function fautes(corps, champs) {
  const noms = Object.keys(champs);
  if (corps === null || typeof corps !== 'object' || Object.keys(corps).length !== noms.length
    || !noms.every((nom) => Object.hasOwn(corps, nom))) {
    return ['corps'];
  }
  return noms.filter((nom) => !TYPES[champs[nom].type](corps[nom], champs[nom]));
}
