// Le client du service de requêtes de Wikidata. Il suit les règles d'usage lues le 23/12/2026 (voir DONNEES.md) :
//   - une requête à la fois, jamais deux ouvertes (le service en permet cinq) ;
//   - après chaque réponse, une pause au moins aussi longue que la requête : jamais plus de la moitié du temps de calcul
//     permis (60 secondes par minute) ;
//   - sur 429, l'attente que demande Retry-After, une minute au moins ; après quelques refus, il renonce ;
//   - sur une erreur du service ou un délai dépassé, une longue attente avant la requête suivante, et la même requête,
//     trop lourde, n'est pas renvoyée : c'est à l'appelant de demander moins ;
//   - un agent qui dit ce qu'il est (« Bot »), sans se faire passer pour un navigateur, et comment joindre son auteur. Ce contact
//     n'est pas dans le code : le propriétaire du catalogue le donne à chaque lancement, et sans lui rien ne part.
// Il n'écrit rien, ne garde rien (l'attente à respecter se confie à `noter`) et n'envoie que la requête reçue.

export const SERVICE = 'https://query.wikidata.org/sparql';

/** Une adresse électronique ou une page https, sans rien qui puisse finir la parenthèse ou l'en-tête. */
const CONTACT = /^(?:[A-Za-z0-9._+-]{1,60}@[A-Za-z0-9-]{1,60}(?:\.[A-Za-z0-9-]{1,60}){1,4}|https:\/\/[A-Za-z0-9.-]{4,80}\/[A-Za-z0-9._~:\/%-]{0,120})$/;

/** L'agent présenté au service, avec le moyen de joindre le propriétaire du catalogue ; une erreur s'il n'en donne pas. */
export function agentAvec(contact) {
  if (typeof contact !== 'string' || !CONTACT.test(contact) || /[\r\n]/.test(contact)) {
    throw new Error('Wikidata demande un moyen de joindre l’auteur du programme : donnez une adresse ou une page faite pour cela '
      + 'dans la variable CONTACT_WIKIDATA (voir DONNEES.md).');
  }
  return `CatalogueFilmsSeriesBot/1.0 (catalogue personnel de films et de series, non commercial ; une requete a la fois ; contact : ${contact}) node/${process.versions.node}`;
}

/** La plus courte pause entre deux requêtes, en millisecondes. */
export const PAUSE_MIN = 1500;
/** Après une erreur du service (5xx) ou un délai dépassé. */
export const ATTENTE_APRES_ERREUR = 15 * 60_000;
/** Combien de fois une même requête part, refus 429 compris. */
export const ESSAIS_MAX = 3;
/** Au-delà, une requête est abandonnée : le service coupe les siennes à 60 secondes. */
const DELAI = 90_000;
const OCTETS_MAX = 64 * 1024 * 1024;
const UNE_MINUTE = 60_000;
/** Le plus longtemps que l'on attende, quoi que demande le service. */
export const ATTENTE_MAX = 6 * 3600_000;

/** L'erreur d'un service qui n'a pas répondu comme il faut ; `tropLourde` et `statut` disent pourquoi. */
export class ServiceIndisponible extends Error {
  constructor(message, { tropLourde = false, statut = null } = {}) {
    super(message);
    this.name = 'ServiceIndisponible';
    this.tropLourde = tropLourde;
    this.statut = statut;
  }
}

/** L'attente que demande un en-tête Retry-After (des secondes ou une date), en millisecondes : d'une minute à six heures. */
export function lireRetryAfter(valeur, maintenant) {
  let ms = 0;
  if (typeof valeur === 'string' && /^[0-9]{1,12}$/.test(valeur.trim())) {
    ms = Number(valeur) * 1000;
  } else if (typeof valeur === 'string' && !Number.isNaN(Date.parse(valeur))) {
    ms = Date.parse(valeur) - maintenant;
  }
  return Math.min(ATTENTE_MAX, Math.max(UNE_MINUTE, ms));
}

/** Le corps d'une réponse, en texte ; une erreur s'il dépasse `octetsMax`. */
export async function lireCorps(reponse, octetsMax) {
  const morceaux = [];
  let taille = 0;
  for await (const morceau of reponse.body ?? []) {
    taille += morceau.length;
    if (taille > octetsMax) {
      throw new ServiceIndisponible('Réponse trop grosse.', { tropLourde: true });
    }
    morceaux.push(morceau);
  }
  return Buffer.concat(morceaux).toString('utf8');
}

/** Refusé plusieurs fois, le client laisse au plus huit fois la durée d'une requête avant la suivante. */
const LENTEUR_MAX = 8;

/** Pourquoi le service refuse : le nom de l'erreur, et rien d'autre de sa réponse. */
async function lireMotif(reponse) {
  const debut = await lireCorps(reponse, 256 * 1024).catch(() => '');
  return /\b[A-Z][A-Za-z]{3,60}(?:Exception|Error)\b/.exec(debut)?.[0] ?? 'sans motif';
}

function lireLignes(corps) {
  let lu;
  try {
    lu = JSON.parse(corps);
  } catch {
    // Le service coupe une réponse déjà commencée quand elle dépasse son délai : le JSON s'arrête net.
    throw new ServiceIndisponible('Réponse illisible ou coupée.', { tropLourde: true });
  }
  const lignes = lu?.results?.bindings;
  if (!Array.isArray(lignes)) {
    throw new ServiceIndisponible('Réponse d’une forme inattendue.');
  }
  return lignes;
}

/**
 * Crée un client. `contact` est obligatoire (agentAvec) ; `envoyer`, `attendre` et `horloge` sont remplaçables pour les essais. `noter`
 * reçoit, dès qu'il le sait, l'instant avant lequel le service ne veut plus rien recevoir : à garder d'un lancement à l'autre.
 */
export function creerClient({ contact, envoyer = fetch, attendre = (ms) => new Promise((r) => setTimeout(r, ms)), horloge = Date.now,
  octetsMax = OCTETS_MAX, dire = () => {}, noter = () => {}, lenteur: depart = 1 } = {}) {
  const agent = agentAvec(contact);
  let file = Promise.resolve();
  let pasAvant = 0;
  // La pause, en durées de la requête d'avant ; elle double à chaque refus, et ne redescend pas.
  let lenteur = depart;

  async function patienter() {
    const reste = pasAvant - horloge();
    if (reste > 0) {
      await attendre(reste);
    }
  }

  async function uneFois(requete) {
    await patienter();
    const debut = horloge();
    try {
      const reponse = await envoyer(SERVICE, {
        method: 'POST',
        redirect: 'error',
        credentials: 'omit',
        signal: AbortSignal.timeout(DELAI),
        headers: {
          'User-Agent': agent,
          Accept: 'application/sparql-results+json',
          'Accept-Encoding': 'gzip',
          'Content-Type': 'application/sparql-query; charset=utf-8',
        },
        body: requete,
      });
      if (reponse.status === 429) {
        const attente = lireRetryAfter(reponse.headers.get('retry-after'), horloge());
        await reponse.body?.cancel();
        return { attente };
      }
      if (reponse.status !== 200) {
        throw new ServiceIndisponible(`Le service a répondu ${reponse.status} (${await lireMotif(reponse)}).`,
          { tropLourde: reponse.status >= 500, statut: reponse.status });
      }
      return { lignes: lireLignes(await lireCorps(reponse, octetsMax)) };
    } catch (erreur) {
      const connue = erreur instanceof ServiceIndisponible ? erreur
        : new ServiceIndisponible(`Pas de réponse (${erreur?.name ?? 'erreur'}).`, { tropLourde: true });
      if (connue.tropLourde) {
        pasAvant = horloge() + ATTENTE_APRES_ERREUR;
        noter(pasAvant);
      }
      throw connue;
    } finally {
      pasAvant = Math.max(pasAvant, horloge() + Math.max(PAUSE_MIN, lenteur * (horloge() - debut)));
    }
  }

  async function insister(requete) {
    for (let essai = 1; essai <= ESSAIS_MAX; essai += 1) {
      const { lignes, attente } = await uneFois(requete);
      if (lignes !== undefined) {
        return lignes;
      }
      lenteur = Math.min(LENTEUR_MAX, 2 * lenteur);
      dire(`429 : attente de ${Math.round(attente / 1000)} s demandée par le service.`);
      pasAvant = Math.max(pasAvant, horloge() + attente);
      noter(pasAvant);
    }
    throw new ServiceIndisponible('Le service refuse encore : on arrête ici, on reprendra plus tard.', { statut: 429 });
  }

  return Object.freeze({
    /** Envoie une requête SPARQL, à son tour, et rend ses lignes. */
    demander(requete) {
      const tour = file.then(() => insister(requete));
      file = tour.catch(() => {});
      return tour;
    },
  });
}
