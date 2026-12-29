// Les essais du DOM, joués deux fois : sous Node avec le faux DOM qui compte (essais/noyau/dom.test.js), et dans un vrai
// navigateur sous la CSP stricte (essais/navigateur/index.html). Chacun donne son banc :
//
//   test(nom, action)       inscrit un essai ;
//   nouvelAtelier()         un conteneur vide, dans la page ;
//   compter(action)         joue l'action et rend { crees, deplaces, retires }, en nœuds de l'atelier ;
//   evenement(type)         un événement qui remonte ;
//   sansMoveBefore(action)  joue l'action comme dans un navigateur qui n'a pas moveBefore.

import {
  REGLES, creerGabarits, derive, effet, el, liste, lot, nettoyage, nombreDeLecteurs, portee, si, signal,
} from '../../noyau/noyau.js';
import { ADRESSES_HONNETES, ADRESSES_REFUSEES } from './adresses.js';
import { creerHasard } from './hasard.js';
import { avertissements, egal, leve, toutArreter, vrai } from './verifier.js';

/** el(), pour un site qui veut l'erreur : on y voit que c'est bien le contrôle qui a refusé, et pourquoi. */
const { el: exigeant } = creerGabarits(REGLES, undefined, toutArreter);

const RIEN = Object.freeze({ crees: 0, deplaces: 0, retires: 0 });

/** Pour trouver le plus petit nombre de déplacements sans croire le noyau : l'algorithme lent et évident. */
function plusLongueSuiteCroissante(nombres) {
  const longueurs = [];
  nombres.forEach((n, i) => {
    longueurs[i] = 1 + Math.max(0, ...longueurs.filter((_, j) => nombres[j] < n));
  });
  return Math.max(0, ...longueurs);
}

export function essaisDuDom({ test, nouvelAtelier, compter, evenement, sansMoveBefore }) {
  /** Dessine dans un atelier neuf, sous une portée à lui. */
  function monter(dessiner) {
    const atelier = nouvelAtelier();
    const { valeur, liberer } = portee(dessiner);
    atelier.append(valeur);
    return { atelier, valeur, liberer };
  }

  const textes = (parent) => [...parent.childNodes].filter((n) => n.localName !== undefined).map((n) => n.textContent);

  // -------------------------------------------------------------------------------------------------------------
  // el() : ce qui est fixe

  test('el : texte, classe, attributs, enfants imbriqués ; ce qui est absent n’est pas posé', () => {
    const noeud = el('p', {
      classe: 'aide', id: 'a-1', title: 'Un titre', hidden: true, lang: null, role: undefined, inert: false, texte: 'Bonjour ',
    }, ['à ', 2, [' ', el('b', { texte: 'mondes' }), [null, false, true, undefined]], '']);
    egal(noeud.localName, 'p');
    egal(noeud.textContent, 'Bonjour à 2 mondes');
    egal(noeud.childNodes.length, 5, 'nœuds enfants');
    egal(noeud.getAttributeNames().sort(), ['class', 'hidden', 'id', 'title']);
    egal([noeud.className, noeud.getAttribute('hidden'), noeud.getAttribute('title')], ['aide', '', 'Un titre']);
    egal(el('p', {}, 'seul').textContent, 'seul');
    egal(el('br').childNodes.length, 0);
  });

  test('des chevrons et des guillemets restent du texte, partout où un texte se pose', () => {
    const t = '<b>gras</b> & "guillemets"';
    const { atelier, liberer } = monter(() => el('div', {}, [
      el('p', { texte: t }), el('p', {}, [t]), el('p', { texte: () => t }), el('p', {}, [() => t]),
    ]));
    for (const p of atelier.firstChild.childNodes) {
      egal([p.childNodes.length, p.firstChild.nodeName, p.textContent], [1, '#text', t]);
    }
    egal(el('p', { title: t }).getAttribute('title'), t);
    egal(el('input', { type: 'text', valeur: t }).value, t);
    liberer();
  });

  test('les éléments hors de la liste sont refusés', () => {
    for (const nom of ['script', 'iframe', 'style', 'object', 'embed', 'base', 'link', 'meta', 'template', 'svg', 'SCRIPT', 'Div',
      'a b', '', 'constructor', undefined]) {
      leve(() => el(nom), /Élément non permis/, String(nom));
    }
  });

  test('un gestionnaire, un style ou un nom déguisé sont refusés, même inscrits par un site', () => {
    for (const nom of ['onclick', 'onClick', 'ONLOAD', 'style', 'srcdoc', 'formaction', 'xlink:href', '__proto__']) {
      const proprietes = JSON.parse(`{ ${JSON.stringify(nom)}: "window.pris = 1" }`);
      leve(() => el('div', proprietes), /non permis/, nom);
      leve(() => creerGabarits(JSON.parse(`{ ${JSON.stringify(nom)}: ["window.pris = 1"] }`)).el('div', proprietes), /non permis/, nom);
    }
  });

  test('un nom refusé l’est avant qu’on lise sa valeur : un gestionnaire mal placé n’est jamais appelé', () => {
    // Une fonction est un trou lié : sans ce contrôle, « onclick: () => supprimer() » supprimerait pendant le dessin.
    let appels = 0;
    for (const nom of ['onclick', 'onsubmit', 'style', 'srcdoc']) {
      leve(() => portee(() => el('button', { [nom]: () => {
        appels += 1;
      } })), /non permis/, nom);
      leve(() => el('p', { [nom]: undefined }), /non permis/, nom);
    }
    egal(appels, 0);
  });

  test('les adresses : les honnêtes passent, les autres non, fixes ou liées', () => {
    const { el: laxiste } = creerGabarits({ href: /./s, src: /./s }, undefined, toutArreter);
    for (const a of ADRESSES_HONNETES) {
      egal(el('a', { href: a }).getAttribute('href'), a);
    }
    for (const a of ADRESSES_REFUSEES) {
      leve(() => exigeant('a', { href: a }), /refusée/, a);
      egal(el('a', { href: a }).hasAttribute('href'), false, a);
      leve(() => laxiste('a', { href: a }), /refusée/, a);
      leve(() => laxiste('img', { src: a }), /refusée/, a);
    }
    const adresse = signal('#/bonne');
    const { atelier, liberer } = monter(() => el('a', { href: adresse }));
    for (const a of ADRESSES_REFUSEES) {
      adresse.ecrire(a);
      egal(atelier.firstChild.getAttribute('href'), null, 'mieux vaut un lien mort qu’un lien qui mène encore à l’ancienne adresse');
      adresse.ecrire('#/bonne');
      egal(atelier.firstChild.getAttribute('href'), '#/bonne');
    }
    liberer();
  });

  test('une valeur refusée n’est pas recopiée dans le message', () => {
    const erreur = leve(() => exigeant('a', { href: 'javascript:secret' }), /href/);
    vrai(!erreur.message.includes('secret'));
  });

  test('un champ ne prend pas un nom qui cacherait une propriété du formulaire ou de la page', () => {
    // « <input name="submit"> » cache form.submit, « <img name="cookie"> » cache document.cookie, dans tous les navigateurs.
    for (const [nom, attributs] of [['input', { name: 'submit' }], ['input', { name: 'setAttribute' }], ['button', { id: 'reset' }],
      ['select', { name: 'elements' }], ['textarea', { id: 'title' }], ['fieldset', { name: 'append' }], ['output', { name: 'remove' }],
      ['img', { name: 'cookie', alt: '' }], ['form', { name: 'createElement' }], ['input', { name: 'constructor' }]]) {
      const erreur = leve(() => exigeant(nom, attributs), /déjà/, JSON.stringify([nom, attributs]));
      const [refuse] = Object.keys(attributs);
      egal(el(nom, attributs).hasAttribute(refuse), false, 'sans recours, le nom n’est pas posé');
      vrai(!Object.values(attributs).some((v) => v !== '' && erreur.message.includes(v)), 'la valeur n’est pas recopiée');
    }
    const nom = signal('note');
    const { atelier, liberer } = monter(() => el('input', { type: 'text', name: nom, id: 'filtre-texte' }));
    egal([atelier.firstChild.name, atelier.firstChild.id], ['note', 'filtre-texte']);
    nom.ecrire('submit');
    egal(atelier.firstChild.hasAttribute('name'), false);
    liberer();
    // Un titre ou un paragraphe ne cache rien : son id est libre.
    egal(el('h2', { id: 'cookie' }).id, 'cookie');
  });

  test('un nom fait avec une donnée : un préfixe fixe et un tiret, et aucun titre de film ne se fait plus refuser', () => {
    // « Click », « After », « Close » : des titres possibles, et des noms que la page ou les formulaires ont déjà.
    for (const nom of ['click', 'after', 'before', 'scroll', 'close', 'write', 'images', 'action', 'target', 'length', 'toString']) {
      leve(() => exigeant('img', { id: nom, alt: '' }), /déjà/, nom);
      leve(() => exigeant('input', { name: nom }), /déjà/, nom);
      egal(exigeant('img', { id: `affiche-${nom}`, alt: '' }).id, `affiche-${nom}`);
      egal(exigeant('input', { name: `note-${nom}` }).getAttribute('name'), `note-${nom}`);
    }
  });

  test('seules comptent les propriétés écrites, pas celles qu’un objet hérite', () => {
    const p = el('input', Object.create({ title: 'hérité', valeur: 'héritée', coche: true, texte: 'hérité' }));
    egal([p.getAttributeNames(), p.value, p.checked, p.textContent], [[], '', false, '']);
  });

  test('un site donne sa table : elle remplace celle du noyau', () => {
    const { el: strict } = creerGabarits({ href: (v) => v.startsWith('#/'), type: ['button'] }, undefined, toutArreter);
    egal(strict('a', { href: '#/x', classe: 'lien' }).getAttribute('href'), '#/x');
    leve(() => strict('a', { href: 'https://exemple.test/' }), /refusée/);
    leve(() => strict('button', { type: 'submit' }), /refusée/);
    leve(() => strict('a', { title: 'x' }), /non permis/);
  });

  test('un site étend la table du noyau : il garde tout, et change une règle', () => {
    const { el: maison } = creerGabarits({ ...REGLES, href: (v) => v.startsWith('#/') }, undefined, toutArreter);
    egal(maison('a', { href: '#/x', title: 'Voir', 'aria-label': 'Voir' }).getAttributeNames(), ['href', 'title', 'aria-label']);
    leve(() => maison('a', { href: 'https://exemple.test/' }), /refusée/);
    leve(() => {
      REGLES.href = /./;
    }, /./, 'la table du noyau, elle, ne se change pas');
  });

  test('`classe` suit la règle « class » de la table, comme les autres attributs', () => {
    const classe = signal('aide grande');
    const { el: stricte } = creerGabarits({ class: /^[a-z -]*$/ }, undefined, toutArreter);
    const { atelier, liberer } = monter(() => stricte('p', { classe }));
    egal(atelier.firstChild.className, 'aide grande');
    leve(() => classe.ecrire('a"b'), /refusée pour l’attribut class/);
    egal(atelier.firstChild.hasAttribute('class'), false);
    liberer();
    // Une table qui n'en dit rien accepte tout texte lisible.
    egal(creerGabarits({ title: /./ }).el('p', { classe: 'Aide_2 <b>' }).className, 'Aide_2 <b>');
    leve(() => creerGabarits({ title: /./ }, undefined, toutArreter).el('p', { classe: 'a\u0000' }), /refusée/);
    leve(() => exigeant('p', { classe: 'a\u0000' }), /refusée/);
  });

  test('sans recours : une fiche abîmée sur mille perd son lien, les autres s’affichent, et la console le dit une fois', () => {
    const { el: neuf } = creerGabarits();
    const ligne = (adresse, rang) => neuf('li', {}, neuf('a', { href: adresse, title: `Fiche ${rang}` }, `Fiche ${rang}`));
    const saines = Array.from({ length: 999 }, (_, i) => `https://exemple.test/${i}`);
    for (const mauvaise of ['http://exemple.test/secret', 'mailto:secret@exemple.test', 'javascript:secret']) {
      const gabaritsNeufs = creerGabarits();
      let vue = null;
      const dits = avertissements(() => {
        vue = gabaritsNeufs.el('ul', {}, [...saines.slice(0, 500), mauvaise, ...saines.slice(500)].map((adresse, rang) => gabaritsNeufs.el('li', {},
          gabaritsNeufs.el('a', { href: adresse, title: `Fiche ${rang}` }, `Fiche ${rang}`))));
      });
      const liens = [...vue.childNodes].map((li) => li.firstChild);
      egal([liens.length, liens.filter((a) => a.hasAttribute('href')).length], [1000, 999]);
      egal([liens[500].getAttributeNames(), liens[500].textContent], [['title'], 'Fiche 500'], 'le lien est inerte, son texte reste');
      egal(dits.length, 1, 'avertissements');
      vrai(/Valeur refusée pour l’attribut href/.test(dits[0]) && !dits[0].includes('secret'), dits[0]);
    }
    // Toutes abîmées : une seule ligne quand même. Et beaucoup de noms différents ne remplissent pas la console non plus.
    egal(avertissements(() => saines.forEach((_, rang) => ligne('javascript:x', rang))).length, 1);
    egal(avertissements(() => saines.forEach((_, rang) => neuf('p', { [`data-n${rang}`]: 'a\nb' }))).length, 19, 'vingt noms en tout');
    // Un nom refusé vient du code : il lève toujours.
    leve(() => neuf('p', { onclick: 'x' }), /non permis/);
  });

  test('une donnée refusée ne fait pas tomber la vue quand le site dit quoi faire : rien, ou un remplacement contrôlé', () => {
    const notes = [];
    const maison = creerGabarits({ ...REGLES, title: /^[^!]*$/ }, undefined, (nom, valeur, noeud) => {
      notes.push([nom, valeur, noeud.localName]);
      noeud.classList.add('refusee');
      return { title: valeur.replaceAll('!', '?'), href: 'java\nscript:encore', lang: null, src: 3 }[nom];
    });
    const vue = maison.el('p', {}, [
      maison.el('a', { href: 'javascript:secret', title: 'Voir !', lang: 'a\nb', id: 'lien' }, 'Voir'),
      maison.el('img', { src: 'data:x', alt: 'Une image' }),
      ' et la suite',
    ]);
    const [lien, image] = vue.childNodes;
    egal(vue.textContent, 'Voir et la suite');
    egal(['href', 'title', 'lang', 'id', 'class'].map((n) => lien.getAttribute(n)), [null, 'Voir ?', null, 'lien', 'refusee'],
      'un remplacement refusé à son tour ne passe pas');
    egal(['src', 'alt'].map((n) => image.getAttribute(n)), [null, 'Une image']);
    egal(notes, [['href', 'javascript:secret', 'a'], ['title', 'Voir !', 'a'], ['lang', 'a\nb', 'a'], ['src', 'data:x', 'img']], 'une fois chacune');
    // Un nom refusé vient du code, jamais d'une donnée : il lève toujours.
    leve(() => maison.el('p', { onclick: 'x' }), /non permis/);
  });

  test('une donnée refusée puis bonne, dans un trou lié : l’attribut s’en va, puis revient', () => {
    let refus = 0;
    const maison = creerGabarits(undefined, undefined, () => {
      refus += 1;
    });
    const [adresse, nom] = [signal('#/un'), signal('note')];
    const { atelier, liberer } = monter(() => maison.el('p', {}, [maison.el('a', { href: adresse }), maison.el('input', { type: 'text', name: nom })]));
    const [lien, champ] = atelier.firstChild.childNodes;
    lot(() => {
      adresse.ecrire('javascript:x');
      nom.ecrire('submit');
    });
    egal([lien.getAttribute('href'), champ.getAttribute('name'), refus], [null, null, 2], 'le nom pris passe par le même chemin');
    lot(() => {
      adresse.ecrire('#/deux');
      nom.ecrire('titre');
    });
    egal([lien.getAttribute('href'), champ.getAttribute('name'), refus], ['#/deux', 'titre', 2]);
    liberer();
  });

  test('les écouteurs : des fonctions seulement, qui reçoivent l’événement', () => {
    const vus = [];
    const { atelier, liberer } = monter(() => el('button', { type: 'button', ecouter: { click: (e) => vus.push(e.type) } }));
    atelier.firstChild.dispatchEvent(evenement('click'));
    egal(vus, ['click']);
    leve(() => el('button', { ecouter: { click: 'window.pris = 1' } }), /click.*fonction/);
    leve(() => el('button', { ecouter: { click: null } }), /click.*fonction/);
    liberer();
  });

  test('un écouteur réveillé au milieu d’un effet ne l’abonne à rien et ne crée rien chez lui', () => {
    const ouvert = signal(false);
    const autre = signal(0);
    let passages = 0;
    const { liberer } = monter(() => {
      const bouton = el('button', { type: 'button', ecouter: { click: () => {
        autre.lire();
        leve(() => effet(() => autre.lire()), /Hors de toute portée/);
      } } });
      effet(() => {
        passages += 1;
        if (ouvert.lire()) {
          bouton.dispatchEvent(evenement('click'));
        }
      });
      return bouton;
    });
    ouvert.ecrire(true);
    egal([passages, nombreDeLecteurs(autre)], [2, 0]);
    autre.ecrire(1);
    egal(passages, 2);
    liberer();
  });

  test('dans un écouteur, ce qu’on vient d’écrire est déjà dans la page : on peut y poser le focus', () => {
    const demande = signal(false);
    const { atelier, liberer } = monter(() => el('div', {}, [
      el('button', { type: 'button', ecouter: { click: () => {
        demande.ecrire(true);
        atelier.querySelector('#confirmer').focus();
      } } }),
      si(demande, () => el('button', { type: 'button', id: 'confirmer', texte: 'Confirmer' })),
    ]));
    atelier.firstChild.firstChild.dispatchEvent(evenement('click'));
    egal(document.activeElement.id, 'confirmer');
    liberer();
  });

  // -------------------------------------------------------------------------------------------------------------
  // el() : ce qui est lié

  test('un texte lié : seul le texte change, aucun nœud ne naît', () => {
    const nom = signal('Ada');
    const { atelier, liberer } = monter(() => el('p', { texte: () => `Bonjour ${nom.lire()}` }, [', ', nom, ' ', () => nom.lire().length]));
    const p = atelier.firstChild;
    egal(p.textContent, 'Bonjour Ada, Ada 3');
    egal(compter(() => nom.ecrire('Zoéline')), RIEN);
    egal(p.textContent, 'Bonjour Zoéline, Zoéline 7');
    // Un trou en panne n'empêche pas les autres de se mettre à jour, et il se répare à la valeur suivante.
    leve(() => nom.ecrire(null), /length/);
    egal(p.textContent, 'Bonjour null,  7');
    nom.ecrire('Max');
    egal(p.textContent, 'Bonjour Max, Max 3');
    liberer();
    nom.ecrire('Léo');
    egal([p.textContent, nombreDeLecteurs(nom)], ['Bonjour Max, Max 3', 0]);
  });

  test('un trou de texte vide pour null, undefined et les booléens', () => {
    const quoi = signal(null);
    const { atelier, liberer } = monter(() => el('p', {}, quoi));
    for (const [valeur, attendu] of [[undefined, ''], [true, ''], [0, '0'], [false, ''], ['a', 'a'], [null, '']]) {
      quoi.ecrire(valeur);
      egal(atelier.firstChild.textContent, attendu, String(valeur));
    }
    liberer();
  });

  test('un attribut lié : posé, changé, retiré ; aria-* s’écrit « true » et « false » en toutes lettres', () => {
    const cache = signal(true);
    const titre = derive(() => (cache.lire() ? null : 'Visible'));
    const { atelier, liberer } = monter(() => el('p', { hidden: cache, title: titre, 'aria-expanded': () => !cache.lire(),
      'aria-hidden': cache, classe: () => (cache.lire() ? 'a' : null) }));
    const etat = () => ['hidden', 'title', 'aria-expanded', 'aria-hidden', 'class'].map((n) => atelier.firstChild.getAttribute(n));
    egal(etat(), ['', null, 'false', 'true', 'a']);
    cache.ecrire(false);
    egal(etat(), [null, 'Visible', 'true', 'false', null]);
    cache.ecrire(true);
    egal(etat(), ['', null, 'false', 'true', 'a']);
    liberer();
  });

  test('un attribut lié n’est réécrit que s’il change', () => {
    const n = signal(1);
    const { atelier, liberer } = monter(() => el('p', { title: () => (n.lire() > 0 ? 'positif' : 'négatif') }));
    const p = atelier.firstChild;
    let poses = 0;
    const vraiSetAttribute = p.setAttribute;
    p.setAttribute = (...args) => {
      poses += 1;
      return vraiSetAttribute.apply(p, args);
    };
    n.ecrire(2);
    egal(poses, 0);
    n.ecrire(-1);
    egal([poses, p.getAttribute('title')], [1, 'négatif']);
    liberer();
  });

  test('valeur et case liées : après les options, et sans réécrire ce qui est déjà là', () => {
    const pays = signal('fr');
    const coche = signal(true);
    const { atelier, liberer } = monter(() => el('form', {}, [
      el('select', { valeur: pays }, [['dz', 'Algérie'], ['fr', 'France']].map(([v, t]) => el('option', { value: v, texte: t }))),
      el('input', { type: 'checkbox', coche }),
      el('input', { type: 'text', valeur: () => pays.lire().toUpperCase() }),
    ]));
    const [menu, boite, champ] = atelier.firstChild.childNodes;
    egal([menu.value, boite.checked, champ.value], ['fr', true, 'FR']);
    lot(() => {
      pays.ecrire('dz');
      coche.ecrire(false);
    });
    egal([menu.value, boite.checked, champ.value], ['dz', false, 'DZ']);
    // La personne tape, l'application écrit la même chose : le champ n'est pas touché (sinon le curseur sauterait).
    let ecritures = 0;
    let contenu = 'FR';
    Object.defineProperty(champ, 'value', { get: () => contenu, set: (v) => {
      ecritures += 1;
      contenu = v;
    } });
    pays.ecrire('fr');
    egal(ecritures, 0);
    pays.ecrire('dz');
    egal([ecritures, contenu], [1, 'DZ']);
    liberer();
  });

  test('ce que la personne a changé dans un champ est repris quand l’application redit sa valeur', () => {
    const texte = signal('', { egal: () => false });
    const coche = signal(false, { egal: () => false });
    const { atelier, liberer } = monter(() => el('form', {}, [
      el('input', { type: 'text', valeur: texte }), el('input', { type: 'checkbox', coche }),
    ]));
    const [champ, boite] = atelier.firstChild.childNodes;
    champ.value = 'tapé';
    boite.checked = true;
    texte.ecrire('');
    coche.ecrire(false);
    egal([champ.value, boite.checked], ['', false]);
    liberer();
  });

  test('une fonction qui rend un nœud : une erreur qui dit quoi faire', () => {
    leve(() => portee(() => el('p', {}, () => el('b'))), /si\(\).*liste\(\)/);
  });

  test('un trou lié demande une portée ; sans trou lié, el() s’en passe', () => {
    leve(() => el('p', { texte: () => 'x' }), /portée/);
    leve(() => el('p', { hidden: signal(true) }), /portée/);
    egal(el('p', { texte: 'x', ecouter: { click: () => {} } }).textContent, 'x');
  });

  // -------------------------------------------------------------------------------------------------------------
  // liste()

  const ligneDeTexte = (x) => el('li', { texte: () => x.lire().nom });
  const objets = (noms) => noms.map((nom) => ({ id: nom, nom }));

  test('une liste : un nœud par élément, dans l’ordre, entre ses voisins', () => {
    const noms = signal(objets(['a', 'b', 'c']));
    const { atelier, liberer } = monter(() => el('ul', {}, [
      el('li', { texte: 'avant' }), liste(noms, { cle: (x) => x.id, rendre: ligneDeTexte }), el('li', { texte: 'après' }),
    ]));
    const ul = atelier.firstChild;
    egal(textes(ul), ['avant', 'a', 'b', 'c', 'après']);
    noms.ecrire([]);
    egal(textes(ul), ['avant', 'après']);
    noms.ecrire(objets(['z', 'y']));
    egal(textes(ul), ['avant', 'z', 'y', 'après']);
    liberer();
  });

  test('un tri ne crée rien et déplace le moins possible', () => {
    const ordre = signal(['a', 'b', 'c', 'd', 'e']);
    const { atelier, liberer } = monter(() => el('ul', {}, liste(ordre, { rendre: (x) => el('li', { texte: x }) })));
    const ul = atelier.firstChild;
    for (const [nouveau, deplaces] of [['eabcd', 1], ['abcde', 1], ['edcba', 4], ['ecbda', 1], ['ecbda', 0], ['acbde', 2]]) {
      egal(compter(() => ordre.ecrire([...nouveau])), { crees: 0, deplaces, retires: 0 }, nouveau);
      egal(textes(ul).join(''), nouveau);
    }
    liberer();
  });

  test('300 listes au hasard : le bon ordre, le compte exact de nœuds créés, déplacés et retirés', () => {
    const hasard = creerHasard(11);
    const cles = signal([]);
    const { atelier, liberer } = monter(() => el('ul', {}, liste(cles, { rendre: (x) => el('li', { texte: x.regarder() }) })));
    const ul = atelier.firstChild;
    const noeuds = new Map();
    let avant = [];
    for (let i = 0; i < 300; i += 1) {
      const melange = hasard.melanger([...'abcdefghijkl']);
      const apres = hasard.chance(0.3) ? avant.filter(() => hasard.chance(0.8)) : melange.slice(0, hasard.entier(0, 12));
      const gardees = apres.filter((c) => avant.includes(c));
      const compte = compter(() => cles.ecrire(apres));
      egal(textes(ul), apres, `étape ${i}`);
      egal(compte, {
        crees: 2 * (apres.length - gardees.length),
        deplaces: gardees.length - plusLongueSuiteCroissante(gardees.map((c) => avant.indexOf(c))),
        retires: avant.length - gardees.length,
      }, `étape ${i} : ${avant.join('')} puis ${apres.join('')}`);
      for (const li of [...ul.childNodes].filter((n) => n.localName === 'li')) {
        const c = li.textContent;
        vrai(!gardees.includes(c) || noeuds.get(c) === li, `étape ${i} : ${c} est resté le même nœud`);
        noeuds.set(c, li);
      }
      avant = apres;
    }
    liberer();
  });

  test('la même clé avec un autre objet : la ligne reste, seul ce qui a changé bouge', () => {
    const lignes = signal([{ id: 1, nom: 'un', prix: 3 }, { id: 2, nom: 'deux', prix: 5 }]);
    let rendus = 0;
    const { atelier, liberer } = monter(() => el('ul', {}, liste(lignes, { cle: (x) => x.id, rendre: (x) => {
      rendus += 1;
      return el('li', {}, [() => x.lire().nom, ' ', () => x.lire().prix]);
    } })));
    const compte = compter(() => lignes.ecrire([{ id: 1, nom: 'un', prix: 4 }, { id: 2, nom: 'DEUX', prix: 5 }]));
    egal(compte, RIEN);
    egal([rendus, textes(atelier.firstChild)], [2, ['un 4', 'DEUX 5']]);
    liberer();
  });

  test('le rang se lit, et il suit les déplacements', () => {
    const ordre = signal(['a', 'b', 'c']);
    const { atelier, liberer } = monter(() => el('ol', {}, liste(ordre, {
      rendre: (x, rang) => el('li', {}, [() => rang.lire() + 1, x]),
    })));
    egal(textes(atelier.firstChild), ['1a', '2b', '3c']);
    egal(compter(() => ordre.ecrire(['c', 'a', 'd'])).crees, 3, 'le li de « d » et ses deux textes');
    egal(textes(atelier.firstChild), ['1c', '2a', '3d']);
    liberer();
  });

  test('une ligne qui part libère ses effets et joue ses nettoyages, les autres restent', () => {
    const ordre = signal(['a', 'b', 'c']);
    const commun = signal(0);
    const partis = [];
    const { liberer } = monter(() => el('ul', {}, liste(ordre, { rendre: (x) => {
      const nom = x.regarder();
      nettoyage(() => partis.push(nom));
      return el('li', { texte: () => nom + commun.lire() });
    } })));
    egal(nombreDeLecteurs(commun), 3);
    ordre.ecrire(['c', 'a']);
    egal([partis, nombreDeLecteurs(commun)], [['b'], 2]);
    ordre.ecrire(['c', 'a', 'b']);
    egal([partis, nombreDeLecteurs(commun)], [['b'], 3]);
    liberer();
    egal([[...partis].sort(), nombreDeLecteurs(commun), nombreDeLecteurs(ordre)], [['a', 'b', 'b', 'c'], 0, 0]);
  });

  test('deux clés égales : une erreur, et la liste d’avant reste intacte', () => {
    const ordre = signal(['a', 'b']);
    const { atelier, liberer } = monter(() => el('ul', {}, liste(ordre, { rendre: (x) => el('li', { texte: x }) })));
    const erreur = leve(() => ordre.ecrire(['c', 'secret', 'secret']), /même clé/);
    vrai(!erreur.message.includes('secret'), 'la clé, qui est une donnée, n’est pas recopiée');
    egal(textes(atelier.firstChild), ['a', 'b']);
    ordre.ecrire(['b', 'c']);
    egal(textes(atelier.firstChild), ['b', 'c']);
    liberer();
  });

  test('une ligne qui échoue : rien n’a bougé, rien n’est resté abonné, et la liste repart', () => {
    const ordre = signal(['a', 'b']);
    const commun = signal('!');
    const { atelier, liberer } = monter(() => el('ul', {}, liste(ordre, { rendre: (x) => {
      const li = el('li', {}, [x, commun]);
      if (x.regarder() === 'panne') {
        throw new Error('ligne en panne');
      }
      return li;
    } })));
    leve(() => ordre.ecrire(['c', 'b', 'panne']), /ligne en panne/);
    egal([textes(atelier.firstChild), nombreDeLecteurs(commun)], [['a!', 'b!'], 2]);
    ordre.ecrire(['c', 'b']);
    egal([textes(atelier.firstChild), nombreDeLecteurs(commun)], [['c!', 'b!'], 2]);
    liberer();
  });

  test('une ligne supprimée ne relit pas la donnée qui vient de disparaître', () => {
    const fiches = signal(new Map([['a', { nom: 'Ada' }], ['b', { nom: 'Bob' }]]));
    const { atelier, liberer } = monter(() => el('ul', {}, liste(() => fiches.lire().keys(), {
      rendre: (id) => el('li', { texte: () => fiches.lire().get(id.lire()).nom }),
    })));
    fiches.ecrire(new Map([['b', { nom: 'Bobby' }]]));
    egal(textes(atelier.firstChild), ['Bobby']);
    fiches.ecrire(new Map());
    egal(textes(atelier.firstChild), []);
    liberer();
  });

  test('une ligne part avec le focus : Chrome prévient au milieu du retrait, et l’écouteur peut écrire dans la liste', () => {
    const lignes = signal(['a', 'b', 'c', 'd']);
    const quittees = [];
    const { atelier, liberer } = monter(() => el('ul', {}, liste(lignes, { rendre: (x) => el('li', {}, [x, el('input', {
      type: 'text', ecouter: { blur: () => {
        quittees.push(x.regarder());
        lignes.modifier((avant) => avant.filter((y) => y !== 'd'));
      } },
    })]) })));
    const ul = atelier.firstChild;
    ul.childNodes[1].childNodes[1].focus();
    lignes.ecrire(['a', 'c', 'd']);
    // Un navigateur qui se tait (Firefox, Safari, ou une page sans focus) garde simplement « d ».
    egal(textes(ul), quittees.length === 0 ? ['a', 'c', 'd'] : ['a', 'c']);
    liberer();
  });

  test('un nœud qui passe d’une liste à une autre n’est pas perdu, quelle que soit celle qui passe en premier', () => {
    const [a, b, c] = ['a', 'b', 'c'].map((texte) => el('li', { texte }));
    const gauche = signal([a, b]);
    const droite = signal([c]);
    const colonne = (source) => el('ul', {}, liste(source, { rendre: (noeud) => noeud.regarder() }));
    const { atelier, liberer } = monter(() => el('div', {}, [colonne(gauche), colonne(droite)]));
    const etat = () => [...atelier.firstChild.childNodes].map((ul) => textes(ul).join(''));
    const passer = (versLaGauche, versLaDroite) => lot(() => {
      gauche.ecrire(versLaGauche);
      droite.ecrire(versLaDroite);
    });
    passer([b], [c, a]);
    egal(etat(), ['b', 'ca']);
    passer([b, c], [a]);
    egal(etat(), ['bc', 'a']);
    liberer();
  });

  test('la recette : supprimer une ligne et donner le focus à la suivante, sinon à celle d’avant', () => {
    const films = signal(['a', 'b', 'c']);
    const supprimer = (nom, evt) => {
      // Le voisin se cherche avant d'écrire ; ce qu'on écrit est dans la page à la ligne d'après.
      const ligne = evt.target.parentNode;
      const voisine = ligne.nextSibling.localName === 'li' ? ligne.nextSibling : ligne.previousSibling;
      films.modifier((avant) => avant.filter((x) => x !== nom));
      voisine?.firstChild.focus();
    };
    const { atelier, liberer } = monter(() => el('ul', {}, liste(films, { rendre: (nom) => el('li', {}, el('button', {
      type: 'button', texte: nom, ecouter: { click: (evt) => supprimer(nom.regarder(), evt) } })) })));
    const ul = atelier.firstChild;
    ul.childNodes[1].firstChild.dispatchEvent(evenement('click'));
    egal([textes(ul), document.activeElement.textContent], [['a', 'c'], 'c']);
    ul.childNodes[1].firstChild.dispatchEvent(evenement('click'));
    egal([textes(ul), document.activeElement.textContent], [['a'], 'a']);
    liberer();
  });

  test('la recette : un menu dont les options arrivent plus tard relit aussi ses options', () => {
    const pays = signal('fr');
    const options = signal([]);
    const { atelier, liberer } = monter(() => el('select', { valeur: () => {
      options.lire();
      return pays.lire();
    } }, liste(options, { rendre: (nom) => el('option', { value: nom.regarder(), texte: nom }) })));
    options.ecrire(['dz', 'fr', 'jp']);
    egal(atelier.firstChild.value, 'fr');
    options.ecrire(['jp', 'fr', 'dz']);
    egal(atelier.firstChild.value, 'fr');
    liberer();
  });

  test('une ligne est un élément, et un seul', () => {
    for (const rendu of ['texte', null, undefined, [el('li')]]) {
      leve(() => portee(() => liste(['a'], { rendre: () => rendu })), /un élément/, String(rendu));
    }
  });

  test('ce que lit le rendu d’une ligne n’abonne pas la liste', () => {
    const autre = signal(1);
    let rendus = 0;
    const { liberer } = monter(() => el('ul', {}, liste(['a'], { rendre: (x) => {
      rendus += 1;
      return el('li', { texte: x.lire() + autre.lire() });
    } })));
    autre.ecrire(2);
    egal([rendus, nombreDeLecteurs(autre)], [1, 0]);
    liberer();
  });

  test('la réserve : une ligne qui revient est la même, sans rien créer, et la réserve a une fin', () => {
    const ordre = signal([...'abcd']);
    const commun = signal(0);
    const partis = [];
    const { atelier, liberer } = monter(() => el('ul', {}, liste(ordre, { reserve: 2, rendre: (x) => {
      const nom = x.regarder();
      nettoyage(() => partis.push(nom));
      return el('li', {}, [x, commun]);
    } })));
    const ul = atelier.firstChild;
    const [a, b] = ul.childNodes;
    egal(compter(() => ordre.ecrire(['c', 'd'])), { crees: 0, deplaces: 0, retires: 2 });
    egal(partis, []);
    commun.ecrire(1);
    egal(compter(() => ordre.ecrire([...'dbca'])).crees, 0);
    egal(textes(ul), ['d1', 'b1', 'c1', 'a1'], 'les lignes de la réserve sont à jour');
    vrai(ul.childNodes[1] === b && ul.childNodes[3] === a);
    // Trois lignes partent, la réserve en garde deux : la plus ancienne partie est libérée.
    ordre.ecrire(['c']);
    egal([partis, nombreDeLecteurs(commun)], [['d'], 3]);
    liberer();
    egal([partis.length, nombreDeLecteurs(commun)], [4, 0]);
  });

  test('le focus reste sur son nœud quand sa ligne se déplace, avec ou sans moveBefore', () => {
    let reprises = 0;
    const essayer = () => {
      const ordre = signal([...'abcde']);
      const { atelier, liberer } = monter(() => el('ul', {}, liste(ordre, {
        rendre: (x) => el('li', {}, el('button', { type: 'button', texte: x })),
      })));
      const boutons = [...atelier.firstChild.childNodes].filter((n) => n.localName === 'li').map((li) => li.firstChild);
      for (const nouveau of ['edcba', 'abcde', 'bcdea', 'eabcd']) {
        for (const bouton of boutons) {
          bouton.focus();
          bouton.focus = (...args) => {
            reprises += 1;
            Object.getPrototypeOf(bouton).focus.apply(bouton, args);
          };
          ordre.ecrire([...nouveau]);
          delete bouton.focus;
          vrai(document.activeElement === bouton, `${bouton.textContent} garde le focus vers ${nouveau}`);
          ordre.ecrire([...'abcde']);
        }
      }
      // Une ligne qui part emporte son focus : c'est à la page de décider où il va.
      boutons[0].focus();
      ordre.ecrire([...'edcb']);
      vrai(document.activeElement !== boutons[0]);
      liberer();
    };
    essayer();
    egal(reprises, 0, 'avec moveBefore, le focus n’est jamais perdu, donc jamais redonné');
    sansMoveBefore(essayer);
    vrai(reprises > 0, 'sans lui, il est redonné');
  });

  test('seule la ligne qui a le focus passe par moveBefore, plus coûteux en mise en page', () => {
    const ordre = signal([...'abcde']);
    const { atelier, liberer } = monter(() => el('ul', {}, liste(ordre, {
      rendre: (x) => el('li', {}, el('button', { type: 'button', texte: x })),
    })));
    const ul = atelier.firstChild;
    const deplaces = [];
    const vraiMoveBefore = ul.moveBefore;
    ul.moveBefore = (noeud, repere) => {
      deplaces.push(noeud.textContent);
      vraiMoveBefore.call(ul, noeud, repere);
    };
    ul.firstChild.firstChild.focus();
    ordre.ecrire([...'aedcb']);
    egal([deplaces, textes(ul).join('')], [[], 'aedcb']);
    // De « aedcb » à « edcba », une seule ligne bouge, et c'est celle du focus.
    ordre.ecrire([...'edcba']);
    egal([deplaces, textes(ul).join('')], [['a'], 'edcba']);
    vrai(document.activeElement.textContent === 'a');
    liberer();
  });

  test('deux listes côte à côte, et une liste dans une liste', () => {
    const groupes = signal([{ id: 'x', noms: ['a', 'b'] }, { id: 'y', noms: ['c'] }]);
    const autres = signal(['z']);
    const { atelier, liberer } = monter(() => el('div', {}, [
      liste(groupes, { cle: (g) => g.id, rendre: (g) => el('ul', {}, liste(() => g.lire().noms, { rendre: (x) => el('li', { texte: x }) })) }),
      liste(autres, { rendre: (x) => el('p', { texte: x }) }),
    ]));
    const div = atelier.firstChild;
    egal(textes(div), ['ab', 'c', 'z']);
    const compte = compter(() => groupes.ecrire([{ id: 'y', noms: ['c'] }, { id: 'x', noms: ['b', 'a'] }]));
    egal([textes(div), compte], [['c', 'ba', 'z'], { crees: 0, deplaces: 2, retires: 0 }]);
    autres.ecrire(['w', 'z']);
    groupes.ecrire([]);
    egal(textes(div), ['w', 'z']);
    liberer();
  });

  test('la source : un signal, un dérivé, une fonction, un tableau fixe, ou tout ce qui se parcourt', () => {
    const nombres = signal([3, 1, 2]);
    const { atelier, liberer } = monter(() => el('div', {}, [
      liste(derive(() => [...nombres.lire()].sort()), { rendre: (x) => el('b', { texte: x }) }),
      liste(() => new Set(nombres.lire()), { rendre: (x) => el('i', { texte: x }) }),
      liste(['fixe'], { rendre: (x) => el('u', { texte: x }) }),
    ]));
    egal(atelier.textContent, '123312fixe');
    nombres.ecrire([5, 4]);
    egal(atelier.textContent, '4554fixe');
    liberer();
  });

  // -------------------------------------------------------------------------------------------------------------
  // si()

  test('si : l’un, l’autre ou rien ; ne redessine que si la réponse change', () => {
    const n = signal(0);
    const rendus = [];
    const { atelier, liberer } = monter(() => el('div', {}, [
      si(() => n.lire() > 2, () => {
        rendus.push('grand');
        return el('b', { texte: () => `grand ${n.lire()}` });
      }, () => el('i', { texte: 'petit' })),
      si(() => n.lire() > 3, () => el('u', { texte: 'très grand' })),
    ]));
    const div = atelier.firstChild;
    egal(textes(div), ['petit']);
    n.ecrire(3);
    egal(textes(div), ['grand 3']);
    egal(compter(() => n.ecrire(5)).crees, 2, 'seul « très grand » naît');
    egal([textes(div), rendus], [['grand 5', 'très grand'], ['grand']]);
    n.ecrire(1);
    egal([textes(div), nombreDeLecteurs(n)], [['petit'], 2]);
    liberer();
  });

  test('si, avec réserve : les deux parties restent sous la main', () => {
    const plein = signal(true);
    const { atelier, liberer } = monter(() => el('div', {}, si(plein, () => el('ul', {}, liste(['a', 'b'], {
      rendre: (x) => el('li', { texte: x }) })), () => el('p', { texte: 'vide' }), { reserve: 1 })));
    const div = atelier.firstChild;
    const ul = div.firstChild;
    egal(compter(() => plein.ecrire(false)), { crees: 2, deplaces: 0, retires: 1 });
    egal([compter(() => plein.ecrire(true)).crees, compter(() => plein.ecrire(false)).crees], [0, 0]);
    plein.ecrire(true);
    egal([div.firstChild === ul, ul.textContent], [true, 'ab']);
    liberer();
  });

  test('si : une réponse vraie en vaut une autre, la partie affichée reste la même', () => {
    const nom = signal('Ada');
    const { atelier, liberer } = monter(() => el('div', {}, si(nom, () => el('b', { texte: nom }))));
    const b = atelier.firstChild.firstChild;
    egal(compter(() => nom.ecrire('Zoé')), RIEN);
    egal([atelier.firstChild.firstChild === b, b.textContent], [true, 'Zoé']);
    nom.ecrire('');
    egal(textes(atelier.firstChild), []);
    liberer();
  });
}
