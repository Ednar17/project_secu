package langage.tests;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import langage.Compilateur;
import langage.Main;
import langage.Resultat;
import langage.generation.GenerateurRapport;
import langage.generation.GenerateurWasm;

/**
 * Le manifeste : `manifeste.txt`, écrit à côté de `module.wasm`, dit à l'hôte ce qu'il doit trouver dans le
 * module. Ces tests le relisent contre le module relu par le lecteur maison (LecteurWasm, qui ne reprend rien du
 * générateur) : ses imports, ses exports et leur type, sa mémoire, ses routes, ses empreintes ; puis son écriture
 * par la ligne de commande. Ce que l'hôte en fait est essayé par hote\EssaisHote.java, pas ici.
 */
public final class TestsManifeste {

    /** Un manifeste découpé : ses lignes, chacune en champs (séparés par une tabulation). */
    private static List<String[]> lignes(String manifeste) {
        Verif.vrai(manifeste.endsWith("\n"), "le manifeste finit par une fin de ligne");
        Verif.vrai(!manifeste.contains("\r"), "aucun CR : des fins de ligne LF seulement");
        List<String[]> lignes = new ArrayList<>();
        for (String ligne : manifeste.substring(0, manifeste.length() - 1).split("\n", -1)) {
            for (int k = 0; k < ligne.length(); k++) {
                char c = ligne.charAt(k);
                Verif.vrai(c == '\t' || (c >= 0x20 && c <= 0x7E), "ASCII imprimable seulement : " + ligne);
            }
            lignes.add(ligne.split("\t", -1));
        }
        return lignes;
    }

    /** « i32,i64 » ou « - », depuis les genres que relit LecteurWasm. */
    private static String genres(List<String> genres) {
        return genres.isEmpty() ? "-" : String.join(",", genres);
    }

    /** Les genres WebAssembly d'un type du manifeste : `Int` un i64, `Bool` un i32, `Text` deux i32. */
    private static List<String> genresDuType(String type) {
        if (type.equals("Int") || type.matches("Int<-?[0-9]+\\.\\.-?[0-9]+>")) {
            return List.of("i64");
        }
        if (type.equals("Bool")) {
            return List.of("i32");
        }
        if (type.equals("Text") || type.matches("Text<[0-9]+\\.\\.[0-9]+>")) {
            return List.of("i32", "i32");
        }
        // les lignes d'une table, (début des blocs, nombre).
        if (type.matches("List<[A-Za-z_][A-Za-z0-9_]*>")) {
            return List.of("i32", "i32");
        }
        // une clé, un uuid en deux i64 (ses 64 premiers bits, puis les 64 derniers).
        if (type.matches("Ref<[A-Za-z_][A-Za-z0-9_]*>")) {
            return List.of("i64", "i64");
        }
        throw new AssertionError("type inconnu dans le manifeste : " + type);
    }

    /**
     * Le manifeste dit exactement ce que le module contient : en-tête, empreintes, mémoire, imports, exports (dans
     * l'ordre de la section 7, chacun avec le type de sa fonction), routes (une par export de route, dans le même
     * ordre, et des types de paramètres et de résultat qui donnent le type de la fonction), puis `fin`.
     */
    static void accord(String quoi, Resultat r, String source) {
        List<String[]> l = lignes(r.manifeste());
        LecteurWasm m = LecteurWasm.lire(r.moduleWasm());
        int k = 0;
        // le format 2 si et seulement si le manifeste porte la ligne `badge`.
        boolean avecBadge = false;
        for (String[] champs : l) {
            avecBadge |= champs[0].equals("badge");
        }
        Verif.egal(GenerateurWasm.MARQUEUR_MANIFESTE, String.join("\t", l.get(k++)), quoi + " : le marqueur, en première ligne");
        Verif.egal(avecBadge ? "format\t2" : "format\t1", String.join("\t", l.get(k++)), quoi + " : le format");
        Verif.egal("compilateur\t" + Compilateur.VERSION, String.join("\t", l.get(k++)), quoi + " : la version");
        Verif.egal("empreinte\tsource\t" + GenerateurRapport.sha256(source.getBytes(StandardCharsets.UTF_8)),
                String.join("\t", l.get(k++)), quoi + " : l'empreinte du source");
        Verif.egal("empreinte\tmodule.wasm\t" + GenerateurRapport.sha256(r.moduleWasm()), String.join("\t", l.get(k++)),
                quoi + " : l'empreinte du module");
        Verif.egal("empreinte\tschema.sql\t" + (r.schemaSql() == null ? "aucun"
                : GenerateurRapport.sha256(r.schemaSql().getBytes(StandardCharsets.UTF_8))), String.join("\t", l.get(k++)),
                quoi + " : l'empreinte du schéma");
        // La mémoire : celle de la section 5, minimum et maximum.
        String memoire = m.memoires.isEmpty() ? "memoire\taucune"
                : "memoire\t" + m.memoires.get(0).min() + "\t" + m.memoires.get(0).max();
        Verif.vrai(m.memoires.size() <= 1, quoi + " : au plus une mémoire");
        Verif.egal(memoire, String.join("\t", l.get(k++)), quoi + " : la mémoire");
        // Les imports, dans l'ordre de la section 2.
        for (LecteurWasm.Import i : m.imports) {
            Verif.egal(0, i.genre(), quoi + " : un import de fonction");
            LecteurWasm.TypeDeFonction t = m.types.get((int) i.type());
            Verif.egal("import\t" + i.module() + "\t" + i.nom() + "\tfonction\t" + genres(t.parametres()) + "\t"
                    + genres(t.resultats()), String.join("\t", l.get(k++)), quoi + " : un import");
        }
        // Les exports, dans l'ordre de la section 7, avec le type de leur fonction.
        List<String> routes = new ArrayList<>();
        List<String> servies = new ArrayList<>();
        for (LecteurWasm.Export e : m.exports) {
            if (e.genre() == 0) {
                LecteurWasm.TypeDeFonction t = m.typeDeLaFonction(e.index());
                Verif.egal("export\t" + e.nom() + "\tfonction\t" + genres(t.parametres()) + "\t" + genres(t.resultats()),
                        String.join("\t", l.get(k++)), quoi + " : un export de fonction");
                if (e.nom().startsWith(GenerateurWasm.PREFIXE_HTTP)) {
                    // --http (une page) : l'export d'une route déjà nommée, sans ligne `route` à lui.
                    String route = e.nom().substring(GenerateurWasm.PREFIXE_HTTP.length());
                    Verif.vrai(routes.contains(route), quoi + " : l'export HTTP d'une route : " + e.nom());
                    Verif.egal(List.of("i32", "i32"), t.parametres(), quoi + " : " + e.nom());
                    Verif.egal(List.of("i32", "i32"), t.resultats(), quoi + " : " + e.nom());
                    servies.add(route);
                } else if (!e.nom().equals(GenerateurWasm.FONCTION_DE_RESERVATION)) {
                    routes.add(e.nom());
                }
            } else {
                Verif.egal(2, e.genre(), quoi + " : sinon, la mémoire");
                Verif.egal("export\t" + e.nom() + "\tmemoire", String.join("\t", l.get(k++)), quoi + " : l'export de la mémoire");
            }
        }
        // Une ligne par route, dans l'ordre de ses exports ; ses types donnent le type de la fonction exportée ; son dernier
        // champ dit si elle est `connected`, le même mot que sa ligne `lecture` si elle lit.
        List<String> routesQuiLisent = new ArrayList<>();
        List<String> routesQuiEcrivent = new ArrayList<>();
        java.util.Map<String, String> connectees = new java.util.HashMap<>();
        for (String route : routes) {
            String[] champs = l.get(k++);
            if (champs.length == 5 && champs[3].startsWith("List<")) {
                routesQuiLisent.add(route);
            }
            // une route POST ou DELETE écrit ; son export est sa porte JSON, (début, longueur) du corps -> la clé de la ligne
            // écrite, et elle est toujours `connected` (S015).
            if (route.startsWith("POST /") || route.startsWith("DELETE /")) {
                routesQuiEcrivent.add(route);
                Verif.egal(5, champs.length, quoi + " : une ligne de route a cinq champs");
                Verif.egal("route", champs[0], quoi + " : une ligne de route");
                Verif.egal(route, champs[1], quoi + " : les routes, dans l'ordre de leurs exports");
                Verif.vrai(champs[3].matches("Ref<[A-Za-z_][A-Za-z0-9_]*>"), quoi + " : " + route + " rend une clé");
                Verif.egal("connecte", champs[4], quoi + " : une route qui écrit est `connected` (S015)");
                LecteurWasm.TypeDeFonction porte = null;
                for (LecteurWasm.Export e : m.exports) {
                    if (e.nom().equals(route)) {
                        porte = m.typeDeLaFonction(e.index());
                    }
                }
                Verif.egal(List.of("i32", "i32"), porte.parametres(), quoi + " : la porte JSON de " + route
                        + " reçoit la zone du corps");
                Verif.egal(List.of("i64", "i64"), porte.resultats(), quoi + " : et rend la clé écrite");
                connectees.put(route, champs[4]);
                continue;
            }
            Verif.egal(5, champs.length, quoi + " : une ligne de route a cinq champs");
            Verif.egal("route", champs[0], quoi + " : une ligne de route");
            Verif.egal(route, champs[1], quoi + " : les routes, dans l'ordre de leurs exports");
            Verif.vrai(champs[4].equals("connecte") || champs[4].equals("anonyme"), quoi + " : la route " + route
                    + " dit connecte ou anonyme : " + champs[4]);
            connectees.put(route, champs[4]);
            List<String> parametres = new ArrayList<>();
            if (!champs[2].equals("-")) {
                for (String p : champs[2].split(",", -1)) {
                    String[] nomEtType = p.split(":", -1);
                    Verif.egal(2, nomEtType.length, quoi + " : un paramètre s'écrit nom:Type");
                    Verif.vrai(nomEtType[0].matches("[A-Za-z_][A-Za-z0-9_]*"), quoi + " : un nom de paramètre");
                    parametres.addAll(genresDuType(nomEtType[1]));
                }
            }
            LecteurWasm.TypeDeFonction t = null;
            for (LecteurWasm.Export e : m.exports) {
                if (e.nom().equals(route)) {
                    t = m.typeDeLaFonction(e.index());
                }
            }
            Verif.egal(t.parametres(), parametres, quoi + " : les paramètres de " + route + " donnent le type de sa fonction");
            Verif.egal(t.resultats(), genresDuType(champs[3]), quoi + " : son résultat aussi");
        }
        // une ligne `requete` par import de lecture, dans l'ordre des imports ; une ligne `lecture` par route qui lit, dans
        // l'ordre des routes ; puis le rôle. Rien de tout cela sans lecture.
        int lectures = 0;
        List<String> pages = new ArrayList<>();
        java.util.Map<String, String> selections = new java.util.HashMap<>();
        java.util.Map<String, String> tablesDesRoutes = new java.util.HashMap<>();
        java.util.Map<String, LecteurWasm.TypeDeFonction> ecrituresImportees = new java.util.LinkedHashMap<>();
        for (LecteurWasm.Import i : m.imports) {
            if (i.nom().equals(GenerateurWasm.FONCTION_DE_REFUS)) {
                continue;
            }
            // les imports d'une page, `T.page`, en dernier ; leur ligne est `page`.
            if (i.nom().endsWith(".page")) {
                LecteurWasm.TypeDeFonction t = m.types.get((int) i.type());
                Verif.egal(List.of("i32", "i32", "i32", "i64", "i64"), t.parametres(), quoi + " : " + i.nom());
                Verif.egal(List.of("i32", "i32"), t.resultats(), quoi + " : " + i.nom());
                pages.add(i.nom());
                continue;
            }
            Verif.vrai(pages.isEmpty(), quoi + " : les pages en dernier, dans les imports");
            // les imports d'écriture, `T.create` et `T.delete`, après les lectures ; leur ligne est `ecriture`.
            if (i.nom().endsWith(".create") || i.nom().endsWith(".delete")) {
                Verif.egal("hote", i.module(), quoi + " : une écriture s'importe de l'hôte");
                ecrituresImportees.put(i.nom(), m.types.get((int) i.type()));
                continue;
            }
            Verif.vrai(ecrituresImportees.isEmpty(), quoi + " : les lectures avant les écritures, dans les imports");
            lectures++;
            String[] champs = l.get(k++);
            Verif.egal(7, champs.length, quoi + " : une ligne `requete` a sept champs");
            Verif.egal("requete", champs[0], quoi + " : une requête par import de lecture");
            Verif.egal(i.nom(), champs[1], quoi + " : dans l'ordre des imports");
            Verif.egal(champs[2] + ".all", i.nom(), quoi + " : l'import d'une lecture porte le nom de sa table");
            Verif.vrai(champs[6].startsWith("SELECT ") && champs[6].endsWith(" FROM \"public\".\"" + champs[2] + "\" ORDER BY \"id\""),
                    quoi + " : le texte de la requête : " + champs[6]);
            selections.put(champs[2], champs[6]);
        }
        for (String route : routesQuiLisent) {
            String[] champs = l.get(k++);
            Verif.egal(4, champs.length, quoi + " : une ligne `lecture` a quatre champs");
            Verif.egal("lecture", champs[0], quoi + " : une lecture par route qui lit");
            Verif.egal(route, champs[1], quoi + " : dans l'ordre des routes");
            Verif.vrai(champs[3].equals("connecte") || champs[3].equals("anonyme"), quoi + " : connecte ou anonyme");
            Verif.egal(connectees.get(route), champs[3], quoi + " : la ligne lecture de " + route + " dit la même chose"
                    + " que sa ligne route");
            tablesDesRoutes.put(route, champs[2].substring(0, champs[2].lastIndexOf('.')));
        }
        Verif.egal(lectures > 0, !routesQuiLisent.isEmpty(), quoi + " : un import de lecture si et seulement si une route lit");
        // une ligne `page` par import de page, dans leur ordre : les deux requêtes sont celle de la table, la seconde après une
        // clé, une ligne de plus que la page. Seules les routes connectées de ces tables sont servies.
        for (String page : pages) {
            String[] champs = l.get(k++);
            Verif.egal(8, champs.length, quoi + " : une ligne `page` a huit champs");
            Verif.egal("page\t" + page + "\t" + page.substring(0, page.lastIndexOf('.')), champs[0] + "\t" + champs[1] + "\t"
                    + champs[2], quoi + " : une page par import");
            String ordre = " ORDER BY \"id\"";
            String tout = selections.get(champs[2]);
            if (champs[7].equals("-")) {
                Verif.egal(tout + " LIMIT 21", champs[5], quoi + " : la première page");
                Verif.egal(tout.substring(0, tout.length() - ordre.length()) + " WHERE \"id\" > ?" + ordre + " LIMIT 21", champs[6],
                        quoi + " : une page suivante");
            } else {
                // les mêmes colonnes ; un bras, et une clé liée, par cas ; les deux textes ne diffèrent que par elle.
                int bras = champs[7].split(";").length;
                String colonnes = tout.substring("SELECT ".length(), tout.indexOf(" FROM "));
                Verif.vrai(champs[5].startsWith("SELECT DISTINCT ON (\"id\") " + colonnes + " FROM ((SELECT ") && champs[5].endsWith(
                        ")) AS \"p$1\"" + ordre + " LIMIT 21"), quoi + " : la première page : " + champs[5]);
                Verif.egal(bras - 1, Outils.compter(champs[5], " UNION ALL ("), quoi + " : un bras par cas");
                Verif.egal(bras, Outils.compter(champs[5], "?"), quoi + " : une clé liée par bras");
                Verif.egal(champs[5].replace(" >= ", " > "), champs[6], quoi + " : une page suivante");
            }
            Verif.vrai(tablesDesRoutes.entrySet().stream().anyMatch(e -> e.getValue().equals(champs[2]) && servies.contains(
                    e.getKey())), quoi + " : une route servie lit " + champs[2]);
        }
        for (String route : servies) {
            Verif.vrai(!routesQuiLisent.contains(route) || pages.contains(tablesDesRoutes.get(route) + ".page"), quoi
                    + " : une lecture servie a sa page : " + route);
            // sans compte, la première page n'a aucune condition : la règle ne cache rien.
            Verif.vrai(!routesQuiLisent.contains(route) || connectees.get(route).equals("connecte") || r.manifeste().lines().anyMatch(x ->
                    x.startsWith("page\t" + tablesDesRoutes.get(route) + ".page\t") && !x.split("\t")[5].contains(" WHERE ")),
                    quoi + " : une lecture sans compte est celle d'une table publique : " + route);
        }
        // une ligne `ecriture` par route qui écrit, dans l'ordre des routes : son import (`T.create` pour un POST, `T.delete`
        // pour un DELETE), ses colonnes, dont les types donnent le type de l'import, celles que l'hôte lie à l'utilisateur, le
        // plafond du corps, la requête préparée.
        java.util.Set<String> importsEmployes = new java.util.HashSet<>();
        for (String route : routesQuiEcrivent) {
            String[] champs = l.get(k++);
            Verif.egal(7, champs.length, quoi + " : une ligne `ecriture` a sept champs");
            Verif.egal("ecriture", champs[0], quoi + " : une écriture par route qui écrit");
            Verif.egal(route, champs[1], quoi + " : dans l'ordre des routes");
            boolean creation = route.startsWith("POST /");
            Verif.vrai(champs[2].endsWith(creation ? ".create" : ".delete"), quoi + " : " + route + " importe "
                    + champs[2]);
            String table = champs[2].substring(0, champs[2].lastIndexOf('.'));
            LecteurWasm.TypeDeFonction t = ecrituresImportees.get(champs[2]);
            Verif.vrai(t != null && importsEmployes.add(champs[2]), quoi + " : l'import " + champs[2] + " existe, pour "
                    + "une seule route");
            // Les colonnes de la requête, dans son ordre : la clé d'abord ; pour une création, les colonnes du module
            // (elles donnent les paramètres de l'import), puis celles que l'hôte lie à l'utilisateur, `Ref<User>`.
            Verif.vrai(champs[4].equals("-") || (creation && champs[4].matches("[A-Za-z_][A-Za-z0-9_]*(,[A-Za-z_]"
                    + "[A-Za-z0-9_]*)*")), quoi + " : les colonnes liées à l'utilisateur, ou `-` : " + champs[4]);
            List<String> moi = champs[4].equals("-") ? List.of() : List.of(champs[4].split(",", -1));
            String[] colonnes = champs[3].split(",", -1);
            Verif.vrai(colonnes[0].endsWith(":Id"), quoi + " : la clé, en tête des colonnes : " + colonnes[0]);
            Verif.vrai(creation || colonnes.length == 1, quoi + " : une suppression n'a que la clé : " + champs[3]);
            List<String> genres = new ArrayList<>();
            for (int c = 0; c < colonnes.length; c++) {
                String[] nomEtType = colonnes[c].split(":", -1);
                Verif.egal(2, nomEtType.length, quoi + " : une colonne s'écrit nom:Type");
                Verif.vrai(c == 0 || !nomEtType[1].equals("Id"), quoi + " : une seule clé, en tête");
                int deMoi = c - (colonnes.length - moi.size());
                if (deMoi >= 0) {
                    Verif.egal(moi.get(deMoi) + ":Ref<User>", colonnes[c], quoi + " : les colonnes de `me`, en dernier");
                } else if (c > 0 || !creation) {
                    genres.addAll(genresDuType(nomEtType[1].equals("Id") ? "Ref<" + table + ">" : nomEtType[1]));
                }
            }
            Verif.egal(genres, t.parametres(), quoi + " : les colonnes de " + champs[2] + " donnent ses paramètres");
            Verif.egal(List.of("i64", "i64"), t.resultats(), quoi + " : " + champs[2] + " rend la clé écrite");
            Verif.vrai(champs[5].matches("[1-9][0-9]*"), quoi + " : le plafond du corps, en octets : " + champs[5]);
            // Le texte de la requête, refait depuis les colonnes, comme l'hôte le refait.
            List<String> noms = new ArrayList<>();
            for (String c : colonnes) {
                noms.add("\"" + c.substring(0, c.indexOf(':')) + "\"");
            }
            Verif.egal(creation ? "INSERT INTO \"public\".\"" + table + "\" (" + String.join(", ", noms) + ") VALUES ("
                    + String.join(", ", java.util.Collections.nCopies(noms.size(), "?")) + ")"
                    : "DELETE FROM ONLY \"public\".\"" + table + "\" WHERE " + noms.get(0) + " = ?", champs[6], quoi
                    + " : le texte de la requête");
        }
        Verif.egal(ecrituresImportees.keySet(), importsEmployes, quoi + " : chaque import d'écriture a sa ligne");
        if (avecBadge) {
            // la table, la clé, l'identifiant, le secret, ses bornes, quatre nombres, le rôle du badge.
            String[] champs = l.get(k++);
            Verif.egal(11, champs.length, quoi + " : une ligne `badge` a onze champs");
            Verif.egal("badge", champs[0], quoi + " : la ligne `badge`, après les écritures");
            Verif.egal("User", champs[1], quoi + " : le badge connecte des lignes de User");
            Verif.vrai(champs[5].matches("Text<[1-9][0-9]*\\.\\.[1-9][0-9]*>"), quoi + " : les bornes du mot de passe");
            for (int c = 6; c <= 9; c++) {
                Verif.vrai(champs[c].matches("[1-9][0-9]*"), quoi + " : un nombre de la ligne `badge` : " + champs[c]);
            }
            Verif.vrai(champs[10].endsWith("_badge"), quoi + " : le rôle du badge");
        }
        if (lectures > 0 || !routesQuiEcrivent.isEmpty() || avecBadge) {
            String[] champs = l.get(k++);
            Verif.vrai(champs.length == 2 && champs[0].equals("role"), quoi + " : le rôle, après les lectures et les "
                    + "écritures");
        }
        Verif.egal("fin", String.join("\t", l.get(k++)), quoi + " : la dernière ligne");
        Verif.egal(l.size(), k, quoi + " : rien après `fin`");
    }

    public void testLeManifesteDitCeQueLeModuleContient() {
        for (String nom : TestsWasm.SOURCES_DU_BANC) {
            Path fichier = Outils.exemples().resolve("wasm").resolve(nom);
            Resultat r = Compilateur.compilerFichier(fichier.toString());
            Verif.vrai(r.reussie() && r.manifeste() != null, nom + " : le manifeste est produit avec le module");
            accord(nom, r, Outils.lire(fichier));
        }
        for (String source : TestsWasm.SOURCES_VARIEES) {
            accord(source, TestsRoutes.accepteRoute(source), source);
        }
    }

    /**
     * Les types d'une route s'écrivent résolus, sans alias, bornes négatives comprises ; un paramètre de chaque genre ;
     * l'ordre des paramètres est celui du source.
     */
    public void testLesTypesDuManifesteSontResolus() {
        String source = "type Petit = Int<-9..9>\ntype Nom = Text<1..50>\n"
                + "route GET /t (n: Int, p: Petit, a: Nom, b: Bool) -> Text<0..50> { return a }\n"
                + "route GET /s -> Bool { return 1 == 2 }\n";
        Resultat r = TestsRoutes.accepteRoute(source);
        Verif.contient(r.manifeste(), "\nroute\tGET /t\tn:Int,p:Int<-9..9>,a:Text<1..50>,b:Bool\tText<0..50>\tanonyme\n",
                "les types résolus, dans l'ordre du source");
        Verif.contient(r.manifeste(), "\nroute\tGET /s\t-\tBool\tanonyme\n", "une route sans paramètre");
        Verif.vrai(!r.manifeste().contains("Petit") && !r.manifeste().contains("Nom"), "aucun alias");
        Verif.contient(r.manifeste(), "\nexport\tGET /t\tfonction\ti64,i64,i32,i32,i32\ti32,i32\n", "le type de sa fonction");
        Verif.contient(r.manifeste(), "\nexport\treserver\tfonction\ti32\ti32\nexport\tmemoire\tmemoire\n",
                "la réservation et la mémoire, après les routes");
        accord("deux routes", r, source);
    }

    /** Une table et une route : l'empreinte du schéma ; une table seule : aucun module, aucun manifeste. */
    public void testLeManifesteSuitLeSchema() {
        String source = Outils.USER + TestsRoutes.SUIVANT;
        Resultat r = Compilateur.compilerTexte("a.lg", source);
        Verif.vrai(r.reussie() && r.schemaSql() != null && r.manifeste() != null, "le schéma et le manifeste : " + r.erreurs());
        accord("table et route", r, source);
        Verif.contient(r.manifeste(), "\nempreinte\tschema.sql\t"
                + GenerateurRapport.sha256(r.schemaSql().getBytes(StandardCharsets.UTF_8)) + "\n", "l'empreinte du schéma");
        Resultat seul = Outils.accepte(Outils.USER);
        Verif.vrai(seul.moduleWasm() == null && seul.manifeste() == null, "sans route, ni module ni manifeste");
        Verif.vrai(!seul.rapport().contains("manifeste.txt"), "et le rapport n'en parle pas");
    }

    private static String routesLourdes(int k) {
        StringBuilder sb = new StringBuilder("type T = Int<-999999999999999999..999999999999999999>\n");
        for (int n = 0; n < k; n++) {
            sb.append("route GET /r").append(n).append(" (");
            for (int i = 0; i < 100; i++) {
                sb.append(i == 0 ? "" : ",").append('p').append(i).append(":T");
            }
            sb.append(") -> Int { return p99 }\n");
        }
        return sb.toString();
    }

    public void testUnManifesteAuDelaDuPlafondDeLHoteEstRefuse() {
        Verif.egal(1024L * 1024, langage.Limites.OCTETS_DU_MANIFESTE, "le plafond : 1 Mio, celui de l'hôte");
        Resultat r = Compilateur.compilerTexte("lourd.lg", routesLourdes(200));
        Verif.egal(List.of("B006@1"), Outils.codes(r), "200 routes : B006");
        Verif.vrai(r.manifeste() == null && r.moduleWasm() == null && r.rapport() == null, "rien n'est produit");
        Verif.contient(r.erreurs().get(0).message(), "Ce source ferait un manifeste de 1069690 octets, plus que 1 Mio "
                + "(1048576 octets), le plafond de l'hôte", "le message donne la taille mesurée et le plafond");
        Resultat juste = Compilateur.compilerTexte("lourd.lg", routesLourdes(190));
        Verif.vrai(juste.reussie() && juste.manifeste() != null, "190 routes : accepté " + Outils.codes(juste));
        long octets = juste.manifeste().getBytes(StandardCharsets.UTF_8).length;
        Verif.vrai(octets <= langage.Limites.OCTETS_DU_MANIFESTE && octets > 1_000_000,
                "190 routes : un manifeste sous le plafond, mais proche (" + octets + " octets)");
    }

    /** Le manifeste ne dépend que du source : ni de son nom, ni d'une compilation à l'autre. */
    public void testLeManifesteNeDependQueDuSource() {
        String source = TestsRoutes.SUIVANT;
        Resultat a = Compilateur.compilerTexte("a.lg", source);
        Resultat b = Compilateur.compilerTexte("autre.lg", source);
        Verif.egal(a.manifeste(), b.manifeste(), "le même manifeste, quel que soit le nom du fichier");
        Verif.egal(a.manifeste(), Compilateur.compilerTexte("a.lg", source).manifeste(), "d'une compilation à l'autre");
        Verif.contient(a.rapport(), "- Empreinte SHA-256 de `manifeste.txt` : `"
                + GenerateurRapport.sha256(a.manifeste().getBytes(StandardCharsets.UTF_8)) + "`", "le rapport porte son empreinte");
        Verif.contient(a.rapport(), "`manifeste.txt` n'est pas signé", "et dit qu'il n'est pas signé");
    }

    // ------------------------------------------------------------------ la ligne de commande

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

    /** Un source nommé `manifeste.txt` est refusé avant tout travail : la suite pourrait le supprimer. */
    public void testUnSourceNePeutPasSAppelerManifeste() throws IOException {
        Path travail = Outils.dossierDeTravail("manifeste-nom");
        Path source = travail.resolve("manifeste.txt");
        Files.write(source, TestsRoutes.SUIVANT.getBytes(StandardCharsets.UTF_8));
        Verif.egal(1, lancer("compiler", source.toString(), "--sortie", travail.resolve("s").toString()), "code 1");
        Verif.contient(err, "porte le nom d'une sortie du compilateur (`manifeste.txt`)", "le refus est dit");
        Verif.egal(List.of("manifeste.txt"), Outils.fichiersDe(travail), "rien n'est écrit");
    }

    /**
     * Un manifeste qui n'est pas de nous (première ligne qui n'est pas exactement notre marqueur) n'est ni écrasé ni
     * supprimé ; le nôtre est remplacé ; une compilation refusée retire le nôtre, comme les autres sorties.
     */
    public void testUnManifesteQuiNestPasANousNestPasEcrase() throws IOException {
        Path travail = Outils.dossierDeTravail("manifeste-etranger");
        Path source = Outils.exemples().resolve("wasm").resolve("suivant.lg");
        Path sortie = travail.resolve("s");
        Files.createDirectories(sortie);
        String aLaMain = GenerateurWasm.MARQUEUR_MANIFESTE + " revu a la main\nnotes a garder\n";
        Files.write(sortie.resolve("manifeste.txt"), aLaMain.getBytes(StandardCharsets.UTF_8));
        Verif.egal(1, lancer("compiler", source.toString(), "--sortie", sortie.toString()), "code 1 : " + err);
        Verif.contient(err, "`manifeste.txt` existe déjà dans le dossier de sortie et n'a pas été produit", "le refus est dit");
        Verif.egal(aLaMain, Outils.lire(sortie.resolve("manifeste.txt")), "le manifeste étranger est intact");
        Verif.egal(List.of("manifeste.txt"), Outils.fichiersDe(sortie), "et rien n'est écrit à côté");

        Path nous = travail.resolve("nous");
        Verif.egal(0, lancer("compiler", source.toString(), "--sortie", nous.toString()), "code 0 : " + err);
        Files.write(nous.resolve("manifeste.txt"), (GenerateurWasm.MARQUEUR_MANIFESTE + "\nvieux\n").getBytes(StandardCharsets.UTF_8));
        Verif.egal(0, lancer("compiler", source.toString(), "--sortie", nous.toString()), "recompiler : code 0 : " + err);
        Verif.egal(Compilateur.compilerFichier(source.toString()).manifeste(), Outils.lire(nous.resolve("manifeste.txt")),
                "le nôtre est remplacé");
        Path faux = travail.resolve("faux.lg");
        Files.write(faux, "route GET /x -> Int { return y }\n".getBytes(StandardCharsets.UTF_8));
        Verif.egal(1, lancer("compiler", faux.toString(), "--sortie", nous.toString()), "code 1");
        Verif.egal(List.of(), Outils.fichiersDe(nous), "une compilation refusée retire aussi le manifeste");
    }
}
