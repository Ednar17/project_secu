# Modèle de données

Ce que le site manipule, les règles qui le gardent cohérent, et qui a le droit de faire quoi, écrit pour se
traduire dans un langage backend maison (routes anonymes ou `connected`, règles par ligne, quotas). La traduction
est [`backend/critiques.lg`](backend/critiques.lg), décrite route par route dans [`CONTRAT.md`](CONTRAT.md). Dans le prototype, ces objets vivent dans la page (`site/source.js`).

## Les objets de l'agrégateur

Ils sont à part des critiques écrites sur le site, qui n'entrent pas dans leurs notes. Lecture seule, sans compte.

| Objet | Champs | Règle |
|---|---|---|
| Titre | `q` (identifiant Wikidata), `type`, `formes`, `titre`, `original`, `annee`, `fin`, `genres`, `pays`, `par`, `role`, `minutes`, `saisons`, `episodes` | Tout peut manquer sauf `q`, `type` et `titre` ; 200 caractères au plus pour un titre, 80 pour un nom. |
| Score | `note` (telle qu'écrite), `par`, `source`, `methode`, `nombre`, `date` | 40 caractères au plus ; jamais corrigé ni complété. |
| Synthèse | `note`, `sources`, `ecart`, `accord` | Toujours recalculée depuis les scores (`site/synthese.js`), jamais enregistrée seule. |

La synthèse, dite « note commune » à l'écran : chaque score ramené sur 100 par règle de trois et arrondi ; une voix par source, son relevé le plus récent ;
moyenne simple, à partir de deux sources ; TVmaze n'y pèse qu'une demi-voix, et peut se montrer seule (« 1 source »). TMDB se lit à part (`aPart`), jamais dans la moyenne. Ne comptent pas : un pourcentage d'avis favorables, une lettre, une mention, un score
sans échelle ou sans auteur, ou tiré de moins de 4 avis. L'accord est l'écart entre la plus sévère et la plus généreuse : jusqu'à
10 points, « À l'unisson » ; jusqu'à 20, « Nuancé » ; au-delà, « Débat ». Ces deux seuils viennent de la distribution mesurée sur le
catalogue : la moitié des œuvres notées ont 7 points d'écart au plus, neuf sur dix 20 au plus.

## Les objets de la démonstration

### Œuvre

| Champ | Type | Règle |
|---|---|---|
| `id` | identifiant | Un mot du catalogue de démonstration (`parasite`) ; un `Id` (uuid) dans la base. |
| `type` | `film` ou `serie` | Dans le langage, faute d'énumération : `serie: Bool`. |
| `titre` | texte, 1 à 300 caractères | Le titre en français. |
| `titreOriginal` | texte, 1 à 300 | Dans son écriture d'origine (japonais, persan, russe…). |
| `transcription` | texte, 0 à 300 | Transcription latine quand l'original ne l'est pas, sinon vide. |
| `annee` | entier, 1870 à 2100 | Sortie d'un film, début de diffusion d'une série. |
| `anneeFin` | entier ou rien | Fin de diffusion d'une série ; rien pour un film (0 dans le langage). |
| `role` | `realisation` ou `creation` | Comment lire `auteurs` : réalisation d'un film, création d'une série. |
| `auteurs`, `pays`, `genres` | listes de textes | Rangées dans un texte dans l'esquisse, faute de type liste. Genres pris dans une liste fermée (`GENRES`). |
| `duree` | entier en minutes, ou rien | Pour une série : la durée habituelle d'un épisode. Rien si les sources divergent. |
| `saisons`, `episodes` | entiers | Séries seulement. |
| `wikidata` | `Q` suivi de chiffres, ou vide | Seulement si l'identifiant a été vérifié (voir `DONNEES.md`). |
| `resume` | texte, 0 à 600 | Deux phrases écrites pour le site, sans divulgâcher. Jamais recopié. |

Aucune image : la vignette est dessinée à partir du titre (`site/vignette.js`).

### Compte

| Champ | Type | Règle |
|---|---|---|
| `id` | `Id` | Posé par la base. |
| identifiant de connexion | `Email personal` | Jamais affiché, jamais lu par un autre compte. |
| secret | `Secret<Text<12..200>>` | Haché par l'hôte (badge), jamais lisible. |
| pseudonyme | `Text<3..30>`, dans la table `Profil` | Le seul élément public d'un compte. Avec le badge, la table `User` ne peut rien porter d'autre. |

Le prototype n'a pas de compte : la personne qui essaie la démonstration écrit en tant que « vous (démonstration) »,
sans connexion ni mot de passe.

### Critique

| Champ | Type | Règle |
|---|---|---|
| `id` | identifiant | Posé par la source : `ex-17` dans le prototype, un `Id` (uuid) dans la base. Il est public, puisqu'il est dans l'adresse de la critique (`#/oeuvre/<œuvre>/critiques/<id>`) : un uuid ne dit ni combien il y en a, ni dans quel ordre. Jamais repris pour une autre critique. |
| `oeuvre` | référence à une œuvre | L'œuvre doit exister (`Ref<Oeuvre>`). |
| `auteur` | référence à un compte | Posé par le serveur (`auteur: me`), jamais par le client. |
| `saison` | entier de 1 au nombre de saisons, ou rien | Série seulement, et obligatoire : la dernière saison que l'auteur dit avoir vue. Rien pour un film (0 dans le langage). Le serveur la compare au nombre de saisons de l'œuvre (`fauteDeSaison`). |
| `note` | entier de 1 à 10 | Obligatoire. Un texte (« 8 »), un décimal, 0 ou 11 sont refusés. |
| `criteres` | scénario, interprétation, image et son, rythme | Chacun : entier de 1 à 10, ou « pas d'avis » (`null` ; 0 dans le langage). |
| `pour`, `contre` | textes d'une ligne, ou rien | Facultatifs : 8 à 140 caractères, selon la règle des textes ; les sauts de ligne et les suites d'espaces y deviennent un espace (`controlerPoint`). Rien = `null` ; texte vide dans le langage. |
| `texte` | texte | Au moins 200 caractères visibles, au plus 5 000 caractères (points de code), selon la règle des textes ci-dessous. |
| `divulgache` | booléen | Obligatoire : l'auteur dit si sa critique révèle l'intrigue. |
| `date` | instant | Création. Dans la base, il faudra un horodatage posé par le serveur (le langage n'a pas encore de date). |
| `modifieeLe` | instant ou rien | Dernière modification. |
| `exemple` | booléen | Prototype seulement : vrai pour les critiques d'exemple, affichées « exemple de démonstration ». |

### Compteur

Ce que le calcul des notes lit, au lieu de relire toutes les critiques (`site/compteurs.js`).

| Champ | Type | Règle |
|---|---|---|
| `oeuvre`, `jour` | référence, jour (UTC) | Une ligne par œuvre et par jour où une critique a été écrite ou modifiée. |
| `notes` | dix entiers | Combien de critiques à 1, à 2… à 10. |
| `criteres` | quatre fois un nombre et une somme | Pour les moyennes par critère, et pour trier par critère : la même formule que la note, avec la moyenne du site pour ce critère. Aucun autre champ n'est nécessaire. |

Dix-huit nombres par ligne, ni texte ni auteur : rien de personnel. Le compteur se tient dans la transaction même qui
écrit la critique : une création l'augmente, une suppression le diminue, une modification retire l'ancienne critique de
son jour et ajoute la nouvelle au sien. Un essai le vérifie sur 2 000 écritures tirées au hasard : on retrouve exactement
les chiffres d'un recompte.

Les compteurs par jour servent à repérer une rafale sur la fiche d'une œuvre. Le classement, lui, lit un **total par
œuvre**, la somme de ses jours qui comptent. Mesuré sur 4 300 œuvres et 430 000 critiques : 4 300 lignes et 6 ms, au lieu
de 72 Mo relus et 3,5 s.

### Rafale, et son examen

Le prototype repère les rafales ; l'examen attend des comptes. Une rafale se calcule (`site/rafales.js`), elle ne se
saisit pas : en 7 jours, au moins 10 critiques, au moins deux fois
plus vite que d'habitude, et une moyenne à 2 points ou plus de celle d'avant. Ses critiques se lisent mais ne comptent
pas, dans les deux sens, tant que personne n'a tranché.

| Champ | Type | Règle |
|---|---|---|
| `oeuvre`, `debut`, `fin` | référence, deux jours | La période repérée. |
| `decision` | attaque, nouveau public, ou rien | Posée par une personne, jamais par le calcul. « Nouveau public » fait compter toute la période ; « attaque » la laisse de côté. |
| `motif`, `quand` | texte court, instant | Publics : une note corrigée sans raison ne se croit pas. |

Qui décide, en combien de temps, et ce qui se passe sans décision : la question est ouverte.

### Signalement (pas encore dans le prototype)

Un lecteur signale une critique pour un motif d'une liste fermée : divulgâchis non signalé, hors sujet, insulte, intérêt
caché. Trois règles : un signalement ne masque jamais rien tout seul, il met la
critique dans la file d'une personne ; une note basse n'est jamais un motif ; l'auteur est prévenu et peut répondre.

### La règle des textes

Elle vaut pour tout texte écrit par un auteur : le texte d'une critique, son pour et son contre aujourd'hui, un
pseudonyme demain. Elle est décrite ici une seule fois ; son code de référence est `controlerTexte` dans
[`site/regles.js`](site/regles.js), un module pur qu'un serveur peut importer tel quel, et ses essais sont dans
`tests/regles.test.js`.

1. **Taille brute.** Un texte de plus de 32 Kio en UTF-8 est refusé avant toute transformation.
2. **Forme gardée**, dans cet ordre :
   - les fins de ligne deviennent `\n` ;
   - quatre invisibles sans usage, qui arrivent par copier-coller, sont retirés : trait d'union conditionnel
     (U+00AD), espace sans chasse (U+200B), gluon de mots (U+2060) et U+FEFF ;
   - le texte est composé en NFC ;
   - une ligne qui ne montre rien (espaces, invisibles, signes combinés sans lettre) est vidée, et plusieurs lignes
     vides de suite n'en font plus qu'une ;
   - les espaces du début et de la fin sont retirés.
3. **Refusés** dans la forme gardée, et désignés par leur point de code dans le message d'erreur, jamais recopiés :
   - les caractères de contrôle, sauf la tabulation et le saut de ligne ;
   - U+2028 et U+2029, les moitiés de paire isolées et les non-caractères (U+FFFE, U+FFFF, U+FDD0 à U+FDEF…) ;
   - tout caractère de format (`\p{Cf}`) hors des cinq invisibles permis. C'est le cas des commandes de direction
     (U+202A à U+202E, U+2066 à U+2069) et des caractères étiquettes (U+E0000 à U+E007F), lus par les modèles de
     langue mais invisibles à l'écran ;
   - tout autre caractère « ignorable par défaut » d'Unicode qui n'est pas un sélecteur de variante : remplissages
     hangûl (U+115F, U+1160, U+3164, U+FFA0), U+034F, plages réservées.
4. **Permis sous condition** :
   - **les cinq invisibles permis** : l'antiliant et le liant (U+200C, U+200D), nécessaires au persan, aux
     écritures indiennes et aux émojis composés, et les marques de direction (U+200E, U+200F, U+061C). Jamais deux
     de suite : entre deux, il faut un caractère visible ou un espace ;
   - **les signes combinés** (accents, points voyelles, sélecteurs de variante) : au plus 4 sur un même caractère ;
   - **un sélecteur de variante** : seulement juste après le caractère qu'il précise, et un seul. U+FE0E et U+FE0F
     suivent un émoji, U+FE00 à U+FE0D et U+E0100 à U+E01EF un idéogramme, U+180B à U+180D et U+180F une lettre
     mongole.
5. **Ce qui compte** pour les 200 caractères d'une critique argumentée : chaque caractère qui se voit (lettre,
   chiffre, ponctuation, symbole, émoji, signe espacé comme les voyelles de l'hindi), et une fois chaque suite
   d'espaces entre deux mots. U+2800 (motif braille vide) compte comme un espace. Les invisibles et les signes
   combinés non espacés ne comptent pas. Pour un texte ordinaire, c'est sa longueur une fois les espaces répétés
   réduits à un seul.
6. **Le maximum** (5 000) se compte en points de code sur la forme gardée, comme `char_length` dans le langage
   (`Text<200..5000>`). Les caractères visibles ne sont jamais plus nombreux que les points de code : un texte que
   cette règle accepte tient donc toujours les bornes du type du langage.

## Règles d'intégrité

1. **Une critique par compte et par œuvre.** Écrire de nouveau sur la même œuvre remplace la critique (même
   identifiant, date de création gardée, `modifieeLe` posée). Le calcul des notes ne garde de toute façon que la plus
   récente par compte et par œuvre (`dedoublonner`), au cas où une source en livrerait deux. Dans la base : contrainte
   `unique (oeuvre, auteur)`, qui manque au langage.
2. **Modifiable et supprimable par son auteur seulement.** Personne d'autre, aucun rôle. Dans le prototype,
   `supprimerCritique` refuse toute critique qui n'est pas celle du visiteur.
3. **Valeurs dans leurs bornes** (tableau ci-dessus), contrôlées deux fois : dans la page (`validerCritique`) et,
   plus tard, par le sas du module et la base.
4. **Une œuvre n'est jamais supprimée** par l'application : les critiques qui la citent restent valides.
5. **Un compte n'est pas supprimé** dans cette version (`delete when never`, comme dans les exemples du langage). Le
   sort de ses critiques à la suppression d'un compte (effacées, ou gardées sous « compte supprimé ») est à décider.
6. **La note du site se calcule**, elle ne se stocke pas : elle dépend de tout le site (formules sur la page « Le barème » et dans `site/notes.js`). Ce qui
   se tient à jour, ce sont les compteurs dont elle part.
7. **Un compteur dit toujours ce que dirait un recompte** : il change dans la même transaction que la critique, ou pas du
   tout.

## Règles d'accès

| Qui | Œuvre | Critique | Profil | Compte (`User`) |
|---|---|---|---|---|
| Anonyme | lire | lire | lire | rien |
| Connecté | lire | lire ; créer la sienne ; modifier et supprimer la sienne | lire ; créer et modifier le sien | lire et modifier sa propre ligne |
| Personne (dans l'application) | écrire, supprimer | modifier ou supprimer celle d'un autre | — | supprimer |

En règles du langage :

```
table Oeuvre   { … access read when always   access write when never         access delete when never }
table Critique { … access read when always   access write when auteur == me  access delete when auteur == me }
table Profil   { … access read when always   access write when compte == me  access delete when compte == me }
table User     { … access read when id == me access write when id == me      access delete when never }
```

## Routes

Elles sont dans [`CONTRAT.md`](CONTRAT.md), comparées au module par un essai.

## Quotas proposés

| Quota | Valeur proposée | Dans le langage aujourd'hui |
|---|---|---|
| Essais de connexion | 5 par minute et par adresse | oui (bloc `badge`) |
| Créations (critiques, profils) | 10 par heure, 50 par jour et par compte | 60 par heure et par compte, constante de l'hôte, commune à toutes les créations |
| Critiques par œuvre | 1 par compte | oui (`unique`) |
| Lectures | 120 par minute et par adresse | à vérifier |

## Vie privée

- Aucune donnée personnelle affichée : seuls le pseudonyme, la note, la dernière saison vue, le texte et la date d'une
  critique sont publics, avec le nombre de critiques de l'auteur et sa note moyenne, qui se déduisent des précédents.
- L'adresse de connexion est `personal` et ne se lit que par son titulaire.
- Pas de traceur, pas de publicité, aucun appel vers un autre site (politique de sécurité `connect-src 'self'`).
