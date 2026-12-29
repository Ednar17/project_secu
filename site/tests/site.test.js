// Essais statiques de la page : la politique de sécurité, l'absence de HTML injecté, d'appel extérieur, de
// stockage et de mot de passe. Ils lisent les fichiers de site/ sans navigateur.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { userInfo } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { POLITIQUE } from '../serveur/serveur.js';

const SITE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'site');
// Le noyau a ses propres essais, et tests/noyau.test.js vérifie qu'il est servi tel quel : ici, les fichiers du site.
const fichiers = readdirSync(SITE, { withFileTypes: true }).filter((f) => f.isFile()).map((f) => f.name);
const lire = (nom) => readFileSync(path.join(SITE, nom), 'utf8');
const html = lire('index.html');
const scripts = fichiers.filter((f) => f.endsWith('.js'));
// Les extraits de Wikipédia : des phrases, où « history. » ou « fetch » sont des mots. Les essais qui cherchent du code dans les scripts
// passent ce fichier ; un essai à lui, plus strict, prouve qu'il ne contient aucun code. Tous les autres le lisent comme le reste.
const DONNEES = 'accueil-critique-donnees.js';
const codes = scripts.filter((f) => f !== DONNEES);

test('les extraits de Wikipédia ne sont que des données : chaque ligne est un objet JSON de textes et d’un nombre, et rien n’est autour', () => {
  const lignes = lire(DONNEES).split('\n');
  const debut = lignes.findIndex((l) => !l.startsWith('//'));
  assert.deepEqual(lignes.slice(debut, debut + 2), ['', 'export const ACCUEILS = Object.freeze({']);
  assert.deepEqual(lignes.slice(-2), ['});', '']);
  for (const ligne of lignes.slice(debut + 2, -2)) {
    const lue = /^ {2}Q[1-9][0-9]*: (\{.*\}),$/.exec(ligne);
    assert.ok(lue, ligne.slice(0, 40));
    // Relu puis réécrit à l'identique : un seul objet JSON, donc ni appel, ni gabarit, ni deuxième instruction.
    const objet = JSON.parse(lue[1]);
    assert.equal(JSON.stringify(objet).replaceAll('<', '\\u003c'), lue[1]);
    assert.deepEqual(Object.values(objet).map((v) => typeof v), ['string', 'string', 'string', 'number', 'string']);
  }
});

function directives(politique) {
  return new Map(politique.split(';').map((d) => d.trim()).filter(Boolean).map((d) => {
    const [nom, ...valeurs] = d.split(/\s+/);
    return [nom, valeurs];
  }));
}

test('le dossier du site ne contient que des types de fichiers servis', () => {
  for (const f of fichiers) {
    assert.match(f, /^[a-z0-9-]+\.(?:html|css|js|svg)$/, f);
  }
});

test('la politique de sécurité est en tête de page, stricte', () => {
  const meta = html.match(/<meta http-equiv="Content-Security-Policy" content="([^"]+)">/);
  assert.ok(meta, 'balise meta de la politique');
  const avantMeta = html.slice(0, meta.index);
  assert.doesNotMatch(avantMeta, /<script|<link|<style/i, 'rien n’est chargé avant la politique');
  const d = directives(meta[1]);
  assert.deepEqual(d.get('default-src'), ["'none'"]);
  assert.deepEqual(d.get('script-src'), ["'self'"]);
  assert.deepEqual(d.get('style-src'), ["'self'"]);
  // La page appelle le serveur qui la sert, et lui seul (reseau.js).
  assert.deepEqual(d.get('connect-src'), ["'self'"]);
  assert.deepEqual(d.get('object-src'), ["'none'"]);
  assert.deepEqual(d.get('base-uri'), ["'none'"]);
  assert.deepEqual(d.get('form-action'), ["'none'"]);
  assert.deepEqual(d.get('require-trusted-types-for'), ["'script'"]);
  assert.doesNotMatch(meta[1], /unsafe-|data:|blob:|\*|https?:/);
  // Le serveur envoie la même politique, plus frame-ancestors (sans effet dans une balise meta).
  const serveur = directives(POLITIQUE);
  for (const [nom, valeurs] of d) {
    assert.deepEqual(serveur.get(nom), valeurs, nom);
  }
  assert.deepEqual(serveur.get('frame-ancestors'), ["'none'"]);
});

test('aucun script ni style en ligne, aucun gestionnaire dans le HTML', () => {
  const balisesScript = html.match(/<script\b[^>]*>/gi) ?? [];
  assert.deepEqual(balisesScript, ['<script src="mouvements/ouverture.js" data-cle="">', '<script type="module" src="app.js">']);
  assert.match(html, /<script type="module" src="app\.js"><\/script>/, 'pas de script en ligne');
  assert.doesNotMatch(html, /<style\b/i);
  assert.doesNotMatch(html, /\sstyle\s*=/i);
  assert.doesNotMatch(html, /\son[a-z]+\s*=/i);
  assert.doesNotMatch(html, /<img\b|<iframe\b|<object\b|<embed\b/i);
});

test('la page dit à l’écran que rien n’est enregistré, en peu de mots', () => {
  assert.match(html, /Démonstration, rien n'est enregistré\./);
  assert.match(html, /exemples de démonstration/);
  const bandeau = html.match(/<p class="bandeau" role="note">([\s\S]*?)<\/p>/)[1].replace(/<[^>]+>/g, '')
    .replace(/&nbsp;/g, ' ').replace(/\s+/g, ' ').trim();
  assert.match(bandeau, /pas des avis réels/);
  assert.match(bandeau, /rechargez/);
  // Il est sur toutes les pages : sur un téléphone, chaque ligne de trop repousse ce qu'on vient lire.
  assert.ok(bandeau.length <= 200, `${bandeau.length} caractères`);
  assert.match(html.slice(html.indexOf('<footer')), /sans compte/);
  // Le lien vers son compte est caché d'avance : app.js ne le montre que sur le langage.
  assert.match(html, /<li data-comptes hidden><a href="#\/profil" data-lien="profil">Mon compte<\/a><\/li>/);
});

test('un mot de passe ne se tape que sur les écrans de compte, qui n’en montrent aucun champ dans la démonstration', () => {
  // attributs.js en écrit la règle ; vue-comptes.js seul la pose (tests/comptes.test.js : rien sur la démonstration, rien de gardé).
  for (const nom of fichiers.filter((n) => !['vue-comptes.js', 'attributs.js'].includes(n))) {
    const contenu = lire(nom);
    assert.doesNotMatch(contenu, /type\s*=\s*["']?password/i, nom);
    assert.doesNotMatch(contenu, /(?:current|new)-password/i, nom);
  }
});

test('un même geste a le même mot sur toutes les pages', () => {
  // Trois écrans écrits à part : chercher, enlever un filtre et réessayer s'y disent pareil.
  for (const nom of ['app.js', 'ecrire.js', 'pieces.js', 'source.js', 'vue-agregateur.js', 'vue-comptes.js', 'vue-synthese.js', 'vue-synthese-ia.js']) {
    const dits = lire(nom).replace(/^\s*(?:\/\/|\/?\*).*$/gm, '');
    assert.doesNotMatch(dits, /Rechercher|Retirer le filtre|Tout r[ée](?:afficher|tirer)|recommencez|n’a pas répondu|sur la fiche de chaque œuvre|'(?:Le serveur|La réponse du serveur)/, nom);
  }
});

test('les scripts ne posent jamais de HTML et n’évaluent jamais de texte', () => {
  const interdits = [/\binnerHTML\b/, /\bouterHTML\b/, /insertAdjacentHTML/, /document\.write/, /\beval\s*\(/,
    /new\s+Function\b/, /createContextualFragment/, /setHTMLUnsafe/, /\bsrcdoc\b/, /setTimeout\s*\(\s*['"`]/];
  for (const nom of codes) {
    const contenu = lire(nom);
    for (const motif of interdits) {
      assert.doesNotMatch(contenu, motif, `${nom} : ${motif}`);
    }
  }
});

test('aucun gestionnaire, lien, source ni navigation posé hors de el()', () => {
  const interdits = [/setAttribute\(\s*['"`]on/i, /setAttributeNS/, /\.on[a-z]+\s*=(?!=)/,
    /\.(?:href|src|srcset|action|formAction|data)\s*=(?!=)/,
    /\blocation\s*(?:\.\s*(?:href|hash|search|pathname))?\s*=(?!=)/,
    /\blocation\s*\.\s*(?:assign|replace|reload)\s*\(/, /\bwindow\s*\.\s*open\s*\(/, /\.style\s*\.\s*cssText\b/,
    /\.setAttribute\(\s*['"`]style/];
  for (const nom of codes) {
    const contenu = lire(nom);
    for (const motif of interdits) {
      assert.doesNotMatch(contenu, motif, `${nom} : ${motif}`);
    }
  }
});

test('l’historique du navigateur : une adresse n’y est écrite qu’après la règle des liens, et rien d’autre n’y entre', () => {
  const app = lire('app.js');
  const usages = [...app.matchAll(/\bhistory\s*\.\s*([A-Za-z]+)/g)].map((m) => m[1]);
  assert.deepEqual([...new Set(usages)].sort(), ['back', 'pushState', 'replaceState', 'scrollRestoration', 'state']);
  const debut = app.indexOf('function noterAdresse(');
  const fonction = app.slice(debut, app.indexOf('\n}\n', debut));
  assert.match(fonction, /^function noterAdresse\([^)]*\) \{\n {2}if \(!lienPermis\(adresse\)\) \{\n[^}]*\n {4}return;\n {2}\}/);
  // Hors de cette fonction, un seul appel, sans adresse : il marque la page où l'on arrive.
  const ailleurs = [...app.replace(fonction, '').matchAll(/\bhistory\s*\.\s*(?:push|replace)State\(([^)]*)\)/g)];
  assert.deepEqual(ailleurs.map((m) => m[1]), ['depuisSaFiche ? MARQUE_APRES_LA_FICHE : MARQUE, \'\'']);
  // Les marques ne disent rien de personne ; on ne recule que d'une étape, et seulement si la marque dit laquelle.
  assert.match(app, /const MARQUE = Object\.freeze\(\{ vue: true \}\);/);
  assert.match(app, /const MARQUE_APRES_LA_FICHE = Object\.freeze\(\{ vue: true, apresLaFiche: true \}\);/);
  assert.equal(app.split('history.back()').length, 2);
  assert.match(app, /if \(history\.state\?\.apresLaFiche === true\) \{\n {4}history\.back\(\);/);
  for (const nom of codes.filter((n) => n !== 'app.js')) {
    assert.doesNotMatch(lire(nom), /\bhistory\s*\./, nom);
  }
});

test('aucun style posé par script : ni propriété style, ni setProperty, ni feuille construite', () => {
  // Une teinte ou une longueur de barre passe par une classe de styles.css (vignette.js), jamais par un style en
  // ligne, même posé par le CSSOM que la politique de sécurité laisserait passer.
  const interdits = [/\.style\b/, /\bsetProperty\s*\(/, /\bcssText\b/, /CSSStyleSheet/, /adoptedStyleSheets/,
    /insertRule/, /createElement\(\s*['"`]style/i];
  for (const nom of codes) {
    const contenu = lire(nom);
    for (const motif of interdits) {
      assert.doesNotMatch(contenu, motif, `${nom} : ${motif}`);
    }
  }
});

test('deux appels au serveur, un par famille d’adresses, rien de gardé dans le navigateur que le thème, aucun traceur', () => {
  // fetch n'est écrit que deux fois, dans reseau.js : sous api/, sans cookie ; et vers une route du contrat, avec celui de la session.
  const nommant = codes.filter((nom) => /\bfetch\b/.test(lire(nom)));
  assert.deepEqual(nommant, ['reseau.js']);
  const appels = [...lire('reseau.js').matchAll(/\bfetch\b[^;]*;/g)].map((m) => m[0]);
  assert.equal(appels.length, 2);
  assert.match(appels[0], /^fetch\(`api\/\$\{chemin\}\$\{[^\n]*credentials: 'omit'/);
  assert.match(appels[1], /^fetch\(adresse, \{[^\n]*credentials: 'same-origin', mode: 'same-origin'/);
  assert.match(lire('reseau.js'), /const adresse = adresseDuLangage\(chemin, id, apres\);/);
  const interdits = [/XMLHttpRequest/, /WebSocket/, /EventSource/, /sendBeacon/, /\bimport\s*\(/,
    /localStorage/, /sessionStorage/, /indexedDB/, /document\.cookie/, /caches\./, /serviceWorker/,
    /navigator\.(?:geolocation|userAgent)/];
  // Le thème choisi, et rien d'autre : app.js l'écrit, un mot parmi trois, par la seule fonction du noyau qui garde quelque chose ;
  // ouverture.js le relit, contre la même liste (tests/mouvement.test.js).
  const duNoyau = ['noyau', 'graphique', 'transitions', 'mouvements'].flatMap((d) => readdirSync(path.join(SITE, d)).map((nom) => `${d}/${nom}`));
  const sansCommentaires = (nom) => lire(nom).replace(/\/\*[\s\S]*?\*\/|\/\/.*/g, '');
  assert.deepEqual(duNoyau.filter((nom) => /localStorage|sessionStorage|indexedDB|document\.cookie/.test(sansCommentaires(nom))).sort(), ['mouvements/ouverture.js', 'mouvements/reglages.js']);
  assert.deepEqual(scripts.flatMap((nom) => lire(nom).match(/garderLeReglage\([^;]*/g) ?? []), ['garderLeReglage(CLE_DES_REGLAGES, \'theme\', suivant)']);
  for (const nom of codes) {
    const contenu = lire(nom);
    for (const motif of interdits) {
      assert.doesNotMatch(contenu, motif, `${nom} : ${motif}`);
    }
  }
});

test('aucune adresse extérieure, sauf les liens vers Wikidata, TVmaze et la licence de TVmaze, ouverts au clic', () => {
  for (const nom of fichiers) {
    const adresses = lire(nom).match(/https?:\/\/[^\s"'`)]+/g) ?? [];
    for (const a of adresses) {
      const permis = a === 'http://www.w3.org/2000/svg' || ['https://www.wikidata.org/wiki/', 'https://www.tvmaze.com/', 'https://creativecommons.org/licenses/by-sa/4.0/'].some((debut) => a.startsWith(debut));
      assert.ok(permis, `${nom} : ${a}`);
    }
  }
  const app = lire('app.js');
  assert.match(app, /rel: 'noopener noreferrer'/);
});

test('la page ne lit ses données qu’à travers source.js', () => {
  const app = lire('app.js');
  const imports = [...app.matchAll(/^import\s[\s\S]*?from\s+'([^']+)';/gm)].map((m) => m[1]).sort();
  // Les transitions, copiées de la version figée comme le noyau : ces deux-là, et pas d'autre.
  assert.deepEqual(imports.splice(imports.indexOf('./transitions/glisser.js'), 2), ['./transitions/glisser.js', './transitions/passer.js']);
  assert.deepEqual(imports, ['./adresses.js', './attributs.js', './dom.js', './ecrire.js', './lectures.js', './mouvement.js', './mouvements/reglages.js', './mouvements/theme.js', './notes.js', './noyau/noyau.js',
    './pieces.js', './recherche.js', './saisie.js', './source.js', './vignette.js', './voisines.js', './vue-accueil-critique.js', './vue-agregateur.js',
    './vue-comptes.js', './vue-rafales.js', './vue-synthese.js', './vue-synthese-ia.js', './rafales.js', './reglages.js'].sort());
  // Un module pur ne charge pas les données non plus : elles n'entrent que par source.js.
  for (const nom of ['adresses.js', 'attributs.js', 'dom.js', 'ecrire.js', 'mouvement.js', 'notes.js', 'recherche.js', 'regles.js',
    'saisie.js', 'vignette.js', 'voisines.js', 'compteurs.js', 'rafales.js', 'vue-rafales.js', 'externe.js', 'lectures.js', 'listes.js',
    'pieces.js', 'references.js', 'reseau.js', 'reglages.js', 'synthese.js', 'synthese-avis.js', 'vue-agregateur.js', 'vue-comptes.js',
    'vue-synthese.js', 'vue-synthese-ia.js']) {
    assert.doesNotMatch(lire(nom), /from\s+'\.\/(?:catalogue|exemples|source)\.js'/, nom);
  }
  // Les données de l'agrégateur, elles, n'entrent que par reseau.js, dans ses seules vues ; source.js y prend les comptes et les critiques, et
  // vue-synthese.js la synthèse des avis, que le serveur calcule.
  assert.deepEqual(scripts.filter((nom) => /from\s+'\.\/reseau\.js'/.test(lire(nom))), ['source.js', 'vue-agregateur.js', 'vue-synthese.js']);
  assert.doesNotMatch(lire('vue-agregateur.js') + lire('vue-synthese.js'), /ouvrirLeLangage/);
  assert.doesNotMatch(lire('source.js'), /\bdemander\b/);
  assert.doesNotMatch(app, /catalogue\.js|exemples\.js/);
});

test('la page annonce d’avance tous ses modules, et eux seuls', () => {
  // Sans ces liens, le navigateur ne découvre un module qu'après avoir lu celui qui l'importe : trois allers-retours de
  // suite. Un module qu'on ajoute, ou qui ne sert plus, se voit ici.
  const atteints = new Set();
  const suivre = (nom) => {
    for (const [, voisin] of lire(nom).matchAll(/^(?:import|export)\s[^;]*?from\s+'\.\/((?:noyau\/|graphique\/|transitions\/|mouvements\/)?[a-z0-9-]+\.js)';/gm)) {
      const suivant = path.posix.join(path.posix.dirname(nom), voisin);
      if (!atteints.has(suivant)) {
        atteints.add(suivant);
        suivre(suivant);
      }
    }
  };
  suivre('app.js');
  // mouvements/ouverture.js n'est pas un module : la page le charge elle-même, avant tout le reste.
  assert.deepEqual([...atteints, 'app.js'].filter((nom) => !/^(?:noyau|graphique|transitions|mouvements)\//.test(nom)).sort(), [...scripts].sort(),
    'aucun module que la page ne charge pas');
  const annonces = [...html.matchAll(/<link rel="modulepreload" href="([^"]+)">/g)].map((m) => m[1]);
  assert.deepEqual([...annonces].sort(), [...atteints].sort());
  // La feuille de style passe devant : c'est elle qui retient le premier affichage.
  assert.ok(html.indexOf('rel="stylesheet"') < html.indexOf('rel="modulepreload"'));
  assert.ok(html.lastIndexOf('rel="modulepreload"') < html.indexOf('<script type="module"'));
});

test('aucun fichier servi ne nomme la personne chez qui il est écrit', () => {
  // Les noms viennent de l'ordinateur où tourne l'essai : les écrire ici serait les publier. Un nom trop court, ou qui est
  // aussi un mot du métier, ne dit rien de personne. Le message ne donne que le fichier.
  const noms = userInfo().username.normalize('NFC').split(/[^\p{L}]+/u)
    .filter((nom) => nom.length >= 4 && !/^(?:admin|administrat(?:or|eur)|root|user|runner|test|node|build)$/i.test(nom));
  // La copie du noyau est servie elle aussi : tests/noyau.test.js la dit fidèle, pas muette sur les personnes.
  const servis = [...fichiers, ...['noyau', 'graphique', 'transitions', 'mouvements'].flatMap((d) => readdirSync(path.join(SITE, d)).map((nom) => `${d}/${nom}`))];
  assert.ok(servis.includes('noyau/noyau.js') && servis.includes('graphique/hasard.js'));
  for (const nom of servis) {
    const contenu = lire(nom).normalize('NFC');
    const present = noms.some((n) => new RegExp(`(?<!\\p{L})${n}(?!\\p{L})`, 'iu').test(contenu));
    assert.ok(!present, `${nom} : un nom de personne`);
    assert.doesNotMatch(contenu, /[A-Za-z]:\\Users\\|\/(?:home|Users)\/[a-z]/, `${nom} : un chemin personnel`);
    assert.doesNotMatch(contenu, /[\w.+-]+@[\w-]+\.[a-z]{2,}/i, `${nom} : une adresse de courriel`);
  }
});

test('les feuilles de style ne chargent rien de l’extérieur', () => {
  const css = lire('styles.css');
  // Une seule image, et du site : le logo que TMDB exige, le jour où ses notes se montrent.
  assert.equal(css.split('url("logos/tmdb.svg")').length, 2);
  assert.doesNotMatch(css.replace('url("logos/tmdb.svg")', ''), /@import|url\(/i);
});

test('le texte d’une critique ne déborde pas de sa boîte', () => {
  const css = lire('styles.css');
  const regle = css.match(/\n\.critique-texte \{([^}]*)\}/);
  assert.ok(regle, 'règle .critique-texte');
  assert.match(regle[1], /overflow-wrap: anywhere;/);
  assert.match(regle[1], /overflow: hidden;/);
});

test('le pied de chaque page cite TVmaze et sa licence, et ne range pas ses notes sous CC0', () => {
  const pied = /<footer[\s\S]*<\/footer>/.exec(lire('index.html'))[0].replace(/\s+/g, ' ');
  assert.match(pied, /TVmaze \(CC BY-SA 4\.0\)/);
  assert.doesNotMatch(pied, /Œuvres et notes d'après Wikidata/);
});
