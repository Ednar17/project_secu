// Essais des écrans de compte (site/vue-comptes.js) : la vraie source « langage » contre le faux serveur, dans le faux DOM du noyau. Leur
// place dans la page (adresses, en-tête, page où l'on écrit) est essayée par tests/rendu.test.js ; ce qui se voit ne l'est pas ici.
import { afterEach, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';

import { creerFauxDom } from '../front-maison/outils/faux-dom.js';
import { controlerAttribut } from '../site/attributs.js';
import { creerBrouillons, saisieVide } from '../site/saisie.js';
import { creerSource } from '../site/source.js';
import { direLeRefus, creerComptes } from '../site/vue-comptes.js';
import { CATALOGUE } from '../site/catalogue.js';
import { TEXTE, fauxServeur, json } from './faux-langage.js';

const ROMA = CATALOGUE.find((o) => o.id === 'roma').wikidata;
const LUNE = { courriel: 'lune@exemple.test', motDePasse: 'phrase d’essai numéro un' };
const critique = { note: 7, criteres: { scenario: null, interpretation: null, imageSon: null, rythme: null }, texte: TEXTE, divulgache: false };

const vraiFetch = globalThis.fetch;
const vraieErreur = console.error;
let dom;
let retirer;
let dites;
beforeEach(() => {
  dom = creerFauxDom();
  retirer = dom.installer();
  // Chromium récent : ses éléments ont une propriété « pseudo », donc aucun champ ne peut porter ce nom (vu à l'écran).
  globalThis.HTMLFormElement.prototype.pseudo = null;
  dites = [];
  console.error = (...args) => dites.push(args.join(' '));
});
afterEach(() => {
  assert.deepEqual(dites, [], 'rien dans la console');
  globalThis.fetch = vraiFetch;
  console.error = vraieErreur;
  retirer();
});

const refuser = (statut) => () => json(statut, { erreur: '<b>secret du serveur</b>' });
const couper = () => {
  throw new TypeError('coupé');
};
const enClair = (noeud) => noeud.textContent.replaceAll('\u00a0', ' ');

/** Une page qui ne tient que les écrans de compte ; `faits` : ce qu'ils lui ont demandé. */
function monter({ mode = 'langage', depart = { nom: 'accueil' } } = {}) {
  const source = creerSource({ mode });
  const boite = dom.document.createElement('main');
  dom.document.body.append(boite);
  const p = { source, boite, faits: [], titre: '', depart, nom: null, brouillons: creerBrouillons() };
  let annonce = null;
  const comptes = creerComptes(source, {
    afficher: () => p.ouvrir(p.nom),
    allerA: async (adresse) => {
      p.faits.push(adresse);
      p.depart = { nom: p.nom };
    },
    depart: () => p.depart,
    intituler: (titre) => {
      p.titre = titre;
    },
    annoncer: (message) => {
      annonce = message;
    },
    prendreAnnonce: () => {
      const message = annonce;
      annonce = null;
      return message;
    },
    brouillons: p.brouillons,
    oublierLaVisite: () => p.faits.push('oubli'),
    actions: (c, titre) => {
      const zone = dom.document.createElement('div');
      zone.textContent = `[gestes sur ${titre}]`;
      return zone;
    },
    date: () => '3 décembre 2026',
    parDate: (a, b) => Date.parse(b.date) - Date.parse(a.date),
    extrait: (texte) => texte.slice(0, 40),
  });
  Object.assign(p, { comptes,
    ouvrir: async (nom) => {
      p.nom = nom;
      const vue = await comptes[nom]();
      boite.replaceChildren(vue.noeud);
      p.titre = vue.titre;
      verifier(p);
      return vue;
    },
    texte: () => enClair(boite),
    h1: () => [...boite.querySelectorAll('h1')].map(enClair),
    champ: (nom) => [...boite.querySelectorAll('input')].find((e) => e.getAttribute('name') === nom),
    bouton: (texte) => [...boite.querySelectorAll('button')].find((e) => enClair(e) === texte),
    liens: () => [...boite.querySelectorAll('a')].map((a) => a.getAttribute('href')),
    refus: () => enClair(boite.querySelector('.erreurs')),
    envoyer: async (saisie) => {
      for (const [nom, valeur] of Object.entries(saisie)) {
        p.champ(nom).value = valeur;
      }
      await soumettre(p);
      verifier(p);
    } });
  return p;
}

/** Joue l'envoi du formulaire comme le navigateur, et attend la fin de la demande. */
async function soumettre(p) {
  p.boite.querySelector('form').dispatchEvent(new dom.Evenement('submit'));
  await finir();
}

async function finir() {
  const limite = Date.now() + 2000;
  do {
    await new Promise((r) => setImmediate(r));
  } while (Date.now() < limite && [...dom.document.querySelectorAll('button')].some((b) => b.getAttribute('aria-disabled') === 'true'));
  for (let i = 0; i < 30; i += 1) {
    await new Promise((r) => setImmediate(r));
  }
}

/** Ce qui vaut pour chaque état de chaque écran : un seul grand titre, au plus un bouton plein, rien d'écrit par le serveur, des attributs permis. */
function verifier(p) {
  assert.equal(p.h1().length, 1, p.h1().join());
  assert.ok(p.boite.querySelectorAll('.bouton-plein').length <= 1, 'un seul bouton plein');
  assert.doesNotMatch(p.texte(), /secret du serveur|<b>|undefined|null|\[object/);
  for (const e of p.boite.querySelectorAll('*')) {
    for (const nom of e.getAttributeNames().filter((n) => !['class', 'aria-invalid'].includes(n))) {
      assert.doesNotThrow(() => controlerAttribut(nom, e.getAttribute(nom)), `${nom}=${e.getAttribute(nom)}`);
    }
    assert.notEqual(e.getAttribute('data-refusee'), '');
  }
}

async function connecte(serveur, options) {
  const p = monter(options);
  await p.source.inscrire(LUNE);
  await p.source.seConnecter(LUNE);
  serveur.vus.length = 0;
  return p;
}

// ---------------------------------------------------------------------------------------------------------------

test('la démonstration n’a pas de comptes : chaque écran le dit, sans un seul champ, et n’appelle personne', async () => {
  globalThis.fetch = () => assert.fail('un appel');
  const p = monter({ mode: 'demonstration' });
  for (const nom of ['inscription', 'connexion', 'profil', 'deconnexion']) {
    await p.ouvrir(nom);
    assert.deepEqual(p.h1(), ['Les comptes ne sont pas encore ouverts']);
    assert.equal(p.boite.querySelectorAll('input').length, 0);
    assert.deepEqual(p.liens(), ['#/catalogue']);
  }
});

test('s’inscrire : ce qui manque se dit à côté du champ, sans rien envoyer', async () => {
  const serveur = fauxServeur();
  const p = monter();
  await p.ouvrir('inscription');
  assert.deepEqual(p.h1(), ['Avec quelle adresse vous inscrire ?']);
  const [courriel, secret] = [p.champ('courriel'), p.champ('motDePasse')];
  assert.deepEqual([courriel.getAttribute('type'), secret.getAttribute('type'), secret.getAttribute('autocomplete')], ['email', 'password', 'new-password']);
  assert.deepEqual([courriel.value, secret.value], ['', ''], 'rien de prérempli');
  await soumettre(p);
  assert.match(p.texte(), /Écrivez votre adresse\..*Écrivez votre mot de passe\./);
  assert.equal(dom.document.activeElement, courriel);
  await p.envoyer({ courriel: 'sans arobase', motDePasse: 'trop court' });
  assert.match(p.texte(), /Il faut une adresse complète.*Ce mot de passe est trop court : il faut 15 caractères au moins\./);
  assert.deepEqual([courriel.getAttribute('aria-invalid'), secret.getAttribute('aria-invalid')], ['true', 'true']);
  assert.equal(secret.value, 'trop court', 'il n’est pas parti : on peut le corriger');
  courriel.dispatchEvent(new dom.Evenement('input'));
  assert.equal(courriel.getAttribute('aria-invalid'), null, 'la faute s’efface dès qu’on y revient');
  await p.envoyer({ motDePasse: 'x'.repeat(201), courriel: LUNE.courriel });
  assert.match(p.texte(), /trop long/);
  assert.equal(serveur.vus.length, 0);
});

test('s’inscrire : pendant l’envoi, le bouton le dit et n’en fait pas partir un second ; puis la même réponse, compte déjà là ou non', async () => {
  const serveur = fauxServeur();
  const p = monter();
  const fins = [];
  for (let fois = 0; fois < 2; fois += 1) {
    await p.ouvrir('inscription');
    let lacher;
    serveur.detourner('POST /badge/signup', async (vrai) => {
      await new Promise((r) => {
        lacher = r;
      });
      return vrai();
    });
    p.champ('courriel').value = ` ${LUNE.courriel} `;
    p.champ('motDePasse').value = LUNE.motDePasse;
    const formulaire = p.boite.querySelector('form');
    formulaire.dispatchEvent(new dom.Evenement('submit'));
    formulaire.dispatchEvent(new dom.Evenement('submit'));
    await new Promise((r) => setImmediate(r));
    assert.equal(p.bouton('Envoi en cours…').getAttribute('aria-disabled'), 'true');
    lacher();
    await finir();
    verifier(p);
    assert.equal(serveur.routes().length, fois + 1, 'un seul envoi');
    assert.equal(p.titre, 'Demande reçue');
    assert.equal(enClair(dom.document.activeElement), 'Demande reçue');
    assert.deepEqual(p.liens(), ['#/connexion']);
    fins.push(p.texte());
  }
  assert.equal(fins[0], fins[1]);
  assert.equal(serveur.comptes.size, 1);
});

test('s’inscrire : chaque refus en mots simples, et le mot de passe effacé', async () => {
  const serveur = fauxServeur();
  const p = monter();
  for (const [statut, dit] of [[400, /Votre demande n’est pas passée\. Aucun compte/], [403, /a été refusée/], [408, /trop de temps/],
    [429, /Trop de demandes\. Aucun compte n’a été créé\. Attendez une heure/], [503, /momentanément indisponible/]]) {
    await p.ouvrir('inscription');
    serveur.detourner('POST /badge/signup', refuser(statut));
    await p.envoyer(LUNE);
    assert.match(p.refus(), dit, statut);
    assert.equal(dom.document.activeElement, p.boite.querySelector('.erreurs'));
    assert.deepEqual([p.champ('courriel').value, p.champ('motDePasse').value], [LUNE.courriel, '']);
  }
  for (const [reponse, titre, lien] of [[refuser(404), 'Les inscriptions sont fermées', '#/catalogue'], [refuser(500), 'La réponse s’est perdue', '#/connexion'],
    [couper, 'La réponse s’est perdue', '#/connexion']]) {
    await p.ouvrir('inscription');
    serveur.detourner('POST /badge/signup', reponse);
    await p.envoyer(LUNE);
    assert.deepEqual([p.h1(), p.liens()], [[titre], [lien]]);
  }
});

test('le mot de passe se montre et se cache ; parti, il s’efface et se cache de nouveau', async () => {
  fauxServeur();
  const p = monter();
  await p.ouvrir('connexion');
  const secret = p.champ('motDePasse');
  const voir = [...p.boite.querySelectorAll('input')].find((e) => e.getAttribute('type') === 'checkbox');
  voir.checked = true;
  voir.dispatchEvent(new dom.Evenement('change'));
  assert.equal(secret.getAttribute('type'), 'text');
  assert.equal(secret.getAttribute('spellcheck'), 'false', 'aucun correcteur en ligne ne le lit');
  await p.envoyer(LUNE);
  assert.deepEqual([secret.getAttribute('type'), secret.value, voir.checked], ['password', '', false]);
});

test('se connecter : un seul refus, qui ne dit pas lequel est faux ; puis son profil', async () => {
  const serveur = fauxServeur();
  const p = monter();
  await p.source.inscrire(LUNE);
  await p.ouvrir('connexion');
  assert.equal(p.champ('motDePasse').getAttribute('autocomplete'), 'current-password');
  const dits = [];
  for (const faux of [{ ...LUNE, motDePasse: 'une autre phrase d’essai' }, { ...LUNE, courriel: 'autre@exemple.test' }, { ...LUNE, motDePasse: 'court' }]) {
    await p.envoyer(faux);
    dits.push(p.refus());
  }
  assert.deepEqual([...new Set(dits)], ['Adresse ou mot de passe refusés. Vérifiez les deux, puis réessayez.']);
  for (const [statut, dit] of [[429, /Vous n’êtes pas connecté\. Attendez une minute/], [503, /indisponible/], [403, /refusée/], [408, /trop de temps/]]) {
    serveur.detourner('POST /badge/login', refuser(statut));
    await p.envoyer(LUNE);
    assert.match(p.refus(), dit, statut);
  }
  serveur.detourner('POST /badge/login', couper);
  await p.envoyer(LUNE);
  assert.match(p.refus(), /La réponse s’est perdue\. Vous êtes peut-être connecté/);
  assert.ok(p.bouton('Ouvrir mon compte'));
  assert.deepEqual(p.faits, []);
  await p.envoyer(LUNE);
  assert.deepEqual(p.faits, ['#/profil']);
  assert.ok(!p.liens().some((l) => /oubli/i.test(l)) && !/oublié/.test(p.texte()), 'décision non prise : rien ne s’affiche');
});

test('qui vient d’un texte en cours y retourne après la connexion, même en passant par l’inscription', async () => {
  fauxServeur();
  const p = monter({ depart: { nom: 'ecrire', id: ROMA } });
  await p.source.inscrire(LUNE);
  p.brouillons.garder(ROMA, { ...saisieVide(), texte: 'Un début' }, saisieVide());
  await p.ouvrir('connexion');
  assert.match(p.texte(), /Votre texte vous attend/);
  p.depart = { nom: 'connexion' };
  await p.ouvrir('inscription');
  p.depart = { nom: 'inscription' };
  await p.ouvrir('connexion');
  await p.envoyer(LUNE);
  assert.deepEqual(p.faits, [`#/ecrire/${ROMA}`]);
  // Parti ailleurs entre-temps : on n'y est pas ramené de force.
  p.depart = { nom: 'ecrire', id: ROMA };
  await p.ouvrir('connexion');
  p.depart = { nom: 'liste' };
  await p.ouvrir('connexion');
  assert.doesNotMatch(p.texte(), /vous attend/);
  await p.envoyer(LUNE);
  assert.equal(p.faits.at(-1), '#/profil');
});

test('une réponse qui arrive quand on est déjà parti ne change ni la page, ni son titre', async () => {
  const serveur = fauxServeur();
  const p = monter();
  await p.source.inscrire(LUNE);
  await p.ouvrir('connexion');
  let lacher;
  serveur.detourner('POST /badge/login', async (vrai) => {
    await new Promise((r) => {
      lacher = r;
    });
    return vrai();
  });
  p.champ('courriel').value = LUNE.courriel;
  p.champ('motDePasse').value = LUNE.motDePasse;
  p.boite.querySelector('form').dispatchEvent(new dom.Evenement('submit'));
  await new Promise((r) => setImmediate(r));
  p.boite.replaceChildren();
  p.titre = 'ailleurs';
  lacher();
  await finir();
  assert.deepEqual([p.faits, p.titre], [[], 'ailleurs']);
});

test('le profil : sans session, la connexion ; sans pseudo, la question ; puis ses critiques', async () => {
  const serveur = fauxServeur();
  const visiteur = monter();
  await visiteur.ouvrir('profil');
  assert.deepEqual(visiteur.h1(), ['Avez-vous déjà un compte ?']);

  const p = await connecte(serveur);
  await p.ouvrir('profil');
  assert.deepEqual(p.h1(), ['Sous quel nom écrivez-vous ?']);
  assert.match(p.texte(), /Vous n’avez rien écrit pour le moment/);
  await soumettre(p);
  assert.match(p.texte(), /Écrivez votre pseudo\./);
  await p.envoyer({ monPseudo: 'ab' });
  assert.match(p.texte(), /de 3 à 30 caractères\./);
  assert.ok(!serveur.routes().includes('POST /profils'));
  serveur.tables.Profil.push({ id: '1', compte: 'x', pseudo: 'Soleil' });
  await p.envoyer({ monPseudo: 'Soleil' });
  assert.match(p.texte(), /Ce pseudo n’a pas pu être enregistré/);
  assert.doesNotMatch(p.texte(), /déjà pris/);
  serveur.detourner('POST /profils', refuser(429));
  await p.envoyer({ monPseudo: 'Lune' });
  assert.match(p.refus(), /Trop de demandes\. Votre pseudo n’est pas enregistré/);
  await p.envoyer({ monPseudo: 'Lune' });
  assert.deepEqual(p.h1(), ['Qu’avez-vous écrit ?']);
  assert.match(p.texte(), /C’est noté : votre pseudo est « Lune »\./);
  await p.ouvrir('profil');
  assert.match(p.texte(), /Votre pseudo est « Lune »/, 'redit à la visite suivante');
  assert.ok(p.liens().includes('#/deconnexion'));

  await p.source.enregistrerCritique(ROMA, critique);
  await p.ouvrir('profil');
  assert.match(p.texte(), /Vos critiques \(1\)Roma2018, votre note : 7 sur 10, le 3 décembre 2026Une critique écrite.*\[gestes sur Roma\]/);
  assert.match(p.liens()[0], new RegExp(`^#/oeuvre/${ROMA}/critiques/[0-9a-f-]{36}$`));
  assert.doesNotMatch(p.texte(), /supprimer mon compte|modération/i, 'décisions non prises');
});

test('le profil : plus de 200 critiques, et la page dit qu’elle n’en montre qu’une partie', async () => {
  const serveur = fauxServeur();
  const p = await connecte(serveur);
  const { compte } = [...serveur.sessions.values()][0];
  for (let i = 0; i < 205; i += 1) {
    serveur.poser({ auteur: compte });
  }
  await p.ouvrir('profil');
  assert.match(p.texte(), /cette page n’en montre que 200/);
});

test('le profil : une session finie demande de se reconnecter ; une panne se dit, et se réessaie', async () => {
  const serveur = fauxServeur();
  const p = await connecte(serveur);
  await p.ouvrir('profil');
  serveur.sessions.clear();
  await p.envoyer({ monPseudo: 'Lune' });
  assert.deepEqual(p.h1(), ['Avez-vous déjà un compte ?']);
  assert.match(p.texte(), /Votre session est finie : reconnectez-vous\./);

  // La session se ferme entre deux lectures.
  const deux = await connecte(serveur);
  serveur.detourner('GET /moi/critiques', (vrai) => vrai(), refuser(401));
  await deux.ouvrir('profil');
  assert.deepEqual(deux.h1(), ['Avez-vous déjà un compte ?']);

  for (const [reponse, titre] of [[refuser(503), 'Le site est momentanément indisponible'], [refuser(429), 'Trop de demandes'], [couper, 'Le site ne répond pas'],
    [refuser(500), 'Le site a eu un problème'], [refuser(501), 'Le site a eu un problème']]) {
    serveur.detourner('GET /badge', reponse);
    const erreur = await deux.comptes.profil().then(() => assert.fail(), (e) => e);
    const vue = deux.comptes.panne(erreur);
    deux.boite.replaceChildren(vue.noeud);
    verifier(deux);
    assert.deepEqual([vue.titre, deux.h1()], [titre, [titre]]);
    deux.nom = 'deconnexion';
    deux.bouton('Réessayer').dispatchEvent(new dom.Evenement('click'));
    await finir();
    assert.notEqual(deux.titre, titre, 'la page se refait');
    deux.titre = '';
  }
});

test('se déconnecter : la question, l’échec qui se dit, puis plus rien de la personne dans la page', async () => {
  const serveur = fauxServeur();
  const p = await connecte(serveur);
  await p.ouvrir('deconnexion');
  assert.deepEqual(p.h1(), ['Voulez-vous vous déconnecter ?']);
  assert.doesNotMatch(p.texte(), /sera perdu/);
  p.brouillons.garder(ROMA, { ...saisieVide(), texte: 'Un début' }, saisieVide());
  await p.ouvrir('deconnexion');
  assert.match(p.texte(), /il sera perdu/);
  serveur.detourner('POST /badge/logout', refuser(503));
  p.bouton('Me déconnecter').dispatchEvent(new dom.Evenement('click'));
  await finir();
  verifier(p);
  assert.deepEqual(p.h1(), ['Vous êtes peut-être encore connecté']);
  assert.ok(p.brouillons.enCours(), 'rien n’est effacé tant que la session est ouverte');
  p.bouton('Réessayer').dispatchEvent(new dom.Evenement('click'));
  await finir();
  verifier(p);
  assert.deepEqual(p.h1(), ['Vous êtes déconnecté']);
  assert.equal(serveur.sessions.size, 0);
  assert.deepEqual([p.brouillons.enCours(), p.faits], [false, ['oubli']]);
});

test('chaque code du contrat a une phrase, sans jargon ni numéro', () => {
  for (const code of ['refusee', 'connexion', 'acces', 'introuvable', 'methode', 'lente', 'grosse', 'hote', 'trop', 'interne', 'non-servie', 'indisponible', 'attente', 'panne',
    'incomplet', 'constructor', undefined]) {
    const { titre, suite } = direLeRefus(code, { rien: 'Rien n’a changé.' });
    assert.match(titre, /^[A-ZÀ-Ý].*\.$/);
    assert.match(suite, /^Rien n’a changé\. .+\.$/);
    assert.doesNotMatch(titre + suite, /[0-9]|erreur|jeton|session|requête/i, code);
  }
});
