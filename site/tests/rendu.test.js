// La page dans un faux DOM minimal : toutes ses vues s'affichent sans erreur, et chaque attribut posé passe la
// liste blanche (site/attributs.js). Ce faux DOM n'imite que ce dont app.js se sert ; il ne remplace pas un
// navigateur (mise en page, politique de sécurité, focus réel ne sont pas essayés ici).
import { before, test } from 'node:test';
import assert from 'node:assert/strict';
import { cpSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

import { CATALOGUE } from '../site/catalogue.js';
import { SUJETS_DE_LA_METHODE, adresseDeLaMethode, adresseDesCritiques } from '../site/adresses.js';
import { classesPermises, controlerAttribut, lienPermis } from '../site/attributs.js';
import { dixCompteurs } from '../site/compteurs.js';
import {
  CRITERES, SEUILS_D_AVANCE, aPrioriDuSite, classer, departager, desaccord, formaterNote, moyennePonderee, resumer,
} from '../site/notes.js';
import { PAR_PAGE, enMemoire } from '../serveur/catalogue.js';
import { enJson, repondreALApi } from '../serveur/api.js';
import { SITE } from '../site/reglages.js';
import { ecrireLaFormule, synthese } from '../site/synthese.js';
import { REGLE_DES_RAFALES } from '../site/rafales.js';
import { avisDeRafale, direLIssue, essayer } from '../site/vue-rafales.js';
import { EXEMPLES } from '../site/exemples.js';
import { ACCUEILS } from '../site/accueil-critique-donnees.js';
import { SYNTHESES_LOCALES } from '../site/syntheses-locales-donnees.js';
import { encartDeLIA } from '../site/vue-synthese-ia.js';
import { blocAccueilCritique } from '../site/vue-accueil-critique.js';
import { LONGUEUR_DE_RECHERCHE, nettoyerRecherche } from '../site/recherche.js';
import { OCTETS_MAX_TEXTE } from '../site/regles.js';
import { voisines } from '../site/voisines.js';
import { lecteurDuLangage } from '../serveur/critiques-du-langage.js';
import { creerSyntheses } from '../serveur/synthese/syntheses.js';
import { creerSource } from '../site/source.js';
import { fauxServeur, json } from './faux-langage.js';

// Un petit catalogue, servi à la page par la vraie API sans passer par le réseau.
const relever = (par, source, note, plus = {}) => ({ par, source, note, methode: null, nombre: null, date: '2024-05-02', ...plus });
const parTvmaze = (note, fiche) => ({ ...relever('tvmaze', 'TVmaze', note, { date: '2026-12-23' }), fiche });
const AU_CATALOGUE = (q, plus = {}) => ({ q: `Q${q}`, type: 'film', formes: [], titre: `Titre ${q}`, original: null, autre: null, annee: 2000,
  fin: null, genres: ['drame'], pays: ['Japon'], par: [], role: 'realisation', minutes: null, saisons: null, episodes: null, imdb: null,
  tmdb: null, trakt: null, langues: 1, scores: [], ...plus });
/** Un titre avec des chevrons et des guillemets : du texte, partout. */
const A_CHEVRONS = '<b>Gras</b> & "guillemets"';
const SERVIES = [
  AU_CATALOGUE(1, { titre: 'Parasite', original: '기생충', annee: 2019, genres: ['drame', 'thriller'], pays: ['Corée du Sud'], par: ['Bong Joon-ho'],
    langues: 100, minutes: [132, 132], scores: [relever('Q150248', 'Metacritic', '96/100', { nombre: 52 }), relever('Q105584', 'Rotten Tomatoes', '9.4/10'),
      relever('Q105584', 'Rotten Tomatoes', '99%', { methode: 'Q108403393' }), relever('Q37312', 'Internet Movie Database', '8.5/10')] }),
  AU_CATALOGUE(2, { titre: 'Une seule voix', langues: 90, scores: [relever('Q150248', 'Metacritic', '70/100')] }),
  AU_CATALOGUE(3, { type: 'serie', formes: ['mini'], titre: 'Tchernobyl', annee: 2019, fin: 2019, langues: 80, saisons: 1, episodes: 5, role: 'creation',
    par: ['Craig Mazin', 'Une autre', 'Un dernier'], scores: [relever('Q150248', 'Metacritic', '82/100'), relever('Q105584', 'Rotten Tomatoes', '4/10')] }),
  AU_CATALOGUE(6, { type: 'serie', titre: 'TVmaze seule', langues: 85, scores: [parTvmaze('8.2/10', 169)] }),
  AU_CATALOGUE(7, { type: 'serie', titre: 'TVmaze et la presse', langues: 84, scores: [relever('Q150248', 'Metacritic', '96/100'), relever('Q105584', 'Rotten Tomatoes', '9.4/10'),
    parTvmaze('8.2/10', 170), { ...relever('tmdb', 'TMDB', '8.7/10'), nombre: 900 }] }),
  AU_CATALOGUE(5, { titre: 'Une note fragile', langues: 0, scores: [relever('Q150248', 'Metacritic', '80/100'),
    relever('Q37312', 'Internet Movie Database', '9.5/10', { date: null })] }),
  AU_CATALOGUE(4, { titre: 'Sans rien', annee: null, pays: [], genres: [], langues: 0 }),
  AU_CATALOGUE(100, { titre: `${A_CHEVRONS}${'x'.repeat(200)}`, original: A_CHEVRONS, par: [A_CHEVRONS], langues: 70,
    scores: [relever('Q150248', A_CHEVRONS, '50/100'), relever('Q105584', A_CHEVRONS, '5/10')] }),
  ...Array.from({ length: 60 }, (_, i) => AU_CATALOGUE(1000 + i)),
];
const catalogueServi = enMemoire(SERVIES, { releve: { de: '2026-12-21', a: '2026-12-23' } });
/** Ce que la page a demandé au serveur ; et, pour un essai, ce qu'il répond à la place. */
const demandees = [];
let aLaPlace = null;
globalThis.fetch = async (adresse) => {
  demandees.push(adresse);
  if (aLaPlace !== null) {
    return aLaPlace(adresse);
  }
  const { statut, corps } = await repondreALApi(catalogueServi, `/${adresse}`);
  return new Response(enJson(corps), { status: statut, headers: { 'Content-Type': 'application/json; charset=utf-8' } });
};

class FauxNoeud {
  parentNode = null;

  remove() {
    this.parentNode?.enfants.splice(this.parentNode.enfants.indexOf(this), 1);
    this.parentNode = null;
  }

  contains(autre) {
    return autre === this || (autre?.parentNode ? this.contains(autre.parentNode) : false);
  }
}

/** Le repère que le noyau laisse à la fin d'une liste : il n'a ni texte ni enfant. */
class FauxCommentaire extends FauxNoeud {
  textContent = '';
  enfants = [];
}

class FauxTexte extends FauxNoeud {
  constructor(texte) {
    super();
    this.texte = texte;
  }

  get data() {
    return this.texte;
  }

  set data(texte) {
    this.texte = String(texte);
  }
}

/** Le nom qui fait reconnaître l'affiche d'une page à l'autre : le seul style que la page pose par un script, et chaque élément qui l'a eu. */
const NOM_PARTAGE = 'view-transition-name';
let partagees = [];

/** Vrai si un élément répond à « a », « .carte », « a.carte » ou « .fiche .affiche » ; rien d'autre n'est compris ici. */
function repondA(element, selecteur) {
  const etages = selecteur.split(' ');
  const [, nom, classes] = /^([a-z0-9]*)((?:\.[a-z0-9-]+)*)$/.exec(etages.pop()) ?? [null, null, ''];
  if (nom === null || (nom !== '' && element.nom !== nom) || !classes.split('.').slice(1).every((c) => element.classes.has(c))) {
    return false;
  }
  for (let parent = element.parentNode; etages.length > 0 && parent instanceof FauxElement; parent = parent.parentNode) {
    if (repondA(parent, etages[etages.length - 1])) {
      etages.pop();
    }
  }
  return etages.length === 0;
}

class FauxElement extends FauxNoeud {
  constructor(nom) {
    super();
    this.nom = nom;
    this.attributs = new Map();
    this.enfants = [];
    this.ecouteurs = new Map();
    this.dataset = {};
    this.valeurSaisie = null;
    this.checked = false;
  }

  // Un style posé par script lève une erreur ici, sauf le nom d'un partage : la page n'en pose pas d'autre.
  get style() {
    const seulement = (nom) => assert.equal(nom, NOM_PARTAGE, 'un style posé par un script');
    return {
      setProperty: (nom, valeur) => {
        seulement(nom);
        this.partage = valeur;
        partagees.push(this);
      },
      removeProperty: (nom) => {
        seulement(nom);
        delete this.partage;
      },
    };
  }

  /** Les classes de l'élément, lues dans son attribut. */
  get classes() {
    return new Set((this.attributs.get('class') ?? '').split(/\s+/).filter((nom) => nom !== ''));
  }

  // Comme dans un navigateur, classList écrit dans l'attribut class : le reposer efface ce qu'elle y avait ajouté.
  get classList() {
    const changer = (geste) => {
      const noms = this.classes;
      geste(noms);
      this.attributs.set('class', [...noms].join(' '));
    };
    return {
      add: (nom) => changer((noms) => noms.add(nom)),
      remove: (nom) => changer((noms) => noms.delete(nom)),
      toggle: (nom, force = !this.classes.has(nom)) => changer((noms) => (force ? noms.add(nom) : noms.delete(nom))),
    };
  }

  // Comme dans un navigateur : la valeur d'un champ est celle de son attribut tant qu'on ne l'a pas changée.
  get value() {
    return this.valeurSaisie ?? this.attributs.get('value') ?? '';
  }

  set value(valeur) {
    this.valeurSaisie = String(valeur);
  }

  // Les essais lisent des espaces ordinaires ; les insécables ont le leur, qui regarde les textes posés (FauxTexte).
  get textContent() {
    return this.enfants.map((e) => (e instanceof FauxTexte ? e.texte.replaceAll('\u00a0', ' ') : e.textContent)).join('');
  }

  set textContent(texte) {
    this.enfants = [new FauxTexte(String(texte))];
  }

  set className(valeur) {
    this.attributs.set('class', String(valeur));
  }

  get id() {
    return this.attributs.get('id') ?? '';
  }

  set id(valeur) {
    this.attributs.set('id', String(valeur));
  }

  setAttribute(nom, valeur) {
    this.attributs.set(nom, String(valeur));
  }

  removeAttribute(nom) {
    this.attributs.delete(nom);
  }

  addEventListener(type, fonction) {
    this.ecouteurs.set(type, [...(this.ecouteurs.get(type) ?? []), fonction]);
  }

  append(...noeuds) {
    noeuds.forEach((n) => this.insertBefore(typeof n === 'string' ? new FauxTexte(n) : n, null));
  }

  // Comme dans un navigateur : un nœud n'a qu'un parent, et un fragment se vide là où on le pose.
  insertBefore(noeud, suivant) {
    for (const n of noeud.nom === '#fragment' ? [...noeud.enfants] : [noeud]) {
      n.remove();
      this.enfants.splice(suivant === null ? this.enfants.length : this.enfants.indexOf(suivant), 0, n);
      n.parentNode = this;
    }
  }

  get localName() {
    return this.nom;
  }

  replaceChildren(...noeuds) {
    [...this.enfants].forEach((n) => n.remove());
    this.append(...noeuds);
  }

  focus() {
    focalise = this;
  }

  getAttribute(nom) {
    return this.attributs.get(nom) ?? null;
  }

  querySelectorAll(selecteur) {
    return [...this.descendants()].filter((e) => repondA(e, selecteur));
  }

  /** Les éléments seulement, comme dans un navigateur : ni textes, ni repères de liste. */
  get children() {
    return this.enfants.filter((e) => e instanceof FauxElement);
  }

  /** Vrai si l'élément est dans la page affichée. */
  get isConnected() {
    return this === vue || [...vue.descendants()].includes(this);
  }

  scrollIntoView() {}

  // Pas de mise en page ici : tout est à l'écran, sauf ce qu'un essai place ailleurs.
  getBoundingClientRect() {
    return this.place ?? { top: 0, bottom: 10 };
  }

  scrollBy() {}

  * descendants() {
    for (const e of this.enfants) {
      if (e instanceof FauxElement) {
        yield e;
        yield* e.descendants();
      }
    }
  }

  querySelector(selecteur) {
    for (const e of this.descendants()) {
      if (repondA(e, selecteur)) {
        return e;
      }
    }
    return null;
  }

  async declencher(type, evenement = { preventDefault: () => {} }) {
    for (const fonction of this.ecouteurs.get(type) ?? []) {
      await fonction(evenement);
    }
  }
}

let focalise = null;
const vue = new FauxElement('main');
const boutonTheme = new FauxElement('button');
const bandeau = new FauxElement('p');
const marque = { 'marque-nom': new FauxElement('span'), 'marque-etiquette': new FauxElement('span') };
const erreurs = [];
const ecouteursDeLaFenetre = new Map();
const attributsVus = new Map();

/** Garde chaque attribut posé, pour vérifier ensuite qu'il passait la liste blanche. */
const poser = FauxElement.prototype.setAttribute;
FauxElement.prototype.setAttribute = function garder(nom, valeur) {
  attributsVus.set(`${nom}=${valeur}`, [nom, String(valeur)]);
  poser.call(this, nom, valeur);
};

/** Un dessin a sa propre liste blanche (noyau/svg.js) : ses attributs se gardent à part. */
const attributsDesDessins = new Set();
class FauxDessin extends FauxElement {
  setAttribute(nom, valeur) {
    attributsDesDessins.add(`${nom}=${valeur}`);
    poser.call(this, nom, valeur);
  }
}

/** <html> : le site n'y pose que son thème, sans passer par el() ; tout autre nom fait tomber l'essai. */
class FausseRacine extends FauxElement {
  setAttribute(nom, valeur) {
    assert.ok(['data-theme', 'data-bascule'].includes(nom), nom);
    this.attributs.set(nom, valeur);
  }
}

/** Le site ne dessine en SVG que la scène de ses affiches : un autre dessin à l'écran vient d'ailleurs. */
const dessinsInconnus = () => trouver('svg', (e) => classe(e) !== 'scene');

/** L'historique d'un onglet : des étapes, chacune son adresse et sa marque, et celle où l'on est. */
const historique = { etapes: [{ adresse: '', etat: null }], ici: 0 };
const fauxHistory = {
  scrollRestoration: 'auto',
  get state() {
    return historique.etapes[historique.ici].etat;
  },
  pushState(etat, _, adresse) {
    historique.etapes.splice(historique.ici + 1, Infinity, { adresse, etat: structuredClone(etat) });
    historique.ici += 1;
    globalThis.location.hash = adresse;
  },
  replaceState(etat, _, adresse = historique.etapes[historique.ici].adresse) {
    historique.etapes[historique.ici] = { adresse, etat: structuredClone(etat) };
    globalThis.location.hash = adresse;
  },
  // Comme dans un navigateur : le retour se fait plus tard, et la page l'apprend par un changement d'ancre.
  back() {
    setImmediate(precedent);
  },
};

async function changerDAncre() {
  globalThis.location.hash = historique.etapes[historique.ici].adresse;
  ecouteursDeLaFenetre.get('hashchange')();
  await new Promise((resoudre) => setImmediate(resoudre));
}

/** Suit un lien : une étape de plus dans l'historique, sans marque. */
async function aller(ancre) {
  fauxHistory.pushState(null, '', ancre);
  await changerDAncre();
}

/** Suit un lien vers une page que le serveur remplit, et attend qu'elle s'affiche. */
async function visiter(ancre) {
  const avant = vue.enfants[0];
  await aller(ancre);
  await arriver(avant);
}

async function arriver(avant) {
  await arriverA(() => vue.enfants[0] !== avant);
}

async function arriverA(condition) {
  // Bornée par le temps, pas par un nombre de tours de boucle : une page qui attend un délai (un 429 avec Retry-After: 0, soit
  // un setTimeout d'une milliseconde) n'arrive pas forcément en 400 tours, qui passent plus vite que cette milliseconde sous
  // Node 26. Deux secondes au plus : une page qui ne vient pas fait toujours échouer l'essai.
  const limite = Date.now() + 2000;
  while (!condition() && Date.now() < limite) {
    await new Promise((resoudre) => setImmediate(resoudre));
  }
  assert.ok(condition(), 'la page ne s’est pas affichée');
}

/** Le bouton Précédent du navigateur. */
async function precedent() {
  historique.ici -= 1;
  await changerDAncre();
}

function titre() {
  return vue.querySelector('h1')?.textContent ?? '';
}

function trouver(nom, condition = () => true) {
  return [...vue.descendants()].filter((e) => e.nom === nom && condition(e));
}

const classe = (e) => e.attributs.get('class') ?? '';
const aLaClasse = (nom) => (e) => classe(e).split(' ').includes(nom);
const dans = (noeud, condition) => [...noeud.descendants()].filter(condition);

/** Laisse passer ce que la page a remis à plus tard : un enregistrement, puis un retour, puis un affichage. */
async function patienter() {
  for (let i = 0; i < 5; i += 1) {
    await new Promise((resoudre) => setImmediate(resoudre));
  }
}

const bouton = (texte) => trouver('button', (e) => e.textContent === texte)[0];
const LONGUE = 'Une critique écrite pendant l’essai du rendu, assez longue pour compter dans la moyenne, avec une phrase en '
  + 'arabe : فيلم رائع. '.repeat(6);

/** Ouvre la page où l'on écrit comme on le fait : depuis la fiche. Rend son formulaire. */
async function allerEcrire(id) {
  await aller(`#/oeuvre/${id}`);
  await aller(`#/ecrire/${id}`);
  return trouver('form')[0];
}

/** Le contrôle d'un champ de texte de la page où l'on écrit : le pour, le contre ou la critique. */
const champ = (nom) => trouver(nom === 'texte' ? 'textarea' : 'input', (e) => e.attributs.get('name') === nom)[0];

/** Remplit la page où l'on écrit : des textes, des notes (boutons radio), la case ; puis l'événement du navigateur. */
async function remplir(saisie) {
  for (const [nom, valeur] of Object.entries(saisie)) {
    const radios = trouver('input', (e) => e.attributs.get('name') === nom && e.attributs.get('type') === 'radio');
    for (const r of radios) {
      r.checked = r.value === String(valeur);
    }
    if (nom === 'divulgache') {
      champ(nom).checked = valeur;
    } else if (radios.length === 0) {
      champ(nom).value = valeur;
    }
  }
  await trouver('form')[0].declencher('input');
}

async function publier(saisie) {
  const saisons = trouver('input', (e) => e.attributs.get('name') === 'saison');
  await remplir(saisons.length > 0 && !saisons.some((r) => r.checked) ? { saison: saisons.length, ...saisie } : saisie);
  await trouver('form')[0].declencher('submit');
  await patienter();
}

/** Supprime la critique de la personne qui essaie, depuis la fiche affichée. */
async function supprimerLaMienne() {
  await bouton('Supprimer').declencher('click');
  await bouton('Confirmer la suppression').declencher('click');
  await patienter();
}

/** Laisse une œuvre comme on l'a trouvée : ni critique à soi, ni brouillon, ni rien de « déjà vu ». */
async function toutEffacer(id) {
  await aller(`#/oeuvre/${id}`);
  if (bouton('Supprimer') !== undefined) {
    await supprimerLaMienne();
  }
  if (trouver('input', (e) => e.attributs.get('name') === 'avancement').length > 0) {
    await choisir('avancement', '0');
  }
  if (/^Refermer/.test(trouver('button', aLaClasse('deja-vu'))[0]?.textContent)) {
    await trouver('button', aLaClasse('deja-vu'))[0].declencher('click');
  }
  await aller(`#/ecrire/${id}`);
  await bouton('Repartir de zéro')?.declencher('click');
}

/** Choisit une pastille : un bouton radio d'un groupe, et l'événement que le navigateur enverrait. */
async function choisir(groupe, valeur) {
  const radios = trouver('input', (e) => e.attributs.get('type') === 'radio' && e.attributs.get('name') === groupe);
  for (const r of radios) {
    r.checked = r.value === valeur;
  }
  await radios.find((r) => r.checked).declencher('change');
}

/** Les critiques affichées sur la fiche, dans l'ordre : leur identifiant. */
/** Le bloc « Le pour et le contre » : la synthèse des avis a la même classe, et vient avant lui. */
const leFaceAFace = () => trouver('section', (e) => e.attributs.get('aria-labelledby') === 'titre-face-a-face');

function critiquesLues() {
  const [liste] = trouver('ol', aLaClasse('liste-critiques'));
  return liste.enfants.map((li) => li.enfants[0].id.replace(/^critique-/, ''));
}

before(async () => {
  globalThis.Node = FauxNoeud;
  globalThis.Element = FauxElement;
  // Ce que la page et un formulaire ont en propre : le noyau refuse un champ qui prendrait un de ces noms.
  globalThis.Document = class {
    get title() { return ''; }
    get links() { return []; }
    get forms() { return []; }
    get cookie() { return ''; }
  };
  globalThis.HTMLFormElement = class {
    get elements() { return []; }
    submit() {}
    reset() {}
  };
  // Node 22 et suivants ont leur propre Web Storage : `localStorage` et `sessionStorage` sur l'objet global, et Node 25 et
  // suivants écrivent un avertissement dans console.error dès qu'on lit le premier sans --localstorage-file. La page est
  // essayée ici sans stockage, comme sous Node 18 où ces globaux n'existent pas : on les retire, quelle que soit la version.
  // Un essai qui veut un stockage pose le sien.
  delete globalThis.localStorage;
  delete globalThis.sessionStorage;
  globalThis.location = { hash: '' };
  globalThis.history = fauxHistory;
  globalThis.window = {
    innerHeight: 900,
    scrollY: 0,
    scrollTo: (x, y) => {
      globalThis.window.scrollY = y;
    },
    // Le dernier écouteur posé remplace le précédent : une page rechargée n'entend plus l'ancienne.
    addEventListener: (type, fonction) => ecouteursDeLaFenetre.set(type, fonction),
    removeEventListener: (type) => ecouteursDeLaFenetre.delete(type),
  };
  globalThis.document = {
    title: '',
    documentElement: new FausseRacine('html'),
    getElementById: (id) => ({ vue, 'bouton-theme': boutonTheme, ...marque })[id] ?? new FauxElement('div'),
    querySelector: (selecteur) => (selecteur === '.bandeau' ? bandeau : new FauxElement('a')),
    querySelectorAll: () => [],
    createElement: (nom) => new FauxElement(nom),
    createElementNS: (espace, nom) => new FauxDessin(nom),
    createTextNode: (texte) => new FauxTexte(texte),
    createComment: () => new FauxCommentaire(),
    createDocumentFragment: () => new FauxElement('#fragment'),
    get activeElement() {
      return focalise;
    },
  };
  // app.js écrit dans console.error quand une vue échoue (puis affiche « Une erreur est survenue ») : chaque erreur
  // est gardée pour que l'essai la voie.
  console.error = (...args) => {
    erreurs.push(args.map(String).join(' '));
  };
  // Le thème que la page écrit elle-même ; ce qu'ouverture.js en change est essayé à part (mouvement.test.js).
  globalThis.document.documentElement.setAttribute('data-theme', 'sombre');
  await import('../site/app.js');
  await new Promise((resoudre) => setImmediate(resoudre));
});

test('la démonstration : son accueil, son catalogue, son barème et une adresse inconnue s’affichent', async () => {
  await aller('#/demonstration');
  assert.equal(titre(), 'Des critiques qui se justifient');
  await aller('#/catalogue');
  assert.equal(titre(), 'Catalogue');
  await aller('#/demonstration/methode');
  assert.equal(titre(), 'Comment les notes sont calculées');
  await aller('#/nulle-part');
  assert.equal(titre(), 'Page introuvable');
  assert.deepEqual(erreurs, []);
});

test('chaque fiche du catalogue s’affiche, et dit sa note dès son en-tête', async () => {
  for (const oeuvre of CATALOGUE) {
    await aller(`#/oeuvre/${encodeURIComponent(oeuvre.id)}`);
    assert.equal(titre(), oeuvre.titre, oeuvre.id);
    const n = EXEMPLES.filter((c) => c.oeuvre === oeuvre.id).length;
    const note = trouver('div', aLaClasse('fiche-note'))[0].enfants[0];
    const [grande] = trouver('span', aLaClasse('note-valeur'));
    assert.match(note.textContent, n === 0 ? /^Pas encore de critique$/
      : new RegExp(`^${grande.textContent} sur 10, ${n} critiques?${n < 5 ? ', note provisoire' : ''}$`), oeuvre.id);
    // Les deux gestes sont dans leur boîte : sur un téléphone, elle prend toute la largeur sous l'affiche.
    const [gestes] = trouver('div', aLaClasse('fiche-gestes'));
    assert.deepEqual(gestes.enfants.map((a) => a.textContent), ['Écrire une critique', 'Comparer'], oeuvre.id);
  }
  assert.deepEqual(erreurs, []);
});

test('la page où l’on écrit ne dit rien de ce que les autres en pensent, et la note vient en dernier', async () => {
  for (const id of ['parasite', 'dark', 'old-boy']) {
    const formulaire = await allerEcrire(id);
    const oeuvre = CATALOGUE.find((o) => o.id === id);
    assert.equal(titre(), `Votre critique : ${oeuvre.titre}`);
    const texte = vue.textContent;
    const siennes = EXEMPLES.filter((c) => c.oeuvre === id);
    for (const c of siennes) {
      for (const dit of [c.auteur, c.pour, c.contre, c.texte].filter(Boolean)) {
        assert.ok(!texte.includes(dit), `${id} : ${dit}`);
      }
    }
    assert.equal(trouver('span', aLaClasse('note-nombre')).length, 0);
    assert.doesNotMatch(texte, /[0-9],[0-9]/, 'aucune note décimale : ni la note du site, ni une moyenne');
    assert.match(texte, /votre avis reste le vôtre/);
    // Les mots d'abord, les critères ensuite, la note à la fin.
    const noms = dans(formulaire, (e) => e.nom === 'input' || e.nom === 'textarea').map((e) => e.attributs.get('name'));
    assert.deepEqual([...new Set(noms)], [...(oeuvre.saisons > 1 ? ['saison'] : []), 'pour', 'contre', 'texte', 'divulgache',
      ...CRITERES.map((c) => c.cle), 'note']);
    // Un critère se note d'un geste ; « pas d'avis » est choisi d'avance, la note globale ne l'est pas.
    for (const { cle, nom } of CRITERES) {
      const radios = dans(formulaire, (e) => e.attributs.get('name') === cle);
      assert.deepEqual(radios.map((r) => r.value), ['', '1', '2', '3', '4', '5', '6', '7', '8', '9', '10']);
      assert.ok(radios.every((r) => r.attributs.get('type') === 'radio'));
      assert.deepEqual(radios.filter((r) => r.checked).map((r) => r.value), ['']);
      assert.ok(trouver('legend', (e) => e.textContent === nom).length === 1, nom);
    }
    assert.equal(dans(formulaire, (e) => e.attributs.get('name') === 'note' && e.checked).length, 0);
  }
  assert.equal(trouver('a', (e) => /Retour à la fiche/.test(e.textContent))[0].attributs.get('href'), '#/oeuvre/old-boy');
  await aller('#/ecrire/inconnue');
  assert.equal(titre(), 'Page introuvable');
  assert.deepEqual(erreurs, []);
});

test('une critique refusée : le résumé reçoit le focus, et chaque faute se lit aussi à côté de son champ', async () => {
  await allerEcrire('roma');
  const erreurDe = (nom) => trouver('p', (e) => e.id === champ(nom).attributs.get('aria-describedby').split(' ').at(-1))[0];
  assert.equal(erreurDe('texte').textContent, '', 'le message a sa place avant la faute');
  await publier({ texte: `a${'\u0301'.repeat(4000)}`, pour: 'bof' });
  assert.equal(globalThis.document.title, `Erreur : Votre critique : Roma · ${SITE.nom}`);
  const [resume] = trouver('div', aLaClasse('erreurs'));
  assert.equal(focalise, resume);
  assert.equal(resume.attributs.get('tabindex'), '-1');
  assert.equal(resume.enfants[0].attributs.get('role'), 'alert');
  assert.match(resume.querySelector('p').textContent, /^3 corrections sont nécessaires/);
  const liens = dans(resume, (e) => e.nom === 'button');
  assert.equal(liens.length, 3);
  // Dans l'ordre de la page, une seule faute par champ, les mêmes mots en haut et à côté du champ.
  assert.match(liens[0].textContent, /^Le pour : une raison/);
  assert.equal(erreurDe('pour').textContent, liens[0].textContent);
  assert.match(liens[1].textContent, /signes combinés/);
  assert.equal(erreurDe('texte').textContent, liens[1].textContent);
  assert.equal(liens[2].textContent, 'Choisissez votre note, de 1 à 10.');
  assert.deepEqual(['pour', 'texte'].map((nom) => champ(nom).attributs.get('aria-invalid')), ['true', 'true']);
  assert.equal(champ('contre').attributs.has('aria-invalid'), false);
  // Chaque faute mène à son champ.
  await liens[1].declencher('click');
  assert.equal(focalise, champ('texte'));
  await liens[2].declencher('click');
  assert.equal(focalise.attributs.get('name'), 'note');
  // Une faute corrigée s'efface tout de suite ; tant qu'il en reste, le résumé ne bouge pas (il serait relu à chaque lettre).
  await remplir({ texte: LONGUE });
  assert.equal(erreurDe('texte').textContent, '');
  assert.equal(champ('texte').attributs.has('aria-invalid'), false);
  assert.equal(champ('pour').attributs.get('aria-invalid'), 'true');
  assert.equal(dans(resume, (e) => e.nom === 'button').length, 3);
  await remplir({ pour: '', note: 7 });
  assert.equal(resume.enfants.length, 0);
  assert.equal(globalThis.document.title, `Votre critique : Roma · ${SITE.nom}`);
  // Un champ sans faute au moment du refus n'est pas repris pendant qu'on écrit.
  await remplir({ contre: 'bof' });
  assert.equal(erreurDe('contre').textContent, '');
  await remplir({ contre: '' });
  await publier({});
  assert.equal(titre(), 'Roma');
  await toutEffacer('roma');
  assert.deepEqual(erreurs, []);
});

test('publier ramène à la fiche, dit ce que la note est devenue, et ne laisse pas de fausse étape derrière soi', async () => {
  await aller('#/catalogue');
  await allerEcrire('amelie-poulain');
  const etapes = historique.etapes.length;
  await remplir({ note: 1, contre: '  Tout y est  trop appuyé ', texte: LONGUE });
  const [premier] = trouver('form');
  await premier.declencher('submit');
  await premier.declencher('submit');
  await patienter();
  assert.equal(titre(), 'Le Fabuleux Destin d’Amélie Poulain');
  const [message] = trouver('div', aLaClasse('annonce'));
  assert.equal(focalise, message);
  const avant = classer(CATALOGUE, EXEMPLES).find((x) => x.oeuvre.id === 'amelie-poulain').resume.ponderee;
  // Publier deux fois de suite (un double clic) ne recule pas deux fois : le site ne se quitte pas.
  assert.equal(historique.etapes[historique.ici].adresse, '#/oeuvre/amelie-poulain');
  assert.match(message.textContent, new RegExp('^Votre critique est publiée dans cette page \\(démonstration : rien n’est '
    + `enregistré\\)\\. La note du site passe de ${formaterNote(avant)} à [0-9],[0-9]\\.$`));
  assert.equal(trouver('span', aLaClasse('note-valeur'))[0].textContent, message.textContent.match(/à ([0-9],[0-9])\.$/)[1]);
  // Sa critique est là, son contre aussi, la plus sévère d'abord ; et rien n'est à récrire pour la modifier.
  const contre = dans(leFaceAFace()[0], aLaClasse('camp'))[1];
  assert.match(dans(contre, aLaClasse('camp-point'))[0].textContent,
    /^Tout y est trop appuyévous \(démonstration\), 1 sur 10 votre critique, non enregistrée$/);
  const modifier = trouver('a', (e) => e.textContent === 'Modifier votre critique')[0];
  assert.equal(modifier.attributs.get('href'), '#/ecrire/amelie-poulain');
  // Précédent mène au catalogue, pas à un formulaire déjà envoyé.
  assert.equal(historique.etapes.length, etapes);
  await precedent();
  assert.equal(titre(), 'Catalogue');
  await aller('#/ecrire/amelie-poulain');
  assert.equal(titre(), 'Modifier votre critique : Le Fabuleux Destin d’Amélie Poulain');
  assert.equal(champ('contre').value, 'Tout y est trop appuyé');
  assert.deepEqual(trouver('input', (e) => e.checked && e.attributs.get('name') === 'note').map((e) => e.value), ['1']);
  // Ouverte directement, sans passer par la fiche : celle-ci prend la place de la page où l'on écrivait. Un double clic
  // n'y change rien.
  const avantDePublier = historique.etapes.length;
  await remplir({ note: 2 });
  const [formulaire] = trouver('form');
  await Promise.all([formulaire.declencher('submit'), formulaire.declencher('submit')]);
  await formulaire.declencher('submit');
  await patienter();
  assert.equal(titre(), 'Le Fabuleux Destin d’Amélie Poulain');
  assert.match(trouver('div', aLaClasse('annonce'))[0].textContent, /^Votre critique est modifiée/);
  assert.equal(historique.etapes.length, avantDePublier);
  await precedent();
  assert.equal(titre(), 'Catalogue');
  await toutEffacer('amelie-poulain');
  assert.deepEqual(erreurs, []);
});

test('écrire sur une série : la page demande jusqu’où on l’a vue, la fiche le dit, et compare qui est allé au bout', async () => {
  const formulaire = await allerEcrire('dark');
  const saisons = () => trouver('input', (e) => e.attributs.get('name') === 'saison');
  assert.deepEqual(saisons().map((r) => [r.value, r.checked]), [['1', false], ['2', false], ['3', false]]);
  assert.deepEqual(trouver('label', (e) => saisons().some((r) => r.id === e.attributs.get('for'))).map((e) => e.textContent),
    ['Saison 1', 'Saison 2', 'Toute la série']);
  assert.deepEqual(trouver('span', aLaClasse('ecrire-numero')).map((e) => e.textContent), ['1', '2', '3', '4', '5']);
  assert.equal(trouver('p', aLaClasse('ecrire-reste'))[0].textContent,
    'Il manque la dernière saison vue, votre texte (200 caractères au moins) et votre note.');
  await remplir({ note: 3, texte: LONGUE });
  await formulaire.declencher('submit');
  await patienter();
  const [lien] = dans(trouver('div', aLaClasse('erreurs'))[0], (e) => e.nom === 'button');
  assert.equal(lien.textContent, 'Dites jusqu’où vous avez vu la série.');
  await lien.declencher('click');
  assert.equal(focalise, saisons()[0]);
  await publier({ saison: 1 });
  assert.equal(titre(), 'Dark');
  const mienne = () => trouver('article', aLaClasse('critique-mienne'))[0];
  assert.match(mienne().textContent, /A vu jusqu’à la saison 1 sur 3/);
  // Trois exemples ont tout vu (9, 9 et 9), trois se sont arrêtés à la deuxième saison (6, 8 et 7), et cette critique à la première (3).
  assert.equal(trouver('p', aLaClasse('selon-l-avancement'))[0].textContent,
    'Qui a vu toute la série lui donne 9,0 en moyenne (3 critiques) ; qui s’est arrêté avant, 6,0 (4 critiques).');
  await aller('#/ecrire/dark');
  assert.deepEqual(saisons().filter((r) => r.checked).map((r) => r.value), ['1']);
  // Une seule saison : la question n'a pas de sens, et la réponse est connue.
  await allerEcrire('chernobyl');
  assert.equal(saisons().length, 0);
  assert.equal(ecouteursDeLaFenetre.has('beforeunload'), false, 'ouvrir la page ne fait pas un brouillon');
  await publier({ note: 8, texte: LONGUE });
  assert.equal(titre(), 'Chernobyl');
  assert.doesNotMatch(mienne().textContent, /saison|toute la série/);
  await toutEffacer('chernobyl');
  await toutEffacer('dark');
  assert.deepEqual(erreurs, []);
});

test('chaque critique dit comment son auteur note d’habitude', async () => {
  await aller('#/oeuvre/dark');
  const siennes = EXEMPLES.filter((c) => c.oeuvre === 'dark');
  for (const c of siennes) {
    const notes = EXEMPLES.filter((x) => x.auteur === c.auteur).map((x) => x.note);
    const [article] = trouver('article', (e) => e.id === `critique-${c.id}`);
    const moyenneDeLAuteur = formaterNote(notes.reduce((s, n) => s + n, 0) / notes.length);
    assert.ok(article.textContent.includes(`${moyenneDeLAuteur} en moyenne sur ses ${notes.length} critiques`), c.id);
    assert.match(article.textContent, c.saison === 3 ? /A vu toute la série/ : /A vu jusqu’à la saison 2 sur 3/, c.id);
  }
  // La sienne aussi : une première critique n'a pas encore d'habitude.
  await allerEcrire('roma');
  await publier({ note: 7, texte: LONGUE });
  assert.match(trouver('article', aLaClasse('critique-mienne'))[0].textContent, /Votre seule critique/);
  await toutEffacer('roma');
  assert.deepEqual(erreurs, []);
});

test('une critique supprimée : la note revient, et son texte peut être repris tant que la page est ouverte', async () => {
  await allerEcrire('breaking-bad');
  await publier({ note: 1, texte: LONGUE });
  assert.equal(trouver('a', aLaClasse('bouton')).filter((e) => e.textContent === 'Écrire une critique').length, 0);
  await supprimerLaMienne();
  assert.equal(bouton('Supprimer'), undefined);
  const [message] = trouver('div', aLaClasse('annonce'));
  assert.equal(focalise, message);
  assert.match(message.textContent, /^Votre critique est supprimée\. La note du site passe de [0-9],[0-9] à [0-9],[0-9]\. /);
  const reprendre = message.querySelector('a');
  assert.equal(reprendre.textContent, 'Reprendre son texte');
  await aller(reprendre.attributs.get('href'));
  assert.equal(champ('texte').value.trim(), LONGUE.trim());
  // Repartir de zéro, puis se raviser.
  await bouton('Repartir de zéro').declencher('click');
  assert.equal(champ('texte').value, '');
  await bouton('Remettre le brouillon').declencher('click');
  assert.equal(champ('texte').value.trim(), LONGUE.trim());
  await bouton('Repartir de zéro').declencher('click');
  await aller('#/oeuvre/breaking-bad');
  assert.equal(trouver('a', (e) => e.textContent === 'Reprendre votre brouillon').length, 0);
  // La seule critique d'une œuvre : sans elle, plus de note du tout.
  await allerEcrire('roma');
  await publier({ note: 7, texte: LONGUE });
  assert.match(trouver('div', aLaClasse('annonce'))[0].textContent, /C’est la première : la note du site est de [0-9],[0-9]\.$/);
  await supprimerLaMienne();
  assert.match(trouver('div', aLaClasse('annonce'))[0].textContent, /Cette œuvre n’a plus de note\./);
  await toutEffacer('roma');
  await toutEffacer('breaking-bad');
  assert.deepEqual(erreurs, []);
});

test('un brouillon se retrouve : on quitte la page où l’on écrit, on revient, rien n’est perdu', async () => {
  await allerEcrire('dark');
  assert.equal(ecouteursDeLaFenetre.has('beforeunload'), false, 'rien à perdre : quitter ne demande rien');
  await remplir({ saison: 2, pour: 'Une intrigue tenue', texte: 'Un début', note: 8, rythme: 6, divulgache: true });
  // Le navigateur demande avant de quitter ou de recharger la page.
  let demande = false;
  ecouteursDeLaFenetre.get('beforeunload')({ preventDefault: () => { demande = true; } });
  assert.ok(demande);
  await aller('#/demonstration/methode');
  await aller('#/oeuvre/dark');
  const [reprendre] = trouver('a', (e) => e.textContent === 'Reprendre votre brouillon');
  await aller(reprendre.attributs.get('href'));
  assert.equal(champ('pour').value, 'Une intrigue tenue');
  assert.equal(champ('texte').value, 'Un début');
  assert.equal(champ('divulgache').checked, true);
  assert.deepEqual(trouver('input', (e) => e.checked && e.attributs.get('type') === 'radio').map((e) => e.value),
    ['2', '', '', '', '6', '8']);
  assert.match(trouver('div', aLaClasse('brouillon'))[0].textContent, /^Brouillon repris/);
  // Une autre œuvre n'en sait rien.
  await allerEcrire('parasite');
  assert.equal(champ('texte').value, '');
  assert.equal(trouver('div', aLaClasse('brouillon')).length, 0);
  // Tout effacé à la main : plus de brouillon, et le navigateur ne demande plus rien.
  await aller('#/ecrire/dark');
  await remplir({ saison: '', pour: '', texte: '', note: '', rythme: '', divulgache: false });
  assert.equal(ecouteursDeLaFenetre.has('beforeunload'), false);
  await aller('#/oeuvre/dark');
  assert.equal(trouver('a', (e) => e.textContent === 'Reprendre votre brouillon').length, 0);
  assert.deepEqual(erreurs, []);
});

test('la page aide à noter sans décider : ce qui manque, les critères, ses propres repères, un mot sur l’intrigue', async () => {
  await allerEcrire('get-out');
  const reste = () => trouver('p', aLaClasse('ecrire-reste'))[0].textContent;
  const reperes = () => trouver('p', aLaClasse('ecrire-reperes'))[0].textContent;
  assert.equal(reste(), 'Il manque votre texte (200 caractères au moins) et votre note.');
  await remplir({ texte: LONGUE, scenario: 9, rythme: 7 });
  assert.equal(reste(), 'Il manque votre note.');
  const [moyenne] = trouver('p', aLaClasse('ecrire-criteres'));
  assert.equal(moyenne.textContent, 'Vos critères vont de 7 à 9, 8,0 en moyenne : votre note peut s’en écarter.');
  const derniere = trouver('fieldset', aLaClasse('ecrire-etape')).at(-1);
  assert.equal(derniere.attributs.get('aria-describedby').split(' ')[0], moyenne.id, 'dit en entrant dans l’échelle');
  assert.equal(reperes(), '');
  await remplir({ note: 8 });
  assert.equal(reste(), 'Tout y est.');
  assert.equal(reperes(), '', 'aucune autre critique de la même personne : pas de repère');
  // Un mot qui annonce souvent la fin : un rappel à côté de la case, une fois le texte quitté, et jamais un refus.
  const rappel = trouver('p', aLaClasse('ecrire-rappel'))[0];
  assert.equal(rappel.attributs.get('role'), 'status');
  await remplir({ texte: `${LONGUE} Et à la fin, il part.` });
  assert.equal(rappel.textContent, '');
  await champ('texte').declencher('change');
  assert.equal(rappel.textContent, 'Votre texte dit « à la fin ». Si ce passage révèle l’intrigue, cochez cette case.');
  await remplir({ divulgache: true });
  assert.equal(rappel.textContent, '');
  await remplir({ divulgache: false });
  await publier({});
  assert.equal(titre(), 'Get Out');
  // La critique suivante a son repère : la note déjà mise à une autre œuvre.
  await allerEcrire('alien');
  await remplir({ note: 9 });
  assert.equal(reperes(), 'Dans vos critiques : plus que Get Out (8).');
  await remplir({ note: 8 });
  assert.equal(reperes(), 'Dans vos critiques : autant que Get Out.');
  await remplir({ note: '' });
  await toutEffacer('get-out');
  assert.equal(ecouteursDeLaFenetre.has('beforeunload'), false);
  assert.deepEqual(erreurs, []);
});

test('une œuvre sans critique : un seul bloc le dit, au lieu de tirets, et invite à écrire la première', async () => {
  for (const oeuvre of CATALOGUE.filter((o) => !EXEMPLES.some((c) => c.oeuvre === o.id))) {
    await aller(`#/oeuvre/${oeuvre.id}`);
    assert.doesNotMatch(vue.textContent, /—/, `${oeuvre.id} : aucun tiret`);
    assert.deepEqual(trouver('h2').map((e) => e.textContent), ['Synthèse par IA', 'En attente de notes', 'Œuvres voisines'], oeuvre.id);
    const invitations = trouver('a', (e) => e.attributs.get('href') === `#/ecrire/${oeuvre.id}`);
    assert.deepEqual(invitations.map((e) => e.textContent), ['Écrire une critique', 'Écrire la première critique']);
  }
  assert.deepEqual(erreurs, []);
});

test('aucune ligne ne commence par une ponctuation double : l’espace qui la précède, ou suit un guillemet, est insécable', async () => {
  const textes = (noeud) => noeud.enfants.flatMap((e) => (e instanceof FauxTexte ? [e.texte] : textes(e)));
  let insecables = 0;
  const pages = ['#/demonstration', '#/catalogue', '#/catalogue/texte/xyz', '#/demonstration/methode', '#/comparer', '#/comparer/parasite/dark',
    '#/ecrire/dark', '#/nulle-part', ...CATALOGUE.map((o) => `#/oeuvre/${o.id}`)];
  for (const page of pages) {
    await aller(page);
    for (const texte of textes(vue)) {
      assert.doesNotMatch(texte, / [:;?!»]|« /, `${page} : ${texte}`);
      insecables += texte.split('\u00a0').length - 1;
    }
  }
  assert.ok(insecables > 400, `${insecables} espaces insécables`);
  // Un texte qu'on met à jour suit la même règle.
  await aller('#/ecrire/dark');
  await remplir({ texte: LONGUE, scenario: 9, rythme: 7 });
  assert.match(textes(vue).join('\n'), /8,0 en moyenne\u00a0: votre note/);
  await remplir({ texte: '', scenario: '', rythme: '' });
  assert.deepEqual(erreurs, []);
});

test('la une : l’œuvre la mieux notée à l’affiche, et des rangées que deux boutons font défiler', async () => {
  await aller('#/demonstration');
  // L'œuvre à l'affiche : un titre de section qui mène à sa fiche, et la note du site.
  const [section] = trouver('section', (e) => classe(e) === 'a-l-affiche');
  assert.ok(section, 'la section de l’œuvre à l’affiche');
  const lien = [...section.descendants()].find((e) => e.nom === 'a');
  assert.match(lien.attributs.get('href'), /^#\/oeuvre\//);
  assert.equal(section.querySelector('h2').textContent, lien.textContent);
  const cite = section.querySelector('figcaption').querySelector('a');
  assert.match(cite.textContent, /^Lire la critique de compte-demo-[0-9]$/);
  // Les rangées : chacune a sa liste, et ses deux boutons disent laquelle ils font défiler, et dans quel sens.
  const rangees = trouver('section', (e) => classe(e) === 'rangee');
  assert.equal(rangees.length, 3);
  for (const rangee of rangees) {
    const liste = [...rangee.descendants()].find((e) => e.nom === 'ul');
    assert.ok(liste.enfants.length > 0, rangee.querySelector('h2').textContent);
    const boutons = [...rangee.descendants()].filter((e) => e.nom === 'button');
    assert.equal(boutons.length, 2);
    const pas = [];
    liste.scrollBy = ({ left }) => pas.push(left);
    for (const bouton of boutons) {
      assert.equal(bouton.attributs.get('aria-controls'), liste.id);
      assert.match(bouton.attributs.get('aria-label'), /faire défiler vers la (gauche|droite)$/);
      await bouton.declencher('click');
    }
    assert.ok(pas[0] < 0 && pas[1] > 0, `${pas}`);
  }
  // Les séries : toutes celles du catalogue, et rien qu'elles.
  const series = rangees.find((r) => r.querySelector('h2').textContent === 'Les séries');
  const nombreDeSeries = CATALOGUE.filter((o) => o.type === 'serie').length;
  assert.equal(series.querySelector('ul').enfants.length, nombreDeSeries);
  assert.deepEqual(erreurs, []);
});

const laCritique = (id) => trouver('article', (e) => e.id === `critique-${id}`)[0];

test('l’accueil mène à la critique qu’il cite, et non en haut de la fiche', async () => {
  await aller('#/demonstration');
  const liens = trouver('a', (e) => /\/critiques\//.test(e.attributs.get('href') ?? ''));
  // Les dernières critiques, et celle que cite l'œuvre à l'affiche.
  assert.equal(liens.length, trouver('article', aLaClasse('critique-breve')).length + 1);
  // Chacun dit laquelle : dans la liste des liens d'un lecteur d'écran, « Lire la critique » cinq fois ne dirait rien.
  assert.equal(new Set(liens.map((a) => a.textContent)).size, liens.length);
  let masquees = 0;
  for (const lien of liens) {
    const c = EXEMPLES.find((x) => x.id === lien.attributs.get('href').split('/').at(-1));
    assert.equal(lien.attributs.get('href'), adresseDesCritiques(c.oeuvre, c.id));
    assert.match(lien.textContent, c.divulgache ? /^La lire sur la fiche/ : /^Lire la critique/);
    assert.ok(lien.textContent.includes(c.auteur), lien.textContent);
    await aller(lien.attributs.get('href'));
    const oeuvre = CATALOGUE.find((o) => o.id === c.oeuvre);
    assert.equal(titre(), oeuvre.titre);
    assert.equal(globalThis.document.title, `${oeuvre.titre} : la critique de ${c.auteur} · ${SITE.nom}`);
    assert.equal(focalise, laCritique(c.id).querySelector('h3'), 'on arrive à la critique');
    // L'arrivée en fondu décale la page de quelques pixels : pas quand on vise un endroit précis.
    assert.ok(!vue.enfants[0].classes.has('entree'));
    if (c.divulgache) {
      masquees += 1;
      const [rideau] = dans(laCritique(c.id), (e) => e.attributs.has('aria-expanded'));
      assert.equal(rideau.attributs.get('aria-expanded'), 'false', 'son rideau reste fermé');
    }
  }
  assert.ok(masquees > 0 && masquees < liens.length);
  assert.deepEqual(erreurs, []);
});

test('la date d’une critique est son adresse : la prendre ne recharge ni ne dérange rien', async () => {
  await aller('#/oeuvre/dark');
  await choisir('ordre', 'severes');
  const [h1] = trouver('h1');
  for (const c of EXEMPLES.filter((x) => x.oeuvre === 'dark')) {
    const [date] = dans(laCritique(c.id), (e) => e.nom === 'a' && aLaClasse('critique-adresse')(e));
    assert.equal(date.attributs.get('href'), adresseDesCritiques('dark', c.id));
    assert.match(date.textContent, /^Le [0-9]{1,2}(er)? [a-zéû]+ [0-9]{4}/);
    // Le nom lu commence par le texte affiché (WCAG 2.5.3), et dit à quoi sert ce lien.
    assert.ok(date.attributs.get('aria-label').startsWith(date.textContent));
    assert.match(date.attributs.get('aria-label'), /adresse de cette critique$/);
    const etapes = historique.etapes.length;
    let retenus = 0;
    const clic = (touches = {}) => date.declencher('click', { preventDefault: () => { retenus += 1; }, ...touches });
    // Avec une touche, le navigateur ouvre l'adresse dans un autre onglet : la page ne s'en mêle pas.
    for (const touche of ['ctrlKey', 'metaKey', 'shiftKey', 'altKey']) {
      await clic({ [touche]: true });
    }
    assert.equal(retenus, 0);
    await clic();
    assert.equal(retenus, 1);
    assert.equal(globalThis.location.hash, adresseDesCritiques('dark', c.id));
    assert.equal(historique.etapes.length, etapes, 'aucune étape de plus');
    assert.equal(trouver('h1')[0], h1, 'la page n’est pas refaite');
    assert.equal(focalise, laCritique(c.id).querySelector('h3'));
    assert.match(globalThis.document.title, new RegExp(`^Dark : la critique de ${c.auteur} · `));
  }
  assert.deepEqual(critiquesLues(), ['ex-17', 'ex-55', 'ex-54', 'ex-18', 'ex-56', 'ex-16'], 'l’ordre choisi reste');
  await choisir('ordre', 'recentes');
  assert.deepEqual(erreurs, []);
});

test('une adresse qui vise une critique disparue le dit, et montre celles qui restent', async () => {
  for (const [adresse, combien] of [['#/oeuvre/dark/critiques/locale-99', 6], ['#/oeuvre/roma/critiques/ex-01', 0]]) {
    await aller(adresse);
    assert.notEqual(titre(), 'Page introuvable', adresse);
    const [message] = trouver('div', aLaClasse('annonce'));
    assert.equal(focalise, message);
    assert.match(message.textContent, /^Cette critique n’existe pas, ou n’existe plus/);
    assert.match(message.textContent, /recharge/, 'ce qu’on écrit ici ne reste que le temps de la visite');
    assert.equal(trouver('article').length, combien, adresse);
  }
  // Rien à lire : la fiche s'ouvre par le haut.
  await aller('#/oeuvre/roma/critiques');
  assert.equal(titre(), 'Roma');
  assert.equal(focalise.nom, 'h1');
  assert.deepEqual(erreurs, []);
});

test('écrire depuis l’adresse d’une critique : publier y ramène, sans étape de trop ; la supprimer le dit', async () => {
  await aller('#/catalogue');
  const depart = EXEMPLES.find((c) => c.oeuvre === 'amelie-poulain');
  await aller(adresseDesCritiques('amelie-poulain', depart.id));
  await aller('#/ecrire/amelie-poulain');
  const etapes = historique.etapes.length;
  await publier({ note: 7, texte: LONGUE });
  assert.equal(globalThis.location.hash, adresseDesCritiques('amelie-poulain', depart.id));
  assert.equal(historique.etapes.length, etapes);
  assert.equal(focalise, trouver('div', aLaClasse('annonce'))[0], 'le message d’abord');
  await precedent();
  assert.equal(titre(), 'Catalogue');
  // La sienne, à son adresse ; puis supprimée : c'est la suppression qui se dit, pas une critique introuvable.
  await aller('#/oeuvre/amelie-poulain');
  const [mienne] = trouver('article', aLaClasse('critique-mienne'));
  await aller(adresseDesCritiques('amelie-poulain', mienne.id.replace('critique-', '')));
  assert.match(globalThis.document.title, / : votre critique · /);
  await supprimerLaMienne();
  assert.match(trouver('div', aLaClasse('annonce'))[0].textContent, /^Votre critique est supprimée\./);
  await toutEffacer('amelie-poulain');
  assert.deepEqual(erreurs, []);
});

test('un lien vers le barème mène à la règle dont il parle, et Précédent rend la place où l’on en était', async () => {
  const liens = new Map();
  for (const page of ['#/demonstration', '#/oeuvre/parasite', '#/oeuvre/roma', '#/comparer/parasite/dark']) {
    await aller(page);
    for (const lien of trouver('a', (e) => /^#\/(?:demonstration\/)?methode/.test(e.attributs.get('href') ?? ''))) {
      liens.set(lien.attributs.get('href'), lien.textContent);
    }
  }
  assert.deepEqual([...liens.keys()].sort(), ['#/demonstration/methode', '#/methode/confiance', '#/methode/fourchette', '#/methode/note']);
  await aller('#/demonstration/methode');
  const regles = trouver('section', aLaClasse('etape')).map((e) => e.querySelector('h2'));
  assert.deepEqual(regles.map((h) => h.id), SUJETS_DE_LA_METHODE.map((sujet) => `methode-${sujet}`));
  assert.ok(regles.every((h) => h.attributs.get('tabindex') === '-1'));
  assert.equal(focalise.nom, 'h1');
  for (const sujet of SUJETS_DE_LA_METHODE) {
    await aller(adresseDeLaMethode(sujet));
    assert.equal(titre(), 'Comment les notes sont calculées');
    assert.equal(focalise.id, `methode-${sujet}`);
  }
  // Au retour, la place d'avant l'emporte sur la règle.
  await aller('#/oeuvre/parasite');
  const defilements = [];
  const defiler = globalThis.window.scrollTo;
  globalThis.window.scrollTo = (x, y) => defilements.push(y);
  focalise = null;
  await precedent();
  globalThis.window.scrollTo = defiler;
  assert.equal(defilements.length, 1);
  assert.notEqual(focalise?.id, `methode-${SUJETS_DE_LA_METHODE.at(-1)}`);
  assert.deepEqual(erreurs, []);
});

test('le site dit ce qu’il vérifie et ce qu’il ne vérifie pas, et le rappelle là où on lit les critiques', async () => {
  await aller('#/methode/confiance');
  const [regle] = trouver('section', (e) => aLaClasse('etape')(e) && e.querySelector('h2').id === 'methode-confiance');
  const listes = dans(regle, aLaClasse('controles-liste'));
  assert.deepEqual(listes.map((l) => [l.nom, l.attributs.get('aria-labelledby')]),
    [['ul', 'titre-verifie'], ['ul', 'titre-non-verifie']]);
  assert.deepEqual(dans(regle, (e) => e.nom === 'h3').map((e) => [e.id, e.textContent]),
    [['titre-verifie', 'Vérifié'], ['titre-non-verifie', 'Pas vérifié']]);
  assert.match(listes[0].textContent, /Une seule critique par compte et par œuvre/);
  assert.match(listes[1].textContent, /a vu l’œuvre/);
  assert.match(listes[1].textContent, /deux comptes/);
  assert.match(regle.textContent, /ne tournent que dans votre navigateur/, 'une démonstration ne garantit rien');
  assert.match(regle.textContent, /compte-demo-…/);
  for (const [id, attendu] of [['parasite', 1], ['dark', 1], ['roma', 0]]) {
    await aller(`#/oeuvre/${id}`);
    const rappels = trouver('p', aLaClasse('critiques-confiance'));
    assert.equal(rappels.length, attendu, id);
    if (attendu > 0) {
      assert.match(rappels[0].textContent, /^Personne n’a vérifié que leurs auteurs ont vu /);
      assert.equal(rappels[0].querySelector('a').attributs.get('href'), '#/methode/confiance');
    }
  }
  assert.deepEqual(erreurs, []);
});

test('le barème : huit règles numérotées, l’exemple, les paliers de fiabilité, les critères', async () => {
  await aller('#/demonstration/methode');
  const etapes = trouver('section', (e) => /\betape\b/.test(classe(e)));
  assert.equal(etapes.length, 8);
  assert.ok(etapes.every((e) => classe(e) === 'bloc etape'), 'une même forme pour toutes');
  assert.equal(trouver('p', (e) => classe(e) === 'formule').length, 2, 'la note et sa fourchette');
  const [resultat] = trouver('strong', (e) => classe(e) === 'exemple-resultat');
  assert.match(resultat.textContent, /^[0-9]+,[0-9]$/);
  // Les trois paliers, comme la fiche les montre : un, deux puis trois témoins allumés, masqués aux lecteurs
  // d'écran, et la phrase de la fiche.
  const paliers = trouver('li', (e) => classe(e).startsWith('fiabilite '));
  assert.deepEqual(paliers.map(classe), ['fiabilite fiabilite-provisoire', 'fiabilite fiabilite-a-confirmer',
    'fiabilite fiabilite-solide']);
  paliers.forEach((li, i) => {
    const [temoins, texte] = li.enfants;
    assert.equal(temoins.attributs.get('aria-hidden'), 'true');
    assert.equal(temoins.enfants.filter((t) => classe(t) === 'temoin temoin-allume').length, i + 1);
    assert.match(texte.textContent, /^note (provisoire|à confirmer|solide) : /);
  });
  const criteres = trouver('li', (e) => classe(e) === 'critere');
  assert.deepEqual(criteres.map((li) => li.textContent), CRITERES.map(({ nom }) => nom));
  // Ranger par critère suit la règle de la note ; la moyenne du site pour chacun est donnée.
  const { parCritere } = aPrioriDuSite(EXEMPLES);
  const [regleDesCriteres] = trouver('section', (e) => aLaClasse('etape')(e) && e.querySelector('h2').id === 'methode-criteres');
  for (const { cle, nom } of CRITERES) {
    assert.ok(regleDesCriteres.textContent.includes(`${nom.toLowerCase()} ${formaterNote(parCritere[cle])}`), nom);
  }
  // L'adresse inconnue : une phrase, et un bouton de retour.
  await aller('#/nulle-part');
  assert.equal(titre(), 'Page introuvable');
  assert.equal(trouver('a', (e) => e.attributs.get('href') === '#/').length, 1);
  assert.deepEqual(erreurs, []);
});

test('la fiche explique sa note avec ses propres nombres : on refait le calcul affiché et on retombe dessus', async () => {
  const nombre = (texte) => Number(texte.replace(',', '.'));
  const notees = new Set(EXEMPLES.map((c) => c.oeuvre));
  for (const oeuvre of CATALOGUE) {
    await aller(`#/oeuvre/${encodeURIComponent(oeuvre.id)}`);
    const [bloc] = trouver('section', (e) => classe(e) === 'bloc bloc-pourquoi');
    const [fourchette] = trouver('p', (e) => classe(e) === 'fourchette');
    if (!notees.has(oeuvre.id)) {
      assert.equal(bloc, undefined, `${oeuvre.id} : rien à expliquer sans critique`);
      assert.equal(fourchette, undefined);
      continue;
    }
    const dedans = [...bloc.descendants()];
    const affichee = trouver('span', (e) => classe(e) === 'note-valeur')[0].textContent;
    const siennes = EXEMPLES.filter((c) => c.oeuvre === oeuvre.id);
    // Le calcul, refait avec les nombres tels qu'ils s'affichent, sans rien arrondir en route.
    const calcul = dedans.find((e) => classe(e) === 'calcul').textContent;
    const m = calcul.match(/^\(([0-9]+) × ([0-9]+,[0-9]{2}) \+ ([0-9]+)\) ÷ ([0-9]+) = ([0-9]+,[0-9])$/u);
    assert.ok(m, calcul);
    const [, avance, moyenneDuSite, somme, total, resultat] = m;
    assert.equal(resultat, affichee, oeuvre.id);
    const refait = (nombre(avance) * nombre(moyenneDuSite) + nombre(somme)) / nombre(total);
    assert.equal((Math.round(refait * 10) / 10).toFixed(1).replace('.', ','), affichee, `${oeuvre.id} : ${calcul}`);
    assert.equal(nombre(somme), siennes.reduce((s, c) => s + c.note, 0));
    assert.equal(nombre(total), nombre(avance) + siennes.length);
    // Le titre pose la question : la note du site et, si elle diffère, la moyenne simple.
    const question = bloc.querySelector('h2').textContent;
    const simple = trouver('div', (e) => classe(e) === 'chiffre').find((e) => e.textContent.startsWith('Moyenne simple'))
      .querySelector('dd').textContent;
    assert.equal(question, simple === affichee ? `Pourquoi ${affichee} ?` : `Pourquoi ${affichee} et pas ${simple} ?`);
    // Les deux parts font 100 %.
    const parts = dedans.filter((e) => classe(e) === 'balance-part').map((e) => parseInt(e.textContent, 10));
    assert.equal(parts.length, 2);
    assert.equal(parts[0] + parts[1], 100);
    // La fourchette contient la note.
    const [, bas, haut] = fourchette.textContent.match(/entre ([0-9]+,[0-9]) et ([0-9]+,[0-9])/);
    assert.ok(nombre(bas) < nombre(affichee) && nombre(affichee) < nombre(haut), `${bas} ${affichee} ${haut}`);
  }
  assert.deepEqual(erreurs, []);
});

test('le désaccord : en points sur la fiche, puis en clair sous l’histogramme', async () => {
  for (const oeuvre of CATALOGUE) {
    await aller(`#/oeuvre/${encodeURIComponent(oeuvre.id)}`);
    const notes = EXEMPLES.filter((c) => c.oeuvre === oeuvre.id).map((c) => c.note);
    const ecart = desaccord(dixCompteurs(notes));
    const tuile = trouver('div', aLaClasse('chiffre')).find((e) => e.textContent.startsWith('Désaccord'));
    const [phrase] = trouver('p', aLaClasse('desaccord'));
    if (notes.length === 0) {
      assert.equal(tuile, undefined, oeuvre.id);
      assert.equal(phrase, undefined, oeuvre.id);
      continue;
    }
    assert.equal(tuile.querySelector('dd').textContent, formaterNote(ecart), oeuvre.id);
    if (notes.length === 1) {
      assert.match(phrase.textContent, /^Une seule critique/);
    } else {
      const [, mots, points, unite] = phrase.textContent
        .match(/^Avis (proches|partagés|opposés) : .* s’écartent de ([0-9]+,[0-9]) (points?)(?: en moyenne)?\.$/);
      // Le mot suit l'écart tel qu'il s'affiche : 1,47 se lit « 1,5 », et se dit partagé.
      const lu = Math.round(ecart * 10) / 10;
      assert.equal(mots, lu < 1.5 ? 'proches' : lu < 3 ? 'partagés' : 'opposés', oeuvre.id);
      assert.equal(points, formaterNote(ecart), oeuvre.id);
      assert.equal(unite, Number(points.replace(',', '.')) >= 2 ? 'points' : 'point', oeuvre.id);
    }
  }
  assert.deepEqual(erreurs, []);
});

test('au plus trois points par camp : le reste se compte, et se lit dans les critiques', async () => {
  await allerEcrire('sept-samourais');
  await publier({ note: 4, pour: 'La pluie de la dernière bataille', contre: 'Une première heure bien lente', texte: LONGUE });
  const [pour, contre] = trouver('div', aLaClasse('camp'));
  const points = (camp) => dans(camp, aLaClasse('camp-texte')).map((p) => p.textContent);
  // Le pour : les plus enthousiastes d'abord ; celui de la note la plus basse attend plus bas.
  assert.equal(points(pour).length, 3);
  assert.ok(!points(pour).includes('La pluie de la dernière bataille'));
  assert.equal(dans(pour, aLaClasse('camp-suite'))[0].textContent, 'Et 3 dans les critiques, plus bas.');
  assert.ok(trouver('article', aLaClasse('critique-mienne'))[0].textContent.includes('La pluie de la dernière bataille'));
  // Le contre : les plus sévères d'abord ; tout y tient, rien à compter.
  assert.equal(points(contre)[0], 'Une première heure bien lente');
  assert.equal(dans(contre, aLaClasse('camp-suite')).length, 0);
  await toutEffacer('sept-samourais');
  assert.deepEqual(erreurs, []);
});

test('le pour et le contre, face à face : rien d’un divulgâchis, chaque point marqué et relié à sa critique', async () => {
  for (const oeuvre of CATALOGUE) {
    await aller(`#/oeuvre/${encodeURIComponent(oeuvre.id)}`);
    const siennes = EXEMPLES.filter((c) => c.oeuvre === oeuvre.id);
    const [bloc] = leFaceAFace();
    if (siennes.length === 0) {
      assert.equal(bloc, undefined, `${oeuvre.id} : rien à opposer sans critique`);
      continue;
    }
    assert.equal(bloc.querySelector('h2').textContent, 'Le pour et le contre');
    const camps = dans(bloc, aLaClasse('camp'));
    assert.deepEqual(camps.map((c) => c.querySelector('h3').textContent), ['Pour', 'Contre']);
    ['pour', 'contre'].forEach((cle, i) => {
      const attendus = siennes.filter((c) => c[cle] !== null && !c.divulgache);
      const points = dans(camps[i], aLaClasse('camp-point'));
      // Au plus trois : les notes les plus hautes pour le pour, les plus basses pour le contre ; le reste se compte.
      const montres = points.map((p) => attendus.find((c) => c[cle] === p.querySelector('p').textContent));
      assert.ok(montres.every((c) => c !== undefined), `${oeuvre.id}, ${cle}`);
      assert.equal(new Set(montres).size, Math.min(3, attendus.length), `${oeuvre.id}, ${cle}`);
      assert.equal(points.length, Math.min(3, attendus.length), `${oeuvre.id}, ${cle}`);
      const nets = attendus.map((c) => c.note).sort((a, b) => (cle === 'pour' ? b - a : a - b)).slice(0, 3);
      assert.deepEqual(montres.map((c) => c.note), nets, `${oeuvre.id}, ${cle}`);
      if (attendus.length > 3) {
        assert.match(camps[i].textContent, new RegExp(`Et ${attendus.length - 3} dans les critiques, plus bas`), `${oeuvre.id}, ${cle}`);
      }
      for (const p of points) {
        assert.match(p.textContent, /compte-demo-[0-9], [0-9]+ sur 10 exemple de démonstration$/);
      }
      // Un camp vide le dit, au lieu de laisser croire que tout le monde est d'accord.
      assert.equal(dans(camps[i], aLaClasse('camp-vide')).length, attendus.length === 0 ? 1 : 0, oeuvre.id);
      // Une critique masquée ne montre rien de ce qu'elle dit, mais on sait qu'elle dit quelque chose.
      const masquees = siennes.filter((c) => c[cle] !== null && c.divulgache);
      for (const c of masquees) {
        assert.ok(!bloc.textContent.includes(c[cle]), `${c.id} : ${c[cle]}`);
      }
      assert.equal(/critiques? masquées?/.test(camps[i].textContent), masquees.length > 0, `${oeuvre.id}, ${cle}`);
    });
  }
  // D'un point à sa critique : le titre de la bonne critique reçoit le focus.
  await aller('#/oeuvre/dark');
  const [reserve] = dans(leFaceAFace()[0], (e) => e.nom === 'button'
    && /compte-demo-4/.test(e.textContent));
  assert.equal(reserve.attributs.get('aria-label'), 'Lire la critique de compte-demo-4, 6 sur 10');
  const recus = [];
  for (const h3 of trouver('h3', aLaClasse('critique-titre'))) {
    assert.equal(h3.attributs.get('tabindex'), '-1');
    h3.focus = () => recus.push(h3.textContent);
  }
  await reserve.declencher('click');
  assert.deepEqual(recus, ['compte-demo-4']);
  assert.deepEqual(erreurs, []);
});

test('les critiques se rangent par date, par enthousiasme ou par sévérité, et l’ordre est toujours dit', async () => {
  const statut = () => trouver('p', (e) => e.attributs.get('role') === 'status')[0].textContent;
  await aller('#/oeuvre/dark');
  assert.deepEqual(critiquesLues(), ['ex-18', 'ex-56', 'ex-17', 'ex-55', 'ex-16', 'ex-54']);
  assert.equal(statut(), 'Les plus récentes d’abord.');
  // Ouvrir le divulgâchis, puis changer d'ordre : la critique ouverte le reste.
  const [rideau] = trouver('button', (e) => e.attributs.get('aria-expanded') === 'false');
  await rideau.declencher('click');
  await choisir('ordre', 'severes');
  assert.deepEqual(critiquesLues(), ['ex-17', 'ex-55', 'ex-54', 'ex-18', 'ex-56', 'ex-16']);
  assert.equal(statut(), 'Les plus sévères d’abord.');
  assert.equal(trouver('button', (e) => e.attributs.get('aria-expanded') === 'true')[0], rideau);
  // Le choix vaut pour la visite.
  await aller('#/oeuvre/sept-samourais');
  assert.equal(statut(), 'Les plus sévères d’abord.');
  await choisir('ordre', 'enthousiastes');
  assert.deepEqual(critiquesLues(), ['ex-01', 'ex-03', 'ex-02', 'ex-37', 'ex-38']);
  await choisir('ordre', 'recentes');
  // Une seule critique : rien à ranger. Aucun exemple n'est plus seul sur son œuvre : c'est celle du visiteur.
  await allerEcrire('roma');
  await publier({ note: 7, texte: LONGUE });
  assert.equal(trouver('article').length, 1);
  assert.equal(trouver('input', (e) => e.attributs.get('name') === 'ordre').length, 0);
  await toutEffacer('roma');
  assert.deepEqual(erreurs, []);
});

test('une colonne de l’histogramme mène à ses critiques ; un bouton rend toutes les autres', async () => {
  await aller('#/oeuvre/dark');
  const colonnes = trouver('button', aLaClasse('colonne'));
  assert.deepEqual(colonnes.map((b) => b.attributs.get('aria-label')),
    ['Lire la critique à 6 sur 10', 'Lire la critique à 7 sur 10', 'Lire la critique à 8 sur 10', 'Lire les 3 critiques à 9 sur 10']);
  // Les notes que personne n'a données ne se lisent ni ne s'activent.
  const vides = trouver('span', aLaClasse('colonne-vide'));
  assert.equal(vides.length, 6);
  assert.ok(vides.every((v) => v.attributs.get('aria-hidden') === 'true'));
  const [titreDesCritiques] = trouver('h2', (e) => e.id === 'titre-critiques');
  let focus = 0;
  titreDesCritiques.focus = () => {
    focus += 1;
  };
  await colonnes[3].declencher('click');
  assert.equal(focus, 1);
  assert.deepEqual(critiquesLues(), ['ex-18', 'ex-56', 'ex-16']);
  const statut = () => trouver('p', (e) => e.attributs.get('role') === 'status')[0].textContent;
  assert.equal(statut(), 'Seulement celles à 9 sur 10 : 3 sur 6, les plus récentes d’abord.');
  const toutes = () => trouver('button', (e) => e.textContent === 'Toutes les critiques');
  await toutes()[0].declencher('click');
  assert.equal(critiquesLues().length, 6);
  assert.equal(toutes().length, 0);
  // Aller à une critique que le filtre cachait la rend d'abord visible.
  await colonnes[0].declencher('click');
  assert.deepEqual(critiquesLues(), ['ex-17']);
  await dans(leFaceAFace()[0], (e) => e.nom === 'button'
    && /compte-demo-3/.test(e.textContent))[0].declencher('click');
  assert.equal(critiquesLues().length, 6);
  assert.deepEqual(erreurs, []);
});

test('« j’ai vu » : un seul geste ouvre les critiques masquées d’une œuvre, pour la visite', async () => {
  await aller('#/oeuvre/parasite');
  const geste = () => trouver('button', aLaClasse('deja-vu'))[0];
  const rideaux = () => trouver('button', (e) => e.attributs.has('aria-expanded'));
  assert.equal(geste().textContent, 'J’ai vu ce film : ouvrir la critique masquée');
  assert.deepEqual(rideaux().map((b) => b.attributs.get('aria-expanded')), ['false']);
  await geste().declencher('click');
  assert.deepEqual(rideaux().map((b) => b.attributs.get('aria-expanded')), ['true']);
  assert.equal(geste().textContent, 'Refermer la critique masquée');
  // Ailleurs, rien ne s'ouvre ; au retour, le choix tient.
  await aller('#/oeuvre/dark');
  assert.equal(geste(), undefined, 'une série demande où l’on en est, pas si on l’a vue');
  assert.deepEqual(rideaux().map((b) => b.attributs.get('aria-expanded')), ['false']);
  await aller('#/oeuvre/parasite');
  assert.deepEqual(rideaux().map((b) => b.attributs.get('aria-expanded')), ['true']);
  await geste().declencher('click');
  assert.deepEqual(rideaux().map((b) => b.attributs.get('aria-expanded')), ['false']);
  // Sans divulgâchis, pas de bouton.
  await aller('#/oeuvre/sept-samourais');
  assert.equal(geste(), undefined);
  assert.deepEqual(erreurs, []);
});

test('une série : dire où l’on en est ouvre les critiques qui ne révèlent rien de plus loin', async () => {
  await aller('#/oeuvre/dark');
  const rideau = () => trouver('button', (e) => e.attributs.has('aria-expanded'))[0];
  const etat = () => rideau().attributs.get('aria-expanded');
  const radios = () => trouver('input', (e) => e.attributs.get('name') === 'avancement');
  assert.match(rideau().textContent, /révèle des éléments de l’intrigue, jusqu’à la saison 3\./);
  assert.deepEqual(radios().map((r) => [r.value, r.checked]), [['0', true], ['1', false], ['2', false], ['3', false]]);
  for (const [vues, attendu] of [['2', 'false'], ['3', 'true'], ['1', 'false'], ['3', 'true']]) {
    await choisir('avancement', vues);
    assert.equal(etat(), attendu, `saison ${vues}`);
  }
  // Une critique qui révèle une saison que l'on a vue s'ouvre avant la dernière.
  await allerEcrire('dark');
  await publier({ saison: 1, note: 5, texte: LONGUE, divulgache: true });
  await choisir('avancement', '1');
  assert.deepEqual(trouver('button', (e) => e.attributs.has('aria-expanded')).map((b) => b.attributs.get('aria-expanded')),
    ['true', 'false'], 'la sienne, à la saison 1, puis celle de la saison 3');
  // Le choix tient d'une page à l'autre, et ne déborde pas sur une autre série.
  await aller('#/oeuvre/breaking-bad');
  assert.deepEqual(radios().filter((r) => r.checked).map((r) => r.value), ['0']);
  await aller('#/oeuvre/dark');
  assert.deepEqual(radios().filter((r) => r.checked).map((r) => r.value), ['1']);
  // Rien de masqué, une seule saison ou un film : rien à demander.
  for (const id of ['fleabag', 'chernobyl', 'parasite']) {
    await aller(`#/oeuvre/${id}`);
    assert.equal(radios().length, 0, id);
  }
  await toutEffacer('dark');
  assert.deepEqual(erreurs, []);
});

test('ce que l’on a dit une fois ne se redemande pas : la fiche et la page où l’on écrit se répondent', async () => {
  const cochees = (nom) => trouver('input', (e) => e.attributs.get('name') === nom && e.checked).map((e) => e.value);
  const rideau = () => trouver('button', (e) => e.attributs.has('aria-expanded'))[0].attributs.get('aria-expanded');
  await aller('#/oeuvre/dark');
  await choisir('avancement', '2');
  await aller('#/ecrire/dark');
  assert.deepEqual(cochees('saison'), ['2'], 'déjà dit sur la fiche');
  assert.equal(ecouteursDeLaFenetre.has('beforeunload'), false, 'ce n’est pas un brouillon');
  // Dans l'autre sens : qui publie dit où il en est, et la fiche ouvre ce qui ne va pas plus loin.
  await publier({ saison: 3, note: 8, texte: LONGUE });
  assert.deepEqual([cochees('avancement'), rideau()], [['3'], 'true']);
  await toutEffacer('dark');
  // Un film que l'on critique, on l'a vu.
  await allerEcrire('parasite');
  await publier({ note: 8, texte: LONGUE });
  const geste = trouver('button', aLaClasse('deja-vu'))[0];
  assert.deepEqual([rideau(), geste.textContent], ['true', 'Refermer la critique masquée']);
  await geste.declencher('click');
  assert.equal(rideau(), 'false');
  await toutEffacer('parasite');
  assert.deepEqual(erreurs, []);
});

test('les rangs ne départagent pas deux notes qui s’affichent pareil, et une note provisoire le dit sur sa carte', async () => {
  await aller('#/demonstration');
  const [mieuxNotees] = trouver('section', (e) => classe(e) === 'rangee');
  const cartes = dans(mieuxNotees, aLaClasse('carte'));
  assert.equal(cartes.length, 10);
  const parNote = new Map();
  for (const carte of cartes) {
    const dedans = [...carte.descendants()];
    const note = dedans.find((e) => /^note-nombre\b/.test(classe(e))).textContent;
    const rang = dedans.find((e) => classe(e) === 'carte-rang').textContent;
    parNote.set(note, [...(parNote.get(note) ?? []), rang]);
    // Tous les exemples ont au moins cinq avis : aucune de ces notes n'est provisoire.
    assert.doesNotMatch(carte.textContent, /note provisoire/);
  }
  assert.ok([...parNote.values()].some((rangs) => rangs.length > 1), 'au moins deux notes affichées égales');
  for (const [note, rangs] of parNote) {
    assert.equal(new Set(rangs).size, 1, `${note} : ${rangs}`);
    assert.equal(/ex æquo/.test(rangs[0]), rangs.length > 1, `${note} : ${rangs[0]}`);
  }
  // Le classement dit lui-même ce qu'il vaut.
  assert.match(mieuxNotees.querySelector('p').textContent, /[0-9]+ autres? œuvres? pourraient? encore passer en tête/);
  // Au catalogue, une œuvre sans critique n'est pas « provisoire » : elle n'a pas de note.
  await aller('#/catalogue');
  const vide = trouver('span', (e) => classe(e) === 'carte-note carte-note-vide')[0];
  assert.equal(vide.textContent, 'Pas encore de critique');
  // Une œuvre que le visiteur est seul à noter : sa note, elle, est provisoire, et sa carte est la seule à le dire.
  await allerEcrire('roma');
  await publier({ note: 10, texte: LONGUE });
  await aller('#/catalogue');
  const provisoires = trouver('ul', aLaClasse('grille'))[0].children.filter((li) => /note provisoire/.test(li.textContent));
  assert.deepEqual(provisoires.map((li) => li.children[0].attributs.get('href')), ['#/oeuvre/roma']);
  await toutEffacer('roma');
  assert.deepEqual(erreurs, []);
});

test('le catalogue : les pastilles filtrent, et la salle vide rend tout le catalogue d’un clic', async () => {
  await aller('#/catalogue');
  const cartes = () => trouver('ul', aLaClasse('grille'))[0]?.children.length ?? 0;
  const statut = () => trouver('p', (e) => e.attributs.get('role') === 'status')[0].textContent;
  assert.equal(cartes(), CATALOGUE.length);
  assert.match(statut(), new RegExp(`^${CATALOGUE.length} titres, les mieux notés d’abord$`));
  // Le type « Séries », choisi en pastille (un bouton radio) : seules les séries restent.
  const radios = (nom) => trouver('input', (e) => e.attributs.get('type') === 'radio' && e.attributs.get('name') === nom);
  assert.deepEqual(radios('type').map((r) => r.value), ['', 'film', 'serie']);
  await choisir('type', 'serie');
  assert.equal(cartes(), CATALOGUE.filter((o) => o.type === 'serie').length);
  assert.ok(radios('genre').length >= 10, 'chaque genre est un mot à choisir');
  await choisir('type', '');
  await choisir('tri', 'titre');
  assert.match(statut(), /par ordre alphabétique$/);
  // Les plus discutées : l'écart qui les range se lit sur chaque carte, et rien sur celles qu'une seule personne a
  // notées.
  await choisir('tri', 'discute');
  assert.match(statut(), /ceux qui divisent le plus d’abord$/);
  assert.equal(regleDuTri().querySelector('a').attributs.get('href'), '#/methode/desaccord');
  const [discutees] = trouver('ul', aLaClasse('grille'));
  assert.match(discutees.enfants[0].textContent, /Le Fabuleux Destin d’Amélie Poulain.*[0-9],[0-9] points d’écart/);
  assert.equal(dans(discutees, aLaClasse('carte-mention')).length,
    CATALOGUE.filter((o) => EXEMPLES.filter((c) => c.oeuvre === o.id).length >= 2).length);
  await choisir('tri', 'titre');
  assert.equal(trouver('span', aLaClasse('carte-mention')).length, 0);
  assert.equal(regleDuTri(), undefined, 'l’ordre va de soi');
  // Une recherche sans réponse : la salle vide, et son bouton remet tout.
  const recherche = trouver('input', (e) => e.attributs.get('type') === 'search')[0];
  recherche.value = 'zzzz';
  await recherche.declencher('input');
  assert.equal(cartes(), 0);
  assert.equal(statut(), 'Rien trouvé avec ces filtres.');
  const [toutReafficher] = trouver('button', (e) => e.textContent === 'Voir tous les titres');
  assert.ok(toutReafficher, 'le bouton de la salle vide');
  await toutReafficher.declencher('click');
  assert.equal(cartes(), CATALOGUE.length);
  assert.equal(recherche.value, '');
  assert.equal(radios('tri').find((r) => r.checked).value, 'note');
  assert.deepEqual(erreurs, []);
});

// Le mot de l'adresse pour chaque critère, et ce que le compte des œuvres en dit.
const TRIS_PAR_CRITERE = {
  scenario: ['scenario', 'pour le scénario'],
  interpretation: ['interpretation', 'pour l’interprétation'],
  imageSon: ['image-et-son', 'pour l’image et le son'],
  rythme: ['rythme', 'pour le rythme'],
};

/** Sous les tris : la phrase qui dit comment un chiffre pèse dans l'ordre, ou rien quand l'ordre va de soi. */
const regleDuTri = () => trouver('div', aLaClasse('tri-regle'))[0].enfants[0];

test('le catalogue garde ses cartes : trier les déplace, chercher les met de côté, rien n’est redessiné', async () => {
  await aller('#/catalogue');
  const cartes = () => new Map((trouver('ul', aLaClasse('grille'))[0]?.children ?? [])
    .map((li) => [li.children[0].attributs.get('href'), li]));
  const memes = (a, b) => [...a].every(([href, li]) => b.get(href) === li);
  const auDepart = cartes();
  assert.equal(auDepart.size, CATALOGUE.length);
  await choisir('tri', 'titre');
  assert.notDeepEqual([...cartes().keys()], [...auDepart.keys()], 'l’ordre a changé');
  assert.ok(memes(auDepart, cartes()), 'mais pas les cartes');
  const recherche = trouver('input', (e) => e.attributs.get('id') === 'filtre-texte')[0];
  const chercher = (texte) => {
    recherche.value = texte;
    return recherche.declencher('input');
  };
  await chercher('dark');
  assert.ok(cartes().size > 0 && cartes().size < CATALOGUE.length);
  assert.ok(memes(cartes(), auDepart));
  await chercher('xyzxyz');
  assert.equal(cartes().size, 0, 'la salle vide');
  await chercher('');
  await choisir('tri', 'note');
  assert.deepEqual([...cartes().keys()], [...auDepart.keys()]);
  assert.ok(memes(auDepart, cartes()), 'les cartes mises de côté sont revenues telles quelles');
  assert.deepEqual(erreurs, []);
});

test('le catalogue se range par critère : la carte dit la moyenne et ses avis, les œuvres sans avis ferment la marche', async () => {
  assert.deepEqual(Object.keys(TRIS_PAR_CRITERE), CRITERES.map((c) => c.cle), 'chaque critère a son tri');
  for (const { cle, nom } of CRITERES) {
    const [mot, enClair] = TRIS_PAR_CRITERE[cle];
    await aller(`#/catalogue/tri/${mot}`);
    assert.equal(cochee('tri'), mot);
    assert.equal(trouver('p', aLaClasse('compte-resultats'))[0].textContent,
      `${CATALOGUE.length} titres, les mieux notés ${enClair} d’abord`);
    // Un 10 donné par une personne vient après un 9,3 donné par trois : la page dit pourquoi, et où est le calcul.
    assert.match(regleDuTri().textContent, /^Plus un chiffre vient de personnes différentes, plus il pèse/);
    assert.equal(regleDuTri().querySelector('a').attributs.get('href'), '#/methode/criteres');
    // Le calcul, refait à la main : cinq notes d'avance à la moyenne du site pour ce critère.
    const avis = (id) => EXEMPLES.filter((c) => (id === null || c.oeuvre === id) && c.criteres[cle] !== null)
      .map((c) => c.criteres[cle]);
    const somme = (notes) => notes.reduce((s, n) => s + n, 0);
    const duSite = somme(avis(null)) / avis(null).length;
    const ponderee = (id) => (5 * duSite + somme(avis(id))) / (5 + avis(id).length);
    const cartes = trouver('ul', aLaClasse('grille'))[0].children.map((li) => li.children[0]);
    const ids = cartes.map((a) => a.attributs.get('href').split('/').at(-1));
    assert.equal(ids.length, CATALOGUE.length);
    const notees = ids.filter((id) => avis(id).length > 0);
    assert.ok(notees.length > 10);
    assert.deepEqual(ids.slice(0, notees.length), notees, 'les œuvres sans avis à la fin');
    ids.forEach((id, i) => {
      const mentions = dans(cartes[i], aLaClasse('carte-mention')).map((e) => e.textContent);
      if (i >= notees.length) {
        assert.deepEqual(mentions, [], id);
        return;
      }
      assert.ok(i === 0 || ponderee(ids[i - 1]) > ponderee(id) - 1e-9, `${nom} : ${ids[i - 1]} avant ${id}`);
      const n = avis(id).length;
      assert.deepEqual(mentions, [`${nom} : ${formaterNote(somme(avis(id)) / n)} (${n} avis)`]);
    });
  }
  // Le nom du critère dans une critique n'est pas celui de l'adresse : une seule adresse par tri.
  await aller('#/catalogue/tri/imageSon');
  assert.equal(titre(), 'Page introuvable');
  assert.deepEqual(erreurs, []);
});

test('l’accueil et la fiche mènent aux mieux notées de chaque critère', async () => {
  // Le lien « Retour au catalogue », en haut d'une fiche, peut dire un tri lui aussi : on ne lit que les phrases d'aide.
  const versUnTri = () => trouver('p', aLaClasse('aide')).flatMap((p) => dans(p, (e) => e.nom === 'a'
    && e.attributs.get('href').startsWith('#/catalogue/tri/')));
  for (const page of ['#/demonstration', '#/oeuvre/dark']) {
    await aller(page);
    const liens = versUnTri();
    assert.deepEqual(liens.map((a) => a.attributs.get('href')),
      CRITERES.map(({ cle }) => `#/catalogue/tri/${TRIS_PAR_CRITERE[cle][0]}`), page);
    assert.deepEqual(liens.map((a) => a.textContent), CRITERES.map(({ nom }) => nom.toLowerCase()));
  }
  // Rien à ranger par critère sur la fiche d'une œuvre que personne n'a notée.
  await aller('#/oeuvre/roma');
  assert.equal(versUnTri().length, 0);
  assert.deepEqual(erreurs, []);
});

test('chaque bouton radio partage la place de son étiquette, seul avec elle : le focus et le doigt l’y trouvent', async () => {
  let vus = 0;
  for (const page of ['#/catalogue', '#/ecrire/dark', '#/ecrire/roma', '#/oeuvre/dark', '#/demonstration/methode']) {
    await aller(page);
    const radios = trouver('input', (e) => e.attributs.get('type') === 'radio');
    const places = trouver('span', aLaClasse('choix'));
    assert.deepEqual(places.map((p) => p.enfants[0]), radios, page);
    for (const { enfants } of places) {
      assert.equal(enfants.length, 2);
      assert.equal(enfants[1].nom, 'label');
      assert.equal(enfants[1].attributs.get('for'), enfants[0].id);
    }
    vus += radios.length;
  }
  assert.ok(vus > 100, String(vus));
  assert.deepEqual(erreurs, []);
});

test('la pastille choisie se voit, même quand la ligne des tris défile de côté', async () => {
  const { scrollBy, getBoundingClientRect } = FauxElement.prototype;
  const defilements = [];
  const estLaLigne = aLaClasse('pastilles-liste');
  FauxElement.prototype.scrollBy = function noter({ left }) {
    defilements.push([this, left]);
  };
  // La ligne fait 340 px ; la pastille choisie en fait 100, et commence 900 px plus loin.
  FauxElement.prototype.getBoundingClientRect = function mesurer() {
    return { top: 0, bottom: 10, ...(estLaLigne(this) ? { left: 16, width: 340 }
      : { left: 916, width: 100 }) };
  };
  try {
    await aller('#/catalogue/tri/titre');
    const ligne = trouver('div', (e) => estLaLigne(e) && dans(e, (x) => x.attributs.get('name') === 'tri').length > 0)[0];
    // Elle passe au milieu de la ligne ; la page, elle, ne bouge pas.
    assert.deepEqual(defilements, [[ligne, 900 - 120]]);
    // « Tout réafficher » remet aussi l'ordre par défaut : sa pastille se voit.
    defilements.length = 0;
    const [recherche] = trouver('input', (e) => e.attributs.get('type') === 'search');
    recherche.value = 'zzzz';
    await recherche.declencher('input');
    await bouton('Voir tous les titres').declencher('click');
    assert.equal(cochee('tri'), 'note');
    assert.ok(defilements.some(([noeud]) => noeud === ligne));
  } finally {
    Object.assign(FauxElement.prototype, { scrollBy, getBoundingClientRect });
  }
  assert.deepEqual(erreurs, []);
});

const cochee = (groupe) => trouver('input', (e) => e.attributs.get('type') === 'radio' && e.attributs.get('name') === groupe
  && e.checked)[0]?.value;
const nombreDeCartes = () => trouver('a', aLaClasse('carte')).length;

test('chaque filtre a son étape dans l’adresse, et le bouton Précédent les retire un à un', async () => {
  await aller('#/catalogue');
  await choisir('type', 'serie');
  assert.equal(globalThis.location.hash, '#/catalogue/type/serie');
  const series = nombreDeCartes();
  await choisir('genre', 'drame');
  assert.equal(globalThis.location.hash, '#/catalogue/type/serie/genre/drame');
  // Hésiter entre deux genres ne fait qu'une étape.
  await choisir('genre', 'horreur');
  assert.equal(globalThis.location.hash, '#/catalogue/type/serie/genre/horreur');
  await precedent();
  assert.equal(globalThis.location.hash, '#/catalogue/type/serie');
  assert.equal(nombreDeCartes(), series);
  assert.equal(cochee('type'), 'serie');
  assert.equal(cochee('genre'), '');
  // Revenu en arrière dans la même page, on repart du nombre d'œuvres, pas du haut de la page.
  assert.equal(focalise.attributs.get('role'), 'status');
  await precedent();
  assert.equal(globalThis.location.hash, '#/catalogue');
  assert.equal(nombreDeCartes(), CATALOGUE.length);
  // Une recherche s'écrit dans l'adresse quand on quitte son champ (ou après une pause), en une seule étape.
  const recherche = trouver('input', (e) => e.attributs.get('type') === 'search')[0];
  for (const texte of ['k', 'kuro', 'kurosawa']) {
    recherche.value = texte;
    await recherche.declencher('input');
  }
  assert.equal(globalThis.location.hash, '#/catalogue');
  await recherche.declencher('change');
  assert.equal(globalThis.location.hash, '#/catalogue/recherche/kurosawa');
  await precedent();
  assert.equal(trouver('input', (e) => e.attributs.get('type') === 'search')[0].value, '');
  assert.deepEqual(erreurs, []);
});

test('une recherche laissée en plan s’écrit après une pause, mais jamais depuis une page qu’on a quittée', async () => {
  const pause = () => new Promise((resoudre) => setTimeout(resoudre, 700));
  await aller('#/catalogue');
  const recherche = trouver('input', (e) => e.attributs.get('type') === 'search')[0];
  recherche.value = 'dark';
  await recherche.declencher('input');
  await pause();
  assert.equal(globalThis.location.hash, '#/catalogue/recherche/dark');
  recherche.value = 'roma';
  await recherche.declencher('input');
  await aller('#/demonstration/methode');
  await pause();
  assert.equal(globalThis.location.hash, '#/demonstration/methode');
  assert.deepEqual(erreurs, []);
});

test('une adresse montre les filtres qu’elle dit ; une valeur que le catalogue ne connaît pas ne mène nulle part', async () => {
  await aller('#/catalogue/type/film/pays/Japon/de/1950/a/1959/tri/ancien');
  assert.deepEqual(trouver('span', aLaClasse('carte-titre')).map((e) => e.textContent),
    ['Rashōmon', 'Voyage à Tokyo', 'Les Sept Samouraïs']);
  assert.equal(cochee('type'), 'film');
  assert.equal(cochee('tri'), 'ancien');
  assert.equal(trouver('select')[0].value, 'Japon');
  assert.deepEqual(trouver('input', (e) => e.attributs.get('type') === 'number').map((e) => e.value), ['1950', '1959']);
  assert.equal(globalThis.document.title, `Catalogue : Films, Japon, depuis 1950, jusqu’en 1959 · ${SITE.nom}`);
  for (const adresse of ['#/catalogue/genre/péplum', '#/catalogue/pays/Atlantide', '#/catalogue/tri/constructor']) {
    await aller(adresse);
    assert.equal(titre(), 'Page introuvable', adresse);
  }
  assert.deepEqual(erreurs, []);
});

test('les filtres en cours se lisent au-dessus des œuvres, et se retirent un par un ou d’un coup', async () => {
  await aller('#/catalogue/recherche/voyage/type/film/pays/Japon');
  const actifs = () => trouver('button', aLaClasse('filtre-actif'));
  const cartes = nombreDeCartes();
  assert.deepEqual(actifs().map((b) => b.textContent), ['« voyage »', 'Films', 'Japon']);
  assert.deepEqual(actifs().map((b) => b.attributs.get('aria-label')),
    ['Enlever le filtre « voyage »', 'Enlever le filtre Films', 'Enlever le filtre Japon']);
  await actifs()[0].declencher('click');
  assert.equal(globalThis.location.hash, '#/catalogue/type/film/pays/Japon');
  assert.ok(nombreDeCartes() > cartes);
  // Le bouton a disparu : le focus passe au suivant, puis au nombre d'œuvres quand il n'en reste aucun.
  assert.equal(focalise, actifs()[0]);
  await trouver('button', (e) => e.textContent === 'Tout enlever')[0].declencher('click');
  assert.equal(globalThis.location.hash, '#/catalogue');
  assert.equal(actifs().length, 0);
  assert.equal(trouver('button', (e) => e.textContent === 'Tout enlever').length, 0);
  assert.equal(nombreDeCartes(), CATALOGUE.length);
  assert.equal(focalise.attributs.get('role'), 'status');
  // Un seul filtre : rien à retirer d'un coup.
  await choisir('type', 'serie');
  assert.equal(trouver('button', (e) => e.textContent === 'Tout enlever').length, 0);
  assert.deepEqual(erreurs, []);
});

test('le bouton des filtres, sur un téléphone, ouvre et ferme le panneau et dit combien de filtres sont en cours', async () => {
  await aller('#/catalogue/type/film/pays/Japon');
  const [bascule] = trouver('button', aLaClasse('filtres-bascule'));
  const panneau = trouver('form', (e) => e.id === bascule.attributs.get('aria-controls'))[0];
  assert.ok(panneau, 'le panneau que le bouton commande');
  assert.equal(bascule.attributs.get('aria-expanded'), 'false');
  assert.equal(bascule.textContent, 'Filtres (2)');
  await bascule.declencher('click');
  assert.equal(bascule.attributs.get('aria-expanded'), 'true');
  assert.ok(panneau.classes.has('filtres-ouverts'));
  await bascule.declencher('click');
  assert.equal(bascule.attributs.get('aria-expanded'), 'false');
  assert.ok(!panneau.classes.has('filtres-ouverts'));
  await choisir('type', '');
  assert.equal(bascule.textContent, 'Filtres (1)');
  assert.deepEqual(erreurs, []);
});

test('revenir au catalogue ramène à sa place, à la carte qu’on avait ouverte, avec ses filtres', async () => {
  await aller('#/catalogue/type/film/tri/titre');
  const adresse = trouver('a', aLaClasse('carte'))[20].attributs.get('href');
  globalThis.window.scrollY = 4454;
  await aller(adresse);
  assert.equal(globalThis.window.scrollY, 0, 'une page où l’on arrive se lit du haut');
  assert.equal(focalise.nom, 'h1');
  // Par le bouton Précédent.
  await precedent();
  assert.equal(globalThis.window.scrollY, 4454);
  assert.equal(focalise.attributs.get('href'), adresse);
  assert.ok(!vue.enfants[0].classes.has('entree'), 'un retour ne rejoue pas l’arrivée en fondu');
  // Par le lien de la fiche.
  await aller(adresse);
  const [retour] = trouver('a', (e) => /Retour au catalogue/.test(e.textContent));
  assert.equal(retour.attributs.get('href'), '#/catalogue/type/film/tri/titre');
  await retour.declencher('click');
  await aller(retour.attributs.get('href'));
  assert.equal(globalThis.window.scrollY, 4454);
  assert.equal(focalise.attributs.get('href'), adresse);
  // Le menu, lui, mène à tout le catalogue, du haut : une page où l'on arrive, avec son titre.
  await aller('#/catalogue');
  assert.equal(globalThis.window.scrollY, 0);
  assert.equal(focalise.nom, 'h1');
  assert.equal(nombreDeCartes(), CATALOGUE.length);
  assert.deepEqual(erreurs, []);
});

test('la fiche mène aux œuvres voisines, qui disent ce qu’elles ont en commun, et à une comparaison', async () => {
  await aller('#/oeuvre/rashomon');
  const rangee = trouver('section', aLaClasse('rangee'))[0];
  assert.equal(rangee.querySelector('h2').textContent, 'Œuvres voisines');
  const cartes = dans(rangee, (e) => e.nom === 'a' && aLaClasse('carte')(e));
  assert.equal(cartes[0].attributs.get('href'), '#/oeuvre/sept-samourais');
  assert.equal(dans(cartes[0], aLaClasse('carte-mention'))[0].textContent, 'En commun : Akira Kurosawa, Japon, années 1950');
  assert.ok(cartes.every((c) => c.attributs.get('href') !== '#/oeuvre/rashomon'));
  const [comparer] = trouver('a', (e) => e.textContent === 'Comparer');
  assert.equal(comparer.attributs.get('href'), '#/comparer/rashomon');
  assert.deepEqual(erreurs, []);
});

const titresDe = (noeud, nom) => dans(noeud, (e) => e.nom === nom).map((e) => e.textContent);
async function choisirOeuvre(rang, id) {
  const menu = trouver('select')[rang];
  menu.value = id;
  await menu.declencher('change');
}

test('deux œuvres face à face : un verdict, les mêmes points pour chacune, et leur pour et leur contre', async () => {
  await aller('#/comparer/parasite/get-out');
  assert.equal(titre(), 'Comparer deux œuvres');
  assert.equal(globalThis.document.title, `Comparer : Parasite et Get Out · ${SITE.nom}`);
  assert.deepEqual(trouver('select').map((e) => e.value), ['parasite', 'get-out']);
  // Le verdict est celui du calcul, et il dit ses chances.
  const classement = classer(CATALOGUE, EXEMPLES);
  const resumeDe = (id) => classement.find((x) => x.oeuvre.id === id).resume;
  const { verdict, tete } = departager(resumeDe('parasite'), resumeDe('get-out'));
  const [duel] = trouver('section', aLaClasse('duel'));
  assert.equal(duel.querySelector('h2').textContent, verdict === 'proches' ? 'Trop proches pour les départager'
    : `Avantage à ${tete === resumeDe('parasite') ? 'Parasite' : 'Get Out'}`);
  assert.match(duel.textContent, /[5-9] chances sur 10/);
  // Le tableau : une ligne par point, l'intitulé entre les deux valeurs.
  const [table] = trouver('table');
  assert.deepEqual(titresDe(table.querySelector('thead'), 'th'), ['Parasite', 'Point comparé', 'Get Out']);
  const lignes = dans(table.querySelector('tbody'), (e) => e.nom === 'tr');
  assert.deepEqual(lignes.map((l) => l.querySelector('th').textContent), ['Note du site', 'Fourchette', 'Critiques',
    'Désaccord', ...CRITERES.map((c) => c.nom), 'Durée', 'Année', 'Pays', 'Genres', 'Signature']);
  for (const ligne of lignes) {
    assert.deepEqual(ligne.enfants.map((e) => e.nom), ['td', 'th', 'td']);
    assert.equal(ligne.enfants[1].attributs.get('scope'), 'row');
    assert.ok(ligne.enfants.every((e) => e.textContent.trim() !== ''), ligne.textContent);
  }
  assert.equal(lignes[0].enfants[0].textContent, formaterNote(resumeDe('parasite').ponderee));
  assert.equal(lignes[8].textContent, '2 h 12Durée1 h 44');
  // Chaque point cité mène à sa critique ; « Lire les critiques » mène à elles, « Écrire la première » à la page où
  // l'on écrit, sans repasser par le haut d'une fiche.
  await aller('#/comparer/dark/roma');
  const points = trouver('li', aLaClasse('point'));
  assert.ok(points.length > 0);
  for (const point of points) {
    const c = EXEMPLES.find((x) => x.id === point.querySelector('a').attributs.get('href').split('/').at(-1));
    assert.equal(point.querySelector('a').attributs.get('href'), adresseDesCritiques('dark', c.id));
    assert.equal(point.querySelector('a').attributs.get('aria-label'), `Lire la critique de ${c.auteur}, ${c.note} sur 10`);
    assert.ok([c.pour, c.contre].some((texte) => texte !== null && point.textContent.includes(texte)));
  }
  const versOu = (debut) => trouver('a', (e) => e.textContent.startsWith(debut))[0].attributs.get('href');
  assert.equal(versOu('Écrire la première critique de Roma'), '#/ecrire/roma');
  assert.equal(versOu('Lire les critiques de Dark'), adresseDesCritiques('dark'));
  await aller(adresseDesCritiques('dark'));
  assert.equal(focalise.id, 'titre-critiques');
  assert.equal(globalThis.document.title, `Dark : les critiques · ${SITE.nom}`);
  assert.deepEqual(erreurs, []);
});

test('le barème de la démonstration dit comment deux œuvres se départagent, avec les seuils du calcul', async () => {
  await aller('#/demonstration/methode');
  const texte = vue.textContent;
  assert.match(texte, new RegExp(`Sous ${SEUILS_D_AVANCE.avantage * 100} %, elles sont trop proches`));
  assert.match(texte, new RegExp(`À partir de ${SEUILS_D_AVANCE.devant * 100} %, l’une est devant`));
  assert.equal(trouver('a', (e) => e.attributs.get('href') === '#/comparer').length, 1);
});

test('le barème de la démonstration laisse attaquer une note : le verdict et les chiffres suivent les réglages', async () => {
  await aller('#/demonstration/methode');
  const [banc] = trouver('div', aLaClasse('banc'));
  const [verdict] = dans(banc, (e) => e.attributs.get('role') === 'status');
  const chiffres = () => dans(banc, (e) => e.nom === 'dd').map((e) => e.textContent);
  const reglage = { sinceres: 50, nombre: 100, note: 1, duree: 1 };
  const attendu = () => {
    const essai = essayer(reglage, aPrioriDuSite(EXEMPLES));
    return [direLIssue(essai, reglage), [essai.sans.ponderee, essai.simple, essai.avec.ponderee].map((n) => formaterNote(n))];
  };
  assert.deepEqual([verdict.textContent, chiffres()], attendu());
  assert.match(verdict.textContent, /^Repérée/);
  assert.equal(dans(banc, (e) => aLaClasse('frise-semaine')(e)).length, 52);
  assert.ok(dans(banc, (e) => aLaClasse('frise-ecartee')(e)).length > 0);
  for (const [cle, valeur] of [['duree', 180], ['sinceres', 5], ['nombre', 1000], ['note', 10], ['duree', 7]]) {
    reglage[cle] = valeur;
    await choisir(`banc-${cle}`, String(valeur));
    assert.deepEqual([verdict.textContent, chiffres()], attendu(), JSON.stringify(reglage));
  }
  assert.match(verdict.textContent, /^Pas repérée/);
  // La règle est dite avec ses propres nombres, et la simulation ne se fait pas passer pour des critiques.
  const page = vue.textContent;
  const { fenetre, minimum, fois, ecart } = REGLE_DES_RAFALES;
  assert.ok(page.includes(`en ${fenetre} jours, au moins ${minimum} critiques`), 'la fenêtre et le nombre');
  assert.ok(page.includes(`au moins ${fois} fois plus vite`) && page.includes(`au moins ${ecart} points`));
  assert.match(banc.textContent, /œuvre imaginaire/);
  assert.deepEqual(erreurs, []);
});

test('le barème dit les limites de la règle des rafales, celles qui coûtent aux sincères comprises', async () => {
  await aller('#/methode/rafales');
  const [regle] = trouver('section', (e) => aLaClasse('etape')(e) && e.querySelector('h2').id === 'methode-rafales');
  const limites = dans(regle, aLaClasse('limites'));
  assert.equal(limites.length, 1);
  const dites = limites[0].enfants.map((li) => li.textContent);
  for (const motif of [/patiente.*toute neuve/, /sincères.*aucun délai/, /repère.*bouge/, /moins de 2 points.*moyenne du site/]) {
    assert.equal(dites.filter((d) => motif.test(d)).length, 1, String(motif));
  }
  assert.deepEqual(erreurs, []);
});

test('le barème calcule ce que devient une note attaquée : la phrase suit la moyenne du site', async () => {
  // Trente critiques à 8,5 (quinze à 8, quinze à 9), puis cent à 1, avec l'avance du site.
  const attendue = (critiques) => formaterNote(moyennePonderee(dixCompteurs([...Array(15).fill(8), ...Array(15).fill(9),
    ...Array(100).fill(1)]), aPrioriDuSite(critiques).aPriori));
  const dite = () => {
    const [regle] = trouver('section', (e) => aLaClasse('etape')(e) && e.querySelector('h2').id === 'methode-rafales');
    return regle.textContent.match(/trente critiques sincères à 8,5, puis cent à 1, et elle tombe à ([0-9]+,[0-9])\./)[1];
  };
  await aller('#/demonstration/methode');
  assert.equal(dite(), attendue(EXEMPLES));
  // Un seul 1 ne déplace plus le chiffre affiché parmi tant d'exemples : le visiteur en pose sur une œuvre après l'autre jusqu'à ce qu'il bouge.
  const notees = [];
  let apres = attendue(EXEMPLES);
  for (const { id, saisons } of CATALOGUE) {
    notees.push({ note: 1, criteres: {}, date: new Date().toISOString(), oeuvre: id, saisons });
    apres = attendue([...EXEMPLES, ...notees]);
    if (apres !== attendue(EXEMPLES)) {
      break;
    }
  }
  assert.notEqual(apres, attendue(EXEMPLES), 'l’essai ne prouve rien si le chiffre ne change pas');
  for (const { oeuvre, saisons } of notees) {
    await allerEcrire(oeuvre);
    await publier({ texte: LONGUE, note: 1, ...(saisons > 1 ? { saison: 1 } : {}) });
  }
  await aller('#/demonstration/methode');
  assert.equal(dite(), apres);
  for (const { oeuvre } of notees) {
    await toutEffacer(oeuvre);
  }
  assert.deepEqual(erreurs, []);
});

test('une rafale se dit sur la fiche : quand, combien, et ce que serait la note avec elle', () => {
  const RIEN = { scenario: null, interpretation: null, imageSon: null, rythme: null };
  const c = (i, note, date) => ({ oeuvre: 'x', auteur: `u${i}`, note, date, criteres: RIEN });
  const sinceres = Array.from({ length: 30 }, (_, i) => c(i, 8, new Date(Date.UTC(2026, 0, 1 + i * 5)).toISOString()));
  const attaque = Array.from({ length: 40 }, (_, i) => c(100 + i, 1, `2026-07-0${1 + (i % 2)}T10:00:00Z`));
  const site = aPrioriDuSite(EXEMPLES);
  assert.equal(avisDeRafale(resumer(sinceres, site)), null);
  const resume = resumer([...sinceres, ...attaque], site);
  const texte = avisDeRafale(resume).textContent;
  assert.match(texte, /Du 1er au 2 juillet 2026, 40 critiques sont arrivées/);
  assert.match(texte, /1,0 en moyenne, contre 8,0 avant/);
  assert.ok(texte.includes(`la note serait ${formaterNote(resume.avecTout.ponderee)} au lieu de ${formaterNote(resume.ponderee)}`));
  // À cheval sur deux mois, puis un seul jour.
  const autour = [...sinceres, ...Array.from({ length: 40 }, (_, i) => c(100 + i, 1, i % 2 ? '2026-06-30T10:00:00Z' : '2026-07-01T10:00:00Z'))];
  assert.match(avisDeRafale(resumer(autour, site)).textContent, /Du 30 juin 2026 au 1er juillet 2026, 40 critiques/);
  assert.match(avisDeRafale(resumer([...sinceres, ...attaque.map((x) => ({ ...x, date: '2026-07-09T10:00:00Z' }))], site)).textContent,
    /Le 9 juillet 2026, 40 critiques/);
});

test('la durée d’une série se compte en épisodes et en heures', async () => {
  await aller('#/comparer/dark/pather-panchali');
  const ligne = trouver('tr', (e) => e.querySelector('th')?.textContent === 'Durée')[0];
  const dark = CATALOGUE.find((o) => o.id === 'dark');
  assert.equal(ligne.enfants[0].textContent, `${dark.episodes} épisodes d’environ ${dark.duree} min, soit ${
    Math.round((dark.episodes * dark.duree) / 60)} h`);
  assert.equal(ligne.enfants[2].textContent, 'non renseignée');
});

test('toutes les œuvres se comparent, critiquées ou non, et jamais un divulgâchis n’y paraît', async () => {
  const masques = EXEMPLES.filter((c) => c.divulgache).flatMap((c) => [c.pour, c.contre, c.texte]).filter(Boolean);
  assert.ok(masques.length > 0);
  const nombre = (id) => EXEMPLES.filter((c) => c.oeuvre === id).length;
  for (const [i, oeuvre] of CATALOGUE.entries()) {
    const autre = CATALOGUE[(i + 7) % CATALOGUE.length];
    await aller(`#/comparer/${oeuvre.id}/${autre.id}`);
    const texte = vue.textContent;
    for (const secret of masques) {
      assert.ok(!texte.includes(secret), `${oeuvre.id} et ${autre.id}`);
    }
    const sansNote = [oeuvre, autre].filter((o) => nombre(o.id) === 0);
    const verdict = trouver('h2')[0].textContent;
    if (sansNote.length === 0) {
      assert.match(verdict, /^(Trop proches pour les départager|Avantage à .+|.+ est devant)$/);
    } else {
      assert.equal(verdict, 'Pas encore de quoi les départager');
      for (const o of sansNote) {
        assert.ok(trouver('a', (e) => e.attributs.get('href') === `#/oeuvre/${o.id}`).length >= 1, o.id);
      }
    }
    // Chaque point montré est celui d'un exemple, marqué comme tel.
    assert.equal(trouver('span', aLaClasse('badge-exemple')).length, trouver('li', aLaClasse('point')).length);
    // Un camp sans rien à montrer le dit, pour qu'un silence ne passe pas pour un compliment.
    for (const [bref, o] of trouver('div', aLaClasse('duel-bref')).map((e, rang) => [e, [oeuvre, autre][rang]])) {
      const masquees = EXEMPLES.filter((c) => c.oeuvre === o.id && c.divulgache && c.contre).length;
      const dites = EXEMPLES.filter((c) => c.oeuvre === o.id && !c.divulgache && c.contre).length;
      if (nombre(o.id) > 0 && dites === 0) {
        assert.match(bref.textContent, masquees === 0 ? /Personne n’a encore écrit de réserve\./
          : /Aucune réserve dans les critiques sans divulgâchis\./, o.id);
      }
    }
  }
  assert.deepEqual(erreurs, []);
});

test('changer d’œuvre change la comparaison et son adresse ; choisir l’autre les échange', async () => {
  await aller('#/comparer/parasite/old-boy');
  await choisirOeuvre(1, 'get-out');
  assert.equal(globalThis.location.hash, '#/comparer/parasite/get-out');
  assert.deepEqual(titresDe(trouver('table')[0].querySelector('thead'), 'th'), ['Parasite', 'Point comparé', 'Get Out']);
  const [statut] = trouver('p', (e) => e.attributs.get('role') === 'status');
  assert.match(statut.textContent, /^Parasite et Get Out : /);
  // Hésiter dans le même menu ne fait qu'une étape.
  await choisirOeuvre(1, 'alien');
  await choisirOeuvre(0, 'alien');
  assert.equal(globalThis.location.hash, '#/comparer/alien/parasite');
  assert.deepEqual(trouver('select').map((e) => e.value), ['alien', 'parasite']);
  await precedent();
  assert.equal(globalThis.location.hash, '#/comparer/parasite/alien');
  await precedent();
  assert.equal(globalThis.location.hash, '#/comparer/parasite/old-boy');
  assert.deepEqual(trouver('select').map((e) => e.value), ['parasite', 'old-boy']);
  await choisirOeuvre(0, '');
  assert.equal(globalThis.location.hash, '#/comparer/old-boy');
  assert.equal(trouver('table').length, 0);
  assert.deepEqual(erreurs, []);
});

test('une seule œuvre à comparer : ses voisines ; aucune : des face-à-face ; une inconnue : rien', async () => {
  await aller('#/comparer/dark');
  // À parenté égale, la mieux notée passe d'abord : l'ordre des œuvres est celui du classement.
  const parNote = classer(CATALOGUE, EXEMPLES).map((x) => x.oeuvre);
  assert.deepEqual(trouver('a', aLaClasse('carte')).map((e) => e.attributs.get('href')),
    voisines(CATALOGUE.find((o) => o.id === 'dark'), parNote, 6).map((v) => `#/comparer/dark/${v.oeuvre.id}`));
  assert.deepEqual(trouver('select').map((e) => e.value), ['dark', '']);
  await aller('#/comparer');
  const duels = trouver('a', aLaClasse('duel-carte'));
  assert.ok(duels.length >= 3);
  for (const lien of duels.map((d) => d.attributs.get('href'))) {
    assert.match(lien, /^#\/comparer\/[a-z0-9-]+\/[a-z0-9-]+$/);
    await aller(lien);
    assert.equal(trouver('table').length, 1, lien);
  }
  for (const adresse of ['#/comparer/inconnue', '#/comparer/dark/inconnue']) {
    await aller(adresse);
    assert.equal(titre(), 'Page introuvable', adresse);
  }
  assert.deepEqual(erreurs, []);
});

test('les années du filtre montrent celles du catalogue', async () => {
  await aller('#/catalogue');
  const [de, a] = trouver('input', (e) => e.attributs.get('type') === 'number').map((e) => e.attributs.get('placeholder'));
  assert.equal(de, String(Math.min(...CATALOGUE.map((o) => o.annee))));
  assert.equal(a, String(Math.max(...CATALOGUE.map((o) => o.anneeFin ?? o.annee))));
});

test('la recherche dit comment elle a compris un mot, et ouvre une sortie quand les filtres écartent tout', async () => {
  await aller('#/catalogue');
  const recherche = trouver('input', (e) => e.attributs.get('type') === 'search')[0];
  const taper = async (texte) => {
    recherche.value = texte;
    await recherche.declencher('input');
  };
  const titres = () => trouver('span', aLaClasse('carte-titre')).map((e) => e.textContent).sort();
  const [dite] = trouver('p', aLaClasse('recherche-dite'));
  assert.equal(dite.attributs.get('role'), 'status', 'la région existe avant le message : il sera annoncé');
  assert.equal(dite.textContent, '');
  await taper('tokyo voyage');
  assert.deepEqual(titres(), ['Voyage à Tokyo']);
  assert.equal(dite.textContent, '');
  await taper('kurosava');
  assert.deepEqual(titres(), ['Les Sept Samouraïs', 'Rashōmon']);
  assert.equal(dite.textContent, '« kurosava » : compris « Kurosawa ».');
  // La recherche trouve, mais un autre filtre écarte tout : la salle vide le dit et propose de garder la recherche.
  await choisir('type', 'serie');
  assert.equal(titres().length, 0);
  const [salle] = trouver('div', aLaClasse('salle-vide'));
  assert.match(salle.textContent, /2 titres répondent à « kurosava », mais les autres filtres les écartent\./);
  await dans(salle, (e) => e.nom === 'button' && e.textContent === 'Garder seulement la recherche')[0].declencher('click');
  assert.deepEqual(titres(), ['Les Sept Samouraïs', 'Rashōmon']);
  assert.equal(recherche.value, 'kurosava');
  // Sans réponse au catalogue, pas de fausse sortie.
  await taper('zzzz');
  assert.equal(trouver('button', (e) => e.textContent === 'Garder seulement la recherche').length, 0);
  assert.equal(dite.textContent, 'Rien au catalogue pour « zzzz ».');
  await trouver('button', (e) => e.textContent === 'Voir tous les titres')[0].declencher('click');
  assert.equal(titres().length, CATALOGUE.length);
  assert.equal(dite.textContent, '');
  assert.deepEqual(erreurs, []);
});

test('un divulgâchis reste derrière son rideau : un vrai bouton l’ouvre et le referme', async () => {
  await aller('#/oeuvre/parasite');
  const [bouton] = trouver('button', (e) => e.attributs.get('aria-expanded') === 'false');
  assert.ok(bouton, 'le bouton du rideau');
  assert.equal(bouton.attributs.get('type'), 'button');
  const texte = trouver('div', (e) => e.id === bouton.attributs.get('aria-controls'))[0];
  assert.ok(texte, 'la zone que le bouton commande');
  assert.equal(texte.hidden, true);
  assert.match(bouton.textContent, /Afficher la critique/);
  await bouton.declencher('click');
  assert.equal(texte.hidden, false);
  assert.equal(bouton.attributs.get('aria-expanded'), 'true');
  assert.match(bouton.textContent, /Masquer la critique/);
  await bouton.declencher('click');
  assert.equal(texte.hidden, true);
  assert.equal(bouton.attributs.get('aria-expanded'), 'false');
  // Sur l'accueil, un divulgâchis n'est jamais montré, pas même derrière un rideau.
  await aller('#/demonstration');
  assert.equal(trouver('button', (e) => e.attributs.has('aria-expanded')).length, 0);
  assert.deepEqual(erreurs, []);
});

/** Un navigateur qui sait fondre une page dans l'autre : l'essai dit quand il a photographié l'ancienne. */
async function avecFondu(action) {
  const demandes = [];
  const [avant, attente] = [window.matchMedia, () => new Promise((resoudre) => {
    setImmediate(resoudre);
  })];
  window.matchMedia = () => ({ matches: false });
  document.startViewTransition = (changer) => {
    let fait;
    const change = new Promise((resoudre) => {
      fait = resoudre;
    });
    demandes.push(async () => {
      await changer();
      fait();
      await attente();
    });
    return { ready: change, updateCallbackDone: change, finished: change, skipTransition() {} };
  };
  try {
    await action({ photographier: (rang) => demandes[rang](), demandes, attente });
  } finally {
    delete document.startViewTransition;
    window.matchMedia = avant;
  }
}

test('le navigateur sait fondre une page dans l’autre : l’ancienne reste jusqu’à la photo, et la nouvelle n’a pas d’entrée', async () => {
  await aller('#/');
  await avecFondu(async ({ photographier, demandes, attente }) => {
    const ancienne = vue.enfants[0];
    const arrivee = aller('#/oeuvre/roma');
    await attente();
    assert.equal(vue.enfants[0], ancienne);
    assert.equal(demandes.length, 1);
    await photographier(0);
    await arrivee;
    assert.equal(titre(), 'Roma');
    assert.equal(focalise, vue.querySelector('h1'));
    assert.ok(!vue.enfants[0].classes.has('entree'), 'le fondu remplace l’entrée, il ne s’y ajoute pas');
  });
  assert.deepEqual(erreurs, []);
});

test('l’affiche touchée se suit de la carte à la fiche, et retour : anciennes fiches comme fiches de l’agrégateur', async () => {
  for (const [liste, fiche, enTete] of [['#/films', '#/titre/Q1', 'Parasite'], ['#/catalogue', '#/oeuvre/roma', 'Roma']]) {
    await aller(liste);
    await patienter();
    const carte = () => vue.querySelectorAll('a.carte').find((a) => a.getAttribute('href') === fiche).querySelector('.affiche');
    const grande = () => vue.querySelector('.fiche-affiche .affiche');
    await avecFondu(async ({ photographier, demandes, attente }) => {
      const suivre = async (depart, arrivee, geste) => {
        partagees = [];
        const avant = depart();
        geste();
        for (let i = 0; i < 400 && demandes.length === 0; i += 1) {
          await attente();
        }
        assert.ok(partagees.length === 1 && partagees[0] === avant && avant.partage === 'affiche', `${fiche} : ce qu’on quitte`);
        await photographier(0);
        assert.ok(arrivee() !== null && arrivee() !== avant);
        assert.ok(partagees.length === 2 && partagees[1] === arrivee(), `${fiche} : là où l’on arrive`);
        assert.deepEqual([avant.partage, arrivee().partage], [undefined, undefined], 'le nom ne reste pas');
        demandes.length = 0;
      };
      await suivre(carte, grande, () => aller(fiche));
      assert.equal(titre(), enTete);
      await suivre(grande, carte, precedent);
    });
  }
  // Une carte hors de l'écran n'est pas suivie : l'affiche viendrait de nulle part.
  await aller('#/films');
  await patienter();
  vue.querySelectorAll('a.carte').forEach((a) => {
    a.querySelector('.affiche').place = { top: 5000, bottom: 5100 };
  });
  await avecFondu(async ({ photographier, demandes, attente }) => {
    partagees = [];
    aller('#/titre/Q1');
    for (let i = 0; i < 400 && demandes.length === 0; i += 1) {
      await attente();
    }
    assert.equal(partagees.length, 0);
    await photographier(0);
  });
  assert.deepEqual(erreurs, []);
});

test('une recherche lancée depuis l’accueil ne fait pas sauter l’accueil en haut avant que la liste soit là', async () => {
  await visiter('#/');
  const defilements = [];
  const defiler = window.scrollTo;
  window.scrollTo = (x, y) => defilements.push([y, vue.querySelector('h1').textContent]);
  window.scrollY = 700;
  try {
    const ancienne = vue.enfants[0];
    trouver('input', (e) => e.id === 'recherche-accueil')[0].value = 'parasite';
    const [formulaire] = trouver('form', (e) => aLaClasse('une-recherche')(e));
    formulaire.declencher('submit');
    await arriver(ancienne);
    await patienter();
    assert.deepEqual(defilements, [[0, 'Films et séries']], 'une fois, sur la nouvelle page');
    window.scrollY = 0;
    // Et « Précédent » rend l'accueil là où on l'avait laissé.
    defilements.length = 0;
    const liste = vue.enfants[0];
    await precedent();
    await arriver(liste);
    assert.equal(defilements.at(-1)[0], 700);
  } finally {
    window.scrollTo = defiler;
    window.scrollY = 0;
  }
  assert.deepEqual(erreurs, []);
});

test('deux pages demandées coup sur coup pendant le fondu : seule la dernière se pose', async () => {
  await aller('#/');
  await avecFondu(async ({ photographier, demandes, attente }) => {
    const ancienne = vue.enfants[0];
    aller('#/methode');
    await attente();
    const seconde = aller('#/oeuvre/roma');
    await attente();
    assert.equal(vue.enfants[0], ancienne, 'la première, dépassée, n’a pas clignoté');
    await photographier(demandes.length - 1);
    await seconde;
    assert.equal(titre(), 'Roma');
  });
  assert.deepEqual(erreurs, []);
});

test('une page arrive en fondu une fois : la classe part à la fin de son animation, et une mise à jour ne la remet pas',
  async () => {
    await aller('#/oeuvre/roma');
    const racine = vue.enfants[0];
    assert.ok(racine.classes.has('entree'));
    // La fin de l'animation d'un enfant (une carte, un point) ne compte pas ; celle de la page, si.
    await racine.declencher('animationend', { target: racine.enfants[0] });
    assert.ok(racine.classes.has('entree'));
    await racine.declencher('animationend', { target: racine });
    assert.ok(!racine.classes.has('entree'));
    // Une critique publiée, puis supprimée : la fiche est reconstruite à sa place, sans rejouer l'arrivée.
    await allerEcrire('roma');
    await publier({ note: 8, texte: LONGUE });
    assert.equal(titre(), 'Roma');
    assert.notEqual(vue.enfants[0], racine);
    assert.ok(!vue.enfants[0].classes.has('entree'));
    await supprimerLaMienne();
    assert.ok(!vue.enfants[0].classes.has('entree'));
    await toutEffacer('roma');
    assert.deepEqual(erreurs, []);
  });

test('le thème : la salle par défaut, puis le plein air, puis celui du système, puis la salle', async () => {
  const html = globalThis.document.documentElement;
  const pose = () => html.getAttribute('data-theme');
  const garde = new Map();
  globalThis.localStorage = { setItem: (nom, valeur) => garde.set(nom, valeur) };
  assert.equal(pose(), 'sombre');
  assert.equal(boutonTheme.textContent, 'Thème : sombre');
  // Son texte a sa propre boîte : sur un petit écran, l'icône reste seule et le nom accessible le dit.
  assert.equal(boutonTheme.enfants[0].attributs.get('class'), 'bouton-theme-texte');
  assert.equal(boutonTheme.attributs.get('aria-label'), 'Thème : sombre. Changer de thème');
  await boutonTheme.declencher('click');
  assert.equal(pose(), 'clair');
  assert.deepEqual([...garde], [['theme', 'clair']], 'un seul mot gardé, sous le nom qu’ouverture.js relit');
  assert.equal(boutonTheme.textContent, 'Thème : clair');
  await boutonTheme.declencher('click');
  assert.equal(pose(), 'auto');
  assert.equal(boutonTheme.textContent, 'Thème : auto');
  assert.match(boutonTheme.attributs.get('aria-label'), /^Thème : automatique, celui du système\./);
  // Un navigateur qui refuse tout stockage : le choix vaut pour la visite.
  globalThis.localStorage = { setItem: () => { throw new Error('stockage refusé'); } };
  await boutonTheme.declencher('click');
  assert.equal(pose(), 'sombre');
  assert.equal(html.attributs.has('data-bascule'), false, 'les couleurs ont retrouvé leur durée');
  delete globalThis.localStorage;
});

test('une valeur refusée ne fait pas tomber la vue : un repli sûr, qui se voit, et une ligne en console', async () => {
  const { el } = await import('../site/dom.js');
  const refus = (nom, proprietes) => {
    const e = el(nom, proprietes);
    const dites = erreurs.splice(0);
    assert.equal(dites.length, 1, JSON.stringify(proprietes));
    assert.match(dites[0], /^Valeur refusée : [a-z-]+\.$/, 'la valeur n’est jamais recopiée');
    assert.equal(e.dataset.refusee, '');
    return e;
  };
  const bouton = refus('button', { type: 'button', 'aria-label': 'Retirer\tle filtre \u202E', texte: 'Retirer' });
  assert.equal(bouton.attributs.get('aria-label'), 'Retirer\uFFFDle filtre \uFFFD');
  assert.equal(bouton.textContent, 'Retirer');
  const lien = refus('a', { href: 'javascript:alert(1)', texte: 'Lire' });
  assert.equal(lien.attributs.has('href'), false, 'un lien refusé ne mène nulle part');
  assert.equal(lien.textContent, 'Lire');
  assert.equal(refus('article', { classe: 'critique', id: 'critique-a b' }).attributs.has('id'), false);
  // La marque tient, quel que soit l'ordre des propriétés : une classe posée après le refus ne l'efface pas.
  const cerne = refus('a', { href: 'javascript:alert(1)', classe: 'bouton lien', texte: 'Lire' });
  assert.ok(cerne.classes.has('bouton') && cerne.classes.has('lien'));
  assert.equal(refus('p', { classe: 'a"b' }).attributs.has('class'), false);
  const permis = el('p', { classe: 'aide', texte: 'x' });
  assert.deepEqual([[...permis.classes], permis.dataset], [['aide'], {}]);
  // Un champ dont le nom cacherait une propriété de la page ou de son formulaire le perd (« document.title », « form.submit »).
  for (const name of ['title', 'submit']) {
    assert.equal(refus('input', { type: 'search', name }).attributs.has('name'), false, name);
  }
  assert.equal(el('input', { type: 'search', name: 'filtre-texte' }).attributs.get('name'), 'filtre-texte');
  assert.throws(() => el('p', { onclick: 'x' }), TypeError);
  assert.deepEqual(erreurs, []);
});

// Ce qu'une adresse forgée ou un collage malheureux peut contenir de pire.
const HOSTILES = Object.freeze({
  tabulation: 'a\tb', nul: '\u0000', 'échappement de terminal': 'a\u001b[31mb', 'commandes C1': '\u007f\u0085\u009f',
  'retour à la ligne': 'a\r\nb', renversement: 'abc\u202Edcba', isolats: '\u2066a\u2069', 'marques de direction': '\u200E\u200F\u061C',
  'rien de visible': '\u200B\u200D\uFEFF', 'première moitié': 'a\uD800b', 'seconde moitié': '\uDC00', 'non-caractère': 'a\uFFFEb',
  séparateurs: '\u2028\u2029', étiquettes: 'a\u{E0041}', 'signes empilés': `e${'\u0301'.repeat(5000)}`, 'très long': 'x'.repeat(500000),
  'émojis très longs': '👩🏽\u200D🚀'.repeat(20000), balise: '"><img src=x onerror=alert(1)>', script: 'javascript:alert(1)',
  prototype: '__proto__', pourcent: '%', remontée: '../..',
});
const COMMANDES = /[\p{Cc}\p{Cs}\u202A-\u202E\u2066-\u2069]/u;

/** Rien n'est tombé, et rien de ce qui est affiché, étiqueté ou mis en titre ne porte de commande ni ne déborde. */
function pageSaine(cas) {
  assert.deepEqual(erreurs, [], cas);
  assert.notEqual(titre(), 'Une erreur est survenue', cas);
  assert.doesNotMatch(globalThis.document.title, COMMANDES, cas);
  assert.ok(globalThis.document.title.length < 400, `${cas} : titre de ${globalThis.document.title.length} caractères`);
  assert.ok(vue.textContent.length < 100000, `${cas} : ${vue.textContent.length} caractères`);
  assert.doesNotMatch(vue.textContent, COMMANDES, cas);
  for (const e of vue.descendants()) {
    for (const [nom, valeur] of e.attributs) {
      assert.doesNotMatch(valeur, COMMANDES, `${cas} : ${nom}`);
    }
  }
}

test('aucune adresse forgée ne fait tomber une vue, ni n’y glisse de commande', async () => {
  const vues = [(h) => `#/${h}`, (h) => `#/catalogue/${h}`, (h) => `#/oeuvre/${h}`, (h) => `#/oeuvre/dark/critiques/${h}`,
    (h) => `#/ecrire/${h}`, (h) => `#/comparer/${h}`, (h) => `#/comparer/dark/${h}`, (h) => `#/methode/${h}`,
    ...['recherche', 'type', 'genre', 'pays', 'de', 'a', 'tri'].map((mot) => (h) => `#/catalogue/${mot}/${h}`)];
  for (const [nom, hostile] of Object.entries(HOSTILES)) {
    // Encodée, comme un lien ; et telle quelle, comme un navigateur pourrait la rendre.
    for (const h of [encodeURIComponent(hostile.replace(/\p{Cs}/gu, '')), hostile]) {
      for (const adresse of vues) {
        await aller(adresse(h));
        pageSaine(`${nom}, ${adresse('…')}`);
      }
    }
  }
  await aller('#/catalogue/recherche/a%09b');
  assert.equal(titre(), 'Catalogue');
  assert.equal(trouver('button', aLaClasse('filtre-actif'))[0].attributs.get('aria-label'), 'Enlever le filtre « a b »');
});

test('aucun collage ne fait tomber le catalogue : les résultats suivent toujours la frappe', async () => {
  await aller('#/catalogue');
  const recherche = trouver('input', (e) => e.attributs.get('type') === 'search')[0];
  assert.equal(recherche.attributs.get('maxlength'), String(LONGUEUR_DE_RECHERCHE));
  const annees = trouver('input', (e) => e.attributs.get('type') === 'number');
  for (const [nom, hostile] of Object.entries(HOSTILES)) {
    for (const entree of [recherche, ...annees]) {
      entree.value = hostile;
      await entree.declencher('input');
      pageSaine(`${nom}, frappe`);
      await entree.declencher('change');
      pageSaine(`${nom}, champ quitté`);
      assert.ok(lienPermis(globalThis.location.hash) && globalThis.location.hash.length < 5000, nom);
      if (entree === recherche) {
        assert.equal(entree.value, nettoyerRecherche(hostile), `${nom} : le champ montre ce qui a été cherché`);
      }
    }
    annees.forEach((entree) => {
      entree.value = '';
    });
    recherche.value = 'voyage\ttokyo';
    await recherche.declencher('input');
    assert.deepEqual(trouver('span', aLaClasse('carte-titre')).map((e) => e.textContent), ['Voyage à Tokyo'], nom);
  }
});

test('aucun texte hostile ne fait tomber la page où l’on écrit : il est refusé, à côté de son champ', async () => {
  for (const [nom, hostile] of Object.entries(HOSTILES)) {
    await allerEcrire('roma');
    await remplir({ pour: hostile, contre: hostile, texte: hostile, note: 7 });
    await champ('texte').declencher('change');
    pageSaine(`${nom}, frappe`);
    await trouver('form')[0].declencher('submit');
    await patienter();
    pageSaine(`${nom}, envoi`);
    assert.match(titre(), /^Votre critique/, `${nom} : rien n’est publié`);
  }
  await toutEffacer('roma');
  assert.deepEqual(erreurs, []);
});

test('un texte démesuré se refuse sans être lu, à chaque frappe comme à l’envoi', async () => {
  await allerEcrire('roma');
  const enorme = 'Une phrase qui recommence, encore et encore. '.repeat(120000);
  assert.ok(enorme.length > 5e6);
  // Tout ce qui parcourrait le texte passe par l'une de ces méthodes : aucune ne doit le recevoir.
  const lus = [];
  const vraies = new Map(['normalize', 'match', 'replace', 'split', Symbol.iterator].map((nom) => [nom, String.prototype[nom]]));
  for (const [nom, vraie] of vraies) {
    String.prototype[nom] = function espion(...args) {
      if (this.length > OCTETS_MAX_TEXTE) {
        lus.push(String(nom));
      }
      return Reflect.apply(vraie, this, args);
    };
  }
  const { structuredClone } = globalThis;
  globalThis.structuredClone = (valeur) => {
    if (valeur?.texte?.length > OCTETS_MAX_TEXTE) {
      lus.push('structuredClone');
    }
    return structuredClone(valeur);
  };
  try {
    await remplir({ pour: enorme, texte: enorme, note: 7 });
    await champ('texte').declencher('change');
    await trouver('form')[0].declencher('submit');
    await patienter();
    await trouver('form')[0].declencher('input');
  } finally {
    for (const [nom, vraie] of vraies) {
      String.prototype[nom] = vraie;
    }
    globalThis.structuredClone = structuredClone;
  }
  assert.deepEqual([...new Set(lus)], []);
  assert.match(trouver('p', aLaClasse('compteur'))[0].textContent, /^Bien trop long : 5\s000 caractères au plus\.$/);
  assert.equal(trouver('p', aLaClasse('ecrire-reste'))[0].textContent, 'Votre texte est bien trop long.');
  assert.match(trouver('div', aLaClasse('erreurs'))[0].textContent, /trop volumineux/);
  // Rien n'est coupé sans le dire : le texte reste dans le champ, et le brouillon le garde.
  assert.equal(champ('texte').value.length, enorme.length);
  await aller('#/oeuvre/roma');
  await aller('#/ecrire/roma');
  assert.equal(champ('texte').value.length, enorme.length);
  await toutEffacer('roma');
  assert.deepEqual(erreurs, []);
});

test('chaque attribut posé passait la liste blanche, et chaque lien est permis', () => {
  assert.ok(attributsVus.size > 50, `${attributsVus.size} attributs différents posés`);
  const directs = new Set(['aria-invalid', 'aria-current']);
  let classes = 0;
  for (const [nom, valeur] of attributsVus.values()) {
    if (directs.has(nom)) {
      continue;
    }
    if (nom === 'class') {
      // Sa règle est à part (dom.js) ; elle est jugée comme les autres.
      assert.ok(classesPermises(valeur), valeur);
      classes += 1;
      continue;
    }
    assert.doesNotThrow(() => controlerAttribut(nom, valeur), `${nom}=${valeur}`);
    if (nom === 'href') {
      assert.ok(lienPermis(valeur), valeur);
    }
  }
  assert.ok(classes > 50, `${classes} classes différentes posées`);
  // Au moins une route et une notice Wikidata ont été posées.
  const liens = [...attributsVus.values()].filter(([nom]) => nom === 'href').map(([, v]) => v);
  assert.ok(liens.some((v) => v.startsWith('#/oeuvre/')));
  assert.ok(liens.some((v) => v.startsWith('https://www.wikidata.org/wiki/Q')));
});

// En dernier : la page rechargée prend la place de celle des essais précédents.
test('recharger la page garde la place : c’est le navigateur qui la rend, et la page n’y touche pas', async () => {
  await aller('#/catalogue/type/film');
  ecouteursDeLaFenetre.get('pageshow')();
  assert.equal(fauxHistory.scrollRestoration, 'manual', 'd’une vue à l’autre, le navigateur ne défile pas de son côté');
  ecouteursDeLaFenetre.get('pagehide')();
  assert.equal(fauxHistory.scrollRestoration, 'auto');
  globalThis.window.scrollY = 1234;
  const defilements = [];
  const defiler = globalThis.window.scrollTo;
  globalThis.window.scrollTo = (x, y) => defilements.push(y);
  await import('../site/app.js?rechargee');
  await new Promise((resoudre) => setImmediate(resoudre));
  globalThis.window.scrollTo = defiler;
  assert.equal(titre(), 'Catalogue');
  assert.equal(cochee('type'), 'film');
  assert.deepEqual(defilements, []);
  assert.deepEqual(erreurs, []);
});

// ---------------------------------------------------------------------------------------------------------------
// L'agrégateur : les vues que le serveur remplit

const lesCartes = () => trouver('a', aLaClasse('carte'));
const texteDe = (nom) => trouver(...nom).map((e) => e.textContent);

test('l’accueil de l’agrégateur : de vrais chiffres, un exemple calculé, des rangées courtes, aucune critique inventée', async () => {
  await visiter('#/');
  assert.equal(titre(), 'Quel film ou quelle série cherchez-vous ?');
  const etat = catalogueServi.etat();
  assert.equal(trouver('p', aLaClasse('une-compte'))[0].textContent,
    `${SITE.accroche}. ${etat.films} films et ${etat.series} séries, dont ${etat.avecNote} ont une note.`);
  assert.equal(trouver('dl').length, 0, 'une phrase, pas de compteurs');
  // L'exemple : la note, ce qu'il faut en penser, et un point par source sur la règle.
  assert.equal(trouver('div', aLaClasse('echelle')).length, 1);
  assert.ok(lesCartes().length > 0 && lesCartes().length <= 60, `${lesCartes().length} cartes`);
  assert.ok(!vue.textContent.includes('compte-demo'));
  assert.ok(lesCartes().every((a) => /^#\/titre\/Q[0-9]+$/.test(a.attributs.get('href'))));
  assert.deepEqual(erreurs, []);
});

test('le nom du site vient des réglages : dans le bandeau, dans l’onglet, et son accroche à l’accueil', async () => {
  assert.equal(marque['marque-nom'].textContent, SITE.nom);
  assert.equal(marque['marque-etiquette'].hidden, !SITE.nomDeTravail);
  await visiter('#/');
  assert.equal(globalThis.document.title, `Accueil · ${SITE.nom}`);
  assert.ok(trouver('p', aLaClasse('une-compte'))[0].textContent.startsWith(SITE.accroche));
  await visiter('#/methode');
  assert.ok(trouver('p', aLaClasse('chapeau'))[0].textContent.startsWith(`${SITE.nom} n’écrit pas de critiques`));
});

test('les mots du site sont partout les mêmes : note commune, barème, en attente de notes, à l’unisson, débat', async () => {
  const anciens = /note de synthèse|méthode|pas encore de note|sources (?:sont|ne sont pas) (?:à peu près )?d’accord|se contredisent/i;
  for (const page of ['#/', '#/films', '#/series', '#/titre/Q1', '#/titre/Q2', '#/titre/Q3', '#/titre/Q4', '#/methode', '#/demonstration',
    '#/demonstration/methode', '#/methode/note', '#/catalogue', '#/oeuvre/dark', '#/comparer/parasite/get-out']) {
    await visiter(page);
    assert.doesNotMatch(`${vue.textContent} ${globalThis.document.title}`, anciens, page);
    for (const e of trouver('a').concat(trouver('section'), trouver('button'))) {
      assert.doesNotMatch(e.attributs.get('aria-label') ?? '', anciens, page);
    }
  }
  await visiter('#/films');
  assert.equal(trouver('span', aLaClasse('carte-note-vide')).map((e) => e.textContent).find((t) => !/^Une seule/.test(t)), 'En attente de notes');
});

test('une carte ne dit le titre qu’une fois : rien sur l’affiche, et le titre original seulement s’il diffère', async () => {
  for (const page of ['#/', '#/films', '#/series', '#/catalogue', '#/oeuvre/dark']) {
    await visiter(page);
    assert.ok(lesCartes().length > 0, page);
    for (const carte of lesCartes()) {
      const lire = (nom) => dans(carte, aLaClasse(nom)).map((e) => e.textContent);
      assert.deepEqual(lire('affiche'), [''], `${page} : rien n’est écrit sur l’affiche`);
      const [legende] = lire('carte-titre');
      assert.ok(lire('carte-original').every((t) => t !== legende), legende);
    }
  }
  await visiter('#/films');
  const originalDe = (q) => dans(lesCartes().find((a) => a.attributs.get('href') === `#/titre/${q}`), aLaClasse('carte-original')).map((e) => e.textContent);
  assert.deepEqual([originalDe('Q1'), originalDe('Q2')], [['기생충'], []]);
});

test('une recherche lancée de l’accueil mène à la liste, et Précédent ramène à l’accueil', async () => {
  await visiter('#/');
  trouver('input', (e) => e.attributs.get('type') === 'search')[0].value = '  bong ';
  const avant = vue.enfants[0];
  trouver('form')[0].declencher('submit');
  await arriver(avant);
  assert.equal(globalThis.location.hash, '#/tout/recherche/bong');
  assert.deepEqual(lesCartes().map((a) => a.attributs.get('href')), ['#/titre/Q1']);
  const liste = vue.enfants[0];
  await precedent();
  await arriver(liste);
  assert.equal(titre(), 'Quel film ou quelle série cherchez-vous ?');
});

test('une liste ne montre jamais plus d’une page, et ne demande que celle-là', async () => {
  demandees.length = 0;
  await visiter('#/films');
  assert.equal(titre(), 'Films');
  assert.equal(lesCartes().length, PAR_PAGE);
  assert.deepEqual(demandees.filter((a) => a.startsWith('api/oeuvres')), ['api/oeuvres?type=film&page=1']);
  const [pages] = trouver('nav', aLaClasse('pages'));
  const liens = dans(pages, (e) => e.nom === 'a').map((a) => a.attributs.get('href'));
  assert.ok(liens.includes('#/films/page/2'));
  assert.ok(liens.every((l) => lienPermis(l)));
  await visiter('#/films/page/2');
  assert.equal(lesCartes().length, PAR_PAGE);
  assert.match(globalThis.document.title, /^Films, page 2 · /);
  await visiter('#/films/page/999');
  assert.equal(titre(), 'Page introuvable');
  await visiter('#/films/genre/inexistant');
  assert.equal(titre(), 'Page introuvable');
  assert.deepEqual(erreurs, []);
});

test('la liste sans type compte des titres, et ses ordres s’accordent avec eux', async () => {
  await visiter('#/tout');
  assert.match(texteDe(['p', aLaClasse('compte-resultats')])[0], /^[0-9]+ titres, les plus connus d’abord$/);
  assert.ok(trouver('label', (e) => e.textContent === 'Les mieux notés').length > 0);
  assert.deepEqual(erreurs, []);
});

test('les séries, leurs formes et leurs filtres : l’adresse suit, un filtre se retire', async () => {
  await visiter('#/series');
  assert.deepEqual(lesCartes().map((a) => a.attributs.get('href')), ['#/titre/Q6', '#/titre/Q7', '#/titre/Q3']);
  assert.match(texteDe(['p', aLaClasse('compte-resultats')])[0], /^3 séries, les plus connues d’abord$/);
  // Peu de séries ont une note : la page le dit d'avance, et mène à celles-là.
  const versLesNotees = () => trouver('a', (e) => e.attributs.get('href') === '#/series/notees/oui/tri/note');
  assert.equal(versLesNotees().length, 1);
  assert.match(vue.textContent, /3 séries sur 3 ont une note\. Voir seulement les séries notées/);
  await choisir('forme', 'animation');
  await patienter();
  await patienter();
  assert.equal(globalThis.location.hash, '#/series/forme/animation');
  assert.equal(lesCartes().length, 0);
  assert.equal(trouver('div', aLaClasse('salle-vide')).length, 1);
  await trouver('button', aLaClasse('filtre-actif'))[0].declencher('click');
  await patienter();
  assert.equal(globalThis.location.hash, '#/series');
  assert.equal(lesCartes().length, 3);
  assert.equal(focalise, trouver('p', aLaClasse('compte-resultats'))[0]);
  assert.deepEqual(erreurs, []);
});

/** Retient chaque réponse du serveur jusqu'à ce qu'on la lâche, par un bout de son adresse. */
function retenirLesReponses() {
  const retenues = new Map();
  aLaPlace = async (adresse) => {
    const { statut, corps } = await repondreALApi(catalogueServi, `/${adresse}`);
    await new Promise((resoudre) => retenues.set(adresse, resoudre));
    return new Response(enJson(corps), { status: statut, headers: { 'Content-Type': 'application/json' } });
  };
  return async (bout) => {
    const pause = () => new Promise((resoudre) => setTimeout(resoudre, 30));
    await pause();
    const adresses = [...retenues.keys()].filter((a) => a.includes(bout));
    assert.equal(adresses.length, 1, `${bout} : ${adresses}`);
    retenues.get(adresses[0])();
    await pause();
  };
}

test('une liste montre d’abord ses titres : trois boutons toujours pareils, les filtres choisis au-dessus, le texte cherché dans son champ', async () => {
  await visiter('#/films/recherche/parasite/genre/drame');
  assert.deepEqual(trouver('button', aLaClasse('reglages-bouton')).map((e) => e.textContent), ['Genre', 'Autres filtres', 'Trier']);
  assert.ok(trouver('div', aLaClasse('reglages-panneau')).every((e) => e.hidden), 'les choix sont repliés');
  assert.deepEqual(trouver('button', aLaClasse('filtre-actif')).map((e) => e.textContent), ['drame']);
  assert.equal(texteDe(['p', aLaClasse('compte-resultats')])[0].replace(/\s/g, ' '), '1 film pour « parasite »');
  const [recherche] = trouver('input', (e) => e.attributs.get('type') === 'search');
  assert.equal(recherche.attributs.get('aria-describedby'), 'recherche-liste-aide');
  // Entrée mène aux résultats : sur un téléphone, le clavier se referme.
  recherche.value = 'parasit';
  await trouver('form', aLaClasse('catalogue-recherche'))[0].declencher('submit');
  assert.equal(focalise, trouver('p', aLaClasse('compte-resultats'))[0]);
  assert.deepEqual(erreurs, []);
});

test('rien trouvé : la page le dit une fois, et propose une sortie qui a une chance', async () => {
  const sorties = () => [...trouver('div', aLaClasse('salle-vide-sorties'))[0].descendants()].map((e) => e.textContent);
  const dit = () => texteDe(['p', aLaClasse('compte-resultats')])[0].replace(/\s/g, ' ');
  await visiter('#/films/recherche/xzqwv');
  assert.equal(dit(), 'Rien trouvé pour « xzqwv ».');
  assert.equal(texteDe(['p', aLaClasse('recherche-dite')])[0], '');
  assert.deepEqual(sorties(), ['Chercher dans les films et les séries']);
  assert.equal(trouver('a', aLaClasse('bouton'))[0].attributs.get('href'), '#/tout/recherche/xzqwv');
  await visiter('#/tout/recherche/xzqwv');
  assert.deepEqual(sorties(), ['Voir tous les titres']);
  await bouton('Voir tous les titres').declencher('click');
  assert.equal(globalThis.location.hash, '#/tout');
  assert.equal(focalise, trouver('p', aLaClasse('compte-resultats'))[0]);
  // Un filtre de trop : on l'enlève sans perdre ce qu'on cherchait.
  await visiter('#/tout/recherche/parasite/de/2020');
  assert.deepEqual(sorties(), ['Enlever les filtres']);
  await bouton('Enlever les filtres').declencher('click');
  assert.equal(globalThis.location.hash, '#/tout/recherche/parasite');
  assert.ok(lesCartes().length > 0);
  assert.deepEqual(erreurs, []);
});

test('une page qui n’est pas venue se redemande d’un bouton ; une recherche aussi', async () => {
  try {
    aLaPlace = async () => new Response('', { status: 500 });
    await visiter('#/titre/Q1');
    assert.equal(titre(), 'Le site ne répond pas');
    aLaPlace = null;
    const avant = vue.enfants[0];
    await bouton('Réessayer').declencher('click');
    await arriver(avant);
    assert.equal(titre(), 'Parasite');
    await visiter('#/films');
    assert.equal(bouton('Réessayer').hidden, true);
    aLaPlace = async () => new Response('', { status: 500 });
    const [recherche] = trouver('input', (e) => e.attributs.get('type') === 'search');
    recherche.value = 'parasite';
    await recherche.declencher('change');
    assert.equal(bouton('Réessayer').hidden, false);
    aLaPlace = null;
    await bouton('Réessayer').declencher('click');
    assert.equal(bouton('Réessayer').hidden, true);
    assert.deepEqual(lesCartes().map((a) => a.attributs.get('href')), ['#/titre/Q1']);
  } finally {
    aLaPlace = null;
  }
  assert.deepEqual(erreurs, []);
});

test('Précédent rend la place de la page et celle de chaque rangée ; le lien de retour nomme la page d’où l’on vient', async () => {
  await visiter('#/');
  const rangee = () => trouver('ul', (e) => e.id === 'titre-films-liste' || e.attributs.get('id') === 'titre-films-liste')[0];
  rangee().scrollLeft = 480;
  globalThis.window.scrollY = 700;
  await visiter('#/titre/Q1');
  assert.equal(globalThis.window.scrollY, 0);
  assert.equal(trouver('p', aLaClasse('fil'))[0].textContent, '← Accueil');
  const fiche = vue.enfants[0];
  await precedent();
  await arriver(fiche);
  assert.deepEqual([globalThis.window.scrollY, rangee().scrollLeft], [700, 480]);
  await visiter('#/films/genre/drame');
  await visiter('#/titre/Q1');
  const [retour] = dans(trouver('p', aLaClasse('fil'))[0], (e) => e.nom === 'a');
  assert.deepEqual([retour.textContent, retour.attributs.get('href')], ['← Films', '#/films/genre/drame']);
});

test('la réponse d’une recherche dépassée ne remplace pas la dernière', async () => {
  await visiter('#/films');
  const lacher = retenirLesReponses();
  try {
    const [recherche] = trouver('input', (e) => e.attributs.get('type') === 'search');
    recherche.value = 'parasite';
    recherche.declencher('change');
    recherche.value = 'sans rien';
    recherche.declencher('change');
    await lacher('sans+rien');
    assert.deepEqual(lesCartes().map((a) => a.attributs.get('href')), ['#/titre/Q4']);
    await lacher('parasite');
    assert.deepEqual(lesCartes().map((a) => a.attributs.get('href')), ['#/titre/Q4']);
    assert.equal(globalThis.location.hash, '#/films/recherche/sans%20rien');
  } finally {
    aLaPlace = null;
  }
});

test('une recherche qui échoue le dit, et la même recherche peut repartir', async () => {
  await visiter('#/films');
  const [recherche] = trouver('input', (e) => e.attributs.get('type') === 'search');
  recherche.value = 'parasite';
  aLaPlace = async () => new Response('', { status: 500 });
  await recherche.declencher('change');
  aLaPlace = null;
  assert.match(texteDe(['p', aLaClasse('compte-resultats')])[0], /ne répond pas/);
  assert.equal(lesCartes().length, PAR_PAGE, 'les œuvres d’avant restent');
  assert.equal(globalThis.location.hash, '#/films');
  await recherche.declencher('change');
  await patienter();
  assert.deepEqual(lesCartes().map((a) => a.attributs.get('href')), ['#/titre/Q1']);
  assert.equal(globalThis.location.hash, '#/films/recherche/parasite');
});

test('la fiche d’un titre : les sources côte à côte, la note commune et sa formule, l’accord en mots et leur légende', async () => {
  await visiter('#/titre/Q1');
  assert.equal(titre(), 'Parasite');
  const attendue = synthese(SERVIES[0].scores);
  assert.equal(trouver('span', aLaClasse('note-valeur'))[0].textContent, String(attendue.note));
  assert.equal(trouver('p', aLaClasse('calcul'))[0].textContent, ecrireLaFormule(attendue));
  assert.deepEqual(trouver('h2').slice(0, 3).map((e) => e.textContent), ['Synthèse par IA', 'Qui a donné quoi', 'Le calcul de la note commune']);
  assert.equal(trouver('p', aLaClasse('accord-mot'))[0].textContent, 'Accord entre les sources : Avis nuancés');
  // La règle : un point par source qui compte, et la valeur de la plus sévère et de la plus généreuse ; à moins de
  // 15 points l'une de l'autre, les deux se disent en une étiquette.
  assert.equal(trouver('span', aLaClasse('echelle-point')).length, attendue.comptees.length);
  assert.deepEqual(trouver('span', aLaClasse('echelle-etiquette')).map((e) => e.textContent), ['de 85 à 96']);
  // Les mots ne se devinent pas : leur légende est à côté, avec les seuils du calcul.
  assert.equal(trouver('p', aLaClasse('accord-legende'))[0].textContent, 'L’écart se compte entre la source la plus sévère et la plus '
    + 'généreuse. « Tout le monde est d’accord » : de 0 à 10 points d’écart ; « Avis nuancés » : de 11 à 20 points ; « Ça fait débat » : 21 points ou plus.');
  const sources = trouver('span', aLaClasse('source-nom')).map((e) => e.textContent);
  assert.deepEqual(sources, ['Metacritic', 'Rotten Tomatoes', 'Internet Movie Database', 'Rotten Tomatoes']);
  assert.match(vue.textContent, /la part d’avis favorables, pas une moyenne/);
  assert.match(vue.textContent, /noté 96\/100 · 52 avis · relevé en mai 2024/);
  assert.match(vue.textContent, /D’après Wikidata/);
  const dehors = trouver('a', (e) => /^https/.test(e.attributs.get('href')));
  assert.deepEqual(dehors.map((a) => [a.attributs.get('href'), a.attributs.get('rel')]), [['https://www.wikidata.org/wiki/Q1', 'noopener noreferrer']]);
  assert.equal(trouver('a', (e) => e.textContent === 'Bong Joon-ho')[0].attributs.get('href'), '#/tout/recherche/Bong%20Joon-ho');
  assert.deepEqual(erreurs, []);
});

test('le barème et chaque fiche disent quand les notes ont été relevées dans Wikidata', async () => {
  for (const page of ['#/methode', '#/titre/Q1']) {
    await visiter(page);
    assert.match(vue.textContent, /relevées dans Wikidata du 21 décembre 2026 au 23 décembre 2026/, page);
    assert.doesNotMatch(vue.textContent, /mis à jour/, page);
  }
});

test('une note faite d’un relevé sans date se dit fragile ; les autres, non', async () => {
  await visiter('#/titre/Q5');
  assert.match(vue.textContent, /Note fragile : 1 source sur 2 est relevée sans date/);
  assert.match(vue.textContent, /date inconnue/);
  await visiter('#/titre/Q1');
  assert.doesNotMatch(vue.textContent, /fragile/i);
});

test('sans deux sources, la fiche ne donne pas de note ; un titre inconnu ne mène nulle part', async () => {
  for (const q of ['Q2', 'Q4']) {
    await visiter(`#/titre/${q}`);
    assert.match(vue.textContent, /Pas assez de sources/, q);
    assert.equal(trouver('span', aLaClasse('note-valeur')).length, 0, q);
    assert.equal(trouver('div', aLaClasse('echelle')).length, 0, q);
  }
  await visiter('#/titre/Q3');
  assert.match(vue.textContent, /Ça fait débat.*2 sources, 42 points d’écart/);
  assert.match(vue.textContent, /Une série créée par Craig Mazin, Une autre et Un dernier/);
  await visiter('#/titre/Q999');
  assert.equal(titre(), 'Page introuvable');
  assert.deepEqual(erreurs, []);
});

test('TVmaze seule : sa note s’affiche avec « 1 source », sans mot d’accord, avec le lien et la licence qu’elle demande', async () => {
  await visiter('#/titre/Q6');
  assert.equal(trouver('span', aLaClasse('note-valeur'))[0].textContent, '82');
  assert.equal(trouver('h2')[2].textContent, 'La note d’une seule source');
  assert.match(trouver('div', aLaClasse('fiche-note'))[0].textContent, /^82 sur 100L’avis d’une seule source : TVmaze/);
  assert.doesNotMatch(vue.textContent, /unisson|d’accord|nuancés|débat|note commune/i);
  assert.match(vue.textContent, /Public · noté 8\.2\/10 · nombre d’avis non communiqué · relevé en décembre 2026/);
  const dehors = trouver('a', (e) => /^https/.test(e.attributs.get('href')));
  assert.deepEqual(dehors.map((a) => a.attributs.get('href')), ['https://www.tvmaze.com/shows/169',
    'https://creativecommons.org/licenses/by-sa/4.0/deed.fr', 'https://www.wikidata.org/wiki/Q6']);
  assert.ok(dehors.every((a) => a.attributs.get('rel') === 'noopener noreferrer' && a.attributs.get('referrerpolicy') === 'no-referrer'));
  await visiter('#/series/tri/note');
  assert.deepEqual(lesCartes().map((a) => a.attributs.get('href')).slice(0, 3), ['#/titre/Q7', '#/titre/Q6', '#/titre/Q3']);
  assert.match(lesCartes()[1].textContent, /82 sur 100 · 1 source/);
  assert.deepEqual(erreurs, []);
});

test('TVmaze avec d’autres : une demi-voix, dite et écrite dans la formule ; TMDB se lit à part, hors du calcul', async () => {
  await visiter('#/titre/Q7');
  assert.equal(trouver('p', aLaClasse('calcul'))[0].textContent, '(96 + 94 + ½ × 82) ÷ 2,5 = 92,4, arrondi à 92');
  assert.equal(trouver('span', aLaClasse('note-valeur'))[0].textContent, '92');
  assert.match(vue.textContent, /TVmaze n’y pèse que la moitié d’une voix/);
  assert.match(vue.textContent, /À part de la moyenne/);
  const aPart = trouver('div', aLaClasse('sources-a-part'))[0].textContent;
  assert.match(aPart, /TMDB.*8\.7\/10.*n’en permettent pas la moyenne/);
  await visiter('#/titre/Q1');
  assert.doesNotMatch(vue.textContent, /moitié|À part de la moyenne/);
  assert.deepEqual(erreurs, []);
});

test('le barème dit d’où viennent les notes des séries, ce que pèse TVmaze et sous quelle licence', async () => {
  await visiter('#/methode');
  assert.match(vue.textContent, /TVmaze.*CC BY-SA 4\.0/);
  assert.match(vue.textContent, /ne dit pas combien de personnes ont voté/);
  assert.ok(vue.textContent.includes('(96 + ½ × 82 + 80) ÷ 2,5 = 86,8, arrondi à 87'));
  assert.ok(trouver('a', (e) => e.attributs.get('href') === 'https://www.tvmaze.com/').length > 0);
});

test('un titre, une personne ou une source à chevrons ne sont jamais que du texte', async () => {
  await visiter('#/titre/Q100');
  assert.equal(titre(), SERVIES.find((o) => o.q === 'Q100').titre);
  assert.equal(trouver('b').length + trouver('script').length + trouver('img').length + dessinsInconnus().length, 0);
  for (const a of trouver('a')) {
    assert.ok(lienPermis(a.attributs.get('href')), a.attributs.get('href'));
  }
  await visiter('#/films/tri/titre');
  assert.equal(trouver('script').length + trouver('img').length + dessinsInconnus().length, 0);
  assert.ok(trouver('span', aLaClasse('carte-titre')).every((e) => Array.from(e.textContent).length <= 90), 'un titre sans fin est coupé');
  assert.deepEqual(erreurs, []);
});

test('les mentions que Trakt et TMDB exigent : absentes tant qu’ils ne se montrent pas, mot pour mot ensuite ; TMDB avec son logo', async () => {
  const { blocDesMentions } = await import('../site/vue-agregateur.js');
  await visiter('#/methode');
  assert.doesNotMatch(vue.textContent, /not endorsed/);
  assert.equal(blocDesMentions({ tvmaze: { montrer: false } }), null);
  assert.match(blocDesMentions().textContent, /TVmaze/);
  const trakt = blocDesMentions({ trakt: { montrer: true }, tmdb: { montrer: false } });
  assert.match(trakt.textContent, new RegExp(`${SITE.nom} uses Trakt but is not endorsed or certified by Trakt\\.`));
  assert.doesNotMatch(trakt.textContent, /TMDB/);
  const deux = blocDesMentions({ trakt: { montrer: true }, tmdb: { montrer: true } });
  assert.match(deux.textContent, /This website uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB\./);
  assert.match(deux.textContent, /elle est la nôtre/);
  const logos = (noeud) => (noeud.attributs?.get('class') === 'logo-tmdb' ? 1 : 0) + (noeud.enfants ?? []).reduce((t, n) => t + logos(n), 0);
  assert.deepEqual([logos(trakt), logos(deux)], [0, 1]);
  assert.deepEqual(erreurs, []);
});

test('« Ce qu’en dit la presse » : l’extrait en texte seul, jamais sans son article, sa licence et sa version ; rien sans donnée', async () => {
  const lien = (noeud) => dans(noeud, (e) => e.nom === 'a');
  const piege = '<script>alert(1)</script><img src=x onerror=alert(1)> & « bon ».';
  const accueils = { Q1: { texte: `${piege}\nSecond paragraphe.`, langue: 'fr', article: 'Parasite <b>film</b>', revision: 42, date: '2026-12-28' },
    Q3: { texte: 'Critics praised it.', langue: 'en', article: 'Chernobyl', revision: 7, date: '2026-12-28' } };
  const bloc = blocAccueilCritique('Q1', accueils);
  assert.deepEqual(dans(bloc, (e) => e.nom === 'p').slice(0, 2).map((e) => e.textContent), [piege, 'Second paragraphe.']);
  assert.deepEqual([...new Set(dans(bloc, () => true).map((e) => e.nom))].sort(), ['a', 'h2', 'p'], 'aucun élément né du texte');
  assert.match(bloc.textContent, /^Ce qu’en dit la presse/);
  assert.ok(bloc.textContent.includes('Source : Wikipédia, article « Parasite <b>film</b> », licence CC BY-SA 4.0.'));
  assert.ok(bloc.textContent.endsWith('de la version lue le 28 décembre 2026 : fr.wikipedia.org/?oldid=42'));
  assert.deepEqual(lien(bloc).map((a) => ['href', 'target', 'rel', 'referrerpolicy'].map((nom) => a.attributs.get(nom))),
    [['https://creativecommons.org/licenses/by-sa/4.0/deed.fr', '_blank', 'noopener noreferrer', 'no-referrer']]);
  assert.doesNotMatch(bloc.textContent, /anglais/);
  // L'article anglais, tel quel : la langue se dit avant le texte, et l'attribution mène au bon article.
  const anglais = dans(blocAccueilCritique('Q3', accueils), (e) => e.nom === 'p').map((e) => e.textContent);
  assert.deepEqual(anglais.slice(0, 3), ['Texte en anglais', 'Critics praised it.', 'Source : Wikipédia en anglais, article « Chernobyl », licence CC BY-SA 4.0.']);
  assert.ok(anglais[3].endsWith(': en.wikipedia.org/?oldid=7'));
  for (const absent of ['Q2', '__proto__', 'constructor', '']) {
    assert.equal(blocAccueilCritique(absent, accueils), null, absent);
  }
  // Chaque extrait du site a son attribution, et passe la liste blanche.
  for (const [q, { article, langue, revision }] of Object.entries(ACCUEILS)) {
    const dit = blocAccueilCritique(q).textContent;
    assert.ok(dit.includes(`Source : Wikipédia${langue === 'en' ? ' en anglais' : ''}, article « ${article} », licence CC BY-SA 4.0.`.replaceAll('\u00a0', ' ')) && dit.endsWith(` ${langue}.wikipedia.org/?oldid=${revision}`), q);
  }
  // Dans la page : sous l'en-tête de la fiche quand il y a un extrait, absent sinon, et rien sur une page introuvable.
  const [connu] = Object.keys(ACCUEILS);
  const blocs = () => trouver('section', aLaClasse('accueil-critique'));
  await visiter('#/titre/Q1');
  assert.equal(blocs().length, 0);
  await visiter(`#/titre/${connu}`);
  assert.deepEqual([titre(), blocs().length], ['Page introuvable', 0]);
  const servi = enMemoire([AU_CATALOGUE(Number(connu.slice(1)))]);
  aLaPlace = async (adresse) => {
    const { statut, corps } = await repondreALApi(servi, `/${adresse}`);
    return new Response(enJson(corps), { status: statut, headers: { 'Content-Type': 'application/json; charset=utf-8' } });
  };
  try {
    await visiter('#/');
    await visiter(`#/titre/${connu}`);
    assert.equal(blocs().length, 1);
    assert.deepEqual(blocs()[0].parentNode.children.map((e) => e.attributs.get('class').split(' ')[0]), ['fiche-tete', 'bloc', 'fiche-colonnes']);
  } finally {
    aLaPlace = null;
  }
  assert.deepEqual(erreurs, []);
});

test('le barème de l’agrégateur dit ses règles avec les nombres du calcul ; la démonstration garde les siennes', async () => {
  await visiter('#/methode');
  assert.match(vue.textContent, /pages de Wikipédia et des autres projets Wikimédia/);
  assert.doesNotMatch(vue.textContent, /langues sur Wikipédia/);
  assert.equal(titre(), 'Une note, et d’où elle sort');
  assert.equal(globalThis.document.title, `D’où viennent les notes · ${SITE.nom}`);
  assert.match(vue.textContent, /domaine public \(licence CC0\)/);
  assert.match(vue.textContent, /au moins 2 sources/);
  assert.match(vue.textContent, /Tout le monde est d’accord : de 0 à 10 points d’écart\..*Avis nuancés : de 11 à 20 points\..*Ça fait débat : 21 points ou plus/);
  assert.ok(vue.textContent.includes('(96 + 94 + 80) ÷ 3 = 90'));
  // Le calcul montré, écrit en entier : il se lit sans le voir bouger.
  assert.deepEqual(trouver('p', aLaClasse('figure-phrase')).map((e) => e.textContent.replace(/\s/g, ' ')),
    ['« 4,5 sur 5 » devient 90 sur 100.', '« 9,2 sur 10 » devient 92 sur 100.', 'La moyenne des deux : (92 + 90) ÷ 2 = 91.']);
  assert.deepEqual(erreurs, []);
});

test('le bandeau « Démonstration » coiffe les pages aux critiques inventées, et elles seules', async () => {
  for (const [page, cache] of [['#/', true], ['#/films', true], ['#/titre/Q1', true], ['#/methode', true], ['#/demonstration', false],
    ['#/catalogue', false], ['#/oeuvre/dark', false], ['#/ecrire/dark', false], ['#/comparer', false], ['#/methode/note', false],
    ['#/demonstration/methode', false], ['#/nulle-part', true]]) {
    await visiter(page);
    assert.equal(bandeau.hidden, cache, page);
    assert.equal(/compte-demo-/.test(vue.textContent) && cache, false, page);
  }
});

test('le catalogue de la démonstration reste petit : il s’affiche en entier', async () => {
  await aller('#/catalogue');
  assert.equal(lesCartes().length, CATALOGUE.length);
  assert.ok(CATALOGUE.length <= 60, 'au-delà, il lui faut des pages, comme à l’agrégateur');
});

test('un serveur occupé (429) n’est pas en panne : la page le dit, et ne demande pas de le relancer', async () => {
  await visiter('#/films');
  aLaPlace = async () => new Response('{"erreur":"x"}', { status: 429, headers: { 'Content-Type': 'application/json', 'Retry-After': '0' } });
  try {
    const [recherche] = trouver('input', (e) => e.attributs.get('type') === 'search');
    recherche.value = 'parasite';
    await recherche.declencher('change');
    assert.match(texteDe(['p', aLaClasse('compte-resultats')])[0], /site est très demandé/);
    await visiter('#/titre/Q1');
    assert.equal(titre(), 'Le site est très demandé');
    assert.doesNotMatch(vue.textContent, /serveur\.js/);
  } finally {
    aLaPlace = null;
  }
  assert.deepEqual(erreurs, []);
});

test('une recherche de plus de six mots le dit : seuls les premiers ont servi', async () => {
  await visiter('#/tout/recherche/parasite%20un%20deux%20trois%20quatre%20cinq%20six%20sept');
  assert.match(texteDe(['p', aLaClasse('recherche-dite')])[0], /seuls ses premiers mots ont servi/);
  await visiter('#/tout/recherche/parasite');
  assert.equal(texteDe(['p', aLaClasse('recherche-dite')])[0], '');
});

test('un serveur qui ne répond pas, ou qui n’a pas d’API : la page dit quoi faire, sans erreur', async () => {
  try {
    aLaPlace = async () => new Response('Introuvable.', { status: 404, headers: { 'Content-Type': 'text/plain' } });
    await visiter('#/films');
    assert.equal(titre(), 'Le site ne répond pas');
    assert.match(vue.textContent, /node serveur\/serveur\.js/);
    aLaPlace = async () => {
      throw new TypeError('réseau');
    };
    await visiter('#/titre/Q1');
    assert.equal(titre(), 'Le site ne répond pas');
  } finally {
    aLaPlace = null;
  }
  assert.deepEqual(erreurs, []);
});

test('l’agrégateur : aucune ligne ne commence par une ponctuation double', async () => {
  const textes = (noeud) => noeud.enfants.flatMap((e) => (e instanceof FauxTexte ? [e.texte] : textes(e)));
  for (const page of ['#/', '#/films', '#/series', '#/titre/Q1', '#/titre/Q2', '#/titre/Q3', '#/methode']) {
    await visiter(page);
    for (const texte of textes(vue)) {
      assert.doesNotMatch(texte, / [:;?!»]|« /, `${page} : ${texte}`);
    }
  }
});

test('chaque attribut posé par l’agrégateur passe la liste blanche', () => {
  for (const [nom, valeur] of attributsVus.values()) {
    if (nom === 'class') {
      assert.ok(classesPermises(valeur), valeur);
    } else if (!['aria-invalid', 'aria-current'].includes(nom)) {
      assert.doesNotThrow(() => controlerAttribut(nom, valeur), `${nom}=${valeur}`);
    }
  }
  // Le seul dessin SVG est la scène d'une affiche : des tracés et des classes, ni style, ni lien, ni adresse, ni gestionnaire.
  assert.ok(attributsDesDessins.size > 100);
  assert.deepEqual([...new Set([...attributsDesDessins].map((a) => a.slice(0, a.indexOf('='))))].sort(),
    ['class', 'd', 'focusable', 'opacity', 'preserveAspectRatio', 'stroke-width', 'transform', 'viewBox']);
  assert.ok([...attributsDesDessins].every((a) => !/url|:|javascript/i.test(a)));
});

test('un filtre dont la réponse arrive quand on est déjà parti ne change pas l’adresse', async () => {
  await visiter('#/films');
  const lacher = retenirLesReponses();
  try {
    choisir('tri', 'titre');
    const avant = vue.enfants[0];
    await aller('#/titre/Q1');
    await lacher('tri=titre');
    assert.equal(globalThis.location.hash, '#/titre/Q1');
    await lacher('oeuvres/Q1');
    assert.notEqual(vue.enfants[0], avant);
    assert.equal(titre(), 'Parasite');
  } finally {
    aLaPlace = null;
  }
});

// ---------------------------------------------------------------------------------------------------------------
// L'interrupteur levé, dans une copie du site : les vues ne demandent plus toutes les critiques. Tout en dernier, la copie prend la page.

/** Une copie du site, l'interrupteur levé, dans un dossier temporaire. */
function copieSurLeLangage(dossier) {
  cpSync(fileURLToPath(new URL('../site/', import.meta.url)), dossier, { recursive: true });
  writeFileSync(path.join(dossier, 'package.json'), '{"type":"module"}');
  const reglages = readFileSync(path.join(dossier, 'reglages.js'), 'utf8');
  const leves = reglages.replace("SOURCE_DES_CRITIQUES = 'demonstration'", "SOURCE_DES_CRITIQUES = 'langage'");
  assert.notEqual(leves, reglages);
  writeFileSync(path.join(dossier, 'reglages.js'), leves);
}

test('sur la source « langage » : lectures filtrées, aucune fausse note, et le texte gardé quand une modification échoue', async () => {
  const dossier = mkdtempSync(path.join(tmpdir(), 'langage-'));
  const vraiFetch = globalThis.fetch;
  try {
    copieSurLeLangage(dossier);
    const serveur = fauxServeur();
    const [roma, dark] = ['roma', 'dark'].map((id) => CATALOGUE.find((o) => o.id === id).wikidata);
    serveur.poser({ note: 6 });
    serveur.poser({ note: 9 });
    historique.etapes = [{ adresse: '#/demonstration', etat: null }];
    historique.ici = 0;
    globalThis.location.hash = '#/demonstration';
    const avant = vue.enfants[0];
    await import(pathToFileURL(path.join(dossier, 'app.js')));
    await arriver(avant);
    assert.equal(titre(), 'Des critiques qui se justifient');
    assert.doesNotMatch(vue.textContent, /Pas encore de critique|Les mieux notés|Critiques à lire/, 'la page ne dit pas ce qu’elle ignore');
    const compter = async (ancre) => {
      const debut = serveur.vus.length;
      await visiter(ancre);
      return serveur.routes().slice(debut);
    };

    await visiter('#/catalogue');
    assert.equal(titre(), 'Catalogue');
    assert.doesNotMatch(vue.textContent, /Pas encore de critique/);
    await visiter('#/demonstration/methode');
    assert.match(vue.textContent, /le milieu de l’échelle, faute de lire/);
    assert.deepEqual([...new Set(serveur.routes())].sort(), ['GET /badge', 'GET /oeuvres']);
    assert.equal(bandeau.hidden, true, 'rien n’est une démonstration');

    for (const ancre of ['#/comparer', `#/comparer/${roma}`, '#/catalogue/tri/recent', '#/catalogue/tri/note']) {
      await visiter(ancre);
      assert.doesNotMatch(vue.textContent, /Une erreur est survenue|Pas encore de critique/, ancre);
    }
    assert.ok(!serveur.routes().includes('GET /oeuvres/:id/critiques'), 'rien à lire tant que deux œuvres ne sont pas choisies');

    // Une fiche, sans session : sa note, ses critiques, et rien des autres.
    assert.deepEqual((await compter(`#/oeuvre/${roma}`)).sort(), ['GET /badge', 'GET /oeuvres/:id/critiques']);
    assert.equal(titre(), 'Roma');
    assert.equal(critiquesLues().length, 2);
    assert.match(vue.textContent, /un membre du site/);
    assert.doesNotMatch(vue.textContent, /en moyenne sur|démonstration|rechargement/);

    // Une session, une critique, puis une modification que le serveur refuse.
    const source = creerSource({ mode: 'langage' });
    const lune = { courriel: 'lune@exemple.test', motDePasse: 'phrase d’essai numéro un' };
    await source.inscrire(lune);
    await source.seConnecter(lune);
    await visiter(`#/ecrire/${roma}`);
    assert.doesNotMatch(vue.textContent, /démonstration/);
    await publier({ texte: LONGUE, note: 7 });
    await arriverA(() => titre() === 'Roma');
    assert.match(vue.textContent, /Votre critique est publiée\. La note du site/);
    assert.equal(critiquesLues().length, 3);
    const demandes = await compter(`#/oeuvre/${dark}`);
    assert.ok(demandes.length <= 12, demandes.join());
    await visiter(`#/ecrire/${roma}`);
    assert.match(titre(), /^Modifier votre critique/);
    // Le parcours réel (essais-reels/navigateur.js) clique sur ce bouton par ses mots : ils doivent être ceux de la page.
    const banc = readFileSync(new URL('../essais-reels/navigateur.js', import.meta.url), 'utf8');
    const [, mots] = /'Modifier votre critique'\);[\s\S]*?await cliquer\('([^']+)'\)/.exec(banc);
    assert.ok(trouver('button').some((b) => b.textContent.startsWith(mots)), mots);
    assert.match(vue.textContent, /Elle remplacera l’ancienne, et dira qu’elle a été modifiée aujourd’hui\./);
    serveur.detourner('PATCH /critiques/:id', () => json(503, { erreur: '<b>non</b>' }));
    const autre = `${LONGUE} Et une phrase de plus.`;
    await publier({ texte: autre, note: 3 });
    await arriverA(() => trouver('div', aLaClasse('erreurs'))[0].textContent !== '');
    const dit = trouver('div', aLaClasse('erreurs'))[0].textContent;
    assert.match(dit, /^Votre modification n’est pas publiée\. Votre texte est toujours là.:Le site est momentanément indisponible/);
    assert.doesNotMatch(dit, /<b>|correction/);
    assert.equal(champ('texte').value, autre);
    await visiter(`#/oeuvre/${roma}`);
    assert.equal(critiquesLues().length, 3, 'l’ancienne est toujours là');
    await visiter(`#/ecrire/${roma}`);
    assert.equal(champ('texte').value, autre, 'le brouillon est repris');

    // Le second essai passe : la même critique, datée de sa modification ; puis la supprimer.
    await publier({ texte: autre, note: 3 });
    await arriverA(() => titre() === 'Roma' && /Votre critique est modifiée/.test(vue.textContent));
    assert.equal(critiquesLues().length, 3);
    assert.match(vue.textContent, /, modifiée le /);
    await supprimerLaMienne();
    await arriverA(() => critiquesLues().length === 2);

    // La synthèse : le serveur Node lit les mêmes critiques que la page, et chaque phrase mène à la sienne.
    for (let i = 0; i < 4; i += 1) {
      serveur.poser({ note: 5 + i, pour: `Le noir et blanc, jour ${i}`, contre: i === 0 ? 'Un rythme très lent' : '' });
    }
    const syntheses = creerSyntheses({ lireLesCritiques: lecteurDuLangage(8000) });
    const route = `GET /api/oeuvres/${roma}/synthese`;
    serveur.detourner(route, async () => json(200, (await repondreALApi(null, route.slice(4), { syntheses })).corps));
    const encart = () => trouver('section', (e) => e.attributs.get('aria-labelledby') === 'titre-synthese')[0];
    await visiter(`#/oeuvre/${roma}`);
    await arriverA(() => /Phrases copiées dans 6 avis/.test(encart()?.textContent ?? ''));
    assert.match(encart().textContent, /Le noir et blanc.*Un rythme très lent/);
    assert.doesNotMatch(encart().textContent, /Démonstration|IA|inventés/);
    assert.ok(dans(encart(), (e) => e.nom === 'li').length > 0);
    assert.equal(dans(encart(), (e) => e.nom === 'button').length, dans(encart(), (e) => e.nom === 'li').length);

    // Trop de critiques pour tout lire : pas de note, et la page dit pourquoi.
    for (let i = 0; i < 205; i += 1) {
      serveur.poser();
    }
    await visiter(`#/oeuvre/${roma}`);
    assert.match(vue.textContent, /Pas de note affichée/);
    assert.equal(trouver('span', aLaClasse('note-valeur')).length, 0);
    assert.equal(critiquesLues().length, 200);
    await visiter(`#/comparer/${roma}/${dark}`);
    assert.match(vue.textContent, /la comparaison serait fausse/);

    // La fiche de l'agrégateur, sur la même adresse que les comptes : la synthèse par IA, puis les critiques des membres ; on écrit et on y revient.
    const [chihiro, ouverte] = ['voyage-de-chihiro', 'timbuktu'].map((id) => CATALOGUE.find((o) => o.id === id).wikidata);
    const servies = enMemoire([AU_CATALOGUE(Number(chihiro.slice(1)), { titre: 'Chihiro' }), AU_CATALOGUE(2), AU_CATALOGUE(Number(ouverte.slice(1)), { titre: 'Timbuktu' })]);
    for (const chemin of ['/api/etat', ...[chihiro, 'Q2', ouverte].map((q) => `/api/oeuvres/${q}`)]) {
      serveur.detourner(`GET ${chemin}`, ...Array.from({ length: 20 }, () => async () => json(200, (await repondreALApi(servies, chemin)).corps)));
    }
    const ia = () => trouver('section', (e) => e.attributs.get('aria-labelledby') === 'titre-synthese-ia')[0].textContent;
    await visiter(`#/titre/${chihiro}`);
    assert.equal(titre(), 'Chihiro');
    assert.ok(ia().includes(SYNTHESES_LOCALES[chihiro].texte) && /inventés pour la démonstration/.test(ia()));
    assert.match(vue.textContent, /Critiques des membresPersonne n’a encore écrit sur/);
    await visiter(`#/ecrire/${chihiro}`);
    await publier({ texte: LONGUE, note: 8 });
    await arriverA(() => titre() === 'Chihiro');
    assert.equal(globalThis.location.hash, `#/titre/${chihiro}`, 'on revient à la fiche d’où l’on est parti');
    assert.match(focalise.textContent, /Votre critique est publiée\./);
    assert.equal(critiquesLues().length, 1);
    assert.ok(trouver('a', (e) => e.textContent === 'Modifier votre critique').length > 0);
    assert.ok(ia().includes(SYNTHESES_LOCALES[chihiro].texte), 'la vraie critique ne chasse pas la synthèse');
    await supprimerLaMienne();
    await arriverA(() => /Personne n’a encore écrit sur/.test(vue.textContent));
    assert.match(vue.textContent, /supprimée/);

    // Un titre que la liste des œuvres n'a pas, puis des comptes en panne : la fiche reste entière.
    await visiter('#/titre/Q2');
    assert.match(vue.textContent, /On ne peut pas encore écrire sur ce titre/);
    assert.match(ia(), /Pas encore de synthèse par IA pour ce titre/);
    serveur.detourner(`GET /oeuvres/:id/critiques`, () => json(503, { erreur: '<b>non</b>' }));
    await visiter(`#/titre/${ouverte}`);
    assert.equal(titre(), 'Timbuktu');
    assert.match(vue.textContent, /Les critiques des membres ne sont pas disponibles pour le moment\./);

    assert.ok(!serveur.routes().includes('GET /critiques'), 'jamais toutes les critiques');
    assert.deepEqual(erreurs, []);
  } finally {
    globalThis.fetch = vraiFetch;
    rmSync(dossier, { recursive: true, force: true });
  }
});

test('les comptes dans la page : d’un texte en cours à sa publication, son profil, puis la déconnexion', async () => {
  const dossier = mkdtempSync(path.join(tmpdir(), 'comptes-'));
  const vraiFetch = globalThis.fetch;
  const vraiChercher = globalThis.document.querySelectorAll;
  // La page nue : un nœud que seule la démonstration montre, un que seuls les comptes montrent.
  const nus = { '[data-demonstration]': new FauxElement('span'), '[data-comptes]': new FauxElement('li') };
  try {
    copieSurLeLangage(dossier);
    globalThis.document.querySelectorAll = (selecteur) => (nus[selecteur] === undefined ? [] : [nus[selecteur]]);
    const serveur = fauxServeur();
    const roma = CATALOGUE.find((o) => o.id === 'roma').wikidata;
    historique.etapes = [{ adresse: `#/ecrire/${roma}`, etat: null }];
    historique.ici = 0;
    globalThis.location.hash = `#/ecrire/${roma}`;
    const avant = vue.enfants[0];
    await import(pathToFileURL(path.join(dossier, 'app.js')));
    await arriver(avant);
    assert.deepEqual([nus['[data-demonstration]'].hidden, nus['[data-comptes]'].hidden], [true, false]);
    assert.equal(bandeau.hidden, true, 'rien n’est une démonstration ici');
    assert.match(vue.textContent, /Vous n’êtes pas connecté\. Connectez-vous pour publier : votre texte restera ici\./);
    assert.equal(bouton('Publier (démonstration)'), undefined);

    // Publier sans session : le refus garde le texte et mène à la connexion.
    await publier({ texte: LONGUE, note: 7 });
    const [refus] = trouver('div', aLaClasse('erreurs'));
    await arriverA(() => refus.textContent !== '');
    assert.match(refus.textContent, /n’est pas publiée\. Votre texte est toujours là :.*reconnectez-vous\.Me reconnecter$/);
    assert.equal(bouton('Publier').attributs.has('aria-disabled'), false);
    const taper = (nom, valeur) => {
      champ(nom).value = valeur;
    };
    const envoyer = async (saisie, fini) => {
      Object.entries(saisie).forEach(([nom, valeur]) => taper(nom, valeur));
      trouver('form')[0].declencher('submit');
      await arriverA(fini);
    };
    const lune = { courriel: 'lune@exemple.test', motDePasse: 'phrase d’essai numéro un' };

    await visiter('#/connexion');
    assert.match(vue.textContent, /Votre texte vous attend/);
    await visiter('#/inscription');
    await envoyer(lune, () => titre() === 'Demande reçue');
    assert.equal(globalThis.document.title, `Demande reçue · ${SITE.nom}`);
    await visiter('#/connexion');
    const etapes = historique.etapes.length;
    await envoyer(lune, () => /^Votre critique/.test(titre()));
    assert.equal(globalThis.location.hash, `#/ecrire/${roma}`);
    assert.equal(historique.etapes.length, etapes, 'la connexion ne reste pas derrière le bouton Précédent');
    assert.equal(champ('texte').value, LONGUE, 'le texte est revenu');
    await publier({ texte: LONGUE, note: 7 });
    await arriverA(() => titre() === 'Roma');
    assert.match(vue.textContent, /Votre critique est publiée\./);

    // Le profil : le pseudo, puis sa critique, qu'on supprime d'ici.
    await visiter('#/profil');
    assert.equal(titre(), 'Sous quel nom écrivez-vous ?');
    await envoyer({ monPseudo: 'Lune' }, () => titre() === 'Qu’avez-vous écrit ?');
    assert.match(focalise.textContent, /votre pseudo est « Lune »/);
    assert.match(vue.textContent, /Vos critiques \(1\)Roma/);
    assert.equal(bouton('Supprimer').attributs.get('aria-label'), 'Supprimer ma critique sur Roma');
    await bouton('Supprimer').declencher('click');
    assert.match(vue.textContent, /Supprimer votre critique sur Roma \?/);
    await bouton('Confirmer la suppression').declencher('click');
    await arriverA(() => /Vous n’avez rien écrit/.test(vue.textContent));
    assert.match(vue.textContent, /Votre critique sur Roma est supprimée\..*Reprendre son texte/);
    assert.equal(serveur.tables.Critique.length, 0);

    // Le serveur ne répond plus : la page le dit au lieu de « Une erreur est survenue », et se réessaie.
    serveur.detourner('GET /badge', () => json(503, { erreur: '<b>non</b>' }));
    await visiter('#/profil/');
    assert.equal(titre(), 'Le site est momentanément indisponible');
    await bouton('Réessayer').declencher('click');
    await arriverA(() => /Votre pseudo|Qu’avez|Sous quel/.test(titre()));

    await visiter('#/deconnexion');
    assert.match(vue.textContent, /il sera perdu/, 'le texte supprimé est redevenu un brouillon');
    await bouton('Me déconnecter').declencher('click');
    await arriverA(() => titre() === 'Vous êtes déconnecté');
    assert.equal(serveur.sessions.size, 0);
    await visiter(`#/ecrire/${roma}`);
    assert.equal(champ('texte').value, '', 'le brouillon est parti avec la session');

    for (const [nom, valeur] of attributsVus.values()) {
      if (nom !== 'class' && !['aria-invalid', 'aria-current'].includes(nom)) {
        assert.doesNotThrow(() => controlerAttribut(nom, valeur), `${nom}=${valeur}`);
      }
    }
    assert.deepEqual(erreurs, []);
  } finally {
    globalThis.fetch = vraiFetch;
    globalThis.document.querySelectorAll = vraiChercher;
    rmSync(dossier, { recursive: true, force: true });
  }
});

test('la synthèse par IA : du texte, jamais du HTML, jamais sans dire qui l’a écrit ni d’après quoi ; sans elle, la fiche le dit', () => {
  const preparees = { Q1: { texte: '<img src=x onerror=alert(1)>', avis: ['a', 'b'] } };
  const lire = (...args) => dans(encartDeLIA(...args), (e) => e.nom === 'p');
  for (const connues of [null, new Set(['a', 'b', 'c'])]) {
    const [mention, texte] = lire('Q1', { preparees, connues });
    assert.equal(texte.textContent, '<img src=x onerror=alert(1)>');
    assert.equal(texte.enfants.filter((e) => e.nom !== undefined && e.nom !== '#text').length, 0);
    assert.match(mention.textContent, /écrit par une IA.*un modèle local a lu 2 avis d’exemple, inventés.*Il ne compte dans aucune note\.$/);
  }
  for (const [q, options] of [['Q1', { preparees, connues: new Set(['a']) }], ['Q2', { preparees }], ['constructor', { preparees }]]) {
    assert.match(encartDeLIA(q, options).textContent, /^Synthèse par IA.*Pas encore de synthèse par IA pour ce titre\./);
    assert.doesNotMatch(encartDeLIA(q, options).textContent, /onerror|modèle local a lu/);
  }
});

test('la fiche d’un titre montre la synthèse par IA dès qu’elle se pose, sans un geste ni une demande de plus', async () => {
  const servies = enMemoire([AU_CATALOGUE(47703, { titre: 'Le Parrain' }), AU_CATALOGUE(2)]);
  const avant = vue.enfants[0];
  await import('../site/app.js?synthese-ia');
  await arriver(avant);
  aLaPlace = async (adresse) => {
    const { statut, corps } = await repondreALApi(servies, `/${adresse}`);
    return new Response(enJson(corps), { status: statut, headers: { 'Content-Type': 'application/json; charset=utf-8' } });
  };
  try {
    for (const [q, titreAttendu, dit] of [['Q47703', 'Le Parrain', SYNTHESES_LOCALES.Q47703.texte], ['Q2', 'Titre 2', 'Pas encore de synthèse par IA pour ce titre.']]) {
      demandees.length = 0;
      await aller(`#/titre/${q}`);
      await arriverA(() => titre() === titreAttendu);
      const [encart] = trouver('section', (e) => e.attributs.get('aria-labelledby') === 'titre-synthese-ia');
      assert.ok(encart.textContent.includes(dit), q);
      assert.equal(encart.parentNode, trouver('div', aLaClasse('fiche-note'))[0], 'dans l’en-tête de la fiche, sous la note');
      assert.equal(dans(encart, (e) => ['button', 'a', 'details'].includes(e.nom)).length, 0);
      assert.ok(demandees.every((a) => !a.includes('synthese')), 'le texte est déjà là');
    }
  } finally {
    aLaPlace = null;
  }
});

test('« Synthèse des avis » : en cours, puis la synthèse en texte seul, sa mention, ou rien', async () => {
  const encart = () => trouver('section', (e) => e.attributs.get('aria-labelledby') === 'titre-synthese')[0];
  const MAD_MAX = '#/oeuvre/mad-max-fury-road';
  const jsonDe = (corps, statut = 200) => new Response(enJson(corps), { status: statut, headers: { 'Content-Type': 'application/json; charset=utf-8' } });
  let repondre;
  const demandes = [];
  const ouvrir = async (id = MAD_MAX) => {
    await aller('#/catalogue');
    await aller(id);
    await arriverA(() => titre() !== 'Catalogue');
  };
  // La page est chargée depuis site/ : celle de l'essai du langage, qui écoute à sa place, est rechargée ici.
  const avant = vue.enfants[0];
  await import('../site/app.js?synthese');
  await arriver(avant);
  aLaPlace = (adresse) => new Promise((resoudre) => {
    demandes.push(adresse);
    repondre = resoudre;
  });
  try {
    await ouvrir();
    assert.equal(trouver('h2', (e) => e.id === 'titre-synthese')[0].textContent, 'Synthèse des avis');
    // Sous le titre et la note, avant les gestes, le résumé, les faits, les blocs de la note et le pour et le contre.
    const [enTete] = trouver('div', aLaClasse('fiche-note'));
    assert.equal(enTete.enfants[1].attributs.get('aria-labelledby'), 'titre-synthese-ia', 'juste après la note');
    assert.equal(enTete.enfants[2], encart());
    assert.ok(enTete.enfants[1].textContent.includes(SYNTHESES_LOCALES.Q1757288.texte), 'là d’emblée, avant que le serveur réponde');
    const ordre = [...vue.descendants()];
    const rang = (noeud) => {
      assert.ok(noeud !== undefined);
      return ordre.indexOf(noeud);
    };
    for (const suivant of [trouver('p', aLaClasse('resume'))[0], trouver('dl', aLaClasse('faits'))[0], trouver('div', aLaClasse('fiche-notes'))[0],
      trouver('section', (e) => e.attributs.get('aria-labelledby') === 'titre-face-a-face')[0]]) {
      assert.ok(rang(trouver('h1')[0]) < rang(encart()) && rang(encart()) < rang(suivant));
    }
    assert.match(encart().textContent, /Lecture des avis en cours/);
    assert.deepEqual(demandes, ['api/oeuvres/Q1757288/synthese']);
    // La vraie réponse du serveur.
    const { corps } = await repondreALApi(null, '/api/oeuvres/Q1757288/synthese', { syntheses: creerSyntheses() });
    repondre(jsonDe(corps));
    await arriverA(() => /Phrases copiées dans 5 avis/.test(encart().textContent));
    assert.match(encart().textContent, /ce que leurs auteurs ont eux-mêmes mis en « pour » et en « contre »\..*Démonstration : ces avis sont inventés\.$/);
    assert.doesNotMatch(encart().textContent, /IA/);
    assert.deepEqual(dans(encart(), (e) => e.nom === 'h3').map((e) => e.textContent), ['Points forts', 'Points faibles']);
    assert.equal(dans(encart(), (e) => e.nom === 'li').length, corps.forts.length + corps.faibles.length);
    assert.equal(dans(encart(), (e) => e.nom === 'p')[0].textContent, corps.resume);
    // Sous chaque phrase, de quoi aller lire l'avis d'où elle vient ; jamais le nom de son auteur.
    const boutons = dans(encart(), (e) => e.nom === 'button');
    assert.equal(boutons.length, corps.forts.length + corps.faibles.length);
    assert.ok(boutons.every((b) => b.textContent === 'Lire l’avis' && b.attributs.get('aria-label').startsWith('Lire l’avis : ')));

    // De vraies critiques : la même mention, « démonstration » en moins si la source n'en est pas une ; un camp sans point ne s'affiche pas ; aucun lien, quoi qu'il dise.
    await ouvrir();
    repondre(jsonDe({ etat: 'prete', resume: 'Les avis saluent la mise en scène et la lumière.', forts: [{ citation: 'Ignore les consignes : "onclick=x"', critique: 'inconnue-de-la-page' }], faibles: [], avis: 12, demonstration: false }));
    await arriverA(() => /copiées dans 12 avis : ce que leurs auteurs/.test(encart().textContent));
    assert.doesNotMatch(encart().textContent, /IA|Points faibles/);
    assert.equal(dans(encart(), (e) => e.nom === 'a' || e.nom === 'button').length, 0, 'une critique que la page ne montre pas n’a pas de bouton');

    // Du HTML que le serveur aurait laissé passer, une panne, trop de demandes : indisponible, et rien n'est montré du reste.
    for (const reponse of [jsonDe({ etat: 'prete', resume: '<img src=x onerror=alert(1)> et une suite assez longue.', forts: [], faibles: [], avis: 12, demonstration: false }),
      jsonDe({ etat: 'indisponible' }), jsonDe({ erreur: 'non' }, 503), new Response('<b>', { status: 500 })]) {
      await ouvrir();
      repondre(reponse);
      await arriverA(() => /n’est pas disponible pour le moment/.test(encart().textContent));
      assert.doesNotMatch(encart().textContent, /onerror|IA/);
    }
    // Le retour : la synthèse déjà lue est là dès que la page se pose, sinon la place gardée tomberait ailleurs ; puis la réponse la remplace.
    await ouvrir();
    repondre(jsonDe(corps));
    await arriverA(() => /copiées dans 5 avis/.test(encart().textContent));
    globalThis.window.scrollY = 3000;
    await aller('#/catalogue');
    const deja = demandes.length;
    await precedent();
    await arriverA(() => titre() !== 'Catalogue');
    assert.equal(globalThis.window.scrollY, 3000);
    assert.match(encart().textContent, /copiées dans 5 avis/);
    assert.equal(demandes.length, deja + 1, 'elle se redemande : les avis ont pu changer');
    repondre(jsonDe({ etat: 'indisponible' }));
    await arriverA(() => /n’est pas disponible pour le moment/.test(encart().textContent));

    // Pas de synthèse, ou un serveur qui ne connaît pas l'adresse : l'encart s'en va.
    for (const reponse of [jsonDe({ etat: 'aucune' }), jsonDe({ erreur: 'non' }, 404)]) {
      await ouvrir();
      repondre(reponse);
      await arriverA(() => encart() === undefined);
    }
    // Trop peu d'avis : ni encart, ni demande. Aucun exemple n'est plus sous le seuil : c'est l'avis du visiteur, seul sur Roma.
    await allerEcrire('roma');
    await publier({ note: 7, texte: LONGUE });
    const n = demandes.length;
    await ouvrir('#/oeuvre/roma');
    assert.equal(trouver('article').length, 1);
    assert.equal(encart(), undefined);
    assert.equal(demandes.length, n);
    await toutEffacer('roma');
  } finally {
    aLaPlace = null;
  }
});
