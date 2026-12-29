package langage.semantique;

import langage.diagnostic.Echappement;

/**
 * Un type résolu (les alias ont disparu).
 *
 * Les références sont nominales : la clé d'une table T (son champ Id) et un
 * Ref&lt;T&gt; désignent tous deux « une ligne de T » et se comparent entre eux,
 * mais jamais avec une ligne d'une autre table.
 */
public final class Type {

    /** LISTE : le résultat d'une route qui lit une table, `List<Table>` ; jamais le type d'un champ. */
    public enum Genre { ID, BOOL, INT, TEXT, EMAIL, REF, SECRET, LISTE, ERREUR }

    public final Genre genre;
    /** Vrai si le type porte des bornes (Text et Int seulement). */
    public final boolean borne;
    public final long min;
    public final long max;
    /** Pour ID : la table qui possède la clé. Pour REF : la table visée. Pour LISTE : la table lue. Sinon null. */
    public final String table;
    /** Pour SECRET : le type protégé. Sinon null. */
    public final Type interne;

    private Type(Genre genre, boolean borne, long min, long max, String table, Type interne) {
        this.genre = genre;
        this.borne = borne;
        this.min = min;
        this.max = max;
        this.table = table;
        this.interne = interne;
    }

    public static final Type BOOL = new Type(Genre.BOOL, false, 0, 0, null, null);
    public static final Type INT = new Type(Genre.INT, false, 0, 0, null, null);
    public static final Type TEXT = new Type(Genre.TEXT, false, 0, 0, null, null);
    public static final Type EMAIL = new Type(Genre.EMAIL, false, 0, 0, null, null);
    /** Type d'une construction déjà signalée comme fausse : il fait taire les erreurs en cascade. */
    public static final Type ERREUR = new Type(Genre.ERREUR, false, 0, 0, null, null);

    public static Type id(String table) {
        return new Type(Genre.ID, false, 0, 0, table, null);
    }

    public static Type ref(String table) {
        return new Type(Genre.REF, false, 0, 0, table, null);
    }

    public static Type texteBorne(long min, long max) {
        return new Type(Genre.TEXT, true, min, max, null, null);
    }

    public static Type entierBorne(long min, long max) {
        return new Type(Genre.INT, true, min, max, null, null);
    }

    public static Type secret(Type interne) {
        return new Type(Genre.SECRET, false, 0, 0, null, interne);
    }

    /** `List<Table>` : les lignes d'une table, rendues par une route qui la lit. */
    public static Type liste(String table) {
        return new Type(Genre.LISTE, false, 0, 0, table, null);
    }

    public boolean estErreur() {
        return genre == Genre.ERREUR;
    }

    /** Vrai pour une clé (Id) ou une référence : dans les deux cas « une ligne de table ». */
    public boolean designeUneLigne() {
        return genre == Genre.ID || genre == Genre.REF;
    }

    /** Deux valeurs de ces types peuvent-elles être comparées par == ou != ? */
    public static boolean comparables(Type a, Type b) {
        if (a.designeUneLigne() && b.designeUneLigne()) {
            return a.table.equals(b.table);
        }
        if (a.genre == Genre.SECRET || b.genre == Genre.SECRET) {
            return false;
        }
        // Bool avec Bool, Int avec Int, Text avec Text (les bornes ne comptent pas), Email avec Email.
        return a.genre == b.genre && !a.designeUneLigne();
    }

    /** Pour les messages : « un Bool », « une référence vers `User` »... */
    public String decrire() {
        switch (genre) {
            case ID:
            case REF:
                return "une référence vers la table " + Echappement.nom(table);
            case BOOL:
                return "un Bool";
            case INT:
                return "un Int";
            case TEXT:
                return "un Text";
            case EMAIL:
                return "un Email";
            case SECRET:
                return "un Secret";
            case LISTE:
                return "des lignes de la table " + Echappement.nom(table);
            default:
                return "un type en erreur";
        }
    }
}
