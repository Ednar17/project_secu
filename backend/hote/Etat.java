import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * l'état que plusieurs serveurs partagent, dans la base : les sessions, les quotas, les essais de connexion par
 * compte, les jetons d'appareil. Quatre tables `etat$...`, écrites par schema.sql, que le rôle `<role>_etat` seul
 * lit et écrit, par un rôle de connexion à part.
 *
 * - Un cookie : 43 caractères tirés au hasard, puis 43 de signature (HMAC-SHA256, clé `etat$cle`). La signature est
 *   contrôlée AVANT la base : un cookie inventé ne lui coûte rien. Elle n'ouvre rien : la session doit être dans la table.
 *   La base ne garde que l'empreinte SHA-256 du jeton. Le jeton contre les requêtes forgées se recalcule du jeton de
 *   session et de la clé : il n'est écrit nulle part.
 * - Chaque question relit la base : rien n'est gardé en mémoire d'une requête à l'autre, sauf la clé. Une session fermée
 *   par un serveur l'est pour tous dès la requête suivante.
 * - L'heure est celle de la base (clock_timestamp), une pour tous.
 * - Un compteur se lit et s'écrit dans UNE instruction : deux serveurs ne prennent jamais la même place. Sa validation est
 *   différée (synchronous_commit à off, LOCAL) : une panne de la base peut en rendre un instant. Jamais une session.
 * - Échec fermé : une base muette, lente ou changée lève Panne, que le serveur répond 503 ; rien n'est admis sans
 *   elle.
 * - Les connexions sont contrôlées à leur ouverture (SQL_CONTROLE_DE_L_ETAT), pas à chaque question.
 * - une réouverture manquée compte dans la pause commune aux trois rôles (Attentes.Disjoncteur) ; pendant elle,
 *   seule une connexion encore ouverte sert, attendue DELAI au plus si elle est occupée. Une base qui répond octet
 *   par octet est coupée par le fil de garde.
 *
 * Messages en ASCII ; aucun ne porte un jeton, une adresse, une identité ni un mot de passe.
 */
final class Etat {

    /** Les connexions à la base pour l'état partagé, au plus ; la seconde ne s'ouvre que si la première est prise. */
    static final int CONNEXIONS = 2;
    /** le délai, fixe, d'une question à la base (et de l'attente d'une connexion libre), en millisecondes. */
    static final long DELAI = 500;
    /** Celui de l'ouverture d'une connexion et de son contrôle. */
    static final long DELAI_D_OUVERTURE = 2_000;
    /**
     * Au plus ce temps, le contrôle d'une connexion neuve, puis un travail entier (quatre instructions au plus), avant que le
     * fil de garde coupe la connexion : les délais du réseau ne bornent qu'une lecture à la fois.
     */
    static final long GARDE_D_OUVERTURE = 2 * DELAI_D_OUVERTURE;
    static final long GARDE = 4 * (DELAI + DELAI / 2);
    /** Au plus ce temps, un jeton d'appareil reste pris par une connexion dont le serveur est tombé. */
    static final long PRISE = 60_000;
    /** L'intervalle entre deux ménages d'un serveur. */
    static final long ENTRE_DEUX_MENAGES = 60_000;

    static final String MUET = "l'etat partage (sessions, quotas) n'a pas repondu : rien n'est admis sans lui";

    /** L'état partagé n'a pas répondu : la requête est refusée (503). Sans pile ni cause : rien de la base n'y entre. */
    static final class Panne extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Panne(String message) {
            super(message, null, false, false);
        }
    }

    /** Un travail sur une connexion de l'état. */
    private interface Travail<T> {
        T faire(Connection c) throws SQLException;
    }

    // ------------------------------------------------------------------ les textes (tous constants)

    /**
     * Le délai d'une instruction, pour toute la session ; et un plan refait à chaque requête (CT03) : sans cela, le
     * plan choisi quand la table tenait dans un bloc (la parcourir) resterait dans la connexion et lirait toutes les
     * sessions à chaque requête, jusqu'au prochain ANALYZE. La table entière n'est lue que par le ménage.
     */
    static final String SQL_DELAI_DE_L_ETAT = "SELECT pg_catalog.set_config('statement_timeout', ?, false),"
            + " pg_catalog.set_config('plan_cache_mode', 'force_custom_plan', false)";

    /**
     * Le contrôle d'une connexion de l'état, à son ouverture : une ligne, une colonne, le premier écart, ou vide. Paramètres :
     * le rôle de l'état, le rôle applicatif, le rôle du badge.
     */
    static final String SQL_CONTROLE_DE_L_ETAT = "WITH RECURSIVE x AS (SELECT (SELECT r.oid FROM pg_roles AS r WHERE r.rolname::text = ?)"
            + " AS etat, ARRAY(SELECT r.oid FROM pg_roles AS r WHERE r.rolname::text IN (?, ?)) AS autres),"
            + " t AS (SELECT c.*, c.oid AS num, c.relname::text AS nom FROM pg_class AS c JOIN pg_namespace AS n ON n.oid ="
            + " c.relnamespace WHERE n.nspname = 'public'"
            + " AND c.relname::text IN ('etat$session', 'etat$compte', 'etat$appareil', 'etat$cle')),"
            + " moi(oid) AS (SELECT r.oid FROM pg_roles AS r WHERE r.rolname = SESSION_USER"
            + " UNION SELECT m.roleid FROM pg_auth_members AS m JOIN moi ON m.member = moi.oid),"
            + " cote(oid) AS (SELECT x.etat FROM x UNION SELECT m.member FROM pg_auth_members AS m JOIN cote ON m.roleid = cote.oid),"
            + " autres(oid) AS (SELECT unnest(x.autres) FROM x"
            + " UNION SELECT m.member FROM pg_auth_members AS m JOIN autres ON m.roleid = autres.oid),"
            + " prop(oid) AS (SELECT t.relowner FROM t UNION SELECT m.member FROM pg_auth_members AS m JOIN prop ON m.roleid = prop.oid),"
            + " droits AS (SELECT string_agg(t.nom || ':' || a.privilege_type, ',' ORDER BY t.nom COLLATE \"C\","
            + " a.privilege_type COLLATE \"C\") AS ecrits, count(*) FILTER (WHERE a.grantee <> x.etat OR a.is_grantable) AS de_trop"
            + " FROM x, t CROSS JOIN LATERAL aclexplode(t.relacl) AS a WHERE a.grantee <> t.relowner),"
            + " colonnes AS (SELECT string_agg(t.nom || '.' || a.attname::text || ':' || format_type(a.atttypid, a.atttypmod) || ':'"
            + " || a.attnotnull::text, ',' ORDER BY t.nom COLLATE \"C\", a.attnum) AS ecrites, count(a.attacl) AS droits"
            + " FROM t JOIN pg_attribute AS a ON a.attrelid = t.num AND a.attnum > 0 AND NOT a.attisdropped)"
            + " SELECT CASE"
            + " WHEN current_setting('search_path') <> 'pg_catalog,pg_temp' THEN 'search_path de la session'"
            + " WHEN current_setting('synchronous_commit') = 'off' THEN 'synchronous_commit a off : une session fermee pourrait revenir'"
            + " WHEN x.etat IS NULL OR cardinality(x.autres) <> 2 THEN 'un role du schema manque'"
            + " WHEN CURRENT_USER <> SESSION_USER OR (SELECT count(*) FROM moi) <> 2 OR x.etat NOT IN (SELECT moi.oid FROM moi)"
            + " OR NOT pg_has_role(SESSION_USER, x.etat, 'USAGE') THEN 'le role de connexion n''est pas membre du seul role de l''etat'"
            + " WHEN EXISTS (SELECT 1 FROM moi JOIN pg_roles AS r ON r.oid = moi.oid WHERE r.rolsuper OR r.rolbypassrls OR"
            + " r.rolcreaterole OR r.rolcreatedb OR r.rolreplication) THEN 'un role de la connexion a un attribut de trop'"
            + " WHEN (SELECT count(*) FROM t) <> 4 THEN 'une table de l''etat manque (un schema d''une version precedente)'"
            + " WHEN EXISTS (SELECT 1 FROM t WHERE t.relkind <> 'r' OR NOT t.relrowsecurity OR NOT t.relforcerowsecurity"
            + " OR t.relowner IN (SELECT moi.oid FROM moi)) THEN 'une table de l''etat n''est plus celle du schema'"
            + " WHEN colonnes.ecrites IS DISTINCT FROM 'etat$appareil.empreinte:text:true,etat$appareil.adresse:text:true,"
            + "etat$appareil.pose:timestamp with time zone:true,etat$appareil.prise:timestamp with time zone:false,"
            + "etat$cle.seule:boolean:true,etat$cle.cle:bytea:true,"
            + "etat$compte.genre:text:true,etat$compte.cle:text:true,etat$compte.instants:timestamp with time zone[]:true,"
            + "etat$session.empreinte:bytea:true,etat$session.identite:uuid:true,etat$session.ouverte:timestamp with time zone:true,"
            + "etat$session.vue:timestamp with time zone:true' THEN 'les colonnes de l''etat ne sont pas celles du schema'"
            + " WHEN colonnes.droits <> 0 OR droits.de_trop <> 0 OR droits.ecrits IS DISTINCT FROM"
            + " 'etat$appareil:DELETE,etat$appareil:INSERT,etat$appareil:SELECT,etat$appareil:UPDATE,"
            + "etat$cle:INSERT,etat$cle:SELECT,"
            + "etat$compte:DELETE,etat$compte:INSERT,etat$compte:SELECT,etat$compte:UPDATE,"
            + "etat$session:DELETE,etat$session:INSERT,etat$session:SELECT,etat$session:UPDATE'"
            + " THEN 'les droits sur les tables de l''etat ne sont pas ceux du schema'"
            + " WHEN EXISTS (SELECT 1 FROM pg_roles AS r, t WHERE NOT r.rolsuper AND left(r.rolname::text, 3) <> 'pg_'"
            + " AND r.oid NOT IN (SELECT prop.oid FROM prop) AND r.oid NOT IN (SELECT cote.oid FROM cote)"
            + " AND has_table_privilege(r.oid, t.num, 'SELECT, INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER'))"
            + " THEN 'un autre role a un droit sur une table de l''etat'"
            + " WHEN EXISTS (SELECT 1 FROM cote JOIN autres ON autres.oid = cote.oid WHERE cote.oid NOT IN (SELECT prop.oid FROM prop))"
            + " THEN 'un role est du cote de l''etat et de celui de l''application ou du badge'"
            + " WHEN (SELECT count(*) FROM pg_policy AS p JOIN t ON t.num = p.polrelid) <> 4 OR EXISTS (SELECT 1 FROM pg_policy AS p"
            + " JOIN t ON t.num = p.polrelid WHERE p.polname <> 'etat$1' OR p.polcmd <> '*' OR NOT p.polpermissive"
            + " OR p.polroles <> ARRAY[x.etat]) THEN 'les politiques de l''etat ne sont pas celles du schema'"
            + " WHEN EXISTS (SELECT 1 FROM pg_trigger AS g JOIN t ON t.num = g.tgrelid WHERE NOT g.tgisinternal)"
            + " OR EXISTS (SELECT 1 FROM pg_rewrite AS w JOIN t ON t.num = w.ev_class)"
            + " OR EXISTS (SELECT 1 FROM pg_inherits AS h JOIN t ON t.num IN (h.inhrelid, h.inhparent))"
            + " THEN 'un declencheur, une regle ou un heritage est pose sur une table de l''etat'"
            + " ELSE '' END FROM x, droits, colonnes";

    static final String SQL_POSER_LA_CLE = "INSERT INTO public.\"etat$cle\" (seule, cle) VALUES (true, ?) ON CONFLICT (seule) DO NOTHING";
    static final String SQL_LIRE_LA_CLE = "SELECT cle FROM public.\"etat$cle\"";

    /** Un seul à la fois par identité (ou par adresse), sur toute la base ; deux entiers : jamais le verrou des serveurs. */
    static final String SQL_VERROU_DE_L_ETAT = "SELECT pg_advisory_xact_lock(780964172, hashtext(?))";

    /** Une session vit : aucune échéance atteinte, et l'heure n'est pas avant son dernier usage. Paramètres : les durées, en ms. */
    private static final String VIT = "(ouverte > clock_timestamp() - ? * interval '1 millisecond'"
            + " AND vue > clock_timestamp() - ? * interval '1 millisecond' AND vue <= clock_timestamp())";

    static final String SQL_EVINCER_LES_SESSIONS = "DELETE FROM public.\"etat$session\" WHERE identite = ? AND empreinte NOT IN (SELECT"
            + " empreinte FROM public.\"etat$session\" WHERE identite = ? AND " + VIT + " ORDER BY ouverte DESC, empreinte LIMIT ?)";
    static final String SQL_OUVRIR_UNE_SESSION = "INSERT INTO public.\"etat$session\" (empreinte, identite, ouverte, vue)"
            + " SELECT ?, ?, h.t, h.t FROM (SELECT clock_timestamp() AS t OFFSET 0) AS h";
    static final String SQL_CHERCHER_UNE_SESSION = "SELECT identite FROM public.\"etat$session\" WHERE empreinte = ? AND " + VIT;
    /**
     * La même, et un usage : `vue` n'est réécrite que si elle a vieilli d'un dixième de l'inactivité, donc une session
     * se ferme un peu tôt, jamais tard. Une session fermée entre la lecture et l'écriture n'est pas recréée.
     */
    static final String SQL_USER_D_UNE_SESSION = "WITH s AS (SELECT identite, vue FROM public.\"etat$session\" WHERE empreinte = ? AND "
            + VIT + "), u AS (UPDATE public.\"etat$session\" SET vue = clock_timestamp() WHERE empreinte = ?"
            + " AND vue < clock_timestamp() - ? * interval '1 millisecond' AND EXISTS (SELECT 1 FROM s)) SELECT identite FROM s";
    static final String SQL_FERMER_UNE_SESSION = "DELETE FROM public.\"etat$session\" WHERE empreinte = ?";
    static final String SQL_FERMER_CELLES_DE = "DELETE FROM public.\"etat$session\" WHERE identite = ?";
    static final String SQL_TENIR_LES_SESSIONS = "LOCK TABLE public.\"etat$session\" IN SHARE ROW EXCLUSIVE MODE";
    static final String SQL_FERMER_TOUT = "WITH d AS (DELETE FROM public.\"etat$session\" RETURNING ouverte, vue)"
            + " SELECT count(*) FROM d WHERE " + VIT;
    static final String SQL_SESSIONS_OUVERTES = "SELECT count(*) FROM public.\"etat$session\" WHERE " + VIT;
    static final String SQL_DERNIER_USAGE = "SELECT (extract(epoch FROM vue) * 1000)::bigint FROM public.\"etat$session\" WHERE empreinte = ?";

    /**
     * Une place dans un compteur, en une instruction : la ligne est créée, ou, sous son verrou, ses instants encore dans la
     * fenêtre sont comptés et le nouveau ajouté s'il reste une place ; aucune ligne rendue : le plafond est atteint, et rien
     * n'est écrit. La validation est différée, qu'il reste une place ou non.
     */
    static final String SQL_PRENDRE_UNE_PLACE = "INSERT INTO public.\"etat$compte\" AS c (genre, cle, instants)"
            + " SELECT ?, ?, ARRAY[clock_timestamp()] FROM (SELECT set_config('synchronous_commit', 'off', true) AS s) AS d"
            + " ON CONFLICT (genre, cle) DO UPDATE SET instants = ARRAY(SELECT i FROM unnest(c.instants) AS i"
            + " WHERE i > clock_timestamp() - ? * interval '1 millisecond' ORDER BY i) || clock_timestamp()"
            + " WHERE (SELECT count(*) FROM unnest(c.instants) AS i WHERE i > clock_timestamp() - ? * interval '1 millisecond') < ?"
            + " RETURNING true";
    static final String SQL_PLACES_PRISES = "SELECT count(*) FROM public.\"etat$compte\" AS c, unnest(c.instants) AS i"
            + " WHERE c.genre = ? AND c.cle = ? AND i > clock_timestamp() - ? * interval '1 millisecond'";
    static final String SQL_COMPTES_SUIVIS = "SELECT count(*) FROM public.\"etat$compte\" AS c WHERE c.genre = ?"
            + " AND EXISTS (SELECT 1 FROM unnest(c.instants) AS i WHERE i > clock_timestamp() - ? * interval '1 millisecond')";
    static final String SQL_TRANSMETTRE = "UPDATE public.\"etat$compte\" SET cle = ? WHERE genre = 'appareil' AND cle = ?";

    private static final String APPAREIL_VIT = "(pose > clock_timestamp() - ? * interval '1 millisecond' AND pose <= clock_timestamp())";
    static final String SQL_APPAREIL_VALIDE = "SELECT true FROM public.\"etat$appareil\" WHERE empreinte = ? AND adresse = ? AND "
            + APPAREIL_VIT;
    static final String SQL_APPAREIL_CONNU = "SELECT true FROM public.\"etat$appareil\" WHERE empreinte = ? AND " + APPAREIL_VIT;
    static final String SQL_PRENDRE_UN_APPAREIL = "UPDATE public.\"etat$appareil\" SET prise = clock_timestamp() WHERE empreinte = ?"
            + " AND adresse = ? AND " + APPAREIL_VIT
            + " AND (prise IS NULL OR prise < clock_timestamp() - ? * interval '1 millisecond')";
    static final String SQL_RENDRE_UN_APPAREIL = "UPDATE public.\"etat$appareil\" SET prise = NULL WHERE empreinte = ?";
    static final String SQL_EVINCER_LES_APPAREILS = "DELETE FROM public.\"etat$appareil\" WHERE adresse = ? AND empreinte NOT IN (SELECT"
            + " empreinte FROM public.\"etat$appareil\" WHERE adresse = ? AND " + APPAREIL_VIT + " ORDER BY pose DESC, empreinte LIMIT ?)";
    static final String SQL_POSER_UN_APPAREIL = "INSERT INTO public.\"etat$appareil\" (empreinte, adresse, pose)"
            + " VALUES (?, ?, clock_timestamp())";
    static final String SQL_RETIRER_UN_APPAREIL = "DELETE FROM public.\"etat$appareil\" WHERE empreinte = ?";
    static final String SQL_APPAREILS_POSES = "SELECT count(*) FROM public.\"etat$appareil\" WHERE " + APPAREIL_VIT;

    /** Le ménage : ce qui ne sert plus, 1 000 lignes au plus par table, sans attendre une ligne tenue par un autre. */
    static final String SQL_MENAGE_DES_SESSIONS = "DELETE FROM public.\"etat$session\" WHERE ctid = ANY (ARRAY(SELECT ctid"
            + " FROM public.\"etat$session\" WHERE NOT " + VIT + " LIMIT 1000 FOR UPDATE SKIP LOCKED))";
    static final String SQL_MENAGE_DES_COMPTES = "DELETE FROM public.\"etat$compte\" WHERE ctid = ANY (ARRAY(SELECT ctid"
            + " FROM public.\"etat$compte\" WHERE instants[cardinality(instants)] < clock_timestamp() - interval '1 hour'"
            + " LIMIT 1000 FOR UPDATE SKIP LOCKED))";
    static final String SQL_MENAGE_DES_APPAREILS = "DELETE FROM public.\"etat$appareil\" WHERE ctid = ANY (ARRAY(SELECT ctid"
            + " FROM public.\"etat$appareil\" WHERE NOT " + APPAREIL_VIT + " LIMIT 1000 FOR UPDATE SKIP LOCKED))";

    // ------------------------------------------------------------------ les connexions

    private final Base.Configuration configuration;
    private final String roleApplicatif;
    private final String roleDuBadge;
    private final Semaphore places = new Semaphore(CONNEXIONS, true);
    private final Deque<Connection> libres = new ArrayDeque<>();
    /** Combien de connexions un travail tient en ce moment : elles peuvent revenir ; sous le verrou de `libres`. */
    private int tenues;
    private final SecureRandom alea = new SecureRandom();
    private final Attentes.Disjoncteur disjoncteur;
    private volatile byte[] cle;
    private boolean ferme;

    /** Pour les bancs : une pause à lui. */
    Etat(Base.Configuration configuration, String roleApplicatif, String roleDuBadge) throws Hote.Refuse {
        this(configuration, roleApplicatif, roleDuBadge, new Attentes.Disjoncteur());
    }

    /**
     * Ouvre et contrôle la première connexion, et prend la clé des cookies (tirée par le premier serveur de la base, relue
     * par les autres). Refuse au moindre écart : le serveur ne démarre pas. `disjoncteur` : la pause de l'hôte.
     */
    Etat(Base.Configuration configuration, String roleApplicatif, String roleDuBadge, Attentes.Disjoncteur disjoncteur)
            throws Hote.Refuse {
        this.disjoncteur = disjoncteur;
        this.configuration = configuration;
        this.roleApplicatif = roleApplicatif;
        this.roleDuBadge = roleDuBadge;
        try {
            libres.push(uneConnexion());
        } catch (SQLException e) {
            throw new Hote.Refuse("la base ne repond pas, ou refuse la connexion de l'etat partage (SQLSTATE "
                    + Hote.texte(String.valueOf(e.getSQLState())) + ") : l'hote refuse de demarrer");
        } catch (Panne e) {
            throw new Hote.Refuse(e.getMessage() + " : l'hote refuse de demarrer");
        }
    }

    private Connection uneConnexion() throws SQLException {
        Connection c = Base.ouvrir(configuration, DELAI_D_OUVERTURE, 1L << 20);
        boolean bonne = false;
        java.util.concurrent.ScheduledFuture<?> garde = Attentes.garder(GARDE_D_OUVERTURE, () -> Base.fermer(c));
        try {
            c.setNetworkTimeout(Runnable::run, (int) DELAI_D_OUVERTURE);
            Object ecart = lire(c, SQL_CONTROLE_DE_L_ETAT, roleApplicatif + "_etat", roleApplicatif, roleDuBadge);
            if (!"".equals(ecart)) {
                throw new Panne("l'etat partage n'est pas celui du schema (" + Hote.texte(String.valueOf(ecart)) + ")");
            }
            byte[] tiree = new byte[32];
            alea.nextBytes(tiree);
            ecrire(c, SQL_POSER_LA_CLE, tiree);
            if (!(lire(c, SQL_LIRE_LA_CLE) instanceof byte[] lue) || lue.length != 32) {
                throw new Panne("la cle des cookies manque");
            }
            cle = lue;
            lire(c, SQL_DELAI_DE_L_ETAT, Long.toString(DELAI));
            // Le délai de la base d'abord (une instruction annulée), celui du réseau ensuite (une base qui ne répond plus).
            c.setNetworkTimeout(Runnable::run, (int) (DELAI + DELAI / 2));
            bonne = true;
            return c;
        } finally {
            garde.cancel(false);
            if (!bonne) {
                Base.fermer(c);
            }
        }
    }

    /** Une connexion pour un travail : une libre, sinon une neuve. */
    private Connection prendre(long fin) throws SQLException, InterruptedException {
        synchronized (libres) {
            while (true) {
                if (ferme) {
                    throw new Panne(MUET + " (l'hote s'arrete)");
                }
                Connection c = libres.poll();
                if (c != null) {
                    tenues++;
                    return c;
                }
                if (disjoncteur.tenter()) {
                    break;
                }
                long reste = (fin - System.nanoTime() + 999_999) / 1_000_000;
                if (tenues == 0 || reste <= 0) {
                    throw new Panne(Hote.BASE_EN_PAUSE);
                }
                libres.wait(reste);
            }
        }
        Connection c = rouvrir();
        synchronized (libres) {
            tenues++;
        }
        return c;
    }

    /** Une connexion de plus, que le disjoncteur vient de permettre ; un écart du schéma n'est pas une panne. */
    private Connection rouvrir() throws SQLException {
        Connection c;
        try {
            c = uneConnexion();
        } catch (SQLException e) {
            if (Base.passagere(e.getSQLState())) {
                disjoncteur.manquee();
            }
            throw e;
        }
        disjoncteur.faite();
        return c;
    }

    /**
     * Joue ce travail sur une connexion libre, seul sur elle ; `transaction` : ses instructions ensemble, validées à la fin.
     * Toute erreur ferme la connexion (la transaction en cours est annulée) et lève Panne ; la suivante en rouvre une.
     */
    private <T> T jouer(boolean transaction, Travail<T> travail) {
        // DELAI pour les deux attentes ensemble : une place, puis, pendant la pause, une connexion.
        long fin = System.nanoTime() + DELAI * 1_000_000L;
        try {
            if (!places.tryAcquire(DELAI, TimeUnit.MILLISECONDS)) {
                throw new Panne(MUET + " (aucune connexion libre)");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Panne(MUET + " (interrompu)");
        }
        Connection c = null;
        boolean saine = false;
        java.util.concurrent.ScheduledFuture<?> garde = null;
        try {
            c = prendre(fin);
            Connection prise = c;
            garde = Attentes.garder(GARDE, () -> Base.fermer(prise));
            if (c.getAutoCommit() == transaction) {
                c.setAutoCommit(!transaction);
            }
            T rendu = travail.faire(c);
            if (transaction) {
                c.commit();
            }
            saine = true;
            return rendu;
        } catch (SQLException e) {
            throw new Panne(MUET + " (SQLSTATE " + Hote.texte(String.valueOf(e.getSQLState())) + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Panne(MUET + " (interrompu)");
        } finally {
            if (garde != null) {
                garde.cancel(false);
            }
            boolean gardee = false;
            if (c != null) {
                synchronized (libres) {
                    tenues--;
                    if (saine && !ferme) {
                        libres.push(c);
                        gardee = true;
                    }
                    // Rendue, ou perdue : qui l'attend le sait tout de suite.
                    libres.notifyAll();
                }
            }
            if (!gardee && c != null) {
                Base.fermer(c);
            }
            places.release();
        }
    }

    void fermer() {
        synchronized (libres) {
            ferme = true;
            for (Connection c : libres) {
                Base.fermer(c);
            }
            libres.clear();
            libres.notifyAll();
        }
    }

    private static PreparedStatement preparer(Connection c, String sql, Object... valeurs) throws SQLException {
        PreparedStatement p = c.prepareStatement(sql);
        try {
            for (int k = 0; k < valeurs.length; k++) {
                if (valeurs[k] instanceof byte[] o) {
                    p.setBytes(k + 1, o);
                } else if (valeurs[k] instanceof String s) {
                    p.setString(k + 1, s);
                } else if (valeurs[k] instanceof Long n) {
                    p.setLong(k + 1, n);
                } else {
                    p.setObject(k + 1, valeurs[k]);
                }
            }
            return p;
        } catch (SQLException | RuntimeException e) {
            p.close();
            throw e;
        }
    }

    private static int ecrire(Connection c, String sql, Object... valeurs) throws SQLException {
        try (PreparedStatement p = preparer(c, sql, valeurs)) {
            return p.executeUpdate();
        }
    }

    /** La première colonne de la première ligne, ou null. */
    private static Object lire(Connection c, String sql, Object... valeurs) throws SQLException {
        try (PreparedStatement p = preparer(c, sql, valeurs); ResultSet r = p.executeQuery()) {
            return r.next() ? r.getObject(1) : null;
        }
    }

    private int ecrireSeul(String sql, Object... valeurs) {
        return jouer(false, c -> ecrire(c, sql, valeurs));
    }

    private Object lireSeul(String sql, Object... valeurs) {
        return jouer(false, c -> lire(c, sql, valeurs));
    }

    private static int nombre(Object o) {
        return ((Number) o).intValue();
    }

    // ------------------------------------------------------------------ les cookies signés

    private static final String SESSION = "session";
    private static final String CONTRE = "contre";
    private static final String APPAREIL = "appareil";

    /** Le HMAC-SHA256 de ce jeton pour cet usage, en base64url (43 caractères) : trois usages, jamais la même valeur. */
    private String signer(String usage, String jeton) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(cle, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(m.doFinal((usage + "\n" + jeton).getBytes(
                    StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HmacSHA256 indisponible dans ce JDK");
        }
    }

    private String tirer() {
        byte[] o = new byte[Sessions.OCTETS_D_UN_JETON];
        alea.nextBytes(o);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(o);
    }

    /** Le jeton de ce cookie si sa signature est la nôtre, sinon null ; la base n'est pas touchée. */
    private String verifier(String usage, String cookie) {
        int n = Sessions.CARACTERES_D_UN_JETON;
        if (cookie == null || cookie.length() != 2 * n || !Sessions.bienForme(cookie.substring(0, n))
                || !Sessions.bienForme(cookie.substring(n))) {
            return null;
        }
        String jeton = cookie.substring(0, n);
        return egaux(signer(usage, jeton), cookie.substring(n)) ? jeton : null;
    }

    private static boolean egaux(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII), b.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] empreinte(String jeton) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(jeton.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible dans ce JDK");
        }
    }

    // ------------------------------------------------------------------ les quatre magasins

    Sessions sessions(Duration absolue, Duration inactivite, int parUtilisateur) {
        return new SessionsEnBase(this, absolue, inactivite, parUtilisateur);
    }

    Hote.Quota quota(String genre, int plafond, long fenetre) {
        return new QuotaEnBase(this, genre, plafond, fenetre);
    }

    Hote.Limiteur limiteur(int parAdresse, int enTout, long fenetre, long absolue, long inactivite) {
        return new LimiteurEnBase(this, parAdresse, enTout, fenetre, absolue, inactivite);
    }

    Hote.Appareils appareils() {
        return new AppareilsEnBase(this);
    }

    private static long monotone() {
        return System.nanoTime() / 1_000_000L;
    }

    private boolean prendreUnePlace(String genre, String cleDuCompte, long fenetre, long plafond) {
        return lireSeul(SQL_PRENDRE_UNE_PLACE, genre, cleDuCompte, fenetre, fenetre, plafond) != null;
    }

    /**
     * une inscription, une ligne pour toute la base, du genre `essai` : ses autres clés sont des empreintes de 64
     * chiffres, jamais ce mot. Un genre à elle aurait changé la contrainte de la table, donc demandé une migration.
     */
    static final String CLE_DES_INSCRIPTIONS = "inscriptions";

    boolean uneInscription(int plafond, long fenetre) {
        return prendreUnePlace("essai", CLE_DES_INSCRIPTIONS, fenetre, plafond);
    }

    /**
     * Les sessions dans la base : toutes les méthodes de Sessions, redéfinies (ET01 le contrôle) ; rien de sa mémoire
     * ne sert. Aucun plafond en tout : il protégeait la mémoire, et 200 comptes suffisaient à fermer la porte à tous.
     */
    static final class SessionsEnBase extends Sessions {
        private final Etat etat;
        private final long absolue;
        private final long inactivite;
        private final int parUtilisateur;

        private SessionsEnBase(Etat etat, Duration absolue, Duration inactivite, int parUtilisateur) {
            super(Clock.systemUTC(), absolue, inactivite, parUtilisateur, 1);
            this.etat = etat;
            this.absolue = absolue.toMillis();
            this.inactivite = inactivite.toMillis();
            this.parUtilisateur = parUtilisateur;
        }

        @Override
        boolean pleine() {
            return false;
        }

        @Override
        Ouverture ouvrir(UUID identite) {
            if (identite == null) {
                throw new IllegalArgumentException("identite absente (null)");
            }
            String jeton = etat.tirer();
            etat.jouer(true, c -> {
                lire(c, SQL_VERROU_DE_L_ETAT, identite.toString());
                ecrire(c, SQL_EVINCER_LES_SESSIONS, identite, identite, absolue, inactivite, parUtilisateur - 1L);
                return ecrire(c, SQL_OUVRIR_UNE_SESSION, empreinte(jeton), identite);
            });
            return new Ouverture(jeton + etat.signer(SESSION, jeton), etat.signer(CONTRE, jeton));
        }

        /** Le badge de ce jeton (sans sa signature), ou null ; `usage` : son dernier usage repoussé. */
        private Badge vivante(String jeton, boolean usage) {
            byte[] e = empreinte(jeton);
            Object identite = usage ? etat.lireSeul(SQL_USER_D_UNE_SESSION, e, absolue, inactivite, e, inactivite / 10)
                    : etat.lireSeul(SQL_CHERCHER_UNE_SESSION, e, absolue, inactivite);
            return identite == null ? null : Badge.deLaBase(this, jeton, (UUID) identite);
        }

        @Override
        Badge trouver(String cookie) {
            String jeton = etat.verifier(SESSION, cookie);
            return jeton == null ? null : vivante(jeton, true);
        }

        @Override
        Badge chercher(String cookie) {
            String jeton = etat.verifier(SESSION, cookie);
            return jeton == null ? null : vivante(jeton, false);
        }

        @Override
        boolean jetonValide(Badge badge, String contre) {
            String jeton = badge == null ? null : badge.jetonPour(this);
            return jeton != null && bienForme(contre) && egaux(etat.signer(CONTRE, jeton), contre) && vivante(jeton, true) != null;
        }

        @Override
        String jetonDe(Badge badge) {
            String jeton = badge == null ? null : badge.jetonPour(this);
            return jeton == null || vivante(jeton, true) == null ? null : etat.signer(CONTRE, jeton);
        }

        @Override
        boolean fermer(Badge badge) {
            String jeton = badge == null ? null : badge.jetonPour(this);
            return jeton != null && etat.ecrireSeul(SQL_FERMER_UNE_SESSION, empreinte(jeton)) == 1;
        }

        @Override
        int fermerToutesDe(UUID identite) {
            if (identite == null) {
                throw new IllegalArgumentException("identite absente (null)");
            }
            // Le verrou d'ouvrir : une ouverture déjà commencée finit avant, et sa session est fermée avec les autres.
            return etat.jouer(true, c -> {
                lire(c, SQL_VERROU_DE_L_ETAT, identite.toString());
                return ecrire(c, SQL_FERMER_CELLES_DE, identite);
            });
        }

        @Override
        int fermerTout() {
            // La table tenue : une ouverture en cours finit avant, aucune ne commence.
            return etat.jouer(true, c -> {
                ecrire(c, SQL_TENIR_LES_SESSIONS);
                return nombre(lire(c, SQL_FERMER_TOUT, absolue, inactivite));
            });
        }

        @Override
        long dernierUsage(String cookie) {
            String jeton = etat.verifier(SESSION, cookie);
            Object vue = jeton == null ? null : etat.lireSeul(SQL_DERNIER_USAGE, empreinte(jeton));
            return vue == null ? -1 : ((Number) vue).longValue();
        }

        @Override
        int ouvertes() {
            return nombre(etat.lireSeul(SQL_SESSIONS_OUVERTES, absolue, inactivite));
        }
    }

    /** le quota d'un genre d'appels, par identité, exact pour tous les serveurs de la base ensemble. */
    static final class QuotaEnBase extends Hote.Quota {
        private final Etat etat;
        private final String genre;
        private final long plafond;
        private final long fenetre;

        private QuotaEnBase(Etat etat, String genre, int plafond, long fenetre) {
            super(Etat::monotone, plafond, fenetre);
            this.etat = etat;
            this.genre = genre;
            this.plafond = plafond;
            this.fenetre = fenetre;
        }

        @Override
        boolean aDeLaPlace(UUID identite) {
            return de(identite) < plafond;
        }

        @Override
        boolean essayer(UUID identite) {
            return etat.prendreUnePlace(genre, identite.toString(), fenetre, plafond);
        }

        @Override
        int de(UUID identite) {
            return nombre(etat.lireSeul(SQL_PLACES_PRISES, genre, identite.toString(), fenetre));
        }

        @Override
        int suivies() {
            return nombre(etat.lireSeul(SQL_COMPTES_SUIVIS, genre, fenetre));
        }
    }

    /**
     * les essais par compte, et ceux par jeton d'appareil, dans la base. Les deux plafonds en tout restent dans la
     * mémoire de chaque serveur. Un essai refusé par la base rend sa place en mémoire.
     */
    static final class LimiteurEnBase extends Hote.Limiteur {
        private final Etat etat;
        private final long parAdresse;
        private final long fenetre;
        private final long absolue;
        private final long inactivite;
        private long dernierMenage = monotone();

        private LimiteurEnBase(Etat etat, int parAdresse, int enTout, long fenetre, long absolue, long inactivite) {
            super(Etat::monotone, parAdresse, enTout, fenetre);
            this.etat = etat;
            this.parAdresse = parAdresse;
            this.fenetre = fenetre;
            this.absolue = absolue;
            this.inactivite = inactivite;
        }

        @Override
        boolean essayer(String cleDeLAdresse) {
            return essayer("essai", cleDeLAdresse, false);
        }

        @Override
        boolean essayerParLAppareil(String appareil) {
            return essayer("appareil", appareil, true);
        }

        private boolean essayer(String genre, String cleDuCompte, boolean appareil) {
            Long place = reserverEnTout(appareil);
            if (place == null) {
                return false;
            }
            boolean admis = false;
            try {
                menage();
                admis = etat.prendreUnePlace(genre, cleDuCompte, fenetre, parAdresse);
                return admis;
            } finally {
                if (!admis) {
                    rendreEnTout(appareil, place);
                }
            }
        }

        @Override
        void transmettre(String ancienne, String neuve) {
            etat.ecrireSeul(SQL_TRANSMETTRE, neuve, ancienne);
        }

        @Override
        int suivies() {
            return nombre(etat.lireSeul(SQL_COMPTES_SUIVIS, "essai", fenetre));
        }

        /** Une fois par minute et par serveur, au plus : seules les connexions font naître ce qu'il retire. */
        private void menage() {
            long m = monotone();
            synchronized (this) {
                if (m - dernierMenage < ENTRE_DEUX_MENAGES) {
                    return;
                }
                dernierMenage = m;
            }
            menageTout();
        }

        void menageTout() {
            etat.ecrireSeul(SQL_MENAGE_DES_SESSIONS, absolue, inactivite);
            etat.ecrireSeul(SQL_MENAGE_DES_COMPTES);
            etat.ecrireSeul(SQL_MENAGE_DES_APPAREILS, Hote.Appareils.DUREE);
        }
    }

    /**
     * Un jeton n'aide qu'une connexion à la fois, sur tous les serveurs ; si le serveur qui l'a pris tombe, il se
     * reprend après PRISE. Aucun plafond en tout : PAR_ADRESSE par compte.
     */
    static final class AppareilsEnBase extends Hote.Appareils {
        private final Etat etat;

        private AppareilsEnBase(Etat etat) {
            super(Clock.systemUTC(), Etat::monotone);
            this.etat = etat;
        }

        private String forme(String cookie) {
            return etat.verifier(APPAREIL, cookie) == null ? null : Hote.Appareils.empreinte(cookie);
        }

        @Override
        String valide(String cookie, String adresse) {
            String e = adresse == null ? null : forme(cookie);
            return e != null && etat.lireSeul(SQL_APPAREIL_VALIDE, e, adresse, DUREE) != null ? e : null;
        }

        @Override
        String prendre(String cookie, String adresse) {
            String e = adresse == null ? null : forme(cookie);
            return e != null && etat.ecrireSeul(SQL_PRENDRE_UN_APPAREIL, e, adresse, DUREE, PRISE) == 1 ? e : null;
        }

        @Override
        void rendre(String empreinte) {
            if (empreinte == null) {
                return;
            }
            try {
                etat.ecrireSeul(SQL_RENDRE_UN_APPAREIL, empreinte);
            } catch (Panne e) {
                // La connexion est déjà jugée : son issue ne change pas ; la prise tombe d'elle-même (PRISE).
            }
        }

        @Override
        boolean connu(String cookie) {
            String e = forme(cookie);
            return e != null && etat.lireSeul(SQL_APPAREIL_CONNU, e, DUREE) != null;
        }

        @Override
        String poser(String adresse) {
            String jeton = etat.tirer();
            String cookie = jeton + etat.signer(APPAREIL, jeton);
            etat.jouer(true, c -> {
                lire(c, SQL_VERROU_DE_L_ETAT, adresse);
                ecrire(c, SQL_EVINCER_LES_APPAREILS, adresse, adresse, DUREE, PAR_ADRESSE - 1L);
                return ecrire(c, SQL_POSER_UN_APPAREIL, Hote.Appareils.empreinte(cookie), adresse);
            });
            return cookie;
        }

        @Override
        void retirer(String empreinte) {
            etat.ecrireSeul(SQL_RETIRER_UN_APPAREIL, empreinte);
        }

        @Override
        int poses() {
            return nombre(etat.lireSeul(SQL_APPAREILS_POSES, DUREE));
        }
    }
}
