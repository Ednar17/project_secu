// Essais de « Ce qu'en dit la presse » : la récolte dans Wikipédia (outils/accueil-critique/), contre un faux service, le nettoyage et la
// coupe des textes, le fichier que le site lit. Le bloc lui-même, dans une page, est essayé par tests/rendu.test.js.
import { after, test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, readdirSync, rmSync, statSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { AGENT, ATTENTE_MIN, Arret, LANGUES, PAUSE_MIN, creerClient } from '../outils/accueil-critique/client.js';
import { POIDS_MAX, assembler, lesPlusConnues, recevoir } from '../outils/accueil-critique/recolter.js';
import { TEXTE_MAX, TEXTE_MIN, accueilDe, enModule, nettoyer, phrasesDe, sectionDAccueil, tronquer } from '../outils/accueil-critique/texte.js';
import { ACCUEILS } from '../site/accueil-critique-donnees.js';
import { TITRE_MAX, identifiantWikidata, texteExterne } from '../site/externe.js';

const RACINE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const dossier = mkdtempSync(path.join(os.tmpdir(), 'accueil-critique-'));
after(() => rmSync(dossier, { recursive: true, force: true }));
const ANGLAISE = 'Critics praised the film for its cast, its music and its inventive direction, and called it a success.';
const PHRASE = 'La critique salue un film maîtrisé, porté par ses interprètes et par une mise en scène inventive.';

test('le nettoyage : ni balise, ni référence, ni modèle, ni caractère caché ; un paragraphe par ligne', () => {
  assert.equal(nettoyer('Un <b>grand</b> film<ref name="a">Le Monde, 2001</ref><ref name="b" />[12][note 3], dit la presse[réf. nécessaire].'),
    'Un grand film, dit la presse.');
  assert.equal(nettoyer('Noté {{note|4|{{unité|5}}}}très haut <!-- caché --> par [[Le Monde (journal)|Le Monde]] et [[Télérama]].'),
    'Noté très haut par Le Monde et Télérama.');
  assert.equal(nettoyer('Avant <script>alert(1)</script>après.\n\n\t\nUn \u202Eautre\u200B paragraphe\u0000.'), 'Avant après.\nUn autre paragraphe.');
  assert.equal(nettoyer('<scr<b>ipt>alert(1)</scr</b>ipt>').includes('<script'), false);
  // Ce qui ressemble à une balise sans en être une reste : c'est du texte.
  assert.equal(nettoyer('Une note < 3 et > 1, « [sic] » compris.'), 'Une note < 3 et > 1, « [sic] » compris.');
});

test('la coupe : à la fin d’une phrase, jamais au-delà du plus, jamais sur une initiale', () => {
  assert.equal(tronquer('Court.'), 'Court.');
  const long = Array.from({ length: 40 }, () => PHRASE).join(' ');
  const coupe = tronquer(long);
  assert.ok(coupe.length <= TEXTE_MAX && coupe.length > TEXTE_MAX - PHRASE.length - 2);
  assert.ok(coupe.endsWith('inventive.'));
  const initiales = `${PHRASE} Le film de J. J. Abrams et de M. Night Shyamalan plaît`;
  assert.equal(tronquer(`${initiales} beaucoup à la presse.`, initiales.length), PHRASE);
  assert.equal(tronquer(`${PHRASE.slice(0, -1)} « rare ». Ensuite, plus rien.`, PHRASE.length + 12), `${PHRASE.slice(0, -1)} « rare ».`);
  // Sans fin de phrase : à la fin d'un mot, et la coupe se voit ; un mot interminable se coupe quand même.
  const sansFin = tronquer('mot '.repeat(500));
  assert.ok(sansFin.length <= TEXTE_MAX && sansFin.endsWith('mot…'));
  assert.equal(tronquer('x'.repeat(5000)).length, TEXTE_MAX);
});

test('la section : celle de la critique d’abord, sans le public ni les recettes ; rien si l’article n’en a pas', () => {
  const article = (...parties) => `Résumé.\n\n\n== Synopsis ==\nUne histoire.\n\n${parties.join('\n\n')}\n\n== Notes et références ==\nRien.`;
  assert.equal(sectionDAccueil(article(`== Accueil ==\nIntroduction.\n\n=== Box-office ===\nDes millions.\n\n=== Accueil critique ===\n${PHRASE}`)), PHRASE);
  assert.equal(sectionDAccueil(article(`== Réception critique ==\n${PHRASE}\n\n=== Distinctions ===\nUn prix.\n\n==== Critiques ====\nEncore.\n\n=== En France ===\nLa presse aime aussi.`)),
    `${PHRASE}\nLa presse aime aussi.`);
  assert.equal(sectionDAccueil(article(`== Accueil ==\n${PHRASE}\n\n=== Box-office ===\nDes millions.`)), PHRASE);
  // Seuls les paragraphes sur la presse restent ; une citation compte dans la section de la critique, pas dans « Accueil ».
  const mele = `Des millions de recettes.\n${PHRASE}\nUn jouet est vendu.\nPour Le Monde, « un film tout à fait réussi ».`;
  assert.equal(sectionDAccueil(article(`== Critique ==\n${mele}`)), `${PHRASE}\nPour Le Monde, « un film tout à fait réussi ».`);
  assert.equal(sectionDAccueil(article(`== Accueil ==\n${mele}`)), PHRASE);
  // « Accueil » qui ne parle que d'argent, section vide, article sans section : rien.
  assert.equal(sectionDAccueil(article(`== Accueil ==\n${'Le film a rapporté des millions de dollars. '.repeat(5)}`)), null);
  assert.equal(sectionDAccueil(article('== Accueil critique ==\nÀ venir.')), null);
  assert.equal(sectionDAccueil(article('== Critiques et controverses ==\n' + PHRASE)), null);
  assert.equal(sectionDAccueil(article()), null);
  assert.equal(sectionDAccueil(''), null);
  assert.equal(accueilDe({ article: 'X', revision: 1, date: '2026-12-28', extrait: article() }), null);
});

test('le tri : à ses deux bouts, un paragraphe perd ce qui n’est pas un avis de la presse', () => {
  const lire = (texte, langue = 'fr') => sectionDAccueil(`== ${langue === 'fr' ? 'Accueil critique' : 'Critical response'} ==\n${texte}`, langue);
  // Les deux cas signalés : une phrase sur la publicité, ou sur la date de sortie, avant l'avis.
  const simpson = 'Les Simpson ont été salués par de nombreuses critiques, décrivant la série comme « la plus irrespectueuse et la moins apologétique » à l\'antenne.';
  assert.equal(lire(`En raison de sa popularité, Bart était le plus mis en avant lors des publicités pour la série. ${simpson}`), simpson);
  const cendrillon = 'À la sortie du film, Bosley Crowther du New York Times écrit que Cendrillon n\'est pas un chef-d\'œuvre, mais le mérite. John Grant résume l\'avis général des critiques à « Disney est de retour ».';
  assert.equal(lire(`Le film sort le 15 février 1950 aux États-Unis. ${cendrillon} Le film ressort en salles en 1957.`), cendrillon);
  // Un paragraphe où le mot « critique » ne porte pas d'avis, et les notes du public : dehors.
  assert.equal(lire(`${PHRASE}\nLe 7 mars, le film est présenté aux journalistes dans les studios.\nSur Internet Movie Database, il obtient 7,7 sur la base de 719 000 critiques.`), PHRASE);
  assert.equal(lire(`${PHRASE} Le public interrogé par CinemaScore lui donne « A ». Télérama regrette un scénario trop sage.`), `${PHRASE} Télérama regrette un scénario trop sage.`);
  // L'argent s'en va, sauf dans la phrase qui dit aussi l'avis ; la suite d'un avis reste.
  assert.equal(lire(`${PHRASE} Le film rapporte dix millions de dollars.`), PHRASE);
  const mele = 'Malgré un box-office décevant, le film reçoit des critiques positives dans toute la presse européenne de l\'époque.';
  assert.equal(lire(mele), mele);
  const suite = `${PHRASE} Le regard porté sur les personnages est jugé très juste.`;
  assert.equal(lire(suite), suite);
  // « Il ajoute » ne se comprend pas sans la phrase d'avant.
  const renvoi = 'Le critique Jean Dupont a vu le film deux fois avant de le chroniquer. Il écrit dans Télérama que la mise en scène est « d’une très grande beauté ».';
  assert.equal(lire(renvoi), renvoi);
  const DIT = 'Critics praised the cast, the music and the inventive direction, and called the film a success.';
  assert.equal(lire(`The film opened in May. ${DIT} Audiences polled by CinemaScore gave it an "A+".`, 'en'), DIT);
});

test('« Il écrit : » garde la citation qu’il annonce, ou s’en va avec elle', () => {
  const lire = (texte) => sectionDAccueil(`== Accueil critique ==\n${texte}`);
  const [annonce, citee] = ['Le critique Roger Ebert salue le film et écrit :', 'Voilà une œuvre qui tient toutes ses promesses, de la première à la dernière image.'];
  assert.equal(lire(`${PHRASE}\n${annonce}\n${citee}`), `${PHRASE}\n${annonce}\n${citee}`);
  assert.equal(lire(`${PHRASE}\n${annonce}`), PHRASE);
  assert.equal(lire(`${PHRASE}\n${annonce}\nTop 10`), PHRASE);
});

test('les phrases : une citation, une parenthèse ou une initiale ne se coupent pas', () => {
  assert.deepEqual(phrasesDe('Il dit : « Oui. Encore oui. » Puis J. J. Abrams répond. Fin'), ['Il dit : « Oui. Encore oui. »', 'Puis J. J. Abrams répond.', 'Fin']);
  assert.deepEqual(phrasesDe('He said "Yes. Again." loudly. The end.'), ['He said "Yes. Again." loudly.', 'The end.']);
  assert.deepEqual(phrasesDe(''), []);
});

test('l’article anglais : sa section « Critical response », puis « Reception », avec les mêmes règles', () => {
  const DIT = 'The film received positive reviews from critics, who praised its cast and its inventive direction.';
  const article = (...parties) => `Lead.\n\n== Plot ==\nA story.\n\n${parties.join('\n\n')}\n\n== References ==\nNone.`;
  assert.equal(sectionDAccueil(article(`== Reception ==\n=== Box office ===\nMillions, critics say.\n=== Critical response ===\nIt opened in May.\n${DIT}`), 'en'), DIT);
  assert.equal(sectionDAccueil(article(`== Reception ==\n${DIT}\nToys were sold.\n=== Accolades ===\nA prize from critics.`), 'en'), DIT);
  assert.equal(sectionDAccueil(article(`== Reception ==\n${'It grossed millions of dollars. '.repeat(5)}`), 'en'), null);
  assert.equal(sectionDAccueil(article(`== Critical response ==\n${DIT}`), 'fr'), null, 'chaque langue a ses titres');
  assert.equal(accueilDe({ langue: 'en', article: 'X', revision: 1, date: '2026-12-28', extrait: article(`== Critical response ==\n${DIT}`) }).langue, 'en');
});

/** Un faux service : il note chaque demande, et vérifie qu'il n'y en a jamais deux à la fois. */
function fauxService(repondre) {
  const vues = [];
  const pauses = [];
  let ouvertes = 0;
  const client = creerClient({
    chercher: async (adresse, options) => {
      ouvertes += 1;
      assert.equal(ouvertes, 1, 'une demande à la fois');
      vues.push({ adresse: new URL(adresse), options });
      const { statut = 200, corps = {}, entetes = {} } = repondre(new URL(adresse), vues.length);
      return { status: statut, headers: new Headers(entetes), text: async () => (typeof corps === 'string' ? corps : JSON.stringify(corps)) };
    },
    attendre: async (ms) => {
      ouvertes -= 1;
      pauses.push(ms);
    },
    pause: 0,
  });
  return { client, vues, pauses };
}

const service = ({ hostname, searchParams }) => (hostname === 'www.wikidata.org'
  ? { corps: { entities: Object.fromEntries(searchParams.get('ids').split('|').map((q) => [q, { sitelinks: q === 'Q3' ? {}
    : { frwiki: { title: `Titre ${q}` }, ...q === 'Q2' ? { enwiki: { title: 'Title Q2' } } : {} } }])) } }
  : { corps: { query: { pages: [{ title: searchParams.get('titles'), revisions: [{ revid: 42 }],
    extract: hostname === 'en.wikipedia.org' ? `== Critical response ==\n${ANGLAISE}` : searchParams.get('titles') === 'Titre Q2' ? 'Rien.' : `== Accueil critique ==\n${PHRASE}` }] } } });

test('la récolte : une demande à la fois, une seconde de pause au moins, un agent sans rien de personnel, et la reprise ne redemande rien', async () => {
  const { client, vues, pauses } = fauxService(service);
  const ou = path.join(dossier, 'entiere');
  await recevoir({ qs: ['Q1', 'Q2', 'Q3'], dossier: ou, client, jour: '2026-12-28' });
  assert.deepEqual(vues.map((v) => v.adresse.hostname), ['www.wikidata.org', 'fr.wikipedia.org', 'fr.wikipedia.org', 'en.wikipedia.org'],
    'l’anglais seulement quand le français ne dit rien');
  assert.ok(pauses.length === 4 && pauses.every((ms) => ms >= PAUSE_MIN));
  assert.ok(PAUSE_MIN >= 1000);
  assert.match(AGENT, /^[a-z-]+\/[0-9.]+$/);
  assert.ok(vues.every(({ options }) => options.headers['User-Agent'] === AGENT && options.redirect === 'error'));
  const { accueils, compte } = await assembler({ qs: ['Q1', 'Q2', 'Q3', 'Q4'], dossier: ou });
  assert.deepEqual(accueils, { Q1: { texte: PHRASE, langue: 'fr', article: 'Titre Q1', revision: 42, date: '2026-12-28' },
    Q2: { texte: ANGLAISE, langue: 'en', article: 'Title Q2', revision: 42, date: '2026-12-28' } });
  assert.deepEqual(compte, { demandees: 4, francais: 1, anglais: 1, sansArticle: 1, sansSection: 0, pasRecues: 1, horsPoids: 0 });
  // Trop lourd : les moins connues restent dehors, et cela se compte.
  const leger = await assembler({ qs: ['Q1', 'Q2'], dossier: ou, poidsMax: 300 });
  assert.deepEqual([Object.keys(leger.accueils), leger.compte.horsPoids], [['Q1'], 1]);
  await recevoir({ qs: ['Q1', 'Q2', 'Q3'], dossier: ou, client, jour: '2026-12-29' });
  assert.equal(vues.length, 4);
  await assert.rejects(client.articles(['Q1|Q2']), RangeError);
  await assert.rejects(client.article('X', 'exemple.test/'), RangeError);
});

test('un refus arrête tout : plus aucune demande ne part, ce qui est reçu reste, l’attente demandée est dite', async () => {
  for (const [statut, entetes, attente] of [[429, { 'retry-after': '900' }, 900], [429, { 'retry-after': '14' }, ATTENTE_MIN], [403, {}, ATTENTE_MIN], [500, {}, ATTENTE_MIN]]) {
    const { client, vues } = fauxService((adresse, rang) => (rang < 3 ? service(adresse) : { statut, entetes }));
    const ou = path.join(dossier, `refus-${statut}-${attente}`);
    await assert.rejects(recevoir({ qs: ['Q1', 'Q2', 'Q4'], dossier: ou, client, jour: '2026-12-28' }),
      (erreur) => erreur instanceof Arret && erreur.message.includes(String(statut)) && erreur.attente === attente);
    await assert.rejects(client.article('Un autre'), Arret);
    assert.equal(vues.length, 3);
    assert.deepEqual(readdirSync(ou), ['Q1.json']);
  }
  const illisible = fauxService(() => ({ corps: '<html>' }));
  await assert.rejects(illisible.client.article('X'), Arret);
});

test('le fichier écrit n’est que des données : un texte piégé n’en sort pas, et s’y relit tel quel', async () => {
  const piege = { texte: '"});alert(1);({"\u2028</script><script>alert(1)</script>${1}`', article: '\\"', revision: 1, date: '2026-12-28' };
  const module = enModule({ Q1: piege });
  assert.ok(!module.includes('<'));
  const { ACCUEILS: relus } = await import(`data:text/javascript,${encodeURIComponent(module)}`);
  assert.deepEqual(relus, { Q1: piege });
});

test('les données du site : bornées, propres, chacune avec de quoi citer son article, dans une langue connue', () => {
  const oeuvres = readFileSync(path.join(RACINE, 'donnees', 'echantillon', 'oeuvres.jsonl'), 'utf8').split('\n').filter((l) => l !== '').map((l) => JSON.parse(l));
  const connues = lesPlusConnues(oeuvres, 150);
  assert.deepEqual([connues.length, new Set(connues).size], [150, 150]);
  const entrees = Object.entries(ACCUEILS);
  assert.ok(entrees.filter(([q]) => connues.includes(q)).length >= 50, 'et d’abord les plus connues de l’échantillon');
  assert.ok(entrees.length >= 50 && Object.isFrozen(ACCUEILS), String(entrees.length));
  for (const [q, accueil] of entrees) {
    assert.ok(identifiantWikidata(q) === q, q);
    assert.deepEqual(Object.keys(accueil), ['texte', 'langue', 'article', 'revision', 'date'], q);
    assert.ok(LANGUES.includes(accueil.langue), q);
    assert.ok(accueil.texte.length >= TEXTE_MIN && accueil.texte.length <= TEXTE_MAX, q);
    accueil.texte.split('\n').forEach((ligne) => assert.equal(texteExterne(ligne, 2 * TEXTE_MAX), ligne, q));
    assert.doesNotMatch(accueil.texte, /<\/?[a-z]|\{\{|\}\}|\[\[|\]\]|\[[0-9]{1,3}\]|^=/im, q);
    assert.equal(texteExterne(accueil.article, TITRE_MAX), accueil.article);
    assert.doesNotMatch(accueil.texte, /IMDb|Internet Movie Database|CinemaScore/i, q);
    assert.ok(Number.isSafeInteger(accueil.revision) && accueil.revision > 0, q);
    assert.match(accueil.date, /^20[0-9]{2}-[01][0-9]-[0-3][0-9]$/);
  }
  assert.ok(statSync(path.join(RACINE, 'site', 'accueil-critique-donnees.js')).size <= POIDS_MAX + 2000);
});
