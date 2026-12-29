// Les essais du DOM (essais/commun/), joués sans navigateur : le faux DOM compte les nœuds. Un document neuf par essai,
// pour qu'aucun ne profite de l'autre.
import { test } from 'node:test';

import { creerFauxDom } from '../../outils/faux-dom.js';
import { essaisDuDom } from '../commun/dom.js';
import { essaisDesMessages } from '../commun/messages.js';
import { essaisDeLaPage } from '../commun/page.js';
import { essaisDuSvg } from '../commun/svg.js';

let dom = null;

const banc = {
  test: (nom, action) => test(nom, async () => {
    dom = creerFauxDom();
    const retirer = dom.installer();
    try {
      await action();
    } finally {
      retirer();
    }
  }),
  nouvelAtelier() {
    const atelier = dom.document.createElement('div');
    dom.document.body.append(atelier);
    return atelier;
  },
  compter(action) {
    const { compte } = dom.compter(action);
    return { crees: compte.crees, deplaces: compte.deplacements, retires: compte.retraits };
  },
  evenement: (type) => new dom.Evenement(type),
  sansMoveBefore(action) {
    const avant = dom;
    dom = creerFauxDom({ moveBefore: false });
    const retirer = dom.installer();
    try {
      action();
    } finally {
      retirer();
      dom = avant;
    }
  },
};

for (const essais of [essaisDuDom, essaisDeLaPage, essaisDuSvg, essaisDesMessages]) {
  essais(banc);
}
