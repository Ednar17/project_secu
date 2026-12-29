// Le faux serveur des essais du langage (langage.test.js, lectures.test.js, rendu.test.js), écrit d'après CONTRAT.md. Il prend la place
// de globalThis.fetch : à l'essai de remettre le vrai. Ce n'est pas un essai lui-même.
import { randomBytes, randomUUID } from 'node:crypto';

import { ligneDe } from '../outils/oeuvres-en-sql.js';
import { CATALOGUE } from '../site/catalogue.js';
import { uuidDeQ } from '../site/references.js';
import { longueur } from '../site/regles.js';
import { LIGNES_DU_LANGAGE, ROUTES_DU_LANGAGE } from '../site/reseau.js';

const ORIGINE = 'http://127.0.0.1:8000';
const ROMA = CATALOGUE.find((o) => o.id === 'roma').wikidata;
export const TEXTE = 'Une critique écrite pour les essais, assez longue pour être une critique, et qui ne dit rien de personne. '.repeat(3).trim();

// Le message de chaque refus, comme l'hôte l'écrit (CONTRAT.md, « La réponse »).
const MESSAGES = { 400: 'requete refusee', 401: 'connexion requise', 403: 'acces refuse', 404: 'introuvable', 405: 'methode non permise' };

// Un pseudo (`handle`) : la lettre gardée, puis ce qui s'y ramène ; la table du langage (FormeDuPseudo.java), que la base seule applique.
const SOSIES = ['a|À-Åà-åĀ-ą', 'b|', 'c|ÇçĆ-č', 'd|ÐðĎ-đ', 'e|È-Ëè-ëĒ-ě', 'f|', 'g|Ĝ-ģ', 'h|Ĥ-ħ', 'j|Ĵĵ', 'k|Ķ-ĸ', 'l|1iIÌ-Ïì-ïĨ-ıĹ-ľŁł', 'rn|mM', 'n|ÑñŃ-ňŊŋ',
  'o|0Ò-ÖØò-öøŌ-ő', 'p|Þþ', 'q|', 'r|Ŕ-ř', 's|Ś-šȘș', 't|Ţ-ŧȚț', 'u|Ù-Üù-üŨ-ų', 'v|', 'vv|wWŴŵ', 'x|', 'y|ÝýÿŶ-Ÿ', 'z|Ź-ž', 'oe|œŒ', 'ae|æÆ', 'ss|ßẞ']
  .map((ligne) => ligne.split('|')).map(([garde, autres]) => [garde, new RegExp(`^[${garde.length === 1 ? garde + garde.toUpperCase() : ''}${autres}]$`)]);
/** La forme comparée d'un pseudo, sans casse, accent ni séparateur ; null s'il est hors de l'alphabet. */
export function formeDuPseudo(pseudo) {
  if (/^[-_. '’]|[-_. '’]$|[-_. '’]{2}/.test(pseudo)) return null;
  const lettres = [...pseudo.replace(/[-_. '’]/g, '')].map((x) => (/[2-9]/.test(x) ? x : SOSIES.find(([, classe]) => classe.test(x))?.[0]));
  return lettres.includes(undefined) ? null : lettres.join('');
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
/** Une valeur est-elle du type que le contrat écrit ? */
function estDuType(type, v) {
  const [, sorte, min, max] = /^(Int|Text)<(\d+)\.\.(\d+)>(?: handle)?$/.exec(type) ?? [];
  if (sorte === 'Int') return Number.isInteger(v) && v >= Number(min) && v <= Number(max);
  if (sorte === 'Text') return typeof v === 'string' && longueur(v) >= Number(min) && longueur(v) <= Number(max);
  if (type === 'Bool') return typeof v === 'boolean';
  if (type === 'Email') return typeof v === 'string' && v.length >= 3 && v.length <= 254 && /^[!-?A-~]+@[!-?A-~]+$/.test(v);
  return typeof v === 'string' && UUID.test(v);
}

/** Le corps d'une route, si l'hôte l'admet : du JSON sous son plafond, ses clés exactes, chacune une fois, chaque valeur de son type ; sinon null. */
function corpsAdmis({ corps: types, plafond }, texte) {
  let lu;
  try {
    lu = JSON.parse(texte);
  } catch {
    return null;
  }
  if (lu === null || typeof lu !== 'object' || Array.isArray(lu) || Buffer.byteLength(texte) > plafond) return null;
  if (typeof lu.password === 'string') lu.password = lu.password.normalize('NFC');
  if (typeof lu.email === 'string') lu.email = lu.email.toLowerCase();
  // JSON.parse garde la dernière de deux clés pareilles, sans le dire : elles se comptent dans le texte.
  const ecrites = [...texte.matchAll(/"(?:[^"\\]|\\.)*"\s*(:?)/g)].filter(([, deuxPoints]) => deuxPoints !== '').length;
  const cles = Object.keys(types);
  return ecrites === cles.length && cles.every((cle) => Object.hasOwn(lu, cle) && estDuType(types[cle], lu[cle])) ? lu : null;
}

/** Une ligne, ses clés dans l'ordre du contrat. */
const enLigne = (table, valeurs) => Object.fromEntries(Object.keys(LIGNES_DU_LANGAGE[table]).map((cle) => [cle, valeurs[cle]]));

export const json = (statut, valeur) => new Response(JSON.stringify(valeur), { status: statut, headers: { 'Content-Type': 'application/json; charset=utf-8' } });

/** Le faux serveur. `detourner(route, f)` : f(jouer) répond à la place, une fois. */
export function fauxServeur({ inscriptions = true } = {}) {
  const comptes = new Map();
  const sessions = new Map();
  const tables = { Oeuvre: CATALOGUE.map(ligneDe), Critique: [], Profil: [] };
  const detours = new Map();
  const vus = [];
  let cookie = null;

  const refus = (statut) => json(statut, { erreur: MESSAGES[statut] });
  const page = (lignes, apres) => {
    const suite = [...lignes].sort((a, b) => (a.id < b.id ? -1 : 1)).filter((l) => apres === null || l.id > apres);
    return json(200, { lignes: suite.slice(0, 20), suite: suite.length > 20 ? suite[19].id : null });
  };

  function jouer(methode, chemin, recherche, envoye, entetes, temoin) {
    const apres = recherche.get('apres');
    const session = sessions.get(temoin);
    const id = chemin.split('/')[2];
    const connecte = (ecrit) => (session === undefined ? 401 : ecrit && entetes.get('Badge-Jeton') !== session.jeton ? 403 : null);
    const route = `${methode} ${chemin}`;
    const deLaCritique = /^(?:PATCH|DELETE) \/critiques\/[^/]+$/.test(route);
    const connue = ROUTES_DU_LANGAGE[deLaCritique ? `${methode} /critiques/:id` : route];
    const corps = connue?.corps === undefined ? undefined : corpsAdmis(connue, envoye ?? '');
    // Ce que l'hôte refuse d'une demande, quelle que soit la route : un corps là où il n'y en a pas ou hors du contrat, un « ? » sur une écriture, une clé mal écrite.
    const malFormee = corps === null || (corps === undefined && envoye !== undefined) || (methode !== 'GET' && recherche.size > 0)
      || (apres !== null && !UUID.test(apres)) || (/^\/(?:oeuvres|comptes|critiques)\/./.test(chemin) && !UUID.test(id));
    if (route === 'POST /badge/signup') {
      if (!inscriptions) return refus(404);
      if (malFormee) return refus(400);
      if (!comptes.has(corps.email)) comptes.set(corps.email, { id: randomUUID(), secret: corps.password });
      return json(200, true);
    }
    if (route === 'POST /badge/login') {
      if (malFormee) return refus(400);
      const compte = comptes.get(corps.email);
      if (compte === undefined || compte.secret !== corps.password) return refus(401);
      cookie = randomBytes(32).toString('base64url');
      sessions.set(cookie, { compte: compte.id, jeton: randomBytes(32).toString('base64url') });
      return json(200, sessions.get(cookie).jeton);
    }
    if (route === 'GET /badge') return session === undefined ? refus(401) : malFormee ? refus(400) : json(200, session.jeton);
    if (route === 'POST /badge/logout') {
      const faute = connecte(true);
      if (faute !== null) return refus(faute);
      if (malFormee) return refus(400);
      sessions.delete(temoin);
      cookie = null;
      return json(200, true);
    }
    if (route === 'POST /critiques' || route === 'POST /profils') {
      const faute = connecte(true);
      if (faute !== null) return refus(faute);
      if (malFormee) return refus(400);
      const nouveau = randomUUID();
      if (chemin === '/profils') {
        const forme = formeDuPseudo(corps.pseudo);
        if (forme === null || tables.Profil.some((p) => p.compte === session.compte || formeDuPseudo(p.pseudo) === forme)) return refus(403);
        tables.Profil.push({ id: nouveau, compte: session.compte, pseudo: corps.pseudo });
      } else {
        if (!tables.Oeuvre.some((o) => o.id === corps.oeuvre) || tables.Critique.some((c) => c.oeuvre === corps.oeuvre && c.auteur === session.compte)) return refus(403);
        tables.Critique.push(enLigne('Critique', { ...corps, id: nouveau, auteur: session.compte, posee: 1_798_000_000 + tables.Critique.length, modifiee: 0 }));
      }
      return json(200, nouveau);
    }
    if (deLaCritique) {
      const faute = connecte(true);
      if (faute !== null) return refus(faute);
      if (malFormee) return refus(400);
      const rang = tables.Critique.findIndex((c) => c.id === id && c.auteur === session.compte);
      if (rang === -1) return refus(404);
      if (methode === 'PATCH') {
        // Une ligne neuve : celle qu'un essai a gardée ne change pas sous lui.
        const ancienne = tables.Critique[rang];
        tables.Critique[rang] = { ...ancienne, ...corps, modifiee: Math.max(ancienne.posee, ancienne.modifiee) + 60 };
        return json(200, id);
      }
      tables.Critique.splice(rang, 1);
      return json(200, id);
    }
    if (methode !== 'GET') return refus(['POST', 'PATCH', 'DELETE'].includes(methode) ? 404 : 405);
    if (chemin.startsWith('/moi/') && session === undefined) return refus(401);
    if (malFormee && !chemin.startsWith('/api/')) return refus(400);
    const table = { '/oeuvres': 'Oeuvre', '/critiques': 'Critique', '/profils': 'Profil' }[chemin];
    if (table !== undefined) return page(tables[table], apres);
    if (/^\/oeuvres\/[^/]+\/critiques$/.test(chemin)) return page(tables.Critique.filter((c) => c.oeuvre === id), apres);
    if (/^\/comptes\/[^/]+\/profil$/.test(chemin)) return page(tables.Profil.filter((p) => p.compte === id), apres);
    if (chemin === '/moi/critiques') return page(tables.Critique.filter((c) => c.auteur === session.compte), apres);
    if (chemin === '/moi/profil') return page(tables.Profil.filter((p) => p.compte === session.compte), apres);
    return refus(404);
  }

  globalThis.fetch = async (adresse, options = {}) => {
    const url = new URL(adresse, `${ORIGINE}/`);
    const methode = options.method ?? 'GET';
    const entetes = new Headers(options.headers);
    // Le navigateur : le cookie part vers la même origine, sauf avec « omit ».
    const temoin = options.credentials === 'omit' ? null : cookie;
    const route = `${methode} ${url.pathname.replace(/[0-9a-f-]{36}/, ':id')}`;
    vus.push({ route, adresse, temoin, options, entetes });
    if (url.origin !== ORIGINE) throw new TypeError('autre origine');
    if (options.body !== undefined && !/^application\/json(?:; charset=utf-8)?$/.test(entetes.get('Content-Type'))) return refus(400);
    if ([...url.searchParams.keys()].some((cle) => cle !== 'apres') && !url.pathname.startsWith('/api/')) return refus(400);
    const vrai = () => jouer(methode, url.pathname, url.searchParams, options.body, entetes, temoin);
    const file = detours.get(route) ?? [];
    return file.length > 0 ? file.shift()(vrai) : vrai();
  };

  return { vus, tables, sessions, comptes,
    routes: () => vus.map((v) => v.route),
    detourner: (route, ...f) => detours.set(route, f),
    /** Une critique posée sans passer par la page, comme le ferait un curl. */
    poser: (plus = {}) => {
      const ligne = enLigne('Critique', { id: randomUUID(), oeuvre: uuidDeQ(ROMA), auteur: randomUUID(), saison: 0, note: 6, scenario: 0, interpretation: 0, image_son: 0,
        rythme: 0, pour: '', contre: '', texte: TEXTE, divulgache: false, posee: 1_798_000_000, modifiee: 0, ...plus });
      tables.Critique.push(ligne);
      return ligne;
    } };
}
