// Les recettes une par une, sans navigateur : ce que le faux DOM n'a pas (minuteries, guetteurs) est imité ici, juste assez
// pour vérifier que tout se branche, bouge et se débranche. La page entière est dans page.test.js.
import { afterEach, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';

import { el, portee, signal } from '../../noyau/noyau.js';
import { creerFauxDom } from '../../outils/faux-dom.js';
import { cadran } from '../../recettes/cadran.js';
import { glossaire } from '../../recettes/glossaire.js';
import { onglets } from '../../recettes/onglets.js';
import { sommaire } from '../../recettes/sommaire.js';
import { travailleurs } from '../../recettes/travailleurs.js';

const horloge = { setTimeout, clearTimeout };
let dom = null;
let retirer = null;

/**
 * Remplace deux fonctions du navigateur, « demander plus tard » et « annuler », par une file dont l'essai tient la manette :
 * `passer(...details)` joue tout ce qui attend.
 */
function tenir(demander, annuler) {
  const attente = new Map();
  let numero = 0;
  globalThis[demander] = (action) => {
    numero += 1;
    attente.set(numero, action);
    return numero;
  };
  globalThis[annuler] = (n) => attente.delete(n);
  const passer = (...details) => {
    const actions = [...attente.values()];
    attente.clear();
    actions.forEach((action) => action(...details));
  };
  return { attente, passer };
}

/** Un guetteur du navigateur (taille, visibilité) dont l'essai tient la manette. */
class FauxGuetteur {
  static vivants = new Set();

  constructor(prevenir) {
    Object.assign(this, { prevenir, cibles: [] });
    FauxGuetteur.vivants.add(this);
  }

  observe(cible) {
    this.cibles.push(cible);
  }

  disconnect() {
    FauxGuetteur.vivants.delete(this);
  }
}

beforeEach(() => {
  dom = creerFauxDom({ styles: true });
  retirer = dom.installer();
  FauxGuetteur.vivants.clear();
});

afterEach(() => {
  retirer();
  delete globalThis.IntersectionObserver;
  Object.assign(globalThis, horloge);
});

const poser = (noeud) => dom.document.body.appendChild(noeud);

test('onglets : la souris, les flèches, Début et Fin ; un seul panneau visible, un seul onglet dans l’ordre de Tab', async () => {
  const noms = ['a', 'b', 'c'];
  const boutons = noms.map((nom) => poser(el('button', { type: 'button', role: 'tab', texte: nom })));
  const panneaux = noms.map((nom) => poser(el('section', { id: nom, role: 'tabpanel' })));
  const { valeur: ouvert, liberer } = portee(() => onglets(noms.map((_, i) => [boutons[i], panneaux[i]])));
  const etat = () => [ouvert.regarder(), panneaux.map((p) => p.hidden), boutons.map((b) => b.getAttribute('aria-selected')),
    boutons.map((b) => b.getAttribute('tabindex'))];
  const surA = ['a', [false, true, true], ['true', 'false', 'false'], ['0', '-1', '-1']];
  const surC = ['c', [true, true, false], ['false', 'false', 'true'], ['-1', '-1', '0']];
  assert.deepEqual(etat(), surA);
  const { compte } = await dom.compter(() => dom.declencher(boutons[2], 'click'));
  assert.deepEqual([etat(), compte.crees], [surC, 0]);
  boutons[2].focus();
  for (const [touche, rang] of [['ArrowRight', 0], ['ArrowLeft', 2], ['Home', 0], ['End', 2]]) {
    const evenement = await dom.declencher(dom.document.activeElement, 'keydown', { key: touche });
    assert.deepEqual([etat(), dom.document.activeElement, evenement.defaultPrevented], [rang === 0 ? surA : surC, boutons[rang], true], touche);
  }
  assert.equal((await dom.declencher(boutons[2], 'keydown', { key: 'x' })).defaultPrevented, false);
  ouvert.ecrire('a');
  assert.deepEqual(etat(), surA, 'l’adresse, par exemple, peut changer d’onglet');
  liberer();
});

test('cadran : l’aiguille bouge sans créer un seul nœud, et reste au repos tant que rien n’est mesuré', () => {
  const valeur = signal(NaN);
  const { valeur: dessin, liberer } = portee(() => cadran({ titre: 'Angle', valeur, min: -60, max: 60, pas: 20,
    ecrire: (v) => (Number.isNaN(v) ? 'pas encore mesuré' : `${v}°`) }));
  poser(dessin);
  const aiguille = dessin.querySelector('.cadran-aiguille');
  assert.equal(aiguille.getAttribute('transform'), 'rotate(-120.00 100 100)');
  assert.equal(dessin.querySelectorAll('line').length, 7);
  const { compte } = dom.compter(() => valeur.ecrire(30));
  assert.equal(compte.crees, 0);
  assert.deepEqual([aiguille.getAttribute('transform'), dessin.getAttribute('aria-label'), dessin.querySelector('.cadran-valeur').textContent],
    ['rotate(60.00 100 100)', 'Angle : 30°', '30°']);
  valeur.ecrire(1000);
  assert.equal(aiguille.getAttribute('transform'), 'rotate(120.00 100 100)', 'jamais hors du cadran');
  liberer();
});

test('glossaire : survol, clavier, clic qui épingle, Échap et clic ailleurs qui referment ; la bulle se place', async () => {
  const boites = new Map();
  dom.Element.prototype.getBoundingClientRect = function boite() {
    return boites.get(this);
  };
  dom.document.documentElement.clientWidth = 320;
  const [un, deux] = ['un', 'deux'].map((mot) => poser(el('span', { 'data-mot': mot, texte: mot })));
  boites.set(un, { left: 100, top: 200, bottom: 220, width: 40 });
  boites.set(deux, { left: 300, top: 10, bottom: 30, width: 20 });
  const { valeur: bulle, liberer } = portee(() => glossaire([un, deux], new Map([['un', 'Le premier.'], ['deux', 'Le second.']])));
  Object.assign(poser(bulle), { offsetWidth: 100, offsetHeight: 50 });
  const { attente, passer } = tenir('setTimeout', 'clearTimeout');
  const etat = () => [bulle.hidden, bulle.textContent, bulle.style.left, bulle.style.top, un.getAttribute('aria-describedby')];
  assert.deepEqual(etat(), [true, '', '', '', null]);

  await dom.declencher(un, 'mouseenter');
  assert.deepEqual(etat(), [false, 'Le premier.', '70px', '142px', 'bulle']);
  // La souris peut aller du mot à la bulle, pour la lire à la loupe.
  await dom.declencher(un, 'mouseleave');
  await dom.declencher(bulle, 'mouseenter');
  passer();
  assert.equal(bulle.hidden, false);
  await dom.declencher(bulle, 'mouseleave');
  assert.equal(bulle.hidden, false, 'pas tout de suite');
  passer();
  assert.equal(bulle.hidden, true);
  deux.focus();
  assert.deepEqual(etat().slice(0, 4), [false, 'Le second.', '212px', '38px'], 'jamais hors de l’écran : dessous s’il n’y a pas la place dessus');
  deux.blur();
  assert.equal(bulle.hidden, true);

  // Un clic épingle : le survol d'un autre mot ne la remplace pas, et sortir du mot ne la ferme pas.
  await dom.declencher(un, 'click');
  await dom.declencher(un, 'mouseleave');
  passer();
  await dom.declencher(deux, 'mouseenter');
  assert.equal(bulle.textContent, 'Le premier.');
  await dom.declencher(dom.document.body, 'keydown', { key: 'Escape' });
  assert.equal(bulle.hidden, true);
  const touche = await dom.declencher(un, 'keydown', { key: ' ' });
  assert.deepEqual([bulle.hidden, touche.defaultPrevented], [false, true]);
  await dom.declencher(dom.document.body, 'click');
  assert.equal(bulle.hidden, true);
  await dom.declencher(un, 'mouseenter');
  await dom.declencher(un, 'click');
  await dom.declencher(un, 'click');
  assert.equal(bulle.hidden, true, 'un second clic la referme, même si la souris (ou le doigt) est encore dessus');

  await dom.declencher(un, 'mouseleave');
  liberer();
  assert.equal(attente.size, 0);
  await dom.declencher(un, 'mouseenter');
  assert.equal(bulle.hidden, true);
});

test('sommaire : le lien de la partie lue, la première des visibles', () => {
  globalThis.IntersectionObserver = FauxGuetteur;
  const parties = ['debut', 'milieu', 'fin'].map((id) => poser(el('section', { id }, el('h2', { texte: `Titre ${id}` }))));
  const { valeur: nav, liberer } = portee(() => sommaire(parties, 'Dans cet article'));
  const lus = () => nav.querySelectorAll('a').filter((a) => a.getAttribute('aria-current') === 'true').map((a) => a.textContent);
  assert.deepEqual([nav.getAttribute('aria-label'), nav.querySelectorAll('a').map((a) => a.getAttribute('href')), lus()],
    ['Dans cet article', ['#debut', '#milieu', '#fin'], ['Titre debut']]);
  const [guetteur] = FauxGuetteur.vivants;
  assert.deepEqual(guetteur.cibles, parties);
  const voir = (...paires) => guetteur.prevenir(paires.map(([rang, isIntersecting]) => ({ target: parties[rang], isIntersecting })));
  voir([2, true], [1, true]);
  assert.deepEqual(lus(), ['Titre milieu']);
  voir([1, false]);
  assert.deepEqual(lus(), ['Titre fin']);
  voir([2, false]);
  assert.deepEqual(lus(), ['Titre fin'], 'entre deux parties, la dernière lue reste');
  liberer();
  assert.equal(FauxGuetteur.vivants.size, 0);
});

test('travailleurs : les adresses de la liste, signées par la politique du site ; aucune autre ; arrêtés avec leur portée', () => {
  const [ouverts, politiques, recus] = [[], [], []];
  globalThis.Worker = class extends EventTarget {
    constructor(adresse, options) {
      super();
      Object.assign(this, { adresse, options, arrets: 0 });
      ouverts.push(this);
    }

    terminate() {
      this.arrets += 1;
    }
  };
  const envoyer = (ouvrier, data) => ouvrier.dispatchEvent(Object.assign(new Event('message'), { data }));
  const essayer = (signer) => {
    const ouvrir = travailleurs(['https://ici.test/a.js', new URL('https://ici.test/b.js')]);
    const { valeur: ouvrier, liberer } = portee(() => ouvrir(new URL('https://ici.test/b.js'), (donnees) => recus.push(donnees),
      (evenement) => recus.push(evenement.type)));
    assert.deepEqual([ouvrier.adresse, ouvrier.options], [signer('https://ici.test/b.js'), { type: 'module' }]);
    envoyer(ouvrier, 3);
    ouvrier.dispatchEvent(new Event('error'));
    assert.deepEqual(recus.splice(0), [3, 'error']);
    const dejaOuverts = ouverts.length;
    for (const ailleurs of ['https://ici.test/c.js', 'https://ici.test/a.js?x', 'data:text/javascript,1', 'a.js', '']) {
      assert.throws(() => ouvrir(ailleurs, () => {}), /pas dans la liste/, ailleurs);
    }
    assert.equal(ouverts.length, dejaOuverts, 'une adresse refusée n’arrive jamais au navigateur');
    liberer();
    envoyer(ouvrier, 4);
    assert.deepEqual([ouvrier.arrets, recus], [1, []]);
  };
  try {
    essayer((adresse) => adresse);
    globalThis.trustedTypes = { createPolicy(nom, regles) {
      politiques.push(nom);
      return { createScriptURL: (adresse) => ({ signee: regles.createScriptURL(adresse) }) };
    } };
    essayer((adresse) => ({ signee: adresse }));
    assert.deepEqual(politiques, ['travailleurs']);
  } finally {
    delete globalThis.Worker;
    delete globalThis.trustedTypes;
  }
});
