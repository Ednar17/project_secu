// Ouvre un fichier index.html dans le faux DOM. Ce n'est pas l'analyseur d'un navigateur, qui répare tout ce qu'on lui
// donne : celui-ci ne comprend que nos pages, bien fermées, et refuse le reste, pour qu'une faute se voie.

import { ESPACE_HTML, SANS_FIN } from './faux-dom.js';

const ESPACE_DU_DESSIN = 'http://www.w3.org/2000/svg';
/** Leur contenu n'est qu'un texte (noscript aussi : dans une page où les scripts tournent, il n'est pas analysé). */
const TEXTE_BRUT = new Set(['script', 'style', 'noscript', 'title', 'textarea']);
const ENTITES = new Map(Object.entries({
  amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: '\u00a0', laquo: '«', raquo: '»', hellip: '…', mdash: '—', ndash: '–',
  middot: '·', times: '×', copy: '©', thinsp: '\u2009', shy: '\u00ad',
}));

function decoder(texte) {
  return texte.replace(/&(?:#(\d+);|#x([\da-f]+);|(\w+);)?/gi, (tout, decimal, hexa, nom) => {
    if (decimal !== undefined || hexa !== undefined) {
      return String.fromCodePoint(decimal === undefined ? parseInt(hexa, 16) : Number(decimal));
    }
    if (!ENTITES.has(nom)) {
      throw new Error(`Entité non gérée par le lecteur de pages : ${tout}`);
    }
    return ENTITES.get(nom);
  });
}

const ATTRIBUT = /\s+([^\s=>"'/<]+)(?:=(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?/y;

/** Lit une balise ouvrante à partir de `debut` ; rend son nom, ses attributs, et où elle finit. */
function lireUneBalise(html, debut) {
  const nom = /<([a-z][\w-]*)/iy;
  nom.lastIndex = debut;
  const m = nom.exec(html);
  if (m === null) {
    throw new Error(`Balise illisible : ${html.slice(debut, debut + 40)}`);
  }
  const attributs = [];
  let ici = nom.lastIndex;
  for (;;) {
    ATTRIBUT.lastIndex = ici;
    const a = ATTRIBUT.exec(html);
    if (a === null) {
      break;
    }
    attributs.push([a[1], decoder(a[2] ?? a[3] ?? a[4] ?? '')]);
    ici = ATTRIBUT.lastIndex;
  }
  const fin = /\s*(\/?)>/y;
  fin.lastIndex = ici;
  const f = fin.exec(html);
  if (f === null) {
    throw new Error(`Balise illisible : ${html.slice(debut, debut + 40)}`);
  }
  return { nom: m[1], attributs, fermee: f[1] === '/', suite: fin.lastIndex };
}

/** Remplit un document neuf du faux DOM avec le texte d'un index.html. Les scripts qu'il annonce ne sont pas joués. */
export function ouvrirLaPage(document, html) {
  const ouverts = [document];
  const courant = () => ouverts[ouverts.length - 1];
  const poser = (texte) => {
    // Entre les grandes parties de la page, un navigateur ne garde pas les blancs non plus.
    if (texte !== '' && (texte.trim() !== '' || !['#document', 'HTML', 'HEAD'].includes(courant().nodeName))) {
      courant().append(document.createTextNode(texte));
    }
  };
  document.body.remove();
  document.documentElement.remove();

  let ici = 0;
  while (ici < html.length) {
    const chevron = html.indexOf('<', ici);
    if (chevron !== ici) {
      const fin = chevron === -1 ? html.length : chevron;
      poser(decoder(html.slice(ici, fin)));
      ici = fin;
    } else if (html.startsWith('<!--', ici)) {
      const fin = html.indexOf('-->', ici);
      courant().append(document.createComment(html.slice(ici + 4, fin)));
      ici = fin + 3;
    } else if (/^<!doctype html>/i.test(html.slice(ici, ici + 15))) {
      ici += 15;
    } else if (html.startsWith('</', ici)) {
      const fin = html.indexOf('>', ici);
      const nom = html.slice(ici + 2, fin).trim();
      if (courant() === document || courant().localName !== nom) {
        throw new Error(`</${nom}> alors que <${courant().localName ?? 'rien'}> n’est pas fermée.`);
      }
      ouverts.pop();
      ici = fin + 1;
    } else {
      const { nom, attributs, fermee, suite } = lireUneBalise(html, ici);
      const espace = nom === 'svg' ? ESPACE_DU_DESSIN : courant().namespaceURI ?? ESPACE_HTML;
      const noeud = { html: document.documentElement, body: document.body }[nom] ?? document.createElementNS(espace, nom);
      for (const [cle, valeur] of attributs) {
        noeud.setAttribute(cle, valeur);
      }
      courant().append(noeud);
      ici = suite;
      if (espace === ESPACE_HTML && TEXTE_BRUT.has(nom)) {
        const fin = html.indexOf(`</${nom}>`, ici);
        const texte = html.slice(ici, fin);
        ouverts.push(noeud);
        poser(['title', 'textarea'].includes(nom) ? decoder(texte) : texte);
        ici = fin;
      } else if (!fermee && !(espace === ESPACE_HTML && SANS_FIN.has(nom))) {
        ouverts.push(noeud);
      }
    }
  }
  if (courant() !== document) {
    throw new Error(`<${courant().localName}> n’est pas fermée.`);
  }
  document.title = document.querySelector('title')?.textContent ?? '';
}
