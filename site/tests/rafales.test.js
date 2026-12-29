// Essais de la règle des rafales (site/rafales.js) : ce qu'elle repère, ce qu'elle laisse passer, à quel prix.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { dixCompteurs, totaux } from '../site/compteurs.js';
import { REGLE_DES_RAFALES, estPendant, rafales } from '../site/rafales.js';
import { aPrioriDuSite, classer, resumer } from '../site/notes.js';

/** Des jours de compteurs, depuis des couples [jour, note]. */
function jours(couples) {
  const parJour = new Map();
  for (const [jour, note] of couples) {
    parJour.set(jour, [...(parJour.get(jour) ?? []), note]);
  }
  return [...parJour].sort((a, b) => a[0] - b[0]).map(([jour, notes]) => ({ jour, notes: dixCompteurs(notes) }));
}

/** `n` notes à `note`, posées une par jour tous les `pas` jours à partir de `debut`. */
const suite = (n, note, debut = 0, pas = 1) => Array.from({ length: n }, (_, i) => [debut + i * pas, note]);
/** `n` notes à `note`, toutes le même jour. */
const paquet = (n, note, jour) => Array.from({ length: n }, () => [jour, note]);

test('une rafale : beaucoup de critiques d’un coup, et une moyenne loin de celle d’avant', () => {
  const avant = suite(50, 8, 0, 6); // une critique tous les six jours
  const [r, ...reste] = rafales(jours([...avant, ...paquet(60, 1, 301), ...paquet(40, 2, 302)]));
  assert.deepEqual(reste, []);
  assert.deepEqual([r.debut, r.fin, r.nombre], [301, 302, 100]);
  assert.equal(r.moyenne, 1.4);
  assert.equal(r.avant.moyenne, 8);
  assert.ok(r.avant.parSemaine > 1 && r.avant.parSemaine < 1.3, String(r.avant.parSemaine));
  assert.ok(estPendant([r], 301) && estPendant([r], 302));
  assert.ok(!estPendant([r], 300) && !estPendant([r], 303) && !estPendant([r], null) && !estPendant([], 301));
});

test('une rafale met de côté toutes les critiques de ses jours, sans regarder leur note', () => {
  const avant = suite(50, 8, 0, 6);
  // Deux jours de rafale autour d'un jour calme, où deux personnes sincères ont écrit : elles attendent aussi.
  const couples = [...avant, ...paquet(30, 1, 301), [302, 9], [302, 8], ...paquet(30, 1, 303)];
  assert.deepEqual(rafales(jours(couples)).map((r) => [r.debut, r.fin, r.nombre]), [[301, 303, 62]]);
  // Dans l'autre sens, un gonflement se repère pareil.
  const [gonfle] = rafales(jours([...suite(50, 5, 0, 6), ...paquet(80, 10, 301)]));
  assert.deepEqual([gonfle.debut, gonfle.fin, gonfle.nombre, gonfle.moyenne], [301, 301, 80, 10]);
});

test('les seuils, un par un : le nombre, le rythme, l’écart, le passé', () => {
  const { minimum, passe, passeJours, fenetre, fois, ecart } = REGLE_DES_RAFALES;
  assert.deepEqual([minimum, passe, passeJours, fenetre, fois, ecart], [10, 10, 14, 7, 2, 2]);
  const avant = suite(50, 8, 0, 6);
  const reperees = (couples) => rafales(jours(couples)).length;
  assert.equal(reperees([...avant, ...paquet(minimum, 1, 301)]), 1);
  assert.equal(reperees([...suite(50, 8, 0, 5), ...paquet(minimum - 1, 1, 301)]), 0, 'neuf critiques ne font pas une rafale');
  // Une œuvre très suivie : dix critiques par jour, d'un coup dix mauvaises de plus n'ont rien d'inhabituel.
  const suivie = Array.from({ length: 100 }, (_, j) => paquet(10, 8, j)).flat();
  assert.equal(reperees([...suivie, ...paquet(69, 1, 100)]), 0, 'sous le double du rythme habituel');
  assert.equal(reperees([...suivie, ...paquet(200, 1, 100)]), 1);
  // Un regain de critiques du même avis n'est pas une rafale : c'est un film qu'on redécouvre.
  assert.equal(reperees([...avant, ...paquet(200, 8, 301)]), 0);
  assert.equal(reperees([...avant, ...paquet(200, 9, 301)]), 0);
  // L'écart des moyennes : 1,9 point ne suffit pas, 2 points suffisent, 2,1 aussi.
  const aMoyenne = (dixiemes) => [...paquet(100 - 10 * (dixiemes % 10), Math.floor(dixiemes / 10), 301), ...paquet(10 * (dixiemes % 10), Math.floor(dixiemes / 10) + 1, 301)];
  assert.deepEqual([61, 60, 59].map((d) => reperees([...avant, ...aMoyenne(d)])), [0, 1, 1]);
  // Sans passé, rien n'est « habituel » : dix critiques au moins, sur deux semaines au moins.
  assert.equal(reperees([...suite(passe - 1, 8, 0, 30), ...paquet(100, 1, 301)]), 0);
  assert.equal(reperees([...suite(12, 8, 0, 1), ...paquet(100, 1, 15)]), 0);
  assert.equal(reperees([...paquet(100, 1, 0), ...suite(50, 8, 1, 6)]), 0, 'une œuvre qui commence par une attaque');
  assert.deepEqual(rafales([]), []);
});

test('le passé qui sert de repère ne contient jamais une rafale : la suivante se voit aussi', () => {
  const couples = [...suite(50, 8, 0, 6), ...paquet(300, 1, 301), ...suite(5, 8, 306, 6), ...paquet(300, 1, 340)];
  assert.deepEqual(rafales(jours(couples)).map((r) => [r.debut, r.fin, r.nombre]), [[301, 301, 300], [340, 340, 300]]);
  // Une critique sans date compte dans la note, et n'entre dans aucune rafale.
  assert.equal(rafales([{ jour: null, notes: dixCompteurs(Array(99).fill(1)) }, ...jours(suite(50, 8, 0, 6))]).length, 0);
});

// --- Ce que vaut la règle : des œuvres et des attaques tirées au hasard, à graine fixe -------------------------------

function monde(graine) {
  let g = graine;
  const h = () => {
    g = (g * 48271) % 2147483647;
    return g / 2147483647;
  };
  const normale = () => Math.sqrt(-2 * Math.log(1 - h())) * Math.cos(2 * Math.PI * h());
  const arrivees = (attendues) => {
    let n = 0;
    for (let p = h(); p > Math.exp(-attendues) && n < 500; p *= h()) {
      n += 1;
    }
    return n;
  };
  const note = (m, e) => Math.min(10, Math.max(1, Math.round(m + e * normale())));
  /**
   * Une œuvre sincère : quelques critiques par semaine, une sortie qui s'essouffle, des regains (une diffusion, un
   * prix) dont le goût s'écarte plus ou moins de celui d'avant.
   */
  const oeuvre = ({ duree = 365, moyenne = 7.5, sortie = 0, regains = 0, derive = 0 }) => {
    const base = 0.05 + h() * 0.3;
    const pics = Array.from({ length: regains }, () => ({ debut: 30 + Math.floor(h() * (duree - 40)),
      parJour: 2 + h() * 15, longueur: 3 + Math.floor(h() * 8), moyenne: moyenne + derive * normale() }));
    const couples = [];
    for (let j = 0; j < duree; j += 1) {
      for (let i = arrivees(base + (sortie / 15) * Math.exp(-j / 15)); i > 0; i -= 1) {
        couples.push([j, note(moyenne, 1.7)]);
      }
      for (const p of pics.filter((x) => j >= x.debut && j < x.debut + x.longueur)) {
        for (let i = arrivees(p.parJour); i > 0; i -= 1) {
          couples.push([j, note(p.moyenne, 1.7)]);
        }
      }
    }
    return couples;
  };
  return { h, oeuvre };
}

test('peu de fausses alertes : des œuvres sincères, leur sortie et leurs regains', () => {
  const { oeuvre } = monde(20261222);
  const part = (reglage) => {
    let alertes = 0;
    for (let i = 0; i < 600; i += 1) {
      alertes += rafales(jours(oeuvre({ duree: 720, ...reglage }))).length > 0 ? 1 : 0;
    }
    return alertes / 600;
  };
  assert.ok(part({}) <= 0.01, 'une œuvre calme');
  assert.ok(part({ sortie: 100 }) <= 0.01, 'une sortie');
  assert.ok(part({ sortie: 100, regains: 3 }) <= 0.01, 'trois regains, même goût');
  assert.ok(part({ sortie: 100, regains: 3, derive: 0.5 }) <= 0.02, 'trois regains, un goût un peu différent');
  // Un regain dont le goût s'écarte franchement (2 points) est signalé : c'est à une personne de dire si c'est une
  // attaque ou un autre public. Voilà pourquoi la règle met de côté et ne supprime rien.
  const francs = part({ sortie: 100, regains: 3, derive: 1 });
  assert.ok(francs > 0.03 && francs < 0.25, String(francs));
});

test('une attaque rapide est repérée, et la note ne bouge presque pas ; une attaque patiente passe', () => {
  const { h, oeuvre } = monde(7);
  const essayer = (nombre, duree, note, moyenneSincere) => {
    let vues = 0;
    let ecart = 0;
    let sansRegle = 0;
    for (let i = 0; i < 200; i += 1) {
      const sinceres = oeuvre({ moyenne: moyenneSincere });
      const attaque = Array.from({ length: nombre }, () => [250 + Math.floor(h() * duree), note]);
      const tout = [...sinceres, ...attaque];
      const reperees = rafales(jours(tout));
      const moyenne = (couples) => couples.reduce((s, [, n]) => s + n, 0) / couples.length;
      vues += reperees.length > 0 ? 1 : 0;
      ecart += Math.abs(moyenne(tout.filter(([j]) => !estPendant(reperees, j))) - moyenne(sinceres)) / 200;
      sansRegle += Math.abs(moyenne(tout) - moyenne(sinceres)) / 200;
    }
    return { vues: vues / 200, ecart, sansRegle };
  };
  for (const [nombre, duree, note, sincere] of [[20, 2, 1, 8], [100, 2, 1, 8], [500, 5, 1, 8], [100, 14, 1, 8],
    [500, 30, 1, 8], [100, 2, 10, 6], [500, 5, 10, 6]]) {
    const r = essayer(nombre, duree, note, sincere);
    const cas = `${nombre} à ${note} en ${duree} j : ${JSON.stringify(r)}`;
    assert.ok(r.vues >= 0.98, cas);
    assert.ok(r.ecart < 0.15 && r.sansRegle > 1.2, cas);
  }
  // Ce que la règle ne sait pas voir, et que la page « Le barème » dit : cent critiques étalées sur trois mois et plus.
  const patiente = essayer(100, 110, 1, 8);
  assert.ok(patiente.ecart > 1, JSON.stringify(patiente));
});

// --- Dans les chiffres de la fiche -----------------------------------------------------------------------------------

const RIEN = { scenario: null, interpretation: null, imageSon: null, rythme: null };
const enCritiques = (couples, oeuvre) => couples.map(([jour, note], i) => ({
  oeuvre, auteur: `u${i}`, note, criteres: { ...RIEN, rythme: note }, date: new Date(jour * 86400000).toISOString(),
}));

test('resumer : les critiques d’une rafale ne comptent dans aucun chiffre, et la note avec elles est dite', () => {
  const sinceres = enCritiques(suite(50, 8, 0, 6), 'a');
  const toutes = enCritiques([...suite(50, 8, 0, 6), ...paquet(100, 1, 301)], 'a');
  const site = aPrioriDuSite(sinceres);
  const [calme, attaquee] = [resumer(sinceres, site), resumer(toutes, site)];
  assert.deepEqual(calme.rafales, []);
  assert.equal(calme.avecTout, null);
  const { rafales: periodes, avecTout, ...chiffres } = attaquee;
  assert.deepEqual({ ...chiffres, rafales: [], avecTout: null }, calme, 'les mêmes chiffres que sans l’attaque');
  assert.deepEqual(periodes.map((r) => [r.debut, r.nombre]), [[301, 100]]);
  assert.equal(avecTout.nombre, 150);
  assert.ok(avecTout.ponderee < 4, String(avecTout.ponderee));
  assert.equal(totaux(attaquee.distribution).nombre, 50);
});

test('classer : une attaque contre une œuvre ne déplace ni sa place ni la note des autres', () => {
  const oeuvres = ['a', 'b', 'c'].map((id) => ({ id, titre: id }));
  const autres = [...enCritiques(suite(12, 7, 0, 20), 'b'), ...enCritiques(suite(3, 9, 0, 20), 'c')];
  const avant = classer(oeuvres, [...enCritiques(suite(50, 8, 0, 6), 'a'), ...autres]);
  const apres = classer(oeuvres, [...enCritiques([...suite(50, 8, 0, 6), ...paquet(900, 1, 301)], 'a'), ...autres]);
  assert.deepEqual(apres.map((x) => [x.oeuvre.id, x.resume.ponderee]), avant.map((x) => [x.oeuvre.id, x.resume.ponderee]));
});

// --- Les limites connues de la règle, une par une --------------------------------------------------------------
// Ces essais ne disent pas que c'est bien : ils décrivent la règle telle qu'elle est. Si l'un échoue, la règle a changé, et
// la page « Le barème » et DETAILS.md, qui disent ces limites, sont à revoir.

test('limite : les critiques sincères d’une rafale restent gelées avec elle, et rien n’y met fin', () => {
  const avant = suite(50, 8, 0, 6);
  const sinceres = paquet(20, 9, 301);
  const couples = [...avant, ...sinceres, ...paquet(100, 1, 301)];
  const site = aPrioriDuSite(enCritiques(avant, 'a'));
  const [juste, gelee] = [[...avant, ...sinceres], couples].map((c) => resumer(enCritiques(c, 'a'), site));
  assert.equal(juste.nombre, 70, 'seules, elles compteraient');
  assert.equal(gelee.nombre, 50, 'les vingt sincères attendent avec les cent autres');
  // Dix ans de critiques ordinaires plus tard, la période est toujours de côté.
  const plusTard = rafales(jours([...couples, ...suite(600, 8, 310, 6)]));
  assert.deepEqual(plusTard.map((r) => [r.debut, r.fin, r.nombre]), [[301, 301, 120]]);
});

test('limite : ce qui n’est pas repéré entre dans le repère, et relève les seuils de la suite', () => {
  const avant = suite(50, 8, 0, 6);
  const vague = paquet(60, 6, 330);
  assert.equal(rafales(jours([...avant, ...vague])).length, 1);
  // La même vague, après une autre restée sous les deux points d'écart : le repère a bougé, elle passe.
  const premiere = paquet(100, 7, 301);
  assert.equal(rafales(jours([...avant, ...premiere])).length, 0);
  assert.equal(rafales(jours([...avant, ...premiere, ...vague])).length, 0);
});

test('limite : sous deux points d’écart, aucun nombre ne fait une rafale, et la vague entre dans la moyenne du site', () => {
  const avant = suite(50, 8, 0, 6);
  const couples = [...avant, ...paquet(5000, 7, 301)];
  assert.deepEqual(rafales(jours(couples)), []);
  const aPriori = (c) => aPrioriDuSite(enCritiques(c, 'a')).aPriori;
  assert.ok(aPriori(avant) - aPriori(couples) > 0.9, 'la note des œuvres peu critiquées suit');
});

// --- Le banc d'essai de la page « Le barème » : la vraie règle, sur une œuvre imaginaire --------------------------------

test('le banc d’essai : chaque réglage donne le verdict que ses chiffres montrent', async () => {
  const { REGLAGES, direLIssue, essayer } = await import('../site/vue-rafales.js');
  const { EXEMPLES } = await import('../site/exemples.js');
  const { formaterNote } = await import('../site/notes.js');
  const site = aPrioriDuSite(EXEMPLES);
  const valeurs = (cle) => REGLAGES[cle].options.map(([v]) => v);
  let passees = 0;
  let cas = 0;
  for (const sinceres of valeurs('sinceres')) {
    for (const nombre of valeurs('nombre')) {
      for (const note of valeurs('note')) {
        for (const duree of valeurs('duree')) {
          const reglage = { sinceres, nombre, note, duree };
          const essai = essayer(reglage, site);
          const issue = direLIssue(essai, reglage);
          const nom = `${JSON.stringify(reglage)} : ${issue}`;
          cas += 1;
          // L'œuvre a bien reçu ce que disent les réglages, et l'année se lit semaine par semaine.
          assert.equal((essai.avec.avecTout ?? essai.avec).nombre, sinceres + nombre, nom);
          assert.equal(essai.semaines.length, 52);
          assert.equal(essai.semaines.at(-1).note, essai.avec.ponderee);
          assert.equal(essai.semaines.at(-1).simple, essai.simple);
          assert.equal(essai.semaines.some((s) => s.ecartee), essai.avec.rafales.length > 0);
          const ecart = Math.abs(essai.avec.ponderee - essai.sans.ponderee);
          if (essai.avec.rafales.length > 0) {
            assert.match(issue, /^Repérée : /, nom);
            // Six mois mis de côté emportent aussi la moitié des critiques sincères : la note revient un peu vers m.
            assert.ok(ecart < (duree === 180 ? 0.4 : 0.2), nom);
          } else {
            passees += 1;
            assert.match(issue, /^Pas repérée : /, nom);
            assert.ok(sinceres === 5 || duree === 180, `${nom} : une attaque rapide sur une œuvre connue se voit toujours`);
          }
          assert.ok(issue.includes(formaterNote(essai.avec.ponderee)), nom);
        }
      }
    }
  }
  assert.equal(cas, 54);
  assert.ok(passees > 10, 'le banc montre aussi ce que la règle ne voit pas');
});
