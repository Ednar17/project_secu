import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Chaque refus est comparé MOT POUR MOT au message attendu, numéro de ligne compris (un autre refus, ou une
 * exception de Java, fait tomber l'essai) ; à chaque borne, la valeur admise et la première refusée. Le texte de
 * départ (COMPLET) porte toutes les lignes qu'un manifeste peut avoir, écrites comme le compilateur les écrit pour
 * exemples\base\notes-badge.lg.
 *
 * Joués par EssaisHote (hote\hote.ps1), dans son bilan.
 */
final class EssaisManifeste {

    private EssaisManifeste() {
    }

    private static final String GROUPE = "manifeste";
    private static final String L = "manifeste.txt, ligne ";
    private static final String I = "manifeste.txt incoherent : ";
    private static final String Z = "0".repeat(64);

    private static final String CREATION = "ecriture\tPOST /notes\tNote.create\tid:Id,title:Text<1..200>,public:Bool,"
            + "author:Ref<User>\tauthor\t2252\tINSERT INTO \"public\".\"Note\" (\"id\", \"title\", \"public\", \"author\")"
            + " VALUES (?, ?, ?, ?)\n";
    private static final String SUPPRESSION = "ecriture\tDELETE /notes\tNote.delete\tid:Id\t-\t1070\tDELETE FROM ONLY"
            + " \"public\".\"Note\" WHERE \"id\" = ?\n";
    private static final String REQUETE = "requete\tNote.all\tNote\t100\t17\tid:Id,public:Bool\tSELECT \"id\", \"public\""
            + " FROM \"public\".\"Note\" ORDER BY \"id\"\n";
    private static final String BADGE = "badge\tUser\tid\temail\tpassword\tText<12..200>\t43200000\t900000\t5\t60000\t"
            + "dv_app_badge\n";

    /** Vingt-six lignes : toutes celles du format 2. La ligne 24 est `badge`, la 25 `role`, la 26 `fin`. */
    private static final String COMPLET = "# langage:genere manifeste.txt\nformat\t2\ncompilateur\tetape-1\n"
            + "empreinte\tsource\t" + Z + "\nempreinte\tmodule.wasm\t" + Z + "\nempreinte\tschema.sql\t" + Z + "\n"
            + "memoire\t1\t1\n"
            + "import\thote\trefuser\tfonction\ti32\t-\n"
            + "import\thote\tNote.all\tfonction\ti32,i32\ti32\n"
            + "import\thote\tNote.create\tfonction\ti32,i32,i32\ti64,i64\n"
            + "import\thote\tNote.delete\tfonction\ti64,i64\ti64,i64\n"
            + "export\tPOST /notes\tfonction\ti32,i32\ti64,i64\n"
            + "export\tDELETE /notes\tfonction\ti32,i32\ti64,i64\n"
            + "export\tGET /notes\tfonction\t-\ti32,i32\n"
            + "export\treserver\tfonction\ti32\ti32\n"
            + "export\tmemoire\tmemoire\n"
            + "route\tPOST /notes\ttitle:Text<1..200>,public:Bool\tRef<Note>\tconnecte\n"
            + "route\tDELETE /notes\tid:Ref<Note>\tRef<Note>\tconnecte\n"
            + "route\tGET /notes\t-\tList<Note>\tconnecte\n"
            + REQUETE
            + "lecture\tGET /notes\tNote.all\tconnecte\n"
            + CREATION
            + SUPPRESSION
            + BADGE
            + "role\tdv_app\n"
            + "fin\n";

    /** Un manifeste essayé : ce qu'il a, ses octets, le message attendu (null : accepté). */
    private record Cas(String quoi, byte[] octets, String message) {
        Cas(String quoi, String texte, String message) {
            this(quoi, texte.getBytes(StandardCharsets.US_ASCII), message);
        }
    }

    /** COMPLET avec des morceaux changés, deux par deux ; un morceau absent ou présent deux fois est une faute de l'essai. */
    private static String avec(String... changements) {
        return dans(COMPLET, changements);
    }

    private static String dans(String texte, String... changements) {
        String s = texte;
        for (int k = 0; k < changements.length; k += 2) {
            int p = s.indexOf(changements[k]);
            if (p < 0 || s.indexOf(changements[k], p + 1) >= 0) {
                throw new IllegalStateException("morceau absent ou present deux fois : " + changements[k]);
            }
            s = s.replace(changements[k], changements[k + 1]);
        }
        return s;
    }

    private static byte[] octets(int... b) {
        byte[] o = new byte[b.length];
        for (int k = 0; k < b.length; k++) {
            o[k] = (byte) b[k];
        }
        return o;
    }

    private static byte[] devant(int[] tete, String texte) {
        byte[] t = octets(tete);
        byte[] m = texte.getBytes(StandardCharsets.US_ASCII);
        byte[] o = Arrays.copyOf(t, t.length + m.length);
        System.arraycopy(m, 0, o, t.length, m.length);
        return o;
    }

    /** Le refus de la lecture, puis du contrôle ; null si le manifeste passe les deux ; une exception de Java se dit. */
    private static String refus(byte[] o) {
        try {
            Hote.verifierLeManifeste(Hote.lireLeManifeste(o));
            return null;
        } catch (Hote.Refuse e) {
            return e.getMessage();
        } catch (RuntimeException e) {
            return "EXCEPTION " + e;
        }
    }

    private static void jouer(String id, String quoi, List<Cas> cas) {
        List<String> fautes = new ArrayList<>();
        int refuses = 0;
        for (Cas c : cas) {
            String r = refus(c.octets());
            if (c.message() == null ? r != null : !c.message().equals(r)) {
                fautes.add(c.quoi() + " : " + (r == null ? "accepte" : r) + ", attendu : " + (c.message() == null
                        ? "accepte" : c.message()));
            } else if (r != null) {
                refuses++;
            }
        }
        EssaisHote.ligne(fautes.isEmpty() && !cas.isEmpty(), id, GROUPE, quoi + " : " + refuses + " refus au mot pres et "
                + (cas.size() - refuses - fautes.size()) + " accepte(s) sur " + cas.size() + (fautes.isEmpty() ? ""
                : " ; FAUTES : " + fautes));
    }

    static void jouer(Path racine, Path travail) throws IOException {
        octetsDuTexte();
        incomplet();
        entete();
        lignesDuModule();
        requetes();
        lecturesEtEcritures();
        badge();
        types();
        coherence();
        chemins();
        plafonds();
        fonctionsSeules();
        fichiers(travail);
        deuxLectures(racine);
    }

    // ------------------------------------------------------------------ les octets et les lignes

    private static void octetsDuTexte() {
        String bom = "manifeste.txt commence par une marque d'ordre d'octets (BOM) : le compilateur n'en ecrit pas";
        String ascii = " ; le manifeste est en ASCII imprimable, avec tabulations et fins de ligne LF";
        List<Cas> l = new ArrayList<>();
        l.add(new Cas("le manifeste complet, tel quel", COMPLET, null));
        l.add(new Cas("vide", new byte[0], "manifeste.txt ne finit pas par une fin de ligne"));
        l.add(new Cas("une marque d'ordre d'octets devant", devant(new int[] {0xEF, 0xBB, 0xBF}, COMPLET), bom));
        l.add(new Cas("la marque seule", octets(0xEF, 0xBB, 0xBF), bom));
        l.add(new Cas("0xEF seul", octets(0xEF), "manifeste.txt : octet 0xEF a l'octet 0" + ascii));
        l.add(new Cas("0xEF 0xBB", octets(0xEF, 0xBB), "manifeste.txt : octet 0xEF a l'octet 0" + ascii));
        l.add(new Cas("0xEF 0xBB A", octets(0xEF, 0xBB, 0x41), "manifeste.txt : octet 0xEF a l'octet 0" + ascii));
        l.add(new Cas("0xEF A 0xBF", octets(0xEF, 0x41, 0xBF), "manifeste.txt : octet 0xEF a l'octet 0" + ascii));
        l.add(new Cas("A 0xBB 0xBF", octets(0x41, 0xBB, 0xBF), "manifeste.txt : octet 0xBB a l'octet 1" + ascii));
        for (int b : new int[] {0x00, 0x08, 0x0B, 0x1F, 0x7F, 0x80, 0xC3, 0xFF}) {
            l.add(new Cas("l'octet " + Integer.toHexString(b) + " devant", devant(new int[] {b}, COMPLET),
                    "manifeste.txt : octet 0x" + String.format("%02X", b) + " a l'octet 0" + ascii));
        }
        // 0x20 et 0x7E, les deux bords de l'ASCII imprimable, passent ce contrôle : le refus est celui de la ligne 1.
        for (String s : new String[] {" ", "~"}) {
            l.add(new Cas("`" + s + "` devant", s + COMPLET, L + "1 : ce n'est pas le marqueur du compilateur"
                    + " (# langage:genere manifeste.txt)"));
        }
        jouer("LM01", "les octets d'un manifeste (vide, marque d'ordre, hors de 0x20 a 0x7E)", l);
    }

    /** Un manifeste coupé après chacune de ses lignes : toujours un refus de l'hôte, jamais une exception de Java. */
    private static void incomplet() {
        String[] lignes = COMPLET.split("\n");
        List<Cas> l = new ArrayList<>();
        String[] manque = {"format", "compilateur", "empreinte", "empreinte", "empreinte", "memoire"};
        for (int n = 1; n < lignes.length; n++) {
            String debut = Arrays.stream(lignes, 0, n).collect(Collectors.joining("\n", "", "\n"));
            String message = n <= manque.length ? "manifeste.txt incomplet : la ligne `" + manque[n - 1] + "` manque"
                    : n == 24 ? L + "24 : le role du badge dv_app_badge n'est pas le role applicatif suivi de _badge : le"
                            + " compilateur le nomme ainsi" : "manifeste.txt incomplet : la ligne `fin` manque";
            l.add(new Cas("coupe apres sa ligne " + n, debut, message));
            // Le même au format 1, sans badge : chaque boucle finit aussi à la dernière ligne.
            if (n > manque.length && n < 24) {
                l.add(new Cas("au format 1, coupe apres sa ligne " + n, dans(debut, "format\t2", "format\t1"),
                        "manifeste.txt incomplet : la ligne `fin` manque"));
            }
        }
        jouer("LM02", "un manifeste coupe apres chacune de ses lignes", l);
    }

    private static void entete() {
        String mal = " mal ecrite : 64 chiffres hexadecimaux en minuscules attendus";
        jouer("LM03", "les lignes format, empreinte et memoire", List.of(
                new Cas("formats", avec("format\t2", "formats\t2"), L + "2 : `format` attendu, `formats` trouve"),
                new Cas("source aucun", avec("source\t" + Z, "source\taucun"), L + "4 : empreinte de source" + mal),
                new Cas("module.wasm aucun", avec("module.wasm\t" + Z, "module.wasm\taucun"), L + "5 : empreinte de"
                        + " module.wasm" + mal),
                new Cas("63 chiffres", avec("schema.sql\t" + Z, "schema.sql\t" + Z.substring(1)), L + "6 : empreinte de"
                        + " schema.sql" + mal),
                new Cas("module.wasm a la place de source", avec("empreinte\tsource", "empreinte\tmodule"), L + "4 :"
                        + " l'empreinte de source attendue, celle de module trouvee"),
                new Cas("memoire aucune aucune", avec("memoire\t1\t1", "memoire\taucune\taucune"), L + "7 : pages de"
                        + " memoire mal ecrites : aucune et aucune"),
                new Cas("memoire 1 01", avec("memoire\t1\t1", "memoire\t1\t01"), L + "7 : pages de memoire mal ecrites :"
                        + " 1 et 01")));
    }

    private static void lignesDuModule() {
        String forme = "`export <nom> fonction <parametres> <resultats>` ou `export <nom> memoire` attendu";
        String genres = " : `-` ou i32 et i64 separes par des virgules";
        jouer("LM04", "les lignes import, export et route", List.of(
                new Cas("un import de genre i33", avec("refuser\tfonction\ti32\t-", "refuser\tfonction\ti33\t-"), L + "8 :"
                        + " genres mal ecrits (i33)" + genres),
                new Cas("un resultat de genre f64", avec("i32,i32\ti32\nimport", "i32,i32\tf64\nimport"), L + "9 : genres"
                        + " mal ecrits (f64)" + genres),
                new Cas("un export de genre vide au milieu", avec("export\tGET /notes\tfonction\t-\ti32,i32",
                        "export\tGET /notes\tfonction\t-\ti32,,i32"), L + "14 : genres mal ecrits (i32,,i32)" + genres),
                new Cas("un export memoire de quatre champs", avec("memoire\tmemoire\n", "memoire\tmemoire\ti32\n"), L
                        + "16 : " + forme),
                new Cas("un export fonction de quatre champs", avec("reserver\tfonction\ti32\ti32\n",
                        "reserver\tfonction\ti32\n"), L + "15 : " + forme),
                new Cas("un export de genre globale, a cinq champs", avec("reserver\tfonction\t", "reserver\tglobale\t"), L
                        + "15 : " + forme),
                new Cas("un parametre sans deux-points", avec("title:Text<1..200>,public:Bool\tRef", "title\tRef"), L
                        + "17 : parametre mal ecrit (title) : nom:Type attendu"),
                new Cas("un parametre sans nom", avec("title:Text<1..200>,public:Bool\tRef", ":Bool\tRef"), L + "17 :"
                        + " parametre mal ecrit (:Bool) : nom:Type attendu")));
    }

    // ------------------------------------------------------------------ requête, lecture, ecriture

    private static String requete(String colonnes, int bloc, String noms) {
        return "requete\tNote.all\tNote\t100\t" + bloc + "\t" + colonnes + "\tSELECT " + noms
                + " FROM \"public\".\"Note\" ORDER BY \"id\"\n";
    }

    /** `id:Id` et n - 1 colonnes `Bool`. */
    private static String desColonnes(int n) {
        return "id:Id" + IntStream.range(1, n).mapToObj(k -> ",c" + k + ":Bool").collect(Collectors.joining());
    }

    private static void requetes() {
        String nom = " : un identifiant du langage attendu";
        String colonnes = "id:Id,public:Bool";
        String bloc = "bloc de 17 octets pour Note.all : ses colonnes en font ";
        jouer("LM05", "la ligne requete", List.of(
                // le nom d'une requête suit sa table. Deux requêtes de même nom sont donc de la même table.
                new Cas("la requete Note.all d'une autre table", avec("requete\tNote.all\tNote\t", "requete\tNote.all\tShare\t"), L
                        + "20 : requete Note.all : le compilateur ne nomme la lecture de Share que Share.all"),
                new Cas("une table mal nommee", avec("requete\tNote.all\tNote\t", "requete\tNo-te.all\tNo-te\t"), L
                        + "20 : table mal ecrite (No-te)" + nom),
                new Cas("un bloc en hexadecimal", avec("\t17\t" + colonnes, "\t0x11\t" + colonnes), L + "20 : bloc de 0x11"
                        + " octets pour Note.all : ses colonnes en font 17"),
                new Cas("une colonne sans deux-points", avec(colonnes, "id:Id,public"), L + "20 : colonne mal ecrite"
                        + " (public) : nom:Type attendu"),
                new Cas("une colonne sans nom", avec(colonnes, "id:Id,:Bool"), L + "20 : colonne mal ecrite (:Bool) :"
                        + " nom:Type attendu"),
                new Cas("une colonne mal nommee", avec(colonnes, "id:Id,pub-lic:Bool"), L + "20 : colonne mal ecrite"
                        + " (pub-lic:Bool) : nom:Type attendu"),
                new Cas("une colonne List<Note>", avec(colonnes, "id:Id,public:List<Note>"), L + "20 : type de colonne"
                        + " inconnu (List<Note>) : Id, Ref<Table>, Int, Int<a..b>, Bool, Text<a..b> ou Email"),
                new Cas("2001 colonnes", avec(colonnes, desColonnes(2001)), L + "20 : 2001 colonnes : bien plus que ce"
                        + " qu'une table du compilateur peut avoir"),
                new Cas("2000 colonnes (le refus est celui du bloc)", avec(colonnes, desColonnes(2000)), L + "20 : " + bloc
                        + "2015")));
        // Un texte de colonne au plus grand que la mémoire au plafond de l'hôte (256 pages de 65 536 octets), puis les
        // lignes d'une lecture : 100 fois (le bloc plus 4 octets par caractère). Un Int n'a pas cette borne.
        String noms = "\"id\", \"t\"";
        String trop = " octets, plus que la memoire au plafond de l'hote (256 pages)";
        jouer("LM06", "la place des lignes d'une lecture", List.of(
                new Cas("un texte de 16 777 217 caracteres", avec(REQUETE, requete("id:Id,t:Text<0..16777217>", 24, noms)),
                        L + "20 : texte de 16777217 caracteres au plus : la memoire au plafond de l'hote ne le tiendrait"
                                + " pas"),
                new Cas("un texte de 16 777 216 caracteres (le refus est celui des lignes)", avec(REQUETE,
                        requete("id:Id,t:Text<0..16777216>", 24, noms)), L + "20 : les lignes de Note.all peuvent"
                        + " demander 6710888800" + trop),
                new Cas("un Int<0..99999999>", avec(REQUETE, requete("id:Id,t:Int<0..99999999>", 24, noms)), null),
                new Cas("16 777 600 octets", avec(REQUETE, requete("id:Id,t:Text<0..41938>", 24, noms)), L + "20 : les"
                        + " lignes de Note.all peuvent demander 16777600" + trop),
                new Cas("16 777 200 octets, 256 pages", avec(REQUETE, requete("id:Id,t:Text<0..41937>", 24, noms),
                        "memoire\t1\t1", "memoire\t256\t256"), null)));
    }

    private static void lecturesEtEcritures() {
        String lecture = "lecture\tGET /notes\tNote.all\tconnecte\n";
        String nom = " : un identifiant du langage attendu";
        jouer("LM07", "les lignes lecture et ecriture, une a une", List.of(
                new Cas("lecture en double", avec(lecture, lecture + lecture), L + "22 : lecture de GET /notes en double"),
                new Cas("ecriture en double", avec(CREATION, CREATION + CREATION), L + "23 : ecriture de POST /notes en"
                        + " double"),
                new Cas("l'ecriture No-te.create", avec("\tNote.create\tid", "\tNo-te.create\tid"), L + "22 : ecriture"
                        + " No-te.create : le compilateur ne nomme une ecriture que <Table>.create, <Table>.update ou"
                        + " <Table>.delete"),
                new Cas("l'ecriture sans point", avec("\tNote.create\tid", "\tcreate\tid"), L + "22 : ecriture create : le"
                        + " compilateur ne nomme une ecriture que <Table>.create, <Table>.update ou"
                        + " <Table>.delete"),
                new Cas("une colonne de me mal nommee", avec("\tauthor\t2252", "\taut-hor\t2252"), L + "22 : colonne de me"
                        + " mal ecrite (aut-hor)" + nom),
                new Cas("la cle parmi les colonnes de me", avec("\tauthor\t2252", "\tid,title,public,author\t2252"), L
                        + "22 : l'ecriture Note.create lie 4 colonne(s) a l'utilisateur, plus que ses colonnes hors de la"
                        + " cle"),
                new Cas("un plafond du corps en hexadecimal", avec("\tauthor\t2252", "\tauthor\t0x8CC"), L + "22 : plafond"
                        + " du corps de 0x8CC octets pour Note.create : un nombre decimal, au plus la memoire au plafond de"
                        + " l'hote (256 pages)"),
                new Cas("un plafond du corps de 16 777 217 octets", avec("\tauthor\t2252", "\tauthor\t16777217"), L
                        + "22 : plafond du corps de 16777217 octets pour Note.create : un nombre decimal, au plus la"
                        + " memoire au plafond de l'hote (256 pages)"),
                // Au plafond exactement, la ligne se lit ; le refus est celui du plafond que l'hôte refait.
                new Cas("un plafond du corps de 16 777 216 octets", avec("\tauthor\t2252", "\tauthor\t16777216"), I
                        + "le plafond du corps de POST /notes est de 16777216 octets, ses parametres en donnent 2252"
                        + " (l'hote le refait)"),
                // Deux colonnes de me, dans l'ordre, puis dans l'autre.
                new Cas("deux colonnes de me", avec(deuxDeMoi("author,editor")), null),
                new Cas("deux colonnes de me, dans l'autre ordre", avec(deuxDeMoi("editor,author")), L + "22 : les colonnes"
                        + " de me (editor,author) ne sont pas les dernieres colonnes de l'ecriture Note.create, dans le"
                        + " meme ordre, de type Ref<User>")));
    }

    private static String[] deuxDeMoi(String moi) {
        return new String[] {CREATION, CREATION.replace("author:Ref<User>\tauthor", "author:Ref<User>,editor:Ref<User>\t"
                + moi).replace("\"author\")", "\"author\", \"editor\")").replace("?, ?)", "?, ?, ?)")};
    }

    // ------------------------------------------------------------------ badge et rôle

    private static String leBadge(String table, String cle, String login, String secret, String bornes, String session,
            String inactivite, String essais, String fenetre, String role) {
        return "badge\t" + String.join("\t", table, cle, login, secret, bornes, session, inactivite, essais, fenetre, role)
                + "\n";
    }

    private static Cas duree(String session, String inactivite, String essais, String fenetre, boolean admis) {
        return new Cas("session " + session + ", inactivite " + inactivite + ", essais " + essais + ", fenetre " + fenetre,
                avec(BADGE, leBadge("User", "id", "email", "password", "Text<12..200>", session, inactivite, essais,
                        fenetre, "dv_app_badge")), admis ? null : L + "24 : duree, inactivite, essais ou fenetre du badge"
                        + " hors des bornes du compilateur (session de 1 min a 24 h, inactivite de 1 min a la session, 1 a"
                        + " 20 essais, par minute ou par heure)");
    }

    private static Cas motDePasse(String bornes, boolean admis) {
        return new Cas(bornes, avec("Text<12..200>", bornes), admis ? null : L + "24 : bornes du mot de passe " + bornes
                + " : Text<a..b> attendu, de 1 a 200 caracteres");
    }

    private static void badge() {
        String nom = " : un identifiant du langage attendu";
        String distinctes = L + "24 : la cle, l'identifiant et le secret du badge ne sont pas trois colonnes distinctes";
        jouer("LM08", "la ligne badge : table, colonnes, role", List.of(
                new Cas("la table Note", avec("badge\tUser", "badge\tNote"), L + "24 : badge sur la table Note : le"
                        + " compilateur ne l'ecrit que sur User"),
                new Cas("la cle mal nommee", avec("\tid\temail\t", "\ti-d\temail\t"), L + "24 : colonne du badge mal ecrite"
                        + " (i-d)" + nom),
                new Cas("l'identifiant mal nomme", avec("\tid\temail\t", "\tid\te-mail\t"), L + "24 : colonne du badge mal"
                        + " ecrite (e-mail)" + nom),
                new Cas("le secret mal nomme", avec("\tpassword\t", "\tpass-word\t"), L + "24 : colonne du badge mal"
                        + " ecrite (pass-word)" + nom),
                new Cas("la cle et l'identifiant confondus", avec("\tid\temail\t", "\temail\temail\t"), distinctes),
                new Cas("la cle et le secret confondus", avec("\tpassword\t", "\tid\t"), distinctes),
                new Cas("l'identifiant et le secret confondus", avec("\tpassword\t", "\temail\t"), distinctes),
                new Cas("un role du badge mal nomme", avec("\tdv_app_badge", "\tdv-app_badge"), L + "24 : role du badge"
                        + " dv-app_badge" + nom),
                new Cas("un autre role du badge", avec("\tdv_app_badge", "\tdv_app_badges"), L + "24 : le role du badge"
                        + " dv_app_badges n'est pas le role applicatif suivi de _badge : le compilateur le nomme ainsi"),
                new Cas("un role du badge null_badge, sans ligne role", avec("\tdv_app_badge", "\tnull_badge",
                        "role\tdv_app\n", ""), L + "24 : le role du badge null_badge n'est pas le role applicatif suivi de"
                        + " _badge : le compilateur le nomme ainsi"),
                new Cas("le role dv-app", avec("role\tdv_app\n", "role\tdv-app\n"), L + "25 : role dv-app : le compilateur"
                        + " n'ecrit qu'un identifiant du langage, ni pg_... ni postgres, public ou none"),
                // aucune route n'écrit dans la table du badge.
                new Cas("une route qui cree dans la table du badge", avec("route\tPOST /notes\ttitle:Text<1..200>,"
                        + "public:Bool\tRef<Note>", "route\tPOST /notes\ttitle:Text<1..200>,public:Bool\tRef<User>",
                        CREATION, CREATION.replace("Note", "User")), L + "24 : l'ecriture de POST /notes touche la table du"
                        + " badge User : seul l'hote y ecrit (un compte, un rehachage), jamais une route"),
                new Cas("une route qui supprime dans la table du badge", avec(SUPPRESSION, SUPPRESSION.replace("Note",
                        "User")), L + "24 : l'ecriture de DELETE /notes touche la table du badge User : seul l'hote y ecrit"
                        + " (un compte, un rehachage), jamais une route")));
        jouer("LM09", "la ligne badge : les bornes du mot de passe", List.of(
                motDePasse("Text<1..200>", true), motDePasse("Text<12..12>", true), motDePasse("Text<0..200>", false),
                motDePasse("Text<-1..200>", false), motDePasse("Text<13..12>", false), motDePasse("Text<12..201>", false),
                motDePasse("Int<12..200>", false), motDePasse("Email", false), motDePasse("Text<12..>", false),
                motDePasse("Text<9999999999999999999..200>", false), motDePasse("Text<12..9999999999999999999>", false)));
        jouer("LM10", "la ligne badge : session, inactivite, essais, fenetre, a chaque borne", List.of(
                duree("60000", "60000", "1", "60000", true), duree("86400000", "86400000", "20", "3600000", true),
                duree("59999", "59999", "5", "60000", false), duree("86400001", "60000", "5", "60000", false),
                duree("60000", "59999", "5", "60000", false), duree("60000", "60001", "5", "60000", false),
                // une session trop courte, son inactivité permise. Elle est aussi plus longue que la session.
                duree("59999", "60000", "5", "60000", false),
                duree("60000", "60000", "0", "60000", false), duree("60000", "60000", "21", "60000", false),
                duree("60000", "60000", "5", "59999", false), duree("60000", "60000", "5", "3600001", false)));
        List<Cas> l = new ArrayList<>();
        String[] nombres = {"43200000", "900000", "5", "60000"};
        for (int k = 0; k < nombres.length; k++) {
            for (String faux : new String[] {"0x1" + k, "0" + nombres[k], "-" + nombres[k], "1000000000"}) {
                String[] n = nombres.clone();
                n[k] = faux;
                l.add(new Cas("le nombre " + (k + 1) + " ecrit " + faux, avec(BADGE, leBadge("User", "id", "email",
                        "password", "Text<12..200>", n[0], n[1], n[2], n[3], "dv_app_badge")), L + "24 : nombre du badge mal"
                        + " ecrit (" + faux + ") : un nombre decimal attendu"));
            }
        }
        jouer("LM11", "la ligne badge : les quatre nombres, en decimal, neuf chiffres au plus", l);
    }

    // ------------------------------------------------------------------ les types lus

    /** Ce que la lecture rend pour chaque type, champ par champ : genre, borné ou non, bornes, texte écrit. */
    private static void types() {
        List<String> fautes = new ArrayList<>();
        long bas = Long.MIN_VALUE;
        long haut = Long.MAX_VALUE;
        try {
            Hote.Manifeste m = Hote.lireLeManifeste(avec(REQUETE, requete("id:Id,a:Ref<User>,b:Int,c:Int<-5..7>,d:Bool,"
                    + "e:Text<0..9>,f:Email", 65, "\"id\", \"a\", \"b\", \"c\", \"d\", \"e\", \"f\"")).getBytes(
                            StandardCharsets.US_ASCII));
            egal(fautes, "les colonnes", m.requetes().get(0).colonnes(), List.of(
                    new Hote.Colonne("id", new Hote.TypeDeColonne('U', false, 0, 0, "Id")),
                    new Hote.Colonne("a", new Hote.TypeDeColonne('U', false, 0, 0, "Ref<User>")),
                    new Hote.Colonne("b", new Hote.TypeDeColonne('I', false, bas, haut, "Int")),
                    new Hote.Colonne("c", new Hote.TypeDeColonne('I', true, -5, 7, "Int<-5..7>")),
                    new Hote.Colonne("d", new Hote.TypeDeColonne('B', false, 0, 1, "Bool")),
                    new Hote.Colonne("e", new Hote.TypeDeColonne('T', true, 0, 9, "Text<0..9>")),
                    new Hote.Colonne("f", new Hote.TypeDeColonne('T', true, 3, 254, "Email"))));
            // La place des lignes et le plus long que la base peut envoyer, à la main : bloc 16 + 16 + 8 + 8 + 1 + 8 + 8 = 65,
            // textes 4 x 9 et 4 x 254 ; par ligne 36 + 36 + 20 + 20 + 1 + 36 + 1016 = 1165 octets.
            egal(fautes, "octetsMax", m.requetes().get(0).octetsMax(), 111_700L);
            egal(fautes, "octetsDeLaReponse", m.requetes().get(0).octetsDeLaReponse(), 1165L * 101);
            Hote.Route p = m.routes().get("POST /notes");
            egal(fautes, "les parametres de POST /notes", p.parametres(), List.of(
                    new Hote.Parametre("title", new Hote.TypeDeRoute('T', true, 1, 200, "Text<1..200>")),
                    new Hote.Parametre("public", new Hote.TypeDeRoute('B', false, 0, 1, "Bool"))));
            egal(fautes, "le resultat de POST /notes", p.resultat(), new Hote.TypeDeRoute('R', false, 0, 0, "Ref<Note>"));
            egal(fautes, "le resultat de GET /notes", m.routes().get("GET /notes").resultat(), new Hote.TypeDeRoute('L',
                    false, 0, 0, "List<Note>"));
            m = Hote.lireLeManifeste(avec("title:Text<1..200>,public:Bool\tRef<Note>", "a:Int,b:Int<5..5>\tRef<Note>",
                    "\t-\tList<Note>", "\t-\tText").getBytes(StandardCharsets.US_ASCII));
            egal(fautes, "les parametres Int et Int<5..5>", m.routes().get("POST /notes").parametres(), List.of(
                    new Hote.Parametre("a", new Hote.TypeDeRoute('I', false, bas, haut, "Int")),
                    new Hote.Parametre("b", new Hote.TypeDeRoute('I', true, 5, 5, "Int<5..5>"))));
            egal(fautes, "le resultat Text", m.routes().get("GET /notes").resultat(), new Hote.TypeDeRoute('T', false, 0,
                    haut, "Text"));
            Hote.Badge b = m.badge();
            egal(fautes, "le badge", b, new Hote.Badge("User", "id", "email", "password", 12, 200, 43_200_000, 900_000, 5,
                    60_000, "dv_app_badge"));
        } catch (Hote.Refuse | RuntimeException e) {
            fautes.add("refuse : " + e);
        }
        EssaisHote.ligne(fautes.isEmpty(), "LM12", GROUPE, "ce que la lecture rend, champ par champ : les sept types de"
                + " colonne, les six types de route, la place des lignes et celle de la reponse de la base, le badge"
                + (fautes.isEmpty() ? "" : " ; FAUTES : " + fautes));
    }

    private static void egal(List<String> fautes, String quoi, Object vu, Object attendu) {
        if (!attendu.equals(vu)) {
            fautes.add(quoi + " : " + vu + ", attendu : " + attendu);
        }
    }

    // ------------------------------------------------------------------ la cohérence

    /** Un module sans base, au format 1 : `GET /un`, qui rend `resultat` et reçoit `parametres`, et ces lignes-là. */
    private static String simple(String memoire, String imports, String exports, String parametres, String resultat) {
        return "# langage:genere manifeste.txt\nformat\t1\ncompilateur\tetape-1\nempreinte\tsource\t" + Z
                + "\nempreinte\tmodule.wasm\t" + Z + "\nempreinte\tschema.sql\taucun\nmemoire\t" + memoire + "\n" + imports
                + exports + "route\tGET /un\t" + parametres + "\t" + resultat + "\tanonyme\nfin\n";
    }

    private static void coherence() {
        String un = "export\tGET /un\tfonction\t-\ti64\n";
        String reserver = "export\treserver\tfonction\ti32\ti32\n";
        String memoire = "export\tmemoire\tmemoire\n";
        String refuser = "import\thote\trefuser\tfonction\ti32\t-\n";
        String recoit = I + "une route recoit un texte, reserver et memoire doivent etre exportes";
        String rend = I + "une route rend un texte, ou reserver est exportee, et la memoire ne l'est pas";
        String texte = "export\tGET /un\tfonction\ti32,i32\ti64\n";
        jouer("LM13", "la memoire, reserver et les textes d'un module sans base", List.of(
                new Cas("une route seule", simple("aucune", "", un, "-", "Int"), null),
                new Cas("la memoire exportee, memoire aucune", simple("aucune", "", un + memoire, "-", "Int"),
                        "manifeste.txt : memoire exportee, mais `memoire aucune`"),
                new Cas("un texte recu, sans reserver ni memoire", simple("1\t1", "", texte, "a:Text<0..5>", "Int"),
                        recoit),
                new Cas("un texte recu, sans reserver", simple("1\t1", "", texte + memoire, "a:Text<0..5>", "Int"),
                        recoit),
                new Cas("un texte recu, sans la memoire", simple("1\t1", "", texte + reserver, "a:Text<0..5>", "Int"),
                        recoit),
                new Cas("un texte recu, les deux", simple("1\t1", "", texte + reserver + memoire, "a:Text<0..5>", "Int"),
                        null),
                new Cas("un texte rendu, sans la memoire", simple("1\t1", "", "export\tGET /un\tfonction\t-\ti32,i32\n",
                        "-", "Text"), rend),
                new Cas("un texte rendu, avec", simple("1\t1", "", "export\tGET /un\tfonction\t-\ti32,i32\n" + memoire,
                        "-", "Text"), null),
                new Cas("reserver sans la memoire", simple("1\t1", "", un + reserver, "-", "Int"), rend)));

        String fin = " ; l'hote ne fournit que hote.refuser, de type (i32) -> (), la lecture d'une table dont le manifeste"
                + " donne la requete, hote.<Table>.all, de type (i32, i32) -> (i32), et l'ecriture d'une table dont le"
                + " manifeste donne la ligne ecriture, hote.<Table>.create, .update ou .delete, du type que donnent ses"
                + " colonnes";
        String all = "import\thote\tNote.all\tfonction\ti32,i32\ti32\n";
        String create = "import\thote\tNote.create\tfonction\ti32,i32,i32\ti64,i64\n";
        jouer("LM14", "les imports : seuls ceux de hote, du type attendu, les lectures d'abord", List.of(
                new Cas("autre.refuser", simple("aucune", refuser.replace("hote", "autre"), un, "-", "Int"), "import"
                        + " inconnu de l'hote : autre.refuser : fonction (i32) -> ()" + fin),
                new Cas("hote.accepter, du type de refuser", simple("aucune", refuser.replace("refuser", "accepter"), un,
                        "-", "Int"), "import inconnu de l'hote : hote.accepter : fonction (i32) -> ()" + fin),
                new Cas("autre.Note.all", avec("hote\tNote.all", "autre\tNote.all"), "import inconnu de l'hote :"
                        + " autre.Note.all : fonction (i32, i32) -> (i32)" + fin),
                new Cas("autre.Note.create", avec("hote\tNote.create", "autre\tNote.create"), "import inconnu de l'hote :"
                        + " autre.Note.create : fonction (i32, i32, i32) -> (i64, i64)" + fin),
                new Cas("une lecture apres une ecriture", avec(all + create, create + all), I + "l'import de lecture"
                        + " Note.all vient apres un import d'ecriture : le compilateur importe les lectures d'abord")));

        String deux = "manifeste.txt : requete en double : ";
        jouer("LM15", "les requetes, les lectures et les ecritures, entre elles et avec les routes", List.of(
                new Cas("deux fois la requete Note.all", avec(REQUETE, REQUETE + REQUETE), deux + "Note.all"),
                new Cas("les tables Note et NOTE", avec(REQUETE, REQUETE + REQUETE.replace("Note", "NOTE")), deux
                        + "NOTE.all"),
                new Cas("deux ecritures du meme import", avec("route\tGET /notes", "route\tPOST /n2\ttitle:Text<1..200>,"
                        + "public:Bool\tRef<Note>\tconnecte\nroute\tGET /notes", CREATION, CREATION
                        + CREATION.replace("POST /notes", "POST /n2")), "manifeste.txt : deux lignes ecriture de l'import"
                        + " Note.create : le compilateur n'ecrit qu'une route qui cree, une qui modifie et une qui supprime, par table"
                        + " (X001)"),
                // Les routes DELETE puis POST, les lignes ecriture (et les imports) POST puis DELETE.
                new Cas("les ecritures dans un autre ordre que leurs routes", avec("route\tPOST /notes\ttitle:Text<1..200>,"
                        + "public:Bool\tRef<Note>\tconnecte\nroute\tDELETE /notes\tid:Ref<Note>\tRef<Note>\tconnecte\n",
                        "route\tDELETE /notes\tid:Ref<Note>\tRef<Note>\tconnecte\nroute\tPOST /notes\ttitle:Text<1..200>,"
                        + "public:Bool\tRef<Note>\tconnecte\n"), I + "les lignes ecriture (POST /notes, DELETE /notes) ne"
                        + " sont pas celles des routes qui ecrivent, dans leur ordre (DELETE /notes, POST /notes)"),
                new Cas("une ligne lecture d'une route qui rend Int", avec("export\tGET /notes\tfonction\t-\ti32,i32",
                        "export\tGET /notes\tfonction\t-\ti64", "\t-\tList<Note>", "\t-\tInt"), I + "la route GET /notes ()"
                        + " -> Int a une ligne lecture, et elle ne rend pas les lignes d'une table"),
                new Cas("la lecture d'une requete absente", avec("lecture\tGET /notes\tNote.all",
                        "lecture\tGET /notes\tShare.all"), I + "la lecture de GET /notes nomme la requete Share.all, absente"
                        + " du manifeste"),
                new Cas("une ligne lecture d'une route absente", avec("lecture\tGET /notes\tNote.all\tconnecte\n",
                        "lecture\tGET /notes\tNote.all\tconnecte\nlecture\tGET /n2\tNote.all\tconnecte\n"), I + "les lignes"
                        + " lecture (GET /notes, GET /n2) ne sont pas celles des routes qui lisent, dans leur ordre (GET"
                        + " /notes)"),
                new Cas("une requete que rien ne lit", avec(all, all + all.replace("Note", "Share"), REQUETE, REQUETE
                        + REQUETE.replace("Note", "Share")), I + "la requete Share.all n'est lue par aucune route")));

        String sansBase = simple("1\t1", refuser, un + reserver + memoire, "-", "Int");
        String avecBadge = dans(sansBase, "format\t1", "format\t2", "schema.sql\taucun", "schema.sql\t" + Z, "fin\n", BADGE
                + "role\tdv_app\nfin\n");
        String lit = dans(simple("1\t1", "import\thote\tNote.all\tfonction\ti32,i32\ti32\n", "export\tGET /un\tfonction\t-"
                + "\ti32,i32\n" + memoire, "-", "List<Note>"), "schema.sql\taucun", "schema.sql\t" + Z, "fin\n", REQUETE
                + "lecture\tGET /un\tNote.all\tanonyme\nrole\tdv_app\nfin\n");
        jouer("LM16", "le schema, le role et la memoire de ce qui touche la base", List.of(
                new Cas("un badge, sans lecture ni ecriture", avecBadge, null),
                new Cas("un badge sans schema", dans(avecBadge, "schema.sql\t" + Z, "schema.sql\taucun"), I + "une ligne"
                        + " badge, et le manifeste ne donne pas l'empreinte de schema.sql"),
                new Cas("une lecture", lit, null),
                new Cas("une lecture sans schema", dans(lit, "schema.sql\t" + Z, "schema.sql\taucun"), I + "une route lit"
                        + " une table, et le manifeste ne donne pas l'empreinte de schema.sql"),
                new Cas("une lecture sans la memoire exportee", dans(lit, memoire, ""), I + "une route lit une table, et la"
                        + " memoire n'est pas exportee"),
                new Cas("un role, sans lecture, ecriture ni badge", dans(sansBase, "fin\n", "role\tdv_app\nfin\n"), I
                        + "une ligne role, et aucune route ne lit une table ni n'y ecrit"),
                // la route qui lit n'a pas d'export HTTP, l'autre en a un ; le module est admis.
                new Cas("une lecture anonyme, a cote d'une route servie en HTTP", dans(lit, "import\thote\tNote.all",
                        refuser + "import\thote\tNote.all", memoire, "export\tGET /deux\tfonction\t-\ti64\n" + reserver
                        + "export\thttp GET /deux\tfonction\ti32,i32\ti32,i32\n" + memoire, "requete\t",
                        "route\tGET /deux\t-\tInt\tanonyme\nrequete\t"), null)));
        jouer("LM17", "une route qui ecrit, sans reserver", List.of(
                new Cas("DELETE seule, la memoire exportee", dans(simple("1\t1", refuser + "import\thote\tNote.delete\t"
                        + "fonction\ti64,i64\ti64,i64\n", "export\tDELETE /notes\tfonction\ti32,i32\ti64,i64\n" + un
                        + memoire, "-", "Int"), "schema.sql\taucun", "schema.sql\t" + Z, "route\tGET /un", "route\tDELETE"
                        + " /notes\tid:Ref<Note>\tRef<Note>\tconnecte\nroute\tGET /un", "fin\n", SUPPRESSION
                        + "role\tdv_app\nfin\n"), I + "une route ecrit, reserver et memoire doivent etre exportes (le corps"
                        + " JSON y est place)")));
    }


    /** COMPLET, la clé de la suppression dans le chemin, comme le compilateur l'écrit pour `DELETE /notes/:id`. */
    private static final String CHEMIN = COMPLET.replace("DELETE /notes", "DELETE /notes/:id").replace("\t1070\t", "\t36\t");

    /** CHEMIN et une suppression de Share à cette adresse (nom de route), après ou avant celle de Note. */
    private static String deuxSuppressions(String route, String parametre, int plafond, boolean avant) {
        String i = "import\thote\tNote.delete\tfonction\ti64,i64\ti64,i64\n";
        String x = "export\tDELETE /notes/:id\tfonction\ti32,i32\ti64,i64\n";
        String r = "route\tDELETE /notes/:id\tid:Ref<Note>\tRef<Note>\tconnecte\n";
        String e = SUPPRESSION.replace("DELETE /notes", "DELETE /notes/:id").replace("\t1070\t", "\t36\t");
        String i2 = i.replace("Note", "Share");
        String x2 = x.replace("DELETE /notes/:id", route);
        String r2 = "route\t" + route + "\t" + parametre + ":Ref<Share>\tRef<Share>\tconnecte\n";
        String e2 = "ecriture\t" + route + "\tShare.delete\tid:Id\t-\t" + plafond + "\tDELETE FROM ONLY \"public\".\"Share\""
                + " WHERE \"id\" = ?\n";
        return avant ? dans(CHEMIN, i, i2 + i, x, x2 + x, r, r2 + r, e, e2 + e)
                : dans(CHEMIN, i, i + i2, x, x + x2, r, r + r2, e, e + e2);
    }

    /**
     * ce que l'hôte refait des refus du compilateur sur le paramètre de chemin d'une suppression, et qu'une adresse
     * n'atteint qu'une route.
     */
    private static void chemins() {
        String route = "route\tDELETE /notes/:id\tid:Ref<Note>";
        List<Cas> cas = new ArrayList<>(List.of(
                new Cas("DELETE /notes/:id, un uuid de 36 octets", CHEMIN, null),
                new Cas("le chemin nomme un autre parametre", dans(CHEMIN, route, route.replace("\tid:", "\tcle:")), I
                        + "le chemin de la route DELETE /notes/:id (cle: Ref<Note>) -> Ref<Note> ne nomme pas son parametre"),
                new Cas("le plafond d'un corps JSON (1070 octets)", dans(CHEMIN, "\t36\t", "\t1070\t"), I + "le plafond du"
                        + " corps de DELETE /notes/:id est de 1070 octets, ses parametres en donnent 36 (l'hote le refait)"),
                new Cas("le plafond d'un segment (36 octets), la cle dans le corps", avec("\t1070\t", "\t36\t"), I + "le"
                        + " plafond du corps de DELETE /notes est de 36 octets, ses parametres en donnent 1070 (l'hote le"
                        + " refait)")));
        for (String chemin : new String[] {"POST /notes/:id", "GET /:id", "GET /notes/:a/:b", "DELETE /:id", "DELETE /notes/:id/x",
            "DELETE /notes/:a/:b", "DELETE /notes/x:id", "DELETE /notes/:", "DELETE /notes/:1", "DELETE /notes//:id",
            "DELETE /notes/:id/", "DELETE /notes/::id"}) {
            cas.add(new Cas(chemin, dans(CHEMIN, route, route.replace("DELETE /notes/:id", chemin)), L + "18 : route "
                    + chemin + " : le compilateur n'ecrit un parametre de chemin (`:nom`) que dans une route DELETE ou PATCH, un seul,"
                    + " en dernier, apres un segment fixe, ou dans une route GET qui filtre par lui"));
        }
        String fin = " reconnaissent la meme adresse";
        cas.addAll(List.of(
                new Cas("DELETE /notes/x, apres DELETE /notes/:id", deuxSuppressions("DELETE /notes/x", "id", 1070, false), I
                        + "les routes DELETE /notes/:id et DELETE /notes/x" + fin),
                new Cas("DELETE /notes/x, avant DELETE /notes/:id", deuxSuppressions("DELETE /notes/x", "id", 1070, true), I
                        + "les routes DELETE /notes/:id et DELETE /notes/x" + fin),
                new Cas("DELETE /notes/:cle, apres DELETE /notes/:id", deuxSuppressions("DELETE /notes/:cle", "cle", 36,
                        false), I + "les routes DELETE /notes/:id et DELETE /notes/:cle" + fin),
                new Cas("DELETE /notes/x/:id, un segment de plus", deuxSuppressions("DELETE /notes/x/:id", "id", 36, false),
                        null),
                new Cas("DELETE /notes, un segment de moins", deuxSuppressions("DELETE /notes", "id", 1070, false), null),
                new Cas("DELETE /note/:id, un autre prefixe", deuxSuppressions("DELETE /note/:id", "id", 36, false), null)));
        jouer("LM23", "le parametre de chemin d'une suppression, et une adresse, une route", cas);
    }

    // ------------------------------------------------------------------ les plafonds, au bord

    private static String tables(int n, String forme, String fin) {
        return IntStream.range(0, n).mapToObj(k -> forme.replace("Note", "N" + k)).collect(Collectors.joining()) + fin;
    }

    private static void plafonds() {
        String imports = "manifeste.txt incoherent : les imports de lecture (Note.all) ne sont pas les requetes du"
                + " manifeste, une par import, dans leur ordre (";
        String lues = " tables lues, plus que le plafond de l'hote (15)";
        String ensemble = " ecriture(s), plus que le plafond de l'hote (15 imports de lecture et d'ecriture ensemble)";
        // Une création de titre abcd:Text<1..10750> : 2 + 1024 + (4 + 4 + 2 + 6 x 10750) = 65 536 octets, une page juste.
        String corps = simple("1\t1", "import\thote\trefuser\tfonction\ti32\t-\nimport\thote\tNote.create\tfonction\t"
                + "i32,i32\ti64,i64\n", "export\tPOST /notes\tfonction\ti32,i32\ti64,i64\nexport\tGET /un\tfonction\t-\ti64\n"
                + "export\treserver\tfonction\ti32\ti32\nexport\tmemoire\tmemoire\n", "-", "Int");
        String[] ecrit = {"schema.sql\taucun", "schema.sql\t" + Z, "route\tGET /un", "route\tPOST /notes\t"
                + "abcd:Text<1..10750>\tRef<Note>\tconnecte\nroute\tGET /un", "fin\n", "ecriture\tPOST /notes\tNote.create\t"
                + "id:Id,abcd:Text<1..10750>\t-\t65536\tINSERT INTO \"public\".\"Note\" (\"id\", \"abcd\") VALUES (?, ?)\n"
                + "role\tdv_app\nfin\n"};
        String juste = dans(corps, ecrit);
        // Une lecture de 100 x (24 + 4 x 4090) = 1 638 400 octets : 25 pages justes.
        String lignes = avec(REQUETE, requete("id:Id,t:Text<0..4090>", 24, "\"id\", \"t\""), "memoire\t1\t1",
                "memoire\t25\t25");
        jouer("LM18", "les plafonds, au bord : 15 tables, 15 imports, la memoire", List.of(
                new Cas("16 requetes", avec(REQUETE, tables(15, REQUETE, REQUETE)), "manifeste.txt : 16" + lues),
                // 15 requêtes et aucune écriture : le plafond passe, le refus est celui des imports.
                new Cas("15 requetes", dans(sansEcriture(), REQUETE, tables(14, REQUETE, REQUETE)), imports
                        + nomsDesTables(14) + "Note.all)"),
                new Cas("14 requetes et 2 ecritures", avec(REQUETE, tables(13, REQUETE, REQUETE)), "manifeste.txt : 14"
                        + " lecture(s) et 2" + ensemble),
                new Cas("13 requetes et 2 ecritures", avec(REQUETE, tables(12, REQUETE, REQUETE)), imports
                        + nomsDesTables(12) + "Note.all)"),
                new Cas("un corps de 65 536 octets, une page", juste, null),
                new Cas("un corps de 65 537 octets, une page", juste.replace("abcd", "abcde").replace("\t65536\t",
                        "\t65537\t"), I + "la memoire de 1 page(s) ne tient pas le corps JSON d'une route qui ecrit (65537"
                        + " octets au plus)"),
                new Cas("des lignes de 1 638 400 octets, 25 pages", lignes, null),
                new Cas("des lignes de 1 638 400 octets, 24 pages", dans(lignes, "memoire\t25\t25", "memoire\t24\t24"), I
                        + "la memoire de 24 page(s) ne tient pas les lignes de Note.all (1638400 octets au plus)")));
    }

    private static String nomsDesTables(int n) {
        return IntStream.range(0, n).mapToObj(k -> "N" + k + ".all, ").collect(Collectors.joining());
    }

    /** COMPLET sans ses deux routes qui écrivent, ni leurs lignes. */
    private static String sansEcriture() {
        return Arrays.stream(COMPLET.split("\n")).filter(x -> !x.contains("POST /notes") && !x.contains("DELETE /notes")
                && !x.contains("Note.create") && !x.contains("Note.delete")).collect(Collectors.joining("\n", "", "\n"));
    }

    // ------------------------------------------------------------------ deux fonctions, seules

    private static Hote.TypeDeRoute deRoute(String ecrit) {
        switch (ecrit) {
            case "Int":
                return new Hote.TypeDeRoute('I', false, Long.MIN_VALUE, Long.MAX_VALUE, ecrit);
            case "Bool":
                return new Hote.TypeDeRoute('B', false, 0, 1, ecrit);
            case "Text":
                return new Hote.TypeDeRoute('T', false, 0, Long.MAX_VALUE, ecrit);
            default:
                break;
        }
        if (ecrit.startsWith("Ref<")) {
            return new Hote.TypeDeRoute('R', false, 0, 0, ecrit);
        }
        String[] b = ecrit.substring(ecrit.indexOf('<') + 1, ecrit.length() - 1).split("\\.\\.");
        return new Hote.TypeDeRoute(ecrit.charAt(0), true, Long.parseLong(b[0]), Long.parseLong(b[1]), ecrit);
    }

    private static Hote.TypeDeColonne deColonne(String ecrit) {
        if (ecrit.equals("Id")) {
            return new Hote.TypeDeColonne('U', false, 0, 0, ecrit);
        }
        if (ecrit.equals("Email")) {
            return new Hote.TypeDeColonne('T', true, 3, 254, ecrit);
        }
        Hote.TypeDeRoute t = deRoute(ecrit);
        return new Hote.TypeDeColonne(t.genre() == 'R' ? 'U' : t.genre(), t.borne(), t.min(), t.max(), ecrit);
    }

    /**
     * Un `Int` sans bornes n'entre dans aucune colonne bornée, même aux bornes des 64 bits : c'est la règle du
     * compilateur (Resolveur.tientDans), à la lettre.
     */
    private static void fonctionsSeules() {
        String[] parametres = {"Int", "Int<0..9>", "Int<1..9>", "Int<0..8>", "Int<-1..9>", "Int<0..10>", "Int<2..4>", "Bool", "Text",
                "Text<3..254>", "Text<1..5>", "Text<2..4>", "Text<0..5>", "Text<1..6>", "Ref<Note>"};
        String toutes = "Int<" + Long.MIN_VALUE + ".." + Long.MAX_VALUE + ">";
        String[] colonnes = {"Int", "Int<0..9>", toutes, "Bool", "Text<1..5>", "Text<3..254>", "Email", "Id", "Ref<Note>",
                "Ref<User>"};
        List<String> attendues = List.of("Int dans Int", "Int<0..9> dans Int", "Int<1..9> dans Int", "Int<0..8> dans Int",
                "Int<-1..9> dans Int", "Int<0..10> dans Int", "Int<2..4> dans Int", "Int<0..9> dans Int<0..9>",
                "Int<1..9> dans Int<0..9>", "Int<0..8> dans Int<0..9>", "Int<2..4> dans Int<0..9>", "Int<0..9> dans "
                + toutes, "Int<1..9> dans " + toutes, "Int<0..8> dans " + toutes, "Int<-1..9> dans " + toutes,
                "Int<0..10> dans " + toutes, "Int<2..4> dans " + toutes, "Bool dans Bool", "Text<1..5> dans Text<1..5>", "Text<2..4> dans Text<1..5>",
                "Text<3..254> dans Text<3..254>", "Ref<Note> dans Ref<Note>");
        List<String> vues = new ArrayList<>();
        for (String c : colonnes) {
            for (String p : parametres) {
                if (Hote.tientDans(deRoute(p), deColonne(c))) {
                    vues.add(p + " dans " + c);
                }
            }
        }
        EssaisHote.ligne(vues.equals(attendues), "LM19", GROUPE, "le type d'un parametre tient dans celui d'une colonne"
                + " : " + vues.size() + " paires admises sur " + parametres.length * colonnes.length
                + (vues.equals(attendues) ? ", les seules attendues" : " ; vues : " + vues + " ; attendues : " + attendues));
        // Le texte d'une lecture ne se refait que d'une table qui a une colonne Id, et une seule.
        Hote.Colonne id = new Hote.Colonne("id", deColonne("Id"));
        Hote.Colonne n = new Hote.Colonne("n", deColonne("Int"));
        String une = Hote.requeteDeLecture("Note", List.of(n, id));
        String aucune = Hote.requeteDeLecture("Note", List.of(n));
        String deux = Hote.requeteDeLecture("Note", List.of(id, n, new Hote.Colonne("id2", deColonne("Id"))));
        boolean ok = "SELECT \"n\", \"id\" FROM \"public\".\"Note\" ORDER BY \"id\"".equals(une) && aucune == null
                && deux == null;
        EssaisHote.ligne(ok, "LM20", GROUPE, "le texte d'une lecture refait par l'hote : rendu avec une colonne Id, rien"
                + " sans elle, rien avec deux" + (ok ? "" : " ; vus : " + une + " ; " + aucune + " ; " + deux));
    }

    // ------------------------------------------------------------------ les fichiers

    private static String refusDuDossier(Path d) {
        try {
            Hote.charger(d, Hote.Options.parDefaut());
            return null;
        } catch (Hote.Refuse e) {
            return e.getMessage();
        } catch (RuntimeException e) {
            return "EXCEPTION " + e;
        }
    }

    /** Le manifeste est lu et contrôlé AVANT le module : ces dossiers n'en ont pas, ou n'en ont qu'un de trois octets. */
    private static void fichiers(Path travail) throws IOException {
        List<String> fautes = new ArrayList<>();
        Path d = travail.resolve("lm21");
        Files.createDirectories(d);
        Path m = d.resolve("manifeste.txt");
        egal(fautes, "un dossier absent", refusDuDossier(travail.resolve("lm21-absent")), "dossier du module absent :"
                + " lm21-absent");
        Path f = travail.resolve("lm21-fichier");
        Files.write(f, new byte[] {1});
        egal(fautes, "un fichier a la place du dossier", refusDuDossier(f), "dossier du module absent : lm21-fichier");
        // Au plafond (1 Mio), le fichier est lu en entier : le refus est celui de sa ligne 1 ; un octet de plus, celui du
        // plafond.
        int max = 1024 * 1024;
        byte[] o = new byte[max];
        Arrays.fill(o, (byte) 'a');
        o[max - 1] = '\n';
        Files.write(m, o);
        egal(fautes, "un manifeste de 1 Mio", refusDuDossier(d), L + "1 : ce n'est pas le marqueur du compilateur"
                + " (# langage:genere manifeste.txt)");
        Files.write(m, Arrays.copyOf(o, max + 1));
        egal(fautes, "un manifeste de 1 Mio et un octet", refusDuDossier(d), "manifeste.txt : 1048577 octets, plus que le"
                + " plafond de l'hote (1048576 octets)");
        // Le schéma nommé par le manifeste, absent du dossier.
        byte[] w = {1, 2, 3};
        Files.write(d.resolve("module.wasm"), w);
        Files.write(m, avec("module.wasm\t" + Z, "module.wasm\t" + EssaisHote.sha256(w)).getBytes(
                StandardCharsets.US_ASCII));
        egal(fautes, "schema.sql absent", refusDuDossier(d), "schema.sql absent du dossier, le manifeste en donne"
                + " l'empreinte");
        EssaisHote.ligne(fautes.isEmpty(), "LM21", GROUPE, "le dossier du module et ses fichiers : un dossier absent, un"
                + " fichier a sa place, un manifeste au plafond (lu en entier) et un octet au-dela, schema.sql absent"
                + (fautes.isEmpty() ? "" : " ; FAUTES : " + fautes));
    }

    /**
     * Lu dans le source : le chargement confronte au manifeste les DEUX lectures du module, celle de l'hôte puis celle
     * d'Endive. Aucun module ne les départage (c'est leur raison d'être deux) : retirer l'un des deux appels ne ferait
     * tomber aucun autre essai.
     */
    private static void deuxLectures(Path racine) throws IOException {
        String hote = Files.readString(racine.resolve("hote").resolve("Hote.java"), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        String attendu = "\n        confronter(parcourir(octets), m);\n        WasmModule lu = valider(octets);\n"
                + "        comparer(lu, m);\n";
        int p = hote.indexOf(attendu);
        boolean ok = p >= 0 && hote.indexOf(attendu, p + 1) < 0;
        EssaisHote.ligne(ok, "LM22", GROUPE, "lu dans le source : le chargement confronte au manifeste la lecture de l'hote,"
                + " puis celle d'Endive" + (ok ? "" : " ; les trois lignes attendues n'y sont pas, une fois"));
    }
}
