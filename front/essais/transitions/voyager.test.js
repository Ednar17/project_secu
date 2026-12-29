// Le repli de passer.js pour un navigateur qui ne sait pas filmer : l'élément voyage quand même, le changement a toujours lieu.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { creerFauxDom } from '../../outils/faux-dom.js';
import { installerUnFauxEcran } from '../../outils/faux-ecran.js';
import { installerDesPlaces } from '../../outils/faux-passage.js';
import { creerPassage } from '../../transitions/passer.js';
import { creerVoyage } from '../../transitions/voyager.js';

/** Une carte dans une étagère, puis une grande image dans une fiche avec deux paragraphes. */
async function visiter(action, { permis = () => true } = {}) {
  const dom = creerFauxDom({ styles: true });
  const retirer = dom.installer();
  const ecran = installerUnFauxEcran();
  document.visibilityState = 'visible';
  const pages = installerDesPlaces(dom.Element, window);
  const creer = (nom, texte, ...place) => {
    const noeud = document.createElement(nom);
    noeud.append(...(texte === '' ? [] : [texte]));
    pages.placer(noeud, ...place);
    return noeud;
  };
  const vue = creer('main', '', 0, 0, 800, 800);
  document.body.append(vue);
  const carte = creer('img', '', 100, 500, 100, 60);
  vue.append(carte);
  const image = creer('img', '', 0, 100, 400, 240);
  const cadre = creer('figure', '', 0, 100, 400, 300);
  const [legende, texte, loin] = [creer('figcaption', 'légende', 0, 340), creer('p', 'texte', 0, 400), creer('p', 'loin', 0, 4000)];
  cadre.append(image, legende);
  const changer = () => vue.replaceChildren(cadre, texte, loin);
  const partages = [{ nom: 'image', avant: carte, apres: () => image }];
  const qui = (element) => element.textContent || element.nodeName.toLowerCase();
  const partis = () => pages.animations.map(({ element, images }) => [qui(element), images[0]]);
  const passer = creerPassage({ permis, repli: creerVoyage(() => vue) });
  try {
    await action({ passer, vue, carte, image, texte, changer, partages, partis, ...pages });
  } finally {
    ecran.retirer();
    retirer();
  }
}

test('l’image part de la carte, à sa taille ; le reste apparaît autour, sans pâlir son cadre, et ce qui est loin ne coûte rien', () => visiter(async ({ passer, changer, partages, partis, animations }) => {
  await passer(changer, { partages });
  assert.deepEqual(partis(), [
    ['légende', { opacity: 0, translate: '0px 0px' }], ['texte', { opacity: 0, translate: '0px 0px' }],
    ['img', { translate: '-50px 310px', scale: '0.25' }],
  ]);
  assert.deepEqual(animations.at(-1).images[1], { translate: '0px 0px', scale: '1' });
}));

test('le sens : le décor vient de la droite pour avancer, de la gauche pour revenir, et l’inverse en arabe', async () => {
  const cas = [['avancer', 'ltr', '32px 0px'], ['revenir', 'ltr', '-32px 0px'], ['avancer', 'rtl', '-32px 0px'], ['revenir', 'rtl', '32px 0px']];
  for (const [sens, dir, elan] of cas) {
    await visiter(async ({ passer, changer, partis }) => {
      document.documentElement.setAttribute('dir', dir);
      await passer(changer, { sens });
      assert.equal(partis().find(([nom]) => nom === 'texte')[1].translate, elan, `${sens} ${dir}`);
    });
  }
});

test('le partage « vue » désigne la boîte, et ne voyage pas lui-même', () => visiter(async ({ passer, vue, texte, changer, partis }) => {
  await passer(changer, { partages: [{ nom: 'vue', avant: vue, apres: () => texte }] });
  assert.deepEqual(partis(), [], 'ce paragraphe ne contient rien à faire apparaître');
}));

test('une place manque : l’image apparaît sur place ; elle n’arrive nulle part : rien', () => visiter(async ({ passer, image, changer, partis }) => {
  await passer(changer, { partages: [{ nom: 'image', avant: null, apres: () => image }, { nom: 'autre', apres: () => null }, { nom: 'pied' }] });
  assert.deepEqual(partis().at(-1), ['img', { opacity: 0 }]);
}));

test('un second passage en plein voyage : il repart de l’endroit où l’on voit l’image, et l’ancien trajet est annulé', () => visiter(async ({ passer, carte, image, vue, changer, partages, partis, animations }) => {
  await passer(changer, { partages });
  const trajet = animations.at(-1);
  trajet.decalage = [0, 200];
  await passer(() => vue.replaceChildren(carte), { partages: [{ nom: 'image', avant: image, apres: () => carte }] });
  assert.ok(animations.slice(0, 3).every((a) => a.annulee));
  assert.deepEqual(partis().at(-1), ['img', { translate: '50px -110px', scale: '4' }]);
}));

test('deux passages d’affilée : tous deux ont lieu, dans l’ordre, et seul le dernier est animé', () => visiter(async ({ passer, vue, carte, changer, partages, animations }) => {
  const faits = [];
  await Promise.all([
    passer(() => {
      faits.push('un');
      changer();
    }, { partages }),
    passer(() => {
      faits.push('deux');
      vue.replaceChildren(carte);
    }),
  ]);
  assert.deepEqual([faits, animations.map((a) => a.element === carte)], [['un', 'deux'], [true]]);
}));

test('mouvement refusé, page cachée, « direct », navigateur sans animations : le changement a lieu, rien ne bouge', async () => {
  for (const cas of ['refus', 'cachée', 'direct', 'ancien']) {
    await visiter(async ({ passer, vue, changer, partages, animations }) => {
      if (cas === 'cachée') {
        document.visibilityState = 'hidden';
      } else if (cas === 'ancien') {
        delete Element.prototype.animate;
      }
      const promesse = passer(changer, { partages, direct: cas === 'direct' });
      assert.equal(vue.children.length, 3, `${cas} : tout de suite`);
      await promesse;
      assert.equal(animations.length, 0, cas);
    }, { permis: () => cas !== 'refus' });
  }
});

test('une faute dans le changement revient à l’appelant ; une faute dans le décor, non, puisque la page a changé', () => visiter(async ({ passer, vue, changer }) => {
  await assert.rejects(passer(() => {
    throw new Error('vue impossible');
  }), /vue impossible/);
  const dites = [];
  const avant = console.error;
  console.error = (erreur) => dites.push(erreur.message);
  try {
    await passer(changer, { partages: [{ nom: 'image', apres: () => {
      throw new Error('introuvable');
    } }] });
  } finally {
    console.error = avant;
  }
  assert.deepEqual([dites, vue.children.length], [['introuvable'], 3]);
}));
