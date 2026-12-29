package langage.tests;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import langage.Compilateur;
import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Diagnostic;

/**
 * La syntaxe et ses refus, les noms et les types, S015 (aucune écriture sans utilisateur), S013 refusé dès qu'une
 * route crée dans la table en cause, le module (un import par écriture, une porte JSON exportée sous le nom de la
 * route), le manifeste (les lignes `ecriture`, le rôle) et le rapport. Ce que la porte JSON fait d'un corps, et ce
 * que l'hôte et PostgreSQL font d'une écriture, est essayé par hote\EssaisHote.java (sans base) et
 * hote\base\EssaisEcriture.java (sur la base jetable), pas ici.
 */
public final class TestsEcriture {

    /** Une table Note : lignes 7 à 15 après Outils.USER (lignes 1 à 6). Les routes suivent, ligne 16. */
    private static final String NOTE = "table Note {\n id: Id\n author: Ref<User>\n title: Text<1..200>\n public: Bool\n"
            + " access read when public or author == me\n access write when author == me\n"
            + " access delete when author == me\n}\n";

    private static final String TABLES = Outils.USER + NOTE;

    /** Créer une note (page d'exemple, `creer`), ligne 16. */
    private static final String CREER = "route POST /notes connected (title: Text<1..200>, public: Bool) -> Ref<Note> {"
            + " return Note.create { author: me, title: title, public: public } }\n";

    /** Supprimer une note (page d'exemple, `supprimer`), ligne 16 ou 17. */
    private static final String SUPPRIMER = "route DELETE /notes connected (id: Ref<Note>) -> Ref<Note> {"
            + " return Note.delete(id) }\n";

    private static Resultat accepte(String source, String pourquoi) {
        Resultat r = Outils.compiler(source);
        Verif.vrai(r.erreurs().isEmpty(), pourquoi + " : aucune erreur attendue, obtenu " + r.erreurs() + "\n" + source);
        Verif.vrai(r.reussie() && r.moduleWasm() != null && r.manifeste() != null && r.schemaSql() != null
                && r.rapport() != null, pourquoi + " : toutes les sorties");
        TestsManifeste.accord(pourquoi, r, source);
        return r;
    }

    /** Refusé par ces erreurs exactement, sans aucune sortie. */
    private static void refus(String source, List<String> attendues, String pourquoi) {
        Resultat r = Outils.compiler(source);
        Verif.egal(attendues, Outils.codes(r), pourquoi + "\n" + source);
        Verif.vrai(!r.reussie() && r.moduleWasm() == null && r.manifeste() == null && r.schemaSql() == null
                && r.rapport() == null, pourquoi + " : aucune sortie");
    }

    private static List<String> exports(LecteurWasm m) {
        List<String> noms = new ArrayList<>();
        for (LecteurWasm.Export e : m.exports) {
            noms.add(e.nom());
        }
        return noms;
    }

    private static List<String> diagnostics(Resultat r) {
        List<String> liste = new ArrayList<>();
        for (Diagnostic d : r.diagnostics()) {
            liste.add((d.estErreur() ? "erreur " : "avertissement ") + d.code() + "@" + d.position().ligne());
        }
        return liste;
    }

    // ------------------------------------------------------------------ l'exemple de la base jetable

    /**
     * exemples\base\notes-ecriture.lg, que hote\base\EssaisEcriture.java joue sur la base jetable : accepté avec le seul
     * avertissement de notes.lg (S002, à la ligne de sa règle de lecture) ; ses tables sont celles de notes.lg, mot
     * pour mot, et son schéma aussi, octet pour octet (une route ne change rien à la base) ; le manifeste a ses quatre
     * écritures, sa lecture et le rôle.
     */
    public void testLExempleDeLaBaseJetableEstAccepte() {
        Path fichier = Outils.exemples().resolve("base").resolve("notes-ecriture.lg");
        String source = Outils.lire(fichier);
        Verif.vrai(source.startsWith("// attendu: OK\n"), "notes-ecriture.lg annonce « attendu: OK »");
        Resultat r = Compilateur.compilerFichier(fichier.toString());
        Verif.egal(List.of("avertissement S002@31"), diagnostics(r), "le seul avertissement de notes.lg, à la ligne de sa"
                + " règle de lecture");
        Verif.vrai(r.reussie() && r.schemaSql() != null && r.moduleWasm() != null && r.manifeste() != null
                && r.rapport() != null, "toutes les sorties");
        TestsManifeste.accord("notes-ecriture.lg", r, source);
        String queue = Outils.notes().substring(Outils.notes().indexOf("// Types qui valident"));
        Verif.vrai(source.contains("\n" + queue + "\n// Creer une note"), "notes-ecriture.lg reprend les tables de"
                + " notes.lg mot pour mot, puis ses routes");
        Resultat notes = Compilateur.compilerFichier(Outils.exemples().resolve("notes.lg").toString());
        Verif.egal(notes.schemaSql(), r.schemaSql(), "le même schéma que notes.lg");
        Verif.contient(r.manifeste(), "\nlecture\tGET /notes\tNote.all\tconnecte\n"
                + "ecriture\tPOST /notes\tNote.create\tid:Id,title:Text<1..200>,body:Text<0..20000>,public:Bool,"
                + "author:Ref<User>\tauthor\t122262\tINSERT INTO \"public\".\"Note\" (\"id\", \"title\", \"body\", \"public\","
                + " \"author\") VALUES (?, ?, ?, ?, ?)\n"
                + "ecriture\tDELETE /notes\tNote.delete\tid:Id\t-\t1070\tDELETE FROM ONLY \"public\".\"Note\" WHERE \"id\""
                + " = ?\n"
                + "ecriture\tPOST /shares\tShare.create\tid:Id,note:Ref<Note>,with:Ref<User>,owner:Ref<User>\towner\t1118"
                + "\tINSERT INTO \"public\".\"Share\" (\"id\", \"note\", \"with\", \"owner\") VALUES (?, ?, ?, ?)\n"
                + "ecriture\tDELETE /shares\tShare.delete\tid:Id\t-\t1070\tDELETE FROM ONLY \"public\".\"Share\" WHERE"
                + " \"id\" = ?\n"
                + "role\tapp\nfin\n", "la lecture, les quatre écritures (author et owner liés à l'utilisateur), le rôle");
        // Le plafond du corps de POST /notes : un texte de 200 et un de 20 000 caractères, au plus 6 octets chacun.
        long plafond = 2 + Limites.ESPACES_D_UN_CORPS_JSON + ("title".length() + 4 + 2 + 6 * 200)
                + ("body".length() + 4 + 2 + 6 * 20000) + ("public".length() + 4 + 5);
        Verif.egal(122262L, plafond, "le plafond du corps de POST /notes");
    }

    // ------------------------------------------------------------------ les deux routes de la page d'exemple

    public void testLesDeuxRoutesSontAcceptees() {
        String source = TABLES + CREER + SUPPRIMER;
        Resultat r = accepte(source, "créer et supprimer");
        String m = r.manifeste();
        Verif.contient(m, "\nmemoire\t1\t1\nimport\thote\trefuser\tfonction\ti32\t-\n"
                + "import\thote\tNote.create\tfonction\ti32,i32,i32\ti64,i64\n"
                + "import\thote\tNote.delete\tfonction\ti64,i64\ti64,i64\n"
                + "export\tPOST /notes\tfonction\ti32,i32\ti64,i64\nexport\tDELETE /notes\tfonction\ti32,i32\ti64,i64\n"
                + "export\treserver\tfonction\ti32\ti32\nexport\tmemoire\tmemoire\n"
                + "route\tPOST /notes\ttitle:Text<1..200>,public:Bool\tRef<Note>\tconnecte\n"
                + "route\tDELETE /notes\tid:Ref<Note>\tRef<Note>\tconnecte\n",
                "la mémoire (le corps le plus long : 2 252 octets), le refus puis une écriture par route, les portes "
                + "JSON, la réservation, les routes et leurs types");
        // Le plafond d'un corps : 2 accolades + 1 024 espaces + pour chaque clé ses guillemets, `:`, `,` et sa valeur
        // la plus longue (un texte : 6 octets par caractère plus ses guillemets ; un Bool : `false` ; un uuid : 38).
        long creer = 2 + Limites.ESPACES_D_UN_CORPS_JSON + ("title".length() + 4 + 2 + 6 * 200)
                + ("public".length() + 4 + 5);
        long supprimer = 2 + Limites.ESPACES_D_UN_CORPS_JSON + ("id".length() + 4 + 38);
        Verif.egal(2252L, creer, "le plafond du corps de POST /notes");
        Verif.egal(1070L, supprimer, "le plafond du corps de DELETE /notes");
        Verif.contient(m, "\necriture\tPOST /notes\tNote.create\tid:Id,title:Text<1..200>,public:Bool,author:Ref<User>"
                + "\tauthor\t" + creer
                + "\tINSERT INTO \"public\".\"Note\" (\"id\", \"title\", \"public\", \"author\") VALUES (?, ?, ?, ?)\n"
                + "ecriture\tDELETE /notes\tNote.delete\tid:Id\t-\t" + supprimer + "\tDELETE FROM ONLY \"public\".\"Note\" "
                + "WHERE \"id\" = ?\nrole\tapp\nfin\n",
                "les deux écritures : les colonnes de la requête et leurs types, la clé tirée par l'hôte en tête, les "
                + "colonnes du module, puis `author` lié à l'utilisateur ; la suppression par la clé ; puis le rôle");
        Verif.vrai(!m.contains("RETURNING") && !m.contains("requete\t") && !m.contains("lecture\t"),
                "ni RETURNING, ni lecture");
        // Une route ne change rien à la base : le schéma est celui des tables seules.
        Verif.egal(Outils.accepte(TABLES).schemaSql(), r.schemaSql(), "le même schéma que les tables seules");
        // Le même source, deux fois : les mêmes octets.
        Resultat encore = Outils.compiler(source);
        Verif.vrai(java.util.Arrays.equals(r.moduleWasm(), encore.moduleWasm()), "le même module");
        Verif.egal(r.manifeste(), encore.manifeste(), "le même manifeste");
        Verif.egal(r.moduleWat(), encore.moduleWat(), "le même listing");
    }

    public void testLeModuleDUneEcriture() {
        Resultat r = accepte(TABLES + CREER + SUPPRIMER, "créer et supprimer");
        LecteurWasm m = LecteurWasm.lire(r.moduleWasm());
        Verif.egal(3, m.imports.size(), "trois imports : le refus, puis les deux écritures");
        Verif.egal("Note.create", m.imports.get(1).nom(), "la création, dans l'ordre des routes");
        Verif.egal("(i32, i32, i32) -> (i64, i64)", m.types.get((int) m.imports.get(1).type()).toString(),
                "un texte (début, longueur) et un Bool ; la clé créée, deux i64");
        Verif.egal("Note.delete", m.imports.get(2).nom(), "la suppression");
        Verif.egal("(i64, i64) -> (i64, i64)", m.types.get((int) m.imports.get(2).type()).toString(),
                "la clé à supprimer, la clé supprimée");
        Verif.egal(List.of("POST /notes", "DELETE /notes", "reserver", "memoire"), exports(m),
                "les portes JSON sous le nom des routes, dans l'ordre du source, puis la réservation et la mémoire");
        Verif.egal(1, m.globales.size(), "une globale : `libre`, la place réservée");
        for (LecteurWasm.Export e : m.exports) {
            if (e.genre() == 0 && !e.nom().equals("reserver")) {
                Verif.egal("(i32, i32) -> (i64, i64)", m.typeDeLaFonction(e.index()).toString(), e.nom()
                        + " : la porte JSON reçoit la zone du corps, rend la clé");
                Verif.vrai(e.index() >= 2 + 3, e.nom() + " : la porte n'est pas la fonction de la route");
            }
        }
        // La fonction de chaque route n'est pas exportée : seule sa porte JSON l'appelle, après avoir lu le corps.
        Verif.egal("(i32, i32, i32) -> (i64, i64)", m.typeDeLaFonction(3).toString(), "la route POST : ses paramètres");
        Verif.egal("(i64, i64) -> (i64, i64)", m.typeDeLaFonction(4).toString(), "la route DELETE : la clé");
        for (LecteurWasm.Export e : m.exports) {
            Verif.vrai(e.index() != 3 && e.index() != 4 || e.genre() != 0, "la fonction d'une route qui écrit n'est pas "
                    + "exportée");
        }
        String wat = r.moduleWat();
        Verif.contient(wat, "la porte JSON de POST /notes", "le listing nomme la porte");
        Verif.contient(wat, "non exportée : sa porte JSON l'appelle", "et dit que la route n'est pas exportée");
        Verif.contient(wat, "(func $chaine ", "le décodage des chaînes JSON");
        Verif.contient(wat, "(func $uuid ", "la lecture d'un uuid");
        Verif.vrai(!wat.contains("(func $entier "), "aucun Int à lire : pas de $entier");
    }

    public void testLeRapportDitLesEcritures() {
        Resultat r = accepte(TABLES + CREER + SUPPRIMER, "créer et supprimer");
        String rapport = r.rapport();
        Verif.contient(rapport, "- Import : `hote.Note.create`, la fonction 1 du module : l'hôte exécute la "
                + "requête préparée `INSERT INTO \"public\".\"Note\" (\"id\", \"title\", \"public\", \"author\") VALUES "
                + "(?, ?, ?, ?)`, sous la règle d'écriture de `Note`, la clé tirée au hasard par lui, `author` lié par lui "
                + "à l'utilisateur de l'appel ; il rend la clé de la ligne créée, ou arrête l'appel (une ligne au plus).",
                "l'import de la création");
        Verif.contient(rapport, "- Import : `hote.Note.delete`, la fonction 2 du module : l'hôte exécute la "
                + "requête préparée `DELETE FROM ONLY \"public\".\"Note\" WHERE \"id\" = ?`, sous la règle de suppression de "
                + "`Note` ; il rend la clé de la ligne supprimée", "l'import de la suppression");
        Verif.contient(rapport, "- Nom exporté : `POST /notes`, sa porte JSON, fonction ", "la porte de la création");
        Verif.contient(rapport, "- Écriture : crée une ligne de `Note`, par l'import `hote.Note.create`", "la création");
        Verif.contient(rapport, "- Écriture : supprime une ligne de `Note`, par l'import `hote.Note.delete`",
                "la suppression");
        Verif.contient(rapport, "Les routes de ce module écrivent dans la base ; il n'y a ni session, ni limite de "
                + "débit.", "la phrase de l'étape 2 changée");
        Verif.contient(rapport, "Hors de ce banc, l'hôte refuse d'appeler une route qui écrit dans la base, et il ne la "
                + "sert jamais en HTTP.", "l'identité d'essai vaut pour les écritures");
        Verif.contient(rapport, "(étape 6 de WebAssembly)", "l'étape");
        Verif.vrai(!rapport.contains("sans rien y écrire") && !rapport.contains("sans écriture ni suppression"),
                "aucune phrase des lectures qui dirait que rien n'est écrit");
        Verif.contient(rapport, "S015 : aucune écriture sans utilisateur", "le contrôle S015, dans les contrôles");
    }

    /** Une lecture, une création et une suppression dans le même module : l'ordre des imports et des lignes. */
    public void testUneLectureEtDesEcrituresDansLeMemeModule() {
        String source = TABLES + CREER + "route GET /notes connected -> List<Note> { return Note.all() }\n" + SUPPRIMER;
        Resultat r = accepte(source, "créer, lire, supprimer");
        LecteurWasm m = LecteurWasm.lire(r.moduleWasm());
        List<String> imports = new ArrayList<>();
        for (LecteurWasm.Import i : m.imports) {
            imports.add(i.nom());
        }
        Verif.egal(List.of("refuser", "Note.all", "Note.create", "Note.delete"), imports,
                "le refus, les lectures, puis les écritures");
        Verif.egal(List.of("POST /notes", "GET /notes", "DELETE /notes", "reserver", "memoire"), exports(m),
                "les routes dans l'ordre du source");
        Verif.contient(r.manifeste(), "\nlecture\tGET /notes\tNote.all\tconnecte\necriture\tPOST /notes\t",
                "la lecture, puis les écritures");
        Verif.contient(r.rapport(), "Les routes de ce module écrivent dans la base et la lisent ;", "lire et écrire");
        Verif.contient(r.rapport(), "Hors de ce banc, l'hôte refuse d'appeler une route qui lit la base ou y écrit",
                "l'identité d'essai, une fois");
        Verif.egal(1, Outils.compter(r.rapport(), "identité d'essai, donnée par le banc"), "une seule fois");
    }

    /** Un Int, un Ref vers une autre table : $entier et $jeton, la clé donnée par le module. */
    public void testUneCreationDeChaqueGenre() {
        String source = TABLES + "table Vote {\n id: Id\n note: Ref<Note>\n voter: Ref<User>\n score: Int<-5..5>\n"
                + " seen: Bool\n label: Text<0..10>\n access read when voter == me\n access write when voter == me\n"
                + " access delete when voter == me\n}\n"
                + "route POST /votes connected (n: Ref<Note>, s: Int<-1..1>, v: Bool, l: Text<1..5>) -> Ref<Vote> {"
                + " return Vote.create { label: l, seen: v, score: s, voter: me, note: n } }\n";
        Resultat r = accepte(source, "chaque genre");
        Verif.contient(r.manifeste(), "\nimport\thote\tVote.create\tfonction\ti64,i64,i64,i32,i32,i32\ti64,i64\n",
                "les colonnes dans l'ordre de la table : note (2 i64), score (i64), seen (i32), label (2 i32)");
        Verif.contient(r.manifeste(), "\necriture\tPOST /votes\tVote.create\tid:Id,note:Ref<Note>,score:Int<-5..5>,"
                + "seen:Bool,label:Text<0..10>,voter:Ref<User>\tvoter\t", "les colonnes de la requête : la clé, celles du "
                + "module dans l'ordre de la table, puis `voter`, lié à l'utilisateur");
        Verif.contient(r.manifeste(), "\tINSERT INTO \"public\".\"Vote\" (\"id\", \"note\", \"score\", \"seen\", "
                + "\"label\", \"voter\") VALUES (?, ?, ?, ?, ?, ?)\n", "la requête");
        Verif.contient(r.moduleWat(), "(func $entier ", "un Int à lire");
        Verif.contient(r.moduleWat(), "(func $jeton ", "une valeur nue");
        Verif.contient(r.moduleWat(), "(func $booleen ", "un Bool à lire");
        // Le sas de la route : l'Int de -1 à 1 (motif 1), le Bool (2), le texte (3, 4, 5).
        Verif.contient(r.moduleWat(), "le sas : s doit être entre -1 et 1, sinon refus 1", "les bornes du paramètre");
    }

    // ------------------------------------------------------------------ S015 et les refus

    public void testUneEcritureSansConnectedEstRefusee() {
        refus(TABLES + "route POST /notes (title: Text<1..200>, public: Bool) -> Ref<Note> {"
                + " return Note.create { author: me, title: title, public: public } }\n", List.of("S015@16"),
                "une création sans `connected`");
        refus(TABLES + "route DELETE /notes (id: Ref<Note>) -> Ref<Note> { return Note.delete(id) }\n",
                List.of("S015@16"), "une suppression sans `connected`");
        String journal = "table Journal {\n id: Id\n titre: Text<1..80>\n access read when never\n"
                + " access write when never\n access delete when never\n}\n";
        refus(journal + "route POST /j (titre: Text<1..80>) -> Ref<Journal> { return Journal.create { titre: titre } }\n",
                List.of("S015@8"), "même sans `me` ni table User : aucune écriture sans utilisateur");
        refus(journal + "route POST /j connected (titre: Text<1..80>) -> Ref<Journal> {"
                + " return Journal.create { titre: titre } }\n", List.of("T009@8"), "`connected` sans table User");
    }

    public void testLesRefusDUneCreation() {
        String debut = "route POST /notes connected (title: Text<1..200>, public: Bool) -> Ref<Note> { return ";
        Object[][] cas = {
            {"Note.create { author: me, title: title }", "T020@16", "un champ manquant"},
            {"Note.create { author: me, title: title, public: public, x: title }", "T006@16", "un champ inconnu"},
            {"Note.create { author: me, title: title, title: title, public: public }", "T003@16", "un champ deux fois"},
            {"Note.create { id: title, author: me, title: title, public: public }", "X001@16", "la clé donnée"},
            {"Note.create { author: me, title: me, public: public }", "T008@16", "`me` pour un texte"},
            {"Note.create { author: title, title: title, public: public }", "T008@16", "un texte pour une référence"},
            {"Note.create { author: me, title: titre, public: public }", "T017@16", "un nom qui n'est pas un paramètre"},
            {"Carnet.create { author: me }", "T017@16", "une table inconnue"},
            {"Note.create { author: me, title: title, public: public } == 1", "X001@16", "une écriture dans un calcul"},
        };
        for (Object[] c : cas) {
            refus(TABLES + debut + c[0] + " }\n", List.of((String) c[1]), (String) c[2]);
        }
        refus(TABLES + "route POST /notes connected (title: Text<1..300>, public: Bool) -> Ref<Note> {"
                + " return Note.create { author: me, title: title, public: public } }\n", List.of("T008@16"),
                "un paramètre plus long que le champ");
        refus(TABLES + "route POST /notes connected (title: Text, public: Bool) -> Ref<Note> {"
                + " return Note.create { author: me, title: title, public: public } }\n", List.of("S004@16", "T008@16"),
                "un texte sans borne reste refusé (S004), et il ne tient pas dans le champ (T008)");
        refus(TABLES + "route POST /notes connected (title: Text<1..200>, public: Bool) -> Ref<User> {"
                + " return Note.create { author: me, title: title, public: public } }\n", List.of("T008@16"),
                "un résultat qui n'est pas la clé de la table");
        refus(TABLES + "route POST /notes connected (title: Text<1..200>, public: Bool) -> Int {"
                + " return Note.create { author: me, title: title, public: public } }\n", List.of("T008@16"),
                "un résultat Int");
        refus(TABLES + CREER + CREER.replace("/notes", "/autres"), List.of("X001@17"),
                "une deuxième route qui crée dans la même table");
        refus(TABLES + "route GET /notes connected (title: Text<1..200>, public: Bool) -> Ref<Note> {"
                + " return Note.create { author: me, title: title, public: public } }\n", List.of("X001@16"),
                "une route GET n'écrit jamais");
        refus(TABLES + CREER.replace("POST", "DELETE"), List.of("X001@16"), "une création dans une route DELETE");
        refus(TABLES + CREER.replace("POST", "PUT"), List.of("X001@16"), "PUT attendra");
        refus(TABLES + CREER.replace("POST", "PATCH"), List.of("X001@16"), "une création dans une route PATCH, sans clé");
        refus(TABLES + "route POST /n connected (n: Int) -> Int { return n }\n", List.of("X001@16"),
                "une route POST qui n'écrit pas");
    }

    public void testLesTablesQuiNeSeCreentPasEncore() {
        refus(Outils.USER + "route POST /u connected -> Ref<User> { return User.create { } }\n", List.of("X001@7"),
                "la table User attendra les badges");
        String personne = "table Personne {\n id: Id\n owner: Ref<User>\n mail: Email\n access read when owner == me\n"
                + " access write when owner == me\n access delete when owner == me\n}\n";
        refus(Outils.USER + personne + "route POST /p connected -> Ref<Personne> {"
                + " return Personne.create { owner: me } }\n", List.of("X001@15"), "une table qui a un champ Email");
        String coffre = "table Coffre {\n id: Id\n owner: Ref<User>\n code: Secret<Text<12..200>>\n"
                + " access read when owner == me\n access write when owner == me\n access delete when owner == me\n}\n";
        refus(Outils.USER + coffre + "route POST /c connected -> Ref<Coffre> {"
                + " return Coffre.create { owner: me } }\n", List.of("X001@15"), "une table qui a un champ Secret");
        // Supprimer dans une telle table reste permis : rien n'y est écrit.
        accepte(Outils.USER + coffre + "route DELETE /c connected (c: Ref<Coffre>) -> Ref<Coffre> {"
                + " return Coffre.delete(c) }\n", "supprimer une ligne d'une table qui a un champ Secret");
    }

    public void testLesRefusDUneSuppression() {
        refus(TABLES + "route DELETE /notes connected (id: Ref<Note>, n: Int) -> Ref<Note> { return Note.delete(id) }\n",
                List.of("X001@16"), "deux paramètres");
        refus(TABLES + "route DELETE /notes connected (id: Ref<User>) -> Ref<Note> { return Note.delete(id) }\n",
                List.of("T008@16"), "la clé d'une autre table");
        refus(TABLES + "route DELETE /notes connected (id: Int) -> Ref<Note> { return Note.delete(id) }\n",
                List.of("T008@16"), "un Int n'est pas une clé");
        refus(TABLES + "route DELETE /notes connected (id: Ref<Note>) -> Ref<Note> { return Note.delete(x) }\n",
                List.of("T017@16"), "un nom qui n'est pas un paramètre");
        refus(TABLES + "route DELETE /notes connected (id: Ref<Note>) -> Ref<User> { return Note.delete(id) }\n",
                List.of("T008@16"), "un résultat qui n'est pas la clé de la table");
        refus(TABLES + SUPPRIMER + SUPPRIMER.replace("/notes", "/autres"), List.of("X001@17"),
                "une deuxième route qui supprime dans la même table");
        refus(TABLES + SUPPRIMER.replace("DELETE", "GET"), List.of("X001@16"), "une suppression dans une route GET");
        refus(TABLES + "route GET /n (id: Ref<Note>) -> Int { return 1 }\n", List.of("X001@16"),
                "une référence en paramètre d'une route qui n'écrit pas");
    }

    /** Le corps JSON le plus long doit tenir dans la mémoire permise (16 Mio, 6 octets par caractère au pire). */
    public void testUnCorpsTropLongEstRefuse() {
        String million = "Text<0..1000000>";
        String table = "table Gros {\n id: Id\n owner: Ref<User>\n a: " + million + "\n b: " + million + "\n c: " + million
                + "\n access read when owner == me\n access write when owner == me\n access delete when owner == me\n}\n";
        String trois = "route POST /g connected (a: " + million + ", b: " + million + ", c: " + million + ") -> Ref<Gros> {"
                + " return Gros.create { owner: me, a: a, b: b, c: c } }\n";
        refus(Outils.USER + table + trois, List.of("B002@17"), "trois textes d'un million de caractères : 18 Mo de JSON");
        String deux = "table Gros {\n id: Id\n owner: Ref<User>\n a: " + million + "\n b: " + million
                + "\n access read when owner == me\n access write when owner == me\n access delete when owner == me\n}\n"
                + "route POST /g connected (a: " + million + ", b: " + million + ") -> Ref<Gros> {"
                + " return Gros.create { owner: me, a: a, b: b } }\n";
        Resultat r = accepte(Outils.USER + deux, "deux textes d'un million de caractères : 12 Mo de JSON");
        long octets = 2 + Limites.ESPACES_D_UN_CORPS_JSON + 2L * (1 + 4 + 2 + 6_000_000L);
        Verif.contient(r.manifeste(), "\towner\t" + octets + "\t", "le plafond du corps");
        Verif.contient(r.manifeste(), "\nmemoire\t" + ((octets + Limites.PAGE - 1) / Limites.PAGE) + "\t",
                "la mémoire tient le corps");
    }

    // ------------------------------------------------------------------ S013 et une route qui crée

    /**
     * Les mêmes tables sans route restent acceptées, averties ; une route qui crée dans une autre table, ou qui
     * supprime dans `Admin`, ne change rien ; la règle juste (`user == me and project.creator == me`) est acceptée
     * sans S013.
     */
    public void testS013RefuseUneAutoPromotionQuUneRouteCree() {
        Path s18c = Outils.racine.resolve("hote").resolve("base").resolve("s18c.lg");
        Resultat r = Compilateur.compilerFichier(s18c.toString());
        Verif.egal(List.of("avertissement S013@14", "erreur S013@22"), diagnostics(r), "s18c.lg : la règle d'écriture de "
                + "Admin refusée, celle de Project avertie");
        Verif.vrai(!r.reussie() && r.moduleWasm() == null && r.manifeste() == null && r.schemaSql() == null
                && r.rapport() == null, "s18c.lg : aucune sortie");
        String m = r.erreurs().get(0).message();
        Verif.contient(m, "la route de la ligne 32 en crée", "le message nomme la route par sa ligne");
        Verif.contient(m, "l'auto-promotion se joue par un simple appel", "et dit pourquoi");
        Path admins = Outils.racine.resolve("compilateur").resolve("tests").resolve("sources").resolve("admins.lg");
        String tables = Outils.lire(admins).replace("\r\n", "\n");
        Verif.vrai(Outils.lire(s18c).replace("\r\n", "\n").startsWith(tables), "s18c.lg commence par admins.lg tel quel");
        Resultat seules = Compilateur.compilerFichier(admins.toString());
        Verif.egal(List.of("avertissement S013@14", "avertissement S013@22"), diagnostics(seules), "admins.lg, les tables "
                + "seules : accepté, averti, comme avant");
        Verif.vrai(seules.reussie() && seules.schemaSql() != null, "admins.lg : le schéma est écrit");
        String lire = "route GET /projects connected -> List<Project> { return Project.all() }\n";
        Resultat autre = Outils.compiler(tables + "route POST /noms connected (name: Text<1..100>) -> Ref<Project> {"
                + " return Project.create { creator: me, name: name } }\n");
        Verif.egal(List.of("erreur S013@14", "avertissement S013@22"), diagnostics(autre), "une route qui crée dans Project "
                + "fait refuser la règle d'écriture de Project, pas celle de Admin");
        Resultat supprime = Outils.compiler(tables + "route DELETE /admins connected (a: Ref<Admin>) -> Ref<Admin> {"
                + " return Admin.delete(a) }\n" + lire);
        Verif.egal(List.of("avertissement S013@14", "avertissement S013@22"), diagnostics(supprime), "une route qui supprime "
                + "dans Admin ne fait rien refuser");
        String juste = tables.replace("  access read when user == me\n  access write when user == me\n",
                "  access read when user == me\n  access write when user == me and project.creator == me\n");
        Verif.vrai(!juste.equals(tables), "la règle juste remplace celle de admins.lg");
        Resultat bon = Outils.compiler(juste + "route POST /admins connected (project: Ref<Project>) -> Ref<Admin> {"
                + " return Admin.create { project: project, user: me } }\n" + lire);
        Verif.vrai(bon.reussie() && !Outils.codes(bon).contains("S013@22"), "la règle juste, avec la route : acceptée, sans "
                + "S013 sur Admin : " + diagnostics(bon));
        // Le pire cas du message : des noms de 63 caractères, trois règles qui dépendent de celle de la table en cause.
        String t = "T" + "t".repeat(62);
        String a = "A" + "a".repeat(62);
        String promotion = Outils.USER + "table " + t + " {\n id: Id\n creator: Ref<User>\n"
                + " access read when creator == me or exists " + a + "(project == this, user == me)\n"
                + " access write when creator == me or exists " + a + "(project == this, user == me)\n"
                + " access delete when creator == me or exists " + a + "(project == this, user == me)\n}\n"
                + "table " + a + " {\n id: Id\n project: Ref<" + t + ">\n user: Ref<User>\n"
                + " access read when user == me\n access write when user == me\n access delete when user == me\n}\n"
                + "route POST /a connected (p: Ref<" + t + ">) -> Ref<" + a + "> { return " + a + ".create { project: p,"
                + " user: me } }\n";
        Resultat pire = Outils.compiler(promotion);
        Verif.vrai(!pire.reussie() && !pire.erreurs().isEmpty(), "le pire cas est refusé : " + Outils.codes(pire));
        for (Diagnostic d : pire.erreurs()) {
            Verif.egal("S013", d.code(), "le code");
            Verif.vrai(d.message().length() < 600, d.message().length() + " caractères : " + d.message());
        }
    }

    /** Un module sans écriture ne change pas : ni `reserver`, ni porte, ni ligne `ecriture`. */
    public void testUnModuleSansEcritureNeChangePas() {
        Resultat r = accepte(TABLES + "route GET /notes connected -> List<Note> { return Note.all() }\n", "une lecture");
        Verif.vrai(!r.manifeste().contains("ecriture\t") && !r.manifeste().contains("reserver"),
                "ni écriture, ni réservation");
        Verif.vrai(!r.moduleWat().contains("$blancs") && !r.moduleWat().contains("porte JSON"), "ni corps JSON");
        Verif.contient(r.rapport(), "Les routes de ce module lisent la base, sans rien y écrire", "la phrase des lectures");
    }
}
