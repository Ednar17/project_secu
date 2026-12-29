// La seule couche d'accès aux données du site : la page ne lit et n'écrit qu'à travers elle.
//
// Aujourd'hui, la source « démonstration » : le catalogue et les critiques d'exemple sont chargés avec la page, et
// les critiques saisies vivent dans la mémoire de la page (rien n'est enregistré, tout disparaît au rechargement).
// Il n'y a ni connexion, ni compte réel, ni mot de passe : la personne qui écrit est « vous (démonstration) ».
//
// Demain, la source « langage » parlera au backend écrit dans un langage maison en gardant les
// mêmes fonctions, toutes asynchrones pour cette raison : la page n'aura pas à changer.

import { CATALOGUE } from './catalogue.js';
import { EXEMPLES } from './exemples.js';
import { CRITERES, cleDuLangage, validerCorpsCritique, validerCritique } from './regles.js';

/** Le compte fictif de la personne qui essaie la démonstration. Aucun identifiant réel, aucun secret. */
export const VISITEUR = Object.freeze({ id: 'visiteur-demo', nom: 'vous (démonstration)' });

function copie(valeur) {
  return structuredClone(valeur);
}

function refus(champ, message) {
  return { ok: false, erreurs: [{ champ, message }] };
}

/**
 * Crée une source de données.
 *   mode « demonstration » (par défaut) : en mémoire, pour cette page seulement ;
 *   mode « langage » : pas encore branché, refusé en clair.
 * `horloge` est remplaçable pour les essais.
 */
export function creerSource({ mode = 'demonstration', catalogue = CATALOGUE, exemples = EXEMPLES,
  horloge = () => new Date() } = {}) {
  if (mode === 'langage') {
    throw new Error('La source « langage » n’est pas encore branchée.');
  }
  if (mode !== 'demonstration') {
    throw new Error(`Mode de source inconnu : ${String(mode)}.`);
  }

  const oeuvres = new Map(catalogue.map((o) => [o.id, o]));
  const critiques = exemples.map((c) => copie(c));
  let compteur = 0;

  function critiqueDe(compte, oeuvre) {
    return critiques.find((c) => c.auteur === compte && c.oeuvre === oeuvre) ?? null;
  }

  return Object.freeze({
    mode,

    /** Une démonstration : la page le dit à l'écran. */
    estUneDemonstration: true,

    async listerOeuvres() {
      return catalogue.map((o) => copie(o));
    },

    async lireOeuvre(id) {
      const o = oeuvres.get(id);
      return o === undefined ? null : copie(o);
    },

    /** Toutes les critiques, ou celles d'une œuvre. */
    async listerCritiques({ oeuvre } = {}) {
      const choisies = oeuvre === undefined ? critiques : critiques.filter((c) => c.oeuvre === oeuvre);
      return choisies.map((c) => copie(c));
    },

    /** Qui écrit : toujours le visiteur fictif de la démonstration (il n'y a pas de connexion). */
    async compteCourant() {
      return copie(VISITEUR);
    },

    /** La critique du compte courant sur une œuvre, ou null. */
    async maCritique(oeuvre) {
      const c = critiqueDe(VISITEUR.id, oeuvre);
      return c === null ? null : copie(c);
    },

    /**
     * Crée la critique du compte courant sur une œuvre, ou la remplace s'il en a déjà une (une seule critique par
     * compte et par œuvre). Rend { ok: true, critique, creee } ou { ok: false, erreurs }.
     */
    async enregistrerCritique(oeuvre, saisie) {
      if (!oeuvres.has(oeuvre)) {
        return refus('oeuvre', 'Cette œuvre n’est pas dans le catalogue.');
      }
      const controle = validerCritique(saisie);
      if (!controle.ok) {
        return controle;
      }
      const maintenant = horloge().toISOString();
      const existante = critiqueDe(VISITEUR.id, oeuvre);
      if (existante !== null) {
        Object.assign(existante, controle.valeur, { modifieeLe: maintenant });
        return { ok: true, critique: copie(existante), creee: false };
      }
      compteur += 1;
      const nouvelle = {
        id: `locale-${compteur}`, oeuvre, auteur: VISITEUR.id, exemple: false, date: maintenant, modifieeLe: null,
        ...controle.valeur,
      };
      critiques.push(nouvelle);
      return { ok: true, critique: copie(nouvelle), creee: true };
    },

    /** Supprime une critique : seulement celle du compte courant. Rend { ok: true } ou { ok: false, erreurs }. */
    async supprimerCritique(id) {
      const rang = critiques.findIndex((c) => c.id === id);
      if (rang === -1) {
        return refus('critique', 'Cette critique n’existe pas.');
      }
      if (critiques[rang].auteur !== VISITEUR.id) {
        return refus('critique', 'Seul l’auteur d’une critique peut la supprimer.');
      }
      critiques.splice(rang, 1);
      return { ok: true };
    },
  });
}

/**
 * Le corps JSON qu'attendra la route `POST /critiques` de backend/critiques.lg : ses clés exactement, rien de
 * plus (l'hôte refuse une clé inconnue, en double ou absente). `oeuvre` est la référence (uuid) de l'œuvre dans
 * la base ; un critère sans avis s'écrit 0, faute de champ facultatif dans le langage.
 * Le corps passe par validerCorpsCritique, le contrôle même que refera le serveur, avant d'être rendu : une valeur
 * qui n'est pas sortie de validerCritique lève une RangeError au lieu de donner un corps que le serveur refuserait.
 */
export function corpsPourLeLangage(oeuvre, valeur) {
  const corps = { oeuvre, note: valeur.note };
  for (const { cle } of CRITERES) {
    const v = valeur.criteres[cle];
    corps[cleDuLangage(cle)] = v === null ? 0 : v;
  }
  corps.texte = valeur.texte;
  corps.divulgache = valeur.divulgache;
  const controle = validerCorpsCritique(corps);
  if (!controle.ok) {
    const fautes = controle.erreurs.map((e) => e.message).join(' ');
    throw new RangeError(`Corps refusé par les règles du serveur : ${fautes}`);
  }
  return controle.corps;
}
