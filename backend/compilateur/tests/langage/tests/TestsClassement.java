package langage.tests;

import static langage.tests.Outils.LIGNE_REGLE;
import static langage.tests.Outils.accepte;
import static langage.tests.Outils.refuseSeul;
import static langage.tests.Outils.regle;

import java.util.List;

import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;

/**
 * Le classement des règles par table de vérité (voir Ouverture) : à qui une règle s'ouvre-t-elle ?
 *
 * Chaque test ci-dessous essaie une écriture détournée de « tout le monde ».
 */
public final class TestsClassement {

    private static List<String> avertissements(Resultat r) {
        return r.avertissements().stream().map(d -> d.code() + "@" + d.position().ligne()).toList();
    }

    /** regle() avec deux champs de plus (flag2, title2) à la place de `other`. */
    private static String regle2(String condition) {
        return regle(condition).replace(" other: Ref<T>\n", " flag2: Bool\n title2: Text<1..9>\n");
    }

    /** Ligne de la règle de lecture dans regle2(). */
    private static final int LIGNE2 = LIGNE_REGLE + 1;

    // ------------------------------------------------------------------ tautologies

    public void testUneTautologieEstRefuseeMemeQuandElleMentionneMe() {
        String[] conditions = {
            "owner == me or flag or not flag",
            "flag or owner == me or not flag",
            "owner == me or flag == true or flag == false",
            "owner == me or flag != false or flag != true",
            "owner == me or not (flag and not flag)",
            "(owner == me or flag) or (owner == me or not flag)",
            "(owner == me and flag) or not flag or flag",
            // Deux booléens comparés : `a == b` est le contraire de `a != b`.
            "owner == me or flag == flag2 or flag != flag2",
            "owner == me or flag2 == flag or flag != flag2",
            "owner == me or (flag and flag2) or (flag and not flag2) or (not flag and flag2) or (not flag and not flag2)",
            // Deux valeurs comparées dans les deux sens : c'est la même condition.
            "owner == me or title == title2 or title != title2",
            "owner == me or title2 == title or title != title2",
            "owner == me or not (title == title2) or title2 == title",
            // Un booléen comparé à une constante est ce booléen, ou son contraire.
            "owner == me or flag == false or true == flag",
        };
        for (String condition : conditions) {
            Resultat r = refuseSeul(regle2(condition), Codes.CONDITION_CONSTANTE, LIGNE2);
            Verif.contient(r.erreurs().get(0).message(), "oui dans tous les cas", "le message dit que la règle dit toujours oui");
        }
        // Une valeur comparée à elle-même : refusée aussi, par le contrôle direct ou par la table de vérité.
        for (String condition : new String[] {"owner == me or flag == flag", "owner == me or n == n", "owner == me or this == this",
            "owner == me or id == this", "owner == me or this == id", "owner == me or (flag == true) == flag"}) {
            refuseSeul(regle2(condition), Codes.CONDITION_CONSTANTE, LIGNE2);
        }
    }

    public void testUneContradictionEstRefuseeAussi() {
        for (String condition : new String[] {"flag and not flag", "owner == me and flag and not flag", "flag == true and flag == false",
            "not (flag or not flag)", "owner == me and title == title2 and title2 != title"}) {
            Resultat r = refuseSeul(regle2(condition), Codes.CONDITION_CONSTANTE, LIGNE2);
            Verif.contient(r.erreurs().get(0).message(), "non dans tous les cas", "le message dit que la règle dit toujours non");
        }
        refuseSeul(regle2("flag != flag"), Codes.CONDITION_CONSTANTE, LIGNE2);
    }

    public void testReuniesParExtendDeuxReglesPeuventDireToujoursOui() {
        // Aucune des deux n'est une tautologie ; ensemble, elles ouvrent tout.
        String source = regle2("owner == me or flag") + "extend T {\n access read when not flag\n}\n";
        Resultat r = refuseSeul(source, Codes.CONDITION_CONSTANTE, 22);
        Verif.contient(r.erreurs().get(0).message(), "réunies", "le message parle des règles réunies");
        // Dans un même extend, ou dans deux.
        source = regle2("owner == me") + "extend T {\n access read when flag == flag2\n access read when flag != flag2\n}\n";
        refuseSeul(source, Codes.CONDITION_CONSTANTE, 23);
        source = regle2("owner == me") + "extend T {\n access read when flag\n}\nextend T {\n access read when not flag\n}\n";
        refuseSeul(source, Codes.CONDITION_CONSTANTE, 25);
        // Témoin : deux règles qui ne couvrent pas tous les cas sont acceptées (avec leur avertissement).
        r = accepte(regle2("owner == me or flag") + "extend T {\n access read when not flag2\n}\n");
        Verif.egal(List.of("S002@" + LIGNE2, "S002@22"), avertissements(r), "deux règles ouvertes, deux avertissements");
        // Une opération n'en ferme pas une autre : read `flag`, write `not flag` ne font pas une tautologie.
        accepte(regle2("flag").replace("access write when never", "access write when not flag and owner == me"));
    }

    // ------------------------------------------------------------------ le classement exact

    public void testOuverteSansUtilisateurAvertitMemeAvecMe() {
        String[] ouvertes = {"flag", "flag or owner == me", "owner == me or not flag", "flag and (owner == me or flag2)",
            "(flag or owner == me) and (flag2 or owner == me)", "owner == me or (flag and not flag2)", "title == title2",
            "owner == me or title != title2", "flag == flag2", "(owner == me and flag) or (not flag and flag2)"};
        for (String condition : ouvertes) {
            Resultat r = accepte(regle2(condition));
            Verif.egal(List.of("S002@" + LIGNE2), avertissements(r), "ouverte sans utilisateur : " + condition);
            Verif.contient(r.rapport(), "- Classe : ouverte sans utilisateur : elle peut dire oui à quelqu'un qui n'est pas connecté",
                    "classée dans le rapport : " + condition);
        }
    }

    public void testExigeLUtilisateurSansFauxAvertissement() {
        // La table de vérité voit ce qu'une lecture rapide ne voit pas : ces règles sont fausses dès que
        // toutes leurs conditions sur `me` sont fausses.
        String[] fermees = {"owner == me", "me == owner", "flag and owner == me", "owner == me and (flag or flag2)",
            "(flag or owner == me) and (not flag or owner == me)", "(flag and owner == me) or (not flag and owner == me)",
            "owner == me and title == title2", "(owner == me or flag) and owner == me"};
        for (String condition : fermees) {
            Resultat r = accepte(regle2(condition));
            Verif.egal(List.of(), avertissements(r), "exige l'utilisateur : " + condition);
            Verif.contient(r.rapport(), "- Classe : exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté",
                    "classée dans le rapport : " + condition);
        }
    }

    public void testUnExistsCompteCommeUneCondition() {
        String lien = "table Lien {\n id: Id\n t: Ref<T>\n u: Ref<User>\n access read when u == me\n access write when never\n"
                + " access delete when never\n}\n";
        // Avec `me` dedans : exige l'utilisateur. Sans : ouvert à qui n'est pas connecté.
        Verif.egal(List.of(), avertissements(accepte(regle2("exists Lien(t == this, u == me)") + lien)), "exists avec me");
        Verif.egal(List.of("S002@" + LIGNE2), avertissements(accepte(regle2("exists Lien(t == this)") + lien)), "exists sans me");
        Verif.egal(List.of("S002@" + LIGNE2), avertissements(accepte(regle2("owner == me or exists Lien(t == this)") + lien)),
                "exists sans me, à côté de me");
        // Le même exists écrit deux fois, dans un ordre différent, est la même condition.
        refuseSeul(regle2("flag or exists Lien(t == this, u == me) or not flag") + lien, Codes.CONDITION_CONSTANTE, LIGNE2);
        accepte(regle2("exists Lien(t == this, u == me) or exists Lien(u == me, t == this)") + lien);
    }

    public void testLaPhraseDuRapportSuitLaClasse() {
        Resultat r = accepte(regle2("flag or owner == me"));
        Verif.contient(r.rapport(), "- Classe de la règle finale : ouverte sans utilisateur", "règle finale classée");
        Verif.vrai(!r.rapport().contains("dépend de l'utilisateur connecté"), "l'ancienne mention fausse a disparu");
        Verif.contient(r.avertissements().get(0).message(), "peut dire oui sans utilisateur connecté", "l'avertissement est exact");
        // La classe finale est celle de la règle la plus ouverte.
        r = accepte(regle2("owner == me") + "extend T {\n access read when flag\n}\n");
        Verif.contient(r.rapport(), "- Classe de la règle finale : ouverte sans utilisateur", "un extend ouvert ouvre la règle finale");
        r = accepte(regle2("owner == me") + "extend T {\n access read when flag and owner == me\n}\n");
        Verif.contient(r.rapport(), "- Classe de la règle finale : exige l'utilisateur", "deux règles fermées : fermée");
        r = accepte(regle2("never"));
        Verif.contient(r.rapport(), "- Classe de la règle finale : fermée à tous (`never`).", "never");
    }

    // ------------------------------------------------------------------ vérités par construction (T015)

    public void testUneReferenceCompareeALaCleDeSaCible() {
        // `owner.id == owner` : la clé de la ligne que `owner` désigne, c'est `owner`. Toujours vrai.
        refuseSeul(regle2("owner.id == owner"), Codes.CONDITION_CONSTANTE, LIGNE2);
        refuseSeul(regle2("owner == owner.id"), Codes.CONDITION_CONSTANTE, LIGNE2);
        refuseSeul(regle2("owner == me or owner.id == owner"), Codes.CONDITION_CONSTANTE, LIGNE2);
        refuseSeul(regle2("owner == me or owner.id != owner or flag"), Codes.CONDITION_CONSTANTE, LIGNE2);
        // Écrit en deux fois, c'est la même condition : `owner.id == me` vaut `owner == me`.
        // Vue comme une tautologie (T015) parce que les deux écritures sont une seule condition ; S005 s'ajoute pour le `not`.
        Verif.egal(java.util.Set.of("T015@" + LIGNE2, "S005@" + LIGNE2), java.util.Set.copyOf(Outils.codes(
                Outils.compiler(regle2("flag or owner.id == me or not (owner == me)")))), "owner.id == me est owner == me");
        Verif.egal(List.of(), avertissements(accepte(regle2("owner.id == me"))), "owner.id == me exige l'utilisateur");
        Verif.egal(List.of(), avertissements(accepte(regle2("flag and me == owner.id"))), "dans les deux sens");
    }

    public void testUnExistsVraiParLaCleEtrangere() {
        // La ligne que `owner` désigne existe toujours : la base le garantit.
        refuseSeul(regle2("exists User(id == owner)"), Codes.CONDITION_CONSTANTE, LIGNE2);
        refuseSeul(regle2("owner == me or exists User(id == owner)"), Codes.CONDITION_CONSTANTE, LIGNE2);
        refuseSeul(regle2("exists User(id == owner, id == owner)"), Codes.CONDITION_CONSTANTE, LIGNE2);
        refuseSeul(regle2("exists User(id == owner.id)"), Codes.CONDITION_CONSTANTE, LIGNE2);
        // La ligne elle-même existe : en écriture ou en suppression (en lecture, c'est déjà un cycle S006).
        refuseSeul(regle2("never").replace("access write when never", "access write when owner == me or exists T(id == this)"),
                Codes.CONDITION_CONSTANTE, LIGNE2 + 1);
        refuseSeul(regle2("never").replace("never\n access delete when never", "never\n access delete when exists T(id == id)"),
                Codes.CONDITION_CONSTANTE, LIGNE2 + 2);
        // Témoin : avec une vraie condition de plus, l'exists par la clé veut dire quelque chose.
        String user = Outils.USER.replace(" id: Id\n", " id: Id\n ok: Bool\n");
        accepte(regle2("exists User(id == owner, ok == true) and owner == me").replace(Outils.USER, user));
    }

    // ------------------------------------------------------------------ borne (B005)

    private static String beaucoup(int champs, String jointure) {
        StringBuilder sb = new StringBuilder(Outils.USER + "table T {\n id: Id\n owner: Ref<User>\n");
        StringBuilder condition = new StringBuilder("owner == me");
        for (int k = 1; k <= champs; k++) {
            sb.append(" f").append(k).append(": Bool\n");
            condition.append(jointure).append("f").append(k);
        }
        return sb + " access read when " + condition + "\n access write when never\n access delete when never\n}\n";
    }

    public void testAuDelaDeSeizeConditionsLaRegleEstRefusee() {
        // owner == me plus 15 champs : 16 conditions, la limite.
        int max = Limites.MAX_ATOMES;
        Verif.egal(List.of(), avertissements(accepte(beaucoup(max - 1, " and "))), "16 conditions liées par and : exige l'utilisateur");
        Verif.egal(1, accepte(beaucoup(max - 1, " or ")).avertissements().size(), "16 conditions liées par or : ouverte");
        Resultat r = refuseSeul(beaucoup(max, " or "), Codes.REGLE_TROP_COMPLEXE, 10 + max);
        Verif.contient(r.erreurs().get(0).message(), "plus de 16 conditions", "le message donne la borne");
        // La même condition répétée cent fois ne compte qu'une fois.
        accepte(regle2("flag" + " or flag".repeat(Limites.MAX_OPERANDES - 1)));
        // Réunies par extend, les règles sont bornées ensemble.
        String moitie = beaucoup(max - 1, " or ");
        String source = moitie + "extend T {\n access read when f1 and f2\n}\n";
        accepte(source);
        source = moitie.replace(" f1: Bool\n", " f1: Bool\n g1: Bool\n g2: Bool\n") + "extend T {\n access read when g1 and g2\n}\n";
        refuseSeul(source, Codes.REGLE_TROP_COMPLEXE, 9 + max + 7);
    }

    public void testLaTableDeVeriteResteRapide() {
        // Cent règles de seize conditions chacune, dans des extend : chaque règle est jugée, puis toutes réunies.
        StringBuilder sb = new StringBuilder(beaucoup(Limites.MAX_ATOMES - 1, " and "));
        String condition = sb.substring(sb.lastIndexOf("access read when ") + 17, sb.lastIndexOf("\n access write"));
        for (int k = 0; k < 99; k++) {
            sb.append("extend T {\n access read when ").append(condition).append("\n}\n");
        }
        long debut = System.nanoTime();
        accepte(sb.toString());
        long millis = (System.nanoTime() - debut) / 1_000_000;
        Verif.vrai(millis < 5_000, "cent règles de seize conditions jugées en " + millis + " ms");
    }
}
