package langage;

import java.util.ArrayList;
import java.util.List;

import langage.diagnostic.Diagnostic;

/**
 * Le résultat d'une compilation : les diagnostics, et les sorties. Les sorties sont null dès qu'il y a une erreur :
 * rien n'est produit à moitié. Sans erreur, le rapport est toujours là ; le schéma seulement si le source a une
 * table, le module (binaire, listing et manifeste ensemble) seulement s'il a une route.
 */
public record Resultat(List<Diagnostic> diagnostics, String schemaSql, String rapport, byte[] moduleWasm,
        String moduleWat, String manifeste) {

    public Resultat {
        boolean erreur = diagnostics.stream().anyMatch(Diagnostic::estErreur);
        boolean incoherent = erreur
                ? schemaSql != null || rapport != null || moduleWasm != null || moduleWat != null || manifeste != null
                : rapport == null || (schemaSql == null && moduleWasm == null) || (moduleWasm == null) != (moduleWat == null)
                        || (moduleWasm == null) != (manifeste == null);
        if (incoherent) {
            throw new IllegalStateException("résultat incohérent : sorties présentes avec des erreurs, ou l'inverse");
        }
    }

    /** Un résultat sans module (un échec, ou un source sans route). */
    public Resultat(List<Diagnostic> diagnostics, String schemaSql, String rapport) {
        this(diagnostics, schemaSql, rapport, null, null, null);
    }

    public boolean reussie() {
        return rapport != null;
    }

    public List<Diagnostic> erreurs() {
        List<Diagnostic> liste = new ArrayList<>();
        for (Diagnostic d : diagnostics) {
            if (d.estErreur()) {
                liste.add(d);
            }
        }
        return liste;
    }

    public List<Diagnostic> avertissements() {
        List<Diagnostic> liste = new ArrayList<>();
        for (Diagnostic d : diagnostics) {
            if (!d.estErreur()) {
                liste.add(d);
            }
        }
        return liste;
    }
}
