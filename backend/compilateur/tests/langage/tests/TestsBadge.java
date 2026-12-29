package langage.tests;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import langage.Compilateur;
import langage.Resultat;
import langage.diagnostic.Codes;

/** Ce que PostgreSQL en fait est joué par hote\base\EssaisComptes.java sur la base jetable, pas ici. */
public final class TestsBadge {

    /** User, lignes 1 à 8. */
    private static final String USER = "type Password = Text<15..200>\ntable User {\n id: Id\n email: Email\n"
            + " password: Secret<Password>\n access read when id == me\n access write when id == me\n"
            + " access delete when never\n}\n";

    /** Le bloc de la page d'exemple, ligne 10 (après une ligne vide). */
    private static final String BLOC = "\nbadge {\n table: User\n login: email\n secret: password\n session: 12 h\n"
            + " idle: 15 min\n attempts: 5 per minute\n}\n";

    /** les caractères d'un identifiant en base, de U+0021 à U+007E, sans les majuscules. */
    private static final String ADMIS = IntStream.rangeClosed(0x21, 0x7E).filter(c -> c < 'A' || c > 'Z')
            .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();

    /** Une route qui lit User, pour avoir un module et un manifeste. */
    private static final String ROUTE = "route GET /moi connected -> List<User> { return User.all() }\n";

    private static Resultat accepte(String source, String pourquoi) {
        Resultat r = Outils.compiler(source);
        Verif.vrai(r.erreurs().isEmpty(), pourquoi + " : aucune erreur attendue, obtenu " + r.erreurs() + "\n" + source);
        Verif.vrai(r.reussie() && r.schemaSql() != null && r.rapport() != null, pourquoi + " : les sorties");
        return r;
    }

    private static void refuse(String source, String code, int ligne, String pourquoi) {
        Resultat r = Outils.compiler(source);
        Verif.egal(List.of(code + "@" + ligne), Outils.codes(r), pourquoi + "\n" + source);
        Verif.vrai(r.schemaSql() == null && r.rapport() == null && r.manifeste() == null, pourquoi + " : aucune sortie");
    }

    // ------------------------------------------------------------------ le bloc accepté

    public void testLeBlocDeLaPageDExempleEstAccepte() {
        Path fichier = Outils.exemples().resolve("base").resolve("notes-badge.lg");
        Resultat r = Compilateur.compilerFichier(fichier.toString());
        Verif.vrai(r.erreurs().isEmpty(), "notes-badge.lg : aucune erreur, obtenu " + r.erreurs());
        TestsManifeste.accord("notes-badge.lg", r, Outils.lire(fichier));
        String m = r.manifeste();
        Verif.vrai(m.contains("\nformat\t2\n"), "le manifeste passe au format 2 avec le badge");
        Verif.vrai(m.contains("\nbadge\tUser\tid\temail\tpassword\tText<15..200>\t43200000\t900000\t5\t60000\tapp_badge\n"),
                "la ligne badge : " + m);
        Verif.vrai(m.endsWith("\nbadge\tUser\tid\temail\tpassword\tText<15..200>\t43200000\t900000\t5\t60000\tapp_badge\n"
                + "role\tapp\nfin\n"), "la ligne badge juste avant le rôle");
    }

    public void testLeSchemaDuBadge() {
        String sql = accepte(USER + BLOC + ROUTE, "le badge").schemaSql();
        // L'identifiant : en minuscules ASCII, UNIQUE.
        Verif.vrai(sql.contains("CONSTRAINT \"ck$2\" CHECK (pg_catalog.char_length(\"email\") BETWEEN 3 AND 254 AND position('@' IN "
                + "\"email\") > 1 AND \"email\" = pg_catalog.translate(\"email\", 'ABCDEFGHIJKLMNOPQRSTUVWXYZ', "
                + "'abcdefghijklmnopqrstuvwxyz') AND pg_catalog.translate(\"email\", '" + ADMIS.replace("'", "''") + "', '') = '' AND "
                + "pg_catalog.right(\"email\", 1) <> '@'),"), "le CHECK de la forme : " + sql);
        Verif.egal(1, Outils.compter(sql, "= pg_catalog.translate("), "une seule colonne a cette forme : l'identifiant du badge");
        Verif.vrai(sql.contains("CONSTRAINT \"uq$2\" UNIQUE (\"email\")"), "UNIQUE sur l'identifiant");
        // Le rôle du badge : créé comme le rôle applicatif, sans LOGIN, avec ses contrôles.
        Verif.egal(1, Outils.compter(sql, Outils.blocDuRole("app")), "le bloc du rôle applicatif, tel quel");
        String blocDuBadge = Outils.blocDuRoleDeLHote("app_badge", "role du badge");
        Verif.egal(1, Outils.compter(sql, blocDuBadge), "le bloc du rôle du badge : celui du rôle applicatif, renommé, et refusé s'il a déjà des membres");
        Verif.vrai(sql.contains("GRANT USAGE ON SCHEMA \"public\" TO \"app_badge\";"), "USAGE sur le schéma");
        Verif.egal(4, Outils.compter(sql, "TO \"app_badge\";"), "quatre GRANT au rôle du badge, USAGE, SELECT, INSERT et"
                + " UPDATE : " + sql);
        Verif.vrai(sql.contains("GRANT SELECT (\"id\", \"password\") ON \"public\".\"User\" TO \"app_badge\";"),
                "SELECT sur la clé et le secret");
        Verif.vrai(sql.contains("GRANT INSERT (\"id\", \"email\", \"password\") ON \"public\".\"User\" TO \"app_badge\";"),
                "INSERT sur la clé, l'identifiant et le secret");
        Verif.vrai(sql.contains("GRANT UPDATE (\"password\") ON \"public\".\"User\" TO \"app_badge\";"),
                "UPDATE sur le secret seul");
        // le rôle applicatif n'écrit rien dans User (ni INSERT ni UPDATE), et le bloc final le contrôle.
        Verif.vrai(Outils.compter(sql, "GRANT INSERT (") == 1 && Outils.compter(sql, "GRANT UPDATE (") == 1
                && sql.contains("GRANT SELECT (\"id\", \"email\") ON \"public\".\"User\" TO \"app\";"), "le rôle"
                + " applicatif lit la clé et l'identifiant, et n'a ni INSERT ni UPDATE sur User : " + sql);
        Verif.egal(3, Outils.compter(sql, "'le role applicatif peut creer un compte, ou ecrire l''identifiant ou le secret"
                + " du badge : installation annulee'"), "le bloc final contrôle la clé, l'identifiant et le secret");
        // Ses politiques : la ligne de l'adresse posée par l'hôte, aucune sans elle.
        String c = "(\"email\" = NULLIF(pg_catalog.current_setting('app.courriel', true), ''))";
        Verif.vrai(sql.contains("CREATE POLICY \"badge$1\" ON \"public\".\"User\" FOR SELECT TO \"app_badge\" USING " + c
                + ";"), "la politique de lecture du badge");
        Verif.vrai(sql.contains("CREATE POLICY \"badge$2\" ON \"public\".\"User\" FOR INSERT TO \"app_badge\" WITH CHECK "
                + c + ";"), "la politique de création du badge");
        Verif.vrai(sql.contains("CREATE POLICY \"badge$3\" ON \"public\".\"User\" FOR UPDATE TO \"app_badge\" USING " + c
                + " WITH CHECK " + c + ";"), "la politique du réhachage");
        Verif.egal(3, Outils.compter(sql, " TO \"app_badge\" "), "trois politiques visent le rôle du badge");
        // Le bloc final : les politiques attendues, le rôle admis nommément, la disjonction des deux familles de membres.
        Verif.vrai(sql.contains("'User|badge$1|r'") && sql.contains("'User|badge$2|a'") && sql.contains("'User|badge$3|w'"),
                "les politiques du badge dans la liste exacte");
        Verif.vrai(sql.contains("AND p.polname IN ('badge$1', 'badge$2', 'badge$3') THEN badge ELSE app END]::pg_catalog"
                + ".oid[]"), "les politiques du badge visent le badge seul");
        Verif.vrai(sql.contains("AND NOT (e.grantee = badge AND NOT e.is_grantable AND e.grantor = e.relowner AND e.relname"
                + " = 'User'\n        AND (e.privilege_type = 'SELECT' AND e.attname IN ('id', 'password')\n          OR"
                + " e.privilege_type = 'INSERT' AND e.attname IN ('id', 'email', 'password')\n          OR e.privilege_type ="
                + " 'UPDATE' AND e.attname = 'password'))"), "la liste blanche des ACL admet le badge, pour ces droits"
                + " seulement");
        Verif.vrai(sql.contains("WHERE o.oid = ANY (membres_app) AND o.oid = ANY (membres_badge) AND o.oid <> ALL "
                + "(proprietaires)"), "les membres des deux rôles sont disjoints");
        Verif.vrai(sql.contains("AND NOT (o.oid = ANY (membres_badge) AND pg_catalog.has_column_privilege(badge, c.oid, "
                + "t.attnum, x.droit))) AS v"), "un membre du badge n'a que les droits du badge");
    }

    /** les tables de l'état partagé, leur rôle, leurs droits et le contrôle de l'installation. */
    public void testEtatPartage() {
        Resultat r = accepte(USER + BLOC + ROUTE, "l'état partagé");
        String sql = r.schemaSql();
        Verif.egal(1, Outils.compter(sql, Outils.blocDuRoleDeLHote("app_etat", "role de l''etat partage")),
                "le bloc du rôle de l'état : de même");
        String[] tables = {"etat$session", "etat$compte", "etat$appareil", "etat$cle"};
        for (String t : tables) {
            String nom = "\"public\".\"" + t + "\"";
            Verif.egal(1, Outils.compter(sql, "CREATE TABLE " + nom + " ("), t);
            Verif.vrai(sql.contains("ALTER TABLE " + nom + " ENABLE ROW LEVEL SECURITY;\nALTER TABLE " + nom
                    + " FORCE ROW LEVEL SECURITY;\nCREATE POLICY \"etat$1\" ON " + nom + " FOR ALL TO \"app_etat\" USING (TRUE)"
                    + " WITH CHECK (TRUE);"), "RLS et politique de " + t);
            Verif.vrai(sql.contains("GRANT SELECT, INSERT" + (t.equals("etat$cle") ? "" : ", UPDATE, DELETE") + " ON " + nom
                    + " TO \"app_etat\";"), "les droits sur " + t);
        }
        Verif.egal(5, Outils.compter(sql, " TO \"app_etat\";"), "USAGE et quatre GRANT au rôle de l'état, rien d'autre");
        for (String autre : new String[] {"app", "app_badge"}) {
            for (String l : sql.split("\n")) {
                Verif.vrai(!(l.startsWith("GRANT ") && l.contains("etat$") && l.endsWith("TO \"" + autre + "\";")), l);
            }
        }
        Verif.vrai(sql.contains("\"instants\") BETWEEN 1 AND 1000"), "un compteur borné");
        Verif.vrai(sql.contains("o.oid = ANY (membres_etat) AND o.oid = ANY (membres_autres)"), "les familles disjointes");
        Verif.vrai(sql.indexOf("CREATE TABLE \"public\".\"etat$cle\"") < sql.indexOf("  attendues pg_catalog.text[]"),
                "avant le bloc final");
        Verif.vrai(r.rapport().contains("quatre tables `etat$...`"), "le rapport le dit");
        Verif.vrai(!accepte(USER + ROUTE, "sans badge").schemaSql().contains("etat$"), "rien sans badge");
    }

    public void testSansBadgeRienNeChange() {
        // Le même source sans le bloc : ni rôle du badge, ni UNIQUE, ni format 2.
        Resultat r = accepte(USER + ROUTE, "sans badge");
        Verif.vrai(!r.schemaSql().contains("badge") && !r.schemaSql().contains("UNIQUE"), "rien du badge dans le schéma");
        Verif.vrai(r.manifeste().contains("\nformat\t1\n") && !r.manifeste().contains("\nbadge\t"), "le format 1");
        Verif.vrai(!r.rapport().contains("## Badge"), "rien du badge dans le rapport");
    }

    public void testLeRapportDitCeQueFaitLeBadge() {
        String rapport = accepte(USER + BLOC + ROUTE, "le rapport").rapport();
        Verif.vrai(rapport.contains("## Badge"), "une partie Badge");
        for (String morceau : new String[] {"`POST /badge/login`, `POST /badge/logout`, `GET /badge`", "12 h", "15 min",
            "5 essais de connexion par adresse par minute", "de 15 à 200 caractères", "`app_badge` seul, sans LOGIN",
            "`\"email\" = NULLIF(pg_catalog.current_setting('app.courriel', true), '')`", "commande locale de l'hôte"}) {
            Verif.vrai(rapport.contains(morceau), "le rapport dit : " + morceau);
        }
    }

    public void testLesUnites() {
        String m = accepte(USER + BLOC.replace("12 h", "90 min").replace("15 min", "600 s").replace("per minute",
                "per hour") + ROUTE, "les unités").manifeste();
        Verif.vrai(m.contains("\tText<15..200>\t5400000\t600000\t5\t3600000\tapp_badge\n"), "90 min, 600 s, par heure : " + m);
    }

    // ------------------------------------------------------------------ BD50 : les refus

    public void testBD50UnBlocMalForme() {
        // La table : absente, ou une autre que User.
        refuse(BLOC + "route GET /un -> Int { return 1 }\n", Codes.BADGE_INVALIDE, 3,
                "BD50 : la table User n'est pas déclarée");
        refuse(USER + BLOC.replace("table: User", "table: Note") + ROUTE, Codes.BADGE_INVALIDE, 12,
                "BD50 : une autre table que User");
        // L'identifiant : absent, ou d'un autre type qu'Email.
        refuse(USER + BLOC.replace("login: email", "login: courriel") + ROUTE, Codes.BADGE_INVALIDE, 13,
                "BD50 : un identifiant absent");
        refuse(USER.replace("email: Email", "email: Text<3..254>") + BLOC + ROUTE, Codes.BADGE_INVALIDE, 13,
                "BD50 : un identifiant qui n'est pas Email");
        // Le secret : absent, d'un autre type, ou sans les bornes admises.
        refuse(USER + BLOC.replace("secret: password", "secret: mdp") + ROUTE, Codes.BADGE_INVALIDE, 14,
                "BD50 : un secret absent");
        refuse(USER.replace("Secret<Password>", "Password") + BLOC + ROUTE, Codes.BADGE_INVALIDE, 14,
                "BD50 : un secret qui n'est pas Secret");
        refuse(USER.replace("Text<15..200>", "Text<15..500>") + BLOC + ROUTE, Codes.BADGE_INVALIDE, 14,
                "BD50 : un mot de passe de plus de 200 caractères");
        for (String type : new String[] {"Text<1..200>", "Text<12..200>", "Text<14..200>", "Text<14..14>"}) {
            refuse(USER.replace("Text<15..200>", type) + BLOC + ROUTE, Codes.BADGE_INVALIDE, 14,
                    "BD50 : un mot de passe qui peut avoir moins de 15 caractères, " + type);
        }
        // Un autre champ dans User : la commande de création ne saurait pas le remplir.
        refuse(USER.replace(" email: Email\n", " email: Email\n nom: Text<1..80>\n") + BLOC + ROUTE,
                Codes.BADGE_INVALIDE, 5, "BD50 : un autre champ dans User");
        // Deux blocs.
        refuse(USER + BLOC + BLOC + ROUTE, Codes.BADGE_INVALIDE, 20, "BD50 : deux blocs badge");
        // Les durées et les essais hors des bornes.
        refuse(USER + BLOC.replace("12 h", "25 h") + ROUTE, Codes.BADGE_INVALIDE, 15, "BD50 : une session de 25 h");
        refuse(USER + BLOC.replace("12 h", "59 s") + ROUTE, Codes.BADGE_INVALIDE, 15, "BD50 : une session de 59 s");
        refuse(USER + BLOC.replace("15 min", "13 h") + ROUTE, Codes.BADGE_INVALIDE, 16,
                "BD50 : une inactivité plus longue que la session");
        refuse(USER + BLOC.replace("15 min", "30 s") + ROUTE, Codes.BADGE_INVALIDE, 16, "BD50 : une inactivité de 30 s");
        refuse(USER + BLOC.replace("5 per", "0 per") + ROUTE, Codes.BADGE_INVALIDE, 17, "BD50 : zéro essai");
        refuse(USER + BLOC.replace("5 per", "21 per") + ROUTE, Codes.BADGE_INVALIDE, 17, "BD50 : 21 essais");
        refuse(USER + BLOC.replace("12 h", "999999999999999 h") + ROUTE, Codes.BADGE_INVALIDE, 15,
                "BD50 : une durée qui déborde");
    }

    public void testBD50LesCheminsDuBadgeSontReserves() {
        for (String chemin : new String[] {"/badge", "/badge/login", "/badge/x/y"}) {
            refuse(USER + "route GET " + chemin + " -> Int { return 1 }\n", Codes.BADGE_INVALIDE, 10,
                    "BD50 : une route sous /badge, " + chemin);
            refuse(USER + BLOC + "route GET " + chemin + " -> Int { return 1 }\n", Codes.BADGE_INVALIDE, 19,
                    "BD50 : une route sous /badge avec le bloc, " + chemin);
        }
        // `/badges` n'est pas sous `/badge`.
        accepte(USER + BLOC + "route GET /badges -> Int { return 1 }\n", "/badges");
    }

    public void testBD50LaSyntaxeDuBloc() {
        // L'ordre et la présence des six entrées, les unités, `per minute` ou `per hour` : P001.
        refuse(USER + BLOC.replace(" login: email\n secret: password\n", " secret: password\n login: email\n") + ROUTE,
                Codes.SYNTAXE, 12, "un ordre changé");
        refuse(USER + BLOC.replace(" idle: 15 min\n", "") + ROUTE, Codes.SYNTAXE, 15, "une entrée manquante");
        refuse(USER + BLOC.replace("12 h", "12 jours") + ROUTE, Codes.SYNTAXE, 15, "une unité inconnue");
        refuse(USER + BLOC.replace("12 h", "12") + ROUTE, Codes.SYNTAXE, 15, "une durée sans unité");
        refuse(USER + BLOC.replace("per minute", "per second") + ROUTE, Codes.SYNTAXE, 17, "par seconde : refusé");
        refuse(USER + BLOC.replace("attempts: 5 per minute\n", "attempts: 5 per minute\n extra: 1\n") + ROUTE,
                Codes.SYNTAXE, 17, "une entrée de trop");
        // `badge` n'est plus X001, et ne nomme rien : comme `route` ou `type`, il est aussi relu comme le début d'une
        // déclaration, d'où une seconde erreur P001 sur la même ligne.
        Resultat r = Outils.compiler("table badge {\n id: Id\n}\n");
        Verif.egal(List.of(Codes.SYNTAXE + "@1", Codes.SYNTAXE + "@1"), Outils.codes(r), "badge est un mot réservé");
        Verif.vrai(r.erreurs().get(0).message().contains("`badge` est un mot réservé du langage"),
                "le message dit que badge est réservé : " + r.erreurs().get(0).message());
    }

    public void testLeRoleDuBadgeTientEn63Caracteres() {
        String role57 = "r".repeat(57);
        Resultat r = Compilateur.compilerTexte("test.lg", USER + BLOC + ROUTE, role57, false);
        Verif.vrai(r.erreurs().isEmpty(), "un rôle de 57 caractères : " + r.erreurs());
        Verif.vrai(r.schemaSql().contains("\"" + role57 + "_badge\""), "le rôle du badge, 63 caractères");
        Resultat trop = Compilateur.compilerTexte("test.lg", USER + BLOC + ROUTE, "r".repeat(58), false);
        Verif.egal(List.of(Codes.OPTION_INVALIDE + "@11"), Outils.codes(trop), "un rôle de 58 caractères avec un badge");
        Verif.vrai(trop.schemaSql() == null && trop.manifeste() == null, "aucune sortie");
        // Sans bloc, le même rôle reste accepté.
        Verif.vrai(Compilateur.compilerTexte("test.lg", USER + ROUTE, "r".repeat(58), false).erreurs().isEmpty(),
                "58 caractères sans badge");
    }
}
