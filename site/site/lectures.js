// Ce que chaque vue de la démonstration lit, selon la source. La démonstration a toutes ses critiques en mémoire : ses classements et
// ses moyennes partent de là. La source « langage » (source.js) n'est jamais lue en entier : une fiche demande les critiques de son
// œuvre, la page où l'on écrit demande les siennes, et ce qui supposerait de tout lire (classement, moyenne du site) ne s'affiche pas.
// Module sans DOM, essayé par tests/lectures.test.js.

import { aPrioriDuSite, habitudes, resumer } from './notes.js';

/** { oeuvres, critiques, complet } : `complet` est faux quand les critiques du site ne sont pas là, et `critiques` est alors vide. */
export async function lireLeSite(source) {
  const complet = source.estUneDemonstration;
  const [oeuvres, critiques] = await Promise.all([source.listerOeuvres(), complet ? source.listerCritiques() : []]);
  return { oeuvres, critiques, complet };
}

/**
 * Les critiques d'une œuvre : { critiques, complete, aPriori, parAuteur }. `complete` est faux s'il en reste à lire : pas de note alors,
 * elle serait fausse. `aPriori` (notes.js) : celui du site quand on a tout, sinon le milieu de l'échelle, le même pour toutes les œuvres.
 */
export async function lireUneOeuvre(source, id) {
  if (source.estUneDemonstration) {
    const toutes = await source.listerCritiques();
    return { critiques: toutes.filter((c) => c.oeuvre === id), complete: true, aPriori: aPrioriDuSite(toutes), parAuteur: habitudes(toutes) };
  }
  const { critiques, complete } = await source.critiquesDe(id);
  return { critiques, complete, aPriori: aPrioriDuSite([]), parAuteur: new Map() };
}

/** Le résumé d'une œuvre à cet instant, pour dire ce qu'une critique y change ; null si l'on ne peut pas le savoir. */
export async function resumeActuel(source, id) {
  try {
    const { critiques, complete, aPriori } = await lireUneOeuvre(source, id);
    return complete ? resumer(critiques, aPriori) : null;
  } catch (erreur) {
    // Une lecture en panne n'empêche pas de publier ni de supprimer.
    if (source.estUneDemonstration) {
      throw erreur;
    }
    return null;
  }
}

/** Les critiques de la personne qui visite ; aucune sans session. */
export async function lireLesMiennes(source) {
  try {
    return (await source.mesCritiques()).critiques;
  } catch (erreur) {
    if (erreur.code === 'connexion') {
      return [];
    }
    throw erreur;
  }
}
