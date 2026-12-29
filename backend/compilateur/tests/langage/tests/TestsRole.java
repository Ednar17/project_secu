package langage.tests;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import langage.Compilateur;
import langage.Limites;
import langage.Main;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.generation.GenerateurSql;

/**
 * Le rôle applicatif : son nom (option --role), le bloc qui le crée ou refuse de le réutiliser,
 * et ce que l'en-tête du schéma et le rapport disent de l'installation.
 *
 * Rien ici n'est exécuté sur un PostgreSQL : ces tests vérifient le TEXTE produit, pas son effet.
 */
public final class TestsRole {

    private String out;
    private String err;

    private int lancer(String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = Main.executer(args, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8));
        out = o.toString(StandardCharsets.UTF_8);
        err = e.toString(StandardCharsets.UTF_8);
        return code;
    }

    private static Path ecrire(Path fichier, String contenu) {
        try {
            Files.createDirectories(fichier.getParent());
            Files.write(fichier, contenu.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AssertionError("écriture impossible : " + e);
        }
        return fichier;
    }

    /** Des noms que rien ne doit laisser passer : ils sortiraient des guillemets, ou désignent un rôle du système. */
    private static final String[] REFUSES = {
        "", " ", "pg_app", "PG_APP", "Pg_monitor", "pg_", "postgres", "Postgres", "POSTGRES", "public", "PUBLIC", "none",
        "None", "a b", "a\"b", "a'b", "a;b", "a--b", "9a", "été", "app\n", "app\r", "app\t", "$x", "a$b", "a.b",
        "\"app\"", "'app'", "app;DROP", "a\\b", "a/b", "a,b", "app ", " app", "a\u0000b", "a b", "аpp",
        "a".repeat(Limites.LONGUEUR_MAX_IDENTIFIANT + 1), "a".repeat(100_000),
    };

    private static final String[] ACCEPTES = {
        "app", "App", "APP", "a", "_x", "appli_2", "a".repeat(Limites.LONGUEUR_MAX_IDENTIFIANT), "postgres2", "pgapp",
        "publics", "pg", "x_pg_y", "nones",
    };

    /** Un nom d'essai, montrable dans un message : sa longueur et ses seuls caractères ordinaires. */
    private static String visible(String nom) {
        String court = nom.length() > 40 ? nom.substring(0, 40) : nom;
        return "[" + court.replaceAll("[^A-Za-z0-9_ .;$-]", "?") + "] (" + nom.length() + " caractères)";
    }

    // ------------------------------------------------------------------ le nom

    public void testLesNomsDeRoleRefusesNeProduisentRien() {
        for (String nom : REFUSES) {
            Verif.vrai(GenerateurSql.refusDuRole(nom) != null, "nom refusé : " + visible(nom));
            Resultat r = Compilateur.compilerTexte("notes.lg", Outils.notes(), nom);
            Verif.egal(List.of(Codes.OPTION_INVALIDE + "@1"), Outils.codes(r), "une erreur E002 pour " + visible(nom));
            Verif.vrai(r.schemaSql() == null && r.rapport() == null, "aucune sortie");
            r = Compilateur.compilerOctets("notes.lg", Outils.notes().getBytes(StandardCharsets.UTF_8), nom);
            Verif.vrai(!r.reussie() && r.schemaSql() == null, "ni par l'autre entrée");
        }
        Verif.vrai(GenerateurSql.refusDuRole(null) != null, "null est refusé");
        Verif.vrai(!Compilateur.compilerTexte("notes.lg", Outils.notes(), null).reussie(), "null : refusé, sans exception");
    }

    public void testLesNomsDeRoleAcceptes() {
        for (String nom : ACCEPTES) {
            Verif.egal(null, GenerateurSql.refusDuRole(nom), "nom accepté : " + nom);
            Resultat r = Compilateur.compilerTexte("notes.lg", Outils.notes(), nom);
            Verif.vrai(r.reussie(), nom + " : " + r.erreurs());
        }
    }

    // ------------------------------------------------------------------ le schéma avec un autre rôle

    public void testLeRoleChoisiEstLeSeulNommeDansLeSchema() {
        String role = "appli_2";
        Resultat r = Compilateur.compilerTexte("notes.lg", Outils.notes(), role);
        Resultat defaut = Compilateur.compilerTexte("notes.lg", Outils.notes());
        Verif.vrai(r.reussie(), "accepté");
        String sql = r.schemaSql();
        // Le bloc du rôle, tel quel, une fois, juste après BEGIN ; aucun autre bloc de code.
        String reste = Outils.sansLeBlocDuRole(sql, role);
        Verif.contient(sql, "\nBEGIN;\n\n" + GenerateurSql.CHEMIN_DE_RECHERCHE + "\n\n" + Outils.blocDuRole(role) + "GRANT USAGE ON SCHEMA \"public\" TO \"appli_2\";\n",
                "le bloc, puis le droit d'usage du schéma");
        // Hors des commentaires, chaque « TO » d'un droit ou d'une politique vise ce rôle, et « app » n'apparaît plus.
        String code = reste.replaceAll("(?m)^--.*$", "");
        Verif.vrai(Outils.compter(code, " TO \"appli_2\"") >= 13 + 4 * 3 + 1, "toutes les politiques et tous les droits");
        Verif.egal(Outils.compter(code, " TO \""), Outils.compter(code, " TO \"appli_2\""), "aucun droit pour un autre rôle");
        Verif.vrai(!code.contains("\"app\"") && !sql.contains("'app'"), "le rôle par défaut n'apparaît nulle part");
        // Au nom du rôle près, c'est le même schéma que par défaut : le rôle ne change rien d'autre.
        Verif.egal(defaut.schemaSql(), sql.replace("\"appli_2\"", "\"app\"").replace("'appli_2'", "'app'")
                .replace("le role appli_2 existe", "le role app existe"), "seul le nom du rôle change");
        // Le rapport nomme le même rôle.
        Verif.contient(r.rapport(), "membre du rôle `appli_2`, sans `BYPASSRLS`", "condition 1");
        Verif.contient(r.rapport(), "Droits du rôle `appli_2`, colonne par colonne", "droits par colonne");
        Verif.contient(r.rapport(), "seuls le propriétaire et le rôle appli_2 doivent apparaître", "requêtes de contrôle");
        Verif.vrai(!r.rapport().contains("rôle `app`") && !r.rapport().contains("rôle app "), "et jamais le rôle par défaut");
    }

    public void testLeBlocNeReutiliseJamaisUnRoleTropPuissant() {
        // Le texte du bloc est fixe (voir Outils.blocDuRole, recopié à la main) : on relit ici ce qu'il doit dire.
        String bloc = Outils.blocDuRole("app");
        Verif.contient(Compilateur.compilerTexte("notes.lg", Outils.notes()).schemaSql(), bloc, "le bloc attendu est celui du schéma");
        Verif.egal(1, Outils.compter(bloc, "CREATE ROLE "), "une seule création");
        Verif.contient(bloc, "  IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'app') THEN\n    CREATE ROLE \"app\" "
                + "NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;", "créé seulement s'il manque, sans privilège");
        Verif.contient(bloc, "rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb OR rolreplication", "les cinq privilèges refusés");
        Verif.contient(bloc, "pg_catalog.pg_auth_members AS m\n      JOIN pg_catalog.pg_roles AS r ON r.oid = m.member "
                + "WHERE r.rolname = 'app'", "membre d'un autre rôle : refusé");
        Verif.egal(2, Outils.compter(bloc, "    RAISE EXCEPTION 'le role app "), "deux refus du rôle lui-même");
        Verif.egal(8, Outils.compter(bloc, "RAISE EXCEPTION '"), "huit refus en tout, par une erreur qui "
                + "annule la transaction");
        // Le bloc ne modifie ni ne supprime un rôle existant : ALTER, DROP, GRANT et REVOKE n'y figurent que dans
        // un conseil (HINT) ; rien n'y est exécuté par EXECUTE.
        for (String ligne : bloc.split("\n")) {
            String t = ligne.trim();
            Verif.vrai(!t.startsWith("DROP") && !t.startsWith("ALTER") && !t.startsWith("GRANT") && !t.startsWith("REVOKE"),
                    "ligne qui modifierait un rôle : " + ligne);
        }
        Verif.vrai(!bloc.contains("EXECUTE"), "aucun SQL dynamique dans le bloc du rôle");
        // Les noms de rôles lus dans le catalogue n'entrent dans un message que comme paramètre (%), jamais dans le texte.
        Verif.vrai(!bloc.contains("' || membre.rolname") && !bloc.contains("membre.rolname || '"), "noms en paramètres");
        // Tout ce qui précède BEGIN est un commentaire : l'en-tête ne peut pas devenir du SQL.
        String sql = Compilateur.compilerTexte("notes.lg", Outils.notes(), "appli_2").schemaSql();
        for (String ligne : sql.substring(0, sql.indexOf("\nBEGIN;\n")).split("\n")) {
            Verif.vrai(ligne.isEmpty() || ligne.startsWith("--"), "ligne d'en-tête hors commentaire : " + ligne);
        }
    }

    public void testUnRoleExistantQuiPeutSeConnecterEstRefuse() {
        // Essai k7 (PostgreSQL 18.7) : un rôle existant avec LOGIN était réutilisé sans un mot. Le rôle applicatif
        // ne se connecte jamais (un rôle de connexion en est membre) : LOGIN est refusé comme les autres privilèges.
        for (String role : new String[] {"app", "appli_2"}) {
            String sql = Compilateur.compilerTexte("notes.lg", Outils.notes(), role).schemaSql();
            Verif.contient(sql, "  ELSIF EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = '" + role + "'\n"
                    + "      AND (rolcanlogin OR rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb OR rolreplication)) THEN\n"
                    + "    RAISE EXCEPTION 'le role " + role + " existe deja avec un privilege refuse (LOGIN ou contournement des regles)';",
                    "LOGIN refusé, dans la même condition que les autres privilèges, pour " + role);
            Verif.contient(sql, "CREATE ROLE \"" + role + "\" NOLOGIN ", "et le rôle créé n'a jamais LOGIN");
        }
    }

    // ------------------------------------------------------------------ ce que disent l'en-tête et le rapport

    public void testLEnTeteDitCommentPoserLIdentiteEtInstaller() {
        Resultat r = Compilateur.compilerTexte("notes.lg", Outils.notes());
        String sql = r.schemaSql();
        String entete = sql.substring(0, sql.indexOf("\nBEGIN;\n"));
        // L'identité : dans une transaction, par SET LOCAL ; et pourquoi.
        Verif.contient(entete, "pose elle-même l'utilisateur vérifié, DANS une transaction, par SET LOCAL :", "SET LOCAL");
        Verif.contient(entete, "SELECT pg_catalog.set_config('app.user_id', <identifiant>, true);   -- true = LOCAL", "la forme exacte");
        Verif.contient(entete, "Un SET sans LOCAL garde l'identité pour toute la session, donc pour la requête suivante\n"
                + "--     d'un autre utilisateur sur la même connexion.", "le danger d'un SET de session");
        // L'installation : la commande, et le code de retour qui ment sans ON_ERROR_STOP.
        Verif.contient(entete, "--     psql -v ON_ERROR_STOP=1 -f schema.sql\n", "la commande exacte");
        Verif.contient(entete, "Sans ON_ERROR_STOP, psql rend 0 même après des erreurs : la transaction unique fait que\n"
                + "--   rien ne s'installe, mais le code de retour ment.", "psql rend 0");
        Verif.contient(entete, "PostgreSQL 13 ou plus (gen_random_uuid sans extension)", "la version supposée");
        // Les colonnes : SELECT * et RETURNING *, et la suite prévue pour les secrets.
        Verif.contient(entete, "`SELECT *` et `RETURNING *` échouent donc sur une table qui porte un Secret", "SELECT * et RETURNING *");
        Verif.contient(entete, "l'application nomme ses colonnes", "ce qu'il faut faire");
        Verif.contient(entete, "vérification d'un secret passera par une fonction de l'hôte (étape suivante)", "et la suite");
        // Les phrases fausses d'avant n'y sont plus.
        for (String fausse : new String[] {"toute règle qui utilise", "refuse tout", "psql continue après une erreur et rend 0."}) {
            Verif.vrai(!sql.contains(fausse) && !r.rapport().contains(fausse), "phrase retirée : " + fausse);
        }
        // Le rapport dit la même chose.
        String rapport = r.rapport();
        Verif.contient(rapport, "DANS une transaction, par `SET LOCAL`", "rapport : SET LOCAL");
        Verif.contient(rapport, "Un `SET` sans `LOCAL` garde l'identité pour toute la session", "rapport : le danger");
        Verif.contient(rapport, "psql rend 0 même après des erreurs", "rapport : le code de retour");
        Verif.contient(rapport, "`SELECT *` et `RETURNING *` échouent sur une table qui en porte une. L'application nomme ses "
                + "colonnes ; la vérification d'un secret passera par une fonction de l'hôte, étape suivante.", "rapport : les secrets");
        Verif.contient(rapport, "L'option `--role <nom>` du compilateur donne un rôle à chaque application.", "rapport : --role");
        Verif.contient(rapport, "l'installation échoue quand il a `LOGIN`, `SUPERUSER`, `BYPASSRLS`, `CREATEROLE`, `CREATEDB` ou "
                + "`REPLICATION`, ou quand il est membre d'un autre rôle", "rapport : le refus d'un rôle trop puissant");
    }

    // ------------------------------------------------------------------ ligne de commande

    public void testOptionRoleEnLigneDeCommande() {
        Path travail = Outils.dossierDeTravail("role-cli");
        Path source = ecrire(travail.resolve("notes.lg"), Outils.notes());
        Path s = travail.resolve("s");
        Verif.egal(0, lancer("compiler", source.toString(), "--sortie", s.toString(), "--role", "appli_2"), "accepté");
        Verif.contient(Outils.lire(s.resolve("schema.sql")), "CREATE ROLE \"appli_2\" NOLOGIN", "le rôle choisi est dans le schéma");
        Verif.contient(Outils.lire(s.resolve("rapport-securite.md")), "membre du rôle `appli_2`", "et dans le rapport");
        // L'ordre des options ne compte pas ; sans option, c'est `app`.
        Verif.egal(0, lancer("compiler", "--role", "autre", "--sortie", s.toString(), source.toString()), "autre ordre");
        Verif.contient(Outils.lire(s.resolve("schema.sql")), "CREATE ROLE \"autre\" NOLOGIN", "le schéma est remplacé");
        Verif.egal(0, lancer("compiler", source.toString(), "--sortie", s.toString()), "sans --role");
        String schema = Outils.lire(s.resolve("schema.sql"));
        Verif.contient(schema, "CREATE ROLE \"app\" NOLOGIN", "le rôle par défaut");

        // Mauvaise utilisation : code 2, et les sorties en place ne sont ni supprimées ni remplacées.
        String[][] mauvais = {
            {"compiler", source.toString(), "--sortie", s.toString(), "--role"},
            {"compiler", source.toString(), "--sortie", s.toString(), "--role", "a", "--role", "b"},
            {"compiler", source.toString(), "--role", "a"},
            {"lot", travail.toString(), "--role", "a"},
        };
        for (String[] args : mauvais) {
            Verif.egal(2, lancer(args), "mauvaise utilisation : " + String.join(" ", args));
            Verif.egal("", out, "rien sur la sortie standard");
            Verif.egal(schema, Outils.lire(s.resolve("schema.sql")), "le schéma en place est intact");
        }
        for (String nom : new String[] {"pg_app", "postgres", "POSTGRES", "a b", "a\"b", "a'; DROP ROLE x; --", "", "public",
            "x_badge", "x_etat", "X_BADGE", "x_Etat", "_badge"}) {
            Verif.egal(2, lancer("compiler", source.toString(), "--sortie", s.toString(), "--role", nom), "refusé : " + nom);
            Verif.contient(err, "erreur E002: Option --role : ", "le message dit quelle option");
            Verif.vrai(!err.contains("DROP ROLE"), "le nom refusé n'est pas recopié tel quel");
            Verif.egal("", out, "aucun succès annoncé");
            Verif.egal(schema, Outils.lire(s.resolve("schema.sql")), "le schéma en place est intact après " + nom);
            Verif.egal(List.of("rapport-securite.md", "schema.sql"), Outils.fichiersDe(s), "rien n'est supprimé");
        }
        Verif.egal(2, lancer("compiler", source.toString(), "--sortie", travail.resolve("neuf").toString(), "--role", "pg_x"), "refusé");
        Verif.vrai(!Files.exists(travail.resolve("neuf")), "le dossier n'est pas créé");
    }
}
