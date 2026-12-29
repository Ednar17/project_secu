// Essais du thème et du mouvement, sans navigateur : le sombre par défaut et le choix retenu ; ce que la feuille et les scripts ont le
// droit d'animer ; rien ne bouge quand le système demande moins d'animations ; rien ne se fait attendre. Ce qui se voit (la
// fluidité, les couleurs) se regarde dans un navigateur.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const lire = (nom) => readFileSync(new URL(`../site/${nom}`, import.meta.url), 'utf8');
const html = lire('index.html');
const FEUILLE = lire('styles.css').replace(/\/\*[\s\S]*?\*\//g, '');
const PASSAGES = lire('mouvements/passages.css').replace(/\/\*[\s\S]*?\*\//g, '');

// ---------------------------------------------------------------------------------------------------------------
// Le thème

/**
 * Ouvre la page avec ce que le navigateur avait gardé, et rend ce que <html> porte alors ; `ferme` : il refuse tout stockage. Le script
 * est celui du noyau, lancé avec le data-cle qu'index.html lui donne.
 */
function ouvrirAvec(garde = {}, { ferme = false } = {}) {
  const attributs = new Map([['data-theme', html.match(/<html[^>]* data-theme="([a-z]+)"/)[1]]]);
  const [, cle] = html.match(/<script src="mouvements\/ouverture\.js" data-cle="([^"]*)"><\/script>/);
  const lus = [];
  vm.runInNewContext(lire('mouvements/ouverture.js'), {
    document: { documentElement: { setAttribute: (nom, valeur) => attributs.set(nom, valeur) }, currentScript: { getAttribute: () => cle } },
    localStorage: { getItem: (nom) => {
      if (ferme) {
        throw new Error('stockage refusé');
      }
      lus.push(nom);
      return Object.hasOwn(garde, nom) ? garde[nom] : null;
    } },
  });
  return { theme: attributs.get('data-theme'), mouvement: attributs.get('data-mouvement'), lus };
}

test('le thème sombre est celui de tout le monde, même quand le système est en clair', () => {
  // Le script ne demande jamais au système : sans choix gardé, <html> reste comme la page l'a écrit.
  assert.deepEqual(ouvrirAvec(), { theme: 'sombre', mouvement: undefined, lus: ['theme', 'mouvement'] });
  assert.doesNotMatch(lire('mouvements/ouverture.js'), /matchMedia|setItem/, 'rien ne s’enregistre avant un choix');
  // Et la page nue, avant tout script, est déjà sombre : pas d'éclair blanc.
  assert.match(html, /<html lang="fr" data-theme="sombre" data-personnalite="unisson">/);
  assert.match(html, /<meta name="color-scheme" content="dark">/);
});

test('le thème gardé revient à la visite suivante, sous le même nom qu’avant ; une valeur inconnue vaut le sombre', () => {
  for (const theme of ['sombre', 'clair', 'auto']) {
    assert.equal(ouvrirAvec({ theme }).theme, theme);
  }
  for (const faux of ['', 'rose', 'Clair', '<b>', '__proto__', 'constructor']) {
    assert.equal(ouvrirAvec({ theme: faux }).theme, 'sombre', faux);
  }
  // Le bouton (app.js) garde le choix avec le début de nom que le script relit : l'essai du bouton est dans rendu.test.js.
  assert.match(html, /ouverture\.js" data-cle="">/);
  assert.match(lire('app.js'), /const CLE_DES_REGLAGES = '';/);
});

test('un navigateur qui refuse le stockage ouvre la page sur le sombre', () => {
  assert.equal(ouvrirAvec({ theme: 'clair' }, { ferme: true }).theme, 'sombre');
});

test('le thème se pose avant le premier affichage : un script à part, qui bloque, après la politique et avant les feuilles', () => {
  const ici = html.indexOf('<script src="mouvements/ouverture.js" data-cle=""></script>');
  assert.ok(ici !== -1);
  assert.ok(html.indexOf('Content-Security-Policy') < ici && ici < html.indexOf('rel="stylesheet"'));
  // Court : chaque octet retarde le premier affichage.
  assert.ok(Buffer.byteLength(lire('mouvements/ouverture.js')) < 2500);
});

// ---------------------------------------------------------------------------------------------------------------
// Ce qui a le droit de bouger

/** Ce qu'une carte graphique sait faire seule : rien d'autre ne s'anime sur ce site. */
const PERMISES = ['translate', 'scale', 'rotate', 'opacity'];

/** Les images clés de la feuille, par leur nom. */
const IMAGES = new Map([...FEUILLE.matchAll(/@keyframes ([a-z-]+) \{([\s\S]*?)\n\}/g)].map((m) => [m[1], m[2]]));
/** Celles que le site emprunte au noyau : l'arrivée d'une page est celle d'une carte. Elles suivent les mêmes règles. */
const EMPRUNTEES = new Map([...PASSAGES.matchAll(/@keyframes (nervure-arriver) \{ (from \{[^}]*\}) \}/g)].map((m) => [m[1], m[2]]));

/** Chaque animation de la feuille, hors celles que l'on coupe. */
const animations = () => [...FEUILLE.matchAll(/\n\s+animation: ([^;]+);/g)].map((m) => m[1]).filter((a) => !a.startsWith('none'));

test('la feuille n’anime que translate, scale, rotate et opacity', () => {
  assert.ok(IMAGES.size >= 3 && EMPRUNTEES.size === 1, `${IMAGES.size} animations`);
  for (const [nom, images] of [...IMAGES, ...EMPRUNTEES]) {
    for (const [, propriete] of images.matchAll(/([a-z-]+):\s/g)) {
      assert.ok(PERMISES.includes(propriete), `@keyframes ${nom} : ${propriete}`);
    }
  }
  const transitions = [...FEUILLE.matchAll(/\n\s+transition: ([^;]+);/g)].map((m) => m[1]).filter((t) => !t.startsWith('none'));
  assert.ok(transitions.length >= 1);
  for (const transition of transitions) {
    assert.ok(PERMISES.includes(transition.split(' ')[0]) && /var\(--duree-/.test(transition), transition);
  }
  assert.doesNotMatch(FEUILLE, /transition-property|interpolate-size/);
});

test('l’état final est celui de la feuille : une animation dit d’où l’on part, jamais où l’on arrive', () => {
  for (const [nom, images] of [...IMAGES, ...EMPRUNTEES]) {
    assert.match(images, /^\s*from \{/, nom);
    assert.doesNotMatch(images, /\bto \{|100% \{/, nom);
  }
});

test('sans mouvement, le point de départ est déjà l’arrivée : le repli ne se contredit pas', () => {
  // Le robinet du noyau (--mouvement) à zéro : chaque départ vaut l'état final, chaque durée vaut zéro. Rien ne bouge, rien ne manque.
  for (const [nom, images] of [...IMAGES, ...EMPRUNTEES]) {
    for (const [, propriete, valeur] of images.matchAll(/([a-z-]+): ([^;]+);/g)) {
      assert.match(valeur, propriete === 'opacity' ? /^calc\(1 - var\(--mouvement\)\)$/ : /var\(--mouvement\)|var\(--pas-(?:court|long)\)/, `${nom} : ${propriete}`);
    }
  }
  for (const animation of animations()) {
    assert.match(animation, /^[a-z-]+ var\(--duree-(?:entree|trajet|recit)\)/, animation);
    assert.ok(IMAGES.has(animation.split(' ')[0]) || EMPRUNTEES.has(animation.split(' ')[0]), animation);
  }
  const reduit = FEUILLE.slice(FEUILLE.indexOf('@media (prefers-reduced-motion: reduce) {'));
  for (const regle of ['animation: none !important;', 'transition: none !important;', 'scroll-behavior: auto !important;']) {
    assert.ok(reduit.includes(regle), regle);
  }
  assert.match(reduit, /\*,\s+\*::before,\s+\*::after \{/);
});

test('aucune animation sans fin, et rien ne se fait attendre : 240 ms au plus entre la première carte et la dernière', () => {
  assert.doesNotMatch(FEUILLE, /infinite/);
  const decalage = Number(lire('mouvements/jetons.css').match(/--duree-decalage: calc\(([0-9]+)ms/)[1]);
  // La cascade est celle du noyau ; le site n'en a plus de copie, qui passerait devant.
  assert.doesNotMatch(FEUILLE, /en-cascade|--rang/);
  const [, parDefaut] = PASSAGES.match(/\.en-cascade > \* \{ animation: nervure-arriver [^;]*calc\(var\(--rang, ([0-9]+)\) \* var\(--duree-decalage\)\) backwards; \}/);
  const rangs = [...PASSAGES.matchAll(/\.en-cascade > :nth-child\(([0-9]+)\) \{ --rang: ([0-9]+); \}/g)].map((m) => [Number(m[1]), Number(m[2])]);
  assert.deepEqual(rangs, Array.from({ length: Number(parDefaut) }, (_, i) => [i + 1, i]), 'dans l’ordre de lecture');
  assert.ok(Number(parDefaut) * decalage <= 240);
});

test('un seul fichier du site met en mouvement ; les autres passent par lui, ou par le noyau', () => {
  for (const nom of ['app.js', 'pieces.js', 'vue-agregateur.js', 'vue-comptes.js', 'vue-rafales.js', 'ecrire.js', 'dom.js', 'mouvement.js']) {
    assert.doesNotMatch(lire(nom), /\.animate\(|requestAnimationFrame/, nom);
  }
  // Et les fondus d'une page à l'autre obéissent au même réglage que la feuille.
  assert.match(lire('app.js'), /creerPassage\(\{ permis: mouvementVoulu \}\)/);
  assert.match(lire('app.js'), /glisser\(grille, appliquer, \{ permis: mouvementVoulu \}\)/);
});

// ---------------------------------------------------------------------------------------------------------------
// L'arrivée d'une vue, dans une page réduite à ce que le module en lit

/** Un élément qui retient ses classes et ses écoutes, et dit ce qui bouge encore en lui. */
function faux(enCours = []) {
  const classes = new Set();
  const ecoutes = new Map();
  return { classes, ecoutes, classList: { add: (c) => classes.add(c), remove: (c) => classes.delete(c) },
    addEventListener: (nom, f) => ecoutes.set(nom, f), getAnimations: () => enCours };
}

test('une vue qui arrive : la règle et la grille reçoivent leur classe, et la rendent une fois arrivées', async () => {
  const { ARRIVEES, mettreEnMouvement } = await import('../site/mouvement.js');
  const enCours = [{ animationName: 'nervure-arriver', playState: 'running' }, { animationName: 'motif-chute', playState: 'running' }];
  const elements = new Map(ARRIVEES.map(({ quoi }) => [quoi, faux(enCours)]));
  mettreEnMouvement({ querySelectorAll: (quoi) => [elements.get(quoi)] });
  for (const { quoi, classe } of ARRIVEES) {
    const element = elements.get(quoi);
    assert.ok(`${FEUILLE}${PASSAGES}`.includes(`.${classe}`), classe);
    enCours[0].playState = 'running';
    element.ecoutes.get('animationend')();
    assert.ok(element.classes.has(classe), 'une carte est arrivée, les autres bougent encore');
    enCours[0].playState = 'finished';
    element.ecoutes.get('animationend')();
    assert.ok(!element.classes.has(classe), 'une carte remise dans la grille n’arrive pas une seconde fois');
  }
});

test('un appui finit ce qui bouge ; un fondu de page et ce qui suit le défilement ne sont pas touchés', async () => {
  const { finirAuPremierAppui } = await import('../site/mouvement.js');
  const finies = [];
  const horloge = {};
  globalThis.document = { timeline: horloge };
  const une = (nom, animationName, timeline) => ({ animationName, timeline, finish: () => finies.push(nom) });
  const page = faux([une('point', 'se-placer', horloge), une('boucle d’affiche', 'motif-chute', horloge), une('au défilement', 'venir-de-zero', {}), une('fondu', undefined, horloge)]);
  finirAuPremierAppui(page);
  page.ecoutes.get('pointerdown')();
  assert.deepEqual(finies, ['point']);
  page.ecoutes.get('keydown')();
  assert.deepEqual(finies, ['point', 'point']);
  delete globalThis.document;
});
