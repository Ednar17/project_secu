// Passer les pages du dépôt au crible du niveau AA, dans un vrai navigateur sans fenêtre : ce qui se mesure, et rien d'autre.
//
// L'image : un contrôle technique. La machine mesure les freins et les phares ; elle ne dit pas si la conduite est agréable. Un lecteur
// d'écran et une personne qui s'en sert restent nécessaires.
//
// Lancement : node outils/auditer-acces.js [mot du nom d'une page]
//
//   couleurs    chaque texte visible sur son vrai fond, dans les deux thèmes : 4,5, ou 3 s'il est grand (1.4.3) ; le bord d'un champ : 3 (1.4.11)
//   défilement  les mêmes textes pendant qu'on fait défiler : ce que le doigt arrête à mi-chemin doit se lire aussi (1.4.3)
//   cibles      ce qui se touche : 24 points au moins (2.5.8), et 44, notre règle ; un lien au milieu d'une phrase est à part
//   noms        une commande a un nom et un rôle (4.1.2), une image aussi (1.1.1) ; une langue, un titre, un h1, un <main> ; aucun lien d'aria brisé
//   clavier     de vraies touches Tab, à l'aller et au retour : tout s'atteint (2.1.1), rien ne retient (2.1.2), dans l'ordre (2.4.3), et l'on voit
//               où l'on est (2.4.7), sans rien par-dessus (2.4.11)
//   largeur     à 320 points, rien ne dépasse sur le côté (1.4.10)
//   calme       « moins de mouvement » demandé au système : aucune animation ne dure

import { conduire } from './navigateur.js';
import { demarrer } from './serveur.js';

/** Les pages, et les gestes qui y ouvrent une autre vue (une expression jouée dans la page). */
const PAGES = [
  ['exemple', '/exemple/index.html', ''],
  ['exemple, liste vide', '/exemple/index.html', "document.querySelectorAll('.achat button').forEach((b) => b.click())"],
  ['exemple, aide', '/exemple/index.html#/aide', ''],
  ['transitions', '/exemple/transitions.html', ''],
  ['transitions, une fiche', '/exemple/transitions.html#/carnet/7', ''],
  ['recettes, pendule', '/recettes/index.html', ''],
  ['recettes, dessin', '/recettes/index.html', "document.getElementById('onglet-dessin').click()"],
  ['recettes, article', '/recettes/index.html', "document.getElementById('onglet-article').click()"],
  ['mouvements', '/exemple/mouvements.html', ''],
  ['carnet', '/exemple/carnet.html', ''],
  ['carnet, une fiche', '/exemple/carnet.html', "document.querySelector('.carnet-lieu').click()"],
  ['lieu', '/exemple/lieux/baie.html', ''],
];

const attendre = (ms) => new Promise((resoudre) => {
  setTimeout(resoudre, ms);
});

/* Ce qui suit, jusqu'à la ligne, est joué dans la page : la fonction y est envoyée en texte. */

function outiller() {
  const toile = new OffscreenCanvas(1, 1).getContext('2d', { willReadFrequently: true });
  /** N'importe quelle écriture d'une couleur, en rouge, vert, bleu (0 à 255) et transparence (0 à 1). */
  const lire = (couleur) => {
    toile.clearRect(0, 0, 1, 1);
    toile.fillStyle = couleur;
    toile.fillRect(0, 0, 1, 1);
    const [r, v, b, a] = toile.getImageData(0, 0, 1, 1).data;
    return [r, v, b, a / 255];
  };
  const poser = ([r, v, b, a], dessous) => [r, v, b].map((c, i) => c * a + dessous[i] * (1 - a));
  const luminance = (rvb) => rvb.map((c) => c / 255).map((c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4))
    .reduce((somme, c, i) => somme + c * [0.2126, 0.7152, 0.0722][i], 0);
  const contraste = (a, b) => {
    const [haut, bas] = [luminance(a), luminance(b)].sort((x, y) => y - x);
    return (haut + 0.05) / (bas + 0.05);
  };
  /** Le fond d'un élément, toutes les couches posées l'une sur l'autre ; null si une image s'en mêle. */
  const fondDe = (element) => {
    const couches = [];
    for (let n = element; n !== null; n = n.parentElement) {
      const { backgroundColor, backgroundImage } = getComputedStyle(n);
      if (backgroundImage !== 'none') {
        return null;
      }
      const couche = lire(backgroundColor);
      couches.push(couche);
      if (couche[3] === 1) {
        break;
      }
      // Un décor glissé derrière lui par son parent (la pastille d'un choix) est son fond aussi.
      const { left, right, top, bottom } = n.getBoundingClientRect();
      const [x, y] = [(left + right) / 2, (top + bottom) / 2];
      const decor = [...(n.parentElement?.children ?? [])].find((d) => {
        const boite = d.getBoundingClientRect();
        return d !== n && d.matches('[aria-hidden="true"]:not([hidden])') && Number(getComputedStyle(d).zIndex) < 0
          && x > boite.left && x < boite.right && y > boite.top && y < boite.bottom;
      });
      if (decor !== undefined) {
        couches.push(lire(getComputedStyle(decor).backgroundColor));
      }
    }
    return couches.reverse().reduce((dessous, couche) => poser(couche, dessous), lire('Canvas').slice(0, 3));
  };
  const dire = (n) => {
    const nom = (n.getAttribute('aria-label') ?? n.textContent).trim().replace(/\s+/g, ' ').slice(0, 30);
    const dans = n.closest('.vignette')?.id;
    return `${dans ? `#${dans} ` : ''}${n.localName}${n.id ? `#${n.id}` : ''}${n.classList.length > 0 ? `.${[...n.classList].join('.')}` : ''}${nom ? ` « ${nom} »` : ''}`;
  };
  const COMMANDES = 'a[href], button, input, select, textarea, summary, [tabindex], [role="button"], [role="tab"]';
  const seVoit = (n) => n.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true, contentVisibilityAuto: false }) && n.getClientRects().length > 0;
  // Une fenêtre ouverte tient le reste de la page à l'écart. Même transparente, une commande s'atteint au clavier.
  const commandes = () => [...(document.querySelector('dialog:modal') ?? document).querySelectorAll(COMMANDES)].filter((n) => n.checkVisibility({ checkVisibilityCSS: true }) && n.getClientRects().length > 0 && !n.disabled && n.closest('[inert]') === null);
  /** Le contraste d'un texte sur son vrai fond, et ce qu'il faut ; null si le fond est une image. */
  const mesurer = (parent) => {
    const style = getComputedStyle(parent);
    const dessin = parent.closest('svg');
    const fond = fondDe(dessin?.querySelector('.cadran-face') ? dessin : parent);
    if (fond === null) {
      return null;
    }
    const encre = lire(dessin === null ? style.color : style.fill);
    for (let p = parent; p !== null; p = p.parentElement) {
      encre[3] *= Number(getComputedStyle(p).opacity);
    }
    const taille = Number.parseFloat(style.fontSize);
    const exige = taille >= 24 || (taille >= 18.66 && Number(style.fontWeight) >= 700) ? 3 : 4.5;
    return { obtenu: contraste(poser(encre, fond), fond), exige };
  };
  /** Les éléments qui portent un texte visible, sous `racine`. */
  const porteurs = (racine) => {
    const trouves = new Set();
    const parcours = document.createTreeWalker(racine, NodeFilter.SHOW_TEXT);
    for (let n = parcours.nextNode(); n !== null; n = parcours.nextNode()) {
      const parent = n.parentElement;
      if (n.data.trim() !== '' && seVoit(parent) && parent.closest(':disabled, [aria-disabled="true"], option, script, style') === null) {
        trouves.add(parent);
      }
    }
    return [...trouves];
  };
  // La liste des commandes, relue une fois par parcours : sur trois cents carnets, la refaire à chaque touche prendrait des minutes.
  const ranger = () => {
    globalThis.__acces.rangs = new Map(commandes().map((n, rang) => [n, rang]));
    return commandes().filter((n) => n.tabIndex >= 0).map((n) => [globalThis.__acces.rangs.get(n), dire(n), n.type === 'radio' ? n.name : null]);
  };
  // Ce que le navigateur se dispense de dessiner hors de l'écran compte aussi.
  const tout = new CSSStyleSheet();
  tout.replaceSync('* { content-visibility: visible !important; }');
  document.adoptedStyleSheets = [...document.adoptedStyleSheets, tout];
  globalThis.__acces = { ranger, lire, poser, contraste, fondDe, dire, commandes, seVoit, mesurer, porteurs };
}

function relever() {
  const { lire, poser, contraste, fondDe, dire, commandes, seVoit, mesurer, porteurs } = globalThis.__acces;
  const defauts = new Set();
  const nonMesures = new Set();
  let textes = 0;
  // Les textes, sur leur fond.
  for (const parent of porteurs(document.body)) {
    const mesure = mesurer(parent);
    if (mesure === null) {
      nonMesures.add(`texte sur une image : ${dire(parent)}`);
      continue;
    }
    textes += 1;
    if (mesure.obtenu < mesure.exige) {
      defauts.add(`1.4.3 contraste ${mesure.obtenu.toFixed(2)} : ${dire(parent)}`);
    }
  }
  // Le bord des champs : c'est lui qui dit où écrire.
  for (const champ of document.querySelectorAll('input:not([type="checkbox"], [type="radio"], [type="range"], [type="hidden"]), select, textarea')) {
    const dehors = fondDe(champ.parentElement);
    if (seVoit(champ) && !champ.disabled && dehors !== null) {
      const { borderTopColor, borderTopWidth, borderBottomColor, borderBottomWidth, backgroundColor } = getComputedStyle(champ);
      const obtenu = Math.max(contraste(poser(lire(backgroundColor), dehors), dehors),
        ...[[borderTopColor, borderTopWidth], [borderBottomColor, borderBottomWidth]].map(([c, l]) => (l === '0px' ? 1 : contraste(poser(lire(c), dehors), dehors))));
      if (obtenu < 3) {
        defauts.add(`1.4.11 bord ${obtenu.toFixed(2)} : ${dire(champ)}`);
      }
    }
  }
  // Ce qui se touche.
  for (const n of commandes()) {
    if (n.matches('[tabindex="-1"]:not([role="tab"]), [role="tabpanel"], [role="region"]') || (!n.matches('a, button, input, select, textarea, summary, [role]'))) {
      continue;
    }
    const style = getComputedStyle(n);
    const dansUnePhrase = style.display === 'inline' && [...n.parentElement.childNodes].some((v) => v !== n && v.nodeType === 3 && v.data.trim().length > 1);
    if (dansUnePhrase) {
      continue;
    }
    const boites = [n, ...(n.labels ?? [])].map((b) => b.getBoundingClientRect());
    const largeur = Math.max(...boites.map((b) => b.width));
    const hauteur = Math.max(...boites.map((b) => b.height));
    const cote = Math.min(largeur, hauteur);
    if (cote < 43.5) {
      defauts.add(`${cote < 24 ? '2.5.8' : 'règle 44'} cible ${Math.round(largeur)} × ${Math.round(hauteur)} : ${dire(n)}`);
    }
  }
  // Les points d'un défilé, fabriqués par le navigateur : ils ne sont pas dans la page, mais le doigt les cherche.
  for (const n of document.querySelectorAll('*')) {
    if ((getComputedStyle(n).scrollMarkerGroup ?? 'none') !== 'none') {
      for (const enfant of n.children) {
        const { width, height } = getComputedStyle(enfant, '::scroll-marker');
        if (Math.min(Number.parseFloat(width), Number.parseFloat(height)) < 43.5) {
          defauts.add(`règle 44 cible ${width} × ${height} : un point de ${dire(n)}`);
          break;
        }
      }
    }
  }
  // La page elle-même.
  const compter = (selecteur) => [...document.querySelectorAll(selecteur)].filter(seVoit).length;
  if (!document.documentElement.lang) defauts.add('3.1.1 pas de langue');
  if (document.title.trim() === '') defauts.add('2.4.2 pas de titre');
  if (compter('main') !== 1) defauts.add(`1.3.1 ${compter('main')} <main> visible(s)`);
  if (compter('h1') !== 1) defauts.add(`1.3.1 ${compter('h1')} h1 visible(s)`);
  let niveau = 0;
  for (const titre of [...document.querySelectorAll('h1, h2, h3, h4, h5, h6')].filter(seVoit)) {
    const rang = Number(titre.localName[1]);
    if (rang > niveau + 1) defauts.add(`1.3.1 titre de rang ${rang} après un rang ${niveau} : ${dire(titre)}`);
    niveau = rang;
  }
  const ids = [...document.querySelectorAll('[id]')].map((n) => n.id);
  for (const id of new Set(ids.filter((id, rang) => ids.indexOf(id) !== rang))) defauts.add(`4.1.2 id en double : ${id}`);
  for (const attribut of ['aria-labelledby', 'aria-describedby', 'aria-controls', 'aria-owns', 'for']) {
    for (const n of document.querySelectorAll(`[${attribut}]`)) {
      for (const id of n.getAttribute(attribut).split(/\s+/)) {
        if (document.getElementById(id) === null) defauts.add(`4.1.2 ${attribut} vers rien (${id}) : ${dire(n)}`);
      }
    }
  }
  if (innerWidth <= 320 && document.documentElement.scrollWidth > innerWidth) {
    defauts.add(`1.4.10 la page fait ${document.documentElement.scrollWidth} points de large dans un écran de ${innerWidth}`);
  }
  return { defauts: [...defauts], nonMesures: [...nonMesures], textes };
}

/** Fait défiler la page par petits pas, et garde le pire contraste de chaque texte que le défilement anime. */
async function releverEnDefilant() {
  const { dire, mesurer, porteurs } = globalThis.__acces;
  const image = () => new Promise((resoudre) => {
    requestAnimationFrame(() => requestAnimationFrame(resoudre));
  });
  const pires = new Map();
  const PAS = 120;
  for (let haut = 0; haut < document.documentElement.scrollHeight - innerHeight + PAS; haut += PAS) {
    scrollTo({ top: haut, behavior: 'instant' });
    await image();
    const toutes = document.getAnimations();
    const enTemps = new Set(toutes.filter((a) => a.timeline instanceof DocumentTimeline && a.playState === 'running').map((a) => a.effect.target));
    for (const cible of new Set(toutes.filter((a) => a.timeline !== null && !(a.timeline instanceof DocumentTimeline)).map((a) => a.effect.target))) {
      const { top, bottom } = cible.getBoundingClientRect();
      if (bottom <= 0 || top >= innerHeight) {
        continue;
      }
      for (const parent of porteurs(cible)) {
        const place = parent.getBoundingClientRect();
        let passager = false; // un fondu de quelques images, lancé par une horloge : le doigt ne peut pas l'arrêter
        for (let p = parent; p !== null; p = p.parentElement) {
          passager ||= enTemps.has(p);
        }
        const mesure = passager || place.bottom <= 0 || place.top >= innerHeight ? null : mesurer(parent);
        if (mesure !== null && mesure.obtenu < mesure.exige) {
          pires.set(parent, Math.min(mesure.obtenu, pires.get(parent) ?? Infinity));
        }
      }
    }
  }
  scrollTo({ top: 0, behavior: 'instant' });
  await image();
  return [...pires].map(([parent, pire]) => `1.4.3 contraste ${pire.toFixed(2)} pendant le défilement : ${dire(parent)}`);
}

/** Où est le focus, et se voit-il ? */
function relireLeFocus() {
  const { lire, poser, contraste, fondDe, dire, rangs } = globalThis.__acces;
  const n = document.activeElement;
  if (n === null || n === document.body || n === document.documentElement) {
    return null;
  }
  // Un bouton radio transparent, dans son étiquette : c'est elle qu'on voit, et qui doit porter le contour.
  const montre = (getComputedStyle(n).opacity === '0' ? n.closest('label') : null) ?? n;
  // Un bouton ou un point de défilé, fabriqué par le navigateur : la page ne voit que l'élément qui le porte. On cherche lequel a le contour.
  const portes = n.matches(':focus') ? [] : [...['inline-start', 'inline-end', 'block-start', 'block-end'].map((cote) => getComputedStyle(n, `::scroll-button(${cote})`)),
    ...[...n.children].map((enfant) => getComputedStyle(enfant, '::scroll-marker'))];
  const { outlineStyle, outlineWidth, outlineColor, outlineOffset, boxShadow } = portes.find((s) => s.outlineStyle !== 'none') ?? getComputedStyle(montre);
  const { left, top, right, bottom, width, height } = n.getBoundingClientRect();
  const fond = fondDe(Number.parseFloat(outlineOffset) >= 0 && montre.parentElement ? montre.parentElement : montre);
  const contour = outlineStyle !== 'none' && Number.parseFloat(outlineWidth) >= 1;
  const force = contour && fond !== null && outlineStyle !== 'auto' ? contraste(poser(lire(outlineColor), fond), fond) : null;
  // Quelques points de l'élément : un seul de visible suffit au niveau AA.
  const points = [0.02, 0.5, 0.98].flatMap((x) => [0.1, 0.5, 0.9].map((y) => [left + width * x, top + height * y]))
    .filter(([x, y]) => x >= 0 && y >= 0 && x < innerWidth && y < innerHeight);
  const vus = points.filter(([x, y]) => {
    const dessus = document.elementFromPoint(x, y);
    return dessus !== null && (n.contains(dessus) || dessus.contains(n) || [...(n.labels ?? [])].some((l) => l.contains(dessus)));
  });
  return { rang: rangs.get(n) ?? -1, qui: dire(n), contour: contour || boxShadow !== 'none', force, cache: vus.length === 0,
    place: [left, top, right, bottom].map(Math.round), radio: n.type === 'radio' ? n.name : null };
}

/* ------------------------------------------------------------------------------------------------------------------ */

const jouer = (page, fonction) => page.jouer(`(${fonction})()`);

/** Le système et la page, dans le même thème. */
async function poserLeTheme(page, theme, mouvement) {
  await page.demander('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: theme === 'clair' ? 'light' : 'dark' }, { name: 'prefers-reduced-motion', value: mouvement }] });
  await page.jouer(`document.documentElement.setAttribute('data-theme', '${theme}'), 0`);
  await attendre(400);
}

async function touche(page, key, code, modifiers = 0) {
  for (const type of ['rawKeyDown', 'keyUp']) {
    await page.demander('Input.dispatchKeyEvent', { type, key, code: key, windowsVirtualKeyCode: code, modifiers });
  }
}

/** Les noms et les rôles tels que le navigateur les donne à un lecteur d'écran. */
async function lireLesNoms(page) {
  const { nodes } = await page.demander('Accessibility.getFullAXTree');
  const defauts = [];
  const A_NOMMER = new Set(['button', 'link', 'textbox', 'searchbox', 'spinbutton', 'slider', 'checkbox', 'radio', 'switch', 'combobox', 'listbox', 'tab',
    'tabpanel', 'dialog', 'image', 'img', 'ColorWell', 'navigation', 'group', 'progressbar', 'meter']);
  for (const n of nodes.filter(({ ignored }) => !ignored)) {
    const role = n.role?.value;
    const focusable = n.properties?.find(({ name }) => name === 'focusable')?.value.value === true;
    const vide = !n.name?.value?.trim();
    if (vide && ((A_NOMMER.has(role) && role !== 'group') || (focusable && role !== 'RootWebArea'))) {
      // Le groupe des points d'un défilé est au navigateur : aucune page ne peut le nommer. Ses points, eux, ont un nom.
      const { node } = await page.demander('DOM.describeNode', { backendNodeId: n.backendDOMNodeId });
      if (node.pseudoType === 'scroll-marker-group') {
        continue;
      }
      defauts.push(`${/ima?ge?/.test(role) ? '1.1.1' : '4.1.2'} sans nom : ${role} (nœud ${n.backendDOMNodeId})`);
    }
    if (focusable && ['generic', 'none', undefined].includes(role)) {
      defauts.push(`4.1.2 atteignable au clavier, sans rôle : « ${n.name?.value} »`);
    }
  }
  return defauts;
}

/** Tab jusqu'au bout, puis Maj+Tab jusqu'au début. */
async function parcourir(page) {
  const defauts = new Set();
  const attendues = await page.jouer('__acces.ranger()');
  const limite = attendues.length + 10;
  for (const [sens, modifiers] of [['Tab', 0], ['Maj+Tab', 8]]) {
    // Une fenêtre qui s'ouvre a déjà donné le focus à une commande.
    const vus = [await jouer(page, relireLeFocus)].filter((ici) => ici !== null);
    for (let k = 0; k < limite; k += 1) {
      await touche(page, 'Tab', 9, modifiers);
      const ici = await jouer(page, relireLeFocus);
      if (ici === null) {
        break;
      }
      vus.push(ici);
      if (!ici.contour) defauts.add(`2.4.7 focus invisible : ${ici.qui}`);
      if (ici.force !== null && ici.force < 3) defauts.add(`1.4.11 contour du focus ${ici.force.toFixed(2)} : ${ici.qui}`);
      if (ici.cache) defauts.add(`2.4.11 focus caché (${sens}, ${ici.place}) : ${ici.qui}`);
    }
    if (vus.length >= limite) {
      defauts.add(`2.1.2 ${sens} ne sort pas de la page après ${limite} touches (dernière : ${vus.at(-1).qui})`);
    }
    const rangs = vus.map(({ rang }) => rang).filter((r) => r >= 0);
    if (rangs.some((r, k) => k > 0 && (sens === 'Tab' ? r < rangs[k - 1] : r > rangs[k - 1]))) {
      defauts.add(`2.4.3 ${sens} ne suit pas l’ordre de la page`);
    }
    for (const [rang, qui, groupe] of attendues) {
      if (!rangs.includes(rang) && !(groupe !== null && vus.some((v) => v.radio === groupe))) {
        defauts.add(`2.1.1 ${sens} n’atteint pas : ${qui}`);
      }
    }
  }
  return [[...defauts], attendues.length];
}

const filtre = process.argv[2] ?? '';
const { serveur, adresse } = await demarrer({ port: 0 });
let total = 0;
try {
  for (const [nom, chemin, geste] of PAGES.filter(([n]) => n.includes(filtre))) {
    const trouves = new Map();
    const noter = (ou, defauts) => defauts.forEach((d) => trouves.set(d, [...(trouves.get(d) ?? []), ou]));
    let resume = '';
    for (const calme of [true, false]) {
      const page = await conduire(`${adresse}${chemin}`, { calme });
      try {
        await page.demander('Emulation.setFocusEmulationEnabled', { enabled: true });
        await jouer(page, outiller);
        await attendre(300);
        await page.jouer(`${geste || '0'}, 0`);
        await attendre(900);
        // Les couleurs et les tailles se mesurent sans mouvement : à mi-fondu, un texte est pâle, et ce n'est pas un défaut. Le clavier, avec.
        for (const [largeur, hauteur] of [[1280, 900], [320, 640]]) {
          await page.demander('Emulation.setDeviceMetricsOverride', { width: largeur, height: hauteur, deviceScaleFactor: 1, mobile: false });
          await attendre(200);
          if (!calme) {
            for (const theme of ['clair', 'sombre']) {
              await poserLeTheme(page, theme, 'no-preference');
              noter(`${theme} ${largeur}`, await jouer(page, releverEnDefilant));
            }
            const [defauts, combien] = await parcourir(page);
            noter(`clavier ${largeur}`, defauts);
            resume += `, ${combien} commandes au clavier`;
            continue;
          }
          for (const theme of ['clair', 'sombre']) {
            await poserLeTheme(page, theme, 'reduce');
            const { defauts, nonMesures, textes } = await jouer(page, relever);
            noter(`${theme} ${largeur}`, defauts);
            resume = `${textes} textes mesurés, ${nonMesures.length} sur une image`;
          }
        }
        if (calme) {
          noter('noms', await lireLesNoms(page));
          const restent = await page.jouer(`document.getAnimations().filter((a) => a.playState === 'running' && a.timeline instanceof DocumentTimeline
            && a.effect.getComputedTiming().activeDuration > 100).map((a) => (a.animationName ?? a.transitionProperty ?? 'animation') + ' sur ' + __acces.dire(a.effect.target))`);
          noter('calme', restent.map((r) => `mouvement malgré « moins de mouvement » : ${r}`));
        }
        noter('console', page.erreurs);
      } finally {
        await page.fermer();
      }
    }
    console.log(`${nom} : ${trouves.size} défaut(s) ; ${resume}`);
    trouves.forEach((ou, defaut) => console.log(`  ${defaut}   [${ou.join(', ')}]`));
    total += trouves.size;
  }
  console.log(`\n${total} défaut(s).`);
  process.exitCode = total > 0 ? 1 : 0;
} finally {
  serveur.close();
  serveur.closeAllConnections?.();
}
