import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Comment les essais de hote\base joignent la base jetable, écrit une seule fois. Son mot de passe est dans le fichier que
 * PGPASSFILE nomme (base-jetable\acces.ps1) : le pilote l'y prend seul pour les connexions que les essais ouvrent
 * eux-mêmes ; l'hôte, lui, ne lit jamais ce fichier : il reçoit le mot de passe par sa configuration ou par
 * --secrets-de-la-base, comme en vrai. Jamais affiché, jamais en argument.
 */
final class Jetable {
    private Jetable() {
    }

    /**
     * À jouer par le superutilisateur après chaque création de rôles d'essai : ceux qui se connectent prennent son mot de
     * passe, par son vérificateur SCRAM (le mot de passe lui-même n'est pas dans l'ordre, donc dans aucun journal).
     */
    static final String ARMER = "DO $armer$ DECLARE r record; BEGIN FOR r IN SELECT rolname FROM pg_catalog.pg_authid WHERE rolcanlogin"
            + " AND rolpassword IS NULL AND pg_catalog.left(rolname, 3) = 'dv_' LOOP EXECUTE pg_catalog.format('ALTER ROLE %I PASSWORD"
            + " %L', r.rolname, (SELECT rolpassword FROM pg_catalog.pg_authid WHERE rolname = 'postgres')); END LOOP; END $armer$";

    /** Le mot de passe de la base jetable : le dernier champ de la seule ligne du fichier. */
    private static String motDePasse() {
        String f = System.getenv("PGPASSFILE");
        try {
            String l = Files.readString(Path.of(f == null ? "" : f), StandardCharsets.US_ASCII).trim();
            return l.substring(l.lastIndexOf(':') + 1);
        } catch (IOException e) {
            throw new IllegalStateException("le fichier du mot de passe de la base jetable ne se lit pas (PGPASSFILE) : "
                    + e.getClass().getSimpleName());
        }
    }

    /** La configuration de l'hôte pour ce rôle d'essai, avec son mot de passe. */
    static Base.Configuration configuration(int port, String base, String role) {
        return new Base.Configuration("127.0.0.1", port, base, role, motDePasse());
    }

    /** Ces arguments, puis `--secrets-de-la-base` et un fichier neuf : une ligne par rôle nommé par une option `--role...`. */
    static String[] avec(String... arguments) {
        Set<String> roles = new LinkedHashSet<>();
        for (int k = 0; k + 1 < arguments.length; k++) {
            if (arguments[k].startsWith("--role")) {
                roles.add(arguments[k + 1]);
            }
        }
        StringBuilder lignes = new StringBuilder();
        for (String r : roles) {
            lignes.append(r).append(' ').append(motDePasse()).append('\n');
        }
        String[] r = Arrays.copyOf(arguments, arguments.length + 2);
        try {
            Path f = Files.createTempFile("secrets-d-essai-", ".txt");
            f.toFile().deleteOnExit();
            Files.writeString(f, lignes, StandardCharsets.US_ASCII);
            r[arguments.length] = "--secrets-de-la-base";
            r[arguments.length + 1] = f.toString();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return r;
    }
}
