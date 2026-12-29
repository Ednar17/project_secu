// Les jetons tiennent leurs promesses, calculées depuis la feuille elle-même : contrastes, repli, textes fluides, robinet.
//
// L'image : un correcteur qui refait le calcul au lieu de croire la copie. On lit les formules de jetons.css, on les calcule avec
// graphique/couleur.js, et l'on compare avec ce qui est écrit.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

import { contraste, depuisOklch, melangerCouleurs } from '../../graphique/couleur.js';

const FEUILLE = readFileSync(new URL('../../mouvements/jetons.css', import.meta.url), 'utf8').replaceAll('\r\n', '\n');
const texte = FEUILLE.replace(/\/\*[\s\S]*?\*\//g, '');
/** Le premier : un site qui n'a choisi que ses teintes. */
const PERSONNALITES = ['', 'unisson', 'revue', 'laboratoire'];
const RUBRIQUES = ['monde', 'algerie', 'guerres', 'ia', 'science', 'sante'];
const LOIS = ['newton', 'einstein', 'changee'];

const paires = (bloc) => Object.fromEntries([...bloc.matchAll(/(--[a-z\d-]+)\s*:\s*([^;]+);/g)].map(([, nom, valeur]) => [nom, valeur.trim()]));
/** Ce qu'il y a entre les accolades qui suivent `debut`. */
function bloc(debut, depuis = 0) {
  const ou = texte.indexOf(debut, depuis);
  assert.notEqual(ou, -1, `« ${debut} » a disparu de jetons.css`);
  let profondeur = 0;
  for (let i = texte.indexOf('{', ou); i < texte.length; i += 1) {
    profondeur += { '{': 1, '}': -1 }[texte[i]] ?? 0;
    if (profondeur === 0) {
      return texte.slice(texte.indexOf('{', ou) + 1, i);
    }
  }
  return assert.fail('accolade non fermée');
}

const TEINTES = paires(bloc(':root {', texte.indexOf('[data-bascule] {')));
const COMMUNES = paires(bloc('@supports (color: light-dark(red, red))'));
const REPLI = paires(bloc(':root {', texte.indexOf('--teinte-accent:')));
/** Les couleurs d'une personnalité : les siennes, par-dessus celles de tout le monde. */
const palette = (nom) => (nom === '' ? COMMUNES : { ...COMMUNES, ...paires(bloc(`[data-personnalite='${nom}'] {`, texte.lastIndexOf('@supports'))) });

/** Coupe aux virgules qui ne sont pas dans une parenthèse. */
const couper = (liste) => liste.split(/,(?![^(]*\))/).map((m) => m.trim());
/** Le contenu d'une fonction qui occupe toute la valeur, ou null. */
const dans = (valeur, nom) => (valeur.startsWith(`${nom}(`) ? valeur.slice(nom.length + 1, -1) : null);

/** Calcule un jeton de couleur : « #rrggbb ». */
function couleur(nom, theme, jetons, teintes = TEINTES) {
  const calculer = (valeur) => {
    const autre = dans(valeur, 'var');
    if (autre !== null) {
      return couleur(autre, theme, jetons, teintes);
    }
    const faces = dans(valeur, 'light-dark');
    if (faces !== null) {
      const [clair, sombre] = faces.split(/,\s*(?=oklch)/);
      return calculer(theme === 'clair' ? clair : sombre);
    }
    const melange = dans(valeur, 'color-mix');
    if (melange !== null) {
      const [espace, a, b] = couper(melange);
      const [, ajout, part] = /^(.*) (\d+)%$/.exec(b);
      assert.equal(espace, 'in oklab');
      return melangerCouleurs(calculer(a), calculer(ajout), Number(part) / 100);
    }
    const chiffres = dans(valeur, 'oklch').replace(/var\((--teinte-[a-z]+)\)/g, (_, n) => teintes[n]).split(/\s+/).map(Number);
    assert.equal(chiffres.length, 3, `${nom} : ${valeur}`);
    return depuisOklch([chiffres[0], chiffres[1], (chiffres[2] * Math.PI) / 180]);
  };
  return calculer(jetons[nom]);
}

const SURFACES = ['fond', 'surface', 'surface-haute'];
// Le texte (ou le bord), ce qu'il y a dessous, et le contraste qu'il faut : 7 pour lire longtemps, 4,5 pour tout texte, 3 pour le bord
// d'une commande (WCAG 2.2). Sur plusieurs fonds, c'est le pire qui compte.
const EXIGENCES = [
  ['encre', 'surfaces', 7, SURFACES], ['encre', 'survol', 7], ['discret', 'surfaces', 4.5, SURFACES], ['discret', 'accent-doux', 4.5],
  ['accent', 'surfaces', 4.5, SURFACES], ['accent', 'accent-doux', 4.5], ['sur-accent', 'accent', 4.5], ['sur-accent', 'accent-survol', 4.5],
  ['danger', 'surfaces', 4.5, SURFACES], ['reussite', 'surfaces', 4.5, SURFACES], ['attention', 'surfaces', 4.5, SURFACES],
  ['bord', 'surfaces', 3, SURFACES],
];
const mesurer = ([encre, sur, , fonds = [sur]], theme, jetons, teintes) => Math.min(...fonds.map((fond) => contraste(
  couleur(`--couleur-${encre}`, theme, jetons, teintes), couleur(`--couleur-${fond}`, theme, jetons, teintes))));
/** Arrondi vers le bas : un 4,49 ne s'écrit pas 4,5. */
const ecrire = (n) => (Math.floor(n * 10) / 10).toFixed(1).replace('.', ',').padStart(5);

test('les contrastes tiennent, dans les deux thèmes et chaque personnalité, et le tableau de la feuille est juste', () => {
  const lignes = EXIGENCES.map((exigence) => {
    const [encre, sur, exige] = exigence;
    const nombres = PERSONNALITES.map((nom) => ['clair', 'sombre'].map((theme) => {
      const obtenu = mesurer(exigence, theme, palette(nom));
      assert.ok(obtenu >= exige, `${encre} sur ${sur}, ${nom}, ${theme} : ${obtenu.toFixed(2)} au lieu de ${exige}`);
      return ecrire(obtenu);
    }).join('  '));
    return `     ${`${encre} / ${sur}`.padEnd(28)}${ecrire(exige)}  ${nombres.join('  ')}`;
  });
  assert.ok(FEUILLE.includes(lignes.join('\n')), `le tableau à écrire dans jetons.css :\n${lignes.join('\n')}`);
});

test('chaque rubrique et chaque loi peut servir d’accent : les mêmes contrastes', () => {
  for (const [nom, couleurs] of [['revue', RUBRIQUES.map((r) => `--rubrique-${r}`)], ['laboratoire', LOIS.map((l) => `--loi-${l}`)]]) {
    for (const accent of couleurs) {
      const jetons = { ...palette(nom), '--couleur-accent': `var(${accent})` };
      for (const exigence of EXIGENCES.filter(([, sur, , fonds]) => [sur, ...fonds ?? []].some((f) => f.startsWith('accent')) || fonds)) {
        for (const theme of ['clair', 'sombre']) {
          const obtenu = mesurer(exigence, theme, jetons);
          assert.ok(obtenu >= exigence[2], `${accent}, ${exigence[0]} sur ${exigence[1]}, ${theme} : ${obtenu.toFixed(2)}`);
        }
      }
    }
  }
  for (const rubrique of RUBRIQUES.slice(1)) {
    assert.equal(bloc(`[data-personnalite='revue'][data-rubrique='${rubrique}']`).trim(), `--couleur-accent: var(--rubrique-${rubrique});`);
  }
});

test('tourner une teinte ne casse jamais un contraste : le tour du cercle, de quinze en quinze degrés', () => {
  for (let teinte = 0; teinte < 360; teinte += 15) {
    for (const exigence of EXIGENCES) {
      for (const theme of ['clair', 'sombre']) {
        const obtenu = mesurer(exigence, theme, COMMUNES, { '--teinte-fond': teinte, '--teinte-accent': teinte });
        assert.ok(obtenu >= exigence[2], `${exigence[0]} sur ${exigence[1]}, teinte ${teinte}, ${theme} : ${obtenu.toFixed(2)}`);
      }
    }
  }
});

test('les palettes sont celles de la direction de design, au numéro près', () => {
  // Des numéros recopiés de ses tableaux : clair, puis sombre. Un décalage ici, et deux documents se contredisent.
  for (const [nom, jeton, clair, sombre] of [
    ['unisson', '--couleur-accent', '#c12a16', '#fc8365'], ['unisson', '--couleur-fond', '#f5f7f9', '#110c0b'], ['unisson', '--couleur-bord', '#72787e', '#897d7b'],
    ['revue', '--couleur-fond', '#f5f7f9', '#0a0e16'], ['revue', '--couleur-encre', '#0f141d', '#eceef4'], ['revue', '--rubrique-monde', '#0b58bb', '#8cbefd'],
    ['revue', '--rubrique-algerie', '#036d38', '#6ad895'], ['revue', '--rubrique-guerres', '#b71a18', '#fd8072'], ['revue', '--rubrique-ia', '#8138b4', '#d2a5f4'],
    ['revue', '--rubrique-science', '#076675', '#5ad5e3'], ['revue', '--rubrique-sante', '#4d6510', '#bcd566'],
    ['laboratoire', '--couleur-accent', '#875806', '#fbc952'], ['laboratoire', '--couleur-surface-haute', '#e6ecf3', '#1b2035'],
    ['laboratoire', '--couleur-discret', '#4b5266', '#aeb4c5'], ['laboratoire', '--loi-newton', '#0c5eb8', '#6bb9f8'],
    ['laboratoire', '--loi-einstein', '#875806', '#fbc952'], ['laboratoire', '--loi-changee', '#b31572', '#fb7cbd'],
  ]) {
    assert.deepEqual(['clair', 'sombre'].map((theme) => couleur(jeton, theme, palette(nom))), [clair, sombre], `${nom}, ${jeton}`);
  }
});

test('« plus de contraste » : le texte discret et les traits prennent l’encre', () => {
  const plus = paires(bloc('@media (prefers-contrast: more)'));
  assert.deepEqual(plus, { '--couleur-discret': 'var(--couleur-encre)', '--couleur-trait': 'var(--couleur-encre)', '--couleur-bord': 'var(--couleur-encre)' });
});

test('le repli d’un vieux navigateur est le thème sombre sans nom, au numéro près, et ne manque de rien', () => {
  // Le voile a une transparence : il s'écrit à la main.
  const simples = Object.keys(COMMUNES).filter((nom) => nom !== '--couleur-voile');
  const attendu = simples.map((nom) => `    ${nom}: ${couleur(nom, 'sombre', COMMUNES)};`).join('\n');
  assert.deepEqual(simples.map((nom) => `    ${nom}: ${REPLI[nom]};`).join('\n'), attendu);
  assert.deepEqual(Object.keys(COMMUNES).filter((nom) => !(nom in REPLI)), []);
});

test('sept tailles de texte ; celles qui suivent l’écran gardent un plancher, un plafond, et le zoom de la personne', () => {
  const tailles = [...texte.matchAll(/(--texte-[a-z\d-]+): (?:([\d.]+)rem|clamp\(([\d.]+)rem, ([\d.]+)rem \+ ([\d.]+)vw, ([\d.]+)rem\));/g)];
  assert.equal(tailles.length, 7, 'sept tailles, pas une de plus');
  let precedent = 0;
  for (const [, nom, fixe, ...nombres] of tailles) {
    const [bas, base, pente, haut] = fixe === undefined ? nombres.map(Number) : [Number(fixe), Number(fixe), 0, Number(fixe)];
    // 1 vw vaut 0,2 rem sur un écran de 320 points, et 1 rem sur un écran de 1600 : là, le plancher et le plafond sont atteints.
    assert.ok(base + pente * 0.2 <= bas && base + pente >= haut, `${nom} : la pente ne va pas du plancher au plafond`);
    assert.ok(haut / bas <= 2.5, `${nom} : au-delà de 2,5, un zoom à 200 % n’agrandit plus assez`);
    assert.ok(bas > precedent, `${nom} : l’échelle monte`);
    precedent = bas;
  }
});

test('une personnalité ne change que ses polices et ses couleurs : le mouvement, les espaces et les tailles sont à la famille', () => {
  for (const nom of PERSONNALITES.slice(1)) {
    const siens = [...Object.keys(paires(bloc(`[data-personnalite='${nom}'] {`))), ...Object.keys(palette(nom)).filter((j) => palette(nom)[j] !== COMMUNES[j])];
    assert.deepEqual(siens.filter((jeton) => !/^--(?:police|graisse|couleur|rubrique|loi)-/.test(jeton)), [], nom);
    assert.ok(siens.includes('--couleur-accent') && !siens.includes('--couleur-danger'), nom);
  }
});
