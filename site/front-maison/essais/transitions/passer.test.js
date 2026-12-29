// Changer d'écran en fondu, sans que rien n'y perde : le changement a toujours lieu, une fois, dans l'ordre.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { creerFauxDom } from '../../outils/faux-dom.js';
import { installerUnFauxEcran } from '../../outils/faux-ecran.js';
import { installerUnFauxPassage } from '../../outils/faux-passage.js';
import { creerPassage, mouvementPermis } from '../../transitions/passer.js';

const attendre = (ms) => new Promise((resoudre) => {
  setTimeout(resoudre, ms);
});
const souffler = () => new Promise((resoudre) => {
  setImmediate(resoudre);
});

/** Une page avec une liste d'affiches, un écran et une transition de vue dont l'essai tient les manettes. */
async function visiter(action, { sansTransition = false, permis = () => true, attente = 40 } = {}) {
  const dom = creerFauxDom({ styles: true });
  const retirer = dom.installer();
  const ecran = installerUnFauxEcran();
  const fauxPassage = installerUnFauxPassage(document);
  if (sansTransition) {
    fauxPassage.retirer();
  }
  // Une promesse refusée que personne n'attend ferait tomber une vraie page dans sa console : ici, elle fait tomber l'essai.
  const perdues = [];
  const noter = (erreur) => perdues.push(String(erreur));
  process.on('unhandledRejection', noter);
  const poser = (nom, classe) => {
    const noeud = document.createElement(nom);
    noeud.className = classe;
    document.body.append(noeud);
    return noeud;
  };
  try {
    await action({ passer: creerPassage({ permis, attente }), navigateur: fauxPassage, ecran, poser, racine: document.documentElement });
    await souffler();
    assert.deepEqual(perdues, []);
  } finally {
    process.off('unhandledRejection', noter);
    ecran.retirer();
    retirer();
  }
}

test('sans transition de vue dans le navigateur : le changement est fait tout de suite, avant même la ligne suivante', () => visiter(async ({ passer }) => {
  const faits = [];
  const promesse = passer(() => faits.push('changé'));
  assert.deepEqual(faits, ['changé']);
  await promesse;
  assert.equal(document.documentElement.hasAttribute('data-passage'), false, 'les entrées du site gardent leur animation');
}, { sansTransition: true }));

test('avec elle : l’ancienne vue reste jusqu’à la photo, puis le changement a lieu une seule fois', () => visiter(async ({ passer, navigateur, racine }) => {
  let faits = 0;
  const promesse = passer(() => {
    faits += 1;
  });
  assert.equal(faits, 0, 'le navigateur n’a pas encore photographié l’ancienne vue');
  assert.equal(racine.hasAttribute('data-passage'), true, 'la feuille de style sait que le fondu remplace les entrées');
  await navigateur.dernier.capturer();
  await promesse;
  assert.equal(faits, 1);
  await attendre(60);
  assert.equal(navigateur.dernier.saute, null, 'l’attente ne compte que jusqu’à la photo : elle n’abandonne pas un fondu en marche');
  await navigateur.dernier.finir();
  assert.equal(faits, 1, 'ni la minuterie ni la fin ne rejouent le changement');
}));

test('le mouvement refusé, la page cachée, ou « direct » : aucune transition, aucun retard', async () => {
  for (const [permis, visibilite, direct] of [[false, 'visible', false], [true, 'hidden', false], [true, 'visible', true]]) {
    await visiter(async ({ passer, navigateur }) => {
      document.visibilityState = visibilite;
      let fait = false;
      passer(() => {
        fait = true;
      }, { direct });
      assert.deepEqual([fait, navigateur.passages.length], [true, 0], `permis ${permis}, ${visibilite}, direct ${direct}`);
    }, { permis: () => permis });
  }
});

test('le réglage est relu à chaque passage : couper les animations vaut pour le suivant', () => {
  let oui = true;
  return visiter(async ({ passer, navigateur }) => {
    passer(() => {});
    await navigateur.dernier.capturer();
    oui = false;
    let fait = false;
    passer(() => {
      fait = true;
    });
    assert.deepEqual([fait, navigateur.passages.length], [true, 1]);
  }, { permis: () => oui });
});

test('par défaut, c’est la préférence du système qui décide', () => visiter(async ({ ecran }) => {
  assert.equal(mouvementPermis(), true);
  ecran.repondre('(prefers-reduced-motion: reduce)', true);
  assert.equal(mouvementPermis(), false);
}));

test('le navigateur ne donne pas d’image (panneau en arrière-plan, PC chargé) : passé l’attente, le changement est fait sans lui', () => visiter(async ({ passer, navigateur }) => {
  let faits = 0;
  const promesse = passer(() => {
    faits += 1;
  });
  await attendre(10);
  assert.equal(faits, 0);
  await promesse;
  assert.equal(faits, 1);
  await souffler();
  assert.equal(navigateur.dernier.phase, 'finie', 'la transition est abandonnée, rien ne reste par-dessus la page');
  assert.equal(faits, 1);
}));

test('une affiche partagée : elle porte le même nom avant et après, un seul élément à la fois, et rien ne reste', () => visiter(async ({ passer, navigateur, poser }) => {
  const carte = poser('div', 'affiche');
  // Un vrai navigateur laisse un attribut style vide derrière la dernière propriété retirée ; le faux DOM, non.
  const retires = [];
  carte.getAttribute = (nom) => (nom === 'style' ? '' : null);
  carte.removeAttribute = (nom) => retires.push(nom);
  let grande;
  passer(() => {
    grande = poser('div', 'affiche affiche-grande');
  }, { partages: [{ nom: 'affiche', avant: carte, apres: () => grande }] });
  assert.deepEqual(navigateur.noms(), ['affiche'], 'posé avant la photo');
  await navigateur.dernier.capturer();
  assert.deepEqual([navigateur.dernier.avant, navigateur.dernier.apres], [['affiche'], ['affiche']]);
  assert.equal(carte.style.getPropertyValue('view-transition-name'), '', 'la carte a rendu le nom');
  assert.deepEqual(retires, ['style'], 'et ne garde pas d’attribut vide');
  assert.equal(grande.style.getPropertyValue('view-transition-name'), 'affiche');
  await navigateur.dernier.finir();
  await souffler();
  assert.deepEqual(navigateur.noms(), []);
}));

test('un partage dont un côté manque : l’autre s’anime seul, sans erreur', () => visiter(async ({ passer, navigateur, poser }) => {
  const grande = poser('div', 'affiche');
  passer(() => {}, { partages: [{ nom: 'affiche', avant: null, apres: () => grande }, { nom: 'titre', avant: undefined, apres: () => null }, { nom: 'pied' }] });
  await navigateur.dernier.capturer();
  assert.deepEqual([navigateur.dernier.avant, navigateur.dernier.apres], [[], ['affiche']]);
}));

test('un nom impossible ou répété est une faute de code : dite tout de suite, même là où rien ne s’anime', async () => {
  for (const sansTransition of [false, true]) {
    await visiter(async ({ passer, navigateur }) => {
      let fait = false;
      for (const noms of [['root'], ['none'], ['auto'], ['match-element'], ['Affiche'], ['1er'], ['-ua-x'], ['a b'], [''], [undefined], ['affiche', 'affiche']]) {
        assert.throws(() => passer(() => {
          fait = true;
        }, { partages: noms.map((nom) => ({ nom })) }), /Nom de partage/, JSON.stringify(noms));
      }
      assert.deepEqual([fait, navigateur.passages.length], [false, 0]);
    }, { sansTransition });
  }
});

test('une seconde navigation avant la photo : la première a lieu d’abord, puis la seconde s’anime', () => visiter(async ({ passer, navigateur, poser }) => {
  const faits = [];
  const carte = poser('div', 'affiche');
  const premiere = passer(() => faits.push('un'), { partages: [{ nom: 'affiche', avant: carte }] });
  const seconde = passer(() => faits.push('deux'), { partages: [{ nom: 'affiche', avant: carte }] });
  assert.deepEqual(faits, ['un'], 'la première est faite sans attendre, pour que la photo de la seconde soit juste');
  await premiere;
  await navigateur.dernier.capturer();
  await seconde;
  assert.deepEqual(faits, ['un', 'deux']);
  assert.equal(navigateur.passages[0].phase, 'finie');
  assert.equal(navigateur.passages[1].saute, null, 'aucun nom de la première ne gêne la seconde');
}));

test('une seconde navigation pendant l’animation : le nom de la première est rendu avant la nouvelle photo', () => visiter(async ({ passer, navigateur, poser }) => {
  const [carte, grande] = [poser('div', 'carte'), poser('div', 'grande')];
  passer(() => {}, { partages: [{ nom: 'affiche', avant: carte, apres: () => grande }] });
  await navigateur.dernier.capturer();
  assert.equal(grande.style.getPropertyValue('view-transition-name'), 'affiche');
  passer(() => {}, { partages: [{ nom: 'affiche', avant: carte }] });
  assert.deepEqual(navigateur.noms(), ['affiche'], 'un seul élément porte le nom');
  await navigateur.dernier.capturer();
  assert.equal(navigateur.dernier.saute, null);
  await souffler();
  // La fin de la première, qui arrive après coup, ne défait pas la seconde.
  assert.equal(navigateur.passages[0].phase, 'finie');
}));

test('la fin tardive de la première n’enlève pas le nom que la seconde vient de poser', () => visiter(async ({ passer, navigateur, poser }) => {
  const grande = poser('div', 'grande');
  passer(() => {}, { partages: [{ nom: 'affiche', apres: () => grande }] });
  await navigateur.dernier.capturer();
  passer(() => {}, { partages: [{ nom: 'affiche', avant: grande }] });
  await souffler();
  await souffler();
  assert.deepEqual(navigateur.noms(), ['affiche']);
}));

test('une seconde navigation pendant que la première change encore la page : la première ne nomme plus rien', () => visiter(async ({ passer, navigateur, poser }) => {
  const grande = poser('div', 'grande');
  passer(() => attendre(10), { partages: [{ nom: 'affiche', apres: () => grande }] });
  const photo = navigateur.dernier.capturer();
  await souffler();
  passer(() => {}, { direct: true });
  await photo;
  await souffler();
  assert.deepEqual(navigateur.noms(), []);
}));

test('un changement qui échoue : l’appelant le sait, la transition est abandonnée, la suivante marche', () => visiter(async ({ passer, navigateur, poser }) => {
  const carte = poser('div', 'affiche');
  const promesse = passer(() => {
    throw new Error('vue impossible');
  }, { partages: [{ nom: 'affiche', avant: carte, apres: () => carte }] });
  const refusee = assert.rejects(promesse, /vue impossible/);
  await navigateur.dernier.capturer();
  await refusee;
  await souffler();
  assert.deepEqual(navigateur.noms(), []);
  let fait = false;
  passer(() => {
    fait = true;
  });
  await navigateur.dernier.capturer();
  assert.equal(fait, true);
}));

test('un changement qui échoue sans transition : même réponse, une promesse refusée', () => visiter(async ({ passer }) => {
  await assert.rejects(passer(() => {
    throw new Error('vue impossible');
  }), /vue impossible/);
}, { sansTransition: true }));

test('un changement qui attend (une promesse) : la photo de la nouvelle vue attend avec lui', () => visiter(async ({ passer, navigateur, poser }) => {
  let grande;
  passer(async () => {
    await attendre(5);
    grande = poser('div', 'affiche');
  }, { partages: [{ nom: 'affiche', apres: () => grande }] });
  await navigateur.dernier.capturer();
  assert.deepEqual(navigateur.dernier.apres, ['affiche']);
}));

test('un partage qui ne peut pas porter de nom : l’animation est abandonnée, le changement a lieu', () => visiter(async ({ passer, navigateur }) => {
  let fait = false;
  await passer(() => {
    fait = true;
  }, { partages: [{ nom: 'affiche', avant: document.createTextNode('pas un élément') }] });
  assert.deepEqual([fait, navigateur.passages.length], [true, 0]);
}));

test('un navigateur qui refuse de commencer : le changement a lieu quand même', () => visiter(async ({ passer }) => {
  document.startViewTransition = () => {
    throw new TypeError('pas ici');
  };
  let fait = false;
  const promesse = passer(() => {
    fait = true;
  });
  assert.equal(fait, true, 'tout de suite, sans attendre une image qui ne viendra pas');
  await promesse;
}));

test('le sens est écrit sur la page pour la feuille de style, seulement quand on filme, et ne déborde pas sur le passage suivant', () => visiter(async ({ passer, navigateur, racine, poser }) => {
  const vue = poser('div', 'vue');
  passer(() => {}, { sens: 'avancer' });
  assert.equal(racine.getAttribute('data-sens'), 'avancer');
  passer(() => {}, { sens: 'revenir', partages: [{ nom: 'vue', avant: vue, apres: () => vue }] });
  assert.equal(racine.getAttribute('data-sens'), 'revenir vue', 'une partie de la page seulement');
  passer(() => {});
  assert.equal(racine.hasAttribute('data-sens'), false);
  await navigateur.dernier.capturer();
}));

test('un sens inconnu est une faute de code : dite tout de suite, avant de changer quoi que ce soit', () => visiter(async ({ passer, racine }) => {
  for (const sens of ['avant', '', null, 'avancer vue']) {
    assert.throws(() => passer(() => assert.fail('changé'), { sens }), /avancer/);
  }
  passer(() => {}, { sens: 'avancer', direct: true });
  assert.equal(racine.hasAttribute('data-sens'), false);
}));
