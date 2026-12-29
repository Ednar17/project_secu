package langage.tests;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Lanceur de tests maison (pas de JUnit : la base de confiance reste le JDK).
 *
 * Il exécute, dans un seul processus, toutes les méthodes publiques sans paramètre
 * dont le nom commence par « test » dans les classes listées ci-dessous.
 * Code de retour : 0 si tout passe, 1 si un test échoue ou si aucun test n'a tourné.
 * Un test qui n'a pas pu vérifier (Verif.nonVerifie) n'est compté ni réussi ni échoué :
 * il est affiché à part, et le total le dit.
 *
 * Usage : java -cp out langage.tests.LanceurDeTests <dossier du projet>
 */
public final class LanceurDeTests {

    /** Les classes de tests. Une classe absente de cette liste ne tourne pas : la tenir à jour. */
    private static final Class<?>[] CLASSES = {
        TestsLexique.class,
        TestsSyntaxe.class,
        TestsSemantique.class,
        TestsSecurite.class,
        TestsGraves.class,
        TestsClassement.class,
        TestsOuverture.class,
        TestsAutoPromotion.class,
        TestsBornes.class,
        TestsBudget.class,
        TestsSql.class,
        TestsNoms.class,
        TestsRole.class,
        TestsInstallation.class,
        TestsMineures.class,
        TestsExemples.class,
        TestsLigneRetiree.class,
        TestsInstantane.class,
        TestsLigneDeCommande.class,
        TestsSorties.class,
        TestsLot.class,
        TestsRobustesse.class,
        TestsRoutes.class,
        TestsWasm.class,
        TestsManifeste.class,
        TestsLecture.class,
        TestsHttp.class,
        TestsPages.class,
        TestsUnisson.class,
        TestsFiltres.class,
        TestsModification.class,
        TestsEcriture.class,
        TestsSuppressionParChemin.class,
        TestsBadge.class,
        TestsCampagne.class,
        TestsCampagneSource.class,
        TestsCampagneSorties.class,
        TestsRapport.class,
        TestsSortiesExactes.class,
    };

    private LanceurDeTests() {
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            System.out.println("usage : java -cp out langage.tests.LanceurDeTests <dossier du projet>");
            System.exit(2);
        }
        Outils.racine = Path.of(args[0]).toAbsolutePath().normalize();

        int reussis = 0;
        List<String> echecs = new ArrayList<>();
        List<String> nonVerifies = new ArrayList<>();
        long debut = System.nanoTime();

        for (Class<?> classe : CLASSES) {
            List<Method> methodes = new ArrayList<>();
            for (Method m : classe.getDeclaredMethods()) {
                if (m.getName().startsWith("test") && Modifier.isPublic(m.getModifiers())
                        && m.getParameterCount() == 0) {
                    methodes.add(m);
                }
            }
            methodes.sort(Comparator.comparing(Method::getName));
            int reussisIci = 0;
            for (Method m : methodes) {
                String nom = classe.getSimpleName() + "." + m.getName();
                try {
                    Object instance = classe.getDeclaredConstructor().newInstance();
                    m.invoke(instance);
                    reussis++;
                    reussisIci++;
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof Verif.NonVerifie) {
                        // Ni réussi ni échoué : le test n'a pas pu essayer. Compté et affiché à part.
                        nonVerifies.add(nom + " : " + cause.getMessage());
                    } else {
                        echecs.add(nom + " : " + decrire(cause));
                    }
                } catch (ReflectiveOperationException e) {
                    echecs.add(nom + " : impossible de lancer le test (" + e + ")");
                }
            }
            System.out.println(String.format("%-24s %3d / %3d", classe.getSimpleName(), reussisIci, methodes.size()));
        }

        long millis = (System.nanoTime() - debut) / 1_000_000;
        System.out.println();
        for (String echec : echecs) {
            System.out.println("ECHEC " + echec);
        }
        for (String nonVerifie : nonVerifies) {
            System.out.println("NON VERIFIE " + nonVerifie);
        }
        System.out.println("Tests : " + reussis + " reussis, " + echecs.size() + " echoues, " + nonVerifies.size()
                + " non verifies, en " + millis + " ms.");
        if (reussis + echecs.size() + nonVerifies.size() == 0) {
            System.out.println("ECHEC : aucun test n'a tourne.");
            System.exit(1);
        }
        System.exit(echecs.isEmpty() ? 0 : 1);
    }

    private static String decrire(Throwable cause) {
        if (cause instanceof AssertionError) {
            return String.valueOf(cause.getMessage());
        }
        // Une exception inattendue : on donne aussi l'endroit, c'est un bogue du test ou du compilateur.
        StackTraceElement[] pile = cause.getStackTrace();
        String endroit = pile.length > 0 ? " (" + pile[0] + ")" : "";
        return "exception inattendue " + cause + endroit;
    }
}
