// Essais statiques de la page : la politique de sécurité, l'absence de HTML injecté, d'appel extérieur, de
// stockage et de mot de passe. Ils lisent les fichiers de site/ sans navigateur.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { POLITIQUE } from '../serveur/serveur.js';

const SITE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'site');
const fichiers = readdirSync(SITE);
const lire = (nom) => readFileSync(path.join(SITE, nom), 'utf8');
const html = lire('index.html');
const scripts = fichiers.filter((f) => f.endsWith('.js'));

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
  assert.deepEqual(d.get('connect-src'), ["'none'"]);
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
  assert.deepEqual(balisesScript, ['<script type="module" src="app.js">']);
  assert.match(html, /<script type="module" src="app\.js"><\/script>/, 'pas de script en ligne');
  assert.doesNotMatch(html, /<style\b/i);
  assert.doesNotMatch(html, /\sstyle\s*=/i);
  assert.doesNotMatch(html, /\son[a-z]+\s*=/i);
  assert.doesNotMatch(html, /<img\b|<iframe\b|<object\b|<embed\b/i);
});

test('la page dit à l’écran que rien n’est enregistré', () => {
  assert.match(html, /Démonstration, rien n'est enregistré\./);
  assert.match(html, /exemples de démonstration/);
});

test('aucun mot de passe, aucune connexion simulée', () => {
  for (const nom of fichiers) {
    const contenu = lire(nom);
    assert.doesNotMatch(contenu, /type\s*=\s*["']?password/i, nom);
    assert.doesNotMatch(contenu, /autocomplete\s*[:=]\s*["']?(?:current|new)-password/i, nom);
  }
});

test('les scripts ne posent jamais de HTML et n’évaluent jamais de texte', () => {
  const interdits = [/\binnerHTML\b/, /\bouterHTML\b/, /insertAdjacentHTML/, /document\.write/, /\beval\s*\(/,
    /new\s+Function\b/, /createContextualFragment/, /setHTMLUnsafe/, /\bsrcdoc\b/, /setTimeout\s*\(\s*['"`]/];
  for (const nom of scripts) {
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
  for (const nom of scripts) {
    const contenu = lire(nom);
    for (const motif of interdits) {
      assert.doesNotMatch(contenu, motif, `${nom} : ${motif}`);
    }
  }
});

test('aucun style posé par script : ni propriété style, ni setProperty, ni feuille construite', () => {
  // Une teinte ou une longueur de barre passe par une classe de styles.css (vignette.js), jamais par un style en
  // ligne, même posé par le CSSOM que la politique de sécurité laisserait passer.
  const interdits = [/\.style\b/, /\bsetProperty\s*\(/, /\bcssText\b/, /CSSStyleSheet/, /adoptedStyleSheets/,
    /insertRule/, /createElement\(\s*['"`]style/i];
  for (const nom of scripts) {
    const contenu = lire(nom);
    for (const motif of interdits) {
      assert.doesNotMatch(contenu, motif, `${nom} : ${motif}`);
    }
  }
});

test('aucun appel réseau, aucun stockage dans le navigateur, aucun traceur', () => {
  const interdits = [/\bfetch\s*\(/, /XMLHttpRequest/, /WebSocket/, /EventSource/, /sendBeacon/, /\bimport\s*\(/,
    /localStorage/, /sessionStorage/, /indexedDB/, /document\.cookie/, /caches\./, /serviceWorker/,
    /navigator\.(?:geolocation|userAgent)/];
  for (const nom of scripts) {
    const contenu = lire(nom);
    for (const motif of interdits) {
      assert.doesNotMatch(contenu, motif, `${nom} : ${motif}`);
    }
  }
});

test('aucune adresse extérieure, sauf le lien vers Wikidata ouvert au clic', () => {
  for (const nom of fichiers) {
    const adresses = lire(nom).match(/https?:\/\/[^\s"'`)]+/g) ?? [];
    for (const a of adresses) {
      const permis = a === 'http://www.w3.org/2000/svg' || a.startsWith('https://www.wikidata.org/wiki/');
      assert.ok(permis, `${nom} : ${a}`);
    }
  }
  const app = lire('app.js');
  assert.match(app, /rel: 'noopener noreferrer'/);
});

test('la page ne lit ses données qu’à travers source.js', () => {
  const app = lire('app.js');
  const imports = [...app.matchAll(/^import\s[\s\S]*?from\s+'([^']+)';/gm)].map((m) => m[1]).sort();
  assert.deepEqual(imports, ['./attributs.js', './notes.js', './source.js', './vignette.js']);
  assert.doesNotMatch(app, /catalogue\.js|exemples\.js/);
});

test('les feuilles de style ne chargent rien de l’extérieur', () => {
  const css = lire('styles.css');
  assert.doesNotMatch(css, /@import|url\(/i);
});

test('le texte d’une critique ne déborde pas de sa boîte', () => {
  const css = lire('styles.css');
  const regle = css.match(/\n\.critique-texte \{([^}]*)\}/);
  assert.ok(regle, 'règle .critique-texte');
  assert.match(regle[1], /overflow-wrap: anywhere;/);
  assert.match(regle[1], /overflow: hidden;/);
});
