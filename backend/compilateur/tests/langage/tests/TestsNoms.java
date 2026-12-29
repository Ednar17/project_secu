package langage.tests;

import static langage.tests.Outils.FERME;
import static langage.tests.Outils.USER;
import static langage.tests.Outils.accepte;
import static langage.tests.Outils.refuseSeul;
import static langage.tests.Outils.table;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import langage.Compilateur;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.generation.GenerateurSql;

/**
 * Les noms que le générateur invente et ceux qu'il refuse.
 */
public final class TestsNoms {

    private static final Pattern NOM_DERIVE = Pattern.compile("(?:CONSTRAINT|CREATE POLICY| AS) \"((?:[^\"]|\"\")*)\"");

    /** Les noms entre guillemets qui suivent CONSTRAINT, CREATE POLICY ou AS : ceux que le générateur invente. */
    private static List<String> nomsDerives(String sql) {
        List<String> noms = new ArrayList<>();
        Matcher m = NOM_DERIVE.matcher(sql);
        while (m.find()) {
            noms.add(m.group(1));
        }
        return noms;
    }

    // ------------------------------------------------------------------ noms dérivés

    public void testAucunNomDeTableNePeutHeurterUnNomDerive() {
        // Des tables qui portent exactement les noms que PostgreSQL ou l'ancien générateur auraient choisis.
        String[] pieges = {"Note_pkey", "Note_author_fkey", "Note_title_check", "read_1", "insert_1", "pk_1", "ck_3", "fk_2",
            "e_1", "p_1", "Note_id_seq", "pk1", "read1"};
        StringBuilder source = new StringBuilder(USER
                + "table Note {\n id: Id\n author: Ref<User>\n title: Text<1..9>\n lien: Ref<Note_pkey>\n"
                + " access read when author == me or lien.ok or exists Note_author_fkey(n == this, u == me)\n"
                + " access write when author == me\n access delete when never\n}\n");
        for (String piege : pieges) {
            source.append("table ").append(piege).append(" {\n id: Id\n n: Ref<Note>\n u: Ref<User>\n ok: Bool\n")
                    .append(FERME).append("}\n");
        }
        Resultat r = accepte(source.toString());
        String sql = Outils.sansLeBlocDuRole(r.schemaSql());
        Outils.verifierSql(r.schemaSql());

        // Tout nom inventé contient un « $ » ; aucun nom du source ne peut en contenir (le lexer le refuse).
        List<String> derives = nomsDerives(sql);
        Verif.vrai(derives.size() > 40, "des contraintes, des politiques et des alias ont été trouvés : " + derives.size());
        for (String nom : derives) {
            Verif.vrai(nom.contains("$"), "nom inventé sans « $ » : " + nom);
        }
        Set<String> tables = new HashSet<>();
        for (String ligne : sql.split("\n")) {
            if (ligne.startsWith("CREATE TABLE ")) {
                String nom = ligne.substring("CREATE TABLE \"public\".\"".length(), ligne.length() - 3);
                Verif.vrai(!nom.contains("$"), "nom de table avec « $ » : " + nom);
                Verif.vrai(tables.add(nom.toLowerCase(java.util.Locale.ROOT)), "table en double : " + nom);
            }
        }
        Verif.egal(2 + pieges.length, tables.size(), "toutes les tables sont créées");
        for (String piege : pieges) {
            Verif.contient(sql, "CREATE TABLE \"public\".\"" + piege + "\" (", "la table piège existe sous son nom");
        }

        // Les clés primaires (dont l'index vit dans le même espace de noms que les tables) : toutes différentes.
        Set<String> cles = new HashSet<>();
        Matcher m = Pattern.compile("CONSTRAINT \"(pk\\$[0-9]+)\" PRIMARY KEY").matcher(sql);
        while (m.find()) {
            Verif.vrai(cles.add(m.group(1)), "clé primaire en double : " + m.group(1));
        }
        Verif.egal(tables.size(), cles.size(), "une clé nommée par table");
        // Aucun nom laissé au choix de PostgreSQL : toute contrainte est nommée.
        for (String ligne : sql.split("\n")) {
            boolean contrainte = !ligne.startsWith("CREATE POLICY ")
                    && (ligne.contains("PRIMARY KEY") || ligne.contains(" CHECK (") || ligne.contains("FOREIGN KEY"));
            Verif.vrai(!contrainte || ligne.contains("CONSTRAINT \""), "contrainte sans nom : " + ligne);
            Verif.vrai(!ligne.contains(" UNIQUE"), "objet imprévu : " + ligne);
            // Les index des règles, dans le même espace de noms : nommés, tous différents, jamais au choix de la base.
            Verif.vrai(!ligne.contains("CREATE INDEX") || (ligne.matches("CREATE INDEX \"ix\\$[0-9]+\" ON .*") && cles.add(
                    ligne.split("\"")[1])), "index sans nom, ou en double : " + ligne);
        }
    }

    public void testUnDollarNePeutPasVenirDuSource() {
        for (String nom : new String[] {"pk$1", "read$1", "a$", "$a", "e$1"}) {
            Resultat r = Outils.compiler(USER + "table " + nom + " {\n id: Id\n" + FERME + "}\n");
            Verif.vrai(!r.reussie(), "table nommée " + nom + " acceptée");
            r = Outils.compiler(table(" " + nom + ": Bool\n"));
            Verif.vrai(!r.reussie(), "champ nommé " + nom + " accepté");
            r = Outils.compiler(table("") + "type " + nom + " = Int\n");
            Verif.vrai(!r.reussie(), "alias nommé " + nom + " accepté");
        }
    }

    public void testLesNomsDePolitiqueSontUniquesParTable() {
        String source = table(" owner: Ref<User>\n flag: Bool\n");
        for (int k = 0; k < 30; k++) {
            source += "extend T {\n access read when flag and owner == me\n access write when owner == me\n"
                    + " access delete when owner == me\n}\n";
        }
        String sql = accepte(source).schemaSql();
        Set<String> vus = new HashSet<>();
        int nb = 0;
        for (String ligne : sql.split("\n")) {
            if (ligne.startsWith("CREATE POLICY ")) {
                nb++;
                Verif.vrai(vus.add(ligne.substring(0, ligne.indexOf(" FOR "))), "politique en double : " + ligne.substring(0, 60));
            }
        }
        Verif.egal(4 + 31 * 4, nb, "quatre politiques par jeu de règles, aucune perdue");
        Verif.contient(sql, "CREATE POLICY \"read$31\" ON \"public\".\"T\" FOR SELECT", "numérotées dans l'ordre du source");
        Verif.contient(sql, "CREATE POLICY \"update$31\" ON \"public\".\"T\" FOR UPDATE", "write donne insert$N et update$N");
    }

    // ------------------------------------------------------------------ schéma

    /** Ce qui suit doit être un objet qualifié par son schéma. */
    private static final Pattern OBJET = Pattern.compile("(CREATE TABLE|ALTER TABLE|REFERENCES|FROM| ON(?! DELETE| SCHEMA)) (\\S+)");

    public void testLeControleDesNomsNExempteAucunFrom() {
        for (String ligne : new String[] {"SELECT 1 FROM \"app\";\n", "SELECT 1 FROM PUBLIC;\n", "DELETE FROM \"Note\";\n"}) {
            Matcher m = OBJET.matcher(ligne);
            Verif.vrai(m.find() && !m.group(2).startsWith("\"public\".\""), "vu comme objet sans schéma : " + ligne.trim());
        }
    }

    public void testToutObjetEstQualifieParSonSchema() {
        String moderation = Outils.lire(Outils.exemples().resolve("moderation.lg")).replace("\r\n", "\n");
        String chemins = USER + "table A {\n id: Id\n b: Ref<B>\n access read when b.c.ok and b.u == me\n"
                + " access write when exists B(id == b, u == me)\n access delete when never\n}\n"
                + "table B {\n id: Id\n c: Ref<C>\n u: Ref<User>\n" + FERME + "}\ntable C {\n id: Id\n ok: Bool\n" + FERME + "}\n";
        for (String source : new String[] {Outils.notes(), moderation, chemins, Outils.regle("owner == me")}) {
            String sql = Outils.sansLeBlocDuRole(accepte(source).schemaSql()).replaceAll("(?m)--.*$", "");
            int tables = 0;
            Matcher m = OBJET.matcher(sql);
            while (m.find()) {
                tables++;
                Verif.vrai(m.group(2).startsWith("\"public\".\""), "objet sans schéma après " + m.group(1).trim() + " : " + m.group(2));
            }
            Verif.vrai(tables > 10, "des tables ont été trouvées");
            Verif.vrai(!sql.replace("pg_catalog.", "").contains("pg_") && !sql.contains("search_path"),
                    "rien ne vise le catalogue ni le chemin de recherche");
            Verif.contient(sql, "GRANT USAGE ON SCHEMA \"public\" TO \"app\";", "le rôle peut entrer dans le schéma");
        }
    }

    public void testEnTeteDitCommentInstaller() {
        String sql = accepte(Outils.notes()).schemaSql();
        String enTete = sql.substring(0, sql.indexOf("BEGIN;"));
        Verif.contient(enTete, "--     psql -v ON_ERROR_STOP=1 -f schema.sql\n", "la commande d'installation exacte");
        Verif.contient(enTete, "PostgreSQL 13 ou plus", "la version minimale");
        Verif.contient(enTete, "Sans cette variable, chaque comparaison avec `me` répond non.", "la phrase exacte sur `me`");
        Verif.vrai(!enTete.contains("toute règle qui utilise"), "la phrase fausse a disparu");
        Verif.contient(sql, "\nBEGIN;\n\n" + GenerateurSql.CHEMIN_DE_RECHERCHE + "\n\n" + Outils.BLOC_DU_ROLE + "GRANT USAGE", "le bloc du rôle, tel quel");
    }

    // ------------------------------------------------------------------ noms refusés

    public void testLesNomsDuCatalogueSontRefuses() {
        for (String nom : new String[] {"pg_class", "pg_authid", "PG_CLASS", "Pg_Roles", "pG_x", "pg_", "pg_catalog", "pg_temp_1"}) {
            refuseSeul(USER + "table " + nom + " {\n id: Id\n" + FERME + "}\n", Codes.NOM_REFUSE_PAR_POSTGRESQL, 7);
            refuseSeul(table("") + "type " + nom + " = Int\n", Codes.NOM_REFUSE_PAR_POSTGRESQL, 13);
            refuseSeul(table(" x: " + nom + "\n") + "type " + nom + " = Int\n", Codes.NOM_REFUSE_PAR_POSTGRESQL, 14);
        }
        // Ce qui ne commence pas par pg_ reste permis ; un champ aussi (une colonne ne vise pas le catalogue).
        accepte(USER + "table pgx {\n id: Id\n" + FERME + "}\ntable apg_x {\n id: Id\n" + FERME + "}\ntable pg {\n id: Id\n" + FERME + "}\n");
        Resultat r = accepte(table(" pg_x: Int\n"));
        Verif.contient(r.schemaSql(), "  \"pg_x\" bigint NOT NULL,", "champ en pg_ : une colonne ordinaire, entre guillemets");
    }

    public void testLesMotsCleEnMajusculesNeSontPasDesNoms() {
        // `Never`, `Me`, `Always`, `True` passaient comme noms de champs : une règle `when Never` se lisait
        // comme `when never` et voulait dire autre chose.
        for (String nom : new String[] {"Never", "Always", "Me", "True", "False", "This", "Not", "And", "Or", "Exists", "When",
            "Access", "Table", "Type", "Extend", "Connected", "NEVER", "mE", "Personal", "Read", "Write", "Delete"}) {
            refuseSeul(table(" " + nom + ": Bool\n"), Codes.NOM_EN_DOUBLE, 9);
            refuseSeul(USER + "table " + nom + " {\n id: Id\n" + FERME + "}\n", Codes.NOM_EN_DOUBLE, 7);
            refuseSeul(table("") + "type " + nom + " = Int\n", Codes.NOM_EN_DOUBLE, 13);
        }
        // Le piège complet : sans ce refus, cette règle compilait et ouvrait selon un champ, pas « jamais ».
        Resultat r = Outils.compiler(table(" Never: Bool\n").replace("access read when never", "access read when Never"));
        Verif.vrai(!r.reussie(), "`when Never` sur un champ nommé Never : refusé");
        Verif.contient(r.erreurs().get(0).message(), "`never`", "le message montre le mot réservé auquel le nom ressemble");
        // Un nom qui contient un mot réservé, sans lui ressembler, reste permis.
        accepte(table(" Nevermore: Bool\n me_too: Bool\n Tables: Int\n"));
        Verif.vrai(Compilateur.compilerTexte("x.lg", table(" typed: Bool\n")).reussie(), "typed n'est pas type");
    }

    // ------------------------------------------------------------------ un nom dans un littéral

    /** Le nom passe tel quel, ou la fonction lève. */
    private static boolean admis(String nom) {
        try {
            Verif.egal(nom, langage.generation.Sql.litteralDeNom(nom), "un nom admis est rendu tel quel");
            return true;
        } catch (IllegalArgumentException refus) {
            return false;
        }
    }

    /**
     * Sql.litteralDeNom est la seconde barrière des noms écrits DANS un littéral SQL : le lexer refuse déjà ces noms-là, aucun
     * source ne les y amène. Elle est donc essayée seule, sur chaque caractère, à la première place et à la suivante.
     */
    public void testUnNomDansUnLitteralNeGardeQueLesIdentifiantsDuLangage() {
        String lettres = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz_";
        List<String> ecarts = new ArrayList<>();
        for (int c = 0; c <= Character.MAX_VALUE; c++) {
            boolean lettre = lettres.indexOf(c) >= 0;
            boolean chiffre = "0123456789".indexOf(c) >= 0;
            if (admis(String.valueOf((char) c)) != lettre || admis("a" + (char) c) != (lettre || chiffre)
                    || admis("a" + (char) c + "b") != (lettre || chiffre)) {
                ecarts.add(String.format("U+%04X", c));
            }
        }
        Verif.egal(List.of(), ecarts, "chaque caractère, à chaque place");
        for (String hostile : new String[] {"a'b", "a''b", "a\"b", "a\\b", "a;b", "a--", "a/*b", "a b", "a\nb", "a\0b", "1a", "a.b", "a$b",
            "note'); DROP TABLE \"User\"; --", "\u00e9t\u00e9", "a\u2019b", "a\ud83d\ude00"}) {
            Verif.vrai(!admis(hostile), "refusé : " + hostile);
        }
        Verif.vrai(!admis(null) && !admis(""), "ni rien, ni un nom vide");
        Verif.vrai(admis("a".repeat(63)) && !admis("a".repeat(64)), "63 caractères au plus, la limite de PostgreSQL");
    }
}
