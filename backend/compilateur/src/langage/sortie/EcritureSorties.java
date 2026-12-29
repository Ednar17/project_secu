package langage.sortie;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Écriture des fichiers de sortie dans le dossier donné, et seulement là.
 *
 *  - un nom de sortie est un simple nom de fichier : pas de dossier, pas de « .. »,
 *    pas de nom réservé de Windows ; la cible résolue doit rester dans le dossier ;
 *  - écriture atomique : tout est d'abord écrit dans des fichiers temporaires du même
 *    dossier, puis chaque fichier est mis en place par un renommage atomique ;
 *  - on ne suit pas un lien et on n'écrase pas un fichier qui n'est pas à nous : une cible existante doit être un
 *    fichier ordinaire à nous, c'est-à-dire un texte dont la première ligne ENTIÈRE est notre marqueur (le
 *    marqueur, puis `\n` ou `\r\n`), ou `module.wasm` qui commence par le sien ;
 *  - nos anciennes sorties sont supprimées AVANT de compiler : un vieux schéma ne survit ni
 *    à une compilation qui échoue, ni à une panne au milieu ;
 *  - le dossier de sortie n'est pas un lien, et un verrou empêche deux compilations d'y écrire à la fois ;
 *  - son chemin réel est lu avant de compiler, et relu juste avant d'écrire ou de retirer : si lui, ou un dossier
 *    au-dessus de lui, est devenu un lien entre-temps, rien n'est créé ni supprimé au bout.
 *
 * Java n'offre pas, sous Windows, d'ouvrir un dossier puis d'y travailler sans repasser par son chemin.
 *
 * Une panne entre deux renommages laisse une sortie neuve à côté d'un ancien rapport (les empreintes SHA-256 du
 * rapport permettent de le voir).
 */
public final class EcritureSorties {

    private EcritureSorties() {
    }

    /**
     * Un fichier à écrire, en octets. Le marqueur est le début de tout fichier que nous produisons sous ce nom. Pour
     * `module.wasm`, un préfixe d'octets : l'en-tête et la section `langage:genere`.
     */
    public record Sortie(String nom, byte[] marqueur, byte[] contenu, boolean texte) {
        /** Une sortie texte, écrite en UTF-8 ; un contenu null ne sert qu'à reconnaître le marqueur. */
        public Sortie(String nom, String marqueur, String contenu) {
            this(nom, marqueur.getBytes(StandardCharsets.UTF_8),
                    contenu == null ? null : contenu.getBytes(StandardCharsets.UTF_8), true);
        }

        /** Une sortie binaire : elle est nôtre si elle commence par le marqueur, octet pour octet. */
        public Sortie(String nom, byte[] marqueur, byte[] contenu) {
            this(nom, marqueur, contenu, false);
        }
    }

    /** Refus volontaire d'écrire ; le message est en français et ne recopie aucun texte extérieur. */
    public static final class Refus extends IOException {
        private static final long serialVersionUID = 1L;

        Refus(String message) {
            super(message);
        }
    }

    private static final Set<String> NOMS_RESERVES_WINDOWS = Set.of("con", "prn", "aux", "nul",
            "com1", "com2", "com3", "com4", "com5", "com6", "com7", "com8", "com9",
            "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9");

    /** Le fichier verrou posé dans le dossier de sortie le temps d'une compilation. */
    public static final String NOM_DU_VERROU = "langage.verrou";

    /**
     * Refuse un dossier de sortie qui est un lien symbolique ou une jonction : écrire « dans ce dossier » écrirait
     * ailleurs.
     */
    public static void refuserUnLien(Path dossier) throws IOException {
        if (!Files.exists(dossier, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        BasicFileAttributes attributs = Files.readAttributes(dossier, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (attributs.isSymbolicLink() || attributs.isOther()) {
            throw new Refus("Le dossier donné à --sortie est un lien (ou une jonction) vers un autre endroit : "
                    + "il n'est pas suivi. Donne le vrai dossier.");
        }
        if (!attributs.isDirectory()) {
            throw new Refus("Le chemin donné à --sortie existe et n'est pas un dossier.");
        }
    }

    /** Un lien plus haut dans le chemin est suivi, une fois : ici. */
    public static Path cheminReel(Path dossier) throws IOException {
        refuserUnLien(dossier);
        Path absolu = dossier.toAbsolutePath();
        Path existant = absolu;
        while (existant.getParent() != null && !Files.exists(existant, LinkOption.NOFOLLOW_LINKS)) {
            existant = existant.getParent();
        }
        return existant.toRealPath().resolve(existant.relativize(absolu)).normalize();
    }

    /**
     * Refuse un chemin rendu par cheminReel qui ne mène plus où il menait : le dossier, ou un dossier au-dessus de
     * lui, est devenu un lien depuis. À appeler juste avant d'y créer ou d'y supprimer quoi que ce soit.
     */
    public static void refuserUnCheminChange(Path reel) throws IOException {
        if (!cheminReel(reel).equals(reel)) {
            throw cheminChange();
        }
    }

    private static Refus cheminChange() {
        return new Refus("Le chemin du dossier de sortie a changé pendant la compilation : un dossier au-dessus de lui "
                + "est devenu un lien (ou une jonction), ou son nom n'est pas celui que le système écrit (`sortie.`). Rien n'est "
                + "écrit ni supprimé au bout.");
    }

    private static Path reelInchange(Path dossier) throws IOException {
        Path reel = dossier.toRealPath();
        if (!reel.equals(dossier)) {
            throw cheminChange();
        }
        return reel;
    }

    /** Le verrou d'un dossier de sortie ; le fermer le rend et retire le fichier verrou. */
    public static final class Verrou implements AutoCloseable {
        private final Path fichier;
        private final FileChannel canal;
        private final FileLock prise;

        private Verrou(Path fichier, FileChannel canal, FileLock prise) {
            this.fichier = fichier;
            this.canal = canal;
            this.prise = prise;
        }

        
        public void close() {
            try {
                prise.release();
                canal.close();
                // Au bout d'un lien posé depuis, un fichier du même nom n'est pas le nôtre.
                refuserUnCheminChange(fichier.getParent());
                Files.deleteIfExists(fichier);
            } catch (IOException e) {
                // Un fichier verrou vide resté là ne gêne pas la compilation suivante.
            }
        }
    }

    /**
     * Prend le verrou du dossier (qui doit exister), ou lève Refus si une autre compilation le tient.
     * Le verrou est celui du système : il tombe tout seul si le processus meurt. Deux compilations
     * vers le même dossier ne peuvent donc pas mélanger leurs sorties ; la seconde échoue.
     */
    public static Verrou verrouiller(Path dossier) throws IOException {
        Path fichier = reelInchange(dossier).resolve(NOM_DU_VERROU);
        if (Files.exists(fichier, LinkOption.NOFOLLOW_LINKS)
                && (!Files.isRegularFile(fichier, LinkOption.NOFOLLOW_LINKS) || Files.size(fichier) != 0)) {
            throw new Refus("`" + NOM_DU_VERROU + "` existe dans le dossier de sortie et n'est pas un verrou de ce "
                    + "compilateur (ce n'est pas un fichier vide) : il n'est pas touché. Déplace-le.");
        }
        String occupe = "Une autre compilation est en cours vers ce dossier de sortie (verrou `" + NOM_DU_VERROU
                + "`). Celle-ci n'écrit rien. Relance quand l'autre a fini.";
        FileChannel canal;
        try {
            canal = FileChannel.open(fichier, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            // Ce n'est pas « occupé » : le fichier verrou n'a pas pu être créé. On ne prétend pas savoir pourquoi.
            throw new Refus("Impossible de créer le verrou `" + NOM_DU_VERROU + "` dans le dossier de sortie ("
                    + e.getClass().getSimpleName() + ") : le dossier n'est peut-être pas inscriptible. Rien n'est écrit.");
        }
        FileLock prise = null;
        try {
            prise = canal.tryLock();
        } catch (OverlappingFileLockException e) {
            // tenu par une autre compilation de ce même processus
        } catch (IOException e) {
            canal.close();
            throw new Refus("Impossible de prendre le verrou `" + NOM_DU_VERROU + "` du dossier de sortie ("
                    + e.getClass().getSimpleName() + "). Rien n'est écrit.");
        }
        if (prise == null) {
            canal.close();
            throw new Refus(occupe);
        }
        return new Verrou(fichier, canal, prise);
    }

    /** Écrit toutes les sorties, ou lève une IOException. */
    public static void ecrire(Path dossier, List<Sortie> sorties) throws IOException {
        for (Sortie s : sorties) {
            verifierNom(s.nom());
            // Ce que nous écrivons doit être reconnu comme nôtre à la compilation suivante, par la même règle.
            if (s.contenu() == null || !porteLeMarqueur(s.contenu(), s)) {
                throw new Refus("La sortie `" + s.nom() + "` ne porte pas son marqueur (pour un texte, sa première ligne "
                        + "entière) : bogue du compilateur.");
            }
        }
        refuserUnLien(dossier);
        Files.createDirectories(dossier);
        Path reel = reelInchange(dossier);

        List<Path> cibles = new ArrayList<>();
        for (Sortie s : sorties) {
            Path cible = cibleDans(reel, s.nom());
            if (Files.exists(cible, LinkOption.NOFOLLOW_LINKS) && !estANous(cible, s)) {
                throw new Refus("`" + s.nom() + "` existe déjà dans le dossier de sortie et n'a pas été produit par "
                        + "ce compilateur (ou c'est un lien ou un dossier) : il n'est pas écrasé. "
                        + "Déplace-le, ou choisis un autre dossier.");
            }
            cibles.add(cible);
        }

        List<Path> temporaires = new ArrayList<>();
        try {
            for (Sortie s : sorties) {
                Path temporaire = Files.createTempFile(reel, "sortie-", ".partiel");
                temporaires.add(temporaire);
                Files.write(temporaire, s.contenu());
            }
            for (int k = 0; k < sorties.size(); k++) {
                Files.move(temporaires.get(k), cibles.get(k), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            for (Path temporaire : temporaires) {
                Files.deleteIfExists(temporaire);
            }
        }
    }

    /**
     * Avant de compiler : supprime nos anciennes sorties du dossier.
     * Rend, pour l'affichage, ce qui a été fait pour chaque nom concerné.
     * Un fichier du même nom qui n'est pas à nous est laissé en place, et c'est dit.
     */
    public static List<String> retirerAnciennes(Path dossier, List<Sortie> modeles) throws IOException {
        List<String> faits = new ArrayList<>();
        if (!Files.isDirectory(dossier)) {
            return faits;
        }
        Path reel = reelInchange(dossier);
        for (Sortie s : modeles) {
            verifierNom(s.nom());
            Path cible = cibleDans(reel, s.nom());
            if (!Files.exists(cible, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            if (estANous(cible, s)) {
                Files.delete(cible);
                faits.add("ancienne sortie supprimée : " + s.nom());
            } else {
                faits.add("ATTENTION : `" + s.nom() + "` existe dans le dossier de sortie mais n'a pas été produit "
                        + "par ce compilateur ; il est laissé en place et ne correspond pas au source");
            }
        }
        return faits;
    }

    /** Refuse tout ce qui n'est pas un simple nom de fichier inoffensif. */
    static void verifierNom(String nom) throws Refus {
        boolean correct = nom != null && !nom.isEmpty() && nom.length() <= 64
                && !nom.startsWith(".") && !nom.endsWith(".") && !nom.contains("..");
        if (correct) {
            for (int k = 0; k < nom.length(); k++) {
                char c = nom.charAt(k);
                boolean permis = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                        || c == '.' || c == '-' || c == '_';
                if (!permis) {
                    correct = false;
                }
            }
        }
        if (correct) {
            String base = nom.contains(".") ? nom.substring(0, nom.indexOf('.')) : nom;
            if (NOMS_RESERVES_WINDOWS.contains(base.toLowerCase(Locale.ROOT))) {
                correct = false;
            }
        }
        if (!correct) {
            throw new Refus("Nom de fichier de sortie refusé : on n'écrit que de simples noms de fichier, "
                    + "dans le dossier de sortie.");
        }
    }

    private static Path cibleDans(Path dossierReel, String nom) throws Refus {
        Path cible = dossierReel.resolve(nom).normalize();
        if (!dossierReel.equals(cible.getParent())) {
            throw new Refus("Refus d'écrire hors du dossier de sortie.");
        }
        return cible;
    }

    /** Vrai si la cible est un fichier ordinaire (pas un lien) qui porte le marqueur de cette sortie. */
    private static boolean estANous(Path cible, Sortie s) throws IOException {
        if (!Files.isRegularFile(cible, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try (InputStream flux = Files.newInputStream(cible, LinkOption.NOFOLLOW_LINKS)) {
            // Deux octets de plus que le marqueur : la fin de ligne d'un texte, `\n` ou `\r\n`.
            return porteLeMarqueur(flux.readNBytes(s.marqueur().length + 2), s);
        }
    }

    /** Pour un binaire : le début des octets. */
    private static boolean porteLeMarqueur(byte[] octets, Sortie s) {
        byte[] marqueur = s.marqueur();
        if (!commencePar(octets, marqueur)) {
            return false;
        }
        if (!s.texte()) {
            return true;
        }
        int fin = marqueur.length;
        return (octets.length > fin && octets[fin] == '\n')
                || (octets.length > fin + 1 && octets[fin] == '\r' && octets[fin + 1] == '\n');
    }

    private static boolean commencePar(byte[] contenu, byte[] marqueur) {
        return contenu.length >= marqueur.length
                && Arrays.equals(contenu, 0, marqueur.length, marqueur, 0, marqueur.length);
    }
}
