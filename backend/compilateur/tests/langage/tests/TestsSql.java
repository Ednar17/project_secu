package langage.tests;

import static langage.tests.Outils.FERME;
import static langage.tests.Outils.USER;
import static langage.tests.Outils.accepte;
import static langage.tests.Outils.compter;
import static langage.tests.Outils.regle;
import static langage.tests.Outils.table;
import static langage.tests.Outils.verifierSql;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import langage.Compilateur;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.generation.GenerateurRapport;
import langage.generation.GenerateurSql;
import langage.generation.Sql;

/** Tests du SQL produit : échappement, structure exigée par le modèle de menace, aucune fuite de texte. */
public final class TestsSql {

    private static final String MOI = "NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid";

    // ------------------------------------------------------------------ la fonction d'échappement

    public void testIdentifiantToujoursEntreGuillemetsEtGuillemetsDoubles() {
        Verif.egal("\"Note\"", Sql.identifiant("Note"), "nom simple");
        Verif.egal("\"a\"\"b; DROP TABLE x; --\"", Sql.identifiant("a\"b; DROP TABLE x; --"), "guillemet doublé");
        Verif.egal("\"\"\"\"", Sql.identifiant("\""), "un guillemet seul");
        Verif.egal("\"select\"", Sql.identifiant("select"), "mot réservé");
        Verif.egal("\"x'y\"", Sql.identifiant("x'y"), "apostrophe laissée telle quelle entre guillemets doubles");
    }

    public void testIdentifiantsHostilesRestentUnSeulNomPourLeLecteurSql() {
        String[] hostiles = {"a\"b", "\"; DROP TABLE \"User\"; --", "x */ y /* z", "a\nb", "'; SELECT 1; --", "a\"\"b",
            "\"\"\"", "-- commentaire", "$$ x $$", "a\\\"b"};
        for (String nom : hostiles) {
            String sql = "CREATE TABLE " + Sql.identifiant(nom) + " ();";
            List<String> noms = verifierSql(sql.replace("\n", " "));
            Verif.egal(1, noms.size(), "un seul nom vu pour : " + nom);
            Verif.egal(nom.replace("\n", " "), noms.get(0), "le nom relu est le nom donné");
        }
    }

    public void testIdentifiantsRefuses() {
        String[] refuses = {null, "", "a\u0000b", "a".repeat(64), "é".repeat(32)};
        for (String nom : refuses) {
            try {
                Sql.identifiant(nom);
            } catch (IllegalArgumentException attendu) {
                continue;
            }
            throw new AssertionError("identifiant accepté à tort : " + nom);
        }
        Sql.identifiant("a".repeat(63));
        Sql.identifiant("é".repeat(31));
    }

    // ------------------------------------------------------------------ noms venus du source

    public void testNomsHostilesRefusesParLeLexer() {
        String[] noms = {"No\"te", "Note;", "Note--", "\"Note\"", "Note'", "No te", "Note/*x*/", "Note$", "Nôte",
            "Note\\", "Note)", "Note; DROP TABLE x; --", "[Note]", "`Note`"};
        for (String nom : noms) {
            Resultat r = Outils.compiler(USER + "table " + nom + " {\n id: Id\n" + FERME + "}\n");
            Verif.vrai(!r.reussie() && r.schemaSql() == null, "nom de table accepté à tort : " + nom);
            Verif.vrai(r.erreurs().stream().noneMatch(d -> d.code().equals(Codes.ERREUR_INTERNE)), "refus propre pour " + nom);
            r = Outils.compiler(table(" " + nom + ": Int\n"));
            Verif.vrai(!r.reussie() && r.schemaSql() == null, "nom de champ accepté à tort : " + nom);
        }
    }

    public void testMotsReservesDuSqlCommeNoms() {
        String[] mots = {"select", "from", "where", "order", "group", "drop", "null", "insert", "update", "grant",
            "policy", "role", "app", "uuid", "text", "boolean", "all", "public", "current_user", "session_user",
            "primary", "check", "default", "references", "as", "on", "using", "with"};
        StringBuilder source = new StringBuilder(USER);
        for (String mot : mots) {
            // Chaque mot sert de nom de table, de nom de champ, et apparaît dans une règle.
            source.append("table ").append(mot).append("_t {\n id: Id\n ").append(mot).append(": Bool\n u: Ref<User>\n")
                    .append(" access read when ").append(mot).append(" and u == me\n")
                    .append(" access write when never\n access delete when never\n}\n");
        }
        // Et quelques tables qui portent le mot nu (ceux qui ne se confondent pas à la casse près).
        for (String mot : new String[] {"select", "from", "order", "user_", "table_", "null"}) {
            source.append("table ").append(mot).append(" {\n id: Id\n").append(FERME).append("}\n");
        }
        Resultat r = accepte(source.toString());
        List<String> noms = verifierSql(r.schemaSql());
        for (String mot : mots) {
            Verif.vrai(noms.contains(mot), "le nom " + mot + " est présent, entre guillemets");
            Verif.contient(r.schemaSql(), "\"" + mot + "_t\".\"" + mot + "\"", "colonne qualifiée et entre guillemets");
        }
        Verif.contient(r.schemaSql(), "CREATE TABLE \"public\".\"select\" (", "table nommée select");
    }

    public void testTableNommeeUserEnMinusculesEtUserCoexistentPas() {
        Outils.refuseSeul(USER + "table user {\n id: Id\n" + FERME + "}\n", Codes.NOM_EN_DOUBLE, 7);
    }

    public void testNomsDe63CaracteresQuiNeDifferentQuALaFin() {
        String base = "t".repeat(62);
        String champ = "c".repeat(62);
        StringBuilder source = new StringBuilder(USER);
        for (String suffixe : new String[] {"a", "b", "c"}) {
            source.append("table ").append(base).append(suffixe).append(" {\n id: Id\n ")
                    .append(champ).append("x: Bool\n ").append(champ).append("y: Bool\n u: Ref<User>\n")
                    .append(" access read when ").append(champ).append("x and u == me\n")
                    .append(" access write when ").append(champ).append("y and u == me\n")
                    .append(" access delete when never\n}\n")
                    .append("extend ").append(base).append(suffixe).append(" {\n access read when u == me\n}\n");
        }
        Resultat r = accepte(source.toString());
        List<String> noms = verifierSql(r.schemaSql()); // vérifie aussi : chaque nom fait 63 octets au plus
        for (String suffixe : new String[] {"a", "b", "c"}) {
            Verif.contient(r.schemaSql(), "CREATE TABLE \"public\".\"" + base + suffixe + "\" (", "les trois tables existent, distinctes");
        }
        Verif.vrai(noms.contains(champ + "x") && noms.contains(champ + "y"), "les deux champs longs existent");

        // Aucune collision : chaque couple (table, politique) est unique.
        Set<String> couples = new HashSet<>();
        int nb = 0;
        for (String ligne : r.schemaSql().split("\n")) {
            if (ligne.startsWith("CREATE POLICY ")) {
                String couple = ligne.substring(0, ligne.indexOf(" FOR "));
                Verif.vrai(couples.add(couple), "politique en double : " + couple);
                nb++;
            }
        }
        Verif.egal(4 + 3 * (2 + 2 + 1), nb, "User (4), puis par table : 2 lectures, 1 écriture (2 politiques), 1 suppression");

        Outils.refuseSeul(USER + "table " + base + "ab {\n id: Id\n" + FERME + "}\n", Codes.IDENTIFIANT_TROP_LONG, 7);
    }

    // ------------------------------------------------------------------ structure du schéma

    private static String notesSql() {
        return accepte(Outils.notes()).schemaSql();
    }

    public void testEnTeteEtTransactionUnique() {
        String sql = notesSql();
        verifierSql(sql);
        Verif.vrai(sql.startsWith(GenerateurSql.MARQUEUR + "\n"), "le marqueur est la première ligne");
        Verif.contient(sql, "généré, non testé contre un vrai PostgreSQL", "l'avertissement exigé est en tête");
        Verif.contient(sql, "--  1. L'application ne doit JAMAIS se connecter en superutilisateur ni en propriétaire "
                + "des tables (sinon les règles ne s'appliquent pas).", "la phrase sur le rôle");
        Verif.vrai(sql.indexOf("généré, non testé") < sql.indexOf("BEGIN;"), "avant tout ordre SQL");
        Verif.egal(1, compter(sql, "BEGIN;"), "un seul BEGIN");
        Verif.egal(1, compter(sql, "COMMIT;"), "un seul COMMIT");
        Verif.vrai(sql.endsWith("COMMIT;\n"), "COMMIT est le dernier ordre");
        Verif.vrai(!sql.contains("\r"), "fins de ligne LF seulement");
        // Tout ordre SQL est entre BEGIN et COMMIT.
        String avant = sql.substring(0, sql.indexOf("BEGIN;"));
        for (String ligne : avant.split("\n")) {
            Verif.vrai(ligne.isEmpty() || ligne.startsWith("--"), "rien d'autre que des commentaires avant BEGIN : " + ligne);
        }
    }

    /**
     * Les mots de la syntaxe SQL et PL/pgSQL qu'une parenthèse peut suivre dans le schéma : aucun ne se cherche dans un
     * schéma de la base. EXTRACT, POSITION et NULLIF en sont : l'analyseur de PostgreSQL les lie lui-même.
     */
    private static final java.util.Set<String> SUIVIS_D_UNE_PARENTHESE = java.util.Set.of("ALL", "AND", "ANY", "ARRAY", "AS", "BETWEEN",
            "BY", "CHECK", "COALESCE", "DISTINCT", "ELSIF", "EXISTS", "EXTRACT", "FROM", "IF", "IN", "INSERT", "KEY", "LATERAL", "NOT",
            "NULLIF", "ON", "OR", "POSITION", "SELECT", "THEN", "UNIQUE", "UPDATE", "USING", "VALUES", "WHEN", "WHERE");

    /** Les appels du schéma qui ne disent pas `pg_catalog.` ; commentaires, textes et noms entre guillemets ôtés. */
    private static java.util.Set<String> appelsNonQualifies(String sql) {
        String nu = java.util.regex.Pattern.compile("--.*|'(?:[^']|'')*'|\"(?:[^\"]|\"\")*\"").matcher(sql)
                .replaceAll(m -> m.group().startsWith("--") ? "" : m.group().startsWith("'") ? "''" : "\"\"")
                .replaceAll("\\b(AS|RECURSIVE) [a-z_]+ ?\\([a-z_, ]+\\)", "$1 x"); // des noms de colonnes, pas un appel
        java.util.Set<String> l = new java.util.TreeSet<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("([A-Za-z_][A-Za-z0-9_.]*)\\s*\\(").matcher(nu);
        while (m.find()) {
            String mot = m.group(1);
            if (!mot.matches("pg_catalog\\.[a-z_0-9]+") && !SUIVIS_D_UNE_PARENTHESE.contains(mot.toUpperCase(java.util.Locale.ROOT))) {
                l.add(mot);
            }
        }
        return l;
    }

    public void testLeCheminDeRechercheEstFixeEtChaqueAppelQualifie() {
        // L'épreuve d'abord : elle voit un appel nu, et pas un appel qualifié, un commentaire, un texte ni un mot de la syntaxe.
        Verif.egal(java.util.Set.of("char_length", "public.f"), appelsNonQualifies("-- g(\nCHECK (char_length(\"x(\") > 1 AND"
                + " pg_catalog.left('h(', 1) = '' OR public.f (2) IN (3))"), "l'épreuve elle-même");
        List<Path> sources = new ArrayList<>();
        for (Path dossier : new Path[] {Outils.exemples(), Outils.racine.resolve("hote")}) {
            try (java.util.stream.Stream<Path> s = java.nio.file.Files.walk(dossier)) {
                s.filter(p -> p.toString().endsWith(".lg")).sorted().forEach(sources::add);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
        int vus = 0;
        int badges = 0;
        int pseudos = 0;
        for (Path p : sources) {
            Resultat r = Compilateur.compilerTexte(p.getFileName().toString(), Outils.lire(p));
            if (!r.reussie() || r.schemaSql() == null) {
                continue;
            }
            String sql = r.schemaSql();
            vus++;
            badges += sql.contains("badge$1") ? 1 : 0;
            pseudos += sql.contains("CREATE UNIQUE INDEX") ? 1 : 0;
            Verif.egal(java.util.Set.of(), appelsNonQualifies(sql), p + " : chaque fonction dit son schéma");
            Verif.egal(1, compter(sql, "\nBEGIN;\n\n" + GenerateurSql.CHEMIN_DE_RECHERCHE + "\n\nDO $langage$\n"),
                    p + " : le chemin est fixé avant tout autre ordre");
            Verif.egal(1, compter(sql, "search_path"), p + " : rien d'autre ne le change");
        }
        Verif.vrai(vus > 10 && badges > 0 && pseudos > 0, "des schémas lus, avec badge et avec pseudo : " + vus + ", " + badges + ", " + pseudos);
        Verif.egal("SET LOCAL search_path = pg_catalog, pg_temp;", GenerateurSql.CHEMIN_DE_RECHERCHE, "le catalogue seul, pg_temp en dernier");
    }

    public void testRienDInterdit() {
        // Hors des trois blocs de code (relus ligne à ligne par Outils), PUBLIC n'apparaît plus du tout :
        // les droits déjà en place sont retirés par le bloc de retrait, à tous les bénéficiaires.
        String sql = Outils.sansLeBlocDuRole(notesSql()).replaceAll("(?m)--.*$", "");
        for (String interdit : new String[] {"IF NOT EXISTS", "IF EXISTS", "FOR ALL", "GRANT ALL", "PUBLIC", "COALESCE",
            "IS DISTINCT", "IS NOT DISTINCT", "CASCADE", "TRUNCATE", " BYPASSRLS", "SECURITY DEFINER", "DROP ", "E'", "$$",
            "REVOKE"}) {
            Verif.vrai(!sql.contains(interdit), "le schéma contient « " + interdit + " »");
        }
        Verif.contient(notesSql(), "NOBYPASSRLS", "le rôle n'a pas BYPASSRLS");
    }

    public void testRlsActiveeJusteApresChaqueTable() {
        String[] lignes = notesSql().split("\n");
        int nbTables = 0;
        for (int k = 0; k < lignes.length; k++) {
            if (lignes[k].startsWith("CREATE TABLE ")) {
                nbTables++;
                String nom = lignes[k].substring("CREATE TABLE ".length(), lignes[k].length() - 2);
                int fin = k;
                while (!lignes[fin].equals(");")) {
                    fin++;
                }
                Verif.egal("ALTER TABLE " + nom + " ENABLE ROW LEVEL SECURITY;", lignes[fin + 1], "ENABLE juste après " + nom);
                Verif.egal("ALTER TABLE " + nom + " FORCE ROW LEVEL SECURITY;", lignes[fin + 2], "FORCE juste après " + nom);
                Verif.vrai(nom.startsWith("\"public\".\""), "table qualifiée par son schéma : " + nom);
                Verif.egal("", lignes[fin + 3], "rien d'autre après FORCE : les droits viennent après le retrait");
                // Nos droits, après le bloc de retrait des droits déjà en place : quatre lignes par table.
                int g = 0;
                while (!lignes[g].equals("GRANT SELECT" + lignes[g].substring(Math.min(12, lignes[g].length())))
                        || !lignes[g].endsWith(") ON " + nom + " TO \"app\";")) {
                    g++;
                }
                Verif.vrai(g > k, "les droits de " + nom + " viennent après sa création");
                Verif.vrai(lignes[g].startsWith("GRANT SELECT (\""), "SELECT par colonne : " + lignes[g]);
                Verif.vrai(lignes[g + 1].startsWith("GRANT INSERT (\"") && lignes[g + 1].endsWith(") ON " + nom + " TO \"app\";"),
                        "INSERT par colonne : " + lignes[g + 1]);
                Verif.vrai(lignes[g + 2].startsWith("GRANT UPDATE (\"") && lignes[g + 2].endsWith(") ON " + nom + " TO \"app\";"),
                        "UPDATE par colonne : " + lignes[g + 2]);
                Verif.egal("GRANT DELETE ON " + nom + " TO \"app\";", lignes[g + 3], "DELETE, seul droit sur la table entière");
            }
        }
        String tout = notesSql();
        Verif.vrai(tout.indexOf("\nDO $langage$\nDECLARE\n  nos_tables") > tout.lastIndexOf("FORCE ROW LEVEL SECURITY;")
                && tout.indexOf("\nDO $langage$\nDECLARE\n  nos_tables") < tout.indexOf("\nGRANT SELECT ("),
                "le retrait des droits déjà en place : après la dernière table, avant le premier GRANT");
        Verif.egal(3, nbTables, "trois tables");
        Verif.egal(3 * 4 + 1, compter(notesSql(), "\nGRANT "), "quatre GRANT par table, et l'usage du schéma : aucun autre");
        Verif.contient(notesSql(), "\nGRANT USAGE ON SCHEMA \"public\" TO \"app\";\n", "usage du schéma");
        Verif.contient(notesSql(), "CREATE ROLE \"app\" NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;",
                "rôle applicatif sans privilège");
    }

    public void testLesDroitsHeritesSontRetiresPuisVerifies() {
        // Le schéma retire tout droit déjà en place (bloc de retrait), puis relit le
        // catalogue en fin de transaction et échoue si un droit contredit le schéma (bloc final).
        String sql = notesSql();
        Outils.sansLeBlocDuRole(sql);
        Verif.contient(sql, "  nos_tables pg_catalog.oid[] := ARRAY[\n"
                + "    '\"public\".\"User\"'::pg_catalog.regclass,\n"
                + "    '\"public\".\"Note\"'::pg_catalog.regclass,\n"
                + "    '\"public\".\"Share\"'::pg_catalog.regclass]::pg_catalog.oid[];\n", "les trois tables, dans l'ordre du source");
        Verif.egal(2, compter(sql, "  nos_tables pg_catalog.oid[] := ARRAY["), "dans le retrait et dans le bloc final");
        Verif.contient(sql, "  IF pg_catalog.has_column_privilege('app', '\"public\".\"User\"', 'password', 'SELECT') THEN\n"
                + "    RAISE EXCEPTION 'une colonne Secret est lisible par le role applicatif : installation annulee';\n"
                + "  END IF;\n  SELECT c.relname INTO d FROM pg_catalog.pg_class AS c\n",
                "le contrôle du Secret, puis la relecture de l'état RLS (A), qui clôt le bloc final");
        Verif.vrai(sql.endsWith("le desactiver pendant l''installation.';\n  END IF;\nEND\n$langage$;\n\nCOMMIT;\n"),
                "le bloc final juste avant COMMIT");
        // Un champ d'autorité : vérifié aussi (ni INSERT ni UPDATE pour le rôle).
        String moderation = accepte(Outils.lire(Outils.exemples().resolve("moderation.lg"))).schemaSql();
        Verif.contient(moderation, "  IF pg_catalog.has_column_privilege('app', '\"public\".\"User\"', 'moderator', "
                + "'INSERT, UPDATE') THEN\n    RAISE EXCEPTION 'un champ d''autorite est modifiable", "champ d'autorité vérifié");
        Verif.contient(moderation, "'\"public\".\"User\"', 'password', 'SELECT'", "et le Secret de moderation.lg");
        Outils.sansLeBlocDuRole(moderation); // les blocs ne contiennent que des lignes connues
        // Sans Secret ni champ d'autorité : aucun contrôle de colonne nommée, les contrôles généraux restent.
        String simple = accepte(Outils.regle("owner == me").replace(" pw: Secret<Text<8..64>>\n", "")).schemaSql();
        Verif.egal(0, compter(simple, "has_column_privilege('app'"), "aucun contrôle de colonne sans Secret ni autorité");
        Verif.egal(1, compter(simple, "e.grantee <> app OR e.is_grantable"), "la liste blanche des ACL reste");
    }

    public void testUnePolitiqueParRegleAvecForExplicite() {
        String sql = notesSql();
        List<String> politiques = new ArrayList<>();
        for (String ligne : sql.split("\n")) {
            if (ligne.contains("POLICY")) {
                Verif.vrai(ligne.startsWith("CREATE POLICY "), "seulement des CREATE POLICY : " + ligne);
                politiques.add(ligne);
            }
        }
        // notes.lg : 4 règles read (dont 1 par extend), 3 write, 3 delete.
        Verif.egal(4 + 2 * 3 + 3, politiques.size(), "aucune règle perdue, aucune en trop");
        int select = 0;
        int insert = 0;
        int update = 0;
        int delete = 0;
        for (String p : politiques) {
            Verif.contient(p, " TO \"app\" ", "politique donnée au seul rôle applicatif");
            if (p.contains(" FOR SELECT TO ")) {
                select++;
                Verif.vrai(p.contains(" USING (") && !p.contains("WITH CHECK"), "SELECT : USING seul");
            } else if (p.contains(" FOR INSERT TO ")) {
                insert++;
                Verif.vrai(p.contains(" WITH CHECK (") && !p.contains("USING"), "INSERT : WITH CHECK seul");
            } else if (p.contains(" FOR UPDATE TO ")) {
                update++;
                int using = p.indexOf(" USING (");
                int check = p.indexOf(" WITH CHECK (");
                Verif.vrai(using > 0 && check > using, "UPDATE : USING puis WITH CHECK");
                String exprUsing = p.substring(using + " USING ".length(), check);
                String exprCheck = p.substring(check + " WITH CHECK ".length(), p.length() - 1);
                // USING = ((lecture) AND <la règle>), WITH CHECK = <la règle> : la règle est la même des deux côtés.
                Verif.vrai(exprUsing.startsWith("((") && exprUsing.endsWith(") AND " + exprCheck + ")"),
                        "UPDATE : la règle d'écriture des deux côtés, précédée de la lecture dans USING : " + p);
            } else if (p.contains(" FOR DELETE TO ")) {
                delete++;
                Verif.vrai(p.contains(" USING (") && !p.contains("WITH CHECK"), "DELETE : USING seul");
            } else {
                throw new AssertionError("politique sans FOR explicite : " + p);
            }
        }
        Verif.egal("4/3/3/3", select + "/" + insert + "/" + update + "/" + delete, "répartition des politiques");
    }

    public void testWriteDonneLaMemeConditionPourInsertEtUpdate() {
        String sql = accepte(regle("owner == me").replace("access write when never", "access write when owner == me and flag"))
                .schemaSql();
        String condition = "((\"T\".\"owner\" = " + MOI + ") AND \"T\".\"flag\")";
        String lecture = "((\"T\".\"owner\" = " + MOI + "))";
        Verif.contient(sql, "FOR INSERT TO \"app\" WITH CHECK (" + condition + ");", "INSERT");
        Verif.contient(sql, "FOR UPDATE TO \"app\" USING ((" + lecture + ") AND (" + condition + ")) WITH CHECK ("
                + condition + ");", "UPDATE : la lecture, puis la même condition que l'INSERT");
    }

    // ------------------------------------------------------------------ on ne modifie ni ne supprime ce qu'on ne lit pas

    /** La politique de ce genre et de ce rang (« delete$1 ») sur la table T, ou une erreur si elle manque. */
    private static String politique(String sql, String nom) {
        String debut = "CREATE POLICY \"" + nom + "\" ON \"public\".\"T\" ";
        int depart = sql.indexOf(debut);
        Verif.vrai(depart >= 0 && sql.indexOf(debut, depart + 1) < 0, "une politique " + nom + " et une seule");
        return sql.substring(depart + debut.length(), sql.indexOf("\n", depart));
    }

    public void testModifierEtSupprimerExigentDePouvoirLire() {
        String source = USER + "table T {\n id: Id\n owner: Ref<User>\n flag: Bool\n access read when owner == me\n"
                + " access write when flag\n access delete when always\n}\n";
        Resultat r = accepte(source);
        String sql = r.schemaSql();
        String lecture = "((\"T\".\"owner\" = " + MOI + "))";
        Verif.egal("FOR DELETE TO \"app\" USING ((" + lecture + ") AND (TRUE));", politique(sql, "delete$1"),
                "`delete when always` ne supprime que ce qu'on peut lire");
        Verif.egal("FOR UPDATE TO \"app\" USING ((" + lecture + ") AND (\"T\".\"flag\")) WITH CHECK (\"T\".\"flag\");",
                politique(sql, "update$1"), "`write when flag` ne modifie que ce qu'on peut lire");
        // La création et la lecture, elles, ne changent pas.
        Verif.egal("FOR INSERT TO \"app\" WITH CHECK (\"T\".\"flag\");", politique(sql, "insert$1"), "INSERT : la règle seule");
        Verif.egal("FOR SELECT TO \"app\" USING ((\"T\".\"owner\" = " + MOI + "));", politique(sql, "read$1"), "SELECT : la règle seule");
        // Le rapport le dit à chaque opération, et dans la liste de ce qui est plus fermé que le source.
        Verif.contient(r.rapport(), "- Supprimer une ligne exige aussi de pouvoir la lire : la condition `USING` de la "
                + "politique DELETE est (règle de lecture finale de `T`) ET (cette règle).", "dit pour la suppression");
        Verif.contient(r.rapport(), "- Modifier une ligne exige aussi de pouvoir la lire : la condition `USING` de la "
                + "politique UPDATE est (règle de lecture finale de `T`) ET (cette règle). Créer une ligne (INSERT) ne "
                + "l'exige pas.", "dit pour la modification");
        Verif.contient(r.rapport(), "la règle de lecture est ajoutée au `USING` des politiques UPDATE et DELETE",
                "et dans les limites");
        Verif.contient(sql, "--     politiques UPDATE et DELETE est (règle de lecture) AND (règle d'écriture ou de suppression).",
                "et dans l'en-tête du schéma");
    }

    public void testLaLectureExigeeEstLaRegleFinaleAvecSesExtend() {
        // Deux règles de lecture (dont une par extend, avec un exists) et deux règles de suppression :
        // chaque DELETE exige (lecture 1 OR lecture 2), entière, et ses propres alias ne répètent pas ceux de la lecture.
        String source = USER + "table T {\n id: Id\n owner: Ref<User>\n flag: Bool\n access read when owner == me\n"
                + " access write when never\n access delete when owner == me\n}\n"
                + "table P {\n id: Id\n t: Ref<T>\n who: Ref<User>\n access read when who == me\n access write when never\n"
                + " access delete when never\n}\n"
                + "extend T {\n access read when exists P(t == this, who == me)\n"
                + " access delete when flag and exists P(t == this, who == me)\n}\n";
        String sql = accepte(source).schemaSql();
        String existe = "EXISTS (SELECT 1 FROM \"public\".\"P\" AS \"e$%d\" WHERE (\"e$%d\".\"t\" = \"T\".\"id\") AND (\"e$%d\".\"who\" = "
                + MOI + ") OFFSET 0)";
        String lecture = "((\"T\".\"owner\" = " + MOI + ")) OR (" + String.format(existe, 1, 1, 1) + ")";
        Verif.egal("FOR DELETE TO \"app\" USING ((" + lecture + ") AND ((\"T\".\"owner\" = " + MOI + ")));",
                politique(sql, "delete$1"), "première règle de suppression : la lecture entière d'abord");
        Verif.egal("FOR DELETE TO \"app\" USING ((" + lecture + ") AND ((\"T\".\"flag\" AND " + String.format(existe, 2, 2, 2)
                + ")));", politique(sql, "delete$2"), "seconde règle : même lecture, alias suivant");
        // La politique de lecture elle-même garde ses alias à partir de 1.
        Verif.egal("FOR SELECT TO \"app\" USING (" + String.format(existe, 1, 1, 1) + ");", politique(sql, "read$2"), "lecture par extend");
        // Lecture fermée : plus rien ne se modifie ni ne se supprime, quelle que soit la règle ; créer reste possible.
        sql = accepte(USER + "table T {\n id: Id\n owner: Ref<User>\n access read when never\n access write when owner == me\n"
                + " access delete when owner == me\n}\n").schemaSql();
        Verif.egal("FOR DELETE TO \"app\" USING (((FALSE)) AND ((\"T\".\"owner\" = " + MOI + ")));", politique(sql, "delete$1"),
                "lecture `never` : suppression fermée");
        Verif.egal("FOR INSERT TO \"app\" WITH CHECK ((\"T\".\"owner\" = " + MOI + "));", politique(sql, "insert$1"),
                "la création, elle, ne dépend pas de la lecture");
    }

    public void testAucunePolitiqueDeModificationSansLaLecture() {
        // Sur notes.lg et sur l'exemple de modération : chaque UPDATE et chaque DELETE commence par la
        // lecture finale de SA table, entière ; aucune autre politique ne la porte.
        for (String nom : new String[] {"notes.lg", "moderation.lg"}) {
            Resultat r = langage.Compilateur.compilerFichier(Outils.exemples().resolve(nom).toString());
            Verif.vrai(r.reussie(), nom + " compile");
            java.util.Map<String, String> lectures = new java.util.HashMap<>();
            for (String ligne : r.schemaSql().split("\n")) {
                if (ligne.startsWith("CREATE POLICY \"read$")) {
                    String table = ligne.substring(ligne.indexOf(" ON ") + 4, ligne.indexOf(" FOR "));
                    String expr = ligne.substring(ligne.indexOf(" USING (") + 8, ligne.length() - 2);
                    lectures.merge(table, "(" + expr + ")", (a, b) -> a + " OR " + b);
                }
            }
            int vues = 0;
            for (String ligne : r.schemaSql().split("\n")) {
                if (ligne.contains(" FOR UPDATE TO ") || ligne.contains(" FOR DELETE TO ")) {
                    String table = ligne.substring(ligne.indexOf(" ON ") + 4, ligne.indexOf(" FOR "));
                    Verif.contient(ligne, " USING ((" + lectures.get(table) + ") AND (", nom + " : la lecture de " + table + " d'abord");
                    vues++;
                } else if (ligne.contains(" FOR INSERT TO ")) {
                    Verif.vrai(!ligne.contains(" USING "), "INSERT : pas de USING");
                }
            }
            Verif.vrai(vues >= 6, nom + " : des politiques UPDATE et DELETE ont été vues");
        }
    }

    public void testMeEstToujoursLaMemeExpression() {
        // Hors des blocs de code (le bloc final lit current_setting('server_version_num')).
        String sql = Outils.sansLeBlocDuRole(notesSql()).replaceAll("(?m)^--.*$", "");
        int nb = compter(sql, "current_setting");
        Verif.vrai(nb > 0, "me est utilisé");
        Verif.egal(nb, compter(sql, MOI), "chaque lecture de la variable passe par NULLIF et la conversion en uuid");
        Verif.egal(nb, compter(sql, " = " + MOI), "et n'apparaît que comme membre droit d'une égalité");
    }

    public void testNeverEtAlways() {
        String sql = accepte(USER + "table T {\n id: Id\n access read when always\n access write when never\n"
                + " access delete when never\n}\n").schemaSql();
        Verif.contient(sql, "ON \"public\".\"T\" FOR SELECT TO \"app\" USING (TRUE);", "always");
        Verif.contient(sql, "ON \"public\".\"T\" FOR INSERT TO \"app\" WITH CHECK (FALSE);", "never en insertion");
        Verif.contient(sql, "ON \"public\".\"T\" FOR UPDATE TO \"app\" USING (((TRUE)) AND (FALSE)) WITH CHECK (FALSE);",
                "never en modification");
        Verif.contient(sql, "ON \"public\".\"T\" FOR DELETE TO \"app\" USING (((TRUE)) AND (FALSE));", "never en suppression");
    }

    public void testExpressionsToujoursEntreParentheses() {
        String sql = accepte(regle("flag or owner == me and not flag")).schemaSql();
        Verif.contient(sql, "USING ((\"T\".\"flag\" OR ((\"T\".\"owner\" = " + MOI + ") AND (NOT \"T\".\"flag\"))));",
                "la priorité vient de l'arbre");
        sql = accepte(regle("(flag or owner == me) and flag")).schemaSql();
        Verif.contient(sql, "USING (((\"T\".\"flag\" OR (\"T\".\"owner\" = " + MOI + ")) AND \"T\".\"flag\"));",
                "les parenthèses du source sont respectées");
    }

    public void testExistsEtCheminAvecAlias() {
        // exists sur la table même de la règle (en écriture) : l'alias évite toute confusion de colonnes.
        String sql = accepte(regle("never").replace("access write when never",
                "access write when exists T(other == this, owner == me)")).schemaSql();
        Verif.contient(sql, "EXISTS (SELECT 1 FROM \"public\".\"T\" AS \"e$1\" WHERE (\"e$1\".\"other\" = \"T\".\"id\") AND "
                + "(\"e$1\".\"owner\" = " + MOI + ") OFFSET 0)", "exists avec alias");

        // Chemin à deux références : deux sous-requêtes emboîtées.
        String source = USER
                + "table A {\n id: Id\n b: Ref<B>\n" + " access read when b.c.ok and b.u == me\n"
                + " access write when never\n access delete when never\n}\n"
                + "table B {\n id: Id\n c: Ref<C>\n u: Ref<User>\n" + FERME + "}\n"
                + "table C {\n cle: Id\n ok: Bool\n" + FERME + "}\n";
        sql = accepte(source).schemaSql();
        Verif.contient(sql, "(SELECT \"p$2\".\"ok\" FROM \"public\".\"C\" AS \"p$2\" WHERE \"p$2\".\"cle\" = "
                + "(SELECT \"p$1\".\"c\" FROM \"public\".\"B\" AS \"p$1\" WHERE \"p$1\".\"id\" = \"A\".\"b\"))", "chemin b.c.ok");
        Verif.contient(sql, "((SELECT \"p$3\".\"u\" FROM \"public\".\"B\" AS \"p$3\" WHERE \"p$3\".\"id\" = \"A\".\"b\") = " + MOI + ")",
                "chemin b.u comparé à me");
        Verif.contient(sql, "ALTER TABLE \"public\".\"B\" ADD CONSTRAINT \"fk$2\" FOREIGN KEY (\"c\") REFERENCES \"public\".\"C\" (\"cle\") ON DELETE RESTRICT;",
                "la référence vise la clé, quel que soit son nom");
        verifierSql(sql);
    }

    public void testReferencesCroiseesEntreTables() {
        // A référence B et B référence A : les clés étrangères viennent après toutes les tables.
        String source = USER + "table A {\n id: Id\n b: Ref<B>\n" + FERME + "}\ntable B {\n id: Id\n a: Ref<A>\n" + FERME + "}\n";
        String sql = accepte(source).schemaSql();
        Verif.vrai(sql.indexOf("CREATE TABLE \"public\".\"B\"") < sql.indexOf("ADD CONSTRAINT \"fk$"), "tables d'abord, références ensuite");
        Verif.egal(2, compter(sql, "ON DELETE RESTRICT;"), "deux références, en RESTRICT");
    }

    public void testTypesDeColonnes() {
        String sql = accepte(regle("owner == me")).schemaSql();
        Verif.contient(sql, "  \"id\" uuid DEFAULT pg_catalog.gen_random_uuid() NOT NULL,", "Id");
        Verif.contient(sql, "  CONSTRAINT \"pk$2\" PRIMARY KEY (\"id\"),", "clé nommée par le rang de la table");
        Verif.contient(sql, "  \"owner\" uuid NOT NULL,", "Ref");
        Verif.contient(sql, "  \"flag\" boolean NOT NULL,", "Bool");
        Verif.contient(sql, "  \"n\" bigint NOT NULL,", "Int");
        Verif.contient(sql, "  \"mail\" text NOT NULL,", "Email");
        Verif.contient(sql, "  CONSTRAINT \"ck$6\" CHECK (pg_catalog.char_length(\"mail\") BETWEEN 3 AND 254 AND position('@' IN \"mail\") > 1),",
                "Email borné, contrainte nommée par le rang du champ");
        Verif.contient(sql, "  CONSTRAINT \"ck$7\" CHECK (pg_catalog.char_length(\"pw\") BETWEEN 1 AND 255)", "Secret borné");
        Verif.contient(sql, "  CONSTRAINT \"ck$3\" CHECK (pg_catalog.char_length(\"title\") BETWEEN 1 AND 9),", "Text borné");
    }

    public void testAucunTexteDuSourceDansLeSql() {
        // Les commentaires du source et le nom du fichier ne passent jamais dans le SQL.
        String source = "// COMMENTAIRE_TEMOIN '; DROP TABLE x; --\n" + table(" x: Int // AUTRE_TEMOIN */\n");
        Resultat r = langage.Compilateur.compilerTexte("FICHIER_TEMOIN'; --.lg", source);
        Verif.vrai(r.reussie(), "compile");
        Verif.vrai(!r.schemaSql().contains("TEMOIN"), "ni commentaire ni nom de fichier dans le SQL");
        verifierSql(r.schemaSql());
    }

    public void testSortieDeterministeEtEmpreinteDansLeRapport() {
        Resultat a = accepte(Outils.notes());
        Resultat b = accepte(Outils.notes());
        Verif.egal(a.schemaSql(), b.schemaSql(), "même source, même SQL");
        Verif.egal(a.rapport(), b.rapport(), "même source, même rapport");
        Verif.contient(a.rapport(), "Empreinte SHA-256 de `schema.sql` : `" + GenerateurRapport.sha256(a.schemaSql().getBytes(java.nio.charset.StandardCharsets.UTF_8)) + "`",
                "le rapport porte l'empreinte du schéma");
        Verif.contient(a.rapport(), "Empreinte SHA-256 du fichier source (ses octets, tels quels) : `"
                + GenerateurRapport.sha256(Outils.notes().getBytes(java.nio.charset.StandardCharsets.UTF_8)) + "`",
                "et celle du source");
    }
}
