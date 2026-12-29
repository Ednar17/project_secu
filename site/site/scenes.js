// L'image d'une œuvre : la scène dessinée pour elle (illustrations.js, les 43 de la démonstration, reconnues aussi sur l'agrégateur à
// leur identifiant Wikidata), sinon un décor choisi d'après sa fiche (decors.js). Tout est du SVG fabriqué ici : aucune image chargée,
// aucune affiche reprise. Les couleurs sont dans scenes.css, une palette par œuvre ou par ambiance. Module pur, sans DOM : pieces.js en
// fait des formes par la fabrique du noyau (noyau/svg.js), qui refuse tout script, tout lien et toute adresse.

import { CATALOGUE } from './catalogue.js';
import { decorDe } from './decors.js';
import { ILLUSTRATIONS } from './illustrations.js';

const PAR_WIKIDATA = new Map(CATALOGUE.map((o) => [o.wikidata, o.id]));

/** Les mouvements qu'un groupe d'une scène peut prendre ; leurs boucles sont dans scenes.css. */
export const GESTES = Object.freeze(['tourne', 'retourne', 'aiguille', 'balance', 'flotte', 'derive', 'roule', 'souffle']);

const LIGNE = /^([0-7])(?:\/([\d.]+))?(?:-([\d.]+))? (M.*)$/;

/**
 * Lit le texte d'une scène : une liste de formes { couleur, opacite, trait, d } et de groupes { geste, formes }. Une ligne mal écrite
 * lève une erreur : une scène est du code, l'essai la voit.
 */
export function lireLaScene(texte) {
  const scene = [];
  let groupe = null;
  for (const ligne of texte.split('\n').map((l) => l.trim()).filter(Boolean)) {
    if (ligne === '@') {
      groupe = null;
    } else if (ligne.startsWith('@')) {
      groupe = { geste: ligne.slice(1), formes: [] };
      scene.push(groupe);
    } else {
      const lue = LIGNE.exec(ligne);
      if (lue === null) {
        throw new SyntaxError(`Forme illisible : ${ligne.slice(0, 40)}`);
      }
      (groupe?.formes ?? scene).push({ couleur: Number(lue[1]), opacite: lue[2] ?? null, trait: lue[3] ?? null, d: lue[4] });
    }
  }
  return scene;
}

/** L'identifiant de la démonstration d'une œuvre qui a sa propre illustration, ou null. */
export function illustrationDe({ id = null, q = null }) {
  const cle = id ?? PAR_WIKIDATA.get(q) ?? null;
  return cle !== null && Object.hasOwn(ILLUSTRATIONS, cle) ? cle : null;
}

const lues = new Map();

/**
 * La scène d'une œuvre : { classes, dit, motif, miroir, formes }. `dit` est ce qu'elle montre, en quelques mots ; `motif`, ce qui bouge
 * par-dessus (animation.js), ou null pour rien.
 */
export function sceneDe(oeuvre) {
  const cle = illustrationDe(oeuvre);
  if (cle === null) {
    const { texte, ...decor } = decorDe(oeuvre);
    return { ...decor, formes: lireLaScene(texte) };
  }
  if (!lues.has(cle)) {
    const [dit, motif, dessiner] = ILLUSTRATIONS[cle];
    lues.set(cle, Object.freeze({ classes: `palette-${cle}`, dit, motif, miroir: false, formes: lireLaScene(dessiner()) }));
  }
  return lues.get(cle);
}
