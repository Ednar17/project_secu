import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

/**
 * Par le réseau, deux requêtes n'arrivent presque jamais dans la même fenêtre de quelques nanosecondes : l'horloge que ces
 * classes reçoivent sert donc de rendez-vous (RendezVous). Elle est lue DANS la méthode verrouillée : sans verrou, les fils
 * s'y retrouvent et repartent ensemble ; avec le verrou, personne ne rejoint celui qui y est, il repart après ATTENTE.
 *
 * Sans base ni réseau ; lancés par EssaisBadge (hote.ps1). Seul, pour rejouer : java -cp &lt;classes&gt;
 * EssaisVerrous 20 [VR01 ...]
 */
public final class EssaisVerrous {

    private EssaisVerrous() {
    }

    static final int FILS = 16;
    private static final int TOURS = 200;
    /** Les fils attendus au rendez-vous, et l'attente de chacun au plus (en ns). */
    private static final int ATTENDUS = 8;
    private static final long ATTENTE = 20_000L;
    /** Un fil qui ne finit pas en tant de secondes tourne sans fin (une table abîmée) : l'essai tombe et n'insiste pas. */
    private static final int PATIENCE = 20;
    /** Des tours faux : l'essai est tombé, le reste n'apprend rien. */
    private static final int ASSEZ = 5;
    private static final long T0 = 1_766_300_000_000L;
    private static final long MINUTE = 60_000L;

    /** Reçoit une ligne d'essai. */
    interface Bilan {
        void ligne(boolean ok, String id, String groupe, String texte);
    }

    /** Ce que fait le fil `k` ; rend un nombre que l'essai juge. */
    interface Travail {
        int faire(int k) throws Exception;
    }

    /** Un tour, sur des objets neufs : null s'il est juste, sinon ce qui ne va pas. */
    interface Tour {
        String jouer() throws Exception;
    }

    /** Un fil a levé une exception, ou ne finit pas (`bloque`) : le tour est faux. */
    static final class Faux extends Exception {
        private static final long serialVersionUID = 1L;
        final boolean bloque;

        Faux(String m, boolean bloque) {
            super(m);
            this.bloque = bloque;
        }
    }

    private static final ExecutorService GROUPE = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "essai-verrou");
        t.setDaemon(true);
        return t;
    });

    /** Une horloge en millisecondes, au même instant pour tous, qui retient les fils quand elle est armée. */
    static final class RendezVous implements LongSupplier {
        volatile long ms;
        private volatile boolean arme;
        private final AtomicInteger arrives = new AtomicInteger();

        void armer() {
            arrives.set(0);
            arme = true;
        }

        void desarmer() {
            arme = false;
        }

        @Override
        public long getAsLong() {
            if (arme) {
                // Par groupes : les ATTENDUS premiers ensemble, puis les suivants, à chaque lecture.
                int groupe = (arrives.getAndIncrement() / ATTENDUS + 1) * ATTENDUS;
                long debut = System.nanoTime();
                while (arrives.get() < groupe && System.nanoTime() - debut < ATTENTE) {
                    Thread.yield();
                }
            }
            return ms;
        }
    }

    /** Joue ce travail sur FILS fils partis ensemble, attend leur fin, et rend le nombre de chacun. */
    static int[] ensemble(Travail t) throws Exception {
        AtomicInteger prets = new AtomicInteger();
        List<Future<Integer>> l = new ArrayList<>();
        for (int f = 0; f < FILS; f++) {
            int k = f;
            l.add(GROUPE.submit(() -> {
                prets.incrementAndGet();
                while (prets.get() < FILS) {
                    Thread.yield();
                }
                return t.faire(k);
            }));
        }
        int[] rendus = new int[FILS];
        String faute = null;
        for (int k = 0; k < FILS; k++) {
            try {
                rendus[k] = l.get(k).get(PATIENCE, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                Throwable c = e.getCause() instanceof InvocationTargetException ? e.getCause().getCause() : e.getCause();
                faute = c.getClass().getSimpleName();
            } catch (TimeoutException e) {
                throw new Faux("un fil ne finit pas en " + PATIENCE + " s", true);
            }
        }
        if (faute != null) {
            throw new Faux("exception " + faute, false);
        }
        return rendus;
    }

    static int somme(int[] t) {
        int n = 0;
        for (int x : t) {
            n += x;
        }
        return n;
    }

    private static String attendu(int voulu, int vu, String quoi) {
        return voulu == vu ? null : quoi + " " + vu + " au lieu de " + voulu;
    }

    /** Joue `tours` tours, moins si ASSEZ sont faux, et écrit la ligne : REUSSI si tous sont justes. */
    static void juger(Bilan b, String id, String quoi, int tours, Tour t) throws Exception {
        if (!seulement.isEmpty() && !seulement.contains(id)) {
            return;
        }
        int faux = 0;
        int joues = 0;
        Map<String, Integer> dits = new TreeMap<>();
        for (boolean fini = false; joues < tours && !fini; joues++) {
            String dit;
            try {
                // Sur un autre fil : ce que le tour fait seul, après, peut tourner sans fin aussi.
                dit = GROUPE.submit(t::jouer).get(3 * PATIENCE, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                dit = e.getCause() instanceof Faux ? e.getCause().getMessage() : "exception " + e.getCause().getClass().getSimpleName();
                fini = !(e.getCause() instanceof Faux) || ((Faux) e.getCause()).bloque;
            } catch (TimeoutException e) {
                dit = "le tour ne finit pas";
                fini = true;
            }
            if (dit != null) {
                faux++;
                fini |= faux >= ASSEZ;
                dits.merge(dit, 1, Integer::sum);
            }
        }
        b.ligne(faux == 0, id, "verrous", quoi + " : " + joues + " tours de " + FILS + " fils ensemble, " + faux + " faux"
                + (faux == 0 ? "" : " " + dits.keySet().stream().limit(4).toList()));
    }

    /** Pour rejouer : les seuls essais à jouer ; vide, tous. */
    private static Set<String> seulement = Set.of();

    static void jouer(Bilan b) throws Exception {
        limiteur(b);
        quotas(b);
        appareils(b);
        sessions(b);
        voies(b);
        malade(b);
        perte(b);
        empreintes(b);
    }

    // ------------------------------------------------------------------ le limiteur des mots de passe

    private interface Essai {
        boolean essayer(Hote.Limiteur l, String cle);
    }

    /** Cinq essais par clé : FILS fils sur une même clé, puis chacun la sienne alors qu'il ne reste que cinq places en tout. */
    private static String plafonds(Essai e, boolean appareils) throws Exception {
        RendezVous h = new RendezVous();
        Hote.Limiteur l = new Hote.Limiteur(h, 5, 30, MINUTE);
        h.armer();
        int admis = somme(ensemble(k -> e.essayer(l, "la meme") ? 1 : 0));
        h.desarmer();
        String dit = attendu(5, admis, "une cle : admis");
        if (dit != null) {
            return dit;
        }
        for (int k = 0; k < 20; k++) {
            e.essayer(l, "avant " + k);
        }
        h.armer();
        admis = somme(ensemble(k -> e.essayer(l, "cle " + k) ? 1 : 0));
        h.desarmer();
        dit = attendu(5, admis, "en tout : admis");
        return dit != null ? dit : attendu(30, appareils ? l.parLesAppareils() : l.enTout(), "comptes");
    }

    /** 200 essais échus et 20 récents : FILS fils demandent ensemble s'il reste de la place ; les 20 restent comptés. */
    private static String place(Essai e, java.util.function.Predicate<Hote.Limiteur> demande,
            java.util.function.ToIntFunction<Hote.Limiteur> comptes) throws Exception {
        RendezVous h = new RendezVous();
        Hote.Limiteur l = new Hote.Limiteur(h, 1000, 1000, MINUTE);
        for (int k = 0; k < 220; k++) {
            h.ms = k < 200 ? 0 : MINUTE / 2;
            e.essayer(l, "cle");
        }
        h.ms = MINUTE;
        h.armer();
        ensemble(k -> demande.test(l) ? 1 : 0);
        h.desarmer();
        return attendu(20, comptes.applyAsInt(l), "essais recents encore comptes");
    }

    private static void limiteur(Bilan b) throws Exception {
        juger(b, "VR01", "Limiteur.essayer : 5 essais de mot de passe par adresse et 30 en tout, au compte pres", TOURS,
                () -> plafonds(Hote.Limiteur::essayer, false));
        juger(b, "VR02", "Limiteur.aDeLaPlace : demander s'il reste de la place n'oublie aucun essai recent", TOURS,
                () -> place(Hote.Limiteur::essayer, Hote.Limiteur::aDeLaPlace, Hote.Limiteur::enTout));
        juger(b, "VR03", "Limiteur.essayerParLAppareil : 5 essais par jeton d'appareil et 30 en tout, au compte pres", TOURS,
                () -> plafonds(Hote.Limiteur::essayerParLAppareil, true));
        juger(b, "VR04", "Limiteur.aDeLaPlacePourLesAppareils : la meme chose pour la voie des appareils", TOURS,
                () -> place(Hote.Limiteur::essayerParLAppareil, Hote.Limiteur::aDeLaPlacePourLesAppareils,
                        Hote.Limiteur::parLesAppareils));
        juger(b, "VR05", "Limiteur.transmettre : une file au plafond le reste sous le jeton neuf", TOURS, () -> {
            Hote.Limiteur l = new Hote.Limiteur(() -> 0L, 1, 1000, MINUTE);
            for (int k = 0; k < FILS * 16; k++) {
                l.essayerParLAppareil("ancien " + k);
            }
            ensemble(k -> {
                for (int n = 0; n < 16; n++) {
                    l.transmettre("ancien " + (k * 16 + n), "neuf " + (k * 16 + n));
                }
                return 0;
            });
            int refuses = 0;
            for (int k = 0; k < FILS * 16; k++) {
                refuses += l.essayerParLAppareil("neuf " + k) ? 0 : 1;
            }
            return attendu(FILS * 16, refuses, "files transmises");
        });
    }

    // ------------------------------------------------------------------ les quotas

    /** Il reste cinq places à cette identité : FILS fils les demandent ensemble. */
    private static String quota(int plafond) throws Exception {
        RendezVous h = new RendezVous();
        Hote.Quota q = new Hote.Quota(h, plafond, Hote.FENETRE_DU_QUOTA);
        UUID qui = new UUID(1, 1);
        for (int k = 0; k < plafond - 5; k++) {
            q.essayer(qui);
        }
        h.armer();
        int admis = somme(ensemble(k -> q.essayer(qui) ? 1 : 0));
        h.desarmer();
        String dit = attendu(5, admis, "admis aux cinq dernieres places de " + plafond + " :");
        return dit != null ? dit : attendu(plafond, q.de(qui), "comptes");
    }

    private static void quotas(Bilan b) throws Exception {
        juger(b, "VR06", "Quota.essayer : " + Hote.CREATIONS_PAR_HEURE + " ecritures par heure et par utilisateur, au compte"
                + " pres", TOURS, () -> quota(Hote.CREATIONS_PAR_HEURE));
        juger(b, "VR07", "Quota.essayer : " + Hote.LECTURES_PAR_HEURE + " lectures par heure et par utilisateur, au compte"
                + " pres", TOURS, () -> quota(Hote.LECTURES_PAR_HEURE));
        juger(b, "VR08", "Quota.aDeLaPlace : demander s'il reste de la place n'oublie aucun appel recent", TOURS, () -> {
            RendezVous h = new RendezVous();
            Hote.Quota q = new Hote.Quota(h, 1000, MINUTE);
            UUID qui = new UUID(1, 1);
            for (int k = 0; k < 220; k++) {
                h.ms = k < 200 ? 0 : MINUTE / 2;
                q.essayer(qui);
            }
            h.ms = MINUTE;
            h.armer();
            ensemble(k -> q.aDeLaPlace(qui) ? 1 : 0);
            h.desarmer();
            return attendu(20, q.de(qui), "appels recents encore comptes");
        });
    }

    // ------------------------------------------------------------------ les jetons d'appareil

    private static Clock murale() {
        return Clock.fixed(Instant.ofEpochMilli(T0), ZoneOffset.UTC);
    }

    private static String empreinte(String jeton) {
        return Hote.sha256(jeton.getBytes(StandardCharsets.US_ASCII));
    }

    /**
     * L'ensemble des jetons pris, à la place de celui de l'hôte, qui a la même réponse mais prend son temps : un ajout ou un
     * retrait y attend les autres fils. Les deux passent sous le verrou des appareils, donc jamais deux à la fois (`meles`).
     */
    private static final class Lent extends java.util.HashSet<String> {
        private static final long serialVersionUID = 1L;
        private final transient RendezVous h = new RendezVous();
        private final AtomicInteger dedans = new AtomicInteger();
        final AtomicInteger meles = new AtomicInteger();

        /** Un ensemble lent, mis dans ces appareils. */
        static Lent dans(Hote.Appareils a) throws ReflectiveOperationException {
            Lent l = new Lent();
            champ(Hote.Appareils.class, "pris").set(a, l);
            l.h.armer();
            return l;
        }

        private void attendre() {
            if (dedans.incrementAndGet() != 1) {
                meles.incrementAndGet();
            }
            h.getAsLong();
        }

        @Override
        public boolean add(String e) {
            boolean absent = !contains(e);
            attendre();
            super.add(e);
            dedans.decrementAndGet();
            return absent;
        }

        @Override
        public boolean remove(Object e) {
            attendre();
            boolean la = super.remove(e);
            dedans.decrementAndGet();
            return la;
        }
    }

    private static void appareils(Bilan b) throws Exception {
        juger(b, "VR09", "Appareils.prendre : un jeton d'appareil n'aide qu'une connexion a la fois", TOURS, () -> {
            Hote.Appareils a = new Hote.Appareils(murale(), () -> 0L);
            String jeton = a.poser("adresse");
            Lent.dans(a);
            int pris = somme(ensemble(k -> a.prendre(jeton, "adresse") != null ? 1 : 0));
            return attendu(1, pris, "connexions aidees");
        });
        juger(b, "VR10", "Appareils.rendre : un jeton rendu se reprend toujours", TOURS, () -> {
            Hote.Appareils a = new Hote.Appareils(murale(), () -> 0L);
            String[] jetons = new String[FILS];
            for (int k = 0; k < FILS; k++) {
                jetons[k] = a.poser("adresse " + k);
            }
            Lent pris = Lent.dans(a);
            int repris = somme(ensemble(k -> {
                int n = 0;
                for (int i = 0; i < 10; i++) {
                    String e = a.prendre(jetons[k], "adresse " + k);
                    n += e != null ? 1 : 0;
                    a.rendre(e);
                }
                return n;
            }));
            String dit = attendu(FILS * 10, repris, "prises");
            return dit != null ? dit : attendu(0, pris.meles.get(), "prises et retours meles");
        });
        juger(b, "VR11", "Appareils.connu : reconnaitre un jeton n'en perd aucun de vivant, et retire les echus", TOURS, () -> {
            RendezVous h = new RendezVous();
            Hote.Appareils a = new Hote.Appareils(murale(), h);
            for (int k = 0; k < 200; k++) {
                a.poser("echu " + k);
            }
            h.ms = Hote.Appareils.DUREE / 2;
            String[] vivants = new String[FILS];
            for (int k = 0; k < FILS; k++) {
                vivants[k] = a.poser("vivant " + k);
            }
            h.ms = Hote.Appareils.DUREE;
            h.armer();
            int connus = somme(ensemble(k -> a.connu(vivants[k]) ? 1 : 0));
            h.desarmer();
            String dit = attendu(FILS, connus, "jetons vivants reconnus");
            return dit != null ? dit : attendu(FILS, a.poses(), "jetons gardes");
        });
        juger(b, "VR12", "Appareils.poser : " + Hote.Appareils.PAR_ADRESSE + " jetons d'appareil par adresse au plus", TOURS,
                () -> {
                    RendezVous h = new RendezVous();
                    Hote.Appareils a = new Hote.Appareils(murale(), h);
                    h.armer();
                    ensemble(k -> a.poser("adresse").length());
                    h.desarmer();
                    return attendu(Hote.Appareils.PAR_ADRESSE, a.poses(), "jetons gardes");
                });
        juger(b, "VR13", "Appareils.retirer : chaque jeton retire l'est, les autres restent", TOURS, () -> {
            Hote.Appareils a = new Hote.Appareils(murale(), () -> 0L);
            String[] jetons = new String[FILS * 17];
            for (int k = 0; k < jetons.length; k++) {
                jetons[k] = empreinte(a.poser("adresse " + k));
            }
            ensemble(k -> {
                for (int n = 0; n < 16; n++) {
                    a.retirer(jetons[k * 17 + n]);
                }
                return 0;
            });
            return attendu(FILS, a.poses(), "jetons gardes");
        });
    }

    // ------------------------------------------------------------------ les sessions

    private static Sessions magasin(LongSupplier h, int parUtilisateur, int enTout) {
        return new Sessions(murale(), h, Duration.ofHours(12), Duration.ofHours(1), parUtilisateur, enTout);
    }

    private interface Usage {
        boolean marche(Sessions s, Sessions.Badge badge, String session, String jeton);
    }

    /**
     * FILS * 16 sessions échues et FILS vivantes : chaque fil use des seize échues qui sont à lui (aucune ne marche, chacune
     * est retirée), puis de sa vivante ; les vivantes restent, et rien d'autre.
     */
    private static String usages(Usage u) throws Exception {
        RendezVous h = new RendezVous();
        Sessions s = magasin(h, 1, 1000);
        Sessions.Ouverture[] o = new Sessions.Ouverture[FILS * 17];
        Sessions.Badge[] badges = new Sessions.Badge[o.length];
        for (int k = 0; k < o.length; k++) {
            h.ms = k < FILS * 16 ? 0 : Duration.ofMinutes(30).toMillis();
            o[k] = s.ouvrir(new UUID(1, k));
            badges[k] = s.chercher(o[k].session());
        }
        h.ms = Duration.ofHours(1).toMillis();
        h.armer();
        int marchent = somme(ensemble(k -> {
            int n = 0;
            for (int i = 0; i < 16; i++) {
                int x = k * 16 + i;
                n += u.marche(s, badges[x], o[x].session(), o[x].jeton()) ? 100 : 0;
            }
            int x = FILS * 16 + k;
            return n + (u.marche(s, badges[x], o[x].session(), o[x].jeton()) ? 1 : 0);
        }));
        h.desarmer();
        String dit = attendu(FILS, marchent, "sessions vivantes servies (une echue compte cent)");
        return dit != null ? dit : attendu(FILS, s.ouvertes(), "sessions gardees");
    }

    private static void sessions(Bilan b) throws Exception {
        juger(b, "VR14", "Sessions.ouvrir : " + Sessions.PAR_UTILISATEUR + " sessions par utilisateur, et le plafond en tout,"
                + " au compte pres", TOURS, () -> {
                    RendezVous h = new RendezVous();
                    Sessions s = magasin(h, Sessions.PAR_UTILISATEUR, 30);
                    h.armer();
                    ensemble(k -> s.ouvrir(new UUID(1, 1)) != null ? 1 : 0);
                    h.desarmer();
                    String dit = attendu(Sessions.PAR_UTILISATEUR, s.ouvertes(), "sessions d'un utilisateur");
                    if (dit != null) {
                        return dit;
                    }
                    for (int k = 0; k < 20; k++) {
                        s.ouvrir(new UUID(2, k));
                    }
                    h.armer();
                    int ouvertes = somme(ensemble(k -> s.ouvrir(new UUID(3, k)) != null ? 1 : 0));
                    h.desarmer();
                    dit = attendu(5, ouvertes, "ouvertes aux cinq dernieres places");
                    return dit != null ? dit : attendu(30, s.ouvertes(), "sessions en tout");
                });
        juger(b, "VR15", "Sessions.trouver : une session echue ne sert pas et sort, une vivante reste", TOURS,
                () -> usages((s, x, session, jeton) -> s.trouver(session) != null));
        juger(b, "VR16", "Sessions.chercher : la meme chose, sans compter d'usage", TOURS,
                () -> usages((s, x, session, jeton) -> s.chercher(session) != null));
        juger(b, "VR17", "Sessions.jetonValide : la meme chose pour le jeton contre les requetes forgees", TOURS,
                () -> usages((s, x, session, jeton) -> s.jetonValide(x, jeton)));
        juger(b, "VR18", "Sessions.jetonDe : la meme chose pour GET /badge", TOURS,
                () -> usages((s, x, session, jeton) -> s.jetonDe(x) != null));
        juger(b, "VR19", "Sessions.fermer : une session se ferme une seule fois, les autres restent", TOURS, () -> {
            Sessions s = magasin(() -> 0L, 1, 1000);
            Sessions.Badge[] badges = new Sessions.Badge[FILS * 17];
            for (int k = 0; k < badges.length; k++) {
                badges[k] = s.chercher(s.ouvrir(new UUID(1, k)).session());
            }
            int fermees = somme(ensemble(k -> {
                int n = 0;
                for (int i = 0; i < 16; i++) {
                    n += s.fermer(badges[k * 17 + i]) ? 1 : 0;
                }
                return n;
            }));
            String dit = attendu(FILS * 16, fermees, "sessions fermees");
            return dit != null ? dit : attendu(FILS, s.ouvertes(), "sessions gardees");
        });
        juger(b, "VR20", "Sessions.fermerToutesDe : toutes celles de l'identite, comptees une fois, et aucune autre", TOURS,
                () -> {
                    Sessions s = magasin(() -> 0L, 100, 1000);
                    for (int k = 0; k < 200; k++) {
                        s.ouvrir(new UUID(1, k % 2));
                    }
                    int fermees = somme(ensemble(k -> s.fermerToutesDe(new UUID(1, 0))));
                    String dit = attendu(100, fermees, "sessions fermees");
                    return dit != null ? dit : attendu(100, s.ouvertes(), "sessions gardees");
                });
        juger(b, "VR21", "Sessions.fermerTout : chaque session vivante comptee une fois, aucune echue", TOURS, () -> {
            RendezVous h = new RendezVous();
            Sessions s = magasin(h, 100, 1000);
            for (int k = 0; k < 600; k++) {
                h.ms = k < 500 ? 0 : Duration.ofMinutes(30).toMillis();
                s.ouvrir(new UUID(1, k / 100));
            }
            h.ms = Duration.ofHours(1).toMillis();
            h.armer();
            int fermees = somme(ensemble(k -> s.fermerTout()));
            h.desarmer();
            return attendu(100, fermees, "sessions fermees");
        });
        juger(b, "VR22", "Sessions.ouvertes : compter les sessions n'en perd aucune", TOURS, () -> {
            RendezVous h = new RendezVous();
            Sessions s = magasin(h, 1, 1000);
            for (int k = 0; k < 520; k++) {
                h.ms = k < 500 ? 0 : Duration.ofMinutes(30).toMillis();
                s.ouvrir(new UUID(1, k));
            }
            h.ms = Duration.ofHours(1).toMillis();
            h.armer();
            int comptees = somme(ensemble(k -> s.ouvertes()));
            h.desarmer();
            return attendu(20 * FILS, comptees, "sessions comptees par tous les fils");
        });
    }

    // ------------------------------------------------------------------ l'hôte : les voies, l'état malade, une perte

    private static Method methode(Class<?> c, String nom, Class<?>... types) throws ReflectiveOperationException {
        Method m = c.getDeclaredMethod(nom, types);
        m.setAccessible(true);
        return m;
    }

    private static Field champ(Class<?> c, String nom) throws ReflectiveOperationException {
        Field f = c.getDeclaredField(nom);
        f.setAccessible(true);
        return f;
    }

    /** Deux appels n'ont jamais la même voie, donc jamais la même connexion ; autant de voies que de fils : tous y entrent. */
    private static void voies(Bilan b) throws Exception {
        Class<?> c = Class.forName("Hote$Voies");
        Constructor<?> neuf = c.getDeclaredConstructor(int.class);
        neuf.setAccessible(true);
        Method prendre = methode(c, "prendre");
        Method rendre = methode(c, "rendre", Class.forName("Hote$Voie"));
        Field toutes = champ(c, "toutes");
        juger(b, "VR23", "Voies.prendre : une voie n'est jamais donnee a deux appels a la fois", TOURS, () -> {
            Object voies = neuf.newInstance(FILS);
            Map<Object, AtomicInteger> tenues = new IdentityHashMap<>();
            for (Object v : (List<?>) toutes.get(voies)) {
                tenues.put(v, new AtomicInteger());
            }
            int doubles = somme(ensemble(k -> {
                int n = 0;
                for (int i = 0; i < 20; i++) {
                    Object v = prendre.invoke(voies);
                    n += tenues.get(v).incrementAndGet() == 1 ? 0 : 1;
                    Thread.yield();
                    tenues.get(v).decrementAndGet();
                    rendre.invoke(voies, v);
                }
                return n;
            }));
            return attendu(0, doubles, "voies donnees deux fois");
        });
    }

    /** Une exception dont la cause, une Error, se demande au rendez-vous : là où rendreMalade a déjà vu l'hôte sain. */
    private static final class Panne extends Exception {
        private static final long serialVersionUID = 1L;
        private final transient RendezVous h;
        private final transient Error erreur;

        Panne(RendezVous h, Error erreur) {
            this.h = h;
            this.erreur = erreur;
        }

        @Override
        public synchronized Throwable getCause() {
            h.getAsLong();
            return erreur;
        }
    }

    private static void malade(Bilan b) throws Exception {
        Method rendre = methode(Hote.class, "rendreMalade", String.class, Throwable.class);
        Field raison = champ(Hote.class, "malade");
        Field classe = champ(Hote.class, "erreurDuMalade");
        Error[] erreurs = {new OutOfMemoryError("essai"), new InternalError("essai"), new UnknownError("essai"),
                new StackOverflowError("essai")};
        try {
            juger(b, "VR24", "Hote.rendreMalade : la premiere raison reste, avec l'erreur qui va avec", TOURS, () -> {
                raison.set(null, null);
                classe.set(null, null);
                RendezVous h = new RendezVous();
                String[] vues = new String[FILS];
                h.armer();
                ensemble(k -> {
                    rendre.invoke(null, "raison " + k, new Panne(h, erreurs[k % erreurs.length]));
                    vues[k] = (String) raison.get(null);
                    return 0;
                });
                String derniere = (String) raison.get(null);
                int autres = 0;
                for (String v : vues) {
                    autres += derniere.equals(v) ? 0 : 1;
                }
                String dit = attendu(0, autres, "fils qui ont vu une autre raison");
                int k = Integer.parseInt(derniere.substring("raison ".length()));
                return dit != null ? dit : classe.get(null) == erreurs[k % erreurs.length].getClass() ? null
                        : "l'erreur d'une autre raison";
            });
        } finally {
            // L'état vaut pour tout le processus : rendu sain pour les essais qui suivent.
            raison.set(null, null);
            classe.set(null, null);
        }
    }

    /**
     *  La cause d'une connexion perdue dit si l'hôte peut se reconnecter : une panne après un écart ne l'efface pas.
     */
    private static void perte(Bilan b) throws Exception {
        Constructor<?> neuf = Base.class.getDeclaredConstructors()[0];
        neuf.setAccessible(true);
        Object[] rien = new Object[neuf.getParameterCount()];
        for (int k = 0; k < rien.length; k++) {
            Class<?> t = neuf.getParameterTypes()[k];
            rien[k] = t == long.class ? (Object) 0L : t == int.class ? (Object) 0 : t == boolean.class ? (Object) false : null;
        }
        Method perdre = methode(Base.class, "perdre", String.class);
        juger(b, "VR25", "Base.perdre : la premiere cause d'une perte reste", TOURS / 2, () -> {
            Base[] bases = new Base[100];
            for (int k = 0; k < bases.length; k++) {
                bases[k] = (Base) neuf.newInstance(rien);
            }
            String[][] vues = new String[FILS][bases.length];
            AtomicInteger[] arrives = new AtomicInteger[bases.length];
            java.util.Arrays.setAll(arrives, k -> new AtomicInteger());
            ensemble(k -> {
                for (int n = 0; n < bases.length; n++) {
                    // Les fils se retrouvent devant chaque connexion : deux au moins la perdent au même moment.
                    arrives[n].incrementAndGet();
                    for (int i = 0; i < 2000 && arrives[n].get() < 4; i++) {
                        Thread.onSpinWait();
                    }
                    perdre.invoke(bases[n], "cause " + k);
                    vues[k][n] = bases[n].cause();
                }
                return 0;
            });
            int changees = 0;
            for (int n = 0; n < bases.length; n++) {
                for (int k = 0; k < FILS; k++) {
                    if (!bases[n].cause().equals(vues[k][n])) {
                        changees++;
                        break;
                    }
                }
            }
            return attendu(0, changees, "causes remplacees");
        });
    }

    // ------------------------------------------------------------------ les compteurs des empreintes (pour les bancs)

    private static void empreintes(Bilan b) throws Exception {
        Method calculer = methode(Empreintes.class, "calculer", byte[].class, byte[].class, int.class);
        Method completer = methode(Empreintes.class, "completer", byte[].class, byte[].class, int.class);
        byte[] motDePasse = "un mot de passe d'essai".getBytes(StandardCharsets.US_ASCII);
        byte[] sel = new byte[Empreintes.OCTETS_DU_SEL];
        juger(b, "VR26", "Empreintes.calculer : aucun calcul oublie", TOURS / 10, () -> {
            Empreintes e = new Empreintes();
            ensemble(k -> {
                for (int n = 0; n < 200; n++) {
                    calculer.invoke(e, motDePasse, sel, 1);
                }
                return 0;
            });
            return attendu(FILS * 200, (int) e.calculs(), "calculs comptes");
        });
        juger(b, "VR27", "Empreintes.completer : aucune iteration oubliee", TOURS / 10, () -> {
            Empreintes e = new Empreintes();
            ensemble(k -> {
                for (int n = 0; n < 200; n++) {
                    completer.invoke(e, motDePasse, sel, 1);
                }
                return 0;
            });
            return attendu(FILS * 200, e.dernieresIterations(), "iterations comptees");
        });
    }

    /** Rejoue `fois` fois ces essais (tous si `ids` est vide), et rend combien de fois chacun est tombé. */
    static Map<String, Integer> rejouer(int fois, Set<String> ids) throws Exception {
        seulement = ids;
        Map<String, Integer> tombes = new TreeMap<>();
        for (int n = 0; n < fois; n++) {
            jouer((ok, id, groupe, texte) -> {
                if (!ok && tombes.merge(id, 1, Integer::sum) == 1) {
                    System.out.println("ECHOUE  " + id + " " + texte);
                }
            });
        }
        return tombes;
    }

    /** Rejoue les essais `args[0]` fois ; les arguments suivants, s'il y en a, disent lesquels. */
    public static void main(String[] args) throws Exception {
        int fois = args.length == 0 ? 1 : Integer.parseInt(args[0]);
        Map<String, Integer> tombes = rejouer(fois, args.length < 2 ? Set.of()
                : Set.of(java.util.Arrays.copyOfRange(args, 1, args.length)));
        System.out.println("Verrous : " + fois + " passages ; tombes : " + tombes);
        System.exit(tombes.isEmpty() ? 0 : 1);
    }
}
