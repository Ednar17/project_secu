// Essais de la source « langage » (site/source.js) et de son guichet (site/reseau.js) contre un faux serveur (faux-langage.js) :
// il tient les comptes, les sessions et les tables en mémoire, et refuse ce que l'hôte refuse. Autour de lui, un faux navigateur :
// il garde le cookie que la page ne voit pas, et le joint selon `credentials`. Rien n'est joué contre le vrai langage.
import { afterEach, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { randomBytes, randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { CATALOGUE } from '../site/catalogue.js';
import { uuidDeQ } from '../site/references.js';
import { SOURCE_DES_CRITIQUES } from '../site/reglages.js';
import { ErreurDuLangage, LIGNES_DU_LANGAGE, OCTETS_MAX_DU_LANGAGE, ROUTES_DU_LANGAGE, demander, ouvrirLeLangage } from '../site/reseau.js';
import { PAGES_MAX, creerSource } from '../site/source.js';
import { TEXTE, fauxServeur, json } from './faux-langage.js';

const RACINE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CONTRAT = readFileSync(path.join(RACINE, 'CONTRAT.md'), 'utf8');
const [ROMA, PARASITE, DARK] = ['roma', 'parasite', 'dark'].map((id) => CATALOGUE.find((o) => o.id === id).wikidata);
const saisie = (plus = {}) => ({ note: 7, criteres: { scenario: 8, interpretation: null, imageSon: 5, rythme: null }, texte: TEXTE, divulgache: false, ...plus });
const LUNE = { courriel: 'lune@exemple.test', motDePasse: 'phrase d’essai numéro un' };
const SOLEIL = { courriel: 'soleil@exemple.test', motDePasse: 'phrase d’essai numéro deux' };

const vraiFetch = globalThis.fetch;
const vraieErreur = console.error;
let dites;
beforeEach(() => {
  dites = [];
  console.error = (...args) => dites.push(args.join(' '));
});
afterEach(() => {
  globalThis.fetch = vraiFetch;
  console.error = vraieErreur;
});

async function connecter(serveur, qui = LUNE) {
  const source = creerSource({ mode: 'langage' });
  assert.deepEqual(await source.inscrire(qui), { ok: true });
  assert.deepEqual(await source.seConnecter(qui), { ok: true });
  return source;
}
const code = (promesse) => promesse.then(() => 'rien', (e) => (e instanceof ErreurDuLangage ? e.code : e));
const perdre = (vrai) => {
  vrai();
  throw new TypeError('coupé');
};
const enPanne = () => {
  throw new TypeError('coupé');
};
const refuser = (statut) => () => json(statut, { erreur: '<b>secret du serveur</b>' });

// ---------------------------------------------------------------------------------------------------------------
// L'interrupteur et le contrat

test('l’interrupteur est éteint, et la page le suit', () => {
  assert.equal(SOURCE_DES_CRITIQUES, 'demonstration');
  assert.match(readFileSync(path.join(RACINE, 'site', 'app.js'), 'utf8'), /creerSource\(\{ mode: SOURCE_DES_CRITIQUES \}\)/);
  const demonstration = creerSource({ mode: SOURCE_DES_CRITIQUES });
  assert.equal(demonstration.estUneDemonstration, true);
  const langage = creerSource({ mode: 'langage' });
  assert.equal(langage.estUneDemonstration, false);
  for (const nom of Object.keys(demonstration)) {
    assert.equal(typeof langage[nom], typeof demonstration[nom], `la source « langage » a ${nom}`);
  }
});

test('les routes, les corps, les plafonds et les lignes de la page sont ceux de CONTRAT.md', () => {
  const sections = CONTRAT.split(/^(?=#{2,3} )/m);
  const cles = (s) => Object.fromEntries([...s.matchAll(/^\| `(\w+)` \| `([^`]+)` \|/gm)].map(([, cle, type]) => [cle, type]));
  const duCompte = sections.find((s) => s.startsWith('## Les routes du compte'));
  const routes = {};
  const lignes = {};
  for (const s of sections) {
    const [, nom, etat] = /^### `(\w+ \S+)` \((existe|hôte)\)/.exec(s) ?? [];
    const [, ligne] = /^### Ligne `(\w+)`/.exec(s) ?? [];
    if (nom !== undefined) {
      routes[nom] = { corps: etat === 'hôte' ? (/le corps ci-dessus/.test(s) ? cles(duCompte) : {}) : /^(?:POST|PATCH) /.test(nom)
        ? Object.fromEntries(Object.entries(cles(s)).filter(([cle]) => !nom.endsWith(`/:${cle}`))) : {},
        plafond: Number(/Plafond du corps\*\* : ([\d ]+)/.exec(s)?.[1].replaceAll(' ', '') ?? (/le corps ci-dessus/.test(s) ? 3775 : 0)) };
    } else if (ligne !== undefined) {
      lignes[ligne] = cles(s);
    }
  }
  assert.deepEqual(Object.fromEntries(Object.entries(ROUTES_DU_LANGAGE).map(([nom, r]) => [nom, { corps: r.corps ?? {}, plafond: r.plafond ?? 0 }])), routes);
  assert.deepEqual(LIGNES_DU_LANGAGE, lignes);
  assert.match(duCompte, /3 775 octets/);
  // Le jeton accompagne toute écriture faite sous une session, et elle seule.
  assert.deepEqual(Object.keys(ROUTES_DU_LANGAGE).filter((nom) => ROUTES_DU_LANGAGE[nom].jeton).sort(),
    ['DELETE /critiques/:id', 'PATCH /critiques/:id', 'POST /badge/logout', 'POST /critiques', 'POST /profils']);
});

// ---------------------------------------------------------------------------------------------------------------
// Les deux familles d'adresses

test('le catalogue ne reçoit ni cookie, ni jeton, ni rien d’un compte, même sous une session ouverte', async () => {
  const serveur = fauxServeur();
  const source = await connecter(serveur);
  await source.enregistrerCritique(ROMA, saisie());
  serveur.vus.length = 0;
  for (const [chemin, parametres] of [['etat', {}], ['accueil', {}], ['oeuvres', { type: 'film', recherche: 'lune' }], ['oeuvres/Q5', {}]]) {
    await assert.rejects(demander(chemin, parametres), { code: 'introuvable' });
  }
  assert.equal(serveur.vus.length, 4);
  for (const { adresse, temoin, options, entetes } of serveur.vus) {
    assert.match(adresse, /^api\//);
    assert.equal(options.credentials, 'omit');
    assert.equal(temoin, null, 'le navigateur n’a rien joint');
    assert.deepEqual([...entetes.keys()], ['accept']);
    assert.equal(options.body, undefined);
  }
  for (const nom of ['email', 'password', 'jeton', 'compte', 'apres']) {
    await assert.rejects(demander('oeuvres', { [nom]: 'x' }), RangeError, nom);
  }
  assert.equal(serveur.vus.length, 4, 'rien n’est parti');
});

test('le langage n’est jamais appelé sous api/, et chaque demande a la forme du contrat', async () => {
  const serveur = fauxServeur();
  const source = await connecter(serveur);
  const { critique } = await source.enregistrerCritique(ROMA, saisie());
  assert.equal((await source.enregistrerCritique(ROMA, saisie({ note: 8 }))).ok, true);
  await source.choisirPseudo('Lune');
  await source.critiquesDe(ROMA);
  await source.listerCritiques();
  await source.compteCourant();
  await source.supprimerCritique(critique.id);
  await source.seDeconnecter();
  for (const { route, adresse, options, entetes } of serveur.vus) {
    assert.match(adresse, /^\/(?:badge|critiques|profils|oeuvres|moi|comptes)(?:[/?]|$)/);
    assert.deepEqual([options.credentials, options.mode, options.redirect, options.cache], ['same-origin', 'same-origin', 'error', 'no-store'], route);
    assert.equal(options.referrerPolicy, 'same-origin', 'avec no-referrer, le navigateur enverrait « Origin: null »');
    assert.ok(options.signal instanceof AbortSignal);
    assert.equal(options.body === undefined, !['POST /badge/signup', 'POST /badge/login', 'POST /critiques', 'PATCH /critiques/:id', 'POST /profils'].includes(route), route);
    assert.equal(entetes.has('Badge-Jeton'), ['POST /badge/logout', 'POST /critiques', 'POST /profils', 'PATCH /critiques/:id', 'DELETE /critiques/:id'].includes(route), route);
    assert.doesNotMatch(adresse, /exemple\.test|phrase/, 'rien d’un compte dans une adresse');
  }
});

test('une demande hors du contrat ne part pas', async () => {
  const serveur = fauxServeur();
  const { appeler } = ouvrirLeLangage();
  const id = randomUUID();
  for (const [route, options] of [['GET /api/etat'], ['GET /secret'], ['constructor'], ['DELETE /critiques/:id'], ['DELETE /critiques/:id', { id: '../badge' }],
    ['DELETE /critiques/:id', { id: id.toUpperCase() }], ['DELETE /critiques/:id', { id: `${id}\n` }], ['GET /critiques', { id }], ['GET /critiques', { apres: 'x&y=1' }],
    ['GET /critiques', { corps: {} }], ['POST /profils'], ['POST /profils', { corps: { pseudo: 'ab' } }], ['POST /profils', { corps: { pseudo: 'Lune', compte: id } }],
    ['POST /badge/login', { corps: { email: 'a@b', password: 'court' } }], ['POST /badge/login', { corps: { email: 'a@b@c', password: 'x'.repeat(15) } }],
    ['POST /badge/login', { corps: { email: 'é@exemple.test', password: 'x'.repeat(15) } }]]) {
    await assert.rejects(appeler(route, options), (e) => e instanceof RangeError && !/court|exemple/.test(e.message), `${route} ${JSON.stringify(options)}`);
  }
  assert.equal(serveur.vus.length, 0);
});

// ---------------------------------------------------------------------------------------------------------------
// Le parcours

test('s’inscrire, se connecter, écrire, relire, modifier, supprimer, se déconnecter', async () => {
  const serveur = fauxServeur();
  const source = creerSource({ mode: 'langage', horloge: () => new Date('2026-12-27T10:00:00Z') });
  assert.deepEqual(await source.compteCourant(), { id: null, nom: null, connecte: false });
  assert.equal((await source.enregistrerCritique(ROMA, saisie())).code, 'connexion');
  await source.inscrire(LUNE);
  assert.equal((await source.compteCourant()).connecte, false, 's’inscrire n’ouvre pas de session');
  await source.seConnecter(LUNE);
  assert.deepEqual(await source.compteCourant(), { id: null, nom: null, connecte: true }, 'sans pseudo ni critique, on ne sait pas quel compte');

  const r = await source.enregistrerCritique(ROMA, saisie({ pour: 'Une image superbe' }));
  assert.deepEqual([r.ok, r.creee, r.critique.oeuvre, r.critique.date], [true, true, ROMA, '2026-12-27T10:00:00.000Z']);
  const mienne = await source.maCritique(ROMA);
  assert.deepEqual({ ...mienne, id: 0, auteur: 0, date: 0 }, { id: 0, oeuvre: ROMA, auteur: 0, exemple: false, date: 0, modifieeLe: null, saison: null, note: 7,
    criteres: { scenario: 8, interpretation: null, imageSon: 5, rythme: null }, pour: 'Une image superbe', contre: null, texte: TEXTE, divulgache: false });
  assert.equal(mienne.date, new Date(1000 * 1_798_000_000).toISOString(), 'la date de la base');
  assert.deepEqual(await source.compteCourant(), { id: mienne.auteur, nom: null, connecte: true }, 'sans pseudo, sa critique le dit');
  assert.deepEqual(await source.choisirPseudo('  Lune '), { ok: true, pseudo: 'Lune' });
  assert.deepEqual(await source.compteCourant(), { id: mienne.auteur, nom: 'Lune', connecte: true });
  assert.deepEqual(await source.profilDe(mienne.auteur), { compte: mienne.auteur, pseudo: 'Lune' });
  assert.equal(await source.profilDe(randomUUID()), null);

  // Rien n'a changé : rien ne part.
  serveur.vus.length = 0;
  assert.equal((await source.enregistrerCritique(ROMA, saisie({ pour: 'Une image superbe' }))).creee, false);
  assert.ok(serveur.routes().every((route) => route.startsWith('GET ')));
  const change = await source.enregistrerCritique(ROMA, saisie({ note: 9 }));
  assert.deepEqual([change.ok, change.creee, change.critique.note, change.critique.modifieeLe], [true, false, 9, '2026-12-27T10:00:00.000Z']);
  assert.deepEqual(serveur.tables.Critique.map((c) => c.note), [9]);
  assert.deepEqual(serveur.routes().filter((route) => !route.startsWith('GET ')), ['PATCH /critiques/:id'], 'une seule écriture');
  const relue = await source.maCritique(ROMA);
  assert.deepEqual([relue.id, relue.date, relue.modifieeLe], [mienne.id, mienne.date, new Date(1000 * serveur.tables.Critique[0].modifiee).toISOString()],
    'la même critique, sa date de création gardée, sa modification datée par la base');

  assert.deepEqual((await source.critiquesDe(ROMA)).critiques.map((c) => c.note), [9]);
  assert.deepEqual(await source.listerCritiques({ oeuvre: PARASITE }), []);
  assert.deepEqual(await source.supprimerCritique(change.critique.id), { ok: true });
  assert.equal((await source.supprimerCritique(change.critique.id)).code, 'critique-absente');
  assert.equal((await source.supprimerCritique('locale-1')).code, 'critique-absente');
  assert.deepEqual(await source.seDeconnecter(), { ok: true });
  assert.deepEqual(await source.seDeconnecter(), { ok: true }, 'déjà fait');
  assert.equal(serveur.sessions.size, 0);
  assert.deepEqual(dites, []);
});

test('les 43 œuvres reviennent comme au catalogue, moins ce que la table n’a pas', async () => {
  const serveur = fauxServeur();
  const source = creerSource({ mode: 'langage' });
  const lues = new Map((await source.listerOeuvres()).map((o) => [o.wikidata, o]));
  assert.equal(lues.size, 43);
  for (const o of CATALOGUE) {
    const role = o.type === 'serie' ? 'creation' : 'realisation';
    assert.deepEqual(lues.get(o.wikidata), { ...o, id: o.wikidata, transcription: '', episodes: null, role }, o.id);
  }
  assert.equal((await source.lireOeuvre(DARK)).saisons, 3);
  assert.equal(await source.lireOeuvre('Q1'), null);
  assert.deepEqual(serveur.routes(), ['GET /oeuvres', 'GET /oeuvres', 'GET /oeuvres'], 'une seule lecture du catalogue');
});

test('la page refuse elle-même une saisie fautive, sans déranger le serveur', async () => {
  const serveur = fauxServeur();
  const source = await connecter(serveur);
  await source.listerOeuvres();
  serveur.vus.length = 0;
  const champs = async (promesse) => (await promesse).erreurs.map((e) => e.champ);
  assert.deepEqual(await champs(source.enregistrerCritique(ROMA, saisie({ note: 11, texte: 'court' }))), ['note', 'texte']);
  assert.deepEqual(await champs(source.enregistrerCritique(DARK, saisie({ saison: 4 }))), ['saison']);
  assert.equal((await source.enregistrerCritique('Q1', saisie())).code, 'oeuvre-absente');
  assert.deepEqual(await champs(source.inscrire({ courriel: 'sans arobase', motDePasse: 'court' })), ['courriel', 'motDePasse']);
  assert.equal((await source.seConnecter({ courriel: LUNE.courriel, motDePasse: 'court' })).code, 'identifiants');
  for (const pseudo of ['ab', 'x'.repeat(31), 'a\nbcd', 'Lu\u202Ene', undefined]) {
    assert.deepEqual(await champs(source.choisirPseudo(pseudo)), ['pseudo']);
  }
  assert.equal(serveur.vus.length, 0);
});

// ---------------------------------------------------------------------------------------------------------------
// Les erreurs du contrat

test('chaque code du contrat a son nom, et le message du serveur ne se recopie nulle part', async () => {
  const serveur = fauxServeur();
  const source = creerSource({ mode: 'langage' });
  await source.listerOeuvres();
  const attendus = { 400: 'refusee', 401: 'connexion', 403: 'acces', 404: 'introuvable', 405: 'methode', 408: 'lente', 414: 'grosse', 421: 'hote', 429: 'trop',
    431: 'grosse', 500: 'interne', 501: 'non-servie', 503: 'indisponible', 302: 'panne', 201: 'panne', 418: 'panne' };
  const duContrat = [...CONTRAT.matchAll(/^\| ([\d, ]+) \| `/gm)].flatMap(([, codes]) => codes.split(', '));
  assert.deepEqual(duContrat.filter((c) => attendus[c] === undefined), []);
  for (const [statut, nom] of Object.entries(attendus)) {
    serveur.detourner('GET /critiques', refuser(Number(statut)));
    await assert.rejects(source.listerCritiques(), (e) => e.code === nom && !/secret/.test(`${e.message}${e.stack}`), statut);
  }
  // Un serveur qui n'est pas l'hôte (une page d'erreur en HTML) : son code ne dit rien du contrat.
  serveur.detourner('GET /critiques', () => new Response('<h1>Not found</h1>', { status: 404, headers: { 'Content-Type': 'text/html' } }));
  assert.equal(await code(source.listerCritiques()), 'panne');
});

test('se connecter et s’inscrire : chaque refus se dit, sans dire ce qui cloche', async () => {
  const serveur = fauxServeur();
  const source = await connecter(serveur);
  assert.equal((await source.seConnecter({ ...LUNE, motDePasse: SOLEIL.motDePasse })).code, 'identifiants');
  assert.equal((await source.seConnecter(SOLEIL)).code, 'identifiants');
  assert.deepEqual(await source.inscrire(LUNE), { ok: true }, 'une adresse déjà prise répond pareil');
  for (const [statut, nom] of [[429, 'trop'], [503, 'indisponible'], [403, 'acces']]) {
    serveur.detourner('POST /badge/login', refuser(statut));
    const r = await source.seConnecter(LUNE);
    assert.deepEqual([r.ok, r.code], [false, nom]);
    assert.doesNotMatch(JSON.stringify(r), /secret|phrase|exemple\.test/);
  }
  serveur.detourner('POST /badge/login', perdre);
  assert.equal((await source.seConnecter(LUNE)).code, 'incertain');
  serveur.detourner('POST /badge/logout', refuser(503));
  assert.equal((await source.seDeconnecter()).ok, false, 'la session est encore ouverte : la page doit le dire');
  assert.ok(serveur.sessions.size > 0);
  fauxServeur({ inscriptions: false });
  assert.equal((await creerSource({ mode: 'langage' }).inscrire(LUNE)).code, 'inscriptions-fermees');
});

test('le 403 unique de POST /critiques : doublon, œuvre absente ou refus se séparent par une relecture', async () => {
  const serveur = fauxServeur();
  const source = await connecter(serveur);
  // Un autre onglet a publié entre la relecture et l'envoi.
  serveur.detourner('POST /critiques', (vrai) => {
    vrai();
    return vrai();
  });
  const doublon = await source.enregistrerCritique(ROMA, saisie());
  assert.deepEqual([doublon.ok, doublon.code, doublon.critique.oeuvre], [false, 'doublon', ROMA]);
  assert.equal(serveur.tables.Critique.length, 1);
  // L'œuvre a quitté la base depuis que la page a lu le catalogue.
  serveur.tables.Oeuvre.splice(serveur.tables.Oeuvre.findIndex((o) => o.wikidata === PARASITE), 1);
  assert.equal((await source.enregistrerCritique(PARASITE, saisie())).code, 'oeuvre-absente');
  // Le jeton a changé dans un autre onglet : un refus, puis le suivant est redemandé.
  assert.equal((await source.choisirPseudo('Lune')).ok, true);
  [...serveur.sessions.values()][0].jeton = randomBytes(32).toString('base64url');
  assert.equal((await source.enregistrerCritique(DARK, saisie({ saison: 1 }))).code, 'acces');
  assert.equal((await source.enregistrerCritique(DARK, saisie({ saison: 1 }))).ok, true);
});

test('le 403 unique de POST /profils : un pseudo pris, ou un compte qui en a déjà un', async () => {
  const serveur = fauxServeur();
  const lune = await connecter(serveur, LUNE);
  await lune.choisirPseudo('Lune');
  const deja = await lune.choisirPseudo('Autre');
  assert.equal(deja.code, 'profil-existant', 'même sans critique : son profil le dit');
  const soleil = await connecter(serveur, SOLEIL);
  const pris = await soleil.choisirPseudo('Lune');
  assert.equal(pris.code, 'pseudo-refuse');
  assert.match(pris.erreurs[0].message, /n’a pas pu être enregistré/);
  assert.doesNotMatch(pris.erreurs[0].message, /pris|existe/, 'le message ne révèle pas le pseudo de quelqu’un d’autre');
  for (const sosie of ['lune', 'LUNE', 'L.u-n_e', 'Iüñé']) {
    assert.equal((await soleil.choisirPseudo(sosie)).code, 'pseudo-refuse', `${sosie} se lit comme Lune`);
  }
  assert.equal((await soleil.choisirPseudo('Луна')).code, 'pseudo-refuse', 'hors de l’alphabet');
  assert.equal((await soleil.choisirPseudo('Soleil')).ok, true);
});

test('une réponse perdue : la page relit avant de dire quoi que ce soit, et n’envoie jamais deux fois', async () => {
  const serveur = fauxServeur();
  const source = await connecter(serveur);
  const envois = () => serveur.routes().filter((r) => r === 'POST /critiques').length;
  serveur.detourner('POST /critiques', perdre);
  const r = await source.enregistrerCritique(ROMA, saisie());
  assert.deepEqual([r.ok, r.creee, envois(), serveur.tables.Critique.length], [true, true, 1, 1]);
  serveur.detourner('POST /critiques', enPanne);
  assert.deepEqual([(await source.enregistrerCritique(PARASITE, saisie())).code, envois()], ['panne', 2], 'relue : rien n’est arrivé');
  // La relecture échoue aussi : on ne sait pas. La première lecture de « ma critique » passe, pas la seconde.
  serveur.detourner('POST /critiques', refuser(500));
  serveur.detourner('GET /moi/critiques', (vrai) => vrai(), enPanne);
  assert.equal((await source.enregistrerCritique(PARASITE, saisie())).code, 'incertain');
  // Une suppression dont la réponse s'est perdue.
  serveur.detourner('DELETE /critiques/:id', perdre);
  assert.deepEqual(await source.supprimerCritique(r.critique.id), { ok: true });
});

test('modifier : un refus ne touche à rien, et une réponse perdue se relit', async () => {
  const serveur = fauxServeur();
  const source = await connecter(serveur);
  await source.enregistrerCritique(ROMA, saisie());
  const [ligne] = serveur.tables.Critique;
  for (const [statut, nom] of [[429, 'trop'], [503, 'indisponible'], [403, 'acces'], [401, 'connexion'], [501, 'non-servie']]) {
    serveur.detourner('PATCH /critiques/:id', refuser(statut));
    assert.equal((await source.enregistrerCritique(ROMA, saisie({ note: 2 }))).code, nom);
    assert.deepEqual(serveur.tables.Critique, [ligne], 'rien n’est perdu');
  }
  // La réponse s'est perdue, la modification est faite : la relecture le dit.
  serveur.detourner('PATCH /critiques/:id', perdre);
  const perdue = await source.enregistrerCritique(ROMA, saisie({ note: 2 }));
  assert.deepEqual([perdue.ok, perdue.creee, perdue.critique.note, perdue.critique.id], [true, false, 2, ligne.id]);
  // Rien n'est arrivé : la relecture le dit aussi ; si elle échoue à son tour, on ne sait pas.
  serveur.detourner('PATCH /critiques/:id', enPanne);
  assert.equal((await source.enregistrerCritique(ROMA, saisie({ note: 3 }))).code, 'panne');
  serveur.detourner('PATCH /critiques/:id', refuser(500));
  serveur.detourner('GET /moi/critiques', (vrai) => vrai(), enPanne);
  assert.equal((await source.enregistrerCritique(ROMA, saisie({ note: 3 }))).code, 'incertain');
  assert.equal(serveur.tables.Critique[0].note, 2);
  // Supprimée dans un autre onglet entre la relecture et l'envoi : elle se crée.
  serveur.detourner('PATCH /critiques/:id', (vrai) => {
    serveur.tables.Critique.length = 0;
    return vrai();
  });
  const recreee = await source.enregistrerCritique(ROMA, saisie({ note: 4 }));
  assert.deepEqual([recreee.ok, recreee.creee, serveur.tables.Critique.map((c) => c.note)], [true, true, [4]]);
});

// ---------------------------------------------------------------------------------------------------------------
// Les réponses hostiles

test('du HTML dans un champ reste du texte, tel quel', async () => {
  const serveur = fauxServeur();
  const html = '<img src=x onerror=alert(1)><script>alert(2)</script>';
  serveur.poser({ texte: `${html} ${TEXTE}`, pour: html });
  const [c] = await creerSource({ mode: 'langage' }).listerCritiques({ oeuvre: ROMA });
  assert.deepEqual([c.texte, c.pour], [`${html} ${TEXTE}`, html]);
  assert.equal(typeof c.texte, 'string');
  // Et aucune de ces deux couches ne touche au document ni au stockage : c'est el() qui pose le texte.
  for (const nom of ['source.js', 'reseau.js', 'references.js']) {
    const contenu = readFileSync(path.join(RACINE, 'site', nom), 'utf8').replace(/\/\*[\s\S]*?\*\/|\/\/.*/g, '');
    assert.doesNotMatch(contenu, /\bdocument\b|\bwindow\b|Storage\b|console\.(?!error\(`\$\{n\} )/, nom);
  }
});

test('une ligne fautive s’écarte seule, et la console n’en dit que le nombre', async () => {
  const serveur = fauxServeur();
  const bonne = serveur.poser();
  const sans = serveur.poser();
  delete sans.texte;
  const fautes = [{ id: 'x' }, { id: bonne.id.toUpperCase() }, { auteur: null }, { note: 11 }, { note: '7' }, { note: 7.5 }, { saison: 3 }, { scenario: -1 },
    { texte: 'court' }, { texte: { toString: 'x' } }, { texte: `${TEXTE}\u202E` }, { texte: `${TEXTE}${'\u0301'.repeat(40)}` }, { pour: 'bof' }, { divulgache: 1 },
    { posee: -1 }, { posee: 1e300 }, { modifiee: '0' }];
  fautes.forEach((faute) => serveur.poser(faute));
  // Le filtre du serveur a fui : une critique d'une autre œuvre.
  serveur.detourner('GET /oeuvres/:id/critiques', () => json(200, { suite: null,
    lignes: [...serveur.tables.Critique, { ...bonne, id: randomUUID(), oeuvre: uuidDeQ(PARASITE) }] }));
  const { critiques } = await creerSource({ mode: 'langage' }).critiquesDe(ROMA);
  assert.deepEqual(critiques.map((c) => c.id), [bonne.id]);
  assert.deepEqual(dites, [`${fautes.length + 2} lignes reçues écartées : hors des règles.`]);
});

test('un champ de plus n’entre pas dans la page, et ne change aucun prototype', async () => {
  const serveur = fauxServeur();
  const ligne = JSON.stringify(serveur.poser());
  serveur.detourner('GET /critiques', () => new Response(`{"suite":null,"lignes":[${ligne.slice(0, -1)},"__proto__":{"pirate":1},"exemple":true,"pirate":1}]}`,
    { headers: { 'Content-Type': 'application/json' } }));
  const [c] = await creerSource({ mode: 'langage' }).listerCritiques();
  assert.deepEqual([c.exemple, c.pirate, Object.getPrototypeOf(c) === Object.prototype], [false, undefined, true]);
});

test('une page mal formée, démesurée ou qui tourne en rond est une panne', async () => {
  const serveur = fauxServeur();
  const source = creerSource({ mode: 'langage' });
  await source.listerOeuvres();
  const ligne = serveur.poser();
  const [petit, grand] = [uuidDeQ('Q1'), uuidDeQ('Q9')];
  const brut = (texte, type = 'application/json') => () => new Response(texte, { headers: { 'Content-Type': type } });
  for (const reponse of [brut('<!doctype html>', 'text/html'), brut('{"lignes":['), brut(''), brut('null'), brut('[]'), brut('{"lignes":[]}'), brut('{"suite":null}'),
    brut('{"lignes":{},"suite":null}'), brut('{"lignes":[null],"suite":null}'), brut('{"lignes":[],"suite":"x"}'), brut('{"lignes":[],"suite":1}'),
    brut(`{"lignes":${'['.repeat(100_000)}`), brut(new Uint8Array([0x22, 0xFF, 0x22])), () => json(200, { lignes: Array(21).fill(ligne), suite: null }), enPanne]) {
    serveur.detourner('GET /critiques', reponse);
    assert.equal(await code(source.listerCritiques()), 'panne');
  }
  // Une réponse sans fin : la lecture s'arrête au plafond, elle n'attend pas la suite.
  let envoyes = 0;
  serveur.detourner('GET /critiques', () => new Response(new ReadableStream({ pull(c) {
    envoyes += 65_536;
    c.enqueue(new Uint8Array(65_536).fill(0x20));
  } }), { headers: { 'Content-Type': 'application/json' } }));
  assert.equal(await code(source.listerCritiques()), 'panne');
  assert.ok(envoyes <= OCTETS_MAX_DU_LANGAGE + 4 * 65_536, `${envoyes} octets`);
  // Un curseur qui n'avance pas.
  serveur.detourner('GET /critiques', () => json(200, { lignes: [], suite: grand }), () => json(200, { lignes: [], suite: petit }));
  assert.equal(await code(source.listerCritiques()), 'panne');
});

test('une liste sans fin s’arrête, et se dit incomplète', async () => {
  const serveur = fauxServeur();
  const source = creerSource({ mode: 'langage' });
  await source.listerOeuvres();
  serveur.vus.length = 0;
  for (let i = 0; i < 20 * PAGES_MAX + 1; i += 1) {
    serveur.poser();
  }
  const { critiques, complete } = await source.critiquesDe(ROMA);
  assert.deepEqual([critiques.length, complete, serveur.vus.length], [200, false, PAGES_MAX]);
  assert.equal(await code(source.listerCritiques()), 'incomplet');
});

test('« mes critiques » de deux auteurs ne se croient pas ; un jeton ou une référence mal formés non plus', async () => {
  const serveur = fauxServeur();
  const source = await connecter(serveur);
  serveur.detourner('GET /moi/critiques', () => json(200, { lignes: [serveur.poser(), serveur.poser()], suite: null }));
  assert.equal(await code(source.maCritique(ROMA)), 'panne');
  for (const faux of [null, 'court', `${'a'.repeat(42)}\n`, 'é'.repeat(43), { jeton: 'x' }]) {
    serveur.detourner('GET /badge', () => json(200, faux));
    assert.equal(await code(source.compteCourant()), 'panne');
  }
  serveur.detourner('POST /profils', () => json(200, '<b>'));
  assert.equal((await source.choisirPseudo('Lune')).code, 'incertain');
  serveur.tables.Profil.push({ id: randomUUID(), compte: uuidDeQ('Q7'), pseudo: 'Lu\u202Ene' });
  assert.equal(await source.profilDe(uuidDeQ('Q7')), null, 'un pseudo hors des règles ne signe rien');
});

test('ni le mot de passe, ni l’adresse, ni le jeton ne sortent du guichet', async () => {
  const serveur = fauxServeur();
  const langage = ouvrirLeLangage();
  const source = creerSource({ mode: 'langage', langage });
  const rendus = [await source.inscrire(LUNE), await source.seConnecter(LUNE), await langage.appeler('GET /badge'), await source.compteCourant(), Object.keys(langage)];
  serveur.detourner('POST /badge/login', enPanne);
  rendus.push(await source.seConnecter(LUNE), dites);
  const [{ jeton }] = serveur.sessions.values();
  for (const secret of [LUNE.motDePasse, LUNE.courriel, jeton]) {
    assert.ok(!JSON.stringify(rendus).includes(secret));
  }
});
