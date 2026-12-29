// Essais du guichet des recherches (serveur/guichet.js) : une à la fois, une file courte, une attente et une durée bornées, et un
// débit par client. L'horloge est donnée : rien n'attend pour de vrai plus de quelques millisecondes.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { Guichet, Refus } from '../serveur/guichet.js';

const refus = (statut) => (erreur) => erreur instanceof Refus && erreur.statut === statut && Number.isInteger(erreur.attendre) && erreur.attendre >= 1;
/** Un travail qu'on finit soi-même. */
function travail() {
  let finir;
  const fini = new Promise((resoudre) => {
    finir = resoudre;
  });
  return { fini, finir };
}

test('une seule recherche à la fois, dans l’ordre d’arrivée ; au-delà de la file, un refus immédiat', async () => {
  const guichet = new Guichet({ file: 2 });
  const [premier, vus] = [travail(), []];
  let enCours = 0;
  const faire = (nom, attendre = Promise.resolve()) => guichet.passer(async () => {
    enCours += 1;
    assert.equal(enCours, 1);
    vus.push(nom);
    await attendre;
    enCours -= 1;
    return nom;
  });
  const [a, b, c] = [faire('a', premier.fini), faire('b'), faire('c')];
  await assert.rejects(faire('d'), refus(429));
  premier.finir();
  assert.deepEqual(await Promise.all([a, b, c]), ['a', 'b', 'c']);
  assert.deepEqual(vus, ['a', 'b', 'c']);
  assert.equal(await faire('e'), 'e', 'la file se vide : le guichet rouvre');
});

test('l’attente dans la file est bornée, et la durée d’une recherche aussi ; la place se libère dans les deux cas', async () => {
  const guichet = new Guichet({ attenteMax: 20, dureeMax: 60 });
  const sansFin = guichet.passer(() => new Promise(() => {}));
  await Promise.all([assert.rejects(guichet.passer(async () => 'jamais'), refus(429)), assert.rejects(sansFin, refus(503))]);
  assert.equal(await guichet.passer(async () => 'après'), 'après');
});

test('une recherche qui échoue libère sa place ; celle d’un client parti ne se fait pas', async () => {
  const guichet = new Guichet();
  const tombe = guichet.passer(async () => {
    throw new RangeError('cassé');
  });
  let faite = false;
  const partie = guichet.passer(async () => {
    faite = true;
  }, () => false);
  await assert.rejects(tombe, RangeError);
  assert.equal(await partie, null);
  assert.equal(faite, false);
});

test('le débit par client : une réserve, qui se remplit avec le temps ; chacun la sienne', () => {
  let instant = 0;
  const guichet = new Guichet({ debits: { recherche: { reserve: 3, parSeconde: 2 }, lecture: { reserve: 5, parSeconde: 5 } }, horloge: () => instant });
  const compter = (client, sorte = 'recherche') => {
    try {
      guichet.compter(client, sorte);
      return 0;
    } catch (erreur) {
      assert.ok(refus(429)(erreur));
      return erreur.attendre;
    }
  };
  assert.deepEqual([1, 2, 3, 4].map(() => compter('a')), [0, 0, 0, 1]);
  assert.equal(compter('a', 'lecture'), 0, 'des recherches en trop n’empêchent pas de lire une fiche');
  assert.equal(compter('b'), 0);
  instant = 400;
  assert.equal(compter('a'), 1);
  instant = 1000;
  assert.deepEqual([1, 2, 3].map(() => compter('a')), [0, 0, 1]);
  instant = 1e9;
  assert.deepEqual([1, 2, 3, 4].map(() => compter('a')), [0, 0, 0, 1], 'la réserve ne déborde pas');
});

test('les clients retenus sont comptés : mille adresses n’emplissent pas la mémoire', () => {
  const guichet = new Guichet({ clientsMax: 50 });
  for (let i = 0; i < 1000; i += 1) {
    guichet.compter(`client ${i}`, 'recherche');
  }
  assert.ok(guichet.clients <= 50);
});
