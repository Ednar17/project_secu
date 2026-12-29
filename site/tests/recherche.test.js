// Essais de la recherche du catalogue (site/recherche.js) : ce qu'une personne tape vraiment (mots dans le désordre,
// apostrophe du clavier, faute de frappe, « film japonais des années 50 ») trouve l'œuvre, et la page peut dire
// comment chaque mot a été compris.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { CATALOGUE } from '../site/catalogue.js';
import {
  AUTREMENT_DIT, LONGUEUR_DE_RECHERCHE, chercher, direLaRecherche, distance, indexer, motsDe, nettoyerRecherche,
} from '../site/recherche.js';

const index = indexer(CATALOGUE);
const trouves = (requete) => [...chercher(index, requete).trouves].sort();
const titresDe = (requete) => trouves(requete).map((id) => CATALOGUE.find((o) => o.id === id).titre);

test('les mots d’un texte : sans accents, casse, ligatures ni ponctuation, dans toutes les écritures', () => {
  assert.deepEqual(motsDe('L’Œuvre d\'Amélie, à Tōkyō (2001)'), ['l', 'oeuvre', 'd', 'amelie', 'a', 'tokyo', '2001']);
  assert.deepEqual(motsDe('Bong Joon-ho'), ['bong', 'joon', 'ho']);
  assert.deepEqual(motsDe('２００１ ﬁlm'), ['2001', 'film'], 'chiffres larges et ligatures de compatibilité');
  assert.deepEqual(motsDe('七人の侍'), ['七人の侍']);
  assert.deepEqual(motsDe('جدایی نادر'), ['جدایی', 'نادر'].map((m) => m.normalize('NFKD').replace(/\p{M}/gu, '')));
  for (const vide of ['', '   ', '« … »', '\u200b', '!?']) {
    assert.deepEqual(motsDe(vide), [], JSON.stringify(vide));
  }
});

test('la distance entre deux mots : une lettre en trop, oubliée ou changée, deux voisines inversées, chacune pour 1', () => {
  assert.equal(distance('kurosawa', 'kurosawa'), 0);
  for (const faute of ['kurosava', 'kurosaw', 'kurossawa', 'kuorsawa', 'urosawa']) {
    assert.equal(distance(faute, 'kurosawa'), 1, faute);
  }
  assert.equal(distance('', 'abc'), 3);
  assert.equal(distance('parasyte', 'dark'), distance('dark', 'parasyte'), 'dans les deux sens');
});

test('chaque œuvre se trouve par son titre, son titre original, sa transcription et le nom de ses auteurs', () => {
  for (const o of CATALOGUE) {
    for (const texte of [o.titre, o.titreOriginal, o.transcription, ...o.auteurs]) {
      if (texte === '') {
        continue;
      }
      assert.ok(chercher(index, texte).trouves.has(o.id), `${o.id} : ${texte}`);
      assert.ok(chercher(index, texte.toUpperCase()).trouves.has(o.id), `${o.id} : ${texte.toUpperCase()}`);
    }
  }
});

test('les mots se tapent dans le désordre, avec l’apostrophe du clavier, collés ou séparés', () => {
  for (const requete of ['d\'alger', 'alger bataille', 'la bataille d alger']) {
    assert.deepEqual(titresDe(requete), ['La Bataille d’Alger'], requete);
  }
  assert.deepEqual(titresDe('tokyo voyage'), ['Voyage à Tokyo']);
  assert.deepEqual(titresDe('bong joon ho'), ['Parasite']);
  assert.deepEqual(titresDe('joonho'), ['Parasite']);
  assert.deepEqual(titresDe('oldboy'), ['Old Boy']);
  assert.deepEqual(titresDe('flea bag'), ['Fleabag']);
  assert.deepEqual(titresDe('madmax'), ['Mad Max: Fury Road']);
  assert.deepEqual(titresDe('7 samourais'), ['Les Sept Samouraïs']);
  assert.deepEqual(titresDe('cléo de cinq à sept'), ['Cléo de 5 à 7']);
  assert.deepEqual(titresDe('侍'), ['Les Sept Samouraïs'], 'un caractère au milieu d’un titre japonais');
});

test('un mot entier l’emporte sur un début de mot, et rien ne se cherche au milieu d’un mot', () => {
  assert.deepEqual(titresDe('roma'), ['Roma'], 'pas les romances');
  assert.ok(titresDe('roman').length > 1, 'un début de mot suffit pendant la frappe');
  assert.deepEqual(titresDe('ran'), [], '« ran » n’est ni dans « Francis » ni dans « Soprano »');
  assert.deepEqual(trouves('amour'), trouves('romance'), '« amour » n’est pas dans « samouraïs »');
});

test('le pays, le genre, le type et les années se cherchent aussi, comme on les dit', () => {
  const attendus = (condition) => CATALOGUE.filter(condition).map((o) => o.id).sort();
  assert.deepEqual(trouves('film japonais'), attendus((o) => o.type === 'film' && o.pays.includes('Japon')));
  assert.deepEqual(trouves('films japonaises'), trouves('film japon'), 'le pluriel et l’accord ne changent rien');
  assert.deepEqual(trouves('série coréenne'), attendus((o) => o.type === 'serie' && o.pays.includes('Corée du Sud')));
  assert.deepEqual(trouves('science-fiction'), attendus((o) => o.genres.includes('science-fiction')));
  assert.deepEqual(trouves('SF'), trouves('science-fiction'));
  assert.deepEqual(trouves('polar américain'), trouves('policier états-unis'));
  assert.deepEqual(trouves('1954'), attendus((o) => o.annee <= 1954 && (o.anneeFin ?? o.annee) >= 1954));
  assert.deepEqual(trouves('années 50'), attendus((o) => o.annee >= 1950 && o.annee <= 1959));
  assert.deepEqual(trouves('film des annees 1950'), trouves('années 50'));
  assert.deepEqual(trouves('série années 2010'),
    attendus((o) => o.type === 'serie' && o.annee <= 2019 && (o.anneeFin ?? o.annee) >= 2010));
  assert.deepEqual(titresDe('chronique des années de braise'), ['Chronique des années de braise']);
});

test('chaque pays et chaque genre du catalogue a sa place dans la table des autres façons de le dire', () => {
  for (const pays of new Set(CATALOGUE.flatMap((o) => o.pays))) {
    assert.ok(Object.hasOwn(AUTREMENT_DIT, pays), `${pays} : l’adjectif du pays`);
  }
  for (const [nom, autres] of Object.entries(AUTREMENT_DIT)) {
    const parNom = trouves(nom);
    for (const autre of autres) {
      assert.deepEqual(trouves(autre), parNom, `${autre} pour ${nom}`);
    }
  }
});

test('une faute de frappe ne perd pas l’œuvre, et la correction est dite', () => {
  const corrige = (requete) => chercher(index, requete).mots.filter((m) => m.sens === 'proche');
  for (const [requete, titre, compris] of [['kurosava', 'Rashōmon', 'Kurosawa'], ['parasyte', 'Parasite', 'Parasite'],
    ['hichcock', 'Sueurs froides', 'Hitchcock'], ['fleebag', 'Fleabag', 'Fleabag'], ['miyasaki', 'Le Voyage de Chihiro', 'Miyazaki']]) {
    assert.ok(titresDe(requete).includes(titre), requete);
    const [mot] = corrige(requete);
    assert.equal(mot.mot, requete);
    assert.ok(mot.compris.includes(compris), `${requete} : ${mot.compris}`);
  }
  // Une orthographe juste n'est jamais corrigée.
  for (const o of CATALOGUE) {
    assert.deepEqual(corrige(o.titre), [], o.titre);
  }
  // Un mot court ne se corrige pas : à quatre lettres, tout se ressemble. Un mot moyen, à une faute seulement.
  assert.deepEqual(corrige('land'), [], 'pas « Lund »');
  assert.deepEqual(corrige('silence'), [], 'pas « science »');
  // Pendant la frappe, la faute est déjà comprise avant la fin du mot.
  assert.ok(titresDe('kurosav').includes('Rashōmon'));
});

test('mille titres avec une touche de travers : presque tous se retrouvent, sans noyer le résultat', () => {
  let a = 20261222;
  const alea = () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = Math.imul(a ^ (a >>> 15), a | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
  const entier = (n) => Math.floor(alea() * n);
  const fauter = (mot) => {
    const l = Array.from(mot);
    const i = entier(l.length);
    const lettre = 'abcdefghijklmnopqrstuvwxyz'[entier(26)];
    const j = Math.min(l.length - 2, i);
    [() => l.splice(i, 1), () => l.splice(i, 0, lettre), () => l.splice(i, 1, lettre),
      () => l.splice(j, 2, l[j + 1], l[j])][entier(4)]();
    return l.join('');
  };
  let bons = 0;
  let resultats = 0;
  for (let n = 0; n < 1000;) {
    const o = CATALOGUE[entier(CATALOGUE.length)];
    const mots = o.titre.split(/\s+/);
    const longs = mots.map((m, i) => [m, i]).filter(([m]) => m.length >= 5);
    if (longs.length === 0) {
      continue;
    }
    const [mot, i] = longs[entier(longs.length)];
    mots[i] = fauter(mot);
    n += 1;
    const r = chercher(index, mots.join(' ')).trouves;
    bons += r.has(o.id) ? 1 : 0;
    resultats += r.size;
  }
  assert.ok(bons >= 970, `${bons} titres retrouvés sur 1000`);
  assert.ok(resultats / 1000 < 2, `${resultats / 1000} résultats en moyenne`);
});

test('un mot que le catalogue ne connaît pas est laissé de côté, et c’est dit ; seul, il ne trouve rien', () => {
  const r = chercher(index, 'parasite kubrick');
  assert.deepEqual([...r.trouves], ['parasite']);
  assert.deepEqual(r.mots.map((m) => [m.mot, m.sens]), [['parasite', 'juste'], ['kubrick', 'absent']]);
  assert.equal(direLaRecherche(r), 'Rien au catalogue pour « kubrick ».');
  for (const absent of ['zzzz', 'titanic', 'interstellar', 'casablanca']) {
    assert.deepEqual(trouves(absent), [], absent);
  }
  // Deux mots connus, mais aucune œuvre qui les ait tous les deux.
  const deux = chercher(index, 'parasite kurosawa');
  assert.equal(deux.trouves.size, 0);
  assert.equal(direLaRecherche(deux), 'Aucune œuvre n’a tous ces mots à la fois.');
});

test('à défaut du titre et des noms, un mot du résumé suffit, et c’est dit', () => {
  const r = chercher(index, 'bicyclette usine');
  assert.equal(r.trouves.size, 0);
  const usine = chercher(index, 'usine');
  assert.ok(usine.trouves.has('temps-modernes'));
  assert.equal(usine.mots[0].sens, 'resume');
  assert.equal(direLaRecherche(usine), '« usine » : trouvé dans le résumé.');
  // Mais un titre absent ne se rabat pas sur les mots banals d'un résumé.
  const absent = chercher(index, 'le grand bleu');
  assert.equal(absent.trouves.size, 0);
  assert.equal(direLaRecherche(absent), 'Rien au catalogue pour « grand » ni « bleu ».');
});

test('ce que la page dit de la recherche : la correction, les années comprises, rien quand tout va de soi', () => {
  assert.equal(direLaRecherche(chercher(index, 'parasite')), '');
  assert.equal(direLaRecherche(chercher(index, '')), '');
  assert.equal(direLaRecherche(chercher(index, 'kurosava')), '« kurosava » : compris « Kurosawa ».');
  assert.equal(direLaRecherche(chercher(index, 'années 50')), '« années 50 » : de 1950 à 1959.');
  assert.equal(direLaRecherche(chercher(index, 'parasyte kubrick lumet')),
    '« parasyte » : compris « Parasite ». Rien au catalogue pour « kubrick » ni « lumet ».');
});

test('une recherche vide ne filtre rien ; une recherche énorme est coupée et reste rapide', () => {
  for (const vide of ['', '   ', '« »']) {
    assert.equal(chercher(index, vide).trouves, null, JSON.stringify(vide));
  }
  const debut = process.hrtime.bigint();
  for (const enorme of ['kurosawa'.repeat(5000), 'kurosava '.repeat(5000), '\u0301'.repeat(50000), '侍'.repeat(20000)]) {
    assert.doesNotThrow(() => chercher(index, enorme));
  }
  assert.ok(Number(process.hrtime.bigint() - debut) / 1e6 < 1000, 'moins d’une seconde pour les quatre');
  assert.ok(LONGUEUR_DE_RECHERCHE <= 120);
  for (const pasUnTexte of [null, undefined, 42, {}]) {
    assert.throws(() => chercher(index, pasUnTexte), TypeError);
  }
});

test('le texte cherché se nettoie à un seul endroit : ni commande, ni direction forcée, ni longueur sans borne', () => {
  const cas = [
    ['a\tb', 'a b'], ['a\r\nb', 'a b'], ['  bong   joon ', 'bong joon'], ['a\u2028b', 'a b'], ['a\u0000b', 'ab'],
    ['a\u001b[31mb', 'a[31mb'], ['a\u0085\u009fb', 'ab'], ['abc\u202Edef', 'abcdef'], ['\u2066abc\u2069', 'abc'],
    ['\u200Eabc\u200F\u061C', 'abc'], ['a\uFEFFb\u200B', 'ab'], ['a\uD800b\uDC00', 'ab'], ['a\uFFFEb', 'ab'],
    ['a\u{E0041}b', 'ab'], ['e\u0301te\u0301', 'été'], [`e${'\u0323'.repeat(50)}`, 'ẹ\u0323\u0323\u0323\u0323'],
    ['\t\u0000 ', ''], ['\u200D\uFE0F\u0301', ''], ['\u2800', ''], ['', ''],
    // Ce qu'on tape vraiment ne change pas : le persan et ses antiliants, un émoji composé, une ponctuation.
    ['می\u200Cخواهم', 'می\u200Cخواهم'], ['👩🏽\u200D🚀', '👩🏽\u200D🚀'], ['7 samouraïs !', '7 samouraïs !'], ['?', '?'],
  ];
  for (const [brut, net] of cas) {
    assert.equal(nettoyerRecherche(brut), net, JSON.stringify(brut));
    assert.equal(nettoyerRecherche(net), net, `une seconde fois : ${JSON.stringify(net)}`);
  }
  for (const enorme of ['x'.repeat(500000), '😀'.repeat(250000), 'ab '.repeat(200000)]) {
    const net = nettoyerRecherche(enorme);
    assert.ok(net !== '' && Array.from(net).length <= LONGUEUR_DE_RECHERCHE, `${net.length} caractères`);
    assert.doesNotMatch(net, /\p{Cs}/u, 'aucun caractère coupé en deux');
  }
});
