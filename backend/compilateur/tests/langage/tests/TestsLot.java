package langage.tests;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import langage.Compilateur;
import langage.Lot;
import langage.Main;
import langage.Resultat;

/** Tests du mode lot : java -cp out langage.Main lot &lt;dossier&gt; [--recursif]. */
public final class TestsLot {

    private String out;
    private String err;

    private int lancer(String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = Main.executer(args, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8));
        out = o.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
        err = e.toString(StandardCharsets.UTF_8);
        return code;
    }

    private static void ecrire(Path fichier, String contenu) {
        try {
            Files.createDirectories(fichier.getParent());
            Files.write(fichier, contenu.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AssertionError("écriture impossible : " + e);
        }
    }

    /** Les lignes de la sortie, la durée (dernière colonne) remplacée par « ms » après vérification. */
    private List<String> lignes() {
        List<String> resultat = new ArrayList<>();
        for (String ligne : out.split("\n")) {
            if (ligne.isEmpty()) {
                continue;
            }
            String[] colonnes = ligne.split("\t", -1);
            Verif.egal(7, colonnes.length, "sept colonnes séparées par des tabulations : " + ligne);
            Verif.vrai(colonnes[6].matches("[0-9]+"), "la durée est un nombre de millisecondes : " + ligne);
            colonnes[6] = "ms";
            resultat.add(String.join("|", colonnes));
        }
        return resultat;
    }

    private static Path corpus(String nom) {
        Path d = Outils.dossierDeTravail(nom);
        ecrire(d.resolve("ok.lg"), Outils.notesSansAvertissement());
        ecrire(d.resolve("faux.lg"), "table T {\n x: Int\n}\n");
        ecrire(d.resolve("avert.lg"), "table T {\n id: Id\n access read when always\n access write when never\n access delete when never\n}\n");
        ecrire(d.resolve("vide.lg"), "");
        ecrire(d.resolve("pas-un-source.txt"), "table T {");
        ecrire(d.resolve("Majuscule.LG"), "table T {");
        ecrire(d.resolve("sous").resolve("b.lg"), "table T {\n id: Id\n t: Text\n access read when never\n access write when never\n access delete when never\n}\n");
        ecrire(d.resolve("sous").resolve("plus").resolve("a.lg"), "page GET /x\n");
        return d;
    }

    public void testMauvaiseUtilisation() {
        Path d = corpus("lot-usage");
        String[][] cas = {{"lot"}, {"lot", "--recursif"}, {"lot", d.toString(), "autre"}, {"lot", d.toString(), "--bavard"},
            {"lot", d.toString(), "--recursif", "--recursif"}, {"lot", ""}};
        for (String[] args : cas) {
            Verif.egal(2, lancer(args), "code 2 pour : " + String.join(" ", args));
            Verif.contient(err, "langage.Main lot <dossier> [--recursif]", "l'usage est rappelé");
            Verif.egal("", out, "rien sur la sortie standard");
        }
    }

    public void testDossierAbsent() {
        Path d = Outils.dossierDeTravail("lot-absent");
        Verif.egal(1, lancer("lot", d.resolve("nexistepas").toString()), "code 1");
        Verif.contient(err, "erreur L006", "dossier introuvable");
        Path fichier = d.resolve("f.lg");
        ecrire(fichier, "");
        Verif.egal(1, lancer("lot", fichier.toString()), "un fichier n'est pas un dossier");
    }

    public void testUneLigneParFichierDansLOrdreDesChemins() {
        Path d = corpus("lot-simple");
        Verif.egal(0, lancer("lot", d.toString()), "code 0 : des fichiers refusés sont un résultat normal");
        Verif.egal(List.of(
                "avert.lg|OK|-|-|0|S002|ms",
                "faux.lg|ERREUR|S001|1|4|-|ms",
                "ok.lg|OK|-|-|0|-|ms",
                "vide.lg|ERREUR|P001|1|1|-|ms"), lignes(), "sans --recursif : les seuls .lg du dossier");
        Verif.contient(err, "Lot : 4 fichier(s), 2 OK, 2 ERREUR, 0 INTERNE, 0 TEMPS.", "bilan sur la sortie d'erreur");
    }

    public void testRecursif() {
        Path d = corpus("lot-recursif");
        Verif.egal(0, lancer("lot", "--recursif", d.toString()), "code 0");
        Verif.egal(List.of(
                "avert.lg|OK|-|-|0|S002|ms",
                "faux.lg|ERREUR|S001|1|4|-|ms",
                "ok.lg|OK|-|-|0|-|ms",
                "sous/b.lg|ERREUR|S004|3|1|-|ms",
                "sous/plus/a.lg|ERREUR|X001|1|1|-|ms",
                "vide.lg|ERREUR|P001|1|1|-|ms"), lignes(), "avec --recursif : chemins relatifs, séparés par /");
    }

    public void testLeLotNEcritRien() {
        Path d = corpus("lot-rien");
        List<String> avant = Outils.fichiersDe(d);
        lancer("lot", d.toString(), "--recursif");
        Verif.egal(avant, Outils.fichiersDe(d), "aucun fichier créé dans le dossier du lot");
        Verif.egal(List.of("b.lg", "plus"), Outils.fichiersDe(d.resolve("sous")), "ni dans ses sous-dossiers");
    }

    public void testPremierDiagnosticSelonLOrdreDefini() {
        // faux.lg : S001 trois fois et T013, tous à la position 1:7. L'ordre est ligne, colonne, puis code.
        Resultat r = Compilateur.compilerTexte("f.lg", "table T {\n x: Int\n}\n");
        Verif.egal("[S001@1, S001@1, S001@1, T013@1]", Outils.codes(r).toString(), "à position égale, par code");
        // Deux fautes sur des lignes différentes, trouvées par des phases différentes : la position d'abord.
        r = Compilateur.compilerTexte("f.lg", "table T {\n id: Id\n t: Text\n u: Nope\n}\n");
        Verif.egal("[S001@1, S001@1, S001@1, S004@3, T001@4]", Outils.codes(r).toString(), "par ligne d'abord");
    }

    /**
     * les fichiers ordinaires de ces lots, compilés AVANT de les lancer. La limite de temps, courte dans ces essais,
     * ne mesure plus que le fichier qui doit la dépasser : un PC chargé ne fait plus tomber les autres.
     */
    private static Map<String, Resultat> dejaCompiles(Path dossier) {
        Map<String, Resultat> prets = new HashMap<>();
        for (String nom : Outils.fichiersDe(dossier)) {
            if (nom.endsWith(".lg")) {
                prets.put(dossier.resolve(nom).toString(), Compilateur.compilerFichier(dossier.resolve(nom).toString()));
            }
        }
        return prets;
    }

    public void testUneErreurInterneOuUnFichierLentNArretePasLeLot() {
        Path d = corpus("lot-isole");
        ecrire(d.resolve("casse.lg"), "x");
        ecrire(d.resolve("lent.lg"), "x");
        ecrire(d.resolve("pile.lg"), "x");
        ecrire(d.resolve("zz.lg"), Outils.notesSansAvertissement());
        Map<String, Resultat> prets = dejaCompiles(d);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        long debut = System.nanoTime();
        int code = Lot.executer(new String[] {"lot", d.toString()}, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8), chemin -> {
                    if (chemin.endsWith("casse.lg")) {
                        throw new IllegalStateException("bogue simulé");
                    }
                    if (chemin.endsWith("pile.lg")) {
                        throw new StackOverflowError();
                    }
                    if (chemin.endsWith("lent.lg")) {
                        try {
                            Thread.sleep(30_000);
                        } catch (InterruptedException ex) {
                            return null;
                        }
                    }
                    return prets.get(chemin);
                }, 1_000);
        long millis = (System.nanoTime() - debut) / 1_000_000;
        out = o.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
        err = e.toString(StandardCharsets.UTF_8);
        Verif.egal(1, code, "code 1 : il y a des lignes INTERNE et TEMPS");
        Verif.egal(List.of(
                "avert.lg|OK|-|-|0|S002|ms",
                "casse.lg|INTERNE|I001|1|1|-|ms",
                "faux.lg|ERREUR|S001|1|4|-|ms",
                "lent.lg|TEMPS|-|-|-|-|ms",
                "ok.lg|OK|-|-|0|-|ms",
                "pile.lg|INTERNE|I001|1|1|-|ms",
                "vide.lg|ERREUR|P001|1|1|-|ms",
                "zz.lg|OK|-|-|0|-|ms"), lignes(), "les fichiers suivants sont quand même traités");
        Verif.vrai(millis < 25_000, "le fichier lent, qui dort 30 s, est abandonné avant sa fin (" + millis + " ms)");
        Verif.contient(err, "2 INTERNE, 1 TEMPS", "bilan");
    }

    public void testLeLotSurLesExemplesRetrouveLesCodesAnnonces() {
        Verif.egal(0, lancer("lot", Outils.exemples().toString(), "--recursif"), "code 0");
        List<String> lignes = lignes();
        Verif.vrai(lignes.size() >= 15, "notes.lg et les fichiers refusés");
        for (String ligne : lignes) {
            String[] c = ligne.split("\\|");
            String premiere = Outils.lire(Outils.exemples().resolve(c[0])).split("\r?\n", 2)[0];
            if (c[1].equals("OK")) {
                Verif.egal("// attendu: OK", premiere, c[0] + " : accepté, donc annoncé OK");
            } else {
                Verif.egal("// attendu: " + c[2] + " ligne " + c[3], premiere, c[0] + " : premier diagnostic = en-tête");
            }
        }
    }

    // ------------------------------------------------------------------ un fichier hors délai s'arrête vraiment

    /** Les fils de compilation du lot encore vivants dans ce processus. */
    private static List<Thread> filsDuLot() {
        List<Thread> fils = new ArrayList<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.getName().equals("lot-compilation") && t.isAlive()) {
                fils.add(t);
            }
        }
        return fils;
    }

    private int lancerLot(Path dossier, java.util.function.Function<String, Resultat> compilation, long limiteMs) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = Lot.executer(new String[] {"lot", dossier.toString()}, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8), compilation, limiteMs);
        out = o.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
        err = e.toString(StandardCharsets.UTF_8);
        return code;
    }

    public void testLeVraiCompilateurHorsDelaiEstArrete() throws InterruptedException {
        Path d = Outils.dossierDeTravail("lot-arret");
        ecrire(d.resolve("a-sans-fin.lg"), Outils.notes());
        ecrire(d.resolve("b-suivant.lg"), Outils.notesSansAvertissement());
        Map<String, Resultat> prets = dejaCompiles(d);
        // Le vrai compilateur, relancé sans fin sur le même fichier : seul le drapeau d'annulation l'arrête.
        int code = lancerLot(d, chemin -> {
            Resultat r = prets.get(chemin);
            while (chemin.endsWith("a-sans-fin.lg")) {
                r = Compilateur.compilerFichier(chemin);
            }
            return r;
        }, 1_000);
        Verif.egal(1, code, "code 1 : une ligne TEMPS");
        Verif.egal(List.of("a-sans-fin.lg|TEMPS|-|-|-|-|ms", "b-suivant.lg|OK|-|-|0|-|ms"), lignes(), "le fichier suivant est traité");
        Verif.vrai(!err.contains("ne se sont pas arrêtées"), "aucune compilation laissée en route : " + err);
        // Le fil s'est terminé pour de bon (on lui laisse un instant pour finir de mourir).
        for (int k = 0; k < 50 && !filsDuLot().isEmpty(); k++) {
            Thread.sleep(100);
        }
        Verif.egal(0, filsDuLot().size(), "plus aucun fil de compilation vivant après le lot");
    }

    public void testUneCompilationQuiRefuseDeSArreterEstSignalee() throws InterruptedException {
        // Un code qui avale l'interruption (cela ne devrait pas exister dans le compilateur) : on ne peut pas
        // le tuer, mais on le dit, et le fil est un démon qui ne retient pas le processus.
        Path d = Outils.dossierDeTravail("lot-sourd");
        ecrire(d.resolve("sourd.lg"), "x");
        ecrire(d.resolve("z.lg"), Outils.notesSansAvertissement());
        Map<String, Resultat> prets = dejaCompiles(d);
        long fin = System.nanoTime() + 6_000_000_000L;
        int code = lancerLot(d, chemin -> {
            while (chemin.endsWith("sourd.lg") && System.nanoTime() < fin) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    // sourd : on continue
                }
            }
            return prets.get(chemin);
        }, 1_000);
        Verif.egal(1, code, "code 1");
        Verif.egal(List.of("sourd.lg|TEMPS|-|-|-|-|ms", "z.lg|OK|-|-|0|-|ms"), lignes(), "le lot continue");
        Verif.contient(err, "ATTENTION : 1 compilation(s) hors délai ne se sont pas arrêtées", "c'est dit");
        for (Thread t : filsDuLot()) {
            Verif.vrai(t.isDaemon(), "le fil abandonné est un démon");
        }
        // On attend la fin du fil sourd pour ne rien laisser tourner derrière ce test.
        for (int k = 0; k < 100 && !filsDuLot().isEmpty(); k++) {
            Thread.sleep(100);
        }
        Verif.egal(0, filsDuLot().size(), "le fil sourd a fini par s'arrêter de lui-même");
    }
}
