// Le mouvement du site, à un seul endroit : ce qui a le droit d'arriver en bougeant, et de quoi l'arrêter.
//
// Trois règles, essayées par tests/mouvement.test.js :
//   - un seul grand geste par écran : les points d'une règle qui quittent la moyenne et vont à leur place ;
//   - la feuille dessine d'abord l'état final. Un mouvement n'est qu'une classe, posée la première fois qu'on voit la page : sans elle,
//     ou mouvement coupé, tout est déjà à sa place et rien ne manque ;
//   - un appui, sur l'écran ou au clavier, finit ce qui bouge : on n'attend jamais une animation.
// Les images clés sont dans styles.css, avec les durées du noyau, sauf la cascade, qui est la sienne (mouvements/passages.css) ;
// d'une page à l'autre, c'est transitions/passer.js.

/** Ce qui se joue à la première vue, et la classe qui le demande à la feuille. */
export const ARRIVEES = Object.freeze([
  { quoi: '.echelle', classe: 'se-place' },
  { quoi: '.grille', classe: 'en-cascade' },
]);

/** Les boucles des affiches (affiches.css) n'arrivent nulle part : on ne les attend pas, et on ne peut pas les finir. */
const estUneBoucle = (animation) => animation.animationName?.startsWith('motif-') === true;

/** Demande leur arrivée à ce que contient `racine` ; à appeler quand elle vient d'être posée, et pas quand on y revient. */
export function mettreEnMouvement(racine) {
  for (const { quoi, classe } of ARRIVEES) {
    for (const element of racine.querySelectorAll(quoi)) {
      element.classList.add(classe);
      // Tout est arrivé : la classe s'en va, pour qu'une carte remise dans la grille par un filtre n'arrive pas une seconde fois.
      element.addEventListener('animationend', () => {
        if (!element.getAnimations({ subtree: true }).some((a) => a.animationName !== undefined && !estUneBoucle(a) && a.playState === 'running')) {
          element.classList.remove(classe);
        }
      });
    }
  }
}

/** Finit d'un coup les arrivées en cours dans `zone` ; ce qui suit le défilement n'a pas d'horaire, et reste. */
export function finir(zone) {
  for (const animation of zone.getAnimations?.({ subtree: true }) ?? []) {
    if (animation.animationName !== undefined && !estUneBoucle(animation) && animation.timeline === document.timeline) {
      animation.finish();
    }
  }
}

/** Un appui n'importe où dans `zone` finit ce qui y bouge. */
export function finirAuPremierAppui(zone) {
  for (const geste of ['pointerdown', 'keydown']) {
    zone.addEventListener(geste, () => finir(zone));
  }
}
