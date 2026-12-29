package langage;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;
import langage.diagnostic.Echappement;

/**
 * Mode lot : vérifie tous les fichiers .lg d'un dossier dans UN seul processus.
 *
 *   java -cp out langage.Main lot &lt;dossier&gt; [--recursif]
 *
 * Rien n'est écrit sur le disque : ni schema.sql ni rapport (vérification seule).
 * Chaque fichier est compilé à part, dans son propre fil d'exécution : une erreur
 * interne sur un fichier donne une ligne INTERNE et n'arrête pas le lot, et un
 * fichier qui dépasse la limite de temps donne une ligne TEMPS, et sa compilation est
 * interrompue pour de bon (voir Annulation) : elle ne continue pas en arrière-plan.
 *
 * Sortie standard : une ligne par fichier, sans en-tête, sept colonnes séparées par
 * une tabulation, dans l'ordre des chemins :
 *
 *   chemin relatif (séparateur /) | OK, ERREUR, INTERNE ou TEMPS | code du premier
 *   diagnostic d'erreur | sa ligne | nombre d'erreurs | codes d'avertissement | durée en ms
 *
 * Une valeur absente s'écrit « - ». Le « premier » diagnostic suit l'ordre défini
 * par Journal.tries : ligne, puis colonne, puis code. Le bilan va sur la sortie d'erreur.
 *
 * Code de retour : 0 si le lot a tourné sans INTERNE ni TEMPS (des fichiers refusés
 * sont un résultat normal) ; 1 s'il y a une ligne INTERNE ou TEMPS, ou si le dossier
 * est illisible ; 2 pour une mauvaise utilisation.
 */
public final class Lot {

    private Lot() {
    }

    /** Temps laissé à un fichier hors délai pour s'arrêter après l'interruption, en millisecondes. */
    private static final long DELAI_D_ARRET_MS = 2_000;

    static int executer(String[] args, PrintStream out, PrintStream err) {
        return executer(args, out, err, Compilateur::compilerFichier, Limites.TEMPS_MAX_PAR_FICHIER_MS);
    }

    /** Variante pour les tests : la compilation et la limite de temps sont remplaçables. */
    public static int executer(String[] args, PrintStream out, PrintStream err,
            Function<String, Resultat> compilation, long limiteMs) {
        String dossier = null;
        boolean recursif = false;
        for (int k = 1; k < args.length; k++) {
            if (args[k].equals("--recursif") && !recursif) {
                recursif = true;
            } else if (args[k].startsWith("--") || dossier != null || args[k].isEmpty()) {
                err.println(Main.USAGE);
                return 2;
            } else {
                dossier = args[k];
            }
        }
        if (dossier == null) {
            err.println(Main.USAGE);
            return 2;
        }
        Path racine;
        try {
            racine = Path.of(dossier);
        } catch (InvalidPathException e) {
            err.println(Main.USAGE);
            return 2;
        }
        if (!Files.isDirectory(racine)) {
            err.println("erreur " + Codes.FICHIER_ILLISIBLE + ": le dossier du lot est introuvable, ou ce n'est pas un dossier.");
            return 1;
        }

        // chemin relatif (avec des /) -> fichier, triés : l'ordre de sortie ne dépend pas du système.
        TreeMap<String, Path> fichiers = new TreeMap<>();
        try {
            lister(racine, recursif, fichiers);
        } catch (IOException e) {
            err.println("erreur " + Codes.FICHIER_ILLISIBLE + ": impossible de parcourir le dossier du lot ("
                    + e.getClass().getSimpleName() + ").");
            return 1;
        }
        if (fichiers.size() > Limites.MAX_FICHIERS_PAR_LOT) {
            err.println("erreur " + Codes.TROP_D_ELEMENTS + ": plus de " + Limites.MAX_FICHIERS_PAR_LOT
                    + " fichiers .lg dans ce lot. Découpe-le.");
            return 1;
        }

        int ok = 0;
        int refuses = 0;
        int internes = 0;
        int hors = 0;
        int[] nonArretes = new int[1];
        for (var entree : fichiers.entrySet()) {
            String resultat = ligne(entree.getValue(), compilation, limiteMs, nonArretes);
            if (resultat.startsWith("OK\t")) {
                ok++;
            } else if (resultat.startsWith("ERREUR\t")) {
                refuses++;
            } else if (resultat.startsWith("INTERNE\t")) {
                internes++;
            } else {
                hors++;
            }
            out.println(Echappement.chemin(entree.getKey()) + "\t" + resultat);
        }
        err.println("Lot : " + fichiers.size() + " fichier(s), " + ok + " OK, " + refuses + " ERREUR, "
                + internes + " INTERNE, " + hors + " TEMPS. Aucune sortie n'est écrite en mode lot.");
        if (nonArretes[0] > 0) {
            err.println("ATTENTION : " + nonArretes[0] + " compilation(s) hors délai ne se sont pas arrêtées à la demande ; "
                    + "elles tournent encore dans un fil démon, qui s'éteindra avec ce processus.");
        }
        return internes + hors > 0 ? 1 : 0;
    }

    /** Les fichiers ordinaires en .lg ; les liens ne sont pas suivis ; la profondeur est bornée. */
    private static void lister(Path racine, boolean recursif, TreeMap<String, Path> fichiers) throws IOException {
        int profondeur = recursif ? Limites.PROFONDEUR_MAX_DES_DOSSIERS : 1;
        Files.walkFileTree(racine, EnumSet.noneOf(java.nio.file.FileVisitOption.class), profondeur,
                new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult visitFile(Path fichier, BasicFileAttributes attributs) {
                        if (attributs.isRegularFile() && fichier.getFileName().toString().endsWith(".lg")) {
                            List<String> morceaux = new ArrayList<>();
                            for (Path morceau : racine.relativize(fichier)) {
                                morceaux.add(morceau.toString());
                            }
                            fichiers.put(String.join("/", morceaux), fichier);
                        }
                        // On arrête de collecter dès que la limite est dépassée d'un fichier.
                        return fichiers.size() > Limites.MAX_FICHIERS_PAR_LOT
                                ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path fichier, IOException e) {
                        return FileVisitResult.CONTINUE; // un fichier illisible sera signalé à sa compilation
                    }
                });
    }

    /** Les six colonnes qui suivent le chemin, pour un fichier. */
    private static String ligne(Path fichier, Function<String, Resultat> compilation, long limiteMs, int[] nonArretes) {
        Resultat[] resultat = new Resultat[1];
        Throwable[] echec = new Throwable[1];
        Thread fil = new Thread(() -> {
            try {
                resultat[0] = compilation.apply(fichier.toString());
            } catch (Throwable t) {
                echec[0] = t; // y compris débordement de pile et mémoire épuisée
            }
        }, "lot-compilation");
        fil.setDaemon(true); // un fichier qui ne finit jamais ne retient pas le processus
        long debut = System.nanoTime();
        fil.start();
        try {
            fil.join(limiteMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        long duree = (System.nanoTime() - debut) / 1_000_000;
        if (fil.isAlive()) {
            // Le drapeau d'interruption est lu par les boucles du compilateur (Annulation.verifier) :
            // le fil s'arrête de lui-même. On lui laisse un court instant avant de passer au fichier suivant.
            fil.interrupt();
            try {
                fil.join(DELAI_D_ARRET_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (fil.isAlive()) {
                nonArretes[0]++;
            }
            return "TEMPS\t-\t-\t-\t-\t" + duree;
        }
        if (echec[0] != null || resultat[0] == null) {
            return "INTERNE\t" + Codes.ERREUR_INTERNE + "\t1\t1\t-\t" + duree;
        }

        Resultat r = resultat[0];
        List<Diagnostic> erreurs = r.erreurs();
        TreeSet<String> codesDAvertissement = new TreeSet<>();
        for (Diagnostic d : r.avertissements()) {
            codesDAvertissement.add(d.code());
        }
        String avertissements = codesDAvertissement.isEmpty() ? "-" : String.join(",", codesDAvertissement);
        if (erreurs.isEmpty()) {
            return "OK\t-\t-\t0\t" + avertissements + "\t" + duree;
        }
        boolean interne = erreurs.stream().anyMatch(d -> d.code().equals(Codes.ERREUR_INTERNE));
        Diagnostic premier = erreurs.get(0);
        return (interne ? "INTERNE" : "ERREUR") + "\t" + premier.code() + "\t" + premier.position().ligne() + "\t"
                + erreurs.size() + "\t" + avertissements + "\t" + duree;
    }
}
