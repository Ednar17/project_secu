// Savoir qu'une animation est finie, même quand le navigateur ne le dira jamais.
//
// L'image : un gâteau au four. On règle la minuterie, puis on regarde par la vitre. S'il gonfle encore, on attend un peu ; s'il ne
// bouge plus, on le sort. On n'attend pas que le four prévienne : si le courant est coupé (page cachée, panneau replié), il ne dira rien.

/**
 * Fait `action` une fois, quand l'animation est finie, ou quand elle n'avance plus. Une animation ralentie a tout son temps.
 * @param {Animation} animation @param {number} duree celle qu'on lui a donnée, en millisecondes
 * @param {() => void} action
 * @returns {() => void} pour renoncer
 */
export function quandFinie(animation, duree, action) {
  let vue = 0;
  const regarder = () => {
    const temps = Number(animation.currentTime);
    if (animation.playState === 'running' && temps > vue) {
      vue = temps;
      // Deux images d'un écran ordinaire : moins, et elle aurait l'air arrêtée entre deux images.
      minuterie = setTimeout(regarder, 34);
    } else {
      action();
    }
  };
  let minuterie = setTimeout(regarder, duree);
  return () => clearTimeout(minuterie);
}
