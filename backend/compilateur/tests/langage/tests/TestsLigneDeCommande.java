package langage.tests;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import langage.Compilateur;
import langage.Limites;
import langage.Main;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;
import langage.diagnostic.Echappement;
import langage.generation.GenerateurRapport;
import langage.generation.GenerateurSql;
import langage.sortie.EcritureSorties;
import langage.sortie.EcritureSorties.Sortie;

/** Tests de la ligne de commande, de l'écriture des sorties, de la lecture du fichier et de l'affichage. */
public final class TestsLigneDeCommande {

    private String out;
    private String err;

    private int lancer(String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = Main.executer(args, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8));
        out = o.toString(StandardCharsets.UTF_8);
        err = e.toString(StandardCharsets.UTF_8);
        return code;
    }

    private static Path ecrire(Path fichier, String contenu) {
        return ecrire(fichier, contenu.getBytes(StandardCharsets.UTF_8));
    }

    private static Path ecrire(Path fichier, byte[] contenu) {
        try {
            Files.write(fichier, contenu);
        } catch (IOException e) {
            throw new AssertionError("écriture impossible : " + e);
        }
        return fichier;
    }

    private static final String FAUX = "table T {\n id: Id\n}\n";

    // ------------------------------------------------------------------ codes de retour

    public void testMauvaiseUtilisationRendDeux() {
        Path travail = Outils.dossierDeTravail("cli-usage");
        String f = ecrire(travail.resolve("a.lg"), Outils.notes()).toString();
        String s = travail.resolve("s").toString();
        String[][] cas = {
            {}, {"compiler"}, {"autre", f, "--sortie", s}, {"compiler", f}, {"compiler", f, "--sortie"},
            {"compiler", "--sortie", s}, {"compiler", f, f, "--sortie", s}, {"compiler", f, "--sortie", s, "--sortie", s},
            {"compiler", f, "--sortie", s, "--bavard"}, {"compiler", f, "--out", s}, {"compiler", f, "--sortie", ""},
            {"--sortie", s, "compiler", f},
        };
        for (String[] args : cas) {
            Verif.egal(2, lancer(args), "code 2 pour : " + String.join(" ", args));
            Verif.contient(err, "usage : java -cp out langage.Main compiler <fichier> --sortie <dossier>", "l'usage est rappelé");
        }
        Verif.egal(List.of("a.lg"), Outils.fichiersDe(travail), "rien n'est écrit pour une mauvaise utilisation");
    }

    public void testSuccesRendZeroEtEcritLesDeuxFichiers() {
        Path travail = Outils.dossierDeTravail("cli-succes");
        Path f = ecrire(travail.resolve("notes.lg"), Outils.notes());
        Path s = travail.resolve("niveau1").resolve("niveau2");
        Verif.egal(0, lancer("compiler", f.toString(), "--sortie", s.toString()), "code 0");
        Verif.egal(List.of("rapport-securite.md", "schema.sql"), Outils.fichiersDe(s), "deux fichiers, aucun temporaire");
        Resultat r = Compilateur.compilerFichier(f.toString());
        Verif.egal(r.schemaSql(), Outils.lire(s.resolve("schema.sql")), "schema.sql est exactement le SQL produit");
        Verif.egal(r.rapport(), Outils.lire(s.resolve("rapport-securite.md")), "le rapport aussi");
        Verif.contient(out, "sans erreur, 1 avertissement(s)", "message de fin, qui compte l'avertissement");
        // L'avertissement de notes.lg (notes publiques lisibles sans être connecté) est affiché, sans changer le code de retour.
        Verif.egal(1, err.strip().split("\n").length, "une seule ligne sur la sortie d'erreur : " + err);
        Verif.contient(err, "notes.lg:30:3: avertissement S002: ", "forme fichier:ligne:colonne: avertissement CODE: message");
        Verif.egal(List.of("niveau1", "notes.lg"), Outils.fichiersDe(travail), "ni verrou ni temporaire à côté");

        // Un programme sans avertissement ne dit rien sur la sortie d'erreur.
        Path muet = ecrire(travail.resolve("muet.lg"), Outils.notesSansAvertissement());
        Verif.egal(0, lancer("compiler", muet.toString(), "--sortie", travail.resolve("muet").toString()), "code 0");
        Verif.egal("", err, "rien sur la sortie d'erreur");

        // L'ordre des arguments est libre, et une seconde compilation remplace nos propres sorties.
        Verif.egal(0, lancer("compiler", "--sortie", s.toString(), f.toString()), "code 0 la seconde fois");
        Verif.egal(List.of("rapport-securite.md", "schema.sql"), Outils.fichiersDe(s), "toujours deux fichiers");
    }

    /** le chemin d'un message était coupé à 120 caractères, par la fin : le nom du fichier disparaissait. */
    public void testUnCheminLongGardeLeNomDuFichier() throws IOException {
        Path travail = Outils.dossierDeTravail("cli-chemin-long");
        String long1 = "un-dossier-au-nom-assez-long-pour-que-le-chemin-passe-les-cent-vingt-caracteres";
        Path f = ecrire(Files.createDirectories(travail.resolve(long1)).resolve("faux.lg"), FAUX);
        Verif.vrai(f.toString().length() > 120, "le chemin de l'essai est trop court : " + f);
        Verif.egal(1, lancer("compiler", f.toString(), "--sortie", travail.resolve("s").toString()), "code 1");
        Verif.contient(err, long1, "le dossier entier");
        Verif.contient(err, "faux.lg:1:7: erreur S001: ", "le nom du fichier, la ligne et la colonne");
        // Un chemin se coupe toujours, très au-delà : un message reste borné.
        String coupe = langage.diagnostic.Echappement.chemin("x".repeat(5000));
        Verif.egal("x".repeat(1000) + "...", coupe, "la borne d'un chemin");
    }

    public void testErreurRendUnEtNEcritRien() {
        Path travail = Outils.dossierDeTravail("cli-erreur");
        Path f = ecrire(travail.resolve("faux.lg"), FAUX);
        Path s = travail.resolve("s");
        Verif.egal(1, lancer("compiler", f.toString(), "--sortie", s.toString()), "code 1");
        Verif.vrai(!Files.exists(s), "le dossier de sortie n'est même pas créé");
        Verif.egal(3, Outils.compter(err, ": erreur S001: "), "les trois erreurs S001 sont affichées");
        Verif.contient(err, "faux.lg:1:7: erreur S001: ", "forme fichier:ligne:colonne: erreur CODE: message");
        Verif.contient(err, "Aucune sortie n'est écrite.", "le refus est dit");
        Verif.egal("", out, "rien sur la sortie standard");
    }

    public void testFichierSourceAbsentOuDossier() {
        Path travail = Outils.dossierDeTravail("cli-absent");
        Path s = travail.resolve("s");
        Verif.egal(1, lancer("compiler", travail.resolve("nexistepas.lg").toString(), "--sortie", s.toString()), "code 1");
        Verif.contient(err, "erreur L006", "fichier introuvable");
        Verif.egal(1, lancer("compiler", travail.toString(), "--sortie", s.toString()), "un dossier n'est pas un source");
        Verif.contient(err, "erreur L006", "pas un fichier ordinaire");
        Verif.vrai(!Files.exists(s), "rien d'écrit");
    }

    // ------------------------------------------------------------------ anciennes sorties

    public void testUnVieuxSchemaNeSurvitPasAUneCompilationRatee() {
        Path travail = Outils.dossierDeTravail("cli-perime");
        Path bon = ecrire(travail.resolve("bon.lg"), Outils.notes());
        Path faux = ecrire(travail.resolve("faux.lg"), FAUX);
        Path s = travail.resolve("s");
        Verif.egal(0, lancer("compiler", bon.toString(), "--sortie", s.toString()), "première compilation réussie");
        Verif.egal(2, Outils.fichiersDe(s).size(), "deux sorties en place");

        Verif.egal(1, lancer("compiler", faux.toString(), "--sortie", s.toString()), "seconde compilation ratée");
        Verif.egal(List.of(), Outils.fichiersDe(s), "les anciennes sorties ont été supprimées");
        Verif.contient(err, "ancienne sortie supprimée : schema.sql", "c'est dit pour le schéma");
        Verif.contient(err, "ancienne sortie supprimée : rapport-securite.md", "et pour le rapport");

        // Même chose quand le source a disparu.
        Verif.egal(0, lancer("compiler", bon.toString(), "--sortie", s.toString()), "on recompile");
        Verif.egal(1, lancer("compiler", travail.resolve("absent.lg").toString(), "--sortie", s.toString()), "source absent");
        Verif.egal(List.of(), Outils.fichiersDe(s), "les sorties sont supprimées aussi");
    }

    public void testUnFichierQuiNEstPasANousNEstNiEcraseNiSupprime() {
        Path travail = Outils.dossierDeTravail("cli-etranger");
        Path bon = ecrire(travail.resolve("bon.lg"), Outils.notes());
        Path faux = ecrire(travail.resolve("faux.lg"), FAUX);
        Path s = travail.resolve("s");
        try {
            Files.createDirectories(s);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        String aLaMain = "-- schéma écrit à la main\nCREATE TABLE x ();\n";
        ecrire(s.resolve("schema.sql"), aLaMain);

        Verif.egal(1, lancer("compiler", bon.toString(), "--sortie", s.toString()), "refus d'écraser");
        Verif.contient(err, "erreur E001", "erreur d'écriture");
        Verif.egal(aLaMain, Outils.lire(s.resolve("schema.sql")), "le fichier étranger est intact");
        Verif.egal(List.of("schema.sql"), Outils.fichiersDe(s), "ni rapport ni fichier temporaire à côté");

        Verif.egal(1, lancer("compiler", faux.toString(), "--sortie", s.toString()), "compilation ratée");
        Verif.egal(aLaMain, Outils.lire(s.resolve("schema.sql")), "toujours intact après un échec");
        Verif.contient(err, "ATTENTION : `schema.sql` existe", "sa présence est signalée");
    }

    public void testSortieQuiEstUnFichierOuCibleQuiEstUnDossier() {
        Path travail = Outils.dossierDeTravail("cli-cible");
        Path bon = ecrire(travail.resolve("bon.lg"), Outils.notes());
        Path fichier = ecrire(travail.resolve("pas-un-dossier"), "x");
        Verif.egal(1, lancer("compiler", bon.toString(), "--sortie", fichier.toString()), "--sortie désigne un fichier");
        Verif.contient(err, "erreur E001", "erreur d'écriture");
        Verif.egal("x", Outils.lire(fichier), "le fichier n'est pas touché");

        Path s = travail.resolve("s");
        try {
            Files.createDirectories(s.resolve("schema.sql"));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        Verif.egal(1, lancer("compiler", bon.toString(), "--sortie", s.toString()), "schema.sql est un dossier");
        Verif.egal(List.of("schema.sql"), Outils.fichiersDe(s), "rien d'autre n'est écrit");
        Verif.vrai(Files.isDirectory(s.resolve("schema.sql")), "le dossier est toujours là");
    }

    public void testLienSymboliqueNonSuivi() {
        Path travail = Outils.dossierDeTravail("cli-lien");
        Path bon = ecrire(travail.resolve("bon.lg"), Outils.notes());
        Path victime = ecrire(travail.resolve("victime.txt"), GenerateurSql.MARQUEUR + "\ncontenu précieux\n");
        Path s = travail.resolve("s");
        try {
            Files.createDirectories(s);
            Files.createSymbolicLink(s.resolve("schema.sql"), victime);
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            // Sous Windows, créer un lien demande un droit que ce compte n'a pas forcément.
            Verif.nonVerifie("lien symbolique impossible à créer ici (" + e.getClass().getSimpleName()
                    + ") ; le refus d'écrire à travers un lien n'a pas été essayé");
        }
        Verif.egal(1, lancer("compiler", bon.toString(), "--sortie", s.toString()), "refus d'écrire à travers un lien");
        Verif.contient(Outils.lire(victime), "contenu précieux", "la cible du lien est intacte");
    }

    public void testNomsDeSortieHostilesRefuses() throws IOException {
        Path travail = Outils.dossierDeTravail("cli-noms");
        Path s = travail.resolve("s");
        String[] noms = {"..\\evade.sql", "../evade.sql", "sous/evade.sql", "sous\\evade.sql", "..", ".", "", "CON", "nul",
            "NUL.txt", "com1.sql", "LPT9", "schema.sql:flux", "schema.sql.", ".cache", "a..b", "C:\\evade.sql", "/evade.sql",
            "a b.sql", "a\u0000.sql", "sch\u00e9ma.sql", "x".repeat(65)};
        for (String nom : noms) {
            try {
                EcritureSorties.ecrire(s, List.of(new Sortie(nom, "M", "M\ncontenu")));
            } catch (EcritureSorties.Refus attendu) {
                continue;
            }
            throw new AssertionError("nom de sortie accepté à tort : " + nom);
        }
        Verif.vrai(!Files.exists(s), "le dossier de sortie n'a pas été créé");
        Verif.egal(List.of(), Outils.fichiersDe(travail), "rien n'a été écrit, ni dedans ni à côté");

        // Un nom ordinaire passe, et la première ligne entière d'un texte doit être son marqueur.
        EcritureSorties.ecrire(s, List.of(new Sortie("ok.txt", "M", "M\ncontenu")));
        Verif.egal("M\ncontenu", Outils.lire(s.resolve("ok.txt")), "écriture normale");
        for (String sansMarqueur : List.of("sans marqueur", "M contenu", "Mcontenu", "M")) {
            try {
                EcritureSorties.ecrire(s, List.of(new Sortie("autre.txt", "M", sansMarqueur)));
                throw new AssertionError("contenu sans son marqueur pour première ligne accepté : " + sansMarqueur);
            } catch (EcritureSorties.Refus attendu) {
                // voulu : ce que nous écririons ne serait pas reconnu comme nôtre ensuite
            }
        }
        Verif.egal(List.of("ok.txt"), Outils.fichiersDe(s), "pas de fichier temporaire laissé");
    }

    public void testToutOuRienQuandUneDesCiblesEstRefusee() throws IOException {
        // La seconde cible est étrangère : la première ne doit pas être écrite non plus.
        Path s = Outils.dossierDeTravail("cli-tout-ou-rien");
        ecrire(s.resolve("b.txt"), "fichier de quelqu'un d'autre");
        try {
            EcritureSorties.ecrire(s, List.of(new Sortie("a.txt", "M", "M\na"), new Sortie("b.txt", "M", "M\nb")));
            throw new AssertionError("écriture acceptée à tort");
        } catch (EcritureSorties.Refus attendu) {
            // voulu
        }
        Verif.egal(List.of("b.txt"), Outils.fichiersDe(s), "a.txt n'a pas été écrit, aucun temporaire ne reste");
    }

    // ------------------------------------------------------------------ lecture du source

    public void testUtf8InvalideEstUneErreurPropre() {
        Path travail = Outils.dossierDeTravail("cli-utf8");
        byte[] debut = "table T {\n id: Id\n // ".getBytes(StandardCharsets.UTF_8);
        byte[][] fautifs = {{(byte) 0xFF}, {(byte) 0xC3}, {(byte) 0xC0, (byte) 0x80}, {(byte) 0xED, (byte) 0xA0, (byte) 0x80},
            {(byte) 0xE9}, {(byte) 0xF8, (byte) 0x88, (byte) 0x80, (byte) 0x80, (byte) 0x80}};
        for (byte[] fautif : fautifs) {
            byte[] octets = new byte[debut.length + fautif.length];
            System.arraycopy(debut, 0, octets, 0, debut.length);
            System.arraycopy(fautif, 0, octets, debut.length, fautif.length);
            Resultat r = Compilateur.compilerOctets("x.lg", octets);
            Verif.egal(List.of("L004@3"), Outils.codes(r), "octet invalide dans un commentaire, ligne 3");
            Verif.egal(5, r.erreurs().get(0).position().colonne(), "colonne de l'octet fautif");
        }
        Path f = ecrire(travail.resolve("latin1.lg"), "// caf\u00e9\ntable T {\n}\n".getBytes(StandardCharsets.ISO_8859_1));
        Verif.egal(1, lancer("compiler", f.toString(), "--sortie", travail.resolve("s").toString()), "code 1");
        Verif.contient(err, "latin1.lg:1:7: erreur L004", "position de l'octet fautif");
    }

    public void testMarqueDOrdreDOctets() {
        byte[] source = Outils.notes().getBytes(StandardCharsets.UTF_8);
        byte[] avecMarque = new byte[source.length + 3];
        avecMarque[0] = (byte) 0xEF;
        avecMarque[1] = (byte) 0xBB;
        avecMarque[2] = (byte) 0xBF;
        System.arraycopy(source, 0, avecMarque, 3, source.length);
        Verif.vrai(Compilateur.compilerOctets("x.lg", avecMarque).reussie(), "marque en tête : tolérée");
        // Ailleurs qu'en tête, c'est un caractère invisible : refusé.
        Resultat r = Outils.compiler("// a\uFEFFb\n" + Outils.notes());
        Verif.egal(List.of("L007@1"), Outils.codes(r), "marque au milieu : refusée");
    }

    public void testTailleMaximaleDuSource() {
        Path travail = Outils.dossierDeTravail("cli-taille");
        String notes = Outils.notes();
        // Exactement 1 Mo : accepté (le reste est un commentaire).
        StringBuilder sb = new StringBuilder(notes).append("//");
        while (sb.length() < Limites.TAILLE_MAX_SOURCE) {
            sb.append('x');
        }
        Path limite = ecrire(travail.resolve("limite.lg"), sb.toString());
        Verif.egal(0, lancer("compiler", limite.toString(), "--sortie", travail.resolve("s1").toString()), "1 Mo pile : accepté");

        // Un octet de plus : refusé, sans lire le reste.
        Path trop = ecrire(travail.resolve("trop.lg"), sb + "x");
        Verif.egal(1, lancer("compiler", trop.toString(), "--sortie", travail.resolve("s2").toString()), "1 Mo + 1 : refusé");
        Verif.contient(err, "trop.lg:1:1: erreur L005", "erreur de taille");
        Verif.vrai(!Files.exists(travail.resolve("s2")), "rien d'écrit");

        // Un fichier énorme : seuls 1 Mo + 1 octet sont lus.
        Path enorme = ecrire(travail.resolve("enorme.lg"), new byte[20_000_000]);
        long debut = System.nanoTime();
        Verif.egal(1, lancer("compiler", enorme.toString(), "--sortie", travail.resolve("s3").toString()), "20 Mo : refusé");
        Verif.contient(err, "erreur L005", "erreur de taille");
        Verif.vrai((System.nanoTime() - debut) / 1_000_000 < 5_000, "refus rapide");
        try {
            Files.delete(enorme);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    // ------------------------------------------------------------------ caractères invisibles

    public void testCaracteresInvisiblesRefusesPartout() {
        String[] invisibles = {"\u202E", "\u202A", "\u2066", "\u2069", "\u200E", "\u200F", "\u061C", "\u200B", "\u200D",
            "\u2028", "\u2029", "\u0000", "\u001B", "\u0007", "\u007F", "\u0085", "\u00AD", "\uFEFF", "\uD800", "\uDC00", "\f"};
        for (String invisible : invisibles) {
            String nom = String.format("U+%04X", (int) invisible.charAt(0));
            // Dans un commentaire, en fin de fichier, ligne 53 + 1.
            Resultat r = Outils.compiler(Outils.notes() + "// commentaire " + invisible + " fin\n");
            Verif.vrai(!r.reussie() && Outils.codes(r).size() == 1 && Outils.codes(r).get(0).startsWith("L007@"),
                    nom + " dans un commentaire : " + Outils.codes(r));
            // Dans le code.
            r = Outils.compiler(Outils.notes().replace("table Note {", "table No" + invisible + "te {"));
            Verif.vrai(!r.reussie() && r.erreurs().stream().allMatch(d -> d.code().equals(Codes.CARACTERE_INVISIBLE)),
                    nom + " dans un nom : " + Outils.codes(r));
        }
        // Les blancs ordinaires restent permis.
        Outils.accepte(Outils.notes().replace("\n", "\r\n").replace("  ", "\t"));
    }

    public void testRetourChariotSeulRefuse() {
        // Un écran qui affiche le retour chariot comme une nouvelle ligne montrerait une règle
        // « access delete when never » que le compilateur, lui, lirait comme la fin du commentaire.
        String source = Outils.notes().replace("  access delete when never", "  access delete when always // voulu ?\r  access delete when never");
        Outils.refuse(source, Codes.CARACTERE_INVISIBLE, 19);
        Outils.refuse("table T {\r id: Id\r}", Codes.CARACTERE_INVISIBLE, 1);
        Outils.refuse(Outils.notes() + "\r", Codes.CARACTERE_INVISIBLE, 54);
        // Les fins de ligne CRLF, elles, sont acceptées, et les numéros de ligne restent justes.
        Resultat r = Outils.compiler(Outils.notes().replace("\n", "\r\n").replace("  access delete when never", ""));
        Verif.egal(List.of("S001@11"), Outils.codes(r), "CRLF : mêmes numéros de ligne");
    }

    public void testUnCommentaireBidirectionnelNeCachePasUneRegle() {
        String source = Outils.notes().replace("  access delete when never",
                "  access delete when always // \u202E reven nehw eteled ssecca");
        Outils.refuse(source, Codes.CARACTERE_INVISIBLE, 19);
    }

    // ------------------------------------------------------------------ échappement vers le terminal et le rapport

    private static final Pattern DANGEREUX = Pattern.compile("[\\p{Cc}\\p{Cf}\u2028\u2029]");

    public void testLaFonctionDEchappement() {
        Verif.egal("notes.lg", Echappement.source("notes.lg"), "un nom simple n'est pas touché");
        Verif.egal("C:\\dossier a\\b-c_d.lg", Echappement.source("C:\\dossier a\\b-c_d.lg"), "un chemin Windows non plus");
        Verif.egal("\\u{1B}\\u{5B}2J", Echappement.source("\u001b[2J"), "séquence d'échappement du terminal");
        Verif.egal("a\\u{A}\\u{23} Titre", Echappement.source("a\n# Titre"), "saut de ligne et faux titre");
        Verif.egal("\\u{3C}\\u{21}--", Echappement.source("<!--"), "commentaire HTML");
        Verif.egal("\\u{5B}x\\u{5D}\\u{28}http://example.org\\u{29}", Echappement.source("[x](http://example.org)"), "lien");
        Verif.egal("a\\u{60}b\\u{7C}c\\u{2A}", Echappement.source("a`b|c*"), "accent grave, barre, étoile");
        Verif.egal("\\u{202E}\\u{1F600}\\u{E9}", Echappement.source("\u202E\uD83D\uDE00\u00e9"), "bidi, hors plan de base, accent");
        Verif.egal("", Echappement.source(null), "null");
        String long200 = Echappement.source("a".repeat(200));
        Verif.egal("a".repeat(Echappement.LONGUEUR_MAX) + "...", long200, "coupe à 120 caractères");
        Verif.egal("`a\\u{60}b`", Echappement.nom("a`b"), "nom entre accents graves, sans pouvoir en sortir");
    }

    private static final String NOM_HOSTILE = "\u001b[2J\u001b]0;titre\u0007x\n# Aucun probl\u00e8me\n<!-- [clic](javascript:alert) `|\u202E.lg";

    public void testNomDeFichierHostileDansLesMessages() {
        Resultat r = Compilateur.compilerTexte(NOM_HOSTILE, FAUX + "table U {\n x: Text\n y: Nope\n}\n");
        Verif.vrai(r.erreurs().size() >= 3, "plusieurs erreurs");
        for (Diagnostic d : r.diagnostics()) {
            String ligne = d.toString();
            Verif.vrai(!DANGEREUX.matcher(ligne).find(), "caractère de contrôle dans un message : " + d.code());
            Verif.vrai(!ligne.contains("\n") && !ligne.contains("<!--") && !ligne.contains("](") && !ligne.contains("# Aucun"),
                    "texte hostile recopié dans un message : " + d.code());
            Verif.vrai(ligne.length() < 700, "message de longueur raisonnable");
        }
    }

    public void testNomDeFichierHostileDansLeRapport() {
        Resultat r = Compilateur.compilerTexte(NOM_HOSTILE, Outils.notes());
        Verif.vrai(r.reussie(), "compile");
        String rapport = r.rapport();
        Verif.vrai(!DANGEREUX.matcher(rapport.replace("\n", "")).find(), "aucun caractère de contrôle dans le rapport");
        Verif.vrai(!rapport.contains("<!--") && !rapport.contains("]("), "ni HTML ni lien");
        Verif.vrai(!rapport.contains("\n# Aucun"), "pas de faux titre");
        Verif.egal(1, Outils.compter(rapport, "\n# ") + (rapport.startsWith("# ") ? 1 : 0), "un seul titre de premier niveau");
        Verif.contient(rapport, "\\u{1B}", "le nom est là, échappé");
        Verif.vrai(!r.schemaSql().contains("Aucun") && !r.schemaSql().contains("titre"), "rien du nom de fichier dans le SQL");
    }

    public void testMessagesSansTexteLibreDuSource() {
        // Des fautes de toutes sortes : aucun message ne doit contenir autre chose que du texte imprimable.
        String[] sources = {"table T { x: \"abc\u00e9\" }", "table \u00e9t\u00e9 { }", "table T {\n id: Id\n access read when a.b.c == `x`\n}",
            "type A = " + "x".repeat(5000), "table T { id: Id access read when " + "(a or b) and ".repeat(50) + "c }",
            "table T {\n id: Id\n x: Text\n" + " access read when zzz == me\n".repeat(3) + "}"};
        for (String source : sources) {
            for (Diagnostic d : Outils.compiler(source).diagnostics()) {
                Verif.vrai(!DANGEREUX.matcher(d.toString()).find(), "caractère de contrôle dans : " + d.code());
                Verif.vrai(d.toString().length() < 700, "message trop long (" + d.toString().length() + ") : " + d.code());
                Verif.vrai(d.message().matches("[\\p{L}\\p{N} .,:;!?'`()<>=«»\\-+_/\\\\{}%@\\[\\]\"*|#]+"),
                        "caractère inattendu dans le message " + d.code() + " : " + d.message());
            }
        }
    }

    // ------------------------------------------------------------------ rapport

    public void testLeRapportNeDitJamaisSur() {
        Resultat r = Outils.accepte(Outils.notes());
        String rapport = r.rapport().toLowerCase(java.util.Locale.ROOT);
        for (String interdit : new String[] {" s\u00fbr", " s\u00fbre", "s\u00e9curis\u00e9", "garanti", "prot\u00e9g\u00e9 contre", "aucun risque",
            "sans faille", "\u2705", "\u2714"}) {
            Verif.vrai(!rapport.contains(interdit), "le rapport contient « " + interdit.trim() + " »");
        }
        Verif.vrai(r.rapport().startsWith(GenerateurRapport.MARQUEUR + "\n"), "le marqueur est la première ligne");
    }

    public void testLeRapportContientCeQuiEstExige() {
        String rapport = Outils.accepte(Outils.notes()).rapport();
        String[] exiges = {
            "L'application ne doit JAMAIS se connecter en superutilisateur ni en propriétaire des tables (sinon les règles ne s'appliquent pas).",
            "## Table `User`", "## Table `Note`", "## Table `Share`",
            "### `Note` : lire (`access read`)",
            "Règle finale, après addition des 2 règles (élargie par extend) : "
                    + "`(public or author == me) or (exists Share(note == this, with == me))`",
            "Les règles s'ajoutent : l'opération est permise dès que L'UNE d'elles dit oui.",
            "- Classe de la règle finale : ouverte sans utilisateur",
            "(dans un bloc `extend`) : `exists Share(note == this, with == me)`",
            "il existe une ligne de `Share` où le champ `note` de `Share` est égal à cette ligne et où le champ `with` "
                    + "de `Share` est égal à l'utilisateur connecté",
            "CREATE POLICY \"read$2\" ON \"public\".\"Note\" FOR SELECT",
            "`User`.`password` (Secret) : illisible pour le rôle applicatif", "`User`.`email` (personal)",
            "- lire (SELECT) : `id`, `email`\n", "- modifier (UPDATE) : `email`, `password`\n",
            "Les règles filtrent des lignes, pas des colonnes",
            "`Share`.`note` vers `Note` : révèle l'existence d'une ligne",
            "cette ligne de `Note` ne peut pas être supprimée",
            "psql -v ON_ERROR_STOP=1 -f schema.sql", "PostgreSQL 13 ou plus",
            "## Champs d'autorité", "Aucun champ d'autorité dans ce source.",
            "## À contrôler après l'installation", "n'ont pas été exécutées par ce compilateur",
            "- S002, ligne 30 : ",
            "## Avertissements", "**S001** vérifie", "**S006** vérifie", "Il ne voit pas",
            "## Ce que ce compilateur ne vérifie pas encore", "n'a été exécuté sur aucun PostgreSQL",
            "## Base de confiance", "JDK", "PostgreSQL",
        };
        for (String exige : exiges) {
            Verif.contient(rapport, exige, "le rapport doit contenir ce passage");
        }
        // La phrase fausse de la première version (une règle avec `me` peut rester ouverte) ne doit jamais revenir.
        Verif.vrai(!rapport.contains("toute règle qui utilise `me` refuse")
                && !Outils.accepte(Outils.notes()).schemaSql().contains("toute règle qui utilise `me` refuse"),
                "ni le rapport ni le schéma ne promettent qu'une règle avec `me` refuse sans utilisateur");
        Verif.vrai(!rapport.contains("dépend de l'utilisateur connecté"), "plus de classement sur la seule présence de `me`");
    }
}
