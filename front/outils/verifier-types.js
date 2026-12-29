// Vérifie les types écrits en commentaires (JSDoc), avec le TypeScript livré dans Visual Studio Code : rien à installer,
// rien à télécharger, et aucun fichier produit. S'il n'est pas sur la machine, l'outil le dit et s'arrête là.
//
// Lancement : node outils/verifier-types.js
//
// Deux exigences : dans le dessin, les usages et les exemples, la plus stricte, celle qu'on veut pour un site ; dans le
// noyau, la même, sauf qu'une variable interne peut rester sans type.

import { existsSync, readdirSync } from 'node:fs';
import { createRequire } from 'node:module';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const RACINE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

/** Les endroits où Visual Studio Code s'installe ; chaque version y a son dossier. */
function chercherTypeScript() {
  const { LOCALAPPDATA, ProgramFiles, TYPESCRIPT } = process.env;
  const bases = [LOCALAPPDATA && path.join(LOCALAPPDATA, 'Programs', 'Microsoft VS Code'),
    ProgramFiles && path.join(ProgramFiles, 'Microsoft VS Code'), '/usr/share/code', '/Applications/Visual Studio Code.app/Contents']
    .filter((base) => base && existsSync(base));
  const dossiers = bases.flatMap((base) => [base, ...readdirSync(base).map((nom) => path.join(base, nom))]);
  return [TYPESCRIPT, ...dossiers.map((d) => path.join(d, 'resources', 'app', 'extensions', 'node_modules', 'typescript', 'lib',
    'typescript.js'))].find((fichier) => fichier && existsSync(fichier)) ?? null;
}

const fichiersDe = (dossier) => readdirSync(path.join(RACINE, dossier)).filter((nom) => /(?<!\.test)\.js$/.test(nom))
  .map((nom) => path.join(RACINE, dossier, nom));

/** Rend { version, fautes }, ou null si TypeScript n'est pas là. Une faute : « fichier:ligne message ». */
export function verifierLesTypes(dossiersStricts = ['graphique', 'transitions', 'mouvements', 'essais/types', 'exemple', 'exemple/vignettes', 'recettes']) {
  const chemin = chercherTypeScript();
  if (chemin === null) {
    return null;
  }
  const ts = createRequire(import.meta.url)(chemin);
  const examiner = (fichiers, noImplicitAny) => {
    const programme = ts.createProgram(fichiers, {
      allowJs: true, checkJs: true, noEmit: true, strict: true, noImplicitAny, types: [], target: ts.ScriptTarget.ES2022,
      module: ts.ModuleKind.ES2022, moduleResolution: ts.ModuleResolutionKind.Bundler,
      lib: ['lib.es2022.d.ts', 'lib.dom.d.ts', 'lib.dom.iterable.d.ts'],
    });
    const demandes = new Set(fichiers.map((f) => path.resolve(f)));
    return ts.getPreEmitDiagnostics(programme).filter((d) => !d.file || demandes.has(path.resolve(d.file.fileName))).map((d) => {
      const ou = d.file ? `${path.relative(RACINE, d.file.fileName).replaceAll('\\', '/')}:`
        + `${d.file.getLineAndCharacterOfPosition(d.start).line + 1}` : 'réglages';
      return `${ou} ${ts.flattenDiagnosticMessageText(d.messageText, ' ')}`;
    });
  };
  return { version: ts.version, fautes: [...examiner(fichiersDe('noyau'), false), ...examiner(dossiersStricts.flatMap(fichiersDe), true)] };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const releve = verifierLesTypes();
  if (releve === null) {
    console.log('TypeScript n’est pas sur cette machine (il est livré avec Visual Studio Code) : types non vérifiés.');
  } else {
    releve.fautes.forEach((faute) => console.log(faute));
    console.log(`TypeScript ${releve.version} : ${releve.fautes.length} faute(s).`);
    process.exitCode = releve.fautes.length > 0 ? 1 : 0;
  }
}
