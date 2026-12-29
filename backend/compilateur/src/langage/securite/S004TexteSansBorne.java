package langage.securite;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoParametre;
import langage.semantique.Modele.InfoRoute;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Type;

/**
 * S004 : toute donnée texte d'une table a une taille maximale, et tout texte reçu par une route aussi.
 *
 * Le contrôle regarde le type RÉSOLU du champ ou du paramètre : un `Text` nu caché derrière un alias (type T =
 * Text) ou dans un `Secret<Text>` est refusé de la même façon. `Email` est borné par le langage (254 caractères),
 * `Int` par ses 64 bits. Le résultat d'une route peut être un `Text` sans bornes : il ne peut rendre qu'un texte
 * reçu, déjà borné.
 */
public final class S004TexteSansBorne implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S004_TEXTE_SANS_BORNE;
    }

    @Override
    public String verifie() {
        return "chaque champ `Text` (direct, par alias ou dans un `Secret`) a des bornes, "
                + "et la borne est émise en `CHECK` dans le SQL ; chaque paramètre `Text` d'une route aussi, "
                + "et le module la contrôle à chaque appel";
    }

    @Override
    public String neVoitPas() {
        return "si la borne choisie est raisonnable (`Text<0..1000000>` passe), "
                + "ni la taille des valeurs envoyées à la base autrement que par une route (leur `CHECK` ne les refuse "
                + "qu'à l'arrivée)";
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        for (InfoTable table : modele.tables.values()) {
            for (InfoChamp champ : table.champs.values()) {
                if (journal.plein()) {
                    return;
                }
                Type type = champ.type.genre == Type.Genre.SECRET ? champ.type.interne : champ.type;
                if (type.genre == Type.Genre.TEXT && !type.borne) {
                    journal.erreur(code(), champ.decl.pos(), "Le champ " + Echappement.nom(champ.nom())
                            + " de la table " + Echappement.nom(table.nom()) + " est un Text sans taille maximale. "
                            + "Donne-lui des bornes, par exemple `Text<1..200>`.");
                }
            }
        }
        for (InfoRoute route : modele.routes.values()) {
            for (InfoParametre p : route.parametres.values()) {
                if (journal.plein()) {
                    return;
                }
                if (p.type.genre == Type.Genre.TEXT && !p.type.borne) {
                    journal.erreur(code(), p.decl.pos(), "Le paramètre " + Echappement.nom(p.nom()) + " de la route "
                            + Echappement.nom(route.nom()) + " est un Text sans taille maximale. Donne-lui des bornes, "
                            + "par exemple `Text<1..200>` : le module compte les caractères reçus, et la mémoire de "
                            + "l'appel est calculée depuis elles.");
                }
            }
        }
    }
}
