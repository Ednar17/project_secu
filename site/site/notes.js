// Calcul des notes : un module sans DOM et sans dépendance extérieure, chargé par la page et par les essais
// (`node --test`). Chaque formule est expliquée en clair sur la page « Le barème » du site.
// Les règles d'une critique (échelle, critères, contrôle du texte) vivent dans regles.js, le module pur partagé
// avec un futur serveur ; elles sont reprises ici telles quelles pour la page.

import { additionner, dixCompteurs, jourDe, parJour, totaux } from './compteurs.js';
import { estPendant, rafales } from './rafales.js';
import { CRITERES, NOTE_MAX, NOTE_MIN } from './regles.js';

export {
  CRITERES, LONGUEUR_MAX, LONGUEUR_MIN, NOTE_MAX, NOTE_MIN, POINTS, POINT_MAX, POINT_MIN, estNote, longueur,
  longueurUtile, normaliserTexte, validerCritique,
} from './regles.js';

/**
 * Le poids de l'a priori de la note pondérée : tout se passe comme si chaque œuvre recevait d'avance
 * POIDS_A_PRIORI notes égales à la moyenne générale. À régler quand il y aura de vrais volumes.
 */
export const POIDS_A_PRIORI = 5;

/** La moyenne générale quand il n'existe encore aucune critique : le milieu de l'échelle. */
export const NOTE_NEUTRE = (NOTE_MIN + NOTE_MAX) / 2;

/**
 * La largeur de la fourchette d'une note, en écarts types de chaque côté : 1,645 pour neuf chances sur dix (une sur
 * vingt de finir plus haut, une sur vingt de finir plus bas).
 */
export const ECARTS_DE_LA_FOURCHETTE = 1.645;

/**
 * Entre deux œuvres, les chances que l'ordre des notes soit le bon : sous le premier seuil, elles sont trop proches
 * pour les départager ; à partir du second, la première est devant ; entre les deux, elle a l'avantage.
 */
export const SEUILS_D_AVANCE = Object.freeze({ avantage: 0.65, devant: 0.9 });

/** Seuils de la fiabilité affichée à côté d'une note : selon le nombre de critiques. */
export const SEUILS_DE_FIABILITE = Object.freeze({ provisoire: 1, aConfirmer: 5, solide: 20 });

/** Seuils du désaccord, en points d'écart entre deux critiques : partagés à partir de 1,5, opposés à partir de 3. */
export const SEUILS_DE_DESACCORD = Object.freeze({ partages: 1.5, opposes: 3 });

/** Entre deux œuvres, l'écart sur un critère, en points sur 10, à partir duquel on dit qu'il les sépare. */
export const SEUIL_D_ECART = 1;

/** Vrai si deux moyennes, telles qu'elles s'affichent (une décimale), s'écartent assez pour qu'on le dise. */
export function estUnEcart(a, b) {
  const dixiemes = (x) => Math.round(x * 10);
  return Math.abs(dixiemes(a) - dixiemes(b)) >= SEUIL_D_ECART * 10;
}

/**
 * Lit un entier tapé dans un formulaire : des chiffres seulement, sans signe, espace, zéro en tête ni décimale.
 * Rend NaN pour tout le reste (« 08 », « 8.0 », « 1e1 », « 8 », « »).
 */
export function entierDepuisSaisie(s) {
  if (typeof s !== 'string' || !/^(?:0|[1-9][0-9]{0,8})$/.test(s)) {
    return NaN;
  }
  return Number(s);
}

// Les calculs partent des dix compteurs d'une répartition (l'indice 0 pour la note 1, l'indice 9 pour la note 10),
// jamais de la liste des critiques : un serveur qui tient ces compteurs peut refaire chaque chiffre.

/** Moyenne simple d'un nombre de notes et de leur somme, ou null sans aucune note. */
function diviser({ nombre, somme }) {
  return nombre === 0 ? null : somme / nombre;
}

/** Moyenne simple, ou null sans aucune note. */
export function moyenne(compte) {
  return diviser(totaux(compte));
}

/** La somme des écarts |i - j| entre les paires de notes, chacune comptée poids[i] × poids[j] fois. */
function ecartsEntrePaires(poids) {
  let somme = 0;
  for (let i = 0; i < poids.length; i += 1) {
    for (let j = i + 1; j < poids.length; j += 1) {
      somme += poids[i] * poids[j] * (j - i);
    }
  }
  return somme;
}

/**
 * Le désaccord : de combien de points deux critiques d'une œuvre, prises au hasard, s'écartent en moyenne (la
 * différence moyenne de Gini). 0 quand tout le monde met la même note ; il sépare 7, 7, 7, 7 de 10, 10, 4, 4, que la
 * moyenne confond. null avec moins de deux notes.
 */
export function desaccord(compte) {
  const { nombre } = totaux(compte);
  return nombre < 2 ? null : ecartsEntrePaires(compte) / ((nombre * (nombre - 1)) / 2);
}

/** Le désaccord en deux mots, d'après l'écart tel qu'il s'affiche (une décimale). */
export function direLeDesaccord(ecart) {
  const affiche = Math.round(ecart * 10) / 10;
  if (affiche < SEUILS_DE_DESACCORD.partages) {
    return 'avis proches';
  }
  return affiche < SEUILS_DE_DESACCORD.opposes ? 'avis partagés' : 'avis opposés';
}

/**
 * Note pondérée (moyenne bayésienne) : (poids × aPriori + somme des notes) / (poids + nombre de notes).
 * Peu de notes : le résultat reste près de l'a priori ; beaucoup de notes : il rejoint la moyenne simple.
 * Rend null sans aucune note (on n'affiche pas de note pour une œuvre que personne n'a notée).
 */
export function moyennePonderee(compte, aPriori, poids = POIDS_A_PRIORI) {
  return ponderer(totaux(compte), aPriori, poids);
}

/** Le même calcul, depuis un nombre de notes et leur somme : la note d'une œuvre, ou l'un de ses critères. */
function ponderer({ nombre, somme }, aPriori, poids) {
  if (!(Number.isFinite(aPriori) && aPriori >= NOTE_MIN && aPriori <= NOTE_MAX)) {
    throw new RangeError('L’a priori doit être dans l’échelle.');
  }
  if (!(Number.isFinite(poids) && poids >= 0)) {
    throw new RangeError('Le poids de l’a priori doit être positif ou nul.');
  }
  return nombre === 0 ? null : (poids * aPriori + somme) / (poids + nombre);
}

function horodatage(critique) {
  const t = typeof critique.date === 'string' ? Date.parse(critique.date) : NaN;
  return Number.isNaN(t) ? -Infinity : t;
}

/**
 * Une seule critique par compte et par œuvre, même si la source en livre plusieurs (le langage n'a pas encore de
 * contrainte d'unicité) : on garde la plus récente ; à date égale ou absente, la dernière reçue. L'ordre d'arrivée
 * des critiques gardées est conservé.
 */
export function dedoublonner(critiques) {
  const gardees = new Map();
  critiques.forEach((c, rang) => {
    const cle = JSON.stringify([c.oeuvre, c.auteur]);
    const deja = gardees.get(cle);
    if (deja === undefined || horodatage(c) >= horodatage(deja.critique)) {
      gardees.set(cle, { critique: c, rang });
    }
  });
  return [...gardees.values()].sort((a, b) => a.rang - b.rang).map((x) => x.critique);
}

/**
 * Les comptes d'une œuvre, depuis ses compteurs par jour : ses rafales, le compteur des critiques retenues, et celui
 * de toutes (le même sans rafale).
 */
function tenirLesComptes(jours) {
  const periodes = rafales(jours);
  const tout = additionner(jours);
  return { periodes, tout,
    retenu: periodes.length === 0 ? tout : additionner(jours.filter((j) => !estPendant(periodes, j.jour))) };
}

/** Les comptes de chaque œuvre critiquée, par identifiant ; une critique par compte et par œuvre. */
function comptesParOeuvre(critiques) {
  const parOeuvre = new Map();
  for (const c of dedoublonner(critiques)) {
    // On ajoute au tableau de l'œuvre : le recopier à chaque critique coûterait le carré de leur nombre.
    if (!parOeuvre.has(c.oeuvre)) {
      parOeuvre.set(c.oeuvre, []);
    }
    parOeuvre.get(c.oeuvre).push(c);
  }
  return new Map([...parOeuvre].map(([id, siennes]) => [id, tenirLesComptes(parJour(siennes))]));
}

function aPrioriDesComptes(comptes) {
  const { notes, criteres } = additionner([...comptes.values()].map((c) => c.retenu));
  const { nombre } = totaux(notes);
  return {
    aPriori: moyenne(notes) ?? NOTE_NEUTRE,
    parts: notes.map((n) => (nombre === 0 ? 1 / notes.length : n / nombre)),
    parCritere: Object.fromEntries(CRITERES.map(({ cle }) => [cle, diviser(criteres[cle]) ?? NOTE_NEUTRE])),
  };
}

/**
 * Ce que le site sait avant toute critique d'une œuvre : la moyenne générale (`aPriori`) et la répartition de
 * toutes les notes, en dix parts dont la somme fait 1 (`parts`). La moyenne de cette répartition est la moyenne
 * générale : la note et sa fourchette partent du même a priori. Sans aucune critique, les dix notes sont à égalité.
 * `parCritere` est la moyenne de chaque critère, chez ceux qui l'ont noté : l'a priori d'un rangement par critère.
 * Une rafale contre une œuvre n'y entre pas : elle ne déplace donc pas la note des autres.
 */
export function aPrioriDuSite(critiques) {
  return aPrioriDesComptes(comptesParOeuvre(critiques));
}

function verifierParts(parts) {
  const juste = Array.isArray(parts) && parts.length === NOTE_MAX - NOTE_MIN + 1
    && parts.every((p) => Number.isFinite(p) && p >= 0) && Math.abs(parts.reduce((s, p) => s + p, 0) - 1) < 1e-9;
  if (!juste) {
    throw new RangeError('Dix parts positives, dont la somme fait 1, sont attendues.');
  }
}

/**
 * Ce qu'on sait de la note où une œuvre finirait si beaucoup d'autres critiques arrivaient du même public : son centre
 * (la note pondérée) et son écart type. Même a priori que la note : les `poids` notes d'avance se répartissent comme
 * celles du site (loi de Dirichlet), et la note est la moyenne du mélange ; sa variance est celle des notes du mélange,
 * divisée par leur nombre plus un. Rend null sans aucune note.
 */
function loiDeLaNote(compte, parts, poids) {
  verifierParts(parts);
  if (!(Number.isFinite(poids) && poids >= 0)) {
    throw new RangeError('Le poids de l’a priori doit être positif ou nul.');
  }
  const { nombre } = totaux(compte);
  if (nombre === 0) {
    return null;
  }
  const total = poids + nombre;
  let premier = 0;
  let second = 0;
  compte.forEach((n, i) => {
    const note = i + NOTE_MIN;
    const part = (poids * parts[i] + n) / total;
    premier += part * note;
    second += part * note * note;
  });
  return { centre: premier, ecartType: Math.sqrt(Math.max(0, second - premier * premier) / (total + 1)) };
}

/**
 * La fourchette d'une note : où elle finirait, neuf chances sur dix. C'est l'intervalle de crédibilité de la note
 * pondérée ; il prend une loi normale de même variance (à un dixième de point près sur les données de démonstration),
 * et reste dans l'échelle.
 *
 * Trois notes identiques ne donnent donc pas une fourchette nulle : trois critiques d'accord ne sont que trois
 * critiques. Rend null sans aucune note.
 */
export function fourchetteDeLaNote(compte, parts, poids = POIDS_A_PRIORI) {
  const loi = loiDeLaNote(compte, parts, poids);
  if (loi === null) {
    return null;
  }
  const demi = ECARTS_DE_LA_FOURCHETTE * loi.ecartType;
  return { bas: Math.max(NOTE_MIN, loi.centre - demi), haut: Math.min(NOTE_MAX, loi.centre + demi) };
}

/** La part d'une loi normale centrée réduite sous `x` (Abramowitz et Stegun, 7.1.26 : erreur sous 2 × 10⁻⁷). */
function partSous(x) {
  const z = Math.abs(x) / Math.SQRT2;
  const t = 1 / (1 + 0.3275911 * z);
  const queue = t * (0.254829592 + t * (-0.284496736 + t * (1.421413741 + t * (-1.453152027 + t * 1.061405429))))
    * Math.exp(-z * z);
  return x < 0 ? queue / 2 : 1 - queue / 2;
}

/**
 * Les chances que l'œuvre du résumé `a` finisse au-dessus de celle du résumé `b`, si beaucoup d'autres critiques
 * arrivaient du même public : une demie à égalité. Deux fourchettes qui se recouvrent ne disent pas « égalité » : c'est
 * l'écart entre les deux notes qu'il faut juger, avec sa propre incertitude (la racine de la somme des carrés des deux).
 * Rend null si l'une des deux œuvres n'a pas de note.
 */
export function chancesDevant(a, b) {
  if (a.ecartType === null || b.ecartType === null) {
    return null;
  }
  const ecartType = Math.hypot(a.ecartType, b.ecartType);
  return ecartType === 0 ? 0.5 : partSous((a.ponderee - b.ponderee) / ecartType);
}

/**
 * Départage deux œuvres d'après leurs résumés : { verdict, chances, tete }. `chances` : que l'ordre des notes soit le
 * bon ; `verdict` : « proches », « avantage » ou « devant » (SEUILS_D_AVANCE) ; `tete` : le résumé de la première, ou
 * null quand elles sont trop proches. Rend null si l'une des deux œuvres n'a pas de note.
 */
export function departager(a, b) {
  const chancesDeA = chancesDevant(a, b);
  if (chancesDeA === null) {
    return null;
  }
  const chances = Math.max(chancesDeA, 1 - chancesDeA);
  const verdict = direLAvance(chances);
  return { verdict, chances, tete: verdict === 'proches' ? null : chancesDeA >= 0.5 ? a : b };
}

/** Ce que valent ces chances, d'après SEUILS_D_AVANCE. */
export function direLAvance(chances) {
  if (chances < SEUILS_D_AVANCE.avantage) {
    return 'proches';
  }
  return chances < SEUILS_D_AVANCE.devant ? 'avantage' : 'devant';
}

/** Des chances, en toutes lettres : « 7 chances sur 10 » se comprend mieux que « 68,3 % ». Jamais 10 sur 10. */
export function direLesChances(p) {
  const surDix = Math.round(p * 10);
  return surDix >= 10 ? 'plus de 9 chances sur 10' : `${surDix} chances sur 10`;
}

/**
 * Le désaccord qui sert à trier : le même écart, sur le mélange des notes de l'œuvre et des `poids` notes d'avance,
 * réparties comme celles du site. Comme pour la note, deux critiques opposées ne suffisent donc pas à passer devant
 * quarante critiques qui se partagent. null avec moins de deux notes.
 */
export function desaccordPondere(compte, parts, poids = POIDS_A_PRIORI) {
  verifierParts(parts);
  const { nombre } = totaux(compte);
  return nombre < 2 ? null
    : 2 * ecartsEntrePaires(compte.map((n, i) => (poids * parts[i] + n) / (poids + nombre)));
}

/**
 * La demi-fourchette d'une œuvre qui aurait `nombre` critiques réparties comme toutes celles du site : ce que la
 * page « Le barème » montre pour dire combien de critiques il faut avant de croire une décimale.
 */
export function demiFourchetteAttendue(nombre, parts, poids = POIDS_A_PRIORI) {
  verifierParts(parts);
  const premier = parts.reduce((s, p, i) => s + p * (i + NOTE_MIN), 0);
  const variance = parts.reduce((s, p, i) => s + p * (i + NOTE_MIN - premier) ** 2, 0);
  return ECARTS_DE_LA_FOURCHETTE * Math.sqrt(variance / (poids + nombre + 1));
}

/**
 * Le pour et le contre, face à face : les points des critiques qui ne révèlent rien de l'intrigue. Le pour va des
 * critiques les plus enthousiastes aux plus sévères, le contre dans l'autre sens ; à note égale, la plus récente
 * d'abord. `masques` compte, dans chaque camp, les points des critiques qui divulgâchent : on dit qu'ils existent,
 * jamais ce qu'ils disent. Rend { pour: { points: [critique…], masques }, contre: … }.
 */
export function pourEtContre(critiques) {
  const uniques = dedoublonner(critiques);
  const camp = (cle, sens) => {
    const avec = uniques.filter((c) => typeof c[cle] === 'string' && c[cle] !== '');
    return {
      points: avec.filter((c) => !c.divulgache)
        .sort((a, b) => sens * (b.note - a.note) || horodatage(b) - horodatage(a)),
      masques: avec.filter((c) => c.divulgache).length,
    };
  };
  return { pour: camp('pour', 1), contre: camp('contre', -1) };
}

/**
 * Ce que chaque compte a l'habitude de donner : une Map, par auteur, de { nombre, moyenne }. Un 7 ne dit pas la même
 * chose de quelqu'un qui met 9 à tout et de quelqu'un qui met rarement plus de 6.
 */
export function habitudes(critiques) {
  const parAuteur = new Map();
  for (const { auteur, note } of dedoublonner(critiques)) {
    const { nombre, somme } = parAuteur.get(auteur) ?? { nombre: 0, somme: 0 };
    parAuteur.set(auteur, { nombre: nombre + 1, somme: somme + note });
  }
  return new Map([...parAuteur].map(([auteur, { nombre, somme }]) => [auteur, { nombre, moyenne: somme / nombre }]));
}

/**
 * Pour une série de `saisons` saisons : ceux qui ont tout vu et ceux qui se sont arrêtés avant, { tout, avant }, chacun
 * { nombre, moyenne }. null s'il n'y a pas les deux.
 */
export function selonLAvancement(critiques, saisons) {
  const groupe = (notes) => ({ nombre: notes.length, moyenne: moyenne(dixCompteurs(notes)) });
  const notesDe = (condition) => critiques.filter((c) => c.saison && condition(c.saison)).map((c) => c.note);
  const [tout, avant] = [groupe(notesDe((s) => s >= saisons)), groupe(notesDe((s) => s < saisons))];
  return tout.nombre === 0 || avant.nombre === 0 ? null : { tout, avant };
}

/** La fiabilité d'une note, selon le nombre de critiques : un code et une phrase. */
export function fiabilite(nombre) {
  if (!Number.isInteger(nombre) || nombre < 0) {
    throw new RangeError('Un nombre de critiques est attendu.');
  }
  if (nombre < SEUILS_DE_FIABILITE.provisoire) {
    return { code: 'aucune', texte: 'aucune critique' };
  }
  if (nombre < SEUILS_DE_FIABILITE.aConfirmer) {
    return { code: 'provisoire', texte: `note provisoire : moins de ${SEUILS_DE_FIABILITE.aConfirmer} critiques` };
  }
  if (nombre < SEUILS_DE_FIABILITE.solide) {
    return { code: 'a-confirmer', texte: `note à confirmer : moins de ${SEUILS_DE_FIABILITE.solide} critiques` };
  }
  return { code: 'solide', texte: `note solide : ${SEUILS_DE_FIABILITE.solide} critiques ou plus` };
}

/**
 * Tout ce qu'une fiche affiche, pour les critiques d'UNE œuvre : nombre, moyenne, désaccord (et celui qui sert à
 * trier), note pondérée, sa fourchette et son écart type (pour comparer deux œuvres), les nombres de son calcul
 * (`calcul`, pour l'expliquer), répartition, critères (moyenne et nombre de ceux qui les ont notés, et la moyenne
 * pondérée qui sert à trier) et fiabilité. `aPriori`, `parts` et `parCritere` viennent de tout le site (aPrioriDuSite) ;
 * sans `parts`, ni fourchette, ni comparaison, ni tri par désaccord ; sans `parCritere`, pas de tri par critère.
 *
 * Les critiques des `rafales` (rafales.js) ne comptent dans aucun de ces chiffres ; `avecTout` dit alors le nombre de
 * toutes les critiques et la note qu'elles donneraient, null sans rafale.
 */
export function resumer(critiques, options = {}) {
  return resumerLesJours(parJour(dedoublonner(critiques)), options);
}

/** Le même résumé, depuis les seuls compteurs par jour (compteurs.js) : ce qu'un serveur tiendra au fil de l'eau. */
export function resumerLesJours(jours, options = {}) {
  return resumerLesComptes(tenirLesComptes(jours), options);
}

/** Vrai si une critique est arrivée pendant une rafale de son œuvre : elle se lit, et ne compte pas. */
export function estMiseDeCote(critique, resume) {
  return estPendant(resume.rafales, jourDe(critique));
}

function resumerLesComptes({ periodes, retenu, tout },
  { aPriori = NOTE_NEUTRE, poids = POIDS_A_PRIORI, parts = null, parCritere = null } = {}) {
  const { notes, criteres } = retenu;
  const { nombre, somme } = totaux(notes);
  return {
    nombre,
    moyenne: moyenne(notes),
    desaccord: desaccord(notes),
    desaccordPondere: parts === null ? null : desaccordPondere(notes, parts, poids),
    ponderee: moyennePonderee(notes, aPriori, poids),
    fourchette: parts === null ? null : fourchetteDeLaNote(notes, parts, poids),
    ecartType: parts === null ? null : loiDeLaNote(notes, parts, poids)?.ecartType ?? null,
    calcul: { poids, aPriori, somme, partDesCritiques: nombre === 0 ? 0 : nombre / (poids + nombre) },
    distribution: notes,
    criteres: Object.fromEntries(CRITERES.map(({ cle }) => [cle, {
      moyenne: diviser(criteres[cle]),
      nombre: criteres[cle].nombre,
      ponderee: parCritere === null ? null : ponderer(criteres[cle], parCritere[cle], poids),
    }])),
    fiabilite: fiabilite(nombre),
    rafales: periodes,
    avecTout: periodes.length === 0 ? null
      : { nombre: totaux(tout.notes).nombre, ponderee: moyennePonderee(tout.notes, aPriori, poids) },
  };
}

function comparerTitres(a, b) {
  return a.oeuvre.titre.localeCompare(b.oeuvre.titre, 'fr') || a.oeuvre.id.localeCompare(b.oeuvre.id);
}

/**
 * Ordre « mieux notés » : la note pondérée décroissante, puis le plus de critiques, puis le titre ;
 * les œuvres sans critique à la fin.
 */
export function comparerParNote(a, b) {
  const pa = a.resume.ponderee;
  const pb = b.resume.ponderee;
  if (pa === null || pb === null) {
    if (pa === null && pb === null) {
      return comparerTitres(a, b);
    }
    return pa === null ? 1 : -1;
  }
  if (pb !== pa) {
    return pb - pa;
  }
  if (b.resume.nombre !== a.resume.nombre) {
    return b.resume.nombre - a.resume.nombre;
  }
  return comparerTitres(a, b);
}

/**
 * Le classement du site : chaque œuvre avec son résumé, les notes de tout le site servant d'a priori, dans l'ordre
 * comparerParNote. Une critique d'une œuvre absente du catalogue est ignorée pour l'œuvre, mais compte dans la
 * moyenne générale.
 */
export function classer(oeuvres, critiques, { poids = POIDS_A_PRIORI } = {}) {
  const comptes = comptesParOeuvre(critiques);
  const site = { ...aPrioriDesComptes(comptes), poids };
  return oeuvres
    .map((oeuvre) => ({ oeuvre, resume: resumerLesComptes(comptes.get(oeuvre.id) ?? tenirLesComptes([]), site) }))
    .sort(comparerParNote);
}

/** Écrit une note à la française, une décimale (ou deux) : 7,4 ; un tiret quand il n'y a rien à écrire. */
export function formaterNote(x, decimales = 1) {
  if (x === null || x === undefined || !Number.isFinite(x)) {
    return '—';
  }
  const echelle = 10 ** decimales;
  return (Math.round(x * echelle) / echelle).toFixed(decimales).replace('.', ',');
}

/**
 * Le rang de chaque élément d'un classement, d'après la note telle qu'elle s'affiche (une décimale) : même note
 * affichée, même rang, et le suivant saute d'autant (1, 1, 1, 4). Un centième de point, que personne ne voit et
 * que la fourchette dépasse de loin, ne départage donc personne. Rend null pour une œuvre sans note.
 */
export function rangsAffiches(classement) {
  const parNote = new Map();
  const affichees = classement.map((x, i) => {
    const note = x.resume.ponderee === null ? null : formaterNote(x.resume.ponderee);
    const groupe = parNote.get(note) ?? { rang: i + 1, nombre: 0 };
    groupe.nombre += 1;
    parNote.set(note, groupe);
    return note;
  });
  return affichees.map((note) => (note === null ? null
    : { rang: parNote.get(note).rang, exAequo: parNote.get(note).nombre > 1 }));
}

/**
 * Combien d'œuvres notées, derrière la première d'un classement, pourraient encore passer devant elle : celles dont
 * la fourchette monte jusqu'à sa note.
 */
export function aPorteeDeLaTete(classement) {
  const [tete, ...suite] = classement.filter((x) => x.resume.ponderee !== null);
  return suite.filter((x) => x.resume.fourchette !== null && x.resume.fourchette.haut >= tete.resume.ponderee).length;
}
