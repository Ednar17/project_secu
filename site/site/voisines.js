// Les œuvres voisines d'une œuvre : un module pur, sans DOM, essayé par tests/voisines.test.js. Rien n'est deviné : on
// compare les faits du catalogue, et l'on dit lesquels sont communs. Un point commun pèse d'autant plus qu'il est rare
// (deux westerns se ressemblent plus que deux drames), une signature plus qu'un genre, un genre plus qu'un pays, un
// pays plus qu'une époque.

const POIDS = Object.freeze({ auteur: 3, genre: 1, pays: 0.6, epoque: 0.35 });
/** Ce que vaut d'être toutes deux des films, ou toutes deux des séries : de quoi départager, sans plus. */
const MEME_TYPE = 0.15;
const POINTS_DITS = 3;

/** Les traits d'une œuvre : une clé par trait (sa sorte, puis sa valeur), et le texte qui le dit. */
function traitsDe(oeuvre) {
  const traits = new Map();
  const ajouter = (sorte, texte) => traits.set(`${sorte}:${texte}`, { sorte, texte });
  oeuvre.auteurs.forEach((nom) => ajouter('auteur', nom));
  for (const genre of oeuvre.genres) {
    ajouter('genre', genre);
    // Une « comédie dramatique » est aussi une comédie.
    ajouter('genre', genre.split(' ')[0]);
  }
  oeuvre.pays.forEach((pays) => ajouter('pays', pays));
  ajouter('epoque', `années ${Math.floor(oeuvre.annee / 10) * 10}`);
  return traits;
}

/**
 * Les `combien` œuvres les plus proches de `oeuvre` parmi `oeuvres`, de la plus proche à la moins proche :
 * [{ oeuvre, communs }], `communs` étant leurs points communs les plus parlants, trois au plus. Il faut au moins une
 * signature ou un genre en commun. À égalité, l'ordre de `oeuvres` est gardé.
 */
export function voisines(oeuvre, oeuvres, combien) {
  const traits = new Map(oeuvres.map((o) => [o.id, traitsDe(o)]));
  const frequences = new Map();
  for (const siens of traits.values()) {
    for (const cle of siens.keys()) {
      frequences.set(cle, (frequences.get(cle) ?? 0) + 1);
    }
  }
  const lesSiens = traitsDe(oeuvre);
  return oeuvres.filter((autre) => autre.id !== oeuvre.id).map((autre) => {
    const communs = [...lesSiens].filter(([cle]) => traits.get(autre.id).has(cle))
      .map(([cle, trait]) => ({ ...trait, poids: POIDS[trait.sorte] * Math.log(oeuvres.length / frequences.get(cle)) }))
      // Deux comédies dramatiques sont deux comédies : cela ne se compte pas deux fois.
      .filter((c, _, tous) => !tous.some((x) => x.sorte === 'genre' && x.texte.startsWith(`${c.texte} `)))
      .sort((a, b) => b.poids - a.poids);
    return { autre, communs, parente: communs.reduce((somme, c) => somme + c.poids, autre.type === oeuvre.type ? MEME_TYPE : 0) };
  }).filter(({ communs }) => communs.some((c) => c.sorte === 'auteur' || c.sorte === 'genre'))
    .sort((a, b) => b.parente - a.parente)
    .slice(0, combien)
    .map(({ autre, communs }) => ({ oeuvre: autre, communs: communs.slice(0, POINTS_DITS).map((c) => c.texte) }));
}

/**
 * Des face-à-face à essayer, `combien` au plus : dans l'ordre du classement, chaque œuvre qui a des critiques avec sa
 * plus proche voisine qui en a aussi, chacune une seule fois. Rend [{ a, b, communs }].
 */
export function faceAFace(classement, combien) {
  const notees = classement.filter((x) => x.resume.nombre > 0).map((x) => x.oeuvre);
  const prises = new Set();
  const paires = [];
  for (const a of notees) {
    // Les paires demandées sont là : chercher les voisines des autres œuvres coûterait cher, pour rien.
    if (paires.length >= combien) {
      break;
    }
    const proche = prises.has(a.id) ? undefined
      : voisines(a, notees, notees.length).find((v) => !prises.has(v.oeuvre.id));
    if (proche !== undefined) {
      prises.add(a.id).add(proche.oeuvre.id);
      paires.push({ a, b: proche.oeuvre, communs: proche.communs });
    }
  }
  return paires;
}
