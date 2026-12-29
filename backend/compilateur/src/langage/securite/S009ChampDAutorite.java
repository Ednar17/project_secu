package langage.securite;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Type;
import langage.syntaxe.Arbre;
import langage.syntaxe.Arbre.Chemin;
import langage.syntaxe.Arbre.Condition;
import langage.syntaxe.Arbre.Existe;

/**
 * S009 : les champs d'autorité de la table des utilisateurs.
 *
 * Le piège : `User` a `access write when id == me` (chacun modifie sa ligne), et une règle
 * ailleurs lit `User.admin`. Une règle d'accès protège des lignes entières, pas une colonne
 * d'une ligne qu'on a le droit d'écrire : chacun peut donc se mettre `admin = true`.
 *
 * Définition : un champ de `User`, autre que sa clé, lu par une règle d'accès (par
 * `exists User(..., admin == true)` ou par un chemin comme `author.admin`) est un champ
 * d'autorité. Conséquences, appliquées par le générateur SQL :
 *  - le rôle applicatif ne reçoit ni INSERT ni UPDATE sur cette colonne ;
 *  - la colonne reçoit une valeur par défaut sûre (`false`) ;
 *  - seul un administrateur de la base peut donc la changer.
 *
 * Ce contrôle refuse, pour l'instant, un champ d'autorité qui n'est pas un Bool : il n'a
 * pas de valeur par défaut sûre évidente.
 */
public final class S009ChampDAutorite implements ControleDeSecurite {

    @Override
    public String code() {
        return Codes.S009_CHAMP_D_AUTORITE;
    }

    @Override
    public String verifie() {
        return "tout champ de `User` (hors sa clé) lu par une règle d'accès est un champ d'autorité : il doit être "
                + "un Bool, le rôle applicatif ne peut ni le créer ni le modifier, et il vaut `false` par défaut";
    }

    @Override
    public String neVoitPas() {
        return "le même piège ailleurs que dans `User` : un champ d'une autre table, lu par une règle, que la "
                + "personne concernée a le droit de modifier (une table d'adhésions avec un champ `role`, par exemple)";
    }

    /**
     * Les champs d'autorité, dans l'ordre où les règles les lisent, chacun avec la première
     * règle qui le lit. Vide s'il n'y a pas de table des utilisateurs.
     */
    public static Map<InfoChamp, InfoRegle> champsDAutorite(Modele modele) {
        Map<InfoChamp, InfoRegle> resultat = new LinkedHashMap<>();
        InfoTable utilisateurs = modele.tables.get(Modele.TABLE_DES_UTILISATEURS);
        if (utilisateurs == null) {
            return resultat;
        }
        for (InfoTable table : modele.tables.values()) {
            for (InfoRegle r : table.regles) {
                Arbre.parcourir(r.regle.condition(), e -> {
                    if (e instanceof Chemin chemin) {
                        List<InfoChamp> champs = modele.resoudreChemin(table, chemin, null);
                        if (champs != null) {
                            for (InfoChamp champ : champs) {
                                noter(resultat, utilisateurs, champ, r);
                            }
                        }
                    } else if (e instanceof Existe ex && ex.table().equals(utilisateurs.nom())) {
                        for (Condition c : ex.conditions()) {
                            noter(resultat, utilisateurs, utilisateurs.champs.get(c.champ()), r);
                        }
                    }
                });
            }
        }
        return resultat;
    }

    private static void noter(Map<InfoChamp, InfoRegle> resultat, InfoTable utilisateurs, InfoChamp champ, InfoRegle r) {
        if (champ != null && champ.table == utilisateurs && champ != utilisateurs.cle) {
            resultat.putIfAbsent(champ, r);
        }
    }

    @Override
    public void verifier(Modele modele, Journal journal) {
        for (Map.Entry<InfoChamp, InfoRegle> entree : champsDAutorite(modele).entrySet()) {
            InfoChamp champ = entree.getKey();
            InfoRegle r = entree.getValue();
            // Un Secret lu par une règle est déjà refusé par S003 : on ne le dit pas deux fois.
            if (champ.type.estErreur() || champ.type.genre == Type.Genre.BOOL || champ.type.genre == Type.Genre.SECRET) {
                continue;
            }
            journal.erreur(code(), champ.decl.pos(), "Le champ " + Echappement.nom(champ.nom()) + " de "
                    + Echappement.nom(champ.table.nom()) + " est lu par une règle d'accès (`access "
                    + r.regle.operation().motCle.texte + "` de " + Echappement.nom(r.table.nom()) + ", ligne "
                    + r.regle.pos().ligne() + ") : un droit en dépend, c'est un champ d'autorité. Pour l'instant "
                    + "seul un champ `Bool` peut l'être (il vaut `false` par défaut et l'application ne peut pas "
                    + "le modifier) ; celui-ci est " + champ.type.decrire() + ". Remplace-le par un Bool, ou "
                    + "retire-le de la règle.");
        }
    }
}
