package langage.semantique;

import java.util.ArrayList;
import java.util.List;

import langage.Limites;

import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Ouverture.Formes;
import langage.syntaxe.Afficheur;
import langage.syntaxe.Arbre.Booleen;
import langage.syntaxe.Arbre.Ceci;
import langage.syntaxe.Arbre.Chemin;
import langage.syntaxe.Arbre.Comparaison;
import langage.syntaxe.Arbre.Condition;
import langage.syntaxe.Arbre.Connecte;
import langage.syntaxe.Arbre.Et;
import langage.syntaxe.Arbre.Existe;
import langage.syntaxe.Arbre.Expr;
import langage.syntaxe.Arbre.Jamais;
import langage.syntaxe.Arbre.Moi;
import langage.syntaxe.Arbre.Non;
import langage.syntaxe.Arbre.Operation;
import langage.syntaxe.Arbre.Ou;
import langage.syntaxe.Arbre.Toujours;

/**
 * Contrôle de types des règles d'accès.
 *
 * Toute l'expression d'une règle est évaluée dans la table de la règle : les
 * champs nommés sont ceux de cette table, `this` est sa ligne. Seul le côté
 * gauche d'une condition de `exists T(champ == valeur)` est un champ de T.
 *
 * Les comparaisons qui touchent un Secret ne sont pas jugées ici : c'est le
 * contrôle de sécurité S003 qui les refuse, avec son propre code.
 */
public final class ControleDesRegles {

    private final Modele modele;
    private final Journal journal;

    public ControleDesRegles(Modele modele, Journal journal) {
        this.modele = modele;
        this.journal = journal;
    }

    /** Contrôle la condition de chaque règle : ses types et ses formes admises. */
    public void verifier() {
        for (InfoTable table : modele.tables.values()) {
            for (InfoRegle r : table.regles) {
                if (journal.plein()) {
                    return;
                }
                modele.preuve.regle(r.regle.pos());
                modele.preuve.compter(1);
                Expr condition = r.regle.condition();
                int avant = journal.nbErreurs();
                if (condition instanceof Connecte) {
                    exigerLaTableDesUtilisateurs(condition, "`connected` veut dire « un utilisateur est connecté »");
                } else if (!(condition instanceof Jamais || condition instanceof Toujours)) {
                    exigerBool(condition, table);
                }
                if (journal.nbErreurs() == avant) {
                    juger(table, r);
                    if (journal.nbErreurs() == avant) {
                        // La règle entière n'est pas constante : un de ses morceaux l'est-il ?
                        refuserUnMorceauConstant(table, condition);
                        if (journal.nbErreurs() != avant) {
                            r.classe = null;
                        }
                    }
                } else {
                    r.malTypee = true;
                }
            }
            jugerLesReglesReunies(table);
        }
    }

    // ------------------------------------------------------------------ tautologies

    /**
     * Il cite la ligne mais n'en dit rien : il ferait passer pour liée à la ligne une règle qui ne l'est pas. Refusé
     * (T015), comme la règle entière constante. Le premier morceau trouvé est dit, le plus extérieur d'abord.
     */
    private void refuserUnMorceauConstant(InfoTable table, Expr condition) {
        Expr[] trouve = {null};
        Ouverture.Classe[] classe = {null};
        langage.syntaxe.Arbre.parcourir(condition, e -> {
            if (trouve[0] != null || e == condition || !estComposee(e)) {
                return;
            }
            Ouverture.Classe c = Ouverture.classer(modele, table, e);
            if (c == Ouverture.Classe.TAUTOLOGIE || c == Ouverture.Classe.CONTRADICTION) {
                trouve[0] = e;
                classe[0] = c;
            }
        });
        if (trouve[0] != null) {
            journal.erreur(Codes.CONDITION_CONSTANTE, trouve[0].pos(), "Ce morceau de la règle répond "
                    + (classe[0] == Ouverture.Classe.TAUTOLOGIE ? "oui" : "non") + " dans tous les cas : `"
                    + Afficheur.extrait(trouve[0]) + "` est toujours " + (classe[0] == Ouverture.Classe.TAUTOLOGIE ? "vrai" : "faux")
                    + ", même s'il cite des champs de la ligne. Écris la vraie condition, ou retire ce morceau.");
        }
    }

    /**
     * Vrai pour une condition composée : `and`, `or`, `not`, ou une comparaison, même si l'un de ses côtés est un simple
     * champ (`flag != (flag == true)` est toujours faux : campagne 2). Comparer deux valeurs ne coûte qu'un cas de plus.
     */
    private static boolean estComposee(Expr e) {
        return e instanceof Et || e instanceof Ou || e instanceof Non || e instanceof Comparaison;
    }

    /** Classe la règle (voir Ouverture) et refuse celle qui dit toujours oui, ou toujours non. */
    private void juger(InfoTable table, InfoRegle r) {
        Expr condition = r.regle.condition();
        Ouverture.Classe classe = Ouverture.classer(modele, table, condition);
        switch (classe) {
            case TAUTOLOGIE:
                journal.erreur(Codes.CONDITION_CONSTANTE, r.regle.pos(), "Cette règle répond oui dans tous les cas : `"
                        + Afficheur.extrait(condition) + "` est toujours vrai, quel que soit l'utilisateur. "
                        + "Écris la vraie condition, ou `when always` si tu veux vraiment ouvrir à tous.");
                break;
            case CONTRADICTION:
                journal.erreur(Codes.CONDITION_CONSTANTE, r.regle.pos(), "Cette règle répond non dans tous les cas : `"
                        + Afficheur.extrait(condition) + "` est toujours faux. "
                        + "Écris la vraie condition, ou `when never` si tu veux vraiment fermer à tous.");
                break;
            case TROP_COMPLEXE:
                journal.erreur(Codes.REGLE_TROP_COMPLEXE, r.regle.pos(), "Règle trop complexe : plus de "
                        + Limites.MAX_ATOMES + " conditions différentes. Le compilateur ne peut plus essayer tous "
                        + "les cas pour dire à qui elle s'ouvre. Simplifie-la.");
                break;
            default:
                r.classe = classe;
                break;
        }
    }

    /**
     * Les règles d'une même opération s'ajoutent (table et `extend`). Réunies, elles peuvent dire
     * toujours oui alors qu'aucune ne le dit seule : `flag` dans la table, `not flag` dans un `extend`.
     */
    private void jugerLesReglesReunies(InfoTable table) {
        for (Operation operation : Operation.values()) {
            List<InfoRegle> regles = table.regles(operation);
            if (regles.size() < 2 || journal.plein()) {
                continue;
            }
            List<Expr> conditions = new ArrayList<>();
            boolean toutesJugees = true;
            for (InfoRegle r : regles) {
                conditions.add(r.regle.condition());
                toutesJugees &= r.classe != null;
            }
            if (!toutesJugees) {
                continue; // une des règles est déjà en erreur
            }
            InfoRegle derniere = regles.get(regles.size() - 1);
            modele.preuve.regle(derniere.regle.pos());
            String lesquelles = "Les " + regles.size() + " règles `access " + operation.motCle.texte + "` de "
                    + Echappement.nom(table.nom()) + " (table et `extend`) s'ajoutent";
            Ouverture.Classe classe = Ouverture.classerReunies(modele, table, conditions);
            if (classe == Ouverture.Classe.TAUTOLOGIE) {
                journal.erreur(Codes.CONDITION_CONSTANTE, derniere.regle.pos(), lesquelles + " : réunies, elles répondent "
                        + "oui dans tous les cas, quel que soit l'utilisateur. Corrige l'une d'elles, ou écris "
                        + "`when always` si tu veux vraiment ouvrir à tous.");
                for (InfoRegle r : regles) {
                    r.classe = null;
                }
            } else if (classe == Ouverture.Classe.TROP_COMPLEXE) {
                journal.erreur(Codes.REGLE_TROP_COMPLEXE, derniere.regle.pos(), lesquelles + " : réunies, elles ont plus de "
                        + Limites.MAX_ATOMES + " conditions différentes. Le compilateur ne peut plus essayer tous "
                        + "les cas. Simplifie-les.");
                for (InfoRegle r : regles) {
                    r.classe = null;
                }
            } else {
                // Gardée : S011 et le rapport la lisent, elle peut être plus ouverte que chaque règle.
                table.classeReunie.put(operation, classe);
            }
        }
    }

    // ------------------------------------------------------------------ types

    /** `me` et `connected` supposent la table des utilisateurs ; rend null (erreur T009) si elle manque. */
    private InfoTable exigerLaTableDesUtilisateurs(Expr ici, String quoi) {
        InfoTable utilisateurs = modele.tables.get(Modele.TABLE_DES_UTILISATEURS);
        if (utilisateurs == null) {
            journal.erreur(Codes.ME_SANS_TABLE_USER, ici.pos(), quoi + ", une ligne "
                    + "de la table `" + Modele.TABLE_DES_UTILISATEURS + "`, mais aucune table ne porte ce nom. "
                    + "Déclare `table " + Modele.TABLE_DES_UTILISATEURS + " { id: Id ... }`.");
        }
        return utilisateurs;
    }

    /** Vérifie que e est une condition (oui ou non) ; rapporte T007 sinon. */
    private void exigerBool(Expr e, InfoTable table) {
        Type type = typer(e, table, false);
        if (!type.estErreur() && type.genre != Type.Genre.BOOL) {
            journal.erreur(Codes.REGLE_NON_BOOLEENNE, e.pos(), "Une condition doit répondre par oui ou par non ; "
                    + "ici `" + Afficheur.extrait(e) + "` est " + type.decrire() + ". Compare-le à quelque chose, "
                    + "par exemple `" + Afficheur.extrait(e) + " == ...`.");
        }
    }

    /**
     * Rend le type de e, ou Type.ERREUR si une erreur a déjà été rapportée dedans.
     *
     * @param operande vrai si e est un opérande de comparaison : c'est le seul endroit
     *                 où `true` et `false` sont permis (`public == true`)
     */
    private Type typer(Expr e, InfoTable table, boolean operande) {
        if (e instanceof Booleen b) {
            if (!operande) {
                journal.erreur(Codes.CONDITION_CONSTANTE, b.pos(), "Une condition ne peut pas être la constante `"
                        + Afficheur.source(b) + "`. Pour « tout le monde » écris `when always`, "
                        + "pour « personne » écris `when never`.");
                return Type.ERREUR;
            }
            return Type.BOOL;
        }
        if (e instanceof Moi m) {
            InfoTable utilisateurs = exigerLaTableDesUtilisateurs(m, "`me` désigne l'utilisateur connecté");
            return utilisateurs == null ? Type.ERREUR : Type.ref(utilisateurs.nom());
        }
        if (e instanceof Ceci) {
            return Type.ref(table.nom());
        }
        if (e instanceof Chemin c) {
            List<InfoChamp> champs = modele.resoudreChemin(table, c, journal);
            return champs == null ? Type.ERREUR : champs.get(champs.size() - 1).type;
        }
        if (e instanceof Comparaison c) {
            return comparaison(c, table);
        }
        if (e instanceof Non n) {
            exigerBool(n.operande(), table);
            return Type.BOOL;
        }
        if (e instanceof Et et) {
            for (Expr o : et.operandes()) {
                exigerBool(o, table);
            }
            return Type.BOOL;
        }
        if (e instanceof Ou ou) {
            for (Expr o : ou.operandes()) {
                exigerBool(o, table);
            }
            return Type.BOOL;
        }
        if (e instanceof Existe ex) {
            return existe(ex, table);
        }
        throw new IllegalStateException("expression inattendue : " + e.getClass());
    }

    private Type comparaison(Comparaison c, InfoTable table) {
        Type gauche = typer(c.gauche(), table, true);
        Type droite = typer(c.droite(), table, true);
        if (gauche.estErreur() || droite.estErreur()) {
            return Type.BOOL; // on continue : le reste de la règle peut encore être vérifié
        }
        if (toujoursPareil(c.gauche(), c.droite(), table)) {
            journal.erreur(Codes.CONDITION_CONSTANTE, c.pos(), "Cette comparaison donne toujours la même réponse : "
                    + "`" + Afficheur.extrait(c) + "` compare une chose à elle-même. Écris la vraie condition, "
                    + "ou `when always` / `when never` si c'est ce que tu veux.");
            return Type.BOOL;
        }
        if (gauche.genre == Type.Genre.SECRET || droite.genre == Type.Genre.SECRET) {
            return Type.BOOL; // refusé par le contrôle S003
        }
        if (!Type.comparables(gauche, droite)) {
            journal.erreur(Codes.TYPES_INCOMPATIBLES, c.pos(), "On ne peut pas comparer " + gauche.decrire()
                    + " avec " + droite.decrire() + " (`" + Afficheur.extrait(c) + "`). "
                    + "Les deux côtés doivent être du même type.");
        }
        return Type.BOOL;
    }

    /**
     * Vrai si les deux opérandes désignent forcément la même valeur : deux constantes,
     * deux écritures identiques, ou la clé de la table face à `this`.
     * Ce n'est qu'une détection partielle des tautologies (voir le rapport).
     */
    private boolean toujoursPareil(Expr a, Expr b, InfoTable table) {
        if (a instanceof Booleen && b instanceof Booleen) {
            return true;
        }
        return Formes.forme(modele, table, a).equals(Formes.forme(modele, table, b));
    }

    private Type existe(Existe ex, InfoTable table) {
        InfoTable cible = modele.tables.get(ex.table());
        if (cible == null) {
            String aide = modele.alias.containsKey(ex.table())
                    ? Echappement.nom(ex.table()) + " est un type, pas une table."
                    : "La table " + Echappement.nom(ex.table()) + " n'existe pas.";
            journal.erreur(Codes.TYPE_INCONNU, ex.pos(), aide + " Après `exists`, écris le nom d'une table déclarée.");
            // On vérifie quand même les valeurs, qui ne dépendent pas de la table visée.
            for (Condition c : ex.conditions()) {
                typer(c.valeur(), table, true);
            }
            return Type.BOOL;
        }
        int avant = journal.nbErreurs();
        for (Condition c : ex.conditions()) {
            Type valeur = typer(c.valeur(), table, true);
            InfoChamp champ = cible.champs.get(c.champ());
            if (champ == null) {
                journal.erreur(Codes.CHAMP_INCONNU, c.pos(), "La table " + Echappement.nom(cible.nom())
                        + " n'a pas de champ " + Echappement.nom(c.champ()) + ". Dans `exists "
                        + Echappement.source(cible.nom()) + "(...)`, le nom à gauche de `==` est un champ de cette table.");
                continue;
            }
            if (champ.type.estErreur() || valeur.estErreur()) {
                continue;
            }
            if (champ.type.genre == Type.Genre.SECRET || valeur.genre == Type.Genre.SECRET) {
                continue; // refusé par le contrôle S003
            }
            if (!Type.comparables(champ.type, valeur)) {
                journal.erreur(Codes.TYPES_INCOMPATIBLES, c.pos(), "On ne peut pas comparer le champ "
                        + Echappement.nom(c.champ()) + " de " + Echappement.nom(cible.nom()) + " ("
                        + champ.type.decrire() + ") avec " + valeur.decrire() + ".");
            }
        }
        if (journal.nbErreurs() == avant) {
            refuserExistsParLaCle(ex, cible, table);
        }
        return Type.BOOL;
    }

    /**
     * `exists T(id == author)` où `author` est une référence vers T : la clé étrangère garantit que
     * cette ligne de T existe. De même `exists T(id == this)` dans une règle de T. Un tel `exists`
     * ne dit rien de la ligne : il est vrai partout dès que la ligne visée est lisible. Refusé (T015).
     * (`exists User(id == me)` n'est pas jugé ici : c'est le contrôle S007 qui le refuse.)
     */
    private void refuserExistsParLaCle(Existe ex, InfoTable cible, InfoTable table) {
        if (cible.cle == null) {
            return;
        }
        String commune = null;
        for (Condition c : ex.conditions()) {
            boolean designeUneLigne = c.valeur() instanceof Ceci || c.valeur() instanceof Chemin;
            if (!c.champ().equals(cible.cle.nom()) || !designeUneLigne) {
                return;
            }
            String forme = Formes.forme(modele, table, c.valeur());
            if (commune != null && !commune.equals(forme)) {
                return;
            }
            commune = forme;
        }
        journal.erreur(Codes.CONDITION_CONSTANTE, ex.pos(), "Ce `exists` ne filtre rien : il cherche la ligne de "
                + Echappement.nom(cible.nom()) + " par sa clé, à partir d'une valeur qui désigne déjà cette ligne. "
                + "Elle existe toujours : la condition est vraie pour toutes les lignes. Ajoute une vraie condition "
                + "(par exemple un autre champ de " + Echappement.nom(cible.nom()) + "), ou retire ce `exists`.");
    }
}
