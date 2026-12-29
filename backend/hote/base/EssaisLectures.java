import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Joué par EssaisBadgeHttp, dont ces lignes complètent le bilan, sur la base dv_badge, avec
 * exemples\base\notes-badge.lg compilé AVEC --http (le schéma est le même). L'oracle est PostgreSQL lui-même : la
 * connexion d'administration, hors des règles, écrit le JSON attendu de chaque ligne et refait la règle de lecture
 * de Note à la main (ligneAttendue, VISIBLE). LP01 à LP04 : la liste, la règle, le curseur forgé ; LP05 à LP09 :
 * les refus ; LP10 : la règle à chaque page ; LP11 et LP12 : deux serveurs, dont une JVM fille, sur une base ;
 * LP13 à LP15, LP17 : le coût d'une page sur 20 000 lignes, visibles puis cachées, et les partages en double ;
 * LP19 à LP21 : un client qui ne lit pas sa page. (LP16, le texte des deux requêtes, répétait PG09 : retirée.)
 */
final class EssaisLectures {

    private EssaisLectures() {
    }

    private static final String GROUPE = "lectures";
    private static final String H = "http-h@essai.fr";
    private static final String I = "http-i@essai.fr";
    private static final String J = "http-j@essai.fr";
    private static final String MEME = "Sec-Fetch-Site: same-origin";
    /** Une page : ses lignes telles quelles, puis sa suite. */
    private static final Pattern PAGE = Pattern.compile("\\{\"lignes\":\\[(.*)\\],\"suite\":(null|\"([0-9a-f-]{36})\")\\}",
            Pattern.DOTALL);
    /** La règle de lecture de Note, écrite à la main pour l'administration : publique, à moi, ou partagée avec moi. */
    private static final String VISIBLE = " FROM \"public\".\"Note\" AS n WHERE (n.\"public\" OR n.\"author\" = ?::uuid OR EXISTS"
            + " (SELECT FROM \"public\".\"Share\" AS s WHERE s.\"note\" = n.\"id\" AND s.\"with\" = ?::uuid))";
    private static final String LIGNE = "'{\"id\":\"' || n.\"id\" || '\",\"author\":\"' || n.\"author\" || '\",\"title\":' ||"
            + " pg_catalog.to_json(n.\"title\"::text) || ',\"body\":' || pg_catalog.to_json(n.\"body\"::text) || ',\"public\":' ||"
            + " n.\"public\"::text || '}'";

    private static Path module;
    private static String regles;
    private static int port;

    private static void ligne(boolean ok, String id, String texte) {
        EssaisBadgeHttp.ligne(ok, id, GROUPE, texte);
    }

    static void jouer(Connection adm, Path leModule, String lesRegles, int leport) throws Exception {
        module = leModule;
        regles = lesRegles;
        port = leport;
        String[] moi = new String[3];
        Hote h = hote(true);
        try {
            for (String a : new String[] {H, I, J}) {
                EssaisBadgeHttp.SECRETS.add(a);
                if (!h.creerUnCompte(EssaisBadgeHttp.b(a), EssaisBadgeHttp.b(EssaisBadgeHttp.MDP)).genre().equals("cree")) {
                    throw new IllegalStateException("un compte d'essai n'est pas cree");
                }
            }
            moi = new String[] {EssaisBadgeHttp.identite(adm, H), EssaisBadgeHttp.identite(adm, I), EssaisBadgeHttp.identite(adm, J)};
            // 105 notes publiques de I (le constat C06 : plus de 100 coupaient la liste), 30 privées de H, 40 privées de I.
            remplir(adm, moi[1], 105, true, "lp \"publique\" \\ \u00e9 \ud83d\ude00 ");
            remplir(adm, moi[0], 30, false, "lp-prive-de-h ");
            remplir(adm, moi[1], 40, false, "lp-prive-de-i ");
            liste(adm, h, moi);
            refus(adm, h, moi);
            aChaquePage(adm, h, moi);
            // Neuf connexions par serveur : celui-ci rend les siennes avant les quatre de LP11 et LP12.
            h.fermerLaBase();
            deuxServeurs(adm, h, moi);
            lecteursMuets(adm, moi);
            cout(adm, h, moi);
        } finally {
            if (moi[2] != null) {
                EssaisBadgeHttp.executer(adm, "DELETE FROM \"public\".\"Share\" WHERE \"with\" IN ('" + String.join("', '", moi)
                        + "') OR \"owner\" IN ('" + String.join("', '", moi) + "') OR \"note\" IN (SELECT \"id\" FROM"
                        + " \"public\".\"Note\" WHERE \"author\" = '" + moi[1] + "')", "DELETE FROM \"public\".\"Note\" WHERE \"author\" IN ('"
                        + String.join("', '", moi) + "')");
            }
        }
    }

    private static Hote hote(boolean controle) throws Exception {
        return hote(controle, true);
    }

    private static Hote hote(boolean controle, boolean plusieurs) throws Exception {
        Hote h = Hote.chargerPourLeBanc(module, new Hote.Options(5000, null, Hote.sha256(Files.readAllBytes(module.resolve(
                "manifeste.txt")))));
        EssaisBadgeHttp.HOTES.add(h);
        h.ouvrirLaBase(EssaisBadgeHttp.conf(EssaisBadgeHttp.HWEB));
        // Comme la ligne de commande : presque tous ces essais font servir la même base à plusieurs hôtes.
        h.reserverLaBase(plusieurs);
        if (controle) {
            h.controlerLesRegles(regles);
        }
        h.ouvrirLeBadge(EssaisBadgeHttp.conf(EssaisBadgeHttp.HCLE));
        return h;
    }

    private static void remplir(Connection adm, String auteur, int n, boolean publiques, String titre) throws SQLException {
        try (PreparedStatement p = adm.prepareStatement("INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\","
                + " \"public\") SELECT pg_catalog.gen_random_uuid(), ?::uuid, ? || k, 'corps ' || k, ? FROM"
                + " pg_catalog.generate_series(1, ?) AS k")) {
            p.setString(1, auteur);
            p.setString(2, titre);
            p.setBoolean(3, publiques);
            p.setInt(4, n);
            p.executeUpdate();
        }
    }

    /** Les lignes que l'utilisateur doit voir, chacune en JSON, dans l'ordre de la clé, après `apres` ("" : toutes). */
    private static List<String> attendues(Connection adm, String moi, String apres) throws SQLException {
        List<String> l = new ArrayList<>();
        try (PreparedStatement p = adm.prepareStatement("SELECT " + LIGNE + VISIBLE + (apres.isEmpty() ? "" : " AND n.\"id\" > '"
                + UUID.fromString(apres) + "'") + " ORDER BY n.\"id\"")) {
            p.setString(1, moi);
            p.setString(2, moi);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    l.add(r.getString(1));
                }
            }
        }
        return l;
    }

    private static EssaisBadgeHttp.Reponse get(int p, String cible, EssaisBadgeHttp.Qui qui) throws Exception {
        return EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "GET", cible, MEME, qui.cookie())));
    }

    private static EssaisBadgeHttp.Reponse page(int p, EssaisBadgeHttp.Qui qui, String apres) throws Exception {
        return get(p, "/notes" + (apres.isEmpty() ? "" : "?apres=" + apres), qui);
    }

    /** Une page lue : ses lignes jointes telles quelles, et sa suite (null à la fin) ; lève si elle n'est pas une page. */
    private record Lue(String lignes, String suite) {
    }

    private static Lue lue(EssaisBadgeHttp.Reponse r) {
        Matcher m = PAGE.matcher(r.texte());
        if (r.code() != 200 || !m.matches() || !"application/json; charset=utf-8".equals(r.entete("content-type"))
                || !"no-store".equals(r.entete("cache-control"))) {
            throw new IllegalStateException("pas une page : " + r.dire());
        }
        return new Lue(m.group(1), m.group(3));
    }

    /** Ce que la page qui suit `apres` doit être, octet pour octet. */
    private static String attendue(Connection adm, String moi, String apres) throws SQLException {
        List<String> tout = attendues(adm, moi, apres);
        List<String> l = tout.subList(0, Math.min(20, tout.size()));
        return "{\"lignes\":[" + String.join(",", l) + "],\"suite\":" + (tout.size() > 20 ? "\"" + l.get(19).substring(7, 43)
                + "\"" : "null") + "}";
    }

    private static Serveur serveur(Hote h, ByteArrayOutputStream journal) throws Exception {
        return EssaisBadgeHttp.demarrer(h, journal, false);
    }

    // ------------------------------------------------------------------ la liste, la règle, le curseur

    private static void liste(Connection adm, Hote h, String[] moi) throws Exception {
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        int p = serveur(h, j).port();
        EssaisBadgeHttp.Qui qh = EssaisBadgeHttp.session(p, H, "LP01");
        EssaisBadgeHttp.Qui qi = EssaisBadgeHttp.session(p, I, "LP01");
        // Une note privée de I partagée avec H : visible de H par la règle ajoutée à Note (extend).
        String partagee = EssaisBadgeHttp.valeur(adm, "SELECT \"id\"::text FROM \"public\".\"Note\" WHERE \"author\" = ?::uuid AND NOT"
                + " \"public\" ORDER BY \"id\" LIMIT 1", moi[1]);
        EssaisBadgeHttp.executer(adm, "INSERT INTO \"public\".\"Share\"(\"id\", \"note\", \"owner\", \"with\") VALUES"
                + " (pg_catalog.gen_random_uuid(), '" + partagee + "', '" + moi[1] + "', '" + moi[0] + "')");
        List<String> dits = new ArrayList<>();
        boolean ok = true;
        String[] recues = new String[2];
        EssaisBadgeHttp.Qui[] qui = {qh, qi};
        for (int u = 0; u < 2; u++) {
            List<String> attendues = attendues(adm, moi[u], "");
            StringBuilder vues = new StringBuilder();
            String apres = "";
            int pages = 0;
            boolean exactes = true;
            while (apres != null) {
                EssaisBadgeHttp.Reponse r = page(p, qui[u], apres);
                exactes &= r.texte().equals(attendue(adm, moi[u], apres));
                Lue l = lue(r);
                vues.append(vues.length() == 0 || l.lignes().isEmpty() ? "" : ",").append(l.lignes());
                apres = l.suite();
                pages++;
            }
            boolean pareil = exactes && vues.toString().equals(String.join(",", attendues)) && attendues.size() > 100;
            ok &= pareil;
            recues[u] = vues.toString();
            dits.add((u == 0 ? "H " : "I ") + attendues.size() + " lignes en " + pages + " pages : " + (pareil ? "exactes" : "FAUSSES"));
        }
        ligne(ok, "LP01", "plus de 100 lignes visibles (le constat C06), listes entieres de deux utilisateurs, chaque page comparee octet"
                + " pour octet au JSON que PostgreSQL ecrit sous la regle refaite a la main : " + dits);
        String t = recues[0] + recues[1];
        String empreinte = EssaisBadgeHttp.valeur(adm, "SELECT \"password\" FROM \"public\".\"User\" WHERE \"id\" = ?::uuid", moi[0]);
        List<String> interdits = new ArrayList<>();
        for (String x : new String[] {"password", "email", "@essai.fr", "owner", "\"with\"", empreinte, empreinte.substring(0, 12)}) {
            if (t.contains(x)) {
                interdits.add(x);
            }
        }
        // Sur ce que le serveur a rendu, et non sur l'oracle.
        boolean cloison = recues[0].contains("{\"id\":\"" + partagee + "\"") && recues[0].split("lp-prive-de-i", -1).length == 2
                && recues[0].contains("lp-prive-de-h") && !recues[1].contains("lp-prive-de-h");
        ligne(interdits.isEmpty() && cloison && !t.isEmpty(), "LP02", "aucune page ne porte une adresse, un mot de passe, son empreinte,"
                + " ni un champ d'une autre table : " + interdits + " ; dans les pages recues, des notes privees de I, H ne voit que la partagee, et I aucune de"
                + " H : " + cloison);
        curseurs(adm, p, qh, qi, moi, j);
    }

    /** LP03 : un curseur forgé ; LP04 : celui d'un autre ; LP05 : le journal. */
    private static void curseurs(Connection adm, int p, EssaisBadgeHttp.Qui qh, EssaisBadgeHttp.Qui qi, String[] moi,
            ByteArrayOutputStream j) throws Exception {
        String cachee = EssaisBadgeHttp.valeur(adm, "SELECT n.\"id\"::text FROM \"public\".\"Note\" AS n WHERE n.\"author\" = ?::uuid AND"
                + " NOT n.\"public\" AND NOT EXISTS (SELECT FROM \"public\".\"Share\" AS s WHERE s.\"note\" = n.\"id\") ORDER BY n.\"id\""
                + " LIMIT 1 OFFSET 5", moi[1]);
        UUID c = UUID.fromString(cachee);
        String voisine = new UUID(c.getMostSignificantBits(), c.getLeastSignificantBits() ^ 1).toString();
        List<String> faux = new ArrayList<>();
        String[] forges = {cachee, voisine, "00000000-0000-0000-0000-000000000000", "ffffffff-ffff-ffff-ffff-ffffffffffff",
            "7fffffff-ffff-ffff-ffff-ffffffffffff", "80000000-0000-0000-0000-000000000000", moi[0], moi[1]};
        for (String f : forges) {
            EssaisBadgeHttp.Reponse r = page(p, qh, f);
            if (r.code() != 200 || !r.texte().equals(attendue(adm, moi[0], f)) || r.texte().contains(cachee)) {
                faux.add(f + " : " + r.dire());
            }
        }
        boolean muet = page(p, qh, cachee).texte().equals(page(p, qh, voisine).texte());
        ligne(faux.isEmpty() && muet, "LP03", forges.length + " curseurs forges par H (la cle d'une note cachee, une cle qui n'existe pas,"
                + " les extremes, des cles de comptes) : chaque page est exactement ce que la regle lui montre apres cette cle ; faux : "
                + faux + " ; une cle cachee et une cle absente rendent la meme page : " + muet);
        String suite = lue(page(p, qh, "")).suite();
        String deH = page(p, qh, suite).texte();
        String deI = page(p, qi, suite).texte();
        ligne(deH.equals(attendue(adm, moi[0], suite)) && deI.equals(attendue(adm, moi[1], suite)) && !deH.equals(deI), "LP04",
                "le curseur rendu a H, presente par I : la page de I sous la regle de I, et non celle de H");
        String journal = j.toString(StandardCharsets.UTF_8);
        String l = EssaisBadgeHttp.derniere(j);
        ligne(!journal.contains(cachee) && !journal.contains("lp-prive") && !journal.contains("corps ") && l.contains(" GET /notes 200 "),
                "LP05", "le journal ne porte ni curseur ni valeur ; la derniere ligne : " + l.substring(l.indexOf(' ') + 1));
    }

    // ------------------------------------------------------------------ les refus

    private static void refus(Connection adm, Hote ancien, String[] moi) throws Exception {
        Hote h = hote(true);
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        int p = serveur(h, j).port();
        EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p, H, "LP06");
        UUID uH = UUID.fromString(moi[0]);
        String u = "01234567-89ab-cdef-0123-456789abcdef";
        Object[][] cas = {{"?apres=" + u.toUpperCase(java.util.Locale.ROOT), 400, "motif 11"}, {"?apres=", 400, "motif 7"},
            {"?apres=" + u + "&taille=1000", 400, "motif 7"}, {"?taille=1000", 400, "motif 7"}, {"?limit=1000&offset=0", 400, "motif 7"},
            {"?apres=" + u + "&apres=" + u, 400, "motif 7"}, {"?apres=" + u + "%20", 400, "motif 7"}, {"?tri=title", 400, "motif 7"},
            {"?apres=" + "%27%20OR%201=1%20--%20%20%20%20%20%2", 400, "motif 11"}, {"?" + "a".repeat(7000), 400, "motif 7"},
            {"?" + "a".repeat(9000), 414, ""}, {"/", 404, ""}, {"/?apres=" + u, 404, ""}};
        List<String> faux = new ArrayList<>();
        int comptees = h.quotaDesLectures().de(uH);
        int ecrites = h.quota().de(uH);
        for (Object[] c : cas) {
            EssaisBadgeHttp.Reponse r = get(p, "/notes" + c[0], q);
            String l = EssaisBadgeHttp.derniere(j);
            if (r.code() != (Integer) c[1] || !l.contains((String) c[2]) || r.texte().contains("lignes")) {
                faux.add(((String) c[0]).substring(0, Math.min(60, ((String) c[0]).length())) + " : " + r.dire() + " ; " + l);
            }
        }
        comptees = h.quotaDesLectures().de(uH) - comptees;
        ligne(faux.isEmpty() && comptees == 10 && h.quota().de(uH) == ecrites, "LP06", cas.length + " requetes autres que vide ou `apres=<uuid>` (une taille, un decalage,"
                + " un tri, deux curseurs, des majuscules, du SQL, trop longue) : 400, 414 ou 404, aucune ligne ; faux : " + faux
                + " ; comptees au quota des lectures (les 400 du module) : " + comptees
                + ", a celui des ecritures : " + (h.quota().de(uH) - ecrites));

        // LP07 : la session. Sans cookie, inventée, d'une autre origine, fermée entre deux pages.
        String suite = lue(page(p, q, "")).suite();
        int a = EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "GET", "/notes?apres=" + suite, MEME))).code();
        int b = EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "GET", "/notes?apres=" + suite, MEME, "Cookie: "
                + EssaisBadgeHttp.SESSION + "=" + "R".repeat(43)))).code();
        int c = EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "GET", "/notes", "Sec-Fetch-Site: cross-site",
                q.cookie()))).code();
        int d = EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "GET", "/notes", q.cookie()))).code();
        int e = page(p, q, suite).code();
        int f = EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "POST", "/badge/logout", EssaisBadgeHttp.origine(p),
                q.cookie(), q.contre()))).code();
        EssaisBadgeHttp.Reponse g = page(p, q, suite);
        ligne(a == 401 && b == 401 && c == 403 && d == 403 && e == 200 && f == 200 && g.code() == 401 && !g.texte().contains("lignes"),
                "LP07", "un bon curseur sans session " + a + ", avec une session inventee " + b + ", d'un autre site " + c + ", sans preuve"
                + " d'origine " + d + " ; avec la session " + e + ", puis la session fermee (" + f + ") : " + g.dire());

        // LP08 : deux quotas : lire n'empêche pas d'écrire, écrire n'empêche pas de lire ; chacun ne bloque que son utilisateur.
        // Une création refusée par le module (400) compte aux écritures, jamais aux lectures.
        EssaisBadgeHttp.Qui q2 = EssaisBadgeHttp.session(p, H, "LP08");
        EssaisBadgeHttp.Qui qi = EssaisBadgeHttp.session(p, I, "LP08");
        int deja = h.quotaDesLectures().de(uH);
        int bonnes = 0;
        EssaisBadgeHttp.Reponse r = page(p, q2, "");
        while (r.code() == 200 && bonnes < 400) {
            bonnes++;
            r = page(p, q2, "");
        }
        long n0 = h.instanciations();
        EssaisBadgeHttp.Reponse creation = EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.poste(p, "/notes", EssaisBadgeHttp.note("le titre de LP08", "le corps de LP08"),
                EssaisBadgeHttp.origine(p), q2.cookie(), q2.contre()));
        int apres = page(p, q2, "").code();
        long n1 = h.instanciations();
        int autre = page(p, qi, "").code();
        ligne(deja + bonnes == 300 && Hote.LECTURES_PAR_HEURE == 300 && r.code() == 429 && creation.code() == 200 && apres == 429
                && n1 == n0 + 1 && autre == 200, "LP08", "le quota des lectures, 300 par heure : " + deja + " deja comptees, "
                + bonnes + " pages, puis " + r.dire() + " ; une creation ensuite : " + creation.code() + " ; une page encore : " + apres
                + ", sans appeler le module : " + (n1 == n0 + 1) + " ; un autre utilisateur : " + autre);
        UUID uI = UUID.fromString(moi[1]);
        int luesParI = h.quotaDesLectures().de(uI);
        int refusee = EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.poste(p, "/notes", EssaisBadgeHttp.b("{}"),
                EssaisBadgeHttp.origine(p), qi.cookie(), qi.contre())).code();
        int ecritesParI = h.quota().de(uI);
        while (h.quota().essayer(uI)) {
            continue;
        }
        int pleine = EssaisBadgeHttp.envoyer(p, EssaisBadgeHttp.poste(p, "/notes", EssaisBadgeHttp.note("le titre de LP08", "le corps de LP08"),
                EssaisBadgeHttp.origine(p), qi.cookie(), qi.contre())).code();
        int luesAvant = h.quotaDesLectures().de(uI);
        int lit = page(p, qi, "").code();
        ligne(refusee == 400 && ecritesParI == 1 && luesAvant == luesParI && pleine == 429 && lit == 200
                && h.quotaDesLectures().de(uI) == luesParI + 1, "LP08b", "l'autre sens : une creation que le module refuse (" + refusee
                + ") compte une ecriture (" + ecritesParI + ") et aucune lecture ; les 60 ecritures de I faites, une creation : " + pleine
                + ", une page : " + lit);

        // LP09 : sans le contrôle du texte des règles, et le même module sans --http.
        Hote nu = hote(false);
        ByteArrayOutputStream jn = new ByteArrayOutputStream();
        int pn = serveur(nu, jn).port();
        EssaisBadgeHttp.Qui qn = EssaisBadgeHttp.session(pn, H, "LP09");
        long i0 = nu.instanciations();
        EssaisBadgeHttp.Reponse s = page(pn, qn, "");
        String ls = EssaisBadgeHttp.derniere(jn);
        String direct = nu.lireEnHttp("GET /notes", qn.session(), new byte[0]).issue().dire();
        String sert = EssaisBadgeHttp.sertDe(module, new ByteArrayOutputStream(), "--role-du-badge", EssaisBadgeHttp.HCLE);
        String dit = " ; lectures pas servies (--empreinte-des-regles)";
        String enPlusieurs = " ; plusieurs serveurs admis sur cette base (--plusieurs-serveurs), sans controle"
                + " qu'ils jouent le meme programme ; ";
        ligne(sert.endsWith(dit) && sert.contains(enPlusieurs) && s.code() == 501 && ls.contains("lecture pas servie") && nu.instanciations() == i0 && nu.quotaDesLectures().de(uH) == 0 && direct.contains("lecture pas servie"), "LP09",
                "un serveur demarre sans --empreinte-des-regles : " + s.dire() + ", rien de compte, le module pas appele ; sa ligne : "
                + ls.substring(ls.indexOf(' ') + 1) + " ; l'hote appele directement refuse aussi : " + direct
                + " ; la ligne SERT de la ligne de commande finit par" + dit + " : " + sert.endsWith(dit));
        nu.fermerLaBase();
        h.fermerLaBase();
        EssaisBadgeHttp.arreterLesCommandes();
    }

    /** LP10 : la règle est appliquée à chaque page : ce qui cesse d'être lisible entre deux pages ne sort plus. */
    private static void aChaquePage(Connection adm, Hote ancien, String[] moi) throws Exception {
        Hote h = hote(true);
        int p = serveur(h, new ByteArrayOutputStream()).port();
        EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p, H, "LP10");
        String suite = lue(page(p, q, "")).suite();
        int avant = attendues(adm, moi[0], suite).size();
        int deI = 0;
        String mienne = "\"author\":\"" + moi[1] + "\"";
        try {
            EssaisBadgeHttp.executer(adm, "UPDATE \"public\".\"Note\" SET \"public\" = false WHERE \"author\" = '" + moi[1]
                    + "' AND \"title\" LIKE 'lp \"publique%'", "DELETE FROM \"public\".\"Share\" WHERE \"with\" = '" + moi[0] + "'");
            boolean ok = true;
            int pages = 0;
            for (String apres = suite; apres != null; pages++) {
                EssaisBadgeHttp.Reponse r = page(p, q, apres);
                ok &= r.texte().equals(attendue(adm, moi[0], apres));
                deI += r.texte().contains(mienne) ? 1 : 0;
                apres = lue(r).suite();
            }
            int restent = attendues(adm, moi[0], suite).size();
            ligne(ok && deI == 0 && restent < avant, "LP10", "apres la premiere page de H, I rend ses notes privees et retire son partage :"
                    + " les " + pages + " pages suivantes n'en montrent aucune (" + avant + " lignes attendues avant, " + restent
                    + " apres) ; pages qui en portent : " + deI);
        } finally {
            EssaisBadgeHttp.executer(adm, "UPDATE \"public\".\"Note\" SET \"public\" = true WHERE \"author\" = '" + moi[1]
                    + "' AND \"title\" LIKE 'lp \"publique%'");
            h.fermerLaBase();
        }
    }

    // ------------------------------------------------------------------ deux serveurs, une base

    /**
     * LP11 : deux serveurs sur une base : celui de ce processus, et une JVM fille lancée par la vraie ligne de
     * commande. LP12 : un serveur démarré après la page 1 donne la page 2.
     */
    private static void deuxServeurs(Connection adm, Hote ancien, String[] moi) throws Exception {
        Hote h = hote(true);
        int p1 = serveur(h, new ByteArrayOutputStream()).port();
        Hote seul = hote(true);
        int p0 = serveur(seul, new ByteArrayOutputStream()).port();
        Path sortie = EssaisBadgeHttp.travail.resolve("second-serveur.txt");
        Files.createDirectories(EssaisBadgeHttp.travail);
        Process fille = new ProcessBuilder(Jetable.avec(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx256m", "-cp",
                System.getProperty("java.class.path"), "Serveur", module.toString(), "--empreinte-du-manifeste", Hote.sha256(
                Files.readAllBytes(module.resolve("manifeste.txt"))), "--port", "0", "--port-de-la-base", String.valueOf(port), "--base",
                EssaisBadgeHttp.BASE, "--role", EssaisBadgeHttp.HWEB, "--role-du-badge", EssaisBadgeHttp.HCLE,
                "--role-de-l-etat", EssaisBadgeHttp.HETAT, "--temps-max", "10000", "--empreinte-des-regles", regles, "--plusieurs-serveurs")).redirectErrorStream(true).redirectOutput(sortie.toFile()).start();
        try {
            int p2 = portDeLaFille(fille, sortie);
            EssaisBadgeHttp.Qui[] q = {EssaisBadgeHttp.session(p1, H, "LP11"), EssaisBadgeHttp.session(p2, H, "LP11")};
            EssaisBadgeHttp.Qui q0 = EssaisBadgeHttp.session(p0, H, "LP11");
            int[] p = {p1, p2};
            // La session de l'un est inconnue de l'autre : c'est la seule chose qu'ils ne partagent pas ici.
            int croise = page(p2, q[0], "").code();
            List<String> depart = attendues(adm, moi[0], "");
            HashSet<String> retirees = new HashSet<>();
            List<String> vues = new ArrayList<>();
            List<String> creees = new ArrayList<>();
            StringBuilder ordre = new StringBuilder();
            boolean pareil = true;
            boolean exactes = true;
            boolean ecrites = true;
            String apres = "";
            int k = 0;
            while (apres != null) {
                int s = k % 2;
                EssaisBadgeHttp.Reponse r = page(p[s], q[s], apres);
                // Le témoin : la même page, au même moment, du serveur qui les rend toutes ; et ce que PostgreSQL dit.
                pareil &= r.texte().equals(page(p0, q0, apres).texte());
                exactes &= r.texte().equals(attendue(adm, moi[0], apres));
                Lue l = lue(r);
                Matcher m = Pattern.compile("\\{\"id\":\"([0-9a-f-]{36})\",\"author\"").matcher(l.lignes());
                while (m.find()) {
                    vues.add(m.group(1));
                }
                ordre.append(ordre.length() == 0 ? "" : ", ").append(s + 1);
                apres = l.suite();
                k++;
                if (apres != null) {
                    // Une écriture entre deux pages, servie par l'un ou l'autre : créer, puis supprimer une des siennes.
                    creees.add(EssaisBadgeHttp.noteDe(p[k % 2], q[k % 2], "entre deux pages " + k));
                    String cible = EssaisBadgeHttp.valeur(adm, "SELECT \"id\"::text FROM \"public\".\"Note\" WHERE \"author\" = ?::uuid AND"
                            + " \"title\" LIKE 'lp-prive-de-h %' AND \"id\" " + (k % 2 == 0 ? "<" : ">") + " ?::uuid ORDER BY \"id\" LIMIT 1",
                            moi[0], apres);
                    if (cible != null) {
                        ecrites &= EssaisBadgeHttp.supprime(p[s], "/notes/" + cible, q[s]).code() == 200;
                        retirees.add(cible);
                    }
                }
            }
            HashSet<String> distinctes = new HashSet<>(vues);
            List<String> perdues = new ArrayList<>();
            for (String l : depart) {
                String id = l.substring(7, 43);
                if (!distinctes.contains(id) && !retirees.contains(id)) {
                    perdues.add(id);
                }
            }
            List<String> triees = new ArrayList<>(vues);
            java.util.Collections.sort(triees);
            ligne(pareil && exactes && ecrites && croise == 401 && distinctes.size() == vues.size() && perdues.isEmpty() && triees.equals(vues)
                    && k >= 6 && !retirees.isEmpty(), "LP11", "deux serveurs, dont une JVM fille par la ligne de commande, sur une base ; pages"
                    + " servies par : " + ordre + " ; entre deux pages, une creation et une suppression servies (" + creees.size() + " et "
                    + retirees.size() + ") : chaque page est celle d'un serveur seul qui les rend toutes (" + pareil + ") et celle que PostgreSQL ecrit ("
                    + exactes + ") ; " + vues.size() + " lignes vues, " + distinctes.size() + " distinctes, perdues : " + perdues
                    + " ; la session de l'un, sur l'autre : " + croise + "");

            String premiere = lue(page(p1, q[0], "")).suite();
            Hote neuf = hote(true);
            int p3 = serveur(neuf, new ByteArrayOutputStream()).port();
            EssaisBadgeHttp.Reponse deux = page(p3, EssaisBadgeHttp.session(p3, H, "LP12"), premiere);
            ligne(deux.texte().equals(attendue(adm, moi[0], premiere)) && deux.texte().equals(page(p1, q[0], premiere).texte()), "LP12",
                    "la page 2 demandee a un serveur demarre apres la page 1 : la meme (aucun etat de pagination en memoire) : " + deux.code());
            neuf.fermerLaBase();
        } finally {
            fille.destroyForcibly();
            fille.waitFor(10, TimeUnit.SECONDS);
            seul.fermerLaBase();
            h.fermerLaBase();
        }
    }

    /**
     * Un serveur sans --plusieurs-serveurs (un hôte de ce processus) tient la base : la ligne de commande sans
     * l'option refuse de démarrer, et dit pourquoi ; un second hôte qui admet les autres démarre. Les connexions du
     * premier sont coupées, toutes (tant qu'il en garde une, il tient encore sa part du verrou et sert) : tant que le
     * second sert, il refuse les lectures (500), sans rien rendre ; le second arrêté, il reprend. Le premier arrêté,
     * un autre démarre sans l'option ; à côté d'un serveur qui a l'option, un serveur qui ne l'a pas refuse encore. La
     * ligne de commande porte une fausse empreinte des règles, contrôlée après le verrou : sans lui, elle refuserait
     * encore, pour l'autre raison, et ne resterait pas ouverte à tenir des connexions jusqu'à la fin de la suite.
     */
    static void unServeurParBase(Connection adm, Path leModule, String lesRegles, int leport) throws Exception {
        module = leModule;
        regles = lesRegles;
        port = leport;
        String k = "http-k@essai.fr";
        EssaisBadgeHttp.SECRETS.add(k);
        String[] commande = Jetable.avec(module.toString(), "--empreinte-du-manifeste", Hote.sha256(Files.readAllBytes(module.resolve(
                "manifeste.txt"))), "--port-de-la-base", String.valueOf(port), "--base", EssaisBadgeHttp.BASE, "--role",
            EssaisBadgeHttp.HWEB, "--role-du-badge", EssaisBadgeHttp.HCLE, "--role-de-l-etat", EssaisBadgeHttp.HETAT,
            "--temps-max", "10000", "--empreinte-des-regles", "0".repeat(64));
        List<String> vus = new ArrayList<>();
        Hote seul = hote(true, false);
        Hote second = null;
        Hote neuf = null;
        try {
            seul.creerUnCompte(EssaisBadgeHttp.b(k), EssaisBadgeHttp.b(EssaisBadgeHttp.MDP));
            ByteArrayOutputStream j = new ByteArrayOutputStream();
            int p = serveur(seul, j).port();
            EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p, k, "LP18");
            vus.add("seul " + page(p, q, "").code());
            Object[] refus = EssaisBadgeHttp.serveur(commande);
            vus.add("sans l'option " + refus[0] + " " + ((String) refus[1]).startsWith("REFUSE : " + Hote.DEJA_UN_SERVEUR));
            second = hote(true, true);
            vus.add("avec, demarre");
            List<Integer> pids = seul.pidsDesAppels();
            for (int x : pids) {
                EssaisBadgeHttp.valeur(adm, "SELECT pg_catalog.pg_terminate_backend(" + x + ")::text");
            }
            java.util.Set<Integer> pannes = new java.util.TreeSet<>();
            for (int n = 0; n < pids.size(); n++) {
                pannes.add(page(p, q, "").code());
            }
            EssaisBadgeHttp.Reponse r = page(p, q, "");
            vus.add(pids.size() + " coupees " + pannes + ", puis " + r.code() + " " + !r.texte().contains("lignes"));
            Object[] encore = EssaisBadgeHttp.serveur(commande);
            vus.add("sans l'option, a cote d'un qui l'a " + encore[0] + " " + ((String) encore[1]).startsWith("REFUSE : "
                    + Hote.DEJA_UN_SERVEUR));
            second.fermerLaBase();
            vus.add("l'autre parti " + page(p, q, "").code());
            seul.fermerLaBase();
            neuf = hote(true, false);
            vus.add("tous partis, sans l'option, demarre");
        } finally {
            seul.fermerLaBase();
            for (Hote h : new Hote[] {second, neuf}) {
                if (h != null) {
                    h.fermerLaBase();
                }
            }
            EssaisBadgeHttp.executer(adm, "DELETE FROM \"public\".\"User\" WHERE \"email\" = '" + k + "'");
        }
        String attendu = "[seul 200, sans l'option 1 true, avec, demarre, 8 coupees [500], puis 503 true, sans l'option, a cote d'un qui l'a 1 true,"
                + " l'autre parti 200, tous partis, sans l'option, demarre]";
        ligne(vus.toString().equals(attendu), "LP18", "un serveur par base : " + vus);
    }

    private static int portDeLaFille(Process fille, Path sortie) throws Exception {
        Pattern sert = Pattern.compile("SERT : http://127\\.0\\.0\\.1:([0-9]+)/[^\n]*\n");
        for (int k = 0; k < 600 && fille.isAlive(); k++) {
            Matcher m = sert.matcher(Files.readString(sortie, StandardCharsets.UTF_8));
            if (m.find()) {
                return Integer.parseInt(m.group(1));
            }
            Thread.sleep(100);
        }
        throw new IllegalStateException("le second serveur ne demarre pas : " + Files.readString(sortie, StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ un client qui ne lit pas sa page

    /** Demande une page par cette prise, dont la fenêtre de réception est petite, sans en lire un octet. */
    private static Socket demander(int p, EssaisBadgeHttp.Qui qui, String apres) throws IOException {
        Socket s = new Socket();
        s.setReceiveBufferSize(4096); // avant la connexion : la fenêtre annoncée au serveur en dépend
        s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), p), 2000);
        s.setSoTimeout(15_000);
        s.getOutputStream().write(EssaisBadgeHttp.b(EssaisBadgeHttp.tete(p, "GET", "/notes?apres=" + apres, MEME, qui.cookie())));
        return s;
    }

    /** Lit jusqu'à la fin ou la rupture, `morceau` octets au plus toutes les `pause` ms ; rend le nombre d'octets reçus. */
    private static int lireLentement(Socket s, int morceau, long pause) throws InterruptedException {
        int total = 0;
        byte[] b = new byte[morceau];
        try {
            InputStream in = s.getInputStream();
            for (int n = in.read(b); n >= 0; n = in.read(b)) {
                total += n;
                Thread.sleep(pause);
            }
        } catch (IOException e) {
            // le serveur a rompu la connexion : ce qui est reçu est compté
        }
        return total;
    }

    /**
     * la réponse s'écrit dans un délai total. LP19 : un client avec session demande une page pleine (trois textes de
     * 20 000 caractères que le JSON écrit sur six octets) et n'en lit rien ; le suivant est servi avant même qu'il
     * soit lâché (un autre lecteur), puis le serveur le lâche. La borne basse dit que le cas est bien joué (un fil a
     * attendu le muet), la haute est large : cinq fois le délai. LP20 : un client qui lit sans cesse, mais trop
     * lentement : le délai est celui de toute la réponse, pas d'un morceau, et la page ne lui arrive pas entière. LP21 :
     * le journal dit l'un et l'autre, sans le curseur ni le contenu, et le serveur est sain.
     */
    private static void lecteursMuets(Connection adm, String[] moi) throws Exception {
        String debut = "00000000-0000-0000-0000-000000000001";
        Hote h = hote(true);
        try (PreparedStatement ps = adm.prepareStatement("INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\","
                + " \"public\") SELECT ('00000000-0000-0000-0000-0000000001' || pg_catalog.lpad(k::text, 2, '0'))::uuid, ?::uuid,"
                + " 'lp-muet ' || k, pg_catalog.repeat(pg_catalog.chr(1), 20000), false FROM pg_catalog.generate_series(1, 4) AS k")) {
            ps.setString(1, moi[2]);
            ps.executeUpdate();
            ByteArrayOutputStream j = new ByteArrayOutputStream();
            int p = serveur(h, j).port();
            EssaisBadgeHttp.Qui qj = EssaisBadgeHttp.session(p, J, "LP19");
            EssaisBadgeHttp.Qui qh = EssaisBadgeHttp.session(p, H, "LP19");
            EssaisBadgeHttp.Reponse pleine = page(p, qj, debut);
            int taille = pleine.corps().length;
            String deH = page(p, qh, "").texte();
            EssaisBadgeHttp.Reponse apres;
            int laisses;
            boolean pasEncore;
            long lache;
            try (Socket muet = demander(p, qj, debut)) {
                long depart = System.nanoTime();
                apres = page(p, qh, "");
                pasEncore = !j.toString(StandardCharsets.UTF_8).contains(" ms : connexion : ");
                do {
                    Thread.sleep(20);
                    lache = (System.nanoTime() - depart) / 1_000_000;
                } while (!j.toString(StandardCharsets.UTF_8).contains(" ms : connexion : ") && lache < 10_000);
                laisses = lireLentement(muet, 65_536, 0);
            }
            ligne(pleine.code() == 200 && taille > 350_000 && apres.code() == 200 && apres.texte().equals(deH) && pasEncore && lache >= 1000
                    && lache < 10_000 && laisses < taille, "LP19", "un client avec session demande une page de " + taille + " octets et n'en lit rien ;"
                    + " le client suivant : " + apres.dire() + ", avant que le muet soit lache : " + pasEncore + " ; lache apres " + lache + " ms ; ce que le muet trouve s'il lit enfin : " + laisses + " octets");
            int recus;
            EssaisBadgeHttp.Reponse apresLent;
            try (Socket lent = demander(p, qj, debut)) {
                int[] n = new int[1];
                Thread t = new Thread(() -> {
                    try {
                        n[0] = lireLentement(lent, 2048, 50);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }, "essai-lecteur-lent");
                t.setDaemon(true);
                t.start();
                apresLent = page(p, qh, "");
                t.join(60_000);
                recus = t.isAlive() ? -1 : n[0];
            }
            ligne(recus > 0 && recus < taille && apresLent.code() == 200 && apresLent.ms() < 10_000, "LP20", "un client qui lit sans"
                    + " cesse, 2 048 octets a la fois : " + recus + " octets recus d'une page de " + taille + ", puis la connexion rompue ; le"
                    + " client suivant : " + apresLent.dire());
            EssaisBadgeHttp.Reponse encore = page(p, qj, debut);
            String journal = j.toString(StandardCharsets.UTF_8);
            List<String> rompues = journal.lines().filter(l -> l.contains(" ms : connexion : ")).map(l -> l.substring(l.indexOf(' ') + 1))
                    .toList();
            boolean dites = rompues.size() == 2;
            for (String l : rompues) {
                dites &= l.matches("127\\.0\\.0\\.1:[0-9]+ GET /notes 0 - [0-9]+ ms : connexion : reponse non lue en [0-9]+ ms");
            }
            ligne(dites && !journal.contains(debut) && !journal.contains("apres=") && !journal.contains("lp-muet")
                    && !journal.contains("\u0001") && encore.code() == 200 && encore.texte().equals(pleine.texte()), "LP21", "le journal dit"
                    + " chaque lecteur lache, sans curseur ni contenu : " + rompues + " ; la meme page, lue normalement ensuite : "
                    + encore.dire());
        } finally {
            EssaisBadgeHttp.executer(adm, "DELETE FROM \"public\".\"Note\" WHERE \"author\" = '" + moi[2] + "'");
            h.fermerLaBase();
        }
    }

    // ------------------------------------------------------------------ le coût d'une page

    /** Le plan de la requête du manifeste, jouée sous la règle, par le rôle de l'hôte, après cette clé ("" : la première). */
    private static String plan(String moi, String sql, String apres) throws SQLException {
        try (Connection c = DriverManager.getConnection(EssaisBadgeHttp.urlDe(EssaisBadgeHttp.HWEB)); Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            s.execute("SET LOCAL plan_cache_mode = force_custom_plan"); // comme l'hôte (Base.SQL_POSER_UNE_PAGE)
            s.execute("SELECT pg_catalog.set_config('app.user_id', '" + moi + "', true)");
            s.execute("PREPARE lp(uuid) AS " + sql.replace("?", "$1"));
            StringBuilder b = new StringBuilder();
            try (ResultSet r = s.executeQuery("EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, SUMMARY OFF) EXECUTE lp('"
                    + (apres.isEmpty() ? "00000000-0000-0000-0000-000000000000" : apres) + "')")) {
                while (r.next()) {
                    b.append(r.getString(1)).append('\n');
                }
            }
            c.rollback();
            return b.toString();
        }
    }

    /** Les pages de la base lues par ce plan : la première ligne `Buffers:` (celle de tout le plan). */
    static int blocs(String plan) {
        Matcher m = Pattern.compile("Buffers: shared(?: hit=([0-9]+))?(?: read=([0-9]+))?").matcher(plan);
        return !m.find() ? -1 : (m.group(1) == null ? 0 : Integer.parseInt(m.group(1))) + (m.group(2) == null ? 0
                : Integer.parseInt(m.group(2)));
    }

    /** Les blocs de Note et de Share, et de leurs index, lus par tout le serveur PostgreSQL jusqu'ici. */
    private static long blocsLus(Connection adm) throws SQLException {
        return Long.parseLong(EssaisBadgeHttp.valeur(adm, "SELECT pg_catalog.sum(heap_blks_read + heap_blks_hit + idx_blks_read"
                + " + idx_blks_hit)::text FROM pg_catalog.pg_statio_user_tables WHERE relname = ANY (?::text[])", "{Note,Share}"));
    }

    /**
     * Les blocs qu'une page servie par HTTP lit vraiment, sur la connexion de l'hôte et avec le plan qu'elle a gardé. La base
     * publie les comptes d'une session à la fin d'une transaction, une fois par seconde au plus : une page après une seconde
     * publie tout ce qui précède, elle comprise. La plus petite de trois mesures : ce que l'administration ou un nettoyage de
     * la base (autovacuum) a lu entre-temps s'y ajoute, et rien ne peut en retirer.
     */
    private static long blocsDUnePage(Connection adm, int p, EssaisBadgeHttp.Qui q, String apres) throws Exception {
        long avant = -1;
        long moins = Long.MAX_VALUE;
        for (int k = 0; k < 4; k++) {
            Thread.sleep(1200);
            lue(page(p, q, apres));
            Thread.sleep(300);
            long lus = blocsLus(adm);
            moins = avant < 0 ? moins : Math.min(moins, lus - avant);
            avant = lus;
        }
        return moins;
    }

    /**
     * Combien de fois la session de l'hôte a joué les requêtes de page : avec un plan gardé, puis avec un plan refait. La base
     * ne le dit qu'à la session elle-même : lu par la connexion de l'hôte, entre deux requêtes.
     */
    private static long[] plansDesPages(Hote h) throws Exception {
        java.lang.reflect.Field f = Base.class.getDeclaredField("connexion");
        f.setAccessible(true);
        Connection c = (Connection) f.get(h.base());
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT COALESCE(pg_catalog.sum(generic_plans), 0),"
                + " COALESCE(pg_catalog.sum(custom_plans), 0) FROM pg_catalog.pg_prepared_statements WHERE statement LIKE"
                + " 'SELECT DISTINCT ON%'")) {
            r.next();
            return new long[] {r.getLong(1), r.getLong(2)};
        } finally {
            c.rollback();
        }
    }

    /**
     *  le plus de recherches dans un index d'une page de Note, celui que le rapport écrit
     *  (generation.Bras.recherches).
     */
    private static final int RECHERCHES_D_UNE_PAGE = 107;
    /** ce que cent mille partages de plus peuvent ajouter à une page : un étage par index, jamais leur nombre. */
    private static final int BLOCS_DE_PLUS = 100;

    /** Les recherches dans un index que ce plan a faites (« Index Searches », PostgreSQL 18), tous nœuds réunis. */
    private static int recherches(String plan) {
        int n = 0;
        for (Matcher m = Pattern.compile("Index Searches: ([0-9]+)").matcher(plan); m.find();) {
            n += Integer.parseInt(m.group(1));
        }
        return n;
    }

    /**
     * le coût d'une page ne suit pas le nombre de partages REÇUS, compté en recherches et en blocs, jamais en temps.
     * CX01 : H, avec qui 20 000 notes différentes sont partagées ; CX02 : J, avant et après cent mille partages de
     * plus de la MÊME note. Aucun plan ne lit d'avance les partages (« hashed SubPlan »). CX04, CX05 : barrières ;
     * CX06 : les écritures.
     */
    private static void partagesRecus(Connection adm, String[] moi, String[] page, int p) throws Exception {
        String milieu = EssaisBadgeHttp.valeur(adm, "SELECT \"id\"::text FROM \"public\".\"Note\" ORDER BY \"id\" OFFSET 10000 LIMIT 1");
        EssaisBadgeHttp.executer(adm, "VACUUM ANALYZE \"public\".\"Share\"");
        String[] deH = {plan(moi[0], page[5], ""), plan(moi[0], page[6], milieu)};
        String avant = plan(moi[2], page[5], "");
        java.util.Map<String, Long> ecritesAvant = ecritures(moi);
        barrieres(moi, page);
        EssaisBadgeHttp.executer(adm, "VACUUM ANALYZE \"public\".\"Share\"");
        EssaisBadgeHttp.Qui qj = EssaisBadgeHttp.session(p, J, "CX02");
        String texte = page(p, qj, "").texte();
        EssaisBadgeHttp.executer(adm, "INSERT INTO \"public\".\"Share\"(\"id\", \"note\", \"owner\", \"with\") SELECT"
                + " pg_catalog.gen_random_uuid(), n.\"id\", n.\"author\", '" + moi[2] + "' FROM (SELECT * FROM \"public\".\"Note\" WHERE"
                + " \"author\" = '" + moi[1] + "' ORDER BY \"id\" LIMIT 1) AS n, pg_catalog.generate_series(1, 100000) AS k",
                "VACUUM ANALYZE \"public\".\"Share\"");
        String apres = plan(moi[2], page[5], "");
        boolean ok = true;
        for (String x : deH) {
            ok &= borne(x);
        }
        ligne(ok, "CX01", "20 000 notes partagees avec H : " + dire(deH[0]) + " a la premiere page, " + dire(deH[1])
                + " au milieu ; au plus " + RECHERCHES_D_UNE_PAGE + " recherches et " + BLOCS_D_UNE_PAGE + " blocs"
                + (ok ? "" : " (PLAN FAUX : " + deH[0] + deH[1] + ")"));
        ok = borne(avant) && borne(apres) && blocs(apres) - blocs(avant) <= BLOCS_DE_PLUS && page(p, qj, "").texte().equals(texte);
        ligne(ok, "CX02", "la meme note partagee cent mille fois de plus avec J : " + dire(avant) + " avant, " + dire(apres)
                + " apres, la meme page" + (ok ? "" : " (PLAN FAUX : " + apres + ")"));

        try (Connection c = DriverManager.getConnection(EssaisBadgeHttp.urlDe("postgres")); Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            s.execute("INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\") VALUES"
                    + " ('00000000-0000-0000-0000-0000000000cc', '" + moi[1] + "', 'cx', 'cx', false)");
            int retirees = s.executeUpdate("DELETE FROM \"public\".\"Note\" WHERE \"id\" = '00000000-0000-0000-0000-0000000000cc'");
            long[] vus = new long[2];
            try (ResultSet r = s.executeQuery("SELECT seq_scan, idx_scan FROM pg_catalog.pg_stat_xact_user_tables WHERE relname ="
                    + " 'Share'")) {
                r.next();
                vus[0] = r.getLong(1);
                vus[1] = r.getLong(2);
            }
            c.rollback();
            ligne(retirees == 1 && vus[0] == 0 && vus[1] == 1, "CX03", "supprimer une note, plus de 100 000 partages dans la table :"
                    + " parcours de Share " + vus[0] + ", recherches par un index " + vus[1] + " (une seule, quel que soit le nombre des destinataires)");
        }
        // CX06 : les écritures, 20 000 puis 120 000 partages ; et aucune route de ce module sans essai de coût (GET /notes : CX01).
        java.util.Map<String, Long> ecrites = ecritures(moi);
        java.util.Set<String> routes = new java.util.TreeSet<>(lignesDuManifeste(module, "route").keySet());
        java.util.Set<String> mesurees = new java.util.TreeSet<>(ecrites.keySet());
        mesurees.add("GET /notes");
        ok = routes.equals(mesurees);
        for (String e : ecrites.keySet()) {
            ok &= ecritesAvant.get(e) > 0 && ecrites.get(e) > 0 && ecrites.get(e) <= BLOCS_D_UNE_ECRITURE
                    && ecrites.get(e) - ecritesAvant.get(e) <= 8;
        }
        ligne(ok, "CX06", "blocs lus par chaque ecriture servie, cles etrangeres comprises, 20 000 partages : " + ecritesAvant
                + " ; 120 000 : " + ecrites + " ; au plus " + BLOCS_D_UNE_ECRITURE + " ; routes du module sans mesure : "
                + routes.stream().filter(x -> !mesurees.contains(x)).toList());
        EssaisBadgeHttp.executer(adm, "DELETE FROM \"public\".\"Share\" WHERE \"with\" = '" + moi[2] + "'",
                "VACUUM ANALYZE \"public\".\"Share\"");
    }

    // ------------------------------------------------------------------ ce qu'une requête coûte (docs/couts.md)

    /** Ce que joue une requête : les blocs lus, et son plan. */
    record Cout(long blocs, String plan) {
    }

    /** « Buffers » d'un EXPLAIN ne compte ni les déclencheurs, ni les textes que la page rend. */
    private static final String BLOCS_DE_LA_SESSION = "WITH t AS (SELECT c.oid, c.reltoastrelid FROM pg_catalog.pg_class AS c JOIN"
            + " pg_catalog.pg_namespace AS n ON n.oid = c.relnamespace WHERE n.nspname = 'public' AND c.relkind = 'r'), r AS (SELECT oid"
            + " FROM t UNION SELECT reltoastrelid FROM t WHERE reltoastrelid <> 0) SELECT COALESCE(pg_catalog.sum("
            + "pg_catalog.pg_stat_get_xact_blocks_fetched(x.oid)), 0)::int8 FROM (SELECT oid FROM r UNION SELECT i.indexrelid FROM"
            + " pg_catalog.pg_index AS i WHERE i.indrelid IN (SELECT oid FROM r)) AS x";

    private static long blocsDeLaSession(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(BLOCS_DE_LA_SESSION)) {
            r.next();
            return r.getLong(1);
        }
    }

    /** Pose l'identité et les réglages comme l'hôte (`poser` : l'un des textes de Base), puis lie et joue ; rend ce qui sort. */
    private static String jouer(Connection c, String moi, String poser, String sql, Object... valeurs) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(poser)) {
            p.setString(1, moi);
            p.setString(2, "20000");
            p.execute();
        }
        StringBuilder b = new StringBuilder();
        try (PreparedStatement p = c.prepareStatement(sql)) {
            for (int k = 0; k < valeurs.length; k++) {
                p.setObject(k + 1, valeurs[k]);
            }
            if (p.execute()) {
                try (ResultSet r = p.getResultSet()) {
                    while (r.next()) {
                        b.append(r.getString(1)).append('\n');
                    }
                }
            } else {
                b.append(p.getUpdateCount());
            }
        }
        return b.toString();
    }

    /**
     * Ce que coûte cette requête du manifeste, sous l'identité `moi`, dans la transaction ouverte de `c`, qui la garde comme
     * elle était : jouée une fois et comptée, annulée, puis son plan (joué lui aussi), annulé.
     */
    static Cout cout(Connection c, String moi, String poser, String sql, Object... valeurs) throws SQLException {
        java.sql.Savepoint avant = c.setSavepoint();
        long b = blocsDeLaSession(c);
        jouer(c, moi, poser, sql, valeurs);
        b = blocsDeLaSession(c) - b;
        c.rollback(avant);
        String plan = jouer(c, moi, poser, "EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, SUMMARY OFF) " + sql, valeurs);
        c.rollback(avant);
        return new Cout(b, plan);
    }

    /** Ce que la base lit pour seulement choisir le plan de cette requête (`c`, une connexion neuve : ensuite, elle s'en souvient). */
    static long planification(Connection c, String moi, String poser, String sql, Object... valeurs) throws SQLException {
        long b = blocsDeLaSession(c);
        jouer(c, moi, poser, "EXPLAIN " + sql, valeurs);
        return blocsDeLaSession(c) - b;
    }

    /** Autant de fois cette clé que la requête a de paramètres : une page avec des bras. */
    private static Object[] cles(String sql, String cle) {
        Object[] v = new Object[(int) sql.chars().filter(x -> x == '?').count()];
        java.util.Arrays.fill(v, UUID.fromString(cle));
        return v;
    }

    /** Les valeurs d'une ligne `ecriture` du manifeste, dans l'ordre de ses colonnes. */
    static Object[] valeurs(String[] ecriture, java.util.Map<String, Object> parNom) {
        return java.util.Arrays.stream(ecriture[3].split(",(?=[A-Za-z_0-9]+:)")).map(x -> parNom.get(x.substring(0, x.indexOf(':')))).toArray();
    }

    /** Les lignes de ce genre du manifeste (`route`, `ecriture`, `page`, `filtre`), par leur nom. */
    static java.util.Map<String, String[]> lignesDuManifeste(Path module, String genre) throws IOException {
        java.util.Map<String, String[]> m = new java.util.TreeMap<>();
        for (String l : Files.readString(module.resolve("manifeste.txt"), StandardCharsets.UTF_8).split("\n")) {
            if (l.startsWith(genre + "\t")) {
                m.put(l.split("\t")[1], l.split("\t"));
            }
        }
        return m;
    }

    private static final String ZERO = "00000000-0000-0000-0000-000000000000";
    /** Une création ou une suppression : la descente de chaque index de la table et de chaque clé étrangère, et la règle. */
    static final int BLOCS_D_UNE_ECRITURE = 60;

    /** CX06 : ce que chaque écriture servie de notes-badge.lg lit, dans l'ordre du manifeste trié. */
    private static java.util.Map<String, Long> ecritures(String[] moi) throws Exception {
        java.util.Map<String, Long> vus = new java.util.TreeMap<>();
        java.util.Map<String, String[]> lignes = lignesDuManifeste(module, "ecriture");
        try (Connection c = DriverManager.getConnection(EssaisBadgeHttp.urlDe("postgres")); Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            String neuve = "00000000-0000-0000-0000-0000000000cd";
            s.execute("INSERT INTO \"public\".\"Note\"(\"id\", \"author\", \"title\", \"body\", \"public\") VALUES ('" + neuve + "', '"
                    + moi[1] + "', 'cx', 'cx', false)");
            String part;
            try (ResultSet r = s.executeQuery("SELECT \"id\"::text FROM \"public\".\"Share\" WHERE \"owner\" = '" + moi[1] + "' LIMIT 1")) {
                r.next();
                part = r.getString(1);
            }
            s.execute("SET LOCAL ROLE " + EssaisBadgeHttp.HWEB);
            for (java.util.Map.Entry<String, String[]> e : lignes.entrySet()) {
                String[] f = e.getValue();
                java.util.Map<String, Object> v = new java.util.HashMap<>(java.util.Map.of("title", "cx", "body", "cx", "public", false,
                        "author", UUID.fromString(moi[1]), "owner", UUID.fromString(moi[1]), "with", UUID.fromString(moi[2]), "note",
                        UUID.fromString(neuve)));
                v.put("id", e.getKey().equals("DELETE /notes/:id") ? UUID.fromString(neuve) : e.getKey().startsWith("DELETE /shares")
                        ? UUID.fromString(part) : UUID.randomUUID());
                Cout x = cout(c, moi[1], Base.SQL_POSER_UNE_PAGE, f[f.length - 1], valeurs(f, v));
                vus.put(e.getKey(), x.plan().contains("Seq Scan") || !x.plan().contains("rows=") ? -1 : x.blocs());
            }
            c.rollback();
        }
        return vus;
    }

    /** Les politiques de lecture de cette table, réécrites par `f` dans la transaction ouverte (l'administration). */
    private static void politiques(Connection c, String table, java.util.function.UnaryOperator<String> f) throws SQLException {
        List<String[]> l = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT policyname, qual FROM pg_catalog.pg_policies WHERE"
                + " schemaname = 'public' AND cmd = 'SELECT' AND tablename = '" + table + "' AND policyname NOT LIKE 'badge%'")) {
            while (r.next()) {
                l.add(new String[] {r.getString(1), r.getString(2)});
            }
        }
        for (String[] p : l) {
            try (Statement s = c.createStatement()) {
                s.execute("ALTER POLICY \"" + p[0] + "\" ON \"public\".\"" + table + "\" USING (" + f.apply(p[1]) + ")");
            }
        }
    }

    /**
     * PostgreSQL attend alors beaucoup d'appels de la sous-requête de la politique, et il lui vaut mieux lire d'avance
     * tous les partages reçus : c'est ce que fait le témoin, la même politique sans `OFFSET 0`. Celle du schéma
     * cherche ligne par ligne, et s'arrête à la page. CX01 et CX02 ne le voient pas : H et J n'ont presque pas de
     * notes à eux, un appel attendu, l'index gagne sans barrière. Rien n'est validé : ni ligne, ni politique, ni
     * statistique ne reste.
     */
    private static void barrieres(String[] moi, String[] page) throws Exception {
        Cout vrai;
        Cout sans;
        Cout cachee;
        try (Connection c = DriverManager.getConnection(EssaisBadgeHttp.urlDe("postgres")); Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            s.execute("INSERT INTO \"public\".\"Share\"(\"id\", \"note\", \"owner\", \"with\") SELECT pg_catalog.gen_random_uuid(), n.\"id\","
                    + " n.\"author\", x.a FROM (SELECT * FROM \"public\".\"Note\" WHERE \"author\" = '" + moi[1] + "' LIMIT 20000) AS n,"
                    + " (VALUES ('" + moi[1] + "'::uuid), ('" + moi[2] + "'::uuid)) AS x(a)");
            s.execute("ANALYZE \"public\".\"Share\"");
            String role = "SET LOCAL ROLE " + EssaisBadgeHttp.HWEB;
            java.sql.Savepoint pose = c.setSavepoint();
            s.execute(role);
            vrai = cout(c, moi[1], Base.SQL_POSER_UNE_PAGE, page[5], cles(page[5], ZERO));
            c.rollback(pose);
            politiques(c, "Note", q -> q.replaceAll("\\s+OFFSET 0\\b", ""));
            s.execute(role);
            sans = cout(c, moi[1], Base.SQL_POSER_UNE_PAGE, page[5], cles(page[5], ZERO));
            c.rollback(pose);
            politiques(c, "Share", q -> "\"owner\" = NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid");
            s.execute(role);
            cachee = cout(c, moi[2], Base.SQL_POSER_UNE_PAGE, page[5], cles(page[5], ZERO));
            c.rollback();
        }
        boolean ok = borne(vrai.plan()) && vrai.blocs() <= BLOCS_D_UNE_PAGE && !borne(sans.plan()) && sans.blocs() > BLOCS_D_UNE_PAGE;
        ligne(ok, "CX04", "I, auteur de vingt mille notes, recoit vingt mille partages : " + vrai.blocs() + " blocs, au plus "
                + BLOCS_D_UNE_PAGE + " ; le temoin, la politique sans OFFSET 0 : " + sans.blocs() + (ok ? "" : " (PLANS : " + vrai.plan()
                + sans.plan() + ")"));

        String source = Files.readString(EssaisBadgeHttp.racine.resolve("exemples").resolve("base").resolve("notes-badge.lg"),
                StandardCharsets.UTF_8);
        String regle = "access read when with == me or owner == me";
        Files.createDirectories(EssaisBadgeHttp.travail);
        Path cache = EssaisBadgeHttp.travail.resolve("partages-caches.lg");
        Files.writeString(cache, source.replace(regle, "access read when owner == me"), StandardCharsets.UTF_8);
        Path erreurs = EssaisBadgeHttp.travail.resolve("partages-caches.err");
        Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                EssaisBadgeHttp.racine.resolve("out").toString(), "langage.Main", "compiler", cache.toString(), "--sortie",
                EssaisBadgeHttp.travail.resolve("partages-caches").toString(), "--role", "dv_bdg_app", "--http")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(erreurs.toFile()).start();
        int code = p.waitFor(120, TimeUnit.SECONDS) ? p.exitValue() : -1;
        p.destroyForcibly();
        boolean refuse = source.contains(regle) && code == 1 && Files.readString(erreurs, StandardCharsets.ISO_8859_1).contains("erreur S016")
                && !Files.exists(EssaisBadgeHttp.travail.resolve("partages-caches").resolve("module.wasm"));
        ligne(refuse && cachee.blocs() > BLOCS_D_UNE_PAGE, "CX05", "une regle de Share qui cache a `me` des partages qui le"
                + " designent : le compilateur refuse (S016) " + refuse + ", code " + code + " ; posee a la main, une page de J, vide, lirait "
                + cachee.blocs() + " blocs, plus que la borne (" + BLOCS_D_UNE_PAGE + ")");
    }

    private static boolean borne(String plan) {
        return !plan.contains("hashed SubPlan") && !plan.contains("Seq Scan") && recherches(plan) > 0 && recherches(plan)
                <= RECHERCHES_D_UNE_PAGE && blocs(plan) > 0 && blocs(plan) <= BLOCS_D_UNE_PAGE;
    }

    private static String dire(String plan) {
        return recherches(plan) + " recherches et " + blocs(plan) + " blocs";
    }

    /** Le plus de blocs qu'une page peut lire : trois bras de 21 lignes, chacune relue sous la règle, par un index. */
    private static final int BLOCS_D_UNE_PAGE = 400;
    /** Celui d'une page vide : trois entrées d'index, et rien. */
    private static final int BLOCS_D_UNE_PAGE_VIDE = 40;

    /**
     * LP13 : 20 000 notes publiques de plus : la première page et une page à 90 % de la liste lisent autant de blocs,
     * sans parcours de la table. LP14 : les mêmes, privées, chacune partagée avec un autre : une page de J, qui n'en
     * voit aucune, ne lit que quelques blocs, par la requête du manifeste et par HTTP, sur la connexion dont I, qui
     * voit tout, s'est servi avant lui, et aucune page ne prend un plan gardé (à cette taille, un plan gardé peut
     * rester bon par chance : sur un million de notes, il fait lire la table entière). LP17 : une note partagée trente
     * fois avec J n'y tient qu'une place. LP15 : la base bloquée : l'appel finit au temps maximal.
     */
    private static void cout(Connection adm, Hote ancien, String[] moi) throws Exception {
        String[] page = Files.readString(module.resolve("manifeste.txt"), StandardCharsets.UTF_8).lines().filter(l -> l.startsWith(
                "page\tNote.page\t")).findFirst().orElseThrow().split("\t");
        remplir(adm, moi[1], 20_000, true, "lp-masse ");
        EssaisBadgeHttp.executer(adm, "ANALYZE \"public\".\"Note\"", "ANALYZE \"public\".\"Share\"");
        Hote h = hote(true);
        try {
            String fond = EssaisBadgeHttp.valeur(adm, "SELECT \"id\"::text FROM \"public\".\"Note\" ORDER BY \"id\" OFFSET 18000 LIMIT 1");
            StringBuilder vus = new StringBuilder();
            boolean ok = true;
            int[] b = new int[3];
            String[][] cas = {{page[5], ""}, {page[6], "00000000-0000-0000-0000-000000000001"}, {page[6], fond}};
            for (int k = 0; k < cas.length; k++) {
                String x = plan(moi[0], cas[k][0], cas[k][1]);
                b[k] = blocs(x);
                boolean bon = !x.contains("Seq Scan on \"Note\"") && x.contains(k == 0 ? "(id >= '" : "(id > '") && b[k] > 0
                        && b[k] < BLOCS_D_UNE_PAGE;
                ok &= bon;
                vus.append(b[k]).append(" blocs").append(bon ? "" : " (PLAN FAUX : " + x + ")").append(k < 2 ? ", " : "");
            }
            ok &= Math.abs(b[2] - b[1]) <= 100;
            int p = serveur(h, new ByteArrayOutputStream()).port();
            EssaisBadgeHttp.Qui q = EssaisBadgeHttp.session(p, H, "LP13");
            page(p, q, "");
            long tete = page(p, q, "00000000-0000-0000-0000-000000000001").ms();
            EssaisBadgeHttp.Reponse r = page(p, q, fond);
            ok &= r.texte().equals(attendue(adm, moi[0], fond));
            ligne(ok, "LP13", "plus de 20 000 notes, visibles : jamais un parcours de la table ; premiere page, debut par curseur, a la"
                    + " ligne 18 000 : " + vus + " ; par HTTP, au debut " + tete + " ms, a la ligne 18 000 " + r.ms()
                    + " ms (indicatif)");

            EssaisBadgeHttp.executer(adm, "UPDATE \"public\".\"Note\" SET \"public\" = false, \"author\" = '" + moi[1] + "'",
                    "INSERT INTO \"public\".\"Share\"(\"id\", \"note\", \"owner\", \"with\") SELECT pg_catalog.gen_random_uuid(),"
                    + " \"id\", \"author\", '" + moi[0] + "' FROM"
                    + " \"public\".\"Note\" WHERE \"author\" = '" + moi[1] + "'", "VACUUM ANALYZE \"public\".\"Note\"",
                    "VACUUM ANALYZE \"public\".\"Share\"");
            EssaisBadgeHttp.Qui qi = EssaisBadgeHttp.session(p, I, "LP14");
            EssaisBadgeHttp.Qui qj = EssaisBadgeHttp.session(p, J, "LP14");
            // I voit tout : ses pages, sur la connexion de l'hôte, décident du plan que PostgreSQL garderait pour J.
            // Quinze de chaque forme : le pilote ne nomme une requête qu'à la cinquième, la base ne garde un plan que cinq après.
            for (int k = 0; k < 30; k++) {
                lue(page(p, qi, k % 2 == 0 ? "" : fond));
            }
            long[] plans = plansDesPages(h);
            int bj = blocs(plan(moi[2], page[5], ""));
            int bjs = blocs(plan(moi[2], page[6], fond));
            EssaisBadgeHttp.Reponse rj = page(p, qj, "");
            long parHttp = blocsDUnePage(adm, p, qj, "");
            ligne(rj.code() == 200 && rj.texte().equals("{\"lignes\":[],\"suite\":null}") && bj > 0 && bj <= BLOCS_D_UNE_PAGE_VIDE && bjs > 0
                    && bjs <= BLOCS_D_UNE_PAGE_VIDE && parHttp > 0 && parHttp <= BLOCS_D_UNE_PAGE_VIDE && plans[0] == 0 && plans[1] >= 12, "LP14", "20 000 notes"
                    + " cachees a J, chacune partagee avec un autre : sa page est vide, et la base ne les parcourt pas : " + bj + " blocs, "
                    + bjs + " apres la ligne 18 000, au plus " + BLOCS_D_UNE_PAGE_VIDE + " ; par HTTP, apres trente pages de I qui voit tout"
                    + " : " + parHttp + " blocs, " + rj.ms() + " ms ; plans gardes d'une page a l'autre : " + plans[0]
                    + ", refaits : " + plans[1]);

            // H, avec qui tout est partagé, lit au fond ; J reçoit trente fois la même note, et trois autres.
            String deH = page(p, q, fond).texte();
            EssaisBadgeHttp.executer(adm, "INSERT INTO \"public\".\"Share\"(\"id\", \"note\", \"owner\", \"with\") SELECT"
                    + " pg_catalog.gen_random_uuid(), n.\"id\", n.\"author\", '" + moi[2] + "' FROM (SELECT * FROM \"public\".\"Note\" WHERE"
                    + " \"author\" = '" + moi[1] + "' ORDER BY \"id\" LIMIT 4) AS n, pg_catalog.generate_series(1, 30) AS k WHERE k = 1 OR"
                    + " n.\"id\" = (SELECT m.\"id\" FROM \"public\".\"Note\" AS m WHERE m.\"author\" = '" + moi[1] + "' ORDER BY m.\"id\" LIMIT 1)");
            String deJ = page(p, qj, "").texte();
            ligne(deH.equals(attendue(adm, moi[0], fond)) && deJ.equals(attendue(adm, moi[2], "")) && deJ.split("\"id\":", -1).length == 5
                    && deJ.endsWith("\"suite\":null}"), "LP17", "les bras d'une regle : une page de H au milieu de 20 000 notes partagees avec"
                    + " lui, et celle de J, avec qui une note est partagee trente fois et trois autres une fois : celles que PostgreSQL ecrit ; J"
                    + " en voit " + (deJ.split("\"id\":", -1).length - 1) + ", sans suite");

            partagesRecus(adm, moi, page, p);

            // LP15 : un verrou de l'administration : la lecture attend, la base l'arrête, le serveur sert encore.
            Hote court = Hote.chargerPourLeBanc(module, new Hote.Options(1000, null, Hote.sha256(Files.readAllBytes(module.resolve(
                    "manifeste.txt")))));
            EssaisBadgeHttp.HOTES.add(court);
            court.ouvrirLaBase(EssaisBadgeHttp.conf(EssaisBadgeHttp.HWEB));
            court.controlerLesRegles(regles);
            court.ouvrirLeBadge(EssaisBadgeHttp.conf(EssaisBadgeHttp.HCLE));
            ByteArrayOutputStream jc = new ByteArrayOutputStream();
            int pc = serveur(court, jc).port();
            EssaisBadgeHttp.Qui qc = EssaisBadgeHttp.session(pc, H, "LP15");
            EssaisBadgeHttp.Reponse bloquee;
            String lb;
            try (Connection v = DriverManager.getConnection(EssaisBadgeHttp.urlDe("postgres")); Statement s = v.createStatement()) {
                v.setAutoCommit(false);
                s.execute("LOCK TABLE \"public\".\"Note\" IN ACCESS EXCLUSIVE MODE");
                bloquee = page(pc, qc, "");
                lb = EssaisBadgeHttp.derniere(jc);
                v.rollback();
            }
            int ensuite = page(pc, qc, "").code();
            ligne(bloquee.code() == 500 && bloquee.ms() < 4000 && !bloquee.texte().contains("lignes") && ensuite == 200, "LP15",
                    "la table verrouillee par une autre connexion, temps maximal 1 000 ms : " + bloquee.dire() + " ; "
                    + lb.substring(lb.indexOf(' ') + 1) + " ; le verrou leve, le meme serveur : " + ensuite);
            court.fermerLaBase();
        } finally {
            h.fermerLaBase();
        }
    }
}
