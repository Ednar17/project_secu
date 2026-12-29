// Le décor d'une œuvre de l'agrégateur, qui n'a pas d'illustration à elle : une scène type choisie d'après sa fiche. Les mots de son titre
// parlent le plus fort (« L'Île au trésor » a son île), puis ses genres, puis son pays, son année et son type ; à égalité,
// l'identifiant tranche. Il choisit aussi l'heure du jour, la nuance, le sens et les détails : deux films du même genre ne se
// ressemblent pas, et une œuvre garde toujours la même image. Un décor évoque ; il ne prétend pas montrer une scène du film.
//
// Les scènes s'écrivent comme dans illustrations.js. Leurs huit couleurs ont ici un rôle fixe, que chaque ambiance de scenes.css remplit :
// 0 le ciel, 1 le bas du ciel, 2 l'astre et les lampes, 3 le lointain, 4 le milieu, 5 le premier plan, 6 l'accent, 7 le clair.
// Module pur, sans DOM.

import { empreinte, hasard, rangDe } from './graphique/hasard.js';
import { motsDe } from './recherche.js';
import {
  boite, cretes, fenetres, fleur, fois, herbes, nuage, poser, rayons, rond, semis, toit, tours, vagues, velo,
} from './traits.js';

const JOURS = ['jour', 'crepuscule', 'or', 'pastel'];
const NUITS = ['nuit', 'neon', 'acier'];

/** Un astre dans son halo, posé quelque part dans le haut du ciel. */
const astre = (t, r = 26, y = 70) => {
  const [x, h] = [t.entier(46, 154), y + t.entier(-18, 18)];
  return `1 ${rond(x, h, r * 2.1)}\n2 ${rond(x, h, r)}`;
};
const etoiles = (t, n = 26, bas = 130) => `@souffle\n2 ${semis(t.entier(1, 1e6), n, 0, 0, 200, bas)}\n@`;
const nuages = (t) => `@derive\n7/0.55 ${nuage(t.entier(30, 80), t.entier(40, 70), t.entier(50, 90))}${nuage(t.entier(120, 175), t.entier(60, 110), t.entier(40, 70))}\n@`;
const graine = (t) => t.entier(1, 1e6);

/** Chaque décor : [ce qu'il montre, le motif qui bouge par-dessus ou null, ses ambiances possibles, son dessin (t : le hasard de l'œuvre)]. */
export const DECORS = Object.freeze({
  espace: ['un vaisseau devant une planète', 'etoiles', ['nuit', 'neon', 'crepuscule'], (t) => {
    const [x, y, r] = [t.entier(80, 130), t.entier(96, 130), t.entier(46, 66)];
    return `${etoiles(t, 40, 300)}
6 ${rond(x, y, r)}
1/0.5 M${x - r} ${y}A${r} ${r} 0 0 0 ${x + r} ${y}Q${x} ${y + r * 0.7} ${x - r} ${y}z
${t.vrai(0.6) ? `7-4 M${x - r - 26} ${y + 22}Q${x} ${y + 44} ${x + r + 26} ${y - 22}` : `4 ${rond(x - 16, y - 14, 9)}${rond(x + 18, y - 26, 6)}${rond(x + 8, y + 8, 5)}`}
3 ${rond(t.entier(20, 50), t.entier(30, 60), t.entier(8, 14))}
@flotte
7 M92 204Q100 176 108 204V244H92z
6 M92 226L80 250H92zM108 226L120 250H108zM96 244h8l-4 26z
5 ${rond(100, 212, 5)}
@
5 M0 300V282Q100 262 200 282V300z`;
  }],
  planete: ['une base sous des dômes, sur un sol inconnu', 'etoiles', ['neon', 'crepuscule', 'nuit', 'glace'], (t) => `${etoiles(t)}
${astre(t, 32, 66)}
7/0.5 ${rond(t.entier(20, 60), 40, 9)}
3 ${cretes(graine(t), 120, 176, 5)}
4 ${cretes(graine(t), 170, 200, 4)}
7/0.35 M34 214A42 42 0 0 1 118 214zM112 214A28 28 0 0 1 168 214z
2 ${boite(58, 192, 8, 22)}${boite(74, 184, 8, 30)}${boite(90, 196, 8, 18)}${boite(136, 198, 7, 16)}
5 ${boite(28, 212, 146, 6)}
5 M0 240Q90 220 200 244V300H0z
7 ${poser('homme', t.entier(70, 130), 250, 52)}`],
  robot: ['un robot et sa petite lumière, dans une ville de néons', null, ['neon', 'nuit', 'acier'], (t) => `1 ${rond(100, 120, 88)}
3 ${tours(graine(t), 90, 170, 14, 26)}
2 ${fenetres(graine(t), 4, 180, 14, 7, 4, 5, 14, 12, 0.35)}
5 M0 268H200V300H0z
4 ${boite(62, 168, 76, 66)}${boite(70, 234, 20, 40)}${boite(110, 234, 20, 40)}${boite(44, 176, 14, 54)}${boite(142, 176, 14, 54)}
7 ${boite(66, 108, 68, 50)}
5 ${boite(92, 158, 16, 10)}${boite(98, 88, 4, 20)}${boite(74, 118, 52, 24)}
@souffle
6 ${rond(100, 86, 6)}${rond(88, 130, 6)}${rond(112, 130, 6)}${rond(100, 200, 10)}
@`],
  desert: ['un cavalier seul entre des rochers rouges', 'poussiere', ['desert', 'crepuscule', 'or'], (t) => `${astre(t, 30, 84)}
3 M0 200V128H14L22 110H58L68 132H82V200zM118 200V146L128 122H168L178 142H200V200z
4 M0 196Q100 180 200 196V300H0z
5 ${poser('cavalier', t.entier(76, 124), 236, 62)}
5/0.3 ${rond(100, 238, 48, 4)}
5 ${poser('cactus', t.entier(14, 40), 280, t.entier(80, 120))}${poser('cactus', t.entier(166, 190), 262, t.entier(40, 70))}
5 M0 276Q90 262 200 280V300H0z`],
  dunes: ['des dunes, quelques palmiers et une caravane', 'poussiere', ['desert', 'or', 'crepuscule'], (t) => `${astre(t, 28, 74)}
3 M0 170Q60 110 120 150T200 130V220H0z
4 M0 204Q80 150 140 184T200 176V300H0z
5 ${fois(4, (i) => poser(i % 2 ? 'homme' : 'capuche', 60 + i * 24, 196 - i * 2, 26))}
6/0.6 M0 250Q90 196 200 240V300H0z
5 ${poser('palmier', t.entier(26, 50), 262, 110)}${poser('palmier', t.entier(60, 74), 266, 78, -1)}
7/0.6 M140 266Q166 256 196 266Q166 274 140 266z`],
  casbah: ['une vieille ville blanche en terrasses et ses arcades', 'poussiere', ['desert', 'jour', 'or'], (t) => `${astre(t, 24, 56)}
3 ${tours(graine(t), 104, 150, 22, 40)}
3 M150 150V76h16v74zM146 76L158 52 170 76z
7 ${boite(8, 150, 60, 70)}${boite(76, 140, 50, 70)}${boite(134, 156, 62, 70)}M88 140q13 -24 26 0z
4 ${boite(0, 200, 200, 100)}
5 ${boite(20, 164, 8, 12)}${boite(44, 164, 8, 12)}${boite(90, 156, 8, 12)}${boite(108, 156, 8, 12)}${boite(152, 172, 8, 12)}${boite(174, 172, 8, 12)}
5 ${fois(3, (i) => `M${12 + i * 64} 300V244q24 -34 48 0V300z`)}
6 ${fois(3, (i) => `M${8 + i * 64} 212h56l-6 16h-44z`)}
7 ${poser('capuche', t.choix([36, 100, 164]), 296, 48)}`],
  metropole: ['une grande ville la nuit, ses fenêtres allumées', null, NUITS, (t) => `${astre(t, 20, 50)}
3 ${tours(graine(t), 84, 140, 14, 26)}
4 ${tours(graine(t), 120, 190, 18, 34)}
2 ${fenetres(graine(t), 5, 196, 13, 6, 5, 6, 15.5, 12, 0.5)}
5 M0 262H200V300H0z
2/0.3 ${fois(6, (i) => boite(12 + i * 33, 270, 12, 26))}
5-2 M40 262V214q0 -8 10 -8M160 262V214q0 -8 -10 -8
2 ${rond(51, 207, 4)}${rond(149, 207, 4)}
5 ${poser('homme', t.entier(80, 120), 270, 54)}`],
  ruelle: ['une silhouette en chapeau sous un réverbère, dans une ruelle', 'pluie', ['nuit', 'acier', 'gris', 'sepia'], (t) => `3 M0 0H62L76 210H0zM200 0H138L126 210H200z
5/0.5 ${fois(6, (i) => boite(8, 18 + i * 32, 18, 20) + boite(174, 18 + i * 32, 18, 20))}
2 ${boite(t.choix([8, 174]), 18 + 32 * t.entier(0, 5), 18, 20)}
4 M76 206H126L200 300H0z
2/0.25 M132 84L70 290H198z
5-5 M150 288V92Q150 80 134 80
2 ${rond(132, 86, 8, 6)}
5 M74 288V212Q74 194 90 192Q80 190 81 176H76v-4h8q2 -14 16 -14t16 14h8v4h-5q1 14 -9 16Q126 194 126 212V288z
5/0.6 M74 288H126L96 300H20z
@souffle
7/0.6 M118 186q8 -8 2 -16t4 -18q6 10 2 18t-4 18z
@`],
  foret: ['une cabane allumée au fond d’une forêt de sapins', 'brume', ['foret', 'nuit', 'glace'], (t) => `${astre(t, 24, 60)}
3 ${fois(9, (i) => poser('sapin', 6 + i * 24, 208, t.entier(100, 150)))}
4 M0 200Q100 186 200 200V300H0z
5 ${poser('maison', 100, 226, 46)}
2 ${boite(90, 208, 9, 9)}${boite(104, 208, 9, 9)}
2/0.3 M88 226H114L140 300H60z
5 ${poser('sapin', 14, 296, t.entier(190, 250))}${poser('sapin', 186, 300, t.entier(180, 240))}${poser('sapin', 46, 304, t.entier(90, 130))}`],
  manoir: ['une maison biscornue sur sa colline, une seule fenêtre allumée', 'brume', ['sang', 'nuit', 'foret', 'gris'], (t) => `${astre(t, 38, 86)}
5 ${poser('oiseau', 40, 60, 20)}${poser('oiseau', 60, 48, 14)}${poser('oiseau', 158, 50, 18)}
4 M0 244Q90 176 200 232V300H0z
5 M62 212V134L56 134 76 100 96 134H98V116L94 116 112 78 130 116 126 116V150H146V136L142 136 156 112 170 136H166V214z
2 ${boite(...t.choix([[107, 124], [72, 148], [150, 160]]), 9, 13)}
3 ${boite(72, 174, 9, 13)}${boite(126, 164, 9, 13)}
7/0.4 M106 212V190q6 -8 12 0v22z
5 ${poser('mort', t.entier(18, 34), 262, 130)}
5 M0 272Q100 248 200 276V300H0z
5 ${fois(12, (i) => `M${i * 18} 290V262l3 -6 3 6v28z`)}${boite(0, 270, 200, 3)}`],
  cimetiere: ['des croix penchées dans la brume, une main qui sort de terre', 'brume', ['sang', 'foret', 'nuit', 'gris'], (t) => `${astre(t, 34, 70)}
3 ${fois(6, (i) => poser('mort', 14 + i * 36, 200, t.entier(80, 130), i % 2 ? 1 : -1))}
4 M0 196Q100 180 200 200V300H0z
3 M28 222V190q10 -14 20 0v32zM146 216V188q9 -12 18 0v28z
5 M70 236l3 -36h-12l1 -8h12l1 -14h8l-1 14h12l-1 8h-12l-3 36zM170 250l-4 -34h-10v-7h9l-1 -12h7l1 12h10v7h-9l4 34z
5 M0 262Q60 238 120 258T200 256V300H0z
6 ${poser('main', t.entier(96, 126), 270, 66)}`],
  chateau: ['un château fort et ses bannières au bout d’un chemin', null, ['or', 'crepuscule', 'jour', 'foret'], (t) => `${astre(t, 24, 58)}
3 ${cretes(graine(t), 90, 170, 5)}
4 M0 214Q100 150 200 214V300H0z
5 M50 192V116h-4v-12h6v6h6v-6h6v6h6v-6h6v12h-4v26h14v-46h-4v-12h7v6h7v-6h7v6h7v-6h7v12h-4v46h14v-26h-4v-12h6v6h6v-6h6v6h6v-6h6v12h-4v76z
6 M62 104V80l20 7 -20 7zM100 80V52l24 8 -24 8zM138 104V80l20 7 -20 7z
2 ${boite(60, 134, 5, 11)}${boite(136, 134, 5, 11)}${boite(97, 112, 6, 14)}
2 M90 192V168q10 -14 20 0v24z
7/0.6 M92 192H108Q104 224 136 246T120 300H70Q104 262 92 240T92 192z
5 ${poser('cavalier', t.entier(112, 124), 266, 34)}`],
  dragon: ['un dragon au-dessus d’une tour', 'braises', ['crepuscule', 'sang', 'nuit', 'foret'], (t) => `${astre(t, 40, 92)}
3 ${cretes(graine(t), 130, 200, 4)}
5 M78 300L84 142H76V122H84V130H92V122H108V130H116V122H124V142H116L122 300z
2 M94 172q6 -10 12 0v16h-12z
@flotte
5 M30 98Q58 62 96 84Q120 96 146 74Q160 60 176 70L190 72 178 80Q168 84 160 94Q138 120 100 108Q64 98 52 120Q46 134 58 142Q34 142 30 98z
6 M70 82Q60 40 24 26Q36 46 28 60Q40 60 42 74Q54 72 70 82zM112 88Q122 46 160 26Q150 48 160 58Q146 62 146 76Q130 76 112 88z
2 ${rond(174, 72, 1.8)}
@
4 M0 270Q100 240 200 272V300H0z`],
  bataille: ['des soldats dans la fumée, des barbelés, des avions au loin', 'braises', ['acier', 'sang', 'sepia', 'desert'], (t) => `${astre(t, 30, 96)}
5 ${poser('avion', t.entier(40, 70), 44, 26)}${poser('avion', t.entier(110, 150), 64, 20)}
@souffle
3/0.8 M30 200Q10 150 34 120T24 60Q56 90 50 130T62 200zM150 206Q136 150 158 128T160 70Q186 104 178 140T186 206z
@
3 M0 196L30 184 50 198 80 180 110 196 140 186 200 200V300H0z
4 M0 224Q100 200 200 226V300H0z
5 ${[40, 78, 112, 150].map((x, i) => poser(i % 2 ? 'marcheur' : 'coureur', x, 232 - (i % 2) * 6, t.entier(52, 62))).join('')}
5-3 M46 184L72 170M84 180L104 162M118 184L144 168M156 178L176 162
5 M0 262Q100 244 200 264V300H0z
5-2 M0 252Q20 236 40 252T80 252T120 252T160 252T200 252M20 268V234M100 262V232M180 268V234`],
  mer: ['un voilier devant un phare', 'reflets', [...JOURS, 'glace', 'nuit'], (t) => `${astre(t, 26, 78)}
${nuages(t)}
3 M0 160H200V300H0z
5 M156 178l6 -76h16l6 76z
7 M160 128h20l2 18h-23z
2 ${boite(162, 92, 16, 10)}
5 M158 92L170 80 182 92z
2/0.35 M162 97L0 60V120zM178 97L200 90V106z
5 M130 184Q160 164 200 172V200H130z
4 ${vagues(196, 5, 50)}
@flotte
5 ${poser('bateau', t.entier(60, 86), 222, t.entier(80, 104))}
@
3 ${vagues(230, 6, 44)}
5 ${vagues(264, 7, 56)}`],
  'fond-marin': ['un petit sous-marin parmi les poissons', null, ['glace', 'nuit', 'foret'], (t) => `2/0.14 M40 0H70L20 300H-40zM90 0H130L120 300H50zM150 0H176L240 300H170z
3 ${cretes(graine(t), 180, 240, 5)}
@flotte
6 M50 140Q50 116 84 116H130Q160 116 160 140T130 164H84Q50 164 50 140zM92 116V98h26v18zM50 140L34 124V156z
5 ${boite(102, 84, 3, 16)}${boite(102, 84, 14, 3)}
2 ${rond(82, 140, 8)}${rond(106, 140, 8)}${rond(130, 140, 8)}
@
2/0.25 M158 134L200 110V176L158 146z
@derive
7 ${fois(6, () => { const [x, y] = [t.entier(20, 170), t.entier(30, 250)]; return `M${x} ${y}q8 -8 18 0q-10 8 -18 0l-7 -5v10z`; })}
@
7/0.5 ${semis(graine(t), 14, 30, 20, 140, 90, 1, 3)}
5 ${herbes(graine(t), 300, 26, 40, 110, 6)}`],
  montagne: ['un marcheur au pied d’un sommet enneigé', 'brume', ['glace', 'jour', 'crepuscule', 'nuit'], (t) => {
    const x = t.entier(80, 124);
    return `${astre(t, 20, 50)}
3 ${cretes(graine(t), 110, 180, 5)}
4 M-10 240L${x} 62L214 240z
7 M${x} 62l34 53 -14 -6 -10 14 -14 -14 -12 12 -9 -16 -10 10z
5 M-10 270L60 206 110 240 160 212 210 250V300H-10z
7 M60 206l18 12 -10 0 -8 8 -7 -8 -9 2z
7 ${poser('marcheur', 122, 236, 34)}
7-1.5 M132 236L128 214`;
  }],
  neige: ['un village sous la neige, une fenêtre éclairée', 'neige', ['glace', 'nuit', 'pastel'], (t) => `${astre(t, 18, 48)}
3 ${cretes(graine(t), 100, 160, 4)}
7 M0 190Q100 160 200 186V300H0z
5 ${poser('sapin', 22, 214, 90)}${poser('sapin', 178, 210, 100)}${poser('sapin', 152, 206, 60)}
5 ${poser('maison', 92, 224, 60)}
7 M56 194L92 160 128 194 124 199 92 170 60 199z
2 ${boite(80, 202, 10, 11)}${boite(96, 202, 10, 11)}
4 M0 246Q90 222 200 250V300H0z
7 M0 256Q90 232 200 260V300H0z
6 ${poser('femme', t.entier(130, 156), 266, 46)}`],
  route: ['une voiture sur une longue route droite', null, ['desert', 'crepuscule', 'jour', 'or'], (t) => `${astre(t, 30, 96)}
${nuages(t)}
3 ${cretes(graine(t), 116, 160, 6)}
4 M0 160H200V300H0z
5 M94 160H106L190 300H10z
2 ${fois(6, (i) => { const y = 166 + i * i * 4.4; return `M${100 - 0.7 - i * 0.6} ${y}h${1.4 + i * 1.2}l${i * 0.4} ${4 + i * 3}h${-1.4 - i * 2}z`; })}
6 M76 244q-3 -20 8 -22l6 -14h22l6 14q11 2 8 22z
7 M94 212h14l4 10H90z
2 ${rond(83, 232, 4)}${rond(119, 232, 4)}
5 ${boite(79, 244, 10, 7)}${boite(113, 244, 10, 7)}
5-3 M${t.choix([26, 176])} 262V128M${t.choix([20, 182])} 262V150`],
  gare: ['un train à vapeur qui arrive', null, ['sepia', 'crepuscule', 'acier', 'nuit'], (t) => `${astre(t, 24, 60)}
@souffle
7/0.6 M104 130Q80 104 104 84T86 40Q90 16 130 0H176Q134 24 140 50T132 96T116 130z
@
3 ${cretes(graine(t), 130, 176, 5)}
4 M0 196H200V300H0z
5-3 M92 200L40 300M120 200L172 300
5 ${fois(6, (i) => { const y = 206 + i * i * 3.4; return boite(88 - i * 9, y, 36 + i * 18, 2 + i); })}
5 M66 248V168Q66 140 106 140T146 168V248z
5 ${boite(98, 116, 16, 28)}${boite(94, 112, 24, 7)}
3 ${rond(106, 176, 26)}
5 ${rond(106, 176, 20)}
@souffle
2 ${rond(106, 176, 10)}
@
6 M60 238H152L164 258H48z`],
  stade: ['un sportif seul sous les projecteurs d’un stade', null, ['nuit', 'jour', 'neon', 'crepuscule'], (t) => `2/0.18 M30 60L-10 260H120zM170 60L210 260H80z
3 M0 170Q100 130 200 170V220H0z
7/0.5 ${semis(graine(t), 60, 4, 164, 192, 34, 1, 1.8)}
5-4 M30 180V56M170 180V56
2 ${boite(14, 40, 32, 20)}${boite(154, 40, 32, 20)}
4 M0 206H200V300H0z
7/0.6 M0 226H200V229H0zM88 206h2l-20 94h-4zM110 206h2l24 94h-4z
5/0.35 ${rond(98, 284, 46, 5)}
5 ${poser('coureur', 96, 282, 118)}
6 M76 206L108 202 104 246 82 240z
${t.vrai(0.5) ? `7 ${rond(150, 272, 11)}\n5 ${rond(150, 272, 4)}` : `7 ${rond(142, 190, 8)}`}`],
  ring: ['deux combattants face à face devant le soleil', 'braises', ['sang', 'or', 'crepuscule', 'nuit'], (t) => `1 ${rond(100, 126, 92)}
2 ${rond(100, 126, 64)}
3 ${toit(100, 236, 230, 40)}
5 M0 232H200V300H0z
5 ${poser('coureur', 58, 234, 110)}${poser('coureur', 142, 234, 110, -1)}
6 M46 162l24 -4 2 9 -24 4zM154 162l-24 -4 -2 9 24 4z
${t.vrai(0.5) ? '7-2.5 M86 164L118 104M114 164L82 104' : `4 ${boite(0, 246, 200, 3)}${boite(0, 262, 200, 3)}`}`],
  concert: ['un micro sur une scène, des rideaux et un projecteur', 'ondes', ['neon', 'sang', 'nuit', 'or'], (t) => `2/0.22 M${t.entier(60, 140)} 0L30 260H170z
6 M0 0H44Q40 120 10 240H0zM200 0H156Q160 120 190 240H200z
5/0.35 M14 0H22Q22 120 4 220H0zM186 0H178Q178 120 196 220H200z
6 ${fois(5, (i) => `M${i * 40} 0h40q-2 34 -20 34t-20 -34z`)}
4 M0 244H200V300H0z
2/0.4 ${rond(100, 262, 60, 10)}
5 ${boite(98, 134, 4, 126)}${rond(100, 262, 20, 4)}
7 M88 116q0 -20 12 -20t12 20l-6 22h-12z
5 M88 112h24v3H88zM90 104h20v2H90z
5 ${fois(9, (i) => `${rond(10 + i * 23, 290, 9)}${boite(1 + i * 23, 296, 18, 10)}`)}`],
  banc: ['deux silhouettes sur un banc, sous un arbre en fleurs', 'petales', ['pastel', 'crepuscule', 'or', 'nuit'], (t) => `${astre(t, 34, 90)}
3 ${cretes(graine(t), 160, 190, 3)}
4 M0 206Q100 190 200 208V300H0z
5-7 M160 262Q148 200 162 150Q150 120 118 104M162 150Q180 130 190 110
6 ${rond(112, 92, 26)}${rond(148, 74, 32)}${rond(184, 92, 30)}${rond(86, 108, 16)}
7/0.5 ${rond(130, 70, 10)}${rond(168, 98, 10)}${rond(104, 96, 7)}
5 ${poser('assis', 66, 244, 74)}${poser('assis', 96, 244, 68)}
5 ${boite(36, 222, 92, 6)}${boite(36, 234, 92, 6)}${boite(32, 246, 100, 6)}${boite(42, 220, 5, 50)}${boite(117, 220, 5, 50)}
5/0.25 ${rond(86, 272, 60, 5)}`],
  danse: ['un couple qui danse sous des lampions', 'confettis', ['nuit', 'or', 'pastel', 'neon'], (t) => `1 ${rond(100, 160, 92)}
5-1.5 M-4 40Q60 92 110 52T204 60M-4 90Q50 120 100 96T204 110
@balance
6 ${rond(26, 62, 9, 11)}${rond(120, 58, 9, 11)}${rond(56, 116, 8, 10)}
2 ${rond(72, 78, 9, 11)}${rond(166, 58, 9, 11)}${rond(140, 100, 8, 10)}
@
4 M0 250H200V300H0z
5/0.3 ${rond(100, 270, 52, 7)}
5 ${poser('homme', 86, 268, 116)}
7 ${poser('femme', 116, 268, 106)}
5-6 M98 186L134 172
7-5 M112 186L78 178
5 ${rond(116, 169, 9, 10)}`],
  salon: ['un canapé, une lampe et une télévision allumée', null, ['pastel', 'or', 'neon', 'jour'], (t) => {
    const [canape, coussin] = t.choix([[6, 3], [3, 6], [5, 6], [6, 5]]);
    const gens = t.choix([() => poser('chat', t.entier(100, 116), 196, 40), () => poser('chien', 110, 196, 44), () => poser('assis', 92, 200, 74) + poser('assis', 122, 200, 52), () => poser('assis', 108, 200, 74)]);
    return `1 ${boite(0, 0, 200, 214)}
7 ${boite(20, 34, 60, 70)}
0 ${boite(25, 39, 23, 60)}${boite(52, 39, 23, 60)}
3 ${boite(t.entier(96, 110), 40, 34, 44)}${boite(150, 56, 26, 32)}
2 ${boite(102, 48, 22, 24)}${boite(155, 62, 16, 16)}
4 ${boite(0, 214, 200, 86)}
5 ${boite(171, 128, 4, 92)}${rond(173, 222, 16, 4)}
@souffle
2 M158 130L166 104H180L188 130z
@
${canape} M36 170Q36 154 50 154H130Q144 154 144 170V206H36z
${canape} M22 182Q22 172 33 172T44 182V218H22zM136 182Q136 172 147 172T158 182V218H136z
${coussin} ${boite(44, 196, 92, 22)}
7 ${boite(52, 174, 26, 22)}
${canape === 5 ? 7 : 5} ${gens()}
5 ${boite(28, 218, 6, 10)}${boite(146, 218, 6, 10)}
5 ${boite(62, 250, 76, 50)}
2 ${boite(68, 256, 64, 44)}`;
  }],
  immeuble: ['une façade où chaque fenêtre raconte une histoire', null, ['crepuscule', 'nuit', 'pastel', 'jour'], (t) => {
    const gens = ['homme', 'femme', 'chat', 'assis', 'chien', 'marcheur'];
    const cases = Array.from({ length: 12 }, (_, i) => [28 + (i % 3) * 52, 34 + Math.floor(i / 3) * 58, t.vrai(0.6)]);
    return `3 ${boite(12, 14, 176, 286)}
4 ${boite(6, 8, 188, 10)}${fois(3, (i) => boite(12, 84 + i * 58, 176, 3))}
5 ${cases.filter((c) => !c[2]).map(([x, y]) => boite(x, y, 40, 42)).join('')}
2 ${cases.filter((c) => c[2]).map(([x, y]) => boite(x, y, 40, 42)).join('')}M0 0z
5 ${cases.filter((c) => c[2]).map(([x, y]) => poser(t.choix(gens), x + 20, y + 42, 36)).join('')}M0 0z
6 ${cases.filter((_, i) => i % 4 === 1).map(([x, y]) => `M${x} ${y}h14q-2 24 -14 34z`).join('')}
7 ${cases.map(([x, y]) => boite(x - 3, y + 42, 46, 4)).join('')}
5 ${boite(82, 266, 36, 34)}
6 ${boite(86, 270, 28, 30)}`;
  }],
  toits: ['des toits de zinc et un chat sous la lune', null, ['nuit', 'crepuscule', 'gris', 'pastel'], (t) => `${astre(t, 28, 66)}
3 M136 190L148 120 152 60 154 40 156 60 160 120 172 190zM140 160h28v4h-28z
4 M0 180L16 150H74L88 180V300H0z
3 M84 200L96 164H160L176 200V300H84z
4 ${boite(24, 122, 24, 30)}${boite(120, 146, 20, 20)}
6 ${boite(27, 112, 6, 10)}${boite(38, 112, 6, 10)}${boite(124, 136, 5, 10)}${boite(132, 136, 5, 10)}
2 ${boite(26, 192, 18, 26)}${boite(110, 212, 18, 28)}
5 ${boite(52, 192, 18, 26)}${boite(140, 212, 18, 28)}
5 M0 262L40 236H200V300H0z
5 ${poser('chat', t.entier(110, 160), 238, 52)}`],
  torii: ['un portique rouge devant une montagne et des cerisiers', 'petales', ['pastel', 'crepuscule', 'jour', 'nuit'], (t) => `${astre(t, 30, 72)}
3 M-10 196L84 92Q100 84 116 92L210 196z
7 M66 112L84 92Q100 84 116 92L134 112 122 108 112 118 100 108 88 118 78 108z
4 M0 190H200V300H0z
7/0.5 ${boite(20, 204, 50, 2)}${boite(130, 212, 56, 2)}${boite(70, 226, 60, 2)}
6 M34 128Q100 146 166 128L170 140Q100 156 30 140z
6 ${boite(48, 164, 104, 9)}${boite(56, 142, 11, 116)}${boite(133, 142, 11, 116)}${boite(95, 144, 10, 22)}
5 M0 262Q100 244 200 262V300H0z
5-5 M-4 180Q30 150 24 96M20 130Q40 110 56 104
1 ${[[14, 84, 16], [34, 96, 14], [52, 100, 11], [4, 108, 14]].map((a) => rond(...a)).join('')}
5 ${poser('femme', 100, 262, 44)}`],
  dynastie: ['un palais aux toits relevés dans la brume du matin', 'brume', ['or', 'foret', 'sang', 'crepuscule'], (t) => `${astre(t, 34, 70)}
3 ${cretes(graine(t), 100, 170, 4)}
5 ${toit(100, 132, 104, 32)}${boite(68, 132, 64, 22)}${toit(100, 170, 150, 32)}${boite(48, 170, 104, 44)}
6 ${fois(6, (i) => boite(52 + i * 18, 172, 6, 42))}${fois(4, (i) => boite(72 + i * 17, 134, 5, 20))}
2 ${boite(94, 184, 12, 30)}
4 M20 214H180L200 240H0z
7/0.4 ${fois(5, (i) => boite(72 - i * 6, 216 + i * 9, 56 + i * 12, 3))}
5 M0 256H200V300H0z
5 ${poser('capuche', t.entier(70, 130), 262, 60)}`],
  dome: ['un palais à coupoles qui se reflète dans un bassin', 'ondes', ['or', 'crepuscule', 'pastel', 'nuit'], (t) => `${astre(t, 34, 70)}
7 M72 128Q64 96 100 72Q136 96 128 128zM42 146Q38 128 54 116Q70 128 66 146zM134 146Q130 128 146 116Q162 128 158 146z
7 ${boite(50, 128, 100, 62)}${boite(98, 56, 4, 18)}${boite(14, 96, 9, 94)}${boite(177, 96, 9, 94)}M10 96Q18 74 27 96zM173 96Q182 74 190 96z
3 M84 190V156q16 -26 32 0V190zM58 190V166q9 -14 18 0V190zM124 190V166q9 -14 18 0V190z
4 M0 188H200V300H0z
3 M60 200H140L172 300H28z
7/0.35 M80 200H120L112 236Q100 270 88 236z
5 ${poser('arbre', 14, 236, 60)}${poser('arbre', 186, 236, 60)}
6 ${poser('femme', t.entier(30, 44), 280, 60)}${poser('homme', 166, 280, 62)}`],
  jungle: ['un temple oublié dans la jungle', 'lucioles', ['foret', 'or', 'crepuscule'], (t) => `${astre(t, 30, 66)}
3 M30 220V196H46V172H62V148H76V122H124V148H138V172H154V196H170V220z
5 M90 148V132h20v16zM88 220V190q12 -16 24 0v30z
7/0.4 ${fois(7, (i) => boite(92, 150 + i * 6, 16, 2))}
4 M0 214Q100 200 200 216V300H0z
5 ${poser('palmier', 22, 270, t.entier(150, 190))}${poser('palmier', 180, 276, t.entier(160, 200), -1)}
5 ${herbes(graine(t), 300, 34, 30, 80, 9)}
6 M130 96q14 -12 20 2q8 0 4 8q-6 14 -26 24q-2 -20 2 -34z
2 M150 98l9 4 -8 4z`],
  ile: ['une île, un palmier et un coffre', 'reflets', ['jour', 'crepuscule', 'or', 'pastel'], (t) => `${astre(t, 30, 74)}
${nuages(t)}
4 M0 176H200V300H0z
7/0.5 ${boite(16, 190, 50, 2)}${boite(140, 200, 50, 2)}
@flotte
5 ${poser('bateau', t.entier(24, 44), 178, 30)}
@
2 M10 262Q60 200 110 204T196 262z
5 ${poser('palmier', 112, 220, t.entier(120, 150))}
6 M56 236h36v18H56zM56 236q0 -12 18 -12t18 12z
5 ${boite(56, 235, 36, 3)}${boite(71, 232, 6, 9)}
3 ${vagues(256, 5, 50)}
5/0.4 ${vagues(280, 5, 60)}`],
  fete: ['un chapiteau, une grande roue et des ballons', 'confettis', ['pastel', 'jour', 'neon', 'crepuscule'], (t) => `${astre(t, 22, 50)}
@tourne
3-3 ${rond(146, 140, 46)}${rond(146, 140, 6)}M146 94V186M100 140H192M113 107L179 173M113 173L179 107
@
3 M144 140L122 226H128L146 156 164 226H170L148 140z
7 M22 158L78 104 134 158z
6 M22 158L78 104 50 158zM78 104L78 158H104z
7 ${boite(28, 158, 100, 68)}
6 ${fois(4, (i) => boite(28 + i * 28, 158, 14, 68))}
5 M66 226V190q12 -20 24 0v36z
6 M78 104V84l18 6 -18 6z
4 M0 224H200V300H0z
@flotte
2 ${rond(t.entier(24, 40), 60, 12, 14)}
6 ${rond(56, 40, 11, 13)}
@
5 ${poser('homme', 60, 274, 54)}${poser('femme', 82, 274, 50)}${poser('homme', 104, 274, 34)}`],
  enquete: ['un mur d’indices, des photos reliées par un fil rouge', null, ['acier', 'nuit', 'sepia', 'or'], (t) => {
    const p = [[24, 26], [84, 18], [142, 34], [32, 100], [96, 92], [146, 116], [54, 172]].map(([x, y]) => [x + t.entier(-6, 6), y + t.entier(-6, 6)]);
    return `3 ${boite(8, 8, 184, 232)}
4 ${boite(14, 14, 172, 220)}
7 ${p.map(([x, y]) => boite(x, y, 38, 46)).join('')}
5 ${p.map(([x, y], i) => (i % 3 === 2 ? fois(4, (k) => boite(x + 5, y + 8 + k * 8, 28, 2)) : `${rond(x + 19, y + 17, 7)}M${x + 7} ${y + 36}q0 -11 12 -11t12 11z`)).join('')}
6-1.5 M${p.map(([x, y]) => `${x + 19} ${y + 2}`).join('L')}
6 ${p.map(([x, y]) => rond(x + 19, y + 2, 3)).join('')}
2/0.22 M150 300L60 60H190z
5 M0 262H200V300H0z
5 ${poser('homme', 142, 300, 150)}`;
  }],
  justice: ['les colonnes d’un palais de justice, un homme seul sur les marches', null, ['acier', 'sepia', 'crepuscule', 'gris'], (t) => `${astre(t, 24, 48)}
7 M14 116L100 66 186 116z
3 M40 110L100 76 160 110z
7 ${boite(18, 118, 164, 12)}
5 ${boite(26, 130, 148, 90)}
7 ${fois(6, (i) => boite(26 + i * 27, 130, 14, 90))}
4 ${fois(5, (i) => boite(14 - i * 8, 220 + i * 12, 172 + i * 16, 12))}
3 ${fois(5, (i) => boite(14 - i * 8, 220 + i * 12, 172 + i * 16, 3))}
5 M0 280H200V300H0z
5 ${poser('homme', t.entier(70, 130), 256, 62)}
5/0.3 M80 256H120L160 300H100z`],
  espion: ['un homme en manteau, sa mallette, et une cible de lumière', null, ['acier', 'nuit', 'neon', 'sang'], (t) => `3 ${tours(graine(t), 110, 180, 16, 30)}
2 ${fenetres(graine(t), 4, 190, 13, 5, 4, 5, 15, 12, 0.3)}
@souffle
2/0.85 ${rond(100, 150, 72)}
@
0-2 ${rond(100, 150, 54)}M100 70V230M20 150H180
4 M0 256H200V300H0z
5 ${poser('marcheur', 100, 268, 150)}
5 M78 146Q100 132 118 146L126 222H72z
5 M84 128q0 -16 19 -16t19 16h7v4H77v-4z
6 ${boite(118, 196, 32, 24)}
5-2.5 M128 196v-7h12v7`],
  campagne: ['une ferme, un champ et un grand arbre', null, ['jour', 'or', 'crepuscule', 'foret'], (t) => `${astre(t, 24, 64)}
${nuages(t)}
3 M0 170Q50 140 110 160T200 146V220H0z
4 M0 194Q100 170 200 196V300H0z
6 M32 204V164L56 142 80 164V204z
5 ${boite(48, 180, 16, 24)}M28 166L56 138 84 166 80 170 56 147 32 170z
5 ${poser('arbre', t.entier(140, 160), 214, 110)}
2/0.7 ${fois(6, (i) => `M${100 - 3 + i * 2 - 8} 214L${-50 + i * 50} 300h22L${100 + i * 2 - 6} 214z`)}
5 ${poser('homme', 112, 236, 40)}${poser('chien', 134, 238, 20)}`],
  chambre: ['une femme à sa fenêtre, une plante et la ville dehors', null, ['pastel', 'crepuscule', 'acier', 'or'], (t) => `4 ${boite(0, 0, 200, 300)}
7 ${boite(36, 30, 128, 170)}
1 ${boite(44, 38, 112, 154)}
2 ${rond(t.entier(70, 130), 84, 20)}
3 M44 192V150H60V132H80V156H100V124H118V146H138V136H156V192z
7 ${boite(97, 38, 6, 154)}${boite(44, 104, 112, 5)}
6 M20 20H52Q54 130 24 214H20zM180 20H148Q146 130 176 214H180z
7 ${boite(28, 198, 144, 9)}
5 M68 300V250Q68 226 88 222Q78 190 100 188T112 222Q134 226 134 250V300z
5 M80 206Q76 180 100 180T122 210L126 244Q104 236 78 246z
6 ${boite(146, 176, 20, 22)}
5-3 M156 178Q150 160 142 154M156 178Q158 156 154 146M156 178Q164 162 172 158
5 ${rond(141, 153, 6, 4)}${rond(153, 144, 4, 7)}${rond(173, 157, 6, 4)}`],
  ecole: ['un pupitre devant un tableau noir', null, ['jour', 'pastel', 'sepia', 'or'], (t) => `1 ${boite(0, 0, 200, 220)}
3 ${boite(18, 40, 164, 106)}
5 ${boite(24, 46, 152, 94)}
7-2.5 ${t.vrai(0.5) ? 'M44 72L64 112 84 72 44 72M104 84H156M104 98H140' : 'M50 92A20 20 0 1 0 90 92A20 20 0 1 0 50 92M112 74L150 112M150 74L112 112'}
7 ${boite(40, 142, 14, 4)}
4 ${boite(0, 220, 200, 80)}
5 ${poser('assis', 100, 236, 92)}
6 M46 226H154L166 244H34z
5 ${boite(46, 244, 7, 50)}${boite(147, 244, 7, 50)}
2 ${boite(60, 218, 28, 8)}
7 ${boite(62, 212, 24, 6)}
6 ${rond(136, 219, 7)}`],
  hero: ['une silhouette à la cape sur un toit, au-dessus de la ville', null, ['nuit', 'crepuscule', 'neon', 'acier'], (t) => `1 ${rond(100, 104, 86)}
2 ${rond(100, 104, 54)}
3 ${tours(graine(t), 150, 210, 12, 24)}
2 ${fenetres(graine(t), 4, 220, 15, 5, 4, 5, 13, 11, 0.4)}
5 M56 300V232H50V222H150V232H144V300z
@balance
6 M92 130H112Q136 176 170 196Q140 206 126 222Q108 214 96 222Q92 176 92 130z
@
5 ${poser('homme', 100, 222, 116)}
5-7 M88 142L74 160 88 172M112 142L126 160 112 172`],
  volcan: ['une montagne qui explose au-dessus d’une ville', 'braises', ['sang', 'crepuscule', 'acier'], (t) => `@souffle
3 ${rond(100, 56, 40)}${rond(62, 42, 28)}${rond(140, 40, 32)}${rond(100, 16, 36)}
@
6 M84 126Q70 60 100 34Q130 60 116 126z
2 M92 126Q88 84 100 64Q112 84 108 126z
4 M-10 250L82 120H118L210 250z
6 M92 120H108L112 160 124 200 112 192 106 220 98 176 88 196z
3 ${tours(graine(t), 206, 240, 12, 24)}
2 ${fenetres(graine(t), 6, 246, 14, 3, 4, 5, 14, 10, 0.4)}
5 M0 272H200V300H0z
5 ${[30, 60, 92, 128, 160].map((x, i) => poser('coureur', x, 280, 34 + (i % 3) * 4, -1)).join('')}`],
  port: ['un cargo à quai sous les grues', 'reflets', ['acier', 'crepuscule', 'nuit', 'jour'], (t) => `${astre(t, 24, 58)}
3 ${tours(graine(t), 130, 164, 18, 34, 200)}
5-4 M40 190V60M20 74L90 62M40 60L70 66M160 190V84M110 96L186 84
5-1 M84 64V120M116 96V140
6 ${boite(74, 120, 20, 14)}
4 M0 186H200V300H0z
5 M20 176H176L160 216H36z
6 ${boite(48, 160, 24, 16)}${boite(100, 160, 24, 16)}
2 ${boite(74, 160, 24, 16)}${boite(74, 144, 24, 15)}
7 ${boite(136, 140, 26, 36)}
5 ${boite(141, 146, 6, 6)}${boite(151, 146, 6, 6)}
7/0.5 ${boite(20, 228, 70, 2)}${boite(110, 240, 60, 2)}${boite(50, 256, 80, 2)}
5 M0 276H200V300H0z
5 ${poser('homme', t.entier(30, 60), 278, 44)}`],
  table: ['une table dressée, un plat qui fume et deux verres', null, ['pastel', 'or', 'crepuscule', 'jour'], (t) => `1 ${rond(100, 120, 96)}
5-2 M100 0V44
6 M68 74Q100 14 132 74z
2/0.3 M70 74H130L180 210H20z
@souffle
7/0.6 M84 160q-10 -14 2 -26t0 -24q14 12 4 26t2 24zM112 160q-8 -12 2 -22t0 -22q12 12 4 24t0 20z
@
4 M0 206H200V300H0z
7 M0 200Q100 190 200 200V240Q180 254 160 240T120 240T80 240T40 240T0 240z
5 M58 172H142Q138 204 100 204T58 172z
6 ${boite(54, 168, 92, 6)}
7 M22 150h22q0 24 -9 26v20h8v4H23v-4h8v-20q-9 -2 -9 -26zM156 150h22q0 24 -9 26v20h8v4h-20v-4h8v-20q-9 -2 -9 -26z
${t.choix([2, 6])} M24 160h18q-1 13 -9 14t-9 -14zM158 160h18q-1 13 -9 14t-9 -14z`],
  portrait: ['un cadre vide au mur, un nom à retrouver', 'grain', ['sepia', 'or', 'acier', 'gris'], (t) => `3 ${fois(10, (i) => boite(i * 22, 0, 9, 300))}
2/0.2 M60 0H140L190 230H10z
6 ${boite(38, 44, 124, 160)}
2 ${boite(46, 52, 108, 144)}
4 ${boite(52, 58, 96, 132)}
1 ${rond(100, 116, 38, 44)}
5 M58 190Q58 156 90 152V140Q80 130 80 112Q80 88 100 88T120 112Q120 130 110 140V152Q142 156 142 190z
${t.vrai(0.5) ? '5 M76 104q-2 -26 24 -28t26 28q-8 -14 -26 -14t-24 14z' : '5 M72 94H128V88H116L112 68H88L84 88H72z'}
2 ${boite(76, 212, 48, 10)}
5 M0 262H200V300H0z
7 ${boite(20, 256, 160, 8)}`],
  projecteur: ['une salle obscure, un projecteur et son faisceau', 'grain', ['gris', 'sepia', 'nuit', 'neon'], (t) => `1 ${boite(20, 24, 160, 100)}
7 ${boite(26, 30, 148, 88)}
3 ${t.choix([`M26 118V96L60 66 90 92 120 58 174 100V118z${rond(140, 52, 9)}`, `${poser('coureur', 100, 114, 74)}`, `${poser('cavalier', 100, 114, 66)}`, `${poser('bateau', 100, 104, 62)}${boite(26, 106, 148, 12)}`])}
2/0.25 M26 118H174L112 236H92z
4 M0 150H200V300H0z
2/0.25 M40 150H160L112 236H92z
5 ${fois(7, (i) => `${rond(16 + i * 28, 196 + (i % 2) * 4, 9)}M${2 + i * 28} 226q0 -18 14 -18t14 18z`)}
3 ${boite(0, 218, 200, 12)}
5 ${rond(84, 246, 16)}${rond(118, 246, 16)}${boite(76, 254, 52, 30)}${boite(94, 284, 14, 16)}
3 ${rond(84, 246, 5)}${rond(118, 246, 5)}`],
  velo: ['une bicyclette le long d’une rivière', null, ['jour', 'pastel', 'or', 'crepuscule'], (t) => `${astre(t, 26, 70)}
${nuages(t)}
3 ${tours(graine(t), 130, 160, 16, 30, 190)}
4 M0 176H200V240H0z
7/0.5 ${boite(20, 190, 60, 2)}${boite(110, 200, 66, 2)}${boite(60, 214, 50, 2)}
5 ${poser('arbre', t.choix([24, 176]), 240, 130)}
3 M0 232H200V300H0z
5-4 ${velo(100, 276, 1.15)}
6 M130 212h26l-3 18h-20z
7 ${fleur(138, 208, 4)}${fleur(148, 206, 4)}`],
  coeur: ['une lettre, une rose et une ville le soir', 'petales', ['pastel', 'crepuscule', 'sang', 'nuit'], (t) => `${astre(t, 30, 66)}
3 ${tours(graine(t), 110, 150, 16, 30)}
2 ${fenetres(graine(t), 5, 160, 13, 3, 4, 6, 15, 12, 0.5)}
4 M0 196H200V300H0z
5/0.3 M34 216L150 200 164 278 48 294z
7 M30 208L146 192 160 270 44 286z
3 M30 208L98 244 146 192 98 238z
6 M94 252C84 236 66 250 96 270C122 246 102 234 94 252z
5-3.5 M184 292Q164 240 172 176
5 M172 226q-18 -12 -22 2q12 8 22 -2zM174 246q16 -14 22 0q-10 8 -22 0z
6 ${rond(172, 164, 15)}${rond(162, 156, 9)}${rond(182, 156, 9)}
5-1.5 M164 162q8 -10 16 0q-4 10 -12 6`],
});

/** Les ambiances : une palette chacune dans scenes.css, plus une nuance. */
export const AMBIANCES = Object.freeze(['nuit', 'neon', 'crepuscule', 'jour', 'desert', 'glace', 'foret', 'sang', 'sepia', 'gris', 'acier', 'pastel', 'or']);
/** Les nuances d'une ambiance (nuance-0 à nuance-4) : quelques degrés de teinte. */
export const NUANCES = 5;

/** Ce qu'un mot du titre fait voir : [les mots, sans accents, le décor, son poids]. En français, en anglais et quelques langues voisines. */
export const MOTS_DES_DECORS = Object.freeze([
  ['star stars etoile etoiles galaxy galaxie space espace cosmos cosmic astronaut astronaute orbit gravity interstellar stellar moon lune luna', 'espace', 5],
  ['mars planet planete planets moonbase alien aliens colony invaders extraterrestre', 'planete', 5],
  ['robot robots android androide cyborg machine machines terminator cyber', 'robot', 5],
  ['west western ouest cowboy cowboys texas arizona sheriff rio gringo desperado saloon apache apaches comanche', 'desert', 5],
  ['desert sahara dune dunes sable sables sand caravane arabia arabie', 'dunes', 5],
  ['alger algiers casbah tunis maroc marrakech casablanca tanger medina bagdad', 'casbah', 5],
  ['city ville cities metropolis york chicago manhattan brooklyn boston berlin angeles urban stadt citta ciudad', 'metropole', 4],
  ['rue rues street streets alley detective dick shadow shadows ombre ombres strada calle', 'ruelle', 4],
  ['foret forest woods bois wald bosque foresta wolf wolves loup loups bear ours', 'foret', 5],
  ['house maison haunted hantee manor manoir amityville hill casa haus', 'manoir', 2],
  ['ghost ghosts fantome fantomes vampire vampires dracula witch witches sorciere sorcieres poltergeist', 'manoir', 5],
  ['zombie zombies grave tomb tombe cemetery cimetiere undead evil', 'cimetiere', 4],
  ['castle chateau king kings roi rois queen reine prince princess princesse throne trone royaume kingdom crown couronne schloss', 'chateau', 4],
  ['knight knights chevalier chevaliers medieval', 'chateau', 2],
  ['dragon dragons wizard magicien sorcier sorciers ring rings anneau anneaux magic magique elf hobbit', 'dragon', 5],
  ['war wars guerre guerres battle bataille soldier soldiers soldat soldats army armee armees krieg guerra commando platoon regiment general trenches tranchees front', 'bataille', 4],
  ['sea mer ocean mar mare meer ship bateau navire boat titanic sailor marin marins phare lighthouse vague vagues wave waves tide maree', 'mer', 5],
  ['submarine deep abyss abysses poisson fish shark sharks requin requins whale baleine nemo sirene mermaid eponge spongebob', 'fond-marin', 5],
  ['mountain mountains montagne montagnes everest alpes summit sommet berg peak himalaya', 'montagne', 5],
  ['snow neige neiges winter hiver ice glace frozen christmas noel claus invierno inverno arctic polar polaire', 'neige', 5],
  ['road route highway drive driver taxi car cars voiture autoroute strasse carretera truck wheels', 'route', 5],
  ['train trains gare station railway express rail locomotive metro subway', 'gare', 5],
  ['football soccer goal stade stadium champion champions match team coach olympic olympique baseball basketball rugby race marathon', 'stade', 5],
  ['gladiator gladiateur gladiateurs boxer boxeur boxing fighter fight kung fu ninja samourai samurai karate dojo sabre sword swords fist blade', 'ring', 5],
  ['song songs chanson music musique concert band rock jazz blues opera singer chanteuse piano violin violon star', 'concert', 4],
  ['dance dancing danse danser dancer bal ballet tango waltz valse', 'danse', 5],
  ['love amour amours amore amor liebe lover lovers amant amants aimer coeur heart hearts kiss baiser lettre lettres letter letters rose roses', 'coeur', 4],
  ['wedding mariage mariee bride fiancee garden jardin park parc spring printemps cerisier cerisiers', 'banc', 4],
  ['family famille toy toys jouet jouets friends amis home parents papa maman daddy dad mom sitcom', 'salon', 4],
  ['apartment appartement immeuble neighbors voisins voisin voisine hotel building tower tour', 'immeuble', 5],
  ['paris parisien parisienne montmartre toits toit cat cats chat chats', 'toits', 5],
  ['tokyo japon japan kyoto geisha osaka hiroshima fuji', 'torii', 5],
  ['emperor empereur empress imperatrice dynasty dynastie shaolin china chine seoul palace palais', 'dynastie', 4],
  ['india inde bombay mumbai delhi maharaja raja taj', 'dome', 5],
  ['jungle jurassic dinosaur dinosaure dinosaures kong amazon amazone tarzan temple safari afrique africa congo lion lions tiger tigre gorilla', 'jungle', 5],
  ['island islands ile iles isla insel isola treasure tresor pirate pirates beach plage robinson', 'ile', 5],
  ['circus cirque clown clowns carnival carnaval party fete zirkus magicien birthday anniversaire', 'fete', 5],
  ['murder murders meurtre meurtres crime crimes mystery mystere enigme secret secrets killer tueur assassin enquete inspector inspecteur commissaire case affaire', 'enquete', 4],
  ['justice trial proces judge juge lawyer avocat avocate president law loi senator', 'justice', 5],
  ['spy spies espion espions espionne agent mission bond', 'espion', 5],
  ['farm ferme country campagne village field fields champ champs terre harvest prairie horse cheval chevaux', 'campagne', 4],
  ['window fenetre room chambre woman femme mother mere daughter fille girl', 'chambre', 2],
  ['school ecole college lycee teacher professeur class classe student students university eleve schule', 'ecole', 5],
  ['superman batman spider avengers hero heroes heros super captain justicier', 'hero', 4],
  ['volcano volcan fire feu storm tempete tornado earthquake apocalypse disaster inferno meteor', 'volcan', 5],
  ['port harbor harbour docks quai quais hafen porto puerto', 'port', 5],
  ['dinner diner diners repas kitchen cuisine chef restaurant food table festin cafe coffee wine vin chocolat chocolate', 'table', 5],
  ['bicycle bicyclette velo bike', 'velo', 6],
]);

/** Ce que chaque genre du catalogue fait voir, avec son poids. Une œuvre additionne ses genres. */
export const GENRES_DES_DECORS = Object.freeze({
  action: { metropole: 2, volcan: 2, route: 2, espion: 1, port: 1 },
  'arts martiaux': { ring: 4, dynastie: 3 },
  aventure: { jungle: 2, ile: 2, mer: 2, montagne: 2, dunes: 1, desert: 1 },
  biographie: { portrait: 3, projecteur: 1 },
  'comédie': { fete: 2, salon: 2, immeuble: 2, velo: 2, table: 1, danse: 1 },
  'comédie dramatique': { immeuble: 3, table: 2, velo: 2, chambre: 2 },
  drame: { chambre: 1, immeuble: 1, banc: 1, gare: 1, route: 1, campagne: 1, port: 1, mer: 1, velo: 1, ruelle: 1, table: 1, ecole: 1 },
  'érotique': { chambre: 3, coeur: 3 },
  espionnage: { espion: 5, metropole: 1 },
  famille: { fete: 2, campagne: 2, salon: 2, neige: 1, foret: 1 },
  fantastique: { dragon: 2, foret: 2, chateau: 2, manoir: 1 },
  'film noir': { ruelle: 5 },
  guerre: { bataille: 5 },
  historique: { chateau: 2, portrait: 1, bataille: 1, dynastie: 1 },
  horreur: { manoir: 4, cimetiere: 4, foret: 3 },
  LGBT: { danse: 1, coeur: 2, banc: 2 },
  musical: { concert: 4, danse: 3 },
  'mystère': { enquete: 2, manoir: 2, foret: 2, ruelle: 1 },
  policier: { enquete: 3, ruelle: 3, metropole: 2, justice: 2 },
  romance: { banc: 3, coeur: 3, danse: 2, toits: 1, gare: 1 },
  satire: { justice: 2, fete: 2, salon: 1 },
  'science-fiction': { espace: 3, planete: 3, robot: 3 },
  sport: { stade: 5, ring: 2 },
  'super-héros': { hero: 6 },
  thriller: { enquete: 2, metropole: 2, espion: 1, route: 1, ruelle: 1 },
  western: { desert: 6 },
  animation: { foret: 1, dragon: 1, ile: 1, campagne: 1, robot: 1, jungle: 1 },
  documentaire: { projecteur: 2, montagne: 1, 'fond-marin': 1, port: 1, campagne: 1 },
});

const EUROPE_DU_NORD = { neige: 1, foret: 1, mer: 1 };
const MAGHREB = { casbah: 2, dunes: 1 };
/** Ce qu'un pays ajoute, quand le reste ne tranche pas. */
export const PAYS_DES_DECORS = Object.freeze({
  Japon: { torii: 2, ring: 0.5, gare: 0.5 }, 'Corée du Sud': { dynastie: 1, metropole: 1 }, Chine: { dynastie: 2 }, 'Taïwan': { dynastie: 1 }, 'Hong Kong': { ring: 1, metropole: 1 },
  Inde: { dome: 2 }, Pakistan: { dome: 1 }, Iran: { dome: 1, casbah: 1 }, Turquie: { dome: 1, port: 1 },
  'Algérie': MAGHREB, Maroc: MAGHREB, Tunisie: MAGHREB, 'Égypte': MAGHREB, Mauritanie: { dunes: 2 }, Mali: { dunes: 1 }, 'Sénégal': { jungle: 1, port: 1 }, Nigeria: { metropole: 1, jungle: 1 },
  France: { toits: 1, velo: 1, table: 0.5 }, Italie: { velo: 1, table: 1, campagne: 1 }, Espagne: { casbah: 0.5, campagne: 1 }, 'Pays-Bas': { velo: 1 },
  'Suède': EUROPE_DU_NORD, 'Norvège': EUROPE_DU_NORD, Finlande: EUROPE_DU_NORD, Islande: EUROPE_DU_NORD, Danemark: { mer: 1, port: 1 }, Russie: { neige: 1, gare: 0.5 }, 'Union soviétique': { neige: 1, gare: 1 }, URSS: { neige: 1, gare: 1 },
  Mexique: { desert: 1, casbah: 0.5 }, Australie: { desert: 1, route: 1 }, 'Brésil': { jungle: 1, port: 1 }, Canada: { montagne: 1, foret: 1 }, Suisse: { montagne: 1 }, Irlande: { campagne: 1, mer: 1 }, 'Grèce': { mer: 1, ile: 1 },
});

/** L'heure et le temps qu'appellent un genre et un mot ; sans eux, le décor choisit parmi les siens. */
const AMBIANCES_DES_GENRES = Object.freeze({
  horreur: ['sang', 'foret', 'nuit'], 'film noir': ['gris', 'nuit'], thriller: ['acier', 'nuit'], policier: ['acier', 'nuit'], romance: ['pastel', 'crepuscule'],
  'comédie': ['pastel', 'jour'], famille: ['jour', 'pastel'], western: ['desert', 'crepuscule'], guerre: ['acier', 'sepia', 'sang'], 'science-fiction': ['neon', 'nuit'],
  historique: ['or', 'sepia'], animation: ['jour', 'pastel', 'crepuscule'],
});
const AMBIANCES_DES_MOTS = Object.freeze([
  ['night nights nuit nuits noche notte nacht midnight minuit dark noir black', 'nuit'], ['blood sang bloody sangre red rouge hell enfer', 'sang'],
  ['summer ete sun soleil sunny estate verano sommer', 'jour'], ['sunset crepuscule twilight dusk evening soir', 'crepuscule'], ['gold golden or dore oro', 'or'],
  ['ice snow neige glace froid cold frozen hiver winter', 'glace'], ['neon electric electrique', 'neon'],
]);

const parMot = (table) => {
  const index = new Map();
  for (const [mots, ...reste] of table) {
    for (const mot of mots.split(' ')) {
      index.set(mot, [...(index.get(mot) ?? []), reste]);
    }
  }
  return index;
};
const DECORS_PAR_MOT = parMot(MOTS_DES_DECORS);
const AMBIANCES_PAR_MOT = parMot(AMBIANCES_DES_MOTS);

const motsDuTitre = ({ titre = '', titreOriginal = null, original = null }) => (
  new Set([titre, titreOriginal ?? original ?? ''].flatMap((t) => motsDe(t.replace(/['’-]/g, ' ')))));

/** Ce que pèse un mot du titre à côté d'un genre : un titre nomme son sujet, un genre le devine. */
const POIDS_DU_TITRE = 1.5;

/** Le nom du décor d'une œuvre et de son ambiance, tirés de sa fiche seulement. */
export function choisirLeDecor(oeuvre) {
  const { pays = [], annee = null, type = null } = oeuvre;
  // L'agrégateur range à part la forme (animation, documentaire) ; la démonstration la met parmi les genres.
  const genres = [...(oeuvre.genres ?? []), ...(oeuvre.formes ?? []).filter((f) => !oeuvre.genres?.includes(f))];
  const cle = String(oeuvre.q ?? oeuvre.id ?? oeuvre.titre);
  const mots = [...motsDuTitre(oeuvre)];
  const points = new Map();
  const ajouter = (decor, n) => points.set(decor, (points.get(decor) ?? 0) + n);
  // Un décor ne compte qu'une fois par les mots, si nombreux soient-ils ; un titre et sa traduction disent souvent le même.
  const parLesMots = new Map(mots.flatMap((m) => DECORS_PAR_MOT.get(m) ?? []).sort((a, b) => a[1] - b[1]));
  parLesMots.forEach((n, decor) => ajouter(decor, n * POIDS_DU_TITRE));
  for (const genre of genres) {
    Object.entries(GENRES_DES_DECORS[genre] ?? {}).forEach(([decor, n]) => ajouter(decor, n));
  }
  for (const p of pays) {
    Object.entries(PAYS_DES_DECORS[p] ?? {}).forEach(([decor, n]) => ajouter(decor, n / pays.length));
  }
  // Sans genre ni mot parlant : l'époque et le type, puis ce que tout film peut montrer.
  if (genres.length === 0 && parLesMots.size === 0) {
    const defaut = type === 'serie' ? ['salon', 'immeuble', 'metropole'] : ['projecteur', 'route', 'chambre', 'mer', 'campagne', 'gare', 'metropole', 'banc'];
    defaut.forEach((decor) => ajouter(decor, 1));
    if (Number.isInteger(annee) && annee < 1935) {
      ajouter('projecteur', 1);
    }
  }
  if (points.size === 0) {
    ajouter('projecteur', 1);
  }
  const meilleur = Math.max(...points.values());
  // Un mot du titre désigne une seule image ; les genres, eux, en permettent plusieurs, assez proches pour varier.
  const marge = parLesMots.size > 0 ? 0 : 1;
  const retenus = [...points].filter(([, n]) => n >= meilleur - marge && n > 0).map(([decor]) => decor).sort();
  const nom = retenus[rangDe(`${cle}\u0000decor`, retenus.length)];

  const possibles = DECORS[nom][2];
  const [duMot] = mots.flatMap((m) => AMBIANCES_PAR_MOT.get(m) ?? []);
  const desGenres = possibles.filter((a) => genres.some((g) => AMBIANCES_DES_GENRES[g]?.includes(a)));
  let choix = duMot ?? (desGenres.length > 0 ? desGenres : possibles);
  // Avant la couleur, l'image est en noir et blanc ou en sépia.
  if (Number.isInteger(annee) && annee < 1950) {
    choix = ['gris', 'sepia'];
  }
  return { nom, ambiance: choix[rangDe(`${cle}\u0000ambiance`, choix.length)], cle };
}

/** Le décor d'une œuvre : { classes, dit, motif, miroir, texte }, la forme que scenes.js attend. */
export function decorDe(oeuvre) {
  const { nom, ambiance, cle } = choisirLeDecor(oeuvre);
  const [dit, motif, , dessiner] = DECORS[nom];
  return {
    classes: `ambiance-${ambiance} nuance-${rangDe(`${cle}\u0000nuance`, NUANCES)}`,
    dit, motif,
    miroir: rangDe(`${cle}\u0000miroir`, 2) === 1,
    texte: dessiner(hasard(empreinte(`${cle}\u0000decor`))),
  };
}
