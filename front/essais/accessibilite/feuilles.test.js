// Le niveau AA, pour ce qui se vérifie sans navigateur : les contrastes calculés depuis les feuilles, et ce que dit le HTML de chaque page.
// Le reste (tailles à l'écran, vraies touches, noms lus) : node outils/auditer-acces.js.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';

import { contraste } from '../../graphique/couleur.js';
import { RACINE } from '../../outils/terrain.js';

const lire = (nom) => readFileSync(path.join(RACINE, nom), 'utf8').replaceAll('\r\n', '\n');
const sansNotes = (css) => css.replace(/\/\*[\s\S]*?\*\//g, '');

// L'encre (ou le bord), les fonds où elle se pose, et ce qu'il faut : 4,5 pour un texte (1.4.3), 3 pour un bord ou un contour (1.4.11).
const EXIGENCES = {
  'exemple/exemple.css': [['encre', ['fond'], 4.5], ['discret', ['fond'], 4.5], ['accent', ['fond'], 4.5], ['bord', ['fond'], 3]],
  'recettes/recettes.css': [['encre', ['fond', 'carte'], 4.5], ['discret', ['fond', 'carte'], 4.5], ['accent', ['fond', 'carte'], 3],
    ['fond', ['encre'], 4.5], ['bord', ['fond', 'carte'], 3]],
};

for (const [feuille, exigences] of Object.entries(EXIGENCES)) {
  test(`${feuille} : les contrastes tiennent, dans les deux thèmes`, () => {
    const css = sansNotes(lire(feuille));
    const jetons = Object.fromEntries([...css.matchAll(/--([a-z]+): light-dark\((#[\da-f]{6}), (#[\da-f]{6})\)/g)].map(([, nom, ...faces]) => [nom, faces]));
    for (const [encre, fonds, exige] of exigences) {
      for (const fond of fonds) {
        ['clair', 'sombre'].forEach((theme, face) => {
          const obtenu = contraste(jetons[encre][face], jetons[fond][face]);
          assert.ok(obtenu >= exige, `${encre} sur ${fond}, ${theme} : ${obtenu.toFixed(2)} au lieu de ${exige}`);
        });
      }
    }
  });

  test(`${feuille} : sombre par défaut, clair quand on le demande, quoi que dise le système`, () => {
    const css = sansNotes(lire(feuille));
    assert.deepEqual([...css.matchAll(/([^{}]+)\{[^{}]*color-scheme: ([a-z ]+);/g)].map(([, qui, theme]) => [qui.trim(), theme]),
      [[':root', 'dark'], [":root[data-theme='clair']", 'light']]);
    assert.doesNotMatch(css, /prefers-color-scheme/);
  });

  test(`${feuille} : le bord d’un champ est celui des commandes, et le contour du focus n’est retiré qu’au titre`, () => {
    const css = sansNotes(lire(feuille));
    for (const [, selecteur, regles] of css.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
      if (/(?:^|[\s,])(?:input|button)/.test(selecteur) && /border: 1px solid/.test(regles)) {
        assert.match(regles, /border: 1px solid var\(--bord\)/, selecteur.trim());
        assert.match(regles, /min-height: 2\.75rem/, selecteur.trim());
      }
      if (/outline: (?:none|0)/.test(regles)) {
        assert.equal(selecteur.trim(), 'h1:focus');
      }
    }
    assert.match(css, /:focus-visible \{ outline: 2px solid var\(--accent\)/);
  });
}

const PAGES = ['recettes/index.html', ...readdirSync(path.join(RACINE, 'exemple')).filter((n) => n.endsWith('.html')).map((n) => `exemple/${n}`),
  ...readdirSync(path.join(RACINE, 'exemple/lieux')).map((n) => `exemple/lieux/${n}`)];

test('chaque page : une langue, un titre à elle, un zoom permis, un seul <main>, des repères et des images nommés', () => {
  const titres = new Set();
  for (const nom of PAGES) {
    const html = lire(nom);
    assert.match(html, /<html lang="fr" data-theme="sombre">/, `${nom} : sombre par défaut`);
    assert.match(html, /<meta name="color-scheme" content="dark light">/, nom);
    // Le choix gardé, remis avant la première image : un script ordinaire, et le même nom d'une page à l'autre.
    assert.match(html, /<script src="[./]+mouvements\/ouverture\.js" data-cle="nervure-"><\/script>/, nom);
    assert.equal(html.includes('<button type="button" id="theme">'), !nom.includes('lieux/'), `${nom} : un bouton de thème`);
    const titre = /<title>([^<]+)<\/title>/.exec(html)?.[1];
    assert.ok(titre && !titres.has(titre), `${nom} : ${titre}`);
    titres.add(titre);
    assert.match(html, /name="viewport" content="width=device-width, initial-scale=1"/, nom);
    assert.equal(html.match(/<main\b/g)?.length, 1, nom);
    for (const [balise] of html.matchAll(/<nav\b[^>]*>|<[a-z]+\b[^>]*role="(?:img|tablist|group)"[^>]*>/g)) {
      assert.match(balise, /aria-label(?:ledby)?="[^"]+"/, `${nom} : ${balise}`);
    }
    for (const [, attribut, cible] of html.matchAll(/(aria-controls|aria-labelledby|for)="([^"]+)"/g)) {
      assert.ok(html.includes(`id="${cible}"`), `${nom} : ${attribut} vers ${cible}`);
    }
    assert.ok(!/tabindex="[1-9]/.test(html), `${nom} : l’ordre du clavier est celui de la page`);
  }
});
