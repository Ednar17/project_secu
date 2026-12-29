package langage.tests;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import langage.Compilateur;
import langage.Limites;
import langage.Main;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.generation.CodeurWasm;
import langage.generation.GenerateurRapport;
import langage.generation.GenerateurWasm;

/** Le module n'est exécuté ici par aucun moteur : c'est le rôle du banc (hote\banc). */
public final class TestsWasm {

    private static String hex(byte[] octets) {
        return HexFormat.ofDelimiter(" ").withUpperCase().formatHex(octets);
    }

    private static byte[] octets(int... valeurs) {
        byte[] b = new byte[valeurs.length];
        for (int k = 0; k < valeurs.length; k++) {
            b[k] = (byte) valeurs[k];
        }
        return b;
    }

    private static Resultat compilerExemple(String nom) {
        Resultat r = Compilateur.compilerFichier(Outils.exemples().resolve("wasm").resolve(nom).toString());
        Verif.vrai(r.erreurs().isEmpty() && r.moduleWasm() != null, nom + " compile : " + r.erreurs());
        return r;
    }

    static final List<String> SOURCES_DU_BANC = List.of("borne-64.lg", "comparaisons.lg", "difference.lg", "echo.lg",
            "oui.lg", "plus-un.lg", "somme.lg", "sortie-bornee.lg", "suivant.lg", "textes.lg");

    public void testLesExemplesDuBancCompilentSansAvertissement() throws IOException {
        List<String> noms = new ArrayList<>();
        try (var flux = Files.list(Outils.exemples().resolve("wasm"))) {
            flux.filter(p -> p.getFileName().toString().endsWith(".lg")).forEach(p -> noms.add(p.getFileName().toString()));
        }
        noms.sort(null);
        Verif.egal(SOURCES_DU_BANC, noms, "les sources de exemples\\wasm");
        for (String nom : noms) {
            Path fichier = Outils.exemples().resolve("wasm").resolve(nom);
            Verif.vrai(Outils.lire(fichier).startsWith("// attendu: OK\n"), nom + " annonce « attendu: OK » en première ligne");
            Resultat r = Compilateur.compilerFichier(fichier.toString());
            Verif.egal(List.of(), r.diagnostics(), nom + " : aucun diagnostic");
            Verif.vrai(r.reussie() && r.schemaSql() == null && r.moduleWasm() != null, nom + " : le module, sans schéma");
        }
    }

    /**
     * Chaque source de exemples\wasm passe sur le banc : banc.ps1 le compile, Banc.java en a le module dans son
     * tableau. Un source ajouté sans que le banc le joue ferait échouer ce test (le banc, lui, n'est pas lancé ici).
     */
    public void testLeBancJoueChaqueSourceDeExemplesWasm() {
        Path banc = Outils.racine.resolve("hote").resolve("banc");
        Matcher liste = Pattern.compile("\\$sources = @\\(([^)]*)\\)").matcher(Outils.lire(banc.resolve("banc.ps1")));
        Verif.vrai(liste.find(), "banc.ps1 donne la liste de ses sources");
        List<String> duScript = new ArrayList<>();
        for (String nom : liste.group(1).split(",")) {
            duScript.add(nom.strip().replace("'", "") + ".lg");
        }
        duScript.sort(null);
        Verif.egal(SOURCES_DU_BANC, duScript, "les sources que banc.ps1 compile");
        Matcher modules = Pattern.compile("new Module\\(\"([a-z0-9-]+)\"").matcher(Outils.lire(banc.resolve("Banc.java")));
        List<String> duBanc = new ArrayList<>();
        while (modules.find()) {
            if (!modules.group(1).equals("faux")) {
                duBanc.add(modules.group(1) + ".lg");
            }
        }
        duBanc.sort(null);
        Verif.egal(SOURCES_DU_BANC, duBanc, "les modules du tableau de Banc.java");
    }

    // ------------------------------------------------------------------ LEB128

    public void testLeb128Signe() {
        Object[][] cas = {
            {0L, "00"}, {1L, "01"}, {63L, "3F"}, {64L, "C0 00"}, {-64L, "40"}, {-65L, "BF 7F"}, {1000L, "E8 07"},
            {-1L, "7F"}, {127L, "FF 00"}, {-128L, "80 7F"}, {Long.MAX_VALUE, "FF FF FF FF FF FF FF FF FF 00"},
            {Long.MIN_VALUE, "80 80 80 80 80 80 80 80 80 7F"},
        };
        for (Object[] c : cas) {
            Verif.egal(c[1], hex(CodeurWasm.leb128Signe((Long) c[0])), "LEB128 signé de " + c[0]);
        }
    }

    public void testLeb128SansSigne() {
        Object[][] cas = {{0L, "00"}, {127L, "7F"}, {128L, "80 01"}, {624485L, "E5 8E 26"}, {0xFFFF_FFFFL, "FF FF FF FF 0F"}};
        for (Object[] c : cas) {
            Verif.egal(c[1], hex(CodeurWasm.leb128SansSigne((Long) c[0])), "LEB128 non signé de " + c[0]);
        }
        for (long hors : new long[] {-1L, 0x1_0000_0000L}) {
            try {
                CodeurWasm.leb128SansSigne(hors);
                throw new AssertionError("hors de 32 bits accepté : " + hors);
            } catch (IllegalStateException attendu) {
                // un compte ou une taille hors de u32 est un bogue du générateur : il s'arrête
            }
        }
    }

    /**
     * l'argument d'un `i32.const` est un s32 (norme, « Integers »). Le codeur l'écrit comme signe() dans ses bornes et
     * s'arrête hors d'elles, au lieu d'écrire un nombre que le moteur refuserait ou lirait autrement.
     */
    public void testLeb128Signe32() {
        Object[][] cas = {{0L, "00"}, {64L, "C0 00"}, {-64L, "40"}, {(long) Integer.MAX_VALUE, "FF FF FF FF 07"},
            {(long) Integer.MIN_VALUE, "80 80 80 80 78"}};
        for (Object[] c : cas) {
            Verif.egal(c[1], hex(CodeurWasm.leb128Signe32((Long) c[0])), "LEB128 signé de 32 bits de " + c[0]);
            Verif.egal(c[1], hex(CodeurWasm.leb128Signe((Long) c[0])), "le même codage que sur 64 bits, pour " + c[0]);
        }
        for (long hors : new long[] {Integer.MAX_VALUE + 1L, Integer.MIN_VALUE - 1L, 0xFFFF_FFFFL, Long.MAX_VALUE}) {
            try {
                CodeurWasm.leb128Signe32(hors);
                throw new AssertionError("i32.const hors de 32 bits accepté : " + hors);
            } catch (IllegalStateException attendu) {
                Verif.contient(attendu.getMessage(), "hors de 32 bits", hors + " : l'erreur interne");
            }
        }
    }

    /**
     * la taille de la mémoire est calculée en long et doit tenir dans un i32 positif (`reserver` la compare en
     * `i32.const`) ; au-delà, le générateur s'arrête. Les bornes de Limites l'empêchent, et le plafond du plus long
     * texte permis tient aussi dans un i32 : ces deux faits sont vérifiés ici, pour qu'une borne relevée un jour ne
     * passe pas en silence.
     */
    public void testLaTailleDeLaMemoireTientDansUnI32() {
        Verif.egal(16_777_216, GenerateurWasm.octetsDeLaMemoire(Limites.MAX_PAGES_DE_MEMOIRE), "256 pages");
        Verif.egal(2_147_418_112, GenerateurWasm.octetsDeLaMemoire(32_767), "32 767 pages, le plus qui tienne");
        for (int pages : new int[] {32_768, 65_536, Integer.MAX_VALUE, -1}) {
            try {
                GenerateurWasm.octetsDeLaMemoire(pages);
                throw new AssertionError("une mémoire de " + pages + " pages acceptée");
            } catch (IllegalStateException attendu) {
                Verif.contient(attendu.getMessage(), "hors d'un i32 positif", pages + " pages : l'erreur interne");
            }
        }
        Verif.vrai((long) Limites.MAX_PAGES_DE_MEMOIRE * Limites.PAGE <= Integer.MAX_VALUE,
                "la mémoire permise tient dans un i32 positif");
        Verif.vrai((long) Limites.OCTETS_PAR_CARACTERE * Limites.TEXTE_MAX <= Integer.MAX_VALUE,
                "le plafond du plus long texte permis tient dans un i32 positif");
    }

    // ------------------------------------------------------------------ le module de suivant.lg, calculé à la main

    /**
     * C'est l'annexe A de la conception (89 octets), plus le refus avec motif : le type `(i32) -> ()` (4 octets dans
     * la section des types), la section des imports `hote.refuser` (18 octets), la route devenue la fonction 1 (même
     * taille), et dans le sas `i32.const 1 ; call 0` avant le `unreachable` (4 octets).
     */
    private static final byte[] SUIVANT_A_LA_MAIN = octets(
            0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00,
            0x01, 0x0A, 0x02, 0x60, 0x01, 0x7F, 0x00, 0x60, 0x01, 0x7E, 0x01, 0x7E,
            0x02, 0x10, 0x01, 0x04, 0x68, 0x6F, 0x74, 0x65, 0x07, 0x72, 0x65, 0x66, 0x75, 0x73, 0x65, 0x72, 0x00, 0x00,
            0x03, 0x02, 0x01, 0x01,
            0x07, 0x10, 0x01, 0x0C, 0x47, 0x45, 0x54, 0x20, 0x2F, 0x73, 0x75, 0x69, 0x76, 0x61, 0x6E, 0x74, 0x00, 0x01,
            0x0A, 0x35, 0x01, 0x33, 0x01, 0x01, 0x7E,
            0x20, 0x00, 0x42, 0x00, 0x53, 0x20, 0x00, 0x42, 0xE8, 0x07, 0x55, 0x72,
            0x04, 0x40, 0x41, 0x01, 0x10, 0x00, 0x00, 0x0B,
            0x20, 0x00, 0x42, 0x01, 0x7C, 0x21, 0x01, 0x20, 0x00, 0x20, 0x01, 0x85, 0x42, 0x01, 0x20, 0x01, 0x85, 0x83,
            0x42, 0x00, 0x53, 0x04, 0x40, 0x00, 0x0B, 0x20, 0x01, 0x0B);

    public void testLeModuleDeSuivantEstCeluiCalculeALaMain() {
        Verif.egal(89 + 4 + 18 + 4, SUIVANT_A_LA_MAIN.length, "l'annexe A, plus le type, l'import et l'appel du refus");
        byte[] module = compilerExemple("suivant.lg").moduleWasm();
        byte[] marqueur = GenerateurWasm.marqueurWasm();
        // Le marqueur : l'en-tête, puis la section 0 nommée `langage:genere`, qui porte « module.wasm » (28 octets).
        Verif.egal("00 61 73 6D 01 00 00 00 00 1A 0E 6C 61 6E 67 61 67 65 3A 67 65 6E 65 72 65 6D 6F 64 75 6C 65 2E 77 61 73 6D",
                hex(marqueur), "les octets du marqueur");
        Verif.vrai(Arrays.equals(module, 0, marqueur.length, marqueur, 0, marqueur.length), "le module commence par le marqueur");
        byte[] sansMarqueur = new byte[8 + module.length - marqueur.length];
        System.arraycopy(module, 0, sansMarqueur, 0, 8);
        System.arraycopy(module, marqueur.length, sansMarqueur, 8, module.length - marqueur.length);
        Verif.egal(hex(SUIVANT_A_LA_MAIN), hex(sansMarqueur), "sans son marqueur, le module est celui calculé à la main");
        Verif.egal(143, module.length, "115 octets, plus les 28 de la section du marqueur");
    }

    // ------------------------------------------------------------------ le lecteur maison

    public void testLeLecteurRelitLeModuleDeSuivant() {
        LecteurWasm l = LecteurWasm.lire(compilerExemple("suivant.lg").moduleWasm());
        Verif.egal(List.of(0, 1, 2, 3, 7, 10), l.numeros(),
                "le marqueur, puis types, imports, fonctions, exports et code, dans l'ordre");
        Verif.egal(List.of(new LecteurWasm.Import("hote", "refuser", 0, 0)), l.imports, "un import : le refus avec motif");
        Verif.egal(0, l.memoires.size() + l.globales.size(), "ni mémoire, ni globale : aucun texte");
        Verif.egal(0L, l.nbTables, "aucune table");
        Verif.egal(List.of("langage:genere"), l.nomsPersonnalises, "une seule section personnalisée : le marqueur");
        Verif.egal("module.wasm", new String(l.contenusPersonnalises.get(0), StandardCharsets.UTF_8), "ce qu'elle porte");
        Verif.egal(List.of(new LecteurWasm.Export("GET /suivant", 0, 1)), l.exports,
                "exactement un export, la route, fonction 1 après l'import");
        Verif.egal(List.of("(i32) -> ()", "(i64) -> (i64)"), l.typesEnTexte(), "deux types : le refus, puis la route");
        Verif.egal(1, l.fonctions.size(), "une fonction définie");
        Verif.egal(List.of("i64"), l.fonctions.get(0).locales(), "une variable locale, pour la somme");
        Verif.egal(List.of("local.get 0", "i64.const 0", "i64.lt_s", "local.get 0", "i64.const 1000", "i64.gt_s", "i32.or",
                "if", "i32.const 1", "call 0", "unreachable", "end", "local.get 0", "i64.const 1", "i64.add", "local.set 1",
                "local.get 0", "local.get 1", "i64.xor", "i64.const 1", "local.get 1", "i64.xor", "i64.and", "i64.const 0",
                "i64.lt_s", "if", "unreachable", "end", "local.get 1"), l.fonctions.get(0).instructions(), "les instructions");
    }

    /**
     * Le module d'echo.lg : l'import du refus, une mémoire d'une page exportée, la globale `libre`, la route,
     * `reserver` et `$texte`. Les instructions de la route et de `reserver` sont relues une à une ; celles de `$texte`
     * par leurs refus (le banc d'essai les exécute).
     */
    public void testLeModuleDEcho() {
        LecteurWasm l = LecteurWasm.lire(compilerExemple("echo.lg").moduleWasm());
        Verif.egal(List.of(0, 1, 2, 3, 5, 6, 7, 10), l.numeros(), "types, imports, fonctions, mémoire, globale, exports, code");
        Verif.egal(List.of(new LecteurWasm.Import("hote", "refuser", 0, 0)), l.imports, "l'import du refus");
        Verif.egal(List.of(new LecteurWasm.Memoire(1, 1)), l.memoires,
                "une page : 200 caractères de 4 octets au plus ; le minimum est le maximum");
        Verif.egal(List.of(new LecteurWasm.Globale("i32", true, List.of("i32.const 0"))), l.globales, "libre, à 0");
        Verif.egal(List.of(new LecteurWasm.Export("GET /echo", 0, 1), new LecteurWasm.Export("reserver", 0, 2),
                new LecteurWasm.Export("memoire", 2, 0)), l.exports, "la route, la réservation, la mémoire");
        Verif.egal(List.of("(i32) -> ()", "(i32, i32) -> (i32, i32)", "(i32) -> (i32)", "(i32, i32, i32) -> (i32)"),
                l.typesEnTexte(), "le refus, la route (un texte reçu, un texte rendu), reserver, $texte (zone et plafond)");
        Verif.egal(List.of(1L, 2L, 3L), l.typesDesFonctions, "le type de chaque fonction définie");
        Verif.egal(List.of("local.get 0", "local.get 1", "i32.const 800", "call 3", "local.set 2", "local.get 2", "i32.const 1",
                "i32.lt_u", "local.get 2", "i32.const 200", "i32.gt_u", "i32.or", "if", "i32.const 5", "call 0", "unreachable",
                "end", "local.get 0", "local.get 1"), l.fonctions.get(0).instructions(),
                "la route : $texte avec le plafond de 800 octets (200 caractères de 4 octets au plus), puis le nombre de "
                        + "caractères entre 1 et 200 (refus 5), puis le texte rendu");
        Verif.egal(List.of("local.get 0", "i32.const 65536", "global.get 0", "i32.sub", "i32.gt_u", "if", "i32.const 6",
                "call 0", "unreachable", "end", "global.get 0", "global.get 0", "local.get 0", "i32.add", "global.set 0"),
                l.fonctions.get(1).instructions(), "reserver : refus 6 si la place ne tient pas, sinon libre avance");
        List<String> texte = l.fonctions.get(2).instructions();
        Verif.egal(List.of("i32", "i32", "i32", "i32", "i32", "i32", "i32"), l.fonctions.get(2).locales(),
                "$texte : p, fin, n, b, k, bas, haut (debut, longueur et plafond sont ses paramètres)");
        Verif.egal(List.of(5L, 4L, 3L, 3L, 3L), motifs(texte),
                "$texte : le plafond (5), puis NUL (4), tête invalide, caractère coupé, suite invalide (3)");
        Verif.egal(6, Outils.compter(String.join("\n", texte) + "\n", "unreachable\n"),
                "cinq refus, et l'arrêt sans motif d'une zone hors de la place réservée");
        Verif.egal(2, Outils.compter(String.join("\n", texte) + "\n", "i32.load8_u offset=0 align=1\n"),
                "l'octet de tête, puis chaque suite");
        // la zone d'abord (arrêt sans motif), puis le plafond (refus 5), avant toute lecture.
        int zone = texte.indexOf("unreachable");
        int plafond = texte.indexOf("i32.const 5");
        Verif.vrai(zone > 0 && !texte.get(zone - 1).equals("call 0"), "le premier arrêt de $texte est celui de la zone");
        Verif.egal(List.of("local.get 1", "local.get 2", "i32.gt_u", "if", "i32.const 5", "call 0", "unreachable", "end"),
                texte.subList(plafond - 4, plafond + 4), "le plafond : longueur > plafond, sans signe, refus 5");
        Verif.vrai(zone < plafond && plafond < texte.indexOf("i32.load8_u offset=0 align=1"),
                "la zone, puis le plafond, puis la lecture");
    }

    /** Le plafond passé à `$texte` avant chaque appel, route par route : l'`i32.const` qui précède `call $texte`. */
    private static List<List<Long>> plafonds(LecteurWasm l) {
        long numeroDeTexte = l.imports.size() + l.fonctions.size() - 1;
        List<List<Long>> parRoute = new ArrayList<>();
        for (LecteurWasm.Fonction f : l.fonctions.subList(0, l.fonctions.size() - 2)) {
            List<Long> plafonds = new ArrayList<>();
            List<String> i = f.instructions();
            for (int k = 0; k < i.size(); k++) {
                if (i.get(k).equals("call " + numeroDeTexte)) {
                    Verif.vrai(k > 0 && i.get(k - 1).startsWith("i32.const "), "un appel de $texte sans plafond écrit avant");
                    plafonds.add(Long.parseLong(i.get(k - 1).substring("i32.const ".length())));
                }
            }
            parRoute.add(plafonds);
        }
        return parRoute;
    }

    /**
     * chaque texte reçu est refusé (5) avant d'être lu s'il a plus de 4 octets par caractère permis ; la route passe à
     * `$texte` le plafond de CE paramètre, 4 fois sa borne haute, dans l'ordre des paramètres.
     */
    public void testLePlafondDOctetsSuitLaBorneDeChaqueTexte() {
        Verif.egal(List.of(List.of(800L), List.of(20L, 12L)), plafonds(LecteurWasm.lire(compilerExemple("textes.lg").moduleWasm())),
                "textes.lg : Text<0..200>, puis Text<1..5> et Text<0..3>");
        Verif.egal(List.of(List.of(200L, 0L), List.of(65536L)),
                plafonds(LecteurWasm.lire(TestsRoutes.accepteRoute(SOURCES_VARIEES[8]).moduleWasm())),
                "un alias Text<1..50>, un Text<0..0> (plafond 0 : seul le texte vide est lu), puis Text<2..16384>");
    }

    /**
     * le rapport annonce les motifs que le module emploie, et eux seuls ; le listing aussi. Sur chaque module des
     * exemples et des sources variées, les motifs écrits avant les `call 0` du binaire sont ceux de la ligne « Import
     * » du rapport et des lignes « ;; Refus » du listing.
     */
    public void testLeRapportNAnnonceQueLesMotifsDuModule() {
        List<Resultat> resultats = new ArrayList<>();
        for (String nom : SOURCES_DU_BANC) {
            resultats.add(compilerExemple(nom));
        }
        for (String source : SOURCES_VARIEES) {
            resultats.add(TestsRoutes.accepteRoute(source));
        }
        int annonces = 0;
        for (Resultat r : resultats) {
            LecteurWasm l = LecteurWasm.lire(r.moduleWasm());
            List<Long> employes = new ArrayList<>();
            for (LecteurWasm.Fonction f : l.fonctions) {
                employes.addAll(l.imports.isEmpty() ? List.of() : motifs(f.instructions()));
            }
            String ligne = r.rapport().lines().filter(x -> x.startsWith("- Import : ")).findFirst().orElse("");
            Verif.vrai(!ligne.isEmpty(), "le rapport a sa ligne Import");
            for (GenerateurWasm.Motif m : GenerateurWasm.Motif.values()) {
                boolean employe = employes.contains((long) m.code);
                Verif.egal(employe, ligne.contains(m.code + ", " + m.sens), "le motif " + m.code + " dans le rapport : " + ligne);
                Verif.egal(employe, r.moduleWat().contains(";; Refus " + m.code + " : " + m.sens + "."),
                        "le motif " + m.code + " dans le listing");
                annonces += employe ? 1 : 0;
            }
        }
        Verif.vrai(annonces >= 20, "le test voit des motifs annoncés (" + annonces + ")");
        Verif.contient(compilerExemple("suivant.lg").rapport(), "Motifs que ce module emploie : 1, un `Int` hors des bornes "
                + "de son paramètre. Une entrée", "suivant.lg : le motif 1 seul");
        Verif.contient(compilerExemple("oui.lg").rapport(), "Motifs que ce module emploie : 2, un `Bool` qui ne vaut ni 0 "
                + "ni 1. Une entrée", "oui.lg : le motif 2 seul");
    }

    public void testLeReadmeDonneLesMotifsDansLesMotsDuGenerateur() {
        String readme = Outils.lire(Outils.racine.resolve("README.md")).replaceAll("\\s+", " ");
        GenerateurWasm.Motif[] tous = GenerateurWasm.Motif.values();
        for (GenerateurWasm.Motif m : tous) {
            Verif.contient(readme, m.code + ", " + m.sens + (m == tous[tous.length - 1] ? "." : " ;"), "le motif "
                    + m.code + " dans README.md, dans les mots du générateur");
        }
    }

    /** Quatre textes d'un million de caractères, et un cinquième de `dernier` : 256 pages pile pour 194 304. */
    private static String gros(long dernier) {
        String million = "Text<0..1000000>";
        return "route GET /a (a: " + million + ", b: " + million + ", c: " + million + ", d: " + million + ", e: Text<0.."
                + dernier + ">) -> Text { return a }";
    }

    public void testLaMemoireSuitLesBornesDesTextes() {
        Object[][] cas = {
            {"route GET /a (t: Text<0..0>) -> Text { return t }", 1L},
            {"route GET /a (t: Text<1..16384>) -> Text { return t }", 1L},
            {"route GET /a (t: Text<1..16385>) -> Text { return t }", 2L},
            {"route GET /a (t: Text<0..10000>, u: Text<0..10000>) -> Text { return u }", 2L},
            {"route GET /a (t: Text<0..10000>) -> Text { return t }\nroute GET /b (t: Text<0..40000>) -> Text { return t }", 3L},
            {gros(194_304), 256L},
        };
        for (Object[] c : cas) {
            LecteurWasm l = LecteurWasm.lire(TestsRoutes.accepteRoute((String) c[0]).moduleWasm());
            long pages = (Long) c[1];
            Verif.egal(List.of(new LecteurWasm.Memoire(pages, pages)), l.memoires, "mémoire de : " + c[0]);
            Verif.egal("i32.const " + pages * 65536, l.fonctions.get(l.fonctions.size() - 2).instructions().get(1),
                    "reserver compare à la taille de la mémoire : " + c[0]);
        }
        Resultat trop = Outils.refuseSeul(gros(194_305), Codes.TROP_D_ELEMENTS, 1);
        Verif.contient(trop.erreurs().get(0).message(), "16777220 octets de mémoire", "le message donne le compte");
        Verif.contient(trop.erreurs().get(0).message(), "16777216 octets (16 Mio)", "et la borne");
        Verif.egal(List.of(), LecteurWasm.lire(compilerExemple("oui.lg").moduleWasm()).memoires,
                "sans texte, aucune mémoire");
    }

    /** Une page (65 536, écrit avec ou sans `_`) ou « 4 fois » : des nombres que seul Limites doit écrire. */
    private static final Pattern NOMBRES_DE_LIMITES = Pattern.compile("65_?536|\\b4 \\*|\\* 4\\b");

    /**
     * la page de mémoire (65 536 octets) et les 4 octets par caractère ne sont écrits qu'une fois, dans Limites, et
     * tout le compilateur les y prend (la place des textes, leur plafond, la borne du Resolveur, la mémoire, le
     * rapport) ; le nom d'un genre de valeur n'est choisi qu'à un endroit (nomDuGenre). Les commentaires ne comptent pas.
     */
    public void testChaqueNombreDeLaMemoireNEstEcritQuUneFois() throws IOException {
        List<String> fautes = new ArrayList<>();
        List<Path> fichiers = new ArrayList<>();
        try (var flux = Files.walk(Outils.racine.resolve("compilateur").resolve("src"))) {
            flux.filter(p -> p.toString().endsWith(".java")).sorted().forEach(fichiers::add);
        }
        Verif.vrai(fichiers.size() > 30, "le test lit les sources du compilateur (" + fichiers.size() + ")");
        for (Path f : fichiers) {
            boolean limites = f.getFileName().toString().equals("Limites.java");
            String[] lignes = Outils.lire(f).split("\n", -1);
            for (int k = 0; k < lignes.length; k++) {
                String code = lignes[k].strip();
                if (code.startsWith("*") || code.startsWith("/*") || code.startsWith("//")) {
                    continue;
                }
                int commentaire = code.indexOf("// ");
                code = commentaire < 0 ? code : code.substring(0, commentaire);
                if ((!limites && NOMBRES_DE_LIMITES.matcher(code).find()) || code.contains("? \"i64\" : \"i32\"")
                        || code.contains("? \"i32\" : \"i64\"")) {
                    fautes.add(f.getFileName() + ":" + (k + 1) + " : " + code);
                }
            }
        }
        Verif.egal(List.of(), fautes, "65 536, « 4 fois » et le nom d'un genre, hors de Limites et de nomDuGenre");
        String limites = Outils.lire(Outils.racine.resolve("compilateur").resolve("src").resolve("langage")
                .resolve("Limites.java"));
        Verif.contient(limites, "public static final int PAGE = 65_536;", "la page, dans Limites");
        Verif.contient(limites, "public static final int OCTETS_PAR_CARACTERE = 4;", "les 4 octets, dans Limites");
    }

    /** Les motifs passés à `hote.refuser` dans ces instructions, dans l'ordre : chaque `call 0` suit un `i32.const`. */
    private static List<Long> motifs(List<String> instructions) {
        List<Long> motifs = new ArrayList<>();
        for (int k = 0; k < instructions.size(); k++) {
            if (instructions.get(k).equals("call 0")) {
                Verif.vrai(k > 0 && instructions.get(k - 1).startsWith("i32.const "), "un refus sans motif écrit avant");
                motifs.add(Long.parseLong(instructions.get(k - 1).substring("i32.const ".length())));
            }
        }
        return motifs;
    }

    /**
     * le module ne continue jamais après un refus. Dans chaque module des exemples et des sources variées, chaque
     * `call 0` (l'import `hote.refuser`) a un motif de 1 à 6 juste avant et un `unreachable` juste après, et aucune
     * autre instruction n'appelle l'import.
     */
    public void testUnRefusEstToujoursSuiviDUnArret() {
        List<Resultat> resultats = new ArrayList<>();
        for (String nom : SOURCES_DU_BANC) {
            resultats.add(compilerExemple(nom));
        }
        for (String source : SOURCES_VARIEES) {
            resultats.add(TestsRoutes.accepteRoute(source));
        }
        int refus = 0;
        for (Resultat r : resultats) {
            LecteurWasm l = LecteurWasm.lire(r.moduleWasm());
            for (LecteurWasm.Fonction f : l.fonctions) {
                List<String> i = f.instructions();
                for (int k = 0; k < i.size(); k++) {
                    if (i.get(k).startsWith("call ") && (l.imports.isEmpty() || i.get(k).equals("call 0"))) {
                        Verif.vrai(!l.imports.isEmpty(), "un appel sans import : " + i.get(k));
                        Verif.vrai(k + 1 < i.size() && i.get(k + 1).equals("unreachable"), "un refus suivi d'autre chose");
                        refus++;
                    }
                }
                for (long m : motifs(i)) {
                    Verif.vrai(m >= 1 && m <= 6, "motif hors de 1 à 6 : " + m);
                }
            }
        }
        Verif.vrai(refus >= 20, "le test voit des refus (" + refus + ")");
    }

    public void testLeLecteurRefuseUnModuleAbime() {
        byte[] bon = compilerExemple("suivant.lg").moduleWasm();
        List<byte[]> abimes = new ArrayList<>();
        abimes.add(Arrays.copyOf(bon, bon.length - 1));                     // coupé
        byte[] entete = bon.clone();
        entete[4] = 2;                                                     // version 2
        abimes.add(entete);
        byte[] instruction = bon.clone();
        instruction[instruction.length - 3] = (byte) 0x6C;
        abimes.add(instruction);
        byte[] taille = bon.clone();
        taille[37] = (byte) 0x7F;                                          // section des types qui déborde
        abimes.add(taille);
        for (byte[] a : abimes) {
            try {
                LecteurWasm.lire(a);
            } catch (AssertionError attendu) {
                continue;
            }
            throw new AssertionError("le lecteur accepte un module abîmé : " + hex(a));
        }
    }

    // ------------------------------------------------------------------ le listing et le binaire

    /** Une fonction relue dans le listing : son nom, son type, ses variables et ses instructions. */
    private record FonctionDuListing(String nom, int type, List<String> parametres, List<String> resultats,
            List<String> locales, List<String> instructions) {
    }

    /**
     * Ce que dit le listing, hors fonctions : types, import, mémoire (absente : -1, -1), globales, et exports dans
     * l'ordre où il les écrit.
     */
    private static final class Listing {
        final List<String> types = new ArrayList<>();
        long typeDeLImport = -1;
        long pages = -1;
        long pagesMax = -1;
        final List<String> nomsDesGlobales = new ArrayList<>();
        final List<LecteurWasm.Globale> globales = new ArrayList<>();
        final List<LecteurWasm.Export> exports = new ArrayList<>();
        final List<FonctionDuListing> fonctions = new ArrayList<>();
    }

    private static final String GENRE = "i(?:32|64)";
    private static final Pattern TYPE = Pattern.compile("  \\(type \\$t([0-9]+) \\(func((?: \\(param " + GENRE + "\\))*)"
            + "((?: \\(result " + GENRE + "\\))*)\\)\\)");
    private static final Pattern IMPORT = Pattern.compile("  \\(import \"hote\" \"refuser\" \\(func \\$refuser \\(type "
            + "\\$t([0-9]+)\\)\\)\\)");
    private static final Pattern MEMOIRE = Pattern.compile("  \\(memory ([0-9]+) ([0-9]+)\\)");
    private static final Pattern GLOBALE = Pattern.compile("  \\(global (\\$[a-z]+) \\(mut (" + GENRE + ")\\) \\(("
            + GENRE + ")\\.const (-?[0-9]+)\\)\\)");
    private static final Pattern EXPORT = Pattern.compile("  \\(export \"([^\"]*)\" \\((func|memory) ([0-9]+)\\)\\)");
    private static final Pattern ENTETE = Pattern.compile("  \\(func(?: (\\$[a-z]+))? \\(type \\$t([0-9]+)\\)"
            + "((?: \\(param \\$[^ ]+ " + GENRE + "\\))*)((?: \\(result " + GENRE + "\\))*)"
            + "((?: \\(local \\$[^ ]+ " + GENRE + "\\))*)");
    private static final Pattern VARIABLE = Pattern.compile("\\$([^ ]+) (" + GENRE + ")\\)");
    private static final Pattern GENRE_SEUL = Pattern.compile("(" + GENRE + ")\\)");

    /** Les noms (groupe 1) ou les genres (groupe 2) des variables écrites `(param $n i64)`. */
    private static List<String> variables(String texte, int groupe) {
        List<String> trouves = new ArrayList<>();
        Matcher v = VARIABLE.matcher(texte);
        while (v.find()) {
            trouves.add(v.group(groupe));
        }
        return trouves;
    }

    private static List<String> genres(String texte) {
        List<String> trouves = new ArrayList<>();
        Matcher g = GENRE_SEUL.matcher(texte);
        while (g.find()) {
            trouves.add(g.group(1));
        }
        return trouves;
    }

    private static Listing lireListing(String wat) {
        Listing listing = new Listing();
        // Les fonctions par leur nom : l'import, puis celles qui en ont un, à leur numéro dans le module.
        List<String> nomsDesFonctions = new ArrayList<>();
        List<String> noms = null;
        List<String> instructions = null;
        Matcher m = null;
        for (String ligne : wat.split("\n", -1)) {
            Matcher t = TYPE.matcher(ligne);
            if (t.matches()) {
                Verif.egal(listing.types.size(), Integer.parseInt(t.group(1)), "types du listing numérotés dans l'ordre");
                listing.types.add("(" + String.join(", ", genres(t.group(2))) + ") -> (" + String.join(", ",
                        genres(t.group(3))) + ")");
                continue;
            }
            Matcher im = IMPORT.matcher(ligne);
            if (im.matches()) {
                listing.typeDeLImport = Long.parseLong(im.group(1));
                nomsDesFonctions.add("$refuser");
                continue;
            }
            Matcher me = MEMOIRE.matcher(ligne);
            if (me.matches()) {
                listing.pages = Long.parseLong(me.group(1));
                listing.pagesMax = Long.parseLong(me.group(2));
                continue;
            }
            Matcher g = GLOBALE.matcher(ligne);
            if (g.matches()) {
                listing.nomsDesGlobales.add(g.group(1));
                listing.globales.add(new LecteurWasm.Globale(g.group(2), true, List.of(g.group(3) + ".const " + g.group(4))));
                continue;
            }
            Matcher x = EXPORT.matcher(ligne);
            if (x.matches()) {
                Verif.vrai(instructions == null, "un export dans une fonction");
                listing.exports.add(new LecteurWasm.Export(x.group(1), x.group(2).equals("func") ? 0 : 2,
                        Long.parseLong(x.group(3))));
                continue;
            }
            Matcher e = ENTETE.matcher(ligne);
            if (e.matches()) {
                Verif.vrai(instructions == null, "fonction ouverte dans une autre");
                Verif.vrai(listing.exports.isEmpty(), "une fonction après les exports : ils sont écrits à la fin");
                m = e;
                noms = variables(e.group(3) + e.group(5), 1);
                instructions = new ArrayList<>();
                nomsDesFonctions.add(e.group(1) == null ? "" : e.group(1));
                continue;
            }
            if (instructions == null) {
                Verif.vrai(!ligne.startsWith("  (") || ligne.equals("(module"), "ligne du listing non reconnue : " + ligne);
                continue;
            }
            String texte = ligne.strip();
            if (texte.equals(")")) {
                listing.fonctions.add(new FonctionDuListing(m.group(1), Integer.parseInt(m.group(2)),
                        variables(m.group(3), 2), genres(m.group(4)), variables(m.group(5), 2), instructions));
                instructions = null;
                continue;
            }
            if (texte.isEmpty() || texte.startsWith(";;")) {
                continue;
            }
            String[] mots = texte.split(" ");
            if (mots.length == 2 && mots[1].startsWith("$") && mots[0].startsWith("local.")) {
                int k = noms.indexOf(mots[1].substring(1));
                Verif.vrai(k >= 0, "variable inconnue dans le listing : " + texte);
                instructions.add(mots[0] + " " + k);
            } else if (mots.length == 2 && mots[0].startsWith("global.")) {
                // Le numéro de la globale : sa place dans les déclarations du listing.
                int k = listing.nomsDesGlobales.indexOf(mots[1]);
                Verif.vrai(k >= 0, "globale inconnue dans le listing : " + texte);
                instructions.add(mots[0] + " " + k);
            } else if (mots.length == 2 && mots[0].equals("call")) {
                // Le numéro de la fonction appelée, relu à la fin, une fois toutes les fonctions nommées.
                instructions.add("call " + mots[1]);
            } else {
                instructions.add(texte);
            }
        }
        Verif.vrai(instructions == null, "une fonction du listing n'est jamais fermée");
        // Les appels par leur nom deviennent des numéros : celui de la fonction dans le module.
        for (FonctionDuListing f : listing.fonctions) {
            for (int k = 0; k < f.instructions().size(); k++) {
                String i = f.instructions().get(k);
                if (i.startsWith("call $")) {
                    int numero = nomsDesFonctions.indexOf(i.substring("call ".length()));
                    Verif.vrai(numero >= 0, "appel d'une fonction inconnue du listing : " + i);
                    f.instructions().set(k, "call " + numero);
                }
            }
        }
        return listing;
    }

    static void memesInstructions(Resultat r) {
        Verif.vrai(r.moduleWat().startsWith(GenerateurWasm.MARQUEUR_WAT + "\n"), "le listing commence par son marqueur");
        Verif.vrai(r.moduleWat().endsWith("\n)\n"), "le listing finit par la fin du module");
        LecteurWasm l = LecteurWasm.lire(r.moduleWasm());
        Listing w = lireListing(r.moduleWat());
        Verif.egal(l.typesEnTexte(), w.types, "les mêmes types");
        Verif.egal(w.typeDeLImport < 0 ? List.of() : List.of(new LecteurWasm.Import("hote", "refuser", 0, w.typeDeLImport)),
                l.imports, "les mêmes imports : au plus hote.refuser");
        Verif.egal(w.pages < 0 ? List.of() : List.of(new LecteurWasm.Memoire(w.pages, w.pagesMax)), l.memoires,
                "la même mémoire");
        Verif.egal(w.globales, l.globales, "les mêmes globales");
        Verif.egal(w.pages >= 0, !w.globales.isEmpty(), "une globale si et seulement s'il y a une mémoire");
        Verif.egal(0L, l.nbTables, "aucune table");
        Verif.egal(l.fonctions.size(), w.fonctions.size(), "autant de fonctions dans le listing que dans le binaire");
        for (int k = 0; k < w.fonctions.size(); k++) {
            FonctionDuListing f = w.fonctions.get(k);
            long numero = l.imports.size() + k;
            Verif.egal((long) f.type(), l.typesDesFonctions.get(k), "type de la fonction " + numero);
            LecteurWasm.TypeDeFonction t = l.types.get(f.type());
            Verif.egal(t.parametres(), f.parametres(), "paramètres de la fonction " + numero);
            Verif.egal(t.resultats(), f.resultats(), "résultats de la fonction " + numero);
            Verif.egal(l.fonctions.get(k).locales(), f.locales(), "variables locales de la fonction " + numero);
            Verif.egal(l.fonctions.get(k).instructions(), f.instructions(), "instructions de la fonction " + numero);
        }
        Verif.egal(w.exports, l.exports, "les mêmes exports, dans le même ordre");
    }

    /**
     * le listing est tiré de ce que le binaire reçoit, vu sur echo.lg. (a) la globale
     * est nommée depuis sa déclaration ; (b) chaque appel depuis la liste des fonctions ; (c) la lecture écrit son
     * décalage et son alignement ; (d) les exports sont écrits à la fin, après la dernière fonction, dans l'ordre de
     * la section 7 : la route, puis `reserver`, puis la mémoire.
     */
    public void testLeListingNommeEtRangeCommeLeBinaire() {
        String wat = compilerExemple("echo.lg").moduleWat();
        String[] lignes = wat.split("\n", -1);
        List<String> exports = new ArrayList<>();
        int derniereFonction = -1;
        int premierExport = -1;
        for (int k = 0; k < lignes.length; k++) {
            if (lignes[k].startsWith("  (func")) {
                derniereFonction = k;
            }
            if (lignes[k].contains("(export ")) {
                exports.add(lignes[k]);
                premierExport = premierExport < 0 ? k : premierExport;
            }
        }
        Verif.egal(List.of("  (export \"GET /echo\" (func 1))", "  (export \"reserver\" (func 2))",
                "  (export \"memoire\" (memory 0))"), exports, "(d) les exports, un par ligne, dans l'ordre du binaire");
        Verif.vrai(premierExport > derniereFonction, "(d) les exports après la dernière fonction");
        Verif.contient(wat, "\n  (memory 1 1)\n", "la mémoire, déclarée sans export");
        Verif.contient(wat, "\n  (global $libre (mut i32) (i32.const 0))\n", "la globale, déclarée sous son nom");
        Verif.egal(6, Outils.compter(wat, "global.get $libre\n") + Outils.compter(wat, "global.set $libre\n"),
                "(a) les six accès à la globale, quatre dans reserver et deux dans $texte, sous son nom");
        Verif.contient(wat, "    call $texte\n", "(b) l'appel de $texte, nommé depuis la liste des fonctions");
        Verif.egal(2, Outils.compter(wat, "i32.load8_u offset=0 align=1\n"), "(c) les deux lectures, décalage et alignement");
        Verif.vrai(!wat.contains("null"), "aucun nom manquant");
    }

    static final String[] SOURCES_VARIEES = {
        "route GET /un -> Int { return 1 }",
        "route GET /c -> Int<0..10> { return 5 }",
        "route GET /a (a: Int, b: Int) -> Int { return a + b }\nroute GET /b -> Int { return 2 + 3 }\n"
            + "route GET /c (x: Int<0..1>) -> Int<-5..5> { return x + (x + 1) }\nroute GET /d (p: Int, q: Int<1..2>) -> Int { return q }",
        "route GET /grand (n: Int<-999999999999999999..999999999999999999>) -> Int { return n + 999999999999999999 }",
        "type Petit = Int<0..9>\nroute GET /p (x: Petit, y: Petit) -> Petit { return (x + y) + (y + (x + 1)) }",
        // `-`, les comparaisons, `Bool`, `Text`, plusieurs textes, un alias de texte.
        "route GET /m (a: Int, b: Int<-3..3>) -> Int { return a - (b - 1) - 2 }",
        "route GET /k (a: Int, b: Int) -> Bool { return a + 1 <= b - 1 }\nroute GET /e -> Bool { return 1 == 2 }",
        "route GET /b (x: Bool, y: Bool) -> Bool { return (y) }",
        "type Nom = Text<1..50>\nroute GET /t (n: Int, a: Nom, b: Text<0..0>, c: Bool) -> Text<0..50> { return a }\n"
            + "route GET /u (z: Text<2..16384>) -> Int<0..1> { return 1 }",
    };

    public void testLeListingEtLeBinaireSontTiresDesMemesInstructions() {
        for (String nom : SOURCES_DU_BANC) {
            memesInstructions(compilerExemple(nom));
        }
        for (String source : SOURCES_VARIEES) {
            memesInstructions(TestsRoutes.accepteRoute(source));
        }
    }

    public void testPlusieursRoutesDansUnModule() {
        Resultat r = TestsRoutes.accepteRoute(SOURCES_VARIEES[2]);
        LecteurWasm l = LecteurWasm.lire(r.moduleWasm());
        Verif.egal(List.of("(i32) -> ()", "(i64, i64) -> (i64)", "() -> (i64)", "(i64) -> (i64)"), l.typesEnTexte(),
                "le refus (des paramètres sont bornés), puis un type par signature, dans l'ordre d'apparition");
        Verif.egal(List.of(1L, 2L, 3L, 1L), l.typesDesFonctions, "le type de chaque fonction");
        List<String> noms = new ArrayList<>();
        List<Long> numeros = new ArrayList<>();
        for (LecteurWasm.Export e : l.exports) {
            noms.add(e.nom());
            numeros.add(e.index());
        }
        Verif.egal(List.of("GET /a", "GET /b", "GET /c", "GET /d"), noms, "chaque route exportée sous son texte");
        Verif.egal(List.of(1L, 2L, 3L, 4L), numeros, "les routes après l'import");
        Verif.contient(r.rapport(), "- Nom exporté : `GET /d`, fonction 4 du module, de type `(i64, i64) -> i64`.",
                "le rapport donne le numéro et le type de chaque fonction");
        Resultat sans = TestsRoutes.accepteRoute("route GET /a (a: Int) -> Int { return a }\nroute GET /b -> Int { return 2 }");
        Verif.egal(List.of(), LecteurWasm.lire(sans.moduleWasm()).imports, "aucun import");
        Verif.contient(sans.rapport(), "- Nom exporté : `GET /b`, fonction 1 du module, de type `() -> i64`.",
                "fonction 1 : la seconde route");
    }

    public void testUnControleParBorneEtParAddition() {
        Object[][] cas = {
            {"suivant.lg", 2}, {"plus-un.lg", 1}, {"borne-64.lg", 1}, {"sortie-bornee.lg", 3}, {"somme.lg", 1},
            {"difference.lg", 1}, {"oui.lg", 1}, {"echo.lg", 1},
        };
        for (Object[] c : cas) {
            LecteurWasm l = LecteurWasm.lire(compilerExemple((String) c[0]).moduleWasm());
            Verif.egal(c[1], (int) l.fonctions.get(0).instructions().stream().filter("unreachable"::equals).count(),
                    "contrôles de " + c[0]);
        }
        Resultat sans = TestsRoutes.accepteRoute(SOURCES_VARIEES[0]);
        Verif.egal(List.of("i64.const 1"), LecteurWasm.lire(sans.moduleWasm()).fonctions.get(0).instructions(),
                "aucun contrôle à émettre : la constante seule");
        Verif.contient(sans.rapport(), "  - aucun : ni paramètre à contrôler, ni `+` ni `-`, ni résultat borné.",
                "et le rapport le dit");
        // Une comparaison n'a pas de contrôle : elle rend 0 ou 1, sans dépassement possible.
        LecteurWasm k = LecteurWasm.lire(compilerExemple("comparaisons.lg").moduleWasm());
        Verif.egal(List.of(), k.imports, "les comparaisons : rien à refuser, aucun import");
        Verif.egal(List.of("local.get 0", "local.get 1", "i64.le_s", "local.set 2", "local.get 2"),
                k.fonctions.get(3).instructions(), "a <= b : i64.le_s, puis le Bool rendu");
        Verif.egal(List.of("i64.eq", "i64.ne", "i64.lt_s", "i64.le_s", "i64.gt_s", "i64.ge_s"),
                k.fonctions.stream().map(f -> f.instructions().get(2)).toList(), "les six comparaisons, signées");
        // 64 s'écrit C0 00 (conception, 3 (a)) : la borne de borne-64.lg relue par le lecteur.
        Verif.egal("i64.const 64", LecteurWasm.lire(compilerExemple("borne-64.lg").moduleWasm()).fonctions.get(0)
                .instructions().get(1), "la borne 64 relue comme 64, pas comme -64");
    }

    /** Les contrôles de chaque route dans le binaire, dans l'ordre : « refus N » si l'arrêt suit l'appel du refus. */
    private static List<List<String>> controlesDuBinaire(LecteurWasm l, int routes) {
        List<List<String>> parRoute = new ArrayList<>();
        for (LecteurWasm.Fonction f : l.fonctions.subList(0, routes)) {
            List<String> controles = new ArrayList<>();
            List<String> i = f.instructions();
            for (int k = 0; k < i.size(); k++) {
                if (i.get(k).equals("unreachable")) {
                    boolean refus = !l.imports.isEmpty() && k >= 2 && i.get(k - 1).equals("call 0")
                            && i.get(k - 2).startsWith("i32.const ");
                    controles.add(refus ? "refus " + i.get(k - 2).substring("i32.const ".length()) : "arrêt");
                }
            }
            parRoute.add(controles);
        }
        return parRoute;
    }

    /** La fin d'une ligne de contrôle du rapport qui refuse : « sinon refus 1 (le sas). », « (sinon refus 5) (le sas). » */
    private static final Pattern REFUS_DU_RAPPORT = Pattern.compile("refus ([0-9]+)\\)? \\(le sas\\)\\.$");

    /** Les contrôles de chaque route dans le rapport, dans l'ordre de ses lignes : « refus N » (le sas), ou « arrêt ». */
    private static List<List<String>> controlesDuRapport(String rapport) {
        List<List<String>> parRoute = new ArrayList<>();
        List<String> controles = null;
        for (String ligne : rapport.split("\n", -1)) {
            if (ligne.startsWith("- Contrôles émis, exécutés à chaque appel")) {
                controles = new ArrayList<>();
                parRoute.add(controles);
            } else if (controles != null && ligne.startsWith("  - ")) {
                Matcher refus = REFUS_DU_RAPPORT.matcher(ligne);
                if (refus.find()) {
                    controles.add("refus " + refus.group(1));
                } else if (ligne.endsWith(", sinon arrêt sans motif.")) {
                    controles.add("arrêt");
                } else {
                    Verif.vrai(ligne.startsWith("  - aucun : "), "ligne de contrôle du rapport non reconnue : " + ligne);
                }
            } else {
                controles = null;
            }
        }
        return parRoute;
    }

    /**
     * les contrôles que le rapport annonce, route par route et dans l'ordre, sont ceux que le binaire exécute : pour
     * chaque `unreachable` d'une route, un refus avec son motif ou un arrêt sans motif. Le rapport imprime maintenant
     * la liste que le générateur a notée en écrivant chaque arrêt, et le générateur s'arrête si le nombre d'arrêts et
     * de contrôles notés diffère.
     */
    public void testLeRapportAnnonceLesControlesQueLeBinaireExecute() {
        List<Resultat> resultats = new ArrayList<>();
        for (String nom : SOURCES_DU_BANC) {
            resultats.add(compilerExemple(nom));
        }
        for (String source : SOURCES_VARIEES) {
            resultats.add(TestsRoutes.accepteRoute(source));
        }
        int vus = 0;
        for (Resultat r : resultats) {
            LecteurWasm l = LecteurWasm.lire(r.moduleWasm());
            List<List<String>> rapport = controlesDuRapport(r.rapport());
            long routes = l.exports.stream().filter(e -> e.genre() == 0 && !e.nom().equals("reserver")).count();
            Verif.egal(routes, (long) rapport.size(), "une liste de contrôles par route exportée");
            Verif.egal(controlesDuBinaire(l, rapport.size()), rapport, "les contrôles du rapport et ceux du binaire");
            for (List<String> c : rapport) {
                vus += c.size();
            }
        }
        Verif.vrai(vus >= 30, "le test voit des contrôles (" + vus + ")");
    }

    /**
     * `module.wasm`, `module.wat` et `schema.sql` ne dépendent que du texte du source : ni de son nom, ni de son
     * dossier, ni d'une compilation à l'autre. Le rapport nomme en plus le fichier, sans ses dossiers, sur une seule
     * ligne : c'est sa seule différence.
     */
    public void testLaSortieNeDependQueDuSource() throws IOException {
        String source = Outils.USER + TestsRoutes.SUIVANT; // une table et une route : les quatre sorties
        Resultat a = Compilateur.compilerTexte("a.lg", source);
        Resultat b = Compilateur.compilerTexte("autre-nom.lg", source);
        Verif.vrai(a.reussie() && a.schemaSql() != null && a.moduleWasm() != null, "les quatre sorties : " + a.erreurs());
        Verif.egal(hex(a.moduleWasm()), hex(b.moduleWasm()), "mêmes octets, quel que soit le nom du fichier");
        Verif.egal(a.moduleWat(), b.moduleWat(), "même listing");
        Verif.egal(a.schemaSql(), b.schemaSql(), "même schéma");
        String nommeA = "à partir de `a.lg`.";
        Verif.egal(1, Outils.compter(a.rapport(), nommeA), "le rapport nomme le fichier sur cette ligne");
        Verif.egal(1, Outils.compter(a.rapport(), "a.lg"), "et nulle part ailleurs");
        Verif.vrai(!a.rapport().equals(b.rapport()), "le rapport dépend donc du nom du fichier");
        Verif.egal(b.rapport(), a.rapport().replace(nommeA, "à partir de `autre-nom.lg`."), "par cette ligne seulement");

        // D'une compilation à l'autre : tout est pareil, rapport compris (ni date, ni compteur).
        Resultat encore = Compilateur.compilerTexte("a.lg", source);
        Verif.egal(hex(a.moduleWasm()), hex(encore.moduleWasm()), "le module, d'une fois à l'autre");
        Verif.egal(a.schemaSql() + a.moduleWat() + a.rapport(), encore.schemaSql() + encore.moduleWat() + encore.rapport(),
                "le schéma, le listing et le rapport, d'une fois à l'autre");

        // Le dossier n'y entre pas : le même fichier, sous le même nom, dans deux dossiers, donne les mêmes sorties.
        Path travail = Outils.dossierDeTravail("wasm-meme-source");
        List<Resultat> lus = new ArrayList<>();
        for (String dossier : new String[] {"premier", "second"}) {
            Path fichier = travail.resolve(dossier).resolve("a.lg");
            Files.createDirectories(fichier.getParent());
            Files.write(fichier, source.getBytes(StandardCharsets.UTF_8));
            lus.add(Compilateur.compilerFichier(fichier.toString()));
        }
        for (Resultat r : lus) {
            Verif.egal(hex(a.moduleWasm()), hex(r.moduleWasm()), "le module, compilé depuis un fichier");
            Verif.egal(a.schemaSql() + a.moduleWat(), r.schemaSql() + r.moduleWat(), "le schéma et le listing");
            Verif.egal(a.rapport(), r.rapport(), "le rapport : le nom sans ses dossiers");
        }
    }

    // ------------------------------------------------------------------ instantanés (2.4, point 2)

    private static void comparerTexte(Path fichier, String obtenu) {
        Verif.vrai(Files.isRegularFile(fichier), "instantané absent : " + fichier);
        String attendu = Outils.lire(fichier).replace("\r\n", "\n");
        Verif.vrai(!obtenu.contains("\r"), fichier.getFileName() + " : le compilateur n'écrit que des fins de ligne LF");
        if (!attendu.equals(obtenu)) {
            String[] a = attendu.split("\n", -1);
            String[] o = obtenu.split("\n", -1);
            int k = 0;
            while (k < a.length && k < o.length && a[k].equals(o[k])) {
                k++;
            }
            throw new AssertionError(fichier.getFileName() + " diffère de l'instantané à la ligne " + (k + 1)
                    + "\n    attendu : " + (k < a.length ? a[k] : "(fin)") + "\n    obtenu  : " + (k < o.length ? o[k] : "(fin)"));
        }
    }

    /**
     * Les sorties de exemples\wasm\suivant.lg, comparées aux fichiers relus à la main dans exemples\attendu\suivant.
     * Si le compilateur change volontairement ses sorties, régénérer puis RELIRE :
     *   java -cp out langage.Main compiler exemples\wasm\suivant.lg --sortie exemples\attendu\suivant
     */
    public void testInstantanesDeSuivant() throws IOException {
        Path dossier = Outils.exemples().resolve("attendu").resolve("suivant");
        Resultat r = compilerExemple("suivant.lg");
        Path wasm = dossier.resolve("module.wasm");
        Verif.vrai(Files.isRegularFile(wasm), "instantané absent : " + wasm);
        byte[] attendu = Files.readAllBytes(wasm);
        Verif.egal(hex(attendu), hex(r.moduleWasm()), "module.wasm diffère de son instantané, octet pour octet");
        comparerTexte(dossier.resolve("module.wat"), r.moduleWat());
        comparerTexte(dossier.resolve("manifeste.txt"), r.manifeste());
        comparerTexte(dossier.resolve("rapport-securite.md"), r.rapport());
        Verif.egal(List.of("manifeste.txt", "module.wasm", "module.wat", "rapport-securite.md"), Outils.fichiersDe(dossier),
                "pas de schema.sql dans l'instantané : aucune table");
    }

    // ------------------------------------------------------------------ le rapport (2.2, point 9)

    public void testLeRapportDitCeQueLeModuleFait() {
        Resultat r = compilerExemple("suivant.lg");
        String rapport = r.rapport();
        for (String ligne : new String[] {
            "- `schema.sql` : non produit, ce source n'a aucune table.",
            "- Empreinte SHA-256 de `module.wasm` : `" + GenerateurRapport.sha256(r.moduleWasm()) + "`",
            "- Empreinte SHA-256 de `module.wat` : `" + GenerateurRapport.sha256(r.moduleWat().getBytes(StandardCharsets.UTF_8)) + "`",
            "- Empreinte SHA-256 de `manifeste.txt` : `"
                    + GenerateurRapport.sha256(r.manifeste().getBytes(StandardCharsets.UTF_8)) + "`",
            "- Routes : 1", "## Routes", "### Route `GET /suivant`",
            "`route GET /suivant (n: Int<0..1000>) -> Int` (ligne 3)",
            "- Nom exporté : `GET /suivant`, fonction 1 du module, de type `(i64) -> i64`.",
            "- Import : `hote.refuser`, de type `(i32) -> ()`, la fonction 0 du module",
            "- Mémoire : aucune, ni variable globale. Aucune route ne reçoit de texte.",
            "  - à l'entrée, `n` entre 0 et 1000, sinon refus 1 (le sas).",
            "  - `n + 1` (ligne 4) : pas de dépassement des 64 bits, sinon arrêt sans motif.",
            "Endive 1.3.1",
        }) {
            Verif.contient(rapport, ligne, "le rapport de suivant.lg");
        }
        Verif.vrai(!rapport.contains("PostgreSQL"), "sans table, le rapport ne parle pas de la base");
        Verif.contient(compilerExemple("sortie-bornee.lg").rapport(),
                "  - à la sortie, le résultat entre 0 et 10, sinon arrêt sans motif.", "le contrôle du résultat borné");
        Verif.contient(compilerExemple("plus-un.lg").rapport(), "- Import : aucun. Aucune entrée n'est à refuser",
                "sans entrée à refuser, aucun import");
        // le texte, la mémoire, le Bool, `-`.
        Resultat echo = compilerExemple("echo.lg");
        for (String ligne : new String[] {
            "- Nom exporté : `GET /echo`, fonction 1 du module, de type `(i32, i32) -> (i32, i32)`.",
            "- Mémoire : 1 page(s) de 65536 octets, minimum et maximum (elle ne grandit pas)",
            "réserve la place d'un texte",
            "  - à l'entrée, `t` : la zone dans la place réservée (sinon arrêt sans motif), au plus 800 octets, 4 par "
                    + "caractère permis (sinon refus 5, avant toute lecture), de l'UTF-8 bien formé sans NUL, lu dans "
                    + "l'ordre (à la première faute, refus 3, ou refus 4 si c'est un NUL), de 1 à 200 caractères (sinon "
                    + "refus 5) (le sas).",
            "Motifs que ce module emploie : 3, un texte qui n'est pas de l'UTF-8 bien formé ; 4, un texte qui contient le "
                    + "caractère NUL ; 5, un texte hors des bornes de son paramètre : plus de 4 octets par caractère "
                    + "permis, ou un nombre de caractères hors des bornes ; 6, une place demandée à `reserver` qui ne "
                    + "tient pas dans la mémoire qui reste.",
        }) {
            Verif.contient(echo.rapport(), ligne, "le rapport d'echo.lg");
        }
        Verif.contient(compilerExemple("oui.lg").rapport(), "  - à l'entrée, `b` vaut 0 ou 1, sinon refus 2 (le sas).",
                "le sas d'un Bool");
        Verif.contient(compilerExemple("difference.lg").rapport(),
                "  - `a - b` (ligne 3) : pas de dépassement des 64 bits, sinon arrêt sans motif.", "le contrôle de `-`");
        Verif.contient(compilerExemple("textes.lg").rapport(),
                "  - à la sortie, le résultat de 1 à 10 caractères, sinon arrêt sans motif.", "un texte rendu borné");
        // Une table et une route : les deux parties, et l'empreinte des trois sorties.
        Resultat deux = Outils.compiler(Outils.USER + "route GET /x (n: Int) -> Int { return n }\n");
        for (String ligne : new String[] {"- Empreinte SHA-256 de `schema.sql`", "- Empreinte SHA-256 de `module.wasm`",
            "## Table `User`", "### Route `GET /x`", "PostgreSQL", "Endive 1.3.1"}) {
            Verif.contient(deux.rapport(), ligne, "le rapport d'un source avec table et route");
        }
    }

    // ------------------------------------------------------------------ écriture des sorties (2.4, point 1)

    private String out;
    private String err;

    private int lancer(String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = Main.executer(args, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8));
        out = o.toString(StandardCharsets.UTF_8);
        err = e.toString(StandardCharsets.UTF_8);
        return code;
    }

    public void testLaLigneDeCommandeEcritLeModuleEtLeListing() throws IOException {
        Path travail = Outils.dossierDeTravail("wasm-cli");
        Path source = Outils.exemples().resolve("wasm").resolve("suivant.lg");
        Path sortie = travail.resolve("suivant");
        Verif.egal(0, lancer("compiler", source.toString(), "--sortie", sortie.toString()), "code 0 : " + err);
        Verif.egal(List.of("manifeste.txt", "module.wasm", "module.wat", "rapport-securite.md"), Outils.fichiersDe(sortie),
                "module, listing, manifeste et rapport ; pas de schema.sql");
        Verif.contient(out, "module.wasm, module.wat, manifeste.txt, rapport-securite.md", "les sorties sont nommées");
        Verif.contient(out, "module.wasm n'a été chargé dans aucun moteur", "et le rappel est fait");
        Resultat attendu = Compilateur.compilerFichier(source.toString());
        Verif.egal(hex(attendu.moduleWasm()), hex(Files.readAllBytes(sortie.resolve("module.wasm"))),
                "le fichier écrit est le module, octet pour octet");
        Verif.egal(attendu.manifeste(), Outils.lire(sortie.resolve("manifeste.txt")), "et le manifeste, tel quel");

        Path notes = travail.resolve("notes.lg");
        Files.write(notes, Outils.notes().getBytes(StandardCharsets.UTF_8));
        Verif.egal(0, lancer("compiler", notes.toString(), "--sortie", sortie.toString()), "code 0 : " + err);
        Verif.egal(List.of("rapport-securite.md", "schema.sql"), Outils.fichiersDe(sortie),
                "plus de module.wasm, de module.wat ni de manifeste.txt");

        // Une compilation refusée retire aussi nos anciennes sorties, module compris.
        Verif.egal(0, lancer("compiler", source.toString(), "--sortie", sortie.toString()), "code 0 : " + err);
        Path faux = travail.resolve("faux.lg");
        Files.write(faux, "route GET /x -> Int { return y }\n".getBytes(StandardCharsets.UTF_8));
        Verif.egal(1, lancer("compiler", faux.toString(), "--sortie", sortie.toString()), "code 1");
        Verif.contient(err, "erreur T017", "le refus est dit");
        Verif.egal(List.of(), Outils.fichiersDe(sortie), "aucune ancienne sortie ne reste à côté d'un source refusé");
    }

    /**
     * Un fichier qui n'est pas nôtre n'est ni écrasé ni supprimé ; un fichier nôtre est remplacé, même si la suite
     * n'est pas de nous.
     */
    public void testUnModuleQuiNestPasANousNestPasEcrase() throws IOException {
        Path travail = Outils.dossierDeTravail("wasm-etranger");
        Path sortie = travail.resolve("s");
        Files.createDirectories(sortie);
        // Un vrai en-tête WebAssembly, mais sans notre section `langage:genere` : ce n'est pas notre fichier.
        byte[] etranger = octets(0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00, 0x01, 0x04, 0x01, 0x60, 0x00, 0x00);
        Files.write(sortie.resolve("module.wasm"), etranger);
        Path source = Outils.exemples().resolve("wasm").resolve("suivant.lg");
        Verif.egal(1, lancer("compiler", source.toString(), "--sortie", sortie.toString()), "code 1");
        Verif.contient(err, "n'a pas été produit par ce compilateur", "le refus est dit");
        Verif.egal(hex(etranger), hex(Files.readAllBytes(sortie.resolve("module.wasm"))), "le fichier étranger est intact");
        Verif.egal(List.of("module.wasm"), Outils.fichiersDe(sortie), "et rien n'est écrit à côté");

        // Un listing dont la première ligne ne commence pas par le marqueur, même de peu : étranger, intact.
        Path autre = travail.resolve("autre");
        Files.createDirectories(autre);
        String presque = ";; langage:genere modul.wat\n;; a garder\n";
        Files.write(autre.resolve("module.wat"), presque.getBytes(StandardCharsets.UTF_8));
        Verif.egal(1, lancer("compiler", source.toString(), "--sortie", autre.toString()), "code 1");
        Verif.egal(presque, Outils.lire(autre.resolve("module.wat")), "le listing étranger est intact");

        // Maintenant : étrangère, intacte.
        Path retouche = travail.resolve("retouche");
        Files.createDirectories(retouche);
        String notes = GenerateurWasm.MARQUEUR_WAT + ".bak : notes de revue ecrites a la main, a garder\n";
        Files.write(retouche.resolve("module.wat"), notes.getBytes(StandardCharsets.UTF_8));
        Verif.egal(1, lancer("compiler", source.toString(), "--sortie", retouche.toString()), "code 1 : " + err);
        Verif.contient(err, "`module.wat` existe déjà dans le dossier de sortie et n'a pas été produit", "le refus est dit");
        Verif.egal(notes, Outils.lire(retouche.resolve("module.wat")), "la copie retouchée est intacte");

        // Le marqueur seul, sans fin de ligne : ce n'est pas une première ligne entière (nos sorties ont toujours une
        // suite) : étranger, intact.
        Path seul = travail.resolve("seul");
        Files.createDirectories(seul);
        Files.write(seul.resolve("module.wat"), GenerateurWasm.MARQUEUR_WAT.getBytes(StandardCharsets.UTF_8));
        Verif.egal(1, lancer("compiler", source.toString(), "--sortie", seul.toString()), "code 1 : " + err);
        Verif.egal(GenerateurWasm.MARQUEUR_WAT, Outils.lire(seul.resolve("module.wat")), "le marqueur seul est intact");

        // Notre première ligne, finie par CRLF (un éditeur qui a changé les fins de ligne) : nôtre, remplacée.
        Path crlf = travail.resolve("crlf");
        Files.createDirectories(crlf);
        Files.write(crlf.resolve("module.wat"),
                (GenerateurWasm.MARQUEUR_WAT + "\r\n;; ancien listing\r\n").getBytes(StandardCharsets.UTF_8));
        Verif.egal(0, lancer("compiler", source.toString(), "--sortie", crlf.toString()), "code 0 : " + err);
        Verif.egal(Compilateur.compilerFichier(source.toString()).moduleWat(), Outils.lire(crlf.resolve("module.wat")),
                "notre première ligne finie par CRLF : remplacée par le listing");

        // Un module qui commence par nos 36 octets (en-tête et marqueur), puis autre chose (essai E5) : remplacé.
        Path imite = travail.resolve("imite");
        Files.createDirectories(imite);
        byte[] marqueur = GenerateurWasm.marqueurWasm();
        Verif.egal(36, marqueur.length, "l'en-tête et la section du marqueur : 36 octets");
        byte[] faux = Arrays.copyOf(marqueur, marqueur.length + 3);
        faux[marqueur.length] = 0x55;
        Files.write(imite.resolve("module.wasm"), faux);
        Verif.egal(0, lancer("compiler", source.toString(), "--sortie", imite.toString()), "code 0 : " + err);
        Verif.egal(hex(Compilateur.compilerFichier(source.toString()).moduleWasm()),
                hex(Files.readAllBytes(imite.resolve("module.wasm"))), "le fichier qui commence par le marqueur est remplacé");
    }

    /**
     * Sa première ligne n'est pas notre marqueur entier : il n'est ni écrasé par une compilation qui réussit, ni
     * supprimé par une compilation refusée.
     */
    public void testUnRapportEcritALaMainNestPasEcrase() throws IOException {
        Path travail = Outils.dossierDeTravail("wasm-rapport-a-la-main");
        Path sortie = travail.resolve("s");
        Files.createDirectories(sortie);
        String aLaMain = GenerateurRapport.MARQUEUR + " de l'équipe, écrit à la main\n\nNotes de revue, à garder.\n";
        Path rapport = sortie.resolve("rapport-securite.md");
        Files.write(rapport, aLaMain.getBytes(StandardCharsets.UTF_8));
        Path source = Outils.exemples().resolve("wasm").resolve("suivant.lg");
        Verif.egal(1, lancer("compiler", source.toString(), "--sortie", sortie.toString()), "code 1 : " + err);
        Verif.contient(err, "`rapport-securite.md` existe déjà dans le dossier de sortie et n'a pas été produit",
                "le refus est dit");
        Verif.egal(aLaMain, Outils.lire(rapport), "le rapport écrit à la main est intact");
        Verif.egal(List.of("rapport-securite.md"), Outils.fichiersDe(sortie), "et rien n'est écrit à côté");

        // Une compilation refusée ne le supprime pas non plus : il est laissé en place, et c'est dit.
        Path faux = travail.resolve("faux.lg");
        Files.write(faux, "route GET /x -> Int { return y }\n".getBytes(StandardCharsets.UTF_8));
        Verif.egal(1, lancer("compiler", faux.toString(), "--sortie", sortie.toString()), "code 1");
        Verif.contient(err, "ATTENTION : `rapport-securite.md` existe dans le dossier de sortie", "la mise en garde est dite");
        Verif.egal(aLaMain, Outils.lire(rapport), "toujours intact après un refus");

        // Notre vrai rapport, lui, est reconnu et remplacé (le marqueur, puis la fin de ligne).
        Path nous = travail.resolve("nous");
        Verif.egal(0, lancer("compiler", source.toString(), "--sortie", nous.toString()), "code 0 : " + err);
        Verif.egal(0, lancer("compiler", source.toString(), "--sortie", nous.toString()), "recompiler : code 0 : " + err);
        Verif.vrai(Outils.lire(nous.resolve("rapport-securite.md")).startsWith(GenerateurRapport.MARQUEUR + "\n"),
                "notre rapport, remplacé par le suivant");
    }

    // ------------------------------------------------------------------ la borne de 20 Mo

    private static String routesAmplifiees(int nb) {
        StringBuilder sb = new StringBuilder();
        String calcul = " + 1".repeat(Limites.MAX_OPERATIONS_PAR_ROUTE);
        for (int k = 0; k < nb; k++) {
            sb.append("route GET /r").append(k).append(" (n: Int) -> Int { return n").append(calcul).append(" }\n");
        }
        return sb.toString();
    }

    public void testLaBorneDesSortiesCompteLeModuleEtLeListing() {
        Resultat petit = TestsRoutes.accepteRoute(routesAmplifiees(50));
        long total = petit.moduleWasm().length + petit.moduleWat().getBytes(StandardCharsets.UTF_8).length
                + petit.rapport().getBytes(StandardCharsets.UTF_8).length;
        Verif.vrai(total < Limites.TAILLE_MAX_SORTIES, "50 routes tiennent sous la borne (" + total + " octets)");
        String gros = routesAmplifiees(1000);
        Verif.vrai(gros.length() < Limites.TAILLE_MAX_SOURCE, "le source lui-même est dans la limite (" + gros.length() + ")");
        long debut = System.nanoTime();
        Resultat r = Outils.refuseSeul(gros, Codes.SORTIE_TROP_GROSSE, 1);
        long millis = (System.nanoTime() - debut) / 1_000_000;
        Verif.contient(r.erreurs().get(0).message(), "plus de 20 Mo", "le message donne la borne");
        Verif.vrai(r.moduleWasm() == null && r.moduleWat() == null, "aucun module partiel");
        Verif.vrai(millis < 20_000, "refusé sans tout produire (" + millis + " ms)");
    }

    // ------------------------------------------------------------------ les plafonds de l'hôte sur le code

    /** `nb` routes de MAX_OPERATIONS_PAR_ROUTE additions d'un littéral de 18 chiffres : les plus gros corps d'Int. */
    private static String routesLourdes(int nb) {
        StringBuilder sb = new StringBuilder();
        String calcul = " + 999999999999999999".repeat(Limites.MAX_OPERATIONS_PAR_ROUTE);
        for (int k = 0; k < nb; k++) {
            sb.append("route GET /r").append(k).append(" (n: Int) -> Int { return n").append(calcul).append(" }\n");
        }
        return sb.toString();
    }

    /** La taille de la section 10 (le code) d'un module, et celle de son plus gros corps : {section, corps}. */
    private static long[] tailleDuCode(byte[] m) {
        int k = 8;
        while (k < m.length) {
            int id = m[k++] & 0xFF;
            long[] taille = leb(m, k);
            k = (int) taille[1];
            if (id == 10) {
                long[] n = leb(m, k);
                int j = (int) n[1];
                long plusGros = 0;
                for (long f = 0; f < n[0]; f++) {
                    long[] corps = leb(m, j);
                    plusGros = Math.max(plusGros, corps[0]);
                    j = (int) (corps[1] + corps[0]);
                }
                return new long[] {taille[0], plusGros};
            }
            k += (int) taille[0];
        }
        return new long[] {0, 0};
    }

    /** Un entier LEB128 sans signe lu à l'octet k : {valeur, position suivante}. */
    private static long[] leb(byte[] m, int k) {
        long v = 0;
        int d = 0;
        int b;
        do {
            b = m[k++] & 0xFF;
            v |= (long) (b & 0x7F) << d;
            d += 7;
        } while ((b & 0x80) != 0);
        return new long[] {v, k};
    }

    public void testLeCodeDuModuleTientSousLePlafondDeLHote() {
        Resultat r = TestsRoutes.accepteRoute(routesLourdes(250));
        long[] t = tailleDuCode(r.moduleWasm());
        Verif.vrai(t[0] <= Limites.OCTETS_DU_CODE_WASM && t[0] > 1_000_000, "250 routes lourdes : section du code de "
                + t[0] + " octets, sous le plafond de " + Limites.OCTETS_DU_CODE_WASM);
        Verif.vrai(t[1] <= Limites.OCTETS_D_UN_CORPS_WASM, "le plus gros corps : " + t[1] + " octets");
        Resultat trop = Outils.refuseSeul(routesLourdes(256), Codes.SORTIE_TROP_GROSSE, 1);
        Verif.contient(trop.erreurs().get(0).message(), "dont le code passe 1 Mio", "le message donne le plafond du code");
        Verif.contient(trop.erreurs().get(0).message(), "le plafond de l'hôte", "et dit d'où il vient");
        Verif.vrai(trop.moduleWasm() == null && trop.moduleWat() == null && trop.manifeste() == null,
                "aucun module partiel, aucun manifeste");
    }

    /**
     * Le plus gros corps que le langage permet : MAX_PARAMETRES paramètres Text (chacun contrôlé dans le sas) et
     * MAX_OPERATIONS_PAR_ROUTE additions ; il reste loin du plafond d'un corps (64 Kio).
     */
    public void testLePlusGrosCorpsResteLoinDuPlafond() {
        StringBuilder p = new StringBuilder();
        for (int k = 0; k < Limites.MAX_PARAMETRES; k++) {
            p.append(k == 0 ? "" : ", ").append("t").append(k).append(": Text<41000..41900>");
        }
        String src = "route GET /lourde (" + p + ") -> Int<-999999999999999999..999999999999999999> { return"
                + " 999999999999999999" + " + 999999999999999999".repeat(Limites.MAX_OPERATIONS_PAR_ROUTE) + " }\n";
        Resultat r = TestsRoutes.accepteRoute(src);
        long[] t = tailleDuCode(r.moduleWasm());
        Verif.vrai(t[1] < Limites.OCTETS_D_UN_CORPS_WASM / 4, "le plus gros corps : " + t[1] + " octets, moins du quart"
                + " du plafond de " + Limites.OCTETS_D_UN_CORPS_WASM);
    }

    // ------------------------------------------------------------------ le dossier de travail du banc

    /** Le témoin que hote\banc\banc.ps1 pose dans le dossier de travail qu'il crée, et sa seule ligne. */
    private static final String TEMOIN_DU_BANC = "banc-travail.temoin";
    private static final String LIGNE_DU_TEMOIN =
            "Dossier de travail de hote\\banc\\banc.ps1 : supprime et recree a chaque passage du banc.";

    private String sortieDuBanc;

    /**
     * Lance banc.ps1 avec ce dossier de travail et un moteur qui n'existe pas. Le script contrôle le moteur (code 3
     * s'il manque) avant de supprimer quoi que ce soit : ce test ne peut donc rien détruire, même si le contrôle du
     * dossier de travail manquait. Un seul processus, sans réseau. Rend le code ; la sortie va dans `sortieDuBanc`.
     */
    private int lancerLeBanc(Path travail, String dossierDeTravail) throws IOException {
        Path moteurAbsent = travail.resolve("pas-de-moteur");
        Verif.vrai(!Files.exists(moteurAbsent), "le moteur donné au banc ne doit pas exister : " + moteurAbsent);
        Path script = Outils.racine.resolve("hote").resolve("banc").resolve("banc.ps1");
        Outils.Lancement l = Outils.lancerScript(travail, script, "-Racine", Outils.racine.toString(),
                "-Moteur", moteurAbsent.toString(), "-Travail", dossierDeTravail);
        sortieDuBanc = l.sortie();
        return l.code();
    }

    private static Path ecrireTexte(Path fichier, String texte) throws IOException {
        return Files.write(fichier, texte.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * banc.ps1 supprimait son dossier de travail, quel qu'il soit, pourvu qu'il fût sous out\. Il ne vide plus qu'un
     * dossier absent, vide, ou marqué de son témoin ; tout autre : refus, code 2, rien de touché.
     */
    public void testLeBancNeVideQueSonDossierDeTravail() throws IOException {
        Path travail = Outils.dossierDeTravail("banc-travail");

        // Un dossier étranger sous out\ : un fichier à garder, aucun témoin.
        Path etranger = travail.resolve("etranger");
        Files.createDirectories(etranger);
        Path aGarder = ecrireTexte(etranger.resolve("a-garder.txt"), "a garder\n");
        Verif.egal(2, lancerLeBanc(travail, etranger.toString()), "dossier étranger : refusé, code 2\n" + sortieDuBanc);
        Verif.contient(sortieDuBanc, "n'est pas un dossier du banc", "le refus est dit");
        Verif.contient(sortieDuBanc, "rien n'est supprime", "et ce qu'il fait");
        Verif.egal(List.of("a-garder.txt"), Outils.fichiersDe(etranger), "le dossier étranger est intact");
        Verif.egal("a garder\n", Outils.lire(aGarder), "et son fichier aussi");

        // Le nom du témoin ne suffit pas : son contenu doit être la ligne que banc.ps1 y écrit.
        ecrireTexte(etranger.resolve(TEMOIN_DU_BANC), "autre chose\n");
        Verif.egal(2, lancerLeBanc(travail, etranger.toString()), "témoin au contenu faux : refusé, code 2\n" + sortieDuBanc);
        Verif.egal(List.of("a-garder.txt", TEMOIN_DU_BANC), Outils.fichiersDe(etranger), "rien n'est touché");

        // Un fichier à la place du dossier.
        Path fichier = ecrireTexte(travail.resolve("un-fichier.txt"), "a garder\n");
        Verif.egal(2, lancerLeBanc(travail, fichier.toString()), "un fichier : refusé, code 2\n" + sortieDuBanc);
        Verif.contient(sortieDuBanc, "est un fichier", "le refus est dit");
        Verif.egal("a garder\n", Outils.lire(fichier), "le fichier est intact");

        // out\ lui-même, écrit avec une barre finale, est refusé aussi. Écrit avec `/` : un `\` final se lirait, sur la ligne de commande, comme l'échappement du `"`.
        String out = Outils.racine.resolve("out").toString().replace('\\', '/') + "/";
        Verif.egal(2, lancerLeBanc(travail, out), "out\\ entier : refusé, code 2\n" + sortieDuBanc);
        Verif.contient(sortieDuBanc, "un sous-dossier de", "le refus est dit");

        // Le dossier marqué du témoin, comme banc.ps1 le laisse : accepté. Le banc va jusqu'au contrôle du moteur,
        // absent (code 3), sans rien supprimer avant.
        Path marque = travail.resolve("marque");
        Files.createDirectories(marque.resolve("modules"));
        ecrireTexte(marque.resolve(TEMOIN_DU_BANC), LIGNE_DU_TEMOIN + "\r\n");
        Verif.egal(3, lancerLeBanc(travail, marque.toString()), "dossier marqué : accepté, puis moteur absent (code 3)\n"
                + sortieDuBanc);
        Verif.contient(sortieDuBanc, "SAUTE : moteur absent", "le banc est allé jusqu'au moteur");
        Verif.egal(List.of(TEMOIN_DU_BANC, "modules"), Outils.fichiersDe(marque), "rien n'est supprimé avant le moteur");
        // le message dit d'où venait le dossier du moteur, et comment en donner un autre.
        Verif.contient(sortieDuBanc, "dossier donne par -Moteur", "l'origine du dossier du moteur");
        Verif.contient(sortieDuBanc, "par -Moteur, ou par la variable d'environnement LANGAGE_ENDIVE",
                "comment donner le moteur");
    }

    /**
     * hote\hote.ps1 vide son dossier de travail par la même garde que le banc. Un dossier étranger sous out\ : refus,
     * code 2, rien de touché ; son propre dossier, marqué de son témoin : accepté, puis le moteur, absent, arrête le
     * script (code 3) avant toute suppression. Deux processus, sans réseau ; aucun essai de l'hôte n'est joué ici.
     */
    public void testLHoteNeVideQueSonDossierDeTravail() throws IOException {
        Path travail = Outils.dossierDeTravail("hote-travail");
        Path moteurAbsent = travail.resolve("pas-de-moteur");
        Path script = Outils.racine.resolve("hote").resolve("hote.ps1");
        Path etranger = travail.resolve("etranger");
        Files.createDirectories(etranger);
        Path aGarder = ecrireTexte(etranger.resolve("a-garder.txt"), "a garder\n");
        Outils.Lancement l = Outils.lancerScript(travail, script, "-Racine", Outils.racine.toString(), "-Moteur",
                moteurAbsent.toString(), "-Travail", etranger.toString());
        Verif.egal(2, l.code(), "dossier étranger : refusé, code 2\n" + l.sortie());
        Verif.contient(l.sortie(), "n'est pas un dossier de l'hote", "le refus est dit");
        Verif.egal(List.of("a-garder.txt"), Outils.fichiersDe(etranger), "le dossier étranger est intact");
        Verif.egal("a garder\n", Outils.lire(aGarder), "et son fichier aussi");

        Path marque = travail.resolve("marque");
        Files.createDirectories(marque.resolve("cas"));
        ecrireTexte(marque.resolve("hote-travail.temoin"),
                "Dossier de travail de hote\\hote.ps1 : supprime et recree a chaque passage des essais de l'hote.\r\n");
        l = Outils.lancerScript(travail, script, "-Racine", Outils.racine.toString(), "-Moteur", moteurAbsent.toString(),
                "-Travail", marque.toString());
        Verif.egal(3, l.code(), "dossier marqué : accepté, puis moteur absent (code 3)\n" + l.sortie());
        Verif.contient(l.sortie(), "SAUTE : moteur absent", "le script est allé jusqu'au moteur");
        Verif.egal(List.of("cas", "hote-travail.temoin"), Outils.fichiersDe(marque), "rien n'est supprimé avant le moteur");
    }

    /**
     * hote\base\base.ps1 vide son dossier de travail par la même garde. Un dossier étranger sous out\ : refus, code 2,
     * rien de touché ; son propre dossier, marqué de son témoin : accepté, puis le moteur, absent, arrête le script
     * (code 3) avant toute suppression et avant toute connexion à la base. Deux processus, sans réseau ni base.
     */
    public void testLaBaseNeVideQueSonDossierDeTravail() throws IOException {
        Path travail = Outils.dossierDeTravail("base-travail");
        Path moteurAbsent = travail.resolve("pas-de-moteur");
        Path script = Outils.racine.resolve("hote").resolve("base").resolve("base.ps1");
        Path etranger = travail.resolve("etranger");
        Files.createDirectories(etranger);
        Path aGarder = ecrireTexte(etranger.resolve("a-garder.txt"), "a garder\n");
        Outils.Lancement l = Outils.lancerScript(travail, script, "-Racine", Outils.racine.toString(), "-Moteur",
                moteurAbsent.toString(), "-Travail", etranger.toString());
        Verif.egal(2, l.code(), "dossier étranger : refusé, code 2\n" + l.sortie());
        Verif.contient(l.sortie(), "n'est pas un dossier de l'essai de la base", "le refus est dit");
        Verif.egal(List.of("a-garder.txt"), Outils.fichiersDe(etranger), "le dossier étranger est intact");
        Verif.egal("a garder\n", Outils.lire(aGarder), "et son fichier aussi");

        Path marque = travail.resolve("marque");
        Files.createDirectories(marque.resolve("essais"));
        ecrireTexte(marque.resolve("base-travail.temoin"), "Dossier de travail de hote\\base\\base.ps1 : supprime et"
                + " recree a chaque passage des essais de l'etape 4.\r\n");
        l = Outils.lancerScript(travail, script, "-Racine", Outils.racine.toString(), "-Moteur", moteurAbsent.toString(),
                "-Travail", marque.toString());
        Verif.egal(3, l.code(), "dossier marqué : accepté, puis moteur absent (code 3)\n" + l.sortie());
        Verif.contient(l.sortie(), "SAUTE : Moteur absent", "le script est allé jusqu'au moteur");
        Verif.egal(List.of("base-travail.temoin", "essais"), Outils.fichiersDe(marque),
                "rien n'est supprimé avant le moteur");
    }

    /**
     * banc.ps1 n'a pas de chemin propre à une machine. Sans -Moteur, il prend la variable d'environnement
     * LANGAGE_ENDIVE, sinon outils\endive-1.3.1 à côté du dossier du projet, et dit lequel s'il manque. Joué sur un
     * faux projet du dossier de travail (un `out\langage\Main.class` vide, que rien n'exécute avant le contrôle du
     * moteur) : les deux moteurs cherchés y sont absents, le banc s'arrête donc sur « moteur absent » (code 3) avant
     * de rien supprimer ni lancer.
     */
    public void testLeBancChercheSonMoteurSansCheminEcritEnDur() throws IOException {
        Path travail = Outils.dossierDeTravail("banc-moteur");
        Path projet = travail.resolve("projet");
        Files.createDirectories(projet.resolve("out").resolve("langage"));
        ecrireTexte(projet.resolve("out").resolve("langage").resolve("Main.class"), "");
        Path script = Outils.racine.resolve("hote").resolve("banc").resolve("banc.ps1");
        Path parVariable = travail.resolve("moteur-de-la-variable");
        Outils.Lancement l = Outils.lancerScriptAvec(travail, Map.of("LANGAGE_ENDIVE", parVariable.toString()), script,
                "-Racine", projet.toString());
        Verif.egal(3, l.code(), "moteur de la variable absent : code 3\n" + l.sortie());
        Verif.contient(l.sortie(), "SAUTE : moteur absent (" + parVariable.resolve("runtime-1.3.1.jar"),
                "le moteur est cherché dans LANGAGE_ENDIVE");
        Verif.contient(l.sortie(), "dossier donne par la variable d'environnement LANGAGE_ENDIVE", "et le message le dit");
        l = Outils.lancerScriptAvec(travail, Map.of("LANGAGE_ENDIVE", ""), script, "-Racine", projet.toString());
        Verif.egal(3, l.code(), "moteur par défaut absent : code 3\n" + l.sortie());
        Verif.contient(l.sortie(), "SAUTE : moteur absent (" + travail.resolve("outils").resolve("endive-1.3.1")
                .resolve("runtime-1.3.1.jar"), "sans variable : outils\\endive-1.3.1 à côté du dossier du projet");
        Verif.contient(l.sortie(), "par defaut : outils\\endive-1.3.1 a cote du dossier du projet", "et le message le dit");
        Verif.egal(List.of("out"), Outils.fichiersDe(projet), "rien n'est créé dans le faux projet");
        Verif.egal(List.of("langage"), Outils.fichiersDe(projet.resolve("out")), "ni son dossier de travail");
    }

    /** une jonction n'est jamais vidée, même vers un dossier qui porte le témoin du banc. */
    public void testLeBancRefuseUnDossierDeTravailQuiEstUneJonction() throws IOException {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows")) {
            Verif.nonVerifie("les jonctions n'existent que sous Windows");
        }
        Path travail = Outils.dossierDeTravail("banc-jonction");
        Path cible = travail.resolve("cible");
        Files.createDirectories(cible);
        ecrireTexte(cible.resolve(TEMOIN_DU_BANC), LIGNE_DU_TEMOIN + "\r\n");
        ecrireTexte(cible.resolve("a-garder.txt"), "a garder\n");
        Path jonction = travail.resolve("jonction");
        try {
            // Une seule commande du système, sans réseau : `mklink /J`, comme TestsSorties.
            Process p = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", jonction.toString(), cible.toString())
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            if (!p.waitFor(20, TimeUnit.SECONDS) || p.exitValue() != 0 || !Files.exists(jonction)) {
                Verif.nonVerifie("la jonction n'a pas pu être créée (mklink) ; le refus n'a pas été essayé");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrompu");
        }
        try {
            Verif.egal(2, lancerLeBanc(travail, jonction.toString()), "jonction : refusée, code 2\n" + sortieDuBanc);
            Verif.contient(sortieDuBanc, "lien ou une jonction", "le refus est dit");
            Verif.egal(List.of("a-garder.txt", TEMOIN_DU_BANC), Outils.fichiersDe(cible), "la cible est intacte");
            // un chemin qui PASSE par la jonction, `jonction\banc`, est refusé aussi.
            Verif.egal(2, lancerLeBanc(travail, jonction.resolve("banc").toString()),
                    "un chemin qui passe par une jonction : refusé, code 2\n" + sortieDuBanc);
            Verif.contient(sortieDuBanc, "passe par un lien ou une jonction (" + jonction + ")", "le refus nomme la jonction");
            Verif.egal(List.of("a-garder.txt", TEMOIN_DU_BANC), Outils.fichiersDe(cible), "rien n'est créé dans la cible");
        } finally {
            // Retire la jonction elle-même, pas ce qu'elle désigne : le ménage du dossier de travail, au passage
            // suivant, ne saurait pas la traverser une fois sa cible partie.
            try {
                Files.deleteIfExists(jonction);
            } catch (IOException e) {
                System.out.println("    jonction de travail non retiree : " + jonction + " (" + e + ")");
            }
        }
    }

    /** Un petit script qui point-source la garde commune et juge chaque cas d'un fichier : « racine|travail ». */
    private static final String SCRIPT_DE_LA_GARDE = String.join("\r\n",
            "param([string]$Garde, [string]$Cas)",
            "$ErrorActionPreference = 'Stop'",
            ". $Garde",
            "foreach ($ligne in [System.IO.File]::ReadAllLines($Cas)) {",
            "    $morceaux = $ligne.Split('|')",
            "    $v = Test-DossierDeTravail -Racine $morceaux[0] -Travail $morceaux[1] -NomTemoin 'essai.temoin' "
                    + "-LigneTemoin 'essai' -Qui 'essai'",
            "    if ($null -eq $v.Refus) { Write-Host ('ACCEPTE ' + $v.Chemin) } else { Write-Host $v.Refus }",
            "}",
            "exit 0",
            "");

    /**
     * la garde commune (garde-travail.ps1) refuse tout chemin dont un dossier, de `out` compris jusqu'au dossier de
     * travail, est un lien ou une jonction ; `out` lui-même aussi, ce que les scripts ne laissent pas essayer (ils
     * supposent le vrai projet). Jouée ici directement, sur deux faux projets du dossier de travail : la fonction ne
     * supprime rien, n'écrit rien.
     */
    public void testLaGardeRefuseUnCheminQuiPasseParUneJonction() throws IOException {
        Path travail = Outils.dossierDeTravail("garde-jonctions");
        Path faux = travail.resolve("faux-projet");
        Path vraiOut = travail.resolve("vrai-out");
        Path projet = travail.resolve("projet");
        Path cible = travail.resolve("cible");
        Files.createDirectories(faux);
        Files.createDirectories(vraiOut);
        Files.createDirectories(projet.resolve("out").resolve("dossier"));
        Files.createDirectories(cible);
        Path outJonction = faux.resolve("out");
        Path lien = projet.resolve("out").resolve("lien");
        Outils.jonction(outJonction, vraiOut);
        try {
            Outils.jonction(lien, cible);
            Path cas = ecrireTexte(travail.resolve("cas.txt"), String.join("\r\n",
                    faux + "|" + outJonction.resolve("banc"),
                    projet + "|" + projet.resolve("out").resolve("banc"),
                    projet + "|" + projet.resolve("out").resolve("dossier").resolve("banc"),
                    projet + "|" + lien.resolve("banc"),
                    projet + "|" + lien,
                    projet + "|" + lien.resolve("a").resolve("b")) + "\r\n");
            Path script = ecrireTexte(travail.resolve("garde.ps1"), SCRIPT_DE_LA_GARDE);
            Outils.Lancement l = Outils.lancerScript(travail, script, "-Garde",
                    Outils.racine.resolve("garde-travail.ps1").toString(), "-Cas", cas.toString());
            Verif.egal(0, l.code(), "le script de la garde tourne\n" + l.sortie());
            List<String> verdicts = List.of(l.sortie().strip().split("\r?\n"));
            Verif.egal(List.of(
                    "ECHEC : le dossier de travail " + outJonction.resolve("banc") + " passe par un lien ou une jonction ("
                            + outJonction + ") : rien n'est supprime.",
                    "ACCEPTE " + projet.resolve("out").resolve("banc"),
                    "ACCEPTE " + projet.resolve("out").resolve("dossier").resolve("banc"),
                    "ECHEC : le dossier de travail " + lien.resolve("banc") + " passe par un lien ou une jonction (" + lien
                            + ") : rien n'est supprime.",
                    "ECHEC : le dossier de travail " + lien + " est un lien ou une jonction : rien n'est supprime.",
                    "ECHEC : le dossier de travail " + lien.resolve("a").resolve("b") + " passe par un lien ou une "
                            + "jonction (" + lien + ") : rien n'est supprime."), verdicts,
                    "`out` jonction, dossier ordinaire, sous-dossier ordinaire, sous une jonction, la jonction, plus bas");
            Verif.egal(List.of(), Outils.fichiersDe(cible), "rien n'est créé dans la cible");
            Verif.egal(List.of(), Outils.fichiersDe(vraiOut), "ni dans celle de `out`");
        } finally {
            Outils.retirerJonction(lien);
            Outils.retirerJonction(outJonction);
        }
    }

    /**
     * La garde est dans un seul fichier, et aucun script n'a un chemin propre à une machine.
     */
    public void testLaGardeDuDossierDeTravailEstCommuneAuxScripts() throws IOException {
        Path garde = Outils.racine.resolve("garde-travail.ps1");
        Path banc = Outils.racine.resolve("hote").resolve("banc").resolve("banc.ps1");
        Path hote = Outils.racine.resolve("hote").resolve("hote.ps1");
        Path base = Outils.racine.resolve("hote").resolve("base").resolve("base.ps1");
        Path controle = base.resolveSibling("controle-53300.ps1");
        Path essais = base.resolveSibling("essais-53300.ps1");
        Verif.contient(Outils.lire(garde), "function Test-DossierDeTravail", "la garde, dans son fichier");
        Object[][] scripts = {{banc, "'..\\..\\garde-travail.ps1'", "'banc'"},
            {hote, "'..\\garde-travail.ps1'", "'hote'"},
            {base, "'..\\..\\garde-travail.ps1'", "'essai de la base'"},
            {essais, "'..\\..\\garde-travail.ps1'", "'banc du controle 53300'"}};
        for (Object[] s : scripts) {
            String texte = Outils.lire((Path) s[0]).replace("\r\n", "\n");
            String nom = ((Path) s[0]).getFileName().toString();
            Verif.contient(texte, "$garde = Join-Path $ici " + s[1], nom + " trouve la garde à côté de lui");
            Verif.contient(texte, "\n. $garde\n", nom + " la point-source");
            Verif.contient(texte, "-Qui " + s[2] + "\n", nom + " l'appelle");
            for (String copie : new String[] {"ReparsePoint", "GetFullPath", "$sousOut"}) {
                Verif.vrai(!texte.contains(copie), nom + " n'a plus sa propre copie de la garde (" + copie + ")");
            }
        }
        Verif.vrai(!Outils.lire(banc).contains("C:\\Users\\"), "banc.ps1 : aucun chemin propre à une machine");
        Verif.vrai(!Outils.lire(hote).contains("C:\\Users\\"), "hote.ps1 : aucun chemin propre à une machine");
        Verif.vrai(!Outils.lire(base).contains("C:\\Users\\"), "base.ps1 : aucun chemin propre à une machine");
        for (Path p : new Path[] {garde, banc, hote, base, controle, essais, Outils.racine.resolve("tester.ps1")}) {
            byte[] octets = Files.readAllBytes(p);
            for (int k = 0; k < octets.length; k++) {
                if (octets[k] < 0) {
                    throw new AssertionError(p.getFileName() + " n'est pas en ASCII pur : octet " + (octets[k] & 0xFF)
                            + " à la position " + k);
                }
            }
        }
    }

    /**
     * Le Java du projet est choisi à un seul endroit, java-du-projet.ps1, que chaque script qui lance
     * java ou javac point-source puis appelle (Set-JavaDuProjet). Le dossier du JDK n'est écrit que là ; aucun script
     * ne touche JAVA_HOME ; tous restent en ASCII pur.
     */
    public void testLeJavaDuProjetEstChoisiAUnSeulEndroit() throws IOException {
        Path partage = Outils.racine.resolve("java-du-projet.ps1");
        String texte = Outils.lire(partage).replace("\r\n", "\n");
        Verif.contient(texte, "function Set-JavaDuProjet", "la fonction, dans son fichier");
        Verif.contient(texte, "'outils\\java25\\jdk-25.0.5.1+2'", "le dossier du JDK, écrit là");
        Verif.contient(texte, "$env:PATH = (@($bin) + $reste) -join ';'", "le PATH de ce processus seulement");
        Object[][] scripts = {
            {Outils.racine.resolve("construire.ps1"), "(Join-Path $racine 'java-du-projet.ps1')", "$racine"},
            {Outils.racine.resolve("tester.ps1"), "(Join-Path $racine 'java-du-projet.ps1')", "$racine"},
            {Outils.racine.resolve("hote").resolve("hote.ps1"), "(Join-Path $ici '..\\java-du-projet.ps1')", "$Racine"},
            {Outils.racine.resolve("hote").resolve("banc").resolve("banc.ps1"),
                "(Join-Path $ici '..\\..\\java-du-projet.ps1')", "$Racine"},
            {Outils.racine.resolve("hote").resolve("base").resolve("base.ps1"),
                "(Join-Path $ici '..\\..\\java-du-projet.ps1')", "$Racine"},
        };
        for (Object[] s : scripts) {
            Path p = (Path) s[0];
            String nom = p.getFileName().toString();
            String script = Outils.lire(p).replace("\r\n", "\n");
            Verif.contient(script, "\n. " + s[1] + "\n", nom + " point-source le fichier partagé");
            Verif.contient(script, "\nSet-JavaDuProjet -Racine " + s[2] + "\n", nom + " appelle la fonction");
            Verif.vrai(!script.contains("java25"), nom + " n'écrit pas lui-même le dossier du JDK");
        }
        // Le code reste en Java 17, même construit par le JDK 25 : chaque javac des scripts compile en --release 17.
        Verif.contient(Outils.lire(Outils.racine.resolve("construire.ps1")), "& javac --release 17 -encoding UTF-8",
                "construire.ps1 : javac --release 17");
        Path base = Outils.racine.resolve("hote").resolve("base").resolve("base.ps1");
        for (Path p : new Path[] {Outils.racine.resolve("hote").resolve("hote.ps1"),
            Outils.racine.resolve("hote").resolve("banc").resolve("banc.ps1"), base}) {
            Verif.contient(Outils.lire(p), "Start-Programme 'javac' @('--release', '17', ", p.getFileName() + " : javac --release 17");
        }
        for (Path p : new Path[] {partage, Outils.racine.resolve("construire.ps1"), Outils.racine.resolve("tester.ps1"),
            Outils.racine.resolve("hote").resolve("hote.ps1"), Outils.racine.resolve("hote").resolve("banc").resolve("banc.ps1"),
            base}) {
            String script = Outils.lire(p);
            Verif.vrai(!script.contains("$env:JAVA_HOME") && !script.contains("SetEnvironmentVariable"),
                    p.getFileName() + " ne touche ni JAVA_HOME ni les variables durables");
            byte[] octets = Files.readAllBytes(p);
            for (int k = 0; k < octets.length; k++) {
                if (octets[k] < 0) {
                    throw new AssertionError(p.getFileName() + " n'est pas en ASCII pur : octet " + (octets[k] & 0xFF)
                            + " à la position " + k);
                }
            }
        }
    }
}
