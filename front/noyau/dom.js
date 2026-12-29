// el() : la seule façon de créer un élément. lier() : la même chose pour un élément déjà écrit dans la page.
//
// L'image : un formulaire imprimé, avec des cases à remplir. Le formulaire est posé une fois ; chaque case (un « trou »)
// n'accepte que ce qui est prévu pour elle, et quand sa valeur change, on réécrit la case, pas le formulaire.
//
//   el('p', { classe: 'aide', texte: 'Bonjour' })              un trou fixe : rempli une fois ;
//   el('p', { texte: () => `Bonjour ${nom.lire()}` })          un trou lié : rempli de nouveau quand `nom` change ;
//   el('a', { href: adresse }, ['Voir ', nombre, ' films'])    un signal ou un dérivé se donne tel quel ;
//   lier(document.getElementById('jour'), { texte: jour })     les mêmes trous, dans un élément de index.html.
//
// Il n'existe pas de trou « HTML » : un texte devient toujours un nœud texte, une adresse passe toujours par regles.js,
// un écouteur est toujours une fonction. C'est ce qui permet de tourner sous « trusted-types 'none' ».

import { ELEMENTS, NOMMES, REGLES, TEXTE, creerControle } from './regles.js';
import { effet, isoler, nettoyage } from './signaux.js';

/**
 * Un trou : une valeur fixe, un signal ou un dérivé, ou une fonction qui lit des signaux et rend la valeur.
 * @template T
 * @typedef {T | import('./signaux.js').Lecture<T> | (() => T)} Trou
 */
/** @typedef {string | number | boolean | null | undefined} Ecrit Ce qui s'écrit ; rien et les booléens ne donnent rien. */
/** @typedef {Node | Trou<Ecrit> | Enfants} Enfant */
/** @typedef {{ readonly length: number, readonly [rang: number]: Enfant }} Enfants Un tableau, à la profondeur qu'on veut. */
/**
 * Ce qu'un élément écoute ; `evenement.currentTarget` est l'élément lui-même, avec son vrai type.
 * @template {Element} E
 * @typedef {{ [T in keyof HTMLElementEventMap]?: (evenement: HTMLElementEventMap[T] & { currentTarget: E }) => unknown }} Ecouteurs
 */
/**
 * Les propriétés d'un élément : les cinq du noyau, et des attributs (`href`, `aria-label`, `data-nom`…).
 * @template {Element} [E=HTMLElement]
 * @typedef {{ texte?: Trou<Ecrit>, classe?: Trou<Ecrit>, valeur?: Trou<Ecrit>, coche?: Trou<unknown>, ecouter?: Ecouteurs<E>,
 *   [attribut: string]: unknown }} Proprietes
 */
/** @typedef {Exclude<keyof HTMLElementTagNameMap, 'base' | 'embed' | 'iframe' | 'link' | 'meta' | 'object' | 'script' | 'style'>} Nom */

const estLie = (trou) => typeof trou === 'function' || typeof trou?.lire === 'function';

/** Ce que contient un trou : ce que rend la fonction, ce que porte le signal, ou la valeur fixe elle-même. */
export function lire(trou) {
  const valeur = typeof trou === 'function' ? trou() : estLie(trou) ? trou.lire() : trou;
  if (estLie(valeur)) {
    throw new TypeError('Un signal ou une fonction à la place d’une valeur : il manque sans doute « .lire() ».');
  }
  return valeur;
}

/** Remplit un trou : une fois s'il est fixe, à chaque changement s'il est lié. `poser` fait le geste. */
function remplir(trou, poser, noeud, nom, regle) {
  if (estLie(trou)) {
    effet(() => poser(noeud, nom, lire(trou), regle));
  } else {
    poser(noeud, nom, trou, regle);
  }
}

function enTexte(valeur) {
  if (valeur instanceof Node) {
    throw new TypeError('Un nœud à la place d’un texte : pour faire apparaître un élément, utilisez si() ou liste().');
  }
  return valeur === null || valeur === undefined || typeof valeur === 'boolean' ? '' : String(valeur);
}

/**
 * Change une propriété d'un nœud, sauf si elle a déjà cette valeur : réécrire la même chose ferait sauter le curseur de la
 * personne qui tape, et répéter un lecteur d'écran.
 */
function changer(noeud, nom, valeur) {
  if (noeud[nom] !== valeur) {
    noeud[nom] = valeur;
  }
}

const telQuel = (texte) => texte;
const poserLeTexte = (noeud, nom, valeur, typographie) => changer(noeud, nom, typographie(enTexte(valeur)));
const poserLaCase = (noeud, nom, valeur) => changer(noeud, nom, Boolean(valeur));

function refuserUnNomPris(noeud, nom, valeur) {
  if ((nom === 'id' || nom === 'name') && NOMMES.has(noeud.localName)
    && (valeur in HTMLFormElement.prototype || valeur in Document.prototype)) {
    throw new RangeError(`Valeur refusée pour l’attribut ${nom} : la page ou les formulaires ont déjà une propriété de ce nom.`);
  }
}

/** Vrai : présent ; faux ou absent : retiré. Sauf aria-*, où « true » et « false » s'écrivent en toutes lettres. */
function poserAttribut(noeud, nom, valeur, juger) {
  const enLettres = nom.startsWith('aria-');
  if (valeur === null || valeur === undefined || (valeur === false && !enLettres)) {
    noeud.removeAttribute(nom);
    return;
  }
  const texte = juger(noeud, nom, valeur === true && !enLettres ? '' : String(valeur));
  if (texte !== null && noeud.getAttribute(nom) !== texte) {
    noeud.setAttribute(nom, texte);
  }
}

/** Ajoute des enfants : nœuds, textes, trous liés, ou tableaux de tout cela. Interne au noyau. */
export function poserLesEnfants(noeud, enfant, typographie = telQuel) {
  if (Array.isArray(enfant)) {
    for (const e of enfant) {
      poserLesEnfants(noeud, e, typographie);
    }
  } else if (enfant instanceof Node) {
    noeud.append(enfant);
  } else if (estLie(enfant)) {
    const texte = document.createTextNode('');
    noeud.append(texte);
    remplir(enfant, poserLeTexte, texte, 'data', typographie);
  } else {
    const texte = enTexte(enfant);
    if (texte !== '') {
      noeud.append(typographie(texte));
    }
  }
}

function attacher(cible, ecouteurs, options) {
  if (ecouteurs === null || typeof ecouteurs !== 'object') {
    throw new TypeError('« ecouter » attend un objet qui dit quoi écouter : { click: fonction }.');
  }
  for (const [type, fonction] of Object.entries(ecouteurs)) {
    if (/^on(?!line$)/.test(type)) {
      throw new TypeError(`Dans « ecouter », on écrit ${type.slice(2)}, sans « on ».`);
    }
    if (typeof fonction !== 'function') {
      throw new TypeError(`L’écouteur de ${type} doit être une fonction.`);
    }
    // Isolé : un effet qui donne le focus réveille l'écouteur de « focus » au milieu de son propre travail, et ne doit pas
    // se retrouver abonné à ce que cet écouteur lit.
    cible.addEventListener(type, (evenement) => isoler(() => fonction.call(cible, evenement)), options);
  }
}

/**
 * Écoute ce que el() ne crée pas : la fenêtre, le document, une préférence (matchMedia). Un élément créé emporte ses
 * écouteurs avec lui ; ceux-ci, qui restent, sont détachés quand la portée est libérée.
 * @param {EventTarget | null} cible
 * @param {Record<string, (evenement: any) => unknown>} ecouteurs
 */
export function ecouter(cible, ecouteurs) {
  if (typeof cible?.addEventListener !== 'function') {
    throw new TypeError('ecouter() attend ce qui prévient : la fenêtre, le document, un élément de la page.');
  }
  const fin = new AbortController();
  nettoyage(() => fin.abort());
  attacher(cible, ecouteurs, { signal: fin.signal });
}

/**
 * Rend l'élément, ou une erreur qui dit ce qu'on a reçu à la place. Interne au noyau.
 * @template {Element} E
 * @param {E | null} noeud
 * @param {string} qui
 * @returns {E}
 */
export function exigerUnElement(noeud, qui) {
  if (!(noeud instanceof Element)) {
    throw new TypeError(noeud === null || noeud === undefined ? `${qui} : cet élément n’existe pas dans la page.`
      : `${qui} attend un élément de la page.`);
  }
  return noeud;
}

/** Au-delà, un site n'apprendrait plus rien de sa console. */
const NOMS_SIGNALES = 20;

/**
 * Ce qu'on fait d'une valeur refusée quand le site ne dit rien : l'attribut est omis, et la console l'apprend une fois par
 * nom d'attribut. Cent mille lignes abîmées ne font pas cent mille messages. La valeur, qui vient d'une donnée, n'y est pas.
 * @returns {(nom: string, valeur: string, noeud: Element, erreur: unknown) => unknown}
 */
function signalerLesRefus() {
  const dits = new Set();
  return (nom, valeur, noeud) => {
    if (!dits.has(nom) && dits.size < NOMS_SIGNALES) {
      dits.add(nom);
      console.warn(`Valeur refusée pour l’attribut ${nom} (élément ${noeud.localName}) : il est omis, le reste s’affiche. Dit une seule fois.`);
    }
  };
}

/**
 * L'autre choix, à donner comme `siRefuse` : tout s'arrête, comme pour une faute de code. Pour un site qui a déjà vérifié ses
 * données : là, une valeur refusée ne devrait pas exister, et on veut la voir.
 * @param {string} _nom @param {string} _valeur @param {Element} _noeud @param {unknown} erreur
 * @returns {never}
 */
export function arreter(_nom, _valeur, _noeud, erreur) {
  throw erreur;
}

/**
 * Fabrique de quoi remplir un élément : ses propriétés, puis ses enfants, puis ce qui dépend des enfants (un menu ne peut
 * choisir une option que si elle est déjà là). Interne au noyau.
 */
export function creerGarnir(controler, typographie, siRefuse = signalerLesRefus()) {
  /**
   * Rend ce qu'il faut écrire dans l'attribut. Une valeur refusée retire d'abord l'ancienne : mieux vaut un lien mort qu'un
   * lien qui mène encore au même endroit. Le reste de la vue s'affiche. Si le recours rend un remplacement, il passe le même
   * contrôle, une seule fois.
   */
  function juger(noeud, nom, texte, recours = siRefuse) {
    try {
      controler(nom, texte);
      refuserUnNomPris(noeud, nom, texte);
      return texte;
    } catch (erreur) {
      noeud.removeAttribute(nom);
      const remplacement = recours(nom, texte, noeud, erreur);
      return typeof remplacement === 'string' ? juger(noeud, nom, remplacement, () => null) : null;
    }
  }

  return function garnir(noeud, proprietes, enfants, brancher = attacher) {
    if (proprietes === null || typeof proprietes !== 'object' || Array.isArray(proprietes) || proprietes instanceof Node
      || estLie(proprietes)) {
      throw new TypeError('Le deuxième argument est l’objet des propriétés ({} s’il n’y en a pas) ; les enfants viennent en troisième.');
    }
    for (const cle of Object.keys(proprietes)) {
      const trou = proprietes[cle];
      if (cle === 'texte') {
        poserLesEnfants(noeud, trou, typographie);
      } else if (cle === 'ecouter') {
        brancher(noeud, trou);
      } else if (cle !== 'valeur' && cle !== 'coche') {
        const nom = cle === 'classe' ? 'class' : cle;
        // Le nom d'abord, avant de lire le trou : « onclick: () => supprimer() » serait appelé pendant le dessin.
        controler(nom);
        remplir(trou, poserAttribut, noeud, nom, juger);
      }
    }
    poserLesEnfants(noeud, enfants, typographie);
    if (Object.hasOwn(proprietes, 'valeur')) {
      if (!('value' in noeud)) {
        throw new TypeError(`Un élément ${noeud.localName} n’a pas de valeur.`);
      }
      remplir(proprietes.valeur, poserLeTexte, noeud, 'value', telQuel);
    }
    if (Object.hasOwn(proprietes, 'coche')) {
      if (!('checked' in noeud)) {
        throw new TypeError(`Un élément ${noeud.localName} n’a pas de case à cocher.`);
      }
      remplir(proprietes.coche, poserLaCase, noeud, 'checked');
    }
    return noeud;
  };
}

/**
 * Fabrique el() et lier() pour un site :
 *
 *   regles       sa table d'attributs : celle du noyau, étendue ({ ...REGLES, href: … }), ou une plus stricte ; `classe`
 *                y suit la règle « class », ou accepte tout texte lisible si la table n'en dit rien ;
 *   typographie  une fonction qui passe sur chaque texte affiché (des espaces insécables, par exemple) ;
 *   siRefuse     que faire d'une valeur refusée. Sans elle, l'attribut est omis, la console le dit une fois, et le reste de la
 *                vue s'affiche. Avec elle, l'attribut est omis, ou reçoit le texte qu'elle rend, contrôlé à son tour. Pour
 *                que tout s'arrête, donner `arreter`. Un nom refusé, lui, vient du code : il lève toujours.
 * @param {Readonly<Record<string, import('./regles.js').Regle>>} [regles]
 * @param {(texte: string) => string} [typographie]
 * @param {(nom: string, valeur: string, noeud: Element, erreur: unknown) => unknown} [siRefuse]
 */
export function creerGabarits(regles = REGLES, typographie = telQuel, siRefuse = undefined) {
  const garnir = creerGarnir(creerControle({ class: TEXTE, ...regles }), typographie, siRefuse);

  return {
    /**
     * Crée un élément : `texte`, `classe`, `ecouter` ({ click: fonction }), `valeur` d'un champ, `coche` d'une case, et des
     * attributs, contrôlés par la table. Les enfants sont des nœuds, des textes, des trous liés, ou des tableaux de tout
     * cela.
     * @template {Nom} N
     * @param {N} nom
     * @param {Proprietes<HTMLElementTagNameMap[N]>} [proprietes]
     * @param {Enfant} [enfants]
     * @returns {HTMLElementTagNameMap[N]}
     */
    el(nom, proprietes = {}, enfants = []) {
      if (!ELEMENTS.has(nom)) {
        throw new TypeError(`Élément non permis : ${nom}.`);
      }
      return garnir(document.createElement(nom), proprietes, enfants);
    },

    /**
     * Donne vie à un élément déjà dans la page, avec les propriétés et les contrôles de el(). Un `texte` ou des enfants
     * remplacent son contenu ; ce qu'on ne nomme pas reste comme il est. Quand la portée est libérée, il se tait.
     * @template {Element} E
     * @param {E | null} noeud
     * @param {Proprietes<E>} [proprietes]
     * @param {Enfant} [enfants]
     * @returns {E}
     */
    lier(noeud, proprietes = {}, enfants = undefined) {
      const element = exigerUnElement(noeud, 'lier()');
      const { localName } = element;
      if (!ELEMENTS.has(localName) && localName !== 'html' && localName !== 'body') {
        throw new TypeError(`Élément non permis : ${localName}.`);
      }
      if (enfants !== undefined || Object.hasOwn(proprietes, 'texte')) {
        element.replaceChildren();
      }
      return garnir(element, proprietes, enfants, ecouter);
    },
  };
}

export const { el, lier } = creerGabarits();
