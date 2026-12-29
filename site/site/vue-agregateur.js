// Les vues de l'agrégateur : l'accueil, les listes de films et de séries, la fiche d'une œuvre et ses scores source par source, le
// barème. Leurs données viennent du serveur (reseau.js), qui les tient de Wikidata et de TVmaze : elles s'affichent par el(), en texte.

import { ANNEE_MIN, LISTE_VIDE, adresseDUnTitre, adresseDUneListe } from './adresses.js';
import { dire, el, pastilles } from './dom.js';
import { FORMES, TRIS } from './listes.js';
import {
  affiche, alternativeDAffiche, annees, champ, champDAnnee, chiffre, couleursDe, direDeplie, echelle, legendeDuTitre, lireAnnee, marquerAnnee, menu,
  originalAMontrer, pluriel, rangeeDe, relier, squelettes, titreDeVue, typeEnClair,
} from './pieces.js';
import { LONGUEUR_DE_RECHERCHE, nettoyerRecherche } from './recherche.js';
import { MENTIONS, REGLAGES, SITE, SOURCE_DES_CRITIQUES, ouvertes } from './reglages.js';
import { ErreurDeLApi, demander } from './reseau.js';
import {
  AVIS_MIN, ECARTS_D_ACCORD, MOTIFS, MOTS_DE_L_ACCORD, SOURCES_CONNUES, SOURCES_MIN, ecrireLaFormule, synthese, versCent,
} from './synthese.js';

/** Le temps laissé à la frappe avant de chercher, en millisecondes. */
const REPIT = 250;
/** Au-delà de cette attente, en millisecondes, la forme des cartes prend la place des anciennes : le serveur cherche encore. */
const PATIENCE = 180;
/** Un pays entre dans le menu à partir de ce nombre d'œuvres : les autres se cherchent mal dans une liste de deux cents noms. */
const OEUVRES_PAR_PAYS = 3;

const nombre = (n) => n.toLocaleString('fr-FR');
const FORMAT_DU_JOUR = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' });
const FORMAT_DU_MOIS = new Intl.DateTimeFormat('fr-FR', { month: 'long', year: 'numeric', timeZone: 'UTC' });

function dateEnClair(jour, format) {
  const t = typeof jour === 'string' ? Date.parse(`${jour}T00:00:00Z`) : NaN;
  return Number.isNaN(t) ? null : format.format(new Date(t));
}

/** Quand les notes ont été relevées dans Wikidata ; null si le serveur ne le sait pas. */
function direLeReleve({ releve }) {
  const [de, a] = [releve?.de, releve?.a].map((jour) => dateEnClair(jour, FORMAT_DU_JOUR));
  return de === null || a === null ? null : `Données relevées dans Wikidata ${de === a ? `le ${a}` : `du ${de} au ${a}`}.`;
}

function couper(texte, max) {
  const signes = Array.from(texte);
  return signes.length <= max ? texte : `${signes.slice(0, max - 1).join('').trimEnd()}…`;
}

/** Le titre original à écrire sous le titre, s'il apprend quelque chose. */
const originalDe = (o) => originalAMontrer({ titre: o.titre, titreOriginal: o.original === null ? null : couper(o.original, 90) });

/** Un lien vers un autre site : ouvert à part, sans dire d'où l'on vient. */
const lienDehors = (href, texte) => el('a', { classe: 'lien', href, target: '_blank', rel: 'noopener noreferrer', referrerpolicy: 'no-referrer', texte });
const TVMAZE = 'https://www.tvmaze.com/';
const LICENCE_TVMAZE = 'https://creativecommons.org/licenses/by-sa/4.0/deed.fr';

const datesDe = (o) => annees({ type: o.type, annee: o.annee, anneeFin: o.fin });
const enSources = (n) => pluriel(n, 'source', 'sources');

/** La note d'une œuvre, et sur combien de sources ; sans note, pourquoi. */
function ligneDeNote({ note, sources }) {
  if (note === null) {
    return el('span', { classe: 'carte-note carte-note-vide', texte: sources === 0 ? 'En attente de notes'
      : 'Une seule source : pas de note' });
  }
  return el('span', { classe: 'carte-note' }, [
    el('span', { classe: 'note-nombre', texte: String(note) }),
    el('span', { classe: 'carte-note-nombre', texte: ` sur 100 · ${enSources(sources)}` }),
  ]);
}

function carteDeTitre(o, mention = null) {
  return el('a', { classe: `carte ${couleursDe(o)}`, href: adresseDUnTitre(o.q) }, [
    el('div', { classe: 'carte-affiche' }, affiche(o)),
    el('span', { classe: 'carte-corps' }, [
      ...legendeDuTitre(couper(o.titre, 90), originalDe(o)),
      el('span', { classe: 'carte-meta', texte: [typeEnClair(o), datesDe(o), ...o.pays.slice(0, 1)].join(' · ') }),
      ligneDeNote(o),
      mention === null ? null : el('span', { classe: 'carte-mention', texte: mention }),
    ]),
  ]);
}

/** Le nom d'une source, tel que Wikidata le donne. */
const nomDeSource = (s) => s.source ?? 'Source non précisée';

const natureDe = (s) => (Object.hasOwn(SOURCES_CONNUES, s.par ?? '') ? SOURCES_CONNUES[s.par].nature : null);

/** Une source par ligne : son nom, ce qui a été relevé et quand, et sa valeur ramenée sur 100. */
function lignesDesSources(comptees) {
  return el('ul', { classe: 'sources', role: 'list' }, comptees.map((s) => el('li', { classe: 'source' }, [
    el('span', { classe: 'source-nom', texte: nomDeSource(s) }),
    el('span', { classe: 'source-valeur' }, [String(s.valeur), el('span', { classe: 'source-sur', texte: ' sur 100' })]),
    el('span', { classe: 'source-detail', texte: detailDe(s) }),
  ])));
}

/** « Critiques de presse · noté 9.4/10 · 480 avis · relevé en mai 2024 » : ce que l'on sait d'un relevé. */
function detailDe(s) {
  const nature = natureDe(s);
  const quand = dateEnClair(s.date, FORMAT_DU_MOIS);
  return [nature === null ? null : nature[0].toUpperCase() + nature.slice(1), `noté ${s.note}`,
    s.nombre !== null ? `${nombre(s.nombre)} avis` : s.par === 'tvmaze' ? 'nombre d’avis non communiqué' : null, quand === null ? 'date inconnue' : `relevé en ${quand}`]
    .filter((x) => x !== null).join(' · ');
}

/** Les trois phrases de l'accord et leurs seuils exacts, tirés de ceux du calcul : les notes sur 100 sont entières, l'écart aussi. */
const SEUILS_EN_CLAIR = Object.freeze({
  accord: `de 0 à ${ECARTS_D_ACCORD.accord} points d’écart`,
  nuance: `de ${ECARTS_D_ACCORD.accord + 1} à ${ECARTS_D_ACCORD.nuance} points`,
  desaccord: `${ECARTS_D_ACCORD.nuance + 1} points ou plus`,
});

/** La légende des trois phrases, à côté de celle qui s'applique. */
const legendeDeLAccord = () => el('p', { classe: 'aide accord-legende', texte: `L’écart se compte entre la source la plus sévère et la plus généreuse. ${
  Object.entries(SEUILS_EN_CLAIR).map(([code, seuil]) => `« ${MOTS_DE_L_ACCORD[code]} » : ${seuil}`).join(' ; ')}.` });

const direLEcart = (ecart) => (ecart === 0 ? 'toutes la même note' : `${pluriel(ecart, 'point', 'points')} d’écart`);

/** La note en grand et, à côté, ce qu'il faut en penser. `titre` : une ligne au-dessus, ou null. */
function verdict(s, titre = null) {
  return el('div', { classe: 'verdict' }, [
    el('p', { classe: 'note-principale' }, [
      el('span', { classe: 'note-valeur', texte: String(s.note) }),
      el('span', { classe: 'visuellement-cache', texte: ' sur 100' }),
    ]),
    el('div', { classe: 'verdict-texte' }, [
      titre,
      s.accord === null ? el('p', { classe: 'accord-mot', texte: `L’avis d’une seule source : ${nomDeSource(s.comptees[0])}` })
        : el('p', { classe: 'accord-mot' }, [
          el('span', { classe: 'visuellement-cache', texte: 'Accord entre les sources : ' }), s.accord.texte]),
      el('p', { classe: 'aide', texte: s.accord === null ? 'Note sur 100. Rien ne la confirme encore : avec une source, on ne peut pas dire si les avis se rejoignent.'
        : `Moyenne sur 100, ${enSources(s.sources)}, ${direLEcart(s.ecart)}.` }),
    ]),
  ]);
}

const regleDe = (s) => echelle(s.comptees.map((x) => x.valeur), s.note);

// ---------------------------------------------------------------------------------------------------------------
// Quand le serveur ne répond pas, ou n'a que l'échantillon

/** Les mêmes mots pour une page entière et pour une recherche dans une liste. */
const PANNES = Object.freeze({
  panne: Object.freeze({ dit: 'Le site ne répond pas', quoiFaire: 'Ce n’est pas de votre faute. Attendez un instant, puis réessayez.' }),
  occupe: Object.freeze({ dit: 'Le site est très demandé', quoiFaire: 'Attendez quelques secondes, puis réessayez.' }),
});

/** `recommencer` : redemande la page, sur place. */
function vueEnPanne(code, recommencer) {
  const { dit, quoiFaire } = PANNES[code];
  return { titre: dit, noeud: el('div', { classe: 'panne' }, [
    titreDeVue(dit),
    el('p', { classe: 'chapeau', texte: quoiFaire }),
    el('button', { type: 'button', classe: 'bouton bouton-plein', texte: 'Réessayer', ecouter: { click: recommencer } }),
    // Pour qui fait tourner le site chez soi : un visiteur n'y peut rien, d'où sa place, en petit.
    code === 'panne' ? el('p', { classe: 'aide', texte: 'Vous faites tourner ce site sur votre ordinateur ? Relancez-le : node serveur/serveur.js' }) : null,
  ]) };
}

/** Une vue qui a besoin du serveur : `introuvable` quand il ne connaît pas ce qu'on demande, une explication quand il est occupé ou en panne. */
function avecLeServeur(vue, introuvable, recommencer) {
  return async (...demande) => {
    try {
      return await vue(...demande);
    } catch (erreur) {
      if (erreur?.code === 'introuvable') {
        return introuvable();
      }
      if (Object.hasOwn(PANNES, erreur?.code ?? '')) {
        return vueEnPanne(erreur.code, recommencer);
      }
      throw erreur;
    }
  };
}

let etatGarde = null;

/** Ce que contient le catalogue ; il ne change pas pendant la visite. */
async function etatDuCatalogue() {
  etatGarde ??= await demander('etat');
  return etatGarde;
}

/** Peu de séries ont une note : mieux vaut le dire que laisser croire à une panne. */
function avisDesSeries({ series, seriesAvecNote: n }) {
  return n === 0 ? null : el('p', { classe: 'aide' }, [
    `${n === 1 ? '1 seule série' : `${nombre(n)} séries`} sur ${nombre(series)} ${n === 1 ? 'a' : 'ont'} une note. `,
    el('a', { classe: 'lien', href: adresseDUneListe({ ...LISTE_VIDE, type: 'serie', notees: 'oui', tri: 'note' }), texte: 'Voir seulement les séries notées' }),
  ]);
}

function avisDEchantillon(etat) {
  return etat.echantillon !== true ? null : el('p', { classe: 'aide', texte: `Version d’essai : ${nombre(etat.films + etat.series)} films et séries `
    + 'seulement. Un titre connu peut manquer.' });
}

// ---------------------------------------------------------------------------------------------------------------
// L'accueil

/** Le champ où l'on cherche, et la ligne qui dit ce qu'on peut y taper : [champ, ligne]. */
function champDeRecherche(id, valeur = '') {
  const entree = el('input', { type: 'search', id, autocomplete: 'off', maxlength: String(LONGUEUR_DE_RECHERCHE),
    'aria-describedby': `${id}-aide` });
  entree.value = valeur;
  return [entree, el('p', { classe: 'aide', id: `${id}-aide`, texte: 'Un titre, même mal écrit, un réalisateur ou une année.' })];
}

/** L'œuvre du jour : comment des notes venues d'ailleurs en font une seule, sur un vrai exemple. Rien si elle n'a pas de note. */
function enExemple(o) {
  const s = synthese(o.scores);
  if (s.note === null) {
    return [];
  }
  const titre = el('h2', { classe: 'une-exemple', id: 'titre-exemple' }, [
    el('span', { texte: 'Un exemple' }), el('a', { href: adresseDUnTitre(o.q), texte: `${couper(o.titre, 90)}, ${datesDe(o)}` })]);
  return [
    el('div', { classe: 'une-affiche' }, affiche(o)),
    el('div', { classe: 'une-verdict' }, [verdict(s, titre), regleDe(s)]),
  ];
}

async function vueAccueil({ allerA }) {
  const [etat, accueil] = await Promise.all([etatDuCatalogue(), demander('accueil')]);
  // Une fiche ouverte d'ici ramène ici.
  dernierePage = { adresse: '#/', nom: 'Accueil' };
  const [entree, aide] = champDeRecherche('recherche-accueil');
  const chercher = (evenement) => {
    evenement.preventDefault();
    allerA(adresseDUneListe({ ...LISTE_VIDE, recherche: nettoyerRecherche(entree.value) }));
  };
  const cetteAnnee = String(new Date().getFullYear());
  const vers = (filtres) => adresseDUneListe({ ...LISTE_VIDE, ...filtres });
  const rangees = [
    ['Les films les plus connus', 'titre-films', accueil.films, null, vers({ type: 'film' })],
    ['Les séries les plus connues', 'titre-series', accueil.series, null, vers({ type: 'serie' })],
    ['Sortis cette année', 'titre-annee', accueil.cetteAnnee, `Un titre récent n’a pas toujours de note : il faut au moins ${SOURCES_MIN} sources pour en faire une.`,
      vers({ de: cetteAnnee, a: cetteAnnee })],
    ['Les mieux notés', 'titre-mieux', accueil.mieuxNotees, 'Parmi les titres notés par au moins quatre sources.',
      vers({ notees: 'oui', tri: 'note' })],
    ['Là où ça fait débat', 'titre-desaccords', accueil.desaccords, `Les notes changent beaucoup d’une source à l’autre : ${SEUILS_EN_CLAIR.desaccord} `
      + 'd’écart, sur trois sources au moins.', null],
  ];
  const noeud = el('div', { classe: 'accueil' }, [
    el('section', { classe: 'une', 'aria-label': 'Chercher un film ou une série' }, [
      el('div', { classe: 'une-texte' }, [
        el('h1', { classe: 'titre-vue', tabindex: '-1', texte: 'Quel film ou quelle série cherchez-vous ?' }),
        el('form', { classe: 'une-recherche', role: 'search', 'aria-label': 'Chercher un film ou une série', ecouter: { submit: chercher } }, [
          el('label', { classe: 'visuellement-cache', for: 'recherche-accueil', texte: 'Chercher un film ou une série' }),
          entree,
          el('button', { type: 'submit', classe: 'bouton bouton-plein', texte: 'Chercher' }),
        ]),
        aide,
        el('p', { classe: 'une-compte', texte: `${SITE.accroche}. ${nombre(etat.films)} films et ${nombre(etat.series)} séries, dont ${nombre(etat.avecNote)} ont une note.` }),
        avisDEchantillon(etat),
      ]),
      ...accueil.vedette === null ? [] : enExemple(accueil.vedette),
    ]),
    ...rangees.filter(([, , oeuvres]) => oeuvres.length > 0).map(([titre, id, oeuvres, aide, suite]) =>
      rangeeDe(titre, id, oeuvres.map((o) => carteDeTitre(o, id === 'titre-desaccords' ? `${o.ecart} points d’écart` : null)), aide, suite)),
    el('section', { classe: 'bloc', 'aria-labelledby': 'titre-provenance' }, [
      el('h2', { id: 'titre-provenance', texte: 'D’où viennent ces notes ?' }),
      el('p', {}, ['De Wikidata, une base de données libre que tout le monde peut compléter, et, pour les séries, de TVmaze. Elles n’ont pas toutes '
        + 'les notes de tous les titres, et certaines datent : la page de chaque titre dit laquelle vient d’où, et de quand. ',
      el('a', { classe: 'lien', href: '#/methode', texte: 'Voir comment la note est faite' })]),
    ]),
  ]);
  return { titre: 'Accueil', noeud, lien: 'accueil' };
}

// ---------------------------------------------------------------------------------------------------------------
// Les listes

const NOMS_DES_LISTES = Object.freeze({ film: 'Films', serie: 'Séries', '': 'Films et séries' });
/** Le lien de l'en-tête de chaque liste (index.html). */
const LIENS = Object.freeze({ film: 'films', serie: 'series' });
const enOeuvres = { film: (n) => `${nombre(n)} ${n <= 1 ? 'film' : 'films'}`, serie: (n) => `${nombre(n)} ${n <= 1 ? 'série' : 'séries'}`,
  '': (n) => `${nombre(n)} ${n <= 1 ? 'titre' : 'titres'}` };

/** Les filtres en cours, comme on les lit sur leur étiquette. */
const LECTURE = Object.freeze({
  recherche: (v) => `« ${v} »`,
  forme: (v, { type }) => FORMES[type][v],
  genre: (v) => v,
  pays: (v) => v,
  de: (v) => `depuis ${v}`,
  a: (v) => `jusqu’en ${v}`,
  notees: () => 'avec une note',
});

/** Comment la recherche a compris un mot ; rien quand tout va de soi. */
function direLaCorrection({ corrections, absents, coupee }) {
  return [...corrections.map(({ tape, lu }) => `Rien pour « ${tape} ». Voici « ${lu} ».`),
    ...absents.map((mot) => `Rien trouvé avec « ${mot} ». Voici sans ce mot.`),
    ...(coupee ? ['Recherche trop longue : seuls ses premiers mots ont servi.'] : [])].join(' ');
}

/** Les pages voisines, la première et la dernière ; chacune est un lien, avec tous les filtres. */
function pagination(filtres, { page, pages }) {
  if (pages <= 1) {
    return null;
  }
  const lien = (n, texte, nom = null) => el('a', { classe: 'page', href: adresseDUneListe({ ...filtres, page: String(n) }), texte,
    'aria-label': nom ?? `Page ${n}` });
  const proches = [...new Set([1, page - 1, page, page + 1, pages])].filter((n) => n >= 1 && n <= pages).sort((a, b) => a - b);
  return el('nav', { classe: 'pages', 'aria-label': 'Pages' }, [
    page > 1 ? lien(page - 1, 'Précédente', 'Page précédente') : null,
    el('span', { classe: 'pages-numeros' }, proches.flatMap((n, i) => [
      i > 0 && n - proches[i - 1] > 1 ? el('span', { classe: 'pages-saut', 'aria-hidden': 'true', texte: '…' }) : null,
      n === page ? el('span', { classe: 'page page-ici' }, [el('span', { classe: 'visuellement-cache', texte: 'Vous êtes à la page ' }), nombre(n)])
        : lien(n, nombre(n)),
    ])),
    page < pages ? lien(page + 1, 'Suivante', 'Page suivante') : null,
  ]);
}

/**
 * Une liste d'œuvres, telle que son adresse la demande. Changer un filtre ne refait que les œuvres, et ajoute une étape à
 * l'historique ; changer de page est un lien ordinaire.
 */
async function vueListe({ noterAdresse, intituler, enPlace }, demandes) {
  const [etat, premiere] = await Promise.all([etatDuCatalogue(), demander('oeuvres', demandes)]);
  if (premiere.page > premiere.pages) {
    throw new ErreurDeLApi('introuvable');
  }
  const { type } = demandes;
  let filtres = { ...demandes };
  dernierePage = { adresse: adresseDUneListe(demandes), nom: NOMS_DES_LISTES[type] };
  // Un film et un titre sont masculins ; une série, non.
  const accorder = (mots) => (type !== 'serie' ? mots : mots.replace(/(connu|noté|récent)s/g, '$1es'));
  const compte = ({ films, series }) => (type === 'film' ? films : type === 'serie' ? series : films + series);

  const [texte, aideDuTexte] = champDeRecherche('recherche-liste', filtres.recherche);
  // Les pastilles appellent changer() : la fonction est déclarée plus bas (hissée).
  const forme = type === '' ? null : pastilles(type === 'film' ? 'Quel type de film' : 'Quel type de série', 'forme',
    [['', 'Tout'], ...Object.entries(FORMES[type])], filtres.forme, 'pastilles-type', changer);
  const genre = pastilles('Genre', 'genre', [['', 'Tous les genres'],
    ...etat.genres.filter((g) => compte(g) > 0).map((g) => [g.nom, g.nom])], filtres.genre, 'pastilles-genres', changer);
  const pays = menu([['', 'Tous les pays'], ...etat.pays.filter((p) => compte(p) >= OEUVRES_PAR_PAYS || p.nom === filtres.pays)
    .map((p) => [p.nom, `${p.nom} (${nombre(compte(p))})`])], filtres.pays);
  const [de, a] = [champDAnnee('liste-de', ANNEE_MIN, filtres.de), champDAnnee('liste-a', new Date().getFullYear(), filtres.a)];
  const notees = el('input', { type: 'checkbox', id: 'liste-notees' });
  notees.checked = filtres.notees === 'oui';
  // Sans choix, l'ordre va de soi : le plus proche quand on cherche, le plus connu sinon.
  const tri = pastilles('Trier par', 'tri', [['', accorder(TRIS.connues.nom)], ...['note', 'recentes', 'titre'].map((cle) => [cle, accorder(TRIS[cle].nom)])],
    ['connues', 'pertinence'].includes(filtres.tri) ? '' : filtres.tri, 'pastilles-tri', changer);
  const nomDuPremierTri = tri.groupe.querySelector('label');

  const compteur = el('p', { classe: 'compte-resultats', role: 'status', tabindex: '-1' });
  const recherche = el('p', { classe: 'recherche-dite', role: 'status' });
  const actifs = el('ul', { classe: 'filtres-actifs', role: 'list', 'aria-label': 'Filtres en cours' });
  const resultats = el('div', { classe: 'resultats' });
  // Trois boutons, toujours les mêmes mots ; chacun ouvre ses choix dessous, un seul à la fois. Ce qui est choisi se lit au-dessus des titres.
  const bouton = (cle, nom) => el('button', { type: 'button', classe: 'reglages-bouton', 'aria-expanded': 'false', 'aria-controls': `choix-${cle}`, texte: nom });
  const boutons = { genre: bouton('genre', 'Genre'), autres: bouton('autres', 'Autres filtres'), tri: bouton('tri', 'Trier') };
  const champDuTexte = el('div', { classe: 'champ champ-recherche' }, [el('label', { for: 'recherche-liste', texte: 'Chercher' }), texte, aideDuTexte]);
  const enCours = () => Object.keys(LECTURE).filter((cle) => filtres[cle] !== '');
  /** Les filtres, sans le texte cherché : lui se lit et s'efface dans son champ. */
  const choisis = () => enCours().filter((cle) => cle !== 'recherche');
  const reessayer = el('button', { type: 'button', classe: 'bouton', texte: 'Réessayer', ecouter: { click: async () => {
    await changer();
    // Le bouton est parti si la réponse est venue : le focus passe au nombre de titres.
    compteur.focus();
  } } });
  reessayer.hidden = true;

  /** Rien trouvé : quoi faire, et un bouton pour chaque façon d'en sortir. */
  function rienTrouve() {
    const [cherche, filtre] = [filtres.recherche !== '', choisis().length > 0];
    const ailleurs = cherche && type !== '';
    return el('div', { classe: 'salle-vide' }, [
      el('p', { texte: filtre ? 'Enlevez un filtre, ou cherchez un autre titre.' : 'Vérifiez l’orthographe, ou essayez le titre original.' }),
      el('div', { classe: 'salle-vide-sorties' }, [
        filtre ? el('button', { type: 'button', classe: 'bouton', texte: 'Enlever les filtres', ecouter: { click: () => retirer(...choisis()) } }) : null,
        ailleurs ? el('a', { classe: 'bouton', href: adresseDUneListe({ ...LISTE_VIDE, recherche: filtres.recherche }), texte: 'Chercher dans les films et les séries' }) : null,
        filtre || ailleurs ? null : el('button', { type: 'button', classe: 'bouton', texte: 'Voir tous les titres', ecouter: { click: () => retirer(...enCours()) } }),
      ]),
    ]);
  }

  function montrer(reponse) {
    const pour = filtres.recherche === '' ? '' : ` pour « ${filtres.recherche} »`;
    const cle = filtres.tri !== '' ? filtres.tri : filtres.recherche === '' ? 'connues' : 'pertinence';
    dire(nomDuPremierTri, accorder(TRIS[filtres.recherche === '' ? 'connues' : 'pertinence'].nom));
    // Au plus proche d'abord : cela va de soi quand on cherche, inutile de le dire.
    ditDuCompte = reponse.total === 0 ? `Rien trouvé${pour}.`
      : `${enOeuvres[type](reponse.total)}${pour}${cle === 'pertinence' ? '' : `, ${accorder(TRIS[cle].phrase)}`}`;
    dire(recherche, reponse.total === 0 ? '' : direLaCorrection(reponse));
    actifs.replaceChildren(...choisis().map((c) => el('li', {}, el('button', { type: 'button', classe: 'filtre-actif',
      'aria-label': `Enlever le filtre ${LECTURE[c](filtres[c], filtres)}`, texte: LECTURE[c](filtres[c], filtres), ecouter: { click: () => retirer(c) } }))));
    montrees = reponse.total === 0 ? [rienTrouve()]
      : [el('ul', { classe: 'grille', role: 'list' }, reponse.oeuvres.map((o) => el('li', {}, carteDeTitre(o)))),
        pagination(filtres, reponse)].filter((n) => n !== null);
    nePlusAttendre();
  }

  /** Ce que la dernière réponse a donné à voir : c'est ce qui revient si la suivante n'arrive pas. */
  let montrees = [];
  let ditDuCompte = '';
  let patience;
  /** Le serveur cherche : les œuvres pâlissent ; s'il tarde, la forme des cartes prend leur place. */
  function attendre() {
    clearTimeout(patience);
    resultats.classList.add('resultats-en-cours');
    patience = setTimeout(() => {
      resultats.classList.remove('resultats-en-cours');
      resultats.replaceChildren(squelettes(12));
      dire(compteur, 'Recherche en cours…');
    }, PATIENCE);
  }

  function nePlusAttendre() {
    clearTimeout(patience);
    resultats.classList.remove('resultats-en-cours');
    resultats.replaceChildren(...montrees);
    dire(compteur, ditDuCompte);
    reessayer.hidden = true;
  }

  function lireLesCommandes() {
    filtres = { ...filtres, recherche: nettoyerRecherche(texte.value), forme: forme?.value ?? '', genre: genre.value, pays: pays.value,
      de: lireAnnee(de), a: lireAnnee(a), notees: notees.checked ? 'oui' : '', tri: tri.value, page: '1' };
  }

  let numero = 0;
  let dernier = null;
  /** Demande les œuvres que disent les commandes. Une réponse que l'on n'attend plus ne s'affiche pas. */
  async function appliquer() {
    const avant = filtres;
    lireLesCommandes();
    const changes = Object.keys(filtres).filter((cle) => filtres[cle] !== avant[cle] && cle !== 'page');
    if (changes.length === 0 && avant.page === '1') {
      return;
    }
    numero += 1;
    const mien = numero;
    const demandees = filtres;
    attendre();
    let reponse;
    try {
      reponse = await demander('oeuvres', demandees);
    } catch (erreur) {
      if (mien === numero) {
        // Rien n'a changé à l'écran : la même demande doit pouvoir repartir.
        filtres = avant;
        nePlusAttendre();
        dire(compteur, `${(PANNES[erreur?.code] ?? PANNES.panne).dit}. Votre recherche n’a pas abouti.`);
        reessayer.hidden = false;
      }
      return;
    }
    if (mien !== numero || !resultats.isConnected || !enPlace()) {
      return;
    }
    montrer(reponse);
    // Hésiter entre deux genres, ou finir de taper un mot, ne fait qu'une étape dans l'historique.
    const seul = changes.length === 1 ? changes[0] : null;
    const adresse = adresseDUneListe(demandees);
    noterAdresse(adresse, seul !== null && seul === dernier && demandees[seul] !== '');
    dernier = seul;
    dernierePage = { adresse, nom: NOMS_DES_LISTES[type] };
    intituler(intitule());
  }

  function intitule() {
    return [NOMS_DES_LISTES[type], enCours().map((cle) => LECTURE[cle](filtres[cle], filtres)).join(', ')].filter((t) => t !== '').join(' : ');
  }

  let attente;
  function changer() {
    clearTimeout(attente);
    return appliquer();
  }

  function vider(cles) {
    const commandes = { recherche: texte, forme, genre, pays, de, a };
    for (const cle of cles) {
      if (cle === 'notees') {
        notees.checked = false;
      } else if (commandes[cle] !== null) {
        commandes[cle].value = '';
      }
    }
  }

  async function retirer(...cles) {
    vider(cles);
    await changer();
    // Le bouton qu'on vient d'activer n'existe plus : le focus passe au nombre de titres.
    compteur.focus();
  }

  texte.addEventListener('input', () => {
    clearTimeout(attente);
    attente = setTimeout(appliquer, REPIT);
  });
  for (const commande of [texte, pays, de, a, notees]) {
    commande.addEventListener('change', changer);
  }
  for (const entree of [de, a]) {
    entree.addEventListener('change', () => marquerAnnee(entree));
  }
  const sansEnvoi = { submit: (evenement) => {
    evenement.preventDefault();
    changer();
  } };
  // Entrée, ou « Rechercher » sur le clavier d'un téléphone : le clavier se referme, et l'on arrive aux résultats.
  const versLesResultats = { submit: async (evenement) => {
    evenement.preventDefault();
    await changer();
    if (compteur.isConnected) {
      compteur.focus();
    }
  } };
  const tiroir = (cle, contenu) => {
    const noeud = el('div', { classe: 'reglages-panneau entre-et-sort', id: `choix-${cle}` }, contenu);
    noeud.hidden = true;
    return noeud;
  };
  const panneaux = {
    genre: tiroir('genre', genre.groupe),
    autres: tiroir('autres', [
      forme?.groupe ?? null,
      el('div', { classe: 'reglages-champs' }, [
        champ('Pays', pays),
        el('fieldset', { classe: 'champ' }, [
          el('legend', { texte: 'Années' }),
          el('div', { classe: 'annees' }, [
            el('label', { classe: 'visuellement-cache', for: 'liste-de', texte: 'À partir de' }),
            de,
            el('span', { 'aria-hidden': 'true', texte: 'à' }),
            el('label', { classe: 'visuellement-cache', for: 'liste-a', texte: 'Jusqu’à' }),
            a,
          ]),
        ]),
        el('div', { classe: 'champ champ-case' }, [notees, el('label', { for: 'liste-notees', texte: 'Seulement avec une note' })]),
      ]),
    ]),
    tri: tiroir('tri', tri.groupe),
  };
  /** Ouvre les choix d'un bouton et ferme les autres ; `null` les ferme tous. */
  const ouvrir = (choisi) => {
    for (const cle of Object.keys(panneaux)) {
      panneaux[cle].hidden = cle !== choisi;
      direDeplie(boutons[cle], cle === choisi);
    }
  };
  for (const cle of Object.keys(panneaux)) {
    boutons[cle].addEventListener('click', () => ouvrir(panneaux[cle].hidden ? cle : null));
    panneaux[cle].addEventListener('keydown', (touche) => {
      if (touche.key === 'Escape') {
        ouvrir(null);
        boutons[cle].focus();
      }
    });
  }
  const reglages = el('form', { classe: 'reglages', 'aria-label': 'Filtrer et trier', ecouter: sansEnvoi }, [
    el('div', { classe: 'reglages-barre' }, Object.values(boutons)),
    ...Object.values(panneaux),
  ]);

  montrer(premiere);
  const noeud = el('div', { classe: 'catalogue' }, [
    el('div', { classe: 'catalogue-haut' }, [
      titreDeVue(NOMS_DES_LISTES[type]),
      el('form', { classe: 'catalogue-recherche', role: 'search', 'aria-label': `Chercher dans : ${NOMS_DES_LISTES[type]}`, ecouter: versLesResultats }, champDuTexte),
    ]),
    reglages,
    type === 'serie' && filtres.notees === '' ? avisDesSeries(etat) : null,
    el('section', { classe: 'catalogue-oeuvres', 'aria-labelledby': 'titre-oeuvres' }, [
      el('h2', { classe: 'visuellement-cache', id: 'titre-oeuvres', texte: 'Résultats' }),
      recherche,
      compteur,
      reessayer,
      actifs,
      resultats,
    ]),
    avisDEchantillon(etat),
  ]);
  return { titre: `${intitule()}${premiere.page === 1 ? '' : `, page ${premiere.page}`}`, noeud, repere: compteur, lien: LIENS[type] };
}

// ---------------------------------------------------------------------------------------------------------------
// La fiche

/** D'où l'on vient quand on ouvre une fiche : l'accueil, ou la dernière liste avec ses filtres. */
let dernierePage = null;

/** « Un film de … », « Une série créée par … » : chaque nom mène à tout ce qu'on a de cette personne. */
function signature(o) {
  if (o.par.length === 0) {
    return null;
  }
  const noms = o.par.map((nom) => el('a', { classe: 'lien', href: adresseDUneListe({ ...LISTE_VIDE, recherche: nom }), texte: nom }));
  return el('p', { classe: 'fiche-sous-titre' }, [
    o.type === 'film' ? 'Un film de ' : `Une série ${o.role === 'creation' ? 'créée' : 'réalisée'} par `,
    ...noms.flatMap((nom, i) => (i === 0 ? [nom] : [i === noms.length - 1 ? ' et ' : ', ', nom])),
  ]);
}

function duree([court, long], type) {
  const parEpisode = type === 'serie' ? ' par épisode' : '';
  return court === long ? `${court} min${parEpisode}` : `de ${court} à ${long} min${parEpisode}, selon les versions`;
}

function faitsDe(o) {
  const faits = [
    ['Genres', o.genres.length === 0 ? null : o.genres.join(', ')],
    ['Forme', o.formes.length === 0 ? null : o.formes.map((f) => FORMES[o.type][f]).filter((f) => f !== undefined).join(', ')],
    ['Pays', o.pays.length === 0 ? null : o.pays.join(', ')],
    ['Durée', o.minutes === null ? null : duree(o.minutes, o.type)],
    ['Saisons', o.saisons === null ? null : [String(o.saisons), ...o.episodes === null ? [] : [`, ${pluriel(o.episodes, 'épisode', 'épisodes')}`]]],
    ['Wikidata', [
      el('a', { classe: 'lien', href: `https://www.wikidata.org/wiki/${o.q}`, target: '_blank', rel: 'noopener noreferrer', referrerpolicy: 'no-referrer', texte: o.q }),
      el('span', { classe: 'aide', texte: ' (site extérieur : on peut y corriger ou compléter cette fiche)' }),
    ]],
  ];
  return el('dl', { classe: 'faits' }, faits.filter(([, valeur]) => valeur !== null && valeur !== '')
    .flatMap(([terme, valeur]) => [el('dt', { texte: terme }), el('dd', {}, valeur)]));
}

/** Le calcul de la note commune, écrit avec ses nombres ; sans note commune, pourquoi. */
function blocDeLaNote(s) {
  if (s.accord === null) {
    return s.note === null ? null : el('section', { classe: 'bloc', 'aria-labelledby': 'titre-note' }, [
      el('h2', { id: 'titre-note', texte: 'La note d’une seule source' }),
      el('p', { texte: `C’est celle du public de ${nomDeSource(s.comptees[0])}, qui ne dit pas combien de personnes ont voté.` }),
      el('p', {}, el('a', { classe: 'lien-seul', href: '#/methode', texte: 'Ce que cette note veut dire, et ne veut pas dire' })),
    ]);
  }
  const demie = s.comptees.find((x) => x.poids !== 1);
  return el('section', { classe: 'bloc', 'aria-labelledby': 'titre-note' }, [
    el('h2', { id: 'titre-note', texte: 'Le calcul de la note commune' }),
    el('p', { texte: demie === undefined ? `La moyenne simple de ${enSources(s.sources)}, une voix chacune :`
      : `La moyenne de ${enSources(s.sources)}. ${nomDeSource(demie)} n’y pèse que la moitié d’une voix, faute de dire combien de personnes ont voté :` }),
    el('p', { classe: 'calcul', texte: ecrireLaFormule(s) }),
    s.sansDate === 0 ? null : el('p', { classe: 'aide', texte: `Note fragile : ${s.sansDate === 1 ? '1 source' : `${s.sansDate} sources`} sur ${s.sources} `
      + `${s.sansDate === 1 ? 'est relevée' : 'sont relevées'} sans date. On ne sait pas si le chiffre est encore bon.` }),
    legendeDeLAccord(),
    el('p', {}, el('a', { classe: 'lien-seul', href: '#/methode', texte: 'Ce que cette note veut dire, et ne veut pas dire' })),
  ]);
}

/** L'œuvre n'a pas de note : la fiche le dit à la place de la note, et ce qu'il faudrait. */
const sansNote = (s) => el('div', { classe: 'verdict-texte sans-note' }, [
  el('p', { classe: 'accord-mot', texte: 'Pas assez de sources' }),
  el('p', { classe: 'aide', texte: s.sources === 0
    ? 'Aucune de nos sources n’a encore de score que l’on puisse ramener sur 100 pour cette œuvre.'
    : `Il faut au moins ${SOURCES_MIN} sources pour faire une note, et il n’y en a qu’une ici. On préfère ne rien inventer.` }),
  el('p', {}, el('a', { classe: 'lien-seul', href: '#/methode', texte: 'Pourquoi deux sources ?' })),
]);

/** D'où viennent ces relevés : de Wikidata, sauf ceux d'une source interrogée chez elle, qui portent son nom de code. */
function direDOu(releves) {
  const directes = Object.keys(MENTIONS).filter((code) => releves.some((r) => r.par === code));
  const dit = `${directes.map((code) => MENTIONS[code].nom).join(' et ')} : relevé auprès de son service.`;
  if (directes.length === 0) {
    return 'D’après Wikidata (domaine public, CC0).';
  }
  return releves.every((r) => directes.includes(r.par)) ? dit : `${dit} Le reste : d’après Wikidata (domaine public, CC0).`;
}

/** Ce que la licence de TVmaze demande près de sa note : la citer, avec un lien vers sa fiche, sa licence, et ce qu'on y a changé. */
function creditTvmaze(releves) {
  const sien = releves.find((r) => r.par === 'tvmaze' && r.fiche !== undefined);
  return sien === undefined ? null : el('p', { classe: 'aide' }, ['Note TVmaze : ', lienDehors(`${TVMAZE}shows/${sien.fiche}`, 'la fiche de cette série sur TVmaze'),
    ', sous licence ', lienDehors(LICENCE_TVMAZE, 'CC BY-SA 4.0'), ' ; ramenée sur 100 par ce site.']);
}

function blocDesSources(s, releve, comptees) {
  const tous = [...s.comptees, ...s.aPart, ...s.autres];
  if (tous.length === 0) {
    return null;
  }
  const enClair = (liste) => el('ul', { classe: 'sources', role: 'list' }, liste.map((x) => el('li', { classe: 'source' }, [
    el('span', { classe: 'source-nom', texte: nomDeSource(x) }),
    el('span', { classe: 'source-valeur', texte: x.note }),
    el('span', { classe: 'source-detail', texte: MOTIFS[x.motif] }),
  ])));
  return el('section', { classe: 'bloc', 'aria-labelledby': 'titre-sources' }, [
    el('h2', { id: 'titre-sources', texte: 'Qui a donné quoi' }),
    comptees,
    s.aPart.length === 0 ? null : el('div', { classe: 'sources-autres sources-a-part' }, [el('h3', { texte: 'À part de la moyenne' }), enClair(s.aPart)]),
    s.autres.length === 0 ? null : el('div', { classe: 'sources-autres' }, [
      el('h3', { texte: 'À lire aussi, sans compter dans la note' }), enClair(s.autres)]),
    creditTvmaze(tous),
    el('p', { classe: 'aide', texte: [direDOu(tous), releve, 'Les notes ont pu changer depuis.'].filter((x) => x !== null).join(' ') }),
  ]);
}

async function vueTitre({ fil }, q) {
  const [etat, o] = await Promise.all([etatDuCatalogue(), demander(`oeuvres/${q}`)]);
  const s = synthese(o.scores);
  const retour = dernierePage ?? { adresse: adresseDUneListe({ ...LISTE_VIDE, type: o.type }), nom: NOMS_DES_LISTES[o.type] };
  const comptees = s.comptees.length === 0 ? null : lignesDesSources(s.comptees);
  const regle = s.note === null ? null : regleDe(s);
  if (regle !== null) {
    relier(regle, comptees.querySelectorAll('.source'));
  }
  const original = originalDe(o);
  const noeud = el('div', { classe: `fiche ${couleursDe(o)}` }, [
    el('section', { classe: 'fiche-tete' }, [
      fil(retour.adresse, retour.nom),
      el('div', { classe: 'fiche-affiche' }, [affiche(o), alternativeDAffiche(o)]),
      el('div', { classe: 'fiche-infos' }, [
        el('h1', { classe: 'titre-vue', tabindex: '-1', dir: 'auto', texte: o.titre }),
        original === null ? null : el('p', { classe: 'fiche-original', dir: 'auto', texte: original }),
        el('p', { classe: 'fiche-surtitre', texte: [typeEnClair(o), datesDe(o), ...o.pays.slice(0, 2)].join(', ') }),
        signature(o),
      ]),
      el('div', { classe: 'fiche-note' }, s.note === null ? sansNote(s) : [verdict(s), regle]),
    ]),
    el('div', { classe: 'fiche-colonnes' }, [
      blocDesSources(s, direLeReleve(etat), comptees),
      el('div', { classe: 'fiche-cote' }, [
        blocDeLaNote(s),
        el('section', { classe: 'bloc', 'aria-labelledby': 'titre-faits' }, [el('h2', { id: 'titre-faits', texte: 'L’œuvre' }), faitsDe(o)]),
      ]),
    ]),
  ]);
  return { titre: o.titre, noeud, lien: LIENS[o.type] };
}

// ---------------------------------------------------------------------------------------------------------------
// Le barème

/** Ce que les sources interrogées chez elles demandent d'écrire sur le site ; null tant qu'aucune ne s'y montre. */
export function blocDesMentions(reglages = REGLAGES) {
  const montrees = ouvertes('montrer', reglages).map((code) => MENTIONS[code]);
  return montrees.length === 0 ? null : el('section', { classe: 'bloc', 'aria-labelledby': 'titre-mentions' }, [
    el('h2', { id: 'titre-mentions', texte: 'Les sources qui demandent à être citées' }),
    ...montrees.flatMap((mention) => (mention === MENTIONS.tvmaze ? [el('p', {}, [`${mention.texte} `, lienDehors(TVMAZE, 'TVmaze.com'), ' · ',
      lienDehors(LICENCE_TVMAZE, 'la licence')]), el('p', { texte: 'Les notes communes qui comptent TVmaze en découlent : elles se partagent sous la même licence, CC BY-SA 4.0.' })]
      : [mention.logo ? el('p', { classe: 'logo-tmdb', 'aria-hidden': 'true' }) : null, el('p', { texte: `${mention.nom} : « ${mention.texte} »` })]))
      .filter((x) => x !== null),
    el('p', { texte: 'Quand une note commune les compte, elle est la nôtre : aucune de ces sources ne l’a calculée ni approuvée.' }),
  ]);
}

async function vueMethode() {
  const etat = await etatDuCatalogue();
  const releve = direLeReleve(etat);
  const etape = (titre, contenu) => el('section', { classe: 'bloc etape' }, [el('h2', { texte: titre }),
    ...contenu.map((c) => (typeof c === 'string' ? el('p', { texte: c }) : c))]);
  // Le calcul montré : deux notes de deux échelles, ramenées sur la même règle, puis leur moyenne. Les nombres sortent du calcul du site.
  const montre = synthese([['Q1822317', '4.5/5', '4,5 sur 5'], ['Q105584', '9.2/10', '9,2 sur 10']].map(([par, note, dit]) => ({ par, note, dit, source: null,
    methode: null, nombre: null, date: null })));
  const figure = (valeurs, phrase) => el('div', { classe: 'figure' }, [el('p', { classe: 'figure-phrase', texte: phrase }),
    echelle(valeurs, valeurs.length === 1 ? valeurs[0] : montre.note)]);
  // Un exemple refait avec le vrai calcul du site : il ne peut pas en dire un autre.
  const exemple = [['Q150248', '96/100'], ['Q105584', '9.4/10'], ['Q1822317', '4/5']].map(([par, note]) => ({ par, note, source: null,
    methode: null, nombre: null, date: null }));
  const s = synthese(exemple);
  const avecTvmaze = synthese([exemple[0], exemple[2], { ...exemple[0], par: 'tvmaze', note: '8.2/10' }]);
  const conversions = [['8,2 sur 10', '8,2/10'], ['3,5 sur 5', '3,5/5'], ['74 sur 100', '74/100']]
    .map(([dit, note]) => chiffre(dit, String(versCent({ par: 'Q31165', note }).valeur)));
  const noeud = el('div', { classe: 'methode' }, [
    el('div', { classe: 'methode-tete' }, [
      titreDeVue('Une note, et d’où elle sort'),
      el('p', { classe: 'chapeau', texte: `${SITE.nom} n’écrit pas de critiques : ce site réunit des notes déjà données ailleurs. Voici où il les `
        + 'prend, comment il en fait une seule, et ce qu’il ne faut pas lui faire dire.' }),
    ]),
    el('section', { classe: 'demonstration', 'aria-label': 'Le calcul, pas à pas' }, [
      ...[...montre.comptees].reverse().map((x) => figure([x.valeur], `« ${x.dit} » devient ${x.valeur} sur 100.`)),
      figure(montre.comptees.map((x) => x.valeur), `La moyenne des deux : ${ecrireLaFormule(montre)}.`),
    ]),
    el('div', { classe: 'etapes' }, [
      etape('D’où viennent les données', [
        el('p', {}, ['Le catalogue vient de ', lienDehors('https://www.wikidata.org/wiki/Q2013', 'Wikidata'), ', la base de données libre des projets Wikimédia, versée au domaine public '
          + '(licence CC0) : les titres, les années, les pays, les genres, et les notes que ses contributeurs y ont relevées. Aucune page '
          + 'd’un site de critiques n’est copiée. Wikidata n’a pas vérifié ni approuvé ce site.']),
        el('p', {}, ['Wikidata a très peu de notes de séries. Elles viennent donc surtout de ', lienDehors(TVMAZE, 'TVmaze'), ', un site où le public note '
          + 'les séries, par le service ouvert qu’il propose et sous sa licence, ', lienDehors(LICENCE_TVMAZE, 'CC BY-SA 4.0'), '. On n’en prend que la '
          + 'note ; les séries les plus connues d’abord, les autres au fil des passages.']),
        el('p', {}, ['« Ce qu’en dit la presse », sur les fiches les plus connues, est un extrait de l’article de Wikipédia en français ou, à défaut, en anglais, repris sous sa licence, ',
          lienDehors(LICENCE_TVMAZE, 'CC BY-SA 4.0'), '. Il n’entre dans aucune note, et Wikipédia n’a ni vérifié ni approuvé ce site.']),
        el('dl', { classe: 'chiffres' }, [chiffre('Œuvres', nombre(etat.films + etat.series)), chiffre('Avec un score', nombre(etat.avecScore)),
          chiffre('Avec une note', nombre(etat.avecNote))]),
        etat.sources.length === 0 ? null : el('p', { texte: `Les sources les plus présentes : ${etat.sources.slice(0, 6)
          .map((x) => `${x.nom} (${nombre(x.oeuvres)})`).join(', ')}.` }),
        releve === null ? null : el('p', { texte: releve }),
      ].filter((x) => x !== null)),
      etape('Une même échelle pour tout le monde', [
        'Chaque source note à sa façon. On ramène tout sur 100, par une simple règle de trois :',
        el('dl', { classe: 'chiffres' }, conversions),
        'Ce qui n’est pas une moyenne de notes se lit sur la fiche, mais ne compte pas : un pourcentage d’avis favorables (90 % de gens qui '
        + 'ont « plutôt aimé » ne font pas 90 sur 100), une lettre, une mention.',
      ]),
      etape('La note commune : une voix par source', [
        'On fait la moyenne simple des sources, sans en favoriser aucune. Le calcul est écrit sur chaque fiche :',
        el('p', { classe: 'formule', texte: ecrireLaFormule(s) }),
        'Seuls les sites et les publications ont une voix. L’avis d’un critique seul se lit sur la fiche, sans compter : les sites qui '
        + 'rassemblent la presse le comptent déjà.',
        'TVmaze fait exception. Elle ne dit pas combien de personnes ont voté : on ignore si une note y tient à trois avis ou à trois mille. Par '
        + 'prudence, elle ne pèse que la moitié d’une voix :',
        el('p', { classe: 'formule', texte: ecrireLaFormule(avecTvmaze) }),
        `Il faut au moins ${SOURCES_MIN} sources ; sinon, la fiche dit « pas assez de sources ». Une source ne parle qu’une fois, par son relevé `
        + `le plus récent, et une note faite de moins de ${AVIS_MIN} avis ne compte pas.`,
        'Une exception, pour les séries : quand TVmaze est la seule à en parler, on montre sa note, avec la mention « 1 source ». Ce n’est pas une note '
        + 'commune, et l’on ne dit rien de l’accord des avis.',
      ]),
      etape('D’accord, ou pas ?', [
        'Une même note de 70 peut cacher deux histoires : tout le monde a trouvé cela correct, ou la moitié a adoré et l’autre détesté. On '
        + 'regarde donc l’écart entre la source la plus sévère et la plus généreuse :',
        el('ul', { classe: 'accord-paliers', role: 'list' }, [
          ['accord', '.'], ['nuance', '.'], ['desaccord', ', et la note seule ne suffit pas.'],
        ].map(([code, fin]) => el('li', {}, [el('strong', { texte: MOTS_DE_L_ACCORD[code] }), ` : ${SEUILS_EN_CLAIR[code]}${fin}`]))),
      ]),
      etape('Ce que la note commune ne dit pas', [
        el('ul', { classe: 'limites' }, [
          'Elle ne dit pas si l’œuvre vous plaira : elle résume ce que d’autres en ont pensé.',
          'La presse et le public ne notent pas pareil ; la fiche dit qui parle quand on le sait.',
          'Wikidata est surtout rempli pour les films connus et le cinéma américain. La plupart des notes de séries tiennent à TVmaze seule. Une œuvre sans note n’est pas une mauvaise œuvre.',
          '« Les plus connus » veut dire : présents dans le plus de pages de Wikipédia et des autres projets Wikimédia, toutes langues confondues. Pour une '
          + 'série, on regarde aussi si elle est entrée tôt ou tard dans la base TMDB, parmi celles de la même année. C’est un repère, pas une '
          + 'audience : une œuvre peu vue y monte parfois.',
          'Les relevés datent parfois de plusieurs années. La fiche donne la date quand Wikidata la donne ; sinon, elle dit la note fragile.',
          'Une erreur dans Wikidata se retrouve ici : le lien de chaque fiche permet de la corriger à la source.',
        ].map((texte) => el('li', { texte }))),
      ]),
    ]),
    blocDesMentions(),
    el('section', { classe: 'bloc', 'aria-labelledby': 'titre-demonstration' }, [
      el('h2', { id: 'titre-demonstration', texte: 'Et pour écrire sa propre critique ?' }),
      SOURCE_DES_CRITIQUES !== 'demonstration' ? el('p', { texte: 'Ouvrez la fiche d’un film ou d’une série : on y lit les critiques des membres, et l’on y écrit la '
        + 'sienne avec un compte. Elles ne comptent pas dans la note commune, qui ne réunit que des sources extérieures.' })
        : el('p', {}, ['Le site en a une démonstration, avec des critiques inventées pour l’exemple ; elles ne comptent dans aucune note d’ici. ',
        el('a', { classe: 'lien', href: '#/demonstration', texte: 'Voir la démonstration' })]),
    ]),
  ]);
  return { titre: 'D’où viennent les notes', noeud, lien: 'methode' };
}

/**
 * Les vues de l'agrégateur, prêtes pour le routeur. `outils` : ce que la page prête (noterAdresse, allerA, intituler, fil,
 * enPlace, recommencer) ; `introuvable` : la vue d'une adresse qui ne mène nulle part.
 */
export function creerVues(outils, introuvable) {
  const pretes = { accueil: vueAccueil, liste: vueListe, titre: vueTitre, methode: vueMethode };
  return Object.freeze(Object.fromEntries(Object.entries(pretes).map(([nom, vue]) => [nom,
    avecLeServeur((...demande) => vue(outils, ...demande), introuvable, outils.recommencer)])));
}
