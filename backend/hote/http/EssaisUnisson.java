import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ce qu'il faut au site Unisson, sans base : la page statique (Vitrine), les lectures sans compte et l'inscription
 * (`--inscriptions`), sur le module compilé d'exemples/unisson/critiques.lg et sur celui de pages.lg. Joué par
 * EssaisHttp, dont ces lignes complètent le bilan. Aucune base n'est ouverte : un compte n'est donc jamais créé
 * ici, et une lecture s'arrête avant la base ; ce que la vraie base en fait est à jouer par hote\base.
 */
final class EssaisUnisson {

    private EssaisUnisson() {
    }

    private static final String GROUPE = "unisson";
    private static final String SECRET = "NE-SORT-JAMAIS";

    private static void ligne(boolean ok, String id, String texte) {
        EssaisHttp.ligne(ok, id, GROUPE, texte);
    }

    static void jouer(Path unisson, Path pages, Path sansBadge, Path travail) throws Exception {
        try {
            Path site = site(travail.resolve("site"));
            laPage(unisson, site);
            pagesRefusees(unisson, travail);
            leCatalogue(unisson, site, travail);
            sansCompte(unisson, pages, travail);
            partDesVisiteurs(unisson);
            filtres(unisson, travail);
            modification(unisson, travail);
            fenetre();
            inscriptionFermee(unisson, sansBadge);
            inscriptionOuverte(unisson);
            caracteres();
        } catch (Exception e) {
            ligne(false, "UN/X", "essai interrompu : " + e.getClass().getSimpleName() + " : " + e.getMessage());
        }
    }

    private static Hote charger(Path module) throws Exception {
        String empreinte = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(
                module.resolve("manifeste.txt"))));
        return Hote.chargerPourLeBanc(module, new Hote.Options(10_000, null, empreinte));
    }

    private static Path site(Path d) throws IOException {
        Files.createDirectories(d.resolve("mouvements"));
        Files.writeString(d.resolve("index.html"), "<!doctype html><title>Unisson</title>");
        Files.writeString(d.resolve("app.js"), "export const a = 1;");
        Files.writeString(d.resolve("mouvements").resolve("jetons.css"), "a{}");
        Files.writeString(d.resolve("icone.svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>");
        // Hors du dossier publié, juste à côté : ce que chaque traversée cherche.
        Files.writeString(d.resolveSibling("secret.html"), SECRET);
        return d;
    }

    /** Un serveur, son journal, et de quoi lui parler. */
    private static final class Service implements AutoCloseable {
        final ByteArrayOutputStream journal = new ByteArrayOutputStream();
        final Serveur serveur;

        Service(Hote h, Vitrine page, Inscriptions inscriptions) throws Exception {
            this(h, page, inscriptions, null);
        }

        Service(Hote h, Vitrine page, Inscriptions inscriptions, Catalogue catalogue) throws Exception {
            PrintStream p = new PrintStream(journal, true, StandardCharsets.UTF_8);
            serveur = Serveur.demarrer(h, 0, p, false, p, new Serveur.Ouvertures(page, inscriptions, catalogue));
        }

        /** La réponse entière, tête comprise. */
        String envoyer(String methodeEtCible, String entetes, String corps) throws IOException {
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), serveur.port()), 2000);
                s.setSoTimeout(20_000);
                OutputStream o = s.getOutputStream();
                o.write((methodeEtCible + " HTTP/1.1\r\nHost: 127.0.0.1:" + serveur.port() + "\r\n" + entetes + "\r\n" + corps)
                        .getBytes(StandardCharsets.UTF_8));
                o.flush();
                return new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            }
        }

        String get(String cible) throws IOException {
            return envoyer("GET " + cible, "", "");
        }

        String inscrire(String corps) throws IOException {
            return envoyer("POST /badge/signup", "Sec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\nContent-Length: "
                    + corps.getBytes(StandardCharsets.UTF_8).length + "\r\n", corps);
        }

        @Override
        public void close() {
            serveur.close();
        }
    }

    private static String cp(int... points) {
        return new String(points, 0, points.length);
    }

    /**
     * UN50 : la règle des caractères d'un texte écrit, sur tout Unicode, comparée aux catégories du JDK ; UN51 : les
     * suites, admises et refusées. La base, par HTTP : UB50.
     */
    private static void caracteres() {
        List<String> faux = new ArrayList<>();
        int refuses = 0;
        for (int c = 0; c <= 0x10FFFF; c++) {
            int genre = Character.getType(c);
            boolean seul = Hote.caractereTrompeur("a" + cp(c) + "a") >= 0;
            refuses += seul ? 1 : 0;
            boolean permis = c == '\t' || c == '\n' || c >= 0x200C && c <= 0x200F || c == 0x061C;
            boolean remplisseur = c == 0x115F || c == 0x1160 || c == 0x3164 || c == 0xFFA0;
            boolean cache = !permis && (genre == Character.CONTROL || genre == Character.FORMAT || genre == Character.LINE_SEPARATOR
                    || genre == Character.PARAGRAPH_SEPARATOR || genre == Character.SURROGATE || remplisseur || (c & 0xFFFE) == 0xFFFE);
            boolean visible = permis || !remplisseur && (Character.isLetterOrDigit(c) || Character.isSpaceChar(c)
                    && genre == Character.SPACE_SEPARATOR || genre >= Character.DASH_PUNCTUATION && genre <= Character.OTHER_SYMBOL
                    || genre == Character.INITIAL_QUOTE_PUNCTUATION || genre == Character.FINAL_QUOTE_PUNCTUATION);
            if (genre != Character.UNASSIGNED && (cache && !seul || visible && !cache && seul) && faux.size() < 10) {
                faux.add(String.format("U+%04X", c));
            }
        }
        ligne(faux.isEmpty() && refuses > 2_048, "UN50", "les 1 114 112 points de code, un a un : " + refuses + " refuses, dont toute"
                + " commande, tout caractere de format, tout separateur de ligne ; toute lettre, tout chiffre, toute ponctuation"
                + " admis ; faux : " + faux);
        faux.clear();
        String[] admis = {"", "Une \u0153uvre d'\u00E9t\u00E9.\n\tFin", "e\u0301", cp(0x645, 0x6CC, 0x200C, 0x62E, 0x648), "\u200Fabc\u200E (x)",
            cp(0x1F469, 0x200D, 0x2764, 0xFE0F, 0x200D, 0x1F468), cp('1', 0xFE0F, 0x20E3), cp(0x845B, 0xE0100), cp(0x2139, 0xFE0F),
            "a\u0301\u0302\u0303\u0304", cp(0x1820, 0x180B), "\u200D \u200D"};
        String[] refusesEux = {"a\u202Eb", "a\u2066b\u2069", "a\u200Bb", "a\u00ADb", "\uFEFFa", "a\u2060b", "a\rb", "a\r\nb", "a\u0007",
            "a\u001B[31m", "a\u0085b", "a\u2028b", "a\u200D\u200Db", "a\u200E\u0301\u200Fb", "a\u0301\u0302\u0303\u0304\u0305", "a\uFE0F",
            " \uFE0F", "\u2764\uFE0F\uFE0F", "a" + cp(0xE0100), cp(0x845B, 0xE0100, 0xE0101), "\uFE0F", "a\u180B", cp(0x1F3F4, 0xE0067),
            "a\u3164b", "a\u034Fb", "a\uFFFF", "a\uD800"};
        for (String x : admis) {
            if (Hote.caractereTrompeur(x) >= 0) {
                faux.add("refuse : " + Hote.texte(x));
            }
        }
        for (String x : refusesEux) {
            if (Hote.caractereTrompeur(x) < 0) {
                faux.add("admis : " + Hote.texte(x));
            }
        }
        ligne(faux.isEmpty(), "UN51", admis.length + " textes admis (accents, persan, texte de droite a gauche, emojis composes,"
                + " variantes d'ideogrammes et mongoles), " + refusesEux.length + " refuses (sens force, largeur nulle, commandes,"
                + " invisibles de suite, signes empiles, selecteurs mal places) ; faux : " + faux);
    }

    private static int code(String reponse) {
        return reponse.startsWith("HTTP/1.1 ") ? Integer.parseInt(reponse.substring(9, 12)) : -1;
    }

    // ------------------------------------------------------------------ la page

    /** UN01 : les fichiers, leur type, leur CSP ; UN02 : tout ce qui n'est pas exactement une adresse de la table. */
    private static void laPage(Path module, Path site) throws Exception {
        try (Service s = new Service(charger(module), Vitrine.lire(site), null)) {
            List<String> faux = new ArrayList<>();
            String[][] justes = {{"/", "text/html; charset=utf-8", "<title>Unisson"}, {"/index.html", "text/html; charset=utf-8",
                "<title>Unisson"}, {"/app.js", "text/javascript; charset=utf-8", "export"}, {"/app.js?v=2",
                "text/javascript; charset=utf-8", "export"}, {"/mouvements/jetons.css", "text/css; charset=utf-8", "a{}"},
                {"/icone.svg", "image/svg+xml", "<svg"}};
            for (String[] c : justes) {
                String r = s.get(c[0]);
                if (code(r) != 200 || !r.contains("\r\nContent-Type: " + c[1] + "\r\n") || !r.contains(c[2]) || !r.contains(
                        "script-src 'self'; style-src 'self'") || !r.contains("frame-ancestors 'none'; require-trusted-types-for"
                        + " 'script'") || !r.contains("X-Content-Type-Options: nosniff") || r.contains("Set-Cookie")) {
                    faux.add(c[0] + " : " + r);
                }
            }
            String json = s.get("/rien");
            boolean etanche = code(json) == 404 && json.contains("Content-Security-Policy: default-src 'none'; frame-ancestors"
                    + " 'none'\r\n") && json.contains("Content-Type: application/json");
            ligne(faux.isEmpty() && etanche, "UN01", justes.length + " adresses de la page : 200, leur type, la CSP de la page ; une"
                    + " reponse JSON garde la sienne (" + etanche + ") ; faux : " + faux);
            faux.clear();
            String[] mauvaises = {"/../secret.html", "/%2e%2e/secret.html", "/..%2fsecret.html", "/mouvements/../../secret.html",
                "/mouvements/..%5c..%5csecret.html", "/..\\secret.html", "//secret.html", "/./index.html", "/INDEX.HTML", "/index.html/",
                "/index.html%00", "/index.html::$DATA", "/index.html.", "/mouvements", "/mouvements/", "/app%2ejs", "/secret.html"};
            for (String m : mauvaises) {
                String r = s.get(m);
                if (code(r) != 404 && code(r) != 400 || r.contains(SECRET)) {
                    faux.add(m + " : " + r);
                }
            }
            String corps = s.envoyer("GET /index.html", "Content-Length: 1\r\n", "x");
            String poste = s.envoyer("POST /index.html", "Sec-Fetch-Site: same-origin\r\n", "");
            String ailleurs = s.envoyer("GET /index.html", "Sec-Fetch-Site: cross-site\r\n", "");
            ligne(faux.isEmpty() && code(corps) == 400 && code(poste) == 404 && code(ailleurs) == 403, "UN02", mauvaises.length
                    + " adresses qui n'y sont pas mot pour mot (traversees, codages, casse, flux NTFS) : 404 ou 400 ; un corps "
                    + code(corps) + ", un POST " + code(poste) + ", un autre site " + code(ailleurs) + " ; faux : " + faux);
        }
    }

    private static String refus(Path dossier) {
        try {
            Vitrine.lire(dossier);
            return "ACCEPTE";
        } catch (Hote.Refuse e) {
            return e.getMessage();
        }
    }

    /** UN03 : un dossier dont un seul fichier n'est pas publiable : le serveur ne démarre pas. */
    private static void pagesRefusees(Path module, Path travail) throws Exception {
        Path racine = travail.resolve("sites-refuses");
        List<String> faux = new ArrayList<>();
        String[][] cas = {{".env", "nom refuse"}, {".git/config.html", "nom refuse"}, {"base.sql", "extension refusee"},
            {"LISEZMOI", "extension refusee"}, {"a b.html", "nom refuse"}, {"a%2e.html", "nom refuse"},
            {"a/b/c/d/e/f/g/h/i/j.html", "trop profonds"}, {"badge/faux.html", "aussi l'adresse d'une route"}};
        for (int k = 0; k < cas.length; k++) {
            Path d = racine.resolve("r" + k);
            Path f = d.resolve(cas[k][0]);
            Files.createDirectories(f.getParent());
            Files.writeString(d.resolve("index.html"), "x");
            Files.writeString(f, SECRET);
            String dit = refus(d);
            if (dit.equals("ACCEPTE")) {
                try (Service s = new Service(charger(module), Vitrine.lire(d), null)) {
                    dit = "SERVI " + s.serveur.port();
                } catch (Hote.Refuse e) {
                    dit = e.getMessage();
                }
            }
            if (!dit.contains(cas[k][1]) || dit.contains(SECRET)) {
                faux.add(cas[k][0] + " : " + dit);
            }
        }
        Path gros = Files.createDirectories(racine.resolve("gros"));
        Files.writeString(gros.resolve("index.html"), "x");
        Files.write(gros.resolve("a.png"), new byte[(int) Vitrine.OCTETS_MAX]);
        Path nombreux = Files.createDirectories(racine.resolve("nombreux"));
        for (int k = 0; k <= Vitrine.FICHIERS_MAX; k++) {
            Files.writeString(nombreux.resolve("f" + k + ".js"), "");
        }
        Path vide = Files.createDirectories(racine.resolve("vide"));
        String sansAccueil = refus(vide);
        boolean bornes = refus(gros).contains("octets en tout") && refus(nombreux).contains("fichiers") && sansAccueil.contains(
                "index.html") && refus(racine.resolve("absent")).contains("illisible");
        // Une jonction (aucun droit particulier sous Windows) vers un dossier publiable : refusée quand même.
        Path lie = Files.createDirectories(racine.resolve("lie"));
        Files.writeString(lie.resolve("index.html"), "x");
        Path lien = lie.resolve("lien");
        Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", lien.toString(), vide.toString()).redirectErrorStream(true)
                .start();
        p.getInputStream().readAllBytes();
        boolean faite = p.waitFor() == 0;
        String jonction = faite ? refus(lie) : "jonction pas creee";
        if (faite) {
            Files.delete(lien);
        }
        ligne(faux.isEmpty() && bornes && jonction.contains("lien ou jonction refuses"), "UN03", cas.length + " dossiers dont un"
                + " fichier n'est pas publiable, et les bornes (" + bornes + ") : refuses en entier ; une jonction : " + jonction
                + " ; faux : " + faux);
    }

    // ------------------------------------------------------------------ les lectures du catalogue

    /** Un faux serveur de catalogue : il garde chaque demande, mot pour mot, et rend `reponse`, ou se tait si elle est null. */
    private static final class FauxCatalogue implements AutoCloseable {
        final java.net.ServerSocket ecoute = new java.net.ServerSocket(0, 50, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}));
        final List<String> vues = java.util.Collections.synchronizedList(new ArrayList<>());
        volatile String reponse;

        FauxCatalogue() throws IOException {
            Thread f = new Thread(() -> {
                List<Socket> muettes = new ArrayList<>();
                while (true) {
                    try {
                        Socket s = ecoute.accept();
                        StringBuilder lue = new StringBuilder();
                        while (lue.indexOf("\r\n\r\n") < 0) {
                            lue.append((char) s.getInputStream().read());
                        }
                        vues.add(lue.toString());
                        if (reponse == null) {
                            muettes.add(s);
                            continue;
                        }
                        s.getOutputStream().write(reponse.getBytes(StandardCharsets.UTF_8));
                        s.close();
                    } catch (IOException e) {
                        if (ecoute.isClosed()) {
                            return;
                        }
                    }
                }
            }, "faux-catalogue");
            f.setDaemon(true);
            f.start();
        }

        static String juste(String corps) {
            return "HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nSet-Cookie: a=b\r\nX-A: " + SECRET
                    + "\r\nContent-Length: " + corps.getBytes(StandardCharsets.UTF_8).length + "\r\n\r\n" + corps;
        }

        @Override
        public void close() throws IOException {
            ecoute.close();
        }
    }

    /**
     * UN20 : ce qui part et ce qui revient ; UN21 : ce qui reste refusé, sans qu'aucune demande ne parte ; UN22 : un
     * serveur de catalogue absent, muet, ou qui répond autre chose ; UN23 : les démarrages refusés.
     */
    private static void leCatalogue(Path module, Path site, Path travail) throws Exception {
        List<String> faux = new ArrayList<>();
        try (FauxCatalogue f = new FauxCatalogue();
                Service s = new Service(charger(module), Vitrine.lire(site), null, new Catalogue(f.ecoute.getLocalPort(), 700));
                Service sans = new Service(charger(module), Vitrine.lire(site), null)) {
            String corps = "{\"titre\":\"Rash\u014Dmon\"}";
            f.reponse = FauxCatalogue.juste(corps);
            String[] justes = {"/api/etat", "/api/accueil", "/api/oeuvres?recherche=kurosawa%20a&page=2", "/api/oeuvres/Q135465",
                "/api/oeuvres/Q135465/synthese"};
            for (String a : justes) {
                f.vues.clear();
                String r = s.envoyer("GET " + a, "Cookie: __Host-badge=" + SECRET + "\r\nBadge-Jeton: " + SECRET + "\r\nSec-Fetch-Site:"
                        + " same-origin\r\nX-Autre: " + SECRET + "\r\n", "");
                String attendue = "GET " + a + " HTTP/1.1\r\nHost: 127.0.0.1:" + f.ecoute.getLocalPort()
                        + "\r\nAccept: application/json\r\nConnection: close\r\n\r\n";
                if (code(r) != 200 || !r.endsWith("\r\n\r\n" + corps) || r.contains(SECRET) || r.contains("Set-Cookie") || !r.contains(
                        "Content-Security-Policy: default-src 'none'; frame-ancestors 'none'\r\n") || !f.vues.equals(List.of(attendue))) {
                    faux.add(a + " : " + r + " ; parti : " + f.vues);
                }
            }
            String j = s.journal.toString(StandardCharsets.UTF_8);
            boolean journal = j.contains(" GET /api/oeuvres/:q/synthese 200 catalogue ") && !j.contains("kurosawa") && !j.contains(SECRET);
            ligne(faux.isEmpty() && journal, "UN20", justes.length + " lectures du catalogue : une demande neuve part, sans cookie, sans"
                    + " jeton, sans aucun en-tete du client ; le corps revient avec les en-tetes de l'hote ; ni recherche ni valeur au"
                    + " journal (" + journal + ") ; faux : " + faux);

            faux.clear();
            f.vues.clear();
            String meme = "Sec-Fetch-Site: same-origin\r\n";
            String[][] refusees = {{"GET /api", "", "404"}, {"GET /api/", "", "404"}, {"GET /api/etat/", "", "404"}, {"GET /API/etat", "", "404"},
                {"GET /api/oeuvres/Q0", "", "404"}, {"GET /api/oeuvres/Q1/../../x", "", "404"}, {"GET /api/oeuvres/Q1%2e", "", "404"},
                {"GET /api/oeuvres/Q1234567890123", "", "404"}, {"GET /api/autre", "", "404"}, {"GET /api/oeuvres/Q1/synthese/x", "", "404"},
                {"GET /x/api/etat", "", "404"}, {"GET //api/etat", "", "404"}, {"GET http://127.0.0.1/api/etat", "", "400"},
                {"POST /api/etat", meme, "404"}, {"PATCH /api/oeuvres/Q1", meme, "404"}, {"DELETE /api/oeuvres/Q1", meme, "404"},
                {"PUT /api/etat", meme, "405"}, {"HEAD /api/etat", "", "405"}, {"GET /api/etat", "Sec-Fetch-Site: cross-site\r\n", "403"},
                {"GET /api/etat", "Sec-Fetch-Site: same-site\r\n", "403"}, {"GET /api/etat", "Origin: http://127.0.0.1:1\r\n", "403"},
                {"GET /api/etat", "Host: 127.0.0.1:1\r\n", "400"}, {"GET /api/etat", "Content-Length: 0\r\n", "400"},
                {"GET /api/etat", "Transfer-Encoding: chunked\r\n", "400"},
                {"GET /api/oeuvres?recherche=" + "a".repeat(Catalogue.CIBLE_MAX), "", "414"}};
            for (String[] c : refusees) {
                int vu = code(s.envoyer(c[0], c[1], ""));
                if (vu != Integer.parseInt(c[2])) {
                    faux.add(c[0].substring(0, Math.min(40, c[0].length())) + " " + c[1].trim() + " : " + vu);
                }
            }
            int ferme = code(sans.get("/api/etat"));
            ligne(faux.isEmpty() && f.vues.isEmpty() && ferme == 404, "UN21", refusees.length + " demandes hors des cinq formes, d'une"
                    + " autre methode, d'une autre origine, avec un corps ou trop longues : refusees, et " + f.vues.size()
                    + " demande partie ; sans l'option : " + ferme + " ; faux : " + faux);

            faux.clear();
            String bon = FauxCatalogue.juste(corps);
            String[][] pannes = {{null, "503"}, {"", "503"}, {"n'importe quoi\r\n\r\n", "503"}, {bon.replace("200 OK", "302 Found"), "503"},
                {bon.replace("200 OK", "500 Non"), "503"}, {bon.replace("application/json", "text/html"), "503"},
                {bon.replace("Content-Length: ", "Content-Length: 9"), "503"}, {bon.replace("Content-Length: ", "Content-Length: -"), "503"},
                {bon.replace("Content-Length: ", "X-Longueur: "), "503"}, {bon.replace("X-A: ", "Content-Length: 3\r\nX-A: "), "503"},
                {bon.replace("X-A: ", "Transfer-Encoding: chunked\r\nX-A: "), "503"}, {bon.replace("Content-Length: ", "Content-Length: 9999999"), "503"},
                {bon.replace(SECRET, "a".repeat(9000)), "503"}, {bon.replace("200 OK", "404 Non"), "404"}, {bon.replace("200 OK", "400 Non"), "400"},
                {bon.replace("200 OK", "429 Non").replace("X-A: ", "Retry-After: 2\r\nX-A: "), "429"},
                {bon.replace("200 OK", "429 Non").replace("X-A: ", "Retry-After: demain\r\nX-A: "), "429"}};
            for (int k = 0; k < pannes.length; k++) {
                f.reponse = pannes[k][0];
                long debut = System.nanoTime();
                String r = s.get("/api/etat");
                long ms = (System.nanoTime() - debut) / 1_000_000;
                boolean sien = r.contains("{\"erreur\":") && !r.contains("titre") && !r.contains(SECRET);
                if (code(r) != Integer.parseInt(pannes[k][1]) || !sien || ms > 5_000 || r.contains("Retry-After: 2\r\n") != (k == 15)
                        || r.contains("demain")) {
                    faux.add(k + " en " + ms + " ms : " + r);
                }
            }
            f.ecoute.close();
            int absent = code(s.get("/api/etat"));
            int page = code(s.get("/"));
            ligne(faux.isEmpty() && absent == 503 && page == 200, "UN22", pannes.length + " reponses du serveur du catalogue, muet, coupe,"
                    + " d'un autre type, trop longues ou en erreur : le message de l'hote, jamais le sien ; absent : " + absent
                    + ", la page alors : " + page + " ; faux : " + faux);
        }
        List<String> dits = new ArrayList<>();
        Path cachee = Files.createDirectories(travail.resolve("site-api").resolve("api"));
        Files.writeString(cachee.resolveSibling("index.html"), "x");
        Files.writeString(cachee.resolve("a.html"), "x");
        for (Path p : new Path[] {null, cachee.getParent()}) {
            try (Service s = new Service(charger(module), p == null ? null : Vitrine.lire(p), null, new Catalogue(1024))) {
                dits.add("SERVI " + s.serveur.port());
            } catch (Hote.Refuse e) {
                dits.add(e.getMessage());
            }
        }
        int libre;
        try (java.net.ServerSocket s = new java.net.ServerSocket(0, 1, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}))) {
            libre = s.getLocalPort();
        }
        PrintStream nul = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
        try (Serveur v = Serveur.demarrer(charger(module), libre, nul, false, nul, new Serveur.Ouvertures(Vitrine.lire(site), null,
                new Catalogue(libre)))) {
            dits.add("SERVI " + v.port());
        } catch (Hote.Refuse e) {
            dits.add(e.getMessage());
        }
        try {
            dits.add("ADMIS " + new Catalogue(80).port());
        } catch (IllegalArgumentException e) {
            dits.add(e.getMessage());
        }
        ligne(dits.get(0).contains("ne sert qu'a une page") && dits.get(1).contains("adresse du catalogue") && dits.get(2).contains(
                "lui-meme") && dits.get(3).contains("1024"), "UN23", "demarrages refuses : sans page, une page qui a un dossier api, son"
                + " propre port, un port privilegie : " + dits);
    }

    // ------------------------------------------------------------------ les lectures sans compte

    /** UN04 : ce que le module rend, et ce que le serveur dit sans base ; UN05 : un manifeste qui ouvrirait une table cachée. */
    private static void sansCompte(Path unisson, Path pages, Path travail) throws Exception {
        Hote h = charger(unisson);
        UUID cle = new UUID(1, 2);
        long posee = 1_798_329_600L;
        Object[] critique = {cle, new UUID(3, 4), new UUID(5, 6), 0L, 8L, 7L, 0L, 9L, 10L, "", "", "x".repeat(200), false, posee, 0L};
        Hote.Issue i = h.pageSurDesLignes("GET /critiques", new byte[0], (q, apres) -> List.<Object[]>of(critique));
        String vu = i.genre().equals("rend") ? new String(i.octets(), StandardCharsets.UTF_8) : i.dire();
        String connectee = h.lireSansCompte("POST /critiques", new byte[0]).issue().dire();
        String sert;
        try (Service s = new Service(h, null, null)) {
            sert = code(s.get("/critiques")) + " " + code(s.envoyer("GET /critiques", "Cookie: __Host-badge=" + "Q".repeat(43)
                    + "\r\n", "")) + " " + code(s.envoyer("GET /critiques", "Content-Length: 1\r\n", "x"));
        }
        ligne(vu.contains("\"divulgache\":false,\"posee\":" + posee + ",\"modifiee\":0}") && !vu.contains("email") && connectee.contains(
                "pas une route sans `connected`") && sert.equals("501 501 400"), "UN04", "GET /critiques, sans compte : le module"
                + " rend la page, `posee` et `modifiee` comprises ; sans --empreinte-des-regles, avec ou sans cookie, puis avec un corps : " + sert
                + " ; une route `connected` par cette porte : " + connectee);
        // pages.lg : /notes (publique ou a moi) et /etiquettes (always) sont `connected`. Un manifeste qui dirait l'une sans
        // compte : la première est refusée au chargement, la seconde admise.
        String[] dits = new String[2];
        String[] routes = {"GET /notes", "GET /etiquettes"};
        for (int k = 0; k < 2; k++) {
            Path d = Files.createDirectories(travail.resolve("sans-compte-" + k));
            for (String f : new String[] {"module.wasm", "schema.sql"}) {
                Files.write(d.resolve(f), Files.readAllBytes(pages.resolve(f)));
            }
            StringBuilder m = new StringBuilder();
            for (String l : Files.readString(pages.resolve("manifeste.txt")).split("\n")) {
                boolean sienne = l.startsWith("route\t" + routes[k] + "\t") || l.startsWith("lecture\t" + routes[k] + "\t");
                m.append(sienne ? l.replace("\tconnecte", "\tanonyme") : l).append('\n');
            }
            Files.writeString(d.resolve("manifeste.txt"), m);
            try {
                charger(d);
                dits[k] = "ACCEPTE";
            } catch (Hote.Refuse e) {
                dits[k] = e.getMessage();
            }
        }
        ligne(dits[0].contains("se lit sans compte") && dits[1].equals("ACCEPTE"), "UN05", "un manifeste qui ouvre sans compte une"
                + " table a lignes cachees : " + dits[0] + " ; une table publique : " + dits[1]);
    }

    /**
     * UN11 à UN13, les lectures filtrées sans base : UN11, l'adresse et son segment (mal écrit : UB11) ; UN12, des
     * manifestes hostiles ; UN13, une base qui rendrait la ligne d'un autre, et l'export direct, qui ne rend rien.
     */
    private static void filtres(Path module, Path travail) throws Exception {
        Hote h = charger(module);
        String u = "0000000a-0000-4000-8000-00000000000b";
        String par = "GET /oeuvres/:oeuvre/critiques";
        String[][] adresses = {{"GET /oeuvres/" + u + "/critiques", par}, {"GET /comptes/" + u + "/profil", "GET /comptes/:compte/profil"},
            {"GET /oeuvres//critiques", null}, {"GET /oeuvres/critiques", null}, {"GET /oeuvres/" + u + "/x/critiques", null},
            {"GET /oeuvres/" + u + "/critiques/", null}, {"GET /oeuvres/" + u, null}, {"GET /oeuvres/" + u + "/critique", null},
            {"POST /oeuvres/" + u + "/critiques", null}, {"GET /comptes/" + u + "/critiques", null}, {"GET /comptes/" + u + "/profil/x", null}};
        List<String> faux = new ArrayList<>();
        for (String[] a : adresses) {
            Hote.Cible c = h.cibleDe(a[0]);
            if (a[1] == null ? c != null : c == null || !c.nom().equals(a[1]) || !c.segment().equals(u)) {
                faux.add(a[0] + " -> " + c);
            }
        }
        String http;
        try (Service s = new Service(h, null, null)) {
            http = code(s.get("/oeuvres/" + u + "/critiques")) + " " + code(s.get("/oeuvres/ABC/critiques")) + " " + code(s.get("/oeuvres//critiques"))
                    + " " + code(s.get("/moi/critiques"));
        }
        ligne(faux.isEmpty() && http.equals("501 501 404 403"), "UN11", adresses.length + " adresses, chacune a sa route et son segment, ou"
                + " aucune ; par HTTP, sans --empreinte-des-regles : " + http + " ; faux : " + faux);

        String m = Files.readString(module.resolve("manifeste.txt"));
        String f = m.lines().filter(l -> l.startsWith("filtre\t" + par)).findFirst().orElseThrow();
        String moi = m.lines().filter(l -> l.startsWith("filtre\tGET /moi/critiques")).findFirst().orElseThrow();
        String[][] hostiles = {
            {"la requete sans son filtre", m.replace(f, f.replace(" AND (\"oeuvre\") <= (?)", ""))},
            {"un autre champ que le texte", m.replace(f, f.replace("\toeuvre\t:oeuvre\t", "\tauteur\t:oeuvre\t"))},
            {"me sur une route sans compte", m.replace(f, f.replace("\toeuvre\t:oeuvre\t", "\toeuvre\tme\t"))},
            {"un filtre par l'uuid du chemin au lieu de me", m.replace(moi, moi.replace("\tme\t", "\t:auteur\t"))},
            {"la ligne filtre retiree, route a parametre", m.replace(f + "\n", "")},
            {"deux fois la meme", m.replace(f, f + "\n" + f)},
            {"dans un autre ordre", m.replace(f + "\n", "").replace(moi, moi + "\n" + f)},
            {"d'une route qui n'existe pas", m.replace(f, f.replace(par, "GET /oeuvres/:oeuvre/autres"))},
            {"un parametre d'un autre type", m.replace("route\t" + par + "\toeuvre:Ref<Oeuvre>", "route\t" + par + "\toeuvre:Ref<User>")},
            {"une adresse commune a deux routes", m.replace("GET /moi/critiques", "GET /comptes/tous/profil".replace("tous/profil", "x/profil"))},
        };
        List<String> admis = new ArrayList<>();
        StringBuilder dits = new StringBuilder();
        int k = 0;
        for (String[] x : hostiles) {
            Path d = Files.createDirectories(travail.resolve("filtre-" + k++));
            for (String n : new String[] {"module.wasm", "schema.sql"}) {
                Files.write(d.resolve(n), Files.readAllBytes(module.resolve(n)));
            }
            Files.writeString(d.resolve("manifeste.txt"), x[1]);
            try {
                charger(d);
                admis.add(x[0]);
            } catch (Hote.Refuse e) {
                dits.append(x[1].equals(m) ? "INCHANGE " : "").append(e.getMessage().length() > 90 ? e.getMessage().substring(0, 90)
                        : e.getMessage()).append(" | ");
            }
        }
        ligne(admis.isEmpty() && !dits.toString().contains("INCHANGE"), "UN12", hostiles.length + " manifestes changes, refuses au chargement ;"
                + " admis : " + admis + " ; " + dits);

        UUID a = new UUID(7, 7);
        UUID b = new UUID(8, 8);
        Hote.Filtre filtre = new Hote.Filtre("GET /x", "auteur", 1, true, null, null);
        String refus;
        try {
            Hote.controlerLeFiltre(List.<Object[]>of(new Object[] {b, a}, new Object[] {a, b}), filtre, a);
            refus = "rendue";
        } catch (RuntimeException e) {
            refus = e.getMessage();
        }
        int justes = Hote.controlerLeFiltre(List.<Object[]>of(new Object[] {b, a}, new Object[] {a, a}), filtre, a).size();
        ligne(refus.contains("ne passe pas le filtre") && justes == 2, "UN13", "la base rend une ligne d'un autre : " + refus + " ; les"
                + " siennes : " + justes);
    }

    /**
     *  UN14, UN15, la modification sans base : UN14, l'adresse, la méthode, la session ; UN15, des manifestes
     *  hostiles.
     */
    private static void modification(Path module, Path travail) throws Exception {
        Hote h = charger(module);
        String u = "0000000a-0000-4000-8000-00000000000b";
        String route = "PATCH /critiques/:id";
        String http;
        String allow;
        try (Service s = new Service(h, null, null)) {
            String o = "Sec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\nContent-Length: 2\r\n";
            http = code(s.envoyer("PATCH /critiques/" + u, o, "{}")) + " " + code(s.envoyer("PATCH /critiques/" + u, "Content-Length: 2\r\n", "{}"))
                    + " " + code(s.envoyer("PATCH /critiques", o, "{}")) + " " + code(s.envoyer("PATCH /profils/" + u, o, "{}")) + " "
                    + code(s.envoyer("PUT /critiques/" + u, o, "{}"));
            allow = s.envoyer("PUT /critiques/" + u, o, "{}").lines().filter(l -> l.startsWith("Allow: ")).findFirst().orElse("aucun");
        }
        Hote.Cible c = h.cibleDe("PATCH /critiques/" + u);
        Hote.Cible d = h.cibleDe("DELETE /critiques/" + u);
        boolean chacune = c != null && c.nom().equals(route) && c.segment().equals(u) && d != null && d.nom().equals("DELETE /critiques/:id")
                && h.modifieParChemin(route) && !h.supprimeParChemin(route) && !h.modifieParChemin(d.nom()) && h.supprimeParChemin(d.nom());
        ligne(http.equals("401 403 404 404 405") && allow.equals("Allow: GET, POST, PATCH, DELETE") && chacune, "UN14", "PATCH sans session, sans"
                + " origine, sans cle, sur une table sans modification, puis PUT : " + http + " ; " + allow + " ; la meme adresse, deux methodes, deux"
                + " routes : " + chacune);

        String m = Files.readString(module.resolve("manifeste.txt"));
        String e = m.lines().filter(l -> l.startsWith("ecriture\t" + route)).findFirst().orElseThrow();
        String r = m.lines().filter(l -> l.startsWith("route\t" + route)).findFirst().orElseThrow();
        String[] f = e.split("\t");
        String[][] hostiles = {
            {"la requete sans son WHERE", m.replace(e, e.replace(" WHERE \"id\" = ?", ""))},
            {"la requete sans l'heure", m.replace(e, e.replaceFirst(", \"modifiee\" = pg_catalog.floor.*bigint", ""))},
            {"une autre table dans la requete", m.replace(e, e.replace("UPDATE ONLY \"public\".\"Critique\"", "UPDATE ONLY \"public\".\"Profil\""))},
            {"l'auteur parmi les colonnes", m.replace(e, e.replace("\tid:Id,", "\tid:Id,auteur:Ref<User>,").replace(" SET ", " SET \"auteur\" = ?, "))},
            {"la date nommee autrement", m.replace(e, e.replace("\tmodifiee\t", "\tposee\t"))},
            {"la date non nommee", m.replace(e, e.replace("\tmodifiee\t", "\t-\t"))},
            {"la cle seule et la date", m.replace(e, e.replace(f[3], "id:Id,modifiee:Int").replaceFirst(" SET .*, \"modifiee\"", " SET \"modifiee\""))},
            {"une creation sous PATCH", m.replace(e, e.replace("Critique.update", "Critique.create"))},
            {"une suppression sous PATCH", m.replace(e, e.replace("Critique.update", "Critique.delete"))},
            {"un plafond plus grand", m.replace(e, e.replace("\t" + f[5] + "\t", "\t" + (Integer.parseInt(f[5]) + 1) + "\t"))},
            {"la route sans compte", m.replace(r, r.replace("\tconnecte", "\tanonyme"))},
            {"la route sans sa cle dans le chemin", m.replace(route, "PATCH /critiques")},
            {"la cle d'une autre table", m.replace(r, r.replace("id:Ref<Critique>", "id:Ref<Oeuvre>"))},
            {"la ligne ecriture retiree", m.replace(e + "\n", "")},
            {"sous POST", m.replace(route, "POST /critiques/:id")},
        };
        List<String> admis = new ArrayList<>();
        StringBuilder dits = new StringBuilder();
        int k = 0;
        for (String[] x : hostiles) {
            Path dossier = Files.createDirectories(travail.resolve("modification-" + k++));
            for (String n : new String[] {"module.wasm", "schema.sql"}) {
                Files.write(dossier.resolve(n), Files.readAllBytes(module.resolve(n)));
            }
            Files.writeString(dossier.resolve("manifeste.txt"), x[1]);
            try {
                charger(dossier);
                admis.add(x[0]);
            } catch (Hote.Refuse z) {
                dits.append(x[1].equals(m) ? "INCHANGE " : "").append(x[0]).append(" : ").append(z.getMessage().length() > 110 ? z.getMessage()
                        .substring(0, 110) : z.getMessage()).append(" | ");
            }
        }
        ligne(admis.isEmpty() && !dits.toString().contains("INCHANGE") && dits.toString().contains("change la reference auteur"), "UN15", hostiles.length + " manifestes de modification changes, refuses au"
                + " chargement ; admis : " + admis + " ; " + dits);
    }

    /** UN06 : la part des visiteurs : VISITEURS à la fois, VISITEURS_EN_ATTENTE une seconde au plus, les autres renvoyés. */
    private static void partDesVisiteurs(Path module) throws Exception {
        Hote h = charger(module);
        CountDownLatch relache = new CountDownLatch(1);
        AtomicInteger dedans = new AtomicInteger();
        AtomicInteger occupes = new AtomicInteger();
        Hote.PageServie rendue = new Hote.PageServie(Hote.Issue.de("rend", "essai").en(0), 0);
        List<Thread> fils = new ArrayList<>();
        int n = Hote.VISITEURS + Hote.VISITEURS_EN_ATTENTE;
        for (int k = 0; k < n; k++) {
            Thread f = new Thread(() -> {
                Hote.PageServie p = h.enVisiteur(() -> {
                    dedans.incrementAndGet();
                    try {
                        relache.await(20, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return rendue;
                });
                occupes.addAndGet(p.issue().genre().equals("occupe") ? 1 : 0);
            });
            fils.add(f);
            f.start();
        }
        Thread.sleep(300);
        long debut = System.nanoTime();
        String enTrop = h.enVisiteur(() -> rendue).issue().genre();
        long ms = (System.nanoTime() - debut) / 1_000_000;
        Thread.sleep(Hote.ATTENTE_D_UN_VISITEUR + 500);
        int joues = dedans.get();
        int renvoyes = occupes.get();
        relache.countDown();
        for (Thread f : fils) {
            f.join(5000);
        }
        String apres = h.enVisiteur(() -> rendue).issue().genre();
        ligne(joues == Hote.VISITEURS && renvoyes == Hote.VISITEURS_EN_ATTENTE && enTrop.equals("occupe") && ms < 200 && apres
                .equals("rend") && Hote.VISITEURS < Hote.APPELS && n < Serveur.LECTEURS, "UN06", (n + 1) + " lectures sans compte"
                + " lentes a la fois : " + joues + " jouees, " + renvoyes + " renvoyees apres une seconde, la suivante tout de suite"
                + " (" + enTrop + " en " + ms + " ms) ; il reste toujours " + (Hote.APPELS - Hote.VISITEURS) + " appels et "
                + (Serveur.LECTEURS - n) + " lecteurs aux comptes ; ensuite : " + apres);
    }

    // ------------------------------------------------------------------ l'inscription

    /** UN07 : la borne elle-même, sous une horloge donnée. */
    private static void fenetre() {
        long[] t = {0};
        Inscriptions i = new Inscriptions(() -> t[0]);
        int admises = 0;
        for (int k = 0; k < 1000; k++) {
            if (i.commencer()) {
                admises++;
                i.finir(false);
            }
            t[0] += 1000;
        }
        t[0] = 3_599_999;
        boolean avant = i.commencer();
        t[0] = 3_600_000;
        boolean apres = i.commencer();
        boolean deux = i.commencer();
        i.finir(true);
        boolean rendue = i.commencer();
        ligne(admises == Inscriptions.PAR_HEURE && !avant && apres && !deux && rendue, "UN07", "1 000 inscriptions en rafale : "
                + admises + " admises ; une milliseconde avant l'heure : " + avant + ", a l'heure : " + apres + " ; une seconde en"
                + " meme temps : " + deux + " ; une place rendue (forme refusee) resert : " + rendue);
    }

    /** UN08 : sans l'option, l'adresse n'existe pas ; sans badge, l'option est refusée. */
    private static void inscriptionFermee(Path module, Path sansBadge) throws Exception {
        String juste = "{\"email\":\"a@b.fr\",\"password\":\"" + "m".repeat(15) + "\"}";
        int ferme;
        try (Service s = new Service(charger(module), null, null)) {
            ferme = code(s.inscrire(juste));
        }
        String dit;
        try (Service s = new Service(charger(sansBadge), null, new Inscriptions())) {
            dit = "SERVI " + s.serveur.port();
        } catch (Hote.Refuse e) {
            dit = e.getMessage();
        }
        ligne(ferme == 404 && dit.contains("aucun compte"), "UN08", "sans --inscriptions : " + ferme + " ; avec, sur un module sans"
                + " badge : " + dit);
    }

    /** UN09 : les refus qui ne comptent pas ; UN10 : la rafale par HTTP, et rien du corps au journal. */
    private static void inscriptionOuverte(Path module) throws Exception {
        try (Service s = new Service(charger(module), null, new Inscriptions())) {
            String passe = "motdepasse-" + SECRET;
            String juste = "{\"email\":\"a@b.fr\",\"password\":\"" + passe + "\"}";
            String type = "Content-Type: application/json\r\nContent-Length: " + juste.length() + "\r\n";
            int[] codes = {code(s.envoyer("POST /badge/signup", type, juste)),
                code(s.envoyer("POST /badge/signup", "Origin: http://mechant.example\r\n" + type, juste)),
                code(s.envoyer("POST /badge/signup", "Sec-Fetch-Site: same-origin\r\nContent-Type: text/plain\r\nContent-Length: "
                        + juste.length() + "\r\n", juste)),
                code(s.envoyer("POST /badge/signup", "Sec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\n", "")),
                code(s.inscrire("{\"email\":\"a@b.fr\",\"password\":\"quatorze-carac\"}")),
                code(s.inscrire("{\"email\":\"pas une adresse\",\"password\":\"" + passe + "\"}")),
                code(s.inscrire(juste.replace("}", ",\"moderateur\":true}"))),
                code(s.inscrire(juste.replace("}", ",\"email\":\"c@d.fr\"}"))), code(s.get("/badge/signup"))};
            String vus = java.util.Arrays.toString(codes);
            ligne(vus.equals("[403, 403, 400, 400, 400, 400, 400, 400, 404]"), "UN09", "sans origine, d'un autre site, d'un autre type,"
                    + " sans longueur, 14 caracteres, adresse mal formee, une cle en trop, une en double, en GET : " + vus);
            int atteintes = 0;
            int refusees = 0;
            for (int k = 0; k < 60; k++) {
                String r = s.inscrire(juste.replace("a@", "a" + k + "@"));
                atteintes += code(r) == 503 ? 1 : 0;
                refusees += code(r) == 429 && r.endsWith("{\"erreur\":\"trop de requetes\"}") ? 1 : 0;
            }
            String j = s.journal.toString(StandardCharsets.UTF_8);
            ligne(atteintes == Inscriptions.PAR_HEURE && refusees == 60 - Inscriptions.PAR_HEURE && !j.contains(SECRET)
                    && !j.contains("@b.fr") && j.contains(" POST /badge/signup 429 limite "), "UN10", "60 inscriptions justes par HTTP,"
                    + " aucun refus d'avant compte : " + atteintes + " vont jusqu'a l'hote (503 : pas de base ici), " + refusees
                    + " refusees (429) ; ni adresse ni mot de passe au journal");
        }
    }
}
