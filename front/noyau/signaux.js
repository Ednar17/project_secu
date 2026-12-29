// Les signaux : des valeurs qui savent qui les lit.
//
// L'image : un tableur. On change une case ; seules les cases qui en dépendent se recalculent.
//
//   signal   une case qu'on remplit à la main ;
//   derive   une case qui contient une formule : calculée à la première lecture, gardée tant que rien n'a bougé ;
//   effet    quelqu'un qui regarde le tableur et agit (chez nous : il met à jour un endroit de la page).
//
// Une écriture se répand en deux temps, « pousser puis tirer » :
//
//   1. POUSSER un avertissement. Tous ceux qui dépendent de la case apprennent que « quelque chose a peut-être
//      changé ». Rien n'est recalculé.
//   2. TIRER les valeurs. Chaque effet averti demande à ses sources si elles ont VRAIMENT changé ; un dérivé ne se
//      recalcule qu'à ce moment, une seule fois, et si son résultat est le même qu'avant, tout s'arrête là.
//
// « Vraiment changé » se lit sur un numéro de version : chaque case porte le sien, qui avance d'un cran à chaque
// nouvelle valeur ; chaque lecteur note le numéro qu'il a vu en lisant.
//
// Deux règles tiennent le tout, et elles sont vérifiées, pas seulement conseillées :
//
//   - un dérivé calcule, il n'agit pas : écrire un signal ou créer un effet pendant un calcul est refusé ;
//   - tout effet a un propriétaire (une portée, ou l'effet qui l'a créé), qui l'arrête quand il disparaît.
//
// Module sans DOM et sans dépendance. Les noms qui commencent par « _ » sont internes au noyau.

/**
 * Ce qui se lit : `lire()` abonne celui qui lit, `regarder()` non.
 * @template T
 * @typedef {{ lire(): T, regarder(): T }} Lecture
 */
/**
 * Ce qui se lit et s'écrit : `modifier()` écrit ce que rend une fonction de l'ancienne valeur.
 * @template T
 * @typedef {Lecture<T> & { ecrire(valeur: T): void, modifier(changer: (valeur: T) => T): void }} Ecriture
 */

/** Un effet qui repasse plus de fois que cela pendant une même vague tourne en rond. */
const REPRISES_PERMISES = 100;

/** Celui qui est en train de lire, un dérivé ou un effet : c'est lui qu'une lecture abonne. */
let lecteurCourant = null;
/** La portée où naissent les effets et les nettoyages. */
let porteeCourante = null;
/** Combien de dérivés sont en train de calculer, l'un dans l'autre. */
let calculsEnCours = 0;
/** Avance à chaque écriture, n'importe où : s'il n'a pas bougé, rien n'a pu changer nulle part. */
let ecritures = 0;
/** Combien de lots sont ouverts, l'un dans l'autre. */
let lotsOuverts = 0;
/**
 * Les effets avertis, qui attendent de repasser, rangés en tas : chacun est plus ancien que les deux rangés sous lui
 * (rangs 2i + 1 et 2i + 2), donc le plus ancien de tous est en tête. L'image : un tournoi, où l'on ne rejoue que les matchs
 * du nouveau venu, au lieu de reclasser tout le monde à chaque arrivée.
 */
const attente = [];
/** Une vague : tout ce qu'une écriture (ou un lot) fait repasser. */
let vague = 0;
let naissances = 0;

function refuserDansUnCalcul(quoi) {
  if (calculsEnCours > 0) {
    throw new Error(`Interdit dans un dérivé : ${quoi}. Un dérivé calcule, il n’agit pas ; faites-le dans un effet.`);
  }
}

/** Joue une action pour le compte d'un lecteur et d'une portée, puis remet tout en place, même après une erreur. */
function jouerAvec(lecteur, laPortee, action) {
  const lecteurAvant = lecteurCourant;
  const porteeAvant = porteeCourante;
  lecteurCourant = lecteur;
  porteeCourante = laPortee;
  try {
    return action();
  } finally {
    lecteurCourant = lecteurAvant;
    porteeCourante = porteeAvant;
  }
}

/** Joue une action comme si rien n'était en cours : elle n'abonne personne et n'a pas de portée. Interne au noyau. */
export function isoler(action) {
  return jouerAvec(null, null, action);
}

/** Après un `await`, plus personne ne suivrait ce que lit l'action, ni ne posséderait ce qu'elle crée. */
function refuserUnePromesse(rendu) {
  if (typeof rendu?.then === 'function') {
    throw new TypeError('L’action rend une promesse : après un « await », plus rien ne serait suivi. Chargez d’abord, puis '
      + 'faites le reste d’un seul coup.');
  }
  return rendu;
}

/** Une erreur seule repart telle quelle ; plusieurs repartent ensemble. Interne au noyau. */
export function relancer(erreurs) {
  if (erreurs.length === 1) {
    throw erreurs[0];
  }
  if (erreurs.length > 1) {
    throw new AggregateError(erreurs, `${erreurs.length} erreurs : ${erreurs.map((e) => e?.message ?? e).join(' ; ')}`);
  }
}

// ---------------------------------------------------------------------------------------------------------------
// Lire

/** Une lecture : la source se met à jour, et le lecteur courant note la version vue (celle de sa première lecture). */
function noterLecture(source) {
  const lecteur = lecteurCourant;
  if (source._calcule) {
    if (lecteur !== null) {
      lecteur._enBoucle = true;
    }
    throw new Error('Boucle : ce dérivé dépend de lui-même.');
  }
  source._mettreAJour();
  if (lecteur !== null && !lecteur._lues.has(source)) {
    lecteur._lues.set(source, source._version);
    // On s'abonne tout de suite, pas à la fin : si le lecteur écrit lui-même plus bas, il doit en être averti.
    if (lecteur._estAbonne()) {
      source._abonner(lecteur);
    }
  }
}

/** Une des sources a-t-elle changé depuis la dernière fois ? Dans l'ordre de lecture, et on s'arrête à la première. */
function sourcesOntChange(lecteur) {
  for (const [source, versionVue] of lecteur._sources) {
    source._mettreAJour();
    if (source._version !== versionVue) {
      return true;
    }
  }
  return false;
}

/** Joue l'action d'un lecteur en relevant ce qu'elle lit ; les sources qu'elle ne lit plus sont lâchées. */
function relever(lecteur, laPortee, action) {
  lecteur._lues = new Map();
  try {
    return refuserUnePromesse(jouerAvec(lecteur, laPortee, action));
  } finally {
    const avant = lecteur._sources;
    lecteur._sources = lecteur._lues;
    if (lecteur._estAbonne()) {
      for (const source of avant.keys()) {
        if (!lecteur._sources.has(source)) {
          source._desabonner(lecteur);
        }
      }
    }
  }
}

// ---------------------------------------------------------------------------------------------------------------
// Écrire : pousser l'avertissement, puis faire repasser les effets

/** Met un effet dans l'attente : il monte tant qu'il est plus ancien que celui du dessus. */
function mettreEnAttente(nouveau) {
  let rang = attente.push(nouveau) - 1;
  while (rang > 0) {
    const dessus = (rang - 1) >> 1;
    if (attente[dessus]._naissance <= nouveau._naissance) {
      break;
    }
    attente[rang] = attente[dessus];
    rang = dessus;
  }
  attente[rang] = nouveau;
}

/** Sort de l'attente le plus ancien ; le dernier prend sa place en tête, puis descend sous ceux qui sont plus anciens. */
function sortirLePlusAncien() {
  const premier = attente[0];
  const dernier = attente.pop();
  if (attente.length > 0) {
    let rang = 0;
    for (;;) {
      let dessous = 2 * rang + 1;
      if (attente[dessous + 1]?._naissance < attente[dessous]?._naissance) {
        dessous += 1;
      }
      if (dessous >= attente.length || dernier._naissance <= attente[dessous]._naissance) {
        break;
      }
      attente[rang] = attente[dessous];
      rang = dessous;
    }
    attente[rang] = dernier;
  }
  return premier;
}

/** Avertit tous ceux qui dépendent d'une source, de proche en proche. Un lecteur déjà averti a déjà fait suivre. */
function avertir(source) {
  const aVisiter = [source];
  while (aVisiter.length > 0) {
    for (const lecteur of aVisiter.pop()._lecteurs) {
      if (!lecteur._averti) {
        lecteur._averti = true;
        if (lecteur instanceof Effet) {
          mettreEnAttente(lecteur);
        } else {
          aVisiter.push(lecteur);
        }
      }
    }
  }
}

/**
 * Fait repasser les effets avertis, toujours le plus ancien d'abord : un parent est né avant ses enfants, il passe
 * donc avant eux, et s'il les supprime ils ne passent pas du tout. Une erreur n'arrête pas les autres effets.
 */
function faireRepasser(erreurs) {
  lotsOuverts = 1;
  vague += 1;
  while (attente.length > 0) {
    const effetSuivant = sortirLePlusAncien();
    effetSuivant._averti = false;
    try {
      effetSuivant._repasser(erreurs);
    } catch (erreur) {
      erreurs.push(erreur);
    }
  }
  lotsOuverts = 0;
  relancer(erreurs);
}

/**
 * Regroupe des écritures : les effets ne repassent qu'une fois, à la fin, avec les dernières valeurs.
 * L'image : on fait toutes ses courses, puis on rentre une seule fois.
 * @template T
 * @param {() => T} action
 * @returns {T}
 */
export function lot(action) {
  const erreurs = [];
  let rendu;
  lotsOuverts += 1;
  try {
    rendu = refuserUnePromesse(action());
  } catch (erreur) {
    erreurs.push(erreur);
  }
  lotsOuverts -= 1;
  if (lotsOuverts === 0) {
    faireRepasser(erreurs);
  } else {
    relancer(erreurs);
  }
  return rendu;
}

// ---------------------------------------------------------------------------------------------------------------
// Les trois sortes de cases

/** Ce qui se lit. Sans « .lire() », un texte dirait « [object Object] » et un calcul donnerait NaN : mieux vaut le dire. */
class Case {
  [Symbol.toPrimitive]() {
    throw new TypeError('Un signal au milieu d’un texte ou d’un calcul : il manque « .lire() ».');
  }
}

class Signal extends Case {
  constructor(valeur, egal) {
    super();
    this._valeur = valeur;
    this._egal = egal;
    this._version = 0;
    this._lecteurs = new Set();
  }

  lire() {
    noterLecture(this);
    return this._valeur;
  }

  regarder() {
    return this._valeur;
  }

  ecrire(valeur) {
    refuserDansUnCalcul('écrire un signal');
    if (this._egal(this._valeur, valeur)) {
      return;
    }
    this._valeur = valeur;
    this._version += 1;
    ecritures += 1;
    avertir(this);
    if (lotsOuverts === 0) {
      faireRepasser([]);
    }
  }

  modifier(changer) {
    this.ecrire(changer(this._valeur));
  }

  _mettreAJour() {}

  _abonner(lecteur) {
    this._lecteurs.add(lecteur);
  }

  _desabonner(lecteur) {
    this._lecteurs.delete(lecteur);
  }
}

class Derive extends Case {
  constructor(calcul, egal) {
    super();
    this._calcul = calcul;
    this._egal = egal;
    this._valeur = undefined;
    this._enErreur = false;
    // Version 0 : jamais calculé.
    this._version = 0;
    // Le compteur d'écritures à la dernière vérification.
    this._verifieA = -1;
    this._calcule = false;
    this._averti = false;
    this._enBoucle = false;
    this._sources = new Map();
    this._lues = null;
    this._lecteurs = new Set();
  }

  lire() {
    noterLecture(this);
    return this._rendre();
  }

  regarder() {
    return sansSuivre(() => this.lire());
  }

  _rendre() {
    if (this._enErreur) {
      throw this._valeur;
    }
    return this._valeur;
  }

  /** Un dérivé n'est abonné à ses sources que s'il est lui-même suivi : sinon, personne ne le retient en mémoire. */
  _estAbonne() {
    return this._lecteurs.size > 0;
  }

  _abonner(lecteur) {
    const premier = this._lecteurs.size === 0;
    this._lecteurs.add(lecteur);
    if (premier) {
      for (const source of this._sources.keys()) {
        source._abonner(this);
      }
    }
  }

  _desabonner(lecteur) {
    if (this._lecteurs.delete(lecteur) && this._lecteurs.size === 0) {
      for (const source of this._sources.keys()) {
        source._desabonner(this);
      }
    }
  }

  /** Recalcule si, et seulement si, une source a vraiment changé. Ne lève jamais : l'erreur est gardée. */
  _mettreAJour() {
    if (this._verifieA === ecritures) {
      return;
    }
    // Abonné et pas averti : rien n'a bougé en amont.
    const aRevoir = this._averti || !this._estAbonne();
    this._averti = false;
    if (this._version === 0 || (aRevoir && (this._enBoucle || sourcesOntChange(this)))) {
      this._recalculer();
    }
    this._verifieA = ecritures;
  }

  _recalculer() {
    let valeur;
    let enErreur = false;
    let nouvelle = true;
    this._enBoucle = false;
    this._calcule = true;
    calculsEnCours += 1;
    try {
      valeur = relever(this, porteeCourante, this._calcul);
      nouvelle = this._version === 0 || this._enErreur || !this._egal(this._valeur, valeur);
    } catch (erreur) {
      valeur = erreur;
      enErreur = true;
    }
    calculsEnCours -= 1;
    this._calcule = false;
    if (nouvelle) {
      this._valeur = valeur;
      this._enErreur = enErreur;
      this._version += 1;
    }
  }
}

// ---------------------------------------------------------------------------------------------------------------
// Les propriétaires : portées et effets

/** Une portée possède ce qui naît pendant son action (effets, portées, nettoyages) et l'arrête avec elle. */
class Portee {
  constructor(parent) {
    this._parent = parent;
    this._dedans = null;
    this._arretee = false;
    if (parent !== null) {
      parent._garder(this);
    }
  }

  _garder(chose) {
    this._dedans ??= new Set();
    this._dedans.add(chose);
  }

  /** Arrête tout ce qui est dedans, du dernier arrivé au premier. */
  _vider(erreurs) {
    if (this._dedans !== null) {
      const dedans = [...this._dedans].reverse();
      this._dedans = null;
      for (const chose of dedans) {
        chose._arreter(erreurs);
      }
    }
  }

  _arreter(erreurs) {
    if (!this._arretee) {
      this._arretee = true;
      this._parent?._dedans?.delete(this);
      this._vider(erreurs);
    }
  }
}

class Nettoyage {
  constructor(action) {
    this._action = action;
  }

  _arreter(erreurs) {
    try {
      isoler(this._action);
    } catch (erreur) {
      erreurs.push(erreur);
    }
  }
}

class Effet extends Portee {
  constructor(action, parent) {
    super(parent);
    naissances += 1;
    this._naissance = naissances;
    this._action = action;
    this._averti = false;
    this._sources = new Map();
    this._lues = null;
    this._vague = 0;
    this._reprises = 0;
  }

  _estAbonne() {
    return !this._arretee;
  }

  _jouer() {
    try {
      relever(this, this, this._action);
    } finally {
      if (this._arretee) {
        // L'effet s'est arrêté lui-même pendant qu'il jouait : il lâche ce qu'il venait de lire.
        this._lacher();
      }
    }
  }

  _repasser(erreurs) {
    if (this._arretee || !sourcesOntChange(this)) {
      return;
    }
    if (this._vague !== vague) {
      this._vague = vague;
      this._reprises = 0;
    }
    this._reprises += 1;
    if (this._reprises > REPRISES_PERMISES) {
      throw new Error('Un effet repasse sans fin : il écrit un signal dont il dépend.');
    }
    this._vider(erreurs);
    this._jouer();
  }

  _lacher() {
    for (const source of this._sources.keys()) {
      source._desabonner(this);
    }
    this._sources = new Map();
  }

  _arreter(erreurs) {
    if (!this._arretee) {
      super._arreter(erreurs);
      this._lacher();
    }
  }
}

function liberer(laPortee) {
  lot(() => {
    const erreurs = [];
    laPortee._arreter(erreurs);
    relancer(erreurs);
  });
}

function exigerUnLieuVivant(quoi) {
  refuserDansUnCalcul(quoi);
  if (porteeCourante?._arretee) {
    throw new Error(`Portée déjà libérée : ${quoi}. Plus personne ne pourrait l’arrêter.`);
  }
}

function exigerUnePortee(quoi) {
  exigerUnLieuVivant(quoi);
  if (porteeCourante === null) {
    throw new Error(`Hors de toute portée : ${quoi}. Sans propriétaire, rien ne pourrait l’arrêter ; passez par portee().`);
  }
}

// ---------------------------------------------------------------------------------------------------------------
// Ce que le module offre

/**
 * Une valeur qui sait qui la lit. L'image : un interrupteur relié aux seules lampes qu'il commande.
 * @template T
 * @param {T} valeur
 * @param {{ egal?: (avant: T, apres: T) => boolean }} [options] `egal` dit quand une écriture ne change rien
 *   (par défaut Object.is : la même valeur, ou le même objet).
 * @returns {Ecriture<T>}
 */
export function signal(valeur, { egal = Object.is } = {}) {
  return new Signal(valeur, egal);
}

/**
 * Une valeur calculée à partir d'autres. L'image : la case « total » d'un tableur.
 * @template T
 * @param {() => T} calcul lit des signaux et rend un résultat, sans rien changer d'autre
 * @param {{ egal?: (avant: T, apres: T) => boolean }} [options]
 * @returns {Lecture<T>}
 */
export function derive(calcul, { egal = Object.is } = {}) {
  return new Derive(calcul, egal);
}

/**
 * Joue une action tout de suite, puis chaque fois que ce qu'elle a lu change. Rend de quoi l'arrêter.
 * L'image : un gardien devant des voyants ; dès qu'un voyant qu'il a regardé change, il refait sa ronde.
 * @param {() => unknown} action
 * @returns {() => void}
 */
export function effet(action) {
  exigerUnePortee('créer un effet');
  const nouveau = new Effet(action, porteeCourante);
  lot(() => {
    try {
      nouveau._jouer();
    } catch (erreur) {
      nouveau._arreter([]);
      throw erreur;
    }
  });
  return () => liberer(nouveau);
}

/**
 * Inscrit une action à jouer quand l'effet courant repasse ou quand la portée courante est libérée.
 * @param {() => unknown} action
 */
export function nettoyage(action) {
  exigerUnePortee('inscrire un nettoyage');
  porteeCourante._garder(new Nettoyage(action));
}

/** Retient la portée courante, et rend de quoi y jouer une action plus tard, sans abonner personne. Interne au noyau. */
export function retenirLaPortee() {
  exigerUnePortee('retenir la portée');
  const retenue = porteeCourante;
  return (action) => jouerAvec(null, retenue, action);
}

/**
 * Lit sans s'abonner. L'image : jeter un œil au journal du voisin sans prendre d'abonnement.
 * @template T
 * @param {() => T} action
 * @returns {T}
 */
export function sansSuivre(action) {
  return jouerAvec(null, porteeCourante, action);
}

/**
 * Ouvre une portée, y joue une action, et rend sa valeur avec de quoi tout libérer. Ce que l'action lit n'abonne
 * personne. L'image : un sac ; tout ce qui naît dedans part avec lui.
 * @template T
 * @param {() => T} action
 * @returns {{ valeur: T, liberer: () => void }}
 */
export function portee(action) {
  exigerUnLieuVivant('ouvrir une portée');
  const nouvelle = new Portee(porteeCourante);
  try {
    return { valeur: refuserUnePromesse(jouerAvec(null, nouvelle, action)), liberer: () => liberer(nouvelle) };
  } catch (erreur) {
    nouvelle._arreter([]);
    throw erreur;
  }
}

/**
 * Combien de lecteurs sont abonnés à un signal ou à un dérivé : pour les essais, et pour comprendre.
 * @param {Lecture<any>} source
 * @returns {number}
 */
export function nombreDeLecteurs(source) {
  return /** @type {any} */ (source)._lecteurs.size;
}
