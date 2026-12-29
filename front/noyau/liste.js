// liste() : une liste dont les lignes ont une clé, et si() : ce qui apparaît ou disparaît.
//
// L'image : ranger des livres. Pour passer d'un ordre à un autre, on ne rachète pas les livres, et on ne vide pas
// l'étagère : on repère la plus longue suite de livres déjà dans le bon ordre, on n'y touche pas, et on glisse les autres
// à leur place. C'est le plus petit nombre de gestes possible.

import { lire } from './dom.js';
import { effet, portee, relancer, retenirLaPortee, signal } from './signaux.js';

/**
 * Les rangs d'une plus longue suite croissante de `positions` (les négatives ne comptent pas) : ce qui peut rester en
 * place. On avance en gardant, pour chaque longueur, la suite qui finit le plus bas ; une recherche par moitiés suffit.
 */
function quiPeutRester(positions) {
  const fins = [];
  const precedents = [];
  positions.forEach((position, rang) => {
    if (position >= 0) {
      let bas = 0;
      let haut = fins.length;
      while (bas < haut) {
        const milieu = (bas + haut) >> 1;
        if (positions[fins[milieu]] < position) {
          bas = milieu + 1;
        } else {
          haut = milieu;
        }
      }
      precedents[rang] = fins[bas - 1];
      fins[bas] = rang;
    }
  });
  const restent = new Set();
  for (let rang = fins[fins.length - 1]; rang !== undefined; rang = precedents[rang]) {
    restent.add(rang);
  }
  return restent;
}

/** Libère toutes ces lignes, même si l'un de leurs nettoyages échoue. */
function liberer(lignes) {
  const erreurs = [];
  for (const ligne of lignes) {
    try {
      ligne.liberer();
    } catch (erreur) {
      erreurs.push(erreur);
    }
  }
  relancer(erreurs);
}

/**
 * Une liste à donner comme enfant à el(). `source` est un signal, un dérivé, une fonction ou un tableau. `cle(element)`
 * dit qui est qui d'une fois sur l'autre (par défaut l'élément lui-même) ; `rendre(element, rang)` reçoit deux signaux
 * à lire et rend un élément. `reserve` : combien de lignes parties on garde sous la main, pour les retrouver telles
 * quelles si elles reviennent.
 * @template T
 * @param {import('./dom.js').Trou<Iterable<T>>} source
 * @param {{ cle?: (element: T) => unknown, reserve?: number,
 *   rendre: (element: import('./signaux.js').Lecture<T>, rang: import('./signaux.js').Lecture<number>) => Element }} options
 * @returns {Node}
 */
export function liste(source, options) {
  const { cle = (element) => element, rendre, reserve = 0 } = options ?? {};
  if (typeof rendre !== 'function') {
    throw new TypeError('liste() a besoin de « rendre » : la fonction qui fabrique la ligne d’un élément.');
  }
  // Le repère marque la fin de la liste dans son parent : elle peut donc avoir des voisins.
  const repereDeFin = document.createComment('liste');
  const morceau = document.createDocumentFragment();
  morceau.append(repereDeFin);
  // Les lignes appartiennent à la liste, pas à un passage de son effet : sinon chaque passage les supprimerait toutes.
  const dansLaPorteeDeLaListe = retenirLaPortee();
  let lignes = new Map();
  const gardees = new Map();

  function naitre(element, rangDeNaissance) {
    const contenu = signal(element);
    const place = signal(rangDeNaissance);
    const ligne = { contenu, place, rang: -1, ...portee(() => rendre(contenu, place)) };
    if (!(ligne.valeur instanceof Element)) {
      ligne.liberer();
      throw new TypeError('Une ligne de liste(), ou une partie de si(), est un élément, et un seul.');
    }
    return ligne;
  }

  /** Les lignes voulues, dans l'ordre. Si une clé est en double ou si une ligne échoue, rien n'a encore bougé. */
  function preparer(elements) {
    const voulues = new Map();
    const nees = [];
    try {
      for (const element of elements) {
        const k = cle(element);
        if (voulues.has(k)) {
          throw new Error('Deux éléments de la liste ont la même clé.');
        }
        let ligne = lignes.get(k) ?? gardees.get(k);
        if (ligne === undefined) {
          ligne = naitre(element, voulues.size);
          nees.push(ligne);
        }
        voulues.set(k, ligne);
      }
    } catch (erreur) {
      liberer(nees);
      throw erreur;
    }
    return voulues;
  }

  /** Met en réserve les lignes qui partent ; rend celles qui n'y tiennent pas, les plus anciennes d'abord. */
  function retirer(voulues) {
    for (const [k, ligne] of lignes) {
      if (!voulues.has(k)) {
        // Une autre liste a pu prendre ce nœud entre-temps : on ne retire que ce qui est encore chez nous.
        if (ligne.valeur.parentNode === repereDeFin.parentNode) {
          ligne.valeur.remove();
        }
        ligne.rang = -1;
        gardees.set(k, ligne);
      }
    }
    for (const k of voulues.keys()) {
      gardees.delete(k);
    }
    const enTrop = [];
    for (const [k, ligne] of gardees) {
      if (gardees.size > reserve) {
        gardees.delete(k);
        enTrop.push(ligne);
      }
    }
    return enTrop;
  }

  /** Place les lignes de la dernière à la première : la suivante est toujours déjà à sa place, et sert de repère. */
  function placer(rangees) {
    const parent = /** @type {ParentNode & Node} */ (repereDeFin.parentNode);
    const actif = /** @type {HTMLElement} */ (document.activeElement);
    const restent = quiPeutRester(rangees.map((ligne) => ligne.rang));
    let suivant = repereDeFin;
    for (let rang = rangees.length - 1; rang >= 0; rang -= 1) {
      const ligne = rangees[rang];
      if (!restent.has(rang)) {
        // moveBefore, là où il existe, déplace sans retirer, donc sans perdre le focus. Mais la mise en page qui suit peut
        // coûter bien plus cher (mesuré sur un catalogue de 43 cartes) : on le garde pour la ligne qui a le focus.
        const aLeFocus = ligne.rang >= 0 && ligne.valeur.contains(actif);
        parent[aLeFocus && 'moveBefore' in parent ? 'moveBefore' : 'insertBefore'](ligne.valeur, suivant);
      }
      ligne.rang = rang;
      suivant = ligne.valeur;
    }
    if (document.activeElement !== actif && parent.contains(actif)) {
      actif.focus({ preventScroll: true });
    }
  }

  effet(() => {
    const valeur = lire(source);
    if (typeof valeur?.[Symbol.iterator] !== 'function') {
      throw new TypeError('La source d’une liste rend un tableau.');
    }
    if (repereDeFin.parentNode === null) {
      throw new Error('La place de cette liste n’est plus dans la page : son parent a été vidé sans libérer sa portée.');
    }
    const elements = [...valeur];
    dansLaPorteeDeLaListe(() => {
      const voulues = preparer(elements);
      const enTrop = retirer(voulues);
      const rangees = [...voulues.values()];
      placer(rangees);
      lignes = voulues;
      rangees.forEach((ligne, rang) => {
        ligne.contenu.ecrire(elements[rang]);
        ligne.place.ecrire(rang);
      });
      liberer(enTrop);
    });
  });
  return morceau;
}

/**
 * L'un, l'autre, ou rien : `alors` quand la condition est vraie, `sinon` (facultatif) quand elle est fausse. C'est une
 * liste d'une ligne au plus, dont la clé est la réponse : elle n'est redessinée que si la réponse change. Avec
 * `{ reserve: 1 }`, la partie qui sort est gardée, et revient telle quelle.
 * @param {unknown} condition un trou : une fonction, un signal, ou une valeur fixe
 * @param {() => Element} alors
 * @param {(() => Element) | null} [sinon]
 * @param {{ reserve?: number }} [options]
 * @returns {Node}
 */
export function si(condition, alors, sinon, { reserve } = {}) {
  if (typeof alors !== 'function' || (sinon && typeof sinon !== 'function')) {
    throw new TypeError('si() attend des fonctions, « () => el(…) » : la partie qui ne sert pas n’est pas construite.');
  }
  return liste(() => {
    const reponse = Boolean(lire(condition));
    return reponse || sinon ? [reponse] : [];
  }, { reserve, rendre: (reponse) => /** @type {() => Element} */ (reponse.regarder() ? alors : sinon)() });
}
