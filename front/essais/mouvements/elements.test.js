// La fenêtre et le thème, sans navigateur : l'action demandée a lieu une fois et une seule, quoi qu'il arrive à l'animation.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

import { REGLES } from '../../noyau/noyau.js';
import { creerControle } from '../../noyau/regles.js';
import { fermer, ouvrir } from '../../mouvements/fenetre.js';
import { REGLES_DES_ELEMENTS } from '../../mouvements/regles.js';
import { changerDeTheme } from '../../mouvements/theme.js';
import { creerFauxDom } from '../../outils/faux-dom.js';
import { installerUnFauxEcran } from '../../outils/faux-ecran.js';

const oui = { permis: () => true };

/** Une fenêtre qui sait s'ouvrir, et dont on tient l'animation de sortie dans la main : `finir()`, `annuler()`. */
async function avecUneFenetre(action, { sait = true } = {}) {
  const dom = creerFauxDom();
  const retirer = dom.installer();
  const ecran = installerUnFauxEcran();
  try {
    const fenetre = dom.document.createElement('dialog');
    dom.document.body.append(fenetre);
    const journal = [];
    const sorties = [];
    fenetre.addEventListener = (type, ecouteur) => {
      journal.push(`écoute ${type}`);
      fenetre.prevenir = ecouteur;
    };
    if (sait) {
      fenetre.open = false;
      fenetre.showModal = () => {
        fenetre.open = true;
        journal.push('ouverte');
      };
      fenetre.close = (reponse) => {
        fenetre.open = false;
        journal.push(`fermée ${reponse}`);
      };
      fenetre.getAnimations = () => {
        const animation = { effect: { target: fenetre } };
        animation.finished = new Promise((resoudre, rejeter) => {
          Object.assign(animation, { finir: resoudre, annuler: rejeter });
        });
        sorties.push(animation);
        // Quelque chose qui bouge dans la fenêtre, sans fin : ce n'est pas la fenêtre, on ne l'attend pas.
        return [animation, { effect: { target: {} }, finished: new Promise(() => {}) }];
      };
    }
    await action({ fenetre, journal, sorties, document: dom.document });
  } finally {
    ecran.retirer();
    retirer();
  }
}

test('fermer : la fenêtre sort d’abord, et n’est fermée qu’à la fin ; deux demandes font une seule sortie', () => avecUneFenetre(
  async ({ fenetre, journal, sorties }) => {
    ouvrir(fenetre, oui);
    ouvrir(fenetre, oui);
    const sortie = fermer(fenetre, { ...oui, reponse: 'Ranger' });
    assert.equal(fermer(fenetre, oui), sortie);
    assert.deepEqual([fenetre.hasAttribute('data-part'), fenetre.open, sorties.length], [true, true, 1]);
    sorties[0].finir();
    await sortie;
    assert.deepEqual([journal, fenetre.hasAttribute('data-part')], [['écoute cancel', 'ouverte', 'fermée Ranger'], false]);
    await fermer(fenetre, oui);
    assert.equal(journal.length, 3, 'fermer une fenêtre fermée ne fait rien');
  }));

test('fermer : une animation annulée ferme quand même', () => avecUneFenetre(async ({ fenetre, sorties }) => {
  ouvrir(fenetre, oui);
  const sortie = fermer(fenetre, oui);
  sorties[0].annuler(new Error('annulée'));
  await sortie;
  assert.equal(fenetre.open, false);
}));

test('fermer : une animation qui n’arrive jamais (page cachée en route) ferme quand même', () => avecUneFenetre(async ({ fenetre }) => {
  ouvrir(fenetre, oui);
  await fermer(fenetre, oui);
  assert.equal(fenetre.open, false);
}));

test('fermer : mouvement refusé, page cachée ou navigateur qui ne sait pas, c’est immédiat', async () => {
  await avecUneFenetre(({ fenetre, sorties }) => {
    ouvrir(fenetre);
    fermer(fenetre, { permis: () => false });
    assert.deepEqual([fenetre.open, sorties.length], [false, 0]);
  });
  await avecUneFenetre(({ fenetre, document, sorties }) => {
    ouvrir(fenetre, oui);
    Object.defineProperty(document, 'visibilityState', { value: 'hidden', configurable: true });
    fermer(fenetre, oui);
    assert.deepEqual([fenetre.open, sorties.length], [false, 0]);
  });
  await avecUneFenetre(({ fenetre }) => {
    ouvrir(fenetre, oui);
    assert.equal(fenetre.hasAttribute('open'), true, 'sans showModal, elle s’affiche quand même');
    fermer(fenetre, oui);
    assert.equal(fenetre.hasAttribute('open'), false);
  }, { sait: false });
});

test('rouvrir pendant la sortie : elle fait demi-tour et reste ouverte ; une seconde sortie est la bonne', () => avecUneFenetre(
  async ({ fenetre, sorties }) => {
    ouvrir(fenetre, oui);
    const premiere = fermer(fenetre, oui);
    ouvrir(fenetre, oui);
    sorties[0].finir();
    await premiere;
    assert.deepEqual([fenetre.open, fenetre.hasAttribute('data-part')], [true, false]);

    const deuxieme = fermer(fenetre, oui);
    ouvrir(fenetre, oui);
    const troisieme = fermer(fenetre, oui);
    sorties[1].finir();
    await deuxieme;
    assert.equal(fenetre.open, true, 'la sortie abandonnée ne ferme pas à la place de la nouvelle');
    sorties[2].finir();
    await troisieme;
    assert.equal(fenetre.open, false);
  }));

test('Échap passe par la même sortie ; le « cancel » d’un champ de fichier, non', () => avecUneFenetre(({ fenetre }) => {
  ouvrir(fenetre, oui);
  let retenus = 0;
  const preventDefault = () => {
    retenus += 1;
  };
  fenetre.prevenir({ target: {}, cancelable: true, preventDefault });
  fenetre.prevenir({ target: fenetre, cancelable: false, preventDefault });
  assert.deepEqual([retenus, fenetre.hasAttribute('data-part')], [0, false]);
  fenetre.prevenir({ target: fenetre, cancelable: true, preventDefault });
  assert.deepEqual([retenus, fenetre.hasAttribute('data-part')], [1, true]);
}));

test('changerDeTheme : la page montre ses nouvelles couleurs avant de leur rendre leur durée ; cachée, elle la rend tout de suite', async () => {
  const dom = creerFauxDom();
  const retirer = dom.installer();
  const images = [];
  globalThis.requestAnimationFrame = (action) => images.push(action);
  try {
    const racine = dom.document.documentElement;
    dom.document.visibilityState = 'visible';
    await changerDeTheme('clair');
    assert.deepEqual([images.length, racine.hasAttribute('data-bascule')], [1, true]);
    images[0]();
    assert.equal(racine.hasAttribute('data-bascule'), true, 'pas encore : l’image se dessine après cet appel');
    await new Promise((resoudre) => {
      setTimeout(resoudre, 0);
    });
    assert.equal(racine.hasAttribute('data-bascule'), false);

    dom.document.visibilityState = 'hidden';
    await changerDeTheme('sombre');
    assert.deepEqual([images.length, racine.hasAttribute('data-bascule')], [1, false], 'aucune image ne viendra');
  } finally {
    delete globalThis.requestAnimationFrame;
    retirer();
  }
});

test('changerDeTheme : les couleurs sont coupées pendant le geste, et seulement pendant', async () => {
  const dom = creerFauxDom();
  const retirer = dom.installer();
  try {
    const racine = dom.document.documentElement;
    const morceau = dom.document.createElement('div');
    const vus = [];
    morceau.getBoundingClientRect = () => vus.push([morceau.hasAttribute('data-bascule'), racine.hasAttribute('data-bascule'), morceau.getAttribute('data-theme')]);
    await changerDeTheme('clair', { cible: morceau });
    assert.deepEqual([vus, morceau.hasAttribute('data-bascule'), racine.hasAttribute('data-theme')], [[[true, false, 'clair']], false, false]);

    let filme = 0;
    await changerDeTheme('auto', { passer: async (changer) => {
      filme += 1;
      changer();
    } });
    assert.deepEqual([filme, racine.getAttribute('data-theme')], [1, 'auto']);

    assert.throws(() => changerDeTheme('dark'), RangeError);
    morceau.getBoundingClientRect = () => {
      throw new Error('faute');
    };
    assert.throws(() => changerDeTheme('sombre', { cible: morceau }), /faute/);
    assert.equal(morceau.hasAttribute('data-bascule'), false, 'une faute ne laisse pas les couleurs coupées');
  } finally {
    retirer();
  }
});

test('les attributs des éléments s’ajoutent à la liste blanche sans rien y ouvrir d’autre', () => {
  const controler = creerControle(REGLES_DES_ELEMENTS);
  for (const [nom, valeur] of [['popover', 'auto'], ['popovertarget', 'aide-1'], ['commandfor', 'f'], ['command', 'show-modal'], ['closedby', 'any'], ['href', '#/']]) {
    controler(nom, valeur);
  }
  for (const [nom, valeur] of [['command', '--a-nous'], ['popovertarget', 'a b'], ['popover', 'oui']]) {
    assert.throws(() => controler(nom, valeur), RangeError);
  }
  assert.throws(() => controler('onclick'), TypeError);
  assert.deepEqual(Object.keys(REGLES).filter((nom) => REGLES_DES_ELEMENTS[nom] !== REGLES[nom]), []);
});

test('elements.css : ce qu’on touche fait 44 points, et un état caché a toujours un repli', () => {
  const texte = readFileSync(new URL('../../mouvements/elements.css', import.meta.url), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
  const regle = (selecteur) => texte.slice(texte.indexOf(`${selecteur} {`)).split('}')[0];
  for (const selecteur of ['  .bouton', '.champ > :is(input, select, textarea)', '  .reglage', '.panneau > summary']) {
    assert.match(regle(selecteur), /min-block-size: var\(--cible\)/, selecteur);
  }
  // Sans « popover », la bulle est dans la page : elle ne doit pas y être transparente.
  assert.doesNotMatch(regle('  .bulle'), /opacity/);
  assert.match(texte, /@supports selector\(:popover-open\) \{\s*\.bulle \{\s*opacity/);
});
