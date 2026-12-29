// La démonstration des mouvements : une page, cinq parties, une vignette par mouvement. Les vignettes sont dans vignettes/ ;
// ici, il n'y a que ce qui les entoure : les trois réglages, le sommaire, et ce que sait faire le navigateur du lecteur.

import { effet, el, lier, portee, signal } from '../noyau/noyau.js';
import { svg } from '../noyau/svg.js';
import { garderLeReglage, mouvementVoulu } from '../mouvements/reglages.js';
import { reveler } from '../mouvements/reveler.js';
import { changerDeTheme } from '../mouvements/theme.js';
import { creerPassage } from '../transitions/passer.js';
import { vignettes as defilement } from './vignettes/defilement.js';
import { vignettes as pieces } from './vignettes/elements.js';
import { vignettes as passages } from './vignettes/passages.js';
import { poserVignette } from './vignettes/vignette.js';

/** Des pièces d'elements.js, celles qui montrent la matière et non un objet. */
const MATIERE = ['couleurs', 'sens', 'textes', 'mesures', 'durees', 'bascule'];
const parNom = (/** @type {(nom: string) => boolean} */ garder) => pieces.filter(({ nom }) => garder(nom));

const FAMILLES = [
  { nom: 'sites', titre: 'Un air de famille, trois voix', phrase: 'Trois sites, une seule boîte d’outils. Voici la même page dans la voix de chacun.', vignettes: parNom((nom) => nom === 'personnalites') },
  { nom: 'passages', titre: 'Arriver, partir, changer de place', phrase: 'Le regard suit ce qui bouge. Rien n’apparaît ni ne disparaît sans dire d’où il vient.', vignettes: passages },
  { nom: 'defilement', titre: 'Défiler et toucher', phrase: 'La page répond au doigt : tout de suite, et sans en faire trop.', vignettes: defilement },
  { nom: 'elements', titre: 'Ouvrir, attendre, expliquer', phrase: 'Ce qui se pose sur la page, puis s’en va sans laisser de trou.', vignettes: parNom((nom) => nom !== 'personnalites' && !MATIERE.includes(nom)) },
  { nom: 'matiere', titre: 'Les couleurs, les textes, les durées', phrase: 'La boîte de crayons : tout le reste de la page est fait avec.', vignettes: parNom((nom) => MATIERE.includes(nom)) },
];

/** Ce qu'il faut au navigateur, et ce qu'on voit quand il ne l'a pas. */
const SAVOIRS = [
  { quoi: 'Filmer un changement d’écran', sait: () => 'startViewTransition' in document, sinon: 'L’écran change d’un coup.' },
  { quoi: 'Lier une animation au défilement', sait: () => CSS.supports('animation-timeline: view()'), sinon: 'Tout est déjà visible.' },
  { quoi: 'Attacher une bulle à son bouton', sait: () => CSS.supports('position-area: block-start'), sinon: 'La bulle s’ouvre au milieu de l’écran.' },
  { quoi: 'Rester au-dessus jusqu’à la fin d’une sortie', sait: () => CSS.supports('overlay: auto'), sinon: 'La sortie est plus sèche.' },
  { quoi: 'Suivre un ressort en CSS', sait: () => CSS.supports('transition-timing-function: linear(0, 1)'), sinon: 'Le mouvement est plus uni, sans rebond.' },
  { quoi: 'Connaître son rang dans la file', sait: () => CSS.supports('order: sibling-index()'), sinon: 'Tous arrivent ensemble.' },
];

const CLE = 'nervure-';
const LENT = 0.2;
const racine = document.documentElement;
const parId = (/** @type {string} */ id) => /** @type {HTMLElement} */ (document.getElementById(id));

/** Le ralenti : chaque animation en cours tourne cinq fois moins vite. Ne demande des images que tant qu'il est mis. */
function ralentir() {
  for (const animation of document.getAnimations()) {
    if (animation.timeline === document.timeline && animation.playbackRate === 1) {
      animation.playbackRate = LENT;
    }
  }
}

/** Une feuille et ses nervures : le nom du projet, et le seul dessin de la page. */
function dessinerLaFeuille() {
  const cotes = [0.2, 0.36, 0.52, 0.68].flatMap((part) => [-1, 1].map((cote) => {
    const y = 200 - part * 180;
    const large = 46 * Math.sin(Math.PI * (part * 0.85 + 0.1));
    return `M100 ${y.toFixed(1)}Q${(100 + cote * large * 0.55).toFixed(1)} ${(y - 8).toFixed(1)} ${(100 + cote * large).toFixed(1)} ${(y - 34).toFixed(1)}`;
  }));
  return svg('svg', { class: 'feuille', viewBox: '0 0 200 220', 'aria-hidden': 'true' }, [
    svg('path', { class: 'feuille-limbe', d: 'M100 200C20 160 14 70 100 10C186 70 180 160 100 200Z' }),
    ...['M100 214L100 22', ...cotes].map((d) => svg('path', { class: 'feuille-nervure se-trace', pathLength: 1, d })),
  ]);
}

portee(() => {
  const clair = signal(racine.getAttribute('data-theme') === 'clair');
  const bouge = signal(mouvementVoulu());
  const lent = signal(false);
  // Le mode réduit de la page doit aussi valoir pour le changement de thème, qui se fond.
  const passer = creerPassage({ permis: () => bouge.regarder() });

  lier(parId('theme'), { texte: () => (clair.lire() ? 'Passer en sombre' : 'Passer en clair'), ecouter: { click: () => {
    garderLeReglage(CLE, 'theme', clair.regarder() ? 'sombre' : 'clair');
    changerDeTheme(clair.regarder() ? 'sombre' : 'clair', { passer: (changer) => passer(() => {
      changer();
      clair.modifier((c) => !c);
    }) });
  } } });
  lier(parId('mouvement'), { 'aria-pressed': () => !bouge.lire(), ecouter: { click: () => {
    bouge.modifier((b) => !b);
    garderLeReglage(CLE, 'mouvement', bouge.regarder() ? 'oui' : 'non');
  } } });
  lier(parId('ralenti'), { 'aria-pressed': () => lent.lire(), disabled: () => !bouge.lire(), ecouter: { click: () => lent.modifier((l) => !l) } });
  effet(() => racine.setAttribute('data-mouvement', bouge.lire() ? 'oui' : 'non'));
  effet(() => {
    if (lent.lire() && bouge.lire()) {
      const image = () => {
        ralentir();
        if (lent.regarder() && bouge.regarder()) {
          requestAnimationFrame(image);
        }
      };
      requestAnimationFrame(image);
    }
  });

  parId('feuille').append(dessinerLaFeuille());
  parId('sommaire').append(...FAMILLES.map(({ nom, titre }) => el('a', { href: `#famille-${nom}`, texte: titre })));
  parId('familles').append(...FAMILLES.map(({ nom, titre, phrase, vignettes }) => el('section', { classe: 'famille', id: `famille-${nom}`, 'aria-labelledby': `titre-${nom}` }, [
    el('header', { classe: 'famille-tete' }, [el('h2', { id: `titre-${nom}`, texte: titre }), el('p', { texte: phrase })]),
    el('div', { classe: 'vignettes' }, vignettes.map((vignette) => poserVignette(vignette, nom))),
  ])));
  reveler(document.querySelectorAll('.se-revele.vignette'));
  parId('savoirs').append(...SAVOIRS.map(({ quoi, sait, sinon }) => {
    const oui = sait();
    return el('tr', {}, [el('th', { scope: 'row', texte: quoi }), el('td', { classe: oui ? 'sait' : 'ne-sait-pas', texte: oui ? 'Oui' : 'Non' }), el('td', { texte: sinon })]);
  }));
});
