// Les écrans de compte : s'inscrire, se connecter, son profil, se déconnecter ; et ce que la page dit quand le serveur des critiques
// refuse ou ne répond pas. Tout passe par la source (source.js), que ce module reçoit : il n'appelle personne lui-même.
//
// Un mot de passe ne vit que dans son champ : vidé dès qu'il est parti, que la réponse soit bonne ou non, jamais gardé, jamais redit.
// Dans la démonstration il n'y a pas de comptes : aucun champ ne s'affiche, pour que personne n'y tape un vrai mot de passe.
//
// Places réservées, tant que ces décisions ne sont pas prises ; rien ne s'affiche : « mot de passe oublié » irait sous le formulaire de
// connexion ; « supprimer mon compte » et les avis de la modération, au bas du profil.

import { adresseDEcriture, adresseDesCritiques } from './adresses.js';
import { dire, el, nouvelIdentifiant } from './dom.js';
import { annees, menerA, occuper, titreDeVue } from './pieces.js';

const CATALOGUE = '#/catalogue';
const [INSCRIPTION, CONNEXION, PROFIL, DECONNEXION] = ['#/inscription', '#/connexion', '#/profil', '#/deconnexion'];

/** Ce qui s'est passé, puis quoi faire ; `attendre` : combien, quand le serveur a trop de demandes. */
const REFUS = Object.freeze({
  refusee: ['Votre demande n’est pas passée.', 'Vérifiez ce que vous avez écrit, puis réessayez.'],
  acces: ['Votre demande a été refusée.', 'Recommencez. Si cela continue, rechargez la page.'],
  lente: ['La demande a mis trop de temps.', 'Vérifiez votre connexion internet, puis réessayez.'],
  indisponible: ['Le site est momentanément indisponible.', 'Recommencez dans quelques minutes.'],
  attente: ['Le site ne sait pas encore faire cela.', 'Ce n’est pas de votre faute.'],
  panne: ['Le site ne répond pas.', 'Vérifiez votre connexion internet, puis réessayez.'],
  autre: ['Le site a eu un problème.', 'Ce n’est pas de votre faute : réessayez plus tard.'],
});

/** { titre, suite } : un refus en mots simples. `rien` : ce qui n'a pas eu lieu, pour qu'on ne se le demande pas. */
export function direLeRefus(code, { rien = '', attendre = 'Attendez un peu' } = {}) {
  const [titre, faire] = code === 'trop' ? ['Trop de demandes.', `${attendre}, puis réessayez.`]
    : REFUS[Object.hasOwn(REFUS, code) ? code : 'autre'];
  return { titre, suite: [rien, faire].filter((t) => t !== '').join(' ') };
}

const bouton = (href, texte) => el('a', { classe: 'bouton bouton-plein', href, texte });
const lien = (href, texte) => el('a', { classe: 'lien', href, texte });

/** Un champ, son aide et la place de sa faute, vide tant qu'il n'y en a pas. */
function champDeCompte(nom, libelle, proprietes, aide = null) {
  const id = nouvelIdentifiant(nom);
  const faute = el('p', { classe: 'erreur-champ', id: `${id}-erreur` });
  const entree = el('input', { id, name: nom, autocapitalize: 'none', spellcheck: 'false', ...proprietes,
    'aria-describedby': aide === null ? faute.id : `${id}-aide ${faute.id}` });
  const direLaFaute = (message) => {
    dire(faute, message);
    if (message === '') {
      entree.removeAttribute('aria-invalid');
    } else {
      entree.setAttribute('aria-invalid', 'true');
    }
  };
  // Une faute dite s'efface dès qu'on y revient : la suivante se dira à l'envoi.
  entree.addEventListener('input', () => direLaFaute(''));
  return { entree, direLaFaute, noeud: el('div', { classe: 'champ' }, [
    el('label', { for: id, texte: libelle }), entree, aide === null ? null : el('p', { classe: 'aide', id: `${id}-aide`, texte: aide }), faute,
  ]) };
}

/** Le champ d'un mot de passe, et la case qui le montre : on ne peut pas encore le remplacer, autant voir ce qu'on tape. */
function champSecret(libelle, autocomplete, aide = null) {
  const champ = champDeCompte('motDePasse', libelle, { type: 'password', autocomplete }, aide);
  const voir = el('input', { type: 'checkbox', id: nouvelIdentifiant('voir') });
  const montrer = () => champ.entree.setAttribute('type', voir.checked ? 'text' : 'password');
  voir.addEventListener('change', montrer);
  return { ...champ, noeuds: [champ.noeud, el('div', { classe: 'champ champ-case' }, [
    voir, el('label', { for: voir.id, texte: 'Montrer le mot de passe' })])],
  vider: () => {
    champ.entree.value = '';
    voir.checked = false;
    montrer();
  } };
}

/**
 * Un formulaire : ses champs par nom, un seul bouton, et en tête la place d'un refus, qui reçoit le focus. `envoyer` rend ce que rend la
 * source ; `reussir` et `refuser(r)` disent la suite, ou `refuser` rend de quoi remplir le refus : { titre, suite, sortie }.
 */
function formulaire({ nom, champs, noeuds, envoi, enCours, envoyer, reussir, refuser }) {
  const refus = el('div', { classe: 'erreurs', tabindex: '-1' });
  const statut = el('p', { classe: 'visuellement-cache', role: 'status' });
  const geste = el('button', { type: 'submit', classe: 'bouton bouton-plein', texte: envoi });

  async function soumettre(evenement) {
    evenement.preventDefault();
    await occuper(geste, enCours, async () => {
      refus.replaceChildren();
      Object.values(champs).forEach((c) => c.direLaFaute(''));
      const r = await envoyer();
      // Partie entre-temps, la personne n'a plus à être dérangée : ni titre, ni focus, ni changement de page.
      if (!noeud.isConnected) {
        return;
      }
      if (r.ok) {
        await reussir(r);
        return;
      }
      const fautes = r.erreurs.filter((e) => Object.hasOwn(champs, e.champ));
      if (fautes.length > 0) {
        fautes.forEach((e) => champs[e.champ].direLaFaute(e.message));
        champs[fautes[0].champ].entree.focus();
        return;
      }
      const dit = await refuser(r);
      if (dit !== null) {
        refus.replaceChildren(phraseDuRefus(dit));
        refus.focus();
      }
    }, statut);
  }

  const noeud = el('form', { classe: 'ecran-formulaire', novalidate: true, 'aria-label': nom, ecouter: { submit: soumettre } }, [
    refus, ...noeuds, el('div', { classe: 'actions' }, geste), statut]);
  return noeud;
}

function phraseDuRefus({ titre, suite, sortie = null }) {
  return el('div', { classe: 'message', role: 'alert' }, [el('p', {}, [el('strong', { texte: titre }), ` ${suite}`]), sortie]);
}

/** Ce qui manque se dit ici ; ce qui est mal formé, dans source.js. */
function fautesDeVide(valeurs) {
  const mots = { courriel: 'Écrivez votre adresse.', motDePasse: 'Écrivez votre mot de passe.', pseudo: 'Écrivez votre pseudo.' };
  const erreurs = Object.entries(valeurs).filter(([, v]) => v === '').map(([champ]) => ({ champ, message: mots[champ] }));
  return erreurs.length === 0 ? null : { ok: false, erreurs };
}

/**
 * Les écrans, sur une source. Ce que la page leur prête :
 *   afficher()                    refaire la page affichée ; allerA(adresse) : en prendre une autre, à la place de celle-ci ;
 *   depart()                      la page d'où l'on vient, comme lireAdresse la dit ; intituler(titre) : le titre de l'onglet ;
 *   annoncer(message), prendreAnnonce() : le message que la prochaine page doit dire ;
 *   brouillons ; oublierLaVisite() : ce qu'on sait de la personne, effacé quand elle part ;
 *   actions(critique, titre)      Modifier et Supprimer ; date(iso), parDate(a, b), extrait(texte).
 */
export function creerComptes(source, page) {
  // Le texte qu'on était en train d'écrire quand il a fallu se connecter : { id, adresse }, ou null.
  let aReprendre = null;
  // Le pseudo choisi pendant la visite : tant que le compte n'a pas de critique, le serveur ne sait pas le redire (CONTRAT.md).
  let pseudoChoisi = null;

  function suivreLeDepart() {
    const { nom, id } = page.depart();
    if (nom === 'ecrire') {
      aReprendre = { id, adresse: adresseDEcriture(id) };
    } else if (nom !== 'connexion' && nom !== 'inscription') {
      aReprendre = null;
    }
  }

  const ecran = (titre, enfants, { large = false, focus = null } = {}) => ({ titre, lien: 'profil', focus,
    noeud: el('div', { classe: large ? 'ecran ecran-large' : 'ecran' }, [titreDeVue(titre), ...enfants]) });

  /** L'écran change d'état sur place : son nouveau titre reçoit le focus, et un lecteur d'écran le dit. */
  function passerA(noeud, titre, enfants) {
    const grand = titreDeVue(titre);
    noeud.replaceChildren(grand, ...enfants.filter((e) => e !== null));
    page.intituler(titre);
    menerA(grand);
  }

  /** Le message laissé par la page d'avant, ou null. */
  function annonceDe(message = page.prendreAnnonce()) {
    return message === null ? null : el('div', { classe: 'annonce', role: 'status', tabindex: '-1' }, message);
  }

  function inscription() {
    suivreLeDepart();
    const courriel = champDeCompte('courriel', 'Votre adresse électronique', { type: 'email', autocomplete: 'email' },
      'Elle sert à vous connecter. Elle n’est jamais affichée.');
    const secret = champSecret('Un mot de passe', 'new-password',
      '15 caractères au moins. Quelques mots qui se suivent font un bon mot de passe.');
    const vue = ecran('Avec quelle adresse vous inscrire ?', [
      formulaire({ nom: 'Créer un compte', champs: { courriel, motDePasse: secret },
        noeuds: [courriel.noeud, ...secret.noeuds, el('p', { classe: 'aide',
          texte: 'Notez bien ce mot de passe : le site ne sait pas encore le remplacer si vous l’oubliez.' })],
        envoi: 'Créer mon compte', enCours: 'Envoi en cours…',
        envoyer: async () => {
          const valeurs = { courriel: courriel.entree.value.trim(), motDePasse: secret.entree.value };
          const r = fautesDeVide(valeurs) ?? await source.inscrire(valeurs);
          // Une faute de forme n'est pas partie : le mot de passe reste, on le corrige. Sinon, il s'efface.
          if (r.ok || r.code !== undefined) {
            secret.vider();
          }
          return r;
        },
        reussir: () => passerA(vue.noeud, 'Demande reçue', [
          // Le serveur répond pareil si l'adresse a déjà un compte : la page le dit ainsi, sans trahir personne.
          el('p', { texte: 'Si cette adresse n’avait pas encore de compte, il est créé. Connectez-vous avec le mot de passe que vous venez de choisir.' }),
          el('p', { classe: 'aide', texte: 'Vous aviez déjà un compte ? Votre ancien mot de passe n’a pas changé.' }),
          el('div', { classe: 'actions' }, bouton(CONNEXION, 'Me connecter')),
        ]),
        refuser: ({ code }) => {
          if (code === 'inscriptions-fermees') {
            passerA(vue.noeud, 'Les inscriptions sont fermées', [
              el('p', { texte: 'On ne peut pas créer de compte pour le moment. Vous pouvez lire toutes les critiques sans compte.' }),
              el('div', { classe: 'actions' }, bouton(CATALOGUE, 'Lire les critiques'))]);
            return null;
          }
          if (code === 'incertain') {
            passerA(vue.noeud, 'La réponse s’est perdue', [
              el('p', { texte: 'Votre compte est peut-être créé. Essayez de vous connecter avant de recommencer.' }),
              el('div', { classe: 'actions' }, bouton(CONNEXION, 'Essayer de me connecter'))]);
            return null;
          }
          return direLeRefus(code, { rien: 'Aucun compte n’a été créé.', attendre: 'Attendez une heure' });
        } }),
      el('p', {}, ['Déjà inscrit ? ', lien(CONNEXION, 'Se connecter')]),
    ]);
    return vue;
  }

  function connexion() {
    suivreLeDepart();
    const enAttente = aReprendre !== null && page.brouillons.lire(aReprendre.id) !== null;
    const annonce = annonceDe(page.prendreAnnonce() ?? (enAttente ? 'Votre texte vous attend : il reviendra après la connexion.' : null));
    const courriel = champDeCompte('courriel', 'Votre adresse électronique', { type: 'email', autocomplete: 'username' });
    const secret = champSecret('Votre mot de passe', 'current-password');
    return ecran('Avez-vous déjà un compte ?', [
      annonce,
      formulaire({ nom: 'Se connecter', champs: { courriel, motDePasse: secret }, noeuds: [courriel.noeud, ...secret.noeuds],
        envoi: 'Me connecter', enCours: 'Connexion en cours…',
        envoyer: async () => {
          const valeurs = { courriel: courriel.entree.value.trim(), motDePasse: secret.entree.value };
          const vides = fautesDeVide(valeurs);
          if (vides !== null) {
            return vides;
          }
          const r = await source.seConnecter(valeurs);
          secret.vider();
          return r;
        },
        reussir: async () => {
          const adresse = aReprendre?.adresse ?? PROFIL;
          aReprendre = null;
          pseudoChoisi = null;
          await page.allerA(adresse);
        },
        refuser: ({ code }) => (code === 'identifiants'
          ? { titre: 'Adresse ou mot de passe refusés.', suite: 'Vérifiez les deux, puis réessayez.' }
          : code === 'incertain' ? { titre: 'La réponse s’est perdue.', suite: 'Vous êtes peut-être connecté : ouvrez votre compte pour le savoir.',
            sortie: el('button', { type: 'button', classe: 'bouton', texte: 'Ouvrir mon compte', ecouter: { click: () => page.allerA(PROFIL) } }) }
            : direLeRefus(code, { rien: 'Vous n’êtes pas connecté.', attendre: 'Attendez une minute' })) }),
      el('p', {}, ['Pas encore ? ', lien(INSCRIPTION, 'Créer un compte')]),
    ], { focus: annonce });
  }

  /** La session s'est fermée pendant qu'on regardait son profil : la page se refait, et demande de se reconnecter. */
  async function sessionFinie() {
    page.annoncer('Votre session est finie : reconnectez-vous.');
    await page.afficher();
  }

  function choisirUnPseudo() {
    // Pas « pseudo » : les navigateurs récents ont déjà une propriété de ce nom sur leurs éléments, et le noyau le refuse.
    const pseudo = champDeCompte('monPseudo', 'Votre pseudo', { autocomplete: 'off' },
      'De 3 à 30 caractères. Tout le monde le verra : évitez votre vrai nom. On ne peut pas encore le changer.');
    return [
      formulaire({ nom: 'Votre pseudo', champs: { pseudo }, noeuds: [pseudo.noeud], envoi: 'Garder ce pseudo', enCours: 'Envoi en cours…',
        envoyer: async () => fautesDeVide({ pseudo: pseudo.entree.value.trim() }) ?? source.choisirPseudo(pseudo.entree.value),
        reussir: async (r) => {
          pseudoChoisi = r.pseudo;
          page.annoncer(`C’est noté : votre pseudo est « ${r.pseudo} ».`);
          await page.afficher();
        },
        refuser: async ({ code }) => {
          if (code === 'connexion') {
            await sessionFinie();
            return null;
          }
          return direLeRefus(code, { rien: 'Votre pseudo n’est pas enregistré.' });
        } }),
      el('p', { classe: 'aide', texte: 'Vous en avez déjà choisi un ? Ne remplissez rien : il s’affichera ici après votre première critique.' }),
    ];
  }

  function maCritique(critique, oeuvre) {
    return el('li', {}, el('article', { classe: 'critique' }, el('div', { classe: 'critique-contenu' }, [
      el('h3', { classe: 'critique-titre' }, el('a', { href: adresseDesCritiques(oeuvre.id, critique.id), texte: oeuvre.titre })),
      el('p', { classe: 'critique-date', texte: `${annees(oeuvre)}, votre note : ${critique.note} sur 10, le ${page.date(critique.date)}` }),
      el('p', { classe: 'critique-texte', dir: 'auto', texte: page.extrait(critique.texte) }),
      page.actions(critique, oeuvre.titre),
    ])));
  }

  /** `lues` : { critiques, complete }, ou null tant que le serveur ne sait pas les donner. */
  function mesCritiques(lues, oeuvres, principal) {
    if (lues === null) {
      return [el('p', { classe: 'avertissement', texte: 'Vos critiques ne peuvent pas encore s’afficher ici. Vous les retrouvez sur la page de chaque titre.' })];
    }
    if (lues.critiques.length === 0) {
      return [el('p', { texte: 'Vous n’avez rien écrit pour le moment. Choisissez un film ou une série que vous avez vus, et dites ce que vous en pensez.' }),
        el('div', { classe: 'actions' }, el('a', { classe: principal ? 'bouton bouton-plein' : 'bouton', href: CATALOGUE, texte: 'Choisir un film ou une série' }))];
    }
    const parId = new Map(oeuvres.map((o) => [o.id, o]));
    const n = lues.critiques.length;
    return [
      el('h2', { texte: `Vos critiques (${n})` }),
      lues.complete ? null : el('p', { classe: 'avertissement', texte: `Vous en avez davantage : cette page n’en montre que ${n}. `
        + 'Les autres se retrouvent sur la page de chaque titre.' }),
      el('ol', { classe: 'liste-critiques', role: 'list' }, [...lues.critiques].sort(page.parDate).map((c) => maCritique(c, parId.get(c.oeuvre)))),
    ];
  }

  async function profil() {
    let compte;
    let lues;
    try {
      compte = await source.compteCourant();
      lues = !compte.connecte ? null : await source.mesCritiques().catch((erreur) => {
        if (erreur.code === 'attente') {
          return null;
        }
        throw erreur;
      });
    } catch (erreur) {
      if (erreur.code !== 'connexion') {
        throw erreur;
      }
      compte = { connecte: false };
    }
    if (!compte.connecte) {
      return connexion();
    }
    const oeuvres = await source.listerOeuvres();
    const nom = compte.nom ?? pseudoChoisi;
    const annonce = annonceDe();
    return ecran(nom === null ? 'Sous quel nom écrivez-vous ?' : 'Qu’avez-vous écrit ?', [
      annonce,
      ...(nom === null ? choisirUnPseudo() : [el('p', { classe: 'chapeau', texte: `Votre pseudo est « ${nom} ».` })]),
      ...mesCritiques(lues, oeuvres, nom !== null),
      el('p', {}, el('a', { classe: 'lien-seul', href: DECONNEXION, texte: 'Se déconnecter' })),
    ], { large: true, focus: annonce });
  }

  function deconnexion() {
    const partir = (texte) => {
      const geste = el('button', { type: 'button', classe: 'bouton bouton-plein', texte });
      geste.addEventListener('click', () => occuper(geste, 'Déconnexion en cours…', async () => {
        const r = await source.seDeconnecter();
        if (r.ok) {
          // La personne suivante, sur le même appareil, ne doit rien retrouver d'elle.
          page.brouillons.toutOublier();
          page.oublierLaVisite();
          pseudoChoisi = null;
          aReprendre = null;
        }
        if (vue.noeud.isConnected) {
          (r.ok ? faite : echouee)();
        }
      }));
      return geste;
    };
    const faite = () => passerA(vue.noeud, 'Vous êtes déconnecté', [
      el('p', { texte: 'Sur cet appareil, plus personne ne peut écrire en votre nom.' }),
      el('div', { classe: 'actions' }, bouton(CONNEXION, 'Me reconnecter'))]);
    const echouee = () => passerA(vue.noeud, 'Vous êtes peut-être encore connecté', [
      el('div', { classe: 'erreurs' }, phraseDuRefus({ titre: 'La déconnexion n’a pas abouti.', suite: 'Si d’autres personnes se servent de cet '
        + 'appareil, ne partez pas avant d’avoir réessayé.' })),
      el('div', { classe: 'actions' }, partir('Réessayer')),
      el('p', { classe: 'aide', texte: 'Si rien n’y fait, la session se ferme toute seule après 15 minutes sans activité.' })]);
    const vue = ecran('Voulez-vous vous déconnecter ?', [
      page.brouillons.enCours() ? el('p', { texte: 'Vous avez un texte qui n’est pas publié : il sera perdu.' }) : null,
      el('div', { classe: 'actions' }, [partir('Me déconnecter'), el('a', { classe: 'bouton bouton-secondaire', href: PROFIL, texte: 'Rester connecté' })]),
    ]);
    return vue;
  }

  /** La démonstration n'a pas de comptes : la page le dit, sans aucun champ. */
  function fermes() {
    return ecran('Les comptes ne sont pas encore ouverts', [
      el('p', { texte: 'Vous pouvez déjà essayer d’écrire une critique : elle reste dans la page, et disparaît quand vous la rechargez.' }),
      el('div', { classe: 'actions' }, bouton(CATALOGUE, 'Choisir un film ou une série')),
    ]);
  }

  const ouvrir = (vue) => (source.estUneDemonstration ? fermes : vue);
  return Object.freeze({
    inscription: ouvrir(inscription),
    connexion: ouvrir(connexion),
    profil: ouvrir(profil),
    deconnexion: ouvrir(deconnexion),

    /** Une page que le serveur des critiques n'a pas pu remplir : ce qui s'est passé, et de quoi réessayer. */
    panne(erreur) {
      if (erreur.code === 'connexion') {
        return connexion();
      }
      const { titre, suite } = direLeRefus(erreur.code, { rien: 'Cette page ne peut pas s’afficher ; rien n’est perdu.' });
      return ecran(titre.replace(/\.$/, ''), [el('p', { role: 'alert', texte: suite }),
        el('div', { classe: 'actions' }, el('button', { type: 'button', classe: 'bouton bouton-plein', texte: 'Réessayer', ecouter: { click: () => page.afficher() } }))]);
    },

    /** Le geste qui débloque une critique refusée, sous le refus : se reconnecter, vérifier, ou reprendre celle qui existe ; ou null. */
    sortieApres(code) {
      if (['connexion', 'acces', 'critique-refusee'].includes(code)) {
        return el('a', { classe: 'bouton', href: CONNEXION, texte: 'Me reconnecter' });
      }
      return code === 'incertain' ? el('a', { classe: 'bouton', href: PROFIL, texte: 'Voir mes critiques' })
        : code === 'doublon' ? el('button', { type: 'button', classe: 'bouton', texte: 'Modifier celle qui existe', ecouter: { click: () => page.afficher() } }) : null;
    },

    /** Ce que la page où l'on écrit dit de la signature et de ce que la critique devient. */
    signature(compte, modifie) {
      if (source.estUneDemonstration) {
        return `Elle sera signée « ${compte.nom} », et disparaîtra au rechargement de la page.`;
      }
      if (!compte.connecte) {
        return ['Vous n’êtes pas connecté. ', lien(CONNEXION, 'Connectez-vous'), ' pour publier : votre texte restera ici.'];
      }
      const nom = compte.nom ?? pseudoChoisi;
      return [nom === null ? 'Elle sera publique.' : `Elle sera publique, et signée « ${nom} ».`,
        modifie ? ' Elle remplacera l’ancienne, et dira qu’elle a été modifiée aujourd’hui.' : null];
    },
  });
}
