// Les vignettes des jetons et des éléments. Les premières montrent la matière (couleurs, tailles, durées), les autres les pièces.

import { creerGabarits, signal } from '../../noyau/noyau.js';
import { fermer, ouvrir } from '../../mouvements/fenetre.js';
import { REGLES_DES_ELEMENTS } from '../../mouvements/regles.js';
import { changerDeTheme } from '../../mouvements/theme.js';
import { relancer } from './vignette.js';

const { el } = creerGabarits(REGLES_DES_ELEMENTS);

/** « aucune » : un site qui n'a choisi que ses deux teintes. */
const PERSONNALITES = [['aucune', 'Sans nom'], ['unisson', 'Unisson'], ['revue', 'Revue du monde'], ['laboratoire', 'Laboratoire']];

/** Une personnalité à la fois, et de quoi passer à la suivante. */
function tourDesPersonnalites() {
  const rang = signal(1);
  return {
    cle: () => PERSONNALITES[rang.lire()][0],
    nom: () => PERSONNALITES[rang.lire()][1],
    suivante: () => rang.modifier((r) => (r + 1) % PERSONNALITES.length),
  };
}

const COULEURS = [['fond', 'encre', 'Fond'], ['surface', 'discret', 'Surface, texte discret'], ['surface-haute', 'accent', 'Surface haute, accent'],
  ['accent', 'sur-accent', 'Accent'], ['accent-doux', 'accent', 'Accent doux'], ['survol', 'encre', 'Survol']];
const TAILLES = ['chiffre', 'titre-1', 'titre-2', 'titre-3', 'lecture', 'corps', 'note'];
const DUREES = [['toucher', 'Toucher, 100 ms'], ['sortie', 'Sortir, 160 ms'], ['entree', 'Entrer, 240 ms'], ['trajet', 'Se déplacer, 320 ms'],
  ['recit', 'Le grand geste, 700 ms']];

/** Les couleurs qui ont un sens : à qui elles sont, ce qu'elles nomment, et le trait qui les double. */
const SENS = [['revue', 'Les rubriques de la Revue', [['rubrique-monde', 'Monde'], ['rubrique-algerie', 'Algérie'], ['rubrique-guerres', 'Guerres'], ['rubrique-ia', 'IA'],
  ['rubrique-science', 'Science'], ['rubrique-sante', 'Santé']]],
['laboratoire', 'Les lois du Laboratoire', [['loi-newton', 'Newton, en tirets'], ['loi-einstein', 'Einstein, trait plein'], ['loi-changee', 'Loi changée, en pointillés']]]];

/** La même page pour tout le monde : seul l'attribut change. @param {string} cle @param {string} nom @param {() => string | null} theme */
const memePage = (cle, nom, theme) => el('section', { classe: 'meme-page', 'data-personnalite': cle, 'data-theme': theme, 'aria-label': nom }, [
  el('p', { classe: 'meme-page-tete' }, [el('strong', { texte: nom }), el('span', { texte: 'Réglages' })]),
  el('h4', { classe: 'meme-page-question', texte: 'Par où commencer ce soir ?' }),
  el('p', { classe: 'meme-page-texte', texte: 'Une question, une seule action, et un trait qui dit quelque chose de vrai.' }),
  el('p', { classe: 'meme-page-chiffre' }, ['27', el('small', { texte: ' décembre' })]),
  el('div', { classe: 'meme-page-trait', 'aria-hidden': 'true' }),
  el('button', { type: 'button', classe: 'bouton bouton-plein', texte: 'Commencer' }),
]);

/** @type {readonly import('./vignette.js').Vignette[]} */
export const vignettes = [
  {
    nom: 'personnalites',
    titre: 'La même page, trois personnalités',
    phrase: 'Comme trois frères : la même démarche, pas la même voix. « Rejouer » les passe du sombre au clair, ou l’inverse.',
    comment: [
      'Ce qui change : un seul attribut, data-personnalite, donc les polices et les couleurs.',
      'Ce qui ne change pas : la page, les tailles, les espaces et les durées ; c’est l’air de famille.',
      'Sans cela (navigateur d’avant mai 2024) : les polices changent, les couleurs restent celles du thème sombre d’origine.',
    ],
    monter(scene) {
      // Tant qu'on n'a pas rejoué, les trois pages suivent le thème de la grande.
      const choix = signal(/** @type {string | null} */ (null));
      scene.append(el('div', { classe: 'trois-pages' }, PERSONNALITES.slice(1).map(([cle, nom]) => memePage(cle, nom, () => choix.lire()))));
      return () => choix.modifier((c) => ((c ?? document.documentElement.getAttribute('data-theme')) === 'clair' ? 'sombre' : 'clair'));
    },
  },
  {
    nom: 'couleurs',
    titre: 'Les couleurs, de nuit et de jour',
    phrase: 'Comme une étiquette à deux faces : le navigateur montre la bonne. « Rejouer » passe à la personnalité suivante.',
    comment: [
      'Une couleur, c’est une clarté, une vivacité et une teinte (OKLCH) : la clarté fait le contraste, la teinte fait le caractère.',
      'light-dark() garde les deux faces au même endroit ; un essai recalcule chaque contraste depuis la feuille.',
      'Sans cela : le thème sombre d’origine, en numéros ordinaires.',
    ],
    monter(scene) {
      const { cle, nom, suivante } = tourDesPersonnalites();
      scene.append(el('p', { classe: 'legende-de-scene', role: 'status', texte: nom }), el('div', { classe: 'deux-faces' }, ['sombre', 'clair'].map((theme) => el('ul', {
        classe: 'nuancier', 'data-theme': theme, 'data-personnalite': cle, 'aria-label': `Thème ${theme}`,
      }, COULEURS.map(([fond, encre, texte]) => el('li', { classe: `teinte fond-${fond} encre-${encre}`, texte }))))));
      return suivante;
    },
  },
  {
    nom: 'sens',
    titre: 'Des couleurs qui veulent dire quelque chose',
    phrase: 'Comme les lignes de métro : une couleur, un nom, toujours les mêmes. « Rejouer » passe du sombre au clair.',
    comment: [
      'Dans la Revue, la rubrique affichée prête sa couleur à l’accent de la page : un attribut, data-rubrique.',
      'Au Laboratoire, une loi a sa couleur et son trait : on lit la scène sans distinguer les teintes.',
      'Chacune passe le même contrôle de contraste que l’accent, dans les deux thèmes.',
    ],
    monter(scene) {
      const clair = signal(false);
      scene.append(el('div', { classe: 'deux-faces' }, SENS.map(([cle, nom, couleurs]) => el('section', {
        classe: 'sens', 'data-personnalite': String(cle), 'data-theme': () => (clair.lire() ? 'clair' : 'sombre'),
      }, [
        el('h4', { texte: String(nom) }),
        el('ul', {}, /** @type {string[][]} */ (couleurs).map(([jeton, texte]) => el('li', { classe: `sens-${jeton}`, texte }))),
      ]))));
      return () => clair.modifier((c) => !c);
    },
  },
  {
    nom: 'textes',
    titre: 'Sept tailles de texte',
    phrase: 'Comme des voix, du murmure à l’annonce. Les grandes suivent la largeur de l’écran. « Rejouer » change de police.',
    comment: [
      'clamp() donne un plancher, une pente et un plafond : la taille suit l’écran sans jamais sortir des deux bouts.',
      'Le plafond fait deux fois et demie le plancher au plus : le zoom de la personne agrandit toujours vraiment.',
      'Toutes les polices sont déjà dans l’ordinateur ; ailleurs, une voisine la remplace.',
    ],
    monter(scene) {
      const { cle, nom, suivante } = tourDesPersonnalites();
      scene.append(el('div', { classe: 'echelle', 'data-personnalite': cle }, [
        el('p', { classe: 'legende-de-scene', role: 'status', texte: nom }),
        ...TAILLES.map((taille) => el('p', { classe: `taille taille-${taille}`, texte: taille === 'chiffre' ? '1 789' : `Il neige (${taille})` })),
      ]));
      return suivante;
    },
  },
  {
    nom: 'mesures',
    titre: 'Les espaces et les coins',
    phrase: 'Comme une règle d’écolier : huit crans, et l’on ne mesure jamais entre deux.',
    comment: [
      'Huit espaces, de 4 à 96 points : deux choses liées sont proches, deux parties sont loin.',
      'Trois rayons : petit pour ce qu’on touche, moyen pour une image, grand pour la scène. L’ombre est pour ce qui flotte.',
      'Tout est en rem : la page entière grandit avec la taille de texte choisie dans le navigateur.',
    ],
    monter(scene) {
      scene.append(
        el('ol', { classe: 'espaces', 'aria-label': 'Les huit espaces' }, Array.from({ length: 8 }, (_, i) => el('li', { classe: `espace espace-${i + 1}` }))),
        el('ul', { classe: 'coins', 'aria-label': 'Les coins et l’ombre' }, ['petit', 'moyen', 'grand', 'flottant'].map((coin) => el('li', { classe: `coin coin-${coin}`, texte: coin }))),
      );
      return () => relancer(scene);
    },
  },
  {
    nom: 'durees',
    titre: 'Cinq durées',
    phrase: 'Comme une porte : on l’ouvre en douceur, on la ferme sans traîner.',
    comment: [
      'Ce qui bouge : le même point, sur le même trajet ; seules la durée et la courbe changent.',
      'On entre en freinant, on sort en accélérant, et l’on sort plus vite qu’on n’entre.',
      'Mouvement coupé : chaque durée est multipliée par zéro, le point est déjà arrivé.',
    ],
    monter(scene) {
      const arrive = signal(false);
      scene.append(el('ul', { classe: 'rails', 'data-arrive': () => String(arrive.lire()) }, DUREES.map(([nom, texte]) => el('li', {}, [
        texte, el('span', { classe: 'rail', 'aria-hidden': 'true' }, [el('span', { classe: `rail-mobile rail-${nom}` })]),
      ]))));
      return () => arrive.modifier((a) => !a);
    },
  },
  {
    nom: 'boutons',
    titre: 'Les boutons',
    phrase: 'Comme une poignée : on voit d’un coup d’œil laquelle ouvre la porte. « Rejouer » éteint et rallume.',
    comment: [
      'Trois forces : plein pour l’action principale, simple pour les autres, discret pour ce qu’on peut oublier.',
      'Chacun fait 44 points de haut, montre le focus du clavier, et ne réagit au survol que s’il y a une souris.',
      'Éteint, son bord est en pointillé : la couleur n’est jamais seule à le dire.',
    ],
    monter(scene) {
      const eteint = signal(false);
      const bouton = (/** @type {string} */ classe, /** @type {string} */ texte) => el('button', { type: 'button', classe, texte, disabled: eteint });
      scene.append(el('div', { classe: 'rangee' }, [bouton('bouton bouton-plein', 'Garder'), bouton('bouton', 'Comparer'), bouton('bouton bouton-discret', 'Plus tard')]));
      return () => eteint.modifier((e) => !e);
    },
  },
  {
    nom: 'carte',
    titre: 'La carte',
    phrase: 'Comme une fiche de bibliothèque : on la prend par n’importe quel bord. « Rejouer » rétrécit sa place.',
    comment: [
      'Toute la carte se clique, mais il n’y a qu’un lien, celui du titre : une vitre transparente l’étend jusqu’aux bords.',
      'Elle regarde la largeur de sa boîte, pas celle de l’écran (requête de conteneur), pour ranger le dessin à côté ou dessus.',
      'Pas de cadre ni d’ombre : une surface un peu différente suffit à la détacher.',
    ],
    monter(scene) {
      const etroite = signal(false);
      scene.append(el('div', { classe: 'boite', 'data-etroite': () => String(etroite.lire()) }, [el('article', { classe: 'carte carte-lien' }, [
        el('div', { classe: 'fiche-dessin', 'aria-hidden': 'true' }),
        el('div', {}, [el('h4', {}, [el('a', { href: '#carte', texte: 'La botanique des talus' })]), el('p', { texte: 'Ce qui pousse au bord des routes, et pourquoi on ne le voit plus.' })]),
      ])]));
      return () => etroite.modifier((e) => !e);
    },
  },
  {
    nom: 'champ',
    titre: 'Un champ qui explique son erreur',
    phrase: 'Comme un bon guichetier : il dit ce qui ne va pas, et comment faire. « Rejouer » écrit une année impossible.',
    comment: [
      'On vérifie quand la personne quitte le champ, pas pendant qu’elle tape.',
      'Le message est relié au champ (aria-describedby) : le lecteur d’écran le lit avec lui. Vide, il ne prend pas de place.',
      'Le bord s’épaissit et une phrase arrive : on comprend sans voir le rouge.',
    ],
    monter(scene) {
      const annee = signal('');
      const erreur = signal('');
      const juger = () => {
        const n = Number(annee.regarder());
        erreur.ecrire(annee.regarder() === '' || (Number.isInteger(n) && n >= 1895 && n <= 2026) ? '' : 'Le cinéma commence en 1895 : écrivez une année entre 1895 et 2026.');
      };
      scene.append(el('div', { classe: 'champ' }, [
        el('label', { for: 'vignette-annee', texte: 'Année de sortie' }),
        el('input', { id: 'vignette-annee', inputmode: 'numeric', autocomplete: 'off', valeur: annee, 'aria-describedby': 'vignette-annee-aide vignette-annee-erreur',
          'aria-invalid': () => erreur.lire() !== '', ecouter: { input: (e) => {
            annee.ecrire(e.currentTarget.value);
          }, change: juger } }),
        el('p', { classe: 'champ-aide', id: 'vignette-annee-aide', texte: 'Quatre chiffres, par exemple 1968.' }),
        el('p', { classe: 'champ-erreur', id: 'vignette-annee-erreur', texte: erreur }),
      ]));
      return () => {
        annee.modifier((a) => (a === '1492' ? '1968' : '1492'));
        juger();
      };
    },
  },
  {
    nom: 'interrupteur',
    titre: 'L’interrupteur',
    phrase: 'Comme celui du mur : on touche n’importe où sur la plaque, et l’effet est immédiat.',
    comment: [
      'C’est une vraie case à cocher : la touche Espace et le lecteur d’écran marchent sans une ligne de script.',
      'Ce qui bouge : la pastille, en translate ; la position dit l’état, la couleur le répète.',
      'Mouvement coupé : la pastille est tout de suite à sa place.',
    ],
    monter(scene) {
      const nuit = signal(true);
      scene.append(...[['Prévenir la nuit', nuit], ['Garder pour plus tard', signal(false)]].map(([texte, etat]) => {
        const allume = /** @type {import('../../noyau/noyau.js').Ecriture<boolean>} */ (etat);
        return el('label', { classe: 'reglage' }, [String(texte), el('input', { type: 'checkbox', role: 'switch', classe: 'interrupteur', coche: allume, ecouter: { change: (e) => {
          allume.ecrire(e.currentTarget.checked);
        } } })]);
      }));
      return () => nuit.modifier((n) => !n);
    },
  },
  {
    nom: 'panneau',
    titre: 'Un panneau qui s’ouvre',
    phrase: 'Comme un tiroir : il s’ouvre juste assez pour ce qu’il contient.',
    comment: [
      'Ce qui bouge : une rangée de grille, de 0 à la hauteur du contenu ; ce qui est dessous descend avec elle.',
      'Qui s’en charge : <details>, l’élément du navigateur ; clavier et recherche dans la page compris.',
      'Sans cela : Firefox referme d’un coup, un navigateur plus ancien ouvre et ferme d’un coup.',
    ],
    monter(scene) {
      const tiroir = el('details', { classe: 'panneau' }, [
        el('summary', { texte: 'Pourquoi le ciel est bleu ?' }),
        el('div', { classe: 'panneau-contenu' }, [el('p', { texte: 'La lumière du Soleil contient toutes les couleurs. L’air disperse mieux le bleu que le rouge : il nous arrive de partout à la fois.' })]),
      ]);
      scene.append(tiroir, el('p', { texte: 'Cette ligne est dessous : elle laisse la place.' }));
      return () => {
        tiroir.open = !tiroir.open;
      };
    },
  },
  {
    nom: 'bulle',
    titre: 'Une bulle attachée à son bouton',
    phrase: 'Comme un ballon au bout d’une ficelle : il suit le bouton, et passe au-dessus s’il n’y a plus de place dessous.',
    comment: [
      'Qui s’en charge : le navigateur ouvre, ferme (Échap, un clic ailleurs) et place la bulle ; pas une ligne de script.',
      'Ce qui bouge : elle arrive en glissant un peu. Elle s’efface aussi en sortant, dans Chrome et Edge seulement.',
      'Sans placement par ancre (Firefox d’avant 2026) : elle s’ouvre au milieu de l’écran, lisible.',
    ],
    monter(scene) {
      const bouton = el('button', { type: 'button', classe: 'bouton', popovertarget: 'vignette-bulle', texte: 'D’où vient ce nombre ?' });
      scene.append(el('div', { classe: 'rangee' }, [bouton]), el('div', { id: 'vignette-bulle', popover: 'auto', classe: 'bulle', texte: 'De 1 204 avis, relevés ce matin. Exemple inventé pour cette page.' }));
      return () => bouton.click?.();
    },
  },
  {
    nom: 'fenetre',
    titre: 'Une fenêtre qui entre et qui sort',
    phrase: 'Comme un guichet : on règle l’affaire, puis on revient exactement où l’on était.',
    comment: [
      'Qui s’en charge : <dialog> garde le clavier dans la fenêtre, écoute Échap, et rend le focus au bouton.',
      'Ce qui bouge : elle monte un peu en entrant. En sortant, fermer() attend la fin de l’animation, puis ferme vraiment.',
      'Mouvement coupé, ou page cachée : elle s’ouvre et se ferme tout de suite.',
    ],
    monter(scene) {
      /** @type {HTMLDialogElement} */
      const fenetre = el('dialog', { classe: 'fenetre', closedby: 'any', 'aria-labelledby': 'vignette-fenetre-titre' }, [
        el('h4', { id: 'vignette-fenetre-titre', texte: 'Ranger ce carnet ?' }),
        el('p', { texte: 'Il quitte l’étagère, et reste dans les archives.' }),
        el('div', { classe: 'fenetre-actions' }, [['bouton', 'Annuler'], ['bouton bouton-plein', 'Ranger']].map(([classe, texte]) => el('button', {
          type: 'button', classe, texte, ecouter: { click: () => fermer(fenetre, { reponse: texte }) },
        }))),
      ]);
      const montrer = () => ouvrir(fenetre);
      scene.append(el('div', { classe: 'rangee' }, [el('button', { type: 'button', classe: 'bouton', texte: 'Ranger le carnet', ecouter: { click: montrer } })]), fenetre);
      return montrer;
    },
  },
  {
    nom: 'bascule',
    titre: 'Changer de thème sans éclair',
    phrase: 'Comme un éclairage de scène : tous les projecteurs changent d’un seul geste.',
    comment: [
      'Le problème : chaque bouton a sa petite transition de couleur, et la page scintillerait en changeant de thème.',
      'Le remède : pendant la bascule, la durée des couleurs vaut zéro ; tout change dans la même image.',
      'Au choix : avec passer(), le navigateur fond l’ancienne page dans la nouvelle.',
    ],
    monter(scene) {
      const clair = signal(false);
      const morceau = el('div', { classe: 'morceau', 'data-theme': 'sombre' });
      const basculer = () => {
        clair.modifier((c) => !c);
        changerDeTheme(clair.regarder() ? 'clair' : 'sombre', { cible: morceau });
      };
      morceau.append(
        el('p', { texte: 'Un morceau de page peut avoir son propre thème.' }),
        el('div', { classe: 'rangee' }, [el('button', { type: 'button', classe: 'bouton bouton-plein', texte: () => (clair.lire() ? 'Passer au sombre' : 'Passer au clair'), ecouter: { click: basculer } }),
          el('span', { classe: 'bouton', texte: 'Un témoin' })]),
      );
      scene.append(morceau);
      return basculer;
    },
  },
  {
    nom: 'attente',
    titre: 'Une attente sobre',
    phrase: 'Comme une table déjà mise : la place est prise, le plat arrive. « Rejouer » charge pendant trois secondes.',
    comment: [
      'La place est réservée tout de suite ; le dessin gris n’arrive qu’après une seconde, pour ne pas clignoter si c’est rapide.',
      'Il respire trois fois, puis se tient tranquille. Une phrase le dit au lecteur d’écran, qui ne lit pas le dessin.',
      'Mouvement coupé : les mêmes formes, immobiles.',
    ],
    monter(scene) {
      const contenu = el('div', { classe: 'plat-servi' }, [el('h4', { texte: 'Marée basse à Cancale' }), el('p', { texte: 'La mer se retire de plusieurs kilomètres, deux fois par jour.' })]);
      const dessin = el('div', { classe: 'squelette', 'aria-hidden': 'true' }, ['titre', 'ligne', 'ligne', 'ligne'].map((forme) => el('div', { classe: `squelette-${forme}` })));
      const etat = el('p', { classe: 'legende-de-scene', role: 'status', texte: 'Chargé.' });
      const place = el('div', { classe: 'place' }, [contenu]);
      scene.append(etat, place);
      /** @type {ReturnType<typeof setTimeout> | undefined} */
      let minuterie;
      return () => {
        clearTimeout(minuterie);
        etat.textContent = 'Chargement…';
        // Une copie neuve : l'attente repart du début, même si l'on rejoue au milieu.
        place.replaceChildren(dessin.cloneNode(true));
        minuterie = setTimeout(() => {
          place.replaceChildren(contenu);
          etat.textContent = 'Chargé.';
        }, 3000);
      };
    },
  },
  {
    nom: 'vide',
    titre: 'Rien à montrer, mais quoi faire',
    phrase: 'Comme une étagère vide avec un petit mot : on sait pourquoi, et ce qu’on peut faire.',
    comment: [
      'Trois choses, toujours les mêmes : ce qui manque, pourquoi, et un seul bouton pour en sortir.',
      'La place n’est jamais celle d’une liste pleine : un vide n’a pas à occuper l’écran.',
      'Rien ne bouge ici, et c’est voulu.',
    ],
    monter(scene) {
      const filtre = signal(true);
      const place = el('div', { classe: 'place' });
      const vide = el('div', { classe: 'vide' }, [
        el('h4', { texte: 'Aucun carnet de 1492' }), el('p', { texte: 'Le plus ancien date de 1895.' }),
        el('button', { type: 'button', classe: 'bouton', texte: 'Voir toutes les années', ecouter: { click: () => montrer(false) } }),
      ]);
      const liste = el('ul', { classe: 'trouves', tabindex: '-1', 'aria-label': 'Carnets trouvés' }, ['Botanique, 1895', 'Marées, 1931', 'Oiseaux, 1968'].map((texte) => el('li', { texte })));
      const montrer = (/** @type {boolean} */ rien) => {
        filtre.ecrire(rien);
        place.replaceChildren(rien ? vide : liste);
        if (!rien) {
          // Le bouton vient de disparaître : le focus va à ce qui l'a remplacé, au lieu de retomber en haut de la page.
          liste.focus();
        }
      };
      place.append(vide);
      scene.append(place);
      return () => montrer(!filtre.regarder());
    },
  },
];
