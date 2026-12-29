// L'élan et la pastille : renvoyée en plein trajet, la chose repart d'où on la voit, à la vitesse qu'elle avait, et arrive toujours.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { ressort } from '../../graphique/mouvement.js';
import { suivreLeChoix } from '../../mouvements/choix.js';
import { creerElan } from '../../mouvements/elan.js';
import { RESSORTS } from '../../mouvements/ressort.js';
import { creerFauxDom } from '../../outils/faux-dom.js';
import { installerUnFauxEcran } from '../../outils/faux-ecran.js';

/** Une page neuve, où `animate` note ce qu'on lui demande ; l'essai avance l'heure des animations lui-même. */
function visiter(action) {
  const dom = creerFauxDom({ styles: true });
  const retirer = dom.installer();
  const ecran = installerUnFauxEcran();
  document.visibilityState = 'visible';
  const animations = [];
  dom.Element.prototype.animate = function animer(images, { duration }) {
    const animation = { element: this, images, duree: duration, currentTime: 0, playState: 'running', cancel() {
      animation.playState = 'idle';
    } };
    animations.push(animation);
    return animation;
  };
  const chose = document.createElement('div');
  document.body.append(chose);
  try {
    action({ chose, animations, ecran, Element: dom.Element });
  } finally {
    ecran.retirer();
    retirer();
  }
}
const x = (image) => Number.parseFloat(image.translate);
const pose = (chose) => chose.style.getPropertyValue('translate');

test('elan : posé d’abord, puis envoyé ; le trajet part d’où il est et finit exactement à la cible', () => visiter(({ chose, animations }) => {
  const aller = creerElan(chose);
  aller({ x: 10 });
  assert.deepEqual([pose(chose), animations.length], ['10px 0px', 0], 'il ne vient de nulle part');
  aller({ x: 210 });
  const [{ images, duree }] = animations;
  assert.equal(pose(chose), '210px 0px', 'sans animation, il serait déjà à sa place');
  assert.deepEqual([x(images[0]), images.at(-1)], [10, { translate: '210px 0px' }]);
  assert.ok(Math.abs(duree - ((images.length - 1) * 1000) / 60) < 1e-6, 'une image tous les soixantièmes');
  assert.ok(images.every((i) => i.scale === undefined), 'l’échelle n’est touchée que si on la demande');
}));

test('elan : renvoyé en plein trajet, ni saut ni accroc : même place, même vitesse', () => visiter(({ chose, animations }) => {
  const aller = creerElan(chose, { reglage: RESSORTS.ferme });
  aller({ x: 0, y: 0 });
  aller({ x: 300 });
  animations[0].currentTime = 50;
  const [ecart, vitesse] = ressort(RESSORTS.ferme)([-300, 0], 0.05);
  aller({ x: 0 });
  const [, { images }] = animations;
  assert.equal(animations[0].playState, 'idle', 'un seul trajet à la fois');
  assert.ok(Math.abs(x(images[0]) - (300 + ecart)) < 1e-9, 'il repart d’où on le voit');
  assert.ok(vitesse > 1000, 'il allait vite');
  assert.ok(x(images[1]) > x(images[0]), 'lancé vers la droite, il y va encore un peu avant de revenir');
  assert.equal(x(images.at(-1)), 0);
}));

test('elan : arrivé, il n’a plus d’élan ; déjà en place, il ne bouge pas', () => visiter(({ chose, animations }) => {
  const aller = creerElan(chose);
  aller({ x: 0 });
  aller({ x: 100 });
  Object.assign(animations[0], { currentTime: 90, playState: 'finished' });
  aller({ x: 100 });
  assert.equal(animations.length, 1);
  aller({ x: 0 });
  assert.equal(x(animations[1].images[0]), 100);
}));

test('elan : l’échelle suit la même loi, et l’unité peut être « % »', () => visiter(({ chose, animations }) => {
  const aller = creerElan(chose, { unite: '%' });
  aller({ x: 0, echelle: 1 });
  aller({ x: 100, echelle: 1.5 });
  assert.deepEqual([animations[0].images[0], animations[0].images.at(-1)], [{ translate: '0% 0%', scale: '1' }, { translate: '100% 0%', scale: '1.5' }]);
  assert.equal(chose.style.getPropertyValue('scale'), '1.5');
}));

test('elan : mouvement coupé, page cachée, navigateur ancien, « direct » : à sa place tout de suite, même en plein trajet', () => {
  for (const cas of ['refus', 'cachée', 'ancien', 'direct', 'système', 'robinet']) {
    visiter(({ chose, animations, ecran, Element }) => {
      let permis = true;
      const aller = creerElan(chose, ['système', 'robinet'].includes(cas) ? {} : { permis: () => permis });
      aller({ x: 0 });
      aller({ x: 50 });
      if (cas === 'cachée') {
        document.visibilityState = 'hidden';
      } else if (cas === 'ancien') {
        delete Element.prototype.animate;
      } else if (cas === 'système') {
        ecran.repondre('(prefers-reduced-motion: reduce)', true);
      } else if (cas === 'robinet') {
        document.documentElement.setAttribute('data-mouvement', 'non');
      }
      permis = cas !== 'refus';
      aller({ x: 80 }, { direct: cas === 'direct' });
      assert.deepEqual([pose(chose), animations.length, animations[0].playState], ['80px 0px', 1, 'idle'], cas);
    });
  }
});

test('elan : une place qui n’est pas un nombre fini est refusée, et rien n’a bougé', () => visiter(({ chose }) => {
  const aller = creerElan(chose);
  aller({ x: 5 });
  for (const faux of [Number.NaN, Infinity, '3']) {
    assert.throws(() => aller({ x: faux }), /nombres finis/);
  }
  assert.equal(pose(chose), '5px 0px');
}));

/** @param {number} coche */
function poserUnChoix(coche) {
  const groupe = document.createElement('div');
  const cases = [0, 1, 2].map((rang) => {
    const etiquette = document.createElement('label');
    const radio = document.createElement('input');
    radio.setAttribute('type', 'radio');
    radio.checked = rang === coche;
    etiquette.append(radio);
    groupe.append(etiquette);
    return radio;
  });
  document.body.append(groupe);
  const choisir = (rang) => {
    cases.forEach((c, autre) => {
      c.checked = autre === rang;
    });
  };
  return { groupe, choisir };
}

test('choix : la pastille se pose sur la réponse cochée, suit la suivante, et ne se lit pas', () => visiter(({ animations }) => {
  const { groupe, choisir } = poserUnChoix(1);
  const { arreter } = suivreLeChoix(groupe);
  const pastille = groupe.firstChild;
  assert.deepEqual([pastille.className, pastille.getAttribute('aria-hidden'), pastille.style.getPropertyValue('--choix-nombre')], ['choix-pastille', 'true', '3']);
  assert.deepEqual([pose(pastille), animations.length], ['100% 0%', 0]);
  choisir(2);
  groupe.dispatchEvent(new Event('change'));
  assert.deepEqual([pose(pastille), animations.length], ['200% 0%', 1]);
  arreter();
  choisir(0);
  groupe.dispatchEvent(new Event('change'));
  assert.deepEqual([pose(pastille), pastille.isConnected], ['200% 0%', false]);
}));

test('choix : rien de coché, pas de pastille ; cochée par le site, elle se pose sans trajet ; en arabe, elle compte depuis la droite', () => visiter(({ animations }) => {
  const { groupe, choisir } = poserUnChoix(-1);
  globalThis.getComputedStyle = () => ({ direction: 'rtl' });
  const { accorder } = suivreLeChoix(groupe);
  const pastille = groupe.firstChild;
  assert.equal(pastille.hasAttribute('hidden'), true);
  choisir(2);
  accorder();
  assert.deepEqual([pastille.hasAttribute('hidden'), pose(pastille), animations.length], [false, '-200% 0%', 0]);
}));
