// Ce que les listes de l'agrégateur acceptent, écrit une fois pour la page et pour le serveur : les formes d'une œuvre et les
// ordres d'une liste, avec leur nom à l'écran. Module pur.

export const FORMES = Object.freeze({
  film: Object.freeze({ animation: 'Animation', documentaire: 'Documentaires', court: 'Courts métrages', telefilm: 'Téléfilms' }),
  serie: Object.freeze({ mini: 'Mini-séries', animation: 'Animation', documentaire: 'Documentaires', web: 'Web-séries' }),
});

/** Les ordres : leur nom sur leur pastille, et dans la phrase qui dit combien d'œuvres sont là. */
export const TRIS = Object.freeze({
  pertinence: Object.freeze({ nom: 'Les plus proches', phrase: 'les plus proches de votre recherche d’abord' }),
  connues: Object.freeze({ nom: 'Les plus connus', phrase: 'les plus connus d’abord' }),
  note: Object.freeze({ nom: 'Les mieux notés', phrase: 'les mieux notés d’abord' }),
  recentes: Object.freeze({ nom: 'Les plus récents', phrase: 'les plus récents d’abord' }),
  titre: Object.freeze({ nom: 'De A à Z', phrase: 'de A à Z' }),
});
