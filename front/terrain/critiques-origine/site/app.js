// La page : un routeur sur l'ancre (#/, #/catalogue, #/oeuvre/<id>, #/methode) et des vues construites élément
// par élément. Tout texte venu du catalogue ou d'une critique est posé par textContent ou en nœud texte, jamais
// sous forme de HTML. Aucun appel réseau, aucun stockage dans le navigateur : les données passent par source.js.
// Aucun style posé par script : une teinte ou une longueur de barre est une classe de styles.css (vignette.js).

import { controlerAttribut } from './attributs.js';
import { creerSource } from './source.js';
import {
  CRITERES, LONGUEUR_MAX, LONGUEUR_MIN, NOTE_MAX, NOTE_MIN, NOTE_NEUTRE, POIDS_A_PRIORI, SEUILS_DE_FIABILITE,
  classer, entierDepuisSaisie, fiabilite, formaterNote, longueur, longueurUtile, moyenneGenerale, normaliserTexte,
  resumer,
} from './notes.js';
import { classeDePart, classeDeTon, classesDAffiche, initiales, titreEnColonne } from './vignette.js';

const NOM_DU_SITE = 'Critiques (nom de travail)';
const source = creerSource();
const vue = document.getElementById('vue');

// Les filtres du catalogue et le thème : gardés en mémoire pour la visite, jamais enregistrés.
const filtres = { texte: '', type: '', genre: '', pays: '', de: '', a: '', tri: 'note' };
let annonce = null;
let numeroDeRendu = 0;
let premierAffichage = true;
let identifiants = 0;

// ---------------------------------------------------------------------------------------------------------------
// Construction du DOM

/**
 * Crée un élément. `proprietes` : `texte` (posé par textContent), `classe`, `ecouter` ({ evenement: fonction }),
 * et tout autre nom devient un attribut, s'il est dans la liste blanche de attributs.js (sinon une erreur est
 * levée : jamais de gestionnaire `on…`, de `style` ni de source, et un `href` ne mène qu'à une route de la page ou
 * à une notice Wikidata). Les enfants sont des nœuds ou des textes (insérés en nœuds texte).
 */
function el(nom, proprietes = {}, enfants = []) {
  const noeud = document.createElement(nom);
  for (const [cle, valeur] of Object.entries(proprietes)) {
    if (valeur === undefined || valeur === null || valeur === false) {
      continue;
    }
    if (cle === 'texte') {
      noeud.textContent = String(valeur);
    } else if (cle === 'classe') {
      noeud.className = valeur;
    } else if (cle === 'ecouter') {
      for (const [evenement, fonction] of Object.entries(valeur)) {
        noeud.addEventListener(evenement, fonction);
      }
    } else {
      const texte = valeur === true ? '' : String(valeur);
      controlerAttribut(cle, texte);
      noeud.setAttribute(cle, texte);
    }
  }
  for (const enfant of [].concat(enfants)) {
    if (enfant === undefined || enfant === null || enfant === false) {
      continue;
    }
    noeud.append(enfant instanceof Node ? enfant : document.createTextNode(String(enfant)));
  }
  return noeud;
}

function nouvelIdentifiant(prefixe) {
  identifiants += 1;
  return `${prefixe}-${identifiants}`;
}

function lienOeuvre(id) {
  return `#/oeuvre/${encodeURIComponent(id)}`;
}

function pluriel(n, singulier, plurielForme) {
  return `${n} ${n <= 1 ? singulier : plurielForme}`;
}

const FORMAT_DATE = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', month: 'long', year: 'numeric' });

function formaterDate(iso) {
  const t = Date.parse(iso);
  return Number.isNaN(t) ? '' : FORMAT_DATE.format(new Date(t));
}

function parDateDecroissante(a, b) {
  return (Date.parse(b.modifieeLe ?? b.date) || 0) - (Date.parse(a.modifieeLe ?? a.date) || 0);
}

function sansAccents(texte) {
  return texte.normalize('NFD').replace(/\p{M}/gu, '').toLocaleLowerCase('fr');
}

function extrait(texte, max = 180) {
  const plat = texte.replace(/\s+/gu, ' ').trim();
  if (longueur(plat) <= max) {
    return plat;
  }
  const debut = Array.from(plat).slice(0, max).join('');
  return `${debut.replace(/\s+\S*$/u, '')}…`;
}

function annees(oeuvre) {
  if (oeuvre.type !== 'serie' || oeuvre.anneeFin === null || oeuvre.anneeFin === oeuvre.annee) {
    return String(oeuvre.annee);
  }
  return `${oeuvre.annee}–${oeuvre.anneeFin}`;
}

function typeEnClair(oeuvre) {
  return oeuvre.type === 'serie' ? 'Série' : 'Film';
}

/** « Un film de … », « Une série créée par … » : la signature d'une œuvre, sous son titre. */
function signatureDe(oeuvre) {
  return oeuvre.type === 'serie'
    ? `Une série ${oeuvre.role === 'creation' ? 'créée' : 'réalisée'} par ${oeuvre.auteurs.join(' et ')}`
    : `Un film de ${oeuvre.auteurs.join(' et ')}`;
}

// ---------------------------------------------------------------------------------------------------------------
// Petits composants

/** Les classes de la palette d'une œuvre (sa teinte et l'écart de sa seconde teinte), pour ce qui la met en valeur. */
function couleursDe(oeuvre) {
  const [teinteDuTitre, ecart] = classesDAffiche(oeuvre.titre);
  return `couleurs-oeuvre ${teinteDuTitre} ${ecart}`;
}

/**
 * L'affiche typographique d'une œuvre : une composition abstraite et une palette tirées du titre, le titre composé
 * en grand, l'année et les pays en bandeau. Décorative (aria-hidden) : tout ce qu'elle dit est écrit à côté.
 */
function affiche(oeuvre, grande = false) {
  const classes = ['affiche', oeuvre.type === 'serie' ? 'affiche-serie' : 'affiche-film',
    ...classesDAffiche(oeuvre.titre)];
  if (grande) {
    classes.push('affiche-grande');
  }
  // Le titre original, s'il diffère : en colonne le long du bord pour une écriture d'Asie de l'Est, sinon au-dessus
  // du titre.
  const original = oeuvre.titreOriginal && oeuvre.titreOriginal !== oeuvre.titre ? oeuvre.titreOriginal : null;
  const enColonne = original !== null && titreEnColonne(original);
  return el('div', { classe: classes.join(' '), 'aria-hidden': 'true' }, [
    el('span', { classe: 'affiche-forme affiche-forme-a' }),
    el('span', { classe: 'affiche-forme affiche-forme-b' }),
    el('span', { classe: 'affiche-motif', texte: initiales(oeuvre.titre) }),
    el('span', { classe: 'affiche-bandeau', texte: [typeEnClair(oeuvre), annees(oeuvre), ...oeuvre.pays].join(' · ') }),
    enColonne ? el('span', {
      classe: `affiche-original affiche-original-colonne${Array.from(original).length > 6 ? ' affiche-original-longue' : ''}`,
      dir: 'auto',
      texte: original,
    }) : null,
    el('span', { classe: 'affiche-corps' }, [
      original === null || enColonne ? null : el('span', { classe: 'affiche-original', dir: 'auto', texte: original }),
      el('span', { classe: 'affiche-titre', texte: oeuvre.titre }),
      el('span', { classe: 'affiche-generique', texte: oeuvre.auteurs.join(' · ') }),
    ]),
  ]);
}

function barre(part) {
  return el('span', { classe: 'barre', 'aria-hidden': 'true' },
    el('span', { classe: `barre-remplissage ${classeDePart(part)}` }));
}

function ligneNote(resume) {
  if (resume.nombre === 0) {
    return el('span', { classe: 'carte-note carte-note-vide', texte: 'Pas encore de critique' });
  }
  return el('span', { classe: 'carte-note' }, [
    el('span', { classe: 'medaillon', texte: formaterNote(resume.ponderee) }),
    el('span', { classe: 'visuellement-cache', texte: ' sur 10, ' }),
    el('span', { classe: 'carte-note-nombre', texte: pluriel(resume.nombre, 'critique', 'critiques') }),
  ]);
}

function carteOeuvre(oeuvre, resume, rang = null) {
  return el('a', { classe: `carte ${couleursDe(oeuvre)}`, href: lienOeuvre(oeuvre.id) }, [
    el('div', { classe: 'carte-affiche' }, [
      affiche(oeuvre),
      rang === null ? null : el('span', { classe: 'carte-rang' }, [
        el('span', { classe: 'visuellement-cache', texte: 'n° ' }),
        el('span', { classe: 'carte-rang-signe', 'aria-hidden': 'true', texte: 'N°' }),
        String(rang),
      ]),
    ]),
    el('span', { classe: 'carte-corps' }, [
      el('span', { classe: 'carte-titre', texte: oeuvre.titre }),
      el('span', { classe: 'carte-meta', texte: `${typeEnClair(oeuvre)} · ${annees(oeuvre)} · ${oeuvre.pays.join(', ')}` }),
      ligneNote(resume),
    ]),
  ]);
}

function grilleDOeuvres(elements, classe = 'grille', id = null) {
  return el('ul', { classe, role: 'list', ...(id === null ? {} : { id }) },
    elements.map(({ oeuvre, resume, rang }) => el('li', {}, carteOeuvre(oeuvre, resume, rang ?? null))));
}

/**
 * Une rangée d'affiches qui défile de côté : au doigt, à la molette, au clavier (chaque carte est un lien, la
 * rangée suit le focus) et par ses deux boutons, qui disent quelle liste ils font défiler.
 */
function rangee(titre, id, elements, aide = null) {
  const idListe = `${id}-liste`;
  const liste = grilleDOeuvres(elements, 'rangee-liste', idListe);
  const bouton = (sens, signe, cote) => el('button', {
    type: 'button',
    classe: 'rangee-bouton',
    'aria-controls': idListe,
    'aria-label': `${titre} : faire défiler vers ${cote}`,
    texte: signe,
    ecouter: { click: () => liste.scrollBy({ left: sens * Math.max(240, (liste.clientWidth || 0) * 0.8) }) },
  });
  return el('section', { classe: 'rangee', 'aria-labelledby': id }, [
    el('div', { classe: 'rangee-tete' }, [
      el('h2', { id, texte: titre }),
      el('span', { classe: 'rangee-compte', texte: pluriel(elements.length, 'œuvre', 'œuvres') }),
      el('div', { classe: 'rangee-boutons' }, [bouton(-1, '‹', 'la gauche'), bouton(1, '›', 'la droite')]),
    ]),
    aide === null ? null : el('p', { classe: 'aide', texte: aide }),
    liste,
  ]);
}

function nomDeLAuteur(critique, compte) {
  return critique.auteur === compte.id ? compte.nom : critique.auteur;
}

function badgeDeCritique(critique, compte) {
  if (critique.exemple) {
    return el('span', { classe: 'badge badge-exemple', texte: 'exemple de démonstration' });
  }
  if (critique.auteur === compte.id) {
    return el('span', { classe: 'badge badge-vous', texte: 'votre critique, non enregistrée' });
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

function texteDeCritique(critique) {
  // Le texte d'un auteur : posé par textContent, la direction d'écriture laissée au navigateur.
  return el('p', { classe: 'critique-texte', dir: 'auto', texte: critique.texte });
}

function enTeteDeCritique(critique, compte, titreNiveau, oeuvre) {
  const date = formaterDate(critique.date);
  const modifiee = critique.modifieeLe ? `, modifiée le ${formaterDate(critique.modifieeLe)}` : '';
  return el('header', { classe: 'critique-entete' }, [
    el(titreNiveau, { classe: 'critique-titre' }, [
      oeuvre ? el('a', { href: lienOeuvre(oeuvre.id), texte: oeuvre.titre }) : null,
      oeuvre ? el('span', { classe: 'critique-par', texte: ' par ' }) : null,
      el('span', { classe: 'critique-auteur', texte: nomDeLAuteur(critique, compte) }),
    ]),
    badgeDeCritique(critique, compte),
    el('p', { classe: 'critique-date', texte: `Le ${date}${modifiee}` }),
    el('p', { classe: 'critique-note' }, [
      el('strong', { classe: 'medaillon', texte: String(critique.note) }),
      el('span', { classe: 'critique-note-sur', texte: ' / 10' }),
    ]),
  ]);
}

/**
 * Le rideau d'un divulgâchis : un vrai bouton (aria-expanded, aria-controls) ouvre ou referme le texte, absent de
 * la page lue tant qu'il est fermé (hidden).
 */
function rideauDeDivulgache(critique) {
  const idTexte = nouvelIdentifiant('divulgache');
  const texte = el('div', { classe: 'divulgache-texte', id: idTexte }, texteDeCritique(critique));
  texte.hidden = true;
  const action = el('span', { classe: 'divulgache-action', texte: 'Afficher la critique' });
  const bouton = el('button', { type: 'button', classe: 'divulgache-bouton', 'aria-expanded': 'false',
    'aria-controls': idTexte }, [
    el('span', { classe: 'divulgache-titre', texte: 'Cette critique révèle des éléments de l’intrigue.' }),
    action,
  ]);
  const rideau = el('div', { classe: 'divulgache' }, [bouton, texte]);
  bouton.addEventListener('click', () => {
    const ouvrir = texte.hidden;
    texte.hidden = !ouvrir;
    bouton.setAttribute('aria-expanded', ouvrir ? 'true' : 'false');
    action.textContent = ouvrir ? 'Masquer la critique' : 'Afficher la critique';
    rideau.classList.toggle('divulgache-ouvert', ouvrir);
  });
  return rideau;
}

/** Une critique en entier, sur la fiche : un divulgâchis reste derrière son rideau tant qu'on ne l'ouvre pas. */
function critiqueComplete(critique, compte, actions) {
  const corps = critique.divulgache ? rideauDeDivulgache(critique) : texteDeCritique(critique);
  return el('article', { classe: critique.auteur === compte.id ? 'critique critique-mienne' : 'critique',
    id: `critique-${critique.id}` }, [
    enTeteDeCritique(critique, compte, 'h3', null),
    detailCriteres(critique),
    corps,
    actions,
  ]);
}

/** Une critique en bref, sur l'accueil, à côté de l'affiche de son œuvre : rien d'un divulgâchis n'est montré. */
function critiqueEnBref(critique, compte, oeuvre) {
  const corps = critique.divulgache
    ? el('p', { classe: 'critique-masquee' }, [
      'Critique masquée : elle révèle des éléments de l’intrigue. ',
      el('a', { href: lienOeuvre(oeuvre.id), texte: 'La lire sur la fiche' }),
    ])
    : el('blockquote', { classe: 'critique-citation' },
      el('p', { classe: 'critique-texte', dir: 'auto', texte: extrait(critique.texte) }));
  return el('article', { classe: `critique critique-breve${oeuvre ? ` ${couleursDe(oeuvre)}` : ''}` }, [
    oeuvre ? el('div', { classe: 'critique-affiche' }, affiche(oeuvre)) : null,
    el('div', { classe: 'critique-contenu' }, [
      enTeteDeCritique(critique, compte, 'h3', oeuvre),
      corps,
    ]),
  ]);
}

/**
 * L'œuvre à l'affiche, sur la une : la mieux notée, son affiche dans un cadre d'ampoules, sa note, et la meilleure
 * de ses critiques sans divulgâchis, en citation.
 */
function aLAffiche({ oeuvre, resume }, critiques, compte) {
  const citee = critiques.filter((c) => c.oeuvre === oeuvre.id && !c.divulgache)
    .sort((a, b) => b.note - a.note || parDateDecroissante(a, b))[0] ?? null;
  return el('section', { classe: 'a-l-affiche', 'aria-labelledby': 'titre-a-l-affiche' }, [
    el('div', { classe: 'marquise' }, affiche(oeuvre, true)),
    el('div', { classe: 'a-l-affiche-texte' }, [
      el('p', { classe: 'a-l-affiche-surtitre', texte: 'À l’affiche' }),
      el('h2', { classe: 'a-l-affiche-titre', id: 'titre-a-l-affiche' },
        el('a', { href: lienOeuvre(oeuvre.id), texte: oeuvre.titre })),
      el('p', { classe: 'a-l-affiche-signature', texte: `${signatureDe(oeuvre)}, ${annees(oeuvre)}` }),
      resume.nombre === 0 ? null : el('p', { classe: 'a-l-affiche-note' }, [
        el('span', { classe: 'medaillon', texte: formaterNote(resume.ponderee) }),
        el('span', { classe: 'visuellement-cache', texte: ' sur 10, ' }),
        el('span', { classe: 'a-l-affiche-nombre',
          texte: `note du site, ${pluriel(resume.nombre, 'critique', 'critiques')}` }),
      ]),
      citee === null ? null : el('figure', { classe: 'a-l-affiche-citation' }, [
        el('blockquote', {}, el('p', { dir: 'auto', texte: extrait(citee.texte, 150) })),
        el('figcaption', {}, [
          el('span', { classe: 'critique-auteur', texte: nomDeLAuteur(citee, compte) }),
          ' ',
          badgeDeCritique(citee, compte),
        ]),
      ]),
    ]),
  ]);
}

function titreDeVue(texte) {
  return el('h1', { classe: 'titre-vue', tabindex: '-1', texte });
}

// ---------------------------------------------------------------------------------------------------------------
// Vues

async function vueAccueil() {
  const [oeuvres, critiques, compte] = await Promise.all([
    source.listerOeuvres(), source.listerCritiques(), source.compteCourant(),
  ]);
  const classement = classer(oeuvres, critiques);
  const parId = new Map(oeuvres.map((o) => [o.id, o]));
  const mieuxNotees = classement.filter((x) => x.resume.nombre > 0).slice(0, 10)
    .map((x, i) => ({ ...x, rang: i + 1 }));
  const vedette = mieuxNotees[0] ?? classement[0] ?? null;
  const recentes = [...critiques].sort(parDateDecroissante).slice(0, 4);
  const series = classement.filter((x) => x.oeuvre.type === 'serie');
  const sorties = [...classement]
    .sort((a, b) => (b.oeuvre.anneeFin ?? b.oeuvre.annee) - (a.oeuvre.anneeFin ?? a.oeuvre.annee)
      || a.oeuvre.titre.localeCompare(b.oeuvre.titre, 'fr'))
    .slice(0, 10);

  // La une : la scène prend les couleurs de l'œuvre à l'affiche ; le titre du site tient sur deux lignes composées
  // différemment (son texte reste « Des critiques qui se justifient »).
  const une = el('section', { classe: `une${vedette === null ? '' : ` ${couleursDe(vedette.oeuvre)}`}` }, [
    el('div', { classe: 'une-texte' }, [
      el('p', { classe: 'surtitre une-surtitre', texte: 'Films et séries, notes argumentées' }),
      el('h1', { classe: 'titre-vue titre-une', tabindex: '-1' }, [
        el('span', { classe: 'titre-une-haut', texte: 'Des critiques' }),
        ' ',
        el('span', { classe: 'titre-une-bas', texte: 'qui se justifient' }),
      ]),
      el('p', { classe: 'chapeau', texte: 'Un prototype de site de critiques de films et de séries : chaque note '
        + 's’accompagne d’une critique argumentée, peut se détailler par critère, et la note affichée résiste aux '
        + 'votes en rafale. Les divulgâchis restent masqués tant que vous ne les ouvrez pas.' }),
      el('p', { classe: 'une-actions' }, [
        el('a', { classe: 'bouton', href: '#/catalogue', texte: 'Parcourir le catalogue' }),
        ' ',
        el('a', { classe: 'bouton bouton-secondaire', href: '#/methode', texte: 'Comment les notes sont calculées' }),
      ]),
      el('dl', { classe: 'chiffres une-chiffres' }, [
        chiffre('Œuvres au catalogue', String(oeuvres.length)),
        chiffre('Séries', String(series.length)),
        chiffre('Critiques à lire', String(critiques.length)),
      ]),
    ]),
    vedette === null ? null : aLAffiche(vedette, critiques, compte),
  ]);

  const noeud = el('div', { classe: 'accueil' }, [
    une,
    rangee('Les mieux notés', 'titre-mieux-notes', mieuxNotees, 'Classement par note pondérée, calculé sur les '
      + 'exemples de démonstration et sur les critiques que vous écrivez pendant la visite.'),
    el('section', { classe: 'dernieres', 'aria-labelledby': 'titre-dernieres' }, [
      el('h2', { id: 'titre-dernieres', texte: 'Dernières critiques' }),
      recentes.length === 0
        ? el('p', { classe: 'aide', texte: 'Aucune critique pour le moment.' })
        : el('ol', { classe: 'liste-critiques', role: 'list' },
          recentes.map((c) => el('li', {}, critiqueEnBref(c, compte, parId.get(c.oeuvre))))),
    ]),
    rangee('Les séries', 'titre-series', series),
    rangee('Les plus récents du catalogue', 'titre-recents', sorties),
  ]);
  return { titre: 'Accueil', noeud };
}

function correspond(oeuvre, f, bornes) {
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
  if (bornes.de !== null && fin < bornes.de) {
    return false;
  }
  if (bornes.a !== null && oeuvre.annee > bornes.a) {
    return false;
  }
  if (f.texte.trim() !== '') {
    const cherche = sansAccents(f.texte.trim());
    const ou = sansAccents([oeuvre.titre, oeuvre.titreOriginal, oeuvre.transcription, ...oeuvre.auteurs].join(' '));
    if (!ou.includes(cherche)) {
      return false;
    }
  }
  return true;
}

const TRIS = Object.freeze({
  note: { nom: 'Mieux notés', ordre: 'les mieux notées d’abord', comparer: null },
  critiques: { nom: 'Plus de critiques', ordre: 'les plus commentées d’abord',
    comparer: (a, b) => b.resume.nombre - a.resume.nombre },
  recent: { nom: 'Plus récents', ordre: 'les plus récentes d’abord', comparer: (a, b) => b.oeuvre.annee - a.oeuvre.annee },
  ancien: { nom: 'Plus anciens', ordre: 'les plus anciennes d’abord', comparer: (a, b) => a.oeuvre.annee - b.oeuvre.annee },
  titre: { nom: 'Titre (A à Z)', ordre: 'par ordre alphabétique',
    comparer: (a, b) => a.oeuvre.titre.localeCompare(b.oeuvre.titre, 'fr') },
});

/** L'année tapée dans un filtre, ou null (vide ou invalide : le champ invalide est marqué, le filtre ignoré). */
function lireAnnee(entree) {
  const brut = entree.value.trim();
  if (brut === '') {
    entree.removeAttribute('aria-invalid');
    return null;
  }
  const n = entierDepuisSaisie(brut);
  if (Number.isNaN(n) || n < 1870 || n > 2100) {
    entree.setAttribute('aria-invalid', 'true');
    return null;
  }
  entree.removeAttribute('aria-invalid');
  return n;
}

function champ(libelle, controle, aide = null) {
  const id = controle.id || nouvelIdentifiant('champ');
  controle.id = id;
  return el('div', { classe: 'champ' }, [
    el('label', { for: id, texte: libelle }),
    controle,
    aide,
  ]);
}

function menu(options, valeur) {
  const select = el('select', {}, options.map(([v, texte]) => el('option', { value: v, texte })));
  select.value = valeur;
  return select;
}

/**
 * Un choix unique en pastilles : de vrais boutons radio (les flèches du clavier passent de l'un à l'autre), cachés
 * sous leurs étiquettes, dans un fieldset qui porte la question. Chaque option : [valeur, texte, classe de la
 * pastille]. Rend le groupe, la valeur choisie et de quoi la changer.
 */
function pastilles(legende, nom, options, valeur, classe, quandOnChange) {
  const prefixe = nouvelIdentifiant(nom);
  const radios = [];
  const elements = options.flatMap(([v, texte, classeDeLaPastille = null]) => {
    const id = `${prefixe}-${radios.length}`;
    const radio = el('input', { type: 'radio', name: nom, id, value: v, ecouter: { change: quandOnChange } });
    radio.checked = v === valeur;
    radios.push(radio);
    return [radio, el('label', { for: id, classe: classeDeLaPastille === null ? 'pastille' : `pastille ${classeDeLaPastille}`,
      texte })];
  });
  return {
    groupe: el('fieldset', { classe: `champ pastilles ${classe}` }, [
      el('legend', { texte: legende }),
      el('div', { classe: 'pastilles-liste' }, elements),
    ]),
    valeur: () => radios.find((r) => r.checked)?.value ?? '',
    choisir: (v) => {
      for (const r of radios) {
        r.checked = r.value === v;
      }
    },
  };
}

/** La salle vide : ce que montre le catalogue quand aucun filtre ne laisse passer d'œuvre. */
function salleVide(reinitialiser) {
  return el('div', { classe: 'salle-vide' }, [
    el('div', { classe: 'salle-vide-dessin', 'aria-hidden': 'true' }, [
      el('span', { classe: 'salle-vide-ecran', texte: 'Relâche' }),
      el('span', { classe: 'salle-vide-fauteuils' }),
    ]),
    el('p', { classe: 'salle-vide-titre', texte: 'Ce soir, la salle est vide.' }),
    el('p', { classe: 'aide', texte: 'Aucune œuvre ne passe ces filtres : élargissez la recherche, ou repartez de tout '
      + 'le catalogue.' }),
    el('button', { type: 'button', classe: 'bouton', texte: 'Tout réafficher', ecouter: { click: reinitialiser } }),
  ]);
}

async function vueCatalogue() {
  const [oeuvres, critiques] = await Promise.all([source.listerOeuvres(), source.listerCritiques()]);
  const classement = classer(oeuvres, critiques);
  const genres = [...new Set(oeuvres.flatMap((o) => o.genres))].sort((a, b) => a.localeCompare(b, 'fr'));
  const pays = [...new Set(oeuvres.flatMap((o) => o.pays))].sort((a, b) => a.localeCompare(b, 'fr'));

  const champTexte = el('input', { type: 'search', id: 'filtre-texte', autocomplete: 'off',
    placeholder: 'Titre, titre original, réalisation…' });
  champTexte.value = filtres.texte;
  const champPays = menu([['', 'Tous les pays'], ...pays.map((p) => [p, p])], filtres.pays);
  const champDe = el('input', { type: 'number', id: 'filtre-de', inputmode: 'numeric', min: '1870', max: '2100',
    step: '1', placeholder: '1870' });
  champDe.value = filtres.de;
  const champA = el('input', { type: 'number', id: 'filtre-a', inputmode: 'numeric', min: '1870', max: '2100',
    step: '1', placeholder: '2100' });
  champA.value = filtres.a;

  const compteur = el('p', { classe: 'compte-resultats', role: 'status' });
  const liste = el('div', { classe: 'resultats' });
  // Les pastilles appellent appliquer() quand on les change : la fonction est déclarée plus bas (hissée).
  const choixType = pastilles('Type', 'type', [['', 'Films et séries'], ['film', 'Films'], ['serie', 'Séries']],
    filtres.type, 'pastilles-type', appliquer);
  const choixGenre = pastilles('Genre', 'genre', [['', 'Tous les genres', 'pastille-toutes'],
    ...genres.map((g) => [g, g, classeDeTon(g)])], filtres.genre, 'pastilles-genres', appliquer);
  const choixTri = pastilles('Trier par', 'tri', Object.entries(TRIS).map(([cle, t]) => [cle, t.nom]), filtres.tri,
    'pastilles-tri', appliquer);

  function appliquer() {
    filtres.texte = champTexte.value;
    filtres.type = choixType.valeur();
    filtres.genre = choixGenre.valeur();
    filtres.pays = champPays.value;
    filtres.de = champDe.value;
    filtres.a = champA.value;
    filtres.tri = choixTri.valeur() || 'note';
    const bornes = { de: lireAnnee(champDe), a: lireAnnee(champA) };
    const trouves = classement.filter((x) => correspond(x.oeuvre, filtres, bornes));
    const tri = TRIS[filtres.tri] ?? TRIS.note;
    if (tri.comparer !== null) {
      // Tri stable : à égalité, l'ordre du classement par note est gardé.
      trouves.sort(tri.comparer);
    }
    compteur.textContent = trouves.length === 0
      ? 'Aucune œuvre ne correspond à ces filtres.'
      : `${pluriel(trouves.length, 'œuvre', 'œuvres')}, ${tri.ordre}`;
    liste.replaceChildren(trouves.length === 0 ? salleVide(reinitialiser) : grilleDOeuvres(trouves));
  }

  function reinitialiser() {
    champTexte.value = '';
    choixType.choisir('');
    choixGenre.choisir('');
    champPays.value = '';
    champDe.value = '';
    champA.value = '';
    choixTri.choisir('note');
    appliquer();
    champTexte.focus();
  }

  for (const c of [champTexte, champDe, champA]) {
    c.addEventListener('input', appliquer);
  }
  champPays.addEventListener('change', appliquer);

  const formulaire = el('form', { classe: 'filtres', role: 'search', 'aria-label': 'Rechercher et filtrer',
    ecouter: { submit: (e) => e.preventDefault() } }, [
    el('div', { classe: 'champ champ-recherche' }, [
      el('label', { for: 'filtre-texte', texte: 'Rechercher' }),
      champTexte,
    ]),
    choixType.groupe,
    choixGenre.groupe,
    el('div', { classe: 'filtres-ligne' }, [
      champ('Pays', champPays),
      el('fieldset', { classe: 'champ champ-annees' }, [
        el('legend', { texte: 'Années' }),
        el('div', { classe: 'annees' }, [
          el('label', { classe: 'visuellement-cache', for: 'filtre-de', texte: 'À partir de' }),
          champDe,
          el('span', { 'aria-hidden': 'true', texte: 'à' }),
          el('label', { classe: 'visuellement-cache', for: 'filtre-a', texte: 'Jusqu’à' }),
          champA,
        ]),
      ]),
      el('div', { classe: 'champ champ-bouton' }, el('button', { type: 'button', classe: 'bouton bouton-secondaire',
        texte: 'Réinitialiser', ecouter: { click: reinitialiser } })),
    ]),
  ]);

  appliquer();
  const noeud = el('div', { classe: 'catalogue' }, [
    el('div', { classe: 'catalogue-tete' }, [
      el('p', { classe: 'surtitre', texte: 'Au programme' }),
      titreDeVue('Catalogue'),
      el('p', { classe: 'aide', texte: `${pluriel(oeuvres.length, 'œuvre', 'œuvres')} de démonstration, de pays et `
        + 'd’époques variés. Les filtres restent le temps de la visite.' }),
    ]),
    formulaire,
    el('div', { classe: 'resultats-tete' }, [compteur, choixTri.groupe]),
    liste,
  ]);
  return { titre: 'Catalogue', noeud };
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
    ajouter('Type', `Série, ${pluriel(oeuvre.saisons, 'saison', 'saisons')}, `
      + `${pluriel(oeuvre.episodes, 'épisode', 'épisodes')}`);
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
      el('a', { href: `https://www.wikidata.org/wiki/${encodeURIComponent(oeuvre.wikidata)}`, target: '_blank',
        rel: 'noopener noreferrer', referrerpolicy: 'no-referrer', texte: oeuvre.wikidata }),
      el('span', { classe: 'aide', texte: ' (site extérieur, dans un nouvel onglet, seulement si vous cliquez)' }),
    ]);
  }
  return el('dl', { classe: 'faits' }, lignes);
}

/** Les témoins de fiabilité allumés : aucun, un (provisoire), deux (à confirmer) ou trois (solide). */
const TEMOINS_ALLUMES = Object.freeze({ aucune: 0, provisoire: 1, 'a-confirmer': 2, solide: 3 });

function chiffre(terme, valeur) {
  return el('div', { classe: 'chiffre' }, [el('dt', { texte: terme }), el('dd', { texte: valeur })]);
}

/** Trois témoins, dont `allumes` allumés, pour l'œil ; le texte voisin dit la même chose aux lecteurs d'écran. */
function temoins(allumes) {
  return el('span', { classe: 'temoins', 'aria-hidden': 'true' }, [1, 2, 3].map((i) =>
    el('span', { classe: i <= allumes ? 'temoin temoin-allume' : 'temoin' })));
}

/** La note du site, pièce maîtresse de la fiche : son anneau, sa fiabilité en témoins, ses trois chiffres. */
function blocNote(resume) {
  const fiabiliteDeLaNote = resume.fiabilite;
  const allumes = TEMOINS_ALLUMES[fiabiliteDeLaNote.code] ?? 0;
  const anneau = resume.nombre === 0
    ? el('p', { classe: 'note-principale anneau anneau-vide' }, [
      el('span', { classe: 'note-valeur', 'aria-hidden': 'true', texte: '—' }),
      el('span', { classe: 'visuellement-cache', texte: 'Pas encore de note' }),
    ])
    : el('p', { classe: `note-principale anneau ${classeDePart(resume.ponderee / NOTE_MAX)}` }, [
      el('span', { classe: 'note-valeur', texte: formaterNote(resume.ponderee) }),
      el('span', { classe: 'note-sur', 'aria-hidden': 'true', texte: 'sur 10' }),
      el('span', { classe: 'visuellement-cache', texte: ' sur 10' }),
    ]);
  return el('section', { classe: 'bloc bloc-note', 'aria-labelledby': 'titre-note' }, [
    el('h2', { id: 'titre-note', texte: 'Note du site' }),
    el('div', { classe: 'note-scene' }, [
      anneau,
      el('div', { classe: 'note-cote' }, [
        el('p', { classe: `fiabilite fiabilite-${fiabiliteDeLaNote.code}` }, [
          temoins(allumes),
          el('span', { classe: 'fiabilite-texte', texte: fiabiliteDeLaNote.texte }),
        ]),
        el('dl', { classe: 'chiffres' }, [
          chiffre('Critiques', String(resume.nombre)),
          chiffre('Moyenne simple', formaterNote(resume.moyenne)),
          chiffre('Médiane', formaterNote(resume.mediane)),
        ]),
      ]),
    ]),
    el('p', { classe: 'aide' }, [
      'La note du site est une moyenne pondérée : tant qu’il y a peu de critiques, elle reste proche de la moyenne '
      + 'de tout le site. ',
      el('a', { href: '#/methode', texte: 'Le calcul en détail' }),
    ]),
  ]);
}

/**
 * La répartition des notes : un histogramme en colonnes, avec un repère à la note du site, pour l'œil (masqué aux
 * lecteurs d'écran), et le même contenu en tableau pour les lecteurs d'écran.
 */
function blocRepartition(resume) {
  const plusGrand = Math.max(1, ...resume.distribution);
  const colonnes = [];
  const lignes = [];
  for (let note = NOTE_MIN; note <= NOTE_MAX; note += 1) {
    const n = resume.distribution[note - NOTE_MIN];
    colonnes.push(el('span', { classe: n === 0 ? 'colonne colonne-vide' : 'colonne' }, [
      el('span', { classe: 'colonne-nombre', texte: n === 0 ? '' : String(n) }),
      el('span', { classe: 'colonne-piste' }, el('span', { classe: `colonne-barre ${classeDePart(n / plusGrand)}` })),
      el('span', { classe: 'colonne-note', texte: String(note) }),
    ]));
  }
  for (let note = NOTE_MAX; note >= NOTE_MIN; note -= 1) {
    lignes.push(el('tr', {}, [
      el('th', { scope: 'row', texte: String(note) }),
      el('td', { texte: String(resume.distribution[note - NOTE_MIN]) }),
    ]));
  }
  // Le repère : au centre de la colonne d'une note entière, et entre deux colonnes pour une note décimale.
  const repere = resume.nombre === 0 ? null
    : el('span', { classe: `repere ${classeDePart((resume.ponderee - NOTE_MIN + 0.5) / (NOTE_MAX - NOTE_MIN + 1))}` },
      el('span', { classe: 'repere-etiquette', texte: `note du site ${formaterNote(resume.ponderee)}` }));
  return el('section', { classe: 'bloc bloc-repartition', 'aria-labelledby': 'titre-repartition' }, [
    el('h2', { id: 'titre-repartition', texte: 'Répartition des notes' }),
    el('div', { classe: 'histogramme', 'aria-hidden': 'true' }, [
      el('span', { classe: 'histogramme-colonnes' }, colonnes),
      repere,
    ]),
    el('table', { classe: 'visuellement-cache' }, [
      el('caption', { texte: 'Nombre de critiques pour chaque note globale' }),
      el('thead', {}, el('tr', {}, [
        el('th', { scope: 'col', texte: 'Note' }),
        el('th', { scope: 'col', texte: 'Critiques' }),
      ])),
      el('tbody', {}, lignes),
    ]),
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
    el('p', { classe: 'aide', texte: 'Les critères sont facultatifs : « pas d’avis » ne compte pas dans leur moyenne, '
      + 'et ils ne changent pas la note du site.' }),
  ]);
}

function actionsDeMaCritique(critique, formulaire) {
  const zone = el('div', { classe: 'critique-actions' });
  const modifier = el('button', { type: 'button', classe: 'bouton bouton-secondaire', texte: 'Modifier',
    ecouter: { click: () => {
      formulaire.scrollIntoView({ block: 'start' });
      formulaire.querySelector('textarea').focus();
    } } });
  const supprimer = el('button', { type: 'button', classe: 'bouton bouton-danger', texte: 'Supprimer' });
  const normal = () => {
    zone.replaceChildren(modifier, supprimer);
  };
  supprimer.addEventListener('click', () => {
    const confirmer = el('button', { type: 'button', classe: 'bouton bouton-danger', texte: 'Confirmer la suppression',
      ecouter: { click: async () => {
        const r = await source.supprimerCritique(critique.id);
        annonce = r.ok ? 'Votre critique est supprimée (démonstration : rien n’était enregistré).'
          : r.erreurs.map((e) => e.message).join(' ');
        await afficher({ garderPosition: true });
      } } });
    zone.replaceChildren(
      el('span', { classe: 'critique-question', texte: 'Supprimer votre critique ? ' }),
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

function formulaireDeCritique(oeuvre, mienne, compte) {
  const prefixe = nouvelIdentifiant('formulaire');
  const erreurs = el('div', { classe: 'erreurs', role: 'alert' });

  // La note : dix boutons radio en échelle (les flèches du clavier passent de l'un à l'autre), et la note choisie
  // reprise en grand à côté, pour l'œil (les lecteurs d'écran annoncent déjà le bouton coché).
  const radios = [];
  const elementsNote = [];
  const lecture = el('span', { classe: 'lecture-note', 'aria-hidden': 'true' });
  const lireNote = () => {
    const choisie = radios.find((r) => r.checked);
    lecture.textContent = choisie ? `${choisie.value} / 10` : '– / 10';
    lecture.classList.toggle('lecture-note-vide', !choisie);
  };
  for (let n = NOTE_MIN; n <= NOTE_MAX; n += 1) {
    const id = `${prefixe}-note-${n}`;
    const radio = el('input', { type: 'radio', name: 'note', id, value: String(n), ecouter: { change: lireNote } });
    radio.checked = mienne !== null && mienne.note === n;
    radios.push(radio);
    elementsNote.push(radio, el('label', { for: id, texte: String(n) }));
  }
  lireNote();
  const groupeNote = el('fieldset', { classe: 'champ choix-note-groupe' }, [
    el('legend', { texte: 'Note globale, de 1 à 10 (obligatoire)' }),
    el('div', { classe: 'choix-note-ligne' }, [el('div', { classe: 'choix-note' }, elementsNote), lecture]),
  ]);

  const menusCriteres = {};
  const champsCriteres = CRITERES.map(({ cle, nom }) => {
    const options = [['', 'pas d’avis']];
    for (let n = NOTE_MAX; n >= NOTE_MIN; n -= 1) {
      options.push([String(n), String(n)]);
    }
    const valeur = mienne !== null && mienne.criteres[cle] !== null ? String(mienne.criteres[cle]) : '';
    const select = menu(options, valeur);
    select.id = `${prefixe}-${cle}`;
    select.name = cle;
    menusCriteres[cle] = select;
    return champ(nom, select);
  });

  const zoneTexte = el('textarea', { id: `${prefixe}-texte`, name: 'texte', rows: '9', dir: 'auto',
    'aria-describedby': `${prefixe}-compteur ${prefixe}-consigne` });
  zoneTexte.value = mienne === null ? '' : mienne.texte;
  // Le compteur : le nombre de caractères en clair, et une jauge vers le minimum, qui s'allume une fois atteint.
  const compteur = el('p', { classe: 'compteur', id: `${prefixe}-compteur` });
  const remplissage = el('span', { classe: 'jauge-remplissage part-0' });
  const jauge = el('span', { classe: 'jauge', 'aria-hidden': 'true' }, remplissage);
  const majCompteur = () => {
    const texte = normaliserTexte(zoneTexte.value);
    const utiles = longueurUtile(texte);
    const total = longueur(texte);
    compteur.textContent = utiles < LONGUEUR_MIN
      ? `${utiles} caractères visibles : encore ${LONGUEUR_MIN - utiles} pour atteindre ${LONGUEUR_MIN}.`
      : `${utiles} caractères visibles : la critique compte dans la moyenne (${total} sur `
        + `${LONGUEUR_MAX.toLocaleString('fr-FR')} au plus).`;
    const atteint = utiles >= LONGUEUR_MIN && total <= LONGUEUR_MAX;
    compteur.classList.toggle('compteur-atteint', atteint);
    jauge.classList.toggle('jauge-atteinte', atteint);
    remplissage.className = `jauge-remplissage ${classeDePart(utiles / LONGUEUR_MIN)}`;
  };
  zoneTexte.addEventListener('input', majCompteur);
  majCompteur();

  const caseDivulgache = el('input', { type: 'checkbox', id: `${prefixe}-divulgache`, name: 'divulgache' });
  caseDivulgache.checked = mienne !== null && mienne.divulgache;

  const champs = { note: radios[0], texte: zoneTexte, divulgache: caseDivulgache, ...menusCriteres };

  function montrerErreurs(liste) {
    for (const c of [zoneTexte, caseDivulgache, ...Object.values(menusCriteres)]) {
      c.removeAttribute('aria-invalid');
    }
    groupeNote.classList.remove('champ-invalide');
    if (liste.length === 0) {
      erreurs.replaceChildren();
      return;
    }
    erreurs.replaceChildren(
      el('p', { texte: liste.length === 1 ? 'Une correction est nécessaire :' : 'Des corrections sont nécessaires :' }),
      el('ul', {}, liste.map((e) => el('li', { texte: e.message }))),
    );
    for (const e of liste) {
      if (e.champ === 'note') {
        groupeNote.classList.add('champ-invalide');
      } else if (champs[e.champ]) {
        champs[e.champ].setAttribute('aria-invalid', 'true');
      }
    }
    const premier = champs[liste[0].champ];
    if (premier) {
      premier.focus();
    }
  }

  async function envoyer(evenement) {
    evenement.preventDefault();
    const choisie = radios.find((r) => r.checked);
    const criteres = {};
    for (const { cle } of CRITERES) {
      const v = menusCriteres[cle].value;
      criteres[cle] = v === '' ? null : entierDepuisSaisie(v);
    }
    const saisie = {
      note: choisie ? entierDepuisSaisie(choisie.value) : NaN,
      criteres,
      texte: zoneTexte.value,
      divulgache: caseDivulgache.checked,
    };
    const r = await source.enregistrerCritique(oeuvre.id, saisie);
    if (!r.ok) {
      montrerErreurs(r.erreurs);
      return;
    }
    annonce = r.creee
      ? 'Votre critique est publiée dans cette page (démonstration : rien n’est enregistré).'
      : 'Votre critique est modifiée (démonstration : rien n’est enregistré).';
    await afficher({ garderPosition: true });
  }

  const titre = mienne === null ? 'Écrire une critique' : 'Modifier votre critique';
  return el('form', { classe: 'bloc formulaire', id: `${prefixe}`, novalidate: true, 'aria-labelledby': `${prefixe}-titre`,
    ecouter: { submit: envoyer } }, [
    el('h2', { id: `${prefixe}-titre`, texte: titre }),
    el('p', { classe: 'aide', id: `${prefixe}-consigne` }, [
      `Vous écrivez en tant que « ${compte.nom} » : il n’y a ni compte ni connexion dans cette démonstration, et `
      + 'la critique disparaît au rechargement de la page. Une critique compte dans la moyenne si elle est '
      + `argumentée : ${LONGUEUR_MIN} caractères visibles au moins.`,
    ]),
    groupeNote,
    el('fieldset', { classe: 'champ criteres' }, [
      el('legend', { texte: 'Notes par critère (facultatives)' }),
      el('div', { classe: 'grille-criteres' }, champsCriteres),
    ]),
    el('div', { classe: 'champ' }, [
      el('label', { for: zoneTexte.id, texte: 'Votre critique' }),
      zoneTexte,
      el('div', { classe: 'compteur-ligne' }, [jauge, compteur]),
    ]),
    el('div', { classe: 'champ champ-case' }, [
      caseDivulgache,
      el('label', { for: caseDivulgache.id,
        texte: 'Ma critique révèle des éléments de l’intrigue (elle sera repliée par défaut)' }),
    ]),
    erreurs,
    el('p', { classe: 'actions' }, [
      el('button', { type: 'submit', classe: 'bouton',
        texte: mienne === null ? 'Publier (démonstration)' : 'Enregistrer la modification (démonstration)' }),
    ]),
  ]);
}

async function vueOeuvre(id) {
  const oeuvre = await source.lireOeuvre(id);
  if (oeuvre === null) {
    return vueIntrouvable();
  }
  const [toutes, compte] = await Promise.all([source.listerCritiques(), source.compteCourant()]);
  const aPriori = moyenneGenerale(toutes);
  const siennes = toutes.filter((c) => c.oeuvre === oeuvre.id).sort(parDateDecroissante);
  const resume = resumer(siennes, { aPriori });
  const mienne = siennes.find((c) => c.auteur === compte.id) ?? null;
  const formulaire = formulaireDeCritique(oeuvre, mienne, compte);

  const message = annonce === null ? null : el('p', { classe: 'annonce', role: 'status', tabindex: '-1', texte: annonce });
  annonce = null;

  const listeCritiques = siennes.length === 0
    ? el('p', { classe: 'aide', texte: 'Pas encore de critique : la vôtre sera la première.' })
    : el('ol', { classe: 'liste-critiques', role: 'list' }, siennes.map((c) => el('li', {},
      critiqueComplete(c, compte, c.auteur === compte.id ? actionsDeMaCritique(c, formulaire) : null))));

  const noeud = el('div', { classe: `fiche ${couleursDe(oeuvre)}` }, [
    el('p', { classe: 'fil' }, el('a', { href: '#/catalogue', texte: '← Retour au catalogue' })),
    el('section', { classe: 'fiche-tete' }, [
      el('div', { classe: 'fiche-affiche' }, affiche(oeuvre, true)),
      el('div', { classe: 'fiche-infos' }, [
        el('p', { classe: 'surtitre fiche-surtitre', texte: `${typeEnClair(oeuvre)} · ${annees(oeuvre)} · `
          + `${oeuvre.pays.join(', ')}` }),
        titreDeVue(oeuvre.titre),
        el('p', { classe: 'fiche-sous-titre', texte: signatureDe(oeuvre) }),
        el('ul', { classe: 'fiche-genres', role: 'list', 'aria-label': 'Genres' },
          oeuvre.genres.map((g) => el('li', { classe: `genre ${classeDeTon(g)}`, texte: g }))),
        el('p', { classe: 'resume', texte: oeuvre.resume }),
        faits(oeuvre),
      ]),
    ]),
    message,
    el('div', { classe: 'fiche-notes' }, [blocNote(resume), blocRepartition(resume), blocCriteres(resume)]),
    el('section', { classe: 'fiche-critiques', 'aria-labelledby': 'titre-critiques' }, [
      el('h2', { id: 'titre-critiques', texte: `Critiques (${siennes.length})` }),
      siennes.some((c) => c.divulgache)
        ? el('p', { classe: 'aide', texte: 'Les critiques qui révèlent l’intrigue sont repliées : ouvrez-les si vous '
          + 'avez déjà vu l’œuvre.' })
        : null,
      listeCritiques,
    ]),
    formulaire,
  ]);
  return { titre: oeuvre.titre, noeud, focus: message };
}

// Les tons des règles de la page Méthode, dans l'ordre : chacune a le sien sur la pellicule.
const TONS_DE_LA_METHODE = Object.freeze(['ton-rose', 'ton-ambre', 'ton-turquoise', 'ton-cyan', 'ton-violet',
  'ton-lime']);

async function vueMethode() {
  const critiques = await source.listerCritiques();
  const m = moyenneGenerale(critiques);
  const exempleUne = (POIDS_A_PRIORI * m + NOTE_MAX) / (POIDS_A_PRIORI + 1);
  // Chaque règle est un photogramme de la pellicule : son numéro est dessiné par la feuille de style, son ton
  // vient de la liste ci-dessus.
  let rang = 0;
  const section = (titre, paragraphes) => {
    const ton = TONS_DE_LA_METHODE[rang % TONS_DE_LA_METHODE.length];
    rang += 1;
    return el('section', { classe: `bloc etape ${ton}` }, [
      el('h2', { texte: titre }),
      ...paragraphes.map((p) => (p instanceof Node ? p : el('p', { texte: p }))),
    ]);
  };
  // La fiabilité, comme la fiche la montre : les témoins et le texte de chaque palier.
  const paliers = [SEUILS_DE_FIABILITE.provisoire, SEUILS_DE_FIABILITE.aConfirmer, SEUILS_DE_FIABILITE.solide]
    .map((n) => fiabilite(n));
  const noeud = el('div', { classe: 'methode' }, [
    el('div', { classe: 'methode-tete' }, [
      el('p', { classe: 'surtitre', texte: 'La méthode, en clair' }),
      el('h1', { classe: 'titre-vue titre-methode', tabindex: '-1' }, [
        el('span', { classe: 'titre-methode-haut', texte: 'Comment les notes' }),
        ' ',
        el('span', { classe: 'titre-methode-bas', texte: 'sont calculées' }),
      ]),
      el('p', { classe: 'chapeau', texte: 'Tous les calculs sont faits dans un module à part (notes.js), essayé par '
        + 'des tests automatiques. Rien n’est caché : voici chaque règle en clair.' }),
    ]),
    el('div', { classe: 'pellicule' }, [
      section('La note du site : une moyenne pondérée', [
        'Une moyenne simple donne trop de poids aux premières notes : une seule critique à 10 placerait une œuvre en '
        + 'tête. La note du site fait donc comme si chaque œuvre recevait d’avance quelques notes égales à la moyenne '
        + 'de tout le site.',
        el('p', { classe: 'formule', texte: 'note du site = (C × m + somme des notes) ÷ (C + n)' }),
        `Ici, C = ${POIDS_A_PRIORI} (le poids de l’a priori), m = ${formaterNote(m)} (la moyenne de toutes les `
        + `critiques du site en ce moment ; ${formaterNote(NOTE_NEUTRE)} quand il n’y en a aucune) et n est le nombre `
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
      section('Ce que la fiche montre aussi', [
        'Le nombre de critiques, la moyenne simple et la médiane (la note du milieu quand on les range : une rafale '
        + 'de notes extrêmes la déplace peu), et la répartition des notes de 1 à 10, pour voir si une œuvre fait '
        + 'consensus ou divise.',
        'La fiabilité dépend du nombre de critiques ; la fiche la montre en trois témoins :',
        el('ul', { classe: 'legende-fiabilite' }, paliers.map((palier, i) =>
          el('li', { classe: `fiabilite fiabilite-${palier.code}` }, [
            temoins(i + 1),
            el('span', { texte: palier.texte }),
          ]))),
      ]),
      section('Une critique argumentée', [
        `Une note ne compte que si elle s’accompagne d’un texte d’au moins ${LONGUEUR_MIN} caractères visibles (les `
        + 'espaces répétés comptent pour un ; les caractères invisibles et les accents ajoutés sur une lettre ne '
        + `comptent pas), et de ${LONGUEUR_MAX.toLocaleString('fr-FR')} caractères au plus. Une seule critique par `
        + 'compte et par œuvre : en écrire une autre remplace la première.',
      ]),
      section('Les notes par critère', [
        el('ul', { classe: 'critique-criteres criteres-methode', 'aria-label': 'Les critères' },
          CRITERES.map(({ nom }) => el('li', { classe: 'critere', texte: nom }))),
        'Scénario, interprétation, image et son, rythme : chacun de 1 à 10, ou « pas d’avis ». La moyenne d’un '
        + 'critère ne compte que les critiques qui l’ont noté, et les critères ne changent pas la note du site : ils '
        + 'l’expliquent.',
      ]),
      section('Les divulgâchis', [
        'L’auteur indique si sa critique révèle l’intrigue. Une telle critique est repliée sur la fiche et '
        + 'n’apparaît pas sur l’accueil : on l’ouvre seulement si on le veut.',
      ]),
      section('Ce que cette démonstration n’est pas', [
        'Les critiques signées « compte-demo-… » sont des exemples écrits pour la démonstration, pas des avis de vrais '
        + 'spectateurs ; les vôtres restent dans la page et disparaissent au rechargement. Il n’y a ni compte, ni '
        + 'connexion, ni publicité, ni traceur, ni appel à un site extérieur.',
      ]),
    ]),
  ]);
  return { titre: 'Méthode', noeud };
}

/** Une adresse inconnue : le viseur d'une caméra qui tourne, et rien dans le champ. */
function vueIntrouvable() {
  const noeud = el('div', { classe: 'introuvable' }, [
    el('div', { classe: 'viseur', 'aria-hidden': 'true' }, [
      el('span', { classe: 'viseur-rec', texte: 'REC' }),
      el('span', { classe: 'viseur-code', texte: 'TC 00:04:04:00' }),
      el('span', { classe: 'viseur-texte', texte: 'Rien dans le champ' }),
    ]),
    el('div', { classe: 'introuvable-texte' }, [
      el('p', { classe: 'surtitre', texte: 'Hors champ' }),
      titreDeVue('Page introuvable'),
      el('p', { classe: 'chapeau' }, ['Cette adresse ne mène à rien. ',
        el('a', { href: '#/', texte: 'Revenir à l’accueil' })]),
    ]),
  ]);
  return { titre: 'Page introuvable', noeud };
}

// ---------------------------------------------------------------------------------------------------------------
// Routeur

function lireRoute() {
  const parties = location.hash.replace(/^#\/?/, '').split('/').filter((p) => p !== '');
  let segments;
  try {
    segments = parties.map((p) => decodeURIComponent(p));
  } catch {
    return { nom: 'introuvable' };
  }
  if (segments.length === 0) {
    return { nom: 'accueil' };
  }
  if (segments.length === 1 && segments[0] === 'catalogue') {
    return { nom: 'catalogue' };
  }
  if (segments.length === 1 && segments[0] === 'methode') {
    return { nom: 'methode' };
  }
  if (segments.length === 2 && segments[0] === 'oeuvre') {
    return { nom: 'oeuvre', id: segments[1] };
  }
  return { nom: 'introuvable' };
}

function construire(route) {
  switch (route.nom) {
    case 'accueil':
      return vueAccueil();
    case 'catalogue':
      return vueCatalogue();
    case 'methode':
      return vueMethode();
    case 'oeuvre':
      return vueOeuvre(route.id);
    default:
      return vueIntrouvable();
  }
}

function marquerLienActif(nom) {
  const actif = nom === 'oeuvre' ? 'catalogue' : nom;
  for (const lien of document.querySelectorAll('.navigation a[data-lien]')) {
    if (lien.dataset.lien === actif) {
      lien.setAttribute('aria-current', 'page');
    } else {
      lien.removeAttribute('aria-current');
    }
  }
}

async function afficher({ garderPosition = false } = {}) {
  numeroDeRendu += 1;
  const numero = numeroDeRendu;
  const route = lireRoute();
  let contenu;
  try {
    contenu = await construire(route);
  } catch (erreur) {
    console.error(erreur);
    contenu = {
      titre: 'Erreur',
      noeud: el('div', {}, [titreDeVue('Une erreur est survenue'),
        el('p', { texte: 'La page n’a pas pu être affichée. Rechargez-la pour recommencer.' })]),
    };
  }
  if (numero !== numeroDeRendu) {
    return;
  }
  const position = window.scrollY;
  if (!garderPosition) {
    // L'arrivée sur une page : elle monte en fondu (la feuille de style coupe ce mouvement si l'on demande moins
    // d'animations). La classe part ensuite, pour que les filtres et les mises à jour de la page ne rejouent rien.
    const noeud = contenu.noeud;
    noeud.classList.add('entree');
    noeud.addEventListener('animationend', (evenement) => {
      if (evenement.target === noeud) {
        noeud.classList.remove('entree');
      }
    });
  }
  vue.replaceChildren(contenu.noeud);
  document.title = `${contenu.titre} · ${NOM_DU_SITE}`;
  marquerLienActif(route.nom);
  if (garderPosition) {
    window.scrollTo(0, position);
    if (contenu.focus) {
      contenu.focus.focus({ preventScroll: false });
    }
  } else {
    window.scrollTo(0, 0);
    // Après un changement de page (pas au premier affichage), le titre reçoit le focus : un lecteur d'écran
    // annonce la nouvelle page.
    const titre = vue.querySelector('h1');
    if (titre && !premierAffichage) {
      titre.focus({ preventScroll: true });
    }
  }
  premierAffichage = false;
}

// ---------------------------------------------------------------------------------------------------------------
// Thème : la salle (sombre, l'identité du site, par défaut), le programme papier (clair) ou celui du système
// (auto) ; le choix vaut pour la visite seulement, il n'est enregistré nulle part.

const THEMES = Object.freeze(['sombre', 'clair', 'auto']);
const NOMS_DES_THEMES = Object.freeze({ sombre: 'sombre', clair: 'clair', auto: 'automatique, celui du système' });
let theme = 'sombre';
const boutonTheme = document.getElementById('bouton-theme');

function appliquerTheme() {
  if (theme === 'auto') {
    delete document.documentElement.dataset.theme;
  } else {
    document.documentElement.dataset.theme = theme;
  }
  boutonTheme.textContent = `Thème : ${theme}`;
  boutonTheme.setAttribute('aria-label', `Thème : ${NOMS_DES_THEMES[theme]}. Changer de thème`);
}

boutonTheme.addEventListener('click', () => {
  theme = THEMES[(THEMES.indexOf(theme) + 1) % THEMES.length];
  appliquerTheme();
});
appliquerTheme();

// Le lien d'évitement mène au contenu sans changer l'ancre (qui porte la route).
document.querySelector('.evitement').addEventListener('click', (evenement) => {
  evenement.preventDefault();
  vue.focus();
});

window.addEventListener('hashchange', () => {
  if (location.hash === '' || location.hash.startsWith('#/')) {
    afficher();
  }
});

afficher();
