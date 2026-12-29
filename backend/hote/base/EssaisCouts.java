import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ce que coûte chaque route qu'un serveur d'Unisson sert, en blocs lus dans la base, et que rien n'en suit la
 * taille. Joué par EssaisUnissonBase, sur sa base ; le tableau des chiffres est docs/couts.md. PLANIFICATION : ce
 * que la base lit pour choisir le plan, en plus des lignes.
 *
 * CT01 : chaque requête du module, à 25 000 critiques puis à 50 000 (et deux fois plus de comptes, de profils, d'œuvres, de
 * sessions et de compteurs) ; CT02 : la requête HTTP entière à 50 000, l'état partagé compris, et aucune route sans mesure ;
 * CT03 : les tables grandissent d'un coup sous un serveur qui sert déjà, sans statistiques ; CT04 : la page la plus lourde ;
 * CT05 : ni taille demandée, ni curseur forgé.
 */
final class EssaisCouts {

    private EssaisCouts() {
    }

    /** Une page pleine : 21 lignes, chacune dans son bloc, et la descente de l'index ; et une page d'une ligne ou vide. */
    private static final int PAGE = 40;
    private static final int UNE = 8;
    /** Ce que l'état partagé ajoute à une requête avec session : la session, le compteur, et ce qu'ils récrivent. */
    private static final int SESSION = 40;
    /** Une page dont chaque texte est le plus long qui soit : 21 lignes de 20 000 octets, rangés à part par morceaux. */
    private static final int PAGE_LOURDE = 600;
    /** Ce que la base lit pour choisir le plan : l'entrée de chaque index, et ses deux bouts (la plus petite et la plus grande clé). */
    private static final int PLANIFICATION = 20;
    /** De 25 000 à 50 000 critiques : un étage par index descendu, au plus. */
    private static final int CROISSANCE = 8;

    private static final String C = "chloe@essai.fr";
    private static final UUID ZERO = new UUID(0, 0);
    private static final String LOURDE = EssaisUnissonBase.oeuvre(900_001);

    /** Une requête à mesurer : sa route, ce qu'elle a de particulier, les réglages de l'hôte, le texte, ses valeurs, sa borne. */
    private record Mesure(String route, String cas, String poser, String sql, Object[] valeurs, int borne) {
    }

    private static String moi;

    private static String compte(int n) {
        return String.format("eeeeeeee-0000-4000-9000-%012d", n);
    }

    private static final String CLE_DE_COMPTE = "('eeeeeeee-0000-4000-9000-' || pg_catalog.lpad(%s::text, 12, '0'))::uuid";
    private static final String CLE_D_OEUVRE = "('00000000-0000-8000-8000-' || pg_catalog.lpad((1000 + %s)::text, 12, '0'))::uuid";

    /** Les comptes, profils, œuvres, sessions, compteurs et appareils de n0 à n1, puis 25 000 critiques de plus. */
    private static void remplir(int n0, int n1) throws SQLException {
        String n = " FROM pg_catalog.generate_series(" + n0 + ", " + n1 + ") AS n";
        String cle = String.format(CLE_DE_COMPTE, "n");
        EssaisUnissonBase.sql("INSERT INTO public.\"User\"(\"id\", \"email\", \"password\") SELECT " + cle + ", 'cout' || n || '@essai.fr',"
                + " 'motdepasse-de-masse'" + n,
                "INSERT INTO public.\"Profil\"(\"id\", \"compte\", \"pseudo\") SELECT pg_catalog.gen_random_uuid(), " + cle + ", 'cout ' || n" + n,
                "INSERT INTO public.\"Oeuvre\" SELECT " + String.format(CLE_D_OEUVRE, "n") + ", 'titre ' || n, o.\"titre_original\","
                + " o.\"annee\", o.\"annee_fin\", o.\"serie\", o.\"saisons\", o.\"duree\", o.\"auteurs\", o.\"pays\", o.\"genres\", o.\"resume\","
                + " o.\"wikidata\" FROM public.\"Oeuvre\" AS o, pg_catalog.generate_series(" + n0 + ", " + n1 + ") AS n WHERE o.\"id\" = '"
                + EssaisUnissonBase.oeuvre(1) + "'",
                "INSERT INTO public.\"etat$session\" SELECT pg_catalog.sha256(pg_catalog.convert_to('cout' || n, 'UTF8')), " + cle
                + ", pg_catalog.now(), pg_catalog.now()" + n,
                "INSERT INTO public.\"etat$compte\" SELECT 'lecture', " + cle + "::text, ARRAY[pg_catalog.now()]" + n,
                "INSERT INTO public.\"etat$appareil\" SELECT pg_catalog.encode(pg_catalog.sha256(pg_catalog.convert_to('cout' || n, 'UTF8')),"
                + " 'hex'), pg_catalog.encode(pg_catalog.sha256(pg_catalog.convert_to('adresse' || n, 'UTF8')), 'hex'), pg_catalog.now()" + n);
        // Chaque œuvre reçoit dix critiques, de dix comptes ; la première fois, l'œuvre n0 et le compte n0 en ont mille chacun.
        int taille = n1 - n0 + 1;
        String critiques = "INSERT INTO public.\"Critique\"(\"id\", \"oeuvre\", \"auteur\", \"saison\", \"note\", \"scenario\", \"interpretation\","
                + " \"image_son\", \"rythme\", \"pour\", \"contre\", \"texte\", \"divulgache\") SELECT pg_catalog.gen_random_uuid(), "
                + String.format(CLE_D_OEUVRE, "x.o") + ", " + String.format(CLE_DE_COMPTE, "x.u") + ", 0, 5, 0, 0, 0, 0, '', '',"
                + " pg_catalog.repeat('x', 400), false FROM (";
        int enPlus = 0;
        if (n0 == 1) {
            EssaisUnissonBase.sql(critiques + "SELECT 1 AS o, k AS u FROM pg_catalog.generate_series(1, 1000) AS k UNION ALL SELECT k, 1 FROM"
                    + " pg_catalog.generate_series(2, 1000) AS k) AS x");
            enPlus = 1999;
        }
        EssaisUnissonBase.sql(critiques + "SELECT o, " + n0 + " + (o + d * 7) % " + taille + " AS u FROM pg_catalog.generate_series(" + n0 + ", "
                + n1 + ") AS o, pg_catalog.generate_series(1, 11) AS d WHERE o <> 1 AND " + n0 + " + (o + d * 7) % " + taille + " <> 1 LIMIT "
                + (25_000 - enPlus) + ") AS x");
    }

    private static void statistiques() throws SQLException {
        for (String t : TABLES) {
            EssaisUnissonBase.sql("VACUUM ANALYZE public.\"" + t + "\"");
        }
    }

    /** Les requêtes que le module fait jouer, chacune avec des valeurs qui remplissent sa page, et l'écriture de chaque sorte. */
    private static List<Mesure> mesures() throws Exception {
        Map<String, String[]> pages = EssaisLectures.lignesDuManifeste(EssaisUnissonBase.module, "page");
        Map<String, String[]> filtres = EssaisLectures.lignesDuManifeste(EssaisUnissonBase.module, "filtre");
        Map<String, String[]> ecritures = EssaisLectures.lignesDuManifeste(EssaisUnissonBase.module, "ecriture");
        List<Mesure> l = new ArrayList<>();
        for (String[] t : new String[][] {{"GET /oeuvres", "Oeuvre"}, {"GET /critiques", "Critique"}, {"GET /profils", "Profil"}}) {
            String[] f = pages.get(t[1] + ".page");
            UUID milieu = UUID.fromString(EssaisUnissonBase.valeur("SELECT \"id\"::text FROM public.\"" + t[1] + "\" ORDER BY \"id\" OFFSET 1000 LIMIT 1"));
            l.add(new Mesure(t[0], "premiere page", Base.SQL_POSER_UN_FILTRE, f[5], new Object[0], PAGE));
            l.add(new Mesure(t[0], "au milieu", Base.SQL_POSER_UNE_PAGE, f[6], new Object[] {milieu}, PAGE));
        }
        UUID o = UUID.fromString(EssaisUnissonBase.oeuvre(1001));
        UUID u = UUID.fromString(compte(1));
        for (Object[] t : new Object[][] {{"GET /oeuvres/:oeuvre/critiques", o, "oeuvre"}, {"GET /moi/critiques", u, "auteur"}}) {
            String[] f = filtres.get((String) t[0]);
            UUID milieu = UUID.fromString(EssaisUnissonBase.valeur("SELECT \"id\"::text FROM public.\"Critique\" WHERE \"" + t[2] + "\" = ?::uuid"
                    + " ORDER BY \"id\" OFFSET 500 LIMIT 1", t[1].toString()));
            l.add(new Mesure((String) t[0], "premiere page", Base.SQL_POSER_UN_FILTRE, f[4], new Object[] {t[1], ZERO, t[1]}, PAGE));
            l.add(new Mesure((String) t[0], "au milieu", Base.SQL_POSER_UN_FILTRE, f[5], new Object[] {t[1], milieu, t[1]}, PAGE));
        }
        for (String r : new String[] {"GET /comptes/:compte/profil", "GET /moi/profil"}) {
            l.add(new Mesure(r, "un profil", Base.SQL_POSER_UN_FILTRE, filtres.get(r)[4], new Object[] {u, ZERO, u}, UNE));
        }
        Map<String, Object> v = new HashMap<>(Map.of("saison", 0L, "note", 5L, "scenario", 0L, "interpretation", 0L, "image_son", 0L,
                "rythme", 0L, "pour", "", "contre", "", "texte", "x".repeat(400), "divulgache", false));
        v.putAll(Map.of("id", UUID.fromString("00000000-0000-4000-8000-0000000000c1"), "oeuvre", UUID.fromString(EssaisUnissonBase.oeuvre(3)),
                "auteur", UUID.fromString(moi), "compte", UUID.fromString(moi), "pseudo", "cout neuf"));
        UUID ecrite = UUID.fromString(EssaisUnissonBase.valeur("SELECT \"id\"::text FROM public.\"Critique\" WHERE \"auteur\" = ?::uuid LIMIT 1", moi));
        for (Map.Entry<String, String[]> e : ecritures.entrySet()) {
            String[] f = e.getValue();
            Object[] valeurs = e.getKey().startsWith("DELETE ") ? new Object[] {ecrite} : EssaisLectures.valeurs(f, v);
            if (e.getKey().startsWith("PATCH ")) {
                // La clé, en tête au manifeste, est liée en dernier ; la date, en dernier au manifeste, vient de la base.
                valeurs = java.util.Arrays.copyOfRange(valeurs, 1, valeurs.length);
                valeurs[valeurs.length - 1] = ecrite;
            }
            l.add(new Mesure(e.getKey(), "une ligne", Base.SQL_POSER_UNE_PAGE, f[f.length - 1], valeurs, EssaisLectures.BLOCS_D_UNE_ECRITURE));
        }
        return l;
    }

    /** L'index, ou les index, dont ce plan se sert, et ce qui n'a rien à y faire. */
    private static String chemin(String plan) {
        TreeSet<String> l = new TreeSet<>();
        for (Matcher m = Pattern.compile("(Index (?:Only )?Scan) using \"?([^\" ]+)\"? on|(Seq Scan|Sort|Bitmap|Rows Removed)").matcher(plan); m.find();) {
            l.add(m.group(3) != null ? m.group(3) : m.group(2));
        }
        return l.isEmpty() ? "insertion" : String.join("+", l);
    }

    /** Ce que joue une requête, et la part de la planification. */
    private record Compte(long tout, long plan, String texte) {
    }

    private static Map<Mesure, Compte> compter(List<Mesure> l) throws SQLException {
        Map<Mesure, Compte> m = new LinkedHashMap<>();
        for (Mesure x : l) {
            String qui = x.route().contains("/moi/") ? compte(1) : x.cas().equals("une ligne") ? moi : "";
            // Une connexion neuve à chaque fois : ni plan, ni compte d'une autre.
            long plan;
            try (Connection c = EssaisUnissonBase.connexion(EssaisUnissonBase.WEB)) {
                c.setAutoCommit(false);
                plan = EssaisLectures.planification(c, qui, x.poser(), x.sql(), x.valeurs());
                c.rollback();
            }
            try (Connection c = EssaisUnissonBase.connexion(EssaisUnissonBase.WEB)) {
                c.setAutoCommit(false);
                EssaisLectures.Cout k = EssaisLectures.cout(c, qui, x.poser(), x.sql(), x.valeurs());
                m.put(x, new Compte(k.blocs(), plan, k.plan()));
                c.rollback();
            }
        }
        return m;
    }

    // ------------------------------------------------------------------ par HTTP

    private interface Requete {
        EssaisBadgeHttp.Reponse envoyer() throws Exception;
    }

    /** Les blocs des tables, et ceux de toute la base (le catalogue aussi), publiés jusqu'ici ; les parcours de table. */
    private static long[] publies() throws SQLException {
        String[] v = EssaisUnissonBase.valeur("SELECT pg_catalog.sum(COALESCE(i.heap_blks_read + i.heap_blks_hit, 0) + COALESCE(i.idx_blks_read +"
                + " i.idx_blks_hit, 0) + COALESCE(i.toast_blks_read + i.toast_blks_hit, 0) + COALESCE(i.tidx_blks_read + i.tidx_blks_hit, 0))"
                + " || ' ' || (SELECT blks_read + blks_hit FROM pg_catalog.pg_stat_database WHERE datname = pg_catalog.current_database())"
                + " || ' ' || (SELECT pg_catalog.sum(seq_scan) FROM pg_catalog.pg_stat_user_tables WHERE relname <> 'etat$cle')"
                + " FROM pg_catalog.pg_statio_user_tables AS i").split(" ");
        return new long[] {Long.parseLong(v[0]), Long.parseLong(v[1]), Long.parseLong(v[2])};
    }

    /**
     * Ce qu'une requête HTTP entière lit : la plus petite de deux mesures, après une première qui n'est pas comptée. La base
     * publie les comptes d'une session à la fin d'une transaction, une fois par seconde au plus : d'où les attentes.
     */
    private static long[] parHttp(int code, Requete r) throws Exception {
        long[] moins = {Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE};
        for (int k = 0; k < 3; k++) {
            Thread.sleep(1100);
            EssaisUnissonBase.valeur("SELECT 1::text");
            long[] avant = publies();
            if (r != null) {
                EssaisBadgeHttp.Reponse x = r.envoyer();
                if (x != null && x.code() != code) {
                    throw new IllegalStateException("une mesure par HTTP rend " + x.dire());
                }
            }
            Thread.sleep(250);
            long[] apres = publies();
            for (int j = 0; k > 0 && j < 3; j++) {
                moins[j] = Math.min(moins[j], apres[j] - avant[j]);
            }
        }
        return moins;
    }

    private static final class Http {
        final Map<String, long[]> vus = new LinkedHashMap<>();
        final StringBuilder faux = new StringBuilder();
        long repos;

        final boolean parcoursAdmis;

        Http(boolean parcoursAdmis) {
            this.parcoursAdmis = parcoursAdmis;
        }

        void mesurer(String route, int borne, Requete r) throws Exception {
            long[] v = parHttp(200, r);
            v[1] -= repos;
            vus.put(route, v);
            if (v[0] <= 0 || v[0] > borne || v[2] != 0 && !parcoursAdmis) {
                faux.append(route).append(" : ").append(v[0]).append(" blocs, au plus ").append(borne).append(", parcours ").append(v[2]).append(" ; ");
            }
        }
    }

    private static Http requetesEntieres(EssaisBadgeHttp.Qui c) throws Exception {
        Http h = new Http(false);
        h.repos = parHttp(0, null)[1];
        String o = "/oeuvres/" + EssaisUnissonBase.oeuvre(1001) + "/critiques";
        h.mesurer("GET /oeuvres", PAGE + PLANIFICATION, () -> EssaisUnissonBase.lire("/oeuvres"));
        h.mesurer("GET /critiques", PAGE + PLANIFICATION, () -> EssaisUnissonBase.lire("/critiques"));
        h.mesurer("GET /profils", PAGE + PLANIFICATION, () -> EssaisUnissonBase.lire("/profils"));
        h.mesurer("GET /oeuvres/:oeuvre/critiques", PAGE + PLANIFICATION, () -> EssaisUnissonBase.lire(o));
        h.mesurer("GET /comptes/:compte/profil", UNE + PLANIFICATION, () -> EssaisUnissonBase.lire("/comptes/" + compte(1) + "/profil"));
        h.mesurer("GET /moi/profil", UNE + PLANIFICATION + SESSION, () -> EssaisUnissonBase.lire("/moi/profil", EssaisUnissonBase.MEME, c.cookie()));
        h.mesurer("GET /moi/critiques", PAGE + PLANIFICATION + SESSION, () -> EssaisUnissonBase.lire("/moi/critiques", EssaisUnissonBase.MEME, c.cookie()));
        List<String> ecrites = new ArrayList<>();
        int[] k = {0};
        int ecriture = EssaisLectures.BLOCS_D_UNE_ECRITURE + SESSION;
        h.mesurer("POST /critiques", ecriture, () -> {
            EssaisBadgeHttp.Reponse r = EssaisUnissonBase.poster("/critiques", c, EssaisUnissonBase.critique(11 + k[0]++, 6, ""));
            ecrites.add(r.texte().replace("\"", ""));
            return r;
        });
        h.mesurer("PATCH /critiques/:id", ecriture, () -> modifier(ecrites.get(0), c));
        h.mesurer("DELETE /critiques/:id", ecriture, () -> EssaisBadgeHttp.supprime(EssaisUnissonBase.p, "/critiques/" + ecrites.remove(0), c));
        // Un profil par compte : celui d'avant est retiré par l'administration, avant l'attente et la première lecture des comptes.
        long[] moins = {Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE};
        for (int j = 0; j < 2; j++) {
            EssaisUnissonBase.sql("DELETE FROM public.\"Profil\" WHERE \"compte\" = '" + moi + "'");
            Thread.sleep(1100);
            EssaisUnissonBase.valeur("SELECT 1::text");
            long[] avant = publies();
            int code = EssaisUnissonBase.poster("/profils", c, "{\"pseudo\":\"cout par http\"}").code();
            Thread.sleep(250);
            long[] apres = publies();
            for (int i = 0; i < 3; i++) {
                moins[i] = Math.min(moins[i], code == 200 ? apres[i] - avant[i] : Long.MAX_VALUE);
            }
        }
        moins[1] -= h.repos;
        h.vus.put("POST /profils", moins);
        if (moins[0] <= 0 || moins[0] > ecriture || moins[2] != 0) {
            h.faux.append("POST /profils : ").append(moins[0]).append(" blocs ; ");
        }
        // Les routes de l'hôte lui-même : la session, la connexion, l'inscription.
        h.mesurer("GET /badge", SESSION, () -> EssaisUnissonBase.lire("/badge", EssaisUnissonBase.MEME, c.cookie()));
        List<EssaisBadgeHttp.Qui> ouvertes = new ArrayList<>();
        String[] adresses = {EssaisUnissonBase.A, EssaisUnissonBase.B, C};
        h.mesurer("POST /badge/login", ecriture, () -> {
            byte[] corps = EssaisBadgeHttp.corpsDe(adresses[ouvertes.size() % 3], EssaisBadgeHttp.MDP);
            EssaisBadgeHttp.Reponse r = EssaisBadgeHttp.envoyer(EssaisUnissonBase.p, EssaisBadgeHttp.connexion(EssaisUnissonBase.p, corps));
            ouvertes.add(EssaisBadgeHttp.quiDe(r, "CT02"));
            return r;
        });
        h.mesurer("POST /badge/logout", SESSION, () -> {
            EssaisBadgeHttp.Qui q = ouvertes.remove(0);
            return EssaisBadgeHttp.envoyer(EssaisUnissonBase.p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(EssaisUnissonBase.p, "POST", "/badge/logout",
                    EssaisBadgeHttp.origine(EssaisUnissonBase.p), q.cookie(), q.contre())));
        });
        int[] n = {0};
        h.mesurer("POST /badge/signup", ecriture, () -> EssaisUnissonBase.inscrire("cout-neuf" + n[0]++ + "@essai.fr"));
        return h;
    }

    // ------------------------------------------------------------------ les essais

    private static final String[] TABLES = {"User", "Profil", "Oeuvre", "Critique", "etat$session", "etat$compte", "etat$appareil"};

    private static EssaisBadgeHttp.Reponse modifier(String cle, EssaisBadgeHttp.Qui c) throws Exception {
        String corps = EssaisUnissonBase.critique(20, 7, "").replaceFirst("\"oeuvre\":\"[^\"]*\",", "");
        return EssaisBadgeHttp.modifie(EssaisUnissonBase.p, "/critiques/" + cle, corps, EssaisBadgeHttp.origine(EssaisUnissonBase.p), c.cookie(),
                c.contre());
    }

    /** La recherche du compte de Chloe, comme une connexion la fait ; aucune réponse HTTP a rendre. */
    private static EssaisBadgeHttp.Reponse chercher(java.lang.reflect.Method cherche) throws Exception {
        if (cherche.invoke(EssaisUnissonBase.principal, C) == null) {
            throw new IllegalStateException("le compte de l'essai n'est pas trouve");
        }
        return null;
    }

    /**
     * CT03 : le serveur sert des tables presque vides, assez pour garder ses plans ; puis elles grandissent, et rien ne le dit à la
     * base (sur un site, quelques secondes à une minute : le temps que l'ANALYZE automatique passe). Aucun plan gardé ne lit
     * alors une grande table entière : ni une page, ni une clé étrangère, ni la session. Seuls les blocs comptent ici : un plan
     * neuf peut encore parcourir une table de vingt blocs, parce que c'est le moins cher.
     */
    private static void soudain(EssaisBadgeHttp.Qui c) throws Exception {
        for (String t : TABLES) {
            EssaisUnissonBase.sql("ALTER TABLE public.\"" + t + "\" SET (autovacuum_enabled = off)", "ANALYZE public.\"" + t + "\"");
        }
        String milieu = "?apres=" + EssaisUnissonBase.oeuvre(3);
        String[] lues = {"/oeuvres", "/critiques", "/profils", "/oeuvres" + milieu, "/critiques" + milieu, "/profils" + milieu,
            "/oeuvres/" + EssaisUnissonBase.oeuvre(1) + "/critiques", "/comptes/" + moi + "/profil"};
        for (int k = 0; k < 12 * lues.length; k++) {
            EssaisUnissonBase.lire(lues[k % lues.length]);
        }
        // Le quota de l'heure de ce compte : ces écritures d'échauffement ne sont pas le sujet.
        EssaisUnissonBase.sql("DELETE FROM public.\"etat$compte\" WHERE \"cle\" = '" + moi + "'");
        java.lang.reflect.Method cherche = Hote.class.getDeclaredMethod("chercherLeCompte", String.class);
        cherche.setAccessible(true);
        // Le pilote prépare une requête a son cinquième passage, et la base ne garde un plan qu'après cinq de plus.
        for (int k = 0; k < 14; k++) {
            chercher(cherche);
            EssaisUnissonBase.lire("/badge", EssaisUnissonBase.MEME, c.cookie());
            String id = EssaisUnissonBase.poster("/critiques", c, EssaisUnissonBase.critique(20, 6, "")).texte().replace("\"", "");
            if (modifier(id, c).code() != 200) {
                throw new IllegalStateException("une modification de CT03 n'est pas faite");
            }
            EssaisBadgeHttp.supprime(EssaisUnissonBase.p, "/critiques/" + id, c);
        }
        // Le quota de l'heure de ce compte : ces écritures d'échauffement ne sont pas le sujet.
        EssaisUnissonBase.sql("DELETE FROM public.\"etat$compte\" WHERE \"cle\" = '" + moi + "'");
        remplir(1, 2500);
        Http h = new Http(true);
        for (String x : lues) {
            h.mesurer("GET " + x, PAGE + PLANIFICATION, () -> EssaisUnissonBase.lire(x));
        }
        h.mesurer("GET /badge", SESSION, () -> EssaisUnissonBase.lire("/badge", EssaisUnissonBase.MEME, c.cookie()));
        int[] k = {5};
        int ecriture = EssaisLectures.BLOCS_D_UNE_ECRITURE + SESSION;
        List<String> ecrites = new ArrayList<>();
        h.mesurer("POST /critiques", ecriture, () -> {
            EssaisBadgeHttp.Reponse r = EssaisUnissonBase.poster("/critiques", c, EssaisUnissonBase.critique(k[0]++, 6, ""));
            ecrites.add(r.texte().replace("\"", ""));
            return r;
        });
        h.mesurer("PATCH /critiques/:id", ecriture, () -> modifier(ecrites.get(0), c));
        h.mesurer("DELETE /critiques/:id", ecriture, () -> EssaisBadgeHttp.supprime(EssaisUnissonBase.p, "/critiques/" + ecrites.remove(0), c));
        // La recherche de l'adresse à la connexion, seule : par HTTP, la limite des essais en admet moins que n'en demande un plan garde.
        // Sans PLANIFICATION : cette requête n'a pas de paramètre, la base n'en refait pas le plan.
        h.mesurer("recherche d'une adresse", UNE, () -> chercher(cherche));
        StringBuilder dits = new StringBuilder();
        h.vus.forEach((r, v) -> dits.append(" ; ").append(r).append(" : ").append(v[0]));
        EssaisUnissonBase.ligne(h.faux.length() == 0, "CT03", "un serveur qui servait des tables presque vides ; 25 000 critiques, 2 500 comptes,"
                + " oeuvres et sessions d'un coup, sans statistiques : blocs lus" + dits + (h.faux.length() == 0 ? "" : " (FAUX : " + h.faux + ")"));
        for (String t : TABLES) {
            EssaisUnissonBase.sql("ALTER TABLE public.\"" + t + "\" RESET (autovacuum_enabled)");
        }
    }

    static void jouer() throws Exception {
        moi = EssaisBadgeHttp.identite(EssaisUnissonBase.adm, C);
        EssaisBadgeHttp.Qui c = EssaisBadgeHttp.session(EssaisUnissonBase.p, C, "CT");
        try {
            soudain(c);
            statistiques();
            EssaisUnissonBase.sql(critiqueDeMoi());
            Map<Mesure, Compte> avant = compter(mesures());
            remplir(2501, 5000);
            statistiques();
            Map<Mesure, Compte> apres = compter(mesures());
            List<Compte> aMoitie = new ArrayList<>(avant.values());
            StringBuilder dits = new StringBuilder();
            StringBuilder faux = new StringBuilder();
            TreeSet<String> mesurees = new TreeSet<>();
            int k = 0;
            for (Map.Entry<Mesure, Compte> e : apres.entrySet()) {
                Mesure m = e.getKey();
                long a = aMoitie.get(k++).tout();
                long b = e.getValue().tout();
                String chemin = chemin(e.getValue().texte());
                dits.append("\n        ").append(m.route()).append(" | ").append(m.cas()).append(" | ").append(a).append(" | ").append(b)
                        .append(" | dont plan ").append(e.getValue().plan()).append(" | ").append(chemin);
                mesurees.add(m.route());
                if (a <= 0 || b <= 0 || b - e.getValue().plan() > m.borne() || e.getValue().plan() > PLANIFICATION || b - a > CROISSANCE || chemin.matches(".*(Seq Scan|Sort|Bitmap|Rows Removed).*")) {
                    faux.append(m.route()).append(' ').append(m.cas()).append(" (au plus ").append(m.borne()).append(") : ").append(e.getValue().texte());
                }
            }
            String n = EssaisUnissonBase.valeur("SELECT pg_catalog.count(*)::text FROM public.\"Critique\"");
            EssaisUnissonBase.ligne(faux.length() == 0 && Integer.parseInt(n) >= 50_000, "CT01", "blocs lus par chaque requete du module, 25 000 critiques |"
                    + " 50 000 (" + n + ") : " + dits.toString().replace("\n       ", " ;") + (faux.length() == 0 ? "" : " (FAUX : " + faux + ")"));

            Http h = requetesEntieres(c);
            StringBuilder tout = new StringBuilder();
            h.vus.forEach((r, v) -> tout.append(" ; ").append(r).append(" | ").append(v[0]).append(" | ").append(v[1]));
            TreeSet<String> sans = new TreeSet<>(EssaisLectures.lignesDuManifeste(EssaisUnissonBase.module, "route").keySet());
            TreeSet<String> sansHttp = new TreeSet<>(sans);
            sans.removeAll(mesurees);
            sansHttp.removeAll(h.vus.keySet());
            EssaisUnissonBase.ligne(h.faux.length() == 0 && sans.isEmpty() && sansHttp.isEmpty(), "CT02", "la requete HTTP entiere, " + n
                    + " critiques, 5 000 sessions : blocs des tables | catalogue compris (indicatif)" + tout + " ; aucun parcours de table ; routes du"
                    + " module sans mesure : " + sans + sansHttp + (h.faux.length() == 0 ? "" : " (FAUX : " + h.faux + ")"));
            pages();
            curseurs(c);
        } finally {
            retirer();
        }
    }

    /** Une critique de Chloé, pour que la suppression mesurée ait une ligne. */
    private static String critiqueDeMoi() {
        return "INSERT INTO public.\"Critique\"(\"id\", \"oeuvre\", \"auteur\", \"saison\", \"note\", \"scenario\", \"interpretation\", \"image_son\","
                + " \"rythme\", \"pour\", \"contre\", \"texte\", \"divulgache\") VALUES (pg_catalog.gen_random_uuid(), '" + EssaisUnissonBase.oeuvre(4)
                + "', '" + moi + "', 0, 5, 0, 0, 0, 0, '', '', pg_catalog.repeat('x', 400), false)";
    }

    /** CT04 : trente critiques au plus long, 5 000 caractères de quatre octets tirés au hasard : la page se coupe, et reste bornée. */
    private static void pages() throws Exception {
        EssaisUnissonBase.sql(EssaisUnissonBase.uneOeuvre(900_001), "INSERT INTO public.\"Critique\"(\"id\", \"oeuvre\", \"auteur\", \"saison\", \"note\","
                + " \"scenario\", \"interpretation\", \"image_son\", \"rythme\", \"pour\", \"contre\", \"texte\", \"divulgache\") SELECT"
                + " pg_catalog.gen_random_uuid(), '" + LOURDE + "', " + String.format(CLE_DE_COMPTE, "n") + ", 0, 5, 0, 0, 0, 0, '', '',"
                + " (SELECT pg_catalog.string_agg(pg_catalog.chr(65536 + (pg_catalog.random() * 900000)::int), '') FROM"
                + " pg_catalog.generate_series(1, 5000) AS k WHERE n > 0), false FROM pg_catalog.generate_series(1, 30) AS n");
        String cible = "/oeuvres/" + LOURDE + "/critiques";
        long blocs = parHttp(200, () -> EssaisUnissonBase.lire(cible))[0];
        List<String> lues = new ArrayList<>();
        int octets = 0;
        int lignes = 0;
        int pages = 0;
        for (String apres = ""; apres != null && pages < 40; pages++) {
            EssaisBadgeHttp.Reponse r = EssaisUnissonBase.lire(cible + apres);
            List<String> cles = EssaisUnissonBase.cles(r);
            octets = Math.max(octets, r.corps().length);
            lignes = Math.max(lignes, cles.size());
            lues.addAll(cles);
            Matcher m = Pattern.compile("\"suite\":\"([0-9a-f-]{36})\"\\}$").matcher(r.texte());
            apres = m.find() ? "?apres=" + m.group(1) : null;
        }
        String attendues = EssaisUnissonBase.valeur("SELECT pg_catalog.string_agg(\"id\"::text, ' ' ORDER BY \"id\") FROM public.\"Critique\" WHERE"
                + " \"oeuvre\" = ?::uuid", LOURDE);
        int plafond = Hote.OCTETS_DES_TEXTES_D_UNE_PAGE + 20 * 1024;
        EssaisUnissonBase.ligne(String.join(" ", lues).equals(attendues) && octets <= plafond && lignes <= Hote.LIGNES_PAR_PAGE && blocs > 0
                && blocs <= PAGE_LOURDE, "CT04", "trente critiques de 20 000 octets : " + pages + " pages, " + lignes + " lignes et " + octets
                + " octets au plus (plafond " + plafond + "), aucune critique perdue ; " + blocs + " blocs par page, au plus " + PAGE_LOURDE);
    }

    /**
     * CT05 : sur chacune des sept lectures, une taille, un décalage, un tri, deux curseurs, un curseur qui n'est pas un uuid en
     * minuscules : refusés, aucune ligne. Un curseur bien écrit mais inventé (les extrêmes, la clé d'une autre table) ne fait que
     * situer la page : 200, vingt lignes au plus, strictement après lui.
     */
    private static void curseurs(EssaisBadgeHttp.Qui c) throws Exception {
        String u = "01234567-89ab-cdef-0123-456789abcdef";
        String[] refus = {"?apres=", "?apres=x", "?apres=" + u.toUpperCase(java.util.Locale.ROOT), "?apres=" + u.replace("-", ""), "?apres=" + u + "0",
            "?apres=" + u + "%20", "?apres=%27%20OR%201=1%20--", "?apres={" + u + "}", "?apres=" + u + "&apres=" + u, "?apres=" + u + "&taille=100000",
            "?taille=100000", "?limit=100000", "?offset=0", "?tri=note", "?APRES=" + u, "?apres=-1", "?apres=" + "0".repeat(5000)};
        String[] forges = {ZERO.toString(), "ffffffff-ffff-ffff-ffff-ffffffffffff", "7fffffff-ffff-ffff-ffff-ffffffffffff",
            "80000000-0000-0000-0000-000000000000", moi, compte(1), EssaisUnissonBase.oeuvre(1001)};
        String[] cibles = {"/oeuvres", "/critiques", "/profils", "/oeuvres/" + EssaisUnissonBase.oeuvre(1001) + "/critiques", "/comptes/" + compte(1)
            + "/profil", "/moi/profil", "/moi/critiques"};
        List<String> faux = new ArrayList<>();
        int servies = 0;
        for (String x : cibles) {
            String[] entetes = x.startsWith("/moi/") ? new String[] {EssaisUnissonBase.MEME, c.cookie()} : new String[0];
            for (String r : refus) {
                EssaisBadgeHttp.Reponse y = EssaisUnissonBase.lire(x + r, entetes);
                if (y.code() != 400 || y.texte().contains("lignes")) {
                    faux.add(x + r.substring(0, Math.min(40, r.length())) + " : " + y.code());
                }
            }
            for (String f : forges) {
                EssaisBadgeHttp.Reponse y = EssaisUnissonBase.lire(x + "?apres=" + f, entetes);
                List<String> cles = EssaisUnissonBase.cles(y);
                servies += cles.size();
                // L'ordre d'un uuid de PostgreSQL est celui de son texte en minuscules.
                if (y.code() != 200 || cles.size() > Hote.LIGNES_PAR_PAGE || cles.stream().anyMatch(z -> z.compareTo(f) <= 0)) {
                    faux.add(x + " apres " + f + " : " + y.code() + ", " + cles.size() + " lignes");
                }
            }
        }
        EssaisUnissonBase.ligne(faux.isEmpty() && servies > 100, "CT05", cibles.length + " lectures, " + refus.length + " requetes a taille, a tri ou a"
                + " curseur mal ecrit : 400, aucune ligne ; " + forges.length + " curseurs inventes : une page ordinaire, " + Hote.LIGNES_PAR_PAGE
                + " lignes au plus, apres eux ; faux : " + faux);
    }

    /** Tout ce que ces essais ont posé : les essais d'après comptent les critiques et les comptes. */
    private static void retirer() throws SQLException {
        String masse = "(SELECT \"id\" FROM public.\"User\" WHERE \"email\" LIKE 'cout%')";
        EssaisUnissonBase.sql("DELETE FROM public.\"Critique\" WHERE \"auteur\" IN " + masse + " OR \"auteur\" = '" + moi + "'",
                "DELETE FROM public.\"Profil\" WHERE \"compte\" IN " + masse + " OR \"compte\" = '" + moi + "'",
                "DELETE FROM public.\"User\" WHERE \"email\" LIKE 'cout%'",
                "DELETE FROM public.\"Oeuvre\" WHERE \"id\" > '" + EssaisUnissonBase.oeuvre(25) + "'",
                "DELETE FROM public.\"etat$session\" WHERE \"identite\"::text LIKE 'eeeeeeee-%'",
                "DELETE FROM public.\"etat$compte\" WHERE \"cle\" LIKE 'eeeeeeee-%'",
                "DELETE FROM public.\"etat$appareil\" WHERE \"empreinte\" IN (SELECT pg_catalog.encode(pg_catalog.sha256(pg_catalog.convert_to("
                + "'cout' || n, 'UTF8')), 'hex') FROM pg_catalog.generate_series(1, 5000) AS n)");
        for (String t : TABLES) {
            EssaisUnissonBase.sql("ALTER TABLE public.\"" + t + "\" RESET (autovacuum_enabled)");
        }
        statistiques();
    }
}
