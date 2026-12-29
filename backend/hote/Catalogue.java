import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Unisson : les lectures du catalogue (option `--catalogue <port>` de Serveur), demandées à un second serveur de cette
 * machine, pour que la page n'ait qu'une adresse. L'hôte ne transmet pas la requête du navigateur : il en écrit une
 * neuve, un `GET` vers 127.0.0.1 et ce port, où n'entre que la cible, déjà contrôlée. Ni cookie, ni jeton, ni aucun
 * autre en-tête du client ne part ; aucun en-tête de la réponse ne revient, sauf un `Retry-After` en secondes. Tout
 * est borné : les adresses (cinq formes), la longueur de la cible, les demandes à la fois, les octets, le temps.
 */
final class Catalogue {

    /** Les demandes à la fois ; la page en fait deux ou trois, et le serveur du catalogue admet huit connexions par adresse. */
    static final int A_LA_FOIS = 4;
    /** Le temps d'attendre une de ces places, puis celui de se connecter, en millisecondes. */
    private static final int ATTENTE = 2000;
    private static final int CONNEXION = 1000;
    /** Le temps d'une demande entière, réponse lue comprise ; la page, elle, attend 15 secondes. */
    static final int DELAI = 10_000;
    /** La plus longue cible, celle du serveur du catalogue, et la plus longue réponse, celle que la page accepte. */
    static final int CIBLE_MAX = 2048;
    static final int OCTETS_MAX = 2 * 1024 * 1024;
    private static final int TETE_MAX = 8192;

    private static final Pattern CHEMIN = Pattern.compile("/api/(etat|accueil|oeuvres(/Q[1-9][0-9]{0,11}(/synthese)?)?)");
    private static final Pattern STATUT = Pattern.compile("HTTP/1\\.1 ([0-9]{3}) [ -~]{0,64}");
    private static final byte[] BOUCLE_LOCALE = {127, 0, 0, 1};

    /** La réponse : le code, le corps d'un 200 (null sinon), et les secondes d'un `Retry-After` (null sans lui). */
    record Reponse(int code, byte[] corps, String attendre) {
    }

    private static final Reponse INDISPONIBLE = new Reponse(503, null, null);

    private final int port;
    private final int delai;
    private final Semaphore places = new Semaphore(A_LA_FOIS, true);

    Catalogue(int port) {
        this(port, DELAI);
    }

    /** `delai` : pour les essais. */
    Catalogue(int port, int delai) {
        if (port < 1024 || port > 65535) {
            throw new IllegalArgumentException("--catalogue : un port de 1024 a 65535");
        }
        this.port = port;
        this.delai = delai;
    }

    int port() {
        return port;
    }

    /** Le nom de cette lecture pour le journal, sans le numéro de l'oeuvre ; null si ce chemin n'est pas du catalogue. */
    static String nomDe(String chemin) {
        Matcher m = CHEMIN.matcher(chemin);
        if (!m.matches()) {
            return null;
        }
        return "GET " + (m.group(2) == null ? chemin : m.group(3) == null ? "/api/oeuvres/:q" : "/api/oeuvres/:q/synthese");
    }

    /** Demande cette cible, dont le chemin a passé nomDe. Ne lève rien : une panne, quelle qu'elle soit, est un 503. */
    Reponse demander(String cible) {
        boolean prise = false;
        try {
            prise = places.tryAcquire(ATTENTE, TimeUnit.MILLISECONDS);
            return prise ? lire(cible) : INDISPONIBLE;
        } catch (IOException | RuntimeException e) {
            return INDISPONIBLE;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return INDISPONIBLE;
        } finally {
            if (prise) {
                places.release();
            }
        }
    }

    private Reponse lire(String cible) throws IOException {
        long fin = System.nanoTime() + delai * 1_000_000L;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(BOUCLE_LOCALE), port), Math.min(CONNEXION, delai));
            s.setTcpNoDelay(true);
            s.getOutputStream().write(("GET " + cible + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                    + "\r\nAccept: application/json\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            InputStream in = s.getInputStream();
            byte[] lus = new byte[TETE_MAX];
            int n = 0;
            int tete = -1;
            while (tete < 0) {
                if (n == TETE_MAX) {
                    throw new IOException("tete trop longue");
                }
                int avant = n;
                n += morceau(s, in, lus, n, fin);
                tete = finDeLaTete(lus, Math.max(0, avant - 3), n);
            }
            String[] lignes = new String(lus, 0, tete, StandardCharsets.ISO_8859_1).split("\r\n", -1);
            Matcher statut = STATUT.matcher(lignes[0]);
            if (!statut.matches()) {
                throw new IOException("reponse mal formee");
            }
            String type = null;
            String longueur = null;
            String attendre = null;
            for (int k = 1; k < lignes.length; k++) {
                String[] e = Serveur.entete(lignes[k]);
                if (e == null || e[0].equals("transfer-encoding") || e[0].equals("content-type") && type != null
                        || e[0].equals("content-length") && longueur != null) {
                    throw new IOException("en-tete refuse");
                }
                type = e[0].equals("content-type") ? e[1] : type;
                longueur = e[0].equals("content-length") ? e[1] : longueur;
                attendre = e[0].equals("retry-after") && e[1].matches("[0-9]{1,3}") ? e[1] : attendre;
            }
            int code = Integer.parseInt(statut.group(1));
            if (code == 400 || code == 404 || code == 429 || code == 503) {
                return new Reponse(code, null, attendre);
            }
            if (code != 200 || !"application/json; charset=utf-8".equals(type) || longueur == null
                    || !longueur.matches("0|[1-9][0-9]{0,8}") || Integer.parseInt(longueur) > OCTETS_MAX) {
                throw new IOException("reponse refusee");
            }
            byte[] corps = new byte[Integer.parseInt(longueur)];
            int debut = tete + 4;
            int recus = Math.min(n - debut, corps.length);
            System.arraycopy(lus, debut, corps, 0, recus);
            while (recus < corps.length) {
                recus += morceau(s, in, corps, recus, fin);
            }
            return new Reponse(200, corps, null);
        }
    }

    /** Ce qui arrive, à partir de `n` ; une IOException si la connexion se ferme ou si le temps de la demande est passé. */
    private static int morceau(Socket s, InputStream in, byte[] b, int n, long fin) throws IOException {
        long reste = (fin - System.nanoTime()) / 1_000_000L;
        if (reste <= 0) {
            throw new SocketTimeoutException("trop lent");
        }
        s.setSoTimeout((int) reste);
        int lu = in.read(b, n, b.length - n);
        if (lu < 0) {
            throw new IOException("reponse coupee");
        }
        return lu;
    }

    /** Où commence la ligne vide qui finit la tête, cherchée à partir de `debut`, ou -1. */
    private static int finDeLaTete(byte[] b, int debut, int n) {
        byte[] vide = {'\r', '\n', '\r', '\n'};
        for (int k = debut; k + 4 <= n; k++) {
            if (Arrays.equals(b, k, k + 4, vide, 0, 4)) {
                return k;
            }
        }
        return -1;
    }
}
