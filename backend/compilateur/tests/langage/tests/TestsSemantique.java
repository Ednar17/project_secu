package langage.tests;

import static langage.tests.Outils.FERME;
import static langage.tests.Outils.LIGNE_REGLE;
import static langage.tests.Outils.USER;
import static langage.tests.Outils.accepte;
import static langage.tests.Outils.refuse;
import static langage.tests.Outils.refuseSeul;
import static langage.tests.Outils.regle;
import static langage.tests.Outils.table;

import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;

/** Tests de la table des symboles et du contrôle de types. Chaque refus vérifie le code ET la ligne. */
public final class TestsSemantique {

    public void testProgrammesAcceptes() {
        accepte(table(""));
        accepte(regle("flag"));
        accepte(regle("owner == me"));
        accepte(regle("flag == true and not (n == n2)").replace(" n: Int\n", " n: Int<1..9>\n n2: Int\n")
                .replace("other: Ref<T>\n", ""));
        accepte(regle("other == this"));
        accepte(regle("mail == mail2").replace("other: Ref<T>", "mail2: Email"));
    }

    public void testOrdreDesDeclarationsIndifferent() {
        accepte("table T {\n id: Id\n t: Titre\n u: Ref<User>\n" + FERME + "}\n" + USER
                + "type Titre = Court\ntype Court = Text<1..5>\n");
    }

    public void testT001TypeInconnu() {
        refuseSeul(table(" x: Texte\n"), Codes.TYPE_INCONNU, 9);
        refuseSeul(table(" x: Texte<1..5>\n"), Codes.TYPE_INCONNU, 9);
        refuseSeul(table(" x: Secret<Nope>\n"), Codes.TYPE_INCONNU, 9);
        refuseSeul(USER + "type A = Nope\n" + table("").substring(USER.length()), Codes.TYPE_INCONNU, 7);
        refuseSeul(regle("exists Nope(a == this)"), Codes.TYPE_INCONNU, LIGNE_REGLE);
        refuseSeul("type Court = Int\n" + regle("exists Court(a == this)"), Codes.TYPE_INCONNU, LIGNE_REGLE + 1);
    }

    public void testT002NomsEnDouble() {
        refuseSeul(table("") + "table T {\n id: Id\n" + FERME + "}\n", Codes.NOM_EN_DOUBLE, 13);
        refuseSeul(table("") + "type A = Int\ntype A = Bool\n", Codes.NOM_EN_DOUBLE, 14);
        refuseSeul(table("") + "type T = Int\n", Codes.NOM_EN_DOUBLE, 13);
        refuseSeul("type T = Int\n" + table(""), Codes.NOM_EN_DOUBLE, 8);
    }

    public void testT002CasseEtNomsDuLangage() {
        refuseSeul(table("") + "table t {\n id: Id\n" + FERME + "}\n", Codes.NOM_EN_DOUBLE, 13);
        refuseSeul(table("") + "type USER = Int\n", Codes.NOM_EN_DOUBLE, 13);
        refuseSeul(table("") + "type Secret = Text<1..9>\n", Codes.NOM_EN_DOUBLE, 13);
        refuseSeul(table("") + "type Text = Int\n", Codes.NOM_EN_DOUBLE, 13);
        refuseSeul(table("") + "table Ref {\n id: Id\n" + FERME + "}\n", Codes.NOM_EN_DOUBLE, 13);
        refuseSeul(table("") + "table Id {\n id: Id\n" + FERME + "}\n", Codes.NOM_EN_DOUBLE, 13);
    }

    public void testT003ChampEnDouble() {
        refuseSeul(table(" x: Int\n x: Bool\n"), Codes.CHAMP_EN_DOUBLE, 10);
        refuseSeul(table(" x: Int\n X: Int\n"), Codes.CHAMP_EN_DOUBLE, 10);
        refuseSeul(table(" ID: Int\n"), Codes.CHAMP_EN_DOUBLE, 9);
    }

    public void testT004RegleEnDouble() {
        refuseSeul(table(" access read when never\n"), Codes.REGLE_EN_DOUBLE, 10);
        // Une règle dans la table et une dans un extend : ce n'est pas un doublon, elles s'ajoutent.
        Resultat deuxBlocs = accepte(table(" owner: Ref<User>\n flag: Bool\n")
                + "extend T {\n access read when owner == me\n}\nextend T {\n access read when flag and owner == me\n}\n");
        // Deux fois la même opération dans UN extend : même traitement que dans deux extend.
        Resultat unBloc = accepte(table(" owner: Ref<User>\n flag: Bool\n")
                + "extend T {\n access read when owner == me\n access read when flag and owner == me\n}\n");
        Verif.egal(politiques(deuxBlocs), politiques(unBloc), "un extend ou deux : les mêmes politiques");
        Verif.egal(4 + 3 + 3, politiques(unBloc).size(), "User : 4 ; T : trois lectures, puis trois pour write et delete");
        Verif.contient(unBloc.rapport(), "Règle finale, après addition des 3 règles (élargie par extend) : "
                + "`(owner == me) or (flag and owner == me)`", "le rapport montre la règle finale, never mis à part");
    }

    private static java.util.List<String> politiques(Resultat r) {
        return r.schemaSql().lines().filter(l -> l.startsWith("CREATE POLICY ")).toList();
    }

    public void testT005RefInconnue() {
        refuseSeul(table(" x: Ref<Nope>\n"), Codes.REF_TABLE_INCONNUE, 9);
        refuseSeul(table(" x: Ref<A>\n") + "type A = Int\n", Codes.REF_TABLE_INCONNUE, 9);
        refuseSeul(table("") + "type A = Ref<Nope>\n", Codes.REF_TABLE_INCONNUE, 13);
        refuseSeul(table(" x: Ref<user>\n"), Codes.REF_TABLE_INCONNUE, 9);
    }

    public void testT006ChampInconnu() {
        refuseSeul(regle("nope"), Codes.CHAMP_INCONNU, LIGNE_REGLE);
        refuseSeul(regle("flag or owner.nope == me"), Codes.CHAMP_INCONNU, LIGNE_REGLE);
        refuseSeul(regle("exists User(nope == me)"), Codes.CHAMP_INCONNU, LIGNE_REGLE);
        refuseSeul(regle("exists User(id == nope)"), Codes.CHAMP_INCONNU, LIGNE_REGLE);
        // Le champ d'un exists est cherché dans la table du exists, pas dans la table de la règle.
        refuseSeul(regle("exists User(flag == flag)"), Codes.CHAMP_INCONNU, LIGNE_REGLE);
        refuseSeul(table("") + "extend T {\n access read when nope\n}\n", Codes.CHAMP_INCONNU, 14);
    }

    public void testT007RegleNonBooleenne() {
        refuseSeul(regle("title"), Codes.REGLE_NON_BOOLEENNE, LIGNE_REGLE);
        refuseSeul(regle("n"), Codes.REGLE_NON_BOOLEENNE, LIGNE_REGLE);
        refuseSeul(regle("owner"), Codes.REGLE_NON_BOOLEENNE, LIGNE_REGLE);
        refuseSeul(regle("me"), Codes.REGLE_NON_BOOLEENNE, LIGNE_REGLE);
        refuseSeul(regle("this"), Codes.REGLE_NON_BOOLEENNE, LIGNE_REGLE);
        refuseSeul(regle("pw"), Codes.REGLE_NON_BOOLEENNE, LIGNE_REGLE);
        refuseSeul(regle("not owner"), Codes.REGLE_NON_BOOLEENNE, LIGNE_REGLE);
        refuseSeul(regle("flag or title"), Codes.REGLE_NON_BOOLEENNE, LIGNE_REGLE);
        refuseSeul(regle("flag and (owner)"), Codes.REGLE_NON_BOOLEENNE, LIGNE_REGLE);
        refuseSeul(regle("owner.id"), Codes.REGLE_NON_BOOLEENNE, LIGNE_REGLE);
    }

    public void testT008TypesIncompatibles() {
        refuseSeul(regle("flag == n"), Codes.TYPES_INCOMPATIBLES, LIGNE_REGLE);
        refuseSeul(regle("title == mail"), Codes.TYPES_INCOMPATIBLES, LIGNE_REGLE);
        refuseSeul(regle("n == true"), Codes.TYPES_INCOMPATIBLES, LIGNE_REGLE);
        refuseSeul(regle("owner == flag"), Codes.TYPES_INCOMPATIBLES, LIGNE_REGLE);
        refuseSeul(regle("exists User(id == flag)"), Codes.TYPES_INCOMPATIBLES, LIGNE_REGLE);
        refuseSeul(regle("exists User(id == this)"), Codes.TYPES_INCOMPATIBLES, LIGNE_REGLE);
    }

    public void testT008LesReferencesSontNominales() {
        // Une ligne de T n'est pas un utilisateur : sinon la ligne 7 serait lisible par l'utilisateur 7.
        refuseSeul(regle("id == me"), Codes.TYPES_INCOMPATIBLES, LIGNE_REGLE);
        refuseSeul(regle("this == me"), Codes.TYPES_INCOMPATIBLES, LIGNE_REGLE);
        refuseSeul(regle("owner == other"), Codes.TYPES_INCOMPATIBLES, LIGNE_REGLE);
        refuseSeul(regle("owner == this"), Codes.TYPES_INCOMPATIBLES, LIGNE_REGLE);
        refuseSeul(regle("other == me"), Codes.TYPES_INCOMPATIBLES, LIGNE_REGLE);
        refuseSeul(regle("owner != id"), Codes.TYPES_INCOMPATIBLES, LIGNE_REGLE);
    }

    public void testT009MeSansTableUser() {
        String sansUser = "table T {\n id: Id\n owner: Ref<T>\n access read when owner == me\n"
                + " access write when never\n access delete when never\n}\n";
        refuseSeul(sansUser, Codes.ME_SANS_TABLE_USER, 4);
        // Une table « user » en minuscules n'est pas la table des utilisateurs.
        refuseSeul(sansUser.replace("table T {", "table user {").replace("Ref<T>", "Ref<user>"),
                Codes.ME_SANS_TABLE_USER, 4);
        // Un alias nommé User ne fait pas l'affaire non plus.
        refuseSeul(sansUser + "type User = Int\n", Codes.ME_SANS_TABLE_USER, 4);
    }

    public void testT010BornesInvalides() {
        refuseSeul(table(" x: Text<5..1>\n"), Codes.BORNES_INVALIDES, 9);
        refuseSeul(table(" x: Int<5..1>\n"), Codes.BORNES_INVALIDES, 9);
        refuseSeul(table(" x: Int<5..-5>\n"), Codes.BORNES_INVALIDES, 9);
        refuseSeul(table(" x: Text<-1..5>\n"), Codes.BORNES_INVALIDES, 9);
        refuseSeul(table(" x: Text<-9..-1>\n"), Codes.BORNES_INVALIDES, 9);
        refuseSeul(table(" x: Text<0..1_000_001>\n"), Codes.BORNES_INVALIDES, 9);
        refuseSeul(table(" x: Text<0..999_999_999_999>\n"), Codes.BORNES_INVALIDES, 9);
        refuseSeul(table(" x: Secret<Text<9..1>>\n"), Codes.BORNES_INVALIDES, 9);
        refuseSeul(table("") + "type A = Text<3..2>\n", Codes.BORNES_INVALIDES, 13);
        accepte(table(" a: Text<0..0>\n b: Text<0..1_000_000>\n c: Int<-5..5>\n d: Int<7..7>\n"
                + " e: Int<-999999999999999999..999999999999999999>\n"));
    }

    public void testT011CycleDAlias() {
        refuseSeul(table("") + "type A = A\n", Codes.CYCLE_D_ALIAS, 13);
        refuseSeul(table("") + "type A = Secret<A>\n", Codes.CYCLE_D_ALIAS, 13);
        refuse(table("") + "type A = B\ntype B = A\n", Codes.CYCLE_D_ALIAS, 13);
        refuse(table("") + "type A = B\ntype B = A\n", Codes.CYCLE_D_ALIAS, 14);
        refuse(table("") + "type A = B\ntype B = C\ntype C = A\n", Codes.CYCLE_D_ALIAS, 15);
        // Un champ qui utilise un alias cyclique n'ajoute pas d'erreur, et D (hors du cycle) non plus.
        refuseSeul(table(" x: A\n y: D\n") + "type A = A\ntype D = A\n", Codes.CYCLE_D_ALIAS, 15);
    }

    public void testB003ChaineDAliasTropLongue() {
        StringBuilder ok = new StringBuilder(table(" x: A1\n"));
        for (int k = 1; k < Limites.MAX_CHAINE_ALIAS; k++) {
            ok.append("type A").append(k).append(" = A").append(k + 1).append('\n');
        }
        accepte(ok + "type A" + Limites.MAX_CHAINE_ALIAS + " = Text<1..5>\n");

        // Un alias de plus : seul le premier de la chaîne dépasse la limite.
        refuseSeul(ok + "type A" + Limites.MAX_CHAINE_ALIAS + " = Z\ntype Z = Text<1..5>\n",
                Codes.CHAINE_D_ALIAS_TROP_LONGUE, 14);
    }

    public void testChaineDeDeuxMilleAliasSansDebordement() {
        StringBuilder sb = new StringBuilder();
        for (int k = 1; k < 1990; k++) {
            sb.append("type A").append(k).append(" = A").append(k + 1).append('\n');
        }
        sb.append("type A1990 = Int\n");
        langage.Resultat r = Outils.compiler(sb + table(" x: A1\n"));
        Verif.vrai(!r.reussie(), "refusé");
        for (langage.diagnostic.Diagnostic d : r.erreurs()) {
            Verif.vrai(d.code().equals(Codes.CHAINE_D_ALIAS_TROP_LONGUE) || d.code().equals(Codes.TROP_D_ERREURS),
                    "seulement B003 puis l'arrêt, obtenu " + d);
        }
    }

    public void testT012ExtendDUneTableInconnue() {
        refuseSeul(table("") + "extend Nope {\n access read when never\n}\n", Codes.EXTEND_TABLE_INCONNUE, 13);
        refuseSeul(table("") + "type A = Int\nextend A {\n access read when never\n}\n",
                Codes.EXTEND_TABLE_INCONNUE, 14);
    }

    public void testT013CleId() {
        refuseSeul(USER + "table T {\n x: Int\n" + FERME + "}\n", Codes.CLE_ID, 7);
        refuseSeul(table(" autre: Id\n"), Codes.CLE_ID, 9);
    }

    public void testT014TypeMalEmploye() {
        refuseSeul(table("") + "type A = Id\n", Codes.TYPE_MAL_EMPLOYE, 13);
        refuseSeul(table(" x: Secret<Id>\n"), Codes.TYPE_MAL_EMPLOYE, 9);
        refuseSeul(table(" x: Secret<Int>\n"), Codes.TYPE_MAL_EMPLOYE, 9);
        refuseSeul(table(" x: Secret<Secret<Text<1..5>>>\n"), Codes.TYPE_MAL_EMPLOYE, 9);
        refuseSeul(table(" x: Secret<Ref<User>>\n"), Codes.TYPE_MAL_EMPLOYE, 9);
        refuseSeul(table(" x: Bool<1..2>\n"), Codes.TYPE_MAL_EMPLOYE, 9);
        refuseSeul(table(" x: Email<1..2>\n"), Codes.TYPE_MAL_EMPLOYE, 9);
        refuseSeul(table(" x: A<1..2>\n") + "type A = Text<1..9>\n", Codes.TYPE_MAL_EMPLOYE, 9);
        refuseSeul(table(" x: User\n"), Codes.TYPE_MAL_EMPLOYE, 9);
        refuseSeul(table(" x: Ref\n"), Codes.TYPE_MAL_EMPLOYE, 9);
        refuseSeul(table(" x: Secret\n"), Codes.TYPE_MAL_EMPLOYE, 9);
        refuseSeul(regle("title.x == me"), Codes.TYPE_MAL_EMPLOYE, LIGNE_REGLE);
        refuseSeul(regle("id.flag"), Codes.TYPE_MAL_EMPLOYE, LIGNE_REGLE);
        refuseSeul(regle("pw.x == me"), Codes.TYPE_MAL_EMPLOYE, LIGNE_REGLE);
    }

    public void testT015ConditionConstante() {
        refuseSeul(regle("true"), Codes.CONDITION_CONSTANTE, LIGNE_REGLE);
        refuseSeul(regle("false"), Codes.CONDITION_CONSTANTE, LIGNE_REGLE);
        refuseSeul(regle("not false"), Codes.CONDITION_CONSTANTE, LIGNE_REGLE);
        refuseSeul(regle("flag or true"), Codes.CONDITION_CONSTANTE, LIGNE_REGLE);
        refuseSeul(regle("true == true"), Codes.CONDITION_CONSTANTE, LIGNE_REGLE);
        refuseSeul(regle("true != false"), Codes.CONDITION_CONSTANTE, LIGNE_REGLE);
        refuseSeul(regle("n == n"), Codes.CONDITION_CONSTANTE, LIGNE_REGLE);
        refuseSeul(regle("owner.id == owner.id"), Codes.CONDITION_CONSTANTE, LIGNE_REGLE);
        refuseSeul(regle("this == this"), Codes.CONDITION_CONSTANTE, LIGNE_REGLE);
        refuseSeul(regle("id == this"), Codes.CONDITION_CONSTANTE, LIGNE_REGLE);
        refuseSeul(regle("this != id"), Codes.CONDITION_CONSTANTE, LIGNE_REGLE);
        refuseSeul(regle("(flag or n == n) == flag"), Codes.CONDITION_CONSTANTE, LIGNE_REGLE);
    }

    public void testT016NomsQuePostgresqlRefuserait() {
        for (String nom : new String[] {"ctid", "xmin", "xmax", "cmin", "cmax", "tableoid", "CTID", "Xmin"}) {
            refuseSeul(table(" " + nom + ": Int\n"), Codes.NOM_REFUSE_PAR_POSTGRESQL, 9);
        }
        accepte(table(" xmin_: Int\n ctid2: Int\n oid: Int\n"));
    }

    public void testExtendAvantSaTable() {
        accepte(USER + "extend T {\n access read when never\n}\ntable T {\n id: Id\n" + FERME + "}\n");
    }

    public void testFichierSansTable() {
        refuseSeul("", Codes.SYNTAXE, 1);
        refuseSeul("// rien\n\n", Codes.SYNTAXE, 1);
        refuseSeul("type A = Int\n", Codes.SYNTAXE, 1);
    }

    public void testPlusieursErreursRapporteesEnsemble() {
        langage.Resultat r = Outils.compiler(table(" a: Nope\n b: Ref<Rien>\n c: Text<9..1>\n c: Int\n"));
        Verif.egal("[T001@9, T005@10, T010@11, T003@12]", Outils.codes(r).toString(), "quatre erreurs, dans l'ordre");
    }
}
