package langage.tests;

import static langage.tests.Outils.FERME;
import static langage.tests.Outils.USER;
import static langage.tests.Outils.accepte;
import static langage.tests.Outils.refuseSeul;
import static langage.tests.Outils.table;

import java.nio.charset.StandardCharsets;
import java.util.List;

import langage.Compilateur;
import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;
import langage.generation.GenerateurRapport;

/** Nombres, positions, mots réservés, bornes dites une fois, rapport. */
public final class TestsMineures {

    // ------------------------------------------------------------------ nombres

    public void testLaBorneDesEntiersNeDependPasDesSoulignes() {
        // Dix-huit chiffres : accepté, avec ou sans soulignés.
        String avec = accepte(table(" x: Int<0..999_999_999_999_999_999>\n")).schemaSql();
        String sans = accepte(table(" x: Int<0..999999999999999999>\n")).schemaSql();
        Verif.egal(sans, avec, "le même nombre donne le même schéma");
        Verif.contient(avec, "CHECK (\"x\" BETWEEN 0 AND 999999999999999999)", "le nombre est réécrit depuis sa valeur");
        accepte(table(" x: Int<-999_999_999_999_999_999..9_9_9>\n"));
        // Dix-neuf chiffres : refusé, avec ou sans soulignés.
        refuseSeul(table(" x: Int<0..1_000_000_000_000_000_000>\n"), Codes.ENTIER_INVALIDE, 9);
        refuseSeul(table(" x: Int<0..1000000000000000000>\n"), Codes.ENTIER_INVALIDE, 9);
        // Des zéros devant comptent comme des chiffres (on ne les retire pas en silence).
        refuseSeul(table(" x: Int<0..0000000000000000001>\n"), Codes.ENTIER_INVALIDE, 9);
        // Une suite interminable de soulignés reste bornée.
        refuseSeul(table(" x: Int<0..1" + "_".repeat(40) + "0>\n"), Codes.ENTIER_INVALIDE, 9);
    }

    // ------------------------------------------------------------------ position des erreurs de syntaxe

    private static Diagnostic seule(String source) {
        Resultat r = Outils.compiler(source);
        Verif.egal(1, r.erreurs().size(), "une seule erreur attendue, obtenu " + r.erreurs());
        return r.erreurs().get(0);
    }

    private static void position(String source, int ligne, int colonne) {
        Diagnostic d = seule(source);
        Verif.egal("P001@" + ligne + ":" + colonne, d.code() + "@" + d.position().ligne() + ":" + d.position().colonne(),
                "position de l'erreur pour :\n" + source);
    }

    public void testUnMotManquantEnFinDeLigneEstSignaleSurCetteLigne() {
        position("table T {\n id: Id\n access read when\n access write when never\n}\n", 3, 18);
        position("table T {\n id:\n access read when never\n}\n", 2, 5);
        position("table T {\n id: Id\n access read\n access write when never\n}\n", 3, 13);
        position("table T {\n id: Id\n access read when a ==\n}\n", 3, 23);
        position("table T {\n id: Id\n access read when (a or b\n}\n", 3, 26);
        position("table T {\n x: Text<1..\n}\n", 2, 13);
        position("type A =\ntable T {\n id: Id\n}\n", 1, 9);
        position("table T\n\n\n{\n id: Id\n}\n".replace("{\n id", "id"), 1, 8);
        // Des lignes vides et des commentaires entre les deux : toujours la fin du dernier jeton lu.
        position("table T {\n id: Id\n access read when // quoi ?\n\n\n access write when never\n}\n", 3, 18);
        // L'accolade oubliée en fin de fichier : signalée à la fin du dernier jeton, pas sur une ligne qui n'existe pas.
        position("table T {\n id: Id\n access read when never\n\n\n", 3, 24);
    }

    public void testUneDeclarationDansUnBlocEstSignaleeSurSonMotCle() {
        // `table`, `type` ou `extend` dans un bloc : accolade oubliée, table dans une table, ou mot réservé
        // pris pour un nom de champ. On ne peut pas trancher : l'erreur est sur ce mot, et le message dit les deux.
        String[] sources = {
            "table T {\n id: Id\n\ntable U {\n id: Id\n}\n",
            "table T {\n id: Id\n\n  table U {\n   id: Id\n  }\n access read when never\n}\n",
            "table T {\n id: Id\n\n   type: Bool\n access read when never\n}\n",
            "table T {\n id: Id\n\n extend: Bool\n}\n",
        };
        int[] colonnes = {1, 3, 4, 2};
        for (int k = 0; k < sources.length; k++) {
            Resultat r = Outils.compiler(sources[k]);
            Verif.vrai(!r.reussie(), "refusé");
            Diagnostic d = r.erreurs().get(0);
            Verif.egal("P001@4:" + colonnes[k], d.code() + "@" + d.position().ligne() + ":" + d.position().colonne(),
                    "première erreur, sur le mot-clé, pour :\n" + sources[k]);
            Verif.contient(d.message(), "Il manque `}` pour fermer `T` (ouvert ligne 1)", "le message dit l'accolade");
            Verif.contient(d.message(), "est un mot réservé", "et le mot réservé");
        }
    }

    public void testUnJetonFautifResteSignaleSurLuiMeme() {
        // Quand le jeton fautif est sur la même ligne, ou qu'il est lui-même la faute, c'est lui qu'on montre.
        position("table T {\n id: Id\n access read never\n}\n", 3, 14);
        position("table T {\n id Id\n}\n", 2, 5);
        position("table T {\n id: Id\n me: Bool\n}\n", 3, 2);
        position("table T {\n id: Id\n ;\n}\n".replace(";", ")"), 3, 2);
        position("table T {\n id: Id\n}\n)\n", 4, 1);
    }

    // ------------------------------------------------------------------ mots réservés pour plus tard

    public void testGuardianEstReserveCommeGuard() {
        for (String mot : new String[] {"guardian", "guard"}) {
            Resultat r = Outils.compiler("table T {\n id: Id\n}\n" + mot + " {\n}\n");
            Verif.egal(List.of("X001@4"), Outils.codes(r), mot + " en tête de déclaration");
            r = Outils.compiler("table T {\n id: Id\n " + mot + ": Bool\n access read when never\n}\n");
            Verif.vrai(Outils.codes(r).contains("X001@3"), mot + " comme nom de champ : " + Outils.codes(r));
            r = Outils.compiler("table " + mot + " {\n id: Id\n}\n");
            Verif.vrai(Outils.codes(r).contains("X001@1"), mot + " comme nom de table : " + Outils.codes(r));
        }
    }

    // ------------------------------------------------------------------ une cause, une erreur

    public void testUneBorneDepasseeEstDiteUneFois() {
        // Mille champs : une erreur B002, pas huit cents.
        StringBuilder sb = new StringBuilder(USER + "table T {\n id: Id\n");
        for (int k = 0; k < 1000; k++) {
            sb.append(" c").append(k).append(": Int\n");
        }
        Resultat r = Outils.compiler(sb + FERME + "}\n");
        Verif.egal(List.of("B002@" + (8 + Limites.MAX_CHAMPS_PAR_TABLE)), Outils.codes(r), "mille champs : une seule erreur");

        // 1 601 règles dans un bloc : une erreur B002.
        sb = new StringBuilder(table(" owner: Ref<User>\n") + "extend T {\n");
        for (int k = 0; k < 1601; k++) {
            sb.append(" access read when owner == me\n");
        }
        r = Outils.compiler(sb + "}\n");
        Verif.egal(List.of("B002@" + (14 + Limites.MAX_REGLES_PAR_TABLE + 1)), Outils.codes(r), "1 601 règles : une seule erreur");

        // Deux blocs fautifs : une erreur chacun.
        r = Outils.compiler(sb + "}\n" + sb.substring(sb.indexOf("extend T {")) + "}\n");
        Verif.egal(2, r.erreurs().size(), "une erreur par bloc fautif : " + Outils.codes(r));
    }

    // ------------------------------------------------------------------ rapport

    public void testLEmpreinteEstCelleDesOctetsDuFichier() {
        byte[] source = Outils.notes().getBytes(StandardCharsets.UTF_8);
        byte[] avecMarque = new byte[source.length + 3];
        avecMarque[0] = (byte) 0xEF;
        avecMarque[1] = (byte) 0xBB;
        avecMarque[2] = (byte) 0xBF;
        System.arraycopy(source, 0, avecMarque, 3, source.length);
        Resultat sans = Compilateur.compilerOctets("notes.lg", source);
        Resultat avec = Compilateur.compilerOctets("notes.lg", avecMarque);
        String debut = "- Empreinte SHA-256 du fichier source (ses octets, tels quels) : `";
        Verif.contient(sans.rapport(), debut + GenerateurRapport.sha256(source) + "`", "sans marque d'ordre d'octets");
        Verif.contient(avec.rapport(), debut + GenerateurRapport.sha256(avecMarque) + "`", "avec : l'empreinte du fichier tel qu'il est");
        Verif.vrai(!GenerateurRapport.sha256(source).equals(GenerateurRapport.sha256(avecMarque)), "les deux empreintes diffèrent");
        Verif.egal(sans.schemaSql(), avec.schemaSql(), "le schéma, lui, est le même");
        // Valeur connue : SHA-256 de « abc ».
        Verif.egal("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                GenerateurRapport.sha256("abc".getBytes(StandardCharsets.UTF_8)), "l'empreinte est bien un SHA-256");
        // Fins de ligne CRLF : les octets diffèrent, l'empreinte aussi.
        byte[] crlf = Outils.notes().replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);
        Verif.contient(Compilateur.compilerOctets("notes.lg", crlf).rapport(), debut + GenerateurRapport.sha256(crlf) + "`", "CRLF");
    }

    public void testLesNomsLongsNeSontPasCoupesDansLeRapport() {
        String t = "T".repeat(63);
        String c1 = "c".repeat(62) + "1";
        String c2 = "c".repeat(62) + "2";
        Resultat r = accepte(USER + "table " + t + " {\n id: Id\n owner: Ref<User>\n " + c1 + ": Email personal\n " + c2
                + ": Email personal\n access read when owner == me and " + c1 + " == " + c2 + "\n access write when never\n"
                + " access delete when never\n}\n");
        Verif.contient(r.rapport(), "- `" + t + "`.`" + c1 + "` (personal)", "le premier champ, en entier");
        Verif.contient(r.rapport(), "- `" + t + "`.`" + c2 + "` (personal)", "le second champ, en entier");
        Verif.contient(r.rapport(), "le champ `" + c1 + "` de cette ligne est égal au champ `" + c2 + "` de cette ligne",
                "les noms de la règle aussi");
        Verif.vrai(!r.rapport().contains("c...") && !r.rapport().contains("T..."), "aucun nom coupé");
    }

    public void testLeRapportDitDeQuelleTableEstChaqueChampDUnExists() {
        Resultat r = accepte(USER + "table Doc {\n id: Id\n owner: Ref<User>\n access read when owner == me\n"
                + " access write when owner == me and exists Droit(owner == owner, doc == this)\n access delete when never\n}\n"
                + "table Droit {\n id: Id\n owner: Ref<User>\n doc: Ref<Doc>\n access read when owner == me\n"
                + " access write when never\n access delete when never\n}\n");
        Verif.contient(r.rapport(), "il existe une ligne de `Droit` où le champ `owner` de `Droit` est égal au champ `owner` "
                + "de cette ligne et où le champ `doc` de `Droit` est égal à cette ligne", "chaque champ dit sa table");
    }

    public void testLeRapportDitCeQuUneReferenceEmpeche() {
        Resultat r = accepte(Outils.notes());
        Verif.contient(r.rapport(), "Supprimer une ligne encore référencée échoue (`ON DELETE RESTRICT`)", "la règle générale");
        Verif.contient(r.rapport(), "- `Share`.`with` vers `User` : révèle l'existence d'une ligne de `User` ; tant qu'une ligne "
                + "de `Share` la désigne, cette ligne de `User` ne peut pas être supprimée.", "et sa conséquence, référence par référence");
        Verif.egal(4, Outils.compter(r.rapport(), "ne peut pas être supprimée."), "une ligne par référence de notes.lg");
        Verif.egal(4, Outils.compter(r.schemaSql(), " ON DELETE RESTRICT;"), "autant que de clés étrangères");
    }
}
