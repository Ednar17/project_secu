// Les synthèses des avis, une par titre : gardée tant que ses avis ne changent pas, refaite sinon, et jamais plus souvent que les plafonds.
// Chaque calcul se paiera au fournisseur : une demande de la page n'en lance un que si l'ensemble des avis est nouveau, et il compte même
// s'il échoue. Tout est en mémoire : un redémarrage remet les compteurs à zéro (SYNTHESE.md, « Questions ouvertes »).

import { createHash } from 'node:crypto';

import { CATALOGUE } from '../../site/catalogue.js';
import { EXEMPLES } from '../../site/exemples.js';
import { SOURCE_DES_CRITIQUES, SYNTHESE_DES_AVIS } from '../../site/reglages.js';
import { AVIS_MIN, lireLaSynthese } from '../../site/synthese-avis.js';
import { ADAPTATEURS } from './adaptateurs.js';
import { preparer } from './avis.js';
import { VERSION_DE_LA_CONSIGNE } from './consigne.js';
import { composer } from './verifier.js';

/** Les durées sont en millisecondes. */
export const REGLAGES_DES_CALCULS = Object.freeze({
  /** Les calculs, par titre et pour tout le site, dans une fenêtre d'un jour. */
  parTitre: 4,
  enTout: 100,
  fenetre: 24 * 60 * 60 * 1000,
  /**
   * Le temps laissé à l'adaptateur, sauf s'il dit le sien, et l'attente après une panne. La page, elle, attend 15 secondes : un calcul plus long
   * se finit sans elle, et sert à la demande suivante.
   */
  delai: 10_000,
  reessai: 10 * 60 * 1000,
  /** Les titres retenus. */
  titresMax: 500,
});

const AUCUNE = Object.freeze({ etat: 'aucune' });
const INDISPONIBLE = Object.freeze({ etat: 'indisponible' });

/** Le numéro d'avis de chaque point devient l'identifiant de sa critique, celui que la page connaît déjà ; relue une dernière fois, sous sa forme publique. */
function rendre(reponse, prets) {
  if (reponse.etat !== 'prete') {
    return reponse;
  }
  const { avis, demonstration, resume } = reponse;
  const [forts, faibles] = [reponse.forts, reponse.faibles].map((points) => points.map(({ citation, numero }) => ({ citation, critique: prets[numero - 1].critique })));
  const synthese = lireLaSynthese({ resume, forts, faibles });
  return synthese === null ? AUCUNE : { etat: 'prete', ...synthese, avis, demonstration };
}

/** Demande les synthèses d'avis à l'adaptateur et les rend sous leur forme publique. */
export class Syntheses {
  #adaptateur;
  #lire;
  #langue;
  #horloge;
  #journal;
  #reglages;
  #titres = new Map(); // Q… -> { empreinte, reponse (une promesse), jusqua, calculs : les instants }
  #calculs = [];

  /** `lireLesCritiques(q)` : les critiques d'un titre, comme source.js les rend. Sans adaptateur ou sans lecteur, il n'y a jamais de synthèse. */
  constructor({ adaptateur, lireLesCritiques, langue = 'fr', horloge = () => performance.now(),
    journal = (mot) => console.error(`Synthèse des avis : ${mot}.`), reglages = {} }) {
    this.#adaptateur = adaptateur ?? null;
    this.#lire = lireLesCritiques ?? null;
    this.#langue = langue;
    this.#horloge = horloge;
    this.#journal = journal;
    this.#reglages = { ...REGLAGES_DES_CALCULS, ...reglages };
  }

  get titres() {
    return this.#titres.size;
  }

  /** { etat: 'aucune' }, { etat: 'indisponible' } ou { etat: 'prete', resume, forts, faibles, avis, demonstration }, chaque point étant { citation, critique } ; ne lève jamais. */
  async pour(q) {
    if (this.#adaptateur === null || this.#lire === null) {
      return AUCUNE;
    }
    let prets;
    try {
      prets = preparer(await this.#lire(q));
    } catch {
      this.#journal('avis illisibles');
      return INDISPONIBLE;
    }
    const avis = prets.map(({ note, texte }) => ({ note, texte }));
    // Les identifiants ne sont pas gardés : ils se remettent à chaque réponse, d'après les avis du moment.
    const avecSources = async (reponse) => rendre(await reponse, prets);
    if (avis.length < AVIS_MIN) {
      return AUCUNE;
    }
    // Rien d'asynchrone d'ici à l'écriture dans #titres : deux demandes arrivées ensemble font un seul calcul.
    const { nom, version } = this.#adaptateur;
    const empreinte = createHash('sha256').update(JSON.stringify([nom, version, VERSION_DE_LA_CONSIGNE, this.#langue, avis])).digest('hex');
    const maintenant = this.#horloge();
    const garde = this.#titres.get(q);
    if (garde?.empreinte === empreinte && maintenant < garde.jusqua) {
      this.#garder(q, garde);
      return avecSources(garde.reponse);
    }
    const recents = (instants) => instants.filter((t) => t > maintenant - this.#reglages.fenetre);
    const siens = recents(garde?.calculs ?? []);
    this.#calculs = recents(this.#calculs);
    // Sans rien à payer, un titre très commenté ne doit pas perdre son encart au quatrième avis de la journée.
    const { gratuit = false } = this.#adaptateur;
    if (!gratuit && (siens.length >= this.#reglages.parTitre || this.#calculs.length >= this.#reglages.enTout)) {
      return INDISPONIBLE;
    }
    if (!gratuit) {
      siens.push(maintenant);
      this.#calculs.push(maintenant);
    }
    const entree = { empreinte, jusqua: Infinity, calculs: siens, reponse: null };
    entree.reponse = this.#calculer(avis).catch(() => {
      // La cause ne s'écrit pas : le message d'un fournisseur peut recopier une clé ou un avis.
      this.#journal('adaptateur en panne');
      entree.jusqua = this.#horloge() + this.#reglages.reessai;
      return INDISPONIBLE;
    });
    this.#garder(q, entree);
    return avecSources(entree.reponse);
  }

  /** Le dernier lu passe en dernier : c'est le plus ancien qu'on oublie. */
  #garder(q, entree) {
    this.#titres.delete(q);
    this.#titres.set(q, entree);
    if (this.#titres.size > this.#reglages.titresMax) {
      this.#titres.delete(this.#titres.keys().next().value);
    }
  }

  async #calculer(avis) {
    const arret = new AbortController();
    let minuteur;
    try {
      const sortie = await Promise.race([
        this.#adaptateur.resumer({ avis: structuredClone(avis), langue: this.#langue }, { signal: arret.signal }),
        new Promise((_, rejeter) => {
          minuteur = setTimeout(() => rejeter(new Error('Trop long.')), this.#adaptateur.delai ?? this.#reglages.delai);
        }),
      ]);
      const synthese = composer(sortie, avis);
      if (synthese === null) {
        this.#journal('sortie refusée');
        return AUCUNE;
      }
      return { etat: 'prete', ...synthese, avis: avis.length, demonstration: this.#adaptateur.demonstration };
    } finally {
      clearTimeout(minuteur);
      arret.abort();
    }
  }
}

const ID_PAR_Q = new Map(CATALOGUE.filter((o) => o.wikidata !== '').map((o) => [o.wikidata, o.id]));

/** Les critiques d'exemple d'un titre. Celles qu'un visiteur essaie d'écrire ne quittent pas sa page : elles n'y sont pas. */
export async function critiquesDeDemonstration(q) {
  const id = ID_PAR_Q.get(q);
  return id === undefined ? [] : EXEMPLES.filter((c) => c.oeuvre === id);
}

/** Les synthèses selon les réglages du site. Sur la source « langage », il faut `lireLesCritiques` (critiques-du-langage.js) : sans lui, il n'y en a pas. */
export function creerSyntheses({ mode = SYNTHESE_DES_AVIS, source = SOURCE_DES_CRITIQUES,
  lireLesCritiques = source === 'demonstration' ? critiquesDeDemonstration : null } = {}) {
  if (!Object.hasOwn(ADAPTATEURS, mode)) {
    throw new Error('Adaptateur de synthèse inconnu : voir SYNTHESE_DES_AVIS, site/reglages.js.');
  }
  return new Syntheses({ adaptateur: ADAPTATEURS[mode], lireLesCritiques });
}
