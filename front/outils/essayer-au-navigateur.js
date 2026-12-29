// Joue les essais de essais/navigateur/ dans un vrai navigateur sans fenêtre, et dit le bilan qu'affiche la page. Puis ce que la page ne peut pas
// essayer elle-même : le passage entre deux pages, et les mouvements du carnet, avec de vrais clics et de vraies touches.
//
// Lancement : node outils/essayer-au-navigateur.js

import { essaisDuCarnet } from '../essais/navigateur/carnet.js';
import { essaisEntreDeuxPages } from '../essais/navigateur/deux-pages.js';
import { conduire } from './navigateur.js';
import { demarrer } from './serveur.js';

const { serveur, adresse } = await demarrer({ port: 0 });
// L'ordre où arrivent les feuilles compte pour ce passage : on l'essaie comme sur un téléphone, pas comme sur la machine de l'auteur.
const lent = await demarrer({ port: 0, latence: 60 });
let page;
try {
  page = await conduire(`${adresse}/essais/navigateur/index.html`);
  const lire = (id) => page.jouer(`document.getElementById('${id}').innerText`);
  let bilan = '';
  for (let tour = 0; tour < 240 && (bilan === '' || bilan.startsWith('En cours')); tour += 1) {
    await new Promise((resoudre) => {
      setTimeout(resoudre, 250);
    });
    bilan = await lire('bilan');
  }
  console.log([bilan, await lire('echecs'), (await page.demander('Browser.getVersion')).product].filter(Boolean).join('\n'));
  let rates = 0;
  for (const [serie, essais] of [['Entre deux pages', essaisEntreDeuxPages(lent.adresse)], ['Le carnet', essaisDuCarnet(adresse)]]) {
    let ici = 0;
    for (const [nom, essayer] of Object.entries(essais)) {
      await essayer().catch((erreur) => {
        ici += 1;
        console.log(`ÉCHEC ${nom}\n  ${erreur.message}`);
      });
    }
    console.log(`${serie} : ${Object.keys(essais).length} essais, ${ici} échec(s).`);
    rates += ici;
  }
  process.exitCode = rates > 0 || !bilan.includes(' 0 échec') ? 1 : 0;
} finally {
  await page?.fermer();
  for (const s of [serveur, lent.serveur]) {
    s.close();
    s.closeAllConnections?.();
  }
}
