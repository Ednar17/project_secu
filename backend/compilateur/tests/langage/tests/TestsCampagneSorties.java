package langage.tests;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

import langage.Compilateur;
import langage.Main;
import langage.Resultat;
import langage.diagnostic.Diagnostic;
import langage.generation.GenerateurRapport;
import langage.generation.GenerateurSql;
import langage.generation.GenerateurWasm;
import langage.sortie.EcritureSorties;
import langage.sortie.EcritureSorties.Sortie;

/** La campagne sur les fichiers de sortie du compilateur. */
public final class TestsCampagneSorties {

    private String out;
    private String err;

    private int lancer(Function<String, Resultat> compilation, String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = Main.executer(args, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8), compilation);
        out = o.toString(StandardCharsets.UTF_8);
        err = e.toString(StandardCharsets.UTF_8);
        return code;
    }

    private static Path ecrire(Path fichier, byte[] contenu) {
        try {
            Files.createDirectories(fichier.getParent());
            return Files.write(fichier, contenu);
        } catch (IOException e) {
            throw new AssertionError("écriture impossible : " + e);
        }
    }

    private static Path ecrire(Path fichier, String contenu) {
        return ecrire(fichier, contenu.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Une écriture coupée entre deux fichiers (ici le rapport, à nous mais devenu en lecture seule pendant la compilation :
     * Windows refuse de le remplacer) ne laisse ni le schéma déjà posé, ni fichier temporaire.
     */
    public void testUneEcritureCoupeeNeLaissePasUnSchemaSansSonRapport() {
        Path travail = Outils.dossierDeTravail("campagne-coupee");
        Path source = ecrire(travail.resolve("notes.lg"), Outils.notes());
        Path s = travail.resolve("s");
        Path rapport = ecrire(s.resolve("rapport-securite.md"), GenerateurRapport.MARQUEUR + "\nancien\n");
        int code = lancer(chemin -> {
            ecrire(rapport, GenerateurRapport.MARQUEUR + "\nposé pendant la compilation\n");
            Verif.vrai(rapport.toFile().setReadOnly(), "lecture seule");
            return Compilateur.compilerFichier(chemin);
        }, "compiler", source.toString(), "--sortie", s.toString());
        try {
            if (code == 0) {
                Verif.nonVerifie("ce système remplace un fichier en lecture seule : l'écriture n'a pas été coupée");
            }
            Verif.egal(1, code, "refusé");
            Verif.contient(err, "erreur E001: ", "l'erreur d'écriture");
            Verif.contient(err, "ancienne sortie supprimée : rapport-securite.md", "ce qui a été retiré avant de compiler est dit");
            Verif.contient(err, "Compilation refusée : les sorties n'ont pas pu être écrites.", "la fin");
            Verif.egal("", out, "aucun succès annoncé");
            Verif.egal(Files.exists(rapport), err.contains("ATTENTION : le dossier de sortie peut contenir un schéma sans son "
                    + "rapport."), "un fichier qui n'a pas pu être retiré est dit");
            Verif.vrai(!Files.exists(s.resolve("schema.sql")), "le schéma ne reste pas sans son rapport : " + Outils.fichiersDe(s));
            Verif.vrai(Outils.fichiersDe(s).stream().allMatch(f -> f.equals("rapport-securite.md")), "ni temporaire, ni verrou : "
                    + Outils.fichiersDe(s));
        } finally {
            rapport.toFile().setWritable(true);
        }
    }

    /** Ce qui n'est pas à nous, à un octet près : laissé en place, et dit ; ce qui est à nous part. */
    public void testLeMarqueurEstTouteLaPremiereLigne() {
        Path travail = Outils.dossierDeTravail("campagne-marqueur");
        Path source = ecrire(travail.resolve("faux.lg"), "table T {\n id: Id\n}\n");
        Path s = travail.resolve("s");
        Path schema = s.resolve("schema.sql");
        for (String fin : new String[] {"", "\r", "\rX", "X\n", " \n", "\n", "\r\n", "\nreste", "\r\nreste"}) {
            ecrire(schema, GenerateurSql.MARQUEUR + fin);
            Verif.egal(1, lancer(null, "compiler", source.toString(), "--sortie", s.toString()), "le source est refusé");
            boolean aNous = fin.startsWith("\n") || fin.startsWith("\r\n");
            String quoi = "marqueur suivi de `" + fin.replace("\r", "\\r").replace("\n", "\\n") + "`";
            Verif.egal(!aNous, Files.exists(schema), quoi);
            Verif.egal(aNous ? 1 : 0, Outils.compter(err, "ancienne sortie supprimée : schema.sql"), quoi + " : " + err);
            Verif.egal(aNous ? 0 : 1, Outils.compter(err, "ATTENTION : "), quoi + " : une ligne pour lui, aucune pour les absents");
        }
        // Un binaire : le début des octets suffit, même s'il n'y a rien après.
        Path module = ecrire(s.resolve("module.wasm"), GenerateurWasm.marqueurWasm());
        Verif.egal(1, lancer(null, "compiler", source.toString(), "--sortie", s.toString()), "le source est refusé");
        Verif.vrai(!Files.exists(module), "le marqueur du module, seul : à nous");
    }

    /** Un dossier de sortie qui n'existait pas au départ se verrouille aussi : une autre compilation peut l'avoir créé entre-temps. */
    public void testUnDossierNeufSeVerrouilleAussi() {
        Path travail = Outils.dossierDeTravail("campagne-verrou");
        Path source = ecrire(travail.resolve("notes.lg"), Outils.notes());
        Path s = travail.resolve("s");
        EcritureSorties.Verrou[] autre = new EcritureSorties.Verrou[1];
        int code = lancer(chemin -> {
            try {
                Files.createDirectories(s);
                autre[0] = EcritureSorties.verrouiller(s);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            return Compilateur.compilerFichier(chemin);
        }, "compiler", source.toString(), "--sortie", s.toString());
        List<String> fichiers = Outils.fichiersDe(s);
        autre[0].close();
        Verif.egal(1, code, "refusé");
        Verif.contient(err, "Une autre compilation est en cours vers ce dossier de sortie", "pourquoi");
        Verif.egal(List.of(EcritureSorties.NOM_DU_VERROU), fichiers, "rien n'est écrit à côté de l'autre");
    }

    /** Un nom de sortie : chaque borne de ce qui est permis, et le caractère d'à côté. */
    public void testLesNomsDeSortieAuBordDesPlages() throws IOException {
        Path s = Outils.dossierDeTravail("campagne-noms").resolve("s");
        for (String nom : new String[] {"AZaz09-_.txt", "a", "x".repeat(64)}) {
            EcritureSorties.ecrire(s, List.of(new Sortie(nom, "M", "M\n")));
            Verif.vrai(Files.exists(s.resolve(nom)), nom);
            EcritureSorties.ecrire(s, List.of(new Sortie(nom, "M", "M\nneuf")));
            Verif.egal("M\nneuf", Outils.lire(s.resolve(nom)), nom + " : à nous, donc remplacé");
        }
        for (String c : new String[] {"@", "[", "`", "{", ";", ",", "=", "~", "^"}) {
            try {
                EcritureSorties.ecrire(s, List.of(new Sortie("a" + c + "b", "M", "M\n")));
            } catch (EcritureSorties.Refus attendu) {
                continue;
            }
            throw new AssertionError("nom accepté à tort : a" + c + "b");
        }
    }

    /** Une option inconnue à la place du fichier, un fichier vide, un chemin impossible : le code et la phrase. */
    public void testDesArgumentsImpossibles() {
        Path travail = Outils.dossierDeTravail("campagne-arguments");
        String f = ecrire(travail.resolve("a.lg"), Outils.notes()).toString();
        String s = travail.resolve("s").toString();
        String usage = "usage : java -cp out langage.Main compiler <fichier> --sortie <dossier>";
        for (String[] args : new String[][] {{"compiler", "--bavard", "--sortie", s}, {"compiler", "", "--sortie", s},
            {"compiler", f, "--sortie", s, "--role", "a b"}, {"compiler", f, "--sortie", "a\u0000b"}, {"lot", "--bavard"},
            {"lot"}, {"lot", "a\u0000b"}, {"compiler", f, "--sortie", s, "--http", "--http"},
            {"compiler", f, "--sortie", s, "--role"}, {"compiler", f, "--sortie", s, "--role", "a", "--role", "b"}}) {
            Verif.egal(2, lancer(null, args), String.join(" ", args));
            Verif.egal(1, Outils.compter(err, usage), String.join(" ", args) + " : l'usage, une fois");
            Verif.egal("", out, "rien d'autre");
        }
        lancer(null, "compiler", f, "--sortie", "a\u0000b");
        Verif.contient(err, "Le dossier donné à --sortie n'est pas un chemin valide.", "le dossier impossible");
        Verif.egal(List.of("a.lg"), Outils.fichiersDe(travail), "rien n'est écrit");
        for (String[] c : new String[][] {{"a\u0000b", "Ce chemin de fichier n'est pas valide."},
            {travail.toString(), "Fichier source introuvable, ou ce n'est pas un fichier ordinaire. Vérifie le chemin."},
            {travail.resolve("absent.lg").toString(), "Fichier source introuvable, ou ce n'est pas un fichier ordinaire. Vérifie le "
                    + "chemin."}}) {
            Resultat r = Compilateur.compilerFichier(c[0]);
            Verif.egal(List.of("L006@1"), Outils.codes(r), c[1]);
            Verif.egal(c[1], r.erreurs().get(0).message(), "le message");
        }
    }

    /** Un dossier de sortie qui ne peut pas servir : rien n'est compilé, et l'écran dit ce qui peut rester là. */
    public void testUnDossierDeSortieInutilisable() {
        Path travail = Outils.dossierDeTravail("campagne-inutilisable");
        String f = ecrire(travail.resolve("a.lg"), Outils.notes()).toString();
        Path s = ecrire(travail.resolve("s"), "un fichier");
        int code = lancer(chemin -> {
            throw new AssertionError("compilé malgré tout");
        }, "compiler", f, "--sortie", s.toString());
        Verif.egal(1, code, "refusé");
        Verif.contient(err, "Le chemin donné à --sortie existe et n'est pas un dossier.", "pourquoi");
        Verif.contient(err, "Compilation refusée : le dossier de sortie n'est pas utilisable. ATTENTION : s'il contient un ancien "
                + "schéma, celui-ci ne correspond peut-être plus au source.", "la fin");
        Verif.egal("un fichier", Outils.lire(s), "intact");
    }

    /** Un dossier nommé comme le verrou, un source sans dossier au-dessus de lui ou dans un dossier absent : refusés proprement. */
    public void testDesCheminsQuiManquentDeQuelqueChose() throws IOException {
        Path travail = Outils.dossierDeTravail("campagne-chemins");
        String f = ecrire(travail.resolve("a.lg"), Outils.notes()).toString();
        Path s = travail.resolve("s");
        Files.createDirectories(s);
        for (String absent : new String[] {travail.getRoot().toString(), travail.resolve("absent").resolve("a.lg").toString()}) {
            Verif.egal(1, lancer(null, "compiler", absent, "--sortie", s.toString()), absent);
            Verif.contient(err, "erreur L006: Fichier source introuvable, ou ce n'est pas un fichier ordinaire.", absent);
        }
        Files.createDirectories(s.resolve(EcritureSorties.NOM_DU_VERROU));
        Verif.egal(1, lancer(null, "compiler", f, "--sortie", s.toString()), "refusé");
        Verif.contient(err, "`langage.verrou` existe dans le dossier de sortie et n'est pas un verrou de ce compilateur", "pourquoi");
        Verif.egal(List.of(EcritureSorties.NOM_DU_VERROU), Outils.fichiersDe(s), "rien n'est écrit, rien n'est retiré");
    }

    /** Un lot : un dossier nommé en `.lg` n'est pas un source ; la dernière colonne est la durée, en millisecondes. */
    public void testUnDossierNommeCommeUnSourceNEstPasDuLot() throws IOException {
        Path travail = Outils.dossierDeTravail("campagne-lot");
        ecrire(travail.resolve("a.lg"), Outils.notes());
        Files.createDirectories(travail.resolve("dossier.lg"));
        Verif.egal(0, lancer(null, "lot", travail.toString()), err);
        String[] colonnes = out.strip().split("\t");
        Verif.egal("a.lg", colonnes[0], "le seul fichier : " + out);
        Verif.egal(1, Outils.compter(out, "\n"), "une ligne : " + out);
        long duree = Long.parseLong(colonnes[colonnes.length - 1]);
        Verif.vrai(duree >= 0 && duree < 60_000, "la durée d'une compilation : " + duree);
    }

    /** Un résultat à moitié fait ne peut pas exister : ni sortie à côté d'une erreur, ni module sans son listing ou son manifeste. */
    public void testUnResultatIncoherentEstRefuse() {
        List<Diagnostic> faute = Outils.compiler("table").diagnostics();
        byte[] m = {0};
        new Resultat(List.of(), "s", "r");
        new Resultat(List.of(), null, "r", m, "w", "f");
        new Resultat(List.of(), "s", "r", m, "w", "f");
        new Resultat(faute, null, null);
        Object[][] refuses = {
            {faute, "s", null, null, null, null}, {faute, null, "r", null, null, null}, {faute, null, null, m, null, null},
            {faute, null, null, null, "w", null}, {faute, null, null, null, null, "f"},
            {List.of(), "s", null, null, null, null}, {List.of(), null, "r", null, null, null}, {List.of(), "s", "r", m, null, "f"},
            {List.of(), "s", "r", null, "w", null}, {List.of(), "s", "r", m, "w", null}, {List.of(), "s", "r", null, null, "f"}};
        for (Object[] r : refuses) {
            try {
                @SuppressWarnings("unchecked")
                List<Diagnostic> diagnostics = (List<Diagnostic>) r[0];
                new Resultat(diagnostics, (String) r[1], (String) r[2], (byte[]) r[3], (String) r[4], (String) r[5]);
            } catch (IllegalStateException attendu) {
                continue;
            }
            throw new AssertionError("résultat incohérent accepté : " + java.util.Arrays.asList(r).subList(1, 6));
        }
    }

    /** Sans l'option `--http`, aucune entrée du compilateur ne l'invente. */
    public void testAucuneEntreeNInventeLOptionHttp() {
        String source = "route GET /un -> Int { return 1 }\n";
        String attendu = Compilateur.compilerTexte("a.lg", source, "langage_app", false).moduleWat();
        Verif.vrai(!attendu.equals(Compilateur.compilerTexte("a.lg", source, "langage_app", true).moduleWat()), "l'option change le module");
        Verif.egal(attendu, Compilateur.compilerTexte("a.lg", source, "langage_app").moduleWat(), "compilerTexte");
        Verif.egal(attendu, Compilateur.compilerOctets("a.lg", source.getBytes(StandardCharsets.UTF_8), "langage_app").moduleWat(),
                "compilerOctets");
    }

    /** Une sortie nommée `schema.sql` qui est un dossier : pas à nous, donc ni ouverte, ni remplacée. */
    public void testUneCibleQuiEstUnDossierNEstPasANous() throws IOException {
        Path travail = Outils.dossierDeTravail("campagne-cible");
        String f = ecrire(travail.resolve("a.lg"), Outils.notes()).toString();
        Path s = travail.resolve("s");
        Files.createDirectories(s.resolve("schema.sql"));
        Verif.egal(1, lancer(null, "compiler", f, "--sortie", s.toString()), "refusé");
        Verif.contient(err, "`schema.sql` existe déjà dans le dossier de sortie et n'a pas été produit par ce compilateur", "pourquoi");
        Verif.egal(List.of("schema.sql"), Outils.fichiersDe(s), "rien d'autre n'est écrit");
    }

    /** Les deux rappels d'une réussite : celui du schéma s'il y a un schéma, celui du module s'il y a un module. */
    public void testLesRappelsDUneReussite() {
        Path travail = Outils.dossierDeTravail("campagne-rappels");
        for (String[] c : new String[][] {{"notes", Outils.notes(), "1", "0"}, {"un", "route GET /un -> Int { return 1 }\n", "0", "1"}}) {
            String f = ecrire(travail.resolve(c[0] + ".lg"), c[1]).toString();
            Verif.egal(0, lancer(null, "compiler", f, "--sortie", travail.resolve(c[0]).toString()), c[0]);
            Verif.egal(c[2], "" + Outils.compter(out, "Rappel : schema.sql n'a été testé contre aucun PostgreSQL."), c[0] + " : " + out);
            Verif.egal(c[3], "" + Outils.compter(out, "Rappel : module.wasm n'a été chargé dans aucun moteur"), c[0] + " : " + out);
        }
    }
}
