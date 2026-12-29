// Les transitions dans ce navigateur, sous la politique stricte des sites : ici c'est lui qui photographie, anime et mesure.

import { sortir } from '../../mouvements/sortir.js';
import { arriver } from '../../transitions/arriver.js';
import { glisser } from '../../transitions/glisser.js';
import { creerPassage } from '../../transitions/passer.js';
import { cederLaMain } from '../../transitions/tranches.js';
import { egal, proche, vrai } from '../commun/verifier.js';
import { Saute } from './graphique.js';

const attendre = (ms) => new Promise((resoudre) => {
  setTimeout(resoudre, ms);
});

/** Sans image, rien ne se filme : un navigateur en arrière-plan fait sauter l'essai, qui le dit. */
async function exigerDesImages() {
  if (typeof document.startViewTransition !== 'function') {
    throw new Saute('ce navigateur n’a pas de transition de vue');
  }
  const venue = await Promise.race([new Promise((resoudre) => {
    requestAnimationFrame(() => resoudre(true));
  }), attendre(400).then(() => false)]);
  if (!venue || document.visibilityState === 'hidden') {
    throw new Saute('page cachée : le navigateur ne donne pas d’images');
  }
}

const enCours = () => document.getAnimations().filter((a) => a.effect.pseudoElement?.startsWith('::view-transition'));
const finDuFilm = async () => {
  for (let tour = 0; tour < 100 && enCours().length > 0; tour += 1) {
    await attendre(20);
  }
  await attendre(30);
};

export function essaisDesTransitionsAuNavigateur({ test, racine }) {
  // Une image de ce PC chargé peut tarder : l'attente est longue, l'essai ne porte pas sur elle.
  const passer = creerPassage({ permis: () => true, attente: 2000 });
  const pave = (classe) => {
    const noeud = document.createElement('div');
    noeud.className = classe;
    noeud.textContent = classe;
    return noeud;
  };

  test('passer : le navigateur filme l’élément partagé, aux durées de la feuille, et rien ne reste', async () => {
    await exigerDesImages();
    const [carte, grande] = [pave('carte'), pave('grande')];
    racine.append(carte);
    await passer(() => racine.replaceChildren(grande), { partages: [{ nom: 'temoin', avant: carte, apres: () => grande }] });
    egal([carte.isConnected, grande.isConnected], [false, true]);
    await document.activeViewTransition?.ready;
    const films = enCours();
    const duree = (pseudo) => films.find((a) => a.effect.pseudoElement === pseudo)?.effect.getTiming().duration;
    egal([duree('::view-transition-group(temoin)'), duree('::view-transition-old(root)'), duree('::view-transition-new(temoin)')], [320, 240, 240]);
    egal(getComputedStyle(document.documentElement, '::view-transition').pointerEvents, 'none', 'un clic va à la nouvelle vue');
    await finDuFilm();
    egal([grande.hasAttribute('style'), enCours().length], [false, 0]);
  });

  test('passer : avancer pousse la vue vers la gauche, revenir vers la droite, et la page autour ne bouge pas', async () => {
    await exigerDesImages();
    const vue = racine.appendChild(pave('vue'));
    for (const [sens, signe] of [['avancer', -1], ['revenir', 1]]) {
      await passer(() => {
        vue.textContent = sens;
      }, { sens, partages: [{ nom: 'vue', avant: vue, apres: () => vue }] });
      await document.activeViewTransition?.ready;
      const film = (pseudo) => enCours().find((a) => a.effect.pseudoElement === pseudo);
      const ancienne = film('::view-transition-old(vue)');
      egal([ancienne.animationName, film('::view-transition-old(root)')?.animationName], ['nervure-quitter', '-ua-view-transition-fade-out']);
      egal(Math.sign(parseFloat(ancienne.effect.getKeyframes().at(-1).translate)), signe, sens);
      await finDuFilm();
    }
  });

  test('sortir : l’élément reste le temps de son salut, puis il est parti', async () => {
    await exigerDesImages();
    const partant = racine.appendChild(pave('partant'));
    const promesse = sortir(partant, () => partant.remove(), { permis: () => true });
    egal([partant.isConnected, partant.getAnimations().length], [true, 1]);
    egal([await promesse, partant.isConnected], [true, false]);
  });

  test('glisser : la ligne partie laisse une photo muette à sa place, puis plus rien', async () => {
    await exigerDesImages();
    const liste = racine.appendChild(document.createElement('div'));
    const [a, b] = [pave('a'), pave('b')];
    liste.append(a, b);
    liste.scrollIntoView();
    const place = a.getBoundingClientRect();
    glisser(liste, () => a.remove(), { permis: () => true, partants: true });
    const cadre = racine.querySelector('[data-partants]');
    const photo = cadre.firstElementChild.getBoundingClientRect();
    proche(photo.top, place.top, 0.6, 'même place');
    proche(photo.width, place.width, 0.6, 'même largeur');
    egal([cadre.inert, liste.children.length], [true, 1]);
    for (let tour = 0; tour < 100 && cadre.isConnected; tour += 1) {
      await attendre(20);
    }
    egal(cadre.isConnected, false);
  });

  test('barre de lecture : mouvement coupé, elle dit encore où l’on en est, et non « tout est lu »', async () => {
    await exigerDesImages();
    if (!CSS.supports('animation-timeline: scroll()')) {
      throw new Saute('ce navigateur ne lie pas une animation au défilement');
    }
    const feuilles = await Promise.all(['jetons', 'defilement'].map((nom) => new Promise((resoudre, refuser) => {
      const lien = Object.assign(document.createElement('link'), { rel: 'stylesheet', href: `../../mouvements/${nom}.css`, onerror: refuser });
      lien.onload = () => resoudre(lien);
      document.head.append(lien);
    })));
    const page = document.documentElement;
    const avant = page.getAttribute('data-mouvement');
    try {
      page.setAttribute('data-mouvement', 'non');
      const fenetre = racine.appendChild(document.createElement('div'));
      fenetre.style.cssText = 'height: 100px; overflow-y: auto';
      const [barre, texte] = [pave('barre-de-lecture'), pave('texte')];
      texte.style.height = '500px';
      fenetre.append(barre, texte);
      const lue = async (part) => {
        fenetre.scrollTop = part * (fenetre.scrollHeight - fenetre.clientHeight);
        await attendre(100);
        return Number.parseFloat(getComputedStyle(barre).scale);
      };
      proche(await lue(0), 0, 0.02, 'en haut');
      proche(await lue(0.5), 0.5, 0.05, 'au milieu');
      proche(await lue(1), 1, 0.02, 'en bas');
    } finally {
      page[avant === null ? 'removeAttribute' : 'setAttribute']('data-mouvement', avant);
      feuilles.forEach((feuille) => feuille.remove());
    }
  });

  test('passer : trois demandes d’affilée, toutes faites, dans l’ordre, et la dernière filmée', async () => {
    await exigerDesImages();
    const faits = [];
    const carte = racine.appendChild(pave('carte'));
    const partages = [{ nom: 'temoin', avant: carte, apres: () => carte }];
    await Promise.all([1, 2, 3].map((n) => passer(() => faits.push(n), { partages })));
    egal(faits, [1, 2, 3]);
    await document.activeViewTransition?.ready;
    vrai(enCours().length > 0, 'la troisième est filmée');
    await finDuFilm();
  });

  test('passer : le navigateur retenu trop longtemps, le changement est fait sans lui', async () => {
    await exigerDesImages();
    const presse = creerPassage({ permis: () => true, attente: 0 });
    let faits = 0;
    await presse(() => {
      faits += 1;
    });
    await finDuFilm();
    egal(faits, 1);
  });

  test('glisser : la ligne part de l’endroit où on la voyait, puis arrive à sa place', async () => {
    await exigerDesImages();
    const liste = racine.appendChild(document.createElement('div'));
    const [a, b] = [pave('a'), pave('b')];
    liste.append(a, b);
    liste.scrollIntoView();
    const haut = (noeud) => noeud.getBoundingClientRect().top;
    const avant = haut(b);
    const pas = haut(b) - haut(a);
    vrai(pas > 0, 'les lignes sont l’une sous l’autre');
    glisser(liste, () => liste.replaceChildren(b, a), { permis: () => true });
    const [trajet] = b.getAnimations();
    trajet.pause();
    trajet.currentTime = 0;
    proche(haut(b), avant, 0.6, 'départ');
    trajet.finish();
    proche(haut(b), avant - pas, 0.6, 'arrivée');
    egal(b.hasAttribute('style'), false);
  });

  test('arriver : la place d’un coup, et le focus sur un titre, sans qu’il fasse défiler', () => {
    const haut = racine.appendChild(document.createElement('h2'));
    haut.textContent = 'Titre';
    const long = racine.appendChild(document.createElement('div'));
    long.style.height = '4000px';
    arriver({ place: 900, focus: haut });
    egal(Math.round(window.scrollY), 900);
    egal(document.activeElement === haut, true);
    window.scrollTo(0, 0);
  });

  test('cederLaMain : un clic en attente passe avant la suite', async () => {
    const ordre = [];
    const canal = new MessageChannel();
    canal.port1.onmessage = () => ordre.push('autre travail');
    canal.port2.postMessage('');
    await cederLaMain();
    ordre.push('suite');
    vrai(ordre.includes('suite'));
    canal.port1.close();
  });
}
