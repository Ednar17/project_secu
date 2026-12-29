// Essais de l'échantillon figé (donnees/echantillon/oeuvres.jsonl), celui que le site sert tant que le catalogue n'est pas construit :
// assez varié pour que chaque vue ait de quoi montrer, et passé par les mêmes gardes que le reste.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, statSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { GENRES } from '../outils/catalogue/genres.js';
import { chargerLeCatalogue } from '../serveur/catalogue.js';
import { NOM_MAX, SCORE_MAX, TITRE_MAX, identifiantDe, identifiantWikidata, texteExterne } from '../site/externe.js';
import { FORMES } from '../site/listes.js';

const FICHIER = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'donnees', 'echantillon', 'oeuvres.jsonl');
const oeuvres = readFileSync(FICHIER, 'utf8').split('\n').filter((l) => l !== '').map((l) => JSON.parse(l));

test('l’échantillon est petit, sans doublon, et de quoi remplir chaque vue', async () => {
  assert.ok(statSync(FICHIER).size < 400 * 1024);
  assert.equal(new Set(oeuvres.map((o) => o.q)).size, oeuvres.length);
  const { catalogue, message } = await chargerLeCatalogue({ dossier: path.join(path.dirname(FICHIER), 'absent') });
  const etat = catalogue.etat();
  assert.match(message, /échantillon/);
  assert.deepEqual([etat.echantillon, etat.films + etat.series], [true, oeuvres.length]);
  assert.ok(etat.films >= 100 && etat.series >= 50 && etat.avecNote >= 100, JSON.stringify(etat).slice(0, 120));
  const accueil = await catalogue.accueil(0);
  assert.ok(accueil.vedette !== null && ['films', 'series', 'mieuxNotees', 'desaccords'].every((r) => accueil[r].length >= 6));
  for (const [type, formes] of Object.entries(FORMES)) {
    for (const forme of Object.keys(formes)) {
      assert.ok(oeuvres.some((o) => o.type === type && o.formes.includes(forme)), `${type} ${forme}`);
    }
  }
});

test('chaque texte de l’échantillon est passé par les gardes, et chaque œuvre a la même forme', () => {
  const net = (texte, max) => assert.equal(texteExterne(texte, max), texte);
  const cles = Object.keys(oeuvres[0]).join();
  for (const o of oeuvres) {
    assert.equal(Object.keys(o).join(), cles, o.q);
    assert.equal(identifiantWikidata(o.q), o.q);
    [o.titre, o.original, o.autre].filter((t) => t !== null).forEach((t) => net(t, TITRE_MAX));
    [...o.par, ...o.pays].forEach((t) => net(t, NOM_MAX));
    assert.ok(o.genres.every((g) => GENRES.includes(g)));
    for (const s of o.scores) {
      net(s.note, SCORE_MAX);
      assert.ok(s.source === null || !/^Q[0-9]+$/.test(s.source), `${o.q} : une source sans nom`);
    }
    for (const site of ['imdb', 'tmdb', 'trakt']) {
      assert.ok(o[site] === null || identifiantDe(site, o[site]) === o[site], `${o.q} ${site}`);
    }
  }
  assert.ok(oeuvres.filter((o) => o.par.length > 0).length > oeuvres.length * 0.7, 'des noms de réalisation et de création');
});
