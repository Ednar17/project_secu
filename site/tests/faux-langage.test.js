// Le faux serveur des essais refuse ce que CONTRAT.md dit que l'hôte refuse. Sans cela, une faute de la page passerait ici, et se verrait
// seulement contre le vrai serveur (essais-reels/). Ce que le contrat ne dit pas n'est pas essayé : l'ordre de deux refus, par exemple.
import { afterEach, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';

import { CATALOGUE } from '../site/catalogue.js';
import { uuidDeQ } from '../site/references.js';
import { LIGNES_DU_LANGAGE } from '../site/reseau.js';
import { TEXTE, fauxServeur } from './faux-langage.js';

const ROMA = uuidDeQ(CATALOGUE.find((o) => o.id === 'roma').wikidata);
const LUNE = { email: 'lune@exemple.test', password: 'phrase d’essai numéro un' };
const critique = (plus = {}) => ({ oeuvre: ROMA, saison: 0, note: 7, scenario: 8, interpretation: 0, image_son: 5, rythme: 0, pour: '', contre: '',
  texte: TEXTE, divulgache: false, ...plus });
const sans = (objet, cle) => Object.fromEntries(Object.entries(objet).filter(([c]) => c !== cle));

const vraiFetch = globalThis.fetch;
let serveur;
let jeton;
/** [statut, réponse] ; `corps` : un texte part tel quel. */
async function envoyer(methode, cible, corps) {
  const r = await globalThis.fetch(cible, { method: methode, body: corps === undefined || typeof corps === 'string' ? corps : JSON.stringify(corps),
    headers: { ...(corps === undefined ? {} : { 'Content-Type': 'application/json' }), ...(jeton === null ? {} : { 'Badge-Jeton': jeton }) } });
  return [r.status, await r.json()];
}
const statut = async (...demande) => (await envoyer(...demande))[0];
beforeEach(async () => {
  serveur = fauxServeur();
  jeton = null;
  assert.deepEqual(await envoyer('POST', '/badge/signup', LUNE), [200, true]);
  [, jeton] = await envoyer('POST', '/badge/login', LUNE);
});
afterEach(() => {
  globalThis.fetch = vraiFetch;
});

test('une adresse se met en minuscules, à l’inscription comme à la connexion', async () => {
  assert.equal(await statut('POST', '/badge/login', { ...LUNE, email: 'Lune@Exemple.TEST' }), 200);
  await envoyer('POST', '/badge/signup', { email: 'SOLEIL@exemple.test', password: 'phrase d’essai numéro deux' });
  assert.equal(await statut('POST', '/badge/login', { email: 'soleil@exemple.test', password: 'phrase d’essai numéro deux' }), 200);
  assert.deepEqual([...serveur.comptes.keys()], ['lune@exemple.test', 'soleil@exemple.test']);
  // Le même compte sous une autre casse : la réponse ne change pas, le mot de passe non plus.
  assert.deepEqual(await envoyer('POST', '/badge/signup', { ...LUNE, email: 'LUNE@exemple.test', password: 'un tout autre secret' }), [200, true]);
  assert.equal(await statut('POST', '/badge/login', LUNE), 200);
  // Un mot de passe est mis en NFC avant d'être comparé.
  assert.equal(await statut('POST', '/badge/login', { ...LUNE, password: LUNE.password.normalize('NFD') }), 200);
});

test('un corps hors du contrat est refusé, et rien ne s’écrit', async () => {
  const comptes = serveur.comptes.size;
  for (const chemin of ['/badge/signup', '/badge/login']) {
    for (const corps of ['{"email":', '', 'null', '[]', '"x"', {}, { email: LUNE.email }, { ...LUNE, nom: 'x' }, { ...LUNE, email: 'sans-arobase' }, { ...LUNE, email: '@x' },
      { ...LUNE, email: 'x@' }, { ...LUNE, email: 'é@exemple.test' }, { ...LUNE, email: 'a b@exemple.test' }, { ...LUNE, email: 7 }, { ...LUNE, password: 'x'.repeat(14) },
      { ...LUNE, password: 'x'.repeat(201) }, `{"email":"a@b.c",${JSON.stringify(LUNE).slice(1)}`, JSON.stringify(LUNE).padEnd(3776, ' '), undefined]) {
      assert.equal(await statut('POST', chemin, corps), 400, `${chemin} ${JSON.stringify(corps)?.slice(0, 80)}`);
    }
  }
  assert.equal(serveur.comptes.size, comptes);
  for (const corps of ['{"oeuvre":', undefined, { ...critique(), auteur: randomUUID() }, sans(critique(), 'rythme'), critique({ note: 11 }), critique({ note: 0 }), critique({ note: '7' }),
    critique({ note: 7.5 }), critique({ saison: 101 }), critique({ rythme: null }), critique({ divulgache: 0 }), critique({ pour: 'x'.repeat(141) }), critique({ texte: 'x'.repeat(199) }),
    critique({ texte: '🎬'.repeat(5001) }), critique({ oeuvre: 'x' }), critique({ oeuvre: 'A'.repeat(36) }), JSON.stringify(critique()).padEnd(32_998, ' '),
    `{"note":1,${JSON.stringify(critique()).slice(1)}`]) {
    assert.equal(await statut('POST', '/critiques', corps), 400, JSON.stringify(corps)?.slice(0, 80));
  }
  assert.equal(serveur.tables.Critique.length, 0);
  for (const corps of [{ pseudo: 'ab' }, { pseudo: 'x'.repeat(31) }, { pseudo: null }, { pseudo: 'Lune', compte: randomUUID() }, `{"pseudo":"Lune"${' '.repeat(1218)}}`]) {
    assert.equal(await statut('POST', '/profils', corps), 400, JSON.stringify(corps));
  }
  assert.equal(serveur.tables.Profil.length, 0);
  // Les bornes mêmes passent, comptées en caractères.
  assert.equal(await statut('POST', '/critiques', critique({ texte: '🎬'.repeat(200), pour: '🎬'.repeat(140), note: 10 })), 200);
  // L'alphabet d'un pseudo, lui, n'est tenu que par la base : 403, comme un pseudo pris.
  for (const pseudo of ['🎬🎬🎬', 'Луна', '-Lune', 'Lune ', 'Lu--ne']) {
    assert.equal(await statut('POST', '/profils', { pseudo }), 403, pseudo);
  }
  assert.equal(await statut('POST', '/profils', { pseudo: 'L’Œil de Lune' }), 200);
});

test('une adresse mal écrite, un « ? » sur une écriture, un corps là où il n’y en a pas : 400', async () => {
  const [, id] = await envoyer('POST', '/critiques', critique());
  for (const demande of [['GET', '/oeuvres?apres=x'], ['GET', `/oeuvres?apres=${ROMA.toUpperCase().replace('8', 'A')}`], ['GET', '/oeuvres/Q1/critiques'], ['GET', '/comptes/x/profil'],
    ['POST', '/critiques?x=1', critique()], ['POST', `/critiques?apres=${id}`, critique()], ['DELETE', '/critiques/x'], ['DELETE', `/critiques/${id}?x=1`],
    ['DELETE', `/critiques/${id}?apres=${id}`], ['DELETE', `/critiques/${id}`, '{}'], ['POST', '/badge/logout', '{}'], ['GET', '/moi/profil', '{}']]) {
    assert.equal(await statut(...demande), 400, demande.slice(0, 2).join(' '));
  }
  assert.equal(await statut('GET', '/badge'), 200, 'la session est toujours là');
  assert.deepEqual(await envoyer('DELETE', `/critiques/${id}`), [200, id]);
});

test('les clés d’une ligne arrivent dans l’ordre du contrat', async () => {
  // Envoyée dans un autre ordre, et posée sans la page : la table, elle, n'en a qu'un.
  await envoyer('POST', '/critiques', Object.fromEntries(Object.entries(critique()).reverse()));
  serveur.poser({ note: 3 });
  await envoyer('POST', '/profils', { pseudo: 'Lune' });
  for (const [chemin, table, combien] of [['/critiques', 'Critique', 2], ['/moi/critiques', 'Critique', 1], ['/oeuvres', 'Oeuvre', 20], ['/profils', 'Profil', 1]]) {
    const [, { lignes }] = await envoyer('GET', chemin);
    assert.equal(lignes.length, combien);
    lignes.forEach((ligne) => assert.deepEqual(Object.keys(ligne), Object.keys(LIGNES_DU_LANGAGE[table]), chemin));
  }
});

test('modifier : tout sauf l’œuvre, l’auteur et la date de création ; celle d’un autre est introuvable', async () => {
  const [, id] = await envoyer('POST', '/critiques', critique());
  const { oeuvre, ...corps } = critique({ note: 9 });
  const [avant] = serveur.tables.Critique;
  for (const [cible, envoye, attendu] of [[id, { ...corps, oeuvre }, 400], [id, sans(corps, 'rythme'), 400], [id, { ...corps, note: 11 }, 400], [id, undefined, 400],
    [id, { ...corps, modifiee: 1 }, 400], ['x', corps, 400], [`${id}?x=1`, corps, 400], [randomUUID(), corps, 404], [serveur.poser().id, corps, 404]]) {
    assert.equal(await statut('PATCH', `/critiques/${cible}`, envoye), attendu, `${cible} ${JSON.stringify(envoye)?.slice(0, 60)}`);
  }
  assert.deepEqual(serveur.tables.Critique[0], avant);
  assert.equal(avant.modifiee, 0);
  assert.deepEqual(await envoyer('PATCH', `/critiques/${id}`, corps), [200, id]);
  const { modifiee, ...apres } = serveur.tables.Critique[0];
  assert.ok(modifiee > avant.posee);
  assert.deepEqual(apres, sans({ ...avant, note: 9 }, 'modifiee'));
  const vrai = jeton;
  jeton = null;
  assert.equal(await statut('PATCH', `/critiques/${id}`, corps), 403);
  jeton = vrai;
  await envoyer('POST', '/badge/logout');
  assert.equal(await statut('PATCH', `/critiques/${id}`, corps), 401);
});

test('un refus porte le message du contrat ; une adresse sans route est introuvable, une méthode inconnue n’est pas permise', async () => {
  const contrat = readFileSync(new URL('../CONTRAT.md', import.meta.url), 'utf8');
  const messages = Object.fromEntries([...contrat.matchAll(/^\| ([\d, ]+) \| `([^`]+)` \|/gm)].flatMap(([, codes, m]) => codes.split(', ').map((c) => [c, m])));
  const vus = new Set();
  for (const [methode, cible, corps, attendu] of [['GET', '/oeuvres?apres=x', undefined, 400], ['GET', '/nulle-part', undefined, 404], ['POST', '/oeuvres', {}, 404],
    ['DELETE', '/critiques', undefined, 404], ['PATCH', '/profils', {}, 404], ['PUT', '/critiques', {}, 405], ['POST', '/critiques', critique({ oeuvre: uuidDeQ('Q1') }), 403]]) {
    assert.deepEqual(await envoyer(methode, cible, corps), [attendu, { erreur: messages[attendu] }], `${methode} ${cible}`);
    vus.add(attendu);
  }
  await envoyer('POST', '/badge/logout');
  assert.deepEqual(await envoyer('GET', '/moi/profil'), [401, { erreur: messages[401] }]);
  assert.equal(vus.size, 4);
});
