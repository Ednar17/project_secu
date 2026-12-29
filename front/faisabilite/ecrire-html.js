// Étude : écrire en HTML, le jour de la livraison, la page que le site construit dans un faux navigateur. Le lecteur voit
// alors le texte avant que JavaScript ait démarré.
//
// L'image : l'imprimeur. On compose la page une fois, puis on distribue du papier ; personne n'attend qu'on fonde les lettres.
//
// Un outil de livraison, joué par Node. Rien de ceci ne va dans la page : aucune chaîne HTML n'y entre jamais.

const SANS_FIN = new Set(['area', 'base', 'br', 'col', 'hr', 'img', 'input', 'link', 'meta', 'source', 'wbr']);
const TELS_QUELS = new Set(['script', 'style']);
const enTexte = (t) => t.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;');

/** Un nœud du faux navigateur, avec tout ce qu'il contient, en HTML. */
export function ecrireHtml(noeud, parent = '') {
  if (noeud.nodeType !== 1) {
    if (TELS_QUELS.has(parent) && noeud.data.includes('</')) {
      throw new Error(`Dans un ${parent}, « </ » pourrait refermer la balise : rien n'est écrit.`);
    }
    return noeud.nodeType !== 3 ? '' : TELS_QUELS.has(parent) ? noeud.data : enTexte(noeud.data);
  }
  const nom = noeud.localName;
  const attributs = noeud.getAttributeNames().map((cle) => {
    const valeur = noeud.getAttribute(cle);
    return valeur === '' ? ` ${cle}` : ` ${cle}="${enTexte(valeur).replaceAll('"', '&quot;')}"`;
  });
  const dedans = [...noeud.childNodes].map((enfant) => ecrireHtml(enfant, nom));
  return `<${nom}${attributs.join('')}>${SANS_FIN.has(nom) ? '' : `${dedans.join('')}</${nom}>`}`;
}
