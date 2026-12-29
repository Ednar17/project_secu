// Le motif animé d'une affiche : ce qui bouge au-dessus de sa scène (scenes.js) pour évoquer l'œuvre (pluie, étoiles, poussière…), tiré de
// ses genres, puis de son année, puis de son pays. Rien n'est repris d'un film : ni image, ni personnage, ni plan. Les dessins et
// leurs boucles sont dans affiches.css, choisis par des classes. Le même identifiant donne toujours les mêmes classes.

import { rangDe } from './graphique/hasard.js';

/** Les motifs, et ce qu'en dit la description de l'affiche. */
export const MOTIFS = Object.freeze({
  etoiles: 'étoiles qui dérivent',
  pluie: 'pluie fine',
  poussiere: 'poussière au ras du sol',
  braises: 'braises qui montent',
  brume: 'nappes de brume',
  lucioles: 'lueurs qui respirent',
  petales: 'pétales qui tombent',
  neige: 'neige qui tombe',
  confettis: 'confettis',
  ondes: 'ondes qui s’élargissent',
  grain: 'grain d’une vieille pellicule',
  reflets: 'reflets sur l’eau',
});

/**
 * Le motif de chaque genre, du plus parlant au plus vague : le premier genre de l'œuvre trouvé ici l'emporte, quel que soit son
 * rang dans la fiche. Le drame n'y est pas : il ne dit rien de l'image, l'année puis le pays décident.
 */
export const GENRES_DES_MOTIFS = Object.freeze([
  ['western', 'poussiere'], ['science-fiction', 'etoiles'], ['horreur', 'brume'], ['film noir', 'pluie'], ['policier', 'pluie'],
  ['espionnage', 'pluie'], ['guerre', 'braises'], ['fantastique', 'lucioles'], ['romance', 'petales'], ['musical', 'ondes'],
  ['sport', 'ondes'], ['animation', 'lucioles'], ['thriller', 'pluie'], ['mystère', 'brume'], ['arts martiaux', 'braises'],
  ['historique', 'braises'], ['aventure', 'poussiere'], ['action', 'braises'], ['super-héros', 'etoiles'], ['comédie', 'confettis'],
  ['satire', 'confettis'], ['comédie dramatique', 'confettis'], ['famille', 'lucioles'], ['documentaire', 'ondes'],
  ['biographie', 'grain'],
]);

/** Avant cette année, une œuvre sans genre parlant prend le grain d'une vieille pellicule. */
export const ANNEE_DU_GRAIN = 1970;
/** Avant cette année, les bandes d'une pellicule passent en plus sur tout autre motif. */
export const ANNEE_DES_BANDES = 1960;

const PAYS_DES_MOTIFS = new Map([
  ['Japon', 'petales'], ['Algérie', 'poussiere'], ['Maroc', 'poussiere'], ['Mauritanie', 'poussiere'], ['Mexique', 'poussiere'],
  ['Australie', 'poussiere'], ['Royaume-Uni', 'pluie'], ['Irlande', 'pluie'], ['Suède', 'brume'], ['Norvège', 'brume'], ['Inde', 'ondes'],
]);

/** Le motif d'une œuvre : ses genres d'abord, puis son année, puis son pays. */
export function motifDe({ genres = [], annee = null, pays = [] }) {
  const parGenre = GENRES_DES_MOTIFS.find(([genre]) => genres.includes(genre));
  if (parGenre !== undefined) {
    return parGenre[1];
  }
  if (Number.isInteger(annee) && annee < ANNEE_DU_GRAIN) {
    return 'grain';
  }
  return pays.map((p) => PAYS_DES_MOTIFS.get(p)).find((m) => m !== undefined) ?? 'reflets';
}

/** Vrai si des bandes de pellicule passent sur l'affiche, en plus de son motif. */
export function estAncienne({ annee = null }) {
  return Number.isInteger(annee) && annee < ANNEE_DES_BANDES;
}

/** Les réglages tirés de l'identifiant : la vitesse, l'instant où la boucle commence, le sens et la place des grains. */
export const REGLAGES_DE_MOTIF = Object.freeze({ allure: 4, retard: 4, miroir: 2, semis: 4 });

/**
 * Les classes du motif d'une œuvre : de démonstration (id), de l'agrégateur (q), ou à défaut reconnue à son titre. La scène dessinée
 * dessous (scenes.js) dit d'ordinaire quel motif lui va ; sinon il se tire de la fiche.
 */
export function classesDeMotif(oeuvre, motif = motifDe(oeuvre)) {
  const cle = oeuvre.id ?? oeuvre.q ?? oeuvre.titre;
  return ['motif', `motif-${motif}`,
    ...Object.entries(REGLAGES_DE_MOTIF).map(([nom, n]) => `${nom}-${rangDe(`${cle}\u0000${nom}`, n)}`)];
}

/** Ce que montre l'affiche, en une phrase, pour qui ne la voit pas : sa scène (`dit`), et ce qui bouge par-dessus. */
export function descriptionDeLAffiche(oeuvre, { dit, motif }) {
  const bouge = motif === null ? [] : [MOTIFS[motif], ...(estAncienne(oeuvre) ? ['bandes d’un film ancien'] : [])];
  return `Affiche dessinée par le site : ${[dit, ...bouge].join(' ; ')}.`;
}

let guetteur = null;

/**
 * N'anime que ce qui est à l'écran : l'affiche reçoit la classe `a-l-ecran` quand elle s'y montre, et la rend quand elle en sort.
 * Sans IntersectionObserver, seul le survol anime.
 */
export function surveiller(noeud) {
  if (typeof IntersectionObserver !== 'function') {
    return noeud;
  }
  guetteur ??= new IntersectionObserver((vues) => {
    for (const { target, isIntersecting } of vues) {
      target.classList.toggle('a-l-ecran', isIntersecting);
    }
  });
  guetteur.observe(noeud);
  return noeud;
}
