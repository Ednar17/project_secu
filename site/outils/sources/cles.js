// Les clés des sources qui en demandent une. Une clé s'envoie au service à qui elle est, et ne s'écrit nulle part ailleurs : ni
// à l'écran, ni dans un message, ni dans un fichier. Module pur : il lit un texte qu'on lui donne, pas un fichier.

const CACHEE = '[clé]';

/** Une clé gardée dans un champ privé. */
export class Cle {
  #valeur;

  constructor(valeur) {
    if (typeof valeur !== 'string' || !/^[\x21-\x7e]{16,2048}$/.test(valeur)) {
      throw new RangeError('Une clé n’a pas la forme attendue.');
    }
    this.#valeur = valeur;
  }

  /** La valeur d'un en-tête HTTP qui porte la clé. Le seul endroit où elle sort. */
  poser(prefixe) {
    return `${prefixe}${this.#valeur}`;
  }

  /** Un texte où la clé, si elle s'y trouvait, est cachée. */
  cacherDans(texte) {
    return texte.split(this.#valeur).join(CACHEE);
  }

  toString() {
    return CACHEE;
  }

  toJSON() {
    return CACHEE;
  }

  [Symbol.for('nodejs.util.inspect.custom')]() {
    return CACHEE;
  }
}

/** Lit « NOM=valeur », une par ligne ; seuls les `noms` attendus sont lus. Une faute dit sa ligne, pas ce qui y est écrit. */
export function lireLesCles(texte, noms) {
  const cles = new Map();
  texte.split(/\r?\n/).forEach((ligne, i) => {
    const [, nom, , valeur] = /^([A-Z][A-Z0-9_]*)\s*=\s*(["']?)(.*)\2\s*$/.exec(ligne) ?? [];
    if (!noms.includes(nom) || valeur === '') {
      return;
    }
    try {
      cles.set(nom, new Cle(valeur));
    } catch {
      throw new RangeError(`Clés : la ligne ${i + 1} n’a pas la forme attendue.`);
    }
  });
  return cles;
}
