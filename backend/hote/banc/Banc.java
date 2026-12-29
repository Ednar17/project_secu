import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import run.endive.runtime.HostFunction;
import run.endive.runtime.ImportValues;
import run.endive.runtime.Instance;
import run.endive.runtime.TrapException;
import run.endive.wasm.Parser;
import run.endive.wasm.WasmEngineException;
import run.endive.wasm.WasmModule;
import run.endive.wasm.types.AnnotatedInstruction;
import run.endive.wasm.types.CustomSection;
import run.endive.wasm.types.Export;
import run.endive.wasm.types.ExternalType;
import run.endive.wasm.types.FunctionImport;
import run.endive.wasm.types.FunctionType;
import run.endive.wasm.types.Global;
import run.endive.wasm.types.Import;
import run.endive.wasm.types.Instruction;
import run.endive.wasm.types.MemoryLimits;
import run.endive.wasm.types.MutabilityType;
import run.endive.wasm.types.OpCode;
import run.endive.wasm.types.UnknownCustomSection;
import run.endive.wasm.types.ValType;

/**
 * Il charge chaque module produit par le compilateur dans Endive 1.3.1, avec la validation du moteur, et relit ce
 * que le moteur en a compris, contre ce que le banc tire lui-même des signatures de son tableau (lignes M), qui
 * doivent être exactement celles du source, relues par l'analyseur syntaxique du compilateur : l'import
 * `hote.refuser`, de type `(i32) -> ()`, s'il y a une entrée à refuser (un `Int` borné, un `Bool`, un `Text`) ; la
 * mémoire, exportée, de taille fixe (minimum = maximum, 4 octets par caractère des textes reçus, une page au
 * moins), et sa globale, s'il y a un texte ; chaque fonction et son type ; les exports, dans l'ordre ; le marqueur ;
 * et la structure des refus : chaque `call 0` a un motif écrit juste avant (`i32.const`) et un `unreachable`
 * juste après, avec les motifs attendus dans chaque fonction. Puis il appelle chaque route avec ses cas.
 *
 * L'hôte du banc fournit `hote.refuser(motif)`, qui arrête l'appel en levant une exception portant le motif. Une
 * route qui reçoit un texte est appelée comme le ferait un hôte : `reserver(n)`, contrôle que la place rendue est
 * dans la mémoire, écriture des octets, puis l'appel avec (début, longueur), sur une instance neuve. Le banc ne
 * croit pas le module sur parole : un texte rendu doit être une zone de la mémoire, de l'UTF-8 bien formé et sans
 * NUL (décodé par le décodeur strict de Java), dans ses bornes ; un `Bool` rendu vaut 0 ou 1 ; un `Int` rendu
 * borné est dans ses bornes. Des modules faux, écrits à la main (lignes H), rendent ce qu'aucun module du
 * compilateur ne rend : le banc doit les refuser.
 *
 * Chaque cas dit ce qui a arrêté l'appel, et n'est REUSSI que si c'est la cause attendue : pour un refus, le motif
 * reçu par l'hôte ET la fonction où le `call 0` a été exécuté (refus 1, 2 et 5 du nombre de caractères dans la
 * route, 3, 4 et 5 du plafond d'octets dans `$texte`, 6 dans `reserver`) ; pour un arrêt sans motif, le
 * `unreachable` atteint, retrouvé par son adresse (l'écouteur d'exécution d'Endive donne la dernière instruction
 * commencée), donc la fonction et le contrôle. Une autre erreur du moteur (accès hors de la mémoire, par exemple)
 * ne convient à aucun cas attendu. Chaque appel a un budget : au-delà de BUDGET instructions exécutées, le banc
 * l'arrête, et le cas est ECHOUE (un module qui boucle ne bloque pas le banc). S'ils divergent, le cas est ECHOUE
 * quoi que rende le module. Les arrêts sans motif sont nommés par leur cause (« depassement de a + b », « resultat
 * », « zone »), chaque nom une seule fois par fonction, et un cas qui attend un arrêt que sa fonction n'a pas est
 * ECHOUE.
 *
 * Avant chaque appel, le banc compare le nombre d'arguments au type de la fonction, tel qu'Endive l'a lu (Endive
 * 1.3.1 met 0 à la place d'un argument manquant et ignore ceux en trop), et exige chaque argument i32 sous sa
 * forme canonique, de -2^31 à 2^31 - 1 : Endive ne la contrôle pas, et ses instructions i32 n'en lisent que les 32
 * bits du bas. Dans les deux cas, rien n'est appelé.
 *
 * Une ligne par cas, REUSSI ou ECHOUE ; tout ce qui est imprimé est en ASCII. Code de retour : 0 si tout est REUSSI,
 * 1 au moindre ECHOUE, 2 si le banc ne peut pas tourner (arguments, module ou dossier absent).
 *
 * Usage : java -cp &lt;classes&gt;;&lt;runtime-1.3.1.jar&gt;;&lt;wasm-1.3.1.jar&gt;;&lt;out du compilateur&gt;
 * Banc &lt;dossier des modules&gt; &lt;dossier des sources&gt; Le dossier des modules contient un sous-dossier par
 * source (voir MODULES), chacun avec son module.wasm. Le dossier des sources (exemples\wasm) est relu par
 * l'analyseur syntaxique du compilateur : ses routes doivent être, dans l'ordre, exactement celles du tableau du
 * banc, sinon son module est ECHOUE. Il est exigé : sans lui, les lignes M ne compareraient plus le type lu par
 * Endive au source, et diraient REUSSI quand même ; le banc refuse donc de tourner (code 2). Le script banc.ps1
 * produit les modules avec le compilateur, puis lance ce programme avec les deux dossiers.
 *
 * Relevé : après les cas, le banc écrit dans le dossier des modules `releve-des-cas.tsv`, une ligne par cas
 * (ligneDuReleve) : ce qu'il a appelé, avec quels arguments, et ce qu'il a obtenu. Le relevé ne change rien aux
 * cas ni à leur verdict.
 */
public final class Banc {

    private Banc() {
    }

    /** Une page de mémoire WebAssembly, en octets. */
    private static final int PAGE = 65_536;

    // ------------------------------------------------------------------ ce que le source déclare

    private enum Genre {
        INT, BOOL, TEXT
    }

    private record TypeDeclare(Genre genre, boolean borne, long min, long max, String ecrit) {
        private static final Pattern FORME = Pattern.compile("(Int|Bool|Text)(?:<(-?[0-9]+)\\.\\.(-?[0-9]+)>)?");

        static TypeDeclare lire(String texte) {
            Matcher m = FORME.matcher(texte);
            if (!m.matches()) {
                throw new IllegalArgumentException("type hors de l'etape 2 : " + texte);
            }
            Genre g = m.group(1).equals("Int") ? Genre.INT : m.group(1).equals("Bool") ? Genre.BOOL : Genre.TEXT;
            if (m.group(2) == null) {
                return new TypeDeclare(g, false, 0, 0, texte);
            }
            if (g == Genre.BOOL) {
                throw new IllegalArgumentException("un Bool n'a pas de bornes : " + texte);
            }
            return new TypeDeclare(g, true, Long.parseLong(m.group(2)), Long.parseLong(m.group(3)), texte);
        }

        /** Ses valeurs WebAssembly : un `Int` est un i64, un `Bool` un i32, un `Text` deux i32 (début, longueur). */
        List<ValType> valeurs() {
            switch (genre) {
                case INT:
                    return List.of(ValType.I64);
                case BOOL:
                    return List.of(ValType.I32);
                default:
                    return List.of(ValType.I32, ValType.I32);
            }
        }
    }

    /**
     * Une route, par sa signature telle que le source l'écrit, et les arrêts sans motif de sa fonction, dans l'ordre
     * du code, nommés par leur cause : « depassement de a + b » pour chaque `+` ou `-`, écrit comme dans le source, «
     * resultat » pour un résultat borné. Chaque nom une seule fois : un cas dit ainsi lequel doit l'arrêter.
     */
    private record Route(String signature, String export, List<TypeDeclare> parametres, TypeDeclare resultat,
            List<String> arrets) {
        private static final Pattern FORME = Pattern.compile("route ([A-Z]+ /\\S*)(?: \\((.+)\\))? -> (\\S+)");
        private static final Pattern PARAMETRE = Pattern.compile("[a-z_][A-Za-z0-9_]*: (\\S+)");

        static Route de(String signature, String... arrets) {
            Matcher m = FORME.matcher(signature);
            if (!m.matches()) {
                throw new IllegalArgumentException("signature illisible : " + signature);
            }
            if (new HashSet<>(List.of(arrets)).size() != arrets.length) {
                throw new IllegalArgumentException("deux arrets sans motif du meme nom dans " + signature + " " + List.of(arrets)
                        + " : un cas ne saurait pas lequel l'a arrete");
            }
            List<TypeDeclare> parametres = new ArrayList<>();
            if (m.group(2) != null) {
                for (String p : m.group(2).split(", ")) {
                    Matcher q = PARAMETRE.matcher(p);
                    if (!q.matches()) {
                        throw new IllegalArgumentException("parametre illisible : " + p);
                    }
                    parametres.add(TypeDeclare.lire(q.group(1)));
                }
            }
            return new Route(signature, m.group(1), List.copyOf(parametres), TypeDeclare.lire(m.group(3)), List.of(arrets));
        }

        List<ValType> typeDesParametres() {
            List<ValType> v = new ArrayList<>();
            for (TypeDeclare p : parametres) {
                v.addAll(p.valeurs());
            }
            return v;
        }

        /**
         * Les motifs du sas dans la route, paramètre par paramètre : 1 un `Int` borné, 2 un `Bool`, 5 un `Text` (son
         * nombre de caractères ; 3, 4 et le 5 du plafond d'octets sont dans $texte).
         */
        List<Long> refusDuSas() {
            List<Long> motifs = new ArrayList<>();
            for (TypeDeclare p : parametres) {
                if (p.genre() == Genre.BOOL) {
                    motifs.add(2L);
                } else if (p.genre() == Genre.TEXT) {
                    motifs.add(5L);
                } else if (p.borne()) {
                    motifs.add(1L);
                }
            }
            return motifs;
        }

        int nbTextes() {
            return (int) parametres.stream().filter(p -> p.genre() == Genre.TEXT).count();
        }

        /** La place des textes reçus, au plus : 4 octets par caractère (UTF-8). */
        long octetsDesTextes() {
            return parametres.stream().filter(p -> p.genre() == Genre.TEXT).mapToLong(p -> 4 * p.max()).sum();
        }

        boolean refuse() {
            return !refusDuSas().isEmpty();
        }

        String typeAttendu() {
            return "(" + noms(typeDesParametres()) + ") -> (" + noms(resultat.valeurs()) + ")";
        }
    }

    /** Un module du banc : son dossier (le nom du source), ses routes, et ce que le banc en tire. */
    private record Module(String dossier, List<Route> routes) {
        boolean refuse() {
            return routes.stream().anyMatch(Route::refuse);
        }

        int nbImports() {
            return refuse() ? 1 : 0;
        }

        boolean textes() {
            return routes.stream().anyMatch(r -> r.nbTextes() > 0);
        }

        int pages() {
            if (!textes()) {
                return 0;
            }
            long octets = routes.stream().mapToLong(Route::octetsDesTextes).max().orElse(0);
            return (int) Math.max(1, (octets + PAGE - 1) / PAGE);
        }

        int nbFonctions() {
            return routes.size() + (textes() ? 2 : 0);
        }

        int numeroDeReserver() {
            return nbImports() + routes.size();
        }

        int numeroDeTexte() {
            return numeroDeReserver() + 1;
        }

        /**
         * Les arrêts sans motif de cette fonction, dans l'ordre du code : ceux de la route de ce nom, « zone » pour
         * $texte (la zone donnée qui ne tient pas dans la place réservée), aucun sinon.
         */
        List<String> arretsDe(String fonction) {
            for (Route r : routes) {
                if (r.export().equals(fonction)) {
                    return r.arrets();
                }
            }
            return textes() && fonction.equals("$texte") ? List.of("zone") : List.of();
        }

        String nomDeLaFonction(int numero) {
            if (numero < nbImports()) {
                return "hote.refuser";
            }
            if (numero - nbImports() < routes.size()) {
                return routes.get(numero - nbImports()).export();
            }
            if (textes() && numero == numeroDeReserver()) {
                return "reserver";
            }
            if (textes() && numero == numeroDeTexte()) {
                return "$texte";
            }
            return "fonction " + numero;
        }
    }

    private static final Module SUIVANT = new Module("suivant",
            List.of(Route.de("route GET /suivant (n: Int<0..1000>) -> Int", "depassement de n + 1")));
    private static final Module PLUS_UN = new Module("plus-un",
            List.of(Route.de("route GET /plus_un (n: Int) -> Int", "depassement de n + 1")));
    private static final Module BORNE_64 = new Module("borne-64",
            List.of(Route.de("route GET /borne (n: Int<64..1000>) -> Int")));
    private static final Module DIX = new Module("sortie-bornee",
            List.of(Route.de("route GET /dix (n: Int<0..10>) -> Int<0..10>", "depassement de n + 1", "resultat")));
    /** Deux paramètres : le seul moyen d'atteindre le dépassement de `+` par le bas, un littéral négatif ne s'écrivant pas. */
    private static final Module SOMME = new Module("somme",
            List.of(Route.de("route GET /somme (a: Int, b: Int) -> Int", "depassement de a + b")));
    private static final Module DIFFERENCE = new Module("difference",
            List.of(Route.de("route GET /difference (a: Int, b: Int) -> Int", "depassement de a - b")));
    private static final Module COMPARAISONS = new Module("comparaisons", List.of(
            Route.de("route GET /egal (a: Int, b: Int) -> Bool"),
            Route.de("route GET /different (a: Int, b: Int) -> Bool"),
            Route.de("route GET /inferieur (a: Int, b: Int) -> Bool"),
            Route.de("route GET /inferieur_ou_egal (a: Int, b: Int) -> Bool"),
            Route.de("route GET /superieur (a: Int, b: Int) -> Bool"),
            Route.de("route GET /superieur_ou_egal (a: Int, b: Int) -> Bool")));
    private static final Module OUI = new Module("oui", List.of(Route.de("route GET /oui (b: Bool) -> Bool")));
    private static final Module ECHO = new Module("echo", List.of(Route.de("route GET /echo (t: Text<1..200>) -> Text")));
    private static final Module TEXTES = new Module("textes", List.of(
            Route.de("route GET /court (t: Text<0..200>) -> Text<1..10>", "resultat"),
            Route.de("route GET /second (a: Text<1..5>, b: Text<0..3>) -> Text")));
    private static final List<Module> MODULES = List.of(SUIVANT, PLUS_UN, BORNE_64, DIX, SOMME, DIFFERENCE, COMPARAISONS,
            OUI, ECHO, TEXTES);

    // ------------------------------------------------------------------ un module chargé

    /** Un `call 0` (un refus, et son motif) ou un `unreachable`, et la fonction où il est. */
    private record Site(String fonction, String genre, long motif, String controle) {
    }

    /** Un module lu par Endive, et ses refus et ses arrêts, repérés par l'adresse de leur instruction. */
    private static final class Charge {
        final Module module;
        final byte[] octets;
        final WasmModule lu;
        final boolean refus;
        final Map<Integer, Site> sites = new HashMap<>();

        Charge(Module module, byte[] octets, WasmModule lu) {
            this.module = module;
            this.octets = octets;
            this.lu = lu;
            this.refus = importeLeRefus(lu);
            reperer();
        }

        /** Vrai si l'instruction appelle l'import `hote.refuser`. */
        boolean estUnRefus(Instruction i) {
            return refus && i.opcode() == OpCode.CALL && i.operand(0) == 0;
        }

        private void reperer() {
            int imports = lu.importSection().importCount();
            for (int k = 0; k < lu.codeSection().functionBodyCount(); k++) {
                int numero = imports + k;
                String nom = module.nomDeLaFonction(numero);
                List<String> arrets = module.arretsDe(nom);
                List<AnnotatedInstruction> ins = lu.codeSection().getFunctionBody(k).instructions();
                int rang = 0;
                for (int j = 0; j < ins.size(); j++) {
                    AnnotatedInstruction i = ins.get(j);
                    if (estUnRefus(i)) {
                        long motif = j > 0 && ins.get(j - 1).opcode() == OpCode.I32_CONST ? ins.get(j - 1).operand(0) : -1;
                        sites.put(i.address(), new Site(nom, "refus", motif, null));
                    } else if (i.opcode() == OpCode.UNREACHABLE) {
                        if (j > 0 && estUnRefus(ins.get(j - 1))) {
                            sites.put(i.address(), new Site(nom, "apres-refus", -1, null));
                        } else {
                            String controle = rang < arrets.size() ? arrets.get(rang) : "inattendu " + (rang + 1);
                            rang++;
                            sites.put(i.address(), new Site(nom, "arret", -1, controle));
                        }
                    }
                }
            }
        }

        /** Le numéro de la fonction exportée sous ce nom ; null s'il n'y en a pas. */
        Integer numeroDeLExport(String nom) {
            for (int k = 0; k < lu.exportSection().exportCount(); k++) {
                Export e = lu.exportSection().getExport(k);
                if (e.name().equals(nom) && e.exportType() == ExternalType.FUNCTION) {
                    return e.index();
                }
            }
            return null;
        }

        /** Le type de la fonction de ce numéro (imports compris), tel qu'Endive l'a lu. */
        FunctionType typeDeLaFonction(int numero) {
            int imports = lu.importSection().importCount();
            if (numero < imports) {
                Import i = lu.importSection().getImport(numero);
                return i instanceof FunctionImport f ? lu.typeSection().getType(f.typeIndex()) : null;
            }
            return lu.typeSection().getType(lu.functionSection().getFunctionType(numero - imports));
        }
    }

    /** Vrai si le module importe exactement `hote.refuser`, de type `(i32) -> ()`. */
    private static boolean importeLeRefus(WasmModule lu) {
        if (lu.importSection().importCount() != 1) {
            return false;
        }
        Import i = lu.importSection().getImport(0);
        return i.module().equals("hote") && i.name().equals("refuser") && i instanceof FunctionImport f
                && decrire(lu.typeSection().getType(f.typeIndex())).equals("(i32) -> ()");
    }

    /** Le module lu par Endive, validation demandée ; une erreur de lecture ou de validation lève WasmEngineException. */
    private static WasmModule lire(byte[] octets) {
        return Parser.builder().withValidation(true).build().parse(() -> new ByteArrayInputStream(octets));
    }

    // ------------------------------------------------------------------ l'hôte : instance, refus, appels

    /** L'arrêt d'un appel par `hote.refuser(motif)` : l'hôte du banc le lève, avec le motif. */
    private static final class Refus extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final long motif;

        Refus(long motif) {
            super("refus " + motif, null, false, false);
            this.motif = motif;
        }
    }

    /** Un appel que le banc refuse de faire : le nombre d'arguments, ou un i32 qui n'est pas sous sa forme canonique. */
    private static final class AvantLAppel extends RuntimeException {
        private static final long serialVersionUID = 1L;

        AvantLAppel(String message) {
            super(message);
        }
    }

    /** Une place rendue par `reserver` que l'hôte du banc refuse de croire. */
    private static final class RefusDeLHote extends RuntimeException {
        private static final long serialVersionUID = 1L;

        RefusDeLHote(String message) {
            super(message);
        }
    }

    /** Le nombre d'instructions qu'un cas peut exécuter, toutes ses fonctions comprises ; au-delà, le banc l'arrête. */
    private static final long BUDGET = 1_000_000;

    /** L'arrêt d'un appel par le banc : plus de BUDGET instructions exécutées (un module qui boucle, par exemple). */
    private static final class Budget extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Budget() {
            super("budget de " + BUDGET + " instructions epuise", null, false, false);
        }
    }

    /**
     * Ce que l'écouteur d'exécution a vu : la dernière instruction commencée, le nombre d'instructions exécutées, et les
     * motifs reçus par l'hôte.
     */
    private static final class Suivi {
        Instruction derniere;
        long compte;
        final List<Long> motifs = new ArrayList<>();
    }

    /**
     * Une instance neuve du module, avec l'écouteur d'exécution, et `hote.refuser` s'il l'importe : l'hôte arrête
     * l'appel (exception Refus) ; avec rendLaMain, il rend la main au module (le témoin T7). L'écouteur compte les
     * instructions et arrête l'appel au-delà du budget (exception Budget).
     */
    private static Instance instancier(Charge c, Suivi suivi, boolean rendLaMain) {
        Instance.Builder b = Instance.builder(c.lu).withUnsafeExecutionListener((instruction, pile) -> {
            suivi.derniere = instruction;
            if (++suivi.compte > BUDGET) {
                throw new Budget();
            }
        });
        if (c.refus) {
            HostFunction refuser = new HostFunction("hote", "refuser", FunctionType.of(List.of(ValType.I32), List.of()),
                    (instance, arguments) -> {
                        suivi.motifs.add(arguments[0]);
                        if (rendLaMain) {
                            return null;
                        }
                        throw new Refus(arguments[0]);
                    });
            b = b.withImportValues(ImportValues.builder().addFunction(refuser).build());
        }
        return b.build();
    }

    /**
     * Appelle une fonction exportée, après les deux contrôles du banc : autant d'arguments que de paramètres dans le type
     * lu par Endive, et chaque i32 sous sa forme canonique. Sinon rien n'est appelé (AvantLAppel).
     */
    private static long[] appelerLaFonction(Charge c, Instance instance, String nom, long... arguments) {
        Integer numero = c.numeroDeLExport(nom);
        if (numero == null) {
            throw new AvantLAppel("aucune fonction exportee sous le nom " + nom);
        }
        FunctionType type = c.typeDeLaFonction(numero);
        if (arguments.length != type.params().size()) {
            throw new AvantLAppel(nom + " est de type " + decrire(type) + ", " + type.params().size()
                    + " parametre(s) ; l'appel donne " + arguments.length + " argument(s)");
        }
        for (int k = 0; k < arguments.length; k++) {
            if (ValType.I32.equals(type.params().get(k))
                    && (arguments[k] < Integer.MIN_VALUE || arguments[k] > Integer.MAX_VALUE)) {
                throw new AvantLAppel("l'argument " + (k + 1) + ", " + arguments[k] + ", n'est pas un i32 sous sa forme"
                        + " canonique (de -2147483648 a 2147483647)");
            }
        }
        return instance.export(nom).apply(arguments);
    }

    /** La taille de la mémoire de l'instance, en octets ; 0 sans mémoire. */
    private static long tailleDeLaMemoire(Instance instance) {
        boolean memoire = instance.module().memorySection().map(s -> s.memoryCount() > 0).orElse(false);
        return memoire ? (long) instance.memory().pages() * PAGE : 0;
    }

    /**
     * Place un texte reçu, comme un hôte : `reserver(n)`, puis la place rendue doit être dans la mémoire (l'hôte ne croit
     * pas le module), puis les octets y sont écrits. Rend (début, longueur).
     */
    private static long[] placer(Charge c, Instance instance, byte[] octets) {
        long debut = appelerLaFonction(c, instance, "reserver", octets.length)[0] & 0xFFFFFFFFL;
        long taille = tailleDeLaMemoire(instance);
        if (debut > taille || octets.length > taille - debut) {
            throw new RefusDeLHote("zone hors de la memoire : reserver rend " + debut + " pour " + octets.length
                    + " octet(s), la memoire en a " + taille);
        }
        if (octets.length > 0) {
            instance.memory().write((int) debut, octets);
        }
        return new long[] {debut, octets.length};
    }

    /** Un argument d'un cas : un nombre (`Int`, `Bool`), ou les octets d'un texte, placés par placer(). */
    private record Arg(long nombre, byte[] texte) {
        static Arg n(long v) {
            return new Arg(v, null);
        }

        static Arg t(byte[] octets) {
            return new Arg(0, octets);
        }

        String montrer() {
            return texte == null ? String.valueOf(nombre) : Banc.montrer(texte);
        }
    }

    /** Appelle une route avec ces arguments : chaque texte est placé d'abord, dans l'ordre des paramètres. */
    private static long[] appeler(Charge c, Instance instance, Route r, Arg... arguments) {
        List<Long> valeurs = new ArrayList<>();
        for (Arg a : arguments) {
            if (a.texte() == null) {
                valeurs.add(a.nombre());
            } else {
                long[] place = placer(c, instance, a.texte());
                valeurs.add(place[0]);
                valeurs.add(place[1]);
            }
        }
        return appelerLaFonction(c, instance, r.export(), valeurs.stream().mapToLong(Long::longValue).toArray());
    }

    // ------------------------------------------------------------------ ce qu'a donné un appel

    /**
     * L'issue d'un appel : rendu (et accepté par l'hôte), refus (motif, fonction du `call 0`), arrêt sans motif (fonction,
     * contrôle), arrêt sur le `unreachable` qui suit un refus, refus de l'hôte, refus du banc avant l'appel, ou erreur.
     */
    private record Issue(String genre, long[] rendu, byte[] octets, long motif, String fonction, String controle,
            String detail, long instructions) {
        static Issue rend(long[] rendu, byte[] octets) {
            return new Issue("rend", rendu, octets, 0, null, null, null, 0);
        }

        static Issue refus(long motif, String fonction) {
            return new Issue("refus", null, null, motif, fonction, null, null, 0);
        }

        static Issue arret(String fonction, String controle, String detail) {
            return new Issue("arret", null, null, 0, fonction, controle, detail, 0);
        }

        static Issue apresRefus(String fonction, String detail) {
            return new Issue("apres-refus", null, null, 0, fonction, null, detail, 0);
        }

        static Issue hote(String raison) {
            return new Issue("hote", null, null, 0, null, null, raison, 0);
        }

        static Issue avant(String raison) {
            return new Issue("avant", null, null, 0, null, null, raison, 0);
        }

        static Issue erreur(String texte) {
            return new Issue("erreur", null, null, 0, null, null, texte, 0);
        }

        static Issue budget() {
            return new Issue("budget", null, null, 0, null, null, "arrete par le banc : plus de " + BUDGET
                    + " instructions executees", 0);
        }

        /** La même issue, avec le nombre d'instructions que l'appel a exécutées (toutes fonctions comprises). */
        Issue apres(long n) {
            return new Issue(genre, rendu, octets, motif, fonction, controle, detail, n);
        }

        String dire() {
            switch (genre) {
                case "rend":
                    return "rend " + (octets != null ? montrer(octets) : liste(rendu));
                case "refus":
                    return "refus " + motif + " (" + sens(motif) + "), dans " + fonction;
                case "arret":
                    return "arret sans motif (" + controle + "), dans " + fonction + " (" + detail + ")";
                case "apres-refus":
                    return "arret sur le unreachable qui suit le refus, dans " + fonction + " (" + detail + ")";
                case "hote":
                    return "refuse par l'hote : " + detail;
                case "avant":
                    return "refuse par le banc avant l'appel : " + detail;
                default:
                    return detail;
            }
        }
    }

    /** Ce qu'un cas attend ; pour un refus ou un arrêt, la fonction où il doit avoir lieu (pour() la complète). */
    private record Attendu(String genre, long[] valeurs, byte[] octets, long motif, String fonction, String controle) {
        static Attendu rend(long... valeurs) {
            return new Attendu("rend", valeurs, null, 0, null, null);
        }

        static Attendu rendTexte(byte[] octets) {
            return new Attendu("rend", null, octets, 0, null, null);
        }

        static Attendu refus(long motif) {
            return new Attendu("refus", null, null, motif, null, null);
        }

        /** Un refus dans cette fonction : le 5 du plafond d'octets vient de `$texte`, avant toute lecture. */
        static Attendu refusDans(String fonction, long motif) {
            return new Attendu("refus", null, null, motif, fonction, null);
        }

        static Attendu arret(String controle) {
            return new Attendu("arret", null, null, 0, null, controle);
        }

        static Attendu arretDans(String fonction, String controle) {
            return new Attendu("arret", null, null, 0, fonction, controle);
        }

        /** Refusé par l'hôte, pour une raison qui commence par `cle`. */
        static Attendu hote(String cle) {
            return new Attendu("hote", null, null, 0, null, cle);
        }

        /**
         * La fonction attendue d'un refus ou d'un arrêt de cette route, si le cas ne la donne pas : les refus 3 et 4
         * viennent de `$texte`, le 6 de `reserver`, les autres (1, 2, 5) et les arrêts de la route elle-même. Le refus 5
         * du plafond d'octets, lui, vient de `$texte` : son cas le dit (refusDans).
         */
        Attendu pour(Route r) {
            if (fonction != null || !(genre.equals("refus") || genre.equals("arret"))) {
                return this;
            }
            String f = genre.equals("refus") && (motif == 3 || motif == 4) ? "$texte"
                    : genre.equals("refus") && motif == 6 ? "reserver" : r.export();
            return new Attendu(genre, valeurs, octets, motif, f, controle);
        }

        /**
         * Vrai si l'issue est celle attendue. Un genre autre que les quatre que ce tableau sait comparer ne convient
         * jamais : un genre ajouté sans sa comparaison ferait échouer ses cas, au lieu de les passer.
         */
        boolean convient(Issue i) {
            if (!genre.equals(i.genre())) {
                return false;
            }
            switch (genre) {
                case "rend":
                    return octets != null ? i.octets() != null && Arrays.equals(octets, i.octets())
                            : i.octets() == null && Arrays.equals(valeurs, i.rendu());
                case "refus":
                    return motif == i.motif() && fonction.equals(i.fonction());
                case "arret":
                    return fonction.equals(i.fonction()) && controle.equals(i.controle());
                case "hote":
                    return i.detail().startsWith(controle);
                default:
                    return false;
            }
        }

        String dire() {
            switch (genre) {
                case "rend":
                    return "rend " + (octets != null ? montrer(octets) : liste(valeurs));
                case "refus":
                    return "refus " + motif + ", dans " + fonction;
                case "arret":
                    return "arret sans motif (" + controle + "), dans " + fonction;
                case "hote":
                    return "refuse par l'hote (" + controle + ")";
                default:
                    return genre;
            }
        }
    }

    private static String sens(long motif) {
        switch ((int) motif) {
            case 1:
                return "un Int hors des bornes de son parametre";
            case 2:
                return "un Bool qui ne vaut ni 0 ni 1";
            case 3:
                return "un texte qui n'est pas de l'UTF-8 bien forme";
            case 4:
                return "un texte qui contient NUL";
            case 5:
                // Dans $texte : plus de 4 octets par caractère permis ; dans la route : le nombre de caractères.
                return "un texte hors des bornes de son parametre";
            case 6:
                return "une place qui ne tient pas dans la memoire";
            default:
                return "motif inconnu";
        }
    }

    /** Ce qu'un cas fait sur une instance neuve : placer des textes, appeler, et rendre ce que la fonction a rendu. */
    @FunctionalInterface
    private interface Jeu {
        long[] jouer(Charge c, Instance instance);
    }

    /**
     * Joue sur une instance neuve, puis classe l'issue. Si `verifiee` n'est pas null, ce que la route rend passe par les
     * contrôles de l'hôte (verifier) ; sinon (reserver), les valeurs sont gardées telles quelles.
     */
    private static Issue jouer(Charge c, Jeu jeu, Route verifiee, boolean rendLaMain) {
        Suivi suivi = new Suivi();
        return issue(c, jeu, verifiee, rendLaMain, suivi).apres(suivi.compte);
    }

    private static Issue issue(Charge c, Jeu jeu, Route verifiee, boolean rendLaMain, Suivi suivi) {
        try (Instance instance = instancier(c, suivi, rendLaMain)) {
            long[] rendu = jeu.jouer(c, instance);
            return verifiee == null ? Issue.rend(rendu, null) : verifier(instance, verifiee, rendu);
        } catch (AvantLAppel e) {
            return Issue.avant(e.getMessage());
        } catch (RefusDeLHote e) {
            return Issue.hote(e.getMessage());
        } catch (Refus e) {
            return issueDuRefus(c, suivi, e);
        } catch (Budget e) {
            return Issue.budget();
        } catch (TrapException e) {
            // L'arrêt du budget peut arriver enveloppé par le moteur : il prime sur le piège.
            return dans(e, Budget.class) ? Issue.budget() : issueDuPiege(c, suivi, e);
        } catch (WasmEngineException e) {
            if (dans(e, Budget.class)) {
                return Issue.budget();
            }
            for (Throwable t = e.getCause(); t != null; t = t.getCause()) {
                if (t instanceof Refus r) {
                    return issueDuRefus(c, suivi, r);
                }
            }
            return Issue.erreur("erreur du moteur " + e.getClass().getSimpleName() + " : " + e.getMessage());
        }
    }

    /** Vrai si l'exception, ou l'une de ses causes, est de cette classe. */
    private static boolean dans(Throwable e, Class<? extends Throwable> classe) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (classe.isInstance(t)) {
                return true;
            }
        }
        return false;
    }

    /** Un refus : le motif reçu par l'hôte doit être celui écrit avant le `call 0` exécuté en dernier. */
    private static Issue issueDuRefus(Charge c, Suivi suivi, Refus r) {
        Site s = suivi.derniere == null ? null : c.sites.get(suivi.derniere.address());
        if (s == null || !s.genre().equals("refus") || s.motif() != r.motif) {
            return Issue.refus(r.motif, "un lieu non identifie (derniere instruction suivie : "
                    + (suivi.derniere == null ? "aucune" : suivi.derniere.opcode() + " a l'adresse " + suivi.derniere.address())
                    + ")");
        }
        return Issue.refus(r.motif, s.fonction());
    }

    /** Un piège : le `unreachable` atteint, retrouvé par son adresse. */
    private static Issue issueDuPiege(Charge c, Suivi suivi, TrapException e) {
        Site s = suivi.derniere == null ? null : c.sites.get(suivi.derniere.address());
        String moteur = e.getClass().getSimpleName() + " : " + e.getMessage();
        if (s == null || s.genre().equals("refus")) {
            return Issue.erreur("piege non identifie (derniere instruction suivie : "
                    + (suivi.derniere == null ? "aucune" : suivi.derniere.opcode().toString()) + ") : " + moteur);
        }
        if (s.genre().equals("apres-refus")) {
            return Issue.apresRefus(s.fonction(), "l'hote a recu le motif " + suivi.motifs + " et rendu la main ; " + moteur);
        }
        return Issue.arret(s.fonction(), s.controle(), moteur);
    }

    /**
     * Les contrôles de l'hôte sur ce qu'une route rend : le nombre de valeurs du type déclaré ; un `Int` borné dans ses
     * bornes ; un `Bool` 0 ou 1 ; un texte : une zone de la mémoire (sans signe), de l'UTF-8 bien formé sans NUL
     * (décodeur strict de Java), un nombre de caractères dans ses bornes.
     */
    private static Issue verifier(Instance instance, Route r, long[] rendu) {
        TypeDeclare t = r.resultat();
        int attendus = t.valeurs().size();
        if (rendu == null || rendu.length != attendus) {
            return Issue.hote("nombre de resultats : " + (rendu == null ? 0 : rendu.length) + ", le type " + t.ecrit()
                    + " en annonce " + attendus);
        }
        if (t.genre() == Genre.INT) {
            if (t.borne() && (rendu[0] < t.min() || rendu[0] > t.max())) {
                return Issue.hote("hors des bornes : " + rendu[0] + " n'est pas un " + t.ecrit());
            }
            return Issue.rend(rendu, null);
        }
        if (t.genre() == Genre.BOOL) {
            if (rendu[0] != 0 && rendu[0] != 1) {
                return Issue.hote("Bool ni 0 ni 1 : la route rend " + rendu[0]);
            }
            return Issue.rend(rendu, null);
        }
        long debut = rendu[0] & 0xFFFFFFFFL;
        long longueur = rendu[1] & 0xFFFFFFFFL;
        long taille = tailleDeLaMemoire(instance);
        String zone = "[" + debut + ", " + debut + " + " + longueur + ")";
        if (debut > taille || longueur > taille - debut) {
            return Issue.hote("zone hors de la memoire : le texte rendu est la zone " + zone + ", la memoire a " + taille
                    + " octets");
        }
        byte[] octets = longueur == 0 ? new byte[0] : instance.memory().readBytes((int) debut, (int) longueur);
        String faute = fauteDUnTexte(octets);
        if (faute != null) {
            return Issue.hote(faute + " : le texte rendu, zone " + zone + ", " + montrer(octets));
        }
        long n = caracteres(octets);
        if (t.borne() && (n < t.min() || n > t.max())) {
            return Issue.hote("hors des bornes : un texte rendu de " + n + " caractere(s) n'est pas un " + t.ecrit());
        }
        return Issue.rend(rendu, octets);
    }

    /**
     * Un octet 0 ne peut être que le caractère NUL tant que rien n'est mal formé avant lui : il n'est l'octet d'aucune
     * forme de plusieurs octets.
     */
    private static String fauteDUnTexte(byte[] octets) {
        int malForme = premierOctetMalForme(octets);
        for (int k = 0; k < (malForme < 0 ? octets.length : malForme); k++) {
            if (octets[k] == 0) {
                return "contient le caractere NUL";
            }
        }
        return malForme < 0 ? null : "pas de l'UTF-8 bien forme";
    }

    /** La position du premier octet mal formé, au décodeur strict de Java ; -1 si tout est bien formé. */
    private static int premierOctetMalForme(byte[] octets) {
        CharsetDecoder decodeur = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer entree = ByteBuffer.wrap(octets);
        CharBuffer sortie = CharBuffer.allocate(octets.length + 1);
        // Fin de l'entrée annoncée : une forme coupée à la fin est mal formée, et la position est celle de son début.
        CoderResult r = decodeur.decode(entree, sortie, true);
        if (!r.isError()) {
            r = decodeur.flush(sortie);
        }
        return r.isError() ? entree.position() : -1;
    }

    private static long caracteres(byte[] octets) {
        String s = new String(octets, StandardCharsets.UTF_8);
        return s.codePointCount(0, s.length());
    }

    // ------------------------------------------------------------------ les cas

    /**
     * Un cas : un appel sur une instance neuve, et ce qu'il doit donner ; `avis` : le second avis du banc sur le sas,
     * et `contradiction` s'il ne dit pas comme le tableau ; `instructions` : si ce n'est pas 0, le nombre
     * d'instructions que l'appel peut exécuter au plus (un texte trop long est refusé sans être lu) ; `arguments` :
     * ceux d'un appel de route, pour le relevé que rejoue l'hôte minimal ; null pour un autre jeu (reserver seul, une
     * zone donnée telle quelle).
     */
    private record Cas(String id, Module module, String appel, Jeu jeu, Route verifiee, Attendu attendu, String note,
            String avis, String contradiction, long instructions, Arg[] arguments) {
        boolean reussit(Issue i) {
            return attendu.convient(i) && contradiction == null && (instructions == 0 || i.instructions() <= instructions);
        }

        Cas auPlus(long n) {
            return new Cas(id, module, appel, jeu, verifiee, attendu, note, avis, contradiction, n, arguments);
        }
    }

    /**
     * Un appel de route. Si la route a une entrée à refuser, le second avis (avisDuSas) dit ce que le sas doit faire de
     * ces arguments, et le tableau doit dire comme lui : le même refus, dans la même fonction, ou aucun refus.
     */
    private static Cas route(String id, Module m, int rang, Attendu attendu, String note, Arg... arguments) {
        Route r = m.routes().get(rang);
        List<String> textes = new ArrayList<>();
        for (Arg a : arguments) {
            textes.add(a.montrer());
        }
        Attendu complet = attendu.pour(r);
        String avis = null;
        String contradiction = null;
        if (r.refuse()) {
            Avis a = avisDuSas(r, arguments);
            avis = a.dit();
            String table = complet.genre().equals("refus") ? complet.dire() : "aucun refus";
            contradiction = contradiction(table, a);
        }
        return new Cas(id, m, r.export() + "(" + String.join(", ", textes) + ")", (c, i) -> appeler(c, i, r, arguments), r,
                complet, note, avis, ajouter(contradiction, arretInconnu(m, complet)), 0, arguments.clone());
    }

    /** La contradiction entre le tableau et le second avis ; null s'ils disent la même chose. */
    private static String contradiction(String table, Avis a) {
        String second = a.refus() == null ? "aucun refus" : a.refus().dire();
        return table.equals(second) ? null
                : "le tableau du banc dit \"" + table + "\", le second avis dit \"" + second + "\"";
    }

    /**
     * un cas qui attend un arrêt sans motif doit nommer l'un de ceux de sa fonction ; sinon, la contradiction (le cas
     * est ECHOUE, quoi que rende le module) ; null s'il n'attend pas d'arrêt, ou un arrêt connu.
     */
    private static String arretInconnu(Module m, Attendu complet) {
        if (!complet.genre().equals("arret") || m.arretsDe(complet.fonction()).contains(complet.controle())) {
            return null;
        }
        return "le tableau du banc attend l'arret \"" + complet.controle() + "\" dans " + complet.fonction()
                + ", dont les arrets sans motif sont " + m.arretsDe(complet.fonction());
    }

    private static String ajouter(String a, String b) {
        return a == null ? b : b == null ? a : a + " ; " + b;
    }

    /** Le second avis sur le sas : le refus qu'il doit donner (null : aucun), et ce que le banc en a lu. */
    private record Avis(Attendu refus, String dit) {
    }

    private static Avis avisDuSas(Route r, Arg... arguments) {
        List<String> lu = new ArrayList<>();
        for (int k = 0; k < r.parametres().size() && k < arguments.length; k++) {
            TypeDeclare t = r.parametres().get(k);
            Arg a = arguments[k];
            String nom = r.parametres().size() > 1 ? "parametre " + (k + 1) + " : " : "";
            if (t.genre() == Genre.INT || t.genre() == Genre.BOOL) {
                boolean hors = t.genre() == Genre.BOOL ? a.nombre() != 0 && a.nombre() != 1
                        : t.borne() && (a.nombre() < t.min() || a.nombre() > t.max());
                if (hors) {
                    lu.add(nom + a.nombre() + " n'est pas un " + t.ecrit());
                    return new Avis(Attendu.refusDans(r.export(), t.genre() == Genre.BOOL ? 2 : 1), String.join(" ; ", lu));
                }
                lu.add(nom + a.nombre() + " passe");
                continue;
            }
            byte[] o = a.texte();
            long plafond = 4 * t.max();
            if (o.length > plafond) {
                lu.add(nom + o.length + " octets, plus que " + plafond);
                return new Avis(Attendu.refusDans("$texte", 5), String.join(" ; ", lu));
            }
            String faute = fauteDUnTexte(o);
            if (faute != null) {
                boolean nul = faute.startsWith("contient");
                int mal = premierOctetMalForme(o);
                lu.add(nom + (nul ? "NUL avant toute faute" + (mal < 0 ? "" : " (mal forme a l'octet " + mal + ")")
                        : "mal forme a l'octet " + mal));
                return new Avis(Attendu.refusDans("$texte", nul ? 4 : 3), String.join(" ; ", lu));
            }
            long n = caracteres(o);
            if (n < t.min() || n > t.max()) {
                lu.add(nom + "valide, " + n + " caractere(s), hors de " + t.ecrit());
                return new Avis(Attendu.refusDans(r.export(), 5), String.join(" ; ", lu));
            }
            lu.add(nom + "valide, " + n + " caractere(s)");
        }
        return new Avis(null, String.join(" ; ", lu));
    }

    /** Un cas de GET /echo (t: Text<1..200>), avec son second avis. */
    private static Cas echo(String id, byte[] octets, Attendu attendu, String note) {
        return route(id, ECHO, 0, attendu, note, Arg.t(octets));
    }

    /** Des appels de `reserver` sur une même instance de ce module : rend chaque début de place, sans signe. */
    private static Cas reserve(String id, Module m, Attendu attendu, String note, long... tailles) {
        List<String> appels = new ArrayList<>();
        for (long t : tailles) {
            appels.add("reserver(" + t + ")");
        }
        return new Cas(id, m, String.join(" puis ", appels), (c, i) -> {
            long[] debuts = new long[tailles.length];
            for (int k = 0; k < tailles.length; k++) {
                debuts[k] = appelerLaFonction(c, i, "reserver", tailles[k])[0] & 0xFFFFFFFFL;
            }
            return debuts;
        }, null, attendu.pour(m.routes().get(0)), note, null, null, 0, null);
    }

    /**
     * GET /echo appelée avec une zone donnée telle quelle, comme le ferait un hôte fautif : après reserver(place) si
     * place n'est pas 0, et l'écriture de `ecrit` à `decalage` octets du début de la place. Le cas a son second avis
     * (avisDeLaZone) : la zone tient-elle dans la place, puis, si oui, ce que le sas doit faire de ses octets ; le
     * tableau doit dire comme lui. Ce second avis suppose une place qui commence à 0, sur une instance neuve : le jeu
     * le vérifie, et l'hôte refuse sinon.
     */
    private static Cas zone(String id, long place, long decalage, byte[] ecrit, long debut, long longueur, Attendu attendu,
            String note) {
        Route r = ECHO.routes().get(0);
        String appel = (place > 0 ? "reserver(" + place + ")" + (ecrit == null ? "" : ", " + montrer(ecrit)
                + (decalage == 0 ? "" : " a " + decalage)) + " puis " : "sans reserver, ") + r.export() + "(" + debut + ", "
                + longueur + ")";
        Attendu complet = attendu.pour(r);
        Avis a = avisDeLaZone(r, place, decalage, ecrit, debut, longueur);
        // Ce que le second avis juge : la zone (l'arrêt « zone » de $texte), puis le sas ; pas ce que la route en fait.
        String table = complet.genre().equals("refus") || complet.genre().equals("arret") && complet.controle().equals("zone")
                ? complet.dire() : "aucun refus";
        return new Cas(id, ECHO, appel, (c, i) -> {
            if (place > 0) {
                long d = appelerLaFonction(c, i, "reserver", place)[0] & 0xFFFFFFFFL;
                if (d != 0) {
                    throw new RefusDeLHote("reserver(" + place + ") rend " + d + " sur une instance neuve, et non 0 : la zone"
                            + " du cas et son second avis supposent une place qui commence a 0");
                }
                if (ecrit != null) {
                    i.memory().write((int) (d + decalage), ecrit);
                }
            }
            return appelerLaFonction(c, i, r.export(), debut, longueur);
        }, r, complet, note, a.dit(), ajouter(contradiction(table, a), arretInconnu(ECHO, complet)), 0, null);
    }

    /**
     * Le second avis sur une zone donnée telle quelle. Sur une instance neuve, la place réservée va de 0 à `place`
     * (rien n'est réservé si place vaut 0), et la mémoire y est à 0, sauf `ecrit`, à `decalage`. La zone (début,
     * longueur), lue sans signe comme le fait le module, doit tenir dans la place : sinon, arrêt sans motif dans
     * $texte (« zone »). Sinon, ses octets sont jugés comme un texte reçu, par avisDuSas.
     */
    private static Avis avisDeLaZone(Route r, long place, long decalage, byte[] ecrit, long debut, long longueur) {
        long d = debut & 0xFFFFFFFFL;
        long l = longueur & 0xFFFFFFFFL;
        String zone = "zone [" + d + ", " + d + " + " + l + ")";
        if (l > place || d > place - l) {
            return new Avis(Attendu.arretDans("$texte", "zone"), zone + " hors de la place reservee [0, " + place + ")");
        }
        byte[] memoire = new byte[(int) Math.max(place, ecrit == null ? 0 : decalage + ecrit.length)];
        if (ecrit != null) {
            System.arraycopy(ecrit, 0, memoire, (int) decalage, ecrit.length);
        }
        Avis a = avisDuSas(r, Arg.t(Arrays.copyOfRange(memoire, (int) d, (int) (d + l))));
        return new Avis(a.refus(), zone + " dans la place reservee [0, " + place + ") : " + a.dit());
    }

    private static Cas zone(String id, long place, byte[] ecrit, long debut, long longueur, Attendu attendu, String note) {
        return zone(id, place, 0, ecrit, debut, longueur, attendu, note);
    }

    private static Arg n(long v) {
        return Arg.n(v);
    }

    private static Arg t(byte[] octets) {
        return Arg.t(octets);
    }

    private static Arg t(String texte) {
        return Arg.t(texte.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] u8(String texte) {
        return texte.getBytes(StandardCharsets.UTF_8);
    }

    /** « C0 80 » : les octets écrits en hexadécimal. */
    private static byte[] hex(String texte) {
        String[] p = texte.trim().split(" +");
        byte[] o = new byte[p.length];
        for (int k = 0; k < p.length; k++) {
            o[k] = (byte) Integer.parseInt(p[k], 16);
        }
        return o;
    }

    private static byte[] fois(int n, String texte) {
        return texte.repeat(n).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] o = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, o, a.length, b.length);
        return o;
    }

    private static final long MAX = Long.MAX_VALUE;
    private static final long MIN = Long.MIN_VALUE;
    private static final String EMOJI = "😀";

    private static List<Cas> cas() {
        List<Cas> l = new ArrayList<>();
        // Le tableau 2.4 : le sas refuse maintenant avec le motif 1.
        l.add(route("B01", SUIVANT, 0, Attendu.rend(1), "", n(0)));
        l.add(route("B02", SUIVANT, 0, Attendu.rend(42), "", n(41)));
        l.add(route("B03", SUIVANT, 0, Attendu.rend(1001), "", n(1000)));
        l.add(route("B04", SUIVANT, 0, Attendu.refus(1), "", n(-1)));
        l.add(route("B05", SUIVANT, 0, Attendu.refus(1), "", n(1001)));
        l.add(route("B06", SUIVANT, 0, Attendu.refus(1), "", n(MIN)));
        l.add(route("B07", SUIVANT, 0, Attendu.refus(1), "", n(MAX)));
        l.add(route("B08", PLUS_UN, 0, Attendu.rend(MAX), "", n(MAX - 1)));
        l.add(route("B09", PLUS_UN, 0, Attendu.arret("depassement de n + 1"), "-", n(MAX)));
        l.add(route("B10", PLUS_UN, 0, Attendu.rend(MIN + 1), "", n(MIN)));
        l.add(route("B11", BORNE_64, 0, Attendu.refus(1), "", n(63)));
        l.add(route("B12", BORNE_64, 0, Attendu.rend(64), "", n(64)));
        l.add(route("B13", BORNE_64, 0, Attendu.refus(1), "avec 63, attrape l'erreur de codage de 3 (a) : 64 en LEB128 signe",
                n(-64)));
        l.add(route("B14", DIX, 0, Attendu.rend(10), "", n(9)));
        l.add(route("B15", DIX, 0, Attendu.arret("resultat"), "le resultat 11 sort de Int<0..10>", n(10)));
        // Le dépassement de `+` par le bas, juste dessous et juste dessus, à deux endroits.
        l.add(route("B16", SOMME, 0, Attendu.arret("depassement de a + b"), "par le bas : MIN + (-1)", n(MIN), n(-1)));
        l.add(route("B17", SOMME, 0, Attendu.rend(MIN), "", n(MIN), n(0)));
        l.add(route("B18", SOMME, 0, Attendu.rend(MIN), "", n(-(1L << 62)), n(-(1L << 62))));
        l.add(route("B19", SOMME, 0, Attendu.arret("depassement de a + b"), "par le bas : -2^62 + (-2^62 - 1) vaudrait MIN - 1",
                n(-(1L << 62)), n(-(1L << 62) - 1)));
        // chaque borne d'entrée, de part et d'autre (borne-64 en haut, l'entrée de GET /dix).
        l.add(route("B20", BORNE_64, 0, Attendu.rend(1000), "la borne haute", n(1000)));
        l.add(route("B21", BORNE_64, 0, Attendu.refus(1), "juste au-dessus", n(1001)));
        l.add(route("B22", DIX, 0, Attendu.refus(1), "juste sous l'entree Int<0..10>", n(-1)));
        l.add(route("B23", DIX, 0, Attendu.rend(1), "la borne basse de l'entree", n(0)));
        l.add(route("B24", DIX, 0, Attendu.refus(1), "juste au-dessus de l'entree : refuse, pas arrete au resultat", n(11)));
        // le contrôle de `+` vaut (a ^ r) & (b ^ r) ; il ne vaut -1 que pour a = b = 0x5555555555555555, la seule paire ou `< 0`
        // et `< -1` différent. Puis ses voisins, et des signes contraires.
        long cinq = 0x5555_5555_5555_5555L;
        l.add(route("B25", SOMME, 0, Attendu.arret("depassement de a + b"), "le controle vaut -1", n(cinq), n(cinq)));
        l.add(route("B26", SOMME, 0, Attendu.arret("depassement de a + b"), "voisin : le controle vaut -4", n(cinq - 1), n(cinq)));
        l.add(route("B27", SOMME, 0, Attendu.rend(MAX), "exactement MAX", n(0x2AAA_AAAA_AAAA_AAAAL), n(cinq)));
        l.add(route("B28", SOMME, 0, Attendu.arret("depassement de a + b"), "MAX + 1", n(0x2AAA_AAAA_AAAA_AAABL), n(cinq)));
        l.add(route("B29", SOMME, 0, Attendu.arret("depassement de a + b"), "par le bas, le controle vaut -3", n(-cinq), n(-cinq)));
        l.add(route("B30", SOMME, 0, Attendu.rend(-5), "signes contraires, resultat negatif", n(5), n(-10)));
        l.add(route("B31", SOMME, 0, Attendu.rend(-1), "signes contraires, resultat negatif", n(0), n(-1)));
        l.add(route("B32", SOMME, 0, Attendu.rend(-1), "signes contraires, resultat negatif", n(1), n(-2)));
        l.add(route("B33", SOMME, 0, Attendu.rend(-5), "les memes, dans l'autre ordre", n(-10), n(5)));

        // `-` : par le haut, par le bas, et les valeurs exactes juste à côté.
        l.add(route("D01", DIFFERENCE, 0, Attendu.rend(2), "", n(5), n(3)));
        l.add(route("D02", DIFFERENCE, 0, Attendu.rend(-2), "", n(3), n(5)));
        l.add(route("D03", DIFFERENCE, 0, Attendu.arret("depassement de a - b"), "par le haut : MAX - (-1) vaudrait MAX + 1", n(MAX),
                n(-1)));
        l.add(route("D04", DIFFERENCE, 0, Attendu.arret("depassement de a - b"), "par le bas : MIN - 1", n(MIN), n(1)));
        l.add(route("D05", DIFFERENCE, 0, Attendu.rend(MAX), "juste sous la borne haute", n(MAX - 1), n(-1)));
        l.add(route("D06", DIFFERENCE, 0, Attendu.rend(MIN), "juste sur la borne basse", n(MIN + 1), n(1)));
        l.add(route("D07", DIFFERENCE, 0, Attendu.rend(MIN), "-1 - MAX vaut exactement MIN", n(-1), n(MAX)));
        l.add(route("D08", DIFFERENCE, 0, Attendu.arret("depassement de a - b"), "-2 - MAX vaudrait MIN - 1", n(-2), n(MAX)));
        l.add(route("D09", DIFFERENCE, 0, Attendu.arret("depassement de a - b"), "0 - MIN vaudrait MAX + 1", n(0), n(MIN)));
        l.add(route("D10", DIFFERENCE, 0, Attendu.rend(MAX), "-1 - MIN vaut exactement MAX", n(-1), n(MIN)));
        l.add(route("D11", DIFFERENCE, 0, Attendu.rend(0), "", n(MIN), n(MIN)));
        // le contrôle de `-` vaut (a ^ b) & (a ^ r) ; -1 pour a = 0xAAAAAAAAAAAAAAAA, b = 0x5555555555555555.
        long alterne = 0xAAAA_AAAA_AAAA_AAAAL;
        l.add(route("D12", DIFFERENCE, 0, Attendu.arret("depassement de a - b"), "le controle vaut -1", n(alterne), n(cinq)));
        l.add(route("D13", DIFFERENCE, 0, Attendu.arret("depassement de a - b"), "voisin : le controle vaut -4", n(alterne + 1),
                n(cinq)));
        l.add(route("D14", DIFFERENCE, 0, Attendu.rend(MIN), "exactement MIN", n(0xD555_5555_5555_5555L), n(cinq)));
        l.add(route("D15", DIFFERENCE, 0, Attendu.arret("depassement de a - b"), "MIN - 1", n(0xD555_5555_5555_5554L), n(cinq)));
        l.add(route("D16", DIFFERENCE, 0, Attendu.arret("depassement de a - b"), "par le haut, le controle vaut -2", n(cinq),
                n(alterne)));
        l.add(route("D17", DIFFERENCE, 0, Attendu.rend(MAX), "exactement MAX", n(0x2AAA_AAAA_AAAA_AAAAL), n(-cinq)));

        // Les six comparaisons, signées, à l'égalité, de part et d'autre et aux extrêmes ; le résultat attendu est
        // calculé par Java.
        long[][] paires = {{1, 2}, {2, 2}, {2, 1}, {-1, 0}, {MIN, MAX}, {MAX, MIN}};
        int numero = 0;
        for (int r = 0; r < COMPARAISONS.routes().size(); r++) {
            for (long[] p : paires) {
                boolean vrai;
                switch (r) {
                    case 0:
                        vrai = p[0] == p[1];
                        break;
                    case 1:
                        vrai = p[0] != p[1];
                        break;
                    case 2:
                        vrai = p[0] < p[1];
                        break;
                    case 3:
                        vrai = p[0] <= p[1];
                        break;
                    case 4:
                        vrai = p[0] > p[1];
                        break;
                    default:
                        vrai = p[0] >= p[1];
                        break;
                }
                l.add(route(String.format("K%02d", ++numero), COMPARAISONS, r, Attendu.rend(vrai ? 1 : 0),
                        p[0] == -1 ? "signee : -1 < 0" : "", n(p[0]), n(p[1])));
            }
        }

        // Un Bool : 0 ou 1 seulement.
        l.add(route("L01", OUI, 0, Attendu.rend(0), "", n(0)));
        l.add(route("L02", OUI, 0, Attendu.rend(1), "", n(1)));
        l.add(route("L03", OUI, 0, Attendu.refus(2), "", n(2)));
        l.add(route("L04", OUI, 0, Attendu.refus(2), "0xFFFFFFFF en i32", n(-1)));
        l.add(route("L05", OUI, 0, Attendu.refus(2), "0x80000000 en i32", n(Integer.MIN_VALUE)));
        l.add(route("L06", OUI, 0, Attendu.refus(2), "", n(Integer.MAX_VALUE)));

        // Les textes de GET /echo (t: Text<1..200>) : acceptés, puis refusés pour le nombre de caractères, NUL, et
        // l'UTF-8 mal formé (Unicode, chapitre 3, table 3-7).
        l.add(echo("E01", u8("bonjour"), Attendu.rendTexte(u8("bonjour")), "ASCII"));
        l.add(echo("E02", u8("éàü"), Attendu.rendTexte(u8("éàü")), "accents, 2 octets chacun"));
        l.add(echo("E03", u8("漢字"), Attendu.rendTexte(u8("漢字")), "ideogrammes, 3 octets chacun"));
        l.add(echo("E04", u8(EMOJI), Attendu.rendTexte(u8(EMOJI)), "emoji, 4 octets"));
        l.add(echo("E05", u8("aé漢" + EMOJI), Attendu.rendTexte(u8("aé漢" + EMOJI)),
                "1, 2, 3 et 4 octets : 4 caracteres"));
        l.add(echo("E06", fois(200, "a"), Attendu.rendTexte(fois(200, "a")), "200 caracteres, la borne haute"));
        l.add(echo("E07", fois(200, EMOJI), Attendu.rendTexte(fois(200, EMOJI)), "200 caracteres de 4 octets"));
        String[][] limites = {
            {"7F", "U+007F, le dernier caractere d'un octet"}, {"C2 80", "U+0080, le premier de 2 octets"},
            {"DF BF", "U+07FF, le dernier de 2 octets"}, {"E0 A0 80", "U+0800, le premier de 3 octets"},
            {"ED 9F BF", "U+D7FF, juste avant les substituts"}, {"EE 80 80", "U+E000, juste apres les substituts"},
            {"EF BF BF", "U+FFFF"}, {"F0 90 80 80", "U+10000, le premier de 4 octets"},
            {"F4 8F BF BF", "U+10FFFF, le dernier caractere"},
        };
        int e = 7;
        for (String[] c : limites) {
            l.add(echo(String.format("E%02d", ++e), hex(c[0]), Attendu.rendTexte(hex(c[0])), c[1]));
        }
        l.add(echo("E17", fois(201, "a"), Attendu.refus(5), "201 caracteres"));
        l.add(echo("E18", fois(201, EMOJI), Attendu.refusDans("$texte", 5),
                "201 caracteres de 4 octets : 804 octets, plus que le plafond, refuse avant d'etre lu").auPlus(100));
        l.add(echo("E19", new byte[0], Attendu.refus(5), "0 caractere, sous la borne basse"));
        l.add(echo("E20", hex("61 00 62"), Attendu.refus(4), "NUL entre deux lettres"));
        l.add(echo("E21", hex("00"), Attendu.refus(4), "NUL seul"));
        String[][] invalides = {
            {"C0 80", "forme trop longue de U+0000"}, {"C1 BF", "forme trop longue (C1)"},
            {"C0 AF", "forme trop longue de /"}, {"E0 80 80", "forme trop longue de 3 octets"},
            {"E0 9F BF", "forme trop longue de 3 octets, la plus haute"}, {"F0 80 80 80", "forme trop longue de 4 octets"},
            {"F0 8F BF BF", "forme trop longue de 4 octets, la plus haute"}, {"E2 82", "coupe : 3 octets annonces, 2 recus"},
            {"F0 9F 98", "coupe : 4 octets annonces, 3 recus"}, {"61 C3", "coupe apres un caractere"},
            {"C3 41", "un octet de suite attendu, une lettre recue"}, {"E2 28 A1", "second octet invalide"},
            {"F0 9F 98 41", "quatrieme octet invalide"}, {"ED A0 80", "U+D800, un substitut"},
            {"ED BF BF", "U+DFFF, un substitut"}, {"ED A0 80 ED B0 80", "une paire de substituts (CESU-8)"},
            {"F4 90 80 80", "U+110000, au-dela de U+10FFFF"}, {"F5 80 80 80", "F5 ne commence aucun caractere"},
            {"F8 88 80 80 80", "forme de 5 octets"}, {"FC 84 80 80 80 80", "forme de 6 octets"}, {"FE", "FE"},
            {"FF", "FF"}, {"80", "un octet de suite seul"}, {"BF", "un octet de suite seul"},
        };
        e = 21;
        for (String[] c : invalides) {
            l.add(echo(String.format("E%02d", ++e), hex(c[0]), Attendu.refus(3), c[1]));
        }
        l.add(echo(String.format("E%02d", ++e), concat(fois(199, "a"), hex("C3")), Attendu.refus(3),
                "coupe au bout d'un texte de 200 octets"));
        // un octet de suite juste hors de 80..BF, au deuxième, troisième et quatrième octet ; puis les voisins valides, juste
        // dedans.
        String[][] frontieres = {
            {"C2 7F", "3", "deuxieme octet juste sous 80"}, {"C2 C0", "3", "deuxieme octet juste au-dessus de BF"},
            {"E0 A0 7F", "3", "troisieme octet juste sous 80"}, {"E0 A0 C0", "3", "troisieme octet juste au-dessus de BF"},
            {"F0 90 80 7F", "3", "quatrieme octet juste sous 80"}, {"F0 90 80 C0", "3", "quatrieme octet juste au-dessus de BF"},
            {"C2 BF", "0", "U+00BF : deuxieme octet BF"}, {"E0 A0 BF", "0", "U+083F : troisieme octet BF"},
            {"F0 90 80 BF", "0", "U+1003F : quatrieme octet BF"}, {"E1 80 80", "0", "U+1000 : apres E1, la suite reprend a 80"},
        };
        e = 46;
        for (String[] c : frontieres) {
            byte[] o = hex(c[0]);
            l.add(echo(String.format("E%02d", ++e), o, c[1].equals("3") ? Attendu.refus(3) : Attendu.rendTexte(o), c[2]));
        }
        l.add(echo("E57", hex("61 00 FF"), Attendu.refus(4), "NUL, puis un octet mal forme : le NUL est lu d'abord"));
        l.add(echo("E58", hex("00 80"), Attendu.refus(4), "NUL, puis un octet de suite seul"));
        l.add(echo("E59", hex("00 C3"), Attendu.refus(4), "NUL, puis un caractere coupe"));
        l.add(echo("E60", hex("61 00 ED A0 80"), Attendu.refus(4), "NUL, puis un substitut"));
        l.add(echo("E61", hex("FF 00"), Attendu.refus(3), "un octet mal forme, puis NUL : la faute est lue d'abord"));
        l.add(echo("E62", hex("C3 00"), Attendu.refus(3), "00 tient la place d'un octet de suite : c'est C3 qui est mal forme"));
        l.add(echo("E63", concat(fois(201, "a"), hex("FF")), Attendu.refus(3),
                "201 caracteres puis FF, sous le plafond : la lecture trouve la faute avant le compte"));
        l.add(echo("E64", concat(fois(201, "a"), hex("00")), Attendu.refus(4), "201 caracteres puis NUL : le NUL avant le compte"));
        // au plus 800 octets (200 caractères de 4 octets), refuse d'emblée au-delà, sans rien lire.
        l.add(echo("E65", fois(800, "a"), Attendu.refus(5), "800 octets, sous le plafond : lu, puis 800 caracteres, trop"));
        // Au plus 100 instructions : autant pour 801 octets que pour la page entière, le travail ne suit pas la longueur.
        l.add(echo("E66", concat(fois(200, EMOJI), u8("a")), Attendu.refusDans("$texte", 5),
                "801 octets, un de plus que le plafond : refuse avant d'etre lu").auPlus(100));
        l.add(echo("E67", concat(hex("FF"), fois(800, "a")), Attendu.refusDans("$texte", 5),
                "801 octets ET mal forme : le plafond passe avant la lecture").auPlus(100));
        l.add(echo("E68", fois(PAGE, "a"), Attendu.refusDans("$texte", 5),
                "la page entiere : refusee en autant d'instructions que 801 octets, sans la lire").auPlus(100));

        // GET /court (t: Text<0..200>) -> Text<1..10>, puis GET /second (a: Text<1..5>, b: Text<0..3>) -> Text.
        l.add(route("X01", TEXTES, 0, Attendu.arret("resultat"), "0 caractere rendu, Text<1..10>", t("")));
        l.add(route("X02", TEXTES, 0, Attendu.rendTexte(u8("a")), "", t("a")));
        l.add(route("X03", TEXTES, 0, Attendu.rendTexte(u8("0123456789")), "10 caracteres, la borne haute du resultat",
                t("0123456789")));
        l.add(route("X04", TEXTES, 0, Attendu.arret("resultat"), "11 caracteres rendus", t("01234567890")));
        l.add(route("X05", TEXTES, 0, Attendu.rendTexte(fois(10, EMOJI)), "10 caracteres, 40 octets", t(fois(10, EMOJI))));
        l.add(route("X06", TEXTES, 0, Attendu.arret("resultat"), "11 caracteres, 44 octets : ce sont les caracteres qui comptent",
                t(fois(11, EMOJI))));
        l.add(route("X07", TEXTES, 0, Attendu.refus(5), "le parametre est un Text<0..200>", t(fois(201, "a"))));
        l.add(route("X08", TEXTES, 1, Attendu.rendTexte(new byte[0]), "le second texte, vide", t("a"), t("")));
        l.add(route("X09", TEXTES, 1, Attendu.rendTexte(u8("xyz")), "", t("abcde"), t("xyz")));
        l.add(route("X10", TEXTES, 1, Attendu.refus(5), "le premier, sous sa borne basse", t(""), t("x")));
        l.add(route("X11", TEXTES, 1, Attendu.refus(5), "le premier, 6 caracteres", t("abcdef"), t("x")));
        l.add(route("X12", TEXTES, 1, Attendu.refus(5), "le second, 4 caracteres", t("a"), t("wxyz")));
        l.add(route("X13", TEXTES, 1, Attendu.refus(3), "le second, mal forme", t("a"), t(hex("C0 80"))));
        l.add(route("X14", TEXTES, 1, Attendu.refus(3), "le premier, mal forme", t(hex("C0 80")), t("x")));
        l.add(route("X15", TEXTES, 1, Attendu.refus(4), "le second, NUL", t("a"), t(hex("00"))));
        l.add(route("X16", TEXTES, 1, Attendu.rendTexte(u8("ééé")), "5 et 3 caracteres, 20 et 6 octets",
                t(fois(5, EMOJI)), t("ééé")));
        l.add(route("X17", TEXTES, 0, Attendu.arret("resultat"), "200 caracteres : le sas les admet, Text<1..10> non",
                t(fois(200, "a"))));
        l.add(route("X18", TEXTES, 0, Attendu.arret("resultat"), "200 caracteres, 800 octets : le plafond pile",
                t(fois(200, EMOJI))));
        l.add(route("X19", TEXTES, 0, Attendu.refusDans("$texte", 5), "801 octets", t(concat(fois(200, EMOJI), u8("a")))));
        l.add(route("X20", TEXTES, 1, Attendu.refusDans("$texte", 5), "le premier, 21 octets, plus que 20",
                t(concat(fois(5, EMOJI), u8("a"))), t("x")));
        l.add(route("X21", TEXTES, 1, Attendu.rendTexte(fois(3, EMOJI)), "le second, 12 octets, le plafond pile", t("a"),
                t(fois(3, EMOJI))));
        l.add(route("X22", TEXTES, 1, Attendu.refusDans("$texte", 5), "le second, 13 octets, plus que 12", t("a"),
                t(concat(fois(3, EMOJI), u8("a")))));
        l.add(route("X23", TEXTES, 1, Attendu.refusDans("$texte", 5), "le premier remplit presque la page : refuse sans "
                + "etre lu", t(fois(PAGE - 1, "a")), t("x")).auPlus(100));
        l.add(route("X24", TEXTES, 1, Attendu.refusDans("$texte", 5), "le second remplit presque la page : refuse sans "
                + "etre lu, apres le premier", t("a"), t(fois(PAGE - 1, "b"))).auPlus(300));
        // une faute dans chaque paramètre, celle du premier l'emporte.
        l.add(route("X25", TEXTES, 1, Attendu.refus(5), "le premier, 6 caracteres, puis le second, NUL : le premier "
                + "parametre d'abord", t("abcdef"), t(hex("00"))));

        // reserver, sur echo puis sur textes (une page chacun) : la place ne fait qu'avancer, et doit tenir dans ce qui reste
        // (refus 6). Trois places : la troisième doit commencer ou la deuxième finit.
        int rr = 0;
        for (Module m : List.of(ECHO, TEXTES)) {
            l.add(reserve(String.format("R%02d", ++rr), m, Attendu.rend(0), "", 0));
            l.add(reserve(String.format("R%02d", ++rr), m, Attendu.rend(0), "la page entiere", PAGE));
            l.add(reserve(String.format("R%02d", ++rr), m, Attendu.refus(6), "la memoire est pleine", PAGE, 1));
            l.add(reserve(String.format("R%02d", ++rr), m, Attendu.refus(6), "une page et un octet", PAGE + 1));
            l.add(reserve(String.format("R%02d", ++rr), m, Attendu.refus(6), "0xFFFFFFFF : 4294967295 octets, sans signe", -1));
            l.add(reserve(String.format("R%02d", ++rr), m, Attendu.rend(0, 10), "libre avance de 10", 10, 10));
            l.add(reserve(String.format("R%02d", ++rr), m, Attendu.rend(0, 10, 20), "trois places", 10, 10, 10));
        }

        // Une zone que l'hôte n'a pas réservée : un bogue de l'hôte, arrêt sans motif dans $texte.
        l.add(zone("Z01", 0, null, 0, 5, Attendu.arretDans("$texte", "zone"), "rien n'est reserve"));
        l.add(zone("Z02", 10, null, 0, 11, Attendu.arretDans("$texte", "zone"), "un octet de trop"));
        l.add(zone("Z03", 10, null, 5, 6, Attendu.arretDans("$texte", "zone"), "commence dedans, finit dehors"));
        l.add(zone("Z04", 10, null, -1, 2, Attendu.arretDans("$texte", "zone"), "debut 0xFFFFFFFF : la somme passerait 2^32"));
        l.add(zone("Z05", 10, null, 10, 0, Attendu.refus(5), "zone vide au bout de la place : admise, puis 0 caractere"));
        l.add(zone("Z06", 10, u8("bonjourxyz"), 3, 4, Attendu.rendTexte(u8("jour")), "une partie de la place"));
        l.add(zone("Z07", 10, u8("bonjourxyz"), 0, 10, Attendu.rendTexte(u8("bonjourxyz")), "la place entiere"));
        l.add(zone("Z08", 3, hex("E2 82 AC"), 0, 2, Attendu.refus(3),
                "coupe par la fin de la zone, meme si l'octet qui la suit le completerait"));
        // une longueur de 2^31 ou plus (le premier test de la zone, sans signe) ; un caractère coupe par la fin de la zone après
        // un premier caractère ; un caractère coupe, ou entier, sur le dernier octet de la mémoire.
        l.add(zone("Z09", 3, null, 1, -1, Attendu.arretDans("$texte", "zone"), "longueur 0xFFFFFFFF, l'i32 -1"));
        l.add(zone("Z10", 10, null, 0, Integer.MIN_VALUE, Attendu.arretDans("$texte", "zone"),
                "longueur 0x80000000, l'i32 -2147483648"));
        l.add(zone("Z11", 4, hex("61 E2 82 AC"), 0, 3, Attendu.refus(3),
                "coupe par la fin de la zone a l'octet 1, l'octet qui la suit le completerait"));
        l.add(zone("Z12", PAGE, PAGE - 1, hex("C2"), PAGE - 1, 1, Attendu.refus(3), "coupe sur le dernier octet de la memoire"));
        l.add(zone("Z13", PAGE, PAGE - 1, u8("a"), PAGE - 1, 1, Attendu.rendTexte(u8("a")), "le dernier octet de la memoire"));
        l.add(zone("Z14", PAGE, PAGE - 2, hex("C3 A9"), PAGE - 2, 2, Attendu.rendTexte(hex("C3 A9")),
                "un caractere de 2 octets qui finit la memoire"));
        l.add(zone("Z15", PAGE, PAGE - 2, hex("E2 82"), PAGE - 2, 2, Attendu.refus(3), "3 octets annonces, 2 avant la fin"));
        l.add(zone("Z16", PAGE, PAGE - 3, hex("F0 9F 98"), PAGE - 3, 3, Attendu.refus(3), "4 octets annonces, 3 avant la fin"));
        return l;
    }

    // ------------------------------------------------------------------ le programme

    private static int reussis;
    private static int echoues;

    private static void ligne(boolean ok, String id, String groupe, String texte) {
        if (ok) {
            reussis++;
        } else {
            echoues++;
        }
        System.out.println(String.format("%-7s %-5s [%s] %s", ok ? "REUSSI" : "ECHOUE", id, groupe, texte));
    }

    private static void detail(String texte) {
        System.out.println("                " + texte);
    }

    /**
     * La faute des arguments du programme ; null s'ils conviennent. Il en faut exactement deux, le dossier des modules
     * et celui des sources : sans les sources, les lignes M ne compareraient plus le type lu par Endive au source, et
     * diraient REUSSI quand même.
     */
    private static String fauteDesArguments(String[] args) {
        return args.length == 2 ? null : args.length + " argument(s) donne(s), il en faut deux : le dossier des modules et le "
                + "dossier des sources, que les lignes M relisent (sans lui, rien ne serait compare au source)";
    }

    public static void main(String[] args) throws IOException {
        String faute = fauteDesArguments(args);
        if (faute != null) {
            System.out.println("ECHEC : " + faute + ". Usage : java -cp <classes>;<jar d'Endive>;<out du compilateur> Banc"
                    + " <dossier des modules> <dossier des sources>");
            System.exit(2);
        }
        Path dossier = Path.of(args[0]).toAbsolutePath().normalize();
        Path sources = Path.of(args[1]).toAbsolutePath().normalize();
        if (!Files.isDirectory(sources)) {
            System.out.println("ECHEC : dossier des sources absent : " + sources);
            System.exit(2);
        }
        // Le manifeste des jar ne porte pas de version ; leur pom.properties, si. L'identité exacte des jar est
        // vérifiée par banc.ps1 (taille et SHA-256), avant ce programme.
        System.out.println("Moteur : Endive (runtime " + versionDe("runtime") + ", wasm " + versionDe("wasm")
                + ", lues dans les pom.properties des jar), Java " + System.getProperty("java.version"));

        Map<Module, Charge> charges = new LinkedHashMap<>();
        Map<Module, byte[]> octets = new LinkedHashMap<>();
        int numero = 0;
        for (Module m : MODULES) {
            numero++;
            Path fichier = dossier.resolve(m.dossier()).resolve("module.wasm");
            if (!Files.isRegularFile(fichier)) {
                System.out.println("ECHEC : module absent : " + fichier);
                System.exit(2);
            }
            octets.put(m, Files.readAllBytes(fichier));
            Charge c = charger(m, octets.get(m), sources, numero);
            if (c != null) {
                charges.put(m, c);
            }
        }

        List<Cas> tous = cas();
        Set<String> vus = new HashSet<>();
        List<String> releve = new ArrayList<>();
        for (Cas c : tous) {
            if (!vus.add(c.id())) {
                ligne(false, c.id(), c.module().dossier(), "identifiant de cas en double dans le tableau du banc");
            }
            Charge charge = charges.get(c.module());
            if (charge == null) {
                ligne(false, c.id(), c.module().dossier(), c.appel() + " : module non charge, cas non joue");
                continue;
            }
            Issue i = jouer(charge, c.jeu(), c.verifiee(), false);
            releve.add(ligneDuReleve(c, octets.get(c.module()), i));
            ligne(c.reussit(i), c.id(), c.module().dossier(), c.appel() + " " + i.dire() + " ; attendu : " + c.attendu().dire()
                    + (c.instructions() == 0 ? "" : ", en au plus " + c.instructions() + " instructions (" + i.instructions()
                            + " executees)")
                    + (c.avis() == null ? "" : " ; second avis : " + c.avis())
                    + (c.note().isEmpty() ? "" : " ; " + c.note()));
            if (c.contradiction() != null) {
                detail(c.contradiction());
            }
        }
        ecrireLeReleve(dossier.resolve(RELEVE), releve);

        modulesFaux();
        temoins(charges);

        System.out.println();
        System.out.println("Banc Endive : " + reussis + " REUSSI, " + echoues + " ECHOUE.");
        System.exit(echoues == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ le relevé, pour l'hôte minimal

    /** Le nom du relevé, écrit dans le dossier des modules. */
    static final String RELEVE = "releve-des-cas.tsv";

    /**
     * Champs séparés par une tabulation, en ASCII : `cas`, l'identifiant, le dossier du module, le SHA-256 du module
     * joué, la sorte (`route`, ou `autre` pour un jeu que l'hôte ne fait pas : reserver seul, une zone donnée telle
     * quelle), l'export, les arguments (`n:<nombre>` ou `t:<octets en hexadécimal>`, séparés par une virgule ; `-`
     * s'il n'y en a pas), le genre de l'issue, sa valeur (les valeurs rendues, le motif d'un refus, le contrôle d'un
     * arrêt), ce qu'en a dit le moteur ou l'hôte du banc, et REUSSI ou ECHOUE.
     */
    private static String ligneDuReleve(Cas c, byte[] module, Issue i) {
        boolean route = c.arguments() != null && c.verifiee() != null;
        List<String> arguments = new ArrayList<>();
        if (route) {
            for (Arg a : c.arguments()) {
                arguments.add(a.texte() == null ? "n:" + a.nombre() : "t:" + enHex(a.texte()));
            }
        }
        String valeur;
        switch (i.genre()) {
            case "rend":
                if (i.octets() != null) {
                    valeur = "t:" + enHex(i.octets());
                } else {
                    List<String> v = new ArrayList<>();
                    for (long x : i.rendu()) {
                        v.add("n:" + x);
                    }
                    valeur = v.isEmpty() ? "-" : String.join(",", v);
                }
                break;
            case "refus":
                valeur = String.valueOf(i.motif());
                break;
            case "arret":
                valeur = i.controle();
                break;
            default:
                valeur = "-";
                break;
        }
        return String.join("\t", "cas", c.id(), c.module().dossier(), empreinte(module), route ? "route" : "autre",
                route ? c.verifiee().export() : "-", arguments.isEmpty() ? "-" : String.join(",", arguments), i.genre(),
                champDuReleve(valeur), champDuReleve(i.detail() == null ? "-" : i.detail()), c.reussit(i) ? "REUSSI" : "ECHOUE");
    }

    /** Un champ du relevé : ASCII imprimable, sans tabulation (tout autre caractère devient `?`), jamais vide. */
    private static String champDuReleve(String texte) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < texte.length(); k++) {
            char x = texte.charAt(k);
            sb.append(x >= 0x20 && x < 0x7F ? x : '?');
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    private static String enHex(byte[] octets) {
        StringBuilder sb = new StringBuilder();
        for (byte b : octets) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }

    private static String empreinte(byte[] octets) {
        try {
            return enHex(MessageDigest.getInstance("SHA-256").digest(octets));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 absent du JDK", e);
        }
    }

    /** Écrit le relevé (fichier partiel, puis renommage), avec son en-tête et sa ligne de fin, qui compte les cas. */
    private static void ecrireLeReleve(Path fichier, List<String> lignes) throws IOException {
        StringBuilder sb = new StringBuilder("# releve des cas du banc, format 1\n");
        for (String l : lignes) {
            sb.append(l).append('\n');
        }
        sb.append("fin\t").append(lignes.size()).append('\n');
        Path partiel = fichier.resolveSibling(fichier.getFileName() + ".partiel");
        Files.write(partiel, sb.toString().getBytes(StandardCharsets.US_ASCII));
        Files.move(partiel, fichier, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        System.out.println("Releve : " + lignes.size() + " cas ecrits dans " + fichier + " (rejoues par l'hote minimal,"
                + " hote\\hote.ps1)");
    }

    /** Charge un module, l'instancie, et le compare à ce que le banc attend (ligne M) ; null s'il y a une faute. */
    private static Charge charger(Module m, byte[] octets, Path sources, int numero) throws IOException {
        List<String> fautes = new ArrayList<>();
        String source;
        String faute = fauteDuSource(sources, m);
        if (faute == null) {
            source = m.routes().size() == 1 ? "le source declare " + m.routes().get(0).signature()
                    : "le source declare les " + m.routes().size() + " signatures attendues";
        } else {
            fautes.add(faute);
            source = "source non conforme";
        }
        Charge c = null;
        try {
            c = new Charge(m, octets, lire(octets));
            instancier(c, new Suivi(), false).close();
        } catch (WasmEngineException e) {
            fautes.add("refuse par le moteur : " + e.getClass().getSimpleName() + " : " + e.getMessage());
        }
        String vu = "";
        if (c != null) {
            StringBuilder lu = new StringBuilder();
            fautes.addAll(fautes(c, lu));
            vu = lu.toString();
        }
        ligne(fautes.isEmpty(), "M" + numero, m.dossier(), "charge et valide par Endive (" + octets.length + " octets) : "
                + vu + " ; " + source);
        for (String f : fautes) {
            detail(f);
        }
        return fautes.isEmpty() ? c : null;
    }

    /** La faute si le source ne déclare pas exactement les routes que le banc attend ; null s'il les déclare. */
    private static String fauteDuSource(Path sources, Module m) throws IOException {
        Path fichier = sources.resolve(m.dossier() + ".lg");
        if (!Files.isRegularFile(fichier)) {
            return "source absent : " + fichier;
        }
        return fauteDuTexteSource(m.dossier() + ".lg", new String(Files.readAllBytes(fichier), StandardCharsets.UTF_8), m);
    }

    /**
     * La faute si les routes de ce texte, relues par l'analyseur syntaxique du compilateur (qui saute les
     * commentaires), ne sont pas, dans l'ordre, exactement celles du tableau du banc ; null sinon.
     */
    private static String fauteDuTexteSource(String nom, String texte, Module m) {
        List<String> lues;
        try {
            lues = signaturesDuSource(nom, texte);
        } catch (IllegalStateException e) {
            return "source " + nom + " non relu : " + e.getMessage();
        }
        List<String> attendues = new ArrayList<>();
        for (Route r : m.routes()) {
            attendues.add(r.signature());
        }
        if (!lues.equals(attendues)) {
            return "le source " + nom + " declare " + lues + " (relu par l'analyseur syntaxique du compilateur), le banc "
                    + "attend " + attendues + " : son tableau est a mettre a jour avec le source";
        }
        return null;
    }

    private static final String NOMS_DE_LA_RELECTURE = "langage.diagnostic.Journal (son constructeur sans argument, "
            + "aDesErreurs, nbErreurs), langage.syntaxe.AnalyseurSyntaxique (son constructeur (String, String, Journal), "
            + "analyser), declarations (du programme que rend analyser), langage.syntaxe.Arbre$DeclRoute, "
            + "langage.syntaxe.Afficheur.signature";

    /**
     * Une exception levée par le compilateur lui-même (InvocationTargetException) est dite telle quelle : sa classe,
     * où elle est née, son message ; ce n'est pas un analyseur introuvable.
     */
    private static String messageDeRelecture(String nom, ReflectiveOperationException e) {
        if (e instanceof InvocationTargetException) {
            Throwable cause = e.getCause();
            if (cause == null) {
                return "le compilateur a leve une exception sans cause en relisant " + nom;
            }
            StackTraceElement[] pile = cause.getStackTrace();
            return "le compilateur a leve " + cause.getClass().getName() + (pile.length == 0 ? ""
                    : " (" + pile[0].getClassName() + "." + pile[0].getMethodName() + ", ligne " + pile[0].getLineNumber()
                            + ")") + " en relisant " + nom + " : "
                    + (cause.getMessage() == null ? "sans message" : ascii(cause.getMessage()));
        }
        return "analyseur syntaxique du compilateur introuvable ou illisible (" + e.getClass().getSimpleName() + " : "
                + ascii(String.valueOf(e.getMessage())) + ") : le dossier out du compilateur doit etre dans le classpath du"
                + " banc, et avoir les noms que la relecture prend : " + NOMS_DE_LA_RELECTURE;
    }

    /** Un texte venu d'ailleurs (un message d'exception), en ASCII : un caractère hors de 0x20..0x7E devient \\uXXXX. */
    private static String ascii(String texte) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < texte.length(); k++) {
            char ch = texte.charAt(k);
            sb.append(ch >= 0x20 && ch < 0x7F ? String.valueOf(ch) : String.format("\\u%04X", (int) ch));
        }
        return sb.toString();
    }

    /**
     * Les signatures des routes d'un source, dans l'ordre, telles que le compilateur lui-même les lit : son analyseur
     * syntaxique (AnalyseurSyntaxique, qui saute les commentaires), puis Afficheur.signature, la forme que le rapport
     * donne aussi. Par réflexion, pour que Banc.java se compile sans le compilateur ; le dossier `out` du compilateur doit
     * être dans le classpath. Lève IllegalStateException si l'analyseur manque, si le compilateur lève une exception en
     * le lisant (messageDeRelecture), ou si le source a une erreur de syntaxe.
     */
    private static List<String> signaturesDuSource(String nom, String texte) {
        try {
            Class<?> journal = Class.forName("langage.diagnostic.Journal");
            Object j = journal.getConstructor().newInstance();
            Object analyseur = Class.forName("langage.syntaxe.AnalyseurSyntaxique")
                    .getConstructor(String.class, String.class, journal).newInstance(nom, texte, j);
            Object programme = analyseur.getClass().getMethod("analyser").invoke(analyseur);
            if (Boolean.TRUE.equals(journal.getMethod("aDesErreurs").invoke(j))) {
                throw new IllegalStateException("l'analyseur syntaxique du compilateur y trouve "
                        + journal.getMethod("nbErreurs").invoke(j) + " erreur(s)");
            }
            Class<?> declRoute = Class.forName("langage.syntaxe.Arbre$DeclRoute");
            Method signature = Class.forName("langage.syntaxe.Afficheur").getMethod("signature", declRoute);
            List<String> signatures = new ArrayList<>();
            for (Object d : (List<?>) programme.getClass().getMethod("declarations").invoke(programme)) {
                if (declRoute.isInstance(d)) {
                    signatures.add((String) signature.invoke(null, d));
                }
            }
            return signatures;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(messageDeRelecture(nom, e));
        }
    }

    // ------------------------------------------------------------------ ce que le moteur a lu, contre ce que le banc attend

    /**
     * Ce qui ne va pas dans un module tel qu'Endive l'a lu, comparé à ce que le banc tire des signatures ; vide si tout
     * va. `vu` reçoit ce qui a été lu, pour la ligne du module.
     */
    private static List<String> fautes(Charge c, StringBuilder vu) {
        WasmModule w = c.lu;
        Module m = c.module;
        List<String> fautes = new ArrayList<>();

        // L'import : hote.refuser, (i32) -> (), s'il y a une entrée à refuser ; aucun sinon.
        int nbImports = w.importSection().importCount();
        List<String> imports = new ArrayList<>();
        for (int k = 0; k < nbImports; k++) {
            Import i = w.importSection().getImport(k);
            imports.add(i.module() + "." + i.name() + (i instanceof FunctionImport f
                    ? " " + decrire(w.typeSection().getType(f.typeIndex())) : " (" + i.importType() + ")"));
        }
        List<String> importsAttendus = m.refuse() ? List.of("hote.refuser (i32) -> ()") : List.of();
        if (!imports.equals(importsAttendus)) {
            fautes.add("imports : " + imports + ", attendu " + importsAttendus
                    + (m.refuse() ? " (une entree a refuser)" : " (aucune entree a refuser)"));
        }

        // La mémoire : de taille fixe, depuis les bornes des textes ; aucune sans texte.
        int nbMemoires = w.memorySection().map(s -> s.memoryCount()).orElse(0);
        String memoire = "aucune memoire";
        if (nbMemoires == 1) {
            MemoryLimits l = w.memorySection().get().getMemory(0).limits();
            memoire = "memoire de " + l.initialPages() + " a " + l.maximumPages() + " page(s)" + (l.shared() ? ", partagee" : "");
        } else if (nbMemoires > 1) {
            memoire = nbMemoires + " memoires";
        }
        String memoireAttendue = m.pages() == 0 ? "aucune memoire" : "memoire de " + m.pages() + " a " + m.pages() + " page(s)";
        if (!memoire.equals(memoireAttendue)) {
            fautes.add(memoire + ", attendu " + memoireAttendue + " (minimum = maximum, 4 octets par caractere des textes"
                    + " recus, une page au moins ; aucune sans texte)");
        }

        // La globale `libre`, avec la mémoire.
        List<String> globales = new ArrayList<>();
        for (int k = 0; k < w.globalSection().globalCount(); k++) {
            Global g = w.globalSection().getGlobal(k);
            List<String> init = new ArrayList<>();
            for (Instruction i : g.initInstructions()) {
                if (i.opcode() != OpCode.END) {
                    init.add(i.opcode() + (i.operandCount() > 0 ? " " + i.operand(0) : ""));
                }
            }
            globales.add((g.mutabilityType() == MutabilityType.Var ? "mut " : "") + nom(g.valueType()) + " = "
                    + String.join(", ", init));
        }
        List<String> globalesAttendues = m.pages() == 0 ? List.of() : List.of("mut i32 = I32_CONST 0");
        if (!globales.equals(globalesAttendues)) {
            fautes.add("globales : " + globales + ", attendu " + globalesAttendues);
        }

        // Rien d'autre : ni table, ni données, ni éléments, ni fonction de départ.
        if (w.tableSection().tableCount() != 0) {
            fautes.add("attendu : aucune table, trouve " + w.tableSection().tableCount());
        }
        if (w.dataSection() != null && w.dataSection().dataSegmentCount() != 0) {
            fautes.add("attendu : aucun segment de donnees, trouve " + w.dataSection().dataSegmentCount());
        }
        if (w.elementSection() != null && w.elementSection().elementCount() != 0) {
            fautes.add("attendu : aucun element, trouve " + w.elementSection().elementCount());
        }
        if (w.startSection().isPresent()) {
            fautes.add("attendu : aucune fonction de depart");
        }

        // Les fonctions et leur type : les routes, puis reserver et $texte s'il y a un texte.
        int nbFonctions = w.functionSection().functionCount();
        if (nbFonctions != m.nbFonctions()) {
            fautes.add(nbFonctions + " fonction(s) definie(s), attendu " + m.nbFonctions() + " (les routes"
                    + (m.textes() ? ", reserver et $texte)" : ")"));
        }
        for (int k = 0; k < Math.min(nbFonctions, m.nbFonctions()); k++) {
            int numero = nbImports + k;
            String type = decrire(w.typeSection().getType(w.functionSection().getFunctionType(k)));
            // $texte reçoit la zone (début, longueur) et le plafond d'octets du paramètre.
            String attendu = k < m.routes().size() ? m.routes().get(k).typeAttendu()
                    : k == m.routes().size() ? "(i32) -> (i32)" : "(i32, i32, i32) -> (i32)";
            if (!type.equals(attendu)) {
                fautes.add("type de la fonction " + numero + " (" + m.nomDeLaFonction(numero) + ") : " + type + ", attendu "
                        + attendu + (k < m.routes().size() ? " (le source declare " + m.routes().get(k).signature() + ")" : ""));
            }
        }

        // Les exports, dans l'ordre : chaque route sous son texte, puis reserver et la mémoire.
        List<String> exports = new ArrayList<>();
        for (int k = 0; k < w.exportSection().exportCount(); k++) {
            Export e = w.exportSection().getExport(k);
            exports.add(e.name() + " (" + (e.exportType() == ExternalType.FUNCTION ? "fonction"
                    : e.exportType() == ExternalType.MEMORY ? "memoire" : e.exportType().toString()) + " " + e.index() + ")");
        }
        List<String> exportsAttendus = new ArrayList<>();
        for (int k = 0; k < m.routes().size(); k++) {
            exportsAttendus.add(m.routes().get(k).export() + " (fonction " + (m.nbImports() + k) + ")");
        }
        if (m.textes()) {
            exportsAttendus.add("reserver (fonction " + m.numeroDeReserver() + ")");
            exportsAttendus.add("memoire (memoire 0)");
        }
        if (!exports.equals(exportsAttendus)) {
            fautes.add("exports : " + exports + ", attendu " + exportsAttendus);
        }

        // Le marqueur. Tout ce qui est imprimé reste en ASCII : la console Windows n'est pas forcément en UTF-8.
        String marqueur = "absent";
        for (CustomSection s : w.customSections()) {
            if (s.name().equals("langage:genere")) {
                marqueur = s instanceof UnknownCustomSection u
                        ? "\"" + new String(u.bytes(), StandardCharsets.UTF_8) + "\"" : "(contenu non lu)";
            }
        }
        if (!marqueur.equals("\"module.wasm\"")) {
            fautes.add("marqueur langage:genere attendu, portant module.wasm : " + marqueur);
        }

        // Les refus : chaque `call 0` a son motif juste avant et `unreachable` juste après ; les motifs, les arrêts sans motif
        // et les appels de $texte de chaque fonction sont ceux que le banc attend.
        List<String> refus = new ArrayList<>();
        List<String> arrets = new ArrayList<>();
        for (int k = 0; k < Math.min(nbFonctions, m.nbFonctions()); k++) {
            int numero = nbImports + k;
            String nom = m.nomDeLaFonction(numero);
            List<AnnotatedInstruction> ins = w.codeSection().getFunctionBody(k).instructions();
            List<Long> motifs = new ArrayList<>();
            int nbArrets = 0;
            int appelsDeTexte = 0;
            for (int j = 0; j < ins.size(); j++) {
                AnnotatedInstruction i = ins.get(j);
                if (i.opcode() == OpCode.CALL) {
                    if (c.estUnRefus(i)) {
                        if (j == 0 || ins.get(j - 1).opcode() != OpCode.I32_CONST) {
                            fautes.add(nom + " : un refus (call 0) sans motif ecrit juste avant");
                        } else {
                            motifs.add(ins.get(j - 1).operand(0));
                        }
                        if (j + 1 >= ins.size() || ins.get(j + 1).opcode() != OpCode.UNREACHABLE) {
                            fautes.add(nom + " : un refus (call 0) qui n'est pas suivi de unreachable : si l'hote rendait"
                                    + " la main, le module continuerait");
                        }
                    } else if (m.textes() && k < m.routes().size() && i.operand(0) == m.numeroDeTexte()) {
                        appelsDeTexte++;
                    } else {
                        fautes.add(nom + " : appel inattendu de la fonction " + i.operand(0));
                    }
                } else if (i.opcode() == OpCode.UNREACHABLE && !(j > 0 && c.estUnRefus(ins.get(j - 1)))) {
                    nbArrets++;
                }
            }
            List<Long> motifsAttendus;
            int arretsAttendus;
            int appelsAttendus = 0;
            if (k < m.routes().size()) {
                Route r = m.routes().get(k);
                motifsAttendus = r.refusDuSas();
                arretsAttendus = r.arrets().size();
                appelsAttendus = r.nbTextes();
            } else if (numero == m.numeroDeReserver()) {
                motifsAttendus = List.of(6L);
                arretsAttendus = 0;
            } else {
                // $texte : le plafond (5), NUL (4), tête invalide, caractère coupé, suite invalide (3) ; la zone, sans motif.
                motifsAttendus = List.of(5L, 4L, 3L, 3L, 3L);
                arretsAttendus = 1;
            }
            if (!motifs.equals(motifsAttendus)) {
                fautes.add(nom + " : refus " + motifs + ", attendu " + motifsAttendus);
            }
            if (nbArrets != arretsAttendus) {
                fautes.add(nom + " : " + nbArrets + " arret(s) sans motif, attendu " + arretsAttendus);
            }
            if (appelsDeTexte != appelsAttendus) {
                fautes.add(nom + " : " + appelsDeTexte + " appel(s) de $texte, attendu " + appelsAttendus + " (un par texte recu)");
            }
            refus.add(nom + " " + motifs);
            arrets.add(nom + " " + nbArrets);
        }

        vu.append(imports.isEmpty() ? "aucun import" : "import " + String.join(", ", imports)).append(" ; ").append(memoire)
                .append(globales.isEmpty() ? "" : ", globale " + String.join(", ", globales)).append(" ; ").append(nbFonctions)
                .append(" fonction(s) ; exports ").append(exports.size()).append(" ; marqueur langage:genere ").append(marqueur)
                .append(" ; refus ").append(refus).append(" ; arrets sans motif ").append(arrets);
        return fautes;
    }

    /** « (i64, i64) -> (i64) » : un type de fonction tel qu'Endive l'a lu. */
    private static String decrire(FunctionType t) {
        return "(" + noms(t.params()) + ") -> (" + noms(t.returns()) + ")";
    }

    private static String noms(List<ValType> types) {
        List<String> noms = new ArrayList<>();
        for (ValType v : types) {
            noms.add(nom(v));
        }
        return String.join(", ", noms);
    }

    private static String nom(ValType v) {
        return ValType.I64.equals(v) ? "i64" : ValType.I32.equals(v) ? "i32" : String.valueOf(v);
    }

    private static String liste(long[] valeurs) {
        if (valeurs == null) {
            return "rien";
        }
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < valeurs.length; k++) {
            sb.append(k == 0 ? "" : ", ").append(valeurs[k]);
        }
        return sb.toString();
    }

    /** Un texte, en ASCII : entre guillemets s'il est imprimable, sinon ses premiers octets ; une répétition, abrégée. */
    private static String montrer(byte[] o) {
        if (o.length == 0) {
            return "\"\" (vide)";
        }
        for (int u = 1; u <= 4; u++) {
            if (o.length % u == 0 && o.length / u >= 4 && repete(o, u)) {
                return (o.length / u) + " fois " + montrer(Arrays.copyOf(o, u));
            }
        }
        boolean imprimable = true;
        for (byte b : o) {
            imprimable &= b >= 0x20 && b < 0x7F;
        }
        if (imprimable && o.length <= 32) {
            return "\"" + new String(o, StandardCharsets.US_ASCII) + "\"";
        }
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < Math.min(o.length, 12); k++) {
            sb.append(k == 0 ? "" : " ").append(String.format("%02X", o[k] & 0xFF));
        }
        return sb + (o.length > 12 ? " ..." : "") + " (" + o.length + " octet" + (o.length > 1 ? "s" : "") + ")";
    }

    private static boolean repete(byte[] o, int u) {
        for (int k = u; k < o.length; k++) {
            if (o[k] != o[k % u]) {
                return false;
            }
        }
        return true;
    }

    /** La version écrite dans le pom.properties d'un jar d'Endive (`run.endive:<artefact>`), ou « absente ». */
    private static String versionDe(String artefact) {
        try (InputStream flux = Banc.class.getResourceAsStream("/META-INF/maven/run.endive/" + artefact
                + "/pom.properties")) {
            if (flux == null) {
                return "absente";
            }
            Properties p = new Properties();
            p.load(flux);
            return p.getProperty("version", "absente");
        } catch (IOException e) {
            return "illisible";
        }
    }

    // ------------------------------------------------------------------ les modules faux, écrits à la main

    /** Des octets d'un module WebAssembly, avec LEB128 : écrit ici, sans rien du compilateur. */
    private static final class Octets {
        private final ByteArrayOutputStream flux = new ByteArrayOutputStream();

        Octets octet(int... valeurs) {
            for (int v : valeurs) {
                flux.write(v);
            }
            return this;
        }

        Octets octets(byte[] b) {
            flux.write(b, 0, b.length);
            return this;
        }

        /** LEB128 sans signe. */
        Octets u(long v) {
            long reste = v;
            do {
                int b = (int) (reste & 0x7F);
                reste >>>= 7;
                flux.write(reste != 0 ? b | 0x80 : b);
            } while (reste != 0);
            return this;
        }

        /** LEB128 signé. */
        Octets s(long v) {
            long reste = v;
            while (true) {
                int b = (int) (reste & 0x7F);
                reste >>= 7;
                if ((reste == 0 && (b & 0x40) == 0) || (reste == -1 && (b & 0x40) != 0)) {
                    flux.write(b);
                    return this;
                }
                flux.write(b | 0x80);
            }
        }

        Octets nom(String texte) {
            byte[] b = texte.getBytes(StandardCharsets.UTF_8);
            u(b.length);
            return octets(b);
        }

        Octets section(int numero, Octets contenu) {
            byte[] b = contenu.enOctets();
            octet(numero);
            u(b.length);
            return octets(b);
        }

        byte[] enOctets() {
            return flux.toByteArray();
        }
    }

    /**
     * Un module faux : une page de mémoire exportée sous `memoire` (son début porte `donnees`), et une route sans
     * paramètre, exportée sous `GET /faux`, qui rend ses constantes telles quelles : (début, longueur) pour un texte,
     * une valeur pour un `Bool`. Valide pour le moteur ; aucun module du compilateur ne rend cela.
     */
    private static byte[] moduleFaux(boolean texte, long[] constantes, byte[] donnees) {
        Octets types = new Octets().u(1).octet(0x60).u(0).u(texte ? 2 : 1).octet(0x7F);
        if (texte) {
            types.octet(0x7F);
        }
        Octets exports = new Octets().u(2).nom("GET /faux").octet(0x00).u(0).nom("memoire").octet(0x02).u(0);
        Octets corps = new Octets().u(0);
        for (long c : constantes) {
            corps.octet(0x41).s(c);
        }
        byte[] b = corps.octet(0x0B).enOctets();
        Octets module = new Octets().octet(0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00)
                .section(1, types)
                .section(3, new Octets().u(1).u(0))
                .section(5, new Octets().u(1).octet(0x01).u(1).u(1))
                .section(7, exports)
                .section(10, new Octets().u(1).u(b.length).octets(b));
        if (donnees.length > 0) {
            module.section(11, new Octets().u(1).u(0).octet(0x41).s(0).octet(0x0B).u(donnees.length).octets(donnees));
        }
        return module.enOctets();
    }

    private static void jouerUnFaux(String id, String quoi, boolean texte, long[] constantes, byte[] donnees, Attendu attendu) {
        Route r = Route.de(texte ? "route GET /faux -> Text" : "route GET /faux -> Bool");
        byte[] octets = moduleFaux(texte, constantes, donnees);
        Charge c;
        try {
            c = new Charge(new Module("faux", List.of(r)), octets, lire(octets));
        } catch (WasmEngineException e) {
            ligne(false, id, "faux", quoi + " : refuse par Endive au chargement, le cas ne dit rien de l'hote ("
                    + e.getClass().getSimpleName() + " : " + e.getMessage() + ")");
            return;
        }
        Issue i = jouer(c, (ch, inst) -> appelerLaFonction(ch, inst, r.export()), r, false);
        ligne(attendu.convient(i), id, "faux", quoi + " : " + i.dire() + " ; attendu : " + attendu.dire());
    }

    /** H : ce que l'hôte doit refuser d'un module qui ne joue pas le jeu, et un témoin de chaque côté. */
    private static void modulesFaux() {
        byte[] rien = new byte[0];
        jouerUnFaux("H01", "texte rendu (0, 7), la memoire porte \"bonjour\"", true, new long[] {0, 7}, u8("bonjour"),
                Attendu.rendTexte(u8("bonjour")));
        jouerUnFaux("H02", "texte rendu (65530, 100), au-dela de la page", true, new long[] {65530, 100}, rien,
                Attendu.hote("zone"));
        jouerUnFaux("H03", "texte rendu (0xFFFFFFFF, 1)", true, new long[] {-1, 1}, rien, Attendu.hote("zone"));
        jouerUnFaux("H04", "texte rendu (0, 0x80000000), une longueur negative si on la lisait avec signe", true,
                new long[] {0, Integer.MIN_VALUE}, rien, Attendu.hote("zone"));
        jouerUnFaux("H05", "texte rendu (65537, 0), vide mais au-dela de la fin", true, new long[] {65537, 0}, rien,
                Attendu.hote("zone"));
        jouerUnFaux("H06", "texte rendu (65536, 0), vide au bout de la memoire", true, new long[] {65536, 0}, rien,
                Attendu.rendTexte(rien));
        jouerUnFaux("H07", "texte rendu (0, 2), la memoire porte C3 28", true, new long[] {0, 2}, hex("C3 28"),
                Attendu.hote("pas de l'UTF-8"));
        jouerUnFaux("H08", "texte rendu (0, 2), la memoire porte C0 80 (NUL trop long)", true, new long[] {0, 2}, hex("C0 80"),
                Attendu.hote("pas de l'UTF-8"));
        jouerUnFaux("H09", "texte rendu (0, 3), la memoire porte ED A0 80 (U+D800)", true, new long[] {0, 3}, hex("ED A0 80"),
                Attendu.hote("pas de l'UTF-8"));
        jouerUnFaux("H10", "texte rendu (0, 3), la memoire porte 61 00 62", true, new long[] {0, 3}, hex("61 00 62"),
                Attendu.hote("contient le caractere NUL"));
        jouerUnFaux("H11", "Bool rendu : 2", false, new long[] {2}, rien, Attendu.hote("Bool"));
        jouerUnFaux("H12", "Bool rendu : -1 (0xFFFFFFFF)", false, new long[] {-1}, rien, Attendu.hote("Bool"));
        jouerUnFaux("H13", "Bool rendu : 1", false, new long[] {1}, rien, Attendu.rend(1));
    }

    // ------------------------------------------------------------------ les témoins

    private static void temoins(Map<Module, Charge> charges) {
        Charge cSuivant = charges.get(SUIVANT);
        Charge cOui = charges.get(OUI);
        if (cSuivant == null) {
            ligne(false, "T4", "temoin", "module de suivant non charge : temoin non joue");
            ligne(false, "T5", "temoin", "module de suivant non charge : temoin non joue");
        } else {
            temoinDAppel("T4", cSuivant, "sans argument", "il ne compare pas le nombre d'arguments au type");
            temoinDAppel("T5", cSuivant, "avec un argument de trop", "il ne compare pas le nombre d'arguments au type", 41, 7);
        }
        if (cOui == null) {
            ligne(false, "T6", "temoin", "module de oui non charge : temoin non joue");
            ligne(false, "T7", "temoin", "module de oui non charge : temoin non joue");
        } else {
            temoinDAppel("T6", cOui, "avec 0x100000001, un i32 qui n'est pas sous sa forme canonique",
                    "il ne ramene pas l'argument a 32 bits, et i32.gt_u n'en lit que les 32 bits du bas", 0x1_0000_0001L);
            // Un hôte qui rend la main après un refus : le module s'arrête sur le `unreachable` qui suit.
            Issue i = jouer(cOui, (ch, inst) -> appelerLaFonction(ch, inst, "GET /oui", 2), cOui.module.routes().get(0), true);
            ligne(i.genre().equals("apres-refus") && "GET /oui".equals(i.fonction()), "T7", "temoin",
                    "GET /oui(2), avec un hote dont refuser rend la main : " + i.dire());
        }
        temoinDuSource();
        temoinDuSecondAvis();
        temoinDuSecondAvisDesZones();
        temoinDesArguments();
        temoinDeLaRelecture();
        temoinDesArrets();
    }

    /**
     * T18 : un cas de zone a son second avis, et un tableau qui le contredit fait échouer le cas, quoi que rende le
     * module. E2 82 AC écrit dans une place de 3 octets, zone (0, 2) : E2 82, un caractère coupé, refus 3 ; un tableau
     * qui dirait 4 est contredit. La zone (0, 4) ne tient pas dans la place : l'arrêt « zone » ; un tableau qui dirait
     * 3 est contredit.
     */
    private static void temoinDuSecondAvisDesZones() {
        byte[] euro = hex("E2 82 AC");
        Cas faux = zone("T18", 3, euro, 0, 2, Attendu.refus(4), "");
        Cas juste = zone("T18", 3, euro, 0, 2, Attendu.refus(3), "");
        Cas dehors = zone("T18", 3, euro, 0, 4, Attendu.refus(3), "");
        ligne(faux.contradiction() != null && juste.contradiction() == null && dehors.contradiction() != null, "T18", "temoin",
                "zone (0, 2) de E2 82 AC avec \"refus 4\" au tableau : " + dire(faux) + " ; avec \"refus 3\" : " + dire(juste)
                        + " ; zone (0, 4), une place de 3 octets, avec \"refus 3\" : " + dire(dehors));
    }

    private static String dire(Cas c) {
        return c.contradiction() == null ? "aucune contradiction (second avis : " + c.avis() + ")" : c.contradiction();
    }

    private static void temoinDesArguments() {
        String un = fauteDesArguments(new String[] {"modules"});
        String deux = fauteDesArguments(new String[] {"modules", "sources"});
        String trois = fauteDesArguments(new String[] {"modules", "sources", "autre"});
        ligne(un != null && deux == null && trois != null, "T19", "temoin", "le seul dossier des modules : "
                + (un == null ? "ACCEPTE" : "refuse, code 2 (" + un + ")") + " ; les deux dossiers : "
                + (deux == null ? "acceptes" : "REFUSES") + " ; trois arguments : " + (trois == null ? "ACCEPTES" : "refuses"));
    }

    /** L'analyseur reçoit un texte null, qu'il ne sait pas lire : NullPointerException. */
    private static void temoinDeLaRelecture() {
        String panne;
        try {
            signaturesDuSource("null.lg", null);
            panne = "AUCUNE exception";
        } catch (IllegalStateException e) {
            panne = e.getMessage();
        }
        String absent = messageDeRelecture("x.lg", new ClassNotFoundException("langage.syntaxe.Afficheur"));
        ligne(panne.startsWith("le compilateur a leve java.lang.NullPointerException (") && panne.contains(" en relisant null.lg")
                && !panne.contains("introuvable") && absent.contains("(ClassNotFoundException : langage.syntaxe.Afficheur)")
                && absent.endsWith(NOMS_DE_LA_RELECTURE), "T20", "temoin", "l'analyseur du compilateur sur un texte null : "
                        + panne + " ; une classe absente : " + absent);
    }

    /**
     * T23 (c et d) : deux arrêts sans motif du même nom dans une route sont refusés ; un cas qui attend un arrêt que
     * sa fonction n'a pas (« depassement » seul, dans somme) est contredit ; un attendu d'un genre que
     * convient ne sait pas comparer ne convient pas, même devant une issue du même genre.
     */
    private static void temoinDesArrets() {
        String doublon;
        try {
            Route.de("route GET /deux (a: Int, b: Int) -> Int", "depassement de a + b", "depassement de a + b");
            doublon = null;
        } catch (IllegalArgumentException e) {
            doublon = e.getMessage();
        }
        Cas ancien = route("T23", SOMME, 0, Attendu.arret("depassement"), "", n(MAX), n(1));
        Cas nouveau = route("T23", SOMME, 0, Attendu.arret("depassement de a + b"), "", n(MAX), n(1));
        boolean inconnu = new Attendu("budget", null, null, 0, null, null).convient(Issue.budget());
        ligne(doublon != null && ancien.contradiction() != null && nouveau.contradiction() == null && !inconnu, "T23",
                "temoin", "deux arrets du meme nom : " + (doublon == null ? "ACCEPTES" : "refuses (" + doublon + ")")
                        + " ; somme(MAX, 1) qui attend \"depassement\" : " + dire(ancien) + " ; qui attend \"depassement de a "
                        + "+ b\" : " + (nouveau.contradiction() == null ? "aucune contradiction" : nouveau.contradiction())
                        + " ; un attendu du genre \"budget\" devant l'issue budget : " + (inconnu ? "CONVIENT" : "ne convient pas"));
    }

    /**
     * T15 : le contrôle du source relit les routes avec l'analyseur syntaxique du compilateur, qui saute les
     * commentaires. Le vrai source passe ; une borne changée dont l'ancienne ligne reste en commentaire ne passe pas ; une route de plus non plus.
     */
    private static void temoinDuSource() {
        String vrai = "// attendu: OK\nroute GET /borne (n: Int<64..1000>) -> Int { return n }\n";
        String trompeur = "// attendu: OK\n// avant : route GET /borne (n: Int<64..1000>) -> Int { return n }\n"
                + "route GET /borne (n: Int<64..5000>) -> Int { return n }\n";
        String deux = vrai + "route GET /autre (n: Int) -> Int { return n }\n";
        String fauteDuVrai = fauteDuTexteSource("borne-64.lg", vrai, BORNE_64);
        String fauteDuTrompeur = fauteDuTexteSource("borne-64.lg", trompeur, BORNE_64);
        String fauteDeDeux = fauteDuTexteSource("borne-64.lg", deux, BORNE_64);
        ligne(fauteDuVrai == null && fauteDuTrompeur != null && fauteDeDeux != null, "T15", "temoin",
                "le source de borne-64 relu par l'analyseur du compilateur : " + (fauteDuVrai == null ? "conforme" : fauteDuVrai)
                        + " ; Int<64..5000>, l'ancienne ligne Int<64..1000> en commentaire : "
                        + (fauteDuTrompeur == null ? "ACCEPTE" : "refuse") + " ; une route de plus : " + (fauteDeDeux == null ? "ACCEPTE" : "refuse"));
        if (fauteDuTrompeur != null) {
            detail(fauteDuTrompeur);
        }
    }

    /**
     * T16 : un tableau qui contredit le second avis fait échouer son cas, quoi que rende le module. Pour 61 00 FF, le
     * NUL est lu avant l'octet mal formé : refus 4 ; un tableau qui dirait 3 est contredit.
     */
    private static void temoinDuSecondAvis() {
        Cas faux = echo("T16", hex("61 00 FF"), Attendu.refus(3), "");
        Cas juste = echo("T16", hex("61 00 FF"), Attendu.refus(4), "");
        ligne(faux.contradiction() != null && juste.contradiction() == null, "T16", "temoin", "61 00 FF avec \"refus 3\" "
                + "au tableau : " + (faux.contradiction() == null ? "AUCUNE contradiction" : faux.contradiction())
                + " ; avec \"refus 4\" : " + (juste.contradiction() == null ? "aucune contradiction" : juste.contradiction()));
    }

    /**
     * T4, T5, T6 : un appel que le banc doit refuser avant de le faire. Le détail rejoue le même appel sans les contrôles
     * du banc : ce qu'Endive 1.3.1 en fait seul.
     */
    private static void temoinDAppel(String id, Charge c, String quoi, String pourquoi, long... arguments) {
        Route r = c.module.routes().get(0);
        Issue avec = jouer(c, (ch, i) -> appelerLaFonction(ch, i, r.export(), arguments), r, false);
        ligne(avec.genre().equals("avant"), id, "temoin", r.export() + "(" + liste(arguments) + "), " + quoi + " : "
                + avec.dire());
        Issue sans = jouer(c, (ch, i) -> i.export(r.export()).apply(arguments), r, false);
        detail("constat, sans les controles du banc : Endive 1.3.1 fait l'appel (" + pourquoi + "), qui " + sans.dire());
    }
}
