// L'adaptateur « local » : un modèle qui tourne sur cet ordinateur, servi par Ollama. Le seul fichier de ce dossier qui parle à quelqu'un, et il ne
// parle qu'à 127.0.0.1 : les avis ne quittent pas la machine. Il se choisit exprès (SYNTHESE_DES_AVIS, site/reglages.js).
// Le schéma tient la forme de la réponse ; verifier.js cherche ensuite chaque citation dans son avis, comme pour n'importe quel autre adaptateur.

import { BORNES } from '../../site/synthese-avis.js';
import { ecrireLaConsigne } from './consigne.js';

export const ADRESSE = 'http://127.0.0.1:11434';
/** Écrit ici, jamais lu d'un réglage : Ollama sait aussi relayer des modèles « cloud », qui enverraient les avis ailleurs. */
export const MODELE = 'ministral-3:3b';

// Le plus gros envoi (avis.js : environ 53 000 caractères) fait 13 000 jetons, à quatre caractères l'un, et tient. Toujours la même fenêtre : en
// changer recharge le modèle, vingt secondes. Plus grande, elle déborde d'une carte de 6 Go. Un envoi qui n'y tient pas est refusé, jamais coupé (`truncate`).
const FENETRE = 16_384;
const JETONS_DE_LA_REPONSE = 600;
const OCTETS_MAX = 64 * 1024;

// Ni longueur maximale ni motif : Ollama tient la première en coupant au milieu d'un mot, et le modèle tourne en rond sous le second (essayés).
const points = { type: 'array', maxItems: BORNES.points + 1, items: { type: 'object', additionalProperties: false, required: ['avis', 'citation'],
  properties: { avis: { type: 'integer' }, citation: { type: 'string' } } } };
const SCHEMA = Object.freeze({ type: 'object', additionalProperties: false, required: ['forts', 'faibles'], properties: { forts: points, faibles: points } });

/** L'adresse, si elle est celle de cet ordinateur, en chiffres : un nom, même « localhost », peut mener ailleurs. Sinon, elle lève. */
export function adresseLocale(brute) {
  if (typeof brute !== 'string' || !/^http:\/\/127\.0\.0\.1:[1-9][0-9]{0,4}$/.test(brute) || Number(brute.split(':')[2]) > 65_535) {
    throw new RangeError('Le modèle local ne se demande qu’à http://127.0.0.1:port.');
  }
  return brute;
}

async function lireBorne(reponse) {
  const morceaux = [];
  let taille = 0;
  for await (const morceau of reponse.body) {
    taille += morceau.length;
    if (taille > OCTETS_MAX) {
      throw new Error('Réponse trop longue.');
    }
    morceaux.push(morceau);
  }
  return JSON.parse(Buffer.concat(morceaux).toString('utf8'));
}

/** Le corps de la demande : les règles et les avis dans deux messages, aucun outil. */
export function demandeDe({ avis, langue }) {
  const { systeme, donnees } = ecrireLaConsigne({ avis, langue });
  return { model: MODELE, stream: false, truncate: false, keep_alive: '2m', format: SCHEMA,
    messages: [{ role: 'system', content: systeme }, { role: 'user', content: donnees }],
    // Au plus probable. Les mêmes avis donnent presque le même choix, pas toujours : le banc, lancé deux fois, change quelques phrases.
    options: { temperature: 0, seed: 1, num_ctx: FENETRE, num_predict: JETONS_DE_LA_REPONSE } };
}

/** L'adaptateur, au contrat de SYNTHESE.md. `adresse` : pour les essais, un faux serveur sur un autre port de cet ordinateur. */
export function creerLocal({ adresse = ADRESSE } = {}) {
  const cible = `${adresseLocale(adresse)}/api/chat`;
  return Object.freeze({ nom: `local ${MODELE}`, version: 2, demonstration: false,
    // Le modèle met une vingtaine de secondes à se charger quand il dormait.
    delai: 90_000,
    async resumer(demande, { signal } = {}) {
      const reponse = await fetch(cible, { method: 'POST', redirect: 'error', signal, headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(demandeDe(demande)) });
      if (!reponse.ok) {
        await reponse.body?.cancel();
        throw new Error(`Le modèle local a refusé (${reponse.status}).`);
      }
      const lu = await lireBorne(reponse);
      if (lu?.model !== MODELE || lu.done !== true || typeof lu.message?.content !== 'string') {
        throw new Error('Réponse inattendue du modèle local.');
      }
      try {
        // Coupée à la limite de jetons, la réponse n'est pas une synthèse : ni panne ni réparation, un refus.
        return lu.done_reason === 'stop' ? JSON.parse(lu.message.content) : null;
      } catch {
        return null;
      }
    } });
}
