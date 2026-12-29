package langage.semantique;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import langage.BudgetDePreuve;
import langage.Limites;
import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.syntaxe.Arbre.Champ;
import langage.syntaxe.Arbre.Chemin;
import langage.syntaxe.Arbre.DeclBadge;
import langage.syntaxe.Arbre.DeclRoute;
import langage.syntaxe.Arbre.DeclTable;
import langage.syntaxe.Arbre.DeclType;
import langage.syntaxe.Arbre.Operation;
import langage.syntaxe.Arbre.Parametre;
import langage.syntaxe.Arbre.Regle;
import langage.syntaxe.Arbre.Segment;

/** Les cartes gardent l'ordre du source : les sorties sont donc déterministes. */
public final class Modele {

    public static final String TABLE_DES_UTILISATEURS = "User";

    public final Map<String, InfoTable> tables = new LinkedHashMap<>();
    public final Map<String, DeclType> alias = new LinkedHashMap<>();
    /** Les routes, par nom exporté (« GET /suivant »), dans l'ordre du source. */
    public final Map<String, InfoRoute> routes = new LinkedHashMap<>();
    /** Le travail des contrôles qui prouvent, compté pour tout le fichier. Un essai peut en mettre un autre. */
    public BudgetDePreuve preuve = new BudgetDePreuve(Limites.TRAVAIL_DE_PREUVE);
    /** le bloc `badge` résolu, ou null si le source n'en a pas, ou s'il est refusé (l'erreur est dite). */
    public InfoBadge badge;

    /**
     * le bloc `badge`, ses champs résolus. La table est `User`, qui n'a que sa clé, l'identifiant (`Email`) et le
     * secret (`Secret<Text<min..max>>`, les bornes du mot de passe avant hachage). Les durées et la fenêtre sont en
     * millisecondes, dans les bornes contrôlées par le Resolveur.
     */
    public record InfoBadge(DeclBadge decl, InfoTable table, InfoChamp cle, InfoChamp login, InfoChamp secret) {
        /** Les bornes du mot de passe, en caractères : celles du type protégé par le `Secret`. */
        public long minimum() {
            return secret.type.interne.min;
        }

        public long maximum() {
            return secret.type.interne.max;
        }
    }

    /**
     * le filtre d'une lecture : ce champ `Ref<T>` égale ce paramètre, que le chemin donne, ou `me` (paramètre null).
     * C'est l'hôte qui lie la valeur ; le module ne la voit pas.
     */
    public record InfoFiltre(InfoChamp champ, InfoParametre parametre) {
    }

    /** Une route dont les types sont résolus. */
    public static final class InfoRoute {
        public final DeclRoute decl;
        /** Par nom, dans l'ordre de la déclaration. */
        public final Map<String, InfoParametre> parametres = new LinkedHashMap<>();
        /** `Int`, `Bool` ou `Text`, bornés ou non, ou `List<Table>` ; ERREUR si le type écrit est refusé. */
        public Type resultat = Type.ERREUR;
        /**
         * la table que la route lit (`return Note.all()`), résolue ; null si elle n'en lit pas, ou si la lecture est
         * refusée (table inconnue, résultat qui n'est pas `List<` cette table `>`, mémoire).
         */
        public InfoTable tableLue;
        /** le filtre de cette lecture (`Table.where(...)`), résolu ; null pour `Table.all()`. */
        public InfoFiltre filtre;
        /**
         * ce que la route écrit (`return Note.create {...}` ou `return Note.delete(p)`), résolu ; null si elle n'écrit
         * pas, ou si l'écriture est refusée (une faute déjà dite).
         */
        public Ecriture ecriture;
        /**
         * la clé de la ligne qu'une route `PATCH` modifie, donnée par son chemin ; null sinon. L'hôte la lit et la lie
         * lui-même : elle n'est pas dans paramètres, qui sont ce que le module reçoit, et le module ne la voit jamais.
         */
        public InfoParametre cleDuChemin;

        InfoRoute(DeclRoute decl) {
            this.decl = decl;
        }

        public String nom() {
            return decl.nom();
        }

        /** Vrai si la route porte `connected` : l'hôte ne l'appelle qu'avec un utilisateur, qu'il pose lui-même. */
        public boolean connecte() {
            return decl.connecte();
        }

        /** vrai si le module reçoit le paramètre du chemin, la clé d'une suppression ; jamais celle d'un PATCH. */
        public boolean parChemin() {
            return decl.parametreDeChemin() != null && cleDuChemin == null;
        }

        /**
         * La place que les textes reçus par cette route peuvent prendre dans la mémoire du module, en octets : pour chaque
         * paramètre `Text<a..b>`, b caractères de Limites.OCTETS_PAR_CARACTERE octets au plus (UTF-8), le même nombre que
         * le plafond d'octets de chaque texte. Un seul calcul, pour la borne (Resolveur) et pour la taille déclarée de la
         * mémoire (GenerateurWasm).
         */
        public long octetsDesTextes() {
            long octets = 0;
            for (InfoParametre p : parametres.values()) {
                if (p.type.genre == Type.Genre.TEXT && p.type.borne) {
                    octets = Math.addExact(octets, Math.multiplyExact((long) Limites.OCTETS_PAR_CARACTERE, p.type.max));
                }
            }
            return octets;
        }

        /**
         * le plafond du corps JSON d'une route qui écrit, en octets, un seul calcul pour le Resolveur (la borne), la
         * mémoire du module, son contrôle et le manifeste : les deux accolades ; pour chaque paramètre, sa clé (son nom
         * entre guillemets), `:` et `,`, et sa valeur la plus longue, 20 octets pour un `Int` (`-9223372036854775808`), 5
         * pour un `Bool` (`false`), 38 pour un `Ref<T>` (un uuid entre guillemets), et pour un `Text<a..b>` 6 octets par
         * caractère permis (`\\uXXXX`, la forme la plus longue d'un caractère jusqu'à U+FFFF) plus ses guillemets ; plus
         * Limites.ESPACES_D_UN_CORPS_JSON octets pour les espaces entre les éléments. 0 si la route n'écrit pas.
         */
        public long octetsDuCorps() {
            if (ecriture == null) {
                return 0;
            }
            if (parChemin()) {
                return Limites.OCTETS_D_UN_UUID;
            }
            long octets = 2 + Limites.ESPACES_D_UN_CORPS_JSON;
            for (InfoParametre p : parametres.values()) {
                long valeur;
                switch (p.type.genre) {
                    case INT:
                        valeur = 20;
                        break;
                    case BOOL:
                        valeur = 5;
                        break;
                    case REF:
                        valeur = 38;
                        break;
                    case TEXT:
                        valeur = Math.addExact(2, Math.multiplyExact(6L, p.type.max));
                        break;
                    default:
                        throw new IllegalStateException("paramètre d'une écriture de type " + p.type.decrire());
                }
                octets = Math.addExact(octets, Math.addExact(p.nom().length() + 4L, valeur));
            }
            return octets;
        }
    }

    /**
     * ce qu'une route écrit. création : `T.create {...}` (vrai) ou `T.delete(p)` (faux). Pour une création, colonnes
     * et valeurs vont ensemble, dans l'ordre de la déclaration de la table : chaque colonne que le module donne, et le
     * paramètre qui la donne ; moi : les colonnes que l'hôte lie lui-même à l'utilisateur de l'appel (`me`). La clé
     * n'y est jamais : l'hôte la crée. Pour une suppression : colonnes, la clé seule ; valeurs, son paramètre ; moi,
     * vide. Pour une modification (`T.update(p) {...}`) : colonnes et valeurs comme pour une création, les champs
     * nommés seuls ; moi, vide ; la clé est InfoRoute.cleDuChemin, et la date de la modification est
     * InfoTable.changee.
     */
    public record Ecriture(InfoTable table, Sorte sorte, List<InfoChamp> colonnes, List<InfoParametre> valeurs,
            List<InfoChamp> moi) {

        public boolean creation() {
            return sorte == Sorte.CREATION;
        }

        public boolean modification() {
            return sorte == Sorte.MODIFICATION;
        }
    }

    /** Les trois écritures d'une route : le nom de leur import après `Table.`, et leur verbe dans les messages. */
    public enum Sorte {
        CREATION("create", "crée"), MODIFICATION("update", "modifie"), SUPPRESSION("delete", "supprime");

        public final String methode;
        public final String verbe;

        Sorte(String methode, String verbe) {
            this.methode = methode;
            this.verbe = verbe;
        }
    }

    /** Les routes qui écrivent, dans l'ordre du modèle : une porte JSON et un import d'écriture chacune. */
    public List<InfoRoute> routesQuiEcrivent() {
        List<InfoRoute> r = new ArrayList<>();
        for (InfoRoute route : routes.values()) {
            if (route.ecriture != null) {
                r.add(route);
            }
        }
        return r;
    }

    public static final class InfoParametre {
        public final Parametre decl;
        /** La place du paramètre dans la liste : 0, 1, 2... (un `Text` y prend deux variables du module, voir GenerateurWasm). */
        public final int rang;
        public final Type type;

        InfoParametre(Parametre decl, int rang, Type type) {
            this.decl = decl;
            this.rang = rang;
            this.type = type;
        }

        public String nom() {
            return decl.nom();
        }
    }

    public static final class InfoTable {
        public final DeclTable decl;
        public final Map<String, InfoChamp> champs = new LinkedHashMap<>();
        /** Toutes les règles : d'abord celles de la table, puis celles des extend, dans l'ordre du source. */
        public final List<InfoRegle> regles = new ArrayList<>();
        /** Unisson : les `unique (...)` justes, dans l'ordre du source. */
        public final List<InfoUnicite> unicites = new ArrayList<>();
        /** Le champ de type Id, ou null si la table n'en a pas exactement un (erreur T013). */
        public InfoChamp cle;
        /** le champ `changed`, la date de la dernière modification, ou null. */
        public InfoChamp changee;
        /**
         * La classe des règles d'une opération réunies par OU (table et `extend`), calculée par ControleDesRegles quand
         * l'opération a au moins deux règles jugées ; absente sinon. Elle peut être plus ouverte que chacune des règles
         * seules (une règle `connected` déguisée, coupée entre la table et un `extend`).
         */
        public final Map<Operation, Ouverture.Classe> classeReunie = new java.util.EnumMap<>(Operation.class);

        InfoTable(DeclTable decl) {
            this.decl = decl;
        }

        public String nom() {
            return decl.nom();
        }

        public List<InfoRegle> regles(Operation operation) {
            List<InfoRegle> resultat = new ArrayList<>();
            for (InfoRegle r : regles) {
                if (r.regle.operation() == operation) {
                    resultat.add(r);
                }
            }
            return resultat;
        }
    }

    /** Un `unique (...)` : sa place dans le source, ses champs dans l'ordre écrit. */
    public record InfoUnicite(langage.diagnostic.Position pos, List<InfoChamp> champs) {
    }

    public static final class InfoChamp {
        public final InfoTable table;
        public final Champ decl;
        public final Type type;

        InfoChamp(InfoTable table, Champ decl, Type type) {
            this.table = table;
            this.decl = decl;
            this.type = type;
        }

        public String nom() {
            return decl.nom();
        }
    }

    public static final class InfoRegle {
        public final InfoTable table;
        public final Regle regle;
        /** Vrai si la règle vient d'un bloc extend, faux si elle est écrite dans la table. */
        public final boolean parExtension;
        /**
         * À qui la règle s'ouvre (voir Ouverture), calculé par ControleDesRegles ;
         * null tant que la règle n'a pas été jugée, ou si elle contient une erreur.
         */
        public Ouverture.Classe classe;
        /** Vrai si le contrôle des noms et des types a trouvé une erreur dans cette règle. */
        public boolean malTypee;

        InfoRegle(InfoTable table, Regle regle, boolean parExtension) {
            this.table = table;
            this.regle = regle;
            this.parExtension = parExtension;
        }
    }

    /**
     * Résout un chemin (a.b.c) vu depuis une table : rend la liste des champs traversés,
     * ou null si le chemin est faux. Si journal n'est pas null, l'erreur y est écrite.
     *
     * Règle : on ne traverse qu'un champ déclaré Ref&lt;T&gt; (pas un Id, pas un Secret).
     */
    public List<InfoChamp> resoudreChemin(InfoTable depart, Chemin chemin, Journal journal) {
        List<InfoChamp> resultat = new ArrayList<>();
        InfoTable courante = depart;
        for (int k = 0; k < chemin.segments().size(); k++) {
            Segment segment = chemin.segments().get(k);
            InfoChamp champ = courante.champs.get(segment.nom());
            if (champ == null) {
                if (journal != null) {
                    journal.erreur(Codes.CHAMP_INCONNU, segment.pos(), "La table " + Echappement.nom(courante.nom())
                            + " n'a pas de champ " + Echappement.nom(segment.nom()) + ". Corrige le nom, "
                            + "ou déclare ce champ dans la table.");
                }
                return null;
            }
            resultat.add(champ);
            boolean dernier = k == chemin.segments().size() - 1;
            if (!dernier) {
                if (champ.type.estErreur()) {
                    return null; // déjà signalé à la déclaration du champ
                }
                InfoTable suivante = champ.type.genre == Type.Genre.REF ? tables.get(champ.type.table) : null;
                if (suivante == null) {
                    if (journal != null) {
                        journal.erreur(Codes.TYPE_MAL_EMPLOYE, segment.pos(), "Le champ "
                                + Echappement.nom(segment.nom()) + " n'est pas une référence (`Ref<Table>`) : "
                                + "on ne peut pas écrire un point après lui.");
                    }
                    return null;
                }
                courante = suivante;
            }
        }
        return resultat;
    }

    /** Le type d'un chemin vu depuis une table, ou null s'il est faux (sans rien rapporter). */
    public Type typeDuChemin(InfoTable depart, Chemin chemin) {
        List<InfoChamp> champs = resoudreChemin(depart, chemin, null);
        return champs == null ? null : champs.get(champs.size() - 1).type;
    }


    /**
     * Les colonnes qu'une lecture de la table rapporte, dans l'ordre de la déclaration : toutes sauf les `Secret`, que
     * le rôle applicatif ne peut pas lire. La même liste donne les droits de lecture du schéma
     * (GenerateurSql.lisibles) et les colonnes de la requête préparée du module : une seule écriture de la règle.
     */
    public static List<InfoChamp> colonnesLues(InfoTable table) {
        List<InfoChamp> resultat = new ArrayList<>();
        for (InfoChamp c : table.champs.values()) {
            if (c.type.genre != Type.Genre.SECRET) {
                resultat.add(c);
            }
        }
        return resultat;
    }

    /** Un autre type n'est jamais lu. */
    public static int octetsDansLeBloc(Type type) {
        switch (type.genre) {
            case ID:
            case REF:
                return 16;
            case INT:
                return 8;
            case BOOL:
                return 1;
            case TEXT:
            case EMAIL:
                return 8;
            default:
                throw new IllegalStateException("colonne de type " + type.decrire() + " dans une ligne lue");
        }
    }

    /** La taille du bloc d'une ligne lue : la somme de ses colonnes, dans l'ordre, sans alignement. */
    public static int octetsDUnBloc(InfoTable table) {
        int octets = 0;
        for (InfoChamp c : colonnesLues(table)) {
            octets += octetsDansLeBloc(c.type);
        }
        return octets;
    }

    /** Le plus d'octets qu'un texte de cette colonne prend : 4 par caractère permis (UTF-8) ; 0 si ce n'est pas un texte. */
    public static long octetsDuTexte(Type type) {
        if (type.genre == Type.Genre.TEXT) {
            return Math.multiplyExact((long) Limites.OCTETS_PAR_CARACTERE, type.max);
        }
        if (type.genre == Type.Genre.EMAIL) {
            return (long) Limites.OCTETS_PAR_CARACTERE * Limites.EMAIL_MAX;
        }
        return 0;
    }

    /**
     * La place que les lignes d'une lecture de la table peuvent prendre dans la mémoire du module, en octets (depuis
     * les bornes des types et le plafond de lignes) : Limites.LIGNES_PAR_LECTURE blocs, plus, pour chacun, ses textes
     * au plus long. Un seul calcul, pour la borne (Resolveur), la mémoire et la zone du module (GenerateurWasm).
     */
    public static long octetsDUneLecture(InfoTable table) {
        long ligne = octetsDUnBloc(table);
        for (InfoChamp c : colonnesLues(table)) {
            ligne = Math.addExact(ligne, octetsDuTexte(c.type));
        }
        return Math.multiplyExact(ligne, (long) Limites.LIGNES_PAR_LECTURE);
    }

    /** la place des textes d'une ligne lue, au plus long, en octets. */
    private static long octetsDesTextesDUneLigne(InfoTable table) {
        long octets = 0;
        for (InfoChamp c : colonnesLues(table)) {
            octets = Math.addExact(octets, octetsDuTexte(c.type));
        }
        return octets;
    }

    /**
     * le plus d'octets que les textes d'une page prennent en tout : Limites.OCTETS_DES_TEXTES_D_UNE_PAGE, ou ceux
     * d'une seule ligne au plus long s'ils le passent (une page a au moins une ligne), et jamais plus que ceux de
     * Limites.LIGNES_PAR_PAGE lignes.
     */
    public static long octetsDesTextesDUnePage(InfoTable table) {
        long ligne = octetsDesTextesDUneLigne(table);
        return Math.min(Math.multiplyExact(ligne, (long) Limites.LIGNES_PAR_PAGE),
                Math.max(ligne, Limites.OCTETS_DES_TEXTES_D_UNE_PAGE));
    }

    /** la zone des lignes d'une page : ses blocs, puis ses textes. */
    public static long octetsDeLaZoneDUnePage(InfoTable table) {
        return Math.addExact((long) Limites.LIGNES_PAR_PAGE * octetsDUnBloc(table), octetsDesTextesDUnePage(table));
    }

    /**
     * la place du JSON d'une page, au plus long : `{"lignes":[` et `],"suite":"<clé>"}` (59 octets) ; pour chaque
     * ligne, ses accolades et sa virgule (3), et pour chaque colonne son nom entre guillemets, `:` et `,`, et sa
     * valeur sans les octets d'un texte (une clé 38, un `Int` 20, un `Bool` 5, un texte ses deux guillemets) ; plus 6
     * octets par octet de texte (la forme `\\u00XX`, la plus longue).
     */
    public static long octetsDuJsonDUnePage(InfoTable table) {
        long ligne = 3;
        for (InfoChamp c : colonnesLues(table)) {
            ligne += c.nom().length() + 4;
            switch (c.type.genre) {
                case ID:
                case REF:
                    ligne += Limites.OCTETS_D_UN_UUID + 2;
                    break;
                case INT:
                    ligne += 20;
                    break;
                case BOOL:
                    ligne += 5;
                    break;
                default:
                    ligne += 2;
                    break;
            }
        }
        return 59 + Limites.LIGNES_PAR_PAGE * ligne + Math.multiplyExact(6L, octetsDesTextesDUnePage(table));
    }

    /** Les tables lues par les routes, chacune une fois, dans l'ordre de la première route qui la lit. */
    public List<InfoTable> tablesLues() {
        List<InfoTable> resultat = new ArrayList<>();
        for (InfoRoute r : routes.values()) {
            if (r.tableLue != null && !resultat.contains(r.tableLue)) {
                resultat.add(r.tableLue);
            }
        }
        return resultat;
    }
}
