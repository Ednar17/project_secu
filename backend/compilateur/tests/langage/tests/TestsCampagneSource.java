package langage.tests;

import static langage.tests.Outils.LIGNE_REGLE;
import static langage.tests.Outils.regle;

import langage.Resultat;
import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;
import langage.diagnostic.Echappement;

public final class TestsCampagneSource {

    /** Compile et rend la seule erreur attendue, de ce code, à cet endroit. */
    private static String seule(String source, String code, int ligne, int colonne) {
        Resultat r = Outils.compiler(source);
        Verif.egal(1, r.erreurs().size(), source + " : une seule erreur, obtenu " + r.erreurs());
        Diagnostic d = r.erreurs().get(0);
        Verif.egal(code + "@" + ligne + ":" + colonne, d.code() + "@" + d.position().ligne() + ":" + d.position().colonne(), source);
        return d.message();
    }

    // ------------------------------------------------------------------ le lexique

    /** Un caractère inattendu se montre tel quel s'il se voit, par son numéro sinon, avec l'aide qui lui va. */
    public void testUnCaractereInattenduEstNomme() {
        String chaines = " Les chaînes de texte ne sont pas encore prises en charge.";
        String ascii = " Hors des commentaires, seuls les caractères ASCII sont acceptés.";
        for (String[] c : new String[][] {{"~", "`~`", ""}, {"#", "`#`", ""}, {"!", "`!`", ""}, {"\"", "`\"`", chaines}, {"'", "`'`", chaines},
            {"`", "U+0060", ""}, {"é", "U+00E9", ascii}, {"\uD83D\uDE00", "U+1F600", ascii}}) {
            String source = regle("flag == " + c[0]);
            int colonne = source.split("\n")[LIGNE_REGLE - 1].indexOf(c[0]) + 1;
            Resultat r = Outils.compiler(source);
            Diagnostic d = r.erreurs().get(0);
            Verif.egal(Codes.CARACTERE_INATTENDU + "@" + LIGNE_REGLE + ":" + colonne, d.code() + "@" + d.position().ligne() + ":"
                    + d.position().colonne(), c[0]);
            Verif.egal("Caractère inattendu : " + c[1] + ". Retire-le." + c[2], d.message(), c[0]);
        }
    }

    /** `!` n'est rien sans son `=` ; un nombre n'a ni lettre, ni souligné ailleurs qu'entre deux chiffres. */
    public void testDesJetonsMalFormes() {
        Verif.egal(Codes.CARACTERE_INATTENDU, Outils.compiler(regle("flag !x true")).erreurs().get(0).code(), "`!x`");
        for (String n : new String[] {"1a2", "1a", "1_a2", "1__2", "1_", "0x1", "1".repeat(18) + "_".repeat(18)}) {
            String m = seule("route GET /un -> Int { return " + n + " }\n", Codes.ENTIER_INVALIDE, 1, 31);
            Verif.contient(m, "`" + n + "` n'est pas un nombre entier", n);
        }
        String long37 = "1".repeat(18) + "_".repeat(19);
        Verif.contient(seule("route GET /un -> Int { return " + long37 + " }\n", Codes.ENTIER_INVALIDE, 1, 31),
                "Ce nombre a 18 chiffres (37 caractères) ; le maximum est 18 chiffres.", "au-delà de deux fois la borne");
    }

    /** Un chemin de route : où il s'arrête, et ce que dit chaque refus. */
    public void testLesRefusDUnChemin() {
        for (String[] c : new String[][] {{"/a//b", "`//` collé à un chemin"}, {"/a/", "après chaque `/` vient un segment"},
            {"/a-", "un segment ne finit pas par `-`"}, {"/a/:id", "un paramètre de chemin donne la valeur d'un filtre"}}) {
            Verif.contient(Outils.compiler("route GET " + c[0] + " -> Int { return 1 }\n").erreurs().get(0).message(), c[1], c[0]);
        }
        Diagnostic d = Outils.compiler("route GET /ab> Int { return 1 }\n").erreurs().get(0);
        Verif.egal("1:14", d.position().ligne() + ":" + d.position().colonne(), "`/ab>` : le chemin est lu, le `>` est de trop");
        Verif.vrai(Outils.compiler("route GET /ab->Int { return 1 }\n").reussie(), "`/ab->` : le chemin puis la flèche");
    }

    /** La place d'un caractère invisible, sur une autre ligne que la première ; et il arrête tout : aucune erreur de plus. */
    public void testUnCaractereInvisibleEstPlaceEtArreteTout() {
        String m = seule("// un\n\n// deux\u200B\ntable {\n", Codes.CARACTERE_INVISIBLE, 3, 8);
        Verif.contient(m, "U+200B", "le caractère");
    }

    // ------------------------------------------------------------------ la syntaxe

    private static final String BADGE = "badge { table: User login: email secret: password ";
    private static final String ESSAIS = BADGE + "session: 12 h idle: 15 min attempts: ";
    private static final String SIX = " (six entrées, dans cet ordre : `table`, `login`, `secret`, `session`, `idle`, `attempts`)";

    /** Ce que la syntaxe attend, ce qu'elle trouve, et où : une seule erreur, dite pour celui qui écrit. */
    public void testCeQueLaSyntaxeAttendEtTrouve() {
        for (String[] c : new String[][] {
            {"badge", "6", "`{` après `badge`", "la fin du fichier"},
            {"badge { login: email", "9", "`table: User`, la première entrée du bloc `badge`" + SIX, "le nom `login`"},
            {"badge { table: User nom: email", "21", "`login:`, l'entrée suivante du bloc `badge`" + SIX, "le nom `nom`"},
            {"badge { table: User connected", "21", "`login:`, l'entrée suivante du bloc `badge`" + SIX, "le mot-clé `connected`"},
            {BADGE + "session: h", "60", "la durée d'une session (`session: 12 h`)", "le nom `h`"},
            {BADGE + "session: 12 fois", "63", "l'unité de `12` : `ms`, `s`, `min` ou `h`", "le nom `fois`"},
            {BADGE + "session: 12 {", "63", "l'unité de `12` : `ms`, `s`, `min` ou `h`", "`{`"},
            {ESSAIS + "x", "88", "le nombre d'essais de connexion (`attempts: 5 per minute`)", "le nom `x`"},
            {ESSAIS + "5 fois", "90", "`per` après le nombre d'essais (`attempts: 5 per minute`)", "le nom `fois`"},
            {ESSAIS + "5 connected", "90", "`per` après le nombre d'essais (`attempts: 5 per minute`)", "le mot-clé `connected`"},
            {ESSAIS + "5 per second", "94", "`minute` ou `hour` après `per`", "le nom `second`"},
            {"route 3 /a -> Int { return 1 }", "7", "la méthode de la route (`GET`) après `route`", "le nombre `3`"},
            {"route GET /a -> Int { 1 }", "23", "`return` puis le calcul du résultat : dans cette étape, le corps d'une route est un "
                    + "seul `return`", "le nombre `1`"},
            {"route POST /n connected -> Ref<N> { return N.create { par: 1 } }", "60", "la valeur du champ `par` : un paramètre de la "
                    + "route, ou `me`", "le nombre `1`"},
            {"route DELETE /n connected (n: Ref<N>) -> Ref<N> { return N.delete(1) }", "67", "le paramètre de la route qui donne la "
                    + "clé de la ligne supprimée (`N.delete(p)`)", "le nombre `1`"}}) {
            String m = seule(c[0], Codes.SYNTAXE, 1, Integer.parseInt(c[1]));
            Verif.egal("Ici on attend " + c[2] + ", mais on trouve " + c[3] + ".", m, c[0]);
        }
    }

    /** Ce qui viendra plus tard, ou qui ne va pas là : le code, la place et la phrase. */
    public void testCeQuiNEstPasEncorePrisEnCharge() {
        String nEcrit = "Une route `GET` ne fait que lire ou calculer : elle n'écrit jamais dans la base.";
        String seule = "Une écriture ne se combine pas dans un calcul";
        for (String[] c : new String[][] {
            {"page x {}", "1", "`page` n'est pas encore pris en charge par cette étape du compilateur."},
            {"route PATCH /a -> Int { return 1 }", "13", "Le chemin d'une route `PATCH` finit par la clé"},
            {"route PATCH /a/:b -> Int { return 1 }", "7", "Une route `PATCH` modifie une ligne"},
            {"route PATCH /n/:n connected (n: Ref<N>) -> Ref<N> { return 1 + N.update(n) { x: y } }", "64", seule},
            {"route PUT /a -> Int { return 1 }", "7", "La méthode `PUT` n'est pas encore prise en charge dans une route"},
            {"route POST /n connected -> Ref<N> { return 1 + N.create { par: me } }", "48", seule},
            {"route POST /n connected -> Ref<N> { return N.create { par: me } + N.create { par: me } }", "44", seule},
            {"route DELETE /n connected (n: Ref<N>) -> Ref<N> { return 1 + N.delete(n) }", "62", seule},
            {"route DELETE /n connected (n: Ref<N>) -> Ref<N> { return N.delete(n) + N.delete(n) }", "58", seule},
            {"route GET /n connected -> Ref<N> { return N.create { par: me } }", "43", nEcrit},
            {"route GET /n connected (n: Ref<N>) -> Ref<N> { return N.delete(n) }", "55", nEcrit},
            {"route POST /n -> Int { return 1 }", "7", "Une route `POST` crée une ligne"},
            {"route DELETE /n -> Int { return 1 }", "7", "Une route `DELETE` supprime une ligne"}}) {
            String m = seule(c[0], Codes.PAS_ENCORE_PRIS_EN_CHARGE, 1, Integer.parseInt(c[1]));
            Verif.vrai(m.startsWith(c[2]), c[0] + " : " + m);
        }
    }

    /** Les bornes d'une route se comptent par route : ni les opérations ni les parenthèses de l'une ne s'ajoutent à l'autre. */
    public void testLesBornesSeComptentParRoute() {
        String cent = "n" + " + 1".repeat(100);
        String profond = "(".repeat(60) + "n" + ")".repeat(60);
        String r = "route GET /a (n: Int) -> Int { return %s }\nroute GET /b (n: Int) -> Int { return %s }\n";
        Verif.vrai(Outils.compiler(String.format(r, cent, cent)).reussie(), "deux routes de cent opérations");
        Verif.vrai(Outils.compiler(String.format(r, profond + " + " + profond, profond)).reussie(), "des parenthèses fermées");
        // Une route abandonnée dans ses parenthèses ne laisse rien à la suivante.
        Resultat x = Outils.compiler(String.format(r, "(".repeat(60) + "+", profond));
        Verif.egal(1, x.erreurs().size(), "la faute de la première route, et elle seule : " + x.erreurs());
        Verif.contient(seule("route GET /a (n: Int) -> Int { return n" + " + 1".repeat(101) + " }\n", Codes.TROP_D_ELEMENTS, 1, 441),
                "Plus de 100 opérations", "cent une");
    }

    /** Cent champs dans une création : la syntaxe les accepte ; un de plus, B002. */
    public void testLesChampsDUneCreation() {
        for (int n : new int[] {100, 101}) {
            StringBuilder b = new StringBuilder("route POST /n connected -> Ref<N> { return N.create { ");
            for (int k = 0; k < n; k++) {
                b.append(k > 0 ? ", " : "").append("c").append(k).append(": me");
            }
            Resultat r = Outils.compiler(b + " } }\n");
            boolean b002 = r.erreurs().stream().anyMatch(d -> d.code().equals(Codes.TROP_D_ELEMENTS)
                    && d.message().startsWith("Plus de 100 champs dans une création."));
            Verif.egal(n == 101, b002, n + " champs : " + r.erreurs().get(0));
        }
    }

    /** L'imbrication se compte là où l'on est : cent `not`, parenthèses ou `exists` à la suite ne s'ajoutent pas. */
    public void testLImbricationNEstPasLaSuite() {
        String x = "table X {\n id: Id\n t: Ref<T>\n access read when never\n access write when never\n access delete when never\n}\n";
        for (String c : new String[] {"not flag", "(flag)", "exists X(t == this)"}) {
            Outils.accepte(regle("(" + c + " and ".concat(c).repeat(29) + ")" + (" or (" + c + " and ".concat(c).repeat(29) + ")")
                    .repeat(3)) + x);
        }
        // Une règle abandonnée au fond de ses parenthèses ne laisse rien à la règle suivante du même bloc.
        Resultat r = Outils.compiler("table T {\n id: Id\n flag: Bool\n access read when " + "(".repeat(60) + "+\n access write when "
                + "(".repeat(60) + "flag" + ")".repeat(60) + "\n access delete when never\n}\n");
        Verif.egal(1, r.erreurs().size(), "la première règle, et elle seule : " + r.erreurs());
    }

    /** Ce que contient un bloc : le message d'un champ dans un `extend`, d'un mot perdu dans une table ou un `extend`. */
    public void testCeQueContientUnBloc() {
        Verif.contient(seule("extend T {\n x: Int\n}\n", Codes.SYNTAXE, 2, 2), "Un bloc `extend` ne contient que des règles `access`. "
                + "Déclare le champ `x` dans la table elle-même.", "extend");
        Verif.contient(seule("extend T {\n 5\n}\n", Codes.SYNTAXE, 2, 2), "Ici on attend une règle (`access ...`) ou `}`, mais", "extend");
        Verif.contient(seule("table T {\n 5\n}\n", Codes.SYNTAXE, 2, 2), "Ici on attend un champ (`nom: Type`), une règle (`access "
                + "...`) ou `}`, mais", "table");
    }

    /** Après une faute, l'analyse reprend au bon endroit : la faute suivante est dite, et aucune n'est inventée. */
    public void testLaRepriseApresUneFaute() {
        for (String[] c : new String[][] {
            // Tout le bloc d'un mot réservé est sauté, avec ce qu'il contient ; la déclaration suivante est lue.
            {"page P { table { x } type y }\ntable {\n}\n", "X001@1 P001@2"},
            {"page P { { } }\nroute GET /a -> Int { return 1 }\ntable {\n}\n", "X001@1 P001@3"},
            {"route GET /a -> Int { 1 { table 2 } }\ntable {\n}\n", "P001@1 P001@2"},
            {"page P { }\npage Q { }\n", "X001@1 X001@2"},
            {"table T {\n x y\ntable {\n}\n", "P001@2 P001@3 P001@3"},
            // Dans une table : la règle suivante, même sur la ligne de la faute ; le champ de la ligne suivante.
            {"table T { id: Id x y access read where }\n", "P001@1 P001@1"},
            {"table T {\n x y\n 5 { }\n}\n", "P001@2"},
            {"table T {\n x y { access z\n a } b\n u v\n}\n", "P001@2 P001@3"}}) {
            Verif.egal(c[1], String.join(" ", Outils.codes(Outils.compiler(c[0]))), c[0]);
        }
    }

    /** Chaque mot réservé pour plus tard : dit comme tel, partout où il se trouve ; avec une majuscule, un nom comme un autre. */
    public void testLesMotsReservesPourPlusTard() {
        for (String mot : new String[] {"page", "use", "guard", "guardian", "unsafe", "limits"}) {
            for (String source : new String[] {mot + " X { }\n", "table " + mot + " {\n}\n", "table T { " + mot + " }\n",
                "table T { access read when " + mot + " }\n"}) {
                Resultat r = Outils.compiler(source);
                Verif.egal("X001", r.erreurs().get(0).code(), source);
                Verif.contient(r.erreurs().get(0).message(), "`" + mot + "` n'est pas encore pris en charge par cette étape", source);
            }
            String nom = mot.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + mot.substring(1);
            Outils.accepte("table " + nom + " {\n id: Id\n access read when never\n access write when never\n access delete when "
                    + "never\n}\n");
        }
    }

    /** Deux messages : `=` pour `==`, et un fichier sans table quand il a déjà une faute. */
    public void testDeuxMessagesDeLAnalyse() {
        Verif.contient(seule("table T { access read when flag = true }\n", Codes.SYNTAXE, 1, 33), "Pour comparer, écris `==` (deux signes "
                + "égal).", "=");
        Verif.egal(java.util.List.of("T001@1"), Outils.codes(Outils.compiler("type T = Inconnu\n")), "sa faute, pas aussi « ni table ni route »");
    }

    /** Une expression de 120 caractères est citée entière dans un message ; de 121, coupée. Un nom inerte n'est jamais échappé. */
    public void testUneExpressionCiteeEstCoupeeApres120Caracteres() {
        for (int n : new int[] {120, 121}) {
            String a = "a".repeat(58);
            String b = "b".repeat(n - 62);
            Resultat r = Outils.compiler("table User {\n id: Id\n " + a + ": Bool\n " + b + ": Int\n access read when " + a + " == " + b
                    + "\n access write when never\n access delete when never\n}\n");
            String message = r.erreurs().stream().filter(d -> d.code().equals("T008")).findFirst().orElseThrow().message();
            Verif.contient(message, "(`" + (a + " == " + b).substring(0, 120) + (n == 120 ? "`)" : "...`)"), n + "");
        }
        Verif.egal("`AZaz09_`", Echappement.nom("AZaz09_"), "un nom au bord des plages");
    }
}
