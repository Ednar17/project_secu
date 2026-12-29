# Le contrat entre la page et ses deux serveurs

`backend/critiques.lg` est le module du site, écrit dans un langage maison qui compile vers un hôte Java et PostgreSQL. Ce langage est dans le
dossier `backend/` de ce dépôt, et ce fichier est la copie exacte de `backend/exemples/unisson/critiques.lg`.

- empreinte git du contenu : `33ea8e143441f73b91ec899ad89b7ea7ff02d031`.

Quand le module change, on recopie ; cette ligne et les tableaux ci-dessous changent avec lui : `tests/contrat.test.js` compare ce document au
fichier `.lg` et échoue si l'un bouge sans l'autre.

**Ce qui est sûr et ce qui ne l'est pas.** Les clés, les types et les plafonds viennent du fichier `.lg` et de sa compilation. Les codes
viennent de la lecture de l'hôte, et `essais-reels/` les rejoue contre le vrai hôte et une vraie base. La page sait appeler ces routes
(`site/reseau.js`, `site/source.js`, essayés contre un faux serveur dans `tests/langage.test.js`), et le fait
quand `essais-reels/lancer.ps1` sert le site entier. Dans le dépôt, `SOURCE_DES_CRITIQUES`, dans `site/reglages.js`, vaut `demonstration`.

Deux états dans ce document :

- **existe** : la route est dans `backend/critiques.lg` ;
- **hôte** : la route est dans l'hôte du langage, qui la sert pour tout module à bloc `badge`.

## Deux familles d'adresses, sans recouvrement

| Famille | Adresses | Serveur | Méthodes | Cookie |
|---|---|---|---|---|
| Le catalogue | `/api/…` | Node (`serveur/api.js`), à qui l'hôte le demande (`--catalogue <port>`) | lecture seule | jamais : la page demande avec `credentials: 'omit'`, et l'hôte n'envoie à Node aucun en-tête du visiteur |
| Tout le reste | `/badge…`, `/critiques…`, `/profils`, `/oeuvres…`, `/moi…`, `/comptes…`, et la page elle-même | l'hôte du langage | `GET`, `POST`, `PATCH`, `DELETE` | celui de la session, en `same-origin` |

- Aucune route du langage ne commence par `/api`. Aucune route d'un module ne commence par `/badge`, que le compilateur réserve à l'hôte.
- `/api/oeuvres/Q24815` (la fiche de l'agrégateur, par Node) et `/oeuvres` (les lignes `Oeuvre`, par le langage) sont deux choses :
  la première porte les scores, la seconde ce qu'une critique désigne.
- `/api/oeuvres/Q24815/synthese` (la synthèse des avis, par Node) a son propre contrat : [`SYNTHESE.md`](SYNTHESE.md). Avec `--langage`, le serveur Node lit
  `GET /oeuvres/:oeuvre/critiques` comme un visiteur sans compte. Ses points sont des phrases copiées, chacune avec l'identifiant de sa critique, jamais son auteur.
- Les quatre routes du catalogue sont décrites dans [`DETAILS.md`](DETAILS.md#lapi-de-lagrégateur) et leurs réponses contrôlées par
  `site/reseau.js`. Elles ne font pas partie de ce contrat-ci.

## La clé calculée

`Critique.oeuvre` désigne une ligne `Oeuvre` par un uuid ; le site désigne une œuvre par son numéro Wikidata. Il n'y a pas de table de
correspondance : l'un se calcule depuis l'autre (`site/references.js`, que les outils reprennent par `outils/langage/references.js`).

| | |
|---|---|
| Règle | `00000000-0000-8000-8000-` suivi du numéro sur 12 chiffres, complété de zéros |
| Exemple | `Q24815` ↔ `00000000-0000-8000-8000-000000024815` |
| Admis | `Q`, puis 1 à 12 chiffres dont le premier n'est pas 0, comme dans `site/reseau.js`, `site/externe.js` et `serveur/api.js` |
| Refusé (`null`) | `Q0`, `Q012`, 13 chiffres, `q1`, une adresse Wikidata, un espace ou un saut de ligne ; un uuid en majuscules, d'une autre version, ou de numéro nul |

- Les clés tirées au hasard par la base sont de version 4, celles-ci de version 8 : elles ne se confondent pas.
- La colonne `wikidata` est un `Text<0..13>` : `Q` et 12 chiffres au plus, comme la clé.

## Ce qui vaut pour toutes les routes du langage

**La demande**

- `Host` est exactement `127.0.0.1:<port>` (421 sinon). Un `Origin` autre que le nôtre, ou un `Sec-Fetch-Site` autre que `same-origin` ou
  `none` : 403, même pour une lecture publique.
- Toute méthode autre que `GET`, toute route `connected` et `GET /badge` exigent une preuve de même origine : notre `Origin`, ou
  `Sec-Fetch-Site: same-origin` (403 sinon). Un `fetch` de la page la donne de lui-même.
- Une route `connected` exige le cookie de session (401 sinon) ; si elle écrit, aussi l'en-tête `Badge-Jeton` (403 sinon).
- Un corps est du JSON aux clés exactes : une clé inconnue, absente ou en double est refusée (400). `Content-Type` vaut exactement
  `application/json` ou `application/json; charset=utf-8`. `Content-Length` est obligatoire, au plus le plafond de la route (400 au-delà, pas
  413). Rien après `?` sur une écriture. Aucun corps sur un `GET` ni sur un `DELETE`.
- La tête d'une requête fait 8 192 octets au plus (414 ou 431). Tête et corps arrivent en 5 secondes au plus (408).

**La réponse**

- Du JSON. Une erreur est `{"erreur":"<message>"}`, le même message pour un même code : jamais la cause, qui reste au journal du serveur.

| Code | Message | Ce que la page peut en dire |
|---|---|---|
| 400 | `requete refusee` | la demande est mal formée ou hors bornes : une faute de la page, ou une saisie à corriger |
| 401 | `connexion requise` | pas de session, ou elle est finie : se reconnecter |
| 403 | `acces refuse` | origine, jeton, règle d'accès ou contrainte de la base : le serveur ne dit pas laquelle |
| 404 | `introuvable` | rien à cette adresse, ou une ligne absente, ou celle d'un autre |
| 405 | `methode non permise` | faute de la page : ni `GET`, ni `POST`, ni `PATCH`, ni `DELETE` ; une de celles-là sur une adresse qui ne l'a pas : 404 |
| 408 | `requete trop lente` | réessayer |
| 414, 431 | `requete trop grosse` | faute de la page |
| 421 | `hote inattendu` | mauvaise adresse de serveur |
| 429 | `trop de requetes` | une borne est atteinte ; aucun `Retry-After` n'est envoyé |
| 500 | `erreur interne` | l'écriture a pu aboutir : relire avant de renvoyer |
| 501 | `route non servie` | une lecture, une modification ou une suppression, sur un serveur lancé sans `--empreinte-des-regles` |
| 503 | `service indisponible` | base coupée, journal en panne, ou part des visiteurs prise : réessayer |

**Les pages d'une lecture.** Toute réponse `List<T>` a la forme `{"lignes":[…],"suite":"<uuid>"}`, `"suite":null` à la fin.

- 20 lignes au plus et 65 536 octets de textes au plus : une page peut donc en avoir moins sans être la dernière. Seul `suite` le dit.
- La page suivante se demande par `?apres=<uuid en minuscules>`, avec la valeur de `suite`. Tout autre paramètre : 400.
- L'ordre est celui de `id`. Pour une critique, tirée au hasard, il ne dit rien de la date.

**Les bornes de débit**

| Quoi | Borne |
|---|---|
| Écritures d'un compte (créations, modifications et suppressions ensemble, refus compris) | 60 par heure |
| Lectures `connected` d'un compte | 300 pages par heure |
| Lectures sans compte, tous les visiteurs ensemble | 4 à la fois, 8 en attente une seconde ; 503 au-delà |
| Connexions | 5 par minute et par adresse électronique, 30 par minute en tout |
| Inscriptions | 20 par heure pour tout le serveur, une à la fois |
| Session | 12 h au plus, fermée après 15 min sans demande |

Ces compteurs sont en mémoire : un redémarrage les remet à zéro, et deux serveurs comptent chacun de leur côté.

## Les routes du compte (hôte)

Leur corps, `{"email":…,"password":…}`, suit le bloc `badge` du fichier `.lg` ; son plafond est de 3 775 octets.

| Clé | Type | Règle |
|---|---|---|
| `email` | `Email` | 3 à 254 caractères, ASCII imprimable sans espace, un `@` ni au début ni à la fin ; mise en minuscules |
| `password` | `Text<15..200>` | 15 à 200 caractères, mis en NFC avant d'être comptés |

### `POST /badge/signup` (hôte)

Crée un compte, sans ouvrir de session. Servie seulement avec l'option `--inscriptions`.

- **Demande** : le corps ci-dessus. Ni cookie ni `Badge-Jeton`.
- **Réponse** : 200 et `true`, que l'adresse ait déjà un compte ou non.
- **Erreurs** : 400 (corps, adresse ou mot de passe hors forme), 403 (origine), 404 (inscriptions fermées), 408, 429 (borne), 503.

### `POST /badge/login` (hôte)

- **Demande** : le corps ci-dessus.
- **Réponse** : 200 et le jeton contre les requêtes forgées, un texte JSON de 43 caractères, à renvoyer dans `Badge-Jeton`. Deux
  cookies `HttpOnly`, `SameSite=Strict` : la session et l'appareil. La page ne les lit jamais.
- **Erreurs** : 400, 401 (adresse ou mot de passe refusés, sans dire lequel), 403 (origine), 408, 429, 503.

### `POST /badge/logout` (hôte)

- **Demande** : aucun corps (pas de `Content-Length`, ou un seul qui vaut `0`, ce qu'un navigateur envoie) ; le cookie de session et `Badge-Jeton`.
- **Réponse** : 200 et `true` ; le cookie de session est effacé.
- **Erreurs** : 400 (un corps), 401, 403 (origine ou jeton), 503.

### `GET /badge` (hôte)

- **Demande** : le cookie de session, rien d'autre.
- **Réponse** : 200 et le même jeton. **Jamais l'identité** : `GET /moi/profil` la donne à qui a un pseudo.
- **Erreurs** : 400 (un corps), 401 (pas de session), 403 (origine).

## Les routes du module (existent dans `backend/critiques.lg`)

### `POST /critiques` (existe)

Crée la critique du compte connecté sur une œuvre. L'auteur et la date viennent du serveur : une clé `auteur` ou `posee` dans le corps
est refusée (400).

- **Accès** : `connected`
- **Rend** : `Ref<Critique>`
- **Plafond du corps** : 32 997 octets

| Clé | Type | Ce que c'est |
|---|---|---|
| `oeuvre` | `Ref<Oeuvre>` | la clé calculée de l'œuvre |
| `saison` | `Int<0..100>` | la dernière saison vue ; 0 pour un film |
| `note` | `Int<1..10>` | la note globale |
| `scenario` | `Int<0..10>` | 0 : pas d'avis |
| `interpretation` | `Int<0..10>` | 0 : pas d'avis |
| `image_son` | `Int<0..10>` | 0 : pas d'avis |
| `rythme` | `Int<0..10>` | 0 : pas d'avis |
| `pour` | `Text<0..140>` | vide : rien à dire |
| `contre` | `Text<0..140>` | vide : rien à dire |
| `texte` | `Text<200..5000>` | la critique, comptée en caractères |
| `divulgache` | `Bool` | le texte révèle l'intrigue |

- **Réponse** : 200 et l'uuid de la critique, un texte JSON.
- **Erreurs** : 400, 401, 403, 408, 429, 500, 503. Le 403 couvre aussi **une seconde critique sur la même œuvre** et **une œuvre absente de la
  base** : la page doit relire « ma critique » pour savoir. Même relecture après une réponse perdue.
- **Ce que l'hôte ne contrôle pas** : les caractères invisibles, « vide ou 8 caractères au moins » pour le pour et le contre, et une saison
  au-delà de celles de la série. `site/regles.js` le fait dans la page ; un `curl` l'ignore. Une critique reçue doit donc y repasser.

### `PATCH /critiques/:id` (existe)

Modifie une critique du compte connecté : tout, sauf l'œuvre, l'auteur et la date de création. La base pose `modifiee`. Une clé `oeuvre`,
`auteur`, `posee` ou `modifiee` dans le corps est refusée (400) ; `id` n'y est pas non plus : seul le chemin le donne.

- **Accès** : `connected`
- **Rend** : `Ref<Critique>`
- **Plafond du corps** : 32 949 octets

| Clé | Type | Ce que c'est |
|---|---|---|
| `id` | `Ref<Critique>` | dans le chemin, un uuid en minuscules |
| `saison` | `Int<0..100>` | comme à la création, et de même pour la suite |
| `note` | `Int<1..10>` | |
| `scenario` | `Int<0..10>` | |
| `interpretation` | `Int<0..10>` | |
| `image_son` | `Int<0..10>` | |
| `rythme` | `Int<0..10>` | |
| `pour` | `Text<0..140>` | |
| `contre` | `Text<0..140>` | |
| `texte` | `Text<200..5000>` | |
| `divulgache` | `Bool` | |

- **Réponse** : 200 et l'uuid de la critique, le même.
- **Erreurs** : 400, 401, 403 (origine ou jeton), 404 (absente, ou celle d'un autre : la même réponse), 408, 429, 500, 501, 503.

### `DELETE /critiques/:id` (existe)

Supprime une critique du compte connecté.

- **Accès** : `connected`
- **Rend** : `Ref<Critique>`

| Clé | Type | Ce que c'est |
|---|---|---|
| `id` | `Ref<Critique>` | dans le chemin, un uuid en minuscules |

- **Réponse** : 200 et l'uuid supprimé.
- **Erreurs** : 400 (un identifiant mal écrit, un corps, un `?`), 401, 403 (origine ou jeton), 404 (absente, ou celle d'un autre : la même réponse), 429, 500,
  501, 503.

### `POST /profils` (existe)

Donne un pseudo au compte connecté : un seul par compte, un seul compte par pseudo.

- **Accès** : `connected`
- **Rend** : `Ref<Profil>`
- **Plafond du corps** : 1 218 octets

| Clé | Type | Ce que c'est |
|---|---|---|
| `pseudo` | `Text<3..30>` | public ; des lettres latines, des chiffres, et entre deux un seul séparateur (espace, `-`, `_`, `.`, apostrophe) |

- **Réponse** : 200 et l'uuid du profil.
- **Erreurs** : 400, 401, 403, 408, 429, 500, 503. Un pseudo pris, un pseudo hors de l'alphabet et un compte qui a déjà un profil donnent tous 403 : le
  serveur ne dit pas lequel. Deux pseudos qui se ressemblent n'en font qu'un : `Lune`, `lune`, `Luné` et `1une` se gênent. Aucune route ne change ni ne supprime un profil.

### `GET /oeuvres` (existe)

- **Accès** : sans compte
- **Rend** : `List<Oeuvre>`
- **Demande** : rien, ou `?apres=<uuid>`. L'ordre des clés calculées est celui des numéros Wikidata.
- **Erreurs** : 400, 403 (un autre site), 500, 501, 503.

### `GET /critiques` (existe)

Toutes les critiques, sans filtre : pour une fiche, `GET /oeuvres/:oeuvre/critiques`.

- **Accès** : sans compte
- **Rend** : `List<Critique>`
- **Demande** : rien, ou `?apres=<uuid>`.
- **Erreurs** : 400, 403 (un autre site), 500, 501, 503.

### `GET /profils` (existe)

- **Accès** : sans compte
- **Rend** : `List<Profil>`
- **Demande** : rien, ou `?apres=<uuid>`.
- **Erreurs** : 400, 403 (un autre site), 500, 501, 503.

### `GET /oeuvres/:oeuvre/critiques` (existe)

Les critiques d'une seule œuvre. Une œuvre absente rend une page vide, comme une œuvre sans critique.

- **Accès** : sans compte
- **Rend** : `List<Critique>`
- **Demande** : rien, ou `?apres=<uuid>`.

| Clé | Type | Ce que c'est |
|---|---|---|
| `oeuvre` | `Ref<Oeuvre>` | dans le chemin, la clé calculée, en minuscules |

- **Erreurs** : 400 (une clé mal écrite, un autre paramètre), 403 (un autre site), 500, 501, 503.

### `GET /comptes/:compte/profil` (existe)

Le profil d'un compte, pour signer une critique de son pseudo : une ligne au plus. Un compte absent et un compte sans pseudo ont la même réponse, vide.

- **Accès** : sans compte
- **Rend** : `List<Profil>`

| Clé | Type | Ce que c'est |
|---|---|---|
| `compte` | `Ref<User>` | dans le chemin, un uuid en minuscules |

- **Erreurs** : 400, 403 (un autre site), 500, 501, 503.

### `GET /moi/profil` (existe)

Qui est connecté : son profil, dont `compte` est l'uuid du compte. Vide tant que le compte n'a pas de pseudo.

- **Accès** : `connected`
- **Rend** : `List<Profil>`
- **Erreurs** : 400, 401, 403 (origine), 429, 500, 501, 503.

### `GET /moi/critiques` (existe)

Les critiques du compte connecté : c'est ce qui dit à la page laquelle est « la mienne ». Compte, comme `GET /moi/profil`, dans les 300 lectures par heure.

- **Accès** : `connected`
- **Rend** : `List<Critique>`
- **Demande** : rien, ou `?apres=<uuid>`.
- **Erreurs** : 400, 401, 403 (origine), 429, 500, 501, 503.

## Les lignes rendues

Les clés d'une ligne, dans l'ordre où elles arrivent. Un `Id` ou un `Ref` est un uuid en minuscules. La table des comptes ne se lit jamais.

### Ligne `Oeuvre`

| Clé | Type | Ce que c'est |
|---|---|---|
| `id` | `Id` | la clé calculée |
| `titre` | `Text<1..300>` | |
| `titre_original` | `Text<1..300>` | |
| `annee` | `Int<1870..2100>` | |
| `annee_fin` | `Int<0..2100>` | 0 : un film, ou une série en cours |
| `serie` | `Bool` | |
| `saisons` | `Int<0..100>` | 0 pour un film |
| `duree` | `Int<0..1000>` | en minutes ; 0 : inconnue |
| `auteurs` | `Text<0..300>` | une liste en un texte : « a, b » |
| `pays` | `Text<0..300>` | de même |
| `genres` | `Text<0..300>` | de même |
| `resume` | `Text<0..600>` | |
| `wikidata` | `Text<0..13>` | `Q…` |

### Ligne `Critique`

Une seule par œuvre et par compte.

- **Unique** : `oeuvre, auteur`

| Clé | Type | Ce que c'est |
|---|---|---|
| `id` | `Id` | |
| `oeuvre` | `Ref<Oeuvre>` | la clé calculée |
| `auteur` | `Ref<User>` | l'uuid du compte, le même que `compte` d'un profil |
| `saison` | `Int<0..100>` | |
| `note` | `Int<1..10>` | |
| `scenario` | `Int<0..10>` | |
| `interpretation` | `Int<0..10>` | |
| `image_son` | `Int<0..10>` | |
| `rythme` | `Int<0..10>` | |
| `pour` | `Text<0..140>` | |
| `contre` | `Text<0..140>` | |
| `texte` | `Text<200..5000>` | |
| `divulgache` | `Bool` | |
| `posee` | `Int now` | la date de création, en secondes depuis 1970 (UTC), posée par la base |
| `modifiee` | `Int changed` | la date de la dernière modification, de même ; 0 : jamais modifiée |

### Ligne `Profil`

- **Unique** : `compte`
- **Unique** : `pseudo`

| Clé | Type | Ce que c'est |
|---|---|---|
| `id` | `Id` | |
| `compte` | `Ref<User>` | |
| `pseudo` | `Text<3..30> handle` | |

## Les écarts : ce que la page attend et que le contrat ne donne pas

Relevés en écrivant la source « langage ». Aucun n'est contourné en silence.

- **Qui est connecté.** `GET /moi/profil` le dit à un compte qui a un pseudo, `GET /moi/critiques` à celui qui a une critique. Un compte tout neuf,
  sans l'un ni l'autre, ne connaît pas son uuid ; la page n'en a pas besoin : rien de ce qu'elle montre n'est encore à lui.
- **Lire une seule œuvre.** Il n'y a pas de `GET /oeuvres/:id` : la page lit toute la table une fois, 400 œuvres au plus. Assez pour les 295 du
  site entier ; pas pour le grand catalogue.
- **La ligne `Oeuvre`** n'a ni la transcription du titre, ni le nombre d'épisodes, ni « réalisation » ou « création » (la page écrit
  « création » pour toute série).
- **L'identifiant d'une œuvre** devient `Q…` : une adresse de la démonstration (`#/oeuvre/parasite`) n'y mène plus.
- **Toutes les critiques** : la page ne les demande plus (`site/lectures.js`). Une fiche lit les critiques de son œuvre, la page où l'on écrit
  lit les siennes. Faute d'agrégats, l'accueil et le catalogue n'ont donc ni classement, ni dernières critiques, ni tri par note ; l'a priori
  d'une note est le milieu de l'échelle, et non la moyenne du site ; ce qu'un auteur donne d'habitude ne se dit pas. Il faudrait une lecture
  qui rend, par œuvre, le nombre et la répartition des notes.
- **Une fiche de plus de 200 critiques** (10 pages) n'affiche pas de note, et le dit.
- **Le pseudo d'un auteur** n'est pas dans la ligne `Critique` : le lire coûterait une demande par auteur. La page signe « un membre du
  site ». Il faudrait le pseudo dans la ligne, ou une lecture de plusieurs profils à la fois.

## Le chargement des œuvres

`node outils/oeuvres-en-sql.js > oeuvres.sql` écrit le SQL des 43 œuvres de la démonstration. L'outil n'ouvre aucune base et ne lance rien.
Avec `--echantillon`, il ajoute les œuvres de l'échantillon du catalogue : 295 en tout. Huit n'y entrent pas, car la table demande une année, et des saisons pour
une série : leur fiche se lit, mais on ne peut pas y écrire.

- **Rejouable** : `ON CONFLICT ("id") DO NOTHING`. Une œuvre déjà là n'est ni doublée, **ni corrigée** : un titre changé dans
  `site/catalogue.js` ne passe pas au second chargement.
- **Par qui** : un superutilisateur, ou un rôle qui a `BYPASSRLS` et le droit d'insérer. Le schéma pose `FORCE ROW LEVEL SECURITY`, et `Oeuvre` est en
  `write when never` : le rôle de l'application et le propriétaire de la table seraient tous deux refusés. Raisonné sur le schéma
  compilé, pas joué.
- **Le fichier est en ASCII**, accents compris (`E'\u00e9'`) : ni la console de Windows ni l'encodage de `psql` ne l'abîment. La base est en UTF-8.
- **Tout ou rien** : une transaction. Une fiche hors des bornes de la table, un caractère nul ou deux œuvres de même clé, et l'outil n'écrit rien.
- Ce que la table n'a pas et que le chargement laisse de côté : l'adresse courte (`parasite`), la transcription du titre, le nombre
  d'épisodes, et « réalisation » ou « création ».
