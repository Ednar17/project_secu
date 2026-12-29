// La page où l'on écrit une critique. Elle ne montre ni la note du site ni les autres critiques, pour qu'elles
// n'attirent pas la vôtre ; et la note s'y donne en dernier, après les mots et les critères. Ce qu'on y tape est gardé en brouillon à chaque frappe, dans la mémoire de la page seulement.

import { boutonRadio, dire, el, nouvelIdentifiant } from './dom.js';
import {
  CRITERES, LONGUEUR_MAX, LONGUEUR_MIN, NOTE_MAX, NOTE_MIN, POINTS, POINT_MAX, longueur, longueurUtile, normaliserTexte,
} from './notes.js';
import {
  critiqueDe, direCeQuiManque, direLesCriteres, direLesReperes, estDemesure, fautesDe, fautesParChamp, indiceDeDivulgache,
  saisieDe, saisieVide,
} from './saisie.js';
import { occuper } from './pieces.js';
import { classeDePart } from './vignette.js';

/** Les choix d'une échelle de 1 à 10, pour choixUnique. */
const ECHELLE = Array.from({ length: NOTE_MAX - NOTE_MIN + 1 }, (_, i) => [String(NOTE_MIN + i), String(NOTE_MIN + i)]);

/** Un choix unique en boutons radio : `options` = [[valeur, texte, classe de l'étiquette ou rien]…], '' pour « rien ». */
function choixUnique(nom, classe, options) {
  const cases = options.map(([valeur, texte, classeDuTexte = null]) => boutonRadio(nom, valeur, texte, classeDuTexte));
  const radios = cases.map((c) => c.radio);
  return {
    noeud: el('div', { classe }, cases.map((c) => c.noeud)),
    premiere: radios[0],
    lire: () => radios.find((r) => r.checked)?.value ?? '',
    mettre: (valeur) => radios.forEach((r) => {
      r.checked = r.value === valeur;
    }),
  };
}

/** Une étape du formulaire : son numéro, pour l'œil, et son intitulé. */
function etape(numero, intitule, facultatif, enfants, proprietes = {}) {
  return el('fieldset', { classe: 'champ ecrire-etape', ...proprietes }, [
    el('legend', {}, [
      el('span', { classe: 'ecrire-numero', 'aria-hidden': 'true', texte: String(numero) }),
      intitule,
      facultatif ? el('span', { classe: 'ecrire-facultatif', texte: ' (facultatif)' }) : null,
    ]),
    ...enfants,
  ]);
}

/**
 * La page où l'on écrit sur `oeuvre`.
 *   decor : { affiche, couleurs, retour }, ce que la page montre de l'œuvre, et le lien vers sa fiche ;
 *   signature : ce que la page dit de la signature et de ce que la critique devient, un texte ou des textes et des liens ;
 *   demonstration : vrai si rien n'est enregistré, et le bouton le dit ; mienne : sa critique publiée, ou null ; autres : ses autres notes, [{ titre, note }] ;
 *   brouillons : saisie.js ; publier(critique) : enregistre, puis quitte la page, ou rend { ok: false, code, erreurs, sortie } : `sortie`, le geste qui
 *   débloque, ou null ;
 *   intituler(titre) : le titre de l'onglet.
 */
export function pageDEcriture({ oeuvre, decor, signature, demonstration, vues, mienne, autres, brouillons, publier, intituler }) {
  const prefixe = nouvelIdentifiant('ecrire');
  const saisons = oeuvre.saisons ?? 0;
  // Ce que le formulaire dit avant qu'on y touche ; la seule saison d'une série se passe de question.
  const publiee = mienne !== null ? saisieDe(mienne)
    : saisieVide(saisons === 0 ? null : saisons === 1 ? 1 : vues > 0 ? vues : null);
  const brouillon = brouillons.lire(oeuvre.id);
  const titre = `${mienne === null ? 'Votre critique' : 'Modifier votre critique'} : ${oeuvre.titre}`;
  const enSerie = oeuvre.type === 'serie';

  // Les champs. Le message d'une faute a sa place à côté de chacun, vide tant qu'il n'y en a pas.
  const champs = [...(saisons > 1 ? ['saison'] : []), 'pour', 'contre', 'texte', 'note'];
  const messages = Object.fromEntries(champs.map((cle) => (
    [cle, el('p', { classe: 'erreur-champ', id: `${prefixe}-${cle}-erreur` })])));
  const points = Object.fromEntries(POINTS.map(({ cle }) => (
    // Sans type : un champ de texte d'une ligne, c'est le défaut du navigateur.
    [cle, el('input', { id: `${prefixe}-${cle}`, name: cle, dir: 'auto', autocomplete: 'off',
      'aria-describedby': `${prefixe}-points ${messages[cle].id}` })])));
  const zoneTexte = el('textarea', { id: `${prefixe}-texte`, name: 'texte', rows: '9', dir: 'auto',
    'aria-describedby': `${prefixe}-compteur ${messages.texte.id}` });
  const caseDivulgache = el('input', { type: 'checkbox', id: `${prefixe}-divulgache`, name: 'divulgache' });
  const criteres = Object.fromEntries(CRITERES.map(({ cle }) => (
    [cle, choixUnique(cle, 'choix-critere', [['', 'pas d’avis', 'sans-avis'], ...ECHELLE])])));
  const note = choixUnique('note', 'choix-note', ECHELLE);
  // Une série se juge de l'endroit où l'on en est ; s'il n'y a qu'une saison, la question ne se pose pas.
  const saison = saisons < 2 ? null : choixUnique('saison', 'pastilles pastilles-liste', Array.from({ length: saisons },
    (_, i) => [String(i + 1), i + 1 === saisons ? 'Toute la série' : `Saison ${i + 1}`, 'pastille']));

  const lire = () => ({
    saison: saison === null ? publiee.saison : saison.lire(), note: note.lire(),
    criteres: Object.fromEntries(CRITERES.map(({ cle }) => [cle, criteres[cle].lire()])),
    pour: points.pour.value, contre: points.contre.value, texte: zoneTexte.value, divulgache: caseDivulgache.checked,
  });

  // Ce que la page dit pendant qu'on écrit.
  const compteur = el('p', { classe: 'compteur', id: `${prefixe}-compteur` });
  const remplissage = el('span', { classe: 'jauge-remplissage part-0' });
  const jauge = el('span', { classe: 'jauge', 'aria-hidden': 'true' }, remplissage);
  const assezLong = el('p', { classe: 'visuellement-cache', role: 'status' });
  const rappel = el('p', { classe: 'ecrire-rappel', role: 'status' });
  const surLesCriteres = el('p', { classe: 'ecrire-criteres', id: `${prefixe}-criteres` });
  const reperes = el('p', { classe: 'ecrire-reperes', role: 'status' });
  const choisie = el('span', { classe: 'lecture-note', 'aria-hidden': 'true' });
  const reste = el('p', { classe: 'ecrire-reste', id: `${prefixe}-reste` });

  function compter(texte) {
    // Un collage démesuré n'est pas lu à chaque frappe ; il n'est pas coupé non plus : c'est à l'auteur de le faire.
    const demesure = estDemesure(texte);
    const normalise = demesure ? '' : normaliserTexte(texte);
    const [utiles, total] = [longueurUtile(normalise), longueur(normalise)];
    const max = LONGUEUR_MAX.toLocaleString('fr-FR');
    dire(compteur, demesure ? `Bien trop long : ${max} caractères au plus.`
      : utiles === 0 ? `${LONGUEUR_MIN} caractères visibles au moins, ${max} au plus.`
        : utiles < LONGUEUR_MIN ? `Encore ${LONGUEUR_MIN - utiles} caractères visibles, sur ${LONGUEUR_MIN} au moins.`
          : `Assez long pour compter : ${total} caractères, ${max} au plus.`);
    const atteint = utiles >= LONGUEUR_MIN && total <= LONGUEUR_MAX;
    compteur.classList.toggle('compteur-atteint', atteint);
    jauge.classList.toggle('jauge-atteinte', atteint);
    remplissage.className = `jauge-remplissage ${classeDePart(utiles / LONGUEUR_MIN)}`;
    // Le nombre se lit en revenant au champ ; seul le passage du minimum mérite d'être annoncé.
    dire(assezLong, atteint ? 'Le texte est assez long pour compter.' : '');
  }

  /** Le rappel sur l'intrigue : après avoir quitté le texte, pas pendant qu'on l'écrit ; la case le fait taire. */
  function rappeler({ texte, pour, contre, divulgache }) {
    const textes = [texte, pour, contre];
    const indice = divulgache || textes.some(estDemesure) ? null : indiceDeDivulgache(textes.join('\n'));
    dire(rappel, indice === null ? ''
      : `Votre texte dit « ${indice} ». Si ce passage révèle l’intrigue, cochez cette case.`);
  }

  // Les fautes : un résumé en tête, qui reçoit le focus et mène à chaque champ, et chacune à côté du sien.
  const resume = el('div', { classe: 'erreurs', tabindex: '-1' });
  const cibles = { ...points, texte: zoneTexte, note: note.premiere, saison: saison?.premiere };
  const choix = { note, saison };

  function direLaFaute(cle, message) {
    dire(messages[cle], message);
    if (cle in choix) {
      choix[cle].noeud.classList.toggle('choix-invalide', message !== '');
    } else if (message === '') {
      cibles[cle].removeAttribute('aria-invalid');
    } else {
      cibles[cle].setAttribute('aria-invalid', 'true');
    }
  }

  function montrerLesFautes(fautes, { code, sortie = null } = {}) {
    const rang = (cle) => champs.indexOf(cle);
    const lignes = [...fautes].sort(([a], [b]) => rang(a) - rang(b));
    champs.forEach((cle) => direLaFaute(cle, fautes.get(cle) ?? ''));
    resume.replaceChildren(el('div', { role: 'alert' }, [
      // Un refus du serveur n'est pas une faute de saisie : rien n'est à corriger, et le texte est toujours là.
      el('p', { texte: lignes.every(([cle]) => !champs.includes(cle)) ? `Votre ${mienne === null ? 'critique' : 'modification'} ${code === 'incertain' ? 'est peut-être' : 'n’est pas'} publiée. Votre texte est toujours là :`
        : lignes.length === 1 ? 'Une correction est nécessaire :'
        : `${lignes.length} corrections sont nécessaires :` }),
      el('ul', {}, lignes.map(([cle, message]) => el('li', {}, cibles[cle] === undefined ? message
        : el('button', { type: 'button', classe: 'erreur-lien', texte: message,
          ecouter: { click: () => cibles[cle].focus() } })))),
      sortie,
    ]));
    intituler(`Erreur : ${titre}`);
    resume.focus();
  }

  /** Une faute dite s'efface dès qu'elle est corrigée ; on n'en ajoute aucune pendant qu'on écrit. */
  function revoirLesFautes(saisie) {
    const dites = champs.filter((cle) => messages[cle].textContent !== '');
    if (dites.length === 0) {
      return;
    }
    const fautes = fautesDe(saisie, saisons);
    dites.forEach((cle) => direLaFaute(cle, fautes.get(cle) ?? ''));
    if (dites.every((cle) => !fautes.has(cle))) {
      resume.replaceChildren();
      intituler(titre);
    }
  }

  function suivre() {
    const saisie = lire();
    brouillons.garder(oeuvre.id, saisie, publiee);
    compter(saisie.texte);
    if (saisie.divulgache || rappel.textContent !== '') {
      rappeler(saisie);
    }
    dire(surLesCriteres, direLesCriteres(saisie.criteres));
    dire(choisie, `${saisie.note === '' ? '–' : saisie.note} / 10`);
    choisie.classList.toggle('lecture-note-vide', saisie.note === '');
    dire(reperes, saisie.note === '' ? '' : direLesReperes(Number(saisie.note), autres));
    dire(reste, direCeQuiManque(saisie, saisons));
    revoirLesFautes(saisie);
  }

  function mettre(saisie) {
    POINTS.forEach(({ cle }) => {
      points[cle].value = saisie[cle];
    });
    zoneTexte.value = saisie.texte;
    caseDivulgache.checked = saisie.divulgache;
    CRITERES.forEach(({ cle }) => criteres[cle].mettre(saisie.criteres[cle]));
    note.mettre(saisie.note);
    saison?.mettre(saisie.saison);
    suivre();
    rappeler(saisie);
  }

  /** Le brouillon retrouvé : on le dit, on peut l'effacer, et se raviser. */
  function bandeauDuBrouillon() {
    let efface = null;
    const etat = el('p', { role: 'status' });
    const geste = el('button', { type: 'button', classe: 'bouton bouton-secondaire' });
    const montrer = () => {
      dire(etat, efface === null ? 'Brouillon repris. Il reste ici jusqu’au rechargement de la page.'
        : 'Brouillon effacé.');
      dire(geste, efface !== null ? 'Remettre le brouillon'
        : mienne === null ? 'Repartir de zéro' : 'Revenir à la critique publiée');
    };
    geste.addEventListener('click', () => {
      const avant = lire();
      mettre(efface ?? publiee);
      efface = efface === null ? avant : null;
      montrer();
    });
    montrer();
    return el('div', { classe: 'brouillon' }, [etat, geste]);
  }

  const envoi = el('button', { type: 'submit', classe: 'bouton bouton-plein', 'aria-describedby': reste.id,
    texte: `${mienne === null ? 'Publier' : demonstration ? 'Enregistrer la modification' : 'Remplacer ma critique'}${demonstration ? ' (démonstration)' : ''}` });
  let enCours = false;
  async function envoyer(evenement) {
    evenement.preventDefault();
    if (enCours) {
      return;
    }
    enCours = true;
    // Une fois publiée, la page se quitte : le second clic d'un double clic ne doit pas reculer d'une étape de plus.
    let faite = false;
    try {
      const saisie = lire();
      let fautes = fautesDe(saisie, saisons);
      let r;
      if (fautes.size === 0) {
        r = await occuper(envoi, 'Envoi en cours…', () => publier(critiqueDe(saisie)));
        faite = r.ok;
        fautes = fautesParChamp(r.ok ? [] : r.erreurs);
      }
      if (!faite) {
        montrerLesFautes(fautes, r);
      }
    } finally {
      enCours = faite;
    }
  }

  const questions = [
    'Qu’est-ce qui vous reste, un jour après ?',
    'Quel choix du film l’explique : une scène, un acteur, un cadre, un silence ?',
    enSerie ? 'À qui la conseilleriez-vous, et à qui non ?' : 'À qui le conseilleriez-vous, et à qui non ?',
  ].map((q) => (enSerie ? q.replace('du film', 'de la série') : q));

  let numero = 0;
  const suivante = (...contenu) => {
    numero += 1;
    return etape(numero, ...contenu);
  };
  const formulaire = el('form', { classe: 'bloc formulaire', novalidate: true, 'aria-label': 'Votre critique',
    ecouter: { submit: envoyer, input: suivre } }, [
    resume,
    brouillon === null ? null : bandeauDuBrouillon(),
    saison === null ? null : suivante('Jusqu’où l’avez-vous vue ?', false, [
      el('p', { classe: 'aide', id: `${prefixe}-saison`, texte: 'Votre critique le dira : on ne juge pas une série de la '
        + 'même façon après une saison ou après la fin.' }),
      saison.noeud,
      messages.saison,
    ], { 'aria-describedby': `${prefixe}-saison ${messages.saison.id}` }),
    suivante('En une ligne', true, [
      el('p', { classe: 'aide', id: `${prefixe}-points`, texte: `Ce qui marche, ce qui coince : ${POINT_MAX} caractères `
        + 'au plus chacun. La fiche les met face à face avec ceux des autres. Sans réserve, laissez vide.' }),
      el('div', { classe: 'grille-points' }, POINTS.map(({ cle, nom }) => el('div', { classe: 'champ' }, [
        el('label', { for: points[cle].id, texte: nom }), points[cle], messages[cle],
      ]))),
    ]),
    suivante('En détail', false, [
      el('ul', { classe: 'ecrire-questions' }, questions.map((q) => el('li', { texte: q }))),
      el('label', { for: zoneTexte.id, texte: 'Votre critique' }),
      zoneTexte,
      el('div', { classe: 'compteur-ligne' }, [jauge, compteur]),
      assezLong,
      messages.texte,
      el('div', { classe: 'champ champ-case' }, [
        caseDivulgache,
        el('label', { for: caseDivulgache.id,
          texte: 'Ma critique révèle des éléments de l’intrigue (elle sera repliée par défaut)' }),
      ]),
      rappel,
    ]),
    suivante('Critère par critère', true, CRITERES.map(({ cle, nom }) => (
      el('fieldset', { classe: 'ecrire-critere' }, [el('legend', { texte: nom }), criteres[cle].noeud])))),
    suivante('Votre note, pour finir', false, [
      surLesCriteres,
      el('div', { classe: 'choix-note-ligne' }, [note.noeud, choisie]),
      messages.note,
      reperes,
    ], { 'aria-describedby': `${surLesCriteres.id} ${messages.note.id}` }),
    el('div', { classe: 'ecrire-fin' }, [
      envoi,
      reste,
    ]),
  ]);
  // Quitter un champ de texte : le moment de relire ce qu'on vient d'y écrire.
  [zoneTexte, ...Object.values(points)].forEach((zone) => {
    zone.addEventListener('change', () => rappeler(lire()));
  });
  mettre(brouillon ?? publiee);

  const noeud = el('div', { classe: `ecrire ${decor.couleurs}` }, [
    decor.retour,
    el('div', { classe: 'ecrire-corps' }, [
      el('div', { classe: 'ecrire-affiche' }, decor.affiche),
      el('div', { classe: 'ecrire-tete' }, [
        el('h1', { classe: 'titre-vue', tabindex: '-1', texte: titre }),
      ]),
      el('div', { classe: 'ecrire-regle' }, [
        el('p', { classe: 'chapeau',
          texte: 'Ni la note du site ni les autres critiques ne s’affichent ici : votre avis reste le vôtre.' }),
        el('p', { classe: 'aide' }, signature),
      ]),
      formulaire,
    ]),
  ]);
  return { titre, noeud };
}

/** Où mène l'invitation à écrire, et ses mots selon ce qui existe déjà. */
export function motsPourEcrire(brouillon, mienne, premiere) {
  if (brouillon) {
    return 'Reprendre votre brouillon';
  }
  if (mienne) {
    return 'Modifier votre critique';
  }
  return premiere ? 'Écrire la première critique' : 'Écrire une critique';
}
