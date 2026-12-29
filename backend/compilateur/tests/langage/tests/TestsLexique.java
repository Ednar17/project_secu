package langage.tests;

import java.util.ArrayList;
import java.util.List;

import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.lexique.AnalyseurLexical;
import langage.lexique.Jeton;
import langage.lexique.Jeton.Genre;
import langage.lexique.MotCle;

/** Tests de l'analyse lexicale. */
public final class TestsLexique {

    private static final String ATTRIBUES =
            "0 oo 2 6 4 7 1 1 1 k 1 b1 1 12 2 1e 2 3 1 1j 8 r 4 6 b 7i 1 1o 2 2t e 1n 2 1d 2 f 1 s 2 1 1 b 5 v 1 2 5 6l 1 "
            + "8 2 2 2 m 1 7 1 1 3 4 2 9 2 2 2 4 8 1 4 2 1 5 2 p 2 3 1 6 4 2 2 m 1 7 1 2 1 2 1 2 2 1 1 5 4 2 2 3 3 1 7 4 1 "
            + "1 7 h a 3 1 9 1 3 1 m 1 7 1 2 1 5 2 a 1 3 1 3 2 1 f 4 2 c 7 7 1 3 1 8 2 2 2 m 1 7 1 2 1 5 2 9 2 2 2 3 7 3 4 "
            + "2 1 5 2 i a 2 1 6 3 3 1 4 3 2 1 1 1 2 3 2 3 3 3 c 4 5 3 3 1 4 2 1 6 1 e l 5 d 1 3 1 n 1 g 2 9 1 3 1 4 7 2 1 "
            + "3 2 1 2 4 2 a 7 m 1 3 1 n 1 a 1 5 2 9 1 3 1 4 7 2 6 2 1 4 2 a 1 3 c d 1 3 1 1f 1 3 1 6 4 g 2 q 1 3 1 i 3 o 1 "
            + "9 1 1 2 7 3 1 4 6 1 1 1 8 6 a 2 3 c 1m 4 t 11 2 1 1 1 5 1 o 1 1 1 n 2 5 1 1 1 7 1 a 2 4 w 20 1 10 4 13 1 10 "
            + "1 f 1 d 11 5i 1 1 5 1 2 ah 1 4 2 7 1 1 1 4 2 15 1 4 2 x 1 4 2 7 1 1 1 4 2 f 1 1l 1 4 2 1v 2 w 3 q 6 2e 2 6 2 "
            + "il 3 2h 7 m 9 o 9 k c d 1 3 1 2 c 2m 2 a 6 a 6 q 6 2h 7 17 5 1y a v 1 c 4 c 4 1 3 16 2 5 b 18 4 q 6 b 3 1q 2 "
            + "1t 1 t 2 b 6 a 6 e 2 v 1d 25 1 4m 8 1o 3 f 3 1q 5 17 2 b 8 17 5 eu 2 6 2 12 2 6 2 8 1 1 1 1 1 1 1 v 2 1h 1 f "
            + "1 e 2 6 1 j 2 3 1 9 1 2t 1 c 2 r 1 d 3 x f x f 3w 4 ii m b l 1ec 2 w 1 9p 5 19 1 1 5 1 2 1k 7 2 e o 9 7 1 7 "
            + "1 7 1 7 1 7 1 7 1 7 1 7 1 3i y q 1 2h c 5y q 28 1 2e 2 2v 5 17 1 2m 1 2e 9 1c 1 mlp 3 1j 9 9o k 54 8 5q 2 2 "
            + "1 1 1 8 l 1n 3 a 6 1k 8 1y 8 c 6 38 b u 3 26 1 b 4 x 1 1j 9 e 2 a 2 2v o s a 6 2 6 2 6 9 7 1 7 1 1o 4 3i 2 a "
            + "6 8mc c n 4 1d 4 6su 2 2y 12 7 c 5 5 q 1 5 1 1 1 2 1 2 1 3h g cd 2 1i 7 1 w 16 6 1f 1 j 1 4 4 5 1 3r 2 1 1 "
            + "5a 3 6 2 6 2 6 2 3 3 7 1 7 a 5 2 c 1 q 1 j 1 2 1 f 2 e y 3f 5 3 4 19 3 2g 1 d 3 1 1b 1a 3m t 3 1d f s 4 10 9 "
            + "u 5 17 5 u 1 11 4 e 16 4e 2 a 6 10 4 10 4 14 8 1g b c 1 f 1 7 1 2 1 b 1 f 1 7 1 2 3 1g c 8n 9 m a 8 o 6 1 16 "
            + "1 9 1x 6 2 1 1 18 1 2 3 1 2 n 1 20 8 9 1c j 1 2 5 x 3 r 5 1 1s 1k 4 k 2 1e 1 2 5 8 1 3 1 t 2 3 4 a 7 9 7 1s "
            + "w 13 4 c 9 1i 3 t 2 r 5 q 7 4 c 7 28 21 1j 1f d 1f 7 1a 8 a 6 12 3 t 8 2 5s v 1 16 1 3 2 2 g 3 1j 18 8 16 m "
            + "q 12 s k n 9 26 4 10 9 1w a 1 2 p 7 a 6 1h 1 i 8 13 9 2o 1 k b i 1 1b 1q 7 1 1 1 4 1 f 1 b 6 1n 5 a 6 4 1 8 "
            + "2 2 2 m 1 7 1 2 1 5 1 a 2 2 2 3 2 1 6 1 5 7 2 7 3 5 b a 1 1 2 1 1 12 1 a 1 1 2 1 1 4 1 a 1 2 8 2 t 2k 1 5 u "
            + "20 8 a 4m 1i 2 12 y 1x b a 6 d j 1m 6 a 6 k s r 2 f 4 n 55 1o 2s 2b c 8 2 1 2 8 1 2 1 u 1 2 2 c 9 a 1y 8 2 "
            + "1a 2 b r 20 8 2b d 21 7 a 52 y e a 6 9 1 19 1 e a t 3 w 2 m 1 e 21 7 1 2 1 18 3 1 1 2 1 9 8 a 6 6 1 2 1 11 1 "
            + "2 1 6 7 a 8m p 7 h 1 15 3 t 2d 1 f 1e d pn 2u 33 1 5 b 5g 218 2r d uu a 32z 5 g7 5a1 1m 1c6 ft 7 v 1 a 4 29 "
            + "1 a 6 u 2 6 a 1y a a 1 7 1 l 5 j c0 1m 5i 2j 2t 23 4 1l 7 h 1s 5 b 2 e 4qg 8 ye 15 a 6w7 4 1 7 1 2 1 83 f 1 "
            + "t 3 2 1 e 4 8 b0 1s4 2z 5 d 3 9 7 a 2 8 318 6y 6 c4 24 1a 2 n 9 38 1o 6u a 13 2 5e l 1y 3e k c k c 2f 9 p 3r "
            + "2d 1 1z 1 2 2 1 2 2 2 4 1 c 1 1 1 7 1 1t 1 4 2 8 1 7 1 s 1 4 1 5 1 1 3 7 1 9g 2 84 2 ji f 5 1 f uo v 6 6 5x "
            + "7 1 h 2 7 1 2 1 5 5 1q x 1 34 19 3 e 2 a 4 2 8w v h 1m 5 1 cw 16 5y 17 4 1 dc 7 1 4 1 2 1 f 1 5h 2 g 15 24 4 "
            + "a 4 2 lt 1w 24 1p 5e 4 1 r 1 2 1 1 2 1 1 a 1 4 1 1 1 1 6 1 4 1 1 1 1 1 1 3 1 2 1 1 2 1 1 1 1 1 1 1 1 1 1 2 1 "
            + "1 2 4 1 7 1 4 1 4 1 1 1 a 1 h 5 3 1 5 1 h 1g 2 7i 18 4 2s c f 2 f 1 f 1 11 a 4u 1k t d 18 4 9 7 2 e 6 4a rc "
            + "4 h 3 d 3 3b 4 2n 6 c 4 1 f c 4 1k 8 a 6 14 8 u 2 c 4 2 1q 9g c e 2 d 3 a 5 1k 7 f 2 b 6 9 7 43 1 2u sm wyo "
            + "w 37e 6 66 2 4g2 e 5rl f ha 1wi f2 15u 3t7 5 38g f975 1 u 2o 3k 6o 1e6o 1eke 2 1eke";

    private static java.util.BitSet attribues() {
        java.util.BitSet connus = new java.util.BitSet();
        int point = 0;
        boolean dedans = false;
        for (String ecart : ATTRIBUES.split(" ")) {
            int fin = point + Integer.parseInt(ecart, 36);
            connus.set(point, fin, dedans);
            point = fin;
            dedans = !dedans;
        }
        return connus;
    }

    /** Vrai si ce caractère, seul dans un commentaire, est refusé par L007. */
    private static boolean refuse(int point) {
        langage.diagnostic.Journal j = new langage.diagnostic.Journal();
        langage.lexique.CaracteresInterdits.verifier("x.lg", new StringBuilder("// a").appendCodePoint(point).append("b\n").toString(), j);
        return j.nbErreurs() == 1;
    }

    /**
     * Cet essai, lui, compare la table au JDK qui le joue, sur les caractères connus à la date de la table : s'il
     * échoue, Unicode ou le JDK a changé d'avis sur l'un d'eux, et la table est à relire (et non l'essai à taire). Un
     * JDK plus ancien n'en connaît pas certains : il n'a pas d'avis sur eux.
     */
    public void testLaTableDesCaracteresRefusesEstCelleDuJdk() {
        java.util.BitSet connus = attribues();
        Verif.egal(294579, connus.cardinality(), "les caractères attribués d'Unicode 16.0, moitiés de paire et zones privées comprises");
        java.util.Set<Integer> liste = java.util.Set.of(0x115F, 0x1160, 0x3164, 0xFFA0, 0x034F, 0x2800);
        List<String> ecarts = new ArrayList<>();
        for (int c = 0; c <= 0x10FFFF; c++) {
            int genre = Character.getType(c);
            if (!connus.get(c)) {
                if (refuse(c)) {
                    ecarts.add(String.format("U+%04X refusé, non attribué", c));
                }
                continue;
            }
            if (genre == Character.UNASSIGNED) {
                continue;
            }
            boolean attendu = liste.contains(c) || c != '\t' && c != '\n' && (genre == Character.CONTROL || genre == Character.FORMAT
                    || genre == Character.LINE_SEPARATOR || genre == Character.PARAGRAPH_SEPARATOR || genre == Character.SURROGATE);
            if (refuse(c) != attendu) {
                ecarts.add(String.format("U+%04X", c));
            }
        }
        Verif.egal(List.of(), ecarts, "la table figée et le JDK " + System.getProperty("java.version"));
        // Le JDK 17 (Unicode 13) et le JDK 25 n'ont pas le même avis : refusé partout.
        for (int c : new int[] {0x0890, 0x0891, 0x13439, 0x1343F}) {
            Verif.vrai(refuse(c), String.format("U+%04X", c));
        }
    }

    /**
     *  les remplisseurs qui se dessinent vides, refusés dans un commentaire comme ailleurs ; leurs voisins, non.
     */
    public void testLesRemplisseursVidesSontRefuses() {
        for (int c : new int[] {0x115F, 0x1160, 0x3164, 0xFFA0, 0x034F, 0x2800}) {
            Resultat r = Outils.compiler(Outils.notes() + "// un" + Character.toString(c) + "mot\n");
            Verif.egal(List.of("L007@54"), Outils.codes(r), String.format("U+%04X dans un commentaire", c));
            Verif.contient(r.erreurs().get(0).message(), String.format("U+%04X (remplisseur : il se dessine vide)", c), "le message");
            r = Outils.compiler(Outils.notes().replace("table Note {", "table No" + Character.toString(c) + "te {"));
            Verif.vrai(!r.reussie() && r.erreurs().stream().allMatch(d -> d.code().equals("L007")), String.format("U+%04X dans un nom", c));
        }
        // Un texte ordinaire dans un commentaire reste permis : accents en un ou deux caractères, arabe, chinois, hangul, braille.
        Outils.accepte(Outils.notes() + "// d\u00e9j\u00e0, e\u0301, \u0645\u0631\u062d\u0628\u0627, \u4f60\u597d, \ud55c\uae00, \u1100\u1161, "
                + "\u2801, \u3163\u3165, \u2764\ufe0f\n");
    }

    /** Tous les jetons d'un texte, FIN compris. Borné pour qu'un bogue ne boucle pas. */
    private static List<Jeton> jetons(String texte) {
        AnalyseurLexical lexer = new AnalyseurLexical(texte);
        List<Jeton> liste = new ArrayList<>();
        for (int k = 0; k <= texte.length() + 1; k++) {
            Jeton j = lexer.suivant();
            liste.add(j);
            if (j.genre() == Genre.FIN) {
                return liste;
            }
        }
        throw new AssertionError("le lexer n'atteint pas la fin du texte");
    }

    private static String genres(String texte) {
        StringBuilder sb = new StringBuilder();
        for (Jeton j : jetons(texte)) {
            sb.append(j.genre()).append(' ');
        }
        return sb.toString().trim();
    }

    public void testJetonsDUneTable() {
        Verif.egal("MOT_CLE IDENT ACCOLADE_OUVRANTE IDENT DEUX_POINTS IDENT INFERIEUR ENTIER POINT_POINT ENTIER "
                + "SUPERIEUR MOT_CLE ACCOLADE_FERMANTE FIN",
                genres("table Note { title: Text<1..200> personal }"), "suite de jetons");
    }

    public void testOperateurs() {
        Verif.egal("IDENT EGAL_EGAL MOT_CLE MOT_CLE IDENT DIFFERENT IDENT POINT IDENT EGAL MOINS VIRGULE "
                + "PARENTHESE_OUVRANTE PARENTHESE_FERMANTE FIN",
                genres("a == me or b != c.d = - , ( )"), "opérateurs");
    }

    public void testLesDixNeufMotsClesDeLEtape() {
        String[] attendus = {"table", "type", "extend", "access", "read", "write", "delete", "when", "or", "and",
            "not", "exists", "me", "this", "never", "always", "true", "false", "personal"};
        for (String mot : attendus) {
            MotCle m = MotCle.chercher(mot);
            Verif.vrai(m != null && !m.futur, "mot-clé absent de la table : " + mot);
            Verif.egal(Genre.MOT_CLE, jetons(mot).get(0).genre(), "le lexer doit rendre un mot-clé pour " + mot);
        }
    }

    public void testMotsReservesPourPlusTard() {
        for (String mot : new String[] {"page", "use", "guard", "unsafe", "limits"}) {
            MotCle m = MotCle.chercher(mot);
            Verif.vrai(m != null && m.futur, "mot réservé absent : " + mot);
        }
        // `badge` en est sorti, c'est le bloc du badge (TestsBadge).
        MotCle badge = MotCle.chercher("badge");
        Verif.vrai(badge != null && !badge.futur, "badge est un mot-clé d'aujourd'hui");
    }

    public void testLaCasseCompte() {
        Verif.egal(Genre.IDENT, jetons("Table").get(0).genre(), "Table (majuscule) est un nom, pas un mot-clé");
    }

    public void testEntierAvecSoulignes() {
        Jeton j = jetons("20_000").get(0);
        Verif.egal(Genre.ENTIER, j.genre(), "genre");
        Verif.egal(20000L, j.valeur(), "valeur");
    }

    public void testEntiersMalFormes() {
        for (String texte : new String[] {"12abc", "1__2", "1_", "9_x"}) {
            Jeton j = jetons(texte).get(0);
            Verif.egal(Genre.ERREUR, j.genre(), "doit être refusé : " + texte);
            Verif.egal(Codes.ENTIER_INVALIDE, j.code(), "code pour " + texte);
            Verif.egal(2, jetons(texte).size(), "une seule erreur puis FIN pour " + texte);
        }
    }

    public void testEntierALaLimite() {
        String max = "9".repeat(Limites.LONGUEUR_MAX_LITTERAL);
        Verif.egal(Genre.ENTIER, jetons(max).get(0).genre(), "18 chiffres acceptés");
        Verif.egal(999_999_999_999_999_999L, jetons(max).get(0).valeur(), "valeur sans débordement");
        Jeton trop = jetons(max + "9").get(0);
        Verif.egal(Codes.ENTIER_INVALIDE, trop.code(), "19 chiffres refusés");
    }

    public void testIdentifiantALaLimite() {
        String max = "a".repeat(Limites.LONGUEUR_MAX_IDENTIFIANT);
        Verif.egal(Genre.IDENT, jetons(max).get(0).genre(), "63 caractères acceptés");
        Jeton trop = jetons(max + "a").get(0);
        Verif.egal(Genre.ERREUR, trop.genre(), "64 caractères refusés");
        Verif.egal(Codes.IDENTIFIANT_TROP_LONG, trop.code(), "code");
    }

    public void testIdentifiantGeantNEstPasCopie() {
        Jeton j = jetons("a".repeat(500_000)).get(0);
        Verif.egal(Codes.IDENTIFIANT_TROP_LONG, j.code(), "code");
        Verif.vrai(j.texte().length() < 200, "le message ne contient pas le nom géant");
    }

    public void testCaracteresInattendus() {
        for (String texte : new String[] {"\"", "'", ";", "/", "*", "#", "!", "\u0000", "é", "😀", "`",
            "\f", " ", "$", "["}) {
            List<Jeton> liste = jetons(texte);
            Verif.egal(Genre.ERREUR, liste.get(0).genre(), "doit être refusé : U+" + Integer.toHexString(texte.charAt(0)));
            Verif.egal(Codes.CARACTERE_INATTENDU, liste.get(0).code(), "code");
            Verif.egal(2, liste.size(), "un seul jeton d'erreur par caractère (paire de substitution comprise)");
        }
    }

    public void testCommentaires() {
        Verif.egal("IDENT IDENT FIN", genres("a // table \" ; é 😀\nb // fin sans saut de ligne"), "commentaires ignorés");
        Verif.egal("ERREUR ERREUR IDENT ERREUR ERREUR FIN", genres("/* a */"), "pas de commentaire par blocs");
    }

    public void testPositions() {
        List<Jeton> liste = jetons("table A {\r\n  id: Id\n\tx\n}");
        Verif.egal("1:1", liste.get(0).ligne() + ":" + liste.get(0).colonne(), "table");
        Verif.egal("1:9", liste.get(2).ligne() + ":" + liste.get(2).colonne(), "{");
        Verif.egal("2:3", liste.get(3).ligne() + ":" + liste.get(3).colonne(), "id (après CRLF)");
        Verif.egal("3:2", liste.get(6).ligne() + ":" + liste.get(6).colonne(), "x (après tabulation)");
        Verif.egal("4:1", liste.get(7).ligne() + ":" + liste.get(7).colonne(), "}");
    }

    public void testTexteVideEtFinRepetee() {
        AnalyseurLexical lexer = new AnalyseurLexical("");
        Verif.egal(Genre.FIN, lexer.suivant().genre(), "FIN sur texte vide");
        Verif.egal(Genre.FIN, lexer.suivant().genre(), "FIN encore après FIN");
    }
}
