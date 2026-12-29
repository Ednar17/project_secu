// Des ensembles d'œuvres, et ce qu'on en fait pour répondre à une recherche : réunir, croiser, retirer, en prendre une page. Une
// œuvre est son rang (indexation.js). Un petit ensemble est la liste de ses rangs, du plus petit au plus grand ; un grand est un
// tableau de bits, où une opération traite 32 œuvres d'un coup. `null` veut dire « toutes les œuvres ».
//
// Une opération coûte au plus deux fois `tailleMax`, soit un seizième du catalogue ; entre petites listes, leur longueur. Ce coût
// se compte (`Calcul.pas`), et des essais le tiennent sous sa borne. Aucune opération ne change les ensembles qu'on lui donne.

/** Le plus long qu'une liste puisse être : au-delà, le tableau de bits est plus court. */
export const tailleMax = (n) => Math.ceil(n / 32);

/** Aucune œuvre. */
export const VIDE = Object.freeze({ rangs: new Uint32Array(0), nombre: 0 });

/** Combien de bits à 1 dans un entier de 32 bits. */
function bitsDe(x) {
  const paires = x - ((x >>> 1) & 0x55555555);
  const quartets = (paires & 0x33333333) + ((paires >>> 2) & 0x33333333);
  return Math.imul((quartets + (quartets >>> 4)) & 0x0f0f0f0f, 0x01010101) >>> 24;
}

function poser(bits, rangs) {
  let nouveaux = 0;
  for (const rang of rangs) {
    const [mot, bit] = [rang >>> 5, 1 << (rang & 31)];
    if ((bits[mot] & bit) === 0) {
      bits[mot] |= bit;
      nouveaux += 1;
    }
  }
  return nouveaux;
}

/** Un ensemble en bits, parmi `n` œuvres. */
export function enBits(n, rangs) {
  const bits = new Uint32Array(tailleMax(n));
  return { bits, nombre: poser(bits, rangs) };
}

/** L'ensemble d'une liste déjà rangée, chaque rang une fois : en bits si elle est longue. */
export function deRangs(n, rangs) {
  return rangs.length > tailleMax(n) ? enBits(n, rangs) : { rangs, nombre: rangs.length };
}

const contient = ({ bits }, rang) => ((bits[rang >>> 5] >>> (rang & 31)) & 1) === 1;

/** Les opérations d'une demande, et ce qu'elles coûtent : `pas` compte les rangs lus et les mots de 32 bits combinés. */
export class Calcul {
  constructor(n) {
    this.n = n;
    this.max = tailleMax(n);
    this.pas = 0;
  }

  /** L'ensemble de rangs donnés dans n'importe quel ordre, avec des répétitions. */
  deListe(rangs) {
    const m = rangs.length;
    const tri = m * Math.ceil(Math.log2(m + 1));
    if (tri >= this.max) {
      this.pas += this.max + m;
      return enBits(this.n, rangs);
    }
    this.pas += m;
    if (rangs.every((rang, i) => i === 0 || rangs[i - 1] < rang)) {
      return { rangs, nombre: m };
    }
    this.pas += tri;
    const ranges = Uint32Array.from(rangs).sort();
    const uniques = ranges.filter((rang, i) => i === 0 || ranges[i - 1] !== rang);
    return { rangs: uniques, nombre: uniques.length };
  }

  /** Les rangs d'une liste qui sont, ou ne sont pas, dans un ensemble. */
  #garder({ rangs }, autre, dedans) {
    this.pas += rangs.length;
    let garde;
    if (autre.bits !== undefined) {
      garde = rangs.filter((rang) => contient(autre, rang) === dedans);
    } else {
      this.pas += autre.rangs.length;
      let j = 0;
      garde = rangs.filter((rang) => {
        while (j < autre.rangs.length && autre.rangs[j] < rang) {
          j += 1;
        }
        return (autre.rangs[j] === rang) === dedans;
      });
    }
    return { rangs: garde, nombre: garde.length };
  }

  #motAMot(a, b, combiner) {
    this.pas += this.max;
    const bits = new Uint32Array(this.max);
    let nombre = 0;
    for (let i = 0; i < bits.length; i += 1) {
      bits[i] = combiner(a.bits[i], b.bits[i]);
      nombre += bitsDe(bits[i]);
    }
    return { bits, nombre };
  }

  /** Les œuvres des deux ensembles à la fois. */
  et(a, b) {
    if (a === null || b === null || a === b) {
      return a ?? b;
    }
    if (a.nombre === 0 || b.nombre === 0) {
      return VIDE;
    }
    if (a.bits !== undefined && b.bits !== undefined) {
      return this.#motAMot(a, b, (x, y) => x & y);
    }
    return a.bits === undefined ? this.#garder(a, b, true) : this.#garder(b, a, true);
  }

  /** Les œuvres de l'un ou de l'autre. */
  ou(a, b) {
    if (a === null || b === null) {
      return null;
    }
    if (a.nombre === 0 || b.nombre === 0 || a === b) {
      return a.nombre === 0 ? b : a;
    }
    if (a.bits !== undefined && b.bits !== undefined) {
      return this.#motAMot(a, b, (x, y) => x | y);
    }
    if (a.bits === undefined && b.bits === undefined) {
      const ensemble = new Uint32Array(a.nombre + b.nombre);
      ensemble.set(a.rangs);
      ensemble.set(b.rangs, a.nombre);
      return this.deListe(ensemble);
    }
    const [grand, petit] = a.bits === undefined ? [b, a] : [a, b];
    this.pas += this.max + petit.nombre;
    const bits = grand.bits.slice();
    return { bits, nombre: grand.nombre + poser(bits, petit.rangs) };
  }

  /** Les œuvres du premier qui ne sont pas dans le second. */
  sauf(a, b) {
    if (a.nombre === 0 || b.nombre === 0) {
      return a;
    }
    if (a.bits === undefined) {
      return this.#garder(a, b, false);
    }
    if (b.bits !== undefined) {
      return this.#motAMot(a, b, (x, y) => x & ~y);
    }
    this.pas += this.max + b.nombre;
    const bits = a.bits.slice();
    let retires = 0;
    for (const rang of b.rangs) {
      retires += (bits[rang >>> 5] >>> (rang & 31)) & 1;
      bits[rang >>> 5] &= ~(1 << (rang & 31));
    }
    return { bits, nombre: a.nombre - retires };
  }

  /** Combien d'œuvres deux ensembles en bits ont en commun. */
  communs(a, b) {
    this.pas += this.max;
    let nombre = 0;
    for (let i = 0; i < this.max; i += 1) {
      nombre += bitsDe(a.bits[i] & b.bits[i]);
    }
    return nombre;
  }

  /** `combien` rangs à partir du `debut`-ième, à travers des ensembles mis bout à bout. */
  page(morceaux, debut, combien) {
    const rangs = [];
    let passes = 0;
    for (const morceau of morceaux) {
      const nombre = morceau === null ? this.n : morceau.nombre;
      const [de, a] = [Math.max(debut - passes, 0), Math.min(debut + combien - passes, nombre)];
      if (de < a) {
        this.#prendre(morceau, de, a, rangs);
      }
      passes += nombre;
    }
    return Uint32Array.from(rangs);
  }

  #prendre(ensemble, de, a, vers) {
    this.pas += a - de;
    if (ensemble === null || ensemble.bits === undefined) {
      for (let i = de; i < a; i += 1) {
        vers.push(ensemble === null ? i : ensemble.rangs[i]);
      }
      return;
    }
    let passes = 0;
    for (let i = 0; passes < a; i += 1) {
      this.pas += 1;
      let mot = ensemble.bits[i];
      const ici = bitsDe(mot);
      for (let k = passes; mot !== 0 && passes + ici > de && k < a; k += 1) {
        const bas = mot & -mot;
        if (k >= de) {
          vers.push(32 * i + 31 - Math.clz32(bas));
        }
        mot ^= bas;
      }
      passes += ici;
    }
  }
}

/**
 * Un ordre des œuvres (par note, par titre…), prêt à donner une page de n'importe quel ensemble. Tous les `tailleMax` rangs, un
 * palier : l'ensemble de ce qui vient avant, 32 au plus. Une page se trouve en cherchant son palier par moitiés, puis se lit
 * entre deux paliers.
 */
export class Ordre {
  #paliers = [];

  constructor(rangs) {
    this.rangs = rangs;
    this.places = new Uint32Array(rangs.length);
    rangs.forEach((rang, place) => {
      this.places[rang] = place;
    });
    this.pas = tailleMax(rangs.length);
    const bits = new Uint32Array(this.pas);
    for (let place = 0; place <= rangs.length && rangs.length > 0; place += this.pas) {
      this.#paliers.push({ bits: bits.slice(), nombre: place });
      poser(bits, rangs.subarray(place, place + this.pas));
    }
    this.#paliers.push({ bits, nombre: rangs.length });
  }

  /** Les œuvres des places `de` (comprise) à `a` (non comprise). */
  section(calcul, de, a) {
    if (a - de <= this.pas) {
      return calcul.deListe(this.rangs.subarray(de, Math.max(a, de)));
    }
    const jusque = (place) => {
      const k = Math.floor(place / this.pas);
      return place === this.rangs.length ? this.#paliers.at(-1) : calcul.ou(this.#paliers[k], calcul.deListe(this.rangs.subarray(k * this.pas, place)));
    };
    return calcul.sauf(jusque(a), jusque(de));
  }

  /** `combien` œuvres d'un ensemble à partir de la `debut`-ième, dans cet ordre. */
  page(calcul, ensemble, debut, combien) {
    if (ensemble === null) {
      return calcul.page([null], debut, combien).map((place) => this.rangs[place]);
    }
    const fin = Math.min(debut + combien, ensemble.nombre);
    if (debut >= fin) {
      return new Uint32Array(0);
    }
    if (ensemble.nombre <= this.pas) {
      const rangs = ensemble.rangs ?? calcul.page([ensemble], 0, ensemble.nombre);
      return calcul.page([calcul.deListe(rangs.map((rang) => this.places[rang]))], debut, combien).map((place) => this.rangs[place]);
    }
    const compter = (k) => calcul.communs(ensemble, this.#paliers[k]);
    /** Le plus grand palier avant lequel il n'y a pas plus de `voulu` œuvres de l'ensemble. */
    const palierDe = (voulu) => {
      let [bas, haut] = [{ k: 0, avant: 0 }, this.#paliers.length - 1];
      while (haut - bas.k > 1) {
        const milieu = (bas.k + haut) >>> 1;
        const avant = compter(milieu);
        if (avant <= voulu) {
          bas = { k: milieu, avant };
        } else {
          haut = milieu;
        }
      }
      return bas;
    };
    const [premier, dernier] = [palierDe(debut), palierDe(fin - 1)];
    const lues = [];
    const lire = ({ k, avant }) => {
      let numero = avant;
      for (let place = k * this.pas; numero < fin && place < Math.min((k + 1) * this.pas, this.rangs.length); place += 1) {
        calcul.pas += 1;
        if (contient(ensemble, this.rangs[place])) {
          if (numero >= debut) {
            lues.push(this.rangs[place]);
          }
          numero += 1;
        }
      }
    };
    lire(premier);
    if (dernier.k > premier.k + 1) {
      // Entre les deux, moins d'une page : on la prend d'un coup.
      const entre = calcul.sauf(calcul.et(ensemble, this.#paliers[dernier.k]), this.#paliers[premier.k + 1]);
      lues.push(...Array.from(calcul.page([entre], 0, entre.nombre)).sort((a, b) => this.places[a] - this.places[b]));
    }
    if (dernier.k > premier.k) {
      lire(dernier);
    }
    return Uint32Array.from(lues);
  }
}
