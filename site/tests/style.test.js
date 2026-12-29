// Essais de la feuille de style, lue sans navigateur : les contrastes AA des deux thèmes (WCAG 2), recalculés sur les couleurs OKLCH des
// jetons du noyau et sur celles des œuvres, pour toutes les teintes ; sept tailles de texte au plus ; 44 px pour ce qui se touche ; les
// interdits de la direction de design ; l'impression et les couleurs forcées. Ce qui ne se voit qu'à l'écran n'est pas essayé ici.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const lire = (nom) => readFileSync(new URL(`../site/${nom}`, import.meta.url), 'utf8').replaceAll('\r\n', '\n');
const CSS = lire('styles.css');
const NUE = CSS.replace(/\/\*[\s\S]*?\*\//g, '');
const JETONS = lire('mouvements/jetons.css').replace(/\/\*[\s\S]*?\*\//g, '');

/** Le corps de la règle dont la liste de sélecteurs est exactement `selecteur`, à partir de `depuis`. */
function corps(selecteur, depuis = 0) {
  for (const retrait of ['\n', '\n  ']) {
    let debut = NUE.indexOf(`${retrait}${selecteur} {`, depuis);
    while (debut !== -1 && NUE[debut - 1] === ',') {
      debut = NUE.indexOf(`${retrait}${selecteur} {`, debut + 1);
    }
    if (debut !== -1) {
      return NUE.slice(debut + retrait.length + selecteur.length + 2, NUE.indexOf(`${retrait}}`, debut));
    }
  }
  return assert.fail(selecteur);
}

/** Toutes les règles d'un morceau de feuille : ses sélecteurs, et ce qu'elle déclare. */
const regles = (texte) => [...texte.matchAll(/([^{};]+)\{([^{}]*)\}/g)].map((m) => ({ selecteurs: m[1].trim().split(/\s*,\s*(?![^(]*\))/), corps: m[2] }));

const PAPIER = NUE.slice(NUE.indexOf('@media print {'), NUE.indexOf('@media (forced-colors: active) {'));
const FORCEES = NUE.slice(NUE.indexOf('@media (forced-colors: active) {'));
const ECRAN = NUE.slice(0, NUE.indexOf('@media print {'));

// ---------------------------------------------------------------------------------------------------------------
// Les contrastes

/** Une couleur OKLCH en sRGB linéaire, ramenée dans l'écran comme le fait un navigateur (chaque composante bornée). */
function lineaire([l, c, h]) {
  const angle = (h * Math.PI) / 180;
  const [a, b] = [c * Math.cos(angle), c * Math.sin(angle)];
  const [L, M, S] = [l + 0.3963377774 * a + 0.2158037573 * b, l - 0.1055613458 * a - 0.0638541728 * b, l - 0.0894841775 * a - 1.291485548 * b]
    .map((x) => x ** 3);
  return [4.0767416621 * L - 3.3077115913 * M + 0.2309699292 * S, -1.2684380046 * L + 2.6097574011 * M - 0.3413193965 * S,
    -0.0041960863 * L - 0.7034186147 * M + 1.707614701 * S].map((x) => Math.min(1, Math.max(0, x)));
}

const luminance = (oklch) => lineaire(oklch).reduce((s, x, i) => s + x * [0.2126, 0.7152, 0.0722][i], 0);

function contraste(une, autre) {
  const [haute, basse] = [luminance(une), luminance(autre)].sort((x, y) => y - x);
  return (haute + 0.05) / (basse + 0.05);
}

const PAIRE = /light-dark\(oklch\(([^()]*(?:\([^()]*\))?[^()]*)\), oklch\(([^()]*(?:\([^()]*\))?[^()]*)\)\)/;
const nombres = (texte, teinte) => texte.replace(/var\(--teinte\)/, teinte).split(/\s+/).slice(0, 3).map(Number);

/** Les couleurs du site, une paire par thème : la personnalité « unisson », et ce qu'elle garde du fond commun. */
const COULEURS = (() => {
  const palette = new Map();
  const blocs = [...JETONS.matchAll(/@supports \(color: light-dark\(red, red\)\) \{([\s\S]*?)\n {2}\}\n/g)].map((m) => m[1]);
  const commun = blocs[0];
  const unisson = blocs.map((b) => b.match(/\[data-personnalite='unisson'\] \{([\s\S]*?)\n {4}\}/)?.[1]).find(Boolean);
  for (const texte of [commun, unisson]) {
    for (const [, nom, valeur] of texte.matchAll(/--couleur-([a-z-]+): ([^;]+);/g)) {
      const paire = valeur.match(PAIRE);
      if (paire !== null && !/var\(/.test(valeur)) {
        palette.set(nom, { clair: nombres(paire[1]), sombre: nombres(paire[2]) });
      }
    }
  }
  return palette;
})();

const couleur = (nom, theme) => COULEURS.get(nom)?.[theme] ?? assert.fail(`couleur ${nom}`);
const THEMES = ['clair', 'sombre'];
const TEINTES = Array.from({ length: 36 }, (_, i) => i * 10);

test('les textes se lisent sur chaque surface, dans les deux thèmes : 7 pour le texte, 4,5 pour le reste', () => {
  for (const theme of THEMES) {
    for (const fond of ['fond', 'surface', 'surface-haute']) {
      for (const [texte, seuil] of [['encre', 7], ['discret', 4.5], ['danger', 4.5], ['reussite', 4.5]]) {
        const r = contraste(couleur(texte, theme), couleur(fond, theme));
        assert.ok(r >= seuil, `${theme} : ${texte} sur ${fond} = ${r.toFixed(2)}`);
      }
      for (const trait of ['bord', 'accent', 'attention']) {
        const r = contraste(couleur(trait, theme), couleur(fond, theme));
        assert.ok(r >= 3, `${theme} : ${trait} sur ${fond} = ${r.toFixed(2)}`);
      }
    }
    assert.ok(contraste(couleur('sur-accent', theme), couleur('accent', theme)) >= 4.5, `${theme} : le bouton principal`);
  }
});

test('la bande d’une fiche, pour toutes les teintes : le texte à 7, le discret à 4,5, la moyenne et la règle à 3', () => {
  const [, clair, sombre] = corps('.couleurs-oeuvre').match(new RegExp(`--bande: ${PAIRE.source}`));
  for (const teinte of TEINTES) {
    const bande = { clair: nombres(clair, teinte), sombre: nombres(sombre, teinte) };
    for (const theme of THEMES) {
      for (const [nom, seuil] of [['encre', 7], ['discret', 4.5], ['accent', 3], ['bord', 3]]) {
        const r = contraste(couleur(nom, theme), bande[theme]);
        assert.ok(r >= seuil, `${theme}, teinte ${teinte} : ${nom} = ${r.toFixed(2)}`);
      }
    }
  }
});

test('une erreur ne se dit pas par sa seule couleur : un bord de 3 px, et une phrase dans le script', () => {
  for (const s of ['.erreurs', '[aria-invalid="true"]', '.choix-invalide label', '.annees input[aria-invalid="true"],\n.formulaire textarea[aria-invalid="true"]']) {
    assert.match(corps(s), /border: 3px solid var\(--couleur-danger\);/, s);
  }
  assert.match(lire('ecrire.js'), /erreur-champ/);
});

// ---------------------------------------------------------------------------------------------------------------
// La direction de design

test('sept tailles de texte au plus, toutes tirées des jetons', () => {
  const tailles = new Set();
  for (const [, valeur] of NUE.matchAll(/\n\s+font-size: ([^;]+);/g)) {
    tailles.add(valeur);
  }
  for (const [, valeur] of NUE.matchAll(/\n\s+font: ([^;]+);/g)) {
    if (valeur !== 'inherit') {
      tailles.add(valeur.match(/var\(--texte-[a-z0-9-]+\)/)?.[0] ?? valeur);
    }
  }
  assert.ok(tailles.size <= 7, [...tailles].join(' '));
  for (const t of tailles) {
    assert.match(t, /^var\(--texte-(?:note|corps|lecture|titre-[123]|chiffre)\)$/);
  }
});

test('ni dégradé, ni halo, ni verre, ni capitales, ni couleur écrite en dur hors des œuvres', () => {
  assert.doesNotMatch(NUE, /gradient\(|text-shadow|backdrop-filter|background-clip|mask|filter: |letter-spacing/);
  // Une seule capitale : la première lettre d'un genre, écrit en minuscules dans les données.
  assert.deepEqual([...NUE.matchAll(/([^{}]+)\{\s*text-transform/g)].map((m) => m[1].trim()), ['.pastille::first-letter']);
  // Une ombre étalée ici est un aplat ou un cerne net : jamais de flou.
  for (const [, ombre] of ECRAN.matchAll(/box-shadow: ([^;]+);/g)) {
    assert.match(ombre, /^(?:inset )?(?:0|[0-9]+px) 0 0 (?:[0-9]+px |100vmax )?var\(/, ombre);
  }
  for (const { selecteurs, corps: c } of regles(ECRAN)) {
    if (/#[0-9a-f]{3,8}\b|rgb\(|oklch\(/.test(c)) {
      assert.ok(selecteurs.every((s) => /^\.couleurs-oeuvre$/.test(s)), selecteurs.join(', '));
    }
  }
});

test('ce qui se touche fait 44 px : la cible du noyau, et chaque commande du site la prend', () => {
  assert.match(JETONS, /--cible: 2\.75rem;/);
  for (const s of ['.lien-seul', '.marque', '.bouton-theme', '.pied-liens a', '.erreur-lien', '.champ-case', '.champ-case label', '.choix label',
    '.une-recherche input', '.une-exemple a', '.rangee-suite', '.reglages-bouton', '.filtre-actif,\n.filtres-tout-retirer', '.page', '.a-l-affiche-titre a',
    '.camp-lien', '.critique-titre a', '.critique-adresse', '.divulgache-bouton', '.source']) {
    assert.match(corps(s), /min-height: var\(--cible\);/, s);
  }
  for (const s of ['.choix label', '.reglages-bouton', '.page', '.navigation a']) {
    assert.match(corps(s), /min-width: var\(--cible\);/, s);
  }
  // Un lien dans une phrase : la classe `lien` du noyau. Une ligne fait au moins 1 em, sa marge ajoute ce qui manque.
  assert.match(lire('mouvements/elements.css'), /\.lien \{ padding-block: calc\(\(var\(--cible\) - 1em\) \/ 2\); \}/);
  // Un lien sans classe est un oubli, sauf dans les titres, dont la règle est au-dessus : l'exemple, l'œuvre à l'affiche, une critique.
  const sansClasse = ['app.js', 'ecrire.js', 'pieces.js', 'vue-agregateur.js', 'vue-comptes.js', 'vue-rafales.js']
    .flatMap((nom) => [...lire(nom).matchAll(/el\('a', \{(?!\s*classe: )[^}]*/g)].map((m) => `${nom} ${m[0].match(/href: (\w+)/)?.[1]}`));
  assert.deepEqual(sansClasse, ['app.js adresseDUneOeuvre', 'app.js adresseDUneOeuvre', 'vue-agregateur.js adresseDUnTitre', 'vue-comptes.js adresseDesCritiques']);
  assert.match(corps('.rangee-bouton'), /width: var\(--cible\);\s+height: var\(--cible\);/);
  // La règle se touche en entier : ses points, plus petits et parfois serrés, n'ont pas à être visés.
  assert.match(corps('.echelle-piste'), /height: var\(--cible\);/);
  // Étroit : la navigation garde sa hauteur, les dix notes passent sur deux rangées de cinq, l'histogramme se couche en lignes.
  const etroit = NUE.indexOf('@media (max-width: 49rem) {\n  .entete-interieur');
  assert.match(corps('.navigation a', etroit), /min-height: var\(--cible\);/);
  assert.match(corps('.choix-note,\n  .choix-critere'), /repeat\(5, minmax\(var\(--cible\), 1fr\)\)/);
  assert.match(corps('.colonne', NUE.indexOf('@media (max-width: 36rem) {\n  .histogramme-colonnes')), /min-height: var\(--cible\);/);
});

test('la règle va toujours de 0 à 100 ; ses étiquettes ne sortent pas de l’écran', () => {
  for (const s of ['.echelle-point', '.echelle-moyenne', '.echelle-etiquette']) {
    assert.match(corps(s), /left: calc\(var\(--part\) \* 100%\);/, s);
  }
  assert.match(corps('.echelle-etiquette'), /translate: calc\(var\(--part\) \* -100%\) 0;/);
});

// ---------------------------------------------------------------------------------------------------------------
// La feuille et la page

test('chaque classe posée par la page a sa règle, et la feuille ne garde aucune classe morte', () => {
  const app = ['app.js', 'dom.js', 'ecrire.js', 'mouvement.js', 'pieces.js', 'vue-accueil-critique.js', 'vue-agregateur.js', 'vue-comptes.js',
    'vue-rafales.js', 'vue-synthese.js', 'vue-synthese-ia.js'].map(lire).join('\n');
  const sources = `${app}\n${lire('vignette.js')}\n${lire('index.html')}`;
  // Les classes posées en clair : classe: '…' ou `…` (sans les morceaux calculés), les deux branches d'un choix, classList, et la page.
  const posees = new Set();
  const garder = (liste) => {
    for (const mot of liste.replace(/\$\{[^}]*\}/g, ' ').replace(/\$\{[\s\S]*$/, ' ').split(/\s+/)) {
      if (/^[a-z][a-z0-9-]*[a-z0-9]$/.test(mot)) {
        posees.add(mot);
      }
    }
  };
  for (const motif of [/classe: '([^']*)'/g, /classe: `([^`]*)`/g, /classe: [^'`\n]*\? '([^']*)' : '([^']*)'/g,
    /classList\.(?:add|remove|toggle)\('([^']*)'/g, /className = `([^`]*)`/g, /class="([^"]*)"/g]) {
    for (const m of sources.matchAll(motif)) {
      garder(m[1]);
      garder(m[2] ?? '');
    }
  }
  assert.ok(posees.size > 150, `${posees.size} classes`);
  const noyau = ['elements', 'defilement', 'passages'].map((n) => lire(`mouvements/${n}.css`)).join('\n');
  const aUneRegle = (c) => new RegExp(`\\.${c}(?![a-z0-9-])`).test(`${NUE}\n${noyau}\n${lire('affiches.css')}\n${lire('scenes.css')}`);
  // Des repères sans style, nommés un par un : des conteneurs que l'on retrouve dans la page.
  const reperes = ['a-l-affiche-citation', 'a-l-affiche-note', 'accord-legende', 'accueil', 'bloc-criteres', 'bloc-note', 'bloc-pourquoi',
    'bloc-repartition', 'critiques-confiance', 'deja-vu', 'duel-points', 'duel-regle', 'ecrire', 'ecrire-tete', 'exemple-phrase', 'fiabilite-texte',
    'fiche', 'sans-note'];
  assert.deepEqual([...posees].filter((c) => !aUneRegle(c) && !reperes.includes(c)).sort(), []);
  assert.deepEqual(reperes.filter((c) => !posees.has(c) || aUneRegle(c)), [], 'repères encore utiles');
  assert.match(app, /dataset\.refusee = ''/);
  assert.match(NUE, /\[data-refusee\]\s*\{\s*outline:/);
  // Dans l'autre sens : chaque classe de la feuille est posée quelque part, en clair ou par une famille calculée (vignette.js).
  const familles = /^(?:teinte|part)-[0-9]+$/;
  const mortes = [...new Set([...NUE.matchAll(/\.([a-z][a-z0-9-]*)/g)].map((m) => m[1]))]
    .filter((c) => c !== 'svg' && !familles.test(c) && !new RegExp(`(?<![a-z0-9-])${c}(?![a-z0-9-])`).test(sources));
  assert.deepEqual(mortes, []);
});

test('l’impression : du noir, sans commandes ni affiches ; le bandeau de la démonstration reste, encadré', () => {
  assert.match(PAPIER, /\n {4}color: #000 !important;/);
  const caches = regles(PAPIER).find((r) => /display: none !important;/.test(r.corps)).selecteurs;
  for (const c of ['.navigation', '.filtres', '.reglages', '.formulaire', '.ecran-formulaire', '.affiche', '.rangee-boutons', '.fil', '.une-recherche']) {
    assert.ok(caches.includes(c), c);
  }
  assert.ok(!caches.includes('.bandeau'));
  assert.match(PAPIER, /\n {2}\.bandeau \{[^}]*border: 2px solid #000;/);
});

test('une marque qui n’est qu’un fond se redessine sur le papier et en couleurs forcées', () => {
  // L'impression retire tous les fonds, les couleurs forcées y mettent celui du système : une barre ou un point y disparaît, sauf
  // redessiné. La liste vient de la feuille : tout fond dont la taille ou la place est une part.
  const marques = regles(ECRAN).filter((r) => /var\(--part/.test(r.corps) && /\n\s*background: /.test(r.corps)).flatMap((r) => r.selecteurs);
  assert.ok(marques.length >= 9, marques.join(' '));
  const redessinees = (bloc, preuve) => new Set(regles(bloc).filter((r) => preuve.test(r.corps) && /background: /.test(r.corps)).flatMap((r) => r.selecteurs));
  const papier = redessinees(PAPIER, /print-color-adjust: exact;/);
  const forcees = redessinees(FORCEES, /forced-color-adjust: none;/);
  for (const m of [...marques, '.frise-ecartee', '.regle::before', '.echelle-piste::before', '.temoin-allume']) {
    // La page où l'on écrit ne s'imprime pas : sa jauge n'a pas à se voir sur le papier.
    assert.ok(papier.has(m) || m === '.jauge-remplissage', `impression : ${m}`);
    assert.ok(forcees.has(m), `couleurs forcées : ${m}`);
  }
  for (const bloc of [PAPIER, FORCEES]) {
    const avecContour = regles(bloc).filter((r) => /border: 1px solid/.test(r.corps)).flatMap((r) => r.selecteurs);
    assert.ok(avecContour.includes('.barre') && avecContour.includes('.balance-fleau'));
  }
  assert.match(FORCEES, /\.choix input:checked \+ label \{\s+outline: 3px solid Highlight;/);
});

test('rien ne saute au chargement : l’amorce prend un écran entier, et la barre de défilement a toujours sa place', () => {
  assert.match(corps('.chargement'), /\n {2}min-height: 100vh;/);
  assert.match(corps('html'), /\n {2}scrollbar-gutter: stable;/);
  assert.match(corps('.squelette-affiche'), /aspect-ratio: 2 \/ 3;/);
  assert.match(corps('.affiche'), /aspect-ratio: 2 \/ 3;/);
});

test('ce qui reçoit le focus ou qu’on fait défiler ne se cache pas sous l’en-tête collant (WCAG 2.4.11)', () => {
  assert.match(corps('html'), /\n {2}scroll-padding-top: calc\(var\(--entete\) \+ [0-9.]+rem\);/);
  const libre = NUE.indexOf('@media (max-height: 32rem), (max-width: 49rem) {');
  assert.ok(libre !== -1);
  assert.match(corps('.entete', libre), /position: static;/);
  assert.match(corps('html', libre), /scroll-padding-top: 1rem;/);
});

test('le tableau des critères tient dans 320 px : la barre cède sa place, les nombres jamais', () => {
  assert.match(corps('.barre,\n.balance-fleau,\n.jauge'), /\n {2}min-width: 0;/);
  assert.match(corps('.tableau-barres :is(th, td):nth-child(2)', NUE.indexOf('@media (max-width: 22rem) {')), /display: none;/);
});

test('un bouton radio transparent couvre son étiquette, au lieu de tomber dans un coin de sa liste', () => {
  assert.match(corps('.choix'), /position: relative;/);
  const bouton = corps('.choix input');
  for (const regle of ['position: absolute;', 'inset: 0;', 'width: 100%;', 'height: 100%;', 'min-height: 0;', 'opacity: 0;']) {
    assert.ok(bouton.includes(regle), regle);
  }
  assert.match(corps('.choix input:focus-visible + label'), /outline: 2px solid/);
  for (const { selecteurs, corps: c } of regles(NUE)) {
    if (selecteurs.some((s) => /\binput\b/.test(s))) {
      assert.doesNotMatch(c, /width: 1px;/, selecteurs.join(', '));
    }
  }
});

test('un sélecteur récent est seul dans sa règle : inconnu du navigateur, il n’emporte que lui', () => {
  const recents = [...NUE.matchAll(/([^{}]+)\{/g)].map((m) => m[1].trim()).filter((s) => /:has\(|::-[a-z]/.test(s));
  assert.ok(recents.length >= 1);
  for (const selecteur of recents) {
    assert.doesNotMatch(selecteur, /,/, selecteur);
  }
});

test('le texte d’une critique ne dépasse pas 80 caractères par ligne (WCAG 1.4.8) ; sur un téléphone, une seule colonne', () => {
  const [, mesure] = corps('.critique-texte').match(/max-width: ([0-9]+)ch;/);
  assert.ok(Number(mesure) >= 55 && Number(mesure) <= 72, `${mesure}ch`);
  assert.match(corps('.camps,\n  .duel-brefs,\n  .controles'), /grid-template-columns: minmax\(0, 1fr\);/);
  assert.match(corps('.fiche-colonnes', NUE.indexOf('@media (max-width: 49rem) {\n  .fiche-tete')), /grid-template-columns: minmax\(0, 1fr\);/);
});
