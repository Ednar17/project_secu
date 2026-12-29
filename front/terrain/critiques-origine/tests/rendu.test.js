// La page dans un faux DOM minimal : toutes ses vues s'affichent sans erreur, et chaque attribut posé passe la
// liste blanche (site/attributs.js). Ce faux DOM n'imite que ce dont app.js se sert ; il ne remplace pas un
// navigateur (mise en page, politique de sécurité, focus réel ne sont pas essayés ici).
import { before, test } from 'node:test';
import assert from 'node:assert/strict';

import { CATALOGUE } from '../site/catalogue.js';
import { controlerAttribut, lienPermis } from '../site/attributs.js';
import { CRITERES } from '../site/notes.js';

class FauxNoeud {}

class FauxTexte extends FauxNoeud {
  constructor(texte) {
    super();
    this.texte = texte;
  }
}

class FauxElement extends FauxNoeud {
  constructor(nom) {
    super();
    this.nom = nom;
    this.attributs = new Map();
    this.enfants = [];
    this.ecouteurs = new Map();
    // Pas de propriété style : un style posé par script lèverait une erreur ici (la page n'en pose aucun). Les
    // classes ajoutées ou retirées après coup sont gardées à part (classes), pour les essais qui les regardent.
    this.classes = new Set();
    this.classList = {
      add: (nom) => this.classes.add(nom),
      remove: (nom) => this.classes.delete(nom),
      toggle: (nom, force = !this.classes.has(nom)) => (force ? this.classes.add(nom) : this.classes.delete(nom)),
    };
    this.dataset = {};
    this.valeurSaisie = null;
    this.checked = false;
  }

  // Comme dans un navigateur : la valeur d'un champ est celle de son attribut tant qu'on ne l'a pas changée.
  get value() {
    return this.valeurSaisie ?? this.attributs.get('value') ?? '';
  }

  set value(valeur) {
    this.valeurSaisie = String(valeur);
  }

  get textContent() {
    return this.enfants.map((e) => (e instanceof FauxTexte ? e.texte : e.textContent)).join('');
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
    this.enfants.push(...noeuds);
  }

  replaceChildren(...noeuds) {
    this.enfants = [...noeuds];
  }

  focus() {}

  scrollIntoView() {}

  scrollBy() {}

  * descendants() {
    for (const e of this.enfants) {
      if (e instanceof FauxElement) {
        yield e;
        yield* e.descendants();
      }
    }
  }

  querySelector(nom) {
    for (const e of this.descendants()) {
      if (e.nom === nom) {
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

const vue = new FauxElement('main');
const boutonTheme = new FauxElement('button');
const erreurs = [];
let auChangementDAncre = null;
const attributsVus = new Map();

/** Garde chaque attribut posé, pour vérifier ensuite qu'il passait la liste blanche. */
const poser = FauxElement.prototype.setAttribute;
FauxElement.prototype.setAttribute = function garder(nom, valeur) {
  attributsVus.set(`${nom}=${valeur}`, [nom, String(valeur)]);
  poser.call(this, nom, valeur);
};

async function aller(ancre) {
  globalThis.location.hash = ancre;
  auChangementDAncre();
  await new Promise((resoudre) => setImmediate(resoudre));
}

function titre() {
  return vue.querySelector('h1')?.textContent ?? '';
}

function trouver(nom, condition = () => true) {
  return [...vue.descendants()].filter((e) => e.nom === nom && condition(e));
}

before(async () => {
  globalThis.Node = FauxNoeud;
  globalThis.location = { hash: '' };
  globalThis.window = {
    scrollY: 0,
    scrollTo: () => {},
    addEventListener: (type, fonction) => {
      if (type === 'hashchange') {
        auChangementDAncre = fonction;
      }
    },
  };
  globalThis.document = {
    title: '',
    documentElement: new FauxElement('html'),
    getElementById: (id) => ({ vue, 'bouton-theme': boutonTheme })[id] ?? new FauxElement('div'),
    querySelector: () => new FauxElement('a'),
    querySelectorAll: () => [],
    createElement: (nom) => new FauxElement(nom),
    createTextNode: (texte) => new FauxTexte(texte),
  };
  // app.js écrit dans console.error quand une vue échoue (puis affiche « Une erreur est survenue ») : chaque erreur
  // est gardée pour que l'essai la voie.
  console.error = (...args) => {
    erreurs.push(args.map(String).join(' '));
  };
  await import('../site/app.js');
  await new Promise((resoudre) => setImmediate(resoudre));
});

test('l’accueil, le catalogue, la méthode et une adresse inconnue s’affichent', async () => {
  assert.equal(titre(), 'Des critiques qui se justifient');
  await aller('#/catalogue');
  assert.equal(titre(), 'Catalogue');
  await aller('#/methode');
  assert.equal(titre(), 'Comment les notes sont calculées');
  await aller('#/nulle-part');
  assert.equal(titre(), 'Page introuvable');
  assert.deepEqual(erreurs, []);
});

test('chaque fiche du catalogue s’affiche', async () => {
  for (const oeuvre of CATALOGUE) {
    await aller(`#/oeuvre/${encodeURIComponent(oeuvre.id)}`);
    assert.equal(titre(), oeuvre.titre, oeuvre.id);
  }
  assert.deepEqual(erreurs, []);
});

test('écrire, se voir refuser, puis supprimer sa critique', async () => {
  await aller('#/oeuvre/roma');
  const [formulaire] = trouver('form', (e) => e.ecouteurs.has('submit') && e.querySelector('textarea'));
  // Un texte « zalgo » : refusé, les fautes s'affichent dans la page.
  formulaire.querySelector('textarea').value = `a${'\u0301'.repeat(4000)}`;
  trouver('input', (e) => e.attributs.get('type') === 'radio')[6].checked = true;
  await formulaire.declencher('submit');
  const alerte = trouver('div', (e) => e.attributs.get('role') === 'alert')[0];
  assert.match(alerte.textContent, /signes combinés/);
  // Un texte correct : publié, la fiche montre alors les boutons de sa critique.
  formulaire.querySelector('textarea').value = 'Une critique écrite pendant l’essai du rendu, assez longue pour '
    + 'compter dans la moyenne, avec des émojis 👍🏽 et une phrase en arabe : فيلم رائع. '.repeat(3);
  await formulaire.declencher('submit');
  await new Promise((resoudre) => setImmediate(resoudre));
  const supprimer = trouver('button', (e) => e.textContent === 'Supprimer')[0];
  assert.ok(supprimer, 'bouton Supprimer de sa critique');
  await supprimer.declencher('click');
  const confirmer = trouver('button', (e) => e.textContent === 'Confirmer la suppression')[0];
  await confirmer.declencher('click');
  await new Promise((resoudre) => setImmediate(resoudre));
  assert.equal(trouver('button', (e) => e.textContent === 'Supprimer').length, 0);
  assert.deepEqual(erreurs, []);
});

test('la une : l’œuvre la mieux notée à l’affiche, et des rangées que deux boutons font défiler', async () => {
  await aller('#/');
  const classe = (e) => e.attributs.get('class') ?? '';
  // L'œuvre à l'affiche : un titre de section qui mène à sa fiche, et la note du site.
  const [section] = trouver('section', (e) => classe(e) === 'a-l-affiche');
  assert.ok(section, 'la section de l’œuvre à l’affiche');
  const lien = [...section.descendants()].find((e) => e.nom === 'a');
  assert.match(lien.attributs.get('href'), /^#\/oeuvre\//);
  assert.equal(section.querySelector('h2').textContent, lien.textContent);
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

test('la méthode en pellicule : six règles de leur ton, l’exemple, les paliers de fiabilité, les critères', async () => {
  await aller('#/methode');
  const classe = (e) => e.attributs.get('class') ?? '';
  const etapes = trouver('section', (e) => /\betape\b/.test(classe(e)));
  assert.equal(etapes.length, 6);
  for (const etape of etapes) {
    assert.match(classe(etape), /^bloc etape ton-[a-z]+$/);
  }
  assert.equal(trouver('p', (e) => classe(e) === 'formule').length, 1);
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
  // L'adresse inconnue : le viseur est un décor, le titre et le lien de retour restent.
  await aller('#/nulle-part');
  const [viseur] = trouver('div', (e) => classe(e) === 'viseur');
  assert.equal(viseur.attributs.get('aria-hidden'), 'true');
  assert.equal(titre(), 'Page introuvable');
  assert.equal(trouver('a', (e) => e.attributs.get('href') === '#/').length, 1);
  assert.deepEqual(erreurs, []);
});

test('le catalogue : les pastilles filtrent, et la salle vide rend tout le catalogue d’un clic', async () => {
  await aller('#/catalogue');
  const cartes = () => trouver('ul', (e) => e.attributs.get('class') === 'grille')[0]?.enfants.length ?? 0;
  const statut = () => trouver('p', (e) => e.attributs.get('role') === 'status')[0].textContent;
  assert.equal(cartes(), CATALOGUE.length);
  assert.match(statut(), new RegExp(`^${CATALOGUE.length} œuvres, les mieux notées d’abord$`));
  // Le type « Séries », choisi en pastille (un bouton radio) : seules les séries restent.
  const radios = (nom) => trouver('input', (e) => e.attributs.get('type') === 'radio' && e.attributs.get('name') === nom);
  const choisir = async (nom, valeur) => {
    for (const r of radios(nom)) {
      r.checked = r.value === valeur;
    }
    await radios(nom).find((r) => r.checked).declencher('change');
  };
  assert.deepEqual(radios('type').map((r) => r.value), ['', 'film', 'serie']);
  await choisir('type', 'serie');
  assert.equal(cartes(), CATALOGUE.filter((o) => o.type === 'serie').length);
  // Un genre, de son ton : chaque pastille de genre porte la classe de son ton.
  const etiquettes = trouver('label', (e) => /\bton-[a-z]+\b/.test(e.attributs.get('class') ?? ''));
  assert.ok(etiquettes.length >= 10);
  await choisir('type', '');
  await choisir('tri', 'titre');
  assert.match(statut(), /par ordre alphabétique$/);
  // Une recherche sans réponse : la salle vide, et son bouton remet tout.
  const recherche = trouver('input', (e) => e.attributs.get('type') === 'search')[0];
  recherche.value = 'zzzz';
  await recherche.declencher('input');
  assert.equal(cartes(), 0);
  assert.equal(statut(), 'Aucune œuvre ne correspond à ces filtres.');
  const [toutReafficher] = trouver('button', (e) => e.textContent === 'Tout réafficher');
  assert.ok(toutReafficher, 'le bouton de la salle vide');
  await toutReafficher.declencher('click');
  assert.equal(cartes(), CATALOGUE.length);
  assert.equal(recherche.value, '');
  assert.equal(radios('tri').find((r) => r.checked).value, 'note');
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
  await aller('#/');
  assert.equal(trouver('button', (e) => e.attributs.has('aria-expanded')).length, 0);
  assert.deepEqual(erreurs, []);
});

test('une page arrive en fondu une fois : la classe part à la fin de son animation, et une mise à jour ne la remet pas',
  async () => {
    await aller('#/oeuvre/roma');
    const racine = vue.enfants[0];
    assert.ok(racine.classes.has('entree'));
    // La fin de l'animation d'un enfant (une carte, l'anneau) ne compte pas ; celle de la page, si.
    await racine.declencher('animationend', { target: racine.enfants[0] });
    assert.ok(racine.classes.has('entree'));
    await racine.declencher('animationend', { target: racine });
    assert.ok(!racine.classes.has('entree'));
    // Une critique publiée : la fiche est reconstruite à sa place, sans rejouer l'arrivée.
    const [formulaire] = trouver('form', (e) => e.ecouteurs.has('submit') && e.querySelector('textarea'));
    formulaire.querySelector('textarea').value = 'Une critique écrite pour l’essai de l’arrivée en fondu, assez longue '
      + 'pour compter dans la moyenne du site et pour être publiée sans faute. '.repeat(2);
    trouver('input', (e) => e.attributs.get('type') === 'radio')[7].checked = true;
    await formulaire.declencher('submit');
    await new Promise((resoudre) => setImmediate(resoudre));
    assert.notEqual(vue.enfants[0], racine);
    assert.ok(!vue.enfants[0].classes.has('entree'));
    const [supprimer] = trouver('button', (e) => e.textContent === 'Supprimer');
    await supprimer.declencher('click');
    await trouver('button', (e) => e.textContent === 'Confirmer la suppression')[0].declencher('click');
    await new Promise((resoudre) => setImmediate(resoudre));
    assert.deepEqual(erreurs, []);
  });

test('le thème : la salle par défaut, puis le papier, puis celui du système, puis la salle', async () => {
  const html = globalThis.document.documentElement;
  assert.equal(html.dataset.theme, 'sombre');
  assert.equal(boutonTheme.textContent, 'Thème : sombre');
  assert.equal(boutonTheme.attributs.get('aria-label'), 'Thème : sombre. Changer de thème');
  await boutonTheme.declencher('click');
  assert.equal(html.dataset.theme, 'clair');
  assert.equal(boutonTheme.textContent, 'Thème : clair');
  await boutonTheme.declencher('click');
  assert.equal(html.dataset.theme, undefined);
  assert.equal(boutonTheme.textContent, 'Thème : auto');
  assert.match(boutonTheme.attributs.get('aria-label'), /^Thème : automatique, celui du système\./);
  await boutonTheme.declencher('click');
  assert.equal(html.dataset.theme, 'sombre');
});

test('chaque attribut posé passait la liste blanche, et chaque lien est permis', () => {
  assert.ok(attributsVus.size > 50, `${attributsVus.size} attributs différents posés`);
  const directs = new Set(['aria-invalid', 'aria-current']);
  for (const [nom, valeur] of attributsVus.values()) {
    if (directs.has(nom)) {
      continue;
    }
    assert.doesNotThrow(() => controlerAttribut(nom, valeur), `${nom}=${valeur}`);
    if (nom === 'href') {
      assert.ok(lienPermis(valeur), valeur);
    }
  }
  // Au moins une route et une notice Wikidata ont été posées.
  const liens = [...attributsVus.values()].filter(([nom]) => nom === 'href').map(([, v]) => v);
  assert.ok(liens.some((v) => v.startsWith('#/oeuvre/')));
  assert.ok(liens.some((v) => v.startsWith('https://www.wikidata.org/wiki/Q')));
});
