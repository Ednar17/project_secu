// Le budget qui demande un vrai navigateur : le premier rendu, le coût d'une mise à jour, et ce qui reste en mémoire ensuite. Le reste du
// budget (les poids, le travail compté nœud par nœud) est gardé à chaque commit par essais/budget/.
//
// Lancement : node outils/mesurer-budget.js [--fois 5]     sort en erreur si une ligne dépasse.
//
//   premier rendu   le petit exemple, processeur ralenti quatre fois, 150 ms d'attente par réponse et 200 Ko/s : un téléphone modeste, imité
//   mise à jour     mille lignes fabriquées par le noyau, mesurées jusqu'à la mise en page comprise, processeur à pleine vitesse
//   mémoire         le ramasse-miettes passe, puis le navigateur compte lui-même ses nœuds, ses écouteurs et ses octets
//
// Un temps dépend de la machine : les plafonds laissent de la marge, et disent « régression franche », pas « un peu plus lent ».

import { BUDGET } from './budget.js';
import { conduire } from './navigateur.js';
import { demarrer } from './serveur.js';

const fois = process.argv.includes('--fois') ? Number(process.argv[process.argv.indexOf('--fois') + 1]) : 5;
const attendre = (ms) => new Promise((resoudre) => {
  setTimeout(resoudre, ms);
});
const mediane = (valeurs) => [...valeurs].sort((a, b) => a - b)[Math.floor(valeurs.length / 2)];
const arrondir = (n) => Math.round(n * 100) / 100;

async function premierRendu() {
  const reseau = await demarrer({ port: 0, latence: 150, debit: 200 });
  const releves = [];
  try {
    for (let k = 0; k < fois; k += 1) {
      const page = await conduire('about:blank', { largeur: 390, hauteur: 844 });
      try {
        await page.demander('Emulation.setCPUThrottlingRate', { rate: 4 });
        await page.demander('Page.navigate', { url: `${reseau.adresse}/exemple/index.html` });
        let pret = false;
        for (let tour = 0; tour < 100 && !pret; tour += 1) {
          await attendre(100);
          // Pendant la navigation, la page qu'on interroge peut disparaître : on redemande.
          pret = await page.jouer("performance.getEntriesByName('first-contentful-paint').length > 0 && document.querySelector('.achat') !== null").catch(() => false);
        }
        await attendre(300);
        const releve = await page.jouer(`(async () => [performance.getEntriesByName('first-contentful-paint')[0].startTime,
          await new Promise((r) => new PerformanceObserver((l) => r(l.getEntries().at(-1).startTime)).observe({ type: 'largest-contentful-paint', buffered: true }))])()`);
        releves.push(releve);
      } finally {
        await page.fermer();
      }
    }
  } finally {
    reseau.serveur.close();
    reseau.serveur.closeAllConnections?.();
  }
  return { premierRendu: arrondir(mediane(releves.map(([fcp]) => fcp))), contenuPrincipal: arrondir(mediane(releves.map(([, lcp]) => lcp))) };
}

/** Joué dans la page. */
async function banc(tours) {
  const { el, liste, portee, signal } = await import('/noyau/noyau.js');
  const mediane = (v) => [...v].sort((a, b) => a - b)[v.length >> 1];
  const [creer, une, toutes, inverser] = [[], [], [], []];
  const chrono = (ou, action) => {
    const debut = performance.now();
    action();
    document.body.getBoundingClientRect();
    ou.push(performance.now() - debut);
  };
  for (let tour = 0; tour < tours; tour += 1) {
    const place = document.body.appendChild(document.createElement('div'));
    const lignes = signal([]);
    const { liberer } = portee(() => place.append(el('ul', {}, liste(lignes, { cle: (l) => l.id, rendre: (l) => el('li', { classe: () => (l.lire().pris ? 'pris' : '') },
      [() => l.lire().nom, el('button', { type: 'button', texte: 'Retirer', ecouter: { click() {} } })]) }))));
    chrono(creer, () => lignes.ecrire(Array.from({ length: 1000 }, (_, id) => ({ id, nom: `Ligne ${id}`, pris: false }))));
    for (let k = 0; k < 20; k += 1) {
      chrono(une, () => lignes.modifier((l) => l.map((x) => (x.id === k * 50 ? { ...x, nom: `Changée ${tour}` } : x))));
    }
    chrono(toutes, () => lignes.modifier((l) => l.map((x) => ({ ...x, nom: `${x.nom} !` }))));
    chrono(inverser, () => lignes.modifier((l) => [...l].reverse()));
    liberer();
    place.remove();
  }
  return { creerMilleLignes: mediane(creer), changerUneLigne: mediane(une), changerMilleLignes: mediane(toutes), inverserMilleLignes: mediane(inverser) };
}

/** Ce que le navigateur compte, une fois le ramasse-miettes passé. */
async function compter(page) {
  for (let k = 0; k < 3; k += 1) {
    await page.demander('HeapProfiler.collectGarbage');
    await attendre(50);
  }
  const { nodes, jsEventListeners } = await page.demander('Memory.getDOMCounters');
  return { noeuds: nodes, ecouteurs: jsEventListeners, octets: (await page.compteurs()).JSHeapUsedSize };
}

const TEMOIN = 'témoin : une fuite exprès';
/**
 * Des gestes qui reviennent à leur point de départ, et combien de fois : ce qui a grossi entre la chauffe (un tiers en plus) et la fin est une
 * fuite. Chrome ignore les changements d'adresse au-delà de deux cents en dix secondes : celui-là va moins vite, donc moins longtemps.
 */
const GESTES = [
  ['exemple : changer de page', '/exemple/index.html', 300, `for (const a of ['#/aide', '#/']) { location.hash = a; await new Promise((r) => setTimeout(r, 55)); }`],
  ['exemple : cocher, décocher', '/exemple/index.html', 1000, "document.querySelector('.achat input').click(); document.querySelector('.achat input').click();"],
  ['exemple : cacher, montrer', '/exemple/index.html', 1000, "document.querySelector('.filtre input').click(); document.querySelector('.filtre input').click();"],
  ['recettes : changer d’onglet', '/recettes/index.html', 300, "for (const o of ['dessin', 'article', 'pendule']) { document.getElementById('onglet-' + o).click(); await new Promise(requestAnimationFrame); }"],
  ['recettes : ouvrir, fermer un mot', '/recettes/index.html', 1000, "const m = document.querySelector('#pendule [data-mot]'); m.click(); m.click();"],
  ['mouvements : changer de thème', '/exemple/mouvements.html', 300, "document.getElementById('theme').click(); await new Promise((r) => setTimeout(r, 20));"],
  // Le témoin : une fuite écrite exprès, un nœud et un écouteur par tour. Si l'outil ne la voit pas, ses zéros ne prouvent rien.
  [TEMOIN, '/exemple/index.html', 300, "(globalThis.garde ??= []).push(document.createElement('p')); addEventListener('x', () => {});"],
];

async function fuites(adresse) {
  const table = {};
  for (const [nom, chemin, tours, geste] of GESTES) {
    dire(nom);
    const page = await conduire(`${adresse}${chemin}`);
    try {
      await attendre(1000);
      const serie = (n) => page.jouer(`(async () => { for (let k = 0; k < ${n}; k += 1) { ${geste} } })()`);
      await serie(Math.ceil(tours / 3));
      const avant = await compter(page);
      await serie(tours);
      const apres = await compter(page);
      table[nom] = { tours, 'nœuds': apres.noeuds - avant.noeuds, 'écouteurs': apres.ecouteurs - avant.ecouteurs, 'Ko': arrondir((apres.octets - avant.octets) / 1024) };
      if (page.erreurs.length > 0) {
        throw new Error(`${nom} : ${page.erreurs[0]}`);
      }
    } finally {
      await page.fermer();
    }
  }
  return table;
}

/** Où l'on en est, sur la sortie des erreurs : la série entière prend quelques minutes. */
const dire = (quoi) => console.error(`… ${quoi}`);
dire('premier rendu');
const obtenu = await premierRendu();
const { serveur, adresse } = await demarrer({ port: 0 });
try {
  dire('mises à jour');
  const page = await conduire(`${adresse}/exemple/index.html`);
  try {
    const temps = await page.jouer(`(${banc})(${fois * 3})`);
    Object.assign(obtenu, Object.fromEntries(Object.entries(temps).map(([nom, ms]) => [nom, arrondir(ms)])));
    obtenu.navigateur = (await page.demander('Browser.getVersion')).product;
  } finally {
    await page.fermer();
  }
  const table = await fuites(adresse);
  const { navigateur, ...mesures } = obtenu;
  const depasses = [];
  console.table(Object.fromEntries(Object.entries(mesures).map(([nom, ms]) => {
    if (!(ms <= BUDGET.navigateur[nom])) {
      depasses.push(nom);
    }
    return [nom, { ms, plafond: BUDGET.navigateur[nom] }];
  })));
  console.table(table);
  for (const [nom, ligne] of Object.entries(table)) {
    if (nom === TEMOIN) {
      if (ligne['nœuds'] < ligne.tours || ligne['écouteurs'] < ligne.tours) {
        depasses.push('le témoin n’est pas vu : la mesure des fuites ne vaut rien');
      }
    } else if (ligne['nœuds'] > BUDGET.navigateur.noeudsOublies || ligne['écouteurs'] > BUDGET.navigateur.ecouteursOublies || ligne.Ko > BUDGET.navigateur.koOublies) {
      depasses.push(nom);
    }
  }
  console.log(`${navigateur}, ${fois} passages. ${depasses.length === 0 ? 'Le budget tient.' : `DÉPASSÉ : ${depasses.join(' ; ')}`}`);
  process.exitCode = depasses.length > 0 ? 1 : 0;
} finally {
  serveur.close();
  serveur.closeAllConnections?.();
}
