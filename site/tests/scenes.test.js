// Essais des images des œuvres (site/scenes.js, illustrations.js, decors.js, traits.js, scenes.css), sans navigateur : chaque œuvre de la
// démonstration a son illustration, toute autre œuvre un décor tiré de sa fiche, et rien n'y est un script, un lien ni une adresse.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

import { GENRES as GENRES_DU_CATALOGUE } from '../outils/catalogue/genres.js';
import { MOTIFS } from '../site/animation.js';
import { CATALOGUE } from '../site/catalogue.js';
import {
  AMBIANCES, DECORS, GENRES_DES_DECORS, MOTS_DES_DECORS, NUANCES, PAYS_DES_DECORS, choisirLeDecor, decorDe,
} from '../site/decors.js';
import { ILLUSTRATIONS } from '../site/illustrations.js';
import { GESTES, illustrationDe, lireLaScene, sceneDe } from '../site/scenes.js';
import { SILHOUETTES, poser } from '../site/traits.js';

const lire = (nom) => readFileSync(new URL(`../site/${nom}`, import.meta.url), 'utf8').replaceAll('\r\n', '\n');
const CSS = lire('scenes.css').replace(/\/\*[\s\S]*?\*\//g, '');
const FICHES = readFileSync(new URL('../donnees/echantillon/oeuvres.jsonl', import.meta.url), 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l));

const TRACE = /^M[MLHVCSQTAZ\d., e-]*$/i;

/** Toutes les formes d'une scène, celles des groupes comprises ; chaque forme et chaque geste sont vérifiés au passage. */
function formesDe({ formes }, nom) {
  return formes.flatMap((x) => {
    if (x.formes === undefined) {
      return [x];
    }
    assert.ok(GESTES.includes(x.geste), `${nom} : ${x.geste}`);
    assert.ok(x.formes.length > 0, `${nom} : un groupe vide`);
    return x.formes;
  }).map((f) => {
    // Un tracé et des nombres, c'est tout : ce que la règle des dessins du noyau laisse passer (noyau/svg.js).
    assert.match(f.d, TRACE, nom);
    assert.ok(f.couleur >= 0 && f.couleur <= 7, nom);
    for (const nombre of [f.opacite, f.trait]) {
      assert.ok(nombre === null || /^\d+(?:\.\d+)?$/.test(nombre), `${nom} : ${nombre}`);
    }
    assert.ok(f.opacite === null || Number(f.opacite) <= 1, nom);
    return f;
  });
}

test('chacune des 43 œuvres de la démonstration a son illustration à elle, avec sa palette et sa description', () => {
  assert.equal(CATALOGUE.length, 43);
  assert.deepEqual(Object.keys(ILLUSTRATIONS).sort(), CATALOGUE.map((o) => o.id).sort());
  const vues = new Set();
  for (const o of CATALOGUE) {
    const scene = sceneDe(o);
    const formes = formesDe(scene, o.id);
    assert.ok(formes.length >= 10, `${o.id} : ${formes.length} formes, une scène et non un motif`);
    assert.ok(new Set(formes.map((f) => f.couleur)).size >= 5, `${o.id} : des couleurs`);
    assert.equal(scene.classes, `palette-${o.id}`);
    assert.match(CSS, new RegExp(`\\.palette-${o.id} \\{(?: --p[0-7]: #[0-9a-f]{6};){8} \\}`), o.id);
    assert.ok(scene.motif === null || Object.hasOwn(MOTIFS, scene.motif), o.id);
    assert.ok(scene.dit.length > 20 && !scene.dit.endsWith('.'), o.id);
    vues.add(formes.map((f) => f.d).join());
  }
  assert.equal(vues.size, 43, 'aucune illustration ne sert deux fois');
  assert.equal(CSS.match(/\.palette-/g).length, 43, 'aucune palette morte');
});

test('la même œuvre sur l’agrégateur, reconnue à son identifiant Wikidata, garde son illustration', () => {
  for (const o of CATALOGUE) {
    assert.equal(illustrationDe({ q: o.wikidata }), o.id);
    assert.equal(sceneDe({ q: o.wikidata, titre: 'Autre', genres: [] }), sceneDe(o), o.id);
  }
  assert.equal(illustrationDe({ q: 'Q42' }), null);
  assert.equal(illustrationDe({ id: 'toString' }), null);
});

test('chaque décor se dessine, pour vingt œuvres différentes, dans les couleurs d’une ambiance connue', () => {
  assert.ok(Object.keys(DECORS).length >= 40, `${Object.keys(DECORS).length} décors`);
  for (const [nom, [dit, motif, ambiances]] of Object.entries(DECORS)) {
    assert.ok(dit.length > 10 && !dit.endsWith('.'), nom);
    assert.ok(motif === null || Object.hasOwn(MOTIFS, motif), nom);
    assert.ok(ambiances.length >= 2 && ambiances.every((a) => AMBIANCES.includes(a)), nom);
  }
  const atteints = new Set();
  // Un mot par décor, et vingt identifiants : les tirages passent par toutes les branches des dessins.
  for (const [mots, decor] of MOTS_DES_DECORS) {
    for (let i = 0; i < 20; i += 1) {
      const o = { q: `Q${i + 1000}`, titre: mots.split(' ')[0], genres: [], pays: [], annee: 1990 };
      atteints.add(choisirLeDecor(o).nom);
      const scene = sceneDe(o);
      assert.ok(formesDe(scene, decor).length >= 7, decor);
      assert.match(scene.classes, /^ambiance-[a-z]+ nuance-[0-4]$/);
    }
  }
  for (const decor of ['portrait', 'projecteur']) {
    formesDe({ formes: lireLaScene(DECORS[decor][3]({ vrai: () => true, choix: (l) => l[l.length - 1], entier: (a) => a, nombre: (a) => a, suivant: () => 0 })) }, decor);
    atteints.add(decor);
  }
  assert.deepEqual(Object.keys(DECORS).filter((d) => !atteints.has(d)), [], 'aucun décor hors d’atteinte');
});

test('les tables ne nomment que des décors et des genres qui existent', () => {
  for (const [table, source] of [[GENRES_DES_DECORS, 'genre'], [PAYS_DES_DECORS, 'pays']]) {
    for (const [cle, points] of Object.entries(table)) {
      assert.deepEqual(Object.keys(points).filter((d) => !Object.hasOwn(DECORS, d)), [], `${source} ${cle}`);
    }
  }
  assert.deepEqual(MOTS_DES_DECORS.filter(([, d]) => !Object.hasOwn(DECORS, d)), []);
  assert.deepEqual(GENRES_DU_CATALOGUE.filter((g) => !Object.hasOwn(GENRES_DES_DECORS, g)), [], 'chaque genre fait voir quelque chose');
});

test('le décor suit la fiche : le titre, puis les genres, puis le pays et l’année', () => {
  const nom = (fiche) => choisirLeDecor({ q: 'Q7', titre: 'Sans indice', genres: [], pays: [], annee: 1999, ...fiche }).nom;
  assert.equal(nom({ titre: 'L’Île au trésor' }), 'ile');
  assert.equal(nom({ titre: 'Titre', original: 'Snow Train' }), nom({ titre: 'Titre', titreOriginal: 'Snow Train' }));
  assert.equal(nom({ titre: 'La Guerre des étoiles', genres: ['science-fiction', 'aventure'] }), 'espace');
  assert.equal(nom({ genres: ['western'] }), 'desert');
  assert.equal(nom({ genres: ['drame', 'guerre'] }), 'bataille');
  assert.equal(nom({ genres: ['sport'] }), 'stade');
  assert.equal(nom({ formes: ['documentaire'], genres: ['sport'] }), 'stade');
  // Un pays s'ajoute aux genres : il ouvre d'autres décors, sans les imposer à toutes ses œuvres.
  const tous = (fiche) => new Set(Array.from({ length: 60 }, (_, i) => nom({ ...fiche, q: `Q${i}` })));
  assert.ok(tous({ genres: ['drame'], pays: ['Inde'] }).has('dome') && !tous({ genres: ['drame'], pays: ['Belgique'] }).has('dome'));
  assert.ok(tous({ pays: ['Japon'] }).has('torii') && tous({ pays: ['Japon'] }).size > 3);
  // « mère » n'est pas « mer » : les mots se comparent entiers.
  assert.equal(nom({ titre: 'Ma mère', genres: ['western'] }), 'desert');
  assert.match(decorDe({ q: 'Q7', titre: 'Sans indice', annee: 1925 }).classes, /^ambiance-(?:gris|sepia) /);
  assert.match(decorDe({ q: 'Q7', titre: 'La Nuit', annee: 1999 }).classes, /^ambiance-nuit /);
  // Une fiche presque vide a quand même son image.
  for (const fiche of [{ titre: '' }, { q: 'Q1', titre: '千と千尋' }, { q: 'Q2', titre: 'X', genres: ['inconnu'], pays: ['Atlantide'], annee: null }]) {
    assert.ok(formesDe(sceneDe(fiche), 'vide').length > 5);
  }
});

test('une œuvre garde toujours la même image, et ses voisines de genre en ont d’autres', () => {
  const fiche = (i) => ({ q: `Q${i}`, titre: 'Un titre', genres: ['drame'], pays: ['Belgique'], annee: 2001 });
  assert.deepEqual(sceneDe(fiche(3)), sceneDe(fiche(3)));
  const images = Array.from({ length: 200 }, (_, i) => JSON.stringify(sceneDe(fiche(i))));
  assert.ok(new Set(images).size >= 190, `${new Set(images).size} images sur 200`);
  assert.ok(new Set(Array.from({ length: 200 }, (_, i) => choisirLeDecor(fiche(i)).nom)).size >= 10);
});

test('l’échantillon réel : chaque fiche a son image, aucun décor n’écrase les autres', () => {
  const compte = new Map();
  for (const o of FICHES) {
    formesDe(sceneDe(o), o.q);
    const { nom } = choisirLeDecor(o);
    compte.set(nom, (compte.get(nom) ?? 0) + 1);
  }
  assert.ok(compte.size >= 35, `${compte.size} décors servent`);
  const [premier, fois] = [...compte].sort((a, b) => b[1] - a[1])[0];
  assert.ok(fois <= FICHES.length * 0.15, `${premier} : ${fois} fiches sur ${FICHES.length}`);
});

test('les fichiers des images : ni script, ni lien, ni image, ni adresse réseau', () => {
  for (const nom of ['scenes.js', 'illustrations.js', 'decors.js', 'traits.js', 'scenes.css']) {
    const contenu = lire(nom);
    assert.doesNotMatch(contenu, /https?:|\/\/[a-z]|url\(|data:|@import|<script|<image|href|foreignObject|fetch|innerHTML|\bon[a-z]+=/i, nom);
  }
  assert.throws(() => lireLaScene('1 M0 0\nn’importe quoi'), SyntaxError);
  assert.throws(() => lireLaScene('9 M0 0'), SyntaxError);
  for (const silhouette of SILHOUETTES) {
    assert.match(poser(silhouette, 100, 200, 50, -1), TRACE, silhouette);
  }
});

test('scenes.css : une règle par couleur, par ambiance, par nuance et par geste ; seuls rotate, translate et opacity bougent', () => {
  for (let i = 0; i < 8; i += 1) {
    assert.match(CSS, new RegExp(`\\.f${i} \\{ fill: var\\(--p${i}\\); \\}`));
    assert.match(CSS, new RegExp(`\\.t${i} \\{ stroke: var\\(--p${i}\\); \\}`));
  }
  for (const a of AMBIANCES) {
    assert.match(CSS, new RegExp(`\\.ambiance-${a} \\{(?: --p[0-7]: oklch\\([^;]+;){8} \\}`), a);
  }
  for (let i = 0; i < NUANCES; i += 1) {
    assert.match(CSS, new RegExp(`\\.nuance-${i} \\{ --nuance: -?\\d+; \\}`));
  }
  for (const g of GESTES) {
    assert.match(CSS, new RegExp(`\\.geste-${g} \\{ --boucle: motif-`), g);
  }
  const images = [...CSS.matchAll(/@keyframes ([a-z-]+) \{ from \{([^}]*)\} \}/g)];
  assert.equal(images.length, CSS.split('@keyframes').length - 1);
  for (const [, nom, corps] of images) {
    assert.match(nom, /^motif-/, 'mouvement.js reconnaît les boucles à leur nom');
    assert.match(corps, /^ (?:rotate|translate|opacity): [^;]*var\(--mouvement\)[^;]*; $/, nom);
  }
  const lancements = [...CSS.matchAll(/([^{}]+)\{[^{}]*\banimation: (?!none)/g)].map((m) => m[1].trim());
  assert.deepEqual(lancements, [':is(.affiche.a-l-ecran, .affiche:hover, .carte:hover .affiche) .geste']);
  assert.match(CSS, /@media \(prefers-reduced-motion: reduce\) \{\s+\.geste \{ animation: none !important; \}/);
  assert.match(CSS, /:root\[data-mouvement='non'\] \.geste \{ animation: none !important; \}/);
});

test('le poids : les cinq fichiers des images tiennent en 125 Ko', () => {
  const poids = ['scenes.js', 'illustrations.js', 'decors.js', 'traits.js', 'scenes.css'].reduce((n, nom) => n + Buffer.byteLength(lire(nom)), 0);
  assert.ok(poids <= 125 * 1024, `${poids} octets`);
});
