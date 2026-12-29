// scene() : l'endroit de la page où une vue en remplace une autre.
//
// L'image : un théâtre. Le nouveau décor se monte en coulisses pendant que l'ancien joue encore. Quand il est prêt, l'ancien
// sort avec ses machinistes et le nouveau entre, d'un seul coup. Et si le public change d'avis en route, seul le dernier
// spectacle demandé monte sur scène.
//
// Deux fautes faciles deviennent impossibles à écrire : oublier de libérer la vue qui s'en va (elle resterait en mémoire),
// et laisser une demande dépassée, trop lente, s'afficher par-dessus la suivante.

import { exigerUnElement, poserLesEnfants } from './dom.js';
import { nettoyage, portee, retenirLaPortee } from './signaux.js';

/**
 * Prépare une scène dans un élément de la page. Rend `montrer(charger, dessiner, secours)` :
 *
 *   charger()          rend les données, ou une promesse ; l'ancienne vue reste en place et vivante en attendant ;
 *   dessiner(donnees)  rend la vue, d'un seul coup : un nœud, ou un tableau de nœuds et de textes ;
 *   secours(erreur)    (facultatif) rend la vue à montrer si l'un des deux échoue ; sans lui, l'erreur revient à l'appelant.
 *
 * `montrer` rend vrai si la vue est en place, faux si une demande plus récente est passée devant ; la même chose dans une
 * promesse si `charger` en a rendu une.
 * @param {Element | null} conteneur
 */
export function scene(conteneur) {
  const plateau = exigerUnElement(conteneur, 'scene()');
  const dansLaPorteeDeLaScene = retenirLaPortee();
  let demandes = 0;
  let libererLaVue = () => {};
  // La scène libérée, plus aucune demande n'est la dernière.
  nettoyage(() => {
    demandes += 1;
  });

  /**
   * @template T
   * @param {() => T | Promise<T>} charger
   * @param {(donnees: T) => import('./dom.js').Enfant} dessiner
   * @param {(erreur: unknown) => import('./dom.js').Enfant} [secours]
   * @returns {boolean | Promise<boolean>}
   */
  return function montrer(charger, dessiner, secours) {
    demandes += 1;
    const demande = demandes;

    const jouer = (dessin, donnees) => {
      if (demande !== demandes) {
        return false;
      }
      const vue = dansLaPorteeDeLaScene(() => portee(() => {
        const decor = document.createDocumentFragment();
        poserLesEnfants(decor, dessin(donnees));
        return decor;
      }));
      if (demande !== demandes) {
        // Pendant qu'elle se dessinait, la vue en a demandé une autre.
        vue.liberer();
        return false;
      }
      const libererLAncienne = libererLaVue;
      libererLaVue = vue.liberer;
      try {
        libererLAncienne();
      } finally {
        plateau.replaceChildren(vue.valeur);
      }
      return true;
    };
    const rater = (erreur) => {
      if (demande === demandes && secours === undefined) {
        throw erreur;
      }
      return jouer(secours, erreur);
    };
    const reussir = (donnees) => {
      try {
        return jouer(dessiner, donnees);
      } catch (erreur) {
        return rater(erreur);
      }
    };

    /** @type {any} */
    let donnees;
    try {
      donnees = charger();
    } catch (erreur) {
      return rater(erreur);
    }
    return typeof donnees?.then === 'function' ? donnees.then(reussir, rater) : reussir(donnees);
  };
}
