// La démonstration des transitions : trois cents carnets à trier, une fiche par carnet. Chaque aide de transitions/ y sert une
// fois ; GUIDE-DE-PORTAGE.md dit où les brancher dans un site.

import { derive, ecouter, effet, el, lier, liste, portee, scene, signal } from '../noyau/noyau.js';
import { choisirLeTheme } from '../recettes/theme.js';
import { arriver, creerPlaces } from '../transitions/arriver.js';
import { glisser } from '../transitions/glisser.js';
import { creerPassage, mouvementPermis } from '../transitions/passer.js';
import { parTranches, reposerSiCachee } from '../transitions/tranches.js';

/** @typedef {{ id: number, titre: string, pages: number, teinte: number }} Carnet */

const MATIERES = ['Botanique', 'Marées', 'Recettes', 'Voyages', 'Étoiles', 'Oiseaux', 'Rêves', 'Jardin', 'Serrures', 'Nuages'];
const TRIS = [
  { nom: 'Par numéro', ordre: (/** @type {Carnet} */ a, /** @type {Carnet} */ b) => a.id - b.id },
  { nom: 'Par titre', ordre: (/** @type {Carnet} */ a, /** @type {Carnet} */ b) => a.titre.localeCompare(b.titre, 'fr') || a.id - b.id },
  { nom: 'Les plus épais', ordre: (/** @type {Carnet} */ a, /** @type {Carnet} */ b) => b.pages - a.pages || a.id - b.id },
];
const COMBIEN = 300;
/** Ce qui tient dans un premier écran, même grand ; le reste arrive par tranches, sans retenir le fondu. */
const TOUT_DE_SUITE = 24;

/** @type {readonly Carnet[]} */
const CARNETS = Array.from({ length: COMBIEN }, (_, rang) => ({
  id: rang + 1, titre: `${MATIERES[(rang * 7) % MATIERES.length]} ${rang + 1}`, pages: 24 + ((rang * 53) % 180), teinte: (rang * 3) % 5,
}));

// Le réglage du site passe devant celui du système : la personne a cliqué, c'est elle qui sait.
const mouvement = signal(mouvementPermis());
const permis = () => mouvement.regarder();
const passer = creerPassage({ permis });
const places = creerPlaces();
reposerSiCachee();

/** @param {Carnet} carnet */
const couverture = (carnet) => el('span', { classe: `carnet carnet-${carnet.teinte}`, texte: carnet.titre });

const tri = signal(0);
/** Combien de carnets sont posés : il grandit par tranches. */
const poses = signal(TOUT_DE_SUITE);

function vueEtagere() {
  const montres = derive(() => [...CARNETS].sort(TRIS[tri.lire()].ordre).slice(0, poses.lire()));
  const etagere = el('div', { classe: 'etagere' }, liste(montres, { cle: (carnet) => carnet.id, rendre: (carnet) => {
    const { id, pages } = carnet.regarder();
    return el('a', { href: `#/carnet/${id}`, 'data-carnet': id }, [couverture(carnet.regarder()), el('span', { classe: 'legende', texte: `${pages} pages` })]);
  } }));
  return [
    el('h1', { tabindex: -1, texte: 'L’étagère' }),
    el('div', { classe: 'tris', role: 'group', 'aria-label': 'Trier' }, TRIS.map(({ nom }, rang) => el('button', {
      type: 'button', texte: nom, 'aria-pressed': () => tri.lire() === rang,
      ecouter: { click: () => glisser(etagere, () => tri.ecrire(rang), { permis }) },
    }))),
    etagere,
  ];
}

/** @param {Carnet} carnet */
function vueFiche(carnet) {
  return [
    el('article', { classe: 'fiche' }, [
      couverture(carnet),
      el('div', {}, [
        el('h1', { tabindex: -1, texte: carnet.titre }),
        el('p', { texte: `${carnet.pages} pages, rangé sous le numéro ${carnet.id}.` }),
        el('p', {}, el('a', { href: '#/', texte: 'Revenir à l’étagère' })),
      ]),
    ]),
  ];
}

const vueAide = () => [
  el('h1', { tabindex: -1, texte: 'Ce qu’il faut regarder' }),
  el('ul', {}, [
    'Ouvrir un carnet : sa couverture glisse de l’étagère à la fiche, et revient au retour.',
    'Trier : les carnets visibles rejoignent leur place, les autres ne coûtent rien.',
    'Cliquer très vite deux fois : la seconde page gagne, aucune ne se perd.',
    'Revenir en arrière : on retrouve sa place dans l’étagère.',
    'Arrêter les animations, ou demander moins de mouvement au système : tout est immédiat.',
  ].map((texte) => el('li', { texte }))),
];

const numeroDe = (/** @type {string} */ ancre) => Number(/^#\/carnet\/(\d+)$/.exec(ancre)?.[1] ?? 0);
const adresse = () => location.hash || '#/';

portee(() => {
  const main = /** @type {HTMLElement} */ (document.querySelector('main'));
  const montrer = scene(main);
  const ancre = signal(adresse());
  const dessiner = () => montrer(() => ancre.regarder(), (choisie) => {
    const carnet = CARNETS[numeroDe(choisie) - 1];
    return carnet ? vueFiche(carnet) : choisie === '#/aide' ? vueAide() : vueEtagere();
  });

  /** Le reste de l'étagère, pendant que la page répond déjà. Refait seulement une fois : ensuite, tout est là. */
  function completer() {
    const reste = Array.from({ length: Math.ceil((COMBIEN - poses.regarder()) / 12) });
    return parTranches(reste, () => poses.modifier((n) => Math.min(COMBIEN, n + 12)));
  }

  /** La couverture d'un carnet : sur l'étagère, ou dans sa fiche. @param {number} numero */
  const couvertureDe = (numero) => main.querySelector(numeroDe(ancre.regarder()) === numero ? '.fiche .carnet' : `[data-carnet="${numero}"] .carnet`);

  ecouter(window, { hashchange: () => {
    const { retour, place } = places.changer();
    const [avant, apres] = [ancre.regarder(), adresse()];
    const numero = numeroDe(apres) || numeroDe(avant);
    const trouver = () => (numero > 0 ? couvertureDe(numero) : null);
    passer(() => {
      ancre.ecrire(apres);
      dessiner();
      arriver({ place, focus: (retour && numero > 0 && main.querySelector(`[data-carnet="${numero}"]`)) || main.querySelector('h1') });
    }, { partages: [{ nom: 'couverture', avant: trouver(), apres: trouver }] });
  } });

  for (const lien of document.querySelectorAll('nav a')) {
    lier(lien, { 'aria-current': () => (lien.getAttribute('href') === ancre.lire() ? 'page' : null) });
  }
  choisirLeTheme(/** @type {HTMLElement} */ (document.getElementById('theme')), 'nervure-');
  const bouton = /** @type {HTMLElement} */ (document.getElementById('mouvement'));
  lier(bouton, { 'aria-pressed': () => !mouvement.lire(), ecouter: { click: () => mouvement.modifier((oui) => !oui) } });
  effet(() => {
    document.documentElement.setAttribute('data-mouvement', mouvement.lire() ? 'oui' : 'non');
  });
  dessiner();
  completer();
});
