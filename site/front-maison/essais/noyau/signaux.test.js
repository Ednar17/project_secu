// Essais des signaux (noyau/signaux.js), un comportement à la fois. Les essais par tirage au sort, sur des graphes
// quelconques, sont dans signaux-proprietes.test.js.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  derive, effet, lot, nettoyage, nombreDeLecteurs, portee, sansSuivre, signal,
} from '../../noyau/signaux.js';
import { encoreLa } from '../../outils/ramasser.js';

/** Joue une action dans une portée, puis libère tout : aucun effet d'un essai ne survit à l'essai. */
function dansUnePortee(action) {
  const { valeur, liberer } = portee(action);
  liberer();
  return valeur;
}

// ---------------------------------------------------------------------------------------------------------------
// Signaux

test('un signal se lit, s’écrit et se modifie', () => {
  const s = signal(1);
  assert.equal(s.lire(), 1);
  s.ecrire(2);
  assert.equal(s.lire(), 2);
  s.modifier((n) => n + 10);
  assert.equal(s.lire(), 12);
  assert.equal(s.regarder(), 12);
});

test('écrire la même valeur ne prévient personne, NaN compris', () => {
  dansUnePortee(() => {
    const s = signal(NaN);
    let passages = 0;
    effet(() => {
      s.lire();
      passages += 1;
    });
    s.ecrire(NaN);
    assert.equal(passages, 1);
    s.ecrire(0);
    s.ecrire(0);
    assert.equal(passages, 2);
  });
});

test('un signal peut avoir sa propre comparaison', () => {
  dansUnePortee(() => {
    const point = signal({ x: 1 }, { egal: (a, b) => a.x === b.x });
    let passages = 0;
    effet(() => {
      point.lire();
      passages += 1;
    });
    point.ecrire({ x: 1 });
    assert.equal(passages, 1);
    point.ecrire({ x: 2 });
    assert.equal(passages, 2);
  });
});

test('regarder et modifier n’abonnent pas', () => {
  dansUnePortee(() => {
    const s = signal(1);
    const t = signal(1);
    let passages = 0;
    effet(() => {
      s.regarder();
      t.modifier((n) => n);
      passages += 1;
    });
    s.ecrire(2);
    t.ecrire(2);
    assert.equal(passages, 1);
  });
});

// ---------------------------------------------------------------------------------------------------------------
// Dérivés

test('un dérivé ne calcule qu’à la première lecture, puis garde son résultat', () => {
  const a = signal(2);
  let calculs = 0;
  const double = derive(() => {
    calculs += 1;
    return a.lire() * 2;
  });
  assert.equal(calculs, 0);
  assert.equal(double.lire(), 4);
  assert.equal(double.lire(), 4);
  assert.equal(calculs, 1);
  a.ecrire(3);
  assert.equal(calculs, 1, 'écrire ne calcule rien : le calcul attend la lecture');
  assert.equal(double.regarder(), 6);
  assert.equal(calculs, 2);
});

test('un dérivé non lu par un effet ne s’abonne à rien', () => {
  const a = signal(1);
  const double = derive(() => a.lire() * 2);
  assert.equal(double.lire(), 2);
  assert.equal(nombreDeLecteurs(a), 0);
  a.ecrire(5);
  assert.equal(double.lire(), 10);
  assert.equal(nombreDeLecteurs(a), 0);
});

test('un dérivé s’abonne avec son premier lecteur et se désabonne avec le dernier', () => {
  const a = signal(1);
  const double = derive(() => a.lire() * 2);
  const vus = [];
  const { liberer } = portee(() => {
    effet(() => vus.push(double.lire()));
    effet(() => vus.push(-double.lire()));
  });
  assert.equal(nombreDeLecteurs(a), 1);
  assert.equal(nombreDeLecteurs(double), 2);
  a.ecrire(2);
  assert.deepEqual(vus, [2, -2, 4, -4]);
  liberer();
  assert.equal(nombreDeLecteurs(double), 0);
  assert.equal(nombreDeLecteurs(a), 0);
  a.ecrire(3);
  assert.deepEqual(vus, [2, -2, 4, -4]);
  assert.equal(double.lire(), 6, 'seul, il se recalcule encore quand on le lit');
});

test('le losange : une seule remise à jour, jamais d’état intermédiaire', () => {
  dansUnePortee(() => {
    const a = signal(1);
    let calculsDuBas = 0;
    const gauche = derive(() => a.lire() + 1);
    const droite = derive(() => a.lire() * 10);
    const bas = derive(() => {
      calculsDuBas += 1;
      return `${gauche.lire()}/${droite.lire()}`;
    });
    const vus = [];
    effet(() => vus.push(bas.lire()));
    a.ecrire(2);
    a.ecrire(3);
    assert.deepEqual(vus, ['2/10', '3/20', '4/30']);
    assert.equal(calculsDuBas, 3);
  });
});

test('un dérivé dont le résultat n’a pas changé arrête la propagation', () => {
  dansUnePortee(() => {
    const n = signal(1);
    const pair = derive(() => n.lire() % 2 === 0);
    let calculsDuTexte = 0;
    const texte = derive(() => {
      calculsDuTexte += 1;
      return pair.lire() ? 'pair' : 'impair';
    });
    let passages = 0;
    effet(() => {
      texte.lire();
      passages += 1;
    });
    n.ecrire(3);
    n.ecrire(5);
    assert.equal(calculsDuTexte, 1);
    assert.equal(passages, 1);
    n.ecrire(6);
    assert.equal(calculsDuTexte, 2);
    assert.equal(passages, 2);
  });
});

test('les dépendances suivent la branche vraiment lue', () => {
  dansUnePortee(() => {
    const choix = signal(true);
    const a = signal('a');
    const b = signal('b');
    let passages = 0;
    effet(() => {
      passages += 1;
      return choix.lire() ? a.lire() : b.lire();
    });
    b.ecrire('b2');
    assert.equal(passages, 1);
    assert.equal(nombreDeLecteurs(b), 0);
    choix.ecrire(false);
    assert.equal(passages, 2);
    assert.equal(nombreDeLecteurs(a), 0);
    a.ecrire('a2');
    assert.equal(passages, 2);
    b.ecrire('b3');
    assert.equal(passages, 3);
  });
});

test('les sources sont vérifiées dans l’ordre de lecture : une branche morte n’est pas recalculée', () => {
  dansUnePortee(() => {
    const personne = signal({ nom: 'Ada' });
    const presente = derive(() => personne.lire() !== null);
    let calculsDuNom = 0;
    const nom = derive(() => {
      calculsDuNom += 1;
      return personne.lire().nom;
    });
    const vus = [];
    effet(() => vus.push(presente.lire() ? nom.lire() : 'personne'));
    personne.ecrire(null);
    assert.deepEqual(vus, ['Ada', 'personne']);
    assert.equal(calculsDuNom, 1, 'le nom d’une personne absente n’est jamais calculé');
  });
});

test('un dérivé en erreur garde son erreur, la redonne à chaque lecture, et guérit', () => {
  const n = signal(0);
  let calculs = 0;
  const inverse = derive(() => {
    calculs += 1;
    if (n.lire() === 0) {
      throw new RangeError('division par zéro');
    }
    return 1 / n.lire();
  });
  assert.throws(() => inverse.lire(), RangeError);
  assert.throws(() => inverse.lire(), RangeError);
  assert.equal(calculs, 1);
  n.ecrire(4);
  assert.equal(inverse.lire(), 0.25);
  assert.equal(calculs, 2);
});

test('un dérivé qui se lit lui-même est refusé, puis guérit quand la boucle s’ouvre', () => {
  const boucle = signal(true);
  const a = derive(() => (boucle.lire() ? b.lire() + 1 : 1));
  const b = derive(() => a.lire() + 1);
  assert.throws(() => a.lire(), /boucle/i);
  assert.throws(() => b.lire(), /boucle/i);
  boucle.ecrire(false);
  assert.equal(b.lire(), 2);
  assert.equal(a.lire(), 1);
});

test('un dérivé calcule, il n’agit pas : ni écriture, ni effet, ni nettoyage, ni portée', () => {
  const s = signal(1);
  const interdits = {
    ecriture: () => s.ecrire(2),
    'écriture cachée par sansSuivre': () => sansSuivre(() => s.ecrire(2)),
    effet: () => effet(() => {}),
    nettoyage: () => nettoyage(() => {}),
    portee: () => portee(() => {}),
  };
  dansUnePortee(() => {
    for (const [nom, interdit] of Object.entries(interdits)) {
      assert.throws(() => derive(interdit).lire(), /dans un dérivé/, nom);
    }
  });
  assert.equal(s.lire(), 1);
});

test('une comparaison qui échoue : c’est l’erreur du dérivé, et il guérit', () => {
  dansUnePortee(() => {
    const fiche = signal({ id: 1 });
    const courante = derive(() => fiche.lire(), { egal: (a, b) => a.id === b.id });
    const vus = [];
    effet(() => vus.push(courante.lire()?.id));
    assert.throws(() => fiche.ecrire(null), /null/);
    assert.throws(() => courante.lire(), /null/, 'l’ancienne valeur ne passe pas pour la bonne');
    fiche.ecrire({ id: 2 });
    assert.equal(courante.lire().id, 2);
    assert.deepEqual(vus, [1, 2]);
  });
});

test('la comparaison propre à un dérivé', () => {
  dansUnePortee(() => {
    const n = signal(1);
    const parite = derive(() => ({ reste: n.lire() % 2 }), { egal: (a, b) => a.reste === b.reste });
    let passages = 0;
    effet(() => {
      parite.lire();
      passages += 1;
    });
    n.ecrire(3);
    assert.equal(passages, 1);
    n.ecrire(4);
    assert.equal(passages, 2);
  });
});

// ---------------------------------------------------------------------------------------------------------------
// Effets

test('un effet joue tout de suite, puis après chaque changement, jusqu’à son arrêt', () => {
  dansUnePortee(() => {
    const s = signal('a');
    const vus = [];
    const arreter = effet(() => vus.push(s.lire()));
    assert.deepEqual(vus, ['a']);
    s.ecrire('b');
    assert.deepEqual(vus, ['a', 'b']);
    arreter();
    arreter();
    s.ecrire('c');
    assert.deepEqual(vus, ['a', 'b']);
    assert.equal(nombreDeLecteurs(s), 0);
  });
});

test('un effet sans propriétaire est refusé : rien ne pourrait plus l’arrêter', () => {
  assert.throws(() => effet(() => {}), /portée/);
  assert.throws(() => nettoyage(() => {}), /portée/);
});

test('les nettoyages passent avant chaque reprise et à l’arrêt, du dernier au premier', () => {
  const s = signal(1);
  const vus = [];
  const { liberer } = portee(() => {
    effet(() => {
      const n = s.lire();
      vus.push(`joue ${n}`);
      nettoyage(() => vus.push(`range ${n} (premier)`));
      nettoyage(() => vus.push(`range ${n} (second)`));
    });
  });
  s.ecrire(2);
  liberer();
  assert.deepEqual(vus, ['joue 1', 'range 1 (second)', 'range 1 (premier)', 'joue 2', 'range 2 (second)',
    'range 2 (premier)']);
});

test('un nettoyage qui lit un signal n’abonne personne', () => {
  dansUnePortee(() => {
    const s = signal(1);
    const autre = signal(1);
    let passages = 0;
    effet(() => {
      s.lire();
      passages += 1;
      nettoyage(() => autre.lire());
    });
    s.ecrire(2);
    assert.equal(passages, 2);
    autre.ecrire(2);
    assert.equal(passages, 2);
  });
});

test('un effet né dans un effet disparaît quand son parent recommence', () => {
  dansUnePortee(() => {
    const parent = signal(1);
    const enfant = signal(1);
    const vus = [];
    effet(() => {
      const p = parent.lire();
      effet(() => vus.push(`${p}.${enfant.lire()}`));
    });
    enfant.ecrire(2);
    parent.ecrire(2);
    enfant.ecrire(3);
    assert.deepEqual(vus, ['1.1', '1.2', '2.2', '2.3']);
    assert.equal(nombreDeLecteurs(enfant), 1);
  });
});

test('le parent passe avant l’enfant : pas d’effet mort-vivant', () => {
  dansUnePortee(() => {
    const choisi = signal({ nom: 'Ada' });
    const vus = [];
    // L'enfant s'abonne avant son parent : sans ordre, il lirait `null.nom`.
    effet(() => {
      const present = derive(() => choisi.lire() !== null);
      if (sansSuivre(() => present.lire())) {
        effet(() => vus.push(choisi.lire().nom));
      }
      present.lire();
    });
    choisi.ecrire(null);
    assert.deepEqual(vus, ['Ada']);
    choisi.ecrire({ nom: 'Grace' });
    assert.deepEqual(vus, ['Ada', 'Grace']);
  });
});

test('le parent passe avant l’enfant, même prévenu en cours de route par un autre effet', () => {
  dansUnePortee(() => {
    const depart = signal(0);
    const choisi = signal({ nom: 'Ada' });
    const vus = [];
    effet(() => {
      if (depart.lire() === 1) {
        choisi.ecrire(null);
      }
    });
    effet(() => {
      if (choisi.lire() !== null) {
        effet(() => vus.push(`${depart.lire()} ${choisi.lire().nom}`));
      }
    });
    depart.ecrire(1);
    assert.deepEqual(vus, ['0 Ada']);
  });
});

test('un effet qui s’écrit à lui-même se stabilise, ou s’arrête sur une erreur claire', () => {
  dansUnePortee(() => {
    const n = signal(0);
    effet(() => {
      if (n.lire() < 5) {
        n.ecrire(n.lire() + 1);
      }
    });
    assert.equal(n.lire(), 5);
    const m = signal(0);
    assert.throws(() => effet(() => m.ecrire(m.lire() + 1)), /sans fin/);
    // Le reste du monde n'est pas bloqué.
    let vu = null;
    effet(() => {
      vu = n.lire();
    });
    n.ecrire(9);
    assert.equal(vu, 9);
  });
});

test('un effet en erreur n’empêche pas les autres ; l’erreur revient à celui qui a écrit', () => {
  dansUnePortee(() => {
    const s = signal(1);
    const vus = [];
    effet(() => {
      if (s.lire() === 2) {
        throw new Error('premier');
      }
    });
    effet(() => vus.push(s.lire()));
    assert.throws(() => s.ecrire(2), /premier/);
    assert.deepEqual(vus, [1, 2]);
    assert.equal(s.lire(), 2);
    // L'effet tombé en erreur reste abonné : il repart au changement suivant.
    s.ecrire(3);
    assert.throws(() => s.ecrire(2), /premier/);
  });
});

test('plusieurs effets en erreur : toutes les erreurs reviennent ensemble', () => {
  dansUnePortee(() => {
    const s = signal(1);
    for (const nom of ['un', 'deux']) {
      effet(() => {
        if (s.lire() === 2) {
          throw new Error(nom);
        }
      });
    }
    assert.throws(() => s.ecrire(2), (e) => e instanceof AggregateError
      && e.errors.map((x) => x.message).join() === 'un,deux');
  });
});

test('un effet qui échoue dès sa naissance est retiré, et l’erreur revient à celui qui le crée', () => {
  dansUnePortee(() => {
    const s = signal(1);
    let ranges = 0;
    assert.throws(() => effet(() => {
      nettoyage(() => {
        ranges += 1;
      });
      s.lire();
      throw new Error('raté');
    }), /raté/);
    assert.equal(ranges, 1);
    assert.equal(nombreDeLecteurs(s), 0);
  });
});

// ---------------------------------------------------------------------------------------------------------------
// Lots

test('un lot regroupe les écritures : un seul passage, avec les dernières valeurs', () => {
  dansUnePortee(() => {
    const prenom = signal('Ada');
    const nom = signal('Lovelace');
    const vus = [];
    effet(() => vus.push(`${prenom.lire()} ${nom.lire()}`));
    const rendu = lot(() => {
      prenom.ecrire('Grace');
      lot(() => nom.ecrire('Hopper'));
      assert.deepEqual(vus, ['Ada Lovelace'], 'rien ne joue avant la fin du lot');
      return 'fini';
    });
    assert.equal(rendu, 'fini');
    assert.deepEqual(vus, ['Ada Lovelace', 'Grace Hopper']);
  });
});

test('limite connue : un aller-retour dans un lot fait repasser l’effet pour rien, avec la bonne valeur', () => {
  dansUnePortee(() => {
    const s = signal(5);
    const vus = [];
    effet(() => vus.push(s.lire()));
    lot(() => {
      s.ecrire(2);
      s.ecrire(5);
    });
    assert.deepEqual(vus, [5, 5]);
  });
});

test('dans un lot, un dérivé lu donne déjà la nouvelle valeur', () => {
  dansUnePortee(() => {
    const a = signal(1);
    const double = derive(() => a.lire() * 2);
    effet(() => double.lire());
    lot(() => {
      a.ecrire(5);
      assert.equal(double.lire(), 10);
    });
  });
});

test('un lot qui échoue rejoue quand même les effets de ce qu’il a écrit', () => {
  dansUnePortee(() => {
    const s = signal(1);
    const vus = [];
    effet(() => vus.push(s.lire()));
    assert.throws(() => lot(() => {
      s.ecrire(2);
      throw new Error('coupure');
    }), /coupure/);
    assert.deepEqual(vus, [1, 2]);
    s.ecrire(3);
    assert.deepEqual(vus, [1, 2, 3]);
  });
});

// ---------------------------------------------------------------------------------------------------------------
// Lire sans suivre, portées

test('sansSuivre lit sans abonner, et rend ce que rend l’action', () => {
  dansUnePortee(() => {
    const a = signal(1);
    const b = signal(1);
    let passages = 0;
    effet(() => {
      a.lire();
      assert.equal(sansSuivre(() => b.lire()), b.regarder());
      passages += 1;
    });
    b.ecrire(2);
    assert.equal(passages, 1);
    a.ecrire(2);
    assert.equal(passages, 2);
  });
});

test('libérer une portée arrête ses effets et range tout, du dernier au premier, une seule fois', () => {
  const s = signal(1);
  const vus = [];
  const { valeur, liberer } = portee(() => {
    nettoyage(() => vus.push('range la portée'));
    effet(() => {
      s.lire();
      nettoyage(() => vus.push('range l’effet'));
    });
    portee(() => nettoyage(() => vus.push('range la portée du dedans')));
    return 'rendu';
  });
  assert.equal(valeur, 'rendu');
  liberer();
  liberer();
  assert.deepEqual(vus, ['range la portée du dedans', 'range l’effet', 'range la portée']);
  assert.equal(nombreDeLecteurs(s), 0);
});

test('une portée libérée avant son parent n’y laisse pas de trace', () => {
  const vus = [];
  const { liberer } = portee(() => {
    const dedans = portee(() => nettoyage(() => vus.push('dedans')));
    dedans.liberer();
    assert.deepEqual(vus, ['dedans']);
  });
  liberer();
  assert.deepEqual(vus, ['dedans']);
});

test('un nettoyage en erreur n’empêche pas les suivants', () => {
  const vus = [];
  const { liberer } = portee(() => {
    nettoyage(() => vus.push('premier'));
    nettoyage(() => {
      throw new Error('nettoyage raté');
    });
    nettoyage(() => vus.push('dernier'));
  });
  assert.throws(liberer, /nettoyage raté/);
  assert.deepEqual(vus, ['dernier', 'premier']);
});

test('une portée dont l’action échoue libère ce qu’elle avait déjà créé', () => {
  const s = signal(1);
  let passages = 0;
  assert.throws(() => portee(() => {
    effet(() => {
      s.lire();
      passages += 1;
    });
    throw new Error('à moitié');
  }), /à moitié/);
  s.ecrire(2);
  assert.equal(passages, 1);
  assert.equal(nombreDeLecteurs(s), 0);
});

test('une écriture faite par un effet après avoir lu un dérivé ne se perd pas', () => {
  dansUnePortee(() => {
    // L'effet lit le dérivé, puis change sa source : il doit repasser, sinon il garderait une valeur périmée.
    const a = signal(1);
    const double = derive(() => a.lire() * 2);
    const vus = [];
    effet(() => {
      vus.push(double.lire());
      if (a.regarder() === 1) {
        a.ecrire(2);
      }
    });
    assert.deepEqual(vus, [2, 4]);
  });
});

test('un effet qui lit, écrit puis relit le même signal repasse : ce qu’il avait lu en premier est périmé', () => {
  dansUnePortee(() => {
    const s = signal(1);
    const premieresLectures = [];
    effet(() => {
      premieresLectures.push(s.lire());
      s.ecrire(2);
      s.lire();
    });
    assert.deepEqual(premieresLectures, [1, 2]);
  });
});

test('un effet averti en cours de vague reprend sa place : le parent toujours avant l’enfant', () => {
  dansUnePortee(() => {
    const depart = signal(0);
    const choisi = signal({ nom: 'Ada' });
    const vus = [];
    effet(() => {
      if (depart.lire() === 1) {
        choisi.ecrire(null);
      }
    });
    effet(() => {
      if (choisi.lire() !== null) {
        effet(() => vus.push(choisi.lire().nom));
      }
    });
    depart.ecrire(1);
    assert.deepEqual(vus, ['Ada']);
  });
});

test('libérer une portée depuis un effet : ses nettoyages n’abonnent pas l’effet et ne peuvent rien créer', () => {
  dansUnePortee(() => {
    const s = signal(1);
    const autre = signal(1);
    let passages = 0;
    effet(() => {
      s.lire();
      passages += 1;
      portee(() => nettoyage(() => autre.lire())).liberer();
      assert.throws(portee(() => nettoyage(() => effet(() => {}))).liberer, /portée/);
    });
    assert.equal(nombreDeLecteurs(autre), 0);
    s.ecrire(2);
    assert.equal(passages, 2);
  });
});

test('un effet qui s’arrête lui-même en jouant ne garde ni abonnement ni enfant', () => {
  dansUnePortee(() => {
    const s = signal(1);
    const nouveau = signal(1);
    const vus = [];
    const arreter = effet(() => {
      if (s.lire() === 2) {
        effet(() => vus.push(nouveau.lire()));
        nouveau.lire();
        arreter();
      }
    });
    s.ecrire(2);
    assert.equal(nombreDeLecteurs(s), 0);
    assert.equal(nombreDeLecteurs(nouveau), 0);
    nouveau.ecrire(2);
    assert.deepEqual(vus, [1]);
  });
});

test('rien ne naît dans une portée déjà libérée : personne ne pourrait plus l’arrêter', () => {
  const s = signal(1);
  for (const [nom, naissance] of Object.entries({
    effet: () => effet(() => s.lire()), portee: () => portee(() => effet(() => s.lire())), nettoyage: () => nettoyage(() => {}),
  })) {
    const depart = signal(false);
    const vue = portee(() => {
      effet(() => {
        if (depart.lire()) {
          // Deux étages : la portée du dedans meurt avec la vue, pendant qu'elle dessine.
          portee(() => {
            vue.liberer();
            naissance();
          });
        }
      });
    });
    assert.throws(() => depart.ecrire(true), /libérée/, nom);
    assert.equal(nombreDeLecteurs(s), 0, nom);
  }
});

test('ce que lit l’action d’une portée n’abonne pas l’effet qui l’ouvre', () => {
  dansUnePortee(() => {
    const s = signal(1);
    let passages = 0;
    effet(() => {
      passages += 1;
      portee(() => s.lire());
    });
    s.ecrire(2);
    assert.equal(passages, 1);
  });
});

// ---------------------------------------------------------------------------------------------------------------
// Mémoire : ce qui est fini doit pouvoir être ramassé

test('mémoire : une portée libérée n’est plus retenue par son parent', async () => {
  const references = [];
  const { liberer } = portee(() => {
    for (let i = 0; i < 100; i += 1) {
      const lourd = { rang: i };
      references.push(new WeakRef(lourd));
      portee(() => nettoyage(() => lourd.rang)).liberer();
    }
  });
  assert.equal(await encoreLa(references), 0);
  liberer();
});

test('mémoire : un effet arrêté n’est plus retenu par ce qu’il lisait', async () => {
  const s = signal(1);
  const references = [];
  const { liberer } = portee(() => {
    for (let i = 0; i < 100; i += 1) {
      const lourd = { rang: i };
      references.push(new WeakRef(lourd));
      effet(() => s.lire() + lourd.rang)();
    }
  });
  assert.equal(await encoreLa(references), 0);
  assert.equal(s.regarder(), 1);
  liberer();
});

test('mémoire : un dérivé oublié n’est pas retenu par sa source, même après avoir été suivi', async () => {
  const s = signal(1);
  const references = [];
  for (let i = 0; i < 100; i += 1) {
    const lourd = { rang: i };
    references.push(new WeakRef(lourd));
    const d = derive(() => s.lire() + lourd.rang);
    d.lire();
    if (i % 2 === 0) {
      dansUnePortee(() => effet(() => d.lire()));
    }
  }
  s.ecrire(2);
  assert.equal(await encoreLa(references), 0);
});
