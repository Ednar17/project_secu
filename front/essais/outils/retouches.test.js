// Le compte des retouches à la main : ce qu'un portage doit faire baisser.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';
import { readFileSync } from 'node:fs';

import { compterLesRetouches } from '../../outils/retouches.js';
import { VERSIONS } from '../../outils/terrain.js';

test('ce qui change la page à la main se compte ; une lecture, une comparaison, un commentaire, non', () => {
  const compte = (texte) => compterLesRetouches('a.js', texte).total;
  assert.equal(compte('n.textContent = "x"; n.hidden = !n.hidden; n.style.left = `${x}px`; n.dataset.theme = t;'), 4);
  assert.equal(compte('n.setAttribute("a", "b"); n.classList.toggle("c", oui); n.append(a, b); n.remove();'), 4);
  assert.equal(compte('if (n.textContent === "x") { const v = n.value; }'), 0);
  assert.equal(compte('// n.textContent = "x"\n/* n.append(a) */\nconst a = 1;'), 0);
  assert.equal(compte('titre.lire(); effet(() => {}); liste.push(a); notes.delete(b);'), 0);
  assert.deepEqual(compterLesRetouches('a.js', 'n.hidden = a; m.hidden = b; n.append(c);').detail, { hidden: 2, append: 1 });
});

test('le terrain : le noyau laisse bien moins d’endroits où oublier une mise à jour', () => {
  const [origine, noyau] = ['origine', 'noyau'].map((nom) => compterLesRetouches('app.js',
    readFileSync(path.join(VERSIONS[nom], 'app.js'), 'utf8')).total);
  assert.ok(origine >= 50 && noyau <= 6, `${origine}, ${noyau}`);
});
