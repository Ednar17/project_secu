// Les essais de svg(), joués sous Node et dans un vrai navigateur : dessiner, faire bouger, et ne rien laisser entrer.

import { el, liste, portee, signal } from '../../noyau/noyau.js';
import { arreter } from '../../noyau/noyau.js';
import { creerDessin, svg } from '../../noyau/svg.js';
import { avertissements, egal, leve } from './verifier.js';

const ESPACE = 'http://www.w3.org/2000/svg';

export function essaisDuSvg({ test, nouvelAtelier, compter }) {
  test('svg : un site peut choisir que tout s’arrête ; la table, elle, ne se choisit pas', () => {
    const strict = creerDessin(arreter);
    leve(() => strict('circle', { r: Number.NaN }), /refusée pour l’attribut r/);
    leve(() => strict('path', { href: '#a' }), /non permis/);
    egal(strict('path', { d: 'M0 0L1 1', pathLength: 1 }).getAttribute('pathLength'), '1');
    leve(() => strict('path', { pathLength: 'url(x)' }), /refusée/);
  });

  test('svg : un cadran se dessine, dans le bon espace de noms, avec ses attributs tels quels', () => {
    const dessin = svg('svg', { viewBox: '0 0 260 252', classe: 'instrument', role: 'img', 'aria-label': 'Cadran' }, [
      svg('circle', { cx: 130, cy: 126, r: 122.5, classe: 'lunette' }),
      svg('path', { d: 'M125.5 126L129 62.25L131 62A104 104 0 0 1 134.5 126Z' }),
      svg('g', { transform: 'translate(10.5 -4) rotate(72)' }, svg('text', { x: '12.0', y: 4, 'text-anchor': 'middle' }, '42,98')),
      svg('polyline', { points: '0,0 10.5,-3 1e-7,4', 'stroke-width': 1.5, 'stroke-dasharray': '4 5', opacity: 0.45 }),
      svg('svg', { viewBox: '0 0 100 10', preserveAspectRatio: 'none' }),
    ]);
    const atelier = nouvelAtelier();
    atelier.append(el('figure', {}, dessin));
    egal([dessin.namespaceURI, dessin.localName, dessin.getAttribute('viewBox')], [ESPACE, 'svg', '0 0 260 252']);
    egal([...dessin.childNodes].map((n) => [n.localName, n.namespaceURI === ESPACE]),
      [['circle', true], ['path', true], ['g', true], ['polyline', true], ['svg', true]]);
    egal(['xMidYMid', 'xMinYMax slice', 'xMaxYMin meet'].map((v) => svg('svg', { preserveAspectRatio: v }).getAttribute('preserveAspectRatio')).length, 3);
    egal([dessin.firstChild.getAttribute('r'), dessin.textContent], ['122.5', '42,98']);
  });

  test('svg : lié à un signal, il bouge sans rien créer ; une liste y range des formes', () => {
    const angle = signal(0);
    const points = signal([1, 2]);
    const atelier = nouvelAtelier();
    const { valeur, liberer } = portee(() => svg('svg', { 'aria-label': () => `${angle.lire()} degrés` }, [
      svg('g', { transform: () => `rotate(${angle.lire()} 130 126)` }),
      svg('text', { texte: () => `${angle.lire()}°` }),
      svg('g', {}, liste(points, { rendre: (r) => svg('circle', { r }) })),
    ]));
    atelier.append(valeur);
    egal(compter(() => angle.ecrire(-12.5)), { crees: 0, deplaces: 0, retires: 0 });
    egal([valeur.getAttribute('aria-label'), valeur.firstChild.getAttribute('transform'), valeur.textContent],
      ['-12.5 degrés', 'rotate(-12.5 130 126)', '-12.5°']);
    points.ecrire([2, 3]);
    egal([...valeur.childNodes[2].childNodes].filter((n) => n.localName).map((n) => n.getAttribute('r')), ['2', '3']);
    liberer();
  });

  test('svg : ni script, ni HTML caché, ni lien, ni animation, ni référence vers ailleurs', () => {
    for (const nom of ['script', 'foreignObject', 'use', 'image', 'a', 'animate', 'set', 'style', 'filter', 'div', 'SVG', 'constructor']) {
      leve(() => svg(nom), /Élément non permis/, nom);
    }
    for (const nom of ['href', 'xlink:href', 'style', 'onload', 'onLoad', 'onclick', 'fill', 'filter', 'mask', 'clip-path',
      'marker-end', 'attributeName', 'viewbox', '__proto__']) {
      leve(() => svg('g', JSON.parse(`{ ${JSON.stringify(nom)}: "url(https://ailleurs.test/#x)" }`)), /non permis/, nom);
    }
  });

  test('svg : un calcul qui a dérapé se dit, il ne se dessine pas', () => {
    const cas = [['r', NaN], ['cx', Infinity], ['cy', undefined + 1], ['x', '1;2'], ['width', '10%'], ['opacity', 'url(#x)'],
      ['d', 'M1 1Lx'], ['d', 'url(#x)'], ['points', '1,2 a'], ['transform', 'rotate(NaN)'], ['transform', 'matrix(1) url(x)'],
      ['viewBox', '0 0 a b'], ['text-anchor', 'centre'], ['preserveAspectRatio', 'xmidymid'], ['preserveAspectRatio', 'none meet']];
    const dits = avertissements(() => {
      for (const [nom, valeur] of cas) {
        const forme = svg('path', { [nom]: valeur, classe: 'trait' });
        egal([forme.hasAttribute(nom), forme.getAttribute('class')], [false, 'trait'], `${nom} ${valeur}`);
      }
    });
    egal(dits.length, new Set(cas.map(([nom]) => nom)).size, 'une fois par attribut');
  });
}
