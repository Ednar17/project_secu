// Le passage entre deux vraies pages, au vrai navigateur. Une page ne peut pas s'essayer elle-même ici : elle disparaît. C'est donc
// outils/essayer-au-navigateur.js qui conduit, clique, et demande à la page d'arrivée ce qu'elle a vu.
import assert from 'node:assert/strict';

import { conduire } from '../../outils/navigateur.js';

/** Posé dans chaque page avant ses propres scripts : note le passage au moment où il commence à bouger. */
const TEMOIN = `addEventListener('pagereveal', ({ viewTransition }) => {
  globalThis.vu = viewTransition ? 'annoncé' : 'aucun';
  viewTransition?.ready.then(() => {
    const noms = [...document.querySelectorAll('[data-voyage]')].map((e) => e.style.viewTransitionName).filter(Boolean);
    const bouge = document.getAnimations().filter((a) => a.effect.pseudoElement?.startsWith('::view-transition')).length > 0;
    globalThis.vu = { noms, sens: document.documentElement.dataset.sens ?? null, bouge };
  }, () => { globalThis.vu = 'sauté'; });
  // Un temps après : le script de la page range au même instant.
  viewTransition?.finished.then(() => setTimeout(() => { globalThis.fini = document.querySelectorAll('[style*="view-transition"]').length === 0 && !document.documentElement.dataset.sens; }, 0));
})`;
const LISTE = '/exemple/mouvements.html';
const attendre = (ms) => new Promise((resoudre) => {
  setTimeout(resoudre, ms);
});

/** Rejoue une question tant que la réponse n'est pas celle attendue, cinq secondes au plus ; une page qui change ne répond pas. */
async function jusqua(page, expression, verdict) {
  let reponse;
  for (let tour = 0; tour < 100; tour += 1) {
    reponse = await page.jouer(expression).catch(() => undefined);
    if (verdict(reponse)) {
      return reponse;
    }
    await attendre(50);
  }
  return assert.fail(`${expression} : ${JSON.stringify(reponse)}`);
}

async function visiter(adresse, reglages, faire) {
  const page = await conduire(`${adresse}${LISTE}`, reglages);
  try {
    await page.demander('Page.addScriptToEvaluateOnNewDocument', { source: TEMOIN });
    /** Fait le geste, attend l'autre page, et rend ce qu'elle a vu de son arrivée. */
    const aller = async (geste, chemin) => {
      await page.jouer(geste);
      await jusqua(page, 'location.pathname', (ici) => ici === chemin);
      return jusqua(page, 'globalThis.vu', (vu) => vu !== undefined && vu !== 'annoncé');
    };
    await faire(aller, page);
    assert.deepEqual(page.erreurs, []);
  } finally {
    await page.fermer();
  }
}

const suivre = (lien) => `void document.querySelector('${lien}').click()`;
const DEUX = ['paysage', 'nom'];

/** Nom de l'essai → ce qu'il fait. @param {string} adresse */
export const essaisEntreDeuxPages = (adresse) => ({
  'on avance vers un lieu : son image et son nom voyagent, puis plus rien ne porte de nom': () => visiter(adresse, {}, async (aller, page) => {
    assert.deepEqual(await aller(suivre('a.lieu[href*="baie"]'), '/exemple/lieux/baie.html'), { noms: DEUX, sens: 'avancer', bouge: true });
    await jusqua(page, 'globalThis.fini', (fini) => fini === true);
  }),
  'on revient par le lien, puis par « Précédent » : le sens s’inverse, et la bonne carte reprend son image': () => visiter(adresse, {}, async (aller, page) => {
    await aller(suivre('a.lieu[href*="cedres"]'), '/exemple/lieux/cedres.html');
    assert.deepEqual(await aller(suivre('a.lien'), LISTE), { noms: DEUX, sens: 'revenir', bouge: true });
    await aller(suivre('a.lieu[href*="dunes"]'), '/exemple/lieux/dunes.html');
    assert.deepEqual(await aller('void history.back()', LISTE), { noms: DEUX, sens: 'revenir', bouge: true });
    assert.deepEqual(await aller('void history.forward()', '/exemple/lieux/dunes.html'), { noms: DEUX, sens: 'avancer', bouge: true });
    await jusqua(page, 'globalThis.fini', (fini) => fini === true);
  }),
  'mouvement coupé dans la page : l’autre page s’ouvre sans passage': () => visiter(adresse, {}, async (aller, page) => {
    await page.jouer("void document.getElementById('mouvement').click()");
    assert.ok(['aucun', 'sauté'].includes(await aller(suivre('a.lieu'), '/exemple/lieux/dunes.html')));
  }),
  'mouvement coupé dans le système : l’autre page s’ouvre sans passage': () => visiter(adresse, { calme: true }, async (aller) => {
    assert.ok(['aucun', 'sauté'].includes(await aller(suivre('a.lieu'), '/exemple/lieux/dunes.html')));
  }),
});
