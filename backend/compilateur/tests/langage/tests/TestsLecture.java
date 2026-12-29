package langage.tests;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import langage.Compilateur;
import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Diagnostic;

/**
 * La syntaxe et ses refus, les noms et les types, S014 (« requête sous règle »), le module (un import par table
 * lue), le manifeste (la requête préparée, la lecture, le rôle) et le rapport. Ce que l'hôte et PostgreSQL en font
 * est essayé par hote\EssaisHote.java (sans base) et hote\base\EssaisBase.java (sur la base jetable), pas ici.
 */
public final class TestsLecture {

    /** Une table Note : lignes 7 à 15 après Outils.USER (lignes 1 à 6). La route suit, ligne 16. */
    private static final String NOTE = "table Note {\n id: Id\n author: Ref<User>\n title: Text<1..200>\n public: Bool\n"
            + " access read when public or author == me\n access write when author == me\n"
            + " access delete when author == me\n}\n";

    private static final String TABLES = Outils.USER + NOTE;

    /** La route de la page d'exemple, ligne 16. */
    private static final String ROUTE = "route GET /notes connected -> List<Note> { return Note.all() }\n";

    /** Une table lisible par tous ceux qui voient une annonce publiée, sans `me` : lignes 7 à 14 après Outils.USER. */
    private static final String ANNONCE = "table Annonce {\n id: Id\n titre: Text<1..80>\n publiee: Bool\n"
            + " access read when publiee\n access write when never\n access delete when never\n}\n";

    private static List<String> erreurs(String source) {
        return Outils.codes(Outils.compiler(source));
    }

    private static List<String> diagnostics(Resultat r) {
        List<String> liste = new ArrayList<>();
        for (Diagnostic d : r.diagnostics()) {
            liste.add((d.estErreur() ? "erreur " : "avertissement ") + d.code() + "@" + d.position().ligne());
        }
        return liste;
    }

    /** Refusé par ces erreurs exactement, sans aucune sortie. */
    private static Resultat refus(String source, List<String> attendues, String pourquoi) {
        Resultat r = Outils.compiler(source);
        Verif.egal(attendues, Outils.codes(r), pourquoi + "\n" + source);
        Verif.vrai(!r.reussie() && r.moduleWasm() == null && r.manifeste() == null && r.schemaSql() == null
                && r.rapport() == null, pourquoi + " : aucune sortie");
        return r;
    }

    private static Resultat accepte(String source, String pourquoi) {
        Resultat r = Outils.compiler(source);
        Verif.vrai(r.erreurs().isEmpty(), pourquoi + " : aucune erreur attendue, obtenu " + r.erreurs() + "\n" + source);
        Verif.vrai(r.reussie() && r.moduleWasm() != null && r.manifeste() != null && r.schemaSql() != null
                && r.rapport() != null, pourquoi + " : toutes les sorties");
        TestsManifeste.accord(pourquoi, r, source);
        return r;
    }

    /** Les lignes du manifeste qui commencent par ce mot, sans lui. */
    private static List<String[]> lignes(String manifeste, String mot) {
        List<String[]> liste = new ArrayList<>();
        for (String ligne : manifeste.split("\n")) {
            String[] champs = ligne.split("\t", -1);
            if (champs[0].equals(mot)) {
                liste.add(champs);
            }
        }
        return liste;
    }

    // ------------------------------------------------------------------ la route de la page d'exemple

    public void testLaRouteDeLaPageDExempleEstAcceptee() {
        Path fichier = Outils.exemples().resolve("base").resolve("notes-lecture.lg");
        String source = Outils.lire(fichier);
        Verif.vrai(source.startsWith("// attendu: OK\n"), "notes-lecture.lg annonce « attendu: OK »");
        Resultat r = Compilateur.compilerFichier(fichier.toString());
        Verif.egal(List.of("avertissement S002@30"), diagnostics(r), "le seul avertissement de notes.lg, à la même ligne");
        Verif.vrai(r.reussie() && r.schemaSql() != null && r.moduleWasm() != null && r.manifeste() != null
                && r.rapport() != null, "toutes les sorties");
        TestsManifeste.accord("notes-lecture.lg", r, source);
        Verif.contient(r.manifeste(), "\nmemoire\t124\t124\nimport\thote\tNote.all\tfonction\ti32,i32\ti32\n"
                + "export\tGET /notes\tfonction\t-\ti32,i32\nexport\tmemoire\tmemoire\nroute\tGET /notes\t-\tList<Note>"
                + "\tconnecte\n",
                "la mémoire, l'import de la lecture, la route et son type");
        Verif.contient(r.manifeste(), "\nrequete\tNote.all\tNote\t100\t49\tid:Id,author:Ref<User>,title:Text<1..200>,"
                + "body:Text<0..20000>,public:Bool\tSELECT \"id\", \"author\", \"title\", \"body\", \"public\" FROM "
                + "\"public\".\"Note\" ORDER BY \"id\"\n", "la requête préparée, telle que attendue,"
                + " dans l'ordre de la clé");
        Verif.contient(r.manifeste(), "\nlecture\tGET /notes\tNote.all\tconnecte\nrole\tapp\nfin\n",
                "la route est `connected`, puis le rôle applicatif");
        // Le schéma est celui de notes.lg, octet pour octet : une route ne change rien à la base.
        Resultat notes = Compilateur.compilerFichier(Outils.exemples().resolve("notes.lg").toString());
        Verif.egal(notes.schemaSql(), r.schemaSql(), "le même schéma que notes.lg");
        Verif.vrai(source.endsWith(Outils.notes().substring(Outils.notes().indexOf("// Types qui valident"))
                + "\nroute GET /notes connected -> List<Note> {\n  return Note.all()\n}\n"),
                "notes-lecture.lg reprend notes.lg mot pour mot, puis la route");
    }

    public void testLeModuleDUneLecture() {
        Resultat r = accepte(TABLES + ROUTE, "la route seule");
        LecteurWasm m = LecteurWasm.lire(r.moduleWasm());
        Verif.egal(1, m.imports.size(), "un import : la lecture");
        Verif.egal("hote", m.imports.get(0).module(), "sous le module de l'hôte");
        Verif.egal("Note.all", m.imports.get(0).nom(), "au nom de la table");
        Verif.egal("(i32, i32) -> (i32)", m.types.get((int) m.imports.get(0).type()).toString(), "(début, taille) -> nombre");
        Verif.egal(1, m.memoires.size(), "une mémoire");
        // Bloc : id 16, author 16, title 8, public 1 = 41 octets ; textes : 4 x 200. 100 x 841 = 84 100 octets, 2 pages.
        Verif.egal(2L, m.memoires.get(0).min(), "84 100 octets : 2 pages");
        Verif.egal(2L, m.memoires.get(0).max(), "minimum et maximum");
        Verif.egal(0, m.globales.size(), "aucune globale : aucun texte reçu");
        List<String> exports = new ArrayList<>();
        for (LecteurWasm.Export e : m.exports) {
            exports.add(e.nom());
        }
        Verif.egal(List.of("GET /notes", "memoire"), exports, "la route, puis la mémoire ; pas de `reserver`");
        Verif.egal(1, m.fonctions.size(), "une fonction : la route");
        Verif.egal(List.of("i32.const 0", "i32.const 84100", "call 0", "local.set 0", "local.get 0", "i32.const 100",
                "i32.gt_u", "if", "unreachable", "end", "i32.const 0", "local.get 0"), m.fonctions.get(0).instructions(),
                "la zone (0, 84 100), l'appel, le contrôle du nombre de lignes, puis (début, nombre)");
        Verif.contient(r.manifeste(), "\nrequete\tNote.all\tNote\t100\t41\tid:Id,author:Ref<User>,title:Text<1..200>,"
                + "public:Bool\tSELECT \"id\", \"author\", \"title\", \"public\" FROM \"public\".\"Note\" ORDER BY \"id\"\n",
                "la requête, dans l'ordre de la clé");
        // Le même source, deux fois : les mêmes octets.
        Resultat encore = Outils.compiler(TABLES + ROUTE);
        Verif.vrai(java.util.Arrays.equals(r.moduleWasm(), encore.moduleWasm()), "le même module");
        Verif.egal(r.manifeste(), encore.manifeste(), "le même manifeste");
        Verif.egal(r.moduleWat(), encore.moduleWat(), "le même listing");
    }

    public void testUnModuleQuiRefuseEtQuiLit() {
        // Le refus d'abord (fonction 0), puis les lectures, dans l'ordre de la première route qui lit chaque table, puis
        // les routes : les numéros du binaire, du listing et du manifeste s'accordent (TestsManifeste.accord).
        String source = TABLES + ANNONCE + "route GET /n (n: Int<0..9>) -> Int { return n }\n"
                + "route GET /annonces -> List<Annonce> { return Annonce.all() }\n" + ROUTE.replace("/notes", "/notes2")
                + "route GET /encore -> List<Annonce> { return Annonce.all() }\n";
        Resultat r = accepte(source, "refus et lectures");
        LecteurWasm m = LecteurWasm.lire(r.moduleWasm());
        List<String> imports = new ArrayList<>();
        for (LecteurWasm.Import i : m.imports) {
            imports.add(i.module() + "." + i.nom());
        }
        Verif.egal(List.of("hote.refuser", "hote.Annonce.all", "hote.Note.all"), imports, "un import par table lue, une fois");
        Verif.egal(4, m.fonctions.size(), "quatre routes");
        Verif.contient(m.fonctions.get(1).instructions().toString(), "call 1", "GET /annonces appelle hote.Annonce.all");
        Verif.contient(m.fonctions.get(2).instructions().toString(), "call 2", "GET /notes2 appelle hote.Note.all");
        Verif.contient(m.fonctions.get(3).instructions().toString(), "call 1", "GET /encore, le même import");
        Verif.egal(2, lignes(r.manifeste(), "requete").size(), "une requête par table lue");
        List<String> lectures = new ArrayList<>();
        for (String[] l : lignes(r.manifeste(), "lecture")) {
            lectures.add(String.join(" ", l));
        }
        Verif.egal(List.of("lecture GET /annonces Annonce.all anonyme", "lecture GET /notes2 Note.all connecte",
                "lecture GET /encore Annonce.all anonyme"), lectures, "une lecture par route, avec ou sans utilisateur");
        Verif.contient(r.moduleWat(), "(import \"hote\" \"refuser\"", "le listing nomme le refus");
        Verif.contient(r.moduleWat(), ";; fonction 1, importée : lit la table Annonce", "et chaque lecture");
    }

    // ------------------------------------------------------------------ aucune colonne Secret dans les requêtes

    public void testAucuneColonneSecretDansLesRequetesEcrites() {
        // Des Secret au début, au milieu et à la fin du bloc ; un texte et un Email lus ; `User` lue elle-même.
        String source = "type Mdp = Text<12..200>\n"
                + "table User {\n mdp_secret: Secret<Mdp>\n id: Id\n email: Email personal\n pin_secret: Secret<Text<4..8>>\n"
                + " nom: Text<1..40>\n jeton_secret: Secret<Text<10..64>>\n access read when id == me\n"
                + " access write when id == me\n access delete when never\n}\n"
                + "table Coffre {\n id: Id\n owner: Ref<User>\n code_secret: Secret<Text<6..6>>\n n: Int<0..9>\n"
                + " access read when owner == me\n access write when owner == me\n access delete when owner == me\n}\n"
                + "route GET /moi connected -> List<User> { return User.all() }\n"
                + "route GET /coffres connected -> List<Coffre> { return Coffre.all() }\n";
        Resultat r = accepte(source, "des Secret partout");
        List<String[]> requetes = lignes(r.manifeste(), "requete");
        Verif.egal(2, requetes.size(), "deux requêtes");
        Verif.egal("SELECT \"id\", \"email\", \"nom\" FROM \"public\".\"User\" ORDER BY \"id\"", requetes.get(0)[6],
                "User sans ses Secret");
        Verif.egal("id:Id,email:Email,nom:Text<1..40>", requetes.get(0)[5], "ses colonnes lues");
        Verif.egal("32", requetes.get(0)[4], "son bloc : id 16, email 8, nom 8");
        Verif.egal("SELECT \"id\", \"owner\", \"n\" FROM \"public\".\"Coffre\" ORDER BY \"id\"", requetes.get(1)[6],
                "Coffre sans son Secret");
        Verif.egal("40", requetes.get(1)[4], "son bloc : id 16, owner 16, n 8");
        for (String secret : new String[] {"mdp_secret", "pin_secret", "jeton_secret", "code_secret"}) {
            for (String[] q : requetes) {
                Verif.vrai(!q[6].contains("\"" + secret + "\"") && !q[5].contains(secret + ":"),
                        "aucune colonne Secret dans la requête de " + q[2] + " : " + secret);
            }
            Verif.vrai(!r.moduleWat().contains(secret), "ni dans le listing : " + secret);
            Verif.vrai(!new String(r.moduleWasm(), StandardCharsets.ISO_8859_1).contains(secret),
                    "ni dans le binaire : " + secret);
        }
        // Les droits de lecture du schéma et la requête : la même liste de colonnes (Modele.colonnesLues).
        Verif.contient(r.schemaSql(), "GRANT SELECT (\"id\", \"email\", \"nom\") ON \"public\".\"User\"", "le schéma");
        Verif.contient(r.schemaSql(), "GRANT SELECT (\"id\", \"owner\", \"n\") ON \"public\".\"Coffre\"", "le schéma");
    }

    // ------------------------------------------------------------------ S014 : la requête sous règle

    public void testS014UneRouteSansUtilisateurSurUneRegleQuiEnDepend() {
        refus(TABLES + "route GET /notes -> List<Note> { return Note.all() }\n", List.of("S014@16"),
                "la règle de Note emploie `me`");
        Verif.contient(Outils.compiler(TABLES + "route GET /notes -> List<Note> { return Note.all() }\n").erreurs().get(0)
                .message(), "La règle de lecture de `Note` dépend de `me` ou de `connected`, mais la route `GET /notes` "
                + "n'a pas d'utilisateur connecté", "le message dit la table et la route");
        // `connected` dans la règle : même refus.
        refus(Outils.USER + ANNONCE.replace("read when publiee", "read when connected")
                + "route GET /a -> List<Annonce> { return Annonce.all() }\n", List.of("S014@15"), "`connected` dans la règle");
        // La même route, `connected` : acceptée.
        accepte(TABLES + ROUTE, "avec `connected`");
        // Une règle sans `me` : la route sans utilisateur est permise, et l'hôte pose un utilisateur vide.
        Resultat r = accepte(Outils.USER + ANNONCE + "route GET /annonces -> List<Annonce> { return Annonce.all() }\n",
                "une règle sans `me`");
        Verif.contient(r.manifeste(), "\nlecture\tGET /annonces\tAnnonce.all\tanonyme\n", "anonyme");
        Verif.contient(r.rapport(), "Sans `connected` : l'hôte pose `app.user_id` vide", "le rapport le dit");
        accepte(Outils.USER + ANNONCE + "route GET /annonces connected -> List<Annonce> { return Annonce.all() }\n",
                "`connected` reste permis sur une règle sans `me`");
    }

    public void testS014SuitLesTablesConsultees() {
        // Annonce consulte Avis par `exists`, et la règle de Avis emploie `me` : la route sans utilisateur est refusée.
        String avis = "table Avis {\n id: Id\n annonce: Ref<Annonce>\n owner: Ref<User>\n"
                + " access read when owner == me\n access write when owner == me\n access delete when owner == me\n}\n";
        String annonce = "table Annonce {\n id: Id\n titre: Text<1..80>\n"
                + " access read when exists Avis(annonce == this)\n access write when never\n access delete when never\n}\n";
        Resultat r = refus(Outils.USER + annonce + avis + "route GET /a -> List<Annonce> { return Annonce.all() }\n",
                List.of("S014@22"), "par `exists`");
        Verif.contient(r.erreurs().get(0).message(), "La règle de lecture de `Annonce` consulte `Avis`, dont la règle de "
                + "lecture dépend de `me` ou de `connected`", "le message nomme la table consultée");
        // Par un chemin à travers une référence : la politique lit la ligne visée, sous la règle de sa table.
        String boite = "table Boite {\n id: Id\n visible: Bool\n owner: Ref<User>\n"
                + " access read when owner == me\n access write when owner == me\n access delete when owner == me\n}\n";
        String objet = "table Objet {\n id: Id\n boite: Ref<Boite>\n"
                + " access read when boite.visible\n access write when never\n access delete when never\n}\n";
        refus(Outils.USER + boite + objet + "route GET /o -> List<Objet> { return Objet.all() }\n", List.of("S014@22"),
                "par un chemin");
        accepte(Outils.USER + boite + objet + "route GET /o connected -> List<Objet> { return Objet.all() }\n",
                "le même, `connected`");
        // De proche en proche : C consulte B, qui consulte A, dont la règle emploie `me` (lignes 7 à 29, route 30).
        String a = "table A {\n id: Id\n owner: Ref<User>\n visible: Bool\n access read when owner == me\n"
                + " access write when never\n access delete when never\n}\n";
        String b = "table B {\n id: Id\n a: Ref<A>\n ok: Bool\n access read when a.visible\n access write when never\n"
                + " access delete when never\n}\n";
        String c = "table C {\n id: Id\n b: Ref<B>\n access read when b.ok\n access write when never\n"
                + " access delete when never\n}\n";
        Resultat loin = refus(Outils.USER + a + b + c + "route GET /c -> List<C> { return C.all() }\n", List.of("S014@30"),
                "de proche en proche");
        Verif.contient(loin.erreurs().get(0).message(), "La règle de lecture de `C` consulte `B`, puis `A`, dont la règle "
                + "de lecture dépend de `me`", "le message donne le chemin");
        accepte(Outils.USER + a + b + c + "route GET /b connected -> List<B> { return B.all() }\n", "B, avec `connected`");
    }

    public void testS014NeBouclePasSurUnCycle() {
        // Un cycle de lecture est refusé par S006 ; S014 le parcourt sans boucler (chaque table une fois).
        String p = "table P {\n id: Id\n q: Ref<Q>\n access read when q.ok\n access write when never\n"
                + " access delete when never\n}\n";
        String q = "table Q {\n id: Id\n p: Ref<P>\n ok: Bool\n access read when p.q.ok\n access write when never\n"
                + " access delete when never\n}\n";
        List<String> codes = erreurs(Outils.USER + p + q + "route GET /p -> List<P> { return P.all() }\n");
        Verif.vrai(codes.stream().anyMatch(x -> x.startsWith("S006")), "le cycle est refusé par S006 : " + codes);
        Verif.vrai(codes.stream().noneMatch(x -> x.startsWith("I001")), "aucune panne : " + codes);
    }

    // ------------------------------------------------------------------ la syntaxe et ses refus

    public void testLaSyntaxeDeLaLecture() {
        refus(TABLES + "route GET /notes connected -> List<Note> { return Note.all() + 1 }\n", List.of("X001@16"),
                "une lecture dans un calcul");
        refus(TABLES + "route GET /notes connected -> List<Note> { return 1 + Note.all() }\n", List.of("X001@16"),
                "une lecture dans un calcul, à droite");
        refus(TABLES + "route GET /notes connected (n: Int) -> List<Note> { return Note.all() }\n", List.of("X001@16"),
                "une lecture avec un paramètre");
        refus(TABLES + "route GET /notes (n: Int) connected -> List<Note> { return Note.all() }\n", List.of("X001@16"),
                "`connected` après les paramètres");
        refus(TABLES + "route GET /notes -> List<Note> connected { return Note.all() }\n", List.of("X001@16"),
                "`connected` après le résultat");
        refus(TABLES + "route GET /x connected -> Int { return 1 }\n", List.of("X001@16"), "`connected` sur un calcul");
        refus(TABLES + "route GET /notes connected -> List<Note> { return Note.first() }\n", List.of("X001@16"),
                "une autre méthode");
        refus(TABLES + "route GET /notes connected -> List<Note> { return Note.title }\n", List.of("X001@16"),
                "un champ");
        refus(TABLES + "route GET /notes connected -> List<Note> { return Note.all(1) }\n", List.of("P001@16"),
                "`all()` sans argument");
        refus(TABLES + "route GET /notes connected connected -> List<Note> { return Note.all() }\n", List.of("X001@16"),
                "`connected` deux fois");
        // La suite du fichier est analysée après une route refusée.
        refus(TABLES + "route GET /a connected -> Int { return 1 }\nroute GET /b -> Int { return Note.all() + 1 }\n",
                List.of("X001@16", "X001@17"), "deux routes refusées, chacune dite");
        Verif.contient(Outils.compiler(TABLES + "route GET /x connected -> Int { return 1 }\n").erreurs().get(0).message(),
                "`connected` ne sert encore qu'à une route qui lit une table", "le message dit à quoi sert `connected`");
    }

    public void testLesNomsEtLesTypesDeLaLecture() {
        refus(TABLES + "route GET /x connected -> List<Note> { return Inconnue.all() }\n", List.of("T017@16"),
                "une table inconnue");
        refus(TABLES + "type Titre = Text<1..9>\nroute GET /x connected -> List<Note> { return Titre.all() }\n",
                List.of("T017@17"), "un type n'est pas une table");
        refus(TABLES + "route GET /x connected -> List<Inconnue> { return Note.all() }\n", List.of("T005@16"),
                "le résultat nomme une table inconnue");
        refus(TABLES + "route GET /x connected -> List<User> { return Note.all() }\n", List.of("T008@16"),
                "le résultat nomme une autre table");
        refus(TABLES + "route GET /x connected -> Int { return Note.all() }\n", List.of("T008@16"),
                "le résultat n'est pas une liste");
        Verif.contient(Outils.compiler(TABLES + "route GET /x connected -> Int { return Note.all() }\n").erreurs().get(0)
                .message(), "une route qui lit une table rend `List<Note>`", "le message dit le bon type");
        refus(TABLES + "route GET /x -> List<Note> { return 1 }\n", List.of("T014@16"), "`List` sur un calcul");
        refus(TABLES + "route GET /x (l: List<Note>) -> Int { return 1 }\n", List.of("T014@16"), "`List` en paramètre");
        refus(Outils.USER + "table T {\n id: Id\n l: List<User>\n access read when never\n access write when never\n"
                + " access delete when never\n}\n", List.of("T014@9"), "`List` comme type de champ");
        refus(Outils.USER + "table T {\n id: Id\n l: List\n access read when never\n access write when never\n"
                + " access delete when never\n}\n", List.of("T014@9"), "`List` sans table");
        refus(TABLES + "type List = Int\n", List.of("T002@16"), "`List` est un type du langage");
        // `connected` suppose la table `User`, comme dans une règle (T009).
        refus(ANNONCE + "route GET /a connected -> List<Annonce> { return Annonce.all() }\n", List.of("T009@9"),
                "`connected` sans table User");
    }

    public void testLesBornesDeLaLecture() {
        // Les lignes d'une lecture tiennent dans la mémoire d'un module (16 Mio) : 100 lignes au plus, 4 octets par
        // caractère. 100 x (16 + 8 + 4 x 41 938) = 16 777 600 > 16 777 216 : B002 ; avec 41 937 caractères,
        // 16 777 200 octets passent, en 256 pages.
        String gros = Outils.USER + "table G {\n id: Id\n t: Text<0..41938>\n access read when never\n"
                + " access write when never\n access delete when never\n}\n";
        refus(gros + "route GET /g connected -> List<G> { return G.all() }\n", List.of("B002@14"), "trop de mémoire");
        Verif.contient(Outils.compiler(gros + "route GET /g connected -> List<G> { return G.all() }\n").erreurs().get(0)
                .message(), "16777600 octets", "le message donne la place demandée");
        Resultat juste = accepte(gros.replace("41938", "41937") + "route GET /g connected -> List<G> { return G.all() }\n",
                "juste en dessous");
        Verif.egal(256L, LecteurWasm.lire(juste.moduleWasm()).memoires.get(0).max(), "256 pages, la mémoire permise");
        // Au plus Limites.MAX_TABLES_LUES tables lues par un module (un import chacune, 16 avec le refus).
        StringBuilder tables = new StringBuilder(Outils.USER);
        StringBuilder routes = new StringBuilder();
        for (int k = 0; k <= Limites.MAX_TABLES_LUES; k++) {
            tables.append("table T").append(k).append(" {\n id: Id\n access read when never\n access write when never\n"
                    + " access delete when never\n}\n");
            routes.append("route GET /t").append(k).append(" connected -> List<T").append(k).append("> { return T")
                    .append(k).append(".all() }\n");
        }
        String source = tables.toString() + routes;
        int ligne = source.split("\n", -1).length - 1;
        refus(source, List.of("B002@" + ligne), "une table lue de trop");
        int coupe = source.lastIndexOf("route GET /t" + Limites.MAX_TABLES_LUES);
        Resultat quinze = accepte(source.substring(0, coupe), "quinze tables lues");
        Verif.egal(Limites.MAX_TABLES_LUES, LecteurWasm.lire(quinze.moduleWasm()).imports.size(), "quinze imports");
    }

    public void testLeRapportDitLaLecture() {
        Resultat r = accepte(TABLES + ROUTE, "le rapport");
        Verif.contient(r.rapport(), "l'hôte exécute la requête préparée `SELECT \"id\", \"author\", \"title\", \"public\" "
                + "FROM \"public\".\"Note\" ORDER BY \"id\"`", "la requête, en clair");
        Verif.contient(r.rapport(), "après la lecture, le nombre de lignes rendu par l'hôte au plus 100, sinon arrêt sans "
                + "motif", "le contrôle émis");
        Verif.contient(r.rapport(), "`connected` : l'hôte n'appelle la route qu'avec un utilisateur", "connected");
        Verif.contient(r.rapport(), "L'utilisateur qu'une route `connected` voit est une identité d'essai",
                "non vérifié : il n'y a pas d'authentification");
        Verif.contient(r.rapport(), "Les routes de ce module lisent la base, sans rien y écrire", "la phrase changée");
        Verif.vrai(!r.rapport().contains("Aucune route ne touche la base"), "l'ancienne phrase n'y est plus");
        Verif.vrai(!r.rapport().contains("ni utilisateur (`me`)"), "ni l'autre");
        Verif.contient(r.rapport(), "**S014** vérifie", "S014 est dans la liste des contrôles");
        Resultat calcul = Outils.compiler(TestsRoutes.SUIVANT);
        Verif.contient(calcul.rapport(), "sans HTTP, sans base, sans utilisateur", "étape 2, inchangé");
        Verif.vrai(!calcul.manifeste().contains("requete") && !calcul.manifeste().contains("\nrole\t"),
                "ni requête ni rôle sans lecture");
    }
}
