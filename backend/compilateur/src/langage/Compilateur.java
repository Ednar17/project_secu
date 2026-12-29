package langage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;

import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;
import langage.diagnostic.Diagnostic.Gravite;
import langage.diagnostic.Journal;
import langage.diagnostic.Position;
import langage.generation.GenerateurRapport;
import langage.generation.GenerateurSql;
import langage.generation.GenerateurWasm;
import langage.generation.Tampon;
import langage.lexique.CaracteresInterdits;
import langage.securite.ControleDeSecurite;
import langage.securite.ControlesDeSecurite;
import langage.semantique.ControleDesRegles;
import langage.semantique.Modele;
import langage.semantique.Resolveur;
import langage.syntaxe.AnalyseurSyntaxique;
import langage.syntaxe.Arbre.Programme;

/**
 * La chaîne du compilateur, de la lecture du fichier aux sorties en mémoire.
 * Cette classe n'écrit rien sur le disque (voir sortie.EcritureSorties).
 *
 *   octets -> texte UTF-8 strict -> caractères interdits -> analyse syntaxique
 *   -> noms et types -> contrôles de sécurité -> SQL, module et rapport
 *
 * Une phase ne tourne que si la précédente le permet, et les sorties ne sont produites que s'il n'y a AUCUNE
 * erreur. Le SQL n'est produit que s'il y a une table, le module (binaire et listing) que s'il y a une route ; le
 * rapport toujours.
 */
public final class Compilateur {

    private Compilateur() {
    }

    public static final String VERSION = "etape-1";

    /** Lit le fichier (au plus 1 Mo + 1 octet, par un flux borné) et le compile. */
    public static Resultat compilerFichier(String chemin) {
        return compilerFichier(chemin, GenerateurSql.ROLE_APPLICATIF);
    }

    /** @param role le nom du rôle applicatif du schéma (option --role) */
    public static Resultat compilerFichier(String chemin, String role) {
        return compilerFichier(chemin, role, false);
    }

    /**
     * @param http l'option --http : chaque route qui ne lit pas la base a aussi son export HTTP ;
     *             avec un bloc `badge`, une route `connected` qui lit une table aussi (GenerateurWasm.servieParPages)
     */
    public static Resultat compilerFichier(String chemin, String role, boolean http) {
        // Un fil déjà interrompu (fichier hors délai en mode lot) ne commence même pas : sinon la lecture,
        // elle-même coupée par l'interruption, rendrait un faux « fichier illisible ».
        Annulation.verifier();
        Path fichier;
        try {
            fichier = Path.of(chemin);
        } catch (InvalidPathException e) {
            return echec(chemin, Codes.FICHIER_ILLISIBLE, "Ce chemin de fichier n'est pas valide.");
        }
        // Un fichier spécial (console, tube) pourrait ne jamais finir : on ne lit que les fichiers ordinaires.
        if (!Files.isRegularFile(fichier)) {
            return echec(chemin, Codes.FICHIER_ILLISIBLE,
                    "Fichier source introuvable, ou ce n'est pas un fichier ordinaire. Vérifie le chemin.");
        }
        byte[] octets;
        try (InputStream flux = Files.newInputStream(fichier)) {
            // On ne se fie pas à la taille annoncée : on lit, mais jamais plus que la limite + 1.
            octets = flux.readNBytes(Limites.TAILLE_MAX_SOURCE + 1);
        } catch (IOException | SecurityException e) {
            Annulation.verifier(); // lecture coupée par l'interruption : c'est une annulation, pas un fichier illisible
            return echec(chemin, Codes.FICHIER_ILLISIBLE, "Impossible de lire le fichier source ("
                    + e.getClass().getSimpleName() + "). Vérifie les droits d'accès.");
        }
        return compilerOctets(chemin, octets, role, http);
    }

    /** Décode en UTF-8 strict (un octet invalide est une erreur, jamais remplacé) puis compile. */
    public static Resultat compilerOctets(String nom, byte[] octets) {
        return compilerOctets(nom, octets, GenerateurSql.ROLE_APPLICATIF);
    }

    public static Resultat compilerOctets(String nom, byte[] octets, String role) {
        return compilerOctets(nom, octets, role, false);
    }

    public static Resultat compilerOctets(String nom, byte[] octets, String role, boolean http) {
        if (octets.length > Limites.TAILLE_MAX_SOURCE) {
            return echec(nom, Codes.SOURCE_TROP_GROS, messageTropGros());
        }
        CharsetDecoder decodeur = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer entree = ByteBuffer.wrap(octets);
        CharBuffer sortie = CharBuffer.allocate(octets.length + 1);
        CoderResult resultat = decodeur.decode(entree, sortie, true);
        if (resultat.isError()) {
            // Position de l'octet fautif : la ligne se compte en sauts de ligne, la colonne en octets.
            int ligne = 1;
            int debutDeLigne = 0;
            for (int k = 0; k < entree.position(); k++) {
                if (octets[k] == '\n') {
                    ligne++;
                    debutDeLigne = k + 1;
                }
            }
            Journal journal = new Journal();
            journal.erreur(Codes.UTF8_INVALIDE, new Position(nom, ligne, entree.position() - debutDeLigne + 1),
                    "Le fichier n'est pas de l'UTF-8 valide (octet fautif à cet endroit ; la colonne compte des "
                            + "octets). Enregistre-le en UTF-8.");
            return new Resultat(journal.tries(), null, null);
        }
        sortie.flip();
        String texte = sortie.toString();
        if (!texte.isEmpty() && texte.charAt(0) == (char) 0xFEFF) {
            texte = texte.substring(1); // marque d'ordre d'octets en tête : tolérée, retirée
        }
        // L'empreinte est celle des octets lus, marque comprise : elle égale `sha256sum fichier.lg`.
        return compiler(nom, texte, GenerateurRapport.sha256(octets), role, http);
    }

    /** Compile un texte déjà décodé (son empreinte est celle de ses octets UTF-8). */
    public static Resultat compilerTexte(String nom, String texte) {
        return compiler(nom, texte, null, GenerateurSql.ROLE_APPLICATIF, false);
    }

    public static Resultat compilerTexte(String nom, String texte, String role) {
        return compiler(nom, texte, null, role, false);
    }

    public static Resultat compilerTexte(String nom, String texte, String role, boolean http) {
        return compiler(nom, texte, null, role, http);
    }

    /**
     * Ne lève jamais d'exception, sauf CompilationAnnulee (mode lot, fichier hors délai) :
     * tout le reste finit en diagnostic.
     *
     * @param empreinte SHA-256 des octets du fichier, ou null pour la calculer sur le texte
     * @param role      le nom du rôle applicatif ; un nom refusé est une erreur, rien n'est produit
     */
    private static Resultat compiler(String nom, String texte, String empreinte, String role, boolean http) {
        String refus = GenerateurSql.refusDuRole(role);
        if (refus != null) {
            return echec(nom, Codes.OPTION_INVALIDE, "Option --role : " + refus);
        }
        Journal journal = new Journal();
        String schemaSql = null;
        String rapport = null;
        byte[] moduleWasm = null;
        String moduleWat = null;
        String manifeste = null;
        try {
            if (texte.length() > Limites.TAILLE_MAX_SOURCE) {
                journal.erreur(Codes.SOURCE_TROP_GROS, new Position(nom, 1, 1), messageTropGros());
            } else {
                CaracteresInterdits.verifier(nom, texte, journal);
            }
            if (!journal.aDesErreurs()) {
                Programme programme = new AnalyseurSyntaxique(nom, texte, journal).analyser();
                if (!journal.aDesErreurs()) {
                    Modele modele = new Resolveur(programme, journal).resoudre();
                    if (modele.badge != null && GenerateurSql.refusDeLaForme(GenerateurSql.roleDuBadge(role)) != null) {
                        // le rôle du badge porte le nom du rôle applicatif suivi de `_badge`.
                        journal.erreur(Codes.OPTION_INVALIDE, modele.badge.decl().pos(), "Option --role : avec un bloc "
                                + "`badge`, le rôle du badge s'appelle comme le rôle applicatif suivi de `_badge`, et ce "
                                + "nom dépasserait " + Limites.LONGUEUR_MAX_IDENTIFIANT + " caractères. Raccourcis le nom "
                                + "du rôle.");
                    }
                    if (modele.tables.isEmpty() && modele.routes.isEmpty() && !journal.aDesErreurs()) {
                        journal.erreur(Codes.SYNTAXE, new Position(nom, 1, 1), "Ce fichier ne déclare ni table ni "
                                + "route. Un fichier vide est sans doute une erreur : déclare au moins une `table` ou "
                                + "une `route`.");
                    }
                    new ControleDesRegles(modele, journal).verifier();
                    for (ControleDeSecurite controle : ControlesDeSecurite.TOUS) {
                        Annulation.verifier();
                        controle.verifier(modele, journal);
                    }
                    if (!journal.aDesErreurs()) {
                        if (empreinte == null) {
                            empreinte = GenerateurRapport.sha256(texte.getBytes(StandardCharsets.UTF_8));
                        }
                        // Un seul budget pour toutes les sorties : leur taille totale est bornée.
                        Tampon.Budget budget = Tampon.Budget.desSorties();
                        GenerateurSql generateur = null;
                        if (!modele.tables.isEmpty()) {
                            generateur = new GenerateurSql(modele, budget, role);
                            schemaSql = generateur.generer();
                        }
                        GenerateurWasm module = null;
                        if (!modele.routes.isEmpty()) {
                            module = new GenerateurWasm(modele, budget, role, http);
                            moduleWasm = module.binaire();
                            moduleWat = module.listing();
                            // Le manifeste : écrit par le générateur du module, depuis les tables du binaire.
                            manifeste = module.manifeste(VERSION, empreinte, schemaSql);
                        }
                        // Le rapport lit dans le générateur du module les contrôles qu'il a émis.
                        rapport = new GenerateurRapport(modele, generateur, module, budget).generer(VERSION,
                                nomCourt(nom), empreinte, schemaSql, moduleWasm, moduleWat, manifeste,
                                journal.avertissements());
                    }
                }
            }
        } catch (Annulation.CompilationAnnulee e) {
            throw e; // le mode lot a abandonné ce fichier : on s'arrête vraiment
        } catch (BudgetDePreuve.PreuveTropCouteuse e) {
            // ce qui n'a pas pu être prouvé est refusé, jamais admis par défaut. Rien n'est encore produit.
            journal.erreur(Codes.PREUVE_TROP_COUTEUSE, e.ici() != null ? e.ici() : new Position(nom, 1, 1), "Les règles de ce "
                    + "fichier sont trop coûteuses à prouver : le compilateur a fait " + Limites.TRAVAIL_DE_PREUVE
                    + " pas de calcul sans pouvoir dire si elles sont sûres ; il s'est arrêté à cette règle. Simplifie-les : "
                    + "moins de `exists` par règle, des chaînes de tables plus courtes.");
        } catch (Tampon.SortieTropGrosse e) {
            schemaSql = null;
            rapport = null;
            moduleWasm = null;
            moduleWat = null;
            manifeste = null;
            journal.erreur(Codes.SORTIE_TROP_GROSSE, new Position(nom, 1, 1), e.raison() != null ? e.raison()
                    : "Ce source ferait produire plus de " + (Limites.TAILLE_MAX_SORTIES / (1024 * 1024)) + " Mo de"
                    + " sorties (schéma, module, listing, manifeste et rapport réunis). Ses règles ou ses routes sont"
                    + " trop grosses ou trop nombreuses : simplifie-les, ou découpe le source.");
        } catch (RuntimeException | StackOverflowError | OutOfMemoryError e) {
            // Dans le doute, on refuse : aucune sortie, et une erreur qui ne peut pas passer inaperçue.
            // On lâche d'abord ce qui a été produit : après une panne de mémoire, il faut de la place pour le dire.
            schemaSql = null;
            rapport = null;
            moduleWasm = null;
            moduleWat = null;
            manifeste = null;
            journal.erreurInterne(new Position(nom, 1, 1), "Erreur interne du compilateur ("
                    + e.getClass().getSimpleName() + "). Rien n'est produit. C'est un bogue du compilateur : "
                    + "signale-le avec le fichier source.");
        }
        return new Resultat(journal.tries(), schemaSql, rapport, moduleWasm, moduleWat, manifeste);
    }

    private static Resultat echec(String nom, String code, String message) {
        Diagnostic d = new Diagnostic(Gravite.ERREUR, code, new Position(nom, 1, 1), message);
        return new Resultat(List.of(d), null, null);
    }

    private static String messageTropGros() {
        return "Le fichier source dépasse " + Limites.TAILLE_MAX_SOURCE + " octets (1 Mo). Découpe-le.";
    }

    /** Le nom du fichier sans ses dossiers : le rapport ne doit pas dépendre de l'endroit où l'on compile. */
    private static String nomCourt(String nom) {
        int coupe = Math.max(nom.lastIndexOf('/'), nom.lastIndexOf('\\'));
        return nom.substring(coupe + 1);
    }
}
