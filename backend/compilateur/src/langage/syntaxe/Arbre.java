package langage.syntaxe;

import java.util.List;
import java.util.function.Consumer;

import langage.diagnostic.Position;
import langage.lexique.MotCle;

/**
 * L'arbre syntaxique. Tous les nœuds sont ici, immuables, chacun avec sa position.
 *
 * Quatre familles : les déclarations (table, extend, type, route), les types tels qu'ils sont écrits
 * (TypeSyntaxe), les expressions de règle (Expr), et les calculs du corps d'une route (Calcul).
 */
public final class Arbre {

    private Arbre() {
    }

    public record Programme(String fichier, List<Declaration> declarations) {
    }

    // ------------------------------------------------------------------ déclarations

    /** pos() est la position du nom déclaré. */
    public sealed interface Declaration {
        Position pos();

        String nom();
    }

    /** table Nom { champs, règles et unicités } */
    public record DeclTable(Position pos, String nom, List<Champ> champs, List<Regle> regles, List<Unicite> unicites)
            implements Declaration {
    }

    /** unique (a, b) : deux lignes de la table n'ont jamais les mêmes valeurs dans tous ces champs. pos() : le mot `unique`. */
    public record Unicite(Position pos, List<Segment> champs) {
    }

    /** extend Nom { règles } */
    public record DeclExtension(Position pos, String nom, List<Regle> regles) implements Declaration {
    }

    /** type Nom = Type */
    public record DeclType(Position pos, String nom, TypeSyntaxe type) implements Declaration {
    }

    /**
     * route METHODE /chemin [connected] (paramètres) -> Resultat { return calcul } (`connected`, juste après le
     * chemin, comme sur la page d'exemple). pos() est la position de la méthode (`GET`), pas celle du mot `route` :
     * c'est elle que désignent les erreurs sur la route, le rapport et le listing (« ligne N »), et TestsRoutes le
     * vérifie ; les deux ne diffèrent que si un saut de ligne les sépare. nom() est le nom exporté, « METHODE /chemin
     * ». posConnecte est la position du mot `connected`, ou null si la route ne l'a pas.
     */
    public record DeclRoute(Position pos, String methode, Position posChemin, String chemin, Position posConnecte,
            List<Parametre> parametres, TypeSyntaxe resultat, Position posReturn, Calcul calcul) implements Declaration {
        @Override
        public String nom() {
            return methode + " " + chemin;
        }

        /** le nom du paramètre de chemin (`id` pour `/notes/:id`), ou null pour un chemin fixe. */
        public String parametreDeChemin() {
            int k = chemin.indexOf(':');
            int fin = chemin.indexOf('/', k + 1);
            return k < 0 ? null : fin < 0 ? chemin.substring(k + 1) : chemin.substring(k + 1, fin);
        }

        /**
         * Vrai si une même adresse atteindrait ces deux routes : la même méthode, autant de segments, et chacun égal à
         * l'autre ou un paramètre (`:nom` prend tout segment à sa place).
         */
        public boolean memesAdresses(DeclRoute autre) {
            if (!methode.equals(autre.methode)) {
                return false;
            }
            String[] a = chemin.split("/", -1);
            String[] b = autre.chemin.split("/", -1);
            boolean oui = a.length == b.length;
            for (int k = 0; oui && k < a.length; k++) {
                oui = a[k].equals(b[k]) || a[k].startsWith(":") || b[k].startsWith(":");
            }
            return oui;
        }

        /** Vrai si la route porte `connected` : elle ne s'appelle qu'avec un utilisateur, que l'hôte seul pose. */
        public boolean connecte() {
            return posConnecte != null;
        }
    }

    /**
     * `badge { table: User login: email secret: password session: 12 h idle: 15 min attempts: 5 per minute }`, un bloc
     * qui ne donne que des paramètres. pos() est la position du mot `badge` ; les durées et la fenêtre sont en
     * millisecondes (Long.MAX_VALUE si elles débordent : le Resolveur les refuse hors des bornes).
     */
    public record DeclBadge(Position pos, Position posTable, String table, Position posLogin, String login,
            Position posSecret, String secret, Position posSession, long session, Position posInactivite, long inactivite,
            Position posEssais, long essais, long fenetre) implements Declaration {
        @Override
        public String nom() {
            return "badge";
        }
    }

    /** nom: Type, dans la liste des paramètres d'une route. */
    public record Parametre(Position pos, String nom, TypeSyntaxe type) {
    }

    /**
     * nom: Type [personal] [now] [handle] [changed] (`now` et `changed` jamais ensemble) ; date : la base y met
     * l'heure de la création, en secondes depuis 1970 (UTC), personne d'autre ; changée : l'heure de la dernière
     * modification, que la base exige à chaque UPDATE, 0 avant ; pseudo : un nom public, d'un alphabet restreint,
     * comparé par sa forme repliée (FormeDuPseudo).
     */
    public record Champ(Position pos, String nom, TypeSyntaxe type, boolean personnel, boolean date, boolean pseudo,
            boolean changee) {

        /** Vrai si aucune route ne donne ce champ : la base, ou la requête que l'hôte refait lui-même, y met une heure. */
        public boolean heure() {
            return date || changee;
        }
    }

    public enum Operation {
        READ(MotCle.READ), WRITE(MotCle.WRITE), DELETE(MotCle.DELETE);

        public final MotCle motCle;

        Operation(MotCle motCle) {
            this.motCle = motCle;
        }
    }

    /** access operation when condition. La condition est Jamais, Toujours ou une expression. */
    public record Regle(Position pos, Operation operation, Expr condition) {
    }

    // ------------------------------------------------------------------ types écrits

    public sealed interface TypeSyntaxe {
        Position pos();
    }

    /** Un nom seul : Id, Bool, Int, Text, Email ou un alias. */
    public record TypeNomme(Position pos, String nom) implements TypeSyntaxe {
    }

    /** Base<min..max> : la base doit être Text ou Int (vérifié après l'analyse). */
    public record TypeBorne(Position pos, String base, long min, long max) implements TypeSyntaxe {
    }

    /** Ref<Table> */
    public record TypeRef(Position pos, String table) implements TypeSyntaxe {
    }

    /** Secret<T> */
    public record TypeSecret(Position pos, TypeSyntaxe interne) implements TypeSyntaxe {
    }

    /** List<Table> : seulement le résultat d'une route qui lit cette table (vérifié après l'analyse). */
    public record TypeListe(Position pos, Position posTable, String table) implements TypeSyntaxe {
    }

    // ------------------------------------------------------------------ expressions

    public sealed interface Expr {
        Position pos();
    }

    /** never : seulement comme condition entière d'une règle. */
    public record Jamais(Position pos) implements Expr {
    }

    /** always : seulement comme condition entière d'une règle. */
    public record Toujours(Position pos) implements Expr {
    }

    /** connected : tout utilisateur connecté ; seulement comme condition entière d'une règle. */
    public record Connecte(Position pos) implements Expr {
    }

    /** true ou false. */
    public record Booleen(Position pos, boolean valeur) implements Expr {
    }

    /** me : l'utilisateur courant. */
    public record Moi(Position pos) implements Expr {
    }

    /** this : la ligne sur laquelle porte la règle. */
    public record Ceci(Position pos) implements Expr {
    }

    public record Segment(Position pos, String nom) {
    }

    /** Un champ (un segment) ou un chemin à travers des références (note.author). */
    public record Chemin(Position pos, List<Segment> segments) implements Expr {
    }

    /** gauche == droite, ou gauche != droite si égal est faux. */
    public record Comparaison(Position pos, Expr gauche, boolean egal, Expr droite) implements Expr {
    }

    public record Non(Position pos, Expr operande) implements Expr {
    }

    /** a and b and c : un seul nœud à plusieurs opérandes, pour que l'arbre reste peu profond. */
    public record Et(Position pos, List<Expr> operandes) implements Expr {
    }

    public record Ou(Position pos, List<Expr> operandes) implements Expr {
    }

    /** champ == valeur, à l'intérieur d'un exists. Le champ appartient à la table du exists. */
    public record Condition(Position pos, String champ, Expr valeur) {
    }

    /** exists Table(champ == valeur, ...) */
    public record Existe(Position pos, String table, List<Condition> conditions) implements Expr {
    }

    // ------------------------------------------------------------------ calculs (corps d'une route)

    public sealed interface Calcul {
        Position pos();
    }

    /** Un entier écrit dans le source (18 chiffres au plus, L002). */
    public record Litteral(Position pos, String texte, long valeur) implements Calcul {
    }

    /** Un nom dans un calcul : un paramètre de la route (vérifié après l'analyse). */
    public record Lecture(Position pos, String nom) implements Calcul {
    }

    /** gauche + droite ; pos() est la position du `+`. */
    public record Addition(Position pos, Calcul gauche, Calcul droite) implements Calcul {
    }

    public record Soustraction(Position pos, Calcul gauche, Calcul droite) implements Calcul {
    }

    public enum Comparateur {
        EGAL("=="), DIFFERENT("!="), INFERIEUR("<"), INFERIEUR_OU_EGAL("<="), SUPERIEUR(">"), SUPERIEUR_OU_EGAL(">=");

        public final String texte;

        Comparateur(String texte) {
            this.texte = texte;
        }
    }

    /** gauche OP droite, un `Bool` ; pos() est la position du comparateur. Une seule par calcul, sans parenthèses. */
    public record ComparaisonDEntiers(Position pos, Calcul gauche, Comparateur comparateur, Calcul droite)
            implements Calcul {
    }

    /**
     * Table.all() : toutes les lignes de la table que la règle de lecture laisse voir à l'utilisateur de l'appel.
     * pos() est la position du nom de la table. Seulement comme corps entier d'une route (l'analyseur le garantit) ;
     * la méthode est toujours `all` dans cette étape.
     */
    public record LectureDeTable(Position pos, String table, String methode, Filtre filtre) implements Calcul {
    }

    /**
     * `Table.where(champ == valeur)`, le filtre d'une lecture (null pour `all`). La valeur est un paramètre de la
     * route (paramètre), que le chemin donne, ou `me` (paramètre null). pos() est la position du champ.
     */
    public record Filtre(Position pos, String champ, Position posValeur, String parametre) {
    }

    /**
     * `Table.create { champ: valeur, ... }`, une ligne créée sous la règle d'écriture de la table. Chaque valeur est
     * un paramètre de la route (paramètre) ou `me` (moi : l'utilisateur de l'appel, que l'hôte lie lui-même ;
     * paramètre est alors null). pos() est la position du nom de la table. Seulement comme corps entier d'une route
     * `POST` (l'analyseur le garantit) ; les champs, leurs valeurs et leurs types sont vérifiés par le Resolveur.
     */
    public record Creation(Position pos, String table, List<Membre> membres) implements Calcul {
    }

    /** Un champ d'une création ou d'une modification : son nom, puis sa valeur, un paramètre de la route ou `me`. */
    public record Membre(Position pos, String champ, Position posValeur, String parametre, boolean moi) {
    }

    /**
     * `Table.delete(p)`, la ligne de clé p supprimée sous la règle de suppression de la table ; p est un paramètre de
     * la route, de type `Ref<Table>`. pos() est la position du nom de la table. Seulement comme corps entier d'une
     * route `DELETE` (l'analyseur le garantit).
     */
    public record Suppression(Position pos, String table, Position posArgument, String parametre) implements Calcul {
    }

    /**
     * `Table.update(p) { champ: valeur, ... }`, les champs nommés, et eux seuls, changés dans la ligne de clé p, sous
     * la règle d'écriture de la table, avant et après. pos() est la position du nom de la table. Seulement comme corps
     * entier d'une route `PATCH` dont le chemin donne p (l'analyseur garantit le corps et le chemin, le Resolveur le
     * reste).
     */
    public record Modification(Position pos, String table, Position posArgument, String parametre, List<Membre> membres)
            implements Calcul {
    }

    /**
     * Visite une expression et toutes ses sous-expressions, parent d'abord.
     * La récursion est bornée par Limites.PROFONDEUR_MAX, garantie par l'analyseur syntaxique.
     */
    public static void parcourir(Expr e, Consumer<Expr> visite) {
        langage.Annulation.verifier();
        visite.accept(e);
        if (e instanceof Comparaison c) {
            parcourir(c.gauche(), visite);
            parcourir(c.droite(), visite);
        } else if (e instanceof Non n) {
            parcourir(n.operande(), visite);
        } else if (e instanceof Et et) {
            for (Expr o : et.operandes()) {
                parcourir(o, visite);
            }
        } else if (e instanceof Ou ou) {
            for (Expr o : ou.operandes()) {
                parcourir(o, visite);
            }
        } else if (e instanceof Existe ex) {
            for (Condition c : ex.conditions()) {
                parcourir(c.valeur(), visite);
            }
        }
    }
}
