package langage.tests;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import langage.Compilateur;
import langage.Resultat;
import langage.generation.GenerateurRapport;
import langage.generation.GenerateurSql;

/**
 * TestsInstantane tient notes.lg et suivant.lg ; ici, le module à badge (ses trois sorties à relire, dans
 * exemples/attendu/badge) et, pour chaque exemple, avec et sans `--http`, l'empreinte SHA-256 de chacune de ses
 * sorties (exemples/attendu/empreintes.txt). Que ces sorties soient justes, ce sont les suites de l'hôte et de la
 * base qui le disent ; ici, aucune ne change sans qu'on le voie.
 *
 * Si le compilateur change volontairement ses sorties, régénérer puis RELIRE la différence : java -cp out
 * langage.Main compiler exemples\base\notes-badge.lg --http --sortie exemples\attendu\badge (sans garder
 * module.wasm ni module.wat : leurs empreintes sont dans le manifeste et le rapport) java -cp out
 * langage.tests.TestsSortiesExactes.
 */
public final class TestsSortiesExactes {

    private static final List<String> SORTIES = List.of("manifeste.txt", "module.wasm", "module.wat", "rapport-securite.md",
            "schema.sql");

    /** Récrit empreintes.txt : l'argument est le dossier du projet. */
    public static void main(String[] args) throws Exception {
        Outils.racine = Path.of(args[0]).toAbsolutePath().normalize();
        Files.writeString(attendu("empreintes.txt"), String.join("\n", empreintes()) + "\n");
    }

    private static Path attendu(String nom) {
        return Outils.exemples().resolve("attendu").resolve(nom);
    }

    private static List<byte[]> sorties(Path source, boolean http) {
        Resultat r = Compilateur.compilerFichier(source.toString(), GenerateurSql.ROLE_APPLICATIF, http);
        Verif.vrai(r.reussie(), source.getFileName() + " compile : " + r.erreurs());
        List<byte[]> l = new ArrayList<>();
        for (String s : new String[] {r.manifeste(), null, r.moduleWat(), r.rapport(), r.schemaSql()}) {
            l.add(s == null ? null : s.getBytes(StandardCharsets.UTF_8));
        }
        l.set(1, r.moduleWasm());
        return l;
    }

    /** Une ligne par exemple, option et sortie, dans un ordre fixe ; `-` : pas de cette sortie. */
    private static List<String> empreintes() throws Exception {
        List<Path> sources = new ArrayList<>();
        for (Path dossier : new Path[] {Outils.exemples(), Outils.exemples().resolve("base"), Outils.exemples().resolve("wasm")}) {
            try (var fichiers = Files.list(dossier)) {
                fichiers.filter(p -> p.toString().endsWith(".lg")).sorted().forEach(sources::add);
            }
        }
        List<String> lignes = new ArrayList<>();
        for (Path source : sources) {
            for (boolean http : new boolean[] {false, true}) {
                List<byte[]> sorties = sorties(source, http);
                for (int k = 0; k < SORTIES.size(); k++) {
                    lignes.add(Outils.exemples().relativize(source).toString().replace('\\', '/') + (http ? " --http " : " ")
                            + SORTIES.get(k) + " " + (sorties.get(k) == null ? "-" : GenerateurRapport.sha256(sorties.get(k))));
                }
            }
        }
        return lignes;
    }

    private static void comparer(String quoi, List<String> attendues, List<String> obtenues) {
        for (int k = 0; k < Math.max(attendues.size(), obtenues.size()); k++) {
            Verif.egal(k < attendues.size() ? attendues.get(k) : "(fin)", k < obtenues.size() ? obtenues.get(k) : "(fin)",
                    quoi + ", ligne " + (k + 1));
        }
    }

    public void testLesSortiesDuModuleABadge() {
        List<byte[]> sorties = sorties(Outils.exemples().resolve("base").resolve("notes-badge.lg"), true);
        for (int k : new int[] {0, 3, 4}) {
            comparer("badge/" + SORTIES.get(k), Outils.lire(attendu("badge").resolve(SORTIES.get(k))).replace("\r\n", "\n").lines()
                    .toList(), new String(sorties.get(k), StandardCharsets.UTF_8).lines().toList());
        }
    }

    public void testLesEmpreintesDeToutesLesSorties() throws Exception {
        comparer("empreintes.txt", Outils.lire(attendu("empreintes.txt")).lines().toList(), empreintes());
    }
}
