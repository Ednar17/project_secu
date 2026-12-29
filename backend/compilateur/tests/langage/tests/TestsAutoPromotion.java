package langage.tests;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;

import langage.Resultat;
import langage.diagnostic.Diagnostic;
import langage.BudgetDePreuve;
import langage.diagnostic.Journal;
import langage.securite.S013AutoPromotion;
import langage.semantique.ControleDesRegles;
import langage.semantique.Modele;
import langage.semantique.Resolveur;
import langage.syntaxe.AnalyseurSyntaxique;

/** Les verdicts de S013, écrits à la main : ce qu'il refuse, ce dont il avertit, et ce qu'il laisse passer. */
public final class TestsAutoPromotion {

    // ------------------------------------------------------------------ les verdicts exacts

    private static final String REGLES_FERMEES = " access write when never\n access delete when never\n}\n";

    /** T lit M (l'adhésion) ; N, un second saut. Le verdict porte sur la règle d'écriture de M. */
    private static String deT(String lireT, String lireM, String ecrireM, String ecrireN) {
        return "table User {\n id: Id\n chef: Bool\n access read when id == me\n" + REGLES_FERMEES
                + "table T {\n id: Id\n owner: Ref<User>\n ouvert: Bool\n m: Ref<M>\n access read when " + lireT + "\n"
                + REGLES_FERMEES
                + "table M {\n id: Id\n t: Ref<T>\n qui: Ref<User>\n ok: Bool\n access read when " + lireM
                + "\n access write when " + ecrireM + "\n access delete when never\n}\n"
                + "table N {\n id: Id\n t: Ref<T>\n qui: Ref<User>\n ok: Bool\n access read when always\n access write when " + ecrireN
                + "\n access delete when never\n}\n";
    }

    /**
     * Ce que dit S013 de la LECTURE de T dans ce programme : `rien`, `averti` ou `refuse`. (Une écriture de M qui dépend
     * d'un champ que l'intrus change ensuite est signalée aussi, sur M : ce n'est pas la question ici.)
     */
    private static String verdict(String source) {
        return verdict(source, "S013");
    }

    /** Le même, d'un programme que le contrôle `aussi` a le droit de refuser : ce qu'il dit ne compte pas. */
    private static String verdict(String source, String aussi) {
        Resultat r = Outils.compiler(source);
        String vu = "rien";
        for (List<Diagnostic> l : List.of(r.avertissements(), r.erreurs())) {
            for (Diagnostic d : l) {
                if (d.estErreur() && !d.code().equals("S013") && !d.code().equals(aussi)) {
                    return d.toString();
                }
                if (d.code().equals("S013") && d.message().contains("`access read` de `T` (ligne ")) {
                    vu = d.estErreur() ? "refuse" : "averti";
                }
            }
        }
        return vu;
    }

    private static void verdicts(List<String> ecarts, String attendu, String lireT, String lireM, String ecrireN,
            String... ecrireM) {
        for (String w : ecrireM) {
            String vu = verdict(deT(lireT, lireM, w, ecrireN));
            if (!vu.equals(attendu)) {
                ecarts.add("T se lit `" + lireT + "`, M se lit `" + lireM + "` et s'ecrit `" + w + "`, N s'ecrit `" + ecrireN
                        + "` : attendu " + attendu + ", vu " + vu);
            }
        }
    }

    /**
     * Ce que l'intrus peut écrire, condition par condition, raisonné à la main : la ligne qu'il lui faut est M(t = la ligne
     * visée, qui = lui, ok = true), et il n'a aucun lien avec la ligne visée, dont le propriétaire est donc un autre.
     */
    public void testChaqueConditionDEcritureASonVerdict() {
        List<String> e = new ArrayList<>();
        String lire = "exists M(t == this, qui == me, ok == true)";
        // Vraie de cette ligne, ou possible (une donnée de T peut valoir ce qu'il lui faut).
        verdicts(e, "refuse", lire, "always", "never", "always", "connected", "qui == me", "me == qui", "ok", "ok == true",
                "ok != false", "qui == me and ok", "ok and qui == me", "not ok or qui == me", "qui == me or not ok",
                "t.ouvert", "not t.ouvert", "ok and t.ouvert", "ok and not t.ouvert", "t.owner == me or ok",
                "(not ok) == t.ouvert", "t.ouvert == (not ok)", "(ok and t.ouvert) == true", "(ok and t.ouvert) == false",
                "(not ok or t.ouvert) == false", "(ok == false) == false", "(not ok) != true", "(ok or t.ouvert) != false",
                "t.ouvert == ok", "not (not ok)", "not (not ok and t.ouvert)", "not (t.ouvert and ok)",
                "exists User(id == me, chef == false)", "exists User(id == qui, chef == false)");
        // Fausse de cette ligne, ou demande un lien qu'il n'a pas, ou d'être désigné par un administrateur.
        verdicts(e, "rien", lire, "always", "never", "never", "not ok", "ok == false", "ok != true", "false == ok",
                "qui == me and not ok", "not ok and qui == me", "t.owner == me", "me == t.owner", "t.owner.id == me",
                "t.owner == qui", "ok and t.owner == me", "not ok or t.owner == me", "t.owner == me or not ok",
                "(not ok and t.ouvert) == true", "(ok or t.ouvert) == false", "(ok == false) == true", "(ok == true) != true",
                "(not ok) == true", "not ok and t.ouvert", "not (ok or t.ouvert)",
                "exists User(id == me, chef == true)", "exists User(id == qui, chef == true)", "exists User(id == me, chef == ok)",
                "exists M(t == t, qui == me, ok == true)", "exists T(id == t, owner == me)", "exists T(id == t, owner == qui)");
        // La ligne créée doit lui rester lisible.
        verdicts(e, "refuse", lire, "ok", "never", "qui == me");
        verdicts(e, "rien", lire, "never", "never", "qui == me");
        verdicts(e, "rien", lire, "not ok", "never", "qui == me");
        // Un attribut de l'intrus égal à celui de la ligne visée n'est pas un lien avec elle (un `Bool`, S009).
        verdicts(e, "refuse", lire, "always", "never", "qui == me and qui.chef == t.ouvert", "t.ouvert == qui.chef",
                "qui.chef != t.ouvert", "not qui.chef", "exists N(t == t, ok == qui.chef)", "exists N(t == t, ok == false)",
                "ok == t.ouvert", "true == t.ouvert", "t.owner != t.m.qui", "ok == t.m.ok");
        verdicts(e, "rien", lire, "always", "never", "true == (not ok)", "(not ok) != (t.ouvert and not ok)",
                "(t.ouvert and not ok) != (not ok)");
        // La ligne qu'il lui faut demande une autre ligne de la même table, qu'il crée d'abord ; ou la même : un cercle.
        verdicts(e, "refuse", lire, "always", "never", "not ok and qui == me or exists M(t == t, qui == me, ok == false)",
                "not ok and t.ouvert or exists M(t == t, qui == qui, ok == false)");
        verdicts(e, "rien", lire, "always", "never", "exists M(t == t, qui == me, ok == true)",
                "exists M(t == t, qui == me, ok == ok) and t.ouvert");
        // Un second saut par N : une ligne qu'il crée ; une ligne quelconque à lui ; une ligne liée à la ligne visée.
        verdicts(e, "refuse", lire, "always", "qui == me", "exists N(t == t, qui == me)", "exists N(t == t, qui == qui)");
        verdicts(e, "refuse", lire, "always", "never", "exists N(qui == qui)", "exists N(t == t)");
        verdicts(e, "rien", lire, "always", "never", "exists N(t == t, qui == me)", "exists N(t == t, qui == qui)");
        verdicts(e, "rien", lire, "always", "t.owner == me", "exists N(t == t, qui == me)");
        Verif.vrai(e.isEmpty(), e.size() + " ecart(s) : " + e);
    }

    /** La règle qui lit : ce qu'elle fixe, et si elle donne son droit à l'intrus ou suppose déjà un lien. */
    public void testChaqueLectureASonVerdict() {
        List<String> e = new ArrayList<>();
        String lire = "exists M(t == this, qui == me, ok == true)";
        // Des références seules : averti. Un lien exigé en plus : averti. Une valeur, sans lien : refusé.
        verdicts(e, "averti", "exists M(t == this, qui == me)", "always", "never", "qui == me");
        verdicts(e, "averti", "owner == me and " + lire, "always", "never", "qui == me");
        verdicts(e, "averti", lire + " and owner == me", "always", "never", "qui == me");
        verdicts(e, "averti", lire + " and owner == me and ouvert", "always", "never", "qui == me");
        verdicts(e, "refuse", "owner == me or " + lire, "always", "never", "qui == me");
        verdicts(e, "refuse", "ouvert and " + lire, "always", "never", "qui == me");
        verdicts(e, "refuse", lire + " and not ouvert", "always", "never", "qui == me");
        verdicts(e, "averti", lire + " and exists N(t == this, qui == me)", "always", "never", "qui == me");
        verdicts(e, "refuse", lire + " and exists N(t == this)", "always", "never", "qui == me");
        // La même table lue deux fois, par des références puis par une valeur : c'est la valeur qui compte.
        verdicts(e, "refuse", "exists M(t == this, qui == me) or " + lire, "always", "never", "qui == me");
        verdicts(e, "refuse", lire + " or exists M(t == this, qui == me)", "always", "never", "qui == me");
        // Une valeur prise dans la ligne visée : il la recopie. Un autre que lui dans `qui` : pas s'il doit y être.
        verdicts(e, "refuse", "exists M(t == this, qui == me, ok == ouvert)", "always", "never", "qui == me", "ok", "not ok",
                "ok == t.ouvert");
        verdicts(e, "refuse", "exists M(t == this, qui == owner, ok == true)", "always", "never", "ok", "qui == t.owner",
                "t.owner == qui");
        verdicts(e, "rien", "exists M(t == this, qui == owner, ok == true)", "always", "never", "qui == me", "qui != t.owner",
                "t.owner != qui");
        // La clé fixée : il faut MODIFIER cette ligne-là, donc la lire et l'écrire avant, et après.
        String cle = "exists M(id == m, ok == true)";
        verdicts(e, "refuse", cle, "always", "never", "always", "ok", "ok == true", "qui == me or ok", "t.ouvert",
                "ok or t.owner == me", "not ok or qui == me", "not ok or t.ouvert");
        verdicts(e, "rien", cle, "always", "never", "never", "not ok", "ok == false", "qui == me", "qui == me and ok",
                "t.owner == qui and qui == me", "exists User(id == qui, chef == true)");
        verdicts(e, "rien", cle, "qui == me", "never", "always", "ok");
        verdicts(e, "rien", cle, "not ok", "never", "always");
        verdicts(e, "refuse", "exists M(id == m, qui == me, ok == true)", "always", "never", "ok", "qui == me or ok");
        verdicts(e, "rien", "exists M(id == m, qui == me, ok == true)", "always", "never", "qui == me", "not ok");
        // Par un chemin : la valeur (refusé) ou la référence (averti) d'une ligne que T désigne.
        verdicts(e, "refuse", "m.ok", "always", "never", "always", "ok", "t.ouvert", "ok or qui == me");
        verdicts(e, "averti", "m.qui == me", "always", "never", "always", "ok");
        verdicts(e, "averti", "m.ok and owner == me", "always", "never", "always");
        verdicts(e, "rien", "m.ok", "always", "never", "never", "qui == me", "t.owner == me", "qui == me and ok");
        verdicts(e, "rien", "m.qui == me", "always", "never", "never", "qui == me", "t.owner == me");
        verdicts(e, "rien", "m.ok", "qui == me", "never", "always", "ok");
        Verif.vrai(e.isEmpty(), e.size() + " ecart(s) : " + e);
    }

    /** T lit M ; M porte deux références vers T, deux vers User, une vers M et une vers N ; N, une ligne qu'il peut tenir. */
    private static String deTParDeuxLiens(String lireT, String ecrireM, String ecrireN) {
        return "table User {\n id: Id\n chef: Bool\n access read when id == me\n" + REGLES_FERMEES
                + "table T {\n id: Id\n owner: Ref<User>\n ouvert: Bool\n niveau: Int\n t: Ref<T>\n m: Ref<M>\n m2: Ref<M>\n"
                + " access read when " + lireT + "\n" + REGLES_FERMEES
                + "table M {\n id: Id\n t: Ref<T>\n t2: Ref<T>\n qui: Ref<User>\n autre: Ref<User>\n tiers: Ref<User>\n ok: Bool\n"
                + " m2: Ref<M>\n n: Ref<N>\n access read when always\n access write when " + ecrireM
                + "\n access delete when never\n}\n"
                + "table N {\n id: Id\n t: Ref<T>\n m: Ref<M>\n qui: Ref<User>\n ok: Bool\n niveau: Int\n access read when always\n"
                + " access write when " + ecrireN + "\n access delete when never\n}\n";
    }

    /** D'où vient chaque valeur d'une condition : l'intrus, la ligne visée, sa propre ligne, ou un choix libre. */
    public void testChaqueOrigineDUneValeurASonVerdict() {
        String lire = "exists M(t == this, qui == me, ok == true)";
        String deuxT = "exists M(t == this, t2 == this, qui == me, ok == true)";
        String deuxQui = "exists M(t == this, qui == me, autre == me, ok == true)";
        String[][] cas = {
            // Une ligne de N qu'il tient d'un autre et qu'il désigne : la même valeur que la ligne visée n'est pas un lien, une
            // référence vers elle en est un.
            {"refuse", lire, "exists N(m == m2, qui == me, ok == t.ouvert)", "never"},
            {"refuse", lire, "exists N(m == m2, qui == me, ok == (not ok))", "never"},
            {"refuse", lire, "exists N(m == m2, qui == me, ok == (ok and t.ouvert))", "never"},
            {"refuse", lire, "exists N(m == m2, qui == me, ok == qui.chef)", "never"},
            {"refuse", lire, "exists N(m == m2, qui == me, niveau == t.niveau)", "never"},
            {"rien", lire, "exists N(m == m2, qui == me, t == t)", "never"},
            // La clé libre : une ligne de N à créer, et non une ligne à modifier.
            {"refuse", lire, "exists N(id == n, t == t, qui == me)", "qui == me"},
            {"rien", lire, "exists N(id == n, t == t, qui == me)", "never"},
            // Une clé lue par une référence qu'il choisit (`m2.n`) n'est pas mieux fixée : il crée la ligne de N, puis en choisit
            // une de M qui la désigne. Sans écriture possible dans N, rien ne change.
            {"refuse", lire, "exists N(id == m2.n, t == t, qui == me)", "qui == me"},
            {"refuse", lire, "exists N(id == m2.m2.n, t == t, qui == me)", "qui == me"},
            {"refuse", lire, "exists N(id == m2.n, t == t, qui == me)", "always"},
            {"rien", lire, "exists N(id == m2.n, t == t, qui == me)", "never"},
            // Lue par la ligne visée, elle est fixée : il ne peut que modifier cette ligne-là.
            {"rien", lire, "exists N(id == t.m.n, t == t, qui == me)", "qui == me"},
            // La clé de la ligne neuve est libre aussi (prudent) ; celle d'une ligne désignée est connue.
            {"refuse", lire, "exists N(m == this, qui == me)", "never"},
            {"rien", "exists M(id == m, m2 == m, ok == true)", "m2 != id", "never"},
            {"rien", "exists M(id == m, m2 == m, ok == true)", "m2 != this", "never"},
            {"refuse", "exists M(id == m, m2 == m2, ok == true)", "m2 != id", "never"},
            // Deux fois lui, deux fois la ligne visée : égaux ; lui et un autre : différents.
            {"rien", deuxQui, "qui != autre", "never"},
            {"refuse", "exists M(t == this, qui == me, autre == owner, ok == true)", "qui != autre", "never"},
            {"refuse", lire, "qui != t.owner", "never"},
            {"refuse", lire, "t.owner != qui", "never"},
            {"rien", deuxT, "t != t2", "never"},
            // Une première ligne, d'une autre origine, ouvre la seconde : ce n'est pas un cercle.
            {"refuse", deuxQui, "qui != autre or exists M(t == t, qui == autre, autre == tiers, ok == ok)", "never"},
            {"refuse", deuxT, "t != t2 or exists M(t == t, t2 == t.t, qui == qui, ok == ok)", "never"},
        };
        List<String> e = new ArrayList<>();
        for (String[] c : cas) {
            String vu = verdict(deTParDeuxLiens(c[1], c[2], c[3]));
            if (!vu.equals(c[0])) {
                e.add("T se lit `" + c[1] + "`, M s'ecrit `" + c[2] + "`, N s'ecrit `" + c[3] + "` : attendu " + c[0] + ", vu " + vu);
            }
        }
        Verif.vrai(e.isEmpty(), e.size() + " ecart(s) : " + e);
    }

    /**
     * une référence de SA ligne de `User` (`qui.parrain`) ne le lie pas à la ligne visée. S009 refuse aujourd'hui un
     * tel champ lu par une règle ; S013 doit le voir sans lui, pour le jour où S009 en admettrait un.
     */
    public void testUneReferenceDeSaPropreLigneNEstPasUnLien() {
        String[][] cas = {
            {"refuse", "exists N(id == n, qui == me, g == qui.parrain)"},
            {"refuse", "exists N(g == qui.parrain, id == n, qui == me)"},
            {"refuse", "exists N(id == qui.equipe, qui == me)"},
            {"refuse", "qui == me and exists N(id == n, qui == me, e == qui.equipe)"},
            {"refuse", "exists N(id == n, qui == me, g == qui.parrain, ok == t.ouvert)"},
            // Son parrain peut être le propriétaire de la ligne visée : comparer ne le désigne pas, et ne lui interdit rien.
            {"refuse", "qui == me and qui.parrain == t.owner"},
            {"refuse", "t.owner == qui.parrain and qui == me"},
            // Une référence que fixe la ligne visée, elle, le lie : à elle seule, ou à côté de la sienne.
            {"rien", "exists N(id == n, qui == me, g == t.owner)"},
            {"rien", "exists N(id == n, qui == me, g == t.owner, e == qui.equipe)"},
        };
        List<String> e = new ArrayList<>();
        for (String[] c : cas) {
            String vu = verdict("table User {\n id: Id\n parrain: Ref<User>\n equipe: Ref<N>\n access read when id == me\n"
                    + REGLES_FERMEES + "table T {\n id: Id\n owner: Ref<User>\n ouvert: Bool\n"
                    + " access read when exists M(t == this, qui == me, ok == true)\n" + REGLES_FERMEES
                    + "table M {\n id: Id\n t: Ref<T>\n qui: Ref<User>\n n: Ref<N>\n ok: Bool\n access read when always\n"
                    + " access write when " + c[1] + "\n access delete when never\n}\n"
                    + "table N {\n id: Id\n qui: Ref<User>\n g: Ref<User>\n e: Ref<N>\n ok: Bool\n access read when always\n"
                    + REGLES_FERMEES, "S009");
            if (!vu.equals(c[0])) {
                e.add("M s'ecrit `" + c[1] + "` : attendu " + c[0] + ", vu " + vu);
            }
        }
        Verif.vrai(e.isEmpty(), e.size() + " ecart(s) :\n" + String.join("\n", e));
    }

    /** T lit M, dont l'écriture demande qu'un utilisateur soit chef. */
    private static String deTParUnChef(String lireUser, String lireT, String lireM, String ecrireM, String ecrireN) {
        return "table User {\n id: Id\n chef: Bool\n adjoint: Bool\n access read when " + lireUser + "\n" + REGLES_FERMEES
                + "table Equipe {\n id: Id\n membre: Ref<User>\n tete: Ref<User>\n access read when tete == me\n" + REGLES_FERMEES
                + "table T {\n id: Id\n owner: Ref<User>\n m: Ref<M>\n access read when " + lireT + "\n" + REGLES_FERMEES
                + "table M {\n id: Id\n t: Ref<T>\n qui: Ref<User>\n par: Ref<User>\n n: Ref<N>\n ok: Bool\n access read when " + lireM
                + "\n access write when " + ecrireM + "\n access delete when never\n}\n"
                + "table N {\n id: Id\n t: Ref<T>\n qui: Ref<User>\n par: Ref<User>\n access read when always\n access write when "
                + ecrireN + "\n access delete when never\n}\n";
    }

    /**
     * `exists User(id == X, chef == true)` ne désigne l'intrus que si X est lui. Un AUTRE est chef, il le nomme et la
     * condition est vraie, dès que la règle de lecture de `User` lui montre la ligne de cet autre.
     */
    public void testUnAutreQuiEstDesigneNeLeDesignePasLui() {
        String lire = "exists M(t == this, qui == me, ok == true)";
        String chef = "exists User(id == par, chef == true)";
        String chefSeul = "exists User(id == par, chef == true, adjoint == false)";
        String lui = "id == me";
        String cle = "exists M(id == m, ok == true)";
        String[][] cas = {
            // {verdict, User se lit, T se lit, M se lit, M s'ecrit, N s'ecrit}. Un autre qu'il nomme : refuse.
            {"refuse", "connected", lire, "always", "qui == me and " + chef, "never"},
            {"refuse", "always", lire, "qui == me", chef + " and qui == me", "never"},
            {"refuse", "connected", lire, "always", "exists User(chef == true, id == par)", "never"},
            {"refuse", "connected", lire, "always", "exists User(id == par, chef == true, adjoint == false)", "never"},
            {"refuse", "connected", lire, "always", "exists User(adjoint == true, id == par, chef == true)", "never"},
            {"refuse", "connected", lire, "always", "exists User(id == par, chef == ok)", "never"},
            {"refuse", "connected", lire, "always", "exists User(id == par.id, chef == true)", "never"},
            {"refuse", "connected", lire, "always", "par != qui and " + chef, "never"},
            {"refuse", "connected", lire, "always", "ok and (t.owner == me or " + chef + ")", "never"},
            {"refuse", "connected", lire, "always", "not ok and par == me or " + chef, "never"},
            {"refuse", "connected", lire, "always", "(ok or par == me) and " + chef, "never"},
            {"refuse", "connected", lire, "always", "n.par == me and " + chef, "never"},
            // Le chef qui compte est le propriétaire de la ligne visée, ou celui d'une ligne de N : pas lui non plus.
            {"refuse", "connected", lire, "always", "exists User(id == t.owner, chef == true)", "never"},
            {"refuse", "connected", lire, "always", "exists User(id == n.par, chef == true)", "never"},
            // La ligne à modifier, à créer d'abord, ou à garder lisible.
            {"refuse", "connected", cle, "always", chef, "never"},
            {"refuse", "connected", lire, "always", "exists N(t == t, qui == me)", chef + " and qui == me"},
            {"refuse", "connected", lire, chef, "qui == me", "never"},
            {"refuse", "connected", "exists M(t == this, qui == me)", "always", "qui == me and " + chef, "never"},
            // La gravité : un autre désigné dans la règle qui lit n'exige aucun lien de lui (refuse), lui désigné, si (averti).
            {"refuse", "connected", lire + " and exists User(id == owner, chef == true)", "always", "qui == me", "never"},
            {"averti", "connected", lire + " and exists User(id == me, chef == true)", "always", "qui == me", "never"},
            {"refuse", lui + " or chef", lire, "always", chef, "never"},
            {"refuse", "adjoint", lire, "always", chef, "never"},
            {"refuse", lui + " or exists Equipe(membre == this, tete == me)", lire, "always", chef, "never"},
            // Lui : il n'est pas chef.
            {"rien", "connected", lire, "always", "exists User(id == qui, chef == true)", "never"},
            {"rien", "connected", lire, "always", "exists User(id == me, chef == true)", "never"},
            {"rien", "connected", lire, "always", "par == me and " + chef, "never"},
            {"rien", "connected", lire, "always", chef + " and par == me", "never"},
            {"rien", "connected", lire, "always", "me == par.id and " + chef, "never"},
            {"rien", "connected", lire, "always", "par.id == me and exists User(id == par.id, chef == true)", "never"},
            {"rien", "connected", lire, "always", "par == me and (not ok or ok and " + chef + ")", "never"},
            {"rien", "connected", lire, "always", "n.par == me and exists User(id == n.par, chef == true)", "never"},
            {"rien", "connected", lire, "always", "exists N(t == t, qui == me)", "par == me and " + chef},
            {"rien", "connected", cle, "always", "par == me and " + chef, "never"},
            // la même chose, écrite par un chemin. Son propre champ d'autorité vaut `false`.
            {"rien", "connected", lire, "always", "par == me and par.chef", "never"},
            {"rien", "connected", lire, "always", "par.chef and me == par.id", "never"},
            {"rien", "connected", lire, "always", "par == me and qui.chef", "never"},
            {"rien", "connected", lire, "always", "n.par == me and n.par.chef", "never"},
            {"rien", "connected", lire, "always", "qui.chef == ok", "never"},
            {"rien", "connected", lire, "always", "exists N(t == t, qui == me)", "par == me and par.chef"},
            {"refuse", "connected", lire, "always", "qui.chef != ok", "never"},
            {"refuse", "connected", lire, "always", "par == me and not par.chef", "never"},
            {"refuse", "connected", lire, "always", "par == me or par.chef", "never"},
            {"refuse", "connected", lire, "always", "qui == me and par.chef", "never"},
            {"refuse", "connected", lire, "always", "par == me and n.par.chef", "never"},
            {"refuse", "connected", lire, "always", "n.par == me and par.chef", "never"},
            {"refuse", "connected", lire, "always", "par == me and t.owner.chef", "never"},
            // Un autre qu'il ne voit pas : l'`exists` ne trouve rien.
            {"rien", lui, lire, "always", chef, "never"},
            {"rien", lui, lire, "always", "exists User(id == t.owner, chef == true)", "never"},
            {"rien", lui + " or not chef", lire, "always", chef, "never"},
            {"rien", lui + " or adjoint", lire, "always", "exists User(id == par, chef == true, adjoint == false)", "never"},
            {"rien", "never", lire, "always", chef, "never"},
            // deux `exists User` dans un programme, l'un visible, l'autre non : chacun a sa réponse, dans les deux ordres.
            {"refuse", lui + " or adjoint", lire, "always", chefSeul + " or " + chef, "never"},
            {"refuse", lui + " or adjoint", lire, "always", chef + " or " + chefSeul, "never"},
            {"rien", lui + " or adjoint", lire, "always", chefSeul + " and " + chef, "never"},
            {"rien", lui + " or adjoint", lire, "always", chef + " and " + chefSeul, "never"},
        };
        List<String> e = new ArrayList<>();
        for (String[] c : cas) {
            String vu = verdict(deTParUnChef(c[1], c[2], c[3], c[4], c[5]));
            if (!vu.equals(c[0])) {
                e.add("User se lit `" + c[1] + "`, T `" + c[2] + "`, M `" + c[3] + "`, M s'ecrit `" + c[4] + "`, N `" + c[5]
                        + "` : attendu " + c[0] + ", vu " + vu);
            }
        }
        Verif.vrai(e.isEmpty(), e.size() + " ecart(s) :\n" + String.join("\n", e));
    }

    /**
     * La table de lien n'est lue que par ses références, rien n'y crée. L'adhésion libre (`qui == me`) reste un
     * avertissement ; celle que n'ouvre qu'un AUTRE, désigné, est refusée. Ce qui départage, pour chaque règle qui en
     * dépend : sans cet autre, l'intrus aurait-il encore ce droit ?
     */
    public void testUneAdhesionQueNOuvreQuUnAutreDesigneEstRefusee() {
        String lien = "exists M(t == this, qui == me)";
        String chef = "exists User(id == par, chef == true)";
        String[][] cas = {
            // {verdict, User se lit, T se lit, M se lit, M s'ecrit, N s'ecrit}.
            {"refuse", "connected", lien, "qui == me", "qui == me and " + chef, "never"},
            {"refuse", "always", lien, "always", chef, "never"},
            {"refuse", "id == me or chef", lien, "always", chef + " and me == qui", "never"},
            {"refuse", "connected", lien, "always", "qui == me and ok and (t.owner == me or " + chef + ")", "never"},
            {"refuse", "connected", lien, "always", "qui == me and exists User(id == t.owner, chef == true)", "never"},
            {"refuse", "connected", lien, "always", "qui == me and exists User(id == n.par, chef == true)", "never"},
            {"refuse", "connected", "owner == me and " + lien, "always", "qui == me and " + chef, "never"},
            {"refuse", "connected", "m.qui == me", "always", chef, "never"},
            // L'autre est désigné dans la règle d'écriture de N, qu'il crée d'abord.
            {"refuse", "connected", lien, "always", "exists N(t == t, qui == me)", "qui == me and " + chef},
            // Sans l'autre, il entre quand même : une adhésion libre, dite comme avant.
            {"averti", "connected", lien, "always", "qui == me", "never"},
            {"averti", "connected", lien, "qui == me", "qui == me or " + chef, "never"},
            {"averti", "connected", lien, "qui == me", chef + " or qui == me", "never"},
            {"averti", "connected", lien, "always", "qui == me and (ok or " + chef + ")", "never"},
            {"averti", "connected", lien, "always", "exists N(t == t, qui == me)", "qui == me or " + chef},
            // La règle de LECTURE de la table de lien n'est pas une exigence faite à celui qui écrit.
            {"averti", "connected", lien, chef, "qui == me", "never"},
            {"averti", "connected", lien, "always", "qui == me and par.chef", "never"},
            // Lui, ou un autre qu'il ne voit pas : rien, comme avant.
            {"rien", "connected", lien, "always", "qui == me and exists User(id == me, chef == true)", "never"},
            {"rien", "connected", lien, "always", "par == me and " + chef, "never"},
            {"rien", "id == me", lien, "always", "qui == me and " + chef, "never"},
        };
        List<String> e = new ArrayList<>();
        for (String[] c : cas) {
            String vu = verdict(deTParUnChef(c[1], c[2], c[3], c[4], c[5]));
            if (!vu.equals(c[0])) {
                e.add("User se lit `" + c[1] + "`, T `" + c[2] + "`, M `" + c[3] + "`, M s'ecrit `" + c[4] + "`, N `" + c[5]
                        + "` : attendu " + c[0] + ", vu " + vu);
            }
        }
        // Le même `or`, les lignes de M lisibles par tous : l'autre lui ouvre en plus la MODIFICATION des lignes de la victime.
        for (String w : new String[] {"qui == me or " + chef, chef + " or qui == me"}) {
            String m = surM(deTParUnChef("connected", lien, "always", w, "never"));
            if (!m.contains("s'accorde `access write` de `M` (ligne ") || !m.contains("refusée")) {
                e.add("M se lit `always` et s'ecrit `" + w + "` : " + m);
            }
        }
        // Une seconde règle, honnête, ouvre la même table : une adhésion libre, dans les deux ordres.
        for (String[] w : new String[][] {{"qui == me and " + chef, "qui == me"}, {"qui == me", "qui == me and " + chef}}) {
            String vu = verdict(deTParUnChef("connected", lien, "always", w[0], "never") + "extend M {\n access write when " + w[1] + "\n}\n");
            if (!vu.equals("averti")) {
                e.add("M s'ecrit `" + w[0] + "`, puis `" + w[1] + "` : attendu averti, vu " + vu);
            }
        }
        Verif.vrai(e.isEmpty(), e.size() + " ecart(s) :\n" + String.join("\n", e));
    }

    /** Aucune sortie. Court avec des noms de 63. */
    public void testLeRefusDUnAutreDesigneDitPourquoiEtQuoiEcrire() {
        String source = Outils.lire(Outils.racine.resolve("compilateur/tests/sources/autorite-visible.lg"));
        String chef = "exists User(id == par, chef == true)";
        Resultat r = Outils.compiler(source);
        Verif.egal(1, r.erreurs().size(), "un refus : " + r.diagnostics());
        Verif.vrai(r.schemaSql() == null && r.rapport() == null, "aucune sortie");
        Verif.egal("La règle `access write` de `Member` demande qu'un utilisateur soit désigné, mais pas que ce soit celui qui écrit : un "
                + "AUTRE, dont il peut lire la ligne, lui suffit, et il s'accorde `access read` de `Project` (ligne 14) (auto-promotion, "
                + "refusée). Pour une adhésion libre, retire cette exigence. Qu'un autre soit désigné ne suffit pas : exige-le "
                + "de l'utilisateur (`exists User(id == me, chef == true)`). Calcul prudent : peut refuser à tort.",
                r.erreurs().get(0).message(), "le message");
        Resultat lui = Outils.accepte(source.replace(chef, exemple(r.erreurs().get(0).message())));
        Verif.vrai(lui.avertissements().stream().noneMatch(d -> d.code().equals("S013")), "l'exemple suffit : " + lui.diagnostics());
        Resultat libre = Outils.accepte(source.replace(" and " + chef, ""));
        Verif.vrai(libre.avertissements().stream().anyMatch(d -> d.code().equals("S013")), "l'adhesion libre est dite : " + libre.diagnostics());
        String t = "T" + "t".repeat(62);
        String m = "M" + "m".repeat(62);
        String lire = "exists M(t == this, qui == me)";
        String parN = deTParUnChef("connected", lire, "always", "exists N(t == t, qui == me)", "qui == me and " + chef)
                .replace(" access write when never\n access delete when never\n}\ntable M", " access write when " + lire
                        + "\n access delete when " + lire + "\n}\ntable M").replaceAll("\\bT\\b", t).replaceAll("\\bM\\b", m);
        String vu = surM(parN);
        Verif.contient(vu, "refusée). Pour une adhésion libre, retire cette exigence. La règle en cause est celle d'une table "
                + "qu'elle consulte : exige-le de l'utilisateur. Calcul prudent", "la regle d'une autre table");
        Verif.contient(vu, " autre(s) règle(s) (auto-promotion", "les autres comptees");
        Verif.vrai(vu.length() < 600, vu.length() + " caracteres : " + vu);
    }

    /** `User` ne se lit que par soi : l'intrus nomme un chef dans `par`, mais ne voit pas sa ligne. */
    private static final String MEMBRE = "table User {\n id: Id\n email: Email\n chef: Bool\n access read when id == me\n" + REGLES_FERMEES
            + "table Project {\n id: Id\n creator: Ref<User>\n name: Text<1..100>\n access read when creator == me or exists"
            + " Member(project == this, user == me)\n access write when creator == me\n access delete when never\n}\n"
            + "table Member {\n id: Id\n project: Ref<Project>\n user: Ref<User>\n par: Ref<User>\n access read when user == me\n"
            + " access write when user == me and %s\n access delete when user == me\n}\n"
            + "route POST /members connected (project: Ref<Project>, par: Ref<User>) -> Ref<Member> {\n"
            + " return Member.create { project: project, user: me, par: par }\n}\n";

    public void testDeuxPairesDeMemeSensOntAujourdhuiDeuxVerdicts() {
        String membre = MEMBRE;
        String partage = Outils.lire(Outils.exemples().resolve("base").resolve("notes-badge.lg"));
        String ecrite = "access write when owner == me and note.author == me\n";
        Verif.egal(1, Outils.compter(partage, ecrite), "la regle d'ecriture de Share dans notes-badge.lg");
        String[][] cas = {
            {"accepte", "exists User(id == par, chef == true)", String.format(membre, "exists User(id == par, chef == true)")},
            {"refuse", "par.chef", String.format(membre, "par.chef")},
            {"accepte", "note.author == me", partage},
            {"refuse", "note.author == owner", partage.replace(ecrite, ecrite.replace("author == me", "author == owner"))},
        };
        List<String> e = new ArrayList<>();
        for (String[] c : cas) {
            Resultat r = Outils.compiler(c[2]);
            boolean refuse = !r.erreurs().isEmpty() && r.erreurs().stream().allMatch(d -> d.code().equals("S013"));
            boolean accepte = r.erreurs().isEmpty() && r.avertissements().stream().noneMatch(d -> d.code().equals("S013"));
            if (!(c[0].equals("refuse") ? refuse : accepte)) {
                e.add("`" + c[1] + "` : attendu " + c[0] + ", vu " + r.erreurs() + " et " + r.avertissements());
            }
        }
        Verif.vrai(e.isEmpty(), e.size() + " ecart(s) :\n" + String.join("\n", e));
    }

    private static String[] memeSens(String message) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "Forme acceptée de même sens : `([^`]*)` à la place de `([^`]*)`\\. Calcul prudent").matcher(message);
        return m.find() ? new String[] {m.group(1), m.group(2)} : null;
    }

    /**
     * le refus d'une de ces deux formes donne la forme acceptée de même sens, aux noms du programme ; recopiée à la
     * place du morceau que le message cite, elle compile sans un mot de S013. Rien n'est proposé quand elle serait
     * refusée aussi.
     */
    public void testLeRefusDonneLaFormeAccepteeDeMemeSens() {
        String partage = Outils.lire(Outils.exemples().resolve("base").resolve("notes-badge.lg"))
                .replace("access write when owner == me and note.author == me\n", "access write when %s\n");
        String connecte = MEMBRE.replace("chef: Bool\n access read when id == me", "chef: Bool\n access read when connected");
        String autresNoms = MEMBRE.replace("id: Id\n email", "cle: Id\n email").replace("when id == me", "when cle == me")
                .replace("chef: Bool", "sage: Bool").replace("par", "garant");
        String designe = "exists User(id == par, chef == true)";
        String[][] cas = {
            // {programme, ce que la règle dit, la forme proposée ou "", le morceau qu'elle remplace}
            {MEMBRE, "par.chef", designe, "par.chef"},
            {MEMBRE, "par.chef == true", designe, "par.chef == true"},
            {MEMBRE, "true == par.chef", designe, "true == par.chef"},
            {autresNoms, "garant.sage", "exists User(cle == garant, sage == true)", "garant.sage"},
            {partage, "owner == me and note.author == owner", "note.author == me", "note.author == owner"},
            {partage, "note.author == owner and me == owner", "note.author == me", "note.author == owner"},
            {partage, "owner == me and owner == note.author", "note.author == me", "owner == note.author"},
            // La ligne du chef est visible : le `exists` serait refusé aussi.
            {connecte, "par.chef", "", ""},
            // Hors d'une conjonction, `or` ou `not` : rien n'est proposé.
            {MEMBRE, "(par.chef or par.chef == true)", "", ""},
            {MEMBRE, "not par.chef", "", ""},
            // `owner` n'est pas `me` : l'autre écriture n'aurait pas le même sens.
            {partage, "note.author == owner", "", ""},
        };
        List<String> e = new ArrayList<>();
        for (String[] c : cas) {
            String source = c[0].replace("%s", c[1]);
            Resultat r = Outils.compiler(source);
            String m = r.erreurs().stream().filter(d -> d.code().equals("S013")).map(Diagnostic::message).findFirst().orElse("rien");
            String[] dit = memeSens(m);
            if (m.equals("rien") || !(dit == null ? "" : dit[0]).equals(c[2]) || dit != null && !dit[1].equals(c[3])
                    || m.length() >= 600 || !m.contains("ais dépendre l'écriture d'une ligne")) {
                e.add("`" + c[1] + "` : " + r.diagnostics());
                continue;
            }
            if (dit != null) {
                Resultat suivi = Outils.compiler(c[0].replace("%s", c[1].replace(dit[1], dit[0])));
                if (!suivi.reussie() || suivi.avertissements().stream().anyMatch(d -> d.code().equals("S013"))) {
                    e.add("`" + dit[0] + "`, ce que dit le message, est refuse : " + suivi.diagnostics());
                }
            }
        }
        Verif.vrai(e.isEmpty(), e.size() + " ecart(s) :\n" + String.join("\n", e));
    }

    /** avec des noms de 63, le message reste sous 600 caractères, avec la forme acceptée ou sans elle. */
    public void testLaFormeAccepteeResteCourteAvecDesNomsDe63() {
        String par = "p" + "p".repeat(62);
        String chef = "c" + "c".repeat(62);
        String table = "M" + "m".repeat(62);
        for (String[] noms : new String[][] {{par, "chef", "Member"}, {"par", chef, "Member"}, {par, chef, "Member"}, {par, chef, table}}) {
            String source = MEMBRE.replace("%s", "par.chef").replace("chef", noms[1]).replaceAll("\\bpar\\b", noms[0])
                    .replace("Member", noms[2]);
            Resultat r = Outils.compiler(source);
            Verif.egal(1, r.erreurs().size(), "une erreur : " + r.diagnostics());
            String m = r.erreurs().get(0).message();
            Verif.vrai(m.length() < 600 && m.endsWith(" Calcul prudent : peut refuser à tort."), m.length() + " caracteres : " + m);
            String propose = "exists User(id == " + noms[0] + ", " + noms[1] + " == true)";
            Verif.vrai(memeSens(m) == null ? !m.contains("Forme acceptée") : memeSens(m)[0].equals(propose), "entiere ou absente : " + m);
        }
    }

    /**
     * les essais de la forme acceptée ont leur budget à eux, et chercher un conseil ne fait donc jamais un B008. Les
     * deux programmes se jugent en autant de pas ; seul le premier a une forme à essayer.
     */
    public void testLesEssaisDUnConseilNeCoutentRienAuBudgetDuProgramme() {
        List<Long> pas = new ArrayList<>();
        for (String chef : new String[] {"par.chef == true", "par.chef != false"}) {
            Journal journal = new Journal();
            Modele modele = new Resolveur(new AnalyseurSyntaxique("t.lg", MEMBRE.replace("%s", chef), journal).analyser(), journal)
                    .resoudre();
            new ControleDesRegles(modele, journal).verifier();
            BudgetDePreuve budget = new BudgetDePreuve(Long.MAX_VALUE);
            modele.preuve = budget;
            new S013AutoPromotion().verifier(modele, journal);
            Verif.vrai(modele.preuve == budget, "le budget du programme est remis en place");
            Verif.egal(1, journal.nbErreurs(), "un refus pour `" + chef + "`");
            Verif.egal(chef.endsWith("true"), journal.tries().toString().contains("Forme acceptée de même sens"), "le conseil : " + chef);
            pas.add(budget.fait());
        }
        Verif.egal(pas.get(0), pas.get(1), "le même compte");
    }

    /** T lit M(ok), qui s'écrit par N(v), qui s'écrit par K(a, c) ; K s'écrit si `a != c`. Trois sauts, aucun lien avec T. */
    private static String deTParUneDifference(String ecrireM, String ecrireN) {
        String[] fermees = {" access read when qui == me\n access write when ", "\n access delete when never\n}\n"};
        return "table User {\n id: Id\n access read when id == me\n" + REGLES_FERMEES
                + "table T {\n id: Id\n owner: Ref<User>\n ouvert: Bool\n ferme: Bool\n"
                + " access read when owner == me or exists M(t == this, qui == me, ok == true)\n" + REGLES_FERMEES
                + "table M {\n id: Id\n t: Ref<T>\n u: Ref<T>\n qui: Ref<User>\n ok: Bool\n b: Bool\n" + fermees[0] + ecrireM + fermees[1]
                + "table N {\n id: Id\n t: Ref<T>\n u: Ref<T>\n qui: Ref<User>\n v: Bool\n ok: Bool\n b: Bool\n" + fermees[0] + ecrireN
                + fermees[1]
                + "table K {\n id: Id\n t: Ref<T>\n qui: Ref<User>\n a: Bool\n c: Bool\n" + fermees[0] + "a != c" + fermees[1];
    }

    /** Une valeur de n opérandes environ, `ok or b or ok`, en morceaux de 60 au plus réunis par `and`. */
    private static String aRallonge(int n) {
        List<String> morceaux = new ArrayList<>();
        for (int reste = n; reste > 0; reste -= 60) {
            morceaux.add("(ok" + " or b or ok".repeat(Math.min(reste, 60) / 2) + ")");
        }
        return morceaux.size() == 1 ? morceaux.get(0) : "(" + String.join(" and ", morceaux) + ")";
    }

    /**
     * `ok == b` lu dans une ligne de M et `ok == b` lu dans une ligne de N ne sont pas la même valeur. Une expression
     * est nommée par sa structure et par la ligne d'où vient chacune de ses valeurs ; la même, lue deux fois dans une
     * ligne, reste égale à elle-même, dans tous les sens d'écriture, et une valeur que fixe la ligne visée aussi,
     * d'une table à l'autre.
     */
    public void testUneExpressionEstNommeeParLaLigneQuiLaLit() {
        String parN = "exists N(t == t, qui == me, v == (ok == b))";
        String k = "qui == me and exists K(t == t, qui == me, a == ";
        String[][] cas = {
            // {verdict, M s'ecrit, N s'ecrit}.
            {"refuse", parN, k + "v, c == (ok == b))"},
            {"refuse", parN, k + "v, c == (b == ok))"},
            {"refuse", "exists N(t == t, qui == me, v == (ok and b))", k + "v, c == (ok and b))"},
            {"refuse", "exists N(t == t, qui == me, v == (ok or not b))", k + "v, c == (ok or not b))"},
            {"refuse", "exists N(t == t, qui == me, v == (not b))", k + "v, c == (not b))"},
            {"refuse", "exists N(t == t, qui == me, v == (ok != t.ouvert))", k + "v, c == (ok != t.ouvert))"},
            // Une ligne de T que chacune choisit : pas la même.
            {"refuse", "exists N(t == t, qui == me, v == (u.ouvert == u.ferme))", k + "v, c == (u.ouvert == u.ferme))"},
            // La même ligne la lit deux fois : une seule valeur, dans l'un ou l'autre sens.
            {"rien", parN, k + "(ok == b), c == (ok == b))"},
            {"rien", parN, k + "(ok == b), c == (b == ok))"},
            {"rien", parN, k + "(ok and not b), c == (not b and ok))"},
            {"refuse", parN, k + "(ok == b), c == (ok != b))"},
            {"refuse", parN, k + "(ok and b), c == (ok or b))"},
            // Une valeur de la ligne visée, que M et N lisent tous deux : la même.
            {"rien", "exists N(t == t, qui == me, v == (t.ouvert == t.ferme))", k + "v, c == (t.ouvert == t.ferme))"},
            {"rien", "exists N(t == t, qui == me, v == (t.ouvert == t.ferme))", k + "v, c == (t.ferme == t.ouvert))"},
            // La valeur que N reçoit, comparée encore : (ok == b) == ferme, des deux côtés.
            {"rien", parN, k + "(v == t.ferme), c == (t.ferme == v))"},
            {"refuse", parN, k + "(v == t.ferme), c == (v == t.ouvert))"},
            // Un cercle : pour créer une ligne de N il en faut déjà une. La valeur qui passe d'un saut à l'autre n'y change rien.
            {"rien", parN, "exists N(t == t, qui == me, v == (ok == v), ok == (v != ok))"},
            {"refuse", parN, "exists N(t == t, qui == me, v == (ok == v), ok == (v != ok)) or v != ok"},
            // Un nom démesuré ne sert plus à prouver que deux valeurs sont la même : le refus, par prudence.
            {"rien", parN, k + aRallonge(3) + ", c == " + aRallonge(3) + ")"},
            {"refuse", parN, k + aRallonge(300) + ", c == " + aRallonge(300) + ")"},
        };
        List<String> e = new ArrayList<>();
        for (String[] c : cas) {
            String vu = verdict(deTParUneDifference(c[1], c[2]));
            if (!vu.equals(c[0])) {
                e.add("M s'ecrit `" + c[1] + "`, N s'ecrit `" + c[2] + "` : attendu " + c[0] + ", vu " + vu);
            }
        }
        List<String> un = Outils.codes(Outils.compiler(deTParUneDifference(cas[0][1], cas[0][2])));
        List<String> deux = Outils.codes(Outils.compiler(deTParUneDifference(cas[1][1], cas[1][2])));
        if (!un.equals(deux) || un.isEmpty()) {
            e.add("deux programmes de meme sens : " + un + " et " + deux);
        }
        Verif.vrai(e.isEmpty(), e.size() + " ecart(s) :\n" + String.join("\n", e));
    }

    /** Le message de S013 sur l'écriture de M, ou « rien ». */
    private static String surM(String source) {
        Resultat r = Outils.compiler(source);
        List<Diagnostic> l = new ArrayList<>(r.erreurs());
        l.addAll(r.avertissements());
        return l.stream().filter(d -> d.code().equals("S013")).map(Diagnostic::message)
                .filter(m -> m.startsWith("La règle `access write` de `M")).findFirst().orElse("rien");
    }

    /**
     * le message dit quoi écrire à la place, et ce qu'il dit d'écrire est accepté. Une habilitation par niveau (la
     * même valeur que la ligne), un autre utilisateur désigné : l'écriture dépend déjà d'une ligne que l'intrus ne
     * contrôle pas, le conseil ordinaire n'aide personne.
     */
    public void testLeMessageDitQuoiEcrireALaPlace() {
        String valeur = "Avoir la même valeur ne relie pas à la ligne : compare une référence (`exists N(t == t, qui == me)`).";
        String owner = "Avoir la même valeur ne relie pas à la ligne : compare une référence (`t.owner == me`).";
        String autre = "Qu'un autre soit désigné ne suffit pas : exige-le de l'utilisateur (`exists User(id == me, chef == true)`).";
        String controle = "ais dépendre l'écriture d'une ligne qu'il ne contrôle pas";
        String user = "table User {\n id: Id\n chef: Bool\n access read when connected\n" + REGLES_FERMEES;
        String lien = "exists M(t == this, qui == me)";
        String lire = "exists M(t == this, qui == me, ok == true)";
        String route = "route POST /m connected (t: Ref<T>, n: Ref<N>, ok: Bool) -> Ref<M> {\n return M.create { t: t, qui: me, par: me, "
                + "n: n, ok: ok }\n}\n";
        String[][] cas = {
            // {ce que M s'ecrit, le conseil, ce qui est accepté à la place}
            {"exists N(id == n, qui == me, niveau == t.niveau)", valeur, "exists N(t == t, qui == me)"},
            {"exists N(niveau == t.niveau, qui == me, id == n) and ok", valeur, "exists N(t == t, qui == me, niveau == t.niveau) and ok"},
            {"exists N(id == n, qui == me, ok == t.ouvert)", valeur, "exists N(id == n, qui == me, ok == t.ouvert, t == t)"},
            {"qui.chef == t.ouvert", owner, "exists N(t == t, qui == me)"},
            {"exists User(id == par, chef == true)", autre, "exists User(id == me, chef == true)"},
            {"par == me and exists User(id == t.owner, chef == true)", autre, "par == me and exists User(id == par, chef == true)"},
            {"qui == me", controle, "t.owner == me"},
            {"exists N(id == n, qui == me)", controle, "exists N(id == n, qui == me, t == t)"},
        };
        List<String> e = new ArrayList<>();
        for (String[] c : cas) {
            for (String[] forme : new String[][] {{lire, ""}, {lien, ""}, {lien, route}}) {
                String source = user + "table T {\n id: Id\n owner: Ref<User>\n ouvert: Bool\n niveau: Int<0..9>\n access read when "
                        + forme[0] + "\n" + REGLES_FERMEES
                        + "table M {\n id: Id\n t: Ref<T>\n qui: Ref<User>\n par: Ref<User>\n n: Ref<N>\n ok: Bool\n"
                        + " access read when always\n access write when @ECRIRE@\n access delete when never\n}\n"
                        + "table N {\n id: Id\n t: Ref<T>\n qui: Ref<User>\n ok: Bool\n niveau: Int<0..9>\n access read when always\n"
                        + REGLES_FERMEES + forme[1];
                String m = surM(source.replace("@ECRIRE@", c[0]));
                int conseils = 0;
                for (String s : new String[] {valeur, owner, autre, controle}) {
                    conseils += Outils.compter(m, s);
                }
                if (!c[1].equals(controle)) {
                    // ce que le message DIT, recopié à la place de la condition en cause, compile et suffit.
                    String dit = c[0].replaceFirst("(exists [A-Z][a-z]*\\([^)]*\\)|qui.chef == t.ouvert)", exemple(m));
                    Resultat suivi = Outils.compiler(source.replace("@ECRIRE@", dit));
                    if (!suivi.reussie() || !surM(source.replace("@ECRIRE@", dit)).equals("rien")) {
                        e.add("`" + dit + "`, ce que dit le message, est refuse : " + suivi.diagnostics());
                    }
                }
                if (!m.contains(c[1]) || conseils != 1) {
                    e.add("`" + c[0] + "`, " + forme[0] + ", route " + !forme[1].isEmpty() + " : " + m);
                }
                Resultat bon = Outils.compiler(source.replace("@ECRIRE@", c[2]));
                if (!bon.reussie() || !surM(source.replace("@ECRIRE@", c[2])).equals("rien")) {
                    e.add("`" + c[2] + "` devait etre accepte sans un mot : " + bon.diagnostics());
                }
            }
        }
        Verif.vrai(e.isEmpty(), e.size() + " ecart(s) :\n" + String.join("\n", e));
    }

    /** L'exemple que donne un message de S013, entre accents graves et entre parenthèses, ou "". */
    private static String exemple(String message) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\(`([^`]*)`\\)\\. Calcul prudent").matcher(message);
        return m.find() ? m.group(1) : "";
    }

    /** l'exemple porte les noms du programme, quels qu'ils soient ; sans les champs qu'il faut, il se tait. */
    public void testLExempleDuConseilPorteLesNomsDuProgramme() {
        String[][] cas = {
            // {champs de N, M se lit par, M s'ecrit, l'exemple}
            {"dossier: Ref<Dossier>\n membre: Ref<User>", "sujet == this, lui == me", "exists N(id == n, membre == me, niveau == sujet.niveau)",
                "exists N(dossier == sujet, membre == me)"},
            {"dossier: Ref<Dossier>\n membre: Ref<User>", "lui == me, sujet == this", "lui.chef == sujet.ouvert", "sujet.auteur == me"},
            // N ne cite pas la table visée : rien à proposer.
            {"dossier: Ref<N>\n membre: Ref<User>", "sujet == this, lui == me", "exists N(id == n, membre == me, niveau == sujet.niveau)", ""},
            // Le lien du lecteur passe par une troisième table : c'est elle qu'il faut comparer.
            {"dossier: Ref<Classeur>\n membre: Ref<User>", "classeur == classeur, lui == me",
                "exists N(id == n, membre == me, niveau == classeur.niveau)", "exists N(dossier == classeur, membre == me)"},
            {"dossier: Ref<Dossier>\n membre: Ref<User>", "sujet == this, lui == me", "exists User(cle == autre, chef == true, sage == true)",
                "exists User(cle == me, chef == true)"},
        };
        for (String[] c : cas) {
            String source = "table User {\n cle: Id\n chef: Bool\n sage: Bool\n access read when connected\n" + REGLES_FERMEES
                    + "table Classeur {\n id: Id\n niveau: Int<0..9>\n access read when connected\n" + REGLES_FERMEES
                    + "table Dossier {\n id: Id\n auteur: Ref<User>\n classeur: Ref<Classeur>\n ouvert: Bool\n niveau: Int<0..9>\n"
                    + " access read when exists M(" + c[1] + ")\n" + REGLES_FERMEES
                    + "table M {\n id: Id\n classeur: Ref<Classeur>\n sujet: Ref<Dossier>\n lui: Ref<User>\n autre: Ref<User>\n n: Ref<N>\n"
                    + " access read when always\n access write when @ECRIRE@\n access delete when never\n}\n"
                    + "table N {\n id: Id\n " + c[0] + "\n niveau: Int<0..9>\n access read when always\n" + REGLES_FERMEES;
            String m = surM(source.replace("@ECRIRE@", c[2]));
            Verif.egal(c[3], exemple(m), "l'exemple, pour `" + c[2] + "` : " + m);
            if (!c[3].isEmpty()) {
                Outils.accepte(source.replace("@ECRIRE@", c[3]));
                Verif.egal("rien", surM(source.replace("@ECRIRE@", c[3])), "l'exemple suffit");
            }
        }
    }

    /** Les trois messages (la valeur, la route, l'avertissement), avec ces conseils et des noms de 63 : sous 600 caractères. */
    public void testLesConseilsRestentCourtsAvecDesNomsDe63() {
        String t = "T" + "t".repeat(62);
        String m = "M" + "m".repeat(62);
        String ok = "o" + "o".repeat(62);
        for (String ecrire : new String[] {"exists N(id == n, qui == me, niveau == t.niveau)", "exists User(id == par, chef == true)"}) {
            for (String[] forme : new String[][] {{", " + ok + " == true", "", ""}, {"", "", ""},
                {", " + ok + " == true", "", " t" + "t".repeat(62) + ": Ref<" + t + ">\n"},
                {"", "route POST /m connected (t: Ref<" + t + ">, n: Ref<N>, ok: Bool) -> Ref<" + m + "> {\n return " + m
                        + ".create { t: t, qui: me, par: me, n: n, " + ok + ": ok }\n}\n", ""}}) {
                String lire = "exists " + m + "(t == this, qui == me" + forme[0] + ")\n";
                String vu = surM("table User {\n id: Id\n chef: Bool\n access read when connected\n" + REGLES_FERMEES
                        + "table " + t + " {\n id: Id\n niveau: Int<0..9>\n access read when " + lire + " access write when " + lire
                        + " access delete when " + lire + "}\n" + "table " + m + " {\n id: Id\n t: Ref<" + t + ">\n qui: Ref<User>\n"
                        + " par: Ref<User>\n n: Ref<N>\n " + ok + ": Bool\n access read when always\n access write when " + ecrire
                        + "\n access delete when never\n}\ntable N {\n id: Id\n qui: Ref<User>\n niveau: Int<0..9>\n" + forme[2]
                        + " access read when qui == me\n" + REGLES_FERMEES + forme[1]);
                Verif.vrai(vu.length() > 500 && vu.length() < 600, vu.length() + " caracteres : " + vu);
            }
        }
    }

    /**
     * « Plus de 4 sauts tenus pour possibles » : une chaîne d'écritures dont la dernière est fermée. Au cinquième saut, il
     * regarde encore si la table s'écrit (la sixième : non), sans plus juger la condition (la septième n'est pas vue).
     */
    public void testAuDelaDeQuatreSautsUneEcritureEstTenuePourPossible() {
        List<String> vus = new ArrayList<>();
        for (int sauts = 1; sauts <= 7; sauts++) {
            StringBuilder b = new StringBuilder("table User {\n id: Id\n access read when id == me\n" + REGLES_FERMEES
                    + "table T {\n id: Id\n access read when exists K1(t == this, qui == me)\n" + REGLES_FERMEES);
            for (int k = 1; k <= sauts; k++) {
                b.append("table K").append(k).append(" {\n id: Id\n t: Ref<T>\n qui: Ref<User>\n access read when always\n"
                        + " access write when ").append(k == sauts ? "never" : "exists K" + (k + 1) + "(t == t, qui == me)")
                        .append("\n access delete when never\n}\n");
            }
            vus.add(sauts + " " + verdict(b.toString()));
        }
        Verif.egal(List.of("1 rien", "2 rien", "3 rien", "4 rien", "5 rien", "6 rien", "7 averti"), vus,
                "la derniere table de la chaine ne s'ecrit pas : il le voit jusqu'a la sixieme");
    }

    /** `exists A(qui == me, x == ..., xx == ...)`, où A est la table de ce rang ; un nom y commence par l'autre, exprès. */
    private record Citation(int table, String x, String y) {
    }

    /** Une règle d'écriture, à cette ligne du source ; sans citation, elle est fermée. */
    private record Ecriture(int ligne, List<Citation> citations) {
    }

    /** La valeur `x`, `xx` ou `x.s`, lue dans une ligne où `x` et `xx` portent ces noms. */
    private static String lue(String valeur, String x, String y) {
        return valeur.equals("xx") ? y : valeur.replaceFirst("^x", x);
    }

    /**
     * La ligne de la première règle qui laisse l'intrus faire exister A(qui = lui, x, y), ou 0 : la définition même de S013
     * sur ces tables, récrite sans mémoire. Un problème en cours au-dessus de lui-même répond non ; au cinquième saut, la
     * première règle qui n'est pas fermée est tenue pour possible.
     */
    private static int accusee(List<List<Ecriture>> tables, int table, String x, String y, int saut, List<String> enCours) {
        String ici = table + " " + x + " " + y;
        if (saut <= 4 && enCours.contains(ici)) {
            return 0;
        }
        enCours.add(ici);
        int vue = 0;
        for (Ecriture e : tables.get(table)) {
            if (vue == 0 && !e.citations().isEmpty() && (saut > 4 || laisse(tables, e, x, y, saut, enCours))) {
                vue = e.ligne();
            }
        }
        enCours.remove(enCours.size() - 1);
        return vue;
    }

    /** Cette règle laisse-t-elle l'intrus écrire la ligne (x, y) : chaque ligne qu'elle cite, peut-il la faire exister ? */
    private static boolean laisse(List<List<Ecriture>> tables, Ecriture e, String x, String y, int saut, List<String> enCours) {
        return e.citations().stream().allMatch(c -> accusee(tables, c.table(), lue(c.x(), x, y), lue(c.y(), x, y), saut + 1,
                enCours) != 0);
    }

    /**
     * La première règle qui le laisse MODIFIER une ligne de cette table, dont une règle lit `x` ou `xx` : vraie de la ligne
     * d'avant. Celle d'après a les références qu'il veut : toujours possible.
     */
    private static int modifiee(List<List<Ecriture>> tables, int table) {
        return tables.get(table).stream().filter(e -> !e.citations().isEmpty() && laisse(tables, e, "x", "xx", 0, new ArrayList<>()))
                .mapToInt(Ecriture::ligne).findFirst().orElse(0);
    }

    /**
     * S013 retient ses réponses (constat C01), et une réponse dépend du chemin qui y mène : les cercles, la profondeur, les
     * noms des données. Des tables qui s'ouvrent les unes les autres en rond : les règles qu'il accuse sont celles que
     * trouve le même calcul sans mémoire.
     */
    public void testLaMemoireDeS013NeChangeAucuneReponse() {
        Random g = new Random(20261223L);
        String[] valeurs = {"x", "x", "x", "xx", "xx", "x.s"};
        List<String> ecarts = new ArrayList<>();
        int accusees = 0;
        for (int essai = 0; essai < 500; essai++) {
            int n = 2 + g.nextInt(4);
            StringBuilder b = new StringBuilder("table User {\n id: Id\n access read when id == me\n" + REGLES_FERMEES
                    + "table T {\n id: Id\n s: Ref<T>\n access read when exists A0(qui == me, x == this, xx == s)\n" + REGLES_FERMEES);
            List<List<Ecriture>> tables = new ArrayList<>();
            for (int t = 0; t < n; t++) {
                List<Ecriture> regles = new ArrayList<>();
                b.append("table A").append(t).append(" {\n id: Id\n qui: Ref<User>\n x: Ref<T>\n xx: Ref<T>\n access read when always\n"
                        + " access delete when never\n");
                for (int k = g.nextInt(3); k >= 0; k--) {
                    List<Citation> citations = new ArrayList<>();
                    for (int c = g.nextInt(7); c > 0; c = c > 2 ? c - 3 : 0) {
                        citations.add(new Citation(g.nextInt(n), valeurs[g.nextInt(6)], valeurs[g.nextInt(6)]));
                    }
                    b.append(regles.isEmpty() ? "" : "extend A" + t + " {\n").append(" access write when ");
                    regles.add(new Ecriture(Outils.compter(b.toString(), "\n") + 1, citations));
                    b.append(citations.isEmpty() ? "never" : String.join(" and ", citations.stream().map(c -> "exists A"
                            + c.table() + "(qui == me, x == " + c.x() + ", xx == " + c.y() + ")").toList())).append("\n}\n");
                }
                tables.add(regles);
            }
            TreeSet<Integer> attendues = new TreeSet<>(List.of(accusee(tables, 0, "this", "this.s", 0, new ArrayList<>())));
            for (int t = 0; t < n; t++) {
                for (Ecriture e : tables.get(t)) {
                    for (Citation c : e.citations()) {
                        attendues.add(modifiee(tables, t));
                        attendues.add(accusee(tables, c.table(), lue(c.x(), "x", "xx"), lue(c.y(), "x", "xx"), 0, new ArrayList<>()));
                    }
                }
            }
            attendues.remove(0);
            accusees += attendues.size();
            TreeSet<Integer> vues = new TreeSet<>();
            for (Diagnostic d : Outils.compiler(b.toString()).diagnostics()) {
                if (d.code().equals("S013")) {
                    vues.add(d.position().ligne());
                } else if (d.estErreur()) {
                    ecarts.add("un autre refus : " + d);
                }
            }
            if (!vues.equals(attendues)) {
                ecarts.add("lignes attendues " + attendues + ", vues " + vues + " :\n" + b);
            }
        }
        Verif.vrai(accusees > 500, "des regles sont accusees : " + accusees);
        Verif.vrai(ecarts.isEmpty(), ecarts.size() + " ecart(s), dont : " + (ecarts.isEmpty() ? "" : ecarts.get(0)));
    }

    /**
     * Le constat C01 : k `exists` par règle coûtaient de l'ordre de k^5 (43 s pour un source de 5 Ko). Borné par un COMPTE,
     * celui des conditions jugées : il est le même sur un PC chargé.
     */
    public void testLeTravailDeS013ResteBorne() {
        // Du plus petit au plus gros : sans mémoire, le premier dépasse déjà, et les suivants ne finiraient pas.
        borne("8 `exists` par regle, 6 tables en chaine", enChaine(6, 8, 1), 5_000);
        borne("4 `exists` ecrits deux fois, 6 tables en chaine", enChaine(6, 4, 2), 5_000);
        borne("9 tables qui se citent toutes", enRond(8, 1), 50_000);
        borne("5 tables qui se citent toutes, deux fois", enRond(4, 2), 10_000);
        borne("15 `exists` par regle, 6 tables en chaine", enChaine(6, 15, 1), 10_000);
        borne("4 `exists` ecrits 25 fois, 6 tables en chaine", enChaine(6, 4, 25), 150_000);
        borne("13 tables qui se citent toutes", enRond(12, 1), 250_000);
    }

    private static void borne(String forme, String source, long plafond) {
        long n = jugees(source);
        Verif.vrai(n > 100 && n <= plafond, forme + " : " + n + " conditions jugees, " + plafond + " au plus");
    }

    private static long jugees(String source) {
        Journal journal = new Journal();
        Modele modele = new Resolveur(new AnalyseurSyntaxique("t.lg", source, journal).analyser(), journal).resoudre();
        modele.preuve = new BudgetDePreuve(Long.MAX_VALUE); // ici, le compte des conditions seules : le budget a ses essais (TestsBudget)
        new ControleDesRegles(modele, journal).verifier();
        return new S013AutoPromotion().conditionsJugees(modele);
    }

    /** n tables en chaîne ; chaque règle d'écriture demande une ligne de la suivante, par k références, `fois` fois. */
    private static String enChaine(int n, int k, int fois) {
        StringBuilder b = new StringBuilder("table T {\n id: Id\n a: Ref<A0>\n access read when exists A0(id == a, v == true)\n" + REGLES_FERMEES);
        for (int t = 0; t < n; t++) {
            List<String> l = new ArrayList<>();
            b.append("table A").append(t).append(" {\n id: Id\n v: Bool\n");
            for (int j = 0; j < k * fois && t < n - 1; j++) {
                b.append(j < k ? " r" + j + ": Ref<A" + (t + 1) + ">\n" : "");
                l.add("exists A" + (t + 1) + "(id == r" + j % k + ", v == true)");
            }
            b.append(" access read when always\n access write when ").append(l.isEmpty() ? "never" : String.join(" or ", l)).append("\n access delete when never\n}\n");
        }
        return b.toString();
    }

    /** k + 1 tables ; l'écriture de chacune demande une ligne d'une des k autres. */
    private static String enRond(int k, int fois) {
        StringBuilder b = new StringBuilder("table T {\n id: Id\n access read when exists A0(t == this, v == true)\n" + REGLES_FERMEES);
        for (int t = 0; t <= k; t++) {
            List<String> l = new ArrayList<>();
            for (int j = 0; j < (k + 1) * fois; j++) {
                if (j % (k + 1) != t) {
                    l.add("exists A" + j % (k + 1) + "(t == t, v == true)");
                }
            }
            b.append("table A").append(t).append(" {\n id: Id\n t: Ref<T>\n v: Bool\n access read when always\n access write when ")
                    .append(String.join(" or ", l)).append("\n access delete when never\n}\n");
        }
        return b.toString();
    }
}
