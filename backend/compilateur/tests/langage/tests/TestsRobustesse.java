package langage.tests;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.regex.Pattern;

import langage.Compilateur;
import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;

/**
 * Tests de robustesse : aux limites (fichier vide, énorme, trop profond), le compilateur ne doit JAMAIS lever
 * d'exception, ni rendre une erreur interne, ni traîner. Il rend des erreurs propres.
 *
 * Les programmes valides sont tirés avec une graine fixe : un échec donne le numéro du cas, et se rejoue à l'identique.
 */
public final class TestsRobustesse {

    private static final long GRAINE = 20261218L;
    private static final long MAX_MILLIS_PAR_CAS = 5_000;

    private static final Pattern CODE = Pattern.compile("[A-Z][0-9]{3}");
    private static final Pattern DANGEREUX = Pattern.compile("[\\p{Cc}\\p{Cf}  ]");

    private static final Pattern MANIFESTE = Pattern.compile("[\\x20-\\x7E\\t\\n]*");

    /** Compile et vérifie tout ce qui doit être vrai quel que soit le texte. Rend le résultat. */
    private static Resultat eprouver(String quoi, byte[] octets) {
        return eprouver(quoi, octets, false);
    }

    private static Resultat eprouver(String quoi, byte[] octets, boolean http) {
        long debut = System.nanoTime();
        Resultat r;
        try {
            r = Compilateur.compilerOctets("cas.lg", octets, langage.generation.GenerateurSql.ROLE_APPLICATIF, http);
        } catch (Throwable t) {
            throw new AssertionError(quoi + " : exception non gérée " + t);
        }
        long millis = (System.nanoTime() - debut) / 1_000_000;
        Verif.vrai(millis < MAX_MILLIS_PAR_CAS, quoi + " : " + millis + " ms, trop long");
        Verif.vrai(r.erreurs().size() <= Limites.MAX_ERREURS + 1, quoi + " : plus de 101 erreurs (" + r.erreurs().size() + ")");
        for (Diagnostic d : r.diagnostics()) {
            Verif.vrai(!d.code().equals(Codes.ERREUR_INTERNE), quoi + " : erreur interne du compilateur");
            Verif.vrai(CODE.matcher(d.code()).matches(), quoi + " : code mal formé " + d.code());
            Verif.vrai(d.position().ligne() >= 1 && d.position().colonne() >= 1, quoi + " : position invalide " + d);
            Verif.vrai(!d.message().isEmpty() && d.message().length() < 600, quoi + " : message vide ou démesuré");
            Verif.vrai(!DANGEREUX.matcher(d.toString()).find(), quoi + " : caractère de contrôle dans un message");
        }
        if (r.reussie()) {
            Verif.vrai(r.erreurs().isEmpty(), quoi + " : sorties produites malgré des erreurs");
            // Outils.verifierSql compare au modèle du schéma sans badge ; celui avec badge est l'affaire de TestsBadge.
            if (r.schemaSql() != null && !r.schemaSql().contains("app_badge")) {
                Outils.verifierSql(r.schemaSql());
            }
            if (r.manifeste() != null) {
                Verif.vrai(MANIFESTE.matcher(r.manifeste()).matches(), quoi + " : un octet hors de l'ASCII imprimable dans"
                        + " le manifeste");
            }
            Verif.vrai(!DANGEREUX.matcher(r.rapport().replace("\n", "")).find(), quoi + " : caractère de contrôle dans le rapport");
        } else {
            Verif.vrai(!r.erreurs().isEmpty(), quoi + " : refusé sans aucune erreur");
            Verif.vrai(r.schemaSql() == null && r.rapport() == null && r.moduleWasm() == null && r.moduleWat() == null
                    && r.manifeste() == null, quoi + " : sortie produite malgré un refus");
        }
        return r;
    }

    private static Resultat eprouver(String quoi, String texte) {
        return eprouver(quoi, texte.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ programmes valides aléatoires

    private static final String[] NOMS = {
        "select", "from", "where", "order", "group", "drop", "null", "insert", "update", "grant", "policy", "role",
        "app", "uuid", "text", "boolean", "public", "check", "default", "e1", "p1", "x_y", "_a", "A9", "Table_",
        "Select_", "current_user", "all", "t", "ok", "owner", "next", "id", "cle", "data", "z9_", "n" + "o".repeat(61) + "m",
    };

    private static final class Programme {
        String source;
        int politiques;
    }

    /** Un nom tiré au hasard, différent (à la casse près) de ceux déjà pris. */
    private static String nomLibre(Random rnd, List<String> pris) {
        while (true) {
            String nom = NOMS[rnd.nextInt(NOMS.length)];
            if (rnd.nextInt(3) == 0) {
                nom = nom.length() < 60 ? nom + "_" + rnd.nextInt(100) : nom;
            }
            String bas = nom.toLowerCase(Locale.ROOT);
            if (!bas.equals("user") && !pris.contains(bas)) {
                pris.add(bas);
                return nom;
            }
        }
    }

    /**
     * Un programme valide par construction : n tables en chaîne (chacune peut consulter
     * la suivante, jamais l'inverse : pas de cycle), avec des noms qui sont souvent des mots du SQL.
     */
    private static Programme programmeValide(Random rnd) {
        Programme p = new Programme();
        int n = 1 + rnd.nextInt(5);
        List<String> prisTables = new ArrayList<>();
        String[] tables = new String[n];
        String[] cle = new String[n];
        String[] ok = new String[n];
        String[] owner = new String[n];
        String[] next = new String[n];
        tables[0] = "User";
        for (int k = 1; k < n; k++) {
            tables[k] = nomLibre(rnd, prisTables);
        }
        for (int k = 0; k < n; k++) {
            List<String> pris = new ArrayList<>();
            cle[k] = nomLibre(rnd, pris);
            ok[k] = nomLibre(rnd, pris);
            owner[k] = nomLibre(rnd, pris);
            next[k] = nomLibre(rnd, pris);
        }
        StringBuilder sb = new StringBuilder("type Court = Text<" + rnd.nextInt(5) + ".." + (5 + rnd.nextInt(500)) + ">\n");
        for (int k = 0; k < n; k++) {
            boolean aSuivante = k < n - 1;
            sb.append("table ").append(tables[k]).append(" {\n");
            sb.append("  ").append(cle[k]).append(": Id\n");
            sb.append("  ").append(ok[k]).append(": Bool\n");
            // Une table qui porte une donnée personnelle ne peut pas avoir de lecture ouverte sans utilisateur (S010).
            boolean personnelle = rnd.nextBoolean();
            sb.append("  ").append(owner[k]).append(": Ref<User>").append(personnelle ? " personal\n" : "\n");
            if (aSuivante) {
                sb.append("  ").append(next[k]).append(": Ref<").append(tables[k + 1]).append(">\n");
            }
            String[] extras = {"Court", "Int", "Int<-" + rnd.nextInt(9) + ".." + rnd.nextInt(9) + ">", "Secret<Court>",
                "Text<0..0>", "Ref<" + tables[rnd.nextInt(n)] + ">", "Email personal", "Secret<Text<8..64>> personal"};
            int nbExtras = rnd.nextInt(4);
            for (int j = 0; j < nbExtras; j++) {
                // Les deux derniers types sont `personal` : seulement dans une table déjà personnelle.
                String extra = extras[rnd.nextInt(personnelle ? extras.length : extras.length - 2)];
                sb.append("  extra").append(j).append(": ").append(extra).append('\n');
            }
            for (String operation : new String[] {"read", "write", "delete"}) {
                boolean fermee = personnelle && operation.equals("read");
                sb.append("  access ").append(operation).append(" when ")
                        .append(condition(rnd, k, aSuivante && k > 0, fermee, false, tables, cle, ok, owner, next)).append('\n');
                p.politiques += operation.equals("write") ? 2 : 1;
            }
            sb.append("}\n");
            if (rnd.nextInt(3) == 0) {
                String operation = new String[] {"read", "write", "delete"}[rnd.nextInt(3)];
                boolean fermee = personnelle && operation.equals("read");
                sb.append("extend ").append(tables[k]).append(" {\n  access ").append(operation).append(" when ")
                        .append(condition(rnd, k, aSuivante && k > 0, fermee, true, tables, cle, ok, owner, next)).append("\n}\n");
                p.politiques += operation.equals("write") ? 2 : 1;
            }
        }
        p.source = sb.toString();
        return p;
    }

    /**
     * Une condition valide par construction.
     *
     * @param fermee  vrai pour la lecture d'une table qui porte une donnée personnelle : seulement des
     *                conditions qui exigent l'utilisateur (ou `never`, ou `connected` qui avertit)
     * @param ajoutee vrai pour une règle d'un `extend` : aucune forme en « ok » ou « not ok », qui,
     *                réunie à l'autre dans la règle de la table, dirait toujours oui (T015)
     */
    private static String condition(Random rnd, int k, boolean aSuivante, boolean fermee, boolean ajoutee,
            String[] tables, String[] cle, String[] ok, String[] owner, String[] next) {
        // Dans User, la règle ne lit que la clé : tout autre champ lu deviendrait un champ d'autorité (S009).
        String sujet = k == 0 ? cle[k] : owner[k];
        String moi = sujet + " == me";
        int tirage = rnd.nextInt(aSuivante ? 13 : 9);
        if (fermee && (tirage == 1 || tirage == 2 || tirage == 4 || tirage == 5)) {
            tirage = 3;
        }
        if (ajoutee && (tirage == 2 || tirage == 4 || tirage == 5)) {
            tirage = 7;
        }
        switch (tirage) {
            case 0:
                return "never";
            case 1:
                return "always";
            case 2:
                return ok[k];
            case 3:
                return moi;
            case 4:
                return ok[k] + " or " + moi;
            case 5:
                return "not " + ok[k] + " and (" + moi + " or " + ok[k] + " == false)";
            case 6:
                return "me == " + sujet + " and " + ok[k] + " != false";
            case 7:
                return "(" + moi + ") or (" + ok[k] + " and " + moi + ")";
            case 8:
                return "connected";
            case 9:
                return next[k] + "." + ok[k + 1] + " and " + moi;
            case 10:
                return next[k] + "." + owner[k + 1] + " == me";
            case 11:
                return "exists " + tables[k + 1] + "(" + owner[k + 1] + " == me, " + cle[k + 1] + " == " + next[k] + ")";
            default:
                return moi + " and exists " + tables[k + 1] + "(" + cle[k + 1] + " == " + next[k] + ", " + ok[k + 1]
                        + " == " + ok[k] + ")";
        }
    }

    public void testProgrammesValidesAleatoires() {
        Random rnd = new Random(GRAINE + 1);
        for (int cas = 0; cas < 400; cas++) {
            Programme p = programmeValide(rnd);
            Resultat r = eprouver("programme valide " + cas, p.source);
            Verif.vrai(r.reussie(), "programme valide " + cas + " refusé : " + r.erreurs() + "\n" + p.source);
            Verif.egal(p.politiques, Outils.compter(r.schemaSql(), "\nCREATE POLICY "),
                    "programme valide " + cas + " : une politique par règle (deux pour write)");
            Verif.egal(Outils.compter(p.source, "table "), Outils.compter(r.schemaSql(), " ENABLE ROW LEVEL SECURITY;"),
                    "programme valide " + cas + " : sécurité par lignes activée sur chaque table");
            Verif.egal(Outils.compter(p.source, "table "), Outils.compter(r.schemaSql(), " FORCE ROW LEVEL SECURITY;"),
                    "programme valide " + cas + " : et forcée sur chaque table");
        }
    }

    // ------------------------------------------------------------------ cas limites choisis

    public void testFichiersVides() {
        for (String texte : new String[] {"", " ", "\n\n\n", "\t\r\n", "// seulement un commentaire", "//", "/"}) {
            Verif.vrai(!eprouver("fichier presque vide", texte).reussie(), "un fichier sans table est refusé");
        }
    }

    public void testFichierEnormeRefuse() {
        byte[] trop = new byte[Limites.TAILLE_MAX_SOURCE + 1];
        java.util.Arrays.fill(trop, (byte) ' ');
        Resultat r = eprouver("1 Mo + 1 octet", trop);
        Verif.egal(List.of("L005@1"), Outils.codes(r), "refusé pour sa taille");
        r = eprouver("50 Mo", new byte[50_000_000]);
        Verif.egal(List.of("L005@1"), Outils.codes(r), "refusé pour sa taille, sans être décodé");
    }

    public void testUnMegaoctetDeChaqueConstruction() {
        int n = Limites.TAILLE_MAX_SOURCE;
        String debut = "table T {\n id: Id\n access read when ";
        String[] textes = {
            "(".repeat(n), ")".repeat(n), "{".repeat(n), "}".repeat(n), "<".repeat(n), "a".repeat(n), "9".repeat(n),
            "a.".repeat(n / 2), "not ".repeat(n / 4), debut + "(".repeat(n - 100), debut + "not ".repeat(n / 4 - 100),
            debut + "a or ".repeat(n / 5 - 100), debut + "a.".repeat(n / 2 - 100), debut + "exists T(a == ".repeat(n / 14 - 100),
            "type A = " + "Secret<".repeat(n / 7 - 10), "table ".repeat(n / 6), "type T = ".repeat(n / 9),
            "table T { ".repeat(n / 10), "\n".repeat(n), "//".repeat(n / 2), ";".repeat(n), "table T {\n" + " x: Int\n".repeat(n / 9),
            "table T {\n id: Id\n" + " access read when never\n".repeat(n / 25), "\"".repeat(n), "=".repeat(n), "1 ".repeat(n / 2),
            "route ".repeat(n / 6), "extend T {} ".repeat(n / 12),
        };
        for (int k = 0; k < textes.length; k++) {
            Verif.vrai(textes[k].length() <= n, "texte " + k + " dans la limite");
            Verif.vrai(!eprouver("1 Mo de construction n°" + k, textes[k]).reussie(), "construction n°" + k + " refusée");
        }
    }

    public void testBeaucoupDErreursPlafonneesACent() {
        Resultat r = eprouver("10 000 fautes", "table T {\n" + " x: Nope\n".repeat(150) + "}\n" + "type = \n".repeat(10_000));
        Verif.egal(Limites.MAX_ERREURS + 1, r.erreurs().size(), "100 erreurs puis l'arrêt");
        Verif.egal(Codes.TROP_D_ERREURS, r.erreurs().get(Limites.MAX_ERREURS).code(), "la dernière est B004");

        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 150; k++) {
            sb.append("table T").append(k).append(" {\n x: Text\n}\n");
        }
        r = eprouver("600 fautes de sécurité", sb.toString());
        Verif.egal(Limites.MAX_ERREURS + 1, r.erreurs().size(), "100 erreurs puis l'arrêt, contrôles de sécurité compris");
    }

    public void testGrandProgrammeValide() {
        // À la limite du nombre de tables (500, `User` comprise) : 1 500 règles.
        int n = Limites.MAX_TABLES;
        StringBuilder sb = new StringBuilder(Outils.USER);
        for (int k = 0; k < n - 1; k++) {
            sb.append("table T").append(k).append(" {\n id: Id\n u: Ref<User>\n t: Text<1..9>\n access read when u == me\n"
                    + " access write when u == me\n access delete when never\n}\n");
        }
        Resultat r = eprouver(n + " tables", sb.toString());
        Verif.vrai(r.reussie(), "accepté : " + r.erreurs());
        Verif.egal(4 * n, Outils.compter(r.schemaSql(), "\nCREATE POLICY "), "toutes les politiques sont là");
        Verif.egal(n, Outils.compter(r.schemaSql(), "\nCREATE TABLE "), "et toutes les tables");
        // Une table de plus : refusé, par une seule erreur, à la table de trop.
        int lignesAvant = Outils.compter(sb.toString(), "\n");
        r = eprouver((n + 1) + " tables", sb + "table Zz {\n id: Id\n access read when never\n access write when never\n"
                + " access delete when never\n}\n" + "table Zy {\n id: Id\n}\n".repeat(50));
        Verif.egal(List.of("B002@" + (lignesAvant + 1)), Outils.codes(r), "une table de trop : une seule erreur");
    }

    public void testExpressionsALaLimiteDeProfondeur() {
        String debut = Outils.USER + "table T {\n id: Id\n f: Bool\n u: Ref<User>\n access read when ";
        String fin = "\n access write when never\n access delete when never\n}\n";
        int p = Limites.PROFONDEUR_MAX;
        Verif.vrai(eprouver("parenthèses à la limite", debut + "(".repeat(p) + "f and u == me" + ")".repeat(p) + fin).reussie(), "accepté");
        Verif.vrai(eprouver("not à la limite", debut + "not ".repeat(p) + "f" + fin).reussie(), "accepté");
        Verif.vrai(eprouver("or à la limite", debut + "f" + " or f".repeat(Limites.MAX_OPERANDES - 1) + fin).reussie(), "accepté");
        Verif.egal(List.of("B001@11"), Outils.codes(eprouver("parenthèses au-delà", debut + "(".repeat(p + 1) + "f" + ")".repeat(p + 1) + fin)),
                "refusé juste au-delà");
        Verif.egal(List.of("B002@11"), Outils.codes(eprouver("or au-delà", debut + "f" + " or f".repeat(Limites.MAX_OPERANDES) + fin)),
                "refusé juste au-delà");
    }
}
