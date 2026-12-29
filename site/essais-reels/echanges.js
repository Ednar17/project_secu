// Les mêmes demandes, au vrai serveur du langage et au faux serveur des essais (tests/faux-langage.js), chacune comparée à ce que dit
// CONTRAT.md ; puis le parcours de la page (site/source.js) sur le vrai. Lancé par lancer.ps1 : node essais-reels/echanges.js <port>
import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import http from 'node:http';

import { ligneDe } from '../outils/oeuvres-en-sql.js';
import { CATALOGUE } from '../site/catalogue.js';
import { uuidDeQ } from '../site/references.js';
import { LIGNES_DU_LANGAGE } from '../site/reseau.js';
import { creerSource } from '../site/source.js';
import { TEXTE, fauxServeur } from '../tests/faux-langage.js';

const PORT = Number(process.argv[2]);
const ORIGINE = `http://127.0.0.1:${PORT}`;
const CONTRAT = readFileSync(new URL('../CONTRAT.md', import.meta.url), 'utf8');
const MESSAGES = Object.fromEntries([...CONTRAT.matchAll(/^\| ([\d, ]+) \| `([^`]+)` \|/gm)].flatMap(([, codes, m]) => codes.split(', ').map((c) => [c, m])));
const [ROMA, PARASITE, DARK] = ['roma', 'parasite', 'dark'].map((id) => CATALOGUE.find((o) => o.id === id).wikidata);
// Le passage a ses adresses à lui : aucun compte d'un passage n'en gêne un autre.
const compte = (nom) => ({ email: `${nom}-${randomUUID().slice(0, 8)}@exemple.test`, password: `phrase d’essai ${randomUUID()}` });

let reussis = 0;
const ecarts = [];
function dire(ok, quoi, detail = '') {
  if (ok) {
    reussis += 1;
  } else {
    ecarts.push(quoi);
  }
  console.log(`${ok ? 'REUSSI' : 'ECART '} ${quoi}${detail === '' ? '' : ` : ${detail}`}`);
}

// ---------------------------------------------------------------------------------------------------------------
// Les deux serveurs, derrière la même fonction : { methode, cible, corps, entetes, sansOrigine } rend { statut, type, texte, cookies }.

/**
 * Un navigateur réduit à ce qui compte ici : il garde les cookies, les joint, et dit d'où vient la demande. Sans corps, un navigateur
 * annonce `Content-Length: 0` sur un POST et un PUT, et rien sur un DELETE (norme Fetch ; relevé dans Edge le 29/12/2026).
 */
function reel() {
  const cookies = new Map();
  const envoyer = ({ methode, cible, corps, entetes = {}, sansOrigine = false, sansLongueur = false }) => new Promise((resoudre, rejeter) => {
    const octets = corps === undefined ? null : Buffer.from(corps, 'utf8');
    const demande = http.request({ host: '127.0.0.1', port: PORT, method: methode, path: cible, setHost: !Object.hasOwn(entetes, 'Host'), headers: {
      ...(cookies.size === 0 ? {} : { Cookie: [...cookies].map(([n, v]) => `${n}=${v}`).join('; ') }),
      ...(sansOrigine ? {} : { 'Sec-Fetch-Site': 'same-origin', ...(methode === 'GET' ? {} : { Origin: ORIGINE }) }),
      ...(octets === null ? (['POST', 'PUT'].includes(methode) ? { 'Content-Length': '0' } : {}) : { 'Content-Type': 'application/json', 'Content-Length': octets.length }),
      ...entetes } }, (reponse) => {
      const morceaux = [];
      reponse.on('data', (m) => morceaux.push(m)).on('end', () => {
        const poses = reponse.headers['set-cookie'] ?? [];
        for (const pose of poses) {
          const [, nom, valeur] = /^([^=]+)=([^;]*)/.exec(pose);
          if (valeur === '' || /max-age=0/i.test(pose)) {
            cookies.delete(nom);
          } else {
            cookies.set(nom, valeur);
          }
        }
        resoudre({ statut: reponse.statusCode, type: reponse.headers['content-type'], entetes: reponse.headers, texte: Buffer.concat(morceaux).toString('utf8'), cookies: poses });
      });
    });
    if (sansLongueur) {
      ['Content-Length', 'Transfer-Encoding'].forEach((nom) => demande.removeHeader(nom));
    }
    demande.on('error', rejeter).setTimeout(20_000, () => demande.destroy(new Error('délai')));
    demande.end(octets ?? undefined);
  });
  return { envoyer, cookies };
}

function faux() {
  const serveur = fauxServeur();
  const sonFetch = globalThis.fetch;
  for (let n = 1; n <= 25; n += 1) {
    serveur.poser({ oeuvre: uuidDeQ(PARASITE), note: 7 });
  }
  return { envoyer: async ({ methode, cible, corps, entetes = {} }) => {
    const r = await sonFetch(cible, { method: methode, body: corps, headers: { ...(corps === undefined ? {} : { 'Content-Type': 'application/json' }), ...entetes } });
    return { statut: r.status, type: r.headers.get('content-type'), texte: await r.text(), cookies: [] };
  } };
}

// ---------------------------------------------------------------------------------------------------------------
// Les demandes. Chacune : [ce qu'elle essaie, la demande (elle peut lire `t`, ce que les précédentes ont rendu), ce que dit le contrat].
// Le contrat : un code d'erreur, ou la forme de la réponse 200 : 'vrai', 'jeton', 'reference', ou [ligne, combien, suite ?].
// `seul` : ce que le faux serveur ne joue pas (le navigateur ne laisserait pas partir une telle demande de la page).

const critique = (plus = {}) => ({ oeuvre: uuidDeQ(ROMA), saison: 0, note: 7, scenario: 8, interpretation: 0, image_son: 5, rythme: 0,
  pour: 'Une image superbe', contre: '', texte: TEXTE, divulgache: false, ...plus });
const A_CHEVRONS = `<b>Gras</b> "guillemets", \\ barre, été, 🎬\nsuite ${TEXTE}`;
const poster = (cible, corps, t, plus = {}) => ({ methode: 'POST', cible, corps: typeof corps === 'string' ? corps : JSON.stringify(corps),
  entetes: t?.jeton === undefined ? {} : { 'Badge-Jeton': t.jeton }, ...plus });
const lire = (cible, plus = {}) => ({ methode: 'GET', cible, ...plus });
const supprimer = (id, t, plus = {}) => ({ methode: 'DELETE', cible: `/critiques/${id}`, entetes: t?.jeton === undefined ? {} : { 'Badge-Jeton': t.jeton }, ...plus });
const modifier = (id, corps, t, plus = {}) => poster(`/critiques/${id}`, corps, t, { methode: 'PATCH', ...plus });
const sans = (objet, cle) => Object.fromEntries(Object.entries(objet).filter(([c]) => c !== cle));

const demandes = ({ A, B }) => [
  // Sans session.
  ['GET /badge sans session', () => lire('/badge'), 401],
  ['GET /oeuvres, page 1', () => lire('/oeuvres'), ['Oeuvre', 20, true], (t, lu) => { t.suite = lu.suite; }],
  ['GET /oeuvres, page 2', (t) => lire(`/oeuvres?apres=${t.suite}`), ['Oeuvre', 20, true], (t, lu) => { t.suite = lu.suite; }],
  ['GET /oeuvres, page 3', (t) => lire(`/oeuvres?apres=${t.suite}`), ['Oeuvre', 3, false]],
  ['GET /oeuvres?apres= mal formé', () => lire('/oeuvres?apres=x'), 400],
  ['GET /oeuvres?autre=1', () => lire('/oeuvres?autre=1'), 400],
  ['GET /profils vide', () => lire('/profils'), ['Profil', 0, false]],
  ['GET /critiques', () => lire('/critiques'), ['Critique', 20, true]],
  ['GET /oeuvres/:oeuvre/critiques sans critique', () => lire(`/oeuvres/${uuidDeQ(ROMA)}/critiques`), ['Critique', 0, false]],
  ['GET /oeuvres/:oeuvre/critiques, œuvre absente', () => lire(`/oeuvres/${uuidDeQ('Q1')}/critiques`), ['Critique', 0, false]],
  ['GET /oeuvres/:oeuvre/critiques, page 1 de 25', () => lire(`/oeuvres/${uuidDeQ(PARASITE)}/critiques`), ['Critique', 20, true], (t, lu) => { t.suite = lu.suite; }],
  ['GET /oeuvres/:oeuvre/critiques, page 2 de 25', (t) => lire(`/oeuvres/${uuidDeQ(PARASITE)}/critiques?apres=${t.suite}`), ['Critique', 5, false]],
  ['GET /oeuvres/Q…/critiques (clé mal écrite)', () => lire(`/oeuvres/${ROMA}/critiques`), 400],
  ['GET /oeuvres/:oeuvre/critiques?auteur=…', () => lire(`/oeuvres/${uuidDeQ(ROMA)}/critiques?auteur=${randomUUID()}`), 400],
  ['GET /comptes/:compte/profil, compte absent', () => lire(`/comptes/${randomUUID()}/profil`), ['Profil', 0, false]],
  ['GET /comptes/x/profil', () => lire('/comptes/x/profil'), 400],
  ['GET /moi/critiques sans session', () => lire('/moi/critiques'), 401],
  ['GET /moi/profil sans session', () => lire('/moi/profil'), 401],
  ['POST /critiques sans session', () => poster('/critiques', critique()), 401],
  ['PATCH /critiques/:id sans session', () => modifier(randomUUID(), contenu()), 401],
  ['DELETE /critiques/:id sans session', () => supprimer(randomUUID()), 401],
  ['POST /badge/logout sans session', () => ({ methode: 'POST', cible: '/badge/logout' }), 401],
  ['GET /nulle-part', () => lire('/nulle-part'), 404],
  ['PUT /critiques', () => ({ methode: 'PUT', cible: '/critiques', corps: '{}' }), 405],
  ['POST /oeuvres', () => poster('/oeuvres', {}), 404],
  ['DELETE /critiques', () => ({ methode: 'DELETE', cible: '/critiques' }), 404],
  // S'inscrire.
  ['POST /badge/signup, une clé de trop', () => poster('/badge/signup', { ...A, nom: 'x' }), 400],
  ['POST /badge/signup, une clé de moins', () => poster('/badge/signup', { email: A.email }), 400],
  ['POST /badge/signup, mot de passe de 14 caractères', () => poster('/badge/signup', { ...A, password: 'x'.repeat(14) }), 400],
  ['POST /badge/signup, adresse sans arobase', () => poster('/badge/signup', { ...A, email: 'sans-arobase' }), 400],
  ['POST /badge/signup', () => poster('/badge/signup', A), 'vrai'],
  ['POST /badge/signup, la même adresse', () => poster('/badge/signup', { ...A, password: `${A.password} autre` }), 'vrai'],
  ['GET /badge après l’inscription', () => lire('/badge'), 401],
  // Se connecter.
  ['POST /badge/login, mauvais mot de passe', () => poster('/badge/login', { ...A, password: `${A.password} autre` }), 401],
  ['POST /badge/login, adresse inconnue', () => poster('/badge/login', { ...A, email: 'personne@exemple.test' }), 401],
  ['POST /badge/login, corps mal formé', () => poster('/badge/login', '{"email":'), 400],
  ['POST /badge/login', () => poster('/badge/login', A), 'jeton', (t, lu) => { t.jeton = lu; }],
  ['GET /badge rend le même jeton', () => lire('/badge'), 'jeton', (t, lu) => { t.meme = lu === t.jeton; }],
  ['GET /moi/profil d’un compte neuf', () => lire('/moi/profil'), ['Profil', 0, false]],
  ['GET /moi/critiques d’un compte neuf', () => lire('/moi/critiques'), ['Critique', 0, false]],
  // Écrire.
  ['POST /critiques sans Badge-Jeton', () => poster('/critiques', critique()), 403],
  ['POST /critiques, jeton faux', () => poster('/critiques', critique(), { jeton: 'a'.repeat(43) }), 403],
  ['POST /critiques, JSON cassé', (t) => poster('/critiques', '{"oeuvre":', t), 400],
  ['POST /critiques, clé en trop (auteur)', (t) => poster('/critiques', { ...critique(), auteur: randomUUID() }, t), 400],
  ['POST /critiques, clé absente (rythme)', (t) => poster('/critiques', sans(critique(), 'rythme'), t), 400],
  ['POST /critiques, note 11', (t) => poster('/critiques', critique({ note: 11 }), t), 400],
  ['POST /critiques, note en texte', (t) => poster('/critiques', critique({ note: '7' }), t), 400],
  ['POST /critiques, texte de 199 caractères', (t) => poster('/critiques', critique({ texte: 'x'.repeat(199) }), t), 400],
  ['POST /critiques, œuvre absente', (t) => poster('/critiques', critique({ oeuvre: uuidDeQ('Q1') }), t), 403],
  ['POST /critiques?x=1', (t) => poster('/critiques?x=1', critique(), t), 400],
  ['POST /critiques', (t) => poster('/critiques', critique({ texte: A_CHEVRONS }), t), 'reference', (t, lu) => { t.critique = lu; }],
  ['POST /critiques, une seconde sur la même œuvre', (t) => poster('/critiques', critique({ note: 2 }), t), 403],
  // Relire.
  ['GET /oeuvres/:oeuvre/critiques, la sienne', () => lire(`/oeuvres/${uuidDeQ(ROMA)}/critiques`), ['Critique', 1, false], (t, lu) => { t.ligne = lu.lignes[0]; }],
  ['GET /moi/critiques, la sienne', () => lire('/moi/critiques'), ['Critique', 1, false]],
  // Modifier.
  ['PATCH /critiques/:id sans Badge-Jeton', (t) => modifier(t.critique, contenu()), 403],
  ['PATCH /critiques/:id, clé en trop (oeuvre)', (t) => modifier(t.critique, critique(), t), 400],
  ['PATCH /critiques/:id, clé absente (rythme)', (t) => modifier(t.critique, sans(contenu(), 'rythme'), t), 400],
  ['PATCH /critiques/:id, note 11', (t) => modifier(t.critique, contenu({ note: 11 }), t), 400],
  ['PATCH /critiques/:id mal écrit', (t) => modifier('x', contenu(), t), 400],
  ['PATCH /critiques/:id?x=1', (t) => modifier(`${t.critique}?x=1`, contenu(), t), 400],
  ['PATCH /critiques/:id, absente', (t) => modifier(randomUUID(), contenu(), t), 404],
  ['PATCH /critiques/:id', (t) => modifier(t.critique, contenu({ note: 9 }), t), 'reference', (t, lu) => { t.modifiee = lu; }],
  ['GET /moi/critiques, modifiée', () => lire('/moi/critiques'), ['Critique', 1, false], (t, lu) => { t.apres = lu.lignes[0]; }],
  // Le pseudo.
  ['POST /profils, deux caractères', (t) => poster('/profils', { pseudo: 'ab' }, t), 400],
  ['POST /profils, hors de l’alphabet', (t) => poster('/profils', { pseudo: 'Луна' }, t), 403],
  ['POST /profils sans Badge-Jeton', () => poster('/profils', { pseudo: 'Lune' }), 403],
  ['POST /profils', (t) => poster('/profils', { pseudo: 'Lune' }, t), 'reference'],
  ['POST /profils, un second', (t) => poster('/profils', { pseudo: 'Autre' }, t), 403],
  ['GET /moi/profil', () => lire('/moi/profil'), ['Profil', 1, false], (t, lu) => { t.profil = lu.lignes[0]; }],
  ['GET /comptes/:compte/profil', (t) => lire(`/comptes/${t.profil?.compte}/profil`), ['Profil', 1, false]],
  // Un autre compte, dans le même navigateur.
  ['POST /badge/logout sans Badge-Jeton', () => ({ methode: 'POST', cible: '/badge/logout' }), 403],
  ['POST /badge/logout', (t) => ({ methode: 'POST', cible: '/badge/logout', entetes: { 'Badge-Jeton': t.jeton } }), 'vrai'],
  ['GET /badge après la déconnexion', () => lire('/badge'), 401],
  ['POST /badge/signup, un second compte', () => poster('/badge/signup', B), 'vrai'],
  ['POST /badge/login, l’adresse en majuscules', () => poster('/badge/login', { ...B, email: B.email.toUpperCase() }), 'jeton', (t, lu) => { t.jeton = lu; }],
  ['PATCH /critiques/:id d’un autre', (t) => modifier(t.critique, contenu(), t), 404],
  ['DELETE /critiques/:id d’un autre', (t) => supprimer(t.critique, t), 404],
  ['POST /profils, un pseudo pris', (t) => poster('/profils', { pseudo: 'Lune' }, t), 403],
  ['POST /profils, le même en minuscules', (t) => poster('/profils', { pseudo: 'lune' }, t), 403],
  ['POST /profils, un sosie du même', (t) => poster('/profils', { pseudo: '1.uné' }, t), 403],
  ['POST /profils, un autre pseudo', (t) => poster('/profils', { pseudo: 'Soleil' }, t), 'reference'],
  ['POST /critiques, la même œuvre, un autre compte', (t) => poster('/critiques', critique({ note: 3 }), t), 'reference', (t, lu) => { t.sienne = lu; }],
  ['GET /oeuvres/:oeuvre/critiques, les deux', () => lire(`/oeuvres/${uuidDeQ(ROMA)}/critiques`), ['Critique', 2, false]],
  // Supprimer.
  ['DELETE /critiques/:id mal écrit', (t) => supprimer('x', t), 400],
  ['DELETE /critiques/:id sans Badge-Jeton', (t) => supprimer(t.sienne), 403],
  ['DELETE /critiques/:id?x=1', (t) => supprimer(`${t.sienne}?x=1`, t), 400],
  ['DELETE /critiques/:id avec un corps', (t) => supprimer(t.sienne, t, { corps: '{}' }), 400],
  ['DELETE /critiques/:id', (t) => supprimer(t.sienne, t), 'reference'],
  ['DELETE /critiques/:id, déjà fait', (t) => supprimer(t.sienne, t), 404],
  ['POST /badge/logout avec un corps', (t) => ({ methode: 'POST', cible: '/badge/logout', corps: '{}', entetes: { 'Badge-Jeton': t.jeton } }), 400],
  ['POST /badge/logout, le second compte', (t) => ({ methode: 'POST', cible: '/badge/logout', entetes: { 'Badge-Jeton': t.jeton } }), 'vrai'],
];

/** Le corps d'une modification : celui d'une création, sans l'œuvre. */
function contenu(plus = {}) {
  return sans(critique(plus), 'oeuvre');
}

/** Ce que le navigateur empêche ou ajoute de lui-même : joué au vrai serveur seulement. */
const duNavigateur = ({ A }) => [
  ['Host: localhost', lire('/oeuvres', { entetes: { Host: `localhost:${PORT}` } }), 421],
  ['Origin d’un autre site, sur une lecture publique', lire('/oeuvres', { sansOrigine: true, entetes: { Origin: 'http://ailleurs.test' } }), 403],
  ['Sec-Fetch-Site: cross-site, sur une lecture publique', lire('/oeuvres', { entetes: { 'Sec-Fetch-Site': 'cross-site' } }), 403],
  ['Origin: null (la page en no-referrer), sur une connexion', poster('/badge/login', A, null, { entetes: { Origin: 'null' } }), 403],
  ['une connexion sans preuve d’origine', poster('/badge/login', A, null, { sansOrigine: true }), 403],
  ['une lecture publique sans aucun en-tête d’origine', lire('/profils', { sansOrigine: true }), 200],
  ['Content-Type: text/plain', poster('/badge/login', A, null, { entetes: { 'Content-Type': 'text/plain' } }), 400],
  ['Content-Type: application/json; charset=utf-8', poster('/badge/login', '{}', null, { entetes: { 'Content-Type': 'application/json; charset=utf-8' } }), 400],
  ['un corps au-delà du plafond', poster('/badge/login', JSON.stringify(A).padEnd(3776, ' ')), 400],
  ['une adresse de 9 000 octets', lire(`/oeuvres?apres=${'x'.repeat(9000)}`), 414],
  ['un en-tête de 9 000 octets', lire('/oeuvres', { entetes: { 'X-Long': 'x'.repeat(9000) } }), 431],
  // Le catalogue, que l'hôte demande au serveur Node : ses lectures seulement, et sous les mêmes contrôles que le reste.
  ['GET /api/etat, demandé au catalogue', lire('/api/etat'), 200],
  ['GET /api/etat depuis un autre site', lire('/api/etat', { entetes: { 'Sec-Fetch-Site': 'cross-site' } }), 403],
  ['GET /api/etat avec Host: localhost', lire('/api/etat', { entetes: { Host: `localhost:${PORT}` } }), 421],
  ['GET /api/ailleurs', lire('/api/ailleurs'), 404],
  ['POST /api/etat', poster('/api/etat', {}), 404],
];

// ---------------------------------------------------------------------------------------------------------------
// La comparaison

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
/** Ce qui s'écarte du contrat, en clair ; '' si rien. */
function ecartAuContrat(attendu, { statut, type, texte }) {
  const lu = (() => { try { return JSON.parse(texte); } catch { return undefined; } })();
  const debut = texte.replace(/[A-Za-z0-9_-]{43}/g, '<jeton>').slice(0, 80);
  if (typeof attendu === 'number' && attendu !== 200) {
    const message = JSON.stringify({ erreur: MESSAGES[attendu] });
    return statut !== attendu ? `${statut} ${debut}` : texte !== message ? `le message : ${debut}` : '';
  }
  if (statut !== 200) {
    return `${statut} ${debut}`;
  }
  if (!/^application\/json\b/.test(type ?? '')) {
    return `type ${type}`;
  }
  if (attendu === 200) {
    return '';
  }
  if (!Array.isArray(attendu)) {
    return { vrai: lu === true, jeton: /^[A-Za-z0-9_-]{43}$/.test(lu), reference: UUID.test(lu) }[attendu] ? '' : debut;
  }
  const [table, combien, suite] = attendu;
  if (JSON.stringify(Object.keys(lu ?? {})) !== '["lignes","suite"]') {
    return `les clés de la page : ${Object.keys(lu ?? {})}`;
  }
  const cles = JSON.stringify(Object.keys(LIGNES_DU_LANGAGE[table]));
  const autre = lu.lignes.find((l) => JSON.stringify(Object.keys(l)) !== cles);
  const ordre = lu.lignes.map((l) => l.id);
  return autre !== undefined ? `les clés d’une ligne : ${Object.keys(autre)}`
    : lu.lignes.length !== combien ? `${lu.lignes.length} lignes`
      : (lu.suite !== null) !== suite || (suite && lu.suite !== ordre.at(-1)) ? `suite ${lu.suite}`
        : ordre.join() !== [...ordre].sort().join() ? 'l’ordre des lignes' : '';
}

async function jouer(serveur, liste) {
  const t = {};
  const rendus = [];
  for (const [nom, demande, attendu, garder] of liste) {
    const reponse = await serveur.envoyer(demande(t));
    const ecart = ecartAuContrat(attendu, reponse);
    if (ecart === '') {
      garder?.(t, JSON.parse(reponse.texte));
    }
    rendus.push({ nom, attendu, ecart, reponse });
  }
  return { t, rendus };
}

const comptes = { A: compte('ada'), B: compte('bob') };
const vrai = reel();
const duReel = await jouer(vrai, demandes(comptes));
const duFaux = await jouer(faux(), demandes(comptes));
const enClair = (attendu) => (Array.isArray(attendu) ? `200, ${attendu[1]} ${attendu[0]}` : typeof attendu === 'number' ? attendu : `200, ${attendu}`);
duReel.rendus.forEach(({ nom, attendu, ecart }, i) => {
  dire(ecart === '', nom, ecart === '' ? `${enClair(attendu)}` : `contrat ${enClair(attendu)} ; serveur ${ecart}`);
  if (duFaux.rendus[i].ecart !== '') {
    dire(false, `${nom} [faux serveur]`, `contrat ${enClair(attendu)} ; faux serveur ${duFaux.rendus[i].ecart}`);
  }
});
for (const [nom, demande, attendu] of duNavigateur(comptes)) {
  const r = await reel().envoyer(demande).catch((e) => ({ statut: 0, texte: String(e.message) }));
  const ecart = ecartAuContrat(attendu, r);
  dire(ecart === '', nom, ecart === '' ? String(attendu) : `contrat ${attendu} ; serveur ${ecart}`);
}

// Ce que la forme ne dit pas : les valeurs.
const { t } = duReel;
dire(t.meme === true, 'GET /badge rend le jeton de la connexion');
dire(t.ligne?.texte === A_CHEVRONS && t.ligne.pour === 'Une image superbe' && t.ligne.contre === '' && t.ligne.divulgache === false,
  'un texte avec du HTML, des guillemets, un emoji et un saut de ligne revient à l’identique');
dire(Math.abs((t.ligne?.posee ?? 0) - Date.now() / 1000) < 120, 'posee est l’heure de la base, en secondes');
dire(t.ligne?.modifiee === 0 && t.modifiee === t.critique && t.apres?.note === 9 && t.apres.posee === t.ligne.posee && t.apres.modifiee >= t.ligne.posee,
  'une modification garde l’identifiant et la date de création, et la base la date');
dire(t.ligne !== undefined && t.ligne.auteur === t.profil?.compte, 'l’auteur d’une critique est le compte de son profil');
const cookiesDe = (nom) => duReel.rendus.find((r) => r.nom === nom).reponse.cookies;
const poses = cookiesDe('POST /badge/login');
dire(poses.length === 2 && poses.every((c) => /HttpOnly/.test(c) && /SameSite=Strict/.test(c)), 'la connexion pose deux cookies HttpOnly, SameSite=Strict',
  poses.map((c) => c.replace(/=[^;]+/, '=…')).join(' | '));
dire(/=;/.test(cookiesDe('POST /badge/logout')[0] ?? '') || /max-age=0/i.test(cookiesDe('POST /badge/logout')[0] ?? ''), 'la déconnexion efface le cookie de session',
  (cookiesDe('POST /badge/logout')[0] ?? 'aucun').replace(/=[^;]+/, '=…'));
const oeuvres = duReel.rendus.filter((r) => /^GET \/oeuvres, page/.test(r.nom)).flatMap((r) => JSON.parse(r.reponse.texte).lignes);
const attendues = CATALOGUE.map(ligneDe).sort((a, b) => (a.id < b.id ? -1 : 1));
dire(JSON.stringify(oeuvres) === JSON.stringify(attendues), 'les 43 œuvres chargées reviennent à l’identique, accents compris');

// ---------------------------------------------------------------------------------------------------------------
// La page : site/source.js et site/reseau.js, tels quels, sur le vrai serveur.

const page = reel();
globalThis.fetch = async (cible, { method, body, headers }) => {
  const r = await page.envoyer({ methode: method, cible, corps: body, entetes: headers });
  return new Response(r.texte, { status: r.statut, headers: { 'Content-Type': r.type } });
};
const memes = (a, b, quoi) => dire(JSON.stringify(a) === JSON.stringify(b), `page : ${quoi}`, JSON.stringify(a) === JSON.stringify(b) ? '' : JSON.stringify(a));
const source = creerSource({ mode: 'langage' });
const qui = compte('chloe');
const lune = { courriel: qui.email, motDePasse: qui.password.normalize('NFD') };
const saisie = (plus = {}) => ({ note: 7, criteres: { scenario: 8, interpretation: null, imageSon: 5, rythme: null }, texte: TEXTE, divulgache: false, ...plus });
try {
  memes(await source.compteCourant(), { id: null, nom: null, connecte: false }, 'personne n’est connecté');
  memes((await source.enregistrerCritique(ROMA, saisie())).code, 'connexion', 'écrire sans session se refuse');
  memes(await source.inscrire({ ...lune, motDePasse: qui.password }), { ok: true }, 's’inscrire');
  memes((await source.seConnecter({ ...lune, motDePasse: 'un autre mot de passe' })).code, 'identifiants', 'un mauvais mot de passe');
  memes(await source.seConnecter(lune), { ok: true }, 'se connecter');
  memes(await source.compteCourant(), { id: null, nom: null, connecte: true }, 'un compte neuf');
  const r = await source.enregistrerCritique(DARK, saisie({ saison: 2, pour: 'Le temps, tordu' }));
  memes([r.ok, r.creee], [true, true], 'écrire sur Dark, saison 2');
  const mienne = await source.maCritique(DARK);
  memes([mienne?.note, mienne?.saison, mienne?.texte === TEXTE, mienne?.contre], [7, 2, true, null], 'la relire dans « les miennes »');
  memes((await source.critiquesDe(DARK)).critiques.map((c) => c.id), [mienne?.id], 'la relire sur la fiche');
  memes((await source.compteCourant()).id, mienne?.auteur, 'le compte se connaît par sa critique');
  memes(await source.choisirPseudo('Chloé'), { ok: true, pseudo: 'Chloé' }, 'choisir un pseudo');
  memes(await source.compteCourant(), { id: mienne?.auteur, nom: 'Chloé', connecte: true }, 'et se connaît par son profil');
  memes((await source.choisirPseudo('Encore')).code, 'profil-existant', 'un second pseudo se refuse');
  const change = await source.enregistrerCritique(DARK, saisie({ saison: 3, note: 9 }));
  const changee = await source.maCritique(DARK);
  memes([change.ok, change.creee, changee?.note, changee?.id === mienne?.id, changee?.date === mienne?.date, changee?.modifieeLe !== null], [true, false, 9, true, true, true], 'modifier');
  const parasite = await source.critiquesDe(PARASITE);
  memes([parasite.critiques.length, parasite.complete], [25, true], 'une fiche de deux pages se lit en entier');
  memes(await source.supprimerCritique((await source.maCritique(DARK))?.id), { ok: true }, 'supprimer');
  memes(await source.maCritique(DARK), null, 'il n’en reste rien');
  memes(await source.seDeconnecter(), { ok: true }, 'se déconnecter');
  memes(await source.compteCourant(), { id: null, nom: null, connecte: false }, 'et la session est finie');
} catch (erreur) {
  dire(false, 'page : le parcours s’est arrêté', erreur.stack);
}
// La déconnexion s'admet aussi sans aucun `Content-Length` : un client autre qu'un navigateur peut l'envoyer ainsi.
const direct = reel();
const ouverte = await direct.envoyer(poster('/badge/login', comptes.B));
const fermee = await direct.envoyer({ methode: 'POST', cible: '/badge/logout', sansLongueur: true, entetes: { 'Badge-Jeton': JSON.parse(ouverte.texte) } });
dire(fermee.statut === 200, 'la déconnexion sans Content-Length', String(fermee.statut));
// La borne des essais de connexion, en dernier : elle ferme la porte à cette adresse pour une minute.
const essais = [];
for (let i = 0; i < 6; i += 1) {
  essais.push((await source.seConnecter({ courriel: 'borne@exemple.test', motDePasse: 'un mot de passe faux' })).code);
}
memes(essais, [...Array(5).fill('identifiants'), 'trop'], 'cinq essais par minute et par adresse, puis « trop »');

console.log(`\nEchanges : ${reussis} REUSSI, ${ecarts.length} ECART.`);
process.exitCode = ecarts.length === 0 ? 0 : 1;
