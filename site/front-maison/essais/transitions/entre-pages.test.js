// D'une page à l'autre : ce que le script nomme, dans quel sens il dit d'aller, et ce qu'il laisse derrière lui. Le vrai passage, avec un
// vrai changement de page, est essayé par outils/essayer-au-navigateur.js (essais/navigateur/deux-pages.js).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

import { creerFauxDom } from '../../outils/faux-dom.js';

const lire = (nom) => readFileSync(new URL(`../../transitions/${nom}`, import.meta.url), 'utf8');
const SCRIPT = lire('entre-pages.js');
const LISTE = 'https://site.test/liste.html';
const DUNES = 'https://site.test/dunes.html';
const NOM = 'view-transition-name';

/** Une page avec, au choix, des liens vers d'autres pages et des objets à elle. `objets` : [mot, adresse du lien ou null]. */
function ouvrirUnePage(objets, { adresse = LISTE, calme = false, memoire = new Map(), activation = null } = {}) {
  const { document } = creerFauxDom({ styles: true });
  const elements = objets.map(([mot, vers]) => {
    const objet = document.createElement('span');
    objet.setAttribute('data-voyage', mot);
    const parent = document.createElement(vers === null ? 'div' : 'a');
    if (vers !== null) {
      parent.setAttribute('href', vers);
      parent.href = vers;
    }
    parent.append(objet);
    document.body.append(parent);
    return objet;
  });
  const annonces = {};
  const window = {
    addEventListener: (nom, action) => {
      annonces[nom] = action;
    },
    matchMedia: () => ({ matches: calme }),
    navigation: { activation },
  };
  const sessionStorage = memoire && {
    getItem: (cle) => memoire.get(cle) ?? null, setItem: (cle, mot) => memoire.set(cle, mot), removeItem: (cle) => memoire.delete(cle),
  };
  new Function('document', 'window', 'location', 'sessionStorage', SCRIPT)(document, window, { href: adresse }, sessionStorage);
  const racine = document.documentElement;
  return { racine, annonces, noms: () => elements.map((e) => e.style.getPropertyValue(NOM)), sens: () => racine.getAttribute('data-sens') };
}

function creerUnPassage() {
  const passage = { saute: false, ready: Promise.resolve(), skipTransition: () => {
    passage.saute = true;
  } };
  passage.finished = new Promise((resoudre) => {
    passage.finir = resoudre;
  });
  return passage;
}
const trajet = (navigationType, de, vers) => ({ navigationType, from: { url: null, index: de }, entry: { url: DUNES, index: vers } });

test('en partant, le lien vers l’autre page donne ses objets ; les autres liens et le reste de la page gardent les leurs', () => {
  const page = ouvrirUnePage([['paysage', 'https://site.test/baie.html'], ['paysage', `${DUNES}#avis`], ['nom', `${DUNES}#avis`], ['paysage', null]]);
  page.annonces.pageswap({ viewTransition: creerUnPassage(), activation: trajet('push', 0, 1) });
  assert.deepEqual(page.noms(), ['', 'paysage', 'nom', '']);
});

test('en arrivant sans y trouver de choix, on avance ; si le choix est là, on revient ; et tout est rendu à la fin', async () => {
  const memoire = new Map();
  ouvrirUnePage([], { adresse: `${LISTE}#bas`, memoire }).annonces.pageswap({ viewTransition: creerUnPassage(), activation: trajet('push', 0, 1) });
  const arrivee = ouvrirUnePage([['paysage', null], ['paysage', 'https://site.test/voisin.html']], { adresse: DUNES, memoire, activation: trajet('push', 0, 1) });
  const passage = creerUnPassage();
  arrivee.annonces.pagereveal({ viewTransition: passage });
  assert.deepEqual([arrivee.noms(), arrivee.sens(), memoire.size], [['paysage', ''], 'avancer', 0]);
  passage.finir();
  await passage.finished;
  assert.deepEqual([arrivee.noms(), arrivee.sens()], [['', ''], null]);

  arrivee.annonces.pageswap({ viewTransition: creerUnPassage(), activation: trajet('push', 1, 2) });
  const retour = ouvrirUnePage([['paysage', DUNES]], { memoire, activation: trajet('push', 1, 2) });
  retour.annonces.pagereveal({ viewTransition: creerUnPassage() });
  assert.deepEqual([retour.noms(), retour.sens()], [['paysage'], 'revenir']);
});

test('« Précédent » et « Suivant » : le rang dit le sens ; une page rechargée n’en a pas', () => {
  for (const [activation, sens] of [[trajet('traverse', 3, 2), 'revenir'], [trajet('traverse', 2, 3), 'avancer'], [trajet('reload', 2, 2), null], [null, null]]) {
    const page = ouvrirUnePage([], { activation });
    page.annonces.pagereveal({ viewTransition: creerUnPassage() });
    assert.equal(page.sens(), sens);
  }
});

test('un mot que CSS lirait autrement est laissé, un mot répété ne compte qu’une fois', () => {
  const page = ouvrirUnePage([['root', null], ['auto', null], ['a;b', null], ['Titre', null], ['nom', null], ['nom', null]]);
  page.annonces.pagereveal({ viewTransition: creerUnPassage() });
  assert.deepEqual(page.noms(), ['', '', '', '', 'nom', '']);
});

test('moins de mouvement : le choix de la page passe devant celui du système', () => {
  for (const [calme, choix, saute] of [[true, null, true], [true, 'oui', false], [false, 'non', true], [false, null, false]]) {
    const page = ouvrirUnePage([['nom', null]], { calme });
    if (choix !== null) {
      page.racine.setAttribute('data-mouvement', choix);
    }
    const passage = creerUnPassage();
    page.annonces.pagereveal({ viewTransition: passage });
    assert.deepEqual([passage.saute, page.noms()], [saute, [saute ? '' : 'nom']], `${calme} ${choix}`);
  }
});

test('sans passage, sans mémoire, ou page gardée par le navigateur : rien ne reste de la fois d’avant', () => {
  const page = ouvrirUnePage([['nom', null]], { memoire: null });
  page.annonces.pageswap({ viewTransition: creerUnPassage(), activation: null });
  assert.deepEqual(page.noms(), ['nom']);
  page.annonces.pagereveal({ viewTransition: null });
  assert.deepEqual([page.noms(), page.sens()], [[''], null]);
});

test('la feuille ne fait que demander le passage, pour qu’un site puisse la prendre seule', () => {
  assert.equal(lire('entre-pages.css').replace(/\/\*[\s\S]*?\*\//g, '').replace(/\s+/g, ' ').trim(), '@view-transition { navigation: auto; }');
});
