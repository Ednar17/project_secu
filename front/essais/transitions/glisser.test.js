// Trier une liste sans que les cartes sautent : chacune part d'où on l'a vue.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { creerFauxDom } from '../../outils/faux-dom.js';
import { installerUnFauxEcran } from '../../outils/faux-ecran.js';
import { installerDesPlaces } from '../../outils/faux-passage.js';
import { glisser } from '../../transitions/glisser.js';

function visiter(action) {
  const dom = creerFauxDom({ styles: true });
  const retirer = dom.installer();
  const ecran = installerUnFauxEcran();
  document.visibilityState = 'visible';
  const pages = installerDesPlaces(dom.Element, window);
  const liste = document.createElement('ul');
  document.body.append(liste);
  const [a, b, c] = ['a', 'b', 'c'].map((texte) => {
    const li = document.createElement('li');
    li.textContent = texte;
    liste.append(li);
    return li;
  });
  /** Range les lignes dans l'ordre donné, de cent en cent points. */
  const ranger = (...lignes) => {
    liste.replaceChildren(...lignes);
    lignes.forEach((ligne, rang) => pages.placer(ligne, 0, rang * 100));
  };
  ranger(a, b, c);
  const partis = () => pages.animations.map(({ element, images }) => [element.textContent, images[0].transform ?? `opacité ${images[0].opacity}`]);
  try {
    action({ liste, a, b, c, ranger, ecran, partis, ...pages });
  } finally {
    ecran.retirer();
    retirer();
  }
}

test('chaque ligne déplacée part de son ancienne place ; celle qui n’a pas bougé ne s’anime pas', () => visiter(({ liste, a, b, c, ranger, partis, animations }) => {
  glisser(liste, () => ranger(c, b, a));
  assert.deepEqual(partis(), [['c', 'translate(0px, 200px)'], ['a', 'translate(0px, -200px)']]);
  assert.deepEqual(animations[0].images[1], { transform: 'none' });
}));

test('une ligne nouvelle apparaît sur place, une ligne partie ne laisse rien', () => visiter(({ liste, a, b, ranger, partis }) => {
  const d = document.createElement('li');
  d.textContent = 'd';
  glisser(liste, () => ranger(b, d));
  assert.deepEqual(partis(), [['b', 'translate(0px, 100px)'], ['d', 'opacité 0']]);
  assert.equal(a.isConnected, false);
}));

test('ce qui se passe hors de l’écran ne s’anime pas ; ce qui en vient apparaît, sans traverser la page', () => visiter(({ liste, a, b, c, placer, partis }) => {
  placer(c, 0, 5000);
  glisser(liste, () => {
    placer(a, 0, 7000);
    placer(b, 0, 8000);
    placer(c, 0, 0);
  });
  assert.deepEqual(partis(), [['c', 'opacité 0']]);
}));

test('trier de nouveau en plein glissement : la ligne repart d’où elle en est, et l’ancien trajet est annulé', () => visiter(({ liste, a, b, c, ranger, partis, animations }) => {
  glisser(liste, () => ranger(c, b, a));
  const trajet = animations.find((x) => x.element === c);
  trajet.decalage = [0, 120];
  glisser(liste, () => ranger(a, b, c));
  assert.equal(trajet.annulee, true);
  assert.deepEqual(partis().slice(2), [['a', 'translate(0px, 200px)'], ['c', 'translate(0px, -80px)']]);
}));

test('mouvement refusé, page cachée, navigateur sans animations : le changement a lieu, rien ne bouge', () => {
  for (const cas of ['refus', 'cachée', 'ancien', 'système']) {
    visiter(({ liste, a, b, c, ranger, ecran, animations }) => {
      if (cas === 'cachée') {
        document.visibilityState = 'hidden';
      } else if (cas === 'ancien') {
        delete Element.prototype.animate;
      } else if (cas === 'système') {
        ecran.repondre('(prefers-reduced-motion: reduce)', true);
      }
      glisser(liste, () => ranger(c, b, a), cas === 'refus' ? { permis: () => false } : {});
      assert.deepEqual([liste.textContent, animations.length], ['cba', 0], cas);
    });
  }
});

test('une faute dans le changement revient à l’appelant, et ce que le changement rend aussi', () => visiter(({ liste }) => {
  assert.throws(() => glisser(liste, () => {
    throw new Error('tri impossible');
  }), /tri impossible/);
  assert.equal(glisser(liste, () => 'rendu'), 'rendu');
}));

const cadres = () => document.querySelectorAll('[data-partants]');
const patienter = (ms) => new Promise((resoudre) => {
  setTimeout(resoudre, ms);
});

test('partants : une ligne retirée pâlit à l’endroit exact où elle était, hors de la liste, sans identité', () => visiter(({ liste, a, b, c, ranger, partis, placer }) => {
  b.setAttribute('id', 'ligne-b');
  liste.className = 'cartes';
  placer(b, 40, 100, 300, 80);
  glisser(liste, () => ranger(a, c), { partants: true, duree: 20 });
  const [cadre] = cadres();
  const [photo] = cadre.children;
  assert.deepEqual([cadre.className, cadre.getAttribute('aria-hidden'), cadre.hasAttribute('inert'), liste.children.length], ['cartes', 'true', true, 2]);
  assert.deepEqual([photo.textContent, photo.hasAttribute('id'), b.id], ['b', false, 'ligne-b']);
  assert.deepEqual(['left', 'top', 'width', 'height'].map((nom) => photo.style.getPropertyValue(nom)), ['40px', '100px', '300px', '80px']);
  assert.deepEqual(partis(), [['b', 'opacité 1'], ['c', 'translate(0px, 100px)']]);
}));

test('partants : le cadre s’en va tout seul, même si aucune animation ne finit', async () => {
  let cadre;
  visiter(({ liste, a, b, ranger }) => {
    glisser(liste, () => ranger(a, b), { partants: true, duree: 5 });
    [cadre] = cadres();
    assert.ok(cadre.parentNode);
  });
  await patienter(30);
  assert.equal(cadre.parentNode, null);
});

test('partants : une ligne cachée par « hidden » compte comme partie, et sa photo, elle, se voit', () => visiter(({ liste, b, placer }) => {
  glisser(liste, () => {
    b.setAttribute('hidden', '');
    placer(b, 0, 0, 0, 0);
  }, { partants: true });
  assert.equal(cadres()[0].children[0].hasAttribute('hidden'), false);
}));

test('partants : ce qui suit la liste glisse aussi ; ni ce qui la précède, ni nos cadres', () => visiter(({ liste, a, b, c, ranger, placer, partis }) => {
  const [titre, pied] = ['titre', 'pied'].map((texte) => {
    const p = document.createElement('p');
    p.textContent = texte;
    return p;
  });
  document.body.insertBefore(titre, liste);
  document.body.append(pied);
  placer(pied, 0, 300);
  glisser(liste, () => {
    ranger(a, b);
    placer(pied, 0, 200);
    placer(titre, 0, 50);
  }, { partants: true });
  assert.deepEqual(partis(), [['c', 'opacité 1'], ['pied', 'translate(0px, 100px)']]);
  glisser(liste, () => ranger(a), { partants: true });
  assert.deepEqual(cadres().map((cadre) => cadre.textContent).sort(), ['b', 'c'], 'un cadre par départ, jamais la photo d’un cadre');
  assert.equal(c.isConnected, false);
}));

test('partants : une ligne qui revient pendant que sa photo pâlit la décroche', () => visiter(({ liste, a, b, c, ranger }) => {
  glisser(liste, () => ranger(a, c), { partants: true });
  assert.equal(cadres()[0].children.length, 1);
  glisser(liste, () => ranger(a, b, c), { partants: true });
  assert.equal(cadres()[0].children.length, 0);
}));

test('partants : rien pour une ligne hors de l’écran, une ligne de tableau, un mouvement refusé, ou sans le demander', () => {
  for (const cas of ['loin', 'tableau', 'refus', 'sans']) {
    visiter(({ liste, a, b, c, ranger, placer }) => {
      let boite = liste;
      if (cas === 'loin') {
        placer(c, 0, 5000);
      } else if (cas === 'tableau') {
        boite = document.createElement('tbody');
        document.body.append(boite);
        boite.append(a, b, c);
      }
      glisser(boite, () => (cas === 'tableau' ? c.remove() : ranger(a, b)), { partants: cas !== 'sans', permis: () => cas !== 'refus' });
      assert.deepEqual([cadres().length, c.isConnected], [0, false], cas);
    });
  }
});
