package langage.tests;

import java.util.List;

import langage.Limites;
import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;
import langage.diagnostic.Journal;
import langage.syntaxe.Afficheur;
import langage.syntaxe.AnalyseurSyntaxique;
import langage.syntaxe.Arbre.DeclExtension;
import langage.syntaxe.Arbre.DeclTable;
import langage.syntaxe.Arbre.DeclType;
import langage.syntaxe.Arbre.Programme;

/** Tests de l'analyse syntaxique seule (sans contrôle de noms ni de types). */
public final class TestsSyntaxe {

    private Journal journal;

    private Programme analyser(String texte) {
        journal = new Journal();
        return new AnalyseurSyntaxique("t.lg", texte, journal).analyser();
    }

    /** Vérifie qu'il y a exactement une erreur, avec ce code et cette ligne. */
    private void uneErreur(String texte, String code, int ligne) {
        analyser(texte);
        List<Diagnostic> d = journal.tries();
        Verif.egal(1, d.size(), "nombre d'erreurs pour : " + texte + " -> " + d);
        Verif.egal(code, d.get(0).code(), "code pour : " + texte);
        Verif.egal(ligne, d.get(0).position().ligne(), "ligne pour : " + texte);
    }

    /** La condition de la première règle de la première table, réécrite. */
    private String regle(String condition) {
        Programme p = analyser("table T {\n access read when " + condition + "\n}");
        Verif.egal(List.of(), journal.tries(), "aucune erreur attendue pour : " + condition);
        DeclTable t = (DeclTable) p.declarations().get(0);
        return Afficheur.source(t.regles().get(0).condition());
    }

    public void testLaFormeCanoniqueNeContientQueDuTexteSimpleEtSeRelit() {
        // Le rapport recopie cette forme : elle ne doit contenir que des lettres, chiffres et symboles fixes,
        // et la relire doit redonner exactement le même texte (sinon le rapport décrirait une autre règle).
        String[] conditions = {"never", "always", "a", "not a", "a == b", "a != b.c.d", "me == a", "this == a",
            "a and b or c and not d", "(a or b) and (c or d)", "not (a and b)", "not not a", "(a == b) == true",
            "false != (a or b)", "exists T(a == me, b == this)", "not exists T(a == b.c) and x", "exists T(a == true) == false",
            "((((a))))", "a or (b or c)", "a and (b and c)", "(a == b) != (c == d)", "exists A(x == y) or exists B(z == me)",
            "A_9.b_ == _c"};
        for (String condition : conditions) {
            String canonique = regle(condition);
            Verif.vrai(canonique.matches("[A-Za-z0-9_ .,()=!]+"), "caractère inattendu dans : " + canonique);
            Verif.egal(canonique, regle(canonique), "la forme canonique se relit à l'identique : " + condition);
        }
    }

    public void testProgrammeComplet() {
        Programme p = analyser("type Title = Text<1..200>\n"
                + "table Note {\n  id: Id\n  title: Title personal\n  owner: Ref<User>\n  pw: Secret<Text<8..64>>\n"
                + "  access read when never\n}\n"
                + "extend Note {\n  access read when always\n}\n");
        Verif.egal(List.of(), journal.tries(), "aucune erreur");
        Verif.egal(3, p.declarations().size(), "trois déclarations");
        DeclType type = (DeclType) p.declarations().get(0);
        Verif.egal("Text<1..200>", Afficheur.type(type.type()), "alias");
        DeclTable table = (DeclTable) p.declarations().get(1);
        Verif.egal(4, table.champs().size(), "quatre champs");
        Verif.vrai(table.champs().get(1).personnel(), "title est personnel");
        Verif.vrai(!table.champs().get(0).personnel(), "id n'est pas personnel");
        Verif.egal("Secret<Text<8..64>>", Afficheur.type(table.champs().get(3).type()), "type imbriqué");
        Verif.egal(1, table.regles().size(), "une règle");
        Verif.egal("2:7", table.pos().ligne() + ":" + table.pos().colonne(), "position du nom de la table");
        Verif.egal("4:3", table.champs().get(1).pos().ligne() + ":" + table.champs().get(1).pos().colonne(),
                "position du champ");
        Verif.egal(7, table.regles().get(0).pos().ligne(), "ligne de la règle");
        Verif.vrai(p.declarations().get(2) instanceof DeclExtension, "extend");
    }

    public void testPrioritesDesOperateurs() {
        Verif.egal("a or b and not c == d", regle("a or b and not c == d"), "or < and < not < ==");
        Verif.egal("(a or b) and c", regle("(a or b) and c"), "parenthèses gardées quand elles comptent");
        Verif.egal("a or b and c", regle("a or (b and c)"), "parenthèses inutiles retirées");
        Verif.egal("not (a or b)", regle("not (a or b)"), "not sur une parenthèse");
        Verif.egal("not not a", regle("not not a"), "double not");
        Verif.egal("a or b or c", regle("a or b or c"), "or à plusieurs opérandes");
        Verif.egal("a.b.c == me", regle("a.b.c == me"), "chemin");
        Verif.egal("a != this", regle("a != this"), "différent");
        Verif.egal("(a or b) == true", regle("(a or b) == true"), "opérande entre parenthèses");
    }

    public void testExists() {
        Verif.egal("exists Share(note == this, with == me)", regle("exists Share(note == this, with == me)"), "exists");
        Verif.egal("a or exists T(x == b.c)", regle("a or exists T(x == b.c)"), "exists dans un or");
    }

    public void testBornesNegatives() {
        Programme p = analyser("type T = Int<-5..5>");
        Verif.egal(List.of(), journal.tries(), "aucune erreur");
        Verif.egal("Int<-5..5>", Afficheur.type(((DeclType) p.declarations().get(0)).type()), "borne négative");
    }

    public void testErreursSimples() {
        uneErreur("table {\n}", Codes.SYNTAXE, 1);
        uneErreur("table T\n id: Id }", Codes.SYNTAXE, 1);
        uneErreur("table T {\n id Id\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n id: \n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n access read never\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n access update when never\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n access read when a ==\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n access read when a = b\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n access read when a == b == c\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n access read when (a\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n access read when exists U()\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n access read when exists U(a != b)\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n access read when 3 == 3\n}", Codes.SYNTAXE, 2);
        uneErreur("type T = Text<1..>", Codes.SYNTAXE, 1);
        uneErreur("type T = Text<1,2>", Codes.SYNTAXE, 1);
        uneErreur("type T Text", Codes.SYNTAXE, 1);
        uneErreur("id: Id", Codes.SYNTAXE, 1);
        uneErreur("table T {\n id: Id", Codes.SYNTAXE, 2);
        uneErreur("table T {\n id: Id\n\ntable U {\n}", Codes.SYNTAXE, 4);
        uneErreur("extend T {\n x: Int\n}", Codes.SYNTAXE, 2);
    }

    public void testNeverEtAlwaysSeulementSeuls() {
        uneErreur("table T {\n access read when a or always\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n access read when not never\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n access read when always or a\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n access read when (always)\n}", Codes.SYNTAXE, 2);
    }

    public void testMotsReservesRefusesCommeNoms() {
        uneErreur("table delete {\n}", Codes.SYNTAXE, 1);
        uneErreur("table T {\n me: Id\n}", Codes.SYNTAXE, 2);
        uneErreur("table T {\n id: Id\n access read when always == id\n}", Codes.SYNTAXE, 3);
        uneErreur("type this = Int", Codes.SYNTAXE, 1);
        uneErreur("table T {\n x: Ref<when>\n}", Codes.SYNTAXE, 2);
    }

    public void testPasEncorePrisEnCharge() {
        for (String mot : new String[] {"page", "use", "guard", "unsafe", "limits"}) {
            uneErreur("table T {\n id: Id\n}\n" + mot + " GET /notes logged -> List<Note> {\n  return Note.all()\n}\n"
                    + "table U {\n id: Id\n}", Codes.PAS_ENCORE_PRIS_EN_CHARGE, 4);
            uneErreur("table T {\n id: Id\n " + mot + " { a: 200 }\n access read when never\n}",
                    Codes.PAS_ENCORE_PRIS_EN_CHARGE, 3);
            uneErreur("table T {\n access read when " + mot + "\n}", Codes.PAS_ENCORE_PRIS_EN_CHARGE, 2);
            uneErreur("table " + mot + " {\n}", Codes.PAS_ENCORE_PRIS_EN_CHARGE, 1);
        }
    }

    public void testLaSuiteEstAnalyseeApresUneConstructionRefusee() {
        Programme p = analyser("use GET /a { x }\ntable U {\n id: Id\n}\npage /b { y }\ntable V {\n}");
        Verif.egal(2, journal.tries().size(), "deux erreurs X001");
        Verif.egal(2, p.declarations().size(), "les deux tables sont quand même analysées");
    }

    public void testErreurLexicaleRapporteeAvecSonCode() {
        uneErreur("table T {\n id: Id ;\n}", Codes.CARACTERE_INATTENDU, 2);
        uneErreur("table T {\n id: \"Id\"\n}", Codes.CARACTERE_INATTENDU, 2);
        uneErreur("type T = Text<1..12abc>", Codes.ENTIER_INVALIDE, 1);
        uneErreur("table " + "a".repeat(64) + " {\n}", Codes.IDENTIFIANT_TROP_LONG, 1);
    }

    public void testPlusieursErreursDansPlusieursTables() {
        analyser("table A {\n id Id\n x: Int\n access read when\n}\ntable B {\n y: \n}\ntype = Int\ntable C {\n}");
        Verif.egal("[2, 4, 7, 9]", journal.tries().stream().map(d -> d.position().ligne()).toList().toString(),
                "une erreur par faute, reprise à chaque fois");
    }

    public void testProfondeurDesParentheses() {
        String ok = "(".repeat(Limites.PROFONDEUR_MAX) + "a" + ")".repeat(Limites.PROFONDEUR_MAX);
        regle(ok);
        uneErreur("table T {\n access read when (" + ok + ")\n}", Codes.IMBRICATION_TROP_PROFONDE, 2);
    }

    public void testProfondeurDesNot() {
        regle("not ".repeat(Limites.PROFONDEUR_MAX) + "a");
        uneErreur("table T {\n access read when " + "not ".repeat(Limites.PROFONDEUR_MAX + 1) + "a\n}",
                Codes.IMBRICATION_TROP_PROFONDE, 2);
        uneErreur("table T {\n access read when " + "not ".repeat(200_000) + "a\n}",
                Codes.IMBRICATION_TROP_PROFONDE, 2);
    }

    public void testProfondeurDesTypes() {
        String ok = "Secret<".repeat(Limites.PROFONDEUR_MAX - 1) + "Text" + ">".repeat(Limites.PROFONDEUR_MAX - 1);
        analyser("type T = " + ok);
        Verif.egal(List.of(), journal.tries(), "imbrication de types à la limite");
        uneErreur("type T = Secret<" + ok + ">", Codes.IMBRICATION_TROP_PROFONDE, 1);
        uneErreur("type T = " + "Secret<".repeat(100_000) + "Text", Codes.IMBRICATION_TROP_PROFONDE, 1);
    }

    public void testProfondeurDesExists() {
        String condition = "a";
        for (int k = 0; k < Limites.PROFONDEUR_MAX + 1; k++) {
            condition = "exists T(x == " + condition + ")";
        }
        uneErreur("table T {\n access read when " + condition + "\n}", Codes.IMBRICATION_TROP_PROFONDE, 2);
    }

    public void testLonguesChainesBornees() {
        // Les chaînes « a or a or a » ne s'imbriquent pas (un seul nœud), mais leur longueur est bornée.
        regle("a" + " or a".repeat(Limites.MAX_OPERANDES - 1));
        uneErreur("table T {\n access read when a" + " or a".repeat(Limites.MAX_OPERANDES) + "\n}",
                Codes.TROP_D_ELEMENTS, 2);
        uneErreur("table T {\n access read when a" + " and a".repeat(150_000) + "\n}", Codes.TROP_D_ELEMENTS, 2);
        uneErreur("table T {\n access read when a" + " or a".repeat(200_000) + "\n}", Codes.TROP_D_ELEMENTS, 2);
        uneErreur("table T {\n access read when a" + ".a".repeat(Limites.MAX_SEGMENTS_CHEMIN) + "\n}",
                Codes.TROP_D_ELEMENTS, 2);
        uneErreur("table T {\n access read when exists U(a == b" + ", a == b".repeat(Limites.MAX_OPERANDES) + ")\n}",
                Codes.TROP_D_ELEMENTS, 2);
    }

    public void testTropDeChampsEtDeDeclarations() {
        StringBuilder champs = new StringBuilder("table T {\n");
        for (int k = 0; k <= Limites.MAX_CHAMPS_PAR_TABLE; k++) {
            champs.append(" c").append(k).append(": Int\n");
        }
        uneErreur(champs + "}", Codes.TROP_D_ELEMENTS, Limites.MAX_CHAMPS_PAR_TABLE + 2);

        uneErreur("type T = Int\n".repeat(Limites.MAX_DECLARATIONS + 1), Codes.TROP_D_ELEMENTS,
                Limites.MAX_DECLARATIONS + 1);
    }

    public void testArretApresCentErreurs() {
        analyser("type =\n".repeat(50_000));
        List<Diagnostic> d = journal.tries();
        Verif.egal(Limites.MAX_ERREURS + 1, d.size(), "100 erreurs puis l'erreur d'arrêt");
        Verif.egal(Codes.TROP_D_ERREURS, d.get(d.size() - 1).code(), "la dernière dit qu'on s'arrête");
        Verif.vrai(journal.plein(), "journal plein");
    }

    public void testFichierVide() {
        Programme p = analyser("  \n// rien\n");
        Verif.egal(List.of(), journal.tries(), "aucune erreur de syntaxe");
        Verif.egal(0, p.declarations().size(), "aucune déclaration");
    }
}
