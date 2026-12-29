import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * - il n'écoute que sur 127.0.0.1 (l'adresse est écrite en octets, jamais tirée d'un nom), sur un port non privilégié ;
 *   aucun réglage du système ni du pare-feu n'est touché ;
 * - LECTEURS connexions à la fois, Hote.APPELS appels à la fois, une requête par connexion (`Connection: close`),
 *   une tête de requête d'au plus TETE_MAX octets (414 si la ligne de requête n'y tient pas, 431 sinon), lue en au
 *   plus DELAI_DE_LA_TETE ms (408), plus une lecture de DELAI_D_UNE_LECTURE ms au plus, puis contrôlée en un temps
 *   linéaire dans sa taille (aucun en-tête n'est lu par une expression régulière) ;
 * - l'issue de l'appel donne le code : `rend` 200 (le JSON du module), `refus` 400, `malade` 503, toute autre 500 ;
 * - la réponse entière s'écrit en au plus Hote.DELAI_D_ECRITURE ms : un client qui ne lit pas la sienne, ou trop
 *   lentement, voit sa connexion rompue, et le serveur sert le suivant (envoyer).
 *
 * Ligne de commande : voir usage().
 *
 * - les trois routes fixes de l'hôte, cherchées AVANT celles du module, par égalité exacte de la méthode et de la
 *   cible entière : `POST /badge/login`, `POST /badge/logout`, `GET /badge` ; aucune autre route de l'hôte ;
 * - une connexion refusée (causes 1 à 4) reçoit une seule réponse, octet pour octet, après une durée plancher
 *   (PLANCHER_D_UN_REFUS) ; 429 pour le limiteur et le plafond des sessions seulement (condition 3) ;
 * - le cookie de session et le cookie d'appareil : lus strictement (un seul en-tête `Cookie`, notre nom une fois
 *   au plus, un nom qui n'en diffère que par la casse : 400) ; `Set-Cookie` sur la seule réponse d'une connexion,
 *   l'effacement `Max-Age=0` à la déconnexion ; en mode de développement local, explicite et affiché, des noms
 *   sans préfixe et sans `Secure` ;
 * - la ligne de commande lit son entrée standard (Serveur.commander) : `fermer <adresse>` et `fermer tout` ferment
 *   les sessions d'un compte, ou toutes ; aucune requête ne le peut ;
 * - un journal dont une écriture a échoué : toute requête d'une route du module qui écrit est refusée (503)
 *   jusqu'au redémarrage, et une seule ligne d'alerte le dit sur le flux d'erreur (System.err en ligne de
 *   commande).
 * - un délai de DELAI_DU_PREMIER_OCTET ms pour le premier octet d'une connexion. Une route `connected` d'un module
 *   sans ligne `badge` n'est jamais servie : 401, comme avant.
 */
final class Serveur implements AutoCloseable {

    /** La plus grande tête de requête (ligne de requête et en-têtes), en octets. */
    static final int TETE_MAX = 8192;
    /** Le temps donné au client pour envoyer toute sa tête, en millisecondes. */
    static final long DELAI_DE_LA_TETE = 5000;
    /** Le temps d'une lecture du réseau, en millisecondes : la tête se lit en plusieurs, jusqu'à DELAI_DE_LA_TETE. */
    static final int DELAI_D_UNE_LECTURE = 500;
    /** Le plus d'octets d'une réponse donnés au système en une fois (envoyer). */
    private static final int MORCEAU_D_UNE_REPONSE = 16_384;
    /** La pause avant de réessayer quand les tampons du système sont pleins, en millisecondes (envoyer). */
    private static final long PAUSE_D_ECRITURE = 2;
    /**
     * Ils n'appellent le module que par Hote, qui joue Hote.APPELS appels à la fois : un client lent tient un lecteur,
     * jamais un appel.
     */
    static final int LECTEURS = Hote.LECTEURS;
    /** les connexions acceptées qui attendent un lecteur ; au-delà, 503 tout de suite, sans rien lire. */
    static final int FILE = 64;
    /** Les connexions que le système garde le temps que le fil d'accueil les prenne : lui ne sert rien, il ne tarde pas. */
    static final int FILE_D_ATTENTE = 128;
    /**
     * le temps, en ms, avant de fermer une connexion refusée sans être lue. La fermer tout de suite, avec les octets
     * de sa requête non lus, enverrait un RST, qui peut effacer le 503 chez le client.
     */
    private static final long SURSIS = 250;
    /** Les connexions refusées gardées ouvertes à la fois, le temps de ce sursis ; au-delà, elles se ferment tout de suite. */
    private static final int SURSIS_A_LA_FOIS = 256;
    /**
     * Un échec seul (une connexion rompue avant d'être prise, un manque passager de ressources du système) n'arrête
     * plus son fil.
     */
    static final int ECHECS_D_ACCEPT = 10;
    private static final long PAUSE_D_ACCEPT = 100;
    /** le code de retour de la ligne de commande quand le serveur s'arrête seul, après avoir servi. */
    static final int CODE_TOMBE = 3;
    /** celui d'un serveur qui ne démarre pas, faute d'un tas assez grand (Hote.refusDuTas). */
    static final int CODE_TAS = 4;
    /** Les en-têtes de toute réponse qui ne changent jamais. */
    private static final String EN_TETES_FIXES = "Cache-Control: no-store\r\n"
            + "X-Content-Type-Options: nosniff\r\n"
            + "Content-Security-Policy: default-src 'none'; frame-ancestors 'none'\r\n"
            + "Cross-Origin-Resource-Policy: same-origin\r\n"
            + "Referrer-Policy: no-referrer\r\n";
    /** L'adresse d'écoute, en octets : 127.0.0.1, et elle seule. */
    private static final byte[] BOUCLE_LOCALE = {127, 0, 0, 1};

    /** pour un module avec badge : le temps donné au premier octet d'une connexion, en millisecondes. */
    static final long DELAI_DU_PREMIER_OCTET = 500;
    static final long PLANCHER_D_UN_REFUS = 1000;
    static final long PAS_D_UN_REFUS = 500;
    /** Les trois routes fixes de l'hôte, comparées par égalité exacte à la méthode et à la cible entière. */
    static final String CONNEXION = "POST /badge/login";
    static final String DECONNEXION = "POST /badge/logout";
    static final String JETON = "GET /badge";
    /** Unisson : la création d'un compte, servie seulement avec l'option `--inscriptions` (404 sinon). */
    static final String INSCRIPTION = "POST /badge/signup";
    /**
     * Unisson : les en-têtes d'un fichier de la page (Vitrine), à la place d'EN_TETES_FIXES. Rien ne vient d'un autre
     * site, aucun script ni style écrit dans la page, aucun formulaire envoyé par le navigateur, aucun cadre, et les
     * puits à XSS du DOM refusent un texte (`require-trusted-types-for`).
     */
    private static final String EN_TETES_D_UNE_PAGE = "Cache-Control: no-store\r\n"
            + "X-Content-Type-Options: nosniff\r\n"
            + "Content-Security-Policy: default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; font-src 'self';"
            + " connect-src 'self'; base-uri 'none'; form-action 'none'; object-src 'none'; frame-ancestors 'none';"
            + " require-trusted-types-for 'script'; trusted-types 'none'\r\n"
            + "Cross-Origin-Opener-Policy: same-origin\r\n"
            + "Cross-Origin-Resource-Policy: same-origin\r\n"
            + "Referrer-Policy: no-referrer\r\n";

    record Ouvertures(Vitrine page, Inscriptions inscriptions, Catalogue catalogue) {
        static final Ouvertures AUCUNE = new Ouvertures(null, null);

        Ouvertures(Vitrine page, Inscriptions inscriptions) {
            this(page, inscriptions, null);
        }
    }
    static final String EN_TETE_DU_JETON = "badge-jeton";
    static final long VIE_DE_L_APPAREIL = Hote.Appareils.DUREE / 1000;

    private final Hote hote;
    private final ServerSocket ecoute;
    private final int port;
    private final String hoteAttendu;
    private final String origineAttendue;
    /** Les méthodes du module (methodesDe), dans l'ordre de l'en-tête `Allow` d'un 405. */
    private final List<String> methodes;
    private final PrintStream journal;
    private final PrintStream alerte;
    private boolean alerteDonnee;
    /** Les lecteurs, tous du même nom ; `fil` est le premier (les essais en lancent parfois un seul). */
    private final Thread[] fils = new Thread[LECTEURS];
    private final Thread fil;
    /**
     *  le seul fil qui accepte ; il ne lit rien, il met en file ou il refuse. Les échecs d'accept() ne sont qu'à lui.
     */
    private final Thread accueil;
    private int echecs;
    private final Attentes.File<Arrivee> file = new Attentes.File<>(FILE);
    /** Les refus sans lecture, pour une ligne par seconde au plus au journal ; sous ce verrou. */
    private final Object refus = new Object();
    private long refusADire;
    private long derniereLigneDeRefus;
    private boolean unRefusDejaDit;
    private final java.util.concurrent.atomic.AtomicInteger enSursis = new java.util.concurrent.atomic.AtomicInteger();
    private volatile boolean ferme;
    /** le fil du serveur s'est arrêté seul (une `Error`, une exception imprévue, l'écoute perdue). */
    private volatile boolean tombe;
    private final boolean badge;
    private final boolean developpement;
    private final String nomDeLaSession;
    private final String nomDeLAppareil;
    private final String attributs;
    private final Vitrine page;
    private final Inscriptions inscriptions;
    private final Catalogue catalogue;

    private Serveur(Hote hote, ServerSocket ecoute, PrintStream journal, boolean developpement, PrintStream alerte,
            Ouvertures ouvertures) {
        this.page = ouvertures.page();
        this.inscriptions = ouvertures.inscriptions();
        this.catalogue = ouvertures.catalogue();
        this.hote = hote;
        this.ecoute = ecoute;
        this.port = ecoute.getLocalPort();
        this.hoteAttendu = "127.0.0.1:" + port;
        this.origineAttendue = "http://" + hoteAttendu;
        this.methodes = methodesDe(hote);
        this.journal = journal;
        this.alerte = alerte;
        this.badge = hote.aUnBadge();
        this.developpement = developpement;
        this.nomDeLaSession = developpement ? "badge" : "__Host-badge";
        this.nomDeLAppareil = developpement ? "appareil" : "__Host-appareil";
        this.attributs = developpement ? "; Path=/; HttpOnly; SameSite=Strict" : "; Path=/; Secure; HttpOnly; SameSite=Strict";
        for (int k = 0; k < LECTEURS; k++) {
            fils[k] = new Thread(() -> servir(this::boucle), "hote-http");
            fils[k].setDaemon(true);
        }
        this.accueil = new Thread(() -> servir(this::accueillir), "hote-accueil");
        this.accueil.setDaemon(true);
        this.fil = fils[0];
    }

    /** Sans rien ouvrir en plus ; EssaisHttp construit ainsi un serveur sur une écoute à lui. */
    private Serveur(Hote hote, ServerSocket ecoute, PrintStream journal, boolean developpement, PrintStream alerte) {
        this(hote, ecoute, journal, developpement, alerte, Ouvertures.AUCUNE);
    }

    /** Démarre le serveur hors du mode de développement local (demarrer(hote, port, journal, false)). */
    static Serveur demarrer(Hote hote, int port, PrintStream journal) throws IOException, Hote.Refuse {
        return demarrer(hote, port, journal, false);
    }

    /**
     * Démarre le serveur : refuse un module sans route servie en HTTP (sauf un module avec badge, dont les routes
     * fixes sont servies), un port privilégié, et toute adresse d'écoute autre que 127.0.0.1 (vérifiée après la
     * liaison). Port 0 : le système en choisit un (les essais). `developpement` : les cookies sans préfixe `__Host-`
     * ni `Secure`, pour un navigateur qui refuserait un cookie `Secure` sur http://127.0.0.1 ; refusé pour un module
     * sans badge ; écrit au journal dès le démarrage, jamais choisi en silence. L'alerte d'un journal en échec part
     * sur System.err (demarrer à cinq arguments).
     */
    static Serveur demarrer(Hote hote, int port, PrintStream journal, boolean developpement) throws IOException,
            Hote.Refuse {
        return demarrer(hote, port, journal, developpement, System.err);
    }

    /**
     * Démarre le serveur (demarrer à quatre arguments), l'alerte d'un journal en échec sur `alerte` (point 5 : une
     * seule ligne, la première fois qu'une écriture du journal se voit échouer ; la ligne de commande donne son flux
     * d'erreur).
     */
    static Serveur demarrer(Hote hote, int port, PrintStream journal, boolean developpement, PrintStream alerte)
            throws IOException, Hote.Refuse {
        return demarrer(hote, port, journal, developpement, alerte, Ouvertures.AUCUNE);
    }

    /**
     * Le même, avec ce que l'administrateur ouvre en plus (Unisson) : refusé si le module n'a pas de badge et que les
     * inscriptions sont demandées, ou si un fichier de la page porte l'adresse d'une route (la route la cacherait) ; le
     * catalogue, sans page, si une route du module ou un fichier commence comme les siennes, ou s'il est sur ce port-ci.
     */
    static Serveur demarrer(Hote hote, int port, PrintStream journal, boolean developpement, PrintStream alerte,
            Ouvertures ouvertures) throws IOException, Hote.Refuse {
        if (hote == null || journal == null || alerte == null) {
            throw new Hote.Refuse("hote, journal ou flux d'alerte absents (null)");
        }
        if (ouvertures.inscriptions() != null && !hote.aUnBadge()) {
            throw new Hote.Refuse("--inscriptions : ce module n'a pas de ligne badge, il n'a aucun compte");
        }
        if (ouvertures.page() != null) {
            for (String a : ouvertures.page().adresses()) {
                if (a.equals("/badge") || a.startsWith("/badge/") || hote.cibleDe("GET " + a) != null) {
                    throw new Hote.Refuse("page : " + Hote.texte(a) + " est aussi l'adresse d'une route");
                }
            }
        }
        if (ouvertures.catalogue() != null) {
            if (ouvertures.page() == null) {
                throw new Hote.Refuse("--catalogue : il ne sert qu'a une page (--page)");
            }
            for (String a : ouvertures.page().adresses()) {
                if (a.startsWith("/api/")) {
                    throw new Hote.Refuse("page : " + Hote.texte(a) + " est aussi une adresse du catalogue");
                }
            }
        }
        boolean servie = hote.aUnBadge();
        for (String nom : hote.routes().keySet()) {
            if (ouvertures.catalogue() != null && nom.contains(" /api")) {
                throw new Hote.Refuse("--catalogue : ce module a deja une route qui commence par /api");
            }
            servie |= "http".equals(hote.serviceDe(nom));
        }
        if (!servie) {
            throw new Hote.Refuse("aucune route de ce module n'a d'export HTTP : le recompiler avec l'option --http");
        }
        if (developpement && !hote.aUnBadge()) {
            throw new Hote.Refuse("--developpement-local : ce module n'a pas de ligne badge, il n'a aucun cookie");
        }
        if (!hote.manifesteParEmpreinte()) {
            throw new Hote.Refuse("ce module a ete charge sans --empreinte-du-manifeste : elle est obligatoire pour servir"
                    + ", donnee hors du dossier du module");
        }
        if (port != 0 && (port < 1024 || port > 65535)) {
            throw new Hote.Refuse("port " + port + " : de 1024 a 65535 (aucun port privilegie), ou 0");
        }
        if (hote.aUnBadge() && !hote.etatPret()) {
            throw new Hote.Refuse("l'etat partage n'est pas ouvert : un module avec badge ne se sert pas avec des sessions en"
                    + " memoire");
        }
        // Par un canal : ses connexions en ont un aussi, sans lequel une écriture n'a pas de délai (envoyer).
        ServerSocket s = ServerSocketChannel.open().socket();
        try {
            s.bind(new InetSocketAddress(InetAddress.getByAddress(BOUCLE_LOCALE), port), FILE_D_ATTENTE);
            InetAddress a = s.getInetAddress();
            if (a == null || !java.util.Arrays.equals(a.getAddress(), BOUCLE_LOCALE)) {
                throw new Hote.Refuse("le serveur n'ecoute pas sur 127.0.0.1 : il s'arrete");
            }
            if (ouvertures.catalogue() != null && ouvertures.catalogue().port() == s.getLocalPort()) {
                throw new Hote.Refuse("--catalogue : c'est le port de ce serveur, il se demanderait a lui-meme");
            }
        } catch (IOException | Hote.Refuse | RuntimeException e) {
            s.close();
            throw e;
        }
        Serveur v = new Serveur(hote, s, journal, developpement, alerte, ouvertures);
        if (developpement) {
            synchronized (journal) {
                journal.println("MODE DE DEVELOPPEMENT LOCAL : cookies " + v.nomDeLaSession + " et "
                        + v.nomDeLAppareil + ", sans prefixe __Host- ni Secure, sur 127.0.0.1 seulement : jamais hors de"
                        + " cette machine");
                v.journalEnEchec();
            }
        }
        v.lancer();
        return v;
    }

    /** Lance les lecteurs, puis l'accueil ; si un fil ne part pas (plus de mémoire), aucun ne sert et l'écoute est fermée. */
    private void lancer() {
        try {
            for (Thread f : fils) {
                f.start();
            }
            accueil.start();
        } catch (Error e) {
            ferme = true;
            fermerLEcoute();
            throw e;
        }
    }

    int port() {
        return port;
    }

    /**
     * Les méthodes qu'un module sert : `GET` toujours, puis `POST` si l'une de ses routes crée (`POST /...`) ou si le
     * module a une ligne `badge` (la connexion et la déconnexion), `PATCH` si l'une modifie, `DELETE` si l'une
     * supprime (`DELETE /...`) ; le compilateur n'écrit pas d'autre méthode, l'hôte n'en charge pas d'autre.
     */
    static List<String> methodesDe(Hote hote) {
        boolean cree = hote.aUnBadge();
        boolean modifie = false;
        boolean supprime = false;
        for (String nom : hote.routes().keySet()) {
            modifie |= nom.startsWith("PATCH /");
            cree |= nom.startsWith("POST /");
            supprime |= nom.startsWith("DELETE /");
        }
        List<String> m = new ArrayList<>(List.of("GET"));
        if (cree) {
            m.add("POST");
        }
        if (modifie) {
            m.add("PATCH");
        }
        if (supprime) {
            m.add("DELETE");
        }
        return List.copyOf(m);
    }

    /** L'adresse où le serveur écoute, telle que le système la donne (127.0.0.1). */
    InetAddress adresse() {
        return ecoute.getInetAddress();
    }

    @Override
    public void close() {
        ferme = true;
        fermerLEcoute();
        renvoyerLaFile();
        long fin = System.nanoTime() + 1_000_000L * (Attentes.DELAI + Hote.TEMPS_PLAFOND + 2 * Hote.GRACE + Hote.DELAI_D_ECRITURE);
        try {
            accueil.join(Math.max(1, (fin - System.nanoTime()) / 1_000_000L));
            for (Thread f : fils) {
                f.join(Math.max(1, (fin - System.nanoTime()) / 1_000_000L));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Attend la fin du serveur (la ligne de commande), sans limite. */
    void attendre() throws InterruptedException {
        accueil.join();
        for (Thread f : fils) {
            f.join();
        }
    }

    /** Vrai si le serveur s'est arrêté sans qu'on le lui demande. */
    boolean tombe() {
        return tombe;
    }

    /**
     * un fil du serveur (un lecteur, l'accueil) ; ce qui en arrête un les arrête tous, chacun après la requête qu'il
     * sert. Ce qui sort de `traiter` (une `Error` hors d'un appel de module : la lecture, le contrôle, le journal ;
     * `traiter` attrape déjà les exceptions) ou de la boucle l'arrête, comme avant, mais le dit : une ligne au
     * journal, sans rien de la requête, et un code de retour autre que 0. Il ne reprend pas : après une `Error`, rien
     * ne garantit l'état de l'hôte. Le drapeau et la fermeture de l'écoute passent d'abord : ils n'allouent presque
     * rien, et le code de retour ne dépend pas du journal.
     */
    private void servir(Runnable travail) {
        try {
            travail.run();
        } catch (Throwable t) {
            tombe = true;
            fermerLEcoute();
            try {
                noter("-", "-", 0, "-", -1, 0, "fil du serveur : " + t.getClass().getSimpleName()
                        + " ; le serveur s'arrete");
            } catch (Throwable x) {
                // Le journal ne prend plus rien (la mémoire manque encore) : le code de retour le dit seul.
            }
            try {
                renvoyerLaFile();
            } catch (Throwable x) {
                // La file est fermée d'abord (Attentes.File.fermer) : les autres lecteurs s'arrêtent quand même.
            }
        }
    }

    /** Personne ne prendrait plus une connexion : l'écoute se ferme, un client est refusé tout de suite. */
    private void fermerLEcoute() {
        try {
            ecoute.close();
        } catch (IOException x) {
            // déjà fermée
        }
    }

    /**
     *  Une connexion acceptée, et l'heure (System.nanoTime) où elle l'a été : l'échéance de sa requête part de là.
     */
    private record Arrivee(Socket s, long acceptee) {
        long echeance() {
            return acceptee + Attentes.DELAI * 1_000_000L;
        }
    }

    /** Un lecteur : la connexion la plus ancienne de la file ; refusée sans être lue si elle y a passé son échéance. */
    private void boucle() {
        while (true) {
            Arrivee a = file.prendre();
            if (a == null) {
                return;
            }
            if (System.nanoTime() - a.echeance() >= 0) {
                renvoyer(a.s());
                direLesRefus(false);
                continue;
            }
            Attentes.poser(a.echeance());
            try {
                traiter(a.s());
            } finally {
                Attentes.oter();
            }
            direLesRefus(false);
        }
    }

    /** Le fil d'accueil : chaque connexion en file, ou refusée tout de suite si la file est pleine. */
    private void accueillir() {
        for (Socket s = prendre(); s != null; s = prendre()) {
            if (!file.deposer(new Arrivee(s, System.nanoTime()))) {
                renvoyer(s);
                direLesRefus(false);
            }
        }
        // L'écoute est finie, demandée ou non : plus rien n'arrivera, les lecteurs finissent leur requête et s'arrêtent.
        renvoyerLaFile();
        direLesRefus(true);
    }

    /** Ferme la file et refuse ce qui y attendait : un arrêt ne laisse personne sans réponse. */
    private void renvoyerLaFile() {
        for (Arrivee a : file.fermer()) {
            renvoyer(a.s());
        }
    }

    /**
     * le 503 fixe d'une connexion dont rien n'est lu, écrit sans attendre (au plus ce que le système prend tout de
     * suite), puis fermée après SURSIS par le fil de garde : ni l'accueil ni un lecteur n'attend ce client. Ne lève
     * rien.
     */
    private void renvoyer(Socket s) {
        synchronized (refus) {
            refusADire++;
        }
        boolean garde = false;
        try {
            SocketChannel canal = s.getChannel();
            if (canal != null) {
                byte[] corps = generique(503);
                byte[] tete = tete(503, corps.length, methodes, List.of(), null);
                canal.configureBlocking(false);
                canal.write(new ByteBuffer[] {ByteBuffer.wrap(tete), ByteBuffer.wrap(corps)});
                canal.shutdownOutput();
                if (enSursis.incrementAndGet() <= SURSIS_A_LA_FOIS) {
                    Attentes.garder(SURSIS, () -> {
                        enSursis.decrementAndGet();
                        jeterPuisFermer(s, canal);
                    });
                    garde = true;
                } else {
                    enSursis.decrementAndGet();
                }
            }
        } catch (IOException | RuntimeException e) {
            // Le client est parti : il n'y a plus personne à qui répondre.
        }
        if (!garde) {
            jeterPuisFermer(s, s.getChannel());
        }
    }

    /** Vide ce que le client a déjà envoyé (64 Kio au plus, sans attendre), sans quoi la fermeture serait un RST, et ferme. */
    private static void jeterPuisFermer(Socket s, SocketChannel canal) {
        try (s) {
            if (canal != null && !canal.isBlocking()) {
                ByteBuffer jete = ByteBuffer.allocate(4096);
                for (int k = 0; k < 16 && canal.read(jete) > 0; k++) {
                    jete.clear();
                }
                java.util.Arrays.fill(jete.array(), (byte) 0);
            }
        } catch (IOException | RuntimeException e) {
            // déjà rompue
        }
    }

    /** Une ligne par seconde au plus : une rafale ne remplit pas le journal. Le reste est dit à la suivante, ou à l'arrêt. */
    private void direLesRefus(boolean tout) {
        long n;
        synchronized (refus) {
            long t = System.nanoTime();
            if (refusADire == 0 || !tout && unRefusDejaDit && t - derniereLigneDeRefus < 1_000_000_000L) {
                return;
            }
            n = refusADire;
            refusADire = 0;
            derniereLigneDeRefus = t;
            unRefusDejaDit = true;
        }
        noter("-", "-", 503, "indisponible", -1, 0, n + " connexion(s) refusee(s) sans etre lues : file pleine (" + FILE
                + "), " + Attentes.DELAI + " ms passees a attendre, ou arret");
    }

    /** La connexion suivante, ou null si le serveur s'arrête ; sur le fil d'accueil seulement. */
    private Socket prendre() {
        while (!ferme && !tombe) {
            Socket s;
            try {
                s = ecoute.accept();
            } catch (IOException e) {
                if (ferme || tombe) {
                    return null;
                }
                echecs++;
                boolean fini = echecs >= ECHECS_D_ACCEPT || ecoute.isClosed();
                noter("-", "-", 0, "-", -1, 0, "accept : " + e.getClass().getSimpleName() + (fini
                        ? " ; " + echecs + " echecs de suite : le serveur s'arrete" : ""));
                if (fini) {
                    tombe = true;
                    fermerLEcoute();
                    return null;
                }
                try {
                    Thread.sleep(PAUSE_D_ACCEPT);
                } catch (InterruptedException x) {
                    Thread.currentThread().interrupt();
                }
                continue;
            }
            echecs = 0;
            return s;
        }
        return null;
    }

    // ------------------------------------------------------------------ une connexion, une requête

    /** Une requête refusée avant l'appel du module : le code, et la raison pour le journal (sans valeur de la requête). */
    private static final class Rejet extends Exception {
        private static final long serialVersionUID = 1L;
        final int code;
        /** le client n'a pas envoyé un seul octet ; après la réponse, il n'y a rien à jeter. */
        final boolean muet;

        Rejet(int code, String raison) {
            this(code, raison, false);
        }

        Rejet(int code, String raison, boolean muet) {
            super(raison, null, false, false);
            this.code = code;
            this.muet = muet;
        }
    }

    /** La tête lue : la méthode, la cible, la version, et les en-têtes (noms en minuscules), dans l'ordre. */
    private record Tete(String methode, String cible, String version, List<String[]> entetes) {
        List<String> valeurs(String nom) {
            List<String> v = new ArrayList<>();
            for (String[] e : entetes) {
                if (e[0].equals(nom)) {
                    v.add(e[1]);
                }
            }
            return v;
        }
    }

    /**
     * Le tampon de lecture d'une connexion : celui du JDK, qui peut garder les premiers octets d'un corps lus avec la
     * tête ; effacé à la fin de la connexion (condition 2 : le corps de connexion n'y reste pas).
     */
    private static final class Tampon extends java.io.BufferedInputStream {
        Tampon(InputStream in) {
            super(in, 1024);
        }

        synchronized void effacer() {
            if (buf != null) {
                java.util.Arrays.fill(buf, (byte) 0);
            }
        }
    }

    /** La réponse d'une route du badge : le code, le corps, les en-têtes en plus, le genre et la raison du journal. */
    private record Fin(int code, byte[] corps, List<String> enPlus, String genre, String raison) {
    }

    /**
     * Une seule exception, POST /badge/logout : fermer une session n'appelle pas le module et ne peut que retirer un
     * droit.
     */
    private static Fin malade() {
        return new Fin(503, generique(503), sansCache(), "malade", Hote.raisonDuMalade());
    }

    private void traiter(Socket s) {
        long debut = System.nanoTime();
        String client = "-";
        String route = "-";
        int code;
        byte[] corps;
        String genre = "-";
        long motif = -1;
        String raison = null;
        Tampon in = null;
        try {
            client = s.getInetAddress().getHostAddress() + ":" + s.getPort();
            s.setSoTimeout(DELAI_D_UNE_LECTURE);
            s.setTcpNoDelay(true);
            in = new Tampon(s.getInputStream());
            Hote.Issue issue = null;
            try {
                Tete t = lireLaTete(in, debut);
                if (badge) {
                    // Condition 8 : les routes fixes d'abord, par égalité exacte (une requête après `?` n'y entre pas).
                    String exacte = t.methode() + " " + t.cible();
                    if (inscriptions != null && exacte.equals(INSCRIPTION)) {
                        route = exacte;
                        Fin f = Hote.estMalade() ? malade() : inscription(t, in, debut);
                        noterApresCoup();
                        noter(client, route, f.code(), f.genre(), -1, millisecondes(debut), f.raison());
                        ecrire(s, f.code(), f.corps(), methodes, f.enPlus(), true);
                        return;
                    }
                    if (exacte.equals(CONNEXION) || exacte.equals(DECONNEXION) || exacte.equals(JETON)) {
                        route = exacte;
                        Fin f = !exacte.equals(DECONNEXION) && Hote.estMalade() ? malade()
                                : exacte.equals(CONNEXION) ? connexion(t, in, debut) : exacte.equals(DECONNEXION)
                                ? deconnexion(t) : jetonDuBadge(t);
                        noterApresCoup();
                        noter(client, route, f.code(), f.genre(), -1, millisecondes(debut), f.raison());
                        ecrire(s, f.code(), f.corps(), methodes, f.enPlus(), true);
                        return;
                    }
                }
                int q = t.cible().indexOf('?');
                String chemin = q < 0 ? t.cible() : t.cible().substring(0, q);
                byte[] requete = q < 0 ? new byte[0] : t.cible().substring(q + 1).getBytes(StandardCharsets.ISO_8859_1);
                // La méthode, déjà contrôlée (une de celles du module), et le chemin : la route qu'ils atteignent.
                Hote.Cible cible = hote.cibleDe(t.methode() + " " + chemin);
                String nom = cible == null ? null : cible.nom();
                String service = hote.serviceDe(nom);
                Vitrine.Fichier fichier = nom != null || page == null || !t.methode().equals("GET") ? null : page.fichier(chemin);
                if (fichier != null) {
                    if (corpsAnnonce(t)) {
                        throw new Rejet(400, "corps sur un fichier de la page : refuse");
                    }
                    noter(client, "page " + fichier.adresse(), 200, "-", -1, millisecondes(debut), null);
                    ecrire(s, 200, fichier.octets(), methodes, List.of(), true, fichier);
                    return;
                }
                String lecture = nom != null || catalogue == null || !t.methode().equals("GET") ? null : Catalogue.nomDe(chemin);
                if (lecture != null) {
                    if (corpsAnnonce(t)) {
                        throw new Rejet(400, "corps sur une lecture du catalogue : refuse");
                    }
                    if (t.cible().length() > Catalogue.CIBLE_MAX) {
                        throw new Rejet(414, "cible du catalogue de plus de " + Catalogue.CIBLE_MAX + " octets");
                    }
                    route = lecture;
                    Catalogue.Reponse r = catalogue.demander(t.cible());
                    noter(client, route, r.code(), "catalogue", -1, millisecondes(debut), null);
                    ecrire(s, r.code(), r.corps() == null ? generique(r.code()) : r.corps(), methodes, r.attendre() == null ? List.of()
                            : List.of("Retry-After: " + r.attendre()), true);
                    return;
                }
                if (service == null || service.equals("aucun")) {
                    throw new Rejet(404, "aucune route servie a ce chemin");
                }
                route = nom;
                if (service.equals("connecte")) {
                    if (!badge) {
                        throw new Rejet(401, "route connected d'un module sans ligne badge : jamais servie");
                    }
                    Fin f = Hote.estMalade() ? malade() : routeConnectee(t, cible, in, debut);
                    noterApresCoup();
                    noter(client, route, f.code(), f.genre(), -1, millisecondes(debut), f.raison());
                    ecrire(s, f.code(), f.corps(), methodes, f.enPlus(), true);
                    return;
                }
                if (badge && corpsAnnonce(t)) {
                    throw new Rejet(400, "corps sur une route du module : refuse");
                }
                if (service.equals("anonyme")) {
                    if (!badge) {
                        throw new Rejet(501, "route qui lit la base sans connected, module sans badge : pas servie");
                    }
                    Fin f = Hote.estMalade() ? malade() : lectureSansCompte(cible, requete);
                    noterApresCoup();
                    noter(client, route, f.code(), f.genre(), -1, millisecondes(debut), f.raison());
                    ecrire(s, f.code(), f.corps(), methodes, f.enPlus(), true);
                    return;
                }
                // Seconde barrière, que HTTP n'atteint pas ici : la requête est dans la tête, qui fait au plus TETE_MAX octets avec
                // aussi la méthode, le chemin, `?`, la version, l'en-tête Host et les fins de ligne ; tant que TETE_MAX vaut
                // OCTETS_D_UNE_REQUETE (8 192), la requête fait donc toujours moins (8 144 octets au plus pour GET /suivant sur un port
                // de cinq chiffres, HT06c) et ce 414 n'arrive pas. La mémoire d'un module servi est calculée pour 8 192 octets.
                if (requete.length > Hote.OCTETS_D_UNE_REQUETE) {
                    throw new Rejet(414, "requete de plus de " + Hote.OCTETS_D_UNE_REQUETE + " octets");
                }
                issue = hote.appelerEnHttp(nom, requete);
            } catch (Rejet r) {
                code = r.code;
                corps = generique(r.code);
                raison = r.getMessage();
                // Le journal d'abord : quand le client a lu la réponse, la ligne est écrite.
                noter(client, route, code, genre, motif, millisecondes(debut), raison);
                ecrire(s, code, corps, methodes, List.of(), !r.muet);
                return;
            } catch (Etat.Panne p) {
                // le seul endroit où une panne de l'état partagé devient une réponse, pour toutes les routes. Elle n'arrive qu'avant un
                // appel (session, quota, essais) : rien n'est joué dans la base de l'application.
                noterApresCoup();
                noter(client, route, 503, "etat", -1, millisecondes(debut), "cause " + Hote.CAUSE_ETAT + " " + p.getMessage());
                ecrire(s, 503, generique(503), methodes, List.of(), true);
                return;
            }
            genre = issue.genre();
            motif = genre.equals("refus") ? issue.motif() : -1;
            code = codeDe(genre);
            corps = code == 200 ? issue.octets() : generique(code);
            if (code == 200 && corps == null) {
                code = 500;
                corps = generique(500);
                raison = "issue rend sans JSON";
            }
            noter(client, route, code, genre, motif, millisecondes(debut), raison);
            ecrire(s, code, corps, methodes, List.of(), true);
        } catch (IOException | RuntimeException e) {
            noter(client, route, 0, genre, motif, millisecondes(debut), "connexion : "
                    + (e instanceof NonLue ? e.getMessage() : e.getClass().getSimpleName()));
        } finally {
            if (in != null) {
                in.effacer();
            }
            try {
                s.close();
            } catch (IOException e) {
                // rien à faire
            }
        }
    }


    /** Vrai si la requête annonce un corps (`Content-Length` ; `Transfer-Encoding` est refusé dans la tête). */
    private static boolean corpsAnnonce(Tete t) {
        return !t.valeurs("content-length").isEmpty() || !t.valeurs("transfer-encoding").isEmpty();
    }

    /**
     * relue pour `GET /badge` (condition 6 : le jeton n'est rendu qu'à une requête de même origine) : exactement un
     * `Origin` qui vaut le nôtre, ou exactement un `Sec-Fetch-Site: same-origin`.
     */
    private boolean memeOrigine(Tete t) {
        List<String> origines = t.valeurs("origin");
        List<String> sites = t.valeurs("sec-fetch-site");
        return origines.size() == 1 && origines.get(0).equals(origineAttendue)
                || sites.size() == 1 && sites.get(0).equals("same-origin");
    }

    /**
     * La valeur du cookie de ce nom, lue strictement (conditions 5 et 7) : au plus un en-tête `Cookie` (400 sinon) ;
     * ses paires séparées par `;` ; notre nom une fois au plus, une paire dont le nom n'en diffère que par la casse, ou
     * qui le porte sans `=`, refusée (400) ; les cookies d'autres noms sont ignorés (ceux d'un autre service de
     * 127.0.0.1, que le navigateur envoie aussi). Rend la valeur, ou null s'il n'y en a pas ; sa forme est contrôlée
     * par Sessions (86 caractères base64url, la signature comprise ; 43 en mémoire), une valeur mal formée n'ouvre aucune session.
     */
    static String cookie(List<String> entetes, String nom) throws Rejet {
        if (entetes.size() > 1) {
            throw new Rejet(400, "plus d'un en-tete Cookie");
        }
        String trouve = null;
        int vus = 0;
        for (String e : entetes) {
            for (String paire : e.split(";", -1)) {
                String p = paire.trim();
                int egal = p.indexOf('=');
                String n = egal < 0 ? p : p.substring(0, egal).trim();
                if (!n.equalsIgnoreCase(nom)) {
                    continue;
                }
                if (!n.equals(nom) || egal < 0) {
                    throw new Rejet(400, "cookie du badge dont le nom differe par la casse, ou sans valeur");
                }
                vus++;
                trouve = p.substring(egal + 1).trim();
            }
        }
        if (vus > 1) {
            throw new Rejet(400, "cookie du badge en double");
        }
        return trouve;
    }

    /** La valeur d'UN en-tête de ce nom, ou null ; 400 s'il revient. */
    private static String unSeul(Tete t, String nom) throws Rejet {
        List<String> v = t.valeurs(nom);
        if (v.size() > 1) {
            throw new Rejet(400, "en-tete " + nom + " en double");
        }
        return v.isEmpty() ? null : v.get(0);
    }

    private static byte[] texteJson(String jeton) {
        return ("\"" + jeton + "\"").getBytes(StandardCharsets.US_ASCII);
    }

    /** Aucun en-tête en plus : `Cache-Control: no-store` est sur toute réponse (ecrire), les trois routes comprises. */
    private static List<String> sansCache() {
        return List.of();
    }

    /** Aucun octet du corps n'est lu avant un refus de la tête. */
    private Fin connexion(Tete t, Tampon in, long debut) throws IOException, Rejet {
        List<String> longueurs = t.valeurs("content-length");
        if (longueurs.size() != 1) {
            throw new Rejet(400, longueurs.isEmpty() ? "connexion sans Content-Length" : "Content-Length en double");
        }
        String l = longueurs.get(0);
        long plafond = hote.octetsDeLaConnexion();
        if (!l.matches("[1-9][0-9]{0,17}") || Long.parseLong(l) > plafond) {
            throw new Rejet(400, "Content-Length non canonique, ou au-dela du plafond de " + plafond + " octets");
        }
        int n = Integer.parseInt(l);
        String type = unSeul(t, "content-type");
        if (!"application/json".equals(type) && !"application/json; charset=utf-8".equals(type)) {
            throw new Rejet(400, "Content-Type absent ou autre que application/json");
        }
        String presentee = cookie(t.valeurs("cookie"), nomDeLaSession);
        String appareil = cookie(t.valeurs("cookie"), nomDeLAppareil);
        if (hote.badgeEnPause()) {
            // Avant le corps et le limiteur : une panne de la base ne mange pas les essais d'un utilisateur.
            return new Fin(503, generique(503), sansCache(), "indisponible", "cause " + Hote.CAUSE_BASE_EN_PANNE
                    + ", base en pause, corps non lu");
        }
        if (!hote.aDeLaPlacePour(appareil)) {
            return new Fin(429, generique(429), sansCache(), "limite", "plafond en tout atteint, corps non lu");
        }
        byte[] corps = new byte[n];
        byte[][] valeurs = new byte[2][];
        try {
            lireLeCorps(in, corps, debut);
            String[] cles = hote.clesDeLaConnexion();
            int motif = Hote.lireLaConnexion(corps, cles[0], cles[1], valeurs);
            if (motif != 0) {
                return new Fin(400, generique(400), sansCache(), "refus", "corps de connexion refuse, motif " + motif);
            }
            long avant = System.nanoTime();
            Hote.IssueDuBadge i = hote.connecter(valeurs[0], valeurs[1], appareil, presentee);
            String raison = "cause " + i.cause();
            switch (i.genre()) {
                case "ouverte":
                    return new Fin(200, texteJson(i.ouverture().jeton()), List.of("Set-Cookie: " + nomDeLaSession + "="
                            + i.ouverture().session() + attributs, "Set-Cookie: " + nomDeLAppareil + "=" + i.appareil()
                            + "; Max-Age=" + VIE_DE_L_APPAREIL + attributs), "ouverte", raison);
                case "refusee":
                    long ecoule = (System.nanoTime() - avant) / 1_000_000;
                    long reste = finDUnRefus(ecoule) - ecoule;
                    if (reste > 0) {
                        try {
                            Thread.sleep(reste);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    return new Fin(401, generique(401), sansCache(), "refusee", raison);
                case "limite":
                    return new Fin(429, generique(429), sansCache(), "limite", raison);
                default:
                    return new Fin(503, generique(503), sansCache(), i.genre(), raison);
            }
        } finally {
            java.util.Arrays.fill(corps, (byte) 0);
            for (byte[] v : valeurs) {
                if (v != null) {
                    java.util.Arrays.fill(v, (byte) 0);
                }
            }
        }
    }

    /**
     * Unisson : `POST /badge/signup`, avec `--inscriptions` seulement : le corps, les en-têtes et leur ordre sont ceux
     * de la connexion ; le journal en échec refuse, comme toute écriture ; la place est demandée avant de lire le
     * corps, puis prise avant l'hôte (Inscriptions). 200 et `true` que l'adresse ait déjà un compte ou non : la
     * réponse ne le dit pas, le journal en garde la cause. Aucune session n'est ouverte. Ce que cela ne cache pas,
     * faute de courriel de vérification : qui s'inscrit puis se connecte avec son mot de passe apprend, si la
     * connexion échoue, que l'adresse était prise.
     */
    private Fin inscription(Tete t, Tampon in, long debut) throws IOException, Rejet {
        String l = unSeul(t, "content-length");
        long plafond = hote.octetsDeLaConnexion();
        if (l == null || !l.matches("[1-9][0-9]{0,17}") || Long.parseLong(l) > plafond) {
            throw new Rejet(400, "Content-Length absent, non canonique, ou au-dela du plafond de " + plafond + " octets");
        }
        String type = unSeul(t, "content-type");
        if (!"application/json".equals(type) && !"application/json; charset=utf-8".equals(type)) {
            throw new Rejet(400, "Content-Type absent ou autre que application/json");
        }
        if (journalEnEchec()) {
            return new Fin(503, generique(503), sansCache(), "journal", "journal en echec : aucune inscription");
        }
        if (hote.badgeEnPause()) {
            // une panne de la base ne prend aucune des places de l'heure.
            return new Fin(503, generique(503), sansCache(), "indisponible", "cause " + Hote.CAUSE_BASE_EN_PANNE
                    + ", base en pause, corps non lu");
        }
        if (!inscriptions.aDeLaPlace()) {
            return new Fin(429, generique(429), sansCache(), "limite", "inscriptions : plafond atteint, corps non lu");
        }
        byte[] corps = new byte[Integer.parseInt(l)];
        byte[][] valeurs = new byte[2][];
        try {
            lireLeCorps(in, corps, debut);
            String[] cles = hote.clesDeLaConnexion();
            int motif = Hote.lireLaConnexion(corps, cles[0], cles[1], valeurs);
            if (motif != 0) {
                return new Fin(400, generique(400), sansCache(), "refus", "corps d'inscription refuse, motif " + motif);
            }
            // La forme d'abord : un compte impossible ne prend aucune place, ni ici ni dans la base.
            Hote.IssueDuBadge faute = hote.fauteDuCompte(valeurs[0], valeurs[1]);
            if (faute != null) {
                return new Fin(400, generique(400), sansCache(), "refusee", "cause " + faute.cause());
            }
            if (!inscriptions.commencer(() -> hote.placeDInscription(Inscriptions.PAR_HEURE, Inscriptions.FENETRE))) {
                return new Fin(429, generique(429), sansCache(), "limite", "inscriptions : plafond atteint");
            }
            try {
                Hote.IssueDuBadge i = hote.creerUnCompte(valeurs[0], valeurs[1]);
                String raison = "cause " + i.cause();
                return i.genre().equals("cree") || i.cause() == Hote.CAUSE_INTERDIT
                        ? new Fin(200, "true".getBytes(StandardCharsets.US_ASCII), sansCache(), i.genre(), raison)
                        : new Fin(503, generique(503), sansCache(), i.genre(), raison);
            } finally {
                inscriptions.finir(false);
            }
        } finally {
            java.util.Arrays.fill(corps, (byte) 0);
            for (byte[] v : valeurs) {
                if (v != null) {
                    java.util.Arrays.fill(v, (byte) 0);
                }
            }
        }
    }

    static long finDUnRefus(long ecoule) {
        if (ecoule <= PLANCHER_D_UN_REFUS) {
            return PLANCHER_D_UN_REFUS;
        }
        long paliers = (ecoule - PLANCHER_D_UN_REFUS + PAS_D_UN_REFUS - 1) / PAS_D_UN_REFUS;
        return PLANCHER_D_UN_REFUS + paliers * PAS_D_UN_REFUS;
    }

    /**
     * Lit exactement `corps.length` octets, dans le délai de la tête (5 s pour la tête et le corps ensemble) : 408
     * au-delà, 400 si la connexion se ferme avant ; rien n'est lu après (une seconde requête n'est jamais lue).
     */
    private static void lireLeCorps(InputStream in, byte[] corps, long debut) throws IOException, Rejet {
        int n = 0;
        while (n < corps.length) {
            if (millisecondes(debut) >= DELAI_DE_LA_TETE) {
                throw new Rejet(408, "corps non recu en " + DELAI_DE_LA_TETE + " ms (tete comprise)");
            }
            int k;
            try {
                k = in.read(corps, n, corps.length - n);
            } catch (SocketTimeoutException e) {
                continue;
            }
            if (k < 0) {
                throw new Rejet(400, "connexion fermee avant la fin du corps");
            }
            n += k;
        }
    }

    /**
     * `POST /badge/logout` (conditions 6 à 8) : aucun corps (400) ; la session du cookie (401) ; le jeton de
     * l'en-tête `Badge-Jeton` (403) ; puis la session fermée et le cookie effacé (`Max-Age=0`, les mêmes attributs).
     * Un navigateur annonce `Content-Length: 0` sur un POST sans corps : ici seulement, il est admis, s'il est seul et vaut
     * exactement `0`. Rien n'est lu comme un corps : la réponse ferme la connexion, ce qui suit la tête est jeté (ecrire).
     */
    private Fin deconnexion(Tete t) throws Rejet {
        List<String> longueurs = t.valeurs("content-length");
        if (!t.valeurs("transfer-encoding").isEmpty() || !longueurs.isEmpty() && !longueurs.equals(List.of("0"))) {
            throw new Rejet(400, "corps sur la deconnexion : refuse");
        }
        String c = cookie(t.valeurs("cookie"), nomDeLaSession);
        String jeton = unSeul(t, EN_TETE_DU_JETON);
        Hote.IssueDuBadge i = hote.deconnecterEnHttp(c, jeton);
        String raison = "cause " + i.cause();
        switch (i.genre()) {
            case "fermee":
                return new Fin(200, "true".getBytes(StandardCharsets.US_ASCII), List.of("Set-Cookie: " + nomDeLaSession
                        + "=; Max-Age=0" + attributs), "fermee", raison);
            case "refusee":
                return new Fin(401, generique(401), sansCache(), "refusee", raison);
            case "jeton":
                return new Fin(403, generique(403), sansCache(), "jeton", raison);
            default:
                return new Fin(503, generique(503), sansCache(), i.genre(), raison);
        }
    }

    /**
     * `GET /badge` (conditions 6 et 8) : aucun corps (400) ; une requête de même origine seulement (403) ; la session du
     * cookie (401) ; rend le jeton contre les requêtes forgées de la session, jamais le jeton de la session.
     */
    private Fin jetonDuBadge(Tete t) throws Rejet {
        if (corpsAnnonce(t)) {
            throw new Rejet(400, "corps sur GET /badge : refuse");
        }
        if (!memeOrigine(t)) {
            throw new Rejet(403, "GET /badge sans Origin " + origineAttendue + " ni Sec-Fetch-Site same-origin");
        }
        String jeton = hote.jetonDeLaSession(cookie(t.valeurs("cookie"), nomDeLaSession));
        if (jeton == null) {
            return new Fin(401, generique(401), sansCache(), "refusee", "cause " + Hote.CAUSE_SANS_SESSION);
        }
        return new Fin(200, texteJson(jeton), sansCache(), "jeton", null);
    }

    private Fin routeConnectee(Tete t, Hote.Cible cible, Tampon in, long debut) throws IOException, Rejet {
        if (!memeOrigine(t)) {
            throw new Rejet(403, "route connected sans Origin " + origineAttendue + " ni Sec-Fetch-Site same-origin");
        }
        if (hote.baseEnPause()) {
            // refusée avant la session, le quota, le corps et la voie : elle le serait de toute façon.
            return new Fin(503, generique(503), sansCache(), "indisponible", "cause " + Hote.CAUSE_BASE_EN_PANNE
                    + ", base en pause");
        }
        String c = cookie(t.valeurs("cookie"), nomDeLaSession);
        boolean ecrit = !t.methode().equals("GET");
        String jeton = ecrit ? unSeul(t, EN_TETE_DU_JETON) : null;
        Hote.IssueDuBadge i = hote.controlerLaSession(c, ecrit, jeton);
        String raison = "cause " + i.cause();
        if (i.genre().equals("refusee")) {
            return new Fin(401, generique(401), sansCache(), "refusee", raison);
        }
        if (i.genre().equals("jeton")) {
            return new Fin(403, generique(403), sansCache(), "jeton", raison);
        }
        if (!i.genre().equals("admise")) {
            return new Fin(503, generique(503), sansCache(), i.genre(), raison);
        }
        if (ecrit) {
            return ecriture(t, cible, c, jeton, in, debut);
        }
        if (corpsAnnonce(t)) {
            throw new Rejet(400, "corps sur une route GET : refuse");
        }
        return lecture(t, cible, c);
    }

    /**
     * `GET` sur une route `connected` qui lit une table, la même origine et la session contrôlées, aucun corps
     * (routeConnectee) : une page de ses lignes (Hote.lireEnHttp). Le serveur ne garde rien d'une page à l'autre et ne
     * regarde pas le curseur : ce qui suit `?` va tel quel au module. 200 et le JSON de la page ; 400 pour un curseur
     * mal écrit ; 429 au quota ; 501 pour une lecture que l'hôte ne sert pas (lecturePasServie), sans rien compter ;
     * 401, 503, 500 comme une écriture.
     */
    private Fin lecture(Tete t, Hote.Cible cible, String cookie) {
        String nom = cible.nom();
        String pourquoi = hote.lecturePasServie(nom);
        if (pourquoi != null) {
            return new Fin(501, generique(501), sansCache(), "admise", pourquoi);
        }
        int q = t.cible().indexOf('?');
        Hote.PageServie p = hote.lireEnHttp(nom, cible.segment(), cookie, q < 0 ? new byte[0]
                : t.cible().substring(q + 1).getBytes(StandardCharsets.ISO_8859_1));
        String genre = p.issue().genre();
        String raison = "cause " + p.cause() + (genre.equals("refus") ? " motif " + p.issue().motif() : "");
        if (genre.equals("refusee")) {
            return new Fin(401, generique(401), sansCache(), "refusee", raison);
        }
        int code = codeDe(genre);
        return new Fin(code, code == 200 ? p.issue().octets() : generique(code), sansCache(), genre, raison);
    }

    /**
     * `GET` sur une route SANS `connected` qui lit une table, dans un module à badge : une page de ses lignes, sans
     * lire aucun cookie (Hote.lireSansCompte). 501 si l'hôte ne la sert pas ; 503 quand la part des visiteurs est
     * prise.
     */
    private Fin lectureSansCompte(Hote.Cible cible, byte[] requete) {
        String nom = cible.nom();
        String pourquoi = hote.lecturePasServie(nom);
        if (pourquoi != null) {
            return new Fin(501, generique(501), sansCache(), "-", pourquoi);
        }
        if (hote.baseEnPause()) {
            return new Fin(503, generique(503), sansCache(), "indisponible", "cause " + Hote.CAUSE_BASE_EN_PANNE
                    + ", base en pause");
        }
        Hote.PageServie p = hote.lireSansCompte(nom, cible.segment(), requete);
        String genre = p.issue().genre();
        int code = genre.equals("occupe") ? 503 : codeDe(genre);
        return new Fin(code, code == 200 ? p.issue().octets() : generique(code), sansCache(), genre, "cause " + p.cause()
                + (genre.equals("refus") ? " motif " + p.issue().motif() : ""));
    }

    /**
     * Puis un `POST` sur une route qui crée (création), un `PATCH` sur une route qui modifie (création aussi : le même
     * corps, les mêmes contrôles), quand le texte des règles de la base a été contrôlé, ou un `DELETE` sur une route
     * dont le chemin donne la clé (suppression), quand le texte des règles de la base a été contrôlé ; toute autre
     * requête répond 501 sans appeler le module.
     */
    private Fin ecriture(Tete t, Hote.Cible cible, String cookie, String jeton, Tampon in, long debut)
            throws IOException, Rejet {
        if (journalEnEchec()) {
            // Le texte ne dit pas le mot des lignes des créations, que seules elles portent (JE14 les compte).
            return new Fin(503, generique(503), sansCache(), "journal", "journal en echec (une ligne n'a pas pu s'y"
                    + " inscrire) : requete qui ecrit refusee, corps non lu, jusqu'au redemarrage du serveur");
        }
        String nom = cible.nom();
        boolean modifie = t.methode().equals("PATCH");
        long plafond = modifie || t.methode().equals("POST") ? hote.octetsDuCorpsDe(nom) : -1;
        if (modifie && !hote.reglesControlees()) {
            return new Fin(501, generique(501), sansCache(), "admise", "modification pas servie : le texte des regles de la"
                    + " base n'a pas ete controle (--empreinte-des-regles)");
        }
        if (plafond > 0) {
            return creation(t, cible, cookie, jeton, plafond, in, debut);
        }
        if (!t.methode().equals("DELETE") || !hote.supprimeParChemin(nom)) {
            return new Fin(501, generique(501), sansCache(), "admise", "route connected : pas servie (une suppression n'est"
                    + " servie que si son chemin donne la cle)");
        }
        if (!hote.reglesControlees()) {
            return new Fin(501, generique(501), sansCache(), "admise", "suppression pas servie : le texte des regles de la"
                    + " base n'a pas ete controle (--empreinte-des-regles)");
        }
        return suppression(t, cible, cookie, jeton);
    }

    /**
     * `DELETE` sur une route `connected` du module dont le chemin donne la clé (`/notes/:id`), la même origine, la
     * session et le jeton déjà contrôlés (routeConnectee), le journal et les règles aussi (ecriture). Le serveur ne
     * regarde que la forme : rien après `?`, aucun corps annoncé (aucun n'est lu) ; Hote.supprimerEnHttp fait le reste
     * (la session et le jeton recontrôlés, le quota, où tout compte, 400 et 404 compris, la ligne « demandée », la
     * porte de chemin du module). La réponse : 200 et la clé supprimée ; 400 pour la forme, ou un segment qui n'est
     * pas un uuid en minuscules ; 404 pour une ligne absente ou que la règle ne laisse pas à l'utilisateur, la même
     * réponse, octet pour octet ; 403 pour une ligne à lui qu'une autre désigne (`ON DELETE RESTRICT`) ; 401, 403
     * (jeton), 429, 503, 500 comme une création.
     */
    private Fin suppression(Tete t, Hote.Cible cible, String cookie, String jeton) {
        String nom = cible.nom();
        boolean bienFormee = t.cible().indexOf('?') < 0 && !corpsAnnonce(t);
        return issueDUneEcriture(hote.supprimerEnHttp(nom, cookie, jeton,
                cible.segment().getBytes(StandardCharsets.ISO_8859_1), bienFormee, this::noterLaDemande), nom);
    }

    /**
     * `POST` sur une route `connected` du module qui crée, la même origine, la session et le jeton déjà contrôlés
     * (routeConnectee). Le corps reste en octets, effacé dans un `finally`. La réponse : 200 et la clé créée (un texte
     * JSON) ; 400 pour un refus du module (le motif au journal) ; 401 ; 403 pour le jeton et `interdit` ; 429 pour le
     * quota ; 503 (malade) ; 500 sinon. Le journal des écritures reçoit une ligne pour toute création demandée au nom
     * d'une session (Hote.Creation.ligne : l'identité, la route, la clé, l'issue, la cause), avant la ligne de la
     * requête, qui ne porte jamais l'identité.
     */
    private Fin creation(Tete t, Hote.Cible cible, String cookie, String jeton, long plafond, Tampon in, long debut)
            throws IOException, Rejet {
        String nom = cible.nom();
        if (t.cible().indexOf('?') >= 0) {
            throw new Rejet(400, "requete apres ? sur une route qui cree ou modifie : refusee (le corps seul porte les valeurs)");
        }
        List<String> longueurs = t.valeurs("content-length");
        if (longueurs.size() != 1) {
            throw new Rejet(400, longueurs.isEmpty() ? "corps sans Content-Length" : "Content-Length en double");
        }
        String l = longueurs.get(0);
        if (!l.matches("[1-9][0-9]{0,17}") || Long.parseLong(l) > plafond) {
            throw new Rejet(400, "Content-Length non canonique, ou au-dela du plafond de " + plafond + " octets de la"
                    + " route");
        }
        int n = Integer.parseInt(l);
        String type = unSeul(t, "content-type");
        if (!"application/json".equals(type) && !"application/json; charset=utf-8".equals(type)) {
            throw new Rejet(400, "Content-Type absent ou autre que application/json");
        }
        Hote.IssueDuBadge place = hote.peutCreer(cookie);
        switch (place.genre()) {
            case "admise":
                break;
            case "limite":
                return new Fin(429, generique(429), sansCache(), "limite", "quota de creations atteint, corps non lu"
                        + " ; cause " + place.cause());
            case "refusee":
                // la session s'est fermée depuis routeConnectee (une échéance tombée entre les deux) : 401, et non « quota ».
                return new Fin(401, generique(401), sansCache(), "refusee", "cause " + place.cause());
            default:
                return new Fin(503, generique(503), sansCache(), place.genre(), "cause " + place.cause());
        }
        byte[] corps = new byte[n];
        try {
            try {
                lireLeCorps(in, corps, debut);
            } catch (Rejet r) {
                // le corps annoncé n'est pas arrivé (408, ou 400 : la connexion fermée avant sa fin), la session et le jeton contrôlés :
                // la création manquée compte dans le quota et laisse sa ligne d'écriture (qui l'a fait), sans aucune valeur ; la cause
                // va aussi sur la ligne de la requête.
                Hote.Creation m = hote.corpsNonRecu(nom, cookie, jeton);
                noterLEcriture(m, nom);
                throw new Rejet(r.code, r.getMessage() + " ; cause " + m.cause());
            } catch (IOException x) {
                noterLEcriture(hote.corpsNonRecu(nom, cookie, jeton), nom);
                throw x;
            }
            return issueDUneEcriture(cible.segment() == null ? hote.creerEnHttp(nom, cookie, jeton, corps, this::noterLaDemande)
                    : hote.modifierEnHttp(nom, cookie, jeton, cible.segment().getBytes(StandardCharsets.ISO_8859_1), corps,
                    this::noterLaDemande), nom);
        } finally {
            java.util.Arrays.fill(corps, (byte) 0);
        }
    }

    /** La ligne d'issue d'une création, d'une modification ou d'une suppression servie, au journal, puis sa réponse. */
    private Fin issueDUneEcriture(Hote.Creation c, String nom) {
        noterLEcriture(c, nom);
        Hote.Issue i = c.issue();
        String raison = (i.genre().equals("refus") ? "motif " + i.motif() + ", " : "") + "cause " + c.cause();
        switch (i.genre()) {
            case "rend":
                return new Fin(200, texteJson(c.cle().toString()), sansCache(), "rend", raison);
            case "refusee":
                return new Fin(401, generique(401), sansCache(), "refusee", raison);
            case "jeton":
                return new Fin(403, generique(403), sansCache(), "jeton", raison);
            default:
                int code = codeDe(i.genre());
                return new Fin(code, generique(code), sansCache(), i.genre(), raison);
        }
    }

    /**
     * la ligne « demandée » d'une création ou d'une suppression, inscrite AVANT sa transaction ; vrai seulement si le
     * journal l'a prise (journalEnEchec, qui vide le flux et relit son drapeau) : sinon Hote ne joue rien (503).
     */
    private boolean noterLaDemande(String ligne) {
        synchronized (journal) {
            journal.println(Instant.now() + " " + ligne);
            return !journalEnEchec();
        }
    }

    /**
     * La ligne du journal des écritures d'une création (Hote.Creation.ligne), écrite avant la ligne de la requête ;
     * aucune quand aucune identité n'est établie.
     */
    private void noterLEcriture(Hote.Creation c, String nom) {
        String ligne = c.ligne(nom);
        if (ligne != null) {
            synchronized (journal) {
                journal.println(Instant.now() + " " + ligne);
                journalEnEchec();
            }
        }
    }

    private void noterApresCoup() {
        for (String ligne : hote.lignesApresCoup()) {
            synchronized (journal) {
                journal.println(Instant.now() + " " + ligne);
                journalEnEchec();
            }
        }
    }

    /**
     * vrai dès qu'une écriture du journal a échoué. PrintStream n'en lève rien (il avale l'IOException et lève un
     * drapeau, que checkError rend, après avoir vidé le flux, et qu'il garde) : une création validée dont la ligne
     * s'est perdue ne peut plus être défaite, mais aucune autre écriture d'une route du module n'est servie, jusqu'au
     * redémarrage du serveur (ecriture).
     */
    private boolean journalEnEchec() {
        synchronized (journal) {
            if (!journal.checkError()) {
                return false;
            }
            if (!alerteDonnee) {
                alerteDonnee = true;
                alerte.println(Instant.now() + " ALERTE : le journal du serveur est en echec (une ligne n'a pas pu s'y"
                        + " inscrire) : toute requete d'une route du module qui ecrit est refusee (503) jusqu'au"
                        + " redemarrage du serveur ; le reste n'est pas refuse pour cette raison et ses lignes peuvent se"
                        + " perdre : une lecture et, avec un badge, la deconnexion et la connexion, qui peut ecrire dans la base (le rehachage"
                        + " d'une empreinte)");
                alerte.flush();
            }
            return true;
        }
    }

    /** Le code HTTP d'une issue de l'hôte. */
    static int codeDe(String genre) {
        switch (genre) {
            case "rend":
                return 200;
            case "refus":
            case "forme":
                return 400;
            case "interdit":
                return 403;
            case "introuvable":
                return 404;
            case "limite":
                return 429;
            case "malade":
            case "journal":
            case "indisponible":
                return 503;
            default:
                return 500;
        }
    }

    private static long millisecondes(long debut) {
        return (System.nanoTime() - debut) / 1_000_000;
    }

    /**
     * Lit la tête, octet par octet jusqu'à la ligne vide, en au plus TETE_MAX octets et DELAI_DE_LA_TETE ms, puis la
     * contrôle (voir la description de la classe). Rien après la ligne vide n'est lu.
     */
    private Tete lireLaTete(InputStream in, long debut) throws IOException, Rejet {
        byte[] b = new byte[TETE_MAX];
        try {
            int n = 0;
            int finDeLigne = -1;
            while (true) {
                if (n >= 4 && b[n - 4] == '\r' && b[n - 3] == '\n' && b[n - 2] == '\r' && b[n - 1] == '\n') {
                    break;
                }
                if (n == TETE_MAX) {
                    throw new Rejet(finDeLigne < 0 ? 414 : 431, finDeLigne < 0 ? "ligne de requete de plus de "
                            + TETE_MAX + " octets" : "tete de plus de " + TETE_MAX + " octets");
                }
                int c;
                try {
                    c = in.read();
                } catch (SocketTimeoutException e) {
                    if (millisecondes(debut) >= DELAI_DE_LA_TETE) {
                        throw new Rejet(408, "tete non recue en " + DELAI_DE_LA_TETE + " ms");
                    }
                    if (badge && n == 0 && millisecondes(debut) >= DELAI_DU_PREMIER_OCTET) {
                        // avec badge, le premier octet arrive en DELAI_DU_PREMIER_OCTET ms, ou la connexion se ferme.
                        throw new Rejet(408, "aucun octet en " + DELAI_DU_PREMIER_OCTET + " ms", true);
                    }
                    continue;
                }
                if (c < 0) {
                    throw new Rejet(400, "connexion fermee avant la fin de la tete");
                }
                if (millisecondes(debut) >= DELAI_DE_LA_TETE) {
                    throw new Rejet(408, "tete non recue en " + DELAI_DE_LA_TETE + " ms");
                }
                if (c == '\n' && (n == 0 || b[n - 1] != '\r')) {
                    throw new Rejet(400, "fin de ligne autre que CRLF");
                }
                b[n++] = (byte) c;
                if (c == '\n' && finDeLigne < 0) {
                    finDeLigne = n;
                }
            }
            return controler(new String(b, 0, n - 4, StandardCharsets.ISO_8859_1));
        } finally {
            java.util.Arrays.fill(b, (byte) 0);
        }
    }

    /**
     * Le seul motif appliqué à des octets du réseau : ses trois groupes ne se recouvrent pas (aucun n'admet l'espace
     * qui les sépare, et le troisième est fixe), un échec ne se rejoue donc qu'une fois par position et `matches`
     * reste linéaire dans la longueur de la ligne (HT17d). Un en-tête, lui, est lu par une boucle (entête).
     */
    private static final Pattern LIGNE_DE_REQUETE = Pattern.compile("([!#$%&'*+.^_`|~0-9A-Za-z-]+) ([\\x21-\\x7E]+) "
            + "(HTTP/[0-9]\\.[0-9])");

    /**
     * Un en-tête `nom: valeur`, lu par une boucle, en un temps linéaire. Elle accepte (HT16i) : un nom avant
     * le premier `:`, d'au moins un caractère, tous des `tchar` de la RFC 9110 ; après le `:`, rien que des
     * tabulations et des octets de 0x20 à 0x7E ; la valeur sans les espaces ni les tabulations de ses deux bouts. Rend
     * {le nom en minuscules, la valeur}, ou null si la ligne est mal formée.
     */
    static String[] entete(String ligne) {
        int deuxPoints = ligne.indexOf(':');
        if (deuxPoints <= 0) {
            return null;
        }
        for (int k = 0; k < deuxPoints; k++) {
            if (!estUnTchar(ligne.charAt(k))) {
                return null;
            }
        }
        int debut = deuxPoints + 1;
        int fin = ligne.length();
        for (int k = debut; k < fin; k++) {
            char c = ligne.charAt(k);
            if (c != '\t' && (c < 0x20 || c > 0x7E)) {
                return null;
            }
        }
        while (debut < fin && (ligne.charAt(debut) == ' ' || ligne.charAt(debut) == '\t')) {
            debut++;
        }
        while (fin > debut && (ligne.charAt(fin - 1) == ' ' || ligne.charAt(fin - 1) == '\t')) {
            fin--;
        }
        return new String[] {ligne.substring(0, deuxPoints).toLowerCase(Locale.ROOT), ligne.substring(debut, fin)};
    }

    /** Un caractère d'un nom d'en-tête (`tchar`, RFC 9110, 5.6.2) : un chiffre, une lettre ASCII, ou ``!#$%&'*+-.^_`|~``. */
    private static boolean estUnTchar(char c) {
        return (c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                || "!#$%&'*+-.^_`|~".indexOf(c) >= 0;
    }

    private Tete controler(String tete) throws Rejet {
        String[] lignes = tete.split("\r\n", -1);
        for (String l : lignes) {
            if (l.indexOf('\r') >= 0 || l.indexOf('\n') >= 0) {
                throw new Rejet(400, "fin de ligne autre que CRLF");
            }
        }
        Matcher m = LIGNE_DE_REQUETE.matcher(lignes[0]);
        if (!m.matches()) {
            throw new Rejet(400, "ligne de requete mal formee");
        }
        String methode = m.group(1);
        String cible = m.group(2);
        String version = m.group(3);
        if (!version.equals("HTTP/1.1")) {
            throw new Rejet(505, "version autre que HTTP/1.1");
        }
        List<String[]> entetes = new ArrayList<>();
        for (int k = 1; k < lignes.length; k++) {
            String[] e = entete(lignes[k]);
            if (e == null) {
                throw new Rejet(400, "en-tete mal forme (ligne " + k + ")");
            }
            entetes.add(e);
        }
        Tete t = new Tete(methode, cible, version, entetes);
        List<String> hotes = t.valeurs("host");
        if (hotes.size() != 1) {
            throw new Rejet(400, hotes.isEmpty() ? "en-tete Host absent" : "en-tete Host en double");
        }
        if (!hotes.get(0).equals(hoteAttendu)) {
            throw new Rejet(421, "en-tete Host autre que " + hoteAttendu);
        }
        for (String o : t.valeurs("origin")) {
            if (!o.equals(origineAttendue)) {
                throw new Rejet(403, "en-tete Origin autre que " + origineAttendue);
            }
        }
        for (String f : t.valeurs("sec-fetch-site")) {
            if (!f.equals("same-origin") && !f.equals("none")) {
                throw new Rejet(403, "requete d'un autre site (Sec-Fetch-Site)");
            }
        }
        if (!methodes.contains(methode)) {
            throw new Rejet(405, "methode autre que " + String.join(", ", methodes));
        }
        if (!methode.equals("GET")) {
            // une requête qui peut écrire dit d'où elle vient. Une page d'un autre site, dans un navigateur ancien, peut faire
            // envoyer un POST sans Origin ni Sec-Fetch-Site : il est refusé.
            List<String> origines = t.valeurs("origin");
            List<String> sites = t.valeurs("sec-fetch-site");
            boolean origine = origines.size() == 1 && origines.get(0).equals(origineAttendue);
            boolean site = sites.size() == 1 && sites.get(0).equals("same-origin");
            if (!origine && !site) {
                throw new Rejet(403, "requete qui peut ecrire sans Origin " + origineAttendue + " ni Sec-Fetch-Site"
                        + " same-origin");
            }
        }
        if (badge) {
            // jamais de Transfer-Encoding ni d'Expect ; le Content-Length se contrôle route par route.
            if (!t.valeurs("transfer-encoding").isEmpty() || !t.valeurs("expect").isEmpty()) {
                throw new Rejet(400, "Transfer-Encoding ou Expect : refuse");
            }
        } else if (!t.valeurs("content-length").isEmpty() || !t.valeurs("transfer-encoding").isEmpty()) {
            throw new Rejet(400, "corps de requete (Content-Length ou Transfer-Encoding) : refuse");
        }
        if (!cible.startsWith("/") || cible.indexOf('#') >= 0) {
            throw new Rejet(400, "cible autre que /chemin?requete");
        }
        return t;
    }

    // ------------------------------------------------------------------ la réponse

    /** Le corps d'une erreur : générique, le même pour un même code ; jamais de détail ni de valeur. */
    static byte[] generique(int code) {
        String m;
        switch (code) {
            case 400:
                m = "requete refusee";
                break;
            case 401:
                m = "connexion requise";
                break;
            case 403:
                // un texte neutre, le même pour l'origine, le jeton et la règle d'écriture ; il ne nomme aucune cause et ne dit pas si
                // une ligne existe.
                m = "acces refuse";
                break;
            case 404:
                m = "introuvable";
                break;
            case 405:
                m = "methode non permise";
                break;
            case 408:
                m = "requete trop lente";
                break;
            case 414:
            case 431:
                m = "requete trop grosse";
                break;
            case 421:
                m = "hote inattendu";
                break;
            case 429:
                m = "trop de requetes";
                break;
            case 501:
                m = "route non servie";
                break;
            case 503:
                m = "service indisponible";
                break;
            case 505:
                m = "version HTTP non prise en charge";
                break;
            default:
                m = "erreur interne";
                break;
        }
        return ("{\"erreur\":\"" + m + "\"}").getBytes(StandardCharsets.US_ASCII);
    }

    /**
     * L'heure d'une réponse, en IMF-fixdate (RFC 9110, 5.6.7 et 6.6.1 : un serveur qui a une horloge la dit) : les noms
     * viennent des énumérations du JDK, jamais des données d'une langue, qui changent d'une version à l'autre.
     */
    static String date(java.time.Instant t) {
        java.time.ZonedDateTime z = t.atZone(java.time.ZoneOffset.UTC);
        return String.format(Locale.ROOT, "%s, %02d %s %04d %02d:%02d:%02d GMT", troisLettres(z.getDayOfWeek().name()),
                z.getDayOfMonth(), troisLettres(z.getMonth().name()), z.getYear(), z.getHour(), z.getMinute(), z.getSecond());
    }

    private static String troisLettres(String nom) {
        return nom.charAt(0) + nom.substring(1, 3).toLowerCase(Locale.ROOT);
    }

    static String raisonDe(int code) {
        switch (code) {
            case 200:
                return "OK";
            case 400:
                return "Bad Request";
            case 401:
                return "Unauthorized";
            case 403:
                return "Forbidden";
            case 404:
                return "Not Found";
            case 405:
                return "Method Not Allowed";
            case 408:
                return "Request Timeout";
            case 414:
                return "URI Too Long";
            case 421:
                return "Misdirected Request";
            case 429:
                return "Too Many Requests";
            case 431:
                return "Request Header Fields Too Large";
            case 501:
                return "Not Implemented";
            case 503:
                return "Service Unavailable";
            case 505:
                return "HTTP Version Not Supported";
            default:
                return "Internal Server Error";
        }
    }

    /** le client n'a pas pris toute sa réponse dans le délai ; le message va au journal, sans aucune valeur. */
    private static final class NonLue extends IOException {
        private static final long serialVersionUID = 1L;

        NonLue() {
            super("reponse non lue en " + Hote.DELAI_D_ECRITURE + " ms");
        }
    }

    /**
     * donne ces octets au système en au plus Hote.DELAI_D_ECRITURE ms EN TOUT, quoi que le client en lise entre-temps ;
     * au-delà, NonLue, et la connexion est rompue (RST : le système ne garde pas la fin de la réponse pour un client
     * qui ne la lit pas). java.net n'a aucun délai d'écriture : le canal passe en mode non bloquant, et ce fil, sans
     * aucun autre, réessaie toutes les PAUSE_D_ECRITURE ms quand il n'y a plus de place. Pas de Selector : sous
     * Windows le JDK en ouvre un par une prise de plus, qui a échoué sur le PC des essais (« Unable to establish
     * loopback connection »). Une connexion sans canal est refusée, jamais servie sans délai.
     */
    private static void envoyer(Socket s, byte[]... octets) throws IOException {
        SocketChannel canal = s.getChannel();
        if (canal == null) {
            throw new IOException("connexion sans canal");
        }
        long debut = System.nanoTime();
        canal.configureBlocking(false);
        for (byte[] o : octets) {
            int n = 0;
            while (n < o.length) {
                if (millisecondes(debut) >= Hote.DELAI_D_ECRITURE) {
                    s.setSoLinger(true, 0);
                    throw new NonLue();
                }
                int k = canal.write(ByteBuffer.wrap(o, n, Math.min(o.length - n, MORCEAU_D_UNE_REPONSE)));
                n += k;
                if (k == 0) {
                    try {
                        Thread.sleep(PAUSE_D_ECRITURE);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException("ecriture interrompue", e);
                    }
                }
            }
        }
        canal.configureBlocking(true);
    }

    /**
     * Écrit la réponse, en un temps borné (envoyer), puis ferme le sens de l'écriture et jette ce que le client envoie
     * encore (au plus 64 Kio, au plus une lecture de DELAI_D_UNE_LECTURE ms) : fermer une connexion qui a des octets
     * non lus enverrait un RST, qui peut effacer la réponse avant que le client ne la lise. Ces DELAI_D_UNE_LECTURE ms
     * doublaient le temps qu'une connexion muette prend à son lecteur. Un client dont le premier octet arriverait à
     * cet instant précis peut perdre ce 408 (le RST) : il n'a perdu qu'un refus.
     */
    private void ecrire(Socket s, int code, byte[] corps, List<String> methodes, List<String> enPlus, boolean jeter,
            Vitrine.Fichier fichier) throws IOException {
        byte[] tete = tete(code, corps.length, methodes, enPlus, fichier);
        try {
            envoyer(s, tete, corps);
        } finally {
            java.util.Arrays.fill(tete, (byte) 0);
        }
        if (!jeter) {
            return;
        }
        byte[] jete = new byte[4096];
        try {
            s.shutdownOutput();
            InputStream in = s.getInputStream();
            int total = 0;
            long fin = System.nanoTime() + DELAI_D_UNE_LECTURE * 1_000_000L;
            while (total < 65536 && System.nanoTime() < fin) {
                int n = in.read(jete);
                if (n < 0) {
                    break;
                }
                total += n;
            }
        } catch (IOException e) {
            // le client n'envoie plus rien, ou a fermé : la réponse est partie
        } finally {
            java.util.Arrays.fill(jete, (byte) 0);
        }
    }

    /** Une réponse JSON (aucun fichier de la page). */
    private void ecrire(Socket s, int code, byte[] corps, List<String> methodes, List<String> enPlus, boolean jeter)
            throws IOException {
        ecrire(s, code, corps, methodes, enPlus, jeter, null);
    }

    /** La tête d'une réponse, en octets : la même pour toutes, celles d'une connexion refusée sans être lue comprises. */
    private byte[] tete(int code, int longueur, List<String> methodes, List<String> enPlus, Vitrine.Fichier fichier) {
        StringBuilder t = new StringBuilder();
        t.append("HTTP/1.1 ").append(code).append(' ').append(raisonDe(code)).append("\r\n");
        t.append("Date: ").append(date(java.time.Instant.now())).append("\r\n");
        t.append("Content-Type: ").append(fichier == null ? "application/json; charset=utf-8" : fichier.type()).append("\r\n");
        t.append("Content-Length: ").append(longueur).append("\r\n");
        t.append(fichier == null ? EN_TETES_FIXES : EN_TETES_D_UNE_PAGE);
        if (code == 405) {
            t.append("Allow: ").append(String.join(", ", methodes)).append("\r\n");
        }
        if (badge && code == 401) {
            t.append("WWW-Authenticate: Badge\r\n");
        }
        for (String e : enPlus) {
            t.append(e).append("\r\n");
        }
        t.append("Connection: close\r\n\r\n");
        return t.toString().getBytes(StandardCharsets.US_ASCII);
    }

    /** Une ligne du journal : sans valeur de la requête (ni requête, ni en-tête), seulement ce que l'hôte en a fait. */
    private void noter(String client, String route, int code, String genre, long motif, long ms, String raison) {
        synchronized (journal) {
            journal.println(Instant.now() + " " + client + " " + Hote.texte(route) + " " + code + " " + genre
                    + (motif >= 0 ? " motif " + motif : "") + " " + ms + " ms" + (raison == null ? "" : " : " + raison));
            journalEnEchec();
        }
    }

    // ------------------------------------------------------------------ la ligne de commande

    static String usage() {
        return "Usage : java -cp <classes>;<runtime-1.3.1.jar>;<wasm-1.3.1.jar>[;<pilote pgjdbc>] Serveur <dossier>"
                + " --empreinte-du-manifeste <sha256> [--port <1024 a 65535, ou 0>] [--temps-max <ms>] [--source <fichier>]"
                + " [--port-de-la-base <n> --base <nom> --role <role de connexion> --role-du-badge <role de connexion du"
                + " badge> --role-de-l-etat <role de connexion de l'etat partage> --secrets-de-la-base <fichier>"
                + " [--empreinte-des-regles <sha256>] [--plusieurs-serveurs]] [--developpement-local]"
                + " [--page <dossier> [--catalogue <port>]] [--inscriptions]\n"
                + "Sert sur 127.0.0.1 seulement les routes d'un module compile avec --http, et, pour un module qui a une"
                + " ligne badge, les routes fixes du badge : la base (127.0.0.1) est alors exigee, par ses trois roles de"
                + " connexion. L'empreinte du manifeste est obligatoire : donnee ici, hors"
                + " du dossier du module. --developpement-local : cookies sans prefixe __Host- ni Secure, affiche au"
                + " demarrage.\n"
                + "--secrets-de-la-base : exige : un fichier hors du dossier du module, par ligne un role de connexion, un"
                + " espace, son mot de passe ; la base doit demander SCRAM.\n"
                + "--developpement-base-sans-mot-de-passe : a sa place, pour developper seulement, sur une base jetable qui laisse"
                + " entrer sans mot de passe : tout programme de la machine y entre aussi ; affiche au demarrage, et sur la"
                + " ligne SERT.\n"
                + "--empreinte-des-regles : l'empreinte qu'ecrit la commande `Hote regles` ; le serveur refuse de"
                + " demarrer si le texte des regles d'acces de la base n'est pas celui-la ; sans elle, aucune suppression ni"
                + " lecture n'est servie.\n"
                + "--plusieurs-serveurs : sans elle, le serveur refuse de demarrer si un autre sert deja cette base ; avec elle,"
                + " sessions, quotas et essais par compte sont communs (dans la base), le plafond d'essais en tout reste par"
                + " serveur, et rien ne controle que tous jouent le meme programme.\n"
                + "--page : sert aussi les fichiers de ce dossier, lus une fois au demarrage (un seul fichier cache, lie ou d'une"
                + " autre extension que celles d'une page fait refuser le demarrage). --catalogue : les lectures de /api/ sont"
                + " demandees au serveur du catalogue, sur 127.0.0.1 et ce port, sans rien des en-tetes du client. --inscriptions : ouvre POST /badge/signup,"
                + " " + Inscriptions.PAR_HEURE + " comptes par heure au plus, pour tous les serveurs de la base ; sans elle, un compte se cree par `Hote compte`.\n"
                + "Pendant le service, avec un badge, une ligne tapee ici : `fermer <adresse>` ferme toutes les"
                + " sessions de ce compte, `fermer tout` celles de tous, pour tous les serveurs de la base.\n"
                + "Arret : fermer le processus (Ctrl+C). Code de retour : 1 module refuse ou port pris, 2 mauvaise"
                + " utilisation, 3 serveur arrete par une erreur apres avoir servi (la derniere ligne du journal la"
                + " nomme, si le journal l'a prise), 4 tas de la machine Java trop petit pour " + Hote.APPELS + " appels a la"
                + " fois (la phrase dit le besoin et l'option -Xmx a donner a java ; rien n'est ouvert).";
    }

    public static void main(String[] args) {
        System.exit(executer(args, System.in, System.out, System.err));
    }

    /** La ligne de commande sans entrée : aucune commande n'est lue (les essais). */
    static int executer(String[] args, PrintStream out, PrintStream err) {
        return executer(args, null, out, err);
    }

    /** La plus longue ligne de commande lue, en octets : `fermer ` et une adresse au plus long (EMAIL_MAX caractères). */
    static final int COMMANDE_MAX = 7 + 4 * Hote.EMAIL_MAX;

    /**
     * `fermer <adresse>` : toutes les sessions de ce compte (Hote.fermerLesSessionsDeLAdresse) ; `fermer tout` :
     * toutes. Le journal dit le nombre de sessions fermées ou pourquoi rien ne l'est, jamais l'adresse, l'identité, ni
     * une ligne inconnue. Une ligne plus longue que COMMANDE_MAX est jetée sans être gardée. La fin de l'entrée arrête
     * ce fil, pas le serveur.
     */
    void commander(InputStream entree) {
        Thread f = new Thread(() -> {
            byte[] lue = new byte[COMMANDE_MAX];
            int n = 0;
            try {
                for (int c = entree.read(); c >= 0; c = entree.read()) {
                    if (c != '\n') {
                        if (n < lue.length) {
                            lue[n] = (byte) c;
                        }
                        n = Math.min(n + 1, lue.length + 1);
                        continue;
                    }
                    if (n > 0 && n <= lue.length && lue[n - 1] == '\r') {
                        n--;
                    }
                    if (n > 0) {
                        noterLaCommande(n > lue.length ? "ligne trop longue : rien n'est fait" : commande(java.util.Arrays
                                .copyOf(lue, n)));
                    }
                    n = 0;
                }
            } catch (IOException | RuntimeException e) {
                noterLaCommande("l'entree ne se lit plus (" + e.getClass().getSimpleName() + ") : plus aucune commande,"
                        + " jusqu'au redemarrage");
            } finally {
                java.util.Arrays.fill(lue, (byte) 0);
            }
        }, "hote-commandes");
        f.setDaemon(true);
        f.start();
    }

    private void noterLaCommande(String quoi) {
        synchronized (journal) {
            journal.println(Instant.now() + " commande : " + quoi);
            journalEnEchec();
        }
    }

    /** joue une ligne de commande et rend ce que le journal en dit : ni l'adresse, ni la ligne. */
    private String commande(byte[] ligne) {
        String debut = "fermer ";
        String l = new String(ligne, StandardCharsets.ISO_8859_1);
        if (!l.startsWith(debut)) {
            return "inconnue : rien n'est fait (fermer <adresse>, ou fermer tout)";
        }
        boolean tout = l.equals("fermer tout");
        Hote.Fermeture f = tout ? hote.fermerToutesLesSessions() : hote.fermerLesSessionsDeLAdresse(
                java.util.Arrays.copyOfRange(ligne, debut.length(), ligne.length));
        String quoi = tout ? "fermer tout" : "fermer un compte";
        switch (f.genre()) {
            case "fermees":
                return quoi + " : " + f.nombre() + " session(s) fermee(s)";
            case "forme":
                return quoi + " : adresse mal formee, rien n'est ferme";
            case "inconnue":
                return quoi + " : aucun compte de cette adresse, rien n'est ferme";
            default:
                return quoi + " : rien n'est ferme (" + f.genre() + ") ; sans la base, aucune requete n'est admise non plus";
        }
    }

    static int executer(String[] args, InputStream entree, PrintStream out, PrintStream err) {
        String dossier = null;
        String empreinte = null;
        Path source = null;
        int port = 0;
        long temps = Hote.TEMPS_PAR_DEFAUT;
        int portDeLaBase = -1;
        String base = null;
        String role = null;
        String roleDuBadge = null;
        String roleDeLEtat = null;
        Path secrets = null;
        boolean sansMotDePasse = false;
        String regles = null;
        boolean developpement = false;
        boolean plusieurs = false;
        Path dossierDeLaPage = null;
        boolean inscriptions = false;
        Catalogue catalogue = null;
        Hote.Options options;
        try {
            for (int k = 0; k < args.length; k++) {
                switch (args[k]) {
                    case "--empreinte-du-manifeste":
                        empreinte = valeur(args, ++k);
                        break;
                    case "--port":
                        port = Integer.parseInt(valeur(args, ++k));
                        break;
                    case "--temps-max":
                        temps = Long.parseLong(valeur(args, ++k));
                        break;
                    case "--source":
                        source = Path.of(valeur(args, ++k));
                        break;
                    case "--port-de-la-base":
                        portDeLaBase = Integer.parseInt(valeur(args, ++k));
                        break;
                    case "--base":
                        base = valeur(args, ++k);
                        break;
                    case "--role":
                        role = valeur(args, ++k);
                        break;
                    case "--role-du-badge":
                        roleDuBadge = valeur(args, ++k);
                        break;
                    case "--role-de-l-etat":
                        roleDeLEtat = valeur(args, ++k);
                        break;
                    case "--secrets-de-la-base":
                        secrets = Path.of(valeur(args, ++k));
                        break;
                    case Base.SANS_MOT_DE_PASSE:
                        sansMotDePasse = true;
                        break;
                    case "--empreinte-des-regles":
                        regles = valeur(args, ++k);
                        if (!regles.matches("[0-9a-f]{64}")) {
                            throw new IllegalArgumentException("empreinte des regles : 64 chiffres hexadecimaux en"
                                    + " minuscules");
                        }
                        break;
                    case "--plusieurs-serveurs":
                        plusieurs = true;
                        break;
                    case "--developpement-local":
                        developpement = true;
                        break;
                    case "--page":
                        dossierDeLaPage = Path.of(valeur(args, ++k));
                        break;
                    case "--catalogue":
                        catalogue = new Catalogue(Integer.parseInt(valeur(args, ++k)));
                        break;
                    case "--inscriptions":
                        inscriptions = true;
                        break;
                    default:
                        if (args[k].startsWith("--") || dossier != null) {
                            throw new IllegalArgumentException("option ou argument inattendu : " + Hote.texte(args[k]));
                        }
                        dossier = args[k];
                        break;
                }
            }
            if (dossier == null) {
                throw new IllegalArgumentException("dossier du module absent");
            }
            if (empreinte == null) {
                throw new IllegalArgumentException("--empreinte-du-manifeste est obligatoire pour servir");
            }
            // Le temps maximal (1 a 60 000 ms) et la forme de l'empreinte (64 chiffres hexadécimaux) : l'usage.
            options = new Hote.Options(temps, source, empreinte);
        } catch (IllegalArgumentException e) {
            err.println("ERREUR : " + Hote.texte(String.valueOf(e.getMessage())));
            err.println(usage());
            return 2;
        }
        Hote h;
        try {
            h = Hote.charger(Path.of(dossier), options);
        } catch (Hote.Refuse | IllegalArgumentException e) {
            out.println("REFUSE : " + Hote.texte(String.valueOf(e.getMessage())));
            return 1;
        }
        boolean laBase = portDeLaBase != -1 || base != null || role != null || roleDuBadge != null || regles != null || plusieurs
                || roleDeLEtat != null || secrets != null || sansMotDePasse;
        if (!h.aUnBadge() && (laBase || developpement)) {
            err.println("ERREUR : --port-de-la-base, --base, --role, --role-du-badge, --role-de-l-etat, --secrets-de-la-base,"
                    + " " + Base.SANS_MOT_DE_PASSE + ", --empreinte-des-regles, --plusieurs-serveurs et --developpement-local ne valent que pour un module qui a une ligne badge");
            err.println(usage());
            return 2;
        }
        // Unisson : la page est lue avant d'ouvrir quoi que ce soit ; un dossier refusé ne laisse rien derrière lui.
        Vitrine page;
        try {
            page = dossierDeLaPage == null ? null : Vitrine.lire(dossierDeLaPage);
        } catch (Hote.Refuse e) {
            out.println("REFUSE : " + Hote.texte(e.getMessage()));
            return 1;
        }
        Ouvertures ouvertures = new Ouvertures(page, inscriptions ? new Inscriptions() : null, catalogue);
        // Aucune option ne retire ce contrôle : sous un tas trop petit, le serveur ne démarre pas.
        String tas = h.refusDuTas(Runtime.getRuntime().maxMemory());
        if (tas != null) {
            out.println("REFUSE : " + tas);
            return CODE_TAS;
        }
        if (h.aUnBadge()) {
            Base.Configuration application;
            Base.Configuration duBadge;
            Base.Configuration deLEtat;
            try {
                if (portDeLaBase == -1 || base == null || role == null || roleDuBadge == null || roleDeLEtat == null) {
                    throw new IllegalArgumentException("module avec badge : --port-de-la-base, --base, --role,"
                            + " --role-du-badge et --role-de-l-etat sont exiges");
                }
                java.util.Map<String, String> lus = Base.acces(secrets, sansMotDePasse, Path.of(dossier));
                application = Base.configuration(portDeLaBase, base, role, lus);
                duBadge = Base.configuration(portDeLaBase, base, roleDuBadge, lus);
                deLEtat = Base.configuration(portDeLaBase, base, roleDeLEtat, lus);
            } catch (Hote.Refuse e) {
                out.println("REFUSE : " + Hote.texte(e.getMessage()));
                return 1;
            } catch (IllegalArgumentException e) {
                err.println("ERREUR : " + Hote.texte(String.valueOf(e.getMessage())));
                err.println(usage());
                return 2;
            }
            try {
                h.ouvrirLaBase(application);
                h.reserverLaBase(plusieurs);
                if (regles != null) {
                    h.controlerLesRegles(regles);
                }
                h.ouvrirLeBadge(duBadge);
                h.ouvrirLEtat(deLEtat);
            } catch (Hote.Refuse e) {
                h.fermerLaBase();
                out.println("REFUSE : " + Hote.texte(e.getMessage()));
                return 1;
            }
        }
        Serveur v;
        try {
            v = demarrer(h, port, out, developpement, err, ouvertures);
        } catch (Hote.Refuse e) {
            h.fermerLaBase();
            out.println("REFUSE : " + Hote.texte(e.getMessage()));
            return 1;
        } catch (IOException e) {
            h.fermerLaBase();
            out.println("REFUSE : le serveur ne peut pas ecouter sur 127.0.0.1:" + port + " ("
                    + e.getClass().getSimpleName() + ")");
            return 1;
        }
        List<String> servies = new ArrayList<>();
        boolean creations = false;
        boolean modifications = false;
        boolean suppressions = false;
        boolean lectures = false;
        for (String nom : h.routes().keySet()) {
            servies.add(nom + " (" + h.serviceDe(nom) + ")");
            creations |= h.aUnBadge() && h.octetsDuCorpsDe(nom) > 0 && !h.modifieParChemin(nom);
            modifications |= h.aUnBadge() && h.modifieParChemin(nom);
            suppressions |= h.aUnBadge() && h.supprimeParChemin(nom);
            lectures |= h.aUnBadge() && nom.startsWith("GET /") && h.serviEnHttp(nom) && !h.serviceDe(nom).equals("http");
        }
        // le mode de développement local se lit aussi sur la ligne que l'on regarde (BD83b).
        boolean controlees = h.reglesControlees();
        if (sansMotDePasse) {
            err.println("ATTENTION : BASE SANS MOT DE PASSE (" + Base.SANS_MOT_DE_PASSE + ") : tout programme de cette machine"
                    + " peut se connecter a la base sous les roles de ce serveur. Pour developper seulement, jamais avec"
                    + " des donnees reelles.");
        }
        out.println("SERT : http://127.0.0.1:" + v.port() + "/" + (developpement ? " (MODE DE DEVELOPPEMENT LOCAL)" : "")
                + " ; routes : " + Hote.texte(String.join(" ; ", servies))
                + (plusieurs ? " ; plusieurs serveurs admis sur cette base (--plusieurs-serveurs), sans controle"
                + " qu'ils jouent le meme programme" : "")
                + (sansMotDePasse ? " ; BASE SANS MOT DE PASSE (" + Base.SANS_MOT_DE_PASSE + ")" : "")
                + (creations && !controlees ? " ; creations servies sans ce controle (--empreinte-des-regles)" : "")
                + (modifications && !controlees ? " ; modifications pas servies (--empreinte-des-regles)" : "")
                + (suppressions && !controlees ? " ; suppressions pas servies (--empreinte-des-regles)" : "")
                + (lectures && !controlees ? " ; lectures pas servies (--empreinte-des-regles)" : "")
                + (controlees ? " ; regles de la base controlees" : "")
                + (page == null ? "" : " ; page de " + (page.adresses().size() - 1) + " fichiers, " + page.octets() + " octets")
                + (catalogue == null ? "" : " ; catalogue demande a 127.0.0.1:" + catalogue.port())
                + (inscriptions ? " ; INSCRIPTIONS OUVERTES (" + Inscriptions.PAR_HEURE + " par heure)" : ""));
        out.flush();
        if (entree != null && h.aUnBadge()) {
            v.commander(entree);
        }
        // un journal déjà perdu au démarrage se dit tout de suite, sur le flux d'erreur.
        v.journalEnEchec();
        try {
            v.attendre();
        } catch (InterruptedException e) {
            // Le fil de la ligne de commande interrompu (un banc) : l'écoute et les connexions à la base sont rendues.
            v.close();
            h.fermerLaBase();
            Thread.currentThread().interrupt();
        }
        return v.tombe() ? CODE_TOMBE : 0;
    }

    private static String valeur(String[] args, int k) {
        if (k >= args.length) {
            throw new IllegalArgumentException("valeur manquante apres " + Hote.texte(args[k - 1]));
        }
        return args[k];
    }
}
