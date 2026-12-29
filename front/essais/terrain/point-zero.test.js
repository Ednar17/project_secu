// Le point zéro doit être le même site : même page, même politique, mêmes fichiers, à trois gestes près (el() partagé,
// modules annoncés, et la livraison compressée, éprouvée à part).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import path from 'node:path';

import { balisesDe, grapheDuPremierAffichage } from '../../outils/graphe.js';
import { VERSIONS } from '../../outils/terrain.js';
import { visiter } from './visite.js';

const lire = (version, nom) => readFileSync(path.join(VERSIONS[version], nom), 'utf8');

test('la même page à chaque étape, et exactement le même travail demandé au navigateur', async () => {
  const origine = await visiter('origine');
  const pointZero = await visiter('point-zero');
  assert.deepEqual([origine.fiches, origine.rideaux], [43, 3], 'la visite voit tout le site');
  assert.deepEqual(origine.erreurs, []);
  assert.deepEqual(pointZero, origine);
});

test('la page annonce tous ses modules : une seule vague après elle', () => {
  const graphe = grapheDuPremierAffichage(VERSIONS['point-zero']);
  assert.equal(Math.max(...graphe.map((f) => f.vague)), 1);
  const modules = graphe.filter((f) => f.role === 'module').map((f) => f.nom);
  const cites = balisesDe(lire('point-zero', 'index.html')).filter(([, role]) => role === 'module').map(([a]) => a);
  assert.deepEqual([...cites].sort(), [...modules].sort(), 'ni module oublié, ni module annoncé pour rien');
});

test('rien d’autre n’a changé : mêmes fichiers, même politique de sécurité', () => {
  const politique = (html) => /http-equiv="Content-Security-Policy" content="([^"]*)"/.exec(html)[1];
  assert.equal(politique(lire('point-zero', 'index.html')), politique(lire('origine', 'index.html')));
  assert.deepEqual(readdirSync(VERSIONS['point-zero']).sort(), [...readdirSync(VERSIONS.origine), 'el.js'].sort());
  for (const nom of readdirSync(VERSIONS.origine).filter((n) => n !== 'app.js' && n !== 'index.html')) {
    assert.equal(lire('point-zero', nom), lire('origine', nom), nom);
  }
  // app.js : la fonction el() est partie dans el.js, et rien d'autre.
  const origine = lire('origine', 'app.js');
  const debut = origine.indexOf('/**\n * Crée un élément.');
  const fin = origine.indexOf('function nouvelIdentifiant');
  assert.equal(lire('point-zero', 'app.js'), (origine.slice(0, debut) + origine.slice(fin))
    .replace("import { controlerAttribut } from './attributs.js';", "import { el } from './el.js';"));
  assert.ok(lire('point-zero', 'el.js').endsWith(origine.slice(debut, fin).trimEnd()
    .replace('function el(', 'export function el(') + '\n'));
});
