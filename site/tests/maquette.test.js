// Essais de la maquette des écrans de compte (maquettes/compte/) : elle reste hors du site, n'appelle personne, et ne garde ni ne préremplit un mot de passe.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const DOSSIER = fileURLToPath(new URL('../maquettes/compte/', import.meta.url));
const lire = (nom) => readFileSync(path.join(DOSSIER, nom), 'utf8');
const pages = readdirSync(DOSSIER).filter((f) => f.endsWith('.html'));
const etatsDe = (html) => [...html.matchAll(/<option value="([^"]+)">/g)].map((m) => m[1]);
const attribut = (html, nom) => [...html.matchAll(new RegExp(`\\s${nom}="([^"]*)"`, 'g'))].map((m) => m[1]);

test('six pages, sans script ni style en ligne, sans adresse extérieure, et qui se disent maquettes', () => {
  assert.deepEqual(pages.sort(), ['connexion.html', 'critique.html', 'deconnexion.html', 'index.html', 'inscription.html', 'profil.html']);
  for (const nom of pages) {
    const html = lire(nom);
    assert.match(html, /default-src 'none'.*form-action 'none'/, nom);
    assert.match(html, /maquette/i, nom);
    assert.doesNotMatch(html, /https?:|<style|\sstyle=|\son[a-z]+=|<script(?![^>]*src=)/i, nom);
    for (const lien of [...attribut(html, 'href'), ...attribut(html, 'src'), ...attribut(html, 'data-suite')].filter((l) => l.includes('.'))) {
      const [fichier, etat] = lien.split('#');
      assert.ok(existsSync(path.join(DOSSIER, fichier)), `${nom} : ${lien}`);
      assert.ok(etat === undefined || etatsDe(lire(fichier)).includes(etat), `${nom} : ${lien}`);
    }
  }
});

test('le script n’a ni réseau, ni stockage, et vide les mots de passe', () => {
  const js = lire('maquette.js');
  assert.doesNotMatch(js, /fetch|XMLHttpRequest|sendBeacon|WebSocket|localStorage|sessionStorage|indexedDB|cookie|console|innerHTML/);
  assert.match(js, /secret\.value = ''/);
});

test('aucun champ ne préremplit une adresse ni un mot de passe', () => {
  let secrets = 0;
  for (const nom of pages) {
    for (const [balise] of lire(nom).matchAll(/<input\b[^>]*type="(?:password|email|text)"[^>]*>/g)) {
      assert.doesNotMatch(balise, /\svalue=|placeholder=|current-password/, `${nom} : ${balise}`);
      assert.match(balise, /\sautocomplete="/, nom);
      secrets += /type="password"/.test(balise) ? 1 : 0;
    }
  }
  assert.equal(secrets, 2);
});

test('chaque état nommé existe, et chaque état a un seul grand titre', () => {
  for (const nom of pages.filter((n) => n !== 'index.html')) {
    const html = lire(nom);
    const etats = etatsDe(html);
    for (const nomDAttribut of ['data-si', 'data-faute', 'data-vide']) {
      for (const etat of attribut(html, nomDAttribut).flatMap((v) => v.split(' '))) {
        assert.ok(etats.includes(etat), `${nom} : ${nomDAttribut} ${etat}`);
      }
    }
    for (const suite of attribut(html, 'data-suite').filter((s) => !s.includes('.'))) {
      assert.ok(etats.includes(suite), `${nom} : data-suite ${suite}`);
    }
    if (nom !== 'profil.html') {
      for (const etat of etats) {
        const vus = [...html.matchAll(/<h1\b([^>]*)>/g)].filter(([, a]) => !a.includes('data-si') || / data-si="([^"]*)"/.exec(a)[1].split(' ').includes(etat));
        assert.equal(vus.length, 1, `${nom}#${etat}`);
      }
    }
  }
});

test('aucun message ne révèle si une adresse ou un pseudo existe', () => {
  const textes = pages.map(lire).join('\n').replace(/<[^>]+>/g, ' ');
  assert.doesNotMatch(textes, /(?:pseudo|adresse)[^.]{0,30}(?:est déjà (?:pris|utilis)|existe déjà|inconnue)|aucun compte (?:avec|pour)|mot de passe incorrect/i);
  assert.match(lire('inscription.html'), /Si cette adresse n’avait pas encore de compte, il est créé/);
  assert.match(lire('connexion.html'), /Adresse ou mot de passe refusés/);
});
