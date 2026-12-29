// Essais de la feuille de style, lue sans navigateur : les contrastes AA des deux thèmes (WCAG 2), recalculés sur
// les valeurs de styles.css ; le thème « auto » identique au programme papier ; les tons des genres. Ce qui ne se
// voit qu'à l'écran (mise en page, rendu des dégradés) n'est pas essayé ici.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const CSS = readFileSync(path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'site', 'styles.css'),
  'utf8');

/**
 * Le corps d'une règle de la feuille : celle dont le sélecteur commence une ligne (au besoin en retrait, dans un
 * bloc @media), jusqu'à son accolade fermante. Un sélecteur qui finit une liste (« .a,\n.b {… ») ne compte pas.
 */
function corps(selecteur, depuis = 0) {
  for (const retrait of ['\n', '\n  ']) {
    let debut = CSS.indexOf(`${retrait}${selecteur} {`, depuis);
    while (debut !== -1 && CSS[debut - 1] === ',') {
      debut = CSS.indexOf(`${retrait}${selecteur} {`, debut + 1);
    }
    if (debut !== -1) {
      const fin = CSS.indexOf(`${retrait}}`, debut);
      return CSS.slice(debut + retrait.length + selecteur.length + 2, fin);
    }
  }
  return assert.fail(selecteur);
}

function variables(texte) {
  return new Map([...texte.matchAll(/--([a-z0-9-]+):\s*([^;]+);/g)].map((m) => [m[1], m[2].trim()]));
}

const SALLE = variables(corps(':root,\n:root[data-theme="sombre"]'));
const PAPIER = variables(corps(':root[data-theme="clair"]'));
const AUTO = variables(corps(':root:not([data-theme])', CSS.indexOf('@media (prefers-color-scheme: light)')));

function lineaire(c) {
  const v = c / 255;
  return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
}

function luminanceHex(hex) {
  assert.match(hex, /^#[0-9a-f]{6}$/, hex);
  const [r, g, b] = [1, 3, 5].map((i) => lineaire(parseInt(hex.slice(i, i + 2), 16)));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function rapport(la, lb) {
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
}

/** OKLCH vers sRGB linéaire, sans écrêter. */
function oklchVersRvb(L, C, teinteDeg) {
  const h = (teinteDeg * Math.PI) / 180;
  const a = C * Math.cos(h);
  const b = C * Math.sin(h);
  const l = (L + 0.3963377774 * a + 0.2158037573 * b) ** 3;
  const m = (L - 0.1055613458 * a - 0.0638541728 * b) ** 3;
  const s = (L - 0.0894841775 * a - 1.291485548 * b) ** 3;
  return [
    4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
    -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
    -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s,
  ];
}

const DANS_LA_GAMME = (rvb) => rvb.every((x) => x >= -1e-4 && x <= 1 + 1e-4);
const borner = (x) => Math.min(1, Math.max(0, x));
const encoder = (x) => (x <= 0.0031308 ? 12.92 * x : 1.055 * x ** (1 / 2.4) - 0.055);
const decoder = (x) => (x <= 0.04045 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4);

/** La luminance relative d'une couleur sRGB encodée (canaux de 0 à 1). */
function luminanceEncodee(rvb) {
  const [r, g, b] = rvb.map(decoder);
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

/**
 * Les deux rendus sRGB (encodés, de 0 à 1) d'une couleur OKLCH hors de la gamme : écrêtée canal par canal, ou
 * ramenée dans la gamme en baissant la chroma (CSS Color 4). Un essai retient le pire des deux.
 */
function rvbOklch(L, C, teinteDeg) {
  const brut = oklchVersRvb(L, C, teinteDeg);
  let bas = C;
  if (!DANS_LA_GAMME(brut)) {
    bas = 0;
    let haut = C;
    for (let i = 0; i < 30; i += 1) {
      const milieu = (bas + haut) / 2;
      if (DANS_LA_GAMME(oklchVersRvb(L, milieu, teinteDeg))) {
        bas = milieu;
      } else {
        haut = milieu;
      }
    }
  }
  return [brut, oklchVersRvb(L, bas, teinteDeg)].map((rvb) => rvb.map((x) => encoder(borner(x))));
}

function luminancesOklch(L, C, teinteDeg) {
  return rvbOklch(L, C, teinteDeg).map(luminanceEncodee);
}

function rvbHex(hex) {
  assert.match(hex, /^#[0-9a-f]{6}$/, hex);
  return [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255);
}

/** Une couleur posée à une part d'opacité sur une autre, mêlées comme le fait le navigateur (en sRGB encodé). */
function composer(dessus, part, dessous) {
  return dessus.map((x, i) => x * part + dessous[i] * (1 - part));
}

/**
 * Le fond obtenu en posant sur `dessous` les couches d'une règle qui mêlent une lumière d'œuvre (`var(--l1) 22%`…),
 * dans un ordre puis dans l'autre : on garde les deux, l'essai retient le pire.
 */
function sousLesLumieres(regle, lumieres, dessous) {
  const couches = [...regle.matchAll(/var\(--(l1|l2)\) ([0-9]+)%/g)].map((m) => [lumieres[m[1]], Number(m[2]) / 100]);
  assert.ok(couches.length > 0, regle);
  const poser = (liste) => liste.reduce((fond, [couleur, part]) => composer(couleur, part, fond), dessous);
  return [poser(couches), poser([...couches].reverse())];
}

const SURFACES = ['fond', 'fond-profond', 'surface', 'surface-2', 'surface-3', 'accent-doux', 'bandeau-fond'];
const TONS = ['rose', 'corail', 'ambre', 'lime', 'turquoise', 'cyan', 'bleu', 'violet'];

function pire(theme, avants, fonds) {
  let min = Infinity;
  let ou = '';
  for (const a of avants) {
    for (const f of fonds) {
      const r = rapport(luminanceHex(theme.get(a)), luminanceHex(theme.get(f)));
      if (r < min) {
        min = r;
        ou = `${a} / ${f}`;
      }
    }
  }
  return { min, ou };
}

test('le thème « auto » clair reprend exactement le programme papier', () => {
  assert.deepEqual([...AUTO.entries()], [...PAPIER.entries()]);
  // La salle et le papier définissent les mêmes variables.
  assert.deepEqual([...SALLE.keys()].sort(), [...PAPIER.keys()].sort());
});

test('les textes passent le seuil AA (4,5) sur toutes les surfaces, dans les deux thèmes', () => {
  for (const [nom, theme] of [['salle', SALLE], ['papier', PAPIER]]) {
    for (const avants of [['texte'], ['texte-doux'], ['accent-fort'], ['etiquette'], TONS,
      ['succes', 'attention', 'danger']]) {
      const { min, ou } = pire(theme, avants, SURFACES);
      assert.ok(min >= 4.5, `${nom} : ${ou} = ${min.toFixed(2)}`);
    }
    for (const fond of ['accent', 'accent-2', 'accent-survol']) {
      const r = rapport(luminanceHex(theme.get('sur-accent')), luminanceHex(theme.get(fond)));
      assert.ok(r >= 4.5, `${nom} : sur-accent / ${fond} = ${r.toFixed(2)}`);
    }
    const encre = rapport(luminanceHex(theme.get('sur-encre')), luminanceHex(theme.get('encre')));
    assert.ok(encre >= 4.5, `${nom} : sur-encre / encre`);
    const ticket = rapport(luminanceHex(theme.get('sur-etiquette')), luminanceHex(theme.get('etiquette')));
    assert.ok(ticket >= 4.5, `${nom} : sur-etiquette / etiquette = ${ticket.toFixed(2)}`);
  }
});

test('le focus, les contours des champs passent le seuil des éléments graphiques (3)', () => {
  for (const [nom, theme] of [['salle', SALLE], ['papier', PAPIER]]) {
    const focus = pire(theme, ['focus'], SURFACES);
    assert.ok(focus.min >= 3, `${nom} : ${focus.ou} = ${focus.min.toFixed(2)}`);
    const bord = pire(theme, ['bord-fort'], ['fond', 'surface', 'surface-2']);
    assert.ok(bord.min >= 3, `${nom} : ${bord.ou} = ${bord.min.toFixed(2)}`);
  }
});

test('les lumières de scène (body::before) laissent les textes au-dessus de 4,5', () => {
  // Au pire, un néon à 20 % mêlé au fond de la page, sous le texte ou un lien.
  const scene = corps('body::before');
  const parts = [...scene.matchAll(/var\(--([a-z]+-vif)\) ([0-9]+)%/g)].map((m) => [m[1], Number(m[2]) / 100]);
  assert.ok(parts.length >= 3);
  for (const [nom, theme] of [['salle', SALLE], ['papier', PAPIER]]) {
    const fond = theme.get('fond');
    for (const [vif, part] of parts) {
      assert.ok(part <= 0.2, `${vif} : ${part}`);
      const neon = theme.get(vif);
      const melange = [1, 3, 5].map((i) => Math.round(parseInt(fond.slice(i, i + 2), 16) * (1 - part)
        + parseInt(neon.slice(i, i + 2), 16) * part));
      const lumiere = 0.2126 * lineaire(melange[0]) + 0.7152 * lineaire(melange[1]) + 0.0722 * lineaire(melange[2]);
      for (const t of ['texte', 'texte-doux', 'accent-fort', 'etiquette', ...TONS]) {
        const r = rapport(luminanceHex(theme.get(t)), lumiere);
        assert.ok(r >= 4.5, `${nom} : ${t} sur ${vif} à ${part} = ${r.toFixed(2)}`);
      }
    }
  }
});

test('les couleurs d’une œuvre, pour toutes les teintes : marques à 3, texte à 4,5, ivoire des affiches à 4,5', () => {
  const regle = corps('.affiche,\n.couleurs-oeuvre');
  const chroma = (nom) => Number(regle.match(new RegExp(`--${nom}: oklch\\(var\\(--l-[a-z-]+\\) ([0-9.]+) `))[1]);
  const fixe = (nom) => regle.match(new RegExp(`--${nom}: oklch\\(([0-9.]+)% ([0-9.]+) `)).slice(1).map(Number);
  const [lc3, cc3] = fixe('c3');
  const [lc4, cc4] = fixe('c4');
  const ivoire = luminanceHex('#fff8f0');
  for (let h = 0; h < 360; h += 1) {
    for (const [nom, theme] of [['salle', SALLE], ['papier', PAPIER]]) {
      const lMarque = Number(theme.get('l-marque').replace('%', '')) / 100;
      const lTexte = Number(theme.get('l-texte-oeuvre').replace('%', '')) / 100;
      for (const c of [chroma('m1'), chroma('m2')]) {
        for (const y of luminancesOklch(lMarque, c, h)) {
          for (const f of ['fond', 'surface', 'surface-2']) {
            const r = rapport(y, luminanceHex(theme.get(f)));
            assert.ok(r >= 3, `${nom} : marque, teinte ${h}, sur ${f} = ${r.toFixed(2)}`);
          }
        }
      }
      // La note d'un médaillon, posée sur la première marque.
      for (const y of luminancesOklch(lMarque, chroma('m1'), h)) {
        const r = rapport(y, luminanceHex(theme.get('sur-marque')));
        assert.ok(r >= 4.5, `${nom} : sur-marque, teinte ${h} = ${r.toFixed(2)}`);
      }
      for (const y of luminancesOklch(lTexte, chroma('texte-oeuvre'), h)) {
        for (const f of SURFACES) {
          const r = rapport(y, luminanceHex(theme.get(f)));
          assert.ok(r >= 4.5, `${nom} : texte d’œuvre, teinte ${h}, sur ${f} = ${r.toFixed(2)}`);
        }
      }
    }
    for (const [L, C] of [[lc3 / 100, cc3], [lc4 / 100, cc4]]) {
      for (const y of luminancesOklch(L, C, h)) {
        assert.ok(rapport(ivoire, y) >= 4.5, `affiche, teinte ${h}, L ${L}`);
      }
    }
  }
});

test('la lumière d’une œuvre sur sa fiche laisse les textes au-dessus de 4,5, pour toutes les teintes', () => {
  const palette = corps('.affiche,\n.couleurs-oeuvre');
  const chroma = (nom) => Number(palette.match(new RegExp(`--${nom}: oklch\\(var\\(--l-lueur\\) ([0-9.]+) `))[1]);
  const ecarts = [...CSS.matchAll(/\.ecart-[0-9]+ \{ --ecart: ([0-9]+); \}/g)].map((m) => Number(m[1]));
  assert.ok(ecarts.length >= 6);
  const scene = [...corps('body::before').matchAll(/var\(--([a-z]+-vif)\) ([0-9]+)%/g)]
    .map((m) => [m[1], Number(m[2]) / 100]);
  const regles = { tete: corps('.fiche-tete::before'), note: corps('.bloc-note'), disque: corps('.anneau::after'),
    critique: corps('.couleurs-oeuvre .critique,\n.critique.couleurs-oeuvre'),
    // La une de l'accueil : ses halos et le faisceau du projecteur, posés ensemble sur la page.
    une: `${corps('.une::before')}\n${corps('.une::after')}` };
  // L'en-tête de la fiche (sur la page, donc sous les lumières de scène) porte le titre, la signature, le résumé,
  // les étiquettes et les liens ; le bloc de la note (sur sa surface) porte aussi la fiabilité ; une critique, ses
  // badges, sa date, ses liens et le bouton de suppression.
  const textesDeLEnTete = ['texte', 'texte-doux', 'accent-fort', 'etiquette'];
  const textesDeLaNote = ['texte', 'texte-doux', 'accent-fort', 'attention', 'succes', 'cyan'];
  const textesDUneCritique = ['texte', 'texte-doux', 'accent-fort', 'etiquette', 'danger'];
  for (const [nom, theme] of [['salle', SALLE], ['papier', PAPIER]]) {
    const lLueur = Number(theme.get('l-lueur').replace('%', '')) / 100;
    const lTexte = Number(theme.get('l-texte-oeuvre').replace('%', '')) / 100;
    const fond = rvbHex(theme.get('fond'));
    const surface = rvbHex(theme.get('surface'));
    const pages = [fond, ...scene.map(([vif, part]) => composer(rvbHex(theme.get(vif)), part, fond))];
    const luminances = (noms) => noms.map((t) => [t, luminanceHex(theme.get(t))]);
    // Le pire cas des textes courants (seuil 4,5), et celui du grand titre de la une (seuil 3 d'un grand texte),
    // seul à porter le cyan, en fin de son dégradé.
    let pireCas = { r: Infinity, ou: '' };
    let pireGrand = { r: Infinity, ou: '' };
    const comparer = (textes, fonds, ou, grand = false) => {
      for (const [t, y] of textes) {
        for (const f of fonds) {
          const r = rapport(y, luminanceEncodee(f));
          if (grand && r < pireGrand.r) {
            pireGrand = { r, ou: `${t}, ${ou}` };
          } else if (!grand && r < pireCas.r) {
            pireCas = { r, ou: `${t}, ${ou}` };
          }
        }
      }
    };
    for (let h = 0; h < 360; h += 3) {
      const texteDeLOeuvre = luminancesOklch(lTexte, 0.12, h).map((y) => ['texte-oeuvre', y]);
      for (const ecart of ecarts) {
        for (const l1 of rvbOklch(lLueur, chroma('l1'), h)) {
          for (const l2 of rvbOklch(lLueur, chroma('l2'), h + ecart)) {
            const lumieres = { l1, l2 };
            const ou = `teinte ${h}, écart ${ecart}`;
            comparer([...luminances(textesDeLEnTete), ...texteDeLOeuvre],
              pages.flatMap((page) => sousLesLumieres(regles.tete, lumieres, page)), `en-tête, ${ou}`);
            const sousLaUne = pages.flatMap((page) => sousLesLumieres(regles.une, lumieres, page));
            comparer([...luminances(textesDeLEnTete), ...texteDeLOeuvre], sousLaUne, `une, ${ou}`);
            comparer(luminances(['accent-fort', 'etiquette', 'cyan']), sousLaUne, `titre de la une, ${ou}`, true);
            comparer([...luminances(textesDeLaNote), ...texteDeLOeuvre],
              [...sousLesLumieres(regles.note, lumieres, surface), ...sousLesLumieres(regles.disque, lumieres, surface)],
              `note, ${ou}`);
            comparer(luminances(textesDUneCritique), sousLesLumieres(regles.critique, lumieres, surface),
              `critique, ${ou}`);
          }
        }
      }
    }
    assert.ok(pireCas.r >= 4.5, `${nom} : ${pireCas.ou} = ${pireCas.r.toFixed(2)}`);
    assert.ok(pireGrand.r >= 3, `${nom} : ${pireGrand.ou} = ${pireGrand.r.toFixed(2)}`);
  }
  // Le seuil de 3 ne vaut que pour un grand texte : le titre de la une en est un, à toute largeur.
  assert.match(corps('.titre-une'), /font-size: clamp\(3rem,/);
});

test('le panneau de l’œuvre à l’affiche : de l’ivoire, sur les seules teintes profondes de l’œuvre', () => {
  // L'ivoire des affiches se lit à 4,5 sur c3 et sur c4 pour toute teinte (essai plus haut) ; un mélange des deux,
  // en sRGB encodé, n'est jamais plus clair que le plus clair des deux.
  const panneau = corps('.a-l-affiche');
  assert.match(panneau, /--ivoire: #fff8f0;/);
  assert.match(panneau, /\n {2}color: var\(--ivoire\);/);
  const fond = panneau.match(/\n {2}background:([^;]+);/)[1];
  const couleurs = new Set([...fond.matchAll(/var\(--([a-z0-9-]+)\)/g)].map((m) => m[1]));
  couleurs.delete('centre-rayons');
  assert.deepEqual([...couleurs].sort(), ['c3', 'c4']);
  assert.doesNotMatch(fond, /#|rgb|hsl|oklch|color-mix/);
  // Dans le panneau, tout texte qui choisit sa couleur choisit l'ivoire.
  const regles = [...CSS.matchAll(/\n(\.a-l-affiche[^{]*)\{([^}]*)\}/g)];
  assert.ok(regles.length >= 8);
  for (const [, selecteur, corpsDeRegle] of regles) {
    for (const [, valeur] of corpsDeRegle.matchAll(/\n {2}color: ([^;]+);/g)) {
      assert.equal(valeur, 'var(--ivoire)', selecteur.trim());
    }
  }
});

test('sur un téléphone, la carte teintée de son œuvre garde ses textes au-dessus de 4,5, pour toutes les teintes', () => {
  const regle = corps('.grille .carte', CSS.indexOf('@media (max-width: 36rem)'));
  const part = Number(regle.match(/color-mix\(in srgb, var\(--m1\) ([0-9]+)%, var\(--surface\)\)/)[1]) / 100;
  const palette = corps('.affiche,\n.couleurs-oeuvre');
  const chroma = Number(palette.match(/--m1: oklch\(var\(--l-marque\) ([0-9.]+) /)[1]);
  for (const [nom, theme] of [['salle', SALLE], ['papier', PAPIER]]) {
    const lMarque = Number(theme.get('l-marque').replace('%', '')) / 100;
    const surface = rvbHex(theme.get('surface'));
    for (let h = 0; h < 360; h += 2) {
      for (const m1 of rvbOklch(lMarque, chroma, h)) {
        const fond = luminanceEncodee(composer(m1, part, surface));
        for (const t of ['texte', 'texte-doux']) {
          const r = rapport(luminanceHex(theme.get(t)), fond);
          assert.ok(r >= 4.5, `${nom} : ${t}, teinte ${h} = ${r.toFixed(2)}`);
        }
      }
    }
  }
});

test('le catalogue : les pastilles de genre, teintées puis pleines, et le panneau des filtres', () => {
  // Teintée : le même mélange que les genres de la fiche (essayé plus bas) ; pleine : sur-marque sur le ton.
  const melange = /color-mix\(in srgb, var\(--ton-vif(?:, transparent)?\) ([0-9]+)%, var\(--fond\)\)/;
  assert.equal(corps('.pastilles-genres .pastille').match(melange)[1], corps('.genre').match(melange)[1]);
  assert.match(corps('.pastilles-genres input:checked + .pastille'), /color: var\(--sur-marque\);/);
  const lumieres = [...corps('.filtres').matchAll(/var\(--([a-z]+-vif)\) ([0-9]+)%/g)].map((m) => [m[1], Number(m[2]) / 100]);
  assert.ok(lumieres.length >= 2);
  for (const [nom, theme] of [['salle', SALLE], ['papier', PAPIER]]) {
    for (const ton of TONS) {
      const r = rapport(luminanceHex(theme.get('sur-marque')), luminanceHex(theme.get(ton)));
      assert.ok(r >= 4.5, `${nom} : sur-marque sur ${ton} = ${r.toFixed(2)}`);
    }
    // Les deux lueurs du panneau, ensemble au pire, sous ses légendes et ses étiquettes.
    const fond = lumieres.reduce((dessous, [vif, part]) => composer(rvbHex(theme.get(vif)), part, dessous),
      rvbHex(theme.get('surface')));
    for (const t of ['texte', 'texte-doux', 'accent-fort']) {
      const r = rapport(luminanceHex(theme.get(t)), luminanceEncodee(fond));
      assert.ok(r >= 4.5, `${nom} : ${t} sur le panneau des filtres = ${r.toFixed(2)}`);
    }
  }
});

test('la page Méthode : chaque photogramme, son numéro, son intertitre et son ticket restent lisibles', () => {
  // La part du néon de la règle dans le fond (déclaration background) d'une règle de la feuille.
  const part = (selecteur) => Number(corps(selecteur).match(/\n {2}background:([^;]+);/)[1]
    .match(/color-mix\(in srgb, var\(--ton-vif\) ([0-9]+)%, (?:transparent|var\(--surface\))\)/)[1]) / 100;
  const [photogramme, ticket, carton] = [part('.etape'), part('.exemple'), part('.formule')];
  for (const [nom, theme] of [['salle', SALLE], ['papier', PAPIER]]) {
    for (const ton of TONS) {
      const vif = rvbHex(theme.get(`${ton}-vif`));
      // Le photogramme et son ticket d'exemple portent le texte, le texte doux, les couleurs de la fiabilité et le
      // ton de la règle (son titre, ses pastilles).
      for (const p of [photogramme, ticket]) {
        const fond = luminanceEncodee(composer(vif, p, rvbHex(theme.get('surface'))));
        for (const t of ['texte', 'texte-doux', 'attention', 'cyan', 'succes', ton]) {
          const r = rapport(luminanceHex(theme.get(t)), fond);
          assert.ok(r >= 4.5, `${nom} : ${t} sur le photogramme ${ton} à ${p} = ${r.toFixed(2)}`);
        }
      }
      // Le numéro, grand (1,5 rem, gras), sur sa pastille d'encre : seuil 3.
      const numero = rapport(luminanceHex(theme.get(`${ton}-vif`)), luminanceHex(theme.get('encre')));
      assert.ok(numero >= 3, `${nom} : numéro ${ton} = ${numero.toFixed(2)}`);
      // La formule : l'ivoire de l'intertitre sur l'encre éclairée du ton.
      const fondDuCarton = luminanceEncodee(composer(vif, carton, rvbHex(theme.get('encre'))));
      const r = rapport(luminanceHex(theme.get('sur-encre')), fondDuCarton);
      assert.ok(r >= 4.5, `${nom} : intertitre ${ton} = ${r.toFixed(2)}`);
    }
  }
  // L'étiquette et le résultat de l'exemple : sur-marque sur le ton (essayé avec le catalogue).
  for (const selecteur of ['.exemple-etiquette', '.exemple-resultat']) {
    assert.match(corps(selecteur), /\n {2}color: var\(--sur-marque\);\n {2}background: var\(--ton\);/);
  }
  assert.match(corps('.etape::after'), /content: counter\(etape, decimal-leading-zero\) \/ "";/);
  // Le dégradé du titre ne prend que des couleurs de texte essayées sur la page, sous les lumières de scène.
  const degrade = corps('.titre-methode-bas').match(/\n {2}background: ([^;]+);/)[1];
  const couleurs = [...degrade.matchAll(/var\(--([a-z-]+)\)/g)].map((m) => m[1]);
  assert.ok(couleurs.length >= 2);
  for (const c of couleurs) {
    assert.ok(['texte', 'texte-doux', 'accent-fort', 'etiquette', ...TONS].includes(c), c);
  }
});

test('chaque classe posée par la page a sa règle, et la feuille ne garde aucune classe morte', () => {
  const site = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'site');
  const app = readFileSync(path.join(site, 'app.js'), 'utf8');
  const sources = ['app.js', 'vignette.js', 'index.html'].map((f) => readFileSync(path.join(site, f), 'utf8'))
    .join('\n');
  // Les classes posées en clair : classe: '…' ou `…` (sans les morceaux calculés), les deux branches d'un choix,
  // classList, className et les attributs class de la page.
  const posees = new Set();
  const garder = (liste) => {
    // Un morceau calculé (${…}) ne compte pas, même coupé en fin de capture.
    for (const mot of liste.replace(/\$\{[^}]*\}/g, ' ').replace(/\$\{[\s\S]*$/, ' ').split(/\s+/)) {
      if (/^[a-z][a-z0-9-]*[a-z0-9]$/.test(mot)) {
        posees.add(mot);
      }
    }
  };
  for (const m of app.matchAll(/classe: '([^']*)'/g)) {
    garder(m[1]);
  }
  for (const m of app.matchAll(/classe: `([^`]*)`/g)) {
    garder(m[1]);
  }
  for (const m of app.matchAll(/classe: [^'`\n]*\? '([^']*)' : '([^']*)'/g)) {
    garder(m[1]);
    garder(m[2]);
  }
  for (const m of app.matchAll(/classList\.(?:add|remove|toggle)\('([^']*)'/g)) {
    garder(m[1]);
  }
  for (const m of app.matchAll(/className = `([^`]*)`/g)) {
    garder(m[1]);
  }
  for (const m of sources.matchAll(/class="([^"]*)"/g)) {
    garder(m[1]);
  }
  assert.ok(posees.size > 150, `${posees.size} classes`);
  // Des repères sans style, nommés ici un par un : la racine de chaque vue, et des conteneurs que l'on retrouve
  // dans le DOM (le reste de leur style vient de leurs autres classes).
  const reperes = ['accueil', 'catalogue', 'fiche', 'methode', 'resultats', 'champ-annees', 'choix-note-groupe',
    'criteres', 'bloc-repartition', 'bloc-criteres', 'note-principale', 'fiabilite-texte', 'fiche-surtitre'];
  const feuille = CSS.replace(/\/\*[\s\S]*?\*\//g, '');
  const sansRegle = [...posees].filter((c) => !reperes.includes(c) && !new RegExp(`\\.${c}(?![a-z0-9-])`).test(feuille));
  assert.deepEqual(sansRegle, []);
  for (const c of reperes) {
    assert.ok(posees.has(c), `repère encore posé : ${c}`);
  }
  // Dans l'autre sens : chaque classe de la feuille est posée quelque part, en clair ou par une famille calculée
  // (vignette.js, la fiabilité).
  const familles = /^(teinte|ecart|compo|pos|tour|affiche-titre|part)-[0-9]+$|^ton-[a-z]+$|^fiabilite-[a-z-]+$/;
  const mortes = [...new Set([...feuille.matchAll(/\.([a-z][a-z0-9-]*)/g)].map((m) => m[1]))]
    .filter((c) => !familles.test(c) && !new RegExp(`(?<![a-z0-9-])${c}(?![a-z0-9-])`).test(sources));
  assert.deepEqual(mortes, []);
});

test('le mouvement se coupe sur demande ; l’impression et les couleurs forcées sont prévues', () => {
  // Moins d'animations demandées : plus rien ne bouge (le bloc vient après toutes les règles qui animent).
  const debut = CSS.indexOf('@media (prefers-reduced-motion: reduce) {');
  const reduit = corps('*,\n  *::before,\n  *::after', debut);
  for (const d of ['animation: none !important;', 'transition: none !important;', 'scroll-behavior: auto !important;']) {
    assert.ok(reduit.includes(d), d);
  }
  assert.ok([...CSS.matchAll(/\n {2,4}animation: (?!none)[a-z]/g)].every((m) => m.index < debut));
  // Chaque animation nommée a ses images clés.
  for (const [, nom] of CSS.matchAll(/\n {2,4}animation: (?!none)([a-z-]+) /g)) {
    assert.ok(CSS.includes(`@keyframes ${nom} {`), nom);
  }
  // Les animations sans fin ne tournent que si l'on n'a rien demandé, sauf l'amorce du chargement (brève).
  const libre = CSS.slice(CSS.indexOf('@media (prefers-reduced-motion: no-preference) {'), debut);
  for (const m of CSS.matchAll(/\n {2,4}animation: ([a-z-]+) [^;]*infinite[^;]*;/g)) {
    assert.ok(m[1] === 'balayage' || libre.includes(m[0]), m[1]);
  }
  // L'impression : le texte en noir, sans navigation, filtres, formulaire ni décors ; le bandeau reste, encadré.
  const impression = CSS.slice(CSS.indexOf('@media print {'), CSS.indexOf('@media (forced-colors: active) {'));
  assert.match(impression, /\n {4}color: #000 !important;/);
  const caches = impression.match(/\n {2}body::before,\n([\s\S]*?) \{\n {4}display: none !important;/)[1];
  for (const c of ['.navigation', '.filtres', '.formulaire', '.affiche', '.viseur', '.rangee-boutons']) {
    assert.match(caches, new RegExp(`\\n {2}\\${c},`), c);
  }
  assert.doesNotMatch(caches, /bandeau/);
  assert.match(impression, /\n {2}\.bandeau \{[^}]*border: 2px solid #000;/);
  // Les couleurs forcées : la pastille et la note choisies gardent un contour du système.
  const forcees = CSS.slice(CSS.indexOf('@media (forced-colors: active) {'));
  assert.match(forcees, /\.pastilles input:checked \+ \.pastille,\n {2}\.choix-note input:checked \+ label \{\n {4}outline: 3px solid Highlight;/);
});

test('les colonnes étroites : l’échelle des notes et les critiques tiennent dans 375 px ; la note passe sous l’anneau',
  () => {
    // Sur un téléphone de 375 px, la colonne du formulaire fait moins de 300 px : l'échelle partage sa largeur entre
    // ses dix marches, sans minimum qui la ferait déborder.
    const echelle = corps('.choix-note');
    assert.match(echelle, /grid-template-columns: repeat\(10, minmax\(0, 1fr\)\);/);
    assert.match(echelle, /min-width: 0;/);
    // L'en-tête d'une critique s'empile à droite du médaillon, et son badge peut passer à la ligne.
    const entete = CSS.indexOf('/* Sur un téléphone, l\'en-tête d\'une critique s\'empile');
    assert.ok(entete !== -1 && CSS.lastIndexOf('@media (max-width: 36rem) {', CSS.indexOf('{', entete)) > entete);
    assert.match(corps('.critique-entete', entete), /grid-template-columns: auto minmax\(0, 1fr\);/);
    assert.match(corps('.critique-entete > .badge', entete), /white-space: normal;/);
    // La critique en bref se recompose : l'affiche et sa gommette, l'en-tête à côté, le texte sur toute la largeur.
    const bref = CSS.indexOf('/* Sur un téléphone, la critique en bref se recompose');
    assert.ok(bref !== -1);
    assert.match(corps('.critique-breve .critique-contenu,\n  .critique-breve .critique-entete', bref), /display: contents;/);
    assert.match(corps('.critique-breve .critique-contenu > :not(.critique-entete)', bref), /grid-column: 1 \/ -1;/);
    // Le « / 10 » de la gommette reste lu : caché par découpe, jamais par display: none.
    const sur = corps('.critique-breve .critique-note-sur', bref);
    assert.match(sur, /clip-path: inset\(50%\);/);
    assert.doesNotMatch(sur, /display: none/);
    // Sur deux colonnes, le bloc de la note range la fiabilité et les chiffres sous l'anneau.
    const deux = CSS.indexOf('@media (min-width: 52.01rem) {');
    assert.match(corps('.note-scene', deux), /flex-direction: column;/);
  });

test('l’encadré des erreurs : le rouge se lit sur son fond teinté', () => {
  const part = Number(corps('.erreurs').match(/color-mix\(in srgb, var\(--danger\) ([0-9]+)%, var\(--surface\)\)/)[1]) / 100;
  for (const [nom, theme] of [['salle', SALLE], ['papier', PAPIER]]) {
    const fond = composer(rvbHex(theme.get('danger')), part, rvbHex(theme.get('surface')));
    const r = rapport(luminanceHex(theme.get('danger')), luminanceEncodee(fond));
    assert.ok(r >= 4.5, `${nom} : danger = ${r.toFixed(2)}`);
  }
});

test('les pastilles des genres : chaque ton se lit sur son fond teinté', () => {
  const part = Number(corps('.genre').match(/color-mix\(in srgb, var\(--ton-vif\) ([0-9]+)%, var\(--fond\)\)/)[1]) / 100;
  for (const [nom, theme] of [['salle', SALLE], ['papier', PAPIER]]) {
    for (const ton of TONS) {
      const fond = composer(rvbHex(theme.get(`${ton}-vif`)), part, rvbHex(theme.get('fond')));
      const r = rapport(luminanceHex(theme.get(ton)), luminanceEncodee(fond));
      assert.ok(r >= 4.5, `${nom} : ${ton} = ${r.toFixed(2)}`);
    }
  }
});

test('chaque ton des genres a sa classe, et ses deux couleurs dans chaque thème', () => {
  for (const ton of TONS) {
    assert.match(CSS, new RegExp(`\\.ton-${ton} \\{ --ton: var\\(--${ton}\\); --ton-vif: var\\(--${ton}-vif\\); \\}`));
    for (const theme of [SALLE, PAPIER]) {
      assert.ok(theme.has(ton) && theme.has(`${ton}-vif`), ton);
    }
  }
});

test('le tableau des contrastes est écrit dans la feuille', () => {
  assert.match(CSS, /CONTRASTES/);
});
