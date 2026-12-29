// Les mouvements du carnet dans un vrai navigateur, avec de vrais clics et de vraies touches : ce que le faux DOM ne sait pas dire.
//
// Joué avec les autres par outils/essayer-au-navigateur.js. Seul : node essais/navigateur/carnet.js [--mesurer] [mot du nom d'un essai]
import assert from 'node:assert/strict';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { conduire } from '../../outils/navigateur.js';
import { demarrer } from '../../outils/serveur.js';

const attendre = (ms) => new Promise((resoudre) => {
  setTimeout(resoudre, ms);
});

async function jusqua(page, expression) {
  for (let tour = 0; tour < 100; tour += 1) {
    if (await page.jouer(expression)) {
      return;
    }
    await attendre(30);
  }
  assert.fail(`Jamais vrai : ${expression}`);
}
/** Un vrai clic au milieu d'un élément. */
async function toucher(page, selecteur) {
  const [x, y] = await page.jouer(`(() => { const r = document.querySelector(${JSON.stringify(selecteur)}).getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2]; })()`);
  await page.cliquer(x, y);
}
async function taper(page, key, code) {
  for (const type of ['keyDown', 'keyUp']) {
    await page.demander('Input.dispatchKeyEvent', { type, key, code: key, windowsVirtualKeyCode: code });
  }
}
const CARTE = '.carnet-lieux li:nth-child(2) > button';
const FERMEE = "!document.getElementById('fiche').open && !document.querySelector('[data-depliee], [data-deployee], [data-part]')";
const FOCUS = `document.activeElement === document.querySelector('${CARTE}')`;
const VERIFIER_QU_ELLE_EST_POSEE = "(() => { const s = getComputedStyle(document.getElementById('fiche')); return s.opacity === '1' && s.scale === 'none' && s.clipPath === 'none'; })()";

const essais = {
  'la première image de la fiche recouvre la carte, à un point près': [{}, async (page) => {
    const [carte, vue] = await page.jouer(`(async () => {
      const carte = document.querySelector('${CARTE}');
      const c = carte.getBoundingClientRect();
      carte.click();
      const fiche = document.getElementById('fiche');
      const [a] = fiche.getAnimations();
      a.pause(); a.currentTime = 0;
      const f = fiche.getBoundingClientRect();
      const coupe = parseFloat(getComputedStyle(fiche).clipPath.split(' ')[2]) * (f.width / fiche.offsetWidth);
      a.play();
      return [[c.left, c.top, c.width, c.height], [f.left, f.top, f.width, f.height - coupe]];
    })()`);
    carte.forEach((n, rang) => assert.ok(Math.abs(n - vue[rang]) < 1, `${carte} / ${vue}`));
  }],
  'Échap la replie, la carte revient et reprend le focus': [{}, async (page) => {
    await toucher(page, CARTE);
    await jusqua(page, `document.getElementById('fiche').open && ${VERIFIER_QU_ELLE_EST_POSEE} && document.getElementById('fiche').getAnimations().length === 0`);
    // Noté par la page elle-même : sur un PC chargé, le repli est fini avant qu'on ait pu poser la question.
    await page.jouer(`(() => { const fiche = document.getElementById('fiche');
      new MutationObserver(() => { globalThis.repli ||= fiche.open && fiche.hasAttribute('data-part'); }).observe(fiche, { attributeFilter: ['data-part'] }); })()`);
    await taper(page, 'Escape', 27);
    await jusqua(page, FERMEE);
    assert.equal(await page.jouer('globalThis.repli'), true, 'elle se replie avant de se fermer');
    assert.equal(await page.jouer(FOCUS), true);
  }],
  'Échap en plein dépliage : elle fait demi-tour sans sauter': [{}, async (page) => {
    await toucher(page, CARTE);
    await attendre(120);
    const [avant, apres] = await page.jouer(`(() => {
      const fiche = document.getElementById('fiche');
      const [a] = fiche.getAnimations(); a.pause(); a.currentTime = 150;
      a.playbackRate = 1;
      const avant = fiche.getBoundingClientRect().left;
      a.play();
      fiche.dispatchEvent(new Event('cancel', { cancelable: true }));
      const [b] = fiche.getAnimations(); b.currentTime = 0;
      return [avant, fiche.getBoundingClientRect().left];
    })()`);
    assert.ok(Math.abs(avant - apres) < 3, `${avant} puis ${apres}`);
    await jusqua(page, FERMEE);
  }],
  'fermée par le site, sans repli : le focus revient quand même': [{}, async (page) => {
    await toucher(page, CARTE);
    await jusqua(page, "document.getElementById('fiche').open");
    await page.jouer("document.getElementById('fiche').close()");
    await jusqua(page, `${FERMEE} && ${FOCUS}`);
  }],
  'système qui demande moins de mouvement : ouverte et fermée d’un coup, pile sans recul, focus rendu': [{ calme: true }, async (page) => {
    await toucher(page, CARTE);
    assert.equal(await page.jouer(`document.getElementById('fiche').open && document.getElementById('fiche').getAnimations().length === 0 && ${VERIFIER_QU_ELLE_EST_POSEE}`), true);
    await toucher(page, '#fiche .bouton');
    await jusqua(page, `${FERMEE} && ${FOCUS}`);
    await page.jouer("scrollTo({ top: 1e6, behavior: 'instant' })");
    await attendre(100);
    assert.deepEqual(await page.jouer("[...document.querySelectorAll('.pile > *, .defile > * > *')].map((e) => [getComputedStyle(e).scale, getComputedStyle(e).opacity]).filter(([s, o]) => !['1', 'none'].includes(s) || o !== '1')"), []);
  }],
  'la pastille dévie en route : pas de saut quand on change d’avis': [{}, async (page) => {
    const [saut, fin] = await page.jouer(`(async () => {
      const image = () => new Promise((r) => requestAnimationFrame(r));
      const [, , desert, montagne] = document.querySelectorAll('#envies input');
      const pastille = document.querySelector('.choix-pastille');
      const ici = () => pastille.getBoundingClientRect().left;
      montagne.click();
      for (let k = 0; k < 6; k += 1) await image();
      const avant = ici();
      desert.click();
      const saut = Math.abs(ici() - avant);
      await Promise.all(pastille.getAnimations().map((a) => a.finished));
      return [saut, Math.abs(ici() - desert.parentNode.getBoundingClientRect().left)];
    })()`);
    assert.ok(saut < 2, `saut de ${saut}`);
    assert.ok(fin < 1, `arrivée à ${fin} de la case`);
  }],
  'les flèches du clavier font suivre la pastille': [{}, async (page) => {
    await toucher(page, '#envies label:nth-of-type(1)');
    await taper(page, 'ArrowRight', 39);
    await jusqua(page, "Math.abs(document.querySelector('.choix-pastille').getBoundingClientRect().left - document.querySelectorAll('#envies label')[1].getBoundingClientRect().left) < 1");
    assert.equal(await page.jouer("document.getElementById('compte').textContent"), '2 lieux');
  }],
  'la pile recouvre et recule ; le défilé grandit au milieu, et le bouton « Suivant » du navigateur marche': [{}, async (page) => {
    await page.jouer(`(() => { const r = document.getElementById('journee').getBoundingClientRect(); scrollTo({ top: r.top + scrollY + r.height * 0.6, behavior: 'instant' }); })()`);
    await attendre(100);
    const echelles = await page.jouer("[...document.querySelectorAll('.pile > *')].map((e) => getComputedStyle(e).scale)");
    assert.deepEqual([echelles[0], echelles[3]], ['0.92', 'none']);
    await page.jouer("document.getElementById('lumieres').scrollIntoView({ block: 'center', behavior: 'instant' })");
    await attendre(100);
    const grands = "[...document.querySelectorAll('.defile > * > *')].findIndex((e) => Number(getComputedStyle(e).scale) > 0.99)";
    assert.equal(await page.jouer(grands), 0);
    const [x, y] = await page.jouer("(() => { const r = document.querySelector('.defile-cadre').getBoundingClientRect(); return [r.right - 20, r.bottom - 22]; })()");
    await page.cliquer(x, y);
    // Il avance d'un écran, pas d'une carte : la troisième ou la quatrième ici, la deuxième sur un téléphone.
    await jusqua(page, `document.getElementById('lumieres').scrollLeft > 300 && ${grands} > 1`);
  }],
  'rien ne déborde sur un téléphone, dans les deux thèmes': [{ largeur: 360, hauteur: 740 }, async (page) => {
    for (let tour = 0; tour < 2; tour += 1) {
      assert.deepEqual(await page.jouer("[document.documentElement.scrollWidth <= innerWidth, [...document.querySelectorAll('#envies label')].every((l) => l.scrollWidth <= l.clientWidth)]"), [true, true]);
      await toucher(page, '#theme');
      await attendre(100);
    }
  }],
};

/** Ce que coûte chaque geste : mises en page, plus long écart entre deux images. */
async function mesurer(page) {
  const table = {};
  const gestes = {
    repos: () => {},
    'choisir une réponse': () => toucher(page, '#envies label:nth-of-type(3)'),
    'revenir à « Partout »': () => toucher(page, '#envies label:nth-of-type(1)'),
    'déplier la fiche': () => toucher(page, CARTE),
    'replier la fiche': () => toucher(page, '#fiche .bouton'),
    'défiler la pile, 60 images': () => page.jouer(`(async () => { const r = document.getElementById('journee').getBoundingClientRect(); const d = r.top + scrollY - 200;
      for (let k = 0; k < 60; k += 1) { scrollTo({ top: d + k * 12, behavior: 'instant' }); await new Promise((f) => requestAnimationFrame(f)); } })()`),
  };
  for (const [nom, agir] of Object.entries(gestes)) {
    await page.jouer(`(() => { const r = globalThis.releve = { pire: 0, fini: false, n: 0 }; let avant;
      const image = (t) => { if (avant !== undefined) { r.pire = Math.max(r.pire, t - avant); r.n += t - avant > 25 ? 1 : 0; } avant = t; if (!r.fini) requestAnimationFrame(image); }; requestAnimationFrame(image); })()`);
    await attendre(100);
    const avant = await page.compteurs();
    await agir();
    await attendre(900);
    const apres = await page.compteurs();
    const { pire, n } = await page.jouer('globalThis.releve.fini = true, globalThis.releve');
    table[nom] = { 'plus long écart, ms': Math.round(pire * 10) / 10, 'images perdues': n, 'mises en page': apres.LayoutCount - avant.LayoutCount, 'calculs de style': apres.RecalcStyleCount - avant.RecalcStyleCount };
  }
  console.table(table);
}

/** Nom de l'essai → ce qu'il fait, dans une page neuve. @param {string} adresse */
export const essaisDuCarnet = (adresse, aJouer = essais) => Object.fromEntries(Object.entries(aJouer).map(([nom, [reglages, essayer]]) => [nom, async () => {
  const page = await conduire(`${adresse}/exemple/carnet.html`, reglages);
  try {
    await attendre(300);
    await essayer(page);
    assert.deepEqual(page.erreurs, []);
  } finally {
    await page.fermer();
  }
}]));

if (process.argv[1] !== undefined && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const { serveur, adresse } = await demarrer({ port: 0 });
  const mot = process.argv.slice(2).find((m) => !m.startsWith('--')) ?? '';
  const aJouer = process.argv.includes('--mesurer') ? { mesures: [{}, mesurer] } : essais;
  try {
    for (const [nom, essayer] of Object.entries(essaisDuCarnet(adresse, aJouer)).filter(([n]) => n.includes(mot))) {
      await essayer().then(() => console.log(`ok     ${nom}`), (erreur) => {
        process.exitCode = 1;
        console.log(`ÉCHEC  ${nom}\n       ${erreur.message}`);
      });
    }
  } finally {
    serveur.close();
    serveur.closeAllConnections?.();
  }
}
