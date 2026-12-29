// La page des recettes : elle les assemble comme le ferait un site. Un pendule qu'on calcule, qu'on dessine et qu'on lit ;
// un article qu'on parcourt ; des mots qu'on explique ; un paysage, une aiguille et des couleurs.

import { contraste, ecrireHexa, encreSur, lireCouleur, melangerCouleurs } from '../graphique/couleur.js';
import { mouvement, visible } from '../graphique/ecran.js';
import { animer, suivre } from '../graphique/images.js';
import { TOUR, melanger } from '../graphique/maths.js';
import { pasFixe } from '../graphique/mouvement.js';
import { peindre, teintes } from '../graphique/toile.js';
import { derive, el, lier, portee, signal } from '../noyau/noyau.js';
import { cadran } from './cadran.js';
import { glossaire } from './glossaire.js';
import { onglets } from './onglets.js';
import { paysage } from './paysage.js';
import { sommaire } from './sommaire.js';
import { choisirLeTheme } from './theme.js';

const DEFINITIONS = new Map([
  ['pendule', 'Une masse au bout d’un fil. L’image : une balançoire que personne ne pousse.'],
  ['période', 'Le temps d’un aller et retour complet. L’image : le temps entre deux passages du même train.'],
  ['graine', 'Le nombre d’où part un hasard qui se rejoue. L’image : le numéro d’un paquet de cartes déjà mélangé.'],
  ['Oklab', 'Une façon de ranger les couleurs où deux pas égaux ont l’air égaux. L’image : un plan de ville à la bonne échelle.'],
]);
const PESANTEUR = 9.81;

/** @param {string} id */
const dans = (id) => /** @type {HTMLElement} */ (document.getElementById(id));
/** @param {string} id */
const champ = (id) => /** @type {HTMLInputElement} */ (dans(id));
/** @param {string} id */
const toile = (id) => /** @type {HTMLCanvasElement} */ (dans(id));
// Préparés une fois : toLocaleString() refait ce travail à chaque appel, donc à chaque image.
const FORMATS = [0, 1, 2].map((n) => new Intl.NumberFormat('fr-FR', { minimumFractionDigits: n, maximumFractionDigits: n }));
/** @param {number} n @param {0 | 1 | 2} [decimales] */
const ecrire = (n, decimales = 1) => FORMATS[decimales].format(n);

/** Un pendule : ce qu'on règle, ce qui bouge, ce qui s'en déduit. @param {import('../noyau/noyau.js').Lecture<boolean>} clair */
function poserLePendule(clair) {
  const longueur = signal(100);
  const angle = signal(0.6);
  const images = signal(0);
  const periode = derive(() => TOUR * Math.sqrt(longueur.lire() / 100 / PESANTEUR));
  const teinte = teintes(document.documentElement, clair);

  // La simulation bat 240 fois par seconde, quel que soit l'écran ; la page, elle, ne voit que le résultat de chaque image.
  let [a, vitesse] = [angle.regarder(), 0];
  const avancer = pasFixe(1 / 240, (dt) => {
    vitesse -= ((PESANTEUR * 100) / longueur.regarder()) * Math.sin(a) * dt;
    a += vitesse * dt;
  }, { maximum: 24 });
  animer(visible(toile('toile')), (duree) => {
    avancer(duree);
    angle.ecrire(a);
    images.modifier((n) => n + 1);
  });

  peindre(toile('toile'), (pinceau, largeur, hauteur) => {
    const [x0, y0, fil] = [largeur / 2, 24, (longueur.lire() / 300) * (hauteur - 64)];
    const [x, y] = [x0 + fil * Math.sin(angle.lire()), y0 + fil * Math.cos(angle.lire())];
    pinceau.strokeStyle = teinte('accent');
    pinceau.fillStyle = teinte('accent');
    pinceau.lineWidth = 2;
    pinceau.beginPath();
    pinceau.moveTo(x0, y0);
    pinceau.lineTo(x, y);
    pinceau.stroke();
    pinceau.beginPath();
    pinceau.arc(x, y, 14, 0, TOUR);
    pinceau.fill();
  });

  lier(dans('instrument'), {}, cadran({ titre: 'Angle du fil', min: -60, max: 60, pas: 20, ecrire: (v) => `${ecrire(v, 0)}°`,
    valeur: derive(() => (angle.lire() * 360) / TOUR) }));
  lier(dans('marche'), { texte: () => (mouvement.lire() ? 'Pause' : 'Reprendre'), ecouter: { click: () => mouvement.modifier((oui) => !oui) } });
  lier(champ('longueur'), { valeur: longueur, ecouter: { input: (evenement) => longueur.ecrire(evenement.currentTarget.valueAsNumber) } });
  lier(dans('longueur-lue'), { texte: () => `${longueur.lire()} cm` });
  lier(dans('periode'), { texte: () => `${ecrire(periode.lire(), 2)} s` });
  lier(dans('images'), { texte: images });
}

/** Le même numéro, le même paysage. */
function poserLePaysage() {
  const graine = signal(2026);
  peindre(toile('paysage'), (pinceau, largeur, hauteur) => {
    paysage(pinceau, largeur, hauteur, { graine: graine.lire(), haut: '#0b1030', bas: '#e8a27c', terre: '#101a24', etoile: '#fff6e0' });
  });
  lier(champ('graine'), { valeur: graine, ecouter: { input: ({ currentTarget: { valueAsNumber } }) => {
    if (Number.isInteger(valueAsNumber)) {
      graine.ecrire(valueAsNumber);
    }
  } } });
  lier(dans('autre-graine'), { ecouter: { click: () => graine.ecrire(Math.floor(Math.random() * 10000)) } });
}

/** Une aiguille qui rejoint ce qu'on demande comme un objet qui a un poids. */
function poserLAiguille() {
  const demande = signal(20);
  const aiguille = suivre(demande, { raideur: 120, amortissement: 9 });
  lier(dans('ressort'), {}, cadran({ titre: 'Vitesse', min: 0, max: 100, pas: 20, valeur: aiguille, ecrire: (v) => ecrire(v, 0) }));
  lier(champ('demande'), { valeur: demande, ecouter: { input: (evenement) => demande.ecrire(evenement.currentTarget.valueAsNumber) } });
}

/** Deux façons d'aller d'une couleur à l'autre, et l'encre qui se lit sur chacune. */
function poserLesCouleurs() {
  const [de, a] = [signal('#d6004b'), signal('#00b86b')];
  /** Le mélange des numéros, sans revenir à la lumière : ce que font encore les dégradés ordinaires. @param {number} t */
  const parNumeros = (t) => {
    const arrivee = lireCouleur(a.lire());
    return ecrireHexa(lireCouleur(de.lire()).map((v, i) => melanger(v, arrivee[i], t)));
  };
  const CASES = 7;
  peindre(toile('couleurs'), (pinceau, largeur, hauteur) => {
    pinceau.font = '600 15px system-ui, sans-serif';
    pinceau.textAlign = 'center';
    pinceau.textBaseline = 'middle';
    [parNumeros, (/** @type {number} */ t) => melangerCouleurs(de.lire(), a.lire(), t)].forEach((melange, bande) => {
      for (let k = 0; k < CASES; k += 1) {
        const [fond, cote, haut] = [melange(k / (CASES - 1)), largeur / CASES, (bande * hauteur) / 2];
        pinceau.fillStyle = fond;
        // Un point de plus en largeur : deux cases qui se touchent à mi-point laisseraient voir le fond.
        pinceau.fillRect(k * cote, haut, cote + 1, hauteur / 2);
        const encre = encreSur(fond);
        pinceau.fillStyle = encre;
        pinceau.fillText(ecrire(contraste(fond, encre)), (k + 0.5) * cote, haut + hauteur / 4);
      }
    });
  });
  for (const [id, couleur] of /** @type {const} */ ([['couleur-de', de], ['couleur-a', a]])) {
    lier(champ(id), { valeur: couleur, ecouter: { input: (evenement) => couleur.ecrire(evenement.currentTarget.value) } });
  }
}

portee(() => {
  onglets(['pendule', 'dessin', 'article'].map((nom) => [dans(`onglet-${nom}`), dans(nom)]));
  poserLePendule(choisirLeTheme(dans('theme'), 'nervure-'));
  poserLePaysage();
  poserLAiguille();
  poserLesCouleurs();
  lier(dans('place-du-sommaire'), {}, sommaire([...document.querySelectorAll('article section')].map((n) => /** @type {HTMLElement} */ (n)),
    'Dans cet article'));
  document.body.append(glossaire([...document.querySelectorAll('[data-mot]')].map((n) => /** @type {HTMLElement} */ (n)), DEFINITIONS),
    el('p', { classe: 'discret', texte: 'Aucune bibliothèque, aucune violation de la politique de sécurité.' }));
});
