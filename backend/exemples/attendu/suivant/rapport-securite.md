# Rapport de sécurité du schéma

Produit par le compilateur du langage, version `etape-1`, à partir de `suivant.lg`.

Ce rapport liste ce que le compilateur a contrôlé et ce qu'il n'a pas contrôlé. Il ne dit pas que les routes calculent ce qu'il faut : c'est à un humain de les relire, ci-dessous.

- Empreinte SHA-256 du fichier source (ses octets, tels quels) : `3802656f8badb0d82bb85cde00dbf34f26d74be3eb77a9d76a5e918523c9c1ff`
- `schema.sql` : non produit, ce source n'a aucune table.
- Empreinte SHA-256 de `module.wasm` : `5a048f95d122c855db7cf4a1f9306078fac7ea2442414eeb0b81747afd858acf`
- Empreinte SHA-256 de `module.wat` : `767ae8bf554a4012b866ed305d256451e17a57a096ca209c9c603fd3483d63af`
- Empreinte SHA-256 de `manifeste.txt` : `d2e0b6c5a5774e784b1baa0da1aee720faeb507d2e1df02e93d015b2722aab5e`
- Tables : 0
- Routes : 1
- Avertissements : 0

## Routes

`module.wasm` est un module WebAssembly (format binaire, version 1, avec des fonctions à deux résultats pour rendre un texte). Chaque route y est une fonction exportée sous le texte de la route ; un `Int` y est un entier signé de 64 bits (`i64`), un `Bool` un `i32` qui vaut 0 ou 1, un `Text` deux `i32` : le début et la longueur, en octets, d'une zone de sa mémoire, en UTF-8. `module.wat` en est le listing, tiré des mêmes instructions, pour la relecture. Aucune route n'est servie sur un réseau : il n'y a pas encore de serveur HTTP.

`manifeste.txt` dit à l'hôte ce qu'il doit trouver dans le module, ni plus ni moins : ses imports et ses exports avec leur type, sa mémoire, ses routes avec les types de leurs paramètres et de leur résultat, et les empreintes SHA-256 du source, du module et du schéma. Il est tiré des mêmes tables que le binaire. L'hôte minimal (`hote\`) refuse un module qui n'est pas exactement celui-là.

- Import : `hote.refuser`, de type `(i32) -> ()`, la fonction 0 du module : le module l'appelle pour refuser une entrée en donnant un motif, puis s'arrête sur un piège (`unreachable`), même si l'hôte lui rend la main. Motifs que ce module emploie : 1, un `Int` hors des bornes de son paramètre. Une entrée qui a plusieurs fautes reçoit le motif de la première, dans l'ordre des contrôles de sa route (provisoire).
- Mémoire : aucune, ni variable globale. Aucune route ne reçoit de texte.
- Aucune table de fonctions. Un arrêt sans motif (`unreachable` seul) n'est jamais une entrée refusée : c'est un dépassement, un résultat hors de ses bornes, soit un bogue.

### Route `GET /suivant`

`route GET /suivant (n: Int<0..1000>) -> Int` (ligne 3)

- Nom exporté : `GET /suivant`, fonction 1 du module, de type `(i64) -> i64`.
- Paramètres : `n` (`Int<0..1000>`).
- Résultat : `Int`.
- Calcul rendu : `n + 1`.
- Contrôles émis, exécutés à chaque appel, dans cet ordre (le premier qui échoue arrête l'appel) :
  - à l'entrée, `n` entre 0 et 1000, sinon refus 1 (le sas).
  - `n + 1` (ligne 4) : pas de dépassement des 64 bits, sinon arrêt sans motif.

## Avertissements

Aucun avertissement. Cela ne veut pas dire que les routes calculent ce qu'il faut.

## Contrôles appliqués

Ce source a passé ces contrôles. Pour chacun : ce qu'il vérifie exactement, et ce qu'il ne voit pas.

Pour les routes, à la compilation : aucune route en double (même méthode et même chemin), paramètres sans doublon (même à la casse près), chaque nom du corps est un paramètre de la route, paramètres et résultat de type `Int`, `Bool` ou `Text` seulement, bornés ou non, mais chaque paramètre `Text` borné (S004), bornes valides, `+`, `-` et les comparaisons sur des `Int` seulement, un résultat du type que la route déclare, des textes qui tiennent dans 16 Mio de mémoire, nombres de 18 chiffres au plus (ils tiennent dans 64 bits). Ces contrôles ne voient pas les valeurs : ce sont les contrôles émis dans le module (partie « Routes ») qui jugent chaque appel.

## Ce que ce compilateur ne vérifie pas encore

1. Le module n'a été chargé dans aucun moteur par ce compilateur. Le banc d'essai (`hote\banc`) et l'hôte minimal (`hote\`) chargent les modules des exemples de `exemples\wasm` dans Endive 1.3.1, appellent leurs routes et comparent les résultats ; un module produit depuis un autre source n'a été essayé dans aucun moteur.
2. Aucune route n'est servie : il n'y a ni serveur HTTP, ni session, ni utilisateur (`me`), ni limite de débit. Seul un programme qui charge le module peut appeler ses fonctions, avec des nombres et des zones de sa mémoire ; l'hôte minimal pose un temps maximal à chaque appel, la limite n'est pas dans le module.
3. `manifeste.txt` n'est pas signé : l'hôte y vérifie l'empreinte du module, ce qui arrête un module changé seul, mais pas un module et un manifeste changés ensemble. L'empreinte du manifeste, en tête de ce rapport, est à comparer par qui installe le module.
4. Un motif de refus dit la sorte d'entrée refusée, pas le paramètre ; un arrêt sans motif ne dit pas lequel des contrôles l'a causé (le banc d'essai le retrouve en suivant les instructions exécutées).
5. Les contrôles émis supposent un moteur conforme à la norme WebAssembly, et un hôte qui donne chaque `i32` sous sa forme canonique (entre -2147483648 et 2147483647) : Endive 1.3.1 ne la contrôle pas, et un `Bool` reçu sous une autre forme peut passer le sas (constaté sur le banc d'essai). Un bogue du moteur, ou de l'hôte, n'est pas vu par le compilateur.
6. L'hôte ne doit pas croire un module sur parole : avant de se servir d'un texte rendu, il doit vérifier que sa zone est dans la mémoire, et qu'il est de l'UTF-8 bien formé sans NUL (le banc d'essai le fait, et refuse un module écrit à la main qui rend une zone hors de la mémoire).
7. Les pages, les dépendances, le gardien et le badge ne sont pas encore pris en charge. Les routes ne le sont qu'en partie (étape 2 de WebAssembly) : un calcul sur des entiers, des `Bool` et des textes reçus, sans HTTP, sans base, sans utilisateur.

## Base de confiance

Ce sur quoi on s'appuie sans l'avoir écrit ni vérifié :

- le JDK (Java 17) qui exécute le compilateur, et la machine qui compile ;
- le compilateur lui-même : ses tests cherchent à le casser, ils ne prouvent pas qu'il est juste ;
- le moteur WebAssembly qui valide, charge et exécute `module.wasm` : sur le banc d'essai et dans l'hôte minimal, Endive 1.3.1 (deux jar de Maven Central, en Java), avec le même JDK ; un autre moteur n'a pas été essayé ;
- le programme qui charge le module et l'appelle, et son hébergement : ce qu'il donne au module et ce qu'il fait du résultat.
