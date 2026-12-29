// La visite complète d'une version du site : toutes les vues, tous les gestes, dans le même ordre pour chaque version.
// Chaque étape note ce qui se voit (la page en texte, le titre, l'endroit du focus) et ce qu'elle a coûté en nœuds.
// Deux versions qui font la même visite avec les mêmes notes sont, pour une personne, le même site.

import { enTexte } from '../../outils/faux-dom.js';
import { FRAPPES, TRIS, VERSIONS, ouvrirSite } from '../../outils/terrain.js';

const ASSEZ_LONG = 'Une phrase qui dit quelque chose du film, et qui le dit avec ses propres mots. '.repeat(12);

/** Un nœud dit en peu de mots : de quoi reconnaître celui qui a le focus. */
function decrire(noeud) {
  const texte = noeud.localName === 'body' ? '' : noeud.textContent.slice(0, 40);
  return `${noeud.localName}#${noeud.getAttribute('id') ?? ''}.${noeud.getAttribute('class') ?? ''} ${texte}`;
}

/** Visite une version (son nom, ou un dossier) ; rend un relevé : nom de l'étape → { page, titre, focus, compte }. */
export async function visiter(version, options) {
  const site = await ouvrirSite(VERSIONS[version] ?? version, options);
  const releve = {};
  async function noter(nom, action) {
    if (Object.hasOwn(releve, nom)) {
      throw new Error(`Deux étapes portent le même nom : ${nom}.`);
    }
    const { compte } = await site.compter(action);
    releve[nom] = {
      page: enTexte(site.document.body), titre: site.document.title, focus: decrire(site.document.activeElement), compte,
    };
  }

  await noter('accueil', () => {});
  const boutonTheme = site.document.getElementById('bouton-theme');
  for (const i of [1, 2, 3]) {
    await noter(`thème ${i}`, () => site.declencher(boutonTheme, 'click'));
  }

  // Le catalogue : les tris, la recherche, puis chaque filtre, valable ou non.
  await noter('catalogue', () => site.aller('#/catalogue'));
  const fiches = site.tous('.grille a').map((a) => a.getAttribute('href'));
  for (const tri of TRIS) {
    await noter(`tri ${tri}`, () => site.choisir('tri', tri));
  }
  for (const [i, texte] of FRAPPES.entries()) {
    await noter(`frappe ${i + 1} « ${texte} »`, () => site.saisir('#filtre-texte', texte));
  }
  await noter('des séries', () => site.choisir('type', 'serie'));
  await noter('puis des films', () => site.choisir('type', 'film'));
  const [, genre] = site.tous('input[name="genre"]');
  await noter('un genre', () => site.choisir('genre', genre.value));
  await noter('tous les genres', () => site.choisir('genre', ''));
  await noter('un pays', () => site.saisir('select', site.tous('option')[3].value, 'change'));
  await noter('réinitialiser', () => site.cliquer('Réinitialiser'));
  for (const [champ, annee] of [['de', '1990'], ['a', '2005'], ['a', '1700'], ['de', 'abc'], ['de', ''], ['a', '']]) {
    await noter(`année ${champ} « ${annee} »`, () => site.saisir(`#filtre-${champ}`, annee));
  }
  await noter('introuvable', () => site.saisir('#filtre-texte', 'zzzz'));
  await noter('toujours introuvable', () => site.saisir('#filtre-texte', 'zzzzz'));
  await noter('tout réafficher', () => site.cliquer('Tout réafficher'));
  await noter('un filtre avant de partir', () => site.saisir('#filtre-texte', 'le'));
  await noter('partir', () => site.aller('#/methode'));
  await noter('revenir : le filtre est resté', () => site.aller('#/catalogue'));
  await noter('réinitialiser encore', () => site.cliquer('Réinitialiser'));

  // Toutes les fiches, et tous leurs rideaux de divulgâchis.
  let rideaux = 0;
  for (const fiche of fiches) {
    await noter(fiche, () => site.aller(fiche));
    for (const [i, bouton] of site.tous('.divulgache-bouton').entries()) {
      rideaux += 1;
      await noter(`${fiche}, rideau ${i} ouvert`, () => site.declencher(bouton, 'click'));
      await noter(`${fiche}, rideau ${i} refermé`, () => site.declencher(bouton, 'click'));
    }
  }

  // Écrire une critique : les refus, l'envoi, la modification, la suppression.
  const envoyer = () => site.declencher(site.un('form'), 'submit');
  await noter('envoi vide', envoyer);
  await noter('envoi vide, encore', envoyer);
  await noter('une note', () => site.choisir('note', '8'));
  await noter('un texte trop court', () => site.saisir('textarea', 'Trop court.'));
  await noter('envoi trop court', envoyer);
  await noter('un texte assez long', () => site.saisir('textarea', ASSEZ_LONG));
  await noter('un critère', () => site.saisir('.grille-criteres select', '6', 'change'));
  await noter('un divulgâchis', () => site.cocher('input[name="divulgache"]', true));
  await noter('publier', envoyer);
  await noter('modifier', () => site.cliquer('Modifier'));
  await noter('un autre texte', () => site.saisir('textarea', `${ASSEZ_LONG}Et une phrase de plus.`));
  await noter('enregistrer la modification', envoyer);
  await noter('supprimer ?', () => site.cliquer('Supprimer'));
  await noter('annuler', () => site.cliquer('Annuler'));
  await noter('supprimer ? encore', () => site.cliquer('Supprimer'));
  await noter('confirmer', () => site.cliquer('Confirmer la suppression'));

  await noter('retour à l’accueil', () => site.aller('#/'));
  await noter('adresse inconnue', () => site.aller('#/nulle/part'));
  await noter('œuvre inconnue', () => site.aller('#/oeuvre/inconnue'));
  await noter('adresse illisible', () => site.aller('#/%E0%A4%A'));

  const { erreurs } = site;
  site.fermer();
  return { releve, erreurs, fiches: fiches.length, rideaux };
}
