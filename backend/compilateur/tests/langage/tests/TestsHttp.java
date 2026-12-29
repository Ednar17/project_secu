package langage.tests;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import langage.Compilateur;
import langage.Main;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.generation.GenerateurSql;
import langage.generation.GenerateurWasm;

/**
 * L'option `--http` (le sas vit dans le module ; l'hôte passe les octets bruts). Sans elle, aucune trace du
 * service : ni export, ni motif 7 à 11, ni instruction nouvelle (le module de suivant.lg reste celui relu à la
 * main, TestsInstantane). Avec elle, chaque route qui ne lit pas la base a un export `http <route>` de type (i32,
 * i32) -> (i32, i32), le manifeste le dit, les routes qui lisent la base n'en ont pas, et le rapport et le listing
 * annoncent les motifs que le binaire emploie, et eux seuls. Aucun moteur n'exécute ces modules ici : c'est le
 * rôle de hote\http (EssaisHttp).
 */
public final class TestsHttp {

    private static Resultat exemple(String nom, boolean http) {
        Resultat r = Compilateur.compilerFichier(Outils.exemples().resolve("wasm").resolve(nom).toString(),
                GenerateurSql.ROLE_APPLICATIF, http);
        Verif.vrai(r.erreurs().isEmpty() && r.moduleWasm() != null, nom + " compile : " + r.erreurs());
        return r;
    }

    /** Les motifs passés à `hote.refuser` dans tout le binaire : chaque `call 0` suit un `i32.const`. */
    private static TreeSet<Long> motifs(LecteurWasm l) {
        TreeSet<Long> motifs = new TreeSet<>();
        if (l.imports.isEmpty() || !l.imports.get(0).nom().equals(GenerateurWasm.FONCTION_DE_REFUS)) {
            return motifs;
        }
        for (LecteurWasm.Fonction f : l.fonctions) {
            List<String> ins = f.instructions();
            for (int k = 0; k < ins.size(); k++) {
                if (ins.get(k).equals("call 0")) {
                    Verif.vrai(k > 0 && ins.get(k - 1).startsWith("i32.const "), "un refus sans motif écrit avant");
                    Verif.vrai(k + 1 < ins.size() && ins.get(k + 1).equals("unreachable"), "un refus sans arrêt après");
                    motifs.add(Long.parseLong(ins.get(k - 1).substring("i32.const ".length())));
                }
            }
        }
        return motifs;
    }

    private static List<String> exports(LecteurWasm l) {
        List<String> noms = new ArrayList<>();
        for (LecteurWasm.Export e : l.exports) {
            noms.add(e.nom());
        }
        return noms;
    }

    /** Les routes du manifeste, dans l'ordre : le deuxième champ de chaque ligne `route`. */
    private static List<String> routes(String manifeste) {
        List<String> routes = new ArrayList<>();
        for (String ligne : manifeste.split("\n")) {
            if (ligne.startsWith("route\t")) {
                routes.add(ligne.split("\t")[1]);
            }
        }
        return routes;
    }

    /** Sans `--http`, rien du service : aucun export `http `, aucun motif au-delà de 6, ni `i32.store8` ni `i64.extend_i32_u`. */
    public void testSansLOptionAucuneTraceDuService() {
        for (String nom : TestsWasm.SOURCES_DU_BANC) {
            Resultat r = exemple(nom, false);
            LecteurWasm l = LecteurWasm.lire(r.moduleWasm());
            for (String e : exports(l)) {
                Verif.vrai(!e.startsWith(GenerateurWasm.PREFIXE_HTTP), nom + " : export " + e + " sans --http");
            }
            for (long m : motifs(l)) {
                Verif.vrai(m >= 1 && m <= 6, nom + " : motif " + m + " sans --http");
            }
            for (LecteurWasm.Fonction f : l.fonctions) {
                for (String i : f.instructions()) {
                    Verif.vrai(!i.startsWith("i32.store8") && !i.equals("i64.extend_i32_u"), nom + " : " + i
                            + " sans --http");
                }
            }
            Verif.vrai(!r.manifeste().contains("\thttp "), nom + " : le manifeste n'a aucun export HTTP");
            Verif.vrai(!r.moduleWat().contains("--http") && !r.rapport().contains("--http"), nom
                    + " : ni le listing ni le rapport ne parlent de --http");
        }
    }

    /**
     * Avec `--http`, sur chaque source du banc : un export `http <route>` par route, de type (i32, i32) -> (i32, i32),
     * écrit dans le manifeste ; `reserver`, la mémoire et l'import du refus présents ; les motifs du binaire sont ceux
     * du rapport et du listing, avec 6, 7 et 8 toujours, 9, 10 et 11 dès qu'une route a un paramètre.
     */
    public void testAvecLOptionChaqueRouteASonExportHttp() {
        int vus = 0;
        for (String nom : TestsWasm.SOURCES_DU_BANC) {
            Resultat r = exemple(nom, true);
            LecteurWasm l = LecteurWasm.lire(r.moduleWasm());
            List<String> exports = exports(l);
            boolean parametres = false;
            for (String route : routes(r.manifeste())) {
                String http = GenerateurWasm.PREFIXE_HTTP + route;
                Verif.vrai(exports.contains(http), nom + " : l'export " + http + " dans " + exports);
                Verif.contient(r.manifeste(), "\nexport\t" + http + "\tfonction\ti32,i32\ti32,i32\n", nom
                        + " : le manifeste dit l'export HTTP et son type");
                vus++;
            }
            for (String ligne : r.manifeste().split("\n")) {
                parametres |= ligne.startsWith("route\t") && !ligne.split("\t")[2].equals("-");
            }
            Verif.vrai(exports.contains(GenerateurWasm.FONCTION_DE_RESERVATION), nom + " : reserver exporté");
            Verif.contient(r.manifeste(), "\nexport\tmemoire\tmemoire\n", nom + " : la mémoire exportée");
            Verif.contient(r.manifeste(), "\nimport\thote\trefuser\tfonction\ti32\t-\n", nom + " : l'import du refus");
            TreeSet<Long> employes = motifs(l);
            Verif.vrai(employes.containsAll(List.of(6L, 7L, 8L)), nom + " : motifs 6, 7 et 8 : " + employes);
            Verif.egal(parametres, employes.containsAll(List.of(9L, 10L, 11L)), nom + " : motifs 9, 10 et 11 : "
                    + employes);
            String ligne = r.rapport().lines().filter(x -> x.startsWith("- Import : ")).findFirst().orElse("");
            for (GenerateurWasm.Motif m : GenerateurWasm.Motif.values()) {
                boolean employe = employes.contains((long) m.code);
                Verif.egal(employe, ligne.contains(m.code + ", " + m.sens), nom + " : le motif " + m.code
                        + " dans le rapport");
                Verif.egal(employe, r.moduleWat().contains(";; Refus " + m.code + " : " + m.sens + "."), nom
                        + " : le motif " + m.code + " dans le listing");
            }
            Verif.contient(r.moduleWat(), "--http", nom + " : le listing dit l'option");
        }
        Verif.vrai(vus >= 10, "le test voit des exports HTTP (" + vus + ")");
    }

    public void testUneRouteQuiLitLaBaseNEstPasServie() {
        String source = "type Title = Text<1..200>\n"
                + "table User {\n  id: Id\n  access read when id == me\n  access write when id == me\n"
                + "  access delete when never\n}\n"
                + "table Note {\n  id: Id\n  author: Ref<User>\n  title: Title\n  access read when author == me\n"
                + "  access write when author == me\n  access delete when author == me\n}\n"
                + "table Annonce {\n  id: Id\n  titre: Title\n  access read when always\n  access write when never\n"
                + "  access delete when never\n}\n"
                + "route GET /notes connected -> List<Note> {\n  return Note.all()\n}\n"
                + "route GET /annonces -> List<Annonce> {\n  return Annonce.all()\n}\n"
                + "route GET /suivant (n: Int<0..1000>) -> Int {\n  return n + 1\n}\n";
        Resultat r = Compilateur.compilerTexte("service.lg", source, GenerateurSql.ROLE_APPLICATIF, true);
        Verif.vrai(r.erreurs().isEmpty() && r.moduleWasm() != null, "le source compile : " + r.erreurs());
        List<String> exports = exports(LecteurWasm.lire(r.moduleWasm()));
        Verif.vrai(exports.contains("http GET /suivant"), "GET /suivant est servie : " + exports);
        Verif.vrai(!exports.contains("http GET /notes") && !exports.contains("http GET /annonces"),
                "ni GET /notes ni GET /annonces n'ont d'export HTTP : " + exports);
        Verif.vrai(exports.contains("GET /notes") && exports.contains("GET /annonces"), "elles gardent leur export : "
                + exports);
        Verif.contient(r.manifeste(), "\nlecture\tGET /notes\tNote.all\tconnecte\n", "la lecture connectée");
        Verif.contient(r.manifeste(), "\nlecture\tGET /annonces\tAnnonce.all\tanonyme\n", "la lecture anonyme");
        // la ligne route le dit aussi, pour chaque route, qu'elle lise ou non.
        Verif.contient(r.manifeste(), "\nroute\tGET /notes\t-\tList<Note>\tconnecte\n", "la route connectée");
        Verif.contient(r.manifeste(), "\nroute\tGET /annonces\t-\tList<Annonce>\tanonyme\n", "la route anonyme qui lit");
        Verif.contient(r.manifeste(), "\nroute\tGET /suivant\tn:Int<0..1000>\tInt\tanonyme\n", "la route anonyme qui "
                + "calcule");
    }

    /**
     * la condition avant de lever X001 : une route `connected` qui ne lit pas la base est refusée (X001) aujourd'hui ;
     * si ce refus était retiré, elle compilerait sans export HTTP, et son manifeste la dirait `connecte` (l'hôte ne la
     * sert alors jamais sans badge). L'essai regarde les deux cas : il tombe si X001 est retirée SANS le reste
     * (serviceHttp qui laisserait un export HTTP, ou la ligne route qui ne dirait pas `connecte`).
     */
    public void testUneRouteConnectedQuiCalculeNEstJamaisServie() {
        String source = "table User {\n  id: Id\n  access read when id == me\n  access write when id == me\n"
                + "  access delete when never\n}\n"
                + "route GET /x connected -> Int {\n  return 1\n}\n"
                + "route GET /suivant (n: Int<0..1000>) -> Int {\n  return n + 1\n}\n";
        Resultat r = Compilateur.compilerTexte("connecte.lg", source, GenerateurSql.ROLE_APPLICATIF, true);
        if (r.moduleWasm() == null) {
            Verif.egal(List.of("X001@7"), Outils.codes(r), "une route connected qui ne lit pas : X001, à `connected`");
            return;
        }
        List<String> exports = exports(LecteurWasm.lire(r.moduleWasm()));
        Verif.vrai(!exports.contains("http GET /x"), "X001 levée : GET /x, connected, n'a pas d'export HTTP : " + exports);
        Verif.vrai(exports.contains("http GET /suivant"), "GET /suivant reste servie : " + exports);
        Verif.contient(r.manifeste(), "\nroute\tGET /x\t-\tInt\tconnecte\n", "X001 levée : la ligne route dit connecte");
    }

    /** Cent paramètres aux noms de 63 caractères : l'export HTTP passerait 64 Kio, la compilation le refuse en clair. */
    public void testUnExportHttpTropGrosEstRefuseEnClair() {
        StringBuilder longs = new StringBuilder("route GET /large (");
        StringBuilder courts = new StringBuilder("route GET /large (");
        for (int k = 0; k < 100; k++) {
            String n = String.format("p%02d", k);
            longs.append(k == 0 ? "" : ", ").append(n).append("x".repeat(60)).append(": Int");
            courts.append(k == 0 ? "" : ", ").append(n).append(": Int");
        }
        longs.append(") -> Int {\n  return p00").append("x".repeat(60)).append("\n}\n");
        courts.append(") -> Int {\n  return p00\n}\n");
        Verif.vrai(Compilateur.compilerTexte("large.lg", longs.toString()).erreurs().isEmpty(), "sans --http, la"
                + " route aux longs noms compile");
        Resultat r = Compilateur.compilerTexte("large.lg", longs.toString(), GenerateurSql.ROLE_APPLICATIF, true);
        Verif.egal(List.of(Codes.SORTIE_TROP_GROSSE + "@1"), Outils.codes(r), "avec --http : une seule erreur");
        Verif.contient(r.erreurs().get(0).message(), "ferait un export HTTP de ", "le message dit l'export HTTP");
        Verif.vrai(r.moduleWasm() == null && r.rapport() == null, "aucune sortie");
        Resultat c = Compilateur.compilerTexte("large.lg", courts.toString(), GenerateurSql.ROLE_APPLICATIF, true);
        Verif.vrai(c.erreurs().isEmpty() && c.moduleWasm() != null, "aux noms courts, la même route compile avec"
                + " --http : " + c.erreurs());
    }

    private String err;

    private int lancer(String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = Main.executer(args, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8));
        err = e.toString(StandardCharsets.UTF_8);
        return code;
    }

    /** La ligne de commande : `--http` écrit l'export HTTP dans le manifeste ; donné deux fois, l'usage (code 2). */
    public void testLaLigneDeCommandeAccepteHttpUneFois() {
        Path travail = Outils.dossierDeTravail("cli-http");
        String source = Outils.exemples().resolve("wasm").resolve("suivant.lg").toString();
        Path sortie = travail.resolve("sortie");
        Verif.egal(0, lancer("compiler", source, "--sortie", sortie.toString(), "--http"), "compiler avec --http : "
                + err);
        Verif.contient(Outils.lire(sortie.resolve("manifeste.txt")), "\nexport\thttp GET /suivant\tfonction\ti32,i32"
                + "\ti32,i32\n", "le manifeste écrit");
        Verif.egal(2, lancer("compiler", source, "--sortie", travail.resolve("deux").toString(), "--http", "--http"),
                "--http deux fois");
        Verif.contient(err, "[--http]", "l'usage est rappelé, avec l'option");
    }
}
