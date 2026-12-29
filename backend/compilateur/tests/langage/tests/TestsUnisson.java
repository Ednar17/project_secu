package langage.tests;

import static langage.tests.Outils.codes;
import static langage.tests.Outils.refuseSeul;

import java.nio.file.Path;
import java.util.List;

import langage.Compilateur;
import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.generation.FormeDuPseudo;
import langage.generation.GenerateurSql;

/**
 * ce qu'il faut au site Unisson : `unique (...)`, un champ `now`, les lectures sans compte. Côté compilateur : le
 * SQL, le manifeste, les refus. La base réelle (deux créations au même instant, l'heure posée, le droit retiré)
 * est à jouer par hote\\base ; le serveur sans base : hote\\http\\EssaisUnisson.java.
 */
public final class TestsUnisson {

    private static final String USER = Outils.USER;

    /** Une table T : ses champs et ses unicités (dès la ligne 9), ses trois règles. */
    private static String table(String corps, String lire, String ecrire) {
        return USER + "table T {\n id: Id\n auteur: Ref<User>\n titre: Text<1..200>\n ok: Bool\n" + corps + " access read when "
                + lire + "\n access write when " + ecrire + "\n access delete when never\n}\n";
    }

    private static final int LIGNE = USER.split("\n").length + 6;

    private static Resultat unisson(boolean http) {
        Path f = Outils.exemples().resolve("unisson").resolve("critiques.lg");
        Resultat r = Compilateur.compilerFichier(f.toString(), GenerateurSql.ROLE_APPLICATIF, http);
        Verif.vrai(r.erreurs().isEmpty() && r.reussie(), "critiques.lg compile : " + r.erreurs());
        Verif.egal(List.of("S002", "S002", "S002"), r.avertissements().stream().map(d -> d.code()).toList(), "trois tables"
                + " publiques, dites");
        return r;
    }

    public void testUnissonCompile() {
        String sql = unisson(true).schemaSql();
        Verif.egal(sql, unisson(false).schemaSql(), "le même schéma avec et sans --http");
        Verif.contient(sql, "CONSTRAINT \"un$1\" UNIQUE (\"compte\")", "un profil par compte");
        Verif.contient(sql, "CREATE UNIQUE INDEX \"un$2\" ON \"public\".\"Profil\" ((pg_catalog.replace(pg_catalog.replace(", "un compte par forme de pseudo");
        Verif.vrai(!sql.contains("UNIQUE (\"pseudo\")"), "jamais aux caractères exacts");
        Verif.contient(sql, "CONSTRAINT \"un$3\" UNIQUE (\"oeuvre\", \"auteur\")", "une critique par œuvre et par compte");
    }

    /** Une date forgée n'a nulle part où entrer : ni la porte de la route, ni la requête, ni les droits du rôle. */
    public void testLaDateNEstJamaisDonnee() {
        Resultat r = unisson(true);
        String sql = r.schemaSql();
        Verif.contient(sql, "\"posee\" bigint DEFAULT pg_catalog.floor(extract(epoch FROM pg_catalog.transaction_timestamp()))::bigint NOT NULL",
                "l'heure de la base");
        Verif.egal(0L, sql.lines().filter(l -> l.startsWith("GRANT ") && !l.startsWith("GRANT SELECT") && l.contains("posee"))
                .count(), "ni INSERT ni UPDATE pour le rôle applicatif");
        Verif.contient(sql, "une date posee par la base est modifiable par le role applicatif", "l'installation le contrôle");
        String modifiee = "\"modifiee\"";
        Verif.egal(0L, sql.lines().filter(l -> l.startsWith("GRANT INSERT") && l.contains(modifiee)).count(), "ni la modification");
        for (String l : r.manifeste().lines().toList()) {
            Verif.vrai(!l.startsWith("ecriture\t") && !l.startsWith("route\t") || !l.contains("posee"), "ni reçue ni écrite : " + l);
        }
        Verif.vrai(r.manifeste().lines().anyMatch(l -> l.startsWith("page\tCritique.page\t") && l.contains("\"posee\"")),
                "elle se lit");
    }

    public void testLesLecturesSansCompte() {
        String m = unisson(true).manifeste();
        for (String route : new String[] {"GET /oeuvres", "GET /critiques", "GET /profils"}) {
            Verif.contient(m, "\nexport\thttp " + route + "\tfonction\ti32,i32\ti32,i32\n", "servie");
            Verif.vrai(m.lines().anyMatch(l -> l.startsWith("route\t" + route + "\t") && l.endsWith("\tanonyme")), "sans compte");
        }
        Verif.contient(unisson(true).rapport(), "**Servies à qui n'a pas de compte** : `GET /oeuvres`, `GET /critiques`,"
                + " `GET /profils`, `GET /oeuvres/:oeuvre/critiques`, `GET /comptes/:compte/profil`.", "le rapport le dit");
        // Une table publique en partie seulement (`publique`) ne sort pas sans compte ; la table des comptes, jamais.
        String badge = "badge {\n table: User\n login: email\n secret: password\n session: 12 h\n idle: 15 min\n"
                + " attempts: 5 per minute\n}\n";
        String comptes = "type P = Text<15..200>\ntable User {\n id: Id\n email: Email personal\n password: Secret<P>\n"
                + " access read when id == me\n access write when id == me\n access delete when never\n}\n";
        for (String[] c : new String[][] {{"publique", "non"}, {"always", "oui"}}) {
            Resultat r = Compilateur.compilerTexte("t.lg", comptes + badge + "table N {\n id: Id\n publique: Bool\n"
                    + " access read when " + c[0] + "\n access write when never\n access delete when never\n}\n"
                    + "route GET /n -> List<N> {\n return N.all()\n}\n", GenerateurSql.ROLE_APPLICATIF, true);
            Verif.vrai(r.erreurs().isEmpty(), c[0] + " : " + r.erreurs());
            Verif.egal(c[1].equals("oui"), r.manifeste().contains("export\thttp GET /n\t"), "read when " + c[0]);
        }
    }

    /** S017 : une unicité ne dit pas qu'une ligne cachée existe. */
    public void testLUniciteNeRevelePas() {
        for (String[] c : new String[][] {
            {"titre", "auteur == me", "auteur == me", "refus"}, {"auteur, titre", "auteur == me", "auteur == me", ""},
            {"titre", "always", "auteur == me", ""}, {"titre", "connected", "auteur == me", ""},
            {"titre", "auteur == me", "never", ""}, {"auteur, titre", "auteur == me", "auteur == me and ok", ""},
            {"auteur, titre", "auteur == me", "auteur == me or ok", "refus"},
            {"auteur, titre", "auteur == me", "connected", "refus"}, {"ok, titre", "ok", "auteur == me", "refus"}}) {
            String source = table(" unique (" + c[0] + ")\n", c[1], c[2]);
            List<String> vus = codes(Outils.compiler(source)).stream().filter(x -> x.startsWith("S017")).toList();
            Verif.egal(c[3].isEmpty() ? List.of() : List.of("S017@" + LIGNE), vus, String.join(" | ", c));
        }
        // Une seconde règle d'écriture, par `extend`, ouvre la création à d'autres lignes : l'unicité redevient bavarde.
        List<String> vus = codes(Outils.compiler(table(" unique (auteur, titre)\n", "auteur == me", "auteur == me")
                + "extend T {\n access write when ok\n}\n"));
        Verif.vrai(vus.contains("S017@" + LIGNE), "extend : " + vus);
    }

    public void testLesUnicitesRefusees() {
        String[][] cas = {{" unique (id)\n", "T022"}, {" unique (auteur, auteur)\n", "T022"}, {" unique (rien)\n", "T006"},
            {" unique (ok)\n unique (ok)\n", "T022"}, {" long: Text<0..5000>\n unique (long)\n", "T022"},
            {" unique ()\n", "P001"}, {" unique ok\n", "P001"}, {" secret: Secret<Text<1..9>>\n unique (secret)\n", "T022"}};
        for (String[] c : cas) {
            List<String> vus = codes(Outils.compiler(table(c[0], "always", "auteur == me")));
            Verif.vrai(vus.size() == 1 && vus.get(0).startsWith(c[1] + "@"), c[0] + " : " + vus);
        }
        StringBuilder trop = new StringBuilder();
        for (int k = 0; k <= Limites.MAX_UNICITES_PAR_TABLE; k++) {
            trop.append(" x").append(k).append(": Int\n unique (x").append(k).append(")\n");
        }
        List<String> vus = codes(Outils.compiler(table(trop.toString(), "always", "auteur == me")));
        Verif.vrai(vus.size() == 1 && vus.get(0).startsWith(Codes.TROP_D_ELEMENTS), "trop d'unicités : " + vus);
    }

    /** `handle`, sa forme comparée et son alphabet, en SQL et en ASCII pur ; sur la base : UB51 à UB53. */
    public void testLaFormeDUnPseudo() {
        String[][] pareils = {{"Remi", "REMI", "Rem1", "R\u00E8m\u00EE", "r.e_m'i", "Rerni"}, {"C\u0153ur", "C0EUR"}, {"vvv", "vw", "wv"},
            {"I\u2019l", "11"}, {"Strau\u00DF", "STRAUSS"}};
        for (String[] g : pareils) {
            for (String x : g) {
                Verif.egal(FormeDuPseudo.forme(g[0]), FormeDuPseudo.forme(x), g[0] + " et " + x);
            }
        }
        for (String x : new String[] {"\u0410da", "e\u0301", "\u200B", "a!", "\u017F", "a\\"}) {
            Verif.egal(null, FormeDuPseudo.forme(x), "hors de l'alphabet : " + x);
        }
        // Tout caractère admis se ramène à de l'ASCII sans majuscule, ni i, 1, 0, m, w ; et aucun n'est rangé deux fois.
        String formes = java.util.stream.IntStream.range(0, 0x2100).mapToObj(c -> FormeDuPseudo.forme("" + (char) c))
                .filter(f -> f != null).collect(java.util.stream.Collectors.joining());
        Verif.vrai(formes.matches("[a-z2-9]+") && !formes.matches(".*[imw].*"), "formes en ASCII replié : " + formes);
        String sql = unisson(true).schemaSql();
        String index = sql.lines().filter(l -> l.startsWith("CREATE UNIQUE INDEX")).findFirst().orElseThrow();
        String controle = sql.lines().filter(l -> l.contains("CHECK (pg_catalog.char_length(\"pseudo\")")).findFirst().orElseThrow();
        Verif.vrai((index + controle).chars().allMatch(c -> c >= 0x20 && c < 0x7F), "l'encodage du client n'y change rien");
        String alphabet = controle.replaceAll(".*? AND pg_catalog\\.translate\\(\"pseudo\", U&'((?:[^']|'')*)'.*", "$1").replace("''", "'")
                .replaceAll("\\\\[0-9A-F]{4}", "@");
        Verif.egal(alphabet.replace("@", "").length(), (int) alphabet.replace("@", "").chars().distinct().count(), "sans double : " + alphabet);
    }

    public void testLesPseudosRefuses() {
        String unique = " unique (nom)\n";
        for (String type : new String[] {"Int", "Bool", "Email", "Text<0..30>", "Ref<User>"}) {
            List<String> vus = codes(Outils.compiler(table(" nom: " + type + " handle\n unique (nom)\n", "always", "auteur == me")));
            Verif.vrai(vus.contains(Codes.PSEUDO_INVALIDE + "@" + LIGNE), type + " : " + vus);
        }
        refuseSeul(table(" nom: Text<3..30> handle\n", "always", "auteur == me"), Codes.PSEUDO_INVALIDE, LIGNE);
        refuseSeul(table(" nom: Text<3..30> handle\n unique (titre)\n", "always", "auteur == me"), Codes.PSEUDO_INVALIDE, LIGNE);
        Outils.accepte(table(" nom: Text<3..30> handle\n" + unique, "always", "auteur == me"));
        // Avec d'autres champs, la forme n'est que celle du pseudo ; l'unicité renseigne comme une autre (S017).
        String sql = Outils.accepte(table(" nom: Text<3..30> handle\n unique (auteur, nom)\n", "auteur == me", "auteur == me")).schemaSql();
        Verif.contient(sql, "CREATE UNIQUE INDEX \"un$1\" ON \"public\".\"T\" (\"auteur\", (pg_catalog.replace(", "deux colonnes");
        List<String> vus = codes(Outils.compiler(table(" nom: Text<3..30> handle\n" + unique, "auteur == me", "auteur == me")));
        Verif.vrai(vus.stream().anyMatch(x -> x.startsWith("S017")), "un pseudo pris dirait qu'une ligne cachée existe : " + vus);
        Verif.vrai(!codes(Outils.compiler(table(" handle: Int\n", "always", "never"))).isEmpty(), "`handle` est réservé");
    }

    public void testLesDatesRefusees() {
        for (String type : new String[] {"Bool", "Text<1..9>", "Int<0..100>", "Int<1..253402300799>", "Ref<User>"}) {
            refuseSeul(table(" posee: " + type + " now\n", "always", "auteur == me"), Codes.DATE_INVALIDE, LIGNE);
        }
        Outils.accepte(table(" posee: Int<0..253402300799> now\n", "always", "auteur == me"));
        String creer = "route POST /t connected (titre: Text<1..200>, ok: Bool, d: Int) -> Ref<T> {\n return T.create { auteur: me,"
                + " titre: titre, ok: ok%s }\n}\n";
        String t = table(" posee: Int now\n", "always", "auteur == me");
        Outils.accepte(t + String.format(creer, "").replace(", d: Int", ""));
        List<String> vus = codes(Outils.compiler(t + String.format(creer, ", posee: d")));
        Verif.vrai(vus.size() == 1 && vus.get(0).startsWith("T023@"), "une route qui donne la date : " + vus);
        // Les mots nouveaux restent des noms refusés, comme tout mot réservé.
        Verif.vrai(!codes(Outils.compiler(table(" now: Int\n", "always", "never"))).isEmpty(), "`now` est réservé");
    }
}
