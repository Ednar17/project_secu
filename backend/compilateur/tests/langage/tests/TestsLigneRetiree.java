package langage.tests;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import langage.Main;
import langage.Resultat;
import langage.diagnostic.Codes;

/**
 * Tests « une ligne change ». On part de exemples/notes.lg, qui compile, on retire
 * ou on altère UNE ligne, et on vérifie que la compilation échoue avec le bon code,
 * à la bonne ligne, et qu'aucun fichier de sortie n'est écrit.
 */
public final class TestsLigneRetiree {

    private static int numero;

    /** Remplace une ligne entière (elle doit exister une seule fois, sinon le test lui-même est faux). */
    private static String remplacer(String source, String avant, String apres) {
        String ligne = "\n" + avant + "\n";
        Verif.egal(1, Outils.compter(source, ligne), "la ligne à muter doit exister une seule fois : " + avant);
        return source.replace(ligne, apres == null ? "\n" : "\n" + apres + "\n");
    }

    private static String retirer(String source, String ligne) {
        return remplacer(source, ligne, null);
    }

    private static int ligneDe(String source, String debutDeLigne) {
        String[] lignes = source.split("\n", -1);
        int trouvee = -1;
        for (int k = 0; k < lignes.length; k++) {
            if (lignes[k].startsWith(debutDeLigne)) {
                Verif.vrai(trouvee == -1, "ligne ambiguë : " + debutDeLigne);
                trouvee = k + 1;
            }
        }
        Verif.vrai(trouvee != -1, "ligne introuvable : " + debutDeLigne);
        return trouvee;
    }

    /**
     * Vérifie le refus en mémoire (code et ligne), puis par la ligne de commande :
     * code de retour 1, et le dossier de sortie n'existe même pas.
     */
    private static void doitEchouer(String source, String code, int ligne, String... autresCodesPermis) {
        if (autresCodesPermis.length == 0) {
            Outils.refuse(source, code, ligne);
        } else {
            Resultat r = Outils.compiler(source);
            Verif.vrai(Outils.codes(r).contains(code + "@" + ligne), "erreur " + code + " attendue ligne " + ligne
                    + ", obtenu " + Outils.codes(r));
            for (langage.diagnostic.Diagnostic d : r.erreurs()) {
                Verif.vrai(d.code().equals(code) || List.of(autresCodesPermis).contains(d.code()), "code imprévu : " + d);
            }
            Verif.vrai(r.schemaSql() == null && r.rapport() == null, "aucune sortie quand il y a une erreur");
        }

        Path travail = Outils.dossierDeTravail("ligne-" + (++numero));
        Path fichier = travail.resolve("modifie.lg");
        Path sortie = travail.resolve("sortie");
        try {
            Files.write(fichier, source.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AssertionError("écriture du modifie impossible : " + e);
        }
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int retour = Main.executer(new String[] {"compiler", fichier.toString(), "--sortie", sortie.toString()},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err, true, StandardCharsets.UTF_8));
        Verif.egal(1, retour, "code de retour 1 pour un modifie refusé");
        Verif.contient(err.toString(StandardCharsets.UTF_8), "erreur " + code, "le code est affiché");
        Verif.vrai(!Files.exists(sortie), "aucun dossier ni fichier de sortie après un refus");
        Verif.egal(List.of("modifie.lg"), Outils.fichiersDe(travail), "rien d'autre n'est écrit à côté");
    }

    public void testLeProgrammeDeDepartCompile() {
        Outils.accepte(Outils.notes());
    }

    // ------------------------------------------------------------------ S001

    public void testS001RetirerChaqueRegleDeChaqueTable() {
        String notes = Outils.notes();
        String[][] regles = {
            {"User", "  access read when id == me"},
            {"User", "  access write when id == me"},
            {"User", "  access delete when never"},
            {"Note", "  access read when public or author == me"},
            {"Note", "  access write when author == me"},
            {"Note", "  access delete when author == me"},
            {"Share", "  access read when with == me or owner == me"},
            {"Share", "  access write when owner == me and note.author == me"},
            {"Share", "  access delete when owner == me"},
        };
        for (String[] regle : regles) {
            String modifie = retirer(notes, regle[1]);
            doitEchouer(modifie, Codes.S001_REGLE_MANQUANTE, ligneDe(modifie, "table " + regle[0] + " {"));
        }
    }

    public void testS001RetirerLesTroisReglesDUneTable() {
        String modifie = Outils.notes();
        modifie = retirer(modifie, "  access read when with == me or owner == me");
        modifie = retirer(modifie, "  access write when owner == me and note.author == me");
        modifie = retirer(modifie, "  access delete when owner == me");
        Resultat r = Outils.refuse(modifie, Codes.S001_REGLE_MANQUANTE, ligneDe(modifie, "table Share {"));
        Verif.egal(3, r.erreurs().size(), "trois erreurs : read, write, delete");
    }

    public void testS001LaRegleDuExtendNeRemplacePasCelleDeLaTable() {
        // Note garde une règle de lecture par son extend, mais la table ne la porte plus elle-même.
        String modifie = retirer(Outils.notes(), "  access read when public or author == me");
        doitEchouer(modifie, Codes.S001_REGLE_MANQUANTE, ligneDe(modifie, "table Note {"));
    }

    // ------------------------------------------------------------------ S002

    public void testS002OuvrirUneRegleDonneUnAvertissementVisible() {
        String modifie = remplacer(Outils.notes(), "  access read when public or author == me", "  access read when always");
        int ligne = ligneDe(modifie, "  access read when always");
        Resultat r = Outils.accepte(modifie);
        Verif.egal(1, r.avertissements().size(), "un avertissement");
        Verif.egal(Codes.S002_ACCES_TOUJOURS + "@" + ligne,
                r.avertissements().get(0).code() + "@" + r.avertissements().get(0).position().ligne(), "code et ligne");
        Verif.contient(r.rapport(), "- S002, ligne " + ligne + " : ", "repris dans le rapport");
        Verif.contient(r.rapport(), "Classe : ouverte à tous, même sans être connecté (`always`).", "la règle est classée ouverte");

        // Par la ligne de commande : l'avertissement est affiché, le code de retour reste 0.
        Path travail = Outils.dossierDeTravail("ligne-s002");
        Path fichier = travail.resolve("ouvert.lg");
        try {
            Files.write(fichier, modifie.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int retour = Main.executer(new String[] {"compiler", fichier.toString(), "--sortie", travail.resolve("s").toString()},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err, true, StandardCharsets.UTF_8));
        Verif.egal(0, retour, "un avertissement ne fait pas échouer");
        Verif.contient(err.toString(StandardCharsets.UTF_8), "avertissement S002", "l'avertissement est affiché");
    }

    public void testS002RetirerMeDUneRegleAvertit() {
        String modifie = remplacer(Outils.notes(), "  access read when public or author == me", "  access read when public");
        Resultat r = Outils.accepte(modifie);
        Verif.egal(1, r.avertissements().size(), "une règle sans me est signalée");
        Verif.egal(Codes.S002_ACCES_TOUJOURS, r.avertissements().get(0).code(), "code S002");
    }

    public void testS002EcrireTrueALaPlaceDeAlwaysEstRefuse() {
        String modifie = remplacer(Outils.notes(), "  access read when public or author == me", "  access read when true");
        doitEchouer(modifie, Codes.CONDITION_CONSTANTE, ligneDe(modifie, "  access read when true"));
    }

    // ------------------------------------------------------------------ S003

    public void testS003ComparerLeMotDePasse() {
        String modifie = remplacer(Outils.notes(), "  access write when id == me",
                "  access write when id == me and password == email");
        // `email` lu par une règle de User devient aussi un champ d'autorité qui n'est pas un Bool (S009).
        doitEchouer(modifie, Codes.S003_SECRET_COMPARE, ligneDe(modifie, "  access write when id == me and password"),
                Codes.S009_CHAMP_D_AUTORITE);
    }

    public void testS003ComparerLeMotDePasseDepuisUneAutreTable() {
        String modifie = remplacer(Outils.notes(), "  access delete when author == me",
                "  access delete when author == me and exists User(id == author, password == title)");
        doitEchouer(modifie, Codes.S003_SECRET_COMPARE, ligneDe(modifie, "  access delete when author == me and exists"));
        modifie = remplacer(Outils.notes(), "  access delete when author == me",
                "  access delete when author == me and author.password == title");
        doitEchouer(modifie, Codes.S003_SECRET_COMPARE, ligneDe(modifie, "  access delete when author == me and author.pass"));
    }

    // ------------------------------------------------------------------ S004

    public void testS004RetirerLaBorneDUnAlias() {
        String modifie = remplacer(Outils.notes(), "type Title = Text<1..200>", "type Title = Text");
        doitEchouer(modifie, Codes.S004_TEXTE_SANS_BORNE, ligneDe(modifie, "  title: Title"));
        modifie = remplacer(Outils.notes(), "type Password = Text<12..200>", "type Password = Text");
        doitEchouer(modifie, Codes.S004_TEXTE_SANS_BORNE, ligneDe(modifie, "  password: Secret<Password>"));
    }

    public void testS004RemplacerUnAliasParTextNu() {
        String modifie = remplacer(Outils.notes(), "  body: Body", "  body: Text");
        doitEchouer(modifie, Codes.S004_TEXTE_SANS_BORNE, ligneDe(modifie, "  body: Text"));
    }

    // ------------------------------------------------------------------ S005 et S006

    public void testS005NierUneRegleQuiUtiliseMe() {
        String modifie = remplacer(Outils.notes(), "  access delete when owner == me", "  access delete when owner != me");
        doitEchouer(modifie, Codes.S005_ME_SOUS_NEGATION, ligneDe(modifie, "  access delete when owner != me"));
        modifie = remplacer(Outils.notes(), "  access write when author == me", "  access write when not (author == me)");
        doitEchouer(modifie, Codes.S005_ME_SOUS_NEGATION, ligneDe(modifie, "  access write when not"));
    }

    public void testS006RevenirALaVersionCycliqueDeLaPageDeConception() {
        String modifie = remplacer(Outils.notes(), "  access read when with == me or owner == me",
                "  access read when with == me or note.author == me");
        doitEchouer(modifie, Codes.S006_CYCLE_DE_LECTURE, ligneDe(modifie, "  access read when with == me or note.author"));
    }

    // ------------------------------------------------------------------ noms et types

    public void testAutresChangements() {
        String notes = Outils.notes();
        String modifie = retirer(notes, "type Body = Text<0..20_000>");
        doitEchouer(modifie, Codes.TYPE_INCONNU, ligneDe(modifie, "  body: Body"));

        modifie = retirer(notes, "  public: Bool");
        doitEchouer(modifie, Codes.CHAMP_INCONNU, ligneDe(modifie, "  access read when public or author == me"));

        modifie = remplacer(notes, "  author: Ref<User>", "  author: Ref<Author>");
        Verif.vrai(!Outils.compiler(modifie).reussie(), "référence vers une table inconnue refusée");

        modifie = remplacer(notes, "  access write when author == me", "  access write when author == this");
        doitEchouer(modifie, Codes.TYPES_INCOMPATIBLES, ligneDe(modifie, "  access write when author == this"));

        modifie = remplacer(notes, "type Title = Text<1..200>", "type Title = Text<200..1>");
        doitEchouer(modifie, Codes.BORNES_INVALIDES, ligneDe(modifie, "type Title"));

        modifie = remplacer(notes, "table Share {", "table Note {");
        Verif.vrai(!Outils.compiler(modifie).reussie(), "deux tables du même nom refusées");
    }

    public void testRetirerNImporteQuelleLigneNeDonneJamaisDErreurInterne() {
        String[] lignes = Outils.notes().split("\n", -1);
        int refuses = 0;
        for (int k = 0; k < lignes.length; k++) {
            StringBuilder modifie = new StringBuilder();
            for (int j = 0; j < lignes.length; j++) {
                if (j != k) {
                    modifie.append(lignes[j]).append('\n');
                }
            }
            Resultat r = Outils.compiler(modifie.toString());
            Verif.vrai(r.erreurs().stream().noneMatch(d -> d.code().equals(Codes.ERREUR_INTERNE)),
                    "erreur interne en retirant la ligne " + (k + 1));
            if (!r.reussie()) {
                refuses++;
            }
            // Toute ligne « access » d'une table est indispensable.
            if (lignes[k].startsWith("  access") && k < lignes.length - 4) {
                Verif.vrai(!r.reussie(), "retirer la ligne " + (k + 1) + " devrait faire échouer : " + lignes[k]);
            }
        }
        Verif.vrai(refuses >= 20, "la plupart des retraits de ligne sont refusés, obtenu " + refuses);
    }
}
