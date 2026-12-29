import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import run.endive.runtime.ByteArrayMemory;
import run.endive.runtime.HostFunction;
import run.endive.runtime.ImportValues;
import run.endive.runtime.Instance;
import run.endive.runtime.TrapException;
import run.endive.runtime.WasmInterruptedException;
import run.endive.runtime.WasmRuntimeException;
import run.endive.wasm.Parser;
import run.endive.wasm.WasmEngineException;
import run.endive.wasm.WasmModule;
import run.endive.wasm.types.AnnotatedInstruction;
import run.endive.wasm.types.Export;
import run.endive.wasm.types.ExternalType;
import run.endive.wasm.types.FunctionBody;
import run.endive.wasm.types.FunctionImport;
import run.endive.wasm.types.FunctionType;
import run.endive.wasm.types.Global;
import run.endive.wasm.types.Import;
import run.endive.wasm.types.MemoryLimits;
import run.endive.wasm.types.OpCode;
import run.endive.wasm.types.ValType;

/**
 * L'hôte : il charge un module et son manifeste, puis joue ses routes, en Java 17, sur le moteur Endive 1.3.1. Il ne
 * dépend que du JDK et des deux jar d'Endive : rien du compilateur.
 *
 * Charger (charger) : le dossier écrit par le compilateur, `module.wasm` et `manifeste.txt`. Rien n'est exécuté
 * avant que tout soit contrôlé, dans cet ordre, le premier refus l'emportant :
 *  0. les chemins (verifierLeChemin) : ni le dossier du module, ni le source, ni aucun de leurs parents jusqu'à la
 *     racine du volume n'est un lien ; chaque fichier est un fichier ordinaire, ouvert sans suivre de lien ;
 *  1. le manifeste, lu strictement (lireLeManifeste) : son format, ses lignes dans leur ordre, puis sa cohérence
 *     (verifierLeManifeste) : chaque route a son export, du type que donnent ses paramètres et son résultat ; les
 *     imports admis sont `hote.refuser` et ceux des requêtes que le manifeste donne ; s'il est donné, son empreinte
 *     (`--empreinte-du-manifeste`, celle que le rapport imprime) ;
 *  2. les empreintes SHA-256 : du module, toujours ; de `schema.sql`, présent si et seulement si le manifeste en donne
 *     une ; du source, s'il est donné (`--source`) ;
 *  3. le binaire, parcouru en entier par l'hôte lui-même (parcourir), sans Endive et avant lui : l'en-tête et le
 *     marqueur du compilateur en tête, puis les seules sections que le compilateur écrit (1, 2, 3, 5, 6, 7, 10), dans
 *     l'ordre, chacune une fois et lue jusqu'à son dernier octet, aucun octet après la dernière ; types, imports,
 *     fonctions, mémoire, globales, exports et code lus et bornés (les plafonds du binaire, plus bas) ; chaque corps
 *     lu instruction par instruction : chacune parmi les INSTRUCTIONS que le compilateur émet, ses immédiats tels
 *     qu'il les écrit, ses numéros dans leurs tables ; puis cette lecture confrontée au manifeste (confronter) : les
 *     imports et les exports exactement, dans l'ordre, genre et type compris ; la mémoire, minimum = maximum = les
 *     pages du manifeste ; aucune récursion (graphe des `call` sans cycle) ;
 *  4. la validation d'Endive (le typage de la pile, entre autres), puis ce qu'Endive en a lu, confronté à son tour au
 *     manifeste (comparer, la seconde barrière) : les mêmes points, plus les globales et les variables en i32 ou i64 ;
 *  5. une instance d'essai, sur le fil du chargement.
 *     Tout le chargement se joue sur un fil à part, sous TEMPS_DU_CHARGEMENT.
 *
 * Appeler (appeler) : une route du manifeste, avec des arguments typés (Valeur). L'hôte contrôle d'abord leur
 * nombre et leur genre, et la forme canonique d'un `Bool` (Endive 1.3.1 ne contrôle ni l'un ni l'autre). Puis, sur
 * un fil neuf à la pile fixe (PILE_DU_FIL), une instance neuve, avec une mémoire de taille fixe posée par l'hôte
 * depuis le manifeste (withMemoryLimits : Endive prend ces limites à la place de celles du module) ; chaque texte
 * est placé par `reserver`, la place rendue étant contrôlée ; la route est appelée ; ce qu'elle rend est contrôlé
 * (verifier) : bornes d'un `Int`, 0 ou 1 pour un `Bool`, zone dans la mémoire, UTF-8 bien formé sans NUL, nombre
 * de caractères dans les bornes. Le temps (executer) : l'hôte attend le fil au plus tempsMax ms, puis l'interrompt ;
 * Endive regarde l'interruption avant chaque appel de fonction et chaque branchement (`br`, `br_if`, `br_table`)
 * et lève alors WasmInterruptedException.
 *
 * Le seul import admis en plus de `hote.refuser` est `hote.<Table>.all`, de type (i32, i32) -> (i32), et seulement
 * si sa requête est dans le manifeste. Pendant un appel : une transaction en lecture seule et en READ COMMITTED
 * (Base), `app.user_id` posé par l'hôte seul, LOCAL ; l'import, une fois au plus, écrit les lignes dans la zone
 * que le module lui donne, contrôlée ; la route doit rendre exactement ces lignes ; puis ROLLBACK, quoi qu'il
 * arrive.
 *
 * Son manifeste porte une ligne `ecriture` (les colonnes de la requête et leurs types, celles que l'hôte lie à
 * l'utilisateur, le plafond du corps JSON, le texte de la requête, que l'hôte refait et compare). Le seul import
 * admis en plus est `hote.<Table>.create` ou `hote.<Table>.delete`, du type que donnent ces colonnes, seulement si
 * sa ligne est dans le manifeste ; l'export de la route est sa porte JSON, (début, longueur du corps) -> (i64,
 * i64), la clé écrite. Pendant l'appel : une transaction READ COMMITTED en lecture et écriture, l'identité posée
 * par l'hôte seul, la clé d'une création tirée au hasard par lui, les colonnes de `me` liées par lui, chaque
 * valeur du module contrôlée encore, une ligne au plus ; après l'appel, COMMIT si et seulement si l'appel rend la
 * clé écrite, ROLLBACK sinon ; jamais de rejeu.
 *
 * Messages en ASCII. Usage en ligne de commande : voir usage().
 */
public final class Hote {

    // ------------------------------------------------------------------ plafonds fixes de l'hôte (le filet)

    /**
     * Taille maximale de `module.wasm` : 4 Mio, au lieu des 20 Mio du budget de toutes les sorties du compilateur
     * (B006, qui compte aussi le listing et le rapport). Les plafonds du binaire ci-dessous laissent bien moins.
     */
    static final long OCTETS_DU_MODULE = 4L * 1024 * 1024;

    // Les plafonds du binaire, contrôlés par le parcours de l'hôte avant qu'Endive ne lise rien : chacun est au-dessus de ce
    // que le compilateur peut écrire, et assez bas pour que le chargement tienne en mémoire et en temps, et que le plus long
    // trajet sans point d'interruption tienne dans GRACE.

    /** Taille maximale de la section du code (section 10), en octets : celle du compilateur (B006). */
    static final long OCTETS_DU_CODE = 1024L * 1024;
    /** Taille maximale du corps d'une fonction (variables comprises), en octets. */
    static final long OCTETS_D_UN_CORPS = 64L * 1024;
    /** Types de fonction au plus ; paramètres et résultats d'un type, ensemble, au plus ; et ceux de tous les types. */
    static final int TYPES = 4097;
    static final int VALEURS_PAR_TYPE = 512;
    static final int VALEURS_DES_TYPES = 262_144;
    /** Fonctions définies au plus ; imports ; exports ; globales (importées comprises). */
    static final int FONCTIONS = 4096;
    static final int IMPORTS = 31;
    static final int EXPORTS = FONCTIONS + 2;
    static final int GLOBALES = 16;
    /** Variables déclarées d'une fonction (paramètres non compris), leurs groupes, et celles de tout le module. */
    static final int VARIABLES_PAR_FONCTION = 1024;
    static final int GROUPES_PAR_FONCTION = 1024;
    static final int VARIABLES_DU_MODULE = 262_144;
    /** Taille maximale de `manifeste.txt`. */
    static final long OCTETS_DU_MANIFESTE = 1024L * 1024;
    /** Taille maximale de `schema.sql` (B006). */
    static final long OCTETS_DU_SCHEMA = 20L * 1024 * 1024;
    /** Taille maximale du source comparé par `--source` (L005). */
    static final long OCTETS_DU_SOURCE = 1024L * 1024;
    /** Pages de mémoire au plus : 16 Mio, le plafond du compilateur (B002). */
    static final int PAGES = 256;
    static final int PAGE = 65536;
    /** La pile du fil de chaque appel, en octets. */
    static final long PILE_DU_FIL = 1024L * 1024;
    /** Le temps maximal d'un appel, en millisecondes, si rien d'autre n'est donné ; puis le plus grand admis. */
    static final long TEMPS_PAR_DEFAUT = 2000;
    static final long TEMPS_PLAFOND = 60_000;
    /** Le temps laissé à un fil interrompu pour s'arrêter, en millisecondes. */
    static final long GRACE = 1000;
    static final long INSTRUCTIONS_PAR_MILLISECONDE = 250_000L;

    /** Le plafond d'instructions d'un appel sous ce temps maximal : tempsMax × INSTRUCTIONS_PAR_MILLISECONDE. */
    static long plafondDInstructions(long tempsMax) {
        return tempsMax * INSTRUCTIONS_PAR_MILLISECONDE;
    }
    /**
     * le plus d'octets bruts de requête (ce qui suit `?`) que l'hôte passe à un export HTTP, le même nombre que
     * Limites.OCTETS_D_UNE_REQUETE_HTTP du compilateur (essai I02) : la mémoire du module est calculée pour lui. Une
     * requête plus grosse est refusée avant d'entrer (414).
     */
    static final int OCTETS_D_UNE_REQUETE = 8192;
    /** Le préfixe des exports HTTP (GenerateurWasm.PREFIXE_HTTP) : `http GET /suivant`. */
    static final String PREFIXE_HTTP = "http ";
    /** Le type d'un export HTTP : (début, longueur de la requête) -> (début, longueur du JSON). */
    static final Signature SIGNATURE_HTTP = new Signature(List.of("i32", "i32"), List.of("i32", "i32"));


    /**
     *  Lignes au plus par lecture (Limites.LIGNES_PAR_LECTURE) : au-delà, l'hôte refuse l'appel, sans tronquer.
     */
    static final int LIGNES_PAR_LECTURE = 100;
    /** lignes au plus d'une page servie (Limites.LIGNES_PAR_PAGE) : une constante, jamais un choix du client. */
    static final int LIGNES_PAR_PAGE = 20;
    /** octets au plus des textes d'une page, sauf une ligne seule qui le passe (Limites, même nom). */
    static final int OCTETS_DES_TEXTES_D_UNE_PAGE = 65_536;
    /** la requête d'une page suivante : `apres=` puis la clé, un uuid en minuscules (Limites.CURSEUR). */
    static final String CURSEUR = "apres=";
    private static final Pattern FORME_DU_CURSEUR = Pattern.compile(
            "apres=([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})");
    /**
     * le temps total donné à un client pour prendre sa réponse, en millisecondes (Limites.DELAI_D_ECRITURE_HTTP_MS,
     * essai I02) : Serveur.envoyer rompt la connexion au-delà.
     */
    static final long DELAI_D_ECRITURE = 2000;
    /** Tables lues au plus par un module (Limites.MAX_TABLES_LUES) : un import chacune, plus `hote.refuser`. */
    static final int TABLES_LUES = 15;
    /** Octets au plus d'un caractère d'un texte, en UTF-8 (Limites.OCTETS_PAR_CARACTERE). */
    static final int OCTETS_PAR_CARACTERE = 4;
    /** Les bornes d'un `Email`, en caractères : celles du CHECK que schema.sql pose (Limites.EMAIL_MAX). */
    static final int EMAIL_MIN = 3;
    static final int EMAIL_MAX = 254;
    static final int ESPACES_D_UN_CORPS = 1024;
    /** la longueur d'un uuid écrit, le plafond du segment d'une route `/notes/:id` (Limites du compilateur). */
    static final int OCTETS_D_UN_UUID = 36;
    /** Le type de la porte JSON d'une route qui écrit : (début, longueur du corps) -> la clé de la ligne écrite. */
    static final Signature SIGNATURE_D_UNE_PORTE = new Signature(List.of("i32", "i32"), List.of("i64", "i64"));

    static final String NOM_DU_MODULE = "module.wasm";
    static final String NOM_DU_MANIFESTE = "manifeste.txt";
    static final String NOM_DU_SCHEMA = "schema.sql";
    static final String MARQUEUR_DU_MANIFESTE = "# langage:genere manifeste.txt";
    /** La seule version du compilateur dont l'hôte connaît les modules. */
    static final String COMPILATEUR = "etape-1";

    /** L'en-tête WebAssembly, version 1, puis la section personnalisée `langage:genere` du compilateur : 36 octets. */
    static final byte[] MARQUEUR;

    static {
        byte[] nom = "langage:genere".getBytes(StandardCharsets.US_ASCII);
        byte[] contenu = NOM_DU_MODULE.getBytes(StandardCharsets.US_ASCII);
        byte[] m = new byte[8 + 2 + 1 + nom.length + contenu.length];
        byte[] entete = {0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00};
        System.arraycopy(entete, 0, m, 0, 8);
        m[8] = 0x00;
        m[9] = (byte) (1 + nom.length + contenu.length);
        m[10] = (byte) nom.length;
        System.arraycopy(nom, 0, m, 11, nom.length);
        System.arraycopy(contenu, 0, m, 11 + nom.length, contenu.length);
        MARQUEUR = m;
    }

    /** Les sections que le compilateur écrit après son marqueur, dans cet ordre. */
    static final Set<Integer> SECTIONS = Collections.unmodifiableSet(new LinkedHashSet<>(List.of(1, 2, 3, 5, 6, 7, 10)));

    /**
     * Les instructions que le compilateur émet : exactement l'enum Op de GenerateurWasm (l'essai I01 compare les deux
     * listes). Aucune autre n'est admise : ni `memory.grow`, ni `br_table`, ni `return`, ni appel indirect, ni table, ni
     * nombre flottant. Avec elle, une boucle ne revient en arrière que par `br` ou `br_if`, où Endive regarde
     * l'interruption du fil.
     */
    static final Set<OpCode> INSTRUCTIONS = Collections.unmodifiableSet(EnumSet.of(OpCode.UNREACHABLE, OpCode.BLOCK,
            OpCode.LOOP, OpCode.IF, OpCode.END, OpCode.BR, OpCode.BR_IF, OpCode.CALL, OpCode.LOCAL_GET, OpCode.LOCAL_SET,
            OpCode.GLOBAL_GET, OpCode.GLOBAL_SET, OpCode.I32_LOAD8_U, OpCode.I32_CONST, OpCode.I64_CONST, OpCode.I32_EQZ,
            OpCode.I32_EQ, OpCode.I32_LT_U, OpCode.I32_GT_U, OpCode.I32_GE_U, OpCode.I64_EQ, OpCode.I64_NE,
            OpCode.I64_LT_S, OpCode.I64_GT_S, OpCode.I64_LE_S, OpCode.I64_GE_S, OpCode.I32_ADD, OpCode.I32_SUB,
            OpCode.I32_OR, OpCode.I64_ADD, OpCode.I64_SUB, OpCode.I64_AND, OpCode.I64_XOR,
            OpCode.I32_STORE8, OpCode.I64_EXTEND_I32_U));

    /** Les INSTRUCTIONS, par leur octet (toutes tiennent en un octet) ; null pour un octet hors de la liste. */
    private static final OpCode[] ADMISES = new OpCode[256];

    static {
        for (OpCode c : INSTRUCTIONS) {
            if (c.opcode() < 0 || c.opcode() > 0xFF) {
                throw new IllegalStateException("instruction de plus d'un octet dans la liste : " + c);
            }
            ADMISES[c.opcode()] = c;
        }
    }

    static final Signature SIGNATURE_DU_REFUS = new Signature(List.of("i32"), List.of());
    static final Signature SIGNATURE_DE_RESERVER = new Signature(List.of("i32"), List.of("i32"));
    /** `hote.<Table>.all(debut, taille) -> nombre` : la lecture d'une table, dans la zone que le module donne. */
    static final Signature SIGNATURE_D_UNE_LECTURE = new Signature(List.of("i32", "i32"), List.of("i32"));
    /** le type de l'import d'une page : (début, taille, après une clé ?, la clé) -> (nombre, suite ?). */
    static final Signature SIGNATURE_D_UNE_PAGE = new Signature(List.of("i32", "i32", "i32", "i64", "i64"),
            List.of("i32", "i32"));

    /** `hote.refuser(motif)` : le module refuse une entrée ; l'hôte arrête l'appel, sans lui rendre la main. */
    private static final HostFunction REFUSER = new HostFunction("hote", "refuser",
            FunctionType.of(List.of(ValType.I32), List.of()), (instance, arguments) -> {
                throw new RefusDuModule(arguments[0]);
            });

    static {
        // Classes chargées d'avance : une exception née au fond d'une pile épuisée ne doit pas avoir à charger sa
        // classe sans pile pour le faire (une classe dont l'initialisation échoue reste inutilisable ensuite).
        for (Class<?> c : List.<Class<?>>of(WasmEngineException.class, TrapException.class,
                WasmInterruptedException.class, RefusDuModule.class, AvantLAppel.class, RefusDeLHote.class, Issue.class,
                Sortie.class, Fil.class, PiegeDuModule.class, WasmRuntimeException.class, Base.Refus.class)) {
            try {
                Class.forName(c.getName(), true, c.getClassLoader());
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    // ------------------------------------------------------------------ ce que l'hôte offre

    /** Un module que l'hôte refuse de charger ; le message dit pourquoi, en ASCII. */
    public static final class Refuse extends Exception {
        private static final long serialVersionUID = 1L;
        /** la base ne répond pas, ou pas à temps (Base.passagere) : une réouverture peut réessayer. */
        final boolean panne;

        Refuse(String message) {
            this(message, false);
        }

        Refuse(String message, boolean panne) {
            super(message);
            this.panne = panne;
        }
    }

    /** Les options du chargement : temps maximal d'un appel, source à comparer, empreinte attendue du manifeste. */
    public record Options(long tempsMax, Path source, String empreinteDuManifeste) {
        public Options {
            if (tempsMax < 1 || tempsMax > TEMPS_PLAFOND) {
                throw new IllegalArgumentException("temps maximal de " + tempsMax + " ms : de 1 a " + TEMPS_PLAFOND
                        + " ms");
            }
            if (empreinteDuManifeste != null && !empreinteDuManifeste.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("empreinte du manifeste : 64 chiffres hexadecimaux en minuscules");
            }
        }

        public static Options parDefaut() {
            return new Options(TEMPS_PAR_DEFAUT, null, null);
        }
    }

    /** Un argument : un nombre (`Int`, `Bool`) ou les octets d'un texte. */
    public record Valeur(long nombre, byte[] texte) {
        public static Valeur n(long v) {
            return new Valeur(v, null);
        }

        public static Valeur t(byte[] octets) {
            return new Valeur(0, octets.clone());
        }

        String montrer() {
            return texte == null ? String.valueOf(nombre) : Hote.montrer(texte);
        }
    }

    /**
     * Une route qui lit rend ses lignes (lignes : une liste par ligne, une valeur par colonne, sous sa forme canonique :
     * l'uuid en minuscules, le nombre en décimal, `true` ou `false`, le texte lui-même) ; null pour les autres.
     */
    public record Issue(String genre, long[] valeurs, byte[] octets, long motif, String detail, long millisecondes,
            List<List<String>> lignes) {
        static Issue rend(long[] valeurs, byte[] octets) {
            return new Issue("rend", valeurs == null ? new long[0] : valeurs.clone(), octets == null ? null
                    : octets.clone(), 0, null, 0, null);
        }

        static Issue lignes(List<List<String>> lignes) {
            List<List<String>> copie = new ArrayList<>();
            for (List<String> l : lignes) {
                copie.add(List.copyOf(l));
            }
            return new Issue("rend", new long[0], null, 0, null, 0, Collections.unmodifiableList(copie));
        }

        static Issue de(String genre, String detail) {
            return new Issue(genre, null, null, 0, detail, 0, null);
        }

        static Issue refus(long motif) {
            return new Issue("refus", null, null, motif, null, 0, null);
        }

        Issue en(long ms) {
            return new Issue(genre, valeurs, octets, motif, detail, ms, lignes);
        }

        Issue avecNote(String note) {
            return new Issue(genre, valeurs, octets, motif, detail == null ? note : detail + " ; " + note, millisecondes,
                    lignes);
        }

        public String dire() {
            switch (genre) {
                case "rend":
                    if (lignes != null) {
                        return "rend " + lignes.size() + " ligne(s)" + (detail == null ? "" : " ; " + detail);
                    }
                    return "rend " + (octets != null ? montrer(octets) : liste(valeurs)) + (detail == null ? "" : " ; "
                            + detail);
                case "refus":
                    return "refus " + motif + " (le module refuse l'entree)";
                case "piege":
                    return "piege du module : " + detail;
                case "temps":
                    return detail;
                case "pile":
                    return "pile epuisee : " + detail;
                case "instructions":
                    return "arrete par l'hote : " + detail;
                case "hote":
                    return "refuse par l'hote : " + detail;
                case "avant":
                    return "refuse par l'hote avant l'appel : " + detail;
                case "base":
                    return "refuse par la base : " + detail;
                case "indisponible":
                    return "indisponible, rien n'est joue : " + detail;
                case "interdit":
                    return "interdit : " + detail;
                case "introuvable":
                    return "introuvable : " + detail;
                case "malade":
                    return "refuse : " + detail;
                case "inconnue":
                    return "issue inconnue : " + detail;
                case "corps":
                    return "corps non recu : " + detail;
                case "forme":
                    return "suppression mal formee : " + detail;
                case "journal":
                    return "refuse par l'hote avant la transaction : " + detail;
                default:
                    return "erreur du moteur : " + detail;
            }
        }
    }

    // ------------------------------------------------------------------ le manifeste

    record TypeDeRoute(char genre, boolean borne, long min, long max, String ecrit) {
        List<String> valeurs() {
            return genre == 'T' || genre == 'L' ? List.of("i32", "i32") : genre == 'B' ? List.of("i32")
                    : genre == 'R' ? List.of("i64", "i64") : List.of("i64");
        }

        /** La table d'un `List<Table>` ; null pour un autre type. */
        String tableDeLaListe() {
            return genre == 'L' ? ecrit.substring("List<".length(), ecrit.length() - 1) : null;
        }

        /** la table d'un `Ref<Table>` ; null pour un autre type. */
        String tableDeLaReference() {
            return genre == 'R' ? ecrit.substring("Ref<".length(), ecrit.length() - 1) : null;
        }
    }

    /**
     * Le type d'une colonne lue (ligne `requete`) : `Id` et `Ref<T>` (genre U, 16 octets dans le bloc : l'uuid, dans
     * l'ordre de son écriture), `Int` et `Int<a..b>` (I, 8 octets, petit-boutiste), `Bool` (B, 1 octet, 0 ou 1),
     * `Text<a..b>` et `Email` (T, 8 octets : le début et la longueur en octets du texte, deux i32 petit-boutistes ;
     * bornes en caractères ; un `Email` de 3 à 254).
     */
    record TypeDeColonne(char genre, boolean borne, long min, long max, String ecrit) {
        int octetsDansLeBloc() {
            return genre == 'U' ? 16 : genre == 'I' ? 8 : genre == 'B' ? 1 : 8;
        }

        /** Le plus d'octets que le texte de cette colonne prend : 4 par caractère permis ; 0 si ce n'est pas un texte. */
        long octetsDuTexte() {
            return genre == 'T' ? OCTETS_PAR_CARACTERE * max : 0;
        }
    }

    record Colonne(String nom, TypeDeColonne type) {
    }

    /**
     * Une requête préparée du manifeste (ligne `requete`) : son import (`Note.all`), sa table, son plafond de lignes,
     * la taille d'un bloc, ses colonnes, et son texte, celui que l'hôte prépare tel quel : il l'a refait lui-même depuis
     * la table et les colonnes (requeteDeLecture) et refusé s'il différait.
     */
    record Requete(String nom, String table, int plafond, int bloc, List<Colonne> colonnes, String sql) {
        /** Le nombre de paramètres de la requête, tous la clé après laquelle une page commence (aucun nom n'a de `?`). */
        int parametres() {
            return (int) sql.chars().filter(c -> c == '?').count();
        }

        /** La place que ses lignes peuvent prendre : LIGNES_PAR_LECTURE blocs, plus leurs textes au plus long. */
        long octetsMax() {
            long ligne = bloc;
            for (Colonne c : colonnes) {
                ligne += c.type().octetsDuTexte();
            }
            return ligne * LIGNES_PAR_LECTURE;
        }

        /**
         * Le plus d'octets de valeurs que la base peut envoyer pour cette requête, quand ses valeurs sont dans leurs
         * bornes (la propriété `maxResultBuffer` du pilote, qui compte les octets des valeurs des lignes reçues) : le
         * plafond de lignes plus une (l'hôte en lit une de plus pour voir le dépassement), chaque valeur au plus long,
         * sous la forme texte comme sous la forme binaire du protocole : un uuid 36 octets, un Int 20 (`-` et 19
         * chiffres), un Bool 1, un texte 4 par caractère permis.
         */
        long octetsDeLaReponse() {
            long ligne = 0;
            for (Colonne c : colonnes) {
                char g = c.type().genre();
                ligne += g == 'U' ? 36 : g == 'I' ? 20 : g == 'B' ? 1 : c.type().octetsDuTexte();
            }
            return ligne * (plafond + 1L);
        }
    }

    /**
     * la lecture par pages d'une table (ligne `page`) : son import (`Note.page`), le plafond d'octets des textes d'une
     * page, et ses deux requêtes préparées, refaites par l'hôte (requeteDUnePage) : la première page, et une page
     * suivante, après la clé liée. Leur plafond est d'une ligne de plus que la page : elle dit qu'il y a une suite, et
     * ne sort jamais.
     */
    record Page(String nom, long textes, Requete premiere, Requete suivante) {
        String table() {
            return premiere.table();
        }

        /** La zone des lignes d'une page : ses blocs, puis ses textes (Modele.octetsDeLaZoneDUnePage). */
        long octetsDeLaZone() {
            return (long) LIGNES_PAR_PAGE * premiere.bloc() + textes;
        }

        /** Le JSON d'une page au plus long (Modele.octetsDuJsonDUnePage) : la taille d'une réponse est bornée par lui. */
        long octetsDuJson() {
            long ligne = 3;
            for (Colonne c : premiere.colonnes()) {
                char g = c.type().genre();
                ligne += c.nom().length() + 4 + (g == 'U' ? 38 : g == 'I' ? 20 : g == 'B' ? 5 : 2);
            }
            return 59 + LIGNES_PAR_PAGE * ligne + 6 * textes;
        }
    }

    /**
     * le filtre d'une route qui lit (ligne `filtre`) : le champ `Ref<T>`, son rang parmi les colonnes, s'il vaut
     * l'utilisateur de la session (`moi`) ou l'uuid du chemin, et les deux requêtes que l'hôte refait.
     */
    record Filtre(String route, String champ, int rang, boolean moi, Requete premiere, Requete suivante) {
    }

    /** Une route qui lit (ligne `lecture`) : la route, le nom de sa requête, et si elle exige un utilisateur. */
    record LectureDeRoute(String route, String requete, boolean connecte) {
    }

    record Parametre(String nom, TypeDeRoute type) {
    }

    /**
     * Une route du manifeste (ligne `route`) : son nom, ses paramètres, son résultat, et si elle porte `connected`
     * (dit pour CHAQUE route, qu'elle lise la base ou non ; l'hôte ne sert jamais sans badge une route `connecte`,
     * serviceDe).
     */
    record Route(String nom, List<Parametre> parametres, TypeDeRoute resultat, boolean connecte) {
        /** vrai si la route écrit dans la base : `POST` (une création), `PATCH` (une modification) ou `DELETE`. */
        boolean ecrit() {
            return nom.startsWith("POST /") || nom.startsWith("PATCH /") || nom.startsWith("DELETE /");
        }

        /** le nom du paramètre de chemin, `id` pour `DELETE /notes/:id` ; null pour un chemin fixe. */
        String parametreDeChemin() {
            Matcher m = MOTIF_DE_CHEMIN.matcher(nom);
            return m.matches() ? m.group(2) : null;
        }

        /** ce qui précède le paramètre de chemin, méthode et `/` compris : `DELETE /notes/` ; null sans lui. */
        String prefixe() {
            Matcher m = MOTIF_DE_CHEMIN.matcher(nom);
            return m.matches() ? m.group(1) : null;
        }

        /** ce qui suit le paramètre de chemin (`/critiques`), vide s'il est le dernier ; null sans lui. */
        String suffixe() {
            Matcher m = MOTIF_DE_CHEMIN.matcher(nom);
            return m.matches() ? m.group(3) : null;
        }

        /** Vrai si une même requête atteindrait ces deux routes : autant de segments, égaux deux à deux, ou un paramètre. */
        boolean memesAdresses(Route autre) {
            String[] a = nom.split("/", -1);
            String[] b = autre.nom.split("/", -1);
            boolean oui = a.length == b.length;
            for (int k = 0; oui && k < a.length; k++) {
                oui = a[k].equals(b[k]) || a[k].startsWith(":") || b[k].startsWith(":");
            }
            return oui;
        }

        /**
         * Le type de la fonction que la route exporte : ses paramètres puis son résultat ; pour une route qui écrit, le
         * type de sa fonction à elle, que sa porte JSON appelle (l'export est la porte : SIGNATURE_D_UNE_PORTE).
         */
        Signature signature() {
            List<String> p = new ArrayList<>();
            for (Parametre x : parametres) {
                p.addAll(x.type().valeurs());
            }
            return new Signature(p, resultat.valeurs());
        }

        String ecrite() {
            List<String> p = new ArrayList<>();
            for (Parametre x : parametres) {
                p.add(x.nom() + ": " + x.type().ecrit());
            }
            return nom + " (" + String.join(", ", p) + ") -> " + resultat.ecrit();
        }
    }

    /** Un type de fonction : les genres de ses paramètres et de ses résultats (`i32`, `i64`). */
    record Signature(List<String> parametres, List<String> resultats) {
        String ecrite() {
            return "(" + String.join(", ", parametres) + ") -> (" + String.join(", ", resultats) + ")";
        }
    }

    /** Un import ou un export, du manifeste ou du module : genre `fonction` (avec sa signature), `memoire`, etc. */
    record Entree(String module, String nom, String genre, int index, Signature signature) {
        String ecrite() {
            String n = (module == null ? "" : texte(module) + ".") + texte(nom);
            return n + " : " + genre + (signature != null ? " " + signature.ecrite() : index >= 0 ? " " + index : "");
        }
    }

    /**
     * une route qui écrit (ligne `ecriture`) : la route, le nom de son import (`Note.create` ou `Note.delete`), sa
     * table, si elle crée (sinon, elle supprime), les colonnes de sa requête dans son ordre (la clé en tête ; pour une
     * création, puis les colonnes que le module donne, puis celles de `me`), les colonnes que l'hôte lie à
     * l'utilisateur de l'appel (`me`), le plafond de son corps JSON en octets, et le texte de sa requête : celui que
     * l'hôte a refait lui-même depuis la table et les colonnes (requeteDEcriture), et refusé s'il différait.
     */
    record EcritureDeRoute(String route, String nom, String table, boolean creation, List<Colonne> colonnes,
            List<String> moi, long octets, String sql) {
        /** Les colonnes dont le module donne la valeur, dans l'ordre : sans la clé ni `me` (création), la clé (suppression). */
        List<Colonne> donnees() {
            return creation ? colonnes.subList(1, colonnes.size() - moi.size()) : modification()
                    ? colonnes.subList(1, colonnes.size() - 1) : colonnes;
        }

        /** vrai si elle modifie une ligne, dont l'hôte lie la clé (`Note.update`). */
        boolean modification() {
            return nom.equals(table + ".update");
        }

        /** Vrai si la route reçoit un corps JSON en HTTP : une création ou une modification. */
        boolean recoitUnCorps() {
            return creation || modification();
        }

        /** Les colonnes dont la requête lie la valeur, dans l'ordre de ses `?` : pour une modification, la clé en dernier. */
        List<Colonne> liees() {
            if (!modification()) {
                return colonnes;
            }
            List<Colonne> l = new ArrayList<>(donnees());
            l.add(colonnes.get(0));
            return l;
        }

        /**
         * Le type de l'import : la valeur de chaque colonne que le module donne (une clé `Id` ou `Ref`, deux i64 ; un
         * `Int`, un i64 ; un `Bool`, un i32 ; un texte, son début et sa longueur, deux i32) ; il rend la clé écrite.
         */
        Signature signature() {
            List<String> p = new ArrayList<>();
            for (Colonne c : donnees()) {
                char g = c.type().genre();
                p.addAll(g == 'U' ? List.of("i64", "i64") : g == 'T' ? List.of("i32", "i32") : g == 'B'
                        ? List.of("i32") : List.of("i64"));
            }
            return new Signature(p, List.of("i64", "i64"));
        }
    }

    record Manifeste(String empreinteDuSource, String empreinteDuModule, String empreinteDuSchema, int pages,
            List<Entree> imports, List<Entree> exports, Map<String, Route> routes, List<Requete> requetes,
            Map<String, LectureDeRoute> lectures, Map<String, Page> lesPages, Map<String, Filtre> filtres,
            Map<String, EcritureDeRoute> ecritures, Badge badge, String role) {
    }

    /** Les bornes sont celles du compilateur (Resolveur.resoudreLeBadge), relues ici. */
    record Badge(String table, String cle, String login, String secret, int min, int max, long session,
            long inactivite, int essais, long fenetre, String role) {
    }

    /** La table que désigne `me`, la seule que le badge connecte. */
    static final String TABLE_DES_UTILISATEURS = "User";
    /** Les bornes du bloc `badge`, les mêmes que celles du compilateur (Resolveur). */
    static final long SESSION_MIN = 60_000L;
    static final long SESSION_MAX = 24 * 3_600_000L;
    static final int ESSAIS_MAX = 20;
    static final int MOT_DE_PASSE_MAX = 200;

    private static final Pattern EMPREINTE = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern GENRES = Pattern.compile("-|i(32|64)(,i(32|64))*");
    private static final Pattern NOM_DE_PARAMETRE = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,62}");
    private static final Pattern BORNES = Pattern.compile("(Int|Text)<(-?[0-9]{1,19})\\.\\.(-?[0-9]{1,19})>");
    private static final Pattern PAGES_ECRITES = Pattern.compile("[1-9][0-9]{0,2}");
    /** Un nom de table, de colonne ou de rôle : un identifiant du langage (lettres ASCII, chiffres, `_`, 63 au plus). */
    private static final Pattern NOM = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,62}");
    /**
     *  le nom d'une suppression (ou d'une modification) dont le chemin donne la clé : son préfixe, puis son paramètre.
     */
    private static final Pattern MOTIF_DE_CHEMIN = Pattern.compile("((?:DELETE|PATCH|GET) (?:/[A-Za-z0-9_-]+)+/):"
            + "([A-Za-z_][A-Za-z0-9_]{0,62})((?:/[A-Za-z0-9_-]+)*)");
    /** le plus de routes qui filtrent une lecture (Limites.MAX_LECTURES_FILTREES). */
    private static final int MAX_LECTURES_FILTREES = 32;
    /** la seule forme d'une clé qui entre au journal : un uuid en minuscules. */
    private static final Pattern UUID_ECRIT = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern LISTE = Pattern.compile("List<([A-Za-z_][A-Za-z0-9_]{0,62})>");
    private static final Pattern REFERENCE = Pattern.compile("Ref<([A-Za-z_][A-Za-z0-9_]{0,62})>");
    private static final Pattern NOMBRE_ECRIT = Pattern.compile("0|[1-9][0-9]{0,8}");
    /** Les noms que le compilateur refuse pour le rôle applicatif (GenerateurSql.refusDuRole), en minuscules. */
    private static final Set<String> ROLES_REFUSES = Set.of("postgres", "public", "none");

    /** Le manifeste, lu strictement : la forme écrite par GenerateurWasm.manifeste, ligne pour ligne. */
    static Manifeste lireLeManifeste(byte[] o) throws Refuse {
        if (o.length >= 3 && (o[0] & 0xFF) == 0xEF && (o[1] & 0xFF) == 0xBB && (o[2] & 0xFF) == 0xBF) {
            throw new Refuse("manifeste.txt commence par une marque d'ordre d'octets (BOM) : le compilateur n'en ecrit pas");
        }
        for (int k = 0; k < o.length; k++) {
            int b = o[k] & 0xFF;
            if (b == '\r') {
                throw new Refuse("manifeste.txt : retour chariot (CR) a l'octet " + k + " ; le compilateur n'ecrit que des"
                        + " fins de ligne LF");
            }
            if (b != '\n' && b != '\t' && (b < 0x20 || b > 0x7E)) {
                throw new Refuse("manifeste.txt : octet 0x" + hex2(b) + " a l'octet " + k + " ; le manifeste est en ASCII"
                        + " imprimable, avec tabulations et fins de ligne LF");
            }
        }
        if (o.length == 0 || o[o.length - 1] != '\n') {
            throw new Refuse("manifeste.txt ne finit pas par une fin de ligne");
        }
        String texte = new String(o, StandardCharsets.US_ASCII);
        String[] lignes = texte.substring(0, texte.length() - 1).split("\n", -1);
        if (!lignes[0].equals(MARQUEUR_DU_MANIFESTE)) {
            throw new Refuse("manifeste.txt, ligne 1 : ce n'est pas le marqueur du compilateur (" + MARQUEUR_DU_MANIFESTE
                    + ")");
        }
        // k est l'indice de la ligne à lire (compté de 0) : après `champs(lignes, k++, ...)`, la ligne lue porte le NUMÉRO k
        // (compté de 1), celui que `ligne(k, ...)` écrit. Les fonctions qui reçoivent un indice (champs, empreinte, signature,
        // paramètres, type) lui ajoutent 1 elles-mêmes.
        int k = 1;
        String[] f = champs(lignes, k++, "format", 2);
        if (!f[1].equals("1") && !f[1].equals("2")) {
            throw ligne(k, "format " + f[1] + " inconnu de l'hote : il ne lit que les formats 1 et 2 (le 2 avec un"
                    + " badge)");
        }
        // le format 2 a une ligne `badge`, et lui seul.
        boolean avecBadge = f[1].equals("2");
        f = champs(lignes, k++, "compilateur", 2);
        if (!f[1].equals(COMPILATEUR)) {
            throw ligne(k, "compilateur " + f[1] + " inconnu de l'hote : il ne connait que les modules de "
                    + COMPILATEUR);
        }
        String source = empreinte(lignes, k++, "source", false);
        String module = empreinte(lignes, k++, NOM_DU_MODULE, false);
        String schema = empreinte(lignes, k++, NOM_DU_SCHEMA, true);
        f = champs(lignes, k++, "memoire", -1);
        int pages;
        if (f.length == 2 && f[1].equals("aucune")) {
            pages = -1;
        } else if (f.length == 3) {
            if (!PAGES_ECRITES.matcher(f[1]).matches() || !PAGES_ECRITES.matcher(f[2]).matches()) {
                throw ligne(k, "pages de memoire mal ecrites : " + f[1] + " et " + f[2]);
            }
            if (!f[1].equals(f[2])) {
                throw ligne(k, "memoire de " + f[1] + " a " + f[2] + " pages : le compilateur ecrit une memoire de"
                        + " taille fixe, minimum et maximum egaux");
            }
            pages = Integer.parseInt(f[1]);
            if (pages > PAGES) {
                throw ligne(k, "memoire de " + pages + " pages, plus que le plafond de l'hote (" + PAGES
                        + " pages, 16 Mio)");
            }
        } else {
            throw ligne(k, "`memoire aucune` ou `memoire <pages> <pages>` attendu");
        }
        List<Entree> imports = new ArrayList<>();
        while (k < lignes.length && lignes[k].startsWith("import\t")) {
            f = champs(lignes, k++, "import", 6);
            if (!f[3].equals("fonction")) {
                throw ligne(k, "import de genre " + f[3] + " : le compilateur n'importe que des fonctions");
            }
            imports.add(new Entree(f[1], f[2], "fonction", -1, signature(f[4], f[5], k - 1)));
        }
        List<Entree> exports = new ArrayList<>();
        while (k < lignes.length && lignes[k].startsWith("export\t")) {
            f = champs(lignes, k++, "export", -1);
            if (f.length == 3 && f[2].equals("memoire")) {
                exports.add(new Entree(null, f[1], "memoire", 0, null));
            } else if (f.length == 5 && f[2].equals("fonction")) {
                exports.add(new Entree(null, f[1], "fonction", -1, signature(f[3], f[4], k - 1)));
            } else {
                throw ligne(k, "`export <nom> fonction <parametres> <resultats>` ou `export <nom> memoire` attendu");
            }
        }
        Map<String, Route> routes = new LinkedHashMap<>();
        while (k < lignes.length && lignes[k].startsWith("route\t")) {
            f = champs(lignes, k++, "route", 5);
            // une route POST crée une ligne, une route PATCH en modifie une, une route DELETE en supprime une
            // (verifierLesEcritures).
            boolean ecrit = f[1].startsWith("POST /") || f[1].startsWith("PATCH /") || f[1].startsWith("DELETE /");
            if (!f[1].startsWith("GET /") && !ecrit) {
                throw ligne(k, "route " + texte(f[1]) + " : le compilateur n'ecrit que des routes GET, POST, PATCH et DELETE");
            }
            // le chemin /badge et ce qui est dessous sont aux trois routes fixes de l'hôte, avec ou sans ligne `badge` ; l'hôte
            // refait ici le refus du compilateur (T021), avant tout autre contrôle de la ligne, pour qu'aucun module ne reçoive
            // jamais le corps d'une connexion.
            if (cheminReserve(f[1].substring(f[1].indexOf(' ') + 1))) {
                throw ligne(k, "route " + texte(f[1]) + " : le chemin /badge et ceux qui sont dessous sont reserves aux"
                        + " routes fixes de l'hote, avec ou sans ligne badge");
            }
            // L'hôte refait ici le refus du compilateur (X001, P001).
            Matcher motif = MOTIF_DE_CHEMIN.matcher(f[1]);
            if (f[1].indexOf(':') >= 0 && (!motif.matches() || ecrit && !motif.group(3).isEmpty())) {
                throw ligne(k, "route " + texte(f[1]) + " : le compilateur n'ecrit un parametre de chemin (`:nom`) que"
                        + " dans une route DELETE ou PATCH, un seul, en dernier, apres un segment fixe, ou dans une route GET qui"
                        + " filtre par lui");
            }
            boolean filtree = f[1].indexOf(':') >= 0 && !ecrit;
            // chaque route dit si elle est `connected`, qu'elle lise la base ou non.
            if (!f[4].equals("connecte") && !f[4].equals("anonyme")) {
                throw ligne(k, "route " + texte(f[1]) + " : `connecte` ou `anonyme` attendu en dernier champ, "
                        + court(f[4]) + " trouve");
            }
            Route r = new Route(f[1], parametres(f[2], k - 1, ecrit || filtree), type(f[3], k - 1, false, ecrit),
                    f[4].equals("connecte"));
            if (routes.put(r.nom(), r) != null) {
                throw ligne(k, "route " + texte(r.nom()) + " en double");
            }
        }
        // les requêtes, les routes qui lisent, le rôle ; écrits seulement si une route lit une table.
        List<Requete> requetes = new ArrayList<>();
        while (k < lignes.length && lignes[k].startsWith("requete\t")) {
            f = champs(lignes, k++, "requete", 7);
            requetes.add(requete(f, k - 1));
        }
        Map<String, LectureDeRoute> lectures = new LinkedHashMap<>();
        while (k < lignes.length && lignes[k].startsWith("lecture\t")) {
            f = champs(lignes, k++, "lecture", 4);
            if (!f[3].equals("connecte") && !f[3].equals("anonyme")) {
                throw ligne(k, "lecture de " + texte(f[1]) + " : `connecte` ou `anonyme` attendu, " + court(f[3])
                        + " trouve");
            }
            if (lectures.put(f[1], new LectureDeRoute(f[1], f[2], f[3].equals("connecte"))) != null) {
                throw ligne(k, "lecture de " + texte(f[1]) + " en double");
            }
        }
        // une ligne `page` par table rendue page par page, par nom de table (verifierLesPages).
        Map<String, Page> lesPages = new LinkedHashMap<>();
        while (k < lignes.length && lignes[k].startsWith("page\t")) {
            f = champs(lignes, k++, "page", 8);
            Page p = page(f, requetes, k - 1);
            if (lesPages.put(p.table(), p) != null) {
                throw ligne(k, "page de " + texte(p.table()) + " en double");
            }
        }
        // une ligne `filtre` par route qui filtre sa lecture, dans l'ordre des routes (verifierLesFiltres).
        Map<String, Filtre> filtres = new LinkedHashMap<>();
        while (k < lignes.length && lignes[k].startsWith("filtre\t")) {
            f = champs(lignes, k++, "filtre", 6);
            Filtre x = filtre(f, routes, requetes, k - 1);
            if (filtres.put(x.route(), x) != null || filtres.size() > MAX_LECTURES_FILTREES) {
                throw ligne(k, "filtre de " + texte(x.route()) + " en double, ou de trop (" + MAX_LECTURES_FILTREES + " au plus)");
            }
        }
        // une ligne `ecriture` par route qui écrit, dans l'ordre des routes (verifierLesEcritures).
        Map<String, EcritureDeRoute> ecritures = new LinkedHashMap<>();
        while (k < lignes.length && lignes[k].startsWith("ecriture\t")) {
            f = champs(lignes, k++, "ecriture", 7);
            EcritureDeRoute e = ecriture(f, k - 1);
            if (ecritures.put(e.route(), e) != null) {
                throw ligne(k, "ecriture de " + texte(e.route()) + " en double");
            }
        }
        Badge badge = null;
        int ligneDuBadge = 0;
        if (k < lignes.length && lignes[k].startsWith("badge\t")) {
            if (!avecBadge) {
                throw ligne(k + 1, "ligne `badge` dans un manifeste au format 1 : le compilateur ecrit le format 2 pour un"
                        + " source qui a un bloc badge");
            }
            f = champs(lignes, k++, "badge", 11);
            badge = badge(f, k - 1);
            ligneDuBadge = k;
        } else if (avecBadge) {
            throw k >= lignes.length ? new Refuse("manifeste.txt incomplet : la ligne `fin` manque")
                    : ligne(k + 1, "manifeste au format 2 sans ligne `badge` a sa place (" + court(lignes[k]) + ") : le"
                            + " compilateur n'ecrit le format 2 que pour un source qui a un bloc badge");
        }
        String role = null;
        if (k < lignes.length && lignes[k].startsWith("role\t")) {
            f = champs(lignes, k++, "role", 2);
            String minuscules = f[1].toLowerCase(Locale.ROOT);
            if (!NOM.matcher(f[1]).matches() || minuscules.startsWith("pg_") || ROLES_REFUSES.contains(minuscules)) {
                throw ligne(k, "role " + court(f[1]) + " : le compilateur n'ecrit qu'un identifiant du langage, ni pg_..."
                        + " ni postgres, public ou none");
            }
            role = f[1];
        }
        if (badge != null && (role == null || !badge.role().equals(role + "_badge"))) {
            throw ligne(ligneDuBadge, "le role du badge " + court(badge.role()) + " n'est pas le role applicatif suivi de"
                    + " _badge : le compilateur le nomme ainsi");
        }
        if (badge != null) {
            // aucune route n'écrit dans la table du badge (le compilateur refuse `create` sur une table qui a un Secret) ; seul
            // l'hôte y écrit, par la connexion du badge (un compte, un réhachage).
            for (EcritureDeRoute e : ecritures.values()) {
                if (e.table().equals(badge.table())) {
                    throw ligne(ligneDuBadge, "l'ecriture de " + texte(e.route()) + " touche la table du badge "
                            + badge.table() + " : seul l'hote y ecrit (un compte, un rehachage), jamais une route");
                }
            }
        }
        if (k >= lignes.length || !lignes[k].equals("fin")) {
            // Ici, k n'a pas avancé : la ligne inattendue est d'indice k, de numéro k + 1.
            throw k >= lignes.length ? new Refuse("manifeste.txt incomplet : la ligne `fin` manque")
                    : ligne(k + 1, "ligne inattendue (" + court(lignes[k]) + ") : `import`, `export`, `route`, `requete`,"
                            + " `lecture`, `page`, `filtre`, `ecriture`, `badge`, `role` ou `fin` attendu, dans cet ordre");
        }
        if (k + 1 != lignes.length) {
            throw ligne(k + 2, "ligne apres `fin`");
        }
        return new Manifeste(source, module, schema, pages, imports, exports, routes, requetes, lectures, lesPages,
                filtres, ecritures, badge, role);
    }

    /**
     * la ligne `badge` (k : son indice) : `badge User <cle> <identifiant> <secret> Text<a..b> <session> <inactivite>
     * <essais> <fenetre> <role du badge>`, dans les bornes du compilateur : une session de 1 min à 24 h, une
     * inactivité de 1 min à la session, 1 à 20 essais, une fenêtre d'une minute ou d'une heure, un mot de passe de 1 à
     * 200 caractères au plus ; trois colonnes de noms distincts.
     */
    private static Badge badge(String[] f, int k) throws Refuse {
        if (!f[1].equals(TABLE_DES_UTILISATEURS)) {
            throw ligne(k + 1, "badge sur la table " + court(f[1]) + " : le compilateur ne l'ecrit que sur "
                    + TABLE_DES_UTILISATEURS);
        }
        for (int j = 2; j <= 4; j++) {
            if (!NOM.matcher(f[j]).matches()) {
                throw ligne(k + 1, "colonne du badge mal ecrite (" + court(f[j]) + ") : un identifiant du langage attendu");
            }
        }
        if (f[2].equals(f[3]) || f[2].equals(f[4]) || f[3].equals(f[4])) {
            throw ligne(k + 1, "la cle, l'identifiant et le secret du badge ne sont pas trois colonnes distinctes");
        }
        Matcher b = BORNES.matcher(f[5]);
        long min = -1;
        long max = -1;
        if (b.matches() && b.group(1).equals("Text")) {
            try {
                min = Long.parseLong(b.group(2));
                max = Long.parseLong(b.group(3));
            } catch (NumberFormatException e) {
                min = -1;
            }
        }
        if (min < 1 || min > max || max > MOT_DE_PASSE_MAX) {
            throw ligne(k + 1, "bornes du mot de passe " + court(f[5]) + " : Text<a..b> attendu, de 1 a "
                    + MOT_DE_PASSE_MAX + " caracteres");
        }
        long[] n = new long[4];
        for (int j = 0; j < 4; j++) {
            if (!NOMBRE_ECRIT.matcher(f[6 + j]).matches()) {
                throw ligne(k + 1, "nombre du badge mal ecrit (" + court(f[6 + j]) + ") : un nombre decimal attendu");
            }
            n[j] = Long.parseLong(f[6 + j]);
        }
        if (n[0] < SESSION_MIN || n[0] > SESSION_MAX || n[1] < SESSION_MIN || n[1] > n[0] || n[2] < 1
                || n[2] > ESSAIS_MAX || n[3] != 60_000L && n[3] != 3_600_000L) {
            throw ligne(k + 1, "duree, inactivite, essais ou fenetre du badge hors des bornes du compilateur (session de"
                    + " 1 min a 24 h, inactivite de 1 min a la session, 1 a " + ESSAIS_MAX + " essais, par minute ou par"
                    + " heure)");
        }
        if (!NOM.matcher(f[10]).matches()) {
            throw ligne(k + 1, "role du badge " + court(f[10]) + " : un identifiant du langage attendu");
        }
        return new Badge(f[1], f[2], f[3], f[4], (int) min, (int) max, n[0], n[1], (int) n[2], n[3], f[10]);
    }

    /**
     * vrai si ce chemin est réservé aux routes fixes du badge, la règle même du compilateur (T021) : `/badge`, ou un
     * chemin qui commence par `/badge/`. Les octets sont comparés tels quels (ni casse, ni décodage).
     */
    static boolean cheminReserve(String chemin) {
        return chemin.equals("/badge") || chemin.startsWith("/badge/");
    }

    /**
     * une ligne `ecriture` (k : son indice) : `ecriture <route> <import> <colonnes> <colonnes de me> <plafond du
     * corps> <texte>`. L'import est `<Table>.create` (une création), `<Table>.update` (une modification) ou
     * `<Table>.delete` (une suppression). Les colonnes sont celles de la requête, dans son ordre, `nom:Type`, de noms
     * distincts : la clé `Id` en tête, une seule ; pour une création, puis les colonnes que le module donne, puis
     * celles de `me`, que le champ suivant nomme dans le même ordre, toutes `Ref<User>` ; pour une suppression, la clé
     * seule, et `-` ; pour une modification, puis au moins une colonne que le module donne, ni clé ni `Ref`, puis un
     * `Int` qui peut porter une heure, que le champ suivant nomme. Aucune colonne `Email` : le compilateur n'écrit pas
     * une table qui en a une (X001). Le plafond du corps, en décimal, tient dans la mémoire au plafond de l'hôte ;
     * verifierLesEcritures le compare à celui que les paramètres de la route donnent. Le texte est exactement celui
     * que requeteDEcriture refait.
     */
    private static EcritureDeRoute ecriture(String[] f, int k) throws Refuse {
        int point = f[2].lastIndexOf('.');
        String table = point < 0 ? "" : f[2].substring(0, point);
        String genre = point < 0 ? "" : f[2].substring(point + 1);
        if (!NOM.matcher(table).matches() || !(genre.equals("create") || genre.equals("update")
                || genre.equals("delete"))) {
            throw ligne(k + 1, "ecriture " + court(f[2]) + " : le compilateur ne nomme une ecriture que <Table>.create,"
                    + " <Table>.update ou <Table>.delete");
        }
        boolean creation = genre.equals("create");
        boolean modification = genre.equals("update");
        List<Colonne> colonnes = colonnes(f[3], k);
        if (!colonnes.get(0).type().ecrit().equals("Id")) {
            throw ligne(k + 1, "la premiere colonne de l'ecriture " + f[2] + " n'est pas sa cle Id : le compilateur la met"
                    + " en tete");
        }
        for (Colonne c : colonnes) {
            if (c.type().ecrit().equals("Email")) {
                throw ligne(k + 1, "colonne Email dans l'ecriture " + f[2] + " : le compilateur n'ecrit pas une table qui a"
                        + " un Email (X001)");
            }
        }
        if (modification) {
            verifierLesColonnesModifiees(f, k, colonnes);
        }
        List<String> moi = new ArrayList<>();
        if (!modification && !f[4].equals("-")) {
            for (String x : f[4].split(",", -1)) {
                if (!NOM.matcher(x).matches()) {
                    throw ligne(k + 1, "colonne de me mal ecrite (" + court(x) + ") : un identifiant du langage attendu");
                }
                moi.add(x);
            }
        }
        if (!creation && !modification && (colonnes.size() != 1 || !moi.isEmpty())) {
            throw ligne(k + 1, "la suppression " + f[2] + " a d'autres colonnes que sa cle : le compilateur ne supprime"
                    + " que par la cle, et ne lie aucune colonne a l'utilisateur");
        }
        if (moi.size() > colonnes.size() - 1) {
            throw ligne(k + 1, "l'ecriture " + f[2] + " lie " + moi.size() + " colonne(s) a l'utilisateur, plus que ses"
                    + " colonnes hors de la cle");
        }
        for (int j = 0; j < moi.size(); j++) {
            Colonne c = colonnes.get(colonnes.size() - moi.size() + j);
            if (!c.nom().equals(moi.get(j)) || !c.type().ecrit().equals("Ref<User>")) {
                throw ligne(k + 1, "les colonnes de me (" + court(f[4]) + ") ne sont pas les dernieres colonnes de"
                        + " l'ecriture " + f[2] + ", dans le meme ordre, de type Ref<User>");
            }
        }
        if (!NOMBRE_ECRIT.matcher(f[5]).matches() || Long.parseLong(f[5]) > (long) PAGES * PAGE) {
            throw ligne(k + 1, "plafond du corps de " + court(f[5]) + " octets pour " + f[2] + " : un nombre decimal, au"
                    + " plus la memoire au plafond de l'hote (" + PAGES + " pages)");
        }
        String sql = requeteDEcriture(table, creation, colonnes);
        if (!f[6].equals(sql)) {
            throw ligne(k + 1, "le texte de l'ecriture " + f[2] + " n'est pas celui que l'hote refait depuis sa table et"
                    + " ses colonnes (" + court(sql) + ") : l'hote ne prepare que ce texte-la");
        }
        return new EcritureDeRoute(f[1], f[2], table, creation, List.copyOf(colonnes), List.copyOf(moi),
                Long.parseLong(f[5]), sql);
    }

    /**
     * les colonnes d'une modification, l'hôte refaisant les refus du compilateur : la clé, au moins une colonne
     * changée, puis la date de la modification, un `Int` qui peut porter 0 et DATE_MAX, nommé par le champ suivant.
     * Aucune colonne changée n'est une référence : une modification ne donne pas une ligne à un autre, ni ne la
     * rattache ailleurs.
     */
    private static void verifierLesColonnesModifiees(String[] f, int k, List<Colonne> colonnes) throws Refuse {
        Colonne date = colonnes.get(colonnes.size() - 1);
        TypeDeColonne t = date.type();
        if (colonnes.size() < 3 || t.genre() != 'I' || t.borne() && (t.min() > 0 || t.max() < DATE_MAX) || !f[4].equals(date.nom())) {
            throw ligne(k + 1, "la modification " + f[2] + " n'a pas, dans cet ordre, sa cle, au moins une colonne changee et la"
                    + " date de la modification (un Int qui porte une heure, que le champ suivant nomme)");
        }
        for (Colonne c : colonnes.subList(1, colonnes.size() - 1)) {
            if (c.type().genre() == 'U') {
                throw ligne(k + 1, "la modification " + f[2] + " change la reference " + c.nom() + " : le compilateur ne l'ecrit"
                        + " pas (X001)");
            }
        }
    }

    /** L'an 9999, en secondes depuis 1970 (Limites.DATE_MAX) : la plus grande heure qu'une colonne de date doit pouvoir porter. */
    private static final long DATE_MAX = 253_402_300_799L;

    /**
     * L'heure de la transaction, celle de GenerateurSql.HEURE_DE_LA_TRANSACTION : la politique UPDATE de la base exige ce nombre
     * dans la colonne `changed`, et la requête d'une modification l'y met.
     */
    private static final String HEURE_DE_LA_TRANSACTION = "pg_catalog.floor(extract(epoch FROM pg_catalog.transaction_timestamp()))::bigint";

    /**
     * le texte de la requête d'une écriture, refait par l'hôte depuis la table et les colonnes du manifeste, celui de
     * GenerateurWasm.requeteDEcriture. Aucune valeur dans le texte : toutes passent en paramètres liés (Base.ecrire).
     * Les noms sont des identifiants du langage (NOM) : ni guillemet, ni espace. La règle d'écriture ou de suppression
     * est la politique de la table, appliquée par PostgreSQL.
     */
    static String requeteDEcriture(String table, boolean creation, List<Colonne> colonnes) {
        List<String> noms = new ArrayList<>();
        for (Colonne c : colonnes) {
            noms.add("\"" + c.nom() + "\"");
        }
        if (!creation && noms.size() > 1) {
            return "UPDATE ONLY \"public\".\"" + table + "\" SET " + String.join(" = ?, ", noms.subList(1, noms.size())) + " = "
                    + HEURE_DE_LA_TRANSACTION + " WHERE " + noms.get(0) + " = ?";
        }
        if (!creation) {
            return "DELETE FROM ONLY \"public\".\"" + table + "\" WHERE " + noms.get(0) + " = ?";
        }
        return "INSERT INTO \"public\".\"" + table + "\" (" + String.join(", ", noms) + ") VALUES ("
                + String.join(", ", Collections.nCopies(noms.size(), "?")) + ")";
    }

    /**
     * Une ligne `requete` (k : son indice) : `requete <import> <table> <plafond> <bloc> <colonnes> <texte>`. L'import
     * est `<table>.all` ; le plafond, LIGNES_PAR_LECTURE ; les colonnes, `nom:Type` séparés par des virgules, une seule
     * `Id` ; le bloc, la somme de leurs tailles ; le texte, exactement celui que requeteDeLecture refait. La place des
     * lignes (octetsMax) tient dans le plafond de la mémoire.
     */
    private static Requete requete(String[] f, int k) throws Refuse {
        String table = f[2];
        if (!NOM.matcher(table).matches()) {
            throw ligne(k + 1, "table mal ecrite (" + court(table) + ") : un identifiant du langage attendu");
        }
        if (!f[1].equals(table + ".all")) {
            throw ligne(k + 1, "requete " + court(f[1]) + " : le compilateur ne nomme la lecture de " + table + " que "
                    + table + ".all");
        }
        if (!f[3].equals(String.valueOf(LIGNES_PAR_LECTURE))) {
            throw ligne(k + 1, "plafond de " + court(f[3]) + " lignes pour " + f[1] + " : l'hote lit au plus "
                    + LIGNES_PAR_LECTURE + " lignes par lecture, et le compilateur ecrit ce plafond");
        }
        List<Colonne> colonnes = colonnes(f[5], k);
        int bloc = 0;
        for (Colonne c : colonnes) {
            bloc += c.type().octetsDansLeBloc();
        }
        if (!NOMBRE_ECRIT.matcher(f[4]).matches() || Integer.parseInt(f[4]) != bloc) {
            throw ligne(k + 1, "bloc de " + court(f[4]) + " octets pour " + f[1] + " : ses colonnes en font " + bloc);
        }
        String sql = requeteDeLecture(table, colonnes);
        if (sql == null || !f[6].equals(sql)) {
            throw ligne(k + 1, "le texte de la requete " + f[1] + " n'est pas celui que l'hote refait depuis sa table et"
                    + " ses colonnes (" + court(String.valueOf(sql)) + ") : l'hote ne prepare que ce texte-la");
        }
        Requete q = new Requete(f[1], table, LIGNES_PAR_LECTURE, bloc, colonnes, sql);
        if (q.octetsMax() > (long) PAGES * PAGE) {
            throw ligne(k + 1, "les lignes de " + f[1] + " peuvent demander " + q.octetsMax() + " octets, plus que la"
                    + " memoire au plafond de l'hote (" + PAGES + " pages)");
        }
        return q;
    }

    /**
     * une ligne `page` (k : son indice) : `page <import> <table> <lignes> <textes> <première> <suivante> <bras>`.
     * L'import est `<table>.page` ; les colonnes et le bloc sont ceux de la ligne `requete` de la table ; les lignes,
     * LIGNES_PAR_PAGE ; les octets des textes, ceux que l'hôte refait depuis les colonnes ; les deux textes,
     * exactement ceux que requeteDUnePage refait depuis les colonnes et les bras (lesBras).
     */
    private static Page page(String[] f, List<Requete> requetes, int k) throws Refuse {
        Requete q = null;
        for (Requete x : requetes) {
            q = x.table().equals(f[2]) ? x : q;
        }
        if (q == null) {
            throw ligne(k + 1, "page de " + court(f[2]) + " : aucune ligne requete ne lit cette table");
        }
        if (!f[1].equals(q.table() + ".page")) {
            throw ligne(k + 1, "page " + court(f[1]) + " : le compilateur ne la nomme que " + q.table() + ".page");
        }
        if (!f[3].equals(String.valueOf(LIGNES_PAR_PAGE))) {
            throw ligne(k + 1, "page de " + court(f[3]) + " lignes pour " + f[1] + " : l'hote en rend au plus "
                    + LIGNES_PAR_PAGE + ", et le compilateur ecrit ce plafond");
        }
        long uneLigne = 0;
        for (Colonne c : q.colonnes()) {
            uneLigne += c.type().octetsDuTexte();
        }
        long textes = Math.min(uneLigne * LIGNES_PAR_PAGE, Math.max(uneLigne, OCTETS_DES_TEXTES_D_UNE_PAGE));
        if (!f[4].equals(String.valueOf(textes))) {
            throw ligne(k + 1, "textes d'une page de " + court(f[4]) + " octets pour " + f[1] + " : ses colonnes en font "
                    + textes);
        }
        List<Bras> bras = lesBras(f[7], q, k);
        String[] sql = {requeteDUnePage(q, bras, false), requeteDUnePage(q, bras, true)};
        for (int j = 0; j < 2; j++) {
            if (!f[5 + j].equals(sql[j])) {
                throw ligne(k + 1, "le texte de la requete " + (j == 0 ? "de la premiere page" : "d'une page suivante")
                        + " de " + f[1] + " n'est pas celui que l'hote refait (" + court(sql[j]) + ") : l'hote ne prepare"
                        + " que ce texte-la");
            }
        }
        return new Page(f[1], textes, new Requete(f[1], q.table(), LIGNES_PAR_PAGE + 1, q.bloc(), q.colonnes(),
                requeteDUnePage(q, bras, false)), new Requete(f[1], q.table(), LIGNES_PAR_PAGE + 1, q.bloc(), q.colonnes(),
                requeteDUnePage(q, bras, true)));
    }

    /**
     * une ligne `filtre` (k : son indice) : `filtre <route> <champ> <me, ou :parametre> <première> <suivante>`. La
     * route lit une table dont une ligne `requete` donne les colonnes ; le champ en est une, une référence ; `me` :
     * une route `connecte`, sans paramètre, un champ `Ref<User>` ; `:nom` : le seul paramètre de la route, du type du
     * champ, que son chemin donne ; les deux textes, exactement ceux que requeteFiltree refait.
     */
    private static Filtre filtre(String[] f, Map<String, Route> routes, List<Requete> requetes, int k) throws Refuse {
        Route r = routes.get(f[1]);
        String table = r == null ? null : r.resultat().tableDeLaListe();
        Requete q = null;
        for (Requete x : requetes) {
            q = x.table().equals(table) ? x : q;
        }
        if (q == null) {
            throw ligne(k + 1, "filtre de " + court(f[1]) + " : aucune route de ce nom ne lit une table");
        }
        int rang = -1;
        for (int j = 0; j < q.colonnes().size(); j++) {
            rang = q.colonnes().get(j).nom().equals(f[2]) ? j : rang;
        }
        String type = rang < 0 ? "" : q.colonnes().get(rang).type().ecrit();
        boolean moi = f[3].equals("me");
        boolean juste = moi ? type.equals("Ref<User>") && r.connecte() && r.parametres().isEmpty() && r.parametreDeChemin() == null
                : type.startsWith("Ref<") && r.parametres().size() == 1 && r.parametres().get(0).type().ecrit().equals(type)
                && f[3].equals(":" + r.parametres().get(0).nom()) && r.parametres().get(0).nom().equals(r.parametreDeChemin());
        if (!juste) {
            throw ligne(k + 1, "filtre de " + texte(f[1]) + " par " + court(f[2]) + " (" + court(f[3]) + ") : le compilateur ne"
                    + " filtre que par une colonne Ref<T> de la table lue, egale a `me` (route connecte, colonne Ref<User>) ou au seul"
                    + " parametre de la route, du meme type, que son chemin donne");
        }
        Requete[] deux = new Requete[2];
        for (int j = 0; j < 2; j++) {
            String sql = requeteFiltree(q, rang, j == 1);
            if (!f[4 + j].equals(sql)) {
                throw ligne(k + 1, "le texte de la requete " + (j == 0 ? "de la premiere page" : "d'une page suivante")
                        + " du filtre de " + texte(f[1]) + " n'est pas celui que l'hote refait (" + court(sql) + ")");
            }
            deux[j] = new Requete(q.table() + ".page", q.table(), LIGNES_PAR_PAGE + 1, q.bloc(), q.colonnes(), sql);
        }
        return new Filtre(f[1], f[2], rang, moi, deux[0], deux[1]);
    }

    /**
     * le texte de la requête d'une page filtrée, refait par l'hôte : une descente dans l'index (champ, clé), à la
     * valeur et à la clé liées, puis ses voisines (Bras.requeteFiltree, et pourquoi des lignes comparées).
     */
    static String requeteFiltree(Requete q, int rang, boolean suivante) {
        List<String> citees = new ArrayList<>();
        String cle = null;
        for (Colonne c : q.colonnes()) {
            citees.add("\"" + c.nom() + "\"");
            cle = c.type().ecrit().equals("Id") ? "\"" + c.nom() + "\"" : cle;
        }
        String c = citees.get(rang);
        String ordre = c + ", " + cle;
        return "SELECT " + String.join(", ", citees) + " FROM \"public\".\"" + q.table() + "\" WHERE (" + ordre + ")"
                + (suivante ? " > (?, ?)" : " >= (?, ?)") + " AND (" + c + ") <= (?) ORDER BY " + ordre + " LIMIT "
                + (LIGNES_PAR_PAGE + 1);
    }

    /**
     *  une condition d'un bras : une colonne égale à l'utilisateur (`moi`), ou un `Bool` vrai, ou faux (`non`).
     */
    record Atome(String colonne, boolean moi, boolean non) {
    }

    /** un bras de la requête d'une page ; `table` et `lien` null pour un cas sur la table lue elle-même. */
    record Bras(String table, String lien, List<Atome> atomes) {
    }

    /** Un bras tel que le compilateur l'écrit (generation.Bras.Cas.ecrit). */
    private static final Pattern BRAS = Pattern.compile("(?:([A-Za-z_][A-Za-z0-9_]{0,62})\\(([A-Za-z_][A-Za-z0-9_]{0,62}),"
            + "([^()]+)\\)|([^()]+))");
    private static final int MAX_BRAS = 8;

    /**
     * les bras d'une ligne `page` : `-` (aucun), ou au plus MAX_BRAS, séparés par `;` :
     * `public;author=me;Share(note,with=me)`. Chaque nom est un identifiant du langage : rien d'autre n'entre dans le
     * texte SQL. Une colonne de la table lue doit être de sa ligne `requete` et du bon type ; celles de la table d'un
     * `exists` ne sont pas dans le manifeste : la base refuse la requête si elles n'existent pas. Un bras ne donne
     * aucun droit : la politique de la table reste appliquée à ce qu'il propose.
     */
    private static List<Bras> lesBras(String champ, Requete q, int k) throws Refuse {
        List<Bras> l = new ArrayList<>();
        if (champ.equals("-")) {
            return l;
        }
        for (String b : champ.split(";", -1)) {
            java.util.regex.Matcher m = BRAS.matcher(b);
            if (!m.matches() || l.size() == MAX_BRAS) {
                throw ligne(k + 1, "bras d'une page de " + q.table() + " mal ecrit, ou en trop (" + court(b) + ")");
            }
            List<Atome> atomes = new ArrayList<>();
            boolean unMoi = false;
            for (String a : (m.group(1) == null ? m.group(4) : m.group(3)).split(",", -1)) {
                boolean moi = a.endsWith("=me");
                boolean non = a.startsWith("!");
                String nom = a.substring(non ? 1 : 0, a.length() - (moi ? 3 : 0));
                boolean juste = NOM.matcher(nom).matches() && !(moi && non);
                if (m.group(1) == null) {
                    boolean trouvee = false;
                    for (Colonne c : q.colonnes()) {
                        trouvee |= c.nom().equals(nom) && c.type().ecrit().equals(moi ? "Ref<User>" : "Bool");
                    }
                    juste &= trouvee;
                }
                if (!juste) {
                    throw ligne(k + 1, "condition d'un bras de " + q.table() + " mal ecrite, ou sans colonne de ce type ("
                            + court(a) + ")");
                }
                unMoi |= moi;
                atomes.add(new Atome(nom, moi, non));
            }
            if (m.group(1) != null && !unMoi) {
                throw ligne(k + 1, "bras de " + q.table() + " par " + m.group(1) + " sans l'utilisateur de l'appel");
            }
            l.add(new Bras(m.group(1), m.group(2), atomes));
        }
        return l;
    }

    /**
     * le texte de la requête d'une page, refait par l'hôte depuis la lecture de la table et les bras : une page
     * suivante commence après la clé liée (`"id" > ?`, jamais d'`OFFSET`) ; l'ordre de la clé ; une ligne de plus que
     * la page. Avec des bras, la première page part de la plus petite clé, liée elle aussi (Base.lireLaTable) : le
     * texte prend autant de fois la clé qu'il a de bras. C'est le texte de GenerateurWasm.requeteDUnePage.
     */
    static String requeteDUnePage(Requete q, List<Bras> bras, boolean suivante) {
        String cle = null;
        for (Colonne c : q.colonnes()) {
            cle = c.type().ecrit().equals("Id") ? "\"" + c.nom() + "\"" : cle;
        }
        String ordre = " ORDER BY " + cle;
        if (!bras.isEmpty()) {
            String apres = suivante ? " > ?" : " >= ?";
            String fin = " LIMIT " + (LIGNES_PAR_PAGE + 1);
            List<String> citees = new ArrayList<>();
            List<String> jointes = new ArrayList<>();
            for (Colonne c : q.colonnes()) {
                citees.add("\"" + c.nom() + "\"");
                jointes.add("\"t$1\".\"" + c.nom() + "\"");
            }
            String table = " FROM \"public\".\"" + q.table() + "\"";
            List<String> textes = new ArrayList<>();
            for (Bras b : bras) {
                StringBuilder ou = new StringBuilder(" WHERE ");
                for (Atome a : b.atomes()) {
                    ou.append(a.non() ? "NOT " : "").append('"').append(a.colonne()).append('"').append(a.moi()
                            ? " = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid" : "").append(" AND ");
                }
                if (b.table() == null) {
                    textes.add("(SELECT " + String.join(", ", citees) + table + ou + cle + apres + ordre + fin + ")");
                } else {
                    String lien = "\"" + b.lien() + "\"";
                    // d'une clé à la suivante, une recherche dans l'index à chaque pas (generation.Bras.requete). Des lignes comparées, pour
                    // que seul l'index (conditions, clé) puisse servir l'ordre (CX02).
                    List<String> gauche = new ArrayList<>();
                    List<String> droite = new ArrayList<>();
                    for (Atome a : b.atomes()) {
                        gauche.add("\"" + a.colonne() + "\"");
                        droite.add(a.moi() ? "NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid" : a.non() ? "false" : "true");
                    }
                    String debut = "(SELECT " + lien;
                    String rang = String.join(", ", gauche) + ", " + lien;
                    String valeurs = String.join(", ", droite);
                    String ici = " FROM \"public\".\"" + b.table() + "\" WHERE (" + rang + ")";
                    String un = ") AND (" + String.join(", ", gauche) + ") <= (" + valeurs + ") ORDER BY " + rang + " LIMIT 1)";
                    textes.add("(SELECT " + String.join(", ", jointes) + " FROM (WITH RECURSIVE \"s$1\"(\"k$1\", \"n$1\") AS ("
                            + debut + ", 1" + ici + (suivante ? " > (" : " >= (") + valeurs + ", ?" + un + " UNION ALL SELECT " + debut
                            + ici + " > (" + valeurs + ", \"s$1\".\"k$1\"" + un
                            + ", \"s$1\".\"n$1\" + 1 FROM \"s$1\" WHERE \"s$1\".\"k$1\" IS NOT NULL AND \"s$1\".\"n$1\" < "
                            + (LIGNES_PAR_PAGE + 1) + ") SELECT \"k$1\" FROM \"s$1\") AS \"e$1\" JOIN \"public\".\"" + q.table()
                            + "\" AS \"t$1\" ON \"t$1\"." + cle + " = \"e$1\".\"k$1\")");
                }
            }
            return "SELECT DISTINCT ON (" + cle + ") " + String.join(", ", citees) + " FROM ("
                    + String.join(" UNION ALL ", textes) + ") AS \"p$1\"" + ordre + fin;
        }
        return q.sql().substring(0, q.sql().length() - ordre.length()) + (suivante ? " WHERE " + cle + " > ?" : "")
                + ordre + " LIMIT " + (LIGNES_PAR_PAGE + 1);
    }

    /** Les colonnes d'une requête : `nom:Type`, séparés par des virgules, de noms distincts à la casse près. */
    private static List<Colonne> colonnes(String champ, int k) throws Refuse {
        List<Colonne> l = new ArrayList<>();
        Set<String> noms = new HashSet<>();
        int cles = 0;
        for (String p : champ.split(",", -1)) {
            int deux = p.indexOf(':');
            if (deux < 0 || !NOM.matcher(p.substring(0, deux)).matches()) {
                throw ligne(k + 1, "colonne mal ecrite (" + court(p) + ") : nom:Type attendu");
            }
            String nom = p.substring(0, deux);
            if (!noms.add(nom.toLowerCase(Locale.ROOT))) {
                throw ligne(k + 1, "colonne " + nom + " en double");
            }
            String ecrit = p.substring(deux + 1);
            if (ecrit.equals("Id")) {
                cles++;
            }
            l.add(new Colonne(nom, typeDeColonne(ecrit, k)));
        }
        if (l.size() > 2000) {
            throw ligne(k + 1, l.size() + " colonnes : bien plus que ce qu'une table du compilateur peut avoir");
        }
        if (cles != 1) {
            throw ligne(k + 1, cles + " colonne(s) Id : une table du compilateur en a exactement une (T013)");
        }
        return l;
    }

    /** Le type d'une colonne lue : `Id`, `Ref<T>`, `Int`, `Int<a..b>`, `Bool`, `Text<a..b>` ou `Email`. */
    private static TypeDeColonne typeDeColonne(String ecrit, int k) throws Refuse {
        switch (ecrit) {
            case "Id":
                return new TypeDeColonne('U', false, 0, 0, ecrit);
            case "Int":
                return new TypeDeColonne('I', false, Long.MIN_VALUE, Long.MAX_VALUE, ecrit);
            case "Bool":
                return new TypeDeColonne('B', false, 0, 1, ecrit);
            case "Email":
                return new TypeDeColonne('T', true, EMAIL_MIN, EMAIL_MAX, ecrit);
            case "Text":
                throw ligne(k + 1, "colonne Text sans bornes : le compilateur borne toujours le texte d'une table (S004)");
            default:
                break;
        }
        if (REFERENCE.matcher(ecrit).matches()) {
            return new TypeDeColonne('U', false, 0, 0, ecrit);
        }
        TypeDeRoute t;
        try {
            t = type(ecrit, k, true, false);
        } catch (Refuse e) {
            throw ligne(k + 1, "type de colonne inconnu (" + court(ecrit) + ") : Id, Ref<Table>, Int, Int<a..b>, Bool,"
                    + " Text<a..b> ou Email");
        }
        if (t.genre() == 'T' && t.max() > (long) PAGES * PAGE) {
            throw ligne(k + 1, "texte de " + t.max() + " caracteres au plus : la memoire au plafond de l'hote ne le"
                    + " tiendrait pas");
        }
        return new TypeDeColonne(t.genre(), t.borne(), t.min(), t.max(), ecrit);
    }

    /**
     * Les noms sont des identifiants du langage (NOM) : ils ne portent ni guillemet, ni espace. C'est le texte de
     * GenerateurWasm.requeteDeLecture. Sans colonne `Id` (colonnes() en exige une, et une seule), rien n'est rendu :
     * null, que requete() refuse.
     */
    static String requeteDeLecture(String table, List<Colonne> colonnes) {
        List<String> noms = new ArrayList<>();
        String cle = null;
        for (Colonne c : colonnes) {
            noms.add("\"" + c.nom() + "\"");
            if (c.type().ecrit().equals("Id")) {
                cle = cle == null ? c.nom() : "";
            }
        }
        if (cle == null || cle.isEmpty()) {
            return null;
        }
        return "SELECT " + String.join(", ", noms) + " FROM \"public\".\"" + table + "\" ORDER BY \"" + cle + "\"";
    }

    /** Les champs d'une ligne, séparés par une tabulation : le premier doit être `nom`, et n champs en tout (-1 : libre). */
    private static String[] champs(String[] lignes, int k, String nom, int n) throws Refuse {
        if (k >= lignes.length) {
            throw new Refuse("manifeste.txt incomplet : la ligne `" + nom + "` manque");
        }
        String[] f = lignes[k].split("\t", -1);
        if (!f[0].equals(nom)) {
            throw ligne(k + 1, "`" + nom + "` attendu, `" + court(f[0]) + "` trouve");
        }
        if (n >= 0 && f.length != n) {
            throw ligne(k + 1, n + " champs attendus pour `" + nom + "`, " + f.length + " trouves");
        }
        for (String x : f) {
            if (x.isEmpty()) {
                throw ligne(k + 1, "champ vide (deux tabulations de suite, ou une en bout de ligne)");
            }
        }
        return f;
    }

    private static Refuse ligne(int numero, String texte) {
        return new Refuse("manifeste.txt, ligne " + numero + " : " + texte);
    }

    private static String empreinte(String[] lignes, int k, String quoi, boolean aucun) throws Refuse {
        String[] f = champs(lignes, k, "empreinte", 3);
        if (!f[1].equals(quoi)) {
            throw ligne(k + 1, "l'empreinte de " + quoi + " attendue, celle de " + court(f[1]) + " trouvee");
        }
        if (aucun && f[2].equals("aucun")) {
            return null;
        }
        if (!EMPREINTE.matcher(f[2]).matches()) {
            throw ligne(k + 1, "empreinte de " + quoi + " mal ecrite : 64 chiffres hexadecimaux en minuscules attendus");
        }
        return f[2];
    }

    private static Signature signature(String parametres, String resultats, int k) throws Refuse {
        return new Signature(genres(parametres, k), genres(resultats, k));
    }

    private static List<String> genres(String champ, int k) throws Refuse {
        if (!GENRES.matcher(champ).matches()) {
            throw ligne(k + 1, "genres mal ecrits (" + court(champ) + ") : `-` ou i32 et i64 separes par des virgules");
        }
        return champ.equals("-") ? List.of() : List.of(champ.split(","));
    }

    /** Les paramètres d'une route ; `reference` : la route écrit, un paramètre peut y être un `Ref<Table>`. */
    private static List<Parametre> parametres(String champ, int k, boolean reference) throws Refuse {
        if (champ.equals("-")) {
            return List.of();
        }
        List<Parametre> l = new ArrayList<>();
        Set<String> noms = new HashSet<>();
        for (String p : champ.split(",", -1)) {
            int deux = p.indexOf(':');
            if (deux < 0 || !NOM_DE_PARAMETRE.matcher(p.substring(0, deux)).matches()) {
                throw ligne(k + 1, "parametre mal ecrit (" + court(p) + ") : nom:Type attendu");
            }
            String nom = p.substring(0, deux);
            if (!noms.add(nom.toLowerCase(Locale.ROOT))) {
                throw ligne(k + 1, "parametre " + nom + " en double");
            }
            l.add(new Parametre(nom, type(p.substring(deux + 1), k, true, reference)));
        }
        return l;
    }

    /**
     * Un type de route : sa forme exacte, celle que le compilateur écrit (bornes en décimal, sans zéro de tête).
     * `reference` : la route écrit ; un `Ref<Table>` n'est admis que là, en paramètre ou en résultat (sa table est
     * contrôlée avec la ligne `ecriture`), et `List<Table>` jamais.
     */
    private static TypeDeRoute type(String ecrit, int k, boolean parametre, boolean reference) throws Refuse {
        switch (ecrit) {
            case "Int":
                return new TypeDeRoute('I', false, Long.MIN_VALUE, Long.MAX_VALUE, ecrit);
            case "Bool":
                return new TypeDeRoute('B', false, 0, 1, ecrit);
            case "Text":
                if (parametre) {
                    throw ligne(k + 1, "parametre Text sans bornes : le compilateur les borne toujours (S004)");
                }
                return new TypeDeRoute('T', false, 0, Long.MAX_VALUE, ecrit);
            default:
                break;
        }
        if (!parametre && !reference && LISTE.matcher(ecrit).matches()) {
            // les lignes d'une lecture, en résultat seulement ; la table est contrôlée avec la ligne `lecture`.
            return new TypeDeRoute('L', false, 0, 0, ecrit);
        }
        if (reference && REFERENCE.matcher(ecrit).matches()) {
            // une clé, sur une route qui écrit ; la table est contrôlée avec la ligne `ecriture`.
            return new TypeDeRoute('R', false, 0, 0, ecrit);
        }
        Matcher m = BORNES.matcher(ecrit);
        if (!m.matches()) {
            throw ligne(k + 1, "type inconnu (" + court(ecrit) + ") : Int, Int<a..b>, Bool, Text ou Text<a..b>"
                    + (reference ? ", ou Ref<Table> (une route qui ecrit)" : parametre ? ""
                    : ", ou List<Table> en resultat"));
        }
        long min;
        long max;
        try {
            min = Long.parseLong(m.group(2));
            max = Long.parseLong(m.group(3));
        } catch (NumberFormatException e) {
            throw ligne(k + 1, "bornes hors des 64 bits (" + court(ecrit) + ")");
        }
        boolean texte = m.group(1).equals("Text");
        if (!ecrit.equals(m.group(1) + "<" + min + ".." + max + ">") || min > max || (texte && min < 0)) {
            throw ligne(k + 1, "bornes mal ecrites (" + court(ecrit) + ")");
        }
        return new TypeDeRoute(texte ? 'T' : 'I', true, min, max, ecrit);
    }

    static void verifierLeManifeste(Manifeste m) throws Refuse {
        Map<String, Requete> requetes = new LinkedHashMap<>();
        Set<String> tables = new HashSet<>();
        for (Requete q : m.requetes()) {
            if (requetes.put(q.nom(), q) != null || !tables.add(q.table().toLowerCase(Locale.ROOT))) {
                throw new Refuse("manifeste.txt : requete en double : " + texte(q.nom()));
            }
        }
        if (requetes.size() > TABLES_LUES) {
            throw new Refuse("manifeste.txt : " + requetes.size() + " tables lues, plus que le plafond de l'hote ("
                    + TABLES_LUES + ")");
        }
        // les écritures, par nom d'import ; une table n'a qu'une route qui crée, une qui modifie, une qui supprime (X001).
        Map<String, EcritureDeRoute> ecrituresParImport = new LinkedHashMap<>();
        for (EcritureDeRoute e : m.ecritures().values()) {
            if (ecrituresParImport.put(e.nom(), e) != null) {
                throw new Refuse("manifeste.txt : deux lignes ecriture de l'import " + texte(e.nom()) + " : le compilateur"
                        + " n'ecrit qu'une route qui cree, une qui modifie et une qui supprime, par table (X001)");
            }
        }
        if (requetes.size() + ecrituresParImport.size() > TABLES_LUES) {
            throw new Refuse("manifeste.txt : " + requetes.size() + " lecture(s) et " + ecrituresParImport.size()
                    + " ecriture(s), plus que le plafond de l'hote (" + TABLES_LUES + " imports de lecture et"
                    + " d'ecriture ensemble)");
        }
        Set<String> vus = new HashSet<>();
        List<String> lues = new ArrayList<>();
        List<String> ecrites = new ArrayList<>();
        Map<String, Page> pagesParImport = new LinkedHashMap<>();
        for (Page p : m.lesPages().values()) {
            pagesParImport.put(p.nom(), p);
        }
        List<String> paginees = new ArrayList<>();
        for (Entree i : m.imports()) {
            if (!vus.add(i.module() + "\t" + i.nom())) {
                throw new Refuse("manifeste.txt : import en double : " + i.ecrite());
            }
            boolean refuser = i.module().equals("hote") && i.nom().equals("refuser")
                    && i.signature().equals(SIGNATURE_DU_REFUS);
            boolean lecture = i.module().equals("hote") && requetes.containsKey(i.nom())
                    && i.signature().equals(SIGNATURE_D_UNE_LECTURE);
            EcritureDeRoute e = i.module().equals("hote") ? ecrituresParImport.get(i.nom()) : null;
            boolean ecriture = e != null && i.signature().equals(e.signature());
            boolean page = i.module().equals("hote") && pagesParImport.containsKey(i.nom())
                    && i.signature().equals(SIGNATURE_D_UNE_PAGE);
            if (page) {
                paginees.add(i.nom());
                continue;
            }
            if (!paginees.isEmpty()) {
                throw new Refuse("manifeste.txt incoherent : l'import " + texte(i.nom()) + " vient apres celui d'une page :"
                        + " le compilateur importe les pages en dernier");
            }
            if (!refuser && !lecture && !ecriture) {
                throw new Refuse("import inconnu de l'hote : " + i.ecrite() + " ; l'hote ne fournit que hote.refuser,"
                        + " de type (i32) -> (), la lecture d'une table dont le manifeste donne la requete,"
                        + " hote.<Table>.all, de type (i32, i32) -> (i32), et l'ecriture d'une table dont le manifeste"
                        + " donne la ligne ecriture, hote.<Table>.create, .update ou .delete, du type que donnent ses"
                        + " colonnes" + (e == null ? "" : " (ici " + e.signature().ecrite() + ")"));
            }
            if (lecture) {
                if (!ecrites.isEmpty()) {
                    throw new Refuse("manifeste.txt incoherent : l'import de lecture " + texte(i.nom()) + " vient apres un"
                            + " import d'ecriture : le compilateur importe les lectures d'abord");
                }
                lues.add(i.nom());
            }
            if (ecriture) {
                ecrites.add(i.nom());
            }
        }
        if (!lues.equals(new ArrayList<>(requetes.keySet()))) {
            throw new Refuse("manifeste.txt incoherent : les imports de lecture (" + texte(String.join(", ", lues))
                    + ") ne sont pas les requetes du manifeste, une par import, dans leur ordre ("
                    + texte(String.join(", ", requetes.keySet())) + ")");
        }
        if (!ecrites.equals(new ArrayList<>(ecrituresParImport.keySet()))) {
            throw new Refuse("manifeste.txt incoherent : les imports d'ecriture (" + texte(String.join(", ", ecrites))
                    + ") ne sont pas les lignes ecriture du manifeste, une par import, dans leur ordre ("
                    + texte(String.join(", ", ecrituresParImport.keySet())) + ")");
        }
        if (!paginees.equals(new ArrayList<>(pagesParImport.keySet()))) {
            throw new Refuse("manifeste.txt incoherent : les imports de page (" + texte(String.join(", ", paginees))
                    + ") ne sont pas les lignes page du manifeste, une par import, dans leur ordre ("
                    + texte(String.join(", ", pagesParImport.keySet())) + ")");
        }
        Map<String, Signature> fonctions = new LinkedHashMap<>();
        boolean memoire = false;
        vus.clear();
        for (Entree e : m.exports()) {
            if (!vus.add(e.nom())) {
                throw new Refuse("manifeste.txt : export en double : " + texte(e.nom()));
            }
            if (e.signature() == null) {
                if (!e.nom().equals("memoire")) {
                    throw new Refuse("export inconnu de l'hote : la memoire exportee sous le nom " + texte(e.nom())
                            + " ; l'hote ne connait que memoire");
                }
                if (m.pages() < 0) {
                    throw new Refuse("manifeste.txt : memoire exportee, mais `memoire aucune`");
                }
                memoire = true;
            } else {
                fonctions.put(e.nom(), e.signature());
            }
        }
        Set<String> servies = new LinkedHashSet<>();
        Set<String> parPages = new LinkedHashSet<>();
        for (Map.Entry<String, Signature> f : fonctions.entrySet()) {
            if (f.getKey().equals("reserver")) {
                if (!f.getValue().equals(SIGNATURE_DE_RESERVER)) {
                    throw new Refuse("reserver de type " + f.getValue().ecrite() + " : l'hote attend (i32) -> (i32)");
                }
                continue;
            }
            if (f.getKey().startsWith(PREFIXE_HTTP)) {
                // l'export HTTP d'une route qui ne lit pas la base, et d'elle seule.
                Route r = m.routes().get(f.getKey().substring(PREFIXE_HTTP.length()));
                if (r != null && seRendParPages(m, r)) {
                    // l'export HTTP d'une route `connected` qui lit une table, dans un module a badge.
                    if (!f.getValue().equals(SIGNATURE_HTTP)) {
                        throw new Refuse("l'export HTTP " + texte(f.getKey()) + " est de type " + f.getValue().ecrite()
                                + " ; l'hote attend (i32, i32) -> (i32, i32)");
                    }
                    parPages.add(r.nom());
                    continue;
                }
                if (r == null || r.resultat().tableDeLaListe() != null) {
                    throw new Refuse("export inconnu de l'hote : " + texte(f.getKey()) + " n'est l'export HTTP d'aucune"
                            + " route du manifeste qui ne lit pas la base");
                }
                if (r.ecrit()) {
                    // une route qui écrit n'est jamais servie en HTTP à cette étape (et elle est `connected`).
                    throw new Refuse("export refuse par l'hote : " + texte(f.getKey()) + " est l'export HTTP d'une route"
                            + " qui ecrit, que l'hote ne sert pas en HTTP (sans badge ni jeton)");
                }
                if (r.connecte()) {
                    // une route `connected` n'est servie qu'avec le badge ; le compilateur ne lui écrit pas d'export HTTP, l'hôte refuse
                    // celui qu'on lui donnerait.
                    throw new Refuse("export refuse par l'hote : " + texte(f.getKey()) + " est l'export HTTP d'une route"
                            + " `connected`, que l'hote ne sert pas sans badge");
                }
                if (!f.getValue().equals(SIGNATURE_HTTP)) {
                    throw new Refuse("l'export HTTP " + texte(f.getKey()) + " est de type " + f.getValue().ecrite()
                            + " ; l'hote attend (i32, i32) -> (i32, i32)");
                }
                servies.add(r.nom());
                continue;
            }
            Route r = m.routes().get(f.getKey());
            if (r == null) {
                throw new Refuse("export inconnu de l'hote : " + texte(f.getKey()) + " (fonction " + f.getValue().ecrite()
                        + ") n'est ni une route du manifeste, ni reserver");
            }
            // l'export d'une route qui écrit est sa porte JSON, qui lit le corps puis appelle la route.
            Signature attendue = r.ecrit() ? SIGNATURE_D_UNE_PORTE : r.signature();
            if (!attendue.equals(f.getValue())) {
                throw new Refuse("manifeste.txt incoherent : la route " + r.ecrite() + " demande un export de type "
                        + attendue.ecrite() + (r.ecrit() ? " (sa porte JSON)" : "") + ", le manifeste l'exporte de type "
                        + f.getValue().ecrite());
            }
        }
        boolean recoit = false;
        boolean rend = false;
        for (Route r : m.routes().values()) {
            if (!fonctions.containsKey(r.nom())) {
                throw new Refuse("manifeste.txt incoherent : la route " + texte(r.nom()) + " n'est pas exportee");
            }
            for (Parametre p : r.parametres()) {
                recoit |= p.type().genre() == 'T';
            }
            rend |= r.resultat().genre() == 'T';
        }
        if (recoit && (!fonctions.containsKey("reserver") || !memoire)) {
            throw new Refuse("manifeste.txt incoherent : une route recoit un texte, reserver et memoire doivent etre"
                    + " exportes");
        }
        if ((rend || fonctions.containsKey("reserver")) && !memoire) {
            throw new Refuse("manifeste.txt incoherent : une route rend un texte, ou reserver est exportee, et la memoire"
                    + " ne l'est pas");
        }
        if (!servies.isEmpty()) {
            // Toutes ou aucune : le compilateur écrit l'export HTTP de chaque route qui ne lit pas la base et n'est pas
            // `connected` (--http).
            for (Route r : m.routes().values()) {
                if (r.resultat().tableDeLaListe() == null && !r.connecte() && !servies.contains(r.nom())) {
                    throw new Refuse("manifeste.txt incoherent : la route " + texte(r.nom()) + " ne lit pas la base et"
                            + " n'a pas d'export HTTP, alors que d'autres en ont un");
                }
            }
            if (!fonctions.containsKey("reserver") || !memoire || !m.imports().stream().anyMatch(i -> i.nom()
                    .equals("refuser"))) {
                throw new Refuse("manifeste.txt incoherent : un module servi en HTTP exporte reserver et la memoire, et"
                        + " importe hote.refuser");
            }
        }
        verifierLesLectures(m, requetes, memoire);
        verifierLesPages(m, parPages, fonctions.containsKey("reserver"), memoire);
        verifierLesFiltres(m);
        verifierLesEcritures(m, fonctions, memoire);
    }

    /**
     * vrai si cette route peut rendre ses lignes page par page : elle lit une table (`connected` ou non), le module a
     * un badge, et la table n'est pas celle des comptes (les adresses, et les champs d'autorité, qui sont tous dans
     * cette table, ne sortent jamais en liste, quoi que dise le manifeste).
     */
    private static boolean seRendParPages(Manifeste m, Route r) {
        String table = r.resultat().tableDeLaListe();
        return table != null && m.badge() != null && !table.equals(m.badge().table());
    }

    /**
     * les lignes `page`, entre elles et avec les routes. Toutes ou aucune : si le module rend des pages, chaque route
     * qui le peut (seRendParPages) a son export HTTP, chaque table qu'elles lisent a sa ligne `page`, et il n'y a pas
     * d'autre ligne ; `hote.refuser` est importé, `reserver` et la mémoire sont exportés, et la mémoire tient la
     * requête, la zone des lignes et le JSON le plus long.
     */
    private static void verifierLesPages(Manifeste m, Set<String> parPages, boolean reserver, boolean memoire)
            throws Refuse {
        if (parPages.isEmpty() && m.lesPages().isEmpty()) {
            return;
        }
        Set<String> tables = new LinkedHashSet<>();
        for (Route r : m.routes().values()) {
            if (seRendParPages(m, r)) {
                if (!parPages.contains(r.nom())) {
                    if (!r.connecte()) {
                        // sans `connected`, le compilateur n'écrit l'export que si la table se lit par `always`.
                        continue;
                    }
                    throw new Refuse("manifeste.txt incoherent : la route " + texte(r.nom()) + " lit une table et n'a pas"
                            + " d'export HTTP, alors que le module rend des pages");
                }
                tables.add(r.resultat().tableDeLaListe());
                Page p = m.lesPages().get(r.resultat().tableDeLaListe());
                if (!r.connecte() && p != null && p.premiere().sql().contains(" WHERE ")) {
                    // une première page sans condition est celle d'une règle qui ne cache rien (`always`).
                    throw new Refuse("manifeste.txt incoherent : la route " + texte(r.nom()) + " se lit sans compte, et la"
                            + " page de " + p.table() + " depend de l'utilisateur ou de la ligne");
                }
            }
        }
        if (!tables.equals(m.lesPages().keySet())) {
            throw new Refuse("manifeste.txt incoherent : les lignes page (" + texte(String.join(", ",
                    m.lesPages().keySet())) + ") ne sont pas celles des tables rendues page par page ("
                    + texte(String.join(", ", tables)) + ")");
        }
        if (!reserver || !memoire || !m.imports().stream().anyMatch(i -> i.nom().equals("refuser"))) {
            throw new Refuse("manifeste.txt incoherent : un module qui rend des pages exporte reserver et la memoire, et"
                    + " importe hote.refuser");
        }
        for (Page p : m.lesPages().values()) {
            long octets = OCTETS_D_UNE_REQUETE + p.octetsDeLaZone() + p.octetsDuJson();
            if (octets > (long) m.pages() * PAGE) {
                throw new Refuse("manifeste.txt incoherent : la memoire de " + m.pages() + " page(s) ne tient pas une page"
                        + " de " + p.table() + " (" + octets + " octets au plus)");
            }
        }
    }

    /**
     * les filtres et les chemins : les lignes `filtre` sont dans l'ordre des routes, dans un module à badge ; une
     * route GET dont le chemin a un paramètre en a une ; aucune adresse n'atteint une telle route et une autre.
     */
    private static void verifierLesFiltres(Manifeste m) throws Refuse {
        List<String> ordre = new ArrayList<>();
        for (Route r : m.routes().values()) {
            if (m.filtres().containsKey(r.nom())) {
                ordre.add(r.nom());
            } else if (r.parametreDeChemin() != null && !r.ecrit()) {
                throw new Refuse("manifeste.txt incoherent : le chemin de la route " + r.ecrite() + " a un parametre, sans ligne"
                        + " filtre");
            }
            if (r.parametreDeChemin() == null || r.ecrit()) {
                continue;
            }
            for (Route x : m.routes().values()) {
                if (x != r && x.memesAdresses(r)) {
                    throw new Refuse("manifeste.txt incoherent : les routes " + texte(r.nom()) + " et " + texte(x.nom())
                            + " reconnaissent la meme adresse");
                }
            }
        }
        if (!ordre.equals(new ArrayList<>(m.filtres().keySet())) || !ordre.isEmpty() && m.badge() == null) {
            throw new Refuse("manifeste.txt incoherent : les lignes filtre ne sont pas dans l'ordre des routes, ou le module n'a pas"
                    + " de badge");
        }
    }

    /**
     * les lignes `ecriture`, entre elles et avec les routes. Chaque route `POST` a sa ligne, d'un import
     * `<Table>.create`, chaque route `PATCH` la sienne, d'un import `<Table>.update` (son chemin nomme un paramètre
     * `Ref<Table>`, la clé que l'hôte lie), chaque route `DELETE` la sienne, d'un import `<Table>.delete`, dans
     * l'ordre des routes, et il n'y en a pas d'autre ; la route est `connecte` (S015 : jamais d'écriture sans
     * utilisateur) ; elle rend `Ref<Table>` de la table qu'elle écrit ; une suppression reçoit un seul paramètre,
     * `Ref<Table>` de cette table ; le plafond du corps est celui que l'hôte refait depuis les paramètres de la route
     * (octetsDuCorps). Si une route écrit : `hote.refuser` est importé (le module refuse un corps fautif), `reserver`
     * et la mémoire sont exportés (le corps y est placé), la mémoire tient le plus grand corps, le rôle et l'empreinte
     * du schéma sont donnés.
     */
    private static void verifierLesEcritures(Manifeste m, Map<String, Signature> fonctions, boolean memoire)
            throws Refuse {
        List<String> ordre = new ArrayList<>();
        long plusGrand = 0;
        for (Route r : m.routes().values()) {
            if (!r.ecrit()) {
                continue;
            }
            EcritureDeRoute e = m.ecritures().get(r.nom());
            if (e == null) {
                throw new Refuse("manifeste.txt incoherent : la route " + r.ecrite() + " ecrit (POST, PATCH ou DELETE), sans"
                        + " ligne ecriture");
            }
            if (e.creation() != r.nom().startsWith("POST /") || e.modification() != r.nom().startsWith("PATCH /")) {
                throw new Refuse("manifeste.txt incoherent : la route " + texte(r.nom()) + " a l'ecriture " + texte(e.nom())
                        + " : le compilateur ecrit une creation (create) pour POST, une modification (update) pour PATCH, une"
                        + " suppression (delete) pour DELETE");
            }
            if (!r.connecte()) {
                throw new Refuse("manifeste.txt incoherent : la route " + texte(r.nom()) + " ecrit et n'est pas"
                        + " `connected` : le compilateur ne l'ecrit pas (S015), l'hote n'ecrit jamais sans utilisateur");
            }
            if (!e.table().equals(r.resultat().tableDeLaReference())) {
                throw new Refuse("manifeste.txt incoherent : la route " + r.ecrite() + " ecrit la table " + e.table()
                        + " : une route qui ecrit rend Ref<" + e.table() + ">, la cle de la ligne ecrite");
            }
            if (e.modification() && (r.parametreDeChemin() == null || r.parametres().stream().noneMatch(p ->
                    p.nom().equals(r.parametreDeChemin()) && e.table().equals(p.type().tableDeLaReference())))) {
                throw new Refuse("manifeste.txt incoherent : la route " + r.ecrite() + " modifie dans " + e.table()
                        + " : son chemin finit par la cle de la ligne, un de ses parametres, Ref<" + e.table() + ">");
            }
            if (!e.recoitUnCorps() && (r.parametres().size() != 1
                    || !e.table().equals(r.parametres().get(0).type().tableDeLaReference()))) {
                throw new Refuse("manifeste.txt incoherent : la route " + r.ecrite() + " supprime dans " + e.table()
                        + " : le compilateur ne lui donne qu'un parametre, Ref<" + e.table() + ">, la cle a supprimer");
            }
            if (r.parametreDeChemin() != null) {
                // le chemin nomme le paramètre qu'il donne ; une adresse n'atteint qu'une route.
                if (!e.modification() && !r.parametreDeChemin().equals(r.parametres().get(0).nom())) {
                    throw new Refuse("manifeste.txt incoherent : le chemin de la route " + r.ecrite() + " ne nomme pas son"
                            + " parametre");
                }
                for (Route x : m.routes().values()) {
                    if (x != r && x.nom().startsWith(r.prefixe())
                            && x.nom().indexOf('/', r.prefixe().length()) < 0) {
                        throw new Refuse("manifeste.txt incoherent : les routes " + texte(r.nom()) + " et "
                                + texte(x.nom()) + " reconnaissent la meme adresse");
                    }
                }
            }
            if (e.recoitUnCorps()) {
                // Le compilateur fait donner chaque colonne par un paramètre dont le type tient dans le sien (bornes comprises) ; un
                // paramètre peut en donner plusieurs, ou aucune (le corps le porte quand même) : chaque colonne doit donc en avoir un.
                for (Colonne c : e.donnees()) {
                    if (r.parametres().stream().noneMatch(p -> !p.nom().equals(r.parametreDeChemin())
                            && tientDans(p.type(), c.type()))) {
                        throw new Refuse("manifeste.txt incoherent : la colonne " + c.nom() + " (" + c.type().ecrit()
                                + ") de l'ecriture " + texte(e.nom()) + " n'a aucun parametre de la route " + r.ecrite()
                                + " dont le type tienne dans le sien : le compilateur la fait donner par l'un d'eux");
                    }
                }
            }
            long octets = octetsDuCorps(r);
            if (octets != e.octets()) {
                throw new Refuse("manifeste.txt incoherent : le plafond du corps de " + texte(r.nom()) + " est de "
                        + e.octets() + " octets, ses parametres en donnent " + (octets == Long.MAX_VALUE ? "plus que 64"
                        + " bits" : octets) + " (l'hote le refait)");
            }
            plusGrand = Math.max(plusGrand, octets);
            ordre.add(r.nom());
        }
        if (!new ArrayList<>(m.ecritures().keySet()).equals(ordre)) {
            throw new Refuse("manifeste.txt incoherent : les lignes ecriture (" + texte(String.join(", ",
                    m.ecritures().keySet())) + ") ne sont pas celles des routes qui ecrivent, dans leur ordre ("
                    + texte(String.join(", ", ordre)) + ")");
        }
        if (ordre.isEmpty()) {
            return;
        }
        if (!m.imports().stream().anyMatch(i -> i.nom().equals("refuser"))) {
            throw new Refuse("manifeste.txt incoherent : une route ecrit, et le module n'importe pas hote.refuser (sa"
                    + " porte JSON refuse un corps fautif)");
        }
        if (!fonctions.containsKey("reserver") || !memoire) {
            throw new Refuse("manifeste.txt incoherent : une route ecrit, reserver et memoire doivent etre exportes (le"
                    + " corps JSON y est place)");
        }
        if (plusGrand > (long) m.pages() * PAGE) {
            throw new Refuse("manifeste.txt incoherent : la memoire de " + m.pages() + " page(s) ne tient pas le corps"
                    + " JSON d'une route qui ecrit (" + plusGrand + " octets au plus)");
        }
        if (m.role() == null) {
            throw new Refuse("manifeste.txt incoherent : des routes ecrivent, sans la ligne role (le role applicatif du"
                    + " schema)");
        }
        if (m.empreinteDuSchema() == null) {
            throw new Refuse("manifeste.txt incoherent : une route ecrit, et le manifeste ne donne pas l'empreinte de"
                    + " schema.sql");
        }
    }

    static boolean tientDans(TypeDeRoute p, TypeDeColonne c) {
        switch (c.genre()) {
            case 'I':
                return p.genre() == 'I' && (!c.borne() || p.borne() && p.min() >= c.min() && p.max() <= c.max());
            case 'B':
                return p.genre() == 'B';
            case 'T':
                return p.genre() == 'T' && p.borne() && c.borne() && c.ecrit().startsWith("Text<")
                        && p.min() >= c.min() && p.max() <= c.max();
            case 'U':
                return p.genre() == 'R' && c.ecrit().startsWith("Ref<") && c.ecrit().equals(p.ecrit());
            default:
                return false;
        }
    }

    /** Long.MAX_VALUE au-delà de 64 bits. */
    static long octetsDuCorps(Route r) {
        if (r.parametreDeChemin() != null && !r.nom().startsWith("PATCH /")) {
            return OCTETS_D_UN_UUID;
        }
        try {
            long o = 2 + ESPACES_D_UN_CORPS;
            for (Parametre p : r.parametres()) {
                if (p.nom().equals(r.parametreDeChemin())) {
                    continue;
                }
                char g = p.type().genre();
                long valeur = g == 'I' ? 20 : g == 'B' ? 5 : g == 'R' ? 38
                        : Math.addExact(2, Math.multiplyExact(6L, p.type().max()));
                o = Math.addExact(o, Math.addExact(p.nom().length() + 4L, valeur));
            }
            return o;
        } catch (ArithmeticException x) {
            return Long.MAX_VALUE;
        }
    }

    /** les lignes `requete`, `lecture` et `role`, entre elles et avec les routes (voir verifierLeManifeste). */
    private static void verifierLesLectures(Manifeste m, Map<String, Requete> requetes, boolean memoire) throws Refuse {
        Set<String> employees = new HashSet<>();
        List<String> ordre = new ArrayList<>();
        for (Route r : m.routes().values()) {
            String table = r.resultat().tableDeLaListe();
            LectureDeRoute l = m.lectures().get(r.nom());
            if (table == null) {
                if (l != null) {
                    throw new Refuse("manifeste.txt incoherent : la route " + r.ecrite() + " a une ligne lecture, et elle"
                            + " ne rend pas les lignes d'une table");
                }
                continue;
            }
            if (l == null) {
                throw new Refuse("manifeste.txt incoherent : la route " + r.ecrite() + " rend des lignes, sans ligne"
                        + " lecture");
            }
            Requete q = requetes.get(l.requete());
            if (q == null) {
                throw new Refuse("manifeste.txt incoherent : la lecture de " + texte(r.nom()) + " nomme la requete "
                        + texte(l.requete()) + ", absente du manifeste");
            }
            if (!q.table().equals(table)) {
                throw new Refuse("manifeste.txt incoherent : la route " + r.ecrite() + " rend des lignes de " + table
                        + ", sa lecture est celle de " + q.table());
            }
            if (l.connecte() != r.connecte()) {
                // la ligne route et la ligne lecture disent la même chose de `connected`.
                throw new Refuse("manifeste.txt incoherent : la route " + texte(r.nom()) + " est "
                        + (r.connecte() ? "connecte" : "anonyme") + " sur sa ligne route, " + (l.connecte() ? "connecte"
                        : "anonyme") + " sur sa ligne lecture");
            }
            if (!r.parametres().isEmpty() && !m.filtres().containsKey(r.nom())) {
                throw new Refuse("manifeste.txt incoherent : la route " + r.ecrite() + " lit une table et recoit des"
                        + " parametres sans ligne filtre : le compilateur ne l'ecrit pas");
            }
            employees.add(q.nom());
            ordre.add(r.nom());
        }
        if (!new ArrayList<>(m.lectures().keySet()).equals(ordre)) {
            throw new Refuse("manifeste.txt incoherent : les lignes lecture (" + texte(String.join(", ",
                    m.lectures().keySet())) + ") ne sont pas celles des routes qui lisent, dans leur ordre ("
                    + texte(String.join(", ", ordre)) + ")");
        }
        for (Requete q : requetes.values()) {
            if (!employees.contains(q.nom())) {
                throw new Refuse("manifeste.txt incoherent : la requete " + q.nom() + " n'est lue par aucune route");
            }
        }
        if (m.badge() != null && m.empreinteDuSchema() == null) {
            // le badge lit et écrit la base ; l'hôte en contrôle le schéma.
            throw new Refuse("manifeste.txt incoherent : une ligne badge, et le manifeste ne donne pas l'empreinte de"
                    + " schema.sql");
        }
        if (requetes.isEmpty()) {
            // Le rôle d'un module qui écrit sans lire : verifierLesEcritures ; celui d'un module qui a un badge : la ligne badge.
            if (m.role() != null && m.ecritures().isEmpty() && m.badge() == null) {
                throw new Refuse("manifeste.txt incoherent : une ligne role, et aucune route ne lit une table ni n'y"
                        + " ecrit");
            }
            return;
        }
        if (m.role() == null) {
            throw new Refuse("manifeste.txt incoherent : des routes lisent une table, sans la ligne role (le role"
                    + " applicatif du schema)");
        }
        if (!memoire) {
            throw new Refuse("manifeste.txt incoherent : une route lit une table, et la memoire n'est pas exportee");
        }
        if (m.empreinteDuSchema() == null) {
            throw new Refuse("manifeste.txt incoherent : une route lit une table, et le manifeste ne donne pas l'empreinte"
                    + " de schema.sql");
        }
        for (Requete q : requetes.values()) {
            if (q.octetsMax() > (long) m.pages() * PAGE) {
                throw new Refuse("manifeste.txt incoherent : la memoire de " + m.pages() + " page(s) ne tient pas les"
                        + " lignes de " + q.nom() + " (" + q.octetsMax() + " octets au plus)");
            }
        }
    }

    // ------------------------------------------------------------------ le chargement

    private final WasmModule lu;
    private final Map<String, Route> routes;
    private final int pages;
    private final boolean refus;
    private final long tempsMax;
    /** le plafond d'instructions d'un appel, plafondDInstructions(tempsMax) (sauf chargerPourLesEssais). */
    private final long instructionsMax;
    /** les requêtes du manifeste, par nom d'import ; les routes qui lisent ; le rôle applicatif (ou null). */
    private final Map<String, Requete> requetes;
    private final Map<String, LectureDeRoute> lectures;
    /** les pages du manifeste, par nom de table. */
    private final Map<String, Page> lesPages;
    /** les routes qui filtrent leur lecture, par nom de route. */
    private final Map<String, Filtre> filtres;
    /** les routes qui écrivent, par nom de route (lignes `ecriture`). */
    private final Map<String, EcritureDeRoute> ecritures;
    private final String role;
    /**
     * Ce que schema.sql attend de la base (ses tables, leurs politiques), lu au chargement (Base.attendu) ; null si le
     * module n'a pas de schéma, ou si le fichier n'a pas la forme que le compilateur écrit : brancher refuse alors.
     */
    private final Base.Attendu attendu;
    /** Chacun a sa voie : son fil (executer), son instance et sa connexion à la base. */
    static final int APPELS = 8;
    /** Les lecteurs du serveur (Serveur.LECTEURS) ; ici, parce que le tas nécessaire les compte et que Hote se compile seul. */
    static final int LECTEURS = 32;

    /** Une voie : ce qu'un seul appel à la fois emploie. Sa base est null si aucune n'est branchée. */
    private static final class Voie {
        volatile Base base;
        /** l'écriture sans réponse de CETTE connexion ; lue et écrite par qui tient la voie, et par Voies.prendre. */
        volatile Doute doute;
        /** combien de fois la question de ce doute a perdu sa connexion ; à qui tient la voie. */
        int questions;
        long fin;
        /** Le temps du fil de cet appel, en ms : tout le temps maximal, ou ce qu'une réouverture en a laissé. */
        long temps;
        /** L'heure (nanoTime) de la dernière reconnexion manquée, 0 sinon : seulement pour choisir une autre voie d'abord. */
        volatile long echec;
        boolean libre = true;
    }

    /**
     * Les voies : qui en demande une attend qu'il y en ait une de libre, dans l'ordre d'arrivée. Parmi les libres : une dont
     * une écriture attend sa réponse d'abord (sa question se pose à la reconnexion), puis la première qui marche, puis une
     * perdue ; une voie dont la reconnexion vient d'échouer passe en dernier. Une panne d'une connexion ne prend donc pas
     * les appels que les autres peuvent servir.
     */
    private static final class Voies {
        private static final long REPIT = 1_000_000_000L;
        final List<Voie> toutes;
        private final java.util.concurrent.Semaphore places;

        Voies(int n) {
            List<Voie> l = new ArrayList<>();
            for (int k = 0; k < n; k++) {
                l.add(new Voie());
            }
            toutes = List.copyOf(l);
            places = new java.util.concurrent.Semaphore(n, true);
        }

        Voie premiere() {
            return toutes.get(0);
        }

        /** Une voie, ou null si l'échéance de la requête passe avant qu'une se libère. */
        Voie prendre() {
            if (!Attentes.prendre(places)) {
                return null;
            }
            synchronized (this) {
                Voie choisie = null;
                int rang = Integer.MAX_VALUE;
                for (Voie v : toutes) {
                    int x = !v.libre ? Integer.MAX_VALUE : rang(v);
                    if (x < rang) {
                        choisie = v;
                        rang = x;
                    }
                }
                choisie.libre = false;
                return choisie;
            }
        }

        private static int rang(Voie v) {
            if (v.echec != 0 && System.nanoTime() - v.echec < REPIT) {
                return 3;
            }
            return v.doute != null ? 0 : v.base == null || !v.base.perdue() ? 1 : 2;
        }

        void rendre(Voie v) {
            synchronized (this) {
                v.libre = true;
            }
            places.release();
        }
    }

    /** Remplacées pendant le démarrage seulement (brancher, ouvrirLaBase, reserverLaBase) : aucun appel ne court alors. */
    private volatile Voies voies = new Voies(APPELS);
    private volatile Base.Configuration configuration;
    /** Les empreintes des politiques au premier démarrage de la base ouverte par l'hôte : la référence des reconnexions. */
    private volatile Map<String, String> empreintesDuDemarrage;
    /** Pourquoi l'hôte ne se reconnecte plus (un écart, ou une reconnexion refusée), ou null. */
    private volatile String sansReconnexion;
    private final boolean manifesteParEmpreinte;
    private final boolean banc;

    /**
     * la ligne `badge` du manifeste (null au format 1), et ce que l'hôte en tire, tout null sans badge : la requête de
     * la recherche (la clé et l'empreinte d'une adresse, sur la connexion du badge), l'écriture d'un compte et celle
     * du réhachage (sur la connexion applicative, au nom de l'utilisateur), toutes trois faites par l'hôte depuis les
     * noms de la ligne `badge` (des identifiants du langage), comme celles du manifeste ; le magasin des sessions, les
     * empreintes, le limiteur ; la connexion du badge (ouvrirLeBadge).
     */
    private final Badge badge;
    private final Requete recherche;
    private final EcritureDeRoute compte;
    private final EcritureDeRoute rehachage;
    private volatile Sessions sessions;
    private final Empreintes empreintes;
    private volatile Limiteur limiteur;
    private volatile Appareils appareils;
    /** le quota de créations par utilisateur ; null sans badge. */
    private volatile Quota quota;
    /** celui des lectures, à part. */
    private volatile Quota quotaDesLectures;
    private volatile Base baseDuBadge;
    /** la connexion du badge sert une transaction à la fois, sous ce verrou ; jamais pendant un calcul. */
    private final java.util.concurrent.locks.ReentrantLock verrouDuBadge = new java.util.concurrent.locks.ReentrantLock(true);
    /** ce qu'il faut pour rouvrir la connexion du badge après une panne ; posés par ouvrirLeBadge. */
    private volatile Base.Configuration configurationDuBadge;
    private volatile Map<String, String> empreintesDuBadge;
    /** Pourquoi la connexion du badge ne se rouvre plus, ou null ; sous verrouDuBadge. */
    private String badgeSansReconnexion;
    /**
     *  les calculs d'une empreinte de mot de passe, deux à la fois, dans l'ordre d'arrivée, hors de tout verrou.
     */
    static final int CALCULS = 2;
    private final java.util.concurrent.Semaphore calculs = new java.util.concurrent.Semaphore(CALCULS, true);

    /** Le résultat du calcul, ou null si l'échéance de la requête passe avant son tour. */
    private <T> T calculer(java.util.function.Supplier<T> calcul) {
        if (!Attentes.prendre(calculs)) {
            return null;
        }
        try {
            return calcul.get();
        } finally {
            calculs.release();
        }
    }
    /** BD72 : les instances du module faites depuis le chargement (un nombre, aucune valeur). */
    private final java.util.concurrent.atomic.AtomicLong instanciations = new java.util.concurrent.atomic.AtomicLong();

    /**
     * Mesuré (Java 25, base jetable, jusqu'à 32 clients et des pages pleines) : à 20 Mio de marge environ, la JVM ne
     * fait plus que ramasser et les appels dépassent leur temps ; de 34 à 66 Mio, quelques 500 encore ; et cela avec
     * 62 comme avec 123 Mio d'instances : la marge ne suit pas la mémoire du module.
     */
    static final long MARGE_DU_TAS = 96L * 1024 * 1024;
    /** Le tas que garde un module chargé (les structures d'Endive), par octet de module.wasm : de 42 à 52 mesurés. */
    static final long TAS_PAR_OCTET_DU_MODULE = 64;
    private static final long MIO = 1024L * 1024;
    private final long octetsDuModule;

    static final int CORPS_A_LA_FOIS = LECTEURS + APPELS;

    /** Le plus grand corps que le serveur lit pour ce module, en octets : une création, une modification ou une connexion ; sinon 0. */
    long plusGrandCorps() {
        long n = badge == null ? 0 : octetsDeLaConnexion();
        for (EcritureDeRoute e : ecritures.values()) {
            n = Math.max(n, e.recoitUnCorps() ? e.octets() : 0);
        }
        return n;
    }

    /**
     * le tas qu'il faut pour servir ce module, en Mio, arrondi au-dessus. Les corps au plus grand, tous à la fois :
     * lire par morceaux ne changerait pas cette borne (un client peut tout envoyer), et compter vaut mieux que limiter :
     * aucune création n'attend.
     */
    long tasNecessaire() {
        long instances = (long) APPELS * Math.max(pages, 0) * PAGE;
        long corps = plusGrandCorps() + 16;
        long tenu = corps < MIO / 2 ? corps : (corps + MIO - 1) / MIO * MIO;
        return (instances + CORPS_A_LA_FOIS * tenu + TAS_PAR_OCTET_DU_MODULE * octetsDuModule + MARGE_DU_TAS + MIO - 1) / MIO;
    }

    /**
     * null si ce tas (Runtime.maxMemory, en octets) suffit à APPELS appels à la fois ; sinon la phrase du refus.
     * L'option conseillée vaut le besoin et demi, arrondi au-dessus à 64 Mio : certains ramasse-miettes rendent moins
     * que `-Xmx`.
     */
    String refusDuTas(long tasMax) {
        long faut = tasNecessaire();
        if (tasMax >= faut * MIO) {
            return null;
        }
        return "le tas de la machine Java est trop petit pour " + APPELS + " appels a la fois : il faut " + faut + " Mio ("
                + APPELS + " fois la memoire du module, " + Math.max(pages, 0) * (PAGE / 1024) + " Kio, plus "
                + (plusGrandCorps() == 0 ? "" : CORPS_A_LA_FOIS + " corps de requete de " + (plusGrandCorps() + 1023) / 1024 + " Kio, ")
                + "le module charge et une marge de " + MARGE_DU_TAS / MIO + " Mio), " + tasMax / MIO + " Mio au plus sont disponibles ; relancer java avec"
                + " l'option -Xmx" + (faut * 3 / 2 + 63) / 64 * 64 + "m";
    }

    private Hote(WasmModule lu, Manifeste m, long octetsDuModule, long tempsMax, long instructionsMax, Base.Attendu attendu,
            boolean manifesteParEmpreinte, boolean banc) {
        this.octetsDuModule = octetsDuModule;
        this.manifesteParEmpreinte = manifesteParEmpreinte;
        this.banc = banc;
        this.badge = m.badge();
        if (badge == null) {
            this.recherche = null;
            this.compte = null;
            this.rehachage = null;
            this.sessions = null;
            this.empreintes = null;
            this.limiteur = null;
            this.appareils = null;
            this.quota = null;
            this.quotaDesLectures = null;
        } else {
            Colonne cle = new Colonne(badge.cle(), new TypeDeColonne('U', false, 0, 0, "Id"));
            Colonne adresse = new Colonne(badge.login(), new TypeDeColonne('T', true, 3, 254, "Email"));
            Colonne secret = new Colonne(badge.secret(), new TypeDeColonne('T', true, 1, Empreintes.LONGUEUR_MAX,
                    "Text<1.." + Empreintes.LONGUEUR_MAX + ">"));
            List<Colonne> lues = List.of(cle, secret);
            this.recherche = new Requete(badge.table() + ".badge", badge.table(), 1, 0, lues,
                    requeteDeLecture(badge.table(), lues));
            List<Colonne> ecrites = List.of(cle, adresse, secret);
            this.compte = new EcritureDeRoute(ROUTE_DU_COMPTE, badge.table() + ".create", badge.table(), true, ecrites,
                    List.of(), 0, requeteDEcriture(badge.table(), true, ecrites));
            List<Colonne> refaites = List.of(secret, cle, secret);
            this.rehachage = new EcritureDeRoute(ROUTE_DU_REHACHAGE, badge.table() + ".rehash", badge.table(), true,
                    refaites, List.of(), 0, requeteDuRehachage(badge.table(), refaites));
            // l'heure murale ET un compteur monotone ; une session ne vit que si les deux le disent.
            this.sessions = new Sessions(java.time.Clock.systemUTC(), () -> System.nanoTime() / 1_000_000L,
                    java.time.Duration.ofMillis(badge.session()), java.time.Duration.ofMillis(badge.inactivite()),
                    Sessions.PAR_UTILISATEUR, Sessions.EN_TOUT);
            this.empreintes = new Empreintes(Empreintes.ITERATIONS, badge.min(), badge.max());
            this.limiteur = new Limiteur(() -> System.nanoTime() / 1_000_000L, badge.essais(), ESSAIS_EN_TOUT,
                    badge.fenetre());
            this.appareils = new Appareils(java.time.Clock.systemUTC(), () -> System.nanoTime() / 1_000_000L);
            this.quota = new Quota(() -> System.nanoTime() / 1_000_000L, CREATIONS_PAR_HEURE, FENETRE_DU_QUOTA);
            this.quotaDesLectures = new Quota(() -> System.nanoTime() / 1_000_000L, LECTURES_PAR_HEURE, FENETRE_DU_QUOTA);
        }
        this.lu = lu;
        this.routes = Collections.unmodifiableMap(new LinkedHashMap<>(m.routes()));
        this.pages = m.pages();
        boolean r = false;
        for (Entree i : m.imports()) {
            r |= i.nom().equals("refuser");
        }
        this.refus = r;
        this.tempsMax = tempsMax;
        this.instructionsMax = instructionsMax;
        Map<String, Requete> q = new LinkedHashMap<>();
        for (Requete x : m.requetes()) {
            q.put(x.nom(), x);
        }
        this.requetes = Collections.unmodifiableMap(q);
        this.lectures = Collections.unmodifiableMap(new LinkedHashMap<>(m.lectures()));
        this.lesPages = Collections.unmodifiableMap(new LinkedHashMap<>(m.lesPages()));
        this.filtres = Collections.unmodifiableMap(new LinkedHashMap<>(m.filtres()));
        this.ecritures = Collections.unmodifiableMap(new LinkedHashMap<>(m.ecritures()));
        this.role = m.role();
        this.attendu = attendu;
        Set<String> s = new LinkedHashSet<>();
        for (Entree e : m.exports()) {
            if (e.signature() != null && e.nom().startsWith(PREFIXE_HTTP)) {
                s.add(e.nom().substring(PREFIXE_HTTP.length()));
            }
        }
        this.servies = Collections.unmodifiableSet(s);
        Map<String, String> p = new LinkedHashMap<>();
        Map<String, String[]> g = new LinkedHashMap<>();
        for (Route x : m.routes().values()) {
            if (x.prefixe() != null && x.ecrit()) {
                p.put(x.prefixe(), x.nom());
            } else if (x.prefixe() != null) {
                g.put(x.nom(), new String[] {x.prefixe(), x.suffixe()});
            }
        }
        this.motifs = Collections.unmodifiableMap(p);
        this.motifsFiltres = Collections.unmodifiableMap(g);
        this.empreinteDuSchema = m.empreinteDuSchema();
    }

    /** les routes dont le chemin finit par un paramètre : leur préfixe (Route.prefixe) vers leur nom. */
    private final Map<String, String> motifs;
    /** les routes GET dont le chemin a un paramètre (MAX_LECTURES_FILTREES au plus) : ce qui l'entoure. */
    private final Map<String, String[]> motifsFiltres;
    /**
     *  L'empreinte de schema.sql que donne le manifeste, ou null (la commande `regles` relit le fichier par elle).
     */
    private final String empreinteDuSchema;

    /** les routes qui ont un export HTTP (vérifiées par verifierLeManifeste), dans l'ordre du manifeste. */
    private final Set<String> servies;

    static final long TEMPS_DU_CHARGEMENT = 10_000;

    /**
     * Charge le dossier écrit par le compilateur, ou le refuse : voir la description de la classe. Tout le chargement
     * se joue sur un fil à part, à la pile fixe, sous TEMPS_DU_CHARGEMENT ; tout ce qu'il lève devient un Refuse, et
     * une erreur de la JVM (pile épuisée comprise) rend l'hôte malade pour tout le processus.
     */
    public static Hote charger(Path dossier, Options options) throws Refuse {
        return chargerAvec(dossier, options, false);
    }

    /**
     * Un hôte chargé par charger, celui du serveur HTTP et de la ligne de commande, les refuse (HORS_DU_BANC, EC57 et
     * Y35 dans EssaisHote, W46 sur la base) ; ni le serveur ni la ligne de commande n'appellent chargerPourLeBanc ni
     * chargerPourLesEssais, lu dans leur source par EC58.
     */
    static Hote chargerPourLeBanc(Path dossier, Options options) throws Refuse {
        return chargerAvec(dossier, options, true);
    }

    private static Hote chargerAvec(Path dossier, Options options, boolean banc) throws Refuse {
        String m = raisonDuMalade();
        if (m != null) {
            throw new Refuse(m);
        }
        if (dossier == null || options == null) {
            throw new Refuse("dossier ou options absents (null) : rien n'est charge");
        }
        long plafond = plafondDInstructions(options.tempsMax());
        return chargerSous(() -> chargerIci(dossier, options, plafond, banc), TEMPS_DU_CHARGEMENT, FIL);
    }

    /**
     * Pour les essais seulement (EssaisHote, lignes CI) : charge comme chargerPourLeBanc, avec ce plafond d'instructions
     * au lieu de celui qui suit le temps maximal, pour jouer le compte sans attendre le temps maximal. Ni la ligne de
     * commande, ni le serveur HTTP ne l'appellent.
     */
    static Hote chargerPourLesEssais(Path dossier, Options options, long instructionsMax) throws Refuse {
        if (estMalade() || dossier == null || options == null || instructionsMax < 1) {
            throw new Refuse("chargement d'essai refuse : hote malade, argument absent, ou plafond d'instructions < 1");
        }
        return chargerSous(() -> chargerIci(dossier, options, instructionsMax, true), TEMPS_DU_CHARGEMENT, FIL);
    }

    boolean chargePourLeBanc() {
        return banc;
    }

    static final String HORS_DU_BANC = "entree d'essai a identite libre : cet hote n'a pas ete charge pour un banc"
            + " (Hote.charger, celui du serveur et de la ligne de commande) ; l'identite d'un appel ne se donne pas ici";

    /** le plafond d'instructions de chaque appel de cet hôte. */
    long instructionsMax() {
        return instructionsMax;
    }

    /** manifeste.txt a-t-il été comparé au chargement à une empreinte donnée hors du dossier du module ? */
    boolean manifesteParEmpreinte() {
        return manifesteParEmpreinte;
    }

    /** Le refus d'un chargement que l'erreur de la JVM empêche même d'écrire : alloué d'avance. */
    private static final Refuse REFUS_SANS_MEMOIRE = new Refuse("erreur de la JVM pendant le chargement, et la memoire"
            + " manque encore : rien n'est charge ; l'hote est malade et ne charge ni n'appelle plus rien");

    /** Joue un chargement sur son fil (surUnFil) ; rend l'hôte chargé, ou lève Refuse, rien d'autre. */
    static Hote chargerSous(Travail<Hote> travail, long tempsMax, Fabrique fabrique) throws Refuse {
        Sortie<Hote> s = surUnFil(travail, tempsMax, true, MALADE_JVM_CHARGEMENT, "hote-chargement", fabrique);
        try {
            if (s.pasDemarre() != null) {
                throw new Refuse("le fil du chargement n'a pas pu demarrer (" + simple(s.pasDemarre()) + ") : rien n'est"
                        + " charge" + (estMalade() ? " ; " + raisonDuMalade() : ""));
            }
            if (s.hoteInterrompu()) {
                throw new Refuse("l'hote a ete interrompu pendant le chargement : rien n'est charge ; " + raisonDuMalade());
            }
            if (s.tourneEncore()) {
                throw new Refuse("temps maximal du chargement (" + tempsMax + " ms) depasse, et son fil tourne encore "
                        + GRACE + " ms apres son interruption : rien n'est charge ; " + raisonDuMalade());
            }
            if (s.apresInterruption() >= 0) {
                throw new Refuse("temps maximal du chargement (" + tempsMax + " ms) depasse : chargement arrete, rien"
                        + " n'est charge");
            }
            Throwable e = s.leve();
            if (e instanceof Refuse r) {
                throw r;
            }
            if (e != null && estUneErreurDeLaJvm(e, true)) {
                throw new Refuse("erreur de la JVM pendant le chargement (" + nomDeLErreur(e) + ") : rien n'est charge ; "
                        + raisonDuMalade());
            }
            if (e != null) {
                throw new Refuse("erreur inattendue pendant le chargement (" + simple(e) + ") : rien n'est charge");
            }
            if (s.valeur() == null) {
                throw new Refuse("le chargement s'est arrete sans rendre d'hote : rien n'est charge");
            }
            return s.valeur();
        } catch (Error x) {
            rendreMalade(MALADE_JVM_CHARGEMENT, x);
            throw REFUS_SANS_MEMOIRE;
        }
    }

    /** Le nom de la première Error de la chaîne des causes (celle qui rend malade). */
    private static String nomDeLErreur(Throwable e) {
        int n = 0;
        for (Throwable t = e; t != null && n < 64; t = t.getCause()) {
            if (t instanceof Error) {
                return t.getClass().getSimpleName();
            }
            n++;
        }
        return e.getClass().getSimpleName();
    }

    /** Le chargement lui-même, sur le fil du chargement : voir la description de la classe. */
    private static Hote chargerIci(Path dossier, Options options, long instructionsMax, boolean banc) throws Refuse {
        verifierLeChemin(dossier, "le dossier du module");
        if (!Files.isDirectory(dossier, LinkOption.NOFOLLOW_LINKS)) {
            throw new Refuse("dossier du module absent : " + texte(String.valueOf(dossier.getFileName())));
        }
        byte[] texteDuManifeste = lire(dossier.resolve(NOM_DU_MANIFESTE), OCTETS_DU_MANIFESTE, NOM_DU_MANIFESTE);
        if (options.empreinteDuManifeste() != null) {
            String e = sha256(texteDuManifeste);
            if (!e.equals(options.empreinteDuManifeste())) {
                throw new Refuse("empreinte de manifeste.txt differente de celle donnee : le fichier a " + e + ", "
                        + options.empreinteDuManifeste() + " etait attendue");
            }
        }
        Manifeste m = lireLeManifeste(texteDuManifeste);
        verifierLeManifeste(m);
        byte[] octets = lire(dossier.resolve(NOM_DU_MODULE), OCTETS_DU_MODULE, NOM_DU_MODULE);
        String e = sha256(octets);
        if (!e.equals(m.empreinteDuModule())) {
            throw new Refuse("empreinte de module.wasm differente du manifeste : le fichier a " + e + ", le manifeste dit "
                    + m.empreinteDuModule());
        }
        byte[] schema = verifierLeSchema(dossier, m);
        if (options.source() != null) {
            verifierLeChemin(options.source(), "le source");
            String s = sha256(lire(options.source(), OCTETS_DU_SOURCE, "le source"));
            if (!s.equals(m.empreinteDuSource())) {
                throw new Refuse("empreinte du source differente du manifeste : le fichier a " + s + ", le manifeste dit "
                        + m.empreinteDuSource());
            }
        }
        // Deux lectures du binaire, chacune confrontée au manifeste : celle de l'hôte d'abord, avec ses plafonds, avant
        // qu'Endive ne lise rien ; puis celle d'Endive, après sa validation.
        confronter(parcourir(octets), m);
        WasmModule lu = valider(octets);
        comparer(lu, m);
        // Ce que schema.sql attend de la base, pour brancher : jamais un refus du chargement.
        Hote h = new Hote(lu, m, octets.length, options.tempsMax(), instructionsMax, Base.attendu(schema),
                options.empreinteDuManifeste() != null, banc);
        // L'instance d'essai, sur ce fil (celui du chargement, sous son temps maximal), construite comme pour un appel
        // (ses lectures et ses écritures refusent d'être jouées : aucune n'est en cours).
        try (Instance i = h.instancier(null, null)) {
            i.functionCount();
        } catch (RuntimeException x) {
            if (estUneErreurDeLaJvm(x, true)) {
                throw x;
            }
            throw new Refuse("module.wasm ne s'instancie pas sous l'hote : " + classer(x).dire());
        }
        return h;
    }

    /**
     * aucun élément du chemin, de celui donné jusqu'à la racine de son volume (`C:\`), n'est un lien symbolique, une
     * jonction ou un autre point d'analyse (Java les voit `isOther`) ; l'hôte ne suit aucun lien. Le chemin est
     * d'abord rendu absolu et normalisé (comme Windows le fait de `..`). Un élément absent est passé : le refus vient
     * ensuite (dossier ou fichier absent). Limite : entre ce contrôle et la lecture, un lien posé par qui peut écrire
     * dans ces dossiers n'est pas vu (le dernier élément, lui, est relu sans suivre de lien : lire).
     */
    static void verifierLeChemin(Path chemin, String quoi) throws Refuse {
        Path p;
        try {
            p = chemin.toAbsolutePath().normalize();
        } catch (java.io.IOError | SecurityException | InvalidPathException x) {
            throw new Refuse(quoi + " : chemin illisible (" + x.getClass().getSimpleName() + ")");
        }
        for (Path e = p; e != null && e.getFileName() != null; e = e.getParent()) {
            BasicFileAttributes a;
            try {
                a = Files.readAttributes(e, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (NoSuchFileException x) {
                continue;
            } catch (IOException | SecurityException x) {
                throw new Refuse(quoi + " : un element du chemin ne se lit pas (" + x.getClass().getSimpleName() + ")");
            }
            if (a.isSymbolicLink() || a.isOther()) {
                throw new Refuse(quoi + " passe par un lien (" + texte(String.valueOf(e.getFileName())) + " : "
                        + (a.isSymbolicLink() ? "lien symbolique" : "jonction ou autre point d'analyse") + ") : l'hote ne"
                        + " suit aucun lien, du dossier jusqu'a la racine du volume");
            }
        }
    }

    /** Lit un fichier ordinaire (pas un lien), d'au plus max octets. */
    private static byte[] lire(Path f, long max, String quoi) throws Refuse {
        try {
            if (!Files.exists(f, LinkOption.NOFOLLOW_LINKS)) {
                throw new Refuse(quoi + " absent" + (quoi.contains(".") ? " du dossier" : "") + " : rien n'est charge");
            }
            if (Files.isSymbolicLink(f)) {
                throw new Refuse(quoi + " est un lien symbolique : l'hote ne lit que des fichiers ordinaires");
            }
            if (!Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)) {
                throw new Refuse(quoi + " n'est pas un fichier ordinaire");
            }
            long taille = Files.size(f);
            if (taille > max) {
                throw new Refuse(quoi + " : " + taille + " octets, plus que le plafond de l'hote (" + max + " octets)");
            }
            try (InputStream flux = Files.newInputStream(f, LinkOption.NOFOLLOW_LINKS)) {
                byte[] b = flux.readNBytes((int) max + 1);
                if (b.length > max) {
                    throw new Refuse(quoi + " a grandi pendant sa lecture, au-dela du plafond de l'hote");
                }
                return b;
            }
        } catch (IOException | InvalidPathException | SecurityException e) {
            throw new Refuse(quoi + " illisible : " + e.getClass().getSimpleName());
        }
    }

    /** Vérifie schema.sql contre le manifeste ; rend ses octets (ceux dont l'empreinte est vérifiée), ou null sans schéma. */
    private static byte[] verifierLeSchema(Path dossier, Manifeste m) throws Refuse {
        Path f = dossier.resolve(NOM_DU_SCHEMA);
        boolean present = Files.exists(f, LinkOption.NOFOLLOW_LINKS);
        if (m.empreinteDuSchema() == null) {
            if (present) {
                throw new Refuse("schema.sql est dans le dossier, le manifeste dit `aucun` : ce dossier n'est pas celui"
                        + " que le compilateur a ecrit");
            }
            return null;
        }
        if (!present) {
            throw new Refuse("schema.sql absent du dossier, le manifeste en donne l'empreinte");
        }
        byte[] octets = lire(f, OCTETS_DU_SCHEMA, NOM_DU_SCHEMA);
        String e = sha256(octets);
        if (!e.equals(m.empreinteDuSchema())) {
            throw new Refuse("empreinte de schema.sql differente du manifeste : le fichier a " + e + ", le manifeste dit "
                    + m.empreinteDuSchema());
        }
        return octets;
    }

    /** Un curseur sur des octets du module, borné, qui refuse de lire au-delà. */
    private static final class Curseur {
        private final byte[] o;
        private int k;
        private final int fin;

        Curseur(byte[] o, int debut, int fin) {
            this.o = o;
            this.k = debut;
            this.fin = fin;
        }

        boolean fini() {
            return k >= fin;
        }

        int reste() {
            return fin - k;
        }

        int position() {
            return k;
        }

        int octet(String quoi) throws Refuse {
            if (k >= fin) {
                throw new Refuse("module.wasm tronque ou mal forme : " + quoi + " manque (octet " + k + ")");
            }
            return o[k++] & 0xFF;
        }

        /** Un entier LEB128 sans signe de 32 bits au plus, en 5 octets au plus. */
        long u32(String quoi) throws Refuse {
            long v = 0;
            for (int n = 0; n < 5; n++) {
                int b = octet(quoi);
                v |= (long) (b & 0x7F) << (7 * n);
                if ((b & 0x80) == 0) {
                    if (v > 0xFFFFFFFFL) {
                        throw new Refuse("module.wasm mal forme : " + quoi + " depasse 32 bits");
                    }
                    return v;
                }
            }
            throw new Refuse("module.wasm mal forme : " + quoi + " ecrit sur plus de 5 octets");
        }

        /**
         * Un entier LEB128 signé de 32 bits (i32.const) : 5 octets au plus, et sa valeur sur 35 bits, signe étendu,
         * dans les 32 bits (ce que la norme demande des bits inutilisés du dernier octet).
         */
        long s32(String quoi) throws Refuse {
            long v = 0;
            int decalage = 0;
            int b;
            do {
                if (decalage >= 35) {
                    throw new Refuse("module.wasm mal forme : " + quoi + " ecrite sur plus de 5 octets");
                }
                b = octet(quoi);
                v |= (long) (b & 0x7F) << decalage;
                decalage += 7;
            } while ((b & 0x80) != 0);
            if ((b & 0x40) != 0) {
                v |= -1L << decalage;
            }
            if (v < Integer.MIN_VALUE || v > Integer.MAX_VALUE) {
                throw new Refuse("module.wasm mal forme : " + quoi + " hors des 32 bits");
            }
            return v;
        }

        /** Un entier LEB128 signé de 64 bits (i64.const) : 10 octets au plus, le dixième valant 0x00 ou 0x7F. */
        long s64(String quoi) throws Refuse {
            long v = 0;
            int decalage = 0;
            int b;
            do {
                if (decalage == 63) {
                    b = octet(quoi);
                    if (b != 0x00 && b != 0x7F) {
                        throw new Refuse("module.wasm mal forme : " + quoi + " hors des 64 bits, ou ecrite sur plus de"
                                + " 10 octets");
                    }
                    return v | (long) (b & 0x01) << 63;
                }
                b = octet(quoi);
                v |= (long) (b & 0x7F) << decalage;
                decalage += 7;
            } while ((b & 0x80) != 0);
            if ((b & 0x40) != 0) {
                v |= -1L << decalage;
            }
            return v;
        }

        /** Un nom (`de qui` : « d'un export »...) : sa longueur, puis de l'UTF-8 bien formé (décodeur strict de Java). */
        String nom(String deQui) throws Refuse {
            long n = u32("la longueur du nom " + deQui);
            if (n > reste()) {
                throw new Refuse("module.wasm tronque : le nom " + deQui + " annonce " + n + " octet(s), il en reste "
                        + reste());
            }
            ByteBuffer b = ByteBuffer.wrap(o, k, (int) n);
            k += (int) n;
            try {
                return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(b).toString();
            } catch (java.nio.charset.CharacterCodingException e) {
                throw new Refuse("module.wasm mal forme : le nom " + deQui + " n'est pas de l'UTF-8 bien forme");
            }
        }

        void sauter(long n, String quoi) throws Refuse {
            if (n > reste()) {
                throw new Refuse("module.wasm tronque : " + quoi + " depasse la fin");
            }
            k += (int) n;
        }
    }

    /**
     * Ce que l'hôte lit lui-même du binaire (parcourir), sans Endive : ses imports et ses exports comme le manifeste les
     * écrit, les noms des fonctions exportées, ses mémoires {minimum, maximum}, le nombre de fonctions importées, et,
     * pour chaque fonction définie, les fonctions définies qu'elle appelle (le graphe des appels).
     */
    record Lecture(List<Entree> imports, List<Entree> exports, Map<Integer, String> noms, List<long[]> memoires,
            int importees, List<int[]> appels) {
    }

    /** Ce que le parcours accumule, section après section. */
    private static final class EtatDuBinaire {
        final List<Signature> types = new ArrayList<>();
        long valeurs;
        final List<Entree> imports = new ArrayList<>();
        int fonctionsImportees;
        int memoiresImportees;
        /** Chaque globale, importée puis définie : modifiable ou non. */
        final List<Boolean> globales = new ArrayList<>();
        final List<Integer> typesDesFonctions = new ArrayList<>();
        final List<long[]> memoires = new ArrayList<>();
        final List<Entree> exports = new ArrayList<>();
        final Map<Integer, String> noms = new HashMap<>();
        final List<int[]> appels = new ArrayList<>();
        long variables;
        boolean code;

        Signature typeDeLaFonction(int numero) {
            int k = 0;
            for (Entree i : imports) {
                if (i.genre().equals("fonction") && k++ == numero) {
                    return i.signature();
                }
            }
            return types.get(typesDesFonctions.get(numero - fonctionsImportees));
        }

        String nom(int numero) {
            return nomDeFonction(noms, numero);
        }
    }

    /**
     * Le parcours du binaire par l'hôte, sans Endive, avant lui, et en entier : le marqueur en tête, puis les seules
     * sections que le compilateur écrit (1, 2, 3, 5, 6, 7, 10), dans l'ordre, chacune une fois, chacune lue jusqu'à
     * son dernier octet, sans octet après la dernière. Il lit et borne tout ce qu'il traverse : types, imports,
     * fonctions, mémoire (PAGES), globales, exports, et le code, corps par corps (OCTETS_DU_CODE, OCTETS_D_UN_CORPS,
     * variables et groupes), instruction par instruction : chacune parmi INSTRUCTIONS, avec ses immédiats tels que le
     * compilateur les écrit (bloc sans valeur, lecture d'alignement et de décalage 0, constantes bien écrites) et ses
     * numéros dans leurs tables (étiquette, fonction, variable, globale). Ce qu'il ne fait pas : le typage de la pile,
     * laissé à la validation d'Endive, qui vient après.
     */
    static Lecture parcourir(byte[] o) throws Refuse {
        if (o.length < MARQUEUR.length || !Arrays.equals(o, 0, MARQUEUR.length, MARQUEUR, 0, MARQUEUR.length)) {
            throw new Refuse("module.wasm ne commence pas par l'en-tete WebAssembly suivi du marqueur du compilateur (la"
                    + " section personnalisee langage:genere, de contenu module.wasm)");
        }
        Curseur c = new Curseur(o, MARQUEUR.length, o.length);
        int avant = 0;
        EtatDuBinaire e = new EtatDuBinaire();
        while (!c.fini()) {
            int id = c.octet("le numero d'une section");
            long taille = c.u32("la taille de la section " + id);
            if (taille > c.reste()) {
                throw new Refuse("module.wasm tronque : la section " + id + " annonce " + taille + " octet(s), il en reste "
                        + c.reste());
            }
            int debut = c.position();
            int fin = debut + (int) taille;
            if (id == 0) {
                throw new Refuse("section personnalisee en trop dans module.wasm (" + nomPersonnalise(o, debut, fin)
                        + ") : le compilateur n'en ecrit qu'une, son marqueur, en tete");
            }
            if (!SECTIONS.contains(id)) {
                throw new Refuse("section " + id + " (" + nomDeSection(id) + ") inattendue dans module.wasm : le"
                        + " compilateur n'ecrit que les sections 1, 2, 3, 5, 6, 7 et 10");
            }
            if (id <= avant) {
                throw new Refuse("section " + id + " apres la section " + avant + " dans module.wasm : en double, ou hors"
                        + " de son ordre");
            }
            Curseur s = new Curseur(o, debut, fin);
            switch (id) {
                case 1:
                    lireLesTypes(s, e);
                    break;
                case 2:
                    lireLesImports(s, e);
                    break;
                case 3:
                    lireLesFonctions(s, e);
                    break;
                case 5:
                    lireLesMemoires(s, e);
                    break;
                case 6:
                    lireLesGlobales(s, e);
                    break;
                case 7:
                    lireLesExports(s, e);
                    break;
                default:
                    if (taille > OCTETS_DU_CODE) {
                        throw new Refuse("module.wasm : la section du code fait " + taille + " octets, plus que le plafond"
                                + " de l'hote (" + OCTETS_DU_CODE + " octets)");
                    }
                    lireLeCode(s, e);
                    break;
            }
            if (!s.fini()) {
                throw new Refuse("module.wasm mal forme : octets en trop a la fin de la section " + id + " ("
                        + nomDeSection(id) + ")");
            }
            c.sauter(taille, "la section " + id);
            avant = id;
        }
        if (!e.code && !e.typesDesFonctions.isEmpty()) {
            throw new Refuse("module.wasm : la section du code manque, la section 3 declare " + e.typesDesFonctions.size()
                    + " fonction(s)");
        }
        return new Lecture(List.copyOf(e.imports), List.copyOf(e.exports), Map.copyOf(e.noms), List.copyOf(e.memoires),
                e.fonctionsImportees, List.copyOf(e.appels));
    }

    private static void lireLesTypes(Curseur s, EtatDuBinaire e) throws Refuse {
        long n = s.u32("le nombre de types");
        if (n > TYPES) {
            throw new Refuse("module.wasm declare " + n + " types, plus que le plafond de l'hote (" + TYPES + ")");
        }
        for (long t = 0; t < n; t++) {
            int forme = s.octet("la forme d'un type");
            if (forme != 0x60) {
                throw new Refuse("module.wasm : le type " + t + " est de forme 0x" + hex2(forme) + " ; le compilateur"
                        + " n'ecrit que des types de fonction (0x60)");
            }
            List<List<String>> cotes = new ArrayList<>(2);
            long valeurs = 0;
            for (int cote = 0; cote < 2; cote++) {
                long m = s.u32(cote == 0 ? "le nombre de parametres d'un type" : "le nombre de resultats d'un type");
                valeurs += m;
                if (valeurs > VALEURS_PAR_TYPE) {
                    throw new Refuse("module.wasm : le type " + t + " a plus de " + VALEURS_PAR_TYPE + " parametres et"
                            + " resultats, le plafond de l'hote");
                }
                e.valeurs += m;
                if (e.valeurs > VALEURS_DES_TYPES) {
                    throw new Refuse("module.wasm : les types ont plus de " + VALEURS_DES_TYPES + " parametres et"
                            + " resultats en tout, le plafond de l'hote");
                }
                List<String> g = new ArrayList<>((int) m);
                for (long v = 0; v < m; v++) {
                    int genre = s.octet("un genre d'un type");
                    if (genre != 0x7F && genre != 0x7E) {
                        throw new Refuse("module.wasm : le type " + t + " emploie le genre 0x" + hex2(genre)
                                + " ; le compilateur n'emploie que i32 (0x7F) et i64 (0x7E)");
                    }
                    g.add(genre == 0x7F ? "i32" : "i64");
                }
                cotes.add(List.copyOf(g));
            }
            e.types.add(new Signature(cotes.get(0), cotes.get(1)));
        }
    }

    /** Des limites (d'une mémoire ou d'une table importée) : {minimum, maximum}, -1 sans maximum. */
    private static long[] limites(Curseur s, String quoi) throws Refuse {
        int forme = s.octet("la forme des limites");
        if (forme != 0x00 && forme != 0x01) {
            throw new Refuse("module.wasm : limites de forme 0x" + hex2(forme) + " pour " + quoi + " ; seules les formes"
                    + " 0x00 et 0x01 de WebAssembly 1.0 sont lues");
        }
        long min = s.u32("le minimum des limites");
        return new long[] {min, forme == 0x01 ? s.u32("le maximum des limites") : -1};
    }

    private static void lireLesImports(Curseur s, EtatDuBinaire e) throws Refuse {
        long n = s.u32("le nombre d'imports");
        if (n > IMPORTS) {
            throw new Refuse("module.wasm declare " + n + " imports, plus que le plafond de l'hote (" + IMPORTS + ")");
        }
        for (long k = 0; k < n; k++) {
            String module = s.nom("de module d'un import");
            String nom = s.nom("d'un import");
            int genre = s.octet("le genre d'un import");
            String qui = texte(module) + "." + texte(nom);
            switch (genre) {
                case 0x00: {
                    long t = s.u32("le type d'un import");
                    if (t >= e.types.size()) {
                        throw new Refuse("module.wasm : l'import " + qui + " est du type " + t + ", qui n'existe pas");
                    }
                    e.imports.add(new Entree(module, nom, "fonction", -1, e.types.get((int) t)));
                    e.fonctionsImportees++;
                    break;
                }
                case 0x01: {
                    int r = s.octet("le genre d'une table");
                    if (r != 0x70 && r != 0x6F) {
                        throw new Refuse("module.wasm : l'import " + qui + " est une table de genre 0x" + hex2(r));
                    }
                    limites(s, "une table");
                    e.imports.add(new Entree(module, nom, "table", -1, null));
                    break;
                }
                case 0x02:
                    limites(s, "une memoire");
                    e.imports.add(new Entree(module, nom, "memoire", -1, null));
                    e.memoiresImportees++;
                    break;
                case 0x03: {
                    int g = s.octet("le genre d'une globale");
                    if (g != 0x7F && g != 0x7E) {
                        throw new Refuse("module.wasm : une globale de genre 0x" + hex2(g) + " ; le compilateur n'emploie"
                                + " que i32 et i64");
                    }
                    int mut = s.octet("la mutabilite d'une globale");
                    if (mut > 1) {
                        throw new Refuse("module.wasm mal forme : mutabilite 0x" + hex2(mut) + " d'une globale");
                    }
                    e.imports.add(new Entree(module, nom, "globale", -1, null));
                    e.globales.add(mut == 1);
                    break;
                }
                default:
                    throw new Refuse("module.wasm : l'import " + qui + " est de genre 0x" + hex2(genre) + ", inconnu");
            }
        }
    }

    private static void lireLesFonctions(Curseur s, EtatDuBinaire e) throws Refuse {
        long n = s.u32("le nombre de fonctions");
        if (n > FONCTIONS) {
            throw new Refuse("module.wasm declare " + n + " fonctions, plus que le plafond de l'hote (" + FONCTIONS + ")");
        }
        for (long k = 0; k < n; k++) {
            long t = s.u32("le type d'une fonction");
            if (t >= e.types.size()) {
                throw new Refuse("module.wasm : la fonction " + (e.fonctionsImportees + k) + " est du type " + t
                        + ", qui n'existe pas");
            }
            e.typesDesFonctions.add((int) t);
        }
    }

    private static void lireLesMemoires(Curseur s, EtatDuBinaire e) throws Refuse {
        long n = s.u32("le nombre de memoires");
        if (n > 1) {
            throw new Refuse("module.wasm declare " + n + " memoires : le compilateur n'en ecrit qu'une au plus");
        }
        if (n == 1 && e.memoiresImportees > 0) {
            throw new Refuse("module.wasm importe une memoire et en declare une : le compilateur n'en ecrit qu'une au"
                    + " plus");
        }
        for (long k = 0; k < n; k++) {
            int forme = s.octet("la forme des limites de la memoire");
            if (forme != 0x01) {
                throw new Refuse("module.wasm : limites de memoire de forme 0x" + hex2(forme) + (forme == 0
                        ? " (sans maximum)" : "") + " ; le compilateur n'ecrit que la forme 0x01, un minimum et un maximum");
            }
            long min = s.u32("le minimum de la memoire");
            long max = s.u32("le maximum de la memoire");
            if (min > PAGES || max > PAGES) {
                throw new Refuse("module.wasm : memoire de " + min + " a " + max + " pages, plus que le plafond de l'hote"
                        + " (" + PAGES + " pages, 16 Mio)");
            }
            e.memoires.add(new long[] {min, max});
        }
    }

    private static void lireLesGlobales(Curseur s, EtatDuBinaire e) throws Refuse {
        long n = s.u32("le nombre de globales");
        if (n + e.globales.size() > GLOBALES) {
            throw new Refuse("module.wasm declare " + n + " globales, plus que le plafond de l'hote (" + GLOBALES
                    + ", importees comprises)");
        }
        for (long k = 0; k < n; k++) {
            int genre = s.octet("le genre d'une globale");
            if (genre != 0x7F && genre != 0x7E) {
                throw new Refuse("module.wasm : une globale de genre 0x" + hex2(genre) + " ; le compilateur n'emploie que"
                        + " i32 et i64");
            }
            int mut = s.octet("la mutabilite d'une globale");
            if (mut > 1) {
                throw new Refuse("module.wasm mal forme : mutabilite 0x" + hex2(mut) + " d'une globale");
            }
            // La valeur de départ : une constante de son genre, puis `end` ; le compilateur n'écrit rien d'autre.
            int op = s.octet("la valeur de depart d'une globale");
            if (op == 0x41 && genre == 0x7F) {
                s.s32("la valeur de depart d'une globale i32");
            } else if (op == 0x42 && genre == 0x7E) {
                s.s64("la valeur de depart d'une globale i64");
            } else {
                throw new Refuse("module.wasm : la globale " + (e.globales.size()) + " part de l'instruction 0x" + hex2(op)
                        + " ; le compilateur n'ecrit qu'une constante de son genre");
            }
            if (s.octet("la fin de la valeur de depart d'une globale") != 0x0B) {
                throw new Refuse("module.wasm : la valeur de depart de la globale " + (e.globales.size()) + " ne finit"
                        + " pas par `end` apres sa constante");
            }
            e.globales.add(mut == 1);
        }
    }

    private static void lireLesExports(Curseur s, EtatDuBinaire e) throws Refuse {
        long n = s.u32("le nombre d'exports");
        if (n > EXPORTS) {
            throw new Refuse("module.wasm declare " + n + " exports, plus que le plafond de l'hote (" + EXPORTS + ")");
        }
        int fonctions = e.fonctionsImportees + e.typesDesFonctions.size();
        int memoires = e.memoiresImportees + e.memoires.size();
        for (long k = 0; k < n; k++) {
            String nom = s.nom("d'un export");
            int genre = s.octet("le genre d'un export");
            long index = s.u32("l'indice d'un export");
            String quoi = genre == 0 ? "fonction" : genre == 1 ? "table" : genre == 2 ? "memoire" : "globale";
            long taille = genre == 0 ? fonctions : genre == 1 ? 0 : genre == 2 ? memoires : e.globales.size();
            if (genre > 3) {
                throw new Refuse("module.wasm : l'export " + texte(nom) + " est de genre 0x" + hex2(genre) + ", inconnu");
            }
            if (index >= taille) {
                throw new Refuse("module.wasm : l'export " + texte(nom) + " designe la " + quoi + " " + index + ", qui"
                        + " n'existe pas");
            }
            if (genre == 0) {
                e.exports.add(new Entree(null, nom, "fonction", -1, e.typeDeLaFonction((int) index)));
                e.noms.putIfAbsent((int) index, nom);
            } else {
                e.exports.add(new Entree(null, nom, quoi, (int) index, null));
            }
        }
    }

    private static void lireLeCode(Curseur s, EtatDuBinaire e) throws Refuse {
        long n = s.u32("le nombre de corps");
        if (n != e.typesDesFonctions.size()) {
            throw new Refuse("module.wasm : " + n + " corps de fonction pour " + e.typesDesFonctions.size()
                    + " fonction(s) declaree(s) en section 3");
        }
        for (int f = 0; f < n; f++) {
            if (Thread.currentThread().isInterrupted()) {
                throw new Refuse("chargement interrompu pendant le parcours du code");
            }
            int numero = e.fonctionsImportees + f;
            long t = s.u32("la taille d'un corps");
            if (t > OCTETS_D_UN_CORPS) {
                throw new Refuse("module.wasm : le corps de la fonction " + e.nom(numero) + " fait " + t + " octets, plus"
                        + " que le plafond de l'hote (" + OCTETS_D_UN_CORPS + " octets)");
            }
            if (t > s.reste()) {
                throw new Refuse("module.wasm tronque : le corps de la fonction " + e.nom(numero) + " annonce " + t
                        + " octet(s), il en reste " + s.reste());
            }
            lireUnCorps(new Curseur(s.o, s.position(), s.position() + (int) t), e, numero);
            s.sauter(t, "un corps");
        }
        e.code = true;
    }

    /** Un corps : ses variables, puis ses instructions, jusqu'au `end` qui ferme la fonction, au dernier octet. */
    private static void lireUnCorps(Curseur c, EtatDuBinaire e, int numero) throws Refuse {
        long groupes = c.u32("le nombre de groupes de variables");
        if (groupes > GROUPES_PAR_FONCTION) {
            throw new Refuse("module.wasm : la fonction " + e.nom(numero) + " declare " + groupes + " groupes de"
                    + " variables, plus que le plafond de l'hote (" + GROUPES_PAR_FONCTION + ")");
        }
        long variables = 0;
        for (long g = 0; g < groupes; g++) {
            long nombre = c.u32("le nombre de variables d'un groupe");
            if (nombre == 0) {
                throw new Refuse("module.wasm : un groupe vide de variables dans la fonction " + e.nom(numero) + " ; le"
                        + " compilateur n'en ecrit pas");
            }
            variables += nombre;
            if (variables > VARIABLES_PAR_FONCTION) {
                throw new Refuse("module.wasm : la fonction " + e.nom(numero) + " declare plus de "
                        + VARIABLES_PAR_FONCTION + " variables, le plafond de l'hote");
            }
            e.variables += nombre;
            if (e.variables > VARIABLES_DU_MODULE) {
                throw new Refuse("module.wasm : les fonctions declarent plus de " + VARIABLES_DU_MODULE + " variables en"
                        + " tout, le plafond de l'hote");
            }
            int genre = c.octet("le genre d'un groupe de variables");
            if (genre != 0x7F && genre != 0x7E) {
                throw new Refuse("module.wasm : une variable de genre 0x" + hex2(genre) + " dans la fonction "
                        + e.nom(numero) + " ; le compilateur n'emploie que i32 et i64");
            }
        }
        long locales = e.typeDeLaFonction(numero).parametres().size() + variables;
        int fonctions = e.fonctionsImportees + e.typesDesFonctions.size();
        boolean memoire = e.memoiresImportees + e.memoires.size() > 0;
        long profondeur = 1;
        Set<Integer> appeles = new LinkedHashSet<>();
        while (true) {
            if (c.fini()) {
                throw new Refuse("module.wasm : le corps de la fonction " + e.nom(numero) + " finit sans son dernier"
                        + " `end`");
            }
            int b = c.octet("une instruction");
            OpCode op = ADMISES[b];
            if (op == null) {
                throw new Refuse("module.wasm : instruction " + nomDeLInstruction(b) + " dans la fonction "
                        + e.nom(numero) + " ; l'hote n'admet que les " + INSTRUCTIONS.size() + " instructions que le"
                        + " compilateur emet");
            }
            switch (op) {
                case BLOCK:
                case LOOP:
                case IF: {
                    int type = c.octet("le type d'un bloc");
                    if (type != 0x40) {
                        throw new Refuse("module.wasm : bloc de type 0x" + hex2(type) + " (" + op + ") dans la fonction "
                                + e.nom(numero) + " ; le compilateur n'ecrit que des blocs sans valeur (0x40)");
                    }
                    profondeur++;
                    break;
                }
                case END:
                    profondeur--;
                    if (profondeur == 0) {
                        if (!c.fini()) {
                            throw new Refuse("module.wasm : " + c.reste() + " octet(s) apres le dernier `end` de la"
                                    + " fonction " + e.nom(numero));
                        }
                        int[] a = new int[appeles.size()];
                        int k = 0;
                        for (int x : appeles) {
                            a[k++] = x;
                        }
                        e.appels.add(a);
                        return;
                    }
                    break;
                case BR:
                case BR_IF: {
                    long l = c.u32("une etiquette");
                    if (l >= profondeur) {
                        throw new Refuse("module.wasm : etiquette " + l + " hors des " + profondeur + " bloc(s) ouvert(s)"
                                + " dans la fonction " + e.nom(numero));
                    }
                    break;
                }
                case CALL: {
                    long f = c.u32("le numero d'une fonction appelee");
                    if (f >= fonctions) {
                        throw new Refuse("module.wasm : appel d'une fonction inexistante (" + f + ") dans la fonction "
                                + e.nom(numero));
                    }
                    if (f >= e.fonctionsImportees) {
                        appeles.add((int) f - e.fonctionsImportees);
                    }
                    break;
                }
                case LOCAL_GET:
                case LOCAL_SET: {
                    long v = c.u32("le numero d'une variable");
                    if (v >= locales) {
                        throw new Refuse("module.wasm : variable " + v + " inexistante dans la fonction " + e.nom(numero)
                                + " (" + locales + " en tout, parametres compris)");
                    }
                    break;
                }
                case GLOBAL_GET:
                case GLOBAL_SET: {
                    long g = c.u32("le numero d'une globale");
                    if (g >= e.globales.size()) {
                        throw new Refuse("module.wasm : globale " + g + " inexistante dans la fonction " + e.nom(numero));
                    }
                    if (op == OpCode.GLOBAL_SET && !e.globales.get((int) g)) {
                        throw new Refuse("module.wasm : global.set de la globale " + g + ", qui n'est pas modifiable, dans"
                                + " la fonction " + e.nom(numero));
                    }
                    break;
                }
                case I32_LOAD8_U:
                case I32_STORE8: {
                    String quoi = op == OpCode.I32_LOAD8_U ? "i32.load8_u" : "i32.store8";
                    long alignement = c.u32("l'alignement d'un acces a la memoire");
                    long decalage = c.u32("le decalage d'un acces a la memoire");
                    if (alignement != 0 || decalage != 0) {
                        throw new Refuse("module.wasm : " + quoi + " d'alignement " + alignement + " et de decalage "
                                + decalage + " dans la fonction " + e.nom(numero) + " ; le compilateur n'ecrit que 0 et 0");
                    }
                    if (!memoire) {
                        throw new Refuse("module.wasm : " + quoi + " sans memoire, dans la fonction " + e.nom(numero));
                    }
                    break;
                }
                case I32_CONST:
                    c.s32("une constante i32");
                    break;
                case I64_CONST:
                    c.s64("une constante i64");
                    break;
                default:
                    break;
            }
        }
    }

    /** Le nom qu'Endive donne à une instruction, par son premier octet ; ou l'octet, en hexadécimal. */
    private static String nomDeLInstruction(int b) {
        try {
            OpCode c = OpCode.byOpCode(b);
            if (c != null) {
                return c.name();
            }
        } catch (RuntimeException e) {
            // un octet qu'Endive ne connaît pas
        }
        return "0x" + hex2(b);
    }

    /**
     * Ce que l'hôte a lu, confronté au manifeste : imports et exports exactement, dans l'ordre, genre et type compris ;
     * la mémoire, minimum = maximum = les pages du manifeste ; aucune récursion (graphe des `call` sans cycle).
     */
    static void confronter(Lecture l, Manifeste m) throws Refuse {
        comparerLesListes("", "import", l.imports(), m.imports());
        comparerLesListes("", "export", l.exports(), m.exports());
        List<long[]> memoires = l.memoires();
        if (m.pages() < 0 && !memoires.isEmpty()) {
            throw new Refuse("module.wasm a une memoire (de " + memoires.get(0)[0] + " a " + memoires.get(0)[1]
                    + " pages), le manifeste dit `memoire aucune`");
        }
        if (m.pages() >= 0 && memoires.isEmpty()) {
            throw new Refuse("module.wasm n'a pas de memoire, le manifeste en annonce " + m.pages() + " page(s)");
        }
        if (!memoires.isEmpty() && (memoires.get(0)[0] != m.pages() || memoires.get(0)[1] != m.pages())) {
            throw new Refuse("memoire de module.wasm : de " + memoires.get(0)[0] + " a " + memoires.get(0)[1]
                    + " page(s) ; le manifeste dit " + m.pages() + " page(s), minimum et maximum");
        }
        sansRecursion("", l.appels(), l.noms(), l.importees());
    }

    /** Parcours en profondeur, sans récursion Java : un cycle du graphe des appels est une récursion du module. */
    private static void sansRecursion(String selon, List<int[]> appels, Map<Integer, String> noms, int importees)
            throws Refuse {
        int n = appels.size();
        int[] couleur = new int[n];
        for (int depart = 0; depart < n; depart++) {
            if (couleur[depart] != 0) {
                continue;
            }
            Deque<int[]> pile = new ArrayDeque<>();
            pile.push(new int[] {depart, 0});
            couleur[depart] = 1;
            while (!pile.isEmpty()) {
                int[] haut = pile.peek();
                int[] suivants = appels.get(haut[0]);
                if (haut[1] < suivants.length) {
                    int v = suivants[haut[1]++];
                    if (v < 0 || v >= n) {
                        throw new Refuse(selon + "module.wasm : appel d'une fonction inexistante (" + (importees + v) + ")");
                    }
                    if (couleur[v] == 1) {
                        throw new Refuse(selon + "recursion dans module.wasm : la fonction "
                                + nomDeFonction(noms, importees + v) + (v == haut[0] ? " s'appelle elle-meme"
                                        : " est rappelee par la fonction " + nomDeFonction(noms, importees + haut[0]))
                                + " ; le compilateur n'emet aucune recursion");
                    }
                    if (couleur[v] == 0) {
                        couleur[v] = 1;
                        pile.push(new int[] {v, 0});
                    }
                } else {
                    couleur[haut[0]] = 2;
                    pile.pop();
                }
            }
        }
    }

    /** La validation d'Endive : le module, tel qu'Endive l'exécutera ; aucune section ignorée. */
    static WasmModule valider(byte[] octets) throws Refuse {
        WasmModule lu;
        try {
            lu = Parser.builder().withValidation(true).build().parse(() -> new ByteArrayInputStream(octets));
        } catch (RuntimeException e) {
            if (estUneErreurDeLaJvm(e, true)) {
                // Une erreur de la JVM enveloppée : elle remonte au fil du chargement, qui rend l'hôte malade.
                throw e;
            }
            throw new Refuse("module.wasm refuse par la validation d'Endive : " + simple(e));
        }
        if (!lu.ignoredSections().isEmpty()) {
            throw new Refuse("Endive a ignore des sections de module.wasm : " + lu.ignoredSections());
        }
        return lu;
    }

    /** Le début des messages de la seconde lecture : celle d'Endive, comparée au manifeste par comparer. */
    static final String SELON_ENDIVE = "selon Endive, ";

    /**
     * La seconde barrière, sur la lecture d'Endive seule, après sa validation : imports et exports exactement, dans
     * l'ordre, genre et type compris ; la mémoire, de minimum et maximum les pages du manifeste ; les globales et les
     * variables en i32 ou i64 ; chaque instruction parmi INSTRUCTIONS ; aucune récursion. Le parcours de l'hôte a déjà
     * confronté sa propre lecture au manifeste (confronter) : un module ne passe que si les deux lectures s'accordent
     * avec lui. Les essais V jouent cette barrière seule.
     */
    static void comparer(WasmModule lu, Manifeste m) throws Refuse {
        List<Integer> types = new ArrayList<>();
        List<Entree> imports = new ArrayList<>();
        for (int k = 0; k < lu.importSection().importCount(); k++) {
            Import i = lu.importSection().getImport(k);
            if (i.importType() == ExternalType.FUNCTION) {
                int t = ((FunctionImport) i).typeIndex();
                types.add(t);
                imports.add(new Entree(i.module(), i.name(), "fonction", -1, signature(lu.typeSection().getType(t))));
            } else {
                imports.add(new Entree(i.module(), i.name(), genre(i.importType()), -1, null));
            }
        }
        int importees = types.size();
        for (int k = 0; k < lu.functionSection().functionCount(); k++) {
            types.add(lu.functionSection().getFunctionType(k));
        }
        comparerLesListes(SELON_ENDIVE, "import", imports, m.imports());

        List<Entree> exports = new ArrayList<>();
        Map<Integer, String> noms = new HashMap<>();
        for (int k = 0; k < lu.exportSection().exportCount(); k++) {
            Export e = lu.exportSection().getExport(k);
            if (e.exportType() == ExternalType.FUNCTION) {
                Signature s = e.index() >= 0 && e.index() < types.size()
                        ? signature(lu.typeSection().getType(types.get(e.index()))) : null;
                exports.add(new Entree(null, e.name(), "fonction", -1, s));
                noms.putIfAbsent(e.index(), e.name());
            } else {
                exports.add(new Entree(null, e.name(), genre(e.exportType()), e.index(), null));
            }
        }
        comparerLesListes(SELON_ENDIVE, "export", exports, m.exports());

        int vues = lu.memorySection().map(s -> s.memoryCount()).orElse(0);
        int attendues = m.pages() < 0 ? 0 : 1;
        if (vues != attendues || (vues == 1 && !lu.memorySection().get().getMemory(0).limits()
                .equals(new MemoryLimits(m.pages(), m.pages())))) {
            throw new Refuse(SELON_ENDIVE + "la memoire de module.wasm n'est pas celle du manifeste : " + vues
                    + " memoire(s)" + (vues == 1 ? ", " + lu.memorySection().get().getMemory(0).limits() : "")
                    + " ; le manifeste dit " + (m.pages() < 0 ? "`memoire aucune`" : m.pages() + " page(s)"));
        }
        for (Global g : lu.globalSection().globals()) {
            if (!ValType.I32.equals(g.valueType()) && !ValType.I64.equals(g.valueType())) {
                throw new Refuse(SELON_ENDIVE + "module.wasm : une globale de genre " + g.valueType() + " ; le"
                        + " compilateur n'emploie que i32 et i64");
            }
        }

        // Le code : les variables, les instructions, puis le graphe des appels.
        int n = lu.codeSection().functionBodyCount();
        List<int[]> appels = new ArrayList<>(n);
        for (int f = 0; f < n; f++) {
            FunctionBody corps = lu.codeSection().getFunctionBody(f);
            String nom = nomDeFonction(noms, importees + f);
            for (ValType v : corps.localTypes()) {
                if (!ValType.I32.equals(v) && !ValType.I64.equals(v)) {
                    throw new Refuse(SELON_ENDIVE + "module.wasm : une variable de genre " + v + " dans la fonction " + nom
                            + " ; le compilateur n'emploie que i32 et i64");
                }
            }
            Set<Integer> appeles = new LinkedHashSet<>();
            for (AnnotatedInstruction ins : corps.instructions()) {
                if (!INSTRUCTIONS.contains(ins.opcode())) {
                    throw new Refuse(SELON_ENDIVE + "module.wasm : instruction " + ins.opcode() + " dans la fonction "
                            + nom + " ; l'hote n'admet que les " + INSTRUCTIONS.size() + " instructions que le"
                            + " compilateur emet");
                }
                if (ins.opcode() == OpCode.CALL && ins.operand(0) >= importees) {
                    appeles.add((int) ins.operand(0) - importees);
                }
            }
            appels.add(appeles.stream().mapToInt(Integer::intValue).toArray());
        }
        sansRecursion(SELON_ENDIVE, appels, noms, importees);
    }

    /** Deux listes d'imports ou d'exports : égales, dans l'ordre ; sinon, la première différence. */
    private static void comparerLesListes(String selon, String quoi, List<Entree> module, List<Entree> manifeste)
            throws Refuse {
        for (int k = 0; k < Math.max(module.size(), manifeste.size()); k++) {
            Entree a = k < module.size() ? module.get(k) : null;
            Entree b = k < manifeste.size() ? manifeste.get(k) : null;
            if (a == null) {
                throw new Refuse(selon + quoi + " du manifeste absent de module.wasm : " + b.ecrite());
            }
            if (b == null) {
                throw new Refuse(selon + quoi + " de module.wasm hors du manifeste : " + a.ecrite());
            }
            if (!a.equals(b)) {
                throw new Refuse(selon + quoi + " " + (k + 1) + " different du manifeste : module.wasm a " + a.ecrite()
                        + ", le manifeste dit " + b.ecrite());
            }
        }
    }

    private static String nomDeFonction(Map<Integer, String> noms, int index) {
        String nom = noms.get(index);
        return nom == null ? "numero " + index : texte(nom) + " (numero " + index + ")";
    }

    private static Signature signature(FunctionType t) {
        return new Signature(genres(t.params()), genres(t.returns()));
    }

    private static List<String> genres(List<ValType> types) {
        List<String> l = new ArrayList<>();
        for (ValType v : types) {
            l.add(ValType.I32.equals(v) ? "i32" : ValType.I64.equals(v) ? "i64" : String.valueOf(v));
        }
        return l;
    }

    private static String genre(ExternalType t) {
        switch (t) {
            case FUNCTION:
                return "fonction";
            case MEMORY:
                return "memoire";
            case GLOBAL:
                return "globale";
            case TABLE:
                return "table";
            default:
                return String.valueOf(t).toLowerCase(Locale.ROOT);
        }
    }

    private static String nomDeSection(int id) {
        switch (id) {
            case 1:
                return "types";
            case 2:
                return "imports";
            case 3:
                return "fonctions";
            case 5:
                return "memoire";
            case 6:
                return "globales";
            case 7:
                return "exports";
            case 10:
                return "code";
            case 4:
                return "tables";
            case 8:
                return "start";
            case 9:
                return "elements";
            case 11:
                return "donnees";
            case 12:
                return "nombre de donnees";
            case 13:
                return "tags";
            default:
                return "inconnue";
        }
    }

    private static String nomPersonnalise(byte[] o, int debut, int fin) {
        try {
            Curseur c = new Curseur(o, debut, fin);
            long n = c.u32("le nom");
            if (n > c.reste()) {
                return "nom illisible";
            }
            return "\"" + texte(new String(o, c.position(), (int) n, StandardCharsets.UTF_8)) + "\"";
        } catch (Refuse e) {
            return "nom illisible";
        }
    }

    // ------------------------------------------------------------------ les appels

    /** Les routes du module, dans l'ordre du manifeste. */
    public Map<String, Route> routes() {
        return routes;
    }

    public long tempsMax() {
        return tempsMax;
    }

    /** La raison pour laquelle l'hôte ne charge ni n'appelle plus rien ; null s'il est sain. */
    public String malade() {
        return raisonDuMalade();
    }

    /** Appelle une route : voir la description de la classe. APPELS à la fois au plus (Voies). */
    public Issue appeler(String nom, List<Valeur> donnees) {
        String m = raisonDuMalade();
        if (m != null) {
            return Issue.de("malade", m).en(0);
        }
        if (nom == null || donnees == null) {
            return Issue.de("avant", "nom de route ou liste d'arguments absents (null)").en(0);
        }
        List<Valeur> arguments = new ArrayList<>();
        for (Valeur v : donnees) {
            if (v == null) {
                return Issue.de("avant", "l'argument " + (arguments.size() + 1) + " est absent (null)").en(0);
            }
            arguments.add(v.texte() == null ? v : new Valeur(0, v.texte().clone()));
        }
        Route r = routes.get(nom);
        if (r == null) {
            return Issue.de("avant", "aucune route " + texte(nom) + " dans ce module").en(0);
        }
        if (lectures.containsKey(nom)) {
            return Issue.de("avant", "la route " + texte(nom) + " lit la base : l'hote minimal ne l'appelle qu'avec une"
                    + " identite d'essai, dans le banc de l'etape 4 ; il n'a ni authentification ni HTTP").en(0);
        }
        if (ecritures.containsKey(nom)) {
            return Issue.de("avant", "la route " + texte(nom) + " ecrit dans la base : l'hote minimal ne l'appelle qu'avec"
                    + " une identite d'essai, dans le banc de l'etape 6 ; il n'a ni authentification ni HTTP").en(0);
        }
        if (r.connecte()) {
            // une route `connected` ne s'appelle jamais sans identité, et appeler() n'en a pas.
            return Issue.de("avant", "la route " + texte(nom) + " est `connected` : l'hote ne l'appelle qu'avec une"
                    + " identite, et appeler() n'en donne aucune").en(0);
        }
        String faute = fauteDesArguments(r, arguments);
        if (faute != null) {
            return Issue.de("avant", faute).en(0);
        }
        return surUneVoie(() -> {
            try (Instance i = instancier(null, null)) {
                List<Long> valeurs = new ArrayList<>();
                for (Valeur v : arguments) {
                    if (v.texte() == null) {
                        valeurs.add(v.nombre());
                    } else {
                        long[] place = placer(i, v.texte());
                        valeurs.add(place[0]);
                        valeurs.add(place[1]);
                    }
                }
                long[] rendu = appelerLaFonction(i, nom, valeurs.stream().mapToLong(Long::longValue).toArray());
                return verifier(i, r, rendu);
            }
        });
    }

    /** Null si les arguments conviennent à la route : leur nombre, leur genre, un `Bool` sous la forme d'un i32. */
    static String fauteDesArguments(Route r, List<Valeur> arguments) {
        if (arguments.size() != r.parametres().size()) {
            return texte(r.nom()) + " a " + r.parametres().size() + " parametre(s) ; l'appel donne " + arguments.size()
                    + " argument(s)";
        }
        for (int k = 0; k < arguments.size(); k++) {
            Parametre p = r.parametres().get(k);
            Valeur v = arguments.get(k);
            if (p.type().genre() == 'T') {
                if (v.texte() == null) {
                    return "l'argument " + (k + 1) + " (" + p.nom() + ") doit etre un texte, " + p.type().ecrit();
                }
            } else if (v.texte() != null) {
                return "l'argument " + (k + 1) + " (" + p.nom() + ") doit etre un nombre, " + p.type().ecrit();
            } else if (p.type().genre() == 'B' && (v.nombre() < Integer.MIN_VALUE || v.nombre() > Integer.MAX_VALUE)) {
                return "l'argument " + (k + 1) + ", " + v.nombre() + ", n'est pas un i32 sous sa forme canonique (de"
                        + " -2147483648 a 2147483647)";
            }
        }
        return null;
    }


    /** vrai si la route a un export HTTP dans ce module (compilé avec --http, et la route ne lit pas la base). */
    boolean serviEnHttp(String nom) {
        return servies.contains(nom);
    }

    String serviceDe(String nom) {
        if (nom == null || !routes.containsKey(nom)) {
            return null;
        }
        if (routes.get(nom).connecte()) {
            return "connecte";
        }
        LectureDeRoute l = lectures.get(nom);
        if (l != null) {
            return l.connecte() ? "connecte" : "anonyme";
        }
        return servies.contains(nom) ? "http" : "aucun";
    }

    /** la route qu'une requête atteint (son nom dans le manifeste), et le segment que son motif reçoit. */
    record Cible(String nom, String segment) {
        /** Le segment n'est pas montré : une valeur de la requête. */
        @Override
        public String toString() {
            return "Cible[" + nom + (segment == null ? "" : ", segment de " + segment.length() + " caracteres") + "]";
        }
    }

    /**
     * la route du manifeste que cette requête atteint, `methode chemin` tels que la tête les donne : un chemin fixe,
     * par égalité exacte (segment null) ; sinon un motif `/:nom` : le même préfixe, octet pour octet, puis un segment
     * non vide, le dernier (sans `/`), rendu tel quel, ni décodé ni mis en minuscules : c'est le module qui le lit.
     * null si aucune route : 404. Le nom d'un motif n'est pas une adresse : `DELETE /notes/:id`, demandé à la lettre,
     * est un segment comme un autre, que le module refuse. Aucune adresse n'atteint deux routes (verifierLesEcritures
     * le refuse au chargement).
     */
    Cible cibleDe(String requete) {
        if (requete == null) {
            return null;
        }
        Route fixe = routes.get(requete);
        if (fixe != null && fixe.parametreDeChemin() == null) {
            return new Cible(requete, null);
        }
        int fin = requete.lastIndexOf('/') + 1;
        String motif = fin == 0 || fin == requete.length() ? null : motifs.get(requete.substring(0, fin));
        if (motif != null) {
            return new Cible(motif, requete.substring(fin));
        }
        for (Map.Entry<String, String[]> e : motifsFiltres.entrySet()) {
            // le même préfixe, le même suffixe, un seul segment non vide entre les deux, rendu tel quel.
            int d = e.getValue()[0].length();
            int f = requete.length() - e.getValue()[1].length();
            if (f > d && requete.startsWith(e.getValue()[0]) && requete.endsWith(e.getValue()[1])
                    && requete.indexOf('/', d) == (e.getValue()[1].isEmpty() ? -1 : f)) {
                return new Cible(e.getKey(), requete.substring(d, f));
            }
        }
        return null;
    }

    /**
     * L'hôte ne pose que le plafond de taille (OCTETS_D_UNE_REQUETE) ; le module lit lui-même les paires, les noms,
     * les nombres et les bornes, dans le bac à sable. Puis l'hôte contrôle ce que le module rend, en seconde barrière :
     * une zone de la mémoire, et un JSON de la forme exacte que le compilateur écrit pour le type de la route
     * (fauteDuJson). Une issue `rend` porte les octets du JSON. Même instance neuve, même fil, même temps maximal et
     * même compte d'instructions qu'un appel du banc.
     */
    public Issue appelerEnHttp(String nom, byte[] requete) {
        String m = raisonDuMalade();
        if (m != null) {
            return Issue.de("malade", m).en(0);
        }
        if (nom == null || requete == null) {
            return Issue.de("avant", "nom de route ou requete absents (null)").en(0);
        }
        Route r = routes.get(nom);
        if (r != null && r.connecte()) {
            // jamais sans badge, même si un export HTTP existait (verifierLeManifeste le refuse déjà).
            return Issue.de("avant", "la route " + texte(nom) + " est `connected` : l'hote ne la sert pas sans badge").en(0);
        }
        if (r == null || !servies.contains(nom) || r.resultat().tableDeLaListe() != null) {
            return Issue.de("avant", "la route " + texte(nom) + " n'a pas d'export HTTP dans ce module").en(0);
        }
        if (requete.length > OCTETS_D_UNE_REQUETE) {
            return Issue.de("avant", "requete de " + requete.length + " octets, plus que " + OCTETS_D_UNE_REQUETE).en(0);
        }
        byte[] octets = requete.clone();
        return surUneVoie(() -> {
            try (Instance i = instancier(null, null)) {
                long[] place = placer(i, octets);
                long[] rendu = appelerLaFonction(i, PREFIXE_HTTP + nom, place[0], place[1]);
                return verifierLeJson(i, r, rendu);
            }
        });
    }

    /** La zone que rend un export HTTP, dans la mémoire, puis son JSON (fauteDuJson) ; l'issue `rend` porte ses octets. */
    private Issue verifierLeJson(Instance i, Route r, long[] rendu) {
        if (rendu == null || rendu.length != 2) {
            return Issue.de("hote", "l'export HTTP rend " + (rendu == null ? 0 : rendu.length) + " valeur(s), deux"
                    + " attendues");
        }
        long debut = rendu[0] & 0xFFFFFFFFL;
        long longueur = rendu[1] & 0xFFFFFFFFL;
        long taille = tailleDeLaMemoire(i);
        if (debut > taille || longueur > taille - debut) {
            return Issue.de("hote", "zone hors de la memoire : l'export HTTP rend la zone [" + debut + ", " + debut + " + "
                    + longueur + "), la memoire a " + taille + " octets");
        }
        byte[] json = longueur == 0 ? new byte[0] : i.memory().readBytes((int) debut, (int) longueur);
        String faute = fauteDuJson(r.resultat(), json);
        if (faute != null) {
            return Issue.de("hote", "le JSON rendu par l'export HTTP de " + texte(r.nom()) + " n'est pas celui du type "
                    + r.resultat().ecrit() + " : " + faute + " ; " + montrer(json));
        }
        return Issue.rend(rendu, json);
    }

    /** La forme d'un `Int` que le compilateur écrit en JSON : décimal, sans `+`, sans zéro en tête, sans `-0`. */
    private static final Pattern ENTIER_JSON = Pattern.compile("-?(0|[1-9][0-9]{0,18})");

    /**
     * Null si le JSON est exactement de la forme que le compilateur écrit pour ce type : un `Int` décimal dans ses
     * bornes (ENTIER_JSON, sans `-0`) ; `true` ou `false` ; pour un texte, une chaîne entre guillemets où `"` et `\`
     * sont précédés d'une barre, un octet de 0x00 à 0x1F écrit `\\u00XX` (minuscules), et rien d'autre n'est échappé ;
     * une fois décodée, de l'UTF-8 bien formé sans NUL, de longueur dans les bornes du type. Toute autre forme est
     * refusée, même un JSON valide : l'hôte ne réécrit pas ce que le module rend, il le compare.
     */
    static String fauteDuJson(TypeDeRoute t, byte[] json) {
        String s = new String(json, StandardCharsets.ISO_8859_1);
        if (t.genre() == 'I') {
            if (!ENTIER_JSON.matcher(s).matches() || s.equals("-0")) {
                return "pas un Int sous sa forme decimale canonique";
            }
            long v;
            try {
                v = Long.parseLong(s);
            } catch (NumberFormatException e) {
                return "un Int au-dela des 64 bits";
            }
            if (t.borne() && (v < t.min() || v > t.max())) {
                return "hors des bornes : " + v;
            }
            return null;
        }
        if (t.genre() == 'B') {
            return s.equals("true") || s.equals("false") ? null : "ni true ni false";
        }
        if (json.length < 2 || json[0] != '"' || json[json.length - 1] != '"') {
            return "pas une chaine entre guillemets";
        }
        java.io.ByteArrayOutputStream texte = new java.io.ByteArrayOutputStream(json.length);
        for (int k = 1; k < json.length - 1; k++) {
            int b = json[k] & 0xFF;
            if (b == '"' || b < 0x20) {
                return "octet 0x" + hex2(b) + " non echappe en position " + k;
            }
            if (b != '\\') {
                texte.write(b);
                continue;
            }
            if (k + 1 >= json.length - 1) {
                return "barre finale en position " + k;
            }
            int c = json[k + 1] & 0xFF;
            if (c == '"' || c == '\\') {
                texte.write(c);
                k++;
                continue;
            }
            String u = k + 6 <= json.length - 1 ? s.substring(k, k + 6) : "";
            if (c != 'u' || !u.matches("\\\\u00[01][0-9a-f]")) {
                return "echappement hors de la forme du compilateur en position " + k;
            }
            texte.write(Integer.parseInt(u.substring(4), 16));
            k += 5;
        }
        byte[] octets = texte.toByteArray();
        String faute = fauteDUnTexte(octets);
        if (faute != null) {
            return "le texte decode " + faute;
        }
        String decode = new String(octets, StandardCharsets.UTF_8);
        long n = decode.codePointCount(0, decode.length());
        if (t.borne() && (n < t.min() || n > t.max())) {
            return "hors des bornes : un texte de " + n + " caractere(s)";
        }
        return null;
    }


    /**
     * Une seule base à la fois ; une base perdue (panne, ou état de la base changé) peut être remplacée par une
     * connexion neuve, qui prend l'état de la base de ce moment comme référence (ce n'est pas une reconnexion à faire
     * sans avoir compris l'écart). L'hôte ne ferme pas la connexion : elle est à qui la donne.
     */
    synchronized void brancher(Connection connexion) throws Refuse {
        String m = raisonDuMalade();
        if (m != null) {
            throw new Refuse(m);
        }
        if (requetes.isEmpty() && ecritures.isEmpty()) {
            throw new Refuse("ce module ne lit ni n'ecrit la base : il n'y a rien a brancher");
        }
        if (configuration != null) {
            // Perdue ou non : sa connexion n'est qu'à lui, une connexion donnée ne la remplace pas.
            throw new Refuse("l'hote a ouvert lui-meme sa base : il ne prend pas de connexion donnee");
        }
        Base avant = voies.premiere().base;
        if (avant != null && !avant.perdue()) {
            throw new Refuse("une base est deja branchee : l'hote n'en emploie qu'une");
        }
        uneSeuleVoie(brancherLApplication(connexion));
    }

    /** Une seule connexion, donc un appel à la fois : un banc, ou un serveur avant reserverLaBase. */
    private void uneSeuleVoie(Base b) {
        Voies une = new Voies(1);
        une.premiere().base = b;
        voies = une;
    }

    /**
     * Les contrôles du démarrage de la connexion applicative (Base.brancher) ; avec un badge, ceux de
     * Base.brancherAvecLeBadge : la connexion n'est pas membre du rôle du badge, le journal de la base est muet.
     */
    private Base brancherLApplication(Connection x) throws Refuse {
        if (badge == null) {
            return Base.brancher(x, role, List.copyOf(requetes.values()), List.copyOf(ecritures.values()), tempsMax,
                    attendu);
        }
        return Base.brancherAvecLeBadge(x, role, badge, List.copyOf(requetes.values()),
                List.copyOf(ecritures.values()), tempsMax, attendu);
    }

    /** Les contrôles du démarrage sont ceux de brancher. */
    synchronized void ouvrirLaBase(Base.Configuration c) throws Refuse {
        String m = raisonDuMalade();
        if (m != null) {
            throw new Refuse(m);
        }
        if (requetes.isEmpty() && ecritures.isEmpty() && badge == null) {
            throw new Refuse("ce module ne lit ni n'ecrit la base : il n'y a rien a ouvrir");
        }
        if (c == null) {
            throw new Refuse("aucune configuration de la base");
        }
        if (voies.premiere().base != null || configuration != null) {
            throw new Refuse("une base est deja branchee ou ouverte : l'hote n'en emploie qu'une");
        }
        Connection x;
        try {
            x = Base.ouvrir(c, tempsMax, octetsDUneReponse());
        } catch (SQLException e) {
            throw new Refuse("la base ne repond pas, ou refuse la connexion de l'hote (SQLSTATE "
                    + texte(String.valueOf(e.getSQLState())) + ") : l'hote refuse de demarrer");
        } catch (RuntimeException e) {
            throw new Refuse("exception inattendue du pilote pendant l'ouverture de la connexion de l'hote : l'hote"
                    + " refuse de demarrer");
        }
        Base b;
        try {
            b = brancherLApplication(x);
        } catch (Refuse e) {
            Base.fermer(x);
            throw e;
        }
        uneSeuleVoie(b);
        configuration = c;
        empreintesDuDemarrage = b.empreintes();
    }

    /**
     * Le plus d'octets que le pilote peut recevoir pour la réponse d'une requête (sa propriété `maxResultBuffer`) : la
     * plus grande réponse permise d'une lecture du manifeste (Requete.octetsDeLaReponse : le plafond de lignes plus
     * une, chaque valeur au plus long de son type), et au moins 1 Mio, pour les requêtes de contrôle de l'hôte
     * (quelques dizaines de lignes courtes).
     */
    long octetsDUneReponse() {
        long o = 1L << 20;
        for (Requete q : requetes.values()) {
            o = Math.max(o, q.octetsDeLaReponse());
        }
        return o;
    }

    /**
     * Une au plus par voie : sa connexion est perdue avec elle, et rien ne s'y écrit avant qu'une autre l'ait levée.
     */
    record Doute(String route, UUID identite, UUID cle, String transaction, String vie) {
        /**
         * La seconde ligne du journal, sans l'heure : comme Creation.ligne, la clé marquée `?` tant que le doute reste ; `dit`
         * est un des textes de l'hôte (Base.APRES_COUP_*, SANS_RECONNEXION), jamais un message de la base.
         */
        String ligne(String dit) {
            return "ecriture " + texte(route) + " identite " + identite + " cle " + (dit.equals(Base.APRES_COUP_VALIDEE)
                    || dit.equals(Base.APRES_COUP_ANNULEE) ? "" : "?") + cle + " apres coup : " + dit;
        }

        @Override
        public String toString() {
            return "Doute[]";
        }
    }

    static final String SANS_RECONNEXION = "inconnue (l'hote ne se reconnecte plus a la base)";

    private final List<String> lignesApresCoup = new ArrayList<>();

    /** pour le serveur : les secondes lignes à écrire à son journal, rendues une seule fois. */
    List<String> lignesApresCoup() {
        synchronized (lignesApresCoup) {
            if (lignesApresCoup.isEmpty()) {
                return List.of();
            }
            List<String> l = List.copyOf(lignesApresCoup);
            lignesApresCoup.clear();
            return l;
        }
    }

    /**
     * La base d'un appel (baseOuverte). Tant que la base ne répond pas à la reconnexion, il attend la suivante.
     *
     * S'il n'en reste pas la moitié pour l'appel, il ne part pas (503, rien n'est joué) et la connexion rouverte reste
     * pour le suivant. Le doute n'est retiré qu'une fois sa ligne prête : une Error le laisse. Si la connexion se perd
     * pendant la question, elle est reposée sur la suivante, QUESTIONS fois au plus en tout.
     */
    private Object baseDeLAppel(Voie v) {
        v.fin = System.nanoTime() + tempsMax * 1_000_000L;
        Base avant = v.base;
        Object o = baseOuverte(v);
        Doute d = v.doute;
        if (d != null && (o instanceof Base || sansReconnexion != null)) {
            String dit = SANS_RECONNEXION;
            if (o instanceof Base) {
                Base b = (Base) o;
                dit = b.issueApresCoup(d.transaction(), d.vie(), millisecondesAvant(v.fin));
                if (b.perdue()) {
                    o = Issue.de("indisponible", "la connexion a la base s'est perdue avant l'appel : rien n'est joue").en(0);
                    if (dit.equals(Base.APRES_COUP_SANS_REPONSE) && ++v.questions < QUESTIONS) {
                        return o;
                    }
                }
            }
            noterPourLeServeur(d.ligne(dit));
            v.questions = 0;
            v.doute = null;
        }
        if (o == avant && d == null) {
            v.temps = tempsMax;
            return o;
        }
        v.temps = millisecondesAvant(v.fin);
        return o instanceof Base && v.temps < tempsMax / 2 ? Issue.de("indisponible", ROUVERTE_TROP_TARD).en(0) : o;
    }

    /**
     *  La question d'un doute perd sa connexion au plus ce nombre de fois ; ensuite il est écrit, sans réponse.
     */
    static final int QUESTIONS = 3;
    static final String ROUVERTE_TROP_TARD = "la connexion a la base s'est rouverte trop tard pour cet appel : il n'est pas joue, et"
            + " le suivant l'emploiera";

    /** Ce qui reste avant cette heure (System.nanoTime), en ms ; au moins 0. */
    private static long millisecondesAvant(long fin) {
        return Math.max(0, (fin - System.nanoTime()) / 1_000_000L);
    }

    /**
     * Rend une voie. Un écart vu par elle (jamais une panne) arrête tout de suite les autres : l'hôte ne se reconnecte
     * plus, et aucun appel ne se joue ensuite sur une connexion encore ouverte (comme avec une seule connexion). Une
     * exception imprévue du pilote n'est pas un écart (Base.seRouvre) : elle ne perd que sa voie.
     */
    private void rendre(Voies vs, Voie v) {
        try {
            Base b = v.base;
            if (configuration != null && b != null && b.perdue()) {
                noterUnEcart(b);
            }
        } finally {
            vs.rendre(v);
        }
    }

    private void noterUnEcart(Base b) {
        String c = b.cause();
        if (sansReconnexion == null && !Base.seRouvre(c)) {
            sansReconnexion = "la connexion a la base est perdue " + (Base.ECART.equals(c) ? "pour un ecart (un controle"
                    + " ne passe plus)" : "(abandonnee ou fermee par l'hote)") + ", pas pour une panne";
        }
    }

    /**
     * La base d'un appel qui lit, ou une issue de refus. Une base ouverte par l'hôte et perdue pour une panne est
     * rouverte ici ; une base donnée par le banc (brancher) ne l'est jamais.
     */
    private Object baseOuverte(Voie v) {
        Base b = v.base;
        if (b == null) {
            return Issue.de("avant", "aucune base n'est branchee : l'hote minimal ne lit la base que dans le banc de"
                    + " l'etape 4, et n'y ecrit que dans celui de l'etape 6").en(0);
        }
        if (!b.perdue() && sansReconnexion == null) {
            return b;
        }
        if (configuration == null) {
            return Issue.de("avant", "la connexion a la base est perdue (panne, ou etat de la base change depuis le"
                    + " demarrage) : l'hote ne se reconnecte pas ; brancher une connexion neuve").en(0);
        }
        if (b.perdue()) {
            noterUnEcart(b);
        }
        // Perdue, ou refusée avec toutes les autres : elle est à l'hôte, qui ne l'emploiera plus : fermée.
        b.fermer();
        aNous.remove(b.pid());
        if (sansReconnexion != null) {
            return Issue.de("base", sansReconnexion + " : l'hote ne se reconnecte pas apres un ecart ; appel"
                    + " refuse, jusqu'a un nouveau demarrage").en(0);
        }
        Base nb;
        try {
            nb = rouvrir(configuration, octetsDUneReponse(), this::brancherLApplication, empreintesDuDemarrage, v.fin);
        } catch (Refuse e) {
            if (e.panne) {
                v.echec = System.nanoTime();
                return Issue.de("indisponible", e.getMessage()).en(0);
            }
            sansReconnexion = e.getMessage();
            return Issue.de("base", sansReconnexion + " : l'hote ne se reconnecte plus ; appel refuse").en(0);
        }
        if (plusieursServeurs != null && !rejoindre(nb, millisecondesAvant(v.fin))) {
            nb.fermer();
            v.echec = System.nanoTime();
            return Issue.de("indisponible", DEJA_UN_SERVEUR + " : apres la panne, appel refuse ; l'hote reessaiera au prochain"
                    + " appel").en(0);
        }
        v.echec = 0;
        v.base = nb;
        // La connexion rouverte reste, pour l'appel suivant ; celui-ci a trop attendu, il ne part pas.
        return Attentes.echue() ? Issue.de("indisponible", ATTENTE_ECHUE).en(0) : nb;
    }


    /**
     *  une base qui ne se rouvre pas n'est plus redemandée à chaque requête. Un seul pour les trois rôles : une base.
     */
    private final Attentes.Disjoncteur disjoncteur = new Attentes.Disjoncteur(this::noterPourLeServeur);

    static final String ATTENTE_ECHUE = "la requete a attendu " + Attentes.DELAI + " ms sans pouvoir commencer";
    static final String BASE_EN_PAUSE = "la base ne s'est pas rouverte " + Attentes.Disjoncteur.ECHECS + " fois de suite : l'hote ne"
            + " lui demande plus rien pendant " + Attentes.Disjoncteur.PAUSE + " ms";

    /** Ce qui contrôle une connexion rouverte, comme au démarrage. */
    @FunctionalInterface
    private interface Branchement {
        Base brancher(Connection x) throws Refuse;
    }

    /**
     * Rouvre une connexion perdue pour une panne : ouverte et contrôlée comme au démarrage, ses politiques comparées à
     * celles du PREMIER démarrage. Refuse.panne : la base ne répond pas (ou pas à temps, ou n'a plus de place), on
     * réessaiera ; sinon c'est un écart, et l'appelant n'y revient plus. Finie avant `fin` (nanoTime) : l'ouverture
     * par le délai du pilote, les contrôles par le fil de garde, même si la base répond octet par octet.
     */
    private Base rouvrir(Base.Configuration c, long octets, Branchement controles, Map<String, String> attendues, long fin)
            throws Refuse {
        if (!disjoncteur.tenter()) {
            throw new Refuse(BASE_EN_PAUSE, true);
        }
        Connection x;
        try {
            x = Base.ouvrir(c, tempsMax, octets, millisecondesAvant(fin));
        } catch (SQLException e) {
            String etat = String.valueOf(e.getSQLState());
            if (!Base.passagere(e.getSQLState())) {
                throw new Refuse("la base refuse la reconnexion de l'hote (SQLSTATE " + texte(etat) + ")");
            }
            disjoncteur.manquee();
            throw new Refuse("la connexion a la base est perdue (panne) et la base ne repond pas encore (SQLSTATE " + texte(etat)
                    + ") : appel refuse ; l'hote reessaiera au prochain appel", true);
        } catch (RuntimeException e) {
            disjoncteur.manquee();
            throw new Refuse("exception inattendue du pilote pendant la reconnexion de l'hote : appel refuse ; l'hote reessaiera"
                    + " au prochain appel", true);
        }
        java.util.concurrent.ScheduledFuture<?> garde = Attentes.garder(millisecondesAvant(fin), () -> Base.fermer(x));
        Base nb;
        try {
            nb = controles.brancher(x);
        } catch (Refuse e) {
            Base.fermer(x);
            if (!e.panne) {
                throw new Refuse("la reconnexion apres une panne ne passe pas les controles du demarrage (" + e.getMessage() + ")");
            }
            disjoncteur.manquee();
            throw new Refuse("la connexion a la base est perdue (panne) et la base ne repond pas a temps aux controles ("
                    + e.getMessage() + ") : appel refuse ; l'hote reessaiera au prochain appel", true);
        } finally {
            garde.cancel(false);
        }
        disjoncteur.faite();
        if (!nb.empreintes().equals(attendues)) {
            nb.fermer();
            throw new Refuse("apres la panne, le texte d'une politique n'est plus celui du premier demarrage");
        }
        return nb;
    }

    /** Une ligne pour le journal du serveur, que l'hôte n'a pas : prise avec les secondes lignes (lignesApresCoup). */
    private void noterPourLeServeur(String ligne) {
        synchronized (lignesApresCoup) {
            lignesApresCoup.add(ligne);
        }
    }

    /**
     * Pour le serveur, avant de lire quoi que ce soit d'une requête qui aura besoin de la base : vrai si elle serait refusée
     * de toute façon (la pause est ouverte et aucune voie ne marche). Une voie encore bonne sert toujours.
     */
    boolean baseEnPause() {
        if (configuration == null || !disjoncteur.enPause()) {
            return false;
        }
        for (Voie v : voies.toutes) {
            if (v.base != null && !v.base.perdue()) {
                return false;
            }
        }
        return true;
    }

    /** La même question pour une connexion au badge, qui n'emploie que la sienne. */
    boolean badgeEnPause() {
        Base b = baseDuBadge;
        return b != null && b.perdue() && configurationDuBadge != null && disjoncteur.enPause();
    }

    /** Le numéro de cause d'une issue `indisponible`. */
    private static int causeDIndisponible(String detail) {
        return ATTENTE_ECHUE.equals(detail) ? CAUSE_ATTENTE_ECHUE : CAUSE_BASE_EN_PANNE;
    }

    /** L'issue d'un appel qui n'a pas eu de voie à temps. */
    private static Issue sansVoie() {
        return Issue.de("indisponible", ATTENTE_ECHUE).en(0);
    }

    /** Un serveur par base : null tant que reserverLaBase n'a pas été appelée ; vrai si ce serveur en admet d'autres. */
    private volatile Boolean plusieursServeurs;
    /** Les pid des connexions applicatives de ce serveur : les seules qui peuvent tenir le verrou avec lui. */
    private final Set<Integer> aNous = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static final String DEJA_UN_SERVEUR = "un autre serveur sert deja cette base : rien ne controle encore que les deux jouent le"
            + " meme programme (--plusieurs-serveurs pour l'accepter)";

    /**
     * Une connexion rouverte après une panne reprend le verrou de même (baseOuverte) : tant qu'un autre le tient, les
     * appels sont refusés. Les bancs et les commandes de Hote n'appellent pas ceci : ils ne servent personne.
     */
    synchronized void reserverLaBase(boolean plusieurs) throws Refuse {
        Base premiere = voies.premiere().base;
        if (premiere == null) {
            throw new Refuse("aucune base ouverte a reserver");
        }
        if (!reserver(premiere, plusieurs)) {
            throw new Refuse(DEJA_UN_SERVEUR + " : l'hote refuse de demarrer");
        }
        aNous.add(premiere.pid());
        plusieursServeurs = plusieurs;
        if (configuration == null) {
            return;
        }
        Voies vs = new Voies(APPELS);
        vs.premiere().base = premiere;
        try {
            for (int k = 1; k < APPELS; k++) {
                vs.toutes.get(k).base = uneConnexionDePlus();
            }
        } catch (Refuse e) {
            for (int k = 1; k < APPELS && vs.toutes.get(k).base != null; k++) {
                vs.toutes.get(k).base.fermer();
            }
            throw e;
        }
        voies = vs;
    }

    /** La connexion d'une autre voie, au démarrage : mêmes contrôles, mêmes politiques, et sa part du verrou. */
    private Base uneConnexionDePlus() throws Refuse {
        String quoi = "une des " + APPELS + " connexions des appels : ";
        Connection x;
        try {
            x = Base.ouvrir(configuration, tempsMax, octetsDUneReponse());
        } catch (SQLException e) {
            throw new Refuse(quoi + "la base ne repond pas, ou la refuse (SQLSTATE " + texte(String.valueOf(e.getSQLState()))
                    + ") : l'hote refuse de demarrer");
        } catch (RuntimeException e) {
            throw new Refuse(quoi + "exception inattendue du pilote : l'hote refuse de demarrer");
        }
        Base b;
        try {
            b = brancherLApplication(x);
        } catch (Refuse e) {
            Base.fermer(x);
            throw e;
        }
        if (!b.empreintes().equals(empreintesDuDemarrage) || !rejoindre(b, tempsMax + Base.ATTENTE_DU_VERROU + Base.GARDE)) {
            b.fermer();
            throw new Refuse(quoi + "le texte d'une politique a change pendant le demarrage, ou un autre serveur a pris la"
                    + " base : l'hote refuse de demarrer");
        }
        return b;
    }

    /** Le verrou de la base pour une connexion de plus, ou rouverte (Base.rejoindre), en `ms` au plus ; faux : elle est à fermer. */
    private boolean rejoindre(Base b, long ms) {
        aNous.add(b.pid());
        boolean pris;
        java.util.concurrent.ScheduledFuture<?> garde = Attentes.garder(ms, b::fermer);
        try {
            pris = b.rejoindre(!plusieursServeurs, aNous, ms);
        } catch (SQLException e) {
            pris = false;
        } finally {
            garde.cancel(false);
        }
        if (!pris) {
            aNous.remove(b.pid());
        }
        return pris;
    }

    private static boolean reserver(Base b, boolean plusieurs) {
        try {
            return b.reserver(!plusieurs);
        } catch (SQLException e) {
            return false;
        }
    }

    /** Pour le banc : le pid de la connexion de chaque voie, dans l'ordre des voies. */
    List<Integer> pidsDesAppels() {
        return voies.toutes.stream().map(v -> v.base == null ? -1 : v.base.pid()).toList();
    }

    /** Pour le banc : la base de la première voie (son pid, son dernier SQLSTATE), ou null. */
    synchronized Base base() {
        return voies.premiere().base;
    }


    /** Sans lui, aucune suppression n'est jouée ni servie. */
    private volatile boolean reglesControlees;

    boolean reglesControlees() {
        return reglesControlees;
    }

    /**
     * compare le texte des règles de la base ouverte (Base.empreinteDesRegles, sur la connexion applicative) à
     * l'empreinte donnée, celle que la commande `regles` a tirée de schema.sql hors de cette base (empreinteDesRegles) ;
     * refuse si elles diffèrent : l'hôte ne démarre pas. Chaque texte est lu dans la même ligne que l'arbre dont la
     * base le tire, et cet arbre doit être celui que brancher a gardé : le texte contrôlé est donc celui de la règle
     * que chaque appel compare ensuite, même si quelqu'un change les règles pendant le démarrage, aller-retour compris ;
     * une reconnexion exige les mêmes arbres. Ce que cela ne tient pas : l'arbre désigne une table ou une colonne
     * par son numéro, le texte par le nom qu'elle a au moment de la lecture ; un propriétaire qui échangerait deux
     * NOMS le temps de cette lecture ne serait pas vu (raisonné, non joué).
     */
    synchronized void controlerLesRegles(String attendue) throws Refuse {
        String m = raisonDuMalade();
        if (m != null) {
            throw new Refuse(m);
        }
        if (attendue == null || !attendue.matches("[0-9a-f]{64}")) {
            throw new Refuse("empreinte des regles : 64 chiffres hexadecimaux en minuscules");
        }
        Base base = voies.premiere().base;
        if (base == null) {
            throw new Refuse("empreinte des regles donnee, et aucune base n'est ouverte : rien a controler");
        }
        String lue = base.empreinteDesRegles();
        if (!lue.equals(attendue)) {
            throw new Refuse("le texte des regles d'acces de la base n'est pas celui que schema.sql donne : la base a "
                    + lue + ", " + attendue + " etait attendue ; l'hote refuse de demarrer");
        }
        reglesControlees = true;
    }

    /**
     * la commande `regles` : l'empreinte du texte des règles que le schema.sql de ce module donne sur CE PostgreSQL,
     * tirée sans rien demander à la base de l'application : schema.sql, relu et comparé à l'empreinte du manifeste,
     * est joué dans une transaction jamais validée (Base.reglesDuSchema), sur une base vide de ces tables, par un rôle
     * qui peut l'installer. Le nombre se donne ensuite au serveur (`--empreinte-des-regles`).
     */
    private String empreinteDesRegles(Path dossier, Base.Configuration c) throws Refuse {
        if (empreinteDuSchema == null || attendu == null) {
            throw new Refuse("ce module n'a pas de schema.sql de la forme du compilateur : aucune regle a lire");
        }
        byte[] schema = lire(dossier.resolve(NOM_DU_SCHEMA), OCTETS_DU_SCHEMA, NOM_DU_SCHEMA);
        if (!sha256(schema).equals(empreinteDuSchema)) {
            throw new Refuse("schema.sql a change depuis le chargement : aucune empreinte");
        }
        Connection x;
        try {
            x = Base.ouvrirPourLesRegles(c, Base.TEMPS_DU_SCHEMA, 1L << 20);
        } catch (SQLException e) {
            throw new Refuse("la base ne repond pas, ou refuse la connexion (SQLSTATE "
                    + texte(String.valueOf(e.getSQLState())) + ") : aucune empreinte");
        } catch (RuntimeException e) {
            throw new Refuse("exception inattendue du pilote pendant l'ouverture de la connexion : aucune empreinte");
        }
        try {
            return Base.reglesDuSchema(x, schema, attendu);
        } finally {
            Base.fermer(x);
        }
    }

    /** Pour le banc : ferme la connexion que l'hôte a ouverte lui-même (ouvrirLaBase) ; rien pour une base donnée. */
    synchronized void fermerLaBase() {
        for (Voie v : voies.toutes) {
            if (configuration != null && v.base != null) {
                v.base.fermer();
            }
        }
        if (baseDuBadge != null) {
            baseDuBadge.fermer();
        }
        if (etat != null) {
            etat.fermer();
        }
    }


    /** Les noms des écritures que l'hôte fait lui-même pour le badge : jamais ceux d'une route (aucun `/` en tête). */
    static final String ROUTE_DU_COMPTE = "badge:compte";
    static final String ROUTE_DU_REHACHAGE = "badge:rehachage";
    static final int ESSAIS_EN_TOUT = 30;

    /** Les messages du badge : fixes, sans adresse, mot de passe, empreinte ni jeton. */
    static final String REFUSEE = "adresse ou mot de passe refuses (l'hote ne dit pas lequel)";
    static final String LIMITE = "trop d'essais de connexion : reessayer plus tard";
    static final String PLEIN = "trop de sessions ouvertes : reessayer plus tard";
    static final String SANS_BADGE = "ce module n'a pas de badge (manifeste au format 1)";
    static final String SANS_BASE_DU_BADGE = "la connexion du badge n'est pas ouverte, ou n'est plus employee";

    /**
     * Le texte du réhachage, refait par l'hôte depuis la table et les noms de la ligne `badge` (le secret, la clé, le
     * secret) : `UPDATE ONLY "public"."T" SET "secret" = ? WHERE "cle" = ? AND "secret" = ?`, `ONLY` comme une
     * suppression, les valeurs liées. La politique du réhachage (badge$3) s'applique.
     */
    static String requeteDuRehachage(String table, List<Colonne> colonnes) {
        return "UPDATE ONLY \"public\".\"" + table + "\" SET \"" + colonnes.get(0).nom() + "\" = ? WHERE \""
                + colonnes.get(1).nom() + "\" = ? AND \"" + colonnes.get(2).nom() + "\" = ?";
    }

    /**
     * Le message est fixe (ou celui d'un refus de Base, qui ne cite aucune valeur) ; toString ne montre que le genre
     * et la cause.
     *
     * `cause` : un numéro fixe (CAUSE_*), pour le journal de l'hôte (partie 2.12 : « un numéro de cause fixe ») et
     * jamais pour le client : les refus d'une connexion se répondent tous pareil (REFUSEE), le journal seul dit si
     * l'empreinte en base était abîmée (BD45).
     *
     * Ni lui ni les jetons de l'ouverture ne sont montrés par toString.
     */
    record IssueDuBadge(String genre, String message, Sessions.Ouverture ouverture, UUID identite, int cause,
            String appareil) {
        IssueDuBadge(String genre, String message, int cause) {
            this(genre, message, null, null, cause, null);
        }

        IssueDuBadge(String genre, String message, Sessions.Ouverture ouverture, UUID identite, int cause) {
            this(genre, message, ouverture, identite, cause, null);
        }

        @Override
        public String toString() {
            return "IssueDuBadge[" + genre + ", cause " + cause + "]";
        }
    }

    /** Les numéros de cause des issues du badge (le journal ; jamais une valeur). */
    static final int CAUSE_AUCUNE = 0;
    static final int CAUSE_FORME = 1;
    static final int CAUSE_INCONNUE = 2;
    static final int CAUSE_MAUVAIS = 3;
    static final int CAUSE_ABIMEE = 4;
    static final int CAUSE_LIMITEUR = 5;
    static final int CAUSE_SESSIONS = 6;
    static final int CAUSE_BASE = 7;
    static final int CAUSE_INTERDIT = 8;
    static final int CAUSE_AVANT = 9;
    /** la connexion a réussi (`ouverte`), mais le réhachage a échoué : l'empreinte ancienne reste. */
    static final int CAUSE_REHACHAGE_MANQUE = 10;
    static final int CAUSE_SANS_SESSION = 11;
    static final int CAUSE_JETON = 12;
    /** le quota de créations de l'utilisateur est atteint (429). */
    static final int CAUSE_QUOTA = 13;
    /**
     * la cause d'un `interdit` à la création, pour le journal seulement ; le client reçoit toujours le même 403. Tirée
     * du SQLSTATE que la base rend (Base.etatDeLInterdit) : 42501, la règle d'écriture (`WITH CHECK`) ou un droit
     * retiré depuis le démarrage, que rien ne distingue sans relire les droits (non retenue) ; 23505, une clé en
     * double ; 23503, une référence absente ; 23001, `RESTRICT` ; 23502, NOT NULL ; 23514, CHECK ; une autre de la
     * classe 23 (CAUSE_CONTRAINTE). Les quatre dernières ne peuvent venir que d'un schéma changé : l'hôte contrôle
     * chaque valeur avant.
     */
    static final int CAUSE_REGLE = 14;
    static final int CAUSE_CLE_EN_DOUBLE = 15;
    static final int CAUSE_REFERENCE_ABSENTE = 16;
    static final int CAUSE_RESTRICT = 17;
    static final int CAUSE_NON_NULL = 18;
    static final int CAUSE_CHECK = 19;
    static final int CAUSE_CONTRAINTE = 20;
    /**
     * la création a rendu sa clé, et sa validation (COMMIT) a échoué ; le numéro vient de Base.validation, jamais d'un
     * message. 21 : le COMMIT est parti et son issue est inconnue (la réponse perdue, ou une erreur qui ne dit pas un
     * refus) : la base a pu écrire la ligne ; l'issue de la création est `inconnue` (500, ou `malade` si une Error l'a
     * rendu malade) et la ligne du journal donne la clé, marquée `?`. 22 : la base a refusé le COMMIT (rien n'est
     * écrit). 23 : le COMMIT n'est pas parti (rien n'est écrit).
     */
    static final int CAUSE_VALIDATION_INCONNUE = 21;
    static final int CAUSE_VALIDATION_REFUSEE = 22;
    static final int CAUSE_VALIDATION_PAS_PARTIE = 23;
    /**
     * le corps annoncé d'une création n'est pas arrivé (le délai de la tête, la connexion fermée ou coupée avant sa
     * fin), la session et le jeton contrôlés : comptée dans le quota (corpsNonRecu), issue `corps`.
     */
    static final int CAUSE_CORPS_NON_RECU = 24;
    static final String CORPS_NON_RECU = "le corps annonce n'est pas arrive (le delai de la tete, ou la connexion fermee"
            + " ou coupee avant sa fin) : aucune creation, comptee dans le quota";
    /**
     * la création a rendu sa clé, sa validation (COMMIT) a RÉUSSI (Base.VALIDATION_FAITE), puis une Error a rendu
     * l'hôte malade avant qu'il rende la main : la ligne est écrite. L'issue de la création reste celle de l'appel,
     * `rend` (200 et la clé) ; la ligne du journal donne la clé, sans `?`, et ce numéro, qui dit l'Error d'après ;
     * l'hôte refuse ensuite tout appel (503).
     */
    static final int CAUSE_VALIDEE_PUIS_MALADE = 25;
    static final int CAUSE_JOURNAL = 26;
    static final String JOURNAL_REFUSE = "la ligne demandee n'a pas pu s'inscrire au journal : rien n'est joue";
    /**
     * une suppression demandée hors de sa forme : une requête après `?`, un corps annoncé, ou un segment plus long
     * qu'un uuid (issue `forme`, 400) ; comptée dans le quota comme toute suppression.
     */
    static final int CAUSE_FORME_D_UNE_SUPPRESSION = 27;
    /**
     * l'état partagé (sessions, quotas, essais) n'a pas répondu dans son délai (Etat.Panne) : la requête est refusée
     * (503, issue `etat`), rien n'est admis sans lui.
     */
    static final int CAUSE_ETAT = 28;
    /**
     * les deux causes d'une issue `indisponible` (503) : rien n'a été joué, réessayer est sans danger. 40 : la requête
     * a attendu trop longtemps son tour ; 41 : la base ne se rouvre pas, ou est en pause.
     */
    static final int CAUSE_ATTENTE_ECHUE = 40;
    static final int CAUSE_BASE_EN_PANNE = 41;
    /**
     *  une déconnexion où la base n'a fermé aucune session, et où celle du cookie vit toujours (503, jamais 401).
     */
    static final int CAUSE_SESSION_RESTEE = 50;
    static final String SESSION_RESTEE = "la base n'a ferme aucune session, et celle de ce cookie est toujours ouverte";

    static int causeDeLInterdit(String etat) {
        if (etat == null) {
            return CAUSE_CONTRAINTE;
        }
        switch (etat) {
            case "42501":
                return CAUSE_REGLE;
            case "23505":
                return CAUSE_CLE_EN_DOUBLE;
            case "23503":
                return CAUSE_REFERENCE_ABSENTE;
            case "23001":
                return CAUSE_RESTRICT;
            case "23502":
                return CAUSE_NON_NULL;
            case "23514":
                return CAUSE_CHECK;
            default:
                return CAUSE_CONTRAINTE;
        }
    }

    static final int CREATIONS_PAR_HEURE = 60;
    static final long FENETRE_DU_QUOTA = 3_600_000L;
    /** Le message du quota : fixe, sans identité. */
    static final String QUOTA_ATTEINT = "trop de creations et de suppressions dans l'heure pour cet utilisateur : reessayer"
            + " plus tard";
    /**
     * Au plus ce nombre de pages par utilisateur dans FENETRE_DU_QUOTA, une constante : une page toutes les 12
     * secondes sans arrêt, 6 000 lignes par heure ; au pire (2 s chacune, le temps maximal par défaut), 10 minutes par
     * heure d'un lecteur. Une requête refusée par le module (400) coûte une place dans le compteur de son genre : elle
     * a demandé une instance, comme une autre.
     */
    static final int LECTURES_PAR_HEURE = 300;
    static final String QUOTA_DES_LECTURES_ATTEINT = "trop de lectures dans l'heure pour cet utilisateur : reessayer plus tard";

    /**
     * le limiteur des connexions, deux fenêtres glissantes : au plus `parAdresse` essais par adresse (suivie par
     * l'empreinte SHA-256 de sa forme, jamais en clair) dans la fenêtre de la ligne `badge` (`fenetre` : une minute ou
     * une heure), et au plus `enTout` essais en tout dans une fenêtre d'UNE minute, toujours (« 30 essais par minute
     * en tout », même avec `per hour`) ; un essai refusé n'est pas compté. L'horloge est donnée, en millisecondes qui
     * ne reculent pas (System.nanoTime pour l'hôte ; une autre pour le banc).
     */
    static class Limiteur {
        /** la fenêtre du plafond en tout, une minute quelle que soit celle de la ligne `badge`. */
        static final long FENETRE_EN_TOUT = 60_000L;
        private final java.util.function.LongSupplier horloge;
        private final int parAdresse;
        private final int enTout;
        private final long fenetre;
        private final Deque<Long> tous = new ArrayDeque<>();
        private final Map<String, Deque<Long>> parCle = new HashMap<>();

        Limiteur(java.util.function.LongSupplier horloge, int parAdresse, int enTout, long fenetre) {
            if (horloge == null || parAdresse < 1 || enTout < 1 || fenetre < 1) {
                throw new IllegalArgumentException("limiteur : horloge absente, ou plafond ou fenetre de moins de 1");
            }
            this.horloge = horloge;
            this.parAdresse = parAdresse;
            this.enTout = enTout;
            this.fenetre = fenetre;
        }

        /**
         * pour Etat.LimiteurEnBase : une place dans l'un des deux plafonds en tout, comptée tout de suite (son instant est
         * rendu, pour rendreEnTout), ou null s'il est atteint.
         */
        synchronized Long reserverEnTout(boolean appareil) {
            if (!(appareil ? aDeLaPlacePourLesAppareils() : aDeLaPlace())) {
                return null;
            }
            Long t = horloge.getAsLong();
            (appareil ? appareilsEnTout : tous).addLast(t);
            return t;
        }

        synchronized void rendreEnTout(boolean appareil, Long t) {
            (appareil ? appareilsEnTout : tous).removeLastOccurrence(t);
        }

        /** Vrai si l'essai de cette clé est admis (il est alors compté) ; faux s'il dépasse une limite. */
        synchronized boolean essayer(String cle) {
            long t = horloge.getAsLong();
            while (!tous.isEmpty() && t - tous.peekFirst() >= FENETRE_EN_TOUT) {
                tous.pollFirst();
            }
            parCle.values().removeIf(d -> {
                while (!d.isEmpty() && t - d.peekFirst() >= fenetre) {
                    d.pollFirst();
                }
                return d.isEmpty();
            });
            Deque<Long> d = parCle.get(cle);
            if (tous.size() >= enTout || d != null && d.size() >= parAdresse) {
                return false;
            }
            if (d == null) {
                d = new ArrayDeque<>();
                parCle.put(cle, d);
            }
            d.addLast(t);
            tous.addLast(t);
            return true;
        }

        /**
         * Le serveur le demande après tous les contrôles de la tête et avant de lire le corps : une requête dont l'origine
         * est refusée n'arrive jamais ici, et celle-ci ne remplit pas le seau.
         */
        synchronized boolean aDeLaPlace() {
            long t = horloge.getAsLong();
            while (!tous.isEmpty() && t - tous.peekFirst() >= FENETRE_EN_TOUT) {
                tous.pollFirst();
            }
            return tous.size() < enTout;
        }

        /**
         * Refusé par sa file ou par ce plafond : faux, rien n'est compté, et l'essai ne passe pas par l'autre voie (échec
         * fermé). Une file vide sort ; comme les adresses, au plus `enTout` files naissent par minute.
         */
        synchronized boolean essayerParLAppareil(String cle) {
            long t = horloge.getAsLong();
            while (!appareilsEnTout.isEmpty() && t - appareilsEnTout.peekFirst() >= FENETRE_EN_TOUT) {
                appareilsEnTout.pollFirst();
            }
            parAppareil.values().removeIf(d -> {
                while (!d.isEmpty() && t - d.peekFirst() >= fenetre) {
                    d.pollFirst();
                }
                return d.isEmpty();
            });
            Deque<Long> d = parAppareil.get(cle);
            if (appareilsEnTout.size() >= enTout || d != null && d.size() >= parAdresse) {
                return false;
            }
            if (d == null) {
                d = new ArrayDeque<>();
                parAppareil.put(cle, d);
            }
            d.addLast(t);
            appareilsEnTout.addLast(t);
            return true;
        }

        synchronized boolean aDeLaPlacePourLesAppareils() {
            long t = horloge.getAsLong();
            while (!appareilsEnTout.isEmpty() && t - appareilsEnTout.peekFirst() >= FENETRE_EN_TOUT) {
                appareilsEnTout.pollFirst();
            }
            return appareilsEnTout.size() < enTout;
        }

        synchronized void transmettre(String ancienne, String neuve) {
            Deque<Long> d = parAppareil.remove(ancienne);
            if (d != null && !d.isEmpty()) {
                parAppareil.put(neuve, d);
            }
        }

        private final Map<String, Deque<Long>> parAppareil = new HashMap<>();
        private final Deque<Long> appareilsEnTout = new ArrayDeque<>();

        /** Pour le banc : les essais comptés dans le plafond en tout de la voie des appareils, encore dans sa fenêtre. */
        synchronized int parLesAppareils() {
            aDeLaPlacePourLesAppareils();
            return appareilsEnTout.size();
        }

        /** Pour le banc : le nombre d'adresses suivies. */
        synchronized int suivies() {
            return parCle.size();
        }

        /** Pour le banc : les essais comptés dans le plafond en tout, encore dans sa fenêtre. */
        synchronized int enTout() {
            aDeLaPlace();
            return tous.size();
        }
    }

    /**
     * Une identité sort dès que sa file est vide : au plus une file par utilisateur qui a créé dans l'heure. L'horloge
     * est donnée, en millisecondes qui ne reculent pas.
     */
    static class Quota {
        private final java.util.function.LongSupplier horloge;
        private final int plafond;
        private final long fenetre;
        private final Map<UUID, Deque<Long>> parIdentite = new HashMap<>();

        Quota(java.util.function.LongSupplier horloge, int plafond, long fenetre) {
            if (horloge == null || plafond < 1 || fenetre < 1) {
                throw new IllegalArgumentException("quota : horloge absente, ou plafond ou fenetre de moins de 1");
            }
            this.horloge = horloge;
            this.plafond = plafond;
            this.fenetre = fenetre;
        }

        private void purger(long t) {
            parIdentite.values().removeIf(d -> {
                while (!d.isEmpty() && t - d.peekFirst() >= fenetre) {
                    d.pollFirst();
                }
                return d.isEmpty();
            });
        }

        /** Vrai si cette identité peut encore créer dans la fenêtre ; RIEN n'est compté (le serveur, avant le corps). */
        synchronized boolean aDeLaPlace(UUID identite) {
            purger(horloge.getAsLong());
            Deque<Long> d = parIdentite.get(identite);
            return d == null || d.size() < plafond;
        }

        /** Vrai si la création est admise (elle est alors comptée) ; faux au plafond, et rien n'est compté. */
        synchronized boolean essayer(UUID identite) {
            long t = horloge.getAsLong();
            purger(t);
            Deque<Long> d = parIdentite.get(identite);
            if (d != null && d.size() >= plafond) {
                return false;
            }
            if (d == null) {
                d = new ArrayDeque<>();
                parIdentite.put(identite, d);
            }
            d.addLast(t);
            return true;
        }

        /** Pour le banc : les créations de cette identité encore dans la fenêtre. */
        synchronized int de(UUID identite) {
            purger(horloge.getAsLong());
            Deque<Long> d = parIdentite.get(identite);
            return d == null ? 0 : d.size();
        }

        /** Pour le banc : le nombre d'identités suivies. */
        synchronized int suivies() {
            purger(horloge.getAsLong());
            return parIdentite.size();
        }
    }

    /**
     * Pour chacun : l'empreinte SHA-256 de son jeton (jamais le jeton), la clé du limiteur de l'adresse qu'il a
     * connectée (l'empreinte de sa forme, jamais l'adresse), et sa pose, à l'heure murale et au compteur monotone ; il
     * vit DUREE si les deux le disent. Au plus EN_TOUT jetons en tout et PAR_ADRESSE par adresse : au-delà, le plus
     * ancien sort. Un jeton sert une fois : la connexion qu'il a aidée le retire et en pose un neuf.
     */
    static class Appareils {
        static final long DUREE = 30L * 24 * 60 * 60 * 1000;
        static final int EN_TOUT = 1000;
        static final int PAR_ADRESSE = 5;

        private record Appareil(String adresse, long pose, long poseM) {
        }

        private final java.time.Clock horloge;
        private final java.util.function.LongSupplier monotone;
        private final java.security.SecureRandom alea = new java.security.SecureRandom();
        /** Dans l'ordre des poses : le premier est le plus ancien. */
        private final Map<String, Appareil> parEmpreinte = new LinkedHashMap<>();

        Appareils(java.time.Clock horloge, java.util.function.LongSupplier monotone) {
            if (horloge == null || monotone == null) {
                throw new IllegalArgumentException("appareils : horloge absente (null)");
            }
            this.horloge = horloge;
            this.monotone = monotone;
        }

        private static boolean vit(Appareil x, long t, long m) {
            return t >= x.pose() && t - x.pose() < DUREE && m - x.poseM() >= 0 && m - x.poseM() < DUREE;
        }

        private void purger(long t, long m) {
            parEmpreinte.values().removeIf(x -> !vit(x, t, m));
        }

        static String empreinte(String jeton) {
            return sha256(jeton.getBytes(StandardCharsets.US_ASCII));
        }

        /** L'empreinte de ce jeton s'il est posé, vivant, et lié à cette adresse (sa clé du limiteur) ; sinon null. */
        synchronized String valide(String jeton, String adresse) {
            if (!Sessions.bienForme(jeton) || adresse == null) {
                return null;
            }
            purger(horloge.millis(), monotone.getAsLong());
            String e = empreinte(jeton);
            Appareil x = parEmpreinte.get(e);
            return x != null && x.adresse().equals(adresse) ? e : null;
        }

        /** Les empreintes des jetons qui aident une connexion en ce moment. */
        private final Set<String> pris = new java.util.HashSet<>();

        /**
         * comme valide, mais pour une seule connexion à la fois ; null aussi si une autre s'en sert en ce moment (elle
         * passe alors par la voie de l'adresse). À rendre (rendre) quoi qu'il arrive.
         */
        synchronized String prendre(String jeton, String adresse) {
            String e = valide(jeton, adresse);
            return e != null && pris.add(e) ? e : null;
        }

        synchronized void rendre(String empreinte) {
            pris.remove(empreinte);
        }

        synchronized boolean connu(String jeton) {
            if (!Sessions.bienForme(jeton)) {
                return false;
            }
            purger(horloge.millis(), monotone.getAsLong());
            return parEmpreinte.containsKey(empreinte(jeton));
        }

        /** Pose un jeton neuf pour cette adresse (sa clé du limiteur) et le rend ; le plus ancien sort aux plafonds. */
        synchronized String poser(String adresse) {
            long t = horloge.millis();
            long m = monotone.getAsLong();
            purger(t, m);
            int n = 0;
            for (Appareil x : parEmpreinte.values()) {
                n += x.adresse().equals(adresse) ? 1 : 0;
            }
            for (java.util.Iterator<Appareil> i = parEmpreinte.values().iterator(); i.hasNext() && n >= PAR_ADRESSE;) {
                if (i.next().adresse().equals(adresse)) {
                    i.remove();
                    n--;
                }
            }
            while (parEmpreinte.size() >= EN_TOUT) {
                parEmpreinte.remove(parEmpreinte.keySet().iterator().next());
            }
            String jeton;
            String e;
            do {
                byte[] o = new byte[Sessions.OCTETS_D_UN_JETON];
                alea.nextBytes(o);
                jeton = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(o);
                java.util.Arrays.fill(o, (byte) 0);
                e = empreinte(jeton);
            } while (parEmpreinte.containsKey(e));
            parEmpreinte.put(e, new Appareil(adresse, t, m));
            return jeton;
        }

        synchronized void retirer(String empreinte) {
            parEmpreinte.remove(empreinte);
        }

        /** Les jetons posés et vivants. */
        synchronized int poses() {
            purger(horloge.millis(), monotone.getAsLong());
            return parEmpreinte.size();
        }
    }

    /** Le CHECK de la base dit la même chose (GenerateurSql). */
    static String adresse(byte[] o) {
        if (o == null || o.length < 3 || o.length > EMAIL_MAX) {
            return null;
        }
        StringBuilder b = new StringBuilder(o.length);
        for (byte x : o) {
            // Un octet hors de l'ASCII est négatif : refusé ici aussi.
            if (x < 0x21 || x > 0x7E) {
                return null;
            }
            b.append((char) (x >= 'A' && x <= 'Z' ? x + ('a' - 'A') : x));
        }
        String a = b.toString();
        return a.indexOf('@') >= 1 && !a.endsWith("@") ? a : null;
    }

    /** La clé du limiteur pour une adresse admise : l'empreinte SHA-256 de sa forme, en hexadécimal ; `-` sans adresse. */
    private static String cleDuLimiteur(String adresse) {
        return adresse == null ? "-" : sha256(adresse.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * ouvre la connexion du badge, par son propre rôle de connexion (membre du rôle du badge), et la contrôle
     * (Base.brancherLeBadge). Une seule.
     */
    synchronized void ouvrirLeBadge(Base.Configuration c) throws Refuse {
        String m = raisonDuMalade();
        if (m != null) {
            throw new Refuse(m);
        }
        if (badge == null) {
            throw new Refuse(SANS_BADGE);
        }
        if (c == null) {
            throw new Refuse("aucune configuration de la base du badge");
        }
        if (baseDuBadge != null) {
            throw new Refuse("la connexion du badge est deja ouverte : l'hote n'en emploie qu'une");
        }
        Connection x;
        try {
            x = Base.ouvrir(c, tempsMax, 1L << 20);
        } catch (SQLException e) {
            throw new Refuse("la base ne repond pas, ou refuse la connexion du badge (SQLSTATE "
                    + texte(String.valueOf(e.getSQLState())) + ") : l'hote refuse de demarrer");
        } catch (RuntimeException e) {
            throw new Refuse("exception inattendue du pilote pendant l'ouverture de la connexion du badge : l'hote refuse"
                    + " de demarrer");
        }
        try {
            baseDuBadge = brancherLeBadge(x);
        } catch (Refuse e) {
            Base.fermer(x);
            throw e;
        }
        empreintesDuBadge = baseDuBadge.empreintes();
        configurationDuBadge = c;
    }

    private Base brancherLeBadge(Connection x) throws Refuse {
        return Base.brancherLeBadge(x, badge, role, recherche, tempsMax, attendu);
    }

    /**
     * La connexion du badge, sous verrouDuBadge : celle qui marche, ou rouverte après une panne. Un écart ou une réouverture refusée ferment pour de
     * bon.
     */
    private Base leBadge() throws Base.Refus {
        Base b = baseDuBadge;
        if (b != null && !b.perdue()) {
            return b;
        }
        if (b == null || configurationDuBadge == null || badgeSansReconnexion != null || !Base.seRouvre(b.cause())) {
            throw new Base.Refus("base", badgeSansReconnexion == null ? SANS_BASE_DU_BADGE : badgeSansReconnexion);
        }
        b.fermer();
        Base nb;
        long fin = System.nanoTime() + tempsMax * 1_000_000L;
        try {
            nb = rouvrir(configurationDuBadge, 1L << 20, this::brancherLeBadge, empreintesDuBadge, fin);
        } catch (Refuse e) {
            if (!e.panne) {
                badgeSansReconnexion = e.getMessage();
            }
            throw new Base.Refus(e.panne ? "indisponible" : "base", e.getMessage());
        }
        baseDuBadge = nb;
        if (Attentes.echue() || millisecondesAvant(fin) < tempsMax / 2) {
            throw new Base.Refus("indisponible", Attentes.echue() ? ATTENTE_ECHUE : ROUVERTE_TROP_TARD);
        }
        return nb;
    }

    /** l'état partagé, dans la base ; null tant qu'ouvrirLEtat n'a pas été appelée (la mémoire : les bancs). */
    private volatile Etat etat;

    /**
     * ouvre la connexion de l'état partagé, par son propre rôle de connexion (membre du seul rôle `<role>_etat`), la
     * contrôle, et met sessions, quotas, essais et jetons d'appareil dans la base. Avant toute requête : ce que la
     * mémoire portait déjà est perdu. Le serveur refuse un module avec badge sans elle (Serveur.demarrer).
     */
    synchronized void ouvrirLEtat(Base.Configuration c) throws Refuse {
        String m = raisonDuMalade();
        if (m != null) {
            throw new Refuse(m);
        }
        if (badge == null) {
            throw new Refuse(SANS_BADGE);
        }
        if (c == null || etat != null) {
            throw new Refuse(c == null ? "aucune configuration de la base de l'etat partage" : "l'etat partage est deja ouvert");
        }
        Etat e = new Etat(c, role, badge.role(), disjoncteur);
        java.time.Duration absolue = java.time.Duration.ofMillis(badge.session());
        java.time.Duration inactivite = java.time.Duration.ofMillis(badge.inactivite());
        sessions = e.sessions(absolue, inactivite, Sessions.PAR_UTILISATEUR);
        limiteur = e.limiteur(badge.essais(), ESSAIS_EN_TOUT, badge.fenetre(), badge.session(), badge.inactivite());
        appareils = e.appareils();
        quota = e.quota("ecriture", CREATIONS_PAR_HEURE, FENETRE_DU_QUOTA);
        quotaDesLectures = e.quota("lecture", LECTURES_PAR_HEURE, FENETRE_DU_QUOTA);
        etat = e;
    }

    /** Vrai si cet hôte peut servir des sessions : l'état partagé est ouvert, ou il est chargé pour un banc. */
    boolean etatPret() {
        return etat != null || banc;
    }

    /**
     * Pour le banc seulement : la connexion du badge (son pid), ou null ; null aussi sur un hôte qui n'est pas chargé
     * pour un banc (Hote.charger : le serveur, la ligne de commande).
     */
    synchronized Base baseDuBadge() {
        return banc ? baseDuBadge : null;
    }

    /**
     * Pour le banc seulement : le magasin des sessions, les empreintes, le limiteur (null sans badge) ; null sur un
     * hôte qui n'est pas chargé pour un banc : ni le serveur ni la ligne de commande ne peuvent fabriquer une session
     * pour une identité de leur choix (Sessions.ouvrir n'est appelée, dans l'hôte, que par connecter).
     */
    Sessions sessions() {
        return banc ? sessions : null;
    }

    Empreintes empreintes() {
        return banc ? empreintes : null;
    }

    Limiteur limiteur() {
        return banc ? limiteur : null;
    }

    /** pour le banc seulement : le quota de créations (null sans badge, ou hors du banc). */
    Quota quota() {
        return banc ? quota : null;
    }

    /** pour le banc seulement : celui des lectures. */
    Quota quotaDesLectures() {
        return banc ? quotaDesLectures : null;
    }

    /** Le nombre de réhachages faits et manqués depuis le chargement (le banc ; jamais une valeur). */
    private final java.util.concurrent.atomic.AtomicLong rehachages = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong rehachagesManques = new java.util.concurrent.atomic.AtomicLong();

    long rehachages() {
        return rehachages.get();
    }

    long rehachagesManques() {
        return rehachagesManques.get();
    }

    /**
     * la connexion, sans HTTP : dans cet ordre, le limiteur (avant toute lecture de la base et tout calcul ; une
     * adresse hors de sa forme compte aussi) ; la forme de l'adresse et celle du mot de passe ; le plafond des
     * sessions ; la recherche de l'adresse sur la connexion du badge ; la vérification de l'empreinte, toujours un
     * calcul (l'empreinte factice pour une adresse sans compte) ; le réhachage si l'empreinte n'est pas aux paramètres
     * courants, qui ne remplace que l'empreinte vérifiée ; une session. Ni l'adresse ni le mot de passe n'entrent dans
     * l'issue ni dans un message ; les octets donnés restent à l'appelant, qui les efface.
     */
    IssueDuBadge connecter(byte[] courriel, byte[] motDePasse) {
        return connecter(courriel, motDePasse, null, null);
    }

    IssueDuBadge connecter(byte[] courriel, byte[] motDePasse, String appareil, String presentee) {
        String m = raisonDuMalade();
        if (m != null) {
            return new IssueDuBadge("malade", m, CAUSE_AVANT);
        }
        if (badge == null) {
            return new IssueDuBadge("avant", SANS_BADGE, CAUSE_AVANT);
        }
        String a = adresse(courriel);
        String cleA = cleDuLimiteur(a);
        String deLAppareil = a == null ? null : appareils.prendre(appareil, cleA);
        try {
            return connecter(a, cleA, motDePasse, deLAppareil, presentee);
        } finally {
            appareils.rendre(deLAppareil);
        }
    }

    private IssueDuBadge connecter(String a, String cleA, byte[] motDePasse, String deLAppareil, String presentee) {
        if (!(deLAppareil != null ? limiteur.essayerParLAppareil(deLAppareil) : limiteur.essayer(cleA))) {
            return new IssueDuBadge("limite", LIMITE, CAUSE_LIMITEUR);
        }
        if (a == null || empreintes.faute(motDePasse) != null) {
            return new IssueDuBadge("refusee", REFUSEE, CAUSE_FORME);
        }
        if (sessions.pleine()) {
            return new IssueDuBadge("limite", PLEIN, CAUSE_SESSIONS);
        }
        Object[] ligne;
        try {
            ligne = chercherLeCompte(a);
        } catch (Base.Refus r) {
            return r.genre.equals("indisponible") ? new IssueDuBadge(r.genre, r.getMessage(), causeDIndisponible(r.getMessage()))
                    : new IssueDuBadge("base", r.getMessage(), CAUSE_BASE);
        }
        String stocke = ligne == null ? null : (String) ligne[1];
        Empreintes.Verdict v = calculer(() -> empreintes.verifier(motDePasse, stocke));
        if (v == null) {
            return new IssueDuBadge("indisponible", ATTENTE_ECHUE, CAUSE_ATTENTE_ECHUE);
        }
        if (v != Empreintes.Verdict.BON) {
            return new IssueDuBadge("refusee", REFUSEE, v == Empreintes.Verdict.INCONNU ? CAUSE_INCONNUE
                    : v == Empreintes.Verdict.ABIMEE ? CAUSE_ABIMEE : CAUSE_MAUVAIS);
        }
        UUID identite = (UUID) ligne[0];
        boolean refaite = !empreintes.aRefaire(stocke) || rehacher(identite, a, stocke, motDePasse);
        // Condition 4 : la session que la requête présente, si elle vit, se ferme avant l'ouverture d'une autre.
        Sessions.Badge ancienne = presentee == null ? null : sessions.trouver(presentee);
        if (ancienne != null) {
            fermerPuisAttendre(() -> sessions.fermer(ancienne) ? 1 : 0, x -> x.cookie.equals(presentee));
        }
        Sessions.Ouverture o = sessions.ouvrir(identite);
        if (o == null) {
            return new IssueDuBadge("limite", PLEIN, CAUSE_SESSIONS);
        }
        if (deLAppareil != null) {
            appareils.retirer(deLAppareil);
        }
        String neuf = appareils.poser(cleA);
        if (deLAppareil != null) {
            limiteur.transmettre(deLAppareil, Appareils.empreinte(neuf));
        }
        // un réhachage manqué ne refuse pas la connexion, mais le journal le dit, par un numéro fixe.
        return new IssueDuBadge("ouverte", "session ouverte", o, identite, refaite ? CAUSE_AUCUNE
                : CAUSE_REHACHAGE_MANQUE, neuf);
    }

    /** La ligne du compte de cette adresse, ou null : une transaction sur la connexion du badge, seule sous son verrou. */
    private Object[] chercherLeCompte(String adresse) throws Base.Refus {
        java.util.concurrent.locks.ReentrantLock verrou = verrouDuBadge; // SELECT, seul
        if (!Attentes.prendre(verrou)) {
            throw new Base.Refus("indisponible", ATTENTE_ECHUE);
        }
        try {
            Base b = leBadge();
            b.commencer("", System.nanoTime() + tempsMax * 1_000_000L);
            try {
                return b.chercher(recherche, adresse);
            } finally {
                b.finir();
            }
        } finally {
            verrou.unlock();
        }
    }

    /**
     * le réhachage, juste après une connexion réussie : une empreinte neuve, aux paramètres courants. Un échec
     * n'empêche pas la connexion : il est compté (rehachagesManques), l'empreinte ancienne reste, refaite à la
     * connexion suivante, et la connexion le dit par CAUSE_REHACHAGE_MANQUE, sans valeur. Rend vrai si l'empreinte est
     * refaite.
     */
    private boolean rehacher(UUID identite, String adresse, String verifiee, byte[] motDePasse) {
        Base avant = baseDuBadge;
        if (avant == null || avant.perdue()) {
            rehachagesManques.incrementAndGet();
            return false;
        }
        String neuve = calculer(() -> empreintes.hacher(motDePasse));
        if (neuve == null) {
            rehachagesManques.incrementAndGet();
            return false;
        }
        try {
            ecrireAuBadge(rehachage, new Object[] {neuve, identite, verifiee}, adresse);
            rehachages.incrementAndGet();
            return true;
        } catch (Base.Refus r) {
            rehachagesManques.incrementAndGet();
            return false;
        }
    }

    /** Une écriture de l'hôte sur la connexion du badge (un compte, un réhachage), validée ; seule sous son verrou. */
    private void ecrireAuBadge(EcritureDeRoute e, Object[] valeurs, String adresse) throws Base.Refus {
        java.util.concurrent.locks.ReentrantLock verrou = verrouDuBadge; // INSERT ou UPDATE, seul
        if (!Attentes.prendre(verrou)) {
            throw new Base.Refus("indisponible", ATTENTE_ECHUE);
        }
        try {
            Base b = leBadge();
            b.commencerUneEcriture("", System.nanoTime() + tempsMax * 1_000_000L);
            try {
                b.ecrireLeBadge(e, valeurs, adresse);
            } catch (Base.Refus r) {
                b.finir();
                throw r;
            }
            b.valider();
        } finally {
            verrou.unlock();
        }
    }

    // fermer une session et jouer un appel peuvent se croiser. Un appel se déclare en cours APRÈS avoir sa voie, puis relit
    // sa session ; une fermeture ferme, puis attend la fin des appels déjà déclarés. Quand elle rend la main, plus aucun
    // appel de cette session ne court ni ne partira SUR CE SERVEUR. Sur un autre, qui lit la même base, un appel déjà parti
    // finit (son temps maximal et la grâce), et aucun ne part ensuite.

    /** Un appel servi, en cours au nom d'une session. */
    private static final class Appel {
        final UUID identite;
        final String cookie;
        final Thread fil = Thread.currentThread();

        Appel(UUID identite, String cookie) {
            this.identite = identite;
            this.cookie = cookie;
        }
    }

    private final Set<Appel> enCours = new java.util.HashSet<>();

    /** L'appel déclaré, ou null si cette session n'est plus ouverte pour cette identité ; ne compte pas d'usage. */
    private Appel declarer(String cookie, UUID identite) {
        // déclaré D'ABORD, la session relue ENSUITE, hors du verrou (la base peut être lente, et tous l'attendraient). Qui la
        // trouve ouverte l'a lue avant qu'elle se ferme, donc s'est déclaré avant : la fermeture, qui regarde les appels après
        // avoir fermé, l'attend.
        Appel a = new Appel(identite, cookie);
        synchronized (enCours) {
            enCours.add(a);
        }
        boolean ouverte = false;
        try {
            Sessions.Badge s = sessions.chercher(cookie);
            ouverte = s != null && s.identite().equals(identite);
            return ouverte ? a : null;
        } finally {
            if (!ouverte) {
                retirer(a);
            }
        }
    }

    private void retirer(Appel a) {
        if (a != null) {
            synchronized (enCours) {
                enCours.remove(a);
                enCours.notifyAll();
            }
        }
    }

    /** Ferme, puis attend les appels déjà en cours que `lesquels` désigne (chacun a son temps maximal) ; rend le nombre fermé. */
    private int fermerPuisAttendre(java.util.function.IntSupplier fermeture, java.util.function.Predicate<Appel> lesquels) {
        boolean interrompu = false;
        int n = fermeture.getAsInt();
        synchronized (enCours) {
            List<Appel> attendus = enCours.stream().filter(lesquels).filter(a -> a.fil != Thread.currentThread()).toList();
            while (!java.util.Collections.disjoint(enCours, attendus)) {
                try {
                    enCours.wait();
                } catch (InterruptedException e) {
                    interrompu = true;
                }
            }
            if (interrompu) {
                Thread.currentThread().interrupt();
            }
            return n;
        }
    }

    /** la déconnexion d'un jeton de session ; `fermee`, ou `refusee` si le jeton n'ouvre aucune session. */
    IssueDuBadge deconnecter(String jeton) {
        if (badge == null) {
            return new IssueDuBadge("avant", SANS_BADGE, CAUSE_AVANT);
        }
        Sessions.Badge s = sessions.trouver(jeton);
        if (s == null || fermerPuisAttendre(() -> sessions.fermer(s) ? 1 : 0, x -> x.cookie.equals(jeton)) == 0) {
            return new IssueDuBadge("refusee", "aucune session ouverte pour ce jeton", CAUSE_AVANT);
        }
        return new IssueDuBadge("fermee", "session fermee", CAUSE_AUCUNE);
    }

    /**
     * ferme toutes les sessions de cette identité, et rend leur nombre (0 pour un hôte sans ligne badge). Tout
     * changement de mot de passe à venir doit l'appeler ; la commande `fermer` du serveur aussi
     * (fermerLesSessionsDeLAdresse).
     */
    int fermerLesSessionsDe(UUID identite) {
        if (identite == null) {
            throw new IllegalArgumentException("identite absente (null)");
        }
        return sessions == null ? 0 : fermerPuisAttendre(() -> sessions.fermerToutesDe(identite),
                x -> x.identite.equals(identite));
    }

    /**
     * l'issue d'une commande de révocation : `fermees` (le nombre de sessions fermées, 0 compris), `forme` (l'adresse
     * est mal formée), `inconnue` (aucun compte de cette adresse), `base` (la base ne répond pas), `avant` (pas de
     * badge), `malade`. Ni l'adresse ni l'identité n'y sont.
     */
    record Fermeture(String genre, int nombre) {
    }

    /**
     * L'adresse est mise sous sa forme et cherchée sur la connexion du badge, comme par une connexion, mais sans mot
     * de passe et sans toucher au limiteur : une fermeture n'est jamais refusée parce que quelqu'un essaie des mots de
     * passe. Sans base : `base`.
     */
    Fermeture fermerLesSessionsDeLAdresse(byte[] courriel) {
        if (estMalade()) {
            return new Fermeture("malade", 0);
        }
        if (badge == null) {
            return new Fermeture("avant", 0);
        }
        String a = adresse(courriel);
        if (a == null) {
            return new Fermeture("forme", 0);
        }
        Object[] ligne;
        try {
            ligne = chercherLeCompte(a);
            return ligne == null ? new Fermeture("inconnue", 0)
                    : new Fermeture("fermees", fermerLesSessionsDe((UUID) ligne[0]));
        } catch (Base.Refus | Etat.Panne r) {
            return new Fermeture("base", 0);
        }
    }

    /** ferme toutes les sessions de tous les comptes, sur tous les serveurs de la base ; rend leur nombre. */
    Fermeture fermerToutesLesSessions() {
        if (sessions == null) {
            return new Fermeture("avant", 0);
        }
        try {
            return new Fermeture("fermees", fermerPuisAttendre(sessions::fermerTout, x -> true));
        } catch (Etat.Panne e) {
            return new Fermeture("base", 0);
        }
    }


    /** Vrai si le manifeste a une ligne `badge` : le serveur sert alors les trois routes fixes. */
    boolean aUnBadge() {
        return badge != null;
    }

    /** BD72 : les instances du module faites depuis le chargement (un nombre ; aucune valeur). */
    long instanciations() {
        return instanciations.get();
    }

    /**
     * le plafond du corps de `POST /badge/login`, refait comme celui d'une route qui écrit (octetsDuCorps) : les deux
     * accolades, ESPACES_D_UN_CORPS octets d'espaces, et pour chacune des deux clés son nom, ses guillemets, `:` et
     * `,`, et sa valeur la plus longue, 6 octets par caractère permis plus ses guillemets (EMAIL_MAX pour l'adresse,
     * le maximum de la ligne `badge` pour le mot de passe) : 3 775 octets pour notes-badge. 0 sans badge.
     */
    long octetsDeLaConnexion() {
        if (badge == null) {
            return 0;
        }
        return 2 + ESPACES_D_UN_CORPS + (badge.login().length() + 4L + 2 + 6L * EMAIL_MAX)
                + (badge.secret().length() + 4L + 2 + 6L * badge.max());
    }

    /** Les noms des deux clés du corps de connexion : l'identifiant et le secret de la ligne `badge` ; null sans badge. */
    String[] clesDeLaConnexion() {
        return badge == null ? null : new String[] {badge.login(), badge.secret()};
    }

    /** Rien n'est compté. Faux sans badge. */
    boolean aDeLaPlacePour(String appareil) {
        return badge != null && (appareils.connu(appareil) && limiteur.aDeLaPlacePourLesAppareils()
                || limiteur.aDeLaPlace());
    }

    /** `admise` (avec l'identité), `refusee` (aucune session : 401), `jeton` (403), `avant` (pas de badge). */
    IssueDuBadge controlerLaSession(String cookie, boolean ecrit, String jeton) {
        if (badge == null) {
            return new IssueDuBadge("avant", SANS_BADGE, CAUSE_AVANT);
        }
        // pour une requête qui écrit, la session est cherchée sans repousser son échéance d'inactivité ; seul un bon jeton la
        // repousse (Sessions.jetonValide) : une requête au mauvais jeton ne prolonge rien. Une lecture la repousse
        // (Sessions.trouver).
        Sessions.Badge s = ecrit ? sessions.chercher(cookie) : sessions.trouver(cookie);
        if (s == null) {
            return new IssueDuBadge("refusee", "aucune session ouverte pour ce cookie", CAUSE_SANS_SESSION);
        }
        if (ecrit && !sessions.jetonValide(s, jeton)) {
            return new IssueDuBadge("jeton", "jeton contre les requetes forgees absent ou faux", CAUSE_JETON);
        }
        return new IssueDuBadge("admise", "session ouverte", null, s.identite(), CAUSE_AUCUNE);
    }

    /** `GET /badge` : le jeton contre les requêtes forgées de la session de ce cookie, ou null (aucune session). */
    String jetonDeLaSession(String cookie) {
        if (badge == null) {
            return null;
        }
        Sessions.Badge s = sessions.trouver(cookie);
        return s == null ? null : sessions.jetonDe(s);
    }

    /**
     * `POST /badge/logout` : `refusee` (aucune session pour ce cookie : 401), `jeton` (le jeton contre les requêtes
     * forgées absent ou faux : 403, condition 6), `fermee` (la session est fermée), `ouverte-encore` (la base n'a rien
     * fermé et la session vit toujours : 503), `avant` (pas de badge). Une base qui ne répond pas lève Etat.Panne
     * (503).
     */
    IssueDuBadge deconnecterEnHttp(String cookie, String jeton) {
        IssueDuBadge c = controlerLaSession(cookie, true, jeton);
        if (!c.genre().equals("admise")) {
            return c;
        }
        Sessions.Badge s = sessions.chercher(cookie);
        if (s == null || fermerPuisAttendre(() -> sessions.fermer(s) ? 1 : 0, x -> x.cookie.equals(cookie)) == 0) {
            // rien n'a été fermé. Un 401 dit au client qu'il est déconnecté : l'hôte ne le dit qu'après avoir relu que la session
            // n'est plus là (fermée ailleurs entre-temps, ou échue). Encore là, la base n'a pas fait ce qu'on lui demande.
            if (sessions.chercher(cookie) != null) {
                return new IssueDuBadge("ouverte-encore", SESSION_RESTEE, CAUSE_SESSION_RESTEE);
            }
            return new IssueDuBadge("refusee", "aucune session ouverte pour ce cookie", CAUSE_SANS_SESSION);
        }
        return new IssueDuBadge("fermee", "session fermee", CAUSE_AUCUNE);
    }

    /** Les motifs du lecteur de connexion : ceux de la porte JSON d'une route qui écrit, plus le motif 12. */
    static final int CONNEXION_SYNTAXE = 7;
    static final int CONNEXION_CLE_INCONNUE = 8;
    static final int CONNEXION_CLE_EN_DOUBLE = 9;
    static final int CONNEXION_CLE_MANQUANTE = 10;
    static final int CONNEXION_VALEUR = 11;
    static final int CONNEXION_FORME = 12;

    /**
     * Puis, comme le sas d'une route : chaque valeur décodée en UTF-8 juste et sans NUL (12 ; le sas dit 3 ou 4) :
     * `\\u0000` y est refusé. Aucun nombre n'est converti.
     *
     * Rend 0 et les deux valeurs décodées dans `valeurs` ({identifiant, secret}, à l'appelant, qui les efface), ou le
     * motif (rien dans `valeurs`). Le corps n'est jamais copié dans une String ; les tampons du lecteur sont effacés.
     */
    static int lireLaConnexion(byte[] corps, String cleLogin, String cleSecret, byte[][] valeurs) {
        if (corps == null || cleLogin == null || cleSecret == null || valeurs == null || valeurs.length != 2) {
            throw new IllegalArgumentException("lireLaConnexion : argument absent (null) ou valeurs de taille autre que 2");
        }
        valeurs[0] = null;
        valeurs[1] = null;
        byte[][] lues = new byte[2][];
        int[] longueurs = new int[2];
        try {
            int motif = lireLObjet(corps, cleLogin.getBytes(StandardCharsets.US_ASCII),
                    cleSecret.getBytes(StandardCharsets.US_ASCII), lues, longueurs);
            for (int k = 0; motif == 0 && k < 2; k++) {
                byte[] v = java.util.Arrays.copyOf(lues[k], longueurs[k]);
                if (!utf8SansNul(v)) {
                    java.util.Arrays.fill(v, (byte) 0);
                    motif = CONNEXION_FORME;
                } else {
                    valeurs[k] = v;
                }
            }
            if (motif != 0) {
                for (int k = 0; k < 2; k++) {
                    if (valeurs[k] != null) {
                        java.util.Arrays.fill(valeurs[k], (byte) 0);
                        valeurs[k] = null;
                    }
                }
            }
            return motif;
        } finally {
            for (byte[] l : lues) {
                if (l != null) {
                    java.util.Arrays.fill(l, (byte) 0);
                }
            }
        }
    }

    private static boolean espace(byte c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    private static int apresLesEspaces(byte[] o, int i) {
        while (i < o.length && espace(o[i])) {
            i++;
        }
        return i;
    }

    private static boolean egal(byte[] o, int debut, int fin, byte[] cle) {
        if (fin - debut != cle.length) {
            return false;
        }
        for (int k = 0; k < cle.length; k++) {
            if (o[debut + k] != cle[k]) {
                return false;
            }
        }
        return true;
    }

    private static int chiffreHexa(byte c) {
        return c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10
                : -1;
    }

    /**
     * les quatre chiffres d'un `\\u` à i (juste après le `u`), de l'une ou l'autre casse : leur valeur, de 0 à 0xFFFF ;
     * ou, en négatif, le motif : moins de quatre octets avant la fin du corps, 7 (comme la porte) ; un octet qui
     * n'est pas un chiffre hexadécimal, 11.
     */
    private static int quatreChiffres(byte[] o, int i) {
        if (i + 4 > o.length) {
            return -CONNEXION_SYNTAXE;
        }
        int x = 0;
        for (int j = 0; j < 4; j++) {
            int h = chiffreHexa(o[i + j]);
            if (h < 0) {
                return -CONNEXION_VALEUR;
            }
            x = x * 16 + h;
        }
        return x;
    }

    /** L'objet de connexion (voir lireLaConnexion) : 0, ou le motif ; les valeurs brutes dans `lues`. */
    private static int lireLObjet(byte[] o, byte[] login, byte[] secret, byte[][] lues, int[] longueurs) {
        int i = apresLesEspaces(o, 0);
        if (i >= o.length || o[i] != '{') {
            return CONNEXION_SYNTAXE;
        }
        i = apresLesEspaces(o, i + 1);
        if (i < o.length && o[i] == '}') {
            i++;
        } else {
            while (true) {
                if (i >= o.length || o[i] != '"') {
                    return CONNEXION_SYNTAXE;
                }
                int debut = ++i;
                while (true) {
                    if (i >= o.length) {
                        return CONNEXION_SYNTAXE;
                    }
                    int c = o[i] & 0xFF;
                    if (c == '"') {
                        break;
                    }
                    if (c == '\\') {
                        return CONNEXION_CLE_INCONNUE;
                    }
                    if (c < 0x20) {
                        return CONNEXION_SYNTAXE;
                    }
                    i++;
                }
                int finDeLaCle = i;
                // `:` d'abord, puis la clé (inconnue, en double), dans l'ordre de la porte du module.
                i = apresLesEspaces(o, i + 1);
                if (i >= o.length || o[i] != ':') {
                    return CONNEXION_SYNTAXE;
                }
                int k = egal(o, debut, finDeLaCle, login) ? 0 : egal(o, debut, finDeLaCle, secret) ? 1 : -1;
                if (k < 0) {
                    return CONNEXION_CLE_INCONNUE;
                }
                if (lues[k] != null) {
                    return CONNEXION_CLE_EN_DOUBLE;
                }
                i = apresLesEspaces(o, i + 1);
                // la fin du corps à la place d'une valeur, 7 (comme la porte) ; un autre octet, 11.
                if (i >= o.length) {
                    return CONNEXION_SYNTAXE;
                }
                if (o[i] != '"') {
                    return CONNEXION_VALEUR;
                }
                i++;
                byte[] v = new byte[o.length];
                lues[k] = v;
                int n = 0;
                while (true) {
                    if (i >= o.length) {
                        return CONNEXION_SYNTAXE;
                    }
                    int c = o[i++] & 0xFF;
                    if (c == '"') {
                        break;
                    }
                    if (c < 0x20) {
                        return CONNEXION_VALEUR;
                    }
                    if (c != '\\') {
                        v[n++] = (byte) c;
                        continue;
                    }
                    if (i >= o.length) {
                        return CONNEXION_SYNTAXE;
                    }
                    int e = o[i++] & 0xFF;
                    if (e == '"' || e == '\\' || e == '/') {
                        v[n++] = (byte) e;
                    } else if (e == 'b') {
                        v[n++] = 0x08;
                    } else if (e == 'f') {
                        v[n++] = 0x0C;
                    } else if (e == 'n') {
                        v[n++] = 0x0A;
                    } else if (e == 'r') {
                        v[n++] = 0x0D;
                    } else if (e == 't') {
                        v[n++] = 0x09;
                    } else if (e == 'u') {
                        int x = quatreChiffres(o, i);
                        if (x < 0) {
                            return -x;
                        }
                        i += 4;
                        if (x >= 0xDC00 && x <= 0xDFFF) {
                            // Une moitié basse en premier, sans moitié haute avant elle.
                            return CONNEXION_VALEUR;
                        }
                        if (x >= 0xD800 && x <= 0xDBFF) {
                            // Une moitié haute : `\\u` et une moitié basse doivent suivre aussitôt.
                            if (i >= o.length) {
                                return CONNEXION_SYNTAXE;
                            }
                            if (o[i] != '\\') {
                                return CONNEXION_VALEUR;
                            }
                            if (i + 1 >= o.length) {
                                return CONNEXION_SYNTAXE;
                            }
                            if (o[i + 1] != 'u') {
                                return CONNEXION_VALEUR;
                            }
                            i += 2;
                            int y = quatreChiffres(o, i);
                            if (y < 0) {
                                return -y;
                            }
                            i += 4;
                            if (y < 0xDC00 || y > 0xDFFF) {
                                return CONNEXION_VALEUR;
                            }
                            int u = 0x10000 + ((x - 0xD800) << 10) + (y - 0xDC00);
                            v[n++] = (byte) (0xF0 | (u >> 18));
                            v[n++] = (byte) (0x80 | ((u >> 12) & 0x3F));
                            v[n++] = (byte) (0x80 | ((u >> 6) & 0x3F));
                            v[n++] = (byte) (0x80 | (u & 0x3F));
                        } else if (x < 0x80) {
                            v[n++] = (byte) x;
                        } else if (x < 0x800) {
                            v[n++] = (byte) (0xC0 | (x >> 6));
                            v[n++] = (byte) (0x80 | (x & 0x3F));
                        } else {
                            v[n++] = (byte) (0xE0 | (x >> 12));
                            v[n++] = (byte) (0x80 | ((x >> 6) & 0x3F));
                            v[n++] = (byte) (0x80 | (x & 0x3F));
                        }
                    } else {
                        return CONNEXION_VALEUR;
                    }
                }
                longueurs[k] = n;
                i = apresLesEspaces(o, i);
                if (i < o.length && o[i] == ',') {
                    i = apresLesEspaces(o, i + 1);
                    continue;
                }
                if (i < o.length && o[i] == '}') {
                    i++;
                    break;
                }
                return CONNEXION_SYNTAXE;
            }
        }
        if (apresLesEspaces(o, i) != o.length) {
            return CONNEXION_SYNTAXE;
        }
        return lues[0] == null || lues[1] == null ? CONNEXION_CLE_MANQUANTE : 0;
    }

    /**
     * Vrai si ces octets sont de l'UTF-8 juste (ni forme trop longue, ni demi-paire encodée, rien au-delà de U+10FFFF)
     * sans NUL ; aucune copie décodée n'est faite (le secret n'entre dans aucun tampon de caractères ici).
     */
    static boolean utf8SansNul(byte[] v) {
        int i = 0;
        while (i < v.length) {
            int c = v[i] & 0xFF;
            if (c == 0) {
                return false;
            }
            if (c < 0x80) {
                i++;
                continue;
            }
            int n;
            int min;
            if (c >= 0xC2 && c <= 0xDF) {
                n = 1;
                min = 0x80;
            } else if (c >= 0xE0 && c <= 0xEF) {
                n = 2;
                min = 0x800;
            } else if (c >= 0xF0 && c <= 0xF4) {
                n = 3;
                min = 0x10000;
            } else {
                return false;
            }
            int point = c & (0x3F >> n);
            for (int j = 1; j <= n; j++) {
                if (i + j >= v.length) {
                    return false;
                }
                int d = v[i + j] & 0xFF;
                if ((d & 0xC0) != 0x80) {
                    return false;
                }
                point = (point << 6) | (d & 0x3F);
            }
            if (point < min || point > 0x10FFFF || point >= 0xD800 && point <= 0xDFFF) {
                return false;
            }
            i += n + 1;
        }
        return true;
    }

    /**
     * Une adresse qui a déjà un compte est refusée par UNIQUE (`refusee`, sans dire pourquoi). Le mot de passe est
     * dans les bornes du manifeste ET dans celles de l'hôte (15 caractères au moins). Pour la commande locale
     * (executer, `compte`), le banc et, depuis Unisson, `POST /badge/signup`, si le serveur a été lancé avec
     * `--inscriptions` (Inscriptions en borne le nombre).
     */
    IssueDuBadge creerUnCompte(byte[] courriel, byte[] motDePasse) {
        String m = raisonDuMalade();
        if (m != null) {
            return new IssueDuBadge("malade", m, CAUSE_AVANT);
        }
        if (badge == null) {
            return new IssueDuBadge("avant", SANS_BADGE, CAUSE_AVANT);
        }
        IssueDuBadge faute = fauteDuCompte(courriel, motDePasse);
        if (faute != null) {
            return faute;
        }
        String a = adresse(courriel);
        if (baseDuBadge == null) {
            return new IssueDuBadge("base", SANS_BASE_DU_BADGE, CAUSE_BASE);
        }
        UUID identite = UUID.randomUUID();
        String empreinte = calculer(() -> empreintes.hacher(motDePasse));
        if (empreinte == null) {
            return new IssueDuBadge("indisponible", ATTENTE_ECHUE, CAUSE_ATTENTE_ECHUE);
        }
        try {
            ecrireAuBadge(compte, new Object[] {identite, a, empreinte}, a);
        } catch (Base.Refus r) {
            return "interdit".equals(r.genre) ? new IssueDuBadge("refusee", "la base refuse le compte : l'adresse a deja"
                    + " un compte, ou une contrainte de la table l'interdit (l'hote ne dit pas laquelle)",
                    CAUSE_INTERDIT) : new IssueDuBadge("base", r.getMessage(), CAUSE_BASE);
        }
        return new IssueDuBadge("cree", "compte cree", null, identite, CAUSE_AUCUNE);
    }

    /** Pourquoi creerUnCompte refuserait ce compte pour sa forme (CAUSE_FORME), ou null ; ni calcul, ni base. Module avec badge. */
    IssueDuBadge fauteDuCompte(byte[] courriel, byte[] motDePasse) {
        if (adresse(courriel) == null) {
            return new IssueDuBadge("refusee", "adresse hors de sa forme : de 3 a 254 caracteres en ASCII imprimable"
                    + " (U+0021 a U+007E, sans espace ni accent), un @ apres le premier, un domaine non vide", CAUSE_FORME);
        }
        String f = empreintes.faute(motDePasse);
        if (f == null) {
            // jamais un compte sous 15 caractères, quel que soit le manifeste (à rouvrir avec un second facteur).
            f = Empreintes.fauteDuMotDePasse(motDePasse);
        }
        return f == null ? null : new IssueDuBadge("refusee", f, CAUSE_FORME);
    }

    /**
     * une des places d'inscription de l'heure, communes à tous les serveurs de la base ; faux s'il n'en reste pas ;
     * Etat.Panne si l'état partagé ne répond pas. Sans lui (un banc) : seule la mémoire du serveur (Inscriptions)
     * compte.
     */
    boolean placeDInscription(int plafond, long fenetre) {
        Etat e = etat;
        return e == null || e.uneInscription(plafond, fenetre);
    }

    /**
     * Une route `connected` exige une identité ; une route sans `connected` n'en reçoit aucune (`app.user_id` vide).
     * L'hôte pose l'identité lui-même, dans la transaction de l'appel (Base.lire) : le module ne la voit ni ne la
     * donne. Un seul budget de temps pour tout l'appel : l'heure limite, prise ici, vaut pour le module comme pour
     * chaque instruction SQL, qui ne reçoit que le temps qui reste.
     */
    Issue appelerSousUneIdentiteDEssai(String nom, UUID identite) {
        if (!banc) {
            return Issue.de("avant", HORS_DU_BANC).en(0);
        }
        String m = raisonDuMalade();
        if (m != null) {
            return Issue.de("malade", m).en(0);
        }
        if (nom == null) {
            return Issue.de("avant", "nom de route absent (null)").en(0);
        }
        LectureDeRoute l = lectures.get(nom);
        if (l == null) {
            return Issue.de("avant", ecritures.containsKey(nom) ? "la route " + texte(nom) + " ecrit dans la base : elle"
                    + " s'appelle par ecrireSousUneIdentiteDEssai, avec son corps" : routes.containsKey(nom) ? "la route "
                    + texte(nom) + " ne lit pas la base : elle s'appelle par appeler()" : "aucune route " + texte(nom)
                    + " dans ce module").en(0);
        }
        if (l.connecte() && identite == null) {
            return Issue.de("avant", "la route " + texte(nom) + " exige un utilisateur connecte (`connected`) : aucune"
                    + " identite n'est donnee").en(0);
        }
        if (!l.connecte() && identite != null) {
            return Issue.de("avant", "la route " + texte(nom) + " n'a pas `connected` : elle se lit sans utilisateur, et"
                    + " aucune identite ne lui est donnee").en(0);
        }
        Voies vs = voies;
        Voie v = vs.prendre();
        if (v == null) {
            return sansVoie();
        }
        try {
            return lireSousUneIdentiteDEssai(v, nom, l, identite);
        } finally {
            rendre(vs, v);
        }
    }

    private Issue lireSousUneIdentiteDEssai(Voie v, String nom, LectureDeRoute l, UUID identite) {
        Object o = baseDeLAppel(v);
        if (o instanceof Issue) {
            return (Issue) o;
        }
        Base b = (Base) o;
        Requete q = requetes.get(l.requete());
        String moi = identite == null ? "" : identite.toString();
        // L'heure limite de l'appel, prise avant le fil de l'appel : la base ne reçoit jamais plus que ce qui reste.
        long fin = v.fin;
        Issue issue = executer(() -> {
            LectureEnCours en = new LectureEnCours(q, b);
            try {
                b.commencer(moi, fin);
                try (Instance i = instancier(en, null)) {
                    long[] rendu = appelerLaFonction(i, nom);
                    return verifierUneLecture(i, nom, en, rendu);
                }
            } finally {
                // Toujours ROLLBACK : sur un piège, un temps dépassé ou un refus, comme après un succès.
                b.finir();
            }
        }, v.temps);
        if (estMalade()) {
            // Un fil d'appel tourne peut-être encore sur la connexion : elle est fermée sans l'attendre.
            b.abandonner();
        }
        return issue;
    }

    /** L'issue d'une validation que l'erreur de la JVM empêche même d'écrire : allouée d'avance. */
    private static final Issue ISSUE_DE_LA_VALIDATION_SANS_MEMOIRE = new Issue("malade", null, null, 0, "erreur de la"
            + " JVM pendant la validation (COMMIT) de l'ecriture : son issue est inconnue, l'hote ne la rejoue pas ; il est"
            + " malade", 0, null);
    /**
     * l'issue d'une écriture dont la validation (COMMIT) a réussi quand une Error rend l'hôte malade juste après :
     * allouée d'avance. Le banc la reçoit telle quelle ; une création servie rend l'issue de l'appel et sa clé
     * (creationApresLaValidation, CAUSE_VALIDEE_PUIS_MALADE).
     */
    private static final Issue ISSUE_VALIDEE_PUIS_MALADE = new Issue("malade", null, null, 0, "erreur de la JVM juste"
            + " apres la validation (COMMIT) reussie de l'ecriture : elle est faite, l'hote ne la rejoue pas ; il est"
            + " malade", 0, null);
    /**
     * l'issue d'un appel qui a rendu sa clé alors que l'hôte devenait malade pendant l'appel (une Error sur un autre
     * fil) : rien n'est validé, la connexion abandonnée annule l'écriture ; allouée d'avance.
     */
    private static final Issue ISSUE_DE_L_ECRITURE_ABANDONNEE = new Issue("malade", null, null, 0, "l'hote est devenu"
            + " malade pendant l'appel : l'ecriture que l'appel a rendue n'est pas validee (la connexion abandonnee"
            + " l'annule) ; il est malade", 0, null);

    /**
     * Une route qui écrit est toujours `connected` : l'identité est exigée. Le corps est refusé avant l'appel s'il
     * dépasse le plafond de la route ; sinon il est copié, placé par `reserver`, et la porte JSON de la route est
     * appelée : le module lit le corps lui-même (motifs 7 à 11), fait son sas et appelle l'import d'écriture
     * (EcritureEnCours), que l'hôte joue dans la transaction de l'appel (Base.commencerUneEcriture : READ COMMITTED,
     * lecture et écriture). Un seul budget de temps, comme une lecture.
     *
     * Le COMMIT n'est pas joué sur le fil de l'appel : un fil interrompu par le temps maximal pourrait valider
     * l'écriture après que l'hôte a rendu `temps`. Un COMMIT dont la réponse se perd (panne) laisse l'issue inconnue
     * (la base a pu valider) : l'hôte le dit (Base.INCONNUE), n'emploie plus la connexion, et ne rejoue jamais
     * l'écriture ; l'appel suivant est un appel neuf.
     */
    Issue ecrireSousUneIdentiteDEssai(String nom, UUID identite, byte[] corps) {
        if (!banc) {
            return Issue.de("avant", HORS_DU_BANC).en(0);
        }
        String m = raisonDuMalade();
        if (m != null) {
            return Issue.de("malade", m).en(0);
        }
        if (nom == null || corps == null) {
            return Issue.de("avant", "nom de route ou corps absents (null)").en(0);
        }
        EcritureDeRoute e = ecritures.get(nom);
        if (e == null) {
            return Issue.de("avant", routes.containsKey(nom) ? "la route " + texte(nom) + " n'ecrit pas dans la base"
                    : "aucune route " + texte(nom) + " dans ce module").en(0);
        }
        if (identite == null) {
            return Issue.de("avant", "la route " + texte(nom) + " ecrit dans la base : elle exige un utilisateur connecte"
                    + " (`connected`), et aucune identite n'est donnee").en(0);
        }
        if (corps.length > e.octets()) {
            return Issue.de("avant", "corps de " + corps.length + " octets, plus que le plafond de la route ("
                    + e.octets() + " octets)").en(0);
        }
        if (e.modification()) {
            return Issue.de("avant", "la route " + texte(nom) + " modifie la ligne dont son chemin donne la cle : elle ne se joue"
                    + " qu'en HTTP (modifierEnHttp)").en(0);
        }
        Voies vs = voies;
        Voie v = vs.prendre();
        if (v == null) {
            return sansVoie();
        }
        try {
            return jouerUneEcriture(v, nom, e, identite, null, corps).issue();
        } finally {
            rendre(vs, v);
        }
    }

    private record Jouee(Issue issue, String etatDeLInterdit, Issue rendue, int validation) {
        Jouee(Issue issue, String etatDeLInterdit) {
            this(issue, etatDeLInterdit, null, Base.VALIDATION_PAS_DEMANDEE);
        }
    }

    /**
     * pour le banc seulement (hote\base\EssaisBadgeHttp.java, JE18 ; pas public) : un travail joué juste après une
     * validation (COMMIT) réussie, avant que jouerUneEcriture rende la main ; null hors des essais. Une Error levée là
     * joue la seule fenêtre où la base a validé et où l'hôte devient malade avant de le dire. Posé sur un hôte chargé
     * pour un banc seulement ; le serveur ne le nomme pas (EC61).
     */
    private volatile Runnable apresLaValidation;

    /** pose le travail d'essai d'apresLaValidation (null : aucun) ; refusé hors d'un banc. */
    void apresLaValidation(Runnable travail) {
        if (!banc) {
            throw new IllegalStateException("point d'essai apres la validation : cet hote n'a pas ete charge pour un"
                    + " banc (Hote.charger, celui du serveur et de la ligne de commande)");
        }
        apresLaValidation = travail;
    }

    /**
     * Le cœur commun d'une écriture, pour le banc (ecrireSousUneIdentiteDEssai) et pour le serveur (creerEnHttp), les
     * contrôles d'avant faits par l'appelant : la route, l'identité, le plafond du corps. Le corps est copié, la copie
     * effacée après l'appel ; la transaction et sa fin comme le dit ecrireSousUneIdentiteDEssai. clé : celle de la
     * ligne qu'une modification change, que l'hôte a lue dans l'adresse et que le module ne voit pas ; null sinon.
     */
    private Jouee jouerUneEcriture(Voie voie, String nom, EcritureDeRoute e, UUID identite, UUID cle, byte[] corps) {
        byte[] octets = corps.clone();
        try {
            Object o = baseDeLAppel(voie);
            if (o instanceof Issue) {
                return new Jouee((Issue) o, null);
            }
            Base b = (Base) o;
            // L'heure limite de l'appel, prise avant le fil de l'appel : la base ne reçoit jamais plus que ce qui reste.
            long fin = voie.fin;
            EcritureEnCours en = new EcritureEnCours(e, b, identite, cle);
            Issue issue = executer(() -> {
                b.commencerUneEcriture(identite.toString(), fin);
                try (Instance i = instancier(null, en)) {
                    long[] place = placer(i, octets);
                    long[] rendu = appelerLaFonction(i, nom, place[0], place[1]);
                    return verifierUneEcriture(nom, en, rendu);
                }
            }, voie.temps);
            if (estMalade()) {
                // Un fil d'appel tourne peut-être encore sur la connexion : elle est fermée sans l'attendre, rien n'est validé.
                b.abandonner();
                if (issue.genre().equals("rend")) {
                    // l'appel a rendu sa clé, mais l'hôte est devenu malade pendant l'appel (une Error sur un autre fil) : l'écriture n'est
                    // pas validée, l'issue n'est jamais `rend` ; le COMMIT n'est pas parti (VALIDATION_PAS_DEMANDEE : aucune clé, la cause
                    // 23).
                    return new Jouee(ISSUE_DE_L_ECRITURE_ABANDONNEE, null, issue, Base.VALIDATION_PAS_DEMANDEE);
                }
                return new Jouee(issue, null);
            }
            if (!issue.genre().equals("rend")) {
                // Toujours ROLLBACK quand l'appel ne rend pas la clé écrite.
                b.finir();
                return new Jouee(issue, issue.genre().equals("interdit") ? b.etatDeLInterdit() : null);
            }
            // Une PREMIÈRE Error là suffit : la ligne est en base, sans ligne au journal ni réponse, et l'hôte n'est pas rendu
            // malade.
            Jouee validee = new Jouee(issue, null);
            try {
                b.valider();
                Runnable essai = apresLaValidation;
                if (essai != null) {
                    essai.run();
                }
                return validee;
            } catch (Base.Refus r) {
                // valider a fermé la transaction ; rien n'est rejoué, même quand l'issue est inconnue (Base.INCONNUE).
                if (b.validation() == Base.VALIDATION_INCONNUE && configuration != null) {
                    long[] v = issue.valeurs();
                    voie.doute = new Doute(nom, identite, new UUID(v[0], v[1]), b.numeroDeLaTransaction(),
                            b.vieDeLaBase());
                }
                return new Jouee(Issue.de(r.genre, r.getMessage()).en(issue.millisecondes()), null, issue,
                        b.validation());
            } catch (Error x) {
                rendreMalade(MALADE_JVM_APPEL, x);
                b.abandonner();
                // FAITE (la base a validé, l'Error est venue après) se dit validée, jamais « pas partie ».
                return new Jouee(b.validation() == Base.VALIDATION_FAITE ? ISSUE_VALIDEE_PUIS_MALADE
                        : ISSUE_DE_LA_VALIDATION_SANS_MEMOIRE, null, issue, b.validation());
            }
        } finally {
            Arrays.fill(octets, (byte) 0);
        }
    }

    record Creation(Issue issue, UUID identite, UUID cle, int cause) {
        /**
         * La ligne du journal des écritures, sans l'heure : l'identité, le motif de la route, la clé, l'issue, le motif
         * d'un refus du module et la cause ; jamais une valeur du corps ni un message de la base. Null sans identité
         * (aucune session : rien n'a été demandé au nom de personne).
         */
        String ligne(String route) {
            if (identite == null) {
                return null;
            }
            return "ecriture " + texte(route) + " identite " + identite + " cle " + (cle == null ? "-"
                    : (cause == CAUSE_VALIDATION_INCONNUE ? "?" : "") + cle.toString()) + " issue " + issue.genre()
                    + (issue.genre().equals("refus") ? " motif " + issue.motif() : "") + " cause " + cause;
        }

        @Override
        public String toString() {
            return "Creation[" + issue.genre() + ", cause " + cause + "]";
        }
    }

    interface Demande {
        boolean inscrire(String ligne);
    }

    /**
     * la ligne « demandée », sans l'heure : l'identité, le motif de la route, et la clé d'une suppression, que la
     * requête donne ; `-` pour une création (l'hôte tire sa clé pendant l'appel : une « demandée » sans ligne d'issue
     * se cherche par auteur et par heure) et pour un segment qui n'est pas un uuid en minuscules (jamais une valeur
     * libre de la requête au journal).
     */
    static String ligneDemandee(String route, UUID identite, byte[] segment) {
        String cle = segment == null ? "-" : new String(segment, StandardCharsets.ISO_8859_1);
        return "ecriture " + texte(route) + " identite " + identite + " cle " + (UUID_ECRIT.matcher(cle).matches() ? cle
                : "-") + " demandee";
    }

    long octetsDuCorpsDe(String nom) {
        EcritureDeRoute e = nom == null ? null : ecritures.get(nom);
        return e != null && e.recoitUnCorps() ? e.octets() : -1;
    }

    /** La session est cherchée sans compter un usage (le bon jeton vient de le compter). */
    IssueDuBadge peutCreer(String cookie) {
        if (badge == null) {
            return new IssueDuBadge("avant", SANS_BADGE, CAUSE_AVANT);
        }
        Sessions.Badge s = sessions.chercher(cookie);
        if (s == null) {
            return new IssueDuBadge("refusee", "aucune session ouverte pour ce cookie", CAUSE_SANS_SESSION);
        }
        if (!quota.aDeLaPlace(s.identite())) {
            return new IssueDuBadge("limite", QUOTA_ATTEINT, CAUSE_QUOTA);
        }
        return new IssueDuBadge("admise", "une place dans le quota", null, s.identite(), CAUSE_AUCUNE);
    }

    /**
     * une création servie en HTTP, `POST` sur une route `connected` qui crée, appelée par le serveur avec le cookie de
     * session, le jeton de l'en-tête `Badge-Jeton` et les octets bruts du corps, que le serveur a lus après ses
     * contrôles (la même origine, la session et le jeton, Content-Length et Content-Type, la place dans le quota).
     * L'issue porte la clé créée ; un `interdit` porte sa cause (causeDeLInterdit : la règle, une clé en double, une
     * référence absente...), pour le journal seulement. Les octets donnés restent à l'appelant, qui les efface.
     */
    Creation creerEnHttp(String nom, String cookie, String jeton, byte[] corps, Demande demande) {
        String m = raisonDuMalade();
        if (m != null) {
            return new Creation(Issue.de("malade", m).en(0), null, null, CAUSE_AVANT);
        }
        if (badge == null) {
            return new Creation(Issue.de("avant", SANS_BADGE).en(0), null, null, CAUSE_AVANT);
        }
        EcritureDeRoute e = nom == null || corps == null || demande == null ? null : ecritures.get(nom);
        if (e == null || !e.creation()) {
            return new Creation(Issue.de("avant", "la route " + texte(String.valueOf(nom)) + " ne cree rien, ou le corps"
                    + " (ou le journal) est absent : aucune creation").en(0), null, null, CAUSE_AVANT);
        }
        IssueDuBadge c = controlerLaSession(cookie, true, jeton);
        if (!c.genre().equals("admise")) {
            return new Creation(Issue.de(c.genre(), c.message()).en(0), null, null, c.cause());
        }
        UUID identite = c.identite();
        if (corps.length > e.octets()) {
            return new Creation(Issue.de("avant", "corps de " + corps.length + " octets, plus que le plafond de la route ("
                    + e.octets() + " octets)").en(0), identite, null, CAUSE_AVANT);
        }
        if (!quota.essayer(identite)) {
            return new Creation(Issue.de("limite", QUOTA_ATTEINT).en(0), identite, null, CAUSE_QUOTA);
        }
        return ecrireSurUneVoie(nom, e, cookie, identite, null, corps, ligneDemandee(nom, identite, null), demande);
    }

    /**
     *  pour le serveur : vrai si cette route modifie la ligne dont son chemin donne la clé (`PATCH /notes/:id`).
     */
    boolean modifieParChemin(String nom) {
        EcritureDeRoute e = nom == null ? null : ecritures.get(nom);
        return e != null && e.modification();
    }

    /**
     * une modification servie en HTTP, `PATCH` sur une route `connected`, appelée par le serveur avec le cookie, le
     * jeton, les octets bruts du dernier segment de l'adresse et ceux du corps. Dans l'ordre de creerEnHttp, avec les
     * gardes de supprimerEnHttp : l'hôte sain et le badge ; la route modifie ; le texte des règles de la base contrôlé
     * (sans lui, rien n'est modifié) ; la session et le jeton, CONTRÔLÉS À NOUVEAU ; le plafond du corps ; le quota,
     * le même que pour les créations et les suppressions, où toute modification demandée compte, manquée comprise ; la
     * clé, un uuid en minuscules (sinon 400, CAUSE_FORME_D_UNE_SUPPRESSION) ; la ligne « demandée », avec la clé, au
     * journal ; puis l'écriture. Le module lit le corps et ne reçoit pas la clé : un corps qui la donne est refusé
     * (motif 8). `introuvable` (404) : la ligne n'existe pas, ou la règle ne la laisse pas à l'utilisateur, sans dire
     * laquelle ; `interdit` (403) : une contrainte. Un COMMIT sans réponse sûre : cause 21, la clé marquée `?`.
     */
    Creation modifierEnHttp(String nom, String cookie, String jeton, byte[] segment, byte[] corps, Demande demande) {
        String m = raisonDuMalade();
        if (m != null) {
            return new Creation(Issue.de("malade", m).en(0), null, null, CAUSE_AVANT);
        }
        if (badge == null) {
            return new Creation(Issue.de("avant", SANS_BADGE).en(0), null, null, CAUSE_AVANT);
        }
        if (segment == null || corps == null || demande == null || !modifieParChemin(nom)) {
            return new Creation(Issue.de("avant", "la route " + texte(String.valueOf(nom)) + " ne modifie rien, ou le segment,"
                    + " le corps ou le journal est absent : aucune modification").en(0), null, null, CAUSE_AVANT);
        }
        if (!reglesControlees) {
            return new Creation(Issue.de("avant", "le texte des regles de la base n'a pas ete controle : aucune modification").en(0), null, null, CAUSE_AVANT);
        }
        IssueDuBadge c = controlerLaSession(cookie, true, jeton);
        if (!c.genre().equals("admise")) {
            return new Creation(Issue.de(c.genre(), c.message()).en(0), null, null, c.cause());
        }
        UUID identite = c.identite();
        EcritureDeRoute e = ecritures.get(nom);
        if (corps.length > e.octets()) {
            return new Creation(Issue.de("avant", "corps de " + corps.length + " octets, plus que le plafond de la route ("
                    + e.octets() + " octets)").en(0), identite, null, CAUSE_AVANT);
        }
        if (!quota.essayer(identite)) {
            return new Creation(Issue.de("limite", QUOTA_ATTEINT).en(0), identite, null, CAUSE_QUOTA);
        }
        String cle = new String(segment, StandardCharsets.ISO_8859_1);
        if (!UUID_ECRIT.matcher(cle).matches()) {
            return new Creation(Issue.de("forme", "le segment n'est pas un uuid en minuscules").en(0), identite, null,
                    CAUSE_FORME_D_UNE_SUPPRESSION);
        }
        return ecrireSurUneVoie(nom, e, cookie, identite, UUID.fromString(cle), corps, ligneDemandee(nom, identite, segment),
                demande);
    }

    /**
     * la fin commune d'une écriture servie, tout contrôlé et compté : une voie, attendue s'il le faut ; la session,
     * qui a pu se fermer pendant cette attente (declarer) ; la ligne « demandée » ; l'écriture.
     */
    private Creation ecrireSurUneVoie(String nom, EcritureDeRoute e, String cookie, UUID identite, UUID cle, byte[] octets,
            String ligne, Demande demande) {
        Voies vs = voies;
        Voie v = vs.prendre();
        if (v == null) {
            return new Creation(sansVoie(), identite, null, CAUSE_ATTENTE_ECHUE);
        }
        Appel a = null;
        try {
            a = declarer(cookie, identite);
            if (a == null) {
                return new Creation(Issue.de("refusee", "aucune session ouverte pour ce cookie").en(0), null, null,
                        CAUSE_SANS_SESSION);
            }
            if (!demande.inscrire(ligne)) {
                return new Creation(Issue.de("journal", JOURNAL_REFUSE).en(0), identite, null, CAUSE_JOURNAL);
            }
            return issueServie(jouerUneEcriture(v, nom, e, identite, cle, octets), identite);
        } finally {
            retirer(a);
            rendre(vs, v);
        }
    }

    /** Ce qu'une écriture servie (creerEnHttp, supprimerEnHttp) rend de ce que jouerUneEcriture a fait. */
    private static Creation issueServie(Jouee j, UUID identite) {
        Issue i = j.issue();
        if (i.genre().equals("rend")) {
            long[] v = i.valeurs();
            return new Creation(i, identite, new UUID(v[0], v[1]), CAUSE_AUCUNE);
        }
        if (j.rendue() != null) {
            return creationApresLaValidation(i, identite, j);
        }
        return new Creation(i, identite, null, i.genre().equals("interdit") ? causeDeLInterdit(j.etatDeLInterdit())
                : i.genre().equals("indisponible") ? causeDIndisponible(i.detail()) : CAUSE_AUCUNE);
    }

    /** pour le serveur : vrai si cette route supprime la ligne dont son chemin donne la clé (`/notes/:id`). */
    boolean supprimeParChemin(String nom) {
        EcritureDeRoute e = nom == null ? null : ecritures.get(nom);
        return e != null && !e.recoitUnCorps() && routes.get(nom).parametreDeChemin() != null;
    }

    /**
     * une suppression servie en HTTP, `DELETE` sur une route `connected` dont le chemin donne la clé, appelée par le
     * serveur avec le cookie de session, le jeton de l'en-tête `Badge-Jeton`, les octets bruts du dernier segment de
     * l'adresse, et ce qu'il a vu de la forme de la requête (`bienFormee` : rien après `?`, aucun corps annoncé). Dans
     * l'ordre de creerEnHttp : l'hôte sain et le badge ; la route supprime par son chemin ; le texte des règles de la
     * base contrôlé (sans ce contrôle, rien n'est supprimé, `avant`) ; la session et le jeton, CONTRÔLÉS À NOUVEAU ici ;
     * le quota, où TOUTE suppression demandée compte, manquée comprise (400, 403, 404, panne : sonder des clés se
     * paie comme écrire) ; la forme, puis la longueur du segment (OCTETS_D_UN_UUID, le plafond de la route : 400) ; la
     * ligne « demandée », avec la clé, inscrite au journal ; puis l'écriture (jouerUneEcriture : le module lit le
     * segment, refus 11 s'il n'est pas un uuid en minuscules ; COMMIT si et seulement si `rend`).
     * b) ; `interdit` (403) : elle est à lui et une autre ligne la désigne (`ON DELETE RESTRICT`, cause 17). Un COMMIT sans
     *    réponse sûre : cause 21, la clé marquée `?` ; si la base l'avait validé, un second essai répond 404.
     */
    Creation supprimerEnHttp(String nom, String cookie, String jeton, byte[] segment, boolean bienFormee,
            Demande demande) {
        String m = raisonDuMalade();
        if (m != null) {
            return new Creation(Issue.de("malade", m).en(0), null, null, CAUSE_AVANT);
        }
        if (badge == null) {
            return new Creation(Issue.de("avant", SANS_BADGE).en(0), null, null, CAUSE_AVANT);
        }
        if (segment == null || demande == null || !supprimeParChemin(nom)) {
            return new Creation(Issue.de("avant", "la route " + texte(String.valueOf(nom)) + " ne supprime rien par son"
                    + " chemin, ou le segment (ou le journal) est absent : aucune suppression").en(0), null, null,
                    CAUSE_AVANT);
        }
        if (!reglesControlees) {
            return new Creation(Issue.de("avant", "le texte des regles de la base n'a pas ete controle : aucune suppression").en(0), null, null, CAUSE_AVANT);
        }
        IssueDuBadge c = controlerLaSession(cookie, true, jeton);
        if (!c.genre().equals("admise")) {
            return new Creation(Issue.de(c.genre(), c.message()).en(0), null, null, c.cause());
        }
        UUID identite = c.identite();
        if (!quota.essayer(identite)) {
            return new Creation(Issue.de("limite", QUOTA_ATTEINT).en(0), identite, null, CAUSE_QUOTA);
        }
        EcritureDeRoute e = ecritures.get(nom);
        if (!bienFormee || segment.length > e.octets()) {
            return new Creation(Issue.de("forme", bienFormee ? "segment de plus de " + e.octets() + " octets"
                    : "requete apres ?, ou corps annonce").en(0), identite, null, CAUSE_FORME_D_UNE_SUPPRESSION);
        }
        return ecrireSurUneVoie(nom, e, cookie, identite, null, segment, ligneDemandee(nom, identite, segment), demande);
    }

    /**
     * pour le serveur : le corps annoncé d'une création (ou d'une modification) n'est pas arrivé (Serveur.creation :
     * 408, le délai de la tête ; 400, la connexion fermée avant sa fin ; ou la connexion coupée), après la session, le
     * jeton et la place dans le quota.
     */
    Creation corpsNonRecu(String nom, String cookie, String jeton) {
        String m = raisonDuMalade();
        if (m != null) {
            return new Creation(Issue.de("malade", m).en(0), null, null, CAUSE_AVANT);
        }
        if (badge == null) {
            return new Creation(Issue.de("avant", SANS_BADGE).en(0), null, null, CAUSE_AVANT);
        }
        EcritureDeRoute e = nom == null ? null : ecritures.get(nom);
        if (e == null || !e.recoitUnCorps()) {
            return new Creation(Issue.de("avant", "la route " + texte(String.valueOf(nom)) + " ne cree rien : rien n'est"
                    + " compte").en(0), null, null, CAUSE_AVANT);
        }
        IssueDuBadge c = controlerLaSession(cookie, true, jeton);
        if (!c.genre().equals("admise")) {
            return new Creation(Issue.de(c.genre(), c.message()).en(0), null, null, c.cause());
        }
        UUID identite = c.identite();
        if (!quota.essayer(identite)) {
            return new Creation(Issue.de("limite", QUOTA_ATTEINT).en(0), identite, null, CAUSE_QUOTA);
        }
        return new Creation(Issue.de("corps", CORPS_NON_RECU).en(0), identite, null, CAUSE_CORPS_NON_RECU);
    }

    /**
     * Le COMMIT réussi puis une Error (Base.VALIDATION_FAITE) : la ligne est écrite, l'issue est celle que l'appel a
     * rendue (`rend` : 200 et la clé), avec CAUSE_VALIDEE_PUIS_MALADE. La base a refusé le COMMIT :
     * CAUSE_VALIDATION_REFUSEE ; il n'est pas parti, ou n'a pas été demandé (l'hôte devenu malade pendant l'appel) :
     * CAUSE_VALIDATION_PAS_PARTIE ; ni l'une ni l'autre n'a de clé (rien n'est écrit), et leur issue reste celle de la
     * base (`base`, ou `temps` pour un 57014) ou `malade`. Toute autre valeur, qu'aucune branche ne nomme : comme
     * INCONNUE.
     */
    private static Creation creationApresLaValidation(Issue i, UUID identite, Jouee j) {
        switch (j.validation()) {
            case Base.VALIDATION_FAITE: {
                long[] v = j.rendue().valeurs();
                return new Creation(j.rendue(), identite, new UUID(v[0], v[1]), CAUSE_VALIDEE_PUIS_MALADE);
            }
            case Base.VALIDATION_REFUSEE:
                return new Creation(i, identite, null, CAUSE_VALIDATION_REFUSEE);
            case Base.VALIDATION_PAS_PARTIE:
            case Base.VALIDATION_PAS_DEMANDEE:
                return new Creation(i, identite, null, CAUSE_VALIDATION_PAS_PARTIE);
            case Base.VALIDATION_INCONNUE:
            default: {
                long[] v = j.rendue().valeurs();
                Issue dite = i.genre().equals("malade") ? i : new Issue("inconnue", null, null, 0, i.detail(),
                        i.millisecondes(), null);
                return new Creation(dite, identite, new UUID(v[0], v[1]), CAUSE_VALIDATION_INCONNUE);
            }
        }
    }

    /**
     * Une écriture pendant un appel : l'import `hote.<Table>.create(valeurs...)` ou `hote.<Table>.delete(haut, bas)`,
     * joué une fois au plus. L'hôte relit chaque valeur que le module donne contre le type de sa colonne, en seconde
     * barrière (le sas du module l'a déjà contrôlée) : une clé, deux i64 (l'uuid, ses 8 premiers octets d'abord) ; un
     * `Int` dans ses bornes ; un `Bool` 0 ou 1 ; un texte : une zone de la mémoire (sans signe), au plus 4 octets par
     * caractère permis, de l'UTF-8 bien formé sans NUL, un nombre de caractères dans les bornes de la colonne. Il tire
     * au hasard la clé d'une création (UUID.randomUUID : un uuid de version 4, d'un générateur sûr), lie les colonnes
     * de `me` à l'identité de l'appel, joue la requête du manifeste (Base.ecrire, qui contrôle le nombre de lignes
     * touchées), puis rend la clé de la ligne écrite. Il la garde, pour contrôler ce que la route rend.
     */
    private static final class EcritureEnCours {
        final EcritureDeRoute ecriture;
        final Base base;
        final UUID identite;
        boolean faite;
        UUID cle;

        EcritureEnCours(EcritureDeRoute ecriture, Base base, UUID identite, UUID cle) {
            if (ecriture.modification() != (cle != null)) {
                throw new IllegalArgumentException("une modification, et elle seule, recoit la cle de sa ligne");
            }
            this.cle = cle;
            this.ecriture = ecriture;
            this.base = base;
            this.identite = identite;
        }

        long[] ecrire(Instance i, long taille, long[] arguments) {
            if (faite) {
                throw new RefusDeLHote("deuxieme ecriture de la table " + ecriture.table() + " dans le meme appel : le"
                        + " compilateur n'en ecrit qu'une par route");
            }
            faite = true;
            Object[] valeurs = new Object[ecriture.liees().size()];
            int c = 0;
            if (ecriture.creation()) {
                cle = UUID.randomUUID();
                valeurs[c++] = cle;
            }
            int k = 0;
            for (Colonne col : ecriture.donnees()) {
                TypeDeColonne t = col.type();
                switch (t.genre()) {
                    case 'U':
                        valeurs[c++] = new UUID(arguments[k], arguments[k + 1]);
                        k += 2;
                        break;
                    case 'I': {
                        long v = arguments[k++];
                        if (t.borne() && (v < t.min() || v > t.max())) {
                            throw new RefusDeLHote("la valeur donnee pour la colonne " + col.nom() + " de " + ecriture.table()
                                    + " est hors des bornes de " + t.ecrit());
                        }
                        valeurs[c++] = v;
                        break;
                    }
                    case 'B': {
                        long v = arguments[k++];
                        if (v != 0 && v != 1) {
                            throw new RefusDeLHote("la valeur donnee pour la colonne " + col.nom() + " de " + ecriture.table()
                                    + " (Bool) ne vaut ni 0 ni 1");
                        }
                        valeurs[c++] = v == 1;
                        break;
                    }
                    default:
                        valeurs[c++] = texteDonne(i, taille, col, arguments[k] & 0xFFFFFFFFL,
                                arguments[k + 1] & 0xFFFFFFFFL);
                        k += 2;
                        break;
                }
            }
            if (ecriture.modification()) {
                valeurs[c++] = cle;
            } else if (!ecriture.creation()) {
                cle = (UUID) valeurs[0];
            }
            for (int j = 0; j < ecriture.moi().size(); j++) {
                valeurs[c++] = identite;
            }
            base.ecrire(ecriture, valeurs);
            return new long[] {cle.getMostSignificantBits(), cle.getLeastSignificantBits()};
        }

        /** Le texte que le module donne pour une colonne : sa zone, sa taille, son UTF-8, ses caractères. */
        private String texteDonne(Instance i, long taille, Colonne col, long debut, long longueur) {
            TypeDeColonne t = col.type();
            if (debut > taille || longueur > taille - debut) {
                throw new RefusDeLHote("zone hors de la memoire : le texte donne pour la colonne " + col.nom() + " de "
                        + ecriture.table() + " est la zone [" + debut + ", " + debut + " + " + longueur + "), la memoire a "
                        + taille + " octets");
            }
            if (longueur > OCTETS_PAR_CARACTERE * t.max()) {
                throw new RefusDeLHote("le texte donne pour la colonne " + col.nom() + " de " + ecriture.table() + " fait "
                        + longueur + " octets, plus que " + OCTETS_PAR_CARACTERE + " par caractere permis (" + t.ecrit()
                        + ")");
            }
            byte[] octets = longueur == 0 ? new byte[0] : i.memory().readBytes((int) debut, (int) longueur);
            String faute = fauteDUnTexte(octets);
            if (faute != null) {
                throw new RefusDeLHote("le texte donne pour la colonne " + col.nom() + " de " + ecriture.table() + " "
                        + faute);
            }
            String s = new String(octets, StandardCharsets.UTF_8);
            long n = s.codePointCount(0, s.length());
            if (n < t.min() || n > t.max()) {
                throw new RefusDeLHote("le texte donne pour la colonne " + col.nom() + " de " + ecriture.table() + " a " + n
                        + " caractere(s), hors des bornes de " + t.ecrit());
            }
            if (caractereTrompeur(s) >= 0) {
                // Le module ne contrôle pas cela : c'est le client qui se trompe, pas lui. Un refus (400), rien n'est écrit.
                throw new RefusDuModule(MOTIF_CARACTERE);
            }
            return s;
        }
    }

    /**
     * Ce que l'hôte contrôle de ce qu'une route qui écrit rend : deux valeurs ; l'écriture a eu lieu ; la clé rendue
     * est celle de la ligne écrite. Sinon l'issue est `hote`, et la transaction est annulée (ecrireSousUneIdentiteDEssai).
     * L'issue `rend` porte la clé, ses deux moitiés (getMostSignificantBits, getLeastSignificantBits).
     */
    private static Issue verifierUneEcriture(String route, EcritureEnCours en, long[] rendu) {
        if (rendu == null || rendu.length != 2) {
            return Issue.de("hote", "nombre de resultats : " + (rendu == null ? 0 : rendu.length) + ", le type Ref<"
                    + en.ecriture.table() + "> en annonce 2");
        }
        if (!en.faite || en.cle == null) {
            return Issue.de("hote", "la route " + texte(route) + " rend une cle sans avoir ecrit : une route qui ecrit rend"
                    + " la cle de la ligne ecrite");
        }
        if (rendu[0] != en.cle.getMostSignificantBits() || rendu[1] != en.cle.getLeastSignificantBits()) {
            return Issue.de("hote", "la route " + texte(route) + " rend une autre cle que celle de la ligne ecrite : l'hote"
                    + " ne valide pas l'ecriture");
        }
        return Issue.rend(rendu, null);
    }

    /**
     * Une lecture pendant un appel : l'import `hote.<Table>.all(debut, taille)`, joué une fois au plus. La zone (sans
     * signe) doit être dans la mémoire ; l'hôte y écrit les lignes que la base rend (Base.lire : la requête du
     * manifeste, sous la règle de lecture de la table), si elles y tiennent, et rend leur nombre. Ce qu'il a écrit est
     * gardé, pour contrôler ce que la route rend (verifierUneLecture).
     */
    private final class LectureEnCours {
        final Requete requete;
        final Base base;
        boolean lue;
        long debut;
        byte[] ecrits = new byte[0];
        List<List<String>> lignes = List.of();

        LectureEnCours(Requete requete, Base base) {
            this.requete = requete;
            this.base = base;
        }

        long[] lire(Instance i, long[] arguments) {
            if (lue) {
                throw new RefusDeLHote("deuxieme lecture de la table " + requete.table() + " dans le meme appel : le"
                        + " compilateur n'en ecrit qu'une par route");
            }
            lue = true;
            long d = arguments[0] & 0xFFFFFFFFL;
            long t = arguments[1] & 0xFFFFFFFFL;
            long taille = tailleDeLaMemoire(i);
            if (d > taille || t > taille - d) {
                throw new RefusDeLHote("zone hors de la memoire : la lecture de " + requete.table() + " recoit la zone ["
                        + d + ", " + d + " + " + t + "), la memoire a " + taille + " octets");
            }
            List<Object[]> lues = base.lire(requete);
            byte[] o = ecrireLesLignes(requete, lues, d);
            if (o.length > t) {
                throw new RefusDeLHote("zone trop petite : les " + lues.size() + " ligne(s) lues de " + requete.table()
                        + " demandent " + o.length + " octets, la zone en a " + t);
            }
            if (o.length > 0) {
                i.memory().write((int) d, o);
            }
            debut = d;
            ecrits = o;
            lignes = canoniques(lues);
            return new long[] {lues.size()};
        }
    }

    /**
     * Les octets des lignes lues, tels que l'hôte les écrit à partir de `debut` : les blocs, un par ligne, sans
     * alignement, colonnes dans l'ordre du manifeste ; puis les octets des textes, ligne par ligne, colonne par
     * colonne. Dans un bloc : l'uuid en 16 octets, dans l'ordre de son écriture ; un `Int` en 8 octets petit-boutistes ;
     * un `Bool` en un octet, 0 ou 1 ; un texte en deux i32 petit-boutistes, son adresse dans la mémoire puis sa
     * longueur en octets (UTF-8).
     */
    static byte[] ecrireLesLignes(Requete q, List<Object[]> lignes, long debut) {
        long total = (long) lignes.size() * q.bloc();
        List<byte[]> textes = new ArrayList<>();
        for (Object[] l : lignes) {
            for (int k = 0; k < q.colonnes().size(); k++) {
                if (q.colonnes().get(k).type().genre() == 'T') {
                    byte[] b = ((String) l[k]).getBytes(StandardCharsets.UTF_8);
                    textes.add(b);
                    total += b.length;
                }
            }
        }
        if (total > (long) PAGES * PAGE) {
            throw new RefusDeLHote("les lignes lues de " + q.table() + " font " + total + " octets, plus que la memoire au"
                    + " plafond de l'hote");
        }
        ByteBuffer o = ByteBuffer.allocate((int) total).order(ByteOrder.LITTLE_ENDIAN);
        int texte = 0;
        long adresse = debut + (long) lignes.size() * q.bloc();
        for (Object[] l : lignes) {
            for (int k = 0; k < q.colonnes().size(); k++) {
                switch (q.colonnes().get(k).type().genre()) {
                    case 'U': {
                        UUID u = (UUID) l[k];
                        o.order(ByteOrder.BIG_ENDIAN).putLong(u.getMostSignificantBits())
                                .putLong(u.getLeastSignificantBits()).order(ByteOrder.LITTLE_ENDIAN);
                        break;
                    }
                    case 'I':
                        o.putLong((Long) l[k]);
                        break;
                    case 'B':
                        o.put((byte) (((Boolean) l[k]) ? 1 : 0));
                        break;
                    default: {
                        byte[] b = textes.get(texte++);
                        o.putInt((int) adresse).putInt(b.length);
                        adresse += b.length;
                        break;
                    }
                }
            }
        }
        for (byte[] b : textes) {
            o.put(b);
        }
        return o.array();
    }

    /** Les lignes lues, sous leur forme canonique (voir Issue). */
    private static List<List<String>> canoniques(List<Object[]> lignes) {
        List<List<String>> l = new ArrayList<>();
        for (Object[] v : lignes) {
            List<String> ligne = new ArrayList<>();
            for (Object x : v) {
                ligne.add(String.valueOf(x));
            }
            l.add(ligne);
        }
        return l;
    }

    /**
     * Ce que l'hôte contrôle de ce qu'une route qui lit rend : deux valeurs ; la lecture a eu lieu ; la liste rendue est
     * exactement celle que l'hôte a écrite (même début, même nombre de lignes) ; les octets de la zone n'ont pas changé
     * depuis (le module ne peut pas écrire dans sa mémoire : aucune instruction d'écriture n'est admise, I01 ; ce
     * contrôle ne sert que si cela changeait). L'issue porte les lignes, telles que la base les a rendues.
     */
    private Issue verifierUneLecture(Instance i, String route, LectureEnCours en, long[] rendu) {
        if (rendu == null || rendu.length != 2) {
            return Issue.de("hote", "nombre de resultats : " + (rendu == null ? 0 : rendu.length) + ", le type List<"
                    + en.requete.table() + "> en annonce 2");
        }
        if (!en.lue) {
            return Issue.de("hote", "la route " + texte(route) + " rend une liste sans avoir lu la table "
                    + en.requete.table() + " : une route qui lit rend les lignes lues");
        }
        long debut = rendu[0] & 0xFFFFFFFFL;
        long nombre = rendu[1] & 0xFFFFFFFFL;
        if (debut != en.debut || nombre != en.lignes.size()) {
            return Issue.de("hote", "la route rend la liste (" + debut + ", " + nombre + ") ; l'hote a ecrit "
                    + en.lignes.size() + " ligne(s) a partir de " + en.debut + " : une route qui lit rend exactement les"
                    + " lignes lues");
        }
        byte[] vus = en.ecrits.length == 0 ? new byte[0] : i.memory().readBytes((int) en.debut, en.ecrits.length);
        if (!Arrays.equals(vus, en.ecrits)) {
            return Issue.de("hote", "les lignes de la zone ont change apres la lecture : l'hote ne rend que ce qu'il a"
                    + " lu");
        }
        return Issue.lignes(en.lignes);
    }

    /** qui rend les lignes d'une page : la base (Base.lire), ou, dans un banc, l'essai (pageSurDesLignes). */
    interface LecteurDePage {
        List<Object[]> lire(Requete q, UUID apres);
    }

    /**
     * la page d'un appel servi : l'import `hote.<Table>.page(debut, taille, apres, haut, bas)`, joué une fois au plus.
     * La clé que le module demande doit être celle que l'hôte a lue lui-même dans la requête (curseurDe) : un module
     * qui en lirait une autre, ou qui l'oublierait, est refusé. La base rend les lignes que la règle de lecture laisse
     * voir, après cette clé ; l'hôte contrôle leur ordre (la clé croît strictement, depuis celle du curseur : aucune
     * ligne en double), en garde au plus LIGNES_PAR_PAGE, et celles dont les textes tiennent dans la page (au moins
     * une) ; s'il en reste, il y a une suite. Il écrit d'avance le JSON attendu (jsonDUnePage), que verifierUnePage
     * compare à celui du module.
     */
    private final class PageEnCours {
        final Page page;
        final LecteurDePage lecteur;
        final UUID apres;
        byte[] attendu;

        PageEnCours(Page page, LecteurDePage lecteur, UUID apres) {
            this.page = page;
            this.lecteur = lecteur;
            this.apres = apres;
        }

        long[] lire(Instance i, long[] arguments) {
            if (attendu != null) {
                throw new RefusDeLHote("deuxieme page de la table " + page.table() + " dans le meme appel : le compilateur"
                        + " n'en demande qu'une");
            }
            long d = arguments[0] & 0xFFFFFFFFL;
            long t = arguments[1] & 0xFFFFFFFFL;
            long taille = tailleDeLaMemoire(i);
            if (d > taille || t > taille - d || t < page.octetsDeLaZone()) {
                throw new RefusDeLHote("zone d'une page de " + page.table() + " hors de la memoire, ou trop petite : ["
                        + d + ", " + d + " + " + t + "), la memoire a " + taille + " octets, la page en demande "
                        + page.octetsDeLaZone());
            }
            UUID demandee = arguments[2] == 0 ? null : new UUID(arguments[3], arguments[4]);
            if (!java.util.Objects.equals(demandee, apres) || (arguments[2] != 0 && arguments[2] != 1)
                    || (demandee == null && (arguments[3] != 0 || arguments[4] != 0))) {
                throw new RefusDeLHote("le module demande une page de " + page.table() + " apres une autre cle que celle de"
                        + " la requete");
            }
            List<Object[]> lues = lecteur.lire(apres == null ? page.premiere() : page.suivante(), apres);
            List<Object[]> gardees = pageDe(page, lues, apres);
            boolean suite = gardees.size() < lues.size();
            byte[] o = ecrireLesLignes(page.premiere(), gardees, d);
            if (o.length > t) {
                throw new RefusDeLHote("les lignes d'une page de " + page.table() + " font " + o.length + " octets, la zone"
                        + " en a " + t);
            }
            attendu = jsonDUnePage(page.premiere().colonnes(), gardees, suite);
            if (o.length > 0) {
                i.memory().write((int) d, o);
            }
            return new long[] {gardees.size(), suite ? 1 : 0};
        }
    }

    /**
     * les lignes d'une page parmi celles que la base rend (LIGNES_PAR_PAGE + 1 au plus) : dans l'ordre strict de la
     * clé, après `apres` (RefusDeLHote sinon) ; au plus LIGNES_PAR_PAGE, et OCTETS_DES_TEXTES_D_UNE_PAGE octets de
     * textes, sauf la première ligne, qui sort toujours (Page.textes, la place, est donc le plus grand des deux).
     */
    static List<Object[]> pageDe(Page page, List<Object[]> lues, UUID apres) {
        List<Colonne> colonnes = page.premiere().colonnes();
        int cle = 0;
        while (!colonnes.get(cle).type().ecrit().equals("Id")) {
            cle++;
        }
        UUID avant = apres;
        List<Object[]> gardees = new ArrayList<>();
        long textes = 0;
        boolean pleine = false;
        for (Object[] l : lues) {
            UUID u = (UUID) l[cle];
            if (avant != null && !apresDansLOrdre(avant, u)) {
                throw new RefusDeLHote("la base rend une ligne de " + page.table() + " hors de l'ordre de la cle, ou avant le"
                        + " curseur");
            }
            avant = u;
            for (int k = 0; k < colonnes.size(); k++) {
                if (colonnes.get(k).type().genre() == 'T') {
                    textes += ((String) l[k]).getBytes(StandardCharsets.UTF_8).length;
                }
            }
            pleine |= gardees.size() == LIGNES_PAR_PAGE || (!gardees.isEmpty() && textes > OCTETS_DES_TEXTES_D_UNE_PAGE);
            if (!pleine) {
                gardees.add(l);
            }
        }
        return gardees;
    }

    /** Vrai si b vient strictement après a dans l'ordre d'un `uuid` de PostgreSQL : celui de ses 16 octets, sans signe. */
    static boolean apresDansLOrdre(UUID a, UUID b) {
        int c = Long.compareUnsigned(b.getMostSignificantBits(), a.getMostSignificantBits());
        return c > 0 || (c == 0 && Long.compareUnsigned(b.getLeastSignificantBits(), a.getLeastSignificantBits()) > 0);
    }

    /**
     * le JSON d'une page, refait par l'hôte depuis les lignes que la base a rendues et les colonnes du manifeste, sans
     * rien prendre au module : `{"lignes":[{"id":"...",...},...],"suite":"<clé>"}`, la clé de la dernière ligne s'il y
     * a une suite, `null` sinon ; une chaîne échappe `"`, `\\` et un octet de 0x00 à 0x1F (`\\u00xx`), rien d'autre.
     */
    static byte[] jsonDUnePage(List<Colonne> colonnes, List<Object[]> lignes, boolean suite) {
        StringBuilder s = new StringBuilder("{\"lignes\":[");
        Object derniere = null;
        for (Object[] l : lignes) {
            s.append(derniere == null ? "{" : ",{");
            for (int k = 0; k < l.length; k++) {
                Colonne c = colonnes.get(k);
                s.append(k == 0 ? "\"" : ",\"").append(c.nom()).append("\":");
                switch (c.type().genre()) {
                    case 'I':
                    case 'B':
                        s.append(l[k]);
                        break;
                    case 'U':
                        s.append('"').append(l[k]).append('"');
                        break;
                    default:
                        chaineJson(s, (String) l[k]);
                        break;
                }
                derniere = c.type().ecrit().equals("Id") ? l[k] : derniere;
            }
            s.append('}');
        }
        s.append("],\"suite\":");
        if (suite) {
            s.append('"').append(derniere).append('"');
        } else {
            s.append("null");
        }
        return s.append('}').toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void chaineJson(StringBuilder s, String v) {
        s.append('"');
        for (int k = 0; k < v.length(); k++) {
            char c = v.charAt(k);
            if (c == '"' || c == '\\') {
                s.append('\\').append(c);
            } else if (c < 0x20) {
                s.append("\\u00").append(Character.forDigit(c >> 4, 16)).append(Character.forDigit(c & 15, 16));
            } else {
                s.append(c);
            }
        }
        s.append('"');
    }

    /**
     * la seconde barrière : ce que l'export d'une page rend. Une zone de la mémoire, pas plus grande que le JSON le
     * plus long de la page ; la page a été demandée ; les octets sont exactement ceux que l'hôte a refaits
     * (jsonDUnePage) : ni un champ de plus, ni une ligne de plus, ni un échappement autre. Rien de ce qui diffère ne
     * sort, et le message ne montre aucune valeur.
     */
    private Issue verifierUnePage(Instance i, String route, PageEnCours pc, long[] rendu) {
        if (rendu == null || rendu.length != 2) {
            return Issue.de("hote", "l'export HTTP rend " + (rendu == null ? 0 : rendu.length) + " valeur(s), deux"
                    + " attendues");
        }
        long debut = rendu[0] & 0xFFFFFFFFL;
        long longueur = rendu[1] & 0xFFFFFFFFL;
        long taille = tailleDeLaMemoire(i);
        if (debut > taille || longueur > taille - debut || longueur > pc.page.octetsDuJson()) {
            return Issue.de("hote", "zone hors de la memoire, ou plus grande que la page : l'export HTTP de " + texte(route)
                    + " rend [" + debut + ", " + debut + " + " + longueur + "), la memoire a " + taille + " octets, une page"
                    + " au plus " + pc.page.octetsDuJson());
        }
        if (pc.attendu == null) {
            return Issue.de("hote", "la route " + texte(route) + " rend une page sans l'avoir lue");
        }
        byte[] json = longueur == 0 ? new byte[0] : i.memory().readBytes((int) debut, (int) longueur);
        if (!Arrays.equals(json, pc.attendu)) {
            return Issue.de("hote", "le JSON que le module ecrit pour une page de " + pc.page.table() + " (" + json.length
                    + " octets) n'est pas celui que l'hote refait depuis les lignes lues (" + pc.attendu.length
                    + " octets) : rien ne sort");
        }
        return Issue.rend(rendu, json);
    }

    /** ce qu'une lecture servie rend : l'issue de l'appel, et sa cause pour le journal (CAUSE_*). */
    record PageServie(Issue issue, int cause) {
    }

    /**
     * null si la route de ce nom est servie page par page ; sinon pourquoi elle ne l'est pas, pour le journal (501) :
     * le module n'en a pas l'export (compilé sans --http, ou la table des comptes), ou le texte des règles de la base
     * n'a pas été contrôlé au démarrage (une lecture ne tient que par elles).
     */
    String lecturePasServie(String nom) {
        if (page(nom) == null) {
            return "lecture pas servie : aucun export HTTP pour cette route (sans --http, ou la table des comptes)";
        }
        return reglesControlees ? null : "lecture pas servie : le texte des regles de la base n'a pas ete controle (--empreinte-des-regles)";
    }

    /** La page de la table que cette route rend, ou null si elle n'est pas servie page par page. */
    private Page page(String nom) {
        Route r = nom == null ? null : routes.get(nom);
        Page p = r == null || badge == null || !servies.contains(nom) || r.resultat().tableDeLaListe() == null
                ? null : lesPages.get(r.resultat().tableDeLaListe());
        Filtre f = p == null ? null : filtres.get(nom);
        return f == null ? p : new Page(p.nom(), p.textes(), f.premiere(), f.suivante());
    }

    /** ce qui filtre un appel : la route filtre-t-elle, et par quoi (null : segment mal écrit, ou aucun). */
    private record FiltreLie(Filtre filtre, UUID valeur) {
        boolean fautive() {
            return filtre != null && valeur == null;
        }
    }

    /**
     * la valeur du filtre de cette route : l'identité de la session, jamais prise dans la requête ; ou le segment du
     * chemin, un uuid de 36 octets en minuscules et rien d'autre, lu par l'hôte : le module ne la voit pas.
     */
    private FiltreLie valeurDuFiltre(String nom, UUID identite, String segment) {
        Filtre f = filtres.get(nom);
        if (f == null) {
            return new FiltreLie(null, null);
        }
        return new FiltreLie(f, f.moi() ? identite : segment != null && UUID_ECRIT.matcher(segment).matches()
                ? UUID.fromString(segment) : null);
    }

    /** Le lecteur d'une page : la base, avec le filtre de la route ; aucune ligne d'une autre valeur ne passe. */
    private static LecteurDePage lecteur(Base b, FiltreLie v) {
        return v.filtre() == null ? b::lire : (q, apres) -> controlerLeFiltre(b.lire(q, apres, v.valeur()), v.filtre(), v.valeur());
    }

    /** seconde barrière : chaque ligne rendue porte la valeur du filtre, sinon rien ne sort. */
    static List<Object[]> controlerLeFiltre(List<Object[]> lignes, Filtre f, UUID valeur) {
        for (Object[] l : lignes) {
            if (!valeur.equals(l[f.rang()])) {
                throw new RefusDeLHote("la base rend une ligne qui ne passe pas le filtre de la route : page refusee");
            }
        }
        return lignes;
    }

    /** la clé du curseur de cette requête, lue par l'hôte ; null si elle n'en porte pas un bien écrit. */
    static UUID curseurDe(byte[] requete) {
        Matcher m = FORME_DU_CURSEUR.matcher(new String(requete, StandardCharsets.ISO_8859_1));
        return m.matches() ? UUID.fromString(m.group(1)) : null;
    }

    /**
     * une page servie en HTTP, `GET` sur une route `connected` qui lit une table, avec le cookie de session et les
     * octets bruts de la requête. Dans cet ordre : l'hôte sain et le badge ; la route rend des pages ; le texte des
     * règles contrôlé ; la session de ce cookie, contrôlée à nouveau (l'identité ne vient que d'elle) ; la taille de
     * la requête ; le quota des lectures, à part de celui des écritures, qui compte toute lecture, refusée par le
     * module comprise ; puis l'appel : le module lit le curseur (refus 7 et 11), demande la page, écrit son JSON, et
     * l'hôte le compare au sien (verifierUnePage). Rien n'est gardé d'une page à l'autre : le curseur est la clé de la
     * dernière ligne reçue, et la règle de lecture est appliquée à chaque page par la base, sous l'identité de la
     * session ; un curseur forgé ne donne donc que des lignes que la première page aurait fini par donner. La
     * transaction, en lecture seule, est toujours annulée.
     */
    PageServie lireEnHttp(String nom, String cookie, byte[] requete) {
        return lireEnHttp(nom, null, cookie, requete);
    }

    /** La même ; `segment`, celui que le chemin de la route reçoit (Cible), ou null : le filtre d'une lecture. */
    PageServie lireEnHttp(String nom, String segment, String cookie, byte[] requete) {
        String m = raisonDuMalade();
        if (m != null) {
            return new PageServie(Issue.de("malade", m).en(0), CAUSE_AVANT);
        }
        if (badge == null) {
            return new PageServie(Issue.de("avant", SANS_BADGE).en(0), CAUSE_AVANT);
        }
        String pourquoi = requete == null ? "requete absente (null)" : lecturePasServie(nom);
        if (pourquoi != null) {
            return new PageServie(Issue.de("avant", pourquoi).en(0), CAUSE_AVANT);
        }
        IssueDuBadge c = controlerLaSession(cookie, false, null);
        if (!c.genre().equals("admise")) {
            return new PageServie(Issue.de(c.genre(), c.message()).en(0), c.cause());
        }
        if (requete.length > OCTETS_D_UNE_REQUETE) {
            return new PageServie(Issue.de("avant", "requete de " + requete.length + " octets, plus que "
                    + OCTETS_D_UNE_REQUETE).en(0), CAUSE_AVANT);
        }
        UUID identite = c.identite();
        if (!quotaDesLectures.essayer(identite)) {
            return new PageServie(Issue.de("limite", QUOTA_DES_LECTURES_ATTEINT).en(0), CAUSE_QUOTA);
        }
        Voies vs = voies;
        Voie v = vs.prendre();
        if (v == null) {
            return new PageServie(sansVoie(), CAUSE_ATTENTE_ECHUE);
        }
        Appel a = null;
        try {
            a = declarer(cookie, identite);
            return a == null ? new PageServie(Issue.de("refusee", "aucune session ouverte pour ce cookie").en(0),
                    CAUSE_SANS_SESSION) : lireUnePage(v, nom, segment, identite, requete);
        } finally {
            retirer(a);
            rendre(vs, v);
        }
    }

    /**
     * Unisson : les appels de module que les lectures sans compte prennent ensemble, au plus, et celles qui attendent
     * leur tour, au plus ATTENTE_D_UN_VISITEUR ms. Qui n'a pas de compte ne peut être compté à part : il n'a qu'une
     * part fixe du serveur, la moitié des appels et le quart des lecteurs ; le reste est toujours aux comptes.
     */
    static final int VISITEURS = APPELS / 2;
    static final int VISITEURS_EN_ATTENTE = 8;
    static final long ATTENTE_D_UN_VISITEUR = 1000;
    private final java.util.concurrent.Semaphore visiteurs = new java.util.concurrent.Semaphore(VISITEURS, true);
    private final java.util.concurrent.Semaphore visiteursPresents = new java.util.concurrent.Semaphore(VISITEURS
            + VISITEURS_EN_ATTENTE);

    /**
     * une page servie en HTTP à qui n'a pas de compte : une route SANS `connected`, dont le module a l'export et dont
     * la page n'a aucune condition (verifierLesPages). Aucun cookie n'est lu, aucune identité n'est posée
     * (`app.user_id` vide) : la règle de lecture de la base reste seule juge, et il faut donc qu'elle ait été
     * contrôlée (lecturePasServie). `occupe` quand la part des visiteurs est prise.
     */
    PageServie lireSansCompte(String nom, byte[] requete) {
        return lireSansCompte(nom, null, requete);
    }

    /** La même ; `segment`, celui que le chemin de la route reçoit (Cible), ou null : le filtre d'une lecture. */
    PageServie lireSansCompte(String nom, String segment, byte[] requete) {
        String m = raisonDuMalade();
        if (m != null) {
            return new PageServie(Issue.de("malade", m).en(0), CAUSE_AVANT);
        }
        Route r = nom == null ? null : routes.get(nom);
        String pourquoi = requete == null || r == null || r.connecte() ? "pas une route sans `connected`" : lecturePasServie(nom);
        if (pourquoi == null && requete.length > OCTETS_D_UNE_REQUETE) {
            pourquoi = "requete de plus de " + OCTETS_D_UNE_REQUETE + " octets";
        }
        if (pourquoi != null) {
            return new PageServie(Issue.de("avant", pourquoi).en(0), CAUSE_AVANT);
        }
        if (valeurDuFiltre(nom, null, segment).fautive()) {
            return new PageServie(FILTRE_MAL_ECRIT, CAUSE_AUCUNE); // avant de prendre une place des visiteurs
        }
        return enVisiteur(() -> {
            Voies vs = voies;
            Voie v = vs.prendre();
            if (v == null) {
                return new PageServie(sansVoie(), CAUSE_ATTENTE_ECHUE);
            }
            try {
                return lireUnePage(v, nom, segment, null, requete);
            } finally {
                rendre(vs, v);
            }
        });
    }

    /** Joue cette lecture dans la part des visiteurs, ou rend `occupe` ; pas privé : l'essai de la part (EssaisUnisson). */
    PageServie enVisiteur(java.util.function.Supplier<PageServie> lecture) {
        PageServie occupe = new PageServie(Issue.de("occupe", "la part des lectures sans compte est prise").en(0), CAUSE_AVANT);
        if (!visiteursPresents.tryAcquire()) {
            return occupe;
        }
        try {
            if (!Attentes.prendre(visiteurs, ATTENTE_D_UN_VISITEUR)) {
                return occupe;
            }
            try {
                return lecture.get();
            } finally {
                visiteurs.release();
            }
        } finally {
            visiteursPresents.release();
        }
    }

    /** Un segment de chemin qui n'est pas un uuid en minuscules : 400, comme une valeur mal écrite lue par le module. */
    private static final Issue FILTRE_MAL_ECRIT = Issue.refus(11).en(0);

    private PageServie lireUnePage(Voie v, String nom, String segment, UUID identite, byte[] requete) {
        FiltreLie filtre = valeurDuFiltre(nom, identite, segment);
        if (filtre.fautive()) {
            return new PageServie(FILTRE_MAL_ECRIT, CAUSE_AUCUNE);
        }
        Object o = baseDeLAppel(v);
        if (o instanceof Issue) {
            Issue i = (Issue) o;
            return new PageServie(i, i.genre().equals("indisponible") ? causeDIndisponible(i.detail()) : CAUSE_BASE);
        }
        Base b = (Base) o;
        byte[] octets = requete.clone();
        long fin = v.fin;
        Issue issue = executer(() -> {
            try {
                // Sans compte : `app.user_id` vide, donc aucun utilisateur pour la base.
                b.commencer(identite == null ? "" : identite.toString(), fin);
                return appelerUnePage(nom, octets, lecteur(b, filtre));
            } finally {
                // Toujours ROLLBACK, comme toute lecture.
                b.finir();
            }
        }, v.temps);
        if (estMalade()) {
            // Un fil d'appel tourne peut-être encore sur la connexion : elle est fermée sans l'attendre.
            b.abandonner();
        }
        return new PageServie(issue, issue.genre().equals("base") ? CAUSE_BASE : CAUSE_AUCUNE);
    }

    /** L'appel de l'export d'une page, sur le fil de l'appel : la requête placée, l'export, puis verifierUnePage. */
    private Issue appelerUnePage(String nom, byte[] requete, LecteurDePage lecteur) {
        PageEnCours pc = new PageEnCours(page(nom), lecteur, curseurDe(requete));
        try (Instance i = instancier(null, null, pc)) {
            long[] place = placer(i, requete);
            return verifierUnePage(i, nom, pc, appelerLaFonction(i, PREFIXE_HTTP + nom, place[0], place[1]));
        }
    }

    /**
     * pour un banc seulement (hote\base\EssaisFils.java ; pas public ; HORS_DU_BANC sinon) : la première page de cette
     * route sous une identité d'essai, sur la base, par une voie : lireEnHttp sans session ni quota.
     */
    Issue lireUnePagePourLeBanc(String nom, UUID identite) {
        if (!banc) {
            return Issue.de("avant", HORS_DU_BANC).en(0);
        }
        Voies vs = voies;
        Voie v = vs.prendre();
        if (v == null) {
            return sansVoie();
        }
        try {
            return lireUnePage(v, nom, null, identite, new byte[0]).issue();
        } finally {
            rendre(vs, v);
        }
    }

    /**
     * pour un banc seulement (hote\http\EssaisPages.java ; pas public ; HORS_DU_BANC sinon) : une page sur des lignes
     * que l'essai donne, sans base, ni session, ni quota : ce que le module et la seconde barrière en font.
     */
    Issue pageSurDesLignes(String nom, byte[] requete, LecteurDePage lecteur) {
        if (!banc) {
            return Issue.de("avant", HORS_DU_BANC).en(0);
        }
        String m = raisonDuMalade();
        if (m != null || page(nom) == null) {
            return Issue.de(m == null ? "avant" : "malade", m == null ? "pas une route rendue page par page" : m).en(0);
        }
        byte[] octets = requete.clone();
        return surUneVoie(() -> appelerUnePage(nom, octets, lecteur));
    }

    /**
     * Une instance neuve : la mémoire posée par l'hôte, `hote.refuser` s'il est importé, chaque lecture du manifeste,
     * liée à la lecture en cours `en` (null : aucune, et la lecture refuse d'être jouée), et chaque écriture du
     * manifeste, liée à l'écriture en cours `ec` (null : aucune ; une écriture refuse d'être jouée hors de l'appel de
     * SA route : une lecture n'écrit jamais, une route n'écrit que par son import). withStart(false) n'empêche que
     * l'appel d'un export nommé `_start` : Endive 1.3.1 joue toujours la section `start` à l'instanciation
     * (Instance.initialize, lu dans le bytecode ; essai S08). L'hôte refuse cette section au chargement (parcourir,
     * essai F58) ; et l'instanciation se fait sur le fil de l'appel, sous le temps maximal.
     */
    private Instance instancier(LectureEnCours en, EcritureEnCours ec) {
        return instancier(en, ec, null);
    }

    /** la même instance, chaque import de page liée à la page en cours `pc` (null : aucune, et elle refuse). */
    private Instance instancier(LectureEnCours en, EcritureEnCours ec, PageEnCours pc) {
        instanciations.incrementAndGet();
        // le compte des instructions de cette instance, donc de cet appel (une instance par appel).
        long[] compte = {0};
        long plafond = instructionsMax;
        Instance.Builder b = Instance.builder(lu).withStart(false).withMemoryFactory(ByteArrayMemory::new)
                .withUnsafeExecutionListener((instruction, pile) -> {
                    if (++compte[0] > plafond) {
                        throw new TropDInstructions(plafond);
                    }
                });
        if (pages >= 0) {
            b = b.withMemoryLimits(new MemoryLimits(pages, pages));
        }
        if (refus || !requetes.isEmpty() || !ecritures.isEmpty()) {
            ImportValues.Builder v = ImportValues.builder();
            if (refus) {
                v = v.addFunction(REFUSER);
            }
            for (Requete q : requetes.values()) {
                v = v.addFunction(new HostFunction("hote", q.nom(), FunctionType.of(List.of(ValType.I32, ValType.I32),
                        List.of(ValType.I32)), (instance, arguments) -> {
                            if (en == null || en.requete != q) {
                                throw new RefusDeLHote("lecture de " + q.table() + " hors de l'appel d'une route qui la"
                                        + " lit");
                            }
                            return en.lire(instance, arguments);
                        }));
            }
            for (EcritureDeRoute e : ecritures.values()) {
                // Le type de l'import, celui que verifierLeManifeste a comparé au manifeste et au module.
                List<ValType> parametres = new ArrayList<>();
                for (String g : e.signature().parametres()) {
                    parametres.add(g.equals("i32") ? ValType.I32 : ValType.I64);
                }
                v = v.addFunction(new HostFunction("hote", e.nom(), FunctionType.of(parametres,
                        List.of(ValType.I64, ValType.I64)), (instance, arguments) -> {
                            if (ec == null || ec.ecriture != e) {
                                throw new RefusDeLHote("ecriture de " + e.table() + " hors de l'appel de la route qui"
                                        + " l'ecrit");
                            }
                            return ec.ecrire(instance, tailleDeLaMemoire(instance), arguments);
                        }));
            }
            for (Page p : lesPages.values()) {
                v = v.addFunction(new HostFunction("hote", p.nom(), FunctionType.of(List.of(ValType.I32, ValType.I32,
                        ValType.I32, ValType.I64, ValType.I64), List.of(ValType.I32, ValType.I32)),
                        (instance, arguments) -> {
                            if (pc == null || !pc.page.nom().equals(p.nom())) { // le nom : la page d'une route filtrée est refaite
                                throw new RefusDeLHote("page de " + p.table() + " hors de l'appel d'une route qui la rend");
                            }
                            return pc.lire(instance, arguments);
                        }));
            }
            b = b.withImportValues(v.build());
        }
        return b.build();
    }

    /**
     * Appelle une fonction exportée, après les contrôles qu'Endive ne fait pas : autant d'arguments que de paramètres
     * dans son type, et chaque i32 sous sa forme canonique. C'est le second contrôle : pour une route,
     * fauteDesArguments a déjà comparé les arguments au manifeste ; celui-ci les compare au type que le module donne
     * (essais F90 à F92, qui l'appellent seul). Une lecture hors de la mémoire par le module, qu'Endive 1.3.1 signale
     * par WasmRuntimeException et non par TrapException, devient PiegeDuModule : c'est le module qui s'arrête, pas le
     * moteur.
     */
    static long[] appelerLaFonction(Instance i, String nom, long... arguments) {
        FunctionType t = i.exportType(nom);
        if (arguments.length != t.params().size()) {
            throw new AvantLAppel(texte(nom) + " est de type " + signature(t).ecrite() + " ; l'appel donne "
                    + arguments.length + " argument(s)");
        }
        for (int k = 0; k < arguments.length; k++) {
            if (ValType.I32.equals(t.params().get(k))
                    && (arguments[k] < Integer.MIN_VALUE || arguments[k] > Integer.MAX_VALUE)) {
                throw new AvantLAppel("l'argument " + (k + 1) + ", " + arguments[k] + ", n'est pas un i32 sous sa forme"
                        + " canonique (de -2147483648 a 2147483647)");
            }
        }
        try {
            return i.export(nom).apply(arguments);
        } catch (WasmRuntimeException e) {
            String m = e.getMessage();
            if (m != null && m.startsWith(HORS_DE_LA_MEMOIRE)) {
                throw new PiegeDuModule(e);
            }
            throw e;
        }
    }

    /** Le début du message d'Endive 1.3.1 pour une lecture ou une écriture hors de la mémoire (ByteArrayMemory). */
    static final String HORS_DE_LA_MEMOIRE = "out of bounds memory access";

    /** Un piège du module qu'Endive ne lève pas en TrapException : la lecture hors de la mémoire. */
    static final class PiegeDuModule extends RuntimeException {
        private static final long serialVersionUID = 1L;

        PiegeDuModule(WasmRuntimeException e) {
            super(e.getMessage(), e);
        }
    }

    private long tailleDeLaMemoire(Instance i) {
        return pages < 0 ? 0 : (long) i.memory().pages() * PAGE;
    }

    /** Place un texte : `reserver(n)`, la place rendue doit être dans la mémoire, puis les octets y sont écrits. */
    private long[] placer(Instance i, byte[] octets) {
        long[] r = appelerLaFonction(i, "reserver", octets.length);
        if (r == null || r.length != 1) {
            throw new RefusDeLHote("reserver rend " + (r == null ? 0 : r.length) + " valeur(s), une attendue");
        }
        long debut = r[0] & 0xFFFFFFFFL;
        long taille = tailleDeLaMemoire(i);
        if (debut > taille || octets.length > taille - debut) {
            throw new RefusDeLHote("zone hors de la memoire : reserver rend " + debut + " pour " + octets.length
                    + " octet(s), la memoire en a " + taille);
        }
        if (octets.length > 0) {
            i.memory().write((int) debut, octets);
        }
        return new long[] {debut, octets.length};
    }

    /**
     * Ce que l'hôte contrôle de ce qu'une route rend, comme le banc : le nombre de valeurs du type ; un `Int` borné dans
     * ses bornes ; un `Bool` 0 ou 1 ; un texte : une zone de la mémoire (sans signe), de l'UTF-8 bien formé sans NUL
     * (décodeur strict de Java), un nombre de caractères dans ses bornes.
     */
    private Issue verifier(Instance i, Route r, long[] rendu) {
        TypeDeRoute t = r.resultat();
        int attendus = t.valeurs().size();
        if (rendu == null || rendu.length != attendus) {
            return Issue.de("hote", "nombre de resultats : " + (rendu == null ? 0 : rendu.length) + ", le type "
                    + t.ecrit() + " en annonce " + attendus);
        }
        if (t.genre() == 'I') {
            if (t.borne() && (rendu[0] < t.min() || rendu[0] > t.max())) {
                return Issue.de("hote", "hors des bornes : " + rendu[0] + " n'est pas un " + t.ecrit());
            }
            return Issue.rend(rendu, null);
        }
        if (t.genre() == 'B') {
            if (rendu[0] != 0 && rendu[0] != 1) {
                return Issue.de("hote", "Bool ni 0 ni 1 : la route rend " + rendu[0]);
            }
            return Issue.rend(rendu, null);
        }
        long debut = rendu[0] & 0xFFFFFFFFL;
        long longueur = rendu[1] & 0xFFFFFFFFL;
        long taille = tailleDeLaMemoire(i);
        String zone = "[" + debut + ", " + debut + " + " + longueur + ")";
        if (debut > taille || longueur > taille - debut) {
            return Issue.de("hote", "zone hors de la memoire : le texte rendu est la zone " + zone + ", la memoire a "
                    + taille + " octets");
        }
        byte[] octets = longueur == 0 ? new byte[0] : i.memory().readBytes((int) debut, (int) longueur);
        String faute = fauteDUnTexte(octets);
        if (faute != null) {
            return Issue.de("hote", faute + " : le texte rendu, zone " + zone + ", " + montrer(octets));
        }
        String s = new String(octets, StandardCharsets.UTF_8);
        long n = s.codePointCount(0, s.length());
        if (t.borne() && (n < t.min() || n > t.max())) {
            return Issue.de("hote", "hors des bornes : un texte rendu de " + n + " caractere(s) n'est pas un "
                    + t.ecrit());
        }
        return Issue.rend(rendu, octets);
    }

    /** le motif du refus d'un texte à écrire qui a un caractère invisible, de contrôle ou mal placé (400). */
    static final int MOTIF_CARACTERE = 13;
    /** Au plus ce nombre de signes combinés (accents, points voyelles) de suite. */
    static final int SIGNES_DE_SUITE = 4;

    /**
     * Refusés partout dans un texte écrit, {premier, dernier} dans l'ordre : les commandes (sauf la tabulation et le saut de
     * ligne), les caractères de format (Cf d'Unicode 16.0, donc les commandes de direction U+202A à U+202E et U+2066 à U+2069),
     * les séparateurs U+2028 et U+2029, les autres « ignorables par défaut », les non-caractères. Hors de la table, et contrôlés
     * à leur place : les cinq invisibles permis et les sélecteurs de variante. Figée, comme CaracteresInterdits du compilateur.
     */
    private static final int[][] TROMPEURS = {
        {0x0000, 0x0008}, {0x000B, 0x001F}, {0x007F, 0x009F}, {0x00AD, 0x00AD}, {0x034F, 0x034F}, {0x0600, 0x0605},
        {0x06DD, 0x06DD}, {0x070F, 0x070F}, {0x0890, 0x0891}, {0x08E2, 0x08E2}, {0x115F, 0x1160}, {0x17B4, 0x17B5},
        {0x180E, 0x180E}, {0x200B, 0x200B}, {0x2028, 0x202E}, {0x2060, 0x206F}, {0x3164, 0x3164}, {0xD800, 0xDFFF},
        {0xFDD0, 0xFDEF}, {0xFEFF, 0xFEFF}, {0xFFA0, 0xFFA0}, {0xFFF0, 0xFFFB}, {0xFFFE, 0xFFFF}, {0x110BD, 0x110BD},
        {0x110CD, 0x110CD}, {0x13430, 0x1343F}, {0x1BCA0, 0x1BCA3}, {0x1D173, 0x1D17A}, {0xE0000, 0xE00FF},
        {0xE01F0, 0xE0FFF},
    };

    /**
     * la règle des caractères de tout texte qu'une route écrit (celle de la page, critiques-films, MODELE.md, « La
     * règle des textes », refaite ici : qui appelle l'API sans la page la rencontre aussi). Rend la place du premier
     * caractère fautif, ou -1 :
     * - un caractère de TROMPEURS, ou les deux derniers points d'un plan (non-caractères) ;
     * - deux des cinq invisibles permis de suite (U+200C à U+200F, U+061C : persan, écritures indiennes, émojis composés, textes
     *   de droite à gauche) ;
     * - un sélecteur de variante ailleurs que juste après ce qu'il précise : un idéogramme (U+FE00 à U+FE0D, U+E0100 à U+E01EF),
     *   une lettre mongole (U+180B à U+180D, U+180F), un signe ou un chiffre (U+FE0E, U+FE0F) ;
     * - plus de SIGNES_DE_SUITE signes combinés de suite.
     *   Un refus, jamais un nettoyage : l'hôte n'écrit pas autre chose que ce qu'il a reçu.
     */
    static int caractereTrompeur(String s) {
        int base = -1;
        int signes = 0;
        boolean invisible = false;
        for (int k = 0; k < s.length();) {
            int c = s.codePointAt(k);
            if (c != '\t' && c != '\n' && (c < 0x20 || c >= 0x7F) && estTrompeur(c)) {
                return k;
            }
            if (c >= 0x200C && c <= 0x200F || c == 0x061C) {
                if (invisible) {
                    return k;
                }
                invisible = true;
                base = -1;
            } else if (estUnSelecteur(c)) {
                if (base < 0 || !precise(c, base)) {
                    return k;
                }
                signes++;
                base = -1;
            } else {
                int genre = Character.getType(c);
                if (genre == Character.NON_SPACING_MARK || genre == Character.ENCLOSING_MARK
                        || genre == Character.COMBINING_SPACING_MARK) {
                    if (++signes > SIGNES_DE_SUITE) {
                        return k;
                    }
                    base = -1;
                } else {
                    // Un invisible ne coupe pas une pile de signes : elle ne finit, et lui avec, qu'à un caractère qui se voit.
                    signes = 0;
                    invisible = false;
                    base = c;
                }
            }
            k += Character.charCount(c);
        }
        return -1;
    }

    private static boolean estTrompeur(int c) {
        if ((c & 0xFFFE) == 0xFFFE) {
            return true;
        }
        for (int[] l : TROMPEURS) {
            if (c <= l[1]) {
                return c >= l[0];
            }
        }
        return false;
    }

    private static boolean estUnSelecteur(int c) {
        return c >= 0xFE00 && c <= 0xFE0F || c >= 0xE0100 && c <= 0xE01EF || c >= 0x180B && c <= 0x180D || c == 0x180F;
    }

    /** Vrai si ce sélecteur de variante peut suivre ce caractère. U+2139 (un signe) est une lettre pour Unicode. */
    private static boolean precise(int selecteur, int base) {
        if (selecteur == 0xFE0E || selecteur == 0xFE0F) {
            return base == 0x2139 || !Character.isLetter(base) && !Character.isWhitespace(base) && !Character.isSpaceChar(base);
        }
        if (selecteur < 0x1900) {
            return Character.UnicodeScript.of(base) == Character.UnicodeScript.MONGOLIAN;
        }
        return Character.isIdeographic(base);
    }

    /** Null si les octets sont de l'UTF-8 bien formé sans NUL ; sinon la première faute dans l'ordre de lecture. */
    static String fauteDUnTexte(byte[] octets) {
        CharsetDecoder d = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer entree = ByteBuffer.wrap(octets);
        CoderResult r = d.decode(entree, CharBuffer.allocate(octets.length + 1), true);
        int malForme = r.isError() ? entree.position() : -1;
        for (int k = 0; k < (malForme < 0 ? octets.length : malForme); k++) {
            if (octets[k] == 0) {
                return "contient le caractere NUL";
            }
        }
        return malForme < 0 ? null : "pas de l'UTF-8 bien forme";
    }

    // ------------------------------------------------------------------ le fil, le temps, les issues

    /** Le refus d'une entrée par le module : `hote.refuser(motif)` arrête l'appel. */
    private static final class RefusDuModule extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final long motif;

        RefusDuModule(long motif) {
            super("refus " + motif, null, false, false);
            this.motif = motif;
        }
    }

    /** Un appel que l'hôte refuse de faire. */
    private static final class AvantLAppel extends RuntimeException {
        private static final long serialVersionUID = 1L;

        AvantLAppel(String message) {
            super(message);
        }
    }

    /** Ce que l'hôte refuse de croire : la place rendue par `reserver`. */
    private static final class RefusDeLHote extends RuntimeException {
        private static final long serialVersionUID = 1L;

        RefusDeLHote(String message) {
            super(message);
        }
    }

    /**
     * L'arrêt d'un appel par l'écouteur d'exécution : plus d'instructions que le plafond de l'appel. Sans pile ni
     * suppression, et son message n'est écrit que s'il est lu : elle est levée sous le moteur, et ne doit rien allouer
     * de plus que l'objet.
     */
    static final class TropDInstructions extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final long plafond;

        TropDInstructions(long plafond) {
            super(null, null, false, false);
            this.plafond = plafond;
        }

        @Override
        public String getMessage() {
            return "plus de " + plafond + " instructions executees";
        }
    }

    /** Ce qu'un appel fait sur son fil : créer son instance, appeler, contrôler ; rend son issue. */
    @FunctionalInterface
    interface Jeu {
        Issue jouer();
    }

    /** Un travail joué sur un fil à part : un appel (Jeu), ou un chargement. */
    @FunctionalInterface
    interface Travail<T> {
        T faire() throws Exception;
    }

    /** Crée le fil d'un travail : FIL pour l'hôte ; un essai en donne une qui échoue (EssaisHote, P03). */
    @FunctionalInterface
    interface Fabrique {
        Thread fil(Runnable travail, String nom);
    }

    /** Le fil de l'hôte : neuf, à la pile fixe (PILE_DU_FIL), démon (il ne retient pas la JVM). */
    static final Fabrique FIL = (travail, nom) -> {
        Thread t = new Thread(null, travail, nom, PILE_DU_FIL);
        t.setDaemon(true);
        return t;
    };

    /**
     * Comment un travail joué sur son fil a fini : sa valeur ou ce qu'il a levé ; ou le fil n'a pas démarré
     * (pasDemarre), ou l'attente a été interrompue, ou le fil tourne encore après la grâce. apresInterruption : -1 si
     * le fil n'a pas été interrompu, sinon le temps entre son interruption et sa fin (ou la fin de la grâce).
     */
    record Sortie<T>(T valeur, Throwable leve, Throwable pasDemarre, boolean hoteInterrompu, boolean tourneEncore,
            long millisecondes, long apresInterruption) {
    }

    private static final class Fil<T> implements Runnable {
        private final Travail<T> travail;
        private final boolean pileComprise;
        private final String raison;
        volatile T valeur;
        volatile Throwable leve;

        Fil(Travail<T> travail, boolean pileComprise, String raison) {
            this.travail = travail;
            this.pileComprise = pileComprise;
            this.raison = raison;
        }

        @Override
        public void run() {
            try {
                valeur = travail.faire();
            } catch (Throwable e) {
                // Le classement de l'issue se fait après, sur le fil qui attend, une fois ce fil-ci fini.
                if (estUneErreurDeLaJvm(e, pileComprise)) {
                    rendreMalade(raison, e);
                }
                leve = e;
            }
        }
    }

    /**
     * Joue un travail sur un fil neuf de la fabrique (FIL : pile fixe) : attend au plus tempsMax ms, puis interrompt
     * le fil et lui laisse GRACE ms.
     */
    static <T> Sortie<T> surUnFil(Travail<T> travail, long tempsMax, boolean pileComprise, String raison, String nom,
            Fabrique fabrique) {
        long debut = System.nanoTime();
        Fil<T> f;
        Thread fil;
        try {
            f = new Fil<>(travail, pileComprise, raison);
            fil = fabrique.fil(f, nom);
            fil.start();
        } catch (Throwable e) {
            if (estUneErreurDeLaJvm(e, true)) {
                rendreMalade(MALADE_FIL, e);
            }
            return new Sortie<>(null, null, e, false, false, ms(debut), -1);
        }
        long interruption = 0;
        try {
            fil.join(tempsMax);
            if (fil.isAlive()) {
                interruption = System.nanoTime();
                fil.interrupt();
                fil.join(GRACE);
            }
        } catch (InterruptedException e) {
            fil.interrupt();
            rendreMalade(MALADE_INTERROMPU, null);
            Thread.currentThread().interrupt();
            return new Sortie<>(null, null, null, true, false, ms(debut), -1);
        }
        if (fil.isAlive()) {
            rendreMalade(MALADE_TOURNE, null);
            return new Sortie<>(null, null, null, false, true, ms(debut), ms(interruption));
        }
        return new Sortie<>(f.valeur, f.leve, null, false, false, ms(debut), interruption == 0 ? -1 : ms(interruption));
    }

    /** Un appel qui n'emploie pas la base : il prend une voie comme les autres (APPELS instances en mémoire, au plus). */
    private Issue surUneVoie(Jeu jeu) {
        Voies vs = voies;
        Voie v = vs.prendre();
        if (v == null) {
            return sansVoie();
        }
        try {
            return executer(jeu);
        } finally {
            rendre(vs, v);
        }
    }

    private Issue executer(Jeu jeu) {
        return executer(jeu, tempsMax);
    }

    private Issue executer(Jeu jeu, long temps) {
        String m = raisonDuMalade();
        if (m != null) {
            return Issue.de("malade", m).en(0);
        }
        return executer(jeu, temps, FIL);
    }

    /** L'issue rendue quand même son classement manque de mémoire : allouée d'avance. */
    private static final Issue ISSUE_SANS_MEMOIRE = new Issue("moteur", null, null, 0,
            "memoire de la JVM epuisee, jusqu'au classement de l'issue : l'hote est malade", 0, null);

    /**
     * Joue un appel sur son fil (surUnFil) et rend son issue. Un résultat qui n'arrive qu'après l'interruption est
     * écarté : l'issue est `temps`. La pile épuisée du fil de l'appel ne rend pas l'hôte malade : le fil meurt avec
     * elle, et l'appel suivant en prend un neuf (essai S03).
     */
    static Issue executer(Jeu jeu, long tempsMax, Fabrique fabrique) {
        Sortie<Issue> s = surUnFil(jeu::jouer, tempsMax, false, MALADE_JVM_APPEL, "hote-appel", fabrique);
        if (s.pasDemarre() != null) {
            return Issue.de("moteur", "le fil de l'appel n'a pas pu demarrer (" + simple(s.pasDemarre()) + ")"
                    + (estMalade() ? " ; " + raisonDuMalade() : "")).en(s.millisecondes());
        }
        if (s.hoteInterrompu()) {
            return Issue.de("malade", "l'hote a ete interrompu pendant un appel ; " + raisonDuMalade())
                    .en(s.millisecondes());
        }
        if (s.tourneEncore()) {
            return Issue.de("temps", "temps maximal de " + tempsMax + " ms depasse, et le fil de l'appel tourne encore "
                    + GRACE + " ms apres son interruption ; " + raisonDuMalade()).en(s.millisecondes());
        }
        Issue i;
        try {
            i = s.leve() != null ? classer(s.leve()) : s.valeur() != null ? s.valeur()
                    : Issue.de("moteur", "le fil de l'appel s'est arrete sans issue");
        } catch (Error e) {
            rendreMalade(MALADE_JVM_APPEL, e);
            return ISSUE_SANS_MEMOIRE;
        }
        if (s.apresInterruption() >= 0) {
            return Issue.de("temps", "temps maximal de " + tempsMax + " ms depasse : appel arrete, le fil a fini "
                    + s.apresInterruption() + " ms apres son interruption (" + i.dire() + ")").en(s.millisecondes());
        }
        return i.en(s.millisecondes());
    }

    // ------------------------------------------------------------------ l'état « malade », pour tout le processus

    /** Pourquoi l'hôte ne charge ni n'appelle plus rien dans ce processus ; null tant qu'il est sain. */
    private static volatile String malade;
    /** La classe de l'erreur de la JVM qui l'a rendu malade, s'il y en a une : gardée sans rien allouer. */
    private static volatile Class<?> erreurDuMalade;

    static final String MALADE_JVM_APPEL = "erreur de la JVM pendant un appel";
    static final String MALADE_JVM_CHARGEMENT = "erreur de la JVM pendant un chargement";
    static final String MALADE_FIL = "le fil d'un appel ou d'un chargement n'a pas pu demarrer";
    static final String MALADE_TOURNE = "un fil d'appel ou de chargement tourne encore apres son interruption";
    static final String MALADE_INTERROMPU = "l'hote a ete interrompu pendant qu'il attendait le fil d'un appel ou d'un"
            + " chargement";

    /** Pose l'état malade, une seule fois ; garde la classe de la première Error de la chaîne. N'alloue rien. */
    private static synchronized void rendreMalade(String raison, Throwable e) {
        if (malade == null) {
            int n = 0;
            for (Throwable t = e; t != null && n < 64; t = t.getCause()) {
                if (t instanceof Error) {
                    erreurDuMalade = t.getClass();
                    break;
                }
                n++;
            }
            malade = raison;
        }
    }

    /**
     * vrai si l'hôte est malade. N'alloue rien : pour tout contrôle qui ne dit pas la raison (raisonDuMalade, elle,
     * construit un texte la première fois, et l'hôte est souvent malade parce que la mémoire manque).
     */
    static boolean estMalade() {
        return malade != null;
    }

    /** la phrase de raisonDuMalade, gardée dès qu'elle a pu être construite une fois. */
    private static volatile String phraseDuMalade;

    /**
     * La raison, en clair ; null si l'hôte est sain. La phrase est construite une seule fois, puis gardée ; si elle ne
     * peut pas l'être, la raison seule, allouée d'avance, est rendue (P09) : aucune Error ne sort d'ici.
     */
    static String raisonDuMalade() {
        String m = malade;
        if (m == null) {
            return null;
        }
        String p = phraseDuMalade;
        if (p == null) {
            try {
                Class<?> c = erreurDuMalade;
                p = "hote malade : " + m + (c == null ? "" : " (" + c.getSimpleName() + ")") + " ; il ne charge ni"
                        + " n'appelle plus rien dans ce processus";
                phraseDuMalade = p;
            } catch (Error e) {
                // L'hôte est déjà malade : cette Error n'apprend rien de plus, et la raison doit pouvoir se dire.
                p = m;
            }
        }
        return p;
    }

    /**
     * Vrai si e, ou l'une de ses causes, est une Error de la JVM ; la pile épuisée (StackOverflowError) ne compte que
     * si pileComprise. N'alloue rien : appelée avant que l'état malade soit posé.
     */
    static boolean estUneErreurDeLaJvm(Throwable e, boolean pileComprise) {
        int n = 0;
        for (Throwable t = e; t != null && n < 64; t = t.getCause()) {
            if (t instanceof Error && (pileComprise || !(t instanceof StackOverflowError))) {
                return true;
            }
            n++;
        }
        return false;
    }

    private static long ms(long depuis) {
        return (System.nanoTime() - depuis) / 1_000_000;
    }

    /** L'issue d'une exception levée pendant un appel. */
    static Issue classer(Throwable e) {
        // Le refus du module, celui de la base et celui de l'hôte peuvent naître dans un import, sous le moteur : ils
        // sont cherchés dans toute la chaîne des causes.
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof RefusDuModule r) {
                return Issue.refus(r.motif);
            }
            if (t instanceof Base.Refus r) {
                return Issue.de(r.genre, r.getMessage());
            }
            if (t instanceof RefusDeLHote) {
                return Issue.de("hote", t.getMessage());
            }
        }
        if (e instanceof AvantLAppel) {
            return Issue.de("avant", e.getMessage());
        }
        TropDInstructions trop = trouver(e, TropDInstructions.class);
        if (trop != null) {
            // Levée par l'écouteur, sous le moteur : elle peut arriver enveloppée (comme dans le banc).
            return Issue.de("instructions", "plus de " + trop.plafond + " instructions du module executees : appel"
                    + " arrete (seconde barriere du temps)");
        }
        if (dans(e, WasmInterruptedException.class)) {
            return Issue.de("temps", "arrete par l'interruption du fil (" + simple(e) + ")");
        }
        if (e instanceof TrapException) {
            return Issue.de("piege", simple(e));
        }
        if (e instanceof PiegeDuModule) {
            return Issue.de("piege", simple(e.getCause()));
        }
        if (dans(e, StackOverflowError.class)
                || (e instanceof WasmEngineException && "call stack exhausted".equals(e.getMessage()))) {
            // Endive 1.3.1 rattrape le StackOverflowError de la JVM et lève WasmEngineException, qui le garde en cause.
            Throwable cause = e.getCause();
            return Issue.de("pile", simple(e) + (cause == null ? "" : " (cause : " + cause.getClass().getSimpleName()
                    + ")"));
        }
        if (e instanceof OutOfMemoryError) {
            return Issue.de("moteur", "memoire de la JVM epuisee (OutOfMemoryError)");
        }
        return Issue.de("moteur", simple(e));
    }

    private static boolean dans(Throwable e, Class<? extends Throwable> classe) {
        return trouver(e, classe) != null;
    }

    /** La première exception de cette classe dans la chaîne des causes, ou null. */
    private static <T extends Throwable> T trouver(Throwable e, Class<T> classe) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (classe.isInstance(t)) {
                return classe.cast(t);
            }
        }
        return null;
    }

    static String simple(Throwable e) {
        return texte(e.getClass().getSimpleName() + " : " + e.getMessage());
    }

    /**
     * Pour les essais seulement (EssaisHote, lignes S) : appelle une fonction exportée d'un module SANS les contrôles du
     * chargement (ni manifeste, ni parcours, ni liste des instructions, ni graphe des appels ; seulement la validation
     * d'Endive), sur le même fil, avec le même temps maximal et une instance neuve construite comme pour un appel, mais
     * avec la mémoire que le module déclare. `apres` lit l'instance après l'appel, sur le même fil. Ce n'est pas un
     * chemin de l'hôte : il sert à mesurer ce que les contrôles du chargement empêchent.
     */
    static Issue sonder(byte[] octets, String export, long[] arguments, long tempsMax, Function<Instance, String> apres)
            throws Refuse {
        WasmModule m = valider(octets);
        boolean refuser = false;
        for (int k = 0; k < m.importSection().importCount(); k++) {
            Import i = m.importSection().getImport(k);
            refuser |= i.module().equals("hote") && i.name().equals("refuser");
        }
        boolean avecRefus = refuser;
        return executer(() -> {
            Instance.Builder b = Instance.builder(m).withStart(false).withMemoryFactory(ByteArrayMemory::new);
            if (avecRefus) {
                b = b.withImportValues(ImportValues.builder().addFunction(REFUSER).build());
            }
            try (Instance i = b.build()) {
                Issue issue;
                try {
                    issue = Issue.rend(i.export(export).apply(arguments), null);
                } catch (RuntimeException | StackOverflowError e) {
                    issue = classer(e);
                }
                String note = apres == null ? null : apres.apply(i);
                return note == null ? issue : issue.avecNote(note);
            }
        }, tempsMax, FIL);
    }

    // ------------------------------------------------------------------ outils

    static String sha256(byte[] octets) {
        try {
            StringBuilder sb = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(octets)) {
                sb.append(String.format("%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 absent du JDK", e);
        }
    }

    private static String hex2(int b) {
        return String.format("%02X", b & 0xFF);
    }

    /** Un texte en ASCII imprimable : tout autre caractère devient `?`. */
    static String texte(String s) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            sb.append(c >= 0x20 && c < 0x7F ? c : '?');
        }
        return sb.toString();
    }

    private static String court(String s) {
        String t = texte(s);
        return t.length() <= 60 ? t : t.substring(0, 60) + "...";
    }

    static String liste(long[] valeurs) {
        if (valeurs == null || valeurs.length == 0) {
            return "rien";
        }
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < valeurs.length; k++) {
            sb.append(k == 0 ? "" : ", ").append(valeurs[k]);
        }
        return sb.toString();
    }

    /** Un texte, en ASCII : entre guillemets s'il est imprimable et court, sinon ses premiers octets en hexadécimal. */
    static String montrer(byte[] o) {
        if (o.length == 0) {
            return "\"\" (vide)";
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
            sb.append(k == 0 ? "" : " ").append(hex2(o[k]));
        }
        return sb + (o.length > 12 ? " ..." : "") + " (" + o.length + " octet" + (o.length > 1 ? "s" : "") + ")";
    }

    // ------------------------------------------------------------------ la ligne de commande

    static String usage() {
        return "Usage : java -cp <classes>;<runtime-1.3.1.jar>;<wasm-1.3.1.jar> Hote verifier <dossier> [options]\n"
                + "        java -cp ... Hote appeler <dossier> \"<route>\" [arguments...] [options]\n"
                + "        java -cp ...;<postgresql-42.7.15.jar> Hote compte <dossier> <adresse> --port <port> --base <base>"
                + " --role <role de connexion du badge> --empreinte-du-manifeste <sha256> [options]\n"
                + "        java -cp ...;<postgresql-42.7.15.jar> Hote regles <dossier> --port <port> --base <base vide>"
                + " --role <role qui peut installer schema.sql> --empreinte-du-manifeste <sha256>\n"
                + "Regles : l'empreinte du texte des regles d'acces que schema.sql donne sur ce PostgreSQL, a donner"
                + " au serveur (--empreinte-des-regles) ; schema.sql est joue dans une transaction annulee, jamais validee,"
                + " dans une base qui n'a pas ses tables (pas celle de l'application) ; la base est sur 127.0.0.1.\n"
                + "        java -cp ...;<postgresql-42.7.15.jar> Hote fermer <dossier> --port <port> --base <base> --role <role de"
                + " connexion du badge> --role-de-l-etat <role de connexion de l'etat> --empreinte-du-manifeste <sha256>\n"
                + "Fermer : lit une ligne sur l'entree standard, `tout` ou l'adresse d'un compte (jamais un"
                + " argument) ; ferme ses sessions pour tous les serveurs de cette base. Sans adresse ni `tout`, rien.\n"
                + "--secrets-de-la-base <fichier> (compte, regles, fermer), exige : par ligne, un role de connexion, un"
                + " espace, son mot de passe ; hors du dossier du module. A sa place, pour developper seulement, sur une base"
                + " jetable : " + Base.SANS_MOT_DE_PASSE + ".\n"
                + "Compte (un module qui a un badge) : le mot de passe se tape dans une console, sans echo, deux"
                + " fois ; jamais un argument, un tube ni un fichier ; l'empreinte du manifeste (celle du rapport) est"
                + " exigee ; la base est sur 127.0.0.1.\n"
                + "Options : --source <fichier> (empreinte du source), --empreinte-du-manifeste <sha256>,"
                + " --temps-max <ms> (de 1 a " + TEMPS_PLAFOND + ", " + TEMPS_PAR_DEFAUT + " par defaut).\n"
                + "Arguments, un par parametre de la route : un nombre pour un Int ou un Bool ; pour un Text, le texte"
                + " lui-meme (UTF-8), ou hex:<octets> (un texte qui commence lui-meme par hex: s'ecrit donc en hex:).\n"
                + "Apres --, plus aucune option : un argument peut commencer par --.\n"
                + "Une route qui lit la base ne s'appelle pas ici : la ligne de commande n'a ni base, ni"
                + " authentification ; seul le banc de l'etape 4 (hote\\base) la joue, avec une identite d'essai.\n"
                + "Code de retour : 0 module charge (et, pour appeler, la route a rendu une valeur ; pour compte, le"
                + " compte est cree ; pour regles, l'empreinte est ecrite ; pour fermer, c'est fait), 1 refuse ou appel sans valeur rendue, 2 mauvaise"
                + " utilisation.";
    }

    public static void main(String[] args) {
        System.exit(executer(args, System.out, System.err));
    }

    /** La ligne de commande, sans System.exit : rend le code de retour. */
    static int executer(String[] args, PrintStream out, PrintStream err) {
        return executer(args, CONSOLE, out, err);
    }

    /**
     * En vrai (main), la console seule, sans écho (CONSOLE) ; jamais un argument, un tube ni un fichier : sans console
     * attachée à un terminal, la commande refuse. Les essais en donnent une autre (EssaisComptes), qui rend les
     * caractères « tapés ».
     */
    interface Saisie {
        /** Vrai si la saisie vient d'une console attachée à un terminal, qui ne montre pas ce qui est tapé. */
        boolean masquee();

        /** Les caractères tapés après l'invite, sans la fin de ligne, ou null si la saisie est interrompue. */
        char[] lire(String invite);
    }

    /** La console du processus (Console.readPassword), cherchée au moment de la saisie seulement. */
    static final Saisie CONSOLE = new Saisie() {
        @Override
        public boolean masquee() {
            java.io.Console c = System.console();
            return c != null && terminal(c);
        }

        @Override
        public char[] lire(String invite) {
            java.io.Console c = System.console();
            return c == null ? null : c.readPassword("%s", invite);
        }
    };

    /**
     * Vrai si la console est un terminal. Depuis Java 22, System.console() peut rendre une console quand l'entrée vient
     * d'un tube ; Console.isTerminal() le dit, et n'existe pas en Java 17 (où System.console() est null hors d'un
     * terminal) : elle est donc cherchée par son nom. Toute autre surprise : faux (la commande refuse).
     */
    private static boolean terminal(java.io.Console c) {
        try {
            return Boolean.TRUE.equals(java.io.Console.class.getMethod("isTerminal").invoke(c));
        } catch (NoSuchMethodException e) {
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /**
     * Le même, avec la saisie donnée : la commande `compte` y lit le mot de passe, deux fois, jamais un argument.
     */
    static int executer(String[] args, Saisie saisie, PrintStream out, PrintStream err) {
        return executer(args, saisie, System.in, out, err);
    }

    /** Le même, avec l'entrée où la commande `fermer` lit sa ligne. */
    static int executer(String[] args, Saisie saisie, java.io.InputStream entree, PrintStream out, PrintStream err) {
        String roleDeLEtat = null;
        Path secrets = null;
        boolean sansMotDePasse = false;
        List<String> positions = new ArrayList<>();
        Path source = null;
        String empreinte = null;
        long temps = TEMPS_PAR_DEFAUT;
        int port = -1;
        String nomDeLaBase = null;
        String roleDeConnexion = null;
        try {
            boolean options = true;
            for (int k = 0; k < args.length; k++) {
                if (!options) {
                    positions.add(args[k]);
                    continue;
                }
                switch (args[k]) {
                    case "--":
                        options = false;
                        break;
                    case "--source":
                        source = Path.of(valeurDeLOption(args, ++k));
                        break;
                    case "--empreinte-du-manifeste":
                        empreinte = valeurDeLOption(args, ++k);
                        break;
                    case "--temps-max":
                        temps = Long.parseLong(valeurDeLOption(args, ++k));
                        break;
                    case "--port":
                        port = Integer.parseInt(valeurDeLOption(args, ++k));
                        break;
                    case "--base":
                        nomDeLaBase = valeurDeLOption(args, ++k);
                        break;
                    case "--role":
                        roleDeConnexion = valeurDeLOption(args, ++k);
                        break;
                    case "--role-de-l-etat":
                        roleDeLEtat = valeurDeLOption(args, ++k);
                        break;
                    case "--secrets-de-la-base":
                        secrets = Path.of(valeurDeLOption(args, ++k));
                        break;
                    case Base.SANS_MOT_DE_PASSE:
                        sansMotDePasse = true;
                        break;
                    default:
                        if (args[k].startsWith("--")) {
                            throw new IllegalArgumentException("option inconnue : " + texte(args[k]));
                        }
                        positions.add(args[k]);
                        break;
                }
            }
            String commande = positions.isEmpty() ? "" : positions.get(0);
            boolean verifier = commande.equals("verifier") && positions.size() == 2;
            boolean appeler = commande.equals("appeler") && positions.size() >= 3;
            boolean creer = commande.equals("compte") && positions.size() == 3;
            boolean regles = commande.equals("regles") && positions.size() == 2;
            if (commande.equals("compte") && positions.size() > 3) {
                // un mot de passe donné en argument resterait dans l'historique et la liste des processus.
                throw new IllegalArgumentException("compte : le mot de passe ne se donne jamais en argument ; il se tape"
                        + " dans une console, sans echo");
            }
            boolean fermer = commande.equals("fermer") && positions.size() == 2;
            if (commande.equals("fermer") && positions.size() > 2) {
                throw new IllegalArgumentException("fermer : l'adresse ne se donne jamais en argument ; elle se lit sur"
                        + " l'entree standard");
            }
            if (!verifier && !appeler && !creer && !regles && !fermer) {
                throw new IllegalArgumentException("commande ou nombre d'arguments");
            }
            if (fermer && (port < 1 || nomDeLaBase == null || roleDeConnexion == null || roleDeLEtat == null
                    || empreinte == null)) {
                throw new IllegalArgumentException("fermer : --port, --base, --role (le role de connexion du badge),"
                        + " --role-de-l-etat et --empreinte-du-manifeste sont exiges");
            }
            if (!fermer && roleDeLEtat != null || (verifier || appeler) && (secrets != null || sansMotDePasse)) {
                throw new IllegalArgumentException("--role-de-l-etat ne vaut que pour fermer, --secrets-de-la-base et "
                        + Base.SANS_MOT_DE_PASSE + " que pour compte, regles et fermer");
            }
            if (regles && (port < 1 || nomDeLaBase == null || roleDeConnexion == null || empreinte == null)) {
                throw new IllegalArgumentException("regles : --port, --base (une base vide de ces tables), --role (qui"
                        + " peut installer schema.sql) et --empreinte-du-manifeste sont exiges");
            }
            if (creer && (port < 1 || nomDeLaBase == null || roleDeConnexion == null)) {
                throw new IllegalArgumentException("compte : --port, --base et --role (le role de connexion du badge)"
                        + " sont exiges");
            }
            if (creer && empreinte == null) {
                throw new IllegalArgumentException("compte : --empreinte-du-manifeste (celle du rapport, donnee hors du"
                        + " dossier du module) est exigee");
            }
            Options lesOptions = new Options(temps, source, empreinte);
            Hote h;
            try {
                h = charger(Path.of(positions.get(1)), lesOptions);
            } catch (Refuse e) {
                out.println("REFUSE : " + texte(e.getMessage()));
                return 1;
            }
            if (creer || regles || fermer) {
                try {
                    Map<String, String> lus = Base.acces(secrets, sansMotDePasse, Path.of(positions.get(1)));
                    Base.Configuration c = Base.configuration(port, nomDeLaBase, roleDeConnexion, lus);
                    if (creer) {
                        return creerUnCompte(h, positions.get(2), saisie, c, out);
                    }
                    if (fermer) {
                        return fermerDesSessions(h, entree, c, Base.configuration(port, nomDeLaBase, roleDeLEtat, lus), out);
                    }
                    out.println("REGLES : " + h.empreinteDesRegles(Path.of(positions.get(1)), c));
                    return 0;
                } catch (Refuse e) {
                    out.println("REFUSE : " + texte(e.getMessage()));
                    return 1;
                }
            }
            if (verifier) {
                List<String> r = new ArrayList<>();
                for (Route x : h.routes().values()) {
                    r.add(x.ecrite());
                }
                out.println("CHARGE : " + r.size() + " route(s) : " + texte(String.join(" ; ", r)) + " ; memoire "
                        + (h.pages < 0 ? "aucune" : h.pages + " page(s)") + " ; temps maximal " + h.tempsMax() + " ms");
                return 0;
            }
            Route r = h.routes().get(positions.get(2));
            if (r == null) {
                out.println("REFUSE : aucune route " + texte(positions.get(2)) + " dans ce module");
                return 1;
            }
            List<Valeur> valeurs = new ArrayList<>();
            List<String> montres = new ArrayList<>();
            for (int k = 3; k < positions.size(); k++) {
                int rang = k - 3;
                boolean texte = rang < r.parametres().size() && r.parametres().get(rang).type().genre() == 'T';
                Valeur v = texte ? Valeur.t(octetsDeLArgument(positions.get(k))) : Valeur.n(Long.parseLong(positions.get(k)));
                valeurs.add(v);
                montres.add(v.montrer());
            }
            Issue i = h.appeler(r.nom(), valeurs);
            out.println(texte(r.nom()) + "(" + String.join(", ", montres) + ") : " + texte(i.dire()) + " (en "
                    + i.millisecondes() + " ms)");
            return i.genre().equals("rend") ? 0 : 1;
        } catch (IllegalArgumentException e) {
            // Un nombre mal écrit (NumberFormatException), un chemin illisible (InvalidPathException), une option.
            err.println("ERREUR : " + texte(String.valueOf(e.getMessage())));
            err.println(usage());
            return 2;
        }
    }

    /**
     * Un appel déjà admis par un serveur finit (son temps maximal et la grâce). La sortie dit un nombre, jamais
     * l'adresse. La connexion du badge n'est ouverte que pour une adresse : `tout` ne demande que l'état.
     */
    private static int fermerDesSessions(Hote h, java.io.InputStream entree, Base.Configuration duBadge,
            Base.Configuration deLEtat, PrintStream out) throws Refuse {
        byte[] lus = new byte[4 * EMAIL_MAX + 2];
        int n = 0;
        try {
            for (int o = entree.read(); o >= 0 && o != '\n'; o = entree.read()) {
                if (n == lus.length) {
                    throw new Refuse("ligne trop longue : rien n'est ferme");
                }
                lus[n++] = (byte) o;
            }
        } catch (java.io.IOException e) {
            throw new Refuse("l'entree ne se lit pas : rien n'est ferme");
        }
        n -= n > 0 && lus[n - 1] == '\r' ? 1 : 0;
        byte[] ligne = Arrays.copyOf(lus, n);
        boolean tout = Arrays.equals(ligne, "tout".getBytes(StandardCharsets.US_ASCII));
        try {
            h.ouvrirLEtat(deLEtat);
            if (!tout) {
                h.ouvrirLeBadge(duBadge);
            }
            Fermeture f = tout ? h.fermerToutesLesSessions() : h.fermerLesSessionsDeLAdresse(ligne);
            if (!f.genre().equals("fermees")) {
                throw new Refuse(f.genre().equals("forme") ? "adresse mal formee : rien n'est ferme"
                        : f.genre().equals("inconnue") ? "aucun compte de cette adresse : rien n'est ferme"
                        : "la base n'a pas repondu : rien n'est sur, recommencer");
            }
            out.println("FERMEES : " + f.nombre() + " session(s), pour tous les serveurs de cette base");
            return 0;
        } finally {
            h.fermerLaBase();
        }
    }

    /**
     * La commande `compte` : le mot de passe se tape dans une console, sans écho, deux fois (Saisie) ; sans console
     * attachée à un terminal (un tube, un fichier), refus (code 2) ; deux saisies différentes, une marque d'ordre des
     * octets en tête (U+FEFF), une moitié de paire de substitution : refus, sans compte. Les caractères tapés et leurs
     * octets UTF-8 sont effacés après usage. L'adresse reste un argument (écart écrit) ; la sortie ne dit que
     * l'identité du compte créé, ou le refus, jamais l'adresse ni le mot de passe. Le manifeste doit avoir été chargé
     * par son empreinte. La connexion du badge est ouverte puis fermée ici.
     */
    private static int creerUnCompte(Hote h, String adresse, Saisie saisie, Base.Configuration c, PrintStream out) {
        if (!h.manifesteParEmpreinte()) {
            out.println("REFUSE : le module a ete charge sans l'empreinte du manifeste : aucun compte");
            return 1;
        }
        if (saisie == null || !saisie.masquee()) {
            out.println("REFUSE : le mot de passe se tape dans une console, sans echo, deux fois ; jamais par un tube, un"
                    + " fichier ni un argument (l'entree n'est pas une console) : aucun compte");
            return 2;
        }
        char[] une = saisie.lire("Mot de passe : ");
        char[] deux = une == null ? null : saisie.lire("Le meme, encore : ");
        byte[] motDePasse = null;
        try {
            String refus = une == null || deux == null ? "saisie interrompue"
                    : !Arrays.equals(une, deux) ? "les deux saisies different"
                    : une.length > 2 * MOT_DE_PASSE_MAX ? "mot de passe trop long"
                    : une.length > 0 && une[0] == '\uFEFF' ? "le mot de passe commence par une marque d'ordre des octets"
                            + " (U+FEFF)"
                    : null;
            motDePasse = refus == null ? utf8(une) : null;
            if (refus == null && motDePasse == null) {
                refus = "le mot de passe n'est pas un texte Unicode juste (une moitie de paire de substitution)";
            }
            if (refus != null) {
                out.println("REFUSE : " + refus + " : aucun compte");
                return 1;
            }
        } finally {
            if (une != null) {
                Arrays.fill(une, '\0');
            }
            if (deux != null) {
                Arrays.fill(deux, '\0');
            }
        }
        byte[] courriel = adresse.getBytes(StandardCharsets.UTF_8);
        try {
            // le compte est écrit par la connexion du badge, ouverte par son rôle de connexion (--role).
            h.ouvrirLeBadge(c);
            IssueDuBadge i = h.creerUnCompte(courriel, motDePasse);
            if (!i.genre().equals("cree")) {
                out.println("REFUSE : " + texte(i.message()));
                return 1;
            }
            out.println("COMPTE CREE : " + i.identite());
            return 0;
        } catch (Refuse e) {
            out.println("REFUSE : " + texte(e.getMessage()));
            return 1;
        } finally {
            Arrays.fill(motDePasse, (byte) 0);
            h.fermerLaBase();
        }
    }

    private static byte[] utf8(char[] tapes) {
        java.nio.ByteBuffer b;
        try {
            b = StandardCharsets.UTF_8.newEncoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .encode(java.nio.CharBuffer.wrap(tapes));
        } catch (java.nio.charset.CharacterCodingException e) {
            return null;
        }
        byte[] o = new byte[b.remaining()];
        b.get(o);
        if (b.hasArray()) {
            Arrays.fill(b.array(), (byte) 0);
        }
        return o;
    }

    private static String valeurDeLOption(String[] args, int k) {
        if (k >= args.length) {
            throw new IllegalArgumentException("valeur manquante apres " + texte(args[k - 1]));
        }
        return args[k];
    }

    private static byte[] octetsDeLArgument(String a) {
        if (!a.startsWith("hex:")) {
            return a.getBytes(StandardCharsets.UTF_8);
        }
        String h = a.substring(4);
        if (h.length() % 2 != 0 || !h.matches("[0-9a-fA-F]*")) {
            throw new IllegalArgumentException("hex:<octets> : un nombre pair de chiffres hexadecimaux");
        }
        byte[] o = new byte[h.length() / 2];
        for (int k = 0; k < o.length; k++) {
            o[k] = (byte) Integer.parseInt(h.substring(2 * k, 2 * k + 2), 16);
        }
        return o;
    }
}
