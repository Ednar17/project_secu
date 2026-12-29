// Essais de la recherche sur l'index du serveur (serveur/catalogue.js) : elle rend, dans le même ordre, ce que rendrait la règle
// appliquée à chaque œuvre une par une ; et son coût, compté en opérations et non en temps, ne suit pas la taille du catalogue.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { MOTS_CHERCHES, PAR_PAGE, enMemoire, plafondDOperations } from '../serveur/catalogue.js';
import { MOTS_VIDES, motsDe } from '../site/recherche.js';
import { synthese } from '../site/synthese.js';

const VIDE = { recherche: '', type: '', forme: '', genre: '', pays: '', de: null, a: null, notees: false, tri: 'pertinence', page: 1 };
const SOURCES = ['Q31165', 'Q1822317', 'Q477809'];
const oeuvre = (q, plus = {}) => ({ q: `Q${q}`, type: 'film', formes: [], titre: `Titre ${q}`, original: null, autre: null, annee: 2000,
  fin: null, genres: [], pays: [], par: [], role: 'realisation', minutes: null, saisons: null, episodes: null, imdb: null, tmdb: null,
  trakt: null, langues: 1, scores: [], ...plus });

function hasard(graine) {
  let x = graine;
  return (m) => (x = (x * 48271) % 2147483647) % m;
}

const MOTS = ['the', 'le', 'la', 'lune', 'lunes', 'lunaire', 'nuit', 'nuits', 'love', 'lover', 'war', 'warrior', 'été', 'homme', 'hommes',
  'city', 'citizen', 'kane', 'dark', 'darkness', 'rio', 'rose', '1984', '2001', 'x'];
const NOMS = ['Akira Kurosawa', 'Agnès Varda', 'Lune Rossi', 'Dark Loveday'];

/** Un catalogue tiré au sort, toujours le même, aux mots très inégalement répandus. */
function grand(n, graine = 5) {
  const tirer = hasard(graine);
  const mot = () => MOTS[Math.min(tirer(MOTS.length), tirer(MOTS.length))];
  return Array.from({ length: n }, (_, i) => oeuvre(i + 1, { titre: Array.from({ length: 1 + tirer(4) }, mot).join(' '),
    original: tirer(4) === 0 ? `${mot()} ${mot()}` : null, par: tirer(3) === 0 ? [NOMS[tirer(NOMS.length)]] : [],
    type: tirer(5) === 0 ? 'serie' : 'film', pays: tirer(2) === 0 ? ['France'] : tirer(9) === 0 ? ['Japon'] : [], genres: tirer(3) === 0 ? ['drame'] : [],
    annee: tirer(12) === 0 ? null : 1980 + tirer(45), langues: tirer(60),
    scores: SOURCES.filter(() => tirer(3) === 0).map((par) => ({ note: `${tirer(6)}/5`, par, source: par, methode: null, nombre: null, date: null })) }));
}

/** La règle de la recherche, appliquée à toutes les œuvres une par une (sans la correction des fautes de frappe). */
function naive(oeuvres, demande) {
  const rang = oeuvres.map((o) => o).sort((a, b) => b.langues - a.langues || synthese(b.scores).sources - synthese(a.scores).sources || a.q.slice(1) - b.q.slice(1));
  const mots = motsDe(demande.recherche);
  const utiles = mots.filter((m) => !MOTS_VIDES.has(m));
  const tous = utiles.length === 0 ? mots : utiles;
  const cherches = tous.slice(0, MOTS_CHERCHES);
  const noms = (o) => [o.titre, o.original, o.autre].filter((t) => t !== null);
  const siens = rang.map((o) => new Set([...noms(o), ...o.par].flatMap(motsDe)));
  const connus = new Set(siens.flatMap((s) => [...s]));
  const titre = mots.join(' ');
  const niveaux = rang.map((o, i) => {
    const titres = noms(o).map((t) => motsDe(t).join(' '));
    if (titres.includes(titre)) {
      return 4;
    }
    if (titres.some((t) => t.startsWith(`${titre} `))) {
      return 3;
    }
    return Math.min(...cherches.map((mot, k) => {
      if (siens[i].has(mot) || (/^(?:1[89]|20)[0-9]{2}$/.test(mot) && o.annee === Number(mot))) {
        return 2;
      }
      const enCours = (k === cherches.length - 1 && tous.length <= MOTS_CHERCHES) || !connus.has(mot);
      return enCours && [...siens[i]].some((s) => s.startsWith(mot)) ? 1 : 0;
    }));
  });
  const gardees = rang.map((o, i) => ({ o, niveau: niveaux[i], i })).filter(({ o, niveau }) => niveau > 0
    && (!demande.type || o.type === demande.type) && (!demande.pays || o.pays.includes(demande.pays)) && (!demande.genre || o.genres.includes(demande.genre))
    && (demande.de === null || (o.annee ?? 0) >= demande.de) && (demande.a === null || (o.annee !== null && o.annee <= demande.a))
    && (!demande.notees || synthese(o.scores).note !== null));
  return demande.tri === 'pertinence' ? gardees.sort((a, b) => b.niveau - a.niveau || a.i - b.i).map(({ o }) => o.q) : gardees.map(({ o }) => o.q).sort();
}

async function toutes(catalogue, demande) {
  const lues = [];
  for (let page = 1, pages = 1; page <= pages; page += 1) {
    const r = await catalogue.lister({ ...demande, page });
    pages = r.pages;
    lues.push(...r.oeuvres.map((o) => o.q));
    assert.ok(r.oeuvres.length <= PAR_PAGE);
    assert.equal(r.total <= PAR_PAGE * pages, true);
  }
  return lues;
}

test('la recherche rend ce que rendrait la règle appliquée à chaque œuvre, dans le même ordre', async () => {
  for (const n of [40, 1300]) {
    const oeuvres = grand(n);
    const c = enMemoire(oeuvres, { cetteAnnee: 2100 });
    for (const recherche of ['lune', 'l', 'the', 'the l', 'le la', 'dark', 'dark lune', 'love lu', 'lov lune', 'war 2001', '1984', '2001 1984',
      'kurosawa', 'akira kur', 'citizen kane', 'x', 'été nuit homme city dark love', 'la nuit', 'the dark city love rose rio war lun']) {
      for (const plus of [{}, { type: 'serie' }, { pays: 'France', genre: 'drame' }, { de: 1990, a: 2012, notees: true }, { pays: 'Japon', tri: 'titre' }]) {
        const demande = { ...VIDE, recherche, ...plus };
        if (naive(oeuvres, { ...VIDE, recherche }).length === 0) {
          continue; // Aucune œuvre n'a tous ces mots : le serveur en relit un, ce que disent les essais suivants.
        }
        const lues = await toutes(c, demande);
        assert.deepEqual(demande.tri === 'pertinence' ? lues : lues.sort(), naive(oeuvres, demande), `${n} ${recherche} ${JSON.stringify(plus)}`);
      }
    }
  }
});

test('un titre se trouve comme on le tape : espaces, nombres, un mot faux qui existe ailleurs, un mot de trop', async () => {
  const c = enMemoire([
    oeuvre(1, { titre: 'La Guerre des étoiles', original: 'Star Wars', langues: 50 }), oeuvre(2, { titre: 'WALL-E', langues: 40 }),
    oeuvre(3, { titre: 'Fleabag', type: 'serie', langues: 30 }), oeuvre(4, { titre: 'Les Sept Samouraïs', original: '七人の侍', autre: 'Seven Samurai', langues: 45 }),
    oeuvre(5, { titre: 'Rocky IV', langues: 20 }), oeuvre(6, { titre: 'Harry Potter à l’école des sorciers', langues: 60 }),
    oeuvre(7, { titre: 'Un silence', par: ['Jean Poter'], langues: 2 }), oeuvre(8, { titre: 'Botanique', langues: 3 }),
    oeuvre(9, { titre: 'La La Land', langues: 41 }), oeuvre(10, { titre: 'Spider-Man', langues: 55 }), oeuvre(11, { titre: 'Italian Spiderman', langues: 1 }),
    oeuvre(12, { titre: 'Jurassic Park', langues: 58 }), oeuvre(13, { titre: 'Au parc', langues: 1 }), oeuvre(14, { titre: 'Kurosawa le barbare', langues: 1 })]);
  const lire = async (recherche) => {
    const r = await c.lister({ ...VIDE, recherche });
    return [r.oeuvres.map((o) => o.q).join(' '), r.corrections.map(({ tape, lu }) => `${tape} > ${lu}`).join(', '), r.absents.join(' ')];
  };
  for (const [recherche, ...attendu] of [
    ['starwars', 'Q1', 'starwars > star wars', ''],
    ['walle', 'Q2', 'walle > wall e', ''],
    ['lalaland', 'Q9', 'lalaland > la la land', ''],
    ['flea bag', 'Q3', 'flea bag > fleabag', ''],
    ['7 samouraïs', 'Q4', '7 > sept', ''],
    ['7 samurai', 'Q4', '7 > sept', ''],
    ['rocky 4', 'Q5', '4 > iv', ''],
    ['harry poter', 'Q6', 'poter > potter', ''],
    ['jurassic parc', 'Q12', 'parc > park', ''],
    // Le mot est connu : rien à dire, mais le titre qui s'écrit avec une espace vient aussi, à sa place.
    ['spiderman', 'Q10 Q11', '', ''],
    // Un mot qui ne va avec aucun autre se laisse de côté, plutôt que de ne rien montrer.
    ['fleabag barbare', 'Q3', '', 'barbare'],
    // Deux fautes, dont la première lettre : ce n'est plus une faute de frappe.
    ['titanique', '', '', 'titanique'],
  ]) {
    assert.deepEqual(await lire(recherche), attendu, recherche);
  }
});

test('six mots au plus : les suivants ne se cherchent pas, et la réponse le dit', async () => {
  assert.equal(MOTS_CHERCHES, 6);
  const c = enMemoire([oeuvre(1, { titre: 'un film aux mots nombreux bien alignés ici dessous encore' }), oeuvre(2, { titre: 'film mots nombreux bien alignés ici' })]);
  const r = await c.lister({ ...VIDE, recherche: 'film mots nombreux bien alignés ici introuvable' });
  assert.deepEqual([r.oeuvres.map((o) => o.q), r.coupee, r.absents], [['Q2', 'Q1'], true, []]);
  assert.equal((await c.lister({ ...VIDE, recherche: 'film mots nombreux bien alignés ici' })).coupee, false);
});

test('un mot rare coûte ce qu’il a de réponses : dix fois plus d’œuvres autour ne changent rien', async () => {
  const cout = async (n) => {
    const oeuvres = [...grand(n), ...Array.from({ length: 30 }, (_, i) => oeuvre(n + 1 + i, { titre: `Zanzibar ${i}`, langues: i }))];
    const c = enMemoire(oeuvres);
    const r = await c.lister({ ...VIDE, recherche: 'zanzibar' });
    assert.equal(r.total, 30);
    return c.cout.operations;
  };
  const [petit, dixFois] = [await cout(2000), await cout(20_000)];
  assert.ok(dixFois <= petit + 60, `${petit} opérations, puis ${dixFois}`);
  assert.ok(dixFois < 1000, String(dixFois));
});

test('aucune demande ne dépasse le plafond annoncé, et le plafond suit un trente-deuxième du catalogue', async () => {
  const pires = ['the le la l', 'l', 't', '1984 1985 1986 1987 1988 1989', '1984 1985 1986 1987 1988 1', 'the lune nuit love dark w', 'lunee nuitt lovee warior darkk citizn',
    'lunee nuitt lovee warior darkk citizn homem rosse', 'a b c d e f g h i j k l', 'kurosawa varda rossi loveday kane citizen',
    'kurosawa varda lunaire darkness citizen warrior', 'lunewars', 'dar kness'];
  const filtres = [{}, { type: 'film' }, { type: 'film', genre: 'drame', pays: 'France', de: 1981, a: 2023, notees: true }];
  for (const n of [3200, 12_800]) {
    const c = enMemoire(grand(n));
    let pire = 0;
    for (const recherche of ['', ...pires]) {
      for (const filtre of filtres) {
        for (const tri of ['pertinence', 'connues', 'note', 'recentes', 'titre'].filter((t) => recherche !== '' || t !== 'pertinence')) {
          for (const page of [1, 40]) {
            await c.lister({ ...VIDE, recherche, ...filtre, tri, page });
            pire = Math.max(pire, c.cout.operations);
          }
        }
      }
    }
    assert.ok(pire <= plafondDOperations(n), `${n} œuvres : ${pire} opérations, plafond ${plafondDOperations(n)}`);
  }
  const parOeuvre = (plafondDOperations(5_000_000) - plafondDOperations(500_000)) / 4_500_000;
  assert.ok(parOeuvre <= 3, `${parOeuvre} opérations de plus par œuvre de plus, au pire du pire`);
});

test('une liste sans filtre ni recherche ne parcourt rien, à la première page comme à la dernière', async () => {
  const c = enMemoire(grand(6400));
  for (const tri of ['connues', 'note', 'recentes', 'titre']) {
    for (const page of [1, 200]) {
      await c.lister({ ...VIDE, tri, page });
      assert.ok(c.cout.operations <= PAR_PAGE, `${tri}, page ${page} : ${c.cout.operations}`);
      assert.ok(c.cout.lues <= PAR_PAGE);
    }
  }
});

test('une faute de frappe : un nombre borné de lectures et de comparaisons, et le mot juste quand il existe', async () => {
  // Un vocabulaire où les mêmes trois lettres reviennent partout : sans borne, chaque faute relirait tout.
  const tirer = hasard(9);
  const syllabes = ['ma', 'ra', 'na', 'ta', 'ka', 'sa', 'la'];
  const oeuvres = Array.from({ length: 30_000 }, (_, i) => oeuvre(i + 1, { titre: Array.from({ length: 5 }, () => syllabes[tirer(7)]).join('') }));
  const c = enMemoire([...oeuvres, oeuvre(40_000, { titre: 'Kurosawa', langues: 3 })]);
  const r = await c.lister({ ...VIDE, recherche: 'kurozawa' });
  assert.deepEqual([r.oeuvres[0].q, r.corrections], ['Q40000', [{ tape: 'kurozawa', lu: 'kurosawa' }]]);
  await c.lister({ ...VIDE, recherche: 'maranatakb' });
  assert.ok(c.cout.comparees <= 64, String(c.cout.comparees));
  assert.ok(c.cout.operations <= plafondDOperations(30_001), String(c.cout.operations));
});
