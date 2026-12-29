package langage.securite;

import java.util.List;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Ouverture;
import langage.syntaxe.Arbre.Connecte;
import langage.syntaxe.Arbre.Operation;

/**
 * `connected` veut dire « n'importe quel utilisateur connecté » : c'est la seule façon de
 * l'écrire, et elle est toujours signalée (S011). Sur la lecture d'une table qui porte un
 * champ `personal`, un second avertissement le dit en clair (S012) : tous les utilisateurs
 * liront cette donnée personnelle.
 *
 * Ailleurs (écriture, suppression, table sans champ `personal`), et pour les seuls utilisateurs désignés
 * (`moderator == true`), rien ne change : S011, et S012 en lecture d'une table personnelle.
 */
public final class S011ToutConnecte implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S011_TOUT_CONNECTE;
    }

    @Override
    public String verifie() {
        return "avertit pour chaque règle `when connected`, et pour chaque règle qui laisse passer, quelle que soit "
                + "la ligne, tout utilisateur qui remplit une condition sur lui-même (`exists User(id == me, ...)` sans "
                + "lien avec la ligne) (S011) ; une seconde fois (S012) quand c'est la lecture d'une table qui porte un "
                + "champ `personal` ; le message dit qui passe : tout utilisateur connecté (condition remplie dès l'inscription, "
                + "`banned == false`) ou seulement les utilisateurs désignés (un champ d'autorité à `true`, `moderator == true`). "
                + "En lecture d'une table qui porte un champ `personal`, la forme déguisée qui laisse passer tout utilisateur "
                + "connecté (`banned == false`), seule ou réunie par `extend`, n'avertit pas : elle est refusée (S010)";
    }

    @Override
    public String neVoitPas() {
        return "qui peut devenir un utilisateur connecté : si l'inscription est libre, `connected` vaut presque `always`";
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        java.util.Set<String> autorite = new java.util.TreeSet<>();
        for (InfoChamp c : S009ChampDAutorite.champsDAutorite(modele).keySet()) {
            autorite.add(c.nom());
        }
        for (InfoTable table : modele.tables.values()) {
            InfoChamp personnel = S010PersonnelOuvert.champPersonnel(table);
            // une lecture de cette table déjà refusée par S010, ici ; les règles réunies ne sont alors pas rejugées.
            boolean refusee = false;
            for (InfoRegle r : table.regles) {
                if (r.classe != Ouverture.Classe.CONNECTE) {
                    continue;
                }
                modele.preuve.regle(r.regle.pos());
                if (r.regle.condition() instanceof Connecte) {
                    journal.avertissement(code(), r.regle.pos(), "La règle `access " + r.regle.operation().motCle.texte
                            + "` de la table " + Echappement.nom(table.nom()) + " laisse passer tout utilisateur connecté "
                            + "(`connected`), quel qu'il soit et quelle que soit la ligne. Vérifie que c'est voulu.");
                    if (personnel != null && r.regle.operation() == Operation.READ) {
                        s012(journal, table, personnel, r, null);
                    }
                } else {
                    Ouverture.Portee portee = Ouverture.portee(modele, table, List.of(r.regle.condition()), autorite);
                    if (personnel != null && r.regle.operation() == Operation.READ && portee.ordinaire()) {
                        journal.erreur(Codes.S010_PERSONNEL_OUVERT, r.regle.pos(), "La table " + Echappement.nom(table.nom())
                                + " porte un champ `personal` (" + Echappement.nom(personnel.nom()) + ") : cette règle de "
                                + "lecture laisse passer " + deguise(portee) + refusD74());
                        refusee = true;
                        continue;
                    }
                    journal.avertissement(code(), r.regle.pos(), "La règle `access " + r.regle.operation().motCle.texte
                            + "` de la table " + Echappement.nom(table.nom()) + " laisse passer " + qui(portee, modele)
                            + " Vérifie que c'est voulu ; pour la limiter à certaines lignes, ajoute une condition sur la ligne.");
                    if (personnel != null && r.regle.operation() == Operation.READ) {
                        s012(journal, table, personnel, r, portee);
                    }
                }
            }
            // Aucune règle seule ne l'est ; réunies, elles le sont.
            for (Operation operation : Operation.values()) {
                if (table.classeReunie.get(operation) != Ouverture.Classe.CONNECTE) {
                    continue;
                }
                List<InfoRegle> regles = table.regles(operation);
                boolean dejaDit = false;
                // Ce qui est déjà dit pour la lecture personnelle : `connected` en clair (S011, S012), une lecture ouverte
                // sans utilisateur (S010, erreur), ou une forme déguisée déjà refusée ici.
                boolean ditEnClair = refusee;
                for (InfoRegle r : regles) {
                    dejaDit |= r.classe == Ouverture.Classe.CONNECTE || r.classe == Ouverture.Classe.TOUJOURS
                            || r.classe == Ouverture.Classe.OUVERTE_SANS_UTILISATEUR;
                    ditEnClair |= r.regle.condition() instanceof Connecte || r.classe == Ouverture.Classe.TOUJOURS
                            || r.classe == Ouverture.Classe.OUVERTE_SANS_UTILISATEUR;
                }
                boolean lecturePersonnelle = personnel != null && operation == Operation.READ;
                if (dejaDit && !(lecturePersonnelle && !ditEnClair)) {
                    continue;
                }
                InfoRegle derniere = regles.get(regles.size() - 1);
                modele.preuve.regle(derniere.regle.pos());
                List<langage.syntaxe.Arbre.Expr> conditions = new java.util.ArrayList<>();
                for (InfoRegle r : regles) {
                    conditions.add(r.regle.condition());
                }
                Ouverture.Portee portee = Ouverture.portee(modele, table, conditions, autorite);
                if (lecturePersonnelle && portee.ordinaire()) {
                    // coupée en plusieurs règles, la forme déguisée est refusée de même. Une règle des seuls utilisateurs désignés
                    // (`moderator == true`), déjà signalée seule, ne la cache pas.
                    journal.erreur(Codes.S010_PERSONNEL_OUVERT, derniere.regle.pos(), "Les " + regles.size()
                            + " règles de lecture de " + Echappement.nom(table.nom()) + " (table et `extend`, champ `personal` "
                            + Echappement.nom(personnel.nom()) + ") : réunies, elles laissent passer " + deguise(portee)
                            + refusD74());
                    continue;
                }
                if (dejaDit) {
                    continue;
                }
                journal.avertissement(code(), derniere.regle.pos(), "Les " + regles.size() + " règles `access "
                        + operation.motCle.texte + "` de la table " + Echappement.nom(table.nom()) + " (table et `extend`) "
                        + "s'ajoutent : aucune n'est ouverte seule, mais réunies elles laissent passer " + qui(portee, modele)
                        + " Vérifie que c'est voulu.");
                if (lecturePersonnelle) {
                    s012(journal, table, personnel, derniere, portee);
                }
            }
        }
    }

    /**
     * qui passe, en court, pour le refus (le message reste sous 600 caractères, noms de 63 compris : essayé par
     * TestsGraves.testD74EtD75LesMessagesRestentCourtsAvecDesNomsDe63) ; un seul champ d'autorité est nommé.
     */
    private static String deguise(Ouverture.Portee portee) {
        List<String> defauts = portee.defauts();
        return "tout utilisateur connecté, sur toutes les lignes (condition sur lui-même remplie dès l'inscription"
                + (defauts.isEmpty() ? "" : ", " + Echappement.nom(defauts.get(0)) + (defauts.size() > 1 ? " et d'autres" : "")
                        + " à `false` par défaut") + ")";
    }

    /**
     * ce qu'il faut écrire à la place. `connected` en clair n'est proposé qu'en second, et il est dit qu'il retire la
     * condition sur l'utilisateur (un banni lirait aussi) : le conseil ne doit pas élargir la lecture sans le dire.
     */
    private static String refusD74() {
        return ". Refusé : lie la règle à la ligne ; si chacun doit lire ces lignes, écris `connected` en clair "
                + "(sans la condition sur lui-même).";
    }

    /**
     * qui passe, en clair. Le classement ne change pas ; seul le message dit si c'est tout utilisateur connecté (la
     * condition sur lui-même est remplie à l'inscription) ou seulement ceux qu'un administrateur a désignés (un champ
     * d'autorité à `true`), sans lien avec la ligne dans les deux cas.
     */
    private static String qui(Ouverture.Portee portee, Modele modele) {
        if (portee.ordinaire()) {
            return "tout utilisateur connecté, quelle que soit la ligne : la condition sur lui-même (`exists User(id == "
                    + "me, ...)`) est remplie dès l'inscription" + parDefaut(portee) + ". C'est une règle `connected` à "
                    + "peine restreinte.";
        }
        return "les utilisateurs désignés (" + noms(portee) + " à `true` dans `" + Modele.TABLE_DES_UTILISATEURS + "`, "
                + "qu'un administrateur seul peut changer), pour toutes les lignes : ce droit est sans lien avec la ligne "
                + "lue ou écrite (règle classée `connected`).";
    }

    private static String parDefaut(Ouverture.Portee portee) {
        if (portee.defauts().isEmpty()) {
            return "";
        }
        List<String> noms = new java.util.ArrayList<>();
        for (String d : portee.defauts()) {
            noms.add("`" + d + "`");
        }
        return " (" + String.join(" et ", noms) + (noms.size() > 1 ? " valent" : " vaut") + " `false` par défaut, et seul un "
                + "administrateur peut changer un champ d'autorité)";
    }

    private static String noms(Ouverture.Portee portee) {
        List<String> noms = new java.util.ArrayList<>();
        for (String n : portee.designants()) {
            noms.add("`" + n + "`");
        }
        return noms.isEmpty() ? "un champ d'autorité" : String.join(" ou ", noms);
    }

    private static void s012(Journal journal, InfoTable table, InfoChamp personnel, InfoRegle r, Ouverture.Portee portee) {
        boolean tous = portee == null || portee.ordinaire();
        journal.avertissement(Codes.S012_PERSONNEL_A_TOUT_CONNECTE, r.regle.pos(), "La table "
                + Echappement.nom(table.nom()) + " porte un champ `personal` ("
                + Echappement.nom(personnel.nom()) + ") et sa lecture est ouverte "
                + (tous ? "à tout utilisateur connecté : " : "aux utilisateurs désignés (" + noms(portee) + "), quelle que "
                        + "soit la ligne : ")
                + (S010PersonnelOuvert.estSecret(personnel)
                        ? (tous ? "chacun" : "chacun d'eux") + " verra les lignes de tous les autres (la colonne `Secret` elle-même reste illisible)"
                        : (tous ? "chacun" : "chacun d'eux") + " lira cette donnée personnelle chez tous les autres")
                + ". Vérifie que c'est voulu.");
    }
}
