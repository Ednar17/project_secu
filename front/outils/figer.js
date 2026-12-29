// Figer une version : réunir dans version-figee/ ce qu'un site copie tel quel (le noyau, le dessin, les transitions, leurs essais, la
// documentation), avec un bordereau qui donne l'empreinte de chaque fichier. Rien n'est transformé : le code livré est celui
// qu'on lit ici.
//
// L'image : une édition imprimée. Le manuscrit continue de vivre ; l'édition, elle, porte un numéro, et deux exemplaires du
// même numéro disent la même chose. Règle 3 de la numérotation sémantique : <https://semver.org/lang/fr/>.
//
// Lancement : node outils/figer.js            le numéro est celui de package.json ; les sources doivent être commitées.

import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { empreinteDuTexte } from './poser.js';

const RACINE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
export const FIGEE = path.join(RACINE, 'version-figee');
const BORDEREAU = 'VERSION.json';

const DOSSIERS = ['noyau', 'graphique', 'transitions', 'mouvements', 'essais/commun', 'essais/noyau', 'essais/graphique', 'essais/transitions',
  'essais/mouvements'];
const SEULS = ['COMMENT-CA-MARCHE.md', 'essais/navigateur/photo.js',
  ...['epurer', 'faux-dom', 'faux-ecran', 'faux-passage', 'faux-pinceau', 'noms-pris', 'poser', 'ramasser'].map((nom) => `outils/${nom}.js`)];

/** Le contenu de la version : nom du fichier → son texte. */
export function contenuDeLaVersion(version) {
  const noms = DOSSIERS.flatMap((d) => readdirSync(path.join(RACINE, d)).filter((n) => /\.(js|css)$/.test(n)).map((n) => `${d}/${n}`));
  const contenu = new Map([...noms, ...SEULS].map((nom) => [nom, readFileSync(path.join(RACINE, nom), 'utf8')]));
  const projet = { name: 'nervure', version, private: true, type: 'module', scripts: { essais: 'node --test essais/' } };
  return contenu.set('package.json', `${JSON.stringify(projet, null, 2)}\n`);
}

const empreintes = (contenu) => Object.fromEntries([...contenu].sort(([a], [b]) => (a < b ? -1 : 1))
  .map(([nom, texte]) => [nom, empreinteDuTexte(texte)]));

function fichiersDe(dossier, prefixe = '') {
  return readdirSync(path.join(dossier, prefixe), { withFileTypes: true }).flatMap((e) => {
    const nom = `${prefixe}${e.name}`;
    return e.isDirectory() ? fichiersDe(dossier, `${nom}/`) : [nom];
  });
}

/** Les empreintes de ce qui se trouve vraiment dans un dossier. */
export function bordereau(dossier) {
  return empreintes(new Map(fichiersDe(dossier).filter((nom) => nom !== BORDEREAU)
    .map((nom) => [nom, readFileSync(path.join(dossier, nom), 'utf8')])));
}

/** Écrit une version dans un dossier et rend son bordereau. Un numéro déjà donné à un autre contenu est refusé. */
export function figer(dossier, contenu, { version, commit, date }) {
  const fichiers = empreintes(contenu);
  const chemin = path.join(dossier, BORDEREAU);
  if (existsSync(chemin)) {
    const ancien = JSON.parse(readFileSync(chemin, 'utf8'));
    const pareil = JSON.stringify(ancien.fichiers) === JSON.stringify(fichiers);
    if (ancien.version === version) {
      if (!pareil) {
        throw new Error(`La version ${version} existe déjà, avec un autre contenu : lui donner un autre numéro dans package.json.`);
      }
      return ancien;
    }
    for (const nom of Object.keys(ancien.fichiers).filter((n) => !contenu.has(n))) {
      rmSync(path.join(dossier, nom), { force: true });
    }
  }
  for (const [nom, texte] of contenu) {
    mkdirSync(path.join(dossier, path.dirname(nom)), { recursive: true });
    writeFileSync(path.join(dossier, nom), texte);
  }
  const nouveau = { version, date, commit, fichiers };
  writeFileSync(chemin, `${JSON.stringify(nouveau, null, 2)}\n`);
  return nouveau;
}

if (process.argv[1] !== undefined && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const git = (...args) => execFileSync('git', ['-C', RACINE, ...args], { encoding: 'utf8' }).trim();
  if (git('status', '--porcelain', '--', ...DOSSIERS, ...SEULS) !== '') {
    throw new Error('Des sources ne sont pas commitées : le bordereau doit pouvoir dire d’où vient la version.');
  }
  const { version } = JSON.parse(readFileSync(path.join(RACINE, 'package.json'), 'utf8'));
  const { commit, fichiers } = figer(FIGEE, contenuDeLaVersion(version),
    { version, commit: git('rev-parse', 'HEAD'), date: git('show', '-s', '--format=%cs', 'HEAD') });
  console.log(`Version ${version} : ${Object.keys(fichiers).length} fichiers, commit ${commit.slice(0, 7)}.`);
}
