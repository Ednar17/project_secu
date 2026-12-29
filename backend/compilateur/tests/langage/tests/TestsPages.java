package langage.tests;

import java.util.ArrayList;
import java.util.List;

import langage.Compilateur;
import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.generation.GenerateurSql;

/**
 * côté compilateur : les lectures servies page par page. Quelles routes ont l'export HTTP d'une page (l'option
 * --http, un bloc `badge`, une route `connected`, une autre table que celle des comptes), ce que le manifeste en
 * dit (les deux textes de la requête, sans OFFSET ; la taille de la page et de ses textes, des constantes), la
 * mémoire, et les refus. Ce que le module écrit est essayé dans Endive par hote\\http\\EssaisPages.java, contre le
 * JSON que l'hôte refait, et sur la base jetable par hote\\base\\EssaisLectures.java.
 */
public final class TestsPages {

    private static final String USER = "type Password = Text<15..200>\ntable User {\n id: Id\n email: Email personal\n"
            + " password: Secret<Password>\n access read when id == me\n access write when id == me\n"
            + " access delete when never\n}\n";
    private static final String BADGE = "badge {\n table: User\n login: email\n secret: password\n session: 12 h\n"
            + " idle: 15 min\n attempts: 5 per minute\n}\n";
    private static final String NOTE = "table Note {\n id: Id\n author: Ref<User>\n title: Text<1..200>\n n: Int\n"
            + " public: Bool\n access read when public or author == me\n access write when author == me\n"
            + " access delete when author == me\n}\n";
    private static final String LIRE = "route GET /notes connected -> List<Note> {\n return Note.all()\n}\n";
    private static final String LIRE_AUTREMENT = "route GET /autres connected -> List<Note> {\n return Note.all()\n}\n";
    private static final String COMPTES = "route GET /users connected -> List<User> {\n return User.all()\n}\n";

    private static Resultat compiler(String source, boolean http) {
        Resultat r = Compilateur.compilerTexte("pages.lg", source, GenerateurSql.ROLE_APPLICATIF, http);
        Verif.vrai(r.erreurs().isEmpty() && r.moduleWasm() != null, "le source compile : " + r.erreurs());
        TestsManifeste.accord("pages", r, source);
        return r;
    }

    /** Les lignes du manifeste qui commencent par ce mot. */
    private static List<String> lignes(Resultat r, String mot) {
        return r.manifeste().lines().filter(l -> l.startsWith(mot + "\t")).toList();
    }

    /** Les imports et les exports du module lui-même, relus du binaire. */
    private static List<String> noms(Resultat r) {
        List<String> n = new ArrayList<>();
        LecteurWasm m = LecteurWasm.lire(r.moduleWasm());
        m.imports.forEach(i -> n.add("import " + i.nom()));
        m.exports.forEach(e -> n.add("export " + e.nom()));
        return n;
    }

    public void testLaPageDUneTable() {
        Resultat r = compiler(USER + BADGE + NOTE + LIRE + LIRE_AUTREMENT, true);
        String liste = "\"id\", \"author\", \"title\", \"n\", \"public\"";
        String[] textes = new String[2];
        for (int k = 0; k < 2; k++) {
            String bras = " AND \"id\" " + (k == 0 ? ">=" : ">") + " ? ORDER BY \"id\" LIMIT 21)";
            String debut = "(SELECT " + liste + " FROM \"public\".\"Note\" WHERE ";
            textes[k] = "SELECT DISTINCT ON (\"id\") " + liste + " FROM (" + debut + "\"public\"" + bras + " UNION ALL " + debut
                    + "\"author\" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid" + bras + ") AS \"p$1\" ORDER BY"
                    + " \"id\" LIMIT 21";
        }
        // Deux routes de la même table : une seule ligne `page`, un seul import, un export HTTP chacune.
        Verif.egal(List.of("page\tNote.page\tNote\t20\t16000\t" + textes[0] + "\t" + textes[1]
                + "\tpublic;author=me"), lignes(r, "page"), "la ligne page");
        Verif.contient(r.manifeste(), "\nimport\thote\tNote.page\tfonction\ti32,i32,i32,i64,i64\ti32,i32\n", "l'import");
        for (String route : new String[] {"GET /notes", "GET /autres"}) {
            Verif.contient(r.manifeste(), "\nexport\thttp " + route + "\tfonction\ti32,i32\ti32,i32\n", "l'export HTTP");
        }
        List<String> n = noms(r);
        Verif.vrai(n.contains("import Note.page") && n.contains("export http GET /notes") && n.contains(
                "export http GET /autres"), "le module lui-même : " + n);
        Verif.vrai(!r.manifeste().contains("OFFSET") && !r.moduleWat().contains("OFFSET"), "jamais d'OFFSET");
        // Le mot de passe n'est dans aucune requête.
        Verif.vrai(!r.manifeste().lines().filter(l -> l.startsWith("page\t")).anyMatch(l -> l.contains("password")), "secret");
    }

    private static final String PARTAGE = "table Share {\n id: Id\n note: Ref<Note>\n owner: Ref<User>\n with: Ref<User>\n"
            + " edit: Bool\n rang: Int\n access read when with == me or owner == me\n access write when owner == me and"
            + " note.author == me\n access delete when owner == me\n}\n";

    /**
     *  les bras de chaque forme de règle (`-` : la requête d'une seule pièce) et les index que le schéma écrit.
     */
    public void testLesBrasEtLesIndex() {
        String exists = "exists Share(note == this, with == me)";
        String[][] cas = {
            {"public or author == me or " + exists, "public;author=me;Share(note,with=me)"},
            {"me == author", "author=me"},
            {"not public and author == me", "author=me,!public"},
            {"public == false or author == me", "!public;author=me"},
            {"author == me or author == me", "author=me"},
            {"exists Share(edit == true, note == this, with == me)", "Share(note,with=me,edit)"},
            {"always", "-"},
            {"connected", "-"},
            {"never", "-"},
        };
        for (String[] c : cas) {
            String note = NOTE.replace("read when public or author == me", "read when " + c[0]);
            Resultat r = compiler(USER + BADGE + note + PARTAGE + LIRE, true);
            String[] page = lignes(r, "page").get(0).split("\t");
            Verif.egal(c[1], page[7], c[0]);
            Verif.egal(c[1].equals("-") ? 0 : c[1].split(";").length, Outils.compter(page[5], "?"), c[0] + " : la cle liee");
            Verif.vrai(r.rapport().contains(c[1].equals("-") ? "n'a pas de bras : elle montre toutes" : "Un bras par cas"), c[0] + " : rapport");
        }
        String source = USER + BADGE + NOTE + PARTAGE + "extend Note {\n access read when " + exists + "\n}\n" + LIRE;
        Resultat r = compiler(source, true);
        Verif.egal(List.of("CREATE INDEX \"ix$1\" ON \"public\".\"Note\" (\"public\", \"id\");",
                "CREATE INDEX \"ix$2\" ON \"public\".\"Note\" (\"author\", \"id\");",
                "CREATE INDEX \"ix$3\" ON \"public\".\"Share\" (\"with\", \"note\");",
                "CREATE INDEX \"ix$4\" ON \"public\".\"Share\" (\"note\");"), index(r), "les index");
        Verif.egal(r.schemaSql(), compiler(source, false).schemaSql(), "le meme schema sans --http");
        // Sans route paginée : l'index de l'`exists` seulement ; celui qu'un autre commence n'est pas écrit ; jamais la clé.
        String autres = USER + NOTE + PARTAGE + "extend Note {\n access read when " + exists + "\n access write when exists"
                + " Share(edit == true, note == this, with == me)\n access delete when exists Share(note == this, with == author)\n"
                + " access write when exists Share(with == me, note == this, edit == true)\n}\n";
        Verif.egal(List.of("CREATE INDEX \"ix$1\" ON \"public\".\"Share\" (\"with\", \"note\");",
                "CREATE INDEX \"ix$2\" ON \"public\".\"Share\" (\"with\", \"edit\", \"note\");",
                "CREATE INDEX \"ix$3\" ON \"public\".\"Share\" (\"note\", \"with\");"), index(Compilateur.compilerTexte("index.lg",
                autres, GenerateurSql.ROLE_APPLICATIF, false)), "les index des exists");
        Verif.egal(1_000, Limites.MAX_INDEX, "la limite");
    }

    /**
     * ce qu'une page demande à la base ne suit pas le nombre de partages reçus. Ici, la forme, sans base : les textes
     * exacts, et le nombre de recherches compté dans le rapport, qui ne dépend que de la règle. Que PostgreSQL les
     * joue ainsi, avec cent mille partages, est l'affaire de CX01 à CX03 (hote\\base\\EssaisLectures.java).
     */
    public void testLeCoutDUnePageNeSuitPasLesPartages() {
        String exists = "exists Share(note == this, with == me)";
        String moi = "NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid";
        // La fin d'une recherche : seul un index (with, note) sert cet ordre, jamais celui de la référence `note` (CX02).
        String fin = ") AND (\"with\") <= (" + moi + ") ORDER BY \"with\", \"note\" LIMIT 1)";
        String ici = "FROM \"public\".\"Share\" WHERE (\"with\", \"note\")";
        Resultat r = compiler(USER + BADGE + NOTE.replace("read when public or author == me", "read when " + exists) + PARTAGE
                + LIRE, true);
        String[] page = lignes(r, "page").get(0).split("\t");
        for (int k = 0; k < 2; k++) {
            Verif.contient(page[5 + k], "FROM (WITH RECURSIVE \"s$1\"(\"k$1\", \"n$1\") AS ((SELECT \"note\", 1 "
                    + ici + (k == 0 ? " >= (" : " > (") + moi + ", ?" + fin + " UNION ALL SELECT"
                    + " (SELECT \"note\" " + ici + " > (" + moi + ", \"s$1\".\"k$1\"" + fin + ","
                    + " \"s$1\".\"n$1\" + 1 FROM \"s$1\" WHERE \"s$1\".\"k$1\" IS NOT NULL AND \"s$1\".\"n$1\" < 21) SELECT \"k$1\""
                    + " FROM \"s$1\") AS \"e$1\" JOIN \"public\".\"Note\" AS \"t$1\" ON \"t$1\".\"id\" = \"e$1\".\"k$1\")",
                    "d'une clé à la suivante, page " + k);
        }
        String avecBool = "exists Share(edit == true, note == this, with == me)";
        String page0 = lignes(compiler(USER + BADGE + NOTE.replace("read when public or author == me", "read when " + avecBool)
                + PARTAGE + LIRE, true), "page").get(0);
        Verif.contient(page0, "WHERE (\"with\", \"edit\", \"note\") >= (" + moi + ", true, ?) AND (\"with\", \"edit\") <= (" + moi
                + ", true) ORDER BY \"with\", \"edit\", \"note\" LIMIT 1)", "avec un Bool");
        // Chaque sous-requête d'une politique : jamais lue d'avance.
        List<String> politiques = r.schemaSql().lines().filter(l -> l.startsWith("CREATE POLICY")).toList();
        int existes = politiques.stream().mapToInt(l -> Outils.compter(l, "EXISTS (SELECT")).sum();
        Verif.vrai(existes > 0, "des exists dans les politiques");
        Verif.egal(existes, politiques.stream().mapToInt(l -> Outils.compter(l, " OFFSET 0)")).sum(), "chacun a sa barrière");
        // (B - E) + 2EL + BLE, L = 21.
        String[][] cas = {{"public or author == me", "2"}, {exists, "63"}, {"public or author == me or " + exists, "107"},
            {exists + " or exists Share(edit == true, note == this, with == me)", "168"}};
        for (String[] c : cas) {
            Verif.contient(compiler(USER + BADGE + NOTE.replace("read when public or author == me", "read when " + c[0]) + PARTAGE
                    + LIRE, true).rapport(), "Au plus " + c[1] + " recherches dans un index par page", c[0]);
        }
    }

    /** les lignes que le bras d'un `exists` parcourt sont toutes visibles de `me`, sinon S016. */
    public void testUnExistsSurDesLignesCacheesEstRefuse() {
        String exists = "exists Share(note == this, with == me, edit == true)";
        String note = NOTE.replace("read when public or author == me", "read when " + exists);
        String lue = "read when with == me or owner == me";
        for (String juste : new String[] {"with == me", "always", "connected", "owner == me or edit and with == me", "edit"}) {
            compiler(USER + BADGE + note + PARTAGE.replace(lue, "read when " + juste) + LIRE, true);
        }
        compiler(USER + BADGE + note + PARTAGE.replace(lue, "read when owner == me") + "extend Share {\n access read when with =="
                + " me\n}\n" + LIRE, true);
        for (String cachee : new String[] {"owner == me", "with == me and owner == me", "with == me and not edit", "never"}) {
            Verif.contient(refusSansBras(USER + BADGE + note + PARTAGE.replace(lue, "read when " + cachee) + LIRE, cachee),
                    "parcourt des lignes que la règle de lecture de `Share` peut cacher à `me`", cachee);
        }
    }

    /** supprimer une ligne fait chercher ses lignes filles : un index par référence, si une règle le permet. */
    public void testLIndexDesReferencesVersUneTableQuiSeSupprime() {
        String source = USER + BADGE + NOTE + PARTAGE + LIRE;
        String attendu = "ON \"public\".\"Share\" (\"note\");";
        Verif.egal(1L, index(compiler(source, true)).stream().filter(l -> l.endsWith(attendu)).count(), "un index");
        String fixe = NOTE.replace("delete when author == me", "delete when never");
        Verif.vrai(index(compiler(source.replace(NOTE, fixe), true)).stream().noneMatch(l -> l.endsWith(attendu)),
                "aucune suppression, aucun index");
        // User ne se supprime pas : ni `author`, ni `owner`, ni `with` n'ont d'index à eux.
        Verif.vrai(index(compiler(source, true)).stream().noneMatch(l -> l.endsWith("(\"owner\");")), "pas vers User");
        // Un index qui commence déjà par la référence sert aux deux.
        String autre = source + "extend Note {\n access write when exists Share(note == this, owner == author)\n}\n";
        Verif.vrai(index(compiler(autre, true)).stream().noneMatch(l -> l.endsWith(attendu)), "déjà le début d'un autre");
    }

    /** Le seul diagnostic d'erreur d'un source refusé par S016, avec et sans --http ; aucune sortie. */
    private static String refusSansBras(String source, String quoi) {
        String dit = null;
        for (boolean http : new boolean[] {true, false}) {
            Resultat r = Compilateur.compilerTexte("pages.lg", source, GenerateurSql.ROLE_APPLICATIF, http);
            Verif.egal(1, r.erreurs().size(), quoi + ", http " + http + " : une erreur, " + r.erreurs());
            Verif.egal(Codes.S016_LECTURE_SANS_BRAS, r.erreurs().get(0).code(), quoi);
            Verif.vrai(r.moduleWasm() == null && r.schemaSql() == null && r.manifeste() == null, quoi + " : aucune sortie");
            Verif.vrai(dit == null || dit.equals(r.erreurs().toString()), quoi + " : le meme refus sans --http");
            dit = r.erreurs().toString();
        }
        return dit;
    }

    /**
     *  une règle de lecture sans bras est refusée pour une table rendue page par page ; le message dit pourquoi.
     */
    public void testUneRegleSansBrasEstRefusee() {
        String exists = "exists Share(note == this, with == me)";
        String[][] cas = {
            {"public or author.id == me", "suit une référence"},
            {"author == me and (public or author == me)", "à l'intérieur de parenthèses"},
            {"not (public and n2)", "à l'intérieur de parenthèses"},
            {"public and " + exists, "joint un `exists`"},
            {"exists Share(note == this)", "n'a pas de champ comparé à `me`"},
            {"exists Share(note == this, with == author)", "à autre chose que `me`, `true` ou `false`"},
            {"author == me or n == rang", "compare autre chose"},
        };
        for (String[] c : cas) {
            String note = NOTE.replace("read when public or author == me", "read when " + c[0]).replace(" public: Bool",
                    " public: Bool\n n2: Bool\n rang: Int");
            String source = USER + BADGE + note + PARTAGE + LIRE;
            String dit = refusSansBras(source, c[0]);
            int regle = (int) source.substring(0, source.indexOf("access read when " + c[0])).lines().count();
            for (String morceau : new String[] {"Cette règle `access read` de la table `Note`", "GET /notes", c[1], "(ligne " + regle
                    + ", colonne ", "les lignes que la règle cache", "`exists T(champ == this, autre == me)`"}) {
                Verif.contient(dit, morceau, c[0]);
            }
            // La même règle sur une table qu'aucune route ne rend page par page : sans badge, ou sans route, elle compile.
            compiler(USER + note + PARTAGE + LIRE, true);
            compiler(USER + BADGE + note + PARTAGE + LIRE.replace("Note", "Share"), true);
        }
    }

    /** huit cas passent, neuf non, `extend` compris ; et une règle fautive ne se cache pas derrière une juste. */
    public void testTropDeCasEtLesExtend() {
        StringBuilder champs = new StringBuilder(" public: Bool");
        StringBuilder regle = new StringBuilder("public");
        for (int k = 1; k < 8; k++) {
            champs.append("\n b").append(k).append(": Bool");
            regle.append(" or b").append(k);
        }
        String note = NOTE.replace(" public: Bool", champs).replace("read when public or author == me", "read when " + regle);
        Resultat r = compiler(USER + BADGE + note + LIRE, true);
        Verif.egal(8, lignes(r, "page").get(0).split("\t")[7].split(";").length, "huit cas, huit bras");
        String plus = "extend Note {\n access read when author == me\n}\n";
        Verif.contient(refusSansBras(USER + BADGE + note + plus + LIRE, "neuf cas"), "a 9 cas", "neuf cas");
        // `always` dans une règle : toute ligne est visible, la forme des autres cas ne coûte rien.
        compiler(USER + BADGE + note + plus.replace("author == me", "connected") + LIRE, true);
        // Deux règles fautives : chacune est dite.
        String faux = NOTE.replace("read when public or author == me", "read when author.id == me");
        Resultat deux = Compilateur.compilerTexte("pages.lg", USER + BADGE + faux + "extend Note {\n access read when public or"
                + " me == author.id\n}\n" + LIRE);
        Verif.egal(2, deux.erreurs().size(), "deux regles, deux refus : " + deux.erreurs());
        // Un source déjà refusé pour autre chose ne dit que cela.
        Resultat autre = Compilateur.compilerTexte("pages.lg", USER + BADGE + faux.replace(" access delete when author == me\n",
                "") + LIRE);
        Verif.egal(1, autre.erreurs().size(), "une seule erreur : " + autre.erreurs());
        Verif.egal(Codes.S001_REGLE_MANQUANTE, autre.erreurs().get(0).code(), "la regle qui manque");
    }

    private static List<String> index(Resultat r) {
        Verif.vrai(r.erreurs().isEmpty(), "le source compile : " + r.erreurs());
        return r.schemaSql().lines().filter(l -> l.startsWith("CREATE INDEX \"ix$")).toList();
    }

    public void testCeQuiNEstPasServiParPages() {
        String anonyme = LIRE.replace(" connected", "").replace("Note", "Annonce").replace("notes", "annonces");
        String annonce = "table Annonce {\n id: Id\n titre: Text<1..200>\n publique: Bool\n access read when publique\n access write when never\n"
                + " access delete when never\n}\n";
        Object[][] cas = {{USER + BADGE + NOTE + LIRE, false}, {USER + NOTE + LIRE, true}, {USER + BADGE + COMPTES, true},
            {USER + BADGE + annonce + anonyme, true}};
        for (Object[] c : cas) {
            Resultat r = compiler((String) c[0], (Boolean) c[1]);
            String dit = r.manifeste();
            Verif.vrai(lignes(r, "page").isEmpty() && !dit.contains(".page\t") && !dit.contains("export\thttp "),
                    "http " + c[1] + ", " + c[0] + " : aucune page\n" + dit);
            List<String> n = noms(r);
            Verif.vrai(n.stream().noneMatch(x -> x.contains(".page") || x.contains("http ")), "le module : " + n);
        }
        // Ensemble : la table des comptes reste seule sans page.
        Resultat r = compiler(USER + BADGE + NOTE + COMPTES + LIRE, true);
        Verif.egal(1, lignes(r, "page").size(), "Note seulement");
        Verif.vrai(!noms(r).contains("export http GET /users") && !noms(r).contains("import User.page"), "pas User");
        Verif.vrai(r.rapport().contains("autre que celle des comptes, dont la liste n'est jamais servie"), "le rapport le dit");
    }

    /** Les textes d'une page : 65 536 octets en tout, ou une ligne entière si elle en demande plus. */
    public void testLaBorneDesTextesDUnePage() {
        for (long[] c : new long[][] {{1, 80}, {800, 64_000}, {900, 65_536}, {16_384, 65_536}, {20_000, 80_000}}) {
            String source = USER + BADGE + NOTE.replace("Text<1..200>", "Text<1.." + c[0] + ">") + LIRE;
            Verif.egal(String.valueOf(c[1]), lignes(compiler(source, true), "page").get(0).split("\t")[4], "Text<1.." + c[0]
                    + "> : octets des textes d'une page");
        }
        Verif.egal(20, Limites.LIGNES_PAR_PAGE, "lignes par page");
    }

    /** Une table aux noms trop longs : l'export d'une page passerait 64 Kio ; un refus en clair (B006), pas un bogue. */
    public void testUnePageTropGrosseEstRefuseeEnClair() {
        for (int noms : new int[] {60, 1}) {
            StringBuilder t = new StringBuilder("table Note {\n id: Id\n");
            for (int k = 0; k < 199; k++) {
                t.append(" c").append(k).append("x".repeat(k > 99 ? noms - 1 : noms)).append(": Bool\n");
            }
            String source = USER + BADGE + t + " access read when always\n access write when never\n access delete when never\n}\n"
                    + LIRE;
            Verif.vrai(Compilateur.compilerTexte("p.lg", source).erreurs().isEmpty(), "sans --http, la table compile");
            Resultat r = Compilateur.compilerTexte("p.lg", source, GenerateurSql.ROLE_APPLICATIF, true);
            if (noms == 60) {
                Verif.egal(1, r.erreurs().size(), "une erreur : " + r.erreurs());
                Verif.egal(Codes.SORTIE_TROP_GROSSE, r.erreurs().get(0).code(), "B006");
                Verif.contient(r.erreurs().get(0).message(), "ferait un export HTTP de ", "le message");
                Verif.vrai(r.moduleWasm() == null && r.manifeste() == null, "aucune sortie");
            } else {
                Verif.vrai(r.erreurs().isEmpty() && r.moduleWasm() != null, "aux noms courts, elle compile : " + r.erreurs());
            }
        }
    }

    /** Ce que le rapport dit des pages : l'import, les deux requêtes, et ce que l'hôte refait. */
    public void testLeRapport() {
        String r = compiler(USER + BADGE + NOTE + LIRE, true).rapport();
        for (String morceau : new String[] {"- Import : `hote.Note.page`, de type `(i32, i32, i32, i64, i64) -> (i32, i32)`",
            "`apres=<clé>`", "refait le JSON de la page", "n'est pas un instantané", "et à part les lectures"}) {
            Verif.egal(1, Outils.compter(r, morceau), "le rapport dit : " + morceau);
        }
        String sans = compiler(USER + BADGE + NOTE + LIRE, false).rapport();
        Verif.vrai(!sans.contains("page par page") && !sans.contains("Note.page"), "sans --http, rien");
    }
}
