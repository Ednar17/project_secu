// Ouvre une version du site de critiques dans le faux DOM et la manipule comme le ferait une personne : aller à une
// page, choisir un tri, taper dans la recherche. Les trois versions (origine, point zéro, noyau) passent par les mêmes
// gestes, donc leurs comptes se comparent.

import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { ouvrirPage, souffler } from './ouvrir.js';

export const RACINE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

/** Les versions comparées : leur nom, et le dossier qui contient index.html et app.js. */
export const VERSIONS = Object.freeze({
  origine: path.join(RACINE, 'terrain', 'critiques-origine', 'site'),
  'point-zero': path.join(RACINE, 'terrain', 'critiques-point-zero', 'site'),
  noyau: path.join(RACINE, 'terrain', 'critiques-noyau', 'site'),
});

/** Ouvre une version (un dossier de site) sur sa vraie page, neuve. Penser à fermer() : les variables globales sont prises. */
export async function ouvrirSite(dossier, options) {
  const page = await ouvrirPage(dossier, options);
  const { declencher } = page;
  const vue = page.document.getElementById('vue');

  return {
    ...page,
    vue,

    tous: (selecteur) => vue.querySelectorAll(selecteur),
    un: (selecteur) => vue.querySelector(selecteur),

    /** Coche un bouton radio et prévient la page, comme un clic. */
    async choisir(nom, valeur) {
      const radio = vue.querySelectorAll('input[type="radio"]')
        .find((r) => r.getAttribute('name') === nom && r.value === valeur);
      if (radio === undefined) {
        throw new Error(`Pas de choix « ${valeur} » dans « ${nom} ».`);
      }
      radio.checked = true;
      await declencher(radio, 'change');
    },

    /** Écrit dans un champ et prévient la page, comme une frappe (ou comme un choix dans un menu, avec 'change'). */
    async saisir(selecteur, texte, type = 'input') {
      const champ = vue.querySelector(selecteur);
      champ.value = texte;
      await declencher(champ, type);
    },

    /** Coche ou décoche une case, comme un clic. */
    async cocher(selecteur, coche) {
      const boite = vue.querySelector(selecteur);
      boite.checked = coche;
      await declencher(boite, 'change');
    },

    /** Clique sur le bouton de la vue qui porte exactement ce texte. */
    async cliquer(texte) {
      const boutons = vue.querySelectorAll('button').filter((b) => b.textContent === texte);
      if (boutons.length !== 1) {
        throw new Error(`${boutons.length} bouton(s) « ${texte} » dans la vue, au lieu d’un.`);
      }
      await declencher(boutons[0], 'click');
      await souffler();
    },
  };
}

/** Les gestes mesurés sur le catalogue : cinq tris à la suite, puis une recherche de huit frappes (étude, section 5). */
export const TRIS = Object.freeze(['critiques', 'recent', 'ancien', 'titre', 'note']);
export const FRAPPES = Object.freeze(['r', 'ro', 'rom', 'roma', 'rom', 'ro', 'r', '']);

/** Les titres des œuvres affichées, dans l'ordre. */
export function titresAffiches(site) {
  return site.tous('.grille .carte-titre').map((n) => n.textContent);
}

/** La longueur de la plus longue suite croissante : ce qui peut rester en place quand on change un ordre. */
export function longueurDeLaPlusLongueSuite(nombres) {
  const fins = [];
  for (const n of nombres) {
    let bas = 0;
    let haut = fins.length;
    while (bas < haut) {
      const milieu = (bas + haut) >> 1;
      if (fins[milieu] < n) {
        bas = milieu + 1;
      } else {
        haut = milieu;
      }
    }
    fins[bas] = n;
  }
  return fins.length;
}

/** Le plus petit nombre de déplacements pour passer d'un ordre à un autre (mêmes éléments). */
export function deplacementsMinimaux(avant, apres) {
  const rang = new Map(avant.map((titre, i) => [titre, i]));
  const gardes = apres.filter((titre) => rang.has(titre)).map((titre) => rang.get(titre));
  return gardes.length - longueurDeLaPlusLongueSuite(gardes);
}
