package langage;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;
import langage.diagnostic.Echappement;
import langage.generation.GenerateurRapport;
import langage.generation.GenerateurSql;
import langage.generation.GenerateurWasm;
import langage.sortie.EcritureSorties;
import langage.sortie.EcritureSorties.Sortie;

/**
 * Ligne de commande.
 *
 *   java -cp out langage.Main compiler &lt;fichier&gt; --sortie &lt;dossier&gt; [--role &lt;nom&gt;] [--http]
 *   java -cp out langage.Main lot &lt;dossier&gt; [--recursif]      (vérification seule, voir Lot)
 *
 * Code de retour : 0 sans erreur (même avec des avertissements, qui sont affichés
 * et repris dans le rapport), 1 s'il y a une erreur, 2 pour une mauvaise utilisation.
 */
public final class Main {

    private Main() {
    }

    public static final String NOM_SCHEMA = "schema.sql";
    public static final String NOM_RAPPORT = "rapport-securite.md";
    /** Le module WebAssembly, produit quand le source a au moins une route. */
    public static final String NOM_MODULE = "module.wasm";
    /** Son listing, tiré des mêmes instructions. */
    public static final String NOM_LISTING = "module.wat";
    /** Son manifeste, tiré des mêmes tables : ce que l'hôte doit trouver dans le module. */
    public static final String NOM_MANIFESTE = "manifeste.txt";

    static final String USAGE = "usage : java -cp out langage.Main compiler <fichier> --sortie <dossier> [--role <nom>]"
            + " [--http]"
            + System.lineSeparator() + "        java -cp out langage.Main lot <dossier> [--recursif]";

    public static void main(String[] args) {
        // Les messages ont des accents. Dans une console, on écrit dans son encodage ;
        // vers un fichier ou un tube, en UTF-8.
        Charset encodage = System.console() != null ? System.console().charset() : StandardCharsets.UTF_8;
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, encodage);
        PrintStream err = new PrintStream(new FileOutputStream(FileDescriptor.err), true, encodage);
        System.exit(executer(args, out, err));
    }

    /** Fait tout le travail de main sans quitter le processus : c'est cette méthode que les tests appellent. */
    public static int executer(String[] args, PrintStream out, PrintStream err) {
        return executer(args, out, err, null);
    }

    /**
     * Variante pour les tests : la compilation est remplaçable (pour simuler une panne au milieu).
     * Avec null, c'est le vrai compilateur, avec le rôle donné par --role.
     */
    public static int executer(String[] args, PrintStream out, PrintStream err, Function<String, Resultat> compilation) {
        try {
            return executerSansFilet(args, out, err, compilation);
        } catch (Throwable t) {
            // Dernier filet (mémoire épuisée, bogue...) : jamais de code 0, jamais de pile à l'écran.
            try {
                err.println("erreur " + Codes.ERREUR_INTERNE + ": erreur interne du compilateur ("
                        + t.getClass().getSimpleName() + "). Considère que rien de valable n'a été écrit.");
            } catch (Throwable ignore) {
                // plus rien à faire
            }
            return 1;
        }
    }

    private static int executerSansFilet(String[] args, PrintStream out, PrintStream err,
            Function<String, Resultat> compilation) {
        if (args.length > 0 && args[0].equals("lot")) {
            return Lot.executer(args, out, err);
        }
        if (args.length == 0 || !args[0].equals("compiler")) {
            err.println(USAGE);
            return 2;
        }
        String fichier = null;
        String sortie = null;
        String role = null;
        boolean http = false;
        for (int k = 1; k < args.length; k++) {
            if (args[k].equals("--sortie")) {
                if (sortie != null || k + 1 >= args.length) {
                    err.println(USAGE);
                    return 2;
                }
                sortie = args[++k];
            } else if (args[k].equals("--role")) {
                if (role != null || k + 1 >= args.length) {
                    err.println(USAGE);
                    return 2;
                }
                role = args[++k];
            } else if (args[k].equals("--http")) {
                if (http) {
                    err.println(USAGE);
                    return 2;
                }
                http = true;
            } else if (args[k].startsWith("--") || fichier != null) {
                err.println(USAGE);
                return 2;
            } else {
                fichier = args[k];
            }
        }
        if (fichier == null || sortie == null || sortie.isEmpty() || fichier.isEmpty()) {
            err.println(USAGE);
            return 2;
        }
        // Le nom du rôle est vérifié avant tout travail : un nom refusé ne lit, n'écrit ni ne supprime rien.
        if (role == null) {
            role = GenerateurSql.ROLE_APPLICATIF;
        }
        String refus = GenerateurSql.refusDuRole(role);
        if (refus != null) {
            err.println("erreur " + Codes.OPTION_INVALIDE + ": Option --role : " + refus);
            err.println(USAGE);
            return 2;
        }
        if (compilation == null) {
            String roleChoisi = role;
            boolean httpChoisi = http;
            compilation = chemin -> Compilateur.compilerFichier(chemin, roleChoisi, httpChoisi);
        }
        Path dossier;
        try {
            dossier = Path.of(sortie);
        } catch (InvalidPathException e) {
            err.println("Le dossier donné à --sortie n'est pas un chemin valide.");
            err.println(USAGE);
            return 2;
        }

        // Avant tout travail : le source ne doit pas être un fichier que la suite supprimerait.
        String conflit = conflitAvecLeSource(fichier, dossier);
        if (conflit != null) {
            err.println("erreur " + Codes.ECRITURE_SORTIE + ": " + conflit);
            err.println("Compilation refusée : rien n'a été lu, écrit ni supprimé.");
            return 1;
        }

        EcritureSorties.Verrou verrou = null;
        try {
            // Si le dossier existe déjà : on le verrouille, puis on en retire nos anciennes sorties
            // AVANT de compiler. Une panne ou un arrêt brutal au milieu ne laisse alors jamais un
            // vieux schema.sql à côté d'un source qui a changé.
            List<String> retraits = List.of();
            try {
                dossier = EcritureSorties.cheminReel(dossier); // refuse un lien ; tout ce qui suit s'y tient
                if (Files.isDirectory(dossier)) {
                    verrou = EcritureSorties.verrouiller(dossier);
                    retraits = EcritureSorties.retirerAnciennes(dossier, modeles());
                }
            } catch (IOException e) {
                err.println("erreur " + Codes.ECRITURE_SORTIE + ": " + detail(e));
                err.println("Compilation refusée : le dossier de sortie n'est pas utilisable. ATTENTION : s'il "
                        + "contient un ancien schéma, celui-ci ne correspond peut-être plus au source.");
                return 1;
            }

            Resultat resultat = compilation.apply(fichier);
            for (Diagnostic d : resultat.diagnostics()) {
                err.println(d);
            }
            int nbErreurs = resultat.erreurs().size();
            int nbAvertissements = resultat.avertissements().size();

            if (!resultat.reussie()) {
                for (String retrait : retraits) {
                    err.println(retrait);
                }
                err.println("Compilation refusée : " + nbErreurs + " erreur(s), " + nbAvertissements
                        + " avertissement(s). Aucune sortie n'est écrite.");
                return 1;
            }

            // Le schéma seulement s'il y a une table, le module, son listing et son manifeste seulement s'il y a une route.
            List<Sortie> sorties = new ArrayList<>();
            if (resultat.schemaSql() != null) {
                sorties.add(new Sortie(NOM_SCHEMA, GenerateurSql.MARQUEUR, resultat.schemaSql()));
            }
            if (resultat.moduleWasm() != null) {
                sorties.add(new Sortie(NOM_MODULE, GenerateurWasm.marqueurWasm(), resultat.moduleWasm()));
                sorties.add(new Sortie(NOM_LISTING, GenerateurWasm.MARQUEUR_WAT, resultat.moduleWat()));
                sorties.add(new Sortie(NOM_MANIFESTE, GenerateurWasm.MARQUEUR_MANIFESTE, resultat.manifeste()));
            }
            sorties.add(new Sortie(NOM_RAPPORT, GenerateurRapport.MARQUEUR, resultat.rapport()));
            List<String> noms = new ArrayList<>();
            for (Sortie s : sorties) {
                noms.add(s.nom());
            }
            try {
                EcritureSorties.refuserUnCheminChange(dossier);
                if (verrou == null) {
                    // Le dossier n'existait pas : il n'est créé que maintenant, la compilation ayant réussi.
                    Files.createDirectories(dossier);
                    verrou = EcritureSorties.verrouiller(dossier);
                }
                EcritureSorties.ecrire(dossier, sorties);
            } catch (IOException e) {
                err.println("erreur " + Codes.ECRITURE_SORTIE + ": " + detail(e));
                for (String retrait : retraits) {
                    err.println(retrait);
                }
                // Une écriture interrompue peut laisser un schéma sans son rapport : on retire nos sorties,
                // sauf si c'est une autre compilation qui tient le dossier (ce sont alors les siennes).
                if (verrou != null) {
                    try {
                        EcritureSorties.refuserUnCheminChange(dossier);
                        EcritureSorties.retirerAnciennes(dossier, modeles());
                    } catch (IOException e2) {
                        err.println("ATTENTION : le dossier de sortie peut contenir un schéma sans son rapport.");
                    }
                }
                err.println("Compilation refusée : les sorties n'ont pas pu être écrites.");
                return 1;
            }
            out.println("Compilation terminée sans erreur, " + nbAvertissements + " avertissement(s).");
            out.println("Sorties écrites dans " + Echappement.chemin(sortie) + " : " + String.join(", ", noms));
            if (resultat.schemaSql() != null) {
                out.println("Rappel : schema.sql n'a été testé contre aucun PostgreSQL. Relis " + NOM_RAPPORT + ".");
            }
            if (resultat.moduleWasm() != null) {
                out.println("Rappel : module.wasm n'a été chargé dans aucun moteur par cette compilation. Relis "
                        + NOM_RAPPORT + ".");
            }
            return 0;
        } finally {
            if (verrou != null) {
                verrou.close();
            }
        }
    }

    private static String detail(IOException e) {
        return e instanceof EcritureSorties.Refus ? e.getMessage()
                : "Écriture impossible (" + e.getClass().getSimpleName() + ").";
    }

    /**
     * Toutes les sorties possibles, pour reconnaître les nôtres à leur début. Toutes sont retirées avant de compiler,
     * même celles que ce source ne produira pas : un vieux schema.sql ne survit pas à la suppression des tables.
     */
    private static List<Sortie> modeles() {
        byte[] marqueurWasm = GenerateurWasm.marqueurWasm();
        return List.of(
                new Sortie(NOM_SCHEMA, GenerateurSql.MARQUEUR, GenerateurSql.MARQUEUR),
                new Sortie(NOM_MODULE, marqueurWasm, marqueurWasm),
                new Sortie(NOM_LISTING, GenerateurWasm.MARQUEUR_WAT, GenerateurWasm.MARQUEUR_WAT),
                new Sortie(NOM_MANIFESTE, GenerateurWasm.MARQUEUR_MANIFESTE, GenerateurWasm.MARQUEUR_MANIFESTE),
                new Sortie(NOM_RAPPORT, GenerateurRapport.MARQUEUR, GenerateurRapport.MARQUEUR));
    }

    /**
     * Le source ne doit être ni dans le dossier de sortie, ni nommé comme une sortie : sinon
     * « retirer les anciennes sorties » pourrait supprimer le fichier qu'on nous demande de compiler
     * (c'est arrivé : un schema.sql généré, donné par erreur comme source). Rend le message d'erreur, ou null.
     */
    private static String conflitAvecLeSource(String fichier, Path dossier) {
        Path source;
        try {
            source = Path.of(fichier).toAbsolutePath();
        } catch (InvalidPathException | java.io.IOError e) {
            return null; // chemin invalide : le compilateur le dira (L006), et rien ne sera supprimé à cet endroit
        }
        Path nom = source.getFileName();
        for (String reserve : new String[] {NOM_SCHEMA, NOM_RAPPORT, NOM_MODULE, NOM_LISTING, NOM_MANIFESTE,
            EcritureSorties.NOM_DU_VERROU}) {
            if (nom != null && nom.toString().equalsIgnoreCase(reserve)) {
                return "Le fichier source porte le nom d'une sortie du compilateur (`" + reserve + "`). "
                        + "Renomme-le : un source ne s'appelle pas comme une sortie.";
            }
        }
        Path parent = source.getParent();
        try {
            if (parent != null && Files.isDirectory(dossier) && Files.isDirectory(parent)
                    && Files.isSameFile(parent, dossier)) {
                return "Le fichier source est dans le dossier de sortie. Donne à --sortie un autre dossier "
                        + "(par exemple un sous-dossier) : le compilateur supprime et remplace des fichiers dans celui-là.";
            }
        } catch (IOException e) {
            return "Impossible de vérifier que le fichier source n'est pas dans le dossier de sortie ("
                    + e.getClass().getSimpleName() + ").";
        }
        return null;
    }
}
