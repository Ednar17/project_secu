package langage.syntaxe;

import java.util.ArrayList;
import java.util.List;

import langage.lexique.MotCle;
import langage.syntaxe.Arbre.Addition;
import langage.syntaxe.Arbre.Booleen;
import langage.syntaxe.Arbre.Calcul;
import langage.syntaxe.Arbre.Ceci;
import langage.syntaxe.Arbre.Chemin;
import langage.syntaxe.Arbre.Comparaison;
import langage.syntaxe.Arbre.ComparaisonDEntiers;
import langage.syntaxe.Arbre.Condition;
import langage.syntaxe.Arbre.Connecte;
import langage.syntaxe.Arbre.Creation;
import langage.syntaxe.Arbre.DeclRoute;
import langage.syntaxe.Arbre.Et;
import langage.syntaxe.Arbre.Existe;
import langage.syntaxe.Arbre.Expr;
import langage.syntaxe.Arbre.Jamais;
import langage.syntaxe.Arbre.Lecture;
import langage.syntaxe.Arbre.LectureDeTable;
import langage.syntaxe.Arbre.Litteral;
import langage.syntaxe.Arbre.Membre;
import langage.syntaxe.Arbre.Moi;
import langage.syntaxe.Arbre.Non;
import langage.syntaxe.Arbre.Ou;
import langage.syntaxe.Arbre.Parametre;
import langage.syntaxe.Arbre.Segment;
import langage.syntaxe.Arbre.Soustraction;
import langage.syntaxe.Arbre.Modification;
import langage.syntaxe.Arbre.Suppression;
import langage.syntaxe.Arbre.Toujours;
import langage.syntaxe.Arbre.TypeBorne;
import langage.syntaxe.Arbre.TypeListe;
import langage.syntaxe.Arbre.TypeNomme;
import langage.syntaxe.Arbre.TypeRef;
import langage.syntaxe.Arbre.TypeSecret;
import langage.syntaxe.Arbre.TypeSyntaxe;

/**
 * Réécrit un morceau d'arbre sous sa forme source, toujours de la même façon
 * (forme « canonique » : espaces fixes, parenthèses seulement où il en faut).
 * Sert au rapport, aux tests de l'analyseur, et à reconnaître deux expressions identiques.
 *
 * Le texte produit ne contient que des mots-clés, des noms acceptés par le lexer
 * et des symboles fixes.
 */
public final class Afficheur {

    private Afficheur() {
    }

    // Priorités, de la plus faible à la plus forte.
    private static final int OU = 1;
    private static final int ET = 2;
    private static final int NON = 3;
    private static final int COMPARAISON = 4;
    private static final int PRIMAIRE = 5;

    public static String source(Expr e) {
        return ecrire(e, OU);
    }

    /**
     * La forme source, coupée à 120 caractères : pour citer une expression dans un message.
     * Rien n'est recopié du fichier : le texte est refait depuis l'arbre, avec les seuls
     * caractères [A-Za-z0-9_] des noms, l'espace, et les symboles . , ( ) == != (un test le vérifie).
     */
    public static String extrait(Expr e) {
        String texte = source(e);
        return texte.length() <= 120 ? texte : texte.substring(0, 120) + "...";
    }

    /** Écrit e ; met des parenthèses si sa priorité est plus faible que celle exigée par le parent. */
    private static String ecrire(Expr e, int exigee) {
        int priorite = PRIMAIRE;
        String texte;
        if (e instanceof Jamais) {
            texte = MotCle.NEVER.texte;
        } else if (e instanceof Toujours) {
            texte = MotCle.ALWAYS.texte;
        } else if (e instanceof Connecte) {
            texte = MotCle.CONNECTED.texte;
        } else if (e instanceof Booleen b) {
            texte = b.valeur() ? MotCle.TRUE.texte : MotCle.FALSE.texte;
        } else if (e instanceof Moi) {
            texte = MotCle.ME.texte;
        } else if (e instanceof Ceci) {
            texte = MotCle.THIS.texte;
        } else if (e instanceof Chemin c) {
            texte = chemin(c);
        } else if (e instanceof Comparaison c) {
            priorite = COMPARAISON;
            texte = ecrire(c.gauche(), PRIMAIRE) + (c.egal() ? " == " : " != ") + ecrire(c.droite(), PRIMAIRE);
        } else if (e instanceof Non n) {
            priorite = NON;
            texte = MotCle.NOT.texte + " " + ecrire(n.operande(), NON);
        } else if (e instanceof Et et) {
            priorite = ET;
            texte = joindre(et.operandes(), NON, " " + MotCle.AND.texte + " ");
        } else if (e instanceof Ou ou) {
            priorite = OU;
            texte = joindre(ou.operandes(), ET, " " + MotCle.OR.texte + " ");
        } else if (e instanceof Existe ex) {
            List<String> conditions = new ArrayList<>();
            for (Condition c : ex.conditions()) {
                conditions.add(c.champ() + " == " + ecrire(c.valeur(), PRIMAIRE));
            }
            texte = MotCle.EXISTS.texte + " " + ex.table() + "(" + String.join(", ", conditions) + ")";
        } else {
            throw new IllegalStateException("expression inconnue : " + e.getClass());
        }
        return priorite < exigee ? "(" + texte + ")" : texte;
    }

    private static String joindre(List<Expr> operandes, int exigee, String separateur) {
        List<String> morceaux = new ArrayList<>();
        for (Expr o : operandes) {
            morceaux.add(ecrire(o, exigee));
        }
        return String.join(separateur, morceaux);
    }

    public static String chemin(Chemin c) {
        List<String> noms = new ArrayList<>();
        for (Segment s : c.segments()) {
            noms.add(s.nom());
        }
        return String.join(".", noms);
    }

    /**
     * Un calcul de route, sous forme canonique : nombres sans souligné, ` + `, ` - ` et le comparateur entourés
     * d'un blanc, et des parenthèses seulement où il en faut : à droite d'un `+` ou d'un `-` qui a lui-même une
     * opération à droite (ils se lisent de gauche à droite, et l'ordre compte : chaque opération a son propre
     * contrôle de dépassement), et autour d'une comparaison qui serait l'opérande d'une autre opération.
     */
    public static String calcul(Calcul c) {
        if (c instanceof Litteral l) {
            return Long.toString(l.valeur());
        }
        if (c instanceof Lecture l) {
            return l.nom();
        }
        if (c instanceof Addition a) {
            return operande(a.gauche(), false) + " + " + operande(a.droite(), true);
        }
        if (c instanceof Soustraction s) {
            return operande(s.gauche(), false) + " - " + operande(s.droite(), true);
        }
        if (c instanceof ComparaisonDEntiers k) {
            return operande(k.gauche(), false) + " " + k.comparateur().texte + " " + operande(k.droite(), false);
        }
        if (c instanceof LectureDeTable l) {
            return l.table() + "." + l.methode() + "(" + (l.filtre() == null ? "" : l.filtre().champ() + " == "
                    + (l.filtre().parametre() == null ? "me" : l.filtre().parametre())) + ")";
        }
        if (c instanceof Creation k) {
            return k.table() + ".create " + membres(k.membres());
        }
        if (c instanceof Modification m) {
            return m.table() + ".update(" + m.parametre() + ") " + membres(m.membres());
        }
        if (c instanceof Suppression s) {
            return s.table() + "." + MotCle.DELETE.texte + "(" + s.parametre() + ")";
        }
        throw new IllegalStateException("calcul inconnu : " + c.getClass());
    }

    /** `{ champ: valeur, ... }`, ou `{}`. */
    private static String membres(List<Membre> liste) {
        List<String> membres = new ArrayList<>();
        for (Membre m : liste) {
            membres.add(m.champ() + ": " + (m.moi() ? MotCle.ME.texte : m.parametre()));
        }
        return "{" + (membres.isEmpty() ? "" : " " + String.join(", ", membres) + " ") + "}";
    }

    /** Un opérande, entre parenthèses s'il le faut pour relire le même arbre. */
    private static String operande(Calcul c, boolean aDroiteDUneSomme) {
        boolean parentheses = c instanceof ComparaisonDEntiers
                || (aDroiteDUneSomme && (c instanceof Addition || c instanceof Soustraction));
        return parentheses ? "(" + calcul(c) + ")" : calcul(c);
    }

    /** La signature d'une route : `route GET /suivant (n: Int<0..1000>) -> Int`, `route GET /notes connected -> List<Note>`. */
    public static String signature(DeclRoute r) {
        StringBuilder s = new StringBuilder(MotCle.ROUTE.texte).append(' ').append(r.methode()).append(' ')
                .append(r.chemin());
        if (r.connecte()) {
            s.append(' ').append(MotCle.CONNECTED.texte);
        }
        if (!r.parametres().isEmpty()) {
            List<String> parametres = new ArrayList<>();
            for (Parametre p : r.parametres()) {
                parametres.add(p.nom() + ": " + type(p.type()));
            }
            s.append(" (").append(String.join(", ", parametres)).append(')');
        }
        return s.append(" -> ").append(type(r.resultat())).toString();
    }

    public static String type(TypeSyntaxe t) {
        if (t instanceof TypeNomme n) {
            return n.nom();
        }
        if (t instanceof TypeBorne b) {
            return b.base() + "<" + b.min() + ".." + b.max() + ">";
        }
        if (t instanceof TypeRef r) {
            return "Ref<" + r.table() + ">";
        }
        if (t instanceof TypeSecret s) {
            return "Secret<" + type(s.interne()) + ">";
        }
        if (t instanceof TypeListe l) {
            return "List<" + l.table() + ">";
        }
        throw new IllegalStateException("type inconnu : " + t.getClass());
    }
}
