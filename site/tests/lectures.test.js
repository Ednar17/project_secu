// Essais de site/lectures.js : ce que chaque vue lit, selon la source. La démonstration garde ses calculs ; la source « langage » n'est jamais lue
// en entier, et une lecture partielle ne donne pas de note.
import { afterEach, test } from 'node:test';
import assert from 'node:assert/strict';

import { EXEMPLES } from '../site/exemples.js';
import { lireLeSite, lireLesMiennes, lireUneOeuvre, resumeActuel } from '../site/lectures.js';
import { aPrioriDuSite, habitudes, resumer } from '../site/notes.js';
import { uuidDeQ } from '../site/references.js';
import { PAGES_MAX, creerSource } from '../site/source.js';
import { TEXTE, fauxServeur, json } from './faux-langage.js';

const vraiFetch = globalThis.fetch;
afterEach(() => {
  globalThis.fetch = vraiFetch;
});
const LUNE = { courriel: 'lune@exemple.test', motDePasse: 'phrase d’essai numéro un' };
const saisie = { note: 7, criteres: { scenario: 8, interpretation: null, imageSon: 5, rythme: null }, texte: TEXTE, divulgache: false };
const depuis = (serveur, debut) => serveur.routes().slice(debut);
const tout = (serveur) => assert.ok(!serveur.routes().includes('GET /critiques'), 'jamais toutes les critiques');

/** Une source « langage », et le Q de Roma. */
async function langage() {
  const source = creerSource({ mode: 'langage' });
  return { source, roma: (await source.listerOeuvres()).find((o) => o.titre === 'Roma').id };
}

test('la démonstration : les mêmes nombres qu’en lisant tout', async () => {
  const source = creerSource();
  const { oeuvres, critiques, complet } = await lireLeSite(source);
  assert.deepEqual([oeuvres.length, critiques.length, complet], [43, EXEMPLES.length, true]);
  const parasite = await lireUneOeuvre(source, 'parasite');
  assert.deepEqual([parasite.complete, parasite.critiques.length], [true, 6]);
  assert.deepEqual(parasite.critiques, critiques.filter((c) => c.oeuvre === 'parasite'));
  assert.deepEqual(parasite.critiques, (await source.critiquesDe('parasite')).critiques);
  assert.deepEqual(parasite.aPriori, aPrioriDuSite(critiques));
  assert.deepEqual(parasite.parAuteur, habitudes(critiques));
  assert.deepEqual(await resumeActuel(source, 'parasite'), resumer(parasite.critiques, aPrioriDuSite(critiques)));
  assert.deepEqual(await lireLesMiennes(source), []);
  await source.enregistrerCritique('roma', saisie);
  assert.deepEqual((await lireLesMiennes(source)).map((c) => c.oeuvre), ['roma']);
});

test('le langage : le site ne demande que ses œuvres, une fiche que les siennes', async () => {
  const serveur = fauxServeur();
  serveur.poser();
  serveur.poser({ note: 8 });
  serveur.poser({ oeuvre: uuidDeQ('Q61448040'), note: 1 });
  const { source, roma } = await langage();
  const site = await lireLeSite(source);
  assert.deepEqual([site.oeuvres.length, site.critiques, site.complet], [43, [], false]);
  assert.deepEqual([...new Set(serveur.routes())], ['GET /oeuvres']);
  const debut = serveur.vus.length;
  const lue = await lireUneOeuvre(source, roma);
  assert.deepEqual(depuis(serveur, debut), ['GET /oeuvres/:id/critiques']);
  assert.deepEqual([lue.critiques.map((c) => c.note).sort(), lue.complete, lue.parAuteur.size], [[6, 8], true, 0]);
  assert.deepEqual(lue.aPriori, aPrioriDuSite([]), 'le milieu de l’échelle, le même pour toutes les œuvres');
  assert.equal((await resumeActuel(source, roma)).nombre, 2);
  tout(serveur);
});

test('une liste incomplète ne se résume pas, et une lecture en panne non plus', async () => {
  const serveur = fauxServeur();
  for (let i = 0; i < PAGES_MAX * 20 + 1; i += 1) {
    serveur.poser();
  }
  const { source, roma } = await langage();
  const lue = await lireUneOeuvre(source, roma);
  assert.deepEqual([lue.complete, lue.critiques.length], [false, PAGES_MAX * 20]);
  assert.equal(await resumeActuel(source, roma), null);
  serveur.detourner('GET /oeuvres/:id/critiques', () => json(500, { erreur: 'non' }));
  assert.equal(await resumeActuel(source, roma), null, 'publier et supprimer marchent quand même');
  serveur.detourner('GET /oeuvres/:id/critiques', () => json(500, { erreur: 'non' }));
  await assert.rejects(lireUneOeuvre(source, roma), 'une fiche, elle, dit la panne');
});

test('« les miennes » : une lecture, aucune sans session, et une panne se dit', async () => {
  const serveur = fauxServeur();
  const { source, roma } = await langage();
  assert.deepEqual(await lireLesMiennes(source), []);
  await source.inscrire(LUNE);
  await source.seConnecter(LUNE);
  serveur.poser();
  assert.equal((await source.enregistrerCritique(roma, saisie)).ok, true);
  const debut = serveur.vus.length;
  assert.deepEqual((await lireLesMiennes(source)).map((c) => [c.oeuvre, c.note]), [[roma, 7]]);
  assert.deepEqual(depuis(serveur, debut), ['GET /moi/critiques']);
  serveur.detourner('GET /moi/critiques', () => json(500, { erreur: 'non' }));
  await assert.rejects(lireLesMiennes(source));
  tout(serveur);
});
