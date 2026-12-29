// Relève les notes de TVmaze (sans clé), de Trakt ou de TMDB pour les œuvres les plus connues du catalogue. À lancer à la main :
//   node outils/relever.js tvmaze --envoyer --max 3000   # les séries, une bonne heure ; relancé, il continue plus loin
//   node outils/relever.js trakt               # à blanc : dit ce qu'il demanderait, n'envoie rien
//   node outils/relever.js trakt --envoyer     # pour de vrai ; la clé est dans .env (modèle : .env.exemple)
//   node outils/relever.js trakt --effacer     # efface toutes ses réponses du disque
// Ctrl+C l'arrête sans rien perdre. Ce qui est relevé n'apparaît sur le site que si site/reglages.js l'ouvre (DETAILS.md).

import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { rendreLeVerrou } from './fichiers.js';
import { lancer } from './releves/commande.js';

const RACINE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

process.exitCode = await lancer(process.argv.slice(2), {
  catalogue: path.join(RACINE, 'donnees', 'catalogue'),
  fichierDesCles: path.join(RACINE, '.env'),
  sortie: (texte) => console.log(texte),
  enCours: (dossier) => process.once('SIGINT', () => {
    rendreLeVerrou(dossier);
    process.exit(130);
  }),
});
