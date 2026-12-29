// Neuf gestes sur un grand tableau, ceux que mesure le banc public js-framework-benchmark, refaits à la maison : le noyau
// contre du JavaScript nu écrit pour aller vite. L'image : un tour de piste chronométré chez soi. Il dit où l'on perd du temps,
// pas quel serait le classement : ce n'est ni la même piste, ni le même chronomètre, et la note n'est pas comparable.
//
// À la console de la page d'essais : (await import('/essais/navigateur/neuf-gestes.js')).mesurer()

import { el, liste, lot, portee, signal } from '../../noyau/noyau.js';

const MOTS = [['Petite', 'Grande', 'Vieille', 'Jolie', 'Étrange', 'Longue', 'Brave'], ['rouge', 'verte', 'bleue', 'noire', 'blanche'],
  ['table', 'lampe', 'maison', 'route', 'voiture', 'chaise', 'cloche', 'bougie']];
let numero = 0;
const fabriquer = (combien) => Array.from({ length: combien }, () => {
  numero += 1;
  const [adjectif, couleur, nom] = MOTS.map((mots, i) => mots[(numero * (7 + 4 * i)) % mots.length]);
  return { id: numero, texte: `${adjectif} ${nom} ${couleur}` };
});

/** Le tableau avec le noyau : un signal pour les lignes, un par texte, un pour la ligne choisie. */
function avecLeNoyau() {
  const lignes = signal([]);
  const choisie = signal(null);
  const vivante = ({ id, texte }) => ({ id, texte: signal(texte) });
  const { valeur: table, liberer } = portee(() => el('table', {}, el('tbody', {}, liste(lignes, {
    cle: (ligne) => ligne.id,
    rendre: (ligne) => {
      const { id, texte } = ligne.regarder();
      return el('tr', { classe: () => (choisie.lire() === id ? 'choisie' : null) }, [
        el('td', { texte: id }), el('td', {}, el('a', { texte })), el('td', {}, el('a', {}, el('span', { 'aria-hidden': 'true' }))), el('td')]);
    },
  }))));
  return {
    table,
    liberer,
    poser: (donnees) => lignes.ecrire(donnees.map(vivante)),
    ajouter: (donnees) => lignes.ecrire([...lignes.regarder(), ...donnees.map(vivante)]),
    modifier: () => lot(() => lignes.regarder().forEach((ligne, i) => i % 10 === 0 && ligne.texte.modifier((t) => `${t} !!!`))),
    choisir: (rang) => choisie.ecrire(lignes.regarder()[rang].id),
    echanger: () => lignes.modifier((avant) => {
      const apres = [...avant];
      [apres[1], apres[998]] = [avant[998], avant[1]];
      return apres;
    }),
    retirer: (rang) => lignes.modifier((avant) => avant.toSpliced?.(rang, 1) ?? avant.filter((_, i) => i !== rang)),
  };
}

/** Le même tableau sans rien : un modèle cloné, et chaque geste écrit à la main au plus court. */
function aLaMain() {
  const table = document.createElement('table');
  const corps = document.createElement('tbody');
  table.append(corps);
  const modele = document.createElement('tr');
  const [td, lien, croix] = ['td', 'a', 'span'].map((nom) => document.createElement(nom));
  croix.setAttribute('aria-hidden', 'true');
  const cases = [0, 1, 2, 3].map(() => td.cloneNode());
  cases[0].append(' ');
  cases[1].append(lien.cloneNode());
  cases[1].firstChild.append(' ');
  cases[2].append(lien.cloneNode());
  cases[2].firstChild.append(croix);
  modele.append(...cases);
  let lignes = [];
  let choisie = null;
  const creer = ({ id, texte }) => {
    const tr = modele.cloneNode(true);
    tr.firstChild.firstChild.data = id;
    const mot = tr.firstChild.nextSibling.firstChild.firstChild;
    mot.data = texte;
    return { tr, mot };
  };
  const ajouter = (donnees) => {
    for (const d of donnees) {
      const ligne = creer(d);
      lignes.push(ligne);
      corps.appendChild(ligne.tr);
    }
  };
  return {
    table,
    liberer: () => {},
    poser(donnees) {
      corps.replaceChildren();
      lignes = [];
      ajouter(donnees);
    },
    ajouter,
    modifier() {
      for (let i = 0; i < lignes.length; i += 10) {
        lignes[i].mot.data += ' !!!';
      }
    },
    choisir(rang) {
      choisie?.removeAttribute('class');
      choisie = lignes[rang].tr;
      choisie.className = 'choisie';
    },
    echanger() {
      const [une, autre] = [lignes[1], lignes[998]];
      const suivant = autre.tr.nextSibling;
      corps.insertBefore(autre.tr, une.tr);
      corps.insertBefore(une.tr, suivant);
      [lignes[1], lignes[998]] = [autre, une];
    },
    retirer(rang) {
      lignes[rang].tr.remove();
      lignes.splice(rang, 1);
    },
  };
}

// Chaque geste : combien de lignes avant, puis l'action. Le tableau est reposé à neuf avant chaque mesure.
const GESTES = {
  'créer 1 000 lignes': [0, (t, d) => t.poser(d), 1000],
  'remplacer 1 000 lignes': [1000, (t, d) => t.poser(d), 1000],
  'modifier une ligne sur dix, de 10 000': [10000, (t) => t.modifier()],
  'choisir une ligne sur 1 000': [1000, (t) => t.choisir(5)],
  'échanger deux lignes sur 1 000': [1000, (t) => t.echanger()],
  'retirer une ligne sur 1 000': [1000, (t) => t.retirer(5)],
  'créer 10 000 lignes': [0, (t, d) => t.poser(d), 10000],
  'ajouter 1 000 lignes à 10 000': [10000, (t, d) => t.ajouter(d), 1000],
  'vider 10 000 lignes': [10000, (t) => t.poser([])],
};
const FACONS = { noyau: avecLeNoyau, 'à la main': aLaMain };
const releve = Object.fromEntries(Object.keys(GESTES).map((g) => [g, { noyau: [], 'à la main': [] }]));
const enLignes = (table) => [...table.querySelectorAll('tr')].map((tr) => `${tr.className}|${tr.textContent}`).join('\n');

/** Joue des gestes, par petites bouchées (`gestes` : leurs rangs), et garde les temps : script, style et mise en page. */
export function mesurer(passages = 3, gestes = [0, 1, 2, 3, 4, 5, 6, 7, 8]) {
  const noms = Object.keys(GESTES).filter((_, i) => gestes.includes(i));
  const hote = document.createElement('div');
  document.body.append(hote);
  for (let i = 0; i < passages; i += 1) {
    for (const nom of noms) {
      const [avant, action, combien = 0] = GESTES[nom];
      const depart = numero;
      const rendus = (i % 2 === 0 ? ['noyau', 'à la main'] : ['à la main', 'noyau']).map((facon) => {
        numero = depart;
        const tableau = FACONS[facon]();
        hote.replaceChildren(tableau.table);
        tableau.poser(fabriquer(avant));
        const donnees = fabriquer(combien);
        void hote.offsetHeight;
        const debut = performance.now();
        action(tableau, donnees);
        void hote.offsetHeight;
        releve[nom][facon].push(performance.now() - debut);
        const rendu = enLignes(tableau.table);
        tableau.liberer();
        return rendu;
      });
      if (rendus[0] !== rendus[1]) {
        throw new Error(`Les deux tableaux ne montrent pas la même chose : ${nom}.`);
      }
    }
  }
  hote.remove();
  return bilan();
}

// L'horloge du navigateur avance par pas de 0,1 ms : un geste plus court que cela compte pour un pas.
const PAS_DE_L_HORLOGE = 0.1;

/** La médiane de chaque geste, le rapport au JavaScript nu, et la moyenne géométrique des rapports. */
export function bilan() {
  const mediane = (t) => Math.max(PAS_DE_L_HORLOGE, [...t].sort((a, b) => a - b)[t.length >> 1]);
  const lignes = Object.entries(releve).filter(([, t]) => t.noyau.length > 0).map(([nom, t]) => {
    const [noyau, nu] = [mediane(t.noyau), mediane(t['à la main'])];
    return [nom, { mesures: t.noyau.length, noyau: Math.round(noyau * 10) / 10, 'à la main': Math.round(nu * 10) / 10, rapport: noyau / nu }];
  });
  const rapports = lignes.map(([, l]) => l.rapport);
  const moyenne = Math.exp(rapports.reduce((s, r) => s + Math.log(r), 0) / rapports.length);
  return { ...Object.fromEntries(lignes.map(([nom, l]) => [nom, { ...l, rapport: Math.round(l.rapport * 100) / 100 }])),
    'moyenne géométrique': Math.round(moyenne * 100) / 100 };
}
