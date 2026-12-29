// Le compteur contre le relevé de départ : MESURES.md (section 1) donne le travail demandé par le site d'origine, relevé avec un autre outil,
// qui n'a pas été gardé. Retrouver les mêmes nombres avec celui-ci dit que l'un et l'autre comptent la même chose.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  FRAPPES, TRIS, VERSIONS, deplacementsMinimaux, ouvrirSite, titresAffiches,
} from '../../outils/terrain.js';

test('le site d’origine demande bien le travail relevé par l’étude', async () => {
  const site = await ouvrirSite(VERSIONS.origine);

  // Deux vues, en éléments, textes et écouteurs. (Les attributs diffèrent de deux : l'étude ne comptait pas
  // ceux que le changement de page pose hors de la vue, le lien actif et la classe d'arrivée.)
  for (const [ancre, attendu] of [['#/catalogue', [836, 424, 36]], ['#/methode', [58, 31, 1]]]) {
    const { compte } = await site.compter(() => site.aller(ancre));
    assert.deepEqual([compte.elements, compte.textes, compte.ecouteurs], attendu, ancre);
  }

  // Cinq tris, puis huit frappes.
  await site.aller('#/catalogue');
  const tris = [];
  for (const tri of TRIS) {
    const avant = titresAffiches(site);
    const { compte } = await site.compter(() => site.choisir('tri', tri));
    tris.push([tri, compte.crees, compte.attributs, deplacementsMinimaux(avant, titresAffiches(site))]);
  }
  assert.deepEqual(tris, [['critiques', 1087, 795, 8], ['recent', 1087, 795, 33], ['ancien', 1087, 795, 39],
    ['titre', 1087, 795, 33], ['note', 1087, 795, 17]]);
  const frappes = [];
  for (const texte of FRAPPES) {
    const { compte } = await site.compter(() => site.saisir('input[type="search"]', texte));
    frappes.push(compte.crees);
  }
  assert.deepEqual(frappes, [1063, 295, 24, 24, 24, 295, 1063, 1087]);
  assert.deepEqual(site.erreurs, []);
  site.fermer();
});
