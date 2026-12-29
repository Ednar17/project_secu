// Le budget gardé à chaque commit : ce qui se compte exactement, sans navigateur ni chronomètre. Une machine lente ne le fait pas échouer,
// une machine rapide ne le cache pas. Les temps et la mémoire d'un vrai navigateur : node outils/mesurer-budget.js.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';

import { el, liste, nombreDeLecteurs, portee, scene, signal } from '../../noyau/noyau.js';
import { BUDGET } from '../../outils/budget.js';
import { creerFauxDom } from '../../outils/faux-dom.js';
import { ouvrirPage } from '../../outils/ouvrir.js';
import { peser, peserLesModules } from '../../outils/peser.js';
import { encoreLa, ramasser } from '../../outils/ramasser.js';
import { RACINE } from '../../outils/terrain.js';

/** Sous le plafond ; et pas si loin dessous qu'il n'alerterait plus. */
function tenir(obtenu, plafond, quoi) {
  assert.ok(obtenu <= plafond, `${quoi} : ${obtenu}, plafond ${plafond}. Alléger, ou relever le plafond dans outils/budget.js et dire pourquoi (MESURES.md, section 4).`);
  assert.ok(obtenu >= plafond * 0.8, `${quoi} : ${obtenu}, loin sous le plafond ${plafond}. Bonne nouvelle : baisser le plafond, qu'on ne la reperde pas.`);
}

function surUnFauxDom(action) {
  const dom = creerFauxDom();
  const retirer = dom.installer();
  return Promise.resolve().then(() => action(dom)).finally(retirer);
}

const MILLE = Array.from({ length: 1000 }, (_, id) => ({ id, nom: `Ligne ${id}` }));
const ligne = (l) => el('li', { classe: 'ligne' }, [() => l.lire().nom, el('button', { type: 'button', texte: 'Retirer', ecouter: { click() {} } })]);

test('budget : les octets envoyés', () => {
  tenir(peserLesModules('noyau', ['svg.js']).total.epureBrotli, BUDGET.poids.noyau, 'le noyau');
  tenir(peserLesModules('noyau').fichiers['svg.js'].epureBrotli, BUDGET.poids.svg, 'svg.js');
  const exemple = peser(path.join(RACINE, 'exemple'));
  tenir(exemple.epureBrotli, BUDGET.poids.exemple, 'le petit exemple, page et style compris');
  tenir(peser(path.join(RACINE, 'recettes')).epureBrotli, BUDGET.poids.recettes, 'la page des recettes');
  assert.ok(exemple.requetes <= BUDGET.reseau.requetes, `${exemple.requetes} requêtes`);
  assert.ok(exemple.vagues <= BUDGET.reseau.vagues, `${exemple.vagues} vagues`);
});

test('budget : mille lignes, et chaque geste ne fait que son travail', () => surUnFauxDom((dom) => {
  const lignes = signal(MILLE);
  const ul = document.createElement('ul');
  dom.document.body.append(ul);
  const { liberer } = portee(() => {
    const { compte } = dom.compter(() => ul.append(liste(lignes, { cle: (l) => l.id, rendre: ligne })));
    // Une ligne : li, son texte, button, son texte. Et un repère pour toute la liste.
    assert.deepEqual([compte.crees, compte.ecouteurs, compte.attributs], [4001, 1000, 2000]);
  });
  const gestes = [
    ['changer un nom', (l) => l.map((x) => (x.id === 500 ? { ...x, nom: 'Autre' } : x)), { textesChanges: 1 }],
    ['rien de neuf', (l) => [...l], {}],
    ['échanger deux lignes', (l) => l.map((x, r) => (r === 1 ? l[998] : r === 998 ? l[1] : x)), { deplacements: 2 }],
    ['en ajouter une au milieu', (l) => [...l.slice(0, 500), { id: 'neuve', nom: 'Neuve' }, ...l.slice(500)], { crees: 4, attributs: 2 }],
    ['en retirer une', (l) => l.filter((x) => x.id !== 'neuve'), { retraits: 1 }],
    ['tout inverser', (l) => [...l].reverse(), { deplacements: 999 }],
  ];
  for (const [quoi, geste, attendu] of gestes) {
    const { compte } = dom.compter(() => lignes.modifier(geste));
    const { crees, deplacements, retraits, textesChanges, attributs } = compte;
    assert.deepEqual({ crees, deplacements, retraits, textesChanges, attributs },
      { crees: 0, deplacements: 0, retraits: 0, attributs: 0, textesChanges: attendu.crees ? 1 : 0, ...attendu }, quoi);
  }
  liberer();
}));

test('budget : changer une valeur parmi mille ne réveille que ceux qui la lisent', () => surUnFauxDom(() => {
  const valeurs = Array.from({ length: 1000 }, () => signal(0));
  let lectures = 0;
  const { liberer } = portee(() => el('ul', {}, valeurs.map((v) => el('li', { texte: () => {
    lectures += 1;
    return v.lire();
  } }))));
  lectures = 0;
  valeurs[500].ecrire(1);
  assert.equal(lectures, 1);
  liberer();
  assert.deepEqual([...new Set(valeurs.map(nombreDeLecteurs))], [0], 'libérés, plus personne ne lit');
}));

test('budget : cinquante mille mises à jour, mille vues, et rien n’a grossi', () => surUnFauxDom(async (dom) => {
  const compteur = signal(0);
  const place = dom.document.createElement('div');
  dom.document.body.append(place);
  const suivis = [];
  const { valeur: montrer, liberer } = portee(() => scene(place));
  const vue = () => montrer(() => compteur.regarder(), () => el('section', {}, [
    el('p', { texte: compteur }), el('ul', {}, liste(() => [compteur.lire() % 7, 10 + (compteur.lire() % 5)], { rendre: (n) => el('li', { texte: n }) })),
  ]));
  const tourner = (n) => {
    for (let k = 0; k < n; k += 1) {
      compteur.modifier((c) => c + 1);
      if (k % 50 === 0) {
        vue();
        suivis.push(new WeakRef(place.firstChild));
      }
    }
  };
  tourner(1000);
  await ramasser();
  const avant = process.memoryUsage().heapUsed;
  tourner(50000);
  assert.equal(await encoreLa(suivis), 1, 'seule la vue en place est encore en mémoire');
  // Une seule petite chose oubliée à chaque mise à jour (40 octets) pèserait 2 000 Ko. Le tas de Node, lui, varie de 300 d’une fois à l'autre :
  // d'où tant de tours, et un plafond entre les deux.
  const grossi = Math.round((process.memoryUsage().heapUsed - avant) / 1024);
  assert.ok(grossi <= BUDGET.memoire.koOublies, `${grossi} Ko de plus, plafond ${BUDGET.memoire.koOublies}`);
  assert.equal(nombreDeLecteurs(compteur), 2, 'le texte et la liste de la vue en place');
  liberer();
  assert.equal(nombreDeLecteurs(compteur), 0);
}));

test('budget : mille allers et retours dans le petit exemple, et pas un écouteur ni un nœud de plus', async () => {
  const page = await ouvrirPage(path.join(RACINE, 'exemple'));
  try {
    const ecouteurs = () => [page.window, page.document, ...page.document.descendants()]
      .reduce((somme, n) => somme + [...n.ecouteurs.values()].reduce((s, l) => s + l.length, 0), 0);
    const releve = () => [[...page.document.descendants()].length, ecouteurs()];
    const avant = releve();
    for (let k = 0; k < 1000; k += 1) {
      await page.aller('#/aide');
      await page.aller('#/');
    }
    assert.deepEqual([releve(), page.erreurs], [avant, []]);
  } finally {
    page.fermer();
  }
});
