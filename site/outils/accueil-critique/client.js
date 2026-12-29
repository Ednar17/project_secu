// Le client des deux API publiques de Wikimédia dont la récolte a besoin : Wikidata, pour le nom des articles français et anglais d'une œuvre,
// et Wikipédia dans ces deux langues, pour leur texte. Une demande à la fois, une pause après chacune ; au premier refus (429, 403 ou tout autre
// statut), il s'arrête et le dit : il n'insiste pas, ne change ni d'agent ni d'adresse. Il n'écrit rien et n'envoie que des identifiants
// et des noms d'articles.

import { identifiantWikidata } from '../../site/externe.js';

/** L'agent présenté : ce que fait le programme, sans contact ni donnée personnelle (DONNEES.md dit cet écart aux usages). */
export const AGENT = 'unisson-recolte/0.1';
/** La pause après chaque réponse, en millisecondes : une seconde au moins, quoi que demande l'appelant. */
export const PAUSE_MIN = 1000;
/** Le 28/12/2026, Wikipédia a répondu 429 à la dixième demande espacée de 1,2 seconde : depuis, bien plus lent. */
const PAUSE = 6000;
const DELAI = 30_000;
/** Le plus gros corps accepté, en caractères : l'article le plus long en fait bien moins. */
const CORPS_MAX = 4_000_000;
/** Le nombre d'œuvres dont Wikidata donne l'article en une demande. */
export const PAR_DEMANDE = 50;

/** L'attente avant de relancer, après un refus, en secondes : ce que demande le service, cinq minutes au moins. */
export const ATTENTE_MIN = 300;

/** Les Wikipédias lues, dans l'ordre où on les préfère. */
export const LANGUES = Object.freeze(['fr', 'en']);

/** Le service refuse : on s'arrête. `attente` : les secondes à laisser passer avant de relancer. */
export class Arret extends Error {
  constructor(message, attente = 0) {
    super(message);
    this.attente = Math.max(ATTENTE_MIN, attente);
  }
}

/** Le client qui interroge le service, demandes en file, et s'arrête à son premier refus. */
export function creerClient({ chercher = fetch, attendre = (ms) => new Promise((r) => { setTimeout(r, ms); }), pause = PAUSE } = {}) {
  let file = Promise.resolve();
  let arrete = null;
  const compte = { demandes: 0 };

  async function envoyer(hote, parametres) {
    if (arrete !== null) {
      throw arrete;
    }
    compte.demandes += 1;
    const adresse = `https://${hote}/w/api.php?${new URLSearchParams({ ...parametres, format: 'json', formatversion: '2' })}`;
    try {
      const reponse = await chercher(adresse, { headers: { 'User-Agent': AGENT, Accept: 'application/json' }, redirect: 'error', signal: AbortSignal.timeout(DELAI) });
      if (reponse.status !== 200) {
        const delai = reponse.headers.get('retry-after') ?? '';
        const connu = /^[0-9]{1,6}$/.test(delai);
        throw new Arret(`${hote} a répondu ${reponse.status}${connu ? `, et demande d’attendre ${delai} secondes` : ''}.`, connu ? Number(delai) : 0);
      }
      const texte = await reponse.text();
      if (texte.length > CORPS_MAX) {
        throw new Arret(`${hote} : réponse trop longue.`);
      }
      const corps = JSON.parse(texte);
      if (corps.error !== undefined) {
        throw new Arret(`${hote} refuse la demande (${String(corps.error.code).slice(0, 40)}).`);
      }
      return corps;
    } catch (erreur) {
      arrete = erreur instanceof Arret ? erreur : new Arret(`${hote} : pas de réponse lisible (${erreur.name}).`);
      throw arrete;
    } finally {
      await attendre(Math.max(PAUSE_MIN, pause));
    }
  }

  /** Une demande n'est envoyée qu'une fois la précédente finie, sa pause comprise. */
  function demander(hote, parametres) {
    const suite = file.then(() => envoyer(hote, parametres));
    file = suite.catch(() => {});
    return suite;
  }

  return {
    compte,
    /** Le nom des articles de chaque œuvre : une Map, q -> { fr, en }, null pour une langue sans article. */
    async articles(qs) {
      if (qs.length > PAR_DEMANDE || !qs.every((q) => identifiantWikidata(q) === q)) {
        throw new RangeError('Identifiants refusés.');
      }
      const { entities } = await demander('www.wikidata.org', { action: 'wbgetentities', ids: qs.join('|'), props: 'sitelinks', sitefilter: 'frwiki|enwiki' });
      const nom = (q, langue) => {
        const titre = entities?.[q]?.sitelinks?.[`${langue}wiki`]?.title;
        return typeof titre === 'string' && titre !== '' ? titre : null;
      };
      return new Map(qs.map((q) => [q, { fr: nom(q, 'fr'), en: nom(q, 'en') }]));
    },
    /** Un article en texte brut, avec ses titres de section et sa révision ; null s'il n'existe pas. */
    async article(titre, langue = 'fr') {
      if (!LANGUES.includes(langue)) {
        throw new RangeError('Langue inconnue.');
      }
      const { query } = await demander(`${langue}.wikipedia.org`, { action: 'query', prop: 'extracts|revisions', rvprop: 'ids', explaintext: '1', titles: titre });
      const page = query?.pages?.[0];
      const revision = page?.revisions?.[0]?.revid;
      return typeof page?.extract === 'string' && Number.isSafeInteger(revision) && revision > 0
        ? { article: page.title, revision, extrait: page.extract } : null;
    },
  };
}
