package langage.securite;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Ouverture;
import langage.semantique.Type;
import langage.syntaxe.Arbre.Operation;

/**
 * S010 : une table qui porte un champ `personal` ne se lit pas sans utilisateur connecté.
 *
 * Une règle de lecture choisit des lignes, elle ne cache aucune colonne : qui lit la ligne
 * lit le champ `personal`. Une lecture `always`, ou classée « ouverte sans utilisateur »,
 * sur une telle table donne donc la donnée personnelle à n'importe qui. C'est une erreur.
 *
 * (Les champs `Secret` sont traités autrement : le rôle applicatif ne reçoit jamais le droit
 * de lire leur colonne, quelle que soit la règle. Voir le générateur SQL.)
 */
public final class S010PersonnelOuvert implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S010_PERSONNEL_OUVERT;
    }

    @Override
    public String verifie() {
        return "aucune règle de lecture `always` ou ouverte sans utilisateur sur une table qui porte un champ `personal` ; "
                + "ni (jugé avec S011) une lecture qui laisse passer tout utilisateur connecté par une condition sur "
                + "lui-même remplie dès l'inscription (`exists User(id == me, banned == false)`), seule ou réunie par `extend`";
    }

    @Override
    public String neVoitPas() {
        return "une donnée personnelle rangée dans un champ qui n'est pas marqué `personal`, ni une lecture écrite "
                + "`connected` en clair ou ouverte aux seuls utilisateurs désignés (`moderator == true`) : avertissements "
                + "S011 et S012 seulement";
    }

    /**
     * Un champ `personal` de la table, ou null : le premier que le rôle applicatif peut lire, sinon
     * le premier tout court (un `Secret personal`, dont la colonne reste illisible : la table est
     * tout de même tenue pour personnelle, choix strict).
     */
    static InfoChamp champPersonnel(InfoTable table) {
        InfoChamp secret = null;
        for (InfoChamp c : table.champs.values()) {
            if (c.decl.personnel() && !estSecret(c)) {
                return c;
            }
            if (c.decl.personnel() && secret == null) {
                secret = c;
            }
        }
        return secret;
    }

    static boolean estSecret(InfoChamp champ) {
        return champ.type.genre == Type.Genre.SECRET;
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        for (InfoTable table : modele.tables.values()) {
            InfoChamp personnel = champPersonnel(table);
            if (personnel == null) {
                continue;
            }
            for (InfoRegle r : table.regles(Operation.READ)) {
                if (r.classe == Ouverture.Classe.TOUJOURS || r.classe == Ouverture.Classe.OUVERTE_SANS_UTILISATEUR) {
                    journal.erreur(code(), r.regle.pos(), "La table " + Echappement.nom(table.nom()) + " porte un champ "
                            + "`personal` (" + Echappement.nom(personnel.nom()) + ") et cette règle de lecture peut "
                            + "dire oui sans utilisateur connecté : " + (estSecret(personnel)
                                    ? "les lignes de cette table, qui concernent des personnes, seraient visibles de "
                                            + "n'importe qui (la colonne `Secret` elle-même reste illisible pour le rôle applicatif)"
                                    : "la donnée personnelle serait lisible par n'importe qui")
                            + ". Une règle choisit des lignes, elle ne cache pas de colonne. Restreins la règle à "
                            + "`me`, ou sors le champ personnel dans une autre table.");
                }
            }
        }
    }
}
