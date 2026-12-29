package langage.tests;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import langage.Compilateur;
import langage.Resultat;
import langage.diagnostic.Diagnostic;

/**
 * Les fichiers d'exemple. Chaque fichier de exemples/refuses déclare en première
 * ligne le code attendu et la ligne : « // attendu: S001 ligne 12 ».
 * Le test vérifie le code ET la ligne, et qu'aucune sortie n'est produite.
 */
public final class TestsExemples {

    private static final Pattern EN_TETE = Pattern.compile("// attendu: ([A-Z][0-9]{3}) ligne ([0-9]{1,6})");

    private static final Map<String, String> CAS_EXIGES = new LinkedHashMap<>();

    static {
        CAS_EXIGES.put("sans-regle-read.lg", "S001");
        CAS_EXIGES.put("sans-regle-write.lg", "S001");
        CAS_EXIGES.put("sans-regle-delete.lg", "S001");
        CAS_EXIGES.put("text-sans-borne.lg", "S004");
        CAS_EXIGES.put("ref-inconnue.lg", "T005");
        CAS_EXIGES.put("champ-inconnu-dans-regle.lg", "T006");
        CAS_EXIGES.put("regle-non-booleenne.lg", "T007");
        CAS_EXIGES.put("comparaison-de-secret.lg", "S003");
        CAS_EXIGES.put("me-sans-table-user.lg", "T009");
        CAS_EXIGES.put("doublon-de-table.lg", "T002");
        CAS_EXIGES.put("doublon-de-champ.lg", "T003");
        CAS_EXIGES.put("bornes-inversees.lg", "T010");
        CAS_EXIGES.put("cycle-d-alias.lg", "T011");
        CAS_EXIGES.put("route-pas-encore.lg", "X001");
        // Ajoutés avec les exigences de sécurité :
        CAS_EXIGES.put("me-sous-negation.lg", "S005");
        CAS_EXIGES.put("cycle-de-lecture.lg", "S006");
        CAS_EXIGES.put("extend-seul-ne-suffit-pas.lg", "S001");
        CAS_EXIGES.put("route-nom-inconnu.lg", "T017");
        CAS_EXIGES.put("route-resultat-non-int.lg", "X001");
        CAS_EXIGES.put("route-en-double.lg", "T019");
        CAS_EXIGES.put("route-parametre-en-double.lg", "T018");
        CAS_EXIGES.put("route-connected.lg", "X001");
        CAS_EXIGES.put("route-me.lg", "X001");
        CAS_EXIGES.put("route-litteral-19-chiffres.lg", "L002");
        CAS_EXIGES.put("route-methode-post.lg", "X001");
        CAS_EXIGES.put("route-parametre-de-chemin.lg", "X001");
        CAS_EXIGES.put("route-type-de-parametre.lg", "X001");
        CAS_EXIGES.put("route-table-dans-le-corps.lg", "X001");
        CAS_EXIGES.put("route-parametre-nom-de-table.lg", "T002");
        CAS_EXIGES.put("route-texte-sans-borne.lg", "S004");
        CAS_EXIGES.put("route-bool-dans-un-calcul.lg", "T008");
        CAS_EXIGES.put("route-resultat-d-un-autre-type.lg", "T008");
        CAS_EXIGES.put("route-comparaisons-enchainees.lg", "P001");
        CAS_EXIGES.put("route-memoire-trop-grande.lg", "B002");
        CAS_EXIGES.put("lecture-sans-connected.lg", "S014");
        CAS_EXIGES.put("lecture-par-une-table-consultee.lg", "S014");
        CAS_EXIGES.put("lecture-table-inconnue.lg", "T017");
        CAS_EXIGES.put("lecture-resultat-d-une-autre-table.lg", "T008");
        CAS_EXIGES.put("lecture-avec-parametre.lg", "X001");
        CAS_EXIGES.put("lecture-dans-un-calcul.lg", "X001");
        CAS_EXIGES.put("lecture-connected-sans-user.lg", "T009");
        CAS_EXIGES.put("lecture-list-hors-resultat.lg", "T014");
        CAS_EXIGES.put("lecture-par-pages-sans-bras.lg", "S016");
        CAS_EXIGES.put("unicite-bavarde.lg", "S017");
        CAS_EXIGES.put("unicite-d-un-email.lg", "T022");
        CAS_EXIGES.put("date-donnee-par-la-route.lg", "T023");
        CAS_EXIGES.put("pseudo-sans-unicite.lg", "T025");
    }

    private static List<Path> fichiersRefuses() {
        List<Path> fichiers = new ArrayList<>();
        try (var flux = Files.list(Outils.exemples().resolve("refuses"))) {
            flux.filter(p -> p.getFileName().toString().endsWith(".lg")).forEach(fichiers::add);
        } catch (IOException e) {
            throw new AssertionError("dossier exemples/refuses illisible : " + e);
        }
        fichiers.sort(null);
        return fichiers;
    }

    public void testNotesCompileAvecLeSeulAvertissementAttendu() {
        String source = Outils.notes();
        Verif.vrai(source.startsWith("// attendu: OK\n"), "notes.lg annonce « attendu: OK » en première ligne");
        Resultat r = Compilateur.compilerFichier(Outils.exemples().resolve("notes.lg").toString());
        // `public or author == me` : une note publique se lit sans être connecté. C'est voulu, et c'est dit.
        Verif.egal(List.of("avertissement S002@30"), diagnostics(r), "un seul diagnostic sur notes.lg");
        Verif.vrai(r.reussie(), "les sorties sont produites");
    }

    public void testModerationCompileAvecSesAvertissements() {
        // L'exemple des formes ajoutées au tour de corrections : `connected` et un champ d'autorité.
        Path fichier = Outils.exemples().resolve("moderation.lg");
        Verif.vrai(Outils.lire(fichier).startsWith("// attendu: OK"), "moderation.lg annonce « attendu: OK »");
        Resultat r = Compilateur.compilerFichier(fichier.toString());
        Verif.egal(List.of("avertissement S011@27", "avertissement S011@30", "avertissement S011@39", "avertissement S012@39"),
                diagnostics(r), "`connected` avertit toujours, et une seconde fois quand la table porte une donnée personnelle ; "
                + "un modérateur qui supprime tout message est un `connected` restreint (S011, ligne 30)");
        Verif.vrai(r.reussie(), "les sorties sont produites");
        Verif.contient(r.schemaSql(), "  \"moderator\" boolean DEFAULT FALSE NOT NULL,", "champ d'autorité : faux par défaut");
        Verif.contient(r.schemaSql(), "GRANT INSERT (\"id\", \"email\", \"password\") ON \"public\".\"User\" TO \"app\";",
                "le rôle applicatif ne peut pas créer un modérateur");
        Verif.contient(r.schemaSql(), "GRANT UPDATE (\"email\", \"password\") ON \"public\".\"User\" TO \"app\";",
                "ni se nommer modérateur, ni changer une clé");
    }

    private static List<String> diagnostics(Resultat r) {
        return r.diagnostics().stream()
                .map(d -> (d.estErreur() ? "erreur " : "avertissement ") + d.code() + "@" + d.position().ligne()).toList();
    }

    public void testChaqueFichierRefuseDonneLeCodeEtLaLigneAnnonces() {
        List<Path> fichiers = fichiersRefuses();
        Verif.vrai(fichiers.size() >= 14, "au moins 14 fichiers refusés, trouvé " + fichiers.size());
        for (Path fichier : fichiers) {
            String nom = fichier.getFileName().toString();
            String premiereLigne = Outils.lire(fichier).split("\r?\n", 2)[0];
            Matcher m = EN_TETE.matcher(premiereLigne);
            Verif.vrai(m.matches(), nom + " : première ligne mal formée (« // attendu: S001 ligne 12 ») : " + premiereLigne);
            String code = m.group(1);
            int ligne = Integer.parseInt(m.group(2));

            Resultat r = Compilateur.compilerFichier(fichier.toString());
            Verif.vrai(!r.reussie() && r.schemaSql() == null && r.rapport() == null, nom + " : doit être refusé, sans sortie");
            boolean aLaLigne = false;
            for (Diagnostic d : r.erreurs()) {
                Verif.egal(code, d.code(), nom + " : toutes les erreurs doivent porter le code annoncé (" + d + ")");
                if (d.position().ligne() == ligne) {
                    aLaLigne = true;
                }
                Verif.vrai(d.position().colonne() >= 1 && !d.message().isEmpty(), nom + " : erreur complète");
            }
            Verif.vrai(aLaLigne, nom + " : erreur " + code + " attendue ligne " + ligne + ", obtenu " + Outils.codes(r));
        }
    }

    public void testLesCasExigesSontTousLa() {
        for (Map.Entry<String, String> cas : CAS_EXIGES.entrySet()) {
            Path fichier = Outils.exemples().resolve("refuses").resolve(cas.getKey());
            Verif.vrai(Files.isRegularFile(fichier), "fichier exigé absent : " + cas.getKey());
            String premiereLigne = Outils.lire(fichier).split("\r?\n", 2)[0];
            Verif.vrai(premiereLigne.startsWith("// attendu: " + cas.getValue() + " ligne "),
                    cas.getKey() + " doit annoncer " + cas.getValue() + ", trouvé : " + premiereLigne);
        }
    }

    public void testUnSeulDefautParFichierRefuse() {
        // Chaque fichier isole une faute : une erreur, sauf les cycles (une erreur par élément du cycle).
        for (Path fichier : fichiersRefuses()) {
            String nom = fichier.getFileName().toString();
            Resultat r = Compilateur.compilerFichier(fichier.toString());
            // Le cycle Note/Share touche quatre règles : les deux lectures, et les write et delete de Share.
            int attendu = nom.equals("cycle-d-alias.lg") ? 2 : nom.equals("cycle-de-lecture.lg") ? 4 : 1;
            Verif.egal(attendu, r.erreurs().size(), nom + " : nombre d'erreurs " + Outils.codes(r));
        }
    }
}
