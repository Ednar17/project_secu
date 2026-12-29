# Les données

## L'agrégateur : Wikidata

Tout, sauf les notes de TVmaze et les extraits de Wikipédia (sections suivantes), vient du service de requêtes officiel de Wikidata (`query.wikidata.org`), récupéré le 23/12/2026. Ses données sont versées
au domaine public (CC0) : les reprendre ne demande rien ; le site écrit quand même « d'après Wikidata » et dit que Wikidata
ne l'a ni vérifié ni approuvé. Aucune page d'IMDb, de Rotten Tomatoes, de Metacritic ni d'aucun site de notes n'est lue. Les
noms de ces sources sont ceux que Wikidata leur donne, sans logo.

| | Nombre |
|---|---|
| Films | 441 486 |
| Séries | 107 309 |
| Avec au moins un score de Wikidata | 33 893 |
| Avec une note commune (deux sources au moins), sans TVmaze | 10 878, dont 53 séries |

Œuvres par source : Rotten Tomatoes 26 890, Metacritic 10 752, Lexikon des internationalen Films 7 591, Deutsche Film- und Medienbewertung 4 527, Internet Movie Database 1 793, AllMovie 823, CinemaScore 586, Letterboxd 109, et 100 autres.

**Ce qui est pris** : titres (français, à défaut celui valable pour toutes les langues, l'anglais, l'original, puis une autre
langue), années, pays, réalisation ou création, genres, durée, saisons, épisodes ; « score de critique » (P444) avec « évalué
par » (P447), la méthode, le nombre d'avis et la date ; les identifiants TMDB, Trakt et IMDb, gardés comme de simples numéros. À partir de la
prochaine récupération, le score d'une saison ou d'une partie sera écarté (P518, P4908) ; les données du 23/12/2026 ne disent pas
lesquels le sont.

**Ce qui est écarté** : les fiches sans aucun titre, et la pornographie (3 086 fiches en tout). Elle se reconnaît d'abord aux
identifiants de ses genres et de ses classes, puis au nom d'un genre, puis au titre quand il ne laisse pas de doute
(`outils/catalogue/adultes.js`). La limite écarte aussi le pinku eiga et le « film de sexe », donc quelques films d'auteur reconnus
(*A Snake of June*, *La Femme scorpion*) ; l'érotisme, lui, reste. C'est un choix à confirmer. Les 24 genres du site sont tirés des genres de Wikidata
par mots-clés.

**Ce qui compte dans une note** : la moyenne d'un site ou d'une publication, faite par la méthode qu'on lui connaît. La part d'avis
favorables de Rotten Tomatoes, même écrite « 80/100 », la note de son public et l'avis d'un critique seul se lisent sans compter.
229 notes sur 10 878 s'appuient sur un relevé sans date : leur fiche le dit.

**Ce qui manque dans Wikidata.** Œuvres dont le champ est rempli :

| | Année | Pays | Genre | Réalisation ou création | Durée | Score |
|---|---|---|---|---|---|---|
| Films | 86 % | 90 % | 47 % | 74 % | 44 % | 7 % |
| Séries | 66 % | 88 % | 41 % | 27 % | 14 % | 1 % |

Un champ vide reste vide : la fiche ne montre pas la ligne, rien n'est deviné.

**Ce que ces données ne savent pas.** La couverture est inégale : surtout le cinéma américain et les films connus ; très peu de
séries ont un score. Les relevés ont parfois plusieurs années.

« Les plus connus » compte les liens vers les projets Wikimédia (Wikipédia dans chaque langue, Wikiquote…), puis, à égalité, les sources
qui ont noté l'œuvre. Pour une série, on retire à ce compte ce que dit son numéro TMDB, tel que Wikidata le donne : parmi
celles de la même année, les séries attendues du public y sont entrées tôt (`serveur/notoriete.js`). Comparé aux votes IMDb que Wikidata
relève, l'ordre des films est juste (0,94 sur 1 506), celui des séries s'améliore (de 0,60 à 0,72 sur 233). Cela ne règle pas
tout : « Fonce, toutou, fonce ! » reste 9e des séries, « Bad Cat » 9e des films, à cause d'articles créés en série dans de petites
Wikipédias. La bonne mesure demande une donnée que l'on n'a pas : de quelles Wikipédias vient chaque lien (même service de requêtes, 11 657
œuvres d'au moins 20 liens, quelques dizaines de Mo estimés, avec un contact), ou le nombre de lectures des articles (3,9 Go pour
un mois, `dumps.wikimedia.org/other/pageview_complete/`).

**Le titre original** est choisi parmi ceux de Wikidata d'après les pays, les écritures et les noms de l'œuvre (`outils/catalogue/titres.js`).
Il reste des cas que ces données ne tranchent pas : la récupération n'a pas gardé la langue de chaque titre original.

Les genres sont ceux que Wikidata donne, erreurs comprises : il range « Deadpool » et « Rebecca » parmi les films érotiques. Cela se
corrige là-bas, pas ici.

**Les règles du service, et un écart.** Lues le 23/12/2026
([User-Agent](https://foundation.wikimedia.org/wiki/Policy:Wikimedia_Foundation_User-Agent_Policy),
[mode d'emploi et limites](https://www.mediawiki.org/wiki/Wikidata_Query_Service/User_Manual),
[bonnes pratiques](https://www.wikidata.org/wiki/Wikidata:For_developers/Best_practices)). Une requête à la fois, une pause d'au
moins trois fois sa durée, attente demandée sur refus (un seul refus reçu, 120 secondes respectées, puis cadence
ralentie), quinze minutes d'arrêt après une erreur du service. L'écart : la règle demande un moyen de joindre l'auteur du
programme ; la récupération du 23/12/2026 ne l'a pas donné.

**Toute nouvelle récupération exige d'abord un contact fourni par le propriétaire du site** : une adresse ou une
page `https` faite pour cela, dans la variable d'environnement `CONTACT_WIKIDATA`. Sans elle, `outils/recuperer.js` refuse de
démarrer. Le contact part dans l'agent présenté à Wikidata, et n'est écrit nulle part dans le dépôt. Pour rafraîchir
tout le catalogue souvent, Wikidata recommande ses fichiers complets plutôt que le service de requêtes.

## L'échantillon

`donnees/echantillon/oeuvres.jsonl`, 267 œuvres, tirées du catalogue ci-dessus : d'après Wikidata, CC0. Rien de TVmaze n'y est. Chaque score porte le nom de la
source que Wikidata lui donne ; [`SOURCES.md`](donnees/echantillon/SOURCES.md) le dit à côté du fichier.

## TVmaze : les notes des séries

Conditions relues à la source le 23/12/2026, sur la page officielle de l'API, <https://www.tvmaze.com/api> (sections « Licensing », « Rate
limiting » et « Caching »), qui renvoie à <https://creativecommons.org/licenses/by-sa/4.0/>. Ni compte ni clé.

| Condition | Ce qu'elle dit | Ce que fait le programme |
|---|---|---|
| Licence | CC BY-SA 4.0 : tout usage permis, si TVmaze est citée et si le partage à l'identique est respecté. Un lien vers TVmaze suffit à la citer | Lien vers la fiche TVmaze et vers la licence sur chaque fiche notée par elle, et sur « Le barème » |
| Débit | Au moins 20 appels par 10 secondes et par adresse IP ; reculer quelques secondes sur 429 | Un appel à la fois, 625 ms entre deux : 16 par 10 secondes au plus. Sur 429, ce que dit `Retry-After`, sinon 30 secondes ; au troisième refus, arrêt |
| Cache | Leur service garde ses réponses 60 minutes. Une copie locale n'est pas limitée ; leur index est même fait pour cela | Une réponse se garde, et se redemande après 90 jours |
| Agent | Conseillé, assez propre pour reconnaître le programme | `CritiquesAgregateur/1.0.0`, sans contact ni donnée personnelle |

**Le rapprochement** se fait par identifiant, jamais par titre : le numéro TVmaze de Wikidata (P8600) s'il est au catalogue, sinon l'identifiant
IMDb, par `lookup/shows?imdb=…`. La récupération du 23/12/2026 n'avait pas pris P8600 ; la prochaine le prendra. La fiche rendue doit porter
le même identifiant, sinon elle s'écarte.

**Ce qui est gardé** : la note sur 10, le numéro de la fiche, le jour. Ni résumé, ni image, ni titre.

**Le passage du 23/12/2026**, borné aux 3 000 séries les plus connues qui ont un identifiant IMDb : 5 845 appels en 76 minutes, aucun 429, deux
coupures du réseau reprises d'elles-mêmes.

| | Nombre |
|---|---|
| Demandées | 3 000 |
| Rapprochées | 2 843 (95 %) |
| Avec une note | 2 427 (81 %) ; rapprochées sans note : 416 |
| Inconnues de TVmaze à cet identifiant | 157 |
| Séries avec une note sur le site | 2 453, contre 53 avant |
| dont une note commune (deux sources au moins) | 207, contre 53 avant |

Les notes vont de 2,7 à 9,2, la moitié sous 7,4 : 2 à 2,9 : 2 ; 3 à 3,9 : 12 ; 4 à 4,9 : 42 ; 5 à 5,9 : 149 ; 6 à 6,9 : 512 ; 7 à 7,9 : 1 321 ;
8 à 8,9 : 385 ; 9 et plus : 4. Il reste 61 826 séries avec un identifiant IMDb à demander, et 42 483 sans aucun.

**Son poids.** TVmaze ne dit pas combien de personnes ont voté. La règle « moins de 4 avis ne compte pas » ne peut donc pas s'y vérifier : sa voix
vaut une demie dans la note commune (`POIDS`, `site/synthese.js`), et la formule l'écrit. C'est un choix de prudence, pas une mesure. Seule,
sa note se montre avec la mention « 1 source », sans mot d'accord ; les autres sources, relevées par Wikidata à des dates diverses, n'ont pas ce droit.

**Ce que la licence impose à ce qui en découle** (lecture du texte, pas un avis juridique).

- Le fichier des fiches (`oeuvres.jsonl`) ne contient rien de TVmaze : il reste d'après Wikidata, CC0. Ses relevés sont dans `tvmaze.jsonl`, avec
  `LICENCE-tvmaze.txt` à côté, et, bruts, dans `brut/releves/tvmaze/` avec `LICENCE.txt`. Le serveur les réunit en lisant.
- Une note commune qui compte TVmaze est à traiter comme une adaptation : publiée, elle l'est sous CC BY-SA 4.0, et le site le dit. Il en va de même
  de l'index (`tableaux.bin`) et de tout export où ces notes figurent. Les notes de films n'en dépendent pas.
- Le code du site n'est pas touché : ce sont les données qui portent la licence.
- **Le jour où Trakt ouvrirait** : une note qui mêlerait les deux serait sous CC BY-SA, donc librement recopiable, quand Trakt interdit de refaire un
  jeu de données de ses notes. À trancher avant d'ouvrir les deux à la fois.

## Wikipédia : ce qu'en dit la presse

Le bloc « Ce qu'en dit la presse » d'une fiche est un extrait de la section d'accueil critique de l'article de Wikipédia en français ; à
défaut, de la section « Reception » ou « Critical response » de l'article anglais, telle quelle, sous la mention « Texte en anglais » : rien n'est
traduit. Les textes sont ceux de ses contributeurs, sous **CC BY-SA 4.0** (<https://creativecommons.org/licenses/by-sa/4.0/deed.fr>) ; le fichier qui les
porte, `site/accueil-critique-donnees.js`, l'est donc aussi, pas le code du site.

| | |
|---|---|
| Récolte | Le 28/12/2026, par `outils/accueil-critique/recolter.js` ; le site, lui, n'appelle personne |
| Œuvres demandées | Les 2 000 plus connues du catalogue ; 1 988 reçues le 28/12/2026 au soir, 12 pas reçues |
| Avec un extrait | 1 940 : 1 279 en français, 661 en anglais |
| Sans extrait | 48 : l'article n'a pas la section, ou rien n'y parle de la presse |
| Poids du fichier | 1,71 Mo (taille compressée non remesurée), que la page charge en entier ; 3 Mo au plus, les moins connues restant alors dehors |

- **D'où** : l'article relié à l'œuvre dans Wikidata, lu par l'API officielle (texte brut), jamais retrouvé par son titre.
- **Ce qui est gardé** : le texte, 1 200 caractères au plus, coupé à la fin d'une phrase, sans références, modèles ni balises ; seulement les
  paragraphes qui parlent de la presse ; la langue, le nom de l'article, le numéro de sa révision, le jour. Rien quand la section n'existe pas. Aux deux bouts d'un
  paragraphe, les phrases qui ne rapportent pas un avis de la presse sont retirées ; dedans, celles sur l'argent, la polémique ou les notes du public
  (IMDb, SensCritique, CinemaScore). Le tri se fait par mots-clés : un paragraphe hors sujet y passe encore parfois (une déclaration du réalisateur
  sur « Les Oiseaux », celle d'un consul sur « Munich »), et une phrase utile s'y perd parfois.
- **Ce que la licence demande** : la fiche cite l'article, nomme la licence avec un lien, écrit l'adresse de la version exacte et dit que c'est un
  extrait. Cette adresse n'est pas un lien : la liste blanche de `site/attributs.js` n'a pas Wikipédia.
- **Les usages du service** : une demande à la fois, toutes les six secondes, arrêt au premier refus. Le 28/12/2026, à 1,2 seconde, Wikipédia a répondu 429 à
  la dixième ; la récolte a repris plus tard, ralentie. L'agent est `unisson-recolte/0.1` : la règle de Wikimédia demande un contact, il n'en donne pas.

## Trakt et TMDB : prêts, jamais appelés

La boucle est écrite (`outils/relever.js`) et essayée contre un faux serveur ; ni l'un ni l'autre n'a été appelé. La marche à suivre est dans
[`DETAILS.md`](DETAILS.md). Conditions lues le 23/12/2026, sur leurs pages publiques :

| | Trakt | TMDB |
|---|---|---|
| Usage | Gratuit, commercial ou non. Une moyenne composite est permise si ses sources sont nommées et si elle est dite nôtre. **Interdit de recopier son catalogue**, même par morceaux | Non commercial, sauf accord écrit. Pas d'œuvre dérivée de son contenu ; **aucun usage lié à l'IA** |
| Cache | Permis, sans durée fixée ; à effacer si l'on cesse de s'en servir | Six mois au plus ; à effacer si l'on cesse |
| À écrire | « Unisson uses Trakt but is not endorsed or certified by Trakt. » | « This website uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB. », et son logo |
| Débit permis | 500 demandes par 5 minutes | Une quarantaine par seconde |
| Débit du programme | Une toutes les 1,5 s | Une par seconde |
| Pages | [usage](https://github.com/trakt/trakt-api/blob/HEAD/projects/developer/src/lib/guides/api-use-policy.md), et dans le même dossier `rate-limiting.md`, `required-headers.md`, `caching-and-fresh-data.md`, `create-an-app.md`, `status-codes.md` | [conditions](https://www.themoviedb.org/api-terms-of-use), [débit](https://developer.themoviedb.org/docs/rate-limiting), [questions](https://developer.themoviedb.org/docs/faq), [logo](https://www.themoviedb.org/about/logos-attribution) |

**Ce que ces conditions arrêtent.**

- Relever tout le catalogue chez Trakt serait en faire une copie : le programme s'en tient aux 2 000 œuvres les plus connues, par source et en
  tout. En vouloir plus se demande à Trakt.
- Une moyenne qui compte TMDB est peut-être une œuvre dérivée, que ses conditions interdisent. TMDB ne compte donc nulle part, même quand c'est
  Wikidata qui rapporte sa note : aucun réglage ne l'ouvre. Sa note se lit sur la fiche, « À part de la moyenne » (`aPart`, `site/synthese.js`).
- Rien de ce que donne TMDB ne doit aller à une IA : si des avis sont un jour résumés par un modèle, ses notes en restent dehors.

**Ce que le programme garde** : la note, le nombre de votes et le jour, dans `donnees/catalogue/brut/releves/` (hors de git). Ni résumé, ni affiche. Il
retrouve une œuvre par l'identifiant que Wikidata donne (TMDB, Trakt ou IMDb), jamais par son titre. Un relevé TMDB de plus de 180 jours s'efface au
lancement suivant, et la construction du catalogue l'écarte de toute façon.

Pas vérifié : que Trakt accepte un identifiant IMDb dans l'adresse, comme d'autres programmes le font (sa documentation actuelle ne parle que du sien) ;
elle ne sert qu'aux œuvres sans identifiant Trakt.

## Le catalogue de démonstration

`site/catalogue.js` : 43 œuvres (32 films, 11 séries) de 18 pays, de 1936 à 2020, écrites à la main.

- **Faits** (titre, titre original, année, réalisation ou création, pays, durée, saisons, épisodes) : des faits
  publics. L'identifiant Wikidata de **chaque** fiche a été vérifié le 22/12/2026 par une recherche web limitée au
  site wikidata.org (la notice trouvée correspond au titre, à l'année et à la réalisation). Aucune API n'a été
  appelée, aucun compte créé. Wikidata est sous licence CC0 (domaine public) : reprendre ces faits ne demande rien.
- **Durées** : celle de la notice Wikidata quand la recherche la donnait, sinon de mémoire (tableau ci-dessous).
- **Genres** : classement propre au site, dans une liste fermée de 20 genres ; pas repris d'une base.
- **Transcriptions** des titres non latins (« Tōkyō monogatari », « Letiat jouravli »…) : transcriptions usuelles
  écrites pour ce site, à relire.
- **Résumés** : deux phrases écrites pour ce site, sans divulgâcher. Aucun synopsis recopié (ceux de Wikipédia sont
  sous CC BY-SA, pas sous CC0 : on ne les reprend pas).
- **Aucune affiche ni image** : la page dessine une vignette à partir du titre (teinte et initiales).

### Ce qui vient de la mémoire, ou diverge

| Œuvre | Point | Détail |
|---|---|---|
| Les Temps modernes | durée | 99 min dans Wikidata, gardée ; on lit souvent 87 min. |
| La Bataille d'Alger | durée | 117 min dans Wikidata, gardée ; on lit souvent 121 min. |
| Pather Panchali | durée | Wikidata donne deux valeurs (120 et 126 min) : durée laissée vide. |
| Old Boy | pays | Wikidata cite aussi le Japon ; seul la Corée du Sud est gardée. |
| Citizen Kane, Le Parrain, Alien, Le Labyrinthe de Pan, Get Out | durée | De mémoire (119, 175, 117, 118, 104 min). |
| Timbuktu, Mad Max: Fury Road | pays | De mémoire (Mauritanie et France ; Australie et États-Unis). |
| Les 11 séries | durée | Durée habituelle d'un épisode, de mémoire, arrondie. |
| Les Soprano, Sur écoute, Les Revenants, Chernobyl | épisodes | De mémoire (86, 60, 16, 5). Les autres séries : vus dans la notice. |
| Cowboy Bebop | réalisation | Shin'ichirō Watanabe, de mémoire (la recherche ne l'affichait pas). |

À revérifier sur les notices avant tout usage public.

## Les critiques d'exemple

`site/exemples.js` : 88 critiques écrites pour la démonstration, signées par six comptes fictifs évidents
(`compte-demo-1` à `compte-demo-6`), toutes marquées `exemple: true` et affichées « exemple de démonstration ». Ce ne
sont pas des avis de vrais spectateurs, et aucune note n'est attribuée à un public réel. Elles sont à retirer avant
toute ouverture au public. Chacune des 17 œuvres critiquées en a au moins cinq sans divulgâchis, de quoi montrer sa
synthèse. Les cas utiles à la démonstration y sont : des œuvres sans critique, des notes qui divisent, trois divulgâchis, des critères
sans avis.

## Les synthèses préparées par un modèle local

Aucun modèle n'est entraîné ici. `nemotron-3.5-bolt:e4b`, tel quel, tourne sur l'ordinateur (Ollama, `127.0.0.1`) et a rédigé d'avance, le 28/12/2026,
une synthèse de chaque œuvre de démonstration, à partir de ses seuls avis sans divulgâchis (inventés, comme tous ceux de la démonstration).

- **Relues** contre leurs avis, affirmation par affirmation, par un autre modèle, pas par une personne : 15 gardées, 2 écartées après trois essais au plus.
  « Voyage à Tokyo » : phrases mal formées et une « lenteur du début » qu'aucun avis ne dit ainsi. « Fleabag » : une phrase bancale, ou des reproches prêtés à d'autres
  spectateurs que ceux qui les font. Ces deux fiches gardent la synthèse sans modèle.
- **Rien n'est retouché** : un texte est gardé tel que le modèle l'a écrit, ou écarté. Quelques tournures restent raides.
- `donnees/syntheses-locales/paires.jsonl` (hors du site) : les avis, puis la synthèse gardée, avec la version de l'invite et ce qui l'a relue. C'est **le début d'un jeu
  d'exemples** pour un futur réglage fin, pas plus : 15 paires, sur des avis inventés, écrites par un modèle, c'est trop peu pour entraîner quoi que ce soit.
- `site/syntheses-locales-donnees.js` en est tiré par `outils/syntheses-locales/ranger.js`, qui refuse une paire dont les avis ont changé.

## D'où viendrait un vrai catalogue

Écrit avant l'agrégateur, le 22/12/2026 ; Wikidata a été retenue depuis (en tête de ce document).

| Source | Licence et conditions | Compte, clé | Ce qu'elle apporte | Limites |
|---|---|---|---|---|
| **Wikidata** | CC0 (domaine public) | Aucun : service de requêtes public ou fichiers complets | Titres en plusieurs langues, années, réalisation, pays, durées, identifiants stables (déjà dans nos fiches) | Inégale selon les œuvres (durées, épisodes, parfois plusieurs valeurs) ; pas de résumé réutilisable ; règles d'usage du service de requêtes (identifier son client, ne pas le surcharger). |
| **Jeux de données d'IMDb** | D'après leurs conditions publiques : usage personnel et non commercial | Pas de clé pour les fichiers | Très complet (titres, années, durées, distribution, épisodes) | Un site public, a fortiori commercial, sort de ce cadre : licence à négocier. Leurs notes ne sont pas à reprendre. |
| **API de TMDB** | Conditions d'utilisation propres : mention obligatoire de la source, usage commercial soumis à accord | Compte et clé d'API obligatoires | Très complet, images comprises | Compte et clé à créer ; images soumises à leurs règles (et le site n'en veut pas). |

Recommandation : partir de Wikidata (aucune condition, aucun compte, identifiants déjà en place), compléter à la
main ce qui manque, et n'envisager une autre source qu'après lecture de ses conditions.
