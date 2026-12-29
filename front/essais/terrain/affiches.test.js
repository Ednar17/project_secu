// Porter les affiches du site de critiques sur graphique/hasard.js : les mêmes tirages, donc les mêmes affiches, une par une.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { empreinte, hasard, rangDe } from '../../graphique/hasard.js';
import * as site from '../../terrain/critiques-origine/site/vignette.js';

test('les affiches : tirées par notre module, elles restent celles du site', () => {
  const { entier, choix } = hasard(82);
  const morceaux = ['Le ', 'été', '’', ' : ', '千と千尋', '😀', 'Alien', '\u0000', ' ', 'z', 'ﬁ', '3'];
  const titres = ['', 'Parasite', 'Le Voyage de Chihiro', ...Array.from({ length: 3000 }, () => Array.from({ length: entier(1, 9) },
    () => choix(morceaux)).join(''))];
  for (const titre of titres) {
    const tirage = (sel, n) => rangDe(`${titre}\u0000${sel}`, n);
    const teinte = Math.round(tirage('teinte', 360) / site.PAS_DE_TEINTE) % site.NOMBRE_DE_TEINTES;
    assert.deepEqual([empreinte(titre), `teinte-${teinte}`, `ecart-${tirage('ecart', site.ECARTS.length)}`,
      `compo-${tirage('composition', site.COMPOSITIONS)}`, `pos-${tirage('position', site.POSITIONS)}`,
      `tour-${tirage('orientation', site.ORIENTATIONS)}`], [site.empreinte(titre), ...site.classesDAffiche(titre).slice(0, 5)], titre);
  }
});
