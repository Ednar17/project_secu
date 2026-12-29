package langage.tests;

import static langage.tests.Outils.LIGNE_REGLE;
import static langage.tests.Outils.USER;
import static langage.tests.Outils.accepte;
import static langage.tests.Outils.refuse;
import static langage.tests.Outils.refuseSeul;
import static langage.tests.Outils.regle;

import java.util.List;

import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.diagnostic.Diagnostic;
import langage.diagnostic.Journal;
import langage.generation.GenerateurSql;
import langage.generation.GenerateurWasm;
import langage.generation.Tampon;
import langage.semantique.Modele;
import langage.semantique.Resolveur;
import langage.syntaxe.AnalyseurSyntaxique;

public final class TestsCampagne {

    private static final String FERMEES = " access write when never\n access delete when never\n}\n";

    private static List<String> codes(Resultat r) {
        List<String> l = new java.util.ArrayList<>(Outils.codes(r));
        r.avertissements().forEach(d -> l.add(d.code().toLowerCase(java.util.Locale.ROOT) + "@" + d.position().ligne()));
        return l;
    }

    // ------------------------------------------------------------------ S005

    /** `me` nié sous un `and`, ou à gauche du `==` nié : S005 comme partout ailleurs. */
    public void testS005SousUnEtEtDesDeuxCotes() {
        for (String c : new String[] {"flag and not (owner == me)", "not (owner == me) and flag", "not (flag and owner == me)",
            "flag or not (flag == true and owner == me)", "not (me == owner)", "not (owner == me)", "flag and (flag == true and me != owner)",
            "not (flag or exists T(other == this, owner == me))"}) {
            Resultat r = refuseMoi(c);
            Verif.vrai(Outils.codes(r).contains("S005@" + LIGNE_REGLE), c + " : " + Outils.codes(r));
        }
        accepte(regle("flag and (flag == true and me == owner)"));
    }

    private static Resultat refuseMoi(String condition) {
        Resultat r = Outils.compiler(regle(condition));
        Verif.vrai(!r.reussie() && r.schemaSql() == null, condition + " : refusé, aucune sortie");
        return r;
    }

    // ------------------------------------------------------------------ S006

    private static String table(String nom, String champs, String lire, String ecrire) {
        return "table " + nom + " {\n id: Id\n" + champs + " access read when " + lire + "\n access write when " + ecrire
                + "\n access delete when never\n}\n";
    }

    /**
     * Le second cas de S006 : une écriture de R consulte une table dont la lecture revient lire R, elle-même à
     * sous-requête. Par R elle-même, puis de proche en proche ; et le message du cycle à deux tables et à une.
     */
    public void testS006LEcritureQuiRevientParSaPropreTableOuDeProcheEnProche() {
        String d = table("D", " ok: Bool\n", "ok", "never");
        String soi = USER + d + table("R", " d: Ref<D>\n owner: Ref<User>\n", "d.ok", "exists R(d == d, owner == me)");
        refuseSeul(soi, Codes.S006_CYCLE_DE_LECTURE, 19);
        accepte(soi.replace("access read when d.ok", "access read when owner == me"));
        String loin = USER + d + table("R", " d: Ref<D>\n b: Ref<B>\n ok: Bool\n owner: Ref<User>\n",
                "ok and exists D(id == d, ok == true)", "owner == me and b.ok")
                + table("B", " c: Ref<C>\n ok: Bool\n", "c.ok", "never")
                + table("C", " r: Ref<R>\n ok: Bool\n", "r.ok", "never");
        refuseSeul(loin, Codes.S006_CYCLE_DE_LECTURE, 21);
        accepte(loin.replace(" access read when r.ok\n", " access read when ok\n"));

        Resultat seul = refuse(USER + table("A", " a: Ref<A>\n ok: Bool\n", "a.ok", "never"), Codes.S006_CYCLE_DE_LECTURE, 11);
        Verif.contient(seul.erreurs().get(0).message(), "`access read` de `A` consulte sa propre table", "une seule table");
        Resultat deux = refuse(USER + table("A", " b: Ref<B>\n ok: Bool\n", "b.ok", "never")
                + table("B", " a: Ref<A>\n ok: Bool\n", "a.ok", "never"), Codes.S006_CYCLE_DE_LECTURE, 11);
        Verif.contient(deux.erreurs().get(0).message(), "`access read` de `A` consulte la table `B`, dont la lecture revient",
                "deux tables");
    }

    // ------------------------------------------------------------------ S009, S010, S011, S012

    private static String utilisateurs(String champs, String lire) {
        return "table User {\n id: Id\n" + champs + " access read when " + lire + "\n" + FERMEES;
    }

    /** Un champ d'autorité dont le type est déjà faux : une erreur, pas deux. */
    public void testS009NeRedisPasUnTypeFaux() {
        Resultat r = Outils.compiler(utilisateurs(" chef: Boole\n", "id == me") + "table T {\n id: Id\n access read when "
                + CHEF + "\n" + FERMEES);
        Verif.egal(1, r.erreurs().size(), "une seule erreur, celle du type : " + r.erreurs());
        Verif.vrai(!r.erreurs().get(0).code().equals("S009"), "et ce n'est pas S009 : " + r.erreurs());
    }

    /** Deux champs personnels secrets : le message nomme le premier ; un champ personnel lisible passe devant. */
    public void testS010NommeLeChampPersonnelQuiCompte() {
        String deux = " pin: Secret<Text<8..64>> personal\n mot: Secret<Text<8..64>> personal\n";
        Verif.contient(refuseSeul(utilisateurs(deux, "always"), Codes.S010_PERSONNEL_OUVERT, 5).erreurs().get(0).message(),
                "(`pin`)", "le premier des deux secrets");
        Verif.contient(refuseSeul(utilisateurs(deux + " mail: Email personal\n", "always"), Codes.S010_PERSONNEL_OUVERT, 6)
                .erreurs().get(0).message(), "(`mail`)", "le champ que le rôle peut lire");
    }

    /** Une table personnelle, sa règle de lecture et celle d'un `extend` ; User porte deux champs d'autorité. */
    private static String fiche(String operation, String ici, String la) {
        String regles = "";
        for (String o : new String[] {"read", "write", "delete"}) {
            regles += " access " + o + " when " + (o.equals(operation) ? ici : "never") + "\n";
        }
        return utilisateurs(" chef: Bool\n banni: Bool\n", "id == me") + "table Fiche {\n id: Id\n mail: Email personal\n"
                + " vieux: Bool\n" + regles + "}\nextend Fiche {\n access " + operation + " when " + la + "\n}\n";
    }

    private static final String CHEF = "exists User(id == me, chef == true)";
    private static final String PAS_BANNI = "exists User(id == me, banni == false)";

    /** Règles d'une table personnelle réunies avec celles d'un `extend` : chaque cas, dit une fois. */
    public void testS011LesReglesReuniesDUneTablePersonnelle() {
        // Lignes : la règle de lecture de Fiche est ligne 13, celle du extend ligne 18.
        // Coupée en deux sur une donnée de la ligne : tout connecté lit (S010) ; tout connecté écrit (averti, S011 seul).
        Verif.egal(List.of("S010@18"), codes(Outils.compiler(fiche("read", PAS_BANNI + " and vieux", PAS_BANNI
                + " and not vieux"))), "lecture coupée, tout connecté");
        Verif.egal(List.of("s011@18"), codes(Outils.compiler(fiche("write", PAS_BANNI + " and vieux", PAS_BANNI
                + " and not vieux"))), "écriture coupée, tout connecté : une écriture ne montre rien");
        // La même, réservée aux désignés : averti, S011 et S012, qui les nomme.
        Resultat r = accepte(fiche("read", CHEF + " and vieux", CHEF + " and not vieux"));
        Verif.egal(List.of("s011@18", "s012@18"), codes(r), "lecture coupée, désignés");
        Verif.contient(r.avertissements().get(1).message(), "ouverte aux utilisateurs désignés (`chef`), quelle que soit la "
                + "ligne : chacun d'eux lira", "S012 dit qui");
        // Déjà dite règle par règle : pas redite pour les deux ensemble.
        Verif.egal(List.of("s011@13", "s012@13", "s011@18", "s012@18"), codes(accepte(fiche("read", CHEF, CHEF
                + " and not vieux or " + CHEF))), "deux règles des désignés");
        // Refusée ici : l'autre règle ne la fait pas refuser une seconde fois.
        Verif.egal(List.of("S010@13", "s011@18", "s012@18"), codes(Outils.compiler(fiche("read", PAS_BANNI, CHEF))),
                "déguisée ici, désignés là");
        // Les désignés sont nommés par leur seul champ à `true`, pas par ceux qu'on veut à `false`.
        r = accepte(fiche("read", "exists User(id == me, chef == true, banni == false)", "never"));
        Verif.contient(r.avertissements().get(1).message(), "aux utilisateurs désignés (`chef`), quelle", "un seul désignant");
        // Réunies, elles disent toujours oui : c'est dit une fois, sans les juger encore une à une.
        Verif.egal(List.of("T015@18"), codes(Outils.compiler(fiche("read", "vieux", "not vieux"))), "réunies, tautologie");
    }

    /** Le rapport dit la classe de la règle finale : la plus ouverte des règles, ou de leur réunion. */
    public void testLeRapportDitLaClasseDeLaRegleFinale() {
        String[][] cas = {
            {"never", "never", "fermée à tous (`never`)"},
            {"never", "always", "ouverte à tous, même sans être connecté"},
            {"never", "connected", "ouverte à tout utilisateur connecté"},
            {"never", CHEF, "ouverte à tout utilisateur connecté"},
            {"never", "vieux", "ouverte sans utilisateur"},
            {"never", "exists User(id == me, chef == vieux)", "exige l'utilisateur"},
            {CHEF + " and vieux", CHEF + " and not vieux", "ouverte à tout utilisateur connecté"},
        };
        for (String[] c : cas) {
            for (int sens = 0; sens < 2; sens++) {
                String rapport = accepte(fiche("write", c[sens], c[1 - sens])).rapport();
                List<String> finales = rapport.lines().filter(l -> l.startsWith("- Classe de la règle finale : ")).toList();
                // Dans l'ordre : lire, écrire, supprimer ; User d'abord, puis Fiche.
                Verif.egal(6, finales.size(), c[0] + " | " + c[1]);
                Verif.contient(finales.get(4), " : " + c[2], c[sens] + " | " + c[1 - sens]);
            }
        }
    }

    // ------------------------------------------------------------------ S013, le message

    /** Combien de règles dépendent de celle qui laisse faire : une nommée ou deux, les autres comptées, jamais de trop. */
    public void testS013CompteLesReglesQuiDependent() {
        String[][] cas = {
            {"averti", "1", "dont dépend `access read` de `T` (ligne 9) : il s'accorde"},
            {"averti", "2", "dont dépend `access read` de `T` (ligne 9), `access write` de `T` (ligne 10) : il s'accorde"},
            {"averti", "3", "dont dépend `access read` de `T` (ligne 9), `access write` de `T` (ligne 10) et 1 autre(s) : "
                    + "il s'accorde"},
            {"route", "1", "dont dépend `access read` de `T` (ligne 9) ; or la route de la ligne 22 en crée"},
            {"route", "2", "dont dépend `access read` de `T` (ligne 9), et 1 autre(s) règle(s) ; or la route"},
            {"valeur", "1", "fixer lui-même `ok` ; or `access read` de `T` (ligne 9) en dépend : il s'accorde"},
            {"valeur", "2", "or `access read` de `T` (ligne 9) en dépend, et 1 autre(s) règle(s) : il s'accorde"},
        };
        for (String[] c : cas) {
            String lien = "exists M(t == this, qui == me" + (c[0].equals("valeur") ? ", ok == true)" : ")");
            int n = Integer.parseInt(c[1]);
            String source = USER + "table T {\n id: Id\n access read when " + lien
                    + "\n access write when " + (n > 1 ? lien : "never") + "\n access delete when " + (n > 2 ? lien : "never")
                    + "\n}\ntable M {\n id: Id\n t: Ref<T>\n qui: Ref<User>\n ok: Bool\n access read when qui == me\n"
                    + " access write when qui == me\n access delete when never\n}\n" + (c[0].equals("route")
                    ? "route POST /m connected (t: Ref<T>, ok: Bool) -> Ref<M> { return M.create { t: t, qui: me, ok: ok } }\n" : "");
            Resultat r = Outils.compiler(source);
            List<Diagnostic> l = c[0].equals("averti") ? r.avertissements() : r.erreurs();
            String m = l.stream().filter(d -> d.code().equals("S013") && d.message().contains("de `M` laisse"))
                    .map(Diagnostic::message).findFirst().orElse("aucun S013 : " + codes(r));
            Verif.contient(m, c[2], c[0] + ", " + c[1] + " règle(s)");
        }
        // Une règle qui lit deux fois la table : nommée une fois.
        Resultat r = accepte(USER + "table T {\n id: Id\n o: Ref<User>\n access read when exists M(t == this, qui == me)"
                + " or exists M(t == this, qui == o)\n access write when never\n access delete when never\n}\n"
                + "table M {\n id: Id\n t: Ref<T>\n qui: Ref<User>\n access read when always\n access write when always\n"
                + " access delete when never\n}\n");
        Verif.contient(r.avertissements().stream().filter(d -> d.code().equals("S013")).map(Diagnostic::message)
                .findFirst().orElse("aucun S013"), "dont dépend `access read` de `T` (ligne 10) : il s'accorde", "deux fois la même");
    }

    // ------------------------------------------------------------------ S014

    /** Deux routes sans utilisateur passent par la même table : chacune est refusée, avec son propre chemin. */
    public void testS014JugeChaqueRoutePourElleMeme() {
        String a = table("A", " owner: Ref<User>\n ok: Bool\n", "owner == me", "never");
        String b = table("B", " a: Ref<A>\n", "a.ok", "never");
        String c = table("C", " a: Ref<A>\n", "a.ok", "never");
        Resultat r = refuse(USER + a + b + c + "route GET /b -> List<B> { return B.all() }\n"
                + "route GET /c -> List<C> { return C.all() }\nroute GET /a -> List<A> { return A.all() }\n",
                Codes.S014_REQUETE_SOUS_REGLE, 29);
        Verif.egal(List.of("S014@29", "S014@30", "S014@31"), Outils.codes(r), "une erreur par route");
        Verif.contient(r.erreurs().get(0).message(), "La règle de lecture de `B` consulte `A`, dont", "le chemin de /b");
        Verif.contient(r.erreurs().get(1).message(), "La règle de lecture de `C` consulte `A`, dont", "le chemin de /c");
        Verif.contient(r.erreurs().get(2).message(), "La règle de lecture de `A` dépend", "et /a, directement");
    }

    // ------------------------------------------------------------------ les types : une création, une suppression

    /** U (type E), T (champs f, moi, autre) puis une route, à la ligne de la route. */
    private static String creer(String champ, String parametre, String corps) {
        return USER + "table T {\n id: Id\n f: " + champ + "\n moi: Ref<User>\n access read when moi == me\n"
                + " access write when moi == me\n access delete when moi == me\n}\n"
                + "route POST /t connected (p: " + parametre + ") -> Ref<T> { return T.create { " + corps + " } }\n";
    }

    private static final int LIGNE_CREER = 15;

    /** Chaque type de paramètre dans chaque type de champ : il y tient ou non, bornes comprises (T008, et ce qu'il dit). */
    public void testUnParametreNeRemplitQuUnChampOuIlTient() {
        String[] types = {"Int", "Int<1..5>", "Int<0..5>", "Int<1..6>", "Int<2..4>", "Bool", "Text<2..10>", "Text<1..10>",
            "Text<2..11>", "Text<3..9>", "Ref<T>", "Ref<User>"};
        java.util.Set<String> oui = java.util.Set.of("Int<1..5> < Int", "Int<0..5> < Int", "Int<1..6> < Int", "Int<2..4> < Int",
                "Int<2..4> < Int<1..5>", "Int<2..4> < Int<0..5>", "Int<2..4> < Int<1..6>", "Int<1..5> < Int<0..5>",
                "Int<1..5> < Int<1..6>", "Text<3..9> < Text<2..10>", "Text<3..9> < Text<1..10>", "Text<3..9> < Text<2..11>",
                "Text<2..10> < Text<1..10>", "Text<2..10> < Text<2..11>");
        for (String champ : types) {
            for (String parametre : types) {
                Resultat r = Outils.compiler(creer(champ, parametre, "f: p, moi: me"));
                if (champ.equals(parametre) || oui.contains(parametre + " < " + champ)) {
                    Verif.egal(List.of(), Outils.codes(r), parametre + " tient dans " + champ);
                } else {
                    Verif.egal(List.of("T008@" + LIGNE_CREER), Outils.codes(r), parametre + " ne tient pas dans " + champ);
                    Verif.contient(r.erreurs().get(0).message(), "Le paramètre `p` est `" + parametre + "`, et le champ `f` de "
                            + "la table `T` est `" + champ + "`", "le message dit les deux types");
                }
            }
        }
        // `me` ne remplit qu'un `Ref<User>`, et un paramètre d'une route qui écrit n'est ni un `Email`, ni un `Secret`.
        for (String champ : new String[] {"Ref<T>", "Int", "Text<2..10>"}) {
            Resultat r = refuseSeul(creer(champ, "Int", "f: me, moi: me"), Codes.TYPES_INCOMPATIBLES, LIGNE_CREER);
            Verif.contient(r.erreurs().get(0).message(), "et `f` est `" + champ + "`", "`me` dans " + champ);
        }
        for (String type : new String[] {"Email", "Secret<Text<8..64>>", "Id"}) {
            Verif.contient(refuseSeul(creer("Int", type, "f: p, moi: me"), Codes.PAS_ENCORE_PRIS_EN_CHARGE, LIGNE_CREER)
                    .erreurs().get(0).message(), "ou un `Ref<Table>` dans une route qui écrit", "un paramètre " + type);
        }
    }

    /** Une faute se dit une fois : ce qui en découle se tait, et n'empêche pas de juger le reste. */
    public void testUneFauteDeRouteOuDeTypeSeDitUneSeuleFois() {
        String juste = "route POST /u connected (p: Int) -> Ref<T> { return T.create { f: p, moi: me } }\n";
        String[][] cas = {
            // la première route a une faute ; la seconde crée dans la même table : elle n'est pas « de trop ».
            {creer("Int", "Int", "f: p, moi: me").replace("-> Ref<T>", "-> Ref<User>") + juste, "T008@15"},
            {creer("Int", "Int", "f: p, moi: me").replace("-> Ref<T>", "-> Boole") + juste, "T001@15"},
            {creer("Int", "Bool", "f: p, moi: me") + juste, "T008@15"},
            {creer("Int", "Boole", "f: p, moi: me") + juste, "T001@15"},
            {creer("Int", "Int", "f: p, moi: p") + juste, "T008@15"},
            {creer("Int", "Int", "f: me, moi: me") + juste, "T008@15"},
            {creer("Int", "Int", "f: q, moi: me") + juste, "T017@15"},
            {creer("Int", "Int", "f: p, moi: me, id: p") + juste, "X001@15"},
            {creer("Int", "Int", "f: p, f: p, moi: me") + juste, "T003@15"},
            {creer("Int", "Int", "f: p, moi: me, g: p") + juste, "T006@15"},
            {creer("Int", "Int", "f: p") + juste, "T020@15"},
            {creer("Entier", "Int", "f: p, moi: me"), "T001@9"},
            // un nom refusé : sa valeur, son type et le corps qui l'emploie n'ajoutent rien.
            {creer("Int", "Email", "f: User, moi: me").replace("(p:", "(User:"), "T002@15"},
            {creer("Int", "Email", "f: Me, moi: me").replace("(p:", "(Me:"), "T002@15"},
            {USER + "route DELETE /u connected (p: Boole) -> Ref<User> { return User.delete(p) }\n", "T001@7 X001@7"},
            {creer("Int", "Int", "f: p, moi: me").replace("POST", "DELETE").replace("p: Int", "p: Boole")
                    .replace("T.create { f: p, moi: me }", "T.delete(p)"), "T001@15"},
            {USER + "table T {\n id: Id\n Always: Boole\n access read when never\n" + FERMEES, "T002@9"},
            {"type A = Boole\n" + USER + "table T {\n id: Id\n a: A\n b: A\n access read when never\n" + FERMEES, "T001@1"},
            {USER + "table T {\n id: Id\n a: Boole\n o: Ref<User>\n access read when o == me and a.b.c == o\n" + FERMEES,
                "T001@9"},
            {USER + "table T {\n id: Id\n a: Boole\n o: Ref<User>\n access read when never\n access write when exists T(a == "
                    + "o, o == me)\n access delete when never\n}\n", "T001@9"},
            // une route qui lit
            {USER + "route GET /a -> Int { return Nulle.all() }\n", "T017@7"},
            {USER + "route GET /a connected -> Boole { return User.all() }\n", "T001@7"},
            {USER + "route GET /a connected -> Ref<User> { return User.all() }\n", "X001@7"},
        };
        for (String[] c : cas) {
            Verif.egal(c[1], String.join(" ", Outils.codes(Outils.compiler(c[0]))), "\n" + c[0]);
        }
        // Un `exists` d'une table inconnue : ses valeurs sont tout de même vérifiées.
        Verif.egal(List.of("T001@" + LIGNE_REGLE, "T006@" + LIGNE_REGLE), Outils.codes(Outils.compiler(
                regle("exists Nulle(x == inconnu)"))), "deux fautes, deux erreurs");
    }

    // ------------------------------------------------------------------ les conditions

    /** `exists` par la clé : deux références DIFFÉRENTES vers la même clé sont une vraie condition. */
    public void testUnExistsParDeuxClesDitQuelqueChose() {
        String t = USER + "table T {\n id: Id\n a: Ref<User>\n b: Ref<User>\n access read when never\n access write when ";
        accepte(t + "exists User(id == a, id == b)\n access delete when never\n}\n");
        refuseSeul(t + "exists User(id == a, id == a)\n access delete when never\n}\n", Codes.CONDITION_CONSTANTE, 12);
    }

    /**
     * Le même champ `Bool` à `true` ou à `false` : l'un des deux est vrai, la règle ne dit rien (T015). Comparé à un
     * autre champ de la ligne, ou un seul des deux, rien n'est lié.
     */
    public void testDeuxExistsSurLaMemeLigneSontLies() {
        String t = USER + "table T {\n id: Id\n m: Ref<T>\n f: Bool\n g: Bool\n access read when never\n access write when ";
        String fin = "\n access delete when never\n}\n";
        for (String cle : List.of("this", "m", "m.id")) {
            refuseSeul(t + "exists T(id == " + cle + ", f == true) or exists T(id == " + cle + ", f == false)" + fin,
                    Codes.CONDITION_CONSTANTE, 13);
            accepte(t + "exists T(id == " + cle + ", f == true) or exists T(id == " + cle + ", f == g)" + fin);
            accepte(t + "exists T(id == " + cle + ", f == true) or exists T(id == " + cle + ", g == false)" + fin);
        }
        accepte(t + "exists T(id == this, f == true) or exists T(id == m, f == false)" + fin);
        // Le même champ deux fois dans un `exists` : rien n'en est déduit.
        accepte(t + "exists T(id == m, f == true, f == false) or exists T(id == m, f == true)" + fin);
    }

    /** Trois références comparées deux à deux : aucune n'oblige les autres. (De trois `Bool`, deux sont toujours égaux.) */
    public void testTroisReferencesPeuventToutesDifferer() {
        String t = USER + "table T {\n id: Id\n a: Ref<User>\n b: Ref<User>\n c: Ref<User>\n f: Bool\n g: Bool\n h: Bool\n"
                + " access read when never\n access write when ";
        accepte(t + "a == b or b == c or a == c\n access delete when never\n}\n");
        refuseSeul(t + "f == g or g == h or f == h\n access delete when never\n}\n", Codes.CONDITION_CONSTANTE, 16);
    }

    /** Une règle au plafond des conditions différentes : un `exists` redit, ses conditions dans un autre ordre, ne compte pas. */
    public void testUnExistsReditDansUnAutreOrdreEstLeMeme() {
        StringBuilder champs = new StringBuilder();
        StringBuilder regle = new StringBuilder("exists T(a == b, f0 == f1)");
        for (int k = 0; k < Limites.MAX_ATOMES; k++) {
            champs.append(" f").append(k).append(": Bool\n");
            regle.append(k == 0 ? "" : " and f" + k);
        }
        String t = USER + "table T {\n id: Id\n a: Ref<User>\n b: Ref<User>\n" + champs + " access read when never\n access write when ";
        String fin = "\n access delete when never\n}\n";
        accepte(t + regle + " and exists T(f0 == f1, a == b)" + fin);
        refuseSeul(t + regle + " and exists T(f0 == f1, b == a)" + fin, Codes.REGLE_TROP_COMPLEXE, 12 + Limites.MAX_ATOMES);
    }

    /** Un champ qui porte le nom de la clé de `User`, dans une autre table : il n'interroge pas l'utilisateur connecté (S007). */
    public void testUnChampNommeCommeLaCleDeUserNEnEstPasUne() {
        refuseSeul(USER + "table M {\n num: Id\n id: Ref<User>\n f: Bool\n access read when always\n" + FERMEES
                + "table T {\n id: Id\n access read when never\n access write when exists M(id == me, f == true)\n"
                + " access delete when never\n}\n", "S007", 18);
    }

    /** Ce que disent les messages des conditions fausses : la constante, la comparaison à soi-même, les deux types. */
    public void testLesMessagesDesConditions() {
        String[][] cas = {
            {"flag and true", "T015", "Une condition ne peut pas être la constante `true`"},
            {"owner == me or not false", "T015", "Une condition ne peut pas être la constante `false`"},
            {"flag == (true == false)", "T015", "Cette comparaison donne toujours la même réponse : `true == false`"},
            {"flag == (true == true)", "T015", "Cette comparaison donne toujours la même réponse : `true == true`"},
            {"owner == flag", "T008", "On ne peut pas comparer une référence vers la table `User` avec un Bool"},
            {"id == me", "T008", "On ne peut pas comparer une référence vers la table `T` avec une référence vers la table `User`"},
            {"t == m", "T008", "On ne peut pas comparer un Text avec un Email"},
            {"exists T(t == m)", "T008", "On ne peut pas comparer le champ `t` de `T` (un Text) avec un Email"},
            {"flag and (owner == me or flag or not flag)", "T015", "Ce morceau de la règle répond oui dans tous les cas : "
                    + "`owner == me or flag or not flag` est toujours vrai, même"},
            {"flag or (flag and not flag)", "T015", "Ce morceau de la règle répond non dans tous les cas : "
                    + "`flag and not flag` est toujours faux, même"},
            {"flag or s", "T007", "`s` est un Secret"},
            // Une table inconnue : une erreur, et rien contre `me` ni `true`, à leur place ici.
            {"exists Rien(a == me, b == true)", "T001", "La table `Rien` n'existe pas"},
        };
        for (String[] c : cas) {
            String source = USER + "table T {\n id: Id\n owner: Ref<User>\n flag: Bool\n t: Text<1..9>\n m: Email s: Secret<Text<1..9>>\n"
                    + " access read when never\n access write when " + c[0] + "\n access delete when never\n}\n";
            Resultat r = Outils.compiler(source);
            Verif.egal(List.of(c[1] + "@14"), Outils.codes(r), c[0]);
            Verif.contient(r.erreurs().get(0).message(), c[2], c[0]);
        }
    }

    /** `Table<1..2>` : le nom est connu, il ne prend pas de bornes ; un nom inconnu se dit inconnu. */
    public void testDesBornesSurUneTable() {
        for (String[] c : new String[][] {{"User<1..2>", "T014"}, {"A<1..2>", "T014"}, {"Email<1..2>", "T014"},
            {"Rien<1..2>", "T001"}}) {
            Verif.egal(List.of(c[1] + "@10"), Outils.codes(Outils.compiler("type A = Int\n" + USER + "table T {\n id: Id\n x: "
                    + c[0] + "\n access read when never\n" + FERMEES)), c[0]);
        }
    }

    // ------------------------------------------------------------------ le badge, au bord de ses bornes

    private static String badge(String mdp, String session, String inactivite, String essais) {
        return "table User {\n id: Id\n email: Email\n mdp: " + mdp + "\n access read when id == me\n" + FERMEES
                + "badge {\n table: User\n login: email\n secret: mdp\n session: " + session + "\n idle: " + inactivite
                + "\n attempts: " + essais + " per minute\n}\n";
    }

    public void testLeBadgeAuBordDeSesBornes() {
        String mdp = "Secret<Text<15..200>>";
        accepte(badge("Secret<Text<15..15>>", "60 s", "60 s", "1"));
        accepte(badge(mdp, "24 h", "24 h", "20"));
        accepte(badge(mdp, "1 min", "1 min", "20"));
        String[][] cas = {
            // 15 caractères au moins, tant que le mot de passe est le seul facteur.
            {badge("Secret<Text<14..200>>", "12 h", "15 min", "5"), "12", "a les bornes 14..200 : le badge accepte de 15 à 200 "
                    + "caractères (15 au moins : le mot de passe est le seul facteur de connexion). Resserre ces bornes."},
            {badge("Secret<Text<0..200>>", "12 h", "15 min", "5"), "12", "a les bornes 0..200 : le badge accepte de 15 à 200"},
            {badge("Secret<Text<15..201>>", "12 h", "15 min", "5"), "12", "a les bornes 15..201 : le badge accepte de 15 à 200"},
            {badge("Text<15..200>", "12 h", "15 min", "5"), "12", "est de type un Text : `secret` nomme un champ"},
            {badge(mdp, "59 s", "60 s", "5"), "13", "de 1 min à 24 h : `59000 ms` est hors"},
            {badge(mdp, "86401 s", "24 h", "5"), "13", "de 1 min à 24 h : `86401000 ms` est hors"},
            {badge(mdp, "999999999999999 h", "24 h", "5"), "13", "de 1 min à 24 h : une durée démesurée est hors"},
            {badge(mdp, "2 min", "121 s", "5"), "14", "pas plus que la session : `121000 ms` est hors"},
            {badge(mdp, "2 min", "59 s", "5"), "14", "dure au moins 1 min, et pas plus que la session : `59000 ms` est hors"},
            {badge(mdp, "2 min", "1 min", "0"), "15", "va de 1 à 20 par fenêtre : 0 est hors"},
            {badge(mdp, "2 min", "1 min", "21"), "15", "va de 1 à 20 par fenêtre : 21 est hors"},
            {badge(mdp, "2 min", "1 min", "5").replace("table: User", "table: Personne"), "10", "écris `table: User`, pas "
                    + "`Personne`"},
        };
        for (String[] c : cas) {
            Resultat r = refuseSeul(c[0], Codes.BADGE_INVALIDE, Integer.parseInt(c[1]));
            Verif.contient(r.erreurs().get(0).message(), c[2], "ligne " + c[1]);
        }
        // Un secret qui n'est pas un texte à bornes : refusé, sans panne.
        for (String type : new String[] {"Secret<Text>", "Secret<Int>", "Secret<Int<1..9>>", "Secret<Boole>"}) {
            List<String> codes = Outils.codes(Outils.compiler(badge(type, "12 h", "15 min", "5")));
            Verif.vrai(!codes.isEmpty() && codes.stream().noneMatch(x -> x.startsWith("I001")), type + " : " + codes);
        }
    }

    // ------------------------------------------------------------------ la mémoire et les imports, au bord

    public void testUneCreationDansUneTableDEmailOuDeSecretDitLequel() {
        for (String[] c : new String[][] {{"m: Email", "`Email`, `m`"}, {"s: Secret<Text<1..9>>", "`Secret`, `s`"}}) {
            Resultat r = Outils.compiler(USER + "table T {\n id: Id\n moi: Ref<User>\n " + c[0] + "\n access read when moi == me\n"
                    + " access write when moi == me\n access delete when moi == me\n}\n"
                    + "route POST /t connected -> Ref<T> { return T.create { moi: me } }\n");
            Verif.egal(1, r.erreurs().size(), c[0] + " : " + codes(r));
            Verif.contient(r.erreurs().get(0).message(), "a un champ " + c[1] + " : une route ne crée pas encore", c[0]);
        }
    }

    /**
     * Le corps le plus long d'une création : 16 Mio juste passent, un octet de plus non. Compté à la main : 2 accolades,
     * 1 024 espaces, et par texte son nom, 6 signes et 6 octets par caractère.
     */
    public void testLeCorpsDUneCreationAuBordDeLaMemoire() {
        long permis = 256L * 65_536;
        Verif.egal(permis, 2 + 1024 + 2 * (1 + 6 + 6 * 1_000_000L) + 2 + 6 + 6 * 796_028L, "le compte de l'essai");
        String table = USER + "table G {\n id: Id\n a: Text<0..1000000>\n b: Text<0..1000000>\n c: Text<0..1000000>\n"
                + " access read when never\n access write when connected\n access delete when never\n}\n";
        String route = "route POST /g connected (a: Text<0..1000000>, b: Text<0..1000000>, cc: Text<0..796028>) -> Ref<G> {"
                + " return G.create { a: a, b: b, c: cc } }\n";
        accepte(table + route);
        Verif.contient(refuseSeul(table + route.replace("cc", "ccc"), Codes.TROP_D_ELEMENTS, 16).erreurs().get(0).message(),
                "jusqu'à " + (permis + 1) + " octets", "un octet de trop");
    }

    /** Un `Email` lu compte 254 caractères : 100 lignes de 16 + 8 + 8 + 4 x 254 + 4 x b octets, 16 Mio au plus. */
    public void testUnEmailLuPrendSaPlace() {
        String source = USER + "table G {\n id: Id\n m: Email\n t: Text<0..41681>\n access read when never\n" + FERMEES
                + "route GET /g connected -> List<G> { return G.all() }\n";
        accepte(source);
        Verif.contient(refuseSeul(source.replace("41681", "41682"), Codes.TROP_D_ELEMENTS, 15).erreurs().get(0).message(),
                "jusqu'à " + 100L * (16 + 8 + 8 + 4 * 254 + 4 * 41_682) + " octets", "la place demandée");
    }

    /** Quinze imports de lecture et d'écriture en tout : la première route qui écrit de trop est refusée, une fois. */
    public void testLesLecturesEtLesEcrituresPartagentQuinzeImports() {
        for (int lues = 11; lues <= 15; lues++) {
            StringBuilder b = new StringBuilder(USER);
            StringBuilder lire = new StringBuilder();
            StringBuilder ecrire = new StringBuilder();
            for (int k = 0; k < 15; k++) {
                b.append("table T").append(k).append(" {\n id: Id\n n: Int\n access read when never\n access write when ")
                        .append("connected\n access delete when connected\n}\n");
                if (k < lues) {
                    lire.append("route GET /t").append(k).append(" connected -> List<T").append(k).append("> { return T")
                            .append(k).append(".all() }\n");
                }
                if (k < 2) {
                    ecrire.append("route POST /t").append(k).append(" connected (n: Int) -> Ref<T").append(k)
                            .append("> { return T").append(k).append(".create { n: n } }\nroute DELETE /t").append(k)
                            .append(" connected (p: Ref<T").append(k).append(">) -> Ref<T").append(k).append("> { return T")
                            .append(k).append(".delete(p) }\n");
                }
            }
            String source = b.toString() + ecrire + lire;
            if (lues == 11) {
                accepte(source); // 11 lectures et 4 écritures
                continue;
            }
            int ligne = 6 + 15 * 7 + (15 - lues) + 1;
            Resultat r = refuseSeul(source, Codes.TROP_D_ELEMENTS, ligne);
            Verif.contient(r.erreurs().get(0).message(), "ajoute une écriture de trop : un module a au plus 15 imports",
                    lues + " lectures et 4 écritures");
        }
    }

    /** Le message de la seizième table lue dit son rang. */
    public void testLeMessageDeLaSeiziemeTableLue() {
        StringBuilder b = new StringBuilder(USER);
        for (int k = 0; k < 16; k++) {
            b.append("table T").append(k).append(" {\n id: Id\n access read when never\n").append(FERMEES)
                    .append("route GET /t").append(k).append(" connected -> List<T").append(k).append("> { return T")
                    .append(k).append(".all() }\n");
        }
        Verif.contient(Outils.compiler(b.toString()).erreurs().get(0).message(), "lit une 16e table : un module en lit au plus 15",
                "le rang et la borne");
    }

    // ------------------------------------------------------------------ la génération

    /** Une route qui écrit a toujours une mémoire, même sans aucun texte : l'hôte y place le corps JSON. */
    public void testUneRouteQuiEcritSansTexteAUneMemoire() {
        for (String route : new String[] {"POST /n connected -> Ref<N> { return N.create { par: me } }",
            "DELETE /n connected (n: Ref<N>) -> Ref<N> { return N.delete(n) }"}) {
            Verif.contient(accepte(ecrit("", route)).manifeste(), "\nmemoire\t1\t1\n", route);
        }
    }

    private static String ecrit(String champ, String route) {
        return USER + "table N {\n id: Id\n par: Ref<User>\n" + champ + " access read when par == me\n access write when par == me\n"
                + " access delete when par == me\n}\nroute " + route + "\n";
    }

    /**
     * La porte JSON d'une création a les fonctions que ses paramètres demandent, et elles seules : un paramètre à la fois,
     * dans un module sans aucune autre route. Et la valeur lue est celle que la route reçoit.
     */
    public void testLaPorteJsonDUnSeulParametre() {
        for (String[] c : new String[][] {{"Int", "entier jeton"}, {"Bool", "booleen jeton"}, {"Text<1..9>", "hexa chaine"},
            {"Ref<User>", "hexa uuid"}}) {
            Resultat r = accepte(ecrit(" v: " + c[0] + "\n", "POST /n connected (valeur: " + c[0]
                    + ") -> Ref<N> { return N.create { par: me, v: valeur } }"));
            for (String f : new String[] {"entier", "booleen", "hexa", "chaine", "uuid", "jeton", "decoder"}) {
                Verif.egal(List.of(c[1].split(" ")).contains(f), r.moduleWat().contains("(func $" + f + " "), c[0] + " : $" + f);
            }
            Verif.egal(c[1].contains("hexa"), r.moduleWat().contains("d'un `%XX`, d'un `\\uXXXX` ou d'un uuid"), c[0] + " : la phrase du listing");
            String porte = r.moduleWat().substring(r.moduleWat().indexOf("(local $valeur"));
            String nom = c[0].startsWith("Text") ? "$valeur.debut" : c[0].startsWith("Ref") ? "$valeur.haut" : "$valeur";
            Verif.contient(porte, "    local.set " + nom + "\n", c[0] + " : la porte garde la valeur lue");
            Verif.contient(porte.substring(porte.indexOf("la route, qui fait son sas")), "    local.get " + nom + "\n",
                    c[0] + " : la route la reçoit");
        }
    }

    /** Le budget des sorties : chaque caractère compte pour ses octets en UTF-8, et le module compte à côté de son listing. */
    public void testLeBudgetCompteChaqueOctet() {
        for (String texte : new String[] {"\u007F", "\u0080", "\u07FF", "\u0800", "\u20AC"}) {
            int octets = texte.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            Verif.egal(texte, new Tampon(new Tampon.Budget(octets)).ajouter(texte).toString(), "juste assez");
            Verif.vrai(depasse(() -> new Tampon(new Tampon.Budget(octets - 1)).ajouter(texte)), octets + " octets, un de moins");
        }
        Journal journal = new Journal();
        Modele modele = new Resolveur(new AnalyseurSyntaxique("t.lg", "route GET /un -> Int { return 1 }\n", journal).analyser(),
                journal).resoudre();
        GenerateurWasm module = new GenerateurWasm(modele, Tampon.Budget.desSorties(), "langage_app", false);
        long octets = module.binaire().length + module.listing().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        new GenerateurWasm(modele, new Tampon.Budget(octets), "langage_app", false).binaire();
        Verif.vrai(depasse(() -> new GenerateurWasm(modele, new Tampon.Budget(octets - 1), "langage_app", false).binaire()),
                "le module et son listing : " + octets + " octets, un de moins");
    }

    private static boolean depasse(Runnable ecriture) {
        try {
            ecriture.run();
            return false;
        } catch (Tampon.SortieTropGrosse attendu) {
            return true;
        }
    }

    /** Le nom du rôle : les lettres, chiffres et `_` au bord de leurs plages, et le caractère d'à côté, refusé. */
    public void testLeNomDuRoleAuBordDesPlages() {
        for (String role : new String[] {"a", "z", "A", "Z", "_", "a0", "a9", "azAZ_09"}) {
            Verif.egal(null, GenerateurSql.refusDuRole(role), role);
        }
        for (String c : new String[] {"`", "{", "@", "[", "/", ":", "^"}) {
            Verif.vrai(GenerateurSql.refusDuRole("a" + c) != null && GenerateurSql.refusDuRole(c) != null, c + " : refusé");
        }
        Verif.vrai(GenerateurSql.refusDuRole("0a") != null && GenerateurSql.refusDuRole("9") != null, "un chiffre en tête");
    }
}
