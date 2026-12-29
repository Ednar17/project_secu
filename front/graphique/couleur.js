// Les couleurs : les mélanger comme l'œil les voit, et mesurer si un texte se lit.
//
// L'image : « #808080 » n'est pas une quantité de lumière, c'est un numéro sur un nuancier. Les numéros sont serrés dans les
// tons foncés, parce que l'œil y voit mieux les écarts : c'est la correction gamma. Pour additionner de la lumière, il faut
// d'abord revenir aux quantités (« linéaire »). Et pour qu'un mélange ait l'air régulier, il faut un autre plan de la ville
// des couleurs, où deux pas égaux ont l'air égaux : Oklab (Björn Ottosson, 2020), le plan que CSS Color 4 utilise.
//
//   oklab   [clarté, du vert au rouge, du bleu au jaune]
//   oklch   le même plan, en [clarté, vivacité, teinte] ; la teinte est un angle en radians
//
// Une couleur entre en « #rrggbb » (ou telle que la rend le navigateur) et sort en « #rrggbb ». Module sans page ni dépendance.

/** @typedef {[number, number, number]} Trio */

/**
 * Lit « #rrggbb », « #rgb », ou « rgb(11, 106, 117) » tel que le rend getComputedStyle.
 * @param {string} couleur
 * @returns {Trio} trois canaux de 0 à 1
 */
export function lireCouleur(couleur) {
  const [, hexa, r, g, b] = /^(?:#([\da-f]{3}|[\da-f]{6})|rgb\((\d+), (\d+), (\d+)\))$/i.exec(couleur) ?? [];
  if (r !== undefined) {
    return [Number(r) / 255, Number(g) / 255, Number(b) / 255];
  }
  if (hexa === undefined) {
    throw new RangeError('Une couleur s’écrit #rrggbb, #rgb ou rgb(r, g, b).');
  }
  const pas = hexa.length / 3;
  /** @param {number} rang */
  const canal = (rang) => parseInt(hexa.slice(rang * pas, (rang + 1) * pas).repeat(3 - pas), 16) / 255;
  return [canal(0), canal(1), canal(2)];
}

/** Un canal hors de l'écran y est ramené. @param {readonly number[]} canaux */
export const ecrireHexa = (canaux) => `#${canaux.map((c) => Math.round(Math.min(1, Math.max(0, c)) * 255).toString(16).padStart(2, '0')).join('')}`;

// La courbe de sRGB, avec les constantes de CSS Color 4 et de WCAG 2.2.
/** Du numéro à la quantité de lumière. @param {number} c */
export const versLineaire = (c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4);
/** De la quantité de lumière au numéro. @param {number} c */
export const versSrgb = (c) => (c <= 0.0031308 ? c * 12.92 : 1.055 * c ** (1 / 2.4) - 0.055);

/** @param {string} couleur @returns {Trio} */
export function oklab(couleur) {
  const [r, g, b] = lireCouleur(couleur).map(versLineaire);
  const l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
  const m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
  const s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
  return [
    0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s,
    1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s,
    0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s,
  ];
}

/** Oklab → quantités de lumière rouge, verte et bleue ; hors de 0 à 1, l'écran n'a pas cette couleur. @param {readonly number[]} lab */
function lumieres([clarte, a, b]) {
  const l = (clarte + 0.3963377774 * a + 0.2158037573 * b) ** 3;
  const m = (clarte - 0.1055613458 * a - 0.0638541728 * b) ** 3;
  const s = (clarte - 0.0894841775 * a - 1.291485548 * b) ** 3;
  return [
    4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
    -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
    -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s,
  ];
}

/** @param {readonly number[]} lab */
export const depuisOklab = (lab) => ecrireHexa(lumieres(lab).map(versSrgb));

/** @param {string} couleur @returns {Trio} */
export function oklch(couleur) {
  const [clarte, a, b] = oklab(couleur);
  return [clarte, Math.sqrt(a * a + b * b), Math.atan2(b, a)];
}

/**
 * Si l'écran n'a pas cette couleur, on baisse sa vivacité jusqu'à ce qu'il l'ait : sa clarté et sa teinte ne bougent pas.
 * C'est la réduction par dichotomie de CSS Color 4, sans son dernier raffinement. Un calcul qui a dérapé (NaN, infini) se dit.
 * @param {readonly number[]} lch
 */
export function depuisOklch([clarte, vivacite, teinte]) {
  if (![clarte, vivacite, teinte].every(Number.isFinite)) {
    throw new RangeError('Une couleur oklch s’écrit avec trois nombres finis : clarté, vivacité, teinte.');
  }
  /** @param {number} v */
  const lab = (v) => [clarte, v * Math.cos(teinte), v * Math.sin(teinte)];
  /** @param {number} v */
  const tient = (v) => lumieres(lab(v)).every((c) => c > -1e-4 && c < 1 + 1e-4);
  if (tient(vivacite)) {
    return depuisOklab(lab(vivacite));
  }
  // Aucune couleur d'écran n'a une vivacité de 1 (la plus vive a 0,32) : partir de là suffit, et borne la recherche à 14 tours.
  let [bas, haut] = [0, Math.min(vivacite, 1)];
  while (haut - bas > 1e-4) {
    const milieu = (bas + haut) / 2;
    [bas, haut] = tient(milieu) ? [milieu, haut] : [bas, milieu];
  }
  return depuisOklab(lab(bas));
}

/** De la couleur a (t = 0) à la couleur b (t = 1), sans le gris sale d'un mélange des numéros. @param {string} a @param {string} b @param {number} t */
export function melangerCouleurs(a, b, t) {
  const arrivee = oklab(b);
  return depuisOklab(oklab(a).map((v, i) => (1 - t) * v + t * arrivee[i]));
}

// ---------------------------------------------------------------------------------------------------------------
// Lire un texte sur un fond

/** La lumière que rend une couleur, de 0 (noir) à 1 (blanc) : la « relative luminance » de WCAG 2.2. @param {string} couleur */
export function luminance(couleur) {
  const [r, g, b] = lireCouleur(couleur).map(versLineaire);
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

/** Le contraste de WCAG 2.2, de 1 à 21. Un texte courant demande 4,5 au moins, sans arrondir. @param {string} a @param {string} b */
export function contraste(a, b) {
  const [un, deux] = [luminance(a) + 0.05, luminance(b) + 0.05];
  return un > deux ? un / deux : deux / un;
}

/** L'encre qui se lit le mieux sur un fond. @param {string} fond @param {readonly string[]} [encres] */
export const encreSur = (fond, encres = ['#000000', '#ffffff']) => encres.reduce((a, b) => (contraste(fond, b) > contraste(fond, a) ? b : a));
