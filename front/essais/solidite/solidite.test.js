// Les essais de solidité (essais/navigateur/solidite.js), joués sans navigateur : le faux DOM lève une erreur à tout puits interdit.
import { test } from 'node:test';

import { creerFauxDom } from '../../outils/faux-dom.js';
import { essaisDeSolidite } from '../navigateur/solidite.js';

let dom = null;

essaisDeSolidite({
  test: (nom, action) => test(nom, () => {
    dom = creerFauxDom();
    const retirer = dom.installer();
    try {
      action();
    } finally {
      retirer();
    }
  }),
  nouvelAtelier: () => dom.document.body.appendChild(dom.document.createElement('div')),
});
