// Ce qui répond au défilement et au doigt : les ressorts disent vrai, le repli ne cache rien, un geste réussi compte une fois.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

import { creerFauxDom } from '../../outils/faux-dom.js';
import { installerDesPlaces } from '../../outils/faux-passage.js';
import { acceleration, ressort } from '../../graphique/mouvement.js';
import { glisserPourFermer } from '../../mouvements/glisser-pour-fermer.js';
import { repondre } from '../../mouvements/repondre.js';
import { RESSORTS, ecrireRessort, revenirEnRessort } from '../../mouvements/ressort.js';
import { reveler, suivreLaLecture } from '../../mouvements/reveler.js';

const lire = (nom) => readFileSync(new URL(`../../mouvements/${nom}`, import.meta.url), 'utf8');
const FEUILLE = lire('defilement.css').replace(/\/\*[\s\S]*?\*\//g, '');

/** Lit une courbe `linear()` comme le navigateur : la valeur à une part de la durée. */
function lireLaCourbe(texte) {
  const points = texte.slice('linear('.length, -1).split(', ').map((p, rang) => {
    const [valeur, part = rang === 0 ? '0%' : '100%'] = p.split(' ');
    return [Number.parseFloat(part) / 100, Number(valeur)];
  });
  return (part) => {
    const apres = Math.max(1, points.findIndex(([x]) => x >= part));
    const [[x0, y0], [x1, y1]] = [points[apres - 1], points[apres]];
    return y0 + ((y1 - y0) * (part - x0)) / (x1 - x0);
  };
}

test('les ressorts : la courbe écrite suit le calcul exact à 1 % près, du départ à l’arrivée', () => {
  const sommets = {};
  for (const [nom, reglage] of Object.entries(RESSORTS)) {
    const { courbe, duree } = ecrireRessort(reglage);
    const ecrite = lireLaCourbe(courbe);
    const exacte = ressort(reglage);
    sommets[nom] = 0;
    for (let pas = 0; pas <= 200; pas += 1) {
      const attendu = 1 - exacte([1, 0], ((pas / 200) * duree) / 1000)[0];
      assert.ok(Math.abs(ecrite(pas / 200) - attendu) < 0.01, `${nom}, pas ${pas} : ${ecrite(pas / 200)} pour ${attendu}`);
      sommets[nom] = Math.max(sommets[nom], ecrite(pas / 200));
    }
    assert.deepEqual([ecrite(0), ecrite(1)], [0, 1]);
  }
  assert.ok(sommets.souple > sommets.vif && sommets.vif > 1.02, 'souple rebondit plus que vif');
  assert.equal(sommets.ferme, 1, 'ferme ne dépasse jamais');
});

test('les ressorts : la feuille dit la même chose que ressort.js, à 2,5 % près pour les courbes ordinaires', () => {
  const entree = Number(/--duree-entree:\s*calc\((\d+)ms/.exec(lire('jetons.css'))[1]);
  const lus = (nom) => [...FEUILLE.matchAll(new RegExp(`--courbe-ressort-${nom}: (.*);\\s*--duree-ressort-${nom}: (?:calc\\()?var\\(--duree-entree\\)(?: \\* ([\\d.]+)\\))?;`, 'g'))]
    .map(([, courbe, fois = '1']) => ({ courbe, duree: fois * entree }));
  for (const [nom, reglage] of Object.entries(RESSORTS)) {
    const [simple, fine] = lus(nom);
    const allure = acceleration(...simple.courbe.slice('cubic-bezier('.length, -1).split(', ').map(Number));
    const exacte = ressort(reglage);
    for (let pas = 1; pas < 100; pas += 1) {
      const attendu = 1 - exacte([1, 0], ((pas / 100) * simple.duree) / 1000)[0];
      assert.ok(Math.abs(allure(pas / 100) - attendu) < (nom === 'souple' ? 0.025 : 0.02), `${nom}, pas ${pas} : ${allure(pas / 100)} pour ${attendu}`);
    }
    assert.equal(fine !== undefined, nom === 'souple', 'linear() n’est employé que là où une courbe ordinaire ne suffit pas');
    if (fine) {
      const { courbe, duree } = ecrireRessort(reglage);
      assert.equal(fine.courbe, courbe, 'à recopier');
      assert.ok(Math.abs(fine.duree - duree) < 0.02 * duree);
    }
  }
});

test('un ressort qui ne se calme pas est refusé, et le dit', () => {
  assert.throws(() => ecrireRessort({ raideur: 100, amortissement: 0.5 }), /l’amortir/);
});

test('revenir en ressort : part de l’endroit et de la vitesse de la main, finit exactement à zéro', () => {
  const { positions, duree } = revenirEnRessort(80, 900);
  assert.deepEqual([positions[0], positions.at(-1)], [80, 0]);
  const vitesse = (positions[1] - positions[0]) * 60;
  assert.ok(vitesse > 0 && vitesse < 900, 'elle continue sur son élan avant de revenir');
  assert.ok(revenirEnRessort(80, 0).positions[1] < 80);
  assert.ok(Math.abs(duree - ((positions.length - 1) * 1000) / 60) < 1e-9, 'une position par soixantième de seconde');
  assert.deepEqual(revenirEnRessort(0, 0).positions, [0, 0], 'déjà arrivé');
});

test('la feuille : les images-clés n’animent que ce que la carte graphique sait faire seule', () => {
  const blocs = [...FEUILLE.matchAll(/@keyframes (nervure-[a-z-]+) (\{(?:[^{}]*\{[^{}]*\})+\s*\})/g)];
  assert.equal(blocs.length, FEUILLE.split('@keyframes').length - 1, 'toutes lues, toutes nommées « nervure- »');
  for (const [, nom, corps] of blocs) {
    for (const [, propriete] of corps.matchAll(/([a-z-]+):/g)) {
      assert.ok(['translate', 'scale', 'rotate', 'opacity'].includes(propriete), `${nom} anime ${propriete}`);
    }
  }
});

test('la feuille : ce qui est lié au défilement est derrière @media screen et @supports, et se coupe au robinet', () => {
  const debut = FEUILLE.indexOf('@media screen');
  const garde = FEUILLE.indexOf('@supports (animation-timeline: view())');
  assert.ok(debut > 0 && garde > debut);
  let [fin, niveau] = [FEUILLE.indexOf('{', debut), 0];
  do {
    niveau += { '{': 1, '}': -1 }[FEUILLE[fin]] ?? 0;
    fin += 1;
  } while (niveau > 0);
  assert.ok(garde < fin);
  assert.doesNotMatch(FEUILLE.slice(0, debut) + FEUILLE.slice(fin), /animation(?:-timeline)?:/);
  for (const [etape] of FEUILLE.matchAll(/\b(?:from|to) \{[^}]*\}/g)) {
    // Seule exception, la barre de lecture (« scale: 0 1 ») : elle informe, elle reste. « scale: 1 » est l'état de repos.
    assert.match(etape, /var\(--mouvement\)|\{ scale: (?:[01] )?1; \}/, etape);
  }
});

test('la feuille : le défilement ne pâlit jamais un texte, puisque le doigt peut s’arrêter à mi-chemin (WCAG 1.4.3)', () => {
  for (const [, nom, corps] of FEUILLE.matchAll(/@keyframes (nervure-[a-z-]+) (\{(?:[^{}]*\{[^{}]*\})+\s*\})/g)) {
    assert.doesNotMatch(corps, /opacity/, nom);
  }
});

test('aucun module n’écoute le défilement ni ne travaille à chaque image', () => {
  for (const nom of ['reveler.js', 'repondre.js', 'glisser-pour-fermer.js', 'ressort.js']) {
    assert.doesNotMatch(lire(nom), /'(?:scroll|wheel|touchmove)'|onscroll|requestAnimationFrame|setInterval/, nom);
  }
});

/** Une page neuve, avec des guetteurs que l'essai commande : `voir(element, {…})`. */
async function visiter(action, { sait = false, guetteur = true } = {}) {
  const dom = creerFauxDom({ styles: true });
  const retirer = dom.installer();
  const { animations } = installerDesPlaces(dom.Element, dom.window);
  const avant = ['CSS', 'IntersectionObserver'].map((nom) => [nom, Object.getOwnPropertyDescriptor(globalThis, nom)]);
  const poser = (nom, value) => Object.defineProperty(globalThis, nom, { value, configurable: true, writable: true });
  const guetteurs = [];
  poser('CSS', { supports: () => sait });
  poser('IntersectionObserver', guetteur ? class {
    constructor(prevenir) {
      Object.assign(this, { prevenir, cibles: new Set() });
      guetteurs.push(this);
    }

    observe(cible) {
      this.cibles.add(cible);
    }

    unobserve(cible) {
      this.cibles.delete(cible);
    }

    disconnect() {
      this.cibles.clear();
    }
  } : undefined);
  const voir = (target, { dedans, part = dedans ? 0.01 : 0, haut = 500 }) => {
    for (const g of guetteurs.filter(({ cibles }) => cibles.has(target))) {
      g.prevenir([{ target, isIntersecting: dedans, intersectionRatio: part, boundingClientRect: { top: haut } }]);
    }
  };
  const creer = (nom = 'div') => document.body.appendChild(document.createElement(nom));
  try {
    await action({ ...dom, animations, guetteurs, voir, creer });
  } finally {
    avant.forEach(([nom, d]) => (d === undefined ? delete globalThis[nom] : Object.defineProperty(globalThis, nom, d)));
    retirer();
  }
}
const oui = { permis: () => true };
const non = { permis: () => false };

test('révéler : un bloc arrivé d’en bas joue une fois, sans avoir jamais été caché', () => visiter(({ creer, voir, animations, guetteurs }) => {
  const bloc = creer();
  reveler([bloc], oui);
  voir(bloc, { dedans: false });
  assert.deepEqual([bloc.getAttributeNames(), animations.length], [[], 0], 'hors de l’écran, rien n’y est changé');
  voir(bloc, { dedans: true });
  assert.deepEqual([animations.length, ...animations[0].images.map((i) => i.scale)], [1, '0.92', '1']);
  assert.ok(animations[0].images.every((i) => i.opacity === undefined), 'comme dans la feuille : le texte se lit pendant qu’il arrive');
  assert.equal(animations[0].reglages.fill, undefined, 'finie ou annulée, l’animation ne laisse rien');
  voir(bloc, { dedans: false });
  voir(bloc, { dedans: true });
  assert.deepEqual([animations.length, guetteurs[0].cibles.size], [1, 0]);
}));

test('révéler : déjà là, déjà bien visible, ou venu d’en haut, un bloc ne clignote pas', () => visiter(({ creer, voir, animations }) => {
  const [la, saut, haut] = [creer(), creer(), creer()];
  reveler([la, saut, haut], oui);
  voir(la, { dedans: true });
  voir(saut, { dedans: false });
  voir(saut, { dedans: true, part: 0.9 });
  voir(haut, { dedans: false });
  voir(haut, { dedans: true, haut: -90 });
  assert.equal(animations.length, 0);
}));

test('révéler : mouvement refusé, débranché, navigateur qui sait seul, navigateur sans guetteur', async () => {
  await visiter(({ creer, voir, animations }) => {
    const bloc = creer();
    reveler([bloc], non);
    voir(bloc, { dedans: false });
    voir(bloc, { dedans: true });
    assert.equal(animations.length, 0);
  });
  await visiter(({ creer, voir, guetteurs, animations }) => {
    const bloc = creer();
    const arreter = reveler([bloc], oui);
    voir(bloc, { dedans: false });
    arreter();
    voir(bloc, { dedans: true });
    assert.deepEqual([guetteurs[0].cibles.size, animations.length], [0, 0]);
  });
  for (const cas of [{ sait: true }, { guetteur: false }]) {
    await visiter(({ creer, guetteurs }) => {
      const texte = creer();
      texte.append(document.createElement('p'));
      reveler([creer()], oui)();
      suivreLaLecture(creer(), texte)();
      assert.equal(guetteurs.length, 0);
    }, cas);
  }
});

test('la lecture par paliers : le plus loin à l’écran compte, même après un saut, et l’on peut revenir', () => visiter(({ creer, voir }) => {
  const [barre, texte] = [creer(), creer()];
  const paliers = Array.from({ length: 10 }, () => texte.appendChild(document.createElement('p')));
  suivreLaLecture(barre, texte);
  const part = () => barre.style.getPropertyValue('scale');
  voir(paliers[0], { dedans: true });
  voir(paliers[1], { dedans: true });
  assert.equal(part(), '0.2 1');
  // Un saut tout en bas : les paliers sautés n'ont jamais été à l'écran, personne n'en parle.
  voir(paliers[9], { dedans: true });
  voir(paliers[0], { dedans: false });
  voir(paliers[1], { dedans: false });
  assert.equal(part(), '1 1');
  voir(paliers[9], { dedans: false });
  assert.equal(part(), '1 1', 'aucun palier à l’écran : la barre attend');
  voir(paliers[4], { dedans: true });
  assert.equal(part(), '0.5 1');
}));

test('répondre : marque toujours, anime si c’est permis, et la seconde réponse chasse la première', () => visiter(({ creer, animations }) => {
  const boite = creer();
  repondre(boite, 'refuse', non);
  assert.deepEqual([boite.dataset.retour, animations.length], ['refuse', 0]);
  repondre(boite, 'refuse', oui);
  repondre(boite, 'reussi', oui);
  assert.deepEqual([boite.dataset.retour, ...animations.map((a) => a.annulee)], ['reussi', true, false]);
  assert.ok(animations.every((a) => a.reglages.duration < 600), 'court');
  assert.deepEqual(animations.map((a) => a.images.at(-1)), [{ translate: '0px 0' }, { scale: '1' }], 'revient à sa place');
  const plusLoin = Math.max(...animations[0].images.map(({ translate }) => Math.abs(Number.parseFloat(translate))));
  assert.ok(plusLoin > 4 && plusLoin < 12, `se secoue de ${plusLoin} points`);
  document.visibilityState = 'hidden';
  repondre(boite, 'refuse', oui);
  assert.deepEqual([boite.dataset.retour, animations.length, animations[1].annulee], ['refuse', 2, true]);
  document.visibilityState = 'visible';
  assert.throws(() => repondre(boite, 'toString', oui), RangeError);
}));

/** Une carte de 200 points et un doigt : `doigt(type, x, y, instant)`. */
function glisser(action, reglages = oui) {
  return visiter((page) => {
    const carte = page.creer();
    const prises = [];
    Object.defineProperties(carte, { offsetWidth: { value: 200 }, setPointerCapture: { value: (id) => prises.push(id) } });
    let fermetures = 0;
    const arreter = glisserPourFermer(carte, { fermer: () => {
      fermetures += 1;
    }, ...reglages });
    const doigt = (type, x, y, timeStamp, { cible = carte, ...reste } = {}) => page.declencher(cible, `pointer${type}`, {
      pointerId: 1, isPrimary: true, button: 0, buttons: type === 'up' ? 0 : 1, clientX: x, clientY: y, timeStamp, ...reste });
    const pousser = (loin, debut = 0) => {
      doigt('down', 0, 0, debut);
      doigt('move', 10, 0, debut + 10);
      doigt('move', 10 + loin, 0, debut + 200);
      doigt('up', 10 + loin, 0, debut + 600);
    };
    return action({ ...page, carte, prises, doigt, pousser, arreter, fermetures: () => fermetures, place: () => carte.style.getPropertyValue('translate') });
  });
}

test('glisser : la carte suit le doigt, et poussée assez loin elle part et ne ferme qu’une fois', () => glisser(({ doigt, prises, animations, fermetures, place, carte }) => {
  doigt('down', 100, 50, 0);
  doigt('move', 105, 50, 10);
  assert.deepEqual([place(), prises], ['', []], 'cinq points : peut-être un clic');
  doigt('move', 110, 50, 20);
  assert.deepEqual([place(), prises, carte.hasAttribute('data-glisse')], ['0px 0', [1], true], 'prise en main sans bond');
  doigt('move', 200, 60, 300);
  assert.equal(place(), '90px 0');
  doigt('up', 200, 60, 500);
  assert.deepEqual([animations.length, fermetures(), animations[0].images[1].translate], [1, 0, '240px 0'], 'elle part, puis on ferme');
  doigt('down', 100, 50, 510);
  doigt('move', 150, 50, 520);
  animations[0].onfinish();
  animations[0].onfinish();
  assert.deepEqual([fermetures(), place(), carte.hasAttribute('data-glisse'), animations[0].annulee], [1, '', false, true]);
}));

test('glisser : trop peu, un ressort la ramène ; un petit coup sec suffit à la faire partir', () => glisser(({ doigt, pousser, animations, fermetures, place }) => {
  pousser(40);
  assert.deepEqual([place(), animations[0].images[0].translate, animations[0].images.at(-1).translate, fermetures()], ['', '40px 0', '0px 0', 0]);
  animations[0].onfinish();
  doigt('down', 0, 0, 1000);
  doigt('move', -10, 0, 1010);
  doigt('move', -50, 0, 1040);
  doigt('up', -50, 0, 1045);
  assert.equal(animations[1].images[1].translate, '-240px 0', 'vers la gauche aussi');
  animations[1].onfinish();
  assert.equal(fermetures(), 1);
}));

test('glisser : loin, mais relancée vers sa place, elle revient ; un geste annulé par le navigateur aussi', () => glisser(({ doigt, animations, fermetures }) => {
  doigt('down', 0, 0, 0);
  doigt('move', 10, 0, 10);
  doigt('move', 150, 0, 200);
  doigt('move', 100, 0, 220);
  doigt('up', 100, 0, 221);
  assert.equal(animations[0].images.at(-1).translate, '0px 0');
  animations[0].onfinish();
  doigt('down', 0, 0, 1000);
  doigt('move', 10, 0, 1010);
  doigt('move', 190, 0, 1200);
  doigt('cancel', 190, 0, 1210);
  assert.deepEqual([animations.at(-1).images.at(-1).translate, fermetures()], ['0px 0', 0]);
}));

test('glisser : attrapée pendant son retour, elle s’arrête où on la voit', () => glisser(({ doigt, pousser, animations, place }) => {
  pousser(60);
  const { positions, duree } = revenirEnRessort(60, 0);
  animations[0].currentTime = (duree * 3) / (positions.length - 1);
  doigt('down', 500, 0, 700);
  assert.ok(animations[0].annulee && Math.abs(Number.parseFloat(place()) - positions[3]) < 1e-6);
  doigt('up', 500, 0, 710);
  assert.ok(Math.abs(Number.parseFloat(animations[1].images[0].translate) - positions[3]) < 1e-6, 'relâchée sans bouger, elle finit son retour');
}));

test('glisser : ni un défilement vertical, ni un champ, ni un autre bouton, ni un second doigt', () => glisser(({ doigt, prises, place, carte, animations }) => {
  const champ = carte.appendChild(document.createElement('input'));
  for (const [reste, x, y] of [[{}, 10, 60], [{ cible: champ }, 90, 0], [{ button: 2 }, 90, 0], [{ isPrimary: false }, 90, 0]]) {
    doigt('down', 0, 0, 0, reste);
    doigt('move', x, y, 10, reste);
    doigt('move', 150, y, 20, reste);
    doigt('up', 150, y, 30, reste);
  }
  doigt('down', 0, 0, 0);
  doigt('move', 90, 0, 10, { pointerId: 2 });
  doigt('move', 90, 0, 10, { buttons: 0 });
  doigt('move', 90, 0, 20);
  assert.deepEqual([prises, place(), animations.length], [[], '', 0]);
}));

test('glisser : le clic qui suit un glissement est tu, le clic suivant passe', () => glisser(async ({ pousser, carte, declencher }) => {
  pousser(20);
  assert.equal((await declencher(carte, 'click')).defaultPrevented, true);
  assert.equal((await declencher(carte, 'click')).defaultPrevented, false);
}));

test('glisser : mouvement refusé ou page cachée, la même chose se fait sans attendre', async () => {
  for (const [reglages, visible, animees] of [[non, 'visible', 0], [oui, 'hidden', 1]]) {
    await glisser(({ pousser, animations, fermetures, place }) => {
      document.visibilityState = visible;
      pousser(40);
      assert.deepEqual([place(), fermetures(), animations.length], ['', 0, animees]);
      pousser(150, 1000);
      assert.deepEqual([place(), fermetures(), animations.length], ['', 1, animees]);
    }, reglages);
  }
});

test('glisser : l’animation de sortie n’arrive jamais, la minuterie ferme', () => glisser(async ({ pousser, fermetures }) => {
  pousser(150);
  await new Promise((resoudre) => {
    setTimeout(resoudre, 450);
  });
  assert.equal(fermetures(), 1);
}));

test('glisser : une faute de « fermer » revient une fois, et laisse la carte saine', () => {
  let faites = 0;
  return glisser(({ pousser, animations, place }) => {
    pousser(150);
    assert.throws(() => animations[0].onfinish(), /faute du site/);
    animations[0].onfinish();
    assert.deepEqual([faites, place()], [1, '']);
  }, { ...oui, fermer: () => {
    faites += 1;
    throw new Error('faute du site');
  } });
});

test('glisser : débrancher rend l’élément tel qu’il était, et n’annule pas une sortie déjà lancée', () => glisser(({ pousser, arreter, carte, fermetures, place }) => {
  assert.ok(carte.classList.contains('se-glisse'));
  pousser(150);
  arreter();
  assert.deepEqual([fermetures(), carte.classList.contains('se-glisse'), place()], [1, false, '']);
  pousser(150, 1000);
  assert.deepEqual([fermetures(), place()], [1, '']);
}));
