// La documentation ne ment pas : chaque extrait de code est joué, sur une page neuve. « // → valeur » en fin de ligne dit ce
// que vaut l'expression, « // erreur : texte » ce qu'elle lève. Un bloc « ```js extrait » n'est pas joué : il montre un
// morceau de site, ou du code d'avant. Les images de l'écran n'arrivent pas toutes seules : `ecran.passer(60)` en donne
// soixante.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

import * as noyau from '../../noyau/noyau.js';
import { creerFauxDom } from '../../outils/faux-dom.js';
import { installerUnFauxEcran } from '../../outils/faux-ecran.js';
import { creerPinceau } from '../../outils/faux-pinceau.js';
import { RACINE } from '../../outils/terrain.js';

const adresse = (nom) => pathToFileURL(path.join(RACINE, nom)).href;
const DESSIN = await Promise.all([...['maths', 'hasard', 'bruit', 'courbes', 'couleur', 'mouvement', 'ecran', 'images', 'toile'].map(
  (nom) => `graphique/${nom}.js`), ...['passer', 'arriver', 'glisser', 'tranches'].map((nom) => `transitions/${nom}.js`),
  ...['sortir', 'repondre', 'theme', 'fenetre', 'ressort'].map((nom) => `mouvements/${nom}.js`)].map(
  async (fichier) => [fichier, Object.keys(await import(adresse(fichier)))]));

/** Les blocs à jouer d'un document : { titre, ligne, code }. */
function extraits(document) {
  const blocs = [];
  let titre = '';
  let bloc = null;
  document.split(/\r?\n/).forEach((texte, rang) => {
    if (bloc === null && /^#+ /.test(texte)) {
      titre = texte.replace(/^#+ /, '');
    } else if (bloc === null && texte === '```js') {
      bloc = { titre, ligne: rang + 1, code: [] };
    } else if (bloc !== null && texte === '```') {
      blocs.push(bloc);
      bloc = null;
    } else if (bloc !== null) {
      bloc.code.push(texte);
    }
  });
  return blocs;
}

/** Remplace les remarques de fin de ligne par des vérifications. */
function enEssai(ligne) {
  const valeur = /^(.*);\s*\/\/ → (.*)$/.exec(ligne);
  if (valeur !== null) {
    return `verifier(${valeur[1]}, ${valeur[2]});`;
  }
  const erreur = /^(.*);\s*\/\/ erreur : (.*)$/.exec(ligne);
  return erreur !== null ? `refuser(() => ${erreur[1]}, ${JSON.stringify(erreur[2])});` : ligne;
}

for (const nom of ['COMMENT-CA-MARCHE.md', 'GUIDE-DE-PORTAGE.md'].filter((n) => existsSync(path.join(RACINE, n)))) {
  for (const { titre, ligne, code } of extraits(readFileSync(path.join(RACINE, nom), 'utf8'))) {
    test(`${nom}, ligne ${ligne} : ${titre}`, async () => {
      const dossier = mkdtempSync(path.join(tmpdir(), 'extrait-'));
      const retirer = creerFauxDom({ styles: true, creerPinceau }).installer();
      const ecran = installerUnFauxEcran();
      try {
        const fichier = path.join(dossier, 'extrait.mjs');
        writeFileSync(fichier, [
          `import { ${Object.keys(noyau).join(', ')} } from '${adresse('noyau/noyau.js')}';`,
          `import { svg } from '${adresse('noyau/svg.js')}';`,
          ...DESSIN.map(([fichier, noms]) => `import { ${noms.join(', ')} } from '${adresse(fichier)}';`),
          'export default async function extrait(verifier, refuser, ecran) {',
          ...code.map(enEssai),
          '}',
        ].join('\n'));
        const { default: jouer } = await import(pathToFileURL(fichier).href);
        await jouer((obtenu, attendu) => assert.deepEqual(obtenu, attendu),
          (action, message) => assert.throws(action, (e) => e.message.includes(message) || assert.fail(`« ${e.message} » au lieu de « ${message} »`)),
          ecran);
        ecran.passer(1);
        assert.equal(ecran.demandes(), 0, 'l’extrait laisse une animation en marche');
      } finally {
        ecran.retirer();
        retirer();
        rmSync(dossier, { recursive: true, force: true });
      }
    });
  }
}
