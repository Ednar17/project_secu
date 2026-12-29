import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Le critère de fin d'abord (HT01 à HT10), puis le reste de ce que le serveur refuse, les textes et les `Bool`, le
 * journal, la ligne de commande, la seconde barrière du JSON, et l'hôte malade (503) en dernier : il l'est pour
 * tout le processus.
 */
public final class EssaisHttp {

    private EssaisHttp() {
    }

    private static int reussis;
    private static int echoues;
    private static int nonVerifies;
    private static final ByteArrayOutputStream JOURNAL = new ByteArrayOutputStream();
    private static final PrintStream SORTIE_DU_JOURNAL = new PrintStream(JOURNAL, true, StandardCharsets.UTF_8);

    static void ligne(boolean ok, String id, String groupe, String texte) {
        if (ok) {
            reussis++;
        } else {
            echoues++;
        }
        System.out.println(String.format("%-7s %-5s [%s] %s", ok ? "REUSSI" : "ECHOUE", id, groupe, Hote.texte(texte)));
    }

    private static void nonVerifie(String id, String groupe, String texte) {
        nonVerifies++;
        System.out.println(String.format("%-7s %-5s [%s] %s", "NON VERIFIE", id, groupe, Hote.texte(texte)));
    }

    /** Une réponse lue telle quelle : le code, les en-têtes (noms en minuscules), le corps. */
    private record Reponse(int code, List<String[]> entetes, byte[] corps, long ms) {
        String entete(String nom) {
            for (String[] e : entetes) {
                if (e[0].equals(nom)) {
                    return e[1];
                }
            }
            return null;
        }

        int nombre(String nom) {
            int n = 0;
            for (String[] e : entetes) {
                n += e[0].equals(nom) ? 1 : 0;
            }
            return n;
        }

        String texte() {
            return new String(corps, StandardCharsets.UTF_8);
        }

        String dire() {
            return code + " " + Hote.texte(texte()) + " (en " + ms + " ms)";
        }
    }

    /** Envoie ces octets tels quels sur une connexion neuve à 127.0.0.1:port, puis lit tout jusqu'à la fermeture. */
    private static Reponse brut(int port, byte[] requete) throws IOException {
        long debut = System.nanoTime();
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port), 2000);
            s.setSoTimeout(20_000);
            OutputStream out = s.getOutputStream();
            out.write(requete);
            out.flush();
            byte[] tout = s.getInputStream().readAllBytes();
            return lire(tout, (System.nanoTime() - debut) / 1_000_000);
        }
    }

    private static Reponse lire(byte[] tout, long ms) {
        String s = new String(tout, StandardCharsets.ISO_8859_1);
        int fin = s.indexOf("\r\n\r\n");
        if (fin < 0 || !s.startsWith("HTTP/1.1 ")) {
            return new Reponse(-1, List.of(), tout, ms);
        }
        String[] lignes = s.substring(0, fin).split("\r\n");
        int code = Integer.parseInt(lignes[0].substring(9, 12));
        List<String[]> e = new ArrayList<>();
        for (int k = 1; k < lignes.length; k++) {
            int d = lignes[k].indexOf(':');
            e.add(new String[] {lignes[k].substring(0, d).toLowerCase(Locale.ROOT), lignes[k].substring(d + 1).trim()});
        }
        byte[] corps = new byte[tout.length - fin - 4];
        System.arraycopy(tout, fin + 4, corps, 0, corps.length);
        return new Reponse(code, e, corps, ms);
    }

    /** Une requête GET ordinaire : la cible, l'en-tête Host attendu, et des en-têtes en plus. */
    private static Reponse get(int port, String cible, String... entetes) throws IOException {
        return requete(port, "GET", cible, entetes);
    }

    /** Une requête de cette méthode, sans corps : la cible, l'en-tête Host attendu, et des en-têtes en plus. */
    private static Reponse requete(int port, String methode, String cible, String... entetes) throws IOException {
        StringBuilder r = new StringBuilder(methode + " " + cible + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n");
        for (String e : entetes) {
            r.append(e).append("\r\n");
        }
        r.append("\r\n");
        return brut(port, r.toString().getBytes(StandardCharsets.ISO_8859_1));
    }

    private static String journal() {
        return JOURNAL.toString(StandardCharsets.UTF_8);
    }

    /** La dernière ligne du journal qui contient ce texte, ou "". */
    private static String derniere(String contenu) {
        String[] l = journal().split("\n");
        for (int k = l.length - 1; k >= 0; k--) {
            if (l[k].contains(contenu)) {
                return l[k].trim();
            }
        }
        return "";
    }

    /**
     * Ce que ce serveur doit dire à un client pour chaque code : la phrase d'état des RFC 9110 et 6585, et le corps
     * entier. Écrit ici en dur, sans rien demander à Serveur.
     */
    private static final java.util.Map<Integer, String[]> DIT = java.util.Map.ofEntries(
            java.util.Map.entry(200, new String[] {"OK", ""}),
            java.util.Map.entry(400, new String[] {"Bad Request", "{\"erreur\":\"requete refusee\"}"}),
            java.util.Map.entry(401, new String[] {"Unauthorized", "{\"erreur\":\"connexion requise\"}"}),
            java.util.Map.entry(403, new String[] {"Forbidden", "{\"erreur\":\"acces refuse\"}"}),
            java.util.Map.entry(404, new String[] {"Not Found", "{\"erreur\":\"introuvable\"}"}),
            java.util.Map.entry(405, new String[] {"Method Not Allowed", "{\"erreur\":\"methode non permise\"}"}),
            java.util.Map.entry(408, new String[] {"Request Timeout", "{\"erreur\":\"requete trop lente\"}"}),
            java.util.Map.entry(414, new String[] {"URI Too Long", "{\"erreur\":\"requete trop grosse\"}"}),
            java.util.Map.entry(421, new String[] {"Misdirected Request", "{\"erreur\":\"hote inattendu\"}"}),
            java.util.Map.entry(431, new String[] {"Request Header Fields Too Large",
                "{\"erreur\":\"requete trop grosse\"}"}),
            java.util.Map.entry(500, new String[] {"Internal Server Error", "{\"erreur\":\"erreur interne\"}"}),
            java.util.Map.entry(503, new String[] {"Service Unavailable", "{\"erreur\":\"service indisponible\"}"}),
            java.util.Map.entry(501, new String[] {"Not Implemented", "{\"erreur\":\"route non servie\"}"}),
            java.util.Map.entry(505, new String[] {"HTTP Version Not Supported",
                "{\"erreur\":\"version HTTP non prise en charge\"}"}));

    private static String corpsDe(int code) {
        String[] d = DIT.get(code);
        return d == null ? "aucun corps n'est ecrit dans l'essai pour le code " + code : d[1];
    }

    /** Un refus : son code, son corps générique (corpsDe), et la ligne du journal qui le dit. */
    private static void refus(String id, String groupe, Reponse r, int code, String journalAttendu, String quoi) {
        String g = corpsDe(code);
        String j = journalAttendu == null ? "" : derniere(journalAttendu);
        boolean ok = r.code() == code && r.texte().equals(g) && (journalAttendu == null || !j.isEmpty())
                && "application/json; charset=utf-8".equals(r.entete("content-type"))
                && "close".equals(r.entete("connection"));
        ligne(ok, id, groupe, quoi + " : " + r.dire() + (journalAttendu == null ? "" : " ; journal : " + j));
    }

    /** le nombre de lignes du journal à cet instant ; une requête envoyée ensuite écrit les suivantes. */
    private static int lignes() {
        String j = journal();
        return j.isEmpty() ? 0 : j.split("\n").length;
    }

    /**
     * Les arguments d'un appel Java sont évalués de gauche à droite : `refus(id, groupe, lignes(), requete(...), ...)`
     * compte les lignes avant d'envoyer la requête.
     */
    private static void refus(String id, String groupe, int depuis, Reponse r, int code, String journalAttendu,
            String quoi) {
        String g = corpsDe(code);
        String[] l = journal().split("\n");
        String j = "";
        for (int k = l.length - 1; k >= depuis && j.isEmpty(); k--) {
            if (l[k].contains(journalAttendu)) {
                j = l[k].trim();
            }
        }
        boolean ok = r.code() == code && r.texte().equals(g) && !j.isEmpty()
                && "application/json; charset=utf-8".equals(r.entete("content-type"))
                && "close".equals(r.entete("connection"));
        ligne(ok, id, groupe, quoi + " : " + r.dire() + " ; journal, ligne neuve qui dit \"" + journalAttendu + "\" : "
                + (j.isEmpty() ? "AUCUNE" : j));
    }

    public static void main(String[] args) throws Exception {
        Path service = Path.of(args[0]);
        Path echo = Path.of(args[1]);
        Path oui = Path.of(args[2]);
        Path sansHttp = Path.of(args[3]);
        String classpath = args[4];
        Path ecrit = Path.of(args[5]);
        String groupe = "critere";

        // ---------------------------------------------------------------- HT00 : le chargement, l'écoute
        String empreinte = sha256(Files.readAllBytes(service.resolve("manifeste.txt")));
        Hote h = Hote.charger(service, new Hote.Options(2000, null, empreinte));
        Serveur v = Serveur.demarrer(h, 0, SORTIE_DU_JOURNAL);
        int port = v.port();
        byte[] a = v.adresse().getAddress();
        ligne(a.length == 4 && a[0] == 127 && a[1] == 0 && a[2] == 0 && a[3] == 1 && port > 0, "HT00", groupe,
                "module de service.lg charge avec son empreinte, serveur demarre : il ecoute sur " + v.adresse().getHostAddress()
                + ":" + port + " ; routes : GET /suivant (" + h.serviceDe("GET /suivant") + "), GET /notes ("
                + h.serviceDe("GET /notes") + "), GET /annonces (" + h.serviceDe("GET /annonces") + ")");

        // ---------------------------------------------------------------- le critère de fin
        Reponse r = get(port, "/suivant?n=41");
        ligne(r.code() == 200 && r.texte().equals("42") && "2".equals(r.entete("content-length"))
                && "application/json; charset=utf-8".equals(r.entete("content-type"))
                && "no-store".equals(r.entete("cache-control")) && "nosniff".equals(r.entete("x-content-type-options"))
                && "close".equals(r.entete("connection")), "HT01", groupe, "GET /suivant?n=41 : " + r.dire()
                + " ; Content-Type " + r.entete("content-type") + ", Cache-Control " + r.entete("cache-control")
                + ", X-Content-Type-Options " + r.entete("x-content-type-options"));
        refus("HT02", groupe, get(port, "/suivant?n=1001"), 400, "GET /suivant 400 refus motif 1 ", "n=1001 (hors des"
                + " bornes de Int<0..1000>)");
        refus("HT03", groupe, get(port, "/suivant?n=99999999999999999999"), 400, "GET /suivant 400 refus motif 1 ",
                "n=99999999999999999999 (au-dela des 64 bits : le module le lit lui-meme, rien ne le tronque avant)");
        refus("HT04", groupe, get(port, "/suivant"), 400, "GET /suivant 400 refus motif 10 ", "parametre manquant,"
                + " GET /suivant sans requete");
        refus("HT04b", groupe, get(port, "/suivant?"), 400, "GET /suivant 400 refus motif 10 ", "parametre manquant,"
                + " requete vide");
        refus("HT05", groupe, get(port, "/suivant?n=1&n=2"), 400, "GET /suivant 400 refus motif 9 ", "parametre en"
                + " double, n=1&n=2");
        refus("HT06", groupe, get(port, "/suivant?n=" + "1".repeat(8300)), 414, "414", "requete trop grosse : une"
                + " ligne de requete de plus de " + Serveur.TETE_MAX + " octets");
        refus("HT06b", groupe, get(port, "/suivant?n=41", "X-Rembourrage: " + "a".repeat(8300)), 431, "431",
                "requete trop grosse : une tete de plus de " + Serveur.TETE_MAX + " octets");
        plusLongueRequete("HT06c", groupe, port);
        refus("HT07", groupe, brut(port, ("GET /suivant?n=41 HTTP/1.1\r\nHost: evil.example:" + port + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII)), 421, "421", "Host etranger (evil.example) : le DNS rebinding");
        refus("HT07b", groupe, brut(port, ("GET /suivant?n=41 HTTP/1.1\r\nHost: localhost:" + port + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII)), 421, "421", "Host localhost : seul 127.0.0.1:<port> est admis");
        refus("HT07c", groupe, brut(port, "GET /suivant?n=41 HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.US_ASCII)),
                400, "Host absent", "Host absent");
        refus("HT07d", groupe, get(port, "/suivant?n=41", "Host: 127.0.0.1:" + port), 400, "Host en double",
                "Host en double, deux fois le bon");
        Reponse n = get(port, "/notes");
        refus("HT08", groupe, n, 401, "GET /notes 401", "GET /notes, une route connected, sans badge");
        ligne(n.entete("www-authenticate") == null, "HT08b", groupe, "le 401 n'a pas d'en-tete WWW-Authenticate :"
                + " aucun schema d'authentification n'existe ici");
        Reponse nc = get(port, "/notes", "Cookie: __Host-badge=" + "Q".repeat(43));
        Reponse nb = get(port, "/badge", "Sec-Fetch-Site: same-origin");
        refus("HT08c", groupe, nc, 401, "GET /notes 401", "GET /notes avec un cookie __Host-badge de la bonne"
                + " forme, sur un module sans ligne badge : jamais servie");
        ligne(nc.entete("www-authenticate") == null && nb.code() == 404, "HT08d", groupe, "ce 401 n'a pas"
                + " d'en-tete WWW-Authenticate, et GET /badge est 404 sur un module sans badge (" + nb.code() + ")");
        refus("HT09", groupe, get(port, "/annonces"), 501, "GET /annonces 501", "GET /annonces, une route qui lit la"
                + " base sans connected : pas servie a l'etape 5");
        ecoute("HT10", groupe, port);

        // ---------------------------------------------------------------- le reste de ce que le serveur refuse
        groupe = "serveur";
        refus("HT11", groupe, get(port, "/suivant?m=1"), 400, "GET /suivant 400 refus motif 8 ", "parametre inconnu");
        refus("HT11b", groupe, get(port, "/suivant?n"), 400, "GET /suivant 400 refus motif 7 ", "paire sans =");
        refus("HT11c", groupe, get(port, "/suivant?n=01"), 400, "GET /suivant 400 refus motif 11 ", "n=01 (zero en"
                + " tete)");
        refus("HT11d", groupe, get(port, "/suivant?n=4%31"), 400, "GET /suivant 400 refus motif 11 ", "n=4%31 (un"
                + " chiffre ecrit %31 : seule la forme canonique)");
        refus("HT11e", groupe, get(port, "/suivant?=1"), 400, "GET /suivant 400 refus motif 8 ", "un nom vide (=1) :"
                + " aucun parametre de ce nom");
        refus("HT11f", groupe, get(port, "/suivant?n=1&"), 400, "GET /suivant 400 refus motif 7 ", "un & final");
        refus("HT11g", groupe, get(port, "/suivant?n="), 400, "GET /suivant 400 refus motif 11 ", "une valeur vide");
        Reponse p = brut(port, ("POST /suivant?n=41 HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nContent-Length: 3\r\n"
                + "\r\nabc").getBytes(StandardCharsets.US_ASCII));
        refus("HT12", groupe, p, 405, "405", "POST");
        ligne("GET".equals(p.entete("allow")), "HT12b", groupe, "le 405 dit Allow : " + p.entete("allow"));
        refus("HT12c", groupe, brut(port, ("HEAD /suivant?n=41 HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII)), 405, "405", "HEAD");
        refus("HT13", groupe, brut(port, ("GET /suivant?n=41 HTTP/1.0\r\nHost: 127.0.0.1:" + port + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII)), 505, "505", "HTTP/1.0");
        refus("HT14", groupe, get(port, "/suivant?n=41", "Origin: http://evil.example"), 403, "Origin", "Origin"
                + " etranger");
        refus("HT14b", groupe, get(port, "/suivant?n=41", "Origin: null"), 403, "Origin", "Origin: null");
        refus("HT14c", groupe, get(port, "/suivant?n=41", "Sec-Fetch-Site: cross-site"), 403, "Sec-Fetch-Site",
                "Sec-Fetch-Site: cross-site");
        Reponse o = get(port, "/suivant?n=41", "Origin: http://127.0.0.1:" + port, "Sec-Fetch-Site: same-origin");
        ligne(o.code() == 200 && o.texte().equals("42"), "HT14d", groupe, "la meme origine passe : " + o.dire());
        refus("HT14e", groupe, get(port, "/suivant?n=41", "Origin: http://127.0.0.1:" + port, "Origin: http://evil.example"),
                403, "Origin", "un bon Origin, puis un etranger");
        refus("HT14f", groupe, get(port, "/suivant?n=41", "Sec-Fetch-Site: same-origin", "Sec-Fetch-Site: cross-site"), 403,
                "Sec-Fetch-Site", "deux Sec-Fetch-Site, le second d'un autre site");
        refus("HT14g", groupe, get(port, "/suivant?n=41", "Sec-Fetch-Site: same-site"), 403, "Sec-Fetch-Site",
                "Sec-Fetch-Site: same-site");
        refus("HT15", groupe, get(port, "/suivant?n=41", "Content-Length: 0"), 400, "corps de requete",
                "Content-Length: 0 (aucun corps n'est lu)");
        refus("HT15b", groupe, get(port, "/suivant?n=41", "Transfer-Encoding: chunked"), 400, "corps de requete",
                "Transfer-Encoding: chunked");
        refus("HT16", groupe, get(port, "/inconnu"), 404, "aucune route", "chemin inconnu");
        refus("HT16b", groupe, get(port, "/suivant/?n=41"), 404, "aucune route", "/suivant/ (le chemin compare tel"
                + " quel)");
        refus("HT16c", groupe, get(port, "/%73uivant?n=41"), 404, "aucune route", "/%73uivant (aucun decodage du"
                + " chemin)");
        refus("HT16d", groupe, get(port, "http://127.0.0.1:" + port + "/suivant?n=41"), 400, "cible autre",
                "cible absolue");
        refus("HT16e", groupe, brut(port, ("GET /suivant?n=41 HTTP/1.1\nHost: 127.0.0.1:" + port + "\n\n")
                .getBytes(StandardCharsets.US_ASCII)), 400, "fin de ligne autre que CRLF", "fins de ligne LF seules"
                + " (rien d'autre que CRLF)");
        refus("HT16f", groupe, get(port, "/suivant?n=41", "X-Plie: a", " b"), 400, "en-tete mal forme", "un en-tete"
                + " plie (obs-fold)");
        refus("HT16g", groupe, get(port, "/suivant?n=41", "X-Huit: \u00e9"), 400, "en-tete mal forme", "un octet"
                + " hors de l'ASCII dans un en-tete");
        refus("HT16h", groupe, get(port, "/suivant?n=41#x"), 400, "cible autre", "un fragment #");
        entetes("HT16i", groupe);
        lent("HT17", groupe, port);
        ligneDeRequeteLongue("HT17d", groupe, port);
        piege(groupe, h);

        // ---------------------------------------------------------------- les textes, les Bool
        groupe = "valeurs";
        try (Serveur ve = Serveur.demarrer(Hote.charger(echo, new Hote.Options(2000, null, sha256(Files.readAllBytes(
                echo.resolve("manifeste.txt"))))), 0, SORTIE_DU_JOURNAL); Serveur vo = Serveur.demarrer(Hote.charger(oui,
                new Hote.Options(2000, null, sha256(Files.readAllBytes(oui.resolve("manifeste.txt"))))), 0,
                SORTIE_DU_JOURNAL)) {
            int pe = ve.port();
            Reponse t = get(pe, "/echo?t=a%22b%5Cc");
            ligne(t.code() == 200 && t.texte().equals("\"a\\\"b\\\\c\""), "HT20", groupe, "GET /echo?t=a%22b%5Cc"
                    + " (un guillemet, une barre) : " + t.dire());
            t = get(pe, "/echo?t=%0A%1f%7F");
            ligne(t.code() == 200 && t.texte().equals("\"\\u000a\\u001f\u007f\""), "HT20b", groupe, "GET /echo?t="
                    + "%0A%1f%7F : " + t.dire() + " (0x0A et 0x1F echappes, 0x7F tel quel)");
            t = get(pe, "/echo?t=%C3%A9t%C3%A9%E2%82%AC");
            ligne(t.code() == 200 && t.texte().equals("\"\u00e9t\u00e9\u20ac\""), "HT20c", groupe, "GET /echo?t=ete"
                    + " et l'euro en UTF-8 : " + t.dire());
            refus("HT21", groupe, get(pe, "/echo?t=a+b"), 400, "GET /echo 400 refus motif 11 ", "un + brut");
            refus("HT21b", groupe, get(pe, "/echo?t=%00"), 400, "GET /echo 400 refus motif 4 ", "%00, le NUL");
            refus("HT21c", groupe, get(pe, "/echo?t=%C3"), 400, "GET /echo 400 refus motif 3 ", "%C3 seul (UTF-8"
                    + " coupe)");
            refus("HT21d", groupe, get(pe, "/echo?t=%2"), 400, "GET /echo 400 refus motif 11 ", "%2 (un % coupe)");
            refus("HT21e", groupe, get(pe, "/echo?t=" + "%41".repeat(201)), 400, "GET /echo 400 refus motif 5 ",
                    "201 caracteres pour Text<1..200>");
            int po = vo.port();
            Reponse b = get(po, "/oui?b=true");
            Reponse c = get(po, "/oui?b=false");
            ligne(b.code() == 200 && b.texte().equals("true") && c.code() == 200 && c.texte().equals("false"), "HT22",
                    groupe, "GET /oui?b=true : " + b.dire() + " ; b=false : " + c.dire());
            refus("HT22b", groupe, get(po, "/oui?b=1"), 400, "GET /oui 400 refus motif 11 ", "b=1 (seuls true et"
                    + " false)");
        }

        // ---------------------------------------------------------------- les routes qui écrivent
        groupe = "ecriture";
        ecritures(groupe, ecrit);

        // ---------------------------------------------------------------- le journal, sans valeur
        groupe = "journal";
        get(port, "/suivant?n=987654321", "X-Temoin: valeur-temoin-4242");
        String j = journal();
        ligne(!j.contains("987654321") && !j.contains("valeur-temoin-4242") && !j.contains("evil.example")
                && j.contains("GET /suivant 400 refus motif 1 "), "HT23", groupe, "le journal ("
                + j.split("\n").length + " lignes) ne contient ni la valeur d'une requete (987654321), ni celle d'un"
                + " en-tete (valeur-temoin-4242, evil.example) ; il dit la route, le code, l'issue et le motif");

        // ---------------------------------------------------------------- la ligne de commande
        groupe = "commande";
        commande(classpath, service, empreinte, sansHttp);
        // le tas de la JVM, contrôlé avant tout le reste du démarrage.
        leTas(classpath, service, echo, oui, Path.of(args[7]));

        // ---------------------------------------------------------------- la seconde barrière du JSON
        groupe = "json";
        json(groupe);

        groupe = "reponse";
        tetesDesReponses("HT32", groupe, port);
        groupe = "tirage";
        groupe = "ecoute";
        acceptQuiEchoue(groupe, h);

        EssaisServeur.jouer(h, service, empreinte, Files.readString(Path.of(args[6])));

        EssaisPages.jouer(Path.of(args[7]), Path.of(args[8]), Path.of(args[7]).getParent());

        EssaisUnisson.jouer(Path.of(args[9]), Path.of(args[7]), service, Path.of(args[9]).getParent());


        // ---------------------------------------------------------------- l'hôte malade : en dernier
        groupe = "malade";
        Hote.Issue i = Hote.executer(() -> {
            throw new IllegalStateException("enveloppe", new OutOfMemoryError("simulee"));
        }, 2000, Hote.FIL);
        Reponse m = get(port, "/suivant?n=41");
        refus("HT30", groupe, m, 503, "GET /suivant 503 malade", "l'hote rendu malade (" + i.genre() + ", une Error"
                + " simulee de la JVM) : GET /suivant?n=41");
        v.close();
        boolean ferme;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port), 500);
            ferme = false;
        } catch (IOException e) {
            ferme = true;
        }
        ligne(ferme, "HT31", groupe, "apres close(), plus rien n'ecoute sur 127.0.0.1:" + port);

        System.out.println("Http : " + reussis + " REUSSI, " + echoues + " ECHOUE, " + nonVerifies + " NON VERIFIE.");
        System.out.println(echoues == 0 ? "Http : aucun essai ECHOUE." : "Http : au moins un essai ECHOUE.");
        System.exit(echoues == 0 ? 0 : 1);
    }


    /** Envoie ces octets, ferme le sens de l'envoi, et rend TOUT ce que le serveur répond, en ISO 8859-1. */
    private static String toutLire(int port, byte[] requete) throws IOException {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port), 2000);
            s.setSoTimeout(20_000);
            OutputStream out = s.getOutputStream();
            out.write(requete);
            out.flush();
            s.shutdownOutput();
            return new String(s.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    /**
     * HT32 : la tête entière de la réponse, pour chaque code que ce serveur rend ici : les mêmes en-têtes, dans le même
     * ordre, une fois chacun, et rien d'autre (`Allow` en plus pour un 405). `Date` : la forme de la RFC 9110 (5.6.7,
     * IMF-fixdate) et l'heure de cette machine, à 2 s près.
     */
    private static void tetesDesReponses(String id, String groupe, int port) throws IOException {
        String bonne = "GET /suivant?n=41 HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n";
        String[][] cas = {
            {"200", bonne + "\r\n"},
            {"400", bonne + "Content-Length: 0\r\n\r\n"},
            {"401", "GET /notes HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n\r\n"},
            {"403", bonne + "Origin: null\r\n\r\n"},
            {"404", "GET /inconnu HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n\r\n"},
            {"405", "PUT /suivant HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n\r\n"},
            {"414", "GET /" + "a".repeat(9000) + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n\r\n"},
            {"421", "GET /suivant?n=41 HTTP/1.1\r\nHost: localhost\r\n\r\n"},
            {"431", bonne + "X: " + "a".repeat(9000) + "\r\n\r\n"},
            {"501", "GET /annonces HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n\r\n"},
            {"505", "GET /suivant?n=41 HTTP/1.0\r\n\r\n"},
        };
        java.time.format.DateTimeFormatter forme = java.time.format.DateTimeFormatter.ofPattern(
                "EEE, dd MMM uuuu HH:mm:ss 'GMT'", Locale.US).withZone(java.time.ZoneOffset.UTC);
        List<String> ecarts = new ArrayList<>();
        for (String[] c : cas) {
            String tout = toutLire(port, c[1].getBytes(StandardCharsets.ISO_8859_1));
            int fin = tout.indexOf("\r\n\r\n");
            String[] l = fin < 0 ? new String[] {""} : tout.substring(0, fin).split("\r\n", -1);
            List<String> attendues = new ArrayList<>(List.of("HTTP/1.1 " + c[0] + " " + DIT.get(Integer.parseInt(c[0]))[0],
                    "Date: ", "Content-Type: application/json; charset=utf-8", "Content-Length: " + (tout.length() - fin - 4),
                    "Cache-Control: no-store", "X-Content-Type-Options: nosniff",
                    "Content-Security-Policy: default-src 'none'; frame-ancestors 'none'",
                    "Cross-Origin-Resource-Policy: same-origin", "Referrer-Policy: no-referrer"));
            if (c[0].equals("405")) {
                attendues.add("Allow: GET");
            }
            attendues.add("Connection: close");
            boolean ok = l.length == attendues.size();
            for (int k = 0; ok && k < l.length; k++) {
                ok = k == 1 ? l[k].startsWith("Date: ") : l[k].equals(attendues.get(k));
            }
            if (ok) {
                try {
                    java.time.Instant dite = java.time.Instant.from(forme.parse(l[1].substring(6)));
                    ok = Math.abs(java.time.Duration.between(dite, java.time.Instant.now()).toMillis()) <= 2000;
                } catch (java.time.DateTimeException e) {
                    ok = false;
                }
            }
            if (!ok) {
                ecarts.add(c[0] + " : " + String.join(" | ", l));
            }
        }
        ligne(ecarts.isEmpty(), id, groupe, "la tete entiere de " + cas.length + " reponses, un code chacune : les memes"
                + " en-tetes, une fois chacun, dans le meme ordre, Date (RFC 9110, 6.6.1) a l'heure ; ecarts : " + ecarts);
    }

    /** Une écoute dont les premiers accept() échouent, comme une connexion rompue avant d'être prise. */
    private static final class EcouteQuiEchoue extends EssaisServeur.ParUnCanal {
        private int echecs;

        EcouteQuiEchoue(int echecs) throws IOException {
            this.echecs = echecs;
        }

        @Override
        public Socket accept() throws IOException {
            if (echecs > 0) {
                echecs--;
                throw new java.net.SocketException("essai : accept echoue");
            }
            return super.accept();
        }
    }

    /**
     * HT34 : accept() échoue trois fois de suite, puis marche : le serveur sert encore (avant : son fil s'arrêtait au
     * premier échec, l'écoute restait ouverte et plus personne ne répondait). HT34b : il échoue toujours : le serveur
     * s'arrête après Serveur.ECHECS_D_ACCEPT échecs, le dit au journal, et ferme l'écoute. L'écoute se donne par le
     * constructeur privé du serveur (réflexion) : `demarrer` ouvre toujours la sienne.
     */
    private static void acceptQuiEchoue(String groupe, Hote h) throws Exception {
        java.lang.reflect.Constructor<Serveur> c = Serveur.class.getDeclaredConstructor(Hote.class,
                java.net.ServerSocket.class, PrintStream.class, boolean.class, PrintStream.class);
        c.setAccessible(true);
        java.lang.reflect.Field f = Serveur.class.getDeclaredField("fil");
        f.setAccessible(true);
        java.lang.reflect.Method lancer = Serveur.class.getDeclaredMethod("lancer");
        lancer.setAccessible(true);
        int avant = lignes();
        try (Serveur v = c.newInstance(h, new EcouteQuiEchoue(3), SORTIE_DU_JOURNAL, false, System.err)) {
            lancer.invoke(v);
            String dit;
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), v.port()), 2000);
                s.setSoTimeout(5000);
                s.getOutputStream().write(("GET /suivant?n=41 HTTP/1.1\r\nHost: 127.0.0.1:" + v.port() + "\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                dit = lire(s.getInputStream().readAllBytes(), 0).dire();
            } catch (IOException e) {
                dit = "aucune reponse (" + e.getClass().getSimpleName() + ")";
            }
            int echecs = 0;
            for (String l : lignesApres(journal(), avant)) {
                echecs += l.contains("accept : SocketException") ? 1 : 0;
            }
            ligne(dit.startsWith("200 42") && echecs == 3, "HT34", groupe, "accept() echoue trois fois, puis marche : "
                    + dit + " ; lignes du journal qui le disent : " + echecs);
        }
        avant = lignes();
        EcouteQuiEchoue morte = new EcouteQuiEchoue(Integer.MAX_VALUE);
        try (Serveur v = c.newInstance(h, morte, SORTIE_DU_JOURNAL, false, System.err)) {
            Thread fil = (Thread) f.get(v);
            lancer.invoke(v);
            fil.join(10_000);
            boolean arrete = !fil.isAlive();
            boolean fermee = morte.isClosed();
            List<String> l = lignesApres(journal(), avant);
            String derniere = l.isEmpty() ? "" : l.get(l.size() - 1);
            ligne(arrete && fermee && l.size() == Serveur.ECHECS_D_ACCEPT && derniere.contains("le serveur s'arrete"),
                    "HT34b", groupe, "accept() echoue toujours : fil arrete " + arrete + ", ecoute fermee " + fermee
                    + ", lignes du journal " + l.size() + ", la derniere : " + derniere);
        }
    }

    /**
     * HT25 à HT29 : un module qui a des routes qui écrivent (hote\http\ecrit.lg). Les autres méthodes : 405, avec
     * `Allow` : les méthodes du module. Tout corps reste refusé (400), même après la bonne origine. Le journal ne
     * garde rien du corps.
     */
    private static void ecritures(String groupe, Path ecrit) throws Exception {
        Hote h = Hote.charger(ecrit, new Hote.Options(2000, null, sha256(Files.readAllBytes(ecrit.resolve(
                "manifeste.txt")))));
        try (Serveur v = Serveur.demarrer(h, 0, SORTIE_DU_JOURNAL)) {
            int p = v.port();
            String origine = "Origin: http://127.0.0.1:" + p;
            String origineDemandee = "Sec-Fetch-Site";
            refus("HT25", groupe, lignes(), requete(p, "POST", "/notes"), 403, origineDemandee, "POST /notes sans Origin ni"
                    + " Sec-Fetch-Site (un client qui ne dit pas d'ou il vient)");
            refus("HT25b", groupe, lignes(), requete(p, "POST", "/notes", "Referer: http://evil.example/"), 403, origineDemandee,
                    "POST /notes avec Referer seul");
            refus("HT25c", groupe, lignes(), requete(p, "POST", "/notes", "Sec-Fetch-Mode: no-cors", "Sec-Fetch-Dest:"
                    + " image"), 403, origineDemandee, "POST /notes avec Sec-Fetch-Mode: no-cors et Sec-Fetch-Dest: image, sans"
                    + " Sec-Fetch-Site");
            refus("HT25d", groupe, lignes(), requete(p, "POST", "/notes", "Sec-Fetch-Site: none"), 403, origineDemandee, "POST /notes"
                    + " avec Sec-Fetch-Site: none (admis pour un GET, pas pour une ecriture)");
            refus("HT25e", groupe, lignes(), requete(p, "DELETE", "/notes"), 403, origineDemandee, "DELETE /notes sans Origin ni"
                    + " Sec-Fetch-Site");
            refus("HT25f", groupe, lignes(), requete(p, "POST", "/notes", origine, origine), 403, origineDemandee, "POST /notes avec"
                    + " deux fois le bon Origin (exactement un attendu)");
            refus("HT25g", groupe, lignes(), requete(p, "POST", "/notes", "Sec-Fetch-Site: same-origin", "Sec-Fetch-Site:"
                    + " same-origin"), 403, origineDemandee, "POST /notes avec deux fois Sec-Fetch-Site: same-origin (exactement un"
                    + " attendu)");
            refus("HT25h", groupe, lignes(), requete(p, "POST", "/notes", origine, "Origin: http://evil.example"), 403,
                    "Origin autre", "POST /notes avec le bon Origin suivi d'un autre");
            refus("HT25i", groupe, lignes(), requete(p, "POST", "/notes", "Sec-Fetch-Site: same-site"), 403,
                    "Sec-Fetch-Site", "POST /notes avec Sec-Fetch-Site: same-site (un sous-domaine)");
            refus("HT25j", groupe, lignes(), requete(p, "POST", "/notes", "Origin: null"), 403, "Origin autre", "POST"
                    + " /notes avec Origin: null");
            refus("HT26", groupe, lignes(), requete(p, "POST", "/notes", origine), 401, "POST /notes 401", "POST /notes"
                    + " avec le bon Origin : la route, `connected`, sans badge ; le module n'est pas appele");
            refus("HT26b", groupe, lignes(), requete(p, "POST", "/notes", "Sec-Fetch-Site: same-origin"), 401, "POST"
                    + " /notes 401", "POST /notes avec Sec-Fetch-Site: same-origin");
            refus("HT26c", groupe, lignes(), requete(p, "DELETE", "/notes", origine, "Sec-Fetch-Site: same-origin"), 401,
                    "DELETE /notes 401", "DELETE /notes avec le bon Origin et Sec-Fetch-Site: same-origin");
            Reponse g = get(p, "/suivant?n=41");
            ligne(g.code() == 200 && g.texte().equals("42"), "HT26d", groupe, "GET /suivant?n=41 sans Origin, dans le"
                    + " module qui ecrit : " + g.dire() + " (GET comme)");
            String methodes = "methode autre que GET, POST, DELETE";
            int avantPut = lignes();
            Reponse put = requete(p, "PUT", "/notes", origine);
            refus("HT27", groupe, avantPut, put, 405, methodes, "PUT /notes avec le bon Origin");
            ligne("GET, POST, DELETE".equals(put.entete("allow")) && put.nombre("allow") == 1, "HT27b", groupe, "le 405"
                    + " du module qui ecrit dit Allow : " + put.entete("allow"));
            refus("HT27c", groupe, lignes(), requete(p, "PATCH", "/notes"), 405, methodes, "PATCH /notes sans Origin (la"
                    + " methode d'abord)");
            String corps = "temoin-corps-777";
            String refuse = "corps de requete";
            refus("HT28", groupe, lignes(), brut(p, ("POST /notes HTTP/1.1\r\nHost: 127.0.0.1:" + p + "\r\n" + origine
                    + "\r\nContent-Length: " + corps.length() + "\r\n\r\n" + corps).getBytes(StandardCharsets.US_ASCII)),
                    400, refuse, "POST /notes avec le bon Origin et un corps (Content-Length) : refuse");
            refus("HT28b", groupe, lignes(), brut(p, ("POST /notes HTTP/1.1\r\nHost: 127.0.0.1:" + p + "\r\n" + origine
                    + "\r\nContent-Length: 3\r\nContent-Length: 30\r\n\r\nabc").getBytes(StandardCharsets.US_ASCII)), 400,
                    refuse, "deux Content-Length");
            refus("HT28c", groupe, lignes(), brut(p, ("POST /notes HTTP/1.1\r\nHost: 127.0.0.1:" + p + "\r\n" + origine
                    + "\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n0\r\n\r\n").getBytes(StandardCharsets.US_ASCII)),
                    400, refuse, "Transfer-Encoding: chunked");
            refus("HT28d", groupe, lignes(), brut(p, ("DELETE /notes HTTP/1.1\r\nHost: 127.0.0.1:" + p + "\r\n" + origine
                    + "\r\nContent-Length: 100\r\n\r\nabc").getBytes(StandardCharsets.US_ASCII)), 400, refuse, "un corps"
                    + " tronque (Content-Length: 100, 3 octets envoyes)");
            refus("HT28e", groupe, lignes(), brut(p, ("POST /notes HTTP/1.1\r\nHost: 127.0.0.1:" + p + "\r\n" + origine
                    + "\r\nContent-Length: 99999999999999999999\r\n\r\n").getBytes(StandardCharsets.US_ASCII)), 400, refuse,
                    "un Content-Length au-dela des 64 bits");
            refus("HT28f", groupe, lignes(), brut(p, ("POST /notes HTTP/1.1\r\nHost: 127.0.0.1:" + p + "\r\n"
                    + "Content-Length: 3\r\n\r\nabc").getBytes(StandardCharsets.US_ASCII)), 403, origineDemandee, "un corps sans"
                    + " Origin : l'origine d'abord");
            refus("HT29", groupe, lignes(), requete(p, "POST", "/suivant", origine), 404, "aucune route", "POST /suivant"
                    + " (seul GET /suivant existe)");
            refus("HT29b", groupe, lignes(), get(p, "/notes"), 404, "aucune route", "GET /notes (seuls POST et DELETE"
                    + " /notes existent)");
            ligne(!journal().contains(corps), "HT29c", groupe, "le journal ne garde rien du corps envoye (" + corps
                    + ")");
        }
    }

    /**
     * HT10 : rien n'écoute ailleurs que sur 127.0.0.1. Le serveur dit son adresse (HT00) ; ici, une connexion au même
     * port est tentée sur [::1], sur 127.0.0.2 (une autre adresse de la boucle locale) et sur chaque adresse des
     * interfaces de la machine : toutes doivent être refusées.
     */
    private static void ecoute(String id, String groupe, int port) throws IOException {
        List<InetAddress> autres = new ArrayList<>();
        autres.add(InetAddress.getByAddress(new byte[] {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}));
        autres.add(InetAddress.getByAddress(new byte[] {127, 0, 0, 2}));
        for (NetworkInterface i : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            for (InetAddress x : Collections.list(i.getInetAddresses())) {
                if (!x.isLoopbackAddress()) {
                    autres.add(x);
                }
            }
        }
        List<String> ouvertes = new ArrayList<>();
        int ipv4 = 0;
        for (InetAddress x : autres) {
            ipv4 += x instanceof Inet4Address && !x.isLoopbackAddress() ? 1 : 0;
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(x, port), 500);
                ouvertes.add(x.getHostAddress());
            } catch (IOException e) {
                // refusée, ou injoignable : rien n'y écoute
            }
        }
        ligne(ouvertes.isEmpty(), id, groupe, "connexions au port " + port + " sur " + autres.size() + " autres"
                + " adresses ([::1], 127.0.0.2 et " + (autres.size() - 2) + " adresse(s) des interfaces, dont " + ipv4
                + " IPv4) : " + (ouvertes.isEmpty() ? "toutes refusees" : "ACCEPTEES sur " + ouvertes));
        if (ipv4 == 0) {
            nonVerifie(id + "b", groupe, "la machine n'a aucune adresse IPv4 hors de la boucle locale pendant cet essai :"
                    + " l'ecoute sur une adresse du reseau n'a pas pu etre tentee");
        }
    }

    /** HT17 : un client qui n'envoie rien reçoit 408 après DELAI_DE_LA_TETE, et le serveur sert ensuite. */
    private static void lent(String id, String groupe, int port) throws IOException {
        Reponse r = brut(port, "GET /suivant?n=41 HTTP/1.1\r\n".getBytes(StandardCharsets.US_ASCII));
        Reponse apres = get(port, "/suivant?n=41");
        boolean ok = r.code() == 408 && r.ms() >= Serveur.DELAI_DE_LA_TETE - 100
                && r.ms() < Serveur.DELAI_DE_LA_TETE + 3000 && apres.code() == 200;
        ligne(ok, id, groupe, "une tete qui ne finit pas : " + r.dire() + " ; ensuite GET /suivant?n=41 : "
                + apres.dire());
    }


    /** Une réponse, et l'heure (ms depuis la connexion) où le dernier morceau de la requête est parti. */
    private record Envoi(Reponse reponse, long dernier) {
        long apresLeDernier() {
            return reponse.ms() - dernier;
        }
    }

    /**
     * Envoie ces morceaux sur une connexion neuve à 127.0.0.1:port, chacun à son heure (ms depuis le début de la
     * connexion), puis lit tout jusqu'à la fermeture, sans attendre plus de `attente` ms un octet de la réponse. Ne lève
     * pas si rien ne vient : le code est alors -2 (le serveur est encore pris), et l'essai le dit ECHOUE.
     */
    private static Envoi enMorceaux(int port, byte[][] morceaux, long[] heures, int attente) throws Exception {
        long debut = System.nanoTime();
        long dernier = -1;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port), 2000);
            s.setSoTimeout(attente);
            OutputStream out = s.getOutputStream();
            for (int k = 0; k < morceaux.length; k++) {
                long reste = heures[k] - (System.nanoTime() - debut) / 1_000_000;
                if (reste > 0) {
                    Thread.sleep(reste);
                }
                try {
                    out.write(morceaux[k]);
                    out.flush();
                } catch (IOException x) {
                    break; // le serveur a déjà répondu et fermé : lire ce qu'il a dit
                }
                dernier = (System.nanoTime() - debut) / 1_000_000;
            }
            try {
                byte[] tout = s.getInputStream().readAllBytes();
                return new Envoi(lire(tout, (System.nanoTime() - debut) / 1_000_000), dernier);
            } catch (java.net.SocketTimeoutException e) {
                long ms = (System.nanoTime() - debut) / 1_000_000;
                return new Envoi(new Reponse(-2, List.of(), ("aucune reponse en " + attente + " ms apres le dernier"
                        + " envoi").getBytes(StandardCharsets.US_ASCII), ms), dernier);
            }
        }
    }

    /** La durée (ms) que dit une ligne du journal (`... 12 ms : raison`), ou -1. */
    private static long duree(String ligne) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(" ([0-9]+) ms( : |$)").matcher(ligne);
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    /** Les lignes du journal écrites après les `avant` premières. */
    private static List<String> lignesApres(String journal, int avant) {
        List<String> l = new ArrayList<>(journal.lines().toList());
        return l.size() <= avant ? List.of() : l.subList(avant, l.size());
    }

    /**
     * HT06c : la plus longue requête qu'une tête admise puisse porter. La tête fait au plus TETE_MAX octets et porte
     * aussi `GET /suivant?`, ` HTTP/1.1`, l'en-tête `Host` (ici sans espace, sa forme la plus courte) et les fins de
     * ligne : la requête fait donc moins que le plafond de la requête (OCTETS_D_UNE_REQUETE), et le 414 de
     * Serveur.traiter, seconde barrière, n'arrive pas. Elle atteint le module (400, motif 1 : un nombre de plus de 64
     * bits) ; un octet de plus, la tête est refusée (431), jamais par le plafond de la requête (414).
     */
    private static void plusLongueRequete(String id, String groupe, int port) throws IOException {
        String debut = "GET /suivant?";
        String fin = " HTTP/1.1\r\nHost:127.0.0.1:" + port + "\r\n\r\n";
        int q = Serveur.TETE_MAX - debut.length() - fin.length();
        byte[] juste = (debut + "n=" + "1".repeat(q - 2) + fin).getBytes(StandardCharsets.US_ASCII);
        byte[] trop = (debut + "n=" + "1".repeat(q - 1) + fin).getBytes(StandardCharsets.US_ASCII);
        int avant = journal().lines().toList().size();
        Reponse r = brut(port, juste);
        List<String> j1 = lignesApres(journal(), avant);
        avant = journal().lines().toList().size();
        Reponse r2 = brut(port, trop);
        List<String> j2 = lignesApres(journal(), avant);
        String g400 = corpsDe(400);
        String g431 = corpsDe(431);
        boolean ok = juste.length == Serveur.TETE_MAX && q < Hote.OCTETS_D_UNE_REQUETE && r.code() == 400
                && r.texte().equals(g400) && j1.size() == 1 && j1.get(0).contains(" GET /suivant 400 refus motif 1 ")
                && r2.code() == 431 && r2.texte().equals(g431) && j2.size() == 1 && j2.get(0).contains(" 431 ")
                && j2.get(0).contains("tete de plus de " + Serveur.TETE_MAX + " octets");
        ligne(ok, id, groupe, "la plus longue requete qu'une tete de " + Serveur.TETE_MAX + " octets puisse porter : " + q
                + " octets (GET /suivant, Host sans espace, port de " + String.valueOf(port).length() + " chiffres), "
                + (q < Hote.OCTETS_D_UNE_REQUETE ? "moins" : "PAS moins") + " que le plafond de la requete ("
                + Hote.OCTETS_D_UNE_REQUETE + ") : " + r.dire() + ", journal : " + String.join(" | ", j1)
                + " ; un octet de plus : " + r2.dire() + ", journal : " + String.join(" | ", j2));
    }

    private static final java.util.regex.Pattern MOTIF_DE_REFERENCE = java.util.regex.Pattern.compile(
            "([!#$%&'*+.^_`|~0-9A-Za-z-]+):[ \\t]*([\\x20-\\x7E\\t]*?)[ \\t]*");

    /** Ce que rend le motif de référence pour cette ligne : {le nom en minuscules, la valeur}, ou null (400). */
    private static String[] selonLeMotifDeReference(String ligne) {
        java.util.regex.Matcher m = MOTIF_DE_REFERENCE.matcher(ligne);
        return m.matches() ? new String[] {m.group(1).toLowerCase(Locale.ROOT), m.group(2)} : null;
    }

    /**
     * HT16i : Serveur.entete, la boucle qui lit un en-tête, accepte et rend exactement ce que rend un motif de
     * référence (le nom en minuscules, la valeur sans les espaces et tabulations de ses bouts), sur toutes
     * les lignes de 0 à 5 caractères d'un alphabet de 14 (des lettres, un chiffre, `-`, `!`, `:`, l'espace, la
     * tabulation, `"`, NUL, 0x1F, 0x7F, 0x80, 0xE9) et sur des lignes choisies.
     */
    private static void entetes(String id, String groupe) {
        char[] alphabet = {'a', 'Z', '7', '-', '!', ':', ' ', '\t', '"', '\u0000', '\u001f', '\u007f', '\u0080', '\u00e9'};
        List<String> ecarts = new ArrayList<>();
        long[] compte = new long[4];
        int[] indices = new int[5];
        for (int longueur = 0; longueur <= 5; longueur++) {
            java.util.Arrays.fill(indices, 0);
            while (true) {
                char[] c = new char[longueur];
                for (int k = 0; k < longueur; k++) {
                    c[k] = alphabet[indices[k]];
                }
                comparerUnEntete(new String(c), ecarts, compte);
                int k = longueur - 1;
                while (k >= 0 && ++indices[k] == alphabet.length) {
                    indices[k--] = 0;
                }
                if (k < 0) {
                    break;
                }
            }
        }
        long exhaustives = compte[0];
        String[] choisies = {"Host: 127.0.0.1:8080", "Host:127.0.0.1:8080", "Host: \t127.0.0.1:8080 \t ", "host:x",
            "X-Huit: \u00e9", "X :y", " X:y", ":y", ":", "X:", "X: ", "X:\t\t", "X:a b", "X: a\tb \t", "X::", "X:a:b:",
            "x-y_z.w~!#$%&'*+^`|:v", "X\u0080:y", "X(:y", "X:\u007f", "X:\u0000", "X:a\u001fb", "X:" + " ".repeat(60)
            + "\u0080", "X:" + " ".repeat(60) + "a" + " ".repeat(60), "X:\t" + " \t".repeat(30) + "\u00ff",
            "Origin: http://127.0.0.1:1", "Sec-Fetch-Site: same-origin "};
        for (String s : choisies) {
            comparerUnEntete(s, ecarts, compte);
        }
        ligne(compte[3] == 0 && compte[1] > 0 && compte[2] > 0, id, groupe, "Serveur.entete rend exactement ce que"
                + " rend un motif de reference : " + compte[0] + " lignes (" + exhaustives + " : toutes"
                + " celles de 0 a 5 caracteres sur 14 ; " + choisies.length + " choisies), " + compte[1]
                + " admises, " + compte[2] + " refusees, " + compte[3] + " ecart(s)" + (ecarts.isEmpty() ? ""
                : ", dont : " + String.join(" ; ", ecarts)));
    }

    /** Compare la boucle au motif de référence sur une ligne : compte[0] lignes, [1] admises, [2] refusées, [3] écarts. */
    private static void comparerUnEntete(String ligne, List<String> ecarts, long[] compte) {
        String[] attendu = selonLeMotifDeReference(ligne);
        String[] vu = Serveur.entete(ligne);
        compte[0]++;
        compte[attendu == null ? 2 : 1]++;
        if (!java.util.Arrays.equals(attendu, vu)) {
            compte[3]++;
            if (ecarts.size() < 5) {
                ecarts.add(montrer(ligne) + " : le motif " + (attendu == null ? "refuse" : "rend " + montrer(attendu[0])
                        + ", " + montrer(attendu[1])) + ", la boucle " + (vu == null ? "refuse" : "rend " + montrer(vu[0])
                        + ", " + montrer(vu[1])));
            }
        }
    }

    /** Un texte, ses caractères hors de l'ASCII imprimable écrits \xNN. */
    private static String montrer(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            b.append(c >= 0x20 && c < 0x7F ? String.valueOf(c) : String.format("\\x%02X", (int) c));
        }
        return b.append('"').toString();
    }

    /**
     * HT17d (les autres motifs) : le motif de la ligne de requête, le seul encore appliqué à des octets du réseau, sur
     * deux lignes de requête presque aussi longues que la tête, faites pour le faire revenir en arrière (un chemin de
     * 8 000 octets suivi d'une version mal écrite ; 8 000 espaces après la méthode) : refusées (400) en moins d'une
     * seconde chacune, et le serveur sert ensuite.
     */
    private static void ligneDeRequeteLongue(String id, String groupe, int port) throws Exception {
        String host = "\r\nHost: 127.0.0.1:" + port + "\r\n\r\n";
        byte[] chemin = ("GET /suivant?n=" + "1".repeat(8000) + " HTTP/1.x" + host).getBytes(StandardCharsets.US_ASCII);
        byte[] espaces = ("GET" + " ".repeat(8000) + "/suivant?n=41 HTTP/1.1" + host).getBytes(StandardCharsets.US_ASCII);
        int avant = journal().lines().toList().size();
        Envoi a = enMorceaux(port, new byte[][] {chemin}, new long[] {0}, 10_000);
        Envoi b = enMorceaux(port, new byte[][] {espaces}, new long[] {0}, 10_000);
        byte[] ordinaire = ("GET /suivant?n=41 HTTP/1.1" + host).getBytes(StandardCharsets.US_ASCII);
        Envoi c = enMorceaux(port, new byte[][] {ordinaire}, new long[] {0}, 10_000);
        List<String> j = lignesApres(journal(), avant);
        String g = corpsDe(400);
        boolean ok = chemin.length <= Serveur.TETE_MAX && espaces.length <= Serveur.TETE_MAX
                && a.reponse().code() == 400 && a.reponse().texte().equals(g) && a.reponse().ms() < 1000
                && b.reponse().code() == 400 && b.reponse().texte().equals(g) && b.reponse().ms() < 1000
                && c.reponse().code() == 200 && c.reponse().texte().equals("42") && j.size() == 3
                && j.get(0).contains("ligne de requete mal formee") && j.get(1).contains("ligne de requete mal formee");
        ligne(ok, id, groupe, "deux lignes de requete de " + (chemin.length - host.length()) + " et " + (espaces.length
                - host.length()) + " octets faites pour le retour arriere du motif de la ligne de requete : "
                + a.reponse().dire() + " ; " + b.reponse().dire() + " ; ensuite GET /suivant?n=41 : " + c.reponse().dire()
                + " ; journal : " + String.join(" | ", j));
    }

    private static byte[] tetePiegee(int port) {
        return (debutDeLaTetePiegee(port) + " ".repeat(espacesPieges(port)) + FIN_DE_LA_TETE_PIEGEE)
                .getBytes(StandardCharsets.ISO_8859_1);
    }

    private static final String FIN_DE_LA_TETE_PIEGEE = "\u0080\r\n\r\n";

    private static String debutDeLaTetePiegee(int port) {
        return "GET /suivant?n=41 HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nX:";
    }

    /** Le nombre d'espaces de la tête piégée : ce qui reste de TETE_MAX (8 134 sur un port de cinq chiffres). */
    private static int espacesPieges(int port) {
        return Serveur.TETE_MAX - debutDeLaTetePiegee(port).length() - FIN_DE_LA_TETE_PIEGEE.length();
    }

    /**
     * HT17b et HT17c : la tête piégée, chaque fois sur un serveur à part (le même hôte), avec son propre journal ;
     * sous l'ancien motif, ce serveur resterait pris des minutes, les autres essais non. HT17b : envoyée d'un coup :
     * refusée (400) en moins d'une seconde, et la durée que dit le journal (la lecture ET le contrôle) aussi ; puis le
     * même serveur sert GET /suivant?n=41 en moins d'une seconde. HT17c : envoyée lentement, en neuf morceaux (huit,
     * de 0 à 3 500 ms, puis l'octet 0x80 et la fin de la tête à 4 000 ms) : refusée par son contrôle (400, pas 408)
     * moins d'une seconde après son dernier octet, en moins de DELAI_DE_LA_TETE + DELAI_D_UNE_LECTURE ms en tout, ce
     * que dit aussi le journal : le temps d'une tête, sa lecture ET son contrôle, reste sous cette borne.
     */
    private static void piege(String groupe, Hote h) throws Exception {
        String g = corpsDe(400);
        long borne = Serveur.DELAI_DE_LA_TETE + Serveur.DELAI_D_UNE_LECTURE;
        ByteArrayOutputStream jb = new ByteArrayOutputStream();
        try (Serveur vb = Serveur.demarrer(h, 0, new PrintStream(jb, true, StandardCharsets.UTF_8))) {
            byte[] t = tetePiegee(vb.port());
            Envoi e = enMorceaux(vb.port(), new byte[][] {t}, new long[] {0}, 10_000);
            String j = jb.toString(StandardCharsets.UTF_8).trim();
            byte[] ordinaire = ("GET /suivant?n=41 HTTP/1.1\r\nHost: 127.0.0.1:" + vb.port() + "\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII);
            Envoi apres = enMorceaux(vb.port(), new byte[][] {ordinaire}, new long[] {0}, 10_000);
            boolean ok = t.length == Serveur.TETE_MAX && e.reponse().code() == 400 && e.reponse().texte().equals(g)
                    && e.reponse().ms() < 1000 && j.lines().count() == 1 && j.contains(" - 400 - ")
                    && j.endsWith(" ms : en-tete mal forme (ligne 2)") && duree(j) >= 0 && duree(j) < 1000
                    && apres.reponse().code() == 200 && apres.reponse().texte().equals("42")
                    && apres.reponse().ms() < 1000;
            ligne(ok, "HT17b", groupe, "une tete faite pour ralentir un motif (" + t.length + " octets : X:, "
                    + espacesPieges(vb.port()) + " espaces, l'octet 0x80), envoyee d'un coup : " + e.reponse().dire()
                    + " ; journal : " + Hote.texte(j) + " ; ensuite GET /suivant?n=41 : " + apres.reponse().dire());
        }
        ByteArrayOutputStream jc = new ByteArrayOutputStream();
        try (Serveur vc = Serveur.demarrer(h, 0, new PrintStream(jc, true, StandardCharsets.UTF_8))) {
            byte[] t = tetePiegee(vc.port());
            int corps = t.length - 5;
            byte[][] morceaux = new byte[9][];
            long[] heures = new long[9];
            for (int k = 0; k < 8; k++) {
                morceaux[k] = java.util.Arrays.copyOfRange(t, corps * k / 8, corps * (k + 1) / 8);
                heures[k] = 500L * k;
            }
            morceaux[8] = java.util.Arrays.copyOfRange(t, corps, t.length);
            heures[8] = 4000;
            Envoi e = enMorceaux(vc.port(), morceaux, heures, 10_000);
            String j = jc.toString(StandardCharsets.UTF_8).trim();
            boolean ok = e.reponse().code() == 400 && e.reponse().texte().equals(g) && e.dernier() >= 4000
                    && e.apresLeDernier() < 1000 && e.reponse().ms() < borne && j.lines().count() == 1
                    && j.endsWith(" ms : en-tete mal forme (ligne 2)") && duree(j) >= 3500 && duree(j) < borne;
            ligne(ok, "HT17c", groupe, "la meme tete envoyee en 9 morceaux, le dernier (0x80 et la fin de la tete) a "
                    + e.dernier() + " ms : " + e.reponse().dire() + ", " + e.apresLeDernier() + " ms apres le dernier"
                    + " octet ; journal : " + Hote.texte(j) + " ; borne d'une tete, lecture et controle : " + borne
                    + " ms");
        }
    }

    /**
     * HT18 et HT19 : la ligne de commande. Les refus sont joués dans ce processus (Serveur.executer rend la main avant
     * de servir) : sans `--empreinte-du-manifeste`, elle refuse de servir (code 2) ; une empreinte mal écrite ou un
     * temps maximal hors de 1 à 60 000 ms aussi (code 2) ; avec une empreinte fausse, l'hôte refuse le module (code 1) ;
     * un module compilé sans --http est refusé (code 1). Avec la bonne, elle sert : une JVM fille, arrêtée par cet essai.
     */
    private static void commande(String classpath, Path service, String empreinte, Path sansHttp) throws Exception {
        String groupe = "commande";
        String d = service.toString();
        Sortie s1 = ici(d);
        ligne(s1.code() == 2 && s1.texte().contains("--empreinte-du-manifeste est obligatoire"), "HT18", groupe,
                "Serveur <dossier> sans empreinte : code " + s1.code() + ", " + premiere(s1.texte()));
        Sortie s2 = ici(d, "--empreinte-du-manifeste", "0".repeat(64));
        ligne(s2.code() == 1 && s2.texte().startsWith("REFUSE : empreinte de manifeste.txt differente"), "HT18b", groupe,
                "avec une empreinte fausse : code " + s2.code() + ", " + premiere(s2.texte()));
        String e3 = sha256(Files.readAllBytes(sansHttp.resolve("manifeste.txt")));
        Sortie s3 = ici(sansHttp.toString(), "--empreinte-du-manifeste", e3);
        ligne(s3.code() == 1 && s3.texte().contains("--http"), "HT18c", groupe, "un module compile sans --http :"
                + " code " + s3.code() + ", " + premiere(s3.texte()));
        Sortie s4 = ici(d, "--empreinte-du-manifeste", empreinte.toUpperCase(Locale.ROOT));
        ligne(s4.code() == 2 && s4.texte().contains("64 chiffres hexadecimaux"), "HT18d", groupe, "une empreinte en"
                + " majuscules : code " + s4.code() + ", " + premiere(s4.texte()));
        Sortie s5 = ici(d, "--empreinte-du-manifeste", empreinte, "--temps-max", "0");
        Sortie s6 = ici(d, "--empreinte-du-manifeste", empreinte, "--port", "80");
        ligne(s5.code() == 2 && s5.texte().contains("temps maximal de 0 ms") && s6.code() == 1
                && s6.texte().contains("aucun port privilegie"), "HT18e", groupe, "--temps-max 0 : code " + s5.code() + ", "
                + premiere(s5.texte()) + " ; --port 80 : code " + s6.code() + ", " + premiere(s6.texte()));
        String vu;
        try (Serveur sans = Serveur.demarrer(Hote.charger(service, new Hote.Options(2000, null, null)), 0,
                SORTIE_DU_JOURNAL)) {
            vu = "demarre sur le port " + sans.port();
        } catch (Hote.Refuse x) {
            vu = "REFUSE : " + x.getMessage();
        }
        ligne(vu.startsWith("REFUSE") && vu.contains("obligatoire pour servir"), "HT18f", groupe, "Serveur.demarrer"
                + " d'un hote charge sans empreinte du manifeste : " + Hote.texte(vu));
        // La bonne empreinte : le serveur démarre dans la JVM fille, sur un port choisi par le système.
        List<String> c = new ArrayList<>(List.of(java(), "-Xmx256m", "-cp", classpath, "Serveur", service.toString(),
                "--empreinte-du-manifeste", empreinte));
        Process p = new ProcessBuilder(c).redirectErrorStream(true).start();
        try {
            InputStream in = p.getInputStream();
            StringBuilder lu = new StringBuilder();
            long fin = System.nanoTime() + 20_000_000_000L;
            while (System.nanoTime() < fin && lu.indexOf("\n") < 0) {
                if (in.available() > 0) {
                    lu.append((char) in.read());
                } else if (!p.isAlive()) {
                    break;
                } else {
                    Thread.sleep(20);
                }
            }
            String premiere = lu.toString().trim();
            int port = -1;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^SERT : http://127\\.0\\.0\\.1:([0-9]+)/")
                    .matcher(premiere);
            if (m.find()) {
                port = Integer.parseInt(m.group(1));
            }
            Reponse r = port > 0 ? get(port, "/suivant?n=41") : new Reponse(-1, List.of(), new byte[0], 0);
            ligne(port > 0 && r.code() == 200 && r.texte().equals("42") && !premiere.contains("sans ce controle"), "HT19", groupe,
                    "avec la bonne empreinte : "
                    + Hote.texte(premiere) + " ; GET /suivant?n=41 : " + r.dire());
        } finally {
            p.destroy();
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                p.waitFor(5, TimeUnit.SECONDS);
            }
        }
        ligne(!p.isAlive(), "HT19b", groupe, "la JVM fille du serveur est arretee par l'essai (code " + p.exitValue()
                + ")");
    }

    private record Sortie(int code, String texte) {
    }

    /**
     * compté ici et non demandé à l'hôte : 8 fois la mémoire du manifeste, 40 corps (le plus grand du manifeste, sous
     * un demi-Mio), 64 octets par octet du module, 96 Mio ; en Mio.
     */
    private static long besoin(Path module) throws IOException {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^memoire\t([0-9]+)\t").matcher(Files.readString(
                module.resolve("manifeste.txt")));
        long pages = m.find() ? Long.parseLong(m.group(1)) : 0;
        long mio = 1024 * 1024;
        long corps = -16;
        for (String l : Files.readAllLines(module.resolve("manifeste.txt"))) {
            String[] c = l.split("\t");
            if (c[0].equals("ecriture") && c[1].startsWith("POST ")) {
                corps = Math.max(corps, Long.parseLong(c[c.length - 1]));
            }
        }
        return (8 * pages * 65536 + 40 * (corps + 16) + 64 * Files.size(module.resolve("module.wasm")) + 96 * mio + mio - 1) / mio;
    }

    private static Sortie sousUnTas(String classpath, long mio, Path module, String... options) throws Exception {
        List<String> c = new ArrayList<>(List.of(java(), "-XX:+UseG1GC", "-Xmx" + mio + "m", "-cp", classpath, "Serveur",
                module.toString(), "--empreinte-du-manifeste", sha256(Files.readAllBytes(module.resolve("manifeste.txt")))));
        c.addAll(List.of(options));
        Path sortie = Files.createTempFile(module.toAbsolutePath().getParent(), "tas-", ".txt");
        Process p = new ProcessBuilder(c).redirectErrorStream(true).redirectOutput(sortie.toFile()).start();
        try {
            long fin = System.nanoTime() + 20_000_000_000L;
            while (p.isAlive() && System.nanoTime() < fin && !Files.readString(sortie).contains("SERT : ")) {
                Thread.sleep(50);
            }
            int code = p.isAlive() ? -1 : p.exitValue();
            return new Sortie(code, Files.readString(sortie).trim());
        } finally {
            p.destroyForcibly();
            p.waitFor(5, TimeUnit.SECONDS);
            Files.deleteIfExists(sortie);
        }
    }

    /**
     * Le port demandé est déjà pris par l'essai : un serveur qui écouterait d'abord rendrait 1 (« ne peut pas ecouter
     * »).
     */
    private static void leTas(String classpath, Path service, Path echo, Path oui, Path avecBadge) throws Exception {
        String groupe = "tas";
        long faut = besoin(service);
        try (java.net.ServerSocket pris = new java.net.ServerSocket(0, 1, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}))) {
            String p = String.valueOf(pris.getLocalPort());
            Sortie s = sousUnTas(classpath, 64, service, "--port", p);
            String phrase = "REFUSE : le tas de la machine Java est trop petit pour 8 appels a la fois : il faut " + faut + " Mio (8 fois"
                    + " la memoire du module, 7936 Kio, plus le module charge et une marge de 96 Mio), 64 Mio au plus sont"
                    + " disponibles ; relancer java avec l'option -Xmx256m";
            ligne(s.code() == 4 && s.texte().equals(phrase), "TA01", groupe, "sous -Xmx64m, sur un port deja pris : code " + s.code() + ", " + Hote.texte(s.texte()));
            Sortie b = sousUnTas(classpath, 64, avecBadge, "--port-de-la-base", p, "--base", "aucune", "--role", "un", "--role-du-badge",
                    "deux", "--role-de-l-etat", "trois", Base.SANS_MOT_DE_PASSE);
            Sortie c = sousUnTas(classpath, besoin(avecBadge), avecBadge, "--port-de-la-base", p, "--base", "aucune", "--role", "un",
                    "--role-du-badge", "deux", "--role-de-l-etat", "trois", Base.SANS_MOT_DE_PASSE);
            // La même, sans dire comment la base sait qui lui parle : refusée avant toute connexion.
            Sortie d = sousUnTas(classpath, besoin(avecBadge), avecBadge, "--port-de-la-base", p, "--base", "aucune", "--role", "un",
                    "--role-du-badge", "deux", "--role-de-l-etat", "trois");
            Sortie f = sousUnTas(classpath, besoin(avecBadge), avecBadge, "--port-de-la-base", p, "--base", "aucune", "--role", "un",
                    "--role-du-badge", "deux", "--role-de-l-etat", "trois", "--secrets-de-la-base", "absent", Base.SANS_MOT_DE_PASSE);
            ligne(d.code() == 2 && d.texte().startsWith("ERREUR : --secrets-de-la-base est exige") && f.code() == 2
                    && f.texte().startsWith("ERREUR : --secrets-de-la-base et " + Base.SANS_MOT_DE_PASSE + " ne vont pas ensemble"),
                    "TA06", groupe, "un module avec badge ne se sert pas sans mots de passe de la base : sans fichier, code "
                    + d.code() + " (" + premiere(d.texte()) + ") ; avec le fichier et l'option de developpement, code " + f.code());
            ligne(b.code() == 4 && c.code() == 1 && c.texte().startsWith("REFUSE") && !c.texte().contains("tas de la machine"), "TA04",
                    groupe, "un module avec badge, sans pilote ni base : sous 64 Mio, code " + b.code() + " (le tas, avant la base) ; sous "
                    + besoin(avecBadge) + ", code " + c.code() + " (la base) : " + premiere(c.texte()));
        }
        Sortie dessous = sousUnTas(classpath, faut - 1, service);
        ligne(dessous.code() == 4, "TA02", groupe, "un Mio sous le seuil (-Xmx" + (faut - 1) + "m) : code " + dessous.code() + ", "
                + premiere(dessous.texte()));
        Sortie dessus = sousUnTas(classpath, faut, service);
        ligne(dessus.code() == -1 && dessus.texte().startsWith("SERT : "), "TA03", groupe, "au seuil (-Xmx" + faut + "m) : "
                + premiere(dessus.texte()));
        List<String> vus = new ArrayList<>();
        boolean exact = true;
        for (Path m : List.of(service, echo, oui)) {
            Hote h = Hote.charger(m, new Hote.Options(2000, null, null));
            long n = besoin(m) * 1024 * 1024;
            exact &= h.refusDuTas(n) == null && h.refusDuTas(n - 1) != null;
            vus.add(m.getFileName() + " " + h.tasNecessaire());
        }
        ligne(exact && vus.equals(List.of("service 159", "echo 98", "oui 97")), "TA05", groupe, "le besoin suit la memoire de chaque module, a"
                + " l'octet pres : " + vus + " Mio");
    }

    /** La ligne de commande du serveur, jouée dans ce processus : seulement pour les cas qui rendent la main. */
    private static Sortie ici(String... arguments) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        PrintStream p = new PrintStream(o, true, StandardCharsets.UTF_8);
        int code = Serveur.executer(arguments, p, p);
        return new Sortie(code, o.toString(StandardCharsets.UTF_8).trim());
    }

    private static String java() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    private static String premiere(String t) {
        int k = t.indexOf('\n');
        return Hote.texte(k < 0 ? t : t.substring(0, k).trim());
    }

    /**
     * HT24 : la seconde barrière (Hote.fauteDuJson) sur des JSON écrits à la main : la forme exacte du compilateur
     * passe, toute autre est refusée, même un JSON valide.
     */
    private static void json(String groupe) {
        Hote.TypeDeRoute entier = new Hote.TypeDeRoute('I', true, 0, 1000, "Int<0..1000>");
        Hote.TypeDeRoute libre = new Hote.TypeDeRoute('I', false, Long.MIN_VALUE, Long.MAX_VALUE, "Int");
        Hote.TypeDeRoute bool = new Hote.TypeDeRoute('B', false, 0, 1, "Bool");
        Hote.TypeDeRoute texte = new Hote.TypeDeRoute('T', true, 1, 3, "Text<1..3>");
        String[][] bons = {{"I", "42"}, {"I", "0"}, {"L", "-9223372036854775808"}, {"B", "true"}, {"B", "false"},
            {"T", "\"abc\""}, {"T", "\"\\\"\""}, {"T", "\"\\\\\""}, {"T", "\"\\u001f\""}, {"T", "\"\u00e9t\u00e9\""}};
        String[][] mauvais = {{"I", "042"}, {"I", "-0"}, {"I", "+1"}, {"I", "1001"}, {"I", " 42"}, {"I", "4e1"},
            {"L", "9223372036854775808"}, {"B", "1"}, {"B", "True"}, {"T", "abc"}, {"T", "\"\""}, {"T", "\"abcd\""},
            {"T", "\"a\nb\""}, {"T", "\"\\n\""}, {"T", "\"\\u0041\""}, {"T", "\"\\u001F\""}, {"T", "\"\\u0000\""},
            {"T", "\"a\"b\""}, {"T", "\"\\\""}, {"T", "\"\\/\""}};
        List<String> fautes = new ArrayList<>();
        for (String[] c : bons) {
            Hote.TypeDeRoute t = c[0].equals("I") ? entier : c[0].equals("L") ? libre : c[0].equals("B") ? bool : texte;
            String f = Hote.fauteDuJson(t, c[1].getBytes(StandardCharsets.UTF_8));
            if (f != null) {
                fautes.add("refuse a tort " + Hote.texte(c[1]) + " (" + f + ")");
            }
        }
        for (String[] c : mauvais) {
            Hote.TypeDeRoute t = c[0].equals("I") ? entier : c[0].equals("L") ? libre : c[0].equals("B") ? bool : texte;
            if (Hote.fauteDuJson(t, c[1].getBytes(StandardCharsets.UTF_8)) == null) {
                fautes.add("admis a tort " + Hote.texte(c[1]));
            }
        }
        ligne(fautes.isEmpty(), "HT24", groupe, bons.length + " JSON de la forme du compilateur admis, " + mauvais.length
                + " autres refuses (zero en tete, -0, +1, hors bornes, au-dela des 64 bits, 1 pour un Bool, \\n,"
                + " \\u0041, \\u001F en majuscules, NUL, guillemet nu, barre finale, \\/)" + (fautes.isEmpty() ? ""
                : " : " + String.join(" ; ", fautes)));
    }

    private static String sha256(byte[] o) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(o));
    }
}
