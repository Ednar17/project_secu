// Le clavier dans le petit exemple et le glossaire : le focus ne se perd pas, et un mot s'ouvre partout où il est écrit.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';

import { creerPinceau } from '../../outils/faux-pinceau.js';
import { ouvrirPage } from '../../outils/ouvrir.js';
import { RACINE } from '../../outils/terrain.js';

test('le petit exemple : une ligne qui part avec le focus le passe à sa voisine, puis au titre', async () => {
  const { document, declencher, erreurs, fermer } = await ouvrirPage(path.join(RACINE, 'exemple'));
  try {
    const bouton = (nom) => document.querySelector(`button[aria-label="Retirer ${nom}"]`);
    const retirer = async (nom) => {
      bouton(nom).focus();
      await declencher(bouton(nom), 'click');
    };
    await retirer('Café');
    assert.equal(document.activeElement, bouton('Olives'), 'la suivante');
    await retirer('Olives');
    assert.equal(document.activeElement, bouton('Pain'), 'sinon celle d’avant');
    await retirer('Pain');
    assert.equal(document.activeElement, document.querySelector('h1'), 'sinon le titre');
    assert.deepEqual(erreurs, []);
  } finally {
    fermer();
  }
});

test('le petit exemple : cocher une ligne quand on cache ce qui est pris garde aussi le focus ; ailleurs, il ne bouge pas', async () => {
  const { document, declencher, fermer } = await ouvrirPage(path.join(RACINE, 'exemple'));
  try {
    const boites = () => document.querySelectorAll('.achat input');
    const cocher = async (boite) => {
      boite.checked = true;
      await declencher(boite, 'change');
    };
    const [pain, , olives] = boites();
    olives.focus();
    await cocher(olives);
    assert.equal(document.activeElement, olives, 'la ligne reste : le focus aussi');
    olives.checked = false;
    await declencher(olives, 'change');
    await cocher(document.querySelector('.filtre input'));
    pain.focus();
    await cocher(pain);
    assert.deepEqual([boites().length, document.activeElement === olives], [1, true]);
    // Un geste fait sans le focus (un lecteur d'écran, un doigt sur Safari) ne le déplace pas.
    document.querySelector('#nom').focus();
    await cocher(olives);
    assert.equal(document.activeElement, document.querySelector('#nom'));
  } finally {
    fermer();
  }
});

test('le petit exemple : le titre du document suit la page', async () => {
  const { document, aller, fermer } = await ouvrirPage(path.join(RACINE, 'exemple'));
  try {
    assert.equal(document.title, 'Mes courses');
    await aller('#/aide');
    assert.equal(document.title, 'Aide · Mes courses');
  } finally {
    fermer();
  }
});

test('glossaire : un mot dans l’étiquette d’un champ s’ouvre au toucher, le champ ne lui prend pas le focus', async () => {
  const page = await ouvrirPage(path.join(RACINE, 'recettes'), { styles: true, avecEcran: true, creerPinceau });
  try {
    const mot = page.document.querySelector('label [data-mot]');
    mot.getBoundingClientRect = () => ({ left: 0, top: 0, bottom: 20, width: 40 });
    const clic = await page.declencher(mot, 'click');
    // Dans un navigateur, un clic dans une étiquette est rejoué sur son champ, sauf s'il est retenu.
    assert.deepEqual([clic.defaultPrevented, page.document.getElementById('bulle').hidden], [true, false]);
  } finally {
    page.fermer();
  }
});
