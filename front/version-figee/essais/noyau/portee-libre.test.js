// Une vue qu'on remplace sans libérer sa portée : c'est ce qui arrive quand une seule partie d'une page devient vivante, le reste
// gardant son code d'avant. Permis si tout ce qu'elle suit est né avec elle : plus rien ne la tient, elle s'en va. Si elle suit un
// signal qui dure, c'est lui qui la tient : il lui faut une portée qu'on libère, ou scene().
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { el, liste, portee, si, signal } from '../../noyau/noyau.js';
import { creerFauxDom } from '../../outils/faux-dom.js';
import { encoreLa } from '../../outils/ramasser.js';

const theme = signal('sombre');
const LIGNES = Array.from({ length: 43 }, (_, id) => ({ id, mention: id % 2 === 0 ? 'mention' : null }));

/** Pose une vue vivante à la place de la précédente, s'en sert, et rend de quoi savoir si elle est encore en mémoire. */
function poserUneVue(classe) {
  const montrees = signal(LIGNES);
  const { valeur: grille } = portee(() => el('ul', { classe }, liste(montrees, {
    cle: (ligne) => ligne.id,
    rendre: (ligne) => el('li', {}, si(() => ligne.lire().mention, () => el('span', { texte: () => ligne.lire().mention }))),
    reserve: Infinity,
  })));
  document.body.replaceChildren(grille);
  montrees.ecrire(LIGNES.slice(0, 5));
  montrees.ecrire([...LIGNES].reverse());
  return [new WeakRef(montrees), new WeakRef(grille), new WeakRef(grille.children[7])];
}

async function restentDeVingtVues(classe) {
  const retirer = creerFauxDom().installer();
  try {
    const references = Array.from({ length: 20 }, () => poserUneVue(classe)).flat();
    document.body.replaceChildren();
    return [await encoreLa(references), references.length];
  } finally {
    retirer();
  }
}

test('une vue qui ne suit que des signaux nés avec elle s’en va, même si personne ne libère sa portée', async () => {
  assert.deepEqual(await restentDeVingtVues('grille'), [0, 60]);
});

test('le témoin : une vue qui suit un signal plus durable qu’elle reste tout entière en mémoire', async () => {
  assert.deepEqual(await restentDeVingtVues(() => theme.lire()), [60, 60]);
});
