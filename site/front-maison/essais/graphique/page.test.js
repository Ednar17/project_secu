// Ce qui, dans graphique/, touche la page : la boucle d'images, l'écran, la toile. L'essai tient la manette du temps.
import { afterEach, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';

import { couleurCalculee, densite, mouvement, preference, taille, visible } from '../../graphique/ecran.js';
import { animer, suivre } from '../../graphique/images.js';
import { peindre, teintes } from '../../graphique/toile.js';
import { el, lot, nombreDeLecteurs, portee as ouvrirUnePortee, signal } from '../../noyau/noyau.js';
import { creerFauxDom } from '../../outils/faux-dom.js';
import { installerUnFauxEcran } from '../../outils/faux-ecran.js';
import { creerPinceau } from '../../outils/faux-pinceau.js';

let dom = null;
let ecran = null;
let retirerLeDom = null;
let ouvertes = [];

/** Une portée que la fin de l'essai libère, même s'il échoue : la boucle est commune à toute la page, donc à tous les essais. */
const portee = (action) => {
  const ouverte = ouvrirUnePortee(action);
  ouvertes.push(ouverte);
  return ouverte;
};

beforeEach(() => {
  dom = creerFauxDom({ creerPinceau, styles: true });
  retirerLeDom = dom.installer();
  ecran = installerUnFauxEcran({ densite: 2 });
  mouvement.ecrire(true);
});

afterEach(() => {
  ouvertes.forEach(({ liberer }) => liberer());
  ouvertes = [];
  ecran.passer(1);
  ecran.retirer();
  retirerLeDom();
});

const proche = (a, b, quoi, ecart = 1e-9) => assert.ok(Math.abs(a - b) <= ecart, `${quoi} : ${a}, attendu ${b}`);

// ---------------------------------------------------------------------------------------------------------------
// La boucle

test('animer : une seule demande au navigateur pour dix animations, et plus aucune quand rien ne bouge', () => {
  const marche = signal(false);
  const passages = Array(10).fill(0);
  const { liberer } = portee(() => passages.forEach((_, i) => animer(marche, () => { passages[i] += 1; })));
  assert.equal(ecran.demandes(), 0, 'rien ne bouge : la page dort');
  marche.ecrire(true);
  assert.equal(ecran.demandes(), 1, 'une demande, pas dix');
  assert.equal(ecran.passer(4), 4);
  assert.deepEqual(passages, Array(10).fill(4));
  marche.ecrire(false);
  ecran.passer(1);
  assert.deepEqual([ecran.demandes(), ecran.passer(20)], [0, 0], 'la page se rendort');
  assert.deepEqual(passages, Array(10).fill(4));
  marche.ecrire(true);
  liberer();
  ecran.passer(1);
  assert.deepEqual([ecran.demandes(), nombreDeLecteurs(marche), passages[0]], [0, 0, 4], 'et la portée libérée emporte tout');
});

test('animer : la durée de l’image en secondes ; ni saut après une pause, ni durée négative', () => {
  const marche = signal(true);
  const durees = [];
  portee(() => animer(marche, (duree) => durees.push(duree)));
  ecran.passer(3, 20);
  assert.equal(durees[0], 0, 'la première image ne sait pas depuis quand');
  proche(durees[1], 0.02, 'durée');
  ecran.passer(1, 60000);
  proche(durees[3], 0.1, 'une minute dans un onglet caché ne compte que pour un dixième de seconde');
  marche.ecrire(false);
  ecran.passer(1, 5000);
  marche.ecrire(true);
  ecran.passer(1);
  assert.equal(durees[4], 0, 'on repart de là où l’on s’était arrêté');
});

test('animer : trente images par seconde au plus, si on le demande, sur un écran à 60, 90 ou 144', () => {
  for (const [cadence, attendu] of [[60, 30], [90, 30], [144, 28.8]]) {
    let [images, temps] = [0, 0];
    const { liberer } = portee(() => animer(true, (duree) => { images += 1; temps += duree; }, { cadence: 30 }));
    ecran.passer(cadence * 10 + 1, 1000 / cadence);
    proche(images, attendu * 10, `${cadence} Hz : images`, 2);
    proche(temps, 10, `${cadence} Hz : le temps, lui, avance normalement`, 0.05);
    liberer();
  }
});

test('animer : qui demande moins de mouvement est écouté ; seul l’essentiel continue', () => {
  const passages = { decor: 0, essentiel: 0 };
  portee(() => {
    animer(true, () => { passages.decor += 1; });
    animer(true, () => { passages.essentiel += 1; }, { essentiel: true });
  });
  ecran.passer(2);
  mouvement.ecrire(false);
  ecran.passer(3);
  assert.deepEqual(passages, { decor: 2, essentiel: 5 });
  mouvement.ecrire(true);
  ecran.passer(1);
  assert.deepEqual(passages, { decor: 3, essentiel: 6 });
});

test('animer : une animation qui échoue s’arrête et le dit ; les autres continuent', () => {
  const passages = [0, 0];
  portee(() => {
    animer(true, () => { passages[0] += 1; throw new Error('toile perdue'); });
    animer(true, () => { passages[1] += 1; });
  });
  assert.throws(() => ecran.passer(1), /toile perdue/);
  assert.equal(ecran.passer(3), 3);
  assert.deepEqual(passages, [1, 4], 'une erreur, pas soixante par seconde');
});

test('animer : ce qu’une image écrit se voit en une fois ; une animation arrêtée par une autre ne passe pas', () => {
  const [a, b, marche] = [signal(0), signal(0), signal(true)];
  const vus = [];
  let trop = 0;
  portee(() => {
    animer(true, () => { a.modifier((n) => n + 1); b.modifier((n) => n + 1); marche.ecrire(false); });
    animer(marche, () => { trop += 1; });
    el('p', { texte: () => { vus.push([a.lire(), b.lire()]); return ''; } });
  });
  ecran.passer(2);
  assert.deepEqual(vus, [[0, 0], [1, 1], [2, 2]], 'jamais [1, 0]');
  assert.ok(trop <= 1, `${trop} passage après l’arrêt`);
});

// ---------------------------------------------------------------------------------------------------------------
// Suivre

test('suivre : la valeur rejoint la cible comme un ressort, puis la page se rendort', () => {
  const cible = signal(0);
  const { valeur: position } = portee(() => suivre(cible));
  assert.deepEqual([position.regarder(), ecran.demandes()], [0, 0]);
  cible.ecrire(100);
  ecran.passer(8);
  const enRoute = position.regarder();
  assert.ok(enRoute > 5 && enRoute < 95, `en route : ${enRoute}`);
  assert.ok(ecran.passer(400) < 200, 'elle finit par se poser');
  assert.deepEqual([position.regarder(), ecran.demandes()], [100, 0], 'exactement sur la cible');
});

test('suivre : une cible qui change en route ne fait pas d’à-coup, et la cadence de l’écran n’y change rien', () => {
  const jouer = (cadence) => {
    const cible = signal(0);
    const { valeur: position, liberer } = portee(() => suivre(cible, { raideur: 100, amortissement: 10 }));
    cible.ecrire(100);
    // Une image pour partir, puis un dixième de seconde, puis on change d'avis.
    ecran.passer(1 + cadence / 10, 1000 / cadence);
    const [avant] = [position.regarder()];
    cible.ecrire(-50);
    ecran.passer(1, 1000 / cadence);
    const apres = position.regarder();
    ecran.passer(cadence / 10, 1000 / cadence);
    const fin = position.regarder();
    liberer();
    return { avant, apres, fin };
  };
  const [lent, vif] = [jouer(30), jouer(120)];
  proche(lent.avant, vif.avant, 'même place après un dixième de seconde', 1e-6);
  assert.ok(vif.apres > vif.avant, 'elle continue sur sa lancée avant de faire demi-tour');
  assert.ok(Math.abs(vif.apres - vif.avant) < 8, 'sans saut');
});

test('suivre : sans mouvement permis, ou vers une valeur qui n’existe pas, on y va tout de suite', () => {
  const cible = signal(1);
  const { valeur: position } = portee(() => suivre(cible));
  cible.ecrire(NaN);
  assert.deepEqual([position.regarder(), ecran.demandes()], [NaN, 0], 'NaN ne fait pas tourner la boucle sans fin');
  cible.ecrire(5);
  assert.deepEqual([position.regarder(), ecran.demandes()], [5, 0], 'et on en revient de même');
  cible.ecrire(50);
  ecran.passer(3);
  mouvement.ecrire(false);
  assert.equal(position.regarder(), 50, 'coupé en route : on arrive');
  cible.ecrire(9);
  ecran.passer(1);
  assert.deepEqual([position.regarder(), ecran.demandes()], [9, 0]);
});

// ---------------------------------------------------------------------------------------------------------------
// L'écran

test('écran : préférence, taille et visibilité sont des signaux, débranchés avec la portée', () => {
  const boite = el('div');
  const { valeur, liberer } = portee(() => ({
    calme: preference('(prefers-reduced-motion: reduce)'), place: taille(boite), vue: visible(boite),
  }));
  assert.deepEqual([valeur.calme.regarder(), valeur.place.regarder(), valeur.vue.regarder()], [false, [0, 0], false]);
  ecran.repondre('(prefers-reduced-motion: reduce)', true);
  ecran.mesurer(boite, 320, 200);
  ecran.montrer(boite);
  assert.deepEqual([valeur.calme.regarder(), valeur.place.regarder(), valeur.vue.regarder()], [true, [320, 200], true]);
  const memes = valeur.place.regarder();
  ecran.mesurer(boite, 320, 200);
  assert.equal(valeur.place.regarder(), memes, 'la même taille ne réveille personne');
  assert.equal(ecran.guetteurs(), 2);
  liberer();
  assert.equal(ecran.guetteurs(), 0);
  ecran.repondre('(prefers-reduced-motion: reduce)', false);
  assert.equal(valeur.calme.regarder(), true, 'plus personne n’écoute');
});

test('écran : la finesse suit le zoom, deux fois de suite, puis plus personne n’écoute', () => {
  const { valeur: points, liberer } = portee(() => densite());
  const vues = [points.regarder()];
  for (const zoom of [2.5, 1]) {
    ecran.zoomer(zoom);
    vues.push(points.regarder());
  }
  assert.deepEqual(vues, [2, 2.5, 1]);
  liberer();
  ecran.zoomer(3);
  assert.equal(points.regarder(), 1);
});

// ---------------------------------------------------------------------------------------------------------------
// La toile

/** Une toile dans la page, avec ce que son dessin a reçu. */
function poserUneToile(dessiner, { proprietes = { 'aria-label': 'Essai' }, reglages } = {}) {
  const toile = el('canvas', proprietes);
  dom.document.body.append(toile);
  const { liberer } = portee(() => peindre(toile, dessiner, reglages));
  return { toile, liberer };
}

test('peindre : ni hors de l’écran, ni sans place ; puis une peinture, à la finesse de l’écran', () => {
  const recus = [];
  const { toile } = poserUneToile((pinceau, largeur, hauteur) => recus.push([largeur, hauteur]));
  ecran.montrer(toile);
  ecran.passer(2);
  assert.deepEqual(recus, [], 'une toile repliée n’a pas de place');
  ecran.mesurer(toile, 300.4, 200);
  ecran.passer(2);
  assert.deepEqual([recus, toile.width, toile.height], [[[300.4, 200]], 601, 400]);
  assert.equal(ecran.demandes(), 0, 'et plus rien ne tourne');
});

test('peindre : cinquante écritures, une seule peinture, avec les dernières valeurs', () => {
  const [x, y] = [signal(0), signal(0)];
  const vus = [];
  const { toile, liberer } = poserUneToile(() => vus.push([x.lire(), y.lire()]));
  ecran.mesurer(toile, 100, 100);
  ecran.montrer(toile);
  assert.deepEqual(vus, [[0, 0]]);
  for (let k = 1; k <= 50; k += 1) {
    x.ecrire(k);
    y.ecrire(-k);
  }
  assert.deepEqual([vus.length, ecran.demandes()], [1, 1], 'on attend l’image');
  ecran.passer(1);
  assert.deepEqual(vus, [[0, 0], [50, -50]]);
  ecran.montrer(toile, false);
  x.ecrire(77);
  assert.equal(ecran.passer(3), 0, 'hors de l’écran, une écriture ne coûte rien');
  assert.equal(nombreDeLecteurs(x), 0, 'elle n’est même plus suivie');
  ecran.montrer(toile, true);
  ecran.passer(1);
  assert.deepEqual(vus[vus.length - 1], [77, -50], 'à son retour, elle est à jour');
  x.ecrire(78);
  liberer();
  ecran.passer(1);
  assert.deepEqual([vus[vus.length - 1], ecran.demandes(), ecran.guetteurs(), nombreDeLecteurs(x)], [[77, -50], 0, 0, 0]);
});

test('peindre : une toile endormie se repeint quand on zoome, et quand le navigateur a perdu puis rendu son contenu', () => {
  let peintures = 0;
  const { toile, liberer } = poserUneToile(() => { peintures += 1; }, { reglages: { finesse: 3 } });
  ecran.mesurer(toile, 100, 50);
  ecran.montrer(toile);
  assert.deepEqual([peintures, toile.width, toile.height], [1, 200, 100]);
  ecran.zoomer(2.5);
  ecran.passer(2);
  assert.deepEqual([peintures, toile.width, toile.height], [2, 250, 125], 'sinon elle resterait floue');
  toile.dispatchEvent(new Event('contextrestored'));
  ecran.passer(2);
  assert.deepEqual([peintures, ecran.demandes()], [3, 0], 'sinon elle resterait vide');
  liberer();
  toile.dispatchEvent(new Event('contextrestored'));
  ecran.zoomer(1);
  ecran.passer(2);
  assert.equal(peintures, 3);
});

test('peindre : le mouvement et sa peinture tiennent dans la même image', () => {
  const temps = signal(0);
  const vus = [];
  const { toile } = poserUneToile(() => vus.push(temps.lire()));
  ecran.mesurer(toile, 100, 100);
  ecran.montrer(toile);
  portee(() => animer(true, () => temps.modifier((n) => n + 1)));
  ecran.passer(5);
  assert.deepEqual(vus, [0, 1, 2, 3, 4, 5], 'ni image de retard, ni peinture en double');
});

test('peindre : le pinceau est rendu comme il a été trouvé, même si le dessin échoue', () => {
  const rate = signal(false);
  const { toile } = poserUneToile((pinceau) => {
    pinceau.globalAlpha = 0.2;
    pinceau.fillRect(0, 0, 10, 10);
    if (rate.lire()) {
      throw new Error('dessin raté');
    }
  });
  ecran.mesurer(toile, 50, 50);
  ecran.montrer(toile);
  const { ordres, enSuspens } = toile.releve;
  assert.deepEqual(ordres.map(([nom]) => nom),
    ['setTransform', 'clearRect', 'setTransform', 'save', 'globalAlpha =', 'fillRect', 'restore']);
  assert.deepEqual(ordres.slice(0, 3), [['setTransform', 1, 0, 0, 1, 0, 0], ['clearRect', 0, 0, 100, 100], ['setTransform', 2, 0, 0, 2, 0, 0]],
    'effacée en vrais points, puis mise à l’échelle');
  rate.ecrire(true);
  assert.throws(() => ecran.passer(1), /dessin raté/);
  assert.equal(enSuspens(), 0);
  rate.ecrire(false);
  ecran.passer(1);
  assert.equal(ordres.filter(([nom]) => nom === 'fillRect').length, 3, 'et la toile repart');
});

test('peindre : une toile muette est refusée ; un décor doit dire qu’il en est un', () => {
  const montrer = (proprietes, enfants = []) => {
    const toile = el('canvas', proprietes, enfants);
    dom.document.body.append(el('div', {}, toile));
    portee(() => peindre(toile, () => {}));
    ecran.mesurer(toile, 10, 10);
    ecran.montrer(toile);
  };
  assert.throws(() => montrer({}), /aria-label/);
  montrer({ 'aria-label': 'Une orbite' });
  montrer({ 'aria-hidden': 'true' });
  montrer({}, 'Une orbite en forme d’ellipse.');
  const decor = el('div', { 'aria-hidden': 'true' }, el('canvas'));
  dom.document.body.append(decor);
  portee(() => peindre(decor.firstChild, () => {}));
  ecran.mesurer(decor.firstChild, 10, 10);
  ecran.montrer(decor.firstChild);
});

test('teintes : lues une fois dans la feuille de style, relues quand l’apparence change', () => {
  const sombre = signal(false);
  const racine = dom.document.documentElement;
  let lectures = 0;
  const vraie = globalThis.getComputedStyle;
  globalThis.getComputedStyle = (element) => {
    lectures += 1;
    return vraie(element);
  };
  ecran.styler(racine, { '--encre': ' #112233 ' });
  const { valeur: teinte } = portee(() => teintes(racine, sombre));
  const vues = [];
  const { toile } = poserUneToile(() => vues.push([teinte('encre'), teinte('encre')]));
  ecran.mesurer(toile, 10, 10);
  ecran.montrer(toile);
  ecran.styler(racine, { '--encre': '#ddeeff' });
  lot(() => sombre.ecrire(true));
  ecran.passer(1);
  assert.deepEqual([vues, lectures], [[['#112233', '#112233'], ['#ddeeff', '#ddeeff']], 2], 'une lecture par couleur et par thème');
  assert.throws(() => teinte('absente'), /--absente/, 'une couleur oubliée se dit, elle ne peint pas en noir');
});

test('couleurCalculee : une recette est calculée par la feuille, et la touche d’essai ne reste pas', () => {
  const racine = dom.document.documentElement;
  const vraie = globalThis.getComputedStyle;
  let rendue = 'color(srgb 1 0 0.5)';
  // Le faux écran ne sait pas mélanger : il répond ce que répondrait le navigateur.
  globalThis.getComputedStyle = (element) => Object.assign(vraie(element), { color: rendue });
  ecran.styler(racine, { '--encre': 'light-dark(red, blue)', '--police': 'Bahnschrift, serif' });
  const avant = racine.childNodes.length;
  assert.equal(couleurCalculee(racine, 'encre'), '#ff0080');
  rendue = 'color(srgb none 1.2 -0.1 / 0.5)';
  assert.equal(couleurCalculee(racine, 'encre'), '#00ff0080', 'hors de l’écran, on s’arrête au bord');
  assert.equal(couleurCalculee(racine, 'police'), 'Bahnschrift, serif');
  assert.equal(couleurCalculee(racine, 'absente'), '');
  rendue = 'rgb(0, 0, 0)';
  assert.throws(() => couleurCalculee(racine, 'encre'), /--encre/);
  assert.equal(racine.childNodes.length, avant);
});
