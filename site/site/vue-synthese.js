// L'encart « Synthèse des avis » d'une fiche : il se remplit quand le serveur a répondu, sans retenir la page, et s'en va s'il n'y a pas
// de synthèse. Ses phrases sont copiées d'avis d'inconnus : le serveur les y a retrouvées, reseau.js en a contrôlé la forme, et elles se posent en texte seul, par el().

import { el } from './dom.js';
import { identifiantWikidata } from './externe.js';
import { SOURCE_DES_CRITIQUES, SYNTHESE_DES_AVIS } from './reglages.js';
import { demander } from './reseau.js';
import { AVIS_MIN, direDOuCaVient } from './synthese-avis.js';

const CAMPS = Object.freeze([['forts', 'Points forts', 'camp camp-pour'], ['faibles', 'Points faibles', 'camp camp-contre']]);

/** `lire` mène à une critique de la page ; `connues` : celles qu'elle montre. Un point d'une autre se lit sans son bouton. */
function contenu(lue, { lire, connues }) {
  const camps = CAMPS.filter(([cle]) => lue[cle].length > 0);
  return [
    el('p', { dir: 'auto', texte: lue.resume }),
    camps.length === 0 ? null : el('div', { classe: 'camps' }, camps.map(([cle, nom, classe]) => el('div', { classe }, [
      el('h3', { classe: 'camp-titre', texte: nom }),
      el('ul', { classe: 'camp-points', role: 'list' }, lue[cle].map(({ citation, critique }) => el('li', { classe: 'camp-point' }, [
        el('p', { classe: 'camp-texte', dir: 'auto', texte: `« ${citation} »` }),
        !connues.has(critique) ? null : el('div', { classe: 'camp-source' }, el('button', { type: 'button', classe: 'camp-lien', 'aria-label': `Lire l’avis : ${citation}`,
          texte: 'Lire l’avis', ecouter: { click: () => lire(critique) } })),
      ]))),
    ]))),
    el('p', { classe: 'aide', texte: direDOuCaVient(lue, SYNTHESE_DES_AVIS, SOURCE_DES_CRITIQUES === 'demonstration') }),
  ].filter((noeud) => noeud !== null);
}

// Les réponses de la visite, par titre et nombre d'avis. Le bouton Précédent ramène à une place dans la page : sans la synthèse à sa hauteur,
// posée d'emblée, cette place serait ailleurs.
const lues = new Map();

/**
 * L'encart d'un titre (son numéro Wikidata), ou null s'il ne peut pas y en avoir. `nombre` : les avis que la page sait lisibles sans
 * divulgâchis ; en dessous du seuil, elle ne demande rien. `versLesAvis` : { lire, connues }, de quoi mener à l'avis d'où vient une phrase.
 */
export function encartDeSynthese(q, nombre, versLesAvis) {
  if (SYNTHESE_DES_AVIS === 'aucun' || nombre < AVIS_MIN || identifiantWikidata(q) !== q) {
    return null;
  }
  const cle = `${q}/${nombre}`;
  const deja = lues.get(cle);
  if (deja?.etat === 'aucune') {
    return null;
  }
  const corps = el('div', { classe: 'synthese-corps', role: 'status' }, deja !== undefined ? contenu(deja, versLesAvis)
    : el('p', { classe: 'aide', texte: 'Lecture des avis en cours…' }));
  const titre = el('h2', { id: 'titre-synthese', texte: 'Synthèse des avis' });
  const noeud = el('section', { classe: 'face-a-face', 'aria-labelledby': 'titre-synthese' }, [titre, corps]);
  // Même déjà lue, elle se redemande : les avis ont pu changer. Pareille, elle ne bouge pas, et ne se redit pas aux lecteurs d'écran.
  demander(`oeuvres/${q}/synthese`).then((lue) => {
    if (lue.etat === 'indisponible') {
      lues.delete(cle);
    } else {
      lues.set(cle, lue);
    }
    if (lue.etat === 'aucune') {
      noeud.remove();
    } else if (deja === undefined || JSON.stringify(lue) !== JSON.stringify(deja)) {
      corps.replaceChildren(...(lue.etat === 'prete' ? contenu(lue, versLesAvis) : [indisponible()]));
    }
  }).catch((erreur) => {
    lues.delete(cle);
    // Un serveur lancé avant cette page ne connaît pas l'adresse : pas de synthèse, et rien à en dire.
    if (erreur.code === 'introuvable') {
      noeud.remove();
    } else {
      corps.replaceChildren(indisponible());
    }
  });
  return noeud;
}

const indisponible = () => el('p', { classe: 'aide', texte: 'La synthèse n’est pas disponible pour le moment. Les avis se lisent plus bas.' });
