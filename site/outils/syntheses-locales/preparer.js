// Demande à un modèle local un brouillon de synthèse pour chaque œuvre de démonstration qui a assez d'avis. À lancer à la main, Ollama ouvert :
//   node outils/syntheses-locales/preparer.js <brouillons.jsonl> [œuvre…]
// Une demande à la fois, à 127.0.0.1 seulement. Rien n'entre dans le site d'ici : un brouillon se relit contre ses avis, et ceux qui sont fidèles vont
// dans donnees/syntheses-locales/paires.jsonl, d'où ranger.js écrit le fichier du site.

import { appendFileSync } from 'node:fs';

import { CATALOGUE } from '../../site/catalogue.js';
import { EXEMPLES } from '../../site/exemples.js';
import { MODELE, VERSION_DE_L_INVITE, avisLisibles, demandeDe, reprochesDe } from './texte.js';

const ADRESSE = 'http://127.0.0.1:11434/api/chat';

async function demander(corps) {
  const reponse = await fetch(ADRESSE, { method: 'POST', redirect: 'error', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(corps),
    signal: AbortSignal.timeout(280_000) });
  const lu = await reponse.json();
  if (!reponse.ok || lu.model !== MODELE || lu.done_reason !== 'stop') {
    throw new Error(`Ollama : ${reponse.status} ${lu.error ?? lu.done_reason}`);
  }
  return lu;
}

const [sortie, ...voulues] = process.argv.slice(2);
if (sortie === undefined) {
  console.error('Dire où écrire les brouillons.');
  process.exit(1);
}
for (const oeuvre of CATALOGUE.filter((o) => voulues.length === 0 || voulues.includes(o.id))) {
  const avis = avisLisibles(EXEMPLES.filter((c) => c.oeuvre === oeuvre.id));
  if (avis === null) {
    continue;
  }
  const debut = Date.now();
  let lu = null;
  let plantages = 0;
  // Un plantage de la carte graphique a déjà eu lieu : une seconde chance, pas trois.
  while (lu === null && plantages < 2) {
    try {
      lu = await demander(demandeDe(avis));
    } catch (erreur) {
      plantages += 1;
      console.error(`${oeuvre.id} : ${erreur.message}`);
    }
  }
  const texte = lu?.message.content.trim() ?? null;
  const ligne = { oeuvre: oeuvre.id, q: oeuvre.wikidata, invite: VERSION_DE_L_INVITE, secondes: Math.round((Date.now() - debut) / 100) / 10,
    chargement: Math.round((lu?.load_duration ?? 0) / 1e8) / 10, plantages, reproches: texte === null ? ['aucune réponse'] : reprochesDe(texte), texte };
  appendFileSync(sortie, `${JSON.stringify(ligne)}\n`);
  console.log(`## ${ligne.oeuvre} ${ligne.secondes} s (chargement ${ligne.chargement}) ${ligne.reproches.join(', ')}\n${texte}\n`);
}
