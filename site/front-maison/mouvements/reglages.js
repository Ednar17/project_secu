// Le mouvement est-il voulu ? La même réponse que le robinet de jetons.css, pour ce que JavaScript anime.
//
// L'image : deux interrupteurs en série. Celui de l'entrée (le réglage du système) vaut pour toute la maison ; celui de la pièce
// (le bouton du site) passe devant, parce que la personne vient d'y toucher.

import { mouvementPermis } from '../transitions/passer.js';

/** Relu à chaque appel. À donner comme `permis` à creerPassage(), glisser() et aux autres. */
export function mouvementVoulu() {
  const choix = document.documentElement.getAttribute('data-mouvement');
  return choix === 'oui' || (choix !== 'non' && mouvementPermis());
}

/**
 * Garde un choix pour la prochaine visite ; ouverture.js le relit. À n'appeler que sur un geste de la personne : écrit à l'ouverture, il
 * figerait le réglage du système.
 * @param {string} cle le même début de nom que le `data-cle` d'ouverture.js
 * @param {'theme' | 'mouvement'} nom
 * @param {string} valeur
 */
export function garderLeReglage(cle, nom, valeur) {
  try {
    localStorage.setItem(cle + nom, valeur);
  } catch {
    // Pas de mémoire : le choix vaut pour cette visite.
  }
}
