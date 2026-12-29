import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Unisson : les fichiers d'une page (option `--page <dossier>` de Serveur), lus TOUS en mémoire au démarrage. Le
 * serveur cherche ensuite l'adresse demandée, telle quelle, dans cette table : aucune requête ne devient un chemin
 * de fichier, il n'y a donc ni `..`, ni `%2e`, ni fichier ajouté après coup. Le chargement refuse tout, sans rien
 * servir, dès qu'un fichier du dossier n'est pas de ceux qu'on publie : nom caché (`.env`, `.git`), extension hors
 * de la liste, lien ou jonction, dossier trop profond, trop de fichiers ou d'octets. Un fichier change :
 * redémarrer.
 */
final class Vitrine {

    static final int FICHIERS_MAX = 512;
    static final long OCTETS_MAX = 8L * 1024 * 1024;
    static final int PROFONDEUR_MAX = 8;
    static final String ACCUEIL = "/index.html";

    /** Ni point en tête, ni autre chose que l'ASCII sans signe particulier : le nom est aussi, tel quel, un bout d'adresse. */
    private static final Pattern NOM = Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9._-]{0,99}");
    private static final Map<String, String> TYPES = Map.ofEntries(Map.entry("html", "text/html; charset=utf-8"),
            Map.entry("js", "text/javascript; charset=utf-8"), Map.entry("css", "text/css; charset=utf-8"),
            Map.entry("svg", "image/svg+xml"), Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"),
            Map.entry("webp", "image/webp"), Map.entry("ico", "image/x-icon"), Map.entry("woff2", "font/woff2"));

    /** Un fichier servi : son adresse (celle du journal : un nom de cette table, jamais celle du client), son type, ses octets. */
    record Fichier(String adresse, String type, byte[] octets) {
    }

    private final Map<String, Fichier> fichiers = new TreeMap<>();
    private long total;

    private Vitrine() {
    }

    /** Lit le dossier ; `Hote.Refuse` si un seul de ses fichiers n'est pas publiable, ou s'il n'a pas d'accueil. */
    static Vitrine lire(Path dossier) throws Hote.Refuse {
        Vitrine v = new Vitrine();
        try {
            v.parcourir(dossier, "", 0);
        } catch (IOException | java.nio.file.DirectoryIteratorException e) {
            throw new Hote.Refuse("page : dossier illisible (" + e.getClass().getSimpleName() + ")");
        }
        Fichier accueil = v.fichiers.get(ACCUEIL);
        if (accueil == null) {
            throw new Hote.Refuse("page : le dossier n'a pas de fichier index.html");
        }
        v.fichiers.put("/", accueil);
        return v;
    }

    private void parcourir(Path dossier, String prefixe, int profondeur) throws IOException, Hote.Refuse {
        BasicFileAttributes d = attributs(dossier);
        if (!d.isDirectory() || d.isOther() || d.isSymbolicLink()) {
            throw new Hote.Refuse("page : " + nomme(prefixe) + " n'est pas un dossier ordinaire (lien ou jonction refuses)");
        }
        if (profondeur > PROFONDEUR_MAX) {
            throw new Hote.Refuse("page : dossiers trop profonds (" + PROFONDEUR_MAX + " au plus)");
        }
        try (DirectoryStream<Path> flux = Files.newDirectoryStream(dossier)) {
            for (Path p : flux) {
                String nom = p.getFileName().toString();
                String adresse = prefixe + "/" + nom;
                if (!NOM.matcher(nom).matches()) {
                    throw new Hote.Refuse("page : nom refuse, " + nomme(adresse) + " (lettres, chiffres, `.`, `_`, `-`, sans"
                            + " point en tete)");
                }
                BasicFileAttributes a = attributs(p);
                if (a.isDirectory() && !a.isOther()) {
                    parcourir(p, adresse, profondeur + 1);
                } else if (a.isRegularFile() && !a.isOther()) {
                    ajouter(p, adresse, nom);
                } else {
                    throw new Hote.Refuse("page : " + nomme(adresse) + " n'est ni un fichier ni un dossier ordinaire (lien ou"
                            + " jonction refuses)");
                }
            }
        }
    }

    private void ajouter(Path p, String adresse, String nom) throws IOException, Hote.Refuse {
        String type = TYPES.get(nom.substring(nom.lastIndexOf('.') + 1));
        if (type == null || nom.indexOf('.') < 0) {
            throw new Hote.Refuse("page : extension refusee, " + nomme(adresse) + " (" + String.join(", ", new java.util.TreeSet<>(
                    TYPES.keySet())) + ")");
        }
        if (fichiers.size() == FICHIERS_MAX) {
            throw new Hote.Refuse("page : plus de " + FICHIERS_MAX + " fichiers");
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (InputStream in = Files.newInputStream(p, LinkOption.NOFOLLOW_LINKS)) {
            byte[] b = new byte[8192];
            for (int n = in.read(b); n >= 0; n = in.read(b)) {
                total += n;
                if (total > OCTETS_MAX) {
                    throw new Hote.Refuse("page : plus de " + OCTETS_MAX + " octets en tout");
                }
                o.write(b, 0, n);
            }
        }
        fichiers.put(adresse, new Fichier(adresse, type, o.toByteArray()));
    }

    private static BasicFileAttributes attributs(Path p) throws IOException {
        return Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static String nomme(String adresse) {
        return adresse.isEmpty() ? "le dossier" : Hote.texte(adresse);
    }

    /** Le fichier de cette adresse exacte, ou null. */
    Fichier fichier(String chemin) {
        return fichiers.get(chemin);
    }

    /** Les adresses servies, `/` comprise. */
    java.util.Set<String> adresses() {
        return java.util.Collections.unmodifiableSet(fichiers.keySet());
    }

    long octets() {
        return total;
    }
}
