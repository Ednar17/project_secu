package langage.lexique;

import langage.Annulation;
import langage.Limites;
import langage.diagnostic.Codes;
import langage.lexique.Jeton.Genre;

/**
 * Analyse lexicale, écrite à la main. Le lexer est paresseux : il rend un jeton
 * à chaque appel de suivant(), il ne garde donc pas le fichier entier en jetons.
 *
 * Règles :
 *  - blancs : espace, tabulation, retour chariot, saut de ligne ;
 *  - commentaires : // jusqu'à la fin de la ligne (pas de commentaire par blocs) ;
 *  - identifiants : [A-Za-z_][A-Za-z0-9_]*, en ASCII seulement, 63 caractères au plus ;
 *  - entiers : chiffres, avec des soulignés entre les chiffres (20_000) ;
 *  - le chemin d'une route (`/suivant`, `/api/v1`) : lu seulement quand l'analyseur syntaxique l'a permis
 *    (cheminPermis), juste après `route` et après la méthode ; ailleurs `/` reste un caractère inattendu, et `//`
 *    un commentaire partout ;
 *  - tout autre caractère donne un jeton ERREUR (jamais une exception).
 */
public final class AnalyseurLexical {

    private final String texte;
    private final int fin;
    private int i;
    private int ligne = 1;
    private int colonne = 1;
    /** Vrai pour le seul prochain jeton : un `/` y commence un chemin de route. */
    private boolean cheminPermis;

    public AnalyseurLexical(String texte) {
        this.texte = texte;
        this.fin = texte.length();
    }

    /**
     * Le prochain jeton (et lui seul) peut être un chemin de route. L'analyseur syntaxique l'appelle
     * juste avant de lire le jeton qui suit `route`, puis celui qui suit la méthode.
     */
    public void cheminPermis() {
        cheminPermis = true;
    }

    /** Le jeton suivant ; après la fin du texte, rend FIN indéfiniment. */
    public Jeton suivant() {
        Annulation.verifier(); // mode lot : un fichier hors délai s'arrête ici
        sauterBlancsEtCommentaires();
        boolean chemin = cheminPermis;
        cheminPermis = false;
        int l = ligne;
        int c = colonne;
        if (i >= fin) {
            return Jeton.simple(Genre.FIN, "", l, c);
        }
        char ch = texte.charAt(i);
        if (chemin && ch == '/') {
            // Un `/` suivi d'un autre `/` a déjà été sauté comme commentaire : ici le chemin commence.
            return chemin(l, c);
        }
        if (estDebutDeNom(ch)) {
            return nom(l, c);
        }
        if (estChiffre(ch)) {
            return nombre(l, c);
        }
        switch (ch) {
            case '{':
                avancer();
                return Jeton.simple(Genre.ACCOLADE_OUVRANTE, "{", l, c);
            case '}':
                avancer();
                return Jeton.simple(Genre.ACCOLADE_FERMANTE, "}", l, c);
            case '(':
                avancer();
                return Jeton.simple(Genre.PARENTHESE_OUVRANTE, "(", l, c);
            case ')':
                avancer();
                return Jeton.simple(Genre.PARENTHESE_FERMANTE, ")", l, c);
            case '<':
                avancer();
                // `<=` : aucun conflit avec un type borné, où `<` est suivi d'une borne.
                if (i < fin && texte.charAt(i) == '=') {
                    avancer();
                    return Jeton.simple(Genre.INFERIEUR_EGAL, "<=", l, c);
                }
                return Jeton.simple(Genre.INFERIEUR, "<", l, c);
            case '>':
                avancer();
                // `>=` : aucun texte valide n'écrit `=` juste après le `>` qui ferme un type.
                if (i < fin && texte.charAt(i) == '=') {
                    avancer();
                    return Jeton.simple(Genre.SUPERIEUR_EGAL, ">=", l, c);
                }
                return Jeton.simple(Genre.SUPERIEUR, ">", l, c);
            case ':':
                avancer();
                return Jeton.simple(Genre.DEUX_POINTS, ":", l, c);
            case ',':
                avancer();
                return Jeton.simple(Genre.VIRGULE, ",", l, c);
            case '-':
                avancer();
                // `->` : aucun conflit avec une borne, où `-` est suivi d'un chiffre.
                if (i < fin && texte.charAt(i) == '>') {
                    avancer();
                    return Jeton.simple(Genre.FLECHE, "->", l, c);
                }
                return Jeton.simple(Genre.MOINS, "-", l, c);
            case '+':
                avancer();
                return Jeton.simple(Genre.PLUS, "+", l, c);
            case '.':
                avancer();
                if (i < fin && texte.charAt(i) == '.') {
                    avancer();
                    return Jeton.simple(Genre.POINT_POINT, "..", l, c);
                }
                return Jeton.simple(Genre.POINT, ".", l, c);
            case '=':
                avancer();
                if (i < fin && texte.charAt(i) == '=') {
                    avancer();
                    return Jeton.simple(Genre.EGAL_EGAL, "==", l, c);
                }
                return Jeton.simple(Genre.EGAL, "=", l, c);
            case '!':
                if (i + 1 < fin && texte.charAt(i + 1) == '=') {
                    avancer();
                    avancer();
                    return Jeton.simple(Genre.DIFFERENT, "!=", l, c);
                }
                break;
            default:
                break;
        }
        return caractereInattendu(l, c);
    }

    private void sauterBlancsEtCommentaires() {
        while (i < fin) {
            char ch = texte.charAt(i);
            if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') {
                avancer();
            } else if (ch == '/' && i + 1 < fin && texte.charAt(i + 1) == '/') {
                while (i < fin && texte.charAt(i) != '\n') {
                    avancer();
                }
            } else {
                return;
            }
        }
    }

    private Jeton nom(int l, int c) {
        int debut = i;
        while (i < fin && estSuiteDeNom(texte.charAt(i))) {
            avancer();
        }
        int longueur = i - debut;
        if (longueur > Limites.LONGUEUR_MAX_IDENTIFIANT) {
            // On ne copie pas le nom : il peut faire un mégaoctet.
            return Jeton.erreur(Codes.IDENTIFIANT_TROP_LONG,
                    "Ce nom fait " + longueur + " caractères ; le maximum est "
                            + Limites.LONGUEUR_MAX_IDENTIFIANT + ". Raccourcis-le.",
                    l, c);
        }
        String mot = texte.substring(debut, i);
        MotCle motCle = MotCle.chercher(mot);
        if (motCle != null) {
            return Jeton.motCle(motCle, l, c);
        }
        return Jeton.simple(Genre.IDENT, mot, l, c);
    }

    private Jeton nombre(int l, int c) {
        int debut = i;
        // On avale aussi les lettres collées (12abc) pour en faire une seule erreur.
        while (i < fin && estSuiteDeNom(texte.charAt(i))) {
            avancer();
        }
        // La borne compte les chiffres, pas les soulignés : 999_999_999_999_999_999 passe
        // comme 999999999999999999. On compte sans copier (le texte peut faire un mégaoctet).
        int nbChiffres = 0;
        for (int k = debut; k < i; k++) {
            if (estChiffre(texte.charAt(k))) {
                nbChiffres++;
            }
        }
        int longueur = i - debut;
        if (nbChiffres > Limites.LONGUEUR_MAX_LITTERAL || longueur > 2 * Limites.LONGUEUR_MAX_LITTERAL) {
            return Jeton.erreur(Codes.ENTIER_INVALIDE,
                    "Ce nombre a " + nbChiffres + " chiffres (" + longueur + " caractères) ; le maximum est "
                            + Limites.LONGUEUR_MAX_LITTERAL + " chiffres.",
                    l, c);
        }
        String brut = texte.substring(debut, i);
        StringBuilder chiffres = new StringBuilder();
        char precedent = '0';
        for (int k = 0; k < brut.length(); k++) {
            char ch = brut.charAt(k);
            if (estChiffre(ch)) {
                chiffres.append(ch);
            } else if (ch == '_' && precedent != '_' && k + 1 < brut.length()) {
                // souligné accepté seulement entre deux chiffres ; le suivant est vérifié au tour d'après
            } else {
                return Jeton.erreur(Codes.ENTIER_INVALIDE,
                        "`" + brut + "` n'est pas un nombre entier. Écris des chiffres, "
                                + "avec au besoin un souligné entre deux chiffres (20_000).",
                        l, c);
            }
            precedent = ch;
        }
        // 18 chiffres au plus : la valeur tient toujours dans un long.
        return Jeton.entier(brut, Long.parseLong(chiffres.toString()), l, c);
    }

    /**
     * Le chemin d'une route : `/` segment { `/` segment }, chaque segment fait de lettres ASCII, de chiffres, de `_`
     * et de `-`, 100 caractères au plus. Un `-` suivi de `>` n'en fait pas partie : c'est la flèche. On ne copie le
     * chemin qu'une fois sa longueur vérifiée, et jamais dans un message.
     *
     * le dernier segment peut être un paramètre de chemin, `:` suivi d'un nom (`/notes/:id`), un seul, après au moins
     * un segment fixe ; tout autre emploi de `:` reste refusé (X001). Le jeton le garde tel quel ; l'analyseur
     * syntaxique ne l'admet que dans une route `DELETE`.
     */
    private Jeton chemin(int l, int c) {
        int debut = i;
        boolean parametre = false;
        while (true) {
            avancer(); // le `/`
            int debutSegment = i;
            while (i < fin && estCaractereDeChemin(texte.charAt(i))
                    && !(texte.charAt(i) == '-' && i + 1 < fin && texte.charAt(i + 1) == '>')) {
                avancer();
            }
            if (i == debutSegment) {
                if (i < fin && texte.charAt(i) == ':') {
                    if (i == debut + 1) {
                        return Jeton.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, "Les paramètres de chemin (`/notes/:id`) "
                                + "ne sont pris en charge qu'après au moins un segment fixe : écris par exemple "
                                + "`/notes/:id`.", l, c);
                    }
                    if (parametre) {
                        return Jeton.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, "Un chemin a un seul paramètre (`:nom`) dans "
                                + "cette étape.", l, c);
                    }
                    parametre = true;
                    avancer(); // le `:`
                    if (i >= fin || !estDebutDeNom(texte.charAt(i))) {
                        return Jeton.erreur(Codes.SYNTAXE, "Chemin de route mal formé : après `:` vient le nom du "
                                + "paramètre (une lettre ASCII ou `_`, puis des lettres, des chiffres ou `_`), par "
                                + "exemple `/notes/:id`.", l, c);
                    }
                    while (i < fin && (estDebutDeNom(texte.charAt(i)) || estChiffre(texte.charAt(i)))) {
                        avancer();
                    }
                    if (i < fin && texte.charAt(i) == '/') {
                        continue; // un segment de plus ; l'analyseur syntaxique ne l'admet que dans un `GET`
                    }
                    if (i < fin && (texte.charAt(i) == ':' || estCaractereDeChemin(texte.charAt(i))
                            && !(texte.charAt(i) == '-' && i + 1 < fin && texte.charAt(i + 1) == '>'))) {
                        return Jeton.erreur(Codes.SYNTAXE, "Chemin de route mal formé : le nom d'un paramètre de chemin "
                                + "est fait de lettres ASCII, de chiffres et de `_`, et rien ne s'y colle.", l, c);
                    }
                    break;
                }
                return Jeton.erreur(Codes.SYNTAXE, "Chemin de route mal formé : après chaque `/` vient un segment "
                        + "de lettres ASCII, de chiffres, de `_` ou de `-` (par exemple `/notes` ou `/api/v1`). Un "
                        + "chemin ne finit pas par `/`, et `/` seul n'est pas encore permis.", l, c);
            }
            if (texte.charAt(i - 1) == '-') {
                return Jeton.erreur(Codes.SYNTAXE, "Chemin de route mal formé : un segment ne finit pas par `-`. "
                        + "`/admin-->` se lirait `/admin-` suivi de la flèche, une autre route que `/admin` ; écris "
                        + "`/admin ->`, ou finis le segment par une lettre, un chiffre ou `_`.", l, c);
            }
            if (i >= fin || texte.charAt(i) != '/') {
                break;
            }
            if (i + 1 < fin && texte.charAt(i + 1) == '/') {
                return Jeton.erreur(Codes.SYNTAXE, "`//` collé à un chemin : un chemin ne contient pas `//`, et un "
                        + "commentaire écrit après le chemin s'en sépare par un blanc.", l, c);
            }
        }
        int longueur = i - debut;
        if (longueur > Limites.LONGUEUR_MAX_CHEMIN) {
            return Jeton.erreur(Codes.IDENTIFIANT_TROP_LONG, "Ce chemin fait " + longueur + " caractères ; le maximum "
                    + "est " + Limites.LONGUEUR_MAX_CHEMIN + ". Raccourcis-le.", l, c);
        }
        return Jeton.simple(Genre.CHEMIN, texte.substring(debut, i), l, c);
    }

    private Jeton caractereInattendu(int l, int c) {
        int point = texte.codePointAt(i);
        avancer();
        if (Character.isSupplementaryCodePoint(point) && i < fin) {
            avancer();
        }
        String vu;
        if (point > 0x20 && point < 0x7F && point != '`') {
            vu = "`" + (char) point + "`";
        } else {
            vu = String.format("U+%04X", point);
        }
        String aide = "";
        if (point == '"' || point == '\'') {
            aide = " Les chaînes de texte ne sont pas encore prises en charge.";
        } else if (point > 0x7F) {
            aide = " Hors des commentaires, seuls les caractères ASCII sont acceptés.";
        }
        return Jeton.erreur(Codes.CARACTERE_INATTENDU,
                "Caractère inattendu : " + vu + ". Retire-le." + aide, l, c);
    }

    /** Avance d'un caractère en tenant ligne et colonne à jour. */
    private void avancer() {
        if (texte.charAt(i) == '\n') {
            ligne++;
            colonne = 1;
        } else {
            colonne++;
        }
        i++;
    }

    private static boolean estChiffre(char ch) {
        return ch >= '0' && ch <= '9';
    }

    private static boolean estDebutDeNom(char ch) {
        return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || ch == '_';
    }

    private static boolean estSuiteDeNom(char ch) {
        return estDebutDeNom(ch) || estChiffre(ch);
    }

    private static boolean estCaractereDeChemin(char ch) {
        return estSuiteDeNom(ch) || ch == '-';
    }
}
