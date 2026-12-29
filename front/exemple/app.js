// Le petit exemple : une liste de courses. Chaque notion du noyau y sert une fois ; COMMENT-CA-MARCHE.md le raconte.

import { derive, ecouter, effet, el, lier, liste, lot, portee, scene, si, signal } from '../noyau/noyau.js';
import { choisirLeTheme } from '../recettes/theme.js';

/** @typedef {{ id: number, nom: string, pris: boolean }} Achat */

// 1. Ce qu'on sait : des signaux. Ce qui s'en déduit : des dérivés.
const achats = signal(/** @type {Achat[]} */ ([
  { id: 1, nom: 'Pain', pris: false }, { id: 2, nom: 'Café', pris: true }, { id: 3, nom: 'Olives', pris: false },
]));
const cacherLesPris = signal(false);
const affiches = derive(() => achats.lire().filter((achat) => !(achat.pris && cacherLesPris.lire())));
const restants = derive(() => achats.lire().filter((achat) => !achat.pris).length);
let dernierId = 3;

// 2. Ce qu'on peut faire : des fonctions qui écrivent. Toujours un tableau neuf : c'est à lui qu'on voit le changement.

/** @param {string} nom */
function ajouter(nom) {
  dernierId += 1;
  const neuf = { id: dernierId, nom, pris: false };
  achats.modifier((avant) => [...avant, neuf]);
}

/** @param {number} id @param {boolean} pris */
function cocher(id, pris) {
  achats.modifier((avant) => avant.map((achat) => (achat.id === id ? { ...achat, pris } : achat)));
}

/** @param {number} id */
function retirer(id) {
  achats.modifier((avant) => avant.filter((achat) => achat.id !== id));
}

/**
 * Fait un geste depuis une commande d'une ligne. Si la ligne s'en va avec le focus, il passe à la même commande de la voisine, ou au
 * titre s'il n'y en a plus : au clavier, on ne repart pas du haut de la page.
 * @param {HTMLElement} commande @param {() => void} geste
 */
function sansPerdreLeFocus(commande, geste) {
  const ligne = /** @type {HTMLElement} */ (commande.closest('li'));
  const lignes = [...document.querySelectorAll('.achat')];
  const rang = lignes.indexOf(ligne);
  const avaitLeFocus = document.activeElement === commande;
  geste();
  if (avaitLeFocus && !ligne.isConnected) {
    const voisine = lignes[rang + 1] ?? lignes[rang - 1];
    /** @type {HTMLElement | null} */ (voisine?.querySelector(commande.localName) ?? document.querySelector('h1'))?.focus();
  }
}

// 3. Ce qu'on voit : chaque élément est créé une fois ; seuls ses trous liés (les fonctions et les signaux) bougent.

/** @param {import('../noyau/noyau.js').Lecture<Achat>} achat */
function ligne(achat) {
  const { id } = achat.regarder();
  return el('li', { classe: () => (achat.lire().pris ? 'achat pris' : 'achat') }, [
    el('label', {}, [
      el('input', { type: 'checkbox', coche: () => achat.lire().pris,
        ecouter: { change: ({ currentTarget: boite }) => sansPerdreLeFocus(boite, () => cocher(id, boite.checked)) } }),
      () => achat.lire().nom,
    ]),
    el('button', { type: 'button', 'aria-label': () => `Retirer ${achat.lire().nom}`, texte: 'Retirer',
      ecouter: { click: ({ currentTarget: bouton }) => sansPerdreLeFocus(bouton, () => retirer(id)) } }),
  ]);
}

function vueCourses() {
  const nom = signal('');
  const vide = derive(() => nom.lire().trim() === '');
  return [
    el('h1', { tabindex: -1, texte: 'Mes courses' }),
    el('p', { role: 'status', texte: () => (restants.lire() === 0 ? 'Tout est pris.' : `Reste à prendre : ${restants.lire()}`) }),
    el('form', { ecouter: { submit: (evenement) => {
      evenement.preventDefault();
      if (!vide.lire()) {
        // Deux écritures, une seule mise à jour de la page.
        lot(() => {
          ajouter(nom.lire().trim());
          nom.ecrire('');
        });
      }
    } } }, [
      el('label', { for: 'nom', texte: 'À ajouter' }),
      el('input', { id: 'nom', type: 'text', autocomplete: 'off', valeur: nom,
        ecouter: { input: (evenement) => nom.ecrire(evenement.currentTarget.value) } }),
      el('button', { type: 'submit', disabled: vide, texte: 'Ajouter' }),
    ]),
    el('label', { classe: 'filtre' }, [
      el('input', { type: 'checkbox', coche: cacherLesPris,
        ecouter: { change: (evenement) => cacherLesPris.ecrire(evenement.currentTarget.checked) } }),
      'Cacher ce qui est pris',
    ]),
    el('ul', {}, liste(affiches, { cle: (achat) => achat.id, rendre: ligne })),
    si(() => affiches.lire().length === 0, () => el('p', { classe: 'vide', texte: 'Rien à afficher.' })),
  ];
}

function vueAide() {
  return [
    el('h1', { tabindex: -1, texte: 'Aide' }),
    el('p', {}, ['Écrivez un nom, puis « Ajouter ». Cochez ce que vous avez pris. ', el('a', { href: '#/', texte: 'Revenir à la liste' })]),
  ];
}

// 4. La page : ce que index.html contient déjà se met à vivre, aussi longtemps qu'elle est ouverte.
portee(() => {
  const ancre = signal(location.hash);
  const page = derive(() => (ancre.lire() === '#/aide' ? '#/aide' : '#/'));
  ecouter(window, { hashchange: () => ancre.ecrire(location.hash) });
  for (const lien of document.querySelectorAll('nav a')) {
    lier(lien, { 'aria-current': () => (lien.getAttribute('href') === page.lire() ? 'page' : null) });
  }

  choisirLeTheme(/** @type {HTMLElement} */ (document.getElementById('theme')), 'nervure-');

  const montrer = scene(document.querySelector('main'));
  let premiere = true;
  effet(() => {
    montrer(() => page.lire(), (choisie) => (choisie === '#/aide' ? vueAide() : vueCourses()));
    document.title = page.lire() === '#/aide' ? 'Aide · Mes courses' : 'Mes courses';
    // Après un changement de page, un lecteur d'écran lit le nouveau titre.
    if (!premiere) {
      document.querySelector('h1')?.focus();
    }
    premiere = false;
  });
});
