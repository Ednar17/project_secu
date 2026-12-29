package langage.tests;

import java.util.List;

import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;
import langage.lexique.AnalyseurLexical;
import langage.lexique.Jeton;

/**
 * côté compilateur : la suppression dont le chemin donne la clé, `route DELETE /notes/:id connected (id:
 * Ref<Note>) -> Ref<Note> { return Note.delete(id) }`. La seule forme admise (un paramètre de chemin, un seul, en
 * dernier, après un segment fixe, dans une route `DELETE`, du nom du paramètre de la route, typé `Ref<T>`), et
 * chaque autre forme refusée ; deux routes qui reconnaîtraient la même adresse ; ce que le module, le manifeste et
 * le rapport en disent. Ce que la porte de chemin fait d'un segment est essayé par hote\EssaisHote.java, et par
 * HTTP sur la base jetable par hote\base\EssaisBadgeHttp.java, pas ici.
 */
public final class TestsSuppressionParChemin {

    /** Une table Note, lignes 7 à 15 après Outils.USER (lignes 1 à 6). Les routes suivent, ligne 16. */
    private static final String TABLES = Outils.USER + "table Note {\n id: Id\n author: Ref<User>\n title: Text<1..200>\n"
            + " public: Bool\n access read when public or author == me\n access write when author == me\n"
            + " access delete when author == me\n}\n";

    /** La route de la page d'exemple, sa clé dans le chemin (ligne 16). */
    private static final String SUPPRIMER = "route DELETE /notes/:id connected (id: Ref<Note>) -> Ref<Note> {"
            + " return Note.delete(id) }\n";

    /** La table User d'un badge, et son bloc. */
    private static final String USER_ET_BADGE = "type Password = Text<15..200>\ntable User {\n id: Id\n email: Email\n"
            + " password: Secret<Password>\n access read when id == me\n access write when id == me\n"
            + " access delete when never\n}\nbadge {\n table: User\n login: email\n secret: password\n session: 12 h\n"
            + " idle: 15 min\n attempts: 5 per minute\n}\n";

    private static Resultat accepte(String source, String pourquoi) {
        Resultat r = Outils.compiler(source);
        Verif.vrai(r.erreurs().isEmpty() && r.reussie() && r.moduleWasm() != null && r.manifeste() != null,
                pourquoi + " : aucune erreur attendue, obtenu " + r.erreurs() + "\n" + source);
        TestsManifeste.accord(pourquoi, r, source);
        return r;
    }

    /** Refusé par cette seule erreur, à cette ligne et cette colonne, dont le message contient ce morceau. */
    private static void refus(String route, String code, int ligne, int colonne, String morceau) {
        Resultat r = Outils.compiler(TABLES + route);
        Verif.egal(1, r.erreurs().size(), "une seule erreur pour " + route + " : " + r.erreurs());
        Diagnostic d = r.erreurs().get(0);
        Verif.egal(code + "@" + ligne + ":" + colonne, d.code() + "@" + d.position().ligne() + ":"
                + d.position().colonne(), route);
        Verif.contient(d.message(), morceau, route);
        Verif.vrai(!r.reussie() && r.moduleWasm() == null && r.manifeste() == null, "aucune sortie : " + route);
    }

    // ------------------------------------------------------------------ la forme admise

    public void testLaFormeAdmise() {
        Resultat r = accepte(TABLES + SUPPRIMER, "DELETE /notes/:id");
        String m = r.manifeste();
        Verif.contient(m, "\nexport\tDELETE /notes/:id\tfonction\ti32,i32\ti64,i64\n", "l'export porte le motif");
        Verif.contient(m, "\nroute\tDELETE /notes/:id\tid:Ref<Note>\tRef<Note>\tconnecte\n", "la route");
        Verif.egal(36, Limites.OCTETS_D_UN_UUID, "un uuid écrit fait 36 octets");
        Verif.contient(m, "\necriture\tDELETE /notes/:id\tNote.delete\tid:Id\t-\t36\tDELETE FROM ONLY \"public\".\"Note\" "
                + "WHERE \"id\" = ?\n", "la clé seule : 36 octets, pas le plafond d'un corps JSON (1 070)");
        // Le schéma ne change pas : une route ne change rien à la base.
        Verif.egal(Outils.accepte(TABLES).schemaSql(), r.schemaSql(), "le même schéma que les tables seules");
        // Un chemin plus profond, un nom d'une lettre, un nom à soulignés, et la flèche collée ailleurs que sur le nom.
        accepte(TABLES + SUPPRIMER.replace("/notes/:id", "/api/v1/notes/:id"), "un préfixe de trois segments");
        accepte(TABLES + "route DELETE /n/:n connected (n: Ref<Note>) -> Ref<Note> { return Note.delete(n) }\n",
                "un nom d'une lettre");
        accepte(TABLES + "route DELETE /n/:_la_2 connected (_la_2: Ref<Note>) -> Ref<Note> { return Note.delete(_la_2) }\n",
                "un nom à soulignés et chiffres");
        // La suppression par un corps JSON reste admise, sans changer.
        Verif.contient(accepte(TABLES + SUPPRIMER.replace("/:id", ""), "DELETE /notes").manifeste(), "\t1070\tDELETE FROM",
                "le plafond d'un corps JSON");
    }

    /** Le module d'une suppression par chemin seule : ni lecteur de JSON, ni motif de corps ; les motifs 6 et 11 seuls. */
    public void testLeModuleNeLitQueLeSegment() {
        Resultat r = accepte(TABLES + SUPPRIMER, "DELETE /notes/:id");
        String wat = r.moduleWat();
        Verif.contient(wat, "la porte de chemin de DELETE /notes/:id", "la porte de chemin");
        for (String absent : new String[] {"$blancs", "$jeton", "$chaine", "la porte JSON de", "Refus 7 ", "Refus 8 ",
            "Refus 9 ", "Refus 10 ", "Refus 1 "}) {
            Verif.vrai(!wat.contains(absent), "rien d'un corps JSON : " + absent);
        }
        Verif.contient(wat, "l'hôte y écrit le segment de chemin d'une suppression ; ", "la mémoire dit ce qu'elle reçoit");
        Verif.contient(wat, "\n;; Refus 6 : ", "la place refusée");
        Verif.contient(wat, "\n;; Refus 11 : ", "une valeur mal écrite");
        // La porte : la longueur exacte, puis les majuscules, puis l'uuid ; un arrêt pour chacun.
        String porte = wat.substring(wat.indexOf("la porte de chemin de DELETE /notes/:id"));
        porte = porte.substring(0, porte.indexOf("\n  )\n"));
        Verif.contient(porte, "local.get $longueur\n    i32.const 36\n    i32.sub\n    if\n      i32.const 11\n", "36 octets");
        Verif.contient(porte, "i32.const 65\n        i32.sub\n        i32.const 26\n        i32.lt_u\n        if\n"
                + "          i32.const 11\n", "aucune majuscule");
        Verif.contient(porte, "call $uuid\n", "l'uuid, lu par le module");
        LecteurWasm m = LecteurWasm.lire(r.moduleWasm());
        Verif.egal(2, m.imports.size(), "deux imports : le refus, la suppression");
        // Avec une création, les deux portes : chacune la sienne, dans l'ordre du source.
        Resultat deux = accepte(TABLES + "route POST /notes connected (title: Text<1..200>, public: Bool) -> Ref<Note> {"
                + " return Note.create { author: me, title: title, public: public } }\n" + SUPPRIMER, "créer et supprimer");
        Verif.contient(deux.moduleWat(), "la porte JSON de POST /notes", "la création garde sa porte JSON");
        Verif.contient(deux.moduleWat(), "la porte de chemin de DELETE /notes/:id", "la suppression a la sienne");
    }

    // ------------------------------------------------------------------ les formes refusées

    public void testLesAutresFormesSontRefusees() {
        String suite = " connected (id: Ref<Note>) -> Ref<Note> { return Note.delete(id) }\n";
        // Deux paramètres de chemin, ou un segment après le paramètre.
        refus("route DELETE /notes/:id/:autre" + suite, Codes.PAS_ENCORE_PRIS_EN_CHARGE, 16, 14, "un seul paramètre");
        refus("route DELETE /notes/:id/parts" + suite, Codes.PAS_ENCORE_PRIS_EN_CHARGE, 16, 14, "et rien ne le suit");
        refus("route DELETE /notes/:id/" + suite, Codes.SYNTAXE, 16, 14, "Chemin de route mal formé");
        // Sans segment fixe avant lui.
        refus("route DELETE /:id" + suite, Codes.PAS_ENCORE_PRIS_EN_CHARGE, 16, 14, "au moins un segment fixe");
        // Un nom absent, mal formé, ou auquel quelque chose se colle.
        refus("route DELETE /notes/:" + suite, Codes.SYNTAXE, 16, 14, "après `:` vient le nom");
        refus("route DELETE /notes/:1" + suite, Codes.SYNTAXE, 16, 14, "après `:` vient le nom");
        refus("route DELETE /notes/:id-x" + suite, Codes.SYNTAXE, 16, 14, "rien ne s'y colle");
        refus("route DELETE /notes/:id:x" + suite, Codes.SYNTAXE, 16, 14, "rien ne s'y colle");
        refus("route DELETE /notes/x:id" + suite, Codes.SYNTAXE, 16, 22, "");
        // Une autre méthode que DELETE : GET, seulement avec un filtre (TestsFiltres) ; POST, jamais.
        refus("route GET /notes/:id connected -> List<Note> { return Note.all() }\n", Codes.PAS_ENCORE_PRIS_EN_CHARGE, 16, 11,
                "la valeur d'un filtre");
        refus("route POST /notes/:id connected (title: Text<1..200>, public: Bool) -> Ref<Note> { return Note.create {"
                + " author: me, title: title, public: public } }\n", Codes.PAS_ENCORE_PRIS_EN_CHARGE, 16, 12,
                "que dans une route `DELETE`");
        // Un nom qui ne correspond pas : celui du chemin, celui du paramètre, exactement.
        refus("route DELETE /notes/:note connected (id: Ref<Note>) -> Ref<Note> { return Note.delete(id) }\n",
                Codes.NOM_INCONNU, 16, 14, "`:id`");
        refus("route DELETE /notes/:Id" + suite, Codes.NOM_INCONNU, 16, 14, "`:id`");
        // Un type autre que Ref<T> de la table supprimée.
        refus("route DELETE /notes/:id connected (id: Int) -> Ref<Note> { return Note.delete(id) }\n",
                Codes.TYPES_INCOMPATIBLES, 16, 79, "son type est `Ref<Note>`");
        refus("route DELETE /notes/:id connected (id: Text<36..36>) -> Ref<Note> { return Note.delete(id) }\n",
                Codes.TYPES_INCOMPATIBLES, 16, 88, "son type est `Ref<Note>`");
        refus("route DELETE /notes/:id connected (id: Ref<User>) -> Ref<Note> { return Note.delete(id) }\n",
                Codes.TYPES_INCOMPATIBLES, 16, 85, "son type est `Ref<Note>`");
        // Deux paramètres de route : un seul, la clé.
        refus("route DELETE /notes/:id connected (id: Ref<Note>, n: Int) -> Ref<Note> { return Note.delete(id) }\n",
                Codes.PAS_ENCORE_PRIS_EN_CHARGE, 16, 7, "un seul paramètre");
        // Sans `connected` (S015), et sous les routes fixes du badge (T021).
        refus("route DELETE /notes/:id (id: Ref<Note>) -> Ref<Note> { return Note.delete(id) }\n",
                Codes.S015_ECRITURE_SANS_CONNECTED, 16, 7, "DELETE /notes/:id connected");
        refus("route DELETE /badge/:id" + suite, Codes.BADGE_INVALIDE, 16, 14, "/badge/:id");
    }

    /**
     * Dans un programme qui a un bloc `badge`, une suppression sans clé dans le chemin est refusée : le serveur ne la
     * servirait jamais. Le message donne la route à écrire, et elle compile. Sans badge, rien ne change.
     */
    public void testAvecUnBadgeLaCleVientDuChemin() {
        String tables = "table Note {\n id: Id\n author: Ref<User>\n access read when author == me\n access write when author == me\n"
                + " access delete when author == me\n}\n";
        String corps = " connected (id: Ref<Note>) -> Ref<Note> { return Note.delete(id) }\n";
        String badge = USER_ET_BADGE.substring(USER_ET_BADGE.indexOf("badge {"));
        String user = USER_ET_BADGE.substring(0, USER_ET_BADGE.indexOf("badge {"));
        String[][] cas = {
            // {le chemin, le nom du paramètre, le chemin proposé}
            {"/notes", "id", "/notes/:id"}, {"/notes", "cle", "/notes/:cle"}, {"/api/v1/notes", "id", "/api/v1/notes/:id"},
        };
        for (String[] c : cas) {
            String route = "route DELETE " + c[0] + corps.replace("(id", "(" + c[1]).replace("(id)", "(" + c[1] + ")")
                    .replace("delete(id", "delete(" + c[1]);
            // Le bloc `badge` avant la route, ou après : la même réponse, à la même route.
            for (String source : new String[] {user + badge + tables + route, user + tables + route + badge}) {
                int ligne = Outils.compter(source.substring(0, source.indexOf("route DELETE")), "\n") + 1;
                Resultat r = Outils.compiler(source);
                Verif.egal(List.of(Codes.PAS_ENCORE_PRIS_EN_CHARGE + "@" + ligne), r.erreurs().stream().map(d -> d.code() + "@"
                        + d.position().ligne()).toList(), "une seule erreur : " + route);
                String m = r.erreurs().get(0).message();
                Verif.egal("Dans un programme qui a un bloc `badge`, une route `DELETE` donne la clé de la ligne par son chemin : le "
                        + "serveur ne servirait jamais `DELETE " + c[0] + "`, dont la clé est dans le corps. Écris `DELETE " + c[2]
                        + "`.", m, "le message");
                Verif.vrai(r.schemaSql() == null && r.moduleWasm() == null && r.manifeste() == null && r.rapport() == null, "aucune sortie");
                Outils.accepte(source.replace("DELETE " + c[0] + " ", "DELETE " + c[2] + " "));
                accepte(source.replace(badge, ""), "sans badge : " + route);
            }
        }
        // Les autres routes d'un programme à badge ne changent pas, et une faute de la route se dit d'abord, seule.
        Outils.accepte(user + badge + tables + "route POST /notes connected -> Ref<Note> { return Note.create { author: me } }\n"
                + "route GET /notes connected -> List<Note> { return Note.all() }\n");
        Verif.egal(List.of(Codes.TYPES_INCOMPATIBLES), Outils.compiler(user + badge + tables + "route DELETE /notes connected (id: Int) -> "
                + "Ref<Note> { return Note.delete(id) }\n").erreurs().stream().map(Diagnostic::code).toList(), "le type d'abord");
    }

    /** Une adresse n'est reconnue que par une route `DELETE` : un paramètre prend tout segment à sa place. */
    public void testDeuxRoutesNeReconnaissentPasLaMemeAdresse() {
        String partage = "table Share {\n id: Id\n note: Ref<Note>\n owner: Ref<User>\n access read when owner == me\n"
                + " access write when owner == me and note.author == me\n access delete when owner == me\n}\n";
        String autre = " connected (s: Ref<Share>) -> Ref<Share> { return Share.delete(s) }\n";
        for (String[] c : new String[][] {
            {"/notes/:s", "deux paramètres à la même place, de noms différents"},
            {"/notes/tout", "un chemin fixe sous le paramètre"},
            {"/notes/0fb2c1a0-0000-4000-8000-000000000001", "un chemin fixe qui a la forme d'un uuid"}}) {
            for (boolean dabord : new boolean[] {true, false}) {
                String s = "route DELETE " + c[0] + autre;
                Resultat r = Outils.compiler(TABLES + partage + (dabord ? s + SUPPRIMER : SUPPRIMER + s));
                Verif.egal(List.of(Codes.ROUTE_EN_DOUBLE + "@25"), Outils.codes(r), c[1] + (dabord ? ", écrit avant" : ""));
                Verif.contient(r.erreurs().get(0).message(), "reconnaît les mêmes adresses que la route", c[1]);
            }
        }
        // Ailleurs, rien ne se recouvre : un autre préfixe, un segment de plus ou de moins, une autre méthode.
        for (String chemin : new String[] {"/shares/:s", "/notes/a/:s", "/notes", "/notes/a/b", "/Notes/:s"}) {
            accepte(TABLES + partage + SUPPRIMER + "route DELETE " + chemin + autre, "à côté de /notes/:id : " + chemin);
        }
        accepte(TABLES + SUPPRIMER + "route GET /notes/tout -> Int { return 1 }\n", "une autre méthode");
    }

    /** Le jeton du chemin : le motif entier, puis ce qui suit. */
    public void testLeJetonDuChemin() {
        AnalyseurLexical l = new AnalyseurLexical("/notes/:id-> Int");
        l.cheminPermis();
        Verif.egal("/notes/:id", l.suivant().texte(), "le motif, jusqu'à la flèche");
        Verif.egal(Jeton.Genre.FLECHE, l.suivant().genre(), "puis la flèche");
        AnalyseurLexical fin = new AnalyseurLexical("/n/:" + "a".repeat(Limites.LONGUEUR_MAX_CHEMIN));
        fin.cheminPermis();
        Verif.egal(Codes.IDENTIFIANT_TROP_LONG, fin.suivant().code(), "la longueur d'un chemin compte son paramètre");
    }

    // ------------------------------------------------------------------ le rapport

    public void testLeRapportDitCeQuiEstServi() {
        String rapport = accepte(TABLES + SUPPRIMER, "DELETE /notes/:id").rapport();
        Verif.contient(rapport, "sa porte de chemin, fonction ", "la porte");
        Verif.contient(rapport, "- Segment de chemin : ", "le segment");
        Verif.vrai(!rapport.contains("- Corps JSON") && !rapport.contains("sa porte JSON, fonction"),
                "aucun corps JSON dans ce module");
        String badge = Outils.accepte(USER_ET_BADGE + "table Note {\n id: Id\n author: Ref<User>\n"
                + " access read when author == me\n access write when author == me\n access delete when author == me\n}\n"
                + SUPPRIMER).rapport();
        Verif.contient(badge, "seulement quand le texte des règles de la base a été comparé", "la condition");
        Verif.contient(badge, "le serveur ne sert que les créations et les suppressions par chemin.", "ce qui est servi");
        Verif.contient(badge, "les créations et les suppressions, comptées ensemble", "le quota commun");
    }
}
