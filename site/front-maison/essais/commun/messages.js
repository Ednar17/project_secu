// Les fautes qu'on fait vraiment en écrivant un site avec le noyau. Chacune doit donner une erreur qui dit le problème,
// puis le remède ; jamais une page muette, ni un message qui parle de l'intérieur du noyau.

import {
  derive, ecouter, effet, el, lier, liste, lot, portee, sansSuivre, scene, si, signal,
} from '../../noyau/noyau.js';
import { egal, leve } from './verifier.js';

export function essaisDesMessages({ test, nouvelAtelier, evenement }) {
  const nom = signal('Ada');
  const attendre = async () => {};
  const sousPortee = (action) => () => portee(action);

  const FAUTES = [
    // Une promesse là où tout doit se passer d'un coup.
    ['un effet asynchrone', sousPortee(() => effet(attendre)), /promesse.*Chargez d’abord/],
    ['une portée asynchrone', sousPortee(attendre), /promesse.*Chargez d’abord/],
    ['un dérivé asynchrone', () => derive(attendre).lire(), /promesse/],
    ['un lot asynchrone', () => lot(attendre), /promesse/],
    // Un signal donné à la place de sa valeur.
    ['un signal dans un texte lié', sousPortee(() => el('p', { texte: () => nom })), /\.lire\(\)/],
    ['un signal dans un attribut lié', sousPortee(() => el('p', { title: () => nom })), /\.lire\(\)/],
    ['un signal dans une condition', sousPortee(() => si(() => nom, () => el('p'))), /\.lire\(\)/],
    ['un signal dans une source de liste', sousPortee(() => liste(() => nom, { rendre: () => el('li') })), /\.lire\(\)/],
    ['un signal au milieu d’un texte', () => `Bonjour ${nom}`, /\.lire\(\)/],
    ['un signal dans un calcul', () => signal(3) + 1, /\.lire\(\)/],
    ['un dérivé dans une comparaison', () => derive(() => 3) > 2, /\.lire\(\)/],
    // Les propriétés oubliées.
    ['un texte à la place des propriétés', () => el('p', 'Bonjour'), /propriétés.*troisième/],
    ['un nœud à la place des propriétés', () => el('p', el('b')), /propriétés.*troisième/],
    ['un tableau à la place des propriétés', () => el('p', ['Bonjour']), /propriétés.*troisième/],
    ['un signal à la place des propriétés', () => el('p', nom), /propriétés.*troisième/],
    ['rien, exprès, à la place des propriétés', () => el('p', null), /propriétés.*troisième/],
    // Un nom d'attribut qui a une autre place.
    ['un gestionnaire onclick', () => el('button', { onclick: () => {} }), /onclick.*ecouter/],
    ['un style', () => el('p', { style: 'color: red' }), /style.*classe/],
    ['un écouteur qui n’est pas une fonction', () => el('p', { ecouter: { click: 'x' } }), /click.*fonction/],
    ['un écouteur sans dire de quoi', () => el('button', { ecouter: () => {} }), /\{ click: fonction \}/],
    ['un écouteur « onclick »', () => el('button', { ecouter: { onclick: () => {} } }), /click.*sans « on »/],
    ['un écouteur posé sur rien', sousPortee(() => ecouter(null, { click: () => {} })), /ecouter\(\) attend/],
    // Une valeur ou une case là où il n'y en a pas.
    ['une valeur sur un paragraphe', () => el('p', { valeur: 'x' }), /p n’a pas de valeur/],
    ['une case sur un menu', () => el('select', { coche: true }), /select n’a pas de case/],
    // Les listes et les choix.
    ['une liste sans rendre', sousPortee(() => liste([1])), /besoin de « rendre »/],
    ['une liste dont rendre n’est pas une fonction', sousPortee(() => liste([1], { rendre: el('li') })), /besoin de « rendre »/],
    ['une liste de rien', sousPortee(() => liste(() => null, { rendre: () => el('li') })), /tableau/],
    ['une liste d’un objet', sousPortee(() => liste({ a: 1 }, { rendre: () => el('li') })), /tableau/],
    ['une ligne qui n’est pas un élément', sousPortee(() => liste([1], { rendre: () => 'un' })), /un élément, et un seul/],
    ['si avec un nœud', sousPortee(() => si(true, el('p'))), /si\(\).*fonctions/],
    ['si avec un nœud dans l’autre cas', sousPortee(() => si(true, () => el('p'), el('b'))), /si\(\).*fonctions/],
    ['si dont une partie n’est pas un élément', sousPortee(() => si(true, () => 'oui')), /un élément, et un seul/],
    // Un élément de la page qui n'y est pas.
    ['un identifiant qui n’existe pas', () => lier(document.getElementById('nulle-part'), {}), /n’existe pas dans la page/],
    ['un sélecteur à la place d’un élément', () => lier('#titre', {}), /attend un élément/],
    ['la fenêtre à la place d’un élément', () => lier(window, {}), /attend un élément/],
    ['une scène sans conteneur', sousPortee(() => scene(document.getElementById('nulle-part'))), /n’existe pas dans la page/],
  ];

  for (const [quoi, faute, message] of FAUTES) {
    test(`message : ${quoi}`, () => {
      leve(faute, message, quoi);
    });
  }

  test('message : une liste dont on a vidé le parent à la main', () => {
    const atelier = nouvelAtelier();
    const noms = signal(['a']);
    const { valeur, liberer } = portee(() => el('ul', {}, liste(noms, { rendre: (n) => el('li', { texte: n }) })));
    atelier.append(valeur);
    valeur.textContent = '';
    leve(() => noms.ecrire(['a', 'b']), /vidé.*libérer/);
    liberer();
  });

  test('un écouteur, lui, a le droit d’être asynchrone, et une action peut rendre ce qu’elle veut d’autre', async () => {
    const atelier = nouvelAtelier();
    let fini = false;
    const { valeur, liberer } = portee(() => el('button', { type: 'button', ecouter: { click: async () => {
      await null;
      fini = true;
    } } }));
    atelier.append(valeur);
    valeur.dispatchEvent(evenement('click'));
    await null;
    await null;
    egal(fini, true);
    egal([lot(() => 3), sansSuivre(() => 'x'), portee(() => null).valeur], [3, 'x', null]);
    liberer();
  });
}
