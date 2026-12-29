// La seule couche d'accès aux données du site : la page ne lit et n'écrit qu'à travers elle.
//
// Aujourd'hui, la source « démonstration » : le catalogue et les critiques d'exemple sont chargés avec la page, et
// les critiques saisies vivent dans la mémoire de la page (rien n'est enregistré, tout disparaît au rechargement).
// Il n'y a ni connexion, ni compte réel, ni mot de passe : la personne qui écrit est « vous (démonstration) ».
//
// La source « langage » parle au backend écrit dans le langage du projet, comme le dit CONTRAT.md : les mêmes fonctions, toutes
// asynchrones pour cette raison, et celles des comptes. Elle est éteinte (SOURCE_DES_CRITIQUES, reglages.js).

import { CATALOGUE } from './catalogue.js';
import { EXEMPLES } from './exemples.js';
import { qDeUuid, uuidDeQ } from './references.js';
import { CRITERES, POINTS, cleDuLangage, controlerTexte, fauteDeSaison, longueur, validerCorpsCritique, validerCritique } from './regles.js';
import { ErreurDuLangage, estUnCourriel, estUneReference, ouvrirLeLangage } from './reseau.js';

/** Le compte fictif de la personne qui essaie la démonstration. Aucun identifiant réel, aucun secret. */
export const VISITEUR = Object.freeze({ id: 'visiteur-demo', nom: 'vous (démonstration)' });

// L'identifiant d'une critique entre dans une adresse et dans l'id d'un élément : des lettres, des chiffres, « - » et « _ ».
const IDENTIFIANT_DE_CRITIQUE = /^[A-Za-z0-9_-]{1,64}$/;

/** Les critiques dont l'identifiant est bien formé : une critique abîmée s'écarte seule, pas la fiche entière. */
function bienFormees(critiques) {
  const gardees = critiques.filter(({ id }) => typeof id === 'string' && IDENTIFIANT_DE_CRITIQUE.test(id));
  const n = critiques.length - gardees.length;
  if (n > 0) {
    console.error(`${n} ${n === 1 ? 'critique écartée' : 'critiques écartées'} : identifiant mal formé.`);
  }
  return gardees;
}

function copie(valeur) {
  return structuredClone(valeur);
}

function refus(champ, message) {
  return { ok: false, erreurs: [{ champ, message }] };
}

/**
 * Crée une source de données.
 *   mode « demonstration » (par défaut) : en mémoire, pour cette page seulement ;
 *   mode « langage » : le serveur de CONTRAT.md (creerSourceDuLangage).
 * `horloge` et `langage` (le guichet de reseau.js) sont remplaçables pour les essais.
 */
export function creerSource({ mode = 'demonstration', catalogue = CATALOGUE, exemples = EXEMPLES,
  horloge = () => new Date(), langage } = {}) {
  if (mode === 'langage') {
    return creerSourceDuLangage(langage ?? ouvrirLeLangage(), horloge);
  }
  if (mode !== 'demonstration') {
    throw new Error(`Mode de source inconnu : ${String(mode)}.`);
  }

  const oeuvres = new Map(catalogue.map((o) => [o.id, o]));
  const critiques = bienFormees(exemples).map((c) => copie(c));
  let compteur = 0;

  function critiqueDe(compte, oeuvre) {
    return critiques.find((c) => c.auteur === compte && c.oeuvre === oeuvre) ?? null;
  }

  return Object.freeze({
    mode,

    /** Une démonstration : la page le dit à l'écran. */
    estUneDemonstration: true,

    async listerOeuvres() {
      return catalogue.map((o) => copie(o));
    },

    async lireOeuvre(id) {
      const o = oeuvres.get(id);
      return o === undefined ? null : copie(o);
    },

    /** Toutes les critiques, ou celles d'une œuvre. */
    async listerCritiques({ oeuvre } = {}) {
      const choisies = oeuvre === undefined ? critiques : critiques.filter((c) => c.oeuvre === oeuvre);
      return choisies.map((c) => copie(c));
    },

    /** Les critiques d'une œuvre : { critiques, complete } ; ici, elles y sont toujours toutes. */
    async critiquesDe(oeuvre) {
      return { critiques: critiques.filter((c) => c.oeuvre === oeuvre).map((c) => copie(c)), complete: true };
    },

    /** Celles du compte courant, sous la même forme. */
    async mesCritiques() {
      return { critiques: critiques.filter((c) => c.auteur === VISITEUR.id).map((c) => copie(c)), complete: true };
    },

    /** Qui écrit : toujours le visiteur fictif de la démonstration (il n'y a pas de connexion). */
    async compteCourant() {
      return copie(VISITEUR);
    },

    /** La critique du compte courant sur une œuvre, ou null. */
    async maCritique(oeuvre) {
      const c = critiqueDe(VISITEUR.id, oeuvre);
      return c === null ? null : copie(c);
    },

    /**
     * Crée la critique du compte courant sur une œuvre, ou la remplace s'il en a déjà une (une seule critique par
     * compte et par œuvre). Rend { ok: true, critique, creee } ou { ok: false, erreurs }.
     */
    async enregistrerCritique(oeuvre, saisie) {
      if (!oeuvres.has(oeuvre)) {
        return refus('oeuvre', 'Cette œuvre n’est pas dans le catalogue.');
      }
      const controle = validerCritique(saisie, oeuvres.get(oeuvre).saisons ?? 0);
      if (!controle.ok) {
        return controle;
      }
      const maintenant = horloge().toISOString();
      const existante = critiqueDe(VISITEUR.id, oeuvre);
      if (existante !== null) {
        Object.assign(existante, controle.valeur, { modifieeLe: maintenant });
        return { ok: true, critique: copie(existante), creee: false };
      }
      compteur += 1;
      const nouvelle = {
        id: `locale-${compteur}`, oeuvre, auteur: VISITEUR.id, exemple: false, date: maintenant, modifieeLe: null,
        ...controle.valeur,
      };
      critiques.push(nouvelle);
      return { ok: true, critique: copie(nouvelle), creee: true };
    },

    /** Supprime une critique : seulement celle du compte courant. Rend { ok: true } ou { ok: false, erreurs }. */
    async supprimerCritique(id) {
      const rang = critiques.findIndex((c) => c.id === id);
      if (rang === -1) {
        return refus('critique', 'Cette critique n’existe pas.');
      }
      if (critiques[rang].auteur !== VISITEUR.id) {
        return refus('critique', 'Seul l’auteur d’une critique peut la supprimer.');
      }
      critiques.splice(rang, 1);
      return { ok: true };
    },
  });
}

/**
 * Le corps JSON qu'attendra la route `POST /critiques` de backend/critiques.lg : ses clés exactement, rien de
 * plus (l'hôte refuse une clé inconnue, en double ou absente). `oeuvre` est la référence (uuid) de l'œuvre dans
 * la base ; un film (sans saison) et un critère sans avis s'écrivent 0, un pour ou un contre absent un texte vide,
 * faute de champ facultatif dans le langage.
 * Le corps passe par validerCorpsCritique, le contrôle même que refera le serveur, avant d'être rendu : une valeur
 * qui n'est pas sortie de validerCritique lève une RangeError au lieu de donner un corps que le serveur refuserait.
 */
export function corpsPourLeLangage(oeuvre, valeur) {
  const corps = { oeuvre, saison: valeur.saison === null ? 0 : valeur.saison, note: valeur.note };
  for (const { cle } of CRITERES) {
    const v = valeur.criteres[cle];
    corps[cleDuLangage(cle)] = v === null ? 0 : v;
  }
  for (const { cle } of POINTS) {
    corps[cle] = valeur[cle] ?? '';
  }
  corps.texte = valeur.texte;
  corps.divulgache = valeur.divulgache;
  const controle = validerCorpsCritique(corps);
  if (!controle.ok) {
    const fautes = controle.erreurs.map((e) => e.message).join(' ');
    throw new RangeError(`Corps refusé par les règles du serveur : ${fautes}`);
  }
  return controle.corps;
}

// ---------------------------------------------------------------------------------------------------------------
// La source « langage ». Une œuvre y a pour identifiant son numéro Wikidata (« Q24815 »), un compte et une critique leur uuid.
//
// Une lecture qui échoue lève l'ErreurDuLangage de reseau.js ; une écriture rend { ok: false, code, erreurs }, à montrer telle quelle.
// Tout ce qui est reçu repasse par regles.js : l'hôte ne refait pas toutes ses règles, et un envoi fait hors de la page les ignore.

/** Le plus de pages lues pour une liste : 200 lignes. Au-delà, la liste est incomplète, et cela se dit. */
export const PAGES_MAX = 10;
/** De même pour la table des œuvres, que la page lit une fois : 400 lignes, de quoi tenir l'échantillon du catalogue. */
export const PAGES_DES_OEUVRES = 20;

const MESSAGES = Object.freeze({
  refusee: 'Le site a refusé la demande : une valeur est hors de ses bornes.',
  connexion: 'Votre session est finie, ou n’est pas ouverte : reconnectez-vous.',
  acces: 'Le site a refusé, sans dire pourquoi. Réessayez, ou reconnectez-vous.',
  introuvable: 'Il n’y a rien à cette adresse.',
  lente: 'La demande a mis trop de temps à arriver : réessayez.',
  trop: 'Trop de demandes pour le moment : réessayez plus tard.',
  indisponible: 'Le site est momentanément indisponible : réessayez.',
  'non-servie': 'Le site ne sert pas cette demande.',
  incertain: 'La réponse du site s’est perdue : la demande a peut-être abouti. Vérifiez avant de recommencer.',
  incomplet: 'Il y a trop de lignes pour les lire toutes.',
  panne: 'Le site ne répond pas : réessayez.',
  identifiants: 'Adresse ou mot de passe refusés.',
  'inscriptions-fermees': 'Les inscriptions sont fermées.',
  doublon: 'Vous avez déjà une critique sur cette œuvre.',
  'oeuvre-absente': 'Cette œuvre n’est pas dans le catalogue.',
  'critique-absente': 'Cette critique n’existe pas, ou n’est pas la vôtre.',
  'critique-refusee': 'Le site a refusé cette critique : vous en avez peut-être déjà une sur cette œuvre. Sinon, reconnectez-vous.',
  'pseudo-refuse': 'Ce pseudo n’a pas pu être enregistré. Essayez-en un autre, ou gardez celui que vous avez déjà.',
  'profil-existant': 'Votre compte a déjà un pseudo.',
});

/** Un refus : un code pour la page, un message pour la personne. */
function echec(code, champ = 'serveur', plus = {}) {
  return { ok: false, code, erreurs: [{ champ, message: MESSAGES[code] ?? MESSAGES.panne }], ...plus };
}

/** Vrai pour une lecture que le serveur des critiques n'a pas su donner ; son `code` dit pourquoi. Toute autre erreur est une faute de la page. */
export const estUnePanneDuServeur = (erreur) => erreur instanceof ErreurDuLangage;

/** Rend le résultat d'une écriture ; une panne du serveur devient un refus lisible, une faute de la page reste une erreur. */
async function enClair(action, codes = {}) {
  try {
    return await action();
  } catch (erreur) {
    if (!(erreur instanceof ErreurDuLangage)) {
      throw erreur;
    }
    return echec(erreur.incertain ? 'incertain' : codes[erreur.code] ?? erreur.code);
  }
}

/** Dit combien de lignes reçues sont écartées ; jamais ce qu'elles contiennent. */
function direLesEcartees(n) {
  if (n > 0) {
    console.error(`${n} ${n === 1 ? 'ligne reçue écartée' : 'lignes reçues écartées'} : hors des règles.`);
  }
}

/** Vrai pour un texte déjà sous sa forme gardée, sans caractère refusé : un texte reçu n'est pas corrigé en silence. */
function texteSain(t) {
  const { valeur, faute } = controlerTexte(t);
  return faute === null && valeur === t;
}

/** Une ligne `Oeuvre` sous la forme du catalogue de la page ; null si elle est hors des règles. */
function oeuvreDuLangage(ligne) {
  const q = qDeUuid(ligne.id);
  const textes = [ligne.titre, ligne.titre_original, ligne.auteurs, ligne.pays, ligne.genres, ligne.resume];
  if (q === null || (ligne.wikidata !== '' && ligne.wikidata !== q) || ligne.serie !== (ligne.saisons > 0) || !textes.every(texteSain)) {
    return null;
  }
  const enListe = (t) => (t === '' ? [] : t.split(', '));
  const ouRien = (n) => (n === 0 ? null : n);
  // La table n'a ni la transcription, ni le nombre d'épisodes, ni « réalisation » ou « création » (CONTRAT.md).
  return { id: q, type: ligne.serie ? 'serie' : 'film', titre: ligne.titre, titreOriginal: ligne.titre_original, transcription: '',
    annee: ligne.annee, anneeFin: ouRien(ligne.annee_fin), role: ligne.serie ? 'creation' : 'realisation', auteurs: enListe(ligne.auteurs),
    pays: enListe(ligne.pays), duree: ouRien(ligne.duree), saisons: ouRien(ligne.saisons), episodes: null, genres: enListe(ligne.genres),
    wikidata: q, resume: ligne.resume };
}

/** Une ligne `Critique` sous la forme de la page ; null si elle est hors des règles, ou d'une œuvre que `oeuvres` n'a pas. */
function critiqueDuLangage(ligne, oeuvres) {
  const { id, auteur, posee, modifiee, ...corps } = ligne;
  const enDate = (secondes) => new Date(1000 * secondes).toISOString();
  const oeuvre = oeuvres.get(qDeUuid(ligne.oeuvre));
  const controle = validerCorpsCritique(corps);
  if (oeuvre === undefined || !controle.ok) {
    return null;
  }
  const lu = controle.corps;
  const saison = lu.saison === 0 ? null : lu.saison;
  if (fauteDeSaison(saison, oeuvre.saisons ?? 0) !== null) {
    return null;
  }
  return { id, oeuvre: oeuvre.id, auteur, exemple: false, date: enDate(posee), modifieeLe: modifiee === 0 ? null : enDate(modifiee),
    saison, note: lu.note,
    criteres: Object.fromEntries(CRITERES.map(({ cle }) => [cle, lu[cleDuLangage(cle)] === 0 ? null : lu[cleDuLangage(cle)]])),
    pour: lu.pour === '' ? null : lu.pour, contre: lu.contre === '' ? null : lu.contre, texte: lu.texte, divulgache: lu.divulgache };
}

function fautesDuCompte(courriel, motDePasse) {
  const erreurs = [];
  if (!estUnCourriel(courriel)) {
    erreurs.push({ champ: 'courriel', message: 'Il faut une adresse complète, avec un @, sans accent ni espace.' });
  }
  const taille = typeof motDePasse === 'string' ? longueur(motDePasse.normalize('NFC')) : 0;
  if (taille < 15 || taille > 200) {
    erreurs.push({ champ: 'motDePasse', message: taille < 15
      ? 'Ce mot de passe est trop court : il faut 15 caractères au moins.' : 'Ce mot de passe est trop long : 200 caractères au plus.' });
  }
  return erreurs;
}

function creerSourceDuLangage(langage, horloge) {
  /** Toutes les lignes d'une lecture, page après page : { lignes, complete }. Jamais plus de `pages` demandes. */
  async function lireTout(route, { id, convertir, pages = PAGES_MAX }) {
    const lignes = new Map();
    let ecartees = 0;
    let apres;
    for (let page = 0; page < pages && apres !== null; page += 1) {
      const lue = await langage.appeler(route, { id, apres });
      ecartees += lue.ecartees;
      for (const ligne of lue.lignes) {
        const convertie = convertir(ligne);
        if (convertie === null) {
          ecartees += 1;
        } else {
          lignes.set(ligne.id, convertie);
        }
      }
      apres = lue.suite;
    }
    direLesEcartees(ecartees);
    return { lignes: [...lignes.values()], complete: apres === null };
  }

  // Le catalogue ne change pas pendant qu'on lit : une seule lecture par page ouverte. Un échec ne se garde pas.
  let gardees = null;
  function lesOeuvres() {
    gardees ??= lireTout('GET /oeuvres', { convertir: oeuvreDuLangage, pages: PAGES_DES_OEUVRES }).then(({ lignes, complete }) => {
      if (!complete) {
        throw new ErreurDuLangage('incomplet');
      }
      return new Map(lignes.map((o) => [o.id, o]));
    }).catch((erreur) => {
      gardees = null;
      throw erreur;
    });
    return gardees;
  }

  async function lireLesCritiques(route, id, garder = () => true) {
    const oeuvres = await lesOeuvres();
    return lireTout(route, { id, convertir: (ligne) => (garder(ligne) ? critiqueDuLangage(ligne, oeuvres) : null) });
  }

  /** Les critiques du compte connecté. Deux auteurs dans la réponse, et elle ne se croit pas. */
  async function lesMiennes() {
    const lues = await lireLesCritiques('GET /moi/critiques');
    if (new Set(lues.lignes.map((c) => c.auteur)).size > 1) {
      throw new ErreurDuLangage('panne');
    }
    return lues;
  }

  async function maCritique(oeuvre) {
    const { lignes, complete } = await lesMiennes();
    const mienne = lignes.find((c) => c.oeuvre === oeuvre) ?? null;
    if (mienne === null && !complete) {
      throw new ErreurDuLangage('incomplet');
    }
    return mienne;
  }

  /** Relire après un refus muet ou une réponse perdue : { sue, mienne } ; `sue` est faux si la relecture échoue aussi. */
  async function relire(oeuvre) {
    try {
      return { sue: true, mienne: await maCritique(oeuvre) };
    } catch (erreur) {
      if (!(erreur instanceof ErreurDuLangage)) {
        throw erreur;
      }
      return { sue: false, mienne: null };
    }
  }

  const memeContenu = (a, b) => JSON.stringify(corpsPourLeLangage(uuidDeQ('Q1'), a)) === JSON.stringify(corpsPourLeLangage(uuidDeQ('Q1'), b));

  async function creer(oeuvre, valeur) {
    try {
      const id = await langage.appeler('POST /critiques', { corps: corpsPourLeLangage(uuidDeQ(oeuvre), valeur) });
      // La base pose la date et l'auteur : la page les relira. D'ici là, l'heure est celle de la page.
      return { ok: true, creee: true, critique: { id, oeuvre, auteur: null, exemple: false, date: horloge().toISOString(), modifieeLe: null, ...valeur } };
    } catch (erreur) {
      if (!(erreur instanceof ErreurDuLangage) || (erreur.code !== 'acces' && !erreur.incertain)) {
        throw erreur;
      }
      // Un seul 403 pour une seconde critique, une œuvre absente et un jeton périmé : seule une relecture les sépare.
      const { sue, mienne } = await relire(oeuvre);
      if (mienne !== null) {
        return erreur.incertain && memeContenu(mienne, valeur) ? { ok: true, creee: true, critique: mienne } : echec('doublon', 'oeuvre', { critique: mienne });
      }
      if (erreur.incertain) {
        return echec(sue ? 'panne' : 'incertain');
      }
      gardees = null;
      const catalogue = await lesOeuvres().catch(() => null);
      if (catalogue !== null && !catalogue.has(oeuvre)) {
        return echec('oeuvre-absente', 'oeuvre');
      }
      return echec(sue ? 'acces' : 'critique-refusee');
    }
  }

  /** Change une critique du compte : son œuvre, son auteur et sa date de création restent. */
  async function modifier(ancienne, valeur) {
    const { oeuvre, ...corps } = corpsPourLeLangage(uuidDeQ(ancienne.oeuvre), valeur);
    try {
      await langage.appeler('PATCH /critiques/:id', { id: ancienne.id, corps });
      // La base pose la date de la modification : la page la relira. D'ici là, l'heure est celle de la page.
      return { ok: true, creee: false, critique: { ...ancienne, ...valeur, modifieeLe: horloge().toISOString() } };
    } catch (erreur) {
      if (erreur instanceof ErreurDuLangage && erreur.code === 'introuvable') {
        // Supprimée entre-temps, dans un autre onglet : il n'y a plus rien à remplacer.
        return creer(ancienne.oeuvre, valeur);
      }
      if (!(erreur instanceof ErreurDuLangage) || !erreur.incertain) {
        throw erreur;
      }
      const { sue, mienne } = await relire(ancienne.oeuvre);
      return mienne !== null && memeContenu(mienne, valeur) ? { ok: true, creee: false, critique: mienne } : echec(sue ? 'panne' : 'incertain');
    }
  }

  /** Supprime ; vrai si la critique n'est plus là, même quand la réponse s'est perdue. */
  async function retirer(id) {
    try {
      await langage.appeler('DELETE /critiques/:id', { id });
    } catch (erreur) {
      if (!(erreur instanceof ErreurDuLangage) || !erreur.incertain) {
        throw erreur;
      }
      const { lignes, complete } = await lesMiennes().catch(() => ({ lignes: [], complete: false }));
      if (lignes.some((c) => c.id === id)) {
        throw new ErreurDuLangage('panne');
      }
      if (!complete) {
        throw erreur;
      }
    }
  }

  const unPseudo = (t) => texteSain(t) && !t.includes('\n');

  /** Le pseudo d'un compte ; null s'il n'en a pas, ou s'il est hors des règles. */
  async function profilDe(compte) {
    const { lignes } = await lireTout('GET /comptes/:compte/profil', { id: compte,
      convertir: (p) => (p.compte === compte && unPseudo(p.pseudo) ? { compte, pseudo: p.pseudo } : null) });
    return lignes[0] ?? null;
  }

  async function compteCourant() {
    try {
      await langage.appeler('GET /badge');
    } catch (erreur) {
      if (erreur instanceof ErreurDuLangage && erreur.code === 'connexion') {
        return { id: null, nom: null, connecte: false };
      }
      throw erreur;
    }
    const { lignes: [profil] } = await lireTout('GET /moi/profil', { convertir: ({ compte, pseudo }) => ({ compte, nom: unPseudo(pseudo) ? pseudo : null }) });
    if (profil !== undefined) {
      return { id: profil.compte, nom: profil.nom, connecte: true };
    }
    // Sans pseudo, seul l'auteur de ses critiques dit quel est le compte, s'il en a une (CONTRAT.md, « Les écarts »).
    const { lignes: [critique] } = await lesMiennes();
    return { id: critique?.auteur ?? null, nom: null, connecte: true };
  }

  async function critiquesDe(oeuvre) {
    const cle = uuidDeQ(oeuvre);
    if (cle === null) {
      return { critiques: [], complete: true };
    }
    const { lignes, complete } = await lireLesCritiques('GET /oeuvres/:oeuvre/critiques', cle, (ligne) => ligne.oeuvre === cle);
    return { critiques: lignes, complete };
  }

  return Object.freeze({
    mode: 'langage',
    estUneDemonstration: false,

    async listerOeuvres() {
      return [...(await lesOeuvres()).values()].map((o) => copie(o));
    },

    async lireOeuvre(id) {
      return copie((await lesOeuvres()).get(id) ?? null);
    },

    /** Les critiques d'une œuvre : { critiques, complete }. Incomplètes, elles ne font pas une moyenne. */
    critiquesDe,

    /** Celles du compte connecté, sous la même forme. */
    async mesCritiques() {
      const { lignes, complete } = await lesMiennes();
      return { critiques: lignes, complete };
    },

    /** Toutes les critiques, ou celles d'une œuvre : toutes, ou une erreur « incomplet ». */
    async listerCritiques({ oeuvre } = {}) {
      const { critiques, complete } = oeuvre === undefined
        ? await lireLesCritiques('GET /critiques').then((lu) => ({ critiques: lu.lignes, complete: lu.complete })) : await critiquesDe(oeuvre);
      if (!complete) {
        throw new ErreurDuLangage('incomplet');
      }
      return critiques;
    },

    /** { id, nom, connecte } : `nom` est null sans pseudo ; `id` aussi, tant que le compte n'a ni pseudo ni critique. */
    compteCourant,

    /** La critique du compte connecté sur une œuvre, ou null. */
    maCritique,

    /** { compte, pseudo }, ou null. */
    profilDe,

    /**
     * Crée la critique du compte sur une œuvre, ou modifie la sienne, en une seule écriture : un refus ne touche pas à l'ancienne.
     * Rend { ok: true, critique, creee } ou { ok: false, code, erreurs }.
     */
    enregistrerCritique: (oeuvre, saisie) => enClair(async () => {
      const fiche = (await lesOeuvres()).get(oeuvre);
      if (fiche === undefined) {
        return echec('oeuvre-absente', 'oeuvre');
      }
      const controle = validerCritique(saisie, fiche.saisons ?? 0);
      if (!controle.ok) {
        return controle;
      }
      const ancienne = await maCritique(oeuvre);
      if (ancienne === null) {
        return creer(oeuvre, controle.valeur);
      }
      if (memeContenu(ancienne, controle.valeur)) {
        return { ok: true, creee: false, critique: ancienne };
      }
      return modifier(ancienne, controle.valeur);
    }),

    supprimerCritique: (id) => enClair(async () => {
      if (!estUneReference(id)) {
        return echec('critique-absente', 'critique');
      }
      await retirer(id);
      return { ok: true };
    }, { introuvable: 'critique-absente' }),

    /** Crée un compte, sans ouvrir de session. Le serveur répond pareil si l'adresse a déjà un compte : la page doit le dire ainsi. */
    inscrire: ({ courriel, motDePasse }) => enClair(async () => {
      const erreurs = fautesDuCompte(courriel, motDePasse);
      if (erreurs.length > 0) {
        return { ok: false, erreurs };
      }
      await langage.appeler('POST /badge/signup', { corps: { email: courriel, password: motDePasse } });
      return { ok: true };
    }, { introuvable: 'inscriptions-fermees' }),

    seConnecter: ({ courriel, motDePasse }) => enClair(async () => {
      if (fautesDuCompte(courriel, motDePasse).length > 0) {
        return echec('identifiants');
      }
      await langage.appeler('POST /badge/login', { corps: { email: courriel, password: motDePasse } });
      return { ok: true };
    }, { connexion: 'identifiants' }),

    /** { ok: false } : la session est peut-être encore ouverte, et la page doit le dire. */
    seDeconnecter: () => enClair(async () => {
      try {
        await langage.appeler('POST /badge/logout');
      } catch (erreur) {
        if (!(erreur instanceof ErreurDuLangage) || erreur.code !== 'connexion') {
          throw erreur;
        }
      }
      return { ok: true };
    }),

    /** Donne son pseudo au compte, une fois pour toutes. */
    choisirPseudo: (pseudo) => enClair(async () => {
      const { valeur, faute } = controlerTexte(pseudo);
      if (faute !== null || valeur.includes('\n') || longueur(valeur) < 3 || longueur(valeur) > 30) {
        return { ok: false, erreurs: [{ champ: 'pseudo', message: faute ?? 'Un pseudo tient en une ligne, de 3 à 30 caractères.' }] };
      }
      try {
        await langage.appeler('POST /profils', { corps: { pseudo: valeur } });
        return { ok: true, pseudo: valeur };
      } catch (erreur) {
        if (!(erreur instanceof ErreurDuLangage) || (erreur.code !== 'acces' && !erreur.incertain)) {
          throw erreur;
        }
        // Un seul 403 pour un pseudo pris et un compte qui en a déjà un.
        const { nom } = await compteCourant().catch(() => ({ nom: null }));
        if (erreur.incertain) {
          return nom === valeur ? { ok: true, pseudo: valeur } : echec('incertain', 'pseudo');
        }
        return echec(nom === null ? 'pseudo-refuse' : 'profil-existant', 'pseudo');
      }
    }),
  });
}
