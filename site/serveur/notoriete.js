// L'ordre « les plus connus ». Module pur. Le premier indice est le nombre de pages liées sur Wikipédia et les autres projets
// Wikimédia (`langues`, le wikibase:sitelinks de Wikidata). Pour les films, il suffit : comparé au nombre de votes IMDb que Wikidata
// relève sur 1 506 d'entre eux, il les range presque pareil (corrélation de rang : 0,94). Pour les séries, non (0,60 sur 233) :
// quelques-unes ont été traduites d'un coup dans cent petites Wikipédias sans être plus vues pour autant. Un second indice les corrige :
// parmi les séries de la même année, celles que le public attendait sont entrées tôt dans TMDB, donc y portent un petit numéro
// (0,72 avec lui). Ces numéros viennent de Wikidata, comme le reste ; aucune œuvre n'est rangée à la main.

/** De combien le rang d'une série dans son année pèse sur le logarithme de ses liens : la dernière compte sept fois moins de liens. */
const POIDS_DU_RANG = 2;
/** Le nombre de séries numérotées qu'il faut à une année pour que leur ordre veuille dire quelque chose. */
export const COHORTE_MIN = 20;

/** Le numéro d'une série dans TMDB, ou null. */
function numeroDeSerie({ type, tmdb }) {
  const lu = type === 'serie' ? /^tv\/([0-9]+)$/.exec(tmdb ?? '') : null;
  return lu === null ? null : Number(lu[1]);
}

/** Combien de nombres d'une liste rangée sont plus petits que `x`. */
function combienAvant(liste, x) {
  let [bas, haut] = [0, liste.length];
  while (bas < haut) {
    const milieu = (bas + haut) >> 1;
    if (liste[milieu] < x) {
      bas = milieu + 1;
    } else {
      haut = milieu;
    }
  }
  return bas;
}

/**
 * Les places des œuvres { type, annee, tmdb, langues, sources, numero } dans la liste donnée, les plus connues d'abord. À égalité, celle
 * que le plus de sources ont notée, puis la fiche la plus ancienne (`numero`, celui de Wikidata).
 */
export function ordreDeNotoriete(oeuvres) {
  const parAnnee = new Map();
  for (const o of oeuvres) {
    const numero = numeroDeSerie(o);
    if (numero !== null) {
      const siens = parAnnee.get(o.annee) ?? [];
      siens.push(numero);
      parAnnee.set(o.annee, siens);
    }
  }
  parAnnee.forEach((numeros) => numeros.sort((a, b) => a - b));
  const recul = (o) => {
    const annee = parAnnee.get(o.annee) ?? [];
    if (o.type !== 'serie' || annee.length < COHORTE_MIN) {
      return 0;
    }
    const numero = numeroDeSerie(o);
    return numero === null ? 1 : combienAvant(annee, numero) / annee.length;
  };
  return oeuvres.map((o, place) => ({ place, notoriete: Math.log(1 + o.langues) - POIDS_DU_RANG * recul(o), sources: o.sources, numero: o.numero }))
    .sort((a, b) => b.notoriete - a.notoriete || b.sources - a.sources || a.numero - b.numero).map(({ place }) => place);
}
