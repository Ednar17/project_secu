// Le dessin dans ce navigateur : ici, le juge n'est pas une valeur écrite d'avance mais le navigateur lui-même, qui sait déjà
// composer des matrices, suivre une accélération, mélanger des couleurs et mesurer un tracé.

import { depuisOklch, lireCouleur, melangerCouleurs, oklab } from '../../graphique/couleur.js';
import { aplatir, leLongDe, passerPar, tracer, tracerCourbes } from '../../graphique/courbes.js';
import { couleurCalculee, densite, mouvement } from '../../graphique/ecran.js';
import { empreinte } from '../../graphique/hasard.js';
import { animer } from '../../graphique/images.js';
import { TOUR, agrandissement, appliquer, composer, deplacement, inverser, rotation } from '../../graphique/maths.js';
import { acceleration } from '../../graphique/mouvement.js';
import { peindre, teintes } from '../../graphique/toile.js';
import { el, portee, signal } from '../../noyau/noyau.js';
import { svg } from '../../noyau/svg.js';
import { paysage } from '../../recettes/paysage.js';
import { creerHasard } from '../commun/hasard.js';
import { egal, leve, proche, vrai } from '../commun/verifier.js';
import { REFERENCES } from '../graphique/references.js';

const T = REFERENCES.tolerances;

/** Un essai qui n'a pas pu se jouer ici le dit, au lieu de passer pour bon. */
export class Saute extends Error {}

const sauterSi = (condition, raison) => {
  if (condition) {
    throw new Saute(raison);
  }
};

const demanderUneImage = window.requestAnimationFrame.bind(window);

/** Attend `combien` images de l'écran. Un navigateur n'en donne aucune à une page cachée : l'essai est alors sauté. */
async function attendreDesImages(combien) {
  for (let k = 0; k < combien; k += 1) {
    const venue = await new Promise((resoudre) => {
      const trop = setTimeout(() => resoudre(false), 400);
      demanderUneImage(() => {
        clearTimeout(trop);
        resoudre(true);
      });
    });
    sauterSi(!venue, 'page cachée : le navigateur ne donne pas d’images');
  }
}

export function essaisDuGraphiqueAuNavigateur({ test, racine }) {
  const h = creerHasard(77);
  const nombre = (min, max) => min + ((max - min) * h.entier(0, 1e6)) / 1e6;
  const deuxDimensions = (largeur = 1, hauteur = 1) => Object.assign(document.createElement('canvas'), { width: largeur, height: hauteur })
    .getContext('2d', { willReadFrequently: true });
  const pinceau = deuxDimensions();
  /** Les trois octets que l'écran montre pour une couleur. */
  const octets = (couleur) => {
    pinceau.fillStyle = '#123456';
    pinceau.fillStyle = couleur;
    pinceau.fillRect(0, 0, 1, 1);
    return [...pinceau.getImageData(0, 0, 1, 1).data.slice(0, 3)];
  };
  const enOctets = (hexa) => lireCouleur(hexa).map((c) => c * 255);
  const teinteAuHasard = () => `#${h.entier(0, 0xffffff).toString(16).padStart(6, '0')}`;

  test('dessin : les matrices, contre DOMMatrix', () => {
    for (let k = 0; k < 300; k += 1) {
      const suite = Array.from({ length: h.entier(1, 5) }, () => [() => deplacement(nombre(-500, 500), nombre(-500, 500)),
        () => rotation(nombre(-7, 7)), () => agrandissement(nombre(0.2, 4), nombre(-3, -0.2))][h.entier(0, 2)]());
      const juge = suite.reduce((m, n) => m.multiply(new DOMMatrix([...n])), new DOMMatrix());
      const lire = (m) => [m.a, m.b, m.c, m.d, m.e, m.f];
      const matrice = composer(...suite);
      const point = [nombre(-900, 900), nombre(-900, 900)];
      proche([...matrice], lire(juge), 1e-7, 'composer');
      proche([...inverser(matrice)], lire(juge.inverse()), 1e-7, 'inverser');
      const { x, y } = juge.transformPoint(new DOMPoint(...point));
      proche([...appliquer(matrice, point)], [x, y], 1e-7, 'appliquer');
    }
  });

  test('dessin : les accélérations, contre cubic-bezier() de ce navigateur', () => {
    for (const courbe of [[0.25, 0.1, 0.25, 1], [0.42, 0, 0.58, 1], [0.2, 0.7, 0.2, 1], [0.34, 1.56, 0.64, 1], [0.7, -0.4, 0.4, 1.4]]) {
      const effet = new KeyframeEffect(null, null, { duration: 1000, fill: 'both', easing: `cubic-bezier(${courbe})` });
      const animation = new Animation(effet);
      const notre = acceleration(...courbe);
      for (let ms = 0; ms <= 1000; ms += 25) {
        animation.currentTime = ms;
        proche(notre(ms / 1000), effet.getComputedTiming().progress, T.acceleration, `cubic-bezier(${courbe}) à ${ms} ms`);
      }
    }
  });

  test('dessin : les mélanges de couleurs, contre color-mix() et oklch() de ce navigateur', () => {
    const temoin = racine.appendChild(document.createElement('p'));
    for (let k = 0; k < 200; k += 1) {
      const [a, b, t] = [teinteAuHasard(), teinteAuHasard(), h.entier(0, 100)];
      temoin.style.color = `color-mix(in oklab, ${a}, ${b} ${t}%)`;
      const calcule = getComputedStyle(temoin).color;
      const [de, vers] = [oklab(a), oklab(b)];
      proche(de.map((v, i) => v + ((vers[i] - v) * t) / 100), calcule.match(/-?[\d.]+(?:e-?\d+)?/g).map(Number), 1e-4, calcule);
      proche(enOctets(melangerCouleurs(a, b, t / 100)), octets(calcule), T.couleur_ecran, `${a} et ${b} à ${t} %`);
    }
    // Des couleurs que l'écran a : au-delà, ce navigateur coupe les canaux, alors que nous baissons la vivacité.
    for (let k = 0; k < 200; k += 1) {
      const [clarte, vivacite, teinte] = [nombre(0.45, 0.8), nombre(0, 0.08), nombre(0, TOUR)];
      proche(enOctets(depuisOklch([clarte, vivacite, teinte])), octets(`oklch(${clarte} ${vivacite} ${teinte}rad)`), T.couleur_ecran);
    }
  });

  test('dessin : un tracé écrit une fois sert à <path> et à Path2D ; le navigateur en trouve la même longueur', () => {
    const points = [[10, 40], [60, 5], [70, 70], [150, 60], [152, 20], [240, 45]];
    const courbes = passerPar(points);
    const ligne = courbes.flatMap((c, i) => aplatir(c, 0.02).slice(i === 0 ? 0 : 1));
    const [trace, brise] = [svg('path', { d: tracerCourbes(courbes, { decimales: 3 }) }), svg('path', { d: tracer(ligne, { decimales: 3 }) })];
    racine.append(svg('svg', { viewBox: '0 0 250 80' }, [trace, brise]));
    const total = trace.getTotalLength();
    proche(brise.getTotalLength(), total, 0.05, 'longueur');
    const avancer = leLongDe(ligne);
    for (let part = 0; part <= 1; part += 0.05) {
      const { x, y } = trace.getPointAtLength(part * total);
      proche(avancer(part), [x, y], 0.1, `à ${Math.round(part * 100)} %`);
    }
    const chemin = new Path2D(trace.getAttribute('d'));
    // Un bout rond : le premier et le dernier point seraient sinon juste sur le bord du trait.
    Object.assign(pinceau, { lineWidth: 0.5, lineCap: 'round' });
    for (const [x, y] of points) {
      vrai(pinceau.isPointInStroke(chemin, x, y), `le tracé passe par ${x}, ${y}`);
    }
  });

  test('dessin : la même graine rend les mêmes points d’écran, tous', () => {
    const vue = (graine) => {
      const toile = deuxDimensions(300, 150);
      paysage(toile, 300, 150, { graine, haut: '#0b1030', bas: '#e8a27c', terre: '#101a24', etoile: '#fff6e0' });
      return empreinte(toile.getImageData(0, 0, 300, 150).data.join());
    };
    const premiere = vue(2026);
    egal([vue(2026), vue(2026) === vue(2027)], [premiere, false]);
  });

  test('dessin : une toile dans la vraie page, à sa taille, repeinte une fois par image, et une seule boucle', async () => {
    await attendreDesImages(1);
    let demandes = 0;
    window.requestAnimationFrame = (action) => {
      demandes += 1;
      return demanderUneImage(action);
    };
    const permis = mouvement.regarder();
    mouvement.ecrire(true);
    const toile = el('canvas', { 'aria-label': 'Témoin' });
    toile.style.cssText = 'display: block; width: 120px; height: 80px';
    racine.append(toile);
    const [marche, tours] = [signal(true), signal(0)];
    const vus = [];
    const { liberer } = portee(() => {
      peindre(toile, (_, largeur, hauteur) => vus.push([tours.lire(), largeur, hauteur]));
      for (let k = 0; k < 9; k += 1) {
        animer(marche, () => {});
      }
      animer(marche, () => tours.modifier((n) => n + 1));
    });
    try {
      await attendreDesImages(3);
      const [avant, faits] = [demandes, tours.regarder()];
      await attendreDesImages(10);
      egal([tours.regarder() - faits, demandes - avant], [10, 10], 'dix images : une demande chacune, pour dix animations');
      egal(vus[vus.length - 1].slice(1), [120, 80]);
      egal([toile.width, toile.height], [120, 80].map((n) => Math.round(n * Math.min(2, devicePixelRatio))));
      vrai(vus.every(([n], i) => i === 0 || n > vus[i - 1][0]), 'jamais deux peintures de la même image');
      marche.ecrire(false);
      await attendreDesImages(1);
      const repos = demandes;
      await attendreDesImages(5);
      egal(demandes - repos, 0, 'arrêtée, la page ne demande plus rien');
    } finally {
      liberer();
      window.requestAnimationFrame = demanderUneImage;
      mouvement.ecrire(permis);
    }
  });

  test('dessin : la finesse de l’écran, sous la forme d’une question à laquelle ce navigateur répond oui', () => {
    const { valeur: points, liberer } = portee(() => densite());
    egal(points.regarder(), window.devicePixelRatio);
    vrai(window.matchMedia(`(resolution: ${points.regarder()}dppx)`).matches, 'sinon il ne préviendrait jamais');
    liberer();
  });

  test('dessin : une couleur déclarée avec @property arrive calculée à la toile ; sans déclaration, le thème de l’élément la calcule', () => {
    try {
      CSS.registerProperty({ name: '--temoin-calcule', syntax: '<color>', inherits: true, initialValue: 'black' });
    } catch (erreur) {
      // « Rejouer » : elle est déjà déclarée, et ne peut pas l'être deux fois.
      egal(erreur.name, 'InvalidModificationError');
    }
    const boite = racine.appendChild(document.createElement('div'));
    boite.style.cssText = 'color-scheme: light; --temoin-calcule: light-dark(#0b6a75, #68c8d3); --temoin-brut: light-dark(#0b6a75, #68c8d3)';
    const { valeur: teinte, liberer } = portee(() => teintes(boite, signal(0)));
    egal(teinte('temoin-calcule'), 'rgb(11, 106, 117)');
    egal(lireCouleur(teinte('temoin-calcule')), lireCouleur('#0b6a75'));
    egal(teinte('temoin-brut'), '#0b6a75');
    boite.style.setProperty('color-scheme', 'dark');
    egal(couleurCalculee(boite, 'temoin-brut'), '#68c8d3', 'le thème du morceau, pas celui de la page');
    boite.style.setProperty('--temoin-voile', 'oklch(0 0 0 / 0.5)');
    egal(couleurCalculee(boite, 'temoin-voile'), '#00000080');
    egal(boite.childNodes.length, 0, 'rien ne reste dans la page');
    liberer();
  });

  test('mouvement : le signal suit data-mouvement, sans que le site l’écrive', async () => {
    const page = document.documentElement;
    const avant = page.getAttribute('data-mouvement');
    try {
      for (const [choix, attendu] of [['non', false], ['oui', true]]) {
        page.setAttribute('data-mouvement', choix);
        await Promise.resolve();
        egal(mouvement.regarder(), attendu, choix);
      }
    } finally {
      if (avant === null) {
        page.removeAttribute('data-mouvement');
      } else {
        page.setAttribute('data-mouvement', avant);
      }
    }
  });

  // ------------------------------------------------------------------------------------------------------------
  // Ce que la politique stricte laisse faire à une carte graphique : un programme en texte n'est pas du JavaScript.

  test('faisabilité : WebGL 2 compile un programme donné en texte, sous la politique stricte', () => {
    const toile = Object.assign(document.createElement('canvas'), { width: 4, height: 4 });
    const gl = toile.getContext('webgl2');
    sauterSi(gl === null, 'ce navigateur n’a pas de WebGL 2 ici');
    const compiler = (type, source) => {
      const programme = gl.createShader(type);
      gl.shaderSource(programme, source);
      gl.compileShader(programme);
      vrai(gl.getShaderParameter(programme, gl.COMPILE_STATUS), gl.getShaderInfoLog(programme));
      return programme;
    };
    const ensemble = gl.createProgram();
    gl.attachShader(ensemble, compiler(gl.VERTEX_SHADER, `#version 300 es
      void main() { gl_Position = vec4(vec2[3](vec2(-1, -1), vec2(3, -1), vec2(-1, 3))[gl_VertexID], 0, 1); }`));
    gl.attachShader(ensemble, compiler(gl.FRAGMENT_SHADER, `#version 300 es
      precision mediump float; out vec4 teinte; void main() { teinte = vec4(1, 0.5, 0, 1); }`));
    gl.linkProgram(ensemble);
    gl.useProgram(ensemble);
    gl.drawArrays(gl.TRIANGLES, 0, 3);
    const point = new Uint8Array(4);
    gl.readPixels(1, 1, 1, 1, gl.RGBA, gl.UNSIGNED_BYTE, point);
    proche([...point], [255, 128, 0, 255], 1, 'le point peint par la carte');
    gl.getExtension('WEBGL_lose_context')?.loseContext();
  });

  test('faisabilité : WebGPU compile un programme donné en texte, sous la politique stricte', async () => {
    const carte = await navigator.gpu?.requestAdapter();
    sauterSi(!carte, 'ce navigateur n’a pas de WebGPU ici');
    const appareil = await carte.requestDevice();
    const programme = appareil.createShaderModule({ code: `
      @group(0) @binding(0) var<storage, read_write> nombres: array<u32>;
      @compute @workgroup_size(4) fn main(@builtin(global_invocation_id) rang: vec3<u32>) { nombres[rang.x] = rang.x * rang.x; }` });
    egal((await programme.getCompilationInfo()).messages.length, 0);
    const usage = GPUBufferUsage;
    const [sortie, copie] = [usage.STORAGE | usage.COPY_SRC, usage.MAP_READ | usage.COPY_DST].map((u) => appareil.createBuffer({ size: 16, usage: u }));
    const calcul = appareil.createComputePipeline({ layout: 'auto', compute: { module: programme, entryPoint: 'main' } });
    const ordres = appareil.createCommandEncoder();
    const passe = ordres.beginComputePass();
    passe.setPipeline(calcul);
    passe.setBindGroup(0, appareil.createBindGroup({ layout: calcul.getBindGroupLayout(0), entries: [{ binding: 0, resource: { buffer: sortie } }] }));
    passe.dispatchWorkgroups(1);
    passe.end();
    ordres.copyBufferToBuffer(sortie, 0, copie, 0, 16);
    appareil.queue.submit([ordres.finish()]);
    await copie.mapAsync(GPUMapMode.READ);
    egal([...new Uint32Array(copie.getMappedRange())], [0, 1, 4, 9]);
    appareil.destroy();
  });
}
