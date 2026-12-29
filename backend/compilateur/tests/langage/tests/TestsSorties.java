package langage.tests;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import langage.Compilateur;
import langage.Main;
import langage.Resultat;
import langage.generation.GenerateurSql;
import langage.sortie.EcritureSorties;

/**
 * Le dossier de sortie, vu comme ce qu'il est : un endroit où le compilateur supprime et remplace
 * des fichiers. Il ne doit jamais y supprimer le source, jamais y laisser un vieux schéma après
 * une panne, jamais y écrire en même temps qu'une autre compilation, jamais y suivre un lien.
 */
public final class TestsSorties {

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

    private int lancer(String... args) {
        return lancer(Compilateur::compilerFichier, args);
    }

    private static Path ecrire(Path fichier, String contenu) {
        try {
            Files.createDirectories(fichier.getParent());
            Files.write(fichier, contenu.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AssertionError("écriture impossible : " + e);
        }
        return fichier;
    }

    private static final List<String> LES_DEUX = List.of("rapport-securite.md", "schema.sql");

    /** Un dossier de travail avec notes.lg, et un dossier de sortie `s` déjà rempli par une compilation réussie. */
    private Path prepare(String nom) {
        Path travail = Outils.dossierDeTravail(nom);
        Path source = ecrire(travail.resolve("notes.lg"), Outils.notes());
        Verif.egal(0, lancer("compiler", source.toString(), "--sortie", travail.resolve("s").toString()), "compilation de départ");
        Verif.egal(LES_DEUX, Outils.fichiersDe(travail.resolve("s")), "les deux sorties sont en place, sans verrou resté là");
        return travail;
    }

    // ------------------------------------------------------------------ le source n'est jamais supprimé

    public void testDonnerUneSortieCommeSourceNeLaSupprimePas() {
        Path travail = prepare("sorties-source-sortie");
        Path s = travail.resolve("s");
        String schema = Outils.lire(s.resolve("schema.sql"));
        String rapport = Outils.lire(s.resolve("rapport-securite.md"));
        for (String nom : LES_DEUX) {
            Verif.egal(1, lancer("compiler", s.resolve(nom).toString(), "--sortie", s.toString()), "refusé : " + nom);
            Verif.contient(err, "erreur E001: ", "erreur d'écriture, avant toute lecture");
            Verif.contient(err, "rien n'a été lu, écrit ni supprimé", "et c'est dit");
            Verif.egal("", out, "aucun succès annoncé");
            Verif.egal(LES_DEUX, Outils.fichiersDe(s), "rien n'a disparu");
            Verif.egal(schema, Outils.lire(s.resolve("schema.sql")), "schema.sql est intact");
            Verif.egal(rapport, Outils.lire(s.resolve("rapport-securite.md")), "le rapport aussi");
        }
    }

    public void testUnSourceQuiPorteLeNomDUneSortieEstRefusePartout() {
        // Même vers un autre dossier, et quelle que soit la casse (Windows ne la distingue pas).
        Path travail = Outils.dossierDeTravail("sorties-nom");
        for (String nom : new String[] {"schema.sql", "Schema.SQL", "rapport-securite.md", "RAPPORT-SECURITE.MD", "langage.verrou"}) {
            Path source = ecrire(travail.resolve("ailleurs").resolve(nom), Outils.notes());
            Verif.egal(1, lancer("compiler", source.toString(), "--sortie", travail.resolve("s").toString()), "refusé : " + nom);
            Verif.contient(err, "erreur E001: Le fichier source porte le nom d'une sortie", "le message dit pourquoi : " + nom);
            Verif.egal(Outils.notes(), Outils.lire(source), "le source est intact");
            Verif.vrai(!Files.exists(travail.resolve("s")), "le dossier de sortie n'est pas créé");
        }
    }

    public void testUnSourceDansLeDossierDeSortieEstRefuse() {
        Path travail = prepare("sorties-dedans");
        Path s = travail.resolve("s");
        Path dedans = ecrire(s.resolve("notes.lg"), Outils.notes());
        String schema = Outils.lire(s.resolve("schema.sql"));
        // Le même dossier, écrit de quatre façons.
        String[] ecritures = {s.toString(), s.resolve("..").resolve("s").toString(), s + java.io.File.separator,
            s.resolve(".").toString()};
        for (String sortie : ecritures) {
            Verif.egal(1, lancer("compiler", dedans.toString(), "--sortie", sortie), "refusé pour --sortie " + sortie);
            Verif.contient(err, "erreur E001: Le fichier source est dans le dossier de sortie", "le message dit pourquoi");
            Verif.egal(List.of("notes.lg", "rapport-securite.md", "schema.sql"), Outils.fichiersDe(s), "rien n'a bougé");
            Verif.egal(schema, Outils.lire(s.resolve("schema.sql")), "l'ancien schéma n'est pas supprimé avant le refus");
        }
        // Un sous-dossier du dossier du source reste permis : c'est l'usage normal.
        Verif.egal(0, lancer("compiler", dedans.toString(), "--sortie", s.resolve("gen").toString()), "sous-dossier : accepté");
        Verif.egal(LES_DEUX, Outils.fichiersDe(s.resolve("gen")), "les sorties y sont");
        Verif.egal(Outils.notes(), Outils.lire(dedans), "le source est intact");
    }

    // ------------------------------------------------------------------ les anciennes sorties partent d'abord

    public void testLesAnciennesSortiesSontRetireesAvantDeCompiler() {
        Path travail = prepare("sorties-avant");
        Path s = travail.resolve("s");
        Path source = travail.resolve("notes.lg");
        List<String>[] pendant = newListes();
        // Au moment où la compilation commence, le vieux schéma n'est déjà plus là.
        int code = lancer(chemin -> {
            pendant[0] = Outils.fichiersDe(s);
            return Compilateur.compilerFichier(chemin);
        }, "compiler", source.toString(), "--sortie", s.toString());
        Verif.egal(0, code, "la compilation réussit");
        Verif.egal(List.of(EcritureSorties.NOM_DU_VERROU), pendant[0], "pendant la compilation : le verrou, et rien d'autre");
        Verif.egal(LES_DEUX, Outils.fichiersDe(s), "après : les deux sorties neuves, plus de verrou");
    }

    @SuppressWarnings("unchecked")
    private static List<String>[] newListes() {
        return (List<String>[]) new List<?>[1];
    }

    public void testUnePanneAuMilieuNeLaissePasUnVieuxSchema() {
        // Mémoire épuisée, pile débordée, bogue : dans tous les cas un I001 propre, code 1, et plus aucune
        // ancienne sortie.
        Throwable[] pannes = {new OutOfMemoryError("simulée"), new StackOverflowError(), new IllegalStateException("bogue simulé"),
            new Error("erreur simulée")};
        for (Throwable panne : pannes) {
            Path travail = prepare("sorties-panne");
            Path s = travail.resolve("s");
            int code = lancer(chemin -> {
                if (panne instanceof Error e) {
                    throw e;
                }
                throw (RuntimeException) panne;
            }, "compiler", travail.resolve("notes.lg").toString(), "--sortie", s.toString());
            String nom = panne.getClass().getSimpleName();
            Verif.egal(1, code, "code 1 après " + nom);
            Verif.contient(err, "erreur I001: ", "erreur interne propre après " + nom);
            Verif.contient(err, nom, "qui nomme la panne");
            Verif.vrai(!err.contains("\tat ") && !err.contains("Exception in"), "aucune pile d'appels à l'écran");
            Verif.egal("", out, "aucun succès annoncé");
            Verif.egal(List.of(), Outils.fichiersDe(s), "ni vieux schéma, ni vieux rapport, ni verrou après " + nom);
        }
    }

    public void testUneImbricationEnormeEstUneVraieErreurPasUneErreurInterne() {
        // Cent mille parenthèses ouvertes : la borne de profondeur (64) répond avant que la pile ne déborde ;
        // le filet des erreurs internes ne doit même pas servir.
        Resultat r = Compilateur.compilerTexte("x.lg", "table T {\n id: Id\n access read when " + "(".repeat(100_000));
        Verif.vrai(!r.reussie() && r.schemaSql() == null, "refusé, sans sortie");
        Verif.vrai(r.erreurs().stream().noneMatch(d -> d.code().equals("I001")), "et par une vraie erreur, pas par le filet");
    }

    // ------------------------------------------------------------------ verrou

    public void testUneSecondeCompilationVersLeMemeDossierEchoue() throws IOException {
        Path travail = prepare("sorties-verrou");
        Path s = travail.resolve("s");
        String schema = Outils.lire(s.resolve("schema.sql"));
        String source = travail.resolve("notes.lg").toString();
        try (EcritureSorties.Verrou autre = EcritureSorties.verrouiller(s)) {
            Verif.vrai(autre != null, "le verrou est pris par ce test, comme le ferait une autre compilation");
            Verif.egal(1, lancer("compiler", source, "--sortie", s.toString()), "le dossier est tenu : refusé");
            Verif.contient(err, "erreur E001: Une autre compilation est en cours vers ce dossier de sortie", "le message le dit");
            Verif.egal("", out, "aucun succès annoncé");
            // Les sorties en place sont celles de l'autre compilation : on n'y touche pas.
            Verif.egal(List.of(EcritureSorties.NOM_DU_VERROU, "rapport-securite.md", "schema.sql"), Outils.fichiersDe(s), "rien supprimé");
            Verif.egal(schema, Outils.lire(s.resolve("schema.sql")), "schéma intact");
            // Un source faux ne supprime rien non plus tant que le dossier est tenu.
            Path faux = ecrire(travail.resolve("faux.lg"), "table T {\n id: Id\n}\n");
            Verif.egal(1, lancer("compiler", faux.toString(), "--sortie", s.toString()), "refusé aussi");
            Verif.egal(schema, Outils.lire(s.resolve("schema.sql")), "schéma toujours intact");
        }
        Verif.egal(LES_DEUX, Outils.fichiersDe(s), "le verrou rendu, son fichier disparaît");
        Verif.egal(0, lancer("compiler", source, "--sortie", s.toString()), "une fois le verrou rendu, la compilation passe");
    }

    public void testDeuxCompilationsEnMemeTempsUneSeuleAnnonceUnSucces() throws InterruptedException {
        Path travail = prepare("sorties-simultanees");
        Path s = travail.resolve("s");
        String source = travail.resolve("notes.lg").toString();
        CountDownLatch dedans = new CountDownLatch(1);
        CountDownLatch continuer = new CountDownLatch(1);
        int[] codeA = {-1};
        String[] sortieA = new String[1];
        // La première compilation s'arrête au milieu, verrou pris, jusqu'à ce qu'on la relâche.
        Thread premiere = new Thread(() -> {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            codeA[0] = Main.executer(new String[] {"compiler", source, "--sortie", s.toString()},
                    new PrintStream(o, true, StandardCharsets.UTF_8), new PrintStream(new ByteArrayOutputStream()), chemin -> {
                        dedans.countDown();
                        try {
                            continuer.await(20, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return Compilateur.compilerFichier(chemin);
                    });
            sortieA[0] = o.toString(StandardCharsets.UTF_8);
        });
        premiere.start();
        Verif.vrai(dedans.await(20, TimeUnit.SECONDS), "la première compilation a commencé");
        try {
            for (int essai = 0; essai < 5; essai++) {
                Verif.egal(1, lancer("compiler", source, "--sortie", s.toString()), "la seconde échoue (essai " + essai + ")");
                Verif.contient(err, "Une autre compilation est en cours", "et dit pourquoi");
                Verif.vrai(!out.contains("sans erreur"), "elle n'annonce pas un succès");
            }
        } finally {
            continuer.countDown();
            premiere.join(30_000);
        }
        Verif.egal(0, codeA[0], "la première finit normalement");
        Verif.contient(sortieA[0], "Compilation terminée sans erreur", "et c'est elle qui annonce le succès");
        Verif.egal(LES_DEUX, Outils.fichiersDe(s), "ses deux sorties, entières, et plus de verrou");
        Resultat attendu = Compilateur.compilerFichier(source);
        Verif.egal(attendu.schemaSql(), Outils.lire(s.resolve("schema.sql")), "le schéma écrit est le bon, en entier");
        Verif.egal(attendu.rapport(), Outils.lire(s.resolve("rapport-securite.md")), "le rapport aussi");
    }

    public void testUnVerrouOublieNeBloquePasEtUnFichierEtrangerNEstPasTouche() {
        Path travail = prepare("sorties-verrou-vieux");
        Path s = travail.resolve("s");
        String source = travail.resolve("notes.lg").toString();
        // Un fichier verrou vide resté après un arrêt brutal : le vrai verrou (celui du système) est tombé
        // avec le processus, la compilation suivante passe et fait le ménage.
        ecrire(s.resolve(EcritureSorties.NOM_DU_VERROU), "");
        Verif.egal(0, lancer("compiler", source, "--sortie", s.toString()), "verrou oublié : la compilation passe");
        Verif.egal(LES_DEUX, Outils.fichiersDe(s), "et le fichier verrou est retiré");
        // Un fichier du même nom qui n'est pas à nous (il n'est pas vide) : refus, sans y toucher.
        ecrire(s.resolve(EcritureSorties.NOM_DU_VERROU), "notes de quelqu'un");
        Verif.egal(1, lancer("compiler", source, "--sortie", s.toString()), "fichier étranger : refusé");
        Verif.contient(err, "erreur E001: ", "erreur d'écriture");
        Verif.egal("notes de quelqu'un", Outils.lire(s.resolve(EcritureSorties.NOM_DU_VERROU)), "le fichier étranger est intact");
        Verif.egal(3, Outils.fichiersDe(s).size(), "et les sorties en place ne sont pas supprimées");
        Verif.vrai(!err.contains("Une autre compilation est en cours"), "et le message ne dit pas ce qu'il ne sait pas");
    }

    public void testUnDossierOuLeVerrouNePeutPasEtrePoseEchoueSansMentir() {
        // Sous Windows, `nul` est un nom réservé (le périphérique vide) : rien ne peut y être créé.
        if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("windows")) {
            Verif.nonVerifie("le nom réservé `nul` n'existe que sous Windows ; aucun autre dossier non inscriptible n'a été essayé");
        }
        Path travail = Outils.dossierDeTravail("sorties-nul");
        Path source = ecrire(travail.resolve("notes.lg"), Outils.notes());
        int code = lancer("compiler", source.toString(), "--sortie", travail.resolve("nul").toString());
        Verif.egal(1, code, "refusé, code 1");
        Verif.contient(err, "erreur E001: ", "erreur d'écriture");
        Verif.vrai(!err.contains("Une autre compilation est en cours"), "aucune autre compilation n'est en cours : " + err);
        Verif.egal("", out, "aucun succès annoncé");
        Verif.egal(List.of("notes.lg"), Outils.fichiersDe(travail), "rien n'est écrit à côté du source");
    }

    // ------------------------------------------------------------------ dossier de sortie qui est un lien

    public void testUnDossierDeSortieQuiEstUnLienSymboliqueEstRefuse() {
        Path travail = Outils.dossierDeTravail("sorties-lien");
        Path source = ecrire(travail.resolve("notes.lg"), Outils.notes());
        Path cible = travail.resolve("cible");
        Path lien = travail.resolve("lien");
        try {
            Files.createDirectories(cible);
            Files.createSymbolicLink(lien, cible);
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            Verif.nonVerifie("lien symbolique vers un dossier impossible à créer ici (" + e.getClass().getSimpleName()
                    + ") ; le refus d'un dossier de sortie qui est un lien symbolique n'a pas été essayé");
        }
        try {
            refuseLeLien(source, lien, cible);
        } finally {
            // Laissé là, il pouvait bloquer construire.ps1 : dans une copie jetable sous AppData, un lien dont la cible est
            // supprimée avant lui ne se supprime plus (vu et reproduit).
            Outils.retirerJonction(lien);
        }
    }

    public void testUnDossierDeSortieQuiEstUneJonctionEstRefuse() {
        // Sous Windows, une jonction se crée sans droit particulier : c'est le cas réaliste.
        if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("windows")) {
            Verif.nonVerifie("les jonctions n'existent que sous Windows");
        }
        Path travail = Outils.dossierDeTravail("sorties-jonction");
        Path source = ecrire(travail.resolve("notes.lg"), Outils.notes());
        Path cible = travail.resolve("cible");
        Path lien = travail.resolve("jonction");
        try {
            Files.createDirectories(cible);
            // Une seule commande du système, sans réseau : `mklink /J` est le seul moyen de créer une jonction.
            Process p = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", lien.toString(), cible.toString())
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            if (!p.waitFor(20, TimeUnit.SECONDS) || p.exitValue() != 0 || !Files.exists(lien)) {
                Verif.nonVerifie("la jonction n'a pas pu être créée (mklink) ; le refus n'a pas été essayé");
            }
        } catch (IOException e) {
            Verif.nonVerifie("la jonction n'a pas pu être créée (" + e.getClass().getSimpleName() + ") ; le refus n'a pas été essayé");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrompu");
        }
        try {
            refuseLeLien(source, lien, cible);
        } finally {
            try {
                Files.deleteIfExists(lien); // retire la jonction elle-même, pas ce qu'elle désigne
            } catch (IOException e) {
                // le ménage du dossier de travail s'en chargera
            }
        }
    }

    /**
     * le dossier de sortie, ou un dossier au-dessus de lui, devient une jonction PENDANT la compilation. Au bout, rien
     * n'est créé ni retiré : ni un schéma qui porte notre marqueur, ni un fichier vide nommé comme le verrou, ni un
     * fichier étranger. Le dossier qui existait déjà est d'abord vidé de son verrou, sans quoi Windows ne le lâche
     * pas.
     */
    public void testUnDossierDevenuUneJonctionPendantLaCompilation() throws IOException {
        String faux = "table T {\n id: Id\n}\n";
        for (String cas : new String[] {"absent", "existe", "parent, absent", "parent, absent la-bas aussi", "parent, existe",
            "existe, source refuse"}) {
            Path travail = Outils.dossierDeTravail("sorties-bascule");
            boolean parParent = cas.startsWith("parent");
            boolean existe = cas.contains("existe");
            Path bascule = travail.resolve(parParent ? "p" : "s");
            Path s = parParent ? bascule.resolve("s") : bascule;
            Path ailleurs = travail.resolve("ailleurs");
            Path labas = parParent ? ailleurs.resolve("s") : ailleurs;
            Path source = ecrire(travail.resolve("notes.lg"), cas.endsWith("refuse") ? faux : Outils.notes());
            List<String> avant = List.of(EcritureSorties.NOM_DU_VERROU, "notes.txt", "schema.sql");
            if (cas.endsWith("la-bas aussi")) {
                Files.createDirectories(ailleurs);
                avant = List.of();
            } else {
                ecrire(labas.resolve("schema.sql"), GenerateurSql.MARQUEUR + "\nd'un autre projet\n");
                ecrire(labas.resolve("notes.txt"), "étranger");
                ecrire(labas.resolve(EcritureSorties.NOM_DU_VERROU), "");
            }
            if (existe) {
                ecrire(s.resolve("schema.sql"), GenerateurSql.MARQUEUR + "\nancien\n");
            } else if (parParent) {
                Files.createDirectories(bascule);
            }
            try {
                int code = lancer(chemin -> {
                    try {
                        if (existe) {
                            Verif.egal(List.of(EcritureSorties.NOM_DU_VERROU), Outils.fichiersDe(s), cas + " : pendant");
                            Files.delete(s.resolve(EcritureSorties.NOM_DU_VERROU));
                            Files.delete(s);
                        }
                        Files.deleteIfExists(bascule);
                        Outils.jonction(bascule, ailleurs);
                    } catch (IOException e) {
                        throw new AssertionError(cas + " : la bascule n'a pas pu être faite : " + e);
                    }
                    return Compilateur.compilerFichier(chemin);
                }, "compiler", source.toString(), "--sortie", s.toString());
                Verif.egal(avant, Outils.fichiersDe(labas), cas + " : au bout de la jonction, rien de créé ni de retiré");
                Verif.vrai(avant.isEmpty() || Outils.lire(labas.resolve("schema.sql")).contains("d'un autre projet"), cas + " : intact");
                Verif.egal(avant.isEmpty() ? List.of() : parParent ? List.of("s") : avant, Outils.fichiersDe(ailleurs), cas);
                Verif.egal(1, code, cas + " : refusé");
                Verif.egal("", out, cas + " : aucun succès annoncé");
                Verif.vrai(!err.contains("erreur I001"), cas + " : " + err);
                if (!cas.endsWith("refuse")) {
                    Verif.contient(err, "erreur E001: ", cas + " : l'erreur d'écriture");
                    Verif.contient(err, parParent ? "Le chemin du dossier de sortie a changé pendant la compilation" : "est un lien "
                            + "(ou une jonction) vers un autre endroit", cas + " : pourquoi");
                }
            } finally {
                Outils.retirerJonction(bascule);
            }
        }
    }

    /**
     * Chacune des trois opérations relit le chemin réel qu'elle emploie : il doit être celui qu'on lui a donné, ou
     * elle refuse, et rien n'est touché au bout.
     */
    public void testChaqueOperationRefuseUnCheminQuiNEstPlusLeSien() throws IOException {
        Path travail = Outils.dossierDeTravail("sorties-fenetre").toRealPath();
        Path ailleurs = travail.resolve("ailleurs");
        String texte = GenerateurSql.MARQUEUR + "\nd'un autre projet\n";
        ecrire(ailleurs.resolve("s").resolve("schema.sql"), texte);
        List<EcritureSorties.Sortie> sorties = List.of(new EcritureSorties.Sortie("schema.sql", GenerateurSql.MARQUEUR,
                GenerateurSql.MARQUEUR + "\nle notre\n"));
        Path parLeLien = travail.resolve("p").resolve("s");
        Outils.jonction(travail.resolve("p"), ailleurs);
        try {
            for (String operation : new String[] {"verrouiller", "ecrire", "retirer"}) {
                String refus = "";
                try {
                    switch (operation) {
                        case "verrouiller" -> EcritureSorties.verrouiller(parLeLien).close();
                        case "ecrire" -> EcritureSorties.ecrire(parLeLien, sorties);
                        default -> EcritureSorties.retirerAnciennes(parLeLien, sorties);
                    }
                } catch (EcritureSorties.Refus e) {
                    refus = e.getMessage();
                }
                Verif.contient(refus, "Le chemin du dossier de sortie a changé pendant la compilation", operation);
                Verif.egal(List.of("schema.sql"), Outils.fichiersDe(ailleurs.resolve("s")), operation + " : rien de créé ni de retiré");
                Verif.egal(texte, Outils.lire(ailleurs.resolve("s").resolve("schema.sql")), operation + " : intact");
            }
        } finally {
            Outils.retirerJonction(travail.resolve("p"));
        }
    }

    /**
     *  inchangé : un lien plus haut dans le chemin, déjà là au départ, est suivi ; les sorties vont où il mène alors.
     */
    public void testUnLienPlusHautDejaLaAuDepartEstSuivi() throws IOException {
        for (String cas : new String[] {"immobile", "change pendant la compilation"}) {
            Path travail = Outils.dossierDeTravail("sorties-lien-haut");
            Path source = ecrire(travail.resolve("notes.lg"), Outils.notes());
            Path premier = Files.createDirectories(travail.resolve("premier"));
            Path second = Files.createDirectories(travail.resolve("second"));
            Path lien = travail.resolve("lien");
            Outils.jonction(lien, premier);
            try {
                Verif.egal(0, lancer(chemin -> {
                    if (!cas.equals("immobile")) {
                        try {
                            Files.delete(lien);
                            Outils.jonction(lien, second);
                        } catch (IOException e) {
                            throw new AssertionError(e);
                        }
                    }
                    return Compilateur.compilerFichier(chemin);
                }, "compiler", source.toString(), "--sortie", lien.resolve("s").toString()), cas + " : " + err);
                Verif.egal(LES_DEUX, Outils.fichiersDe(premier.resolve("s")), cas + " : là où il menait au départ");
                Verif.egal(List.of(), Outils.fichiersDe(second), cas + " : pas ailleurs");
            } finally {
                Outils.retirerJonction(lien);
            }
        }
    }

    private void refuseLeLien(Path source, Path lien, Path cible) {
        // Dossier vide derrière le lien, puis dossier qui contient déjà d'anciennes sorties.
        Verif.egal(1, lancer("compiler", source.toString(), "--sortie", lien.toString()), "sortie par un lien : refusé");
        Verif.contient(err, "erreur E001: Le dossier donné à --sortie est un lien", "le message dit pourquoi");
        Verif.egal(List.of(), Outils.fichiersDe(cible), "rien n'est écrit derrière le lien");

        Verif.egal(0, lancer("compiler", source.toString(), "--sortie", cible.toString()), "le vrai dossier, lui, est accepté");
        String schema = Outils.lire(cible.resolve("schema.sql"));
        Path faux = ecrire(source.resolveSibling("faux.lg"), "table T {\n id: Id\n}\n");
        Verif.egal(1, lancer("compiler", faux.toString(), "--sortie", lien.toString()), "source faux, par le lien : refusé");
        Verif.egal(LES_DEUX, Outils.fichiersDe(cible), "rien n'est supprimé derrière le lien");
        Verif.egal(schema, Outils.lire(cible.resolve("schema.sql")), "le schéma derrière le lien est intact");
    }
}
