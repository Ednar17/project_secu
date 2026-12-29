// La recherche et les filtres du catalogue, sans jamais le parcourir. Tout ce qui peut se préparer l'est une fois, à l'ouverture :
// l'ensemble de chaque genre, pays, forme et année, celui de chaque mot ou début de mot très répandu, et trois ordres. Une demande
// ne fait plus que croiser des ensembles (ensembles.js) : un mot rare coûte ce qu'il a de réponses, un mot répandu un passage sur
// des bits, et aucune ne dépasse `plafondDOperations`.

import { MOTS_VIDES, distance, motsDe } from '../site/recherche.js';
import { GENRES } from '../outils/catalogue/genres.js';
import { Calcul, Ordre, VIDE, deRangs, enBits, tailleMax } from './ensembles.js';
import { BITS, LONGUEUR_D_UN_MOT, SANS_NOTE, titreSimple, trigrammesDe } from './indexation.js';

/** Le plus de mots qu'on cherche ; les suivants sont laissés de côté, et la réponse le dit. */
export const MOTS_CHERCHES = 6;
/** Le plus de mots du vocabulaire qu'on compare à un mot mal tapé : ceux qui ont le plus de morceaux de trois lettres en commun. */
export const VOISINS_COMPARES = 64;
/** Le plus de mots qu'on lit, dans les listes de ces morceaux, pour trouver ces voisins. */
const VOISINS_LUS = 8192;
/** Les niveaux où tombent ces voisins : de 0 à 25 morceaux en commun, puis 32 niveaux de fréquence. */
const NIVEAUX_DE_FREQUENCE = 32;
const NIVEAUX = 27 * NIVEAUX_DE_FREQUENCE;
/** Quand aucune œuvre n'a tous les mots : le plus d'autres sens qu'on essaie pour chacun. */
const SENS_ESSAYES = 4;
/** Le plus de lettres d'un titre qu'on essaie avec une espace ailleurs (« starwars », « star wars »), et le moins. */
const [COLLE_MIN, COLLE_MAX] = [5, 20];
/** Un mot inconnu, s'il n'est pas plus long, s'essaie aussi en trois morceaux (« lalaland »). */
const COUPES_EN_TROIS = 12;
/** Les nombres qu'un titre écrit d'une façon et la mémoire d'une autre : « 7 samouraïs », « Rocky 4 ». */
const NOMBRES = [['2', 'deux', 'two', 'ii'], ['3', 'trois', 'three', 'iii'], ['4', 'quatre', 'four', 'iv'], ['5', 'cinq', 'five', 'v'],
  ['6', 'six', 'vi'], ['7', 'sept', 'seven', 'vii'], ['8', 'huit', 'eight', 'viii'], ['9', 'neuf', 'nine', 'ix'], ['10', 'dix', 'ten', 'x'],
  ['11', 'onze', 'eleven', 'xi'], ['12', 'douze', 'twelve', 'xii']];

/**
 * Ce qu'une demande coûte au pire, en opérations (un rang lu, ou 32 œuvres combinées d'un coup), sur `n` œuvres : une soixantaine
 * de passages sur les mots, une trentaine pour les filtres, les titres et la page, et les fautes de frappe, dont le coût ne suit pas
 * le catalogue. Le détail est compté par tests/recherche-index.test.js.
 */
export function plafondDOperations(n) {
  return 90 * tailleMax(n) + MOTS_CHERCHES * (2 * VOISINS_LUS + 2 * NIVEAUX) + 2000;
}

/** Rang du premier élément d'une liste rangée qui n'est pas avant `x`. */
export function premierAPartirDe(liste, x) {
  let [bas, haut] = [0, liste.length];
  while (bas < haut) {
    const milieu = (bas + haut) >>> 1;
    if (liste[milieu] < x) {
      bas = milieu + 1;
    } else {
      haut = milieu;
    }
  }
  return bas;
}

/** L'ensemble des œuvres de chaque valeur : `dire(noter)` appelle noter(valeur, rang) pour chacune, dans l'ordre des rangs. */
function parValeur(n, combien, dire) {
  const comptes = new Uint32Array(combien);
  dire((valeur) => {
    comptes[valeur] += 1;
  });
  const rangs = Array.from(comptes, (compte) => new Uint32Array(compte));
  comptes.fill(0);
  dire((valeur, rang) => {
    rangs[valeur][comptes[valeur]] = rang;
    comptes[valeur] += 1;
  });
  return rangs.map((r) => deRangs(n, r));
}

/** Des mots (ou des titres) rangés, et les œuvres de chacun ; l'ensemble de ceux qui en ont beaucoup est prêt d'avance. */
class Lexique {
  #debuts;
  #rangs;
  #lourds = new Map();

  /** `utile(prefixe)` : vrai si l'on cherchera ce début-là. */
  constructor(n, mots, debuts, rangs, utile = () => true) {
    this.mots = mots;
    this.#debuts = debuts;
    this.#rangs = rangs;
    const max = tailleMax(n);
    const preparer = (cle, de, a) => this.#lourds.set(cle, enBits(n, rangs.subarray(debuts[de], debuts[a])));
    // Chaque début de mot qui réunit plus de `max` œuvres : on ne descend que dans ceux-là, et ils sont peu.
    const descendre = (de, a, longueur) => {
      for (let i = de; i < a;) {
        if (mots[i].length < longueur) {
          i += 1;
          continue;
        }
        const prefixe = mots[i].slice(0, longueur);
        const fin = this.#apres(prefixe);
        if (debuts[fin] - debuts[i] > max) {
          if (utile(prefixe)) {
            preparer(prefixe, i, fin);
          }
          if (mots[i].length === longueur && debuts[i + 1] - debuts[i] > max) {
            preparer(`=${prefixe}`, i, i + 1);
          }
          descendre(i, fin, longueur + 1);
        }
        i = fin;
      }
    };
    descendre(0, mots.length, 1);
  }

  #apres(prefixe) {
    return premierAPartirDe(this.mots, `${prefixe}\uffff`);
  }

  /** L'ensemble des œuvres d'un mot entier ; null si aucune ne l'a. */
  entier(calcul, mot) {
    calcul.pas += Math.ceil(Math.log2(this.mots.length + 1));
    const place = premierAPartirDe(this.mots, mot);
    return this.mots[place] === mot ? this.deNumero(place) : null;
  }

  deNumero(place) {
    const rangs = this.#rangs.subarray(this.#debuts[place], this.#debuts[place + 1]);
    return this.#lourds.get(`=${this.mots[place]}`) ?? { rangs, nombre: rangs.length };
  }

  /** L'ensemble des œuvres d'un mot qui commence ainsi. */
  commencant(calcul, prefixe) {
    calcul.pas += 2 * Math.ceil(Math.log2(this.mots.length + 1));
    const [de, a] = [premierAPartirDe(this.mots, prefixe), this.#apres(prefixe)];
    return this.#lourds.get(prefixe) ?? calcul.deListe(this.#rangs.subarray(this.#debuts[de], this.#debuts[a]));
  }

  /** Le numéro d'un mot entier ; null si aucune œuvre ne l'a. */
  numero(calcul, mot) {
    calcul.pas += Math.ceil(Math.log2(this.mots.length + 1));
    const place = premierAPartirDe(this.mots, mot);
    return this.mots[place] === mot ? place : null;
  }

  /** L'ensemble des œuvres d'un titre, ou d'un titre qui continue après lui ; null s'il n'y en a pas. */
  enTete(calcul, titre) {
    calcul.pas += Math.ceil(Math.log2(this.mots.length + 1));
    const place = premierAPartirDe(this.mots, titre);
    return this.mots[place] !== titre && !this.mots[place]?.startsWith(`${titre} `) ? null
      : calcul.ou(this.entier(calcul, titre) ?? VIDE, this.commencant(calcul, `${titre} `));
  }

  frequence(place) {
    return this.#debuts[place + 1] - this.#debuts[place];
  }
}

const EST_UNE_ANNEE = /^(?:1[89]|20)[0-9]{2}$/;

/** La recherche dans le catalogue, sur des index construits une fois. */
export class Chercheur {
  #n;
  #mots;
  #titres;
  #trigrammes;
  #parAnnee;
  #annees;
  #premieresAnnees;
  #ensembles;
  #paysParNom;

  /** `index` : les tableaux d'indexation.js ; `ordres` : { note, titre, recentes }, chacun la liste de tous les rangs. */
  constructor({ index, mots, titres, tablePays, ordres }) {
    const { annees, drapeaux, genres, notes, paysDebuts, paysListe } = index;
    const n = annees.length;
    this.#n = n;
    this.#mots = new Lexique(n, mots, index.motsDebuts, index.motsRangs);
    // Un début de titre se cherche mot par mot : « the » compte les titres qui commencent par ce mot, pas par ces lettres.
    this.#titres = new Lexique(n, titres, index.titresDebuts, index.titresRangs, (prefixe) => prefixe.endsWith(' '));
    this.#trigrammes = { debuts: index.trigrammesDebuts, mots: index.trigrammesMots };
    this.#paysParNom = new Map(tablePays.map((nom, i) => [nom, i]));
    this.ordres = Object.fromEntries(Object.entries(ordres).map(([nom, rangs]) => [nom, new Ordre(rangs)]));

    const siVrai = (test) => parValeur(n, 1, (noter) => drapeaux.forEach((d, rang) => test(d, rang) && noter(0, rang)))[0];
    this.#ensembles = {
      film: siVrai((d) => (d & BITS.serie) === 0),
      ...Object.fromEntries(Object.entries(BITS).map(([nom, bit]) => [nom, siVrai((d) => (d & bit) !== 0)])),
      notees: siVrai((_, rang) => notes[rang] !== SANS_NOTE),
      genres: parValeur(n, GENRES.length, (noter) => genres.forEach((bits, rang) => {
        for (let reste = bits; reste !== 0; reste &= reste - 1) {
          noter(31 - Math.clz32(reste & -reste), rang);
        }
      })),
      pays: parValeur(n, tablePays.length, (noter) => annees.forEach((_, rang) => {
        for (let i = paysDebuts[rang]; i < paysDebuts[rang + 1]; i += 1) {
          noter(paysListe[i], rang);
        }
      })),
    };
    // Les années : l'ensemble de chacune, et toutes dans l'ordre pour prendre une période d'un coup (0 : année inconnue).
    const parAnnee = new Map();
    annees.forEach((annee, rang) => (parAnnee.get(annee) ?? parAnnee.set(annee, []).get(annee)).push(rang));
    this.#annees = [...parAnnee.keys()].sort((a, b) => a - b);
    this.#parAnnee = new Map([...parAnnee].map(([annee, rangs]) => [annee, deRangs(n, Uint32Array.from(rangs))]));
    const tous = new Uint32Array(n);
    this.#premieresAnnees = [0];
    for (const annee of this.#annees) {
      const place = this.#premieresAnnees.at(-1);
      tous.set(parAnnee.get(annee), place);
      this.#premieresAnnees.push(place + parAnnee.get(annee).length);
    }
    this.ordres.annees = new Ordre(tous);
  }

  connaitLePays(nom) {
    return this.#paysParNom.has(nom);
  }

  /** Combien d'œuvres sont à la fois tout ce que disent ces noms ('serie', 'notees', une forme). */
  combien(...noms) {
    return noms.map((nom) => this.#ensembles[nom]).reduce((a, b) => new Calcul(this.#n).et(a, b)).nombre;
  }

  /**
   * Ce qui répond à une demande (les filtres de Catalogue.lister, sans la page) : { morceaux, total, corrections, absents, coupee }.
   * Les morceaux sont des ensembles d'œuvres sans rien en commun, à lire l'un après l'autre.
   */
  chercher(calcul, { recherche, tri, ...filtres }) {
    const sens = recherche === '' ? { corrections: [], absents: [], coupee: false } : this.#comprendre(calcul, recherche);
    const garde = this.#filtre(calcul, filtres);
    const garder = (ensemble) => calcul.et(ensemble, garde);
    let morceaux;
    if (recherche === '') {
      morceaux = [garde];
    } else if (tri === 'pertinence') {
      // Du plus sûr au moins sûr : le titre exact ; un titre qui commence ainsi ; tous les mots entiers ; le dernier mot pas fini.
      const { exact, debut, entiers, larges } = sens;
      const sauf = (ensemble, ...autres) => autres.reduce((reste, autre) => calcul.sauf(reste, autre), ensemble);
      morceaux = [exact, sauf(debut, exact), sauf(entiers, debut, exact), larges === entiers ? VIDE : sauf(larges, entiers, debut, exact)].map(garder);
    } else {
      morceaux = [garder([sens.exact, sens.debut].reduce((a, b) => calcul.ou(a, b), sens.larges))];
    }
    return { morceaux, total: morceaux.reduce((total, m) => total + (m === null ? this.#n : m.nombre), 0), corrections: sens.corrections,
      absents: sens.absents, coupee: sens.coupee };
  }

  /** Les rangs d'une page d'un résultat de chercher(). */
  page(calcul, { morceaux }, tri, debut, combien) {
    return tri === 'pertinence' || tri === 'connues' ? calcul.page(morceaux, debut, combien)
      : this.ordres[tri].page(calcul, morceaux[0], debut, combien);
  }

  /** Les œuvres que les filtres laissent passer ; null s'il n'y a pas de filtre. */
  #filtre(calcul, { type, forme, genre, pays, de, a, notees }) {
    const e = this.#ensembles;
    const voulus = [type !== '' && e[type], forme !== '' && e[forme], genre !== '' && e.genres[GENRES.indexOf(genre)],
      pays !== '' && (e.pays[this.#paysParNom.get(pays)] ?? VIDE), notees && e.notees, (de !== null || a !== null) && this.#periode(calcul, de ?? 1, a ?? 65535)]
      .filter((ensemble) => ensemble !== false);
    // Du plus petit au plus grand : dès que l'un est une liste, le reste ne coûte plus que sa longueur.
    return voulus.sort((x, y) => x.nombre - y.nombre).reduce((x, y) => calcul.et(x, y), null);
  }

  #periode(calcul, de, a) {
    const place = (annee) => this.#premieresAnnees[premierAPartirDe(this.#annees, annee)];
    return this.ordres.annees.section(calcul, place(de), Math.max(place(de), place(a + 1)));
  }

  /**
   * Le sens d'un texte cherché : les œuvres dont c'est le titre exact, ou son début ; celles qui ont tous les mots entiers, dans un
   * titre ou un nom ; celles qui les ont en comptant le dernier comme pas fini. Un mot introuvable prend le sens du mot connu le
   * plus proche, et cela se dit (`corrections`) ; sans mot proche, il est laissé de côté (`absents`). Un titre se trouve aussi quand
   * ses espaces sont ailleurs, et des mots qu'aucune œuvre n'a tous ensemble sont relus (#secourir).
   */
  #comprendre(calcul, recherche) {
    const mots = motsDe(recherche);
    const sontTousVides = mots.every((mot) => MOTS_VIDES.has(mot));
    const places = mots.map((_, i) => i).filter((i) => sontTousVides || !MOTS_VIDES.has(mots[i]));
    const coupee = places.length > MOTS_CHERCHES;
    const cherches = places.slice(0, MOTS_CHERCHES).map((i) => mots[i].slice(0, LONGUEUR_D_UN_MOT));
    const espaces = this.#autresEspaces(calcul, mots);
    // Chaque mot compris : { mot, lu (le mot corrigé, ou null), exactes, toutes }.
    let compris = [];
    let absents = [];
    let [entiers, larges] = [null, null];
    for (const [i, mot] of cherches.entries()) {
      const connu = this.#mots.entier(calcul, mot);
      const annee = EST_UNE_ANNEE.test(mot) ? this.#parAnnee.get(Number(mot)) ?? VIDE : null;
      let exactes = annee === null ? connu ?? VIDE : calcul.ou(connu ?? VIDE, annee);
      let toutes = exactes;
      let lu = null;
      if (connu === null || (i === cherches.length - 1 && !coupee)) {
        const debuts = this.#mots.commencant(calcul, mot);
        toutes = annee === null ? debuts : calcul.ou(debuts, annee);
        if (debuts.nombre === 0 && annee === null) {
          const [proche] = espaces === null ? this.#autresSens(calcul, mot) : [];
          if (proche === undefined) {
            absents.push(mot);
            continue;
          }
          lu = this.#mots.mots[proche.candidat];
          exactes = this.#mots.deNumero(proche.candidat);
          toutes = exactes;
        }
      }
      compris.push({ mot, lu, exactes, toutes });
      const pareils = entiers === larges && exactes === toutes;
      entiers = calcul.et(entiers, exactes);
      larges = pareils ? entiers : calcul.et(larges, toutes);
    }
    let corrections = compris.filter(({ lu }) => lu !== null).map(({ mot, lu }) => ({ tape: mot, lu }));
    if (espaces !== null && (absents.length > 0 || (larges ?? VIDE).nombre === 0)) {
      // Les mots tels qu'ils sont tapés ne mènent nulle part : c'est le titre écrit autrement que l'on cherchait.
      [corrections, absents, compris] = [[{ tape: mots.join(' '), lu: espaces.lu }], [], []];
      [entiers, larges] = [espaces.oeuvres, espaces.oeuvres];
    } else if (espaces !== null) {
      const pareils = entiers === larges;
      entiers = calcul.ou(entiers, espaces.oeuvres);
      larges = pareils ? entiers : calcul.ou(larges, espaces.oeuvres);
    } else if (larges?.nombre === 0 && compris.length > 1) {
      const secours = this.#secourir(calcul, compris);
      if (secours !== null) {
        corrections = secours.compris.filter(({ lu }) => lu !== null).map(({ mot, lu }) => ({ tape: mot, lu }));
        absents.push(...secours.laisses);
        [entiers, larges] = [secours.oeuvres, secours.oeuvres];
      }
    }
    const titre = titreSimple(mots.slice(0, coupee ? places[MOTS_CHERCHES] : mots.length).join(' '));
    return { corrections, absents, coupee, entiers: entiers ?? VIDE, larges: larges ?? VIDE,
      exact: (titre === '' ? null : this.#titres.entier(calcul, titre)) ?? VIDE,
      debut: titre === '' ? VIDE : this.#titres.commencant(calcul, `${titre} `) };
  }

  /**
   * Les œuvres dont le titre s'écrit avec les mêmes lettres et une espace de plus (« starwars », « walle »), deux (« lalaland »), ou sans aucune
   * (« flea bag ») : { oeuvres, lu }, ou null.
   */
  #autresEspaces(calcul, mots) {
    const colle = mots.join('');
    if (colle.length < COLLE_MIN || colle.length > COLLE_MAX) {
      return null;
    }
    // Une lettre seule ne se détache qu'à la fin : « wall e », mais pas « a mélie ».
    const couper = (mot) => Array.from({ length: Math.max(mot.length - 2, 0) }, (_, i) => [mot.slice(0, i + 2), mot.slice(i + 2)]);
    const essais = mots.length > 1 ? [colle] : couper(colle).map((morceaux) => morceaux.join(' '));
    if (mots.length === 1 && colle.length <= COUPES_EN_TROIS && this.#mots.numero(calcul, colle) === null) {
      essais.push(...couper(colle).flatMap(([debut, reste]) => couper(reste).map((morceaux) => [debut, ...morceaux].join(' '))));
    }
    let trouve = null;
    for (const lu of essais) {
      const oeuvres = this.#titres.enTete(calcul, lu);
      // Deux coupures donnent des titres : on garde celle de l'œuvre la plus connue.
      if (oeuvres !== null && (trouve === null || this.#laPlusConnue(calcul, oeuvres) < this.#laPlusConnue(calcul, trouve.oeuvres))) {
        trouve = { oeuvres, lu };
      }
      if (trouve !== null && calcul.pas > plafondDOperations(this.#n) / 4) {
        break;
      }
    }
    return trouve;
  }

  #laPlusConnue(calcul, oeuvres) {
    return calcul.page([oeuvres], 0, 1)[0];
  }

  /**
   * Aucune œuvre n'a tous ces mots : l'un d'eux est sans doute mal tapé, bien que connu (« harry poter » : Poter est un nom), ou
   * écrit autrement (« 7 samouraïs »). On cherche lequel, relu, va avec tous les autres ; à défaut, lequel laisser de côté. À
   * égalité, le sens qui mène à l'œuvre la plus connue. Rend { compris, laisses, oeuvres }, ou null. S'arrête à la moitié du plafond.
   */
  #secourir(calcul, compris) {
    const borne = plafondDOperations(this.#n) / 2;
    const n = compris.length;
    const [avant, apres] = [[null], Array(n).fill(null)];
    for (let i = 0; i < n - 1; i += 1) {
      avant.push(calcul.et(avant[i], compris[i].toutes));
    }
    for (let i = n - 2; i >= 0; i -= 1) {
      apres[i] = calcul.et(apres[i + 1], compris[i + 1].toutes);
    }
    let mieux = null;
    let sansLui = null;
    for (let i = 0; i < n && calcul.pas < borne; i += 1) {
      const autres = calcul.et(avant[i], apres[i]);
      if (autres.nombre === 0) {
        continue;
      }
      const connue = this.#laPlusConnue(calcul, autres);
      if (sansLui === null || connue < sansLui.connue) {
        sansLui = { i, connue, oeuvres: autres };
      }
      for (const { candidat, ecart } of this.#autresSens(calcul, compris[i].mot).slice(0, SENS_ESSAYES)) {
        if (calcul.pas >= borne) {
          break;
        }
        const oeuvres = calcul.et(autres, this.#mots.deNumero(candidat));
        if (oeuvres.nombre > 0) {
          const sens = { i, ecart, lu: this.#mots.mots[candidat], connue: this.#laPlusConnue(calcul, oeuvres), oeuvres };
          if (mieux === null || ecart < mieux.ecart || (ecart === mieux.ecart && sens.connue < mieux.connue)) {
            mieux = sens;
          }
        }
      }
    }
    if (mieux !== null) {
      return { compris: compris.map((c, i) => (i === mieux.i ? { ...c, lu: mieux.lu } : c)), laisses: [], oeuvres: mieux.oeuvres };
    }
    return sansLui === null ? null
      : { compris: compris.filter((_, i) => i !== sansLui.i), laisses: [compris[sansLui.i].mot], oeuvres: sansLui.oeuvres };
  }

  /** Les autres mots connus qu'un mot a pu vouloir dire, le meilleur d'abord : le même nombre écrit autrement, puis les plus proches. */
  #autresSens(calcul, mot) {
    const nombres = (NOMBRES.find((ecritures) => ecritures.includes(mot)) ?? []).filter((ecriture) => ecriture !== mot)
      .map((ecriture) => ({ candidat: this.#mots.numero(calcul, ecriture), ecart: 0 })).filter(({ candidat }) => candidat !== null);
    return [...nombres, ...this.#lesPlusProches(calcul, mot)];
  }

  /**
   * Les mots connus les plus proches d'un mot mal tapé, le meilleur d'abord : { candidat (son numéro), ecart }. À une faute près, ou
   * deux pour un mot long, si sa première lettre est juste (« titanique » n'est pas « botanique »). Jamais le mot lui-même.
   */
  #lesPlusProches(calcul, mot) {
    const fautes = mot.length >= 8 ? 2 : mot.length >= 4 ? 1 : 0;
    if (fautes === 0) {
      return [];
    }
    // Les morceaux les plus rares d'abord : ce sont eux qui disent le mot. Une faute en abîme trois ou quatre, les autres restent.
    const { debuts, mots } = this.#trigrammes;
    const listes = trigrammesDe(mot).map((t) => mots.subarray(debuts[t], debuts[t + 1])).sort((a, b) => a.length - b.length);
    const communs = new Map();
    let reste = VOISINS_LUS;
    for (const liste of listes) {
      for (const candidat of liste.subarray(0, reste)) {
        if (Math.abs(this.#mots.mots[candidat].length - mot.length) <= fautes) {
          communs.set(candidat, (communs.get(candidat) ?? 0) + 1);
        }
      }
      reste -= Math.min(reste, liste.length);
    }
    calcul.pas += VOISINS_LUS - reste + communs.size + 2 * NIVEAUX;
    // Ceux qui en partagent le plus, à égalité les plus répandus : rangés par niveau, sans tri.
    const niveaux = Array.from({ length: NIVEAUX }, () => []);
    communs.forEach((nombre, candidat) => niveaux[nombre * NIVEAUX_DE_FREQUENCE + 31 - Math.clz32(this.#mots.frequence(candidat))].push(candidat));
    const proches = [];
    let compares = 0;
    for (let i = NIVEAUX - 1; i >= 0 && compares < VOISINS_COMPARES; i -= 1) {
      for (const candidat of niveaux[i].slice(0, VOISINS_COMPARES - compares)) {
        compares += 1;
        const connu = this.#mots.mots[candidat];
        const ecart = distance(mot, connu);
        if (ecart > 0 && ecart <= (connu[0] === mot[0] ? fautes : 1)) {
          proches.push({ candidat, ecart });
        }
      }
    }
    calcul.comparees += compares;
    return proches.sort((a, b) => a.ecart - b.ecart || this.#mots.frequence(b.candidat) - this.#mots.frequence(a.candidat));
  }
}

/** Les opérations d'une demande, et les mots qu'elle a comparés à une faute de frappe. */
export function nouveauCalcul(n) {
  return Object.assign(new Calcul(n), { comparees: 0 });
}
