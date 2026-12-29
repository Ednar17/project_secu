// Les petites pièces que toutes les vues partagent : l'affiche d'une œuvre, la règle de 0 à 100, un champ, un menu, une rangée qui
// défile. Tout passe par el() (dom.js) ; aucune donnée ne se lit ici.

import { ANNEE_MAX, ANNEE_MIN, estUneAnnee } from './adresses.js';
import { classesDeMotif, descriptionDeLAffiche, estAncienne, surveiller } from './animation.js';
import { dire, el, nouvelIdentifiant } from './dom.js';
import { svg } from './noyau/svg.js';
import { sceneDe } from './scenes.js';
import { classeDePart, classeDeTeinte } from './vignette.js';

/** « 1 film », « 2 films » : le nombre et son nom accordé. */
export function pluriel(n, singulier, plurielForme) {
  return `${n} ${n <= 1 ? singulier : plurielForme}`;
}

/** L'année d'un film, les années d'une série ; en toutes lettres quand on ne la connaît pas. */
export function annees(oeuvre) {
  if (oeuvre.annee === null) {
    return 'année inconnue';
  }
  if (oeuvre.type !== 'serie' || oeuvre.anneeFin === null || oeuvre.anneeFin === oeuvre.annee) {
    return String(oeuvre.annee);
  }
  return `${oeuvre.annee}–${oeuvre.anneeFin}`;
}

/** « Film » ou « Série ». */
export function typeEnClair(oeuvre) {
  return oeuvre.type === 'serie' ? 'Série' : 'Film';
}

/** Les classes de la teinte d'une œuvre, tirée de son titre, pour ce qui la met en valeur. */
export function couleursDe(oeuvre) {
  return `couleurs-oeuvre ${classeDeTeinte(oeuvre.titre)}`;
}

/** Un titre sans ses accents, sa casse ni sa ponctuation : « Hôtel Rwanda » et « Hotel Rwanda » se lisent pareil. */
const lettresDe = (titre) => titre.normalize('NFKD').toLowerCase().replace(/[^\p{L}\p{N}]/gu, '') || titre;

/** Le titre original, s'il apprend quelque chose de plus que le titre ; sinon null. */
export function originalAMontrer({ titre, titreOriginal }) {
  return titreOriginal && lettresDe(titreOriginal) !== lettresDe(titre) ? titreOriginal : null;
}

/** Le titre d’une carte, et son titre original ou null, sous son affiche : l’affiche, elle, ne porte aucun texte. */
export function legendeDuTitre(titre, original) {
  return [
    el('span', { classe: 'carte-titre', dir: 'auto', texte: titre }),
    original === null ? null : el('span', { classe: 'carte-original', dir: 'auto', texte: original }),
  ];
}

/** Une forme d'une scène (scenes.js), pleine ou au trait ; ou un groupe de formes qui bouge d'un seul geste. */
function forme({ geste, formes, couleur, opacite, trait, d }) {
  if (formes !== undefined) {
    return svg('g', { classe: `geste geste-${geste}` }, formes.map(forme));
  }
  return svg('path', { d, classe: trait === null ? `f${couleur}` : `trait t${couleur}`, 'stroke-width': trait, opacity: opacite });
}

/**
 * L'affiche d'une œuvre : une scène dessinée par le site (scenes.js), la sienne ou un décor choisi d'après sa fiche. Rien n'y est écrit : le
 * titre est dessous. Par-dessus, un motif animé (animation.js). Un dessin (aria-hidden) ; aucune image chargée, aucune affiche reprise.
 */
export function affiche(oeuvre) {
  const { classes, motif, miroir, formes } = sceneDe(oeuvre);
  const dessin = formes.map(forme);
  return surveiller(el('div', { classe: `affiche ${classes}`, 'aria-hidden': 'true' }, [
    svg('svg', { classe: 'scene', viewBox: '0 0 200 300', preserveAspectRatio: 'xMidYMid slice', focusable: 'false' },
      miroir ? svg('g', { transform: 'translate(200 0) scale(-1 1)' }, dessin) : dessin),
    motif === null ? null : el('span', { classe: classesDeMotif(oeuvre, motif).join(' ') }, [
      el('span', { classe: 'motif-a' }),
      el('span', { classe: 'motif-b' }),
      estAncienne(oeuvre) ? el('span', { classe: 'motif-bandes' }) : null,
    ]),
  ]));
}

/** La description de la grande affiche d'une fiche, lue par les lecteurs d'écran ; à poser à côté d'elle. */
export function alternativeDAffiche(oeuvre) {
  return el('p', { classe: 'visuellement-cache', texte: descriptionDeLAffiche(oeuvre, sceneDe(oeuvre)) });
}

/** Sous cet écart, en points, deux étiquettes se marcheraient dessus : la règle n'en écrit qu'une, « de 90 à 100 ». */
export const ECART_DES_ETIQUETTES = 15;

/**
 * La règle de 0 à 100 : un point par source, un trait à la moyenne, et la valeur de la plus sévère et de la plus généreuse. Un dessin :
 * tout ce qu'il montre est écrit à côté.
 * @param {readonly number[]} valeurs de la plus haute à la plus basse @param {number} moyenne
 */
export function echelle(valeurs, moyenne) {
  const place = (valeur) => classeDePart(valeur / 100);
  const [haute, basse] = [valeurs[0], valeurs[valeurs.length - 1]];
  const etiquette = (valeur, texte) => el('span', { classe: `echelle-etiquette ${place(valeur)}`, texte });
  return el('div', { classe: `echelle${valeurs.length === 1 ? ' echelle-seule' : ''}`, 'aria-hidden': 'true' }, [
    el('span', { classe: `echelle-piste ${place(moyenne)}` }, [
      el('span', { classe: 'echelle-moyenne' }),
      ...valeurs.map((valeur) => el('span', { classe: `echelle-point ${place(valeur)}` })),
      ...(haute === basse ? [etiquette(haute, String(haute))]
        : haute - basse < ECART_DES_ETIQUETTES ? [etiquette((haute + basse) / 2, `de ${basse} à ${haute}`)]
          : [etiquette(basse, String(basse)), etiquette(haute, String(haute))]),
    ]),
    el('span', { classe: 'echelle-bouts' }, [el('span', { texte: '0' }), el('span', { texte: '100' })]),
  ]);
}

/**
 * Relie une règle à ses lignes : passer sur une ligne grossit son point ; toucher la règle, n'importe où, éclaire la source la plus
 * proche. C'est la règle entière qui se touche : des points voisins seraient trop petits, et trop serrés, pour un doigt.
 */
export function relier(regle, lignes) {
  const points = [...regle.querySelectorAll('.echelle-point')];
  const viser = (rang) => [points, lignes].forEach((liste) => liste.forEach((x, i) => x.classList.toggle('est-vise', i === rang)));
  const auPlusPres = ({ clientX }) => {
    const ecarts = points.map((p) => {
      const { left, right } = p.getBoundingClientRect();
      return Math.abs((left + right) / 2 - clientX);
    });
    viser(ecarts.indexOf(Math.min(...ecarts)));
  };
  lignes.forEach((ligne, i) => {
    ligne.addEventListener('pointerenter', () => viser(i));
    ligne.addEventListener('pointerleave', () => viser(-1));
  });
  regle.addEventListener('click', auPlusPres);
  regle.addEventListener('pointermove', (geste) => {
    if (geste.pointerType === 'mouse') {
      auPlusPres(geste);
    }
  });
  regle.addEventListener('pointerleave', ({ pointerType }) => {
    if (pointerType === 'mouse') {
      viser(-1);
    }
  });
}

/** Une barre remplie à la hauteur de la part, masquée aux lecteurs d'écran. */
export function barre(part) {
  return el('span', { classe: 'barre', 'aria-hidden': 'true' },
    el('span', { classe: `barre-remplissage ${classeDePart(part)}` }));
}

/** La forme de `n` cartes, le temps que les vraies arrivent ; les lecteurs d'écran ont le compteur, qui dit la suite. */
export function squelettes(n) {
  return el('div', { classe: 'grille', 'aria-hidden': 'true' }, Array.from({ length: n }, () => el('div', { classe: 'squelette' },
    [el('span', { classe: 'squelette-affiche' }), el('span', { classe: 'squelette-ligne' }), el('span', { classe: 'squelette-ligne' })])));
}

/** Le titre d'une vue, qui peut recevoir le focus. */
export function titreDeVue(texte) {
  return el('h1', { classe: 'titre-vue', tabindex: '-1', texte });
}

/** Mène à un endroit de la page : il passe en haut de l'écran, et `titre` reçoit le focus. */
export function menerA(noeud, titre = noeud) {
  noeud.scrollIntoView({ block: 'start' });
  titre.focus({ preventScroll: true });
}

/**
 * Le temps d'une demande, un bouton dit qu'elle est en cours, et n'en fait pas partir une seconde. Il garde le focus : éteint par
 * `disabled`, il le perdrait. `statut` : où le dire aussi aux lecteurs d'écran, ou null.
 */
export async function occuper(bouton, enCours, action, statut = null) {
  if (bouton.getAttribute('aria-disabled') === 'true') {
    return undefined;
  }
  const mots = bouton.textContent;
  const montrer = (texte, dit) => {
    dire(bouton, texte);
    if (statut !== null) {
      dire(statut, dit);
    }
  };
  bouton.setAttribute('aria-disabled', 'true');
  montrer(enCours, enCours);
  try {
    return await action();
  } finally {
    bouton.removeAttribute('aria-disabled');
    montrer(mots, '');
  }
}

/** Un champ avec son étiquette, et son aide s'il y en a une. */
export function champ(libelle, controle, aide = null) {
  const id = controle.id || nouvelIdentifiant('champ');
  controle.id = id;
  return el('div', { classe: 'champ' }, [
    el('label', { for: id, texte: libelle }),
    controle,
    aide,
  ]);
}

/** Une liste déroulante, à partir de couples [valeur, texte]. */
export function menu(options, valeur) {
  const select = el('select', {}, options.map(([v, texte]) => el('option', { value: v, texte })));
  select.value = valeur;
  return select;
}

/** Dit, d'un bouton (aria-expanded), s'il montre ou non ce qu'il commande. */
export function direDeplie(bouton, oui) {
  bouton.setAttribute('aria-expanded', oui ? 'true' : 'false');
}

/** Un terme et sa valeur, dans une liste de définitions. */
export function chiffre(terme, valeur) {
  return el('div', { classe: 'chiffre' }, [el('dt', { texte: terme }), el('dd', { texte: valeur })]);
}

/**
 * Une rangée de cartes qui défile de côté : au doigt, à la molette, au clavier (chaque carte est un lien, la rangée suit le
 * focus) et par ses deux boutons, qui disent quelle liste ils font défiler. `aide` : un texte, ou des textes et des liens ;
 * `suite` : l'adresse où sont toutes les autres, quand la rangée n'en montre que le début, sinon null.
 */
export function rangeeDe(titre, id, cartes, aide = null, suite = null) {
  const idListe = `${id}-liste`;
  const liste = el('ul', { classe: 'rangee-liste', role: 'list', id: idListe }, cartes.map((carte) => el('li', {}, carte)));
  const bouton = (sens, signe, cote) => el('button', {
    type: 'button',
    classe: 'rangee-bouton',
    'aria-controls': idListe,
    'aria-label': `${titre} : faire défiler vers ${cote}`,
    texte: signe,
    ecouter: { click: () => liste.scrollBy({ left: sens * Math.max(240, (liste.clientWidth || 0) * 0.8) }) },
  });
  return el('section', { classe: 'rangee', 'aria-labelledby': id }, [
    el('div', { classe: 'rangee-tete' }, [
      el('h2', { id, texte: titre }),
      suite === null ? el('span', { classe: 'rangee-compte', texte: pluriel(cartes.length, 'titre', 'titres') })
        : el('a', { classe: 'rangee-suite', href: suite, 'aria-label': `${titre} : tout voir`, texte: 'Tout voir' }),
      el('div', { classe: 'rangee-boutons' }, [bouton(-1, '‹', 'la gauche'), bouton(1, '›', 'la droite')]),
    ]),
    aide === null ? null : el('p', { classe: 'aide' }, aide),
    liste,
  ]);
}

/** Rien à montrer : ce qui s'est passé, et de quoi en sortir. */
export function salleVideAvec(phrase, sorties) {
  return el('div', { classe: 'salle-vide' }, [
    el('p', { classe: 'salle-vide-titre', texte: 'Rien à montrer.' }),
    el('p', { classe: 'aide', texte: phrase }),
    el('div', { classe: 'salle-vide-sorties' }, sorties),
  ]);
}

/** L'année tapée dans un filtre, ou '' : une année invalide, ou pas encore finie, ne filtre pas. */
export function lireAnnee(entree) {
  const texte = entree.value.trim();
  return estUneAnnee(texte) ? texte : '';
}

/** Marque un champ d'année invalide, une fois qu'on l'a quitté : pas pendant qu'on le tape. */
export function marquerAnnee(entree) {
  if (entree.value.trim() === '' || estUneAnnee(entree.value.trim())) {
    entree.removeAttribute('aria-invalid');
  } else {
    entree.setAttribute('aria-invalid', 'true');
  }
}

/** Un champ numérique pour une année, avec les bornes admises. */
export function champDAnnee(id, repere, valeur) {
  const entree = el('input', { type: 'number', id, inputmode: 'numeric', min: String(ANNEE_MIN), max: String(ANNEE_MAX),
    step: '1', placeholder: String(repere) });
  entree.value = valeur;
  return entree;
}
