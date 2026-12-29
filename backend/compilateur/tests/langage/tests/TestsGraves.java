package langage.tests;

import static langage.tests.Outils.accepte;
import static langage.tests.Outils.refuseSeul;

import java.util.ArrayList;
import java.util.List;

import langage.Resultat;
import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;

/**
 * Chaque test essaie de refaire passer le programme dangereux, par toutes les écritures connues.
 *
 *  - S007 : un `exists` qui ne parle pas de la ligne ; `connected` pour le dire en clair (S011) ;
 *  - S009 : l'auto-promotion par un champ de User (champs d'autorité, droits par colonne) ;
 *  - S008 : `not exists` sur des lignes que l'utilisateur ne voit pas ;
 *  - S010, S012 et droits SELECT : Secret et personal lisibles.
 */
public final class TestsGraves {

    private static final String MOI = "NULLIF(pg_catalog.current_setting('app.user_id', true), '')::uuid";

    /** User avec un champ `admin` : lignes 1 à 7. */
    private static final String USER = "table User {\n id: Id\n admin: Bool\n access read when id == me\n"
            + " access write when id == me\n access delete when never\n}\n";

    /** Ligne de la règle de lecture de Note dans note(). */
    private static final int LIGNE = 16;

    private static final String SHARE = "table Share {\n id: Id\n note: Ref<Note>\n with: Ref<User>\n flag: Bool\n"
            + " access read when with == me\n access write when never\n access delete when never\n}\n";

    /** User, Note (règle de lecture ligne 16, écriture ligne 17) puis Share (lignes 20 à 28). */
    private static String note(String lecture) {
        return note(lecture, "never");
    }

    private static String note(String lecture, String ecriture) {
        return USER + "table Note {\n id: Id\n author: Ref<User>\n flag: Bool\n flag2: Bool\n n: Int\n"
                + " title: Text<1..9>\n title2: Text<1..9>\n access read when " + lecture + "\n access write when " + ecriture
                + "\n access delete when never\n}\n" + SHARE;
    }

    private static List<String> avertissements(Resultat r) {
        return r.avertissements().stream().map(d -> d.code() + "@" + d.position().ligne()).toList();
    }

    /** Refusé ; le code attendu est là, à cette ligne, et tout autre code d'erreur est dans la liste permise. */
    private static void refuseAvec(String source, String code, int ligne, String... autresPermis) {
        Resultat r = Outils.compiler(source);
        Verif.vrai(Outils.codes(r).contains(code + "@" + ligne), code + " attendu ligne " + ligne + ", obtenu "
                + Outils.codes(r) + " pour :\n" + source);
        for (Diagnostic d : r.erreurs()) {
            Verif.vrai(d.code().equals(code) || List.of(autresPermis).contains(d.code()), "code imprévu : " + d);
        }
        Verif.vrai(r.schemaSql() == null && r.rapport() == null, "aucune sortie quand il y a une erreur");
    }


    public void testS007UnExistsQuiNeParlePasDeLaLigneEstRefuse() {
        // Un seul partage avec moi, de n'importe quelle note, ouvrirait TOUTES les notes.
        refuseSeul(note("exists Share(with == me)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE);
        refuseSeul(note("author == me or exists Share(with == me)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE);
        refuseSeul(note("author == me and exists Share(with == me)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE);
        refuseSeul(note("exists Share(flag == true)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE);
        refuseSeul(note("exists Share(with == me, flag == true)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE);
        // « Je suis un utilisateur » : c'est « tout connecté », qui s'écrit `connected`.
        refuseSeul(note("exists User(id == me)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE);
        refuseSeul(note("author == me or exists User(id == me)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE);
        refuseSeul(note("exists User(id == me, id == me)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE);
        // « Il existe un administrateur » : vrai pour tout le monde dès qu'il y en a un.
        refuseSeul(note("exists User(admin == true)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE);
    }

    public void testS007UnChampOrdinaireNeLiePasALaLigne() {
        // Choix strict : seul `this`, ou une référence ou clé de la ligne, lie. Un Bool ou un texte égal
        // à celui de la ligne ne désigne pas la ligne (mille lignes ont le même).
        refuseSeul(note("exists Share(flag == flag)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE);
        refuseSeul(note("exists Share(with == me, flag == flag2)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE);
        refuseSeul(note("author == me and exists Share(flag == true, flag == flag)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE);
    }

    public void testS007PartoutOuUneRegleSEcrit() {
        // En écriture, en suppression, dans un extend.
        refuseSeul(note("never", "exists Share(with == me)"), Codes.S007_EXISTS_SANS_LIEN, LIGNE + 1);
        refuseSeul(note("never") + "extend Note {\n access delete when exists Share(with == me)\n}\n",
                Codes.S007_EXISTS_SANS_LIEN, 30);
        // Deux exists dans une règle : chacun est jugé, celui qui est lié ne couvre pas l'autre.
        Resultat r = Outils.compiler(note("exists Share(note == this, with == me) or exists Share(with == me)"));
        Verif.egal(List.of("S007@" + LIGNE), Outils.codes(r), "seul le second exists est fautif");
        Verif.vrai(r.erreurs().get(0).position().colonne() > 50, "et l'erreur est placée sur lui");
    }

    public void testS007LesLiensAcceptes() {
        accepte(note("exists Share(note == this, with == me)"));
        accepte(note("exists Share(with == me, note == this)"));
        accepte(note("author == me or exists Share(note == this, with == me)"));
        // Lié par une référence de la ligne : « l'auteur de cette note a un partage avec moi ».
        accepte(note("exists Share(with == author)").replace(" access read when with == me\n", " access read when never\n"));
        // L'exception : interroger l'utilisateur connecté sur une de ses qualités.
        accepte(note("exists User(id == me, admin == true)"));
        accepte(note("author == me or exists User(admin == true, id == me)"));
    }


    public void testConnectedSeDitEnClairEtAvertitToujours() {
        Resultat r = accepte(note("connected"));
        Verif.egal(List.of("S011@" + LIGNE), avertissements(r), "un avertissement, toujours");
        Verif.contient(r.schemaSql(), "CREATE POLICY \"read$1\" ON \"public\".\"Note\" FOR SELECT TO \"app\" USING (("
                + MOI + " IS NOT NULL));", "traduit par : l'utilisateur courant n'est pas NULL");
        Verif.contient(r.rapport(), "- Classe : ouverte à tout utilisateur connecté, quelle que soit la ligne (`connected`), "
                + "ou à tout utilisateur connecté qui remplit une condition sur lui-même", "classé à part dans le rapport");
        Verif.contient(r.rapport(), "- S011, ligne " + LIGNE + " : ", "l'avertissement est dans le rapport");

        // En écriture : INSERT et UPDATE portent la même condition. Dans un extend : avertit aussi.
        r = accepte(note("never", "connected") + "extend Note {\n access delete when connected\n}\n");
        Verif.egal(List.of("S011@" + (LIGNE + 1), "S011@30"), avertissements(r), "chaque `connected` avertit");
        // (La lecture de cette table est `never` : elle précède la règle dans le USING, et ferme la modification.)
        Verif.contient(r.schemaSql(), "FOR INSERT TO \"app\" WITH CHECK ((" + MOI + " IS NOT NULL));", "INSERT");
        Verif.contient(r.schemaSql(), "FOR UPDATE TO \"app\" USING (((FALSE)) AND ((" + MOI + " IS NOT NULL))) WITH CHECK (("
                + MOI + " IS NOT NULL));", "UPDATE : la même condition des deux côtés, après la lecture");
        // Réuni à une autre règle, c'est `connected` qui donne la classe finale.
        r = accepte(note("author == me") + "extend Note {\n access read when connected\n}\n");
        Verif.contient(r.rapport(), "Règle finale, après addition des 2 règles (élargie par extend) : "
                + "`(author == me) or (connected)`", "la règle finale montre l'ajout");
        Verif.contient(r.rapport(), "- Classe de la règle finale : ouverte à tout utilisateur connecté", "et sa classe");
    }

    public void testUnExistsUserSansLienAvecLaLigneEstUnConnectedDeguise() {
        String v2 = "table User {\n id: Id\n banned: Bool\n email: Email personal\n access read when id == me\n"
                + " access write when id == me\n access delete when never\n}\n"
                + "table Profile {\n id: Id\n owner: Ref<User>\n city: Text<1..80> personal\n"
                + " access read when owner == me or exists User(id == me, banned == false)\n"
                + " access write when owner == me\n access delete when owner == me\n}\n";
        // L'erreur remplace S011 et S012 sur cette ligne.
        Resultat r = refuseSeul(v2, Codes.S010_PERSONNEL_OUVERT, 13);
        Verif.egal(List.of(), avertissements(r), "ni S011 ni S012 en plus de l'erreur");
        Verif.contient(r.erreurs().get(0).message(), "remplie dès l'inscription, `banned` à `false` par défaut)",
                "le message dit pourquoi");
        Verif.contient(r.erreurs().get(0).message(), "lie la règle à la ligne ; si chacun doit lire ces lignes, écris "
                + "`connected` en clair (sans la condition sur lui-même)", "et ce qu'il faut écrire à la place");
        // Le même source, sans le champ `personal` de Profile : classée `connected`, S011 seul, comme avant.
        r = accepte(v2.replace(" city: Text<1..80> personal\n", " city: Text<1..80>\n"));
        Verif.egal(List.of("S011@13"), avertissements(r), "sans `personal` : S011 seul");
        Verif.contient(r.avertissements().get(0).message(), "remplie dès l'inscription", "le message dit pourquoi");
        Verif.contient(r.rapport(), "- Classe : ouverte à tout utilisateur connecté, quelle que soit la ligne", "classe du rapport");

        // Toutes les écritures de la même chose : seule, en OU, conditions dans l'autre ordre, en écriture, par extend.
        Verif.egal(List.of("S011@" + LIGNE), avertissements(accepte(note("exists User(id == me, admin == true)"))), "seule");
        Verif.egal(List.of("S011@" + LIGNE), avertissements(accepte(note("author == me or exists User(admin == false, id == me)"))),
                "en OU, conditions inversées");
        Verif.egal(List.of("S011@" + LIGNE), avertissements(accepte(note("exists User(id == me, admin == true) or flag and author == me"))),
                "à côté d'une condition liée à la ligne");
        Verif.egal(List.of("S011@" + (LIGNE + 1)), avertissements(accepte(note("author == me", "exists User(id == me, admin == true)"))),
                "en écriture");
        Verif.egal(List.of("S011@30"), avertissements(accepte(note("author == me")
                + "extend Note {\n access read when exists User(id == me, admin == true)\n}\n")), "dans un extend");
        // Table personnelle : refusé.
        refuseSeul(coffre("owner == me or exists User(id == me, admin == false)"), Codes.S010_PERSONNEL_OUVERT, LIGNE_COFFRE);

        // Ce qui reste lié à la ligne : aucun avertissement.
        Verif.egal(List.of(), avertissements(accepte(note("author == me and exists User(id == me, admin == true)"))), "ET avec la ligne");
        Verif.egal(List.of(), avertissements(accepte(note("flag and exists User(id == me, admin == true)"))), "ET avec un champ");
        Verif.egal(List.of(), avertissements(accepte(note("exists User(id == me, admin == flag)"))), "valeur prise sur la ligne");
        Verif.egal(List.of(), avertissements(accepte(note("exists Share(note == this, with == me)"))), "exists lié");
        Verif.egal(List.of(), avertissements(accepte(note("(author == me or exists User(id == me, admin == true)) and flag"))),
                "le OU est restreint par la ligne");
    }

    // ------------------------------------------------------------------ messages exacts de S011 et S012

    public void testDS011DitSiToutConnecteOuSeulementLesDesignes() {
        // `== false` : la valeur par défaut d'un champ d'autorité ; chacun la remplit dès l'inscription.
        Resultat r = accepte(note("author == me or exists User(id == me, admin == false)"));
        Verif.egal(List.of("S011@" + LIGNE), avertissements(r), "classement inchangé");
        String m = r.avertissements().get(0).message();
        Verif.contient(m, "tout utilisateur connecté", "dit : tout connecté");
        Verif.contient(m, "remplie dès l'inscription (`admin` vaut `false` par défaut", "dit pourquoi");
        // `== true` : seuls ceux qu'un administrateur a désignés ; sans lien avec la ligne.
        r = accepte(note("author == me or exists User(id == me, admin == true)"));
        Verif.egal(List.of("S011@" + LIGNE), avertissements(r), "classement inchangé");
        m = r.avertissements().get(0).message();
        Verif.contient(m, "les utilisateurs désignés (`admin` à `true` dans `User`", "dit : les désignés");
        Verif.contient(m, "sans lien avec la ligne", "dit : sans lien avec la ligne");
        Verif.vrai(!m.contains("tout utilisateur connecté"), "ne dit plus : tout connecté");
        // S012 de même.
        r = accepte(coffre("owner == me or exists User(id == me, admin == true)"));
        Verif.egal(List.of("S011@" + LIGNE_COFFRE, "S012@" + LIGNE_COFFRE), avertissements(r), "S011 et S012");
        m = r.avertissements().get(1).message();
        Verif.contient(m, "ouverte aux utilisateurs désignés (`admin`)", "S012 : les désignés");
        Verif.vrai(!m.contains("tout utilisateur connecté"), "S012 ne dit plus : tout connecté");
        Verif.contient(refuseSeul(coffre("owner == me or exists User(id == me, admin == false)"), Codes.S010_PERSONNEL_OUVERT,
                LIGNE_COFFRE).erreurs().get(0).message(), "laisse passer tout utilisateur connecté", "S010 : tout connecté");
        // Un `exists` sans champ d'autorité (rien que la clé n'est pas permis) : un champ libre, chacun le remplit.
        Verif.contient(accepte(coffre("connected")).avertissements().get(1).message(), "ouverte à tout utilisateur connecté",
                "`connected` : inchangé");
    }


    public void testCUneValeurConstanteQuiCiteLaLigneEstRefusee() {
        // (a) La valeur cite la ligne mais vaut toujours false.
        refuseSeul(note("exists User(id == me, admin == (flag and not flag))"), Codes.CONDITION_CONSTANTE, LIGNE);
        refuseSeul(note("exists User(id == me, admin == (flag or not flag))"), Codes.CONDITION_CONSTANTE, LIGNE);
        // Un morceau mort ailleurs dans la règle : refusé de même.
        refuseSeul(note("author == me or (flag and not flag)"), Codes.CONDITION_CONSTANTE, LIGNE);
        Verif.contient(Outils.compiler(note("exists User(id == me, admin == (flag and not flag))")).erreurs().get(0).message(),
                "Ce morceau de la règle répond non dans tous les cas", "le message dit lequel");
        // Témoin : une vraie valeur prise sur la ligne reste permise, sans avertissement.
        Verif.egal(List.of(), avertissements(accepte(note("exists User(id == me, admin == flag)"))), "valeur liée à la ligne");
    }

    public void testCDesAtomesLiesNeCachentPlusUneRegleConnected() {
        // (b) « le propriétaire est banni ou ne l'est pas » ne dit rien.
        String bloc = "exists User(id == me, admin == false) and (exists User(id == author, admin == false) "
                + "or exists User(id == author, admin == true))";
        refuseSeul(note(bloc), Codes.CONDITION_CONSTANTE, LIGNE);
        refuseSeul(note("exists User(id == author, admin == false) or exists User(id == author, admin == true)"),
                Codes.CONDITION_CONSTANTE, LIGNE);
        // Réparti pour qu'aucun morceau ne soit constant : la règle vaut `exists User(id == me, admin == false)`.
        String lien = "exists User(id == me, admin == false) and exists User(id == author, admin == false) "
                + "or exists User(id == me, admin == false) and exists User(id == author, admin == true)";
        Verif.egal(List.of("S011@" + LIGNE), avertissements(accepte(note(lien))), "atomes liés : S011");
        // Table personnelle : refusé, comme la forme écrite d'un bloc.
        refuseSeul(coffre(lien.replace("author", "owner")), Codes.S010_PERSONNEL_OUVERT, LIGNE_COFFRE);
        // Pour `me` : jamais les deux à la fois. Les exiger ensemble ne laisse passer personne.
        refuseSeul(note("exists User(id == me, admin == true) and exists User(id == me, admin == false)"),
                Codes.CONDITION_CONSTANTE, LIGNE);
        // Témoin : deux exists sur des lignes différentes ne sont pas liés.
        Verif.egal(List.of(), avertissements(accepte(note("exists User(id == me, admin == false) and (exists User(id == author, "
                + "admin == false) or exists Share(note == this, flag == true))"))), "pas de lien : rien");
    }

    public void testCUneRegleConnectedCoupeeParUnExtendEstVue() {
        // (c) Chaque moitié exige une condition sur la ligne ; réunies, elles n'en exigent plus.
        String source = note("exists User(id == me, admin == false) and flag")
                + "extend Note {\n access read when exists User(id == me, admin == false) and not flag\n}\n";
        Resultat r = accepte(source);
        Verif.egal(List.of("S011@30"), avertissements(r), "S011 sur la dernière règle");
        Verif.contient(r.avertissements().get(0).message(), "réunies elles laissent passer", "le message dit pourquoi");
        Verif.contient(r.rapport(), "- Classe de la règle finale : ouverte à tout utilisateur connecté", "le rapport montre la classe réunie");
        // Table personnelle : refusé (coupée en deux, la forme déguisée l'est aussi), sur la dernière règle.
        String coffre = coffre("exists User(id == me, admin == false) and flag")
                + "extend Coffre {\n access read when exists User(id == me, admin == false) and not flag\n}\n";
        Resultat refus = refuseSeul(coffre, Codes.S010_PERSONNEL_OUVERT, 22);
        Verif.contient(refus.erreurs().get(0).message(), "réunies, elles laissent passer tout utilisateur connecté",
                "le message dit pourquoi");
        Verif.egal(List.of(), avertissements(refus), "ni S011 ni S012 en plus de l'erreur");
        // Témoin : les deux moitiés laissent une vraie condition sur la ligne.
        Verif.egal(List.of(), avertissements(accepte(note("exists User(id == me, admin == false) and flag")
                + "extend Note {\n access read when exists User(id == me, admin == false) and flag2\n}\n")), "pas réunies en connected");
    }

    public void testD74LeRefusNeVautQuePourToutConnecteEnLectureDUneTablePersonnelle() {
        // Le reste ne change pas. En écriture sur la même table : S011 seul (S010 et S012 portent sur la lecture).
        Resultat r = accepte(coffre("owner == me").replace("access write when owner == me",
                "access write when owner == me or exists User(id == me, admin == false)"));
        Verif.egal(List.of("S011@" + (LIGNE_COFFRE + 1)), avertissements(r), "écriture : S011 seul");
        // Les seuls utilisateurs désignés (`admin == true`) : S011 et S012, comme avant.
        Verif.egal(List.of("S011@" + LIGNE_COFFRE, "S012@" + LIGNE_COFFRE),
                avertissements(accepte(coffre("owner == me or exists User(id == me, admin == true)"))), "désignés : avertissements");
        // `connected` en clair : S011 et S012, même à côté de la forme déguisée coupée par deux `extend`.
        String coupee = "extend Coffre {\n access read when exists User(id == me, admin == false) and flag\n}\n"
                + "extend Coffre {\n access read when exists User(id == me, admin == false) and not flag\n}\n";
        Verif.egal(List.of("S011@" + LIGNE_COFFRE, "S012@" + LIGNE_COFFRE), avertissements(accepte(coffre("connected") + coupee)),
                "dit en clair : avertissements");
        Resultat refus = refuseSeul(coffre("exists User(id == me, admin == true)") + coupee, Codes.S010_PERSONNEL_OUVERT, 25);
        Verif.egal(List.of("S011@" + LIGNE_COFFRE, "S012@" + LIGNE_COFFRE), avertissements(refus),
                "la règle des désignés reste signalée, l'erreur est sur la dernière règle");
        // Le seul champ personnel est un Secret : refusé aussi (la table est tenue pour personnelle, comme pour S010).
        Resultat secret = refuseSeul(coffre("owner == me or exists User(id == me, admin == false)").replace(" mail: Email personal\n",
                " mail: Email\n"), Codes.S010_PERSONNEL_OUVERT, LIGNE_COFFRE);
        Verif.contient(secret.erreurs().get(0).message(), "champ `personal` (`pin`)", "le champ Secret est nommé");
    }

    public void testD74EtD75LesMessagesRestentCourtsAvecDesNomsDe63() {
        // Le pire cas des messages de refus : noms de 63 caractères (le maximum), un champ personnel `Secret`, plusieurs
        // champs d'autorité à `false` ; règle seule, règles réunies par `extend`, et S013.
        String t = "T" + "t".repeat(62);
        String p = "p" + "p".repeat(62);
        String a = "a" + "a".repeat(62);
        String b = "b" + "b".repeat(62);
        String user = "table User {\n id: Id\n " + a + ": Bool\n " + b + ": Bool\n access read when id == me\n"
                + " access write when id == me\n access delete when never\n}\n";
        String deguise = "exists User(id == me, " + a + " == false, " + b + " == false)";
        String seule = user + "table " + t + " {\n id: Id\n owner: Ref<User>\n flag: Bool\n " + p + ": Secret<Text<8..64>> personal\n"
                + " access read when owner == me or " + deguise + "\n access write when owner == me\n access delete when never\n}\n";
        String reunies = seule.replace("owner == me or " + deguise, deguise + " and flag")
                + "extend " + t + " {\n access read when " + deguise + " and not flag\n}\n";
        String m = "M" + "m".repeat(62);
        String o = "o" + "o".repeat(62);
        String promotion = U13 + "table " + t + " {\n id: Id\n creator: Ref<User>\n"
                + " access read when creator == me or exists " + m + "(project == this, user == me, " + o + " == true)\n"
                + " access write when creator == me or exists " + m + "(project == this, user == me, " + o + " == true)\n"
                + " access delete when creator == me or exists " + m + "(project == this, user == me, " + o + " == true)\n}\n"
                + "table " + m + " {\n id: Id\n project: Ref<" + t + ">\n user: Ref<User>\n " + o + ": Bool\n"
                + " access read when user == me\n access write when user == me\n access delete when user == me\n}\n";
        String[][] cas = {{seule, "S010"}, {reunies, "S010"}, {promotion, "S013"}};
        for (String[] c : cas) {
            Resultat r = Outils.compiler(c[0]);
            Verif.egal(1, r.erreurs().size(), "une erreur : " + Outils.codes(r));
            Diagnostic d = r.erreurs().get(0);
            Verif.egal(c[1], d.code(), "le code");
            Verif.vrai(d.message().length() < 600, c[1] + " : " + d.message().length() + " caractères : " + d.message());
            if (c[1].equals("S010")) {
                // Le pire cas est bien celui-ci : plusieurs champs d'autorité.
                Verif.contient(d.message(), "et d'autres à `false` par défaut", "plusieurs champs d'autorité");
            } else {
                Verif.contient(d.message(), "et 2 autre(s) règle(s)", "les autres règles comptées");
            }
            Verif.vrai(d.message().matches("[\\p{L}\\p{N} .,:;!?'`()<>=«»\\-+_/\\\\{}%@\\[\\]\"*|#]+"), "caractères permis : " + d.message());
        }
    }

    public void testConnectedSEcritSeul() {
        // Comme `always` : jamais dans une expression, où il se noierait.
        for (String condition : new String[] {"connected or flag", "flag and connected", "not connected", "connected == true",
            "(connected)", "exists Share(note == this, flag == connected)", "connected and author == me"}) {
            refuseSeul(note(condition), Codes.SYNTAXE, LIGNE);
        }
        // C'est un mot réservé : il ne peut pas nommer un champ ou une table.
        refuseSeul(note("never").replace(" flag2: Bool\n", " connected: Bool\n"), Codes.SYNTAXE, 12);
        refuseSeul("table connected {\n id: Id\n}\n", Codes.SYNTAXE, 1);
    }

    public void testConnectedExigeLaTableDesUtilisateurs() {
        refuseSeul("table T {\n id: Id\n access read when connected\n access write when never\n access delete when never\n}\n",
                Codes.ME_SANS_TABLE_USER, 3);
    }


    public void testS009UnChampDAutoriteNEstNiCreableNiModifiableParLApplication() {
        Resultat r = accepte(note("author == me or exists User(id == me, admin == true)"));
        String sql = r.schemaSql();
        Verif.contient(sql, "  \"admin\" boolean DEFAULT FALSE NOT NULL, -- champ d'autorité", "faux par défaut");
        Verif.contient(sql, "\nGRANT SELECT (\"id\", \"admin\") ON \"public\".\"User\" TO \"app\";\n", "lisible");
        Verif.contient(sql, "\nGRANT INSERT (\"id\") ON \"public\".\"User\" TO \"app\";\n", "pas créable avec admin");
        Verif.vrai(!sql.contains("GRANT UPDATE (\"admin\"") && !sql.contains(", \"admin\") ON \"public\".\"User\" TO \"app\";\nGRANT DELETE"),
                "aucun UPDATE sur admin");
        // User n'a plus aucune colonne modifiable (id est la clé, admin est d'autorité) : aucun droit UPDATE du tout.
        Verif.egal(0, Outils.compter(sql, "GRANT UPDATE (\"id\""), "jamais d'UPDATE sur une clé");
        Verif.vrai(!sql.matches("(?s).*GRANT UPDATE \\([^)]*\\) ON \"public\"\\.\"User\".*"), "aucun GRANT UPDATE sur User");
        Verif.contient(r.rapport(), "- `User`.`admin` : lu d'abord par `access read` de `Note`, ligne " + LIGNE + ".",
                "le rapport liste le champ d'autorité");
        Verif.contient(r.rapport(), "**seul un administrateur de la base peut les changer.**", "et dit qui peut le changer");
        Verif.contient(r.rapport(), "| `admin` | `Bool` | champ d'autorité |", "marqué dans le tableau de User");
        Verif.contient(r.rapport(), "- modifier (UPDATE) : aucune colonne\n", "les droits par colonne sont dits");
    }

    private static String adhesions(String ecritureDeMember) {
        return "table User {\n id: Id\n access read when id == me\n access write when id == me\n access delete when never\n}\n"
                + "table Project {\n id: Id\n name: Text<1..80>\n"
                + " access read when exists Member(project == this, user == me)\n"
                + " access write when exists Member(project == this, user == me, owner == true)\n"
                + " access delete when exists Member(project == this, user == me, owner == true)\n}\n"
                + "table Member {\n id: Id\n project: Ref<Project>\n user: Ref<User>\n owner: Bool\n"
                + " access read when user == me\n access write when " + ecritureDeMember + "\n access delete when user == me\n}\n";
    }

    public void testS013AutoPromotionParUneTableDeLiaison() {
        // S013 est sur la règle d'écriture qui laisse faire (ligne 20).
        Resultat r = refuseSeul(adhesions("user == me"), Codes.S013_AUTO_PROMOTION, 20);
        String message = r.erreurs().get(0).message();
        Verif.contient(message, "La règle `access write` de `Member` laisse", "quelle règle laisse écrire");
        Verif.contient(message, "fixer lui-même `owner` ; or", "le champ qu'il fixe");
        Verif.contient(message, "or `access write` de `Project` (ligne 11) en dépend", "qui lit");
        Verif.contient(message, "et 2 autre(s) règle(s)", "les deux autres règles qui en dépendent (lecture, suppression)");
        Verif.contient(message, "peut refuser à tort", "le faux positif possible est dit");
        // Écriture ouverte plus largement : refusé de même (plus l'avertissement de la règle elle-même).
        Verif.egal(List.of("S011@20"), avertissements(refuseSeul(adhesions("connected"), Codes.S013_AUTO_PROMOTION, 20)),
                "connected : S011 en plus");
        Verif.egal(List.of("S002@20"), avertissements(refuseSeul(adhesions("always"), Codes.S013_AUTO_PROMOTION, 20)),
                "always : S002 en plus");
        // Un autre Bool de Member ne change rien : une erreur par règle d'écriture (la règle descend d'une ligne).
        refuseSeul(adhesions("user == me").replace(" owner: Bool\n", " owner: Bool\n actif: Bool\n"), Codes.S013_AUTO_PROMOTION, 21);
        // Lu aussi par un chemin depuis une autre table : la ligne de Member est fixée par la tâche, pas par l'intrus.
        String tache = adhesions("user == me") + "table Task {\n id: Id\n member: Ref<Member>\n"
                + " access read when member.user == me\n access write when member.user == me and member.owner\n"
                + " access delete when never\n}\n";
        refuseSeul(tache, Codes.S013_AUTO_PROMOTION, 20);

        // Ce qui n'est pas refusé.
        Verif.egal(List.of(), avertissements(accepte(adhesions("never"))), "Member ne s'écrit pas");
        // La règle fixe owner à false : plus de promotion propriétaire ; mais chacun s'inscrit encore membre de n'importe quel
        // projet, donc le lit (écrire et supprimer exigent owner).
        Resultat fixe = accepte(adhesions("user == me and owner == false"));
        Verif.egal(List.of("S013@20"), avertissements(fixe), "s'inscrire soi-même reste signalé");
        Verif.contient(fixe.rapport(), "- S013, ligne 20 : ", "l'avertissement est dans le rapport");
        Verif.contient(fixe.avertissements().get(0).message(), "`access read` de `Project` (ligne 10)", "pour la lecture");
        Verif.vrai(!fixe.avertissements().get(0).message().contains("`access write` de `Project`"), "plus pour l'écriture");
        // « Seul un propriétaire du projet ajoute un membre » : l'écriture passe par un exists.
        Verif.egal(List.of(), avertissements(accepte(adhesions("exists Member(project == project, user == me, owner == true)"))),
                "l'écriture passe par un exists");
        // Un Bool lu seulement par les règles de sa propre table (notes.lg : `public`) : rien.
        Verif.egal(List.of("S002@30"), avertissements(accepte(Outils.notes())), "notes.lg : S002 seul");
    }

    // ------------------------------------------------------------------ S013 jugé sur le fond

    private static final String U13 = "table User {\n id: Id\n email: Email\n access read when id == me\n"
            + " access write when id == me\n access delete when never\n}\n";

    /** Project (créateur, et les membres propriétaires écrivent), puis Member dont la règle d'écriture est donnée. */
    private static String projet(String ecritureDeProject, String champsDeMember, String ecritureDeMember, String suite) {
        return U13 + "table Project {\n id: Id\n creator: Ref<User>\n needed: Int<0..9>\n"
                + " access read when creator == me or exists Member(project == this, user == me)\n"
                + " access write when " + ecritureDeProject + "\n access delete when never\n}\n"
                + "table Member {\n id: Id\n project: Ref<Project>\n user: Ref<User>\n" + champsDeMember
                + " access read when user == me\n access write when " + ecritureDeMember + "\n access delete when user == me\n}\n"
                + suite;
    }

    private static final String PAR_OWNER = "creator == me or exists Member(project == this, user == me, owner == true)";

    /** Le numéro de la ligne qui contient ce morceau (la première). */
    private static int ligneDe(String source, String morceau) {
        int i = source.indexOf(morceau);
        Verif.vrai(i >= 0, "morceau absent : " + morceau);
        return (int) source.substring(0, i).chars().filter(c -> c == '\n').count() + 1;
    }

    private static void s013Sur(String source, String regleQuiLaisseFaire, String quoi) {
        List<String> a = avertissements(accepte(source));
        Verif.vrai(a.contains("S013@" + ligneDe(source, regleQuiLaisseFaire)), quoi + " : S013 attendu sur `" + regleQuiLaisseFaire
                + "`, obtenu " + a + " pour :\n" + source);
    }

    private static void sansS013(String source, String quoi) {
        List<String> a = avertissements(accepte(source));
        Verif.vrai(a.stream().noneMatch(x -> x.startsWith("S013")), quoi + " : aucun S013 attendu, obtenu " + a + " pour :\n" + source);
    }

    private static void s013RefuseSur(String source, String regleQuiLaisseFaire, String quoi) {
        Resultat r = Outils.compiler(source);
        List<String> codes = Outils.codes(r);
        Verif.vrai(codes.contains("S013@" + ligneDe(source, regleQuiLaisseFaire)), quoi + " : erreur S013 attendue sur `"
                + regleQuiLaisseFaire + "`, obtenu " + codes + " pour :\n" + source);
        Verif.vrai(codes.stream().allMatch(x -> x.startsWith("S013@")), quoi + " : une autre erreur que S013 : " + codes);
        Verif.vrai(r.schemaSql() == null && r.rapport() == null, quoi + " : aucune sortie quand il y a une erreur");
    }

    public void testBS013LesFormesConnuesSontToutesVues() {
        String owner = " owner: Bool\n";
        // Témoin (v5).
        s013RefuseSur(projet(PAR_OWNER, owner, "user == me", ""), "access write when user == me", "v5");
        // 48 : un `exists` dans un « ou » ne ferme rien, le premier membre suffit.
        s013RefuseSur(projet(PAR_OWNER, owner, "user == me or exists Project(id == project, creator == me)", ""),
                "access write when user == me or", "48");
        // 49 : `user.id == me` vaut `user == me`.
        s013RefuseSur(projet(PAR_OWNER, owner, "user.id == me", ""), "access write when user.id == me", "49");
        // 50 : une autorité en Int, comparée à un champ du projet.
        s013RefuseSur(projet("creator == me or exists Member(project == this, user == me, level == needed)", " level: Int<0..9>\n",
                "user == me", ""), "access write when user == me", "50 Int");
        String admin = U13 + "table Project {\n id: Id\n creator: Ref<User>\n"
                + " access read when creator == me or exists Admin(project == this, user == me)\n"
                + " access write when creator == me or exists Admin(project == this, user == me)\n access delete when never\n}\n"
                + "table Admin {\n id: Id\n project: Ref<Project>\n user: Ref<User>\n access read when user == me\n"
                + " access write when user == me\n access delete when user == me\n}\n";
        s013Sur(admin, " access write when user == me\n access delete when user == me\n}\n", "50 référence");
        s013Sur(projet("creator == me", owner, "user == me or exists Member(project == project, user == me, owner == true)", ""),
                "access write when user == me or", "51 même table");
        String equipe = "table Team {\n id: Id\n creator: Ref<User>\n access read when creator == me\n"
                + " access write when creator == me\n access delete when creator == me\n}\n";
        s013RefuseSur(projet(PAR_OWNER, owner + " team: Ref<Team>\n", "user == me and team.creator == me", equipe),
                "access write when user == me and team.creator == me", "51 deux sauts");
        // Écriture ouverte plus largement.
        s013RefuseSur(projet(PAR_OWNER, owner, "connected", ""), "access write when connected", "connected");
        // Par un chemin : une table dont tout connecté modifie les lignes, lue par un chemin depuis une autre ; le champ
        // lu est une référence (`board.owner`) : AVERTISSEMENT.
        String tache = U13 + "table Board {\n id: Id\n owner: Ref<User>\n access read when connected\n access write when connected\n"
                + " access delete when never\n}\n"
                + "table Task {\n id: Id\n board: Ref<Board>\n access read when board.owner == me\n access write when board.owner == me\n"
                + " access delete when never\n}\n";
        s013Sur(tache, " access write when connected\n", "chemin vers une ligne que chacun modifie");
    }

    public void testBS013NeDitRienQuandLEcritureDependDUneLigneQueLUtilisateurNeControlePas() {
        String owner = " owner: Bool\n";
        sansS013(projet(PAR_OWNER, owner, "exists Project(id == project, creator == me)", ""), "seul le créateur ajoute");
        sansS013(projet(PAR_OWNER, owner, "user == me and exists Project(id == project, creator == me)", ""),
                "le créateur s'ajoute lui-même");
        // La règle fixe le champ (et Project ne se lit plus par l'adhésion : sinon s'inscrire suffit à le lire).
        sansS013(projet(PAR_OWNER, owner, "user == me and owner == false", "")
                .replace("access read when creator == me or exists Member(project == this, user == me)", "access read when creator == me"),
                "la règle fixe le champ");
        s013Sur(projet(PAR_OWNER, owner, "user == me and owner == false", ""), "access write when user == me and owner == false",
                "s'inscrire soi-même donne la lecture du projet : signalé");
        sansS013(projet(PAR_OWNER, owner, "never", ""), "Member ne s'écrit pas");
        sansS013(projet(PAR_OWNER, owner, "exists Member(project == project, user == me, owner == true)", ""),
                "seul un propriétaire ajoute (cercle : personne ne commence)");
        // Signalé aussi.
        String equipeFermee = "table Team {\n id: Id\n creator: Ref<User>\n access read when creator == me\n"
                + " access write when never\n access delete when never\n}\n";
        s013RefuseSur(projet(PAR_OWNER, owner + " team: Ref<Team>\n", "user == me and team.creator == me", equipeFermee),
                "access write when user == me and team.creator == me", "deux sauts, équipe créée par l'administrateur");
        // La ligne visée elle-même : une écriture ouverte à tous les lecteurs laisse changer le propriétaire.
        String doc = U13 + "table Doc {\n id: Id\n owner: Ref<User>\n open: Bool\n access read when owner == me or open\n"
                + " access write when open\n access delete when owner == me\n}\n";
        s013Sur(doc, " access write when open\n", "même ligne : on se met propriétaire d'un document ouvert, puis on le supprime");
        sansS013(doc.replace(" access write when open\n", " access write when owner == me\n"), "même ligne, écriture par le propriétaire");
        // La ligne créée doit aussi être lisible par lui : sinon le `exists` ne la voit pas.
        sansS013(projet(PAR_OWNER, owner, "user == me", "").replace(" access read when user == me\n", " access read when never\n"),
                "ligne créée mais illisible");
        // Les exemples : notes.lg (partage de ses propres notes) et moderation.lg (champ d'autorité de User).
        sansS013(Outils.notes(), "notes.lg");
        sansS013(Outils.lire(Outils.exemples().resolve("moderation.lg")), "moderation.lg");
    }

    public void testBS013LeMessageDitQuiLitEtQuiLaisseEcrire() {
        // Refusé : le message nomme la règle qui laisse écrire, le champ fixé, la règle qui le lit, et compte les autres.
        String source = projet(PAR_OWNER, " owner: Bool\n", "user == me", "");
        Resultat r = Outils.compiler(source);
        int ligne = ligneDe(source, "access write when user == me");
        Diagnostic d = r.erreurs().stream().filter(x -> x.code().equals("S013") && x.position().ligne() == ligne)
                .findFirst().orElseThrow();
        Verif.contient(d.message(), "La règle `access write` de `Member` laisse", "la règle qui laisse écrire");
        Verif.contient(d.message(), "fixer lui-même `owner`", "le champ fixé");
        Verif.contient(d.message(), "or `access write` de `Project` (ligne " + ligneDe(source, "access write when creator")
                + ") en dépend, et 1 autre(s) règle(s)", "la règle qui le lit, et la lecture de Project comptée");
        Verif.contient(d.message(), "peut refuser à tort", "le refus à tort possible est dit");
        Verif.vrai(avertissements(r).contains("S013@" + ligneDe(source, "access write when creator")), "conséquence signalée");
        // L'avertissement d'une adhésion libre nomme toujours jusqu'à deux règles qui en dépendent.
        String adhesion = projet(PAR_OWNER, " owner: Bool\n", "user == me and owner == false", "");
        Diagnostic a = accepte(adhesion).avertissements().stream().filter(x -> x.code().equals("S013")).findFirst().orElseThrow();
        Verif.contient(a.message(), "`access read` de `Project` (ligne " + ligneDe(adhesion, "access read when creator") + ")",
                "une règle qui lit");
        Verif.contient(a.message(), "peut avertir à tort", "le faux positif possible est dit");
    }

    public void testLesSourcesSontRefuseesOuAverties() {
        java.nio.file.Path dossier = Outils.racine.resolve("compilateur/tests/sources");
        String[][] refus = {
            {"ou-exists.lg", "S013"}, {"chemin.lg", "S013"}, {"deux-sauts.lg", "S013"},
            {"autorite-visible.lg", "S013"}, // un autre désigné
            {"atomes-repartis.lg", "S010"}, {"atomes-repartis-ouvert.lg", "S010"}, {"extend.lg", "S010"},
            {"constante.lg", "T015"}, {"atomes-en-bloc.lg", "T015"},
        };
        for (String[] attendu : refus) {
            Resultat r = Outils.compiler(Outils.lire(dossier.resolve(attendu[0])));
            Verif.vrai(!r.erreurs().isEmpty() && r.erreurs().stream().allMatch(d -> d.code().equals(attendu[1])),
                    attendu[0] + " : refus " + attendu[1] + " attendu, obtenu " + Outils.codes(r));
        }
        Verif.vrai(avertissements(accepte(Outils.lire(dossier.resolve("admins.lg")))).stream().anyMatch(x -> x.startsWith("S013@")),
                "admins.lg : S013 en avertissement");
        sansS013(Outils.lire(dossier.resolve("sur.lg")), "sur.lg");
        sansS013(Outils.lire(dossier.resolve("autorite-cachee.lg")), "autorite-cachee.lg : la base refuse");
    }

    public void testLeRefusNeVautQueSiLaRegleQuiLitDonneLeDroitALIntrus() {
        // Une règle qui exige déjà un lien (`creator == me and ...`) ne lui donne rien : l'adhésion libre qui reste (la lecture
        // du projet) est un avertissement, le programme est accepté.
        String lie = projet("creator == me and exists Member(project == this, user == me, owner == true)", " owner: Bool\n",
                "user == me", "");
        s013Sur(lie, "access write when user == me", "lien exigé : avertissement");
        // Par un chemin vers une VALEUR (pas une référence) que chacun modifie : refusé, sur la règle qui laisse modifier.
        String tableau = U13 + "table Board {\n id: Id\n owner: Ref<User>\n open: Bool\n access read when connected\n"
                + " access write when connected\n access delete when never\n}\n"
                + "table Task {\n id: Id\n board: Ref<Board>\n author: Ref<User>\n access read when board.open\n"
                + " access write when author == me\n access delete when never\n}\n";
        s013RefuseSur(tableau, " access write when connected\n", "chemin vers une valeur que chacun modifie");
        Verif.contient(Outils.compiler(tableau).erreurs().get(0).message(), "fixer lui-même `open`", "le champ fixé");
        // La même lecture, liée à la ligne : avertissement seulement.
        s013Sur(tableau.replace("access read when board.open", "access read when board.open and author == me"),
                " access write when connected\n", "chemin, lien exigé : avertissement");
        s013Sur(projet("creator == me", " owner: Bool\n", "user == me or exists Member(project == project, user == me, owner == true)",
                ""), "access write when user == me or", "même table : avertissement");
    }

    public void testS009ToutesLesFaconsDeLireUnChampDeUser() {
        String defaut = "  \"admin\" boolean DEFAULT FALSE NOT NULL,";
        // Par un chemin à travers une référence.
        Verif.contient(accepte(note("author == me and author.admin")).schemaSql(), defaut, "chemin author.admin");
        Verif.contient(accepte(note("author.admin == flag and author == me")).schemaSql(), defaut, "chemin comparé");
        // En écriture, en suppression, dans un extend.
        Verif.contient(accepte(note("never", "author == me and author.admin")).schemaSql(), defaut, "règle d'écriture");
        Verif.contient(accepte(note("never") + "extend Note {\n access delete when exists User(id == me, admin == true)\n}\n")
                .schemaSql(), defaut, "extend");
        // Par une règle de User elle-même.
        Verif.contient(accepte(note("never").replace("access read when id == me", "access read when admin or id == me"))
                .schemaSql(), defaut, "règle de User");
        // Par deux références de suite.
        Verif.contient(accepte(note("never").replace(" access read when with == me\n",
                " access read when with == me and note.author.admin\n")).schemaSql(), defaut, "chemin note.author.admin");
        // Témoin : un champ de User que personne ne lit reste un champ ordinaire.
        String sql = accepte(note("author == me")).schemaSql();
        Verif.contient(sql, "  \"admin\" boolean NOT NULL,", "pas d'autorité sans lecture par une règle");
        Verif.contient(sql, "GRANT INSERT (\"id\", \"admin\") ON \"public\".\"User\" TO \"app\";", "créable");
        Verif.contient(sql, "GRANT UPDATE (\"admin\") ON \"public\".\"User\" TO \"app\";", "modifiable");
    }

    public void testS009UnChampDAutoriteQuiNEstPasUnBoolEstRefuse() {
        String niveau = USER.replace(" admin: Bool\n", " admin: Int<0..9>\n");
        String source = note("author == me or author.admin == n").replace(USER, niveau);
        Resultat r = refuseSeul(source, Codes.S009_CHAMP_D_AUTORITE, 3);
        Verif.contient(r.erreurs().get(0).message(), "`access read` de `Note`, ligne " + LIGNE, "le message dit quelle règle le lit");
        // Une référence vers un autre utilisateur (« mon chef ») : refusée de même.
        source = note("author == me or author.chef == me").replace(USER, USER.replace(" admin: Bool\n", " chef: Ref<User>\n"));
        refuseSeul(source, Codes.S009_CHAMP_D_AUTORITE, 3);
        // Par un exists sur User.
        source = note("exists User(id == me, admin == n)").replace(USER, niveau);
        refuseSeul(source, Codes.S009_CHAMP_D_AUTORITE, 3);
    }

    public void testLaCleNEstJamaisModifiable() {
        // Changer sa clé, c'est devenir une autre ligne : aucun UPDATE sur une colonne Id, dans aucune table.
        for (String source : new String[] {Outils.notes(), note("author == me"), Outils.regle("owner == me")}) {
            String sql = accepte(source).schemaSql();
            List<String> cles = new ArrayList<>();
            for (String ligne : sql.split("\n")) {
                if (ligne.contains(" PRIMARY KEY (")) {
                    cles.add(ligne.substring(ligne.indexOf("PRIMARY KEY (") + 13, ligne.indexOf(")", ligne.indexOf("PRIMARY KEY ("))));
                }
            }
            Verif.vrai(!cles.isEmpty(), "des clés trouvées");
            for (String ligne : sql.split("\n")) {
                if (ligne.startsWith("GRANT UPDATE")) {
                    Verif.vrai(ligne.startsWith("GRANT UPDATE (\""), "UPDATE toujours par colonne : " + ligne);
                    String colonnes = ligne.substring(ligne.indexOf('(') + 1, ligne.indexOf(')'));
                    for (String colonne : colonnes.split(", ")) {
                        Verif.vrai(!colonne.equals("\"id\""), "UPDATE sur une clé : " + ligne);
                    }
                }
                Verif.vrai(!ligne.matches("GRANT (SELECT|INSERT|UPDATE)( ON|,).*"), "droit donné sur une table entière : " + ligne);
            }
        }
    }


    public void testS008AucunExistsSousUneNegation() {
        // La sous-requête ne voit que les lignes lisibles : `not exists` dit oui à qui ne voit rien.
        refuseSeul(note("not exists Share(note == this)"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        refuseSeul(note("author == me and not exists Share(note == this)"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        refuseSeul(note("not (flag or exists Share(note == this))"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        refuseSeul(note("not (flag and (flag2 or exists Share(note == this)))"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        // Double négation : refusée aussi (c'est plus simple à tenir que « un nombre pair de not »).
        refuseSeul(note("not (not exists Share(note == this))"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        refuseSeul(note("not not exists Share(note == this)"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        // En écriture et dans un extend.
        refuseSeul(note("never", "not exists Share(note == this)"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE + 1);
        refuseSeul(note("never") + "extend Note {\n access delete when not exists Share(note == this)\n}\n",
                Codes.S008_EXISTS_SOUS_NEGATION, 30);
    }

    public void testS008AucunExistsCompare() {
        // `== false` est une négation ; `== true` et `== flag` sont refusés pareil : un exists ne se compare pas.
        refuseSeul(note("exists Share(note == this) == false"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        refuseSeul(note("false == exists Share(note == this)"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        refuseSeul(note("exists Share(note == this) != true"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        refuseSeul(note("exists Share(note == this) == true"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        refuseSeul(note("flag == exists Share(note == this)"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        refuseSeul(note("(flag or exists Share(note == this)) == flag2"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        // Caché dans la valeur d'un autre exists.
        refuseSeul(note("exists Share(note == this, flag == exists Share(note == this))"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE);
        // Avec `me` dedans : S005 s'ajoute, S008 reste.
        refuseAvec(note("not exists Share(note == this, with == me)"), Codes.S008_EXISTS_SOUS_NEGATION, LIGNE,
                Codes.S005_ME_SOUS_NEGATION);
    }

    public void testS008LesFormesPermises() {
        accepte(note("author == me or exists Share(note == this, with == me)"));
        accepte(note("not flag and exists Share(note == this, with == me)"));
        accepte(note("(flag or author == me) and (exists Share(note == this, with == me) or author == me)"));
    }


    /** Une table avec trois Secret (direct, par alias, marqué personal) et un champ personal. */
    private static String coffre(String lecture) {
        return USER + "type Cache = Secret<Text<8..64>>\n"
                + "table Coffre {\n id: Id\n owner: Ref<User>\n pw: Secret<Text<8..64>>\n code: Cache\n"
                + " pin: Secret<Text<4..4>> personal\n mail: Email personal\n flag: Bool\n"
                + " access read when " + lecture + "\n access write when owner == me\n access delete when never\n}\n";
    }

    /** Ligne de la règle de lecture dans coffre(). */
    private static final int LIGNE_COFFRE = 17;

    public void testUnSecretNEstJamaisLisibleParLeRoleApplicatif() {
        Resultat r = accepte(coffre("owner == me"));
        String sql = r.schemaSql();
        Verif.contient(sql, "\nGRANT SELECT (\"id\", \"owner\", \"mail\", \"flag\") ON \"public\".\"Coffre\" TO \"app\";\n",
                "SELECT sur tout sauf les trois Secret, même par alias, même marqué personal");
        // Le Secret reste écrivable : il faut bien pouvoir enregistrer un mot de passe.
        Verif.contient(sql, "\nGRANT INSERT (\"id\", \"owner\", \"pw\", \"code\", \"pin\", \"mail\", \"flag\") ON \"public\".\"Coffre\"",
                "INSERT sur les Secret");
        Verif.contient(sql, "\nGRANT UPDATE (\"owner\", \"pw\", \"code\", \"pin\", \"mail\", \"flag\") ON \"public\".\"Coffre\"", "UPDATE aussi");
        for (String ligne : sql.split("\n")) {
            Verif.vrai(!ligne.startsWith("GRANT SELECT") || !(ligne.contains("\"pw\"") || ligne.contains("\"code\"")
                    || ligne.contains("\"pin\"")), "SELECT donné sur un Secret : " + ligne);
            Verif.vrai(!ligne.startsWith("GRANT SELECT ON") && !ligne.contains("GRANT ALL"), "SELECT sur la table entière : " + ligne);
        }
        Verif.contient(r.rapport(), "- lire (SELECT) : `id`, `owner`, `mail`, `flag`\n", "le rapport dit ce qui est lisible");
        Verif.contient(r.rapport(), "- `Coffre`.`pw` (Secret) : illisible pour le rôle applicatif", "et ce qui ne l'est pas");
        Verif.contient(r.rapport(), "- `Coffre`.`pin` (Secret, personal) : illisible pour le rôle applicatif", "Secret et personal");
        // Même sous une lecture ouverte à tous, le Secret reste hors des droits.
        sql = accepte(coffre("always").replace(" personal", "")).schemaSql();
        Verif.contient(sql, "\nGRANT SELECT (\"id\", \"owner\", \"mail\", \"flag\") ON \"public\".\"Coffre\" TO \"app\";\n", "always compris");
    }

    public void testS010LectureOuverteSurUneTableQuiPorteUnChampPersonnel() {
        // always : erreur, plus un simple avertissement.
        refuseSeul(coffre("always"), Codes.S010_PERSONNEL_OUVERT, LIGNE_COFFRE);
        // Ouverte sans utilisateur, d'après le calcul : erreur aussi, même si `me` est mentionné.
        refuseSeul(coffre("flag"), Codes.S010_PERSONNEL_OUVERT, LIGNE_COFFRE);
        refuseSeul(coffre("flag or owner == me"), Codes.S010_PERSONNEL_OUVERT, LIGNE_COFFRE);
        refuseSeul(coffre("owner == me or not flag"), Codes.S010_PERSONNEL_OUVERT, LIGNE_COFFRE);
        // Par un extend : la règle ajoutée est jugée elle aussi.
        refuseSeul(coffre("owner == me") + "extend Coffre {\n access read when flag\n}\n", Codes.S010_PERSONNEL_OUVERT, 22);
        refuseSeul(coffre("owner == me") + "extend Coffre {\n access read when always\n}\n", Codes.S010_PERSONNEL_OUVERT, 22);
        // Un seul champ personal suffit, où qu'il soit, même Secret.
        refuseSeul(coffre("flag").replace(" mail: Email personal\n", " mail: Email\n"), Codes.S010_PERSONNEL_OUVERT, LIGNE_COFFRE);
        Verif.contient(Outils.compiler(coffre("always")).erreurs().get(0).message(), "`personal`", "le message dit pourquoi");
    }

    public void testS010CeQuiRestePermis() {
        // Exiger l'utilisateur : accepté sans avertissement.
        Verif.egal(List.of(), avertissements(accepte(coffre("owner == me"))), "lecture par le propriétaire");
        Verif.egal(List.of(), avertissements(accepte(coffre("flag and owner == me"))), "condition de plus");
        // Sans champ personal, la lecture ouverte reste un avertissement S002.
        Resultat r = accepte(coffre("flag or owner == me").replace(" personal", ""));
        Verif.egal(List.of("S002@" + LIGNE_COFFRE), avertissements(r), "S002 seulement");
        // Écriture ou suppression ouverte sur une table personnelle : S002 (le contrôle S010 porte sur la lecture).
        r = accepte(coffre("owner == me").replace("owner == me\n access delete when never", "owner == me\n access delete when always"));
        Verif.egal(List.of("S002@" + (LIGNE_COFFRE + 2)), avertissements(r), "delete always : avertissement");
    }

    public void testS012ConnectedSurUneTablePersonnelleAvertitDeuxFois() {
        Resultat r = accepte(coffre("connected"));
        Verif.egal(List.of("S011@" + LIGNE_COFFRE, "S012@" + LIGNE_COFFRE), avertissements(r), "S011 et l'avertissement dédié");
        Verif.contient(r.avertissements().get(1).message(), "(`mail`)", "S012 nomme un champ personnel lisible, pas le Secret");
        Verif.contient(r.avertissements().get(1).message(), "chacun lira cette donnée personnelle", "et dit ce qui se passe");
        // Quand le seul champ personnel est un Secret, la phrase reste vraie : la colonne n'est pas lisible.
        r = accepte(coffre("connected").replace(" mail: Email personal\n", " mail: Email\n"));
        Verif.egal(List.of("S011@" + LIGNE_COFFRE, "S012@" + LIGNE_COFFRE), avertissements(r), "Secret personal : S012 aussi");
        Verif.contient(r.avertissements().get(1).message(), "(`pin`)", "le champ nommé est le Secret");
        Verif.contient(r.avertissements().get(1).message(), "reste illisible", "et le message ne dit pas qu'on le lira");
        // En écriture, ou sans champ personal : S011 seul.
        r = accepte(coffre("owner == me").replace("access write when owner == me", "access write when connected"));
        Verif.egal(List.of("S011@" + (LIGNE_COFFRE + 1)), avertissements(r), "write connected : S011 seul");
        r = accepte(coffre("connected").replace(" personal", ""));
        Verif.egal(List.of("S011@" + LIGNE_COFFRE), avertissements(r), "sans personal : S011 seul");
    }
}
