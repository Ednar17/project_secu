// Essais de ce qu'on écrit (site/saisie.js) : la saisie brute d'un formulaire, les brouillons gardés en mémoire, et les
// phrases qui aident à noter sans rien imposer.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { EXEMPLES } from '../site/exemples.js';
import { CRITERES, aPrioriDuSite, resumer, validerCritique } from '../site/notes.js';
import {
  creerBrouillons, critiqueDe, direCeQuiManque, direLEffet, direLesCriteres, direLesReperes, fautesDe, fautesParChamp,
  indiceDeDivulgache, memeSaisie, saisieDe, saisieVide,
} from '../site/saisie.js';

const LONG = 'Une phrase qui dit quelque chose de précis. '.repeat(6);
const saisie = (changes = {}) => ({ ...saisieVide(), ...changes });

test('une saisie est ce que le formulaire contient : des textes, et rien n’y est choisi d’avance', () => {
  const vide = saisieVide();
  assert.deepEqual(vide, { saison: '', note: '', criteres: { scenario: '', interpretation: '', imageSon: '', rythme: '' }, pour: '',
    contre: '', texte: '', divulgache: false });
  // Deux saisies vides ne partagent rien : en remplir une ne remplit pas l'autre.
  vide.criteres.rythme = '7';
  assert.equal(saisieVide().criteres.rythme, '');
  // La dernière saison vue, quand elle est déjà connue.
  assert.deepEqual([null, 1, 3].map((saison) => saisieVide(saison).saison), ['', '1', '3']);
});

test('d’une critique à sa saisie, puis de la saisie à la critique : rien ne change', () => {
  for (const c of EXEMPLES) {
    const s = saisieDe(c);
    assert.equal(s.note, String(c.note));
    const r = validerCritique(critiqueDe(s), c.saison ?? 0);
    assert.ok(r.ok, c.id);
    assert.deepEqual(r.valeur, { saison: c.saison, note: c.note, criteres: c.criteres, pour: c.pour, contre: c.contre, texte: c.texte,
      divulgache: c.divulgache }, c.id);
  }
});

test('une note vide ou mal tapée n’est jamais devinée', () => {
  for (const note of ['', '0', '11', '7.5', ' 7', 'sept', '07']) {
    const r = validerCritique(critiqueDe(saisie({ note, texte: LONG })));
    assert.equal(r.ok, false, note);
    assert.deepEqual(r.erreurs.map((e) => e.champ), ['note']);
  }
  const { criteres } = critiqueDe(saisie({ criteres: { ...saisieVide().criteres, rythme: '8' } }));
  assert.deepEqual(criteres, { scenario: null, interpretation: null, imageSon: null, rythme: 8 });
});

test('les fautes d’une saisie : une par champ, et une note oubliée dit quoi faire', () => {
  assert.deepEqual([...fautesDe(saisie({ texte: LONG, note: '7' }))], []);
  assert.deepEqual([...fautesDe(saisie({ texte: LONG, note: '7', saison: '2' }), 3)], []);
  assert.deepEqual([...fautesDe(saisie({ texte: LONG, note: '7' }), 3)], [['saison', 'Dites jusqu’où vous avez vu la série.']]);
  const fautes = fautesDe(saisie({ texte: `court ${'\u202e'}`, pour: 'bof' }));
  assert.deepEqual([...fautes.keys()].sort(), ['note', 'pour', 'texte']);
  assert.equal(fautes.get('note'), 'Choisissez votre note, de 1 à 10.');
  assert.match(fautes.get('texte'), /U\+202E/, 'la première des deux fautes du texte');
  assert.deepEqual([...fautesParChamp([{ champ: 'a', message: '1' }, { champ: 'b', message: '2' }, { champ: 'a', message: '3' }])],
    [['a', '1'], ['b', '2']]);
});

test('deux saisies sont les mêmes quand chaque champ l’est', () => {
  assert.ok(memeSaisie(saisie(), saisie()));
  for (const autre of [saisie({ saison: '1' }), saisie({ note: '1' }), saisie({ pour: 'x' }), saisie({ contre: 'x' }), saisie({ texte: 'x' }),
    saisie({ divulgache: true }), saisie({ criteres: { ...saisieVide().criteres, imageSon: '3' } })]) {
    assert.equal(memeSaisie(saisie(), autre), false);
    assert.equal(memeSaisie(autre, saisie()), false);
  }
});

test('les brouillons : un par œuvre, gardé tant qu’il dit autre chose que ce qui est publié', () => {
  const signaux = [];
  const brouillons = creerBrouillons((enCours) => signaux.push(enCours));
  assert.equal(brouillons.lire('dark'), null);
  // Un formulaire ouvert puis laissé tel quel n'est pas un brouillon.
  brouillons.garder('dark', saisie(), saisie());
  assert.equal(brouillons.lire('dark'), null);
  assert.deepEqual(signaux, []);
  const premier = saisie({ texte: 'Un début' });
  brouillons.garder('dark', premier, saisie());
  premier.texte = 'changé dehors';
  assert.equal(brouillons.lire('dark').texte, 'Un début', 'une copie, pas le même objet');
  brouillons.garder('dark', saisie({ texte: 'Un début, puis la suite' }), saisie());
  brouillons.garder('roma', saisie({ note: '8' }), saisie());
  assert.equal(brouillons.lire('dark').texte, 'Un début, puis la suite');
  // Le signal ne vient que quand on passe d'aucun brouillon à un, et de un à aucun.
  assert.deepEqual(signaux, [true]);
  brouillons.oublier('dark');
  assert.deepEqual(signaux, [true]);
  // Tout effacé à la main : plus rien à garder.
  brouillons.garder('roma', saisie(), saisie());
  assert.equal(brouillons.lire('roma'), null);
  assert.deepEqual(signaux, [true, false]);
  brouillons.oublier('roma');
  assert.deepEqual(signaux, [true, false]);
  // Une critique publiée : le brouillon est ce qui s'en écarte.
  const publiee = saisieDe(EXEMPLES[0]);
  brouillons.garder('x', publiee, publiee);
  assert.equal(brouillons.lire('x'), null);
  brouillons.garder('x', { ...publiee, note: '1' }, publiee);
  assert.equal(brouillons.lire('x').note, '1');
  // Se déconnecter : plus rien de personne.
  assert.equal(brouillons.enCours(), true);
  brouillons.garder('roma', saisie({ note: '8' }), saisie());
  brouillons.toutOublier();
  assert.deepEqual([brouillons.lire('x'), brouillons.lire('roma'), brouillons.enCours()], [null, null, false]);
  assert.deepEqual(signaux, [true, false, true, false]);
});

test('ce qui manque pour publier : dit d’avance, et rien quand tout y est', () => {
  assert.equal(direCeQuiManque(saisie()), 'Il manque votre texte (200 caractères au moins) et votre note.');
  assert.equal(direCeQuiManque(saisie({ texte: 'Trop court.' })), 'Il manque 189 caractères et votre note.');
  assert.equal(direCeQuiManque(saisie({ texte: 'a'.repeat(199), note: '7' })), 'Il manque 1 caractère.');
  assert.equal(direCeQuiManque(saisie({ texte: LONG })), 'Il manque votre note.');
  assert.equal(direCeQuiManque(saisie({ texte: LONG, note: '7' })), 'Tout y est.');
});

test('les critères, rappelés au moment de noter, sans que la note en découle', () => {
  const c = (valeurs) => Object.fromEntries(CRITERES.map(({ cle }, i) => [cle, valeurs[i] ?? '']));
  assert.equal(direLesCriteres(c([])), '');
  assert.equal(direLesCriteres(c(['8'])), '');
  assert.equal(direLesCriteres(c(['8', '8'])), 'Vos critères sont à 8 : votre note peut s’en écarter.');
  assert.equal(direLesCriteres(c(['7', '9', '9'])), 'Vos critères vont de 7 à 9, 8,3 en moyenne : votre note peut s’en écarter.');
});

test('les repères : la note qu’on choisit, comparée à celles qu’on a déjà mises', () => {
  const autres = [{ titre: 'Dark', note: 9 }, { titre: 'Get Out', note: 7 }, { titre: 'Roma', note: 4 }, { titre: 'Fleabag', note: 9 }];
  assert.equal(direLesReperes(8, []), '');
  assert.equal(direLesReperes(9, autres), 'Dans vos critiques : autant que Dark et Fleabag.');
  assert.equal(direLesReperes(8, autres), 'Dans vos critiques : plus que Get Out (7), moins que Dark et Fleabag (9).');
  assert.equal(direLesReperes(10, autres), 'Dans vos critiques : plus que Dark et Fleabag (9).');
  assert.equal(direLesReperes(2, autres), 'Dans vos critiques : moins que Roma (4).');
  // Beaucoup d'œuvres à la même note : deux noms, puis leur nombre.
  const memes = ['A', 'B', 'C', 'D'].map((titre) => ({ titre, note: 6 }));
  assert.equal(direLesReperes(6, memes), 'Dans vos critiques : autant que A, B et 2 autres.');
  assert.equal(direLesReperes(6, memes.slice(0, 3)), 'Dans vos critiques : autant que A, B et C.');
});

test('l’effet d’une critique : dit après coup, avec les notes telles qu’elles s’affichent', () => {
  const aPriori = aPrioriDuSite(EXEMPLES);
  const resume = (notes) => resumer(notes.map((note, i) => ({ id: `n${i}`, oeuvre: 'x', auteur: `u${i}`, note,
    criteres: { scenario: null, interpretation: null, imageSon: null, rythme: null }, texte: LONG, divulgache: false,
    date: '2026-01-01T00:00:00.000Z' })), aPriori);
  assert.equal(direLEffet(resume([]), resume([10])), 'C’est la première : la note du site est de 8,6.');
  assert.equal(direLEffet(resume([9, 9, 9]), resume([9, 9, 9, 2])), 'La note du site passe de 8,6 à 7,9.');
  assert.equal(direLEffet(resume([8, 8]), resume([8, 8, 8])), 'La note du site reste à 8,2.');
  assert.equal(direLEffet(resume([4]), resume([])), 'Cette œuvre n’a plus de note.');
});

test('un indice de divulgâchis : un rappel sur les mots qui annoncent souvent la fin, jamais un verdict', () => {
  for (const [texte, indice] of [
    ['Le héros meurt dans les bras de sa fille.', 'meurt'],
    ['À la fin, rien n’est réglé.', 'À la fin'],
    ['Et là, on apprend que le narrateur a tout inventé.', 'on apprend que'],
    ['Le coupable est le jardinier, évidemment.', 'Le coupable est'],
    ['Elle se révèle être sa mère.', 'se révèle être'],
    ['La scène finale m’a bouleversé.', 'scène finale'],
    ['Dans le dernier épisode, tout s’éclaire.', 'dernier épisode'],
    ['Un twist de trop.', 'twist'],
  ]) {
    assert.equal(indiceDeDivulgache(texte), indice, texte);
  }
  for (const texte of ['', 'Une mise en scène fine et précise.', 'Je me suis ennuyé jusqu’à la fin du premier acte.',
    'Une fin de semaine idéale.', 'Le dernier film de Kurosawa.', 'Afin de tenir la distance.',
    'On comprend mieux le Japon après.', 'Une histoire de deuil, traitée avec pudeur.', 'Les retournementsbis']) {
    assert.equal(indiceDeDivulgache(texte), null, texte);
  }
  // Sur les exemples du site, réglé dessus : les trois divulgâchis marqués, aucune autre critique.
  for (const c of EXEMPLES) {
    assert.equal(indiceDeDivulgache([c.texte, c.pour, c.contre].join('\n')) !== null, c.divulgache, c.id);
  }
});
