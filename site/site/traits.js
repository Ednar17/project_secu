// Le crayon des illustrations : de petites fonctions qui rendent un tracé SVG (le texte d'un attribut `d`), à partager entre les dessins
// de la démonstration (illustrations.js) et les décors de l'agrégateur (decors.js). Tout est dessiné ici, à la main ; aucune image,
// aucun visage reconnaissable, rien qui vienne d'une affiche. Le cadre mesure 200 de large et 300 de haut. Module pur, sans DOM.

import { hasard } from './graphique/hasard.js';

/** Un nombre au dixième : un tracé n'a pas besoin de plus, et la règle des dessins refuse « NaN ». */
const d1 = (x) => Math.round(x * 10) / 10;

/** Un disque, ou un ovale. Il tourne à l'envers des polygones de ce module : posé dans l'un d'eux, il y fait un trou. */
export const rond = (x, y, r, ry = r) => (
  `M${d1(x - r)} ${d1(y)}a${d1(r)} ${d1(ry)} 0 1 0 ${d1(2 * r)} 0a${d1(r)} ${d1(ry)} 0 1 0 ${d1(-2 * r)} 0z`);

export const boite = (x, y, l, h) => `M${d1(x)} ${d1(y)}h${d1(l)}v${d1(h)}h${d1(-l)}z`;

/** Répète un tracé : `fois` tracés mis bout à bout. */
export const fois = (n, trace) => Array.from({ length: n }, (_, i) => trace(i)).join('');

// Des silhouettes, les pieds en 0 0 et la tête vers 0 -100 ; des couples « x y » absolus seulement, pour que poser() les place.
const TETE = 'M-7 -92C-7 -102 7 -102 7 -92C7 -82 -7 -82 -7 -92Z';
const FORMES = Object.freeze({
  homme: `${TETE}M-4 -84L4 -84 5 -80Q14 -79 14 -70L16 -42 12 -41 9 -62 9 0 1 0 0 -38 -1 0 -9 0 -9 -62 -12 -41 -16 -42 -14 -70Q-14 -79 -5 -80Z`,
  femme: `${TETE}M-3 -85L3 -85 4 -80Q10 -79 10 -72L13 -47 9 -46 6 -62 6 -54 18 -8 5 -6 5 0 -5 0 -5 -6 -18 -8 -6 -54 -6 -62 -9 -46 -13 -47 -10 -72Q-10 -79 -4 -80Z`,
  marcheur: 'M-4 -92C-4 -102 10 -102 10 -92C10 -82 -4 -82 -4 -92ZM-3 -84L5 -83Q9 -78 9 -68L17 -50 13 -47 5 -60 6 -46 15 -24 18 -4 25 -3 25 0 13 0 9 -22 0 -38 -8 -20 -17 0 -23 -3 -14 -22 -8 -46 -8 -60 -13 -44 -17 -46 -12 -70Q-11 -82 -3 -84Z',
  coureur: 'M6 -90C6 -100 20 -100 20 -90C20 -80 6 -80 6 -90ZM3 -82L12 -79Q14 -74 10 -66L20 -60 28 -67 31 -63 20 -53 8 -57 5 -45 21 -36 18 -13 27 -12 27 -8 12 -8 12 -30 -4 -34 -13 -19 -33 -17 -33 -23 -18 -26 -9 -42 -5 -64 -13 -56 -21 -42 -25 -45 -15 -63 -5 -77Z',
  assis: 'M-8 -51C-8 -63 8 -63 8 -51C8 -40 -8 -40 -8 -51ZM-5 -43Q-19 -40 -19 -25L-17 0 17 0 19 -25Q19 -40 5 -43Z',
  capuche: 'M0 -100Q12 -98 11 -82L20 -20 24 0 -24 0 -20 -20 -11 -82Q-12 -98 0 -100Z',
  sapin: 'M0 -100L12 -70 7 -72 18 -44 10 -46 24 -14 3 -16 3 0 -3 0 -3 -16 -24 -14 -10 -46 -18 -44 -7 -72 -12 -70Z',
  arbre: 'M-4 0Q-3 -20 -4 -38C-26 -34 -34 -56 -20 -66C-24 -86 -4 -98 8 -88C24 -92 34 -74 26 -62C34 -46 18 -34 4 -38Q3 -20 5 0Z',
  mort: 'M-6 0Q-2 -24 -5 -44L-22 -62 -38 -64 -23 -66 -27 -80 -17 -65 -5 -54 -4 -76 -14 -96 0 -80 8 -98 3 -72 4 -52 18 -66 20 -84 24 -69 40 -76 26 -63 5 -40Q3 -20 8 0Z',
  palmier: 'M-4 0Q2 -40 -2 -74C-14 -70 -26 -62 -30 -50C-32 -68 -18 -80 -6 -80C-16 -90 -28 -88 -36 -82C-28 -98 -8 -98 0 -84C6 -100 26 -100 36 -86C24 -90 12 -88 5 -80C20 -82 32 -70 30 -54C24 -66 14 -72 3 -74Q8 -40 5 0Z',
  cactus: 'M-6 0L-6 -34 -18 -34Q-26 -34 -26 -44L-26 -62Q-22 -68 -18 -62L-18 -46 -6 -46 -6 -92Q0 -102 6 -92L6 -58 16 -58 16 -74Q20 -80 24 -74L24 -56Q24 -46 16 -46L6 -46 6 0Z',
  oiseau: 'M-20 -8Q-8 -10 0 0Q8 -10 20 -8Q8 -4 0 5Q-8 -4 -20 -8Z',
  grue: 'M34 -6L16 -1Q8 -4 2 -22L-12 -36 -8 -4 -34 6 -8 5 -20 26 0 18Q8 10 16 3Z',
  avion: 'M-50 2Q-52 -4 -42 -5L-46 -18 -38 -18 -28 -6 -4 -7 -14 -26 -4 -26 16 -7 40 -6Q52 -3 50 1Q44 5 14 5L-4 22 -12 22 -2 5Z',
  maison: 'M-40 0L-40 -46 -50 -46 0 -92 24 -70 24 -86 34 -86 34 -61 50 -46 40 -46 40 0Z',
  voiture: 'M-60 -8L-58 -24 -36 -28 -22 -44 20 -44 36 -28 56 -24 60 -8 50 -8C50 8 28 8 28 -8L-28 -8C-28 8 -50 8 -50 -8Z',
  bateau: 'M-46 -14L46 -14 34 4 -34 4ZM-3 -18L-3 -90 -40 -24ZM3 -18L3 -80 34 -24Z',
  chien: 'M-22 0L-20 -24Q-24 -36 -14 -44L-10 -56 -14 -78 -4 -66 6 -66 14 -78 14 -60 26 -52 24 -44 10 -42 12 -30 14 0 6 0 4 -18 -2 -18 -4 0ZM-20 -8Q-34 -8 -32 -22 -26 -14 -18 -16Z',
  chat: 'M-14 0Q-22 -26 -8 -44L-11 -66 -4 -59 5 -59 11 -66 10 -46Q22 -26 14 0ZM12 -2Q36 -2 32 -24Q30 -36 36 -40Q26 -40 27 -26Q28 -10 12 -10Z',
  cavalier: 'M-46 -48Q-30 -56 -12 -54L-14 -78Q-14 -84 -8 -86L-8 -90 -18 -92 -8 -95 -7 -101 5 -101 6 -95 16 -92 5 -90 4 -85Q10 -82 8 -74L6 -56 18 -56 30 -76 34 -84 38 -78 50 -66 46 -60 36 -62 30 -40 34 -20 30 0 25 0 26 -20 18 -32 -20 -32 -26 -20 -22 0 -28 0 -34 -20 -36 -38 -44 -40 -52 -14 -54 -38Z',
  poule: 'M-34 -46Q-26 -30 -10 -32Q2 -34 8 -50Q8 -64 16 -66L18 -72 22 -66 26 -70 26 -63 36 -57 27 -55Q28 -30 12 -20L8 -14 12 0 22 0 6 0 4 -12 -2 -12 -10 0 -18 0 -8 -4 -8 -14Q-32 -20 -34 -46Z',
  colombe: 'M-30 4Q-14 6 -6 -2Q-18 -18 -16 -34Q-2 -28 6 -10Q14 -18 22 -12L30 -8 22 -5Q18 10 -2 10Q-16 12 -30 4Z',
  flamme: 'M0 0C-26 -4 -26 -34 -8 -52C-8 -40 -2 -38 0 -44C4 -60 -4 -76 4 -92C8 -70 26 -52 24 -28C23 -10 14 0 0 0Z',
  main: 'M-16 0L-18 -34Q-30 -46 -34 -60 -28 -66 -16 -50L-16 -88Q-12 -94 -8 -88L-6 -58 -5 -98Q-1 -104 4 -98L5 -58 8 -92Q12 -98 16 -92L14 -54 20 -76Q26 -80 28 -74L20 -30 16 0Z',
});

export const SILHOUETTES = Object.freeze(Object.keys(FORMES));

/** Place une silhouette : les pieds en x y, `h` de haut (100 pour sa taille de dessin) ; `sens` −1 la retourne. */
export function poser(nom, x, y, h, sens = 1) {
  const e = h / 100;
  return FORMES[nom].replace(/(-?[\d.]+) (-?[\d.]+)/g, (_, a, b) => `${d1(x + a * e * sens)} ${d1(y + b * e)}`);
}

/** Des points semés au hasard dans un cadre, toujours les mêmes pour une même graine. */
export function semis(graine, n, x, y, l, h, min = 0.6, max = 1.5) {
  const t = hasard(graine);
  return fois(n, () => rond(x + l * t.suivant(), y + h * t.suivant(), t.nombre(min, max)));
}

/** Des fenêtres allumées, en grille ; `part` d'entre elles seulement. */
export function fenetres(graine, x, y, colonnes, rangs, l, h, pasX, pasY, part = 0.55) {
  const t = hasard(graine);
  return fois(colonnes * rangs, (i) => (t.vrai(part) ? boite(x + (i % colonnes) * pasX, y + Math.floor(i / colonnes) * pasY, l, h) : ''));
}

/** Un sol qui ondule : de y, avec cette amplitude et ce pas, jusqu'en bas du cadre. */
export function vagues(y, amplitude, pas, bas = 300) {
  const n = Math.ceil(210 / pas) + 1;
  return `M-5 ${bas}V${d1(y)}${fois(n, (i) => `q${d1(pas / 4)} ${d1(i % 2 ? amplitude : -amplitude)} ${d1(pas / 2)} 0t${d1(pas / 2)} 0`)}V${bas}z`;
}

/** Une ligne de crêtes tirée au hasard entre deux hauteurs, remplie jusqu'en bas. */
export function cretes(graine, haut, bas, n, fond = 300) {
  const t = hasard(graine);
  const pas = 220 / n;
  return `M-10 ${fond}V${d1(bas)}${fois(n, (i) => `L${d1(-10 + pas * (i + t.nombre(0.3, 0.7)))} ${d1(t.nombre(haut, haut + (bas - haut) * 0.4))}`
    + `L${d1(-10 + pas * (i + 1))} ${d1(t.nombre(bas - (bas - haut) * 0.35, bas))}`)}V${fond}z`;
}

/** Une ville au loin : des tours de largeurs et de hauteurs tirées au hasard. */
export function tours(graine, haut, bas, min, max, fond = 300) {
  const t = hasard(graine);
  let x = -4;
  let trace = `M-4 ${fond}`;
  while (x < 204) {
    trace += `V${d1(t.nombre(haut, bas))}H${d1(x += t.nombre(min, max))}`;
  }
  return `${trace}V${fond}z`;
}

/** Une roue dentée, percée. */
export function engrenage(x, y, r, dents) {
  const point = (rayon, angle) => `${d1(x + rayon * Math.cos(angle))} ${d1(y + rayon * Math.sin(angle))}`;
  const a = Math.PI / dents;
  return `M${fois(dents, (i) => `${i ? 'L' : ''}${point(r, a * (2 * i - 0.6))}L${point(r, a * (2 * i + 0.6))}L${point(r * 0.84, a * (2 * i + 0.85))}`
    + `L${point(r * 0.84, a * (2 * i + 1.15))}`)}z${rond(x, y, r * 0.34)}`;
}

/** Des rayons partant d'un point, en pinceaux. */
export function rayons(x, y, r, n, part = 0.5, depart = 0, tour = 2 * Math.PI) {
  const p = (angle) => `L${d1(x + r * Math.cos(angle))} ${d1(y + r * Math.sin(angle))}`;
  const a = tour / n;
  return fois(n, (i) => `M${x} ${y}${p(depart + a * i)}${p(depart + a * (i + part))}z`);
}

/** Des brins d'herbe le long du bas. */
export function herbes(graine, y, n, min, max, large = 3) {
  const t = hasard(graine);
  return fois(n, () => {
    const x = t.nombre(-5, 205);
    const h = t.nombre(min, max);
    const penche = t.nombre(-0.35, 0.35) * h;
    return `M${d1(x - large / 2)} ${y}Q${d1(x)} ${d1(y - h * 0.6)} ${d1(x + penche)} ${d1(y - h)}Q${d1(x + large)} ${d1(y - h * 0.5)} ${d1(x + large)} ${y}z`;
  });
}

/** Un toit d'Asie, aux bords relevés : son milieu en x, sa base en y. */
export const toit = (x, y, l, h) => (
  `M${d1(x - l / 2)} ${d1(y - h * 0.25)}Q${d1(x - l * 0.34)} ${d1(y - h * 0.3)} ${d1(x - l * 0.24)} ${d1(y - h)}H${d1(x + l * 0.24)}`
  + `Q${d1(x + l * 0.34)} ${d1(y - h * 0.3)} ${d1(x + l / 2)} ${d1(y - h * 0.25)}L${d1(x + l * 0.45)} ${d1(y)}H${d1(x - l * 0.45)}z`);

/** Un nuage à fond plat. */
export const nuage = (x, y, l) => (
  `M${d1(x - l / 2)} ${d1(y)}q${d1(-l * 0.02)} ${d1(-l * 0.16)} ${d1(l * 0.16)} ${d1(-l * 0.15)}q${d1(l * 0.06)} ${d1(-l * 0.2)} ${d1(l * 0.26)} ${d1(-l * 0.13)}`
  + `q${d1(l * 0.16)} ${d1(-l * 0.1)} ${d1(l * 0.28)} ${d1(l * 0.09)}q${d1(l * 0.28)} ${d1(-l * 0.02)} ${d1(l * 0.3)} ${d1(l * 0.19)}z`);

/** Une bicyclette, à dessiner au trait. */
export const velo = (x, y, e) => (
  `${rond(x - 34 * e, y - 22 * e, 22 * e)}${rond(x + 34 * e, y - 22 * e, 22 * e)}M${d1(x - 34 * e)} ${d1(y - 22 * e)}l${d1(16 * e)} ${d1(-32 * e)}`
  + `h${d1(40 * e)}l${d1(12 * e)} ${d1(32 * e)}m${d1(-12 * e)} ${d1(-32 * e)}l${d1(-26 * e)} ${d1(32 * e)}h${d1(-30 * e)}m${d1(30 * e)} 0l${d1(-17 * e)} ${d1(-40 * e)}`
  + `m${d1(-7 * e)} 0h${d1(15 * e)}m${d1(35 * e)} ${d1(8 * e)}l${d1(-4 * e)} ${d1(-14 * e)}h${d1(12 * e)}`);

/** Une petite fleur à cinq pétales. */
export const fleur = (x, y, r) => fois(5, (i) => rond(x + r * Math.cos(i * 1.257 - 1.57), y + r * Math.sin(i * 1.257 - 1.57), r * 0.62));
