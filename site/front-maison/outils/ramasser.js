// Le ramasse-miettes à la demande, pour les essais de fuite de mémoire. Une référence faible (WeakRef) ne retient pas
// son objet : si l'objet est encore là après le passage du ramasse-miettes, c'est que quelqu'un d'autre le retient.
import v8 from 'node:v8';
import vm from 'node:vm';

v8.setFlagsFromString('--expose-gc');
// V8 récrit les fonctions très employées en plus rapide, sur un autre fil, et ce travail tient les objets qu'il regarde. S'il finit après
// nous, la dernière vue paraît retenue, sans fuite. Une mesure de mémoire n'a pas besoin de vitesse : ici, on s'en passe. Pour revoir la
// faute, retirer cette ligne et lancer « node --concurrent-recompilation-delay=300 essais/noyau/portee-libre.test.js » : elle vient à chaque fois.
v8.setFlagsFromString('--no-opt');
const passer = vm.runInNewContext('gc');

/** Fait passer le ramasse-miettes, après avoir laissé finir la tâche en cours (une WeakRef lue la retient jusque-là). */
export async function ramasser() {
  for (let i = 0; i < 3; i += 1) {
    await new Promise((resoudre) => {
      setImmediate(resoudre);
    });
    passer();
  }
}

/** Combien des objets visés par ces références faibles sont encore en mémoire. */
export async function encoreLa(references) {
  await ramasser();
  return references.filter((r) => r.deref() !== undefined).length;
}
