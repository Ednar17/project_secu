import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * l'état partagé dans la base (hote\Etat.java, les tables `etat$...` de schema.sql), joué contre la base jetable
 * par DEUX serveurs sur la même base dv_etat (base.ps1 la crée, avec les rôles dv_etat_app* ; ici, les rôles de
 * connexion). Les deux serveurs sont dans un seul processus, chacun son Hote, ses connexions, son port : ils ne
 * partagent que la base ; deux processus, sur deux machines, ne sont pas joués.
 *
 *   java -cp ... EssaisEtat <dossier de travail> <port de la base> <module de notes-badge compile avec --http --role dv_etat_app>
 *   <module de gros-corps.lg, compile de meme, installe dans dv_etat_gros>
 */
public final class EssaisEtat {

    private EssaisEtat() {
    }

    private static final String APP = "dv_etat_app";
    private static final String BADGE = "dv_etat_app_badge";
    private static final String ETAT = "dv_etat_app_etat";
    private static final String WEB = "dv_etat_web";
    private static final String CLE = "dv_etat_cle";
    private static final String TENUE = "dv_etat_tenue";
    private static final String AUTRE = "dv_etat_autre";
    private static final String BASE = "dv_etat";
    private static final String VIDE = "dv_etat_vide";
    private static final String MEME = "Sec-Fetch-Site: same-origin";
    private static final String[] TABLES = {"etat$session", "etat$compte", "etat$appareil", "etat$cle"};
    private static final Duration ABSOLUE = Duration.ofHours(12);
    private static final Duration INACTIVE = Duration.ofMinutes(30);

    private static int reussis;
    private static int echoues;
    private static int port;
    private static Path module;
    private static Path travail;
    private static Path gros;
    private static String regles;
    private static Connection adm;
    private static final List<Hote> HOTES = new ArrayList<>();
    private static final List<Serveur> SERVEURS = new ArrayList<>();
    private static final List<Etat> ETATS = new ArrayList<>();

    private static void ligne(boolean ok, String id, String texte) {
        if (ok) {
            reussis++;
        } else {
            echoues++;
        }
        System.out.println(String.format("%-7s %-5s [etat] %s", ok ? "REUSSI" : "ECHOUE", id, Hote.texte(texte)));
    }

    public static void main(String[] args) throws Exception {
        travail = Files.createDirectories(Path.of(args[0]).toAbsolutePath().normalize());
        port = Integer.parseInt(args[1]);
        module = Path.of(args[2]).toAbsolutePath().normalize();
        gros = Path.of(args[3]).toAbsolutePath().normalize();
        System.out.println("L'etat partage : deux serveurs sur la base jetable 127.0.0.1:" + port + "/" + BASE);
        try {
            adm = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + BASE + "?user=postgres&sslmode=disable");
            jouer();
        } catch (Exception e) {
            ligne(false, "ET/X", "essai interrompu : " + e.getClass().getSimpleName() + " : " + e.getMessage() + " "
                    + java.util.stream.Stream.of(e.getStackTrace()).filter(x -> x.getClassName().startsWith("Essais")).toList());
        } finally {
            SERVEURS.forEach(Serveur::close);
            HOTES.forEach(Hote::fermerLaBase);
            ETATS.forEach(Etat::fermer);
            if (adm != null) {
                adm.close();
            }
        }
        System.out.println();
        System.out.println("Etat : " + reussis + " REUSSI, " + echoues + " ECHOUE.");
        System.exit(echoues == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ outils

    private static Base.Configuration conf(String role) {
        return Jetable.configuration(port, BASE, role);
    }

    private static String empreinteDuManifeste() throws Exception {
        return Hote.sha256(Files.readAllBytes(module.resolve("manifeste.txt")));
    }

    /** Un hôte chargé comme le serveur le charge (Hote.charger, jamais pour le banc) : tout son état est dans la base. */
    private static Hote hote() throws Exception {
        Hote h = Hote.charger(module, new Hote.Options(5_000, null, empreinteDuManifeste()));
        HOTES.add(h);
        h.ouvrirLaBase(conf(WEB));
        h.reserverLaBase(true);
        h.controlerLesRegles(regles);
        h.ouvrirLeBadge(conf(CLE));
        h.ouvrirLEtat(conf(TENUE));
        return h;
    }

    private static int servir(Hote h, ByteArrayOutputStream journal) throws Exception {
        Serveur v = Serveur.demarrer(h, 0, new PrintStream(journal, true, StandardCharsets.UTF_8), false);
        SERVEURS.add(v);
        return v.port();
    }

    private static Etat etat() throws Exception {
        Etat e = new Etat(conf(TENUE), APP, BADGE);
        ETATS.add(e);
        return e;
    }

    private static String valeur(String sql) throws SQLException {
        return EssaisBadgeHttp.valeur(adm, sql);
    }

    private static int nombre(String sql) throws SQLException {
        return Integer.parseInt(valeur("SELECT (" + sql + ")::text"));
    }

    private static void sql(String... textes) throws SQLException {
        EssaisBadgeHttp.executer(adm, textes);
    }

    private static int badge(int p, String cookie) throws Exception {
        return EssaisBadgeHttp.jeton(p, MEME, cookie).code();
    }

    private static int page(int p, EssaisBadgeHttp.Qui q) throws Exception {
        return EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "GET", "/notes", MEME, q.cookie()))).code();
    }

    private static int creer(int p, EssaisBadgeHttp.Qui q, String corps) throws Exception {
        return EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.poste(p, "/notes", EssaisBadgeHttp.b(corps), EssaisBadgeHttp.origine(p),
                q.cookie(), q.contre())).code();
    }

    private static final String NOTE = "{\"title\":\"un titre\",\"body\":\"un corps\",\"public\":false}";

    /** Joue ces travaux sur ce nombre de fils, tous partis ensemble ; rend le nombre de chaque réponse. */
    private static <T> Map<String, Integer> ensemble(int fils, int travaux, java.util.function.IntFunction<Callable<T>> quoi)
            throws Exception {
        CountDownLatch depart = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger suivant = new java.util.concurrent.atomic.AtomicInteger();
        List<FutureTask<List<String>>> l = new ArrayList<>();
        for (int f = 0; f < fils; f++) {
            FutureTask<List<String>> t = new FutureTask<>(() -> {
                List<String> rendus = new ArrayList<>();
                depart.await();
                for (int k = suivant.getAndIncrement(); k < travaux; k = suivant.getAndIncrement()) {
                    String r;
                    try {
                        r = String.valueOf(quoi.apply(k).call());
                    } catch (Etat.Panne e) {
                        r = "panne";
                    }
                    rendus.add(r);
                }
                return rendus;
            });
            l.add(t);
            Thread fil = new Thread(t, "essai-etat");
            fil.setDaemon(true);
            fil.start();
        }
        depart.countDown();
        Map<String, Integer> vus = new TreeMap<>();
        for (FutureTask<List<String>> t : l) {
            for (String r : t.get(120, TimeUnit.SECONDS)) {
                vus.merge(r, 1, Integer::sum);
            }
        }
        return vus;
    }

    /** Le refus de l'ouverture de l'état, ou "ouvert". */
    private static String ouverture(String role) throws Exception {
        try {
            new Etat(conf(role), APP, BADGE).fermer();
            return "ouvert";
        } catch (Hote.Refuse e) {
            return e.getMessage();
        }
    }

    private static String hoteEnLigne(String entree, String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        PrintStream p = new PrintStream(o, true, StandardCharsets.UTF_8);
        int code = Hote.executer(args, null, new ByteArrayInputStream(EssaisBadgeHttp.b(entree)), p, p);
        String s = o.toString(StandardCharsets.UTF_8);
        return code + " " + s.substring(0, Math.min(s.length(), 400)).trim();
    }

    // ------------------------------------------------------------------ les essais

    private static void jouer() throws Exception {
        sql("CREATE ROLE " + WEB + " LOGIN", "GRANT " + APP + " TO " + WEB, "CREATE ROLE " + CLE + " LOGIN",
                "GRANT " + BADGE + " TO " + CLE, "CREATE ROLE " + TENUE + " LOGIN", "GRANT " + ETAT + " TO " + TENUE,
                Jetable.ARMER);
        String[] r = hoteEnLigne("", Jetable.avec("regles", module.toString(), "--port", "" + port, "--base", VIDE, "--role",
                "postgres", "--empreinte-du-manifeste", empreinteDuManifeste())).split(" ");
        regles = r[r.length - 1];

        methodes();
        droits();
        controles();
        magasins();
        appareils();
        compteurs();

        Hote h1 = hote();
        Hote h2 = hote();
        for (String a : new String[] {"a@essai.fr", "b@essai.fr", "c@essai.fr", "d@essai.fr"}) {
            if (!h1.creerUnCompte(EssaisBadgeHttp.b(a), EssaisBadgeHttp.b(EssaisBadgeHttp.MDP)).genre().equals("cree")) {
                throw new IllegalStateException("un compte d'essai n'est pas cree");
            }
        }
        ByteArrayOutputStream j1 = new ByteArrayOutputStream();
        ByteArrayOutputStream j2 = new ByteArrayOutputStream();
        int p1 = servir(h1, j1);
        int p2 = servir(h2, j2);
        deuxServeurs(p1, p2);
        quotas(p1, p2, h2);
        inscriptions(h1, h2);
        coutDUneInscription();
        pannes(p1, p2, j1);
        coupures(p1, p2);
        baseAbsente();
        fermer(p1, p2);
        aucunJetonEnClair();
        lignesDeCommande();
        secrets();
        grosCorps();
        cout();
        adm.close();
        adm = null;
        EssaisReprise.jouer(EssaisEtat::ligne, port, module, regles, travail, p1, p2, j1, j2);
    }

    /** ET01 : aucune méthode d'un magasin en mémoire ne sert par oubli derrière un magasin en base. */
    private static void methodes() {
        StringBuilder oubliees = new StringBuilder();
        int vues = 0;
        List<String> voulues = List.of("aDeLaPlace", "aDeLaPlacePourLesAppareils", "reserverEnTout", "rendreEnTout", "enTout",
                "parLesAppareils");
        for (Class<?> c : new Class<?>[] {Etat.SessionsEnBase.class, Etat.QuotaEnBase.class, Etat.LimiteurEnBase.class,
            Etat.AppareilsEnBase.class}) {
            for (Method m : c.getSuperclass().getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || Modifier.isPrivate(m.getModifiers()) || m.isSynthetic()
                        || c == Etat.LimiteurEnBase.class && voulues.contains(m.getName())) {
                    continue;
                }
                vues++;
                try {
                    c.getDeclaredMethod(m.getName(), m.getParameterTypes());
                } catch (NoSuchMethodException e) {
                    oubliees.append(' ').append(c.getSimpleName()).append('.').append(m.getName());
                }
            }
        }
        ligne(vues >= 20 && oubliees.isEmpty(), "ET01", vues + " methodes des magasins en memoire, toutes redefinies en base"
                + " (sauf le plafond en tout, par serveur) ; oubliees :" + (oubliees.isEmpty() ? " aucune" : oubliees));
    }

    /** ET02 : l'application et le badge ne lisent ni n'écrivent l'état ; l'état ne lit ni les comptes ni les notes. */
    private static void droits() throws Exception {
        TreeSet<String> admis = new TreeSet<>();
        int joues = 0;
        for (String role : new String[] {WEB, CLE, TENUE}) {
            List<String> essais = new ArrayList<>();
            if (role.equals(TENUE)) {
                for (String t : new String[] {"User", "Note", "Share"}) {
                    essais.add("SELECT 1 FROM public.\"" + t + "\"");
                    essais.add("DELETE FROM public.\"" + t + "\"");
                }
                essais.add("DELETE FROM public.\"etat$cle\"");
                essais.add("UPDATE public.\"etat$cle\" SET seule = true");
            } else {
                for (String t : TABLES) {
                    essais.add("SELECT 1 FROM public.\"" + t + "\"");
                    essais.add("DELETE FROM public.\"" + t + "\"");
                    essais.add("INSERT INTO public.\"" + t + "\" DEFAULT VALUES");
                    essais.add("TRUNCATE public.\"" + t + "\"");
                }
            }
            try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + BASE + "?user=" + role
                    + "&sslmode=disable"); Statement s = c.createStatement()) {
                for (String e : essais) {
                    joues++;
                    try {
                        s.execute(e);
                        admis.add(role + " : " + e);
                    } catch (SQLException x) {
                        if (!"42501".equals(x.getSQLState())) {
                            admis.add(role + " : " + e + " : " + x.getSQLState());
                        }
                    }
                }
            }
        }
        ligne(joues == 40 && admis.isEmpty(), "ET02", joues + " lectures et ecritures hors de son role (application, badge, etat),"
                + " toutes refusees par la base (42501) ; admises : " + admis);
    }

    /** ET03 : chaque écart de la base refuse le démarrage, et le même hôte s'ouvre une fois l'écart retiré. */
    private static void controles() throws Exception {
        String s = "public.\"etat$session\"";
        String[][] cas = {
            {"droit de trop", "GRANT SELECT ON " + s + " TO " + APP, "REVOKE SELECT ON " + s + " FROM " + APP, "droits"},
            {"droit de trop par une colonne", "GRANT SELECT (identite) ON " + s + " TO " + BADGE,
                "REVOKE SELECT (identite) ON " + s + " FROM " + BADGE, "droits"},
            {"droit a tous", "GRANT DELETE ON " + s + " TO PUBLIC", "REVOKE DELETE ON " + s + " FROM PUBLIC", "droits"},
            {"UPDATE sur la cle", "GRANT UPDATE ON public.\"etat$cle\" TO " + ETAT, "REVOKE UPDATE ON public.\"etat$cle\" FROM " + ETAT,
                "droits"},
            {"droit manquant", "REVOKE DELETE ON " + s + " FROM " + ETAT, "GRANT DELETE ON " + s + " TO " + ETAT, "droits"},
            {"la connexion aussi du cote de l'application", "GRANT " + APP + " TO " + TENUE, "REVOKE " + APP + " FROM " + TENUE,
                "seul role"},
            {"un role des deux cotes", "GRANT " + ETAT + " TO " + WEB, "REVOKE " + ETAT + " FROM " + WEB, "cote"},
            {"BYPASSRLS", "ALTER ROLE " + TENUE + " BYPASSRLS", "ALTER ROLE " + TENUE + " NOBYPASSRLS", "attribut"},
            {"RLS retiree", "ALTER TABLE " + s + " DISABLE ROW LEVEL SECURITY", "ALTER TABLE " + s + " ENABLE ROW LEVEL SECURITY",
                "table de l'etat"},
            {"politique de plus", "CREATE POLICY p ON " + s + " USING (true)", "DROP POLICY p ON " + s, "politiques"},
            {"colonne de plus", "ALTER TABLE " + s + " ADD COLUMN jeton text", "ALTER TABLE " + s + " DROP COLUMN jeton", "colonnes"},
            {"declencheur", "CREATE FUNCTION public.f() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NEW; END'; CREATE TRIGGER g"
                + " BEFORE INSERT ON " + s + " FOR EACH ROW EXECUTE FUNCTION public.f()", "DROP TRIGGER g ON " + s
                + "; DROP FUNCTION public.f()", "declencheur"},
            {"table absente", "ALTER TABLE " + s + " RENAME TO ailleurs", "ALTER TABLE public.ailleurs RENAME TO \"etat$session\"",
                "manque"},
            {"validation differee pour tous", "ALTER ROLE " + TENUE + " SET synchronous_commit = off", "ALTER ROLE " + TENUE
                + " RESET synchronous_commit", "synchronous_commit"},
        };
        List<String> faux = new ArrayList<>();
        String avant = ouverture(TENUE);
        for (String[] c : cas) {
            sql(c[1]);
            String dit;
            try {
                dit = ouverture(TENUE);
            } finally {
                sql(c[2]);
            }
            String apres = ouverture(TENUE);
            if (!dit.contains(c[3]) || !dit.contains("refuse de demarrer") || !apres.equals("ouvert")) {
                faux.add(c[0] + " : " + dit + " / " + apres);
            }
        }
        String web = ouverture(WEB);
        String postgres = ouverture("postgres");
        ligne(avant.equals("ouvert") && faux.isEmpty() && web.contains("seul role") && postgres.contains("refuse de demarrer"), "ET03",
                cas.length + " ecarts poses un a un sur la base : chacun refuse le demarrage, qui reprend une fois l'ecart retire ; le"
                + " role de l'application et le superutilisateur refuses ; faux : " + faux);
    }

    /** ET04 à ET06 : les sessions de deux magasins sur la même base, sans HTTP. */
    private static void magasins() throws Exception {
        Sessions s1 = etat().sessions(ABSOLUE, INACTIVE, 5);
        Sessions s2 = etat().sessions(ABSOLUE, INACTIVE, 5);
        UUID u = UUID.randomUUID();
        Map<String, Integer> vus = ensemble(20, 20, k -> () -> (k % 2 == 0 ? s1 : s2).ouvrir(u) != null);
        int gardees = nombre("SELECT count(*) FROM public.\"etat$session\" WHERE identite = '" + u + "'");
        Sessions.Ouverture o = s1.ouvrir(u);
        int encore = nombre("SELECT count(*) FROM public.\"etat$session\" WHERE identite = '" + u + "'");
        int tombees = s2.fermerToutesDe(u);
        ligne(vus.equals(Map.of("true", 20)) && gardees == 5 && encore == 5 && tombees == 5 && s1.trouver(o.session()) == null, "ET04",
                "vingt ouvertures a la fois par deux serveurs pour un compte " + vus + " : " + gardees + " gardees ; une de plus : "
                + encore + " ; fermees toutes par l'autre serveur : " + tombees);

        // ET05 : les échéances, à l'heure de la base ; l'administration vieillit la ligne.
        List<String> faux = new ArrayList<>();
        String[][] cas = {
            {"ouverte = ouverte - interval '12 hours'", "non"}, {"ouverte = ouverte - interval '11 hours 59 minutes'", "oui"},
            {"vue = vue - interval '30 minutes'", "non"}, {"vue = vue - interval '29 minutes'", "oui"},
            {"vue = vue + interval '1 minute'", "non"}};
        for (String[] c : cas) {
            Sessions.Ouverture x = s1.ouvrir(u);
            sql("UPDATE public.\"etat$session\" SET " + c[0] + " WHERE identite = '" + u + "'");
            boolean un = s1.chercher(x.session()) != null;
            boolean deux = s2.trouver(x.session()) != null;
            if (un != c[1].equals("oui") || deux != un) {
                faux.add(c[0] + " : " + un + ", " + deux);
            }
            s1.fermerToutesDe(u);
        }
        Sessions.Ouverture x = s1.ouvrir(u);
        String vue = "SELECT vue::text FROM public.\"etat$session\" WHERE identite = '" + u + "'";
        String v0 = valeur(vue);
        s2.trouver(x.session());
        boolean gardee = v0.equals(valeur(vue));
        sql("UPDATE public.\"etat$session\" SET vue = vue - interval '4 minutes'");
        String v1 = valeur(vue);
        s2.chercher(x.session());
        boolean cherchee = v1.equals(valeur(vue));
        s2.trouver(x.session());
        boolean repoussee = !v1.equals(valeur(vue)) && nombre("SELECT count(*) FROM public.\"etat$session\" WHERE vue >"
                + " now() - interval '10 seconds'") == 1;
        ligne(faux.isEmpty() && gardee && cherchee && repoussee, "ET05", "les echeances (12 h, 30 min) et une heure de la base revenue"
                + " en arriere, vues de meme par les deux serveurs ; faux : " + faux + " ; le dernier usage n'est reecrit que vieilli"
                + " d'un dixieme : " + gardee + ", " + repoussee + ", et jamais par une recherche : " + cherchee);

        // ET06 : un badge ne vaut que pour son magasin ; la signature ; le jeton contre les requêtes forgées.
        Sessions.Badge b = s1.trouver(x.session());
        char d = x.session().charAt(85);
        String[] forges = {x.session().substring(0, 43), x.session().substring(0, 43) + "A".repeat(43), "A".repeat(43)
            + x.session().substring(43), x.session().substring(43) + x.session().substring(0, 43), x.session().substring(0, 43)
            + x.jeton(), x.session() + "A", x.session().substring(0, 84) + (d == 'A' ? 'E' : 'A') + "=", "", null};
        int admis = 0;
        for (String f : forges) {
            admis += s1.trouver(f) != null || s2.chercher(f) != null ? 1 : 0;
        }
        boolean jeton = s1.jetonValide(b, x.jeton()) && !s1.jetonValide(b, x.session().substring(43)) && !s1.jetonValide(b, null)
                && s2.jetonDe(s2.trouver(x.session())).equals(x.jeton()) && !s2.jetonValide(b, x.jeton());
        ligne(admis == 0 && jeton, "ET06", forges.length + " cookies faux (sans signature, d'un autre, retournes) : " + admis
                + " admis ; le jeton contre les requetes forgees est le meme pour les deux serveurs et ne vaut que par son badge : "
                + jeton);
        s1.fermerTout();
    }

    /** ET07 : un jeton d'appareil n'aide qu'une connexion à la fois, sur les deux serveurs. */
    private static void appareils() throws Exception {
        Etat e1 = etat();
        Hote.Appareils a1 = e1.appareils();
        Hote.Appareils a2 = etat().appareils();
        String adresse = Hote.sha256(EssaisBadgeHttp.b("une adresse"));
        String autre = Hote.sha256(EssaisBadgeHttp.b("une autre"));
        String jeton = a1.poser(adresse);
        Map<String, Integer> pris = ensemble(16, 16, k -> () -> (k % 2 == 0 ? a1 : a2).prendre(jeton, adresse) != null);
        boolean ailleurs = a2.prendre(jeton, autre) == null && a2.valide(jeton, autre) == null;
        a1.rendre(Hote.Appareils.empreinte(jeton));
        boolean rendu = a2.prendre(jeton, adresse) != null;
        sql("UPDATE public.\"etat$appareil\" SET prise = prise - interval '61 seconds'");
        boolean repris = a1.prendre(jeton, adresse) != null;
        sql("UPDATE public.\"etat$appareil\" SET pose = pose - interval '" + Hote.Appareils.DUREE + " milliseconds'");
        boolean echu = !a1.connu(jeton);
        for (int k = 0; k < 7; k++) {
            (k % 2 == 0 ? a1 : a2).poser(adresse);
        }
        int poses = nombre("SELECT count(*) FROM public.\"etat$appareil\"");
        ligne(pris.equals(Map.of("true", 1, "false", 15)) && ailleurs && rendu && repris && echu && poses
                == Hote.Appareils.PAR_ADRESSE, "ET07", "un jeton d'appareil demande seize fois a la fois sur deux serveurs " + pris
                + " ; pas pour une autre adresse : " + ailleurs + " ; rendu, l'autre serveur le prend : " + rendu + " ; repris apres 60 s"
                + " si son serveur est tombe : " + repris + " ; echu : " + echu + " ; sept poses, gardes : " + poses);
        sql("DELETE FROM public.\"etat$appareil\"");
    }

    /** ET08, ET09 : les compteurs, exacts à deux serveurs ; le ménage. */
    private static void compteurs() throws Exception {
        long heure = 3_600_000;
        Etat e1 = etat();
        Etat e2 = etat();
        Hote.Quota q1 = e1.quota("ecriture", 60, heure);
        Hote.Quota q2 = e2.quota("ecriture", 60, heure);
        UUID u = UUID.randomUUID();
        Map<String, Integer> vus = ensemble(4, 200, k -> () -> (k % 2 == 0 ? q1 : q2).essayer(u));
        boolean plein = q1.de(u) == 60 && !q2.aDeLaPlace(u) && q1.aDeLaPlace(UUID.randomUUID());
        sql("UPDATE public.\"etat$compte\" SET instants = ARRAY(SELECT i - interval '1 hour' FROM unnest(instants[1:10]) AS i) ||"
                + " instants[11:60]");
        Map<String, Integer> apres = ensemble(4, 30, k -> () -> (k % 2 == 0 ? q1 : q2).essayer(u));
        Hote.Limiteur l1 = e1.limiteur(5, 30, 60_000, ABSOLUE.toMillis(), INACTIVE.toMillis());
        Hote.Limiteur l2 = e2.limiteur(5, 30, 60_000, ABSOLUE.toMillis(), INACTIVE.toMillis());
        Map<String, Integer> essais = ensemble(4, 24, k -> () -> (k % 2 == 0 ? l1 : l2).essayer("un compte"));
        int rendues = 0;
        for (int k = 0; k < 40; k++) {
            rendues += l1.essayer("compte " + k) ? 1 : 0;
        }
        ligne(vus.equals(Map.of("true", 60, "false", 140)) && plein && apres.equals(Map.of("true", 10, "false", 20))
                && essais.equals(Map.of("true", 5, "false", 19)) && rendues >= 25 && rendues <= 30, "ET08", "deux cents demandes en"
                + " alternant les serveurs, 60 par heure en tout : " + vus + " ; dix sorties de la fenetre : " + apres + " ; essais d'un"
                + " compte, 5 en tout : " + essais + " ; un essai refuse ne prend pas de place dans le plafond du serveur (30) : "
                + rendues + " autres comptes admis ensuite");

        Sessions s = e1.sessions(ABSOLUE, INACTIVE, 5);
        Sessions.Ouverture vivante = s.ouvrir(u);
        s.ouvrir(UUID.randomUUID());
        sql("UPDATE public.\"etat$session\" SET vue = vue - interval '1 hour' WHERE identite <> '" + u + "'",
                "INSERT INTO public.\"etat$compte\" VALUES ('essai', 'vieux', ARRAY[now() - interval '61 minutes'])",
                "INSERT INTO public.\"etat$appareil\" VALUES ('" + "a".repeat(64) + "', '" + "b".repeat(64) + "', now() - interval"
                + " '31 days', NULL)");
        ((Etat.LimiteurEnBase) l1).menageTout();
        int sessions = nombre("SELECT count(*) FROM public.\"etat$session\"");
        int vieux = nombre("SELECT count(*) FROM public.\"etat$compte\" WHERE cle = 'vieux'");
        int appareils = nombre("SELECT count(*) FROM public.\"etat$appareil\"");
        ligne(sessions == 1 && s.trouver(vivante.session()) != null && vieux == 0 && appareils == 0 && q1.de(u) == 60, "ET09",
                "le menage retire la session, le compteur et le jeton d'appareil echus, et rien d'autre : " + sessions + " session, "
                + q1.de(u) + " places encore comptees");
        s.fermerTout();
        sql("DELETE FROM public.\"etat$compte\"");
        for (Etat e : ETATS) {
            e.fermer();
        }
        ETATS.clear();
    }

    /** ET10 à ET12 : par HTTP, une session ouverte sur l'un, admise et fermée sur l'autre ; un redémarrage. */
    private static void deuxServeurs(int p1, int p2) throws Exception {
        EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p1, "a@essai.fr", "ET10");
        int b2 = badge(p2, q.cookie());
        int g2 = page(p2, q);
        int c2 = creer(p2, q, NOTE);
        int g1 = page(p1, q);
        int sortie = EssaisBadgeHttp.envoyer(p2, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p2, "POST", "/badge/logout",
                EssaisBadgeHttp.origine(p2), q.cookie(), q.contre()))).code();
        int[] apres = {page(p1, q), badge(p1, q.cookie()), creer(p1, q, NOTE), page(p2, q)};
        ligne(b2 == 200 && g2 == 200 && c2 == 200 && g1 == 200 && sortie == 200 && Arrays.equals(apres, new int[] {401, 401, 401, 401}),
                "ET10", "session ouverte sur le premier serveur, admise sur le second (GET /badge " + b2 + ", GET /notes " + g2
                + ", POST /notes " + c2 + ") ; fermee sur le second " + sortie + " : des la requete suivante, le premier repond "
                + Arrays.toString(apres));

        EssaisBadgeHttp.Qui r = EssaisBadgeHttp.session(p1, "a@essai.fr", "ET11");
        Hote h3 = hote();
        int p3 = servir(h3, new ByteArrayOutputStream());
        int neuf = page(p3, r);
        EssaisBadgeHttp.Reponse autre = EssaisBadgeHttp.envoyer(p3, EssaisBadgeHttp.connexion(p3, EssaisBadgeHttp.corpsDe("a@essai.fr",
                EssaisBadgeHttp.MDP), r.cookie()));
        int ancienne = page(p1, r);
        ligne(neuf == 200 && autre.code() == 200 && ancienne == 401, "ET11", "un serveur demarre ensuite admet la session deja ouverte ("
                + neuf + ") ; une connexion qui la presente la ferme (" + ancienne + " sur le premier serveur)");
        SERVEURS.remove(SERVEURS.size() - 1).close();
        h3.fermerLaBase();
        sql("DELETE FROM public.\"etat$compte\"");
    }

    private static void quotas(int p1, int p2, Hote h2) throws Exception {
        EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p1, "b@essai.fr", "ET12");
        int faux = creer(p2, q, "{}");
        int compte = nombre("SELECT cardinality(instants) FROM public.\"etat$compte\" WHERE genre = 'ecriture'");
        Map<String, Integer> ecritures = ensemble(8, 100, k -> () -> creer(k % 2 == 0 ? p1 : p2, q, NOTE));
        int notes = nombre("SELECT count(*) FROM public.\"Note\" AS n JOIN public.\"User\" AS u ON u.id = n.author WHERE u.email ="
                + " 'b@essai.fr'");
        ligne(faux == 400 && compte == 1 && ecritures.equals(Map.of("200", 59, "429", 41)) && notes == 59, "ET12", "une ecriture refusee"
                + " par le module compte (" + faux + ", " + compte + ") ; cent creations a la fois sur les deux serveurs : " + ecritures
                + ", " + notes + " lignes ecrites (60 par heure et par compte)");

        Map<String, Integer> lectures = ensemble(8, 400, k -> () -> page(k % 2 == 0 ? p1 : p2, q));
        ligne(lectures.equals(Map.of("200", 300, "429", 100)), "ET13", "quatre cents lectures a la fois sur les deux serveurs : "
                + lectures + " (300 par heure et par compte)");

        Map<String, Integer> essais = ensemble(4, 12, k -> () -> EssaisBadgeHttp.envoyer(k % 2 == 0 ? p1 : p2, EssaisBadgeHttp
                .connexion(k % 2 == 0 ? p1 : p2, EssaisBadgeHttp.corpsDe("c@essai.fr", "un mauvais mot de passe"))).code());
        Hote h3 = hote();
        int p3 = servir(h3, new ByteArrayOutputStream());
        int neuf = EssaisBadgeHttp.envoyer(p3, EssaisBadgeHttp.connexion(p3, EssaisBadgeHttp.corpsDe("c@essai.fr",
                EssaisBadgeHttp.MDP))).code();
        int[] redemarre = {creer(p3, q, NOTE), page(p3, q)};
        ligne(essais.equals(Map.of("401", 5, "429", 7)) && neuf == 429 && Arrays.equals(redemarre, new int[] {429, 429}), "ET14",
                "douze mots de passe essayes sur un compte en alternant : " + essais + " ; un serveur qui demarre ne remet rien a zero :"
                + " connexion " + neuf + ", ecriture et lecture " + Arrays.toString(redemarre));
        SERVEURS.remove(SERVEURS.size() - 1).close();
        h3.fermerLaBase();
        sql("DELETE FROM public.\"etat$compte\"");
    }

    /**
     * ET15 : la base bloquée : 503, vite, rien n'est joué ; un cookie mal signé ne la touche pas ; puis tout reprend.
     */
    private static void pannes(int p1, int p2, ByteArrayOutputStream j1) throws Exception {
        EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p1, "a@essai.fr", "ET15");
        int notes = nombre("SELECT count(*) FROM public.\"Note\"");
        String forge = "Cookie: " + EssaisBadgeHttp.SESSION + "=" + "A".repeat(86);
        int[] codes;
        long debut;
        long plus = 0;
        int faux;
        long tFaux;
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + BASE
                + "?user=postgres&sslmode=disable"); Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            s.execute("LOCK TABLE public.\"etat$session\", public.\"etat$compte\" IN ACCESS EXCLUSIVE MODE");
            debut = System.nanoTime();
            faux = badge(p1, forge);
            tFaux = (System.nanoTime() - debut) / 1_000_000;
            codes = new int[5];
            for (int k = 0; k < codes.length; k++) {
                debut = System.nanoTime();
                codes[k] = k == 0 ? badge(p1, q.cookie()) : k == 1 ? page(p1, q) : k == 2 ? creer(p1, q, NOTE)
                        : k == 3 ? EssaisBadgeHttp.envoyer(p1, EssaisBadgeHttp.connexion(p1, EssaisBadgeHttp.corpsDe("d@essai.fr",
                        EssaisBadgeHttp.MDP))).code() : EssaisBadgeHttp.envoyer(p1, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p1, "POST",
                        "/badge/logout", EssaisBadgeHttp.origine(p1), q.cookie(), q.contre()))).code();
                plus = Math.max(plus, (System.nanoTime() - debut) / 1_000_000);
            }
            c.rollback();
        }
        int[] compteurs;
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + BASE
                + "?user=postgres&sslmode=disable"); Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            s.execute("LOCK TABLE public.\"etat$compte\" IN ACCESS EXCLUSIVE MODE");
            compteurs = new int[] {badge(p1, q.cookie()), page(p1, q), creer(p1, q, NOTE), EssaisBadgeHttp.envoyer(p1,
                    EssaisBadgeHttp.connexion(p1, EssaisBadgeHttp.corpsDe("d@essai.fr", EssaisBadgeHttp.MDP))).code()};
            c.rollback();
        }
        int dites = EssaisBadgeHttp.lignesAvec(j1, "cause " + Hote.CAUSE_ETAT).size();
        int apres = page(p1, q);
        int ecrites = nombre("SELECT count(*) FROM public.\"Note\"") - notes;
        ligne(faux == 401 && tFaux < 400 && Arrays.equals(codes, new int[] {503, 503, 503, 503, 503}) && plus < 2_500 && dites == 8
                && Arrays.equals(compteurs, new int[] {200, 503, 503, 503}) && apres == 200 && ecrites == 0 && page(p2, q) == 200, "ET15", "l'etat verrouille par une autre connexion : badge, page,"
                + " creation, connexion, deconnexion " + Arrays.toString(codes) + ", " + plus + " ms au plus ; les compteurs seuls :"
                + " badge, page, creation, connexion " + Arrays.toString(compteurs) + " ; " + dites + " lignes au"
                + " journal, " + ecrites + " note ecrite ; un cookie mal signe est refuse sans la base (" + faux + ", " + tFaux
                + " ms) ; ensuite " + apres);
    }

    // ------------------------------------------------------------------ les inscriptions, une limite pour tous les serveurs

    /** Un serveur de plus sur cet hôte, les inscriptions ouvertes, son compte en mémoire neuf (comme après un redémarrage). */
    private static int ouvert(Hote h, ByteArrayOutputStream journal) throws Exception {
        Serveur v = Serveur.demarrer(h, 0, new PrintStream(journal, true, StandardCharsets.UTF_8), false, System.err,
                new Serveur.Ouvertures(null, new Inscriptions()));
        SERVEURS.add(v);
        return v.port();
    }

    private static int inscrire(int p, String adresse, String mdp) throws Exception {
        return EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.poste(p, "/badge/signup", EssaisBadgeHttp.corpsDe(adresse, mdp),
                EssaisBadgeHttp.origine(p))).code();
    }

    /**
     * ET24 : quatre inscriptions de plus que la limite, un serveur puis l'autre : la limite est celle de la base entière, et un
     * serveur redémarré ne la rouvre pas. ET24b : une forme refusée ne prend aucune place ; la dernière, demandée aux deux
     * serveurs à la fois, n'est donnée qu'une fois. ET24c : le compte verrouillé, 503, aucun compte, et la place reste libre.
     */
    private static void inscriptions(Hote h1, Hote h2) throws Exception {
        String comptes = "SELECT count(*) FROM public.\"User\"";
        sql("DELETE FROM public.\"etat$compte\"");
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        int[] p = {ouvert(h1, j), ouvert(h2, j)};
        int avant = nombre(comptes);
        Map<Integer, Integer> vus = new TreeMap<>();
        for (int k = 0; k < Inscriptions.PAR_HEURE + 4; k++) {
            vus.merge(inscrire(p[k % 2], "ins" + k + "@essai.fr", EssaisBadgeHttp.MDP), 1, Integer::sum);
        }
        int crees = nombre(comptes) - avant;
        int redemarre = inscrire(ouvert(h1, j), "redemarre@essai.fr", EssaisBadgeHttp.MDP);
        ligne(vus.equals(Map.of(200, Inscriptions.PAR_HEURE, 429, 4)) && crees == Inscriptions.PAR_HEURE && redemarre == 429, "ET24",
                (Inscriptions.PAR_HEURE + 4) + " inscriptions en alternant deux serveurs : " + vus + ", " + crees + " comptes crees ("
                + Inscriptions.PAR_HEURE + " au plus) ; un serveur redemarre : " + redemarre);

        sql("UPDATE public.\"etat$compte\" SET instants = instants[2:]");
        int a = ouvert(h1, j);
        int b = ouvert(h2, j);
        int forme = inscrire(a, "ins-forme@essai.fr", "court");
        avant = nombre(comptes);
        Map<String, Integer> derniere = ensemble(2, 2, k -> () -> inscrire(k == 0 ? a : b, "der" + k + "@essai.fr",
                EssaisBadgeHttp.MDP));
        crees = nombre(comptes) - avant;
        ligne(forme == 400 && derniere.equals(Map.of("200", 1, "429", 1)) && crees == 1, "ET24b", "une seule place libre : une forme"
                + " refusee " + forme + " ne la prend pas ; demandee aux deux serveurs a la fois : " + derniere + ", " + crees
                + " compte cree");

        sql("DELETE FROM public.\"etat$compte\"");
        int c = ouvert(h1, j);
        avant = nombre(comptes);
        int muette;
        try (Connection x = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + BASE
                + "?user=postgres&sslmode=disable"); Statement s = x.createStatement()) {
            x.setAutoCommit(false);
            s.execute("LOCK TABLE public.\"etat$compte\" IN ACCESS EXCLUSIVE MODE");
            muette = inscrire(c, "muette@essai.fr", EssaisBadgeHttp.MDP);
            x.rollback();
        }
        int rien = nombre(comptes) - avant;
        int ensuite = inscrire(c, "muette@essai.fr", EssaisBadgeHttp.MDP);
        ligne(muette == 503 && rien == 0 && ensuite == 200, "ET24c", "le compte partage verrouille : " + muette + ", " + rien
                + " compte cree ; ensuite : " + ensuite);
    }

    /** ET25 : le coût d'une place, en blocs, parmi 10 000 compteurs ; le seuil, 20, est écrit avant la première mesure ; la connexion a déjà servi. */
    private static void coutDUneInscription() throws Exception {
        int seuil = 20;
        sql("DELETE FROM public.\"etat$compte\"", "INSERT INTO public.\"etat$compte\" SELECT 'lecture', gen_random_uuid()::text,"
                + " ARRAY[clock_timestamp()] FROM generate_series(1, 10000)", "ANALYZE public.\"etat$compte\"");
        List<Integer> blocs = new ArrayList<>();
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + BASE + "?user=" + TENUE
                + "&sslmode=disable")) {
            // -1 : la première instruction d'une connexion neuve, sur une autre clé ; elle lit aussi les catalogues, une fois pour toutes
            // (l'hôte garde ses connexions) : dite, pas jugée.
            for (int k = -1; k <= Inscriptions.PAR_HEURE; k++) {
                StringBuilder plan = new StringBuilder();
                try (java.sql.PreparedStatement s = c.prepareStatement("EXPLAIN (ANALYZE, BUFFERS, TIMING OFF) "
                        + Etat.SQL_PRENDRE_UNE_PLACE)) {
                    s.setString(1, "essai");
                    s.setString(2, k < 0 ? "mise en route" : "inscriptions");
                    s.setLong(3, 3_600_000);
                    s.setLong(4, 3_600_000);
                    s.setLong(5, Inscriptions.PAR_HEURE);
                    try (java.sql.ResultSet r = s.executeQuery()) {
                        while (r.next()) {
                            plan.append(r.getString(1)).append('\n');
                        }
                    }
                }
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("Buffers: shared(?: hit=([0-9]+))?(?: read=([0-9]+))?")
                        .matcher(plan);
                blocs.add(m.find() ? Integer.parseInt(m.group(1) == null ? "0" : m.group(1)) + Integer.parseInt(m.group(2) == null
                        ? "0" : m.group(2)) : Integer.MAX_VALUE);
            }
        }
        int neuve = blocs.remove(0);
        int places = nombre("SELECT cardinality(instants) FROM public.\"etat$compte\" WHERE cle = 'inscriptions'");
        int plus = blocs.stream().max(Integer::compare).get();
        ligne(plus <= seuil && places == Inscriptions.PAR_HEURE, "ET25", "une place d'inscription parmi 10 000 compteurs, en blocs : la"
                + " premiere " + blocs.get(0) + ", la derniere " + blocs.get(Inscriptions.PAR_HEURE - 1) + ", refusee "
                + blocs.get(Inscriptions.PAR_HEURE) + " ; au plus " + plus + " (" + seuil + " au plus) ; places prises : " + places
                + " ; la premiere instruction d'une connexion neuve, catalogues compris : " + neuve);
        sql("DELETE FROM public.\"etat$compte\"");
    }

    /**
     * ET23 (la réunion des blocs 1 et 2) : la base disparaît pour tout le serveur, puis revient. La session se lit
     * d'abord, donc c'est l'état partagé qui voit la panne : ses réouvertures manquées doivent ouvrir la pause,
     * pendant laquelle rien n'est demandé à la base ; puis tout revient sans redémarrer, la connexion par mot de passe
     * comprise.
     */
    private static void baseAbsente() throws Exception {
        sql("DELETE FROM public.\"etat$compte\"");
        try (EssaisBadgeHttp.Relais r = new EssaisBadgeHttp.Relais(port)) {
            Hote h = Hote.charger(module, new Hote.Options(5_000, null, empreinteDuManifeste()));
            ByteArrayOutputStream j = new ByteArrayOutputStream();
            Serveur v = null;
            try {
                h.ouvrirLaBase(Jetable.configuration(r.port(), BASE, WEB));
                h.reserverLaBase(true);
                h.controlerLesRegles(regles);
                h.ouvrirLeBadge(Jetable.configuration(r.port(), BASE, CLE));
                h.ouvrirLEtat(Jetable.configuration(r.port(), BASE, TENUE));
                v = Serveur.demarrer(h, 0, new PrintStream(j, true, StandardCharsets.UTF_8), false);
                int p = v.port();
                EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p, "a@essai.fr", "ET23");
                int avant = page(p, q);
                r.refuser(true);
                r.rompre();
                List<Integer> chute = new ArrayList<>();
                while (chute.size() < 12 && EssaisBadgeHttp.lignesAvec(j, "reouvertures manquees de suite").isEmpty()) {
                    chute.add(page(p, q));
                }
                int demandees = r.refusees.get();
                List<Integer> pause = new ArrayList<>();
                long debut = System.nanoTime();
                for (int k = 0; k < 5; k++) {
                    pause.add(k == 4 ? EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.connexion(p, EssaisBadgeHttp.corpsDe("d@essai.fr",
                            EssaisBadgeHttp.MDP))).code() : k == 3 ? creer(p, q, NOTE) : page(p, q));
                }
                long duree = (System.nanoTime() - debut) / 1_000_000;
                int pendant = r.refusees.get() - demandees;
                r.refuser(false);
                List<Integer> retour = new ArrayList<>();
                debut = System.nanoTime();
                while ((retour.isEmpty() || retour.get(retour.size() - 1) != 200) && System.nanoTime() - debut < 15_000_000_000L) {
                    Thread.sleep(200);
                    retour.add(page(p, q));
                }
                long attente = (System.nanoTime() - debut) / 1_000_000;
                int motDePasse = 0;
                for (int k = 0; k < 3 && motDePasse != 200; k++) {
                    motDePasse = EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.connexion(p, EssaisBadgeHttp.corpsDe("d@essai.fr",
                            EssaisBadgeHttp.MDP))).code();
                }
                int levee = EssaisBadgeHttp.lignesAvec(j, "la pause est levee").size();
                ligne(avant == 200 && chute.size() < 12 && chute.stream().allMatch(c -> c == 503) && demandees == 3
                        && pause.equals(List.of(503, 503, 503, 503, 503)) && duree < 1_000 && pendant == 0
                        && retour.get(retour.size() - 1) == 200 && attente < 10_000 && motDePasse == 200 && levee == 1, "ET23",
                        "la base disparait : pages " + chute + ", " + demandees + " reouvertures essayees, puis la pause ; pendant elle, trois"
                        + " pages, une creation, une connexion " + pause + " en " + duree + " ms, " + pendant + " demande a la base ; elle"
                        + " revient : une page passe apres " + attente + " ms, une connexion par mot de passe " + motDePasse
                        + ", la pause dite levee " + levee + " fois");
            } finally {
                if (v != null) {
                    v.close();
                }
                h.fermerLaBase();
            }
        }
    }

    /** ET16 : les connexions de l'état coupées par la base : rouvertes, avec tous leurs contrôles. */
    private static void coupures(int p1, int p2) throws Exception {
        EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p1, "a@essai.fr", "ET16");
        String couper = "SELECT count(pg_terminate_backend(pid)) FROM pg_stat_activity WHERE usename = '" + TENUE + "'";
        int coupees = nombre(couper);
        List<Integer> codes = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            codes.add(page(p1, q));
        }
        sql("GRANT SELECT ON public.\"etat$session\" TO " + APP);
        nombre(couper);
        List<Integer> ecart = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            ecart.add(page(p2, q));
        }
        sql("REVOKE SELECT ON public.\"etat$session\" FROM " + APP);
        int fin = page(p2, q);
        // Le premier serveur tient encore des connexions coupées : chacune coûte un 503, puis se rouvre.
        int perdues = 0;
        while (perdues < 4 && page(p1, q) != 200) {
            perdues++;
        }
        ligne(coupees >= 2 && codes.get(3) == 200 && codes.stream().allMatch(c -> c == 200 || c == 503) && ecart.equals(List.of(503, 503,
                503, 503)) && fin == 200 && perdues <= 2, "ET16", coupees + " connexions coupees par la base : " + codes + " ; coupees encore, un droit de"
                + " trop pose entre-temps : la reouverture le voit " + ecart + " ; retire : " + fin
                + " ; une connexion coupee coute un 503 et un seul, deux au plus par serveur : " + perdues);
    }

    /** ET17 : la commande `fermer`, sans serveur : pour tous les serveurs ; l'adresse jamais en argument ni montrée. */
    private static void fermer(int p1, int p2) throws Exception {
        sql("DELETE FROM public.\"etat$compte\"");
        EssaisBadgeHttp.Qui a = EssaisBadgeHttp.session(p1, "a@essai.fr", "ET17");
        EssaisBadgeHttp.Qui b = EssaisBadgeHttp.session(p2, "b@essai.fr", "ET17");
        String[] args = Jetable.avec("fermer", module.toString(), "--port", "" + port, "--base", BASE, "--role", CLE,
            "--role-de-l-etat", TENUE, "--empreinte-du-manifeste", empreinteDuManifeste());
        String argument = hoteEnLigne("", concat(args, "a@essai.fr"));
        String vide = hoteEnLigne("\n", args);
        String inconnue = hoteEnLigne("personne@essai.fr\n", args);
        int intacte = badge(p2, a.cookie());
        String compte = hoteEnLigne("A@essai.fr\r\n", args);
        int[] apresUn = {badge(p1, a.cookie()), badge(p2, a.cookie()), badge(p1, b.cookie())};
        String tout = hoteEnLigne("tout\n", args);
        int[] apresTout = {badge(p1, b.cookie()), badge(p2, b.cookie())};
        String dit = argument + vide + inconnue + compte + tout;
        ligne(argument.startsWith("2 ") && vide.startsWith("1 REFUSE") && inconnue.startsWith("1 REFUSE") && intacte == 200
                && compte.startsWith("0 FERMEES") && Arrays.equals(apresUn, new int[] {401, 401, 200}) && tout.startsWith("0 FERMEES")
                && Arrays.equals(apresTout, new int[] {401, 401}) && !dit.toLowerCase(java.util.Locale.ROOT).contains("@essai"), "ET17",
                "Hote fermer : l'adresse en argument refusee, une ligne vide ou un compte inconnu ne ferment rien ; un compte : "
                + Arrays.toString(apresUn) + " (lui sur les deux serveurs, puis un autre) ; tout : " + Arrays.toString(apresTout)
                + " ; aucune adresse montree");
    }

    private static String[] concat(String[] a, String... b) {
        String[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    /** Vrai si ce texte contient `n` caractères de suite de `m`, n'importe lesquels (ou `m` entier, s'il est plus court). */
    private static boolean contientUnMorceau(CharSequence texte, String m, int n) {
        String t = texte.toString();
        for (int k = 0; k + n <= Math.max(m.length(), n); k++) {
            if (t.contains(m.substring(k, Math.min(m.length(), k + n)))) {
                return true;
            }
        }
        return false;
    }

    private static void aucunJetonEnClair() throws Exception {
        Etat e = etat();
        Sessions s = e.sessions(ABSOLUE, INACTIVE, 5);
        Sessions.Ouverture o = s.ouvrir(UUID.randomUUID());
        String appareil = e.appareils().poser(Hote.sha256(EssaisBadgeHttp.b("d@essai.fr")));
        e.limiteur(5, 30, 60_000, 1, 1).essayer(Hote.sha256(EssaisBadgeHttp.b("d@essai.fr")));
        StringBuilder tout = new StringBuilder();
        for (String t : TABLES) {
            tout.append(valeur("SELECT string_agg(x::text, ' ') FROM public.\"" + t + "\" AS x"));
        }
        List<String> cherches = new ArrayList<>(EssaisBadgeHttp.SECRETS);
        cherches.addAll(List.of(o.session(), o.jeton(), appareil, "@essai.fr", EssaisBadgeHttp.MDP));
        int vus = 0;
        int joues = 0;
        for (String c : cherches) {
            for (String m : c.length() == 86 ? new String[] {c.substring(0, 43), c.substring(43)} : new String[] {c}) {
                joues++;
                String hexa = java.util.HexFormat.of().formatHex(EssaisBadgeHttp.b(m));
                String brut = m.matches("[A-Za-z0-9_-]{43}") ? java.util.HexFormat.of().formatHex(java.util.Base64.getUrlDecoder()
                        .decode(m)) : hexa;
                vus += contientUnMorceau(tout, m, 12) || contientUnMorceau(tout, hexa, 24) || contientUnMorceau(tout, brut, 24) ? 1 : 0;
            }
        }
        ligne(vus == 0 && joues > 30 && tout.length() > 300, "ET18", joues + " jetons, signatures, adresses et mots de passe cherches"
                + " dans les quatre tables (" + tout.length() + " caracteres), en clair, en hexadecimal et decodes : " + vus);
        s.fermerTout();
    }

    /** ET19 : aucun serveur ne sert un module avec badge sur un état en mémoire. */
    private static void lignesDeCommande() throws Exception {
        Hote h = Hote.charger(module, new Hote.Options(5_000, null, empreinteDuManifeste()));
        String sans;
        try {
            Serveur.demarrer(h, 0, new PrintStream(new ByteArrayOutputStream()), false).close();
            sans = "demarre";
        } catch (Hote.Refuse e) {
            sans = e.getMessage();
        }
        String[] args = Jetable.avec(module.toString(), "--empreinte-du-manifeste", empreinteDuManifeste(), "--port-de-la-base",
            "" + port, "--base", BASE, "--role", WEB, "--role-du-badge", CLE);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        PrintStream p = new PrintStream(o, true, StandardCharsets.UTF_8);
        int absent = Serveur.executer(args, p, p);
        int mauvais = Serveur.executer(concat(args, "--plusieurs-serveurs", "--role-de-l-etat", WEB), p, p);
        ligne(sans.contains("memoire") && absent == 2 && mauvais == 1 && o.toString(StandardCharsets.UTF_8).contains("seul role"), "ET19",
                "un module avec badge sans l'etat partage : le serveur refuse (" + sans + ") ; ligne de commande sans --role-de-l-etat :"
                + " code " + absent + ", avec le role de l'application : code " + mauvais);
    }

    /** ET20, ET21 : le fichier des mots de passe, et une base qui les demande vraiment (SCRAM) ; ET26 : une base qui ne demande rien. */
    private static void secrets() throws Exception {
        byte[] alea = new byte[24];
        new java.security.SecureRandom().nextBytes(alea);
        String bon = java.util.HexFormat.of().formatHex(alea);
        String mauvais = new StringBuilder(bon).reverse() + "0";
        Path f = travail.resolve("secrets-jetables.txt");
        Path dedans = module.resolve("secrets-jetables.txt");
        List<String> dits = new ArrayList<>();
        String[] textes = {AUTRE + " court", AUTRE + bon, AUTRE + "  " + bon, AUTRE + " " + bon + " fin", AUTRE + " " + bon + "\n" + AUTRE
            + " " + bon, "", (AUTRE + " " + bon + "\n").repeat(200)};
        int refuses = 0;
        Map<String, String> lus;
        boolean manque;
        String hba = valeur("SHOW hba_file");
        byte[] avant = Files.readAllBytes(Path.of(hba));
        try {
            for (String t : textes) {
                Files.writeString(f, t);
                refuses += refus(f, dits) ? 1 : 0;
            }
            Files.writeString(dedans, AUTRE + " " + bon + "\n");
            refuses += refus(dedans, dits) ? 1 : 0;
            Files.writeString(f, AUTRE + " " + bon + "\r\n" + TENUE + " " + bon + "\r\n");
            lus = Base.lireLesSecrets(f, module);
            try {
                Base.configuration(port, BASE, WEB, lus);
                manque = false;
            } catch (Hote.Refuse e) {
                manque = true;
                dits.add(e.getMessage());
            }
            Base.Configuration c = Base.configuration(port, BASE, AUTRE, lus);
            dits.add(c.toString());
            boolean cite = dits.toString().contains(bon);
            ligne(refuses == textes.length + 1 && lus.size() == 2 && manque && !cite, "ET20", refuses + " fichiers de mots de passe mal"
                    + " formes ou poses dans le dossier du module, refuses ; un role absent du fichier refuse : " + manque + " ; aucun"
                    + " message ne cite un mot de passe : " + !cite);

            sql("CREATE ROLE " + AUTRE + " LOGIN", "GRANT " + ETAT + " TO " + AUTRE);
            motDePasse(bon);
            Base.Configuration sans = new Base.Configuration("127.0.0.1", port, BASE, AUTRE);
            String juste = ouvrir(c);
            String faux = ouvrir(new Base.Configuration("127.0.0.1", port, BASE, AUTRE, mauvais));
            String aucun = ouvrir(sans);
            // Le temps de l'essai, la base ne demande rien à trois rôles d'essai (jamais au superutilisateur), sur dv_etat seule.
            Files.writeString(Path.of(hba), "host " + BASE + " " + WEB + "," + CLE + "," + AUTRE + " 127.0.0.1/32 trust\n"
                    + new String(avant, StandardCharsets.ISO_8859_1), StandardCharsets.ISO_8859_1);
            sql("SELECT pg_reload_conf()");
            Thread.sleep(1_000);
            String confiance = ouvrir(c);
            String developpement = ouvrir(sans);
            String serveur = enDeveloppement();
            ligne(serveur.contains("ATTENTION : BASE SANS MOT DE PASSE (") && serveur.contains(" ; BASE SANS MOT DE PASSE (")
                    && developpement.equals("ouvert"), "ET26", "une base qui ne demande rien, l'option " + Base.SANS_MOT_DE_PASSE + " : "
                    + developpement + " ; le serveur l'annonce au demarrage, a part et sur sa ligne SERT : " + serveur);
            ligne(!confiance.equals("ouvert") && juste.equals("ouvert") && !faux.equals("ouvert") && !aucun.equals("ouvert")
                    && !(confiance + faux + aucun).contains(bon) && !(faux + aucun).contains(mauvais), "ET21", "la base qui demande SCRAM :"
                    + " bon mot de passe : " + juste + " ; faux : " + faux + " ; aucun : " + aucun + " ; un mot de passe donne a une base"
                    + " qui n'en demande pas (trust) : " + confiance);
        } finally {
            Files.write(Path.of(hba), avant);
            sql("SELECT pg_reload_conf()");
            Files.deleteIfExists(dedans);
            Files.deleteIfExists(f);
        }
    }

    /** Le serveur en ligne de commande, l'option de développement donnée, dans une JVM fille ; ce qu'il dit au démarrage. */
    private static String enDeveloppement() throws Exception {
        Path sortie = travail.resolve("developpement.txt");
        Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx256m", "-cp",
                System.getProperty("java.class.path"), "Serveur", module.toString(), "--empreinte-du-manifeste", empreinteDuManifeste(),
                "--port", "0", "--port-de-la-base", "" + port, "--base", BASE, "--role", WEB, "--role-du-badge", CLE,
                "--role-de-l-etat", AUTRE, "--plusieurs-serveurs", Base.SANS_MOT_DE_PASSE).redirectErrorStream(true)
                .redirectOutput(sortie.toFile()).start();
        try {
            for (int k = 0; k < 400 && p.isAlive() && !Files.readString(sortie).contains("SERT : "); k++) {
                Thread.sleep(50);
            }
            return Files.readString(sortie).strip().replaceAll("\\s*\\R\\s*", " | ");
        } finally {
            p.destroyForcibly();
            p.waitFor(10, TimeUnit.SECONDS);
        }
    }

    /** Le mot de passe d'essai, posé sans passer par le journal de la base (log_statement). */
    private static void motDePasse(String m) throws SQLException {
        sql("SET log_statement = 'none'", "SET log_min_error_statement = 'panic'", "ALTER ROLE " + AUTRE + " PASSWORD '" + m + "'",
                "RESET log_statement", "RESET log_min_error_statement");
    }

    private static boolean refus(Path f, List<String> dits) {
        try {
            Base.lireLesSecrets(f, module);
            return false;
        } catch (Hote.Refuse e) {
            dits.add(e.getMessage());
            return true;
        }
    }

    private static String ouvrir(Base.Configuration c) {
        try {
            new Etat(c, APP, BADGE).fermer();
            return "ouvert";
        } catch (Hote.Refuse e) {
            return e.getMessage();
        }
    }

    private static void grosCorps() throws Exception {
        String e = Hote.sha256(Files.readAllBytes(gros.resolve("manifeste.txt")));
        Hote h = Hote.charger(gros, new Hote.Options(5_000, null, e));
        long mio = h.tasNecessaire();
        int plafond = (int) h.octetsDuCorpsDe("POST /depots");
        h.ouvrirLeBadge(Jetable.configuration(port, "dv_etat_gros", CLE));
        for (String a : new String[] {"a@essai.fr", "b@essai.fr"}) {
            h.creerUnCompte(EssaisBadgeHttp.b(a), EssaisBadgeHttp.b(EssaisBadgeHttp.MDP));
        }
        h.fermerLaBase();
        Path sortie = travail.resolve("gros-corps.txt");
        Process fille = new ProcessBuilder(Jetable.avec(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:+UseG1GC", "-Xmx"
                + mio + "m", "-cp", System.getProperty("java.class.path"), "Serveur", gros.toString(), "--empreinte-du-manifeste", e,
                "--port", "0", "--port-de-la-base", "" + port, "--base", "dv_etat_gros", "--role", WEB, "--role-du-badge", CLE,
                "--role-de-l-etat", TENUE, "--temps-max", "2000")).redirectErrorStream(true).redirectOutput(sortie.toFile()).start();
        List<java.net.Socket> tenues = new ArrayList<>();
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("SERT : http://127\\.0\\.0\\.1:([0-9]+)/").matcher("");
            for (int k = 0; k < 400 && fille.isAlive() && !m.find(); k++) {
                Thread.sleep(50);
                m.reset(Files.readString(sortie));
            }
            int p = Integer.parseInt(m.group(1));
            List<Integer> apres = new ArrayList<>();
            for (String a : new String[] {"a@essai.fr", "b@essai.fr"}) {
                EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p, a, "ET22");
                byte[] corps = new byte[a.startsWith("a") ? 0 : plafond];
                Arrays.fill(corps, (byte) ' ');
                byte[] tete = EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "POST", "/depots", EssaisBadgeHttp.origine(p), q.cookie(),
                        q.contre(), "Content-Type: application/json", "Content-Length: " + plafond));
                List<Thread> fils = new ArrayList<>();
                for (int k = 0; k < Serveur.LECTEURS; k++) {
                    java.net.Socket s = EssaisBadgeHttp.muette(p);
                    s.setSoTimeout(30_000);
                    tenues.add(s);
                    // La tête part ici, pas dans le fil : lancé trop tard, il laisserait la connexion muette trop longtemps.
                    s.getOutputStream().write(tete);
                    Thread t = new Thread(() -> {
                        try {
                            s.getOutputStream().write(corps);
                            s.getInputStream().readAllBytes();
                        } catch (java.io.IOException x) {
                            // le serveur a répondu et fermé : la suite dit s'il vit
                        }
                    });
                    fils.add(t);
                    t.start();
                }
                for (Thread t : fils) {
                    t.join(60_000);
                }
                int code;
                try {
                    code = badge(p, q.cookie());
                } catch (java.io.IOException x) {
                    code = -1;
                }
                apres.add(code);
                if (code < 0) {
                    break;
                }
            }
            String dit = Files.readString(sortie);
            int recus = dit.split(" POST /depots [0-9]", -1).length - 1;
            ligne(fille.isAlive() && apres.equals(List.of(200, 200)) && !dit.contains("OutOfMemory") && recus == 64, "ET22", "sous le plus"
                    + " petit tas admis (" + mio + " Mio), 32 corps de " + plafond + " octets annonces a la fois et jamais envoyes, puis 32"
                    + " envoyes : le serveur vit " + fille.isAlive() + ", GET /badge ensuite " + apres + " ; requetes au journal : " + recus
                    + (dit.contains("OutOfMemory") ? " ; OutOfMemoryError au journal" : ""));
        } finally {
            for (java.net.Socket s : tenues) {
                s.close();
            }
            fille.destroyForcibly();
            fille.waitFor(10, TimeUnit.SECONDS);
        }
    }

    /** Ce que coûte l'état dans la base, écrit et non jugé : une mesure du PC du jour, sur la base jetable (fsync à off). */
    private static void cout() throws Exception {
        Etat e = etat();
        Sessions s = e.sessions(ABSOLUE, INACTIVE, 5);
        Hote.Quota q = e.quota("lecture", 300, 3_600_000);
        UUID u = UUID.randomUUID();
        String jeton = s.ouvrir(u).session();
        StringBuilder t = new StringBuilder();
        Object[][] cas = {{"session lue", (Runnable) () -> s.trouver(jeton)}, {"place prise dans un compteur (jusqu'a 300 instants)",
            (Runnable) () -> q.essayer(u)}};
        for (Object[] c : cas) {
            long[] ns = new long[300];
            for (int k = 0; k < 600; k++) {
                long d = System.nanoTime();
                ((Runnable) c[1]).run();
                ns[k % 300] = System.nanoTime() - d;
            }
            Arrays.sort(ns);
            t.append(c[0]).append(" : mediane ").append(ns[150] / 1000).append(" us, 99e centile ").append(ns[297] / 1000).append(" us ; ");
        }
        System.out.println("MESURE        [etat] " + t);
        s.fermerTout();
    }
}
