package langage.diagnostic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import langage.Limites;
import langage.diagnostic.Diagnostic.Gravite;

/**
 * Le journal des erreurs et des avertissements d'une compilation.
 *
 * Les erreurs sont bornées : après Limites.MAX_ERREURS erreurs le journal se
 * déclare « plein », ajoute une dernière erreur B004 et ignore la suite. Les
 * phases du compilateur regardent plein() dans leurs boucles pour s'arrêter.
 *
 * Les avertissements ne sont PAS plafonnés : en cacher un, c'est cacher une règle
 * ouverte. Leur nombre reste borné par la taille du source (un par règle au plus).
 */
public final class Journal {

    private final List<Diagnostic> diagnostics = new ArrayList<>();
    private int nbErreurs;
    private boolean plein;

    public void erreur(String code, Position position, String message) {
        if (plein) {
            return;
        }
        if (nbErreurs >= Limites.MAX_ERREURS) {
            plein = true;
            diagnostics.add(new Diagnostic(Gravite.ERREUR, Codes.TROP_D_ERREURS, position,
                    "Plus de " + Limites.MAX_ERREURS + " erreurs : le compilateur s'arrête ici. "
                            + "Corrige les premières et relance."));
            return;
        }
        nbErreurs++;
        diagnostics.add(new Diagnostic(Gravite.ERREUR, code, position, message));
    }

    public void avertissement(String code, Position position, String message) {
        diagnostics.add(new Diagnostic(Gravite.AVERTISSEMENT, code, position, message));
    }

    /** Erreur interne : enregistrée même si le journal est plein, pour ne jamais passer inaperçue. */
    public void erreurInterne(Position position, String message) {
        nbErreurs++;
        diagnostics.add(new Diagnostic(Gravite.ERREUR, Codes.ERREUR_INTERNE, position, message));
    }

    public boolean plein() {
        return plein;
    }

    public boolean aDesErreurs() {
        return nbErreurs > 0;
    }

    /** Le nombre d'erreurs à cet instant : sert à savoir si une étape en a ajouté. */
    public int nbErreurs() {
        return nbErreurs;
    }

    /**
     * Les diagnostics dans un ordre défini : par ligne, puis par colonne, puis par code
     * (et, à égalité complète, dans l'ordre où ils ont été trouvés). L'erreur « trop d'erreurs » reste la dernière.
     */
    public List<Diagnostic> tries() {
        List<Diagnostic> copie = new ArrayList<>(diagnostics);
        copie.sort(Comparator
                .comparing((Diagnostic d) -> d.code().equals(Codes.TROP_D_ERREURS) ? 1 : 0)
                .thenComparing(d -> d.position().ligne())
                .thenComparing(d -> d.position().colonne())
                .thenComparing(Diagnostic::code));
        return copie;
    }

    public List<Diagnostic> avertissements() {
        List<Diagnostic> resultat = new ArrayList<>();
        for (Diagnostic d : tries()) {
            if (!d.estErreur()) {
                resultat.add(d);
            }
        }
        return resultat;
    }
}
