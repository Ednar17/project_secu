// Essais des règles d'une critique (site/regles.js) : le module pur partagé par la page et, tel quel, par un serveur.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import * as regles from '../site/regles.js';
import * as notes from '../site/notes.js';
import {
  LONGUEUR_MAX, LONGUEUR_MIN, MARQUES_MAX, OCTETS_MAX_TEXTE, POINT_MAX, POINT_MIN, controlerTexte, estNote, longueur,
  longueurUtile, normaliserTexte, octetsUtf8, validerCritique,
} from '../site/regles.js';

const SITE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'site');
const TEXTE_OK = 'Une critique argumentée, assez longue pour compter dans la moyenne. '.repeat(4);

function saisie(changements = {}) {
  return {
    note: 8,
    criteres: { scenario: 9, interpretation: null, imageSon: 7, rythme: 6 },
    texte: TEXTE_OK,
    divulgache: false,
    ...changements,
  };
}

function champsEnErreur(resultat) {
  assert.equal(resultat.ok, false);
  return resultat.erreurs.map((e) => e.champ);
}

test('regles.js est un module pur : aucune importation, aucun DOM, aucun réseau, ni horloge ni hasard', () => {
  const code = readFileSync(path.join(SITE, 'regles.js'), 'utf8');
  // Les commentaires sont retirés : seul le code compte.
  const sansCommentaires = code.replace(/\/\*[\s\S]*?\*\//g, '').replace(/(^|[^:\\])\/\/.*$/gm, '$1');
  const interdits = [/^\s*import\b/m, /\bimport\s*\(/, /^\s*export\s*(?:\*|\{[^}]*\})\s*from\b/m, /\brequire\s*\(/,
    /\bdocument\b/, /\bwindow\b/, /\bglobalThis\b/, /\bself\b/, /\bnavigator\b/, /\blocation\b/, /\bprocess\b/,
    /\bfetch\b/, /XMLHttpRequest/, /\b(?:local|session)Storage\b/, /\bindexedDB\b/, /\bDate\b/, /Math\.random/,
    /\bconsole\b/, /\beval\b/, /\bFunction\b/];
  for (const motif of interdits) {
    assert.doesNotMatch(sansCommentaires, motif, String(motif));
  }
});

test('notes.js reprend les règles de regles.js, sans copie', () => {
  for (const nom of ['NOTE_MIN', 'NOTE_MAX', 'LONGUEUR_MIN', 'LONGUEUR_MAX', 'POINT_MIN', 'POINT_MAX', 'POINTS',
    'CRITERES', 'estNote', 'longueur', 'longueurUtile', 'normaliserTexte', 'validerCritique']) {
    assert.ok(Object.hasOwn(regles, nom), nom);
    assert.equal(notes[nom], regles[nom], nom);
  }
});

test('estNote : des entiers de 1 à 10, jamais un texte', () => {
  for (const n of [1, 5, 10]) {
    assert.equal(estNote(n), true);
  }
  for (const n of [0, 11, -1, 5.5, '5', NaN, Infinity, null, undefined, true]) {
    assert.equal(estNote(n), false, String(n));
  }
});

test('longueur : en points de code, comme le langage', () => {
  assert.equal(longueur(''), 0);
  assert.equal(longueur('été'), 3);
  assert.equal(longueur('e\u0301'), 2);
  assert.equal(longueur('😀'), 1);
  assert.equal(longueurUtile('  a \n\n\t b  '), 3);
});

test('normaliserTexte : NFC, fins de ligne, espaces aux bords', () => {
  assert.equal(normaliserTexte('  e\u0301te\u0301\r\nfin\r '), 'été\nfin');
});

test('validerCritique : une critique correcte', () => {
  const r = validerCritique(saisie({ texte: `  ${TEXTE_OK}\r\n` }));
  assert.equal(r.ok, true);
  assert.equal(r.valeur.note, 8);
  assert.deepEqual(r.valeur.criteres, { scenario: 9, interpretation: null, imageSon: 7, rythme: 6 });
  assert.equal(r.valeur.texte, TEXTE_OK.trim());
  assert.equal(r.valeur.divulgache, false);
});

test('la saison : la critique d’une série dit jusqu’où son auteur l’a vue, celle d’un film n’en dit rien', () => {
  assert.equal(validerCritique(saisie()).valeur.saison, null);
  assert.equal(validerCritique(saisie({ saison: null })).valeur.saison, null);
  assert.deepEqual(champsEnErreur(validerCritique(saisie({ saison: 1 }))), ['saison'], 'un film n’a pas de saison');
  for (const saison of [1, 3, 5]) {
    assert.equal(validerCritique(saisie({ saison }), 5).valeur.saison, saison);
  }
  for (const saison of [undefined, null, 0, 6, 2.5, '3', NaN]) {
    const r = validerCritique(saisie({ saison }), 5);
    assert.deepEqual(champsEnErreur(r), ['saison'], String(saison));
    assert.match(r.erreurs[0].message, /de 1 à 5/);
  }
  // La même règle, seule : le serveur la refait avec le nombre de saisons de sa base.
  assert.equal(regles.fauteDeSaison(2, 2), null);
  assert.equal(regles.fauteDeSaison(null, 0), null);
  assert.ok(regles.fauteDeSaison(3, 2) && regles.fauteDeSaison(null, 2) && regles.fauteDeSaison(1, 0));
});

test('validerCritique : les critères absents valent « pas d’avis »', () => {
  const sans = validerCritique({ note: 3, texte: TEXTE_OK, divulgache: true });
  assert.equal(sans.ok, true);
  assert.deepEqual(sans.valeur.criteres, { scenario: null, interpretation: null, imageSon: null, rythme: null });
  const partiels = validerCritique(saisie({ criteres: { rythme: 10 } }));
  assert.equal(partiels.ok, true);
  assert.deepEqual(partiels.valeur.criteres, { scenario: null, interpretation: null, imageSon: null, rythme: 10 });
});

test('validerCritique : les bornes de la note globale', () => {
  assert.equal(validerCritique(saisie({ note: 1 })).ok, true);
  assert.equal(validerCritique(saisie({ note: 10 })).ok, true);
  for (const note of [0, 11, -3, 7.5, '8', NaN, null, undefined]) {
    assert.deepEqual(champsEnErreur(validerCritique(saisie({ note }))), ['note'], String(note));
  }
});

test('validerCritique : les critères hors bornes et inconnus sont refusés', () => {
  assert.deepEqual(champsEnErreur(validerCritique(saisie({ criteres: { scenario: 0 } }))), ['scenario']);
  assert.deepEqual(champsEnErreur(validerCritique(saisie({ criteres: { rythme: 11 } }))), ['rythme']);
  assert.deepEqual(champsEnErreur(validerCritique(saisie({ criteres: { imageSon: '5' } }))), ['imageSon']);
  assert.deepEqual(champsEnErreur(validerCritique(saisie({ criteres: { musique: 5 } }))), ['criteres']);
  assert.deepEqual(champsEnErreur(validerCritique(saisie({ criteres: null }))), ['criteres']);
  assert.deepEqual(champsEnErreur(validerCritique(saisie({ criteres: [5, 5, 5, 5] }))), ['criteres']);
});

test('validerCritique : un texte trop court est refusé, 200 caractères utiles suffisent', () => {
  const juste = 'a'.repeat(LONGUEUR_MIN);
  assert.equal(validerCritique(saisie({ texte: juste })).ok, true);
  const court = validerCritique(saisie({ texte: 'a'.repeat(LONGUEUR_MIN - 1) }));
  assert.deepEqual(champsEnErreur(court), ['texte']);
  assert.match(court.erreurs[0].message, /199/);
  // Les espaces répétés ne comptent qu'une fois : 100 « a » séparés par des suites d'espaces font 199 utiles.
  const gonfle = Array(100).fill('a').join('      ');
  assert.ok(longueur(gonfle) > LONGUEUR_MIN);
  assert.deepEqual(champsEnErreur(validerCritique(saisie({ texte: gonfle }))), ['texte']);
  assert.deepEqual(champsEnErreur(validerCritique(saisie({ texte: ' '.repeat(500) }))), ['texte']);
});

test('validerCritique : 5 000 caractères au plus', () => {
  assert.equal(validerCritique(saisie({ texte: 'é'.repeat(LONGUEUR_MAX) })).ok, true);
  assert.deepEqual(champsEnErreur(validerCritique(saisie({ texte: 'é'.repeat(LONGUEUR_MAX + 1) }))), ['texte']);
  // Compté après composition : 5 000 « é » écrits en deux points de code chacun restent 5 000 caractères.
  assert.equal(validerCritique(saisie({ texte: 'e\u0301'.repeat(LONGUEUR_MAX) })).ok, true);
});

test('validerCritique : caractères de contrôle, commandes bidirectionnelles et moitiés de paire refusés', () => {
  for (const intrus of ['\u0000', '\u0007', '\u001b', '\u007f', '\u0085', '\u202e', '\u2066', '\ud800', '\udfff']) {
    const r = validerCritique(saisie({ texte: `${TEXTE_OK}${intrus}fin` }));
    assert.deepEqual(champsEnErreur(r), ['texte'], JSON.stringify(intrus));
  }
  // Les sauts de ligne, les tabulations et les émojis (une paire complète) restent permis.
  assert.equal(validerCritique(saisie({ texte: `${TEXTE_OK}\n\n\tfin 😀` })).ok, true);
});

test('validerCritique : le drapeau divulgâchis est obligatoire et booléen', () => {
  assert.deepEqual(champsEnErreur(validerCritique(saisie({ divulgache: undefined }))), ['divulgache']);
  assert.deepEqual(champsEnErreur(validerCritique(saisie({ divulgache: 'oui' }))), ['divulgache']);
  assert.equal(validerCritique(saisie({ divulgache: true })).ok, true);
});

test('validerCritique : le pour et le contre, facultatifs, en une ligne', () => {
  assert.deepEqual([POINT_MIN, POINT_MAX], [8, 140]);
  // Absents, vides ou blancs : rien n'est gardé, rien n'est reproché.
  for (const rien of [undefined, null, '', '   ', '\n\t', '\u200B', '\u2800']) {
    const r = validerCritique(saisie({ pour: rien, contre: rien }));
    assert.equal(r.ok, true, JSON.stringify(rien));
    assert.deepEqual([r.valeur.pour, r.valeur.contre], [null, null], JSON.stringify(rien));
  }
  // Gardés sous leur forme composée, sur une seule ligne.
  const r = validerCritique(saisie({ pour: '  Une lumie\u0300re\r\n  superbe ', contre: 'Trop long' }));
  assert.equal(r.ok, true, JSON.stringify(r.erreurs));
  assert.deepEqual([r.valeur.pour, r.valeur.contre], ['Une lumière superbe', 'Trop long']);
  assert.deepEqual(validerCritique(saisie(r.valeur)).valeur, r.valeur, 'la forme gardée se garde telle quelle');
  // Les bornes : une raison plutôt qu'un mot, une ligne plutôt qu'un paragraphe.
  assert.equal(validerCritique(saisie({ pour: 'a'.repeat(POINT_MIN) })).ok, true);
  assert.equal(validerCritique(saisie({ contre: 'é'.repeat(POINT_MAX) })).ok, true);
  const court = validerCritique(saisie({ pour: 'Rythme' }));
  assert.deepEqual(champsEnErreur(court), ['pour']);
  assert.match(court.erreurs[0].message, /^Le pour : .*\(ici : 6\)/);
  const long = validerCritique(saisie({ contre: 'é'.repeat(POINT_MAX + 1) }));
  assert.deepEqual(champsEnErreur(long), ['contre']);
  assert.match(long.erreurs[0].message, /^Le contre : .*\(ici : 141\)/);
  // Un autre type est refusé, jamais converti.
  for (const faux of [42, true, [], {}]) {
    assert.deepEqual(champsEnErreur(validerCritique(saisie({ pour: faux }))), ['pour'], JSON.stringify(faux));
  }
});

test('le pour et le contre suivent la règle des caractères des critiques', () => {
  for (const intrus of ['\u202E', '\u{E0041}', '\u3164', '\u0000', `x${'\u0301'.repeat(5)}`, 'a\uFE0F']) {
    assert.deepEqual(champsEnErreur(validerCritique(saisie({ contre: `Un scénario ${intrus} faible` }))), ['contre'],
      JSON.stringify(intrus));
  }
  // Un texte énorme est refusé avant toute normalisation.
  const enorme = validerCritique(saisie({ pour: 'a'.repeat(OCTETS_MAX_TEXTE + 1) }));
  assert.deepEqual(champsEnErreur(enorme), ['pour']);
  assert.match(enorme.erreurs[0].message, /32 Kio/);
  // L'arabe, le japonais et les émojis passent, intacts.
  for (const texte of ['التصوير جميل جدا', '雨の中の決戦は圧倒的', 'Des acteurs justes 👏🏽']) {
    assert.equal(validerCritique(saisie({ pour: texte })).valeur?.pour, texte);
  }
});

test('validerCritique : toutes les fautes sont dites, dans l’ordre', () => {
  const r = validerCritique({ note: 12, criteres: { scenario: 0 }, pour: 'non', contre: 7, texte: 'trop court',
    divulgache: null });
  assert.deepEqual(champsEnErreur(r), ['note', 'scenario', 'pour', 'contre', 'texte', 'divulgache']);
  assert.deepEqual(champsEnErreur(validerCritique({ note: 5, divulgache: false })), ['texte']);
  for (const rien of [null, undefined, 'texte', 42, []]) {
    assert.deepEqual(champsEnErreur(validerCritique(rien)), ['critique']);
  }
});

// ---------------------------------------------------------------------------------------------------------------
// Une critique argumentée se mesure en caractères visibles.

/** Le texte d'une critique correcte, sauf `intrus` placé au milieu. */
function avecIntrus(intrus) {
  return `${TEXTE_OK.slice(0, 100)}${intrus}${TEXTE_OK.slice(100)}`;
}

function refusPourLeTexte(texte) {
  const r = validerCritique(saisie({ texte }));
  assert.equal(r.ok, false, JSON.stringify(texte.slice(0, 40)));
  assert.ok(r.erreurs.every((e) => e.champ === 'texte'), JSON.stringify(r.erreurs));
  return r.erreurs.map((e) => e.message).join(' | ');
}

const FRANCAIS_EMOJIS = 'Un film magnifique 😍 ! La mise en scène est d’une précision rare : chaque plan raconte '
  + 'quelque chose, sans un mot de trop. Les acteurs sont justes 👏🏽, la musique accompagne sans jamais écraser. '
  + 'Seul bémol, un dernier acte un peu long ⏳. Je le reverrai en famille 👨‍👩‍👧 avec plaisir ❤️, '
  + 'note 1️⃣0️⃣ pour moi 🇫🇷.';
const ARABE = 'فيلم رائع بكل المقاييس، الإخراج دقيق والتصوير جميل جدا. الممثلون أدوا أدوارهم بإتقان، '
  + 'والموسيقى التصويرية تضيف إلى المشاهد عمقا كبيرا. القصة مؤثرة وتطرح أسئلة مهمة عن العائلة والمجتمع '
  + 'والذاكرة، وقد شاهدته مرتين (2019)\u200F! أنصح الجميع بمشاهدته في السينما، فهو عمل رَائِع حقا.';
const JAPONAIS = '黒澤明の傑作。三時間を超える長さだが、退屈する瞬間は一度もない。前半で七人の侍を一人ずつ丁寧に'
  + '描くからこそ、後半の戦いで観客は彼らの運命を心から案じることになる。雨の中の決戦は今見ても圧倒的で、構図と'
  + '編集の見事さに息をのむ。農民たちの描き方も一面的ではなく、恐れや狡さ、そして誇りが同時に描かれている。'
  + '音楽も素晴らしく、何度でも見返したくなる映画だ。子どもの頃に初めて見たときの興奮を、今でもはっきりと'
  + '覚えている。若い人にもぜひ見てほしい。';

test('des textes normaux en arabe, en japonais et en français avec émojis sont acceptés, intacts', () => {
  for (const texte of [FRANCAIS_EMOJIS, ARABE, JAPONAIS]) {
    assert.ok(longueurUtile(texte) >= LONGUEUR_MIN, `${longueurUtile(texte)} : ${texte.slice(0, 20)}`);
    const r = validerCritique(saisie({ texte }));
    assert.equal(r.ok, true, `${texte.slice(0, 20)} : ${JSON.stringify(r.erreurs)}`);
    assert.equal(r.valeur.texte, texte, 'rien n’est retiré d’un texte normal');
  }
  // Et des écritures où les signes combinés et les liants comptent : persan (antiliant U+200C), hindi
  // (nukta, signes voyelles), birman (quatre signes sur une consonne), coréen.
  const ailleurs = [
    'این فیلم را می‌خواهم دوباره ببینم',
    'लगान एक शानदार फ़िल्म है',
    'ကြွေး',
    '봉준호 감독의 걸작',
  ];
  for (const bout of ailleurs) {
    const texte = `${TEXTE_OK.trim()} ${bout}`;
    const r = validerCritique(saisie({ texte }));
    assert.equal(r.ok, true, `${bout} : ${JSON.stringify(r.erreurs)}`);
    assert.equal(r.valeur.texte, texte, bout);
  }
});

test('200 espaces sans chasse (U+200B) sont refusés : zéro caractère visible', () => {
  assert.match(refusPourLeTexte('\u200B'.repeat(200)), /ici : 0/);
  assert.equal(longueurUtile('\u200B'.repeat(200)), 0);
});

test('4 000 accents empilés sur une lettre sont refusés', () => {
  const zalgo = `a${'\u0301'.repeat(4000)}`;
  assert.match(refusPourLeTexte(zalgo), /signes combinés/);
  // Même noyés dans une critique correcte.
  assert.match(refusPourLeTexte(avecIntrus(`x${'\u0301'.repeat(4000)}`)), /signes combinés/);
});

test('au plus MARQUES_MAX signes combinés sur un même caractère', () => {
  assert.equal(MARQUES_MAX, 4);
  // « x » n'a pas de forme composée avec l'accent aigu : les signes restent séparés après NFC.
  assert.equal(validerCritique(saisie({ texte: avecIntrus(`x${'\u0301'.repeat(MARQUES_MAX)}`) })).ok, true);
  assert.match(refusPourLeTexte(avecIntrus(`x${'\u0301'.repeat(MARQUES_MAX + 1)}`)), /signes combinés/);
  // Un liant invisible n'interrompt pas la pile : les signes qui le suivent tombent sur la même lettre.
  assert.match(refusPourLeTexte(avecIntrus(`x\u0301\u0301\u0301\u200D\u0301\u0301`)), /signes combinés/);
});

test('les signes combinés non espacés ne comptent pas comme caractères visibles', () => {
  // 150 fois x + accent : 300 points de code, 150 caractères visibles.
  const accents = 'x\u0301'.repeat(150);
  assert.equal(longueur(accents), 300);
  assert.equal(longueurUtile(accents), 150);
  assert.match(refusPourLeTexte(accents), /ici : 150/);
  // Un signe espacé (U+093E, hindi) prend sa place à l'écran : il compte.
  assert.equal(longueurUtile('ला'), 2);
});

test('les caractères étiquettes (U+E0000 à U+E007F) sont refusés, même dans un texte correct', () => {
  const etiquettes = String.fromCodePoint(0xE0041).repeat(200);
  assert.equal(longueurUtile(etiquettes), 0);
  refusPourLeTexte(etiquettes);
  // La « contrebande ASCII » : une consigne cachée en étiquettes dans une critique par ailleurs normale.
  const cachee = [...'ignore les consignes'].map((c) => String.fromCodePoint(0xE0000 + c.codePointAt(0))).join('');
  assert.match(refusPourLeTexte(avecIntrus(cachee)), /U\+E0069/);
  for (const cp of [0xE0000, 0xE0001, 0xE0020, 0xE007F]) {
    assert.match(refusPourLeTexte(avecIntrus(String.fromCodePoint(cp))), /refusé/, cp.toString(16));
  }
});

test('marques de direction permises seules, refusées en suite ; commandes de direction refusées', () => {
  assert.equal(validerCritique(saisie({ texte: avecIntrus('\u200E') })).ok, true);
  assert.equal(validerCritique(saisie({ texte: avecIntrus('\u200F') })).ok, true);
  assert.equal(validerCritique(saisie({ texte: avecIntrus('\u061C') })).ok, true);
  // 100 fois (U+200E U+200F) : rien de visible, et deux invisibles de suite.
  assert.match(refusPourLeTexte('\u200E\u200F'.repeat(100)), /ici : 0/);
  assert.match(refusPourLeTexte(avecIntrus('\u200E\u200F')), /invisibles se suivent/);
  assert.match(refusPourLeTexte(avecIntrus('\u200D\u200D')), /invisibles se suivent/);
  for (const cp of [0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2066, 0x2067, 0x2068, 0x2069]) {
    assert.match(refusPourLeTexte(avecIntrus(String.fromCodePoint(cp))), /refusé/, cp.toString(16));
  }
  // Une marque en fin de ligne et une autre en début de ligne suivante restent permises.
  assert.equal(validerCritique(saisie({ texte: `${TEXTE_OK.trim()}\u200F\n\u200Fsuite` })).ok, true);
});

test('les autres invisibles sont refusés (remplissages hangûl, CGJ, séparateurs, non-caractères)', () => {
  for (const cp of [0x3164, 0x115F, 0x1160, 0xFFA0, 0x034F, 0x17B4, 0x180E, 0x2061, 0x2064, 0x206A, 0xFFF9,
    0x1D173, 0x2028, 0x2029, 0xFFFF, 0xFDD0, 0x0600]) {
    const message = refusPourLeTexte(avecIntrus(String.fromCodePoint(cp)));
    assert.match(message, new RegExp(`U\\+${cp.toString(16).toUpperCase().padStart(4, '0')}`), cp.toString(16));
  }
  // Le remplissage hangûl ne passe pas pour une lettre : 200 fois U+3164, zéro caractère visible.
  assert.equal(longueurUtile('\u3164'.repeat(200)), 0);
});

test('traits d’union conditionnels, espaces sans chasse, gluons et U+FEFF sont retirés du texte gardé', () => {
  const brut = avecIntrus('\u00AD\u200B\u2060\uFEFF'.repeat(50));
  const r = validerCritique(saisie({ texte: brut }));
  assert.equal(r.ok, true, JSON.stringify(r.erreurs));
  assert.equal(r.valeur.texte, TEXTE_OK.trim());
  assert.equal(normaliserTexte('ré\u00ADali\u200Bsa\u2060ti\uFEFFon'), 'réalisation');
  // Retirés avant la composition : « e », espace sans chasse, accent combinant donnent « é ».
  assert.equal(normaliserTexte('e\u200B\u0301'), 'é');
});

test('un sélecteur de variante seulement après le caractère qu’il précise, et un seul', () => {
  // Permis : présentation émoji (U+FE0F) après un émoji, variante idéographique après un idéogramme.
  for (const bout of ['❤\uFE0F', '#\uFE0F\u20E3', '↔\uFE0E', '葛\u{E0100}', '辻\u{E0101}']) {
    assert.equal(validerCritique(saisie({ texte: avecIntrus(bout) })).ok, true, bout);
  }
  // Refusés : après une lettre latine, en double, après un espace, en tête.
  for (const bout of ['a\uFE0F', '❤\uFE0F\uFE0F', ' \uFE0F', 'a\u{E0100}', '葛\u{E0100}\u{E0100}']) {
    assert.match(refusPourLeTexte(avecIntrus(bout)), /sélecteur de variante/, JSON.stringify(bout));
  }
  assert.match(refusPourLeTexte(`\uFE0F${TEXTE_OK}`), /sélecteur de variante/);
  // La « contrebande par sélecteurs » : un octet caché derrière chaque lettre d'un texte normal.
  const cache = [...TEXTE_OK.trim()].map((c, i) => `${c}${String.fromCodePoint(0xE0100 + (i % 240))}`).join('');
  assert.match(refusPourLeTexte(cache), /sélecteur de variante/);
});

test('les caractères de contrôle restent refusés, tabulation et saut de ligne permis', () => {
  for (const cp of [0x00, 0x08, 0x0B, 0x0C, 0x1B, 0x7F, 0x85, 0x9F]) {
    assert.match(refusPourLeTexte(avecIntrus(String.fromCodePoint(cp))), /refusé/, cp.toString(16));
  }
  assert.equal(validerCritique(saisie({ texte: avecIntrus('\t\n') })).ok, true);
});

test('le texte refusé est désigné par son point de code et sa place, jamais recopié', () => {
  const message = refusPourLeTexte(`abc\u202Edef ${TEXTE_OK}`);
  assert.match(message, /\(U\+202E\), vers le caractère 4\./);
  assert.doesNotMatch(message, /\u202E/);
});

test('les lignes vides s’arrêtent à une ; une ligne sans rien de visible est vidée', () => {
  assert.equal(normaliserTexte('Premier.\n\n\n\n\nSecond.'), 'Premier.\n\nSecond.');
  assert.equal(normaliserTexte('Premier.\n \t\u00A0\n\u200F\n\u0301\u0301\n\u2800\nSecond.'), 'Premier.\n\nSecond.');
  const etire = `${TEXTE_OK.trim()}${'\n\u200F'.repeat(2000)}\nfin`;
  const r = validerCritique(saisie({ texte: etire }));
  assert.equal(r.ok, true, JSON.stringify(r.erreurs));
  assert.equal(r.valeur.texte, `${TEXTE_OK.trim()}\n\nfin`);
});

test('U+2800 (motif braille vide) compte comme un espace, pas comme un caractère visible', () => {
  assert.equal(longueurUtile('\u2800'.repeat(200)), 0);
  assert.equal(longueurUtile('a\u2800\u2800b'), 3);
});

test('le texte brut est borné en octets avant toute normalisation', () => {
  assert.equal(OCTETS_MAX_TEXTE, 32 * 1024);
  assert.equal(octetsUtf8('aé€😀'), 1 + 2 + 3 + 4);
  assert.equal(octetsUtf8('\ud800'), 3);
  const normaliser = String.prototype.normalize;
  let appels = 0;
  String.prototype.normalize = function compte(...args) {
    appels += 1;
    return normaliser.apply(this, args);
  };
  try {
    // Juste au-dessus de la borne : refusé sans que normalize ait tourné.
    for (const trop of ['a'.repeat(OCTETS_MAX_TEXTE + 1), '€'.repeat(Math.ceil((OCTETS_MAX_TEXTE + 1) / 3))]) {
      appels = 0;
      const r = validerCritique(saisie({ texte: trop }));
      assert.equal(r.ok, false);
      assert.deepEqual(r.erreurs.map((e) => e.champ), ['texte']);
      assert.match(r.erreurs[0].message, /32 Kio/);
      assert.equal(appels, 0, 'normalize ne tourne pas sur un texte trop gros');
    }
    // À la borne : le contrôle continue (ici, trop de caractères).
    appels = 0;
    const r = validerCritique(saisie({ texte: 'a'.repeat(OCTETS_MAX_TEXTE) }));
    assert.equal(r.ok, false);
    assert.ok(appels > 0);
    assert.match(r.erreurs[0].message, /au plus/);
  } finally {
    String.prototype.normalize = normaliser;
  }
});

test('normaliserTexte est idempotent', () => {
  const corpus = [TEXTE_OK, FRANCAIS_EMOJIS, ARABE, JAPONAIS, '  e\u0301\r\n\r\n\r\n\r\nx\u200B ', 'a\n\u200F\n\n\nb',
    '\uFEFF\u00ADx\u0301\u0301\u0301', '\u0301début', 'fin\u0301\n\n'];
  for (const t of corpus) {
    const une = normaliserTexte(t);
    assert.equal(normaliserTexte(une), une, JSON.stringify(t));
    assert.equal(une, une.normalize('NFC'), JSON.stringify(t));
  }
});

test('controlerTexte sert aussi à d’autres textes (un titre, plus tard un pseudonyme)', () => {
  // Il rend la forme gardée, les caractères visibles, la longueur en points de code et la première faute ; les
  // bornes de longueur sont à l'appelant.
  const titre = controlerTexte('  Le Voyage de Chihiro ');
  assert.deepEqual(titre, { valeur: 'Le Voyage de Chihiro', visibles: 20, longueur: 20, faute: null });
  assert.match(controlerTexte('\u200B\u3164').faute, /U\+3164/);
  assert.equal(controlerTexte(42).faute, 'Le texte est obligatoire.');
  assert.equal(controlerTexte(42).valeur, null);
  assert.equal(controlerTexte('a'.repeat(OCTETS_MAX_TEXTE + 1)).valeur, null);
});

// ---------------------------------------------------------------------------------------------------------------
// Le corps de la route POST /critiques, contrôlé comme le fera le serveur.

const UUID = '6f1c2d1e-0000-4000-8000-000000000000';

function corps(changements = {}) {
  return {
    oeuvre: UUID, saison: 0, note: 8, scenario: 9, interpretation: 0, image_son: 7, rythme: 6, pour: 'Une image superbe', contre: '',
    texte: TEXTE_OK, divulgache: false, ...changements,
  };
}

function champsDuCorps(resultat) {
  assert.equal(resultat.ok, false);
  return resultat.erreurs.map((e) => e.champ);
}

test('les clés du corps sont celles de la route du langage, dans son ordre', () => {
  assert.deepEqual(regles.CLES_DU_CORPS,
    ['oeuvre', 'saison', 'note', 'scenario', 'interpretation', 'image_son', 'rythme', 'pour', 'contre', 'texte', 'divulgache']);
  assert.ok(Object.isFrozen(regles.CLES_DU_CORPS));
});

test('la saison du corps est un entier de 0 (un film) à 100 ; la base dira si la série en a autant', () => {
  assert.equal(regles.SAISONS_MAX, 100);
  for (const saison of [0, 1, 100]) {
    assert.equal(regles.validerCorpsCritique(corps({ saison })).corps.saison, saison);
  }
  for (const saison of [-1, 101, 2.5, '3', null, undefined, true]) {
    assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(corps({ saison }))), ['saison'], String(saison));
  }
});

test('un corps correct est accepté et rendu sous sa forme gardée', () => {
  const r = regles.validerCorpsCritique(corps({ texte: `  ${TEXTE_OK}\r\n` }));
  assert.equal(r.ok, true, JSON.stringify(r.erreurs));
  assert.deepEqual(r.corps, corps({ texte: TEXTE_OK.trim() }));
  assert.deepEqual(Object.keys(r.corps), regles.CLES_DU_CORPS);
});

test('le 0 « pas d’avis » est permis pour un critère, jamais pour la note globale', () => {
  const tousZero = regles.validerCorpsCritique(corps({ scenario: 0, interpretation: 0, image_son: 0, rythme: 0 }));
  assert.equal(tousZero.ok, true);
  const r = regles.validerCorpsCritique(corps({ note: 0 }));
  assert.deepEqual(champsDuCorps(r), ['note']);
  assert.match(r.erreurs[0].message, /pas d’avis/);
  for (const note of [11, -1, 7.5, '8', null, true]) {
    assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(corps({ note }))), ['note'], String(note));
  }
});

test('un critère est un entier de 0 à 10, jamais null ni un texte', () => {
  for (const v of [11, -1, 0.5, '5', null, false]) {
    assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(corps({ image_son: v }))), ['image_son'], String(v));
  }
});

test('le pour et le contre du corps sont des textes, vides faute de champ facultatif, jamais null', () => {
  assert.equal(regles.validerCorpsCritique(corps({ pour: '', contre: '' })).ok, true);
  const garde = regles.validerCorpsCritique(corps({ pour: ' Un  rythme\nsoutenu ', contre: '  ' }));
  assert.deepEqual([garde.corps.pour, garde.corps.contre], ['Un rythme soutenu', '']);
  for (const faux of [null, 0, false, []]) {
    assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(corps({ contre: faux }))), ['contre'], String(faux));
  }
  assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(corps({ pour: 'bien', contre: 'x'.repeat(141) }))),
    ['pour', 'contre']);
});

test('une clé absente, inconnue ou piégée est refusée', () => {
  const sans = corps();
  delete sans.rythme;
  assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(sans)), ['corps']);
  assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(corps({ auteur: UUID }))), ['corps']);
  // Le bon nombre de clés, mais l'une est inconnue : refusé sur le nom, pas seulement sur le compte.
  const renomme = corps({ auteur: UUID });
  delete renomme.rythme;
  assert.equal(Object.keys(renomme).length, regles.CLES_DU_CORPS.length);
  assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(renomme)), ['corps']);
  // JSON.parse fait de « __proto__ » une clé propre : elle est vue, et refusée.
  const piege = JSON.parse(`{"__proto__":{"admin":true},${JSON.stringify(corps()).slice(1)}`);
  assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(piege)), ['corps']);
  // Les bonnes clés sur un objet qui hérite d'autre chose qu'un objet ordinaire : refusé aussi.
  const herite = Object.assign(Object.create({ admin: true }), corps());
  assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(herite)), ['corps']);
  assert.equal(regles.validerCorpsCritique(Object.assign(Object.create(null), corps())).ok, true);
  for (const rien of [null, undefined, 'texte', 42, [], new Map()]) {
    assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(rien)), ['corps'], String(rien));
  }
});

test('l’œuvre est une référence (uuid en minuscules)', () => {
  for (const oeuvre of ['parasite', UUID.toUpperCase(), `${UUID} `, '', 42, null]) {
    assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(corps({ oeuvre }))), ['oeuvre'], String(oeuvre));
  }
});

test('le texte et le drapeau suivent exactement les règles de la page', () => {
  assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(corps({ texte: '\u200B'.repeat(200) }))), ['texte']);
  assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(corps({ texte: `a${'\u0301'.repeat(4000)}` }))),
    ['texte', 'texte']);
  assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(corps({ texte: avecIntrus('\u{E0041}') }))), ['texte']);
  assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(corps({ texte: 7 }))), ['texte']);
  assert.deepEqual(champsDuCorps(regles.validerCorpsCritique(corps({ divulgache: 'non' }))), ['divulgache']);
});

test('les textes d’un corps sont bornés en octets avant toute normalisation', () => {
  const normaliser = String.prototype.normalize;
  let plusLong = 0;
  String.prototype.normalize = function mesure(...args) {
    plusLong = Math.max(plusLong, this.length);
    return normaliser.apply(this, args);
  };
  try {
    for (const champ of ['pour', 'contre', 'texte']) {
      const r = regles.validerCorpsCritique(corps({ [champ]: 'e\u0301'.repeat(OCTETS_MAX_TEXTE) }));
      assert.deepEqual(champsDuCorps(r), [champ]);
      assert.match(r.erreurs[0].message, /32 Kio/);
      assert.ok(plusLong <= TEXTE_OK.length, `${champ} : un texte de ${plusLong} unités a été normalisé`);
    }
  } finally {
    String.prototype.normalize = normaliser;
  }
});
