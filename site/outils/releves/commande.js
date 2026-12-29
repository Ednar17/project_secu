// La commande d'outils/relever.js : lire ce qu'on lui demande, dire ce qu'elle ferait, et ne le faire que si on l'a écrit en toutes
// lettres (--envoyer). Un mot qu'elle ne connaît pas arrête tout : une faute de frappe n'envoie rien.

import { createReadStream, promises as fsp } from 'node:fs';
import path from 'node:path';
import { createInterface } from 'node:readline';

import { SOURCES } from '../sources/index.js';
import { lireLesCles } from '../sources/cles.js';
import { choisir, effacer, lireLeCache, lireLeCompte, plafondsDe, relever } from './boucle.js';
import { AGENT, Arret } from './client.js';

/** Celles qu'on interroge œuvre par œuvre : toutes, sauf Wikidata, qui a son propre programme. */
const A_RELEVER = SOURCES.filter((s) => s.adresse !== undefined);
export const USAGE = `node outils/relever.js <${A_RELEVER.map((s) => s.code).join('|')}> [--type serie|film] [--max N] [--envoyer]
${A_RELEVER.map((s) => `  ${s.code} : ${plafondsDe(s).execution} au plus par lancement`).join('\n')}
node outils/relever.js <source> --effacer`;

/** Les mots de la commande ; null si l'un d'eux ne va pas. */
export function lireLaCommande([code, ...mots]) {
  const source = A_RELEVER.find((s) => s.code === code);
  if (source === undefined) {
    return null;
  }
  const { execution } = plafondsDe(source);
  const lue = { source, type: 'serie', max: execution, envoyer: false, effacer: false };
  while (mots.length > 0) {
    const mot = mots.shift();
    if (mot === '--envoyer' || mot === '--effacer') {
      lue[mot.slice(2)] = true;
    } else if (mot === '--type' && (source.types ?? ['serie', 'film']).includes(mots[0])) {
      lue.type = mots.shift();
    } else if (mot === '--max' && /^[1-9][0-9]{0,3}$/.test(mots[0] ?? '') && Number(mots[0]) <= execution) {
      lue.max = Number(mots.shift());
    } else {
      return null;
    }
  }
  return lue.envoyer && lue.effacer ? null : lue;
}

async function* lireLesOeuvres(fichier) {
  const flux = createReadStream(fichier);
  try {
    for await (const ligne of createInterface({ input: flux, crlfDelay: Infinity })) {
      yield JSON.parse(ligne);
    }
  } finally {
    flux.destroy();
  }
}

/** Ce que l'on ferait, sans l'envoyer ni ouvrir le fichier des clés. */
async function aBlanc({ source, type, max }, dossier, oeuvres, maintenant, dire) {
  const jour = new Date(maintenant).toISOString().slice(0, 10);
  const [cache, compte] = [await lireLeCache(dossier), await lireLeCompte(dossier, maintenant)];
  const { aDemander, sansAdresse, fraiches } = await choisir({ oeuvres, source, cache, type, jour });
  const [plafonds, appels, aCles] = [plafondsDe(source), source.appels ?? 1, source.cles.length > 0];
  const n = Math.min(aDemander.length, max, Math.floor((plafonds.jour - compte.envoyees) / appels));
  dire(`À blanc : rien n’est envoyé à ${source.nom}${aCles ? ', et .env n’est pas ouvert' : ''}.`);
  dire(`À demander (${type === 'serie' ? 'séries' : 'films sans note'}, les plus connus d’abord) : ${aDemander.length}${plafonds.total === Infinity ? '' : ` sous le plafond de ${plafonds.total} œuvres en tout`} ; `
    + `${fraiches} déjà en cache, ${sansAdresse} passées faute d’identifiant.`);
  dire(`Ce lancement en demanderait ${n}${appels === 1 ? '' : `, ${appels} appels chacune au plus`}, un appel toutes les ${source.pause / 1000} s au moins : ${Math.ceil((n * appels * source.pause) / 60_000)} min environ.`);
  dire(`Plafonds : ${plafonds.execution} œuvres par lancement, ${plafonds.jour} appels par jour (${compte.envoyees} déjà envoyées aujourd’hui).`);
  dire(`En-têtes : User-Agent ${AGENT}${aCles ? `, et la clé ${source.cles.join(', ')}, jamais dans l’adresse` : ''}. Les premières demandes :`);
  aDemander.slice(0, Math.min(5, n)).forEach((o) => dire(`  GET ${source.adresse(o)}   (${o.q})`));
  dire(`Pour envoyer : ajouter --envoyer.`);
}

/** Lance la commande et rend son code de sortie. `reseau` : ce que les essais remplacent (envoyer, attendre, hasard). */
export async function lancer(mots, { catalogue, fichierDesCles, sortie, horloge = Date.now, enCours = () => {}, ...reseau }) {
  const commande = lireLaCommande(mots);
  if (commande === null) {
    sortie(USAGE);
    return 1;
  }
  const { source, type, max } = commande;
  const dossier = path.join(catalogue, 'brut', 'releves', source.code);
  let cles = new Map();
  // Dernier filet : si une clé arrivait dans un message, elle n'en sortirait pas.
  const dire = (texte) => sortie([...cles.values()].reduce((t, cle) => cle.cacherDans(t), String(texte)));
  try {
    if (commande.effacer) {
      dire(`${await effacer(dossier, source, '', true)} réponses de ${source.nom} effacées. Relancez node outils/construire.js.`);
      return 0;
    }
    const fichier = path.join(catalogue, 'oeuvres.jsonl');
    if (!await fsp.access(fichier).then(() => true, () => false)) {
      dire('Le catalogue n’est pas construit : lancez d’abord node outils/construire.js.');
      return 1;
    }
    if (!commande.envoyer) {
      await aBlanc(commande, dossier, lireLesOeuvres(fichier), horloge(), dire);
      return 0;
    }
    const texte = source.cles.length === 0 ? '' : await fsp.readFile(fichierDesCles, 'utf8').catch((erreur) => {
      if (erreur.code === 'ENOENT') {
        return '';
      }
      throw erreur;
    });
    cles = lireLesCles(texte, source.cles);
    const manque = source.cles.filter((nom) => !cles.has(nom));
    if (manque.length > 0) {
      dire(`Il manque ${manque.join(', ')} dans le fichier .env, à la racine du dépôt (modèle : .env.exemple). Rien n’a été envoyé.`);
      return 1;
    }
    enCours(dossier);
    const b = await relever({ source, cles, dossier, oeuvres: lireLesOeuvres(fichier), type, max, horloge, dire, ...reseau });
    dire(`${source.nom} : ${b.envoyees} demandes envoyées, ${b.notees} notes, ${b.sansNote} œuvres sans note, ${b.inconnues} inconnues de la source, ${b.illisibles} réponses illisibles.`);
    dire(b.raison === null ? 'Tout est relevé. Suite : node outils/construire.js' : `Arrêt : ${b.raison} La même commande reprendra à la suite.`);
    return b.raison === null ? 0 : 2;
  } catch (erreur) {
    dire(erreur instanceof Arret ? erreur.message : `Erreur : ${erreur?.message ?? 'inconnue'}`);
    return 1;
  }
}
