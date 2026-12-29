// Les attributs dont les éléments ont besoin, ajoutés à la liste blanche du noyau. À donner à creerGabarits() :
//
//   const { el } = creerGabarits(REGLES_DES_ELEMENTS);
//
// L'image : la liste d'invités du vestiaire, avec cinq noms de plus. Chacun relie un bouton à ce qu'il ouvre ; aucun ne porte de code
// ni d'adresse.

import { REGLES } from '../noyau/noyau.js';

/** Un identifiant de la page. */
const NOM = /^[A-Za-z][\w-]*$/;

export const REGLES_DES_ELEMENTS = Object.freeze({
  ...REGLES,
  popover: ['auto', 'manual', 'hint'],
  popovertarget: NOM,
  commandfor: NOM,
  command: ['show-modal', 'close', 'request-close', 'show-popover', 'hide-popover', 'toggle-popover'],
  closedby: ['any', 'closerequest', 'none'],
});
