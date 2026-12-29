// Ce que l'éditeur doit comprendre du noyau et du dessin, et les fautes qu'il doit souligner. Ce fichier n'est jamais joué : l'outil
// outils/verifier-types.js le fait lire par TypeScript, qui exige une faute sous chaque « @ts-expect-error » et aucune
// ailleurs. Une faute qui ne serait plus vue serait donc signalée, elle aussi.

import { passerPar, tracerCourbes } from '../../graphique/courbes.js';
import { preference, visible } from '../../graphique/ecran.js';
import { hasard } from '../../graphique/hasard.js';
import { animer, suivre } from '../../graphique/images.js';
import { appliquer, composer, deplacement, rotation } from '../../graphique/maths.js';
import { peindre, teintes } from '../../graphique/toile.js';
import {
  REGLES, creerGabarits, derive, ecouter, effet, el, lier, liste, lot, nettoyage, nombreDeLecteurs, portee, sansSuivre, scene, si, signal,
} from '../../noyau/noyau.js';
import { svg } from '../../noyau/svg.js';

/** @typedef {{ id: number, titre: string, note: number | null }} Film */

// ---------------------------------------------------------------------------------------------------------------
// Les signaux gardent le type de leur valeur, de bout en bout.

/** @type {import('../../noyau/noyau.js').Ecriture<string>} */
const texte = signal('');
const films = signal(/** @type {Film[]} */ ([]));
const choisi = signal(/** @type {Film | null} */ (null));

/** @type {string} */
export const lu = texte.lire();
/** @type {string | undefined} */
export const titre = choisi.regarder()?.titre;
texte.modifier((t) => t.toUpperCase());

// @ts-expect-error un signal de texte n'accepte pas un nombre
texte.ecrire(3);
// @ts-expect-error « value » n'existe pas : on écrit « .lire() »
export const oubli = texte.value;
// @ts-expect-error un signal dans un calcul : il manque « .lire() »
export const calcul = signal(1) * 2;

const bons = derive(() => films.lire().filter((f) => (f.note ?? 0) > 7));
/** @type {number} */
export const combien = bons.lire().length;
// @ts-expect-error un dérivé ne s'écrit pas
bons.ecrire([]);

/** @type {number} */
export const rendu = lot(() => 3);
/** @type {string} */
export const regarde = sansSuivre(() => texte.lire());
/** @type {number} */
export const lecteurs = nombreDeLecteurs(bons);

// ---------------------------------------------------------------------------------------------------------------
// Les gabarits : l'élément rendu a son vrai type, les trous sont fixes ou liés, l'événement a le sien.

/** @type {HTMLInputElement} */
export const champ = el('input', { type: 'search', valeur: texte, coche: false, 'aria-label': 'Chercher' });

export const bouton = el('button', {
  type: 'button',
  classe: () => (choisi.lire() ? 'actif' : null),
  disabled: () => films.lire().length === 0,
  ecouter: { click: (evenement) => evenement.preventDefault(), keydown: (evenement) => texte.ecrire(evenement.key) },
}, ['Voir ', () => films.lire().length, ' ', el('b', { texte }), null, false]);

el('input', { ecouter: { input: (evenement) => texte.ecrire(evenement.currentTarget.value) } });
// @ts-expect-error un paragraphe n'a pas de « value »
el('p', { ecouter: { input: (evenement) => texte.ecrire(evenement.currentTarget.value) } });
// @ts-expect-error les propriétés viennent avant les enfants
el('p', 'Bonjour');
// @ts-expect-error un élément qui n'existe pas
el('paragraphe');
// @ts-expect-error un script ne se crée pas
el('script');
// @ts-expect-error l'événement s'écrit « click », sans « on »
el('button', { ecouter: { onclick: () => {} } });
// @ts-expect-error un texte n'est pas un objet
el('p', { texte: { a: 1 } });
// @ts-expect-error un nœud n'est pas un texte
el('p', { texte: el('b') });
// @ts-expect-error un objet, même au fond des enfants, n'est pas un enfant
el('p', {}, ['a', ['b', [{ a: 1 }]]]);
// @ts-expect-error une fonction ne rend pas un nœud : on passe par si() ou liste()
el('p', {}, () => el('b'));

export const morceau = el('ul', {}, liste(films, {
  cle: (film) => film.id,
  rendre: (film, rang) => el('li', { texte: () => `${rang.lire() + 1}. ${film.lire().titre}` }),
  reserve: 10,
}));
// @ts-expect-error liste() a besoin de « rendre »
liste(films);
// @ts-expect-error une ligne est un élément, pas un texte
liste(films, { rendre: (film) => film.lire().titre });
// @ts-expect-error la clé se prend sur un film, qui n'a pas de « numero »
liste(films, { cle: (film) => film.numero, rendre: () => el('li') });

export const choix = el('div', {}, [si(choisi, () => el('p'), () => el('i')), si(() => texte.lire() !== '', () => el('p'))]);
// @ts-expect-error si() attend des fonctions
si(choisi, el('p'));

// ---------------------------------------------------------------------------------------------------------------
// La page déjà écrite, les portées, la scène.

export const { valeur: montrer, liberer } = portee(() => {
  lier(document.getElementById('titre'), { texte });
  lier(document.querySelector('a'), { href: '#/' }).focus();
  ecouter(window, { hashchange: () => {}, 'mon-evenement': (evenement) => evenement.detail });
  effet(() => {
    const n = setInterval(() => {}, texte.lire().length);
    nettoyage(() => clearInterval(n));
  });
  return scene(document.getElementById('vue'));
});

/** @type {() => Promise<Film[]>} */
const charger = async () => [];
export const enPlace = montrer(charger, (recus) => el('p', { texte: recus[0].titre }), (erreur) => el('p', { texte: String(erreur) }));
// @ts-expect-error les données ont leur type : un film n'a pas de « numero »
montrer(charger, (recus) => el('p', { texte: recus[0].numero }));
liberer();

const fr = creerGabarits({ href: (adresse) => adresse.startsWith('#/'), type: ['button'] }, (t) => t.replaceAll(' :', '\u00a0:'));
/** @type {HTMLAnchorElement} */
export const lien = fr.el('a', { href: '#/' });
// @ts-expect-error une règle est une liste, un motif ou une fonction
creerGabarits({ href: 3 });
export const indulgent = creerGabarits({ ...REGLES, class: /^[a-z -]*$/ }, undefined, (nom, valeur, noeud) => {
  noeud.classList.add('refusee');
  return nom === 'title' ? valeur.trim() : null;
});
// @ts-expect-error la valeur refusée est toujours un texte
creerGabarits(REGLES, undefined, (nom, valeur) => valeur.toFixed(2));
// @ts-expect-error la table du noyau ne se change pas : un site en fait la sienne
REGLES.href = ['#/'];

/** @type {SVGElement} */
export const cadran = svg('g', { transform: () => `rotate(${films.lire().length})` }, svg('circle', { r: 3 }));
// @ts-expect-error un dessin ne contient pas de HTML
svg('div');

// ---------------------------------------------------------------------------------------------------------------
// Le dessin : des points à deux nombres, des matrices à six, un vrai pinceau.

/** @type {readonly [number, number]} */
export const ou = appliquer(composer(deplacement(10, 0), rotation(1)), [1, 2]);
// @ts-expect-error un point a deux nombres
appliquer(deplacement(1, 2), [1, 2, 3]);
/** @type {string} */
export const trace = tracerCourbes(passerPar([[0, 0], [10, 20], [30, 5]]));
/** @type {string} */
export const carte = hasard(3).choix(['as', 'roi']);
// @ts-expect-error la graine est un nombre ; d'un texte, on prend l'empreinte
hasard('2026-12-22');

export const { valeur: hauteur } = portee(() => {
  const toile = el('canvas', { 'aria-label': 'Une courbe' });
  const vitesse = signal(0);
  const teinte = teintes(document.documentElement, preference('(prefers-color-scheme: dark)'));
  peindre(toile, (pinceau, largeur) => {
    pinceau.fillStyle = teinte('encre');
    pinceau.fillRect(0, 0, largeur, vitesse.lire());
    // @ts-expect-error une faute de frappe sur le pinceau
    pinceau.fillRectangle(0, 0, 1, 1);
  });
  // @ts-expect-error on ne peint que dans une toile
  peindre(el('div'), () => {});
  animer(visible(toile), (duree) => vitesse.modifier((v) => v + duree), { cadence: 30 });
  // @ts-expect-error un ressort suit un nombre
  suivre(signal('vite'));
  return suivre(vitesse, { raideur: 200 });
});
/** @type {number} */
export const enCeMoment = hauteur.lire();
