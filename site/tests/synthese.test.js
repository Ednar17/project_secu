// Essais de la note commune (site/synthese.js) : chaque score est ramené sur 100 par une règle écrite, ce qui ne se convertit
// pas honnêtement ne compte pas, et sous deux sources il n'y a pas de note.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  AVIS_MIN, ECARTS_D_ACCORD, MOTIFS, SOURCES_MIN, direLAccord, ecrireLaFormule, synthese, versCent,
} from '../site/synthese.js';

const RT = 'Q105584';
const MC = 'Q150248';
const IMDB = 'Q37312';
const ALLOCINE = 'Q31165';
const PART = 'Q108403393';
const s = (par, note, plus = {}) => ({ par, note, methode: null, nombre: null, date: null, ...plus });

test('chaque écriture se ramène sur 100, ou dit pourquoi elle ne se convertit pas', () => {
  const cas = [['8.2/10', 82], ['8,2/10', 82], ['7.2 / 10', 72], ['96/100', 96], ['3.5/5', 70], ['3,5/5', 70], ['2/4', 50],
    ['14/20', 70], ['0/10', 0], ['10/10', 100], ['3.661/5', 73]];
  for (const [note, attendu] of cas) {
    assert.deepEqual(versCent(s(ALLOCINE, note)), { valeur: attendu, motif: null }, note);
  }
  for (const [note, motif] of [['94%', 'part'], ['100 %', 'part'], ['A–', 'lettre'], ['B+', 'lettre'], ['F', 'lettre'],
    ['besonders wertvoll', 'mots'], ['tbd/100', 'illisible'], ['--', 'illisible'], ['11/10', 'illisible'], ['3.5/4/5', 'illisible'],
    ['', 'illisible'], ['1e9/10', 'illisible'], ['5/0', 'illisible'], ['5/7', 'illisible'], ['-3/5', 'illisible'], ['83', 'echelle']]) {
    assert.deepEqual(versCent(s(ALLOCINE, note)), { valeur: null, motif }, note);
  }
});

test('un nombre seul ne compte que si l’échelle de sa source est connue', () => {
  assert.deepEqual(versCent(s(RT, '8.0', { methode: 'Q108403540' })), { valeur: 80, motif: null });
  assert.deepEqual(versCent(s(MC, '45')), { valeur: 45, motif: null });
  assert.deepEqual(versCent(s(IMDB, '6.6')), { valeur: 66, motif: null });
  assert.deepEqual(versCent(s(RT, '83', { methode: PART })), { valeur: null, motif: 'part' });
  assert.deepEqual(versCent(s(ALLOCINE, '8.5')), { valeur: null, motif: 'echelle' });
  // « 6.1/100 » pour une source qui ne donne que des entiers : une autre note, rangée au mauvais endroit.
  assert.deepEqual(versCent(s(MC, '6.1/100')), { valeur: null, motif: 'illisible' });
  assert.deepEqual(versCent(s(MC, '7,3/10')), { valeur: null, motif: 'illisible' });
});

test('un score sans auteur, ou donné par trop peu d’avis, ne compte pas', () => {
  assert.equal(AVIS_MIN, 4);
  assert.equal(versCent(s(null, '8/10')).motif, 'anonyme');
  assert.equal(versCent(s(ALLOCINE, '10/10', { nombre: 3 })).motif, 'peu');
  assert.equal(versCent(s(ALLOCINE, '10/10', { nombre: 4 })).valeur, 100);
  assert.equal(versCent(s(ALLOCINE, '10/10')).valeur, 100, 'le nombre d’avis n’est pas dit : la source seule décide');
  for (const motif of ['part', 'lettre', 'mots', 'illisible', 'echelle', 'anonyme', 'peu', 'voix', 'methode']) {
    assert.match(MOTIFS[motif], /^[A-ZÉ].*\.$/);
  }
});

test('la note est la moyenne simple des sources, une voix chacune, et la formule écrite retombe dessus', () => {
  const r = synthese([s(MC, '96/100'), s(RT, '99%', { methode: PART }), s(RT, '9.4/10'), s(IMDB, '8.5/10', { nombre: 900000 })]);
  assert.equal(r.note, 92);
  assert.equal(r.sources, 3);
  assert.deepEqual(r.comptees.map((c) => [c.par, c.valeur]), [[MC, 96], [RT, 94], [IMDB, 85]]);
  assert.deepEqual(r.autres.map((c) => [c.par, c.motif]), [[RT, 'part']]);
  assert.equal(ecrireLaFormule(r), '(96 + 94 + 85) ÷ 3 = 91,7, arrondi à 92');
  assert.equal(r.ecart, 11);
  const juste = synthese([s(MC, '80/100'), s(RT, '7.0/10')]);
  assert.equal(ecrireLaFormule(juste), '(80 + 70) ÷ 2 = 75');
  // Refaite avec les nombres affichés, sur beaucoup de tirages, la formule redonne toujours la note.
  for (let i = 0; i < 2000; i += 1) {
    const notes = [s(MC, `${(i * 37) % 101}/100`), s(RT, `${((i * 13) % 101) / 10}/10`), s(ALLOCINE, `${((i * 7) % 11) / 2}/5`)];
    const t = synthese(notes);
    const [, somme, n] = /^\((.*)\) ÷ ([0-9]+) = /.exec(ecrireLaFormule(t));
    assert.equal(Math.round(somme.split(' + ').reduce((x, y) => x + Number(y), 0) / Number(n)), t.note);
  }
});

test('sous deux sources, pas de note : jamais une note inventée', () => {
  assert.equal(SOURCES_MIN, 2);
  for (const scores of [[], [s(MC, '96/100')], [s(MC, '96/100'), s(RT, '100%')], [s(MC, '96/100'), s(MC, '90/100')],
    [s(RT, '9/10'), s('Q2972775', 'A+')]]) {
    const r = synthese(scores);
    assert.equal(r.note, null);
    assert.equal(r.ecart, null);
    assert.equal(r.accord, null);
    assert.equal(ecrireLaFormule(r), null);
  }
  assert.equal(synthese([s(MC, '96/100')]).sources, 1);
});

test('TVmaze ne dit pas combien ont voté : une demi-voix dans la note commune, et la formule écrite retombe dessus', () => {
  const tvmaze = (note) => s('tvmaze', note, { fiche: 169, date: '2026-12-23' });
  const r = synthese([s(MC, '96/100'), s(RT, '9.4/10'), tvmaze('8.2/10')]);
  assert.deepEqual([r.note, r.sources, r.ecart, r.accord.code], [92, 3, 14, 'nuance']);
  assert.deepEqual(r.comptees.map((c) => [c.par, c.poids]), [[MC, 1], [RT, 1], ['tvmaze', 0.5]]);
  assert.equal(ecrireLaFormule(r), '(96 + 94 + ½ × 82) ÷ 2,5 = 92,4, arrondi à 92');
  for (let i = 0; i < 500; i += 1) {
    const t = synthese([s(MC, `${(i * 37) % 101}/100`), s(RT, `${((i * 13) % 101) / 10}/10`), tvmaze(`${(1 + ((i * 7) % 100)) / 10}/10`)]);
    const [, somme, poids] = /^\((.*)\) ÷ ([0-9,]+) = /.exec(ecrireLaFormule(t));
    const total = somme.split(' + ').reduce((x, y) => x + (y.startsWith('½ × ') ? Number(y.slice(4)) / 2 : Number(y)), 0);
    assert.equal(Math.round(total / Number(poids.replace(',', '.'))), t.note);
  }
});

test('TVmaze seule donne une note, d’une source : ni accord, ni écart, ni formule ; une autre source seule, toujours pas', () => {
  const seule = synthese([s('tvmaze', '8.2/10', { fiche: 169 }), s(RT, '95%', { methode: PART })]);
  assert.deepEqual([seule.note, seule.sources, seule.ecart, seule.accord, ecrireLaFormule(seule)], [82, 1, null, null, null]);
  assert.equal(synthese([s('tvmaze', '8.2/10')], { tvmaze: { montrer: true, compter: false } }).note, null, 'fermée, elle se tait');
  assert.equal(synthese([s(IMDB, '8.2/10', { nombre: 90000 })]).note, null);
});

test('la même source deux fois ne parle qu’une fois : son relevé le plus récent', () => {
  const r = synthese([s(MC, '60/100', { date: '2019-01-01' }), s(MC, '70/100', { date: '2024-01-01' }), s(MC, '65/100'), s(RT, '8/10')]);
  assert.deepEqual(r.comptees.map((c) => [c.par, c.valeur]), [[RT, 80], [MC, 70]]);
  assert.equal(r.autres.length, 0);
  // Un relevé récent mais illisible ne chasse pas le dernier qui se lit.
  const t = synthese([s(MC, 'tbd/100', { date: '2025-01-01' }), s(MC, '70/100', { date: '2024-01-01' })]);
  assert.deepEqual(t.comptees.map((c) => c.valeur), [70]);
});

test('une part d’avis favorables de Rotten Tomatoes ne compte pas, même écrite « 80/100 »', () => {
  const MOYENNE = 'Q108403540';
  for (const [note, methode, attendu] of [['80/100', null, 'part'], ['98/100', null, 'part'], ['98/100', PART, 'part'], ['8.0/10', null, 80], ['8.0', null, 80],
    ['8.9/10', MOYENNE, 89], ['89/100', MOYENNE, 89], ['4.1/5', null, 'illisible'], ['4.1/5', MOYENNE, 'illisible'], ['95', null, 'illisible']]) {
    const { valeur, motif } = versCent(s(RT, note, { methode }));
    assert.equal(valeur ?? motif, attendu, `${note} ${methode}`);
  }
  assert.equal(versCent(s(MC, '80/100')).valeur, 80, 'Metacritic, lui, note bien sur 100');
  // Star Trek : la part écrite sur 100 comptait pour 80.
  assert.equal(synthese([s(RT, '80/100', { nombre: 54 }), s(IMDB, '8.4/10'), s(ALLOCINE, '3,9/5')]).note, 81);
});

test('la note du public ne prend pas la voix de la presse : la méthode du relevé est lue', () => {
  const [POPCORN, METASCORE, PONDEREE, SPECTATEURS] = ['Q131100566', 'Q106515043', 'Q107218751', 'Q211198'];
  for (const [par, note, methode, attendu] of [[RT, '4.1/10', POPCORN, 'methode'], [RT, '8.2/10', SPECTATEURS, 'methode'], [RT, '8.2/10', PONDEREE, 'methode'],
    [RT, '82%', POPCORN, 'part'], [MC, '82/100', METASCORE, 82], [MC, '82/100', MC, 82], [MC, '82/100', PONDEREE, 'methode'], [IMDB, '8.2/10', PONDEREE, 82],
    [IMDB, '8.2/10', IMDB, 82], [IMDB, '8.2/10', 'Q80700183', 82], [IMDB, '8.2/10', METASCORE, 'methode'], [IMDB, '8.2/10', 'Q103598310', 82], [ALLOCINE, '4,1/5', 'Q202785', 82],
    [ALLOCINE, '4,1/5', 'Q999999', 'methode'], [ALLOCINE, '4,1/5', '__proto__', 'methode']]) {
    const { valeur, motif } = versCent(s(par, note, { methode }));
    assert.equal(valeur ?? motif, attendu, `${par} ${note} ${methode}`);
  }
  // Plus récente, la note du public ne chasse pas celle de la presse.
  const r = synthese([s(RT, '9.4/10', { methode: 'Q108403540', date: '2021-01-01' }), s(RT, '4.5/10', { methode: POPCORN, date: '2026-01-01' }), s(MC, '96/100')]);
  assert.deepEqual([r.comptees.map((c) => c.valeur), r.autres.map((c) => c.motif)], [[96, 94], ['methode']]);
});

test('une voix sans date compte, et se compte : la note est dite fragile', () => {
  const dates = (...jours) => synthese(jours.map((date, i) => s([MC, RT, IMDB][i], ['80/100', '7/10', '9.5/10'][i], { date }))).sansDate;
  assert.deepEqual([dates('2024-01-01', '2024-01-01', '2024-01-01'), dates('2024-01-01', '2024-01-01', null), dates(null, null, null)], [0, 1, 3]);
  // Un relevé daté de la même source l'emporte toujours sur celui qui ne l'est pas.
  const r = synthese([s(IMDB, '9.5/10'), s(IMDB, '8.8/10', { date: '2010-01-01' }), s(MC, '80/100', { date: '2024-01-01' })]);
  assert.deepEqual([r.comptees.map((c) => c.valeur), r.sansDate], [[88, 80], 0]);
});

test('une voix ne se donne qu’à un site ou à une publication : ni à une personne seule, ni à un magasin, ni à une source inconnue', () => {
  // Roger Ebert, James Berardinelli, Peter Travers, App Store, Amazon, « public », « blogue », et une source jamais vue.
  for (const par of ['Q212173', 'Q711909', 'Q890207', 'Q368215', 'Q3884', 'Q211198', 'Q30849', 'Q999999', '__proto__', 'constructor']) {
    assert.deepEqual(versCent(s(par, '4/4')), { valeur: null, motif: 'voix' }, par);
  }
  const r = synthese([s(MC, '75/100'), s('Q212173', '4/4'), s('Q890207', '4/4')]);
  assert.deepEqual([r.note, r.sources, r.autres.map((c) => c.motif)], [null, 1, ['voix', 'voix']]);
  // Le même journal sous deux éléments de Wikidata n'a qu'une voix.
  assert.equal(synthese([s('Q11148', '4/5', { date: '2020-01-01' }), s('Q5614018', '2/5', { date: '2021-01-01' })]).sources, 1);
});

test('dix œuvres du vrai catalogue, calculées à la main : leurs critiques seuls ne comptent plus', () => {
  const [LEXIKON, ALLMOVIE, LETTERBOXD, EBERT, FBW, CINEMASCORE] = ['Q1822317', 'Q477809', 'Q18709181', 'Q212173', 'Q1202529', 'Q2972775'];
  const rt = (moyenne, part) => [s(RT, moyenne, { methode: 'Q108403540', date: '2021-10-06' }), s(RT, part, { methode: PART, nombre: 100, date: '2026-01-16' })];
  const cas = [
    ['Titanic', [...rt('8/10', '88%'), s(EBERT, '4/4'), s('Q890207', '4/4'), s('Q711909', '4/4'), s('Q969105', '3.5/4'), s(FBW, 'besonders wertvoll'),
      s(CINEMASCORE, 'A+'), s(ALLMOVIE, '5/5'), s(MC, '75/100', { nombre: 35 }), s(IMDB, '8.0/10', { nombre: 1400000 })], [100, 80, 80, 75], 84],
    ['Matrix', [...rt('7.8/10', '83%'), s(EBERT, '3/4'), s(ALLMOVIE, '5/5'), s(MC, '73/100'), s(IMDB, '8.7/10')], [100, 87, 78, 73], 85],
    ['Douze Hommes en colère', [s(IMDB, '9.0/10', { date: '2021-03-16' }), ...rt('9.1/10', '100%'), s(EBERT, '4/4'), s(ALLMOVIE, '4.5/5'),
      s(IMDB, '9.0/10', { date: '2026-02-16' }), s(LETTERBOXD, '4.6/5'), s(MC, '97/100')], [97, 92, 91, 90, 90], 92],
    ['Birdman', [s('Q5113651', '4/4'), ...rt('8.5/10', '91%'), s('Q2352024', '3/4'), s('Q7340868', '5/5'), s(MC, '87/100'), s(IMDB, '7.7/10')], [87, 85, 77], 83],
    ['Iron Man 2', [s(EBERT, '3/4'), ...rt('6.6/10', '72%'), s(MC, '57/100')], [66, 57], 62],
    ['Le Dernier Empereur', [s(FBW, 'besonders wertvoll'), s(LEXIKON, '4/5'), ...rt('8/10', '87%'), s(EBERT, '4/4'), s(MC, '76/100')], [80, 80, 76], 79],
    ['Cloud Atlas', [...rt('6.7/10', '66%'), s(EBERT, '4/4'), s(MC, '55/100'), s(IMDB, '7.3/10')], [73, 67, 55], 65],
    ['Le Tailleur de Panama', [s(ALLMOVIE, '3.5/5'), s('Q711909', '3/4'), s(EBERT, '3.5/4'), ...rt('6.8/10', '77%'), s(MC, '66/100')], [70, 68, 66], 68],
    ['The Grandmaster', [...rt('6.7/10', '78%'), s('Q28092945', '4/5'), s('Q3376474', '3/5'), s(MC, '73/100')], [73, 67], 70],
    ['The Doom Generation', [s(MC, '48/100'), ...rt('5.30/10', '51%'), s(EBERT, '0/4')], [53, 48], 51],
  ];
  for (const [titre, scores, voix, note] of cas) {
    const r = synthese(scores);
    assert.deepEqual([r.comptees.map((c) => c.valeur), r.note], [voix, note], titre);
  }
});

test('l’accord se dit en mots simples, d’après l’écart entre la plus sévère et la plus généreuse', () => {
  assert.deepEqual(ECARTS_D_ACCORD, { accord: 10, nuance: 20 });
  // Autour de chaque seuil : juste en dessous, à égalité, juste au-dessus. Les notes sur 100 sont entières, l'écart aussi.
  assert.deepEqual([0, 9, 10, 11].map((ecart) => direLAccord(ecart).code), ['accord', 'accord', 'accord', 'nuance']);
  assert.deepEqual([19, 20, 21, 100].map((ecart) => direLAccord(ecart).code), ['nuance', 'nuance', 'desaccord', 'desaccord']);
  // Et de vraies notes, d'un bout à l'autre du calcul.
  for (const [basse, ecart, code] of [[71, 9, 'accord'], [70, 10, 'accord'], [69, 11, 'nuance'], [61, 19, 'nuance'], [60, 20, 'nuance'], [59, 21, 'desaccord']]) {
    const r = synthese([s(RT, '8/10'), s(MC, `${basse}/100`)]);
    assert.deepEqual([r.ecart, r.accord.code], [ecart, code]);
  }
  assert.deepEqual([0, 11, 21].map((ecart) => direLAccord(ecart).texte), ['Tout le monde est d’accord', 'Avis nuancés', 'Ça fait débat']);
  assert.equal(synthese([s(MC, '90/100'), s(RT, '5/10')]).accord.texte, 'Ça fait débat');
});

test('des scores piégés ne font rien tomber', () => {
  const r = synthese([null, 3, {}, s(MC, '<script>'), s('__proto__', '8/10'), s(MC, { toString: () => '9/10' }), s(MC, '96/100'),
    s(RT, '8/10', { nombre: 'mille' })].concat(Array.from({ length: 500 }, (_, i) => s([ALLOCINE, IMDB, 'Q1415290', `Q${i + 10}`][i % 4], '5/10'))));
  assert.ok(Number.isInteger(r.note));
  assert.ok(r.comptees.length <= 40);
});
