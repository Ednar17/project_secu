# « Ce qu'en disent les avis » : le contrat de la synthèse

Sur la fiche d'un titre, une phrase sur les notes de ses critiques, puis des points forts et des points faibles, trois au plus de chaque : des
phrases **copiées dans les avis**, chacune avec un bouton qui mène au sien. Le mode `auteurs`, celui par défaut, les prend, sans modèle, dans les « pour » et
les « contre » que les auteurs ont remplis eux-mêmes. Un modèle pourrait les choisir ; il n'écrirait rien de ce qui s'affiche.
À part, dans son propre encart, la « Synthèse par IA » : [les textes préparés d'avance](#les-textes-préparés-davance).
**Aucun modèle n'est branché** : un modèle local est à l'essai, aucun fournisseur
extérieur n'est choisi, et rien ici ne sort de l'ordinateur. Ne pas confondre avec `site/synthese.js`, qui calcule la note commune.

## L'interrupteur

`SYNTHESE_DES_AVIS`, dans `site/reglages.js` : `auteurs` (par défaut), `demonstration`, `aucun` ou `local`. Un autre nom empêche le serveur de démarrer.

`demonstration` part des mêmes « pour » et « contre », mais ne fait pas la même chose : quand le texte de l'avis reprend ces mots dans une phrase plus longue,
c'est cette phrase qui s'affiche, et les points partagés ne sont pas regroupés. Trois essais nomment le mode par défaut (`rendu`,
`synthese-avis`, `synthese-locale`).

## Avec la source « langage »

Le serveur Node lit les critiques d'un titre auprès de celui du langage (`serveur/critiques-du-langage.js`), si on lui dit son port : `node serveur/serveur.js --langage 8000`.
Sans l'option, il n'y a pas de synthèse sur cette source, et l'encart s'en va.

- **Sur cet ordinateur seulement** (`127.0.0.1`), par la route publique `GET /oeuvres/:oeuvre/critiques`, sans cookie ni redirection, par un lecteur à lui : celui de la page, qui porte les mots de passe, ne sert qu'à elle.
- **Borné** : seulement les titres du catalogue du langage, 200 critiques au plus ; au-delà, pas de synthèse, comme il n'y a pas de note.
- **Gardé une minute** : une critique supprimée peut rester citée jusque-là, sans son bouton.
- La ligne ne porte pas le pseudo : le masquage ne connaît que l'identifiant du compte. Un pseudo écrit dans un avis n'est donc pas masqué.
- Essayé contre le faux serveur, et ses bornes contre un vrai serveur HTTP local ; et, par `essais-reels/`, dans le site entier.

## Le mode `auteurs` : sans modèle

`serveur/synthese/auteurs.js`. Chaque phrase est du bon côté par construction : son auteur l'y a mise.

- **Les plus partagées d'abord, une fois chacune.** Deux phrases disent la même chose si elles ont les mêmes mots, petits mots, doses (« trop », « un peu »),
  accents et pluriels à part ; ou deux mots communs au moins, qui font la moitié de tous. Une phrase et sa négation ne se rejoignent jamais. Au moindre
  doute, ce sont deux idées. L'encart montre les mots de l'avis le plus net ; à égalité de partage, les avis les plus nets passent devant.
- **Le seuil** : cinq avis lisibles, comme pour toute synthèse, et trois auteurs au moins qui ont rempli un point. À un ou deux, l'encart ferait passer la
  voix d'une ou deux personnes pour celle des avis.
- **Les mêmes filtres** contre l'intrigue, les abus, les liens et les noms, avec les mêmes limites : des listes de mots.
- **Rien à payer** : les plafonds du jour ne le concernent pas.
- **Ce qu'il ne sait pas** : que « image sublime » et « belle photographie » se valent ; ni qu'un auteur s'est trompé de case, ou y écrit pour être cité.

## Les textes préparés d'avance

15 œuvres ont un paragraphe rédigé d'avance par un modèle local. Il s'affiche à l'ouverture de la fiche, sans rien cliquer, dans l'encart « Synthèse par IA »
(`site/vue-synthese-ia.js`), sous la note, sur les deux fiches : `#/titre/Q…` et `#/oeuvre/Q…`. Au-dessus du texte, la page dit qu'une IA l'a écrit, d'après
5 avis d'exemple inventés pour la démonstration, qu'un autre modèle l'a relu, et qu'il ne compte dans aucune note. C'est un fichier du site
(`site/syntheses-locales-donnees.js`), pas un mode : aucun modèle n'est appelé quand la page s'ouvre, et `SYNTHESE_DES_AVIS` reste `auteurs`. Il se pose en texte
seul. Dans la démonstration, il ne se montre pas si l'un de ses avis manque sur la page.

5 de ces œuvres sont dans l'échantillon de 267 : Le Parrain, Le Voyage de Chihiro, Breaking Bad, Dark et Chernobyl. Les 262 autres fiches disent « Pas encore de
synthèse par IA pour ce titre ». Il faudrait pour elles cinq vrais avis chacune, ou un outil qui parte des extraits de Wikipédia, que 193 des 267 ont déjà.

Pour en refaire, Ollama ouvert :

```
node outils/syntheses-locales/preparer.js brouillons.jsonl [œuvre…]   # une demande à la fois ; 9 à 18 secondes par œuvre, plus 38 au chargement
node outils/syntheses-locales/ranger.js                               # après relecture, depuis donnees/syntheses-locales/paires.jsonl
```

Entre les deux, une relecture : chaque affirmation doit se retrouver dans les avis. Les contrôles du programme (forme, langue, première personne, fin racontée) ne
voient pas une invention. Ce que l'essai a appris : une invite qui demande à qui l'œuvre convient fait inventer un public ; un exemple de défaut écrit dans l'invite
(« la lenteur du début ») ressort sur des œuvres dont les avis n'en parlent pas. Quatorze textes viennent de la version 4 de l'invite, celui des
« Sept Samouraïs » de la version 3, qui portait cet exemple.

## Le chemin

1. La page demande `GET /api/oeuvres/Q…/synthese`, sans cookie, si elle voit au moins 5 avis sans divulgâchis.
2. `serveur/synthese/avis.js` prépare les avis. `syntheses.js` rend la synthèse gardée, ou appelle l'adaptateur si les plafonds le permettent.
3. `serveur/synthese/verifier.js` cherche chaque citation dans son avis, et écrit la phrase sur les notes. `site/synthese-avis.js` relit la
   réponse, côté serveur puis côté page, qui la pose en texte seul.

| Réponse (200) | Quand | La fiche |
|---|---|---|
| `{"etat":"aucune"}` | moins de 5 avis, réglage `aucun`, titre inconnu, sortie mal formée, ou moins de 2 points vérifiés | pas d'encart |
| `{"etat":"indisponible"}` | panne, délai passé, ou plafond atteint | une phrase le dit |
| `{"etat":"prete","resume","forts","faibles","avis","demonstration"}` | sinon ; `avis` : le nombre envoyé | l'encart et sa mention |

`forts` et `faibles` : 3 points au plus, `{"citation","critique"}`. `critique` est l'identifiant de la critique, que la page connaît déjà : il mène à
l'avis, et ne dit rien de son auteur. Il ne part jamais chez l'adaptateur, qui ne voit qu'un numéro d'ordre.

## Ce que l'adaptateur reçoit

`resumer({ avis, langue }, { signal })`, avec `avis` : 5 à 40 `{ note, texte }`, et `langue` : `fr`.

- Rien d'autre : ni compte, ni pseudo, ni identifiant, ni date, ni titre de l'œuvre. Le pour et le contre sont à la fin du texte.
- Un avis fait 1 320 caractères au plus : environ 53 000 caractères par calcul, consigne à part.
- Un avis qui semble raconter l'intrigue ou parler au modèle ne part pas ; une phrase hors sujet, injurieuse ou qui annonce la fin est retirée
  du sien (`serveur/synthese/filtres.js`). Ce sont des listes de mots : voir plus bas ce qui passe.
- Dans les textes, les noms des auteurs du titre, les liens, les adresses électroniques, les mentions `@…` et les longs numéros sont masqués, et leur phrase
  est retirée.
- Sont écartés : les divulgâchis, les avis d'une rafale, un second avis du même compte, un texte que `site/regles.js` refuse. Au-delà de 40, les
  plus récents restent.

## Ce qu'un futur adaptateur devra respecter

- **La consigne** : envoyer `ecrireLaConsigne()` (`consigne.js`) telle quelle, `systeme` et `donnees` séparés. Ne jamais recoller un avis dans les règles.
- **Aucun pouvoir** : le modèle n'a ni outil, ni recherche, ni accès au réseau, ni mémoire d'un titre à l'autre. Un avis qui le tromperait
  n'obtient au pire qu'un mauvais texte.
- **La sortie** : `{ forts, faibles }` et aucune autre clé, 6 points au plus par liste, chacun `{ avis, citation }` : le numéro de l'avis, depuis 1, et
  un passage copié mot pour mot. Une autre forme est refusée entière.
- **La vérification** : la citation doit être dans l'avis indiqué, à la casse et aux espaces près, sans mot coupé. Ce qui s'affiche est la phrase
  entière de l'avis, pour ne pas tirer « drôle » de « pas drôle » ; au-delà de 140 caractères, ses propositions utiles, avec « … ». Sont jetées les
  citations introuvables, trop courtes, répétées, citées des deux côtés, ou que les filtres refusent.
- **S'arrêter** au `signal`, et en 10 secondes, ou au bout du `delai` qu'il annonce. Lever une erreur en cas de panne. Ne pas réessayer de lui-même : ses essais échapperaient aux plafonds.
- **La clé** : lue côté serveur, hors du dépôt. Jamais dans `site/`, qui est servi au navigateur, ni dans un message ou un journal.
- **`version`** : l'augmenter quand le modèle change ; `VERSION_DE_LA_CONSIGNE` quand la consigne change. Les synthèses gardées sont alors refaites.
- **`demonstration: false`**, et un plafond de dépense posé aussi chez le fournisseur : ceux d'ici s'oublient à chaque redémarrage.

## La mémoire et les plafonds

Une synthèse est gardée par titre, avec l'empreinte des avis envoyés : un avis de plus, de moins ou changé en demande une nouvelle. Des
demandes simultanées n'en lancent qu'une. Un calcul qui échoue compte, et une sortie refusée ne se redemande pas pour les mêmes avis.

| Plafond (`REGLAGES_DES_CALCULS`) | Valeur |
|---|---|
| Calculs par titre, sur 24 heures (`local`, `demonstration`) | 4 |
| Calculs pour tout le site, sur 24 heures (`local`, `demonstration`) | 100 |
| Attente après une panne | 10 minutes |
| Titres gardés en mémoire | 500 |

## Les limites de l'extraction

- **Une vraie phrase, mal choisie.** Rien ne peut être inventé, mais une phrase vraie peut révéler l'intrigue, être ironique et rangée du mauvais côté,
  parler d'un autre film, ou avoir été écrite pour être citée.
- **Un nom inconnu.** Le masquage connaît les auteurs du titre, pas une personne nommée au fil du texte, ni l'auteur d'un autre titre.
- **Un pseudo qui est un mot courant.** Un auteur nommé « Film » fait retirer toutes les phrases qui disent « film » sous ce titre.

## Le modèle local, à l'essai

`local` (`serveur/synthese/local.js`) demande la synthèse à Ollama, sur cet ordinateur, au modèle `ministral-3:3b`. À choisir exprès dans `site/reglages.js`.

- **Il ne parle qu'à `http://127.0.0.1`** : toute autre adresse lève une erreur, une redirection n'est pas suivie, et le nom du modèle est écrit dans
  le code, car Ollama sait aussi relayer des modèles « cloud ».
- **La forme est imposée par un schéma JSON**, sans longueur maximale : Ollama la tient en coupant au milieu d'un mot.
- **Un envoi trop gros est refusé, jamais coupé** (`truncate: false`). Le plus gros possible, 40 avis pleins, tient dans la fenêtre.
- **Le premier calcul prend une vingtaine de secondes de plus**, le temps de charger le modèle. La page n'attend que 15 secondes : elle dit
  « pas disponible », et la visite suivante trouve la synthèse prête.
- Il occupe environ 4 Go de la carte graphique, puis les rend au bout de deux minutes sans demande.

## Questions ouvertes

- **Le fournisseur, et l'accord des auteurs** : leurs textes partiraient chez un tiers. À dire dans les conditions du site avant tout appel réel.
- **La fiche de l'agrégateur** (`#/titre/Q…`) montre la synthèse par IA à côté de scores réels, alors qu'elle part d'avis inventés : la page le dit au-dessus du texte.
  À remplacer par des synthèses de vrais avis.
- **Plafonds durables** : en mémoire aujourd'hui. À écrire sur disque ou en base avant de payer un fournisseur.
- **Un titre très commenté** atteint ses 4 calculs par jour, puis l'encart est indisponible. Montrer l'ancienne synthèse serait plus doux, mais elle
  pourrait citer un avis supprimé.
- **Les avis d'une seule langue** : les phrases restent dans la langue de leur avis.
