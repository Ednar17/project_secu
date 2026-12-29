// Après un changement d'écran : où l'on regarde, où l'on en est, et ce qu'entend un lecteur d'écran.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { creerFauxDom } from '../../outils/faux-dom.js';
import { arriver, creerAnnonceur, creerPlaces } from '../../transitions/arriver.js';

function visiter(action) {
  const dom = creerFauxDom();
  const retirer = dom.installer();
  const gestes = [];
  window.scrollTo = (ou) => {
    gestes.push(ou);
    window.scrollY = ou.top;
  };
  const titre = document.createElement('h1');
  document.body.append(titre);
  const parole = titre.focus;
  titre.focus = (options) => {
    gestes.push(['focus', options]);
    parole.call(titre);
  };
  try {
    action({ dom, gestes, titre });
  } finally {
    retirer();
  }
}

test('arriver : la place d’abord, d’un coup, puis le focus, qui ne la défait pas', () => visiter(({ gestes, titre }) => {
  arriver({ place: 399, focus: titre });
  const [place, ...focus] = gestes;
  assert.deepEqual(place, { top: 399, left: 0, behavior: 'instant' });
  assert.ok(focus.length > 0 && focus.every(([, options]) => options.preventScroll), 'aucun focus ne fait défiler la page');
  assert.equal(document.activeElement, titre, 'un titre n’est pas un bouton : il reçoit quand même le focus');
  assert.equal(titre.getAttribute('tabindex'), '-1', 'sans entrer dans le chemin de la touche Tab');
}));

test('arriver : rien de demandé, rien de touché ; un élément absent n’est pas une faute', () => visiter(({ gestes }) => {
  arriver();
  arriver({ focus: null });
  arriver({ place: undefined, focus: undefined });
  assert.deepEqual(gestes, []);
}));

test('arriver : un élément qui a déjà sa place dans le chemin du clavier la garde', () => visiter(() => {
  const bouton = document.createElement('button');
  document.body.append(bouton);
  const panneau = document.createElement('section');
  panneau.setAttribute('tabindex', '0');
  document.body.append(panneau);
  arriver({ focus: bouton });
  arriver({ focus: panneau });
  assert.deepEqual([bouton.hasAttribute('tabindex'), panneau.getAttribute('tabindex'), document.activeElement === panneau], [false, '0', true]);
  // Caché, le panneau refuse le focus : ce n'est pas une raison pour le sortir du chemin.
  bouton.focus();
  panneau.focus = () => {};
  arriver({ focus: panneau });
  assert.equal(panneau.getAttribute('tabindex'), '0');
}));

test('annoncer : une zone d’état vide dès le départ, qui dit chaque nouvelle vue, même deux fois la même', () => visiter(() => {
  const annoncer = creerAnnonceur('visuellement-cache');
  const zone = document.body.querySelector('[role="status"]');
  assert.deepEqual([zone.textContent, zone.className], ['', 'visuellement-cache'], 'présente avant de parler, sinon rien n’est lu');
  annoncer('Catalogue');
  assert.equal(zone.textContent, 'Catalogue');
  annoncer('Catalogue');
  assert.notEqual(zone.textContent, 'Catalogue', 'le même texte ne se relirait pas');
  assert.equal(zone.textContent.trim(), 'Catalogue');
  annoncer('<b>Fiche</b>');
  assert.equal(zone.textContent, '<b>Fiche</b>', 'du texte, jamais du HTML');
  assert.equal(document.body.querySelectorAll('[role="status"]').length, 1);
}));

/** Un historique dont l'essai tient les boutons : `suivre()` clique un lien, `aller(-1)` revient. */
function fauxHistorique(etatDeDepart = null) {
  const entrees = [etatDeDepart];
  let rang = 0;
  return {
    scrollRestoration: 'auto',
    get state() {
      return entrees[rang];
    },
    replaceState(etat) {
      entrees[rang] = etat;
    },
    suivre() {
      rang += 1;
      entrees.length = rang;
      entrees.push(null);
    },
    aller(pas) {
      rang += pas;
    },
  };
}

function visiterAvecHistorique(action, etatDeDepart) {
  const dom = creerFauxDom();
  const retirer = dom.installer();
  globalThis.history = fauxHistorique(etatDeDepart);
  try {
    return action({ dom, defiler: (ou) => {
      window.scrollY = ou;
    } });
  } finally {
    delete globalThis.history;
    retirer();
  }
}

test('les places : un lien mène en haut, « Précédent » et « Suivant » rendent chacun la place qu’on avait', () => visiterAvecHistorique(({ defiler }) => {
  const places = creerPlaces();
  defiler(1200);
  history.suivre();
  assert.deepEqual(places.changer(), { retour: false, place: 0 });
  defiler(40);
  history.suivre();
  assert.deepEqual(places.changer(), { retour: false, place: 0 }, 'la même adresse ouverte une seconde fois commence en haut, elle aussi');
  defiler(7);
  history.aller(-2);
  assert.deepEqual(places.changer(), { retour: true, place: 1200 });
  history.aller(1);
  assert.deepEqual(places.changer(), { retour: true, place: 40 });
}));

test('les places : l’état que le site range dans l’historique est gardé', () => visiterAvecHistorique(() => {
  const places = creerPlaces();
  assert.equal(history.state.onglet, 'gps');
  history.suivre();
  places.changer();
  history.aller(-1);
  assert.deepEqual([places.changer().retour, history.state.onglet], [true, 'gps']);
}, { onglet: 'gps' }));

test('les places : une page rechargée au milieu de l’historique revient, sans prétendre savoir où', () => visiterAvecHistorique(({ defiler }) => {
  const avant = creerPlaces();
  defiler(900);
  history.suivre();
  avant.changer();
  const apres = creerPlaces();
  history.aller(-1);
  assert.deepEqual(apres.changer(), { retour: true, place: 0 });
}));

test('les places : la page défile elle-même pendant la visite, et rend la main au navigateur en partant', () => visiterAvecHistorique(async ({ dom }) => {
  const historique = history;
  creerPlaces();
  assert.equal(historique.scrollRestoration, 'manual');
  const partir = dom.declencher(window, 'pagehide');
  assert.equal(historique.scrollRestoration, 'auto', 'un rechargement retrouve sa place');
  await partir;
}));
