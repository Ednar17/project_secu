// Essais des adresses du site (site/adresses.js) : chaque état de la page a la sienne, elle se relit sans rien perdre,
// et une adresse mal formée ne mène nulle part au lieu de montrer autre chose que ce qu'elle dit.
import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  FILTRES_VIDES, LISTE_VIDE, SUJETS_DE_LA_METHODE, adresseDEcriture, adresseDUnTitre, adresseDUneListe, adresseDUneOeuvre,
  adresseDeComparaison, adresseDeLaMethode, adresseDesCritiques, adresseDuCatalogue, lireAdresse,
} from '../site/adresses.js';
import { lienPermis } from '../site/attributs.js';
import { CATALOGUE } from '../site/catalogue.js';
import { EXEMPLES } from '../site/exemples.js';
import { LONGUEUR_DE_RECHERCHE, nettoyerRecherche } from '../site/recherche.js';

const filtres = (changes) => ({ ...FILTRES_VIDES, ...changes });

test('chaque page a son adresse', () => {
  assert.deepEqual(lireAdresse(''), { nom: 'accueil' });
  assert.deepEqual(lireAdresse('#/'), { nom: 'accueil' });
  assert.deepEqual(lireAdresse('#/methode'), { nom: 'methode', sujet: null });
  for (const sujet of SUJETS_DE_LA_METHODE) {
    assert.deepEqual(lireAdresse(adresseDeLaMethode(sujet)), { nom: 'methode', sujet });
    assert.ok(lienPermis(adresseDeLaMethode(sujet)));
  }
  assert.equal(adresseDeLaMethode('rafales'), '#/methode/rafales');
  assert.throws(() => adresseDeLaMethode('autre'), RangeError);
  assert.deepEqual(lireAdresse('#/catalogue'), { nom: 'catalogue', filtres: FILTRES_VIDES });
  assert.deepEqual(lireAdresse('#/oeuvre/parasite'), { nom: 'oeuvre', id: 'parasite', critique: null });
  assert.deepEqual(lireAdresse('#/ecrire/parasite'), { nom: 'ecrire', id: 'parasite' });
  assert.deepEqual(lireAdresse('#/comparer'), { nom: 'comparer', ids: [] });
  assert.deepEqual(lireAdresse('#/comparer/parasite'), { nom: 'comparer', ids: ['parasite'] });
  assert.deepEqual(lireAdresse('#/comparer/parasite/dark'), { nom: 'comparer', ids: ['parasite', 'dark'] });
  for (const o of CATALOGUE) {
    assert.deepEqual(lireAdresse(adresseDUneOeuvre(o.id)), { nom: 'oeuvre', id: o.id, critique: null });
    assert.deepEqual(lireAdresse(adresseDEcriture(o.id)), { nom: 'ecrire', id: o.id });
    assert.deepEqual(lireAdresse(adresseDeComparaison(o.id, 'l\'autre')).ids, [o.id, 'l\'autre']);
  }
  for (const nom of ['inscription', 'connexion', 'profil', 'deconnexion']) {
    assert.deepEqual(lireAdresse(`#/${nom}`), { nom });
    assert.deepEqual(lireAdresse(`#/${nom}/lune`), { nom: 'introuvable' }, 'une adresse ne porte rien de ce qu’on tape');
  }
  assert.equal(adresseDeComparaison(), '#/comparer');
  assert.equal(adresseDeComparaison('dark'), '#/comparer/dark');
});

test('les critiques d’une œuvre ont leur adresse, et chacune la sienne', () => {
  assert.equal(adresseDesCritiques('dark'), '#/oeuvre/dark/critiques');
  assert.deepEqual(lireAdresse('#/oeuvre/dark/critiques'), { nom: 'oeuvre', id: 'dark', critique: '' });
  assert.equal(adresseDesCritiques('dark', 'ex-16'), '#/oeuvre/dark/critiques/ex-16');
  for (const c of [...EXEMPLES, { oeuvre: 'l\'œuvre (1)', id: 'a/b ?' }]) {
    const adresse = adresseDesCritiques(c.oeuvre, c.id);
    assert.deepEqual(lireAdresse(adresse), { nom: 'oeuvre', id: c.oeuvre, critique: c.id }, adresse);
    assert.ok(lienPermis(adresse), adresse);
  }
});

test('l’adresse du catalogue dit les filtres, et eux seuls', () => {
  assert.equal(adresseDuCatalogue(FILTRES_VIDES), '#/catalogue');
  assert.equal(adresseDuCatalogue(filtres({ type: 'serie', genre: 'drame', tri: 'titre' })),
    '#/catalogue/type/serie/genre/drame/tri/titre');
  assert.equal(adresseDuCatalogue(filtres({ pays: 'Corée du Sud', de: '1990', a: '2010' })),
    '#/catalogue/pays/Cor%C3%A9e%20du%20Sud/de/1990/a/2010');
  assert.equal(adresseDuCatalogue(filtres({ texte: '  bong  joon ' })), '#/catalogue/recherche/bong%20joon');
  assert.equal(adresseDuCatalogue(filtres({ texte: '   ' })), '#/catalogue', 'des espaces ne sont pas une recherche');
  // Tapée dans un autre ordre, l'adresse dit la même chose.
  assert.deepEqual(lireAdresse('#/catalogue/tri/titre/genre/drame/type/serie').filtres,
    filtres({ type: 'serie', genre: 'drame', tri: 'titre' }));
});

test('une adresse se relit telle qu’elle a été écrite, et toute adresse écrite passe la règle des liens', () => {
  const textes = ['kurosawa', 'd’Alger', 'd\'alger', '7 samouraïs !', '100 %', 'a/b', '..', '#/x', '(1954)', '七人の侍',
    '👩🏽‍🚀', '<b>', '"x"', 'a\u0000b', '*~_.-', '\\', '?q=1&r=2', '%41'];
  for (const texte of textes) {
    const adresse = adresseDuCatalogue(filtres({ texte, type: 'film' }));
    assert.ok(lienPermis(adresse), adresse);
    assert.deepEqual(lireAdresse(adresse), { nom: 'catalogue', filtres: filtres({ texte: nettoyerRecherche(texte), type: 'film' }) }, adresse);
  }
  // Une moitié de caractère (surrogat isolé) ne s'écrit pas dans une adresse : elle disparaît, sans erreur.
  assert.equal(adresseDuCatalogue(filtres({ texte: 'a\ud800b' })), '#/catalogue/recherche/ab');
  assert.ok(lienPermis(adresseDUneOeuvre('l\'œuvre (1)')));
});

test('le texte cherché que dit une adresse est nettoyé, comme celui du champ', () => {
  const texte = (adresse) => lireAdresse(adresse).filtres.texte;
  assert.equal(texte('#/catalogue/recherche/a%09b'), 'a b');
  assert.equal(texte('#/catalogue/recherche/a%00%1Bb'), 'ab');
  assert.equal(texte('#/catalogue/recherche/abc%E2%80%AEdef'), 'abcdef', 'le renversement d’écriture (U+202E)');
  assert.equal(texte(`#/catalogue/recherche/${'x'.repeat(500000)}`), 'x'.repeat(LONGUEUR_DE_RECHERCHE));
  // Rien de visible à chercher : c'est le catalogue entier, comme pour des espaces ; les autres filtres restent.
  assert.deepEqual(lireAdresse('#/catalogue/recherche/%09/type/film').filtres, filtres({ type: 'film' }));
  // Dans l'autre sens, l'adresse écrite est déjà propre, et courte.
  assert.equal(adresseDuCatalogue(filtres({ texte: 'a\tb\u202E' })), '#/catalogue/recherche/a%20b');
  assert.ok(adresseDuCatalogue(filtres({ texte: '七'.repeat(500000) })).length < 1000);
});

test('une adresse mal formée, une clé inconnue ou répétée ne mènent nulle part', () => {
  for (const adresse of ['#/nulle-part', '#/oeuvre', '#/oeuvre/a/b', '#/oeuvre/a/critique/b', '#/oeuvre/a/critiques/b/c',
    '#/ecrire/a/critiques', '#/ecrire', '#/ecrire/a/b', '#/methode/x', '#/methode/note/x',
    '#/comparer/a/b/c', '#/catalogue/type',
    '#/catalogue/couleur/rouge', '#/catalogue/type/film/type/serie', '#/catalogue/__proto__/x', '#/catalogue/constructor/x',
    '#/oeuvre/%E0%A4%A', '#/catalogue/recherche/%', '#/comparer/dark/dark', '#/catalogue/type/autre', '#/catalogue/de/19',
    '#/catalogue/de/abcd', '#/catalogue/a/2101', '#/catalogue/de/01950', '#/catalogue/tri/', 'x']) {
    assert.deepEqual(lireAdresse(adresse), { nom: 'introuvable' }, adresse);
  }
});

test('les listes de l’agrégateur : leurs filtres s’écrivent et se relisent, dans un seul ordre', () => {
  const demandes = [{ type: 'film' }, { type: 'serie', forme: 'mini', genre: 'science-fiction', pays: 'États-Unis' },
    { type: '', recherche: 'l’été (1983)', tri: 'note' }, { type: 'film', de: '1950', a: '1959', notees: 'oui', page: '12' }];
  for (const demande of demandes) {
    const adresse = adresseDUneListe({ ...LISTE_VIDE, ...demande });
    assert.ok(lienPermis(adresse), adresse);
    assert.deepEqual(lireAdresse(adresse), { nom: 'liste', filtres: { ...LISTE_VIDE, ...demande } }, adresse);
  }
  assert.equal(adresseDUneListe({ ...LISTE_VIDE, type: 'film' }), '#/films');
  assert.equal(adresseDUneListe({ ...LISTE_VIDE, type: 'serie', page: '1', tri: '' }), '#/series');
  assert.equal(adresseDUneListe({ ...LISTE_VIDE, recherche: '\u202Edune' }), '#/tout/recherche/dune');
});

test('un filtre de liste inconnu, répété ou hors de ses bornes ne mène nulle part', () => {
  for (const suite of ['forme/mini', 'forme/constructor', 'tri/prix', 'tri/pertinence', 'tri/__proto__', 'page/0', 'page/1e3', 'page/9999999',
    'notees/non', 'de/19', 'de/1950/de/1960', 'genre', 'inconnu/1', 'recherche/%E0%A4']) {
    assert.equal(lireAdresse(`#/films/${suite}`).nom, 'introuvable', suite);
  }
  assert.equal(lireAdresse('#/tout/forme/mini').nom, 'introuvable', 'une forme suppose un type');
});

test('la fiche d’un titre, et la démonstration', () => {
  assert.deepEqual(lireAdresse(adresseDUnTitre('Q61448040')), { nom: 'titre', q: 'Q61448040' });
  for (const mauvaise of ['#/titre', '#/titre/Q0', '#/titre/61448040', '#/titre/Q1/Q2', '#/titre/Q1%0A', '#/titre/__proto__']) {
    assert.equal(lireAdresse(mauvaise).nom, 'introuvable', mauvaise);
  }
  assert.throws(() => adresseDUnTitre('Q1/../x'), RangeError);
  assert.deepEqual(lireAdresse('#/demonstration'), { nom: 'demonstration', page: null });
  assert.deepEqual(lireAdresse('#/demonstration/methode'), { nom: 'demonstration', page: 'methode' });
  assert.equal(lireAdresse('#/demonstration/autre').nom, 'introuvable');
});
