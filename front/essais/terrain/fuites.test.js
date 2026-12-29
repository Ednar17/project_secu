// Cent changements de vue, puis le ramasse-miettes : que reste-t-il en mémoire des pages quittées ? Le budget de l'étude dit
// « rien ». On suit chaque nœud de chaque page par une référence faible, qui ne le retient pas.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { encoreLa } from '../../outils/ramasser.js';
import { VERSIONS, ouvrirSite } from '../../outils/terrain.js';

/** Quelques gestes sur la page ouverte, pour que ses effets, sa réserve et ses écouteurs aient vraiment servi. */
async function seServir(site) {
  if (site.un('#filtre-texte') !== null) {
    await site.choisir('tri', 'titre');
    await site.saisir('#filtre-texte', 'zzzz');
    await site.saisir('#filtre-texte', '');
    await site.choisir('tri', 'note');
  }
  if (site.un('textarea') !== null) {
    await site.declencher(site.un('form'), 'submit');
    await site.saisir('textarea', 'Quelques mots.');
  }
  for (const rideau of site.tous('.divulgache-bouton')) {
    await site.declencher(rideau, 'click');
  }
}

/** Fait cent changements de vue ; rend combien de nœuds de pages quittées ont été suivis, et combien restent. */
async function chercher(version, { retenir = () => {} } = {}) {
  const site = await ouvrirSite(VERSIONS[version]);
  const suivis = [];
  await site.aller('#/catalogue');
  const fiches = site.tous('.grille a').map((a) => a.getAttribute('href'));
  for (let i = 0; i < 25; i += 1) {
    for (const adresse of ['#/catalogue', fiches[i], '#/methode', '#/']) {
      await site.aller(adresse);
      await seServir(site);
      suivis.push(...[...site.vue.descendants()].map((noeud) => new WeakRef(noeud)));
      retenir(site, adresse);
    }
  }
  const dernierePage = [...site.vue.descendants()].length;
  const restent = await encoreLa(suivis);
  site.fermer();
  return { suivis: suivis.length - dernierePage, oublies: restent - dernierePage };
}

test('cent changements de vue : aucun nœud des pages quittées ne reste en mémoire', async () => {
  for (const version of Object.keys(VERSIONS)) {
    const { suivis, oublies } = await chercher(version);
    assert.ok(suivis > 50_000, `${version} : ${suivis} nœuds suivis`);
    assert.equal(oublies, 0, version);
  }
});

test('le témoin : un seul mot retenu quelque part garde toute sa page, et l’essai le voit', async () => {
  let garde = null;
  const { oublies } = await chercher('noyau', { retenir: (site, adresse) => {
    if (garde === null && adresse === '#/methode') {
      garde = [...site.vue.descendants()].find((noeud) => noeud.nodeName === '#text');
    }
  } });
  assert.ok(garde !== null && oublies > 50, `${oublies} nœuds retenus par un mot`);
});
