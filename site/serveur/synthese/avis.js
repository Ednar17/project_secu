// Ce qui part vers l'adaptateur : des critiques d'un titre, il ne reste que des textes et des notes. Ni compte, ni pseudo, ni identifiant,
// ni date ; un nom d'auteur, un lien, une adresse ou un numéro écrits dans un texte y sont masqués. Le nombre et la longueur sont bornés.

import { alleger, ecarteLAvis } from './filtres.js';
import { dedoublonner, estMiseDeCote, resumer } from '../../site/notes.js';
import { POINT_MAX, controlerTexte, estNote } from '../../site/regles.js';
import { texteSimple } from '../../site/synthese-avis.js';

/** Le plus d'avis envoyés : les plus récents. */
export const AVIS_MAX = 40;
/** Le plus de caractères d'un texte de critique, puis de l'avis entier, avec son pour et son contre. */
const CORPS_MAX = 1000;
export const LONGUEUR_PAR_AVIS = 1320;
/** Ce que la critique dit en une ligne, à la fin de son texte (la démonstration le relit). */
export const LIGNES = Object.freeze({ pour: 'Le pour : ', contre: 'Le contre : ' });

// Chaque suite est bornée : une longue ligne sans espace ne se relit pas en entier depuis chaque lettre.
const PERSONNELS = Object.freeze([
  [/(?:\bhttps?:\/\/|\bwww\.)\S+/giu, '[lien]'],
  [/[^\s@]{1,64}@[^\s@]{1,255}/gu, '[adresse]'],
  [/@[\p{L}\p{N}_.-]{1,64}/gu, '[nom]'],
  [/(?<!\d)(?:\+ ?)?\d(?:[ .-]?\d){8,14}(?!\d)/gu, '[numéro]'],
]);

/** Une fonction qui masque ce qui désigne quelqu'un : d'abord les noms des auteurs du titre, à la casse près. */
function masquer(critiques) {
  const noms = [...new Set(critiques.flatMap((c) => [c.auteur, c.pseudo, c.nom]).map((nom) => texteSimple(nom, 100)).filter((nom) => nom !== ''))]
    .sort((a, b) => b.length - a.length).map((nom) => nom.replace(/[\\^$.*+?()[\]{}|/]/g, '\\$&'));
  const DES_NOMS = noms.length === 0 ? null : new RegExp(`(?<![\\p{L}\\p{N}_])(?:${noms.join('|')})(?![\\p{L}\\p{N}\\p{M}_])`, 'giu');
  return (texte) => PERSONNELS.reduce((t, [motif, mot]) => t.replace(motif, mot), DES_NOMS === null ? texte : texte.replace(DES_NOMS, '[nom]'));
}

const instant = (c) => Date.parse(c.modifieeLe ?? c.date) || 0;
const parTexte = (a, b) => b.note - a.note || (a.texte < b.texte ? -1 : a.texte > b.texte ? 1 : 0);

/**
 * Les avis à envoyer, [{ note, texte, critique }], depuis les critiques d'un titre telles que source.js les rend ; `critique`, l'identifiant de
 * chacun, ne part pas (preparerLesAvis). Sont écartés les divulgâchis (la synthèse les révélerait), un second avis du même compte, ceux que le
 * site met de côté (rafales.js) et ceux que ses règles refusent ; puis, d'après leurs mots (filtres.js), ceux qui racontent l'intrigue ou parlent au modèle, et dans les autres les phrases gênantes.
 * L'ordre vient du contenu : il ne dit pas qui est arrivé quand, et les mêmes avis donnent toujours le même envoi.
 */
export function preparer(critiques) {
  const uniques = dedoublonner(critiques.filter((c) => estNote(c?.note)));
  const resume = resumer(uniques);
  const couvrir = masquer(critiques);
  const net = (brut, max) => texteSimple(couvrir(texteSimple(brut, 6000)), max);
  return uniques
    .filter((c) => c.divulgache === false && !estMiseDeCote(c, resume) && controlerTexte(c.texte).faute === null
      && ![c.texte, c.pour, c.contre].some((t) => ecarteLAvis(texteSimple(t, 6000))))
    .sort((a, b) => instant(b) - instant(a)).slice(0, AVIS_MAX)
    .map((c) => ({ critique: c.id, note: c.note, texte: [alleger(net(c.texte, CORPS_MAX)), ...Object.entries(LIGNES).map(([cle, debut]) => {
      const point = alleger(net(c[cle], POINT_MAX));
      return point === '' ? '' : debut + point;
    })].filter((ligne) => ligne !== '').join('\n') }))
    .filter((a) => a.texte !== '').sort(parTexte);
}

/** Ce qui part : la note et le texte, rien d'autre. */
export const preparerLesAvis = (critiques) => preparer(critiques).map(({ note, texte }) => ({ note, texte }));
