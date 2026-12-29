// La solidité : une donnée reste une donnée, et ne devient ni élément, ni écouteur. Joués sous Node (essais/solidite/) et dans un vrai
// navigateur (essais.js, à côté) ; le banc est celui de essais/commun/dom.js.
//
// Le dernier essai dit l'inverse : ce que le noyau laisse passer, et qui reste à la charge du site.

import { el, portee, scene } from '../../noyau/noyau.js';
import { ELEMENTS } from '../../noyau/regles.js';
import { egal, leve } from '../commun/verifier.js';

const TEXTE = '<b>gras</b> & "guillemets"';

export function essaisDeSolidite({ test, nouvelAtelier }) {
  test('solidité : chaque élément permis garde un texte en texte', () => {
    for (const nom of ELEMENTS) {
      const noeud = el(nom, { title: 'x' }, TEXTE);
      egal([noeud.childNodes.length, noeud.firstChild.nodeName, noeud.firstChild.data], [1, '#text', TEXTE], nom);
    }
  });

  test('solidité : une donnée JSON à la place des propriétés ou d’un enfant ne fabrique ni élément, ni écouteur, ni prototype', () => {
    for (const json of ['{"onclick":"window.pris=1"}', '{"style":"x"}', '{"innerHTML":"<b>x</b>"}', '{"outerHTML":"x"}', '{"textContent":"x"}',
      '{"__proto__":{"onclick":"x"}}', '{"constructor":"x"}', '{"srcdoc":"x"}', '{"ecouter":{"click":"window.pris=1"}}', '{"ecouter":"click"}', '["b"]', '"texte"', '3', 'null']) {
      leve(() => el('p', JSON.parse(json)), /non permis|doit être une fonction|attend un objet|deuxième argument/, json);
    }
    // Un objet qui se fait passer pour un nœud, un signal ou un élément reste un objet : il s'écrit, ou lève une erreur.
    for (const json of ['{"nodeType":1,"nodeName":"SCRIPT","localName":"script"}', '{"lire":"window.pris=1"}', '{"type":"script","props":{"src":"x"}}', '{"length":1,"0":"<b>"}']) {
      const noeud = el('p', {}, JSON.parse(json));
      egal([noeud.childNodes.length, noeud.textContent], [1, '[object Object]'], json);
    }
    egal([el('p', {}, JSON.parse('["<b>", ["<i>", [null, 1]]]')).textContent, ({}).onclick], ['<b><i>1', undefined]);
  });

  test('solidité : scene() montre un message d’erreur en texte', () => {
    const conteneur = nouvelAtelier();
    const { valeur: montrer, liberer } = portee(() => scene(conteneur));
    montrer(() => {
      throw new Error(TEXTE);
    }, () => [], (erreur) => ['Erreur : ', erreur.message]);
    egal([conteneur.textContent, conteneur.children.length], [`Erreur : ${TEXTE}`, 0]);
    liberer();
  });

  test('ce qui reste à la charge du site : le noyau le laisse passer, et cet essai le dit', () => {
    // Une adresse https, quelle qu'elle soit : hameçonnage, pistage par une image. Un site qui affiche des adresses reçues resserre sa table.
    egal(el('a', { href: 'https://hameçon.test/' }).hasAttribute('href'), true);
    // (Sur un <source> seul, que le navigateur ne va pas chercher : l'essai ne sort pas de la machine.)
    egal(el('source', { src: 'https://pisteur.test/x.gif' }).hasAttribute('src'), true);
    // Une adresse du site qui agit quand on la suit (« /deconnexion ») : au serveur de n'agir que sur un POST.
    egal(el('a', { href: '/deconnexion' }).getAttribute('href'), '/deconnexion');
    // Des signes invisibles, ou qui retournent le sens de lecture : un nom peut en imiter un autre. À nettoyer en entrant.
    const retourne = 'facture\u202Efdp.exe';
    egal([el('p', { texte: retourne }).textContent, el('p', { title: retourne }).getAttribute('title')], [retourne, retourne]);
    // Une classe venue d'une donnée peut prendre celle d'un autre composant, et imiter ou cacher un morceau de page.
    egal(el('p', { classe: 'bouton-du-site cache' }).className, 'bouton-du-site cache');
    // Un texte sans fin, une liste d'un million de lignes : aucune limite ici. À borner en entrant.
    egal(el('p', { texte: 'a'.repeat(100000) }).textContent.length, 100000);
    // Un objet JSON là où l'on attend un texte peut faire tomber la vue (pas s'exécuter) : vérifier la forme d'une donnée avant de la montrer.
    leve(() => el('p', { texte: JSON.parse('{"toString":1,"valueOf":1}') }), /primitive/);
    // Un nœud donné tel quel est posé tel quel : un site qui en fabrique avec innerHTML sort de la protection (« trusted-types 'none' » l'en empêche).
    const fait = document.createElement('p');
    egal(el('div', {}, fait).firstChild === fait, true);
  });
}
