// Ce que le propriétaire du site décide : son nom, puis les sources à compte.

/**
 * Le nom du site, et le seul endroit où il s'écrit : le bandeau, les onglets, les pages et la mention de Trakt le prennent ici
 * (tests/nom.test.js). C'est un nom de travail : la page le dit tant que `nomDeTravail` est vrai. L'accroche dit ce que
 * fait le site : elle se lit sous la question de l'accueil.
 */
export const SITE = Object.freeze({
  nom: 'Unisson',
  nomDeTravail: true,
  accroche: 'Les notes de la presse et du public, réunies en une seule',
});

/**
 * D'où viennent les comptes et les critiques. Éteint : « demonstration », en mémoire, rien ne part au réseau. « langage » appelle le
 * serveur décrit dans CONTRAT.md ; à n'allumer que servi par lui, une fois les vues et les écrans de compte faits.
 */
export const SOURCE_DES_CRITIQUES = 'demonstration';

/**
 * Qui choisit les phrases de « Ce qu'en disent les avis », sur la fiche d'un titre. « auteurs » (par défaut) : les pour et les contre que les auteurs
 * ont remplis, les plus partagés d'abord, sans modèle ; « demonstration » : presque les mêmes (SYNTHESE.md) ; « aucun » : l'encart n'existe pas ; « local » : un modèle qui tourne sur l'ordinateur du serveur, par Ollama, à l'essai (SYNTHESE.md).
 * Ce fichier est servi à la page : jamais de clé ici.
 */
export const SYNTHESE_DES_AVIS = 'auteurs';

// TVmaze est ouverte : ses données sont sous CC BY-SA 4.0, qui permet de les montrer et de les compter, si on la cite avec un lien et si ce
// qui en découle garde sa licence (DONNEES.md).
//
// Les sources à compte (Trakt, TMDB). Tout est fermé : leurs relevés ne se montrent pas, et leur voix n'entre dans aucune note, même
// quand c'est Wikidata qui la rapporte. À ouvrir ici, à la main, une fois leurs conditions relues et, pour TMDB, son accord reçu
// (DONNEES.md) ; puis relancer outils/construire.js et le serveur.
//
//   montrer   les notes relevées auprès de la source entrent au catalogue, et sa mention s'écrit sur la page « Le barème » ;
//   compter   sa voix entre dans la note commune. TMDB n'a pas ce réglage : ses conditions interdisent d'en tirer une œuvre dérivée, donc
//             une moyenne ; ouverte, sa note s'affiche à part (`aPart`, synthese.js).

export const REGLAGES = Object.freeze({
  tvmaze: Object.freeze({ montrer: true, compter: true }),
  trakt: Object.freeze({ montrer: false, compter: false }),
  tmdb: Object.freeze({ montrer: false }),
});

/** Ce que leurs conditions obligent à écrire, mot pour mot. TMDB veut aussi son logo, tel qu'il le fournit. */
export const MENTIONS = Object.freeze({
  tvmaze: Object.freeze({ nom: 'TVmaze', logo: false,
    texte: 'Notes des séries : TVmaze.com, sous licence CC BY-SA 4.0 ; ramenées sur 100 et arrondies par ce site.' }),
  trakt: Object.freeze({ nom: 'Trakt', texte: `${SITE.nom} uses Trakt but is not endorsed or certified by Trakt.`, logo: false }),
  tmdb: Object.freeze({ nom: 'TMDB', logo: true,
    texte: 'This website uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.' }),
});

/** Les sources pour lesquelles `quoi` (montrer, compter) est ouvert. */
export const ouvertes = (quoi, reglages = REGLAGES) => Object.keys(reglages).filter((code) => reglages[code][quoi] === true);
