// La page des mouvements, ouverte pour de vrai : chaque vignette se monte, se rejoue, et tient ce que demande CONVENTIONS-MOUVEMENT.md.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';

import { installerDesPlaces } from '../../outils/faux-passage.js';
import { ouvrirPage } from '../../outils/ouvrir.js';
import { RACINE } from '../../outils/terrain.js';

test('la page des mouvements s’ouvre, règle le thème et le mouvement, et rejoue chaque vignette sans erreur', async () => {
  globalThis.CSS = { supports: () => false };
  const page = await ouvrirPage(path.join(RACINE, 'exemple'), { fichier: 'mouvements.html', avecEcran: true, styles: true });
  const { document, window, declencher, erreurs } = page;
  installerDesPlaces(page.Element, window);
  page.Element.prototype.getAnimations = () => [];
  try {
    const racine = document.documentElement;
    const lire = () => ['data-theme', 'data-mouvement'].map((nom) => racine.getAttribute(nom));
    assert.deepEqual(lire(), ['sombre', 'oui']);
    await declencher(document.getElementById('theme'), 'click');
    await declencher(document.getElementById('mouvement'), 'click');
    assert.deepEqual(lire(), ['clair', 'non']);
    assert.equal(document.getElementById('mouvement').getAttribute('aria-pressed'), 'true');

    assert.equal(document.getElementById('ralenti').disabled, true, 'rien à ralentir quand rien ne bouge');
    assert.ok(document.querySelectorAll('.ne-sait-pas').length > 0, 'la page dit ce que ce navigateur ne sait pas');

    const vignettes = [...document.querySelectorAll('.vignette')];
    const noms = vignettes.map((v) => v.id);
    assert.equal(new Set(noms).size, noms.length, 'chaque nom est unique');
    for (const vignette of vignettes) {
      assert.match(vignette.id, /^[a-z]+(-[a-z]+)*$/);
      assert.equal(vignette.querySelectorAll('.panneau-contenu li').length, 3, `${vignette.id} : trois lignes`);
      const rejouer = vignette.querySelector('.rejouer');
      if (rejouer === null) {
        assert.ok(vignette.querySelector('.scene a[href]'), `${vignette.id} : rien à rejouer, il faut un lien à suivre`);
      } else {
        await declencher(rejouer, 'click');
      }
    }
    assert.deepEqual(erreurs, []);
  } finally {
    page.fermer();
    delete globalThis.CSS;
  }
});

test('entre deux pages : la feuille qui le demande est la première de l’en-tête, sinon un réseau lent le fait disparaître', () => {
  const dossier = path.join(RACINE, 'exemple');
  for (const nom of ['mouvements.html', ...readdirSync(path.join(dossier, 'lieux')).map((n) => `lieux/${n}`)]) {
    const [premier] = /<(?:link rel="stylesheet"|script|style)[^>]*>/.exec(readFileSync(path.join(dossier, nom), 'utf8'));
    assert.match(premier, /transitions\/entre-pages\.css"/, nom);
  }
});
