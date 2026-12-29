// La sonde : les mesures prises dans un vrai navigateur, sur n'importe quelle version du site de critiques. À importer
// depuis la console de la page : const s = await import('/essais/navigateur/sonde.js').
//
// Ce qu'elle mesure vaut pour la machine et le navigateur où elle tourne, et pour rien d'autre.

import { empreinte, enLignes } from './photo.js';

export const TRIS = Object.freeze(['critiques', 'recent', 'ancien', 'titre', 'note']);
export const FRAPPES = Object.freeze(['r', 'ro', 'rom', 'roma', 'rom', 'ro', 'r', '']);

const violations = [];
const erreurs = [];
document.addEventListener('securitypolicyviolation', (e) => {
  violations.push(`${e.violatedDirective} : ${e.blockedURI} ${e.sample}`);
});
window.addEventListener('error', (e) => erreurs.push(e.message));
window.addEventListener('unhandledrejection', (e) => erreurs.push(String(e.reason)));

/** Tout ce qui a mal tourné depuis que la sonde est chargée. */
export function plaintes() {
  return { violations: [...violations], erreurs: [...erreurs] };
}

function* tousLesNoeuds(racine) {
  yield racine;
  for (const enfant of racine.childNodes) {
    yield* tousLesNoeuds(enfant);
  }
}

// Les nœuds déjà vus dans la page, même sortis depuis : une carte qui revient n'est pas neuve.
const connus = new WeakSet();

/**
 * Compte, par MutationObserver, ce qu'une action fait à la vue : nœuds neufs, nœuds déplacés, nœuds revenus (déjà vus,
 * mais sortis entre-temps), nœuds partis.
 */
export async function compter(action) {
  const vue = document.getElementById('vue');
  const presents = new WeakSet(tousLesNoeuds(vue));
  for (const n of tousLesNoeuds(vue)) {
    connus.add(n);
  }
  // Le navigateur livre les relevés dès que le script s'arrête, donc avant la ligne qui suit « await » : on les garde.
  const releves = [];
  const observateur = new MutationObserver((lot) => releves.push(...lot));
  observateur.observe(vue, { childList: true, subtree: true, attributes: true, characterData: true });
  await action();
  releves.push(...observateur.takeRecords());
  observateur.disconnect();
  const vus = { neufs: 0, bouges: 0, revenus: 0, partis: 0, attributs: 0, textes: 0 };
  for (const r of releves) {
    if (r.type === 'attributes') {
      vus.attributs += 1;
    } else if (r.type === 'characterData') {
      vus.textes += 1;
    }
    for (const n of r.addedNodes) {
      if (connus.has(n)) {
        vus[presents.has(n) ? 'bouges' : 'revenus'] += 1;
      } else {
        for (const m of tousLesNoeuds(n)) {
          connus.add(m);
          vus.neufs += 1;
        }
      }
    }
    for (const n of r.removedNodes) {
      vus.partis += n.isConnected ? 0 : [...tousLesNoeuds(n)].length;
    }
  }
  return vus;
}

/** Choisit un tri comme un clic sur son bouton. */
export function trier(valeur) {
  const radio = document.querySelector(`input[type="radio"][name="tri"][value="${valeur}"]`);
  radio.checked = true;
  radio.dispatchEvent(new Event('change', { bubbles: true }));
}

/** Écrit dans la recherche comme une frappe. */
export function saisir(texte) {
  const champ = document.querySelector('input[type="search"]');
  champ.value = texte;
  champ.dispatchEvent(new Event('input', { bubbles: true }));
}

function resumer(durees) {
  const t = [...durees].sort((a, b) => a - b);
  const rang = (p) => Math.round(t[Math.min(t.length - 1, Math.floor(p * t.length))] * 100) / 100;
  // Le premier quart : ce que coûte le geste quand la machine n'est pas dérangée. Il bouge bien moins que la médiane.
  return { q1: rang(0.25), mediane: rang(0.5), p95: rang(0.95), min: rang(0), max: rang(1) };
}

/**
 * Chronomètre des gestes : pour chacun, le temps du script, puis celui du style et de la mise en page qu'il oblige à
 * refaire (lire offsetHeight les force). La peinture n'est pas comptée. Rend les deux médianes et 95es centiles.
 */
export function chronometrer(gestes, passages = 30) {
  const script = [];
  const miseEnPage = [];
  for (let i = 0; i < passages; i += 1) {
    for (const geste of gestes) {
      const debut = performance.now();
      geste();
      const milieu = performance.now();
      void document.documentElement.offsetHeight;
      const fin = performance.now();
      script.push(milieu - debut);
      miseEnPage.push(fin - milieu);
    }
  }
  return { mesures: script.length, script: resumer(script), miseEnPage: resumer(miseEnPage),
    total: resumer(script.map((s, i) => s + miseEnPage[i])) };
}

/**
 * Joue une action avec une règle de style en plus, pour savoir ce qu'elle ferait gagner sans toucher à la feuille du site.
 */
export function avecLaRegle(css, action) {
  const feuille = new CSSStyleSheet();
  feuille.replaceSync(css);
  document.adoptedStyleSheets = [feuille];
  void document.documentElement.offsetHeight;
  try {
    return action();
  } finally {
    document.adoptedStyleSheets = [];
    void document.documentElement.offsetHeight;
  }
}

/**
 * Ce que donnerait « content-visibility: auto » sur les affiches : le navigateur saute celles qui sont loin de l'écran.
 * Un panneau caché ne dessine pas d'images, donc ne décide jamais lesquelles sauter ; on fixe ici ce qu'un écran de
 * 1024 × 768 en garde (15 sur 43, compté après une capture).
 */
export const AFFICHES_HORS_ECRAN_SAUTEES = '.grille > li:nth-child(n + 16) .affiche { content-visibility: hidden; }';

// Sur une machine partagée, une version mesurée pendant que le voisin calcule paraît lente. On ouvre donc une version par
// onglet, et on les mesure à tour de rôle, par petites bouchées : accumuler() ajoute une bouchée, bilan() résume le tout.
const amas = { tri: [], frappe: [], 'tri, affiches sautées': [], 'frappe, affiches sautées': [] };

export function accumuler(passages = 2) {
  for (const [suffixe, css] of [['', null], [', affiches sautées', AFFICHES_HORS_ECRAN_SAUTEES]]) {
    const mesurer = () => {
      for (const [nom, gestes] of [['tri', TRIS.map((t) => () => trier(t))], ['frappe', FRAPPES.map((t) => () => saisir(t))]]) {
        for (let i = 0; i < passages; i += 1) {
          for (const geste of gestes) {
            const debut = performance.now();
            geste();
            const milieu = performance.now();
            void document.documentElement.offsetHeight;
            amas[nom + suffixe].push([milieu - debut, performance.now() - milieu]);
          }
        }
      }
    };
    if (css === null) {
      mesurer();
    } else {
      avecLaRegle(css, mesurer);
    }
  }
  return amas.tri.length;
}

/** Pour chaque geste : script seul, puis total avec la mise en page, au premier quart et à la médiane. */
export function bilan() {
  return Object.fromEntries(Object.entries(amas).map(([nom, mesures]) => {
    const script = resumer(mesures.map(([s]) => s));
    const total = resumer(mesures.map(([s, m]) => s + m));
    return [nom, { mesures: mesures.length, script: [script.q1, script.mediane], total: [total.q1, total.mediane] }];
  }));
}

/** Le relevé du catalogue ouvert : nœuds et temps des tris et des frappes. */
export async function releverLeCatalogue(passages = 30) {
  const noeuds = {};
  for (const tri of TRIS) {
    noeuds[`tri ${tri}`] = await compter(() => trier(tri));
  }
  let neufs = 0;
  for (const texte of FRAPPES) {
    neufs += (await compter(() => saisir(texte))).neufs;
  }
  noeuds['huit frappes, neufs'] = neufs;
  return { noeuds, tris: chronometrer(TRIS.map((t) => () => trier(t)), passages),
    frappes: chronometrer(FRAPPES.map((t) => () => saisir(t)), passages) };
}

/** Le chargement de la page, vu par le navigateur : vagues, octets, étapes, en millisecondes depuis la demande. */
export function releverLeChargement() {
  const [page] = performance.getEntriesByType('navigation');
  const fichiers = performance.getEntriesByType('resource').filter((r) => !r.name.includes('/essais/navigateur/'));
  const octets = (r) => r.encodedBodySize;
  const rond = (x) => Math.round(x);
  return {
    fichiers: fichiers.length + 1,
    octets: fichiers.reduce((total, r) => total + octets(r), octets(page)),
    pageRecue: rond(page.responseEnd),
    dernierFichier: rond(Math.max(...fichiers.map((r) => r.responseEnd))),
    // Un module s'exécute juste avant cet événement : à ce moment, la vue est construite.
    vueConstruite: rond(page.domContentLoadedEventEnd),
    premierContenu: rond(performance.getEntriesByName('first-contentful-paint')[0]?.startTime ?? -1),
    // Les départs groupés à 20 ms près : une vague est un paquet de demandes parties ensemble.
    departs: [...new Set(fichiers.map((r) => rond(r.startTime / 20) * 20))].sort((a, b) => a - b),
  };
}

// ---------------------------------------------------------------------------------------------------------------
// L'empreinte de chaque étape d'une visite : deux versions qui rendent les mêmes empreintes montrent la même page.

const pause = (ms) => new Promise((resoudre) => {
  setTimeout(resoudre, ms);
});

const un = (selecteur) => document.querySelector(selecteur);

function saisirDans(selecteur, valeur, type = 'input') {
  const champ = un(selecteur);
  if (champ.type === 'checkbox') {
    champ.checked = valeur;
  } else {
    champ.value = valeur;
  }
  champ.dispatchEvent(new Event(type, { bubbles: true }));
}

function cliquer(texte) {
  [...document.querySelectorAll('#vue button')].find((b) => b.textContent === texte).click();
}

/** Fait la visite dans le vrai navigateur et rend l'empreinte de chaque étape, avec les nœuds neufs de chacune. */
export async function prendreLesEmpreintes() {
  const releve = {};
  const etape = async (nom, action) => {
    const { neufs } = await compter(async () => {
      await action();
      await pause(30);
    });
    releve[nom] = [empreinte([document.title, ...enLignes(document.body)].join('\n')), neufs];
  };
  const aller = (ancre) => () => {
    location.hash = ancre;
  };
  await etape('accueil', aller('#/'));
  await etape('catalogue', aller('#/catalogue'));
  const fiches = [...document.querySelectorAll('.grille a')].map((a) => a.getAttribute('href'));
  for (const tri of TRIS) {
    await etape(`tri ${tri}`, () => trier(tri));
  }
  for (const [i, texte] of FRAPPES.entries()) {
    await etape(`frappe ${i + 1}`, () => saisir(texte));
  }
  await etape('pays', () => saisirDans('select', 'France', 'change'));
  await etape('année', () => saisirDans('#filtre-de', '1960'));
  await etape('année impossible', () => saisirDans('#filtre-a', '1200'));
  await etape('réinitialiser', () => cliquer('Réinitialiser'));
  await etape('salle vide', () => saisir('zzzz'));
  await etape('tout réafficher', () => cliquer('Tout réafficher'));
  await etape('partir', aller('#/methode'));
  for (const fiche of fiches) {
    await etape(fiche, aller(fiche));
    if (un('.divulgache-bouton') !== null) {
      await etape(`${fiche} ouvert`, () => un('.divulgache-bouton').click());
      await etape(`${fiche} refermé`, () => un('.divulgache-bouton').click());
    }
  }
  const envoyer = () => un('form').requestSubmit();
  await etape('envoi vide', envoyer);
  await etape('note', () => un('.choix-note input:nth-of-type(8)').click());
  await etape('texte', () => saisirDans('textarea', 'Une phrase qui dit quelque chose du film. '.repeat(20)));
  await etape('critère', () => saisirDans('.grille-criteres select', '6', 'change'));
  await etape('publier', envoyer);
  await etape('supprimer ?', () => cliquer('Supprimer'));
  await etape('annuler', () => cliquer('Annuler'));
  await etape('supprimer ? encore', () => cliquer('Supprimer'));
  await etape('confirmer', () => cliquer('Confirmer la suppression'));
  await etape('adresse inconnue', aller('#/nulle/part'));
  return releve;
}

// ---------------------------------------------------------------------------------------------------------------
// Les oublis : combien de nœuds des pages quittées restent en mémoire ?

let suivis = 0;
let ramasses = 0;
// Le navigateur prévient ici quand il a repris la mémoire d'un nœud suivi. Suivre ne le retient pas.
const registre = new FinalizationRegistry(() => {
  ramasses += 1;
});

/** Fait cent changements de vue, en suivant chaque nœud de chaque page, et finit sur une page qui n'est pas suivie. */
export async function suivreCentPages(tours = 25) {
  const aller = async (ancre) => {
    if (location.hash !== ancre) {
      location.hash = ancre;
      await new Promise((resoudre) => {
        addEventListener('hashchange', resoudre, { once: true });
      });
      await pause(0);
    }
  };
  await aller('#/catalogue');
  const fiches = [...document.querySelectorAll('.grille a')].map((a) => a.getAttribute('href'));
  for (let i = 0; i < tours; i += 1) {
    for (const ancre of [fiches[i], '#/methode', '#/', '#/catalogue']) {
      await aller(ancre);
      if (ancre === '#/catalogue') {
        trier('titre');
        saisir('zzzz');
        saisir('');
        trier('note');
      }
      for (const noeud of tousLesNoeuds(document.getElementById('vue').firstChild)) {
        registre.register(noeud);
        suivis += 1;
      }
    }
  }
  await aller('#/methode');
  return suivis;
}

/**
 * Compte les nœuds suivis que le navigateur n'a pas repris. Il ne fait le grand ménage que si la mémoire monte : on en
 * occupe un peu, on la rend, et on recommence. Zéro prouve qu'il n'y a pas de fuite ; un reste demande d'insister. Un
 * panneau caché ne dessine rien et garde les animations en attente, donc leurs pages : y faire une ou deux captures avant.
 */
export async function compterLesOublis(essais = 8) {
  for (let i = 0; i < essais && ramasses < suivis; i += 1) {
    const place = Array.from({ length: 1_000_000 }, (_, j) => ({ j }));
    await pause(100);
    place.length = 0;
    await pause(100);
  }
  return { suivis, oublies: suivis - ramasses };
}
