// La page : un routeur sur l'ancre (les adresses sont dans adresses.js), les vues de l'agrégateur (vue-agregateur.js) et, ici, celles
// de la démonstration, où l'on écrit des critiques. Toutes sont construites élément par élément.
// Tout texte venu du catalogue ou d'une critique est posé par textContent ou en nœud texte, jamais sous forme de HTML.
// Rien n'est stocké dans le navigateur, sauf le thème choisi, que mouvements/ouverture.js relit ; un seul module appelle le serveur
// (reseau.js), et les données de la démonstration passent par source.js. Aucun style posé par script : une teinte ou une longueur de barre est une classe
// de styles.css (vignette.js), et ce qui s'anime est dans mouvement.js.

import {
  ANNEE_MAX, ANNEE_MIN, FILTRES_VIDES, SUJETS_DE_LA_METHODE, adresseDEcriture, adresseDUnTitre, adresseDUneOeuvre, adresseDeComparaison,
  adresseDeLaMethode, adresseDesCritiques, adresseDuCatalogue, bornesDesAnnees, estUneAnnee, lireAdresse,
} from './adresses.js';
import { lienPermis } from './attributs.js';
import { dire, el, nouvelIdentifiant, pastilles } from './dom.js';
import { motsPourEcrire, pageDEcriture } from './ecrire.js';
import { creerSource, estUnePanneDuServeur } from './source.js';
import {
  CRITERES, LONGUEUR_MAX, LONGUEUR_MIN, NOTE_MAX, NOTE_MIN, NOTE_NEUTRE, POIDS_A_PRIORI, POINTS, POINT_MAX,
  SEUILS_DE_DESACCORD, SEUILS_DE_FIABILITE, SEUILS_D_AVANCE, SEUIL_D_ECART, aPorteeDeLaTete, aPrioriDuSite, classer,
  demiFourchetteAttendue, departager, direLeDesaccord, direLesChances, entierDepuisSaisie, estMiseDeCote, estUnEcart, fiabilite,
  formaterNote, longueur, longueurUtile, normaliserTexte, pourEtContre, rangsAffiches, resumer,
  selonLAvancement,
} from './notes.js';
import { lireLeSite, lireLesMiennes, lireUneOeuvre, resumeActuel } from './lectures.js';
import { finirAuPremierAppui, mettreEnMouvement } from './mouvement.js';
import { garderLeReglage, mouvementVoulu } from './mouvements/reglages.js';
import { changerDeTheme } from './mouvements/theme.js';
import { glisser } from './transitions/glisser.js';
import { creerPassage } from './transitions/passer.js';
import { liste, portee, si, signal } from './noyau/noyau.js';
import {
  affiche, alternativeDAffiche, annees, barre, champ, champDAnnee, chiffre, couleursDe, direDeplie, legendeDuTitre, lireAnnee, marquerAnnee, menerA, menu,
  occuper, originalAMontrer, pluriel, rangeeDe, salleVideAvec, titreDeVue, typeEnClair,
} from './pieces.js';
import { REGLE_DES_RAFALES } from './rafales.js';
import { LONGUEUR_DE_RECHERCHE, chercher, direLaRecherche, indexer, nettoyerRecherche } from './recherche.js';
import { SITE, SOURCE_DES_CRITIQUES } from './reglages.js';
import { creerBrouillons, direLEffet, saisieDe, saisieVide } from './saisie.js';
import { classeDePart } from './vignette.js';
import { faceAFace, voisines } from './voisines.js';
import { avecAccueilCritique } from './vue-accueil-critique.js';
import { creerVues } from './vue-agregateur.js';
import { creerComptes } from './vue-comptes.js';
import { avisDeRafale, bancDEssai } from './vue-rafales.js';
import { encartDeSynthese } from './vue-synthese.js';
import { encartDeLIA } from './vue-synthese-ia.js';

const source = creerSource({ mode: SOURCE_DES_CRITIQUES });
// D'une page à l'autre, le navigateur fond l'ancienne dans la nouvelle s'il sait le faire ; sinon, elle change d'un coup.
// Le temps d'un fondu, il pose le seul style qui vienne d'un script : le nom qui fait reconnaître l'affiche.
const passer = creerPassage({ permis: mouvementVoulu });
const vue = document.getElementById('vue');
const bandeau = document.querySelector('.bandeau');
// Le nom du site, dans l'en-tête : la page nue n'en porte pas (reglages.js).
dire(document.getElementById('marque-nom'), SITE.nom);
document.getElementById('marque-etiquette').hidden = !SITE.nomDeTravail;
// Ce que la page nue dit de la démonstration, et le lien vers son compte : l'un ou l'autre, selon la source.
for (const [attribut, montre] of [['data-demonstration', source.estUneDemonstration], ['data-comptes', !source.estUneDemonstration]]) {
  for (const noeud of document.querySelectorAll(`[${attribut}]`)) {
    noeud.hidden = !montre;
  }
}

// L'ordre des critiques et ce que l'on a déjà vu (par œuvre, le nombre de saisons ; 1 pour un film) : gardés en mémoire
// pour la visite, jamais enregistrés. Les filtres du catalogue, eux, sont dans l'adresse.
let ordreDesCritiques = 'recentes';
const avancement = new Map();
let indexDeRecherche = null;
// Ce que la prochaine fiche affichée doit dire en premier : les enfants d'un message, ou null.
let annonce = null;

// Un brouillon ne survit pas au rechargement de la page : tant qu'il y en a un, le navigateur demande avant de partir.
const demanderAvantDePartir = (evenement) => evenement.preventDefault();
const brouillons = creerBrouillons((enCours) => {
  if (enCours) {
    window.addEventListener('beforeunload', demanderAvantDePartir);
  } else {
    window.removeEventListener('beforeunload', demanderAvantDePartir);
  }
});
let numeroDeRendu = 0;
let premierAffichage = true;

// ---------------------------------------------------------------------------------------------------------------
// Mots et dates

const FORMAT_DATE = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', month: 'long', year: 'numeric' });

function formaterDate(iso) {
  const t = Date.parse(iso);
  return Number.isNaN(t) ? '' : FORMAT_DATE.format(new Date(t)).replace(/^1 /, '1er ');
}

function parDateDecroissante(a, b) {
  return (Date.parse(b.modifieeLe ?? b.date) || 0) - (Date.parse(a.modifieeLe ?? a.date) || 0);
}

function extrait(texte, max = 180) {
  const plat = texte.replace(/\s+/gu, ' ').trim();
  if (longueur(plat) <= max) {
    return plat;
  }
  const debut = Array.from(plat).slice(0, max).join('');
  return `${debut.replace(/\s+\S*$/u, '')}…`;
}

/** « Un film de … », « Une série créée par … » : la signature d'une œuvre, sous son titre. */
function signatureDe(oeuvre) {
  return oeuvre.type === 'serie'
    ? `Une série ${oeuvre.role === 'creation' ? 'créée' : 'réalisée'} par ${oeuvre.auteurs.join(' et ')}`
    : `Un film de ${oeuvre.auteurs.join(' et ')}`;
}

// ---------------------------------------------------------------------------------------------------------------
// Petits composants

function estProvisoire(resume) {
  return resume.fiabilite.code === 'provisoire';
}

/** La note du site ; celle qui tient à peu de critiques est soulignée en pointillé. */
function noteDe(resume) {
  return el('span', { classe: `note-nombre${estProvisoire(resume) ? ' note-provisoire' : ''}`,
    texte: formaterNote(resume.ponderee) });
}

/** `resume` : null quand la page ne sait pas ce qu'on pense de l'œuvre ; elle n'en dit alors rien. */
function ligneNote(resume) {
  if (resume === null) {
    return null;
  }
  if (resume.nombre === 0) {
    return el('span', { classe: 'carte-note carte-note-vide', texte: 'Pas encore de critique' });
  }
  const provisoire = estProvisoire(resume);
  return el('span', { classe: 'carte-note' }, [
    noteDe(resume),
    el('span', { classe: 'visuellement-cache', texte: ' sur 10, ' }),
    el('span', { classe: 'carte-note-nombre' }, [
      pluriel(resume.nombre, 'critique', 'critiques'),
      resume.avecTout === null ? null : `, et ${resume.avecTout.nombre - resume.nombre} mises de côté`,
      provisoire ? el('span', { classe: 'visuellement-cache', texte: ', ' }) : null,
      provisoire ? el('span', { classe: 'carte-note-provisoire', texte: 'note provisoire' }) : null,
    ]),
  ]);
}

/** Un écart entre deux notes, en points : « 1,3 point », « 4,0 points ». */
function enPoints(ecart) {
  return `${formaterNote(ecart)} ${Math.round(ecart * 10) >= 20 ? 'points' : 'point'}`;
}

/**
 * `rang` : { rang, exAequo } (rangsAffiches), ou null hors d'un classement ; `mention` : ce qui la range, ou null (une
 * fonction si cela change tant que la carte est là) ; `href` : où elle mène, à défaut sa fiche.
 */
function carteOeuvre({ oeuvre, resume, rang = null, mention = null, href = adresseDUneOeuvre(oeuvre.id) }) {
  return el('a', { classe: `carte ${couleursDe(oeuvre)}`, href }, [
    el('div', { classe: 'carte-affiche' }, affiche(oeuvre)),
    el('span', { classe: 'carte-corps' }, [
      rang === null ? null : el('span', { classe: 'carte-rang' }, [
        el('span', { classe: 'visuellement-cache', texte: 'n° ' }),
        el('span', { classe: 'carte-rang-signe', 'aria-hidden': 'true', texte: 'N°' }),
        String(rang.rang),
        rang.exAequo ? el('span', { classe: 'carte-rang-ex-aequo', texte: ' ex æquo' }) : null,
      ]),
      ...legendeDuTitre(oeuvre.titre, originalAMontrer(oeuvre)),
      el('span', { classe: 'carte-meta', texte: `${typeEnClair(oeuvre)} · ${annees(oeuvre)} · ${oeuvre.pays.join(', ')}` }),
      ligneNote(resume),
      typeof mention === 'function' ? si(mention, () => el('span', { classe: 'carte-mention', texte: mention }))
        : mention === null ? null : el('span', { classe: 'carte-mention', texte: mention }),
    ]),
  ]);
}

function grilleDOeuvres(elements) {
  return el('ul', { classe: 'grille', role: 'list' }, elements.map((element) => el('li', {}, carteOeuvre(element))));
}

/** Une rangée d'œuvres de la démonstration (pieces.js). */
function rangee(titre, id, elements, aide = null) {
  return rangeeDe(titre, id, elements.map(carteOeuvre), aide);
}

/** Hors de la démonstration, un auteur n'est qu'un identifiant : son pseudo coûterait une demande par critique (CONTRAT.md). */
function nomDeLAuteur(critique, compte) {
  return critique.auteur === compte.id ? compte.nom ?? 'vous'
    : source.estUneDemonstration ? critique.auteur : 'un membre du site';
}

/** « la critique de compte-demo-3 », ou « votre critique ». */
function laCritiqueDe(critique, compte) {
  return critique.auteur === compte.id ? 'votre critique' : `la critique de ${nomDeLAuteur(critique, compte)}`;
}

function badgeDeCritique(critique, compte) {
  if (critique.exemple) {
    return el('span', { classe: 'badge badge-exemple', texte: 'exemple de démonstration' });
  }
  if (critique.auteur === compte.id) {
    return el('span', { classe: 'badge badge-vous', texte: source.estUneDemonstration ? 'votre critique, non enregistrée' : 'votre critique' });
  }
  return null;
}

function detailCriteres(critique) {
  const notes = CRITERES.filter(({ cle }) => critique.criteres[cle] !== null)
    .map(({ cle, nom }) => el('li', { classe: 'critere' }, [`${nom} `, el('strong', { texte: String(critique.criteres[cle]) })]));
  if (notes.length === 0) {
    return el('p', { classe: 'critique-criteres-vide', texte: 'Pas de note par critère.' });
  }
  return el('ul', { classe: 'critique-criteres', 'aria-label': 'Notes par critère, sur 10' }, notes);
}

/** Le pour et le contre d'une critique : un signe pour l'œil, un mot pour les lecteurs d'écran, une ligne chacun. */
function pointsDeCritique(critique) {
  const dits = POINTS.filter(({ cle }) => critique[cle]);
  return dits.length === 0 ? null : el('ul', { classe: 'points', role: 'list' }, dits.map(({ cle, nom }) =>
    el('li', { classe: cle === 'pour' ? 'point point-pour' : 'point point-contre' }, [
      el('span', { classe: 'visuellement-cache', texte: `${nom} : ` }),
      el('span', { dir: 'auto', texte: critique[cle] }),
    ])));
}

function texteDeCritique(critique) {
  // Le texte d'un auteur : posé par textContent, la direction d'écriture laissée au navigateur.
  return el('p', { classe: 'critique-texte', dir: 'auto', texte: critique.texte });
}

/** D'où parle l'auteur d'une critique : jusqu'où il a vu la série, et ce qu'il donne d'habitude, si on le sait ; null sans rien à dire. */
function direQuiParle(critique, oeuvre, habitude, cEstVous) {
  const { nombre, moyenne } = habitude ?? {};
  const vu = oeuvre.saisons > 1 ? [critique.saison >= oeuvre.saisons ? 'a vu toute la série'
    : `a vu jusqu’à la saison ${critique.saison} sur ${oeuvre.saisons}`] : [];
  const dHabitude = nombre === undefined ? [] : [nombre === 1 ? `${cEstVous ? 'votre' : 'sa'} seule critique`
    : `${formaterNote(moyenne)} en moyenne sur ${cEstVous ? 'vos' : 'ses'} ${nombre} critiques`];
  const phrase = [...vu, ...dHabitude].join(' ; ');
  return phrase === '' ? null : phrase[0].toUpperCase() + phrase.slice(1);
}

/**
 * L'adresse d'une critique, sur sa date : à copier, ou à ouvrir ailleurs. L'activer ici y mène sans refaire la page
 * (`viser`) ; avec une touche, c'est le navigateur qui ouvre un onglet ou une fenêtre.
 */
function lienDeLaDate(critique, date, viser) {
  return el('a', { classe: 'critique-adresse', href: adresseDesCritiques(critique.oeuvre, critique.id), texte: date,
    'aria-label': `${date} : l’adresse de cette critique`, ecouter: { click: (evenement) => {
      if (!(evenement.ctrlKey || evenement.metaKey || evenement.shiftKey || evenement.altKey)) {
        evenement.preventDefault();
        viser();
      }
    } } });
}

/**
 * L'en-tête d'une critique : de qui, de quand, et sa note. Hors de sa fiche, `oeuvre` la nomme ; sur la fiche,
 * `quiParle` dit d'où parle son auteur, `miseDeCote` qu'elle est arrivée pendant une rafale, et `viser` y mène.
 */
function enTeteDeCritique(critique, compte, { oeuvre = null, quiParle = null, miseDeCote = false, viser = null }) {
  const date = `Le ${formaterDate(critique.date)}`
    + (critique.modifieeLe ? `, modifiée le ${formaterDate(critique.modifieeLe)}` : '');
  return el('header', { classe: 'critique-entete' }, [
    el('h3', { classe: 'critique-titre', tabindex: oeuvre ? null : '-1' }, [
      oeuvre ? el('a', { href: adresseDUneOeuvre(oeuvre.id), texte: oeuvre.titre }) : null,
      oeuvre ? el('span', { classe: 'critique-par', texte: ' par ' }) : null,
      el('span', { classe: 'critique-auteur', texte: nomDeLAuteur(critique, compte) }),
    ]),
    badgeDeCritique(critique, compte),
    miseDeCote ? el('span', { classe: 'badge badge-rafale', texte: 'pendant une rafale, mise de côté' }) : null,
    el('p', { classe: 'critique-date' }, viser === null ? date : lienDeLaDate(critique, date, viser)),
    quiParle === null ? null : el('p', { classe: 'critique-qui', texte: quiParle }),
    el('p', { classe: 'critique-note' }, [
      el('strong', { classe: 'note-nombre', texte: String(critique.note) }),
      el('span', { classe: 'critique-note-sur', texte: ' / 10' }),
    ]),
  ]);
}

/**
 * Le rideau d'un divulgâchis : un vrai bouton (aria-expanded, aria-controls) ouvre ou referme ce qu'il cache, absent
 * de la page lue tant qu'il est fermé (hidden). Rend le rideau et de quoi l'ouvrir ou le refermer d'ailleurs.
 */
function rideauDeDivulgache(contenu, titre) {
  const idTexte = nouvelIdentifiant('divulgache');
  const texte = el('div', { classe: 'divulgache-texte', id: idTexte }, contenu);
  texte.hidden = true;
  const action = el('span', { classe: 'divulgache-action', texte: 'Afficher la critique' });
  const bouton = el('button', { type: 'button', classe: 'divulgache-bouton', 'aria-expanded': 'false',
    'aria-controls': idTexte }, [
    el('span', { classe: 'divulgache-titre', texte: titre }),
    action,
  ]);
  const rideau = el('div', { classe: 'divulgache' }, [bouton, texte]);
  const ouvrir = (oui) => {
    texte.hidden = !oui;
    direDeplie(bouton, oui);
    dire(action, oui ? 'Masquer la critique' : 'Afficher la critique');
    rideau.classList.toggle('divulgache-ouvert', oui);
  };
  bouton.addEventListener('click', () => ouvrir(texte.hidden));
  return { noeud: rideau, ouvrir };
}

/**
 * Une critique en entier, sur la fiche : qui l'a écrite et ses notes d'un côté ; de l'autre, une colonne de lecture :
 * le pour et le contre, puis le texte. Un divulgâchis les garde derrière son rideau, qui dit jusqu'à quelle saison d'une
 * série il va. Rend l'article, son titre (pour y mener) et son rideau, ou null.
 */
function critiqueComplete(critique, oeuvre, compte, habitude, { actions, miseDeCote, viser }) {
  const contenu = [pointsDeCritique(critique), texteDeCritique(critique)];
  const jusquOu = oeuvre.saisons > 1 ? `, jusqu’à la saison ${critique.saison}` : '';
  const rideau = critique.divulgache
    ? rideauDeDivulgache(contenu, `Cette critique révèle des éléments de l’intrigue${jusquOu}.`) : null;
  const enTete = enTeteDeCritique(critique, compte, { miseDeCote, viser,
    quiParle: direQuiParle(critique, oeuvre, habitude, critique.auteur === compte.id) });
  const noeud = el('article', { classe: critique.auteur === compte.id ? 'critique critique-mienne' : 'critique',
    id: `critique-${critique.id}` }, [
    el('div', { classe: 'critique-cote' }, [enTete, detailCriteres(critique)]),
    el('div', { classe: 'critique-corps' }, [...(rideau === null ? contenu : [rideau.noeud]), actions]),
  ]);
  return { noeud, titre: enTete.querySelector('h3'), rideau };
}

/**
 * Une critique en bref, sur l'accueil, à côté de l'affiche de son œuvre : le début de son texte, ou rien si elle
 * divulgâche ; et de quoi la lire en entier, à sa place dans la fiche.
 */
function critiqueEnBref(critique, compte, oeuvre) {
  // Le lien dit aux lecteurs d'écran laquelle il ouvre : hors de sa carte, « Lire la critique » ne suffirait pas.
  const lire = (mots, laquelle) => el('a', { classe: 'lien-seul', href: adresseDesCritiques(oeuvre.id, critique.id) },
    [mots, el('span', { classe: 'visuellement-cache', texte: laquelle })]);
  const deQui = critique.auteur === compte.id ? '' : ` de ${nomDeLAuteur(critique, compte)}`;
  return el('article', { classe: `critique critique-breve ${couleursDe(oeuvre)}` }, [
    el('div', { classe: 'critique-affiche' }, affiche(oeuvre)),
    el('div', { classe: 'critique-contenu' }, [
      enTeteDeCritique(critique, compte, { oeuvre }),
      critique.divulgache
        ? el('p', { classe: 'critique-masquee', texte: 'Critique masquée : elle révèle des éléments de l’intrigue.' })
        : el('blockquote', { classe: 'critique-citation' },
          el('p', { classe: 'critique-texte', dir: 'auto', texte: extrait(critique.texte) })),
      el('p', { classe: 'critique-suite' }, critique.divulgache
        ? lire('La lire sur la fiche', ` : ${laCritiqueDe(critique, compte)} sur ${oeuvre.titre}`)
        : lire(critique.auteur === compte.id ? 'Lire votre critique' : 'Lire la critique', `${deQui} sur ${oeuvre.titre}`)),
    ]),
  ]);
}

/**
 * L'œuvre à l'affiche, sur la une : la mieux notée, son affiche, sa note, et la meilleure
 * de ses critiques sans divulgâchis, en citation.
 */
function aLAffiche({ oeuvre, resume }, critiques, compte) {
  const citee = critiques.filter((c) => c.oeuvre === oeuvre.id && !c.divulgache)
    .sort((a, b) => b.note - a.note || parDateDecroissante(a, b))[0] ?? null;
  return el('section', { classe: 'a-l-affiche', 'aria-labelledby': 'titre-a-l-affiche' }, [
    el('div', { classe: 'marquise' }, affiche(oeuvre)),
    el('div', { classe: 'a-l-affiche-texte' }, [
      el('h2', { classe: 'a-l-affiche-titre', id: 'titre-a-l-affiche' },
        el('a', { href: adresseDUneOeuvre(oeuvre.id), texte: oeuvre.titre })),
      el('p', { classe: 'a-l-affiche-signature', texte: `${signatureDe(oeuvre)}, ${annees(oeuvre)}` }),
      resume.nombre === 0 ? null : el('p', { classe: 'a-l-affiche-note' }, [
        noteDe(resume),
        el('span', { classe: 'visuellement-cache', texte: ' sur 10, ' }),
        el('span', { classe: 'a-l-affiche-nombre', texte: `note ${estProvisoire(resume) ? 'provisoire ' : ''}du site, `
          + pluriel(resume.nombre, 'critique', 'critiques') }),
      ]),
      citee === null ? null : el('figure', { classe: 'a-l-affiche-citation' }, [
        el('blockquote', {}, el('p', { dir: 'auto', texte: extrait(citee.texte, 150) })),
        el('figcaption', {}, [
          el('a', { classe: 'lien-seul', href: adresseDesCritiques(oeuvre.id, citee.id),
            texte: `Lire ${laCritiqueDe(citee, compte)}` }),
          ' ',
          badgeDeCritique(citee, compte),
        ]),
      ]),
    ]),
  ]);
}

// ---------------------------------------------------------------------------------------------------------------
// Vues

/** Le classement du site ; sans toutes les critiques, l'ordre des titres, et des cartes qui ne disent rien de leur note. */
function classerLeSite({ oeuvres, critiques, complet }) {
  const classement = classer(oeuvres, critiques);
  return complet ? classement : classement.map(({ oeuvre }) => ({ oeuvre, resume: null }));
}

async function vueAccueil() {
  const [site, compte] = await Promise.all([lireLeSite(source), source.compteCourant()]);
  const { oeuvres, critiques, complet } = site;
  const classement = classerLeSite(site);
  const parId = new Map(oeuvres.map((o) => [o.id, o]));
  // Les rangs se lisent sur tout le classement : une égalité avec la onzième œuvre se dit aussi.
  const rangs = complet ? rangsAffiches(classement) : [];
  const mieuxNotees = !complet ? [] : classement.map((x, i) => ({ ...x, rang: rangs[i] })).filter((x) => x.rang !== null).slice(0, 10);
  const enCourse = complet ? aPorteeDeLaTete(classement) : 0;
  const vedette = complet ? mieuxNotees[0] ?? classement[0] ?? null : null;
  // Une rafale ne prend pas l'accueil d'assaut : ses critiques se lisent sur la fiche de l'œuvre.
  const resumes = new Map(classement.map((x) => [x.oeuvre.id, x.resume]));
  const recentes = critiques.filter((c) => !estMiseDeCote(c, resumes.get(c.oeuvre))).sort(parDateDecroissante).slice(0, 4);
  const series = classement.filter((x) => x.oeuvre.type === 'serie');
  const sorties = [...classement]
    .sort((a, b) => (b.oeuvre.anneeFin ?? b.oeuvre.annee) - (a.oeuvre.anneeFin ?? a.oeuvre.annee)
      || a.oeuvre.titre.localeCompare(b.oeuvre.titre, 'fr'))
    .slice(0, 10);

  const une = el('section', { classe: 'une une-demonstration' }, [
    el('div', { classe: 'une-texte' }, [
      titreDeVue('Des critiques qui se justifient'),
      el('p', { classe: 'chapeau', texte: 'Chaque note s’accompagne d’une critique argumentée, se détaille par critère et '
        + 'se recalcule à la main. Une rafale de critiques ne l’emporte pas, et les divulgâchis restent masqués.' }),
      el('p', { classe: 'une-actions' }, [
        el('a', { classe: 'bouton bouton-plein', href: '#/catalogue', texte: 'Parcourir le catalogue' }),
        ' ',
        el('a', { classe: 'bouton bouton-secondaire', href: '#/demonstration/methode', texte: 'Comment les notes sont calculées' }),
      ]),
      el('dl', { classe: 'chiffres' }, [
        chiffre('Œuvres au catalogue', String(oeuvres.length)),
        chiffre('Séries', String(series.length)),
        complet ? chiffre('Critiques à lire', String(critiques.length)) : null,
      ]),
    ]),
    vedette === null ? null : aLAffiche(vedette, critiques, compte),
  ]);

  const noeud = el('div', { classe: 'accueil' }, [
    une,
    !complet ? null : rangee('Les mieux notés', 'titre-mieux-notes', mieuxNotees, ['Même note, même rang. Classement calculé sur les '
      + 'exemples de démonstration et sur les critiques que vous écrivez pendant la visite'
      + (enCourse === 0 ? '. ' : ` ; avec si peu de critiques, ${pluriel(enCourse, 'autre œuvre pourrait',
        'autres œuvres pourraient')} encore passer en tête. `), ...lesMieuxNoteesParCritere()]),
    !complet ? null : el('section', { classe: 'dernieres', 'aria-labelledby': 'titre-dernieres' }, [
      el('h2', { id: 'titre-dernieres', texte: 'Dernières critiques' }),
      recentes.length === 0
        ? el('p', { classe: 'aide', texte: 'Aucune critique pour le moment.' })
        : el('ol', { classe: 'liste-critiques', role: 'list' },
          recentes.map((c) => el('li', {}, critiqueEnBref(c, compte, parId.get(c.oeuvre))))),
    ]),
    rangee('Les séries', 'titre-series', series),
    rangee('Les plus récents du catalogue', 'titre-recents', sorties),
  ]);
  return { titre: source.estUneDemonstration ? 'Démonstration' : 'Les critiques', noeud };
}

/** Vrai si l'œuvre passe les filtres, et si la recherche l'a trouvée (`trouves`, ou null sans recherche). */
function correspond(oeuvre, f, trouves) {
  if (trouves !== null && !trouves.has(oeuvre.id)) {
    return false;
  }
  if (f.type && oeuvre.type !== f.type) {
    return false;
  }
  if (f.genre && !oeuvre.genres.includes(f.genre)) {
    return false;
  }
  if (f.pays && !oeuvre.pays.includes(f.pays)) {
    return false;
  }
  const fin = oeuvre.anneeFin ?? oeuvre.annee;
  return (f.de === '' || fin >= Number(f.de)) && (f.a === '' || oeuvre.annee <= Number(f.a));
}

/**
 * Un tri par critère : par sa moyenne pondérée, comme la note du site ; la carte dit, comme la fiche, sa moyenne et le
 * nombre de ceux qui l'ont noté. `pour` : le critère, dans la phrase qui dit l'ordre.
 */
function triParCritere(cle, pour) {
  const { nom } = CRITERES.find((c) => c.cle === cle);
  const valeur = ({ resume }) => resume.criteres[cle].ponderee ?? -1;
  return { nom, sujet: 'criteres', ordre: `les mieux notés ${pour} d’abord`, comparer: (a, b) => valeur(b) - valeur(a),
    mention: ({ resume: { criteres: { [cle]: { moyenne, nombre } } } }) => (nombre === 0 ? null
      : `${nom} : ${formaterNote(moyenne)} (${nombre} avis)`) };
}

// `mention` : le chiffre qui range chaque carte. Il pèse selon le nombre d'avis, comme la note : `sujet` est la règle de
// le barème qui le dit (l'ordre peut donc surprendre : un 10 donné par une personne vient après un 9,3 donné par trois).
const TRIS = Object.freeze({
  note: { nom: 'Mieux notés', ordre: 'les mieux notés d’abord', comparer: null },
  scenario: triParCritere('scenario', 'pour le scénario'),
  interpretation: triParCritere('interpretation', 'pour l’interprétation'),
  'image-et-son': triParCritere('imageSon', 'pour l’image et le son'),
  rythme: triParCritere('rythme', 'pour le rythme'),
  critiques: { nom: 'Plus de critiques', ordre: 'les plus commentés d’abord',
    comparer: (a, b) => b.resume.nombre - a.resume.nombre },
  discute: { nom: 'Plus discutés', sujet: 'desaccord', ordre: 'ceux qui divisent le plus d’abord',
    comparer: (a, b) => (b.resume.desaccordPondere ?? -1) - (a.resume.desaccordPondere ?? -1),
    mention: ({ resume }) => (resume.desaccord === null ? null : `${enPoints(resume.desaccord)} d’écart`) },
  recent: { nom: 'Plus récents', ordre: 'les plus récents d’abord', comparer: (a, b) => b.oeuvre.annee - a.oeuvre.annee },
  ancien: { nom: 'Plus anciens', ordre: 'les plus anciens d’abord', comparer: (a, b) => a.oeuvre.annee - b.oeuvre.annee },
  titre: { nom: 'Titre (A à Z)', ordre: 'par ordre alphabétique',
    comparer: (a, b) => a.oeuvre.titre.localeCompare(b.oeuvre.titre, 'fr') },
});

/** Sans toutes les critiques, le catalogue ne se range que par ses faits ; à défaut d'ordre demandé, par titre. */
const TRIS_SANS_NOTES = Object.freeze({ note: TRIS.titre, recent: TRIS.recent, ancien: TRIS.ancien });

/** De quoi voir les œuvres les mieux notées pour chaque critère : tout le catalogue, rangé par lui. Rien sans leurs notes. */
function lesMieuxNoteesParCritere() {
  if (!source.estUneDemonstration) {
    return [];
  }
  const liens = Object.entries(TRIS).filter(([, t]) => t.sujet === 'criteres').map(([tri, { nom }]) => el('a', {
    classe: 'lien', href: adresseDuCatalogue({ ...FILTRES_VIDES, tri }), texte: nom.toLowerCase() }));
  return ['Les mieux notés par critère : ', ...liens.flatMap((lien, i) => (i === 0 ? [lien] : [', ', lien])), '.'];
}

/**
 * La salle vide : ce que montre le catalogue quand rien ne passe. Si la recherche seule a des réponses, on le dit, et
 * un bouton les rend (`garder`) : ce sont les autres filtres qui les écartent.
 */
function salleVide(recherche, reponses, garder, reinitialiser) {
  const sortie = reponses === 0 ? null : el('button', { type: 'button', classe: 'bouton',
    texte: 'Garder seulement la recherche', ecouter: { click: garder } });
  const phrase = sortie === null
    ? 'Enlevez un filtre, ou cherchez un autre titre.'
    : `${reponses === 1 ? 'Un titre répond' : `${reponses} titres répondent`} à « ${recherche} », mais les autres `
      + `filtres ${reponses === 1 ? 'l’écartent' : 'les écartent'}.`;
  return salleVideAvec(phrase, [
    sortie,
    el('button', { type: 'button', classe: sortie === null ? 'bouton' : 'bouton bouton-secondaire',
      texte: 'Voir tous les titres', ecouter: { click: reinitialiser } }),
  ]);
}

/** Les filtres en cours, comme on les lit au-dessus des œuvres et dans le titre de la page. */
const LECTURE_DES_FILTRES = Object.freeze({
  texte: (v) => `« ${v.trim()} »`,
  type: (v) => (v === 'serie' ? 'Séries' : 'Films'),
  genre: (v) => v,
  pays: (v) => v,
  de: (v) => `depuis ${v}`,
  a: (v) => `jusqu’en ${v}`,
});

/**
 * Le catalogue, tel que son adresse le demande. Changer un filtre met à jour les œuvres sur place et ajoute une étape
 * à l'historique : le bouton Précédent retire les filtres un à un.
 */
async function vueCatalogue(demandes) {
  const site = await lireLeSite(source);
  const { oeuvres } = site;
  const classement = classerLeSite(site);
  const tris = site.complet ? TRIS : TRIS_SANS_NOTES;
  // Le catalogue ne change pas pendant la visite : son index de recherche se prépare une fois.
  indexDeRecherche ??= indexer(oeuvres);
  const genres = [...new Set(oeuvres.flatMap((o) => o.genres))].sort((a, b) => a.localeCompare(b, 'fr'));
  const pays = [...new Set(oeuvres.flatMap((o) => o.pays))].sort((a, b) => a.localeCompare(b, 'fr'));
  // Un genre, un pays ou un ordre que le catalogue ne connaît pas : l'adresse ne mène nulle part.
  if ((demandes.genre !== '' && !genres.includes(demandes.genre)) || (demandes.pays !== '' && !pays.includes(demandes.pays))
    || !Object.hasOwn(tris, demandes.tri)) {
    return vueIntrouvable();
  }
  dernierCatalogue = adresseDuCatalogue(demandes);
  const filtres = { ...demandes };

  const champTexte = el('input', { type: 'search', id: 'filtre-texte', autocomplete: 'off',
    maxlength: String(LONGUEUR_DE_RECHERCHE), placeholder: 'Titre, nom, pays, genre, année…' });
  champTexte.value = filtres.texte;
  const champPays = menu([['', 'Tous les pays'], ...pays.map((p) => [p, p])], filtres.pays);
  const [premiereAnnee, derniereAnnee] = bornesDesAnnees(oeuvres);
  const champDe = champDAnnee('filtre-de', premiereAnnee, filtres.de);
  const champA = champDAnnee('filtre-a', derniereAnnee, filtres.a);
  // Les pastilles appellent changer() : la fonction est déclarée plus bas (hissée).
  const choixType = pastilles('Type', 'type', [['', 'Films et séries'], ['film', 'Films'], ['serie', 'Séries']],
    filtres.type, 'pastilles-type', changer);
  const choixGenre = pastilles('Genre', 'genre', [['', 'Tous les genres', 'pastille-toutes'],
    ...genres.map((g) => [g, g])], filtres.genre, 'pastilles-genres', changer);
  const choixTri = pastilles('Trier par', 'tri', Object.entries(tris).map(([cle, t]) => [cle, t.nom]), filtres.tri,
    'pastilles-tri', changer);
  // Chaque commande a sa valeur, lue et écrite de la même façon : un champ, un menu ou un groupe de pastilles.
  const commandes = { texte: champTexte, type: choixType, genre: choixGenre, pays: champPays, de: champDe, a: champA,
    tri: choixTri };

  const compteur = el('p', { classe: 'compte-resultats', role: 'status', tabindex: '-1' });
  const regle = el('div', { classe: 'tri-regle' });
  const recherche = el('p', { classe: 'recherche-dite', role: 'status' });
  const actifs = el('ul', { classe: 'filtres-actifs', role: 'list', 'aria-label': 'Filtres en cours' });
  const resultats = el('div', { classe: 'resultats' });
  // La grille suit ce signal : trier déplace les cartes, chercher en range certaines de côté, rien n'est redessiné.
  const montrees = signal([]);
  const { valeur: grille } = portee(() => el('ul', { classe: 'grille', role: 'list' }, liste(montrees, {
    cle: (x) => x.oeuvre.id,
    rendre: (x) => el('li', {}, carteOeuvre({ ...x.regarder(), mention: () => x.lire().mention ?? null })),
    reserve: Infinity,
  })));
  const bascule = el('button', { type: 'button', classe: 'bouton bouton-secondaire filtres-bascule',
    'aria-expanded': 'false', 'aria-controls': 'filtres' });
  const voir = el('button', { type: 'button', classe: 'bouton filtres-voir' });

  const enCours = () => Object.keys(LECTURE_DES_FILTRES).filter((cle) => filtres[cle].trim() !== '');
  const lireLeFiltre = (cle) => LECTURE_DES_FILTRES[cle](filtres[cle]);
  const intitule = () => ['Catalogue', enCours().map(lireLeFiltre).join(', ')].filter((t) => t !== '').join(' : ');

  function montrerLesActifs() {
    const cles = enCours();
    actifs.replaceChildren(...cles.map((cle) => el('li', {}, el('button', { type: 'button', classe: 'filtre-actif',
      'aria-label': `Enlever le filtre ${lireLeFiltre(cle)}`, texte: lireLeFiltre(cle),
      ecouter: { click: () => retirer(cle) } }))));
    if (cles.length > 1) {
      actifs.append(el('li', {}, el('button', { type: 'button', classe: 'filtres-tout-retirer', texte: 'Tout enlever',
        ecouter: { click: () => reinitialiser() } })));
    }
    // La recherche a son champ, toujours visible : le bouton ne compte que ce que son panneau cache.
    const caches = cles.filter((cle) => cle !== 'texte').length;
    dire(bascule, caches === 0 ? 'Filtres' : `Filtres (${caches})`);
  }

  /** Met les œuvres, et tout ce qui parle d'elles, à l'heure des commandes. */
  function appliquer() {
    for (const [cle, commande] of Object.entries(commandes)) {
      filtres[cle] = commande.value;
    }
    filtres.texte = nettoyerRecherche(champTexte.value);
    filtres.de = lireAnnee(champDe);
    filtres.a = lireAnnee(champA);
    const reponse = chercher(indexDeRecherche, filtres.texte);
    dire(recherche, direLaRecherche(reponse));
    const trouves = classement.filter((x) => correspond(x.oeuvre, filtres, reponse.trouves));
    const tri = tris[filtres.tri];
    if (tri.comparer !== null) {
      // Tri stable : à égalité, l'ordre du classement par note est gardé.
      trouves.sort(tri.comparer);
    }
    const combien = pluriel(trouves.length, 'titre', 'titres');
    dire(compteur, trouves.length === 0 ? 'Rien trouvé avec ces filtres.' : `${combien}, ${tri.ordre}`);
    dire(voir, `Voir ${combien}`);
    regle.replaceChildren(...(tri.sujet === undefined ? [] : [el('p', { classe: 'aide' }, [
      'Plus un chiffre vient de personnes différentes, plus il pèse. ',
      el('a', { classe: 'lien', href: adresseDeLaMethode(tri.sujet), texte: 'Le calcul en détail' })])]));
    montrerLesActifs();
    montrees.ecrire(trouves.map((x) => ({ ...x, mention: tri.mention?.(x) })));
    if (trouves.length === 0) {
      resultats.replaceChildren(salleVide(filtres.texte.trim(), reponse.trouves?.size ?? 0,
        () => reinitialiser(filtres.texte), () => reinitialiser()));
    } else if (grille.parentNode !== resultats) {
      resultats.replaceChildren(grille);
    }
  }

  // Ce que l'adresse dit des filtres, et le dernier retouché : hésiter entre deux genres, ou finir de taper un mot, ne
  // fait qu'une étape ; retirer un filtre en fait toujours une.
  let dansLAdresse = { ...filtres };
  let retouche = null;
  let attente;

  function noter() {
    clearTimeout(attente);
    const adresse = adresseDuCatalogue(filtres);
    if (adresse === adresseAffichee || !resultats.isConnected) {
      return;
    }
    const changes = Object.keys(filtres).filter((cle) => filtres[cle] !== dansLAdresse[cle]);
    const seul = changes.length === 1 ? changes[0] : null;
    noterAdresse(adresse, seul !== null && seul === retouche && filtres[seul] !== FILTRES_VIDES[seul]);
    retouche = seul;
    dansLAdresse = { ...filtres };
    dernierCatalogue = adresse;
    intituler(intitule());
  }

  function changer() {
    // Les cartes glissent vers leur nouvelle place. Pas pendant la frappe : elles n'auraient pas le temps d'arriver.
    glisser(grille, appliquer, { permis: mouvementVoulu });
    noter();
  }

  function retirer(cle) {
    const rang = enCours().indexOf(cle);
    commandes[cle].value = FILTRES_VIDES[cle];
    changer();
    // Le bouton qu'on vient d'activer n'existe plus : le focus passe au filtre suivant, ou au nombre d'œuvres.
    const restants = enCours().length;
    (restants === 0 ? compteur : actifs.querySelectorAll('button')[Math.min(rang, restants - 1)]).focus();
  }

  function reinitialiser(texte = '') {
    for (const [cle, commande] of Object.entries(commandes)) {
      commande.value = FILTRES_VIDES[cle];
    }
    champTexte.value = texte;
    marquerAnnee(champDe);
    marquerAnnee(champA);
    changer();
    compteur.focus();
  }

  for (const entree of [champTexte, champDe, champA]) {
    entree.addEventListener('input', () => {
      appliquer();
      // L'adresse suit la frappe après une pause, ou dès qu'on quitte le champ.
      clearTimeout(attente);
      attente = setTimeout(noter, 500);
    });
    entree.addEventListener('change', changer);
  }
  for (const entree of [champDe, champA]) {
    entree.addEventListener('change', () => marquerAnnee(entree));
  }
  // En quittant le champ, on y lit ce qui a été cherché : un collage y est nettoyé.
  champTexte.addEventListener('change', () => {
    champTexte.value = filtres.texte;
  });
  champPays.addEventListener('change', changer);

  const sansEnvoi = { submit: (evenement) => evenement.preventDefault() };
  const panneau = el('form', { classe: 'filtres', id: 'filtres', 'aria-label': 'Filtrer le catalogue', ecouter: sansEnvoi }, [
    choixType.groupe,
    choixGenre.groupe,
    champ('Pays', champPays),
    el('fieldset', { classe: 'champ' }, [
      el('legend', { texte: 'Années' }),
      el('div', { classe: 'annees' }, [
        el('label', { classe: 'visuellement-cache', for: 'filtre-de', texte: 'À partir de' }),
        champDe,
        el('span', { 'aria-hidden': 'true', texte: 'à' }),
        el('label', { classe: 'visuellement-cache', for: 'filtre-a', texte: 'Jusqu’à' }),
        champA,
      ]),
    ]),
    voir,
  ]);
  // Sur un téléphone, le panneau s'ouvre à la demande : les œuvres passent avant lui.
  const ouvrirLePanneau = (oui) => {
    panneau.classList.toggle('filtres-ouverts', oui);
    direDeplie(bascule, oui);
  };
  bascule.addEventListener('click', () => ouvrirLePanneau(bascule.getAttribute('aria-expanded') === 'false'));
  voir.addEventListener('click', () => {
    ouvrirLePanneau(false);
    menerA(compteur);
  });

  appliquer();
  const noeud = el('div', { classe: 'catalogue' }, [
    el('div', { classe: 'catalogue-haut' }, [
      titreDeVue('Catalogue'),
      el('form', { classe: 'catalogue-recherche', role: 'search', 'aria-label': 'Chercher un film ou une série', ecouter: sansEnvoi }, [
        el('div', { classe: 'champ champ-recherche' }, [
          el('label', { for: 'filtre-texte', texte: 'Chercher' }),
          champTexte,
        ]),
        el('p', { classe: 'aide' }, ['L’adresse de la page garde votre recherche et vos filtres. Vous hésitez ? ',
          el('a', { classe: 'lien', href: adresseDeComparaison(), texte: 'Comparer deux œuvres' })]),
      ]),
    ]),
    el('div', { classe: 'catalogue-corps' }, [
      bascule,
      panneau,
      el('section', { classe: 'catalogue-oeuvres', 'aria-labelledby': 'titre-oeuvres' }, [
        el('h2', { classe: 'visuellement-cache', id: 'titre-oeuvres', texte: 'Les œuvres' }),
        el('div', { classe: 'resultats-tete' }, [compteur, choixTri.groupe]),
        regle,
        actifs,
        recherche,
        resultats,
      ]),
    ]),
  ]);
  return { titre: intitule(), noeud, repere: compteur, pose: () => choixTri.montrer() };
}

function faits(oeuvre) {
  const lignes = [];
  const ajouter = (terme, valeur) => {
    lignes.push(el('dt', { texte: terme }), el('dd', {}, valeur));
  };
  if (oeuvre.titreOriginal !== oeuvre.titre) {
    ajouter('Titre original', [
      el('span', { dir: 'auto', texte: oeuvre.titreOriginal }),
      oeuvre.transcription && oeuvre.transcription !== oeuvre.titreOriginal
        ? el('span', { classe: 'transcription', texte: ` (${oeuvre.transcription})` }) : null,
    ]);
  }
  if (oeuvre.type === 'serie') {
    ajouter('Type', `Série, ${pluriel(oeuvre.saisons, 'saison', 'saisons')}`
      + (oeuvre.episodes === null ? '' : `, ${pluriel(oeuvre.episodes, 'épisode', 'épisodes')}`));
    ajouter('Diffusion', annees(oeuvre));
  } else {
    ajouter('Type', 'Film');
    ajouter('Année', annees(oeuvre));
  }
  ajouter(oeuvre.role === 'creation' ? 'Création' : 'Réalisation', oeuvre.auteurs.join(', '));
  ajouter('Pays', oeuvre.pays.join(', '));
  if (oeuvre.duree === null) {
    ajouter('Durée', 'non renseignée');
  } else {
    ajouter('Durée', oeuvre.type === 'serie' ? `environ ${oeuvre.duree} min par épisode` : `${oeuvre.duree} min`);
  }
  if (oeuvre.wikidata) {
    ajouter('Wikidata', [
      el('a', { classe: 'lien', href: `https://www.wikidata.org/wiki/${encodeURIComponent(oeuvre.wikidata)}`, target: '_blank',
        rel: 'noopener noreferrer', referrerpolicy: 'no-referrer', texte: oeuvre.wikidata }),
      el('span', { classe: 'aide', texte: ' (site extérieur, dans un nouvel onglet, seulement si vous cliquez)' }),
    ]);
  }
  return el('dl', { classe: 'faits' }, lignes);
}

/** Les témoins de fiabilité allumés : un (provisoire), deux (à confirmer) ou trois (solide). */
const TEMOINS_ALLUMES = Object.freeze({ provisoire: 1, 'a-confirmer': 2, solide: 3 });

/** Trois témoins, dont `allumes` allumés, pour l'œil ; le texte voisin dit la même chose aux lecteurs d'écran. */
function temoins(allumes) {
  return el('span', { classe: 'temoins', 'aria-hidden': 'true' }, [1, 2, 3].map((i) =>
    el('span', { classe: i <= allumes ? 'temoin temoin-allume' : 'temoin' })));
}

/** Ce que vaut une note selon le nombre de critiques, un palier par ligne, avec les témoins que la fiche allume. */
function legendeDesPaliers() {
  const { provisoire, aConfirmer, solide } = SEUILS_DE_FIABILITE;
  const paliers = [provisoire, aConfirmer, solide].map((n) => fiabilite(n));
  return el('ul', { classe: 'legende-fiabilite', role: 'list' }, paliers.map((palier, i) =>
    el('li', { classe: `fiabilite fiabilite-${palier.code}` }, [temoins(i + 1), el('span', { texte: palier.texte })])));
}

/**
 * La note du site, pièce maîtresse de la fiche : en grand, sa fiabilité en témoins, sa fourchette en clair, ses trois chiffres.
 */
function blocNote(resume) {
  const fiabiliteDeLaNote = resume.fiabilite;
  const allumes = TEMOINS_ALLUMES[fiabiliteDeLaNote.code];
  const { fourchette } = resume;
  const grande = el('p', { classe: 'note-principale' }, [
    el('span', { classe: 'note-valeur', texte: formaterNote(resume.ponderee) }),
    el('span', { classe: 'note-sur', texte: ' sur 10' }),
  ]);
  return el('section', { classe: 'bloc bloc-note', 'aria-labelledby': 'titre-note' }, [
    el('h2', { id: 'titre-note', texte: 'Note du site' }),
    el('div', { classe: 'verdict' }, [
      grande,
      el('div', { classe: 'verdict-texte' }, [
        el('p', { classe: `fiabilite fiabilite-${fiabiliteDeLaNote.code}` }, [
          temoins(allumes),
          el('span', { classe: 'fiabilite-texte', texte: fiabiliteDeLaNote.texte }),
        ]),
        el('p', { classe: 'fourchette' }, [
          el('strong', { texte: `entre ${formaterNote(fourchette.bas)} et ${formaterNote(fourchette.haut)}` }),
          ' : où elle finirait, 9 chances sur 10, avec beaucoup plus de critiques',
        ]),
      ]),
    ]),
    el('dl', { classe: 'chiffres' }, [
      chiffre('Critiques', String(resume.nombre)),
      chiffre('Moyenne simple', formaterNote(resume.moyenne)),
      chiffre('Désaccord', formaterNote(resume.desaccord)),
    ]),
  ]);
}

/**
 * « Pourquoi 8,8 et pas 9,0 ? » : la note de cette œuvre refaite avec ses propres nombres. La balance montre la part
 * de ses critiques et celle de l'avance du site ; le calcul est écrit avec les nombres tels qu'ils s'affichent, et
 * qui le refait à la main retombe sur la note (un essai le vérifie).
 */
function blocPourquoi(resume) {
  const { poids, aPriori, somme, partDesCritiques } = resume.calcul;
  const note = formaterNote(resume.ponderee);
  const simple = formaterNote(resume.moyenne);
  const moyenneDuSite = formaterNote(aPriori, 2);
  const part = Math.round(partDesCritiques * 100);
  const siennes = resume.nombre === 1 ? `sa seule critique, ${somme} sur 10`
    : `ses ${resume.nombre} critiques, ${simple} en moyenne`;
  const partDeLaBalance = (pourcentage, texte) => el('li', { classe: 'balance-part' }, [
    el('strong', { texte: `${pourcentage} %` }), ` ${texte}`,
  ]);
  // À partir de vingt critiques, l'avance ne pèse plus qu'un cinquième : la phrase n'apprend plus rien.
  const { solide } = SEUILS_DE_FIABILITE;
  const suite = resume.nombre >= solide ? '' : ` Elle s’efface à mesure : à ${solide} critiques, elle ne pèsera plus que `
    + `${Math.round((100 * poids) / (poids + solide))} %.`;
  return el('section', { classe: 'bloc bloc-pourquoi', 'aria-labelledby': 'titre-pourquoi' }, [
    el('h2', { id: 'titre-pourquoi', texte: note === simple ? `Pourquoi ${note} ?` : `Pourquoi ${note} et pas ${simple} ?` }),
    el('div', {}, [
      el('div', { classe: 'balance-fleau', 'aria-hidden': 'true' },
        el('span', { classe: `balance-critiques ${classeDePart(partDesCritiques)}` })),
      el('ul', { classe: 'balance-parts', role: 'list' }, [
        partDeLaBalance(part, siennes),
        partDeLaBalance(100 - part, `l’avance du site, ${poids} notes à ${moyenneDuSite}`),
      ]),
    ]),
    el('div', { classe: 'pourquoi-texte' }, [
      el('p', { classe: 'calcul', texte: `(${poids} × ${moyenneDuSite} + ${somme}) ÷ ${poids + resume.nombre} = ${note}` }),
      el('p', { classe: 'aide' }, [
        `Chaque œuvre reçoit d’avance ${poids} notes égales à la moyenne du site, pour qu’un premier avis ne la place ni `
        + `en tête ni au fond.${suite} `,
        el('a', { classe: 'lien', href: adresseDeLaMethode('note'), texte: 'Le calcul en détail' }),
      ]),
    ]),
  ]);
}

/** Le désaccord en une phrase : ce que deux critiques de l'œuvre ont d'écart. */
function phraseDuDesaccord(resume) {
  if (resume.nombre === 1) {
    return 'Une seule critique : rien à comparer encore.';
  }
  const mots = direLeDesaccord(resume.desaccord);
  const ecart = enPoints(resume.desaccord);
  return `${mots[0].toUpperCase()}${mots.slice(1)} : ${resume.nombre === 2 ? `ses 2 critiques s’écartent de ${ecart}.`
    : `deux critiques prises au hasard s’écartent de ${ecart} en moyenne.`}`;
}

/** Ceux qui sont allés au bout d'une série, et ceux qui se sont arrêtés avant. */
function direSelonLaFin({ tout, avant }) {
  const combien = (n) => pluriel(n, 'critique', 'critiques');
  return `Qui a vu toute la série lui donne ${formaterNote(tout.moyenne)} en moyenne (${combien(tout.nombre)}) ; `
    + `qui s’est arrêté avant, ${formaterNote(avant.moyenne)} (${combien(avant.nombre)}).`;
}

/**
 * La répartition des notes : un histogramme en colonnes, et dessous, sur la même échelle, la note du site et sa
 * fourchette ; puis le désaccord, en clair. Une colonne est un bouton qui mène aux critiques de cette note
 * (`lireCellesA`) : son nom dit la note et leur nombre, et les notes que personne n'a données sont tues. Pour une série,
 * `selonLaFin` (selonLAvancement) sépare ceux qui sont allés au bout : ce sont souvent ceux qui l'aiment.
 */
function blocRepartition(resume, selonLaFin, lireCellesA) {
  const plusGrand = Math.max(...resume.distribution);
  const colonnes = resume.distribution.map((n, i) => {
    const note = NOTE_MIN + i;
    const dessin = [
      el('span', { classe: 'colonne-nombre', texte: n === 0 ? '' : String(n) }),
      el('span', { classe: 'colonne-piste' }, el('span', { classe: `colonne-barre ${classeDePart(n / plusGrand)}` })),
      el('span', { classe: 'colonne-note', texte: String(note) }),
    ];
    return n === 0 ? el('span', { classe: 'colonne colonne-vide', 'aria-hidden': 'true' }, dessin)
      : el('button', { type: 'button', classe: 'colonne', ecouter: { click: () => lireCellesA(note) },
        'aria-label': `Lire ${n === 1 ? 'la critique' : `les ${n} critiques`} à ${note} sur 10` }, dessin);
  });
  // La règle, sous les colonnes : la place d'une note entière est le centre de sa colonne, celle d'une note décimale
  // est entre deux colonnes.
  const hauteurs = NOTE_MAX - NOTE_MIN + 1;
  const place = (note) => classeDePart((note - NOTE_MIN + 0.5) / hauteurs);
  const { fourchette } = resume;
  const regle = el('span', { classe: 'regle', 'aria-hidden': 'true' }, [
    el('span', { classe: `regle-fourchette ${place(fourchette.bas)}` },
      el('span', { classe: `regle-bande ${classeDePart((fourchette.haut - fourchette.bas) / hauteurs)}` })),
    el('span', { classe: `regle-note ${place(resume.ponderee)}` }),
    el('span', { classe: `regle-etiquette ${place(resume.ponderee)}`,
      texte: `note du site ${formaterNote(resume.ponderee)}` }),
  ]);
  return el('section', { classe: 'bloc bloc-repartition', 'aria-labelledby': 'titre-repartition' }, [
    el('h2', { id: 'titre-repartition', texte: 'Répartition des notes' }),
    el('div', { classe: 'histogramme' }, [el('div', { classe: 'histogramme-colonnes' }, colonnes), regle]),
    el('p', { classe: 'desaccord', texte: phraseDuDesaccord(resume) }),
    selonLaFin === null ? null : el('p', { classe: 'selon-l-avancement', texte: direSelonLaFin(selonLaFin) }),
  ]);
}

/** Au plus trois points par camp : le reste se lit dans les critiques. */
const POINTS_PAR_CAMP = 3;
const CAMPS = Object.freeze([
  Object.freeze({ cle: 'pour', nom: 'Pour', classe: 'camp camp-pour', vide: 'Personne n’a encore écrit ce qui lui a plu.',
    aucun: 'Aucun point fort dans les critiques sans divulgâchis' }),
  Object.freeze({ cle: 'contre', nom: 'Contre', classe: 'camp camp-contre', vide: 'Personne n’a encore écrit de réserve.',
    aucun: 'Aucune réserve dans les critiques sans divulgâchis' }),
]);

/**
 * Le pour et le contre, face à face : ce que les critiques sans divulgâchis en disent, une ligne chacune, et de quoi
 * lire chacune en entier (`lire`). Un camp vide le dit, et ce que les critiques masquées taisent est compté.
 */
function blocFaceAFace(critiques, compte, lire) {
  const face = pourEtContre(critiques);
  return el('section', { classe: 'face-a-face', 'aria-labelledby': 'titre-face-a-face' }, [
    el('h2', { id: 'titre-face-a-face', texte: 'Le pour et le contre' }),
    el('div', { classe: 'camps' }, CAMPS.map((camp) => {
      const { points, masques } = face[camp.cle];
      const masquees = masques === 0 ? '' : `${masques} dans ${masques === 1 ? 'une critique masquée' : 'des critiques masquées'}`;
      const reste = points.length <= POINTS_PAR_CAMP ? '' : `${points.length - POINTS_PAR_CAMP} dans les critiques, plus bas`;
      const suite = [reste, masquees].filter((s) => s !== '').join(', ');
      return el('div', { classe: camp.classe }, [
        el('h3', { classe: 'camp-titre', texte: camp.nom }),
        points.length === 0
          ? el('p', { classe: 'camp-vide', texte: suite === '' ? camp.vide : `${camp.aucun} ; ${suite}.` })
          : el('ul', { classe: 'camp-points', role: 'list' }, points.slice(0, POINTS_PAR_CAMP).map((c) => {
            const qui = `${nomDeLAuteur(c, compte)}, ${c.note} sur 10`;
            return el('li', { classe: 'camp-point' }, [
              el('p', { classe: 'camp-texte', dir: 'auto', texte: c[camp.cle] }),
              el('div', { classe: 'camp-source' }, [
                el('button', { type: 'button', classe: 'camp-lien', 'aria-label': `Lire la critique de ${qui}`, texte: qui,
                  ecouter: { click: () => lire(c.id) } }),
                ' ',
                badgeDeCritique(c, compte),
              ]),
            ]);
          })),
        points.length === 0 || suite === '' ? null : el('p', { classe: 'camp-suite', texte: `Et ${suite}.` }),
      ]);
    })),
  ]);
}

function blocCriteres(resume) {
  const lignes = CRITERES.map(({ cle, nom }) => {
    const r = resume.criteres[cle];
    return el('tr', {}, [
      el('th', { scope: 'row', texte: nom }),
      el('td', { classe: 'cellule-barre' }, barre(r.moyenne === null ? 0 : r.moyenne / NOTE_MAX)),
      el('td', { classe: 'cellule-nombre', texte: formaterNote(r.moyenne) }),
      el('td', { classe: 'cellule-avis', texte: pluriel(r.nombre, 'avis', 'avis') }),
    ]);
  });
  return el('section', { classe: 'bloc bloc-criteres', 'aria-labelledby': 'titre-criteres' }, [
    el('h2', { id: 'titre-criteres', texte: 'Par critère' }),
    el('table', { classe: 'tableau-barres' }, [
      el('caption', { classe: 'visuellement-cache', texte: 'Moyenne de chaque critère, sur 10, et nombre d’avis' }),
      el('thead', {}, el('tr', {}, [
        el('th', { scope: 'col', texte: 'Critère' }),
        el('th', { scope: 'col' }, el('span', { classe: 'visuellement-cache', texte: 'Part' })),
        el('th', { scope: 'col', texte: 'Moyenne' }),
        el('th', { scope: 'col', texte: 'Avis' }),
      ])),
      el('tbody', {}, lignes),
    ]),
    el('p', { classe: 'aide' }, ['Les critères sont facultatifs : « pas d’avis » ne compte pas dans leur moyenne, et ils '
      + 'ne changent pas la note du site. ', ...lesMieuxNoteesParCritere()]),
  ]);
}

/** Ce qu'un geste a changé à la note, entre deux résumés de lectures.js ; '' quand on ne peut pas le savoir. */
function direLeChangement(avant, apres) {
  return avant === null || apres === null ? '' : direLEffet(avant, apres);
}

/** Modifier, supprimer ; `titre` : l'œuvre à nommer, là où l'on voit plusieurs de ses critiques, ou null sur sa fiche. */
function actionsDeMaCritique(critique, titre = null) {
  const zone = el('div', { classe: 'critique-actions' });
  const nommer = (geste) => (titre === null ? null : `${geste} ma critique sur ${titre}`);
  const modifier = el('a', { classe: 'bouton bouton-secondaire', href: adresseDEcriture(critique.oeuvre),
    'aria-label': nommer('Modifier'), texte: 'Modifier' });
  const supprimer = el('button', { type: 'button', classe: 'bouton bouton-danger', 'aria-label': nommer('Supprimer'), texte: 'Supprimer' });
  const normal = () => {
    zone.replaceChildren(modifier, supprimer);
  };
  supprimer.addEventListener('click', () => {
    const confirmer = el('button', { type: 'button', classe: 'bouton bouton-danger', texte: 'Confirmer la suppression',
      ecouter: { click: () => occuper(confirmer, 'Suppression en cours…', async () => {
        const avant = await resumeActuel(source, critique.oeuvre);
        const r = await source.supprimerCritique(critique.id);
        if (r.ok) {
          // Son texte redevient un brouillon : une suppression regrettée ne coûte rien tant que la page est ouverte.
          brouillons.garder(critique.oeuvre, saisieDe(critique), saisieVide());
          annonce = [`Votre critique${titre === null ? '' : ` sur ${titre}`} est supprimée. ${direLeChangement(avant, await resumeActuel(source, critique.oeuvre))} `,
            el('a', { classe: 'lien', href: adresseDEcriture(critique.oeuvre), texte: 'Reprendre son texte' })];
        } else {
          annonce = r.erreurs.map((e) => e.message).join(' ');
        }
        await afficher({ garderPosition: true });
      }) } });
    zone.replaceChildren(
      el('span', { classe: 'critique-question', texte: `Supprimer votre critique${titre === null ? '' : ` sur ${titre}`} ? ` }),
      confirmer,
      el('button', { type: 'button', classe: 'bouton bouton-secondaire', texte: 'Annuler',
        ecouter: { click: () => {
          normal();
          supprimer.focus();
        } } }),
    );
    confirmer.focus();
  });
  normal();
  return zone;
}

/** « J'ai vu ce film » : un bouton qui ouvre, puis referme, tout ce qui est masqué. */
function gesteDejaVu(oeuvre, nombre, dejaVu, avancer) {
  const masquees = nombre === 1 ? 'la critique masquée' : `les ${nombre} critiques masquées`;
  let vu = dejaVu;
  const geste = el('button', { type: 'button', classe: 'bouton bouton-secondaire deja-vu', ecouter: { click: () => {
    vu = !vu;
    avancer(vu ? 1 : 0);
    nommer();
  } } });
  const nommer = () => dire(geste, vu ? `Refermer ${masquees}`
    : `J’ai vu ${oeuvre.type === 'serie' ? 'cette série' : 'ce film'} : ouvrir ${masquees}`);
  nommer();
  return geste;
}

/** « Où en êtes-vous ? » : d'une série pas commencée à une série toute vue. */
function choixDeLAvancement(oeuvre, vues, avancer) {
  const nommer = (n) => (n === 0 ? 'pas commencée' : n === oeuvre.saisons ? 'toute vue' : `saison ${n}`);
  const choix = pastilles('Où en êtes-vous ?', 'avancement',
    Array.from({ length: oeuvre.saisons + 1 }, (_, n) => [String(n), nommer(n)]), String(vues),
    'pastilles-tri avancement', () => avancer(Number(choix.value)));
  return choix.groupe;
}

/** Les façons de ranger les critiques d'une œuvre ; celle en vigueur est toujours écrite au-dessus d'elles. */
const ORDRES = Object.freeze({
  recentes: { nom: 'Les plus récentes', comparer: parDateDecroissante },
  enthousiastes: { nom: 'Les plus enthousiastes', comparer: (a, b) => b.note - a.note || parDateDecroissante(a, b) },
  severes: { nom: 'Les plus sévères', comparer: (a, b) => a.note - b.note || parDateDecroissante(a, b) },
});

/**
 * Les critiques d'une œuvre : l'ordre au choix, écrit en clair ; un seul geste pour ouvrir celles qui divulgâchent
 * quand on a déjà vu l'œuvre, ou, pour une série, celles qui ne vont pas plus loin que soi ; et deux entrées d'ailleurs
 * dans la page : `lireCellesA(note)` ne garde que les critiques d'une note, `lire(id)` mène à l'une d'elles, ou à leur
 * titre sans `id`. `complete` : faux s'il en reste que la page n'a pas lues.
 */
function sectionDesCritiques(oeuvre, siennes, complete, resume, parAuteur, compte, invitation) {
  const titre = el('h2', { id: 'titre-critiques', tabindex: '-1',
    texte: complete ? `Critiques (${siennes.length})` : `Critiques (${siennes.length} lues, il y en a d’autres)` });
  // Chaque critique est construite une fois : la ranger ou la filtrer déplace son nœud, un rideau ouvert le reste.
  const cartes = new Map(siennes.map((c) => {
    const carte = critiqueComplete(c, oeuvre, compte, parAuteur.get(c.auteur), {
      actions: c.auteur === compte.id ? actionsDeMaCritique(c) : null,
      miseDeCote: estMiseDeCote(c, resume),
      viser: () => {
        noterAdresse(adresseDesCritiques(oeuvre.id, c.id), true);
        intituler(intituleDesCritiques(oeuvre, c, compte));
        lire(c.id);
      },
    });
    return [c.id, { ...carte, note: c.note, saison: c.saison ?? 1, li: el('li', {}, carte.noeud) }];
  }));
  let noteChoisie = null;
  const statut = el('p', { classe: 'critiques-ordre', role: 'status' });
  const retour = el('div', { classe: 'critiques-retour' });
  const liste = el('ol', { classe: 'liste-critiques', role: 'list' });

  function ranger() {
    const ordre = ORDRES[ordreDesCritiques];
    const montrees = siennes.filter((c) => noteChoisie === null || c.note === noteChoisie).sort(ordre.comparer);
    liste.replaceChildren(...montrees.map((c) => cartes.get(c.id).li));
    if (noteChoisie !== null) {
      dire(statut, montrees.length === 1
        ? `Seulement celle à ${noteChoisie} sur 10 : 1 sur ${siennes.length}.`
        : `Seulement celles à ${noteChoisie} sur 10 : ${montrees.length} sur ${siennes.length}, `
          + `${ordre.nom.toLowerCase()} d’abord.`);
    } else {
      dire(statut, siennes.length === 1 ? '' : `${ordre.nom} d’abord.`);
    }
    // Sans filtre, la pastille choisie dit déjà l'ordre à l'œil : la phrase ne sert qu'aux lecteurs d'écran.
    statut.classList.toggle('visuellement-cache', noteChoisie === null);
    retour.replaceChildren(...(noteChoisie === null ? [] : [toutes]));
  }

  const toutes = el('button', { type: 'button', classe: 'bouton bouton-secondaire', texte: 'Toutes les critiques',
    ecouter: { click: () => {
      noteChoisie = null;
      ranger();
      titre.focus();
    } } });
  const ordres = siennes.length === 1 ? null : pastilles('Lire d’abord', 'ordre',
    Object.entries(ORDRES).map(([cle, o]) => [cle, o.nom.toLowerCase()]), ordreDesCritiques, 'pastilles-tri', () => {
      ordreDesCritiques = ordres.value || 'recentes';
      ranger();
    });

  /** Mène à une critique, rendue d'abord visible si le choix d'une note la cachait ; sans `id`, au titre de toutes. */
  function lire(id = null) {
    if (id === null) {
      menerA(titre);
      return;
    }
    const { noeud, titre: titreDeLaCritique, note } = cartes.get(id);
    if (noteChoisie !== null && note !== noteChoisie) {
      noteChoisie = null;
      ranger();
    }
    menerA(noeud, titreDeLaCritique);
  }

  // Où l'on en est ouvre les rideaux qui ne révèlent rien de plus loin.
  const rideaux = [...cartes.values()].filter((x) => x.rideau !== null);
  const vues = () => avancement.get(oeuvre.id) ?? 0;
  const avancer = (saisons) => {
    avancement.set(oeuvre.id, saisons);
    rideaux.forEach((x) => x.rideau.ouvrir(x.saison <= saisons));
  };
  const jusquOu = rideaux.length === 0 ? null : oeuvre.saisons > 1 ? choixDeLAvancement(oeuvre, vues(), avancer)
    : gesteDejaVu(oeuvre, rideaux.length, vues() > 0, avancer);
  avancer(vues());

  ranger();
  return {
    noeud: el('section', { classe: 'fiche-critiques', 'aria-labelledby': 'titre-critiques' }, [
      titre,
      el('p', { classe: 'aide critiques-confiance' }, [
        `Personne n’a vérifié que leurs auteurs ont vu ${oeuvre.type === 'serie' ? 'la série' : 'le film'}. `,
        el('a', { classe: 'lien', href: adresseDeLaMethode('confiance'), texte: 'Ce que le site vérifie' })]),
      el('div', { classe: 'critiques-outils' }, [ordres?.groupe, jusquOu]),
      el('div', { classe: 'critiques-etat' }, [statut, retour]),
      liste,
      invitation,
    ]),
    lireCellesA: (note) => {
      // Toutes les critiques ont cette note : la liste entière est déjà la réponse.
      noteChoisie = siennes.every((c) => c.note === note) ? null : note;
      ranger();
      lire();
    },
    lire,
  };
}

/** Le lien de retour, en tête de page : il rend la page telle qu'on l'a quittée, et la place où l'on en était. */
function fil(href, texte) {
  return el('p', { classe: 'fil' }, el('a', { classe: 'lien-seul', href, texte: `← ${texte}`, ecouter: { click: () => {
    retourDemande = href;
  } } }));
}

/** Au catalogue tel qu'on l'a quitté, avec ses filtres. */
function filDuCatalogue() {
  return fil(dernierCatalogue, 'Retour au catalogue');
}

/**
 * Les voisines d'une œuvre, chacune avec sa note et ce qui les rapproche ; `classement` dans l'ordre des notes, pour
 * qu'à parenté égale la mieux notée passe d'abord. `lien` : où mène chaque carte.
 */
function cartesVoisines(oeuvre, classement, lien = undefined) {
  const parId = new Map(classement.map((x) => [x.oeuvre.id, x]));
  return voisines(oeuvre, classement.map((x) => x.oeuvre), 6).map(({ oeuvre: autre, communs }) => (
    { ...parId.get(autre.id), mention: `En commun : ${communs.join(', ')}`, href: lien?.(autre.id) }));
}

/** Trop de critiques pour les lire toutes : la page le dit, et ne calcule rien sur une partie d'entre elles. */
function blocTropDeCritiques(nombre) {
  return el('section', { classe: 'bloc bloc-note', 'aria-labelledby': 'titre-trop' }, [
    el('h2', { id: 'titre-trop', texte: 'Pas de note affichée' }),
    el('p', { texte: `Cette œuvre a plus de ${nombre} critiques. La page n’en lit que ${nombre}, qui ne sont pas forcément les plus `
      + 'récentes : une note calculée sur elles seules serait fausse.' }),
  ]);
}

/** Une œuvre que personne n'a critiquée : un seul bloc le dit, avec ce que les premières critiques changeront. */
function blocSansNote(oeuvre, mots) {
  return el('section', { classe: 'bloc bloc-note sans-note', 'aria-labelledby': 'titre-sans-note' }, [
    el('h2', { id: 'titre-sans-note', texte: 'En attente de notes' }),
    el('p', { texte: `Personne n’a encore écrit sur ${oeuvre.titre}, et le site n’invente pas de note. Elle `
      + 's’affichera dès la première critique, puis gagnera en poids :' }),
    legendeDesPaliers(),
    el('div', { classe: 'actions' }, [
      el('a', { classe: 'bouton bouton-plein', href: adresseDEcriture(oeuvre.id), texte: mots }),
      el('a', { classe: 'lien-seul', href: adresseDeLaMethode('note'), texte: 'Comment elle se calcule' }),
    ]),
  ]);
}

/** Le titre d'une fiche ouverte sur ses critiques, ou sur l'une d'elles. */
function intituleDesCritiques(oeuvre, critique, compte) {
  return `${oeuvre.titre} : ${critique === null ? 'les critiques' : laCritiqueDe(critique, compte)}`;
}

/** `aLire` : null pour la fiche, '' pour ses critiques, ou l'identifiant de l'une d'elles (adresses.js). */
async function vueOeuvre(id, aLire) {
  const oeuvre = await source.lireOeuvre(id);
  if (oeuvre === null) {
    return vueIntrouvable();
  }
  const [site, { critiques: siennes, complete, aPriori, parAuteur }, compte] = await Promise.all([
    lireLeSite(source), lireUneOeuvre(source, oeuvre.id), source.compteCourant(),
  ]);
  // Ce qui n'est pas complet ne se résume pas : ni note, ni rafale.
  const resume = resumer(complete ? siennes : [], aPriori);
  const comptees = siennes.filter((c) => !estMiseDeCote(c, resume));
  const mienne = siennes.some((c) => c.auteur === compte.id);
  const invitation = (premiere) => motsPourEcrire(brouillons.lire(oeuvre.id) !== null, mienne, premiere);
  const critiques = siennes.length === 0 ? null : sectionDesCritiques(oeuvre, siennes, complete, resume, parAuteur, compte,
    mienne ? null : el('p', { classe: 'critiques-invitation' }, el('a', { classe: 'bouton',
      href: adresseDEcriture(oeuvre.id), texte: invitation(false) })));

  const visee = siennes.find((c) => c.id === aLire) ?? null;
  const perdue = aLire !== null && aLire !== '' && visee === null;
  const aDire = annonce ?? (!perdue ? null : `Cette critique n’existe pas, ou n’existe plus${source.estUneDemonstration
    ? ' : celles que l’on écrit ici disparaissent quand on recharge la page.' : complete ? '.' : ', ou n’est pas parmi celles que la page a lues.'}`);
  const message = aDire === null ? null : el('div', { classe: 'annonce', role: 'status', tabindex: '-1' }, aDire);
  annonce = null;

  const noeud = el('div', { classe: `fiche ${couleursDe(oeuvre)}` }, [
    el('section', { classe: 'fiche-tete' }, [
      filDuCatalogue(),
      el('div', { classe: 'fiche-affiche' }, [affiche(oeuvre), alternativeDAffiche(oeuvre)]),
      el('div', { classe: 'fiche-infos' }, [
        titreDeVue(oeuvre.titre),
        el('p', { classe: 'fiche-surtitre', texte: `${typeEnClair(oeuvre)}, ${annees(oeuvre)}, ${oeuvre.pays.join(', ')}` }),
        el('p', { classe: 'fiche-sous-titre', texte: signatureDe(oeuvre) }),
      ]),
      // La note dès le premier écran ; son explication vient plus bas.
      el('div', { classe: 'fiche-note' }, [
        ligneNote(complete ? resume : null),
        // Les synthèses juste sous la note, avant tout le reste de la fiche : celle de l'IA, puis celle des avis de la page.
        encartDeLIA(oeuvre.wikidata, { connues: source.estUneDemonstration ? new Set(siennes.map((c) => c.id)) : null }),
        critiques === null ? null : encartDeSynthese(oeuvre.wikidata, comptees.filter((c) => !c.divulgache).length,
          { lire: critiques.lire, connues: new Set(siennes.map((c) => c.id)) }),
        el('div', { classe: 'fiche-gestes' }, [
          el('a', { classe: 'bouton bouton-plein', href: adresseDEcriture(oeuvre.id), texte: invitation(false) }),
          el('a', { classe: 'bouton bouton-secondaire', href: adresseDeComparaison(oeuvre.id), texte: 'Comparer' }),
        ]),
        el('ul', { classe: 'fiche-genres', role: 'list', 'aria-label': 'Genres' },
          oeuvre.genres.map((g) => el('li', { texte: g }))),
        oeuvre.resume === '' ? null : el('p', { classe: 'resume', texte: oeuvre.resume }),
        faits(oeuvre),
      ]),
    ]),
    ...(critiques === null ? [message, blocSansNote(oeuvre, invitation(true))] : [
      ...(complete ? [avisDeRafale(resume), el('div', { classe: 'fiche-notes' }, [blocNote(resume), blocPourquoi(resume)])]
        : [blocTropDeCritiques(siennes.length)]),
      blocFaceAFace(comptees, compte, critiques.lire),
      !complete ? null : el('div', { classe: 'fiche-notes' }, [blocRepartition(resume, selonLAvancement(comptees, oeuvre.saisons),
        critiques.lireCellesA), blocCriteres(resume)]),
      message,
      critiques.noeud,
    ]),
    rangee('Œuvres voisines', 'titre-voisines', cartesVoisines(oeuvre, classerLeSite(site)), 'D’après les faits du '
      + 'catalogue : une signature, un genre, un pays ou une époque en commun ; ce qui est rare compte davantage.'),
  ]);
  if (aLire === null || perdue || critiques === null) {
    return { titre: oeuvre.titre, noeud, focus: message };
  }
  return { titre: intituleDesCritiques(oeuvre, visee, compte), noeud, focus: message,
    arriver: () => critiques.lire(visee?.id) };
}

/** Le bas d'une fiche de l'agrégateur, quand le site a des comptes : { tete, noeud, focus }, le geste d'écrire et les critiques des membres. */
async function lesMembres(q) {
  const section = (enfants) => el('section', { classe: 'fiche-critiques', 'aria-labelledby': 'titre-critiques' }, [
    el('h2', { id: 'titre-critiques', tabindex: '-1', texte: 'Critiques des membres' }), ...enfants]);
  try {
    const oeuvre = await source.lireOeuvre(q);
    if (oeuvre === null) {
      return { tete: null, focus: null, noeud: section([el('p', { texte: 'On ne peut pas encore écrire sur ce titre : il n’est pas dans la liste ouverte aux critiques.' })]) };
    }
    const [{ critiques: siennes, complete, aPriori, parAuteur }, compte] = await Promise.all([lireUneOeuvre(source, q), source.compteCourant()]);
    const resume = resumer(complete ? siennes : [], aPriori);
    const invitation = motsPourEcrire(brouillons.lire(q) !== null, siennes.some((c) => c.auteur === compte.id), siennes.length === 0);
    const ecrire = (plein) => el('a', { classe: `bouton ${plein ? 'bouton-plein' : 'bouton-secondaire'}`, href: adresseDEcriture(q), texte: invitation });
    const message = annonce === null ? null : el('div', { classe: 'annonce', role: 'status', tabindex: '-1' }, annonce);
    annonce = null;
    const tete = el('div', { classe: 'fiche-gestes' }, ecrire(true));
    if (siennes.length === 0) {
      return { tete, focus: message, noeud: el('div', {}, [message, section([el('p', { texte: `Personne n’a encore écrit sur ${oeuvre.titre}.` }), el('p', {}, ecrire(false))])]) };
    }
    const critiques = sectionDesCritiques(oeuvre, siennes, complete, resume, parAuteur, compte, null);
    const lisibles = siennes.filter((c) => !c.divulgache && !estMiseDeCote(c, resume)).length;
    return { tete, focus: message, noeud: el('div', {}, [message,
      encartDeSynthese(q, lisibles, { lire: critiques.lire, connues: new Set(siennes.map((c) => c.id)) }),
      critiques.noeud,
      el('p', {}, el('a', { classe: 'lien-seul', href: adresseDUneOeuvre(q), texte: 'La note des membres et son détail' }))]) };
  } catch (erreur) {
    if (!estUnePanneDuServeur(erreur)) {
      throw erreur;
    }
    // Les comptes en panne n'emportent pas la fiche : les notes viennent d'un autre serveur.
    return { tete: null, focus: null, noeud: section([el('p', { texte: 'Les critiques des membres ne sont pas disponibles pour le moment.' })]) };
  }
}

/** La fiche d'un titre de l'agrégateur : la synthèse par IA sous sa note, l'accueil de la presse, puis, avec des comptes, les critiques des membres. */
async function vueTitre(q) {
  const [fiche, membres] = await Promise.all([agregateur.titre(q), source.estUneDemonstration ? null : lesMembres(q)]);
  const note = fiche.noeud.querySelector('.fiche-note');
  if (note === null) {
    return fiche;
  }
  avecAccueilCritique(fiche, q);
  note.append(encartDeLIA(q));
  if (membres === null) {
    return fiche;
  }
  if (membres.tete !== null) {
    note.append(membres.tete);
  }
  fiche.noeud.append(membres.noeud);
  return { ...fiche, focus: membres.focus };
}

async function vueEcrire(id) {
  const oeuvre = await source.lireOeuvre(id);
  if (oeuvre === null) {
    return vueIntrouvable();
  }
  const [oeuvres, siennes, compte] = await Promise.all([source.listerOeuvres(), lireLesMiennes(source), source.compteCourant()]);
  const titres = new Map(oeuvres.map((o) => [o.id, o.titre]));
  const mienne = siennes.find((c) => c.oeuvre === id) ?? null;
  return pageDEcriture({
    oeuvre,
    decor: {
      affiche: affiche(oeuvre),
      couleurs: couleursDe(oeuvre),
      retour: fil(ficheQuittee(id), 'Retour à la fiche'),
    },
    signature: comptes.signature(compte, mienne !== null),
    demonstration: source.estUneDemonstration,
    vues: avancement.get(id) ?? 0,
    mienne,
    autres: siennes.filter((c) => c.oeuvre !== id).map((c) => ({ titre: titres.get(c.oeuvre), note: c.note })),
    brouillons,
    publier: async (critique) => {
      const avant = await resumeActuel(source, id);
      const r = await source.enregistrerCritique(id, critique);
      if (r.ok) {
        brouillons.oublier(id);
        // Qui critique dit où il en est : la fiche ne le redemande pas.
        avancement.set(id, r.critique.saison ?? 1);
        annonce = `Votre critique est ${r.creee ? 'publiée' : 'modifiée'}${source.estUneDemonstration
          ? ' dans cette page (démonstration : rien n’est enregistré)' : ''}. ${direLeChangement(avant, await resumeActuel(source, id))}`;
        await quitterPourSaFiche(id);
        return r;
      }
      return { ...r, sortie: comptes.sortieApres(r.code) };
    },
    intituler,
  });
}

/** Des minutes en clair : « 52 min », « 2 h 12 », « 3 h ». */
function enHeures(minutes) {
  const [heures, reste] = [Math.floor(minutes / 60), minutes % 60];
  if (heures === 0) {
    return `${reste} min`;
  }
  return reste === 0 ? `${heures} h` : `${heures} h ${String(reste).padStart(2, '0')}`;
}

/** Le temps qu'une œuvre demande : pour une série, celui d'un épisode et celui de tous. */
function tempsDe(oeuvre) {
  if (oeuvre.duree === null) {
    return 'non renseignée';
  }
  if (oeuvre.type === 'serie' && oeuvre.episodes === null) {
    return `environ ${oeuvre.duree} min par épisode`;
  }
  return oeuvre.type === 'serie' ? `${oeuvre.episodes} épisodes d’environ ${oeuvre.duree} min, soit `
    + `${Math.round((oeuvre.episodes * oeuvre.duree) / 60)} h` : enHeures(oeuvre.duree);
}

/** Le verdict d'une comparaison : un titre, et une phrase qui dit ce qu'on peut en croire. */
function direLeVerdict(a, b) {
  const depart = departager(a.resume, b.resume);
  if (depart === null) {
    const sansNote = [a, b].filter((x) => x.resume.nombre === 0);
    return { titre: 'Pas encore de quoi les départager', phrase: sansNote.length === 2
      ? 'Ni l’une ni l’autre n’a encore de critique : le site n’invente pas de note.'
      : `${sansNote[0].oeuvre.titre} n’a pas encore de critique : le site n’invente pas de note.` };
  }
  const [noteA, noteB] = [formaterNote(a.resume.ponderee), formaterNote(b.resume.ponderee)];
  const chances = direLesChances(depart.chances);
  if (depart.tete === null) {
    return { titre: 'Trop proches pour les départager', phrase: noteA === noteB
      ? `${noteA} pour l’une comme pour l’autre : avec si peu de critiques, autant tirer à pile ou face.`
      : `${noteA} contre ${noteB} : cet ordre n’a que ${chances} de tenir avec beaucoup plus de critiques.` };
  }
  const tete = depart.tete === a.resume ? a : b;
  return {
    titre: depart.verdict === 'devant' ? `${tete.oeuvre.titre} est devant` : `Avantage à ${tete.oeuvre.titre}`,
    phrase: `${noteA} contre ${noteB} : ${chances} que cet ordre tienne avec beaucoup plus de critiques.`,
  };
}

/** Les deux notes et leurs fourchettes, sur la même règle de 1 à 10 ; le tableau dit la même chose en chiffres. */
function regleDuDuel(cotes) {
  const place = (note) => classeDePart((note - NOTE_MIN) / (NOTE_MAX - NOTE_MIN));
  return el('div', { classe: 'duel-regles', 'aria-hidden': 'true' }, [
    ...cotes.map(({ oeuvre, resume }) => el('div', { classe: 'duel-regle' }, [
      el('span', { classe: 'duel-regle-titre', texte: oeuvre.titre }),
      el('span', { classe: 'regle' }, resume.fourchette === null ? [] : [
        el('span', { classe: `regle-fourchette ${place(resume.fourchette.bas)}` }, el('span', {
          classe: `regle-bande ${classeDePart((resume.fourchette.haut - resume.fourchette.bas) / (NOTE_MAX - NOTE_MIN))}` })),
        el('span', { classe: `regle-note ${place(resume.ponderee)}` }),
        el('span', { classe: `regle-etiquette ${place(resume.ponderee)}`, texte: formaterNote(resume.ponderee) }),
      ]),
    ])),
    el('div', { classe: 'duel-axe' }, [NOTE_MIN, NOTE_MAX].map((n) => el('span', { texte: String(n) }))),
  ]);
}

/** Le critère où les deux œuvres s'écartent le plus, en une phrase, ou null si aucun n'a d'avis des deux côtés. */
function direLePlusGrandEcart(a, b) {
  const ecarts = CRITERES.map(({ cle, nom }) => ({ nom, notes: [a, b].map((x) => x.resume.criteres[cle].moyenne) }))
    .filter(({ notes }) => !notes.includes(null))
    .sort((x, y) => Math.abs(y.notes[0] - y.notes[1]) - Math.abs(x.notes[0] - x.notes[1]));
  if (ecarts.length === 0) {
    return null;
  }
  const [{ nom, notes }] = ecarts;
  return !estUnEcart(...notes) ? `Aucun critère ne les sépare d’au moins ${pluriel(SEUIL_D_ECART, 'point', 'points')}.`
    : `Ce qui les sépare le plus : ${nom.toLowerCase()}, ${formaterNote(notes[0])} contre ${formaterNote(notes[1])}.`;
}

/** Le tableau d'une comparaison : une ligne par point, son intitulé entre les deux valeurs. */
function tableauDuDuel(a, b) {
  const ligne = (nom, valeur) => el('tr', {}, [
    el('td', { classe: 'duel-valeur duel-gauche' }, valeur(a)),
    el('th', { scope: 'row', texte: nom }),
    el('td', { classe: 'duel-valeur' }, valeur(b)),
  ]);
  const critere = (cle) => ({ resume }) => {
    const r = resume.criteres[cle];
    return r.moyenne === null ? 'pas d’avis' : [
      el('strong', { texte: formaterNote(r.moyenne) }),
      barre(r.moyenne / NOTE_MAX),
      el('span', { classe: 'duel-avis', texte: pluriel(r.nombre, 'avis', 'avis') }),
    ];
  };
  return el('table', { classe: 'duel-tableau' }, [
    el('caption', { classe: 'visuellement-cache', texte: `${a.oeuvre.titre} et ${b.oeuvre.titre}, point par point` }),
    el('thead', {}, el('tr', {}, [
      el('th', { scope: 'col', classe: 'duel-gauche', texte: a.oeuvre.titre }),
      el('th', { scope: 'col' }, el('span', { classe: 'visuellement-cache', texte: 'Point comparé' })),
      el('th', { scope: 'col', texte: b.oeuvre.titre }),
    ])),
    el('tbody', {}, [
      ligne('Note du site', ({ resume }) => (resume.nombre === 0 ? 'pas encore'
        : el('strong', { texte: formaterNote(resume.ponderee) }))),
      ligne('Fourchette', ({ resume: { fourchette } }) => (fourchette === null ? '—'
        : `de ${formaterNote(fourchette.bas)} à ${formaterNote(fourchette.haut)}`)),
      ligne('Critiques', ({ resume }) => String(resume.nombre)),
      ligne('Désaccord', ({ resume }) => (resume.desaccord === null ? '—' : enPoints(resume.desaccord))),
      ...CRITERES.map(({ cle, nom }) => ligne(nom, critere(cle))),
      ligne('Durée', ({ oeuvre }) => tempsDe(oeuvre)),
      ligne('Année', ({ oeuvre }) => annees(oeuvre)),
      ligne('Pays', ({ oeuvre }) => oeuvre.pays.join(', ')),
      ligne('Genres', ({ oeuvre }) => oeuvre.genres.join(', ')),
      ligne('Signature', ({ oeuvre }) => oeuvre.auteurs.join(', ')),
    ]),
  ]);
}

/**
 * Ce qu'une œuvre a pour elle et contre elle, d'après ses critiques sans divulgâchis : deux points par camp au plus. Un
 * camp vide le dit : son silence ne doit pas passer pour un compliment à côté des réserves faites à l'autre œuvre.
 */
function enBref({ oeuvre, resume }, critiques, compte) {
  const face = pourEtContre(critiques.filter((c) => c.oeuvre === oeuvre.id && !estMiseDeCote(c, resume)));
  const points = CAMPS.flatMap(({ cle, nom, vide, aucun }) => (face[cle].points.length === 0
    ? el('li', { classe: 'aide', texte: face[cle].masques === 0 ? vide : `${aucun}.` })
    : face[cle].points.slice(0, 2).map((c) =>
      el('li', { classe: cle === 'pour' ? 'point point-pour' : 'point point-contre' }, el('div', {}, [
        el('span', { classe: 'visuellement-cache', texte: `${nom} : ` }),
        el('span', { classe: 'duel-point', dir: 'auto', texte: c[cle] }),
        el('p', { classe: 'camp-source' }, [
          el('a', { classe: 'camp-lien', href: adresseDesCritiques(oeuvre.id, c.id),
            'aria-label': `Lire la critique de ${nomDeLAuteur(c, compte)}, ${c.note} sur 10`,
            texte: `${nomDeLAuteur(c, compte)}, ${c.note} sur 10` }),
          ' ',
          badgeDeCritique(c, compte),
        ]),
      ])))));
  return el('div', { classe: 'duel-bref' }, [
    el('h3', { texte: oeuvre.titre }),
    resume.nombre === 0 ? el('p', { classe: 'aide', texte: 'Personne n’en a encore parlé.' })
      : el('ul', { classe: 'points', role: 'list' }, points),
    el('p', {}, el('a', resume.nombre === 0
      ? { classe: 'lien-seul', href: adresseDEcriture(oeuvre.id), texte: `Écrire la première critique de ${oeuvre.titre}` }
      : { classe: 'lien-seul', href: adresseDesCritiques(oeuvre.id), texte: `Lire les critiques de ${oeuvre.titre}` })),
  ]);
}

/** Deux œuvres face à face : le verdict et ce qu'on peut en croire, puis point par point, puis ce qu'on en dit. */
function duelComplet(a, b, critiques, compte) {
  const verdict = direLeVerdict(a, b);
  const ecart = direLePlusGrandEcart(a, b);
  return [
    el('section', { classe: 'duel', 'aria-labelledby': 'titre-verdict' }, [
      el('div', { classe: 'duel-verdict' }, [
        el('h2', { id: 'titre-verdict', texte: verdict.titre }),
        el('p', { texte: verdict.phrase }),
        regleDuDuel([a, b]),
        el('p', { classe: 'aide' }, ['En bande, la fourchette de chaque note. ',
          el('a', { classe: 'lien', href: adresseDeLaMethode('fourchette'), texte: 'Ce qu’elle veut dire' })]),
      ]),
      carteOeuvre(a),
      carteOeuvre(b),
    ]),
    el('section', { classe: 'bloc duel-points', 'aria-labelledby': 'titre-points' }, [
      el('h2', { id: 'titre-points', texte: 'Point par point' }),
      ecart === null ? null : el('p', { classe: 'duel-ecart', texte: ecart }),
      tableauDuDuel(a, b),
    ]),
    el('section', { 'aria-labelledby': 'titre-paroles' }, [
      el('h2', { id: 'titre-paroles', texte: 'Ce qu’en disent les critiques' }),
      el('div', { classe: 'duel-brefs' }, [a, b].map((x) => enBref(x, critiques, compte))),
    ]),
  ];
}

/** Rien de choisi, ou une seule œuvre : de quoi commencer. */
function debutDeComparaison(choisie, classement) {
  if (choisie !== undefined) {
    return [el('section', { 'aria-labelledby': 'titre-voisines' }, [
      el('h2', { id: 'titre-voisines', texte: `À comparer avec ${choisie.oeuvre.titre}` }),
      el('p', { classe: 'aide', texte: 'Ses voisines, d’après les faits du catalogue ; ou une autre, au choix, dans le menu.' }),
      grilleDOeuvres(cartesVoisines(choisie.oeuvre, classement, (id) => adresseDeComparaison(choisie.oeuvre.id, id))),
    ])];
  }
  if (classement.some((x) => x.resume === null)) {
    return [el('p', { classe: 'aide', texte: 'Choisissez deux œuvres : leurs critiques se liront à ce moment-là.' })];
  }
  return [el('section', { 'aria-labelledby': 'titre-duels' }, [
    el('h2', { id: 'titre-duels', texte: 'Des face-à-face pour commencer' }),
    el('ul', { classe: 'duel-cartes', role: 'list' }, faceAFace(classement, 4).map(({ a, b, communs }) =>
      el('li', {}, el('a', { classe: 'duel-carte', href: adresseDeComparaison(a.id, b.id) }, [
        el('span', { classe: 'duel-carte-affiches' }, [affiche(a), affiche(b)]),
        el('span', { classe: 'duel-carte-titre', texte: `${a.titre} ou ${b.titre} ?` }),
        el('span', { classe: 'carte-mention', texte: `En commun : ${communs.join(', ')}` }),
      ])))),
  ])];
}

/**
 * Comparer deux œuvres : les choisir dans deux menus, qui mettent à jour la comparaison sur place et son adresse.
 * Choisir d'un côté l'œuvre de l'autre les échange.
 */
async function vueComparer(ids) {
  const [site, compte] = await Promise.all([lireLeSite(source), source.compteCourant()]);
  const { oeuvres } = site;
  const classement = classerLeSite(site);
  const parId = new Map(classement.map((x) => [x.oeuvre.id, x]));
  if (!ids.every((id) => parId.has(id))) {
    return vueIntrouvable();
  }
  const options = [['', 'Choisir une œuvre'], ...[...oeuvres].sort((a, b) => a.titre.localeCompare(b.titre, 'fr'))
    .map((o) => [o.id, `${o.titre} (${annees(o)})`])];
  const choix = [ids[0] ?? '', ids[1] ?? ''];
  const menus = choix.map((id) => menu(options, id));
  const statut = el('p', { classe: 'visuellement-cache', role: 'status' });
  const resultat = el('div', { classe: 'comparer-resultat' });
  const choisies = () => choix.filter((id) => id !== '').map((id) => parId.get(id));
  const intitule = () => ['Comparer', choisies().map((x) => x.oeuvre.titre).join(' et ')].filter((t) => t !== '').join(' : ');

  // Les critiques des œuvres comparées : toutes celles du site quand on les a, sinon celles des deux choisies, lues à la demande.
  const lues = new Map();
  const manquantes = () => (site.complet || choisies().length < 2 ? [] : choix.filter((id) => !lues.has(id)));

  async function lireLesManquantes() {
    await Promise.all(manquantes().map(async (id) => {
      const { critiques, complete, aPriori } = await lireUneOeuvre(source, id);
      lues.set(id, critiques);
      parId.get(id).resume = complete ? resumer(critiques, aPriori) : null;
    }));
  }

  function montrer() {
    const [a, b] = choisies();
    resultat.replaceChildren(...(b === undefined ? debutDeComparaison(a, classement)
      : [a, b].some((x) => x.resume === null) ? [el('p', { classe: 'avertissement', texte: 'L’une de ces œuvres a trop de critiques pour '
        + 'que la page les lise toutes : la comparaison serait fausse.' })]
        : duelComplet(a, b, site.complet ? site.critiques : choix.flatMap((id) => lues.get(id)), compte)));
  }

  /** Montre le choix en cours et le dit ; après une lecture, seulement s'il n'a pas changé entre-temps. */
  function annoncer() {
    montrer();
    const [a, b] = choisies();
    dire(statut, b === undefined ? '' : `${a.oeuvre.titre} et ${b.oeuvre.titre}${[a, b].some((x) => x.resume === null) ? ''
      : ` : ${direLeVerdict(a, b).titre}`}.`);
  }

  let retouche = null;
  menus.forEach((entree, i) => entree.addEventListener('change', () => {
    if (entree.value !== '' && entree.value === choix[1 - i]) {
      choix[1 - i] = choix[i];
      menus[1 - i].value = choix[i];
    }
    choix[i] = entree.value;
    if (manquantes().length === 0) {
      annoncer();
    } else {
      const voulu = choix.join();
      dire(statut, 'Lecture des critiques…');
      lireLesManquantes().then(() => (choix.join() === voulu ? annoncer() : null), () => {
        if (choix.join() === voulu) {
          resultat.replaceChildren();
          dire(statut, 'Les critiques n’ont pas pu être lues. Choisissez de nouveau pour réessayer.');
        }
      });
    }
    // Hésiter dans le même menu ne fait qu'une étape dans l'historique.
    noterAdresse(adresseDeComparaison(...choix.filter((id) => id !== '')), retouche === i);
    retouche = i;
    intituler(intitule());
  }));

  await lireLesManquantes();
  montrer();
  const noeud = el('div', { classe: 'comparer' }, [
    filDuCatalogue(),
    titreDeVue('Comparer deux œuvres'),
    el('form', { classe: 'comparer-choix', 'aria-label': 'Les deux œuvres', ecouter: { submit: (e) => e.preventDefault() } }, [
      champ('Première œuvre', menus[0]),
      champ('Seconde œuvre', menus[1]),
    ]),
    statut,
    resultat,
  ]);
  return { titre: intitule(), noeud };
}

/** Deux listes côte à côte : ce que le site contrôle avant de compter une critique, et ce qu'il ne sait pas. */
function listesDesControles() {
  const liste = (id, titre, classe, lignes) => el('div', {}, [
    el('h3', { id, texte: titre }),
    el('ul', { classe: `controles-liste ${classe}`, 'aria-labelledby': id }, lignes.map((texte) => el('li', { texte }))),
  ]);
  return el('div', { classe: 'controles' }, [
    liste('titre-verifie', 'Vérifié', 'controles-oui', [
      'Une seule critique par compte et par œuvre.',
      `Un texte d’au moins ${LONGUEUR_MIN} caractères visibles, sans caractère invisible trompeur.`,
      'Le rythme auquel les critiques arrivent : une rafale est mise de côté, et la fiche le dit.',
      'Seul l’auteur d’une critique peut la modifier ou la supprimer.',
    ]),
    liste('titre-non-verifie', 'Pas vérifié', 'controles-non', [
      'Que l’auteur a vu l’œuvre, ni jusqu’à quelle saison : c’est lui qui le dit.',
      'Que deux comptes sont deux personnes.',
      'Que l’auteur n’y a aucun intérêt : ni payé, ni proche de ceux qui l’ont faite.',
      'Qu’une critique affichée sans rideau ne révèle rien.',
    ]),
  ]);
}

/** `sujet` : la règle où mener (adresses.js), ou null pour le haut de la page. */
async function vueMethode(sujet) {
  const { critiques, complet } = await lireLeSite(source);
  const { aPriori: m, parts, parCritere } = aPrioriDuSite(critiques);
  const exempleUne = (POIDS_A_PRIORI * m + NOTE_MAX) / (POIDS_A_PRIORI + 1);
  // Trente critiques à 8,5, puis cent à 1 : calculé, car m bouge avec les critiques écrites pendant la visite.
  const exempleAttaquee = (POIDS_A_PRIORI * m + 30 * 8.5 + 100 * 1) / (POIDS_A_PRIORI + 130);
  const moyennesDesCriteres = CRITERES.map(({ cle, nom }) => `${nom.toLowerCase()} ${formaterNote(parCritere[cle])}`).join(', ');
  // Le numéro de chaque règle est dessiné par la feuille de style ; son adresse vient d'une liste, dans le même ordre.
  const titres = [];
  const section = (titre, paragraphes) => {
    const rang = titres.length;
    titres.push(el('h2', { id: `methode-${SUJETS_DE_LA_METHODE[rang]}`, tabindex: '-1', texte: titre }));
    return el('section', { classe: 'bloc etape' }, [
      titres[rang],
      ...paragraphes.map((p) => (p instanceof Node ? p : el('p', { texte: p }))),
    ]);
  };
  const noeud = el('div', { classe: 'methode' }, [
    el('div', { classe: 'methode-tete' }, [
      titreDeVue('Comment les notes sont calculées'),
      el('p', { classe: 'chapeau', texte: 'Tous les calculs sont faits dans un module à part (notes.js), essayé par '
        + 'des tests automatiques. Rien n’est caché : voici chaque règle en clair.' }),
    ]),
    el('div', { classe: 'etapes' }, [
      section('La note du site : une moyenne pondérée', [
        'Une moyenne simple donne trop de poids aux premières notes : une seule critique à 10 placerait une œuvre en '
        + 'tête. La note du site fait donc comme si chaque œuvre recevait d’avance quelques notes égales à la moyenne '
        + 'de tout le site.',
        el('p', { classe: 'formule', texte: 'note du site = (C × m + somme des notes) ÷ (C + n)' }),
        `Ici, C = ${POIDS_A_PRIORI} (le poids de l’a priori), m = ${formaterNote(m)} (${complet
          ? `la moyenne de toutes les critiques du site en ce moment ; ${formaterNote(NOTE_NEUTRE)} quand il n’y en a aucune`
          : 'le milieu de l’échelle, faute de lire toutes les critiques du site'}) et n est le nombre `
        + 'de critiques de l’œuvre. Avec peu de critiques, la note reste près de m ; avec beaucoup, elle rejoint la '
        + 'moyenne simple.',
        el('p', { classe: 'exemple' }, [
          el('span', { classe: 'exemple-etiquette', texte: 'Exemple' }),
          el('span', { classe: 'exemple-phrase' }, [
            el('span', { classe: 'visuellement-cache', texte: ' : ' }),
            `une œuvre qui n’a qu’une critique, à 10, obtient (${POIDS_A_PRIORI} × ${formaterNote(m)} + 10) ÷ `
            + `${POIDS_A_PRIORI + 1} =`,
          ]),
          el('strong', { classe: 'exemple-resultat', texte: formaterNote(exempleUne) }),
        ]),
      ]),
      section('La fourchette : ce que la note ne sait pas encore', [
        'Trois critiques ne suffisent pas à connaître une œuvre. La fiche dit donc entre quelles notes la sienne '
        + 'finirait, 9 chances sur 10, si beaucoup d’autres critiques arrivaient du même public.',
        el('p', { classe: 'formule', texte: 'fourchette = note ± 1,645 × √(variance ÷ (C + n + 1))' }),
        `La variance est celle des notes du mélange : les ${POIDS_A_PRIORI} notes d’avance, réparties comme toutes `
        + 'celles du site, et celles de l’œuvre. La fourchette se resserre à mesure que les critiques arrivent :',
        el('dl', { classe: 'chiffres' }, [1, 20, 1000].map((n) => chiffre(
          `${n.toLocaleString('fr-FR')} ${n === 1 ? 'critique' : 'critiques'}`,
          `± ${formaterNote(demiFourchetteAttendue(n, parts))}`))),
        'Deux œuvres qui affichent la même note ont donc le même rang : un centième de point ne départage personne.',
        el('p', {}, ['Pour ', el('a', { classe: 'lien', href: adresseDeComparaison(), texte: 'comparer deux œuvres' }),
          ', regarder si leurs fourchettes se recouvrent serait un piège : elles peuvent se recouvrir alors que l’ordre est '
          + 'presque sûr. Le site calcule plutôt les chances que cet ordre tienne si beaucoup d’autres critiques arrivaient. '
          + `Sous ${SEUILS_D_AVANCE.avantage * 100} %, elles sont trop proches pour les départager. À partir de `
          + `${SEUILS_D_AVANCE.devant * 100} %, l’une est devant. Entre les deux, elle a l’avantage.`]),
        'Ce que ni la note ni la fourchette ne corrigent : on choisit ce qu’on va voir, et l’on écrit surtout quand on '
        + 'a beaucoup aimé ou détesté. Une note dit ce qu’en pensent ceux qui ont écrit, pas tout le monde.',
      ]),
      section('Les rafales : quand trop de critiques arrivent d’un coup', [
        'Une note pondérée ne résiste pas au nombre : trente critiques sincères à 8,5, puis cent à 1, et elle tombe à '
        + `${formaterNote(exempleAttaquee)}. Le site regarde donc à quel rythme les critiques de chaque œuvre arrivent.`,
        `Il y a rafale quand, en ${REGLE_DES_RAFALES.fenetre} jours, au moins ${REGLE_DES_RAFALES.minimum} critiques arrivent, au `
        + `moins ${REGLE_DES_RAFALES.fois} fois plus vite que d’habitude, avec une moyenne à au moins ${REGLE_DES_RAFALES.ecart} points de `
        + 'celle d’avant. Toutes les critiques de ces jours-là sont alors mises de côté, dans les deux sens, sans regarder '
        + 'leur note. Rien n’est supprimé : elles se lisent, la fiche dit combien elles sont et ce que serait la note avec '
        + 'elles, et une personne doit dire si c’est une attaque ou un nouveau public.',
        'Les limites de cette règle :',
        el('ul', { classe: 'limites' }, [
          'Elle ne voit ni une attaque patiente, ni celle qui vise une œuvre toute neuve, dont on ne sait pas encore ce qui '
          + 'est habituel.',
          'Elle met aussi de côté les critiques sincères de ces jours-là, tant que personne n’a tranché. Or personne ne '
          + 'tranche encore, et aucun délai n’est fixé : une rafale provoquée peut donc faire taire un vrai public.',
          'Son repère bouge : le rythme et la moyenne d’avant comptent tout ce qui n’a pas été repéré. Une vague restée '
          + 'sous les seuils les déplace pour la suivante.',
          `Une vague qui écarte la moyenne de moins de ${REGLE_DES_RAFALES.ecart} points n’est jamais une rafale, quel que `
          + 'soit son nombre : elle compte dans la note, et dans la moyenne du site, qui pèse sur les œuvres peu critiquées.',
        ].map((texte) => el('li', { texte }))),
        bancDEssai({ aPriori: m, parts }),
      ]),
      section('Ce que la fiche montre aussi', [
        'Le désaccord : de combien de points deux critiques de l’œuvre, prises au hasard, s’écartent en moyenne. Des '
        + `avis partagés à partir de ${formaterNote(SEUILS_DE_DESACCORD.partages)}, opposés à partir de `
        + `${formaterNote(SEUILS_DE_DESACCORD.opposes)} : une moyenne de 7 peut cacher des 7 comme des 10 et des 4. Le `
        + 'catalogue sait ranger les œuvres par désaccord, avec la même avance que la note.',
        'Les critiques vont de la plus récente à la plus ancienne ; on peut lire d’abord les plus enthousiastes ou les '
        + 'plus sévères. Pas de vote « utile » : on trouve surtout utile l’avis qu’on avait déjà.',
        'La fiabilité dépend du nombre de critiques ; la fiche la montre en trois témoins :',
        legendeDesPaliers(),
      ]),
      section('Une critique argumentée', [
        `Une note ne compte que si elle s’accompagne d’un texte d’au moins ${LONGUEUR_MIN} caractères visibles (les `
        + 'espaces répétés comptent pour un ; les caractères invisibles et les accents ajoutés sur une lettre ne '
        + `comptent pas), et de ${LONGUEUR_MAX.toLocaleString('fr-FR')} caractères au plus. Une seule critique par `
        + 'compte et par œuvre : en écrire une autre remplace la première.',
        'Elle s’écrit sur sa propre page, sans la note du site ni les autres critiques : un premier avis attire les '
        + 'suivants. Et la note s’y donne en dernier, une fois les mots et les critères posés.',
        `Elle peut résumer son pour et son contre, d’une ligne chacun (${POINT_MAX} caractères au plus). La fiche les met `
        + 'face à face : le pour des plus enthousiastes d’abord, le contre des plus sévères d’abord, et rien de ce '
        + 'qu’écrit une critique qui révèle l’intrigue.',
      ]),
      section('Les notes par critère', [
        el('ul', { classe: 'critique-criteres criteres-methode', 'aria-label': 'Les critères' },
          CRITERES.map(({ nom }) => el('li', { classe: 'critere', texte: nom }))),
        'Scénario, interprétation, image et son, rythme : chacun de 1 à 10, ou « pas d’avis ». La moyenne d’un '
        + 'critère ne compte que les critiques qui l’ont noté, et les critères ne changent pas la note du site : ils '
        + 'l’expliquent.',
        `Le catalogue se range aussi par critère, avec la règle de la note : ${POIDS_A_PRIORI} notes d’avance, égales à la `
        + `moyenne du site pour ce critère (${moyennesDesCriteres}). La carte dit combien de personnes l’ont noté.`,
      ]),
      section('Les divulgâchis', [
        'L’auteur indique si sa critique révèle l’intrigue. Une telle critique est repliée sur la fiche, et l’accueil ne '
        + 'montre rien de ce qu’elle dit : on l’ouvre seulement si on le veut.',
      ]),
      section('Ce que le site vérifie, et ce qu’il ne vérifie pas', [
        listesDesControles(),
        'Dans cette démonstration, ces contrôles ne tournent que dans votre navigateur ; un vrai site les referait sur '
        + 'son serveur. Les critiques signées « compte-demo-… » sont des exemples écrits pour elle, pas des avis de vrais '
        + 'spectateurs ; les vôtres restent dans la page et disparaissent au rechargement. Ni compte, ni connexion, ni '
        + 'publicité, ni traceur, ni appel à un site extérieur.',
      ]),
    ]),
  ]);
  return { titre: 'Le barème', noeud,
    arriver: sujet === null ? undefined : () => menerA(titres[SUJETS_DE_LA_METHODE.indexOf(sujet)]) };
}

/** Une adresse inconnue : ce qui s'est passé, et de quoi repartir. */
function vueIntrouvable() {
  const noeud = el('div', { classe: 'introuvable' }, [
    titreDeVue('Page introuvable'),
    el('p', { classe: 'chapeau', texte: 'Cette adresse ne mène à aucune page du site.' }),
    el('p', {}, el('a', { classe: 'bouton bouton-plein', href: '#/', texte: 'Revenir à l’accueil' })),
  ]);
  return { titre: 'Page introuvable', noeud };
}

// ---------------------------------------------------------------------------------------------------------------
// Routeur

// Ce que la page met dans l'historique de l'onglet, pour y reconnaître un retour : rien d'autre.
const MARQUE = Object.freeze({ vue: true });
// La même, pour la page où l'on écrit quand l'étape d'avant est la fiche de son œuvre : publier y ramène.
const MARQUE_APRES_LA_FICHE = Object.freeze({ vue: true, apresLaFiche: true });
// La place où l'on en était dans chaque page de la visite, par adresse ; en mémoire seulement.
const positions = new Map();
// De même, jusqu'où chaque rangée d'une page avait défilé de côté : { identifiant : pixels }.
const rangees = new Map();
let adresseAffichee = null;
// La dernière fiche affichée : une œuvre en a deux quand le site a des comptes, et l'on revient à celle d'où l'on est parti.
let derniereFiche = null;
// Le catalogue tel qu'on l'a quitté, et l'adresse que le lien « Retour » vient de demander.
let dernierCatalogue = adresseDuCatalogue(FILTRES_VIDES);
let retourDemande = null;

/**
 * Écrit l'adresse du nouvel état de la page, sans la recharger : une étape de plus pour le bouton Précédent, ou la même
 * étape retouchée. Une adresse passe la même règle qu'un lien ; refusée, elle n'est pas écrite, et la page reste là.
 */
function noterAdresse(adresse, retoucher) {
  if (!lienPermis(adresse)) {
    console.error('Adresse refusée.');
    return;
  }
  positions.set(adresseAffichee, window.scrollY);
  if (retoucher) {
    history.replaceState(MARQUE, '', adresse);
  } else {
    history.pushState(MARQUE, '', adresse);
  }
  adresseAffichee = adresse;
}

/** Vrai quand on revient à une page (Précédent, Suivant) ; celle où l'on arrive par un lien reçoit la marque. */
function estUnRetour(route) {
  if (history.state !== null) {
    return true;
  }
  const avant = lireAdresse(adresseAffichee ?? '');
  const depuisSaFiche = route.nom === 'ecrire' && ((avant.nom === 'oeuvre' && avant.id === route.id) || (avant.nom === 'titre' && avant.q === route.id));
  history.replaceState(depuisSaFiche ? MARQUE_APRES_LA_FICHE : MARQUE, '');
  return false;
}

/** La fiche d'une œuvre où ramener : celle que l'on a vue en dernier, sinon la sienne. */
const ficheQuittee = (id) => (derniereFiche?.id === id ? derniereFiche.adresse : adresseDUneOeuvre(id));

/**
 * Une critique est publiée : retour à la fiche. Si l'on en venait, c'est l'étape d'avant ; sinon elle prend la place de
 * la page où l'on écrivait. Dans les deux cas, le bouton Précédent ne ramène pas à un formulaire déjà envoyé.
 */
async function quitterPourSaFiche(id) {
  if (history.state?.apresLaFiche === true) {
    history.back();
  } else {
    noterAdresse(ficheQuittee(id), true);
    await afficher();
  }
}

function estALEcran(noeud) {
  const { top, bottom } = noeud.getBoundingClientRect();
  return bottom > 0 && top < window.innerHeight;
}

/**
 * Va à une adresse du site sans passer par un lien : une recherche lancée depuis l'accueil. La page quittée reste affichée, sans
 * bouger, jusqu'à ce que la nouvelle soit prête ; celle-ci arrive en haut, comme après un lien. `remplacer` : elle prend
 * la place de la page quittée, et le bouton Précédent ne ramène pas à celle-ci.
 */
function allerA(adresse, { remplacer = false } = {}) {
  const quittee = adresseAffichee;
  noterAdresse(adresse, remplacer);
  adresseAffichee = quittee;
  return afficher({ nouvelle: true });
}

const agregateur = creerVues({
  allerA,
  noterAdresse,
  intituler,
  fil,
  recommencer: () => afficher({ nouvelle: true }),
  // Vrai tant que la page affichée est bien celle de l'adresse : pas quand on vient de cliquer pour en partir.
  enPlace: () => location.hash === adresseAffichee,
}, vueIntrouvable);

const comptes = creerComptes(source, {
  afficher: () => afficher(),
  allerA: (adresse) => allerA(adresse, { remplacer: true }),
  depart: () => lireAdresse(adresseAffichee ?? ''),
  intituler,
  annoncer: (message) => {
    annonce = message;
  },
  prendreAnnonce: () => {
    const message = annonce;
    annonce = null;
    return message;
  },
  brouillons,
  oublierLaVisite: () => avancement.clear(),
  actions: actionsDeMaCritique,
  date: formaterDate,
  parDate: parDateDecroissante,
  extrait,
});

/** Les pages où l'on voit des critiques inventées : le bandeau « Démonstration » les coiffe, et elles seules ; aucune sur le langage. */
function estUneDemonstration({ nom, sujet }) {
  return source.estUneDemonstration
    && (['demonstration', 'catalogue', 'oeuvre', 'ecrire', 'comparer'].includes(nom) || (nom === 'methode' && sujet !== null));
}

function construire(route) {
  switch (route.nom) {
    case 'accueil':
      return agregateur.accueil();
    case 'liste':
      return agregateur.liste(route.filtres);
    case 'titre':
      return vueTitre(route.q);
    case 'demonstration':
      return route.page === null ? vueAccueil() : vueMethode(null);
    case 'catalogue':
      return vueCatalogue(route.filtres);
    case 'comparer':
      return vueComparer(route.ids);
    case 'ecrire':
      return vueEcrire(route.id);
    case 'methode':
      return route.sujet === null ? agregateur.methode() : vueMethode(route.sujet);
    case 'oeuvre':
      return vueOeuvre(route.id, route.critique);
    case 'inscription':
    case 'connexion':
    case 'profil':
    case 'deconnexion':
      return comptes[route.nom]();
    default:
      return vueIntrouvable();
  }
}

/** Le lien de l'en-tête où l'on est ; aucun dans la démonstration. */
function marquerLienActif(actif) {
  for (const lien of document.querySelectorAll('.navigation a[data-lien]')) {
    if (lien.dataset.lien === actif) {
      lien.setAttribute('aria-current', 'page');
    } else {
      lien.removeAttribute('aria-current');
    }
  }
}

function intituler(titre) {
  document.title = `${titre} · ${SITE.nom}`;
}

/** L'adresse de la fiche qu'une page affiche, d'un titre de l'agrégateur ou d'une œuvre de la démonstration ; null pour une autre page. */
function ficheDe(route) {
  return route.nom === 'titre' ? adresseDUnTitre(route.q) : route.nom === 'oeuvre' ? adresseDUneOeuvre(route.id) : null;
}

/**
 * L'affiche d'une fiche (son adresse) dans la page affichée : en grand si c'est elle, sinon sur la première carte visible qui y
 * mène. C'est elle que l'on suit des yeux d'une page à l'autre.
 */
function afficheSuivie(fiche, route) {
  if (ficheDe(route) === fiche) {
    return vue.querySelector('.fiche-affiche .affiche');
  }
  return [...vue.querySelectorAll('a.carte')].filter((a) => a.getAttribute('href') === fiche)
    .map((a) => a.querySelector('.affiche')).find(estALEcran) ?? null;
}

const entete = document.querySelector('.entete');
const attente = document.getElementById('attente');
/** Au-delà de cette attente, en millisecondes, l'en-tête montre que la page demandée arrive : l'ancienne est encore là. */
const PATIENCE = 200;
let patience;

function faireAttendre(oui) {
  clearTimeout(patience);
  if (oui) {
    patience = setTimeout(() => {
      entete.classList.add('entete-attend');
      dire(attente, 'Chargement…');
    }, PATIENCE);
  } else {
    dire(attente, '');
    entete.classList.remove('entete-attend');
  }
}

/** `garderPosition` : la même page, refaite sur place ; `nouvelle` : on y va, même si son étape porte déjà sa marque. */
async function afficher({ garderPosition = false, nouvelle = false } = {}) {
  numeroDeRendu += 1;
  const numero = numeroDeRendu;
  faireAttendre(true);
  const adresse = location.hash;
  const route = lireAdresse(adresse);
  const quittee = adresseAffichee;
  const retour = !nouvelle && (estUnRetour(route) || retourDemande === adresse);
  retourDemande = null;
  if (!garderPosition) {
    positions.set(quittee, window.scrollY);
    rangees.set(quittee, Object.fromEntries(lesRangees().map((liste) => [liste.id, liste.scrollLeft])));
  }
  let contenu;
  try {
    contenu = await construire(route);
  } catch (erreur) {
    if (estUnePanneDuServeur(erreur)) {
      contenu = comptes.panne(erreur);
    } else {
      console.error(erreur);
      contenu = {
        titre: 'Erreur',
        noeud: el('div', {}, [titreDeVue('Une erreur est survenue'),
          el('p', { texte: 'La page n’a pas pu être affichée. Rechargez-la pour recommencer.' })]),
      };
    }
  }
  if (numero !== numeroDeRendu) {
    return;
  }
  faireAttendre(false);
  // Le fondu du navigateur remplace l'entrée de la page. À l'ouverture du site, rien ne précède : elle garde la sienne.
  const enFondu = !premierAffichage && !garderPosition && typeof document.startViewTransition === 'function';
  if (!enFondu && !garderPosition && !retour && contenu.arriver === undefined) {
    // L'arrivée sur une page : elle monte en fondu (la feuille de style coupe ce mouvement si l'on demande moins
    // d'animations), sauf quand l'adresse vise un endroit précis, qu'il décalerait. La classe part ensuite, pour que les
    // filtres et les mises à jour de la page ne rejouent rien.
    const noeud = contenu.noeud;
    noeud.classList.add('entree');
    noeud.addEventListener('animationend', (evenement) => {
      if (evenement.target === noeud) {
        noeud.classList.remove('entree');
      }
    });
  }
  const quitte = lireAdresse(quittee ?? '');
  const suivie = [route, quitte].map(ficheDe).find((fiche) => fiche !== null);
  const partages = enFondu && suivie !== undefined
    ? [{ nom: 'affiche', avant: afficheSuivie(suivie, quitte), apres: () => afficheSuivie(suivie, route) }] : [];
  await passer(() => {
    if (numero === numeroDeRendu) {
      poserLaVue({ contenu, adresse, route, quittee, retour, garderPosition });
    }
  }, { partages, direct: !enFondu });
}

const lesRangees = () => [...vue.querySelectorAll('.rangee-liste')];

/** Met la page construite à la place de l'ancienne, d'un coup : le contenu, le titre, la place, le focus. */
function poserLaVue({ contenu, adresse, route, quittee, retour, garderPosition }) {
  const position = window.scrollY;
  vue.replaceChildren(contenu.noeud);
  contenu.pose?.();
  adresseAffichee = adresse;
  derniereFiche = ficheDe(route) === null ? derniereFiche : { id: route.q ?? route.id, adresse: ficheDe(route) };
  intituler(contenu.titre);
  marquerLienActif(contenu.lien);
  bandeau.hidden = !estUneDemonstration(route);
  if (contenu.focus) {
    // Un message attend (une critique publiée, supprimée) : c'est lui qu'on vient voir, où qu'on ait été dans la page.
    menerA(contenu.focus);
  } else if (garderPosition) {
    window.scrollTo(0, position);
  } else if (contenu.arriver && !retour) {
    // L'adresse mène à un endroit de la page : c'est là qu'on arrive, même quand on ouvre le site par elle.
    contenu.arriver();
  } else if (!premierAffichage) {
    window.scrollTo(0, retour ? positions.get(adresse) ?? 0 : 0);
    if (retour) {
      lesRangees().forEach((liste) => {
        liste.scrollLeft = rangees.get(adresse)?.[liste.id] ?? 0;
      });
    }
    // Après un changement de page (pas au premier affichage), le titre reçoit le focus : un lecteur d'écran annonce
    // la nouvelle page. Un retour rend le focus au lien par lequel on était parti (ou à un lien vers la même fiche, si
    // l'on y est passé à l'adresse d'une critique) ; d'un état du catalogue à l'autre, il va au nombre d'œuvres.
    const quitte = lireAdresse(quittee);
    const ancres = retour ? [...vue.querySelectorAll('a')] : [];
    const liensVers = (visee) => ancres.filter((a) => a.getAttribute('href') === visee);
    const liens = [...liensVers(quittee), ...(quitte.nom === 'oeuvre' ? liensVers(adresseDUneOeuvre(quitte.id)) : [])];
    const repere = liens.find(estALEcran) ?? liens[0] ?? (retour && quitte.nom === route.nom ? contenu.repere : undefined);
    (repere ?? vue.querySelector('h1'))?.focus({ preventScroll: true });
  }
  premierAffichage = false;
  // Une page refaite sur place, ou retrouvée, est déjà connue : elle ne rejoue pas son arrivée. Toujours après le défilement : c'est
  // ce qui est à l'écran qui s'anime.
  if (!garderPosition && !retour) {
    mettreEnMouvement(vue);
  }
}

// ---------------------------------------------------------------------------------------------------------------
// Thème : la salle (sombre, l'identité du site, par défaut), la séance en plein air (clair) ou celui du système
// (auto). mouvements/ouverture.js l'a posé avant le premier affichage ; ici, le bouton qui en change et le garde.

const NOMS_DES_THEMES = Object.freeze({ sombre: 'sombre', clair: 'clair', auto: 'automatique, celui du système' });
const THEMES = Object.keys(NOMS_DES_THEMES);
/** Le début du nom sous lequel le choix est gardé : le même que le data-cle d'ouverture.js, dans index.html. */
const CLE_DES_REGLAGES = '';
const boutonTheme = document.getElementById('bouton-theme');
const lireLeTheme = () => document.documentElement.getAttribute('data-theme');

function direLeTheme(theme) {
  boutonTheme.replaceChildren(el('span', { classe: 'bouton-theme-texte', texte: `Thème : ${theme}` }));
  boutonTheme.setAttribute('aria-label', `Thème : ${NOMS_DES_THEMES[theme]}. Changer de thème`);
}

boutonTheme.addEventListener('click', () => {
  // Les couleurs fondent d'un thème à l'autre, d'un seul tenant : rien à animer élément par élément.
  passer(() => {
    const suivant = THEMES[(THEMES.indexOf(lireLeTheme()) + 1) % THEMES.length];
    changerDeTheme(suivant);
    garderLeReglage(CLE_DES_REGLAGES, 'theme', suivant);
    direLeTheme(suivant);
  });
});
direLeTheme(lireLeTheme());
finirAuPremierAppui(document.documentElement);

// Le lien d'évitement mène au contenu sans changer l'ancre (qui porte la route).
document.querySelector('.evitement').addEventListener('click', (evenement) => {
  evenement.preventDefault();
  vue.focus();
});

// D'une vue à l'autre, le navigateur ne défile pas de lui-même : la nouvelle n'est pas encore construite. Quand on
// recharge la page ou qu'on y revient d'un autre site, c'est lui, au contraire, qui rend la place.
window.addEventListener('pageshow', () => {
  history.scrollRestoration = 'manual';
});
window.addEventListener('pagehide', () => {
  history.scrollRestoration = 'auto';
});
window.addEventListener('hashchange', () => {
  if (location.hash === '' || location.hash.startsWith('#/')) {
    afficher();
  }
});

bandeau.hidden = !estUneDemonstration(lireAdresse(location.hash));
afficher();
