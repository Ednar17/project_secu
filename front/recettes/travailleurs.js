// Des calculs hors du fil de la page (Web Workers), sous une politique « Trusted Types ».
//
// Créer un travailleur, c'est charger un script : sous « trusted-types 'none' », le navigateur refuse. Le site qui en a besoin
// nomme une politique, et une seule, dans son en-tête :
//
//   worker-src 'self'; require-trusted-types-for 'script'; trusted-types travailleurs
//
// L'image : un tampon au secrétariat. Le nom du tampon est affiché à l'entrée ; il n'y en a qu'un exemplaire, rangé dans cette
// fonction ; et il ne se pose que sur les adresses de la liste. Le reste du site peut demander un travailleur, jamais le tampon.
//
// Cette recette n'est pas dans la page des recettes, qui tourne sous « trusted-types 'none' ».

import { ecouter, nettoyage } from '../noyau/noyau.js';

/**
 * Réserve le tampon à ces adresses, à appeler une fois pour tout le site (le navigateur refuse une deuxième politique du même
 * nom). Rend `ouvrir(adresse, recevoir, rater)`, qui démarre un travailleur et l'arrête avec la portée.
 * @param {ReadonlyArray<string | URL>} adresses
 */
export function travailleurs(adresses) {
  const permises = new Set(adresses.map(String));
  const regles = {
    /** @param {string} adresse */
    createScriptURL(adresse) {
      if (!permises.has(adresse)) {
        throw new TypeError('Ce travailleur n’est pas dans la liste du site.');
      }
      return adresse;
    },
  };
  // Un navigateur sans Trusted Types prend l'adresse telle quelle, mais la liste, elle, compte toujours.
  const politique = /** @type {any} */ (globalThis).trustedTypes?.createPolicy('travailleurs', regles) ?? regles;

  /**
   * @param {string | URL} adresse
   * @param {(donnees: any) => void} recevoir
   * @param {(evenement: Event) => void} [rater]
   * @returns {Worker}
   */
  return function ouvrir(adresse, recevoir, rater = () => {}) {
    const travailleur = new Worker(politique.createScriptURL(String(adresse)), { type: 'module' });
    nettoyage(() => travailleur.terminate());
    ecouter(travailleur, { message: (evenement) => recevoir(evenement.data), error: rater, messageerror: rater });
    return travailleur;
  };
}
