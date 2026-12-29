// La seule fabrique des éléments de la page : tout ce qui s'affiche passe par el(), donc par la liste blanche des
// attributs, et tout texte entre par el() ou dire(), par textContent ou en nœud texte, jamais sous forme de HTML.

import { REGLES, classesPermises, reparer } from './attributs.js';
import { creerGabarits } from './noyau/noyau.js';

/**
 * Un texte tel qu'il s'affiche : en français, une espace précède « : ; ! ? » et longe l'intérieur des guillemets ; elle
 * devient insécable, pour qu'aucune ligne ne commence par une ponctuation. Rien d'autre ne change.
 */
function insecables(texte) {
  return String(texte).replace(/ (?=[:;?!»])/g, '\u00a0').replace(/« /g, '«\u00a0');
}

/** Change le texte d'un élément ; ne fait rien si c'est déjà le sien (une zone d'état ne se répète pas). */
export function dire(noeud, texte) {
  const nouveau = insecables(texte);
  if (noeud.textContent !== nouveau) {
    noeud.textContent = nouveau;
  }
}

/**
 * el() et lier() sont ceux du noyau, avec la table du site et ses espaces insécables. Une donnée refusée ne fait pas tomber
 * la vue : l'élément reste, réparé ou sans l'attribut, cerné à l'écran, et la console le dit sans recopier la valeur.
 */
export const { el, lier } = creerGabarits({ ...REGLES, class: classesPermises }, insecables, (nom, valeur, noeud) => {
  // Une marque à part, et non une classe : celle-ci serait effacée par l'attribut class, posé après elle ou réécrit plus tard.
  noeud.dataset.refusee = '';
  console.error(`Valeur refusée : ${nom}.`);
  return reparer(nom, valeur);
});

let identifiants = 0;

/** Un identifiant d'élément encore jamais donné dans la page : « note-12 ». */
export function nouvelIdentifiant(prefixe) {
  identifiants += 1;
  return `${prefixe}-${identifiants}`;
}

/**
 * Un bouton radio et son étiquette, à la même place : transparent, le bouton couvre l'étiquette. Quand il reçoit le
 * focus, le navigateur défile donc jusqu'à elle ; et qui explore l'écran du doigt, avec un lecteur d'écran, l'y trouve.
 * Rend le bouton, et le nœud à mettre dans la page.
 */
export function boutonRadio(nom, valeur, texte, classe = null, ecouter = {}) {
  const id = nouvelIdentifiant(nom);
  const radio = el('input', { type: 'radio', name: nom, id, value: valeur, ecouter });
  return { radio, noeud: el('span', { classe: 'choix' }, [radio, el('label', { for: id, classe, texte })]) };
}

/**
 * Un choix unique en pastilles : de vrais boutons radio (les flèches du clavier passent de l'un à l'autre), sur leurs
 * étiquettes, dans un fieldset qui porte la question. Chaque option : [valeur, texte, classe de la
 * pastille]. Rend le groupe, et sa valeur, à lire et à écrire comme celle d'un champ ; `montrer` amène la pastille
 * choisie sous les yeux quand sa ligne défile de côté, sans faire défiler la page.
 */
export function pastilles(legende, nom, options, valeur, classe, quandOnChange) {
  const cases = options.map(([v, texte, sienne = null]) => (
    boutonRadio(nom, v, texte, sienne === null ? 'pastille' : `pastille ${sienne}`, { change: quandOnChange })));
  const radios = cases.map((c) => c.radio);
  for (const r of radios) {
    r.checked = r.value === valeur;
  }
  const ligne = el('div', { classe: 'pastilles-liste' }, cases.map((c) => c.noeud));
  const choix = {
    groupe: el('fieldset', { classe: `champ pastilles ${classe}` }, [el('legend', { texte: legende }), ligne]),
    get value() {
      return radios.find((r) => r.checked)?.value ?? '';
    },
    set value(v) {
      for (const r of radios) {
        r.checked = r.value === v;
      }
      choix.montrer();
    },
    montrer() {
      const choisie = cases.find((c) => c.radio.checked);
      if (choisie !== undefined) {
        const cadre = ligne.getBoundingClientRect();
        const pastille = choisie.noeud.getBoundingClientRect();
        ligne.scrollBy({ left: pastille.left - cadre.left - (cadre.width - pastille.width) / 2 });
      }
    },
  };
  return choix;
}
