import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * - L'algorithme : PBKDF2-HMAC-SHA256 (`SecretKeyFactory`, `PBKDF2WithHmacSHA256`), un sel de OCTETS_DU_SEL octets de
 *   SecureRandom, une empreinte de OCTETS_DE_L_EMPREINTE octets, aucun poivre.
 * - Le texte stocké nomme son algorithme : `pbkdf2-sha256$<itérations>$<sel>$<empreinte>`, le sel et l'empreinte en
 *   base64 (RFC 4648, section 4) sans `=` ; il se lit strictement (lire) : le nom exact, quatre champs, des itérations
 *   en décimal sans zéro en tête entre PLANCHER et PLAFOND, un base64 canonique des longueurs exactes, rien d'autre.
 * - Il n'est mis dans une String que là, et seulement s'il a un caractère à partir de U+0300 (enNfc) : cette copie
 *   ne s'efface pas. Ses caractères, demandés par PBEKeySpec, sont effacés après usage (Arrays.fill,
 *   clearPassword). Limite, lue par javap dans le JDK 25 : l'objet de la clé que rend SecretKeyFactory
 *   (PBKDF2KeyImpl) garde une copie du mot de passe et de la clé dérivée jusqu'à ce que le ramasse-miettes le
 *   prenne (son Cleaner les efface alors) ; l'API publique de Java 17 n'a rien pour l'effacer plus tôt. C'est la
 *   mémoire de la JVM de l'hôte, jamais celle d'un module.
 * - verifier fait toujours un calcul, même pour un compte inconnu ou une empreinte abîmée (sur l'empreinte factice,
 *   aux itérations courantes) : une adresse inconnue coûte le même temps qu'un mauvais mot de passe. Le compteur
 *   calculs() sert au banc (BD25, BD27, BD41).
 *
 * Messages en ASCII ; aucun ne contient un mot de passe, une empreinte ni un sel.
 */
final class Empreintes {

    /** Le nom de l'algorithme dans le texte stocké. */
    static final String NOM = "pbkdf2-sha256";
    static final int OWASP = 600_000;
    static final int ITERATIONS = OWASP;
    /** Le plancher et le plafond des itérations à la lecture : hors d'eux, l'empreinte est abîmée, sans calcul. */
    static final int PLANCHER = 100_000;
    static final int PLAFOND = 2 * ITERATIONS;
    static final int OCTETS_DU_SEL = 16;
    static final int OCTETS_DE_L_EMPREINTE = 32;
    static final int CARACTERES_MIN = 15;
    static final int CARACTERES_MAX = 200;
    /** La plus longue colonne `Secret` : le texte stocké y tient toujours (BD28). */
    static final int LONGUEUR_MAX = 255;

    /** L'issue d'une vérification. Tout ce qui n'est pas BON se répond pareil ; le journal reçoit la cause. */
    enum Verdict {
        BON, MAUVAIS, INCONNU, ABIMEE
    }

    /** Un texte stocké, lu strictement. */
    record Lue(int iterations, byte[] sel, byte[] empreinte) {
        @Override
        public String toString() {
            return "Lue[" + iterations + " iterations]";
        }
    }

    private final int iterations;
    /** les bornes du mot de passe, en caractères (celles du source, ligne `badge` du manifeste). */
    private final int min;
    private final int max;
    private final SecureRandom alea = new SecureRandom();
    /** L'empreinte factice, aux itérations courantes : un sel et une empreinte tirés au hasard, d'aucun mot de passe. */
    private final String factice;
    private long calculs;
    private int dernieresIterations;

    Empreintes() {
        this(ITERATIONS);
    }

    /** Des empreintes à ces itérations, entre PLANCHER et PLAFOND (les essais en prennent d'autres). */
    Empreintes(int iterations) {
        this(iterations, CARACTERES_MIN, CARACTERES_MAX);
    }

    /**
     * Des empreintes à ces itérations, pour des mots de passe de `min` à `max` caractères (les bornes du source, de 1 à
     * CARACTERES_MAX : Resolveur.resoudreLeBadge les refuse au-delà).
     */
    Empreintes(int iterations, int min, int max) {
        if (iterations < PLANCHER || iterations > PLAFOND) {
            throw new IllegalArgumentException("iterations hors de [" + PLANCHER + ", " + PLAFOND + "]");
        }
        if (min < 1 || min > max || max > CARACTERES_MAX) {
            throw new IllegalArgumentException("bornes du mot de passe hors de [1, " + CARACTERES_MAX + "]");
        }
        this.min = min;
        this.max = max;
        this.iterations = iterations;
        byte[] sel = new byte[OCTETS_DU_SEL];
        byte[] e = new byte[OCTETS_DE_L_EMPREINTE];
        alea.nextBytes(sel);
        alea.nextBytes(e);
        this.factice = ecrire(iterations, sel, e);
    }

    int iterations() {
        return iterations;
    }

    String factice() {
        return factice;
    }

    /** Le nombre de calculs de PBKDF2 faits par cet objet, et les itérations du dernier (le banc). */
    synchronized long calculs() {
        return calculs;
    }

    synchronized int dernieresIterations() {
        return dernieresIterations;
    }

    /**
     * Null si ces octets sont un mot de passe admis : de l'UTF-8 bien formé, sans NUL, de CARACTERES_MIN à
     * CARACTERES_MAX caractères ; sinon la faute, sans aucune valeur.
     */
    static String fauteDuMotDePasse(byte[] o) {
        return fauteDuMotDePasse(o, CARACTERES_MIN, CARACTERES_MAX);
    }

    /** La faute d'un mot de passe pour les bornes de cet objet (celles du source), ou null. */
    String faute(byte[] o) {
        return fauteDuMotDePasse(o, min, max);
    }

    /** Le même, pour des bornes données, en caractères. */
    static String fauteDuMotDePasse(byte[] o, int min, int max) {
        if (o == null) {
            return "mot de passe absent";
        }
        char[] c = caracteres(o);
        if (c == null) {
            return "mot de passe : pas de l'UTF-8 bien forme, ou caractere NUL";
        }
        int n = Character.codePointCount(c, 0, c.length);
        Arrays.fill(c, '\0');
        if (n < min || n > max) {
            // Sans le nombre de caractères : même la longueur d'un mot de passe n'entre dans aucun message.
            return "mot de passe hors des bornes : de " + min + " a " + max + " caracteres attendus";
        }
        return null;
    }

    /** Hache un mot de passe admis, aux itérations courantes, avec un sel neuf ; refuse un mot de passe fautif. */
    String hacher(byte[] motDePasse) {
        String f = faute(motDePasse);
        if (f != null) {
            throw new IllegalArgumentException(f);
        }
        byte[] sel = new byte[OCTETS_DU_SEL];
        alea.nextBytes(sel);
        byte[] e = calculer(motDePasse, sel, iterations);
        String t = ecrire(iterations, sel, e);
        Arrays.fill(e, (byte) 0);
        return t;
    }

    /**
     * Vérifie un mot de passe contre un texte stocké (null : le compte est inconnu). Toujours un calcul : aux itérations
     * du texte s'il se lit, sinon sur l'empreinte factice. Un mot de passe fautif rend MAUVAIS sans calcul (le badge
     * le refuse avant : BD27).
     *
     * Une empreinte lue au-dessus des courantes (jusqu'au plafond, le double) n'a pas de complément et coûte plus :
     * elle ne vient que d'itérations courantes baissées depuis, et elle est refaite à la connexion qui réussit
     * (aRefaire).
     */
    Verdict verifier(byte[] motDePasse, String stocke) {
        if (faute(motDePasse) != null) {
            return Verdict.MAUVAIS;
        }
        Lue l = stocke == null ? null : lire(stocke);
        if (l == null) {
            Lue f = lire(factice);
            byte[] e = calculer(motDePasse, f.sel(), f.iterations());
            boolean jamais = MessageDigest.isEqual(e, f.empreinte());
            Arrays.fill(e, (byte) 0);
            if (jamais) {
                // Un mot de passe dont l'empreinte serait la factice, tirée au hasard : impossible en pratique.
                return Verdict.MAUVAIS;
            }
            return stocke == null ? Verdict.INCONNU : Verdict.ABIMEE;
        }
        byte[] e = calculer(motDePasse, l.sel(), l.iterations());
        boolean bon = MessageDigest.isEqual(e, l.empreinte());
        Arrays.fill(e, (byte) 0);
        if (l.iterations() < iterations) {
            completer(motDePasse, l.sel(), iterations - l.iterations());
        }
        return bon ? Verdict.BON : Verdict.MAUVAIS;
    }

    /**
     * le complément d'une vérification faite sous les itérations courantes, `n` itérations de plus, sur le même mot de
     * passe et le même sel ; le résultat est effacé sans servir.
     */
    private void completer(byte[] motDePasse, byte[] sel, int n) {
        byte[] x = deriver(motDePasse, sel, n, OCTETS_DE_L_EMPREINTE);
        Arrays.fill(x, (byte) 0);
        synchronized (this) {
            dernieresIterations += n;
        }
    }

    /**
     * Vrai si ce texte se lit et n'a pas les itérations courantes, en dessous comme au-dessus : l'hôte le refait à la
     * connexion qui réussit.
     */
    boolean aRefaire(String stocke) {
        Lue l = lire(stocke);
        return l != null && l.iterations() != iterations;
    }

    /** Le texte stocké, lu strictement (voir la description de la classe), ou null. */
    static Lue lire(String t) {
        if (t == null || t.length() > LONGUEUR_MAX) {
            return null;
        }
        for (int k = 0; k < t.length(); k++) {
            char c = t.charAt(k);
            if (c < 0x21 || c > 0x7E) {
                return null;
            }
        }
        String[] f = t.split("\\$", -1);
        if (f.length != 4 || !f[0].equals(NOM) || !decimal(f[1])) {
            return null;
        }
        int it = Integer.parseInt(f[1]);
        if (it < PLANCHER || it > PLAFOND) {
            return null;
        }
        byte[] sel = base64(f[2], OCTETS_DU_SEL);
        byte[] e = base64(f[3], OCTETS_DE_L_EMPREINTE);
        if (sel == null || e == null) {
            return null;
        }
        return new Lue(it, sel, e);
    }

    /** Des chiffres décimaux, sans zéro en tête, huit au plus (PLAFOND en a sept ; il est relu après). */
    private static boolean decimal(String s) {
        if (s.isEmpty() || s.length() > 8 || s.charAt(0) == '0') {
            return false;
        }
        for (int k = 0; k < s.length(); k++) {
            if (s.charAt(k) < '0' || s.charAt(k) > '9') {
                return false;
            }
        }
        return true;
    }

    /** Le base64 canonique (sans `=`, réécrit à l'identique) de exactement n octets, ou null. */
    private static byte[] base64(String s, int n) {
        if (s.indexOf('=') >= 0) {
            return null;
        }
        byte[] o;
        try {
            o = Base64.getDecoder().decode(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (o.length != n || !Base64.getEncoder().withoutPadding().encodeToString(o).equals(s)) {
            return null;
        }
        return o;
    }

    static String ecrire(int iterations, byte[] sel, byte[] empreinte) {
        Base64.Encoder b = Base64.getEncoder().withoutPadding();
        return NOM + "$" + iterations + "$" + b.encodeToString(sel) + "$" + b.encodeToString(empreinte);
    }

    private byte[] calculer(byte[] motDePasse, byte[] sel, int n) {
        synchronized (this) {
            calculs++;
            dernieresIterations = n;
        }
        return deriver(motDePasse, sel, n, OCTETS_DE_L_EMPREINTE);
    }

    /**
     * PBKDF2-HMAC-SHA256 par SecretKeyFactory : ces octets UTF-8 (passés en caractères pour PBEKeySpec, que le JDK
     * réencode en UTF-8), ce sel, ces itérations, tant d'octets. Pas de bornes ici : les essais (BD20, BD21) s'en
     * servent avec d'autres paramètres ; l'hôte n'appelle que calculer.
     */
    static byte[] deriver(byte[] motDePasse, byte[] sel, int iterations, int octets) {
        char[] c = caracteres(motDePasse);
        if (c == null) {
            throw new IllegalArgumentException("mot de passe : pas de l'UTF-8 bien forme, ou caractere NUL");
        }
        PBEKeySpec spec = new PBEKeySpec(c, sel, iterations, octets * 8);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2WithHmacSHA256 indisponible ou refuse : " + e.getClass().getSimpleName());
        } finally {
            spec.clearPassword();
            Arrays.fill(c, '\0');
        }
    }

    /**
     * Les caractères de ces octets UTF-8 bien formés et sans NUL, en NFC, dans un tableau à effacer par l'appelant ;
     * null sinon. Le tampon du décodage est effacé ici.
     */
    private static char[] caracteres(byte[] o) {
        for (byte b : o) {
            if (b == 0) {
                return null;
            }
        }
        CharsetDecoder d = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        CharBuffer tampon = CharBuffer.allocate(o.length + 1);
        try {
            CoderResult r = d.decode(ByteBuffer.wrap(o), tampon, true);
            if (r.isError() || r.isOverflow() || d.flush(tampon).isError()) {
                return null;
            }
            return enNfc(Arrays.copyOf(tampon.array(), tampon.position()));
        } finally {
            Arrays.fill(tampon.array(), '\0');
        }
    }

    /**
     * ces caractères en NFC (java.text.Normalizer) : le même « é », tapé en un caractère ou en deux, est le même mot
     * de passe. Un texte tout entier sous U+0300 est déjà en NFC (aucune marque, aucun caractère qui se décompose
     * autrement : BD88) : il est rendu tel quel, sans la String que Normalizer demande et que rien ne peut effacer.
     */
    private static char[] enNfc(char[] c) {
        boolean bas = true;
        for (char x : c) {
            bas &= x < 0x300;
        }
        if (bas) {
            return c;
        }
        try {
            return Normalizer.normalize(CharBuffer.wrap(c), Normalizer.Form.NFC).toCharArray();
        } finally {
            Arrays.fill(c, '\0');
        }
    }
}
