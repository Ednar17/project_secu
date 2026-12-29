import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Unisson (exemples/unisson/critiques.lg) de bout en bout, par HTTP, contre la base jetable. Le serveur est celui
 * de la ligne de commande (Hote.charger, l'état dans la base, les règles contrôlées, les inscriptions ouvertes),
 * dans le processus de l'essai. base.ps1 crée la base dv_uni, y joue schema.sql, puis hote\chargement.sql pour le
 * catalogue.
 *
 *   java -cp ...
 */
public final class EssaisUnissonBase {

    private EssaisUnissonBase() {
    }

    private static final String APP = "dv_uni_app";
    static final String WEB = "dv_uni_web";
    private static final String CLE = "dv_uni_cle";
    private static final String TENUE = "dv_uni_tenue";
    private static final String CHARGEUR = "dv_uni_chargeur";
    private static final String BASE = "dv_uni";
    private static final String VIDE = "dv_uni_vide";
    static final String MEME = "Sec-Fetch-Site: same-origin";
    static final String A = "ada@essai.fr";
    static final String B = "bob@essai.fr";
    private static final String TEXTE = "Une critique d'essai, assez longue pour la regle. ".repeat(5);

    private static int reussis;
    private static int echoues;
    private static int port;
    static Path module;
    private static String regles;
    static Connection adm;
    static int p;
    private static final ByteArrayOutputStream JOURNAL = new ByteArrayOutputStream();
    private static final List<Hote> HOTES = new ArrayList<>();
    /** L'hôte du serveur principal. */
    static Hote principal;
    private static Serveur serveur;

    static void ligne(boolean ok, String id, String texte) {
        if (ok) {
            reussis++;
        } else {
            echoues++;
        }
        System.out.println(String.format("%-7s %-5s [unisson] %s", ok ? "REUSSI" : "ECHOUE", id, Hote.texte(texte)));
    }

    public static void main(String[] args) throws Exception {
        port = Integer.parseInt(args[0]);
        module = Path.of(args[1]).toAbsolutePath().normalize();
        System.out.println("Unisson par HTTP sur la base jetable 127.0.0.1:" + port + "/" + BASE);
        try {
            adm = connexion("postgres");
            jouer();
        } catch (Exception e) {
            ligne(false, "UB/X", "essai interrompu : " + e.getClass().getSimpleName() + " : " + e.getMessage() + " "
                    + java.util.stream.Stream.of(e.getStackTrace()).filter(x -> x.getClassName().startsWith("Essais")).toList());
        } finally {
            if (serveur != null) {
                serveur.close();
            }
            HOTES.forEach(Hote::fermerLaBase);
            if (adm != null) {
                adm.close();
            }
        }
        System.out.println();
        System.out.println("Unisson : " + reussis + " REUSSI, " + echoues + " ECHOUE.");
        System.exit(echoues == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ outils

    static Connection connexion(String role) throws SQLException {
        return DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + BASE + "?user=" + role + "&sslmode=disable");
    }

    private static Base.Configuration conf(String role) {
        return Jetable.configuration(port, BASE, role);
    }

    static String valeur(String sql, String... parametres) throws SQLException {
        return EssaisBadgeHttp.valeur(adm, sql, parametres);
    }

    static void sql(String... textes) throws SQLException {
        EssaisBadgeHttp.executer(adm, textes);
    }

    private static String critiques() throws SQLException {
        return valeur("SELECT pg_catalog.count(*)::text FROM \"public\".\"Critique\"");
    }

    /** Un hôte chargé comme le serveur le charge ; lève Hote.Refuse si l'un des contrôles du démarrage refuse. */
    private static Hote hote() throws Exception {
        Hote h = Hote.charger(module, new Hote.Options(5_000, null, Hote.sha256(Files.readAllBytes(module.resolve("manifeste.txt")))));
        HOTES.add(h);
        h.ouvrirLaBase(conf(WEB));
        h.reserverLaBase(true);
        h.controlerLesRegles(regles);
        h.ouvrirLeBadge(conf(CLE));
        h.ouvrirLEtat(conf(TENUE));
        return h;
    }

    /** Le refus du démarrage, ou "demarre". */
    private static String demarrage() throws Exception {
        int avant = HOTES.size();
        try {
            hote();
            return "demarre";
        } catch (Hote.Refuse e) {
            return e.getMessage();
        } finally {
            while (HOTES.size() > avant) {
                HOTES.remove(avant).fermerLaBase();
            }
        }
    }

    static EssaisBadgeHttp.Reponse lire(String cible, String... entetes) throws Exception {
        return EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "GET", cible, entetes)));
    }

    static EssaisBadgeHttp.Reponse poster(String cible, EssaisBadgeHttp.Qui q, String corps) throws Exception {
        return EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.poste(p, cible, EssaisBadgeHttp.b(corps), EssaisBadgeHttp.origine(p),
                q.cookie(), q.contre()));
    }

    static EssaisBadgeHttp.Reponse inscrire(String adresse) throws Exception {
        return EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.poste(p, "/badge/signup", EssaisBadgeHttp.corpsDe(adresse,
                EssaisBadgeHttp.MDP), EssaisBadgeHttp.origine(p)));
    }

    /** La clé calculée de l'œuvre de ce numéro Wikidata (critiques-films, CONTRAT.md). */
    static String oeuvre(int numero) {
        return String.format("00000000-0000-8000-8000-%012d", numero);
    }

    static String critique(int oeuvre, int note, String enPlus) {
        return "{\"oeuvre\":\"" + oeuvre(oeuvre) + "\",\"saison\":0,\"note\":" + note + ",\"scenario\":7,\"interpretation\":0,"
                + "\"image_son\":0,\"rythme\":5,\"pour\":\"une belle image\",\"contre\":\"\",\"texte\":\"" + TEXTE
                + "\",\"divulgache\":false" + enPlus + "}";
    }

    private static List<String> tous(String texte, String motif) {
        List<String> l = new ArrayList<>();
        Matcher m = Pattern.compile(motif).matcher(texte);
        while (m.find()) {
            l.add(m.group(1));
        }
        return l;
    }

    static List<String> cles(EssaisBadgeHttp.Reponse r) {
        return tous(r.texte(), "\\{\"id\":\"([0-9a-f-]{36})\"");
    }

    /** Le SQLSTATE de cet ordre sous ce rôle (SET ROLE, comme hote\chargement.sql le demande), ou "admis" ; toujours annulé. */
    private static String sous(String role, String ordre) throws SQLException {
        try (Connection c = connexion("postgres"); Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            s.execute("SET ROLE " + role);
            try {
                s.execute(ordre);
                return "admis";
            } catch (SQLException e) {
                return e.getSQLState();
            } finally {
                c.rollback();
            }
        }
    }

    static String uneOeuvre(int numero) {
        return "INSERT INTO \"public\".\"Oeuvre\"(\"id\", \"titre\", \"titre_original\", \"annee\", \"annee_fin\", \"serie\", \"saisons\","
                + " \"duree\", \"auteurs\", \"pays\", \"genres\", \"resume\", \"wikidata\") VALUES ('" + oeuvre(numero) + "', 'titre "
                + numero + "', 'original', 1999, 0, false, 0, 100, '', '', '', '', 'Q" + numero + "') ON CONFLICT (\"id\") DO NOTHING";
    }

    // ------------------------------------------------------------------ les essais

    private static void jouer() throws Exception {
        sql("CREATE ROLE " + WEB + " LOGIN", "GRANT " + APP + " TO " + WEB, "CREATE ROLE " + CLE + " LOGIN",
                "GRANT " + APP + "_badge TO " + CLE, "CREATE ROLE " + TENUE + " LOGIN", "GRANT " + APP + "_etat TO " + TENUE,
                Jetable.ARMER);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        PrintStream s = new PrintStream(o, true, StandardCharsets.UTF_8);
        Hote.executer(Jetable.avec("regles", module.toString(), "--port", "" + port, "--base", VIDE, "--role", "postgres",
            "--empreinte-du-manifeste", Hote.sha256(Files.readAllBytes(module.resolve("manifeste.txt")))), null,
                new ByteArrayInputStream(new byte[0]), s, s);
        String[] mots = o.toString(StandardCharsets.UTF_8).trim().split("\\s+");
        regles = mots[mots.length - 1];

        chargement();
        principal = hote();
        serveur = Serveur.demarrer(principal, 0, new PrintStream(JOURNAL, true, StandardCharsets.UTF_8), false, System.err,
                new Serveur.Ouvertures(null, new Inscriptions()));
        p = serveur.port();
        inscriptions();
        EssaisBadgeHttp.Qui a = EssaisBadgeHttp.session(p, A, "UB");
        EssaisBadgeHttp.Qui b = EssaisBadgeHttp.session(p, B, "UB");
        boutEnBout(a);
        uneSeule(a, b);
        filtres(a, b);
        cout();
        ligneFalsifiee();
        posee(a);
        caracteres(b);
        pseudos(b);
        origines(b);
        modification(a, b);
        corpsEtDroits(a, b);
        simultanees(a);
        quota(a, b);
        pannes(a);
        politique();
        deconnexion(a);
        EssaisCouts.jouer();
        cookies();
        deconnexionManquee();
        journal();
    }

    /** UB01, UB02 : le catalogue se charge par un rôle à lui, borné ; ni le propriétaire ni l'application ne l'écrivent. */
    private static void chargement() throws Exception {
        String proprietaire;
        try (Connection c = connexion("postgres"); Statement x = c.createStatement()) {
            c.setAutoCommit(false);
            x.execute("CREATE ROLE dv_uni_proprio");
            x.execute("GRANT USAGE, CREATE ON SCHEMA public TO dv_uni_proprio");
            x.execute("ALTER TABLE public.\"Oeuvre\" OWNER TO dv_uni_proprio");
            x.execute("SET ROLE dv_uni_proprio");
            try {
                x.execute(uneOeuvre(1));
                proprietaire = "admis";
            } catch (SQLException e) {
                proprietaire = e.getSQLState();
            }
            c.rollback();
        }
        String application = sous(APP, uneOeuvre(1));
        Map<String, String> admis = new TreeMap<>();
        String[] interdits = {"SELECT titre FROM public.\"Oeuvre\"", "UPDATE public.\"Oeuvre\" SET titre = 'x'",
            "DELETE FROM public.\"Oeuvre\"", "TRUNCATE public.\"Oeuvre\"", "SELECT 1 FROM public.\"User\"",
            "SELECT 1 FROM public.\"Critique\"", "INSERT INTO public.\"Critique\" DEFAULT VALUES",
            "INSERT INTO public.\"Profil\" DEFAULT VALUES", "INSERT INTO public.\"User\" DEFAULT VALUES",
            "SELECT 1 FROM public.\"etat$session\"", "ALTER TABLE public.\"Oeuvre\" NO FORCE ROW LEVEL SECURITY",
            "CREATE TABLE public.x(i int)", "CREATE ROLE dv_uni_x"};
        for (String i : interdits) {
            String r = sous(CHARGEUR, i);
            if (!r.equals("42501")) {
                admis.put(i, r);
            }
        }
        try (Connection c = connexion("postgres"); Statement x = c.createStatement()) {
            x.execute("SET ROLE " + CHARGEUR);
            for (int n = 1; n <= 25; n++) {
                x.execute(uneOeuvre(n));
            }
            x.execute(uneOeuvre(25));
        }
        String etat = valeur("SELECT relrowsecurity::text || relforcerowsecurity::text FROM pg_catalog.pg_class WHERE oid ="
                + " 'public.\"Oeuvre\"'::regclass");
        String n = valeur("SELECT pg_catalog.count(*)::text FROM public.\"Oeuvre\"");
        ligne(proprietaire.equals("42501") && application.equals("42501") && admis.isEmpty() && n.equals("25")
                && etat.equals("truetrue"), "UB01", "charger Oeuvre : le proprietaire " + proprietaire + ", l'application " + application
                + " ; le role de chargement (SET ROLE) : " + n + " oeuvres, rejoue sans doublon ; " + interdits.length
                + " autres ordres sous lui, admis : " + admis + " ; RLS et FORCE en place : " + etat);

        String avec = demarrage();
        sql("GRANT " + CHARGEUR + " TO " + WEB);
        String donne = demarrage();
        sql("REVOKE " + CHARGEUR + " FROM " + WEB);
        sql("GRANT " + CHARGEUR + " TO " + APP);
        String donneAuRole = demarrage();
        sql("REVOKE " + CHARGEUR + " FROM " + APP);
        ligne(avec.equals("demarre") && !donne.equals("demarre") && !donneAuRole.equals("demarre"), "UB02",
                "l'hote, le role de chargement en place : " + avec + " ; ce role donne a la connexion du serveur : " + donne
                + " ; au role applicatif : " + donneAuRole);
    }

    /** UB03 : une adresse déjà prise a la même réponse, le même compte reste seul, et la durée ne la dénonce pas. */
    private static void inscriptions() throws Exception {
        List<Long> neuves = new ArrayList<>();
        List<Long> prises = new ArrayList<>();
        java.util.Set<String> dits = new java.util.TreeSet<>();
        for (String x : new String[] {A, B, "chloe@essai.fr"}) {
            EssaisBadgeHttp.Reponse r1 = inscrire(x);
            EssaisBadgeHttp.Reponse r2 = inscrire(x);
            neuves.add(r1.ms());
            prises.add(r2.ms());
            dits.add(r1.code() + " " + r1.texte());
            dits.add(r2.code() + " " + r2.texte());
        }
        java.util.Collections.sort(neuves);
        java.util.Collections.sort(prises);
        String n = valeur("SELECT pg_catalog.count(*)::text FROM public.\"User\"");
        long neuve = neuves.get(1);
        long prise = prises.get(1);
        ligne(dits.size() == 1 && dits.contains("200 true") && n.equals("3") && prise * 2 >= neuve && neuve * 2 >= prise, "UB03",
                "trois adresses, chacune inscrite deux fois : " + dits + ", " + n + " comptes ; durees medianes " + neuve + " ms (neuve), "
                + prise + " ms (deja prise)");
    }

    /** UB04 : inscrit, connecté, l'auteur écrit ; tout le monde lit, page par page, sans adresse ; il supprime. */
    private static void boutEnBout(EssaisBadgeHttp.Qui a) throws Exception {
        EssaisBadgeHttp.Reponse o1 = lire("/oeuvres");
        List<String> page1 = cles(o1);
        EssaisBadgeHttp.Reponse o2 = lire("/oeuvres?apres=" + page1.get(page1.size() - 1));
        EssaisBadgeHttp.Reponse profil = poster("/profils", a, "{\"pseudo\":\"Ada\"}");
        EssaisBadgeHttp.Reponse second = poster("/profils", a, "{\"pseudo\":\"Ada encore\"}");
        EssaisBadgeHttp.Reponse c = poster("/critiques", a, critique(1, 8, ""));
        String cle = c.texte().replace("\"", "");
        EssaisBadgeHttp.Reponse lue = lire("/critiques");
        String idA = EssaisBadgeHttp.identite(adm, A);
        boolean contenu = cles(lue).equals(List.of(cle)) && lue.texte().contains("\"auteur\":\"" + idA + "\"")
                && lue.texte().contains("\"note\":8,\"scenario\":7") && lue.texte().contains(TEXTE) && !lue.texte().contains("@");
        EssaisBadgeHttp.Reponse sup = EssaisBadgeHttp.supprime(p, "/critiques/" + cle, a);
        EssaisBadgeHttp.Reponse vide = lire("/critiques");
        ligne(page1.size() == 20 && cles(o2).size() == 5 && o2.texte().endsWith("\"suite\":null}") && profil.code() == 200
                && second.code() == 403 && c.code() == 200 && contenu && sup.code() == 200 && cles(vide).isEmpty()
                && critiques().equals("0"), "UB04", "de bout en bout : 25 oeuvres en deux pages (" + page1.size() + " et "
                + cles(o2).size() + ") ; profil " + profil.code() + ", un second " + second.code() + " ; critique " + c.code()
                + ", lue sans compte avec son auteur et sans adresse : " + contenu + " ; supprimee " + sup.code() + ", il en reste "
                + critiques());
    }

    /** UB05, UB06 : une critique par œuvre et par compte, même à vingt au même instant ; l'autre compte a la sienne. */
    private static void uneSeule(EssaisBadgeHttp.Qui a, EssaisBadgeHttp.Qui b) throws Exception {
        CountDownLatch depart = new CountDownLatch(1);
        List<FutureTask<Integer>> l = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            FutureTask<Integer> t = new FutureTask<>(() -> {
                depart.await();
                return poster("/critiques", a, critique(2, 6, "")).code();
            });
            l.add(t);
            Thread f = new Thread(t, "essai-unisson");
            f.setDaemon(true);
            f.start();
        }
        depart.countDown();
        Map<Integer, Integer> vus = new TreeMap<>();
        for (FutureTask<Integer> t : l) {
            vus.merge(t.get(60, TimeUnit.SECONDS), 1, Integer::sum);
        }
        String apres = critiques();
        EssaisBadgeHttp.Reponse r = poster("/critiques", a, critique(2, 9, ""));
        String cause = EssaisBadgeHttp.derniere(JOURNAL);
        boolean seulsCodes = vus.keySet().stream().allMatch(k -> k == 200 || k == 403 || k == 503);
        ligne(vus.getOrDefault(200, 0) == 1 && vus.getOrDefault(403, 0) >= 1 && seulsCodes && apres.equals("1") && r.code() == 403
                && cause.endsWith("cause " + Hote.CAUSE_CLE_EN_DOUBLE), "UB05", "vingt critiques de la meme oeuvre par le meme compte au"
                + " meme instant : " + vus + ", lignes " + apres + " ; une de plus, seule : " + r.code() + ", journal « "
                + cause.substring(Math.max(0, cause.length() - 40)) + " »");

        String cleA = cles(lire("/critiques")).get(0);
        EssaisBadgeHttp.Reponse deB = poster("/critiques", b, critique(2, 3, ""));
        EssaisBadgeHttp.Reponse vol = EssaisBadgeHttp.supprime(p, "/critiques/" + cleA, b);
        EssaisBadgeHttp.Reponse absente = poster("/critiques", b, critique(999, 3, ""));
        EssaisBadgeHttp.Reponse sup = EssaisBadgeHttp.supprime(p, "/critiques/" + cleA, a);
        EssaisBadgeHttp.Reponse encore = poster("/critiques", a, critique(2, 9, ""));
        ligne(deB.code() == 200 && vol.code() == 404 && absente.code() == 403 && sup.code() == 200 && encore.code() == 200
                && critiques().equals("2"), "UB06", "un autre compte, la meme oeuvre : " + deB.code() + " ; il supprime celle du premier : "
                + vol.code() + " ; une oeuvre absente : " + absente.code() + " ; le premier supprime la sienne " + sup.code()
                + " et en ecrit une autre " + encore.code() + " ; lignes " + critiques());
    }

    /**
     * UB11 à UB14 : les lectures filtrées. Une critique de A et une de B sur l'œuvre 2 (UB06), une de A sur l'œuvre 6 ;
     * A a un profil, B n'en a pas.
     */
    private static void filtres(EssaisBadgeHttp.Qui a, EssaisBadgeHttp.Qui b) throws Exception {
        String idA = EssaisBadgeHttp.identite(adm, A);
        String idB = EssaisBadgeHttp.identite(adm, B);
        int ecrite = poster("/critiques", a, critique(6, 4, "")).code();
        String attendu2 = EssaisBadgeHttp.valeur(adm, "SELECT pg_catalog.string_agg(\"id\"::text, ' ' ORDER BY \"id\") FROM"
                + " public.\"Critique\" WHERE \"oeuvre\" = ?::uuid", oeuvre(2));
        EssaisBadgeHttp.Reponse deLOeuvre = lire("/oeuvres/" + oeuvre(2) + "/critiques");
        EssaisBadgeHttp.Reponse sans = lire("/oeuvres/" + oeuvre(7) + "/critiques");
        EssaisBadgeHttp.Reponse absente = lire("/oeuvres/" + oeuvre(999) + "/critiques");
        List<Integer> codes = new ArrayList<>();
        for (String x : new String[] {"/oeuvres/1/critiques", "/oeuvres/" + oeuvre(2).replace("-", "") + "/critiques",
            "/comptes/" + idA.toUpperCase(java.util.Locale.ROOT) + "/profil", "/oeuvres/" + oeuvre(2) + "'/critiques",
            "/oeuvres/" + oeuvre(2) + "0/critiques", "/oeuvres/" + oeuvre(2) + "%20/critiques", "/comptes/me/profil", "/comptes/%00/profil",
            "/comptes/" + idA.replaceFirst("^.", "g") + "/profil", "/oeuvres/" + oeuvre(2) + "/critiques?auteur=" + idA, "/comptes/" + idA + "/profil?apres=x"}) {
            codes.add(lire(x).code());
        }
        ligne(ecrite == 200 && String.join(" ", cles(deLOeuvre)).equals(attendu2) && cles(deLOeuvre).size() == 2 && !deLOeuvre.texte().contains("@")
                && sans.code() == 200 && cles(sans).isEmpty() && absente.code() == 200 && absente.texte().equals(sans.texte())
                && codes.stream().allMatch(c -> c == 400), "UB11", "les critiques d'une oeuvre : " + cles(deLOeuvre).size() + ", les siennes"
                + " seulement ; une oeuvre sans critique et une oeuvre absente : meme reponse ; adresses mal formees et parametres en trop : " + codes);

        EssaisBadgeHttp.Reponse moiA = lire("/moi/critiques", MEME, a.cookie());
        EssaisBadgeHttp.Reponse moiB = lire("/moi/critiques", MEME, b.cookie());
        int anonyme = lire("/moi/critiques", MEME).code();
        int profilAnonyme = lire("/moi/profil", MEME).code();
        int force = lire("/moi/critiques?auteur=" + idA, MEME, b.cookie()).code();
        int moi = lire("/moi/critiques?me=" + idA, MEME, b.cookie()).code();
        ligne(cles(moiA).size() == 2 && !moiA.texte().contains(idB) && cles(moiB).size() == 1 && !moiB.texte().contains(idA) && anonyme == 401
                && profilAnonyme == 401 && force == 400 && moi == 400, "UB12", "ses propres critiques : A en a " + cles(moiA).size() + ", B "
                + cles(moiB).size() + ", jamais celles de l'autre ; sans session " + anonyme + " et " + profilAnonyme + " ; B qui demande celles"
                + " de A par la requete : " + force + " et " + moi);

        EssaisBadgeHttp.Reponse profilA = lire("/comptes/" + idA + "/profil");
        EssaisBadgeHttp.Reponse profilB = lire("/comptes/" + idB + "/profil");
        EssaisBadgeHttp.Reponse personne = lire("/comptes/00000000-0000-4000-8000-0000000000ff/profil");
        EssaisBadgeHttp.Reponse quiA = lire("/moi/profil", MEME, a.cookie());
        EssaisBadgeHttp.Reponse quiB = lire("/moi/profil", MEME, b.cookie());
        ligne(profilA.texte().contains("\"compte\":\"" + idA + "\",\"pseudo\":\"Ada\"") && !profilA.texte().contains("@") && cles(profilB).isEmpty()
                && profilB.code() == personne.code() && profilB.texte().equals(personne.texte()) && quiA.texte().equals(profilA.texte())
                && quiB.code() == 200 && cles(quiB).isEmpty(), "UB13", "le profil public d'un compte : le pseudo et la cle, rien d'autre ; un"
                + " compte sans profil et un compte absent : meme reponse (" + personne.code() + " " + personne.texte() + ") ; /moi/profil dit"
                + " qui est connecte : A le sien, B aucun");

        // Sous la requête du manifeste, la politique reste : rendue privée, aucune ligne de A pour B, même en liant A.
        String[] f = filtre("GET /moi/critiques");
        int[] vues = new int[2];
        try (Connection c = connexion("postgres"); Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            s.execute("ALTER POLICY \"read$1\" ON public.\"Critique\" USING (\"auteur\" = NULLIF(pg_catalog.current_setting('app.user_id',"
                    + " true), '')::uuid)");
            s.execute("SET LOCAL ROLE " + APP);
            for (int k = 0; k < 2; k++) {
                s.execute("SELECT pg_catalog.set_config('app.user_id', '" + (k == 0 ? idA : idB) + "', true)");
                try (java.sql.PreparedStatement q = c.prepareStatement(f[4])) {
                    q.setObject(1, java.util.UUID.fromString(idA));
                    q.setObject(2, new java.util.UUID(0, 0));
                    q.setObject(3, java.util.UUID.fromString(idA));
                    try (java.sql.ResultSet r = q.executeQuery()) {
                        while (r.next()) {
                            vues[k]++;
                        }
                    }
                }
            }
            c.rollback();
        }
        ligne(vues[0] == 2 && vues[1] == 0, "UB14", "la lecture rendue privee (transaction annulee), la requete filtree par A : sous"
                + " l'identite de A " + vues[0] + " lignes, sous celle de B " + vues[1]);
        EssaisBadgeHttp.supprime(p, "/critiques/" + cles(lire("/oeuvres/" + oeuvre(6) + "/critiques")).get(0), a);
    }

    private static String[] filtre(String route) throws Exception {
        return Files.readString(module.resolve("manifeste.txt")).lines().filter(l -> l.startsWith("filtre\t" + route + "\t")).findFirst()
                .orElseThrow().split("\t");
    }

    /** Le plan de cette requête du manifeste, comme l'hôte la joue (rôle applicatif, plan refait), ses valeurs liées. */
    private static String plan(String sql, String valeur, String apres) throws SQLException {
        try (Connection c = connexion(WEB); Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            s.execute("SELECT" + Base.SQL_POSER_UN_FILTRE.substring(Base.SQL_POSER_UN_FILTRE.indexOf("?, true), pg_catalog.set_config('plan") + 9)); // comme l'hôte
            String x = sql;
            for (String v : new String[] {"$1", "$2", "$1"}) {
                x = x.replaceFirst("\\?", Matcher.quoteReplacement(v));
            }
            s.execute("PREPARE uf(uuid, uuid) AS " + x);
            StringBuilder b = new StringBuilder();
            try (java.sql.ResultSet r = s.executeQuery("EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, SUMMARY OFF) EXECUTE uf('" + valeur + "', '"
                    + apres + "')")) {
                while (r.next()) {
                    b.append(r.getString(1)).append('\n');
                }
            }
            c.rollback();
            return b.toString();
        }
    }

    /** Le plus de blocs d'une page filtrée : 21 lignes voisines dans l'index, chacune dans son bloc, et la descente. */
    private static final int BLOCS_D_UNE_PAGE_FILTREE = 40;
    /** Celui d'une page qui ne rend rien : la descente seule. */
    private static final int BLOCS_D_UNE_PAGE_VIDE = 6;

    private static boolean bornee(String plan, int blocs) {
        int vus = EssaisLectures.blocs(plan);
        return !plan.contains("Seq Scan") && !plan.contains("Rows Removed") && !plan.contains("Sort") && vus > 0 && vus <= blocs;
    }

    /**
     * UB15, UB16 : 25 000 critiques de 1 000 comptes, puis deux fois plus sur d'autres œuvres : une page filtrée lit
     * autant de blocs, au début, au milieu, et pour une œuvre sans critique (la clé seule, `ORDER BY id`, ferait lire
     * toute la table).
     */
    private static void cout() throws Exception {
        sql("INSERT INTO public.\"User\"(\"id\", \"email\", \"password\") SELECT ('eeeeeeee-0000-4000-8000-' || pg_catalog.lpad(n::text, 12,"
                + " '0'))::uuid, 'masse' || n || '@essai.fr', 'motdepasse-de-masse' FROM pg_catalog.generate_series(1, 1000) AS n",
                "INSERT INTO public.\"Oeuvre\" SELECT ('00000000-0000-8000-8000-' || pg_catalog.lpad((n + 100)::text, 12, '0'))::uuid, o.\"titre\","
                + " o.\"titre_original\", o.\"annee\", o.\"annee_fin\", o.\"serie\", o.\"saisons\", o.\"duree\", o.\"auteurs\", o.\"pays\","
                + " o.\"genres\", o.\"resume\", o.\"wikidata\" FROM public.\"Oeuvre\" AS o, pg_catalog.generate_series(1, 50) AS n WHERE o.\"id\" = '"
                + oeuvre(1) + "'");
        String masse = "INSERT INTO public.\"Critique\"(\"id\", \"oeuvre\", \"auteur\", \"saison\", \"note\", \"scenario\", \"interpretation\","
                + " \"image_son\", \"rythme\", \"pour\", \"contre\", \"texte\", \"divulgache\") SELECT pg_catalog.gen_random_uuid(), o.\"id\","
                + " u.\"id\", 0, 5, 0, 0, 0, 0, '', '', pg_catalog.repeat('x', 200), false FROM public.\"User\" AS u, public.\"Oeuvre\" AS o WHERE"
                + " u.\"email\" LIKE 'masse%' AND o.\"id\" BETWEEN '" + oeuvre(101) + "' AND '" + oeuvre(125) + "'";
        sql(masse, "VACUUM ANALYZE public.\"Critique\"");
        String[] par = filtre("GET /oeuvres/:oeuvre/critiques");
        String[] moi = filtre("GET /moi/critiques");
        String deMasse = "eeeeeeee-0000-4000-8000-000000000500";
        String zero = "00000000-0000-0000-0000-000000000000";
        String milieu = valeur("SELECT \"id\"::text FROM public.\"Critique\" WHERE \"oeuvre\" = ?::uuid ORDER BY \"id\" OFFSET 500 LIMIT 1", oeuvre(110));
        String[][] mesures = {{par[4], oeuvre(110), zero, "" + BLOCS_D_UNE_PAGE_FILTREE}, {par[5], oeuvre(110), milieu, "" + BLOCS_D_UNE_PAGE_FILTREE},
            {moi[4], deMasse, zero, "" + BLOCS_D_UNE_PAGE_FILTREE}, {par[4], oeuvre(9), zero, "" + BLOCS_D_UNE_PAGE_VIDE},
            {par[4], oeuvre(999), zero, "" + BLOCS_D_UNE_PAGE_VIDE}, {moi[4], zero, zero, "" + BLOCS_D_UNE_PAGE_VIDE}};
        List<Integer> avant = new ArrayList<>();
        List<Integer> apres = new ArrayList<>();
        StringBuilder faux = new StringBuilder();
        for (int tour = 0; tour < 2; tour++) {
            for (String[] m : mesures) {
                String plan = plan(m[0], m[1], m[2]);
                (tour == 0 ? avant : apres).add(EssaisLectures.blocs(plan));
                if (!bornee(plan, Integer.parseInt(m[3]))) {
                    faux.append(plan);
                }
            }
            if (tour == 0) {
                sql(masse.replace(oeuvre(101), oeuvre(126)).replace("AND '" + oeuvre(125), "AND '" + oeuvre(150)), "VACUUM ANALYZE public.\"Critique\"");
            }
        }
        // Mille critiques d'un coup sur une œuvre que les statistiques croient vide : pas une ligne de plus que la page.
        sql(masse.replace("BETWEEN '" + oeuvre(101) + "' AND '" + oeuvre(125) + "'", "= '" + oeuvre(9) + "'"));
        String soudaine = plan(par[4], oeuvre(9), zero);
        // La même page par HTTP, sur la connexion de l'hôte : l'index du `unique` n'y sert jamais (la base publie ses comptes une
        // fois par seconde au plus : trois pages, la dernière publie les autres).
        String comptes = "SELECT COALESCE(pg_catalog.sum(idx_scan) FILTER (WHERE indexrelname LIKE 'un$%'), 0) || ' ' || COALESCE(pg_catalog.sum(idx_scan) FILTER"
                + " (WHERE indexrelname LIKE 'ix$%'), 0) FROM pg_catalog.pg_stat_user_indexes WHERE relname = 'Critique'";
        String[] index = new String[2];
        for (int k = 0; k < 4; k++) {
            Thread.sleep(1200);
            lire("/oeuvres/" + oeuvre(9) + "/critiques");
            Thread.sleep(300);
            index[k == 0 ? 0 : 1] = valeur(comptes);
        }
        String[] i0 = index[0].split(" ");
        String[] i1 = index[1].split(" ");
        boolean stable = bornee(soudaine, BLOCS_D_UNE_PAGE_FILTREE) && i0[0].equals(i1[0]) && Long.parseLong(i1[1]) > Long.parseLong(i0[1]);
        for (int k = 0; k < avant.size(); k++) {
            stable &= apres.get(k) - avant.get(k) <= 6;
        }
        ligne(faux.length() == 0 && stable, "UB15", "blocs lus par une page filtree, 25 000 critiques : " + avant + " (oeuvre, au milieu, un compte, puis"
                + " vides : oeuvre sans critique, absente, compte sans critique) ; 50 000 : " + apres + " ; au plus " + BLOCS_D_UNE_PAGE_FILTREE + " et "
                + BLOCS_D_UNE_PAGE_VIDE + " ; mille d'un coup, sans statistiques : " + EssaisLectures.blocs(soudaine)
                + " ; par HTTP, recherches par l'index du unique puis par celui du filtre : " + index[0] + " -> " + index[1] + (faux.length() == 0 ? "" : " (PLAN FAUX : " + faux + ")"));

        List<String> lues = new ArrayList<>();
        String cible = "/oeuvres/" + oeuvre(110) + "/critiques";
        boolean codes = true;
        for (int k = 0; k < 5; k++) {
            EssaisBadgeHttp.Reponse r = lire(cible + (k == 0 ? "" : "?apres=" + lues.get(lues.size() - 1)));
            codes &= r.code() == 200 && cles(r).size() == 20 && tous(r.texte(), "\"oeuvre\":\"([0-9a-f-]{36})\"").stream().allMatch(oeuvre(110)::equals);
            lues.addAll(cles(r));
        }
        String attendues = valeur("SELECT pg_catalog.string_agg(x::text, ' ' ORDER BY x) FROM (SELECT \"id\" AS x FROM public.\"Critique\" WHERE"
                + " \"oeuvre\" = ?::uuid ORDER BY \"id\" LIMIT 100) AS t", oeuvre(110));
        // Une clé d'une autre œuvre en `apres` ne fait que situer la page : jamais une ligne d'ailleurs.
        String ailleurs = valeur("SELECT \"id\"::text FROM public.\"Critique\" WHERE \"oeuvre\" = ?::uuid ORDER BY \"id\" LIMIT 1", oeuvre(111));
        EssaisBadgeHttp.Reponse autre = lire(cible + "?apres=" + ailleurs);
        boolean pure = tous(autre.texte(), "\"oeuvre\":\"([0-9a-f-]{36})\"").stream().allMatch(oeuvre(110)::equals) && autre.code() == 200;
        ligne(codes && String.join(" ", lues).equals(attendues) && pure, "UB16", "cinq pages de suite d'une oeuvre de 1 000 critiques : " + lues.size()
                + " cles, celles de PostgreSQL, sans trou ni doublon ; la cle d'une autre oeuvre en `apres` : " + autre.code() + ", aucune ligne d'ailleurs "
                + pure);
        sql("DELETE FROM public.\"Critique\" WHERE \"auteur\" IN (SELECT \"id\" FROM public.\"User\" WHERE \"email\" LIKE 'masse%')",
                "DELETE FROM public.\"User\" WHERE \"email\" LIKE 'masse%'", "DELETE FROM public.\"Oeuvre\" WHERE \"id\" > '" + oeuvre(25) + "'",
                "VACUUM ANALYZE public.\"Critique\"");
    }

    /**
     * Sa requête est juste, donc rien ne la fait servir : un hôte de l'essai reçoit ici une requête qui oublie le
     * filtre (la première barrière tombée, dans le compilateur et dans l'hôte à la fois), et sert deux critiques de
     * deux comptes, sur deux œuvres. Rien ne doit sortir ; un hôte ordinaire rend les siennes. Le serveur principal
     * n'y touche pas.
     */
    private static void ligneFalsifiee() throws Exception {
        String route = "GET /oeuvres/:oeuvre/critiques";
        String cible = "/oeuvres/" + oeuvre(2) + "/critiques";
        String ailleurs = "00000000-0000-4000-8000-0000000000a1";
        sql("INSERT INTO public.\"Critique\"(\"id\", \"oeuvre\", \"auteur\", \"saison\", \"note\", \"scenario\", \"interpretation\", \"image_son\","
                + " \"rythme\", \"pour\", \"contre\", \"texte\", \"divulgache\") VALUES ('" + ailleurs + "', '" + oeuvre(5) + "', '"
                + EssaisBadgeHttp.identite(adm, B) + "', 0, 5, 0, 0, 0, 0, '', '', pg_catalog.repeat('x', 200), false)");
        Hote h = hote();
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        try (Serveur s = Serveur.demarrer(h, 0, new PrintStream(j, true, StandardCharsets.UTF_8), false, System.err,
                new Serveur.Ouvertures(null, null))) {
            EssaisBadgeHttp.Reponse juste = EssaisBadgeHttp.envoyer(s.port(), EssaisBadgeHttp.b(EssaisBadgeHttp.tete(s.port(), "GET", cible)));
            java.lang.reflect.Field f = Hote.class.getDeclaredField("filtres");
            f.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, Hote.Filtre> avant = (Map<String, Hote.Filtre>) f.get(h);
            Hote.Filtre x = avant.get(route);
            Hote.Requete q = x.premiere();
            Hote.Requete sansFiltre = new Hote.Requete(q.nom(), q.table(), q.plafond(), q.bloc(), q.colonnes(), q.sql().replaceFirst(
                    " WHERE .* LIMIT ", Matcher.quoteReplacement(" WHERE ?::uuid IS NOT NULL AND \"id\" >= ? AND ?::uuid IS NOT NULL ORDER BY \"id\""
                    + " LIMIT ")));
            Map<String, Hote.Filtre> apres = new TreeMap<>(avant);
            apres.put(route, new Hote.Filtre(x.route(), x.champ(), x.rang(), x.moi(), sansFiltre, x.suivante()));
            f.set(h, apres);
            EssaisBadgeHttp.Reponse fausse = EssaisBadgeHttp.envoyer(s.port(), EssaisBadgeHttp.b(EssaisBadgeHttp.tete(s.port(), "GET", cible)));
            ligne(juste.code() == 200 && cles(juste).size() == 2 && fausse.code() == 500 && !fausse.texte().contains("lignes")
                    && !fausse.texte().contains(ailleurs), "UB28", "une requete filtree qui oublie son filtre, sur la vraie base : la requete juste "
                    + juste.code() + ", " + cles(juste).size() + " lignes ; la fausse : " + fausse.dire() + " ; au journal : "
                    + EssaisBadgeHttp.derniere(j).replaceFirst("^\\S+ ", ""));
        } finally {
            HOTES.remove(h);
            h.fermerLaBase();
            sql("DELETE FROM public.\"Critique\" WHERE \"id\" = '" + ailleurs + "'");
        }
    }

    /** UB07 : `posee` est l'heure de la base ; ni le corps, ni le rôle applicatif, ni un droit de trop ne la choisissent. */
    private static void posee(EssaisBadgeHttp.Qui a) throws Exception {
        EssaisBadgeHttp.Reponse corps = poster("/critiques", a, critique(3, 9, ",\"posee\":1"));
        EssaisBadgeHttp.Reponse auteur = poster("/critiques", a, critique(3, 9, ",\"auteur\":\"" + EssaisBadgeHttp.identite(adm, B)
                + "\""));
        String maj = sous(APP, "UPDATE public.\"Critique\" SET \"posee\" = 1");
        String ins = sous(APP, "INSERT INTO public.\"Critique\"(\"posee\") VALUES (1)");
        String ecart = valeur("SELECT pg_catalog.max(pg_catalog.abs(\"posee\" - extract(epoch FROM pg_catalog.now()))) < 60 FROM"
                + " public.\"Critique\"");
        String schema = Files.readString(module.resolve("schema.sql"));
        String ancre = "GRANT DELETE ON \"public\".\"Critique\" TO \"" + APP + "\";";
        String refus;
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + VIDE
                + "?user=postgres&sslmode=disable"); Statement s = c.createStatement()) {
            try {
                s.execute(schema.replace(ancre, ancre + "\nGRANT UPDATE (\"posee\") ON \"public\".\"Critique\" TO \"" + APP + "\";"));
                refus = "installe";
            } catch (SQLException e) {
                refus = e.getMessage().lines().findFirst().orElse("");
            }
            s.execute("ROLLBACK");
            try (java.sql.ResultSet r = s.executeQuery("SELECT pg_catalog.count(*) FROM pg_catalog.pg_tables WHERE schemaname = 'public'")) {
                r.next();
                refus += " ; tables " + r.getInt(1);
            }
        }
        ligne(corps.code() == 400 && auteur.code() == 400 && maj.equals("42501") && ins.equals("42501") && "t".equals(ecart.substring(0, 1))
                && schema.contains(ancre) && !refus.startsWith("installe") && refus.endsWith("tables 0"), "UB07", "un corps avec posee : "
                + corps.code() + ", avec auteur : " + auteur.code() + " ; sous le role applicatif, UPDATE " + maj + ", INSERT " + ins
                + " ; a moins d'une minute de l'heure de la base : " + ecart + " ; un GRANT de trop, l'installation : " + refus);
    }

    /**
     *  UB50 : un texte écrit par HTTP, sans la page : les caractères qui trompent l'œil, 400, et rien n'est écrit.
     */
    private static void caracteres(EssaisBadgeHttp.Qui b) throws Exception {
        String avant = critiques();
        String juste = critique(8, 5, "");
        // Écrits tels quels, ou en `\\u` dans le JSON : c'est la valeur lue qui compte.
        String[] refuses = {"\u202E", "\\u202e", "\u200B", "\u2066x\u2069", "\\u0007", "\\u001b[31m", "\\r\\n", "\u00AD", "\uFEFF",
            "\u200D\u200D", "\uDB40\uDC41", "a\uFE0F"};
        List<Integer> codes = new ArrayList<>();
        java.util.Set<String> causes = new java.util.TreeSet<>();
        for (String x : refuses) {
            codes.add(poster("/critiques", b, juste.replace("Une critique d'essai", "Une critique" + x + " d'essai")).code());
            Matcher m = Pattern.compile("motif ([0-9]+)").matcher(EssaisBadgeHttp.derniere(JOURNAL));
            causes.add(m.find() ? m.group(1) : "?");
        }
        int pour = poster("/critiques", b, juste.replace("une belle image", "une belle\u202E image")).code();
        String cle = poster("/critiques", b, critique(9, 5, "")).texte().replace("\"", "");
        String ligne = entiere(cle);
        String neuf = version(3, "");
        List<Integer> modifies = new ArrayList<>();
        for (String x : new String[] {"\u202E", "\\u200b", "\u2066", "\\u0007"}) {
            modifies.add(modifier(cle, b, neuf.replace("belle image", "belle" + x + " image")).code());
            modifies.add(modifier(cle, b, neuf.replace("Une critique d'essai", "Une critique" + x + " d'essai")).code());
        }
        boolean gardee = ligne.equals(entiere(cle));
        int modifiee = modifier(cle, b, neuf).code();
        EssaisBadgeHttp.supprime(p, "/critiques/" + cle, b);
        int pseudo = poster("/profils", b, "{\"pseudo\":\"Bo\u200Bb\"}").code();
        String apres = critiques();
        String permis = "\u0153uvre, \u062F\u0631\u0627\u0645\u0627 \u200F(1), \uD83D\uDC69\u200D\uD83D\uDE80, \u2764\uFE0F, deux\\nlignes";
        EssaisBadgeHttp.Reponse bon = poster("/critiques", b, juste.replace("Une critique d'essai", permis));
        EssaisBadgeHttp.Reponse lue = lire("/oeuvres/" + oeuvre(8) + "/critiques");
        boolean fidele = lue.texte().contains(permis.replace("\\n", "\\u000a"));
        int sup = bon.code() == 200 ? EssaisBadgeHttp.supprime(p, "/critiques/" + bon.texte().replace("\"", ""), b).code() : -1;
        ligne(codes.stream().allMatch(c -> c == 400) && causes.equals(java.util.Set.of("" + Hote.MOTIF_CARACTERE)) && pour == 400
                && pseudo == 400 && modifies.stream().allMatch(c -> c == 400) && gardee && modifiee == 200 && apres.equals(avant) && bon.code() == 200 && fidele && sup == 200, "UB50", refuses.length
                + " critiques avec un caractere trompeur : " + codes + ", motif " + causes + " au journal ; dans le pour : " + pour
                + ", dans un pseudo : " + pseudo + " ; dans une modification : " + modifies + ", la ligne intacte " + gardee
                + ", sans eux " + modifiee + " ; lignes " + avant + " puis " + apres + " ; accents, arabe, emojis composes, deux"
                + " lignes : " + bon.code() + ", rendus tels quels " + fidele);
    }

    /** Un profil de plus pour un compte à lui, sous l'administrateur, toujours annulé : "admis" ou le SQLSTATE. */
    private static String[] ensemble(String... pseudos) throws SQLException {
        String[] r = new String[pseudos.length];
        try (Connection c = connexion("postgres"); Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            for (int k = 0; k < pseudos.length; k++) {
                String compte = "ffffffff-0000-4000-8000-" + String.format("%012d", k);
                s.execute("INSERT INTO public.\"User\"(\"id\", \"email\", \"password\") VALUES ('" + compte + "', 'pseudo" + k
                        + "@essai.fr', 'motdepasse-de-masse')");
                s.execute("SAVEPOINT x");
                try (java.sql.PreparedStatement q = c.prepareStatement("INSERT INTO public.\"Profil\"(\"compte\", \"pseudo\") VALUES"
                        + " (?::uuid, ?)")) {
                    q.setString(1, compte);
                    q.setString(2, pseudos[k]);
                    q.executeUpdate();
                    r[k] = "admis";
                } catch (SQLException e) {
                    r[k] = e.getSQLState();
                    s.execute("ROLLBACK TO SAVEPOINT x");
                }
            }
            c.rollback();
        }
        return r;
    }

    /**
     * UB51 à UB53 (`handle`) : deux pseudos qui se ressemblent ne coexistent pas, la base seule en décide ; hors de
     * l'alphabet, aucun ; par HTTP, le même 403 pour un pseudo pris et pour un alphabet refusé, la cause au journal.
     */
    private static void pseudos(EssaisBadgeHttp.Qui b) throws Exception {
        String[][] pareils = {{"Remi", "remi", "REMI", "Rem1", "reml", "R\u00E8m\u00EE", "re-mi", "R e m i", "r.e_m'i", "Rerni"},
            {"\u00C9lodie", "elodie", "E1odie", "El0die", "\u00CBL\u00D6D\u012EE", "e\u2019lodie"}, {"C\u0153ur", "coeur", "C0EUR"},
            {"\u00C6gir", "aegir"}, {"Strau\u00DF", "strauss"}, {"William", "vvilliam", "VVILLIAM", "W1ll1am"}, {"vvvx", "vwx", "WVX"},
            {"\u0141ukasz", "lukasz", "Iukasz"}, {"Lune", "lune", "\u013Cune"}, {"Bernard", "Bemard"}};
        String[] distincts = {"Remi", "Remy", "Rem", "Remir", "Lune", "Lunes", "Luna", "Ada", "Adam", "Bob", "Bobby", "Zoe", "Zo5", "Zos"};
        String[] refuses = {"\u0410da", "Ad\u0430", "\u039Fmega", "\u0633\u0627\u0645\u064A", "\u5C71\u7530\u592A", "e\u0301lo", "Bo\u200Bb", "Bob\u202E",
            "Bob ", " Bob", "-Bob", "Bob.", "Bo  b", "Bo-.b", "---", "Bob!", "Bob@x", "\uFF22ob", "Bob\u00A0x", "Bob\tx", "B\uD83D\uDE00b", "\u017Fami",
            "\u0132ssel", "Bob\\x", "Bob\u00B9"};
        List<String> faux = new ArrayList<>();
        for (String[] g : pareils) {
            String[] r = ensemble(g);
            for (int k = 0; k < g.length; k++) {
                if (!r[k].equals(k == 0 ? "admis" : "23505")) {
                    faux.add(g[k] + " apres " + g[0] + " : " + r[k]);
                }
            }
        }
        for (String x : ensemble(distincts)) {
            if (!x.equals("admis") && !x.equals("23505")) {
                faux.add("distinct : " + x);
            }
        }
        String[] d = ensemble(distincts);
        for (int k = 0; k < d.length; k++) {
            // « Ada » est pris par A (UB04) : lui seul est refusé.
            if (d[k].equals("admis") == distincts[k].equals("Ada")) {
                faux.add(distincts[k] + " : " + d[k]);
            }
        }
        String[] r = ensemble(refuses);
        for (int k = 0; k < r.length; k++) {
            if (!r[k].equals("23514")) {
                faux.add("hors de l'alphabet " + refuses[k] + " : " + r[k]);
            }
        }
        ligne(faux.isEmpty(), "UB51", pareils.length + " familles de pseudos qui se ressemblent : le premier seul est admis (23505"
                + " ensuite) ; " + distincts.length + " pseudos distincts coexistent, sauf celui de A ; " + refuses.length
                + " hors de l'alphabet : 23514 ; faux : " + faux);

        List<Integer> codes = new ArrayList<>();
        java.util.Set<String> corps = new java.util.TreeSet<>();
        List<String> causes = new ArrayList<>();
        for (String x : new String[] {"Ada", "ADA", "\u00C0d\u00E2", "a-d.a", "\u0410da", "Bob!"}) {
            EssaisBadgeHttp.Reponse q = poster("/profils", b, "{\"pseudo\":\"" + x + "\"}");
            codes.add(q.code());
            corps.add(q.texte());
            String l = EssaisBadgeHttp.derniere(JOURNAL);
            causes.add(l.substring(l.lastIndexOf(' ') + 1));
        }
        EssaisBadgeHttp.Reponse sien = poster("/profils", b, "{\"pseudo\":\"B\u00F4b d'Oz\"}");
        String rendu = lire("/moi/profil", MEME, b.cookie()).texte();
        ligne(codes.equals(List.of(403, 403, 403, 403, 403, 403)) && corps.size() == 1 && causes.equals(List.of("15", "15", "15", "15",
                "19", "19")) && sien.code() == 200 && rendu.contains("\"pseudo\":\"B\u00F4b d'Oz\""), "UB52", "par HTTP, A est « Ada » ; B"
                + " demande Ada, ADA, avec accents, avec separateurs, une lettre cyrillique, un signe : " + codes + ", " + corps.size()
                + " reponse, causes au journal " + causes + " ; le sien : " + sien.code() + ", garde et rendu tel qu'ecrit");

        // Deux pseudos de même forme au même instant : la base n'en garde qu'un.
        String admis = "";
        try (Connection c1 = connexion("postgres"); Connection c2 = connexion("postgres"); Statement s1 = c1.createStatement();
                Statement s2 = c2.createStatement()) {
            for (Connection c : new Connection[] {c1, c2}) {
                c.setAutoCommit(false);
            }
            // Deux comptes : sinon c'est `unique (compte)` qui ferait attendre.
            s2.execute("INSERT INTO public.\"User\"(\"id\", \"email\", \"password\") VALUES ('ffffffff-0000-4000-8000-0000000000ff',"
                    + " 'sosie@essai.fr', 'motdepasse-de-masse')");
            s1.execute("INSERT INTO public.\"Profil\"(\"compte\", \"pseudo\") SELECT \"id\", 'Milo' FROM public.\"User\" WHERE \"email\" ="
                    + " 'chloe@essai.fr'");
            s2.execute("SET LOCAL lock_timeout = '300ms'");
            try {
                s2.execute("INSERT INTO public.\"Profil\"(\"compte\", \"pseudo\") VALUES"
                        + " ('ffffffff-0000-4000-8000-0000000000ff', 'M1LO')");
                admis = "admis";
            } catch (SQLException e) {
                admis = e.getSQLState();
            }
            c2.rollback();
            c1.rollback();
        }
        ligne(admis.equals("55P03"), "UB53", "un pseudo ecrit et pas encore valide, un sosie au meme instant : il attend le premier ("
                + admis + "), il ne passe pas a cote");
    }

    /**
     * UB54 : chaque route d'Unisson qui écrit, avec une vraie session et le vrai jeton, appelée depuis un autre site
     * ou sans dire d'où : 403, rien ne change. Les lectures publiques restent ouvertes à qui ne dit rien, sans
     * session.
     */
    private static void origines(EssaisBadgeHttp.Qui b) throws Exception {
        String bonne = EssaisBadgeHttp.origine(p);
        String cle = poster("/critiques", b, critique(10, 5, "")).texte().replace("\"", "");
        String comptes = "SELECT (SELECT pg_catalog.count(*) FROM public.\"User\") || ' ' || (SELECT pg_catalog.count(*) FROM"
                + " public.\"Profil\") || ' ' || (SELECT pg_catalog.count(*) FROM public.\"Critique\") || ' ' || (SELECT"
                + " pg_catalog.count(*) FROM public.\"etat$session\")";
        String avant = valeur(comptes);
        String intacte = entiere(cle);
        String[][] provenances = {{}, {"Origin: https://mechant.example"}, {"Origin: null"}, {"Origin: http://127.0.0.1:1"},
            {"Origin: http://localhost:" + p}, {"Sec-Fetch-Site: cross-site"}, {"Sec-Fetch-Site: same-site"}, {"Sec-Fetch-Site: none"},
            {bonne, "Sec-Fetch-Site: cross-site"}, {bonne, "Origin: https://mechant.example"}, {"Origin: https://mechant.example", MEME},
            {"Referer: http://127.0.0.1:" + p + "/"}};
        String[][] ecritures = {{"POST", "/critiques", critique(11, 5, "")}, {"POST", "/profils", "{\"pseudo\":\"Zorro\"}"},
            {"DELETE", "/critiques/" + cle, null}, {"PATCH", "/critiques/" + cle, version(3, "")}, {"POST", "/badge/login", new String(EssaisBadgeHttp.corpsDe(B, EssaisBadgeHttp.MDP),
                    StandardCharsets.UTF_8)}, {"POST", "/badge/signup", new String(EssaisBadgeHttp.corpsDe("zorro@essai.fr",
                    EssaisBadgeHttp.MDP), StandardCharsets.UTF_8)}, {"POST", "/badge/logout", null}};
        Map<String, Integer> vus = new TreeMap<>();
        for (String[] e : ecritures) {
            for (String[] o : provenances) {
                List<String> t = new ArrayList<>(List.of(o));
                t.add(b.cookie());
                t.add(b.contre());
                String[] entetes = t.toArray(new String[0]);
                EssaisBadgeHttp.Reponse r = e[0].equals("PATCH") ? EssaisBadgeHttp.modifie(p, e[1], e[2], entetes)
                        : EssaisBadgeHttp.envoyer(p, e[2] == null ? EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, e[0],
                        e[1], entetes)) : EssaisBadgeHttp.poste(p, e[1], EssaisBadgeHttp.b(e[2]), entetes));
                vus.merge(r.code() + (r.entete("set-cookie") == null ? "" : " cookie"), 1, Integer::sum);
            }
        }
        String apres = valeur(comptes);
        String entiereAvant = entiere(cle);
        int vivante = lire("/badge", MEME, b.cookie()).code();
        List<Integer> publiques = new ArrayList<>();
        List<Integer> dAilleurs = new ArrayList<>();
        for (String x : new String[] {"/oeuvres", "/critiques", "/profils", "/oeuvres/" + oeuvre(2) + "/critiques"}) {
            publiques.add(lire(x).code());
            publiques.add(lire(x, MEME).code());
            publiques.add(lire(x, "Sec-Fetch-Site: none").code());
            dAilleurs.add(lire(x, "Origin: https://mechant.example", "Sec-Fetch-Site: cross-site").code());
        }
        int sup = EssaisBadgeHttp.supprime(p, "/critiques/" + cle, b).code();
        ligne(vus.equals(Map.of("403", ecritures.length * provenances.length)) && apres.equals(avant) && intacte.equals(entiereAvant) && vivante == 200
                && publiques.stream().allMatch(c -> c == 200) && dAilleurs.stream().allMatch(c -> c == 403) && sup == 200, "UB54",
                ecritures.length + " routes qui ecrivent, " + provenances.length + " provenances, avec la session et le jeton : " + vus
                + " ; comptes, profils, critiques, sessions : " + avant + " puis " + apres + " ; la session vit toujours (" + vivante
                + ") ; lectures publiques sans provenance, de la page, d'une adresse tapee : " + publiques + " ; par une page d'un autre"
                + " site : " + dAilleurs + " (inchange) ; la meme suppression depuis le site : " + sup);
    }

    /**
     *  UB55 : les cookies d'Unisson, au caractère près, dans les deux modes ; aucun hors de la connexion et de la
     *  sortie.
     */
    private static void cookies() throws Exception {
        List<String> faux = new ArrayList<>();
        for (boolean developpement : new boolean[] {false, true}) {
            String avant = developpement ? "" : "__Host-";
            String attributs = developpement ? "; Path=/; HttpOnly; SameSite=Strict" : "; Path=/; Secure; HttpOnly; SameSite=Strict";
            Hote h = hote();
            try (Serveur s = Serveur.demarrer(h, 0, new PrintStream(JOURNAL, true, StandardCharsets.UTF_8), developpement, System.err,
                    new Serveur.Ouvertures(null, new Inscriptions()))) {
                int q = s.port();
                EssaisBadgeHttp.Reponse r = EssaisBadgeHttp.envoyer(q, EssaisBadgeHttp.connexion(q, EssaisBadgeHttp.corpsDe(A,
                        EssaisBadgeHttp.MDP)));
                List<String> poses = r.toutes("set-cookie");
                String motif = "([A-Za-z0-9_-]{86})";
                Matcher m = Pattern.compile(avant + "badge=" + motif + Pattern.quote(attributs)).matcher(poses.isEmpty() ? "" : poses.get(0));
                boolean exacts = poses.size() == 2 && m.matches() && poses.get(1).matches(avant + "appareil=" + motif + "; Max-Age=2592000"
                        + Pattern.quote(attributs));
                if (r.code() != 200 || !exacts) {
                    faux.add("connexion " + r.code() + ", cookies exacts " + exacts);
                    continue;
                }
                String cookie = "Cookie: " + avant + "badge=" + m.group(1);
                String autre = "Cookie: " + (developpement ? "__Host-" : "") + "badge=" + m.group(1);
                String contre = r.texte().replace("\"", "");
                EssaisBadgeHttp.SECRETS.add(m.group(1));
                EssaisBadgeHttp.SECRETS.add(contre);
                EssaisBadgeHttp.Reponse[] muettes = {EssaisBadgeHttp.jeton(q, MEME, cookie), EssaisBadgeHttp.envoyer(q, EssaisBadgeHttp.b(
                        EssaisBadgeHttp.tete(q, "GET", "/critiques"))), EssaisBadgeHttp.envoyer(q, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(q,
                        "GET", "/moi/profil", MEME, cookie)))};
                for (EssaisBadgeHttp.Reponse x : muettes) {
                    if (x.code() != 200 || x.entete("set-cookie") != null) {
                        faux.add("une reponse sans cookie a poser : " + x.code());
                    }
                }
                int deLAutre = EssaisBadgeHttp.jeton(q, MEME, autre).code();
                EssaisBadgeHttp.Reponse sortie = EssaisBadgeHttp.envoyer(q, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(q, "POST",
                        "/badge/logout", EssaisBadgeHttp.origine(q), cookie, "Badge-Jeton: " + contre)));
                if (deLAutre != 401 || sortie.code() != 200 || !sortie.toutes("set-cookie").equals(List.of(avant + "badge=; Max-Age=0"
                        + attributs)) || EssaisBadgeHttp.jeton(q, MEME, cookie).code() != 401) {
                    faux.add("le nom de l'autre mode " + deLAutre + ", sortie " + sortie.code() + " " + sortie.toutes("set-cookie"));
                }
            } finally {
                HOTES.remove(h);
                h.fermerLaBase();
            }
        }
        ligne(faux.isEmpty(), "UB55", "en mode normal (__Host-, Secure) et en developpement local (ni l'un ni l'autre), toujours HttpOnly,"
                + " SameSite=Strict, Path=/, sans Domain : la connexion en pose deux, la sortie efface celui de la session avec les memes"
                + " attributs, les lectures n'en posent aucun, le nom de l'autre mode n'ouvre rien ; faux : " + faux);
    }

    /**
     * UB56, UB57 : une déconnexion qui ne ferme rien ne se dit jamais faite. UB56 : la base répond et ne supprime pas.
     * UB57 : la base a disparu ; elle revient, la session vit encore, la même requête la ferme.
     */
    private static void deconnexionManquee() throws Exception {
        EssaisBadgeHttp.Qui b = EssaisBadgeHttp.session(p, B, "UB56");
        byte[] sortir = EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "POST", "/badge/logout", EssaisBadgeHttp.origine(p), b.cookie(),
                b.contre()));
        sql("CREATE FUNCTION public.dv_uni_retient() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NULL; END'",
                "CREATE TRIGGER dv_uni_retient BEFORE DELETE ON public.\"etat$session\" FOR EACH ROW EXECUTE FUNCTION public.dv_uni_retient()");
        EssaisBadgeHttp.Reponse manquee;
        String trace;
        int vit;
        try {
            manquee = EssaisBadgeHttp.envoyer(p, sortir);
            trace = EssaisBadgeHttp.derniere(JOURNAL);
            vit = lire("/badge", MEME, b.cookie()).code();
        } finally {
            sql("DROP TRIGGER dv_uni_retient ON public.\"etat$session\"", "DROP FUNCTION public.dv_uni_retient()");
        }
        EssaisBadgeHttp.Reponse faite = EssaisBadgeHttp.envoyer(p, sortir);
        int encore = EssaisBadgeHttp.envoyer(p, sortir).code();
        int morte = lire("/badge", MEME, b.cookie()).code();
        ligne(manquee.code() == 503 && manquee.entete("set-cookie") == null && trace.endsWith("cause " + Hote.CAUSE_SESSION_RESTEE)
                && vit == 200 && faite.code() == 200 && encore == 401 && morte == 401, "UB56", "la base ne supprime pas la session, sans"
                + " erreur : deconnexion " + manquee.code() + ", cookie garde pour recommencer, journal « " + trace.substring(Math.max(0,
                trace.length() - 40)) + " », la session vit (" + vit + ") ; la base reparee, la meme requete : " + faite.code()
                + ", une de plus : " + encore + ", GET /badge " + morte);

        try (EssaisBadgeHttp.Relais r = new EssaisBadgeHttp.Relais(port)) {
            Hote h = Hote.charger(module, new Hote.Options(5_000, null, Hote.sha256(Files.readAllBytes(module.resolve("manifeste.txt")))));
            HOTES.add(h);
            h.ouvrirLaBase(conf(WEB));
            h.reserverLaBase(true);
            h.controlerLesRegles(regles);
            h.ouvrirLeBadge(conf(CLE));
            h.ouvrirLEtat(Jetable.configuration(r.port(), BASE, TENUE));
            try (Serveur s = Serveur.demarrer(h, 0, new PrintStream(JOURNAL, true, StandardCharsets.UTF_8), false)) {
                int q = s.port();
                EssaisBadgeHttp.Qui c = EssaisBadgeHttp.session(q, B, "UB57");
                byte[] sortie = EssaisBadgeHttp.b(EssaisBadgeHttp.tete(q, "POST", "/badge/logout", EssaisBadgeHttp.origine(q), c.cookie(),
                        c.contre()));
                r.refuser(true);
                r.rompre();
                List<Integer> pendant = new ArrayList<>();
                boolean cookie = false;
                for (int k = 0; k < 5; k++) {
                    EssaisBadgeHttp.Reponse x = EssaisBadgeHttp.envoyer(q, sortie);
                    pendant.add(x.code());
                    cookie |= x.entete("set-cookie") != null;
                }
                String ditAuJournal = EssaisBadgeHttp.derniere(JOURNAL);
                // Un autre serveur, dont la base répond, dit ce qu'il en est : la session vit, et le client a été prévenu.
                int ailleurs = lire("/badge", MEME, c.cookie()).code();
                r.refuser(false);
                int retour = 503;
                long debut = System.nanoTime();
                while (retour == 503 && System.nanoTime() - debut < 15_000_000_000L) {
                    Thread.sleep(200);
                    retour = EssaisBadgeHttp.envoyer(q, sortie).code();
                }
                int fin = lire("/badge", MEME, c.cookie()).code();
                ligne(pendant.stream().allMatch(x -> x == 503) && !cookie && ditAuJournal.contains(" POST /badge/logout 503 etat ")
                        && ailleurs == 200 && retour == 200 && fin == 401, "UB57", "l'etat partage injoignable : cinq deconnexions " + pendant
                        + ", jamais 200 ni 401, aucun cookie efface, « POST /badge/logout 503 etat » au journal ; sur un autre serveur la"
                        + " session vit (" + ailleurs + ") ; la base revenue, la meme requete : " + retour + ", puis partout " + fin);
            }
        }
    }


    /** Le corps d'une modification : la note et le scénario égaux, le même numéro dans `pour` ; rien de l'œuvre ni de l'auteur. */
    private static String version(int k, String enPlus) {
        return "{\"saison\":0,\"note\":" + k + ",\"scenario\":" + k + ",\"interpretation\":0,\"image_son\":0,\"rythme\":5,\"pour\":\""
                + "belle image, version " + k + "\",\"contre\":\"\",\"texte\":\"" + TEXTE + "\",\"divulgache\":true" + enPlus + "}";
    }

    private static EssaisBadgeHttp.Reponse modifier(String cle, EssaisBadgeHttp.Qui q, String corps) throws Exception {
        return EssaisBadgeHttp.modifie(p, "/critiques/" + cle, corps, EssaisBadgeHttp.origine(p), q.cookie(), q.contre());
    }

    /** La ligne entière, lue par l'administration ; "" si elle n'est plus là. */
    private static String entiere(String cle) throws SQLException {
        return valeur("SELECT COALESCE((SELECT c::text FROM public.\"Critique\" AS c WHERE \"id\" = ?::uuid), '')", cle);
    }

    /** Une critique neuve de `q` ; le quota remis à zéro avant : ces essais écrivent plus de soixante fois. */
    private static String neuve(EssaisBadgeHttp.Qui q, int oeuvre) throws Exception {
        sql("DELETE FROM public.\"etat$compte\"");
        EssaisBadgeHttp.Reponse r = poster("/critiques", q, critique(oeuvre, 8, ""));
        if (r.code() != 200) {
            throw new IllegalStateException("la critique d'un essai n'est pas creee : " + r.dire());
        }
        return r.texte().replace("\"", "");
    }

    /** UB17 : l'auteur modifie, et rien d'autre ne change ; UB18 : un autre compte, une clé absente, une critique supprimée : la même réponse. */
    private static void modification(EssaisBadgeHttp.Qui a, EssaisBadgeHttp.Qui b) throws Exception {
        String cle = neuve(a, 5);
        String fixes = "SELECT \"oeuvre\" || ' ' || \"auteur\" || ' ' || \"posee\" FROM public.\"Critique\" WHERE \"id\" = ?::uuid";
        String avant = valeur(fixes, cle);
        String jamais = valeur("SELECT \"modifiee\"::text FROM public.\"Critique\" WHERE \"id\" = ?::uuid", cle);
        String autres = valeur("SELECT pg_catalog.string_agg(c::text, ' ' ORDER BY \"id\") FROM public.\"Critique\" AS c WHERE \"id\" <> ?::uuid", cle);
        String n = critiques();
        EssaisBadgeHttp.Reponse r = modifier(cle, a, version(3, ""));
        String lue = lire("/oeuvres/" + oeuvre(5) + "/critiques").texte();
        boolean change = lue.contains("\"note\":3,\"scenario\":3") && lue.contains("belle image, version 3") && lue.contains("\"divulgache\":true");
        String heure = valeur("SELECT (pg_catalog.abs(\"modifiee\" - extract(epoch FROM pg_catalog.now())) < 60)::text FROM public.\"Critique\""
                + " WHERE \"id\" = ?::uuid", cle);
        boolean reste = avant.equals(valeur(fixes, cle)) && n.equals(critiques()) && autres.equals(valeur("SELECT pg_catalog.string_agg(c::text, ' '"
                + " ORDER BY \"id\") FROM public.\"Critique\" AS c WHERE \"id\" <> ?::uuid", cle));
        List<String> j = JOURNAL.toString(StandardCharsets.UTF_8).lines().filter(l -> l.contains(" ecriture PATCH /critiques/:id identite "
                + identiteDe(A) + " cle " + cle + " ")).toList();
        ligne(jamais.equals("0") && r.code() == 200 && r.texte().equals("\"" + cle + "\"") && change && heure.equals("true") && reste && j.size() == 2
                && j.get(0).contains("demandee") && j.get(1).contains("issue rend"), "UB17", "l'auteur modifie sa critique : " + r.dire()
                + " ; lue changee : " + change + ", modifiee (0 avant : " + jamais + ") a l'heure de la base : " + heure + " ; l'oeuvre, l'auteur, posee"
                + " et les autres critiques n'ont pas change : " + reste + " ; au journal : " + j.size() + " lignes, demandee puis rend");

        String entiere = entiere(cle);
        EssaisBadgeHttp.Reponse vol = modifier(cle, b, version(1, ""));
        boolean intacte = entiere.equals(entiere(cle));
        EssaisBadgeHttp.Reponse absente = modifier("00000000-0000-4000-8000-0000000000ff", a, version(1, ""));
        int sup = EssaisBadgeHttp.supprime(p, "/critiques/" + cle, a).code();
        EssaisBadgeHttp.Reponse partie = modifier(cle, a, version(1, ""));
        ligne(vol.code() == 404 && intacte && absente.code() == 404 && partie.code() == 404 && absente.texte().equals(vol.texte()) && partie.texte().equals(vol.texte()) && sup == 200
                && entiere(cle).isEmpty(), "UB18", "un autre compte modifie la critique : " + vol.dire() + ", la ligne n'a pas change : " + intacte
                + " ; une cle absente, puis la sienne une fois supprimee : la meme reponse, " + absente.code() + " et " + partie.code()
                + " ; aucune ligne recreee");
    }

    private static String identiteDe(String adresse) {
        try {
            return EssaisBadgeHttp.identite(adm, adresse);
        } catch (SQLException e) {
            return "?";
        }
    }

    /** UB19 : ce que le corps, l'adresse ou la session n'admettent pas ; UB20 : le même droit, en SQL, sous le rôle applicatif. */
    private static void corpsEtDroits(EssaisBadgeHttp.Qui a, EssaisBadgeHttp.Qui b) throws Exception {
        String cle = neuve(a, 5);
        String entiere = entiere(cle);
        String o = EssaisBadgeHttp.origine(p);
        String c = "/critiques/" + cle;
        String bon = version(2, "");
        Map<String, String> faux = new TreeMap<>();
        Object[][] cas = {
            {400, "avec id", modifier(cle, a, version(2, ",\"id\":\"" + cle + "\""))},
            {400, "avec auteur", modifier(cle, a, version(2, ",\"auteur\":\"" + identiteDe(B) + "\""))},
            {400, "avec oeuvre", modifier(cle, a, version(2, ",\"oeuvre\":\"" + oeuvre(6) + "\""))},
            {400, "avec posee", modifier(cle, a, version(2, ",\"posee\":1"))},
            {400, "avec modifiee", modifier(cle, a, version(2, ",\"modifiee\":1"))},
            {400, "sans note", modifier(cle, a, bon.replace("\"note\":2,", ""))},
            {400, "une note de 11", modifier(cle, a, bon.replace("\"note\":2,", "\"note\":11,"))},
            {400, "un texte trop court", modifier(cle, a, bon.replace(TEXTE, "court"))},
            {400, "un texte trop long", modifier(cle, a, bon.replace(TEXTE, "x".repeat(20_001)))},
            {400, "un corps plus grand que le plafond", modifier(cle, a, bon.replace(TEXTE, "x".repeat(400_000)))},
            {400, "un corps vide", modifier(cle, a, "")},
            {400, "un segment en majuscules", modifier(cle.toUpperCase(java.util.Locale.ROOT).replace('0', 'A'), a, bon)},
            {400, "un segment qui n'est pas un uuid", modifier("1", a, bon)},
            {404, "un segment vide", modifier("", a, bon)},
            {404, "un segment de plus", modifier(cle + "/x", a, bon)},
            {400, "une requete apres ?", modifier(cle + "?note=1", a, bon)},
            {404, "PATCH /critiques", EssaisBadgeHttp.modifie(p, "/critiques", bon, o, a.cookie(), a.contre())},
            {401, "sans session", EssaisBadgeHttp.modifie(p, c, bon, o)},
            {403, "sans jeton", EssaisBadgeHttp.modifie(p, c, bon, o, a.cookie())},
            {403, "le jeton d'un autre", EssaisBadgeHttp.modifie(p, c, bon, o, a.cookie(), b.contre())},
            {403, "sans origine", EssaisBadgeHttp.modifie(p, c, bon, a.cookie(), a.contre())},
            {403, "d'une autre origine", EssaisBadgeHttp.modifie(p, c, bon, "Origin: http://ailleurs.example", a.cookie(), a.contre())},
        };
        for (Object[] x : cas) {
            int code = ((EssaisBadgeHttp.Reponse) x[2]).code();
            if (code != (Integer) x[0]) {
                faux.put((String) x[1], code + " au lieu de " + x[0]);
            }
        }
        boolean intacte = entiere.equals(entiere(cle));
        int ensuite = modifier(cle, a, bon).code();
        ligne(faux.isEmpty() && intacte && ensuite == 200, "UB19", cas.length + " modifications hors de leur forme, sans session, sans jeton ou"
                + " d'ailleurs : refusees, la ligne n'a pas change (" + intacte + ") ; la meme, juste : " + ensuite + " ; ecarts : " + faux);

        Thread.sleep(1_100); // la seconde de la derniere modification passe : sa date ne vaut plus
        String moi = "SELECT pg_catalog.set_config('app.user_id', '" + identiteDe(A) + "', true); ";
        String ou = " WHERE \"id\" = '" + cle + "'";
        String heure = "\"modifiee\" = pg_catalog.floor(extract(epoch FROM pg_catalog.transaction_timestamp()))::bigint";
        String u = "UPDATE public.\"Critique\" SET ";
        String[][] ordres = {{"admis", u + "\"note\" = 1, " + heure}, {"42501", u + "\"note\" = 1"}, {"42501", u + "\"note\" = 1, \"modifiee\" = 0"},
            {"42501", u + "\"note\" = 1, \"modifiee\" = 253402300799"}, {"42501", u + "\"auteur\" = '" + identiteDe(B) + "', " + heure},
            {"42501", u + "\"oeuvre\" = '" + oeuvre(6) + "', " + heure}, {"42501", u + "\"posee\" = 1, " + heure}, {"42501", u + "\"id\" = \"id\", " + heure}};
        List<String> ecarts = new ArrayList<>();
        for (String[] x : ordres) {
            String dit = sous(APP, moi + x[1] + ou);
            if (!dit.equals(x[0])) {
                ecarts.add(x[1] + " : " + dit);
            }
        }
        String pose = sous(APP, "INSERT INTO public.\"Critique\"(\"modifiee\") VALUES (1)");
        int[] touchees = new int[2];
        try (Connection x = connexion("postgres"); Statement s = x.createStatement()) {
            x.setAutoCommit(false);
            s.execute("SET ROLE " + APP);
            for (int k = 0; k < 2; k++) {
                s.execute("SELECT pg_catalog.set_config('app.user_id', '" + identiteDe(k == 0 ? A : B) + "', true)");
                touchees[k] = s.executeUpdate(u + "\"note\" = 1, " + heure + ou);
            }
            x.rollback();
        }
        ligne(ecarts.isEmpty() && pose.equals("42501") && touchees[0] == 1 && touchees[1] == 0, "UB20", "en SQL sous le role applicatif : "
                + ordres.length + " modifications, admise seulement avec l'heure de la transaction et sans la cle, l'auteur, l'oeuvre ni posee ; ecarts : "
                + ecarts + " ; creer avec modifiee : " + pose + " ; lignes touchees par le meme ordre sous A et sous B : " + touchees[0] + " et " + touchees[1]);
        EssaisBadgeHttp.supprime(p, c, a);

        // UB27 : au démarrage, l'hôte relit le droit de changer chaque colonne qu'une route modifie, la date comprise.
        StringBuilder dits = new StringBuilder();
        boolean vus = true;
        for (String colonne : new String[] {"note", "modifiee"}) {
            sql("REVOKE UPDATE (\"" + colonne + "\") ON public.\"Critique\" FROM " + APP);
            String dit = demarrage();
            sql("GRANT UPDATE (\"" + colonne + "\") ON public.\"Critique\" TO " + APP);
            vus &= dit.contains("ne peut pas modifier la colonne " + colonne + " de la table Critique (droit UPDATE)");
            dits.append(dit).append(" | ");
        }
        String rendu = demarrage();
        ligne(vus && rendu.equals("demarre"), "UB27", "le droit UPDATE d'une colonne retire, un serveur neuf dit : " + dits + "rendu : " + rendu);
    }

    private static <T> FutureTask<T> aCote(java.util.concurrent.Callable<T> c) {
        FutureTask<T> t = new FutureTask<>(c);
        Thread f = new Thread(t, "essai-unisson");
        f.setDaemon(true);
        f.start();
        return t;
    }

    /** UB21 : des modifications au même instant, jamais mêlées ; UB22 : la critique supprimée pendant que la modification attend. */
    private static void simultanees(EssaisBadgeHttp.Qui a) throws Exception {
        String cle = neuve(a, 5);
        CountDownLatch depart = new CountDownLatch(1);
        List<FutureTask<Integer>> l = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            String corps = version(i, "");
            l.add(aCote(() -> {
                depart.await();
                return modifier(cle, a, corps).code();
            }));
        }
        depart.countDown();
        Map<Integer, Integer> vus = new TreeMap<>();
        for (FutureTask<Integer> t : l) {
            vus.merge(t.get(60, TimeUnit.SECONDS), 1, Integer::sum);
        }
        String finale = valeur("SELECT \"note\" || ' ' || \"scenario\" || ' ' || \"pour\" FROM public.\"Critique\" WHERE \"id\" = ?::uuid", cle);
        String[] f = finale.split(" ", 3);
        ligne(vus.getOrDefault(200, 0) >= 2 && vus.keySet().stream().allMatch(k -> k == 200 || k == 503) && f[0].equals(f[1])
                && f[2].equals("belle image, version " + f[0]), "UB21", "dix modifications au meme instant : " + vus + " ; la ligne est l'une"
                + " d'elles, entiere : « " + finale + " » (la derniere validee l'emporte)");

        EssaisBadgeHttp.Reponse r;
        boolean attendait;
        try (Connection x = connexion("postgres"); Statement s = x.createStatement()) {
            x.setAutoCommit(false);
            s.execute("DELETE FROM public.\"Critique\" WHERE \"id\" = '" + cle + "'");
            FutureTask<EssaisBadgeHttp.Reponse> t = aCote(() -> modifier(cle, a, version(4, "")));
            String attente = "0";
            for (int k = 0; k < 60 && attente.equals("0"); k++) {
                Thread.sleep(50);
                attente = valeur("SELECT pg_catalog.count(*)::text FROM pg_catalog.pg_stat_activity WHERE wait_event_type = 'Lock' AND"
                        + " pg_catalog.starts_with(query, 'UPDATE ONLY')");
            }
            attendait = attente.equals("1") && !t.isDone();
            x.commit();
            r = t.get(60, TimeUnit.SECONDS);
        }
        ligne(attendait && r.code() == 404 && entiere(cle).isEmpty(), "UB22", "la critique supprimee pendant que la modification attend la ligne ("
                + attendait + ") : " + r.dire() + ", aucune ligne recreee");
    }

    /** UB23 : le quota de l'heure est celui des créations et des suppressions ; une modification manquée compte. */
    private static void quota(EssaisBadgeHttp.Qui a, EssaisBadgeHttp.Qui b) throws Exception {
        String cle = neuve(a, 5); // la premiere ecriture de l'heure
        Map<Integer, Integer> vus = new TreeMap<>();
        for (int k = 2; k <= 60; k++) {
            vus.merge((k % 2 == 0 ? modifier(cle, a, version(k % 10 + 1, "")) : modifier("00000000-0000-4000-8000-0000000000ff", a, version(1, ""))).code(), 1,
                    Integer::sum);
        }
        String entiere = entiere(cle);
        int plus = modifier(cle, a, version(5, "")).code();
        int creer = poster("/critiques", a, critique(6, 5, "")).code();
        int supprimer = EssaisBadgeHttp.supprime(p, "/critiques/" + cle, a).code();
        int autre = modifier(cle, b, version(5, "")).code();
        ligne(vus.equals(Map.of(200, 30, 404, 29)) && plus == 429 && creer == 429 && supprimer == 429 && autre == 404 && entiere.equals(entiere(cle)),
                "UB23", "une creation puis 59 modifications dans l'heure : " + vus + " ; une de plus " + plus + ", creer " + creer + ", supprimer "
                + supprimer + " ; un autre compte n'est pas limite : " + autre);
        sql("DELETE FROM public.\"etat$compte\"", "DELETE FROM public.\"Critique\" WHERE \"id\" = '" + cle + "'");
    }

    /**
     * UB24 : la base en pause : 503 avant le corps, la session et le quota, puis tout revient ; UB25 : la réponse au
     * COMMIT perdue ou le COMMIT jamais reçu : 500, la clé marquée `?` au journal, puis la seconde ligne dit ce que la
     * base contient ; UB26 : sans les règles contrôlées : 501.
     */
    private static void pannes(EssaisBadgeHttp.Qui a) throws Exception {
        String cle = neuve(a, 5);
        String entiere = entiere(cle);
        int avant = p;
        String compte = "SELECT COALESCE(pg_catalog.sum(pg_catalog.cardinality(\"instants\")), 0)::text FROM public.\"etat$compte\"";
        try (EssaisBadgeHttp.Relais relais = new EssaisBadgeHttp.Relais(port)) {
            ByteArrayOutputStream j = new ByteArrayOutputStream();
            Hote h = parRelais(relais.port(), true);
            try (Serveur s = Serveur.demarrer(h, 0, new PrintStream(j, true, StandardCharsets.UTF_8), false)) {
                p = s.port();
                relais.refuser(true);
                relais.rompre();
                List<Integer> chute = new ArrayList<>();
                while (chute.size() < 12 && EssaisBadgeHttp.lignesAvec(j, "reouvertures manquees de suite").isEmpty()) {
                    chute.add(modifier(cle, a, version(6, "")).code());
                }
                String comptes = valeur(compte);
                int demandees = relais.refusees.get();
                List<Integer> pause = List.of(modifier(cle, a, version(6, "")).code(), modifier(cle, a, version(7, "")).code(), EssaisBadgeHttp.modifie(p,
                        "/critiques/" + cle, version(6, ""), EssaisBadgeHttp.origine(p)).code());
                boolean rien = relais.refusees.get() == demandees && comptes.equals(valeur(compte)) && entiere.equals(entiere(cle));
                relais.refuser(false);
                int retour = 0;
                for (int k = 0; k < 75 && retour != 200; k++) {
                    Thread.sleep(200);
                    retour = modifier(cle, a, version(9, "")).code();
                }
                ligne(chute.size() < 12 && chute.stream().allMatch(c -> c == 503 || c == 500) && pause.equals(List.of(503, 503, 503)) && rien && retour == 200,
                        "UB24", "la base disparait : modifier " + chute + " (500 : une voie rompue sous l'appel, rien d'ecrit), puis la pause : " + pause + " (la troisieme sans session), rien demande a la"
                        + " base, rien compte au quota, la ligne intacte : " + rien + " ; elle revient : " + retour);
            } finally {
                h.fermerLaBase();
            }
        }
        StringBuilder vus = new StringBuilder();
        boolean conforme = true;
        for (int k = 0; k < 2; k++) {
            try (EssaisBadgeHttp.Relais relais = new EssaisBadgeHttp.Relais(port)) {
                ByteArrayOutputStream j = new ByteArrayOutputStream();
                Hote h = parRelais(relais.port(), true);
                try (Serveur s = Serveur.demarrer(h, 0, new PrintStream(j, true, StandardCharsets.UTF_8), false)) {
                    p = s.port();
                    sql("DELETE FROM public.\"etat$compte\"");
                    relais.couper(k == 0);
                    int perdue = modifier(cle, a, version(k + 1, "")).code();
                    boolean candidate = !EssaisBadgeHttp.lignesAvec(j, " cle ?" + cle + " issue inconnue cause " + Hote.CAUSE_VALIDATION_INCONNUE).isEmpty();
                    Thread.sleep(300);
                    String note = valeur("SELECT \"note\"::text FROM public.\"Critique\" WHERE \"id\" = ?::uuid", cle);
                    for (int n = 0; n < 20 && EssaisBadgeHttp.lignesAvec(j, " apres coup : ").isEmpty(); n++) {
                        modifier("00000000-0000-4000-8000-0000000000ff", a, version(1, ""));
                    }
                    List<String> coup = EssaisBadgeHttp.lignesAvec(j, " apres coup : ");
                    boolean bon = perdue == 500 && candidate && note.equals("1") && coup.size() == 1 && coup.get(0)
                            .endsWith(" cle " + cle + " apres coup : " + (k == 0 ? Base.APRES_COUP_VALIDEE : Base.APRES_COUP_ANNULEE));
                    conforme &= bon;
                    vus.append(" ; ").append(k == 0 ? "recu, sa reponse perdue : " : "jamais recu : ").append(perdue).append(", cle ? au journal ")
                            .append(candidate).append(", note en base ").append(note).append(", ").append(coup.size()).append(" ligne apres coup")
                            .append(bon ? "" : " (FAUX : " + coup + ")");
                } finally {
                    h.fermerLaBase();
                }
            }
        }
        ligne(conforme, "UB25", "le COMMIT d'une modification" + vus);

        Hote h = parRelais(port, false);
        try (Serveur s = Serveur.demarrer(h, 0, new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8), false)) {
            p = s.port();
            String ligne = entiere(cle);
            int code = modifier(cle, a, version(8, "")).code();
            ligne(code == 501 && ligne.equals(entiere(cle)), "UB26", "sans --empreinte-des-regles, modifier : " + code + ", la ligne n'a pas change");
        } finally {
            h.fermerLaBase();
        }
        p = avant;
        sql("DELETE FROM public.\"etat$compte\"", "DELETE FROM public.\"Critique\" WHERE \"id\" = '" + cle + "'");
    }

    /** Un hôte dont le rôle applicatif passe par ce port ; le badge et l'état, tout droit. */
    private static Hote parRelais(int portDeLaBase, boolean controlees) throws Exception {
        Hote h = Hote.charger(module, new Hote.Options(5_000, null, Hote.sha256(Files.readAllBytes(module.resolve("manifeste.txt")))));
        h.ouvrirLaBase(Jetable.configuration(portDeLaBase, BASE, WEB));
        h.reserverLaBase(true);
        if (controlees) {
            h.controlerLesRegles(regles);
        }
        h.ouvrirLeBadge(conf(CLE));
        h.ouvrirLEtat(conf(TENUE));
        return h;
    }

    /** UB08 : une politique changée dans la base : le serveur en marche ne rend plus rien, un autre ne démarre pas. */
    private static void politique() throws Exception {
        String avant = valeur("SELECT pg_catalog.count(*)::text FROM pg_catalog.pg_policies WHERE tablename = 'Critique'");
        int lues = cles(lire("/critiques")).size();
        sql("ALTER POLICY \"read$1\" ON public.\"Critique\" USING (\"auteur\" = NULLIF(pg_catalog.current_setting('app.user_id', true),"
                + " '')::uuid)");
        String neuf = demarrage();
        EssaisBadgeHttp.Reponse enMarche = lire("/critiques");
        sql("ALTER POLICY \"read$1\" ON public.\"Critique\" USING (TRUE)");
        String retabli = demarrage();
        ligne(avant.equals("4") && lues == 2 && !neuf.equals("demarre") && enMarche.code() >= 500 && !enMarche.texte().contains("note")
                && retabli.equals("demarre"), "UB08", "la lecture publique remplacee par `auteur = me` : un serveur neuf dit « " + neuf
                + " » ; celui en marche, qui rendait " + lues + " lignes : " + enMarche.dire() + " ; regle remise, un neuf : " + retabli);
    }

    /** UB09 : la déconnexion ferme la session ; les lectures publiques restent, les écritures non. */
    private static void deconnexion(EssaisBadgeHttp.Qui a) throws Exception {
        // Le serveur en marche a vu la règle changée (UB08) : il est malade, et le reste. Un neuf, sur le même état partagé.
        serveur.close();
        serveur = Serveur.demarrer(hote(), 0, new PrintStream(JOURNAL, true, StandardCharsets.UTF_8), false, System.err,
                new Serveur.Ouvertures(null, new Inscriptions()));
        p = serveur.port();
        int avant = lire("/badge", MEME, a.cookie()).code();
        EssaisBadgeHttp.Reponse sortie = EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "POST", "/badge/logout",
                EssaisBadgeHttp.origine(p), a.cookie(), a.contre())));
        int apres = lire("/badge", MEME, a.cookie()).code();
        int ecrit = poster("/critiques", a, critique(4, 5, "")).code();
        int public1 = lire("/critiques").code();
        ligne(avant == 200 && sortie.code() == 200 && apres == 401 && ecrit == 401 && public1 == 200 && critiques().equals("2"),
                "UB09", "la session vaut sur un serveur neuf (etat partage) : " + avant + " ; deconnexion " + sortie.code()
                + ", puis GET /badge " + apres + ", ecrire " + ecrit + ", lire sans compte " + public1);
    }

    /** UB10 : ni adresse, ni mot de passe, ni jeton, ni texte d'une critique dans le journal du serveur. */
    private static void journal() {
        String j = JOURNAL.toString(StandardCharsets.UTF_8);
        List<String> vus = new ArrayList<>();
        for (String s : EssaisBadgeHttp.SECRETS) {
            if (j.contains(s)) {
                vus.add("un jeton");
            }
        }
        for (String s : new String[] {"@essai", EssaisBadgeHttp.MDP, "critique d'essai", "belle image", "Ada"}) {
            if (j.contains(s)) {
                vus.add(s);
            }
        }
        ligne(j.lines().count() > 40 && vus.isEmpty(), "UB10", j.lines().count() + " lignes de journal, aucune adresse, aucun mot de"
                + " passe, aucun jeton, aucun texte de critique ; vus : " + vus);
    }
}
