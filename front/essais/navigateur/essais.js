// Les essais communs (essais/commun/) dans ce navigateur, sous la même politique que les sites, plus ceux qui n'ont de sens
// qu'ici : la politique elle-même, et le dessin. Aucune violation n'est admise, sauf celles que les témoins provoquent exprès.
import { creerGabarits } from '../../noyau/dom.js';
import { adressePermise } from '../../noyau/regles.js';
import { ADRESSES_HONNETES } from '../commun/adresses.js';
import { essaisDuDom } from '../commun/dom.js';
import { essaisDuGraphique } from '../commun/graphique.js';
import { essaisDesMessages } from '../commun/messages.js';
import { essaisDeLaPage } from '../commun/page.js';
import { essaisDuSvg } from '../commun/svg.js';
import { egal, leve, vrai } from '../commun/verifier.js';
import { Saute, essaisDuGraphiqueAuNavigateur } from './graphique.js';
import { essaisDeSolidite } from './solidite.js';
import { essaisDesTransitionsAuNavigateur } from './transitions.js';

const inscrits = [];
const violations = [];
const erreurs = [];
document.addEventListener('securitypolicyviolation', (e) => violations.push(`${e.violatedDirective} : ${e.sample}`));
window.addEventListener('error', (e) => erreurs.push(e.message));
const test = (nom, action) => inscrits.push([nom, action]);
const racine = document.getElementById('atelier');

function* tousLesNoeuds(noeud) {
  yield noeud;
  for (const enfant of noeud.childNodes) {
    yield* tousLesNoeuds(enfant);
  }
}

// Les nœuds déjà vus dans la page, même sortis depuis : une ligne qui revient de la réserve n'est pas neuve.
const connus = new WeakSet();

/** Les mêmes comptes que le faux DOM, pris par le navigateur lui-même (MutationObserver). */
function compter(action) {
  const presents = new WeakSet(tousLesNoeuds(racine));
  for (const n of tousLesNoeuds(racine)) {
    connus.add(n);
  }
  const observateur = new MutationObserver(() => {});
  observateur.observe(racine, { childList: true, subtree: true });
  action();
  const releves = observateur.takeRecords();
  observateur.disconnect();
  const compte = { crees: 0, deplaces: 0, retires: 0 };
  for (const { addedNodes, removedNodes } of releves) {
    for (const n of addedNodes) {
      if (connus.has(n)) {
        compte.deplaces += presents.has(n) ? 1 : 0;
      } else {
        for (const m of tousLesNoeuds(n)) {
          connus.add(m);
          compte.crees += 1;
        }
      }
    }
    compte.retires += [...removedNodes].filter((n) => !n.isConnected).length;
  }
  return compte;
}

const banc = {
  test,
  racine,
  compter,
  nouvelAtelier: () => racine.appendChild(document.createElement('div')),
  evenement: (type) => new Event(type, { bubbles: true, cancelable: true }),
  sansMoveBefore(action) {
    const vrais = [Element.prototype, DocumentFragment.prototype].map((p) => [p, Object.getOwnPropertyDescriptor(p, 'moveBefore')]);
    for (const [p] of vrais) {
      delete p.moveBefore;
    }
    try {
      egal(racine.moveBefore, undefined);
      action();
    } finally {
      for (const [p, d] of vrais.filter(([, x]) => x !== undefined)) {
        Object.defineProperty(p, 'moveBefore', d);
      }
    }
  },
};

for (const essais of [essaisDuDom, essaisDeLaPage, essaisDuSvg, essaisDesMessages, essaisDeSolidite, essaisDuGraphique, essaisDuGraphiqueAuNavigateur,
  essaisDesTransitionsAuNavigateur]) {
  essais(banc);
}

test('les adresses permises : ce navigateur les lit chez nous ou en https, jamais ailleurs', () => {
  const lien = document.createElement('a');
  for (const adresse of ADRESSES_HONNETES) {
    vrai(adressePermise(adresse), adresse);
    lien.setAttribute('href', adresse);
    vrai(lien.protocol === 'https:' || lien.origin === location.origin, JSON.stringify([adresse, lien.href]));
  }
});

test('les noms pris : chacun de ceux de ce navigateur est refusé sur un élément nommé ; avec un préfixe et un tiret, aucun', () => {
  const nomsDe = (objet) => (objet === null ? [] : [...Object.getOwnPropertyNames(objet), ...nomsDe(Object.getPrototypeOf(objet))]);
  const { el } = creerGabarits(undefined, undefined, () => {});
  const noms = new Set([...nomsDe(Document.prototype), ...nomsDe(HTMLFormElement.prototype)]);
  vrai(noms.size > 400, `${noms.size} noms`);
  for (const nom of noms) {
    egal([el('img', { id: nom, alt: '' }).id, el('input', { name: nom }).name], ['', ''], nom);
    egal(el('img', { id: `affiche-${nom}`, alt: '' }).id, `affiche-${nom}`);
  }
});

test('la politique est bien en vigueur : les témoins interdits sont refusés', () => {
  const avant = violations.length;
  leve(() => {
    document.createElement('div').innerHTML = '<b>témoin</b>';
  }, /TrustedHTML/);
  leve(() => trustedTypes.createPolicy('temoin', {}), /disallowed|Policy/);
  temoins += 1;
  vrai(violations.length >= avant);
});

test('ce que la politique laisse faire à un site porté : un style posé seul et import() oui, un Worker non', async () => {
  // Trois gestes du laboratoire. Le Worker demanderait une politique Trusted Types nommée : « 'none' » n'en permet aucune.
  const bulle = racine.appendChild(document.createElement('div'));
  bulle.style.transform = 'translate(3px)';
  egal(getComputedStyle(bulle).transform, 'matrix(1, 0, 0, 1, 3, 0)');
  vrai((await import('../../noyau/svg.js')).svg instanceof Function);
  for (const adresse of ['témoin.js', new URL('témoin.js', location.href)]) {
    leve(() => new Worker(adresse, { type: 'module' }), /TrustedScriptURL/);
  }
});

let temoins = 0;
const bilan = document.getElementById('bilan');
const echecs = document.getElementById('echecs');

async function jouer() {
  const rates = [];
  const sautes = [];
  temoins = 0;
  violations.length = 0;
  erreurs.length = 0;
  echecs.replaceChildren();
  // Sans le focus du système, un navigateur n'annonce ni « focus » ni « blur ». Un clic sur « Rejouer » le donne.
  const focus = document.hasFocus() ? 'avec' : 'sans';
  for (const [nom, action] of inscrits) {
    try {
      await action();
    } catch (erreur) {
      (erreur instanceof Saute ? sautes : rates).push(`${nom} : ${erreur.message}`);
    }
    racine.replaceChildren();
  }
  // Les violations sont annoncées après coup : on leur laisse le temps d'arriver.
  setTimeout(() => {
    // Le navigateur ne cite que quarante caractères : d'un Worker témoin, on ne voit pas toujours le nom.
    const subies = violations.filter((v) => !/témoin|Worker constructor/.test(v) && !v.startsWith('trusted-types'));
    rates.push(...subies.map((v) => `violation : ${v}`), ...erreurs.map((e) => `erreur : ${e}`));
    if (temoins === 0 || violations.length === subies.length) {
      rates.push('les témoins n’ont provoqué aucune violation : la politique n’est pas en vigueur');
    }
    bilan.textContent = `${inscrits.length} essais, ${rates.length} échec(s), ${sautes.length} sauté(s), page ${focus} le focus.`;
    for (const texte of [...rates, ...sautes.map((s) => `sauté : ${s}`)]) {
      const li = document.createElement('li');
      li.textContent = texte;
      echecs.append(li);
    }
  }, 200);
}

document.getElementById('rejouer').addEventListener('click', jouer);
jouer();
