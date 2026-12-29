// Le guichet des recherches : ce qui empêche un seul client, ou beaucoup à la fois, d'occuper le serveur. Une recherche se fait
// seule ; les suivantes attendent dans une file courte, pas longtemps, et au-delà on les prie de revenir (429, avec Retry-After).
// Chaque client a un débit : une réserve qui se remplit avec le temps, une pour tout ce qu'il demande, une bien plus petite pour les
// recherches, si bien que des recherches en trop n'empêchent pas de lire une fiche, et une pour les fichiers de la page. Sur 127.0.0.1, tous les programmes de l'ordinateur sont le même client.

/** Un refus à dire au client : son code HTTP, et dans combien de secondes revenir. */
export class Refus extends Error {
  constructor(statut, attendre) {
    super(`Le guichet refuse (${statut}).`);
    this.statut = statut;
    this.attendre = Math.max(1, Math.ceil(attendre));
  }
}

export const REGLAGES = Object.freeze({
  /** Combien de recherches attendent leur tour, au plus, et combien de temps (en millisecondes). */
  file: 8,
  attenteMax: 2000,
  /** Combien de temps une recherche peut durer avant qu'on y renonce : elle en demande cent fois moins. */
  dureeMax: 5000,
  /** De quoi tourner trente pages d'un coup, puis dix par seconde. */
  debits: Object.freeze({ recherche: Object.freeze({ reserve: 30, parSeconde: 10 }), lecture: Object.freeze({ reserve: 120, parSeconde: 60 }),
    // Les fichiers de la page : de quoi la recharger dix fois de suite.
    fichier: Object.freeze({ reserve: 400, parSeconde: 60 }) }),
  /** Les réserves retenues, au plus : trois par client. */
  clientsMax: 384,
});

/** Applique le débit de chaque client et la file des recherches. */
export class Guichet {
  #reglages;
  #horloge;
  #reserves = new Map();
  #file = [];
  #occupe = false;

  constructor({ horloge = () => performance.now(), ...reglages } = {}) {
    this.#reglages = { ...REGLAGES, ...reglages };
    this.#horloge = horloge;
  }

  get clients() {
    return this.#reserves.size;
  }

  /** Compte une demande d'un client, 'recherche', 'lecture' ou 'fichier' ; lance un Refus s'il en fait trop. */
  compter(client, sorte) {
    const { reserve, parSeconde } = this.#reglages.debits[sorte];
    const cle = `${sorte} ${client}`;
    const maintenant = this.#horloge();
    const { reste, quand } = this.#reserves.get(cle) ?? { reste: reserve, quand: maintenant };
    const disponible = Math.min(reserve, reste + ((maintenant - quand) * parSeconde) / 1000);
    // Le dernier vu passe en dernier : c'est le plus ancien qu'on oublie, et sa réserve s'est remplie depuis.
    this.#reserves.delete(cle);
    this.#reserves.set(cle, { reste: disponible < 1 ? disponible : disponible - 1, quand: maintenant });
    if (this.#reserves.size > this.#reglages.clientsMax) {
      this.#reserves.delete(this.#reserves.keys().next().value);
    }
    if (disponible < 1) {
      throw new Refus(429, (1 - disponible) / parSeconde);
    }
  }

  /**
   * Fait un travail quand vient son tour, et rend ce qu'il rend ; null, sans le faire, si le client n'est plus là (`encoreLa`).
   * Lance un Refus quand la file est pleine, l'attente trop longue (429) ou le travail trop long (503).
   */
  async passer(travail, encoreLa = () => true) {
    if (this.#occupe) {
      await this.#attendre();
    }
    this.#occupe = true;
    let minuteur;
    try {
      return encoreLa() ? await Promise.race([travail(), new Promise((_, rejeter) => {
        minuteur = setTimeout(() => rejeter(new Refus(503, 1)), this.#reglages.dureeMax);
      })]) : null;
    } finally {
      clearTimeout(minuteur);
      this.#occupe = false;
      this.#file.shift()?.();
    }
  }

  #attendre() {
    const { file, attenteMax } = this.#reglages;
    if (this.#file.length >= file) {
      throw new Refus(429, 1);
    }
    return new Promise((entrer, rejeter) => {
      const minuteur = setTimeout(() => {
        this.#file.splice(this.#file.indexOf(monTour), 1);
        rejeter(new Refus(429, 1));
      }, attenteMax);
      const monTour = () => {
        clearTimeout(minuteur);
        // Le guichet reste occupé jusqu'à ce que celui qui attendait y soit : personne ne passe devant lui.
        this.#occupe = true;
        entrer();
      };
      this.#file.push(monTour);
    });
  }
}
