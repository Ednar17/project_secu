package langage.tests;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import langage.BudgetDePreuve;
import langage.Limites;
import langage.Main;
import langage.Resultat;
import langage.diagnostic.Journal;
import langage.securite.ControleDeSecurite;
import langage.securite.ControlesDeSecurite;
import langage.semantique.ControleDesRegles;
import langage.semantique.Modele;
import langage.semantique.Resolveur;
import langage.syntaxe.AnalyseurSyntaxique;

/**
 * ce que les contrôles qui prouvent peuvent coûter est borné par un COMPTE (B008), le même seul et dans un lot, et
 * un programme trop coûteux à prouver est refusé. Aucun de ces essais ne regarde un chronomètre.
 */
public final class TestsBudget {

    private static final String FERMEES = " access write when never\n access delete when never\n}\n";

    private static String enCercle(int n) {
        StringBuilder champs = new StringBuilder();
        List<String> l = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            champs.append(" p").append(k).append(": Bool\n");
            l.add("exists A(t == t, qui == me, p" + k + " == true)");
        }
        return Outils.USER + "table T {\n id: Id\n access read when exists A(t == this, qui == me, p0 == true)\n" + FERMEES
                + "table A {\n id: Id\n t: Ref<T>\n qui: Ref<User>\n" + champs + " access read when always\n access write when "
                + String.join("\n or ", l) + "\n access delete when never\n}\n";
    }

    /** Une règle de m morceaux composés, sur 16 conditions différentes : chacun est jugé sur ses 65 536 cas (constat C04). */
    private static String enMorceaux(int m) {
        StringBuilder b = new StringBuilder(Outils.USER + "table T {\n id: Id\n o: Ref<User>\n");
        for (int k = 0; k < 15; k++) {
            b.append(" b").append(k).append(": Bool\n");
        }
        List<String> blocs = new ArrayList<>();
        for (int fait = 0; fait < m; fait += 90) {
            List<String> l = new ArrayList<>();
            for (int k = fait; k < Math.min(m, fait + 90); k++) {
                l.add("(b" + k % 15 + " and not b" + (k + 1 + k / 15 % 14) % 15 + ")");
            }
            blocs.add("(" + String.join(" or ", l) + ")");
        }
        return b + " access read when o == me and (" + String.join(" or ", blocs) + ")\n" + FERMEES;
    }

    /** Un schéma ordinaire de n tables : trois règles, deux `exists`, une référence vers la table d'avant. */
    private static String ordinaire(int n) {
        StringBuilder b = new StringBuilder(Outils.USER + "table T0 {\n id: Id\n owner: Ref<User>\n f: Bool\n"
                + " access read when owner == me\n access write when owner == me\n access delete when owner == me\n}\n");
        for (int t = 1; t < n; t++) {
            String avant = "T" + (t - 1) + "(id == p, owner == me";
            b.append("table T").append(t).append(" {\n id: Id\n owner: Ref<User>\n p: Ref<T").append(t - 1).append(">\n f: Bool\n")
                    .append(" access read when owner == me\n access write when owner == me and exists ").append(avant)
                    .append(")\n access delete when owner == me or exists ").append(avant).append(", f == true)\n}\n");
        }
        return b.toString();
    }

    /** Les pas que ce source demande, avec ce budget. */
    private static long pas(String source, long maximum) {
        Journal journal = new Journal();
        Modele modele = new Resolveur(new AnalyseurSyntaxique("t.lg", source, journal).analyser(), journal).resoudre();
        modele.preuve = new BudgetDePreuve(maximum);
        new ControleDesRegles(modele, journal).verifier();
        for (ControleDeSecurite c : ControlesDeSecurite.TOUS) {
            c.verifier(modele, journal);
        }
        return modele.preuve.fait();
    }

    public void testUnProgrammeTropCouteuxAProuverEstRefuse() {
        // 1,3 Ko qui demandaient 4,9 s ; les réponses que S013 garde, et qu'il compare, comptent aussi.
        String source = enCercle(16);
        Verif.vrai(source.length() < 1_400, "un petit source : " + source.length());
        Resultat r = Outils.refuse(source, "B008", 9);
        Verif.egal(1, r.erreurs().size(), "une seule erreur, et aucune des preuves commencées");
        Verif.contient(r.erreurs().get(0).message(), "trop coûteuses à prouver : le compilateur a fait 1000000 pas", "le message dit la limite");
        Verif.vrai(r.schemaSql() == null && r.rapport() == null && r.moduleWasm() == null && r.manifeste() == null, "aucune sortie");
        Outils.refuseSeul(enMorceaux(8_100), "B008", 25);
        Outils.refuseSeul(enMorceaux(2_000), "B008", 25);
        Outils.accepte(enMorceaux(180));
    }

    public void testLaLimiteEstExacteEtLeCompteNeChangePas() {
        for (String source : List.of(enCercle(6), enMorceaux(180), ordinaire(12))) {
            long n = pas(source, Long.MAX_VALUE);
            Verif.egal(n, pas(source, n), "le même compte, et il tient dans un budget égal");
            try {
                pas(source, n - 1);
            } catch (BudgetDePreuve.PreuveTropCouteuse attendu) {
                Verif.vrai(attendu.ici() != null && attendu.ici().ligne() > 7, "la règle en cours est dite : " + attendu.ici());
                continue;
            }
            throw new AssertionError("un pas de trop admis (" + n + ")");
        }
    }

    public void testLeCompilateurRefuseDesQueLeCompteDepasse() {
        int admis = 0;
        int refuses = 0;
        for (int n = 6; n <= 10; n++) {
            boolean tient = pas(enCercle(n), Long.MAX_VALUE) <= Limites.TRAVAIL_DE_PREUVE;
            List<String> codes = Outils.codes(Outils.compiler(enCercle(n)));
            Verif.egal(!tient, codes.toString().contains("B008"), n + " `exists` : " + codes);
            admis += tient ? 1 : 0;
            refuses += tient ? 0 : 1;
        }
        Verif.vrai(admis >= 2 && refuses >= 2, "des deux côtés de la limite : " + admis + " et " + refuses);
    }

    public void testUnGrandSchemaOrdinaireEnEstLoin() {
        String source = ordinaire(400);
        long n = pas(source, Long.MAX_VALUE);
        Verif.vrai(n > 1_200 && n < Limites.TRAVAIL_DE_PREUVE / 20, "400 tables, 1 200 règles : " + n + " pas");
        Verif.vrai(!Outils.codes(Outils.compiler(source)).toString().contains("B008"), "et il n'est pas refusé pour cela");
    }

    public void testSeulOuDansUnLotLaMemeReponse() throws IOException {
        Path d = Outils.dossierDeTravail("lot-budget");
        Files.createDirectories(d);
        Files.writeString(d.resolve("cher.lg"), enCercle(16), StandardCharsets.UTF_8);
        ByteArrayOutputStream lot = new ByteArrayOutputStream();
        ByteArrayOutputStream seul = new ByteArrayOutputStream();
        PrintStream rien = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
        Verif.egal(0, Main.executer(new String[] {"lot", d.toString()}, new PrintStream(lot, true, StandardCharsets.UTF_8), rien), "le lot");
        Verif.egal(1, Main.executer(new String[] {"compiler", d.resolve("cher.lg").toString(), "--sortie",
                d.resolve("out").toString()}, rien, new PrintStream(seul, true, StandardCharsets.UTF_8)), "seul");
        Verif.contient(lot.toString(StandardCharsets.UTF_8), "cher.lg\tERREUR\tB008\t9\t1\t", "dans un lot : un refus, pas un TEMPS");
        Verif.contient(seul.toString(StandardCharsets.UTF_8), "cher.lg:9:2: erreur B008: ", "seul : le même refus, à la même règle");
    }
}
