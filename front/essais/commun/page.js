// Les essais de ce qui touche une page déjà écrite : lier() un élément de index.html, changer de vue avec scene(), la
// typographie d'un site. Joués sous Node et dans un vrai navigateur, comme ceux de dom.js (même banc).

import {
  creerGabarits, ecouter, effet, el, lier, liste, nettoyage, nombreDeLecteurs, portee, scene, signal,
} from '../../noyau/noyau.js';
import { ADRESSES_REFUSEES } from './adresses.js';
import { egal, leve, toutArreter, vrai } from './verifier.js';

const RIEN = Object.freeze({ crees: 0, deplaces: 0, retires: 0 });

/** Une promesse qu'on tient ou qu'on rompt à la main, pour jouer les réseaux lents. */
function attente() {
  const a = {};
  a.promesse = new Promise((tenir, rompre) => {
    Object.assign(a, { tenir, rompre });
  });
  return a;
}

export function essaisDeLaPage({ test, nouvelAtelier, compter, evenement }) {
  /** Des éléments posés sans le noyau, comme s'ils venaient de index.html. */
  function pageEcrite(...noms) {
    const atelier = nouvelAtelier();
    return noms.map((nom) => atelier.appendChild(document.createElement(nom)));
  }

  // -------------------------------------------------------------------------------------------------------------
  // lier()

  test('lier : une page déjà écrite se met à vivre, et aucun élément n’est créé', () => {
    const [titre, bouton, champ] = pageEcrite('h1', 'button', 'input');
    titre.append('Revue du jour');
    const jour = signal('22 décembre');
    const dernier = signal(false);
    const { liberer } = portee(() => {
      lier(titre, { texte: () => `Édition du ${jour.lire()}`, title: 'La date' });
      lier(bouton, { texte: 'Jour suivant', disabled: dernier, ecouter: { click: () => jour.ecrire('23 décembre') } });
      lier(champ, { valeur: jour });
    });
    egal([titre.textContent, titre.title, bouton.textContent, bouton.disabled, champ.value],
      ['Édition du 22 décembre', 'La date', 'Jour suivant', false, '22 décembre']);
    egal(compter(() => bouton.dispatchEvent(evenement('click'))), RIEN, 'ce qu’un clic crée, déplace ou retire');
    egal([titre.textContent, champ.value], ['Édition du 23 décembre', '23 décembre']);
    dernier.ecrire(true);
    egal(bouton.disabled, true);
    egal(lier(titre), titre, 'rend l’élément');
    liberer();
  });

  test('lier : ce qu’on ne nomme pas reste comme il est, ce qu’on nomme est remplacé', () => {
    const [nav] = pageEcrite('nav');
    nav.setAttribute('class', 'une');
    nav.append('ancien ', document.createElement('b'));
    lier(nav, { 'aria-busy': true });
    egal([nav.childNodes.length, nav.className, nav.getAttribute('aria-busy')], [2, 'une', 'true']);
    lier(nav, { 'aria-busy': null }, [el('i', { texte: 'neuf' }), ' texte']);
    egal([nav.textContent, nav.childNodes.length, nav.className, nav.getAttribute('aria-busy')], ['neuf texte', 2, 'une', null]);
    lier(nav, { texte: 'seul' });
    egal([nav.textContent, nav.childNodes.length], ['seul', 1]);
    lier(nav, {}, null);
    egal(nav.childNodes.length, 0);
  });

  test('lier : une liste ou un choix prennent place dans un élément de la page', () => {
    const [ul] = pageEcrite('ul');
    ul.append(document.createElement('li'));
    const noms = signal(['a', 'b']);
    const { liberer } = portee(() => lier(ul, {}, liste(noms, { rendre: (nom) => el('li', { texte: nom }) })));
    noms.ecrire(['b', 'c', 'a']);
    egal(ul.textContent, 'bca');
    liberer();
  });

  test('lier : la portée libérée, l’élément se tait, et une autre peut le reprendre', () => {
    const [bouton] = pageEcrite('button');
    const n = signal(0);
    const clics = [];
    const vivre = (nom) => portee(() => lier(bouton, {
      texte: () => `${nom} ${n.lire()}`, ecouter: { click: () => clics.push(nom), focusin: () => clics.push(`focus ${nom}`) },
    }));
    const premiere = vivre('a');
    bouton.dispatchEvent(evenement('click'));
    premiere.liberer();
    bouton.dispatchEvent(evenement('click'));
    bouton.dispatchEvent(evenement('focusin'));
    n.ecrire(1);
    egal([clics, bouton.textContent, nombreDeLecteurs(n)], [['a'], 'a 0', 0]);
    const seconde = vivre('b');
    bouton.dispatchEvent(evenement('click'));
    egal([clics, bouton.textContent], [['a', 'b'], 'b 1']);
    seconde.liberer();
  });

  test('lier : un écouteur demande une portée, sinon rien n’est attaché', () => {
    const [bouton] = pageEcrite('button');
    let clics = 0;
    leve(() => lier(bouton, { ecouter: { click: () => { clics += 1; } } }), /Hors de toute portée/);
    bouton.dispatchEvent(evenement('click'));
    egal(clics, 0);
  });

  test('lier : les mêmes contrôles que el()', () => {
    const [a, champ, p] = pageEcrite('a', 'input', 'p');
    const exigeant = creerGabarits(undefined, undefined, toutArreter);
    for (const adresse of ADRESSES_REFUSEES) {
      a.setAttribute('href', '#/avant');
      leve(() => exigeant.lier(a, { href: adresse }), /refusée/, adresse);
      a.setAttribute('href', '#/avant');
      lier(a, { href: adresse });
      egal(a.getAttribute('href'), null);
    }
    leve(() => exigeant.lier(champ, { name: 'submit' }), /déjà/);
    egal(lier(champ, { name: 'submit' }).hasAttribute('name'), false);
    leve(() => lier(p, { onclick: 'x' }), /non permis/);
    leve(() => lier(p, { style: 'x' }), /non permis/);
    lier(p, { texte: '<b>gras</b>' });
    egal([p.childNodes.length, p.firstChild.nodeName, p.textContent], [1, '#text', '<b>gras</b>']);
    const strict = creerGabarits({ title: /^a+$/ }, undefined, toutArreter);
    leve(() => strict.lier(p, { title: 'b' }), /refusée/);
    leve(() => strict.lier(p, { lang: 'fr' }), /non permis/);
  });

  test('lier : la page entière se lie aussi, pour un thème ; jamais un script ni un cadre', () => {
    const theme = signal('sombre');
    const { liberer } = portee(() => lier(document.documentElement, { 'data-essai': theme }));
    egal(document.documentElement.getAttribute('data-essai'), 'sombre');
    theme.ecrire(null);
    egal(document.documentElement.hasAttribute('data-essai'), false);
    liberer();
    lier(document.body, {});
    for (const nom of ['script', 'iframe', 'object', 'style', 'link', 'meta', 'base']) {
      leve(() => lier(document.createElement(nom), { title: 'x' }), /Élément non permis/, nom);
    }
  });

  // -------------------------------------------------------------------------------------------------------------
  // ecouter()

  test('ecouter : la fenêtre, le document, une préférence, le temps d’une portée', () => {
    const vus = [];
    const preference = new EventTarget();
    const { liberer } = portee(() => {
      ecouter(window, { online: (e) => vus.push(`fenêtre ${e.type}`) });
      ecouter(document, { online: (e) => vus.push(`document ${e.type}`) });
      ecouter(preference, { change() {
        vus.push(['préférence', this === preference]);
      } });
    });
    const prevenir = () => {
      document.dispatchEvent(evenement('online'));
      preference.dispatchEvent(new Event('change'));
    };
    prevenir();
    egal(vus, ['document online', 'fenêtre online', ['préférence', true]]);
    liberer();
    prevenir();
    egal(vus.length, 3);
    leve(() => ecouter(window, { online: () => {} }), /Hors de toute portée/);
  });

  test('ecouter : réveillé au milieu d’un effet, il ne l’abonne à rien', () => {
    const cible = new EventTarget();
    const [cause, lu] = [signal(0), signal(0)];
    let passages = 0;
    const { liberer } = portee(() => {
      ecouter(cible, { change: () => lu.lire() });
      effet(() => {
        passages += 1;
        cause.lire();
        cible.dispatchEvent(new Event('change'));
      });
    });
    lu.ecrire(1);
    egal([passages, nombreDeLecteurs(lu)], [1, 0]);
    liberer();
  });

  // -------------------------------------------------------------------------------------------------------------
  // La typographie d'un site

  test('la typographie d’un site : sur chaque texte affiché, jamais sur un attribut ni sur ce que la personne tape', () => {
    const fr = creerGabarits(undefined, (texte) => texte.replace(/ (?=[:;?!»])/g, '\u00a0'));
    const quoi = signal('Vraiment ?');
    const [p, champ] = pageEcrite('p', 'input');
    const { valeur, liberer } = portee(() => {
      fr.lier(p, { texte: quoi, title: 'Vraiment ?' });
      fr.lier(champ, { valeur: quoi });
      return fr.el('div', { texte: 'Un ?' }, [' Deux ?', [fr.el('b', { texte: () => 'Trois ?' })], quoi]);
    });
    egal(valeur.textContent, 'Un\u00a0? Deux\u00a0?Trois\u00a0?Vraiment\u00a0?');
    egal([p.textContent, p.getAttribute('title'), champ.value], ['Vraiment\u00a0?', 'Vraiment ?', 'Vraiment ?']);
    quoi.ecrire('Encore ?');
    egal([p.textContent, champ.value], ['Encore\u00a0?', 'Encore ?']);
    egal(el('p', { texte: 'Un ?' }).textContent, 'Un ?', 'le el() du noyau ne touche à rien');
    liberer();
  });

  // -------------------------------------------------------------------------------------------------------------
  // scene()

  /** Une scène et de quoi suivre ses vues : chacune dit quand elle est libérée. */
  function theatre() {
    const conteneur = nouvelAtelier();
    const libere = [];
    const horloge = signal(0);
    const { valeur: montrer, liberer } = portee(() => scene(conteneur));
    const vue = (nom) => {
      nettoyage(() => libere.push(nom));
      return el('p', { texte: () => `${nom} ${horloge.lire()}` });
    };
    return { conteneur, libere, horloge, montrer, liberer, vue };
  }

  test('scene : sans attente, la vue est en place à la ligne suivante, et l’ancienne est libérée', () => {
    const { conteneur, libere, horloge, montrer, liberer, vue } = theatre();
    conteneur.append('Chargement…');
    egal(montrer(() => 'a', vue), true);
    egal([conteneur.textContent, libere], ['a 0', []]);
    egal(montrer(() => 'b', vue), true);
    horloge.ecrire(1);
    egal([conteneur.textContent, libere, nombreDeLecteurs(horloge)], ['b 1', ['a'], 1]);
    // Une vue peut aussi être faite de plusieurs morceaux, ou de rien.
    montrer(() => 'c', (nom) => [vue(nom), ' fin', null]);
    egal([conteneur.textContent, conteneur.childNodes.length], ['c 1 fin', 2]);
    montrer(() => null, () => null);
    egal([conteneur.childNodes.length, libere], [0, ['a', 'b', 'c']]);
    liberer();
  });

  test('scene : l’ancienne vue reste, vivante, tant que la suivante charge', async () => {
    const { conteneur, libere, horloge, montrer, liberer, vue } = theatre();
    montrer(() => 'a', vue);
    const reseau = attente();
    const fini = montrer(() => reseau.promesse, vue);
    horloge.ecrire(1);
    egal([conteneur.textContent, libere], ['a 1', []]);
    reseau.tenir('b');
    egal(await fini, true);
    egal([conteneur.textContent, libere], ['b 1', ['a']]);
    liberer();
  });

  test('scene : seule la dernière demande compte, quel que soit l’ordre d’arrivée, réussie ou ratée', async () => {
    const { conteneur, libere, montrer, liberer, vue } = theatre();
    const [lente, ratee, derniere] = [attente(), attente(), attente()];
    const secours = () => vue('secours');
    const finis = [lente, ratee, derniere].map((a) => montrer(() => a.promesse, vue, secours));
    derniere.tenir('dernière');
    egal(await finis[2], true);
    lente.tenir('lente');
    ratee.rompre(new Error('réseau'));
    egal([await finis[0], await finis[1]], [false, false]);
    egal([conteneur.textContent, libere], ['dernière 0', []]);
    // Sans secours non plus, l'échec d'une demande dépassée n'intéresse plus personne.
    const depassee = attente();
    const oubliee = montrer(() => depassee.promesse, vue);
    montrer(() => 'suite', vue);
    depassee.rompre(new Error('réseau'));
    egal([await oubliee, conteneur.textContent], [false, 'suite 0']);
    liberer();
  });

  test('scene : une erreur va au secours ; sans secours, elle revient à celui qui demande et l’ancienne vue reste', async () => {
    const { conteneur, libere, horloge, montrer, liberer, vue } = theatre();
    const echouer = () => {
      throw new Error('panne');
    };
    const demi = (nom) => {
      vue(nom);
      return echouer();
    };
    montrer(() => 'a', vue);
    leve(() => montrer(echouer, vue), /panne/);
    leve(() => montrer(() => 'b', demi), /panne/);
    egal(await montrer(() => Promise.reject(new Error('panne')), vue).catch((e) => e.message), 'panne');
    horloge.ecrire(1);
    egal([conteneur.textContent, libere, nombreDeLecteurs(horloge)], ['a 1', ['b'], 1], 'la vue ratée n’a rien laissé');
    const secours = (erreur) => vue(`secours ${erreur.message}`);
    for (const [charger, dessiner] of [[echouer, vue], [() => 'c', demi], [() => Promise.reject(new Error('panne')), vue],
      [async () => 'd', demi]]) {
      montrer(() => 'avant', vue);
      egal(await montrer(charger, dessiner, secours), true);
      egal(conteneur.textContent, 'secours panne 1');
    }
    liberer();
  });

  test('scene : une vue qui en demande une autre pendant qu’elle se dessine lui laisse la place', () => {
    const { conteneur, libere, horloge, montrer, liberer, vue } = theatre();
    egal(montrer(() => 'redirige', (nom) => {
      montrer(() => 'arrivée', vue);
      return vue(nom);
    }), false);
    egal([conteneur.textContent, libere, nombreDeLecteurs(horloge)], ['arrivée 0', ['redirige'], 1]);
    liberer();
  });

  test('scene : libérée avec sa portée, elle emporte sa vue, et ce qui charge encore ne s’affiche plus', async () => {
    const { conteneur, libere, horloge, montrer, liberer, vue } = theatre();
    montrer(() => 'a', vue);
    const reseau = attente();
    const fini = montrer(() => reseau.promesse, vue);
    liberer();
    egal([libere, nombreDeLecteurs(horloge)], [['a'], 0]);
    reseau.tenir('b');
    egal([await fini, conteneur.textContent], [false, 'a 0']);
    leve(() => montrer(() => 'c', vue), /déjà libérée/);
    leve(() => scene(conteneur), /Hors de toute portée/);
  });

  test('scene : demandée depuis un effet, elle suit ce que lit le chargement, pas ce que lit le dessin', () => {
    const conteneur = nouvelAtelier();
    const route = signal('a');
    const detail = signal(1);
    let demandes = 0;
    const { liberer } = portee(() => {
      const montrer = scene(conteneur);
      effet(() => {
        demandes += 1;
        montrer(() => route.lire(), (nom) => el('p', { texte: `${nom}${detail.lire()}` }));
      });
    });
    detail.ecrire(2);
    egal([demandes, conteneur.textContent], [1, 'a1']);
    route.ecrire('b');
    egal([demandes, conteneur.textContent], [2, 'b2']);
    liberer();
    vrai(nombreDeLecteurs(route) === 0);
  });
}
