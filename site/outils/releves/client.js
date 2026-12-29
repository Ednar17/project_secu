// Le client des sources qu'on interroge œuvre par œuvre (TVmaze, Trakt, TMDB). Il demande une œuvre à la fois, et suit leurs règles lues le 23/12/2026 (DONNEES.md) :
//   - une pause fixe entre deux demandes, bien plus longue que ce que leurs limites imposent (`pause`, outils/sources/index.js) ;
//   - sur 429, l'attente que demande Retry-After, une minute au moins ; longue, il s'arrête et la note pour le lancement suivant ;
//   - sur 5xx, délai dépassé ou coupure, une attente qui double, avec un peu de hasard ; au troisième échec, il s'arrête ;
//   - un renvoi ne se suit que si la source en fait (`suivre`), une fois, vers une adresse de la forme qu'elle dit ;
//   - demande refusée ou réponse imprévue : il s'arrête tout de suite, sans insister.
// La clé part dans un en-tête, jamais dans l'adresse. Une erreur ne dit que son nom ou son numéro : rien de la réponse, rien de la clé.

import { lireCorps, lireRetryAfter } from '../wikidata/client.js';

export const AGENT = 'CritiquesAgregateur/1.0.0';
/** Combien de fois une même demande part. */
export const ESSAIS_MAX = 3;
/** Au-delà, l'attente demandée se fait programme arrêté. */
export const ATTENTE_SUR_PLACE = 5 * 60_000;
/** Après trois échecs du service, le lancement suivant attend au moins cela. */
export const ATTENTE_APRES_PANNE = 15 * 60_000;
const PREMIERE_ATTENTE = 30_000;
const DELAI = 20_000;
const OCTETS_MAX = 1024 * 1024;

/** On s'arrête là, proprement ; le message se montre tel quel. */
export class Arret extends Error {}

/**
 * `compter` est attendu avant chaque envoi, et peut l'empêcher (les plafonds) ; `noter` reçoit l'instant avant lequel le service ne
 * veut plus rien recevoir. `envoyer`, `attendre`, `horloge` et `hasard` se remplacent pour les essais.
 */
export function creerClient({ source, cles, compter, noter, envoyer = fetch, attendre = (ms) => new Promise((r) => setTimeout(r, ms)),
  horloge = Date.now, hasard = Math.random, dire = () => {} }) {
  let pasAvant = 0;

  async function uneFois(adresse) {
    await compter();
    try {
      const reponse = await envoyer(adresse, {
        method: 'GET',
        redirect: source.suivre === undefined ? 'error' : 'manual',
        credentials: 'omit',
        signal: AbortSignal.timeout(DELAI),
        headers: { 'User-Agent': AGENT, Accept: 'application/json', 'Content-Type': 'application/json', ...source.entetes(cles) },
      });
      if (reponse.status !== 200) {
        await reponse.body?.cancel();
        return { statut: reponse.status, retry: reponse.headers.get('retry-after'), vers: reponse.headers.get('location') };
      }
      return { statut: 200, corps: await lireCorps(reponse, OCTETS_MAX) };
    } catch (erreur) {
      return { statut: 0, nom: String(erreur?.name ?? 'erreur') };
    } finally {
      pasAvant = horloge() + source.pause;
    }
  }

  /** La réponse à une adresse : son texte, ou null si la source ne connaît pas l'œuvre (404). `renvoi` : elle peut mener à une autre. */
  async function insister(adresse, renvoi = source.suivre !== undefined) {
    for (let essai = 1; ; essai += 1) {
      const reste = pasAvant - horloge();
      if (reste > 0) {
        await attendre(reste);
      }
      const { statut, corps, retry, nom, vers } = await uneFois(adresse);
      if (statut === 200) {
        return corps;
      }
      if (statut === 404) {
        return null;
      }
      if (statut === 301 && renvoi && source.suivre(vers) !== null) {
        return insister(source.suivre(vers), false);
      }
      if ((statut === 401 || statut === 403) && source.cles.length === 0) {
        throw new Arret(`${source.nom} refuse la demande (${statut}) : on n’insiste pas.`);
      }
      if (statut === 401 || statut === 403) {
        throw new Arret(`${source.nom} refuse la clé (${statut}). Vérifiez ${source.cles.join(', ')} dans .env.`);
      }
      if (statut !== 0 && statut !== 429 && statut < 500) {
        throw new Arret(`${source.nom} a répondu ${statut}, ce qui n’est pas prévu : rien n’est insisté.`);
      }
      const recul = PREMIERE_ATTENTE * 2 ** (essai - 1) * (1 + hasard() / 2);
      const attente = statut === 429 ? Math.max(lireRetryAfter(retry, horloge()), retry === null ? recul : 0) : recul;
      const quoi = statut === 0 ? `pas de réponse (${nom})` : `réponse ${statut}`;
      const dernier = essai >= ESSAIS_MAX;
      pasAvant = horloge() + (dernier && statut !== 429 ? Math.max(attente, ATTENTE_APRES_PANNE) : attente);
      await noter(pasAvant);
      if (dernier || attente > ATTENTE_SUR_PLACE) {
        throw new Arret(`${source.nom} : ${quoi}. On arrête ici ; à reprendre dans ${Math.ceil((pasAvant - horloge()) / 60_000)} min.`);
      }
      dire(`${source.nom} : ${quoi}, attente de ${Math.ceil(attente / 1000)} s.`);
    }
  }

  return Object.freeze({
    /** Ce que la source dit d'une œuvre : { releve, numero }, `releve` null si elle n'en a pas de note ; { inconnue: true } ; ou { illisible: true }. */
    async demander(oeuvre, jour) {
      const adresse = source.adresse(oeuvre);
      if (adresse === null || new URL(adresse).origin !== source.origine) {
        throw new Arret('Cette œuvre n’a pas d’adresse chez cette source.');
      }
      const texte = await insister(adresse);
      if (texte === null) {
        return { inconnue: true };
      }
      let corps;
      try {
        corps = JSON.parse(texte);
      } catch {
        return { illisible: true };
      }
      if (source.sansNote(corps, oeuvre)) {
        return { releve: null, numero: source.numeroDe?.(corps) };
      }
      const releve = source.lire(corps, jour(), oeuvre);
      return releve === null ? { illisible: true } : { releve, numero: source.numeroDe?.(corps) };
    },
  });
}
