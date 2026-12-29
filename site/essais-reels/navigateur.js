// La vraie page, dans un vrai navigateur (Edge, sans fenêtre), servie par le vrai serveur du langage, source « langage » allumée : écrire,
// relire après un rechargement, modifier, supprimer, se déconnecter. Lancé par lancer.ps1 :
//   node essais-reels/navigateur.js <port> <msedge.exe> <dossier des traces>
// Puis le site entier, comme un visiteur : l'accueil, la recherche, une fiche et sa synthèse par IA, l'inscription, une critique, la déconnexion.
// Dans le premier parcours, les comptes passent par site/source.js dans la page ; dans le second, par ses écrans.
// Edge se pilote par deux tuyaux (--remote-debugging-pipe) : aucune dépendance, aucun port ouvert. Son profil est neuf, dans les traces.
import { spawn } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { writeFileSync } from 'node:fs';
import path from 'node:path';

import { CATALOGUE } from '../site/catalogue.js';
import { SYNTHESES_LOCALES } from '../site/syntheses-locales-donnees.js';

const [, , PORT, EDGE, TRACES] = process.argv;
const ORIGINE = `http://127.0.0.1:${PORT}`;
// Un film sans critique : echanges.js, joué avant sur la même base, en laisse sur Roma.
const FILM = CATALOGUE.find((o) => o.id === 'timbuktu').wikidata;
const PARASITE = CATALOGUE.find((o) => o.id === 'parasite').wikidata;
const TEXTE = 'Une critique tapée dans la vraie page, avec des accents, des « guillemets » et <b>du HTML</b> qui reste du texte. '.repeat(3).trim();

let reussis = 0;
let echoues = 0;
function dire(ok, quoi, detail = '') {
  reussis += ok ? 1 : 0;
  echoues += ok ? 0 : 1;
  console.log(`${ok ? 'REUSSI' : 'ECHOUE'} navigateur : ${quoi}${detail === '' ? '' : ` : ${detail}`}`);
}

// __COMPAT_LAYER, que Windows laisse parfois à un terminal, ferait relancer Edge par lui-même, sans ses tuyaux.
const env = Object.fromEntries(Object.entries(process.env).filter(([nom]) => nom !== '__COMPAT_LAYER'));
const edge = spawn(EDGE, ['--headless=new', '--remote-debugging-pipe', `--user-data-dir=${path.join(TRACES, 'edge')}`, '--no-first-run', '--no-default-browser-check',
  '--disable-background-networking', '--disable-component-update', '--disable-sync', '--disable-extensions', '--disable-default-apps', '--window-size=1100,1400',
  // Rien ne sort de la machine : aucun autre nom ne se résout.
  '--host-resolver-rules=MAP * ~NOTFOUND , EXCLUDE 127.0.0.1', 'about:blank'], { env, stdio: ['ignore', 'ignore', 'ignore', 'pipe', 'pipe'] });

const attentes = new Map();
const evenements = [];
let numero = 0;
let reste = '';
let session;
edge.stdio[4].setEncoding('utf8').on('data', (morceau) => {
  const messages = (reste + morceau).split('\0');
  reste = messages.pop();
  for (const m of messages.map((x) => JSON.parse(x))) {
    if (m.id === undefined) {
      evenements.push(m);
      // Un brouillon en cours (une critique supprimée en redevient un) : le navigateur demande avant de recharger, et rien n'avance sans réponse.
      if (m.method === 'Page.javascriptDialogOpening') {
        commander('Page.handleJavaScriptDialog', { accept: true }).catch(() => {});
      }
    } else {
      const { resoudre, rejeter, delai } = attentes.get(m.id);
      attentes.delete(m.id);
      clearTimeout(delai);
      (m.error ? rejeter(new Error(m.error.message)) : resoudre(m.result));
    }
  }
});
edge.on('exit', () => attentes.forEach(({ rejeter }) => rejeter(new Error('Edge s’est arrêté.'))));
const commander = (method, params = {}) => new Promise((resoudre, rejeter) => {
  numero += 1;
  // Une commande sans réponse arrête le parcours, au lieu de garder la base et le verrou.
  const delai = setTimeout(() => rejeter(new Error(`${method} : pas de réponse en 30 secondes`)), 30_000);
  attentes.set(numero, { resoudre, rejeter, delai });
  edge.stdio[3].write(`${JSON.stringify({ id: numero, method, params, ...(session === undefined ? {} : { sessionId: session }) })}\0`);
});
/** Joue une expression dans la page, et rend sa valeur. */
async function dans(expression) {
  const r = await commander('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true, userGesture: true });
  if (r.exceptionDetails) {
    throw new Error(r.exceptionDetails.exception?.description ?? r.exceptionDetails.text);
  }
  return r.result.value;
}
async function attendre(expression, quoi) {
  for (let i = 0; i < 100; i += 1) {
    if (await dans(expression).catch(() => false)) {
      return;
    }
    await new Promise((r) => { setTimeout(r, 100); });
  }
  throw new Error(`rien au bout de dix secondes : ${quoi}. La page dit : ${await dans('document.querySelector("#vue").innerText.slice(0, 400)')}`);
}
// La page pose des espaces insécables devant « : ; ! ? » et dans les guillemets (site/dom.js) : lues ici comme des espaces simples.
const simple = (t) => `${t}?.replaceAll('\\u00a0', ' ')`;
const titre = simple('document.querySelector("#vue h1")?.textContent');
const vue = () => dans(simple('document.querySelector("#vue").innerText'));
async function aller(ancre, attendu) {
  await dans(`location.hash = ${JSON.stringify(ancre)}`);
  await attendre(`(${titre} ?? '').startsWith(${JSON.stringify(attendu)})`, `${ancre} (${attendu})`);
}
async function recharger(attendu) {
  await commander('Page.reload', { ignoreCache: true });
  await new Promise((r) => { setTimeout(r, 300); });
  await attendre(`document.readyState === 'complete' && (${titre} ?? '').startsWith(${JSON.stringify(attendu)})`, `le rechargement (${attendu})`);
}
const boutonDit = (mots) => `[...document.querySelectorAll('#vue button')].find((b) => b.textContent.startsWith(${JSON.stringify(mots)}))`;
const cliquer = (mots) => dans(`${boutonDit(mots)}.click()`);
/** Tape comme une personne : le focus, puis le texte par le clavier du navigateur. */
async function taper(nom, texte, champ = `[name="${nom}"]`) {
  await dans(`(() => { const c = document.querySelector('#vue ${champ}'); c.focus(); c.select(); })()`);
  await commander('Input.insertText', { text: texte });
}
const choisir = (nom, valeur) => dans(`document.querySelector('#vue input[name="${nom}"][value="${valeur}"]').click()`);
async function photo(nom) {
  const { data } = await commander('Page.captureScreenshot', { format: 'png' });
  writeFileSync(path.join(TRACES, `${nom}.png`), Buffer.from(data, 'base64'));
}
/** site/source.js dans la page : un autre exemplaire que celui d'app.js, comme un second onglet ; ils partagent le cookie. */
const source = (appel) => dans(`import('/source.js').then(({ creerSource }) => creerSource({ mode: 'langage' })).then((source) => source.${appel})`);

try {
  const { targetInfos } = await commander('Target.getTargets');
  ({ sessionId: session } = await commander('Target.attachToTarget', { targetId: targetInfos.find((c) => c.type === 'page').targetId, flatten: true }));
  for (const domaine of ['Page', 'Runtime', 'Log', 'Network']) {
    await commander(`${domaine}.enable`);
  }
  await commander('Page.navigate', { url: `${ORIGINE}/#/oeuvre/${FILM}` });
  await attendre(`${titre} === 'Timbuktu'`, 'la fiche de Timbuktu');
  dire(/Personne n’a encore écrit sur Timbuktu/.test(await vue()), 'la fiche se lit sans compte, et n’a pas de critique');
  dire(await dans('document.querySelector(".bandeau").hidden'), 'le bandeau « Démonstration » ne s’affiche pas');
  await aller(`#/oeuvre/${PARASITE}`, 'Parasite');
  dire((await dans('document.querySelectorAll("#vue article").length')) >= 25, 'une fiche de deux pages montre ses 25 critiques');
  await aller(`#/ecrire/${FILM}`, 'Votre critique : Timbuktu');
  dire(/Vous n’êtes pas connecté/.test(await vue()), 'la page où l’on écrit dit qu’on n’est pas connecté');

  const lune = JSON.stringify({ courriel: `lune-${randomUUID().slice(0, 8)}@exemple.test`, motDePasse: `phrase ${randomUUID()}` });
  const inscrit = await source(`inscrire(${lune})`);
  dire(inscrit.ok, 's’inscrire', inscrit.ok ? '' : JSON.stringify(inscrit));
  const connecte = await source(`seConnecter(${lune})`);
  dire(connecte.ok, 'se connecter', connecte.ok ? '' : JSON.stringify(connecte));
  const { cookies } = await commander('Network.getCookies', { urls: [ORIGINE] });
  dire(cookies.length === 2 && cookies.every((c) => c.httpOnly && c.sameSite === 'Strict'), 'le navigateur garde les deux cookies',
    cookies.map((c) => `${c.name} (Secure : ${c.secure})`).join(', ') || 'aucun');
  dire((await dans('document.cookie')) === '', 'la page ne voit aucun cookie');
  const compte = await source('compteCourant()');
  dire(compte.connecte, 'la session tient d’une demande à l’autre', JSON.stringify(compte));

  await recharger('Votre critique : Timbuktu');
  dire(/Elle sera publique/.test(await vue()) && !/démonstration/i.test(await vue()), 'connecté, la page dit que la critique sera publique');
  await taper('pour', 'Une image superbe');
  await taper('texte', TEXTE);
  await choisir('scenario', '8');
  await choisir('note', '7');
  await photo('1-ecrire');
  await cliquer('Publier');
  await attendre(`${titre} === 'Timbuktu'`, 'la fiche après la publication');
  dire(/Votre critique est publiée/.test(await vue()), 'publier', (await dans('document.querySelector("#vue .annonce")?.innerText')) ?? '');
  await recharger('Timbuktu');
  const relue = await vue();
  dire(relue.includes('<b>du HTML</b> qui reste du texte') && /votre critique/i.test(relue) && relue.includes('Une image superbe'), 'la critique est là après un rechargement, et c’est la sienne');
  await photo('2-relire');

  await aller(`#/ecrire/${FILM}`, 'Modifier votre critique');
  dire((await dans('document.querySelector("#vue [name=texte]").value')) === TEXTE, 'la modifier : le texte revient dans le formulaire');
  await choisir('note', '9');
  await cliquer('Remplacer ma critique');
  await attendre(`${titre} === 'Timbuktu'`, 'la fiche après la modification');
  dire(/Votre critique est modifiée/.test(await vue()), 'modifier', (await dans('document.querySelector("#vue .annonce")?.innerText')) ?? '');

  await cliquer('Supprimer');
  await cliquer('Confirmer la suppression');
  await attendre('/Votre critique est supprimée/.test(document.querySelector("#vue").innerText)', 'la suppression');
  await recharger('Timbuktu');
  dire(/Personne n’a encore écrit sur Timbuktu/.test(await vue()), 'supprimer : il n’en reste rien après un rechargement');

  dire((await source('seDeconnecter()')).ok, 'se déconnecter');
  await aller(`#/ecrire/${FILM}`, 'Votre critique : Timbuktu');
  dire(/Vous n’êtes pas connecté/.test(await vue()), 'et la page le sait');

  // Le site entier, à la même adresse, par ses liens, ses champs et ses boutons.
  const PARRAIN = 'Q47703';
  const synthese = simple('document.querySelector("#vue .synthese-ia")?.innerText');
  await commander('Page.navigate', { url: `${ORIGINE}/` });
  await attendre('document.querySelectorAll("#vue a[href^=\'#/titre/\']").length >= 10', 'l’accueil et ses œuvres');
  dire(true, 'l’accueil montre le catalogue', await dans(titre));
  await photo('3-accueil');
  for (const [liste, mot] of [['#/films', 'Films'], ['#/series', 'Séries']]) {
    await dans(`document.querySelector('a[href="${liste}"]').click()`);
    await attendre(`(${titre} ?? '').startsWith('${mot}') && document.querySelectorAll('#vue a[href^="#/titre/"]').length >= 10`, liste);
    dire(true, `la liste ${mot} s’affiche`);
  }
  await dans('document.querySelector("a[href=\'#/films\']").click()');
  await attendre(`(${titre} ?? '').startsWith('Films')`, 'les films');
  await taper('recherche', 'parrain', '#recherche-liste');
  await attendre(`document.querySelector('#vue a[href="#/titre/${PARRAIN}"]') !== null && document.querySelectorAll('#vue a[href^="#/titre/"]').length < 10`, 'la recherche');
  dire(true, 'chercher « parrain » trouve Le Parrain');
  await dans(`document.querySelector('#vue a[href="#/titre/${PARRAIN}"]').click()`);
  await attendre(`${titre} === 'Le Parrain'`, 'la fiche du Parrain');
  const lue = (await dans(synthese)) ?? '';
  dire(lue.includes(SYNTHESES_LOCALES[PARRAIN].texte.replaceAll('\u00a0', ' ')) && /écrit par une IA/.test(lue) && /inventés pour la démonstration/.test(lue),
    'la synthèse par IA est là à l’ouverture, sans un clic, et dit d’où elle vient', lue.slice(0, 90).replace(/\s+/g, ' '));
  const place = await dans('(() => { const r = document.querySelector("#vue .synthese-ia").getBoundingClientRect(); return [Math.round(r.top + scrollY), innerHeight]; })()');
  dire(place[0] < place[1], 'elle commence dans le premier écran', place.join(' / '));
  dire(/Personne n’a encore écrit sur Le Parrain/.test(await vue()), 'les critiques des membres ont leur place sur la fiche');
  await photo('4-fiche');

  await dans('document.querySelector("a[href=\'#/profil\']").click()');
  await attendre('document.querySelector("#vue a[href=\'#/inscription\']") !== null', 'le lien pour s’inscrire');
  await dans('document.querySelector("#vue a[href=\'#/inscription\']").click()');
  await attendre('document.querySelector("#vue [name=courriel]") !== null && document.querySelector("#vue [name=motDePasse]")?.autocomplete === "new-password"', 'l’inscription');
  const [courriel, phrase] = [`soleil-${randomUUID().slice(0, 8)}@exemple.test`, `phrase ${randomUUID()}`];
  const envoyer = async () => {
    await taper('courriel', courriel);
    await taper('motDePasse', phrase);
    await dans('document.querySelector("#vue form").requestSubmit()');
  };
  await envoyer();
  await attendre(`${titre} === 'Demande reçue'`, 'la demande d’inscription');
  dire(true, 's’inscrire par l’écran du site');
  await aller('#/connexion', '');
  await attendre('document.querySelector("#vue [name=motDePasse]")?.autocomplete === "current-password"', 'la connexion');
  await envoyer();
  await attendre('/^(?:Sous quel nom|Qu’avez)/.test(document.querySelector("#vue h1")?.textContent ?? "")', 'le profil après la connexion');
  dire((await dans('document.cookie')) === '', 'se connecter par l’écran du site ; la page ne voit aucun cookie');

  await aller(`#/titre/${PARRAIN}`, 'Le Parrain');
  await dans(`document.querySelector('#vue a[href="#/ecrire/${PARRAIN}"]').click()`);
  await attendre(`(${titre} ?? '').startsWith('Votre critique')`, 'la page où l’on écrit');
  await taper('texte', TEXTE);
  await choisir('note', '8');
  await cliquer('Publier');
  await attendre(`${titre} === 'Le Parrain' && location.hash === '#/titre/${PARRAIN}'`, 'le retour à la fiche');
  dire(/Votre critique est publiée/.test(await vue()), 'écrire une critique ramène à la fiche');
  await recharger('Le Parrain');
  const fiche = await vue();
  dire(fiche.includes('<b>du HTML</b> qui reste du texte') && /votre critique/i.test(fiche), 'la critique se relit sur la fiche après un rechargement');
  dire(((await dans(synthese)) ?? '').includes('écrit par une IA'), 'et la synthèse par IA y est toujours');
  await photo('5-critique-sur-la-fiche');

  await aller('#/deconnexion', '');
  await attendre(`${boutonDit('Me déconnecter')} !== undefined`, 'l’écran de déconnexion');
  await cliquer('Me déconnecter');
  await attendre(`${titre} === 'Vous êtes déconnecté'`, 'la déconnexion');
  dire(!(await source('compteCourant()')).connecte, 'se déconnecter par l’écran du site');
  await aller('#/titre/Q83495', '');
  await attendre('document.querySelector("#vue .synthese-ia") !== null', 'une fiche sans synthèse');
  dire(/Pas encore de synthèse par IA pour ce titre/.test(await dans(synthese)), 'sans synthèse, la fiche le dit', await dans(titre));
  await commander('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true });
  await aller(`#/titre/${PARRAIN}`, 'Le Parrain');
  dire(await dans('document.documentElement.scrollWidth <= innerWidth'), 'sur un écran de téléphone, rien ne dépasse');
  await photo('6-telephone');
} catch (erreur) {
  dire(false, 'le parcours s’est arrêté', erreur.message);
  await photo('arret').catch(() => {});
}
const demandes = evenements.filter((e) => e.method === 'Network.requestWillBeSent').map((e) => e.params.request.url);
const dehors = demandes.filter((u) => !u.startsWith(`${ORIGINE}/`) && !/^(?:about|data|blob):/.test(u));
dire(dehors.length === 0, `aucune des ${demandes.length} demandes de la page ne sort du serveur`, dehors.slice(0, 3).join(' '));
// Un 401 de GET /badge, ou un 404 de /api/, s'écrit de lui-même dans la console du navigateur : ce n'est pas une faute de la page.
const fautes = evenements.flatMap((e) => (e.method === 'Runtime.exceptionThrown' ? [e.params.exceptionDetails.exception?.description ?? e.params.exceptionDetails.text]
  : e.method === 'Runtime.consoleAPICalled' && e.params.type === 'error' ? [e.params.args.map((a) => a.description ?? a.value).join(' ')]
    : e.method === 'Log.entryAdded' && e.params.entry.level === 'error' && e.params.entry.source !== 'network' ? [e.params.entry.text] : []));
dire(fautes.length === 0, 'aucune erreur dans la console', fautes.slice(0, 4).join(' | ').slice(0, 600));
const refusees = new Map();
evenements.filter((e) => e.method === 'Network.responseReceived' && e.params.response.status >= 400)
  .forEach(({ params: { response: r } }) => refusees.set(`${r.status} ${new URL(r.url).pathname}`, (refusees.get(`${r.status} ${new URL(r.url).pathname}`) ?? 0) + 1));
console.log(`NOTE   navigateur : réponses en erreur vues : ${[...refusees].map(([k, n]) => `${k} (${n})`).join(', ') || 'aucune'}`);

session = undefined;
await Promise.race([commander('Browser.close').catch(() => {}), new Promise((r) => { setTimeout(r, 5000); })]);
edge.kill();
console.log(`\nNavigateur : ${reussis} REUSSI, ${echoues} ECHOUE.`);
process.exit(echoues === 0 ? 0 : 1);
