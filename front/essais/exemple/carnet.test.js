// La page « Où partir ? », ouverte sans navigateur : elle se monte, trie, ouvre une fiche et la referme, sans une erreur.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';

import { installerDesPlaces } from '../../outils/faux-passage.js';
import { ouvrirPage } from '../../outils/ouvrir.js';
import { RACINE } from '../../outils/terrain.js';

test('le carnet s’ouvre, trie les lieux, déplie une fiche et la replie', async () => {
  const page = await ouvrirPage(path.join(RACINE, 'exemple'), { fichier: 'carnet.html', avecEcran: true, styles: true });
  const { document, window, declencher, erreurs } = page;
  installerDesPlaces(page.Element, window);
  try {
    const montres = () => [...document.querySelectorAll('.carnet-lieu')].filter((c) => !c.parentNode.hasAttribute('hidden')).length;
    assert.equal(montres(), 6);
    const [, mer] = document.querySelectorAll('#envies input');
    await declencher(mer, 'change');
    assert.equal(montres(), 2);
    assert.equal(document.getElementById('compte').textContent, '2 lieux');

    const fiche = document.getElementById('fiche');
    Object.assign(fiche, { open: false, getAnimations: () => [], showModal: () => {
      fiche.open = true;
    }, close: () => {
      fiche.open = false;
    } });
    const [carte] = document.querySelectorAll('.carnet-lieu');
    await declencher(carte, 'click');
    assert.deepEqual([fiche.open, document.getElementById('fiche-titre').textContent, carte.hasAttribute('data-depliee')], [true, 'La baie', true]);
    await declencher(document.getElementById('mouvement'), 'click');
    await declencher(fiche.querySelector('.bouton'), 'click');
    assert.deepEqual([fiche.open, carte.hasAttribute('data-depliee')], [false, false]);
    await declencher(document.getElementById('theme'), 'click');
    assert.equal(document.documentElement.getAttribute('data-theme'), 'clair');
    for (const li of document.querySelectorAll('.defile li')) {
      assert.ok(li.getAttribute('data-nom'), 'chaque point du défilé a un nom');
    }
    assert.deepEqual(erreurs, []);
  } finally {
    page.fermer();
  }
});

test('le carnet : la même politique de sécurité que les autres pages, et la feuille du passage entre pages en premier', () => {
  const lire = (nom) => readFileSync(path.join(RACINE, 'exemple', nom), 'utf8');
  const politique = (html) => /Content-Security-Policy" content="([^"]+)"/.exec(html)[1];
  assert.equal(politique(lire('carnet.html')), politique(lire('mouvements.html')));
  assert.match(/<(?:link rel="stylesheet"|script|style)[^>]*>/.exec(lire('carnet.html'))[0], /entre-pages\.css/);
});
