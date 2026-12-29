// La page des recettes, en entier et sans navigateur : son index.html, son script, un écran et des pinceaux imités.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';

import { creerPinceau } from '../../outils/faux-pinceau.js';
import { ouvrirPage } from '../../outils/ouvrir.js';
import { RACINE } from '../../outils/terrain.js';
import { paysage } from '../../recettes/paysage.js';

const COULEURS = { haut: '#0b1030', bas: '#e8a27c', terre: '#101a24', etoile: '#fff6e0' };

/** Ouvre la page, donne une taille aux toiles, et la referme quoi qu'il arrive. */
async function visiter(action) {
  const page = await ouvrirPage(path.join(RACINE, 'recettes'), { styles: true, avecEcran: true, creerPinceau });
  try {
    const { ecran, document } = page;
    const dans = (id) => document.getElementById(id);
    ecran.styler(document.documentElement, { '--accent': 'rgb(11, 106, 117)' });
    for (const id of ['toile', 'paysage', 'couleurs']) {
      ecran.mesurer(dans(id), 600, 300);
    }
    const saisir = async (id, valeur) => {
      dans(id).value = valeur;
      await page.declencher(dans(id), 'input');
    };
    await action({ ...page, dans, saisir });
    assert.deepEqual(page.erreurs, []);
  } finally {
    page.ecran.montrer(page.document.getElementById('toile'), false);
    page.ecran.passer(2);
    page.fermer();
  }
}

test('la page des recettes : une boucle, qui ne tourne que si l’on regarde le pendule et que le mouvement est permis', () => visiter(
  async ({ ecran, dans, declencher }) => {
    const images = () => Number(dans('images').textContent);
    assert.deepEqual([ecran.demandes(), dans('toile').releve.ordres.length], [0, 0], 'pas encore sous les yeux : rien ne tourne');
    ecran.montrer(dans('toile'));
    assert.equal(ecran.demandes(), 1);
    ecran.passer(30);
    assert.equal(images(), 30);
    assert.match(dans('instrument').querySelector('svg').getAttribute('aria-label'), /^Angle du fil : -?\d+°$/);
    await declencher(dans('marche'), 'click');
    ecran.passer(1);
    assert.deepEqual([dans('marche').textContent, ecran.demandes(), images()], ['Reprendre', 0, 30]);
    await declencher(dans('marche'), 'click');
    ecran.passer(5);
    ecran.montrer(dans('toile'), false);
    ecran.passer(1);
    assert.deepEqual([ecran.demandes(), images()], [0, 35], 'dans l’autre onglet, tout dort');
  }));

test('la page des recettes : la même graine rend le même paysage, au trait près', () => visiter(async ({ ecran, dans, saisir }) => {
  const { releve } = dans('paysage');
  const relever = () => {
    const vue = releve.empreinte();
    releve.ordres.length = 0;
    return vue;
  };
  ecran.montrer(dans('paysage'));
  relever();
  const vues = [];
  for (const graine of ['7', '8', '7', '', '8']) {
    await saisir('graine', graine);
    ecran.passer(1);
    vues.push(relever());
  }
  const [sept, huit, encoreSept, vide, encoreHuit] = vues;
  assert.deepEqual([encoreSept, encoreHuit, sept === huit], [sept, huit, false]);
  assert.equal(vide, creerPinceau().empreinte(), 'un champ vidé ne change rien');
}));

test('paysage : son empreinte ne bouge pas d’une version à l’autre', () => {
  const { pinceau, ordres, empreinte } = creerPinceau();
  paysage(pinceau, 600, 300, { graine: 2026, ...COULEURS });
  // Relevée le 22 décembre 2026, après l'avoir regardé à l'écran. Si elle change, tous les paysages changent : c'est à décider,
  // pas à découvrir.
  assert.deepEqual([ordres.length, empreinte()], [1599, 4049134789]);
});

test('la page des recettes : l’aiguille rejoint la demande, et les couleurs se repeignent', () => visiter(async ({ ecran, dans, saisir }) => {
  const lue = () => dans('ressort').querySelector('.cadran-valeur').textContent;
  assert.equal(lue(), '20');
  await saisir('demande', '80');
  ecran.passer(6);
  assert.ok(Number(lue()) > 20 && Number(lue()) < 80, `en route : ${lue()}`);
  ecran.passer(400);
  assert.deepEqual([lue(), ecran.demandes()], ['80', 0]);
  ecran.montrer(dans('couleurs'));
  const { ordres } = dans('couleurs').releve;
  const nombres = () => ordres.filter(([nom]) => nom === 'fillText').map(([, texte]) => texte);
  const avant = nombres();
  assert.equal(avant.length, 14);
  ordres.length = 0;
  await saisir('couleur-a', '#ff0000');
  ecran.passer(1);
  assert.equal(nombres().length, 14);
  assert.notDeepEqual(nombres(), avant);
}));
