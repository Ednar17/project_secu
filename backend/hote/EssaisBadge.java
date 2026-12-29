import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 *  - BD01 à BD11 : le magasin des sessions (hote\Sessions.java), à l'horloge injectée ; BD12 : ses deux horloges ;
 *    BD13 : fermer toutes les sessions d'une identité ; BD15 : des histoires tirées au hasard, comparées pas à pas
 *    à un magasin naïf ; BD16 : de même pour le limiteur et le quota ;
 *  - BD20 à BD28 : les empreintes (hote\Empreintes.java) ; BD29 : la mesure du temps d'un hachage, une ligne
 *    MESURE ; BD32 : le temps d'une vérification ne dit pas les itérations stockées ;
 *  - BD30 et BD31 : le limiteur des connexions (Hote.Limiteur), à l'horloge injectée ; BD33 : la voie des jetons
 *    d'appareil, son plafond en tout et la file transmise au jeton neuf ;
 *  - VR01 à VR27 : les verrous de l'état partagé entre les fils (hote\EssaisVerrous.java).
 *
 * Usage : java -cp &lt;classes&gt; EssaisBadge &lt;racine du projet&gt;
 * Code de retour : 0 si aucune ligne n'est ECHOUE, 1 sinon, 2 si les essais ne peuvent pas tourner.
 */
public final class EssaisBadge {

    private EssaisBadge() {
    }

    private static int reussis;
    private static int echoues;
    private static int nonVerifies;
    private static final SecureRandom ALEA = new SecureRandom();

    private static void ligne(boolean ok, String id, String groupe, String texte) {
        if (ok) {
            reussis++;
        } else {
            echoues++;
        }
        System.out.println(String.format("%-7s %-5s [%s] %s", ok ? "REUSSI" : "ECHOUE", id, groupe, Hote.texte(texte)));
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.out.println("ECHEC : il faut un argument, la racine du projet.");
            System.exit(2);
        }
        Path racine = Path.of(args[0]).toAbsolutePath().normalize();
        Path source = racine.resolve("hote").resolve("Sessions.java");
        if (!Files.isRegularFile(source)) {
            System.out.println("ECHEC : source du magasin absent : " + source);
            System.exit(2);
        }
        System.out.println("Badge, Java " + System.getProperty("java.version") + " ; sessions :"
                + " absolue " + Sessions.ABSOLUE + ", inactivite " + Sessions.INACTIVITE + ", " + Sessions.PAR_UTILISATEUR
                + " par utilisateur, " + Sessions.EN_TOUT + " en tout ; empreintes : " + Empreintes.NOM + ", "
                + Empreintes.ITERATIONS + " iterations (plancher " + Empreintes.PLANCHER + ", plafond " + Empreintes.PLAFOND
                + ")");
        sessions(Files.readString(source, StandardCharsets.UTF_8));
        deuxHorloges(Files.readString(racine.resolve("hote").resolve("Hote.java"), StandardCharsets.UTF_8));
        histoires();
        essaisTires();
        appareilsTires();
        bords();
        empreintes();
        formeNfc();
        adresses();
        bordsDesEmpreintes(Files.readString(racine.resolve("hote").resolve("Empreintes.java"), StandardCharsets.UTF_8));
        limiteur();
        EssaisVerrous.jouer(EssaisBadge::ligne);
        mesure();
        System.out.println();
        System.out.println("Badge : " + reussis + " REUSSI, " + echoues + " ECHOUE, " + nonVerifies + " NON VERIFIE.");
        System.exit(echoues == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ l'horloge des essais

    /** Une horloge que l'essai règle à la milliseconde. */
    static final class Horloge extends Clock {
        long ms;

        Horloge(long ms) {
            this.ms = ms;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(ms);
        }

        @Override
        public long millis() {
            return ms;
        }
    }

    private static final long T0 = 1_766_300_000_000L;
    private static final Pattern BASE64URL_43 = Pattern.compile("[A-Za-z0-9_-]{43}");

    // ------------------------------------------------------------------ BD15 : des histoires tirées au hasard

    private static final long GRAINE_DES_HISTOIRES = 20261222L;
    private static final int HISTOIRES = 300;
    private static final int PAS = 400;

    /** Une session du magasin naïf : ce qu'un registre tenu à la main en retiendrait, rien de plus. */
    private static final class Ligne {
        final UUID qui;
        final Sessions.Ouverture jetons;
        /** Ouverture et dernier usage, à l'heure murale puis au compteur. */
        final long[] ouverte;
        long[] vue;
        boolean fermee;
        Sessions.Badge badge;

        Ligne(UUID qui, Sessions.Ouverture jetons, long t, long m) {
            this.qui = qui;
            this.jetons = jetons;
            this.ouverte = new long[] {t, m};
            this.vue = new long[] {t, m};
        }

        boolean ouverteA(long t, long m, long absolue, long inactivite) {
            long[] maintenant = {t, m};
            for (int h = 0; h < 2 && !fermee; h++) {
                fermee = maintenant[h] < vue[h] || maintenant[h] >= ouverte[h] + absolue
                        || maintenant[h] >= vue[h] + inactivite;
            }
            return !fermee;
        }
    }

    /**
     * BD15 : HISTOIRES suites de PAS opérations tirées au hasard (graine fixe) sur un petit magasin (1 000 ms, 200 ms,
     * 3 sessions par utilisateur, 7 en tout, 4 utilisateurs) ; après chacune, la réponse du magasin est celle d'un
     * registre naïf. Les deux horloges avancent et reculent séparément, souvent jusqu'à une échéance exacte. Les
     * essais BD04 à BD14b jouent des suites choisies ; celui-ci joue celles à quoi personne n'a pensé.
     */
    private static void histoires() {
        String g = "sessions";
        java.util.Random h = new java.util.Random(GRAINE_DES_HISTOIRES);
        long absolue = 1000;
        long inactivite = 200;
        java.util.Map<String, Integer> joue = new java.util.TreeMap<>();
        String ecart = null;
        int pas = 0;
        for (int n = 0; n < HISTOIRES && ecart == null; n++) {
            Horloge murale = new Horloge(T0);
            long[] compteur = {h.nextInt(1000) - 500};
            Sessions s = new Sessions(murale, () -> compteur[0], Duration.ofMillis(absolue), Duration.ofMillis(inactivite), 3,
                    7);
            Sessions autre = new Sessions(murale, () -> compteur[0], Duration.ofMillis(absolue),
                    Duration.ofMillis(inactivite), 3, 7);
            UUID[] qui = {UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()};
            Sessions.Badge etranger = autre.trouver(autre.ouvrir(qui[0]).session());
            List<Ligne> registre = new ArrayList<>();
            for (int k = 0; k < PAS && ecart == null; k++, pas++) {
                long t = murale.ms;
                long m = compteur[0];
                Ligne l = registre.isEmpty() ? null : registre.get(Math.max(0, registre.size() - 1 - h.nextInt(12)));
                String op;
                Object attendu;
                Object vu;
                int de = 3 + h.nextInt(17);
                if (de < 6) {
                    // Le temps : les deux horloges ensemble, ou une seule, parfois en arrière, parfois jusqu'à une échéance.
                    long d = l != null && h.nextInt(6) == 0 ? l.vue[0] + inactivite - t - h.nextInt(2)
                            : l != null && h.nextInt(12) == 0 ? l.ouverte[0] + absolue - t - h.nextInt(2)
                            : h.nextInt(40) == 0 ? -h.nextInt(60) : h.nextInt(50);
                    int quelles = h.nextInt(8);
                    murale.ms += quelles == 0 ? 0 : d;
                    compteur[0] += quelles == 1 ? 0 : d;
                    op = d < 0 ? "horloge reculee" : "horloge avancee";
                    attendu = vu = "";
                } else if (de < 10 || l == null) {
                    UUID u = qui[h.nextInt(qui.length)];
                    List<Ligne> vivantes = new ArrayList<>();
                    List<Ligne> siennes = new ArrayList<>();
                    for (Ligne x : registre) {
                        if (x.ouverteA(t, m, absolue, inactivite)) {
                            vivantes.add(x);
                            if (x.qui.equals(u)) {
                                siennes.add(x);
                            }
                        }
                    }
                    if (siennes.size() == 3) {
                        siennes.get(0).fermee = true;
                        vivantes.remove(siennes.get(0));
                    }
                    Sessions.Ouverture o = s.ouvrir(u);
                    op = vivantes.size() >= 7 ? "ouvrir, plein" : siennes.size() == 3 ? "ouvrir, la plus ancienne fermee"
                            : "ouvrir";
                    attendu = vivantes.size() < 7;
                    vu = o != null;
                    if (o != null) {
                        registre.add(new Ligne(u, o, t, m));
                    }
                } else if (de < 14) {
                    boolean usage = h.nextBoolean();
                    boolean ouverte = l.ouverteA(t, m, absolue, inactivite);
                    Sessions.Badge b = usage ? s.trouver(l.jetons.session()) : s.chercher(l.jetons.session());
                    op = (usage ? "trouver" : "chercher") + (ouverte ? "" : ", fermee");
                    attendu = ouverte ? l.qui : null;
                    vu = b == null ? null : b.identite();
                    if (ouverte && usage) {
                        l.vue = new long[] {t, m};
                    }
                    l.badge = b == null ? l.badge : b;
                } else if (de < 16) {
                    Ligne d = registre.get(h.nextInt(registre.size()));
                    boolean ouverte = l.badge != null && l.ouverteA(t, m, absolue, inactivite);
                    boolean bon = h.nextBoolean();
                    String jeton = bon ? l.jetons.jeton() : h.nextBoolean() ? d.jetons.jeton() : l.jetons.session();
                    op = "jetonValide" + (ouverte ? "" : ", fermee") + (jeton.equals(l.jetons.jeton()) ? "" : ", faux");
                    attendu = ouverte && jeton.equals(l.jetons.jeton());
                    vu = s.jetonValide(l.badge, jeton);
                    if ((Boolean) attendu) {
                        l.vue = new long[] {t, m};
                    }
                } else if (de < 17) {
                    boolean ouverte = l.badge != null && l.ouverteA(t, m, absolue, inactivite);
                    op = "jetonDe" + (ouverte ? "" : ", fermee");
                    attendu = ouverte ? l.jetons.jeton() : null;
                    vu = s.jetonDe(l.badge);
                    if (ouverte) {
                        l.vue = new long[] {t, m};
                    }
                } else if (de < 18) {
                    boolean sans = h.nextInt(4) == 0;
                    op = sans ? "fermer, badge d'un autre magasin" : "fermer";
                    // fermer ne regarde pas l'heure : une session échue que personne n'a encore vue se ferme aussi.
                    attendu = !sans && l.badge != null && !l.fermee;
                    vu = s.fermer(sans ? etranger : l.badge);
                    l.fermee |= (Boolean) attendu;
                } else if (de < 19 && h.nextInt(4) == 0) {
                    UUID u = qui[h.nextInt(qui.length)];
                    int fermees = 0;
                    for (Ligne x : registre) {
                        if (!x.fermee && x.qui.equals(u)) {
                            x.fermee = true;
                            fermees++;
                        }
                    }
                    op = "fermerToutesDe";
                    attendu = fermees;
                    vu = s.fermerToutesDe(u);
                } else {
                    int ouvertes = 0;
                    for (Ligne x : registre) {
                        ouvertes += x.ouverteA(t, m, absolue, inactivite) ? 1 : 0;
                    }
                    op = "ouvertes";
                    attendu = ouvertes;
                    vu = s.ouvertes();
                }
                joue.merge(op, 1, Integer::sum);
                if (!java.util.Objects.equals(attendu, vu)) {
                    ecart = "histoire " + n + ", pas " + k + ", " + op + " : le registre dit "
                            + (attendu instanceof String ? "un jeton" : attendu) + ", le magasin "
                            + (vu instanceof String ? "un jeton" : vu);
                }
            }
        }
        boolean tout = joue.keySet().containsAll(List.of("horloge reculee", "horloge avancee", "ouvrir", "ouvrir, plein",
                "ouvrir, la plus ancienne fermee", "trouver", "trouver, fermee", "chercher", "chercher, fermee",
                "jetonValide", "jetonValide, faux", "jetonValide, fermee", "jetonDe", "jetonDe, fermee", "fermer",
                "fermer, badge d'un autre magasin", "fermerToutesDe", "ouvertes"));
        ligne(ecart == null && tout && pas == HISTOIRES * PAS, "BD15", g, "iteration 4 : " + HISTOIRES + " histoires de " + PAS
                + " operations tirees (graine " + GRAINE_DES_HISTOIRES + "), le magasin compare pas a pas a un registre naif :"
                + " ecart " + (ecart == null ? "aucun" : ecart) + " ; ce qui a ete joue : " + joue);
    }

    // ------------------------------------------------------------------ BD16 : des essais de connexion tirés au hasard

    /** Un essai admis, dans le registre naïf : sa voie (0 : l'adresse ; 1 : l'appareil ; 2 : une création), sa clé, son heure. */
    private static final class Admis {
        final int voie;
        String cle;
        final long t;

        Admis(int voie, String cle, long t) {
            this.voie = voie;
            this.cle = cle;
            this.t = t;
        }
    }

    /** Combien d'essais admis de cette voie, de cette clé (null : toutes), dans la fenêtre qui finit maintenant. */
    private static int comptes(List<Admis> registre, int voie, String cle, long t, long fenetre) {
        int n = 0;
        for (Admis a : registre) {
            n += a.voie == voie && (cle == null || a.cle.equals(cle)) && t - a.t < fenetre ? 1 : 0;
        }
        return n;
    }

    /**
     * BD16 : HISTOIRES suites de PAS essais tirés au hasard sur un limiteur (3 par clé, 8 en tout par minute, une
     * fenêtre d'une seconde, d'une minute ou de trois) et un quota (3 par identité) ; après chacun, la réponse est
     * celle d'un registre naïf qui garde tout et recompte. Dans TOUTE fenêtre glissante, jamais plus d'essais admis
     * que le plafond ; et jamais un refus de trop, qui fermerait la porte à quelqu'un sans raison.
     */
    private static void essaisTires() {
        java.util.Random h = new java.util.Random(GRAINE_DES_HISTOIRES);
        java.util.Map<String, Integer> joue = new java.util.TreeMap<>();
        String ecart = null;
        int pas = 0;
        for (int n = 0; n < HISTOIRES && ecart == null; n++) {
            long[] t = {h.nextInt(1000) - 500};
            long fenetre = new long[] {1_000, 60_000, 180_000}[n % 3];
            Hote.Limiteur l = new Hote.Limiteur(() -> t[0], 3, 8, fenetre);
            Hote.Quota q = new Hote.Quota(() -> t[0], 3, fenetre);
            UUID[] qui = {UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()};
            List<Admis> registre = new ArrayList<>();
            int neuves = 0;
            for (int k = 0; k < PAS && ecart == null; k++, pas++) {
                // Le temps avance, parfois jusqu'à la milliseconde où un essai admis sort de sa fenêtre, ou celle d'avant :
                // un des derniers, ou le plus ancien encore compté dans la minute de sa voie.
                Admis a = registre.isEmpty() ? null : registre.get(Math.max(0, registre.size() - 1 - h.nextInt(10)));
                long sort = h.nextBoolean() ? fenetre : 60_000;
                if (h.nextBoolean()) {
                    int v = h.nextInt(3);
                    a = registre.stream().filter(x -> x.voie == v && t[0] - x.t < 60_000).findFirst().orElse(null);
                    sort = 60_000;
                }
                long sortie = a == null ? 0 : a.t + sort - t[0] - h.nextInt(2);
                t[0] += h.nextInt(5) == 0 ? Math.max(0, sortie) : h.nextInt(3) == 0 ? h.nextInt(20_000) : h.nextInt(200);
                int voie = h.nextInt(3);
                String cle = voie == 2 ? String.valueOf(h.nextInt(3)) : voie == 1 && neuves > 0 && h.nextInt(3) > 0 ? "neuve "
                        + neuves : "cle " + h.nextInt(4);
                boolean place = comptes(registre, voie, null, t[0], voie == 2 ? 1 : 60_000) < 8 || voie == 2;
                boolean attendu = place && comptes(registre, voie, cle, t[0], fenetre) < 3;
                // aDeLaPlace retire aussi les essais échus : la demander chaque fois cacherait un essayer qui les garde.
                boolean placeDite = voie == 2 ? attendu : place;
                boolean dit = h.nextBoolean() ? placeDite : voie == 0 ? l.aDeLaPlace() : voie == 1
                        ? l.aDeLaPlacePourLesAppareils() : q.aDeLaPlace(qui[Integer.parseInt(cle)]);
                boolean vu = voie == 0 ? l.essayer(cle) : voie == 1 ? l.essayerParLAppareil(cle)
                        : q.essayer(qui[Integer.parseInt(cle)]);
                String op = List.of("adresse", "appareil", "creation").get(voie) + (attendu ? "" : place ? ", sa file pleine"
                        : ", plein en tout");
                joue.merge(op, 1, Integer::sum);
                if (attendu) {
                    registre.add(new Admis(voie, cle, t[0]));
                }
                if (vu != attendu || dit != placeDite) {
                    ecart = "histoire " + n + ", pas " + k + ", " + op + " : le registre dit " + attendu + ", l'hote " + vu
                            + " (de la place : " + dit + ")";
                }
                if (voie == 1 && attendu && h.nextInt(3) == 0) {
                    neuves++;
                    l.transmettre(cle, "neuve " + neuves);
                    for (Admis x : registre) {
                        if (x.voie == 1 && x.cle.equals(cle)) {
                            x.cle = "neuve " + neuves;
                        }
                    }
                }
            }
        }
        boolean tout = joue.keySet().containsAll(List.of("adresse", "adresse, sa file pleine", "adresse, plein en tout",
                "appareil", "appareil, sa file pleine", "appareil, plein en tout", "creation", "creation, sa file pleine"));
        ligne(ecart == null && tout && pas == HISTOIRES * PAS, "BD16", "limiteur", "iteration 4 : " + HISTOIRES + " histoires"
                + " de " + PAS + " essais tires, le limiteur et le quota compares pas a pas a un registre naif : ecart "
                + (ecart == null ? "aucun" : ecart) + " ; ce qui a ete joue : " + joue);
    }

    // ------------------------------------------------------------------ BD17 : des jetons d'appareil tirés au hasard

    /** Un jeton d'appareil posé, dans le registre naïf : l'adresse connectée, et sa pose aux deux horloges. */
    private record Pose(String jeton, String adresse, long t, long m) {
        boolean vit(long t2, long m2) {
            return t2 >= t && m2 >= m && t2 < t + Hote.Appareils.DUREE && m2 < m + Hote.Appareils.DUREE;
        }
    }

    /**
     * BD17 : 60 histoires d'opérations tirées au hasard sur les jetons d'appareil, comparées pas à pas à un registre
     * naïf : poser (au plus 5 par adresse et 1 000 en tout, le plus ancien sort), valide (l'empreinte du jeton, pour
     * SON adresse seulement), connu, retirer, poses ; les deux horloges avancent et reculent séparément, souvent
     * jusqu'à la milliseconde des 30 jours. Une histoire sur dix a assez d'adresses pour remplir le plafond en tout.
     */
    private static void appareilsTires() {
        java.util.Random h = new java.util.Random(GRAINE_DES_HISTOIRES);
        long duree = Hote.Appareils.DUREE;
        java.util.Map<String, Integer> joue = new java.util.TreeMap<>();
        String ecart = null;
        for (int n = 0; n < 60 && ecart == null; n++) {
            boolean foule = n % 10 == 0;
            Horloge murale = new Horloge(T0);
            long[] compteur = {h.nextInt(1000) - 500};
            Hote.Appareils a = new Hote.Appareils(murale, () -> compteur[0]);
            List<Pose> vivants = new ArrayList<>();
            List<Pose> tous = new ArrayList<>();
            for (int k = 0; k < (foule ? 3000 : 400) && ecart == null; k++) {
                int de = foule && h.nextInt(4) > 0 ? 3 : h.nextInt(12);
                Pose p = tous.isEmpty() ? null : h.nextBoolean() && !vivants.isEmpty() ? vivants.get(h.nextInt(vivants.size()))
                        : tous.get(Math.max(0, tous.size() - 1 - h.nextInt(20)));
                String op;
                Object attendu;
                Object vu;
                if (de < 2) {
                    long d = p != null && h.nextInt(foule ? 200 : 3) == 0 ? p.t + duree - murale.ms - h.nextInt(2)
                            : h.nextInt(foule ? 400 : 40) == 0 ? -h.nextInt(60)
                            : (long) (h.nextDouble() * (foule ? 1000 : duree / 20));
                    int quelles = h.nextInt(8);
                    murale.ms += quelles == 0 ? 0 : d;
                    compteur[0] += quelles == 1 ? 0 : d;
                    joue.merge(d < 0 ? "horloge reculee" : "horloge avancee", 1, Integer::sum);
                    continue;
                }
                long t = murale.ms;
                long m = compteur[0];
                int pour = de >= 5 && de < 8 ? h.nextInt(4) : 3;
                if (de != 11 && pour != 1) {
                    // Un jeton vu mort l'est pour toujours ; sans adresse, ou mal formé, l'hôte refuse sans regarder l'heure.
                    vivants.removeIf(x -> !x.vit(t, m));
                }
                if (de < 5 || p == null) {
                    String adresse = "adresse " + h.nextInt(foule ? 600 : 6);
                    List<Pose> siennes = vivants.stream().filter(x -> x.adresse.equals(adresse)).toList();
                    op = "poser";
                    if (siennes.size() == 5) {
                        vivants.remove(siennes.get(0));
                        op = "poser, la plus ancienne de l'adresse sort";
                    } else if (vivants.size() == 1000) {
                        vivants.remove(0);
                        op = "poser, la plus ancienne de toutes sort";
                    }
                    String jeton = a.poser(adresse);
                    Pose neuve = new Pose(jeton, adresse, t, m);
                    vivants.add(neuve);
                    tous.add(neuve);
                    attendu = vivants.size();
                    vu = BASE64URL_43.matcher(jeton).matches() ? a.poses() : jeton;
                } else if (de < 8) {
                    boolean vit = vivants.contains(p);
                    op = "valide" + (vit ? "" : ", mort") + (pour == 0 ? ", une autre adresse" : pour == 1 ? ", sans adresse"
                            : "");
                    attendu = vit && pour > 1 ? Hote.sha256(utf8(p.jeton)) : null;
                    vu = a.valide(p.jeton, pour == 0 ? p.adresse + "0" : pour == 1 ? null : p.adresse);
                } else if (de < 10) {
                    op = "connu" + (vivants.contains(p) ? "" : ", mort");
                    attendu = vivants.contains(p);
                    vu = a.connu(p.jeton);
                } else if (de == 10) {
                    op = "retirer";
                    a.retirer(Hote.sha256(utf8(p.jeton)));
                    vivants.remove(p);
                    attendu = vivants.size();
                    vu = a.poses();
                } else {
                    op = "mal forme";
                    String faux = h.nextBoolean() ? p.jeton.substring(1) : p.jeton.substring(1) + "!\u00e9 =".charAt(h.nextInt(4));
                    attendu = "null false";
                    vu = a.valide(faux, p.adresse) + " " + a.connu(faux);
                }
                joue.merge(op, 1, Integer::sum);
                if (!java.util.Objects.equals(attendu, vu)) {
                    ecart = "histoire " + n + ", pas " + k + ", " + op + " : le registre dit " + attendu + ", l'hote " + vu;
                }
            }
            for (Pose p : ecart == null ? tous : List.<Pose>of()) {
                vivants.removeIf(x -> !x.vit(murale.ms, compteur[0]));
                if (a.connu(p.jeton) != vivants.contains(p)) {
                    ecart = "histoire " + n + ", a la fin, un jeton " + (vivants.contains(p) ? "vivant oublie" : "mort garde");
                }
            }
        }
        boolean tout = joue.keySet().containsAll(List.of("horloge avancee", "horloge reculee", "poser",
                "poser, la plus ancienne de l'adresse sort", "poser, la plus ancienne de toutes sort", "valide", "valide, mort",
                "valide, une autre adresse", "valide, sans adresse", "connu", "connu, mort", "retirer", "mal forme"));
        ligne(ecart == null && tout, "BD17", "appareils", "iteration 6 : 60 histoires d'operations tirees (graine "
                + GRAINE_DES_HISTOIRES + "), les jetons d'appareil compares pas a pas a un registre naif : ecart "
                + (ecart == null ? "aucun" : ecart) + " ; ce qui a ete joue : " + joue);
    }

    /**
     * BD18 : quatre bords que la même campagne a montrés sans essai. La durée absolue d'une session, atteinte à UNE
     * horloge seulement ; la forme d'un jeton, caractère par caractère ; une file d'appareil vide, qui doit sortir de
     * la mémoire du limiteur ; les plafonds et les horloges que les constructeurs refusent, et le plus petit qu'ils
     * admettent.
     */
    private static void bords() throws Exception {
        String absolue = "";
        for (int h = 0; h < 2; h++) {
            for (int avant = 1; avant >= 0; avant--) {
                Horloge murale = new Horloge(T0);
                long[] compteur = {0};
                Sessions s = new Sessions(murale, () -> compteur[0], Duration.ofMillis(1000), Duration.ofMillis(600), 1, 1);
                String jeton = s.ouvrir(UUID.randomUUID()).session();
                murale.ms += 500;
                compteur[0] += 500;
                s.trouver(jeton);
                murale.ms += h == 0 ? 500 - avant : 1;
                compteur[0] += h == 1 ? 500 - avant : 1;
                absolue += s.trouver(jeton) != null ? "1" : "0";
            }
        }
        int admis = 0;
        boolean forme = !Sessions.bienForme(null) && !Sessions.bienForme("") && !Sessions.bienForme("A".repeat(42))
                && !Sessions.bienForme("A".repeat(44));
        for (int c = 0; c <= 0xFFFF; c++) {
            boolean bon = c < 128 && "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".indexOf(c) >= 0;
            forme &= Sessions.bienForme((char) c + "A".repeat(42)) == bon && Sessions.bienForme("A".repeat(42) + (char) c) == bon;
            admis += bon ? 1 : 0;
        }
        long[] t = {0};
        Hote.Limiteur l = new Hote.Limiteur(() -> t[0], 1, 1, 1);
        Field f = Hote.Limiteur.class.getDeclaredField("parAppareil");
        f.setAccessible(true);
        int files = 0;
        for (int k = 0; k < 50; k++) {
            files += l.essayerParLAppareil("appareil " + k) ? 1 : 0;
            t[0] += Hote.Limiteur.FENETRE_EN_TOUT;
        }
        int restent = ((Map<?, ?>) f.get(l)).size();
        java.util.function.LongSupplier zero = () -> 0L;
        List<java.util.concurrent.Callable<Object>> refuses = List.of(() -> new Hote.Limiteur(null, 1, 1, 1),
                () -> new Hote.Limiteur(zero, 0, 1, 1), () -> new Hote.Limiteur(zero, 1, 0, 1),
                () -> new Hote.Limiteur(zero, 1, 1, 0), () -> new Hote.Quota(null, 1, 1), () -> new Hote.Quota(zero, 0, 1),
                () -> new Hote.Quota(zero, 1, 0), () -> new Hote.Appareils(null, zero),
                () -> new Hote.Appareils(new Horloge(T0), null));
        int refus = 0;
        for (java.util.concurrent.Callable<Object> c : refuses) {
            try {
                c.call();
            } catch (IllegalArgumentException e) {
                refus++;
            }
        }
        boolean petit = new Hote.Quota(zero, 1, 1).essayer(new UUID(0, 1));
        ligne(absolue.equals("1010") && forme && admis == 64 && files == 50 && restent == 1 && refus == refuses.size() && petit,
                "BD18", "sessions", "iteration 6 : la duree absolue atteinte a une seule horloge, l'heure murale puis le compteur,"
                + " une milliseconde avant et a l'instant exact : " + absolue + " (1010 attendu) ; la forme d'un jeton, les 65536"
                + " caracteres au debut et a la fin : " + (forme ? "juste" : "FAUSSE") + ", " + admis + " admis ; 50 essais de 50"
                + " appareils, un par minute : " + files + " admis, " + restent + " file encore suivie ; " + refus + " sur "
                + refuses.size() + " constructions impossibles refusees ; un plafond de 1 admet un essai : " + petit);
    }

    // ------------------------------------------------------------------ BD01 à BD11 : le magasin des sessions

    private static void sessions(String source) throws Exception {
        String g = "sessions";
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        // BD01 : la forme des deux jetons (les horloges de l'hôte).
        Sessions s = new Sessions(Clock.systemUTC(), () -> System.nanoTime() / 1_000_000L, Sessions.ABSOLUE,
                Sessions.INACTIVITE, Sessions.PAR_UTILISATEUR, Sessions.EN_TOUT);
        Sessions.Ouverture o = s.ouvrir(a);
        boolean forme = o != null && BASE64URL_43.matcher(o.session()).matches() && BASE64URL_43.matcher(o.jeton()).matches()
                && Base64.getUrlDecoder().decode(o.session()).length == 32 && Base64.getUrlDecoder().decode(o.jeton()).length
                == 32 && !o.session().equals(o.jeton()) && !o.toString().contains(o.session());
        ligne(forme, "BD01", g, "les deux jetons d'une session : 43 caracteres de l'alphabet base64url, 32 octets chacun,"
                + " differents ; l'ouverture ne les montre pas dans son texte");

        // BD02 : 10 000 sessions, 20 000 jetons tous différents.
        Sessions grand = new Sessions(new Horloge(T0), Sessions.ABSOLUE, Sessions.INACTIVITE, 10_000, 10_000);
        Set<String> vus = new HashSet<>();
        boolean tous = true;
        for (int k = 0; k < 10_000; k++) {
            Sessions.Ouverture x = grand.ouvrir(a);
            tous &= x != null && vus.add(x.session()) && vus.add(x.jeton());
        }
        ligne(tous && vus.size() == 20_000 && grand.ouvertes() == 10_000, "BD02", g, "10 000 sessions ouvertes : 20 000"
                + " jetons tous differents (un controle de bon sens, pas une preuve de hasard)");

        // BD03 : ce qui ne donne aucune identité.
        Horloge h = new Horloge(T0);
        s = new Sessions(h, Sessions.ABSOLUE, Sessions.INACTIVITE, 5, 100);
        o = s.ouvrir(a);
        String t = o.session();
        List<String> faux = new ArrayList<>(List.of("", t + "A", t.substring(0, 42), "+" + t.substring(1),
                "/" + t.substring(1), t.substring(0, 42) + "=", "\u00e9" + t.substring(1), " " + t.substring(1),
                t.substring(0, 42) + " ", aleatoire43(), o.jeton()));
        boolean aucun = s.trouver(null) == null;
        List<String> donnent = new ArrayList<>();
        for (String f : faux) {
            if (s.trouver(f) != null) {
                donnent.add("n" + faux.indexOf(f));
            }
        }
        aucun &= donnent.isEmpty();
        Sessions.Badge temoin = s.trouver(t);
        ligne(aucun && temoin != null && temoin.identite().equals(a), "BD03", g, "un jeton absent, vide, inconnu, d'un"
                + " caractere de trop ou de moins, d'un autre alphabet, ou le jeton contre les requetes forgees : aucune"
                + " identite" + (donnent.isEmpty() ? "" : " (donnent une identite : " + donnent + ")") + " ; temoin : le"
                + " bon jeton donne A");

        // BD04 : l'échéance absolue (l'inactivité plus longue que l'absolue, pour ne voir que l'absolue).
        h = new Horloge(T0);
        s = new Sessions(h, Duration.ofHours(12), Duration.ofHours(13), 5, 100);
        o = s.ouvrir(a);
        long douze = Duration.ofHours(12).toMillis();
        h.ms = T0 + douze - 1;
        boolean avant = s.trouver(o.session()) != null;
        h.ms = T0 + douze;
        boolean a12 = s.trouver(o.session()) == null;
        h.ms = T0 + douze - 1;
        boolean jamaisPlus = s.trouver(o.session()) == null;
        ligne(avant && a12 && jamaisPlus, "BD04", g, "echeance absolue de 12 h : la session vaut a 12 h moins 1 ms, plus a"
                + " 12 h, et ne revient pas quand l'horloge est remise avant");

        // BD05 : l'inactivité ; un usage la repousse, jamais l'absolue.
        h = new Horloge(T0);
        s = new Sessions(h, Duration.ofHours(12), Duration.ofMinutes(15), 5, 100);
        Sessions.Ouverture oa = s.ouvrir(a);
        Sessions.Ouverture ob = s.ouvrir(a);
        long quinze = Duration.ofMinutes(15).toMillis();
        h.ms = T0 + quinze - 1;
        boolean vautEncore = s.trouver(oa.session()) != null;
        h.ms = T0 + quinze;
        boolean inutilisee = s.trouver(ob.session()) == null;
        boolean repoussee = s.trouver(oa.session()) != null;
        boolean suivi = true;
        for (long u = T0 + quinze + Duration.ofMinutes(14).toMillis(); u < T0 + douze - 1; u += Duration.ofMinutes(14)
                .toMillis()) {
            h.ms = u;
            suivi &= s.trouver(oa.session()) != null;
        }
        h.ms = T0 + douze - 1;
        suivi &= s.trouver(oa.session()) != null;
        h.ms = T0 + douze;
        boolean absolueGagne = s.trouver(oa.session()) == null;
        ligne(vautEncore && inutilisee && repoussee && suivi && absolueGagne, "BD05", g, "inactivite de 15 min : une"
                + " session inutilisee 15 min ne vaut plus, une session utilisee toutes les 14 min vaut jusqu'a 12 h moins"
                + " 1 ms, plus a 12 h (un usage repousse l'inactivite, jamais l'absolue)");

        // BD06 : une horloge qui recule ferme la session.
        h = new Horloge(T0);
        s = new Sessions(h, Duration.ofHours(12), Duration.ofMinutes(15), 5, 100);
        oa = s.ouvrir(a);
        ob = s.ouvrir(b);
        h.ms = T0 - 1;
        boolean recul = s.trouver(oa.session()) == null;
        h.ms = T0;
        boolean ferme = s.trouver(oa.session()) == null;
        h.ms = T0 + 5000;
        boolean bVue = s.trouver(ob.session()) != null;
        h.ms = T0 + 4999;
        boolean bFermee = s.trouver(ob.session()) == null;
        h.ms = T0 + 5000;
        boolean bFermeePourDeBon = s.trouver(ob.session()) == null;
        ligne(recul && ferme && bVue && bFermee && bFermeePourDeBon, "BD06", g, "une horloge qui recule (avant l'ouverture,"
                + " ou avant le dernier usage) ferme la session, pour de bon (echec ferme)");

        // BD07 : la fermeture.
        h = new Horloge(T0);
        s = new Sessions(h, Duration.ofHours(12), Duration.ofMinutes(15), 5, 100);
        oa = s.ouvrir(a);
        Sessions.Badge ba = s.trouver(oa.session());
        boolean premiere = s.fermer(ba);
        boolean plusRien = s.trouver(oa.session()) == null && s.jetonDe(ba) == null && !s.jetonValide(ba, oa.jeton());
        boolean seconde = !s.fermer(ba);
        Sessions.Ouverture neuve = s.ouvrir(a);
        boolean neRevientPas = s.trouver(oa.session()) == null && neuve != null && s.trouver(neuve.session()) != null
                && s.ouvertes() == 1;
        ligne(premiere && plusRien && seconde && neRevientPas, "BD07", g, "apres la fermeture, ni le jeton de la session ni"
                + " celui contre les requetes forgees ne valent ; une seconde fermeture ne fait rien ; une session neuve du"
                + " meme utilisateur ne fait pas revenir l'ancienne");

        // BD08 : A et B.
        h = new Horloge(T0);
        s = new Sessions(h, Duration.ofHours(12), Duration.ofMinutes(15), 5, 100);
        oa = s.ouvrir(a);
        ob = s.ouvrir(b);
        ba = s.trouver(oa.session());
        Sessions.Badge bb = s.trouver(ob.session());
        boolean chacun = ba != null && bb != null && ba.identite().equals(a) && bb.identite().equals(b);
        s.fermer(ba);
        Sessions.Badge bb2 = s.trouver(ob.session());
        ligne(chacun && bb2 != null && bb2.identite().equals(b) && s.trouver(oa.session()) == null, "BD08", g, "la session"
                + " de A donne A, celle de B donne B ; fermer celle de A laisse celle de B");

        // BD09 : le plafond par utilisateur, puis le plafond total.
        h = new Horloge(T0);
        s = new Sessions(h, Duration.ofHours(12), Duration.ofMinutes(15), 5, 100);
        ob = s.ouvrir(b);
        List<Sessions.Ouverture> cinq = new ArrayList<>();
        for (int k = 0; k < 5; k++) {
            h.ms = T0 + k;
            cinq.add(s.ouvrir(a));
        }
        boolean cinqValent = true;
        for (Sessions.Ouverture x : cinq) {
            cinqValent &= s.trouver(x.session()) != null;
        }
        h.ms = T0 + 10;
        Sessions.Ouverture sixieme = s.ouvrir(a);
        boolean plusAncienneFermee = s.trouver(cinq.get(0).session()) == null;
        boolean autresValent = s.trouver(sixieme.session()) != null;
        for (int k = 1; k < 5; k++) {
            autresValent &= s.trouver(cinq.get(k).session()) != null;
        }
        boolean bIntacte = s.trouver(ob.session()) != null;
        h = new Horloge(T0);
        Sessions petit = new Sessions(h, Duration.ofHours(12), Duration.ofMinutes(15), 5, 3);
        Sessions.Ouverture p1 = petit.ouvrir(a);
        Sessions.Ouverture p2 = petit.ouvrir(b);
        Sessions.Ouverture p3 = petit.ouvrir(UUID.randomUUID());
        Sessions.Ouverture refusee = petit.ouvrir(UUID.randomUUID());
        Sessions.Ouverture aAussi = petit.ouvrir(a);
        petit.fermer(petit.trouver(p2.session()));
        Sessions.Ouverture apres = petit.ouvrir(UUID.randomUUID());
        h.ms = T0 + Duration.ofMinutes(15).toMillis();
        Sessions.Ouverture apresEcheance = petit.ouvrir(UUID.randomUUID());
        boolean total = p1 != null && p2 != null && p3 != null && refusee == null && aAussi == null && apres != null
                && apresEcheance != null && petit.ouvertes() == 1;
        ligne(cinqValent && plusAncienneFermee && autresValent && bIntacte && total, "BD09", g, "plafond par utilisateur"
                + " (5) : la sixieme session de A ferme la plus ancienne de A seulement ; plafond total (3 ici) : une"
                + " quatrieme connexion est refusee, meme pour un utilisateur deja connecte, jusqu'a ce qu'une session se"
                + " ferme ou echoie");

        // BD10 : le jeton contre les requêtes forgées.
        h = new Horloge(T0);
        s = new Sessions(h, Duration.ofHours(12), Duration.ofMinutes(15), 5, 100);
        oa = s.ouvrir(a);
        ob = s.ouvrir(b);
        ba = s.trouver(oa.session());
        bb = s.trouver(ob.session());
        Sessions autre = new Sessions(h, Duration.ofHours(12), Duration.ofMinutes(15), 5, 100);
        Sessions.Ouverture oc = autre.ouvrir(a);
        Sessions.Badge bc = autre.trouver(oc.session());
        boolean bon = s.jetonValide(ba, oa.jeton()) && oa.jeton().equals(s.jetonDe(ba));
        boolean refuses = !s.jetonValide(ba, aleatoire43()) && !s.jetonValide(ba, "") && !s.jetonValide(ba, null)
                && !s.jetonValide(ba, ob.jeton()) && !s.jetonValide(bb, oa.jeton()) && !s.jetonValide(ba, oa.session())
                && !s.jetonValide(ba, oa.jeton() + "A") && !s.jetonValide(null, oa.jeton())
                && !s.jetonValide(bc, oc.jeton()) && !autre.jetonValide(ba, oa.jeton()) && s.jetonDe(bc) == null;
        s.fermer(ba);
        boolean apresFermeture = !s.jetonValide(ba, oa.jeton());
        ligne(bon && refuses && apresFermeture, "BD10", g, "le bon jeton contre les requetes forgees passe ; un jeton faux,"
                + " vide, absent, d'une autre session, le jeton de la session, un badge d'un autre magasin, ou une session"
                + " fermee : refuses");

        // BD11 : l'audit du source et de la mémoire du magasin.
        List<String> fautes = auditDuSource(source);
        h = new Horloge(T0);
        s = new Sessions(h, Duration.ofHours(12), Duration.ofMinutes(15), 5, 100);
        List<Sessions.Ouverture> ouvertes = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            ouvertes.add(s.ouvrir(k % 2 == 0 ? a : b));
        }
        fautes.addAll(auditDeLaMemoire(s, ouvertes));
        ligne(fautes.isEmpty(), "BD11", g, "audit : les jetons ne viennent que de SecureRandom, ne se comparent que par"
                + " MessageDigest.isEqual, et la table n'a pour cle que l'empreinte SHA-256 du jeton de session, qu'aucun"
                + " champ ne garde en clair (relu par reflexion)" + (fautes.isEmpty() ? "" : " ; fautes : " + fautes));
    }

    /**
     * BD12 : deux horloges injectées, l'heure murale reculée de 10 minutes : la session se ferme aux échéances du
     * compteur monotone (inactivité et absolue) ; et l'hôte donne au magasin System.nanoTime comme compteur (relu dans
     * son source).
     */
    private static void deuxHorloges(String sourceDeLHote) {
        String g = "sessions";
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        long minute = 60_000L;
        long m0 = 5_000_000L;
        Horloge h = new Horloge(T0);
        long[] m = {m0};
        Sessions s = new Sessions(h, () -> m[0], Duration.ofHours(12), Duration.ofMinutes(15), 5, 100);
        Sessions.Ouverture oa = s.ouvrir(a);
        Sessions.Ouverture ob = s.ouvrir(b);
        // 12 minutes sans usage, puis l'heure murale recule de 10 minutes (elle reste après le dernier usage).
        m[0] = m0 + 12 * minute;
        h.ms = T0 + 2 * minute;
        m[0] = m0 + 15 * minute - 1;
        h.ms = T0 + 5 * minute - 1;
        boolean bVit = s.trouver(ob.session()) != null;
        m[0] = m0 + 15 * minute;
        h.ms = T0 + 5 * minute;
        boolean aFermee = s.trouver(oa.session()) == null;
        // L'échéance absolue : inactivité plus longue que l'absolue ; l'heure murale reculée de 10 minutes en chemin.
        h = new Horloge(T0);
        m[0] = m0;
        Sessions s2 = new Sessions(h, () -> m[0], Duration.ofHours(12), Duration.ofHours(13), 5, 100);
        Sessions.Ouverture oc = s2.ouvrir(a);
        long douze = Duration.ofHours(12).toMillis();
        m[0] = m0 + douze / 2;
        h.ms = T0 + douze / 2 - 10 * minute;
        boolean cMilieu = s2.trouver(oc.session()) != null;
        m[0] = m0 + douze - 1;
        h.ms = T0 + douze - 1 - 10 * minute;
        boolean cAvant = s2.trouver(oc.session()) != null;
        m[0] = m0 + douze;
        h.ms = T0 + douze - 10 * minute;
        boolean cFermee = s2.trouver(oc.session()) == null;
        // BD13 : fermer toutes les sessions d'une identité.
        Horloge h3 = new Horloge(T0);
        Sessions s3 = new Sessions(h3, Duration.ofHours(12), Duration.ofMinutes(15), 5, 100);
        Sessions.Ouverture a1 = s3.ouvrir(a);
        Sessions.Ouverture a2 = s3.ouvrir(a);
        Sessions.Ouverture b1 = s3.ouvrir(b);
        Sessions.Badge ba1 = s3.trouver(a1.session());
        int fermees = s3.fermerToutesDe(a);
        boolean aRien = s3.trouver(a1.session()) == null && s3.trouver(a2.session()) == null
                && !s3.jetonValide(ba1, a1.jeton()) && s3.jetonDe(ba1) == null;
        Sessions.Badge bb1 = s3.trouver(b1.session());
        boolean bMarche = bb1 != null && bb1.identite().equals(b) && s3.jetonValide(bb1, b1.jeton());
        int encore = s3.fermerToutesDe(a);
        Sessions.Ouverture a3 = s3.ouvrir(a);
        boolean neuveMarche = a3 != null && s3.trouver(a3.session()) != null && s3.ouvertes() == 2;
        ligne(fermees == 2 && aRien && bMarche && encore == 0 && neuveMarche, "BD13", g, "deux sessions de A, une de B :"
                + " fermerToutesDe(A) en ferme " + fermees + " ; les deux jetons de A ne trouvent plus rien (ni le jeton"
                + " contre les requetes forgees), celui de B marche ; une seconde fois : " + encore + " ; une session neuve de"
                + " A s'ouvre ensuite");
        // BD14 : chercher ne repousse pas l'échéance d'inactivité ; jetonValide ne la repousse qu'avec le bon jeton ; trouver
        // (une lecture) la repousse.
        Horloge h4 = new Horloge(T0);
        Sessions s4 = new Sessions(h4, Duration.ofHours(12), Duration.ofMinutes(15), 5, 100);
        Sessions.Ouverture o4 = s4.ouvrir(a);
        h4.ms = T0 + 10 * minute;
        Sessions.Badge b4 = s4.chercher(o4.session());
        boolean cherchee = b4 != null && b4.identite().equals(a) && s4.dernierUsage(o4.session()) == T0;
        boolean faux = !s4.jetonValide(b4, aleatoire43()) && !s4.jetonValide(b4, null)
                && s4.dernierUsage(o4.session()) == T0;
        h4.ms = T0 + 15 * minute;
        boolean echue = s4.chercher(o4.session()) == null && s4.dernierUsage(o4.session()) == -1;
        Sessions.Ouverture o5 = s4.ouvrir(a);
        h4.ms = T0 + 25 * minute;
        Sessions.Badge b5 = s4.chercher(o5.session());
        boolean bon = s4.jetonValide(b5, o5.jeton()) && s4.dernierUsage(o5.session()) == T0 + 25 * minute;
        h4.ms = T0 + 39 * minute;
        boolean vit = s4.chercher(o5.session()) != null && s4.dernierUsage(o5.session()) == T0 + 25 * minute;
        boolean lecture = s4.trouver(o5.session()) != null && s4.dernierUsage(o5.session()) == T0 + 39 * minute;
        boolean inconnue = s4.chercher(aleatoire43()) == null && s4.chercher(null) == null && s4.chercher("court") == null;
        ligne(cherchee && faux && echue && bon && vit && lecture && inconnue, "BD14", g, "une session"
                + " cherchee (chercher) a 10 min de son ouverture : trouvee, son dernier usage inchange ; deux jetons faux :"
                + " refuses, rien de repousse ; a 15 min, elle est echue (les jetons faux ne l'ont pas prolongee) ; une autre,"
                + " son bon jeton a 25 min : admis et son dernier usage repousse ; vivante a 39 min ; trouver (une lecture)"
                + " repousse ; un jeton inconnu, absent ou mal forme : rien");
        // BD14b : jetonValide lit les horloges une fois. Le compteur monotone avance d'une milliseconde à chaque lecture pendant
        // l'appel ; la session est à 15 min moins 1 ms de son dernier usage : un bon jeton est admis et repousse l'échéance à
        // CETTE lecture ; deux lectures (le code d'avant) la trouvaient échue à la seconde, après la comparaison, et la
        // fermaient.
        Horloge h5 = new Horloge(T0);
        long[] mono = {1_000_000L};
        boolean[] pas = {false};
        Sessions s5 = new Sessions(h5, () -> pas[0] ? mono[0]++ : mono[0], Duration.ofHours(12), Duration.ofMinutes(15),
                5, 100);
        Sessions.Ouverture o6 = s5.ouvrir(a);
        Sessions.Badge b6 = s5.chercher(o6.session());
        long depart = mono[0];
        mono[0] = depart + 15 * minute - 1;
        pas[0] = true;
        boolean admisALaFrontiere = b6 != null && s5.jetonValide(b6, o6.jeton());
        pas[0] = false;
        long lectures = mono[0] - (depart + 15 * minute - 1);
        mono[0] = depart + 30 * minute - 2;
        boolean repoussee = s5.chercher(o6.session()) != null;
        mono[0] = depart + 30 * minute - 1;
        boolean puisEchue = s5.chercher(o6.session()) == null;
        ligne(admisALaFrontiere && lectures == 1 && repoussee && puisEchue, "BD14b", g, "une session a 15 min"
                + " moins 1 ms de son dernier usage, le compteur monotone avancant d'1 ms a chaque lecture : son bon jeton"
                + " admis (" + admisALaFrontiere + "), le compteur lu " + lectures + " fois par jetonValide ; l'echeance"
                + " repoussee a cette lecture : vivante 15 min moins 1 ms plus tard (" + repoussee + "), echue a 15 min ("
                + puisEchue + ")");
        // L'hôte : l'heure murale du système et System.nanoTime.
        boolean hote = sourceDeLHote.contains("new Sessions(java.time.Clock.systemUTC(), () -> System.nanoTime() /"
                + " 1_000_000L,");
        ligne(bVit && aFermee && cMilieu && cAvant && cFermee && hote, "BD12", g, "heure murale reculee de 10 min apres 12"
                + " min sans usage : la session se ferme a 15 min du compteur monotone (l'heure murale n'en dit que 5) ; une"
                + " autre, vue a 15 min moins 1 ms, vit ; echeance absolue : la session vit a 12 h moins 1 ms du compteur et"
                + " se ferme a 12 h, l'heure murale reculee n'en disant que 11 h 50 ; l'hote donne au magasin l'heure du"
                + " systeme et System.nanoTime : " + hote);
    }

    private static String aleatoire43() {
        byte[] o = new byte[32];
        ALEA.nextBytes(o);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(o);
    }

    /** Les fautes du source du magasin : un hasard autre que SecureRandom, une comparaison autre que isEqual. */
    static List<String> auditDuSource(String source) {
        List<String> f = new ArrayList<>();
        String sansCommentaires = source.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\n]*", " ");
        if (!sansCommentaires.contains("new SecureRandom()")) {
            f.add("aucun new SecureRandom()");
        }
        Matcher m = Pattern.compile("\\bRandom\\b|ThreadLocalRandom|SplittableRandom|Math\\.random|nanoTime|currentTimeMillis"
                + "|UUID\\.randomUUID|new Random").matcher(sansCommentaires);
        while (m.find()) {
            f.add("hasard ou horloge hors de SecureRandom et de l'horloge injectee : " + m.group());
        }
        if (!sansCommentaires.contains("MessageDigest.isEqual(")) {
            f.add("aucun MessageDigest.isEqual");
        }
        m = Pattern.compile("Arrays\\s*\\.\\s*equals|Arrays\\s*\\.\\s*compare|Arrays\\s*\\.\\s*mismatch|contentEquals"
                + "|equalsIgnoreCase|compareTo|jeton\\w*\\s*\\.\\s*equals|\\.equals\\s*\\(\\s*jeton|session\\s*\\.\\s*equals"
                + "|hashCode\\s*\\(\\s*\\)\\s*==").matcher(sansCommentaires);
        while (m.find()) {
            f.add("comparaison d'un jeton hors de MessageDigest.isEqual : " + m.group());
        }
        return f;
    }

    /**
     * Les fautes de la mémoire du magasin, relue par réflexion : chaque clé de la table est l'empreinte SHA-256 d'un
     * jeton de session ouvert (et rien d'autre), et aucun champ, à quelque profondeur, ne garde un jeton de session en
     * clair (texte, octets ASCII, ou ses 32 octets).
     */
    static List<String> auditDeLaMemoire(Sessions s, List<Sessions.Ouverture> ouvertes) throws Exception {
        List<String> f = new ArrayList<>();
        Map<?, ?> table = null;
        for (Field c : Sessions.class.getDeclaredFields()) {
            if (Modifier.isStatic(c.getModifiers())) {
                continue;
            }
            c.setAccessible(true);
            if (c.get(s) instanceof Map<?, ?> m) {
                if (table != null) {
                    f.add("deux tables dans le magasin");
                }
                table = m;
            }
        }
        if (table == null) {
            f.add("aucune table dans le magasin");
            return f;
        }
        Set<List<Long>> attendues = new HashSet<>();
        for (Sessions.Ouverture o : ouvertes) {
            ByteBuffer b = ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(o.session().getBytes(
                    StandardCharsets.US_ASCII)));
            attendues.add(List.of(b.getLong(), b.getLong(), b.getLong(), b.getLong()));
        }
        Set<List<Long>> trouvees = new HashSet<>();
        for (Object cle : table.keySet()) {
            List<Long> longs = new ArrayList<>();
            for (Field c : cle.getClass().getDeclaredFields()) {
                if (!Modifier.isStatic(c.getModifiers()) && c.getType() == long.class) {
                    c.setAccessible(true);
                    longs.add(c.getLong(cle));
                }
            }
            trouvees.add(longs);
        }
        if (!trouvees.equals(attendues)) {
            f.add("les cles de la table ne sont pas les empreintes SHA-256 des jetons de session ouverts");
        }
        List<byte[]> secrets = new ArrayList<>();
        for (Sessions.Ouverture o : ouvertes) {
            secrets.add(o.session().getBytes(StandardCharsets.US_ASCII));
            secrets.add(Base64.getUrlDecoder().decode(o.session()));
        }
        Map<Object, Boolean> vus = new IdentityHashMap<>();
        fouiller(s, 0, vus, secrets, f);
        return f;
    }

    private static void fouiller(Object o, int profondeur, Map<Object, Boolean> vus, List<byte[]> secrets, List<String> f)
            throws Exception {
        if (o == null || profondeur > 6 || vus.put(o, Boolean.TRUE) != null) {
            return;
        }
        if (o instanceof String t) {
            for (byte[] x : secrets) {
                if (t.contains(new String(x, StandardCharsets.ISO_8859_1))) {
                    f.add("un texte du magasin contient un jeton de session");
                }
            }
            return;
        }
        if (o instanceof byte[] t) {
            for (byte[] x : secrets) {
                if (contient(t, x)) {
                    f.add("un tableau d'octets du magasin contient un jeton de session");
                }
            }
            return;
        }
        if (o instanceof Clock || o instanceof UUID || o instanceof Number || o instanceof Boolean || o instanceof long[]) {
            return;
        }
        if (o instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                fouiller(e.getKey(), profondeur + 1, vus, secrets, f);
                fouiller(e.getValue(), profondeur + 1, vus, secrets, f);
            }
            return;
        }
        if (o instanceof Iterable<?> i) {
            for (Object x : i) {
                fouiller(x, profondeur + 1, vus, secrets, f);
            }
            return;
        }
        Class<?> c = o.getClass();
        if (c.getName().startsWith("java.") || c.getName().startsWith("sun.") || c.getName().startsWith("jdk.")) {
            return;
        }
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field champ : k.getDeclaredFields()) {
                if (Modifier.isStatic(champ.getModifiers()) || champ.getType().isPrimitive()) {
                    continue;
                }
                champ.setAccessible(true);
                fouiller(champ.get(o), profondeur + 1, vus, secrets, f);
            }
        }
    }

    static boolean contient(byte[] meule, byte[] aiguille) {
        if (aiguille.length == 0) {
            return true;
        }
        for (int k = 0; k + aiguille.length <= meule.length; k++) {
            if (meule[k] == aiguille[0] && Arrays.equals(meule, k, k + aiguille.length, aiguille, 0, aiguille.length)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ BD20 à BD28 : les empreintes

    private static byte[] hex(String h) {
        byte[] o = new byte[h.length() / 2];
        for (int k = 0; k < o.length; k++) {
            o[k] = (byte) Integer.parseInt(h.substring(2 * k, 2 * k + 2), 16);
        }
        return o;
    }

    private static String hex(byte[] o) {
        StringBuilder b = new StringBuilder();
        for (byte x : o) {
            b.append(String.format("%02x", x & 0xFF));
        }
        return b.toString();
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** PBKDF2-HMAC-SHA256 réécrit ici avec Mac, d'après la RFC 8018, section 5.2 (le second avis de BD21). */
    static byte[] pbkdf2ParMac(byte[] p, byte[] s, int c, int dkLen) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(p, "HmacSHA256"));
        int hLen = 32;
        int blocs = (dkLen + hLen - 1) / hLen;
        byte[] dk = new byte[dkLen];
        for (int i = 1; i <= blocs; i++) {
            mac.update(s);
            mac.update(new byte[] {(byte) (i >>> 24), (byte) (i >>> 16), (byte) (i >>> 8), (byte) i});
            byte[] u = mac.doFinal();
            byte[] t = u.clone();
            for (int j = 2; j <= c; j++) {
                u = mac.doFinal(u);
                for (int k = 0; k < hLen; k++) {
                    t[k] ^= u[k];
                }
            }
            System.arraycopy(t, 0, dk, (i - 1) * hLen, Math.min(hLen, dkLen - (i - 1) * hLen));
        }
        return dk;
    }

    /** Un mot de passe tiré au hasard : de 1 à max points de code, ASCII, latins, du plan de base et au-delà. */
    private static String motDePasseAuHasard(int min, int max) {
        int n = min + ALEA.nextInt(max - min + 1);
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < n; k++) {
            int cp;
            switch (ALEA.nextInt(4)) {
                case 0:
                    cp = 0x20 + ALEA.nextInt(0x7F - 0x20);
                    break;
                case 1:
                    cp = 0xA0 + ALEA.nextInt(0x100 - 0xA0);
                    break;
                case 2:
                    cp = 0x100 + ALEA.nextInt(0xD7FF - 0x100);
                    break;
                default:
                    cp = 0x10000 + ALEA.nextInt(0x10FFFF - 0x10000);
                    break;
            }
            b.appendCodePoint(cp);
        }
        return b.toString();
    }

    /**
     * NFC, pas NFKC : deux caractères qu'Unicode dit seulement « compatibles » (la ligature U+FB01 et « fi ») restent
     * deux mots de passe.
     */
    private static void formeNfc() {
        Empreintes e = new Empreintes(Empreintes.PLANCHER);
        List<String> fautes = new ArrayList<>();
        // Les deux écritures d'un même texte : le latin accentué, un signe de compatibilité canonique, le hangul en jamos.
        String[][] memes = {
            {"un \u00e9t\u00e9 au ch\u00e2teau", "un e\u0301te\u0301 au cha\u0302teau"},
            {"quinze \u00c5ngstroms", "quinze \u212bngstroms"},
            {"\ud55c\uae00".repeat(8), "\u1112\u1161\u11ab\u1100\u1173\u11af".repeat(8)},
            // Deux marques dans un ordre ou dans l'autre.
            {"q\u0323\u0307 et la suite ici", "q\u0307\u0323 et la suite ici"},
        };
        for (String[] m : memes) {
            if (e.verifier(utf8(m[1]), e.hacher(utf8(m[0]))) != Empreintes.Verdict.BON
                    || e.verifier(utf8(m[0]), e.hacher(utf8(m[1]))) != Empreintes.Verdict.BON) {
                fautes.add("deux ecritures, deux mots de passe : " + Hote.texte(m[0]));
            }
        }
        String[][] autres = {{"la ligature \ufb01 d'abord", "la ligature fi d'abord"}, {"quinze lettres e ici",
            "quinze lettres \u00e9 ici"}, {"\uff41 pleine chasse ici", "a pleine chasse ici"}};
        for (String[] m : autres) {
            if (e.verifier(utf8(m[1]), e.hacher(utf8(m[0]))) != Empreintes.Verdict.MAUVAIS) {
                fautes.add("confondus : " + Hote.texte(m[0]));
            }
        }
        // Les bornes comptent les caractères APRÈS la mise en NFC, plus courts ou plus longs qu'avant (U+0958 en fait deux).
        Object[][] bornes = {{"e\u0301".repeat(14), false}, {"e\u0301".repeat(15), true}, {"e\u0301".repeat(200), true},
            {"e\u0301".repeat(201), false}, {"\u0958".repeat(7), false}, {"\u0958".repeat(8), true},
            {"\u0958".repeat(100), true}, {"\u0958".repeat(101), false}};
        for (Object[] b : bornes) {
            if ((Empreintes.fauteDuMotDePasse(utf8((String) b[0])) == null) != (boolean) b[1]) {
                fautes.add("borne : " + ((String) b[0]).length() + " fois " + Hote.texte(((String) b[0]).substring(0, 1)));
            }
        }
        // Le raccourci de l'hôte : rien au-dessous de U+0300 ne change en NFC, seul ou suivi d'un autre au-dessous.
        for (int c = 1; c < 0x300; c++) {
            for (int d = 1; d < 0x300; d += 7) {
                String s = new String(new char[] {(char) c, (char) d});
                if (!Normalizer.isNormalized(s, Normalizer.Form.NFC)) {
                    fautes.add("sous U+0300 : " + Integer.toHexString(c) + " " + Integer.toHexString(d));
                }
            }
        }
        ligne(fautes.isEmpty(), "BD88", "empreintes", "le mot de passe est mis en NFC avant ses bornes et son"
                + " hachage : " + memes.length + " textes ecrits de deux facons, un seul mot de passe ; " + autres.length
                + " paires seulement ressemblantes, deux ; " + bornes.length + " bornes comptees apres ; fautes : " + fautes);
    }

    /**
     * BD89 : la forme d'une adresse : ASCII imprimable (U+0021 à U+007E) et rien d'autre, chaque caractère du plan de
     * base essayé dans le nom et dans le domaine ; un nom et un domaine non vides.
     */
    private static void adresses() {
        List<String> fautes = new ArrayList<>();
        for (int c = 0; c <= 0xFFFF; c++) {
            if (c >= 0xD800 && c <= 0xDFFF) {
                continue;
            }
            boolean admis = c >= 0x21 && c <= 0x7E;
            String x = String.valueOf((char) c);
            String bas = c >= 'A' && c <= 'Z' ? x.toLowerCase(java.util.Locale.ROOT) : x;
            String nom = Hote.adresse(utf8("a" + x + "b@c.d"));
            String domaine = Hote.adresse(utf8("a@b" + x + "c.d"));
            if (!java.util.Objects.equals(nom, admis ? "a" + bas + "b@c.d" : null)
                    || !java.util.Objects.equals(domaine, admis ? "a@b" + bas + "c.d" : null)) {
                fautes.add("U+" + Integer.toHexString(c));
            }
        }
        String[][] formes = {{"a@b", "a@b"}, {"a@b@c", "a@b@c"}, {"ab@", null}, {"a@@", null}, {"a@b@", null}, {"@ab", null},
            {"abc", null}, {"a@", null}, {"", null}, {"a".repeat(252) + "@b", "a".repeat(252) + "@b"},
            {"a".repeat(253) + "@b", null}, {"a\ud83d\ude00@b", null}, {"Ab@Exemple.FR", "ab@exemple.fr"}};
        for (String[] f : formes) {
            if (!java.util.Objects.equals(Hote.adresse(utf8(f[0])), f[1])) {
                fautes.add(Hote.texte(f[0].length() > 20 ? f[0].length() + " caracteres" : f[0]));
            }
        }
        ligne(fautes.isEmpty() && Hote.adresse(null) == null, "BD89", "adresse", "une adresse est en ASCII"
                + " imprimable, son nom et son domaine non vides ; 63 488 caracteres essayes deux fois, " + formes.length
                + " formes ; fautes : " + fautes.size() + " " + fautes.subList(0, Math.min(8, fautes.size())));
    }

    private static void empreintes() throws Exception {
        String g = "empreintes";

        // BD20 : les vecteurs PBKDF2-HMAC-SHA256 de la RFC 7914, section 11 (recopiés de mémoire, aucun réseau), et trois
        // vecteurs à 32 octets très cités (de mémoire aussi, source non normative) ; ils ne valent que si BD21 concorde.
        String[][] vecteurs = {
            {"passwd", "salt", "1", "64", "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc49ca9cccf179b645"
                + "991664b39d77ef317c71b845b1e30bd509112041d3a19783"},
            {"Password", "NaCl", "80000", "64", "4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56a1d425a"
                + "1225833549adb841b51c9b3176a272bdebba1d078478f62b397f33c8d"},
            {"password", "salt", "1", "32", "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b"},
            {"password", "salt", "2", "32", "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43"},
            {"password", "salt", "4096", "32", "c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a"},
        };
        List<String> ecarts = new ArrayList<>();
        for (String[] v : vecteurs) {
            byte[] jdk = Empreintes.deriver(utf8(v[0]), utf8(v[1]), Integer.parseInt(v[2]), Integer.parseInt(v[3]));
            byte[] mac = pbkdf2ParMac(utf8(v[0]), utf8(v[1]), Integer.parseInt(v[2]), Integer.parseInt(v[3]));
            if (!hex(jdk).equals(v[4]) || !hex(mac).equals(v[4])) {
                ecarts.add(v[0] + "/" + v[1] + "/" + v[2] + " : JDK " + hex(jdk) + ", Mac " + hex(mac));
            }
        }
        ligne(ecarts.isEmpty(), "BD20", g, "PBKDF2-HMAC-SHA256 : les deux vecteurs de la RFC 7914, section 11 (64 octets),"
                + " et trois vecteurs de 32 octets, recopies de memoire (aucun reseau, a relire sur la RFC), rendus a"
                + " l'identique par SecretKeyFactory et par la reecriture avec Mac" + (ecarts.isEmpty() ? "" : " ; ecarts : "
                + ecarts));

        // BD21 : le second avis sur cent entrées tirées au hasard (mots de passe hors de l'ASCII compris).
        int egaux = 0;
        String premierEcart = null;
        for (int k = 0; k < 100; k++) {
            byte[] p = utf8(motDePasseAuHasard(1, 40));
            byte[] s = new byte[1 + ALEA.nextInt(32)];
            ALEA.nextBytes(s);
            int c = 1 + ALEA.nextInt(500);
            int n = k % 3 == 0 ? 64 : k % 3 == 1 ? 32 : 1 + ALEA.nextInt(80);
            byte[] jdk = Empreintes.deriver(p, s, c, n);
            // l'hôte met le mot de passe en NFC avant de le hacher ; le second avis part de la même forme.
            byte[] mac = pbkdf2ParMac(utf8(Normalizer.normalize(new String(p, StandardCharsets.UTF_8), Normalizer.Form.NFC)),
                    s, c, n);
            if (Arrays.equals(jdk, mac)) {
                egaux++;
            } else if (premierEcart == null) {
                premierEcart = "entree " + k + " (" + p.length + " octets, " + c + " iterations, " + n + " octets)";
            }
        }
        ligne(egaux == 100, "BD21", g, "second avis : PBKDF2 reecrit avec Mac (RFC 8018, 5.2) donne les memes octets que"
                + " SecretKeyFactory sur 100 entrees tirees au hasard (mots de passe UTF-8 de 1 a 40 points de code, hors de"
                + " l'ASCII compris ; sels de 1 a 32 octets ; 1 a 500 iterations ; 1 a 80 octets) : " + egaux + "/100"
                + (premierEcart == null ? "" : " ; premier ecart : " + premierEcart));

        // BD22 : deux empreintes du même mot de passe diffèrent (les sels diffèrent).
        Empreintes e = new Empreintes(Empreintes.PLANCHER);
        byte[] mdp = utf8("mot de passe de A, assez long");
        String h1 = e.hacher(mdp);
        String h2 = e.hacher(mdp);
        Empreintes.Lue l1 = Empreintes.lire(h1);
        Empreintes.Lue l2 = Empreintes.lire(h2);
        boolean differents = !h1.equals(h2) && l1 != null && l2 != null && !Arrays.equals(l1.sel(), l2.sel())
                && !Arrays.equals(l1.empreinte(), l2.empreinte()) && e.verifier(mdp, h1) == Empreintes.Verdict.BON
                && e.verifier(mdp, h2) == Empreintes.Verdict.BON;
        ligne(differents, "BD22", g, "deux empreintes du meme mot de passe : sels et empreintes differents, toutes deux"
                + " verifiees");

        // BD23 : le bon mot de passe passe ; un caractère changé, ajouté ou retiré, ou le dernier caractère de l'empreinte
        // stockée changé (en restant canonique), sont refusés.
        String bon = "Correct-Cheval-Pile-Agrafe";
        String stocke = e.hacher(utf8(bon));
        String[] voisins = {"correct-Cheval-Pile-Agrafe", bon + "x", bon.substring(0, bon.length() - 1),
            "x" + bon, bon.substring(1)};
        boolean voisinsRefuses = true;
        for (String v : voisins) {
            voisinsRefuses &= e.verifier(utf8(v), stocke) == Empreintes.Verdict.MAUVAIS;
        }
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        char dernier = stocke.charAt(stocke.length() - 1);
        char change = alphabet.charAt((alphabet.indexOf(dernier) + 4) % 64);
        String abime = stocke.substring(0, stocke.length() - 1) + change;
        boolean canonique = Empreintes.lire(abime) != null;
        Empreintes.Verdict vAbime = e.verifier(utf8(bon), abime);
        ligne(e.verifier(utf8(bon), stocke) == Empreintes.Verdict.BON && voisinsRefuses && canonique
                && vAbime == Empreintes.Verdict.MAUVAIS, "BD23", g, "le bon mot de passe passe ; un caractere change, ajoute"
                + " ou retire : MAUVAIS ; l'empreinte stockee dont seul le dernier caractere change (base64 encore canonique,"
                + " le dernier octet differe) : " + vAbime);

        // BD24 : la lecture stricte.
        Empreintes.Lue lu = Empreintes.lire(stocke);
        String[] f = stocke.split("\\$", -1);
        Base64.Encoder b64 = Base64.getEncoder().withoutPadding();
        String sel15 = b64.encodeToString(Arrays.copyOf(lu.sel(), 15));
        String sel17 = b64.encodeToString(Arrays.copyOf(lu.sel(), 17));
        String e31 = b64.encodeToString(Arrays.copyOf(lu.empreinte(), 31));
        String e33 = b64.encodeToString(Arrays.copyOf(lu.empreinte(), 33));
        char finSel = f[2].charAt(f[2].length() - 1);
        String selNonCanonique = f[2].substring(0, f[2].length() - 1) + alphabet.charAt((alphabet.indexOf(finSel) + 1) % 64);
        String[] fautifs = {
            "pbkdf2-sha512$" + f[1] + "$" + f[2] + "$" + f[3],
            "PBKDF2-SHA256$" + f[1] + "$" + f[2] + "$" + f[3],
            "pbkdf2-Sha256$" + f[1] + "$" + f[2] + "$" + f[3],
            f[0] + "$" + f[1] + "$" + f[2],
            f[0] + "$" + f[1] + "$" + f[2] + "$" + f[3] + "$",
            f[0] + "$" + f[1] + "$" + f[2] + "$" + f[3] + "$x",
            "$" + f[0] + "$" + f[1] + "$" + f[2] + "$" + f[3],
            f[0] + "$" + f[1] + "$" + selNonCanonique + "$" + f[3],
            f[0] + "$" + f[1] + "$" + f[2] + "==" + "$" + f[3],
            f[0] + "$" + f[1] + "$" + f[2] + "$" + f[3] + "=",
            f[0] + "$" + f[1] + "$" + sel15 + "$" + f[3],
            f[0] + "$" + f[1] + "$" + sel17 + "$" + f[3],
            f[0] + "$" + f[1] + "$" + f[2] + "$" + e31,
            f[0] + "$" + f[1] + "$" + f[2] + "$" + e33,
            f[0] + "$" + f[1] + "$" + f[2] + "$" + f[3] + " ",
            " " + stocke,
            f[0] + "$ " + f[1] + "$" + f[2] + "$" + f[3],
            f[0] + "$0" + f[1] + "$" + f[2] + "$" + f[3],
            f[0] + "$+" + f[1] + "$" + f[2] + "$" + f[3],
            f[0] + "$" + f[1] + ".0$" + f[2] + "$" + f[3],
            f[0] + "$$" + f[2] + "$" + f[3],
            f[0] + "$" + f[1] + "$" + f[2].replace('+', '-').replace('/', '_') + "x$" + f[3],
            f[0] + "$" + f[1] + "$" + f[2] + "$" + f[3].substring(0, 20) + "\n" + f[3].substring(20),
            "",
        };
        List<Integer> admis = new ArrayList<>();
        for (int k = 0; k < fautifs.length; k++) {
            if (Empreintes.lire(fautifs[k]) != null) {
                admis.add(k);
            }
        }
        long avant = e.calculs();
        Empreintes.Verdict vNom = e.verifier(utf8(bon), fautifs[1]);
        boolean unCalcul = e.calculs() == avant + 1 && e.dernieresIterations() == e.iterations();
        ligne(lu != null && admis.isEmpty() && vNom == Empreintes.Verdict.ABIMEE && unCalcul, "BD24", g, "lecture stricte :"
                + " " + fautifs.length + " textes refuses (algorithme inconnu, casse changee dans le nom, champ manquant ou"
                + " en trop, base64 non canonique, `=`, sel ou empreinte de 15, 17, 31 ou 33 octets, espaces, zero ou signe"
                + " en tete, autre alphabet, fin de ligne, texte vide)" + (admis.isEmpty() ? "" : " ; admis a tort : "
                + admis) + " ; verifier sur un nom abime : ABIMEE, apres un seul calcul, sur l'empreinte factice");

        // BD25 : sous le plancher ou au-dessus du plafond : refusé sans calcul à ces paramètres.
        byte[] sel = new byte[16];
        ALEA.nextBytes(sel);
        byte[] reel = Empreintes.deriver(utf8(bon), sel, Empreintes.PLANCHER - 1, 32);
        String sous = Empreintes.ecrire(Empreintes.PLANCHER - 1, sel, reel);
        byte[] auPlancher = Empreintes.deriver(utf8(bon), sel, Empreintes.PLANCHER, 32);
        String plancher = Empreintes.ecrire(Empreintes.PLANCHER, sel, auPlancher);
        byte[] auHasard = new byte[32];
        ALEA.nextBytes(auHasard);
        String dessus = Empreintes.ecrire(Empreintes.PLAFOND + 1, sel, auHasard);
        String plafond = Empreintes.ecrire(Empreintes.PLAFOND, sel, auHasard);
        Empreintes x = new Empreintes(Empreintes.PLANCHER + 1);
        long c0 = x.calculs();
        Empreintes.Verdict vSous = x.verifier(utf8(bon), sous);
        boolean sousSansCalcul = x.calculs() == c0 + 1 && x.dernieresIterations() == x.iterations();
        long debut = System.nanoTime();
        Empreintes.Verdict vDessus = x.verifier(utf8(bon), dessus);
        long ms = (System.nanoTime() - debut) / 1_000_000;
        boolean dessusSansCalcul = x.calculs() == c0 + 2 && x.dernieresIterations() == x.iterations();
        Empreintes.Verdict vPlancher = x.verifier(utf8(bon), plancher);
        ligne(vSous == Empreintes.Verdict.ABIMEE && sousSansCalcul && vDessus == Empreintes.Verdict.ABIMEE
                && dessusSansCalcul && vPlancher == Empreintes.Verdict.BON && Empreintes.lire(plafond) != null, "BD25", g,
                "iterations sous le plancher (" + (Empreintes.PLANCHER - 1) + ", le bon mot de passe) ou au-dessus du"
                + " plafond (" + (Empreintes.PLAFOND + 1) + ") : ABIMEE, le seul calcul fait aux iterations courantes"
                + " (l'empreinte factice), " + ms + " ms pour le plafond ; au plancher : BON ; au plafond : lu");

        // BD26 : « à refaire » est vrai dès que les itérations diffèrent des courantes (au-dessus aussi).
        Empreintes deuxCent = new Empreintes(200_000);
        byte[] h = new byte[32];
        ALEA.nextBytes(h);
        boolean refaire = deuxCent.aRefaire(Empreintes.ecrire(100_000, sel, h))
                && deuxCent.aRefaire(Empreintes.ecrire(199_999, sel, h))
                && !deuxCent.aRefaire(Empreintes.ecrire(200_000, sel, h))
                && deuxCent.aRefaire(Empreintes.ecrire(200_001, sel, h))
                && deuxCent.aRefaire(Empreintes.ecrire(300_000, sel, h))
                && deuxCent.aRefaire(Empreintes.ecrire(Empreintes.PLAFOND, sel, h))
                && !deuxCent.aRefaire(Empreintes.ecrire(Empreintes.PLAFOND + 1, sel, h))
                && !deuxCent.aRefaire(Empreintes.ecrire(99_999, sel, h))
                && !deuxCent.aRefaire("pbkdf2-sha512$100000$" + f[2] + "$" + f[3]) && !deuxCent.aRefaire(null);
        ligne(refaire, "BD26", g, "a refaire : vrai des que les iterations different des courantes (100 000, 199 999,"
                + " 200 001, 300 000 et le plafond " + Empreintes.PLAFOND + " pour 200 000), faux aux"
                + " courantes et pour un texte qui ne se lit pas (sous le plancher, au-dessus du plafond, autre algorithme)");

        // BD32 : un mauvais mot de passe coûte le même calcul pour une empreinte sous les itérations courantes, une aux
        // courantes, une à l'ancien plafond (10 000 000) et une adresse sans compte.
        tempsSansIndice(g);

        // BD27 : les bornes du source, avant tout calcul.
        Empreintes y = new Empreintes(Empreintes.PLANCHER);
        long cy = y.calculs();
        byte[][] refuses = {utf8("a".repeat(14)), utf8("a".repeat(201)), utf8("\u00e9".repeat(14)),
            utf8("\u00e9".repeat(201)), utf8("\uD83D\uDE00".repeat(14)), {(byte) 0xC3},
            "abcdefghijklmnop\u00c0\u00af".getBytes(StandardCharsets.ISO_8859_1),
            "abcdefghijklmnop\u00ed\u00a0\u0080".getBytes(StandardCharsets.ISO_8859_1),
            utf8("abcdefgh\u0000ijklmnop"), new byte[0]};
        byte[][] admisBornes = {utf8("a".repeat(15)), utf8("a".repeat(200)), utf8("\u00e9".repeat(15)),
            utf8("\u00e9".repeat(200)), utf8("\uD83D\uDE00".repeat(15))};
        List<Integer> mal = new ArrayList<>();
        for (int k = 0; k < refuses.length; k++) {
            boolean leve = false;
            try {
                y.hacher(refuses[k]);
            } catch (IllegalArgumentException ex) {
                leve = !ex.getMessage().contains("aaaa");
            }
            if (Empreintes.fauteDuMotDePasse(refuses[k]) == null || !leve
                    || y.verifier(refuses[k], y.factice()) != Empreintes.Verdict.MAUVAIS) {
                mal.add(k);
            }
        }
        boolean sansCalcul = y.calculs() == cy;
        for (int k = 0; k < admisBornes.length; k++) {
            if (Empreintes.fauteDuMotDePasse(admisBornes[k]) != null) {
                mal.add(100 + k);
            }
        }
        ligne(mal.isEmpty() && sansCalcul && Empreintes.fauteDuMotDePasse(null) != null, "BD27", g, "les bornes de"
                + " Password = Text<15..200>, en caracteres : 14 et 201 (ASCII, e accent, emoji), de l'UTF-8 faux, une"
                + " surrogate encodee, NUL, vide : refuses par hacher et verifier sans aucun calcul (compteur inchange) ;"
                + " 15 et 200 admis" + (mal.isEmpty() ? "" : " ; fautes aux cas " + mal));

        // BD28 : le texte rendu tient dans 255 caractères ASCII.
        String grand = Empreintes.ecrire(Empreintes.PLAFOND, new byte[16], new byte[32]);
        boolean ascii = true;
        for (String t : List.of(stocke, h1, h2, grand, e.factice())) {
            for (int k = 0; k < t.length(); k++) {
                ascii &= t.charAt(k) >= 0x21 && t.charAt(k) <= 0x7E;
            }
            ascii &= t.length() <= Empreintes.LONGUEUR_MAX;
        }
        ligne(ascii && Empreintes.lire(e.factice()) != null, "BD28", g, "le texte stocke tient dans 255 caracteres"
                + " et n'a que de l'ASCII imprimable : " + stocke.length() + " caracteres ici, " + grand.length()
                + " au plafond des iterations ; l'empreinte factice se lit comme une vraie");
    }

    // ------------------------------------------------------------------ EM : les bords des empreintes (campagne 2)

    /** Vrai si le constructeur d'Empreintes refuse ces nombres, par une IllegalArgumentException. */
    private static boolean refusees(int iterations, int min, int max) {
        try {
            new Empreintes(iterations, min, max);
            return false;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private static void bordsDesEmpreintes(String source) {
        String g = "empreintes";
        int bas = Empreintes.PLANCHER;
        int haut = Empreintes.PLAFOND;
        boolean admises = !refusees(bas, 12, 200) && !refusees(haut, 12, 200) && !refusees(bas, 1, 200)
                && !refusees(bas, 1, 1) && !refusees(bas, 200, 200);
        boolean refus = refusees(bas - 1, 12, 200) && refusees(haut + 1, 12, 200) && refusees(0, 12, 200)
                && refusees(bas, 0, 200) && refusees(bas, 13, 12) && refusees(bas, 12, 201);
        ligne(admises && refus, "EM01", g, "les nombres du constructeur, a chaque borne : " + bas + " et " + haut
                + " iterations, des mots de passe de 1 a 200, de 1 a 1 et de 200 a 200 caracteres admis ; " + (bas - 1)
                + ", " + (haut + 1) + " et 0 iterations, de 0 a 200, de 13 a 12 et de 12 a 201 caracteres refuses");

        // EM02 : deux empreintes factices n'ont ni le même sel, ni la même empreinte, ni un tableau resté à zéro.
        Empreintes.Lue a = Empreintes.lire(new Empreintes(bas).factice());
        Empreintes.Lue b = Empreintes.lire(new Empreintes(bas).factice());
        boolean tirees = !Arrays.equals(a.sel(), b.sel()) && !Arrays.equals(a.empreinte(), b.empreinte())
                && !Arrays.equals(a.sel(), new byte[16]) && !Arrays.equals(a.empreinte(), new byte[32]);
        ligne(tirees, "EM02", g, "l'empreinte factice est tiree au hasard, son sel aussi : deux objets n'ont ni l'un ni"
                + " l'autre en commun, et aucun n'est a zero");

        // EM03 : un nombre d'itérations qui n'en est pas un ne se lit pas, sans aucune exception de Java.
        String fin = "$" + Base64.getEncoder().withoutPadding().encodeToString(new byte[16]) + "$"
                + Base64.getEncoder().withoutPadding().encodeToString(new byte[32]);
        List<String> admis = new ArrayList<>();
        for (String n : List.of("10000000", "100000000", "99999999999999999999", "10000a", "10000:", "10000/", "-100000",
                "1e6")) {
            try {
                if (Empreintes.lire(Empreintes.NOM + "$" + n + fin) != null) {
                    admis.add(n);
                }
            } catch (RuntimeException e) {
                admis.add(n + " (" + e.getClass().getSimpleName() + ")");
            }
        }
        ligne(admis.isEmpty() && Empreintes.lire(Empreintes.NOM + "$100000" + fin) != null, "EM03", g, "huit nombres"
                + " d'iterations de trop de chiffres, ou qui portent un autre caractere : aucun ne se lit, aucune exception"
                + (admis.isEmpty() ? "" : " ; fautes : " + admis));

        // EM04 : la dérivation refuse un mot de passe fautif ; PBEKeySpec prendrait un tableau absent pour un texte vide.
        int leves = 0;
        for (byte[] faux : new byte[][] {{(byte) 0xC3}, {'a', 0, 'b'}}) {
            try {
                Empreintes.deriver(faux, new byte[16], 1, 32);
            } catch (IllegalArgumentException e) {
                leves += e.getMessage().equals("mot de passe : pas de l'UTF-8 bien forme, ou caractere NUL") ? 1 : 0;
            }
        }
        ligne(leves == 2, "EM04", g, "la derivation d'un mot de passe qui n'est pas de l'UTF-8, ou qui porte un NUL :"
                + " refusee (" + leves + "/2), jamais celle d'un texte vide");

        // EM05 : une empreinte lue, écrite dans un message, ne dit que ses itérations.
        ligne(a.toString().equals("Lue[" + bas + " iterations]"), "EM05", g, "le texte d'une empreinte lue ne porte ni le"
                + " sel ni l'empreinte : " + a.toString().length() + " caracteres");

        // EM06, lu dans le source : aucun essai ne peut voir un tableau effacé après son retour ; chaque méthode qui tient
        // un mot de passe en caractères, ou une empreinte calculée, l'efface autant de fois qu'elle en tient.
        String[][] attendus = {
            {"static String fauteDuMotDePasse(byte[] o, int min, int max) {", "Arrays.fill(c, '\\0');", "1"},
            {"String hacher(byte[] motDePasse) {", "Arrays.fill(e, (byte) 0);", "1"},
            {"Verdict verifier(byte[] motDePasse, String stocke) {", "Arrays.fill(e, (byte) 0);", "2"},
            {"private void completer(byte[] motDePasse, byte[] sel, int n) {", "Arrays.fill(x, (byte) 0);", "1"},
            {"static byte[] deriver(byte[] motDePasse, byte[] sel, int iterations, int octets) {",
                "spec.clearPassword();\n            Arrays.fill(c, '\\0');", "1"},
            {"private static char[] caracteres(byte[] o) {", "Arrays.fill(tampon.array(), '\\0');", "1"},
            {"private static char[] enNfc(char[] c) {", "Arrays.fill(c, '\\0');", "1"},
        };
        List<String> fautes = new ArrayList<>();
        String texte = source.replace("\r\n", "\n");
        for (String[] c : attendus) {
            int p = texte.indexOf("    " + c[0]);
            String corps = p < 0 ? "" : texte.substring(p, texte.indexOf("\n    }\n", p));
            int n = corps.split(java.util.regex.Pattern.quote(c[1]), -1).length - 1;
            if (n != Integer.parseInt(c[2])) {
                fautes.add(c[0] + " : " + n);
            }
        }
        ligne(fautes.isEmpty(), "EM06", g, "lu dans le source : les sept methodes de hote\\Empreintes.java qui tiennent un"
                + " mot de passe en caracteres, ou une empreinte calculee, l'effacent" + (fautes.isEmpty() ? ""
                : " ; fautes : " + fautes));
    }

    /**
     * BD32 : à 400 000 itérations courantes, un mauvais mot de passe pour une empreinte à 100 000 (sous les
     * courantes), une à 400 000 (les courantes), une à 10 000 000 (l'ancien plafond, au-dessus du nouveau) et une
     * adresse sans compte : chaque fois un calcul et 400 000 itérations en tout, et des durées voisines (la plus
     * petite de trois mesures entrelacées, la plus longue au plus le double de la plus courte) ; le bon mot de passe
     * passe encore sur l'empreinte à 100 000, qui est à refaire.
     */
    private static void tempsSansIndice(String g) {
        int courantes = 400_000;
        Empreintes e = new Empreintes(courantes);
        byte[] bon = utf8("Correct-Cheval-Pile-Agrafe");
        byte[] faux = utf8("Correct-Cheval-Pile-Agrafx");
        byte[] sel = new byte[16];
        ALEA.nextBytes(sel);
        String bas = Empreintes.ecrire(100_000, sel, Empreintes.deriver(bon, sel, 100_000, 32));
        String courante = e.hacher(bon);
        byte[] auHasard = new byte[32];
        ALEA.nextBytes(auHasard);
        String ancienPlafond = Empreintes.ecrire(10_000_000, sel, auHasard);
        String[] cas = {bas, courante, ancienPlafond, null};
        String[] noms = {"100 000", "400 000", "10 000 000", "sans compte"};
        Empreintes.Verdict[] attendus = {Empreintes.Verdict.MAUVAIS, Empreintes.Verdict.MAUVAIS,
            Empreintes.Verdict.ABIMEE, Empreintes.Verdict.INCONNU};
        e.verifier(faux, courante);
        long[] ms = new long[cas.length];
        Arrays.fill(ms, Long.MAX_VALUE);
        int[] iterations = new int[cas.length];
        boolean memes = true;
        for (int tour = 0; tour < 3; tour++) {
            for (int k = 0; k < cas.length; k++) {
                long c0 = e.calculs();
                long d = System.nanoTime();
                Empreintes.Verdict v = e.verifier(faux, cas[k]);
                ms[k] = Math.min(ms[k], (System.nanoTime() - d) / 1_000_000);
                iterations[k] = e.dernieresIterations();
                memes &= v == attendus[k] && e.calculs() == c0 + 1 && iterations[k] == courantes;
            }
        }
        long plusCourte = Math.max(1, Arrays.stream(ms).min().getAsLong());
        long plusLongue = Arrays.stream(ms).max().getAsLong();
        Empreintes.Verdict vBon = e.verifier(bon, bas);
        boolean refaire = e.aRefaire(bas) && !e.aRefaire(courante);
        StringBuilder detail = new StringBuilder();
        for (int k = 0; k < cas.length; k++) {
            detail.append(k == 0 ? "" : ", ").append(noms[k]).append(" : ").append(iterations[k]).append(" iterations, ")
                    .append(ms[k]).append(" ms");
        }
        ligne(memes && plusLongue <= 2 * plusCourte && vBon == Empreintes.Verdict.BON && refaire
                && e.dernieresIterations() == courantes, "BD32", g, "a " + courantes + " iterations courantes, un mauvais"
                + " mot de passe : " + detail + " (un calcul chacun, le meme nombre d'iterations, la plus longue duree au"
                + " plus le double de la plus courte ; l'ancien plafond est abime, sans calcul a 10 000 000) ; le bon mot de"
                + " passe sur l'empreinte a 100 000 : " + vBon + ", a refaire : " + refaire);
    }

    // ------------------------------------------------------------------ BD30 et suivants : le limiteur

    private static void limiteur() {
        String g = "limiteur";
        // BD30 : le limiteur ne suit jamais plus d'adresses qu'il n'admet d'essais en tout ; 10 000 adresses différentes dans
        // une fenêtre : au plus 30 suivies, et aucune une fois la fenêtre passée.
        long[] t = {T0};
        Hote.Limiteur l = new Hote.Limiteur(() -> t[0], 5, 30, 60_000L);
        int admis = 0;
        int auPlus = 0;
        for (int k = 0; k < 10_000; k++) {
            t[0] = T0 + k;
            if (l.essayer(Integer.toString(k))) {
                admis++;
            }
            auPlus = Math.max(auPlus, l.suivies());
        }
        t[0] = T0 + 10_000 + 60_000;
        boolean apres = l.essayer("x") && l.suivies() == 1;
        ligne(admis == 30 && auPlus == 30 && apres, "BD30", g, "10 000 adresses differentes dans une fenetre : " + admis
                + " essais admis, au plus " + auPlus + " adresses suivies a la fois (le plafond en tout borne la table ;"
                + " aucun autre plafond) ; la fenetre passee, seule la nouvelle est suivie");

        // BD31 : avec `per hour`, la fenêtre du plafond en tout reste d'une minute. 30 adresses, un essai chacune ; la 31e est
        // refusée à 59 999 ms, admise à 60 000 ms ; l'adresse de A garde, elle, sa fenêtre d'une heure (5 essais, le 6e refusé
        // une minute plus tard, admis une heure plus tard).
        t[0] = T0;
        Hote.Limiteur h = new Hote.Limiteur(() -> t[0], 5, 30, 3_600_000L);
        boolean trente = true;
        for (int k = 0; k < 25; k++) {
            trente &= h.essayer("adresse " + k);
        }
        for (int k = 0; k < 5; k++) {
            trente &= h.essayer("A");
        }
        t[0] = T0 + 59_999;
        boolean pleinALaMinute = !h.essayer("adresse 31");
        t[0] = T0 + 60_000;
        boolean uneMinuteApres = h.essayer("adresse 31");
        boolean aGardeSaFenetre = !h.essayer("A");
        t[0] = T0 + 3_599_999;
        boolean aEncore = !h.essayer("A");
        t[0] = T0 + 3_600_000;
        boolean aApresUneHeure = h.essayer("A");
        ligne(trente && pleinALaMinute && uneMinuteApres && aGardeSaFenetre && aEncore && aApresUneHeure, "BD31", g,
                "per hour : 30 essais en tout (25 adresses et 5 essais de A) ; un essai d'une 31e adresse refuse a"
                + " 59 999 ms, admis a 60 000 ms (le plafond en tout a toujours une fenetre d'une minute) ; A, a"
                + " 5 essais, reste refusee jusqu'a 1 h moins 1 ms, admise a 1 h (la fenetre de l'adresse est celle de"
                + " la ligne badge)");

        // BD33 : la voie des jetons d'appareil a son plafond en tout (30 par minute), a part de celui des connexions sans jeton
        // ; et le jeton neuf d'une connexion réussie hérite de la file de l'ancien.
        t[0] = T0;
        Hote.Limiteur v = new Hote.Limiteur(() -> t[0], 5, 30, 60_000L);
        int parLaVoie = 0;
        for (int k = 0; k < 7; k++) {
            for (int e = 0; e < 5; e++) {
                t[0] = T0 + 5 * k + e;
                parLaVoie += v.essayerParLAppareil("appareil " + k) ? 1 : 0;
            }
        }
        boolean voiePleine = parLaVoie == 30 && v.parLesAppareils() == 30 && !v.aDeLaPlacePourLesAppareils();
        boolean autreVoie = v.enTout() == 0 && v.aDeLaPlace() && v.essayer("adresse") && v.enTout() == 1
                && v.parLesAppareils() == 30;
        t[0] = T0 + 59_999;
        boolean encorePleine = !v.essayerParLAppareil("appareil 6");
        t[0] = T0 + 60_035;
        boolean voieApresUneMinute = v.aDeLaPlacePourLesAppareils() && v.essayerParLAppareil("appareil 6");
        t[0] = T0;
        Hote.Limiteur c = new Hote.Limiteur(() -> t[0], 5, 30, 60_000L);
        int suite = 0;
        int n = 0;
        for (int k = 0; k < 20 && n == 0; k++) {
            t[0] = T0 + k;
            if (c.essayerParLAppareil("chaine " + k)) {
                suite++;
                c.transmettre("chaine " + k, "chaine " + (k + 1));
            } else {
                n = k + 1;
            }
        }
        c.transmettre("absent", "neuf");
        boolean sansFile = true;
        for (int e = 0; e < 5; e++) {
            sansFile &= c.essayerParLAppareil("neuf");
        }
        sansFile &= !c.essayerParLAppareil("neuf");
        ligne(voiePleine && autreVoie && encorePleine && voieApresUneMinute && suite == 5 && n == 6 && sansFile, "BD33",
                g, "7 jetons d'appareil, 5 essais chacun dans la minute : " + parLaVoie + " admis (le plafond en tout de la"
                + " voie des appareils, 30), sans toucher celui des connexions sans jeton (un essai sans jeton encore"
                + " admis : " + autreVoie + ") ; plein a 59 999 ms, de la place une minute apres ; 20 connexions"
                + " reussies de suite, chacune avec le jeton rendu par la precedente (transmettre) : " + suite
                + " admises, la " + n + "e refusee (une suite reste dans une file) ; un jeton sans file n'herite de"
                + " rien (5 essais, le 6e refuse)");

        // JE08b : le quota de créations, horloge donnée : 60 créations par identité dans une fenêtre glissante d'une heure ;
        // aDeLaPlace ne compte rien ; une identité ne touche pas la file d'une autre ; une file vide sort.
        t[0] = T0;
        Hote.Quota q = new Hote.Quota(() -> t[0], Hote.CREATIONS_PAR_HEURE, Hote.FENETRE_DU_QUOTA);
        java.util.UUID ida = java.util.UUID.randomUUID();
        java.util.UUID idb = java.util.UUID.randomUUID();
        int admises = 0;
        for (int k = 0; k < 60; k++) {
            t[0] = T0 + 1000L * k;
            admises += q.essayer(ida) ? 1 : 0;
        }
        boolean pleine = !q.aDeLaPlace(ida) && !q.essayer(ida) && q.de(ida) == 60;
        boolean sansCompter = true;
        for (int k = 0; k < 10; k++) {
            sansCompter &= !q.aDeLaPlace(ida);
        }
        sansCompter &= q.de(ida) == 60;
        boolean autre = q.aDeLaPlace(idb) && q.essayer(idb) && q.de(idb) == 1 && q.suivies() == 2;
        t[0] = T0 + Hote.FENETRE_DU_QUOTA - 1;
        boolean encore = !q.essayer(ida);
        t[0] = T0 + Hote.FENETRE_DU_QUOTA;
        boolean glisse = q.de(ida) == 59 && q.essayer(ida) && !q.essayer(ida);
        t[0] = T0 + 3 * Hote.FENETRE_DU_QUOTA;
        boolean vide = q.suivies() == 0 && q.de(ida) == 0;
        boolean borne = false;
        try {
            new Hote.Quota(() -> 0L, 0, 1);
        } catch (IllegalArgumentException x) {
            borne = true;
        }
        ligne(Hote.CREATIONS_PAR_HEURE == 60 && Hote.FENETRE_DU_QUOTA == 3_600_000L && admises == 60 && pleine
                && sansCompter && autre && encore && glisse && vide && borne, "JE08b", g, "le quota de creations ("
                + " 60 par heure), horloge donnee : 60 creations d'une identite admises en une minute, la 61e"
                + " refusee ; aDeLaPlace dix fois ne compte rien (" + sansCompter + ") ; une autre identite cree encore"
                + " (" + autre + ") ; la premiere refusee jusqu'a une heure moins 1 ms, une place a une heure (la plus"
                + " ancienne sortie : " + glisse + ") ; trois heures apres, plus aucune identite suivie (" + vide + ") ;"
                + " un plafond de 0 refuse a la construction");
    }

    /** BD29 : le temps d'un hachage aux itérations de l'OWASP, sur ce PC ; une mesure, pas un essai. */
    private static void mesure() {
        byte[] p = utf8("une phrase de passe de mesure");
        byte[] s = new byte[16];
        ALEA.nextBytes(s);
        Empreintes.deriver(p, s, Empreintes.OWASP, 32);
        long[] t = new long[5];
        for (int k = 0; k < t.length; k++) {
            long d = System.nanoTime();
            Empreintes.deriver(p, s, Empreintes.OWASP, 32);
            t[k] = (System.nanoTime() - d) / 1_000_000;
        }
        long[] tri = t.clone();
        Arrays.sort(tri);
        long median = Math.max(1, tri[2]);
        System.out.println("MESURE  BD29  [empreintes] PBKDF2-HMAC-SHA256 a " + Empreintes.OWASP + " iterations sur ce PC :"
                + " " + Arrays.toString(t) + " ms, median " + median + " ms ; iterations pour 250 ms : "
                + (Empreintes.OWASP * 250L / median) + ", pour 500 ms : " + (Empreintes.OWASP * 500L / median)
                + ", pour 1 000 ms : " + (Empreintes.OWASP * 1000L / median));
    }
}
