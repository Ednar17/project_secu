// Le bouton « clair ou sombre » d'une page. Sombre d'abord ; le choix de la personne est gardé pour sa prochaine visite.
//
// Dans l'en-tête : <html data-theme="sombre">, puis mouvements/ouverture.js avec le même `cle` (data-cle), qui remet le choix avant la première
// image. Dans la feuille : `:root { color-scheme: dark; }` et `:root[data-theme='clair'] { color-scheme: light; }`, puis des couleurs en
// light-dark(). Une page dont les couleurs se fondent prend plutôt changerDeTheme(), dans mouvements/theme.js.

import { lier, signal } from '../noyau/noyau.js';

/**
 * @param {Element} bouton
 * @param {string} cle le début du nom sous lequel le choix est rangé
 * @returns {import('../noyau/noyau.js').Lecture<boolean>} vrai en clair ; une toile le lit pour se repeindre
 */
export function choisirLeTheme(bouton, cle) {
  const racine = document.documentElement;
  const clair = signal(racine.getAttribute('data-theme') === 'clair');
  lier(bouton, { texte: () => (clair.lire() ? 'Passer en sombre' : 'Passer en clair'), ecouter: { click: () => {
    const theme = clair.regarder() ? 'sombre' : 'clair';
    // La page d'abord : qui lit le signal relit aussitôt les couleurs.
    racine.setAttribute('data-theme', theme);
    clair.ecrire(theme === 'clair');
    try {
      localStorage.setItem(`${cle}theme`, theme);
    } catch {
      // Pas de mémoire dans ce navigateur : le choix vaut pour cette visite.
    }
  } } });
  return clair;
}
