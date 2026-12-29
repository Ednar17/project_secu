// Le site porté sur le noyau doit rester le même site pour une personne, et demander beaucoup moins de travail au
// navigateur. Le point de comparaison est l'origine figée ; les chiffres visés sont ceux de l'étude (MESURES.md).
import { after, before, test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import path from 'node:path';

import { balisesDe, grapheDuPremierAffichage, importsDe } from '../../outils/graphe.js';
import { FRAPPES, TRIS, VERSIONS, deplacementsMinimaux, ouvrirSite, titresAffiches } from '../../outils/terrain.js';
import { visiter } from './visite.js';

const lire = (version, nom) => readFileSync(path.join(VERSIONS[version], nom), 'utf8');

test('la même page, le même titre et le même focus à chacune des 106 étapes de la visite', async () => {
  const origine = await visiter('origine');
  const noyau = await visiter('noyau');
  assert.deepEqual(Object.keys(noyau.releve), Object.keys(origine.releve));
  for (const [etape, { page, titre, focus }] of Object.entries(origine.releve)) {
    const ici = noyau.releve[etape];
    assert.deepEqual({ titre: ici.titre, focus: ici.focus }, { titre, focus }, etape);
    assert.equal(ici.page, page, etape);
  }
  assert.deepEqual(noyau.erreurs, []);
});

test('sans moveBefore (Safari), la même page et le même focus aussi', async () => {
  const avec = await visiter('noyau');
  const sans = await visiter('noyau', { moveBefore: false });
  const visible = ({ releve }) => Object.entries(releve).map(([etape, r]) => [etape, r.page, r.focus]);
  assert.deepEqual(visible(sans), visible(avec));
});

test('la page annonce tous ses modules, garde sa politique, et n’importe du noyau que sa porte d’entrée', () => {
  const graphe = grapheDuPremierAffichage(VERSIONS.noyau);
  const modules = graphe.filter((f) => f.role === 'module').map((f) => f.nom);
  const cites = balisesDe(lire('noyau', 'index.html')).filter(([, role]) => role === 'module').map(([a]) => a);
  assert.deepEqual([...cites].sort(), [...modules].sort(), 'ni module oublié, ni module annoncé pour rien');
  const politique = (html) => /http-equiv="Content-Security-Policy" content="([^"]*)"/.exec(html)[1];
  assert.equal(politique(lire('noyau', 'index.html')), politique(lire('origine', 'index.html')));
  const dehors = readdirSync(VERSIONS.noyau).filter((n) => n.endsWith('.js'))
    .flatMap((n) => importsDe(lire('noyau', n))).filter((a) => a.startsWith('../'));
  assert.deepEqual([...new Set(dehors)], ['../../../noyau/noyau.js']);
});

test('seuls app.js, attributs.js et index.html diffèrent du site d’origine', () => {
  assert.deepEqual(readdirSync(VERSIONS.noyau).sort(), readdirSync(VERSIONS.origine).sort());
  const changes = readdirSync(VERSIONS.origine).filter((n) => lire('noyau', n) !== lire('origine', n));
  assert.deepEqual(changes, ['app.js', 'attributs.js', 'index.html']);
});

let site = null;

before(async () => {
  site = existsSync(VERSIONS.noyau) ? await ouvrirSite(VERSIONS.noyau, { ancre: '#/catalogue' }) : null;
});

after(() => site?.fermer());

test('trier le catalogue : 0 nœud créé, et le plus petit nombre de déplacements', async () => {
  const vus = [];
  for (const tri of TRIS) {
    const avant = titresAffiches(site);
    const cartes = new Map(site.tous('.grille li').map((li) => [li.querySelector('.carte-titre').textContent, li]));
    const { compte } = await site.compter(() => site.choisir('tri', tri));
    const apres = titresAffiches(site);
    assert.equal(compte.crees, 0, `tri ${tri}`);
    assert.equal(compte.deplacements, deplacementsMinimaux(avant, apres), `tri ${tri}`);
    assert.ok(site.tous('.grille li').every((li, i) => li === cartes.get(apres[i])), 'ce sont les mêmes cartes');
    vus.push(compte.deplacements);
  }
  assert.deepEqual(vus, [8, 33, 39, 33, 17]);
});

test('chercher en huit frappes, puis vider la salle et la remplir : aucun nœud de carte n’est refait', async () => {
  const cartes = new Set(site.tous('.grille li'));
  for (const texte of FRAPPES) {
    const { compte } = await site.compter(() => site.saisir('#filtre-texte', texte));
    assert.equal(compte.crees, 0, `« ${texte} »`);
  }
  const { compte: vider } = await site.compter(() => site.saisir('#filtre-texte', 'zzzz'));
  assert.ok(vider.crees < 20, 'seul le dessin de la salle vide naît');
  const { compte: remplir } = await site.compter(() => site.saisir('#filtre-texte', ''));
  assert.equal(remplir.crees, 0);
  assert.ok(site.tous('.grille li').every((li) => cartes.has(li)));
});

test('taper sans rien changer au résultat : aucune écriture dans la page', async () => {
  await site.saisir('#filtre-texte', 'a');
  const { compte } = await site.compter(() => site.saisir('#filtre-texte', 'a '));
  const { crees, deplacements, insertions, retraits, attributs, textesChanges } = compte;
  assert.deepEqual({ crees, deplacements, insertions, retraits, attributs, textesChanges },
    { crees: 0, deplacements: 0, insertions: 0, retraits: 0, attributs: 0, textesChanges: 0 });
  await site.saisir('#filtre-texte', '');
});

test('un envoi refusé deux fois : les erreurs naissent de nouveau, pour être annoncées de nouveau', async () => {
  const fiche = site.un('.grille a').getAttribute('href');
  await site.aller(fiche);
  await site.declencher(site.un('form'), 'submit');
  const premieres = site.tous('.erreurs li');
  await site.declencher(site.un('form'), 'submit');
  const secondes = site.tous('.erreurs li');
  assert.ok(premieres.length > 0 && secondes.length === premieres.length);
  assert.ok(secondes.every((li) => !premieres.includes(li)));
});

test('une page dépassée ne s’affiche pas, même si son chargement échoue', async () => {
  const vraieCopie = globalThis.structuredClone;
  for (const version of ['origine', 'noyau']) {
    const ici = await ouvrirSite(VERSIONS[version]);
    globalThis.structuredClone = (valeur) => {
      if ('auteur' in valeur) {
        throw new Error('panne de chargement');
      }
      return vraieCopie(valeur);
    };
    try {
      // La fiche échoue après que la page suivante est déjà affichée.
      const lente = ici.aller('#/oeuvre/parasite');
      await Promise.all([lente, ici.aller('#/nulle/part')]);
      assert.match(ici.document.title, /introuvable/i, version);
      assert.match(ici.un('h1').textContent, /introuvable/i, version);
    } finally {
      globalThis.structuredClone = vraieCopie;
      ici.fermer();
    }
  }
});

test('une vue quittée ne travaille plus', async () => {
  await site.aller('#/catalogue');
  const champ = site.un('#filtre-texte');
  const grille = site.un('.grille');
  await site.aller('#/methode');
  const avant = grille.childNodes.length;
  // Le champ de l'ancienne vue écrit encore dans le filtre, mais plus personne ne l'écoute.
  champ.value = 'zzzz';
  const { compte } = await site.compter(() => site.declencher(champ, 'input'));
  assert.deepEqual([compte.retraits, compte.crees, grille.childNodes.length], [0, 0, avant]);
});
