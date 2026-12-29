package langage.generation;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Norme WebAssembly 1.0, format binaire, parties « Values » et « Modules ».
 *
 * Le piège connu (conception, 3 (a)) : une constante i64 s'écrit en LEB128 SIGNÉ. `64` y vaut `C0 00` ; l'octet
 * `40` seul vaudrait −64. Les tests exigent ces deux valeurs, et le banc d'essai le cas `borne-64.lg`.
 */
public final class CodeurWasm {

    private byte[] octets = new byte[64];
    private int taille;

    /** Un octet (0 à 255). */
    public CodeurWasm octet(int b) {
        if (b < 0 || b > 0xFF) {
            throw new IllegalStateException("octet hors de 0..255 : " + b);
        }
        if (taille == octets.length) {
            octets = Arrays.copyOf(octets, octets.length * 2);
        }
        octets[taille++] = (byte) b;
        return this;
    }

    public CodeurWasm octets(byte[] suite) {
        for (byte b : suite) {
            octet(b & 0xFF);
        }
        return this;
    }

    /** Un entier non signé de 32 bits en LEB128 : 7 bits par octet, le bit de poids fort dit « il en reste ». */
    public CodeurWasm sansSigne(long valeur) {
        if (valeur < 0 || valeur > 0xFFFF_FFFFL) {
            throw new IllegalStateException("entier non signé hors de 32 bits : " + valeur);
        }
        long reste = valeur;
        do {
            int b = (int) (reste & 0x7F);
            reste >>>= 7;
            if (reste != 0) {
                b |= 0x80;
            }
            octet(b);
        } while (reste != 0);
        return this;
    }

    /**
     * Un entier signé de 64 bits en LEB128 : on s'arrête quand ce qui reste n'est que la répétition du bit de signe
     * du dernier octet écrit (son bit 0x40). D'où `C0 00` pour 64, et `40` pour −64.
     */
    public CodeurWasm signe(long valeur) {
        long reste = valeur;
        while (true) {
            int b = (int) (reste & 0x7F);
            reste >>= 7; // décalage arithmétique : le signe se propage
            boolean fini = (reste == 0 && (b & 0x40) == 0) || (reste == -1 && (b & 0x40) != 0);
            octet(fini ? b : b | 0x80);
            if (fini) {
                return this;
            }
        }
    }

    /**
     * Un entier signé de 32 bits en LEB128, l'argument d'un `i32.const` : de −2^31 à 2^31 − 1 (norme, « Integers » :
     * un s32). Hors de ces bornes, c'est un bogue du générateur : il s'arrête, au lieu d'écrire un nombre que le
     * moteur refuserait ou lirait autrement. Dans ces bornes, le même codage que signe().
     */
    public CodeurWasm signe32(long valeur) {
        if (valeur < Integer.MIN_VALUE || valeur > Integer.MAX_VALUE) {
            throw new IllegalStateException("entier signé hors de 32 bits (i32.const) : " + valeur);
        }
        return signe(valeur);
    }

    /** Un nom : sa longueur en octets UTF-8 (LEB128 non signé), puis ses octets. */
    public CodeurWasm nom(String nom) {
        byte[] utf8 = nom.getBytes(StandardCharsets.UTF_8);
        sansSigne(utf8.length);
        return octets(utf8);
    }

    /** Une section : son numéro, la taille de son contenu (LEB128 non signé), puis le contenu. */
    public CodeurWasm section(int numero, CodeurWasm contenu) {
        octet(numero);
        sansSigne(contenu.taille);
        return octets(contenu.enOctets());
    }

    public int taille() {
        return taille;
    }

    public byte[] enOctets() {
        return Arrays.copyOf(octets, taille);
    }

    /** Pour les tests : le codage LEB128 non signé d'un entier de 32 bits. */
    public static byte[] leb128SansSigne(long valeur) {
        return new CodeurWasm().sansSigne(valeur).enOctets();
    }

    /** Pour les tests : le codage LEB128 signé d'un entier de 64 bits. */
    public static byte[] leb128Signe(long valeur) {
        return new CodeurWasm().signe(valeur).enOctets();
    }

    /** Pour les tests : le codage LEB128 signé d'un entier de 32 bits (signe32, et son erreur hors des bornes). */
    public static byte[] leb128Signe32(long valeur) {
        return new CodeurWasm().signe32(valeur).enOctets();
    }
}
