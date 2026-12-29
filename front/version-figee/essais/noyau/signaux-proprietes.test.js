// Les signaux sur des graphes tirés au sort, contre un oracle naïf : l'oracle ne garde rien, il recalcule tout depuis
// les signaux à chaque question. Il est lent et évident ; le noyau est rapide et subtil ; ils doivent être d'accord.
//
// Ce qui est vérifié après chaque geste (écriture, lot, arrêt ou naissance d'un effet, lecture directe) :
//   1. tout ce qu'un effet lit est juste au moment où il le lit (jamais d'état intermédiaire) ;
//   2. après le geste, chaque effet vivant a vu la dernière valeur ;
//   3. rien ne travaille pour rien : un dérivé calcule au plus une fois par geste, un effet passe au plus une fois,
//      et seulement si une valeur qu'il avait lue a changé. Deux exceptions connues, où il peut repasser pour rien
//      (jamais avec une valeur fausse) : une erreur levée de nouveau compte comme un changement, et un signal qui fait
//      un aller-retour dans un même lot (5, puis 2, puis 5) aussi ;
//   4. une fois tout libéré, plus personne n'est abonné à rien.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { derive, effet, lot, nombreDeLecteurs, portee, signal } from '../../noyau/signaux.js';
import { creerHasard } from '../commun/hasard.js';

const GRAINES = 400;
const GESTES = 40;

/** Une valeur ou une erreur, sous une forme comparable. */
function essayer(lecture) {
  try {
    return `valeur ${lecture()}`;
  } catch (erreur) {
    return `erreur ${erreur.message}`;
  }
}

/**
 * Un graphe : des signaux entiers, puis des dérivés qui ne lisent que ce qui les précède. Un dérivé lit d'abord un
 * aiguillage ; selon sa parité il lit une liste ou une autre (dépendances changeantes), réduit la somme modulo un
 * petit nombre (beaucoup de résultats égaux, donc des propagations à arrêter), et lève parfois une erreur.
 */
function tirerUnGraphe(h) {
  const noeuds = [];
  const nombreDeSignaux = h.entier(1, 5);
  for (let i = 0; i < nombreDeSignaux; i += 1) {
    noeuds.push({ sorte: 'signal', nom: `s${i}`, case: signal(h.entier(0, 5)) });
  }
  const nombreDeDerives = h.entier(1, 12);
  for (let i = 0; i < nombreDeDerives; i += 1) {
    const avant = noeuds.slice();
    const tirer = () => Array.from({ length: h.entier(0, 3) }, () => h.choisir(avant));
    const n = {
      sorte: 'derive', nom: `d${i}`, aiguillage: h.choisir(avant), pair: tirer(), impair: tirer(),
      modulo: h.entier(2, 7), piege: h.chance(0.25) ? h.entier(0, 6) : null, calculs: 0, lus: [],
    };
    n.formule = (lire) => {
      const premier = lire(n.aiguillage);
      const total = (premier % 2 === 0 ? n.pair : n.impair).reduce((somme, autre) => somme + lire(autre), premier);
      if (total === n.piege) {
        throw new Error(`piège ${n.nom}`);
      }
      return total % n.modulo;
    };
    n.case = derive(() => {
      n.calculs += 1;
      n.lus = [];
      return n.formule((autre) => {
        // Noté avant de lire : une lecture qui lève compte aussi.
        n.lus.push([autre, essayer(() => autre.case.regarder())]);
        return autre.case.lire();
      });
    });
    noeuds.push(n);
  }
  return noeuds;
}

/** L'oracle : la valeur vraie de chaque nœud, recalculée depuis les signaux (gardée le temps d'une seule question). */
function oracle() {
  const connues = new Map();
  const vrai = (n) => {
    if (!connues.has(n)) {
      connues.set(n, essayer(() => (n.sorte === 'signal' ? n.case.regarder() : n.formule((autre) => {
        const r = vrai(autre);
        if (r.startsWith('erreur ')) {
          throw new Error(r.slice(7));
        }
        return Number(r.slice(7));
      }))));
    }
    return connues.get(n);
  };
  return vrai;
}

function jouerUnePartie(graine) {
  const h = creerHasard(graine);
  const noeuds = tirerUnGraphe(h);
  const signaux = noeuds.filter((n) => n.sorte === 'signal');
  const derives = noeuds.filter((n) => n.sorte === 'derive');
  const effets = new Set();
  // Vrai pendant un lot qui écrit plusieurs fois le même signal : un aller-retour y est possible.
  let allerRetourPossible = false;

  const { liberer } = portee(() => {
    const creerUnEffet = () => {
      const e = { lit: Array.from({ length: h.entier(1, 4) }, () => h.choisir(noeuds)), passages: 0, vus: null };
      e.arreter = effet(() => {
        const vrai = oracle();
        const vus = e.lit.map((n) => {
          const vu = essayer(() => n.case.lire());
          assert.equal(vu, vrai(n), `état intermédiaire vu par un effet (${n.nom})`);
          return vu;
        });
        if (e.vus !== null && !allerRetourPossible && !vus.some((vu) => vu.startsWith('erreur '))) {
          assert.notDeepEqual(vus, e.vus, 'un effet est repassé alors que rien de ce qu’il lit n’a changé');
        }
        e.vus = vus;
        e.passages += 1;
      });
      effets.add(e);
    };

    const verifier = (quoi) => {
      const vrai = oracle();
      for (const e of effets) {
        assert.deepEqual(e.vus, e.lit.map(vrai), `${quoi} : un effet n’a pas vu la dernière valeur`);
        assert.ok(e.passages <= 1, `${quoi} : un effet est passé ${e.passages} fois`);
        e.passages = 0;
      }
      for (const d of derives) {
        assert.ok(d.calculs <= 1, `${quoi} : ${d.nom} a calculé ${d.calculs} fois`);
        d.calculs = 0;
        d.lusAvant = d.lus;
      }
    };

    const gestes = {
      ecrire: () => h.choisir(signaux).case.ecrire(h.entier(0, 5)),
      lot: () => {
        const ecrits = Array.from({ length: h.entier(1, 4) }, () => h.choisir(signaux));
        allerRetourPossible = new Set(ecrits).size < ecrits.length;
        lot(() => {
          for (const s of ecrits) {
            s.case.ecrire(h.entier(0, 5));
          }
        });
        allerRetourPossible = false;
      },
      lire: () => {
        const n = h.choisir(noeuds);
        assert.equal(essayer(() => n.case.lire()), oracle()(n), `lecture directe de ${n.nom}`);
      },
      naitre: () => {
        creerUnEffet();
      },
      arreter: () => {
        if (effets.size > 0) {
          const e = h.choisir([...effets]);
          e.arreter();
          effets.delete(e);
        }
      },
    };
    const noms = ['ecrire', 'ecrire', 'ecrire', 'lot', 'lot', 'lire', 'naitre', 'arreter'];
    creerUnEffet();
    verifier('naissance');
    for (let i = 0; i < GESTES; i += 1) {
      const nom = h.choisir(noms);
      gestes[nom]();
      verifier(nom);
    }
  });
  liberer();
  for (const n of noeuds) {
    assert.equal(nombreDeLecteurs(n.case), 0, `${n.nom} garde des abonnés après la libération`);
  }
}

test(`${GRAINES} graphes tirés au sort, ${GESTES} gestes chacun : toujours d’accord avec l’oracle`, () => {
  for (let graine = 1; graine <= GRAINES; graine += 1) {
    try {
      jouerUnePartie(graine);
    } catch (erreur) {
      erreur.message = `graine ${graine} : ${erreur.message}`;
      throw erreur;
    }
  }
});

test('un dérivé ne recalcule que si une valeur qu’il avait lue a changé', () => {
  for (let graine = 1; graine <= GRAINES; graine += 1) {
    const h = creerHasard(graine + 100000);
    const noeuds = tirerUnGraphe(h);
    const signaux = noeuds.filter((n) => n.sorte === 'signal');
    const derives = noeuds.filter((n) => n.sorte === 'derive');
    const { liberer } = portee(() => {
      // Tous les dérivés sont suivis : chacun est remis à jour par la vague, pas par une lecture directe.
      for (const d of derives) {
        effet(() => essayer(() => d.case.lire()));
      }
      for (let i = 0; i < GESTES; i += 1) {
        const lusAvant = new Map(derives.map((d) => [d, d.lus]));
        for (const d of derives) {
          d.calculs = 0;
        }
        h.choisir(signaux).case.ecrire(h.entier(0, 5));
        const vrai = oracle();
        for (const d of derives) {
          const lus = lusAvant.get(d);
          const change = lus.some(([n, vu]) => vrai(n) !== vu);
          const erreurRelevee = !change && lus.some(([, vu]) => vu.startsWith('erreur '));
          assert.ok(erreurRelevee ? d.calculs <= 1 : d.calculs === (change ? 1 : 0),
            `graine ${graine}, ${d.nom} : ${d.calculs} calcul(s)`);
        }
      }
    });
    liberer();
  }
});

test('l’attente : le plus ancien effet passe toujours d’abord, même avec des effets avertis dans le désordre ou en cours de vague', () => {
  const h = creerHasard(11);
  for (let tour = 0; tour < 100; tour += 1) {
    const n = h.entier(1, 120);
    const cases = Array.from({ length: n }, () => signal(0));
    // Pendant la vague, un effet peut en avertir un autre, né après lui.
    const suivants = cases.map((_, i) => (i + 1 < n && h.chance(1 / 3) ? h.entier(i + 1, n - 1) : null));
    const directs = new Set(cases.map((_, i) => i).filter(() => h.chance(0.5)));
    let ordre = [];
    let enVague = false;
    const { liberer } = portee(() => cases.forEach((c, i) => effet(() => {
      c.lire();
      ordre.push(i);
      if (enVague && suivants[i] !== null) {
        cases[suivants[i]].modifier((v) => v + 1);
      }
    })));
    ordre = [];
    enVague = true;
    lot(() => h.melanger([...directs]).forEach((i) => cases[i].modifier((v) => v + 1)));
    const attendus = new Set(directs);
    cases.forEach((_, i) => attendus.has(i) && suivants[i] !== null && attendus.add(suivants[i]));
    assert.deepEqual(ordre, [...attendus].sort((a, b) => a - b), `tour ${tour}`);
    liberer();
  }
});

test('l’attente : seize mille effets qui en réveillent chacun un autre ne coûtent pas le carré de leur nombre', () => {
  const n = 16000;
  const depart = signal(0);
  const cases = Array.from({ length: n }, () => signal(0));
  let vus = 0;
  const { liberer } = portee(() => {
    cases.forEach((c) => effet(() => c.ecrire(depart.lire())));
    cases.forEach((c) => effet(() => {
      vus += c.lire();
    }));
  });
  const debut = performance.now();
  depart.ecrire(1);
  const duree = performance.now() - debut;
  liberer();
  assert.equal(vus, n);
  // Mesuré : 5 secondes quand la file était triée à chaque passage, quelques dizaines de millisecondes en tas.
  assert.ok(duree < 2000, `${Math.round(duree)} ms`);
});
