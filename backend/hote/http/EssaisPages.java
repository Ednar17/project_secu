import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;

/**
 * sans base : une page de lignes, du module compilé depuis hote\http\pages.lg (dans Endive) à la seconde barrière
 * de l'hôte (Hote.verifierUnePage). Les lignes sont celles que l'essai donne, par Hote.pageSurDesLignes, un accès
 * réservé au banc. Le JSON rendu est comparé à des textes écrits ici, puis relu par un lecteur JSON écrit ici : ni
 * l'un ni l'autre ne vient de l'hôte. La base, la règle de lecture, la session et le quota :
 * hote\base\EssaisLectures.java. Joué par EssaisHttp, dont ces lignes complètent le bilan.
 */
final class EssaisPages {

    private EssaisPages() {
    }

    private static final String GROUPE = "pages";
    private static final String ROUTE = "GET /notes";
    private static final String CURSEUR = "apres=";
    private static final Hote.LecteurDePage JAMAIS = (q, apres) -> {
        throw new IllegalStateException("la base est lue alors que la requete est refusee");
    };

    private static void ligne(boolean ok, String id, String texte) {
        EssaisHttp.ligne(ok, id, GROUPE, texte);
    }

    static void jouer(Path module, Path comptes, Path travail) throws Exception {
        Hote h = charger(module);
        try {
            formes(h, module);
            texteExact(h);
            auHasard(h);
            coupes(h);
            curseurs(h);
            parcours(h);
            lignesFausses(h);
            modulesFausses(module, travail);
            manifestesFausses(module, travail);
            comptes(comptes, travail);
            autreCle(module, travail);
        } catch (Exception e) {
            ligne(false, "PG/X", "essai interrompu : " + e.getClass().getSimpleName() + " : " + e.getMessage());
        }
    }

    private static Hote charger(Path module) throws Exception {
        return Hote.chargerPourLeBanc(module, options(module));
    }

    private static Hote.Options options(Path module) throws Exception {
        return new Hote.Options(10_000, null, sha256(Files.readAllBytes(module.resolve("manifeste.txt"))));
    }

    private static String sha256(byte[] o) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(o));
    }

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** Une ligne de Note, dans l'ordre de la déclaration (le Secret n'en est pas). */
    private static Object[] note(UUID id, String titre, String corps, UUID auteur, long n, long petit, boolean publique) {
        return new Object[] {id, titre, corps, auteur, n, petit, publique};
    }

    private static Object[] simple(UUID id, String corps) {
        return note(id, "t", corps, new UUID(0, 1), 0, 0, true);
    }

    private static UUID cle(long k) {
        return new UUID(k, 0x8000000000000000L | k);
    }

    private static Hote.LecteurDePage rend(List<Object[]> lignes) {
        return (q, apres) -> lignes;
    }

    private static String texte(Hote.Issue i) {
        return i.genre().equals("rend") ? new String(i.octets(), StandardCharsets.UTF_8) : i.dire();
    }

    // ------------------------------------------------------------------ les routes rendues par pages

    /** PG01 : quelles routes rendent des pages ; PG02 : l'accès d'essai est fermé hors du banc. */
    private static void formes(Hote h, Path module) throws Exception {
        String notes = texte(h.pageSurDesLignes(ROUTE, b(""), rend(List.of())));
        String encore = texte(h.pageSurDesLignes("GET /encore", b(""), rend(List.of())));
        String etiquettes = texte(h.pageSurDesLignes("GET /etiquettes", b(""), rend(List.<Object[]>of(new Object[] {"rouge",
            new UUID(0, 5)}))));
        Hote.Issue comptes = h.pageSurDesLignes("GET /comptes", b(""), JAMAIS);
        Hote.Issue inconnue = h.pageSurDesLignes("GET /rien", b(""), JAMAIS);
        String vide = "{\"lignes\":[],\"suite\":null}";
        ligne(notes.equals(vide) && encore.equals(vide) && etiquettes.equals("{\"lignes\":[{\"nom\":\"rouge\",\"id\":"
                + "\"00000000-0000-0000-0000-000000000005\"}],\"suite\":null}") && comptes.genre().equals("avant")
                && inconnue.genre().equals("avant"), "PG01", "deux routes d'une table et une d'une autre rendent leur page ("
                + notes + " ; " + etiquettes + ") ; la table des comptes, jamais : " + comptes.dire());
        String dehors = Hote.charger(module, options(module)).pageSurDesLignes(ROUTE, b(""), JAMAIS).dire();
        ligne(dehors.contains(Hote.HORS_DU_BANC), "PG02", "l'acces d'essai, sur un hote charge comme le serveur : " + dehors);
    }

    /** PG03 : le JSON d'une page, octet pour octet, contre un texte écrit à la main. */
    private static void texteExact(Hote h) {
        String piege = "\"\\/\b\n\t\u001f\u007f\u00e9\u2028\ud83d\ude00</script>";
        List<Object[]> l = List.of(
                note(new UUID(0, 1), "a", "", new UUID(-1, -1), Long.MIN_VALUE, -5, true),
                note(new UUID(0x0123456789abcdefL, 0xfedcba9876543210L), piege, "\u0001", new UUID(0, 0), Long.MAX_VALUE, 1000,
                        false),
                note(new UUID(-1, -1), "'; DROP TABLE x --", "{\"suite\":null}", new UUID(0x00ff00ff00ff00ffL, 7), 0, 0, true));
        String attendu = "{\"lignes\":[{\"id\":\"00000000-0000-0000-0000-000000000001\",\"titre\":\"a\",\"corps\":\"\","
                + "\"auteur\":\"ffffffff-ffff-ffff-ffff-ffffffffffff\",\"n\":-9223372036854775808,\"petit\":-5,"
                + "\"publique\":true},{\"id\":\"01234567-89ab-cdef-fedc-ba9876543210\",\"titre\":\"\\\"\\\\/\\u0008\\u000a"
                + "\\u0009\\u001f\u007f\u00e9\u2028\ud83d\ude00</script>\",\"corps\":\"\\u0001\",\"auteur\":"
                + "\"00000000-0000-0000-0000-000000000000\",\"n\":9223372036854775807,\"petit\":1000,\"publique\":false},"
                + "{\"id\":\"ffffffff-ffff-ffff-ffff-ffffffffffff\",\"titre\":\"'; DROP TABLE x --\",\"corps\":"
                + "\"{\\\"suite\\\":null}\",\"auteur\":\"00ff00ff-00ff-00ff-0000-000000000007\",\"n\":0,\"petit\":0,"
                + "\"publique\":true}],\"suite\":null}";
        String vu = texte(h.pageSurDesLignes(ROUTE, b(""), rend(l)));
        ligne(vu.equals(attendu), "PG03", "trois lignes, chaque type a ses extremes, guillemets, barres, controles, DEL, U+2028,"
                + " emoji : " + (vu.equals(attendu) ? "le JSON ecrit a la main, octet pour octet ; ni `code` (Secret) ni autre"
                + " champ" : "DIFFERENT : " + vu));
    }

    /** PG04 : 300 pages tirées au hasard, relues par le lecteur JSON d'ici : les mêmes valeurs, les mêmes champs. */
    private static void auHasard(Hote h) {
        Random z = new Random(20261224);
        String[] morceaux = {"a", "\"", "\\", "\u0001", "\u001f", "\u007f", "\u00e9", "\u20ac", "\ud83d\ude00", " ", "}", "\n"};
        List<String> ecarts = new ArrayList<>();
        int lignes = 0;
        for (int tour = 0; tour < 300 && ecarts.size() < 3; tour++) {
            TreeMap<String, Object[]> m = new TreeMap<>();
            int n = z.nextInt(22);
            while (m.size() < n) {
                UUID id = new UUID(z.nextLong(), z.nextLong());
                StringBuilder t = new StringBuilder("x");
                StringBuilder c = new StringBuilder();
                for (int k = z.nextInt(20); k > 0; k--) {
                    t.append(morceaux[z.nextInt(morceaux.length)]);
                    c.append(morceaux[z.nextInt(morceaux.length)]);
                }
                m.put(id.toString(), note(id, t.toString(), c.toString(), new UUID(z.nextLong(), z.nextLong()),
                        z.nextLong() >> z.nextInt(64), z.nextInt(1006) - 5, z.nextBoolean()));
            }
            List<Object[]> l = new ArrayList<>(m.values());
            String vu = texte(h.pageSurDesLignes(ROUTE, b(""), rend(l)));
            lignes += Math.min(n, 20);
            Object attendu = attendue(l.subList(0, Math.min(n, 20)), n > 20);
            Object lu;
            try {
                lu = new Lecteur(vu).tout();
            } catch (RuntimeException e) {
                lu = "illisible : " + e.getMessage();
            }
            if (!attendu.equals(lu)) {
                ecarts.add("tour " + tour + " : " + vu);
            }
        }
        ligne(ecarts.isEmpty(), "PG04", "300 pages tirees au hasard (graine 20261224), " + lignes + " lignes, relues par le"
                + " lecteur JSON de l'essai : ecarts " + ecarts);
    }

    private static Map<String, Object> attendue(List<Object[]> lignes, boolean suite) {
        String[] noms = {"id", "titre", "corps", "auteur", "n", "petit", "publique"};
        List<Object> l = new ArrayList<>();
        for (Object[] x : lignes) {
            Map<String, Object> o = new LinkedHashMap<>();
            for (int k = 0; k < noms.length; k++) {
                o.put(noms[k], x[k] instanceof UUID ? x[k].toString() : x[k]);
            }
            l.add(o);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("lignes", l);
        r.put("suite", suite ? lignes.get(lignes.size() - 1)[0].toString() : null);
        return r;
    }

    // ------------------------------------------------------------------ la taille d'une page

    /** Les lignes d'une page ; aucune pour ce qui n'est pas une page (une issue refusée), que l'essai compare alors. */
    @SuppressWarnings("unchecked")
    private static List<Object> lignesDe(String json) {
        return !json.startsWith("{") ? List.of() : (List<Object>) ((Map<String, Object>) new Lecteur(json).tout()).get("lignes");
    }

    private static Object suiteDe(String json) {
        return !json.startsWith("{") ? "pas une page : " + json : ((Map<?, ?>) new Lecteur(json).tout()).get("suite");
    }

    /** PG05 : au plus 20 lignes ; PG06 : au plus 65 536 octets de textes, une ligne au moins ; PG07 : la plus grosse page. */
    private static void coupes(Hote h) {
        StringBuilder vus = new StringBuilder();
        boolean ok = true;
        for (int n : new int[] {1, 19, 20, 21, 40, 100}) {
            List<Object[]> l = new ArrayList<>();
            for (int k = 1; k <= n; k++) {
                l.add(simple(cle(k), ""));
            }
            String vu = texte(h.pageSurDesLignes(ROUTE, b(""), rend(l)));
            int rendues = lignesDe(vu).size();
            Object suite = suiteDe(vu);
            ok &= rendues == Math.min(n, 20) && (n <= 20 ? suite == null : cle(20).toString().equals(suite));
            vus.append(n).append(" lues, ").append(rendues).append(" rendues, suite ").append(suite).append(" ; ");
        }
        ligne(ok, "PG05", "au plus 20 lignes, quoi que rende la base ; la suite est la cle de la derniere rendue : " + vus);
        // Les octets, et non les caractères : 20 000 emojis font 80 000 octets, plus que la page, et sortent seuls.
        String[] corps = {"x".repeat(20_000), "\ud83d\ude00".repeat(10_000), "\u20ac".repeat(20_000)};
        String gros = "\ud83d\ude00".repeat(20_000);
        int[][] cas = {{0, 3}, {1, 1}, {2, 1}};
        ok = true;
        vus.setLength(0);
        for (int[] c : cas) {
            List<Object[]> l = new ArrayList<>();
            for (int k = 1; k <= 5; k++) {
                l.add(simple(cle(k), corps[c[0]]));
            }
            String vu = texte(h.pageSurDesLignes(ROUTE, b(""), rend(l)));
            int rendues = lignesDe(vu).size();
            ok &= rendues == c[1] && cle(c[1]).toString().equals(suiteDe(vu));
            vus.append(corps[c[0]].getBytes(StandardCharsets.UTF_8).length).append(" octets : ").append(rendues).append(" ligne(s) ; ");
        }
        // Juste à la borne : 65 536 octets de textes en deux lignes passent, un de plus coupe.
        String juste = "x".repeat(16_384);
        for (int plus = 0; plus <= 1; plus++) {
            List<Object[]> l = new ArrayList<>();
            for (int k = 1; k <= 4; k++) {
                l.add(simple(cle(k), juste.substring(1) + (k == 4 && plus == 1 ? "y" : "")));
            }
            int rendues = lignesDe(texte(h.pageSurDesLignes(ROUTE, b(""), rend(l)))).size();
            ok &= rendues == 4 - plus;
            vus.append(65_536 + plus).append(" octets en 4 lignes : ").append(rendues).append(" ; ");
        }
        List<Object[]> seule = List.<Object[]>of(simple(cle(1), gros), simple(cle(2), ""));
        String vu = texte(h.pageSurDesLignes(ROUTE, b(""), rend(seule)));
        ok &= lignesDe(vu).size() == 1 && cle(1).toString().equals(suiteDe(vu));
        ligne(ok, "PG06", "au plus 65 536 octets de textes par page, et toujours une ligne : " + vus);
        List<Object[]> pire = new ArrayList<>();
        for (int k = 1; k <= 3; k++) {
            pire.add(simple(cle(k), "\u0001".repeat(20_000)));
        }
        Hote.Issue i = h.pageSurDesLignes(ROUTE, b(""), rend(pire));
        ligne(i.genre().equals("rend") && lignesDe(texte(i)).size() == 3, "PG07", "60 000 octets de controles, 6 octets de JSON"
                + " chacun : " + (i.genre().equals("rend") ? i.octets().length + " octets" : i.dire()) + " en " + i.millisecondes()
                + " ms");
    }

    // ------------------------------------------------------------------ le curseur

    /** PG08 : tout ce qui n'est pas vide ou `apres=` et un uuid en minuscules est refusé, avant toute lecture. */
    private static void curseurs(Hote h) {
        String u = "01234567-89ab-cdef-fedc-ba9876543210";
        Object[][] cas = {{"apres=", 7}, {"apres", 7}, {"Apres=" + u, 7}, {"after=" + u, 7}, {" apres=" + u, 7}, {"&", 7},
            {CURSEUR + u + "&apres=" + u, 7}, {CURSEUR + u + "&taille=1000", 7}, {"taille=1000", 7}, {"taille=1&" + CURSEUR + u, 7},
            {CURSEUR + u + "%20", 7}, {CURSEUR + u + "\u0000", 7}, {CURSEUR + u.substring(1), 7}, {CURSEUR + "{" + u + "}", 7},
            {CURSEUR + u.replace("-", ""), 7}, {CURSEUR + "null", 7}, {"%61pres=" + u, 7}, {"x".repeat(8192), 7},
            {CURSEUR + u.toUpperCase(java.util.Locale.ROOT), 11}, {CURSEUR + u.replace('a', 'A'), 11},
            {CURSEUR + u.replace('a', 'g'), 11}, {CURSEUR + u.replaceFirst("-", "0"), 11}, {CURSEUR + "0" + u.substring(0, 35), 11},
            {CURSEUR + "' OR 1=1 -- ".repeat(3), 11}, {CURSEUR + "%30" + u.substring(3), 11}, {CURSEUR + "\u00e9" + u.substring(2), 11}};
        List<String> faux = new ArrayList<>();
        for (Object[] c : cas) {
            Hote.Issue i = h.pageSurDesLignes(ROUTE, b((String) c[0]), JAMAIS);
            if (!i.genre().equals("refus") || i.motif() != (Integer) c[1]) {
                String s = (String) c[0];
                faux.add(Hote.texte(s.length() > 60 ? s.substring(0, 60) + "..." : s) + " : " + i.dire());
            }
        }
        ligne(faux.isEmpty(), "PG08", cas.length + " requetes qui ne sont ni vides ni `apres=<uuid en minuscules>` (une taille, un"
                + " tri, deux curseurs, des majuscules, un encodage, du SQL) : refus 7 ou 11, la base jamais lue ; faux : " + faux);
        // PG09 : 200 clés tirées : la requête d'une page suivante, et cette clé-là, exactement.
        Random z = new Random(8);
        int justes = 0;
        for (int k = 0; k < 200; k++) {
            UUID id = k == 0 ? new UUID(0, 0) : k == 1 ? new UUID(-1, -1) : new UUID(z.nextLong(), z.nextLong());
            UUID[] recu = new UUID[1];
            String[] sql = new String[1];
            Hote.Issue i = h.pageSurDesLignes(ROUTE, b(CURSEUR + id), (q, apres) -> {
                recu[0] = apres;
                sql[0] = q.sql();
                return List.of();
            });
            // Les deux bras de la règle partent chacun d'après la clé, et la réunion finit dans son ordre.
            justes += id.equals(recu[0]) && fois(sql[0], " AND \"id\" > ? ORDER BY \"id\" LIMIT 21)") == 2 && fois(sql[0], "?") == 2
                    && sql[0].endsWith(") AS \"p$1\" ORDER BY \"id\" LIMIT 21") && i.genre().equals("rend") ? 1 : 0;
        }
        // Une règle `always` n'a pas de bras : la requête d'une seule pièce.
        String[] piece = new String[2];
        for (int k = 0; k < 2; k++) {
            int n = k;
            h.pageSurDesLignes("GET /etiquettes", b(k == 0 ? "" : CURSEUR + cle(3)), (q, apres) -> {
                piece[n] = q.sql();
                return List.of();
            });
        }
        boolean entiere = "SELECT \"nom\", \"id\" FROM \"public\".\"Etiquette\" ORDER BY \"id\" LIMIT 21".equals(piece[0])
                && "SELECT \"nom\", \"id\" FROM \"public\".\"Etiquette\" WHERE \"id\" > ? ORDER BY \"id\" LIMIT 21".equals(piece[1]);
        String[] premiere = new String[1];
        UUID[] sans = {cle(1)};
        h.pageSurDesLignes(ROUTE, b(""), (q, apres) -> {
            premiere[0] = q.sql();
            sans[0] = apres;
            return List.of();
        });
        ligne(justes == 200 && entiere && sans[0] == null && fois(premiere[0], " AND \"id\" >= ? ORDER BY \"id\" LIMIT 21)") == 2
                && fois(premiere[0], "?") == 2, "PG09", "200 cles tirees,"
                + " les deux extremes comprises : la base recoit la cle du curseur, liee a la requete d'une page suivante : " + justes
                + " ; sans curseur, la premiere page : " + premiere[0]);
    }

    private static int fois(String s, String motif) {
        return s.split(java.util.regex.Pattern.quote(motif), -1).length - 1;
    }

    /** Une table tenue triée par l'essai, dans l'ordre des uuid de PostgreSQL (celui de leur texte), lue comme la base la lit. */
    private static Hote.LecteurDePage table(TreeMap<String, Object[]> t) {
        return (q, apres) -> new ArrayList<>((apres == null ? t : t.tailMap(apres.toString(), false)).values()).subList(0,
                Math.min(21, (apres == null ? t : t.tailMap(apres.toString(), false)).size()));
    }

    /** PG10 : la liste entière, page après page, pendant que d'autres lignes vont et viennent : ni doublon ni perte. */
    private static void parcours(Hote h) {
        Random z = new Random(9);
        List<String> ecarts = new ArrayList<>();
        int pages = 0;
        for (int tour = 0; tour < 20; tour++) {
            TreeMap<String, Object[]> t = new TreeMap<>();
            List<String> stables = new ArrayList<>();
            for (int k = z.nextInt(130); k > 0; k--) {
                UUID id = new UUID(z.nextLong(), z.nextLong());
                t.put(id.toString(), simple(id, "x".repeat(z.nextInt(9000))));
                stables.add(id.toString());
            }
            java.util.Collections.sort(stables);
            List<String> vues = new ArrayList<>();
            Object suite = "";
            while (suite != null) {
                String vu = texte(h.pageSurDesLignes(ROUTE, b(suite.equals("") ? "" : CURSEUR + suite), table(t)));
                for (Object l : lignesDe(vu)) {
                    vues.add((String) ((Map<?, ?>) l).get("id"));
                }
                suite = suiteDe(vu);
                pages++;
                if (suite != null && ((String) suite).startsWith("pas une page")) {
                    vues.add(suite.toString());
                    break;
                }
                // Entre deux pages, des lignes nouvelles, à une clé au hasard ; d'autres, de celles-là, retirées.
                for (int k = 0; k < 3; k++) {
                    UUID id = new UUID(z.nextLong(), z.nextLong());
                    t.put(id.toString(), simple(id, "nouvelle"));
                }
            }
            List<String> triees = new ArrayList<>(new java.util.TreeSet<>(vues));
            List<String> desStables = new ArrayList<>(vues);
            desStables.retainAll(stables);
            if (!vues.equals(triees) || !desStables.equals(stables)) {
                ecarts.add("tour " + tour + " : " + vues.size() + " vues, " + triees.size() + " distinctes, " + desStables.size()
                        + " des " + stables.size() + " presentes du debut a la fin");
            }
        }
        ligne(ecarts.isEmpty(), "PG10", "20 listes entieres, " + pages + " pages, trois lignes creees entre deux pages : chaque ligne"
                + " presente du debut a la fin vue une fois, aucune deux fois ; ecarts " + ecarts);
    }

    // ------------------------------------------------------------------ la seconde barrière

    /** PG11 : une base qui rendrait des lignes hors de l'ordre, en double, ou d'avant le curseur : rien ne sort. */
    private static void lignesFausses(Hote h) {
        Object[][] cas = {{"", List.of(cle(2), cle(1))}, {"", List.of(cle(1), cle(1))}, {CURSEUR + cle(5), List.of(cle(5))},
            {CURSEUR + cle(5), List.of(cle(3), cle(6))}, {CURSEUR + cle(1), List.of(new UUID(-1, 0), cle(2))}};
        List<String> faux = new ArrayList<>();
        for (Object[] c : cas) {
            List<Object[]> l = new ArrayList<>();
            for (Object id : (List<?>) c[1]) {
                l.add(simple((UUID) id, "secret-d-un-autre"));
            }
            Hote.Issue i = h.pageSurDesLignes(ROUTE, b((String) c[0]), rend(l));
            if (!i.genre().equals("hote") || i.octets() != null || !i.dire().contains("hors de l'ordre de la cle")
                    || i.dire().contains("secret-d-un-autre")) {
                faux.add(c[0] + " " + c[1] + " : " + i.dire());
            }
        }
        ligne(faux.isEmpty(), "PG11", cas.length + " lectures fausses (ordre, doublon, la cle du curseur, une cle d'avant, l'ordre"
                + " signe) : refusees, rien ne sort ; faux : " + faux);
    }

    private static int cherche(byte[] o, byte[] motif, int depuis) {
        for (int k = depuis; k <= o.length - motif.length; k++) {
            if (Arrays.equals(o, k, k + motif.length, motif, 0, motif.length)) {
                return k;
            }
        }
        return -1;
    }

    /** Le dossier d'un module dont ces octets sont remplacés, son manifeste à jour : l'hôte le charge. */
    private static Path fausse(Path module, Path travail, String nom, byte[] wasm, String manifeste) throws Exception {
        Path d = travail.resolve("pages-fausses").resolve(nom);
        Files.createDirectories(d);
        byte[] vrai = Files.readAllBytes(module.resolve("module.wasm"));
        Files.write(d.resolve("module.wasm"), wasm == null ? vrai : wasm);
        Files.write(d.resolve("schema.sql"), Files.readAllBytes(module.resolve("schema.sql")));
        String m = manifeste != null ? manifeste : Files.readString(module.resolve("manifeste.txt"), StandardCharsets.UTF_8);
        Files.writeString(d.resolve("manifeste.txt"), wasm == null ? m : m.replace(sha256(vrai), sha256(wasm)),
                StandardCharsets.UTF_8);
        return d;
    }

    /**
     * PG12 : des modules qui mentent, chacun un octet changé dans le vrai (le code qui écrit le JSON : `i32.const <octet>`
     * puis `i32.store8`), l'empreinte refaite : l'hôte les charge, et n'envoie rien de ce qu'ils écrivent.
     */
    private static void modulesFausses(Path module, Path travail) throws Exception {
        byte[] vrai = Files.readAllBytes(module.resolve("module.wasm"));
        // Un caractère d'un nom de champ, de `lignes`, de `suite`, de `true`, un guillemet, une virgule, un crochet.
        String cibles = "bcnpqrstul,\"[]{}:";
        List<Object[]> lignes = List.<Object[]>of(note(cle(1), "t", "c", cle(9), 42, 7, true), note(cle(2), "u", "d", cle(9), 43,
                8, false));
        int joues = 0;
        int refuses = 0;
        int inertes = 0;
        List<String> faux = new ArrayList<>();
        String bon = texte(charger(module).pageSurDesLignes(ROUTE, b(""), rend(lignes)));
        for (int k = 0; k < cibles.length(); k++) {
            int c = cibles.charAt(k);
            ByteArrayOutputStream motif = new ByteArrayOutputStream();
            motif.write(0x41);
            if (c < 64) {
                motif.write(c);
            } else {
                motif.write(c | 0x80);
                motif.write(0);
            }
            motif.write(0x3A);
            int fois = 0;
            for (int p = cherche(vrai, motif.toByteArray(), 0); p >= 0 && fois < 3; p = cherche(vrai, motif.toByteArray(), p + 1)) {
                byte[] o = vrai.clone();
                o[p + 1] ^= 1;
                fois++;
                Hote.Issue i = charger(fausse(module, travail, "octet-" + k + "-" + fois, o, null)).pageSurDesLignes(ROUTE, b(""),
                        rend(lignes));
                joues++;
                if (texte(i).equals(bon)) {
                    inertes++; // un octet de l'export d'une autre table
                } else if (i.genre().equals("hote") && i.octets() == null && i.dire().contains("rien ne sort")) {
                    refuses++;
                } else {
                    faux.add((char) c + " " + fois + " : " + i.dire());
                }
            }
        }
        ligne(faux.isEmpty() && refuses >= 25, "PG12", joues + " modules faux d'un octet dans ce qu'ils ecrivent : " + refuses
                + " refuses par la comparaison avec le JSON refait, " + inertes + " sans effet sur cette page ; rien d'autre : " + faux);
    }

    /** PG13 : un manifeste qui ment sur une page : l'hôte refuse de charger. */
    private static void manifestesFausses(Path module, Path travail) throws Exception {
        String m = Files.readString(module.resolve("manifeste.txt"), StandardCharsets.UTF_8);
        String page = m.lines().filter(l -> l.startsWith("page\tNote.page\t")).findFirst().orElseThrow() + "\n";
        String autre = m.lines().filter(l -> l.startsWith("page\tEtiquette.page\t")).findFirst().orElseThrow() + "\n";
        String[][] cas = {
            {"cent lignes par page", page, page.replace("\t20\t", "\t100\t")},
            {"des textes sans borne", page, page.replaceFirst("\t20\t[0-9]+", "\t20\t99999999")},
            {"sans le WHERE", page, page.replace(" AND \"id\" > ?", "")},
            {"un OFFSET", page, page.replace("LIMIT 21\tpublique", "LIMIT 21 OFFSET 0\tpublique")},
            {"LIMIT 1000", page, page.replace("LIMIT 21\tSELECT", "LIMIT 1000\tSELECT")},
            {"un bras de moins dans le texte", page, page.replaceAll(" UNION ALL \\([^)]*\\)[^)]*\\)[^)]*\\)[^)]*\\)", "")},
            {"un bras de moins, et les textes d'avant", page, page.replace("publique;auteur=me", "publique")},
            {"sans bras, et les textes d'avant", page, page.replace("publique;auteur=me", "-")},
            {"un bras sur un nombre", page, page.replace("\"publique\" AND", "\"n\" AND").replace("\tpublique;", "\tn;")},
            {"un bras ou `me` n'est pas une cle d'utilisateur", page, page.replace("auteur=me", "n=me").replace("WHERE \"auteur\"",
                    "WHERE \"n\"")},
            {"du SQL dans un bras", page, page.replace("\"publique\" AND", "\"publique\" OR \"publique\" AND").replace("\tpublique;",
                    "\tpublique\" OR \"publique;")},
            {"un exists sans l'utilisateur", page, page.replace(";auteur=me", ";Etiquette(id,publique)")},
            {"la condition ouverte", page, page.replace("\"id\" > ?", "\"id\" > ? OR true")},
            {"une colonne Secret en plus", page, page.replace("\"publique\"", "\"publique\", \"code\"")},
            {"la table des comptes", page, page.replace("Note.page\tNote", "User.page\tUser")},
            {"la page d'une autre table", page, page.replace("\tNote\t", "\tEtiquette\t")},
            {"une page de trop", page, page + page},
            {"une page de moins", page, ""},
            {"les pages dans l'autre ordre", page + autre, autre + page},
            {"une page avant les lectures", "lecture\tGET /notes", page.trim() + "\nlecture\tGET /notes"},
            {"l'export d'une page absent", "export\thttp GET /encore\tfonction\ti32,i32\ti32,i32\n", ""},
            {"le type de l'import change", "Note.page\tfonction\ti32,i32,i32,i64,i64", "Note.page\tfonction\ti32,i32,i32,i64,i32"},
        };
        List<String> faux = new ArrayList<>();
        List<String> dits = new ArrayList<>();
        for (int k = 0; k < cas.length; k++) {
            String change = m.replace(cas[k][1], cas[k][2]);
            if (change.equals(m)) {
                faux.add(cas[k][0] + " : l'essai ne change rien");
                continue;
            }
            Path d = fausse(module, travail, "manifeste-" + k, null, change);
            try {
                charger(d);
                faux.add(cas[k][0] + " : CHARGE");
            } catch (Hote.Refuse e) {
                dits.add(cas[k][0]);
            }
        }
        // Le témoin : le même passage, sans rien changer, charge.
        charger(fausse(module, travail, "manifeste-temoin", null, m));
        ligne(faux.isEmpty(), "PG13", dits.size() + " manifestes faux sur une page, l'empreinte donnee refaite : refuses au"
                + " chargement (" + String.join(", ", dits) + ") ; faux : " + faux);
    }

    /**
     * PG14 : un module qui rend la table des comptes page par page, et un manifeste qui le dit : l'hôte refuse. Fait
     * depuis hote\http\pages-comptes.lg, les noms Note et User échangés partout sauf dans la ligne `badge`.
     */
    private static void comptes(Path comptes, Path travail) throws Exception {
        String wasm = echanger(new String(Files.readAllBytes(comptes.resolve("module.wasm")), StandardCharsets.ISO_8859_1));
        StringBuilder m = new StringBuilder();
        for (String l : Files.readString(comptes.resolve("manifeste.txt"), StandardCharsets.UTF_8).split("\n")) {
            m.append(l.startsWith("badge\t") ? l : echanger(l)).append('\n');
        }
        String temoin = texte(charger(comptes).pageSurDesLignes(ROUTE, b(""), rend(List.of())));
        String refus;
        try {
            Hote h = charger(fausse(comptes, travail, "comptes", wasm.getBytes(StandardCharsets.ISO_8859_1), m.toString()));
            refus = "CHARGE : " + texte(h.pageSurDesLignes(ROUTE, b(""), rend(List.of())));
        } catch (Hote.Refuse e) {
            refus = e.getMessage();
        }
        ligne(temoin.startsWith("{\"lignes\":[]") && wasm.contains("User.page") && m.indexOf("\npage\tUser.page\tUser\t") > 0
                && refus.contains("GET /notes") && !refus.startsWith("CHARGE"), "PG14", "un module et un manifeste qui rendent la"
                + " table des comptes page par page : " + refus);
    }

    private static String echanger(String s) {
        return s.replace("Note", "\u0000").replace("User", "Note").replace("\u0000", "User");
    }

    /**
     * PG15 : un module qui demande une autre page que celle de la requête : l'appel de l'import, où la clé (haut, bas) devient
     * (haut, haut), puis (bas, bas). L'hôte a lu le curseur lui-même : il refuse, la base n'est pas lue.
     */
    private static void autreCle(Path module, Path travail) throws Exception {
        byte[] vrai = Files.readAllBytes(module.resolve("module.wasm"));
        // local.get après, local.get haut, local.get bas (corpsDUnePage : variables 2, 3 et 4), call.
        byte[] motif = {0x20, 2, 0x20, 3, 0x20, 4, 0x10};
        List<String> faux = new ArrayList<>();
        int fois = 0;
        for (int p = cherche(vrai, motif, 0); p >= 0; p = cherche(vrai, motif, p + 1)) {
            for (int k = 0; k < 2; k++) {
                byte[] o = vrai.clone();
                o[p + 3 + 2 * k] = (byte) (4 - k);
                Hote h = charger(fausse(module, travail, "cle-" + p + "-" + k, o, null));
                for (String route : new String[] {ROUTE, "GET /encore", "GET /etiquettes"}) {
                    Hote.Issue i = h.pageSurDesLignes(route, b(CURSEUR + "01234567-89ab-cdef-fedc-ba9876543210"), rend(List.of()));
                    if (i.genre().equals("hote") && i.dire().contains("apres une autre cle que celle de la requete")) {
                        fois++;
                    } else if (!i.genre().equals("rend")) {
                        faux.add(route + " : " + i.dire());
                    }
                }
            }
        }
        ligne(faux.isEmpty() && fois == 6, "PG15", "les trois exports faits pour demander une autre cle que celle de la requete, de deux"
                + " facons : " + fois + " refus de l'hote, la base jamais lue ; autre chose : " + faux);
    }

    /** Un lecteur JSON strict, écrit pour l'essai : objets (Map, dans l'ordre), listes, chaînes, entiers, true, false, null. */
    private static final class Lecteur {
        private final String s;
        private int p;

        Lecteur(String s) {
            this.s = s;
        }

        Object tout() {
            Object o = valeur();
            if (p != s.length()) {
                throw new IllegalStateException("reste a " + p);
            }
            return o;
        }

        private void attendre(char c) {
            if (s.charAt(p++) != c) {
                throw new IllegalStateException("attendu " + c + " a " + (p - 1));
            }
        }

        private Object valeur() {
            char c = s.charAt(p);
            if (c == '{' || c == '[') {
                Map<String, Object> o = new LinkedHashMap<>();
                List<Object> l = new ArrayList<>();
                char fin = c == '{' ? '}' : ']';
                p++;
                while (s.charAt(p) != fin) {
                    if (!o.isEmpty() || !l.isEmpty()) {
                        attendre(',');
                    }
                    if (c == '{') {
                        String nom = chaine();
                        attendre(':');
                        if (o.containsKey(nom)) {
                            throw new IllegalStateException("champ en double " + nom);
                        }
                        o.put(nom, valeur());
                    } else {
                        l.add(valeur());
                    }
                }
                p++;
                return c == '{' ? o : l;
            }
            if (c == '"') {
                return chaine();
            }
            int d = p;
            while (p < s.length() && "-0123456789truefalsn".indexOf(s.charAt(p)) >= 0) {
                p++;
            }
            String mot = s.substring(d, p);
            switch (mot) {
                case "true":
                    return true;
                case "false":
                    return false;
                case "null":
                    return null;
                default:
                    if (!mot.matches("0|-?[1-9][0-9]*")) {
                        throw new IllegalStateException("nombre mal ecrit : " + mot);
                    }
                    return Long.valueOf(mot);
            }
        }

        private String chaine() {
            attendre('"');
            StringBuilder b = new StringBuilder();
            while (s.charAt(p) != '"') {
                char c = s.charAt(p++);
                if (c < 0x20) {
                    throw new IllegalStateException("controle nu a " + (p - 1));
                }
                if (c == '\\') {
                    char e = s.charAt(p++);
                    if (e == 'u') {
                        c = (char) Integer.parseInt(s.substring(p, p + 4), 16);
                        p += 4;
                    } else if (e == '"' || e == '\\') {
                        c = e;
                    } else {
                        throw new IllegalStateException("echappement " + e);
                    }
                }
                b.append(c);
            }
            p++;
            return b.toString();
        }
    }
}
