package langage.tests;

import static langage.tests.Outils.codes;

import java.util.List;

import langage.Compilateur;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.generation.GenerateurSql;

/**
 * `route PATCH /x/:id connected (id: Ref<T>, ...) -> Ref<T> { return T.update(id) { champ: valeur, ... } }`. Côté
 * compilateur : le SQL (la date `changed`, exigée par la politique UPDATE elle-même), le manifeste, le module qui
 * ne voit jamais la clé, et les refus. Sur la base : EssaisUnissonBase ; en HTTP sans base : EssaisUnisson.
 */
public final class TestsModification {

    private static final String BASE = "type P = Text<15..200>\ntable User {\n id: Id\n email: Email personal\n"
            + " password: Secret<P>\n access read when id == me\n access write when id == me\n access delete when never\n}\n"
            + "badge {\n table: User\n login: email\n secret: password\n session: 12 h\n idle: 15 min\n attempts: 5 per minute\n}\n";
    private static final String TABLE = "table N {\n id: Id\n auteur: Ref<User>\n titre: Text<1..200>\n note: Int<0..10>\n"
            + " publique: Bool\n posee: Int now\n modifiee: Int changed\n access read when publique or auteur == me\n"
            + " access write when auteur == me\n access delete when auteur == me\n}\n";
    private static final String ROUTE = "route PATCH /n/:id connected (id: Ref<N>, t: Text<1..200>, k: Int<0..10>) -> Ref<N> {\n"
            + " return N.update(id) { titre: t, note: k }\n}\n";
    private static final String HEURE = "pg_catalog.floor(extract(epoch FROM pg_catalog.transaction_timestamp()))::bigint";

    private static Resultat compiler(String source) {
        return Compilateur.compilerTexte("modifier.lg", source, GenerateurSql.ROLE_APPLICATIF, true);
    }

    private static void refus(String source, String code, String quoi) {
        Resultat r = compiler(source);
        Verif.egal(List.of(code), codes(r).stream().filter(c -> !c.startsWith("S002")).map(c -> c.substring(0, c.indexOf('@')))
                .toList(), quoi + " : " + r.erreurs());
        Verif.vrai(r.moduleWasm() == null && r.schemaSql() == null, quoi + " : aucune sortie");
    }

    private static Resultat juste() {
        Resultat r = compiler(BASE + TABLE + ROUTE);
        Verif.vrai(r.erreurs().isEmpty() && r.reussie(), "compile : " + r.erreurs());
        return r;
    }

    /** La base elle-même exige l'heure de la modification : un UPDATE du rôle applicatif qui ne la pose pas est refusé. */
    public void testLaDateDeModificationEstExigeeParLaBase() {
        String sql = juste().schemaSql();
        Verif.contient(sql, "\"modifiee\" bigint DEFAULT 0 NOT NULL", "0 : jamais modifiée");
        List<String> politiques = sql.lines().filter(l -> l.startsWith("CREATE POLICY") && l.contains("\"public\".\"N\" FOR UPDATE"))
                .toList();
        Verif.egal(1, politiques.size(), "une politique UPDATE");
        String controle = politiques.get(0).substring(politiques.get(0).indexOf(" WITH CHECK "));
        Verif.contient(controle, ") AND \"modifiee\" = " + HEURE + ");", "l'heure de la transaction, dans WITH CHECK");
        Verif.egal(0L, sql.lines().filter(l -> l.startsWith("CREATE POLICY") && l.contains("FOR INSERT") && l.contains("modifiee"))
                .count(), "la création n'en dépend pas");
        for (String l : sql.lines().filter(x -> x.startsWith("GRANT ") && x.contains("\"N\"")).toList()) {
            Verif.egal(l.startsWith("GRANT SELECT") || l.startsWith("GRANT UPDATE"), l.contains("modifiee"), "les droits : " + l);
        }
        // La base ne laisse changer que ce que la route change : ni l'auteur, ni `publique`, dont un droit dépend ; rien sans route.
        Verif.contient(sql, "GRANT UPDATE (\"titre\", \"note\", \"modifiee\") ON \"public\".\"N\" TO ", "les colonnes de la route, et la date");
        Verif.vrai(!compiler(BASE + TABLE).schemaSql().contains("GRANT UPDATE (\"titre\""), "sans route qui modifie, aucun droit");
        Verif.contient(sql, "une date de modification est remplie a la creation par le role applicatif", "l'installation le contrôle");
        // `extend` ajoute une règle d'écriture, réunie par OU : chacune exige l'heure.
        String deux = compiler(BASE + TABLE.replace("publique: Bool", "publique: Bool\n ami: Ref<User>")
                + "extend N {\n access write when ami == me\n}\n").schemaSql();
        Verif.egal(2L, deux.lines().filter(l -> l.contains("\"public\".\"N\" FOR UPDATE") && l.contains("AND \"modifiee\" = " + HEURE
                + ");")).count(), "les deux politiques UPDATE");
    }

    public void testLeManifesteEtLeModule() {
        Resultat r = juste();
        String m = r.manifeste();
        Verif.contient(m, "\nroute\tPATCH /n/:id\tid:Ref<N>,t:Text<1..200>,k:Int<0..10>\t", "la route, sa clé comprise");
        Verif.contient(m, "\necriture\tPATCH /n/:id\tN.update\tid:Id,titre:Text<1..200>,note:Int<0..10>,modifiee:Int\tmodifiee\t",
                "l'écriture");
        Verif.contient(m, "\tUPDATE ONLY \"public\".\"N\" SET \"titre\" = ?, \"note\" = ?, \"modifiee\" = " + HEURE
                + " WHERE \"id\" = ?\n", "la requête");
        // Le module ne reçoit jamais la clé : ni sa porte, ni son import (un texte, deux i32 ; un entier, un i64).
        Verif.contient(m, "\nimport\thote\tN.update\tfonction\ti32,i32,i64\ti64,i64\n", "l'import, sans clé");
        Verif.contient(r.rapport(), "le module ne la voit pas", "le rapport le dit");
        Verif.contient(r.rapport(), "la modifie", "le rapport nomme la modification");
    }

    /** Ce qu'une modification ne change jamais : la clé, l'auteur, une date, une référence, un champ dont un droit dépend. */
    public void testCeQuiNeSeModifiePas() {
        String[][] cas = {
            {"posee: k", Codes.DATE_INVALIDE}, {"modifiee: k", Codes.DATE_INVALIDE}, {"auteur: me", Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {"publique: b", Codes.PAS_ENCORE_PRIS_EN_CHARGE}, {"id: id", Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {"auteur: u", Codes.PAS_ENCORE_PRIS_EN_CHARGE}, {"rien: k", Codes.CHAMP_INCONNU}, {"titre: k", Codes.TYPES_INCOMPATIBLES},
            {"note: grand", Codes.TYPES_INCOMPATIBLES}, {"note: absent", Codes.NOM_INCONNU}, {"note: k, note: k", Codes.CHAMP_EN_DOUBLE}};
        for (String[] c : cas) {
            refus(BASE + TABLE + "route PATCH /n/:id connected (id: Ref<N>, k: Int<0..10>, grand: Int, b: Bool, u: Ref<User>)"
                    + " -> Ref<N> {\n return N.update(id) { " + c[0] + " }\n}\n", c[1], c[0]);
        }
        refus(BASE + TABLE.replace("posee:", "ami: Ref<User>\n posee:") + "route PATCH /n/:id connected (id: Ref<N>, u: Ref<User>)"
                + " -> Ref<N> {\n return N.update(id) { ami: u }\n}\n", Codes.PAS_ENCORE_PRIS_EN_CHARGE, "ami: u");
        // Un droit d'une AUTRE table qui dépend du champ, par un chemin ou par `exists`.
        String ouverte = TABLE.replace("posee:", "ouverte: Bool\n posee:");
        String route = ROUTE.replace("k: Int<0..10>", "k: Bool").replace("note: k", "ouverte: k");
        Verif.vrai(compiler(BASE + ouverte + route).erreurs().isEmpty(), "aucun droit n'en dépend : " + compiler(BASE + ouverte
                + route).erreurs());
        for (String regle : new String[] {"n.ouverte", "exists N(ouverte == vrai, id == n)"}) {
            Resultat r = compiler(BASE + ouverte + "table M {\n id: Id\n n: Ref<N>\n vrai: Bool\n access read when " + regle
                    + "\n access write when never\n access delete when never\n}\n" + route);
            Verif.vrai(r.moduleWasm() == null && r.erreurs().stream().anyMatch(d -> d.message().contains("ne change pas `ouverte`")),
                    regle + " : " + r.erreurs());
        }
    }

    public void testLesFormesRefusees() {
        String[][] cas = {
            {ROUTE.replace(" connected", ""), Codes.S015_ECRITURE_SANS_CONNECTED},
            {ROUTE.replace("/:id", ""), Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {ROUTE.replace("/n/:id", "/n/:id/x"), Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {ROUTE.replace("/:id", "/:autre"), Codes.NOM_INCONNU},
            {ROUTE.replace("PATCH", "PUT"), Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {ROUTE.replace("PATCH /n/:id", "POST /n"), Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {ROUTE.replace("PATCH", "GET"), Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {ROUTE.replace("PATCH", "DELETE"), Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {ROUTE.replace("id: Ref<N>", "id: Ref<User>"), Codes.TYPES_INCOMPATIBLES},
            {ROUTE.replace("N.update(id)", "User.update(id)"), Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {ROUTE.replace("N.update(id)", "Z.update(id)"), Codes.NOM_INCONNU},
            {ROUTE.replace("-> Ref<N>", "-> Ref<User>"), Codes.TYPES_INCOMPATIBLES},
            {ROUTE.replace("{ titre: t, note: k }", "{ }"), Codes.CHAMP_MANQUANT},
            {ROUTE.replace("{ titre: t, note: k }", ""), Codes.SYNTAXE},
            {ROUTE.replace("titre: t, note: k", "titre: 1"), Codes.SYNTAXE},
            {ROUTE.replace("return N", "return 1 + N"), Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {ROUTE + ROUTE.replace("/n/", "/m/"), Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            // La clé vient de l'adresse seule : elle n'est la valeur d'aucun champ.
            {ROUTE.replace("note: k", "note: id"), Codes.NOM_INCONNU},
        };
        for (String[] c : cas) {
            Verif.vrai(!c[0].equals(ROUTE), "le cas change la route : " + c[1]);
            refus(BASE + TABLE + c[0], c[1], c[0]);
        }
        refus(BASE + TABLE.replace(" modifiee: Int changed\n", "") + ROUTE, Codes.CHAMP_MANQUANT, "sans date de modification");
        Verif.vrai(!compiler(TABLE.replace("publique or ", "") + ROUTE).erreurs().isEmpty(), "sans badge ni User");
    }

    public void testLeChampChanged() {
        for (String type : new String[] {"Bool", "Text<1..9>", "Int<0..100>", "Int<1..253402300799>", "Ref<User>"}) {
            refus(BASE + TABLE.replace("modifiee: Int changed", "modifiee: " + type + " changed"), Codes.DATE_INVALIDE, type);
        }
        refus(BASE + TABLE.replace("modifiee: Int changed", "modifiee: Int changed\n encore: Int changed"), Codes.DATE_INVALIDE,
                "deux dates de modification");
        refus(BASE + TABLE.replace("posee: Int now", "posee: Int now changed"), Codes.SYNTAXE, "les deux à la fois");
        // Une création ne la donne ni ne la doit.
        String creer = "route POST /n connected (t: Text<1..200>, k: Int<0..10>, b: Bool) -> Ref<N> {\n return N.create { auteur: me,"
                + " titre: t, note: k, publique: b%s }\n}\n";
        Verif.vrai(compiler(BASE + TABLE + String.format(creer, "") + ROUTE).erreurs().isEmpty(), "création et modification");
        refus(BASE + TABLE + String.format(creer, ", modifiee: k"), Codes.DATE_INVALIDE, "une création qui la donne");
        Verif.vrai(!compiler(BASE + TABLE.replace("note:", "changed:")).erreurs().isEmpty(), "`changed` est réservé");
        String nue = compiler(BASE + TABLE.replace(" modifiee: Int changed\n", "")).schemaSql();
        Verif.vrai(!nue.contains("AND \"modifiee\""), "une table sans `changed` garde sa politique");
    }
}
