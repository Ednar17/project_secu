// Le banc de création : la même carte (27 nœuds, celle du catalogue simplifiée) construite de quatre façons. Il dit ce que
// coûte la sûreté de el(), et ce que rapporterait le clonage d'un modèle.
// À la console de la page d'essais : (await import('/essais/navigateur/creation.js')).mesurerLaCreation()
import { el } from '../../noyau/noyau.js';
import { el as elDuSite } from '../../terrain/critiques-point-zero/site/el.js';

const avecEl = (e) => (d) => e('li', {}, e('a', { classe: 'carte couleurs-oeuvre teinte-10 ecart-35', href: `#/oeuvre/${d.id}` }, [
  e('div', { classe: 'carte-affiche' }, [e('div', { classe: 'affiche affiche-film', 'aria-hidden': 'true' }, [
    e('span', { classe: 'affiche-forme affiche-forme-a' }), e('span', { classe: 'affiche-forme affiche-forme-b' }),
    e('span', { classe: 'affiche-motif', texte: 'TT' }), e('span', { classe: 'affiche-bandeau', texte: d.meta }),
    e('span', { classe: 'affiche-corps' }, [e('span', { classe: 'affiche-titre', texte: d.titre }),
      e('span', { classe: 'affiche-generique', texte: d.meta })])])]),
  e('span', { classe: 'carte-corps' }, [e('span', { classe: 'carte-titre', texte: d.titre }),
    e('span', { classe: 'carte-meta', texte: d.meta }),
    e('span', { classe: 'carte-note' }, [e('span', { classe: 'medaillon', texte: d.note }),
      e('span', { classe: 'visuellement-cache', texte: ' sur 10, ' }), e('span', { classe: 'carte-note-nombre', texte: d.nombre })])])]));

function creer(nom, classe, texte) {
  const noeud = document.createElement(nom);
  if (classe) {
    noeud.className = classe;
  }
  if (texte) {
    noeud.textContent = texte;
  }
  return noeud;
}

function aLaMain(d) {
  const li = creer('li');
  const a = creer('a', 'carte couleurs-oeuvre teinte-10 ecart-35');
  a.setAttribute('href', `#/oeuvre/${d.id}`);
  li.append(a);
  const cadre = creer('div', 'carte-affiche');
  const affiche = creer('div', 'affiche affiche-film');
  affiche.setAttribute('aria-hidden', 'true');
  cadre.append(affiche);
  const corpsDAffiche = creer('span', 'affiche-corps');
  corpsDAffiche.append(creer('span', 'affiche-titre', d.titre), creer('span', 'affiche-generique', d.meta));
  affiche.append(creer('span', 'affiche-forme affiche-forme-a'), creer('span', 'affiche-forme affiche-forme-b'),
    creer('span', 'affiche-motif', 'TT'), creer('span', 'affiche-bandeau', d.meta), corpsDAffiche);
  const corps = creer('span', 'carte-corps');
  const note = creer('span', 'carte-note');
  note.append(creer('span', 'medaillon', d.note), creer('span', 'visuellement-cache', ' sur 10, '),
    creer('span', 'carte-note-nombre', d.nombre));
  corps.append(creer('span', 'carte-titre', d.titre), creer('span', 'carte-meta', d.meta), note);
  a.append(cadre, corps);
  return li;
}

let modele = null;

function parClone(d) {
  modele ??= avecEl(el)({ id: 'x', titre: 'x', meta: 'x', note: 'x', nombre: 'x' });
  const li = modele.cloneNode(true);
  const a = li.firstChild;
  a.setAttribute('href', `#/oeuvre/${d.id}`);
  const bandeau = a.firstChild.firstChild.firstChild.nextSibling.nextSibling.nextSibling;
  bandeau.firstChild.data = d.meta;
  const corpsDAffiche = bandeau.nextSibling;
  corpsDAffiche.firstChild.firstChild.data = d.titre;
  corpsDAffiche.lastChild.firstChild.data = d.meta;
  const titre = a.lastChild.firstChild;
  titre.firstChild.data = d.titre;
  titre.nextSibling.firstChild.data = d.meta;
  const note = titre.nextSibling.nextSibling;
  note.firstChild.firstChild.data = d.note;
  note.lastChild.firstChild.data = d.nombre;
  return li;
}

const FACONS = { 'el() du noyau': avecEl(el), 'el() du site': avecEl(elDuSite), 'à la main': aLaMain, 'clone puis trous': parClone };

/** Médiane et minimum, en millisecondes, pour `cartes` cartes ; l'ordre des façons alterne d'un passage à l'autre. */
export function mesurerLaCreation({ cartes = 500, passages = 24 } = {}) {
  const donnees = Array.from({ length: cartes }, (_, i) => ({
    id: `o${i}`, titre: `Titre ${i}`, meta: `Film · 19${i % 100} · France`, note: `${i % 10},4`, nombre: `${i} critiques` }));
  const noms = Object.keys(FACONS);
  const rendus = new Set(noms.map((n) => new XMLSerializer().serializeToString(FACONS[n](donnees[3]))));
  if (rendus.size !== 1) {
    throw new Error('Les quatre façons ne construisent pas la même carte.');
  }
  const temps = Object.fromEntries(noms.map((n) => [n, []]));
  for (let i = 0; i < passages; i += 1) {
    for (const n of i % 2 === 0 ? noms : [...noms].reverse()) {
      const morceau = document.createDocumentFragment();
      const debut = performance.now();
      for (const d of donnees) {
        morceau.append(FACONS[n](d));
      }
      temps[n].push(performance.now() - debut);
    }
  }
  return Object.fromEntries(noms.map((n) => {
    const t = temps[n].sort((a, b) => a - b);
    return [n, { mediane: Math.round(t[t.length >> 1] * 10) / 10, min: Math.round(t[0] * 10) / 10 }];
  }));
}
