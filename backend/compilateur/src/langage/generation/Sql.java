package langage.generation;

import java.nio.charset.StandardCharsets;

/**
 * LA fonction de mise entre guillemets pour le SQL. Tout nom (table, colonne,
 * politique, rôle, alias de sous-requête) passe par identifiant(), sans exception.
 *
 * Première barrière : le lexer n'accepte que [A-Za-z_][A-Za-z0-9_]* et 63 caractères.
 * Seconde barrière, ici : le nom est toujours entre guillemets doubles, et tout
 * guillemet qu'il contiendrait est doublé. Un nom entre guillemets n'est jamais lu
 * comme un mot réservé ("user", "select") ni mis en minuscules par PostgreSQL.
 *
 * Il n'y a pas de fonction pour les littéraux de texte libre : aucun texte du source n'est
 * écrit en littéral, sauf des NOMS (table, colonne) dans le bloc final de vérification des
 * droits, et seulement après litteralDeNom, qui n'accepte que [A-Za-z_][A-Za-z0-9_]*.
 */
public final class Sql {

    private Sql() {
    }

    /** PostgreSQL tronque en silence au-delà de 63 octets : on refuse avant. */
    public static final int LONGUEUR_MAX_EN_OCTETS = 63;

    public static String identifiant(String nom) {
        if (nom == null || nom.isEmpty()) {
            throw new IllegalArgumentException("identifiant SQL vide");
        }
        if (nom.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("identifiant SQL avec un caractère nul");
        }
        if (nom.getBytes(StandardCharsets.UTF_8).length > LONGUEUR_MAX_EN_OCTETS) {
            throw new IllegalArgumentException("identifiant SQL de plus de 63 octets");
        }
        return "\"" + nom.replace("\"", "\"\"") + "\"";
    }

    /**
     * Un nom du langage à écrire DANS un littéral (le bloc de vérification des droits : nom de table
     * pour regclass, nom de colonne). Seuls les noms faits de lettres ASCII, de chiffres et de « _ »
     * passent, ceux que le lexer accepte : aucun ne peut contenir d'apostrophe ni de guillemet.
     * Tout autre texte lève : c'est un bogue, la compilation échoue (I001) au lieu d'écrire un littéral douteux.
     */
    public static String litteralDeNom(String nom) {
        if (nom == null || nom.isEmpty() || nom.length() > LONGUEUR_MAX_EN_OCTETS) {
            throw new IllegalArgumentException("nom vide ou trop long pour un littéral");
        }
        for (int k = 0; k < nom.length(); k++) {
            char ch = nom.charAt(k);
            boolean permis = (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || ch == '_'
                    || (ch >= '0' && ch <= '9' && k > 0);
            if (!permis) {
                throw new IllegalArgumentException("nom hors des identifiants du langage dans un littéral");
            }
        }
        return nom;
    }

    /** Le schéma où vont toutes les tables : écrit partout, pour ne jamais dépendre du chemin de recherche. */
    public static final String SCHEMA = "public";

    /** Une table, toujours qualifiée par son schéma : "public"."Note" ne peut pas désigner une table du système. */
    public static String table(String nom) {
        return identifiant(SCHEMA) + "." + identifiant(nom);
    }

    /** table.colonne, les deux entre guillemets (dans une règle, la ligne se désigne par le nom de sa table). */
    public static String colonne(String table, String colonne) {
        return identifiant(table) + "." + identifiant(colonne);
    }
}
