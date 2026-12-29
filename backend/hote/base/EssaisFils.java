import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Joué par EssaisBadgeHttp, dont ces lignes complètent le bilan, sur la base dv_badge. Aucun essai ne juge une
 * durée : chacun regarde un ordre, un nombre de sessions qui attendent dans la base, ou un contenu.
 */
final class EssaisFils {

    private EssaisFils() {
    }

    private static final String MEME = "Sec-Fetch-Site: same-origin";
    private static final String VERROU = "LOCK TABLE \"public\".\"Note\" IN ACCESS EXCLUSIVE MODE";
    private static final int IDENTITES = 8;
    /** Les appels de FL03. */
    private static final int MELES = 10_000;
    private static Path module;
    private static String regles;
    private static int port;

    private static void ligne(boolean ok, String id, String texte) {
        EssaisBadgeHttp.ligne(ok, id, "fils", texte);
    }

    private static String adresse(int k) {
        return "http-fil-" + k + "@essai.fr";
    }

    static void jouer(Connection adm, Path leModule, String lesRegles, int leport) throws Exception {
        module = leModule;
        regles = lesRegles;
        port = leport;
        String[] ids = new String[IDENTITES];
        Hote h = hote(port, 10_000);
        try {
            for (int k = 0; k < IDENTITES; k++) {
                EssaisBadgeHttp.SECRETS.add(adresse(k));
                if (!h.creerUnCompte(EssaisBadgeHttp.b(adresse(k)), EssaisBadgeHttp.b(EssaisBadgeHttp.MDP)).genre().equals("cree")) {
                    throw new IllegalStateException("un compte d'essai n'est pas cree");
                }
                ids[k] = EssaisBadgeHttp.identite(adm, adresse(k));
                EssaisBadgeHttp.executer(adm, "INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\")"
                        + " SELECT pg_catalog.gen_random_uuid(), '" + ids[k] + "', 'fil " + k + " note ' || n, 'corps', false FROM"
                        + " pg_catalog.generate_series(1, 3) AS n");
            }
            huitPuisLaNeuvieme(adm, h);
            meles(h, ids);
            fermetures(adm, h);
            clientsLents(h);
            unJetonUneConnexion();
            fermerPendantQuUnAppelPart(h);
            h.fermerLaBase();
            motsDePasse();
            laConnexionDuBadge(adm);
            commitPerdu(adm, ids[0]);
            unEcartArreteTout(adm);
            demarrageIncomplet(adm);
            unTasTropPetit();
        } finally {
            h.fermerLaBase();
            for (String i : ids) {
                if (i != null) {
                    EssaisBadgeHttp.executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"author\" = '" + i + "'",
                            "DELETE FROM \"public\".\"User\" WHERE \"id\" = '" + i + "'");
                }
            }
        }
    }

    private static Hote hote(int portDeLaBase, long temps) throws Exception {
        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(temps, null, Hote.sha256(Files.readAllBytes(module.resolve(
                "manifeste.txt")))));
        EssaisBadgeHttp.HOTES.add(h);
        h.ouvrirLaBase(Jetable.configuration(portDeLaBase, EssaisBadgeHttp.BASE, EssaisBadgeHttp.HWEB));
        h.reserverLaBase(true);
        h.controlerLesRegles(regles);
        h.ouvrirLeBadge(EssaisBadgeHttp.conf(EssaisBadgeHttp.HCLE));
        return h;
    }

    private static EssaisBadgeHttp.Reponse page(int p, EssaisBadgeHttp.Qui q) throws Exception {
        return EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "GET", "/notes", MEME, q.cookie())));
    }

    private static <T> FutureTask<T> lancer(Callable<T> c) {
        FutureTask<T> f = new FutureTask<>(c);
        Thread t = new Thread(f, "essai-fil");
        t.setDaemon(true);
        t.start();
        return f;
    }

    private static <T> T fin(FutureTask<T> f) throws Exception {
        return f.get(30, TimeUnit.SECONDS);
    }

    /** Les sessions de l'hôte qui attendent un verrou dans la base. */
    private static int bloquees(Connection adm) throws Exception {
        return Integer.parseInt(EssaisBadgeHttp.valeur(adm, "SELECT count(*)::text FROM pg_catalog.pg_stat_activity WHERE usename"
                + " = '" + EssaisBadgeHttp.HWEB + "' AND wait_event_type = 'Lock'"));
    }

    /** Attend (5 s au plus) que ce nombre de sessions soient bloquées, puis relit 300 ms plus tard ; rend ce qu'il voit. */
    private static int stable(Connection adm, int attendu) throws Exception {
        for (int k = 0; k < 100 && bloquees(adm) < attendu; k++) {
            Thread.sleep(50);
        }
        Thread.sleep(300);
        return bloquees(adm);
    }

    /** Une table verrouillée par une autre connexion, jusqu'à lever(). */
    private static final class Verrou {
        private final Connection c = DriverManager.getConnection(EssaisBadgeHttp.urlDe("postgres"));

        Verrou() throws java.sql.SQLException {
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                s.execute(VERROU);
            }
        }

        void lever() throws java.sql.SQLException {
            c.rollback();
            c.close();
        }
    }

    /** FL01 : dix pages demandées, la table verrouillée : huit sont dans la base, deux attendent leur tour, toutes passent. */
    private static void huitPuisLaNeuvieme(Connection adm, Hote h) throws Exception {
        int p = EssaisBadgeHttp.demarrer(h, new ByteArrayOutputStream(), false).port();
        EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p, adresse(0), "FL01");
        List<FutureTask<Integer>> l = new ArrayList<>();
        int huit;
        int dix;
        boolean aucune = true;
        Verrou v = new Verrou();
        try {
            for (int k = 0; k < 8; k++) {
                l.add(lancer(() -> page(p, q).code()));
            }
            huit = stable(adm, 8);
            l.add(lancer(() -> page(p, q).code()));
            l.add(lancer(() -> page(p, q).code()));
            dix = stable(adm, 9);
            for (FutureTask<Integer> f : l) {
                aucune &= !f.isDone();
            }
        } finally {
            v.lever();
        }
        List<Integer> codes = new ArrayList<>();
        for (FutureTask<Integer> f : l) {
            codes.add(fin(f));
        }
        int distinctes = new HashSet<>(h.pidsDesAppels()).size();
        ligne(huit == 8 && dix == 8 && aucune && codes.size() == 10 && codes.stream().allMatch(c -> c == 200) && distinctes == 8,
                "FL01", "la table verrouillee : huit pages, " + huit + " dans la base ; deux de plus, " + dix + " ; aucune reponse"
                + " avant la levee du verrou : " + aucune + " ; ensuite " + codes + " ; connexions distinctes : " + distinctes);
    }

    /**
     * FL02 : quatre connexions par mot de passe à la fois ; des pages demandées pendant ce temps finissent avant la première, et
     * jamais plus de deux fils ne calculent une empreinte (lu dans la pile des fils, toutes les 2 ms).
     */
    private static void motsDePasse() throws Exception {
        Hote h = hote(port, 10_000);
        int p = EssaisBadgeHttp.demarrer(h, new ByteArrayOutputStream(), false).port();
        EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p, adresse(0), "FL02");
        List<FutureTask<Integer>> l = new ArrayList<>();
        for (int k = 1; k <= 4; k++) {
            String a = adresse(k);
            l.add(lancer(() -> EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.connexion(p, EssaisBadgeHttp.corpsDe(a,
                    EssaisBadgeHttp.MDP))).code()));
        }
        int auPlus = 0;
        long fin = System.nanoTime() + 5_000_000_000L;
        while (auPlus == 0 && System.nanoTime() < fin) {
            auPlus = calculent();
        }
        int page = page(p, q).code();
        boolean avant = l.stream().noneMatch(FutureTask::isDone);
        while (!l.stream().allMatch(FutureTask::isDone) && System.nanoTime() < fin + 25_000_000_000L) {
            auPlus = Math.max(auPlus, calculent());
            Thread.sleep(2);
        }
        List<Integer> codes = new ArrayList<>();
        for (FutureTask<Integer> f : l) {
            codes.add(fin(f));
        }
        ligne(page == 200 && avant && auPlus == 2 && codes.equals(List.of(200, 200, 200, 200)), "FL02", "quatre connexions par mot"
                + " de passe en meme temps " + codes + " ; une page demandee pendant le premier calcul : " + page
                + ", rendue avant la fin de toute connexion : " + avant + " ; empreintes calculees a la fois, au plus : " + auPlus);
        h.fermerLaBase();
    }

    private static int calculent() {
        int n = 0;
        for (StackTraceElement[] pile : Thread.getAllStackTraces().values()) {
            for (StackTraceElement e : pile) {
                if (e.getClassName().equals("Empreintes") && e.getMethodName().equals("deriver")) {
                    n++;
                    break;
                }
            }
        }
        return n;
    }

    /**
     * FL03 : huit identités mêlées sur huit fils, MELES appels en tout, l'identité de chacun tirée au sort (graine fixe) : la
     * réponse est, octet pour octet, celle de cette identité seule. Par l'entrée d'essai qui lit une page (lireUnePage), sans
     * le quota des lectures, qui refuserait la 301e.
     */
    private static void meles(Hote h, String[] ids) throws Exception {
        String[] attendues = new String[IDENTITES];
        boolean propres = true;
        for (int k = 0; k < IDENTITES; k++) {
            attendues[k] = texte(h.lireUnePagePourLeBanc("GET /notes", UUID.fromString(ids[k])));
            for (int i = 0; i < IDENTITES; i++) {
                propres &= attendues[k].contains("\"fil " + i + " note 3\"") == (i == k);
            }
        }
        AtomicInteger faux = new AtomicInteger();
        AtomicInteger joues = new AtomicInteger();
        List<FutureTask<Void>> l = new ArrayList<>();
        for (int f = 0; f < 8; f++) {
            Random r = new Random(9_000 + f);
            l.add(lancer(() -> {
                for (int n = 0; n < MELES / 8; n++) {
                    int k = r.nextInt(IDENTITES);
                    Hote.Issue i = h.lireUnePagePourLeBanc("GET /notes", UUID.fromString(ids[k]));
                    joues.incrementAndGet();
                    if (i.octets() == null || !texte(i).equals(attendues[k])) {
                        faux.incrementAndGet();
                    }
                }
                return null;
            }));
        }
        for (FutureTask<Void> f : l) {
            f.get(300, TimeUnit.SECONDS);
        }
        ligne(propres && joues.get() == MELES && faux.get() == 0, "FL03", IDENTITES + " identites melees sur 8 fils, " + joues
                + " pages : " + faux + " qui n'est pas exactement celle de son identite ; chacune ne porte que ses notes : " + propres);
    }

    private static String texte(Hote.Issue i) {
        return i.octets() == null ? "" : new String(i.octets(), StandardCharsets.UTF_8);
    }

    /**
     * FL05 : une déconnexion attend l'appel en cours de sa session, et un appel de cette session qui attendait encore son tour
     * ne part pas (401). Les autres sessions continuent.
     */
    private static void fermetures(Connection adm, Hote h) throws Exception {
        int p = EssaisBadgeHttp.demarrer(h, new ByteArrayOutputStream(), false).port();
        EssaisBadgeHttp.Qui a = EssaisBadgeHttp.session(p, adresse(5), "FL05");
        EssaisBadgeHttp.Qui b = EssaisBadgeHttp.session(p, adresse(6), "FL05");
        FutureTask<Integer> enCours;
        FutureTask<Integer> enAttente;
        FutureTask<Integer> sortie;
        List<FutureTask<Integer>> autres = new ArrayList<>();
        int bloquees;
        boolean attend;
        Verrou v = new Verrou();
        try {
            enCours = lancer(() -> page(p, a).code());
            stable(adm, 1);
            for (int k = 0; k < 7; k++) {
                autres.add(lancer(() -> page(p, b).code()));
            }
            bloquees = stable(adm, 8);
            enAttente = lancer(() -> page(p, a).code());
            Thread.sleep(300);
            sortie = lancer(() -> EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "POST",
                    "/badge/logout", EssaisBadgeHttp.origine(p), a.cookie(), a.contre()))).code());
            Thread.sleep(500);
            attend = !sortie.isDone();
        } finally {
            v.lever();
        }
        int c1 = fin(enCours);
        int c2 = fin(enAttente);
        int c3 = fin(sortie);
        List<Integer> codes = new ArrayList<>();
        for (FutureTask<Integer> f : autres) {
            codes.add(fin(f));
        }
        ligne(bloquees == 8 && attend && c1 == 200 && c2 == 401 && c3 / 100 == 2 && codes.stream().allMatch(c -> c == 200), "FL05",
                "une deconnexion pendant un appel de sa session : elle l'attend " + attend + " (" + c3 + "), l'appel finit " + c1
                + ", celui qui attendait son tour ne part pas " + c2 + " ; l'autre session " + codes);
    }

    /** FL06 : vingt clients qui n'envoient que le début d'une tête ; une page demandée après eux est rendue avant leur fin. */
    private static void clientsLents(Hote h) throws Exception {
        int p = EssaisBadgeHttp.demarrer(h, new ByteArrayOutputStream(), false).port();
        EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p, adresse(7), "FL06");
        List<Socket> lents = new ArrayList<>();
        try {
            for (int k = 0; k < 20; k++) {
                Socket s = new Socket(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), p);
                lents.add(s);
                s.getOutputStream().write(EssaisBadgeHttp.b("GET /notes HTTP/1.1\r\nHost: 127"));
            }
            int code = page(p, q).code();
            int finis = 0;
            for (Socket s : lents) {
                finis += s.getInputStream().available() > 0 ? 1 : 0;
            }
            ligne(code == 200 && finis == 0, "FL06", "vingt clients au milieu de leur tete ; une page demandee apres eux : " + code
                    + ", rendue avant la reponse a aucun d'eux (" + finis + " servis)");
        } finally {
            for (Socket s : lents) {
                s.close();
            }
        }
    }

    private static void unJetonUneConnexion() {
        Hote.Appareils x = new Hote.Appareils(java.time.Clock.systemUTC(), () -> System.nanoTime() / 1_000_000L);
        String jeton = x.poser("adresse");
        String un = x.prendre(jeton, "adresse");
        String deux = x.prendre(jeton, "adresse");
        x.rendre(un);
        String trois = x.prendre(jeton, "adresse");
        ligne(un != null && deux == null && un.equals(trois) && x.prendre(jeton, "une autre") == null, "FL09", "un jeton d'appareil pris"
                + " par une connexion : une seconde en meme temps ne l'a pas (" + (deux == null) + ") ; rendu, il se reprend : "
                + (un != null && un.equals(trois)));
    }

    private static Object champ(Hote h, String nom) throws ReflectiveOperationException {
        java.lang.reflect.Field f = Hote.class.getDeclaredField(nom);
        f.setAccessible(true);
        return f.get(h);
    }

    /** Les appels en cours, à la place de l'ensemble de l'hôte : un ajout y attend les autres fils (EssaisVerrous). */
    private static final class Lent extends HashSet<Object> {
        private static final long serialVersionUID = 1L;
        private final transient EssaisVerrous.RendezVous h = new EssaisVerrous.RendezVous();

        @Override
        public boolean add(Object e) {
            h.getAsLong();
            return super.add(e);
        }
    }

    /**
     * FL10 : des appels se déclarent pendant que quatre fils ferment la même session : quand une fermeture rend la main, aucun
     * appel de cette session n'est en cours, et aucun ne part ensuite (Hote.declarer, Hote.fermerPuisAttendre). Sans HTTP ni
     * base : les méthodes de l'hôte, frappées ensemble.
     */
    private static void fermerPendantQuUnAppelPart(Hote h) throws Exception {
        java.lang.reflect.Method declarer = Hote.class.getDeclaredMethod("declarer", String.class, UUID.class);
        java.lang.reflect.Method retirer = Hote.class.getDeclaredMethod("retirer", Class.forName("Hote$Appel"));
        declarer.setAccessible(true);
        retirer.setAccessible(true);
        Sessions sessions = (Sessions) champ(h, "sessions");
        java.lang.reflect.Field f = Hote.class.getDeclaredField("enCours");
        f.setAccessible(true);
        Object avant = f.get(h);
        Lent lent = new Lent();
        f.set(h, lent);
        try {
            EssaisVerrous.juger((ok, id, groupe, texte) -> ligne(ok, id, texte), "FL10", "une session fermee pendant que des"
                    + " appels partent : rien en cours au retour de la fermeture, rien ne part apres", 200, () -> {
                        UUID qui = UUID.randomUUID();
                        String cookie = sessions.ouvrir(qui).session();
                        AtomicInteger enVol = new AtomicInteger();
                        java.util.concurrent.atomic.AtomicBoolean fermee = new java.util.concurrent.atomic.AtomicBoolean();
                        lent.h.armer();
                        int fautes = EssaisVerrous.somme(EssaisVerrous.ensemble(k -> {
                            if (k >= 12) {
                                h.fermerLesSessionsDe(qui);
                                int restent = enVol.get();
                                fermee.set(true);
                                return restent;
                            }
                            Object a = declarer.invoke(h, cookie, qui);
                            if (a == null) {
                                return 0;
                            }
                            enVol.incrementAndGet();
                            Thread.yield();
                            int apres = fermee.get() ? 1 : 0;
                            enVol.decrementAndGet();
                            retirer.invoke(h, a);
                            return apres;
                        }));
                        return fautes == 0 && lent.isEmpty() ? null : fautes + " appels en cours apres la fermeture, "
                                + lent.size() + " jamais retires";
                    });
        } finally {
            f.set(h, avant);
        }
    }

    /**
     * FL11 : la connexion du badge sert une transaction à la fois (Hote.chercherLeCompte, Hote.ecrireAuBadge) : huit fils
     * ferment sans cesse les sessions de leur compte, cherché par son adresse, pendant que deux autres créent quatre
     * comptes. Chaque fermeture compte les sessions de SON compte ; chaque compte est créé.
     */
    private static void laConnexionDuBadge(Connection adm) throws Exception {
        Hote h = hote(port, 10_000);
        Sessions sessions = (Sessions) champ(h, "sessions");
        String[] neufs = new String[4];
        try {
            UUID[] ids = new UUID[IDENTITES];
            for (int k = 0; k < IDENTITES; k++) {
                ids[k] = UUID.fromString(EssaisBadgeHttp.identite(adm, adresse(k)));
            }
            AtomicInteger creent = new AtomicInteger(2);
            List<FutureTask<Integer>> creations = new ArrayList<>();
            for (int c = 0; c < 2; c++) {
                int moi = c;
                for (int n = 0; n < 2; n++) {
                    neufs[2 * c + n] = "http-fil-neuf-" + (2 * c + n) + "@essai.fr";
                    EssaisBadgeHttp.SECRETS.add(neufs[2 * c + n]);
                }
                creations.add(lancer(() -> {
                    try {
                        int crees = 0;
                        for (int n = 0; n < 2; n++) {
                            crees += h.creerUnCompte(EssaisBadgeHttp.b(neufs[2 * moi + n]), EssaisBadgeHttp.b(
                                    EssaisBadgeHttp.MDP)).genre().equals("cree") ? 1 : 0;
                        }
                        return crees;
                    } finally {
                        creent.decrementAndGet();
                    }
                }));
            }
            AtomicInteger recherches = new AtomicInteger();
            List<FutureTask<Integer>> fermetures = new ArrayList<>();
            for (int f = 0; f < IDENTITES; f++) {
                int k = f;
                fermetures.add(lancer(() -> {
                    int fausses = 0;
                    for (int n = 0; n < 50 || creent.get() > 0; n++) {
                        int voulues = (k + n) % 4 + 1;
                        for (int i = 0; i < voulues; i++) {
                            sessions.ouvrir(ids[k]);
                        }
                        Hote.Fermeture x = h.fermerLesSessionsDeLAdresse(EssaisBadgeHttp.b(adresse(k)));
                        recherches.incrementAndGet();
                        if (!x.genre().equals("fermees") || x.nombre() != voulues) {
                            fausses++;
                            sessions.fermerToutesDe(ids[k]);
                        }
                    }
                    return fausses;
                }));
            }
            int crees = 0;
            for (FutureTask<Integer> c : creations) {
                crees += c.get(60, TimeUnit.SECONDS);
            }
            int fausses = 0;
            String exception = "aucune";
            for (FutureTask<Integer> x : fermetures) {
                try {
                    fausses += x.get(60, TimeUnit.SECONDS);
                } catch (java.util.concurrent.ExecutionException e) {
                    exception = e.getCause().getClass().getSimpleName();
                }
            }
            ligne(crees == 4 && fausses == 0 && exception.equals("aucune") && recherches.get() >= 50 * IDENTITES, "FL11",
                    "la connexion du badge, huit fils qui cherchent leur compte et deux qui en creent : " + (recherches.get()
                    >= 50 * IDENTITES ? "400 recherches au moins" : recherches + " recherches") + ", " + fausses
                    + " fermetures fausses, " + crees + " comptes crees sur 4, exception : " + exception);
        } finally {
            h.fermerLaBase();
            for (String a : neufs) {
                if (a != null) {
                    EssaisBadgeHttp.executer(adm, "DELETE FROM \"public\".\"User\" WHERE \"email\" = '" + a + "'");
                }
            }
        }
    }

    /**
     * FL04 : la réponse à un COMMIT se perd sur une des huit connexions de l'hôte (EssaisBadgeHttp.Relais) : les sept autres
     * restent les mêmes, l'appel suivant marche, et la question d'après coup est posée une fois.
     */
    private static void commitPerdu(Connection adm, String idA) throws Exception {
        try (EssaisBadgeHttp.Relais relais = new EssaisBadgeHttp.Relais(port)) {
            Hote h = hote(relais.port(), 5000);
            ByteArrayOutputStream j = new ByteArrayOutputStream();
            int p = EssaisBadgeHttp.demarrer(h, j, false).port();
            EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p, adresse(0), "FL04");
            List<Integer> avant = h.pidsDesAppels();
            relais.couper(true);
            int perdue = EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.poste(p, "/notes", EssaisBadgeHttp.note("FL04 perdue", "le texte de FL04"),
                    EssaisBadgeHttp.origine(p), q.cookie(), q.contre())).code();
            List<Integer> suivantes = new ArrayList<>();
            for (int k = 0; k < 3; k++) {
                suivantes.add(page(p, q).code());
            }
            List<Integer> apres = h.pidsDesAppels();
            int changees = 0;
            for (int k = 0; k < avant.size(); k++) {
                changees += avant.get(k).equals(apres.get(k)) ? 0 : 1;
            }
            List<String> secondes = EssaisBadgeHttp.lignesAvec(j, " apres coup : ");
            ligne(perdue == 500 && avant.size() == 8 && changees == 1 && suivantes.equals(List.of(200, 200, 200)) && secondes.size() == 1
                    && secondes.get(0).endsWith(Base.APRES_COUP_VALIDEE), "FL04", "la reponse au COMMIT perdue sur une connexion ("
                    + perdue + ") : connexions changees " + changees + " sur " + avant.size() + ", les pages suivantes " + suivantes
                    + ", secondes lignes au journal " + secondes.size());
            h.fermerLaBase();
        }
    }

    /**
     * FL07 : un écart vu par une connexion (une politique changée) arrête aussi les sept autres : la politique remise,
     * l'hôte refuse encore (comme avec une seule connexion).
     */
    private static void unEcartArreteTout(Connection adm) throws Exception {
        Hote h = hote(port, 5000);
        int p = EssaisBadgeHttp.demarrer(h, new ByteArrayOutputStream(), false).port();
        EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p, adresse(0), "FL07");
        int avant = page(p, q).code();
        int pendant;
        EssaisBadgeHttp.executer(adm, "ALTER TABLE \"public\".\"Note\" NO FORCE ROW LEVEL SECURITY");
        try {
            pendant = page(p, q).code();
        } finally {
            EssaisBadgeHttp.executer(adm, "ALTER TABLE \"public\".\"Note\" FORCE ROW LEVEL SECURITY");
        }
        List<Integer> apres = new ArrayList<>();
        for (int k = 0; k < 9; k++) {
            apres.add(page(p, q).code());
        }
        ligne(avant == 200 && pendant == 500 && apres.stream().allMatch(c -> c == 500), "FL07", "la securite par ligne relachee le temps"
                + " d'une page : " + avant + ", " + pendant + " ; remise, neuf pages : " + apres);
        h.fermerLaBase();
    }

    /** FL08 : la base n'admet que cinq connexions (un relais ferme les suivantes) : l'hôte refuse de démarrer, et ne garde que la première. */
    private static void demarrageIncomplet(Connection adm) throws Exception {
        String compte = "SELECT count(*)::text FROM pg_catalog.pg_stat_activity WHERE usename = '" + EssaisBadgeHttp.HWEB + "'";
        long deja = Long.parseLong(EssaisBadgeHttp.valeur(adm, compte));
        try (EssaisBadgeHttp.Relais relais = new EssaisBadgeHttp.Relais(port)) {
            relais.admettre(5);
            Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(5000, null, Hote.sha256(Files.readAllBytes(module.resolve(
                    "manifeste.txt")))));
            EssaisBadgeHttp.HOTES.add(h);
            String dit = "demarre";
            h.ouvrirLaBase(Jetable.configuration(relais.port(), EssaisBadgeHttp.BASE, EssaisBadgeHttp.HWEB));
            try {
                h.reserverLaBase(true);
            } catch (Hote.Refuse e) {
                dit = e.getMessage();
            }
            long restent = 99;
            for (int k = 0; k < 40 && restent != 1; k++) {
                Thread.sleep(50);
                restent = Long.parseLong(EssaisBadgeHttp.valeur(adm, compte)) - deja;
            }
            ligne(dit.startsWith("une des 8 connexions des appels : ") && dit.contains("SQLSTATE 08") && restent == 1, "FL08", "cinq"
                    + " connexions admises : " + dit + " ; sessions gardees : " + restent);
            h.fermerLaBase();
        }
    }

    /** Le port de la base est une prise de l'essai : aucune connexion n'y arrive. */
    private static void unTasTropPetit() throws Exception {
        Path sortie = EssaisBadgeHttp.travail.resolve("tas-trop-petit.txt");
        try (java.net.ServerSocket base = new java.net.ServerSocket(0, 16, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}))) {
            Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-XX:+UseG1GC", "-Xmx64m",
                    "-cp", System.getProperty("java.class.path"), "Serveur", module.toString(), "--empreinte-du-manifeste", Hote.sha256(
                    Files.readAllBytes(module.resolve("manifeste.txt"))), "--port-de-la-base", String.valueOf(base.getLocalPort()),
                    "--base", EssaisBadgeHttp.BASE, "--role", EssaisBadgeHttp.HWEB, "--role-du-badge", EssaisBadgeHttp.HCLE)
                    .redirectErrorStream(true).redirectOutput(sortie.toFile()).start();
            int code = p.waitFor(20, TimeUnit.SECONDS) ? p.exitValue() : -1;
            p.destroyForcibly();
            p.waitFor(10, TimeUnit.SECONDS);
            String dit = Files.readString(sortie).trim();
            boolean aucune = false;
            base.setSoTimeout(300);
            try {
                base.accept().close();
                dit += " ; une connexion est arrivee";
            } catch (java.net.SocketTimeoutException e) {
                aucune = true;
            }
            ligne(code == 4 && aucune && dit.startsWith("REFUSE : le tas de la machine Java est trop petit pour 8 appels a la fois : il"
                    + " faut 164 Mio ") && dit.endsWith(" -Xmx256m"), "FL12", "le serveur des notes sous -Xmx64m : code " + code
                    + ", aucune connexion vers la base : " + aucune + " ; " + dit);
        }
    }
}
