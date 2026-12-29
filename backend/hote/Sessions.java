import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * - ouvrir(identite) tire deux jetons de 32 octets de SecureRandom, écrits en base64url sans `=` (43 caractères) :
 *   celui de la session (le cookie) et celui contre les requêtes forgées. Le magasin ne garde du premier que son
 *   empreinte SHA-256 (la clé de la table) : une copie de sa mémoire ne donne aucun jeton de session utilisable.
 *   Le second est gardé par la session, pour être rendu par `GET /badge` et comparé par MessageDigest.isEqual.
 * - trouver(jeton) rend un Badge (une identité prouvée par une session), ou null : un jeton mal formé, inconnu,
 *   échu ou fermé ne donne rien ; le magasin n'adopte jamais un jeton qu'il n'a pas tiré (la fixation est
 *   impossible). chercher(jeton) fait de même sans compter un usage : une requête qui écrit ne repousse l'échéance
 *   d'inactivité que par un bon jeton contre les requêtes forgées (jetonValide).
 * - Deux horloges : l'heure murale et un compteur monotone (l'hôte : System.nanoTime), tous deux injectés ; chaque
 *   session garde ses deux instants (ouverture, dernier usage) dans les deux, et ne vit que si les DEUX le disent :
 *   une heure murale reculée moins loin que le dernier usage ne prolonge plus rien (BD12).
 * - Deux plafonds : PAR_UTILISATEUR (au-delà, la plus ancienne session de ce même utilisateur se ferme) et EN_TOUT
 *   (au-delà, ouvrir rend null : la connexion est refusée).
 * - Une session se ferme par son jeton (fermer), par ses échéances, ou avec toutes celles de son identité
 *   (fermerToutesDe).
 * - Chaque méthode est synchronized : le magasin tient même si deux fils l'appellent (une assurance).
 *
 * Seul ce magasin fabrique un Badge (son constructeur est privé) ; un Badge d'un autre magasin n'y vaut rien.
 * Messages en ASCII ; aucun ne contient un jeton.
 *
 * le serveur ne se sert plus de ce magasin-ci, mais de celui qui en hérite et garde tout dans la base
 * (Etat.SessionsEnBase). Celui en mémoire reste pour les bancs, dont les essais avancent ses horloges.
 */
class Sessions {

    /** L'échéance absolue d'une session : 12 h, la page d'exemple. */
    static final Duration ABSOLUE = Duration.ofHours(12);
    static final Duration INACTIVITE = Duration.ofMinutes(15);
    /** Les sessions d'un même utilisateur au plus : au-delà, sa plus ancienne se ferme. */
    static final int PAR_UTILISATEUR = 5;
    /** Les sessions en tout au plus : au-delà, une nouvelle connexion est refusée. */
    static final int EN_TOUT = 1000;
    /** Les octets tirés pour un jeton, et ses caractères en base64url sans `=`. */
    static final int OCTETS_D_UN_JETON = 32;
    static final int CARACTERES_D_UN_JETON = 43;

    /** Les deux jetons d'une session ouverte : celui de la session (le cookie) et celui contre les requêtes forgées. */
    record Ouverture(String session, String jeton) {
        @Override
        public String toString() {
            return "Ouverture[jetons non montres]";
        }
    }

    /** Une identité prouvée par une session ouverte de ce magasin : seul Sessions en fabrique. */
    static final class Badge {
        private final Sessions magasin;
        private final Cle cle;
        private final UUID identite;

        /** le jeton de la session, pour le magasin en base, qui ne garde rien d'une question à l'autre. */
        private final String jeton;

        private Badge(Sessions magasin, Cle cle, String jeton, UUID identite) {
            this.magasin = magasin;
            this.cle = cle;
            this.jeton = jeton;
            this.identite = identite;
        }

        /** Pour Etat.SessionsEnBase seulement, une fois la session lue dans la base. */
        static Badge deLaBase(Sessions magasin, String jeton, UUID identite) {
            return new Badge(magasin, null, jeton, identite);
        }

        /** Le jeton de ce badge pour le magasin qui l'a fabriqué ; null pour un autre. */
        String jetonPour(Sessions magasin) {
            return this.magasin == magasin ? jeton : null;
        }

        UUID identite() {
            return identite;
        }

        @Override
        public String toString() {
            return "Badge[" + identite + "]";
        }
    }

    /** L'empreinte SHA-256 d'un jeton de session, en quatre nombres : la clé de la table, avec l'égalité des valeurs. */
    private record Cle(long a, long b, long c, long d) {
    }

    private static final class Session {
        final UUID identite;
        /** L'ouverture et le dernier usage, à l'heure murale (ms). */
        final long ouverte;
        long vue;
        /** Les mêmes instants au compteur monotone (ms, d'origine quelconque : seules les différences comptent). */
        final long ouverteM;
        long vueM;
        /** Le jeton contre les requêtes forgées, en octets ASCII (ce n'est pas le jeton de la session). */
        final byte[] jeton;

        Session(UUID identite, long ouverte, long ouverteM, byte[] jeton) {
            this.identite = identite;
            this.ouverte = ouverte;
            this.vue = ouverte;
            this.ouverteM = ouverteM;
            this.vueM = ouverteM;
            this.jeton = jeton;
        }
    }

    private final Clock horloge;
    /** Le compteur monotone, en millisecondes. */
    private final LongSupplier monotone;
    private final long absolue;
    private final long inactivite;
    private final int parUtilisateur;
    private final int enTout;
    private final SecureRandom alea = new SecureRandom();
    /** Les sessions ouvertes, par l'empreinte de leur jeton, dans l'ordre d'ouverture. */
    private final Map<Cle, Session> sessions = new LinkedHashMap<>();

    /**
     * Un magasin à une seule horloge injectée, qui sert aussi de compteur monotone : les essais du magasin seul (BD02 à
     * BD11). L'hôte ne s'en sert pas : il donne ses deux horloges (le constructeur suivant ; BD12 relit son source).
     */
    Sessions(Clock horloge, Duration absolue, Duration inactivite, int parUtilisateur, int enTout) {
        this(horloge, horloge == null ? null : horloge::millis, absolue, inactivite, parUtilisateur, enTout);
    }

    /**
     * Un magasin à cette heure murale, à ce compteur monotone (en ms), à ces durées (au moins 1 ms) et à ces plafonds
     * (au moins 1).
     */
    Sessions(Clock horloge, LongSupplier monotone, Duration absolue, Duration inactivite, int parUtilisateur,
            int enTout) {
        if (horloge == null || monotone == null || absolue == null || inactivite == null) {
            throw new IllegalArgumentException("horloge, compteur ou duree absent (null)");
        }
        if (absolue.toMillis() < 1 || inactivite.toMillis() < 1 || parUtilisateur < 1 || enTout < 1) {
            throw new IllegalArgumentException("durees d'au moins 1 ms et plafonds d'au moins 1 attendus");
        }
        this.horloge = horloge;
        this.monotone = monotone;
        this.absolue = absolue.toMillis();
        this.inactivite = inactivite.toMillis();
        this.parUtilisateur = parUtilisateur;
        this.enTout = enTout;
    }

    /**
     * Ouvre une session pour cette identité : rend ses deux jetons, ou null si le plafond EN_TOUT est atteint (après
     * le retrait des sessions échues). Au plafond PAR_UTILISATEUR, la plus ancienne session de cette identité se ferme.
     */
    synchronized Ouverture ouvrir(UUID identite) {
        if (identite == null) {
            throw new IllegalArgumentException("identite absente (null)");
        }
        long t = horloge.millis();
        long m = monotone.getAsLong();
        purger(t, m);
        while (true) {
            int n = 0;
            Cle plusAncienne = null;
            for (Map.Entry<Cle, Session> e : sessions.entrySet()) {
                if (e.getValue().identite.equals(identite)) {
                    if (plusAncienne == null) {
                        plusAncienne = e.getKey();
                    }
                    n++;
                }
            }
            if (n < parUtilisateur) {
                break;
            }
            sessions.remove(plusAncienne);
        }
        if (sessions.size() >= enTout) {
            return null;
        }
        String session;
        Cle cle;
        do {
            session = tirer();
            cle = cle(session);
        } while (sessions.containsKey(cle));
        String jeton = tirer();
        sessions.put(cle, new Session(identite, t, m, jeton.getBytes(StandardCharsets.US_ASCII)));
        return new Ouverture(session, jeton);
    }

    /**
     * Le badge de ce jeton de session, ou null : jeton absent, mal formé (CARACTERES_D_UN_JETON caractères de
     * l'alphabet base64url), inconnu, échu ou fermé. Un usage repousse l'échéance d'inactivité ; une session échue, ou
     * vue par une horloge qui recule, est fermée.
     */
    synchronized Badge trouver(String jeton) {
        return badgeDe(jeton, true);
    }

    /**
     * le badge de ce jeton de session, comme trouver, mais SANS repousser l'échéance d'inactivité (une session échue
     * est fermée de même) : pour une requête qui écrit, dont seul le bon jeton contre les requêtes forgées repousse
     * l'échéance (jetonValide).
     */
    synchronized Badge chercher(String jeton) {
        return badgeDe(jeton, false);
    }

    private Badge badgeDe(String jeton, boolean usage) {
        if (!bienForme(jeton)) {
            return null;
        }
        Cle c = cle(jeton);
        Session s = vivante(c, usage);
        if (s == null) {
            return null;
        }
        return new Badge(this, c, null, s.identite);
    }

    /**
     * Vrai si ce jeton contre les requêtes forgées est celui de la session de ce badge, toujours ouverte : comparé par
     * MessageDigest.isEqual ; faux pour un jeton absent, mal formé, faux, ou celui d'une autre session.
     */
    synchronized boolean jetonValide(Badge badge, String jeton) {
        Session s = deCeMagasin(badge) ? sessions.get(badge.cle) : null;
        if (s == null) {
            return false;
        }
        long t = horloge.millis();
        long m = monotone.getAsLong();
        if (!vit(s, t, m)) {
            sessions.remove(badge.cle);
            return false;
        }
        if (!bienForme(jeton) || !MessageDigest.isEqual(s.jeton, jeton.getBytes(StandardCharsets.US_ASCII))) {
            return false;
        }
        s.vue = t;
        s.vueM = m;
        return true;
    }

    /** Le jeton contre les requêtes forgées de la session de ce badge (`GET /badge`), ou null si elle est fermée. */
    synchronized String jetonDe(Badge badge) {
        Session s = deCeMagasin(badge) ? vivante(badge.cle, true) : null;
        return s == null ? null : new String(s.jeton, StandardCharsets.US_ASCII);
    }

    /** Ferme la session de ce badge : vrai si elle était ouverte ; une seconde fermeture ne fait rien. */
    synchronized boolean fermer(Badge badge) {
        return deCeMagasin(badge) && sessions.remove(badge.cle) != null;
    }

    /**
     * ferme toutes les sessions de cette identité (un changement de mot de passe, une révocation), et rend leur nombre ;
     * celles des autres identités restent (BD13).
     */
    synchronized int fermerToutesDe(UUID identite) {
        if (identite == null) {
            throw new IllegalArgumentException("identite absente (null)");
        }
        int n = 0;
        for (Iterator<Session> i = sessions.values().iterator(); i.hasNext();) {
            if (i.next().identite.equals(identite)) {
                i.remove();
                n++;
            }
        }
        return n;
    }

    /** ferme toutes les sessions, et rend le nombre de celles qui vivaient encore. */
    synchronized int fermerTout() {
        purger(horloge.millis(), monotone.getAsLong());
        int n = sessions.size();
        sessions.clear();
        return n;
    }

    /**
     * Pour les essais (BD84) : le dernier usage, à l'heure murale (ms), de la session de ce jeton, lu sans le
     * repousser ni fermer la session ; -1 si ce jeton n'en ouvre aucune. L'hôte ne l'appelle pas.
     */
    synchronized long dernierUsage(String jeton) {
        Session s = bienForme(jeton) ? sessions.get(cle(jeton)) : null;
        return s == null ? -1 : s.vue;
    }

    /** Vrai si le plafond EN_TOUT est atteint : aucune connexion n'est alors tentée. */
    boolean pleine() {
        return ouvertes() >= enTout;
    }

    /** Les sessions ouvertes, après le retrait des sessions échues. */
    synchronized int ouvertes() {
        purger(horloge.millis(), monotone.getAsLong());
        return sessions.size();
    }

    private boolean deCeMagasin(Badge badge) {
        return badge != null && badge.magasin == this;
    }

    /**
     * La session de cette clé si elle vit encore, sinon null et fermée ; `usage` : son dernier usage repoussé à
     * maintenant (pas pour une session seulement cherchée).
     */
    private Session vivante(Cle c, boolean usage) {
        Session s = sessions.get(c);
        if (s == null) {
            return null;
        }
        long t = horloge.millis();
        long m = monotone.getAsLong();
        if (!vit(s, t, m)) {
            sessions.remove(c);
            return null;
        }
        if (usage) {
            s.vue = t;
            s.vueM = m;
        }
        return s;
    }

    /**
     * Une session vit si aucune des deux horloges n'a reculé depuis son dernier usage et qu'aucune échéance n'est
     * atteinte, ni à l'heure murale (t) ni au compteur monotone (m) : les deux doivent le dire.
     */
    private boolean vit(Session s, long t, long m) {
        return t >= s.vue && t - s.ouverte < absolue && t - s.vue < inactivite
                && m - s.vueM >= 0 && m - s.ouverteM < absolue && m - s.vueM < inactivite;
    }

    private void purger(long t, long m) {
        for (Iterator<Session> i = sessions.values().iterator(); i.hasNext();) {
            if (!vit(i.next(), t, m)) {
                i.remove();
            }
        }
    }

    /** Un jeton neuf : OCTETS_D_UN_JETON octets de SecureRandom, en base64url sans `=`. */
    private String tirer() {
        byte[] o = new byte[OCTETS_D_UN_JETON];
        alea.nextBytes(o);
        String t = Base64.getUrlEncoder().withoutPadding().encodeToString(o);
        java.util.Arrays.fill(o, (byte) 0);
        return t;
    }

    /** Vrai si le texte a la forme d'un jeton : CARACTERES_D_UN_JETON caractères de l'alphabet base64url. */
    static boolean bienForme(String jeton) {
        if (jeton == null || jeton.length() != CARACTERES_D_UN_JETON) {
            return false;
        }
        for (int k = 0; k < jeton.length(); k++) {
            char c = jeton.charAt(k);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-'
                    || c == '_';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /** L'empreinte SHA-256 des octets ASCII du jeton : la clé de la table. */
    private static Cle cle(String jeton) {
        MessageDigest d;
        try {
            d = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible dans ce JDK");
        }
        ByteBuffer b = ByteBuffer.wrap(d.digest(jeton.getBytes(StandardCharsets.US_ASCII)));
        return new Cle(b.getLong(), b.getLong(), b.getLong(), b.getLong());
    }
}
