// Le petit exemple fait ce que COMMENT-CA-MARCHE.md en dit, sur sa vraie page.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';

import { ouvrirPage } from '../../outils/ouvrir.js';
import { RACINE } from '../../outils/terrain.js';

test('le petit exemple : ajouter, cocher, cacher, retirer, changer de page, et rien de plus que le nécessaire', async () => {
  const { document, compter, declencher, aller, erreurs, fermer } = await ouvrirPage(path.join(RACINE, 'exemple'));
  try {
    const un = (selecteur) => document.querySelector(selecteur);
    const noms = () => document.querySelectorAll('.achat').map((li) => li.querySelector('label').textContent);
    const reste = () => un('[role="status"]').textContent;
    const cocher = (case_, coche) => {
      case_.checked = coche;
      return declencher(case_, 'change');
    };
    assert.deepEqual([noms(), reste()], [['Pain', 'Café', 'Olives'], 'Reste à prendre : 2']);
    assert.equal(un('nav a[aria-current="page"]').textContent, 'Mes courses');

    // Ajouter : un seul li naît, les autres ne bougent pas, et le champ se vide.
    const champ = un('#nom');
    assert.equal(un('form button').disabled, true);
    champ.value = ' Citrons ';
    await declencher(champ, 'input');
    assert.equal(un('form button').disabled, false);
    const { compte } = await compter(() => declencher(un('form'), 'submit'));
    assert.deepEqual([noms(), champ.value, reste()], [['Pain', 'Café', 'Olives', 'Citrons'], '', 'Reste à prendre : 3']);
    assert.deepEqual([compte.elements, compte.deplacements, compte.retraits], [4, 0, 0], 'li, label, case, bouton');
    await declencher(un('form'), 'submit');
    assert.equal(noms().length, 4, 'un envoi vide n’ajoute rien');

    // Cocher : aucun nœud ne naît ; cacher ce qui est pris n’enlève que ces lignes.
    const premiere = un('.achat');
    const coche = await compter(() => cocher(premiere.querySelector('input'), true));
    assert.deepEqual([coche.compte.crees, premiere.className, reste()], [0, 'achat pris', 'Reste à prendre : 2']);
    await cocher(un('.filtre input'), true);
    assert.deepEqual(noms(), ['Olives', 'Citrons']);

    // Retirer les deux dernières : la phrase « Rien à afficher » apparaît.
    for (const nom of ['Olives', 'Citrons']) {
      await declencher(un(`button[aria-label="Retirer ${nom}"]`), 'click');
    }
    assert.deepEqual([noms(), un('.vide').textContent, reste()], [[], 'Rien à afficher.', 'Tout est pris.']);

    // Changer de page et revenir : le titre prend le focus, la liste a gardé son état.
    await aller('#/aide');
    assert.deepEqual([un('h1').textContent, document.activeElement], ['Aide', un('h1')]);
    assert.equal(un('nav a[aria-current="page"]').textContent, 'Aide');
    await aller('#/');
    await cocher(un('.filtre input'), false);
    assert.deepEqual([noms(), document.activeElement], [['Pain', 'Café'], un('h1')]);
    assert.deepEqual(erreurs, []);
  } finally {
    fermer();
  }
});
