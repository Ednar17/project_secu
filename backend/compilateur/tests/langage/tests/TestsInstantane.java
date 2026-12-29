package langage.tests;

import java.nio.file.Files;
import java.nio.file.Path;

import langage.Compilateur;
import langage.Resultat;

/**
 * Test « instantané » : les deux sorties de exemples/notes.lg sont comparées, octet
 * pour octet, aux fichiers relus à la main dans exemples/attendu.
 *
 * Si le compilateur change volontairement ses sorties, régénérer puis RELIRE :
 *   java -cp out langage.Main compiler exemples\notes.lg --sortie exemples\attendu
 */
public final class TestsInstantane {

    private static void comparer(String nom, String obtenu) {
        Path fichier = Outils.exemples().resolve("attendu").resolve(nom);
        Verif.vrai(Files.isRegularFile(fichier), "instantané absent : " + fichier);
        // Un retrait git peut convertir les fins de ligne : on les ramène à LF avant de comparer.
        String attendu = Outils.lire(fichier).replace("\r\n", "\n");
        Verif.vrai(!obtenu.contains("\r"), nom + " : le compilateur n'écrit que des fins de ligne LF");
        if (!attendu.equals(obtenu)) {
            String[] a = attendu.split("\n", -1);
            String[] o = obtenu.split("\n", -1);
            int k = 0;
            while (k < a.length && k < o.length && a[k].equals(o[k])) {
                k++;
            }
            throw new AssertionError(nom + " diffère de l'instantané à la ligne " + (k + 1)
                    + "\n    attendu : " + (k < a.length ? a[k] : "(fin)")
                    + "\n    obtenu  : " + (k < o.length ? o[k] : "(fin)"));
        }
    }

    private static Resultat notes() {
        Resultat r = Compilateur.compilerFichier(Outils.exemples().resolve("notes.lg").toString());
        Verif.vrai(r.reussie(), "notes.lg compile");
        return r;
    }

    public void testSchemaSql() {
        comparer("schema.sql", notes().schemaSql());
    }

    public void testRapportDeSecurite() {
        comparer("rapport-securite.md", notes().rapport());
    }
}
