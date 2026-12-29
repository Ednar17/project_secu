// CONTRAT.md dit la même chose que backend/critiques.lg : routes, accès, clés, types, unicités, plafonds. L'un bouge sans l'autre, et
// l'essai échoue. Les deux fichiers sont lus par de petites fonctions pures, essayées elles aussi sur des textes changés exprès.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const RACINE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const LG = readFileSync(path.join(RACINE, 'backend', 'critiques.lg'), 'utf8');
const CONTRAT = readFileSync(path.join(RACINE, 'CONTRAT.md'), 'utf8');

/** Ce que le module déclare : { routes, lignes, connexion }, les noms de types remplacés par leur définition. */
function lireLeModule(source) {
  const texte = source.replace(/\/\/.*$/gm, '');
  const types = new Map([...texte.matchAll(/^type (\w+) = (.+)$/gm)].map(([, nom, forme]) => [nom, forme.trim()]));
  const forme = (type) => type.trim().replace(/^\w+(?= \w+$|$)/, (nom) => types.get(nom) ?? nom);
  const routes = {};
  for (const [, nom, connecte, params, rend] of texte.matchAll(/^route (\w+ \S+)( connected)?\s*(?:\(([^)]*)\))?\s*->\s*([^{]+?)\s*\{/gm)) {
    routes[nom] = { acces: connecte === undefined ? 'sans compte' : 'connected', rend,
      cles: (params ?? '').split(',').filter((p) => p.trim() !== '').map((p) => p.split(':').map((m) => m.trim())).map(([cle, type]) => [cle, forme(type)]) };
  }
  assert.equal(Object.keys(routes).length, [...texte.matchAll(/^\s*route\b/gm)].length, 'toutes les routes sont lues');
  const tables = {};
  for (const [, nom, corps] of texte.matchAll(/^table (\w+) \{([\s\S]*?)^\}/gm)) {
    tables[nom] = { uniques: [...corps.matchAll(/^\s*unique \(([^)]*)\)/gm)].map(([, u]) => u),
      cles: [...corps.matchAll(/^\s*(\w+): (.+)$/gm)].map(([, cle, type]) => [cle, forme(type)]) };
  }
  // Seules les tables qu'une route rend ont leurs lignes dans le contrat.
  const lues = Object.values(routes).map((r) => /^List<(\w+)>$/.exec(r.rend)?.[1]).filter(Boolean);
  const [, badge] = /^badge \{([\s\S]*?)^\}/m.exec(texte);
  const duBadge = (champ) => new RegExp(`^\\s*${champ}: (.+)$`, 'm').exec(badge)[1].trim();
  const compte = Object.fromEntries(tables[duBadge('table')].cles);
  const nu = (type) => forme(type.replace(/^Secret<(.*)>$/, '$1').replace(/ personal$/, ''));
  return { routes, lignes: Object.fromEntries(lues.map((nom) => [nom, tables[nom]])),
    connexion: ['login', 'secret'].map((c) => duBadge(c)).map((cle) => [cle, nu(compte[cle])]) };
}

/** Les sections « ### » du contrat, chacune avec son titre et son texte. */
const sections = (texte) => texte.split(/^(?=#{2,3} )/m).map((s) => ({ titre: s.split('\n', 1)[0], texte: s }));
const cles = (texte) => [...texte.matchAll(/^\| `(\w+)` \| `([^`]+)` \|/gm)].map(([, cle, type]) => [cle, type]);

/** Ce que le contrat dit du module, sous la même forme ; et ses autres routes, par état. */
function lireLeContrat(texte) {
  const lu = { module: { routes: {}, lignes: {}, connexion: [] }, plafonds: {}, etats: { existe: [], 'hôte': [] } };
  for (const s of sections(texte)) {
    const route = /^### `(\w+ \S+)` \((existe|hôte)\)$/.exec(s.titre);
    const ligne = /^### Ligne `(\w+)`$/.exec(s.titre);
    if (route !== null) {
      const [, nom, etat] = route;
      lu.etats[etat].push(nom);
      if (etat === 'existe') {
        const dit = (quoi) => new RegExp(`^- \\*\\*${quoi}\\*\\* : \`?([^\`\\n]+)\`?`, 'm').exec(s.texte)?.[1];
        lu.module.routes[nom] = { acces: dit('Accès'), rend: dit('Rend'), cles: cles(s.texte) };
        const plafond = dit('Plafond du corps');
        if (plafond !== undefined) {
          lu.plafonds[nom] = Number(plafond.replace(/\D/g, ''));
        }
      }
    } else if (ligne !== null) {
      lu.module.lignes[ligne[1]] = { uniques: [...s.texte.matchAll(/^- \*\*Unique\*\* : `([^`]+)`/gm)].map(([, u]) => u), cles: cles(s.texte) };
    } else if (s.titre === '## Les routes du compte (hôte)') {
      lu.module.connexion = cles(s.texte);
    } else {
      assert.doesNotMatch(s.titre, /^### /, 'chaque titre de troisième rang est une route ou une ligne');
    }
  }
  return lu;
}

test('le contrat et le module disent les mêmes routes, accès, clés, types et unicités', () => {
  const duModule = lireLeModule(LG);
  assert.equal(Object.keys(duModule.routes).length, 11);
  assert.deepEqual(Object.keys(duModule.lignes).sort(), ['Critique', 'Oeuvre', 'Profil']);
  assert.deepEqual(lireLeContrat(CONTRAT).module, duModule);
});

test('un changement d’un seul côté se voit', () => {
  const change = (texte, avant, apres) => {
    assert.ok(texte.includes(avant), avant);
    return texte.replace(avant, () => apres);
  };
  const duContrat = lireLeContrat(CONTRAT).module;
  for (const [avant, apres] of [['type Point = Text<0..140>', 'type Point = Text<0..141>'], ['rythme: Critere, pour', 'cadence: Critere, pour'],
    ['route GET /profils ->', 'route GET /profils connected ->'], ['route GET /oeuvres ->', 'route GET /films ->'], ['unique (pseudo)', ''],
    ['posee: Int now', 'creee: Int now'], ['modifiee: Int changed', 'modifiee: Int now'], ['pseudo: Pseudo handle', 'pseudo: Pseudo'], ['login: email', 'login: password'], ['Text<15..200>', 'Text<12..200>']]) {
    assert.notDeepEqual(lireLeModule(change(LG, avant, apres)), duContrat, avant);
  }
  const duModule = lireLeModule(LG);
  for (const [avant, apres] of [['| `divulgache` | `Bool` |', '| `divulgue` | `Bool` |'], ['### `GET /profils` (existe)', '### `GET /profils` (hôte)'],
    ['| `compte` | `Ref<User>` | dans le chemin', '| `compte` | `Ref<Profil>` | dans le chemin'], ['- **Unique** : `compte`', ''], ['| `annee` | `Int<1870..2100>` |', '| `annee` | `Int<1900..2100>` |']]) {
    assert.notDeepEqual(lireLeContrat(change(CONTRAT, avant, apres)).module, duModule, avant);
  }
});

test('le module est celui que le contrat décrit : son contenu a l’empreinte dite', () => {
  const octets = Buffer.from(LG.replaceAll('\r\n', '\n'), 'utf8');
  const empreinte = createHash('sha1').update(`blob ${octets.length}\0`).update(octets).digest('hex');
  assert.equal(/^- empreinte git du contenu : `([0-9a-f]{40})`/m.exec(CONTRAT)?.[1], empreinte);
});

test('les plafonds des corps suivent des types, comme l’hôte les calcule', () => {
  // Hote.octetsDuCorps : deux accolades, 1 024 octets d'espaces, puis chaque clé avec ses guillemets, « : » et « , », et sa valeur la plus longue.
  const valeur = (type) => (type.startsWith('Ref<') ? 38 : type === 'Bool' ? 5 : type.startsWith('Int') ? 20 : 2 + 6 * Number(/\.\.(\d+)>$/.exec(type)[1]));
  const plafond = (liste) => liste.reduce((somme, [cle, type]) => somme + cle.length + 4 + valeur(type), 2 + 1024);
  const { routes, connexion } = lireLeModule(LG);
  const attendus = Object.fromEntries(Object.entries(routes).filter(([nom]) => /^(?:POST|PATCH) /.test(nom))
    // La clé que le chemin donne n'est pas dans le corps.
    .map(([nom, r]) => [nom, plafond(r.cles.filter(([cle]) => !nom.endsWith(`/:${cle}`)))]));
  assert.deepEqual(lireLeContrat(CONTRAT).plafonds, attendus);
  const duCompte = plafond(connexion.map(([cle, type]) => [cle, type === 'Email' ? 'Text<3..254>' : type]));
  assert.match(CONTRAT, new RegExp(`son plafond est de ${String(duCompte).replace(/(\d)(\d{3})$/, '$1 $2')} octets`));
});

test('les deux familles d’adresses ne se recouvrent pas', () => {
  const { existe, 'hôte': hote } = lireLeContrat(CONTRAT).etats;
  const chemin = (route) => route.split(' ')[1];
  for (const route of [...existe, ...hote]) {
    assert.doesNotMatch(chemin(route), /^\/api(?:\/|$)/, route);
    assert.equal(/^\/badge(?:\/|$)/.test(chemin(route)), hote.includes(route), route);
  }
  assert.deepEqual([...hote].sort(), ['GET /badge', 'POST /badge/login', 'POST /badge/logout', 'POST /badge/signup']);
});
