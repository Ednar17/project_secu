// Le faux DOM compte juste et se comporte comme un vrai sur les points dont dépendent nos mesures : insérer un nœud déjà
// placé est un déplacement, déplacer un nœud lui fait perdre le focus (sauf moveBefore), un puits de HTML est refusé.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { creerGabarits } from '../../noyau/dom.js';
import { creerFauxDom, enTexte } from '../../outils/faux-dom.js';
import { NOMS_DU_DOCUMENT, NOMS_DU_FORMULAIRE } from '../../outils/noms-pris.js';

test('créer, insérer, déplacer, retirer : chacun son compteur', () => {
  const { document, compter } = creerFauxDom();
  const ul = document.createElement('ul');
  document.body.append(ul);
  const { compte, valeur: [a, b, c] } = compter(() => {
    const trois = ['a', 'b', 'c'].map((texte) => {
      const li = document.createElement('li');
      li.textContent = texte;
      return li;
    });
    ul.append(...trois);
    return trois;
  });
  // Six insertions : chaque texte dans son li, puis chaque li dans la liste.
  assert.deepEqual([compte.elements, compte.textes, compte.insertions, compte.deplacements], [3, 3, 6, 0]);
  assert.equal(ul.textContent, 'abc');
  const tri = compter(() => ul.insertBefore(c, a)).compte;
  assert.deepEqual([tri.crees, tri.deplacements, tri.insertions, tri.retraits], [0, 1, 0, 0]);
  assert.equal(ul.textContent, 'cab');
  const retrait = compter(() => b.remove()).compte;
  assert.deepEqual([retrait.retraits, retrait.crees], [1, 0]);
  assert.equal(ul.textContent, 'ca');
  assert.equal(b.parentNode, null);
  assert.equal(b.isConnected, false);
});

test('la parenté reste juste : premier, dernier, voisins, fragment vidé par son insertion', () => {
  const { document } = creerFauxDom();
  const div = document.createElement('div');
  const fragment = document.createDocumentFragment();
  fragment.append('un', document.createElement('b'), document.createComment('repère'));
  assert.equal(fragment.childNodes.length, 3);
  div.append(fragment);
  assert.equal(fragment.childNodes.length, 0);
  assert.equal(div.childNodes.length, 3);
  assert.equal(div.firstChild.data, 'un');
  assert.equal(div.firstChild.nextSibling.nodeName, 'B');
  assert.equal(div.lastChild.previousSibling, div.firstChild.nextSibling);
  assert.equal(div.lastChild.nextSibling, null);
  assert.equal(div.textContent, 'un', 'un commentaire ne fait pas partie du texte');
  assert.throws(() => div.childNodes[1].append(div), /ancêtre/);
  assert.throws(() => div.insertBefore(document.createElement('i'), document.createElement('u')), /enfant/);
});

test('replaceChildren et textContent retirent ce qui était là ; un texte vide ne crée pas de nœud', () => {
  const { document, compter } = creerFauxDom();
  const p = document.createElement('p');
  p.append('a', document.createElement('b'));
  const { compte } = compter(() => {
    p.textContent = '';
  });
  assert.deepEqual([compte.textes, compte.retraits, p.childNodes.length], [0, 2, 0]);
  p.replaceChildren('x', 'y');
  assert.equal(p.childNodes.length, 2);
  p.firstChild.data = 'z';
  assert.equal(p.textContent, 'zy');
});

test('le focus : perdu quand son nœud est déplacé ou retiré, gardé par moveBefore', () => {
  const { document } = creerFauxDom();
  const div = document.createElement('div');
  const [a, b] = ['a', 'button'].map((nom) => document.createElement(nom));
  div.append(a, b);
  document.body.append(div);
  b.focus();
  assert.equal(document.activeElement, b);
  div.moveBefore(b, a);
  assert.equal(document.activeElement, b);
  assert.equal(div.firstChild, b);
  div.insertBefore(b, null);
  assert.equal(document.activeElement, document.body, 'insertBefore retire puis remet : le focus est perdu');
  b.focus();
  div.remove();
  assert.equal(document.activeElement, document.body);
  // Hors de la page, un nœud ne prend pas le focus, et moveBefore refuse d'y faire entrer un nœud.
  b.focus();
  assert.equal(document.activeElement, document.body);
  assert.throws(() => document.body.moveBefore(b, null), /moveBefore/);
});

test('sans moveBefore, comme Safari aujourd’hui', () => {
  const { document } = creerFauxDom({ moveBefore: false });
  assert.equal(document.createElement('div').moveBefore, undefined);
});

test('attributs, classes et données restent d’accord entre eux', () => {
  const { document, compter } = creerFauxDom();
  const n = document.createElement('p');
  const { compte } = compter(() => {
    n.className = 'a b';
    n.setAttribute('id', 'x');
    n.classList.add('c');
    n.classList.toggle('a');
    n.classList.toggle('d', false);
  });
  assert.equal(n.getAttribute('class'), 'b c');
  assert.ok(n.classList.contains('c') && !n.classList.contains('a'));
  assert.equal(n.id, 'x');
  assert.equal(compte.attributs, 4, 'une classe qui ne change rien n’est pas une écriture');
  n.dataset.lienActif = 'oui';
  assert.equal(n.getAttribute('data-lien-actif'), 'oui');
  delete n.dataset.lienActif;
  assert.equal(n.hasAttribute('data-lien-actif'), false);
  n.hidden = true;
  assert.equal(n.getAttribute('hidden'), '');
  n.hidden = false;
  assert.equal(n.hasAttribute('hidden'), false);
});

test('les sélecteurs simples dont les pages se servent', () => {
  const { document } = creerFauxDom();
  const nav = document.createElement('nav');
  nav.className = 'navigation';
  const a = document.createElement('a');
  a.setAttribute('data-lien', 'accueil');
  a.id = 'premier';
  nav.append(document.createElement('ul'));
  nav.firstChild.append(a);
  document.body.append(nav);
  assert.equal(document.querySelector('.navigation a[data-lien]'), a);
  assert.equal(document.querySelector('nav a[data-lien="accueil"]'), a);
  assert.equal(document.querySelector('nav a[data-lien="autre"]'), null);
  assert.equal(document.getElementById('premier'), a);
  assert.deepEqual(document.querySelectorAll('a, ul').map((n) => n.nodeName), ['UL', 'A']);
  assert.equal(a.closest('.navigation'), nav);
  a.setAttribute('aria-label', 'Un, deux');
  assert.equal(document.querySelector('b, a[aria-label="Un, deux"]'), a);
  assert.throws(() => document.querySelector('a > b'), /Sélecteur/);
});

test('les écouteurs : du nœud vers ses ancêtres, avec retrait et arrêt de la remontée', async () => {
  const { document, declencher, compter } = creerFauxDom();
  const div = document.createElement('div');
  const bouton = document.createElement('button');
  div.append(bouton);
  const vus = [];
  const surDiv = (e) => vus.push(['div', e.target === bouton, e.currentTarget === div]);
  const { compte } = compter(() => {
    bouton.addEventListener('click', (e) => {
      vus.push(['bouton', e.type]);
      e.preventDefault();
    });
    div.addEventListener('click', surDiv);
  });
  assert.equal(compte.ecouteurs, 2);
  const evenement = await declencher(bouton, 'click');
  assert.equal(evenement.defaultPrevented, true);
  assert.deepEqual(vus, [['bouton', 'click'], ['div', true, true]]);
  div.removeEventListener('click', surDiv);
  await declencher(bouton, 'click');
  assert.equal(vus.length, 3);
});

test('un clone compte comme un nœud créé, sans ses écouteurs', () => {
  const { document, compter, declencher } = creerFauxDom();
  const modele = document.createElement('li');
  modele.className = 'carte';
  modele.append('texte', document.createElement('b'));
  let clics = 0;
  modele.addEventListener('click', () => {
    clics += 1;
  });
  const { compte, valeur: clone } = compter(() => modele.cloneNode(true));
  assert.deepEqual([compte.elements, compte.textes, compte.clones, compte.attributs], [2, 1, 3, 0]);
  assert.equal(clone.getAttribute('class'), 'carte');
  assert.equal(clone.textContent, 'texte');
  declencher(clone, 'click');
  assert.equal(clics, 0);
});

test('les champs : la valeur suit l’attribut tant qu’on ne l’a pas changée', () => {
  const { document } = creerFauxDom();
  const champ = document.createElement('input');
  champ.setAttribute('value', 'a');
  assert.equal(champ.value, 'a');
  champ.value = 'b';
  assert.equal(champ.value, 'b');
  assert.equal(champ.getAttribute('value'), 'a');
  const menu = document.createElement('select');
  for (const v of ['x', 'y']) {
    const option = document.createElement('option');
    option.setAttribute('value', v);
    menu.append(option);
  }
  assert.equal(menu.value, 'x', 'sans choix, la première option');
  menu.value = 'y';
  assert.equal(menu.value, 'y');
});

test('seuls les champs ont une valeur, seules les cases ont une coche : comme dans une vraie page', () => {
  const { document } = creerFauxDom();
  const a = (nom) => {
    const n = document.createElement(nom);
    return ['value' in n, 'checked' in n];
  };
  assert.deepEqual(['input', 'select', 'textarea', 'option', 'button', 'p', 'form'].map(a),
    [[true, true], [true, false], [true, false], [true, false], [true, false], [false, false], [false, false]]);
  const copie = document.createElement('input').cloneNode();
  assert.ok('checked' in copie, 'une copie est de la même sorte');
});

test('chaque nœud dit de quelle sorte il est, par le même numéro que dans une vraie page', () => {
  const { document } = creerFauxDom();
  assert.deepEqual([document.createElement('p'), document.createTextNode('a'), document.createComment('b'), document,
    document.createDocumentFragment()].map((n) => n.nodeType), [1, 3, 8, 9, 11]);
});

test('un dessin garde son espace de noms, et la casse de ses noms', () => {
  const { document } = creerFauxDom();
  const dessin = document.createElementNS('http://www.w3.org/2000/svg', 'linearGradient');
  assert.deepEqual([dessin.localName, dessin.namespaceURI], ['linearGradient', 'http://www.w3.org/2000/svg']);
  assert.equal(dessin.cloneNode().namespaceURI, dessin.namespaceURI);
  assert.equal(document.createElement('DIV').namespaceURI, 'http://www.w3.org/1999/xhtml');
});

test('un écouteur attaché avec un signal d’arrêt part avec lui, sur un nœud comme sur la fenêtre', () => {
  const { document, window, compter, Evenement } = creerFauxDom();
  const vus = [];
  const fin = new AbortController();
  for (const [nom, cible] of [['page', document.body], ['fenêtre', window]]) {
    cible.addEventListener('ici', () => vus.push(nom), { signal: fin.signal });
  }
  document.body.dispatchEvent(new Evenement('ici'));
  window.dispatchEvent(new Evenement('ici'));
  assert.deepEqual(vus, ['page', 'fenêtre', 'fenêtre'], 'un événement de la page remonte jusqu’à la fenêtre');
  assert.equal(compter(() => fin.abort()).compte.ecouteursRetires, 2);
  document.body.dispatchEvent(new Evenement('ici'));
  document.body.addEventListener('ici', () => vus.push('trop tard'), { signal: fin.signal });
  document.body.dispatchEvent(new Evenement('ici'));
  assert.equal(vus.length, 3);
});

test('les événements qu’un site fabrique lui-même : Event ne remonte que si on le demande, CustomEvent porte un détail', () => {
  const { document, installer } = creerFauxDom();
  const retirer = installer();
  try {
    const vus = [];
    const bouton = document.body.appendChild(document.createElement('button'));
    document.addEventListener('ici', (e) => vus.push([e.target === bouton, e.detail]));
    bouton.dispatchEvent(new Event('ici'));
    bouton.dispatchEvent(new CustomEvent('ici', { bubbles: true, detail: { angle: 3 } }));
    assert.deepEqual([vus, new CustomEvent('ici').detail], [[[true, { angle: 3 }]], null]);
    const source = new EventTarget();
    source.addEventListener('change', (e) => vus.push(e.currentTarget === source));
    source.dispatchEvent(new Event('change'));
    assert.equal(vus[1], true);
  } finally {
    retirer();
  }
});

test('les styles posés un par un, permis par la politique, se demandent exprès et se voient dans la comparaison', () => {
  const { document } = creerFauxDom({ styles: true });
  const bulle = document.createElement('div');
  bulle.style.left = '12px';
  bulle.style.setProperty('--angle', '30deg');
  assert.deepEqual([bulle.style.left, bulle.style.getPropertyValue('--angle')], ['12px', '30deg']);
  assert.match(enTexte(bulle), /\(style --angle: 30deg ; left: 12px\)/);
  assert.throws(() => bulle.setAttribute('style', 'left: 0'), /Puits/, 'l’attribut, lui, est toujours refusé');
});

test('les puits de HTML et le style posé par script sont refusés', () => {
  const { document } = creerFauxDom();
  const n = document.createElement('div');
  assert.throws(() => {
    n.innerHTML = '<b>x</b>';
  }, /Puits/);
  assert.throws(() => n.insertAdjacentHTML('beforeend', 'x'), /Puits/);
  assert.throws(() => n.style.color, /Puits/);
  assert.throws(() => n.setAttribute('onclick', 'x'), /Puits/);
});

test('une propriété se voit dans son attribut, et une propriété inconnue ne passe pas en silence', () => {
  const { document } = creerFauxDom();
  const menu = document.createElement('select');
  menu.name = 'pays';
  menu.title = 'Un pays';
  assert.deepEqual([menu.getAttribute('name'), menu.name, menu.getAttribute('title')], ['pays', 'pays', 'Un pays']);
  assert.match(enTexte(menu), /name="pays"/);
  menu.multiple = true;
  assert.throws(() => enTexte(menu), /multiple/);
});

test('les noms pris : ceux d’un navigateur sont vus sur les prototypes, sans rien ajouter aux faux éléments', () => {
  const dom = creerFauxDom();
  const retirer = dom.installer();
  try {
    assert.ok(NOMS_DU_DOCUMENT.size > 250 && NOMS_DU_FORMULAIRE.size > 330);
    for (const [prototype, noms] of [[Document.prototype, NOMS_DU_DOCUMENT], [HTMLFormElement.prototype, NOMS_DU_FORMULAIRE]]) {
      assert.deepEqual([...noms].filter((nom) => !(nom in prototype)), []);
      assert.ok('toString' in prototype && !('affiche-click' in prototype) && !('titre' in prototype));
    }
    const formulaire = document.createElement('form');
    assert.ok(formulaire instanceof HTMLFormElement && document instanceof Document);
    assert.ok(!(document.createElement('p') instanceof HTMLFormElement) && !(formulaire instanceof Document));
    assert.equal(formulaire.click, undefined, 'une fonction que le faux DOM ne connaît pas n’existe toujours pas');
    const { el } = creerGabarits(undefined, undefined, () => {});
    for (const nom of new Set([...NOMS_DU_DOCUMENT, ...NOMS_DU_FORMULAIRE])) {
      assert.deepEqual([el('img', { id: nom }).hasAttribute('id'), el('input', { name: nom }).hasAttribute('name')], [false, false], nom);
      assert.equal(el('img', { id: `affiche-${nom}` }).id, `affiche-${nom}`);
    }
  } finally {
    retirer();
  }
});
