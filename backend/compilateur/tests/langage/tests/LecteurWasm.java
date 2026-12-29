package langage.tests;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Un petit lecteur maison du format binaire de WebAssembly, pour les tests seulement (conception, 2.4, point 2).
 * Il ne valide pas les types de la pile : c'est le rôle du moteur.
 *
 * Écrit d'après la norme (WebAssembly 1.0, format binaire : « Values », « Types », « Instructions », « Modules » ;
 * plusieurs résultats : WebAssembly 2.0), sans reprendre le code du générateur : une même erreur de lecture de la
 * norme ne s'y retrouverait pas forcément.
 */
final class LecteurWasm {

    /** Une section : son numéro, où commence son contenu, et sa taille. */
    record Section(int id, int debut, int taille) {
    }

    /** Un type de fonction : les genres de ses paramètres et de ses résultats (« i32 », « i64 »). */
    record TypeDeFonction(List<String> parametres, List<String> resultats) {
        @Override
        public String toString() {
            return "(" + String.join(", ", parametres) + ") -> (" + String.join(", ", resultats) + ")";
        }
    }

    /** Un import : son module, son nom, son genre (0 pour une fonction) et, pour une fonction, son type. */
    record Import(String module, String nom, int genre, long type) {
    }

    /** Une mémoire : ses limites, en pages ; max vaut -1 si elle n'en déclare pas. */
    record Memoire(long min, long max) {
    }

    /** Une variable globale : son genre, si elle est modifiable, et son expression de départ. */
    record Globale(String genre, boolean modifiable, List<String> depart) {
    }

    /** Un export : son nom, son genre (0 pour une fonction, 2 pour une mémoire) et son numéro. */
    record Export(String nom, int genre, long index) {
    }

    /**
     * Une fonction définie par le module : son type, ses variables locales en plus des paramètres (leur nombre et
     * leurs genres, dans l'ordre), ses instructions.
     */
    record Fonction(long type, long nbLocales, List<String> locales, List<String> instructions) {
    }

    final List<Section> sections = new ArrayList<>();
    /** Les sections personnalisées, dans l'ordre : nom puis contenu (après le nom). */
    final List<String> nomsPersonnalises = new ArrayList<>();
    final List<byte[]> contenusPersonnalises = new ArrayList<>();
    final List<TypeDeFonction> types = new ArrayList<>();
    final List<Import> imports = new ArrayList<>();
    /** Le numéro de type de chaque fonction définie (section 3). */
    final List<Long> typesDesFonctions = new ArrayList<>();
    final List<Memoire> memoires = new ArrayList<>();
    final List<Globale> globales = new ArrayList<>();
    final List<Export> exports = new ArrayList<>();
    final List<Fonction> fonctions = new ArrayList<>();
    long nbTables;

    private final byte[] o;
    private int i;

    private LecteurWasm(byte[] octets) {
        this.o = octets;
    }

    static LecteurWasm lire(byte[] octets) {
        LecteurWasm l = new LecteurWasm(octets);
        l.module();
        return l;
    }

    /** Les numéros des sections, dans l'ordre du fichier. */
    List<Integer> numeros() {
        List<Integer> numeros = new ArrayList<>();
        for (Section s : sections) {
            numeros.add(s.id());
        }
        return numeros;
    }

    /** Les types, écrits « (i64) -> (i64) ». */
    List<String> typesEnTexte() {
        List<String> textes = new ArrayList<>();
        for (TypeDeFonction t : types) {
            textes.add(t.toString());
        }
        return textes;
    }

    /** Le type d'une fonction, par son numéro dans le module (les fonctions importées d'abord). */
    TypeDeFonction typeDeLaFonction(long numero) {
        if (numero < imports.size()) {
            return types.get((int) imports.get((int) numero).type());
        }
        return types.get((int) (long) typesDesFonctions.get((int) (numero - imports.size())));
    }

    // ------------------------------------------------------------------ module et sections

    private static final byte[] EN_TETE = {0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00};

    private void module() {
        Verif.vrai(o.length >= 8, "module trop court pour un en-tête");
        for (int k = 0; k < 8; k++) {
            Verif.egal(EN_TETE[k], o[k], "octet " + k + " de l'en-tête (\\0asm, version 1)");
        }
        i = 8;
        int dernier = 0;
        while (i < o.length) {
            int id = octet();
            long taille = u32();
            Verif.vrai(taille <= o.length - i, "la section " + id + " déborde du module");
            int debut = i;
            int fin = debut + (int) taille;
            sections.add(new Section(id, debut, (int) taille));
            if (id != 0) {
                // Hors sections personnalisées, chaque section paraît au plus une fois, dans l'ordre des numéros.
                Verif.vrai(id > dernier, "section " + id + " après la section " + dernier + " : ordre ou doublon");
                dernier = id;
            }
            switch (id) {
                case 0:
                    String nom = nom();
                    Verif.vrai(i <= fin, "nom de section personnalisée hors de la section");
                    nomsPersonnalises.add(nom);
                    contenusPersonnalises.add(Arrays.copyOfRange(o, i, fin));
                    i = fin;
                    break;
                case 1:
                    sectionDesTypes();
                    break;
                case 2:
                    for (long n = u32(), k = 0; k < n; k++) {
                        String module = nom();
                        String fonction = nom();
                        int genre = octet();
                        Verif.egal(0, genre, "import : seule une fonction est attendue");
                        imports.add(new Import(module, fonction, genre, u32()));
                    }
                    break;
                case 3:
                    for (long n = u32(), k = 0; k < n; k++) {
                        typesDesFonctions.add(u32());
                    }
                    break;
                case 4:
                    nbTables = u32();
                    i = fin; // aucune n'est attendue : le test le dit ; leur détail n'est pas lu
                    break;
                case 5:
                    for (long n = u32(), k = 0; k < n; k++) {
                        int drapeau = octet();
                        Verif.vrai(drapeau == 0 || drapeau == 1, "limites de mémoire : drapeau 0 ou 1, pas " + drapeau);
                        long min = u32();
                        memoires.add(new Memoire(min, drapeau == 1 ? u32() : -1));
                    }
                    break;
                case 6:
                    for (long n = u32(), k = 0; k < n; k++) {
                        String genre = genre(octet());
                        int mutabilite = octet();
                        Verif.vrai(mutabilite == 0 || mutabilite == 1, "globale : modifiable 0 ou 1, pas " + mutabilite);
                        List<String> depart = new ArrayList<>();
                        for (int op = octet(); op != 0x0B; op = octet()) {
                            Verif.vrai(op == 0x41 || op == 0x42, "départ d'une globale : une constante seulement");
                            depart.add(instruction(op));
                        }
                        globales.add(new Globale(genre, mutabilite == 1, depart));
                    }
                    break;
                case 7:
                    for (long n = u32(), k = 0; k < n; k++) {
                        exports.add(new Export(nom(), octet(), u32()));
                    }
                    break;
                case 10:
                    sectionDuCode();
                    break;
                default:
                    // start (8), éléments (9), données (11), compte des données (12) : aucune n'est attendue.
                    Verif.vrai(id <= 12, "numéro de section inconnu : " + id);
                    i = fin;
                    break;
            }
            Verif.egal(fin, i, "la section " + id + " n'est pas lue exactement jusqu'à sa fin");
        }
        Verif.egal(typesDesFonctions.size(), fonctions.size(), "autant de corps (section 10) que de fonctions (section 3)");
        for (long t : typesDesFonctions) {
            Verif.vrai(t < types.size(), "une fonction a un type qui n'existe pas : " + t);
        }
        for (Import im : imports) {
            Verif.vrai(im.type() < types.size(), "un import a un type qui n'existe pas : " + im.type());
        }
    }

    /** i32 (0x7F) ou i64 (0x7E) : les seuls genres de valeur attendus. */
    private static String genre(int octet) {
        if (octet == 0x7F) {
            return "i32";
        }
        if (octet == 0x7E) {
            return "i64";
        }
        throw new AssertionError("genre de valeur inattendu : 0x" + Integer.toHexString(octet) + " (seuls i32 et i64)");
    }

    private void sectionDesTypes() {
        for (long n = u32(), k = 0; k < n; k++) {
            Verif.egal(0x60, octet(), "un type de fonction commence par 0x60");
            List<String> parametres = new ArrayList<>();
            for (long p = 0, nb = u32(); p < nb; p++) {
                parametres.add(genre(octet()));
            }
            List<String> resultats = new ArrayList<>();
            for (long r = 0, nb = u32(); r < nb; r++) {
                resultats.add(genre(octet()));
            }
            Verif.vrai(resultats.size() <= 2, "plus de deux résultats");
            types.add(new TypeDeFonction(parametres, resultats));
        }
    }

    private void sectionDuCode() {
        for (long n = u32(), k = 0; k < n; k++) {
            long taille = u32();
            Verif.vrai(taille <= o.length - i, "un corps de fonction déborde");
            int fin = i + (int) taille;
            long nbLocales = 0;
            List<String> locales = new ArrayList<>();
            for (long groupes = u32(), g = 0; g < groupes; g++) {
                long nb = u32();
                String genre = genre(octet());
                nbLocales += nb;
                Verif.vrai(nbLocales <= 100_000, "trop de variables locales");
                for (long v = 0; v < nb; v++) {
                    locales.add(genre);
                }
            }
            List<String> instructions = new ArrayList<>();
            int profondeur = 0;
            while (true) {
                Verif.vrai(i < fin, "corps de fonction sans `end` final");
                int op = octet();
                if (op == 0x0B && profondeur == 0) {
                    break; // le `end` de la fonction
                }
                instructions.add(instruction(op));
                if (op == 0x02 || op == 0x03 || op == 0x04) {
                    profondeur++;
                } else if (op == 0x0B) {
                    profondeur--;
                }
            }
            Verif.egal(fin, i, "le `end` de la fonction n'est pas son dernier octet");
            fonctions.add(new Fonction(typesDesFonctions.size() > fonctions.size()
                    ? typesDesFonctions.get(fonctions.size()) : -1, nbLocales, locales, instructions));
        }
    }

    /** Une instruction, écrite comme dans le listing (les variables, les fonctions et les globales par leur numéro). */
    private String instruction(int op) {
        switch (op) {
            case 0x00:
                return "unreachable";
            case 0x02:
                Verif.egal(0x40, octet(), "`block` sans résultat : type de bloc vide (0x40)");
                return "block";
            case 0x03:
                Verif.egal(0x40, octet(), "`loop` sans résultat : type de bloc vide (0x40)");
                return "loop";
            case 0x04:
                Verif.egal(0x40, octet(), "`if` sans résultat : type de bloc vide (0x40)");
                return "if";
            case 0x0B:
                return "end";
            case 0x0C:
                return "br " + u32();
            case 0x0D:
                return "br_if " + u32();
            case 0x10:
                return "call " + u32();
            case 0x20:
                return "local.get " + u32();
            case 0x21:
                return "local.set " + u32();
            case 0x23:
                return "global.get " + u32();
            case 0x24:
                return "global.set " + u32();
            case 0x2D: {
                long alignement = u32();
                long decalage = u32();
                Verif.vrai(alignement == 0 && decalage == 0, "i32.load8_u : alignement 0 et décalage 0 attendus");
                // Les deux nombres, écrits comme le listing les écrit : la comparaison les voit.
                return "i32.load8_u offset=" + decalage + " align=" + (1L << alignement);
            }
            case 0x3A: {
                long alignement = u32();
                long decalage = u32();
                Verif.vrai(alignement == 0 && decalage == 0, "i32.store8 : alignement 0 et décalage 0 attendus");
                return "i32.store8 offset=" + decalage + " align=" + (1L << alignement);
            }
            case 0x41:
                return "i32.const " + s32();
            case 0x42:
                return "i64.const " + s64();
            default:
                return sansArgument(op);
        }
    }

    private String sansArgument(int op) {
        switch (op) {
            case 0x45:
                return "i32.eqz";
            case 0x46:
                return "i32.eq";
            case 0x49:
                return "i32.lt_u";
            case 0x4B:
                return "i32.gt_u";
            case 0x4F:
                return "i32.ge_u";
            case 0x51:
                return "i64.eq";
            case 0x52:
                return "i64.ne";
            case 0x53:
                return "i64.lt_s";
            case 0x55:
                return "i64.gt_s";
            case 0x57:
                return "i64.le_s";
            case 0x59:
                return "i64.ge_s";
            case 0x6A:
                return "i32.add";
            case 0x6B:
                return "i32.sub";
            case 0x72:
                return "i32.or";
            case 0x7C:
                return "i64.add";
            case 0x7D:
                return "i64.sub";
            case 0x83:
                return "i64.and";
            case 0x85:
                return "i64.xor";
            case 0xAD:
                return "i64.extend_i32_u";
            default:
                throw new AssertionError("instruction hors de l'étape 2 : 0x" + Integer.toHexString(op)
                        + " (octet " + (i - 1) + ")");
        }
    }

    // ------------------------------------------------------------------ valeurs

    private int octet() {
        Verif.vrai(i < o.length, "fin du module au milieu d'une valeur");
        return o[i++] & 0xFF;
    }

    /** Entier non signé de 32 bits en LEB128 : 5 octets au plus, le cinquième ne portant que 4 bits. */
    private long u32() {
        long valeur = 0;
        for (int k = 0; k < 5; k++) {
            int b = octet();
            if (k == 4) {
                Verif.vrai((b & 0xF0) == 0, "u32 en LEB128 : cinquième octet hors de 32 bits");
            }
            valeur |= (long) (b & 0x7F) << (7 * k);
            if ((b & 0x80) == 0) {
                return valeur;
            }
        }
        throw new AssertionError("u32 en LEB128 de plus de 5 octets");
    }

    /** Entier signé de 32 bits en LEB128 : 5 octets au plus ; le cinquième porte 4 bits et le signe. */
    private long s32() {
        long valeur = 0;
        int decalage = 0;
        for (int k = 0; k < 5; k++) {
            int b = octet();
            if (k == 4) {
                Verif.vrai(b <= 0x07 || (b >= 0x78 && b <= 0x7F), "s32 en LEB128 : cinquième octet invalide 0x"
                        + Integer.toHexString(b));
            }
            valeur |= (long) (b & 0x7F) << decalage;
            decalage += 7;
            if ((b & 0x80) == 0) {
                if (decalage < 64 && (b & 0x40) != 0) {
                    valeur |= -1L << decalage; // le signe se propage
                }
                Verif.vrai(valeur == (int) valeur, "s32 hors de 32 bits : " + valeur);
                return valeur;
            }
        }
        throw new AssertionError("s32 en LEB128 de plus de 5 octets");
    }

    /** Entier signé de 64 bits en LEB128 : 10 octets au plus ; le dixième ne peut valoir que 0x00 ou 0x7F. */
    private long s64() {
        long valeur = 0;
        int decalage = 0;
        for (int k = 0; k < 10; k++) {
            int b = octet();
            if (k == 9) {
                Verif.vrai(b == 0x00 || b == 0x7F, "s64 en LEB128 : dixième octet invalide 0x" + Integer.toHexString(b));
            }
            valeur |= (long) (b & 0x7F) << decalage;
            decalage += 7;
            if ((b & 0x80) == 0) {
                if (decalage < 64 && (b & 0x40) != 0) {
                    valeur |= -1L << decalage; // le signe se propage
                }
                return valeur;
            }
        }
        throw new AssertionError("s64 en LEB128 de plus de 10 octets");
    }

    private String nom() {
        long longueur = u32();
        Verif.vrai(longueur <= o.length - i, "un nom déborde du module");
        byte[] utf8 = Arrays.copyOfRange(o, i, i + (int) longueur);
        i += (int) longueur;
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(utf8)).toString();
        } catch (CharacterCodingException e) {
            throw new AssertionError("un nom n'est pas de l'UTF-8 valide");
        }
    }
}
