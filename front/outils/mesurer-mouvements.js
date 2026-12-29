// Ce que coûte chaque mouvement de la démonstration, dans un vrai navigateur : un vrai clic sur « Rejouer », puis une seconde et demie
// d'observation.
//
// Lancement : node outils/mesurer-mouvements.js [--fois 5] [--calme] [--trace] [mot du nom d'une vignette]
//
//   réponse       du clic à l'image suivante, en ms (ce que mesure INP) ; le navigateur l'arrondit à 8 ms
//   image         le plus long écart entre deux images, en ms ; 17 est parfait à 60 images par seconde
//   perdues       les écarts de plus de 25 ms
//   au clic       ceux qui commencent avec le clic : les autres viennent de la machine, la ligne « repos » en a autant
//   longues       les tâches de plus de 50 ms
//   mises en page, styles   combien de fois le navigateur a refait l'un ou l'autre
//   fil           le temps passé sur le fil principal, en ms, observation comprise (une page au repos : ligne « repos »)
//   avec --trace : refait, éléments   le plus long calcul de style, en ms, et sur combien d'éléments. Le relevé ralentit la page : pas les
//                                      autres colonnes en même temps

import { conduire } from './navigateur.js';
import { demarrer } from './serveur.js';

const DUREE = 1500;
const OBSERVER = `(() => {
  const releve = globalThis.releve = { images: [], clic: Infinity, longues: 0, reponse: 0, fini: false };
  new PerformanceObserver((liste) => { releve.longues += liste.getEntries().length; }).observe({ type: 'longtask' });
  new PerformanceObserver((liste) => {
    for (const { name, duration } of liste.getEntries()) if (/^(pointer|mouse)(down|up)$|^click$/.test(name)) releve.reponse = Math.max(releve.reponse, duration);
  }).observe({ type: 'event', durationThreshold: 16 });
  addEventListener('click', () => { releve.clic = performance.now(); }, { once: true, capture: true });
  let avant;
  const image = (instant) => {
    if (avant !== undefined) releve.images.push([instant - avant, avant - releve.clic]);
    avant = instant;
    if (!releve.fini) requestAnimationFrame(image);
  };
  requestAnimationFrame(image);
})()`;
const attendre = (ms) => new Promise((resoudre) => {
  setTimeout(resoudre, ms);
});
const mediane = (valeurs) => [...valeurs].sort((a, b) => a - b)[Math.floor(valeurs.length / 2)];
const arrondir = (n) => Math.round(n * 10) / 10;

async function observer(page, agir) {
  await page.jouer(OBSERVER);
  await attendre(100);
  const avant = await page.compteurs();
  await agir();
  await attendre(DUREE);
  const apres = await page.compteurs();
  const { images: relevees, longues, reponse } = await page.jouer('globalThis.releve.fini = true, globalThis.releve');
  const images = relevees.map(([ms]) => ms);
  const ecart = (nom) => apres[nom] - avant[nom];
  return {
    'réponse': reponse, image: arrondir(Math.max(...images)), perdues: images.filter((ms) => ms > 25).length,
    // Une image de marge avant : celle pendant laquelle le clic arrive.
    'au clic': relevees.filter(([ms, depuis]) => ms > 25 && depuis !== null && Math.abs(depuis) < 17).length, longues,
    'mises en page': ecart('LayoutCount'), styles: ecart('RecalcStyleCount'), fil: arrondir(ecart('TaskDuration') * 1000),
  };
}

/** Le plus long calcul de style, dans le relevé du navigateur. */
async function relever(page, agir) {
  const evenements = await page.tracer(async () => {
    await agir();
    await attendre(DUREE);
  });
  const { dur = 0, args } = evenements.filter(({ name, ph }) => name === 'UpdateLayoutTree' && ph === 'X').sort((a, b) => b.dur - a.dur)[0] ?? {};
  return { refait: arrondir(dur / 1000), 'éléments': args?.elementCount ?? 0 };
}

const lire = (nom, defaut) => {
  const rang = process.argv.indexOf(`--${nom}`);
  return rang === -1 ? defaut : Number(process.argv[rang + 1]);
};
const fois = lire('fois', 5);
const filtre = process.argv.slice(2).find((mot, rang, mots) => !mot.startsWith('--') && mots[rang - 1] !== '--fois') ?? '';
const { serveur, adresse } = await demarrer({ port: 0 });
let page;
try {
  page = await conduire(`${adresse}/exemple/mouvements.html`, { calme: process.argv.includes('--calme') });
  const noms = (await page.jouer("[...document.querySelectorAll('.vignette:has(.rejouer)')].map((v) => v.id)")).filter((nom) => nom.includes(filtre));
  const table = {};
  for (const nom of ['repos', ...noms]) {
    const releves = [];
    for (let k = 0; k < fois; k += 1) {
      const place = nom === 'repos' ? null : await page.jouer(`(() => {
        // Une fenêtre restée ouverte prendrait le clic pour elle : un passage sur deux mesurerait sa sortie.
        document.querySelectorAll('dialog[open]').forEach((fenetre) => fenetre.close());
        document.getElementById(${JSON.stringify(nom)}).scrollIntoView({ block: 'center', behavior: 'instant' });
        const { left, top, width, height } = document.querySelector(${JSON.stringify(`#${nom} .rejouer`)}).getBoundingClientRect();
        return [left + width / 2, top + height / 2];
      })()`);
      await attendre(700);
      releves.push(await (process.argv.includes('--trace') ? relever : observer)(page, () => (place === null ? undefined : page.cliquer(...place))));
    }
    table[nom] = Object.fromEntries(Object.keys(releves[0]).map((cle) => [cle, mediane(releves.map((r) => r[cle]))]));
  }
  console.table(table);
  console.log(`Médianes de ${fois} passages ; ${(await page.demander('Browser.getVersion')).product}.`);
  page.erreurs.forEach((erreur) => console.log(`ERREUR ${erreur}`));
  process.exitCode = page.erreurs.length > 0 ? 1 : 0;
} finally {
  await page?.fermer();
  serveur.close();
  serveur.closeAllConnections?.();
}
