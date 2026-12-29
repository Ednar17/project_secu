package langage.tests;

import java.util.ArrayList;
import java.util.List;

import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;
import langage.diagnostic.Journal;
import langage.lexique.AnalyseurLexical;
import langage.lexique.Jeton;
import langage.lexique.Jeton.Genre;
import langage.lexique.MotCle;
import langage.syntaxe.Afficheur;
import langage.syntaxe.AnalyseurSyntaxique;
import langage.syntaxe.Arbre.DeclRoute;
import langage.syntaxe.Arbre.Programme;

/** La génération du module est éprouvée dans TestsWasm. */
public final class TestsRoutes {

    static final String SUIVANT = "route GET /suivant (n: Int<0..1000>) -> Int {\n  return n + 1\n}\n";

    /** Une route seule, acceptée : aucune erreur, le module, son listing et le rapport ; pas de schéma. */
    static Resultat accepteRoute(String texte) {
        Resultat r = Outils.compiler(texte);
        Verif.vrai(r.erreurs().isEmpty(), "aucune erreur attendue, obtenu : " + r.erreurs() + "\npour :\n" + texte);
        Verif.vrai(r.reussie() && r.moduleWasm() != null && r.moduleWat() != null && r.rapport() != null,
                "module, listing et rapport sont produits");
        return r;
    }

    // ------------------------------------------------------------------ lexique (2.2, point 2)

    private static List<Jeton> jetons(AnalyseurLexical lexer, int max) {
        List<Jeton> liste = new ArrayList<>();
        for (int k = 0; k < max; k++) {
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
        for (Jeton j : jetons(new AnalyseurLexical(texte), texte.length() + 2)) {
            sb.append(j.genre()).append(' ');
        }
        return sb.toString().trim();
    }

    /** Le premier jeton d'un texte lu là où un chemin est permis (après `route` ou la méthode). */
    private static Jeton cheminPermis(String texte) {
        AnalyseurLexical lexer = new AnalyseurLexical(texte);
        lexer.cheminPermis();
        return lexer.suivant();
    }

    public void testPlusEtFlecheSontDesJetons() {
        Verif.egal("IDENT PLUS IDENT FLECHE IDENT FIN", genres("a + b -> c"), "`+` et `->`");
        Verif.egal("IDENT PLUS PLUS ENTIER FIN", genres("a++1"), "`+` collés : deux jetons");
        // Dans une borne, `-` est suivi d'un chiffre : aucun conflit avec `->`.
        Verif.egal("IDENT INFERIEUR MOINS ENTIER POINT_POINT ENTIER SUPERIEUR FIN", genres("Int<-5..5>"), "borne négative");
        Verif.egal("MOINS SUPERIEUR FIN", genres("- >"), "`- >` séparés ne font pas une flèche");
        Verif.egal("IDENT FLECHE SUPERIEUR FIN", genres("a->>"), "`->` puis `>`");
        // `<=` et `>=` sont un seul jeton ; séparés par un blanc, deux.
        Verif.egal("IDENT INFERIEUR_EGAL IDENT SUPERIEUR_EGAL IDENT FIN", genres("a <= b >= c"), "`<=` et `>=`");
        Verif.egal("IDENT INFERIEUR EGAL IDENT SUPERIEUR EGAL_EGAL IDENT FIN", genres("a< =b> ==c"), "séparés : deux jetons");
        Verif.egal("IDENT EGAL_EGAL IDENT DIFFERENT IDENT MOINS ENTIER FIN", genres("a==b!=c-1"), "collés");
        Verif.egal("IDENT INFERIEUR MOINS ENTIER POINT_POINT ENTIER SUPERIEUR FIN", genres("Int<-1..2>"),
                "un type borné reste lu comme avant");
    }

    public void testLeCheminNEstLuQuApresRouteEtLaMethode() {
        Jeton j = cheminPermis("/api/v1_x-y");
        Verif.egal(Genre.CHEMIN, j.genre(), "chemin permis : un seul jeton");
        Verif.egal("/api/v1_x-y", j.texte(), "le texte du chemin");
        // Ailleurs, `/` reste un caractère inattendu (L001).
        Jeton ailleurs = new AnalyseurLexical("/x").suivant();
        Verif.egal(Genre.ERREUR, ailleurs.genre(), "sans permission : erreur");
        Verif.egal(Codes.CARACTERE_INATTENDU, ailleurs.code(), "L001");
        // La permission ne vaut que pour le jeton suivant.
        AnalyseurLexical lexer = new AnalyseurLexical("/a /b");
        lexer.cheminPermis();
        Verif.egal(Genre.CHEMIN, lexer.suivant().genre(), "premier chemin");
        Verif.egal(Genre.ERREUR, lexer.suivant().genre(), "le second `/` n'est plus permis");
        // Le chemin s'arrête avant `(` et avant `->` ; un commentaire `//` est sauté avant lui.
        AnalyseurLexical l2 = new AnalyseurLexical("/suivant(n");
        l2.cheminPermis();
        Verif.egal("/suivant", l2.suivant().texte(), "arrêt avant `(`");
        AnalyseurLexical l3 = new AnalyseurLexical("/s->Int");
        l3.cheminPermis();
        Verif.egal("/s", l3.suivant().texte(), "arrêt avant `->`");
        Verif.egal(Genre.FLECHE, l3.suivant().genre(), "puis la flèche");
        Jeton apresCommentaire = cheminPermis("// commentaire\n/x");
        Verif.egal(Genre.CHEMIN, apresCommentaire.genre(), "`//` reste un commentaire, le chemin suit");
        Verif.egal(2, apresCommentaire.ligne(), "le chemin est à la ligne 2");
        Verif.egal(Genre.IDENT, cheminPermis("GET").genre(), "un mot reste un mot là où un chemin est permis");
    }

    public void testCheminsMalFormes() {
        String[][] cas = {
            {"/", Codes.SYNTAXE}, {"/a/", Codes.SYNTAXE}, {"/a//b", Codes.SYNTAXE}, {"/é", Codes.SYNTAXE},
            {"/a b", null}, {"/:id", Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            // un paramètre de chemin, seul, après un segment fixe ; rien ne se colle à son nom (pas forcément le dernier).
            {"/notes/:id", null}, {"/a/b/:_c1", null}, {"/notes/:", Codes.SYNTAXE}, {"/notes/:1", Codes.SYNTAXE},
            {"/notes/:id-x", Codes.SYNTAXE}, {"/notes/:id:x", Codes.SYNTAXE},
            {"/notes/:id/x", null}, {"/notes/:id/", Codes.SYNTAXE}, {"/a/:b//c", Codes.SYNTAXE}, {"/a/:b/:c", Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {"/" + "a".repeat(Limites.LONGUEUR_MAX_CHEMIN - 1), null},
            {"/" + "a".repeat(Limites.LONGUEUR_MAX_CHEMIN), Codes.IDENTIFIANT_TROP_LONG},
            // un segment ne finit pas par `-` ; `/admin-->` se lisait `/admin-` puis la flèche.
            {"/admin-", Codes.SYNTAXE}, {"/admin-->", Codes.SYNTAXE}, {"/a-/b", Codes.SYNTAXE}, {"/a/b-", Codes.SYNTAXE},
            {"/-", Codes.SYNTAXE}, {"/---", Codes.SYNTAXE}, {"/a-b", null}, {"/a--b", null}, {"/-a", null},
        };
        for (String[] c : cas) {
            Jeton j = cheminPermis(c[0]);
            if (c[1] == null) {
                Verif.egal(Genre.CHEMIN, j.genre(), "chemin accepté : " + c[0]);
            } else {
                Verif.egal(Genre.ERREUR, j.genre(), "chemin refusé : " + c[0]);
                Verif.egal(c[1], j.code(), "code pour " + c[0]);
            }
        }
    }

    public void testRouteEtReturnSontDesMotsReserves() {
        MotCle route = MotCle.chercher("route");
        MotCle ret = MotCle.chercher("return");
        Verif.vrai(route != null && !route.futur, "`route` est un mot-clé de l'étape (il sort de X001)");
        Verif.vrai(ret != null && !ret.futur, "`return` est un mot réservé");
        Verif.egal(List.of("P001@1"), Outils.codes(Outils.compiler("table return {\n id: Id\n}\n")), "`return` n'est pas un nom");
        // `route` refusé comme nom, puis relu comme le début d'une route (la reprise s'arrête sur lui) : deux P001.
        Outils.refuse("type route = Int\n", Codes.SYNTAXE, 1);
        // un nom qui ne diffère d'un mot-clé que par la casse est refusé (T002), en table comme en paramètre.
        Verif.egal(List.of("T002@1"), Outils.codes(Outils.compiler("table Return {\n id: Id\n" + Outils.FERME + "}\n")),
                "`Return` est un sosie de `return`");
        Verif.egal(List.of("T002@1"), Outils.codes(Outils.compiler("route GET /x (Route: Int) -> Int { return Route }\n")),
                "un paramètre sosie d'un mot-clé, sans seconde erreur dans le corps");
    }

    // ------------------------------------------------------------------ grammaire (2.2, point 3)

    private static Programme analyser(String texte, Journal journal) {
        return new AnalyseurSyntaxique("t.lg", texte, journal).analyser();
    }

    public void testArbreDeLaRouteEtSaFormeRelue() {
        Journal journal = new Journal();
        Programme p = analyser("route GET /somme (a: Int, b: Int<-5..5>) -> Int<0..9> {\n  return a + (b + 2) + 3\n}\n",
                journal);
        Verif.egal(List.of(), journal.tries(), "aucune erreur");
        DeclRoute r = (DeclRoute) p.declarations().get(0);
        Verif.egal("GET /somme", r.nom(), "le nom d'une route : sa méthode et son chemin");
        Verif.egal(2, r.parametres().size(), "deux paramètres");
        Verif.egal("route GET /somme (a: Int, b: Int<-5..5>) -> Int<0..9>", Afficheur.signature(r), "signature");
        Verif.egal("a + (b + 2) + 3", Afficheur.calcul(r.calcul()), "le calcul, de gauche à droite, parenthèses gardées");
        Verif.egal(1, r.pos().ligne(), "position : la méthode");
        Verif.egal(7, r.pos().colonne(), "colonne de la méthode");
        Verif.egal(2, r.posReturn().ligne(), "position du `return`");
        // pos() est la méthode, même quand un saut de ligne la sépare du mot `route` (Arbre le dit).
        DeclRoute coupee = (DeclRoute) analyser("route\n  GET /x -> Int { return 1 }\n", journal).declarations().get(0);
        Verif.egal(List.of(), journal.tries(), "aucune erreur, la route coupée après `route`");
        Verif.egal(2, coupee.pos().ligne(), "position : la ligne de la méthode, et non celle du mot `route`");
        Verif.egal(3, coupee.pos().colonne(), "colonne de la méthode, sur sa ligne");
        Programme sans = analyser("route GET /un -> Int { return 1 }", journal);
        Verif.egal("route GET /un -> Int", Afficheur.signature((DeclRoute) sans.declarations().get(0)), "sans paramètre");
        // `-` se lit de gauche à droite comme `+` ; une comparaison, plus faible, prend deux sommes.
        String[][] formes = {
            {"a - b - c", "a - b - c"}, {"a - (b - c)", "a - (b - c)"}, {"(a - b) + c", "a - b + c"},
            {"a + (b - c)", "a + (b - c)"}, {"a - (b + c)", "a - (b + c)"}, {"(a)", "a"},
            {"a + 1 <= b - 2", "a + 1 <= b - 2"}, {"(a < b)", "a < b"}, {"a == (b)", "a == b"}, {"(1 != 2)", "1 != 2"},
            {"a>=b", "a >= b"}, {"a>b", "a > b"}, {"(a < b) == c", "(a < b) == c"}, {"a - (b <= c)", "a - (b <= c)"},
        };
        for (String[] f : formes) {
            Programme p2 = analyser("route GET /f (a: Int, b: Int, c: Int) -> Int { return " + f[0] + " }", journal);
            Verif.egal(List.of(), journal.tries(), "aucune erreur de syntaxe pour " + f[0]);
            Verif.egal(f[1], Afficheur.calcul(((DeclRoute) p2.declarations().get(0)).calcul()), "forme relue de " + f[0]);
        }
    }

    public void testRoutesAcceptees() {
        String[] sources = {
            SUIVANT,
            "route GET /un -> Int { return 1 }",
            "route GET /somme (a: Int, b: Int<-5..5>, c: Int<0..0>) -> Int<-100..100> {\n  return a + (b + c) + 7\n}",
            "type Petit = Int<0..9>\ntype Grand = Int\nroute GET /p (x: Petit) -> Grand { return x + x }",
            "route GET /api/v1/notes_2-b (n: Int) -> Int { return (n) }",
            "route GET /g -> Int { return 999999999999999999 }",
            "route GET // le chemin vient apres ce commentaire\n  /c (n: Int) -> Int { return ((n + 1) + (2 + 3)) }",
            "route GET /a -> Int { return 1 }\nroute GET /A -> Int { return 2 }\nroute GET /a/b -> Int { return 3 }",
            "route GET /" + "a".repeat(Limites.LONGUEUR_MAX_CHEMIN - 1) + " -> Int { return 0 }",
            // `-`, les comparaisons, `Bool`, `Text`, et leurs alias.
            "route GET /d (n: Int) -> Int { return n - 1 }",
            "route GET /c (a: Int, b: Int) -> Bool { return a - 1 >= b + 1 }",
            "route GET /b (b: Bool) -> Bool { return b }",
            "route GET /echo (t: Text<1..200>) -> Text { return t }",
            "route GET /t (t: Text<0..9>) -> Text<0..9> { return (t) }",
            "type Oui = Bool\ntype Nom = Text<1..50>\nroute GET /x (o: Oui, n: Nom) -> Nom { return n }",
            "route GET /e -> Bool { return 1 == 1 }",
        };
        for (String source : sources) {
            Resultat r = accepteRoute(source);
            Verif.vrai(r.schemaSql() == null, "aucun schema.sql sans table : " + source);
        }
    }

    public void testUneTableEtUneRouteDansLeMemeFichier() {
        Resultat r = Outils.compiler(Outils.USER + "route GET /x (n: Int) -> Int { return n }\n");
        Verif.vrai(r.erreurs().isEmpty() && r.reussie(), "accepté : " + r.erreurs());
        Verif.vrai(r.schemaSql() != null && r.moduleWasm() != null && r.moduleWat() != null, "le schéma ET le module");
        Outils.verifierSql(r.schemaSql());
        Verif.vrai(!r.schemaSql().contains("GET /x"), "la route n'entre pas dans le schéma");
    }

    public void testLesBornesDeLaGrammaire() {
        StringBuilder cent = new StringBuilder("route GET /x (");
        for (int k = 0; k < Limites.MAX_PARAMETRES; k++) {
            cent.append(k == 0 ? "" : ", ").append("p").append(k).append(": Int");
        }
        accepteRoute(cent + ") -> Int { return p0 }");
        Verif.egal(List.of("B002@1"), Outils.codes(Outils.compiler(cent + ", trop: Int) -> Int { return p0 }")),
                "un paramètre de trop");
        String additions = "route GET /x (n: Int) -> Int { return n" + " + 1".repeat(Limites.MAX_OPERATIONS_PAR_ROUTE);
        accepteRoute(additions + " }");
        Verif.egal(List.of("B002@1"), Outils.codes(Outils.compiler(additions + " + 1 }")), "une addition de trop");
        // `-` et la comparaison comptent aussi.
        String melange = "route GET /x (n: Int) -> Bool { return n" + " - 1".repeat(Limites.MAX_OPERATIONS_PAR_ROUTE - 1);
        accepteRoute(melange + " < 1 }");
        Verif.egal(List.of("B002@1"), Outils.codes(Outils.compiler(melange + " - 1 < 1 }")), "une opération de trop");
        Verif.contient(message(melange + " - 1 < 1 }"), "opérations (`+`, `-`, comparaisons)", "le message le dit");
        int p = Limites.PROFONDEUR_MAX;
        Verif.egal(List.of("B001@1"), Outils.codes(Outils.compiler("route GET /x -> Int { return " + "(".repeat(p + 1) + "1"
                + ")".repeat(p + 1) + " }")), "parenthèses trop profondes");
    }

    // ------------------------------------------------------------------ refus (2.2, points 4 et 5)

    private static void refus(String source, String attendu, String pourquoi) {
        Resultat r = Outils.compiler(source);
        Verif.egal(List.of(attendu), Outils.codes(r), pourquoi + "\n" + source);
        Verif.vrai(!r.reussie() && r.moduleWasm() == null && r.moduleWat() == null && r.rapport() == null,
                "aucune sortie quand il y a une erreur");
    }

    private static String message(String source) {
        List<Diagnostic> erreurs = Outils.compiler(source).erreurs();
        Verif.egal(1, erreurs.size(), "une seule erreur pour :\n" + source + "\n" + erreurs);
        return erreurs.get(0).message();
    }

    public void testNomsEtTypes() {
        refus("route GET /x (n: Int) -> Int {\n  return m\n}", "T017@2", "nom inconnu");
        Verif.contient(message("route GET /x (Nombre: Int) -> Int { return nombre }"), "Veux-tu dire `Nombre` ? La casse compte.",
                "la casse est signalée");
        refus("route GET /x (n: Int,\n  n: Int) -> Int { return n }", "T018@2", "deux paramètres du même nom");
        String casse = message("route GET /x (n: Int, N: Int) -> Int { return N + n }");
        Verif.contient(casse, "ne diffère de `n` que par les majuscules", "doublon à la casse près, sans seconde erreur");
        refus("route GET /x -> Int { return 1 }\nroute GET /x -> Int { return 2 }", "T019@2", "deux routes identiques");
        Verif.contient(message("route GET /x -> Int { return 1 }\nroute GET /x -> Int { return 2 }"), "déjà déclarée ligne 1",
                "la première est citée");
        refus("route GET /x (n: Int<5..1>) -> Int { return n }", "T010@1", "bornes inversées");
        refus("route GET /x (n: Nope) -> Int { return n }", "T001@1", "type inconnu, sans seconde erreur dans le corps");
        refus("route GET /x -> Int { return 1234567890123456789 }", "L002@1", "littéral de 19 chiffres");
    }

    /**
     * un paramètre ne porte pas le nom d'une table, d'un alias ni d'un type du langage : T002, une
     * seule erreur, pas de seconde dans le corps. Au nom exact : la casse compte dans le corps.
     */
    public void testUnParametreNePrendPasLeNomDUneTableNiDUnType() {
        refus(Outils.USER + "route GET /x (User: Int) -> Int { return User + 1 }", "T002@7", "le nom d'une table");
        Verif.contient(message(Outils.USER + "route GET /x (User: Int) -> Int { return User + 1 }"),
                "Le paramètre `User` porte le nom de la table déclarée ligne 1", "la table est citée");
        refus("type Age = Int<0..150>\nroute GET /x (Age: Int) -> Int { return Age }", "T002@2", "le nom d'un alias");
        refus("type Age = Int<0..150>\nroute GET /x (n: Int, Age: Age) -> Int { return n + Age }", "T002@2",
                "le nom d'un alias, en second paramètre");
        Verif.contient(message("type Age = Int\nroute GET /x (Age: Int) -> Int { return Age }"),
                "porte le nom du type déclaré ligne 1", "l'alias est cité");
        for (String nom : new String[] {"Id", "Bool", "Int", "Text", "Email", "Ref", "Secret"}) {
            refus("route GET /x (" + nom + ": Int) -> Int { return " + nom + " }", "T002@1", "le type du langage " + nom);
        }
        Verif.contient(message("route GET /x (Int: Int) -> Int { return Int }"), "porte le nom d'un type du langage",
                "le message le dit");
        // Au nom exact : `user` à côté de `User`, `age: Age`, `id` restent permis ; dans le corps, `User` reste la table.
        Verif.vrai(Outils.compiler(Outils.USER + "route GET /x (user: Int) -> Int { return user }\n").reussie(),
                "`user` à côté de la table `User` : accepté");
        refus(Outils.USER + "route GET /x (user: Int) -> Int { return User }", "X001@7",
                "`User` dans le corps reste la table, même à côté d'un paramètre `user`");
        accepteRoute("type Age = Int<0..150>\nroute GET /x (age: Age) -> Int { return age }");
        accepteRoute("route GET /x (id: Int, n: Int) -> Int { return id + n }");
    }

    public void testTypesPasEncorePrisEnCharge() {
        // `Bool` et `Text` sont pris en charge ; `Email`, `Id`, `Secret`, les tables et les références non.
        String[] types = {"Email", "Id", "Secret<Text<8..64>>"};
        for (String type : types) {
            refus("route GET /x (p: " + type + ") -> Int { return p + 1 }", "X001@1", "paramètre " + type);
            refus("route GET /x -> " + type + " { return 1 }", "X001@1", "résultat " + type);
        }
        refus(Outils.USER + "route GET /x (p: User) -> Int { return 1 }", "X001@7", "une table comme type");
        refus(Outils.USER + "route GET /x (p: Ref<User>) -> Int { return 1 }", "X001@7", "une référence");
        refus("type D = Email\nroute GET /x (d: D) -> Int { return d + 1 }", "X001@2", "un alias d'Email, sans T008 ensuite");
        Verif.contient(message("route GET /x -> Email { return 1 }"), "pas encore pris en charge dans une route",
                "le message dit « pas encore »");
        Verif.contient(message("route GET /x -> Email { return 1 }"), "un `Int`, un `Bool` ou un `Text`",
                "et ce qui l'est");
    }

    /** `+`, `-` et les comparaisons sur des `Int` seulement ; le calcul a le type du résultat déclaré. */
    public void testLesTypesDeLEtape2() {
        refus("route GET /x (b: Bool) -> Int {\n  return b + 1\n}", "T008@2", "un Bool dans une addition");
        Verif.contient(message("route GET /x (b: Bool) -> Int { return b + 1 }"),
                "`+` additionne deux `Int` ; ici il reçoit un Bool et un Int", "le message nomme les types");
        refus("route GET /x (t: Text<1..9>) -> Int { return 1 - t }", "T008@1", "un Text dans une soustraction");
        Verif.contient(message("route GET /x (t: Text<1..9>) -> Int { return 1 - t }"), "`-` soustrait deux `Int`",
                "le message de `-`");
        refus("route GET /x (t: Text<1..9>, u: Text<1..9>) -> Bool { return t == u }", "T008@1", "deux Text comparés");
        refus("route GET /x (a: Bool, b: Bool) -> Bool { return a != b }", "T008@1", "deux Bool comparés");
        Verif.contient(message("route GET /x (a: Bool, b: Bool) -> Bool { return a != b }"), "`!=` compare deux `Int`",
                "le message du comparateur");
        refus("route GET /x (a: Int, b: Int) -> Bool { return (a < b) + 1 }", "T008@1", "un Bool, fruit d'une comparaison");
        refus("route GET /x (a: Int, b: Int, c: Int) -> Bool { return (a < b) < c }", "T008@1",
                "une comparaison entre parenthèses n'en enchaîne pas une autre");
        // Le calcul et le résultat : même type, les bornes à part.
        refus("route GET /x (n: Int) -> Bool {\n  return n\n}", "T008@2", "un Int rendu pour un Bool");
        refus("route GET /x (a: Int) -> Int { return a < 1 }", "T008@1", "un Bool rendu pour un Int");
        refus("route GET /x (t: Text<1..9>) -> Int<0..9> { return t }", "T008@1", "un Text rendu pour un Int");
        refus("route GET /x (n: Int) -> Text { return n }", "T008@1", "un Int rendu pour un Text");
        Verif.contient(message("route GET /x (n: Int) -> Text<1..5> { return n }"),
                "Cette route rend un Int, mais son résultat est déclaré `Text<1..5>`", "le message cite le type déclaré");
        // Un texte reçu a des bornes, comme un champ de table (S004) ; le texte rendu peut ne pas en avoir.
        refus("route GET /x (t: Text) -> Text { return t }", "S004@1", "un Text sans bornes en paramètre");
        refus("type T = Text\nroute GET /x (t: T) -> Int { return 1 }", "S004@2", "le même, caché derrière un alias");
        Verif.contient(message("route GET /x (t: Text) -> Int { return 1 }"),
                "Le paramètre `t` de la route `GET /x` est un Text sans taille maximale", "le message nomme la route");
        accepteRoute("route GET /x (t: Text<0..1>) -> Text { return t }");
        // Une route refusée pour un Text sans bornes ne donne pas d'autre erreur que S004.
        Verif.egal(List.of("S004@1"), Outils.codes(Outils.compiler("route GET /x (t: Text) -> Text<1..2> { return t }")),
                "S004 seul");
    }

    public void testCorpsEtModificateursPasEncorePrisEnCharge() {
        refus("route GET /x connected -> Int { return 1 }", "X001@1", "`connected` avant le résultat");
        refus("route GET /x -> Int connected { return 1 }", "X001@1", "`connected` après le résultat");
        refus("route GET /x -> Int { return me }", "X001@1", "`me`");
        refus("route GET /x (n: Int) -> Int { return n + this }", "X001@1", "`this`");
        refus("route GET /x -> Int { return exists T(a == b) }", "X001@1", "`exists`");
        refus("route GET /x -> Int { return connected }", "X001@1", "`connected` dans le corps");
        refus(Outils.USER + "route GET /x -> Int { return User }", "X001@7", "un nom de table dans le corps");
        // `User.all()` est permise comme corps entier (TestsLecture) ; toute autre méthode ne l'est pas.
        refus(Outils.USER + "route GET /x -> Int { return User.first() }", "X001@7", "une autre méthode sur une table");
        refus("route GET /x (n: Int) -> Int { return n.x }", "X001@1", "un champ");
        for (String methode : new String[] {"POST", "PUT", "PATCH", "DELETE"}) {
            refus("route " + methode + " /x -> Int { return 1 }", "X001@1", "méthode " + methode);
        }
        Diagnostic post = Outils.compiler("route POST /x -> Int { return 1 }").erreurs().get(0);
        Verif.egal(7, post.position().colonne(), "l'erreur désigne la méthode");
        refus("route GET /notes/:id -> Int { return 1 }", "X001@1", "paramètre de chemin");
    }

    public void testErreursDeSyntaxeDesRoutes() {
        String[][] cas = {
            {"route get /x -> Int { return 1 }", "méthode en minuscules"},
            {"route HEAD /x -> Int { return 1 }", "méthode inconnue"},
            {"route /x -> Int { return 1 }", "méthode absente"},
            {"route GET x -> Int { return 1 }", "chemin sans `/`"},
            {"route GET / -> Int { return 1 }", "`/` seul"},
            {"route GET /a/ -> Int { return 1 }", "`/` final"},
            {"route GET /x (n: Int) { return n }", "`->` absent"},
            {"route GET /x -> { return 1 }", "type du résultat absent"},
            {"route GET /x -> Int", "corps absent"},
            {"route GET /x -> Int { 1 }", "`return` absent"},
            {"route GET /x -> Int { return 1 return 2 }", "deux `return`"},
            {"route GET /x -> Int { return true }", "un booléen"},
            {"route GET /x -> Int { return -1 }", "un littéral négatif"},
            {"route GET /x (n: Int) -> Int { return n - -1 }", "un `-` devant un nombre, après `-`"},
            {"route GET /x (n: Int) -> Int { return n - }", "`-` sans terme"},
            {"route GET /x (n: Int) -> Bool { return n < n < n }", "deux comparaisons qui se suivent"},
            {"route GET /x (n: Int) -> Bool { return n <= n == n }", "deux comparaisons, autres comparateurs"},
            {"route GET /x (n: Int) -> Bool { return n = n }", "`=` n'est pas une comparaison"},
            {"route GET /x (n: Int) -> Bool { return < n }", "un comparateur sans terme à gauche"},
            {"route GET /x (n: Int) -> Int { return n + }", "`+` sans terme"},
            {"route GET /x (n: Int) -> Int { return (n + 1 }", "parenthèse non fermée"},
            {"route GET /x (n Int) -> Int { return n }", "`:` absent"},
            {"route GET /x () -> Int { return 1 }", "parenthèses vides"},
        };
        for (String[] c : cas) {
            refus(c[0], "P001@1", c[1]);
        }
        Verif.contient(message("route /x -> Int { return 1 }"), "Il manque la méthode avant le chemin", "méthode absente");
        Verif.contient(message("route get /x -> Int { return 1 }"), "en majuscules", "méthode en minuscules");
        Verif.contient(message("route GET /x (n: Int) -> Bool { return n < n < n }"), "Deux comparaisons se suivent",
                "les comparaisons enchaînées : la règle est dite");
    }

    /**
     * `route GET /admin--> Int` est refusé : un segment de chemin ne finit pas par `-`.
     */
    public void testUnSegmentDeCheminNeFinitPasParUnTiret() {
        refus("route GET /admin -> Int { return 1 }\nroute GET /admin--> Int { return 2 }", "P001@2",
                "`/admin-->` ne déclare plus `/admin-`");
        Verif.contient(message("route GET /admin--> Int { return 2 }"), "ne finit pas par `-`", "la règle est dite");
        refus("route GET /admin- -> Int { return 1 }", "P001@1", "`/admin-`, même séparé de la flèche");
        refus("route GET /a-/b -> Int { return 1 }", "P001@1", "au milieu du chemin aussi");
        refus("route GET /- -> Int { return 1 }", "P001@1", "`/-`");
        refus("route GET /--- -> Int { return 1 }", "P001@1", "`/---`");
        // La flèche collée au chemin reste lue comme la flèche ; un `-` au milieu d'un segment reste permis.
        accepteRoute("route GET /admin->Int { return 1 }");
        accepteRoute("route GET /a-b/c--d -> Int { return 1 }");
    }

    public void testLesReglesAccessNeChangentPas() {
        Outils.refuseSeul(Outils.regle("n + 1 == n"), Codes.SYNTAXE, Outils.LIGNE_REGLE);
        Outils.refuseSeul(Outils.table(" title: Text<1..9> -> Int\n"), Codes.SYNTAXE, 9);
    }

    public void testFichierSansTableNiRoute() {
        // 2.2, point 8 : P001 refuse un fichier qui n'a ni table ni route.
        for (String source : new String[] {"", "// rien\n", "type A = Int\n"}) {
            Resultat r = Outils.compiler(source);
            Verif.egal(List.of("P001@1"), Outils.codes(r), "ni table ni route : " + source);
            Verif.contient(r.erreurs().get(0).message(), "ni table ni route", "le message le dit");
        }
    }

    public void testLaSuiteEstAnalyseeApresUneRouteRefusee() {
        // Une route refusée n'empêche pas de lire la suite : chaque faute est dite une fois.
        Resultat r = Outils.compiler("route POST /a -> Int { return 1 }\nroute GET /b connected -> Int { return 1 }\n"
                + "route GET /c -> Int { return 2 + }\nroute GET /d -> Int { return 1 }\n");
        Verif.egal(List.of("X001@1", "X001@2", "P001@3"), Outils.codes(r), "trois erreurs, une par route fautive");
    }
}
