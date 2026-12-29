package langage.tests;

import static langage.tests.Outils.FERME;
import static langage.tests.Outils.LIGNE_REGLE;
import static langage.tests.Outils.USER;
import static langage.tests.Outils.accepte;
import static langage.tests.Outils.refuse;
import static langage.tests.Outils.refuseSeul;
import static langage.tests.Outils.regle;
import static langage.tests.Outils.table;

import java.util.List;

import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;
import langage.securite.ControleDeSecurite;
import langage.securite.ControlesDeSecurite;

/** Les tests des contrôles de sécurité du compilateur. */
public final class TestsSecurite {

    private static final String LIRE = " access read when never\n";
    private static final String ECRIRE = " access write when never\n";
    private static final String SUPPRIMER = " access delete when never\n";

    private static String sansRegle(String regles) {
        return USER + "table T {\n id: Id\n" + regles + "}\n";
    }

    private static List<String> avertissements(Resultat r) {
        return r.avertissements().stream().map(d -> d.code() + "@" + d.position().ligne()).toList();
    }

    public void testChaqueControleAUnCodeEtSeDecrit() {
        List<String> codes = ControlesDeSecurite.TOUS.stream().map(ControleDeSecurite::code).toList();
        Verif.egal(List.of("S001", "S002", "S003", "S004", "S005", "S006", "S007", "S008", "S009", "S010", "S011", "S013",
                "S014", "S017", "S016"), codes, "codes stables, dans l'ordre");
        for (ControleDeSecurite c : ControlesDeSecurite.TOUS) {
            Verif.vrai(c.verifie().length() > 20 && c.neVoitPas().length() > 20, c.code() + " dit ce qu'il voit et ne voit pas");
        }
    }

    // ------------------------------------------------------------------ S001

    public void testS001UneRegleManquante() {
        refuseSeul(sansRegle(ECRIRE + SUPPRIMER), Codes.S001_REGLE_MANQUANTE, 7);
        refuseSeul(sansRegle(LIRE + SUPPRIMER), Codes.S001_REGLE_MANQUANTE, 7);
        refuseSeul(sansRegle(LIRE + ECRIRE), Codes.S001_REGLE_MANQUANTE, 7);
    }

    public void testS001TableSansAucuneRegle() {
        Resultat r = refuse(sansRegle(""), Codes.S001_REGLE_MANQUANTE, 7);
        Verif.egal(3, r.erreurs().size(), "une erreur par opération manquante");
        Verif.contient(r.erreurs().get(0).message(), "access read", "le message dit quoi ajouter");
        Verif.contient(r.erreurs().get(1).message(), "access write", "le message dit quoi ajouter");
        Verif.contient(r.erreurs().get(2).message(), "access delete when never", "le message propose never");
    }

    public void testS001UneRegleDansUnExtendNeSuffitPas() {
        refuseSeul(sansRegle(ECRIRE + SUPPRIMER) + "extend T {\n" + LIRE + "}\n", Codes.S001_REGLE_MANQUANTE, 7);
        refuseSeul(sansRegle(LIRE + SUPPRIMER) + "extend T {\n access write when always\n}\n",
                Codes.S001_REGLE_MANQUANTE, 7);
    }

    public void testS001ChaqueTableEstJugeeSeule() {
        // Les règles de User ne comptent pas pour T, et inversement.
        refuse("table User {\n id: Id\n}\ntable T {\n id: Id\n" + FERME + "}\n", Codes.S001_REGLE_MANQUANTE, 1);
    }

    // ------------------------------------------------------------------ S002

    public void testS002AlwaysAvertitSansRefuser() {
        Resultat r = accepte(sansRegle(" access read when always\n" + ECRIRE + SUPPRIMER));
        Verif.egal(List.of("S002@9"), avertissements(r), "un avertissement sur la règle");
        Verif.contient(r.rapport(), "S002, ligne 9", "l'avertissement est repris dans le rapport");
        Verif.contient(r.rapport(), "Avertissements : 1", "le résumé du rapport le compte");
        Verif.contient(r.schemaSql(), "FOR SELECT TO \"app\" USING (TRUE);", "always devient TRUE");
    }

    public void testS002AlwaysDansUnExtend() {
        Resultat r = accepte(table("") + "extend T {\n access delete when always\n}\n");
        Verif.egal(List.of("S002@14"), avertissements(r), "avertissement sur la règle du extend");
    }

    public void testS002RegleSansMe() {
        Resultat r = accepte(regle("flag"));
        Verif.egal(List.of("S002@" + LIGNE_REGLE), avertissements(r), "une règle sans me donne la même réponse à tous");
        // Mentionner `me` ne suffit pas : `flag` seul ouvre la ligne à qui n'est pas connecté.
        Verif.egal(List.of("S002@" + LIGNE_REGLE), avertissements(accepte(regle("flag or owner == me"))),
                "ouverte sans utilisateur malgré `me` : avertissement");
        Verif.egal(List.of(), avertissements(accepte(regle("flag and owner == me"))), "exige l'utilisateur : rien");
        Verif.egal(List.of(), avertissements(accepte(regle("owner == me"))), "exige l'utilisateur : rien");
        Verif.egal(List.of(), avertissements(accepte(table(""))), "never : pas d'avertissement");
    }

    public void testS002LesEquivalentsDeAlwaysNePassentPasEnSilence() {
        // Chaque écriture détournée de « tout le monde » est soit refusée, soit signalée.
        String[] conditions = {"true", "not false", "flag or true", "flag == flag", "n == n", "this == this",
            "id == this", "true == true", "flag or not flag", "not (flag and not flag)", "flag == true or flag == false"};
        for (String condition : conditions) {
            Resultat r = Outils.compiler(regle(condition));
            boolean signale = !r.reussie() || avertissements(r).contains("S002@" + LIGNE_REGLE);
            Verif.vrai(signale, "accepté sans avertissement : " + condition);
        }
        refuseSeul(regle("always or flag").replace("always or flag", "always\n or flag"), Codes.SYNTAXE, LIGNE_REGLE + 1);
    }

    public void testS002AucunAvertissementPerdu() {
        // 150 tables, 3 règles ouvertes chacune : 450 avertissements, aucun plafond.
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 150; k++) {
            sb.append("table T").append(k).append(" {\n id: Id\n access read when always\n access write when always\n"
                    + " access delete when always\n}\n");
        }
        Resultat r = accepte(sb.toString());
        Verif.egal(450, r.avertissements().size(), "tous les avertissements sont là");
        int dansLeRapport = r.rapport().split("\n- S002, ligne ", -1).length - 1;
        Verif.egal(450, dansLeRapport, "et tous sont dans le rapport");
    }

    // ------------------------------------------------------------------ S003

    public void testS003ComparaisonDUnSecret() {
        refuseSeul(regle("pw == title"), Codes.S003_SECRET_COMPARE, LIGNE_REGLE);
        refuseSeul(regle("title != pw"), Codes.S003_SECRET_COMPARE, LIGNE_REGLE);
        refuseSeul(regle("flag or (owner == me and pw == mail)"), Codes.S003_SECRET_COMPARE, LIGNE_REGLE);
        refuseSeul(regle("not (pw == title)"), Codes.S003_SECRET_COMPARE, LIGNE_REGLE);
    }

    public void testS003DeuxSecretsEntreEux() {
        Resultat r = refuse(regle("pw == pw2").replace(" other: Ref<T>\n", " pw2: Secret<Text<8..64>>\n"),
                Codes.S003_SECRET_COMPARE, LIGNE_REGLE);
        Verif.egal(2, r.erreurs().size(), "les deux côtés sont signalés");
    }

    public void testS003ParAliasCheminExistsEtExtend() {
        // Secret caché derrière un alias.
        refuseSeul("type Cache = Secret<Text<8..64>>\n" + regle("pw3 == title").replace(" other: Ref<T>\n", " pw3: Cache\n"),
                Codes.S003_SECRET_COMPARE, LIGNE_REGLE + 1);
        // Secret atteint par un chemin à travers une référence.
        refuseSeul(regle("other2.pw == title").replace(" other: Ref<T>\n", " other2: Ref<Coffre>\n")
                + "table Coffre {\n id: Id\n pw: Secret<Text<8..64>>\n" + FERME + "}\n",
                Codes.S003_SECRET_COMPARE, LIGNE_REGLE);
        // Secret comme champ d'une condition de exists.
        refuseSeul(regle("exists Coffre(t == this, pw == title)")
                + "table Coffre {\n id: Id\n t: Ref<T>\n pw: Secret<Text<8..64>>\n" + FERME + "}\n",
                Codes.S003_SECRET_COMPARE, LIGNE_REGLE);
        // Secret comme valeur d'une condition de exists.
        refuseSeul(regle("exists Coffre(t == this, nom == pw)")
                + "table Coffre {\n id: Id\n t: Ref<T>\n nom: Text<1..9>\n" + FERME + "}\n",
                Codes.S003_SECRET_COMPARE, LIGNE_REGLE);
        // Règle apportée par un extend.
        refuseSeul(regle("flag or owner == me") + "extend T {\n access write when pw == title\n}\n",
                Codes.S003_SECRET_COMPARE, LIGNE_REGLE + 5);
    }

    public void testS003PersonalRestePermisEtNote() {
        Resultat r = accepte(regle("mail == mail2 and owner == me")
                .replace(" mail: Email\n", " mail: Email personal\n").replace(" other: Ref<T>\n", " mail2: Email\n"));
        Verif.contient(r.rapport(), "`T`.`mail` (personal)", "le champ personnel est listé");
        Verif.contient(r.rapport(), "Utilisé dans une règle : `access read` de `T`, ligne " + LIGNE_REGLE,
                "son usage dans une règle est noté");
    }

    // ------------------------------------------------------------------ S004

    public void testS004TexteSansBorne() {
        refuseSeul(table(" x: Text\n"), Codes.S004_TEXTE_SANS_BORNE, 9);
        refuseSeul(table(" x: Text personal\n"), Codes.S004_TEXTE_SANS_BORNE, 9);
        refuseSeul(table(" x: Secret<Text>\n"), Codes.S004_TEXTE_SANS_BORNE, 9);
    }

    public void testS004ParAlias() {
        refuseSeul(table(" x: Libre\n") + "type Libre = Text\n", Codes.S004_TEXTE_SANS_BORNE, 9);
        refuseSeul("type A = B\ntype B = Text\n" + table(" x: A\n"), Codes.S004_TEXTE_SANS_BORNE, 11);
        refuseSeul(table(" x: Secret<Libre>\n") + "type Libre = Text\n", Codes.S004_TEXTE_SANS_BORNE, 9);
        refuseSeul(table(" x: Cache\n") + "type Cache = Secret<Text>\n", Codes.S004_TEXTE_SANS_BORNE, 9);
        // Un alias sans borne que personne n'utilise ne met aucune donnée en jeu : accepté.
        accepte(table("") + "type Libre = Text\n");
    }

    public void testS004LaBorneEstBienDansLeSql() {
        Resultat r = accepte(table(" x: Court\n y: Int<-3..40>\n z: Text<0..0>\n") + "type Court = Text<2..7>\n");
        Verif.contient(r.schemaSql(), "CONSTRAINT \"ck$2\" CHECK (pg_catalog.char_length(\"x\") BETWEEN 2 AND 7)", "borne du Text");
        Verif.contient(r.schemaSql(), "CONSTRAINT \"ck$3\" CHECK (\"y\" BETWEEN (-3) AND 40)", "borne du Int");
        Verif.contient(r.schemaSql(), "CONSTRAINT \"ck$4\" CHECK (pg_catalog.char_length(\"z\") BETWEEN 0 AND 0)", "borne nulle");
        Verif.vrai(!r.schemaSql().contains("--3") && !r.schemaSql().contains("- -"), "pas de commentaire ouvert par un négatif");
    }

    // ------------------------------------------------------------------ S005

    public void testS005MeSousNegation() {
        refuseSeul(regle("not (owner == me)"), Codes.S005_ME_SOUS_NEGATION, LIGNE_REGLE);
        refuseSeul(regle("owner != me"), Codes.S005_ME_SOUS_NEGATION, LIGNE_REGLE);
        refuseSeul(regle("me != owner"), Codes.S005_ME_SOUS_NEGATION, LIGNE_REGLE);
        refuseSeul(regle("not (flag or owner == me)"), Codes.S005_ME_SOUS_NEGATION, LIGNE_REGLE);
        refuseSeul(regle("not not (owner == me)"), Codes.S005_ME_SOUS_NEGATION, LIGNE_REGLE);
        // Un `me` dans un exists nié : S005 pour `me`, S008 pour l'exists nié (voir TestsGraves).
        Verif.egal(List.of("S008@16", "S005@16"), Outils.codes(Outils.compiler(
                regle("not exists Lien(t == this, u == me)") + LIEN)), "exists nié qui contient me");
    }

    /** Une table de liens entre une ligne de T et un utilisateur : lignes 20 à 27 après regle(). */
    private static final String LIEN = "table Lien {\n id: Id\n t: Ref<T>\n u: Ref<User>\n flag: Bool\n" + FERME + "}\n";

    public void testS005NegationDeguisee() {
        // Comparer le résultat d'une condition à false, c'est la nier.
        refuseSeul(regle("(owner == me) == false"), Codes.S005_ME_SOUS_NEGATION, LIGNE_REGLE);
        refuseSeul(regle("flag == (owner == me)"), Codes.S005_ME_SOUS_NEGATION, LIGNE_REGLE);
        refuseSeul(regle("exists Lien(t == this, flag == (owner == me))") + LIEN, Codes.S005_ME_SOUS_NEGATION, LIGNE_REGLE);
        Verif.egal(List.of("S008@16", "S005@16"), Outils.codes(Outils.compiler(
                regle("(exists Lien(t == this, u == me)) == flag") + LIEN)), "exists comparé à un booléen");
    }

    public void testS005FormesPermises() {
        accepte(regle("owner == me"));
        accepte(regle("me == owner"));
        accepte(regle("flag or (owner == me and not flag)"));
        accepte(regle("exists Lien(t == this, u == me) and not flag") + LIEN);
    }

    public void testS005DansUnExtendEtPourEcrire() {
        refuseSeul(table(" owner: Ref<User>\n") + "extend T {\n access delete when owner != me\n}\n",
                Codes.S005_ME_SOUS_NEGATION, 15);
    }

    // ------------------------------------------------------------------ S006

    private static final String NOTE_ET_PARTAGE = USER
            + "table Note {\n id: Id\n author: Ref<User>\n"
            + " access read when author == me or exists Share(note == this, with == me)\n"   // ligne 10
            + ECRIRE + SUPPRIMER + "}\n"
            + "table Share {\n id: Id\n note: Ref<Note>\n with: Ref<User>\n"
            + " access read when with == me or note.author == me\n"                          // ligne 18
            + ECRIRE + SUPPRIMER + "}\n";

    public void testS006CycleNoteEtPartageDeLaPageDeConception() {
        Resultat r = refuse(NOTE_ET_PARTAGE, Codes.S006_CYCLE_DE_LECTURE, 10);
        Verif.egal(List.of("S006@10", "S006@18"), Outils.codes(r), "les deux règles du cycle sont signalées");
    }

    public void testS006LeCycleParUnExtendEstVuAussi() {
        String source = NOTE_ET_PARTAGE.replace(" or exists Share(note == this, with == me)", "")
                + "extend Note {\n access read when exists Share(note == this, with == me)\n}\n";
        Resultat r = refuse(source, Codes.S006_CYCLE_DE_LECTURE, 18);
        Verif.egal(List.of("S006@18", "S006@23"), Outils.codes(r), "la règle du extend fait partie du cycle");
    }

    public void testS006UneTableQuiSeConsulteEllMeme() {
        refuseSeul(regle("exists T(other == this, owner == me)"), Codes.S006_CYCLE_DE_LECTURE, LIGNE_REGLE);
        refuseSeul(regle("other.owner == me"), Codes.S006_CYCLE_DE_LECTURE, LIGNE_REGLE);
    }

    public void testS006CycleDeTroisTables() {
        String source = USER
                + "table A {\n id: Id\n b: Ref<B>\n access read when b.ok\n" + ECRIRE + SUPPRIMER + "}\n"       // 10
                + "table B {\n id: Id\n ok: Bool\n c: Ref<C>\n access read when c.ok\n" + ECRIRE + SUPPRIMER + "}\n" // 18
                + "table C {\n id: Id\n ok: Bool\n a: Ref<A>\n access read when exists A(id == this)\n" + ECRIRE + SUPPRIMER + "}\n";
        // C consulte A par un exists dont la condition est fausse de type ; on prend une vraie condition :
        source = source.replace("exists A(id == this)", "exists A(b == a_b)").replace(" a: Ref<A>\n", " a_b: Ref<B>\n");
        Resultat r = refuse(source, Codes.S006_CYCLE_DE_LECTURE, 10);
        Verif.egal(List.of("S006@10", "S006@18", "S006@26"), Outils.codes(r), "les trois règles du cycle");
    }

    public void testS006SansCycleCEstAccepte() {
        // Lire Share consulte Note, mais lire Note ne consulte rien : pas de cycle.
        accepte(NOTE_ET_PARTAGE.replace(" or exists Share(note == this, with == me)", ""));
        // Une règle d'écriture peut consulter une table dont la lecture revient ici,
        // tant que la lecture d'ici ne consulte rien (cas de Share dans notes.lg).
        accepte(Outils.notes());
    }

    public void testS006EcritureQuiRevientSurUneLectureAvecSousRequete() {
        // R.write consulte B ; B.read consulte R ; R.read consulte C.
        String source = USER
                + "table R {\n id: Id\n b: Ref<B>\n c: Ref<C>\n access read when c.ok\n"
                + " access write when b.ok\n" + SUPPRIMER + "}\n"                                         // write : ligne 12
                + "table B {\n id: Id\n ok: Bool\n r: Ref<R>\n access read when r.c == r.c2\n" + ECRIRE + SUPPRIMER + "}\n"
                + "table C {\n id: Id\n ok: Bool\n" + FERME + "}\n";
        source = source.replace("r.c == r.c2", "exists R(b == this)");
        refuseSeul(source, Codes.S006_CYCLE_DE_LECTURE, 12);
        // Le même programme, quand la lecture de R ne consulte plus rien, est accepté.
        accepte(source.replace("access read when c.ok", "access read when never"));
    }

    public void testS006GrandGrapheSansRecursion() {
        // Autant de tables que la limite le permet, chacune lisant la suivante, la dernière lisant la première.
        int n = Limites.MAX_TABLES;
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < n; k++) {
            int suivante = (k + 1) % n;
            sb.append("table T").append(k).append(" {\n id: Id\n ok: Bool\n s: Ref<T").append(suivante)
                    .append(">\n access read when s.ok\n").append(ECRIRE).append(SUPPRIMER).append("}\n");
        }
        Resultat r = Outils.compiler(sb.toString());
        Verif.vrai(!r.reussie(), "refusé");
        for (Diagnostic d : r.erreurs()) {
            Verif.vrai(d.code().equals(Codes.S006_CYCLE_DE_LECTURE) || d.code().equals(Codes.TROP_D_ERREURS),
                    "seulement S006 puis l'arrêt, obtenu " + d);
        }
        // La même chaîne sans la dernière arête n'a plus de cycle, mais elle est bien trop longue :
        // refusée par la borne B007, sans débordement de pile.
        String ouverte = sb.toString().replace(" s: Ref<T0>\n access read when s.ok\n", " s: Ref<T0>\n access read when never\n");
        r = Outils.compiler(ouverte);
        Verif.vrai(!r.reussie(), "chaîne de " + n + " lectures refusée");
        for (Diagnostic d : r.erreurs()) {
            Verif.vrai(d.code().equals(Codes.CHAINE_DE_LECTURES_TROP_LONGUE) || d.code().equals(Codes.TROP_D_ERREURS),
                    "seulement B007 puis l'arrêt, obtenu " + d);
        }
    }

    public void testB007ChaineDeLecturesBornee() {
        // T0 lit T1 qui lit T2... : une chaîne de seize tables passe, une chaîne de dix-sept est refusée.
        Verif.vrai(Outils.compiler(chaine(Limites.MAX_CHAINE_DE_LECTURES - 1)).reussie(), "chaîne de " + Limites.MAX_CHAINE_DE_LECTURES + " tables : accepté");
        Resultat r = Outils.compiler(chaine(Limites.MAX_CHAINE_DE_LECTURES));
        Verif.egal(List.of("B007@5"), Outils.codes(r), "une table de plus : la première règle de la chaîne est refusée");
    }

    /** Une chaîne de `longueur + 1` tables : T0 lit T1, qui lit T2... ; la dernière table est fermée. */
    private static String chaine(int longueur) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k <= longueur; k++) {
            String lecture = k < longueur ? "s.ok" : "never";
            sb.append("table T").append(k).append(" {\n id: Id\n ok: Bool\n s: Ref<T").append(Math.min(k + 1, longueur))
                    .append(">\n access read when ").append(lecture).append("\n").append(ECRIRE).append(SUPPRIMER).append("}\n");
        }
        return sb.toString();
    }
}
