// La version figée : ce qu'un site copie. Elle doit se suffire, dire ce qu'elle contient, et se poser sans surprise.
import { after, test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

import { FIGEE, bordereau, contenuDeLaVersion, figer } from '../../outils/figer.js';
import { comparer, poser } from '../../version-figee/outils/poser.js';

const temporaire = mkdtempSync(path.join(tmpdir(), 'figer-'));
after(() => rmSync(temporaire, { recursive: true, force: true }));
let rang = 0;
function dossierNeuf() {
  rang += 1;
  const dossier = path.join(temporaire, `site-${rang}`);
  mkdirSync(dossier);
  return dossier;
}
const lire = (dossier, nom) => readFileSync(path.join(dossier, nom), 'utf8');
const ecrire = (dossier, nom, texte) => writeFileSync(path.join(dossier, nom), texte);
const VERSION = JSON.parse(lire(FIGEE, 'VERSION.json'));

test('le bordereau dit exactement ce que contient la version, à l’octet près', () => {
  assert.deepEqual(bordereau(FIGEE), VERSION.fichiers);
  assert.match(VERSION.version, /^\d+\.\d+\.\d+$/);
  assert.match(VERSION.commit, /^[0-9a-f]{40}$/);
  assert.match(VERSION.date, /^\d{4}-\d{2}-\d{2}$/);
  assert.equal(JSON.parse(lire(FIGEE, 'package.json')).version, VERSION.version);
});

test('tant que le numéro ne change pas, les sources ne bougent plus', () => {
  const { version } = JSON.parse(lire(path.dirname(FIGEE), 'package.json'));
  if (version === VERSION.version) {
    const sources = contenuDeLaVersion(version);
    assert.deepEqual([...sources.keys()].sort(), Object.keys(VERSION.fichiers).sort());
    for (const [nom, texte] of sources) {
      assert.equal(lire(FIGEE, nom), texte, `${nom} a changé : prendre un autre numéro, puis node outils/figer.js`);
    }
  }
});

test('la version se suffit : copiée seule ailleurs, ses essais passent', () => {
  const ailleurs = path.join(temporaire, 'ailleurs');
  cpSync(FIGEE, ailleurs, { recursive: true });
  // Le lanceur d'essais pose cette variable pour ses enfants : si elle reste, un second lanceur ne joue rien.
  const env = { ...process.env, NODE_TEST_CONTEXT: undefined };
  // Depuis Node 22, le lanceur n'accepte plus un dossier : on lui donne les fichiers.
  const essais = readdirSync(path.join(ailleurs, 'essais'), { recursive: true })
    .filter((nom) => String(nom).endsWith('.test.js')).map((nom) => path.join(ailleurs, 'essais', String(nom))).sort();
  const { status, stdout } = spawnSync(process.execPath, ['--test', ...essais], { encoding: 'utf8', windowsHide: true, env });
  const compte = Number(/^# pass (\d+)$/m.exec(stdout)?.[1]);
  assert.equal(status, 0, stdout.split('\n').filter((l) => /^not ok|error:/.test(l)).slice(0, 8).join('\n'));
  assert.ok(compte > 150, `${compte} essais seulement`);
});

test('un numéro déjà figé ne se refait pas avec un autre contenu', () => {
  const dossier = dossierNeuf();
  const contenu = new Map([['noyau/a.js', 'export const a = 1;\n']]);
  const faire = (texte, version = '1.0.0') => figer(dossier, new Map([['noyau/a.js', texte]]), { version, commit: 'c'.repeat(40), date: '2026-12-22' });
  assert.equal(figer(dossier, contenu, { version: '1.0.0', commit: 'd'.repeat(40), date: '2026-12-22' }).commit, 'd'.repeat(40));
  // Refigée à l'identique plus tard : le bordereau garde son commit d'origine, et c'est lui que l'outil annonce.
  assert.equal(faire('export const a = 1;\n').commit, 'd'.repeat(40));
  assert.throws(() => faire('export const a = 2;\n'), /1\.0\.0 existe déjà/);
  assert.equal(lire(dossier, 'noyau/a.js'), 'export const a = 1;\n');
  faire('export const a = 2;\n', '1.0.1');
  assert.equal(lire(dossier, 'noyau/a.js'), 'export const a = 2;\n');
});

test('une nouvelle version retire ce que l’ancienne contenait, et rien d’autre', () => {
  const dossier = dossierNeuf();
  const suite = { commit: 'c'.repeat(40), date: '2026-12-22' };
  figer(dossier, new Map([['noyau/a.js', 'a\n'], ['noyau/vieux.js', 'b\n']]), { version: '1.0.0', ...suite });
  ecrire(dossier, 'noyau/a-moi.js', 'c\n');
  figer(dossier, new Map([['noyau/a.js', 'a\n']]), { version: '1.1.0', ...suite });
  assert.deepEqual(readdirSync(path.join(dossier, 'noyau')).sort(), ['a-moi.js', 'a.js']);
});

test('poser : le noyau seul, puis avec des modules de dessin et ceux dont ils ont besoin', () => {
  const site = dossierNeuf();
  ecrire(site, 'app.js', 'à moi\n');
  poser(site);
  assert.deepEqual(readdirSync(path.join(site, 'noyau')).sort(), readdirSync(path.join(FIGEE, 'noyau')).sort());
  assert.equal(existsSync(path.join(site, 'graphique')), false);
  assert.deepEqual(comparer(site), []);
  poser(site, ['bruit']);
  assert.deepEqual(readdirSync(path.join(site, 'graphique')).sort(), ['bruit.js', 'hasard.js', 'maths.js']);
  poser(site, ['toile']);
  assert.deepEqual(readdirSync(path.join(site, 'graphique')).sort(),
    ['bruit.js', 'ecran.js', 'hasard.js', 'images.js', 'maths.js', 'mouvement.js', 'toile.js']);
  assert.deepEqual(comparer(site), []);
  assert.equal(lire(site, 'app.js'), 'à moi\n', 'ce qui est au site n’est pas touché');
});

test('poser : une transition vient avec ce qu’elle importe et sa feuille de style ; le reste du dossier n’est pas imposé', () => {
  const site = dossierNeuf();
  poser(site, ['hasard', 'transitions/glisser']);
  assert.deepEqual(readdirSync(path.join(site, 'transitions')).sort(), ['entre-pages.css', 'finir.js', 'glisser.js', 'passer.js', 'transitions.css']);
  assert.deepEqual(comparer(site), []);
  ecrire(site, 'transitions/transitions.css', `${lire(site, 'transitions/transitions.css')}main { color: red; }\n`);
  rmSync(path.join(site, 'transitions/passer.js'));
  ecrire(site, 'transitions/a-moi.js', 'export {};\n');
  assert.deepEqual(comparer(site).sort(), ['absent : transitions/passer.js', 'en trop : transitions/a-moi.js', 'modifié : transitions/transitions.css']);
});

test('poser : un module de mouvement vient avec ses voisins, ses feuilles, et ce qu’il prend au dessin', () => {
  const site = dossierNeuf();
  poser(site, ['mouvements/repondre', 'mouvements/regles']);
  assert.deepEqual(readdirSync(path.join(site, 'mouvements')).sort(), ['defilement.css', 'elements.css', 'jetons.css', 'passages.css', 'reglages.js', 'regles.js',
    'repondre.js', 'ressort.js']);
  assert.ok(existsSync(path.join(site, 'graphique/mouvement.js')));
  assert.deepEqual(comparer(site), []);
});

test('poser refuse un dossier qui n’existe pas, et un module inconnu, avant d’écrire quoi que ce soit', () => {
  assert.throws(() => poser(path.join(temporaire, 'nulle-part')), /n’existe pas/);
  const site = dossierNeuf();
  for (const nom of ['pinceau', '../noyau/dom', 'hasard.js', '__proto__', 'noyau/dom', 'essais/noyau/dom.test', 'transitions/../noyau/dom']) {
    assert.throws(() => poser(site, ['hasard', nom]), /Module inconnu/, nom);
  }
  assert.deepEqual(readdirSync(site), []);
});

test('comparer dit tout ce qui a bougé : modifié, absent, en trop', () => {
  const site = dossierNeuf();
  poser(site, ['images']);
  // Un dépôt peut écrire ses fins de ligne à la manière de Windows : ce n'est pas un changement.
  ecrire(site, 'noyau/dom.js', lire(site, 'noyau/dom.js').replaceAll('\n', '\r\n'));
  assert.deepEqual(comparer(site), []);
  ecrire(site, 'noyau/regles.js', lire(site, 'noyau/regles.js').replace("['target', ['_blank']]", "['target', TEXTE]"));
  rmSync(path.join(site, 'noyau/scene.js'));
  rmSync(path.join(site, 'graphique/mouvement.js'));
  ecrire(site, 'noyau/raccourci.js', 'document.body.innerHTML = location.hash;\n');
  mkdirSync(path.join(site, 'graphique/plus'));
  rmSync(path.join(site, 'noyau/liste.js'));
  mkdirSync(path.join(site, 'noyau/liste.js'));
  assert.deepEqual(comparer(site).sort(), [
    'absent : graphique/mouvement.js', 'absent : noyau/liste.js', 'absent : noyau/scene.js', 'en trop : graphique/plus',
    'en trop : noyau/liste.js', 'en trop : noyau/raccourci.js', 'modifié : noyau/regles.js',
  ]);
  assert.deepEqual(comparer(dossierNeuf()).filter((l) => !l.startsWith('absent : noyau/')), []);
  assert.ok(comparer(dossierNeuf()).length >= 6, 'un site sans noyau ne passe pas pour un site en règle');
});

test('la commande : pose, dit ce qu’elle a fait, et sort en erreur quand elle refuse', () => {
  const site = dossierNeuf();
  const jouer = (...args) => spawnSync(process.execPath, [path.join(FIGEE, 'outils', 'poser.js'), ...args], { encoding: 'utf8', windowsHide: true });
  const bon = jouer(site, 'hasard');
  assert.equal(bon.status, 0, bon.stderr);
  assert.match(bon.stdout, new RegExp(`version ${VERSION.version.replaceAll('.', '\\.')}`));
  assert.deepEqual(comparer(site), []);
  assert.deepEqual([jouer().status, jouer(site, 'inconnu').status], [1, 1]);
});

test('une version retouchée ne se pose pas', () => {
  const [version, site] = [path.join(temporaire, 'retouchee'), dossierNeuf()];
  cpSync(FIGEE, version, { recursive: true });
  ecrire(version, 'noyau/svg.js', `${lire(version, 'noyau/svg.js')}\n`);
  const { status, stderr } = spawnSync(process.execPath, [path.join(version, 'outils', 'poser.js'), site], { encoding: 'utf8', windowsHide: true });
  assert.equal(status, 1);
  assert.match(stderr, /noyau\/svg\.js n’est plus celui/);
  assert.deepEqual(readdirSync(site), []);
});
