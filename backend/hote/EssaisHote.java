import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import run.endive.wasm.types.OpCode;

/**
 * Les essais de l'hôte minimal, dans un seul processus.
 *
 *  - I01 : la liste des instructions que l'hôte admet est exactement l'enum Op de GenerateurWasm (relu dans le source
 *    du compilateur), au même code d'opération qu'Endive ; I02 : les plafonds de l'hôte qui répondent à ceux du
 *    compilateur leur sont égaux (relus dans Limites.java) ;
 *  - A01 à A10 : les dix modules du banc (out\banc\modules) se chargent sous l'hôte, avec leur manifeste, l'empreinte
 *    de leur source et celle du manifeste lue dans leur rapport ; A11 : ils restent sous le dixième de chaque plafond
 *    du binaire ;
 *  - F : des modules fautifs écrits ici à la main (Mod), sans rien du compilateur, chacun refusé au chargement avec son
 *    message, ou arrêté à l'appel avec la bonne issue ; quelques-uns, témoins, doivent être acceptés ;
 *  - M : le manifeste, ligne par ligne : chaque message qui donne un numéro de ligne, comparé en entier, et la
 *    lecture stricte des nombres ;
 *  - W : le binaire lu par l'hôte lui-même : ordre des sections, nombres LEB128, types de bloc, immédiats, numéros
 *    hors de leurs tables, fin des corps et des sections ;
 *  - V : la seconde barrière (Hote.comparer, sur la lecture d'Endive), jouée seule ;
 *  - S : des mesures faites SANS les contrôles du chargement (Hote.sonder), pour savoir ce que ces contrôles
 *    empêchent : l'arrêt d'une boucle `br_table`, une récursion profonde et l'état de l'hôte après, `memory.grow`
 *    au-delà du maximum, une instance de 256 pages, une fonction `start` ;
 *  - N : le chargement sur son fil (temps maximal, exception inattendue), les arguments nuls, la recherche d'une
 *    Error dans la chaîne des causes ; rien de cela ne rend l'hôte malade ;
 *  - O : la ligne de commande de l'hôte, appelée dans ce processus ;
 *  - P : l'état malade, pour tout le processus : chaque cas dans une JVM fille (java de java.home, -Xmx explicite),
 *    lancée par ces essais, l'une après l'autre.
 *
 * Usage : java -cp &lt;classes&gt;;&lt;runtime-1.3.1.jar&gt;;&lt;wasm-1.3.1.jar&gt; EssaisHote &lt;racine du projet&gt;
 * &lt;dossier des modules du banc&gt; &lt;dossier de travail&gt;
 * Code de retour : 0 si aucune ligne n'est ECHOUE, 1 sinon, 2 si les essais ne peuvent pas tourner.
 */
public final class EssaisHote {

    private EssaisHote() {
    }

    /** Les dossiers des modules du banc, dans l'ordre de banc.ps1. */
    private static final String[] MODULES = {"suivant", "plus-un", "borne-64", "sortie-bornee", "somme", "difference",
        "comparaisons", "oui", "echo", "textes"};

    private static int reussis;
    private static int echoues;
    private static int nonVerifies;
    private static Path travail;
    /** Le groupe des lignes qu'écrivent refuse, refuseEnTout, accepte et appel : `fautif`, ou celui de la partie en cours. */
    private static String groupe = "fautif";

    static void ligne(boolean ok, String id, String groupe, String texte) {
        if (ok) {
            reussis++;
        } else {
            echoues++;
        }
        System.out.println(String.format("%-7s %-5s [%s] %s", ok ? "REUSSI" : "ECHOUE", id, groupe, Hote.texte(texte)));
    }

    private static void nonVerifie(String id, String groupe, String texte) {
        nonVerifies++;
        System.out.println(String.format("%-7s %-5s [%s] %s", "NON VERIFIE", id, groupe, Hote.texte(texte)));
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        if (args.length == 3 && args[0].equals("--malade")) {
            // Une JVM fille des essais P : un seul cas, puis la fin du processus (l'état malade ne se retire pas).
            System.exit(scenario(args[1], Path.of(args[2])));
        }
        if (args.length != 3) {
            System.out.println("ECHEC : " + args.length + " argument(s), il en faut trois : la racine du projet, le dossier"
                    + " des modules du banc et le dossier de travail.");
            System.exit(2);
        }
        Path racine = Path.of(args[0]).toAbsolutePath().normalize();
        Path modules = Path.of(args[1]).toAbsolutePath().normalize();
        travail = Path.of(args[2]).toAbsolutePath().normalize();
        Path releve = modules.resolve("releve-des-cas.tsv");
        Path generateur = racine.resolve("compilateur").resolve("src").resolve("langage").resolve("generation")
                .resolve("GenerateurWasm.java");
        if (!Files.isRegularFile(releve)) {
            System.out.println("ECHEC : releve du banc absent (" + releve + ") : lancer d'abord le banc,"
                    + " hote\\banc\\banc.ps1 (construire.ps1 vide out\\).");
            System.exit(2);
        }
        if (!Files.isRegularFile(generateur)) {
            System.out.println("ECHEC : source du generateur absent : " + generateur);
            System.exit(2);
        }
        Files.createDirectories(travail);
        System.out.println("Hote minimal sur Endive 1.3.1, Java " + System.getProperty("java.version") + " ; plafonds :"
                + " module " + Hote.OCTETS_DU_MODULE + " octets, manifeste " + Hote.OCTETS_DU_MANIFESTE + ", " + Hote.PAGES
                + " pages, pile du fil " + Hote.PILE_DU_FIL + " octets, temps " + Hote.TEMPS_PAR_DEFAUT + " ms par defaut"
                + " (plafond " + Hote.TEMPS_PLAFOND + "), grace " + Hote.GRACE + " ms ; tas maximal de ce processus "
                + (Runtime.getRuntime().maxMemory() / (1024 * 1024)) + " Mio");

        listeBlanche(generateur);
        plafondsDuCompilateur(racine.resolve("compilateur").resolve("src").resolve("langage").resolve("Limites.java"));
        Map<String, Hote> hotes = modulesDuCompilateur(racine, modules);
        loinDesPlafonds(modules);
        rejeu(releve, modules, hotes);
        fautifs(racine, modules);
        manifestes();
        EssaisManifeste.jouer(racine, travail);
        lectures();
        ecritures(racine);
        plafonds();
        binaires();
        secondeLecture();
        liens();
        sondes();
        instructions();
        servis();
        connectees();
        chargements();
        ligneDeCommande(racine, modules);
        maladies();

        System.out.println();
        System.out.println("Hote : " + reussis + " REUSSI, " + echoues + " ECHOUE, " + nonVerifies + " NON VERIFIE.");
        System.exit(echoues == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ I : la liste des instructions

    private static void listeBlanche(Path generateur) throws IOException {
        String texte = Files.readString(generateur, StandardCharsets.UTF_8);
        Map<String, Integer> op = new LinkedHashMap<>();
        int debut = texte.indexOf("enum Op {");
        if (debut >= 0) {
            int fin = texte.indexOf(';', debut);
            Matcher m = Pattern.compile("([A-Z0-9_]+)\\(0x([0-9A-F]{2}), \"").matcher(texte.substring(debut, fin));
            while (m.find()) {
                op.put(m.group(1), Integer.parseInt(m.group(2), 16));
            }
        }
        Set<String> hote = new TreeSet<>();
        for (OpCode c : Hote.INSTRUCTIONS) {
            hote.add(c.name());
        }
        List<String> fautes = new ArrayList<>();
        if (op.isEmpty() || !new TreeSet<>(op.keySet()).equals(hote)) {
            fautes.add("noms differents : le generateur a " + op.keySet() + ", l'hote " + hote);
        }
        for (Map.Entry<String, Integer> e : op.entrySet()) {
            try {
                int code = OpCode.valueOf(e.getKey()).opcode();
                if (code != e.getValue()) {
                    fautes.add(e.getKey() + " : 0x" + Integer.toHexString(e.getValue()) + " pour le generateur, 0x"
                            + Integer.toHexString(code) + " pour Endive");
                }
            } catch (IllegalArgumentException x) {
                fautes.add(e.getKey() + " inconnue d'Endive");
            }
        }
        ligne(fautes.isEmpty(), "I01", "liste", "les " + hote.size() + " instructions admises par l'hote sont exactement"
                + " l'enum Op de GenerateurWasm (" + op.size() + " lues), au meme code d'operation pour Endive"
                + (fautes.isEmpty() ? "" : " : " + String.join(" ; ", fautes)));
    }

    /** La valeur d'une constante de Limites.java, écrite comme un produit d'entiers (`64L * 1024`, `1_048_576`). */
    private static long constante(String texte, String nom) {
        Matcher m = Pattern.compile("static final (?:int|long) " + nom + " = ([0-9_L *]+);").matcher(texte);
        if (!m.find()) {
            return -1;
        }
        long v = 1;
        for (String facteur : m.group(1).split("\\*")) {
            v *= Long.parseLong(facteur.trim().replace("_", "").replace("L", ""));
        }
        return v;
    }

    /** I02 : les plafonds de l'hôte qui répondent à ceux du compilateur leur sont égaux, lus dans Limites.java. */
    private static void plafondsDuCompilateur(Path limites) throws IOException {
        String texte = Files.readString(limites, StandardCharsets.UTF_8);
        String[][] paires = {
            {"OCTETS_DU_CODE_WASM", "OCTETS_DU_CODE", String.valueOf(Hote.OCTETS_DU_CODE)},
            {"OCTETS_D_UN_CORPS_WASM", "OCTETS_D_UN_CORPS", String.valueOf(Hote.OCTETS_D_UN_CORPS)},
            {"MAX_PAGES_DE_MEMOIRE", "PAGES", String.valueOf(Hote.PAGES)},
            {"PAGE", "PAGE", String.valueOf(Hote.PAGE)},
            {"TAILLE_MAX_SOURCE", "OCTETS_DU_SOURCE", String.valueOf(Hote.OCTETS_DU_SOURCE)},
            {"TAILLE_MAX_SORTIES", "OCTETS_DU_SCHEMA", String.valueOf(Hote.OCTETS_DU_SCHEMA)},
            // le compilateur refuse un manifeste que l'hôte refuserait (B006).
            {"OCTETS_DU_MANIFESTE", "OCTETS_DU_MANIFESTE", String.valueOf(Hote.OCTETS_DU_MANIFESTE)},
            // le plafond de lignes d'une lecture, le nombre de tables lues, la taille d'un caractère et celle d'un Email, dont
            // dépendent la mémoire et la zone du module.
            {"LIGNES_PAR_LECTURE", "LIGNES_PAR_LECTURE", String.valueOf(Hote.LIGNES_PAR_LECTURE)},
            {"MAX_TABLES_LUES", "TABLES_LUES", String.valueOf(Hote.TABLES_LUES)},
            {"OCTETS_PAR_CARACTERE", "OCTETS_PAR_CARACTERE", String.valueOf(Hote.OCTETS_PAR_CARACTERE)},
            {"EMAIL_MAX", "EMAIL_MAX", String.valueOf(Hote.EMAIL_MAX)},
            // la requête HTTP que le module accepte, pour laquelle sa mémoire est calculée.
            {"OCTETS_D_UNE_REQUETE_HTTP", "OCTETS_D_UNE_REQUETE", String.valueOf(Hote.OCTETS_D_UNE_REQUETE)},
            // les espaces admis dans un corps JSON, dont dépend le plafond du corps d'une route qui écrit.
            {"ESPACES_D_UN_CORPS_JSON", "ESPACES_D_UN_CORPS", String.valueOf(Hote.ESPACES_D_UN_CORPS)},
            // les lignes d'une page, et la borne de ses textes, dont dépend la mémoire du module.
            {"LIGNES_PAR_PAGE", "LIGNES_PAR_PAGE", String.valueOf(Hote.LIGNES_PAR_PAGE)},
            {"OCTETS_DES_TEXTES_D_UNE_PAGE", "OCTETS_DES_TEXTES_D_UNE_PAGE", String.valueOf(
                    Hote.OCTETS_DES_TEXTES_D_UNE_PAGE)},
            // le délai d'écriture d'une réponse.
            {"DELAI_D_ECRITURE_HTTP_MS", "DELAI_D_ECRITURE", String.valueOf(Hote.DELAI_D_ECRITURE)},
        };
        List<String> vus = new ArrayList<>();
        boolean ok = true;
        for (String[] p : paires) {
            long c = constante(texte, p[0]);
            boolean pareil = c == Long.parseLong(p[2]);
            ok &= pareil;
            vus.add(p[0] + " " + c + (pareil ? " = " : " DIFFERENT DE ") + p[1] + " " + p[2]);
        }
        ligne(ok, "I02", "liste", "les plafonds de l'hote egaux a ceux du compilateur (lus dans Limites.java) : "
                + String.join(" ; ", vus));
    }

    /** Les corps de la section 10 d'un module, chacun sans sa taille. */
    private static List<byte[]> corpsDe(byte[] m) {
        List<byte[]> l = new ArrayList<>();
        for (byte[] s : sectionsDe(m)) {
            if ((s[0] & 0xFF) != 10) {
                continue;
            }
            int[] k = {1};
            lebEn(s, k);
            long n = lebEn(s, k);
            for (long f = 0; f < n; f++) {
                int t = (int) lebEn(s, k);
                l.add(Arrays.copyOfRange(s, k[0], k[0] + t));
                k[0] += t;
            }
        }
        return l;
    }

    /** Un entier LEB128 sans signe lu à la position k[0], qui avance. */
    private static long lebEn(byte[] o, int[] k) {
        long v = 0;
        int d = 0;
        int b;
        do {
            b = o[k[0]++] & 0xFF;
            v |= (long) (b & 0x7F) << d;
            d += 7;
        } while ((b & 0x80) != 0);
        return v;
    }

    /** A11 : les dix modules du compilateur restent sous le dixième de chaque plafond du binaire. */
    private static void loinDesPlafonds(Path modules) throws IOException {
        long code = 0;
        long corps = 0;
        long variables = 0;
        long groupes = 0;
        long fonctions = 0;
        long taille = 0;
        for (String d : MODULES) {
            byte[] m = Files.readAllBytes(modules.resolve(d).resolve("module.wasm"));
            taille = Math.max(taille, m.length);
            code = Math.max(code, tailleDeLaSection(m, 10));
            List<byte[]> l = corpsDe(m);
            fonctions = Math.max(fonctions, l.size());
            for (byte[] c : l) {
                corps = Math.max(corps, c.length);
                int[] k = {0};
                long g = lebEn(c, k);
                groupes = Math.max(groupes, g);
                long v = 0;
                for (long j = 0; j < g; j++) {
                    v += lebEn(c, k);
                    k[0]++;
                }
                variables = Math.max(variables, v);
            }
        }
        boolean ok = taille * 10 < Hote.OCTETS_DU_MODULE && code * 10 < Hote.OCTETS_DU_CODE
                && corps * 10 < Hote.OCTETS_D_UN_CORPS && variables * 10 < Hote.VARIABLES_PAR_FONCTION
                && groupes * 10 < Hote.GROUPES_PAR_FONCTION && fonctions * 10 < Hote.FONCTIONS;
        ligne(ok, "A11", "plafond", "les " + MODULES.length + " modules du compilateur, au plus : module de " + taille
                + " octets (plafond " + Hote.OCTETS_DU_MODULE + "), section du code de " + code + " (plafond "
                + Hote.OCTETS_DU_CODE + "), corps de " + corps + " (plafond " + Hote.OCTETS_D_UN_CORPS + "), " + variables
                + " variables d'une fonction (plafond " + Hote.VARIABLES_PAR_FONCTION + ") en " + groupes + " groupe(s)"
                + " (plafond " + Hote.GROUPES_PAR_FONCTION + "), " + fonctions + " fonctions (plafond " + Hote.FONCTIONS
                + ") : chacun sous le dixieme de son plafond attendu");
    }

    // ------------------------------------------------------------------ A : les modules du compilateur

    private static final Pattern EMPREINTE_DU_MANIFESTE =
            Pattern.compile("Empreinte SHA-256 de `manifeste\\.txt` : `([0-9a-f]{64})`");

    private static Map<String, Hote> modulesDuCompilateur(Path racine, Path modules) throws IOException {
        Map<String, Hote> hotes = new LinkedHashMap<>();
        for (int k = 0; k < MODULES.length; k++) {
            String d = MODULES[k];
            String id = String.format("A%02d", k + 1);
            Path dossier = modules.resolve(d);
            Path rapport = dossier.resolve("rapport-securite.md");
            String empreinte = null;
            if (Files.isRegularFile(rapport)) {
                Matcher m = EMPREINTE_DU_MANIFESTE.matcher(Files.readString(rapport, StandardCharsets.UTF_8));
                empreinte = m.find() ? m.group(1) : null;
            }
            if (empreinte == null) {
                ligne(false, id, d, "le rapport ne donne pas l'empreinte de manifeste.txt : " + rapport);
                continue;
            }
            Path source = racine.resolve("exemples").resolve("wasm").resolve(d + ".lg");
            try {
                Hote h = Hote.charger(dossier, new Hote.Options(Hote.TEMPS_PAR_DEFAUT, source, empreinte));
                hotes.put(d, h);
                List<String> routes = new ArrayList<>();
                for (Hote.Route r : h.routes().values()) {
                    routes.add(r.ecrite());
                }
                ligne(true, id, d, "charge, avec son manifeste, l'empreinte de " + d + ".lg et celle du manifeste lue dans"
                        + " le rapport (" + empreinte.substring(0, 12) + "...) : " + String.join(" ; ", routes));
            } catch (Hote.Refuse e) {
                ligne(false, id, d, "refuse : " + e.getMessage());
            }
        }
        return hotes;
    }

    // ------------------------------------------------------------------ le relevé du banc, rejoué

    private static void rejeu(Path releve, Path modules, Map<String, Hote> hotes) throws IOException {
        List<String> lignes = Files.readAllLines(releve, StandardCharsets.US_ASCII);
        List<String> autres = new ArrayList<>();
        Map<String, String> empreintes = new LinkedHashMap<>();
        Map<String, Integer> issues = new java.util.TreeMap<>();
        int cas = 0;
        int rejoues = 0;
        boolean fin = false;
        for (String l : lignes) {
            if (l.startsWith("#")) {
                continue;
            }
            String[] f = l.split("\t", -1);
            if (f[0].equals("fin")) {
                fin = f.length == 2 && f[1].equals(String.valueOf(cas));
                continue;
            }
            if (!f[0].equals("cas") || f.length != 11) {
                ligne(false, "R?", "releve", "ligne du releve mal formee : " + l);
                continue;
            }
            cas++;
            String id = f[1];
            String dossier = f[2];
            if (!f[4].equals("route")) {
                autres.add(id);
                continue;
            }
            rejoues++;
            Hote h = hotes.get(dossier);
            if (h == null) {
                ligne(false, id, dossier, "module non charge sous l'hote : cas non rejoue");
                continue;
            }
            String empreinte = empreintes.computeIfAbsent(dossier, x -> {
                try {
                    return sha256(Files.readAllBytes(modules.resolve(x).resolve("module.wasm")));
                } catch (IOException e) {
                    return "illisible";
                }
            });
            List<Hote.Valeur> arguments = new ArrayList<>();
            List<String> montres = new ArrayList<>();
            if (!f[6].equals("-")) {
                for (String a : f[6].split(",", -1)) {
                    Hote.Valeur v = a.startsWith("t:") ? Hote.Valeur.t(deHex(a.substring(2))) : Hote.Valeur.n(Long.parseLong(
                            a.substring(2)));
                    arguments.add(v);
                    montres.add(v.montrer());
                }
            }
            String appel = f[5] + "(" + String.join(", ", montres) + ")";
            if (!f[10].equals("REUSSI")) {
                ligne(false, id, dossier, appel + " : le cas est ECHOUE sur le banc, rien a comparer");
                continue;
            }
            if (!empreinte.equals(f[3])) {
                ligne(false, id, dossier, appel + " : le module charge n'est pas celui que le banc a joue (" + empreinte
                        + " contre " + f[3] + ")");
                continue;
            }
            Hote.Issue i = h.appeler(f[5], arguments);
            boolean pareil;
            switch (f[7]) {
                case "rend":
                    if (f[8].startsWith("t:")) {
                        pareil = i.genre().equals("rend") && i.octets() != null && Arrays.equals(i.octets(), deHex(
                                f[8].substring(2)));
                    } else {
                        List<Long> v = new ArrayList<>();
                        if (!f[8].equals("-")) {
                            for (String x : f[8].split(",")) {
                                v.add(Long.parseLong(x.substring(2)));
                            }
                        }
                        pareil = i.genre().equals("rend") && i.octets() == null
                                && Arrays.equals(i.valeurs(), v.stream().mapToLong(Long::longValue).toArray());
                    }
                    break;
                case "refus":
                    pareil = i.genre().equals("refus") && i.motif() == Long.parseLong(f[8]);
                    break;
                case "arret":
                    pareil = i.genre().equals("piege") && Hote.texte(i.detail()).equals(f[9]);
                    break;
                case "hote":
                    pareil = i.genre().equals("hote") && Hote.texte(i.detail()).equals(f[9]);
                    break;
                default:
                    // `avant` (le banc refuse l'appel) et toute autre issue : rien de sûr à comparer, la ligne ECHOUE (`avant` ne comparait
                    // que le genre). Le relevé n'en contient aucune.
                    pareil = false;
                    break;
            }
            issues.merge(f[7], 1, Integer::sum);
            ligne(pareil, id, dossier, appel + " : hote " + i.dire() + " ; banc " + f[7] + " " + court(f[8])
                    + (f[7].equals("arret") ? " (" + f[9] + ")" : "") + (pareil || f[7].matches("rend|refus|arret|hote")
                    ? "" : " ; issue du banc que le rejeu ne compare pas"));
        }
        ligne(fin && rejoues > 0, "R00", "releve", cas + " cas lus dans le releve, ligne de fin conforme : " + fin + " ; "
                + rejoues + " appels de route rejoues sous l'hote ; issues du banc : " + issues);
        if (!issues.containsKey("hote")) {
            nonVerifie("R/H", "releve", "aucun appel de route du releve n'a l'issue hote (resultat refuse par le banc apres"
                    + " l'appel) : la branche hote du rejeu n'est pas jouee ; ces refus de l'hote sont essayes par les"
                    + " modules fautifs (F08 a F16, F24)");
        }
        nonVerifie("R/Z", "releve", autres.size() + " cas du banc non rejoues : " + String.join(" ", autres) + " (R :"
                + " reserver appele seul ; Z : une zone donnee telle quelle, comme le ferait un hote fautif : cet hote"
                + " n'appelle reserver que pour placer un texte, et ne donne que la zone que reserver lui a rendue)");
    }

    private static String court(String s) {
        return s.length() <= 40 ? s : s.substring(0, 40) + "...";
    }

    // ------------------------------------------------------------------ des modules écrits à la main

    /** Un type de fonction : genres des paramètres et des résultats, comme dans le manifeste (`-` ou `i32,i64`). */
    private record Ty(String p, String r) {
    }

    /** Un import : genre 0 (fonction, de ce type) ou 3 (globale, de ce type de globale). */
    private record Imp(String module, String nom, int genre, int type, byte[] globale) {
    }

    /** Une fonction : son export (null : pas exportée), son type, ses variables, son code ; route si paramètres != null. */
    private record Fn(String export, int type, byte[] locaux, byte[] code, String parametres, String resultat) {
    }

    /** Un export de plus, brut : genre 0 (fonction), 2 (mémoire), 3 (globale), de cet indice. */
    private record Exp(String nom, int genre, int index) {
    }

    /** Une section de plus, placée par son rang parmi celles du module (type 1, import 2, ..., code 10). */
    private record Sec(double rang, int id, byte[] contenu) {
    }

    private static final byte[] L0 = {0x00};

    /** Un module, comme le compilateur les écrit (marqueur, puis 1, 2, 3, 5, 6, 7, 10), et son manifeste. */
    private static final class Mod {
        final List<Ty> types = new ArrayList<>();
        final List<Imp> imports = new ArrayList<>();
        final List<Fn> fonctions = new ArrayList<>();
        long[] memoire;
        byte[] memoireBrute;
        String memoireDuManifeste;
        final List<byte[]> globales = new ArrayList<>();
        boolean exporterLaMemoire;
        final List<Exp> exportsEnPlus = new ArrayList<>();
        final List<Sec> sectionsEnPlus = new ArrayList<>();
        boolean marqueur = true;
        /** les lignes `requete`, `lecture` et `role` du manifeste, écrites après les routes, telles quelles. */
        final List<String> lignesEnPlus = new ArrayList<>();
        /** Le schema.sql du dossier, ou null : `empreinte schema.sql aucun`. */
        byte[] schema;
        /** les routes dont la ligne `route` dit `connecte` ; les autres disent `anonyme`. */
        final Set<String> connectees = new TreeSet<>();

        int importees() {
            int n = 0;
            for (Imp i : imports) {
                n += i.genre() == 0 ? 1 : 0;
            }
            return n;
        }

        Ty typeDeLaFonction(int index) {
            int k = 0;
            for (Imp i : imports) {
                if (i.genre() == 0 && k++ == index) {
                    return types.get(i.type());
                }
            }
            return types.get(fonctions.get(index - importees()).type());
        }

        byte[] octets() {
            List<Sec> s = new ArrayList<>();
            if (marqueur) {
                s.add(new Sec(0, 0, o(nom("langage:genere"), "module.wasm".getBytes(StandardCharsets.US_ASCII))));
            }
            List<byte[]> t = new ArrayList<>();
            for (Ty ty : types) {
                t.add(o(0x60, genres(ty.p()), genres(ty.r())));
            }
            s.add(new Sec(1, 1, vec(t)));
            if (!imports.isEmpty()) {
                List<byte[]> l = new ArrayList<>();
                for (Imp i : imports) {
                    l.add(o(nom(i.module()), nom(i.nom()), i.genre(), i.genre() == 0 ? u(i.type()) : i.globale()));
                }
                s.add(new Sec(2, 2, vec(l)));
            }
            List<byte[]> f = new ArrayList<>();
            for (Fn x : fonctions) {
                f.add(u(x.type()));
            }
            s.add(new Sec(3, 3, vec(f)));
            if (memoireBrute != null) {
                s.add(new Sec(5, 5, memoireBrute));
            } else if (memoire != null) {
                s.add(new Sec(5, 5, o(u(1), 0x01, u(memoire[0]), u(memoire[1]))));
            }
            if (!globales.isEmpty()) {
                s.add(new Sec(6, 6, vec(globales)));
            }
            List<byte[]> e = new ArrayList<>();
            for (int k = 0; k < fonctions.size(); k++) {
                if (fonctions.get(k).export() != null) {
                    e.add(o(nom(fonctions.get(k).export()), 0x00, u(importees() + k)));
                }
            }
            if (exporterLaMemoire) {
                e.add(o(nom("memoire"), 0x02, u(0)));
            }
            for (Exp x : exportsEnPlus) {
                e.add(o(nom(x.nom()), x.genre(), u(x.index())));
            }
            s.add(new Sec(7, 7, vec(e)));
            List<byte[]> c = new ArrayList<>();
            for (Fn x : fonctions) {
                byte[] corps = o(x.locaux(), x.code());
                c.add(o(u(corps.length), corps));
            }
            s.add(new Sec(10, 10, vec(c)));
            s.addAll(sectionsEnPlus);
            s.sort(Comparator.comparingDouble(Sec::rang));
            ByteArrayOutputStream flux = new ByteArrayOutputStream();
            flux.writeBytes(new byte[] {0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00});
            for (Sec x : s) {
                flux.write(x.id());
                flux.writeBytes(u(x.contenu().length));
                flux.writeBytes(x.contenu());
            }
            return flux.toByteArray();
        }

        /** Le manifeste qui décrit exactement ce module (écrit ici, sans rien de l'hôte ni du compilateur). */
        String manifeste(byte[] octets) {
            StringBuilder sb = new StringBuilder("# langage:genere manifeste.txt\nformat\t1\ncompilateur\tetape-1\n");
            sb.append("empreinte\tsource\t").append("0".repeat(64)).append('\n');
            sb.append("empreinte\tmodule.wasm\t").append(sha256(octets)).append('\n');
            sb.append("empreinte\tschema.sql\t").append(schema == null ? "aucun" : sha256(schema)).append('\n');
            sb.append("memoire\t").append(memoireDuManifeste != null ? memoireDuManifeste : memoire == null ? "aucune"
                    : memoire[0] + "\t" + memoire[1]).append('\n');
            for (Imp i : imports) {
                if (i.genre() == 0) {
                    Ty ty = types.get(i.type());
                    sb.append("import\t").append(i.module()).append('\t').append(i.nom()).append("\tfonction\t")
                            .append(ty.p()).append('\t').append(ty.r()).append('\n');
                }
            }
            for (Fn x : fonctions) {
                if (x.export() != null) {
                    Ty ty = types.get(x.type());
                    sb.append("export\t").append(x.export()).append("\tfonction\t").append(ty.p()).append('\t')
                            .append(ty.r()).append('\n');
                }
            }
            if (exporterLaMemoire) {
                sb.append("export\tmemoire\tmemoire\n");
            }
            for (Exp x : exportsEnPlus) {
                if (x.genre() == 0) {
                    Ty ty = typeDeLaFonction(x.index());
                    sb.append("export\t").append(x.nom()).append("\tfonction\t").append(ty.p()).append('\t').append(ty.r())
                            .append('\n');
                } else if (x.genre() == 2) {
                    sb.append("export\t").append(x.nom()).append("\tmemoire\n");
                }
            }
            for (Fn x : fonctions) {
                if (x.parametres() != null) {
                    sb.append("route\t").append(x.export()).append('\t').append(x.parametres()).append('\t')
                            .append(x.resultat()).append('\t')
                            .append(connectees.contains(x.export()) ? "connecte" : "anonyme").append('\n');
                }
            }
            for (String l : lignesEnPlus) {
                sb.append(l).append('\n');
            }
            return sb.append("fin\n").toString();
        }
    }

    /** Un petit module : une route, `GET /un`, qui rend 1 ; ni import, ni mémoire. */
    private static Mod petit() {
        Mod m = new Mod();
        m.types.add(new Ty("-", "i64"));
        m.fonctions.add(new Fn("GET /un", 0, L0, o(0x42, s(1), 0x0B), "-", "Int"));
        return m;
    }

    /**
     * Le module fautif de base, valide et accepté : `hote.refuser`, une page de mémoire exportée, deux globales,
     * `reserver`, et des routes qui bouclent, refusent, s'arrêtent, rendent ce qu'aucun module du compilateur ne rend.
     */
    private static Mod base() {
        Mod m = new Mod();
        m.types.add(new Ty("-", "i64"));
        m.types.add(new Ty("i32", "-"));
        m.types.add(new Ty("i32", "i32"));
        m.types.add(new Ty("i32,i32", "i32,i32"));
        m.types.add(new Ty("-", "i32"));
        m.types.add(new Ty("-", "i32,i32"));
        m.imports.add(new Imp("hote", "refuser", 0, 1, null));
        m.fonctions.add(new Fn("GET /un", 0, L0, o(0x42, s(1), 0x0B), "-", "Int"));
        m.fonctions.add(new Fn("GET /boucle", 0, L0, o(0x03, 0x40, 0x0C, u(0), 0x0B, 0x42, s(0), 0x0B), "-", "Int"));
        m.fonctions.add(new Fn("GET /boucle-si", 0, L0, o(0x03, 0x40, 0x41, s(1), 0x0D, u(0), 0x0B, 0x42, s(0), 0x0B),
                "-", "Int"));
        m.fonctions.add(new Fn("GET /refuse", 0, L0, o(0x41, s(7), 0x10, u(0), 0x00, 0x0B), "-", "Int"));
        m.fonctions.add(new Fn("GET /piege", 0, L0, o(0x00, 0x0B), "-", "Int"));
        m.fonctions.add(new Fn("GET /bool-deux", 4, L0, o(0x41, s(2), 0x0B), "-", "Bool"));
        m.fonctions.add(new Fn("GET /grand", 0, L0, o(0x42, s(11), 0x0B), "-", "Int<0..10>"));
        m.fonctions.add(new Fn("GET /zone-dehors", 5, L0, o(0x41, s(65530), 0x41, s(100), 0x0B), "-", "Text"));
        m.fonctions.add(new Fn("GET /miroir", 3, L0, o(0x20, u(0), 0x20, u(1), 0x0B), "t:Text<0..10>", "Text<0..3>"));
        m.fonctions.add(new Fn("GET /oui", 2, L0, o(0x20, u(0), 0x0B), "b:Bool", "Bool"));
        m.fonctions.add(new Fn("GET /compteur", 0, L0, o(0x23, u(1), 0x42, s(1), 0x7C, 0x24, u(1), 0x23, u(1), 0x0B), "-",
                "Int"));
        m.fonctions.add(new Fn("reserver", 2, L0, o(0x23, u(0), 0x23, u(0), 0x20, u(0), 0x6A, 0x24, u(0), 0x0B), null,
                null));
        m.memoire = new long[] {1, 1};
        m.globales.add(o(0x7F, 0x01, 0x41, s(0), 0x0B));
        m.globales.add(o(0x7E, 0x01, 0x42, s(0), 0x0B));
        m.exporterLaMemoire = true;
        return m;
    }

    private static final int RESERVER = 11;

    /** Un dossier de cas : module.wasm et manifeste.txt (null : pas de fichier). */
    private static Path dossier(String id, byte[] module, String manifeste) throws IOException {
        Path d = travail.resolve(id);
        Files.createDirectories(d);
        if (module != null) {
            Files.write(d.resolve("module.wasm"), module);
        }
        if (manifeste != null) {
            Files.write(d.resolve("manifeste.txt"), manifeste.getBytes(StandardCharsets.US_ASCII));
        }
        return d;
    }

    /** Un module et le manifeste qui le décrit exactement, dans le dossier du cas (avec son schema.sql, s'il en a un). */
    private static Path dossier(String id, Mod m) throws IOException {
        byte[] o = m.octets();
        return dossier(id, o, m.manifeste(o), m.schema);
    }

    /** Un dossier de cas, avec un schema.sql (null : pas de fichier). */
    private static Path dossier(String id, byte[] module, String manifeste, byte[] schema) throws IOException {
        Path d = dossier(id, module, manifeste);
        if (schema != null) {
            Files.write(d.resolve("schema.sql"), schema);
        }
        return d;
    }

    private static Hote.Options temps(long ms) {
        return new Hote.Options(ms, null, null);
    }

    private static final Hote.Options PAR_DEFAUT = Hote.Options.parDefaut();

    /** Le dossier doit être refusé au chargement, avec un message qui contient `attendu`. */
    private static void refuse(String id, String quoi, Path d, Hote.Options options, String attendu) {
        try {
            Hote.charger(d, options);
            ligne(false, id, groupe, quoi + " : CHARGE, alors que le refus \"" + attendu + "\" est attendu");
        } catch (Hote.Refuse e) {
            ligne(e.getMessage().contains(attendu), id, groupe, quoi + " : REFUSE au chargement : " + e.getMessage());
        }
    }

    /** Le dossier doit être refusé au chargement, avec exactement ce message (la raison, numéro de ligne compris). */
    private static void refuseEnTout(String id, String quoi, Path d, Hote.Options options, String message) {
        try {
            Hote.charger(d, options);
            ligne(false, id, groupe, quoi + " : CHARGE, alors que le refus \"" + message + "\" est attendu");
        } catch (Hote.Refuse e) {
            boolean ok = e.getMessage().equals(message);
            ligne(ok, id, groupe, quoi + " : REFUSE au chargement : " + e.getMessage() + (ok ? ""
                    : " ; attendu exactement : " + message));
        }
    }

    /** Le dossier doit être accepté (un témoin) ; rend l'hôte, ou null. */
    private static Hote accepte(String id, String quoi, Path d, Hote.Options options) {
        try {
            Hote h = Hote.charger(d, options);
            ligne(true, id, groupe, quoi + " : CHARGE (" + h.routes().size() + " route(s))");
            return h;
        } catch (Hote.Refuse e) {
            ligne(false, id, groupe, quoi + " : REFUSE, alors qu'il doit etre charge : " + e.getMessage());
            return null;
        }
    }

    private static Hote auBanc(String id, String quoi, Path d, Hote.Options options) {
        try {
            return Hote.chargerPourLeBanc(d, options);
        } catch (Hote.Refuse e) {
            ligne(false, id, groupe, quoi + " : REFUSE pour le banc, alors qu'il doit etre charge : " + e.getMessage());
            return null;
        }
    }

    /**
     * Le module d'une lecture avec une ligne `badge` écrite ici, d'un mot de passe de `min` à 200 caractères : le
     * compilateur n'en écrit plus sous 15, un manifeste d'avant peut en porter. `null` s'il est refusé.
     */
    private static Hote avecUnBadge(String id, int min) throws IOException {
        Mod m = lecture();
        m.lignesEnPlus.add(2, "badge\tUser\tid\temail\tpassword\tText<" + min + "..200>\t43200000\t900000\t20\t60000\t"
                + "dv_app_badge");
        byte[] o = m.octets();
        return accepte(id, "un manifeste dont le badge admet un mot de passe de " + min + " caracteres", dossier(id, o,
                m.manifeste(o).replace("format\t1\n", "format\t2\n"), m.schema), PAR_DEFAUT);
    }

    /**
     * Sans base : un mot de passe admis va jusqu'à « la base n'est pas ouverte », un refus de forme s'arrête avant.
     */
    private static void compteCourt() throws IOException {
        List<String> fautes = new ArrayList<>();
        for (int min : new int[] {1, 12, 20}) {
            Hote h = avecUnBadge("BD87", min);
            if (h == null) {
                return;
            }
            int plancher = Math.max(15, min);
            for (int n : new int[] {1, 11, 12, 14, 15, 19, 20, 200, 201}) {
                for (String c : new String[] {"a", "\u00e9", "\uD83D\uDE00"}) {
                    byte[] adresse = "a@b.c".getBytes(StandardCharsets.UTF_8);
                    byte[] mdp = c.repeat(n).getBytes(StandardCharsets.UTF_8);
                    String cree = h.creerUnCompte(adresse, mdp).genre();
                    if (!cree.equals(n >= plancher && n <= 200 ? "base" : "refusee")) {
                        fautes.add("compte, manifeste a " + min + ", " + n + " caracteres : " + cree);
                    }
                }
            }
            for (int n : new int[] {min - 1, min}) {
                String ouvre = h.connecter("a@b.c".getBytes(StandardCharsets.UTF_8), "a".repeat(n).getBytes(
                        StandardCharsets.UTF_8)).genre();
                if (!ouvre.equals(n >= min ? "base" : "refusee")) {
                    fautes.add("connexion, manifeste a " + min + ", " + n + " caracteres : " + ouvre);
                }
            }
        }
        ligne(fautes.isEmpty(), "BD87", groupe, "aucun compte sous 15 caracteres, que le manifeste dise 1, 12 ou"
                + " 20 (la plus haute des deux bornes) ; la connexion garde la borne du manifeste ; fautes : " + fautes);
    }

    /**
     * EC71 : la question posée après coup, sans base : une connexion d'essai (java.lang.reflect.Proxy) rend tour à
     * tour chaque réponse de PostgreSQL, et ce qui n'en est pas une ; puis la ligne du journal de chacune. Ce que la
     * vraie base répond, et le chemin de la reconnexion, sont joués par JE30 (hote\\base).
     */
    private static void apresCoup() {
        Object[][] cas = {{"committed", Base.APRES_COUP_VALIDEE}, {"aborted", Base.APRES_COUP_ANNULEE},
            {"in progress", Base.APRES_COUP_EN_COURS}, {null, Base.APRES_COUP_TROP_VIEILLE},
            {"COMMITTED", Base.APRES_COUP_SANS_REPONSE}, {"", Base.APRES_COUP_SANS_REPONSE},
            {Boolean.FALSE, Base.APRES_COUP_SANS_REPONSE}};
        List<String> fautes = new ArrayList<>();
        for (Object[] c : cas) {
            List<String> appels = new ArrayList<>();
            try {
                String dit = Base.demanderLIssue(connexionQuiDit(c[0], appels), "742", "17",
                        (int) Base.TEMPS_DE_LA_QUESTION);
                if (!c[1].equals(dit) || !appels.equals(List.of("setNetworkTimeout " + Base.TEMPS_DE_LA_QUESTION, "prepareStatement "
                        + Base.SQL_D_UNE_ISSUE, "setString 1 742", "executeQuery"))) {
                    fautes.add(c[0] + " : " + dit + " " + appels);
                }
            } catch (java.sql.SQLException e) {
                fautes.add(c[0] + " : " + e);
            }
        }
        java.util.UUID qui = java.util.UUID.fromString("22222222-2222-2222-2222-222222222222");
        java.util.UUID cle = java.util.UUID.fromString("33333333-3333-4333-8333-333333333333");
        Hote.Doute d = new Hote.Doute("POST /notes", qui, cle, "742", "17");
        String debut = "ecriture POST /notes identite " + qui + " cle ";
        String[][] lignes = {{Base.APRES_COUP_VALIDEE, ""}, {Base.APRES_COUP_ANNULEE, ""}, {Base.APRES_COUP_EN_COURS, "?"},
            {Base.APRES_COUP_TROP_VIEILLE, "?"}, {Base.APRES_COUP_SANS_REPONSE, "?"}, {Hote.SANS_RECONNEXION, "?"}};
        for (String[] l : lignes) {
            if (!d.ligne(l[0]).equals(debut + l[1] + cle + " apres coup : " + l[0]) || l[0].startsWith("inconnue") == l[1].isEmpty()) {
                fautes.add(d.ligne(l[0]));
            }
        }
        ligne(fautes.isEmpty() && d.toString().equals("Doute[]"), "EC71", groupe, "sans base : la question posee"
                + " apres coup, " + cas.length + " reponses d'une connexion d'essai (validee, annulee, en cours, numero trop vieux,"
                + " une inconnue, vide, aucune ligne), et la ligne du journal de chacune : la cle marquee `?` tant que le doute"
                + " reste ; fautes : " + fautes);
    }

    /** Une connexion d'essai qui ne sait que répondre `dit` (null : NULL ; false : aucune ligne) à une requête. */
    private static java.sql.Connection connexionQuiDit(Object dit, List<String> appels) {
        ClassLoader ici = EssaisHote.class.getClassLoader();
        java.sql.ResultSet r = (java.sql.ResultSet) java.lang.reflect.Proxy.newProxyInstance(ici, new Class<?>[] {
            java.sql.ResultSet.class}, (x, m, a) -> m.getName().equals("next") ? (Object) !Boolean.FALSE.equals(dit)
                : m.getName().equals("getString") ? a[0].equals(2) ? "17" : dit : null);
        java.sql.PreparedStatement p = (java.sql.PreparedStatement) java.lang.reflect.Proxy.newProxyInstance(ici, new Class<?>[] {
            java.sql.PreparedStatement.class}, (x, m, a) -> {
                if (m.getName().equals("close")) {
                    return null;
                }
                appels.add(m.getName() + (a == null ? "" : " " + a[0] + " " + a[1]));
                return m.getName().equals("executeQuery") ? r : null;
            });
        return (java.sql.Connection) java.lang.reflect.Proxy.newProxyInstance(ici, new Class<?>[] {java.sql.Connection.class},
                (x, m, a) -> {
                    appels.add(m.getName() + " " + a[a.length - 1]);
                    return m.getName().equals("prepareStatement") ? p : null;
                });
    }

    /** Un appel qui doit donner cette issue, un détail qui contient `attendu` (s'il est donné), et `plus`. */
    private static Hote.Issue appel(String id, Hote h, String route, List<Hote.Valeur> arguments, String genre,
            String attendu, Predicate<Hote.Issue> plus, String note) {
        if (h == null) {
            ligne(false, id, groupe, route + " : module non charge, appel non joue");
            return null;
        }
        Hote.Issue i = h.appeler(route, arguments);
        List<String> montres = new ArrayList<>();
        for (Hote.Valeur v : arguments) {
            montres.add(v.montrer());
        }
        boolean ok = i.genre().equals(genre) && (attendu == null || (i.detail() != null && i.detail().contains(attendu)))
                && (plus == null || plus.test(i));
        ligne(ok, id, groupe, route + "(" + String.join(", ", montres) + ") : " + i.dire() + " (en " + i.millisecondes()
                + " ms)" + (note == null ? "" : " ; " + note));
        return i;
    }

    private static List<Hote.Valeur> rien() {
        return List.of();
    }

    private static List<Hote.Valeur> n(long v) {
        return List.of(Hote.Valeur.n(v));
    }

    private static List<Hote.Valeur> t(byte[] o) {
        return List.of(Hote.Valeur.t(o));
    }

    private static byte[] a(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static void fautifs(Path racine, Path modules) throws IOException {
        // Le module de base, accepté, et ses appels : chacun doit être arrêté ou refusé avec la bonne issue.
        Mod b = base();
        byte[] bo = b.octets();
        String bm = b.manifeste(bo);
        long court = 250;
        Hote h = accepte("F01", "module fautif de base (douze fonctions, hote.refuser, une page, reserver), temps maximal "
                + court + " ms", dossier("F01", bo, bm), temps(court));
        long limite = court + Hote.GRACE;
        appel("F02", h, "GET /un", rien(), "rend", null, i -> Arrays.equals(i.valeurs(), new long[] {1}), null);
        appel("F03", h, "GET /boucle", rien(), "temps", "le fil a fini", i -> i.millisecondes() <= limite
                && h.malade() == null, "boucle sans fin par br : arretee, au plus " + limite + " ms attendu");
        appel("F04", h, "GET /boucle-si", rien(), "temps", "le fil a fini", i -> i.millisecondes() <= limite
                && h.malade() == null, "boucle sans fin par br_if : arretee");
        appel("F05", h, "GET /un", rien(), "rend", null, i -> h.malade() == null, "apres deux boucles arretees, l'hote"
                + " reste sain");
        appel("F06", h, "GET /refuse", rien(), "refus", null, i -> i.motif() == 7, "hote.refuser(7), l'appel s'arrete");
        appel("F07", h, "GET /piege", rien(), "piege", "TrapException", null, null);
        appel("F08", h, "GET /bool-deux", rien(), "hote", "Bool ni 0 ni 1 : la route rend 2", null, null);
        appel("F09", h, "GET /grand", rien(), "hote", "hors des bornes : 11 n'est pas un Int<0..10>", null, null);
        appel("F10", h, "GET /zone-dehors", rien(), "hote", "zone hors de la memoire : le texte rendu est la zone [65530",
                null, null);
        appel("F11", h, "GET /miroir", t(a("abc")), "rend", null, i -> Arrays.equals(i.octets(), a("abc")), null);
        appel("F12", h, "GET /miroir", t(a("abcd")), "hote", "un texte rendu de 4 caractere(s) n'est pas un Text<0..3>",
                null, null);
        appel("F13", h, "GET /miroir", t(new byte[] {(byte) 0xFF}), "hote", "pas de l'UTF-8 bien forme", null, null);
        appel("F14", h, "GET /miroir", t(new byte[] {0x61, 0x00}), "hote", "contient le caractere NUL", null, null);
        appel("F15", h, "GET /oui", n(1), "rend", null, i -> Arrays.equals(i.valeurs(), new long[] {1}), null);
        appel("F16", h, "GET /oui", n(2), "hote", "Bool ni 0 ni 1 : la route rend 2", null, "le module n'a pas de sas");
        appel("F17", h, "GET /oui", n(0x1_0000_0001L), "avant", "n'est pas un i32 sous sa forme canonique", null, null);
        appel("F18", h, "GET /un", n(5), "avant", "a 0 parametre(s) ; l'appel donne 1 argument(s)", null, null);
        appel("F19", h, "GET /miroir", n(5), "avant", "doit etre un texte", null, null);
        appel("F20", h, "GET /inconnue", rien(), "avant", "aucune route", null, null);
        Hote.Issue premier = appel("F21", h, "GET /compteur", rien(), "rend", null,
                i -> Arrays.equals(i.valeurs(), new long[] {1}), "premier appel");
        appel("F22", h, "GET /compteur", rien(), "rend", null, i -> premier != null && Arrays.equals(i.valeurs(),
                new long[] {1}), "second appel : 1 encore, une instance neuve par appel");

        Mod menteur = base();
        menteur.fonctions.set(RESERVER, new Fn("reserver", 2, L0, o(0x41, s(65535), 0x0B), null, null));
        Hote hm = accepte("F23", "reserver menteur : rend 65535 quoi qu'on lui demande", dossier("F23", menteur),
                PAR_DEFAUT);
        appel("F24", hm, "GET /miroir", t(a("ab")), "hote", "zone hors de la memoire : reserver rend 65535 pour 2"
                + " octet(s), la memoire en a 65536", null, null);

        // Imports et exports, le manifeste d'origine (empreinte du module mise à jour), puis un manifeste qui les déclare.
        Mod imp = petit();
        imp.types.add(new Ty("i32", "-"));
        imp.types.add(new Ty("i32", "i32"));
        imp.imports.add(new Imp("hote", "refuser", 0, 1, null));
        imp.imports.add(new Imp("hote", "lire", 0, 2, null));
        byte[] io = imp.octets();
        String im = imp.manifeste(io);
        refuse("F25", "un import en trop (hote.lire), le manifeste d'origine", dossier("F25", io,
                im.replace("import\thote\tlire\tfonction\ti32\ti32\n", "")), PAR_DEFAUT,
                "import de module.wasm hors du manifeste : hote.lire : fonction (i32) -> (i32)");
        refuse("F26", "un import en trop, declare par le manifeste", dossier("F26", io, im), PAR_DEFAUT,
                "import inconnu de l'hote : hote.lire : fonction (i32) -> (i32)");
        Mod sig = petit();
        sig.types.add(new Ty("i64", "-"));
        sig.imports.add(new Imp("hote", "refuser", 0, 1, null));
        byte[] so = sig.octets();
        String sm = sig.manifeste(so);
        refuse("F27", "hote.refuser importe de type (i64) -> (), le manifeste dit (i32) -> ()", dossier("F27", so,
                sm.replace("import\thote\trefuser\tfonction\ti64\t-", "import\thote\trefuser\tfonction\ti32\t-")), PAR_DEFAUT,
                "import 1 different du manifeste : module.wasm a hote.refuser : fonction (i64) -> (), le manifeste dit"
                        + " hote.refuser : fonction (i32) -> ()");
        refuse("F28", "hote.refuser de type (i64) -> (), declare tel quel par le manifeste", dossier("F28", so, sm),
                PAR_DEFAUT, "import inconnu de l'hote : hote.refuser : fonction (i64) -> ()");
        Mod glo = petit();
        glo.imports.add(new Imp("hote", "g", 3, -1, new byte[] {0x7F, 0x01}));
        refuse("F29", "import d'une globale", dossier("F29", glo), PAR_DEFAUT,
                "import de module.wasm hors du manifeste : hote.g : globale");
        Mod exp = petit();
        exp.exportsEnPlus.add(new Exp("GET /un-bis", 0, 0));
        byte[] eo = exp.octets();
        String em = exp.manifeste(eo);
        refuse("F30", "un export en trop (GET /un-bis), le manifeste d'origine", dossier("F30", eo,
                em.replace("export\tGET /un-bis\tfonction\t-\ti64\n", "")), PAR_DEFAUT,
                "export de module.wasm hors du manifeste : GET /un-bis : fonction () -> (i64)");
        refuse("F31", "un export en trop, declare par le manifeste (sans route)", dossier("F31", eo, em), PAR_DEFAUT,
                "export inconnu de l'hote : GET /un-bis");
        Mod eg = petit();
        eg.globales.add(o(0x7E, 0x00, 0x42, s(0), 0x0B));
        eg.exportsEnPlus.add(new Exp("compteur", 3, 0));
        byte[] ego = eg.octets();
        String egm = eg.manifeste(ego);
        refuse("F32", "l'export d'une globale", dossier("F32", ego, egm), PAR_DEFAUT,
                "export de module.wasm hors du manifeste : compteur : globale 0");
        refuse("F33", "un manifeste qui declare l'export d'une globale", dossier("F33", ego, egm.replace("export\tGET /un\t"
                + "fonction\t-\ti64\n", "export\tGET /un\tfonction\t-\ti64\nexport\tcompteur\tglobale\n")), PAR_DEFAUT,
                "manifeste.txt, ligne 9 : `export <nom> fonction <parametres> <resultats>` ou `export <nom> memoire`"
                        + " attendu");
        Mod em2 = petit();
        em2.memoire = new long[] {1, 1};
        em2.exportsEnPlus.add(new Exp("memoire2", 2, 0));
        refuse("F34", "la memoire exportee sous un autre nom, declaree", dossier("F34", em2), PAR_DEFAUT,
                "export inconnu de l'hote : la memoire exportee sous le nom memoire2");

        // Les empreintes et le manifeste.
        Mod change = base();
        change.fonctions.set(6, new Fn("GET /grand", 0, L0, o(0x42, s(12), 0x0B), "-", "Int<0..10>"));
        refuse("F35", "le module change (GET /grand rend 12), le manifeste d'origine", dossier("F35", change.octets(), bm),
                PAR_DEFAUT, "empreinte de module.wasm differente du manifeste");
        refuse("F36", "manifeste modifie, incoherent : GET /un declaree Bool", dossier("F36", bo, bm.replace(
                "route\tGET /un\t-\tInt\tanonyme\n", "route\tGET /un\t-\tBool\tanonyme\n")), PAR_DEFAUT,
                "la route GET /un () -> Bool demande un export de type () -> (i32), le manifeste l'exporte de type () ->"
                        + " (i64)");
        String elargi = bm.replace("route\tGET /grand\t-\tInt<0..10>", "route\tGET /grand\t-\tInt<0..20>");
        Hote he = accepte("F37", "manifeste modifie, coherent : GET /grand annoncee Int<0..20> au lieu de Int<0..10>"
                + " (limite : le manifeste n'est pas signe)", dossier("F37", bo, elargi), PAR_DEFAUT);
        appel("F38", he, "GET /grand", rien(), "rend", null, i -> Arrays.equals(i.valeurs(), new long[] {11}),
                "l'hote croit le manifeste : 11 passe");
        refuse("F39", "le meme, avec l'empreinte du manifeste d'origine (--empreinte-du-manifeste)", dossier("F39", bo,
                elargi), new Hote.Options(Hote.TEMPS_PAR_DEFAUT, null, sha256(bm.getBytes(StandardCharsets.US_ASCII))),
                "empreinte de manifeste.txt differente de celle donnee");
        refuse("F40", "manifeste absent", dossier("F40", bo, null), PAR_DEFAUT, "manifeste.txt absent du dossier");
        refuse("F41", "une ligne apres fin", dossier("F41", bo, bm + "route\tGET /x\t-\tInt\n"), PAR_DEFAUT,
                "manifeste.txt, ligne " + (bm.split("\n").length + 1) + " : ligne apres `fin`");
        refuse("F42", "fins de ligne CRLF", dossier("F42", bo, bm.replace("\n", "\r\n")), PAR_DEFAUT,
                "retour chariot (CR)");
        Path bom = dossier("F43", bo, null);
        Files.write(bom.resolve("manifeste.txt"), concat(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF},
                bm.getBytes(StandardCharsets.US_ASCII)));
        refuse("F43", "manifeste precede d'une marque d'ordre d'octets", bom, PAR_DEFAUT, "(BOM)");
        // le format 2 est celui d'un module qui a un badge ; le format 3 reste inconnu.
        refuse("F44", "format 3", dossier("F44", bo, bm.replace("format\t1\n", "format\t3\n")), PAR_DEFAUT,
                "manifeste.txt, ligne 2 : format 3 inconnu de l'hote");
        refuse("F45", "premiere ligne qui n'est pas le marqueur", dossier("F45", bo, bm.replace(
                "# langage:genere manifeste.txt\n", "# manifeste ecrit a la main\n")), PAR_DEFAUT,
                "ce n'est pas le marqueur du compilateur");
        Path gros = dossier("F46", bo, null);
        Files.write(gros.resolve("manifeste.txt"), new byte[(int) Hote.OCTETS_DU_MANIFESTE + 1]);
        refuse("F46", "manifeste de 1 Mio et un octet", gros, PAR_DEFAUT, "plus que le plafond de l'hote (1048576 octets)");
        refuse("F47", "compilateur etape-2", dossier("F47", bo, bm.replace("compilateur\tetape-1", "compilateur\tetape-2")),
                PAR_DEFAUT, "manifeste.txt, ligne 3 : compilateur etape-2 inconnu de l'hote");
        // Le manifeste du module de base : la route GET /un est sa ligne 22 (7 lignes d'en-tete, l'import, 12 exports
        // de fonctions, l'export de la mémoire).
        refuse("F48", "un champ vide", dossier("F48", bo, bm.replace("route\tGET /un\t-\tInt", "route\tGET /un\t\tInt")),
                PAR_DEFAUT, "manifeste.txt, ligne 22 : champ vide");
        refuse("F49", "une route en double", dossier("F49", bo, bm.replace("route\tGET /un\t-\tInt\tanonyme\n",
                "route\tGET /un\t-\tInt\tanonyme\nroute\tGET /un\t-\tInt\tanonyme\n")), PAR_DEFAUT,
                "manifeste.txt, ligne 23 : route GET /un en double");
        refuse("F50", "une route sans export", dossier("F50", bo, bm.replace("fin\n",
                "route\tGET /fantome\t-\tInt\tanonyme\nfin\n")), PAR_DEFAUT, "la route GET /fantome n'est pas exportee");
        Mod sansReserver = base();
        sansReserver.fonctions.set(RESERVER, new Fn(null, 2, L0, base().fonctions.get(RESERVER).code(), null, null));
        refuse("F51", "une route recoit un texte, reserver n'est pas exportee", dossier("F51", sansReserver), PAR_DEFAUT,
                "une route recoit un texte, reserver et memoire doivent etre exportes");
        byte[] po = petit().octets();
        String pm = petit().manifeste(po);
        refuse("F52", "un parametre Text sans bornes", dossier("F52", po, pm.replace("route\tGET /un\t-\tInt",
                "route\tGET /un\tt:Text\tInt")), PAR_DEFAUT, "manifeste.txt, ligne 9 : parametre Text sans bornes");

        // Le binaire : sections, marqueur, troncature.
        Mod inconnue = petit();
        inconnue.sectionsEnPlus.add(new Sec(27, 27, new byte[] {0x00}));
        refuse("F53", "une section inconnue (27), apres le code", dossier("F53", inconnue), PAR_DEFAUT,
                "section 27 (inconnue) inattendue");
        Mod nommee = petit();
        nommee.sectionsEnPlus.add(new Sec(100, 0, o(nom("name"), new byte[] {0x00, 0x01, 0x00})));
        refuse("F54", "une section personnalisee \"name\", apres le code", dossier("F54", nommee), PAR_DEFAUT,
                "section personnalisee en trop dans module.wasm (\"name\")");
        Mod sansMarqueur = petit();
        sansMarqueur.marqueur = false;
        refuse("F55", "sans le marqueur du compilateur", dossier("F55", sansMarqueur), PAR_DEFAUT,
                "ne commence pas par l'en-tete WebAssembly suivi du marqueur");
        Mod deux = petit();
        deux.memoireBrute = o(u(2), 0x01, u(1), u(1), 0x01, u(1), u(1));
        deux.memoireDuManifeste = "1\t1";
        refuse("F56", "deux memoires", dossier("F56", deux), PAR_DEFAUT, "module.wasm declare 2 memoires");
        Mod table = petit();
        table.sectionsEnPlus.add(new Sec(4, 4, o(u(1), 0x70, 0x00, u(1))));
        refuse("F57", "une table (section 4)", dossier("F57", table), PAR_DEFAUT, "section 4 (tables) inattendue");
        Mod start = moduleAvecStart();
        refuse("F58", "une fonction start, qui boucle sans fin (section 8)", dossier("F58", start), PAR_DEFAUT,
                "section 8 (start) inattendue");
        Mod donnees = petit();
        donnees.memoire = new long[] {1, 1};
        donnees.sectionsEnPlus.add(new Sec(11, 11, o(u(1), 0x00, 0x41, s(0), 0x0B, u(2), 0x61, 0x62)));
        refuse("F59", "des donnees (section 11)", dossier("F59", donnees), PAR_DEFAUT, "section 11 (donnees) inattendue");
        Mod elements = petit();
        elements.sectionsEnPlus.add(new Sec(9, 9, o(u(0))));
        refuse("F60", "des elements (section 9)", dossier("F60", elements), PAR_DEFAUT, "section 9 (elements) inattendue");
        byte[] tronque = Arrays.copyOf(po, po.length - 5);
        refuseEnTout("F61", "module tronque de 5 octets, empreinte a jour", dossier("F61", tronque, pm.replace(sha256(po),
                sha256(tronque))), PAR_DEFAUT, "module.wasm tronque : la section 10 annonce 6 octet(s), il en reste 1");
        // Un octet seul après la dernière section : un en-tête de section incomplet. Une section entière en trop : W03,
        // W04 (hors de son ordre), F53, F54 (inconnue, personnalisée).
        byte[] enTrop = concat(po, new byte[] {0x00});
        refuseEnTout("F62", "un octet apres la derniere section, empreinte a jour", dossier("F62", enTrop,
                pm.replace(sha256(po), sha256(enTrop))), PAR_DEFAUT, "module.wasm tronque ou mal forme : la taille de la"
                + " section 0 manque (octet " + enTrop.length + ")");

        // La mémoire.
        Mod grow = petit();
        grow.memoire = new long[] {1, 1};
        grow.types.add(new Ty("-", "i32"));
        grow.fonctions.add(new Fn("GET /grandir", 1, L0, o(0x41, s(1), 0x40, 0x00, 0x0B), "-", "Bool"));
        refuseEnTout("F63", "memory.grow (une page de plus), seul ecart du module", dossier("F63", grow), PAR_DEFAUT,
                "module.wasm : instruction MEMORY_GROW dans la fonction GET /grandir (numero 1) ; l'hote n'admet que les"
                + " 35 instructions que le compilateur emet");
        Mod unADeux = petit();
        unADeux.memoire = new long[] {1, 2};
        unADeux.memoireDuManifeste = "1\t1";
        refuse("F64", "memoire de 1 a 2 pages, le manifeste dit 1", dossier("F64", unADeux), PAR_DEFAUT,
                "memoire de module.wasm : de 1 a 2 page(s) ; le manifeste dit 1 page(s)");
        Mod declare = petit();
        declare.memoire = new long[] {1, 2};
        refuse("F65", "memoire de 1 a 2 pages, declaree telle quelle", dossier("F65", declare), PAR_DEFAUT,
                "manifeste.txt, ligne 7 : memoire de 1 a 2 pages : le compilateur ecrit une memoire de taille fixe");
        Mod sansMax = petit();
        sansMax.memoireBrute = o(u(1), 0x00, u(1));
        sansMax.memoireDuManifeste = "1\t1";
        refuse("F66", "memoire sans maximum", dossier("F66", sansMax), PAR_DEFAUT,
                "limites de memoire de forme 0x00 (sans maximum)");
        Mod trop = petit();
        trop.memoire = new long[] {Hote.PAGES + 1, Hote.PAGES + 1};
        refuseEnTout("F67", "memoire de 257 pages, que le manifeste annonce : refusee par le MANIFESTE, avant le module",
                dossier("F67", trop), PAR_DEFAUT, "manifeste.txt, ligne 7 : memoire de 257 pages, plus que le plafond de"
                + " l'hote (256 pages, 16 Mio)");
        Mod tropCache = petit();
        tropCache.memoire = new long[] {Hote.PAGES + 1, Hote.PAGES + 1};
        tropCache.memoireDuManifeste = Hote.PAGES + "\t" + Hote.PAGES;
        refuseEnTout("F85", "memoire de 257 pages sous un manifeste de 256 : refusee par la lecture du binaire",
                dossier("F85", tropCache), PAR_DEFAUT, "module.wasm : memoire de 257 a 257 pages, plus que le plafond de"
                + " l'hote (256 pages, 16 Mio)");
        Mod plafond = petit();
        plafond.memoire = new long[] {Hote.PAGES, Hote.PAGES};
        Hote hp = accepte("F68", "memoire de 256 pages, le plafond", dossier("F68", plafond), PAR_DEFAUT);
        appel("F69", hp, "GET /un", rien(), "rend", null, null, "une instance de 256 pages par appel");
        Mod cachee = petit();
        cachee.memoire = new long[] {1, 1};
        cachee.memoireDuManifeste = "aucune";
        refuse("F70", "une memoire que le manifeste ne declare pas", dossier("F70", cachee), PAR_DEFAUT,
                "module.wasm a une memoire (de 1 a 1 pages), le manifeste dit `memoire aucune`");

        // Le code.
        Mod rec = petit();
        rec.fonctions.add(new Fn("GET /recursion", 0, L0, o(0x10, u(1), 0x0B), "-", "Int"));
        refuse("F71", "une recursion directe", dossier("F71", rec), PAR_DEFAUT,
                "recursion dans module.wasm : la fonction GET /recursion (numero 1) s'appelle elle-meme");
        Mod croisee = petit();
        croisee.fonctions.add(new Fn("GET /a", 0, L0, o(0x10, u(2), 0x0B), "-", "Int"));
        croisee.fonctions.add(new Fn("GET /b", 0, L0, o(0x10, u(1), 0x0B), "-", "Int"));
        refuse("F72", "une recursion croisee (GET /a appelle GET /b, qui appelle GET /a)", dossier("F72", croisee),
                PAR_DEFAUT, "est rappelee par la fonction GET /b (numero 2)");
        Mod mul = petit();
        mul.fonctions.add(new Fn("GET /mul", 0, L0, o(0x42, s(6), 0x42, s(7), 0x7E, 0x0B), "-", "Int"));
        refuse("F73", "une instruction que le compilateur n'emet pas (i64.mul)", dossier("F73", mul), PAR_DEFAUT,
                "instruction I64_MUL dans la fonction GET /mul");
        Mod sauts = petit();
        sauts.fonctions.add(new Fn("GET /sauts", 0, L0, o(0x03, 0x40, 0x41, s(0), 0x0E, u(0), u(0), 0x0B, 0x42, s(0),
                0x0B), "-", "Int"));
        refuse("F74", "une boucle par br_table", dossier("F74", sauts), PAR_DEFAUT, "instruction BR_TABLE");
        Mod flottant = petit();
        flottant.types.add(new Ty("f64", "-"));
        refuse("F75", "un type de fonction sur f64, jamais employe", dossier("F75", flottant), PAR_DEFAUT,
                "le type 1 emploie le genre 0x7C");
        Mod variable = petit();
        variable.fonctions.add(new Fn("GET /flottant", 0, o(u(1), u(1), 0x7D), o(0x42, s(0), 0x0B), "-", "Int"));
        refuse("F76", "une variable f32", dossier("F76", variable), PAR_DEFAUT,
                "une variable de genre");

        // Les fichiers.
        Path enorme = dossier("F77", null, pm);
        Files.write(enorme.resolve("module.wasm"), new byte[(int) Hote.OCTETS_DU_MODULE + 1]);
        refuseEnTout("F77", "module.wasm de 4 Mio et un octet", enorme, PAR_DEFAUT,
                "module.wasm : 4194305 octets, plus que le plafond de l'hote (4194304 octets)");
        Path repertoire = dossier("F78", null, pm);
        Files.createDirectories(repertoire.resolve("module.wasm"));
        refuse("F78", "module.wasm est un dossier", repertoire, PAR_DEFAUT, "module.wasm n'est pas un fichier ordinaire");
        refuse("F79", "module.wasm absent", dossier("F79", null, pm), PAR_DEFAUT, "module.wasm absent du dossier");
        Path schema = dossier("F80", po, pm);
        Files.write(schema.resolve("schema.sql"), a("-- schema\n"));
        refuse("F80", "schema.sql present, le manifeste dit aucun", schema, PAR_DEFAUT,
                "schema.sql est dans le dossier, le manifeste dit `aucun`");
        byte[] texteDuSchema = a("-- langage:genere schema.sql\nselect 1;\n");
        String avecSchema = pm.replace("empreinte\tschema.sql\taucun", "empreinte\tschema.sql\t" + sha256(texteDuSchema));
        refuse("F81", "le manifeste donne l'empreinte d'un schema, schema.sql absent", dossier("F81", po, avecSchema),
                PAR_DEFAUT, "schema.sql absent du dossier");
        Path autreSchema = dossier("F82", po, avecSchema);
        Files.write(autreSchema.resolve("schema.sql"), a("-- langage:genere schema.sql\nselect 2;\n"));
        refuse("F82", "schema.sql different", autreSchema, PAR_DEFAUT, "empreinte de schema.sql differente du manifeste");
        Path bonSchema = dossier("F83", po, avecSchema);
        Files.write(bonSchema.resolve("schema.sql"), texteDuSchema);
        accepte("F83", "schema.sql conforme a son empreinte", bonSchema, PAR_DEFAUT);
        refuse("F84", "le source d'un autre module (--source plus-un.lg pour suivant)", modules.resolve("suivant"),
                new Hote.Options(Hote.TEMPS_PAR_DEFAUT, racine.resolve("exemples").resolve("wasm").resolve("plus-un.lg"),
                        null), "empreinte du source differente du manifeste");

        // une lecture hors de la mémoire par le module est un piège du module, pas une erreur du moteur.
        Mod lit = petit();
        lit.memoire = new long[] {1, 1};
        lit.types.add(new Ty("-", "i32"));
        lit.fonctions.add(new Fn("GET /au-bout", 1, L0, o(0x41, s(Hote.PAGE), 0x2D, u(0), u(0), 0x0B), "-", "Bool"));
        lit.fonctions.add(new Fn("GET /moins-un", 1, L0, o(0x41, s(-1), 0x2D, u(0), u(0), 0x0B), "-", "Bool"));
        lit.fonctions.add(new Fn("GET /dernier", 1, L0, o(0x41, s(Hote.PAGE - 1), 0x2D, u(0), u(0), 0x0B), "-", "Bool"));
        Hote hl = accepte("F86", "un module qui lit sa memoire d'une page", dossier("F86", lit), PAR_DEFAUT);
        Predicate<Hote.Issue> horsMemoire = i -> i.detail() != null && i.detail().startsWith("WasmRuntimeException : "
                + Hote.HORS_DE_LA_MEMOIRE);
        appel("F87", hl, "GET /au-bout", rien(), "piege", null, horsMemoire, "lecture de l'octet 65536, juste apres la"
                + " memoire : piege du module (WasmRuntimeException d'Endive)");
        appel("F88", hl, "GET /moins-un", rien(), "piege", null, horsMemoire, "lecture a l'adresse -1 (4294967295)");
        appel("F89", hl, "GET /dernier", rien(), "rend", null, i -> Arrays.equals(i.valeurs(), new long[] {0}),
                "temoin : le dernier octet de la memoire se lit (0)");

        // le second contrôle des arguments (appelerLaFonction), joué seul, sans fauteDesArguments avant lui.
        Mod deuxTypes = petit();
        deuxTypes.types.add(new Ty("i32", "i32"));
        deuxTypes.fonctions.add(new Fn("GET /oui", 1, L0, o(0x20, u(0), 0x0B), "b:Bool", "Bool"));
        byte[] dto = deuxTypes.octets();
        String[] vus = new String[3];
        try (run.endive.runtime.Instance i = run.endive.runtime.Instance.builder(Hote.valider(dto)).build()) {
            vus[0] = second(() -> Hote.appelerLaFonction(i, "GET /un", 7));
            vus[1] = second(() -> Hote.appelerLaFonction(i, "GET /oui", 1L << 32));
            vus[2] = second(() -> Hote.appelerLaFonction(i, "GET /oui", 1));
        } catch (Hote.Refuse e) {
            Arrays.fill(vus, "module refuse par Endive : " + e.getMessage());
        }
        String a90 = "avant : GET /un est de type () -> (i64) ; l'appel donne 1 argument(s)";
        ligne(a90.equals(vus[0]), "F90", groupe, "appelerLaFonction(GET /un, 7), une route sans parametre : " + vus[0]
                + " (attendu : " + a90 + ")");
        String a91 = "avant : l'argument 1, 4294967296, n'est pas un i32 sous sa forme canonique (de -2147483648 a"
                + " 2147483647)";
        ligne(a91.equals(vus[1]), "F91", groupe, "appelerLaFonction(GET /oui, 2^32), un i32 hors de sa forme : " + vus[1]
                + " (attendu : " + a91 + ")");
        ligne("rend [1]".equals(vus[2]), "F92", groupe, "appelerLaFonction(GET /oui, 1), temoin : " + vus[2]);
    }

    private interface Appel {
        long[] faire();
    }

    /** L'issue d'un appel direct de Hote.appelerLaFonction : `rend [...]`, ou le genre et le détail de classer. */
    private static String second(Appel a) {
        try {
            return "rend " + Arrays.toString(a.faire());
        } catch (RuntimeException e) {
            Hote.Issue i = Hote.classer(e);
            return i.genre() + " : " + i.detail();
        }
    }

    // ------------------------------------------------------------------ M : le manifeste, ligne par ligne

    /**
     * Le manifeste de départ est celui du petit module : marqueur (ligne 1), format (2), compilateur (3), trois
     * empreintes (4 à 6), mémoire (7), un export (8), une route (9), fin (10).
     */
    private static void manifestes() throws IOException {
        groupe = "manifeste";
        byte[] po = petit().octets();
        String pm = petit().manifeste(po);
        String m = "memoire\taucune\n";
        String e = "export\tGET /un\tfonction\t-\ti64\n";
        String r = "route\tGET /un\t-\tInt\tanonyme\n";
        String l = "manifeste.txt, ligne ";
        Object[][] cas = {
            {"format 3", pm.replace("format\t1\n", "format\t3\n"), l + "2 : format 3 inconnu de l'hote : il ne lit que les"
                    + " formats 1 et 2 (le 2 avec un badge)"},
            {"compilateur etape-2", pm.replace("compilateur\tetape-1", "compilateur\tetape-2"), l + "3 : compilateur"
                    + " etape-2 inconnu de l'hote : il ne connait que les modules de etape-1"},
            {"empreinte du module en majuscules", pm.replace(sha256(po), sha256(po).toUpperCase(java.util.Locale.ROOT)),
                l + "5 : empreinte de module.wasm mal ecrite : 64 chiffres hexadecimaux en minuscules attendus"},
            {"pages 01 et 01", pm.replace(m, "memoire\t01\t01\n"), l + "7 : pages de memoire mal ecrites : 01 et 01"},
            {"pages 0 et 0", pm.replace(m, "memoire\t0\t0\n"), l + "7 : pages de memoire mal ecrites : 0 et 0"},
            {"pages +1 et +1", pm.replace(m, "memoire\t+1\t+1\n"), l + "7 : pages de memoire mal ecrites : +1 et +1"},
            {"pages -1 et -1", pm.replace(m, "memoire\t-1\t-1\n"), l + "7 : pages de memoire mal ecrites : -1 et -1"},
            {"pages 1000 et 1000", pm.replace(m, "memoire\t1000\t1000\n"), l + "7 : pages de memoire mal ecrites : 1000"
                    + " et 1000"},
            {"memoire de 1 a 2 pages", pm.replace(m, "memoire\t1\t2\n"), l + "7 : memoire de 1 a 2 pages : le"
                    + " compilateur ecrit une memoire de taille fixe, minimum et maximum egaux"},
            {"memoire de 257 pages", pm.replace(m, "memoire\t257\t257\n"), l + "7 : memoire de 257 pages, plus que le"
                    + " plafond de l'hote (256 pages, 16 Mio)"},
            {"memoire d'un seul champ", pm.replace(m, "memoire\t1\n"), l + "7 : `memoire aucune` ou `memoire <pages>"
                    + " <pages>` attendu"},
            {"memoire avec une espace", pm.replace(m, "memoire\t1 \t1\n"), l + "7 : pages de memoire mal ecrites : 1  et"
                    + " 1"},
            {"deux lignes memoire", pm.replace(m, m + m), l + "8 : ligne inattendue (memoire?aucune) : `import`,"
                    + " `export`, `route`, `requete`, `lecture`, `page`, `filtre`, `ecriture`, `badge`, `role` ou `fin` attendu, dans cet"
                    + " ordre"},
            {"import d'une memoire", pm.replace(m, m + "import\thote\tm\tmemoire\t-\t-\n"), l + "8 : import de genre"
                    + " memoire : le compilateur n'importe que des fonctions"},
            {"export d'une globale", pm.replace(e, "export\tGET /un\tglobale\n"), l + "8 : `export <nom> fonction"
                    + " <parametres> <resultats>` ou `export <nom> memoire` attendu"},
            {"route PUT", pm.replace(r, "route\tPUT /un\t-\tInt\tanonyme\n"), l + "9 : route PUT /un : le compilateur n'ecrit"
                    + " que des routes GET, POST, PATCH et DELETE"},
            {"route en double", pm.replace(r, r + r), l + "10 : route GET /un en double"},
            {"ligne inattendue avant fin", pm.replace("fin\n", "bonjour\nfin\n"), l + "10 : ligne inattendue (bonjour) :"
                    + " `import`, `export`, `route`, `requete`, `lecture`, `page`, `filtre`, `ecriture`, `badge`, `role` ou `fin` attendu,"
                    + " dans cet ordre"},
            {"ligne vide avant fin", pm.replace("fin\n", "\nfin\n"), l + "10 : ligne inattendue () : `import`, `export`,"
                    + " `route`, `requete`, `lecture`, `page`, `filtre`, `ecriture`, `badge`, `role` ou `fin` attendu, dans cet ordre"},
            {"export apres route", pm.replace("fin\n", "export\tmemoire\tmemoire\nfin\n"), l + "10 : ligne inattendue"
                    + " (export?memoire?memoire) : `import`, `export`, `route`, `requete`, `lecture`, `page`, `filtre`, `ecriture`, `badge`,"
                    + " `role` ou `fin` attendu, dans cet ordre"},
            {"ligne apres fin", pm + r, l + "11 : ligne apres `fin`"},
            {"fin sans fin de ligne", pm.substring(0, pm.length() - 1), "manifeste.txt ne finit pas par une fin de ligne"},
            {"bornes 01..5", pm.replace(r, "route\tGET /un\t-\tInt<01..5>\tanonyme\n"), l + "9 : bornes mal ecrites (Int<01..5>)"},
            {"bornes -0..5", pm.replace(r, "route\tGET /un\t-\tInt<-0..5>\tanonyme\n"), l + "9 : bornes mal ecrites (Int<-0..5>)"},
            {"bornes inversees 5..1", pm.replace(r, "route\tGET /un\t-\tInt<5..1>\tanonyme\n"), l + "9 : bornes mal ecrites"
                    + " (Int<5..1>)"},
            {"bornes +1..5", pm.replace(r, "route\tGET /un\t-\tInt<+1..5>\tanonyme\n"), l + "9 : type inconnu (Int<+1..5>) : Int,"
                    + " Int<a..b>, Bool, Text ou Text<a..b>, ou List<Table> en resultat"},
            {"bornes avec une espace", pm.replace(r, "route\tGET /un\t-\tInt<0.. 5>\tanonyme\n"), l + "9 : type inconnu"
                    + " (Int<0.. 5>) : Int, Int<a..b>, Bool, Text ou Text<a..b>, ou List<Table> en resultat"},
            {"bornes en hexadecimal", pm.replace(r, "route\tGET /un\t-\tInt<0..0x10>\tanonyme\n"), l + "9 : type inconnu"
                    + " (Int<0..0x10>) : Int, Int<a..b>, Bool, Text ou Text<a..b>, ou List<Table> en resultat"},
            {"une borne de 20 chiffres", pm.replace(r, "route\tGET /un\t-\tInt<0..10000000000000000000>\tanonyme\n"), l + "9 :"
                    + " type inconnu (Int<0..10000000000000000000>) : Int, Int<a..b>, Bool, Text ou Text<a..b>, ou"
                    + " List<Table> en resultat"},
            {"une borne de 19 chiffres hors des 64 bits", pm.replace(r, "route\tGET /un\t-\tInt<0..9999999999999999999>\tanonyme\n"),
                l + "9 : bornes hors des 64 bits (Int<0..9999999999999999999>)"},
            {"un Text de bornes negatives", pm.replace(r, "route\tGET /un\t-\tText<-1..5>\tanonyme\n"), l + "9 : bornes mal"
                    + " ecrites (Text<-1..5>)"},
            {"Bool<0..1>", pm.replace(r, "route\tGET /un\t-\tBool<0..1>\tanonyme\n"), l + "9 : type inconnu (Bool<0..1>) : Int,"
                    + " Int<a..b>, Bool, Text ou Text<a..b>, ou List<Table> en resultat"},
            {"int en minuscules", pm.replace(r, "route\tGET /un\t-\tint\tanonyme\n"), l + "9 : type inconnu (int) : Int,"
                    + " Int<a..b>, Bool, Text ou Text<a..b>, ou List<Table> en resultat"},
            {"parametres N et n", pm.replace(r, "route\tGET /un\tn:Int,N:Int\tInt\tanonyme\n"), l + "9 : parametre N en double"},
            {"un nom de parametre de 64 lettres", pm.replace(r, "route\tGET /un\t" + "a".repeat(64) + ":Int\tInt\tanonyme\n"),
                l + "9 : parametre mal ecrit (" + "a".repeat(60) + "...) : nom:Type attendu"},
            // le format 2 exige la ligne `badge`, et le format 1 la refuse.
            {"format 2 sans ligne badge", pm.replace("format\t1\n", "format\t2\n"), l + "10 : manifeste au format 2 sans"
                    + " ligne `badge` a sa place (fin) : le compilateur n'ecrit le format 2 que pour un source qui a un bloc"
                    + " badge"},
            {"ligne badge au format 1", pm.replace("fin\n", "badge\tUser\tid\temail\tpassword\tText<12..200>\t43200000"
                    + "\t900000\t5\t60000\tapp_badge\nfin\n"), l + "10 : ligne `badge` dans un manifeste au format 1 : le"
                    + " compilateur ecrit le format 2 pour un source qui a un bloc badge"},
        };
        for (int k = 0; k < cas.length; k++) {
            String id = String.format("M%02d", k + 1);
            refuseEnTout(id, "manifeste : " + cas[k][0], dossier(id, po, (String) cas[k][1]), PAR_DEFAUT,
                    (String) cas[k][2]);
        }
        int n = cas.length;
        accepte(String.format("M%02d", n + 1), "manifeste : 256 pages, le plafond", dossier(String.format("M%02d", n + 1),
                memoireDe(Hote.PAGES)), PAR_DEFAUT);
        accepte(String.format("M%02d", n + 2), "manifeste : Int<-9223372036854775808..9223372036854775807>",
                dossier(String.format("M%02d", n + 2), po, pm.replace(r,
                        "route\tGET /un\t-\tInt<-9223372036854775808..9223372036854775807>\tanonyme\n")), PAR_DEFAUT);
        groupe = "fautif";
    }


    /** La zone de la lecture de Note, comme le compilateur l'écrit : 100 lignes de 49 octets plus leurs textes. */
    private static final long ZONE_DE_NOTE = 8_084_900;

    /** La ligne `requete` de la lecture de Note, comme le compilateur l'écrit pour exemples\base\notes-lecture.lg. */
    private static final String REQUETE_DE_NOTE = "requete\tNote.all\tNote\t100\t49\tid:Id,author:Ref<User>,"
            + "title:Text<1..200>,body:Text<0..20000>,public:Bool\tSELECT \"id\", \"author\", \"title\", \"body\","
            + " \"public\" FROM \"public\".\"Note\" ORDER BY \"id\"";

    /**
     * Le module d'une lecture, écrit ici à la main comme le compilateur l'écrit pour `GET /notes` : l'import
     * hote.Note.all, 124 pages, la route qui lit la zone [0, 8084900), arrête sans motif au-delà de 100 lignes, et rend
     * (0, nombre) ; le manifeste porte ses lignes `requete`, `lecture` et `role`, et un schema.sql d'essai.
     */
    private static Mod lecture() {
        Mod m = new Mod();
        m.types.add(new Ty("i32,i32", "i32"));
        m.types.add(new Ty("-", "i32,i32"));
        m.imports.add(new Imp("hote", "Note.all", 0, 0, null));
        m.fonctions.add(new Fn("GET /notes", 1, o(0x01, 0x01, 0x7F), o(0x41, s(0), 0x41, s(ZONE_DE_NOTE), 0x10, u(0),
                0x21, u(0), 0x20, u(0), 0x41, s(100), 0x4B, 0x04, 0x40, 0x00, 0x0B, 0x41, s(0), 0x20, u(0), 0x0B), "-",
                "List<Note>"));
        m.memoire = new long[] {124, 124};
        m.exporterLaMemoire = true;
        m.schema = "-- schema d'essai des lectures (EssaisHote, Y)\n".getBytes(StandardCharsets.US_ASCII);
        m.lignesEnPlus.add(REQUETE_DE_NOTE);
        m.lignesEnPlus.add("lecture\tGET /notes\tNote.all\tconnecte");
        m.lignesEnPlus.add("role\tdv_app");
        m.connectees.add("GET /notes");
        return m;
    }

    /**
     * Y : ce que l'hôte admet d'un module qui lit la base, sans base (la lettre L est déjà celle de cas du banc) : le
     * manifeste lu et confronté (les imports de lecture comparés aux requêtes avant tout chargement, le texte de
     * chaque requête refait par l'hôte), puis les appels qu'il refuse sans base, et la disposition des lignes qu'il
     * écrit dans la mémoire.
     */
    private static void lectures() throws IOException {
        groupe = "lecture";
        Mod l = lecture();
        byte[] lo = l.octets();
        String lm = l.manifeste(lo);
        Path d = dossier("Y01", l);
        Hote h = accepte("Y01", "le module d'une lecture (hote.Note.all, sa requete, sa lecture, son role)", d, PAR_DEFAUT);
        String rq = REQUETE_DE_NOTE + "\n";
        String lc = "lecture\tGET /notes\tNote.all\tconnecte\n";
        String ro = "role\tdv_app\n";
        String sel = "SELECT \"id\", \"author\", \"title\", \"body\", \"public\" FROM \"public\".\"Note\" ORDER BY \"id\"";
        String li = "manifeste.txt, ligne ";
        Object[][] cas = {
            {"Y02", "l'import hote.Note.all sans sa requete", lm.replace(rq, ""), "import inconnu de l'hote :"
                    + " hote.Note.all : fonction (i32, i32) -> (i32) ; l'hote ne fournit que hote.refuser"},
            {"Y03", "une requete sans son import (Share.all)", lm.replace(rq, rq + rq.replace("Note", "Share")),
                "les imports de lecture (Note.all) ne sont pas les requetes du manifeste, une par import, dans leur ordre"
                    + " (Note.all, Share.all)"},
            {"Y04", "la requete avec un WHERE", lm.replace(sel, sel.replace(" ORDER BY", " WHERE true ORDER BY")), li
                    + "12 : le texte de la requete Note.all n'est pas celui que l'hote refait depuis sa table et ses colonnes"},
            {"Y04b", "la requete sans ORDER BY (le texte de l'etape 4)", lm.replace(sel, sel.replace(" ORDER BY \"id\"",
                    "")), li + "12 : le texte de la requete Note.all n'est pas celui que l'hote refait depuis sa table et ses"
                    + " colonnes"},
            {"Y04c", "la requete dans l'ordre d'une autre colonne (title)", lm.replace(sel, sel.replace("ORDER BY \"id\"",
                    "ORDER BY \"title\"")), li + "12 : le texte de la requete Note.all n'est pas celui que l'hote refait"},
            {"Y05", "la requete qui lit aussi une colonne hors de la liste (password)", lm.replace("\"public\" FROM",
                    "\"public\", \"password\" FROM"), li + "12 : le texte de la requete Note.all n'est pas celui que"
                    + " l'hote refait"},
            {"Y06", "un plafond de 1000 lignes", lm.replace("\tNote\t100\t49\t", "\tNote\t1000\t49\t"), li + "12 :"
                    + " plafond de 1000 lignes pour Note.all : l'hote lit au plus 100 lignes par lecture"},
            {"Y07", "un bloc de 50 octets", lm.replace("\tNote\t100\t49\t", "\tNote\t100\t50\t"), li + "12 : bloc de 50"
                    + " octets pour Note.all : ses colonnes en font 49"},
            {"Y08", "deux colonnes Id", lm.replace("author:Ref<User>", "author:Id"), li + "12 : 2 colonne(s) Id : une"
                    + " table du compilateur en a exactement une (T013)"},
            {"Y09", "une colonne Secret", lm.replace("body:Text<0..20000>", "body:Secret"), li + "12 : type de colonne"
                    + " inconnu (Secret) : Id, Ref<Table>, Int, Int<a..b>, Bool, Text<a..b> ou Email"},
            {"Y10", "une colonne Text sans bornes", lm.replace("body:Text<0..20000>", "body:Text"), li + "12 : colonne"
                    + " Text sans bornes"},
            {"Y11", "l'import de lecture d'un autre type, (i32, i32, i32) -> (i32)", lm.replace("Note.all\tfonction\t"
                    + "i32,i32\ti32", "Note.all\tfonction\ti32,i32,i32\ti32"), "import inconnu de l'hote : hote.Note.all :"
                    + " fonction (i32, i32, i32) -> (i32)"},
            {"Y12", "un import de plus, hote.identite", lm.replace("import\thote\tNote.all", "import\thote\tidentite\t"
                    + "fonction\t-\ti32\nimport\thote\tNote.all"), "import inconnu de l'hote : hote.identite : fonction ()"
                    + " -> (i32)"},
            {"Y13", "la route qui lit, sans ligne lecture", lm.replace(lc, ""), "la route GET /notes () -> List<Note>"
                    + " rend des lignes, sans ligne lecture"},
            {"Y14", "la route rend List<Share>, sa lecture est celle de Note", lm.replace("\t-\tList<Note>",
                    "\t-\tList<Share>"), "la route GET /notes () -> List<Share> rend des lignes de Share, sa lecture est"
                    + " celle de Note"},
            {"Y15", "sans la ligne role", lm.replace(ro, ""), "des routes lisent une table, sans la ligne role"},
            {"Y16", "le role postgres", lm.replace(ro, "role\tpostgres\n"), li + "14 : role postgres : le compilateur"
                    + " n'ecrit qu'un identifiant du langage"},
            {"Y17", "le role pg_lecture", lm.replace(ro, "role\tpg_lecture\n"), li + "14 : role pg_lecture"},
            {"Y18", "une lecture ni connecte ni anonyme", lm.replace(lc, "lecture\tGET /notes\tNote.all\tautre\n"), li
                    + "13 : lecture de GET /notes : `connecte` ou `anonyme` attendu, autre trouve"},
            {"Y19", "une memoire d'une page", lm.replace("memoire\t124\t124", "memoire\t1\t1"), "la memoire de 1 page(s)"
                    + " ne tient pas les lignes de Note.all (8084900 octets au plus)"},
            {"Y20", "la route qui lit recoit un parametre", lm.replace("route\tGET /notes\t-", "route\tGET /notes\tn:Int")
                    .replace("export\tGET /notes\tfonction\t-", "export\tGET /notes\tfonction\ti64"), "lit une table et"
                    + " recoit des parametres sans ligne filtre : le compilateur ne l'ecrit pas"},
            {"Y21", "List<Note> en parametre", lm.replace("route\tGET /notes\t-", "route\tGET /notes\tl:List<Note>"),
                li + "11 : type inconnu (List<Note>) : Int, Int<a..b>, Bool, Text ou Text<a..b>"},
            {"Y22", "deux colonnes title et Title", lm.replace("body:Text<0..20000>", "Title:Text<0..20000>"), li + "12 :"
                    + " colonne Title en double"},
            {"Y23", "la requete nommee Note.tout", lm.replace("requete\tNote.all", "requete\tNote.tout"), li + "12 :"
                    + " requete Note.tout : le compilateur ne nomme la lecture de Note que Note.all"},
            {"Y24", "une ligne role sans requete (module sans lecture)", petit().manifeste(petit().octets())
                    .replace("fin\n", ro + "fin\n"), "une ligne role, et aucune route ne lit une table"},
        };
        for (Object[] c : cas) {
            String id = (String) c[0];
            boolean petit = id.equals("Y24");
            Path dd = dossier(id, petit ? petit().octets() : lo, (String) c[2], petit ? null : l.schema);
            refuse(id, (String) c[1], dd, PAR_DEFAUT, (String) c[3]);
        }

        // Les appels qu'il refuse sans base, et la ligne de commande.
        appel("Y25", h, "GET /notes", rien(), "avant", "la route GET /notes lit la base : l'hote minimal ne l'appelle"
                + " qu'avec une identite d'essai, dans le banc de l'etape 4", null, "appeler() (public) refuse une route"
                + " qui lit");
        Hote hb = auBanc("Y26", "le module de Y01", d, PAR_DEFAUT);
        if (h != null && hb != null) {
            Hote.Issue i = hb.appelerSousUneIdentiteDEssai("GET /notes", java.util.UUID.fromString(
                    "11111111-1111-1111-1111-111111111111"));
            ligne(i.genre().equals("avant") && i.detail().contains("aucune base n'est branchee"), "Y26", groupe,
                    "GET /notes sous une identite d'essai, sans base branchee (hote charge pour le banc) : " + i.dire());
            i = hb.appelerSousUneIdentiteDEssai("GET /notes", null);
            ligne(i.genre().equals("avant") && i.detail().contains("exige un utilisateur connecte"), "Y27", groupe,
                    "GET /notes (connected) sans identite : " + i.dire());
            i = h.appelerSousUneIdentiteDEssai("GET /notes", java.util.UUID.fromString(
                    "11111111-1111-1111-1111-111111111111"));
            ligne(i.genre().equals("avant") && Hote.HORS_DU_BANC.equals(i.detail()) && !h.chargePourLeBanc()
                    && hb.chargePourLeBanc(), "Y35", groupe, "GET /notes sous une identite d'essai, sur l'hote charge par"
                    + " Hote.charger (celui du serveur et de la ligne de commande) : " + i.dire());
            String refus;
            try {
                h.brancher(null);
                refus = "branche";
            } catch (Hote.Refuse e) {
                refus = e.getMessage();
            }
            ligne(refus.equals("aucune connexion donnee (null) : l'hote refuse de demarrer"), "Y28", groupe,
                    "brancher(null) : " + refus);
        } else {
            ligne(false, "Y26", groupe, "module non charge (Y01), appels non joues");
        }
        // la ligne route dit aussi `anonyme`, sinon les deux lignes se contredisent (CN10, CN11).
        Path anonyme = dossier("Y29", lo, lm.replace(lc, "lecture\tGET /notes\tNote.all\tanonyme\n").replace(
                "route\tGET /notes\t-\tList<Note>\tconnecte\n", "route\tGET /notes\t-\tList<Note>\tanonyme\n"), l.schema);
        Hote ha = accepte("Y29", "la meme lecture, sans connected (anonyme)", anonyme, PAR_DEFAUT);
        Hote hab = ha == null ? null : auBanc("Y30", "le module de Y29", anonyme, PAR_DEFAUT);
        if (hab != null) {
            Hote.Issue i = hab.appelerSousUneIdentiteDEssai("GET /notes", java.util.UUID.fromString(
                    "11111111-1111-1111-1111-111111111111"));
            ligne(i.genre().equals("avant") && i.detail().contains("n'a pas `connected` : elle se lit sans utilisateur"),
                    "Y30", groupe, "GET /notes (anonyme) avec une identite : " + i.dire());
        }
        try {
            Hote hp = Hote.charger(dossier("Y31", petit()), PAR_DEFAUT);
            String refus;
            try {
                hp.brancher(null);
                refus = "branche";
            } catch (Hote.Refuse e) {
                refus = e.getMessage();
            }
            // le message dit aussi l'écriture (un module qui écrit sans lire se branche : essais EC).
            ligne(refus.equals("ce module ne lit ni n'ecrit la base : il n'y a rien a brancher"), "Y31", groupe,
                    "brancher un module qui ne lit pas : " + refus);
        } catch (Hote.Refuse e) {
            ligne(false, "Y31", groupe, "petit module refuse : " + e.getMessage());
        }
        commande("Y32", 1, "refuse par l'hote avant l'appel : la route GET /notes lit la base", "appeler", d.toString(),
                "GET /notes");

        // la disposition des lignes dans la mémoire, octet pour octet, sans base.
        List<Hote.Colonne> colonnes = List.of(new Hote.Colonne("id", new Hote.TypeDeColonne('U', false, 0, 0, "Id")),
                new Hote.Colonne("n", new Hote.TypeDeColonne('I', false, Long.MIN_VALUE, Long.MAX_VALUE, "Int")),
                new Hote.Colonne("b", new Hote.TypeDeColonne('B', false, 0, 1, "Bool")),
                new Hote.Colonne("t", new Hote.TypeDeColonne('T', true, 0, 10, "Text<0..10>")));
        Hote.Requete q = new Hote.Requete("T.all", "T", 100, 33, colonnes, Hote.requeteDeLecture("T", colonnes));
        List<Object[]> lignes = new ArrayList<>();
        lignes.add(new Object[] {java.util.UUID.fromString("00112233-4455-6677-8899-aabbccddeeff"), 258L, true, "\u00e9"});
        lignes.add(new Object[] {java.util.UUID.fromString("ffeeddcc-bbaa-9988-7766-554433221100"), -1L, false, ""});
        byte[] vu = Hote.ecrireLesLignes(q, lignes, 1000);
        // Les textes commencent après les deux blocs : 1000 + 2 x 33 = 1066 (0x042A) pour "é" (2 octets), 1068 pour "".
        byte[] attendu = deHex("00112233445566778899aabbccddeeff" + "0201000000000000" + "01" + "2a040000" + "02000000"
                + "ffeeddccbbaa99887766554433221100" + "ffffffffffffffff" + "00" + "2c040000" + "00000000" + "c3a9");
        ligne(Arrays.equals(vu, attendu), "Y33", groupe, "deux lignes (id, n, b, t) ecrites a l'adresse 1000 : blocs de 33"
                + " octets (l'uuid dans l'ordre de son ecriture, l'Int petit-boutiste, le Bool en un octet, le texte en"
                + " debut et longueur : 1066 et 2, puis 1068 et 0), puis les textes : " + vu.length + " octets, attendus "
                + attendu.length + (Arrays.equals(vu, attendu) ? "" : " ; vus " + hexa(vu)));
        ligne(q.sql().equals("SELECT \"id\", \"n\", \"b\", \"t\" FROM \"public\".\"T\" ORDER BY \"id\""), "Y34", groupe, "le texte que"
                + " l'hote refait pour cette table : " + q.sql());
        groupe = "fautif";
    }

    private static String hexa(byte[] o) {
        StringBuilder sb = new StringBuilder();
        for (byte b : o) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ des octets à la main, section par section

    /** Les sections d'un module, après son marqueur : chacune entière (numéro, taille, contenu). */
    private static List<byte[]> sectionsDe(byte[] m) {
        List<byte[]> l = new ArrayList<>();
        int k = Hote.MARQUEUR.length;
        while (k < m.length) {
            int debut = k++;
            long v = 0;
            int d = 0;
            int b;
            do {
                b = m[k++] & 0xFF;
                v |= (long) (b & 0x7F) << d;
                d += 7;
            } while ((b & 0x80) != 0);
            k += (int) v;
            l.add(Arrays.copyOfRange(m, debut, k));
        }
        return l;
    }

    private static byte[] assembler(List<byte[]> sections) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.writeBytes(Hote.MARQUEUR);
        for (byte[] s : sections) {
            f.writeBytes(s);
        }
        return f.toByteArray();
    }

    private static byte[] section(int id, byte[] contenu) {
        return o(id, u(contenu.length), contenu);
    }

    /** Le module, sa section `id` remplacée par ce contenu, ou insérée à son rang si elle manque. */
    private static byte[] remplacer(byte[] m, int id, byte[] contenu) {
        List<byte[]> l = new ArrayList<>(sectionsDe(m));
        for (int k = 0; k < l.size(); k++) {
            if ((l.get(k)[0] & 0xFF) == id) {
                l.set(k, section(id, contenu));
                return assembler(l);
            }
        }
        int k = 0;
        while (k < l.size() && (l.get(k)[0] & 0xFF) < id) {
            k++;
        }
        l.add(k, section(id, contenu));
        return assembler(l);
    }

    /** La taille annoncée de la section `id` d'un module, ou -1. */
    private static long tailleDeLaSection(byte[] m, int id) {
        for (byte[] s : sectionsDe(m)) {
            if ((s[0] & 0xFF) == id) {
                long v = 0;
                int d = 0;
                int k = 1;
                int b;
                do {
                    b = s[k++] & 0xFF;
                    v |= (long) (b & 0x7F) << d;
                    d += 7;
                } while ((b & 0x80) != 0);
                return v;
            }
        }
        return -1;
    }

    /** Un dossier : ces octets, et le manifeste de `m` à l'empreinte de ces octets. */
    private static Path dossierBrut(String id, byte[] octets, Mod m) throws IOException {
        return dossier(id, octets, m.manifeste(octets));
    }

    /** Les octets d'un vecteur de `n` éléments tous égaux à `element`. */
    private static byte[] repete(long n, byte[] element) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.writeBytes(u(n));
        for (long k = 0; k < n; k++) {
            f.writeBytes(element);
        }
        return f.toByteArray();
    }

    /** Le code d'un corps () -> i64 d'exactement `taille` octets avec ses variables (L0) : 0, puis des additions. */
    private static byte[] codeDe(int taille) {
        int reste = taille - 4;
        int b = 0;
        while ((reste - 4 * b) % 3 != 0) {
            b++;
        }
        int a = (reste - 4 * b) / 3;
        ByteArrayOutputStream c = new ByteArrayOutputStream();
        c.write(0x42);
        c.write(0x00);
        for (int k = 0; k < a; k++) {
            c.writeBytes(new byte[] {0x42, 0x01, 0x7C});
        }
        for (int k = 0; k < b; k++) {
            c.writeBytes(new byte[] {0x42, (byte) 0xFF, 0x00, 0x7C});
        }
        c.write(0x0B);
        return c.toByteArray();
    }

    /** Un module de `n` fonctions () -> i64, la première exportée en route GET /un, de ces variables et de ce code. */
    private static Mod fonctions(int n, byte[] variables, byte[] code) {
        Mod m = new Mod();
        m.types.add(new Ty("-", "i64"));
        for (int k = 0; k < n; k++) {
            m.fonctions.add(new Fn(k == 0 ? "GET /un" : null, 0, variables, code, k == 0 ? "-" : null, k == 0 ? "Int"
                    : null));
        }
        return m;
    }

    // ------------------------------------------------------------------ C : les plafonds du binaire

    /** {millisecondes, pointe du tas au-dessus de l'usage d'avant, en octets : somme des pointes des zones du tas}. */
    private static long[] mesurer(Runnable travail) {
        List<java.lang.management.MemoryPoolMXBean> zones = new ArrayList<>();
        for (java.lang.management.MemoryPoolMXBean z : java.lang.management.ManagementFactory.getMemoryPoolMXBeans()) {
            if (z.getType() == java.lang.management.MemoryType.HEAP) {
                zones.add(z);
            }
        }
        System.gc();
        long avant = 0;
        for (java.lang.management.MemoryPoolMXBean z : zones) {
            z.resetPeakUsage();
            avant += z.getUsage().getUsed();
        }
        long debut = System.nanoTime();
        travail.run();
        long ms = (System.nanoTime() - debut) / 1_000_000;
        long pointe = 0;
        for (java.lang.management.MemoryPoolMXBean z : zones) {
            pointe += z.getPeakUsage().getUsed();
        }
        return new long[] {ms, Math.max(0, pointe - avant)};
    }

    /** Le refus exact, en moins d'une seconde et sans 32 Mio de tas de plus. */
    private static void refuseVite(String id, String quoi, Path d, String message) {
        String[] vu = new String[1];
        long[] m = mesurer(() -> vu[0] = refusDe(() -> Hote.charger(d, PAR_DEFAUT)));
        long taille = d.resolve("module.wasm").toFile().length();
        boolean ok = message.equals(vu[0]) && m[0] < 1000 && m[1] < 32L * 1024 * 1024;
        ligne(ok, id, groupe, quoi + " (module de " + taille + " octets) : " + (vu[0] == null ? "CHARGE" : "REFUSE : "
                + vu[0]) + " ; en " + m[0] + " ms, pointe du tas " + (m[1] / (1024 * 1024)) + " Mio de plus (attendu :"
                + " ce refus, moins de 1000 ms et de 32 Mio)");
    }

    private static void plafonds() throws IOException {
        groupe = "plafond";
        String un = "la fonction GET /un (numero 0)";
        ByteArrayOutputStream g = new ByteArrayOutputStream();
        g.writeBytes(u(2000));
        for (int k = 0; k < 2000; k++) {
            g.writeBytes(o(u(50_000), 0x7E));
        }
        refuseVite("C01", "une fonction de 2000 groupes de 50 000 i64", dossier("C01", fonctions(1,
                g.toByteArray(), o(0x42, s(1), 0x0B))), "module.wasm : " + un + " declare 2000 groupes de variables, plus"
                + " que le plafond de l'hote (" + Hote.GROUPES_PAR_FONCTION + ")");
        g.reset();
        g.writeBytes(u(40));
        for (int k = 0; k < 40; k++) {
            g.writeBytes(o(u(50_000), 0x7E));
        }
        refuseVite("C02", "8 fonctions de 40 groupes de 50 000 i64", dossier("C02", fonctions(8,
                g.toByteArray(), o(0x42, s(1), 0x0B))), "module.wasm : " + un + " declare plus de "
                + Hote.VARIABLES_PAR_FONCTION + " variables, le plafond de l'hote");
        refuseEnTout("C03", "1025 variables dans un groupe", dossier("C03", fonctions(1, o(u(1), u(1025), 0x7E), o(0x42,
                s(1), 0x0B))), PAR_DEFAUT, "module.wasm : " + un + " declare plus de 1024 variables, le plafond de"
                + " l'hote");
        Hote h = accepte("C04", "1024 variables dans un groupe, le plafond", dossier("C04", fonctions(1, o(u(1), u(1024),
                0x7E), o(0x42, s(1), 0x0B))), PAR_DEFAUT);
        appel("C05", h, "GET /un", rien(), "rend", null, i -> Arrays.equals(i.valeurs(), new long[] {1}), null);
        refuseEnTout("C06", "1025 groupes de variables", dossier("C06", fonctions(1, repete(1025, o(u(1), 0x7F)), o(0x42,
                s(1), 0x0B))), PAR_DEFAUT, "module.wasm : " + un + " declare 1025 groupes de variables, plus que le"
                + " plafond de l'hote (1024)");
        g.reset();
        g.writeBytes(u(1024));
        for (int k = 0; k < 1024; k++) {
            g.writeBytes(o(u(1), k % 2 == 0 ? 0x7F : 0x7E));
        }
        accepte("C07", "1024 groupes d'une variable, i32 et i64 alternes, le plafond", dossier("C07", fonctions(1,
                g.toByteArray(), o(0x42, s(1), 0x0B))), PAR_DEFAUT);
        refuseEnTout("C08", "257 fonctions de 1024 variables (263 168 en tout)", dossier("C08", fonctions(257, o(u(1),
                u(1024), 0x7E), o(0x42, s(1), 0x0B))), PAR_DEFAUT, "module.wasm : les fonctions declarent plus de "
                + Hote.VARIABLES_DU_MODULE + " variables en tout, le plafond de l'hote");
        refuseEnTout("C09", "un corps de 65 537 octets", dossier("C09", fonctions(1, L0, codeDe(65_537))), PAR_DEFAUT,
                "module.wasm : le corps de " + un + " fait 65537 octets, plus que le plafond de l'hote (65536 octets)");
        Hote c = accepte("C10", "un corps de 65 536 octets, le plafond", dossier("C10", fonctions(1, L0, codeDe(65_536))),
                PAR_DEFAUT);
        appel("C11", c, "GET /un", rien(), "rend", null, i -> Arrays.equals(i.valeurs(), new long[] {21_844}),
                "21 844 additions de 1");
        byte[] dixSept = fonctions(17, L0, codeDe(65_536)).octets();
        refuseEnTout("C12", "17 corps de 65 536 octets : plus de 1 Mio de code", dossierBrut("C12", dixSept, fonctions(17,
                L0, codeDe(65_536))), PAR_DEFAUT, "module.wasm : la section du code fait " + tailleDeLaSection(dixSept, 10)
                + " octets, plus que le plafond de l'hote (" + Hote.OCTETS_DU_CODE + " octets)");
        // Le plus long trajet sans point d'interruption que les plafonds admettent : la chaîne au plafond du code.
        Mod ch = chaineAuPlafond();
        byte[] cho = ch.octets();
        Path dch = dossierBrut("C13", cho, ch);
        Hote[] hc = new Hote[1];
        String[] refus = new String[1];
        long[] m = mesurer(() -> {
            try {
                hc[0] = Hote.charger(dch, PAR_DEFAUT);
            } catch (Hote.Refuse e) {
                refus[0] = e.getMessage();
            }
        });
        ligne(hc[0] != null, "C13", groupe, "16 fonctions en chaine de 65 404 octets, section du code de "
                + tailleDeLaSection(cho, 10) + " octets (plafond " + Hote.OCTETS_DU_CODE + ") : " + (hc[0] != null
                ? "CHARGE" : "REFUSE : " + refus[0]) + " en " + m[0] + " ms, pointe du tas " + (m[1] / (1024 * 1024))
                + " Mio de plus");
        appel("C14", hc[0], "GET /chaine", rien(), "rend", null, i -> i.millisecondes() < Hote.GRACE,
                "697 600 instructions sans point d'interruption apres le dernier appel : moins de " + Hote.GRACE
                        + " ms (GRACE) attendu, instanciation comprise");
        byte[] po = petit().octets();
        Mod p = petit();
        byte[] t0 = o(0x60, u(0), u(1), 0x7E);
        refuseEnTout("C15", "4098 types", dossierBrut("C15", remplacer(po, 1, repete(4098, t0)), p), PAR_DEFAUT,
                "module.wasm declare 4098 types, plus que le plafond de l'hote (" + Hote.TYPES + ")");
        byte[] gros = new byte[512];
        Arrays.fill(gros, (byte) 0x7F);
        refuseEnTout("C16", "un type de 512 parametres et 1 resultat", dossierBrut("C16", remplacer(po, 1, o(u(2), t0,
                0x60, u(512), gros, u(1), 0x7E)), p), PAR_DEFAUT, "module.wasm : le type 1 a plus de "
                + Hote.VALEURS_PAR_TYPE + " parametres et resultats, le plafond de l'hote");
        ByteArrayOutputStream types = new ByteArrayOutputStream();
        types.writeBytes(u(514));
        types.writeBytes(t0);
        for (int k = 0; k < 513; k++) {
            types.writeBytes(o(0x60, u(511), Arrays.copyOf(gros, 511), u(1), 0x7E));
        }
        refuseEnTout("C17", "513 types de 512 valeurs (262 657 en tout)", dossierBrut("C17", remplacer(po, 1,
                types.toByteArray()), p), PAR_DEFAUT, "module.wasm : les types ont plus de " + Hote.VALEURS_DES_TYPES
                + " parametres et resultats en tout, le plafond de l'hote");
        refuseEnTout("C18", "4097 fonctions", dossierBrut("C18", remplacer(po, 3, repete(4097, u(0))), p), PAR_DEFAUT,
                "module.wasm declare 4097 fonctions, plus que le plafond de l'hote (" + Hote.FONCTIONS + ")");
        refuseEnTout("C19", (Hote.IMPORTS + 1) + " imports", dossierBrut("C19", remplacer(po, 2, u(Hote.IMPORTS + 1)), p), PAR_DEFAUT,
                "module.wasm declare " + (Hote.IMPORTS + 1) + " imports, plus que le plafond de l'hote (" + Hote.IMPORTS + ")");
        refuseEnTout("C20", "4099 exports", dossierBrut("C20", remplacer(po, 7, u(4099)), p), PAR_DEFAUT,
                "module.wasm declare 4099 exports, plus que le plafond de l'hote (" + Hote.EXPORTS + ")");
        refuseEnTout("C21", "17 globales", dossierBrut("C21", remplacer(po, 6, u(17)), p), PAR_DEFAUT,
                "module.wasm declare 17 globales, plus que le plafond de l'hote (" + Hote.GLOBALES + ", importees"
                + " comprises)");
        groupe = "fautif";
    }

    // ------------------------------------------------------------------ W : le binaire, lu par l'hôte (81, 83)

    private static void binaires() throws IOException {
        groupe = "binaire";
        Mod p = petit();
        byte[] po = p.octets();
        List<byte[]> s = sectionsDe(po);
        String ordre = " dans module.wasm : en double, ou hors de son ordre";
        refuseEnTout("W01", "la section 1 en double", dossierBrut("W01", assembler(List.of(s.get(0), s.get(0), s.get(1),
                s.get(2), s.get(3))), p), PAR_DEFAUT, "section 1 apres la section 1" + ordre);
        refuseEnTout("W02", "la section 7 apres la section 10", dossierBrut("W02", assembler(List.of(s.get(0), s.get(1),
                s.get(3), s.get(2))), p), PAR_DEFAUT, "section 7 apres la section 10" + ordre);
        refuseEnTout("W03", "la section 10 en double, entiere, apres la derniere", dossierBrut("W03", assembler(List.of(
                s.get(0), s.get(1), s.get(2), s.get(3), s.get(3))), p), PAR_DEFAUT, "section 10 apres la section 10"
                + ordre);
        refuseEnTout("W04", "une section 1 entiere apres la section 10", dossierBrut("W04", assembler(List.of(s.get(0),
                s.get(1), s.get(2), s.get(3), s.get(0))), p), PAR_DEFAUT, "section 1 apres la section 10" + ordre);
        byte[] t0 = o(0x60, u(0), u(1), 0x7E);
        refuseEnTout("W05", "un nombre LEB128 de 6 octets", dossierBrut("W05", remplacer(po, 1, o(0x81, 0x80, 0x80, 0x80,
                0x80, 0x00, t0)), p), PAR_DEFAUT, "module.wasm mal forme : le nombre de types ecrit sur plus de 5 octets");
        refuseEnTout("W06", "un nombre LEB128 de 5 octets au-dela de 32 bits", dossierBrut("W06", remplacer(po, 1, o(0xFF,
                0xFF, 0xFF, 0xFF, 0x1F, t0)), p), PAR_DEFAUT, "module.wasm mal forme : le nombre de types depasse 32"
                + " bits");
        refuseEnTout("W07", "un type de forme 0x5F", dossierBrut("W07", remplacer(po, 1, o(u(1), 0x5F, u(0), u(1),
                0x7E)), p), PAR_DEFAUT, "module.wasm : le type 0 est de forme 0x5F ; le compilateur n'ecrit que des types"
                + " de fonction (0x60)");
        refuseEnTout("W08", "un octet en trop a la fin de la section 1", dossierBrut("W08", remplacer(po, 1, o(u(1), t0,
                0x00)), p), PAR_DEFAUT, "module.wasm mal forme : octets en trop a la fin de la section 1 (types)");
        Mod mem = petit();
        mem.memoire = new long[] {1, 1};
        refuseEnTout("W09", "un octet en trop a la fin de la section 5", dossierBrut("W09", remplacer(mem.octets(), 5,
                o(u(1), 0x01, u(1), u(1), 0x00)), mem), PAR_DEFAUT, "module.wasm mal forme : octets en trop a la fin de"
                + " la section 5 (memoire)");
        Mod f64 = petit();
        f64.globales.add(o(0x7C, 0x00, 0x44, new byte[8], 0x0B));
        refuseEnTout("W10", "une globale f64", dossier("W10", f64), PAR_DEFAUT, "module.wasm : une globale de genre 0x7C ;"
                + " le compilateur n'emploie que i32 et i64");
        Mod depart = petit();
        depart.globales.add(o(0x7F, 0x00, 0x42, s(0), 0x0B));
        refuseEnTout("W11", "une globale i32 qui part d'un i64.const", dossier("W11", depart), PAR_DEFAUT,
                "module.wasm : la globale 0 part de l'instruction 0x42 ; le compilateur n'ecrit qu'une constante de son"
                + " genre");
        Mod suite = petit();
        suite.globales.add(o(0x7F, 0x00, 0x41, s(0), 0x41, s(0), 0x0B));
        refuseEnTout("W12", "une globale dont la valeur de depart a deux constantes", dossier("W12", suite), PAR_DEFAUT,
                "module.wasm : la valeur de depart de la globale 0 ne finit pas par `end` apres sa constante");
        Mod b = base();
        byte[] bo = b.octets();
        String bm = b.manifeste(bo);
        Mod reserverFaux = base();
        reserverFaux.fonctions.set(RESERVER, new Fn("reserver", 4, L0, o(0x41, s(0), 0x0B), null, null));
        refuseEnTout("W13", "reserver de type () -> (i32), declare tel quel", dossier("W13", reserverFaux), PAR_DEFAUT,
                "reserver de type () -> (i32) : l'hote attend (i32) -> (i32)");
        String refuser = "import\thote\trefuser\tfonction\ti32\t-\n";
        refuseEnTout("W14", "un import en double dans le manifeste", dossier("W14", bo, bm.replace(refuser, refuser
                + refuser)), PAR_DEFAUT, "manifeste.txt : import en double : hote.refuser : fonction (i32) -> ()");
        String un = "export\tGET /un\tfonction\t-\ti64\n";
        refuseEnTout("W15", "un export en double dans le manifeste", dossier("W15", bo, bm.replace(un, un + un)),
                PAR_DEFAUT, "manifeste.txt : export en double : GET /un");
        byte[] schema = a("-- langage:genere schema.sql\n");
        Path grosSchema = dossier("W16", po, petit().manifeste(po).replace("empreinte\tschema.sql\taucun",
                "empreinte\tschema.sql\t" + sha256(schema)));
        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(grosSchema.resolve("schema.sql").toFile(), "rw")) {
            f.setLength(Hote.OCTETS_DU_SCHEMA + 1);
        }
        refuseEnTout("W16", "schema.sql de 20 Mio et un octet", grosSchema, PAR_DEFAUT, "schema.sql : "
                + (Hote.OCTETS_DU_SCHEMA + 1) + " octets, plus que le plafond de l'hote (" + Hote.OCTETS_DU_SCHEMA
                + " octets)");
        Path source = travail.resolve("W17-source.lg");
        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(source.toFile(), "rw")) {
            f.setLength(Hote.OCTETS_DU_SOURCE + 1);
        }
        refuseEnTout("W17", "un source de 1 Mio et un octet (--source)", dossier("W17", p), new Hote.Options(
                Hote.TEMPS_PAR_DEFAUT, source, null), "le source : " + (Hote.OCTETS_DU_SOURCE + 1) + " octets, plus que le"
                + " plafond de l'hote (" + Hote.OCTETS_DU_SOURCE + " octets)");
        // Une chaîne de 3000 fonctions sans cycle : acceptée ; son appel épuise la pile du fil ; l'hôte reste sain.
        Mod chaine = new Mod();
        chaine.types.add(new Ty("-", "i64"));
        for (int k = 0; k < 3000; k++) {
            chaine.fonctions.add(new Fn(k == 0 ? "GET /chaine" : null, 0, L0, k < 2999 ? o(0x10, u(k + 1), 0x0B)
                    : o(0x42, s(1), 0x0B), k == 0 ? "-" : null, k == 0 ? "Int" : null));
        }
        Hote hc = accepte("W18", "une chaine de 3000 fonctions sans cycle", dossier("W18", chaine), PAR_DEFAUT);
        appel("W19", hc, "GET /chaine", rien(), "pile", "call stack exhausted", i -> Hote.raisonDuMalade() == null
                && hc.appeler("GET /chaine", rien()).genre().equals("pile"), "pile du fil epuisee, l'hote reste sain et"
                + " rappelle");
        // Les types de bloc et les immédiats.
        bloc("W20", "block (result f64)", o(0x02, 0x7C, 0x00, 0x0B, 0x00, 0x0B), "0x7C (BLOCK)");
        bloc("W21", "loop (result i64)", o(0x03, 0x7E, 0x42, s(1), 0x0B, 0x0B), "0x7E (LOOP)");
        bloc("W22", "if d'un indice de type", o(0x41, s(1), 0x04, 0x00, 0x0B, 0x42, s(1), 0x0B), "0x00 (IF)");
        lecture("W23", "i32.load8_u d'alignement 1", o(u(1), u(0)), "d'alignement 1 et de decalage 0");
        lecture("W24", "i32.load8_u de decalage 0xFFFFFFFF", o(u(0), 0xFF, 0xFF, 0xFF, 0xFF, 0x0F),
                "d'alignement 0 et de decalage 4294967295");
        String fn = "la fonction GET /x (numero 1)";
        corps("W25", "i32.const ecrite sur 6 octets", "i32", o(0x41, 0x80, 0x80, 0x80, 0x80, 0x80, 0x00, 0x0B),
                "module.wasm mal forme : une constante i32 ecrite sur plus de 5 octets");
        corps("W26", "i32.const de 5 octets au-dela de 32 bits (2^31)", "i32", o(0x41, 0x80, 0x80, 0x80, 0x80, 0x08, 0x0B),
                "module.wasm mal forme : une constante i32 hors des 32 bits");
        corps("W27", "i64.const de 10 octets au-dela de 64 bits (dixieme octet 0x01)", "i64", o(0x42, 0x80, 0x80, 0x80,
                0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x01, 0x0B), "module.wasm mal forme : une constante i64 hors des 64"
                + " bits, ou ecrite sur plus de 10 octets");
        corps("W28", "i64.const ecrite sur 11 octets", "i64", o(0x42, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80,
                0x80, 0x80, 0x00, 0x0B), "module.wasm mal forme : une constante i64 hors des 64 bits, ou ecrite sur plus de"
                + " 10 octets");
        corps("W29", "br 1 hors du seul bloc ouvert", "i64", o(0x0C, u(1), 0x0B), "module.wasm : etiquette 1 hors des 1"
                + " bloc(s) ouvert(s) dans " + fn);
        corps("W30", "call d'une fonction qui n'existe pas", "i64", o(0x10, u(5), 0x0B), "module.wasm : appel d'une"
                + " fonction inexistante (5) dans " + fn);
        corps("W31", "local.get d'une variable qui n'existe pas", "i64", o(0x20, u(3), 0x0B), "module.wasm : variable 3"
                + " inexistante dans " + fn + " (0 en tout, parametres compris)");
        corps("W32", "global.get d'une globale qui n'existe pas", "i64", o(0x23, u(2), 0x0B), "module.wasm : globale 2"
                + " inexistante dans " + fn);
        Mod fixe = petit();
        fixe.globales.add(o(0x7E, 0x00, 0x42, s(0), 0x0B));
        fixe.fonctions.add(new Fn("GET /x", 0, L0, o(0x42, s(1), 0x24, u(0), 0x42, s(1), 0x0B), "-", "Int"));
        refuseEnTout("W33", "global.set d'une globale non modifiable", dossier("W33", fixe), PAR_DEFAUT, "module.wasm :"
                + " global.set de la globale 0, qui n'est pas modifiable, dans " + fn);
        corps("W34", "un corps sans son dernier end", "i64", o(0x42, s(1)), "module.wasm : le corps de " + fn + " finit"
                + " sans son dernier `end`");
        corps("W35", "un octet apres le dernier end", "i64", o(0x42, s(1), 0x0B, 0x0B), "module.wasm : 1 octet(s) apres"
                + " le dernier `end` de " + fn);
        byte[] corpsUn = o(u(4), 0x00, 0x42, 0x01, 0x0B);
        refuseEnTout("W36", "deux corps pour une fonction declaree", dossierBrut("W36", remplacer(po, 10, o(u(2), corpsUn,
                corpsUn)), p), PAR_DEFAUT, "module.wasm : 2 corps de fonction pour 1 fonction(s) declaree(s) en section 3");
        List<byte[]> sansCode = new ArrayList<>(s.subList(0, 3));
        refuseEnTout("W37", "la section du code absente", dossierBrut("W37", assembler(sansCode), p), PAR_DEFAUT,
                "module.wasm : la section du code manque, la section 3 declare 1 fonction(s)");
        Mod vide = petit();
        vide.fonctions.add(new Fn("GET /x", 0, o(u(1), u(0), 0x7E), o(0x42, s(1), 0x0B), "-", "Int"));
        refuseEnTout("W38", "un groupe vide de variables", dossier("W38", vide), PAR_DEFAUT, "module.wasm : un groupe vide"
                + " de variables dans " + fn + " ; le compilateur n'en ecrit pas");
        Mod loin = petit();
        loin.exportsEnPlus.add(new Exp("GET /x", 0, 9));
        byte[] lo = loin.octets();
        refuseEnTout("W39", "un export d'une fonction qui n'existe pas", dossier("W39", lo, petit().manifeste(lo)),
                PAR_DEFAUT, "module.wasm : l'export GET /x designe la fonction 9, qui n'existe pas");
        refuseEnTout("W40", "un nom d'import qui n'est pas de l'UTF-8", dossierBrut("W40", remplacer(po, 2, o(u(1),
                nom("hote"), u(1), 0xFF, 0x00, u(0))), p), PAR_DEFAUT, "module.wasm mal forme : le nom d'un import n'est"
                + " pas de l'UTF-8 bien forme");
        refuseEnTout("W41", "un import de genre 0x04", dossierBrut("W41", remplacer(po, 2, o(u(1), nom("hote"), nom("x"),
                0x04, 0x00)), p), PAR_DEFAUT, "module.wasm : l'import hote.x est de genre 0x04, inconnu");
        refuseEnTout("W42", "une fonction d'un type qui n'existe pas", dossierBrut("W42", remplacer(po, 3, o(u(1), u(5))),
                p), PAR_DEFAUT, "module.wasm : la fonction 0 est du type 5, qui n'existe pas");
        ecriture("W43", "i32.store8 de decalage 1", true, o(u(0), u(1)), "module.wasm : i32.store8"
                + " d'alignement 0 et de decalage 1 dans " + fn + " ; le compilateur n'ecrit que 0 et 0");
        ecriture("W44", "i32.store8 dans un module sans memoire", false, o(u(0), u(0)), "module.wasm :"
                + " i32.store8 sans memoire, dans " + fn);
        groupe = "fautif";
    }

    /**
     * Une écriture `i32.store8` de ces immédiats (l'octet 1 à l'adresse 0), dans une route GET /x () -> Bool d'un module
     * à une page, ou sans mémoire : refusée avec exactement ce message.
     */
    private static void ecriture(String id, String quoi, boolean memoire, byte[] immediats, String message)
            throws IOException {
        Mod m = petit();
        if (memoire) {
            m.memoire = new long[] {1, 1};
        }
        m.types.add(new Ty("-", "i32"));
        m.fonctions.add(new Fn("GET /x", 1, L0, o(0x41, s(0), 0x41, s(1), 0x3A, immediats, 0x41, s(1), 0x0B), "-",
                "Bool"));
        refuseEnTout(id, quoi, dossier(id, m), PAR_DEFAUT, message);
    }

    /** Une route GET /x de type () -> (i64) (ou i32 : Bool), de ce code, ajoutée au petit module : refusée ainsi. */
    private static void corps(String id, String quoi, String genre, byte[] code, String message) throws IOException {
        Mod m = petit();
        int type = 0;
        if (genre.equals("i32")) {
            m.types.add(new Ty("-", "i32"));
            type = 1;
        }
        m.fonctions.add(new Fn("GET /x", type, L0, code, "-", genre.equals("i32") ? "Bool" : "Int"));
        refuseEnTout(id, quoi, dossier(id, m), PAR_DEFAUT, message);
    }

    private static void bloc(String id, String quoi, byte[] code, String type) throws IOException {
        corps(id, "un bloc d'un autre type que vide : " + quoi, "i64", code, "module.wasm : bloc de type " + type + " dans"
                + " la fonction GET /x (numero 1) ; le compilateur n'ecrit que des blocs sans valeur (0x40)");
    }

    /** Une lecture `i32.load8_u` de ces immédiats, dans une route GET /x () -> Bool d'un module à une page. */
    private static void lecture(String id, String quoi, byte[] immediats, String vu) throws IOException {
        Mod m = petit();
        m.memoire = new long[] {1, 1};
        m.types.add(new Ty("-", "i32"));
        m.fonctions.add(new Fn("GET /x", 1, L0, o(0x41, s(0), 0x2D, immediats, 0x0B), "-", "Bool"));
        refuseEnTout(id, quoi, dossier(id, m), PAR_DEFAUT, "module.wasm : i32.load8_u " + vu + " dans la fonction GET /x"
                + " (numero 1) ; le compilateur n'ecrit que 0 et 0");
    }

    // ------------------------------------------------------------------ V : la seconde barrière, seule

    /**
     * La lecture d'Endive, confrontée au manifeste (Hote.comparer), jouée SEULE : sur des modules qu'Endive valide, avec
     * un manifeste qui ne leur correspond pas, ou des points que seule la liste de l'hôte refuse. Le parcours de l'hôte
     * les refuserait d'abord : ces essais montrent que la seconde barrière les refuse aussi, sans lui.
     */
    private static void secondeLecture() throws IOException {
        groupe = "seconde";
        Mod p = petit();
        byte[] po = p.octets();
        String pm = p.manifeste(po);
        seconde("V01", "un export que le manifeste nomme autrement", po, pm.replace("GET /un", "GET /deux"),
                Hote.SELON_ENDIVE + "export 1 different du manifeste : module.wasm a GET /un : fonction () -> (i64), le"
                + " manifeste dit GET /deux : fonction () -> (i64)");
        Mod mem = petit();
        mem.memoire = new long[] {1, 1};
        byte[] mo = mem.octets();
        seconde("V02", "une memoire que le manifeste ne declare pas", mo, mem.manifeste(mo).replace("memoire\t1\t1",
                "memoire\taucune"), Hote.SELON_ENDIVE + "la memoire de module.wasm n'est pas celle du manifeste : 1"
                + " memoire(s), [1,1] ; le manifeste dit `memoire aucune`");
        Mod rec = petit();
        rec.fonctions.add(new Fn("GET /recursion", 0, L0, o(0x10, u(1), 0x0B), "-", "Int"));
        byte[] ro = rec.octets();
        seconde("V03", "une recursion directe", ro, rec.manifeste(ro), Hote.SELON_ENDIVE + "recursion dans module.wasm :"
                + " la fonction GET /recursion (numero 1) s'appelle elle-meme ; le compilateur n'emet aucune recursion");
        Mod mul = petit();
        mul.fonctions.add(new Fn("GET /mul", 0, L0, o(0x42, s(6), 0x42, s(7), 0x7E, 0x0B), "-", "Int"));
        byte[] mu = mul.octets();
        seconde("V04", "i64.mul, valide pour Endive", mu, mul.manifeste(mu), Hote.SELON_ENDIVE + "module.wasm :"
                + " instruction I64_MUL dans la fonction GET /mul (numero 1) ; l'hote n'admet que les 35 instructions que le"
                + " compilateur emet");
        Mod f64 = petit();
        f64.globales.add(o(0x7C, 0x00, 0x44, new byte[8], 0x0B));
        byte[] fo = f64.octets();
        seconde("V05", "une globale f64, valide pour Endive", fo, f64.manifeste(fo), Hote.SELON_ENDIVE + "module.wasm :"
                + " une globale de genre F64 ; le compilateur n'emploie que i32 et i64");
        Mod f32 = petit();
        f32.fonctions.add(new Fn("GET /flottant", 0, o(u(1), u(1), 0x7D), o(0x42, s(0), 0x0B), "-", "Int"));
        byte[] f3 = f32.octets();
        seconde("V06", "une variable f32, valide pour Endive", f3, f32.manifeste(f3), Hote.SELON_ENDIVE + "module.wasm :"
                + " une variable de genre F32 dans la fonction GET /flottant (numero 1) ; le compilateur n'emploie que i32 et"
                + " i64");
        Mod sig = petit();
        sig.types.add(new Ty("i64", "-"));
        sig.imports.add(new Imp("hote", "refuser", 0, 1, null));
        byte[] so = sig.octets();
        seconde("V07", "hote.refuser de type (i64) -> (), le manifeste dit (i32) -> ()", so, sig.manifeste(so).replace(
                "import\thote\trefuser\tfonction\ti64\t-", "import\thote\trefuser\tfonction\ti32\t-"), Hote.SELON_ENDIVE
                + "import 1 different du manifeste : module.wasm a hote.refuser : fonction (i64) -> (), le manifeste dit"
                + " hote.refuser : fonction (i32) -> ()");
        Mod b = base();
        byte[] bo = b.octets();
        seconde("V08", "le module de base et son manifeste : aucune difference", bo, b.manifeste(bo), null);
        groupe = "fautif";
    }

    /** Hote.comparer seul, sur la validation d'Endive et le manifeste lu : exactement ce refus (null : aucun refus). */
    private static void seconde(String id, String quoi, byte[] module, String manifeste, String message) {
        String vu;
        try {
            Hote.comparer(Hote.valider(module), Hote.lireLeManifeste(manifeste.getBytes(StandardCharsets.US_ASCII)));
            vu = null;
        } catch (Hote.Refuse e) {
            vu = e.getMessage();
        }
        boolean ok = message == null ? vu == null : message.equals(vu);
        ligne(ok, id, groupe, quoi + " : " + (vu == null ? "aucun refus" : "REFUSE : " + vu) + (ok ? "" : " ; attendu : "
                + message));
    }

    // ------------------------------------------------------------------ J : les liens et les jonctions

    /** Une jonction `lien` vers `cible` (mklink /J, sans droits d'administrateur) ; false si elle n'a pas pu être posée. */
    private static boolean jonction(Path lien, Path cible) throws InterruptedException {
        try {
            Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", lien.toString(), cible.toString())
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            if (!p.waitFor(20, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0 && Files.readAttributes(lien, java.nio.file.attribute.BasicFileAttributes.class,
                    java.nio.file.LinkOption.NOFOLLOW_LINKS).isOther();
        } catch (IOException e) {
            return false;
        }
    }

    /** Un lien symbolique `lien` vers `cible` ; false s'il n'a pas pu être posé (droits, système). */
    private static boolean lienSymbolique(Path lien, Path cible) {
        try {
            Files.createSymbolicLink(lien, cible);
            return Files.isSymbolicLink(lien);
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            return false;
        }
    }

    /** L'hôte ne suit aucun lien, du dossier du module (ou du source) jusqu'à la racine du volume. */
    private static void liens() throws IOException, InterruptedException {
        groupe = "lien";
        String suite = " : l'hote ne suit aucun lien, du dossier jusqu'a la racine du volume";
        Mod p = petit();
        Path cible = dossier("J00-cible", p);
        accepte("J01", "temoin : le dossier cible des liens, charge directement", cible, PAR_DEFAUT);
        List<Path> poses = new ArrayList<>();
        Path j2 = travail.resolve("J02-jonction");
        if (jonction(j2, cible)) {
            poses.add(j2);
            refuseEnTout("J02", "le dossier du module est une jonction vers J00-cible", j2, PAR_DEFAUT,
                    "le dossier du module passe par un lien (J02-jonction : jonction ou autre point d'analyse)" + suite);
        } else {
            nonVerifie("J02", groupe, "le dossier du module est une jonction : la jonction n'a pas pu etre posee");
        }
        Path parent = travail.resolve("J03-cible");
        byte[] po = p.octets();
        Path sous = dossier("J03-cible\\mod", po, p.manifeste(po));
        Path j3 = travail.resolve("J03-parent");
        if (Files.isDirectory(sous) && jonction(j3, parent)) {
            poses.add(j3);
            refuseEnTout("J03", "le PARENT du dossier du module est une jonction (J03-parent\\mod)", j3.resolve("mod"),
                    PAR_DEFAUT, "le dossier du module passe par un lien (J03-parent : jonction ou autre point d'analyse)"
                    + suite);
        } else {
            nonVerifie("J03", groupe, "un parent du dossier du module est une jonction : la jonction n'a pas pu etre posee");
        }
        Path j4 = travail.resolve("J04-lien");
        if (lienSymbolique(j4, cible)) {
            poses.add(j4);
            refuseEnTout("J04", "le dossier du module est un lien symbolique vers J00-cible", j4, PAR_DEFAUT,
                    "le dossier du module passe par un lien (J04-lien : lien symbolique)" + suite);
        } else {
            nonVerifie("J04", groupe, "le dossier du module est un lien symbolique : le lien n'a pas pu etre pose");
        }
        Path d5 = dossier("J05", po, null);
        Path m5 = d5.resolve("manifeste.txt");
        if (lienSymbolique(m5, cible.resolve("manifeste.txt"))) {
            poses.add(m5);
            refuseEnTout("J05", "manifeste.txt est un lien symbolique vers un manifeste conforme", d5, PAR_DEFAUT,
                    "manifeste.txt est un lien symbolique : l'hote ne lit que des fichiers ordinaires");
        } else {
            nonVerifie("J05", groupe, "manifeste.txt est un lien symbolique : le lien n'a pas pu etre pose");
        }
        Path sources = travail.resolve("J06-cible");
        Files.createDirectories(sources);
        Files.write(sources.resolve("petit.lg"), a("route GET /un () -> Int { return 1 }\n"));
        Path j6 = travail.resolve("J06-jonction");
        if (jonction(j6, sources)) {
            poses.add(j6);
            refuseEnTout("J06", "--source sous une jonction (J06-jonction\\petit.lg)", cible, new Hote.Options(
                    Hote.TEMPS_PAR_DEFAUT, j6.resolve("petit.lg"), null), "le source passe par un lien (J06-jonction :"
                    + " jonction ou autre point d'analyse)" + suite);
        } else {
            nonVerifie("J06", groupe, "--source sous une jonction : la jonction n'a pas pu etre posee");
        }
        refuseEnTout("J07", "temoin : --source hors de tout lien, mais d'un autre source", cible, new Hote.Options(
                Hote.TEMPS_PAR_DEFAUT, sources.resolve("petit.lg"), null), "empreinte du source differente du manifeste :"
                + " le fichier a " + sha256(a("route GET /un () -> Int { return 1 }\n")) + ", le manifeste dit "
                + "0".repeat(64));
        // Les liens posés sont retirés ; leurs cibles restent.
        List<String> fautes = new ArrayList<>();
        for (Path l : poses) {
            try {
                Files.delete(l);
            } catch (IOException e) {
                fautes.add(l.getFileName() + " : " + e.getClass().getSimpleName());
            }
        }
        boolean cibles = Files.isRegularFile(cible.resolve("module.wasm")) && Files.isRegularFile(sous.resolve(
                "module.wasm")) && Files.isRegularFile(sources.resolve("petit.lg"));
        ligne(fautes.isEmpty() && cibles, "J08", groupe, poses.size() + " lien(s) pose(s) puis retire(s)" + (fautes.isEmpty()
                ? "" : " ; non retires : " + fautes) + " ; les cibles restent : " + cibles);
        groupe = "fautif";
    }

    /** Le petit module, avec une mémoire de `pages` pages (minimum et maximum). */
    private static Mod memoireDe(long pages) {
        Mod m = petit();
        m.memoire = new long[] {pages, pages};
        return m;
    }

    /** Un petit module avec une fonction `start` qui boucle sans fin (non exportée, de type () -> ()). */
    private static Mod moduleAvecStart() {
        Mod m = petit();
        m.types.add(new Ty("-", "-"));
        m.fonctions.add(new Fn(null, 1, L0, o(0x03, 0x40, 0x0C, u(0), 0x0B, 0x0B), null, null));
        m.sectionsEnPlus.add(new Sec(8, 8, u(1)));
        return m;
    }

    // ------------------------------------------------------------------ S : les mesures, sans les contrôles

    private static void sondes() throws IOException {
        // Une boucle par br_table : la liste des instructions la refuse (F74) ; sans elle, le temps l'arrête-t-il ?
        Mod sauts = new Mod();
        sauts.types.add(new Ty("-", "i64"));
        sauts.fonctions.add(new Fn("sauts", 0, L0, o(0x03, 0x40, 0x41, s(0), 0x0E, u(0), u(0), 0x0B, 0x42, s(0), 0x0B),
                null, null));
        sonde("S01", "boucle sans fin par br_table, temps maximal 250 ms", sauts.octets(), "sauts", 250, null,
                i -> i.genre().equals("temps") && i.detail().contains("le fil a fini"));

        // Une récursion directe : le graphe des appels la refuse (F71) ; sans lui, comment finit-elle ?
        Mod rec = new Mod();
        rec.types.add(new Ty("-", "-"));
        rec.globales.add(o(0x7F, 0x01, 0x41, s(0), 0x0B));
        rec.fonctions.add(new Fn("recursion", 0, L0, o(0x23, u(0), 0x41, s(1), 0x6A, 0x24, u(0), 0x10, u(0), 0x0B), null,
                null));
        sonde("S02", "recursion directe, sans fin, temps maximal 20000 ms, pile du fil " + Hote.PILE_DU_FIL + " octets",
                rec.octets(), "recursion", 20_000, i -> "profondeur atteinte : " + i.global(0).getValue() + " appels",
                x -> x.genre().equals("pile") && x.detail().contains("(cause : StackOverflowError)"));
        // L'hôte après la récursion : un module accepté s'appelle encore, sur un fil neuf.
        Mod b = base();
        Hote apres = null;
        try {
            apres = Hote.charger(dossier("S03", b), PAR_DEFAUT);
        } catch (Hote.Refuse e) {
            ligne(false, "S03", "sonde", "module de base refuse : " + e.getMessage());
        }
        if (apres != null) {
            Hote.Issue i = apres.appeler("GET /un", List.of());
            ligne(i.genre().equals("rend") && Arrays.equals(i.valeurs(), new long[] {1}) && apres.malade() == null, "S03",
                    "sonde", "apres la pile epuisee de S02, dans le meme processus : GET /un " + i.dire()
                            + " ; l'hote reste sain");
        }
        Mod lourde = new Mod();
        lourde.types.add(new Ty("-", "-"));
        lourde.globales.add(o(0x7F, 0x01, 0x41, s(0), 0x0B));
        lourde.fonctions.add(new Fn("recursion", 0, o(u(1), u(1000), 0x7E), o(0x23, u(0), 0x41, s(1), 0x6A, 0x24, u(0),
                0x10, u(0), 0x0B), null, null));
        sonde("S04", "recursion directe avec 1000 variables i64 par appel", lourde.octets(), "recursion", 20_000,
                i -> "profondeur atteinte : " + i.global(0).getValue() + " appels",
                x -> x.genre().equals("pile") && x.detail().contains("(cause : StackOverflowError)"));

        // memory.grow : la liste des instructions le refuse (F63) ; sans elle, que fait Endive au-delà du maximum ?
        for (long[] limites : List.of(new long[] {1, 1}, new long[] {1, 2})) {
            Mod g = new Mod();
            g.types.add(new Ty("-", "i32,i32"));
            g.memoire = limites;
            g.fonctions.add(new Fn("grandir", 0, L0, o(0x41, s(1), 0x40, 0x00, 0x3F, 0x00, 0x0B), null, null));
            long attendu = limites[1] > limites[0] ? limites[0] : -1;
            sonde(limites[1] == 1 ? "S05" : "S06", "memory.grow 1 sur une memoire de " + limites[0] + " a " + limites[1]
                    + " page(s), puis memory.size", g.octets(), "grandir", 2000,
                    i -> "pages apres : " + i.memory().pages(),
                    x -> x.genre().equals("rend") && (int) x.valeurs()[0] == attendu
                            && x.valeurs()[1] == (attendu < 0 ? limites[0] : limites[0] + 1));
        }

        // Une instance de 256 pages : ce qu'elle prend au tas de la JVM (estimation).
        Mod grande = new Mod();
        grande.types.add(new Ty("-", "i32"));
        grande.memoire = new long[] {Hote.PAGES, Hote.PAGES};
        grande.fonctions.add(new Fn("taille", 0, L0, o(0x3F, 0x00, 0x0B), null, null));
        System.gc();
        long avant = utilise();
        sonde("S07", "instance de 256 pages", grande.octets(), "taille", 5000,
                i -> "tas de la JVM pendant l'instance : " + ((utilise() - avant) / (1024 * 1024)) + " Mio de plus qu'avant"
                        + " (Runtime, estimation), " + i.memory().pages() + " pages de " + Hote.PAGE + " octets",
                x -> x.genre().equals("rend") && x.valeurs()[0] == Hote.PAGES);

        // Une section start : le parcours la refuse (F58). Sans lui : Endive 1.3.1 la joue à l'instanciation, même avec
        // withStart(false), qui n'empêche que l'appel d'un export `_start` (Instance.initialize, lu dans le bytecode) ;
        // l'instanciation se fait sur le fil de l'appel, et le temps maximal l'arrête.
        sonde("S08", "module dont la fonction start boucle sans fin, temps maximal 500 ms : Endive la joue a"
                + " l'instanciation malgre withStart(false), GET /un n'est jamais appelee", moduleAvecStart().octets(),
                "GET /un", 500, null, x -> x.genre().equals("temps") && x.detail().contains("le fil a fini"));

        // L'ancienne S09 (un fil qui ignore l'interruption) est devenue P01 : l'état malade vaut désormais pour tout le
        // processus, elle se joue dans une JVM fille.
    }

    // ------------------------------------------------------------------ N : le chargement sur son fil, les nuls

    /** Un chargement à essayer : rend l'hôte, ou lève Refuse. */
    @FunctionalInterface
    private interface Chargement {
        Hote faire() throws Hote.Refuse;
    }

    /** Le message du refus, ou null si le chargement a rendu un hôte. */
    private static String refusDe(Chargement c) {
        try {
            c.faire();
            return null;
        } catch (Hote.Refuse e) {
            return e.getMessage();
        }
    }

    /** Chaque ligne vérifie aussi que l'hôte reste sain. */
    private static void chargements() throws IOException {
        groupe = "chargement";
        String c = refusDe(() -> Hote.chargerSous(() -> {
            Thread.sleep(60_000);
            return null;
        }, 100, Hote.FIL));
        String m = "temps maximal du chargement (100 ms) depasse : chargement arrete, rien n'est charge";
        ligne(m.equals(c) && Hote.raisonDuMalade() == null, "N01", groupe, "un chargement qui s'arrete a son"
                + " interruption, temps maximal 100 ms : " + c + " ; l'hote reste sain : " + (Hote.raisonDuMalade() == null));
        c = refusDe(() -> Hote.chargerSous(() -> {
            throw new IllegalStateException("inattendue");
        }, 2000, Hote.FIL));
        m = "erreur inattendue pendant le chargement (IllegalStateException : inattendue) : rien n'est charge";
        ligne(m.equals(c) && Hote.raisonDuMalade() == null, "N02", groupe, "une exception inattendue pendant le"
                + " chargement : " + c);
        Path d = dossier("N03", base());
        c = refusDe(() -> Hote.charger(null, PAR_DEFAUT));
        m = "dossier ou options absents (null) : rien n'est charge";
        ligne(m.equals(c), "N03", groupe, "charger(null, options) : " + c);
        c = refusDe(() -> Hote.charger(d, null));
        ligne(m.equals(c), "N04", groupe, "charger(dossier, null) : " + c);
        Hote h = null;
        try {
            h = Hote.charger(d, PAR_DEFAUT);
        } catch (Hote.Refuse e) {
            ligne(false, "N05", groupe, "module de base refuse : " + e.getMessage());
        }
        if (h != null) {
            Hote.Issue a = h.appeler(null, List.of());
            Hote.Issue b = h.appeler("GET /un", null);
            Hote.Issue e = h.appeler("GET /oui", Arrays.asList((Hote.Valeur) null));
            Hote.Issue f = h.appeler("GET /un", List.of());
            String nuls = "nom de route ou liste d'arguments absents (null)";
            ligne(a.genre().equals("avant") && nuls.equals(a.detail()), "N05", groupe, "appeler(null, []) : " + a.dire());
            ligne(b.genre().equals("avant") && nuls.equals(b.detail()), "N06", groupe, "appeler(\"GET /un\", null) : "
                    + b.dire());
            ligne(e.genre().equals("avant") && "l'argument 1 est absent (null)".equals(e.detail()), "N07", groupe,
                    "appeler(\"GET /oui\", [null]) : " + e.dire());
            ligne(f.genre().equals("rend") && Arrays.equals(f.valeurs(), new long[] {1}) && h.malade() == null, "N08",
                    groupe, "apres les trois appels nuls : GET /un " + f.dire() + " ; l'hote reste sain");
        }
        // La recherche d'une Error dans la chaîne des causes, sans allouer : enveloppée, pile épuisée selon le cas,
        // aucune, et une chaîne qui boucle (a cause de b, b cause de a) qui doit finir.
        Throwable enveloppee = new IllegalStateException("enveloppe", new RuntimeException(new OutOfMemoryError("simulee")));
        Throwable pile = new RuntimeException(new StackOverflowError());
        RuntimeException x = new RuntimeException("x");
        RuntimeException y = new RuntimeException("y", x);
        x.initCause(y);
        boolean[] vu = {Hote.estUneErreurDeLaJvm(enveloppee, false), Hote.estUneErreurDeLaJvm(enveloppee, true),
            Hote.estUneErreurDeLaJvm(pile, false), Hote.estUneErreurDeLaJvm(pile, true),
            Hote.estUneErreurDeLaJvm(new RuntimeException("rien"), true), Hote.estUneErreurDeLaJvm(x, true)};
        ligne(Arrays.equals(vu, new boolean[] {true, true, false, true, false, false}), "N09", groupe, "une Error cherchee"
                + " dans la chaine des causes : OutOfMemoryError sous deux enveloppes " + vu[0] + " (appel) et " + vu[1]
                + " (chargement) ; StackOverflowError enveloppee " + vu[2] + " pour un appel, " + vu[3] + " pour un"
                + " chargement ; aucune " + vu[4] + " ; chaine qui boucle, sans Error " + vu[5] + " (et elle finit)");
        ligne(Hote.raisonDuMalade() == null, "N10", groupe, "apres N01 a N09, l'hote est sain dans ce processus");
        groupe = "fautif";
    }

    // ------------------------------------------------------------------ P : l'état malade, dans des JVM filles

    /** Ce qu'une JVM fille a vu : bon ou non, et pourquoi. */
    private record Verdict(boolean ok, String detail) {
    }

    /**
     * L'état malade vaut pour tout le processus et ne se retire pas : chaque cas se joue dans une JVM fille, lancée ici,
     * l'une après l'autre (huit), avec un tas borné (-Xmx explicite) et 60 s au plus. La fille écrit une ligne
     * `RESULTAT`, ok ou non, dans un fichier du dossier de travail.
     */
    private static void maladies() throws IOException, InterruptedException {
        groupe = "malade";
        Path base = dossier("P00", base());
        Path code = dossier("P05", chaineAuPlafond());
        Path grand = dossier("P08", grandTexte());
        Object[][] cas = {
            {"P01", "tourne", base, 64, "un fil d'appel qui ignore l'interruption (simule)"},
            {"P02", "enveloppee", base, 64, "une OutOfMemoryError enveloppee dans une exception, pendant un appel"
                + " (simulee)"},
            {"P03", "fil", base, 64, "le fil d'un appel ne demarre pas (OutOfMemoryError de Thread.start, simulee)"},
            {"P04", "interrompu", base, 64, "l'hote interrompu pendant qu'il attend le fil d'un appel"},
            {"P05", "memoire-chargement", code, 32, "un module de 1 Mio de code, charge sous -Xmx32m : OutOfMemoryError"
                + " reelle pendant le chargement"},
            {"P06", "pile-chargement", base, 64, "la pile epuisee sur le fil du chargement (recursion Java, simulee)"},
            {"P07", "chargement-sans-fin", base, 64, "un chargement qui ignore l'interruption (simule)"},
            {"P08", "memoire-appel", grand, 48, "un texte rendu de 16 Mio, appele sous -Xmx48m : OutOfMemoryError reelle"
                + " pendant un appel"},
            {"P09", "raison-sans-memoire", base, 64, "l'hote malade, puis tout le tas pris : la raison se dit encore"
                + ""},
        };
        Path jvm = Path.of(System.getProperty("java.home"), "bin", "java.exe");
        if (!Files.isRegularFile(jvm)) {
            jvm = Path.of(System.getProperty("java.home"), "bin", "java");
        }
        for (Object[] c : cas) {
            String id = (String) c[0];
            Path sortie = travail.resolve(id + "-sortie.txt");
            ProcessBuilder pb = new ProcessBuilder(jvm.toString(), "-Xmx" + c[3] + "m", "-cp",
                    System.getProperty("java.class.path"), "EssaisHote", "--malade", (String) c[1], c[2].toString());
            pb.redirectErrorStream(true);
            pb.redirectOutput(sortie.toFile());
            long debut = System.nanoTime();
            Process p = pb.start();
            boolean fini = p.waitFor(60, TimeUnit.SECONDS);
            if (!fini) {
                p.destroyForcibly();
                p.waitFor(10, TimeUnit.SECONDS);
            }
            long ms = (System.nanoTime() - debut) / 1_000_000;
            String texte = Files.readString(sortie, StandardCharsets.ISO_8859_1);
            String resultat = null;
            for (String l : texte.split("\n")) {
                if (l.startsWith("RESULTAT\t")) {
                    resultat = l.trim();
                }
            }
            boolean ok = fini && p.exitValue() == 0 && resultat != null && resultat.startsWith("RESULTAT\tok\t");
            String vu = resultat != null ? resultat.substring(resultat.indexOf('\t', 9) + 1)
                    : fini ? "code " + p.exitValue() + ", aucune ligne RESULTAT : " + court(texte.trim())
                    : "plus de 60 s : arretee";
            ligne(ok, id, groupe, c[4] + " ; JVM fille, -Xmx" + c[3] + "m, " + ms + " ms : " + vu);
        }
        groupe = "fautif";
    }

    /** Le côté de la JVM fille : joue un cas, écrit une ligne `RESULTAT`, rend 0. */
    private static int scenario(String cas, Path d) {
        Verdict v;
        try {
            switch (cas) {
                case "tourne":
                    v = tourne(d);
                    break;
                case "enveloppee":
                    v = enveloppee(d);
                    break;
                case "fil":
                    v = filQuiNeDemarrePas(d);
                    break;
                case "interrompu":
                    v = interrompu(d);
                    break;
                case "memoire-chargement":
                    v = memoireAuChargement(d);
                    break;
                case "pile-chargement":
                    v = pileAuChargement(d);
                    break;
                case "chargement-sans-fin":
                    v = chargementSansFin(d);
                    break;
                case "memoire-appel":
                    v = memoireDansUnAppel(d);
                    break;
                case "raison-sans-memoire":
                    v = raisonSansMemoire();
                    break;
                default:
                    v = new Verdict(false, "cas inconnu : " + cas);
                    break;
            }
        } catch (Throwable e) {
            v = new Verdict(false, "exception non rattrapee dans la JVM fille : " + e);
        }
        System.out.println("RESULTAT\t" + (v.ok() ? "ok" : "non") + "\t" + Hote.texte(v.detail()));
        System.out.flush();
        return 0;
    }

    /** La raison que donne l'hôte malade, la même partout (charger, appeler, malade()). */
    private static String raison(String pourquoi, String erreur) {
        return "hote malade : " + pourquoi + (erreur == null ? "" : " (" + erreur + ")") + " ; il ne charge ni n'appelle"
                + " plus rien dans ce processus";
    }

    private static String refusDuChargement(Path d) {
        return refusDe(() -> Hote.charger(d, PAR_DEFAUT));
    }

    /**
     * Un travail qui ignore l'interruption pendant 2,5 s. Un module accepté ne devrait pas le pouvoir : le plus long
     * code droit que permettent les plafonds du binaire s'exécute en 173 à 200 ms selon le passage (C14, mesuré à vide
     * sur cette machine) ; c'est une mesure et un raisonnement, pas une preuve.
     */
    private static Hote.Issue tourneSansFin() {
        long fin = System.nanoTime() + 2_500_000_000L;
        while (System.nanoTime() < fin) {
            Thread.onSpinWait();
        }
        return Hote.Issue.de("rend", null);
    }

    private static Verdict tourne(Path d) throws Hote.Refuse {
        Hote h1 = Hote.charger(d, PAR_DEFAUT);
        Hote h2 = Hote.charger(d, PAR_DEFAUT);
        Hote.Issue i = Hote.executer(EssaisHote::tourneSansFin, 200, Hote.FIL);
        Hote.Issue a = h2.appeler("GET /un", List.of());
        Hote.Issue b = h1.appeler("GET /inconnue", List.of());
        String c = refusDuChargement(d);
        String m = raison(Hote.MALADE_TOURNE, null);
        boolean ok = i.genre().equals("temps") && i.detail().contains("tourne encore") && a.genre().equals("malade")
                && m.equals(a.detail()) && b.genre().equals("malade") && m.equals(b.detail()) && m.equals(c)
                && m.equals(h1.malade());
        return new Verdict(ok, i.dire() + " ; un AUTRE objet Hote, GET /un : " + a.dire() + " ; une route inconnue : "
                + b.dire() + " ; charger : " + c);
    }

    private static Verdict enveloppee(Path d) throws Hote.Refuse {
        Hote h = Hote.charger(d, PAR_DEFAUT);
        Hote.Issue i = Hote.executer(() -> {
            throw new IllegalStateException("enveloppe", new OutOfMemoryError("simulee"));
        }, 2000, Hote.FIL);
        Hote.Issue a = h.appeler("GET /un", List.of());
        String m = raison(Hote.MALADE_JVM_APPEL, "OutOfMemoryError");
        boolean ok = i.genre().equals("moteur") && a.genre().equals("malade") && m.equals(a.detail())
                && m.equals(refusDuChargement(d));
        return new Verdict(ok, "l'appel : " + i.dire() + " ; puis GET /un : " + a.dire());
    }

    private static Verdict filQuiNeDemarrePas(Path d) {
        Hote.Fabrique panne = (r, nom) -> new Thread(r, nom) {
            @Override
            public synchronized void start() {
                throw new OutOfMemoryError("simulee : unable to create native thread");
            }
        };
        Hote.Issue i = Hote.executer(() -> Hote.Issue.de("rend", null), 2000, panne);
        String c = refusDuChargement(d);
        String m = raison(Hote.MALADE_FIL, "OutOfMemoryError");
        boolean ok = i.genre().equals("moteur") && i.detail().startsWith("le fil de l'appel n'a pas pu demarrer"
                + " (OutOfMemoryError : simulee") && m.equals(c);
        return new Verdict(ok, "l'appel : " + i.dire() + " ; puis charger : " + c);
    }

    private static Verdict interrompu(Path d) throws Hote.Refuse {
        Hote h = Hote.charger(d, PAR_DEFAUT);
        Thread.currentThread().interrupt();
        // GET /boucle ne finit jamais seule : le fil de l'appel vit encore quand l'hôte se met à l'attendre.
        Hote.Issue i = h.appeler("GET /boucle", List.of());
        boolean drapeau = Thread.interrupted();
        Hote.Issue a = h.appeler("GET /un", List.of());
        String m = raison(Hote.MALADE_INTERROMPU, null);
        boolean ok = i.genre().equals("malade") && ("l'hote a ete interrompu pendant un appel ; " + m).equals(i.detail())
                && drapeau && a.genre().equals("malade") && m.equals(a.detail());
        return new Verdict(ok, "GET /boucle : " + i.dire() + " ; drapeau d'interruption rendu a l'appelant : " + drapeau
                + " ; puis GET /un : " + a.dire());
    }

    private static Verdict memoireAuChargement(Path d) {
        String c = refusDuChargement(d);
        String e = refusDuChargement(d);
        String m = raison(Hote.MALADE_JVM_CHARGEMENT, "OutOfMemoryError");
        boolean ok = c != null && (c.equals("erreur de la JVM pendant le chargement (OutOfMemoryError) : rien n'est"
                + " charge ; " + m) || c.startsWith("erreur de la JVM pendant le chargement, et la memoire manque"))
                && m.equals(e);
        return new Verdict(ok, "charger : " + c + " ; charger encore : " + e);
    }

    private static int profond(int n) {
        return profond(n + 1) + 1;
    }

    private static Verdict pileAuChargement(Path d) {
        String c = refusDe(() -> Hote.chargerSous(() -> {
            profond(0);
            return null;
        }, 5000, Hote.FIL));
        String m = raison(Hote.MALADE_JVM_CHARGEMENT, "StackOverflowError");
        boolean ok = ("erreur de la JVM pendant le chargement (StackOverflowError) : rien n'est charge ; " + m).equals(c)
                && m.equals(refusDuChargement(d));
        return new Verdict(ok, "le chargement : " + c);
    }

    private static Verdict chargementSansFin(Path d) {
        String c = refusDe(() -> Hote.chargerSous(() -> {
            tourneSansFin();
            return null;
        }, 200, Hote.FIL));
        String m = raison(Hote.MALADE_TOURNE, null);
        boolean ok = ("temps maximal du chargement (200 ms) depasse, et son fil tourne encore " + Hote.GRACE + " ms apres"
                + " son interruption : rien n'est charge ; " + m).equals(c) && m.equals(refusDuChargement(d));
        return new Verdict(ok, "le chargement : " + c);
    }

    private static Verdict memoireDansUnAppel(Path d) throws Hote.Refuse {
        Hote h = Hote.charger(d, PAR_DEFAUT);
        Hote.Issue i = h.appeler("GET /grand", List.of());
        Hote.Issue a = h.appeler("GET /grand", List.of());
        String m = raison(Hote.MALADE_JVM_APPEL, "OutOfMemoryError");
        boolean ok = i.genre().equals("moteur") && i.detail().contains("memoire de la JVM epuisee")
                && a.genre().equals("malade") && m.equals(a.detail()) && m.equals(refusDuChargement(d));
        return new Verdict(ok, "GET /grand : " + i.dire() + " ; puis : " + a.dire());
    }

    /** Des tableaux enchaînés, de plus en plus petits, jusqu'à ce que plus aucun ne tienne (à part : rien n'en reste ici). */
    private static Object[] toutLeTas() {
        Object[] prise = null;
        int taille = 1 << 20;
        while (taille > 0) {
            try {
                Object[] n = new Object[taille];
                n[0] = prise;
                prise = n;
            } catch (OutOfMemoryError e) {
                taille /= 2;
            }
        }
        return prise;
    }

    /**
     * Ici elle manque vraiment : le tas est pris jusqu'au dernier petit objet, puis la raison est demandée. Elle est
     * dite (la phrase déjà construite, ou la raison allouée d'avance), sans aucune Error ; la mémoire rendue, c'est la
     * phrase entière, et toujours le même objet.
     */
    private static Verdict raisonSansMemoire() {
        Hote.executer(() -> {
            throw new OutOfMemoryError("simulee");
        }, 2000, Hote.FIL);
        String sans = null;
        Error leve = null;
        Object[][] prise = {toutLeTas()};
        try {
            sans = Hote.raisonDuMalade();
        } catch (Error e) {
            leve = e;
        }
        prise[0] = null;
        System.gc();
        // La JVM peut refuser encore une allocation juste après (trop de ramasse-miettes pour rien) : quelques essais.
        String entiere = raison(Hote.MALADE_JVM_APPEL, "OutOfMemoryError");
        String apres = Hote.raisonDuMalade();
        int essais = 1;
        while (essais < 10 && !entiere.equals(apres)) {
            apres = Hote.raisonDuMalade();
            essais++;
        }
        boolean meme = apres == Hote.raisonDuMalade();
        boolean ok = leve == null && (Hote.MALADE_JVM_APPEL.equals(sans) || entiere.equals(sans)) && entiere.equals(apres)
                && meme;
        return new Verdict(ok, "sans memoire : " + (leve == null ? sans : "une Error sort (" + leve.getClass().getSimpleName()
                + ")") + " ; la memoire rendue (demande " + essais + ") : " + apres + " ; deux fois le meme objet : " + meme);
    }

    /**
     * Seize fonctions () -> i64 en chaîne, de 65 404 octets chacune : f(k) commence par appeler f(k + 1), puis fait
     * 21 800 fois `i64.const -1 ; i64.xor` (une des sept suites mesurées sur Endive seul) ; f(15) commence par
     * `i64.const 0`. Après le dernier appel, tout le code s'exécute sans un seul point où Endive regarde
     * l'interruption : le plus long trajet droit que permet une section de code de 1 Mio. Route : GET /chaine.
     */
    private static Mod chaineAuPlafond() {
        Mod m = new Mod();
        m.types.add(new Ty("-", "i64"));
        for (int k = 0; k < 16; k++) {
            ByteArrayOutputStream c = new ByteArrayOutputStream();
            if (k < 15) {
                c.write(0x10);
                c.writeBytes(u(k + 1));
            } else {
                c.write(0x42);
                c.write(0x00);
            }
            for (int j = 0; j < 21_800; j++) {
                c.write(0x42);
                c.write(0x7F);
                c.write(0x85);
            }
            c.write(0x0B);
            m.fonctions.add(new Fn(k == 0 ? "GET /chaine" : null, 0, L0, c.toByteArray(), k == 0 ? "-" : null,
                    k == 0 ? "Int" : null));
        }
        return m;
    }

    /** Une route GET /grand qui rend toute sa mémoire de 256 pages (16 Mio de NUL) comme un texte. */
    private static Mod grandTexte() {
        Mod m = new Mod();
        m.types.add(new Ty("-", "i32,i32"));
        m.memoire = new long[] {Hote.PAGES, Hote.PAGES};
        m.exporterLaMemoire = true;
        m.fonctions.add(new Fn("GET /grand", 0, L0, o(0x41, s(0), 0x41, s((long) Hote.PAGES * Hote.PAGE), 0x0B), "-",
                "Text"));
        return m;
    }

    private static long utilise() {
        Runtime r = Runtime.getRuntime();
        return r.totalMemory() - r.freeMemory();
    }

    // ------------------------------------------------------------------ CI : le compte d'instructions

    /**
     * Un module sans import ni mémoire : GET /boucle (sans fin, par br), GET /compte (n tours d'une boucle de huit
     * instructions sur une variable i32, puis 0) et GET /compte-long (m tours).
     */
    private static Mod compteur(int n, int m) {
        Mod x = new Mod();
        x.types.add(new Ty("-", "i64"));
        x.fonctions.add(new Fn("GET /boucle", 0, L0, o(0x03, 0x40, 0x0C, u(0), 0x0B, 0x42, s(0), 0x0B), "-", "Int"));
        for (int k = 0; k < 2; k++) {
            x.fonctions.add(new Fn(k == 0 ? "GET /compte" : "GET /compte-long", 0, new byte[] {0x01, 0x01, 0x7F},
                    o(0x03, 0x40, 0x20, u(0), 0x41, s(1), 0x6A, 0x21, u(0), 0x20, u(0), 0x41, s(k == 0 ? n : m), 0x49,
                    0x0D, u(0), 0x0B, 0x42, s(0), 0x0B), "-", "Int"));
        }
        return x;
    }

    /** Le plafond d'instructions que CI00 à CI03 donnent à l'hôte (chargerPourLesEssais), pour jouer le compte vite. */
    private static final long PLAFOND_D_ESSAI = 100_000_000L;

    /**
     * CI00 à CI03, sous un plafond d'essai de 100 millions (chargerPourLesEssais) et 60 s de temps maximal. CI01 : une
     * boucle sans fin est arrêtée par le compte, bien avant le temps maximal. CI02 : le coût de l'écouteur qui compte,
     * mesuré sur 3 000 000 de tours (24 millions d'instructions environ) : par l'hôte (avec l'écouteur) et par sonder
     * (sans lui), trois fois chacun, la dernière compte. CI03 : le compte est celui d'un appel, pas du processus :
     * deux appels de 7 500 000 tours (60 millions d'instructions environ chacun) passent l'un après l'autre. Puis,
     * sous le plafond que charger pose : CI04, il suit le temps maximal ; CI05, il n'arrête pas avant le temps maximal
     * un appel qui calcule ; CI06, un arbre d'appels sans branchement est interrompu par le temps, à un appel.
     */
    private static void instructions() throws IOException {
        groupe = "instructions";
        Mod c = compteur(3_000_000, 7_500_000);
        byte[] octets = c.octets();
        Path dc = dossier("CI00", octets, c.manifeste(octets));
        Hote h = null;
        try {
            h = Hote.chargerPourLesEssais(dc, temps(60_000), PLAFOND_D_ESSAI);
            ligne(h.instructionsMax() == PLAFOND_D_ESSAI, "CI00", groupe, "module qui compte (GET /boucle, GET /compte,"
                    + " GET /compte-long), temps maximal 60 000 ms, plafond d'essai de " + h.instructionsMax()
                    + " instructions : CHARGE");
        } catch (Hote.Refuse e) {
            ligne(false, "CI00", groupe, "module qui compte : REFUSE : " + e.getMessage());
            return;
        }
        Hote hc = h;
        appel("CI01", hc, "GET /boucle", rien(), "instructions", "plus de " + PLAFOND_D_ESSAI + " instructions",
                i -> i.millisecondes() < 60_000 && hc.malade() == null, "boucle sans fin sous un temps maximal de 60 s :"
                + " arretee par le compte des instructions, l'hote reste sain");
        long avec = -1;
        long sans = -1;
        boolean rendus = true;
        for (int k = 0; k < 3; k++) {
            Hote.Issue i = h.appeler("GET /compte", rien());
            rendus &= i.genre().equals("rend") && Arrays.equals(i.valeurs(), new long[] {0});
            avec = i.millisecondes();
            try {
                Hote.Issue j = Hote.sonder(octets, "GET /compte", new long[0], 60_000, null);
                rendus &= j.genre().equals("rend");
                sans = j.millisecondes();
            } catch (Hote.Refuse e) {
                rendus = false;
            }
        }
        ligne(rendus, "CI02", groupe, "GET /compte, 3 000 000 de tours (environ 24 millions d'instructions), la troisieme"
                + " fois : " + avec + " ms par l'hote, avec l'ecouteur qui compte ; " + sans + " ms par sonder, sans lui"
                + (sans > 0 ? " (rapport " + String.format(java.util.Locale.ROOT, "%.2f", (double) avec / sans) + ")" : ""));
        Hote.Issue a = h.appeler("GET /compte-long", rien());
        Hote.Issue b = h.appeler("GET /compte-long", rien());
        ligne(a.genre().equals("rend") && b.genre().equals("rend"), "CI03", groupe, "deux appels de GET /compte-long (7 500 000"
                + " tours, environ 60 millions d'instructions chacun, 120 millions a eux deux) : " + a.dire() + " en "
                + a.millisecondes() + " ms ; " + b.dire() + " en " + b.millisecondes() + " ms : le compte est celui d'un"
                + " appel");

        // Le plafond que charger pose : il suit le temps maximal.
        try {
            long[] durees = {1, 2000, 60_000};
            List<String> vus = new ArrayList<>();
            boolean ok = true;
            for (long t : durees) {
                long p = Hote.charger(dc, temps(t)).instructionsMax();
                ok &= p == t * 250_000L && p == Hote.plafondDInstructions(t);
                vus.add(t + " ms : " + p);
            }
            ligne(ok, "CI04", groupe, "le plafond d'instructions de charger suit le temps maximal, 250 000 par ms : "
                    + String.join(" ; ", vus));
        } catch (Hote.Refuse e) {
            ligne(false, "CI04", groupe, "module qui compte : REFUSE : " + e.getMessage());
        }
        Mod longue = compteur(1, 15_000_000);
        byte[] lo = longue.octets();
        try {
            Hote hl = Hote.charger(dossier("CI05", lo, longue.manifeste(lo)), temps(10_000));
            Hote.Issue i = hl.appeler("GET /compte-long", rien());
            ligne(i.genre().equals("rend") && i.millisecondes() < 10_000 && hl.malade() == null, "CI05", groupe,
                    "GET /compte-long, 15 000 000 de tours (environ 120 millions d'instructions), temps maximal 10 000 ms,"
                    + " plafond de charger (" + hl.instructionsMax() + ") : " + i.dire() + " en " + i.millisecondes()
                    + " ms : le compte n'arrete pas avant le temps maximal un appel qui calcule (un plafond fixe de 100 millions l'aurait arrete)");
        } catch (Hote.Refuse e) {
            ligne(false, "CI05", groupe, "module qui compte longtemps : REFUSE : " + e.getMessage());
        }
        Mod arbre = arbre(24, 30);
        byte[] ao = arbre.octets();
        try {
            Hote ha = Hote.charger(dossier("CI06", ao, arbre.manifeste(ao)), temps(10));
            Hote.Issue i = ha.appeler("GET /arbre", rien());
            ligne(i.genre().equals("temps") && i.detail().contains("arrete par l'interruption du fil")
                    && i.millisecondes() < 10 + Hote.GRACE && ha.malade() == null, "CI06", groupe, "un arbre d'appels sans"
                    + " branchement (24 niveaux de deux appels, 2^24 feuilles de 61 instructions, plus d'un milliard en"
                    + " tout), temps maximal 10 ms : " + i.dire() + " en " + i.millisecondes() + " ms : Endive regarde"
                    + " l'interruption aux appels, l'arbre n'est pas du code droit (C14 borne le code droit)");
        } catch (Hote.Refuse e) {
            ligne(false, "CI06", groupe, "l'arbre d'appels : REFUSE : " + e.getMessage());
        }
    }

    /**
     * Un arbre d'appels sans aucun branchement : f(k), pour k < profondeur, appelle deux fois f(k + 1) et additionne ;
     * f(profondeur) fait `feuille` fois `i64.const -1 ; i64.xor` sur 0. Route : GET /arbre, la fonction f(0).
     */
    private static Mod arbre(int profondeur, int feuille) {
        Mod m = new Mod();
        m.types.add(new Ty("-", "i64"));
        for (int k = 0; k <= profondeur; k++) {
            ByteArrayOutputStream c = new ByteArrayOutputStream();
            if (k < profondeur) {
                c.writeBytes(o(0x10, u(k + 1), 0x10, u(k + 1), 0x7C));
            } else {
                c.writeBytes(o(0x42, s(0)));
                for (int j = 0; j < feuille; j++) {
                    c.writeBytes(o(0x42, s(-1), 0x85));
                }
            }
            c.write(0x0B);
            m.fonctions.add(new Fn(k == 0 ? "GET /arbre" : null, 0, L0, c.toByteArray(), k == 0 ? "-" : null,
                    k == 0 ? "Int" : null));
        }
        return m;
    }


    /** Le numéro de GET /miroir dans les fonctions de base() : l'import hote.refuser, puis ses fonctions dans l'ordre. */
    private static final int MIROIR = 1 + 8;

    /**
     * Le module fautif de base, et un export HTTP pour chacune de ses routes, sauf `sauf` : la fonction de GET /miroir,
     * de type (i32, i32) -> (i32, i32), qui rend la zone qu'on lui donne, donc la requête telle quelle comme JSON.
     */
    private static Mod servi(String sauf) {
        Mod m = base();
        for (Fn f : base().fonctions) {
            if (f.parametres() != null && !f.export().equals(sauf)) {
                m.exportsEnPlus.add(new Exp(Hote.PREFIXE_HTTP + f.export(), 0, MIROIR));
            }
        }
        return m;
    }

    /**
     * Un petit module servi : GET /un, son export HTTP (qui rend sa zone), reserver si `reserver`, la mémoire si
     * `memoire`, l'import hote.refuser si `refus`.
     */
    private static Mod petitServi(boolean refus, boolean reserver, boolean memoire) {
        Mod m = new Mod();
        m.types.add(new Ty("-", "i64"));
        m.types.add(new Ty("i32", "-"));
        m.types.add(new Ty("i32", "i32"));
        m.types.add(new Ty("i32,i32", "i32,i32"));
        if (refus) {
            m.imports.add(new Imp("hote", "refuser", 0, 1, null));
        }
        m.fonctions.add(new Fn("GET /un", 0, L0, o(0x42, s(1), 0x0B), "-", "Int"));
        m.fonctions.add(new Fn("http GET /un", 3, L0, o(0x20, u(0), 0x20, u(1), 0x0B), null, null));
        if (reserver) {
            m.fonctions.add(new Fn("reserver", 2, L0, o(0x41, s(0), 0x0B), null, null));
        }
        if (memoire) {
            m.memoire = new long[] {1, 1};
            m.exporterLaMemoire = true;
        }
        return m;
    }

    /**
     * HX : ce que l'hôte admet des exports HTTP (la lettre H seule est prise) : l'export `http <route>` d'une route
     * qui ne lit pas la base, de type (i32, i32) -> (i32, i32), pour toutes ces routes ou pour aucune, dans un module
     * qui exporte reserver et la mémoire et importe hote.refuser. Puis l'appel, et la seconde barrière sur ce que rend
     * un module menteur : sa fonction HTTP rend la requête telle quelle, comme si c'était son JSON.
     */
    private static void servis() throws IOException {
        groupe = "http";
        Hote h = accepte("HX01", "le module fautif de base, chaque route avec son export HTTP (la fonction de GET /miroir)",
                dossier("HX01", servi(null)), PAR_DEFAUT);
        if (h != null) {
            ligne(h.serviEnHttp("GET /un") && "http".equals(h.serviceDe("GET /un")) && h.serviceDe("GET /aucune") == null
                    && !h.serviEnHttp("GET /aucune"), "HX02", groupe, "GET /un est servie en HTTP (" + h.serviceDe("GET /un")
                    + ") ; une route inconnue n'a aucun service (" + h.serviceDe("GET /aucune") + ")");
            Object[][] cas = {
                {"HX03", "GET /grand", "7", "rend", "7"},
                {"HX04", "GET /grand", "11", "hote", "n'est pas celui du type Int<0..10> : "},
                {"HX05", "GET /un", "042", "hote", "n'est pas celui du type Int : "},
                {"HX06", "GET /oui", "1", "hote", "n'est pas celui du type Bool : "},
                {"HX07", "GET /miroir", "\"abc\"", "rend", "\"abc\""},
                {"HX08", "GET /miroir", "\"abcd\"", "hote", "n'est pas celui du type Text<0..3> : "},
                {"HX09", "GET /miroir", "\"a\\u0041\"", "hote", "n'est pas celui du type Text<0..3> : "},
            };
            for (Object[] c : cas) {
                Hote.Issue i = h.appelerEnHttp((String) c[1], ((String) c[2]).getBytes(StandardCharsets.US_ASCII));
                boolean ok = i.genre().equals(c[3]) && (c[3].equals("rend")
                        ? new String(i.octets(), StandardCharsets.US_ASCII).equals(c[4]) : i.detail().contains((String) c[4]));
                ligne(ok, (String) c[0], groupe, c[1] + " par son export HTTP, qui rend la requete " + c[2] + " comme JSON : "
                        + i.dire());
            }
            Hote.Issue t = h.appelerEnHttp("GET /un", new byte[Hote.OCTETS_D_UNE_REQUETE + 1]);
            ligne(t.genre().equals("avant") && t.detail().contains("plus que " + Hote.OCTETS_D_UNE_REQUETE), "HX10", groupe,
                    "une requete de " + (Hote.OCTETS_D_UNE_REQUETE + 1) + " octets : " + t.dire());
            Hote.Issue p = h.appelerEnHttp("GET /un", new byte[Hote.OCTETS_D_UNE_REQUETE]);
            ligne(p.genre().equals("hote"), "HX10b", groupe, "une requete de " + Hote.OCTETS_D_UNE_REQUETE + " octets, au"
                    + " plafond, passe au module (qui la rend telle quelle : refusee comme JSON) : " + p.dire());
        }
        try {
            Hote sans = Hote.charger(dossier("HX11", base()), PAR_DEFAUT);
            Hote.Issue i = sans.appelerEnHttp("GET /un", new byte[0]);
            ligne(i.genre().equals("avant") && i.detail().contains("n'a pas d'export HTTP") && "aucun".equals(
                    sans.serviceDe("GET /un")), "HX11", groupe, "le module sans export HTTP : GET /un : " + i.dire()
                    + " ; service " + sans.serviceDe("GET /un"));
        } catch (Hote.Refuse e) {
            ligne(false, "HX11", groupe, "le module fautif de base refuse : " + e.getMessage());
        }
        Mod inconnue = servi(null);
        inconnue.exportsEnPlus.add(new Exp("http GET /inconnue", 0, MIROIR));
        refuse("HX12", "un export HTTP sans sa route", dossier("HX12", inconnue), PAR_DEFAUT,
                "n'est l'export HTTP d'aucune route du manifeste qui ne lit pas la base");
        Mod lit = lecture();
        lit.types.add(new Ty("i32,i32", "i32,i32"));
        lit.fonctions.add(new Fn("http GET /notes", 2, L0, o(0x20, u(0), 0x20, u(1), 0x0B), null, null));
        refuse("HX13", "l'export HTTP d'une route qui lit la base (GET /notes, connected)", dossier("HX13", lit), PAR_DEFAUT,
                "n'est l'export HTTP d'aucune route du manifeste qui ne lit pas la base");
        Mod type = servi("GET /un");
        type.exportsEnPlus.add(new Exp("http GET /un", 0, 1));
        refuse("HX14", "l'export HTTP de GET /un de type () -> (i64) (la fonction de la route)", dossier("HX14", type),
                PAR_DEFAUT, "est de type () -> (i64) ; l'hote attend (i32, i32) -> (i32, i32)");
        refuse("HX15", "toutes les routes servies sauf GET /oui", dossier("HX15", servi("GET /oui")), PAR_DEFAUT,
                "ne lit pas la base et n'a pas d'export HTTP, alors que d'autres en ont un");
        String servie = "un module servi en HTTP exporte reserver et la memoire, et importe hote.refuser";
        refuse("HX16", "un module servi sans l'import hote.refuser", dossier("HX16", petitServi(false, true, true)),
                PAR_DEFAUT, servie);
        refuse("HX17", "un module servi sans reserver", dossier("HX17", petitServi(true, false, true)), PAR_DEFAUT,
                servie);
        refuse("HX18", "un module servi sans reserver ni memoire", dossier("HX18", petitServi(true, false, false)),
                PAR_DEFAUT, servie);
        accepte("HX19", "le petit module servi complet (refuser, reserver, memoire)", dossier("HX19", petitServi(true,
                true, true)), PAR_DEFAUT);
    }


    /**
     * Chaque ligne `route` dit `connecte` ou `anonyme` ; l'hôte le lit AVANT de regarder si la route a un export HTTP,
     * et ne sert jamais sans badge une route `connecte` : ni par appeler(), ni par son export HTTP (refusé au
     * chargement), ni par le serveur (service `connecte`, donc 401). Le compilateur n'écrit aujourd'hui aucune route
     * `connected` qui ne lit pas la base (X001) : ces modules sont écrits à la main, comme le ferait un compilateur
     * qui lèverait X001 sans le reste.
     */
    private static void connectees() throws IOException {
        groupe = "connecte";
        byte[] po = petit().octets();
        String pm = petit().manifeste(po);
        String r = "route\tGET /un\t-\tInt\tanonyme\n";
        String l = "manifeste.txt, ligne ";
        refuseEnTout("CN01", "une ligne route a quatre champs (sans connecte ni anonyme)", dossier("CN01", po,
                pm.replace(r, "route\tGET /un\t-\tInt\n")), PAR_DEFAUT, l + "9 : 5 champs attendus pour `route`, 4 trouves");
        refuseEnTout("CN02", "une ligne route qui finit par autre", dossier("CN02", po, pm.replace(r,
                "route\tGET /un\t-\tInt\tautre\n")), PAR_DEFAUT, l + "9 : route GET /un : `connecte` ou `anonyme` attendu"
                + " en dernier champ, autre trouve");
        refuseEnTout("CN03", "une ligne route qui finit par Connecte (majuscule)", dossier("CN03", po, pm.replace(r,
                "route\tGET /un\t-\tInt\tConnecte\n")), PAR_DEFAUT, l + "9 : route GET /un : `connecte` ou `anonyme`"
                + " attendu en dernier champ, Connecte trouve");
        // Une route `connected` qui ne lit pas la base : chargée, jamais appelée sans identité.
        Mod pc = petit();
        pc.connectees.add("GET /un");
        Hote h = accepte("CN04", "GET /un, connecte, qui ne lit pas la base (ecrite a la main)", dossier("CN04", pc),
                PAR_DEFAUT);
        if (h != null) {
            appel("CN05", h, "GET /un", rien(), "avant", "est `connected` : l'hote ne l'appelle qu'avec une identite", null,
                    "appeler() refuse une route connecte qui ne lit pas la base");
            Hote.Issue i = h.appelerEnHttp("GET /un", new byte[0]);
            ligne(i.genre().equals("avant") && i.detail().contains("l'hote ne la sert pas sans badge")
                    && "connecte".equals(h.serviceDe("GET /un")) && !h.serviEnHttp("GET /un"), "CN06", groupe,
                    "GET /un, connecte : service " + h.serviceDe("GET /un") + " (le serveur rend 401), appelerEnHttp : "
                    + i.dire());
        } else {
            ligne(false, "CN05", groupe, "module non charge (CN04), appels non joues");
        }
        // Son export HTTP, s'il en avait un, est refusé au chargement : c'est le cas qui tombe si le compilateur
        // levait X001 sans exclure les routes `connected` de --http.
        Mod sc = petitServi(true, true, true);
        sc.connectees.add("GET /un");
        refuse("CN07", "l'export HTTP de GET /un, connecte, qui ne lit pas la base", dossier("CN07", sc), PAR_DEFAUT,
                "export refuse par l'hote : http GET /un est l'export HTTP d'une route `connected`, que l'hote ne sert pas"
                        + " sans badge");
        // Toutes ou aucune : une route `connecte` n'a pas d'export HTTP, les autres en ont un ; chargé.
        Mod tc = servi("GET /un");
        tc.connectees.add("GET /un");
        Hote ht = accepte("CN08", "le module fautif de base servi, sauf GET /un, connecte", dossier("CN08", tc), PAR_DEFAUT);
        if (ht != null) {
            ligne("connecte".equals(ht.serviceDe("GET /un")) && "http".equals(ht.serviceDe("GET /grand")), "CN09", groupe,
                    "GET /un : " + ht.serviceDe("GET /un") + " ; GET /grand : " + ht.serviceDe("GET /grand"));
        } else {
            ligne(false, "CN09", groupe, "module non charge (CN08)");
        }
        // La ligne route et la ligne lecture disent la même chose.
        Mod le = lecture();
        byte[] lo = le.octets();
        String lm = le.manifeste(lo);
        String rc = "route\tGET /notes\t-\tList<Note>\tconnecte\n";
        String lc = "lecture\tGET /notes\tNote.all\tconnecte\n";
        refuse("CN10", "la route dit anonyme, sa lecture connecte", dossier("CN10", lo, lm.replace(rc,
                "route\tGET /notes\t-\tList<Note>\tanonyme\n"), le.schema), PAR_DEFAUT, "manifeste.txt incoherent : la"
                + " route GET /notes est anonyme sur sa ligne route, connecte sur sa ligne lecture");
        refuse("CN11", "la route dit connecte, sa lecture anonyme", dossier("CN11", lo, lm.replace(lc,
                "lecture\tGET /notes\tNote.all\tanonyme\n"), le.schema), PAR_DEFAUT, "manifeste.txt incoherent : la route"
                + " GET /notes est connecte sur sa ligne route, anonyme sur sa ligne lecture");
    }

    // ------------------------------------------------------------------ EC : ce que l'hôte admet d'un module qui écrit

    /** Les lignes `ecriture` que le compilateur écrit pour exemples\base\notes-ecriture.lg (POST et DELETE /notes). */
    private static final String CREATION_DE_NOTE = "ecriture\tPOST /notes\tNote.create\tid:Id,title:Text<1..200>,"
            + "public:Bool,author:Ref<User>\tauthor\t2252\tINSERT INTO \"public\".\"Note\" (\"id\", \"title\","
            + " \"public\", \"author\") VALUES (?, ?, ?, ?)";
    private static final String SUPPRESSION_DE_NOTE = "ecriture\tDELETE /notes\tNote.delete\tid:Id\t-\t1070\tDELETE"
            + " FROM ONLY \"public\".\"Note\" WHERE \"id\" = ?";

    /**
     * Le module de deux routes qui écrivent, écrit ici à la main comme le compilateur l'écrit pour `POST /notes`
     * (Note.create { author: me, title: title, public: public }) et `DELETE /notes` (Note.delete(id)) : hote.refuser,
     * hote.Note.create, hote.Note.delete (chacun s'il est demandé), les portes JSON des deux routes, de type (i32, i32)
     * -> (i64, i64), reserver, une page de mémoire exportée ; le manifeste porte ses lignes `ecriture` et `role`, et un
     * schema.sql d'essai. Les portes ne lisent pas le corps : elles appellent leur import avec des valeurs fixes (ces
     * essais n'ont pas de base ; ceux de la base, hote\base\EssaisEcriture.java, jouent les modules du compilateur).
     * `GET /ecrit` : une route qui n'écrit pas et appelle pourtant hote.Note.create, ce que le compilateur n'écrit
     * jamais.
     */
    private static Mod ecrit(boolean refuser, boolean creer, boolean supprimer) {
        Mod m = new Mod();
        m.types.add(new Ty("i32", "-"));
        m.types.add(new Ty("i32,i32,i32", "i64,i64"));
        m.types.add(new Ty("i64,i64", "i64,i64"));
        m.types.add(new Ty("i32,i32", "i64,i64"));
        m.types.add(new Ty("i32", "i32"));
        m.types.add(new Ty("-", "i64"));
        int k = 0;
        if (refuser) {
            m.imports.add(new Imp("hote", "refuser", 0, 0, null));
            k++;
        }
        int creation = -1;
        int suppression = -1;
        if (creer) {
            m.imports.add(new Imp("hote", "Note.create", 0, 1, null));
            creation = k++;
        }
        if (supprimer) {
            m.imports.add(new Imp("hote", "Note.delete", 0, 2, null));
            suppression = k++;
        }
        byte[] constantes = o(0x42, s(0), 0x42, s(0), 0x0B);
        m.fonctions.add(new Fn("POST /notes", 3, L0, creation < 0 ? constantes : o(0x41, s(0), 0x41, s(1), 0x41, s(1),
                0x10, u(creation), 0x0B), "title:Text<1..200>,public:Bool", "Ref<Note>"));
        m.fonctions.add(new Fn("DELETE /notes", 3, L0, suppression < 0 ? constantes : o(0x42, s(1), 0x42, s(2), 0x10,
                u(suppression), 0x0B), "id:Ref<Note>", "Ref<Note>"));
        m.fonctions.add(new Fn("reserver", 4, L0, o(0x41, s(0), 0x0B), null, null));
        m.memoire = new long[] {1, 1};
        m.exporterLaMemoire = true;
        m.schema = "-- schema d'essai des ecritures (EssaisHote, EC)\n".getBytes(StandardCharsets.US_ASCII);
        if (creer) {
            m.lignesEnPlus.add(CREATION_DE_NOTE);
        }
        if (supprimer) {
            m.lignesEnPlus.add(SUPPRESSION_DE_NOTE);
        }
        m.lignesEnPlus.add("role\tdv_app");
        m.connectees.add("POST /notes");
        m.connectees.add("DELETE /notes");
        return m;
    }

    /**
     * EC : ce que l'hôte admet d'un module qui écrit, sans base. Chaque entrée nouvelle de la liste blanche des
     * imports (hote.<Table>.create, hote.<Table>.delete) a son essai, accepté du type que donnent ses colonnes, refusé
     * d'un autre type ou sans sa ligne `ecriture` ; les lignes `ecriture` lues strictement et confrontées aux routes ;
     * l'export d'une route qui écrit est sa porte JSON, jamais un export HTTP ; puis les appels que l'hôte refuse sans
     * base, et l'import d'écriture appelé hors de la route qui écrit.
     */
    private static void ecritures(Path racine) throws IOException {
        groupe = "ecriture";
        Mod e = ecrit(true, true, true);
        byte[] eo = e.octets();
        String em = e.manifeste(eo);
        Path d = dossier("EC01", e);
        Hote h = accepte("EC01", "le module de POST /notes (hote.Note.create) et DELETE /notes (hote.Note.delete), leurs"
                + " lignes ecriture et son role", d, PAR_DEFAUT);
        String li = "manifeste.txt, ligne ";
        String cr = CREATION_DE_NOTE + "\n";
        String su = SUPPRESSION_DE_NOTE + "\n";
        String ro = "role\tdv_app\n";
        String rp = "route\tPOST /notes\ttitle:Text<1..200>,public:Bool\tRef<Note>\tconnecte\n";
        String rd = "route\tDELETE /notes\tid:Ref<Note>\tRef<Note>\tconnecte\n";
        Object[][] cas = {
            {"EC02", "hote.Note.create d'un autre type, (i32, i32, i32, i32) -> (i64, i64)", em.replace("Note.create\t"
                    + "fonction\ti32,i32,i32\t", "Note.create\tfonction\ti32,i32,i32,i32\t"), "import inconnu de l'hote :"
                    + " hote.Note.create : fonction (i32, i32, i32, i32) -> (i64, i64) ; l'hote ne fournit que"
                    + " hote.refuser"},
            {"EC03", "hote.Note.delete d'un autre type, (i64) -> (i64, i64)", em.replace("Note.delete\tfonction\ti64,i64\t",
                    "Note.delete\tfonction\ti64\t"), "import inconnu de l'hote : hote.Note.delete : fonction (i64) -> (i64,"
                    + " i64)"},
            {"EC04", "hote.Note.create qui rend une seule valeur, (i32, i32, i32) -> (i64)", em.replace("Note.create\t"
                    + "fonction\ti32,i32,i32\ti64,i64", "Note.create\tfonction\ti32,i32,i32\ti64"), "import inconnu de"
                    + " l'hote : hote.Note.create : fonction (i32, i32, i32) -> (i64)"},
            {"EC05", "hote.Note.create sans sa ligne ecriture", em.replace(cr, ""), "import inconnu de l'hote :"
                    + " hote.Note.create"},
            {"EC06", "hote.Note.delete sans sa ligne ecriture", em.replace(su, ""), "import inconnu de l'hote :"
                    + " hote.Note.delete"},
            {"EC07", "un import hote.Note.update (aucune ligne ecriture ne le nomme)", em.replace("import\thote\t"
                    + "Note.delete", "import\thote\tNote.update"), "import inconnu de l'hote : hote.Note.update"},
            {"EC08", "les lignes ecriture dans l'autre ordre", em.replace(cr + su, su + cr), "les imports d'ecriture"
                    + " (Note.create, Note.delete) ne sont pas les lignes ecriture du manifeste, une par import, dans leur"
                    + " ordre (Note.delete, Note.create)"},
            {"EC09", "l'ecriture nommee Note.update", em.replace(cr, cr.replace("\tNote.create\t", "\tNote.update\t")),
                li + "17 : la modification Note.update n'a pas, dans cet ordre, sa cle, au moins une colonne changee et la"
                    + " date de la modification"},
            {"EC10", "la creation avec RETURNING", em.replace(cr, cr.replace("VALUES (?, ?, ?, ?)", "VALUES (?, ?, ?, ?)"
                    + " RETURNING \"id\"")), li + "17 : le texte de l'ecriture Note.create n'est pas celui que l'hote"
                    + " refait"},
            {"EC11", "la suppression sans WHERE", em.replace(su, su.replace(" WHERE \"id\" = ?", "")), li + "18 : le texte"
                    + " de l'ecriture Note.delete n'est pas celui que l'hote refait"},
            {"EC12", "la suppression d'une autre table (Share), sous l'import Note.delete", em.replace(su, su.replace(
                    "\"public\".\"Note\"", "\"public\".\"Share\"")), li + "18 : le texte de l'ecriture Note.delete n'est"
                    + " pas celui que l'hote refait"},
            {"EC13", "la cle hors de la tete des colonnes", em.replace(cr, cr.replace("id:Id,title:Text<1..200>",
                    "title:Text<1..200>,id:Id").replace("(\"id\", \"title\"", "(\"title\", \"id\"")), li + "17 : la"
                    + " premiere colonne de l'ecriture Note.create n'est pas sa cle Id"},
            {"EC14", "une colonne Email ecrite", em.replace(cr, cr.replace("title:Text<1..200>", "title:Email")), li
                    + "17 : colonne Email dans l'ecriture Note.create : le compilateur n'ecrit pas une table qui a un Email"
                    + " (X001)"},
            {"EC15", "la colonne de me d'un autre type, Ref<Note>", em.replace(cr, cr.replace("author:Ref<User>",
                    "author:Ref<Note>")), li + "17 : les colonnes de me (author) ne sont pas les dernieres colonnes de"
                    + " l'ecriture Note.create, dans le meme ordre, de type Ref<User>"},
            {"EC16", "la colonne de me qui n'est pas la derniere (title)", em.replace(cr, cr.replace("\tauthor\t2252",
                    "\ttitle\t2252")), li + "17 : les colonnes de me (title) ne sont pas les dernieres colonnes de"
                    + " l'ecriture Note.create"},
            {"EC17", "la suppression qui lie une colonne a me", em.replace(su, su.replace("\tid:Id\t-\t", "\tid:Id\tid\t")),
                li + "18 : la suppression Note.delete a d'autres colonnes que sa cle"},
            {"EC18", "la suppression de deux colonnes", em.replace(su, su.replace("\tid:Id\t", "\tid:Id,author:Ref<User>"
                    + "\t")), li + "18 : la suppression Note.delete a d'autres colonnes que sa cle"},
            {"EC19", "un plafond du corps de 2253 octets (2252 attendus)", em.replace("\t2252\t", "\t2253\t"), "le plafond"
                    + " du corps de POST /notes est de 2253 octets, ses parametres en donnent 2252 (l'hote le refait)"},
            {"EC20", "un plafond du corps de 0 octet", em.replace("\t1070\t", "\t0\t"), "le plafond du corps de DELETE"
                    + " /notes est de 0 octets, ses parametres en donnent 1070"},
            {"EC21", "un plafond du corps au-dela de la memoire de l'hote", em.replace("\t1070\t", "\t999999999\t"), li
                    + "18 : plafond du corps de 999999999 octets pour Note.delete"},
            {"EC22", "la route POST /notes sans connected", em.replace(rp, rp.replace("\tconnecte\n", "\tanonyme\n")),
                "la route POST /notes ecrit et n'est pas `connected` : le compilateur ne l'ecrit pas (S015), l'hote"
                    + " n'ecrit jamais sans utilisateur"},
            {"EC23", "la route DELETE /notes sans connected", em.replace(rd, rd.replace("\tconnecte\n", "\tanonyme\n")),
                "la route DELETE /notes ecrit et n'est pas `connected`"},
            {"EC24", "la route POST /notes qui rend Int", em.replace(rp, rp.replace("\tRef<Note>\t", "\tInt\t")), "la"
                    + " route POST /notes (title: Text<1..200>, public: Bool) -> Int ecrit la table Note : une route qui"
                    + " ecrit rend Ref<Note>, la cle de la ligne ecrite"},
            {"EC25", "la route DELETE /notes qui rend Ref<User>", em.replace(rd, rd.replace("\tRef<Note>\tconnecte",
                    "\tRef<User>\tconnecte")), "ecrit la table Note : une route qui ecrit rend Ref<Note>"},
            {"EC26", "la route DELETE /notes qui recoit Ref<User>", em.replace(rd, rd.replace("id:Ref<Note>",
                    "id:Ref<User>")), "supprime dans Note : le compilateur ne lui donne qu'un parametre, Ref<Note>, la cle a"
                    + " supprimer"},
            {"EC27", "la route DELETE /notes qui recoit deux parametres", em.replace(rd, rd.replace("id:Ref<Note>",
                    "id:Ref<Note>,n:Int")), "supprime dans Note : le compilateur ne lui donne qu'un parametre"},
            {"EC28", "les lignes ecriture des deux routes echangees (POST /notes supprime, DELETE /notes cree)",
                em.replace(cr, cr.replace("\tPOST /notes\t", "\tDELETE /notes\t")).replace(su, su.replace(
                    "\tDELETE /notes\t", "\tPOST /notes\t")), "la route POST /notes a l'ecriture Note.delete : le"
                    + " compilateur ecrit une creation (create) pour POST, une modification (update) pour"
                        + " PATCH, une suppression (delete) pour DELETE"},
            {"EC29", "l'export de POST /notes du type de ses parametres, (i32, i32, i32) -> (i64, i64)", em.replace(
                    "export\tPOST /notes\tfonction\ti32,i32\t", "export\tPOST /notes\tfonction\ti32,i32,i32\t"),
                "la route POST /notes (title: Text<1..200>, public: Bool) -> Ref<Note> demande un export de type (i32,"
                    + " i32) -> (i64, i64) (sa porte JSON)"},
            {"EC30", "sans la ligne role", em.replace(ro, ""), "des routes ecrivent, sans la ligne role"},
            {"EC31", "Ref<Note> en parametre d'une route qui n'ecrit pas (GET)", em.replace(rd, rd + "route\tGET /lu\t"
                    + "id:Ref<Note>\tInt\tanonyme\n"), li + "17 : type inconnu (Ref<Note>) : Int, Int<a..b>, Bool, Text ou"
                    + " Text<a..b>"},
            {"EC32", "une route PUT /notes", em.replace(rd, rd + "route\tPUT /notes\t-\tInt\tconnecte\n"), li + "17 :"
                    + " route PUT /notes : le compilateur n'ecrit que des routes GET, POST, PATCH et DELETE"},
            {"EC33", "List<Note> rendu par une route qui ecrit", em.replace(rd, rd.replace("\tRef<Note>\tconnecte",
                    "\tList<Note>\tconnecte")), li + "16 : type inconnu (List<Note>) : Int, Int<a..b>, Bool, Text ou"
                    + " Text<a..b>, ou Ref<Table> (une route qui ecrit)"},
            // la suppression s'écrit `DELETE FROM ONLY` ; sans ONLY, elle toucherait une table héritière.
            {"EC55", "la suppression sans ONLY", em.replace(su, su.replace("DELETE FROM ONLY ",
                    "DELETE FROM ")), li + "18 : le texte de l'ecriture Note.delete n'est pas celui que l'hote refait"},
            {"EC56", "le parametre title de POST /notes en Text<1..300>, pour la colonne title en Text<1..200>", em.replace(rp, rp.replace("title:Text<1..200>", "title:Text<1..300>")).replace("\t2252\t",
                    "\t2852\t"), "la colonne title (Text<1..200>) de l'ecriture Note.create n'a aucun parametre de la"
                    + " route POST /notes (title: Text<1..300>, public: Bool) -> Ref<Note> dont le type tienne dans le"
                    + " sien"},
            {"EC56b", "le parametre title en Text<0..200> (le meme plafond du corps), pour la colonne en Text<1..200>",
                em.replace(rp, rp.replace("title:Text<1..200>", "title:Text<0..200>")), "la colonne title"
                    + " (Text<1..200>) de l'ecriture Note.create n'a aucun parametre de la route POST /notes (title:"
                    + " Text<0..200>, public: Bool) -> Ref<Note> dont le type tienne dans le sien"},
        };
        for (Object[] c : cas) {
            String id = (String) c[0];
            refuse(id, (String) c[1], dossier(id, eo, (String) c[2], e.schema), PAR_DEFAUT, (String) c[3]);
        }
        // la clé de la suppression dans le chemin (les refus du manifeste : LM23), et la route qu'une adresse atteint
        // (Hote.cibleDe) : le chemin fixe par égalité, le motif par son préfixe, octet pour octet, et le dernier segment, rendu
        // tel quel, ni décodé ni mis en minuscules.
        Mod parChemin = ecrit(true, true, true);
        Fn suppression = parChemin.fonctions.get(1);
        parChemin.fonctions.set(1, new Fn("DELETE /notes/:id", suppression.type(), suppression.locaux(), suppression.code(),
                suppression.parametres(), suppression.resultat()));
        parChemin.lignesEnPlus.set(1, SUPPRESSION_DE_NOTE.replace("DELETE /notes", "DELETE /notes/:id").replace("\t1070\t",
                "\t36\t"));
        parChemin.connectees.remove("DELETE /notes");
        parChemin.connectees.add("DELETE /notes/:id");
        Hote hc = accepte("EC69", "le module de POST /notes et de DELETE /notes/:id (hote.Note.delete, un segment de 36"
                + " octets)", dossier("EC69", parChemin), PAR_DEFAUT);
        if (hc != null) {
            String u = "11111111-1111-1111-1111-111111111111";
            String[][] cibles = {{"POST /notes", "POST /notes", null}, {"DELETE /notes/" + u, "DELETE /notes/:id", u},
                {"DELETE /notes/x", "DELETE /notes/:id", "x"}, {"DELETE /notes/:id", "DELETE /notes/:id", ":id"},
                {"DELETE /notes/%2D", "DELETE /notes/:id", "%2D"}, {"DELETE /notes/ABC", "DELETE /notes/:id", "ABC"},
                {"DELETE /notes", null, null}, {"DELETE /notes/", null, null}, {"DELETE /notes/" + u + "/", null, null},
                {"DELETE /notes/x/" + u, null, null}, {"DELETE //notes/" + u, null, null}, {"DELETE /Notes/" + u, null, null},
                {"DELETE /note/" + u, null, null}, {"GET /notes/" + u, null, null}, {"POST /notes/" + u, null, null},
                {"delete /notes/" + u, null, null}, {"DELETE", null, null}, {"", null, null}, {null, null, null}};
            List<String> ecarts = new ArrayList<>();
            for (String[] x : cibles) {
                Hote.Cible vu = hc.cibleDe(x[0]);
                if (x[1] == null ? vu != null : vu == null || !x[1].equals(vu.nom()) || !java.util.Objects.equals(x[2],
                        vu.segment())) {
                    ecarts.add(x[0] + " : " + vu);
                }
            }
            String tu = String.valueOf(hc.cibleDe("DELETE /notes/" + u));
            Hote.Creation sansBadge = hc.supprimerEnHttp("DELETE /notes/:id", "s", "j", new byte[36], true, l -> true);
            ligne(ecarts.isEmpty() && !tu.contains(u) && tu.contains("segment de 36 caracteres")
                    && hc.supprimeParChemin("DELETE /notes/:id") && !hc.supprimeParChemin("POST /notes")
                    && !h.supprimeParChemin("DELETE /notes") && !hc.supprimeParChemin(null)
                    && hc.octetsDuCorpsDe("DELETE /notes/:id") <= 0 && "connecte".equals(hc.serviceDe("DELETE /notes/:id"))
                    && !hc.reglesControlees() && sansBadge.issue().genre().equals("avant"), "EC70", groupe, "Hote.cibleDe,"
                    + " la route qu'une adresse atteint, " + cibles.length + " adresses : ecarts " + ecarts + " ; ecrite, une"
                    + " cible ne montre pas son segment : " + tu + " ; ne supprime par son chemin que DELETE /notes/:id (et ni"
                    + " POST /notes, ni DELETE /notes du module de EC01) ; sans badge, supprimerEnHttp : " + sansBadge);
        }
        // Les variantes du module : sans hote.refuser, sans reserver ni mémoire, une seule route, une ligne de trop.
        Mod sansRefus = ecrit(false, true, true);
        refuse("EC34", "sans l'import hote.refuser", dossier("EC34", sansRefus), PAR_DEFAUT, "une route ecrit, et le"
                + " module n'importe pas hote.refuser (sa porte JSON refuse un corps fautif)");
        Mod sansMemoire = ecrit(true, false, true);
        sansMemoire.fonctions.remove(0);
        sansMemoire.fonctions.remove(sansMemoire.fonctions.size() - 1);
        sansMemoire.exporterLaMemoire = false;
        sansMemoire.connectees.remove("POST /notes");
        refuse("EC35", "DELETE /notes seule, sans reserver ni memoire exportes", dossier("EC35", sansMemoire), PAR_DEFAUT,
                "une route ecrit, reserver et memoire doivent etre exportes (le corps JSON y est place)");
        Mod sansSchema = ecrit(true, true, true);
        sansSchema.schema = null;
        refuse("EC36", "sans schema.sql (empreinte schema.sql aucun)", dossier("EC36", sansSchema), PAR_DEFAUT,
                "une route ecrit, et le manifeste ne donne pas l'empreinte de schema.sql");
        Mod sansLigne = ecrit(true, false, true);
        refuse("EC37", "POST /notes sans ligne ecriture ni import (DELETE /notes la sienne)", dossier("EC37", sansLigne),
                PAR_DEFAUT, "la route POST /notes (title: Text<1..200>, public: Bool) -> Ref<Note> ecrit (POST, PATCH ou DELETE),"
                + " sans ligne ecriture");
        Mod sansImport = ecrit(true, true, false);
        sansImport.lignesEnPlus.add(1, SUPPRESSION_DE_NOTE);
        refuse("EC38", "la ligne ecriture de Note.delete sans son import", dossier("EC38", sansImport), PAR_DEFAUT,
                "les imports d'ecriture (Note.create) ne sont pas les lignes ecriture du manifeste, une par import, dans"
                + " leur ordre (Note.create, Note.delete)");
        Mod grand = ecrit(true, true, true);
        Fn porte = grand.fonctions.get(0);
        grand.fonctions.set(0, new Fn(porte.export(), porte.type(), porte.locaux(), porte.code(),
                "title:Text<1..20000>,public:Bool", porte.resultat()));
        grand.lignesEnPlus.set(0, CREATION_DE_NOTE.replace("title:Text<1..200>", "title:Text<1..20000>")
                .replace("\t2252\t", "\t121052\t"));
        refuse("EC39", "un corps de 121052 octets au plus (Text<1..20000>) dans une page de memoire", dossier("EC39",
                grand), PAR_DEFAUT, "la memoire de 1 page(s) ne tient pas le corps JSON d'une route qui ecrit (121052"
                + " octets au plus)");
        grand.memoire = new long[] {2, 2};
        accepte("EC40", "le meme, avec deux pages de memoire", dossier("EC40", grand), PAR_DEFAUT);
        Mod http = ecrit(true, true, true);
        http.exportsEnPlus.add(new Exp("http POST /notes", 0, http.importees()));
        refuse("EC41", "un export HTTP de la porte de POST /notes", dossier("EC41", http), PAR_DEFAUT, "export refuse par"
                + " l'hote : http POST /notes est l'export HTTP d'une route qui ecrit, que l'hote ne sert pas en HTTP");
        Mod lit = ecrit(true, true, true);
        // Les deux résultats de l'import vont dans deux locaux i64 (local.set) : l'hôte n'admet pas drop, que le
        // compilateur n'émet pas.
        lit.fonctions.add(new Fn("GET /ecrit", 5, new byte[] {0x01, 0x02, 0x7E}, o(0x41, s(0), 0x41, s(1), 0x41, s(1),
                0x10, u(1), 0x21, u(0), 0x21, u(1), 0x42, s(0), 0x0B), "-", "Int"));
        Hote hl = accepte("EC42", "GET /ecrit, une route qui n'ecrit pas, et appelle hote.Note.create (ecrite a la main)",
                dossier("EC42", lit), PAR_DEFAUT);
        appel("EC43", hl, "GET /ecrit", rien(), "hote", "ecriture de Note hors de l'appel de la route qui l'ecrit", null,
                "une route qui n'ecrit pas ne peut pas ecrire : l'import refuse d'etre joue");

        // Les appels qu'il refuse sans base.
        appel("EC44", h, "POST /notes", rien(), "avant", "la route POST /notes ecrit dans la base : l'hote minimal ne"
                + " l'appelle qu'avec une identite d'essai, dans le banc de l'etape 6", null, "appeler() (public) refuse une"
                + " route qui ecrit");
        Hote hb = h == null ? null : auBanc("EC45", "le module de EC01", d, PAR_DEFAUT);
        if (h != null && hb != null) {
            java.util.UUID a = java.util.UUID.fromString("11111111-1111-1111-1111-111111111111");
            byte[] corps = a("{\"title\":\"t\",\"public\":true}");
            Hote.Issue i = hb.ecrireSousUneIdentiteDEssai("POST /notes", a, corps);
            ligne(i.genre().equals("avant") && i.detail().contains("aucune base n'est branchee"), "EC45", groupe,
                    "POST /notes sous une identite d'essai, sans base branchee (hote charge pour le banc) : " + i.dire());
            i = hb.ecrireSousUneIdentiteDEssai("POST /notes", null, corps);
            ligne(i.genre().equals("avant") && i.detail().contains("elle exige un utilisateur connecte"), "EC46", groupe,
                    "POST /notes sans identite : " + i.dire());
            i = hb.ecrireSousUneIdentiteDEssai("POST /notes", a, new byte[2253]);
            ligne(i.genre().equals("avant") && i.detail().contains("corps de 2253 octets, plus que le plafond de la route"
                    + " (2252 octets)"), "EC47", groupe, "POST /notes avec un corps de 2253 octets : " + i.dire());
            i = hb.ecrireSousUneIdentiteDEssai("GET /notes", a, corps);
            ligne(i.genre().equals("avant") && i.detail().contains("aucune route GET /notes dans ce module"), "EC48",
                    groupe, "ecrireSousUneIdentiteDEssai d'une route absente : " + i.dire());
            i = hb.appelerSousUneIdentiteDEssai("DELETE /notes", a);
            ligne(i.genre().equals("avant") && i.detail().contains("ecrit dans la base : elle s'appelle par"
                    + " ecrireSousUneIdentiteDEssai"), "EC49", groupe, "appelerSousUneIdentiteDEssai d'une route qui ecrit : "
                    + i.dire());
            Hote.Issue p1 = h.ecrireSousUneIdentiteDEssai("POST /notes", a, corps);
            Hote.Issue p2 = h.appelerSousUneIdentiteDEssai("DELETE /notes", a);
            ligne(p1.genre().equals("avant") && Hote.HORS_DU_BANC.equals(p1.detail()) && p2.genre().equals("avant")
                    && Hote.HORS_DU_BANC.equals(p2.detail()) && !h.chargePourLeBanc() && hb.chargePourLeBanc(), "EC57",
                    groupe, "les deux entrees d'essai a identite libre sur l'hote charge par Hote.charger (celui du serveur"
                    + " et de la ligne de commande) : " + p1.dire() + " ; " + p2.dire());
            ligne("connecte".equals(h.serviceDe("POST /notes")) && "connecte".equals(h.serviceDe("DELETE /notes"))
                    && !h.serviEnHttp("POST /notes"), "EC50", groupe, "le service de POST /notes : " + h.serviceDe(
                    "POST /notes") + ", de DELETE /notes : " + h.serviceDe("DELETE /notes") + " (le serveur rend 401)");
            String refus;
            try {
                h.brancher(null);
                refus = "branche";
            } catch (Hote.Refuse x) {
                refus = x.getMessage();
            }
            ligne(refus.equals("aucune connexion donnee (null) : l'hote refuse de demarrer"), "EC51", groupe,
                    "brancher(null) d'un module qui ecrit sans lire : " + refus + " (il a une base a brancher)");
        } else {
            ligne(false, "EC45", groupe, "module non charge (EC01), appels non joues");
        }
        Path dp = dossier("EC52", petit());
        Hote hp = accepte("EC52", "le petit module, sans ecriture", dp, PAR_DEFAUT);
        Hote hpb = hp == null ? null : auBanc("EC53", "le petit module", dp, PAR_DEFAUT);
        if (hpb != null) {
            Hote.Issue i = hpb.ecrireSousUneIdentiteDEssai("GET /un", java.util.UUID.fromString(
                    "11111111-1111-1111-1111-111111111111"), new byte[0]);
            ligne(i.genre().equals("avant") && i.detail().contains("la route GET /un n'ecrit pas dans la base"), "EC53",
                    groupe, "ecrireSousUneIdentiteDEssai d'une route qui n'ecrit pas : " + i.dire());
        }
        ligne(Hote.octetsDuCorps(new Hote.Route("POST /x", List.of(new Hote.Parametre("t", new Hote.TypeDeRoute('T',
                true, 0, Long.MAX_VALUE / 2, "Text<0..4611686018427387903>"))), new Hote.TypeDeRoute('R', false, 0, 0,
                "Ref<X>"), true)) == Long.MAX_VALUE, "EC54", groupe, "le plafond d'un corps au-dela de 64 bits (un Text de"
                + " 2^62 caracteres) : Long.MAX_VALUE, sans debordement");
        String serveur = Files.readString(racine.resolve("hote").resolve("Serveur.java"), StandardCharsets.UTF_8);
        String hote = Files.readString(racine.resolve("hote").resolve("Hote.java"), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        Pattern noms = Pattern.compile("\\b(chargerPourLeBanc|chargerPourLesEssais|chargerAvec|chargerIci"
                + "|appelerSousUneIdentiteDEssai|ecrireSousUneIdentiteDEssai)\\b");
        int dansServeur = 0;
        Matcher ms = noms.matcher(serveur);
        while (ms.find()) {
            dansServeur++;
        }
        List<String> appels = new ArrayList<>();
        Matcher mh = Pattern.compile("\\b(chargerPourLeBanc|chargerPourLesEssais|chargerAvec|chargerIci"
                + "|appelerSousUneIdentiteDEssai|ecrireSousUneIdentiteDEssai)\\(").matcher(hote);
        while (mh.find()) {
            String avant = hote.substring(hote.lastIndexOf('\n', mh.start()) + 1, mh.start());
            if (!avant.matches("\\s*(?:(?:private |public )?static Hote|Issue) ")) {
                appels.add(mh.group(1) + " (" + avant.trim() + ")");
            }
        }
        List<String> attendus = List.of("chargerAvec (return)", "chargerAvec (return)", "chargerIci (return"
                + " chargerSous(() ->)", "chargerIci (return chargerSous(() ->)");
        boolean publicSansBanc = hote.contains("public static Hote charger(Path dossier, Options options) throws Refuse {\n"
                + "        return chargerAvec(dossier, options, false);\n    }");
        boolean bancSeul = hote.contains("static Hote chargerPourLeBanc(Path dossier, Options options) throws Refuse {\n"
                + "        return chargerAvec(dossier, options, true);\n    }");
        ligne(dansServeur == 0 && appels.equals(attendus) && publicSansBanc && bancSeul, "EC58", groupe, "lu dans le"
                + " source : hote\\Serveur.java nomme " + dansServeur + " fois les chargements pour un banc"
                + " ou les entrees d'essai ; hote\\Hote.java les appelle hors de leurs declarations : " + appels + " (les"
                + " seuls attendus : charger et chargerPourLeBanc par chargerAvec, chargerAvec et chargerPourLesEssais"
                + " par chargerIci) ; charger passe false : " + publicSansBanc + ", chargerPourLeBanc true : " + bancSeul);
        String[] reserves = {"GET /badge", "GET /badge/x", "POST /badge/login", "DELETE /badge/logout"};
        for (String r : reserves) {
            Mod m = petit();
            m.fonctions.add(new Fn(r, 0, L0, o(0x42, s(1), 0x0B), "-", "Int"));
            refuse("EC59", "une route " + r + " ecrite a la main dans le manifeste", dossier("EC59-" + reserves.length
                    + "-" + java.util.Arrays.asList(reserves).indexOf(r), m), PAR_DEFAUT, "route " + r + " : le chemin"
                    + " /badge et ceux qui sont dessous sont reserves aux routes fixes de l'hote");
        }
        Mod voisins = petit();
        voisins.fonctions.add(new Fn("GET /badges", 0, L0, o(0x42, s(2), 0x0B), "-", "Int"));
        voisins.fonctions.add(new Fn("GET /Badge", 0, L0, o(0x42, s(3), 0x0B), "-", "Int"));
        voisins.fonctions.add(new Fn("GET /x/badge", 0, L0, o(0x42, s(4), 0x0B), "-", "Int"));
        accepte("EC60", "temoin de EC59 : GET /badges, GET /Badge et GET /x/badge (les octets compares tels quels, ni"
                + " casse ni prefixe sans barre)", dossier("EC60", voisins), PAR_DEFAUT);
        compteCourt();
        apresCoup();
        // lu dans le source : le serveur ne nomme ni les accesseurs du banc ni la fabrique des sessions ; dans l'hôte,
        // Sessions.ouvrir n'est appelée que par connecter ; les quatre accesseurs rendent null hors du banc (BD55, dans
        // EssaisComptes, le joue sur un hôte chargé par Hote.charger).
        Matcher interdits = Pattern.compile("\\b(sessions\\(\\)|empreintes\\(\\)|limiteur\\(\\)|baseDuBadge\\(\\)"
                + "|quota\\(\\)|pageSurDesLignes|lireUnePagePourLeBanc|pidsDesAppels|ouvrir\\(|new Sessions|SousUneIdentiteDEssai|chargerPourLeBanc|chargerPourLesEssais"
                + "|Sessions\\.|trouver\\(|chercher\\(|jetonValide\\(|jetonDe\\(|fermerToutesDe\\(|apresLaValidation)")
                .matcher(serveur);
        List<String> vusDansLeServeur = new ArrayList<>();
        while (interdits.find()) {
            vusDansLeServeur.add(interdits.group(1));
        }
        int ouvertures = 0;
        Matcher mo = Pattern.compile("\\bsessions\\.ouvrir\\(").matcher(hote);
        while (mo.find()) {
            ouvertures++;
        }
        int dansConnecter = hote.indexOf("    private IssueDuBadge connecter(String a, String cleA, byte[] motDePasse, String"
                + " deLAppareil, String presentee) {");
        int dEntree = hote.indexOf("    IssueDuBadge connecter(byte[] courriel, byte[] motDePasse, String appareil, String"
                + " presentee) {");
        String partie = "connecter(a, cleA, motDePasse, deLAppareil, presentee)";
        int dePartie = hote.indexOf(partie);
        int finDeConnecter = dansConnecter < 0 ? -1 : hote.indexOf("\n    }\n", dansConnecter);
        int laSeule = hote.indexOf("sessions.ouvrir(");
        boolean seulDansConnecter = ouvertures == 1 && dansConnecter > 0 && laSeule > dansConnecter
                && laSeule < finDeConnecter && dEntree > 0 && dePartie > dEntree
                && dePartie < hote.indexOf("\n    }\n", dEntree) && hote.indexOf(partie, dePartie + 1) < 0;
        boolean gardes = hote.contains("    synchronized Base baseDuBadge() {\n        return banc ? baseDuBadge : null;\n")
                && hote.contains("    Sessions sessions() {\n        return banc ? sessions : null;\n")
                && hote.contains("    Empreintes empreintes() {\n        return banc ? empreintes : null;\n")
                && hote.contains("    Limiteur limiteur() {\n        return banc ? limiteur : null;\n")
                && hote.contains("    Quota quota() {\n        return banc ? quota : null;\n");
        ligne(vusDansLeServeur.isEmpty() && seulDansConnecter && gardes, "EC61", groupe, "lu dans le source : hote\\Serveur.java nomme " + vusDansLeServeur + " parmi sessions(), empreintes(), limiteur(),"
                + " baseDuBadge(), quota(), ouvrir(, new Sessions, les entrees d'essai, les chargements pour un banc et"
                + " apresLaValidation (aucun attendu) ; hote\\Hote.java appelle sessions.ouvrir( " + ouvertures + " fois,"
                + " dans connecter"
                + " seulement : " + seulDansConnecter + " ; les cinq accesseurs rendent null hors du banc : " + gardes);
        String sv = serveur.replace("\r\n", "\n");
        int declaration = sv.indexOf("private static void lireLeCorps(");
        int connexion = sv.indexOf("    private Fin connexion(");
        int finDeConnexion = connexion < 0 ? -1 : sv.indexOf("\n    }\n", connexion);
        int creation = sv.indexOf("    private Fin creation(");
        int finDeCreation = creation < 0 ? -1 : sv.indexOf("\n    }\n", creation);
        // Unisson : l'inscription est la seconde route qui lit une adresse et un mot de passe, par le même lecteur.
        int inscription = sv.indexOf("    private Fin inscription(");
        int finDInscription = inscription < 0 ? -1 : sv.indexOf("\n    }\n", inscription);
        boolean effacee = inscription > 0 && dansUnFinally(sv.substring(inscription, finDInscription),
                "java.util.Arrays.fill(corps, (byte) 0);");
        List<Integer> lectures = new ArrayList<>();
        Matcher ml = Pattern.compile("\\blireLeCorps\\(").matcher(sv);
        while (ml.find()) {
            lectures.add(ml.start());
        }
        List<Integer> lecteurs = new ArrayList<>();
        Matcher mj = Pattern.compile("\\blireLaConnexion\\(").matcher(sv);
        while (mj.find()) {
            lecteurs.add(mj.start());
        }
        int dansHote = 0;
        Matcher mk = Pattern.compile("\\blireLaConnexion\\(").matcher(hote);
        while (mk.find()) {
            dansHote++;
        }
        List<Integer> appelsDeLecture = new ArrayList<>(lectures);
        appelsDeLecture.remove(Integer.valueOf(declaration + 20));
        boolean uneLecture = declaration > 0 && lectures.size() == 4 && appelsDeLecture.size() == 3 && effacee
                && appelsDeLecture.stream().filter(x -> x > inscription && x < finDInscription).count() == 1
                && appelsDeLecture.stream().filter(x -> x > connexion && x < finDeConnexion).count() == 1
                && appelsDeLecture.stream().filter(x -> x > creation && x < finDeCreation).count() == 1;
        boolean unLecteur = lecteurs.size() == 2 && lecteurs.stream().filter(x -> x > connexion && x < finDeConnexion).count() == 1
                && lecteurs.stream().filter(x -> x > inscription && x < finDInscription).count() == 1
                && dansHote == 1;
        ligne(uneLecture && unLecteur, "EC62", groupe, "lu dans le source :"
                + " hote\\Serveur.java nomme lireLeCorps " + lectures.size() + " fois (sa declaration, un appel dans la"
                + " route de connexion, un dans celle d'inscription, qui efface le corps, et un dans Serveur.creation, rien d'autre : " + uneLecture + ") et"
                + " Hote.lireLaConnexion " + lecteurs.size() + " fois (dans ces deux routes seulement : " + unLecteur
                + ") ; hote\\Hote.java ne fait que le declarer (" + dansHote + " occurrence)");
        // lu dans le source : lireLaTete efface le tableau de la tête lue (l'en-tête Cookie) dans un finally qui couvre le
        // retour et tous les refus ; ecrire efface, chacun dans un finally, les octets de la tête écrite (un Set-Cookie) et ceux
        // que le client envoie en trop (jeté).
        String lt = methodeDuSource(sv, "    private Tete lireLaTete(");
        String ec = methodeDuSource(sv, "    private void ecrire(");
        int retour = lt.indexOf("return controler(");
        boolean teteLue = dansUnFinally(lt, "java.util.Arrays.fill(b, (byte) 0);") && retour > 0
                && retour < lt.lastIndexOf("} finally {") && lt.indexOf("try {") < lt.indexOf("throw new Rejet(");
        boolean teteEcrite = dansUnFinally(ec, "java.util.Arrays.fill(tete, (byte) 0);");
        boolean jeteEffacee = dansUnFinally(ec, "java.util.Arrays.fill(jete, (byte) 0);");
        ligne(teteLue && teteEcrite && jeteEffacee, "EC63", groupe, "lu dans le source : hote\\Serveur.java"
                + " efface le tableau de la tete lue dans un finally de lireLaTete, qui couvre le retour et les refus : "
                + teteLue + " ; ecrire efface dans un finally les octets de la tete ecrite : " + teteEcrite + ", et ce que"
                + " le client envoie en trop (jete) : " + jeteEffacee + " (les String restent)");
        String code = sansCommentaires(sv, true);
        String avecTextes = sansCommentaires(sv, false);
        List<Membre> mbs = code == null || avecTextes == null ? List.of() : membres(code);
        Membre mEcriture = seul(mbs, "ecriture");
        Membre mRoute = seul(mbs, "routeConnectee");
        Membre mCreation = seul(mbs, "creation");
        boolean lisible = mEcriture != null && mRoute != null && mCreation != null;
        boolean garde = false;
        boolean unPassage = false;
        boolean laSuppression = false;
        Map<String, List<String>> endroits = new LinkedHashMap<>();
        List<String> valeurs = new ArrayList<>();
        List<String> declarations = new ArrayList<>();
        List<String> statiques = new ArrayList<>();
        int references = -1;
        if (lisible) {
            int ouvre = code.indexOf('{', mEcriture.debut());
            Matcher g = Pattern.compile("\\{\\s*if\\s*\\(\\s*journalEnEchec\\s*\\(\\s*\\)\\s*\\)\\s*\\{\\s*return\\s+new\\s+Fin\\s*\\("
                    + "\\s*503\\s*,\\s*generique\\s*\\(\\s*503\\s*\\)\\s*,\\s*sansCache\\s*\\(\\s*\\)\\s*,\\s*\"").matcher(code);
            g.region(ouvre, mEcriture.fin());
            if (g.lookingAt() && avecTextes.startsWith("\"journal\"", g.end() - 1)) {
                // La fin de l'instruction : la parenthèse de `new Fin(` refermée, `;`, et l'accolade du `if`.
                int profondeur = 1;
                int k = g.end();
                while (k < mEcriture.fin() && profondeur > 0) {
                    char x = code.charAt(k++);
                    profondeur += x == '(' ? 1 : x == ')' ? -1 : 0;
                }
                Matcher f = Pattern.compile("\\s*;\\s*\\}").matcher(code);
                f.region(k, mEcriture.fin());
                garde = profondeur == 0 && f.lookingAt();
            }
            unPassage = compte(code, "\\becriture\\s*\\(") == 2 && compte(code, "\\bcreation\\s*\\(") == 2
                    && compte(code, "::\\s*(?:ecriture|creation)\\b") == 0
                    && unSeulDans(code, mRoute, "\\bif\\s*\\(\\s*ecrit\\s*\\)\\s*\\{\\s*return\\s+ecriture\\s*\\(\\s*t\\s*,\\s*cible"
                    + "\\s*,\\s*c\\s*,\\s*jeton\\s*,\\s*in\\s*,\\s*debut\\s*\\)\\s*;\\s*\\}")
                    && unSeulDans(avecTextes, mRoute, "\\bboolean\\s+ecrit\\s*=\\s*!\\s*t\\s*\\.\\s*methode\\s*\\(\\s*\\)\\s*\\."
                    + "\\s*equals\\s*\\(\\s*\"GET\"\\s*\\)\\s*;")
                    && unSeulDans(code, mEcriture, "\\breturn\\s+creation\\s*\\(\\s*t\\s*,\\s*cible\\s*,\\s*cookie\\s*,\\s*jeton"
                    + "\\s*,\\s*plafond\\s*,\\s*in\\s*,\\s*debut\\s*\\)\\s*;")
                    && !code.substring(mCreation.debut(), mCreation.fin()).contains("journalEnEchec")
                    // un PATCH répond 501 sans les règles contrôlées, avant le seul appel de création.
                    && normalise(avecTextes.substring(mEcriture.debut(), mEcriture.fin())).matches(".* boolean modifie = t\\.methode"
                    + "\\(\\)\\.equals\\(\"PATCH\"\\); long plafond = modifie \\|\\| t\\.methode\\(\\)\\.equals\\(\"POST\"\\) \\? "
                    + "hote\\.octetsDuCorpsDe\\(nom\\) : -1; if \\(modifie && !hote\\.reglesControlees\\(\\)\\) \\{ return new Fin\\(501, "
                    + "[^;]*; \\} if \\(plafond > 0\\) \\{ return creation\\(.*");
            // la suppression, la seule issue d'ecriture après ses deux 501 ; les commandes.
            Membre mSuppression = seul(mbs, "suppression");
            Membre mExecuter = null;
            for (Membre x : mbs) {
                if (x.nom().equals("executer") && code.substring(x.debut(), x.fin()).contains("commander")) {
                    mExecuter = x;
                }
            }
            laSuppression = mSuppression != null && mExecuter != null && compte(code, "\\bsuppression\\s*\\(") == 2
                    && compte(code, "::\\s*(?:suppression|commander|commande)\\b") == 0
                    && normalise(avecTextes.substring(mEcriture.debut(), mEcriture.fin())).matches(".* if \\(!t\\.methode\\(\\)"
                    + "\\.equals\\(\"DELETE\"\\) \\|\\| !hote\\.supprimeParChemin\\(nom\\)\\) \\{ return new Fin\\(501, [^;]*;"
                    + " \\} if \\(!hote\\.reglesControlees\\(\\)\\) \\{ return new Fin\\(501, [^;]*; \\} return suppression\\(t,"
                    + " cible, cookie, jeton\\); \\}")
                    && compte(code, "\\bcommander\\s*\\(") == 2 && compte(code, "\\bcommande\\s*\\(") == 2
                    && unSeulDans(code, mExecuter, "\\bv\\s*\\.\\s*commander\\s*\\(\\s*entree\\s*\\)\\s*;");
            // Un nom après `hote.` : une méthode appelée, mais aussi un champ ; `<` : un appel à types explicites.
            Matcher ma = Pattern.compile("\\bhote\\s*\\.\\s*([A-Za-z_$][A-Za-z0-9_$]*|<)").matcher(code);
            while (ma.find()) {
                endroits.computeIfAbsent(membreDe(mbs, ma.start()), x -> new ArrayList<>()).add(ma.group(1));
            }
            Matcher mv = Pattern.compile("(?<![\\w$])hote(?![\\w$])(?!\\s*\\.)").matcher(code);
            while (mv.find()) {
                valeurs.add(membreDe(mbs, mv.start()));
            }
            Matcher md = Pattern.compile("\\bHote\\s+([A-Za-z_$][A-Za-z0-9_$]*)").matcher(code);
            while (md.find()) {
                declarations.add(membreDe(mbs, md.start()) + " " + md.group(1));
            }
            Matcher mt = Pattern.compile("\\bHote\\s*\\.\\s*(?:[A-Z][A-Za-z0-9_$]*\\s*\\.\\s*)*([a-z_$][A-Za-z0-9_$]*)\\s*\\(")
                    .matcher(code);
            while (mt.find()) {
                String ou = membreDe(mbs, mt.start());
                String nom = mt.group(1);
                if (!nom.equals("texte") && !(nom.equals("lireLaConnexion") && (ou.equals("connexion") || ou.equals("inscription")))
                        && !(nom.equals("charger") && ou.equals("executer"))
                        && !(nom.equals("estMalade") && ou.equals("traiter"))
                        && !(nom.equals("raisonDuMalade") && ou.equals("malade"))) {
                    statiques.add(ou + " " + nom);
                }
            }
            references = compte(code, "\\b[Hh]ote\\s*::");
            Matcher mb = Pattern.compile("\\bBase\\b").matcher(code);
            while (mb.find()) {
                if (!membreDe(mbs, mb.start()).equals("executer")) {
                    statiques.add(membreDe(mbs, mb.start()) + " Base");
                }
            }
        }
        Map<String, List<String>> endroitsAttendus = new LinkedHashMap<>();
        endroitsAttendus.put("Serveur", List.of("aUnBadge"));
        // un module avec badge ne se sert pas sans l'état partagé (etatPret). Unisson : la page et les inscriptions, contrôlées
        // au démarrage ; la lecture sans compte n'écrit rien ; l'inscription écrit un compte, et contrôle elle-même le journal
        // (lu plus bas).
        endroitsAttendus.put("demarrer", List.of("aUnBadge", "cibleDe", "aUnBadge", "routes", "serviceDe", "aUnBadge",
                "manifesteParEmpreinte", "aUnBadge", "etatPret"));
        endroitsAttendus.put("methodesDe", List.of("aUnBadge", "routes"));
        endroitsAttendus.put("traiter", List.of("cibleDe", "serviceDe", "appelerEnHttp"));
        endroitsAttendus.put("connexion", List.of("octetsDeLaConnexion", "badgeEnPause", "aDeLaPlacePour", "clesDeLaConnexion",
                "connecter"));
        endroitsAttendus.put("inscription", List.of("octetsDeLaConnexion", "badgeEnPause", "clesDeLaConnexion", "fauteDuCompte",
                "placeDInscription", "creerUnCompte"));
        endroitsAttendus.put("deconnexion", List.of("deconnecterEnHttp"));
        endroitsAttendus.put("jetonDuBadge", List.of("jetonDeLaSession"));
        endroitsAttendus.put("routeConnectee", List.of("baseEnPause", "controlerLaSession"));
        // une lecture servie ; elle n'écrit rien dans la base et ne passe pas par le contrôle du journal.
        endroitsAttendus.put("lecture", List.of("lecturePasServie", "lireEnHttp"));
        endroitsAttendus.put("lectureSansCompte", List.of("lecturePasServie", "baseEnPause", "lireSansCompte"));
        endroitsAttendus.put("ecriture", List.of("octetsDuCorpsDe", "reglesControlees", "supprimeParChemin", "reglesControlees"));
        endroitsAttendus.put("suppression", List.of("supprimerEnHttp"));
        // rend les secondes lignes du journal ; ni ne compte, ni n'écrit, ni ne ferme rien.
        endroitsAttendus.put("noterApresCoup", List.of("lignesApresCoup"));
        endroitsAttendus.put("commande", List.of("fermerToutesLesSessions", "fermerLesSessionsDeLAdresse"));
        endroitsAttendus.put("creation", List.of("peutCreer", "corpsNonRecu", "corpsNonRecu", "creerEnHttp", "modifierEnHttp"));
        // L'hôte comme valeur, `this.hote` et `v.hote` compris (`var x = this.hote` n'était pas compté) : le champ ; dans le
        // constructeur, le paramètre, les deux côtés de l'affectation, methodesDe(hote) ; dans les trois demarrer, trois
        // paramètres, deux appels de l'un à l'autre, la comparaison à null, new Serveur(hote, ...) ; le paramètre de methodesDe.
        // Les déclarations de ce type : les mêmes, et la variable de la ligne de commande.
        List<String> valeursAttendues = List.of("-", "Serveur", "Serveur", "Serveur", "Serveur", "Serveur", "Serveur", "demarrer", "demarrer", "demarrer",
                "demarrer", "demarrer", "demarrer", "demarrer", "demarrer", "demarrer", "methodesDe");
        List<String> declarationsAttendues = List.of("- hote", "Serveur hote", "Serveur hote", "demarrer hote", "demarrer hote",
                "demarrer hote", "demarrer hote", "methodesDe hote", "executer h");
        ligne(lisible && garde && unPassage && laSuppression && endroits.equals(endroitsAttendus) && valeurs.equals(valeursAttendues)
                && declarations.equals(declarationsAttendues) && statiques.isEmpty() && references == 0, "EC64", groupe,
                "garde de structure, lue dans le source sans ses commentaires ni ses textes (la"
                + " preuve du comportement est JE14, par HTTP) : le source lu : " + lisible + " ; Serveur.ecriture commence"
                + " par le controle du journal, et le seul enonce de ce if est le 503 journal : " + garde + " ; ecriture"
                + " appelee une fois, dans routeConnectee sous if (ecrit), ecrit vrai pour toute methode autre que GET,"
                + " creation une fois, dans ecriture, sans le controle du journal, aucune par reference : " + unPassage
                + " ; la suppression, une fois, la fin d'ecriture, apres ses deux 501 (le chemin, puis les regles), et"
                + " les commandes lancees par la seule ligne de commande : " + laSuppression
                + " ; les methodes de l'hote, chacune dans la methode du serveur attendue : " + (endroits.equals(
                endroitsAttendus) ? "oui (" + endroits.size() + " methodes du serveur)" : "NON, " + endroits)
                + " ; l'hote nomme comme valeur : " + (valeurs.equals(valeursAttendues) ? "aux " + valeurs.size()
                + " places connues" : "AILLEURS, " + valeurs) + " ; les declarations de type Hote : "
                + (declarations.equals(declarationsAttendues) ? "les " + declarations.size() + " connues" : "D'AUTRES, "
                + declarations) + " ; ses methodes statiques, et la classe Base, hors de leur place : " + statiques
                + " ; references hote:: ou Hote:: : " + references);
        gardesDeLHote(hote, h, hb);
        groupe = "fautif";
    }

    /**
     * `source` : le source de Hote.java (fins de ligne `\n`) ; `h`, chargé par Hote.charger ; `hb`, pour un banc.
     */
    private static void gardesDeLHote(String source, Hote h, Hote hb) {
        String code = sansCommentaires(source, true);
        List<Membre> mbs = code == null ? List.of() : membres(code);
        // joué : l'hôte de Hote.charger (celui du serveur et de la ligne de commande) refuse le point d'essai, l'hôte du banc
        // l'accepte (null : aucun travail).
        String horsDuBanc = "non joue (module non charge)";
        String auBanc = "non joue (module non charge)";
        if (h != null && hb != null) {
            try {
                h.apresLaValidation(() -> {
                    throw new IllegalStateException("un travail d'essai pose hors du banc (EC65)");
                });
                horsDuBanc = "accepte";
            } catch (IllegalStateException x) {
                horsDuBanc = "refuse : " + x.getMessage();
            }
            try {
                hb.apresLaValidation(null);
                auBanc = "accepte";
            } catch (IllegalStateException x) {
                auBanc = "refuse : " + x.getMessage();
            }
        }
        // Et lu : le champ n'est affecté que dans cette méthode, après la garde, et lu que dans jouerUneEcriture.
        Membre pose = seul(mbs, "apresLaValidation");
        boolean garde = pose != null && normalise(code.substring(pose.debut(), pose.fin())).matches("void apresLaValidation"
                + "\\(Runnable travail\\) \\{ if \\(!banc\\) \\{ throw new IllegalStateException\\([\" +]*\\); \\}"
                + " apresLaValidation = travail; \\}");
        List<String> nommes = new ArrayList<>();
        if (code != null) {
            Matcher m = Pattern.compile("\\bapresLaValidation\\b").matcher(code);
            while (m.find()) {
                nommes.add(membreDe(mbs, m.start()));
            }
        }
        boolean unEcrivainUnLecteur = nommes.equals(List.of("-", "apresLaValidation", "apresLaValidation",
                "jouerUneEcriture"));
        ligne(horsDuBanc.contains("cet hote n'a pas ete charge pour un banc") && auBanc.equals("accepte") && garde
                && unEcrivainUnLecteur, "EC65", groupe, "le point d'essai Hote.apresLaValidation, sur l'hote"
                + " charge par Hote.charger : " + horsDuBanc + " ; sur celui du banc : " + auBanc + " ; lu dans le source,"
                + " la garde if (!banc) avant l'affectation, qui est la seule : " + garde + " ; le champ nomme (sa"
                + " declaration, sa methode et l'affectation, une lecture dans jouerUneEcriture) : " + nommes);

        // lu dans le source : l'état malade se teste par estMalade(), qui n'alloue rien ; raisonDuMalade(), qui construit un
        // texte, ne sert qu'à dire la raison.
        Membre malade = seul(mbs, "estMalade");
        boolean sansAllouer = malade != null && normalise(code.substring(malade.debut(), malade.fin())).equals("static"
                + " boolean estMalade() { return malade != null; }");
        int testsQuiAllouent = code == null ? -1 : compte(code, "\\braisonDuMalade\\s*\\(\\s*\\)\\s*[!=]=\\s*null\\b");
        Membre jouer = seul(mbs, "jouerUneEcriture");
        String corps = jouer == null ? "" : normalise(code.substring(jouer.debut(), jouer.fin()));
        boolean dansLEcriture = compte(corps, "\\bif \\(estMalade\\(\\)\\) \\{") == 1 && !corps.contains("raisonDuMalade");
        ligne(sansAllouer && testsQuiAllouent == 0 && dansLEcriture, "EC66", groupe, "lu dans le source :"
                + " Hote.estMalade() ne fait que comparer a null : " + sansAllouer + " ; tests de l'etat malade qui"
                + " construisent la raison (raisonDuMalade() compare a null) : " + testsQuiAllouent + " ; le controle"
                + " d'avant le COMMIT, dans jouerUneEcriture, par estMalade() : " + dansLEcriture);

        // point 3, lu dans le source : le Jouee d'un succès est alloué avant le COMMIT, et entre le retour de b.valider() et
        // `return validee;` il n'y a que le point d'essai.
        boolean apresLeCommit = occurrences(corps, "Jouee validee = new Jouee(issue, null); try { b.valider(); Runnable essai"
                + " = apresLaValidation; if (essai != null) { essai.run(); } return validee; } catch (Base.Refus r) {") == 1
                && occurrences(corps, "b.valider()") == 1;
        ligne(apresLeCommit, "EC67", groupe, "lu dans le source : dans jouerUneEcriture, ce que rend une"
                + " validation reussie est alloue avant b.valider(), appele une fois, et rien entre son retour et return"
                + " validee, hors du point d'essai : " + apresLeCommit);

        long[] haute = {0x1111222233334444L, 0x5555666677778888L};
        java.util.UUID cle = new java.util.UUID(haute[0], haute[1]);
        java.util.UUID qui = java.util.UUID.fromString("22222222-2222-2222-2222-222222222222");
        Hote.Issue rendue = Hote.Issue.rend(haute, null);
        Hote.Issue sansMemoire = Hote.Issue.de("malade", "une Error pendant la validation (EC68)");
        Hote.Issue panne = Hote.Issue.de("base", "une panne pendant la validation (EC68)");
        Object[][] cas = {
            {Base.VALIDATION_FAITE, sansMemoire, "rend", true, Hote.CAUSE_VALIDEE_PUIS_MALADE},
            {Base.VALIDATION_REFUSEE, panne, "base", false, Hote.CAUSE_VALIDATION_REFUSEE},
            {Base.VALIDATION_PAS_PARTIE, panne, "base", false, Hote.CAUSE_VALIDATION_PAS_PARTIE},
            {Base.VALIDATION_PAS_DEMANDEE, sansMemoire, "malade", false, Hote.CAUSE_VALIDATION_PAS_PARTIE},
            {Base.VALIDATION_INCONNUE, sansMemoire, "malade", true, Hote.CAUSE_VALIDATION_INCONNUE},
            {Base.VALIDATION_INCONNUE, panne, "inconnue", true, Hote.CAUSE_VALIDATION_INCONNUE},
            {99, sansMemoire, "malade", true, Hote.CAUSE_VALIDATION_INCONNUE},
            {-1, panne, "inconnue", true, Hote.CAUSE_VALIDATION_INCONNUE}
        };
        List<String> vues = new ArrayList<>();
        boolean toutes = true;
        try {
            Class<?> jouee = Class.forName("Hote$Jouee");
            java.lang.reflect.Constructor<?> fabrique = jouee.getDeclaredConstructor(Hote.Issue.class, String.class,
                    Hote.Issue.class, int.class);
            fabrique.setAccessible(true);
            java.lang.reflect.Method apres = Hote.class.getDeclaredMethod("creationApresLaValidation", Hote.Issue.class,
                    java.util.UUID.class, jouee);
            apres.setAccessible(true);
            for (Object[] c : cas) {
                Hote.Creation r = (Hote.Creation) apres.invoke(null, c[1], qui, fabrique.newInstance(c[1], null, rendue, c[0]));
                String l = r.ligne("POST /notes");
                boolean bon = r.issue().genre().equals(c[2]) && r.cause() == (Integer) c[4] && qui.equals(r.identite())
                        && ((Boolean) c[3] ? cle.equals(r.cle()) : r.cle() == null)
                        && (!"inconnue".equals(c[2]) || panne.detail().equals(r.issue().detail()))
                        && l.contains((Integer) c[4] == Hote.CAUSE_VALIDATION_INCONNUE ? " cle ?" + cle + " " : (Boolean) c[3]
                        ? " cle " + cle + " " : " cle - ");
                toutes &= bon;
                vues.add(c[0] + (c[1] == sansMemoire ? " sous une Error" : "") + " : " + l.substring(l.indexOf(" cle ") + 1)
                        .replace(cle.toString(), "<la cle>") + (bon ? "" : " (PAS CELLE ATTENDUE)"));
            }
        } catch (ReflectiveOperationException x) {
            toutes = false;
            vues.add("reflexion impossible : " + x);
        }
        ligne(toutes && vues.size() == cas.length, "EC68", groupe, "Hote.creationApresLaValidation jouee seule, une fois par valeur de Base.validation (0 pas demandee, 1"
                + " faite, 2 pas partie, 3 refusee, 4 inconnue), et pour deux valeurs que rien ne nomme : " + vues);
    }

    /**
     * EC63 : le texte d'une méthode d'un source (fins de ligne `\n`), de `debut` (sa déclaration, indentée de quatre
     * espaces) à la première ligne `    }` qui suit ; "" si elle n'y est pas.
     */
    private static String methodeDuSource(String source, String debut) {
        int d = source.indexOf(debut);
        int f = d < 0 ? -1 : source.indexOf("\n    }\n", d);
        return d < 0 || f < 0 ? "" : source.substring(d, f + 6);
    }

    /**
     * EC63 : vrai si cette instruction est une seule fois dans le texte de la méthode, et dans le bloc d'un `finally` :
     * après le dernier `} finally {` qui la précède, sans que ce bloc soit refermé avant elle.
     */
    private static boolean dansUnFinally(String methode, String instruction) {
        int k = methode.indexOf(instruction);
        if (k < 0 || methode.indexOf(instruction, k + 1) >= 0) {
            return false;
        }
        int f = methode.lastIndexOf("} finally {", k);
        if (f < 0) {
            return false;
        }
        int profondeur = 0;
        for (int i = f + "} finally {".length(); i < k; i++) {
            char c = methode.charAt(i);
            profondeur += c == '{' ? 1 : c == '}' ? -1 : 0;
            if (profondeur < 0) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------- lire un source Java pour une garde de structure (EC64 à EC67)

    /**
     * Un source, ses échappements d'unité de code (une barre inverse, un ou plusieurs u, quatre chiffres hexadécimaux)
     * traduits, comme le compilateur Java le fait avant tout le reste (JLS 3.3 : une barre précédée d'un nombre pair de
     * barres) : sans cela, un nom, une fin de commentaire ou un guillemet écrits ainsi tromperaient la lecture. null si
     * l'un est mal formé (le compilateur le refuse aussi).
     */
    private static String echappementsTraduits(String source) {
        StringBuilder s = new StringBuilder(source.length());
        int barres = 0;
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c != '\\' || barres % 2 == 1 || i + 1 >= source.length() || source.charAt(i + 1) != 'u') {
                barres = c == '\\' ? barres + 1 : 0;
                s.append(c);
                i++;
                continue;
            }
            int k = i + 1;
            while (k < source.length() && source.charAt(k) == 'u') {
                k++;
            }
            int unite = 0;
            for (int n = 0; n < 4; n++) {
                char x = k < source.length() ? source.charAt(k++) : ' ';
                int chiffre = x < 128 ? Character.digit(x, 16) : -1;
                if (chiffre < 0) {
                    return null;
                }
                unite = 16 * unite + chiffre;
            }
            s.append((char) unite);
            barres = 0;
            i = k;
        }
        return s.toString();
    }

    /**
     * Le code d'un source Java (ses échappements traduits), à la même place, sans ses commentaires, remplacés par des
     * espaces (les fins de ligne gardées), ni, si `textesAussi`, le contenu de ses chaînes et de ses caractères (les
     * guillemets gardés). null si un commentaire ou un texte n'est pas refermé, ou à la rencontre d'un bloc de texte
     * (trois guillemets), que les sources de l'hôte n'emploient pas : la garde tombe, elle ne devine pas.
     */
    private static String sansCommentaires(String source, boolean textesAussi) {
        String t = echappementsTraduits(source);
        if (t == null) {
            return null;
        }
        StringBuilder s = new StringBuilder(t.length());
        int i = 0;
        while (i < t.length()) {
            char c = t.charAt(i);
            int fin = i + 1;
            if (t.startsWith("//", i)) {
                while (fin < t.length() && t.charAt(fin) != '\n' && t.charAt(fin) != '\r') {
                    fin++;
                }
                s.append(" ".repeat(fin - i));
            } else if (t.startsWith("/*", i)) {
                fin = t.indexOf("*/", i + 2) + 2;
                if (fin < 2) {
                    return null;
                }
                for (int k = i; k < fin; k++) {
                    s.append(t.charAt(k) == '\n' ? '\n' : ' ');
                }
            } else if (c == '"' || c == '\'') {
                while (fin < t.length() && t.charAt(fin) != c && t.charAt(fin) != '\n' && t.charAt(fin) != '\r') {
                    fin += t.charAt(fin) == '\\' ? 2 : 1;
                }
                if (fin >= t.length() || t.charAt(fin) != c || t.startsWith("\"\"\"", i)) {
                    return null;
                }
                fin++;
                s.append(c).append(textesAussi ? " ".repeat(fin - i - 2) : t.substring(i + 1, fin - 1)).append(c);
            } else {
                s.append(c);
            }
            i = fin;
        }
        return s.toString();
    }

    /** Un membre d'un type : son nom (`-` pour un champ ou un bloc d'initialisation) et sa place dans le code. */
    private record Membre(String nom, int debut, int fin) {
        boolean contient(int k) {
            return k >= debut && k < fin;
        }
    }

    /**
     * Les membres du premier type d'un code sans commentaires ni textes (sansCommentaires), dans l'ordre : chacun va de
     * la fin du précédent à son accolade fermante, ou à son `;` (un champ, qui porte un `=` hors de toute parenthèse,
     * toujours à son `;`). Le nom est le mot qui précède la première parenthèse de l'en-tête, annotations retirées (une
     * méthode, un constructeur, un record), sinon celui qui suit class, interface ou enum.
     */
    private static List<Membre> membres(String code) {
        List<Membre> r = new ArrayList<>();
        int debut = code.indexOf('{') + 1;
        int accolades = 0;
        int parentheses = 0;
        int entete = -1;
        boolean champ = false;
        for (int i = debut; debut > 0 && i < code.length(); i++) {
            char c = code.charAt(i);
            boolean dehors = accolades == 0 && parentheses == 0;
            parentheses += c == '(' ? 1 : c == ')' ? -1 : 0;
            champ |= dehors && c == '=';
            entete = dehors && entete < 0 && (c == '{' || c == ';') ? i : entete;
            if (c == '}' && accolades == 0) {
                break;
            }
            accolades += c == '{' ? 1 : c == '}' ? -1 : 0;
            if (accolades == 0 && parentheses == 0 && (c == ';' || c == '}' && !champ)) {
                String avant = code.substring(debut, entete).replaceAll("@\\s*[\\w$.]+(?:\\s*\\([^()]*\\))?", " ");
                Matcher m = Pattern.compile("([A-Za-z_$][\\w$]*)\\s*\\(|\\b(?:class|interface|enum)\\s+([A-Za-z_$][\\w$]*)")
                        .matcher(avant);
                r.add(new Membre(champ || !m.find() ? "-" : m.group(1) == null ? m.group(2) : m.group(1), debut, i + 1));
                debut = i + 1;
                entete = -1;
                champ = false;
            }
        }
        return r;
    }

    /** Le seul membre de ce nom ; null s'il n'y en a pas, ou plusieurs (une surcharge). */
    private static Membre seul(List<Membre> membres, String nom) {
        List<Membre> r = membres.stream().filter(x -> x.nom().equals(nom)).toList();
        return r.size() == 1 ? r.get(0) : null;
    }

    /** Le nom du membre qui contient cette place du code ; "?" hors de tout membre. */
    private static String membreDe(List<Membre> membres, int k) {
        return membres.stream().filter(x -> x.contient(k)).map(Membre::nom).findFirst().orElse("?");
    }

    /** Combien de fois ce motif se trouve dans ce texte. */
    private static int compte(String texte, String motif) {
        return (int) Pattern.compile(motif).matcher(texte).results().count();
    }

    /** Vrai si ce motif se trouve une seule fois dans tout le code, et dans ce membre. */
    private static boolean unSeulDans(String code, Membre membre, String motif) {
        Matcher m = Pattern.compile(motif).matcher(code);
        return m.find() && membre.contient(m.start()) && m.end() <= membre.fin() && !m.find();
    }

    /** Ce texte, chaque suite d'espaces et de fins de ligne réduite à une espace, sans celles des bords. */
    private static String normalise(String texte) {
        return texte.replaceAll("\\s+", " ").trim();
    }

    /** Combien de fois ce texte-là, mot pour mot, se trouve dans l'autre. */
    private static int occurrences(String texte, String quoi) {
        return compte(texte, Pattern.quote(quoi));
    }

    private static void sonde(String id, String quoi, byte[] octets, String export, long temps,
            java.util.function.Function<run.endive.runtime.Instance, String> apres, Predicate<Hote.Issue> attendu) {
        try {
            Hote.Issue i = Hote.sonder(octets, export, new long[0], temps, apres);
            ligne(attendu.test(i), id, "sonde", quoi + " (sans les controles du chargement) : " + i.dire() + " (en "
                    + i.millisecondes() + " ms)");
        } catch (Hote.Refuse e) {
            ligne(false, id, "sonde", quoi + " : refuse par la validation d'Endive : " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ O : la ligne de commande

    private static void ligneDeCommande(Path racine, Path modules) {
        String suivant = modules.resolve("suivant").toString();
        String echo = modules.resolve("echo").toString();
        commande("O01", 0, "CHARGE : 1 route(s) : GET /suivant (n: Int<0..1000>) -> Int", "verifier", suivant, "--source",
                racine.resolve("exemples").resolve("wasm").resolve("suivant.lg").toString());
        commande("O02", 0, "rend 42", "appeler", suivant, "GET /suivant", "41");
        commande("O03", 1, "refus 4", "appeler", echo, "GET /echo", "hex:610062");
        commande("O04", 1, "REFUSE : empreinte de module.wasm differente", "verifier", travail.resolve("F35").toString());
        commande("O05", 2, "Usage", new String[0]);
        commande("O06", 2, "temps maximal de 0 ms", "verifier", suivant, "--temps-max", "0");
        commande("O07", 0, "GET /echo(\"--x\") : rend \"--x\"", "appeler", echo, "GET /echo", "--", "--x");
        commande("O08", 0, "GET /echo(\"hex:ab\") : rend \"hex:ab\"", "appeler", echo, "GET /echo", "hex:6865783a6162");
        commande("O09", 2, "ERREUR : option inconnue : --x", "appeler", echo, "GET /echo", "--x");
    }

    private static void commande(String id, int code, String attendu, String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int c = Hote.executer(args, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8));
        String sortie = (o.toString(StandardCharsets.UTF_8) + e.toString(StandardCharsets.UTF_8)).trim();
        String premiere = sortie.contains("\n") ? sortie.substring(0, sortie.indexOf('\n')).trim() : sortie;
        ligne(c == code && sortie.contains(attendu), id, "commande", "Hote " + String.join(" ", nomsCourts(args))
                + " : code " + c + " : " + premiere);
    }

    private static List<String> nomsCourts(String[] args) {
        List<String> l = new ArrayList<>();
        for (String a : args) {
            l.add(a.contains("\\") || a.contains("/") && a.length() > 20 ? Path.of(a).getFileName().toString() : a);
        }
        return l;
    }

    // ------------------------------------------------------------------ octets

    private static byte[] o(Object... parties) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        for (Object p : parties) {
            if (p instanceof Integer i) {
                f.write(i);
            } else if (p instanceof byte[] b) {
                f.writeBytes(b);
            } else {
                throw new IllegalArgumentException(String.valueOf(p));
            }
        }
        return f.toByteArray();
    }

    /** LEB128 sans signe. */
    private static byte[] u(long v) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        long reste = v;
        do {
            int b = (int) (reste & 0x7F);
            reste >>>= 7;
            f.write(reste != 0 ? b | 0x80 : b);
        } while (reste != 0);
        return f.toByteArray();
    }

    /** LEB128 signé. */
    private static byte[] s(long v) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        long reste = v;
        while (true) {
            int b = (int) (reste & 0x7F);
            reste >>= 7;
            if ((reste == 0 && (b & 0x40) == 0) || (reste == -1 && (b & 0x40) != 0)) {
                f.write(b);
                return f.toByteArray();
            }
            f.write(b | 0x80);
        }
    }

    private static byte[] nom(String texte) {
        byte[] b = texte.getBytes(StandardCharsets.UTF_8);
        return o(u(b.length), b);
    }

    private static byte[] vec(List<byte[]> elements) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.writeBytes(u(elements.size()));
        for (byte[] e : elements) {
            f.writeBytes(e);
        }
        return f.toByteArray();
    }

    /** Les genres d'un type, `-` ou `i32,i64` (et f32, f64 pour les modules fautifs), en vecteur. */
    private static byte[] genres(String g) {
        List<byte[]> l = new ArrayList<>();
        if (!g.equals("-")) {
            for (String x : g.split(",")) {
                l.add(new byte[] {(byte) (x.equals("i32") ? 0x7F : x.equals("i64") ? 0x7E : x.equals("f32") ? 0x7D : 0x7C)});
            }
        }
        return vec(l);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] c = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, c, a.length, b.length);
        return c;
    }

    private static byte[] deHex(String h) {
        byte[] o = new byte[h.length() / 2];
        for (int k = 0; k < o.length; k++) {
            o[k] = (byte) Integer.parseInt(h.substring(2 * k, 2 * k + 2), 16);
        }
        return o;
    }

    /** SHA-256, écrit ici : les essais ne prennent pas l'empreinte de l'hôte pour juger l'hôte. */
    static String sha256(byte[] octets) {
        try {
            StringBuilder sb = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(octets)) {
                sb.append(String.format("%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
