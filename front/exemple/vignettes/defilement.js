// Les vignettes « Défiler et toucher ». Les scènes qui défilent ont leur propre petite fenêtre : une page miniature, où la barre et
// l'en-tête se comportent comme dans la vraie.

import { el } from '../../noyau/noyau.js';
import { glisserPourFermer } from '../../mouvements/glisser-pour-fermer.js';
import { mouvementVoulu } from '../../mouvements/reglages.js';
import { repondre } from '../../mouvements/repondre.js';
import { RESSORTS, ecrireRessort } from '../../mouvements/ressort.js';
import { reveler, suivreLaLecture } from '../../mouvements/reveler.js';

const LIGNES = [
  'Le vent tourne au nord vers midi. Les barques rentrent une à une.',
  'Sur le quai, on range les filets et l’on compte les caisses.',
  'Le phare s’allume avant la nuit ; la brume le rend plus proche.',
  'Une fenêtre reste ouverte. On entend la radio, puis plus rien.',
  'Au matin, la mer a déplacé tout le sable de la petite plage.',
  'Les enfants refont le chemin avec des planches et des pierres.',
];
const paragraphes = () => LIGNES.map((texte) => el('p', { texte }));

/** Une petite fenêtre qui défile, au doigt comme au clavier. @param {string} nom @param {Element[]} contenu */
const page = (nom, contenu) => el('div', { classe: 'mini-page', tabindex: 0, role: 'region', 'aria-label': nom }, contenu);

/** « Rejouer » d'une petite fenêtre : en haut d'un coup, puis jusqu'en bas en douceur. @param {Element} fenetre */
const parcourir = (fenetre) => () => {
  fenetre.scrollBy({ top: -1e5, behavior: 'instant' });
  fenetre.scrollBy({ top: 1e5, behavior: mouvementVoulu() ? 'smooth' : 'instant' });
};

/** @param {string} classe */
const paysage = (classe) => el('div', { classe: 'cadre cadre-paysage' },
  el('div', { classe: `paysage-peint ${classe}`, role: 'img', 'aria-label': 'Des collines sous la lune' }));

/** Une image au milieu d'un texte. @param {HTMLElement} scene @param {string} nom @param {string} classe */
function monterUnPaysage(scene, nom, classe) {
  const textes = paragraphes();
  const fenetre = page(nom, [...textes.slice(0, 3), paysage(classe), ...textes.slice(3)]);
  scene.append(fenetre);
  return parcourir(fenetre);
}

/** @type {readonly import('./vignette.js').Vignette[]} */
export const vignettes = [
  {
    nom: 'revelation',
    titre: 'Se révéler en défilant',
    phrase: 'Comme un store qu’on lève à la manivelle : chaque image arrive à la vitesse du doigt.',
    comment: [
      'Ce qui bouge : la taille de l’image, de 92 à 100 % depuis son bord bas. Jamais son opacité : un texte arrêté à mi-chemin doit se lire.',
      'Qui s’en charge : le navigateur seul, avec « animation-timeline: view() » dans la classe .se-revele.',
      'Sans cela : reveler() joue une arrivée quand le bloc entre à l’écran ; sans script non plus, tout est déjà visible.',
    ],
    monter(scene) {
      const blocs = LIGNES.slice(0, 5).map((_, rang) => el('div', { classe: `tuile tuile-${rang} se-revele` }));
      const fenetre = page('Des images à faire défiler', [el('p', { classe: 'consigne', texte: 'Faites défiler ici.' }), ...blocs]);
      scene.append(fenetre);
      reveler(blocs);
      return parcourir(fenetre);
    },
  },
  {
    nom: 'barre-de-lecture',
    titre: 'La barre de lecture',
    phrase: 'Comme le marque-page qui dépasse d’un livre : on voit d’un coup d’œil ce qui reste.',
    comment: [
      'Ce qui bouge : la largeur d’un trait, par « scale », de 0 à 1.',
      'Qui s’en charge : le navigateur seul, avec « animation-timeline: scroll() » dans la classe .barre-de-lecture.',
      'Sans cela : suivreLaLecture() la fait avancer d’un cran à chaque paragraphe ; sans script non plus, il n’y a pas de barre.',
    ],
    monter(scene) {
      const barre = el('div', { classe: 'barre-de-lecture', 'aria-hidden': 'true' });
      const texte = el('div', { classe: 'texte' }, paragraphes());
      const fenetre = page('Un texte à lire', [barre, texte]);
      scene.append(fenetre);
      suivreLaLecture(barre, texte);
      return parcourir(fenetre);
    },
  },
  {
    nom: 'entete',
    titre: 'L’en-tête qui se réduit',
    phrase: 'Comme quelqu’un qui se tasse au cinéma pour laisser voir derrière lui.',
    comment: [
      'Ce qui bouge : le fond se tasse, le titre remonte et rapetisse. La hauteur réelle ne change pas, donc le texte ne saute pas.',
      'Qui s’en charge : le navigateur seul, sur les 8 premiers rem de défilement ; classe .entete-qui-se-reduit.',
      'Sans cela : l’en-tête reste grand, et tout marche.',
    ],
    monter(scene) {
      const fenetre = page('Une page avec son en-tête', [
        el('div', { classe: 'entete-qui-se-reduit' }, el('strong', { classe: 'entete-titre', texte: 'Carnet de bord' })),
        el('div', { classe: 'texte' }, paragraphes()),
      ]);
      scene.append(fenetre);
      return parcourir(fenetre);
    },
  },
  {
    nom: 'profondeur',
    titre: 'Un peu de profondeur',
    phrase: 'Comme par la vitre d’un train : ce qui est loin passe moins vite.',
    comment: [
      'Ce qui bouge : l’image, de quelques points dans son cadre pendant qu’il traverse l’écran.',
      'Qui s’en charge : le navigateur seul ; classes .cadre et .en-profondeur.',
      'Sans cela : une image ordinaire dans son cadre.',
    ],
    monter: (scene) => monterUnPaysage(scene, 'Une image qui a du fond', 'en-profondeur'),
  },
  {
    nom: 'cadrage',
    titre: 'L’image qui se cadre',
    phrase: 'Comme un photographe qui recule d’un pas pour tout faire tenir.',
    comment: [
      'Ce qui bouge : la taille de l’image, de 130 à 100 %, jusqu’au milieu de l’écran. Le cadre, lui, ne bouge pas.',
      'Qui s’en charge : le navigateur seul ; classes .cadre et .se-cadre.',
      'Sans cela : l’image est déjà bien cadrée.',
    ],
    monter: (scene) => monterUnPaysage(scene, 'Une image qui se cadre', 'se-cadre'),
  },
  {
    nom: 'ressorts',
    titre: 'Trois ressorts',
    phrase: 'Comme trois ferme-portes : un mou, un nerveux, un ferme.',
    comment: [
      'Ce qui bouge : chaque bille, par « translate ». Souple dépasse et revient, vif à peine, ferme jamais.',
      'Qui s’en charge : une vraie équation de ressort, recopiée dans la feuille : point par point pour souple (« linear() »), en courbe ordinaire pour les deux autres.',
      'Sans cela : une courbe ordinaire de la même allure ; mouvement coupé, la bille est arrivée tout de suite.',
    ],
    monter(scene) {
      const pistes = Object.keys(RESSORTS).map((nom) => el('div', { classe: 'piste' }, [
        el('span', { texte: nom }), el('div', { classe: 'rail-de-bille' }, el('div', { classe: `bille bille-${nom}` })),
      ]));
      scene.append(...pistes);
      return () => pistes.forEach((piste) => piste.classList.toggle('arrivee'));
    },
  },
  {
    nom: 'appui',
    titre: 'Répondre au doigt',
    phrase: 'Comme une touche de piano : elle s’enfonce tout de suite, et remonte aussi vite.',
    comment: [
      'Ce qui bouge : la taille, de 4 % au plus ; pour la carte, aussi l’opacité d’un voile déjà peint. Le second bouton remonte sur un ressort.',
      'Qui s’en charge : du CSS seul, avec :hover et :active ; classes .repond-au-doigt, .s-eclaire et .en-ressort.',
      'Sans cela : le bouton marche pareil, il ne s’enfonce pas.',
    ],
    monter(scene) {
      const bouton = el('button', { type: 'button', classe: 'repond-au-doigt plein', texte: 'Appuyez' });
      const nerveux = el('button', { type: 'button', classe: 'repond-au-doigt en-ressort', texte: 'Appuyez, avec un ressort' });
      const carte = el('button', { type: 'button', classe: 'repond-au-doigt s-eclaire bloc', texte: 'Une carte : survolez, puis appuyez.' });
      scene.append(el('div', { classe: 'colonne' }, [bouton, nerveux, carte]));
      const { courbe, duree } = ecrireRessort(RESSORTS.vif);
      return () => {
        if (mouvementVoulu()) {
          [bouton, nerveux, carte].forEach((touche) => touche.animate([{ scale: '0.96' }, { scale: '1' }], { duration: duree, easing: courbe }));
        }
      };
    },
  },
  {
    nom: 'curseur',
    titre: 'Le curseur, et un ressort sous le doigt',
    phrase: 'Comme le variateur d’une lampe : la poignée gonfle un peu quand on la tient.',
    comment: [
      'Ce qui bouge : la poignée, par « scale » ; et la pastille de l’interrupteur, qui prend ici le ressort vif (.en-ressort).',
      'Qui s’en charge : du CSS seul, sur une vraie case à cocher et un vrai curseur ; classes .interrupteur et .curseur.',
      'Sans cela : tout change d’un coup, et le clavier marche pareil.',
    ],
    monter(scene) {
      const lampe = el('input', { type: 'checkbox', role: 'switch', classe: 'interrupteur' });
      scene.append(el('div', { classe: 'colonne en-ressort' }, [
        el('label', { classe: 'reglage' }, ['Lumière du salon', lampe]),
        el('label', { classe: 'reglage reglage-haut' }, ['Intensité', el('input', { type: 'range', classe: 'curseur', min: 0, max: 100, value: 40 })]),
      ]));
      return () => {
        lampe.checked = !lampe.checked;
      };
    },
  },
  {
    nom: 'retour',
    titre: 'Réussi ou refusé',
    phrase: 'Comme une tête : elle hoche pour dire oui, elle se secoue pour dire non.',
    comment: [
      'Ce qui bouge : la boîte gonfle de 3 %, ou se secoue de quelques points, puis un ressort la calme.',
      'Qui s’en charge : repondre(), qui pose aussi la marque data-retour, colorée par la feuille.',
      'Sans cela : la couleur, et surtout la phrase, disent le résultat.',
    ],
    monter(scene) {
      const boite = el('p', { role: 'status', classe: 'bloc', texte: 'Essayez l’un des deux.' });
      const oui = () => {
        boite.textContent = 'C’est enregistré.';
        repondre(boite, 'reussi');
      };
      const non = () => {
        boite.textContent = 'Refusé : le code a quatre chiffres.';
        repondre(boite, 'refuse');
      };
      scene.append(el('div', { classe: 'colonne' }, [
        boite,
        el('div', { classe: 'cote-a-cote' }, [
          el('button', { type: 'button', classe: 'repond-au-doigt', texte: 'Un bon code', ecouter: { click: oui } }),
          el('button', { type: 'button', classe: 'repond-au-doigt', texte: 'Un mauvais code', ecouter: { click: non } }),
        ]),
      ]));
      return () => (boite.dataset.retour === 'refuse' ? oui() : non());
    },
  },
  {
    nom: 'glisser-pour-fermer',
    titre: 'Pousser pour fermer',
    phrase: 'Comme une feuille sur une table : on la pousse du bout du doigt, elle tombe ; trop peu, elle revient.',
    comment: [
      'Ce qui bouge : la carte suit le doigt ; un ressort la ramène en repartant de la vitesse de la main.',
      'Qui s’en charge : glisserPourFermer(). Il laisse au navigateur le défilement vertical.',
      'Sans cela : le bouton « Fermer » de chaque carte fait la même chose, au clavier aussi.',
    ],
    monter(scene) {
      const pile = el('div', { classe: 'colonne', tabindex: -1, role: 'group', 'aria-label': 'Messages' });
      /** @param {string} texte */
      const message = (texte) => {
        const fermer = () => {
          const avaitLeFocus = carte.contains(document.activeElement);
          carte.remove();
          if (avaitLeFocus) {
            pile.focus();
          }
        };
        const carte = el('div', { classe: 'bloc message-a-pousser' }, [
          el('span', { texte }),
          el('button', { type: 'button', texte: 'Fermer', 'aria-label': `Fermer : ${texte}`, ecouter: { click: fermer } }),
        ]);
        glisserPourFermer(carte, { fermer });
        return carte;
      };
      const remettre = () => pile.replaceChildren(...['Le pain est cuit.', 'Le train a dix minutes de retard.', 'Il va pleuvoir ce soir.'].map(message));
      remettre();
      scene.append(pile);
      return remettre;
    },
  },
  {
    nom: 'tirer-une-ligne',
    titre: 'Tirer pour voir les actions',
    phrase: 'Comme un tiroir plat sous la ligne : on tire, il s’arrête sur son cran.',
    comment: [
      'Ce qui bouge : la ligne, qui défile de côté jusqu’au cran suivant.',
      'Qui s’en charge : le défilement du navigateur et « scroll-snap » ; classe .se-tire, aucun script.',
      'Sans cela : la touche Tab va droit aux boutons, et la ligne s’ouvre d’elle-même ; à la souris, une barre fine reste visible.',
    ],
    monter(scene) {
      const lignes = ['Courrier de lundi', 'Facture de novembre'].map((texte) => el('div', { classe: 'se-tire', tabindex: 0, role: 'group', 'aria-label': texte }, [
        el('div', { classe: 'bloc', texte }),
        el('div', { classe: 'actions' }, ['Garder', 'Jeter'].map((nom) => el('button', { type: 'button', texte: nom, 'aria-label': `${nom} : ${texte}` }))),
      ]));
      scene.append(el('div', { classe: 'colonne' }, lignes));
      let ouverte = false;
      return () => {
        ouverte = !ouverte;
        lignes[0].scrollBy({ left: ouverte ? 1e4 : -1e4, behavior: mouvementVoulu() ? 'smooth' : 'instant' });
      };
    },
  },
];
