// Les premières pages des listes, gardées toutes prêtes : servies sans passer par la voie unique du guichet, que des demandes en
// boucle peuvent tenir pleine. Ne sont gardées que les listes sans texte cherché, sans genre, sans pays et sans années, jusqu'à la
// page PAGES_GARDEES : la clé n'a que des valeurs prises dans des listes fermées, 264 demandes différentes en tout. Elles tiennent
// toutes à la fois, si bien que personne ne peut en fabriquer d'autres ni en chasser une. Le catalogue ne dit la même chose à tous :
// rien ici ne dépend de qui demande.

/** Jusqu'à quelle page une liste est gardée : celles qu'on ouvre d'abord, puis « page suivante » deux fois. */
export const PAGES_GARDEES = 3;
/** Listes gardées, au plus : les 264 demandes possibles aujourd'hui (un essai les compte), et un peu de marge pour un ordre de plus. */
export const MAX_LISTES = 300;
/** Leur poids, au plus : au 25/12/2026 les 264 pèsent 1,5 Mo ensemble sur le catalogue complet, la plus lourde 7,6 Ko. */
export const MAX_OCTETS_DE_LISTES = 4 * 1024 * 1024;

/** La clé d'une liste à garder, faite des seuls filtres lus et validés (api.js) ; null si elle n'est pas de celles qu'on garde. */
export function cleDeListe({ recherche, type, forme, genre, pays, de, a, notees, tri, page }) {
  if (recherche !== '' || genre !== '' || pays !== '' || de !== null || a !== null || page > PAGES_GARDEES) {
    return null;
  }
  return `${type}|${forme}|${tri}|${notees}|${page}`;
}

/** Les corps de réponse gardés, pour un catalogue : un autre catalogue les vide. Au-delà d'une borne, le moins demandé part. */
export class ListesGardees {
  #maxListes;
  #maxOctets;
  #catalogue = null;
  #corps = new Map(); // clé -> Buffer, le dernier demandé en dernier
  #octets = 0;

  constructor({ listes = MAX_LISTES, octets = MAX_OCTETS_DE_LISTES } = {}) {
    this.#maxListes = listes;
    this.#maxOctets = octets;
  }

  get nombre() {
    return this.#corps.size;
  }

  get octets() {
    return this.#octets;
  }

  lire(catalogue, cle) {
    if (catalogue !== this.#catalogue) {
      this.#catalogue = catalogue;
      this.#corps.clear();
      this.#octets = 0;
    }
    const corps = this.#corps.get(cle);
    if (corps !== undefined) {
      this.#corps.delete(cle);
      this.#corps.set(cle, corps);
    }
    return corps;
  }

  /** Garde le corps calculé sur ce catalogue ; rien si le catalogue a changé entre-temps, ou s'il est plus lourd que la borne. */
  garder(catalogue, cle, corps) {
    if (catalogue !== this.#catalogue || corps.length > this.#maxOctets) {
      return;
    }
    this.#octets += corps.length - (this.#corps.get(cle)?.length ?? 0);
    this.#corps.delete(cle);
    this.#corps.set(cle, corps);
    while (this.#corps.size > this.#maxListes || this.#octets > this.#maxOctets) {
      const [ancienne, parti] = this.#corps.entries().next().value;
      this.#corps.delete(ancienne);
      this.#octets -= parti.length;
    }
  }
}
