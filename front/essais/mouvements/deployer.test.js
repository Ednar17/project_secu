// Déplier et replier : la fenêtre s'ouvre et se ferme une fois, la carte retrouve toujours sa place, quoi qu'il arrive au mouvement.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { deployer, replier } from '../../mouvements/deployer.js';
import { creerFauxDom } from '../../outils/faux-dom.js';
import { installerUnFauxEcran } from '../../outils/faux-ecran.js';
import { installerDesPlaces } from '../../outils/faux-passage.js';

async function visiter(action) {
  const dom = creerFauxDom({ styles: true });
  const retirer = dom.installer();
  const ecran = installerUnFauxEcran();
  document.visibilityState = 'visible';
  const { animations, placer } = installerDesPlaces(dom.Element, window);
  const [carte, autre, fenetre] = ['button', 'button', 'dialog'].map((nom) => document.body.appendChild(document.createElement(nom)));
  const journal = [];
  Object.assign(fenetre, {
    open: false,
    returnValue: '',
    getAnimations: () => [],
    showModal() {
      fenetre.open = true;
      journal.push('ouverte');
    },
    close(reponse) {
      if (fenetre.open) {
        fenetre.open = false;
        journal.push(`fermée ${reponse} ${carte.hasAttribute('data-depliee') ? 'sans la carte' : 'carte rendue'}`);
        // Comme le navigateur : un peu plus tard.
        queueMicrotask(() => fenetre.dispatchEvent(new Event('close')));
      }
    },
  });
  // La carte : 200 sur 150, en haut à gauche ; la fenêtre : 400 sur 500, au milieu.
  placer(carte, 100, 50, 200, 150);
  placer(autre, 400, 50, 200, 150);
  placer(fenetre, 300, 200, 400, 500);
  try {
    await action({ carte, autre, fenetre, animations, ecran, journal, placer, Element: dom.Element });
  } finally {
    ecran.retirer();
    retirer();
  }
}
const souffler = () => new Promise((resoudre) => {
  setTimeout(resoudre, 5);
});
const etat = (carte, fenetre) => [fenetre.open, carte.hasAttribute('data-depliee'), fenetre.hasAttribute('data-deployee'), fenetre.hasAttribute('data-part')];
/** @param {Element} fenetre l'écoute posée par deployer(), et non celle de fenetre.js : le vrai ordre est essayé au navigateur */
const demanderLaSortie = (fenetre) => {
  const evenement = { target: fenetre, cancelable: true, refuse: 0, preventDefault() {
    evenement.refuse += 1;
  }, stopImmediatePropagation() {
    evenement.refuse += 1;
  } };
  fenetre.ecouteurs.get('cancel').at(-1)(evenement);
  return evenement.refuse;
};

test('deployer : ouverte pour de bon, vue à la place exacte de la carte, à une seule échelle', () => visiter(async ({ carte, fenetre, animations }) => {
  deployer(carte, fenetre);
  assert.deepEqual(etat(carte, fenetre), [true, true, true, false]);
  const [{ element, images: [depart, arrivee] }] = animations;
  assert.equal(element, fenetre);
  // Réduite de moitié autour de son centre (500, 450), elle irait de 400 à 600 et de 325 à 575 ; la carte va de 100 à 300, et part de 50.
  assert.deepEqual([depart.translate, depart.scale], ['-300px -275px', '0.5']);
  // 150 points de carte font 300 points de fenêtre : on en cache 200.
  assert.equal(depart.clipPath, 'inset(0px 0px 200px 0px round 0px)');
  assert.deepEqual([arrivee.translate, arrivee.scale], ['0px 0px', '1']);
}));

test('replier : elle retourne à la carte, là où la carte est maintenant ; la carte revient avant la fermeture', () => visiter(async ({ carte, fenetre, animations, journal, placer }) => {
  deployer(carte, fenetre);
  placer(carte, 100, 0, 200, 150);
  const sortie = replier(fenetre, { duree: 5, reponse: 'lu' });
  assert.equal(replier(fenetre), sortie, 'demandé deux fois, le même geste');
  assert.deepEqual(etat(carte, fenetre), [true, true, true, true], 'encore ouverte pendant le trajet');
  assert.equal(animations[0].annulee, true);
  assert.equal(animations[1].images[1].translate, '-300px -325px');
  await sortie;
  assert.deepEqual(journal, ['ouverte', 'fermée lu carte rendue']);
  assert.deepEqual(etat(carte, fenetre), [false, false, false, false]);
  assert.equal(animations[1].annulee, true);
  await replier(fenetre);
  assert.equal(journal.length, 2, 'déjà fermée');
}));

test('replier en plein dépliage : elle repart de là où on la voit', () => visiter(async ({ carte, fenetre, animations }) => {
  deployer(carte, fenetre);
  animations[0].playState = 'running';
  const ici = { translate: '-120px -80px', scale: '0.8', clipPath: 'inset(0px 0px 40px 0px round 3px)' };
  globalThis.getComputedStyle = () => ({ ...ici, getPropertyValue: () => '12px' });
  const sortie = replier(fenetre, { duree: 5 });
  assert.deepEqual(animations[1].images[0], ici);
  assert.match(animations[1].images[1].clipPath, /round 24px/, 'le rayon de la carte, à l’échelle de la fenêtre');
  await sortie;
}));

test('Échap la replie, et ne laisse pas fenetre.js la fermer', () => visiter(async ({ carte, fenetre, animations }) => {
  deployer(carte, fenetre);
  assert.equal(demanderLaSortie(fenetre), 2);
  assert.equal(animations.length, 2);
  await replier(fenetre);
  assert.equal(fenetre.open, false);
}));

test('fermée autrement, même en plein repli : la carte revient, et la promesse est tenue', () => visiter(async ({ carte, fenetre, journal }) => {
  deployer(carte, fenetre);
  fenetre.close('formulaire');
  await souffler();
  assert.deepEqual(etat(carte, fenetre), [false, false, false, false]);
  deployer(carte, fenetre);
  const sortie = replier(fenetre, { duree: 60000 });
  fenetre.close('site');
  await sortie;
  assert.deepEqual(etat(carte, fenetre), [false, false, false, false]);
  assert.equal(journal.length, 4);
}));

test('fermée sans prévenir, le focus resté dedans revient à la carte', () => visiter(async ({ carte, fenetre }) => {
  carte.focus();
  deployer(carte, fenetre);
  const bouton = fenetre.appendChild(document.createElement('button'));
  bouton.focus();
  fenetre.close();
  await souffler();
  assert.equal(document.activeElement, carte);
}));

test('une autre carte prend la fenêtre : la première retrouve sa place', () => visiter(async ({ carte, autre, fenetre }) => {
  deployer(carte, fenetre);
  deployer(autre, fenetre);
  await souffler();
  assert.deepEqual([fenetre.open, carte.hasAttribute('data-depliee'), autre.hasAttribute('data-depliee')], [true, false, true]);
}));

test('sans mouvement possible, c’est une fenêtre ordinaire, ouverte et fermée tout de suite', async () => {
  for (const cas of ['refus', 'cachée', 'ancien', 'système', 'robinet', 'hors de l’écran']) {
    await visiter(async ({ carte, fenetre, animations, ecran, journal, placer, Element }) => {
      if (cas === 'cachée') {
        document.visibilityState = 'hidden';
      } else if (cas === 'ancien') {
        delete Element.prototype.animate;
      } else if (cas === 'système') {
        ecran.repondre('(prefers-reduced-motion: reduce)', true);
      } else if (cas === 'robinet') {
        document.documentElement.setAttribute('data-mouvement', 'non');
      } else if (cas === 'hors de l’écran') {
        placer(carte, 100, 2000, 200, 150);
      }
      const reglages = cas === 'refus' ? { permis: () => false } : {};
      deployer(carte, fenetre, reglages);
      assert.deepEqual([fenetre.open, fenetre.hasAttribute('data-deployee')], [true, false], cas);
      await replier(fenetre, reglages);
      await souffler();
      assert.deepEqual([...etat(carte, fenetre), animations.length, journal.length], [false, false, false, false, 0, 2], cas);
    });
  }
});
