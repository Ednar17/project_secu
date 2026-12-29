// Lance les essais sur toutes les versions de Node : depuis Node 22, `node --test` n'accepte plus un dossier.
import { readdirSync } from 'node:fs';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

const fichiers = [];
const parcourir = (dossier) => {
  for (const entree of readdirSync(dossier, { withFileTypes: true })) {
    const chemin = join(dossier, entree.name);
    if (entree.isDirectory()) parcourir(chemin);
    else if (entree.name.endsWith('.test.js')) fichiers.push(chemin);
  }
};
process.argv.slice(2).forEach(parcourir);
if (fichiers.length === 0) {
  console.error('Aucun essai trouvé.');
  process.exit(1);
}
const { status } = spawnSync(process.execPath, ['--test', ...fichiers.sort()], { stdio: 'inherit' });
process.exit(status ?? 1);
