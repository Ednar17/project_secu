// La pesée contre le relevé de départ (MESURES.md, section 1) : même site, mêmes fichiers. Les commentaires de la copie ont été
// retouchés depuis, d'où quelques octets d'écart avec le relevé.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

import { grapheDuPremierAffichage } from '../../outils/graphe.js';
import { peser } from '../../outils/peser.js';
import { VERSIONS } from '../../outils/terrain.js';

test('le graphe du premier affichage : chaque fichier une fois, à la vague où il est découvert', () => {
  const graphe = grapheDuPremierAffichage(VERSIONS.origine);
  assert.deepEqual(graphe.map((f) => [f.vague, f.nom]), [
    [0, 'index.html'], [1, 'icone.svg'], [1, 'styles.css'], [1, 'app.js'], [2, 'attributs.js'], [2, 'source.js'],
    [2, 'notes.js'], [2, 'vignette.js'], [3, 'catalogue.js'], [3, 'exemples.js'], [3, 'regles.js'],
  ]);
});

test('le site d’origine pèse ce que dit l’étude', () => {
  const p = peser(VERSIONS.origine);
  assert.deepEqual([p.requetes, p.vagues, p.brut, p.gzip, p.brotli], [11, 3, 250033, 73993, 65264]);
  // Épuré, le JavaScript tombe à une vingtaine d'octets des chiffres du relevé : un message raccourci.
  assert.deepEqual([p.js.epure, p.js.epureBrotli], [102049, 31981]);
  // En un fichier, l'étude mettait les modules bout à bout (29 275) ; ici ils sont vraiment assemblés, et ils tournent.
  assert.equal(p.js.unSeulFichierBrotli, 29298);
  // Le CSS, non : l'étude resserrait aussi les espaces autour des signes. Nous n'y touchons pas (un espace compte dans
  // « a :hover » ou « 1px + 2px »), pour 178 octets de plus une fois compressé.
  assert.equal(p.epureBrotli, 47770);
  assert.ok(p.epureBrotli - 47611 < 200);
});

test('une page à deux scripts ne se livre pas en un seul fichier : l’outil ne donne pas de chiffre', () => {
  const site = mkdtempSync(path.join(tmpdir(), 'peser-'));
  try {
    writeFileSync(path.join(site, 'index.html'), '<!doctype html>\n<script type="module" src="a.js"></script>\n<script type="module" src="b.js"></script>\n');
    writeFileSync(path.join(site, 'a.js'), 'export const a = 1;\n');
    writeFileSync(path.join(site, 'b.js'), 'export const b = 2;\n');
    const { js } = peser(site);
    assert.deepEqual([js.fichiers, js.unSeulFichierBrotli], [2, null]);
  } finally {
    rmSync(site, { recursive: true, force: true });
  }
});
