import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * tout ce qui borne une attente de l'hôte. Une requête a une échéance, comptée depuis que sa connexion est
 * acceptée : passée, rien de neuf ne commence pour elle. Une base qui ne répond plus n'est plus redemandée à
 * chaque requête (Disjoncteur). Une connexion à la base qui dépasse son heure est coupée par un fil à part
 * (garder), même si elle répond octet par octet : les délais du réseau ne bornent qu'une lecture à la fois. Rien
 * ici ne connaît ni HTTP, ni SQL.
 */
final class Attentes {

    /**
     * Le temps qu'une requête a pour COMMENCER son appel, en ms, depuis que sa connexion est acceptée : la file, la
     * lecture (5 s au plus), l'attente d'une voie.
     */
    static final long DELAI = 8_000;

    /** L'échéance (System.nanoTime) de la requête que ce fil sert ; absente hors du serveur. */
    private static final ThreadLocal<Long> ECHEANCE = new ThreadLocal<>();

    private Attentes() {
    }

    static void poser(long echeance) {
        ECHEANCE.set(echeance);
    }

    static void oter() {
        ECHEANCE.remove();
    }

    /** Vrai si la requête de ce fil a dépassé son échéance ; faux sans échéance. */
    static boolean echue() {
        Long e = ECHEANCE.get();
        return e != null && System.nanoTime() - e >= 0;
    }

    /** Le temps qui reste à attendre, en nanosecondes : jusqu'à l'échéance, ou DELAI pour un fil qui n'en a pas. */
    private static long reste() {
        Long e = ECHEANCE.get();
        return e == null ? DELAI * 1_000_000L : e - System.nanoTime();
    }

    @FunctionalInterface
    private interface Essai {
        boolean pendant(long nanos) throws InterruptedException;
    }

    /** Une place de ce sémaphore, dans l'ordre d'arrivée ; faux si l'échéance est passée, même s'il reste une place. */
    static boolean prendre(Semaphore s) {
        return attendre(n -> s.tryAcquire(n, TimeUnit.NANOSECONDS));
    }

    /** Le même, sans attendre plus de `ms` millisecondes (la part des visiteurs). */
    static boolean prendre(Semaphore s, long ms) {
        return attendre(n -> s.tryAcquire(Math.min(n, ms * 1_000_000L), TimeUnit.NANOSECONDS));
    }

    /** Ce verrou ; faux si l'échéance passe avant. */
    static boolean prendre(ReentrantLock v) {
        return attendre(n -> v.tryLock(n, TimeUnit.NANOSECONDS));
    }

    /** Une interruption n'arrête pas l'attente (elle est bornée) : elle est remise au fil à la fin. */
    private static boolean attendre(Essai essai) {
        long fin = System.nanoTime() + reste();
        boolean interrompu = false;
        try {
            while (true) {
                long n = fin - System.nanoTime();
                if (n <= 0) {
                    return false;
                }
                try {
                    return essai.pendant(n);
                } catch (InterruptedException e) {
                    interrompu = true;
                }
            }
        } finally {
            if (interrompu) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // ------------------------------------------------------------------ le fil de garde

    /** Un seul fil, démon : il ne fait que couper et fermer, jamais une écriture qui attend (ni journal, ni réseau bloquant). */
    private static final ScheduledThreadPoolExecutor GARDE = garde();

    private static ScheduledThreadPoolExecutor garde() {
        ScheduledThreadPoolExecutor g = new ScheduledThreadPoolExecutor(1, travail -> {
            Thread t = new Thread(travail, "hote-garde");
            t.setDaemon(true);
            return t;
        });
        g.setRemoveOnCancelPolicy(true);
        return g;
    }

    /** Joue ce travail dans `ms` millisecondes sur le fil de garde, sauf si ce qui est rendu est annulé avant. */
    static ScheduledFuture<?> garder(long ms, Runnable travail) {
        return GARDE.schedule(travail, Math.max(0, ms), TimeUnit.MILLISECONDS);
    }

    // ------------------------------------------------------------------ la base en panne

    /**
     * après ECHECS réouvertures manquées de suite, plus personne ne demande rien à la base pendant PAUSE ms ; puis UNE
     * demande passe, et la pause repart pour les autres tant qu'elle n'a pas réussi : aucun état à rendre si elle se
     * perd. Une réussite lève tout. Seule une réouverture compte : une page lente ou refusée ne coupe pas les autres.
     */
    static final class Disjoncteur {
        static final int ECHECS = 3;
        static final long PAUSE = 5_000;

        private int suite;
        private long jusqua;
        private final java.util.function.Consumer<String> journal;

        Disjoncteur() {
            this(ligne -> { });
        }

        /** `journal` : où dire que la pause s'ouvre et se lève, une ligne à chaque fois. */
        Disjoncteur(java.util.function.Consumer<String> journal) {
            this.journal = journal;
        }

        /** Une réouverture manquée, dite au journal si elle ouvre la pause. */
        void manquee() {
            if (echec()) {
                journal.accept("base : " + ECHECS + " reouvertures manquees de suite ; une seule tentative toutes les " + PAUSE
                        + " ms, le reste est refuse tout de suite (503)");
            }
        }

        /** Une réouverture faite, dite au journal si elle lève une pause. */
        void faite() {
            if (reussite()) {
                journal.accept("base : elle repond de nouveau, la pause est levee");
            }
        }

        /** Vrai pendant la pause : inutile de commencer quoi que ce soit qui demande une réouverture. */
        synchronized boolean enPause() {
            return suite >= ECHECS && System.nanoTime() - jusqua < 0;
        }

        /** Vrai si l'appelant peut tenter une réouverture. */
        synchronized boolean tenter() {
            if (suite < ECHECS) {
                return true;
            }
            long t = System.nanoTime();
            if (t - jusqua < 0) {
                return false;
            }
            jusqua = t + PAUSE * 1_000_000L;
            return true;
        }

        /** Une réouverture manquée ; vrai si c'est elle qui ouvre la pause. */
        synchronized boolean echec() {
            suite = Math.min(suite + 1, ECHECS + 1);
            if (suite < ECHECS) {
                return false;
            }
            jusqua = System.nanoTime() + PAUSE * 1_000_000L;
            return suite == ECHECS;
        }

        /** La base a répondu ; vrai si une pause était ouverte. */
        synchronized boolean reussite() {
            boolean coupee = suite >= ECHECS;
            suite = 0;
            return coupee;
        }
    }

    // ------------------------------------------------------------------ la file

    /** une file bornée. Pleine ou fermée, elle refuse tout de suite ; fermée, elle réveille qui attend. */
    static final class File<T> {
        private final int taille;
        private final ArrayDeque<T> dedans;
        private boolean fermee;

        File(int taille) {
            this.taille = taille;
            this.dedans = new ArrayDeque<>(taille + 1);
        }

        /** Faux si la file est pleine ou fermée : l'élément reste à l'appelant. */
        synchronized boolean deposer(T t) {
            if (fermee || dedans.size() >= taille) {
                return false;
            }
            dedans.add(t);
            notify();
            return true;
        }

        /** Le plus ancien, attendu s'il le faut ; null quand la file est fermée. */
        synchronized T prendre() {
            boolean interrompu = false;
            while (dedans.isEmpty() && !fermee) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    interrompu = true;
                }
            }
            if (interrompu) {
                Thread.currentThread().interrupt();
            }
            return fermee ? null : dedans.poll();
        }

        /** Ferme la file et rend ce qui y attendait : à l'appelant de le refuser. */
        synchronized List<T> fermer() {
            fermee = true;
            List<T> reste = List.copyOf(dedans);
            dedans.clear();
            notifyAll();
            return reste;
        }
    }
}
