// Une page comme une vraie, pour voir quatre mouvements au travail : la pastille qui dévie en route, la carte qui se déplie en fenêtre, la
// pile de cartes, le défilé. Les deux derniers sont dans la feuille de style seule.

import { creerGabarits, effet, lier, portee, signal } from '../noyau/noyau.js';
import { suivreLeChoix } from '../mouvements/choix.js';
import { deployer, replier } from '../mouvements/deployer.js';
import { REGLES_DES_ELEMENTS } from '../mouvements/regles.js';
import { garderLeReglage, mouvementVoulu } from '../mouvements/reglages.js';
import { changerDeTheme } from '../mouvements/theme.js';
import { glisser } from '../transitions/glisser.js';

const { el } = creerGabarits(REGLES_DES_ELEMENTS);

const ENVIES = ['Partout', 'Mer', 'Désert', 'Montagne'];
const LIEUX = [
  { cle: 'baie', nom: 'La baie', envie: 'Mer', phrase: 'À marée basse, on la traverse à pied en une heure.' },
  { cle: 'dunes', nom: 'Les dunes', envie: 'Désert', phrase: 'Le sable garde la chaleur du jour jusqu’à minuit.' },
  { cle: 'cedres', nom: 'Les cèdres', envie: 'Montagne', phrase: 'Les plus vieux ont vu passer cinq siècles.' },
  { cle: 'phare', nom: 'Le phare', envie: 'Mer', phrase: 'Deux cents marches, puis la mer de tous les côtés.' },
  { cle: 'oasis', nom: 'L’oasis', envie: 'Désert', phrase: 'On y arrive à l’heure où les palmiers font de l’ombre.' },
  { cle: 'cretes', nom: 'Les crêtes', envie: 'Montagne', phrase: 'Un sentier étroit, et les nuages en dessous.' },
];
const JOURNEE = [
  { moment: 'Matin', phrase: 'Partir tôt, quand il fait encore frais.' },
  { moment: 'Midi', phrase: 'S’asseoir à l’ombre et ouvrir le panier.' },
  { moment: 'Après-midi', phrase: 'Marcher sans but précis, ou ne rien faire.' },
  { moment: 'Soir', phrase: 'Regarder la lumière partir, puis rentrer.' },
];
const LUMIERES = [['aube', 'L’aube'], ['matin', 'Le matin'], ['midi', 'Midi'], ['dore', 'L’heure dorée'], ['couchant', 'Le couchant'], ['nuit', 'La nuit']];

const CLE = 'nervure-';
const racine = document.documentElement;
const parId = (/** @type {string} */ id) => /** @type {HTMLElement} */ (document.getElementById(id));

portee(() => {
  const clair = signal(racine.getAttribute('data-theme') === 'clair');
  const bouge = signal(mouvementVoulu());
  const envie = signal(ENVIES[0]);
  const fiche = /** @type {HTMLDialogElement} */ (parId('fiche'));
  const grille = parId('lieux');
  const montre = (/** @type {typeof LIEUX[number]} */ lieu) => envie.lire() === ENVIES[0] || envie.lire() === lieu.envie;

  lier(parId('theme'), { texte: () => (clair.lire() ? 'Passer en sombre' : 'Passer en clair'), ecouter: { click: () => {
    clair.modifier((c) => !c);
    changerDeTheme(clair.regarder() ? 'clair' : 'sombre');
    garderLeReglage(CLE, 'theme', clair.regarder() ? 'clair' : 'sombre');
  } } });
  lier(parId('mouvement'), { 'aria-pressed': () => !bouge.lire(), ecouter: { click: () => {
    bouge.modifier((b) => !b);
    garderLeReglage(CLE, 'mouvement', bouge.regarder() ? 'oui' : 'non');
  } } });
  effet(() => racine.setAttribute('data-mouvement', bouge.lire() ? 'oui' : 'non'));

  const envies = parId('envies');
  envies.append(...ENVIES.map((nom) => el('label', {}, [el('input', { type: 'radio', name: 'envie-voulue', value: nom, coche: nom === ENVIES[0], ecouter: { change: () => {
    glisser(grille, () => envie.ecrire(nom), { permis: mouvementVoulu, partants: true });
  } } }), nom])));
  suivreLeChoix(envies);
  lier(parId('compte'), { texte: () => {
    const combien = LIEUX.filter(montre).length;
    return `${combien} lieux`;
  } });

  /** @param {HTMLElement} carte @param {typeof LIEUX[number]} lieu */
  const ouvrir = (carte, lieu) => {
    fiche.replaceChildren(
      el('div', { classe: `paysage paysage-${lieu.cle}` }),
      el('div', { classe: 'carnet-fiche-texte' }, [
        el('h2', { id: 'fiche-titre', texte: lieu.nom }),
        el('p', { texte: lieu.phrase }),
        el('div', { classe: 'fenetre-actions' }, el('button', { type: 'button', classe: 'bouton bouton-plein', texte: 'Fermer', ecouter: { click: () => {
          replier(fiche);
        } } })),
      ]),
    );
    // Pas dans la page : avant la première ouverture, le titre n'existe pas encore.
    fiche.setAttribute('aria-labelledby', 'fiche-titre');
    deployer(carte, fiche);
  };
  grille.append(...LIEUX.map((lieu) => {
    /** @type {HTMLElement} */
    const carte = el('button', { type: 'button', classe: 'carnet-lieu', 'aria-haspopup': 'dialog', ecouter: { click: () => {
      ouvrir(carte, lieu);
    } } }, [
      el('span', { classe: `paysage paysage-${lieu.cle}` }),
      el('span', { classe: 'carnet-lieu-nom', texte: lieu.nom }),
      el('span', { classe: 'carnet-lieu-genre', texte: lieu.envie }),
    ]);
    return el('li', { hidden: () => !montre(lieu) }, carte);
  }));

  parId('journee').append(...JOURNEE.map(({ moment, phrase }) => el('li', { classe: 'carnet-moment' }, [el('h3', { texte: moment }), el('p', { texte: phrase })])));
  parId('lumieres').append(...LUMIERES.map(([cle, nom]) => el('li', { 'data-nom': nom }, el('div', { classe: 'carnet-lumiere' }, [
    el('div', { classe: `paysage paysage-${cle}` }), el('p', { texte: nom }),
  ]))));
});
