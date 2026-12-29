// Retirer les commentaires sans abîmer le code : les pièges d'abord, puis la preuve sur tous nos fichiers, en comparant
// l'arbre syntaxique avant et après avec l'analyseur que Node embarque pour lui-même.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import path from 'node:path';

import { epurerCss, epurerHtml, epurerJs } from '../../outils/epurer.js';
import { importsDe } from '../../outils/graphe.js';
import { RACINE } from '../../outils/terrain.js';

test('les commentaires partent, l’indentation et les lignes vides aussi', () => {
  assert.equal(epurerJs(`// tête
const a = 1; // fin de ligne

/* un
   bloc */
function f() {
  return a /* au milieu */ + 1;
}
`), 'const a = 1;\nfunction f() {\nreturn a + 1;\n}\n');
});

test('ce qui ressemble à un commentaire dans un texte reste', () => {
  const pieges = [
    "const u = 'https://exemple.test/a'; // vrai commentaire",
    'const s = "/* pas un commentaire */";',
    'const t = `une ligne // gardée\n   et son indentation ${a /* retiré */ + `// ${b}`} fin`;',
    "const q = 'l\\'apostrophe // gardée';",
  ];
  assert.equal(epurerJs(pieges.join('\n')), [
    "const u = 'https://exemple.test/a';",
    'const s = "/* pas un commentaire */";',
    'const t = `une ligne // gardée\n   et son indentation ${a + `// ${b}`} fin`;',
    "const q = 'l\\'apostrophe // gardée';",
    '',
  ].join('\n'));
});

test('une expression régulière n’est pas une division, et l’inverse', () => {
  for (const code of [
    'const r = /[/*]\\/\\/x/g.test(s);',
    'return /\\/*a/;',
    'if (a) /x\\/\\/y/.test(b);',
    'const m = (a + b) / 2; const n = c / d;',
    'const k = t[0] / 2; const l = i++ / 2;',
    "x = s.replace(/['’]/g, ' ').split(/[^\\p{L}]+/u);",
    'const f = (v) => /^#\\/(?:[A-Za-z0-9._~%-]+)?$/.test(v);',
  ]) {
    assert.equal(epurerJs(`${code} // fin`), `${code}\n`, code);
  }
});

test('deux mots séparés seulement par un commentaire le restent', () => {
  assert.equal(epurerJs('return/* */a'), 'return a\n');
  assert.equal(epurerJs('const a = 1/* x\n */\nconst b = 2'), 'const a = 1\nconst b = 2\n');
});

test('les pièges d’une livraison : textes, gabarits imbriqués, expression régulière, division après une parenthèse', () => {
  for (const code of [
    "const a = '//' + \"/* */\";",
    'const b = `x ${`// ${"/*"} y`} z // fin`;',
    'const c = /\\/\\*/.test(s);',
    'const d = (a + b) / 2 / (c) / 1;',
    'const u = new URL("https://exemple.test//a");',
  ]) {
    assert.equal(epurerJs(`${code} /* retiré */ // retiré`), `${code}\n`, code);
  }
});

test('CSS et HTML', () => {
  assert.equal(epurerCss('/* a */\n.b {\n  content: "/* gardé */"; /* c */\n}\n'), '.b {\ncontent: "/* gardé */";\n}\n');
  assert.equal(epurerHtml('<!doctype html>\n<!-- a -->\n<p>\n  un <b>deux</b>\n</p>\n'),
    '<!doctype html>\n<p>\nun <b>deux</b>\n</p>\n');
  // Dans un pre ou un textarea, les espaces se voient, et « <!-- » est du texte : ces morceaux passent entiers.
  const intact = '<pre class="note">\n  a\n\n    b</pre>';
  assert.equal(epurerHtml(`<div>\n  ${intact}\n  <!-- c -->\n\n  <p>d</p>\n</div>\n`), `<div>\n${intact}\n<p>d</p>\n</div>\n`);
  assert.equal(epurerHtml('<textarea>\n  <!-- $& -->\n</textarea>\n'), '<textarea>\n  <!-- $& -->\n</textarea>\n');
  assert.equal(epurerHtml('<!-- <pre> -->\n  <p>e</p>\n<!-- </pre> -->\n'), '<p>e</p>\n');
  assert.throws(() => epurerHtml('<script>\n  let a;\n</script>'), /script/);
});

function* fichiersJs(dossier) {
  for (const nom of readdirSync(dossier)) {
    const chemin = path.join(dossier, nom);
    if (statSync(chemin).isDirectory()) {
      yield* fichiersJs(chemin);
    } else if (nom.endsWith('.js')) {
      yield chemin;
    }
  }
}

/**
 * L'analyseur que Node embarque pour lui-même, dans un sous-processus parce qu'il ne s'ouvre qu'avec une option de
 * lancement. Rend, pour chaque [nom, source, epure] : l'arbre est-il le même, et quels imports contient la source.
 */
function analyser(triplets) {
  const programme = `
    const { parse } = require('internal/deps/acorn/acorn/dist/acorn');
    const lire = (code) => parse(code, { ecmaVersion: 'latest', sourceType: 'module' });
    const enTexte = (arbre) => JSON.stringify(arbre, (cle, valeur) => (cle === 'start' || cle === 'end' ? undefined
      : typeof valeur === 'bigint' || valeur instanceof RegExp ? String(valeur) : valeur));
    let entree = '';
    process.stdin.setEncoding('utf8');
    process.stdin.on('data', (m) => { entree += m; }).on('end', () => {
      process.stdout.write(JSON.stringify(JSON.parse(entree).map(([nom, source, epure]) => {
        const arbre = lire(source);
        return { nom, pareil: enTexte(arbre) === enTexte(lire(epure)),
          imports: arbre.body.filter((n) => n.source).map((n) => n.source.value) };
      })));
    });`;
  return JSON.parse(execFileSync(process.execPath, ['--expose-internals', '-e', programme],
    { input: JSON.stringify(triplets), encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 }));
}

test('sur tous nos fichiers : le même arbre syntaxique avant et après, et les mêmes imports trouvés', () => {
  const fichiers = ['noyau', 'outils', 'essais', 'terrain'].flatMap((d) => [...fichiersJs(path.join(RACINE, d))]);
  assert.ok(fichiers.length > 20);
  const sources = new Map(fichiers.map((f) => [path.relative(RACINE, f), readFileSync(f, 'utf8')]));
  const rendus = analyser([...sources].map(([nom, source]) => [nom, source, epurerJs(source)]));
  assert.deepEqual(rendus.filter((r) => !r.pareil).map((r) => r.nom), []);
  for (const { nom, imports } of rendus) {
    assert.deepEqual(importsDe(sources.get(nom)), imports, nom);
  }
});
