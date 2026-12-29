import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Unisson : ce qui borne `POST /badge/signup` (option `--inscriptions` de Serveur). Une inscription coûte un
 * calcul d'empreinte et une ligne pour toujours : UNE à la fois, donc toujours un calcul libre pour les connexions
 * (Hote.CALCULS en admet deux), et au plus PAR_HEURE dans une fenêtre glissante, adresse déjà prise comprise. Le
 * compte en mémoire reste devant, par serveur : il refuse sans rien demander à la base, et un refus de la base
 * ferme ce serveur FERMETURE. Limite : aucun ne distingue les clients : une rafale ferme l'inscription aux autres
 * jusqu'à une heure (et FERMETURE), jamais la connexion.
 */
final class Inscriptions {

    static final int PAR_HEURE = 20;
    static final long FENETRE = 3_600_000L;
    /** Après un refus de la base, le temps, en ms, où ce serveur ne lui demande plus rien : une rafale ne la charge pas. */
    static final long FERMETURE = 60_000L;

    private final LongSupplier horloge;
    private final Deque<Long> comptees = new ArrayDeque<>();
    private boolean enCours;
    /** Jusqu'à quand la base a dit non, ou null. */
    private Long fermeJusqua;

    Inscriptions() {
        this(() -> System.nanoTime() / 1_000_000L);
    }

    /** Pour les essais : l'horloge est donnée, en millisecondes qui ne reculent pas. */
    Inscriptions(LongSupplier horloge) {
        this.horloge = horloge;
    }

    /** Vrai s'il reste une place, sans rien compter : le corps n'est pas lu sinon. */
    synchronized boolean aDeLaPlace() {
        purger();
        if (fermeJusqua != null && horloge.getAsLong() < fermeJusqua) {
            return false;
        }
        fermeJusqua = null;
        return !enCours && comptees.size() < PAR_HEURE;
    }

    /** Prend la place et compte l'inscription, d'un seul geste ; faux si une autre court ou si l'heure est pleine. */
    synchronized boolean commencer() {
        if (!aDeLaPlace()) {
            return false;
        }
        enCours = true;
        comptees.addLast(horloge.getAsLong());
        return true;
    }

    /**
     * La même, puis la place de la base entière, demandée hors du verrou (celle d'ici est déjà prise : une question à la fois).
     * Refusée ou sans réponse (Etat.Panne, relancée) : celle d'ici est rendue.
     */
    boolean commencer(BooleanSupplier partagee) {
        if (!commencer()) {
            return false;
        }
        boolean admise = false;
        try {
            admise = partagee.getAsBoolean();
            if (!admise) {
                fermer();
            }
            return admise;
        } finally {
            if (!admise) {
                finir(true);
            }
        }
    }

    private synchronized void fermer() {
        fermeJusqua = horloge.getAsLong() + FERMETURE;
    }

    /** Rend la place ; `rien` : aucun calcul n'a eu lieu, elle n'est pas comptée. */
    synchronized void finir(boolean rien) {
        enCours = false;
        if (rien) {
            comptees.pollLast();
        }
    }

    private void purger() {
        long t = horloge.getAsLong();
        while (!comptees.isEmpty() && t - comptees.peekFirst() >= FENETRE) {
            comptees.pollFirst();
        }
    }
}
