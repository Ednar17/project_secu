package langage.tests;

import static langage.tests.Outils.codes;

import java.util.List;

import langage.Compilateur;
import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.generation.GenerateurSql;

/**
 * les lectures filtrées, `Table.where(champ == parametre)` et `Table.where(champ == me)`. Côté compilateur : la
 * ligne `filtre` du manifeste, les deux requêtes, l'index, l'export direct qui s'arrête, et surtout les refus : un
 * filtre qui désigne des lignes que la règle de lecture cache à l'appelant (S016). Sur la base :
 * EssaisUnissonBase.
 */
public final class TestsFiltres {

    private static final String BASE = "type P = Text<15..200>\ntable User {\n id: Id\n email: Email personal\n"
            + " password: Secret<P>\n access read when id == me\n access write when id == me\n access delete when never\n}\n"
            + "badge {\n table: User\n login: email\n secret: password\n session: 12 h\n idle: 15 min\n attempts: 5 per minute\n}\n"
            + "table O {\n id: Id\n n: Int\n access read when always\n access write when never\n access delete when never\n}\n";
    private static final String PAR_O = "route GET /o/:o/notes (o: Ref<O>) -> List<N> { return N.where(o == o) }\n";
    private static final String A_MOI = "route GET /moi/notes connected -> List<N> { return N.where(auteur == me) }\n";

    private static String notes(String lire) {
        return BASE + "table N {\n id: Id\n o: Ref<O>\n auteur: Ref<User>\n ami: Ref<User>\n publique: Bool\n access read when " + lire
                + "\n access write when auteur == me\n access delete when never\n}\n";
    }

    private static Resultat compiler(String source) {
        return Compilateur.compilerTexte("filtres.lg", source, GenerateurSql.ROLE_APPLICATIF, true);
    }

    private static void refus(String source, String code, String quoi) {
        Resultat r = compiler(source);
        Verif.egal(List.of(code), codes(r).stream().filter(c -> !c.startsWith("S002")).map(c -> c.substring(0, c.indexOf('@')))
                .toList(), quoi + " : " + r.erreurs());
        Verif.vrai(r.moduleWasm() == null && r.schemaSql() == null, quoi + " : aucune sortie");
    }

    public void testLeManifesteEtLIndex() {
        Resultat r = compiler(notes("always") + PAR_O + A_MOI);
        Verif.vrai(r.erreurs().isEmpty(), "compile : " + r.erreurs());
        String debut = "SELECT \"id\", \"o\", \"auteur\", \"ami\", \"publique\" FROM \"public\".\"N\" WHERE (\"";
        String[][] attendus = {{"GET /o/:o/notes", "o", ":o"}, {"GET /moi/notes", "auteur", "me"}};
        for (String[] a : attendus) {
            String fin = "\", \"id\") %s (?, ?) AND (\"" + a[1] + "\") <= (?) ORDER BY \"" + a[1] + "\", \"id\" LIMIT 21";
            Verif.contient(r.manifeste(), "\nfiltre\t" + String.join("\t", a) + "\t" + debut + a[1] + String.format(fin, ">=") + "\t"
                    + debut + a[1] + String.format(fin, ">") + "\n", a[0]);
            Verif.contient(r.schemaSql(), "ON \"public\".\"N\" (\"" + a[1] + "\", \"id\");", "l'index de " + a[0]);
        }
        Verif.egal(1, Outils.compter(r.manifeste(), "\nimport\thote\tN.page\t"), "un seul import : le module ne dit pas son filtre");
        Verif.contient(r.rapport(), "le module ne le voit pas", "le rapport le dit");
        Verif.contient(r.rapport(), "cet export direct s'arrête", "l'export direct ne rend jamais la table");
    }

    /** Aucun filtre ne désigne une ligne cachée : la durée d'une page dirait le nombre des lignes privées d'un autre. */
    public void testUnFiltreSurDesLignesCacheesEstRefuse() {
        String parAmi = "route GET /u/:u/notes connected (u: Ref<User>) -> List<N> { return N.where(auteur == u) }\n";
        String[][] cas = {{"publique", PAR_O}, {"auteur == me", parAmi}, {"publique or auteur == me", parAmi},
            {"publique", A_MOI}, {"ami == me", A_MOI}, {"auteur == me and publique", A_MOI}, {"never", A_MOI}};
        for (String[] c : cas) {
            refus(notes(c[0]) + c[1], Codes.S016_LECTURE_SANS_BRAS, c[0] + " | " + c[1]);
        }
        String[][] justes = {{"always", PAR_O}, {"always", A_MOI}, {"auteur == me", A_MOI}, {"publique or auteur == me", A_MOI},
            {"connected", A_MOI}};
        for (String[] c : justes) {
            Verif.vrai(compiler(notes(c[0]) + c[1]).erreurs().isEmpty(), c[0] + " | " + c[1]);
        }
    }

    public void testLesFormesRefusees() {
        String[][] cas = {
            {"route GET /o/:o/notes (o: Ref<O>) -> List<N> { return N.where(rien == o) }", Codes.CHAMP_INCONNU},
            {"route GET /o/:o/notes (o: Ref<O>) -> List<N> { return N.where(auteur == o) }", Codes.TYPES_INCOMPATIBLES},
            {"route GET /o/:o/notes (o: Ref<O>) -> List<N> { return N.where(publique == o) }", Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {"route GET /o/:x/notes (o: Ref<O>) -> List<N> { return N.where(o == o) }", Codes.NOM_INCONNU},
            {"route GET /notes (o: Ref<O>) -> List<N> { return N.where(o == o) }", Codes.NOM_INCONNU},
            {"route GET /o/:o/notes (o: Ref<O>, n: Int) -> List<N> { return N.where(o == o) }", Codes.NOM_INCONNU},
            {"route GET /o/:o/notes (o: Ref<O>) -> List<N> { return N.all() }", Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {"route GET /moi/notes -> List<N> { return N.where(auteur == me) }", Codes.S014_REQUETE_SOUS_REGLE},
            {"route GET /moi/notes connected -> List<N> { return N.where(o == me) }", Codes.TYPES_INCOMPATIBLES},
            {"route GET /o/:o/notes connected (o: Ref<O>) -> List<N> { return N.where(auteur == me) }",
                Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {"route POST /o/:o connected (o: Ref<O>) -> Ref<N> { return N.where(o == o) }", Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {"route GET /o/:o/x/:y (o: Ref<O>) -> List<N> { return N.where(o == o) }", Codes.PAS_ENCORE_PRIS_EN_CHARGE},
            {"route GET /o/:o/ (o: Ref<O>) -> List<N> { return N.where(o == o) }", Codes.SYNTAXE},
            {"route GET /o/:o/notes (o: Ref<O>) -> List<N> { return N.where(o < o) }", Codes.SYNTAXE},
            {"route GET /o/:o/notes (o: Ref<O>) -> List<N> { return N.where(o == o or publique) }", Codes.SYNTAXE},
        };
        for (String[] c : cas) {
            refus(notes("always") + c[0] + "\n", c[1], c[0]);
        }
        // Jamais la table des comptes, même la sienne ; jamais sans badge.
        String comptes = BASE.replace(" password:", " parrain: Ref<User>\n password:");
        Verif.vrai(!compiler(comptes + "route GET /moi connected -> List<User> { return User.where(parrain == me) }\n").erreurs()
                .isEmpty(), "la table des comptes");
        Verif.vrai(codes(compiler(notes("always").replaceAll("(?s)badge \\{.*?\\}\n", "") + PAR_O)).stream().anyMatch(
                x -> x.startsWith(Codes.PAS_ENCORE_PRIS_EN_CHARGE)), "sans badge");
    }

    /** Aucune adresse n'atteint deux routes : l'hôte n'a pas à choisir. */
    public void testLesAdressesQuiSeRecouvrent() {
        String[] recouvrent = {"/o/:x/notes", "/:o", "/o/tout/notes", "/o/tout/:o"};
        String filtre = "route GET %s (%s: Ref<O>) -> List<N> { return N.where(o == %s) }\n";
        for (String chemin : recouvrent) {
            String nom = chemin.contains(":x") ? "x" : "o";
            String autre = chemin.contains(":") ? String.format(filtre, chemin, nom, nom)
                    : "route GET " + chemin + " -> Int { return 1 }\n";
            Verif.vrai(!compiler(notes("always") + PAR_O + autre).erreurs().isEmpty(), "recouvre : " + chemin);
            Verif.vrai(!compiler(notes("always") + autre + PAR_O).erreurs().isEmpty(), "recouvre, dans l'autre ordre : " + chemin);
        }
        String autre = "route GET /o/:o/autres (o: Ref<O>) -> List<N> { return N.where(o == o) }\nroute GET /o -> Int { return 1 }\n"
                + "route GET /o/a/b/c -> Int { return 1 }\n";
        Verif.egal(List.of(), compiler(notes("always") + PAR_O + autre).erreurs(), "aucune adresse commune");
    }

    public void testTropDeFiltres() {
        StringBuilder s = new StringBuilder(notes("always"));
        for (int k = 0; k <= Limites.MAX_LECTURES_FILTREES; k++) {
            if (k == Limites.MAX_LECTURES_FILTREES) {
                Verif.vrai(compiler(s.toString()).erreurs().isEmpty(), "le plafond passe");
            }
            s.append(PAR_O.replace("/notes", "/n" + k));
        }
        refus(s.toString(), Codes.TROP_D_ELEMENTS, "une de trop");
    }
}
