// La photo d'un site : une empreinte par page, à prendre avant et après un portage. Deux empreintes égales, et la page
// montre la même chose ; une différence dit quelle page regarder.
//
// L'image : le jeu des sept erreurs, joué par une machine : elle n'en laisse passer aucune.
//
// Le serveur d'un site ne sert pas ce fichier : coller tout, sauf la dernière ligne, dans la console du navigateur, puis
//
//   await photographier(['#/', '#/catalogue'])
//   await photographier([['onglet deux', () => document.querySelector('#onglet-2').click()]])
//   enLignes(document.body)      quand deux empreintes diffèrent : à comparer ligne à ligne, pour savoir où
//
// À faire dans le même navigateur, à la même taille de fenêtre, et mouvements coupés : une aiguille qui tourne n'est jamais
// deux fois au même endroit.

/** Une empreinte courte (FNV-1a) : assez pour voir une différence, pas pour s'en protéger. */
function empreinte(texte) {
  let h = 0x811c9dc5;
  for (let i = 0; i < texte.length; i += 1) {
    h = Math.imul(h ^ texte.charCodeAt(i), 0x01000193);
  }
  return `${(h >>> 0).toString(36)}-${texte.length}`;
}

/**
 * Ce que montre un élément, une ligne par élément et par texte, avec son chemin. Les attributs sont rangés par nom, les textes
 * voisins réunis, les commentaires ignorés ; s'y ajoutent ce que contient un champ, l'image d'une toile, et le focus.
 */
function enLignes(noeud, chemin = '') {
  const attributs = noeud.getAttributeNames().sort().map((nom) => ` ${nom}="${noeud.getAttribute(nom)}"`).join('');
  const champ = 'value' in noeud ? ` (${noeud.value}, ${noeud.checked ?? ''})` : '';
  const dessin = noeud.localName === 'canvas' ? ` ${empreinte(noeud.toDataURL())}` : '';
  const actif = noeud === document.activeElement ? ' ICI' : '';
  const lignes = [`${chemin}<${noeud.localName}${attributs}${champ}${dessin}${actif}>`];
  const dedans = `${chemin}${noeud.id || noeud.localName}/`;
  let texte = '';
  const finirLeTexte = () => {
    if (texte !== '') {
      lignes.push(`${dedans} ${texte}`);
    }
    texte = '';
  };
  for (const enfant of noeud.childNodes) {
    if (enfant.nodeType === 3) {
      texte += enfant.data;
    } else if (enfant.nodeType === 1) {
      finirLeTexte();
      lignes.push(...enLignes(enfant, dedans));
    }
  }
  finirLeTexte();
  return lignes;
}

/**
 * Va sur chaque page et rend son empreinte, une fois la page calme : quatre lectures de suite pareilles.
 * @param {ReadonlyArray<string | [string, () => unknown]>} etapes une ancre, ou un nom et le geste qui mène à la page
 * @returns {Promise<Record<string, string>>}
 */
async function photographier(etapes, { calme = 4, patience = 120, pause = 25 } = {}) {
  const photos = {};
  for (const etape of etapes) {
    const [nom, aller] = typeof etape === 'string' ? [etape, () => { location.hash = etape; }] : etape;
    await aller();
    let derniere = null;
    let pareilles = 0;
    for (let i = 0; i < patience && pareilles < calme; i += 1) {
      await new Promise((resoudre) => { setTimeout(resoudre, pause); });
      const lue = empreinte([document.title, ...enLignes(document.body)].join('\n'));
      pareilles = lue === derniere ? pareilles + 1 : 1;
      derniere = lue;
    }
    photos[nom] = pareilles < calme ? `${derniere} (bouge encore)` : derniere;
  }
  return photos;
}

export { empreinte, enLignes, photographier };
