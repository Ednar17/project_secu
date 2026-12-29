// Le bloc « Ce qu'en dit la presse » d'une fiche de l'agrégateur : un extrait de l'article de Wikipédia sur l'œuvre, en français
// ou, à défaut, en anglais, récolté d'avance
// (outils/accueil-critique/) et lu dans un fichier du site : la page n'appelle personne. Le texte vient d'inconnus : il se pose en texte
// seul, par el(). Sa licence, CC BY-SA 4.0, demande de citer l'article : le bloc ne se montre jamais sans cette ligne.

import { ACCUEILS } from './accueil-critique-donnees.js';
import { el } from './dom.js';

const LICENCE = 'https://creativecommons.org/licenses/by-sa/4.0/deed.fr';
/** La Wikipédia de chaque langue, telle qu'on la cite. */
const WIKIPEDIAS = Object.freeze({ fr: 'Wikipédia', en: 'Wikipédia en anglais' });
const JOUR = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' });

/**
 * Le bloc d'un titre (son numéro Wikidata), ou null si l'on n'a rien. L'adresse de la version exacte s'écrit en toutes lettres et non
 * en lien : la liste blanche des liens (attributs.js) n'a pas Wikipédia.
 */
export function blocAccueilCritique(q, accueils = ACCUEILS) {
  if (!Object.hasOwn(accueils, q)) {
    return null;
  }
  const { texte, langue, article, revision, date } = accueils[q];
  return el('section', { classe: 'bloc accueil-critique', 'aria-labelledby': 'titre-accueil-critique' }, [
    el('h2', { id: 'titre-accueil-critique', texte: 'Ce qu’en dit la presse' }),
    langue === 'en' ? el('p', { classe: 'aide', texte: 'Texte en anglais' }) : null,
    ...texte.split('\n').map((paragraphe) => el('p', { dir: 'auto', texte: paragraphe })),
    el('p', { classe: 'aide' }, [`Source : ${WIKIPEDIAS[langue]}, article « ${article} », licence `,
      el('a', { classe: 'lien', href: LICENCE, target: '_blank', rel: 'noopener noreferrer', referrerpolicy: 'no-referrer', texte: 'CC BY-SA 4.0' }), '.']),
    el('p', { classe: 'aide', texte: `Extrait raccourci, sans ses références, de la version lue le ${JOUR.format(new Date(`${date}T00:00:00Z`))} : ${langue}.wikipedia.org/?oldid=${revision}` }),
  ].filter((noeud) => noeud !== null));
}

/** La vue d'une fiche, avec son bloc sous l'en-tête s'il y en a un ; une page introuvable ou en panne reste telle quelle. */
export function avecAccueilCritique(vue, q, accueils = ACCUEILS) {
  const colonnes = vue.noeud.querySelector('.fiche-colonnes');
  const bloc = colonnes === null ? null : blocAccueilCritique(q, accueils);
  if (bloc !== null) {
    vue.noeud.insertBefore(bloc, colonnes);
  }
  return vue;
}
