// Le budget : ce qu'on ne dépasse pas sans l'avoir décidé. MESURES.md, section 4, dit d'où vient chaque nombre.
//
// L'image : une valise pesée avant chaque départ. Le plafond n'est pas un but, c'est l'alarme : s'il faut le relever, on le fait ici, à la
// main, et l'on dit pourquoi dans MESURES.md.

export const BUDGET = Object.freeze({
  /** En octets, brotli 11, sans commentaires. */
  poids: Object.freeze({ noyau: 7200, svg: 760, exemple: 11550, recettes: 25000 }),
  /** Le petit exemple, au premier affichage. */
  reseau: Object.freeze({ requetes: 12, vagues: 1 }),
  /** Le tas de Node après cinquante mille mises à jour et mille vues, en Ko. */
  memoire: Object.freeze({ koOublies: 600 }),
  /** Gardé par outils/mesurer-budget.js, en millisecondes sauf les trois derniers. */
  navigateur: Object.freeze({
    premierRendu: 3000, contenuPrincipal: 3500, creerMilleLignes: 100, changerUneLigne: 4, changerMilleLignes: 50, inverserMilleLignes: 80,
    noeudsOublies: 30, ecouteursOublies: 0, koOublies: 200,
  }),
});
