// Les vignettes des passages : ce qui relie deux écrans, ou deux états d'un même écran.

import { el, liste, signal } from '../../noyau/noyau.js';
import { svg } from '../../noyau/svg.js';
import { mouvementVoulu } from '../../mouvements/reglages.js';
import { rester, sortir } from '../../mouvements/sortir.js';
import { glisser } from '../../transitions/glisser.js';
import { VUE, creerPassage } from '../../transitions/passer.js';
import { creerVoyage } from '../../transitions/voyager.js';
import { relancer } from './vignette.js';

// Une page n'a qu'un passage : toutes les vignettes s'en servent. Chacune désigne sa « vue », donc le repli n'a pas à la deviner.
const passer = creerPassage({ permis: mouvementVoulu, repli: creerVoyage(() => null) });
const permis = mouvementVoulu;

/** @param {string} texte @param {() => unknown} click */
const bouton = (texte, click) => el('button', { type: 'button', texte, ecouter: { click: () => {
  click();
} } });

const LIEUX = [
  { cle: 'dunes', titre: 'Les dunes', phrase: 'Le sable garde la chaleur du jour jusqu’à minuit.' },
  { cle: 'baie', titre: 'La baie', phrase: 'À marée basse, on la traverse à pied en une heure.' },
  { cle: 'cedres', titre: 'Les cèdres', phrase: 'Les plus vieux ont vu passer cinq siècles.' },
];

/** @param {HTMLElement} scene */
function monterVoyage(scene) {
  const carte = (/** @type {typeof LIEUX[number]} */ lieu) => el('button', { type: 'button', classe: 'voyage-carte', 'data-lieu': lieu.cle,
    ecouter: { click: () => {
      ouvrir(lieu);
    } } }, [el('span', { classe: `paysage paysage-${lieu.cle}` }), el('span', { classe: 'voyage-titre', texte: lieu.titre })]);
  const cartes = () => el('div', { classe: 'voyage-cartes' }, LIEUX.map(carte));
  const fiche = (/** @type {typeof LIEUX[number]} */ lieu) => el('div', { classe: 'voyage-fiche' }, [
    el('div', { classe: `paysage paysage-${lieu.cle}` }),
    el('h4', { classe: 'voyage-titre', tabindex: -1, texte: lieu.titre }),
    el('p', { texte: lieu.phrase }),
    bouton('Revenir aux cartes', () => fermer(lieu)),
  ]);
  const vue = el('div', { classe: 'voyage-vue' }, cartes());

  /** L'image et le titre de ce lieu, dans la vue du moment. @param {string} cle */
  const partages = (cle) => ['paysage', 'voyage-titre'].map((classe) => {
    const trouver = () => vue.querySelector(`[data-lieu="${cle}"] .${classe}`) ?? vue.querySelector(`.voyage-fiche .${classe}`);
    return { nom: classe, avant: trouver(), apres: trouver };
  });
  /** @param {typeof LIEUX[number]} lieu */
  const ouvrir = (lieu) => passer(() => {
    vue.replaceChildren(fiche(lieu));
    /** @type {HTMLElement | null} */ (vue.querySelector('h4'))?.focus({ preventScroll: true });
  }, { sens: 'avancer', partages: [{ nom: VUE, avant: vue, apres: () => vue }, ...partages(lieu.cle)] });
  /** @param {typeof LIEUX[number]} lieu */
  const fermer = (lieu) => passer(() => {
    vue.replaceChildren(cartes());
    /** @type {HTMLElement | null} */ (vue.querySelector(`[data-lieu="${lieu.cle}"]`))?.focus({ preventScroll: true });
  }, { sens: 'revenir', partages: [{ nom: VUE, avant: vue, apres: () => vue }, ...partages(lieu.cle)] });

  scene.append(vue);
  return () => {
    passer(() => vue.replaceChildren(cartes()), { direct: true });
    ouvrir(LIEUX[1]);
  };
}

const ETAPES = ['Choisir un livre', 'Dire où le livrer', 'Relire', 'C’est parti'];

/** @param {HTMLElement} scene */
function monterSens(scene) {
  const rang = signal(0);
  const etape = el('div', { classe: 'sens-etape' }, [
    el('span', { classe: 'sens-numero', 'aria-hidden': 'true', texte: () => String(rang.lire() + 1) }),
    el('p', { 'aria-live': 'polite', texte: () => `Étape ${rang.lire() + 1} sur ${ETAPES.length} : ${ETAPES[rang.lire()]}` }),
  ]);
  /** @param {number} vers */
  const aller = (vers) => {
    const de = rang.regarder();
    if (vers >= 0 && vers < ETAPES.length && vers !== de) {
      passer(() => rang.ecrire(vers), { sens: vers > de ? 'avancer' : 'revenir', partages: [{ nom: VUE, avant: etape, apres: () => etape }] });
    }
  };
  /** Pas `disabled` : le bouton perdrait le focus au moment où l'on arrive au bout. @param {string} texte @param {number} pas @param {number} bout */
  const pas = (texte, pas, bout) => el('button', { type: 'button', texte, 'aria-disabled': () => rang.lire() === bout, ecouter: { click: () => {
    aller(rang.regarder() + pas);
  } } });
  scene.append(etape, el('div', { classe: 'passages-boutons' }, [pas('Précédent', -1, 0), pas('Suivant', 1, ETAPES.length - 1)]));
  return () => {
    passer(() => rang.ecrire(0), { direct: true });
    aller(1);
  };
}

const FRUITS = ['Figue', 'Abricot', 'Datte', 'Grenade', 'Pêche', 'Raisin'];

/** @param {HTMLElement} scene */
function monterListe(scene) {
  const fruits = signal(FRUITS.slice(0, 5));
  const lignes = el('ul', { classe: 'fruits' }, liste(fruits, { rendre: (fruit) => {
    const nom = fruit.regarder();
    return el('li', { classe: 'fruit' }, [nom, el('button', { type: 'button', 'aria-label': `Retirer ${nom}`, texte: '×', ecouter: { click: () => {
      changer((f) => f.filter((n) => n !== nom));
    } } })]);
  } }));
  /** @param {(avant: string[]) => string[]} geste */
  const changer = (geste) => glisser(lignes, () => fruits.modifier(geste), { permis, partants: true });
  scene.append(
    el('div', { classe: 'passages-boutons' }, [
      bouton('Ajouter', () => changer((f) => {
        const neuf = FRUITS.find((nom) => !f.includes(nom));
        return neuf === undefined ? f : [neuf, ...f];
      })),
      bouton('Ranger', () => changer((f) => {
        const range = [...f].sort((a, b) => a.localeCompare(b, 'fr'));
        return range.every((nom, i) => nom === f[i]) ? range.reverse() : range;
      })),
      bouton('Noms courts', () => changer((f) => (f.some((nom) => nom.length > 6) ? f.filter((nom) => nom.length <= 6) : [...FRUITS]))),
    ]),
    lignes,
    el('p', { classe: 'fruits-compte', role: 'status', texte: () => `Fruits dans le panier : ${fruits.lire().length}` }),
  );
  return () => {
    fruits.ecrire(FRUITS.slice(0, 5));
    // En un seul geste : deux partent, un arrive, les autres changent de place.
    changer(() => ['Pêche', 'Raisin', 'Datte', 'Figue']);
  };
}

/** @param {HTMLElement} scene */
function monterEntree(scene) {
  const message = el('p', { classe: 'message entre-et-sort', hidden: true, texte: 'Votre carnet est enregistré.' });
  const montrer = () => {
    rester(message);
    message.removeAttribute('hidden');
  };
  const cacher = () => {
    if (!message.hasAttribute('hidden')) {
      sortir(message, () => message.setAttribute('hidden', ''));
    }
  };
  scene.append(el('div', { classe: 'passages-boutons' }, [bouton('Montrer', montrer), bouton('Cacher', cacher)]), message,
    el('p', { classe: 'message-dessous', texte: 'Ce texte ne bouge pas : le message se pose au-dessus.' }));
  return () => {
    rester(message);
    message.setAttribute('hidden', '');
    // Lire une mesure oblige le navigateur à constater que le message est parti ; sinon il n'aurait rien vu bouger.
    message.getBoundingClientRect();
    montrer();
  };
}

/** @type {readonly import('./vignette.js').Vignette[]} */
export const vignettes = [
  {
    nom: 'entre-deux-pages',
    titre: 'D’une page à une autre',
    phrase: 'Comme une photo qu’on emporte d’une pièce à l’autre : on change de lieu, elle reste sous les yeux. Touchez un lieu.',
    comment: [
      'Ce qui bouge : l’image et le nom du lieu vont à leur place dans l’autre page. Ce sont deux vraies pages : l’adresse change.',
      'Qui s’en charge : le navigateur, sur deux lignes de CSS ; entre-pages.js lui dit quelle image suivre, et dans quel sens.',
      'Sans cela, ou mouvement coupé : le lien est un lien, et l’autre page s’ouvre d’un coup.',
    ],
    monter(scene) {
      scene.append(el('ul', { classe: 'lieux' }, LIEUX.map(({ cle, titre }) => el('li', {}, el('a', { classe: 'lieu', href: `lieux/${cle}.html` }, [
        el('span', { classe: `paysage paysage-${cle}`, 'data-voyage': 'paysage' }), el('span', { classe: 'lieu-nom', 'data-voyage': 'nom', texte: titre }),
      ])))));
      return null;
    },
  },
  {
    nom: 'voyage',
    titre: 'Une carte qui devient l’en-tête',
    phrase: 'Comme une valise qu’on suit des yeux sur le quai : on sait d’où elle vient et où elle va.',
    comment: [
      'Ce qui bouge : l’image et le titre glissent de la carte à la fiche. Le reste change en fondu.',
      'Qui s’en charge : le navigateur photographie avant et après, et relie ce qui porte le même nom (transitions/passer.js).',
      'Sans cela : voyager.js mesure les deux places et anime la différence. Avec moins de mouvement, la fiche s’affiche d’un coup.',
    ],
    monter: monterVoyage,
  },
  {
    nom: 'sens-du-passage',
    titre: 'Avancer, revenir',
    phrase: 'Comme les pages d’un livre : la suivante vient de la droite, la précédente de la gauche.',
    comment: [
      'Ce qui bouge : l’ancienne étape part d’un côté, la nouvelle vient de l’autre.',
      'Qui s’en charge : passer() écrit le sens sur la page, et la feuille de style choisit le côté. En arabe, tout s’inverse.',
      'Sans cela : le numéro de l’étape est écrit en toutes lettres. Le sens aide, il ne porte aucune information à lui seul.',
    ],
    monter: monterSens,
  },
  {
    nom: 'liste-vivante',
    titre: 'Une liste qui se range sans sauter',
    phrase: 'Comme des gens sur un banc : quand l’un se lève, les autres se poussent.',
    comment: [
      'Ce qui bouge : chaque ligne part de son ancienne place. Celle qui s’en va pâlit sur place, et le texte d’après suit.',
      'Qui s’en charge : glisser() mesure avant, change la liste, mesure après, puis anime la différence.',
      'Sans cela : la liste est rangée tout de suite. Elle l’est déjà pendant le mouvement : on ne voit que le trajet.',
    ],
    monter: monterListe,
  },
  {
    nom: 'entre-et-sort',
    titre: 'Un message qui arrive et repart',
    phrase: 'Comme un acteur : il entre, et il salue avant de quitter la scène.',
    comment: [
      'Ce qui bouge : le message monte un peu en apparaissant, et redescend en partant, plus vite.',
      'Qui s’en charge : la feuille de style pour l’entrée (@starting-style), sortir() pour la sortie, dans tous les navigateurs.',
      'Sans cela : il est là, ou il n’est plus là. S’il est rappelé pendant qu’il sort, il revient sur ses pas.',
    ],
    monter: monterEntree,
  },
  {
    nom: 'cascade',
    titre: 'L’un après l’autre',
    phrase: 'Comme une file qui entre dans une salle : on voit chacun, sans attendre longtemps.',
    comment: [
      'Ce qui bouge : chaque carte monte un peu en apparaissant, 40 millisecondes après la précédente.',
      'Qui s’en charge : la feuille de style seule ; classe .en-cascade sur la liste. À partir de la septième, toutes ensemble.',
      'Sans cela : les cartes sont toutes là, tout de suite.',
    ],
    monter(scene) {
      const file = el('ul', { classe: 'file' }, Array.from({ length: 8 }, (_, rang) => el('li', { texte: String(rang + 1) })));
      const arriver = () => {
        file.classList.remove('en-cascade');
        file.getBoundingClientRect();
        file.classList.add('en-cascade');
      };
      scene.append(file);
      return arriver;
    },
  },
  {
    nom: 'trace',
    titre: 'Un dessin qui se trace',
    phrase: 'Comme une main qui dessine : le trait avance, et l’on comprend la forme.',
    comment: [
      'Ce qui bouge : chaque trait s’allonge du début à la fin, une fois.',
      'Qui s’en charge : la feuille de style ; classe .se-trace, sur un trait dont pathLength vaut 1.',
      'Sans cela : le dessin est complet dès le départ.',
    ],
    monter(scene) {
      const traits = ['M20 150Q90 40 160 110T300 60', 'M20 150H300', 'M20 150V30'].map((d) => svg('path', { d, pathLength: 1, class: 'se-trace' }));
      scene.append(svg('svg', { class: 'croquis', viewBox: '0 0 320 180', role: 'img', 'aria-label': 'Une courbe et ses deux axes' }, traits));
      return () => relancer(scene);
    },
  },
];
