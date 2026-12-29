// Ouvre la vraie page d'un site sans navigateur : son index.html, puis le script qu'elle annonce, dans un faux DOM qui
// compte. C'est ce qui permet d'essayer un site entier avec « node --test ».

import { readFileSync } from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

import { creerFauxDom } from './faux-dom.js';
import { installerUnFauxEcran } from './faux-ecran.js';
import { ouvrirLaPage } from './lire-html.js';

let ouvertures = 0;

/** Laisse finir les vues asynchrones (elles n'attendent que des promesses déjà tenues). */
export function souffler() {
  return new Promise((resoudre) => {
    setImmediate(resoudre);
  });
}

/**
 * Ouvre un dossier de site sur une page neuve, `index.html` ou celle que nomme `fichier`. Rend le faux DOM, plus `erreurs` (ce que la page a écrit dans la console),
 * `aller(ancre)` et `fermer()`, à ne pas oublier : les variables globales du navigateur sont prises jusque-là. Avec
 * `avecEcran: true`, la page a aussi un écran, dont l'essai tient la manette dans `ecran` (faux-ecran.js).
 */
export async function ouvrirPage(dossier, { fichier = 'index.html', ancre = '', avecEcran = false, ...options } = {}) {
  const dom = creerFauxDom(options);
  const html = readFileSync(path.join(dossier, fichier), 'utf8');
  ouvrirLaPage(dom.document, html);
  dom.window.location.hash = ancre;
  const retirer = dom.installer();
  const ecran = avecEcran ? installerUnFauxEcran() : null;
  const erreurs = [];
  const consoleAvant = console.error;
  console.error = (...args) => {
    erreurs.push(args.map(String).join(' '));
  };
  const fermer = () => {
    console.error = consoleAvant;
    ecran?.retirer();
    retirer();
  };
  try {
    for (const [balise, script] of html.matchAll(/<script\b[^>]*\ssrc="([^"]+)"[^>]*/g)) {
      ouvertures += 1;
      dom.document.currentScript = { getAttribute: (nom) => new RegExp(`\\s${nom}="([^"]*)"`).exec(balise)?.[1] ?? null };
      await import(`${pathToFileURL(path.join(dossier, script)).href}?ouverture=${ouvertures}`);
    }
    await souffler();
  } catch (erreur) {
    fermer();
    throw erreur;
  }
  return {
    ...dom,
    ecran,
    erreurs,
    fermer,
    async aller(vers) {
      dom.window.location.hash = vers;
      await dom.declencher(dom.window, 'hashchange');
      await souffler();
    },
  };
}
