// Les adresses des essais : celles qu'un lien peut porter, et quelques-unes, ordinaires, qu'il refuse.

/** Des adresses honnêtes : relatives au site, ou en https. */
export const ADRESSES_HONNETES = Object.freeze(['', '#', '#/catalogue', '#/oeuvre/le%20train', '/a/b?c=d#e', 'a/b.html',
  './a', '../a', '?q=a:b', '#javascript:x', 'https://exemple.test/a', 'HTTPS://EXEMPLE.test/']);

/** Un autre protocole, ou aucun : le site ne veut que « https », en toutes lettres. */
export const ADRESSES_REFUSEES = Object.freeze(['http://exemple.test/', '//exemple.test/a', 'ftp://exemple.test/', 'mailto:a@exemple.test',
  'javascript:x', 'https://']);
