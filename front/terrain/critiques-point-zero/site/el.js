// La seule fonction qui crée des éléments, sortie de app.js pour être partagée : un site de plus n'en écrit pas une de
// plus, et la règle de sécurité ne se relit qu'ici.

import { controlerAttribut } from './attributs.js';

/**
 * Crée un élément. `proprietes` : `texte` (posé par textContent), `classe`, `ecouter` ({ evenement: fonction }),
 * et tout autre nom devient un attribut, s'il est dans la liste blanche de attributs.js (sinon une erreur est
 * levée : jamais de gestionnaire `on…`, de `style` ni de source, et un `href` ne mène qu'à une route de la page ou
 * à une notice Wikidata). Les enfants sont des nœuds ou des textes (insérés en nœuds texte).
 */
export function el(nom, proprietes = {}, enfants = []) {
  const noeud = document.createElement(nom);
  for (const [cle, valeur] of Object.entries(proprietes)) {
    if (valeur === undefined || valeur === null || valeur === false) {
      continue;
    }
    if (cle === 'texte') {
      noeud.textContent = String(valeur);
    } else if (cle === 'classe') {
      noeud.className = valeur;
    } else if (cle === 'ecouter') {
      for (const [evenement, fonction] of Object.entries(valeur)) {
        noeud.addEventListener(evenement, fonction);
      }
    } else {
      const texte = valeur === true ? '' : String(valeur);
      controlerAttribut(cle, texte);
      noeud.setAttribute(cle, texte);
    }
  }
  for (const enfant of [].concat(enfants)) {
    if (enfant === undefined || enfant === null || enfant === false) {
      continue;
    }
    noeud.append(enfant instanceof Node ? enfant : document.createTextNode(String(enfant)));
  }
  return noeud;
}
