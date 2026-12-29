// Passer du sombre au clair sans éclair.
//
// L'image : un éclairage de scène. Si chaque projecteur change à son rythme, la scène clignote ; il faut un seul geste pour tous. Or
// les boutons, les cartes et les champs ont chacun leur petite transition de couleur. Le temps du geste, on la coupe (l'attribut
// data-bascule, lu par jetons.css), et toute la page change dans la même image.
//
// Pour un fondu d'ensemble, donner le `passer` du site (transitions/passer.js) : le navigateur photographie la page avant et après, et
// passe d'une photo à l'autre. Sans lui, ou s'il n'est pas permis, le changement est immédiat.
//
// L'autre éclair, celui de l'ouverture de la page, se règle avant la première image : un petit script ordinaire dans l'en-tête, qui
// relit le choix de la dernière visite (ouverture.js).

/** @typedef {'sombre' | 'clair' | 'auto'} Theme « auto » suit le système */
const THEMES = ['sombre', 'clair', 'auto'];

/**
 * @param {Theme} theme
 * @param {{ cible?: Element, passer?: (changer: () => unknown) => Promise<void> }} [reglages] `cible` : la page entière, ou un morceau
 * @returns {Promise<void>} tenue quand le thème a changé
 */
export function changerDeTheme(theme, { cible = document.documentElement, passer } = {}) {
  if (!THEMES.includes(theme)) {
    throw new RangeError('Un thème est « sombre », « clair » ou « auto ».');
  }
  const rendre = () => cible.removeAttribute('data-bascule');
  const changer = () => {
    // Sur la cible, pas sur la page : cette durée descend dans tout ce qu'elle contient, et le navigateur en refait tout le style.
    cible.setAttribute('data-bascule', '');
    let bientot = false;
    try {
      cible.setAttribute('data-theme', theme);
      // Demander une mesure oblige le navigateur à calculer les nouvelles couleurs maintenant, pendant que les transitions sont coupées.
      cible.getBoundingClientRect?.();
      bientot = document.visibilityState === 'visible' && typeof requestAnimationFrame === 'function';
    } finally {
      if (!bientot) {
        rendre();
      }
    }
    if (bientot) {
      // Rendre leur durée aux couleurs refait encore tout le style. On montre donc d'abord l'image : la réponse vient deux fois plus vite.
      requestAnimationFrame(() => setTimeout(rendre, 0));
    }
  };
  if (passer !== undefined) {
    return passer(changer);
  }
  changer();
  return Promise.resolve();
}
