package langage.tests;

import java.util.List;

import langage.Compilateur;
import langage.Resultat;
import langage.generation.GenerateurSql;

public final class TestsRapport {

    private static final String USER = "type Password = Text<15..200>\ntable User {\n id: Id\n email: Email\n"
            + " password: Secret<Password>\n access read when id == me\n access write when never\n"
            + " access delete when never\n}\ntable M {\n id: Id\n autre: Secret<Text<1..9>>\n access read when never\n"
            + " access write when never\n access delete when never\n}\ntable N {\n id: Id\n par: Ref<User>\n access read when par == me\n"
            + " access write when par == me\n access delete when par == me\n}\n";
    private static final String BADGE = "badge {\n table: User\n login: email\n secret: password\n session: 12 h\n"
            + " idle: 15 min\n attempts: 5 per minute\n}\n";
    private static final String LIRE = "route GET /n connected -> List<N> { return N.all() }\n";
    private static final String CREER = "route POST /n connected -> Ref<N> { return N.create { par: me } }\n";
    private static final String SUPPRIMER = "route DELETE /n connected (n: Ref<N>) -> Ref<N> { return N.delete(n) }\n";
    /** Avec un bloc `badge`, la clé vient du chemin. */
    private static final String SUPPRIMER_PAR_CHEMIN = SUPPRIMER.replace("DELETE /n ", "DELETE /n/:n ");
    private static final String ANONYME = "route GET /un (n: Int) -> Int { return n }\n";

    /** Ce qui n'est plus vrai avec un bloc `badge`. */
    private static final List<String> FAUX_AVEC_LE_BADGE = List.of("rien n'est haché", "ne hache rien", "rien n'est authentifié",
            "Aucune route n'est servie", "pas encore de serveur HTTP", "ni serveur HTTP", "ni session", "ni authentification",
            "ni badge", "et le badge ne sont pas", "sans session vraie", "sans utilisateur.", "étape suivante",
            "voir plus bas", "ne la sert jamais en HTTP.", "jamais en HTTP une route qui écrit", "sans HTTP, ");

    private static String rapport(String source, boolean http) {
        Resultat r = Compilateur.compilerTexte("test.lg", source, GenerateurSql.ROLE_APPLICATIF, http);
        Verif.vrai(r.reussie() && r.rapport() != null, "compile : " + r.erreurs());
        return r.rapport();
    }

    public void testAvecUnBadgeAucunePhraseDesPremieresEtapes() {
        for (String routes : new String[] {"", ANONYME, LIRE, CREER, SUPPRIMER_PAR_CHEMIN, LIRE + CREER,
            LIRE + CREER + SUPPRIMER_PAR_CHEMIN + ANONYME}) {
            for (boolean http : new boolean[] {false, true}) {
                String r = rapport(USER + BADGE + routes, http);
                for (String faux : FAUX_AVEC_LE_BADGE) {
                    Verif.vrai(!r.contains(faux), "http " + http + ", " + routes + " : le rapport dit encore « " + faux + " »");
                }
                Verif.egal(1, Outils.compter(r, "Le `Secret` du badge ne reçoit que l'empreinte faite par l'hôte ; tout autre "
                        + "`Secret` est stocké tel que l'application l'envoie, et l'administrateur de la base le lit."), "les secrets");
                Verif.egal(1, Outils.compter(r, "Un `Secret` autre que celui du badge n'est pas haché."), "les secrets, à la fin");
                Verif.egal(routes.isEmpty() ? 0 : 1, Outils.compter(r, "Avec le bloc `badge`, le serveur local de l'hôte sert, sur "
                        + "`127.0.0.1`, la création d'une ligne à un utilisateur dont la session est ouverte ; "
                        + (routes.contains(SUPPRIMER_PAR_CHEMIN) ? "de même, la suppression d'une ligne dont le chemin donne la clé"
                        : http && routes.contains(LIRE) ? "une route qui supprime une ligne n'y est pas encore servie."
                        : "une route qui lit la base ou qui en supprime une ligne n'y est pas encore servie.")), routes + " : ce qui est servi");
                Verif.egal(routes.contains("connected") ? 1 : 0, Outils.compter(r, "L'utilisateur qu'une route `connected` voit "
                        + "est celui de la session du badge"), routes + " : l'utilisateur");
            }
        }
    }

    /** S004 le disait dans tout rapport, celui d'un module qui écrit compris. Sans badge, ni option `--http`. */
    public void testUnModuleQuiEcritNeDitPasQuAucuneRouteNeToucheLaBase() {
        for (String routes : new String[] {"", ANONYME, LIRE, CREER, SUPPRIMER, LIRE + CREER + SUPPRIMER + ANONYME}) {
            for (String badge : new String[] {"", BADGE}) {
                for (boolean http : new boolean[] {false, true}) {
                    String r = rapport(USER + badge + (badge.isEmpty() ? routes : routes.replace(SUPPRIMER, SUPPRIMER_PAR_CHEMIN)), http);
                    String cas = "badge " + !badge.isEmpty() + ", http " + http + ", " + routes;
                    Verif.vrai(!r.contains("ne touche encore la base"), cas + " : le rapport le dit encore");
                    Verif.egal(1, Outils.compter(r, "ni la taille des valeurs envoyées à la base autrement que par une route "
                            + "(leur `CHECK` ne les refuse qu'à l'arrivée)."), cas);
                    boolean touche = !routes.isEmpty() && !routes.equals(ANONYME);
                    Verif.vrai(!touche || !r.contains("Aucune route ne touche la base"), cas + " : une route la touche pourtant");
                }
            }
        }
    }

    public void testUneRouteServieSansBadge() {
        for (String routes : new String[] {ANONYME, ANONYME + LIRE, ANONYME + CREER}) {
            String r = rapport(USER + routes, true);
            for (String faux : new String[] {"Aucune route n'est servie", "ni serveur HTTP", "sans HTTP, "}) {
                Verif.vrai(!r.contains(faux), routes + " : le rapport dit encore « " + faux + " »");
            }
            Verif.egal(1, Outils.compter(r, "L'hôte ne sert que les routes qui ont un export `http <route>`, sur `127.0.0.1` : il "
                    + "n'y a ni session, ni utilisateur"), routes);
            Verif.egal(1, Outils.compter(r, "rien n'est haché"), "sans badge, rien n'est haché");
        }
        // Sans l'option, ou sans route à servir, les phrases des premières étapes restent vraies.
        for (String r : new String[] {rapport(USER + ANONYME, false), rapport(USER + LIRE, true)}) {
            Verif.egal(1, Outils.compter(r, "Aucune route n'est servie : il n'y a ni serveur HTTP, ni session"), "rien n'est servi");
        }
    }

    // ------------------------------------------------------------------ les règles en clair (campagne 2)

    private static final String FERMEES = " access write when never\n access delete when never\n}\n";

    private static List<String> lignes(String rapport, String... debuts) {
        return rapport.lines().filter(l -> List.of(debuts).stream().anyMatch(l::startsWith)).toList();
    }

    /** Ce que lit l'humain qui relit les règles : la règle finale, chaque règle en français, qui se sert d'un champ `personal`. */
    public void testLesReglesEnClair() {
        String source = "table User {\n id: Id\n access read when id == me\n" + FERMEES
                + "table Q {\n id: Id\n a: Bool\n b: Bool\n d: Bool\n access read when always\n access write when never\n"
                + " access delete when a and (b or d)\n}\nextend Q {\n access delete when not (a == (b == d)) or (a and b)\n}\n"
                + "table T {\n id: Id\n t: Text<1..9>\n o: Ref<User>\n access read when exists C(t == this, nom == t, par == me)\n"
                + FERMEES + "table C {\n id: Id\n t: Ref<T>\n nom: Text<1..9> personal\n par: Ref<User>\n access read when par == me\n"
                + " access write when never\n access delete when connected\n}\n"
                + "route GET /un (n: Int) -> Int { return n }\nroute GET /q -> List<Q> { return Q.all() }\n";
        String r = rapport(source, false);
        String personne = "- En clair : personne ; l'opération est interdite à tous.";
        String moi = " de cette ligne est égal à l'utilisateur connecté.";
        Verif.egal(String.join("\n", "Règle finale : `id == me`", "- En clair : le champ `id`" + moi,
                "Règle finale : `never`", personne, "Règle finale : `never`", personne,
                "Règle finale : `always`", "- En clair : tout le monde, sans condition, même sans être connecté.",
                "Règle finale : `never`", personne,
                "Règle finale, après addition des 2 règles (élargie par extend) : `(a and (b or d)) or (not a == (b == d) or a and b)`",
                "- En clair : le champ `a` de cette ligne est vrai ET (le champ `b` de cette ligne est vrai OU le champ `d` de cette "
                        + "ligne est vrai).",
                "- En clair : il est faux que (le champ `a` de cette ligne est égal au résultat de (le champ `b` de cette ligne est "
                        + "égal au champ `d` de cette ligne)) OU (le champ `a` de cette ligne est vrai ET le champ `b` de cette ligne "
                        + "est vrai).",
                "Règle finale : `exists C(t == this, nom == t, par == me)`",
                "- En clair : il existe une ligne de `C` où le champ `t` de `C` est égal à cette ligne et où le champ `nom` de `C` est "
                        + "égal au champ `t` de cette ligne et où le champ `par` de `C` est égal à l'utilisateur connecté.",
                "Règle finale : `never`", personne, "Règle finale : `never`", personne,
                "Règle finale : `par == me`", "- En clair : le champ `par`" + moi, "Règle finale : `never`", personne,
                "Règle finale : `connected`", "- En clair : tout utilisateur connecté, quel qu'il soit, pour toutes les lignes."),
                String.join("\n", lignes(r, "Règle finale", "- En clair")), "les règles");
        Verif.egal(List.of("- `C`.`nom` (personal) : lisible par quiconque passe une règle de lecture de `C` (ligne 32).",
                "  - Utilisé dans une règle : `access read` de `T`, ligne 23."), lignes(r, "- `C`.`nom` (", "  - Utilisé"),
                "les usages : le champ marqué, et lui seul");
        Verif.contient(r, "c'est un dépassement, un résultat hors de ses bornes, ou un nombre de lignes rendu au-delà de 100, soit "
                + "un bogue.", "l'arrêt sans motif d'un module qui lit et qui calcule, sans texte");
    }

    /** Une règle réécrite garde les parenthèses qui changent son sens : elle se relit comme elle a été comprise. */
    public void testUneRegleReecriteGardeSesParentheses() {
        for (String c : new String[] {"a == (not b)", "(a and b) == d", "a == (b or d)", "a != (b == d)", "a and (b or d)",
            "not (a and b)", "a and not b or d"}) {
            String r = rapport("table User {\n id: Id\n a: Bool\n b: Bool\n d: Bool\n access read when id == me\n access write when "
                    + "never\n access delete when " + c + "\n}\n", false);
            Verif.egal(1, Outils.compter(r, "Règle finale : `" + c + "`\n"), c + " : " + lignes(r, "Règle finale"));
        }
    }

    /** Une règle `always` parmi d'autres : la règle finale est `always`, le reste n'y change rien. */
    public void testUneRegleFinaleToujoursVraie() {
        String r = rapport("table User {\n id: Id\n access read when id == me\n" + FERMEES + "extend User {\n access read when always\n}\n",
                false);
        Verif.egal(1, Outils.compter(r, "Règle finale, après addition des 2 règles (élargie par extend) : `always`\n"),
                "" + lignes(r, "Règle finale"));
    }

    public void testCeQueLeSourceNAPas() {
        String r = rapport("table User {\n id: Id\n access read when id == me\n" + FERMEES, false);
        for (String l : new String[] {"Aucun champ `Secret` ni `personal` dans ce source.", "Aucune référence dans ce source."}) {
            Verif.egal(1, Outils.compter(r, l + "\n"), l);
            Verif.egal(0, Outils.compter(rapport(USER, false), l), l + " (un source qui en a)");
        }
    }

    /** Une durée qui n'est ni en heures ni en minutes entières se dit en secondes. */
    public void testUneDureeDuBadgeEnSecondes() {
        String r = rapport(USER + BADGE.replace("12 h", "3661 s").replace("15 min", "90 s"), false);
        Verif.contient(r, "- Session : 3661 s au plus, fermée après 90 s sans requête", "les durées");
    }

    /** Un calcul de 120 caractères est montré entier, au rapport et au listing ; un de 121 est coupé. */
    public void testUnCalculEstCoupeApres120Caracteres() {
        for (int n : new int[] {120, 121}) {
            String a = "a".repeat(58);
            String b = "b".repeat(n - 61);
            String calcul = a + " + " + b;
            String montre = n == 120 ? calcul : calcul.substring(0, 120) + "...";
            Resultat r = Outils.compiler("route GET /un (" + a + ": Int, " + b + ": Int) -> Int { return " + calcul + " }\n");
            Verif.vrai(r.reussie(), "compile : " + r.erreurs());
            Verif.egal(1, Outils.compter(r.rapport(), "  - `" + montre + "` (ligne 1) : pas de dépassement"), n + " : le rapport");
            Verif.egal(1, Outils.compter(r.moduleWat(), ";; " + montre + " (ligne 1) : arrêt sans motif"), n + " : le listing");
        }
    }
}
