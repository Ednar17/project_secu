package langage.syntaxe;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import langage.Limites;
import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.diagnostic.Position;
import langage.lexique.AnalyseurLexical;
import langage.lexique.Jeton;
import langage.lexique.Jeton.Genre;
import langage.lexique.MotCle;
import langage.syntaxe.Arbre.Addition;
import langage.syntaxe.Arbre.Booleen;
import langage.syntaxe.Arbre.Calcul;
import langage.syntaxe.Arbre.Ceci;
import langage.syntaxe.Arbre.Champ;
import langage.syntaxe.Arbre.Chemin;
import langage.syntaxe.Arbre.Comparaison;
import langage.syntaxe.Arbre.ComparaisonDEntiers;
import langage.syntaxe.Arbre.Comparateur;
import langage.syntaxe.Arbre.Condition;
import langage.syntaxe.Arbre.Connecte;
import langage.syntaxe.Arbre.Creation;
import langage.syntaxe.Arbre.DeclBadge;
import langage.syntaxe.Arbre.DeclExtension;
import langage.syntaxe.Arbre.DeclRoute;
import langage.syntaxe.Arbre.DeclTable;
import langage.syntaxe.Arbre.DeclType;
import langage.syntaxe.Arbre.Declaration;
import langage.syntaxe.Arbre.Et;
import langage.syntaxe.Arbre.Existe;
import langage.syntaxe.Arbre.Expr;
import langage.syntaxe.Arbre.Jamais;
import langage.syntaxe.Arbre.Lecture;
import langage.syntaxe.Arbre.Filtre;
import langage.syntaxe.Arbre.LectureDeTable;
import langage.syntaxe.Arbre.Litteral;
import langage.syntaxe.Arbre.Membre;
import langage.syntaxe.Arbre.Moi;
import langage.syntaxe.Arbre.Non;
import langage.syntaxe.Arbre.Operation;
import langage.syntaxe.Arbre.Ou;
import langage.syntaxe.Arbre.Parametre;
import langage.syntaxe.Arbre.Programme;
import langage.syntaxe.Arbre.Regle;
import langage.syntaxe.Arbre.Segment;
import langage.syntaxe.Arbre.Soustraction;
import langage.syntaxe.Arbre.Modification;
import langage.syntaxe.Arbre.Suppression;
import langage.syntaxe.Arbre.Toujours;
import langage.syntaxe.Arbre.TypeBorne;
import langage.syntaxe.Arbre.TypeListe;
import langage.syntaxe.Arbre.TypeNomme;
import langage.syntaxe.Arbre.TypeRef;
import langage.syntaxe.Arbre.TypeSecret;
import langage.syntaxe.Arbre.TypeSyntaxe;
import langage.syntaxe.Arbre.Unicite;

/**
 * Analyse syntaxique par descente récursive, avec un jeton d'avance.
 *
 *   programme   = { declaration } declaration = "table" NOM "{" { champ | regle } "}" | "extend" NOM "{" { regle }
 *   "}" | "type" NOM "=" type | "route" METHODE CHEMIN [ "connected" ] [ "(" parametre { "," parametre } ")" ]
 *   "-&gt;" type "{" "return" calcul "}" parametre   = NOM ":" type calcul      = somme [ ( "==" | "!=" | "&lt;" |
 *   "&lt;=" | "&gt;" | "&gt;=") somme ] somme       = terme { ( "+" | "-") terme } terme       = ENTIER | NOM |
 *   NOM "." "all" "(" ")" | "(" calcul ")" champ       = NOM ":" type [ "personal" ] type        = NOM | "Ref"
 *   "&lt;" NOM "&gt;" | "List" "&lt;" NOM "&gt;" | "Secret" "&lt;" type "&gt;" | NOM "&lt;" borne ".." borne
 *   "&gt;" borne       = [ "-" ] ENTIER regle       = "access" ( "read" | "write" | "delete") "when" ( "never" |
 *   "always" | "connected" | ou)| "write" | "delete") "when" ( "never" | "always" | ou) ou          = et { "or" et
 *   } et          = non { "and" non } non         = "not" non | comparaison comparaison = primaire [ ( "==" |
 *   "!=") primaire ] primaire    = "(" ou ")" | "true" | "false" | "me" | "this" | "exists" NOM "(" condition {
 *   "," condition } ")" | NOM { "." NOM } condition   = NOM "==" primaire
 *
 * METHODE est un mot du contexte, pas un mot réservé : `GET` seulement ; `POST`, `PUT`, `PATCH` et `DELETE`
 * donnent X001, toute autre méthode P001. CHEMIN n'est lu que juste après la méthode (voir
 * AnalyseurLexical.cheminPermis) ; il l'est aussi juste après `route`, pour dire qu'il manque la méthode. Dans une
 * route, `me`, `this`, `exists`, `NOM.` suivi d'autre chose que `all()`, et les mots des étapes suivantes donnent
 * X001 ; les types et les noms sont contrôlés par le Resolveur.
 *
 * Reprise après erreur : une erreur est rapportée, puis on saute jusqu'à un
 * endroit sûr (le membre suivant d'une table, ou la déclaration suivante).
 * Chaque boucle vérifie qu'elle a avancé : un fichier piégé ne peut pas la bloquer.
 */
public final class AnalyseurSyntaxique {

    /** Sert seulement à remonter jusqu'au point de reprise ; l'erreur est déjà au journal. */
    private static final class Abandon extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Abandon() {
            super(null, null, false, false);
        }
    }

    private final String fichier;
    private final AnalyseurLexical lexer;
    private final Journal journal;

    private Jeton courant;
    /** Fin du dernier jeton consommé (ligne, colonne juste après lui) ; 0 tant que rien n'est consommé. */
    private int finLigne;
    private int finColonne;
    /** Nombre de jetons consommés : sert de garde de progression. */
    private long consommes;
    /** Profondeur d'imbrication en cours (expressions et types). */
    private int profondeur;

    public AnalyseurSyntaxique(String fichier, String texte, Journal journal) {
        this.fichier = fichier;
        this.lexer = new AnalyseurLexical(texte);
        this.journal = journal;
        this.courant = lexer.suivant();
    }

    public Programme analyser() {
        List<Declaration> declarations = new ArrayList<>();
        int nbTables = 0;
        while (courant.genre() != Genre.FIN && !journal.plein()) {
            long avant = consommes;
            try {
                Declaration d = declaration();
                if (declarations.size() >= Limites.MAX_DECLARATIONS) {
                    journal.erreur(Codes.TROP_D_ELEMENTS, d.pos(),
                            "Plus de " + Limites.MAX_DECLARATIONS + " déclarations dans un fichier. Découpe-le.");
                    break;
                }
                if (d instanceof DeclTable && ++nbTables > Limites.MAX_TABLES) {
                    // Dit une fois, à la première table de trop, et l'analyse s'arrête là.
                    journal.erreur(Codes.TROP_D_ELEMENTS, d.pos(), "Plus de " + Limites.MAX_TABLES + " tables dans un "
                            + "schéma. Il s'installe en une seule transaction, et un PostgreSQL aux réglages par "
                            + "défaut n'en installe pas beaucoup plus. Découpe le schéma.");
                    break;
                }
                declarations.add(d);
            } catch (Abandon a) {
                rattraperDeclaration();
            }
            if (consommes == avant) {
                avancer(); // garde de progression
            }
        }
        return new Programme(fichier, declarations);
    }

    // ------------------------------------------------------------------ déclarations

    private Declaration declaration() {
        profondeur = 0;
        if (courant.est(MotCle.TABLE)) {
            avancer();
            Jeton nom = attendreNom("le nom de la table");
            attendre(Genre.ACCOLADE_OUVRANTE, "`{` après le nom de la table");
            List<Champ> champs = new ArrayList<>();
            List<Regle> regles = new ArrayList<>();
            List<Unicite> unicites = new ArrayList<>();
            corps(nom, champs, regles, unicites);
            return new DeclTable(pos(nom), nom.texte(), champs, regles, unicites);
        }
        if (courant.est(MotCle.EXTEND)) {
            avancer();
            Jeton nom = attendreNom("le nom de la table à étendre");
            attendre(Genre.ACCOLADE_OUVRANTE, "`{` après le nom de la table");
            List<Regle> regles = new ArrayList<>();
            corps(nom, null, regles, null);
            return new DeclExtension(pos(nom), nom.texte(), regles);
        }
        if (courant.est(MotCle.TYPE)) {
            avancer();
            Jeton nom = attendreNom("le nom du type");
            attendre(Genre.EGAL, "`=` après le nom du type");
            TypeSyntaxe type = type();
            return new DeclType(pos(nom), nom.texte(), type);
        }
        if (courant.est(MotCle.ROUTE)) {
            return route();
        }
        if (courant.est(MotCle.BADGE)) {
            return badge();
        }
        if (estMotFutur()) {
            throw echecPasEncore();
        }
        throw echecIci(onTrouve("une déclaration : `table`, `type`, `extend`, `route` ou `badge`"));
    }

    // ------------------------------------------------------------------ le badge

    /** Les six entrées du bloc `badge`, dans leur ordre, pour les messages. */
    private static final String ENTREES_DU_BADGE = "six entrées, dans cet ordre : `table`, `login`, `secret`, `session`, "
            + "`idle`, `attempts`";

    /**
     * Les unités forment une liste fermée (`ms`, `s`, `min`, `h`) ; `per` est suivi de `minute` ou `hour`. Les noms,
     * les types et les bornes sont contrôlés par le Resolveur.
     */
    private DeclBadge badge() {
        Jeton mot = courant;
        avancer();
        Jeton accolade = courant;
        attendre(Genre.ACCOLADE_OUVRANTE, "`{` après `badge`");
        if (!courant.est(MotCle.TABLE)) {
            throw echec("`table: User`, la première entrée du bloc `badge` (" + ENTREES_DU_BADGE + ")");
        }
        avancer();
        attendre(Genre.DEUX_POINTS, "`:` après `table`");
        Jeton table = attendreNom("le nom de la table des comptes (`table: User`)");
        cleDuBadge("login");
        Jeton login = attendreNom("le champ `Email` de l'identifiant (`login: email`)");
        cleDuBadge("secret");
        Jeton secret = attendreNom("le champ `Secret` du mot de passe (`secret: password`)");
        Jeton session = cleDuBadge("session");
        long dureeDeSession = duree("la durée d'une session (`session: 12 h`)");
        Jeton inactivite = cleDuBadge("idle");
        long dureeDInactivite = duree("la durée d'inactivité (`idle: 15 min`)");
        Jeton essais = cleDuBadge("attempts");
        if (courant.genre() != Genre.ENTIER) {
            throw echec("le nombre d'essais de connexion (`attempts: 5 per minute`)");
        }
        long nombre = courant.valeur();
        avancer();
        if (courant.genre() != Genre.IDENT || !courant.texte().equals("per")) {
            throw echec("`per` après le nombre d'essais (`attempts: 5 per minute`)");
        }
        avancer();
        // Pas de `per second` : une fenêtre d'une seconde laisserait des centaines d'essais par minute.
        long fenetre = courant.genre() != Genre.IDENT ? 0 : courant.texte().equals("minute") ? 60_000L
                : courant.texte().equals("hour") ? 3_600_000L : 0;
        if (fenetre == 0) {
            throw echec("`minute` ou `hour` après `per`");
        }
        avancer();
        attendre(Genre.ACCOLADE_FERMANTE, "`}` pour fermer le bloc `badge` (ouvert ligne " + accolade.ligne() + ") : il a "
                + ENTREES_DU_BADGE);
        return new DeclBadge(pos(mot), pos(table), table.texte(), pos(login), login.texte(), pos(secret), secret.texte(),
                pos(session), dureeDeSession, pos(inactivite), dureeDInactivite, pos(essais), nombre, fenetre);
    }

    /** `cle:` dans le bloc `badge` : rend le jeton de la clé. */
    private Jeton cleDuBadge(String cle) {
        if (courant.genre() != Genre.IDENT || !courant.texte().equals(cle)) {
            throw echec("`" + cle + ":`, l'entrée suivante du bloc `badge` (" + ENTREES_DU_BADGE + ")");
        }
        Jeton j = courant;
        avancer();
        attendre(Genre.DEUX_POINTS, "`:` après `" + cle + "`");
        return j;
    }

    /** Une durée du bloc `badge` : un entier et son unité (`ms`, `s`, `min`, `h`), en millisecondes. */
    private long duree(String quoi) {
        if (courant.genre() != Genre.ENTIER) {
            throw echec(quoi);
        }
        long n = courant.valeur();
        String nombre = courant.texte();
        avancer();
        long unite = courant.genre() != Genre.IDENT ? 0 : courant.texte().equals("ms") ? 1 : courant.texte().equals("s")
                ? 1000L : courant.texte().equals("min") ? 60_000L : courant.texte().equals("h") ? 3_600_000L : 0;
        if (unite == 0) {
            throw echec("l'unité de " + Echappement.nom(nombre) + " : `ms`, `s`, `min` ou `h`");
        }
        avancer();
        return n > Long.MAX_VALUE / unite ? Long.MAX_VALUE : n * unite;
    }

    // ------------------------------------------------------------------ routes

    /** Les méthodes des étapes suivantes : X001. Toute autre méthode que celles-ci et `GET` : P001. */
    private static final Set<String> METHODES_PLUS_TARD = Set.of("PUT");
    private static final Set<String> METHODES_QUI_ECRIVENT = Set.of("POST", "PATCH", "DELETE");

    /** Nombre d'opérations (`+`, `-`, comparaisons) déjà lues dans le corps de la route en cours. */
    private int operations;

    /** Ce que le corps d'une route sait calculer dans cette étape, pour les messages de refus. */
    private static final String CE_QUE_CALCULE_LE_CORPS = "Le corps calcule avec des nombres, les paramètres, `+`, `-` "
            + "et une comparaison.";

    private DeclRoute route() {
        lexer.cheminPermis(); // `route /suivant` : on lit le chemin pour dire qu'il manque la méthode
        avancer();
        if (courant.genre() == Genre.CHEMIN) {
            throw echecIci("Il manque la méthode avant le chemin : écris `route GET " + courant.texte() + " ...`.");
        }
        if (courant.genre() != Genre.IDENT) {
            throw echec("la méthode de la route (`GET`) après `route`");
        }
        Jeton methode = courant;
        String refus = null;
        String codeDuRefus = Codes.SYNTAXE;
        if (METHODES_PLUS_TARD.contains(methode.texte())) {
            codeDuRefus = Codes.PAS_ENCORE_PRIS_EN_CHARGE;
            refus = "La méthode " + Echappement.nom(methode.texte()) + " n'est pas encore prise en charge dans une "
                    + "route : cette étape n'accepte que `GET`, et `POST`, `PATCH` ou `DELETE` pour une route qui crée, "
                    + "modifie ou supprime une ligne.";
        } else if (!methode.texte().equals("GET") && !METHODES_QUI_ECRIVENT.contains(methode.texte())) {
            refus = Echappement.nom(methode.texte()) + " n'est pas une méthode de route : cette étape n'accepte que "
                    + "`GET`, `POST`, `PATCH` et `DELETE`, en majuscules (`route GET /chemin ...`).";
        }
        // Le chemin est lu même après une méthode refusée : la reprise repart après lui, sans relire
        // `/table` comme un `/` inattendu suivi du mot `table`.
        lexer.cheminPermis();
        avancer();
        if (refus != null) {
            journal.erreur(codeDuRefus, pos(methode), refus);
            throw new Abandon();
        }
        if (courant.genre() != Genre.CHEMIN) {
            throw echec("le chemin de la route après `GET` (par exemple `/suivant`)");
        }
        Jeton chemin = courant;
        int deuxPoints = chemin.texte().indexOf(':');
        if (deuxPoints < 0 && methode.texte().equals("PATCH")) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, pos(chemin), "Le chemin d'une route `PATCH` finit par la clé de la "
                    + "ligne à modifier, donnée par un paramètre de chemin : écris par exemple `/notes/:id`.");
            throw new Abandon();
        }
        if (deuxPoints >= 0 && methode.texte().equals("POST")) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, pos(chemin), "Les paramètres de chemin (`/notes/:id`) ne sont "
                    + "pris en charge que dans une route `DELETE` ou `PATCH`, où ils donnent la clé de la ligne, ou dans une "
                    + "route `GET` qui filtre par eux : écris un chemin fixe, par exemple `/notes`.");
            throw new Abandon();
        }
        if (deuxPoints >= 0 && METHODES_QUI_ECRIVENT.contains(methode.texte()) && chemin.texte().indexOf('/', deuxPoints) >= 0) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, pos(chemin), "Dans une route `" + methode.texte() + "`, le paramètre "
                    + "de chemin est le dernier segment : il donne la clé de la ligne à "
                    + (methode.texte().equals("PATCH") ? "modifier" : "supprimer") + " (`/notes/:id`), et rien ne le suit.");
            throw new Abandon();
        }
        avancer();
        // `connected`, juste après le chemin, comme sur la page d'exemple (`route GET /notes connected ...`).
        Jeton connecte = null;
        if (courant.est(MotCle.CONNECTED)) {
            connecte = courant;
            avancer();
        }
        List<Parametre> parametres = new ArrayList<>();
        Jeton ouvranteDesParametres = null;
        if (courant.genre() == Genre.PARENTHESE_OUVRANTE) {
            Jeton ouvrante = courant;
            ouvranteDesParametres = ouvrante;
            avancer();
            while (true) {
                Jeton nom = attendreNom("un paramètre (`nom: Type`)");
                attendre(Genre.DEUX_POINTS, "`:` après le nom du paramètre " + Echappement.nom(nom.texte()));
                TypeSyntaxe type = type();
                if (parametres.size() >= Limites.MAX_PARAMETRES) {
                    journal.erreur(Codes.TROP_D_ELEMENTS, pos(nom), "Plus de " + Limites.MAX_PARAMETRES
                            + " paramètres pour une route. Découpe-la.");
                    throw new Abandon();
                }
                parametres.add(new Parametre(pos(nom), nom.texte(), type));
                if (courant.genre() != Genre.VIRGULE) {
                    break;
                }
                avancer();
            }
            attendre(Genre.PARENTHESE_FERMANTE, "`,` ou `)` pour fermer les paramètres ouverts ligne "
                    + ouvrante.ligne());
        }
        refuserConnecte();
        attendre(Genre.FLECHE, "`->` puis le type du résultat (par exemple `-> Int`)");
        TypeSyntaxe resultat = type();
        refuserConnecte();
        Jeton accolade = courant;
        attendre(Genre.ACCOLADE_OUVRANTE, "`{` puis le corps de la route");
        if (!courant.est(MotCle.RETURN)) {
            throw echec("`return` puis le calcul du résultat : dans cette étape, le corps d'une route est un seul "
                    + "`return`");
        }
        Jeton motReturn = courant;
        avancer();
        operations = 0;
        lectureDuCorps = null;
        ecritureDuCorps = null;
        Calcul calcul = calcul();
        attendre(Genre.ACCOLADE_FERMANTE, "une opération (`+`, `-`, une comparaison) ou `}` pour fermer la route "
                + "(ouverte ligne " + accolade.ligne() + ") : son corps est un seul `return`");
        // `Table.all()` est le corps entier d'une route qui lit la base, sans paramètre ; `connected` ne sert qu'à une telle
        // route. Refusés ici, pendant l'analyse, pour que la suite du fichier soit analysée de même.
        if (lectureDuCorps != null && calcul != lectureDuCorps) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, lectureDuCorps.pos(), Echappement.nom(lectureDuCorps.table()
                    + "." + lectureDuCorps.methode() + (lectureDuCorps.filtre() == null ? "()" : "(...)")) + " ne se combine pas dans un calcul : dans cette étape, la lecture d'une table est le "
                    + "corps entier de sa route (`return Note.all()`).");
            throw new Abandon();
        }
        if (ecritureDuCorps != null && calcul != ecritureDuCorps) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, ecritureDuCorps.pos(), "Une écriture ne se combine pas dans "
                    + "un calcul : dans cette étape, `Table.create {...}`, `Table.update(p) {...}` ou `Table.delete(p)` est le corps entier de sa "
                    + "route.");
            throw new Abandon();
        }
        boolean cree = calcul instanceof Creation;
        boolean supprime = calcul instanceof Suppression;
        boolean modifie = calcul instanceof Modification;
        boolean ecrit = cree || supprime || modifie;
        String attendue = cree ? "POST" : supprime ? "DELETE" : modifie ? "PATCH" : "GET";
        if (!methode.texte().equals(attendue)) {
            String quoi = methode.texte().equals("POST") ? "Une route `POST` crée une ligne : son corps entier est "
                    + "`return Table.create { champ: valeur, ... }`."
                    : methode.texte().equals("DELETE") ? "Une route `DELETE` supprime une ligne : son corps entier est "
                    + "`return Table.delete(p)`."
                    : methode.texte().equals("PATCH") ? "Une route `PATCH` modifie une ligne : son corps entier est "
                    + "`return Table.update(p) { champ: valeur, ... }`."
                    : "Une route `GET` ne fait que lire ou calculer : elle n'écrit jamais dans la base.";
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, ecrit ? calcul.pos() : pos(methode), quoi
                    + " Dans cette étape, `Table.create {...}` se fait dans une route `POST`, `Table.update(p) {...}` dans une "
                    + "route `PATCH`, `Table.delete(p)` dans une route `DELETE`, et rien d'autre ne s'y fait.");
            throw new Abandon();
        }
        boolean litLaBase = calcul instanceof LectureDeTable;
        boolean filtre = litLaBase && ((LectureDeTable) calcul).filtre() != null;
        if (deuxPoints >= 0 && methode.texte().equals("GET") && !filtre) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, pos(chemin), "Dans une route `GET`, un paramètre de chemin donne la "
                    + "valeur d'un filtre, et rien d'autre dans cette étape : `route GET /oeuvres/:oeuvre/critiques (oeuvre: "
                    + "Ref<Oeuvre>) -> List<Critique> { return Critique.where(oeuvre == oeuvre) }`. Sinon, écris un chemin fixe.");
            throw new Abandon();
        }
        if (litLaBase && !filtre && ouvranteDesParametres != null) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, pos(ouvranteDesParametres), "Une route qui lit une table "
                    + "ne prend de paramètre que pour la filtrer : `Table.all()` rend toutes les lignes que la règle de "
                    + "lecture laisse voir. Retire les paramètres, ou écris `Table.where(champ == parametre)`.");
            throw new Abandon();
        }
        if (connecte != null && !litLaBase && !ecrit) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, pos(connecte), "`connected` ne sert encore qu'à une route "
                    + "qui lit une table (`return Note.all()`) ou qui écrit (`Note.create {...}`, `Note.update(p) {...}`, `Note.delete(p)`) : "
                    + "dans cette étape, un calcul ne connaît pas l'utilisateur. Retire `connected`.");
            throw new Abandon();
        }
        return new DeclRoute(pos(methode), methode.texte(), pos(chemin), chemin.texte(),
                connecte == null ? null : pos(connecte), parametres, resultat, pos(motReturn), calcul);
    }

    /** La lecture d'une table dans le corps de la route en cours, la première vue ; null s'il n'y en a pas. */
    private LectureDeTable lectureDuCorps;
    /** L'écriture (création ou suppression) dans le corps de la route en cours, la première vue ; null sinon. */
    private Calcul ecritureDuCorps;

    /**
     * `connected` écrit ailleurs que juste après le chemin (après les paramètres, ou après le type du résultat) : X001,
     * avec la place où il s'écrit.
     */
    private void refuserConnecte() {
        if (courant.est(MotCle.CONNECTED)) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, pos(courant), "`connected` n'est pris en charge que juste "
                    + "après le chemin de la route, avant ses paramètres et `->` : `route GET /notes connected -> "
                    + "List<Note> { return Note.all() }`.");
            throw new Abandon();
        }
    }

    /**
     * calcul = somme [ comparateur somme ] : une comparaison au plus, qui rend un `Bool`. Elle ne s'enchaîne pas : `a
     * &lt; b &lt; c` est refusé (P001), au lieu de comparer un `Bool` à un `Int`.
     */
    private Calcul calcul() {
        Calcul gauche = somme();
        Comparateur comparateur = comparateur(courant);
        if (comparateur == null) {
            return gauche;
        }
        Jeton signe = courant;
        avancer();
        compterOperation(signe);
        Calcul comparaison = new ComparaisonDEntiers(pos(signe), gauche, comparateur, somme());
        if (comparateur(courant) != null) {
            throw echecIci("Deux comparaisons se suivent : " + Echappement.nom(courant.texte()) + " après "
                    + Echappement.nom(signe.texte()) + ". Une comparaison rend un `Bool`, qui ne se compare pas à "
                    + "un nombre : une seule comparaison par calcul.");
        }
        return comparaison;
    }

    /** somme = terme { ( "+" | "-" ) terme }, lue de gauche à droite : a - b + c est (a - b) + c. */
    private Calcul somme() {
        Calcul gauche = terme();
        while (courant.genre() == Genre.PLUS || courant.genre() == Genre.MOINS) {
            Jeton signe = courant;
            avancer();
            compterOperation(signe);
            gauche = signe.genre() == Genre.PLUS ? new Addition(pos(signe), gauche, terme())
                    : new Soustraction(pos(signe), gauche, terme());
        }
        return gauche;
    }

    /** Le comparateur que ce jeton écrit, ou null. */
    private static Comparateur comparateur(Jeton j) {
        switch (j.genre()) {
            case EGAL_EGAL:
                return Comparateur.EGAL;
            case DIFFERENT:
                return Comparateur.DIFFERENT;
            case INFERIEUR:
                return Comparateur.INFERIEUR;
            case INFERIEUR_EGAL:
                return Comparateur.INFERIEUR_OU_EGAL;
            case SUPERIEUR:
                return Comparateur.SUPERIEUR;
            case SUPERIEUR_EGAL:
                return Comparateur.SUPERIEUR_OU_EGAL;
            default:
                return null;
        }
    }

    /** Une opération de plus dans le corps : au-delà de la borne, B002 et abandon de la route. */
    private void compterOperation(Jeton signe) {
        if (++operations > Limites.MAX_OPERATIONS_PAR_ROUTE) {
            journal.erreur(Codes.TROP_D_ELEMENTS, pos(signe), "Plus de " + Limites.MAX_OPERATIONS_PAR_ROUTE
                    + " opérations (`+`, `-`, comparaisons) dans une route. Simplifie le calcul.");
            throw new Abandon();
        }
    }

    /** terme = ENTIER | NOM | NOM "." "all" "(" ")" | "(" calcul ")" */
    private Calcul terme() {
        Jeton j = courant;
        switch (j.genre()) {
            case ENTIER:
                avancer();
                return new Litteral(pos(j), j.texte(), j.valeur());
            case IDENT:
                avancer();
                if (courant.genre() == Genre.POINT) {
                    return lectureDeTable(j);
                }
                return new Lecture(pos(j), j.texte());
            case PARENTHESE_OUVRANTE: {
                entrer();
                avancer();
                Calcul interieur = calcul();
                attendre(Genre.PARENTHESE_FERMANTE, "une opération (`+`, `-`, une comparaison) ou `)` pour fermer la "
                        + "parenthèse ouverte ligne " + j.ligne());
                sortir();
                return interieur;
            }
            case MOT_CLE:
                switch (j.motCle()) {
                    case ME:
                    case THIS:
                    case EXISTS:
                    case CONNECTED:
                        journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, pos(j), Echappement.nom(j.texte())
                                + " n'est pas encore pris en charge dans une route. " + CE_QUE_CALCULE_LE_CORPS);
                        throw new Abandon();
                    default:
                        break;
                }
                break;
            default:
                break;
        }
        throw echec("un nombre, un paramètre de la route ou une parenthèse");
    }

    /**
     * `Table.all()`, le point étant le jeton courant : toutes les lignes que la règle de lecture laisse voir. Que la
     * table existe, et que la route rende `List<Table>`, est vérifié par le Resolveur ; que ce soit le corps entier
     * d'une route sans paramètre, par route().
     */
    private Calcul lectureDeTable(Jeton table) {
        avancer();
        Jeton methode = courant;
        if (methode.genre() == Genre.IDENT && methode.texte().equals("create")) {
            return creation(table);
        }
        if (methode.genre() == Genre.IDENT && methode.texte().equals("update")) {
            return modification(table);
        }
        if (methode.est(MotCle.DELETE)) {
            return suppression(table);
        }
        if (methode.genre() == Genre.IDENT && methode.texte().equals("all")) {
            avancer();
            if (courant.genre() == Genre.PARENTHESE_OUVRANTE) {
                avancer();
                attendre(Genre.PARENTHESE_FERMANTE, "`)` : `all()` ne prend pas d'argument");
                return lue(new LectureDeTable(pos(table), table.texte(), methode.texte(), null));
            }
        }
        if (methode.genre() == Genre.IDENT && methode.texte().equals("where")) {
            // un champ, `==`, puis un paramètre de la route ou `me` ; rien d'autre.
            avancer();
            attendre(Genre.PARENTHESE_OUVRANTE, "`(` puis le filtre (`" + table.texte() + ".where(champ == parametre)`)");
            Jeton champ = attendreNom("le champ du filtre");
            attendre(Genre.EGAL_EGAL, "`==` après le champ " + Echappement.nom(champ.texte()) + " : un filtre est une seule égalité");
            Jeton valeur = courant;
            boolean moi = valeur.est(MotCle.ME);
            if (!moi && valeur.genre() != Genre.IDENT) {
                throw echec("la valeur du filtre : un paramètre de la route, ou `me`");
            }
            avancer();
            attendre(Genre.PARENTHESE_FERMANTE, "`)` : un filtre est une seule égalité, un champ et sa valeur");
            return lue(new LectureDeTable(pos(table), table.texte(), methode.texte(), new Filtre(pos(champ), champ.texte(),
                    pos(valeur), moi ? null : valeur.texte())));
        }
        journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, pos(table), Echappement.nom(table.texte() + ".")
                + " : dans une route, seules la lecture des lignes d'une table, `Note.all()` ou `Note.where(champ == valeur)`, la création d'une "
                + "ligne, `Note.create {...}`, sa modification, `Note.update(p) {...}`, et sa suppression, `Note.delete(p)`, sont prises en charge dans cette "
                + "étape : ni champ, ni autre méthode. " + CE_QUE_CALCULE_LE_CORPS);
        throw new Abandon();
    }

    private LectureDeTable lue(LectureDeTable lecture) {
        if (lectureDuCorps == null) {
            lectureDuCorps = lecture;
        }
        return lecture;
    }

    /**
     * `Table.create { champ: valeur, ... }`, le jeton courant étant `create` ; chaque valeur est un nom (un paramètre
     * de la route, vérifié par le Resolveur) ou `me`. Au plus Limites.MAX_PARAMETRES champs (B002).
     */
    private Calcul creation(Jeton table) {
        avancer();
        Creation creation = new Creation(pos(table), table.texte(), membres(table, "`{` puis les champs de la ligne créée (`"
                + table.texte() + ".create { champ: valeur, ... }`)", "une création. Découpe la table."));
        if (ecritureDuCorps == null) {
            ecritureDuCorps = creation;
        }
        return creation;
    }

    /** `{ champ: valeur, ... }`, le jeton courant étant l'accolade attendue : les champs d'une création ou d'une modification. */
    private List<Membre> membres(Jeton table, String attendu, String trop) {
        Jeton accolade = courant;
        attendre(Genre.ACCOLADE_OUVRANTE, attendu);
        List<Membre> membres = new ArrayList<>();
        if (courant.genre() != Genre.ACCOLADE_FERMANTE) {
            while (true) {
                Jeton champ = attendreNom("un champ de la table " + Echappement.nom(table.texte()) + " (`champ: valeur`)");
                attendre(Genre.DEUX_POINTS, "`:` après le champ " + Echappement.nom(champ.texte()));
                Jeton valeur = courant;
                boolean moi = valeur.est(MotCle.ME);
                if (!moi && valeur.genre() != Genre.IDENT) {
                    throw echec("la valeur du champ " + Echappement.nom(champ.texte()) + " : un paramètre de la route, "
                            + "ou `me`");
                }
                avancer();
                if (membres.size() >= Limites.MAX_PARAMETRES) {
                    journal.erreur(Codes.TROP_D_ELEMENTS, pos(champ), "Plus de " + Limites.MAX_PARAMETRES
                            + " champs dans " + trop);
                    throw new Abandon();
                }
                membres.add(new Membre(pos(champ), champ.texte(), pos(valeur), moi ? null : valeur.texte(), moi));
                if (courant.genre() != Genre.VIRGULE) {
                    break;
                }
                avancer();
            }
        }
        attendre(Genre.ACCOLADE_FERMANTE, "`,` ou `}` pour fermer les champs ouverts ligne " + accolade.ligne());
        return List.copyOf(membres);
    }

    /**
     * `Table.update(p) { champ: valeur, ... }`, le jeton courant étant `update` ; p est un nom (le paramètre que le
     * chemin donne), les champs s'écrivent comme ceux d'une création.
     */
    private Calcul modification(Jeton table) {
        avancer();
        Jeton argument = cleDeLaLigne("modifiée", table.texte() + ".update(p) { ... }");
        attendre(Genre.PARENTHESE_FERMANTE, "`)` : `update` prend un seul argument, la clé, puis les champs entre accolades");
        Modification modification = new Modification(pos(table), table.texte(), pos(argument), argument.texte(), membres(table,
                "`{` puis les champs modifiés (`" + table.texte() + ".update(" + argument.texte() + ") { champ: valeur, ... }`)",
                "une modification."));
        if (ecritureDuCorps == null) {
            ecritureDuCorps = modification;
        }
        return modification;
    }

    /** `(p`, le jeton courant étant la parenthèse attendue : le paramètre qui donne la clé d'une ligne. */
    private Jeton cleDeLaLigne(String faite, String forme) {
        attendre(Genre.PARENTHESE_OUVRANTE, "`(` puis le paramètre qui donne la clé de la ligne " + faite);
        Jeton argument = courant;
        if (argument.genre() != Genre.IDENT) {
            throw echec("le paramètre de la route qui donne la clé de la ligne " + faite + " (`" + forme + "`)");
        }
        avancer();
        return argument;
    }

    /** `Table.delete(p)`, le jeton courant étant `delete` ; p est un nom (un paramètre de la route). */
    private Calcul suppression(Jeton table) {
        avancer();
        Jeton argument = cleDeLaLigne("supprimée", table.texte() + ".delete(p)");
        attendre(Genre.PARENTHESE_FERMANTE, "`)` : `delete` prend un seul argument");
        Suppression suppression = new Suppression(pos(table), table.texte(), pos(argument), argument.texte());
        if (ecritureDuCorps == null) {
            ecritureDuCorps = suppression;
        }
        return suppression;
    }

    /**
     * Le corps d'une table (champs non null) ou d'un extend (champs null),
     * jusqu'à l'accolade fermante comprise.
     */
    private void corps(Jeton nom, List<Champ> champs, List<Regle> regles, List<Unicite> unicites) {
        // Une borne dépassée est dite une fois par bloc, pas une fois par élément en trop.
        boolean tropDeRegles = false;
        boolean tropDeChamps = false;
        boolean tropDUnicites = false;
        while (!journal.plein()) {
            if (courant.genre() == Genre.ACCOLADE_FERMANTE) {
                avancer();
                return;
            }
            if (courant.genre() == Genre.FIN) {
                journal.erreur(Codes.SYNTAXE, posDuManque(),
                        "Il manque `}` pour fermer " + Echappement.nom(nom.texte()) + " (ouvert ligne " + nom.ligne() + ").");
                return;
            }
            if (estDebutDeDeclaration()) {
                // `table`, `type`, `extend` ou `route` dans un bloc : soit l'accolade manque, soit le mot est pris
                // pour un nom ou une table est écrite dans une autre. On ne peut pas trancher : l'erreur
                // est placée sur ce mot, qui est fautif dans les deux derniers cas, et le message dit les deux.
                // On rapporte sans lever : la déclaration suivante sera analysée normalement.
                journal.erreur(Codes.SYNTAXE, new Position(fichier, courant.ligne(), courant.colonne()),
                        "Il manque `}` pour fermer " + Echappement.nom(nom.texte()) + " (ouvert ligne " + nom.ligne()
                                + ") avant " + Echappement.nom(courant.texte()) + ". Si c'est un nom de champ : "
                                + Echappement.nom(courant.texte()) + " est un mot réservé, choisis-en un autre.");
                return;
            }
            long avant = consommes;
            try {
                profondeur = 0;
                if (courant.est(MotCle.ACCESS)) {
                    Regle r = regle();
                    if (regles.size() >= Limites.MAX_REGLES_PAR_TABLE) {
                        if (!tropDeRegles) {
                            tropDeRegles = true;
                            journal.erreur(Codes.TROP_D_ELEMENTS, r.pos(), "Plus de " + Limites.MAX_REGLES_PAR_TABLE
                                    + " règles dans un même bloc. Regroupe-les avec `or`.");
                        }
                    } else {
                        regles.add(r);
                    }
                } else if (courant.est(MotCle.UNIQUE) && unicites != null) {
                    Unicite u = unicite();
                    if (unicites.size() < Limites.MAX_UNICITES_PAR_TABLE) {
                        unicites.add(u);
                    } else if (!tropDUnicites) {
                        tropDUnicites = true;
                        journal.erreur(Codes.TROP_D_ELEMENTS, u.pos(), "Plus de " + Limites.MAX_UNICITES_PAR_TABLE
                                + " `unique (...)` dans une table : chacun est un index que la base tient à chaque création.");
                    }
                } else if (courant.genre() == Genre.IDENT && champs != null) {
                    Champ c = champ();
                    if (champs.size() >= Limites.MAX_CHAMPS_PAR_TABLE) {
                        if (!tropDeChamps) {
                            tropDeChamps = true;
                            journal.erreur(Codes.TROP_D_ELEMENTS, c.pos(), "Plus de " + Limites.MAX_CHAMPS_PAR_TABLE
                                    + " champs dans une table. Découpe la table.");
                        }
                    } else {
                        champs.add(c);
                    }
                } else if (courant.genre() == Genre.IDENT) {
                    throw echecIci("Un bloc `extend` ne contient que des règles `access`. "
                            + "Déclare le champ " + Echappement.nom(courant.texte()) + " dans la table elle-même.");
                } else if (estMotFutur()) {
                    throw echecPasEncore();
                } else if (champs != null) {
                    throw echecIci(onTrouve("un champ (`nom: Type`), une règle (`access ...`) ou `}`"));
                } else {
                    throw echecIci(onTrouve("une règle (`access ...`) ou `}`"));
                }
            } catch (Abandon a) {
                rattraperMembre();
            }
            if (consommes == avant) {
                avancer(); // garde de progression
            }
        }
    }

    private Champ champ() {
        Jeton nom = courant;
        avancer();
        attendre(Genre.DEUX_POINTS, "`:` après le nom du champ " + Echappement.nom(nom.texte()));
        TypeSyntaxe type = type();
        boolean personnel = false;
        if (courant.est(MotCle.PERSONAL)) {
            avancer();
            personnel = true;
        }
        boolean date = false;
        if (courant.est(MotCle.NOW)) {
            avancer();
            date = true;
        }
        boolean pseudo = false;
        if (courant.est(MotCle.HANDLE)) {
            avancer();
            pseudo = true;
        }
        boolean changee = false;
        if (!date && courant.est(MotCle.CHANGED)) {
            avancer();
            changee = true;
        }
        return new Champ(pos(nom), nom.texte(), type, personnel, date, pseudo, changee);
    }

    /** `unique (a, b)` : au moins un champ, au plus Limites.MAX_CHAMPS_D_UNE_UNICITE. */
    private Unicite unicite() {
        Jeton mot = courant;
        avancer();
        attendre(Genre.PARENTHESE_OUVRANTE, "`(` après `unique`");
        List<Segment> champs = new ArrayList<>();
        while (true) {
            Jeton champ = attendreNom("un champ de la table (forme : `unique (a, b)`)");
            if (champs.size() == Limites.MAX_CHAMPS_D_UNE_UNICITE) {
                journal.erreur(Codes.TROP_D_ELEMENTS, pos(champ), "Plus de " + Limites.MAX_CHAMPS_D_UNE_UNICITE
                        + " champs dans un `unique (...)`.");
                throw new Abandon();
            }
            champs.add(new Segment(pos(champ), champ.texte()));
            if (courant.genre() != Genre.VIRGULE) {
                break;
            }
            avancer();
        }
        attendre(Genre.PARENTHESE_FERMANTE, "`)` pour fermer `unique`");
        return new Unicite(pos(mot), List.copyOf(champs));
    }

    // ------------------------------------------------------------------ types

    private TypeSyntaxe type() {
        entrer();
        Jeton nom = attendreNom("un type (Id, Bool, Int, Text, Email, Ref<Table>, Secret<T> ou un alias)");
        TypeSyntaxe resultat;
        if (courant.genre() != Genre.INFERIEUR) {
            resultat = new TypeNomme(pos(nom), nom.texte());
        } else {
            avancer();
            if (nom.texte().equals("Ref")) {
                Jeton table = attendreNom("le nom d'une table dans `Ref<...>`");
                resultat = new TypeRef(pos(nom), table.texte());
            } else if (nom.texte().equals("List")) {
                // `List<Table>`, le résultat d'une route qui lit la table ; ailleurs, refusé par le Resolveur.
                Jeton table = attendreNom("le nom d'une table dans `List<...>`");
                resultat = new TypeListe(pos(nom), pos(table), table.texte());
            } else if (nom.texte().equals("Secret")) {
                resultat = new TypeSecret(pos(nom), type());
            } else {
                long min = borne();
                attendre(Genre.POINT_POINT, "`..` entre les deux bornes (par exemple `<1..200>`)");
                long max = borne();
                resultat = new TypeBorne(pos(nom), nom.texte(), min, max);
            }
            attendre(Genre.SUPERIEUR, "`>` pour fermer le type");
        }
        sortir();
        return resultat;
    }

    private long borne() {
        boolean negatif = false;
        if (courant.genre() == Genre.MOINS) {
            avancer();
            negatif = true;
        }
        if (courant.genre() != Genre.ENTIER) {
            throw echec("un nombre entier pour la borne");
        }
        long valeur = courant.valeur();
        avancer();
        return negatif ? -valeur : valeur;
    }

    // ------------------------------------------------------------------ règles et expressions

    private Regle regle() {
        Jeton access = courant;
        avancer();
        Operation operation;
        if (courant.est(MotCle.READ)) {
            operation = Operation.READ;
        } else if (courant.est(MotCle.WRITE)) {
            operation = Operation.WRITE;
        } else if (courant.est(MotCle.DELETE)) {
            operation = Operation.DELETE;
        } else {
            throw echec("`read`, `write` ou `delete` après `access`");
        }
        avancer();
        if (!courant.est(MotCle.WHEN)) {
            throw echec("`when` puis la condition (par exemple `access read when never`)");
        }
        avancer();
        Expr condition;
        if (courant.est(MotCle.NEVER)) {
            condition = new Jamais(pos(courant));
            avancer();
        } else if (courant.est(MotCle.ALWAYS)) {
            condition = new Toujours(pos(courant));
            avancer();
        } else if (courant.est(MotCle.CONNECTED)) {
            condition = new Connecte(pos(courant));
            avancer();
        } else {
            condition = ou();
        }
        return new Regle(pos(access), operation, condition);
    }

    private Expr ou() {
        Expr premier = et();
        if (!courant.est(MotCle.OR)) {
            return premier;
        }
        List<Expr> operandes = new ArrayList<>();
        operandes.add(premier);
        while (courant.est(MotCle.OR)) {
            Jeton operateur = courant;
            avancer();
            limiterOperandes(operandes.size(), operateur);
            operandes.add(et());
        }
        return new Ou(premier.pos(), operandes);
    }

    private Expr et() {
        Expr premier = non();
        if (!courant.est(MotCle.AND)) {
            return premier;
        }
        List<Expr> operandes = new ArrayList<>();
        operandes.add(premier);
        while (courant.est(MotCle.AND)) {
            Jeton operateur = courant;
            avancer();
            limiterOperandes(operandes.size(), operateur);
            operandes.add(non());
        }
        return new Et(premier.pos(), operandes);
    }

    private Expr non() {
        if (courant.est(MotCle.NOT)) {
            Jeton operateur = courant;
            entrer();
            avancer();
            Expr operande = non();
            sortir();
            return new Non(pos(operateur), operande);
        }
        return comparaison();
    }

    private Expr comparaison() {
        Expr gauche = primaire();
        if (courant.genre() == Genre.EGAL_EGAL || courant.genre() == Genre.DIFFERENT) {
            boolean egal = courant.genre() == Genre.EGAL_EGAL;
            avancer();
            Expr droite = primaire();
            return new Comparaison(gauche.pos(), gauche, egal, droite);
        }
        if (courant.genre() == Genre.EGAL) {
            throw echecAvecMessage("Pour comparer, écris `==` (deux signes égal).");
        }
        return gauche;
    }

    private Expr primaire() {
        Jeton j = courant;
        switch (j.genre()) {
            case PARENTHESE_OUVRANTE: {
                entrer();
                avancer();
                Expr interieur = ou();
                attendre(Genre.PARENTHESE_FERMANTE, "`)` pour fermer la parenthèse ouverte ligne " + j.ligne());
                sortir();
                return interieur;
            }
            case IDENT:
                return chemin();
            case MOT_CLE:
                switch (j.motCle()) {
                    case TRUE:
                        avancer();
                        return new Booleen(pos(j), true);
                    case FALSE:
                        avancer();
                        return new Booleen(pos(j), false);
                    case ME:
                        avancer();
                        return new Moi(pos(j));
                    case THIS:
                        avancer();
                        return new Ceci(pos(j));
                    case EXISTS:
                        return existe();
                    case NEVER:
                    case ALWAYS:
                    case CONNECTED:
                        throw echecAvecMessage(Echappement.nom(j.texte()) + " s'écrit seul, juste après `when` : "
                                + "il ne se combine pas avec une autre condition.");
                    default:
                        break;
                }
                break;
            default:
                break;
        }
        if (estMotFutur()) {
            throw echecPasEncore();
        }
        throw echec("une condition (un champ, `me`, `this`, `exists ...`, `not ...` ou une parenthèse)");
    }

    private Expr chemin() {
        Position debut = pos(courant);
        List<Segment> segments = new ArrayList<>();
        segments.add(new Segment(pos(courant), courant.texte()));
        avancer();
        while (courant.genre() == Genre.POINT) {
            avancer();
            Jeton nom = attendreNom("un nom de champ après le point");
            if (segments.size() >= Limites.MAX_SEGMENTS_CHEMIN) {
                journal.erreur(Codes.TROP_D_ELEMENTS, pos(nom), "Ce chemin a plus de "
                        + Limites.MAX_SEGMENTS_CHEMIN + " segments. Raccourcis-le.");
                throw new Abandon();
            }
            segments.add(new Segment(pos(nom), nom.texte()));
        }
        return new Chemin(debut, segments);
    }

    private Expr existe() {
        Jeton motExists = courant;
        entrer();
        avancer();
        Jeton table = attendreNom("le nom d'une table après `exists`");
        attendre(Genre.PARENTHESE_OUVRANTE, "`(` après `exists` " + Echappement.nom(table.texte()));
        List<Condition> conditions = new ArrayList<>();
        while (true) {
            Jeton champ = attendreNom("un champ de " + Echappement.nom(table.texte()) + " (forme : `champ == valeur`)");
            attendre(Genre.EGAL_EGAL, "`==` après le champ " + Echappement.nom(champ.texte()));
            Expr valeur = primaire();
            limiterOperandes(conditions.size(), champ);
            conditions.add(new Condition(pos(champ), champ.texte(), valeur));
            if (courant.genre() != Genre.VIRGULE) {
                break;
            }
            avancer();
        }
        attendre(Genre.PARENTHESE_FERMANTE, "`)` pour fermer `exists` " + Echappement.nom(table.texte()));
        sortir();
        // La position de la table est celle du mot exists + le nom : on garde celle du nom pour les erreurs de table.
        return new Existe(pos(motExists), table.texte(), conditions);
    }

    private void limiterOperandes(int dejaLa, Jeton ici) {
        if (dejaLa >= Limites.MAX_OPERANDES) {
            journal.erreur(Codes.TROP_D_ELEMENTS, pos(ici), "Plus de " + Limites.MAX_OPERANDES
                    + " conditions à la suite. Simplifie la règle.");
            throw new Abandon();
        }
    }

    // ------------------------------------------------------------------ profondeur

    private void entrer() {
        profondeur++;
        if (profondeur > Limites.PROFONDEUR_MAX) {
            journal.erreur(Codes.IMBRICATION_TROP_PROFONDE, pos(courant), "Imbrication trop profonde (plus de "
                    + Limites.PROFONDEUR_MAX + " niveaux). Simplifie l'expression ou le type.");
            throw new Abandon();
        }
    }

    private void sortir() {
        profondeur--;
    }

    // ------------------------------------------------------------------ reprise après erreur

    /** Saute jusqu'à la prochaine déclaration au niveau zéro des accolades. */
    private void rattraperDeclaration() {
        int accolades = 0;
        if (estMotFutur()) {
            avancer(); // le mot refusé lui-même, sinon on s'arrêterait dessus
        }
        while (courant.genre() != Genre.FIN) {
            if (accolades <= 0 && (estDebutDeDeclaration() || estMotFutur())) {
                return;
            }
            if (courant.genre() == Genre.ACCOLADE_OUVRANTE) {
                accolades++;
            } else if (courant.genre() == Genre.ACCOLADE_FERMANTE) {
                accolades--;
            }
            avancer();
        }
    }

    /**
     * Dans une table : saute jusqu'au membre suivant. On s'arrête sur `access`,
     * sur `}`, sur une déclaration, ou sur un nom placé sur une ligne suivante
     * (un champ commence presque toujours sa ligne).
     */
    private void rattraperMembre() {
        int ligneErreur = courant.ligne();
        int accolades = 0;
        while (courant.genre() != Genre.FIN && !estDebutDeDeclaration()) {
            if (accolades <= 0) {
                if (courant.genre() == Genre.ACCOLADE_FERMANTE || courant.est(MotCle.ACCESS)
                        || courant.est(MotCle.UNIQUE)) {
                    return;
                }
                if (courant.genre() == Genre.IDENT && courant.ligne() > ligneErreur) {
                    return;
                }
            }
            if (courant.genre() == Genre.ACCOLADE_OUVRANTE) {
                accolades++;
            } else if (courant.genre() == Genre.ACCOLADE_FERMANTE) {
                accolades--;
            }
            avancer();
        }
    }

    // ------------------------------------------------------------------ outils

    private void avancer() {
        if (courant.genre() != Genre.FIN) {
            consommes++;
            if (courant.genre() != Genre.ERREUR) {
                finLigne = courant.ligne();
                finColonne = courant.colonne() + courant.texte().length();
            }
            courant = lexer.suivant();
        }
    }

    private Position pos(Jeton j) {
        return new Position(fichier, j.ligne(), j.colonne());
    }

    /**
     * Où signaler « il manque quelque chose ici ». Si le jeton fautif est sur une ligne
     * suivante, la faute est à la fin de ce qu'on vient de lire (il manque un mot en fin
     * de ligne), pas au début de la ligne d'après.
     */
    private Position posDuManque() {
        if (finLigne > 0 && courant.ligne() > finLigne) {
            return new Position(fichier, finLigne, finColonne);
        }
        return pos(courant);
    }

    private boolean estDebutDeDeclaration() {
        return courant.est(MotCle.TABLE) || courant.est(MotCle.TYPE) || courant.est(MotCle.EXTEND)
                || courant.est(MotCle.ROUTE) || courant.est(MotCle.BADGE);
    }

    private boolean estMotFutur() {
        return courant.genre() == Genre.MOT_CLE && courant.motCle().futur;
    }

    private void attendre(Genre genre, String quoi) {
        if (courant.genre() != genre) {
            throw echec(quoi);
        }
        avancer();
    }

    private Jeton attendreNom(String quoi) {
        boolean ligneSuivante = finLigne > 0 && courant.ligne() > finLigne;
        // Un mot réservé là où on attend un nom : sur la même ligne, c'est lui la faute. Sur une ligne
        // suivante, c'est le début d'autre chose : le nom manque en fin de ligne (traité juste après).
        if (courant.genre() == Genre.MOT_CLE && !courant.motCle().futur && !ligneSuivante) {
            throw echecIci(Echappement.nom(courant.texte()) + " est un mot réservé du langage : "
                    + "il ne peut pas servir de nom. Ici on attend " + quoi + ".");
        }
        if (courant.genre() != Genre.IDENT) {
            throw echec(quoi);
        }
        Jeton nom = courant;
        avancer();
        return nom;
    }

    /** Rapporte « ici on attend X, mais on trouve Y » et rend l'exception à lever. */
    private Abandon echec(String attendu) {
        return echecAvecMessage(onTrouve(attendu));
    }

    private String onTrouve(String attendu) {
        return "Ici on attend " + attendu + ", mais on trouve " + courant.decrire() + ".";
    }

    /** Il manque quelque chose : la faute est signalée à la fin de ce qui précède (voir posDuManque). */
    private Abandon echecAvecMessage(String message) {
        return echecA(posDuManque(), message);
    }

    /** Le jeton courant est lui-même la faute (mot réservé pris pour un nom, début de membre inattendu). */
    private Abandon echecIci(String message) {
        return echecA(pos(courant), message);
    }

    private Abandon echecA(Position position, String message) {
        if (courant.genre() == Genre.ERREUR) {
            // L'erreur lexicale est plus précise que « jeton inattendu » : c'est elle qu'on rapporte.
            journal.erreur(courant.code(), pos(courant), courant.texte());
        } else if (estMotFutur()) {
            return echecPasEncore();
        } else {
            journal.erreur(Codes.SYNTAXE, position, message);
        }
        return new Abandon();
    }

    private Abandon echecPasEncore() {
        journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, pos(courant), Echappement.nom(courant.texte())
                + " n'est pas encore pris en charge par cette étape du compilateur. "
                + "Retire cette partie : seules les déclarations `table`, `type`, `extend`, `route` et `badge` sont "
                + "acceptées.");
        return new Abandon();
    }
}
