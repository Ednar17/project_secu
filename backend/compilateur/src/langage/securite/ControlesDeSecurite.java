package langage.securite;

import java.util.List;

/** La liste des contrôles de sécurité, dans l'ordre où ils tournent et où le rapport les présente. */
public final class ControlesDeSecurite {

    private ControlesDeSecurite() {
    }

    public static final List<ControleDeSecurite> TOUS = List.of(
            new S001RegleManquante(),
            new S002RegleOuverte(),
            new S003SecretCompare(),
            new S004TexteSansBorne(),
            new S005MoiSousNegation(),
            new S006CycleDeLecture(),
            new S007ExistsSansLien(),
            new S008ExistsSousNegation(),
            new S009ChampDAutorite(),
            new S010PersonnelOuvert(),
            new S011ToutConnecte(),
            new S013AutoPromotion(),
            new S014RequeteSousRegle(),
            new S017UniciteBavarde(),
            // Le dernier : il ne parle que d'un source sans erreur.
            new S016LectureSansBras());
}
