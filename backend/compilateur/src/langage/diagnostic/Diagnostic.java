package langage.diagnostic;

/** Une erreur ou un avertissement : toujours un endroit, un code stable, un message. */
public record Diagnostic(Gravite gravite, String code, Position position, String message) {

    public enum Gravite {
        ERREUR("erreur"),
        AVERTISSEMENT("avertissement");

        public final String libelle;

        Gravite(String libelle) {
            this.libelle = libelle;
        }
    }

    public boolean estErreur() {
        return gravite == Gravite.ERREUR;
    }

    /** Forme affichée : fichier:ligne:colonne: erreur S001: message */
    @Override
    public String toString() {
        return Echappement.chemin(position.fichier()) + ":" + position.ligne() + ":" + position.colonne()
                + ": " + gravite.libelle + " " + code + ": " + message;
    }
}
