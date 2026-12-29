// Essais du nom du site : il s'écrit une seule fois, dans site/reglages.js, et tout ce qui le montre l'y prend. Ils tiennent encore quand
// on change ce nom. (Son arrivée à l'écran, dans le bandeau et les onglets, est essayée par tests/rendu.test.js.)
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import * as reglages from '../site/reglages.js';

const RACINE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const { SITE } = reglages;

/** Tous les fichiers d'un dossier, sous-dossiers compris. */
function tous(dossier) {
  return readdirSync(dossier, { withFileTypes: true }).flatMap((f) => (f.isDirectory() ? tous(path.join(dossier, f.name)) : [path.join(dossier, f.name)]));
}

/** Combien de fois un texte écrit le nom du site : avec sa capitale, ou tout en capitales. « à l'unisson » est un mot, pas un nom. */
function occurrences(texte, nom) {
  const mot = [nom, nom.toUpperCase()].map((n) => n.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|');
  return [...texte.matchAll(new RegExp(`(?<![\\p{L}\\p{N}])(?:${mot})(?![\\p{L}\\p{N}])`, 'gu'))].length;
}

test('le nom du site, son accroche et son état de nom de travail sont des réglages', () => {
  assert.equal(typeof SITE.nom, 'string');
  assert.ok(SITE.nom.trim() === SITE.nom && SITE.nom.length > 0);
  assert.equal(typeof SITE.nomDeTravail, 'boolean');
  assert.ok(SITE.accroche.length > 0);
  assert.ok(Object.isFrozen(SITE));
});

test('le nom du site ne s’écrit qu’une fois : dans site/reglages.js', () => {
  assert.equal(occurrences('Unisson, UNISSON ; à l’unisson, À l’unisson, Unissons', 'Unisson'), 2, 'ce que l’essai sait voir');
  const fichiers = ['site', 'serveur', 'outils'].flatMap((d) => tous(path.join(RACINE, d)));
  assert.ok(fichiers.some((f) => f.endsWith('.html')) && fichiers.some((f) => f.endsWith('.css')) && fichiers.some((f) => f.endsWith('.svg')));
  // La copie du noyau donne ce nom à une palette : ses fichiers ne se retouchent pas (tests/noyau.test.js), et rien n’en vient à l’écran.
  const duNoyau = /[\\/]site[\\/](?:noyau|graphique|transitions|mouvements)[\\/]/;
  const vus = fichiers.filter((f) => !duNoyau.test(f)).map((f) => [path.relative(RACINE, f).replaceAll('\\', '/'), occurrences(readFileSync(f, 'utf8'), SITE.nom)]);
  assert.deepEqual(vus.filter(([, n]) => n > 0), [['site/reglages.js', 1]]);
});

test('aucune trace du nom d’avant, et la page nue n’en porte aucun : c’est app.js qui le pose', () => {
  for (const f of tous(path.join(RACINE, 'site'))) {
    assert.doesNotMatch(readFileSync(f, 'utf8'), /Critiques \(nom de travail\)|Critiques uses/, f);
  }
  const html = readFileSync(path.join(RACINE, 'site', 'index.html'), 'utf8');
  assert.match(html, /<title>Films et séries<\/title>/);
  assert.match(html, /<span id="marque-nom"><\/span>/);
  // Caché d'avance : il ne se montre que si les réglages le disent.
  assert.match(html, /<span class="marque-etiquette" id="marque-etiquette" hidden>nom de travail<\/span>/);
});

test('la mention de Trakt cite le nom du site', () => {
  assert.equal(reglages.MENTIONS.trakt.texte, `${SITE.nom} uses Trakt but is not endorsed or certified by Trakt.`);
});
