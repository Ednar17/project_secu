// Essais du calcul des notes (site/notes.js) : node --test tests/
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { dixCompteurs } from '../site/compteurs.js';
import * as notes from '../site/notes.js';

const {
  CRITERES, LONGUEUR_MAX, LONGUEUR_MIN, NOTE_NEUTRE, POIDS_A_PRIORI, aPorteeDeLaTete, aPrioriDuSite, chancesDevant,
  classer, dedoublonner, demiFourchetteAttendue, departager, direLAvance, direLeDesaccord, direLesChances, entierDepuisSaisie, estUnEcart,
  fiabilite, formaterNote, habitudes, pourEtContre, rangsAffiches, resumer, selonLAvancement,
} = notes;

// Ces calculs partent de dix compteurs ; un essai se lit mieux avec des notes.
const [desaccord, desaccordPondere, fourchetteDeLaNote, moyenne, moyennePonderee] = [
  'desaccord', 'desaccordPondere', 'fourchetteDeLaNote', 'moyenne', 'moyennePonderee',
].map((nom) => (liste, ...reste) => notes[nom](dixCompteurs(liste), ...reste));

// Les règles d'une critique (estNote, longueur, normaliserTexte, validerCritique) sont essayées dans
// tests/regles.test.js, avec leur module.

function critique(oeuvre, auteur, note, date = '2026-12-01T10:00:00Z', criteres = {}) {
  return {
    oeuvre, auteur, note, date,
    criteres: { scenario: null, interpretation: null, imageSon: null, rythme: null, ...criteres },
  };
}

test('les constantes de l’échelle', () => {
  assert.equal(NOTE_NEUTRE, 5.5);
  assert.equal(POIDS_A_PRIORI, 5);
  assert.equal(LONGUEUR_MIN, 200);
  assert.equal(LONGUEUR_MAX, 5000);
  assert.deepEqual(CRITERES.map((c) => c.cle), ['scenario', 'interpretation', 'imageSon', 'rythme']);
});

test('entierDepuisSaisie : des chiffres seulement', () => {
  assert.equal(entierDepuisSaisie('7'), 7);
  assert.equal(entierDepuisSaisie('10'), 10);
  assert.equal(entierDepuisSaisie('0'), 0);
  for (const s of ['', ' 7', '7 ', '07', '7.0', '7,0', '1e1', '-1', '+1', '0x7', '٧', 'sept']) {
    assert.ok(Number.isNaN(entierDepuisSaisie(s)), JSON.stringify(s));
  }
  assert.ok(Number.isNaN(entierDepuisSaisie(7)));
  assert.ok(Number.isNaN(entierDepuisSaisie(null)));
});

test('zéro critique : rien à moyenner', () => {
  assert.equal(moyenne([]), null);
  assert.equal(desaccord([]), null);
  assert.equal(moyennePonderee([], 6), null);
  assert.equal(aPrioriDuSite([]).aPriori, NOTE_NEUTRE);
  const r = resumer([]);
  assert.equal(r.nombre, 0);
  assert.equal(r.moyenne, null);
  assert.equal(r.desaccord, null);
  assert.equal(r.ponderee, null);
  assert.deepEqual(r.distribution, [0, 0, 0, 0, 0, 0, 0, 0, 0, 0]);
  assert.equal(r.fiabilite.code, 'aucune');
  for (const { cle } of CRITERES) {
    assert.deepEqual(r.criteres[cle], { moyenne: null, nombre: 0, ponderee: null });
  }
});

test('une seule critique : la note pondérée reste près de l’a priori', () => {
  const r = resumer([critique('a', 'u1', 10)], { aPriori: 6 });
  assert.equal(r.nombre, 1);
  assert.equal(r.moyenne, 10);
  assert.equal(r.desaccord, null, 'une critique seule n’est en désaccord avec personne');
  // (5 × 6 + 10) / (5 + 1)
  assert.equal(r.ponderee, 40 / 6);
  assert.ok(r.ponderee > 6 && r.ponderee < 10);
  assert.equal(r.fiabilite.code, 'provisoire');
  assert.deepEqual(r.distribution, [0, 0, 0, 0, 0, 0, 0, 0, 0, 1]);
});

test('desaccord : de combien de points deux critiques prises au hasard s’écartent', () => {
  assert.equal(desaccord([7]), null);
  assert.equal(desaccord([9, 5]), 4);
  assert.equal(desaccord([8, 8, 8]), 0);
  assert.equal(desaccord([9, 6, 9]), 2);
  // Deux œuvres que leur moyenne confond.
  assert.equal(moyenne([7, 7, 7, 7]), moyenne([10, 10, 4, 4]));
  assert.equal(desaccord([7, 7, 7, 7]), 0);
  assert.equal(desaccord([10, 10, 4, 4]), 4);
  // La définition, paire par paire, sur des tirages : le calcul par les dix compteurs dit la même chose.
  let graine = 7;
  const tirer = () => {
    graine = (graine * 48271) % 2147483647;
    return 1 + (graine % 10);
  };
  for (let essai = 0; essai < 200; essai += 1) {
    const notes = Array.from({ length: 2 + (essai % 12) }, tirer);
    let somme = 0;
    let paires = 0;
    notes.forEach((a, i) => notes.slice(i + 1).forEach((b) => {
      somme += Math.abs(a - b);
      paires += 1;
    }));
    assert.ok(Math.abs(desaccord(notes) - somme / paires) < 1e-9, notes.join(' '));
  }
  // Les mots suivent l'écart affiché : 1,46 s'écrit 1,5, le seuil des avis partagés.
  assert.deepEqual([0, 1.44, 1.46, 2.94, 2.96, 9].map(direLeDesaccord),
    ['avis proches', 'avis proches', 'avis partagés', 'avis partagés', 'avis opposés', 'avis opposés']);
  // Autour de chaque seuil, à la décimale affichée : juste en dessous, à égalité, juste au-dessus.
  assert.deepEqual([1.4, 1.5, 1.6].map(direLeDesaccord), ['avis proches', 'avis partagés', 'avis partagés']);
  assert.deepEqual([2.9, 3, 3.1].map(direLeDesaccord), ['avis partagés', 'avis opposés', 'avis opposés']);
});

test('un critère sépare deux œuvres à partir d’un point d’écart, tel qu’il s’affiche', () => {
  assert.equal(notes.SEUIL_D_ECART, 1);
  assert.deepEqual([[7, 7.9], [7, 8], [7, 8.1]].map(([a, b]) => estUnEcart(a, b)), [false, true, true]);
  // Dans l'autre sens, et là où la virgule d'un ordinateur trébuche (8,1 − 7,1 y vaut un peu moins que 1).
  assert.deepEqual([estUnEcart(8, 7), estUnEcart(8.1, 7.1), estUnEcart(7.14, 8.06)], [true, true, true]);
});

test('l’avance d’une œuvre sur l’autre : juste sous chaque seuil, à égalité, juste au-dessus', () => {
  assert.deepEqual(notes.SEUILS_D_AVANCE, { avantage: 0.65, devant: 0.9 });
  assert.deepEqual([0.5, 0.649, 0.65, 0.651].map(direLAvance), ['proches', 'proches', 'avantage', 'avantage']);
  assert.deepEqual([0.899, 0.9, 0.901, 1].map(direLAvance), ['avantage', 'devant', 'devant', 'devant']);
});

test('desaccordPondere : deux critiques opposées ne passent pas devant quarante qui se partagent', () => {
  const critiques = [critique('duel', 'u1', 10), critique('duel', 'u2', 4)];
  for (let i = 0; i < 40; i += 1) {
    critiques.push(critique('clivante', `u${i}`, i % 2 === 0 ? 10 : 4), critique('calme', `u${i}`, 8));
  }
  const site = aPrioriDuSite(critiques);
  const notes = (id) => critiques.filter((c) => c.oeuvre === id).map((c) => c.note);
  assert.ok(desaccord(notes('duel')) > desaccord(notes('clivante')), 'l’écart brut met le duel devant');
  const [duel, clivante, calme] = ['duel', 'clivante', 'calme'].map((id) => desaccordPondere(notes(id), site.parts));
  assert.ok(clivante > duel && duel > calme, `${clivante} ${duel} ${calme}`);
  assert.equal(desaccordPondere([10], site.parts), null);
  // Beaucoup de critiques : l'avance du site s'efface, il rejoint l'écart brut.
  const beaucoup = Array.from({ length: 4000 }, (_, i) => (i % 2 === 0 ? 10 : 4));
  assert.ok(Math.abs(desaccordPondere(beaucoup, site.parts) - desaccord(beaucoup)) < 0.01);
  assert.throws(() => desaccordPondere([10, 4], [1]), RangeError);
  // La fiche a l'écart brut, qui se recompte ; le tri, l'autre ; sans la répartition du site, pas de tri inventé.
  const r = resumer(critiques.filter((c) => c.oeuvre === 'duel'), site);
  assert.deepEqual([r.desaccord, r.desaccordPondere], [6, duel]);
  assert.equal(resumer(critiques.slice(0, 2)).desaccordPondere, null);
});

test('pourEtContre : face à face, sans les divulgâchis, chaque camp par ceux qui le portent le plus', () => {
  const avec = (auteur, note, pour, contre, autres = {}) => ({ ...critique('a', auteur, note), pour, contre, ...autres });
  const face = pourEtContre([
    avec('u1', 6, 'Une belle image', 'Une histoire mince', { date: '2026-12-01T10:00:00Z' }),
    avec('u2', 9, 'Des acteurs justes', null),
    avec('u3', 9, 'Une fin superbe', 'La fin dit tout', { divulgache: true }),
    avec('u4', 6, null, 'Un rythme inégal', { date: '2026-12-03T10:00:00Z' }),
    avec('u5', 8, null, null),
    avec('u6', 10, 'Un film à part', 'Un peu long'),
  ]);
  const qui = (camp) => camp.points.map((c) => c.auteur);
  assert.deepEqual(qui(face.pour), ['u6', 'u2', 'u1'], 'le pour, des plus enthousiastes aux plus sévères');
  assert.deepEqual(qui(face.contre), ['u4', 'u1', 'u6'], 'le contre, dans l’autre sens ; à égalité, la plus récente');
  // Ce qu'une critique masquée dit reste masqué, mais on sait qu'elle dit quelque chose.
  assert.deepEqual([face.pour.masques, face.contre.masques], [1, 1]);
  // Une seule critique par compte : la plus récente.
  const double = pourEtContre([avec('u1', 6, 'Avant coup', null, { date: '2026-12-01T10:00:00Z' }),
    avec('u1', 8, 'Après coup', null, { date: '2026-12-02T10:00:00Z' })]);
  assert.deepEqual(double.pour.points.map((c) => c.pour), ['Après coup']);
  assert.deepEqual(pourEtContre([]), { pour: { points: [], masques: 0 }, contre: { points: [], masques: 0 } });
  // Une critique d'avant ces deux champs ne casse rien.
  assert.deepEqual(pourEtContre([critique('a', 'u1', 8)]).pour.points, []);
});

test('les calculs refusent ce qui n’est pas dix compteurs, et un a priori hors de l’échelle', () => {
  for (const nom of ['moyenne', 'desaccord', 'moyennePonderee']) {
    // Une liste de notes n'est pas une répartition : la confondre se voit tout de suite.
    for (const faux of [[7, 8], '8', null, Array(10).fill(-1), Array(10).fill(0.5)]) {
      assert.throws(() => notes[nom](faux, 6), RangeError, `${nom} ${JSON.stringify(faux)}`);
    }
  }
  assert.throws(() => moyennePonderee([5], 0), RangeError);
  assert.throws(() => moyennePonderee([5], 6, -1), RangeError);
  assert.throws(() => moyennePonderee([5], NaN), RangeError);
});

test('moyennePonderee : rejoint la moyenne simple quand les critiques s’accumulent', () => {
  const beaucoup = Array(1000).fill(9);
  const p = moyennePonderee(beaucoup, 5);
  assert.ok(Math.abs(p - 9) < 0.03);
  assert.equal(moyennePonderee([7, 9], 5, 0), 8);
});

test('robuste au bourrage : une seule note à 10 ne passe pas devant vingt bonnes notes', () => {
  const oeuvres = [
    { id: 'seule', titre: 'Une seule note' },
    { id: 'reconnue', titre: 'Vingt bonnes critiques' },
    { id: 'tiede', titre: 'Vingt critiques tièdes' },
  ];
  const critiques = [critique('seule', 'u0', 10)];
  for (let i = 0; i < 20; i += 1) {
    critiques.push(critique('reconnue', `u${i + 1}`, i % 2 === 0 ? 8 : 9));
    critiques.push(critique('tiede', `u${i + 1}`, i % 2 === 0 ? 4 : 5));
  }
  // La moyenne simple mettrait la note unique en tête (10 contre 8,5).
  const parMoyenne = [...oeuvres].sort((a, b) => moyenne(critiques.filter((c) => c.oeuvre === b.id).map((c) => c.note))
    - moyenne(critiques.filter((c) => c.oeuvre === a.id).map((c) => c.note)));
  assert.equal(parMoyenne[0].id, 'seule');
  // La note pondérée la tire vers la moyenne du site (270 / 41, environ 6,6) : environ 7,2 contre 8,1.
  const classement = classer(oeuvres, critiques);
  assert.deepEqual(classement.map((x) => x.oeuvre.id), ['reconnue', 'seule', 'tiede']);
  assert.equal(classement[0].resume.fiabilite.code, 'solide');
  assert.equal(classement[1].resume.fiabilite.code, 'provisoire');
  assert.equal(formaterNote(classement[0].resume.ponderee), '8,1');
  assert.equal(formaterNote(classement[1].resume.ponderee), '7,2');
});

test('dedoublonner : une critique par compte et par œuvre, la plus récente', () => {
  const ancienne = critique('a', 'u1', 3, '2026-01-01T00:00:00Z');
  const recente = critique('a', 'u1', 9, '2026-06-01T00:00:00Z');
  const autre = critique('a', 'u2', 5);
  assert.deepEqual(dedoublonner([ancienne, autre, recente]), [autre, recente]);
  assert.deepEqual(dedoublonner([recente, autre, ancienne]), [recente, autre]);
  // À date égale, la dernière reçue l'emporte.
  const bis = critique('a', 'u1', 4, ancienne.date);
  assert.deepEqual(dedoublonner([ancienne, bis]), [bis]);
  // La même personne peut critiquer deux œuvres.
  assert.equal(dedoublonner([critique('a', 'u1', 5), critique('b', 'u1', 5)]).length, 2);
  // Le résumé ne compte qu'une fois un compte qui a écrit deux fois.
  assert.equal(resumer([ancienne, recente]).nombre, 1);
  assert.equal(resumer([ancienne, recente]).moyenne, 9);
});

test('resumer : dans un critère, « pas d’avis » ne compte pas', () => {
  const r = resumer([
    critique('a', 'u1', 8, undefined, { scenario: 9, rythme: 4 }),
    critique('a', 'u2', 6, undefined, { scenario: 7 }),
    critique('a', 'u3', 7),
  ]).criteres;
  assert.deepEqual([r.scenario.moyenne, r.scenario.nombre], [8, 2]);
  assert.deepEqual([r.rythme.moyenne, r.rythme.nombre], [4, 1]);
  assert.deepEqual([r.interpretation.moyenne, r.interpretation.nombre], [null, 0]);
});

test('un critère se pondère comme la note : avec, d’avance, la moyenne du site pour ce critère', () => {
  const critiques = [
    critique('a', 'u1', 5, undefined, { scenario: 10 }),
    critique('b', 'u1', 5, undefined, { scenario: 9, rythme: 4 }),
    critique('b', 'u2', 5, undefined, { scenario: 9 }),
    critique('b', 'u3', 5, undefined, { scenario: 8 }),
    critique('c', 'u1', 5),
  ];
  const site = aPrioriDuSite(critiques);
  // La moyenne d'un critère ne compte que ceux qui l'ont noté ; sans aucun avis, le milieu de l'échelle.
  assert.deepEqual(site.parCritere, { scenario: 9, interpretation: NOTE_NEUTRE, imageSon: NOTE_NEUTRE, rythme: 4 });
  const criteresDe = (id, options = site) => resumer(critiques.filter((c) => c.oeuvre === id), options).criteres;
  assert.equal(criteresDe('a').scenario.ponderee, (5 * 9 + 10) / 6);
  assert.equal(criteresDe('b').scenario.ponderee, (5 * 9 + 26) / 8);
  assert.equal(criteresDe('b').rythme.ponderee, (5 * 4 + 4) / 6);
  assert.equal(criteresDe('a', { ...site, poids: 0 }).scenario.ponderee, 10, 'sans avance, la moyenne simple');
  // Sans avis, rien à ranger ; sans la moyenne du site, on ne sait pas ranger.
  assert.equal(criteresDe('c').scenario.ponderee, null);
  assert.equal(criteresDe('a', {}).scenario.ponderee, null);
  // Le classement donne les mêmes chiffres que la fiche.
  for (const { oeuvre, resume } of classer([{ id: 'a', titre: 'A' }, { id: 'b', titre: 'B' }], critiques)) {
    assert.deepEqual(resume.criteres, criteresDe(oeuvre.id));
  }
});

test('habitudes : combien chaque compte a écrit, et sa note moyenne', () => {
  const h = habitudes([critique('a', 'u1', 9), critique('b', 'u1', 6), critique('a', 'u2', 4),
    critique('b', 'u1', 7, '2026-12-02T10:00:00Z')]);
  assert.deepEqual([...h], [['u1', { nombre: 2, moyenne: 8 }], ['u2', { nombre: 1, moyenne: 4 }]]);
  assert.equal(habitudes([]).size, 0);
});

test('selonLAvancement : ceux qui ont tout vu, ceux qui se sont arrêtés avant', () => {
  const c = (auteur, note, saison) => ({ ...critique('a', auteur, note), saison });
  assert.deepEqual(selonLAvancement([c('u1', 9, 5), c('u2', 10, 5), c('u3', 4, 2)], 5),
    { tout: { nombre: 2, moyenne: 9.5 }, avant: { nombre: 1, moyenne: 4 } });
  // Rien à comparer : un seul groupe, un film, une seule saison.
  assert.equal(selonLAvancement([c('u1', 9, 5)], 5), null);
  assert.equal(selonLAvancement([c('u3', 4, 2)], 5), null);
  assert.equal(selonLAvancement([c('u1', 9, null), c('u2', 4, null)], null), null);
  assert.equal(selonLAvancement([], 5), null);
});

test('fiabilite : les seuils', () => {
  assert.equal(fiabilite(0).code, 'aucune');
  assert.equal(fiabilite(1).code, 'provisoire');
  assert.equal(fiabilite(4).code, 'provisoire');
  assert.equal(fiabilite(5).code, 'a-confirmer');
  assert.equal(fiabilite(19).code, 'a-confirmer');
  assert.equal(fiabilite(20).code, 'solide');
  assert.throws(() => fiabilite(-1), RangeError);
  assert.throws(() => fiabilite(1.5), RangeError);
});

test('classer : les œuvres sans critique à la fin, puis l’ordre des titres', () => {
  const oeuvres = [
    { id: 'z', titre: 'Zèbre' },
    { id: 'e', titre: 'Été' },
    { id: 'b', titre: 'Bleu' },
    { id: 'n', titre: 'Notée' },
  ];
  const classement = classer(oeuvres, [critique('n', 'u1', 2)]);
  assert.deepEqual(classement.map((x) => x.oeuvre.id), ['n', 'b', 'e', 'z']);
  assert.equal(classement[1].resume.ponderee, null);
});

test('classer : à note pondérée égale, le plus de critiques passe devant', () => {
  const oeuvres = [{ id: 'une', titre: 'A' }, { id: 'deux', titre: 'B' }];
  // L'a priori vaut la moyenne générale (7) : 7 et [7, 7] donnent tous deux 7.
  const classement = classer(oeuvres, [critique('une', 'u1', 7), critique('deux', 'u2', 7), critique('deux', 'u3', 7)]);
  assert.deepEqual(classement.map((x) => x.oeuvre.id), ['deux', 'une']);
});

test('classer : l’a priori est la moyenne générale du site', () => {
  const oeuvres = [{ id: 'a', titre: 'A' }, { id: 'b', titre: 'B' }];
  const classement = classer(oeuvres, [critique('a', 'u1', 10), critique('b', 'u1', 4)]);
  const a = classement.find((x) => x.oeuvre.id === 'a');
  // m = 7 ; (5 × 7 + 10) / 6 = 7,5
  assert.equal(a.resume.ponderee, 7.5);
});

test('formaterNote : à la française, une décimale', () => {
  assert.equal(formaterNote(7.44), '7,4');
  assert.equal(formaterNote(7.45), '7,5');
  assert.equal(formaterNote(10), '10,0');
  assert.equal(formaterNote(40 / 6), '6,7');
  assert.equal(formaterNote(null), '—');
  assert.equal(formaterNote(undefined), '—');
  assert.equal(formaterNote(NaN), '—');
});

// --- La fourchette d'une note : ce que quelques critiques ne permettent pas encore de savoir -------------------------

/** Un hasard reproductible (mulberry32) : les essais par tirages donnent toujours le même résultat. */
function hasard(graine) {
  let a = graine >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = Math.imul(a ^ (a >>> 15), a | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

test('aPrioriDuSite : la moyenne générale et la répartition de toutes les notes, une critique par compte', () => {
  const critiques = [critique('a', 'u1', 10), critique('a', 'u2', 8), critique('b', 'u1', 8), critique('b', 'u2', 4)];
  const { aPriori, parts } = aPrioriDuSite(critiques);
  assert.equal(aPriori, 7.5);
  assert.deepEqual(parts, [0, 0, 0, 0.25, 0, 0, 0, 0.5, 0, 0.25]);
  // La moyenne de la répartition est la moyenne générale : la note et sa fourchette partent du même a priori.
  assert.equal(parts.reduce((s, p, i) => s + p * (i + 1), 0), aPriori);
  // Une seconde critique du même compte remplace la première, ici aussi.
  assert.deepEqual(aPrioriDuSite([...critiques, critique('b', 'u2', 4, '2027-01-01T00:00:00Z')]).parts, parts);
  // Sans aucune critique : chaque note à égalité, donc le milieu de l'échelle.
  const vide = aPrioriDuSite([]);
  assert.equal(vide.aPriori, NOTE_NEUTRE);
  assert.deepEqual(vide.parts, Array(10).fill(0.1));
});

test('fourchetteDeLaNote : autour de la note, dans l’échelle, et plus serrée quand les critiques s’accumulent', () => {
  const { aPriori, parts } = aPrioriDuSite([critique('a', 'u1', 4), critique('a', 'u2', 8), critique('b', 'u1', 9)]);
  assert.equal(fourchetteDeLaNote([], parts), null);
  let largeur = Infinity;
  for (const n of [1, 3, 10, 50, 400]) {
    const notes = Array.from({ length: n }, (_, i) => 7 + (i % 3));
    const f = fourchetteDeLaNote(notes, parts);
    const note = moyennePonderee(notes, aPriori);
    assert.ok(f.bas >= 1 && f.haut <= 10, `${n} : dans l’échelle`);
    assert.ok(Math.abs((f.bas + f.haut) / 2 - note) < 1e-9, `${n} : centrée sur la note`);
    assert.ok(f.haut - f.bas < largeur, `${n} : plus serrée`);
    largeur = f.haut - f.bas;
  }
  assert.ok(largeur < 0.2);
  // Trois fois la même note : la moyenne simple n'hésite pas, la fourchette, si.
  const egales = fourchetteDeLaNote([9, 9, 9], parts);
  assert.ok(egales.haut - egales.bas > 0.5);
  // Des notes partagées en deux camps laissent une fourchette plus large que des notes d'accord.
  const large = (notes) => {
    const f = fourchetteDeLaNote(notes, parts);
    return f.haut - f.bas;
  };
  assert.ok(large([1, 1, 1, 10, 10, 10]) > 1.3 * large([5, 5, 5, 6, 6, 6]));
  // Un cas refait à la main : m = 7, C = 5, une note de 10. La note vaut (35 + 10) / 6 = 7,5. La variance des six
  // notes (cinq d'avance, réparties entre 4, 8 et 9, et ce 10) vaut 5/6 × 161/3 + 100/6 − 7,5² = 5,1389 ; divisée
  // par 5 + 1 + 1, sa racine vaut 0,8568.
  const main = fourchetteDeLaNote([10], parts);
  assert.ok(Math.abs(main.bas - (7.5 - 1.645 * 0.8568)) < 1e-3, String(main.bas));
  assert.ok(Math.abs(main.haut - (7.5 + 1.645 * 0.8568)) < 1e-3, String(main.haut));
});

test('fourchetteDeLaNote : refuse des parts qui ne sont pas une répartition', () => {
  for (const parts of [null, [], Array(9).fill(1 / 9), Array(10).fill(0.2), [2, -1, 0, 0, 0, 0, 0, 0, 0, 0],
    [NaN, 1, 0, 0, 0, 0, 0, 0, 0, 0]]) {
    assert.throws(() => fourchetteDeLaNote([5], parts), RangeError, JSON.stringify(parts));
  }
  assert.throws(() => fourchetteDeLaNote([11], Array(10).fill(0.1)), RangeError);
  assert.throws(() => fourchetteDeLaNote([5], Array(10).fill(0.1), -1), RangeError);
});

/** Une répartition de notes plausible pour un site, et de quoi tirer des œuvres imaginaires autour d'elle. */
const PARTS_D_UN_SITE = [0.02, 0.02, 0.03, 0.05, 0.08, 0.13, 0.2, 0.24, 0.15, 0.08];
function tirages(graine) {
  const alea = hasard(graine);
  const normale = () => Math.sqrt(-2 * Math.log(1 - alea())) * Math.cos(2 * Math.PI * alea());
  const gamma = (k) => {
    if (k < 1) {
      return k <= 0 ? 0 : gamma(k + 1) * (1 - alea()) ** (1 / k);
    }
    const d = k - 1 / 3;
    for (;;) {
      const x = normale();
      const v = (1 + x / Math.sqrt(9 * d)) ** 3;
      if (v > 0 && Math.log(1 - alea()) < 0.5 * x * x + d - d * v + d * Math.log(v)) {
        return d * v;
      }
    }
  };
  /** La vraie moyenne d'une œuvre dont la répartition suit une loi de Dirichlet de paramètres `poids`, et ses parts. */
  const oeuvre = (poids) => {
    const g = poids.map((p) => gamma(p));
    const total = g.reduce((s, x) => s + x, 0);
    return { parts: g.map((x) => x / total), moyenne: g.reduce((s, x, i) => s + (x / total) * (i + 1), 0) };
  };
  const note = (parts) => {
    let reste = alea();
    const i = parts.findIndex((p) => (reste -= p) < 0);
    return i === -1 ? 10 : i + 1;
  };
  return { oeuvre, note };
}

test('fourchetteDeLaNote : neuf fois sur dix, elle contient bien la note où l’œuvre finirait', () => {
  // 3 000 œuvres imaginaires. Chacune a sa propre répartition, tirée autour de celle du site (loi de Dirichlet de
  // poids C) ; on lui tire quelques critiques, et l'on regarde si la fourchette contient sa vraie moyenne.
  const { oeuvre, note } = tirages(20261222);
  const parts = PARTS_D_UN_SITE;
  for (const n of [1, 3, 8, 30]) {
    let dedans = 0;
    for (let essai = 0; essai < 3000; essai += 1) {
      const vraie = oeuvre(parts.map((p) => POIDS_A_PRIORI * p));
      const f = fourchetteDeLaNote(Array.from({ length: n }, () => note(vraie.parts)), parts);
      dedans += vraie.moyenne >= f.bas && vraie.moyenne <= f.haut ? 1 : 0;
    }
    const taux = dedans / 3000;
    assert.ok(taux > 0.86 && taux < 0.94, `${n} critiques : ${taux}`);
  }
});

// --- Comparer deux œuvres : l'ordre des notes, et ce qu'on peut en croire --------------------------------------------

const avecNotes = (notes, parts = PARTS_D_UN_SITE) => {
  const aPriori = parts.reduce((s, p, i) => s + p * (i + 1), 0);
  return resumer(notes.map((n, i) => critique('x', `u${i}`, n)), { aPriori, parts });
};

test('chancesDevant : une chance sur deux à égalité, symétrique, et plus tranchée avec plus de critiques', () => {
  const [sept, neuf] = [avecNotes([7, 7, 7]), avecNotes([9, 9, 9])];
  assert.ok(Math.abs(chancesDevant(sept, sept) - 0.5) < 1e-6);
  assert.ok(chancesDevant(neuf, sept) > 0.5);
  assert.ok(Math.abs(chancesDevant(neuf, sept) + chancesDevant(sept, neuf) - 1) < 1e-6);
  let avant = 0.5;
  for (const n of [1, 2, 4, 8, 14]) {
    const p = chancesDevant(avecNotes(Array(n).fill(9)), avecNotes(Array(n).fill(7)));
    assert.ok(p > avant && p <= 1, `${n} critiques : ${p}`);
    avant = p;
  }
  assert.ok(avant > 0.999);
  // Sans critique, il n'y a pas de note, donc rien à comparer ; sans la répartition du site non plus.
  assert.equal(chancesDevant(avecNotes([]), neuf), null);
  assert.equal(chancesDevant(neuf, avecNotes([])), null);
  assert.equal(chancesDevant(resumer([critique('x', 'u', 9)], { aPriori: 7 }), neuf), null);
});

test('chancesDevant : la part des mondes possibles où la première finit devant, vérifiée par tirages', () => {
  // La loi exacte de chaque œuvre (Dirichlet : les notes d'avance et les notes reçues), tirée 6 000 fois.
  const { oeuvre } = tirages(7);
  const loi = (liste) => dixCompteurs(liste).map((n, i) => POIDS_A_PRIORI * PARTS_D_UN_SITE[i] + n);
  for (const [a, b] of [[[9, 8, 10], [8, 7]], [[10], [6, 7, 6, 7]], [[5, 9, 9, 10], [8, 8, 8, 8]],
    [[9, 9, 8, 10, 9, 9, 8], [3, 4, 5, 9]], [[7], [7, 8]]]) {
    let devant = 0;
    for (let i = 0; i < 6000; i += 1) {
      devant += oeuvre(loi(a)).moyenne > oeuvre(loi(b)).moyenne ? 1 : 0;
    }
    const calcule = chancesDevant(avecNotes(a), avecNotes(b));
    assert.ok(Math.abs(calcule - devant / 6000) < 0.03, `${a} contre ${b} : ${calcule} et ${devant / 6000}`);
  }
});

test('departager : trop proches, avantage ou devant ; et deux fourchettes qui se recouvrent ne disent pas « égalité »', () => {
  assert.deepEqual(departager(avecNotes([7, 7]), avecNotes([7, 8])).verdict, 'proches');
  const [a, b] = [avecNotes(Array(4).fill(9)), avecNotes(Array(4).fill(7))];
  assert.equal(departager(a, b).verdict, 'avantage');
  assert.equal(departager(a, b).tete, a);
  // Dans l'autre sens, la même œuvre est en tête, avec les mêmes chances.
  assert.equal(departager(b, a).tete, a);
  assert.ok(Math.abs(departager(b, a).chances - departager(a, b).chances) < 1e-6);
  // Les fourchettes se recouvrent encore, et pourtant l'une est devant neuf fois sur dix.
  const [c, d] = [avecNotes(Array(6).fill(9)), avecNotes(Array(6).fill(7))];
  assert.ok(d.fourchette.haut > c.fourchette.bas);
  assert.equal(departager(c, d).verdict, 'devant');
  // Trop proches : pas de tête, même quand une note dépasse l'autre d'un dixième.
  assert.equal(departager(avecNotes([7, 7]), avecNotes([7, 8])).tete, null);
  assert.equal(departager(avecNotes([]), a), null);
});

test('direLesChances : en chances sur dix, sans jamais promettre dix sur dix', () => {
  assert.equal(direLesChances(0.65), '7 chances sur 10');
  assert.equal(direLesChances(0.84), '8 chances sur 10');
  assert.equal(direLesChances(0.9), '9 chances sur 10');
  assert.equal(direLesChances(0.97), 'plus de 9 chances sur 10');
  assert.equal(direLesChances(1), 'plus de 9 chances sur 10');
});

test('resumer : la fourchette, et les nombres du calcul pour l’expliquer', () => {
  const site = aPrioriDuSite([critique('a', 'u1', 10), critique('a', 'u2', 8), critique('b', 'u1', 6)]);
  const r = resumer([critique('a', 'u1', 10), critique('a', 'u2', 8)], site);
  assert.deepEqual(r.fourchette, fourchetteDeLaNote([10, 8], site.parts));
  assert.deepEqual(r.calcul, { poids: 5, aPriori: 8, somme: 18, partDesCritiques: 2 / 7 });
  assert.equal((r.calcul.poids * r.calcul.aPriori + r.calcul.somme) / (r.calcul.poids + r.nombre), r.ponderee);
  // Sans critique, ni fourchette ni part ; sans la répartition du site, pas de fourchette inventée.
  assert.equal(resumer([], site).fourchette, null);
  assert.equal(resumer([], site).calcul.partDesCritiques, 0);
  assert.equal(resumer([critique('a', 'u1', 10)], { aPriori: 6 }).fourchette, null);
  // Le classement donne la même fourchette que la fiche.
  const toutes = [critique('a', 'u1', 10), critique('a', 'u2', 8), critique('b', 'u1', 6)];
  const [premiere] = classer([{ id: 'a', titre: 'A' }, { id: 'b', titre: 'B' }], toutes);
  assert.deepEqual(premiere.resume, resumer(toutes.slice(0, 2), aPrioriDuSite(toutes)));
});

test('rangsAffiches : même note affichée, même rang ; la suivante saute d’autant', () => {
  const x = (id, ponderee, nombre = 1) => ({ oeuvre: { id, titre: id }, resume: { ponderee, nombre } });
  const rangs = rangsAffiches([x('a', 8.917), x('b', 8.905), x('c', 8.86), x('d', 8.79), x('e', 8.44), x('f', null, 0)]);
  // 8,917, 8,905 et 8,86 s'écrivent tous 8,9 : trois premiers ex æquo, puis un quatrième.
  assert.deepEqual(rangs, [
    { rang: 1, exAequo: true }, { rang: 1, exAequo: true }, { rang: 1, exAequo: true },
    { rang: 4, exAequo: false }, { rang: 5, exAequo: false }, null,
  ]);
  assert.deepEqual(rangsAffiches([]), []);
});

test('aPorteeDeLaTete : combien d’œuvres notées pourraient encore passer devant la première', () => {
  const x = (ponderee, haut) => ({ resume: ponderee === null ? { ponderee, nombre: 0, fourchette: null }
    : { ponderee, nombre: 3, fourchette: { bas: 1, haut } } });
  assert.equal(aPorteeDeLaTete([x(9, 9.4), x(8.8, 9.2), x(8, 9), x(7, 8.2), x(null)]), 2);
  assert.equal(aPorteeDeLaTete([x(9, 9.4)]), 0);
  assert.equal(aPorteeDeLaTete([x(null), x(null)]), 0);
  assert.equal(aPorteeDeLaTete([]), 0);
});

test('formaterNote : deux décimales sur demande, pour un calcul qu’on refait à la main', () => {
  assert.equal(formaterNote(8.6666, 2), '8,67');
  assert.equal(formaterNote(5.5, 2), '5,50');
  assert.equal(formaterNote(null, 2), '—');
});

test('demiFourchetteAttendue : celle d’une œuvre notée comme le reste du site', () => {
  const { parts } = aPrioriDuSite([critique('a', 'u1', 6), critique('a', 'u2', 8), critique('b', 'u1', 8), critique('b', 'u2', 10)]);
  // Huit critiques réparties comme celles du site : la demi-largeur de leur fourchette, exactement.
  const f = fourchetteDeLaNote([6, 6, 8, 8, 8, 8, 10, 10], parts);
  assert.ok(Math.abs(demiFourchetteAttendue(8, parts) - (f.haut - f.bas) / 2) < 1e-9);
  assert.ok(demiFourchetteAttendue(1000, parts) < 0.1 && demiFourchetteAttendue(1, parts) > 0.8);
});
