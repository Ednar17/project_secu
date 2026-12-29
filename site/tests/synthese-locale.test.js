// Essais de l'adaptateur « local » (serveur/synthese/local.js) contre un faux serveur de cet ordinateur, sur un port
// au hasard. Aucun modèle n'est appelé.
import { after, test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';

import { ADAPTATEURS } from '../serveur/synthese/adaptateurs.js';
import { AVIS_MAX, LONGUEUR_PAR_AVIS, preparerLesAvis } from '../serveur/synthese/avis.js';
import { ecrireLaConsigne } from '../serveur/synthese/consigne.js';
import { ADRESSE, MODELE, adresseLocale, creerLocal, demandeDe } from '../serveur/synthese/local.js';
import { Syntheses, creerSyntheses } from '../serveur/synthese/syntheses.js';
import { SYNTHESE_DES_AVIS } from '../site/reglages.js';

/** Huit critiques inventées, de trois phrases chacune. Un jour sur vingt, pour qu'aucune rafale ne les mette de côté. */
const PHRASES = ['La photographie est superbe, surtout les scènes de nuit au bord du lac.', 'L’actrice principale porte tout le film avec une grande justesse.',
  'La musique au piano accompagne chaque scène sans l’écraser.', 'On rit autant qu’on est ému.', 'Le rythme est tenu du début à la fin.',
  'Les dialogues sonnent vrai, on croirait entendre sa propre famille.'];
const CRITIQUES = Array.from({ length: 8 }, (_, i) => ({ id: `essai-${i}`, oeuvre: 'essai', auteur: `essai-auteur-${i}`, date: new Date(Date.UTC(2020, 0, 1 + 20 * i)).toISOString(),
  modifieeLe: null, saison: null, criteres: {}, pour: null, contre: null, divulgache: false, note: [9, 10, 8, 9][i % 4],
  texte: [0, 1, 2].map((k) => PHRASES[(3 * i + k) % PHRASES.length]).join(' ') }));

const DEMANDE = Object.freeze({ langue: 'fr', avis: preparerLesAvis(CRITIQUES) });
const phrases = (i) => DEMANDE.avis[i].texte.split(/(?<=\.) /);
const BONNE = Object.freeze({ forts: [{ avis: 1, citation: phrases(0)[0] }, { avis: 1, citation: phrases(0)[1] }], faibles: [] });
/** Une réponse d'Ollama 0.40, réduite à ce que l'adaptateur en lit. */
const dOllama = (content, plus = {}) => ({ model: MODELE, message: { role: 'assistant', content }, done: true, done_reason: 'stop', ...plus });

const recues = [];
let repondre;
const faux = http.createServer(async (requete, reponse) => {
  let corps = '';
  for await (const morceau of requete) {
    corps += morceau;
  }
  recues.push({ methode: requete.method, chemin: requete.url, entetes: requete.headers, corps: JSON.parse(corps) });
  repondre(reponse);
});
await new Promise((resoudre) => { faux.listen(0, '127.0.0.1', resoudre); });
after(() => new Promise((resoudre) => { faux.close(resoudre); faux.closeAllConnections?.(); }));
const adresse = `http://127.0.0.1:${faux.address().port}`;
const local = creerLocal({ adresse });
const enJson = (valeur, statut = 200) => (reponse) => {
  reponse.writeHead(statut, { 'Content-Type': 'application/json' });
  reponse.end(typeof valeur === 'string' ? valeur : JSON.stringify(valeur));
};
const service = (reglages) => new Syntheses({ adaptateur: local, lireLesCritiques: async () => CRITIQUES, journal: () => {}, reglages });

test('la demande : les règles et les avis à part, la forme imposée, aucun outil, et rien d’un auteur', async () => {
  repondre = enJson(dOllama(JSON.stringify(BONNE)));
  assert.deepEqual(await local.resumer(DEMANDE), BONNE);
  const [{ methode, chemin, corps }] = recues.splice(0);
  assert.deepEqual([methode, chemin], ['POST', '/api/chat']);
  const { systeme, donnees } = ecrireLaConsigne(DEMANDE);
  assert.deepEqual(corps.messages, [{ role: 'system', content: systeme }, { role: 'user', content: donnees }]);
  assert.deepEqual([corps.model, corps.stream, corps.truncate, corps.options.temperature], [MODELE, false, false, 0]);
  assert.deepEqual([corps.format.required, corps.format.additionalProperties], [['forts', 'faibles'], false]);
  assert.equal(corps.tools, undefined);
  assert.doesNotMatch(JSON.stringify(corps), /essai-auteur|2020-|maxLength/, 'une longueur maximale couperait au milieu d’un mot');
  // Le plus gros envoi tient dans la fenêtre, à quatre caractères par jeton.
  const grosse = demandeDe({ ...DEMANDE, avis: Array.from({ length: AVIS_MAX }, () => ({ note: 7, texte: 'mot '.repeat(LONGUEUR_PAR_AVIS / 4) })) });
  assert.ok(grosse.messages.reduce((n, m) => n + m.content.length, 0) / 4 + grosse.options.num_predict < grosse.options.num_ctx);
  assert.equal(grosse.options.num_ctx, corps.options.num_ctx, 'une autre fenêtre rechargerait le modèle');
});

test('seul cet ordinateur : toute autre adresse est refusée avant de partir', () => {
  assert.equal(adresseLocale(ADRESSE), 'http://127.0.0.1:11434');
  for (const autre of ['http://localhost:11434', 'https://127.0.0.1:11434', 'http://127.0.0.2:11434', 'http://192.168.1.10:11434', 'http://127.0.0.1.pirate.test:80',
    'http://127.0.0.1:11434@pirate.test', 'http://pirate.test#http://127.0.0.1:11434', 'http://127.0.0.1:11434/', 'http://127.0.0.1:11434\n', 'http://127.0.0.1', 'http://127.0.0.1:0',
    'http://127.0.0.1:99999', 'http://0x7f.1:11434', 'http://[::1]:11434', '', null, undefined, [ADRESSE], new URL(ADRESSE)]) {
    assert.throws(() => adresseLocale(autre), RangeError, String(autre));
    if (autre !== undefined) {
      assert.throws(() => creerLocal({ adresse: autre }), RangeError);
    }
  }
  assert.doesNotMatch(MODELE, /cloud/, 'un modèle « cloud » d’Ollama enverrait les avis ailleurs');
});

test('une réponse mal formée, coupée ou en Markdown : pas de synthèse', async () => {
  const gras = { ...BONNE, forts: BONNE.forts.map((p) => ({ ...p, citation: `**${p.citation}**` })) };
  for (const contenu of ['', 'Voici : les avis…', `\`\`\`json\n${JSON.stringify(BONNE)}\n\`\`\``, JSON.stringify([BONNE]), JSON.stringify({ ...BONNE, note: 8 }), JSON.stringify(gras),
    JSON.stringify({ ...BONNE, forts: BONNE.forts.map((p) => p.citation) }), JSON.stringify({ ...BONNE, forts: BONNE.forts.map((p) => ({ ...p, avis: 99 })) })]) {
    repondre = enJson(dOllama(contenu));
    assert.deepEqual(await service().pour('Q1'), { etat: 'aucune' }, contenu);
  }
  repondre = enJson(dOllama(JSON.stringify(BONNE), { done_reason: 'length' }));
  assert.deepEqual(await service().pour('Q1'), { etat: 'aucune' }, 'arrivée à la limite de jetons');
  repondre = enJson(dOllama(JSON.stringify(BONNE)));
  const prete = await service().pour('Q1');
  assert.deepEqual([prete.etat, prete.avis, prete.demonstration, prete.faibles], ['prete', 8, false, []]);
  assert.deepEqual(prete.forts.map((p) => p.citation), BONNE.forts.map((p) => p.citation));
  prete.forts.forEach((p) => assert.match(p.critique, /^essai-\d+$/));
});

test('un serveur en panne, qui renvoie ailleurs, bavard, ou un autre modèle : indisponible', async () => {
  const ailleurs = [];
  for (const mauvaise of [enJson({ error: 'exceeds the available context size' }, 400), enJson({ error: 'not found' }, 404), enJson('<html>'), enJson('null'), enJson({}),
    enJson(dOllama(JSON.stringify(BONNE), { model: 'autre:cloud' })), enJson(dOllama(JSON.stringify(BONNE), { done: false })), enJson(dOllama('x'.repeat(100_000))),
    (r) => r.destroy(), (r) => { r.writeHead(307, { Location: `${adresse}/ailleurs` }); r.end(); }]) {
    repondre = mauvaise;
    recues.length = 0;
    assert.deepEqual(await service().pour('Q1'), { etat: 'indisponible' });
    ailleurs.push(...recues.filter((r) => r.chemin !== '/api/chat'));
  }
  assert.deepEqual(ailleurs, [], 'une redirection n’est pas suivie');
  assert.ok(local.delai > 25_000, 'le temps de charger le modèle');
});

test('au bout de son délai, la demande est coupée', async () => {
  let coupee;
  const fermee = new Promise((resoudre) => { coupee = resoudre; });
  repondre = (r) => { r.on('close', coupee); };
  const presse = new Syntheses({ adaptateur: { ...local, delai: 50 }, lireLesCritiques: async () => CRITIQUES, journal: () => {} });
  assert.deepEqual(await presse.pour('Q1'), { etat: 'indisponible' });
  await fermee;
});

test('il ne se choisit qu’exprès', async () => {
  assert.equal(SYNTHESE_DES_AVIS, 'auteurs');
  assert.equal(ADAPTATEURS.local.demonstration, false);
  const vraiFetch = globalThis.fetch;
  globalThis.fetch = () => assert.fail('aucun appel');
  try {
    assert.equal((await creerSyntheses().pour('Q1757288')).etat, 'prete');
  } finally {
    globalThis.fetch = vraiFetch;
  }
});
