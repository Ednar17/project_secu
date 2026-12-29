package langage.semantique;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import langage.Limites;
import langage.diagnostic.Codes;
import langage.diagnostic.Echappement;
import langage.diagnostic.Journal;
import langage.diagnostic.Position;
import langage.lexique.MotCle;
import langage.semantique.Modele.Ecriture;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoParametre;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoRoute;
import langage.semantique.Modele.InfoTable;
import langage.syntaxe.Afficheur;
import langage.syntaxe.Arbre.Addition;
import langage.syntaxe.Arbre.Calcul;
import langage.syntaxe.Arbre.Champ;
import langage.syntaxe.Arbre.ComparaisonDEntiers;
import langage.syntaxe.Arbre.Creation;
import langage.syntaxe.Arbre.DeclBadge;
import langage.syntaxe.Arbre.DeclExtension;
import langage.syntaxe.Arbre.DeclRoute;
import langage.syntaxe.Arbre.DeclTable;
import langage.syntaxe.Arbre.DeclType;
import langage.syntaxe.Arbre.Declaration;
import langage.syntaxe.Arbre.Lecture;
import langage.syntaxe.Arbre.Filtre;
import langage.syntaxe.Arbre.LectureDeTable;
import langage.syntaxe.Arbre.Litteral;
import langage.syntaxe.Arbre.Membre;
import langage.syntaxe.Arbre.Operation;
import langage.syntaxe.Arbre.Parametre;
import langage.syntaxe.Arbre.Programme;
import langage.syntaxe.Arbre.Regle;
import langage.syntaxe.Arbre.Segment;
import langage.syntaxe.Arbre.Soustraction;
import langage.syntaxe.Arbre.Modification;
import langage.syntaxe.Arbre.Suppression;
import langage.syntaxe.Arbre.TypeBorne;
import langage.syntaxe.Arbre.TypeListe;
import langage.syntaxe.Arbre.TypeNomme;
import langage.syntaxe.Arbre.TypeRef;
import langage.syntaxe.Arbre.TypeSecret;
import langage.syntaxe.Arbre.TypeSyntaxe;
import langage.syntaxe.Arbre.Unicite;

/**
 * Résolution des noms : construit la table des symboles (Modele) à partir de l'arbre.
 *
 * Cinq passes, dans cet ordre :
 *  1. déclarer les noms de tables et d'alias (un seul espace de noms, doublons refusés) ;
 *  2. vérifier chaque alias pour lui-même (cycles, chaînes trop longues, types inconnus) ;
 *  3. résoudre le type de chaque champ, vérifier la clé Id ;
 *  4. rattacher les règles : celles de la table, puis celles des extend ;
 *  5. les routes : doublons, paramètres (ni une table, ni un type), types (`Int`, `Bool`, `Text`), mémoire des
 *     textes, noms et types du corps ; ou, pour une route qui lit une table, la table, le résultat `List<Table>`,
 *     `connected` et la mémoire des lignes (resoudreUneLecture).
 *
 * L'ordre des déclarations dans le source ne compte pas : un alias ou une table
 * peut être utilisé avant sa déclaration. Une route n'a pas de nom dans l'espace
 * des tables et des types : elle est désignée par sa méthode et son chemin.
 */
public final class Resolveur {

    /** Les noms de types du langage : aucun alias ni table ne peut les reprendre. */
    private static final Set<String> NOMS_DU_LANGAGE = Set.of("Id", "Bool", "Int", "Text", "Email", "Ref", "Secret",
            "List");

    /**
     * Les colonnes internes de PostgreSQL : il refuse toute colonne de ce nom, même entre guillemets. Refusées ici à
     * la casse près (le plus strict).
     */
    private static final Set<String> COLONNES_SYSTEME = Set.of("tableoid", "xmin", "cmin", "xmax", "cmax", "ctid");

    private final Programme programme;
    private final Journal journal;
    private final Modele modele = new Modele();

    // État de la résolution de type en cours (voir resoudre).
    private String aliasDeDepart;
    private boolean cycleDetecte;
    private boolean chaineTropLongue;

    public Resolveur(Programme programme, Journal journal) {
        this.programme = programme;
        this.journal = journal;
    }

    /** Joue toutes les passes de résolution et rend le modèle. */
    public Modele resoudre() {
        declarerLesNoms();
        verifierLesAlias();
        resoudreLesChamps();
        resoudreLesUnicites();
        resoudreLeBadge();
        rattacherLesRegles();
        resoudreLesRoutes();
        return modele;
    }

    // ------------------------------------------------------------------ le badge

    static final long SESSION_MIN = 60_000L;
    static final long SESSION_MAX = 24 * 3_600_000L;
    static final long ESSAIS_MAX = 20;
    /** À rouvrir le jour où le badge a un second facteur. */
    static final long MOT_DE_PASSE_MIN = 15;
    /** Le plus long mot de passe que le badge accepte : la borne du lecteur du corps de `POST /badge/login`. */
    static final long MOT_DE_PASSE_MAX = 200;

    /**
     * au plus un bloc `badge` ; sa table est `User`, qui n'a que sa clé, l'identifiant (un champ `Email`) et le secret
     * (un champ `Secret<Text<a..b>>`, a au moins 15, b au plus 200) : la commande de création d'un compte ne saurait
     * pas remplir un autre champ ; les durées et le nombre d'essais dans leurs bornes. Les chemins `/badge` et
     * au-dessous sont réservés aux routes fixes de l'hôte, avec ou sans bloc. Toute faute est T021.
     */
    private void resoudreLeBadge() {
        DeclBadge premier = null;
        for (Declaration d : programme.declarations()) {
            if (d instanceof DeclRoute r && (r.chemin().equals("/badge") || r.chemin().startsWith("/badge/"))) {
                journal.erreur(Codes.BADGE_INVALIDE, r.posChemin(), "Le chemin " + Echappement.nom(r.chemin())
                        + " est réservé au badge : `/badge` et ce qui est dessous sont les routes fixes de l'hôte "
                        + "(`POST /badge/login`, `POST /badge/logout`, `GET /badge`). Choisis un autre chemin.");
            }
            if (!(d instanceof DeclBadge b)) {
                continue;
            }
            if (premier != null) {
                journal.erreur(Codes.BADGE_INVALIDE, b.pos(), "Il y a déjà un bloc `badge` (ligne "
                        + premier.pos().ligne() + ") : un source n'en a qu'un. Réunis-les.");
                continue;
            }
            premier = b;
        }
        if (premier == null) {
            return;
        }
        DeclBadge b = premier;
        if (!b.table().equals(Modele.TABLE_DES_UTILISATEURS)) {
            journal.erreur(Codes.BADGE_INVALIDE, b.posTable(), "Le badge connecte des lignes de la table `User`, celle "
                    + "que désigne `me` : écris `table: User`, pas " + Echappement.nom(b.table()) + ".");
            return;
        }
        InfoTable table = modele.tables.get(b.table());
        if (table == null) {
            journal.erreur(Codes.BADGE_INVALIDE, b.posTable(), "La table `User` n'est pas déclarée : le badge connecte "
                    + "ses lignes. Déclare-la, avec sa clé, l'identifiant et le secret.");
            return;
        }
        boolean juste = true;
        InfoChamp login = table.champs.get(b.login());
        if (login == null || login.type.genre != Type.Genre.EMAIL) {
            journal.erreur(Codes.BADGE_INVALIDE, b.posLogin(), login == null
                    ? "La table `User` n'a pas de champ " + Echappement.nom(b.login()) + " : `login` nomme son champ `Email`."
                    : "Le champ " + Echappement.nom(b.login()) + " est de type " + login.type.decrire() + " : `login` "
                            + "nomme un champ `Email` de `User`.");
            juste = false;
        }
        InfoChamp secret = table.champs.get(b.secret());
        Type interne = secret == null ? null : secret.type.interne;
        if (secret == null || secret.type.genre != Type.Genre.SECRET || interne == null
                || interne.genre != Type.Genre.TEXT || !interne.borne) {
            journal.erreur(Codes.BADGE_INVALIDE, b.posSecret(), secret == null
                    ? "La table `User` n'a pas de champ " + Echappement.nom(b.secret()) + " : `secret` nomme son champ "
                            + "`Secret<Text<a..b>>`, le mot de passe."
                    : "Le champ " + Echappement.nom(b.secret()) + " est de type " + secret.type.decrire() + " : `secret` "
                            + "nomme un champ `Secret<Text<a..b>>` de `User` (le mot de passe, avec ses bornes).");
            juste = false;
        } else if (interne.min < MOT_DE_PASSE_MIN || interne.max > MOT_DE_PASSE_MAX) {
            journal.erreur(Codes.BADGE_INVALIDE, b.posSecret(), "Le mot de passe " + Echappement.nom(b.secret())
                    + " a les bornes " + interne.min + ".." + interne.max + " : le badge accepte de "
                    + MOT_DE_PASSE_MIN + " à " + MOT_DE_PASSE_MAX + " caractères (" + MOT_DE_PASSE_MIN + " au moins : le mot "
                    + "de passe est le seul facteur de connexion). Resserre ces bornes.");
            juste = false;
        }
        // Les champs de trop ne sont cherchés que si l'identifiant et le secret nomment des champs : sinon le champ que
        // l'auteur voulait nommer serait dit « de trop », une seconde erreur pour la même faute.
        for (InfoChamp c : login == null || secret == null ? List.<InfoChamp>of() : table.champs.values()) {
            if (c != table.cle && c != login && c != secret) {
                journal.erreur(Codes.BADGE_INVALIDE, c.decl.pos(), "Avec un bloc `badge`, la table `User` n'a que sa "
                        + "clé, l'identifiant et le secret : la commande qui crée un compte ne saurait pas remplir "
                        + Echappement.nom(c.nom()) + ". Mets ce champ dans une autre table, qui désigne `User` par un "
                        + "`Ref<User>`.");
                juste = false;
            }
        }
        boolean sessionJuste = b.session() >= SESSION_MIN && b.session() <= SESSION_MAX;
        if (!sessionJuste) {
            journal.erreur(Codes.BADGE_INVALIDE, b.posSession(), "Une session dure de 1 min à 24 h : "
                    + dureeLisible(b.session()) + " est hors de ces bornes.");
            juste = false;
        }
        // Une session hors bornes est déjà dite : l'inactivité n'est alors comparée qu'au plafond des sessions.
        if (b.inactivite() < SESSION_MIN || b.inactivite() > (sessionJuste ? b.session() : SESSION_MAX)) {
            journal.erreur(Codes.BADGE_INVALIDE, b.posInactivite(), "L'inactivité (`idle`) dure au moins 1 min, et "
                    + "pas plus que la session : " + dureeLisible(b.inactivite()) + " est hors de ces "
                    + "bornes.");
            juste = false;
        }
        if (b.essais() < 1 || b.essais() > ESSAIS_MAX) {
            journal.erreur(Codes.BADGE_INVALIDE, b.posEssais(), "Le nombre d'essais de connexion par adresse va de 1 à "
                    + ESSAIS_MAX + " par fenêtre : " + b.essais() + " est hors de ces bornes.");
            juste = false;
        }
        if (juste && table.cle != null) {
            modele.badge = new Modele.InfoBadge(b, table, table.cle, login, secret);
        }
    }

    /** Une durée du bloc `badge`, pour un message : en millisecondes, ou « trop grande ». */
    private static String dureeLisible(long ms) {
        return ms == Long.MAX_VALUE ? "une durée démesurée" : "`" + ms + " ms`";
    }

    // ------------------------------------------------------------------ passe 1 : les noms

    private void declarerLesNoms() {
        // nom en minuscules -> première déclaration : sert à refuser Note et note ensemble.
        Map<String, Declaration> dejaVus = new HashMap<>();
        for (Declaration d : programme.declarations()) {
            if (journal.plein()) {
                return;
            }
            if (d instanceof DeclExtension || d instanceof DeclRoute || d instanceof DeclBadge) {
                continue;
            }
            String quoi = d instanceof DeclTable ? "une table" : "un type";
            if (NOMS_DU_LANGAGE.contains(d.nom())) {
                journal.erreur(Codes.NOM_EN_DOUBLE, d.pos(), Echappement.nom(d.nom())
                        + " est un type du langage : " + quoi + " ne peut pas porter ce nom. Choisis-en un autre.");
                continue;
            }
            // Un nom refusé pour sa forme est tout de même enregistré : l'erreur est dite une fois, ici,
            // et ceux qui l'utilisent (`Ref<pg_x>`, un champ de ce type) ne donnent pas une seconde erreur.
            if (!refuserSosie(d.nom(), d.pos()) && minuscules(d.nom()).startsWith("pg_")) {
                journal.erreur(Codes.NOM_REFUSE_PAR_POSTGRESQL, d.pos(), "Le nom " + Echappement.nom(d.nom())
                        + " commence par `pg_`, le préfixe des tables internes de PostgreSQL : il pourrait désigner "
                        + "une table du système. Choisis un autre nom.");
            }
            Declaration premiere = dejaVus.get(minuscules(d.nom()));
            if (premiere != null) {
                String detail = premiere.nom().equals(d.nom())
                        ? "est déjà déclaré"
                        : "ne diffère de " + Echappement.nom(premiere.nom()) + " que par les majuscules, déclaré";
                journal.erreur(Codes.NOM_EN_DOUBLE, d.pos(), "Le nom " + Echappement.nom(d.nom()) + " " + detail
                        + " ligne " + premiere.pos().ligne() + ". Tables et types partagent les mêmes noms : "
                        + "renomme l'un des deux.");
                continue;
            }
            dejaVus.put(minuscules(d.nom()), d);
            if (d instanceof DeclTable t) {
                modele.tables.put(t.nom(), new InfoTable(t));
            } else if (d instanceof DeclType a) {
                modele.alias.put(a.nom(), a);
            }
        }
    }

    // ------------------------------------------------------------------ passe 2 : les alias

    private void verifierLesAlias() {
        for (DeclType a : modele.alias.values()) {
            if (journal.plein()) {
                return;
            }
            aliasDeDepart = a.nom();
            cycleDetecte = false;
            chaineTropLongue = false;
            Set<String> enCours = new LinkedHashSet<>();
            enCours.add(a.nom());
            resoudre(a.type(), null, enCours, false);
            if (cycleDetecte) {
                journal.erreur(Codes.CYCLE_D_ALIAS, a.pos(), "Le type " + Echappement.nom(a.nom())
                        + " se définit par lui-même (cycle d'alias). Donne-lui un vrai type, par exemple `Text<1..200>`.");
            } else if (chaineTropLongue) {
                journal.erreur(Codes.CHAINE_D_ALIAS_TROP_LONGUE, a.pos(), "Le type " + Echappement.nom(a.nom())
                        + " passe par plus de " + Limites.MAX_CHAINE_ALIAS + " alias à la suite. Raccourcis la chaîne.");
            }
        }
        aliasDeDepart = null;
    }

    // ------------------------------------------------------------------ passe 3 : les champs

    private void resoudreLesChamps() {
        for (InfoTable table : modele.tables.values()) {
            if (journal.plein()) {
                return;
            }
            Map<String, Champ> dejaVus = new HashMap<>();
            int nbCles = 0;
            for (Champ c : table.decl.champs()) {
                Champ premier = dejaVus.get(minuscules(c.nom()));
                if (premier != null) {
                    String detail = premier.nom().equals(c.nom())
                            ? "est déclaré deux fois"
                            : "ne diffère de " + Echappement.nom(premier.nom()) + " que par les majuscules";
                    journal.erreur(Codes.CHAMP_EN_DOUBLE, c.pos(), "Le champ " + Echappement.nom(c.nom()) + " "
                            + detail + " dans la table " + Echappement.nom(table.nom()) + " (première fois ligne "
                            + premier.pos().ligne() + "). Supprime ou renomme l'un des deux.");
                    continue;
                }
                dejaVus.put(minuscules(c.nom()), c);
                if (refuserSosie(c.nom(), c.pos())) {
                    continue;
                }
                if (COLONNES_SYSTEME.contains(minuscules(c.nom()))) {
                    journal.erreur(Codes.NOM_REFUSE_PAR_POSTGRESQL, c.pos(), "Le champ " + Echappement.nom(c.nom())
                            + " porte le nom d'une colonne interne de PostgreSQL (tableoid, xmin, cmin, xmax, cmax, "
                            + "ctid) : la base refuserait la table. Choisis un autre nom.");
                    continue;
                }
                Type type = resoudre(c.type(), table, new LinkedHashSet<>(), false);
                if (c.date() && !type.estErreur() && !peutPorterLHeure(type)) {
                    journal.erreur(Codes.DATE_INVALIDE, c.pos(), "Le champ " + Echappement.nom(c.nom()) + " est `now` : la base y "
                            + "met l'heure de la création, en secondes depuis 1970 (UTC). Il est un `Int`, sans bornes ou dont "
                            + "les bornes contiennent 0 et " + Limites.DATE_MAX + " (l'an 9999) ; celui-ci est " + ecrit(type)
                            + ". Des bornes plus étroites feraient un jour échouer toute création.");
                }
                if (c.pseudo() && !type.estErreur() && !(type.genre == Type.Genre.TEXT && type.borne && type.min >= 1)) {
                    journal.erreur(Codes.PSEUDO_INVALIDE, c.pos(), "Le champ " + Echappement.nom(c.nom()) + " est `handle`, un nom "
                            + "public : il est un `Text` borné, d'un caractère au moins (`Text<3..30>`) ; celui-ci est "
                            + ecrit(type) + ".");
                }
                InfoChamp info = new InfoChamp(table, c, type);
                table.champs.put(c.nom(), info);
                if (c.changee() && !type.estErreur() && !peutPorterLHeure(type)) {
                    journal.erreur(Codes.DATE_INVALIDE, c.pos(), "Le champ " + Echappement.nom(c.nom()) + " est `changed` : il "
                            + "porte l'heure de la dernière modification, en secondes depuis 1970 (UTC), 0 avant la première. Il est "
                            + "un `Int`, sans bornes ou dont les bornes contiennent 0 et " + Limites.DATE_MAX + " (l'an 9999) ; "
                            + "celui-ci est " + ecrit(type) + ".");
                } else if (c.changee() && table.changee != null) {
                    journal.erreur(Codes.DATE_INVALIDE, c.pos(), "La table " + Echappement.nom(table.nom()) + " a déjà un champ "
                            + "`changed`, " + Echappement.nom(table.changee.nom()) + " : une ligne n'a qu'une date de dernière "
                            + "modification.");
                } else if (c.changee()) {
                    table.changee = info;
                }
                if (type.genre == Type.Genre.ID) {
                    nbCles++;
                    if (nbCles == 1) {
                        table.cle = info;
                    } else {
                        journal.erreur(Codes.CLE_ID, c.pos(), "La table " + Echappement.nom(table.nom())
                                + " a déjà un champ `Id` (" + Echappement.nom(table.cle.nom())
                                + "). Une table n'en a qu'un : pour désigner une autre ligne, écris `Ref<Table>`.");
                    }
                }
            }
            if (nbCles == 0) {
                journal.erreur(Codes.CLE_ID, table.decl.pos(), "La table " + Echappement.nom(table.nom())
                        + " n'a pas de champ `Id`. Ajoute par exemple `id: Id`.");
            } else if (nbCles > 1) {
                table.cle = null;
            }
        }
    }

    private static boolean peutPorterLHeure(Type t) {
        return t.genre == Type.Genre.INT && (!t.borne || t.min <= 0 && t.max >= Limites.DATE_MAX);
    }

    /**
     * Unisson : les `unique (...)`. Chaque champ existe (T006), une fois, et ses valeurs se comparent : `Ref`, `Int`,
     * `Bool` ou un `Text` court. Jamais la clé (déjà unique), un `Email` ni un `Secret` : l'unicité dirait qui a un
     * compte.
     */
    private void resoudreLesUnicites() {
        for (InfoTable table : modele.tables.values()) {
            Set<Set<String>> dejaVues = new HashSet<>();
            for (Unicite u : table.decl.unicites()) {
                List<InfoChamp> champs = new java.util.ArrayList<>();
                boolean faute = false;
                long textes = 0;
                for (Segment s : u.champs()) {
                    InfoChamp c = table.champs.get(s.nom());
                    if (c == null) {
                        journal.erreur(Codes.CHAMP_INCONNU, s.pos(), "La table " + Echappement.nom(table.nom()) + " n'a pas de "
                                + "champ " + Echappement.nom(s.nom()) + ".");
                        faute = true;
                    } else if (c.type.estErreur()) {
                        faute = true;
                    } else if (champs.contains(c)) {
                        journal.erreur(Codes.UNICITE_INVALIDE, s.pos(), "Le champ " + Echappement.nom(s.nom()) + " est deux fois "
                                + "dans ce `unique`.");
                        faute = true;
                    } else if (c.type.genre == Type.Genre.ID || c.type.genre == Type.Genre.EMAIL
                            || c.type.genre == Type.Genre.SECRET) {
                        journal.erreur(Codes.UNICITE_INVALIDE, s.pos(), "Le champ " + Echappement.nom(s.nom()) + " ("
                                + c.type.decrire() + ") ne se met pas dans un `unique` : une clé `Id` est déjà unique, et le "
                                + "refus d'un `Email` ou d'un `Secret` en double dirait qu'un autre l'a déjà.");
                        faute = true;
                    } else {
                        textes += Modele.octetsDuTexte(c.type);
                        champs.add(c);
                    }
                }
                if (faute) {
                    continue;
                }
                if (textes > Limites.OCTETS_DES_TEXTES_D_UNE_UNICITE) {
                    journal.erreur(Codes.UNICITE_INVALIDE, u.pos(), "Les textes de ce `unique` peuvent faire " + textes
                            + " octets, plus que les " + Limites.OCTETS_DES_TEXTES_D_UNE_UNICITE + " qu'un index de la base "
                            + "tient sûrement : réduis la borne d'un texte, ou retire-le.");
                    continue;
                }
                Set<String> noms = new HashSet<>();
                champs.forEach(c -> noms.add(c.nom()));
                if (!dejaVues.add(noms)) {
                    journal.erreur(Codes.UNICITE_INVALIDE, u.pos(), "La table " + Echappement.nom(table.nom()) + " a déjà un "
                            + "`unique` sur ces champs. Supprime l'un des deux.");
                    continue;
                }
                table.unicites.add(new Modele.InfoUnicite(u.pos(), List.copyOf(champs)));
            }
            for (InfoChamp c : table.champs.values()) {
                // Écrit dans le source ou non : un `unique` refusé plus haut a déjà son erreur.
                if (c.decl.pseudo() && table.decl.unicites().stream().noneMatch(u -> u.champs().stream().anyMatch(
                        s -> s.nom().equals(c.nom())))) {
                    journal.erreur(Codes.PSEUDO_INVALIDE, c.decl.pos(), "Le champ " + Echappement.nom(c.nom()) + " est `handle`, "
                            + "mais dans aucun `unique (...)` : deux lignes pourraient porter le même nom, ou deux noms qui se "
                            + "ressemblent. Ajoute `unique (" + c.nom() + ")` à la table.");
                }
            }
        }
    }

    // ------------------------------------------------------------------ passe 4 : les règles

    private void rattacherLesRegles() {
        for (InfoTable table : modele.tables.values()) {
            ajouterRegles(table, table.decl.regles(), false, "la table " + Echappement.nom(table.nom()));
        }
        for (Declaration d : programme.declarations()) {
            if (journal.plein()) {
                return;
            }
            if (d instanceof DeclExtension e) {
                InfoTable table = modele.tables.get(e.nom());
                if (table == null) {
                    String aide = modele.alias.containsKey(e.nom())
                            ? Echappement.nom(e.nom()) + " est un type, pas une table."
                            : "La table " + Echappement.nom(e.nom()) + " n'existe pas.";
                    journal.erreur(Codes.EXTEND_TABLE_INCONNUE, e.pos(), aide
                            + " `extend` ne peut compléter qu'une table déclarée avec `table`.");
                    continue;
                }
                ajouterRegles(table, e.regles(), true, "ce bloc `extend`");
            }
        }
    }

    /**
     * Dans la table elle-même, une opération n'a qu'une règle (T004) : la table dit sa règle de base une fois.
     * Dans un bloc `extend`, la même opération peut revenir : les règles s'ajoutent, exactement comme
     * si elles étaient dans deux blocs `extend`.
     */
    private void ajouterRegles(InfoTable table, List<Regle> regles, boolean parExtension, String bloc) {
        Map<Operation, Regle> dejaVues = new EnumMap<>(Operation.class);
        for (Regle r : regles) {
            Regle premiere = dejaVues.get(r.operation());
            if (premiere != null && !parExtension) {
                journal.erreur(Codes.REGLE_EN_DOUBLE, r.pos(), "Il y a déjà une règle `access "
                        + r.operation().motCle.texte + "` dans " + bloc + " (ligne " + premiere.pos().ligne()
                        + "). Réunis les deux conditions avec `or` ou `and`, selon ce que tu veux dire.");
                continue;
            }
            dejaVues.put(r.operation(), r);
            table.regles.add(new InfoRegle(table, r, parExtension));
        }
    }

    // ------------------------------------------------------------------ passe 5 : les routes

    private void resoudreLesRoutes() {
        // Les tables lues par les routes déjà vues : un import chacune, Limites.MAX_TABLES_LUES au plus.
        Set<String> tablesLues = new LinkedHashSet<>();
        // Les écritures des routes déjà vues, `Note.create` ou `Note.delete` : un import chacune.
        Map<String, InfoRoute> ecritures = new java.util.LinkedHashMap<>();
        // les routes à paramètre de chemin déjà vues.
        List<InfoRoute> cheminsAParametre = new java.util.ArrayList<>();
        int filtrees = 0;
        for (Declaration d : programme.declarations()) {
            if (journal.plein()) {
                return;
            }
            if (!(d instanceof DeclRoute r)) {
                continue;
            }
            InfoRoute premiere = modele.routes.get(r.nom());
            if (premiere != null) {
                journal.erreur(Codes.ROUTE_EN_DOUBLE, r.pos(), "La route " + Echappement.nom(r.nom())
                        + " est déjà déclarée ligne " + premiere.decl.pos().ligne() + ". Deux routes ne peuvent pas "
                        + "avoir la même méthode et le même chemin : change le chemin de l'une des deux.");
                continue;
            }
            // deux routes qui reconnaîtraient la même adresse. `/notes/:id` prend tout segment sous `/notes/` : ni un autre
            // paramètre, ni un chemin fixe ne s'y ajoute (l'hôte n'aurait pas à choisir).
            InfoRoute recouvre = null;
            for (InfoRoute x : r.parametreDeChemin() != null ? modele.routes.values() : cheminsAParametre) {
                if (x.decl.memesAdresses(r)) {
                    recouvre = x;
                    break;
                }
            }
            if (recouvre != null) {
                journal.erreur(Codes.ROUTE_EN_DOUBLE, r.pos(), "La route " + Echappement.nom(r.nom())
                        + " reconnaît les mêmes adresses que la route " + Echappement.nom(recouvre.nom()) + ", déclarée "
                        + "ligne " + recouvre.decl.pos().ligne() + " : un paramètre de chemin (`:nom`) prend tout segment "
                        + "à sa place. Change le chemin de l'une des deux.");
                continue;
            }
            InfoRoute route = new InfoRoute(r);
            if (r.parametreDeChemin() != null) {
                cheminsAParametre.add(route);
            }
            modele.routes.put(r.nom(), route);
            if (r.calcul() instanceof LectureDeTable lecture) {
                // une route qui lit une table. L'analyseur garantit que la lecture est son corps entier, et qu'elle n'a de paramètre que
                // pour un filtre.
                if (lecture.filtre() != null && ++filtrees > Limites.MAX_LECTURES_FILTREES) {
                    journal.erreur(Codes.TROP_D_ELEMENTS, r.pos(), "Plus de " + Limites.MAX_LECTURES_FILTREES
                            + " routes filtrent une lecture. Découpe le source.");
                    return;
                }
                resoudreUneLecture(route, lecture, tablesLues);
                continue;
            }
            // une route qui écrit (l'analyseur garantit que l'écriture est son corps entier, POST pour `create`, PATCH pour
            // `update`, DELETE pour `delete`) ; ses paramètres et son résultat peuvent être des `Ref<Table>`.
            boolean ecrit = sorteDe(r.calcul()) != null;
            // Les noms déjà refusés (doublon, sosie) : le corps qui les emploie ne donne pas une seconde erreur.
            Set<String> refuses = new java.util.HashSet<>();
            Map<String, Parametre> dejaVus = new HashMap<>();
            for (Parametre p : r.parametres()) {
                Parametre premier = dejaVus.get(minuscules(p.nom()));
                if (premier != null) {
                    String detail = premier.nom().equals(p.nom())
                            ? "est déclaré deux fois"
                            : "ne diffère de " + Echappement.nom(premier.nom()) + " que par les majuscules";
                    journal.erreur(Codes.PARAMETRE_EN_DOUBLE, p.pos(), "Le paramètre " + Echappement.nom(p.nom()) + " "
                            + detail + " dans la route " + Echappement.nom(r.nom()) + " (première fois ligne "
                            + premier.pos().ligne() + "). Renomme l'un des deux.");
                    refuses.add(minuscules(p.nom()));
                    continue;
                }
                dejaVus.put(minuscules(p.nom()), p);
                // Un nom refusé garde sa place, de type ERREUR : le corps qui l'emploie ne donne pas une seconde erreur.
                boolean refuse = refuserSosie(p.nom(), p.pos()) || refuserNomPris(p);
                Type type = refuse ? Type.ERREUR : typeDeRoute(p.type(), "un paramètre", ecrit);
                route.parametres.put(p.nom(), new InfoParametre(p, route.parametres.size(), type));
            }
            // Une route qui écrit reçoit ses textes dans son corps JSON, décodés en place : sa mémoire est celle du corps,
            // mesurée par resoudreUneEcriture (6 octets par caractère permis), et non 4 octets par caractère reçu.
            if (!ecrit) {
                refuserTropDeMemoire(route);
            }
            route.resultat = typeDeRoute(r.resultat(), "le résultat", ecrit);
            if (ecrit) {
                resoudreUneEcriture(route, refuses, ecritures);
                continue;
            }
            Type calcule = typeDuCalcul(route, refuses, r.calcul());
            if (!calcule.estErreur() && !route.resultat.estErreur() && calcule.genre != route.resultat.genre) {
                journal.erreur(Codes.TYPES_INCOMPATIBLES, r.calcul().pos(), "Cette route rend " + calcule.decrire()
                        + ", mais son résultat est déclaré `" + texteDuType(r.resultat()) + "` : le calcul et le "
                        + "résultat doivent être du même type (`Int`, `Bool` ou `Text`, les bornes à part).");
            }
        }
        // l'hôte admet 16 imports en tout (le refus, une lecture par table lue, une écriture par route qui écrit) ; au-delà,
        // B002 sur la première route qui écrit de trop.
        int place = Limites.MAX_TABLES_LUES - tablesLues.size();
        int rang = 0;
        for (InfoRoute route : ecritures.values()) {
            if (rang++ == place) {
                journal.erreur(Codes.TROP_D_ELEMENTS, route.decl.pos(), "La route " + Echappement.nom(route.nom())
                        + " ajoute une écriture de trop : un module a au plus " + Limites.MAX_TABLES_LUES + " imports de "
                        + "lecture et d'écriture (un par table lue, un par route qui écrit ; l'hôte en admet 16 en tout, "
                        + "le refus compris). Découpe le source.");
                route.ecriture = null;
                return;
            }
        }
    }

    /**
     * une route qui écrit, `route POST /x connected (...) -> Ref<T> { return T.create { champ: valeur, ... } }` ou
     * `route DELETE /x connected (p: Ref<T>) -> Ref<T> { return T.delete(p) }`. Elle porte `connected` (S015 sinon :
     * aucune écriture sans utilisateur), qui suppose la table `User` (T009) ; la table existe (T017) et n'est pas
     * `User` (X001 : les comptes attendront les badges) ; le résultat déclaré est `Ref<T>` (T008), la clé de la ligne
     * créée ou supprimée ; une seule route crée, une seule supprime, dans chaque table (X001). Une modification : voir
     * modification(). Le corps JSON le plus long que la route admet doit tenir dans la mémoire permise à un module
     * (B002).
     */
    private void resoudreUneEcriture(InfoRoute route, Set<String> refuses, Map<String, InfoRoute> ecritures) {
        DeclRoute r = route.decl;
        Modele.Sorte sorte = sorteDe(r.calcul());
        String nomTable = r.calcul() instanceof Creation k ? k.table() : r.calcul() instanceof Modification m ? m.table()
                : ((Suppression) r.calcul()).table();
        Position posTable = r.calcul().pos();
        if (!r.connecte()) {
            journal.erreur(Codes.S015_ECRITURE_SANS_CONNECTED, r.pos(), "La route " + Echappement.nom(r.nom())
                    + " écrit dans la table " + Echappement.nom(nomTable) + " sans `connected` : aucune écriture sans "
                    + "utilisateur connecté. Écris `route " + r.methode() + " " + r.chemin() + " connected ...` : l'hôte "
                    + "ne l'appelle alors qu'avec un utilisateur, qu'il pose lui-même, et la règle de la table juge "
                    + "chaque ligne écrite.");
        } else if (!modele.tables.containsKey(Modele.TABLE_DES_UTILISATEURS)) {
            journal.erreur(Codes.ME_SANS_TABLE_USER, r.posConnecte(), "`connected` veut dire « un utilisateur est "
                    + "connecté », une ligne de la table `" + Modele.TABLE_DES_UTILISATEURS + "`, mais aucune table ne "
                    + "porte ce nom. Déclare `table " + Modele.TABLE_DES_UTILISATEURS + " { id: Id ... }`.");
        }
        InfoTable table = modele.tables.get(nomTable);
        if (table == null) {
            String aide = modele.alias.containsKey(nomTable) ? Echappement.nom(nomTable) + " est un type, pas une table."
                    : "Aucune table ne s'appelle " + Echappement.nom(nomTable) + ".";
            journal.erreur(Codes.NOM_INCONNU, posTable, aide + " `." + sorte.methode + (sorte == Modele.Sorte.CREATION
                    ? " {...}` " : sorte == Modele.Sorte.MODIFICATION ? "(p) {...}` " : "(p)` ") + sorte.verbe + " une ligne d'une table déclarée avec `table`.");
            return;
        }
        if (table.nom().equals(Modele.TABLE_DES_UTILISATEURS)) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, posTable, "Une route n'écrit pas encore dans la table `"
                    + Modele.TABLE_DES_UTILISATEURS + "` : créer, modifier ou supprimer un compte attendra les badges.");
            return;
        }
        boolean resultatJuste = route.resultat.estErreur() || (route.resultat.genre == Type.Genre.REF
                && table.nom().equals(route.resultat.table));
        if (!resultatJuste) {
            journal.erreur(Codes.TYPES_INCOMPATIBLES, posTable, "Cette route " + sorte.verbe
                    + " une ligne de la table " + Echappement.nom(table.nom()) + ", mais son résultat est déclaré `"
                    + texteDuType(r.resultat()) + "` : elle rend la clé de cette ligne, écris `-> Ref<" + table.nom()
                    + ">`.");
        }
        String cle = table.nom() + "." + sorte.methode;
        InfoRoute premiere = ecritures.get(cle);
        if (premiere != null) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, r.pos(), "La route " + Echappement.nom(premiere.nom())
                    + " (ligne " + premiere.decl.pos().ligne() + ") " + sorte.verbe + " déjà des "
                    + "lignes de la table " + Echappement.nom(table.nom()) + " : dans cette étape, une seule route "
                    + sorte.verbe + " les lignes d'une table.");
            return;
        }
        for (InfoChamp c : table.champs.values()) {
            if (c.type.estErreur()) {
                return;
            }
        }
        Ecriture ecriture = r.calcul() instanceof Creation k ? creation(route, table, k, refuses)
                : r.calcul() instanceof Modification m ? modification(route, table, m, refuses) : suppression(route, table, (Suppression) r.calcul(), refuses);
        if (ecriture == null || !resultatJuste || route.resultat.estErreur()) {
            return;
        }
        long permis = (long) Limites.MAX_PAGES_DE_MEMOIRE * Limites.PAGE;
        route.ecriture = ecriture;
        long octets = route.octetsDuCorps();
        if (octets > permis) {
            route.ecriture = null;
            journal.erreur(Codes.TROP_D_ELEMENTS, r.pos(), "Le corps JSON de la route " + Echappement.nom(r.nom())
                    + " peut faire jusqu'à " + octets + " octets (6 par caractère permis d'un texte : `\\uXXXX`), plus "
                    + "que les " + permis + " octets (" + permis / (1024 * 1024) + " Mio) permis à un module dans cette "
                    + "étape. Réduis la borne d'un texte.");
            return;
        }
        ecritures.put(cle, route);
    }

    /** Ce que le corps entier d'une route écrit, ou null s'il n'écrit pas. */
    private static Modele.Sorte sorteDe(Calcul c) {
        return c instanceof Creation ? Modele.Sorte.CREATION : c instanceof Modification ? Modele.Sorte.MODIFICATION
                : c instanceof Suppression ? Modele.Sorte.SUPPRESSION : null;
    }

    /** Une création (voir resoudreUneEcriture) ; null si une faute est dite. */
    private Ecriture creation(InfoRoute route, InfoTable table, Creation creation, Set<String> refuses) {
        if (refuserEmailOuSecret(table, creation.pos(), "crée")) {
            return null;
        }
        Map<String, Membre> donnes = new java.util.LinkedHashMap<>();
        boolean faute = membres(route, table, creation.membres(), null, refuses, donnes);
        for (InfoChamp champ : table.champs.values()) {
            if (champ.type.genre != Type.Genre.ID && !champ.decl.heure() && !donnes.containsKey(champ.nom())) {
                journal.erreur(Codes.CHAMP_MANQUANT, creation.pos(), "La création ne donne pas le champ "
                        + Echappement.nom(champ.nom()) + " de la table " + Echappement.nom(table.nom()) + " : chaque champ "
                        + "d'une ligne créée est donné, par un paramètre de la route ou `me` (la clé à part, que l'hôte "
                        + "tire au hasard).");
                faute = true;
            }
        }
        if (faute) {
            return null;
        }
        List<InfoChamp> colonnes = new java.util.ArrayList<>();
        List<InfoParametre> valeurs = new java.util.ArrayList<>();
        List<InfoChamp> moi = new java.util.ArrayList<>();
        for (InfoChamp champ : table.champs.values()) {
            if (champ.type.genre == Type.Genre.ID || champ.decl.heure()) {
                continue;
            }
            Membre m = donnes.get(champ.nom());
            if (m.moi()) {
                moi.add(champ);
            } else {
                colonnes.add(champ);
                valeurs.add(route.parametres.get(m.parametre()));
            }
        }
        return new Ecriture(table, Modele.Sorte.CREATION, List.copyOf(colonnes), List.copyOf(valeurs), List.copyOf(moi));
    }

    private boolean refuserEmailOuSecret(InfoTable table, Position pos, String verbe) {
        for (InfoChamp c : table.champs.values()) {
            Type.Genre g = c.type.genre;
            if (g == Type.Genre.EMAIL || g == Type.Genre.SECRET) {
                journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, pos, "La table " + Echappement.nom(table.nom())
                        + " a un champ " + (g == Type.Genre.EMAIL ? "`Email`" : "`Secret`") + ", "
                        + Echappement.nom(c.nom()) + " : une route ne " + verbe + " pas encore ses lignes dans cette étape.");
                return true;
            }
        }
        return false;
    }

    /**
     * Les champs donnés à une création ou à une modification, rangés dans donnes ; vrai si une faute est dite. consultes : null
     * pour une création ; pour une modification, les champs dont une règle `access` dépend, qu'elle ne change pas.
     */
    private boolean membres(InfoRoute route, InfoTable table, List<Membre> membres, Set<InfoChamp> consultes,
            Set<String> refuses, Map<String, Membre> donnes) {
        boolean faute = false;
        for (Membre m : membres) {
            InfoChamp champ = table.champs.get(m.champ());
            if (champ == null) {
                journal.erreur(Codes.CHAMP_INCONNU, m.pos(), "La table " + Echappement.nom(table.nom()) + " n'a pas de "
                        + "champ " + Echappement.nom(m.champ()) + ".");
                faute = true;
                continue;
            }
            Membre premier = donnes.putIfAbsent(m.champ(), m);
            if (premier != null) {
                journal.erreur(Codes.CHAMP_EN_DOUBLE, m.pos(), "Le champ " + Echappement.nom(m.champ()) + " est déjà "
                        + "donné ligne " + premier.pos().ligne() + " : chaque champ d'une ligne écrite l'est une fois.");
                faute = true;
                continue;
            }
            if (champ.type.genre == Type.Genre.ID) {
                journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, m.pos(), "La clé " + Echappement.nom(m.champ())
                        + (consultes == null ? " d'une ligne créée est tirée au hasard par l'hôte (un uuid) : ne la donne pas."
                        : " d'une ligne ne change jamais : elle dit seulement laquelle modifier."));
                faute = true;
                continue;
            }
            if (champ.decl.changee()) {
                journal.erreur(Codes.DATE_INVALIDE, m.pos(), "Le champ " + Echappement.nom(m.champ()) + " est `changed` : l'heure "
                        + "de la modification y est mise par l'hôte et exigée par la base, une route ne la donne jamais. Retire-le.");
                faute = true;
                continue;
            }
            if (champ.decl.date()) {
                journal.erreur(Codes.DATE_INVALIDE, m.pos(), "Le champ " + Echappement.nom(m.champ()) + " est `now` : la base y "
                        + "met elle-même l'heure de la création, une route ne la donne jamais. Retire-le.");
                faute = true;
                continue;
            }
            if (consultes != null && (m.moi() || champ.type.genre == Type.Genre.REF || consultes.contains(champ))) {
                journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, m.pos(), "Une modification ne change pas " + Echappement.nom(
                        m.champ()) + " : " + (consultes.contains(champ) ? "une règle `access` en dépend, et modifier une ligne ne "
                        + "change jamais qui a des droits." : "c'est une référence, et une ligne modifiée garde les siennes.")
                        + " Retire-le, ou supprime la ligne et recrée-la.");
                faute = true;
                continue;
            }
            if (m.moi()) {
                if (champ.type.genre != Type.Genre.REF || !Modele.TABLE_DES_UTILISATEURS.equals(champ.type.table)) {
                    journal.erreur(Codes.TYPES_INCOMPATIBLES, m.posValeur(), "`me` est une ligne de la table `"
                            + Modele.TABLE_DES_UTILISATEURS + "` : il ne remplit qu'un champ `Ref<"
                            + Modele.TABLE_DES_UTILISATEURS + ">`, et " + Echappement.nom(m.champ()) + " est "
                            + ecrit(champ.type) + ".");
                    faute = true;
                }
                continue;
            }
            InfoParametre p = route.parametres.get(m.parametre());
            if (p == null) {
                if (!refuses.contains(minuscules(m.parametre()))) {
                    journal.erreur(Codes.NOM_INCONNU, m.posValeur(), Echappement.nom(m.parametre()) + " n'est pas un "
                            + "paramètre de la route " + Echappement.nom(route.nom()) + " : la valeur d'un champ écrit est "
                            + "un paramètre de la route, ou `me`.");
                }
                faute = true;
                continue;
            }
            if (p.type.estErreur()) {
                faute = true;
                continue;
            }
            if (!tientDans(p.type, champ.type)) {
                journal.erreur(Codes.TYPES_INCOMPATIBLES, m.posValeur(), "Le paramètre " + Echappement.nom(p.nom())
                        + " est " + ecrit(p.type) + ", et le champ " + Echappement.nom(m.champ()) + " de la table "
                        + Echappement.nom(table.nom()) + " est " + ecrit(champ.type) + " : le type du paramètre doit "
                        + "tenir dans celui du champ, bornes comprises.");
                faute = true;
            }
        }
        return faute;
    }

    /**
     * une modification, `route PATCH /x/:id connected (id: Ref<T>, ...) -> Ref<T> { return T.update(id) {...} }` ;
     * null si une faute est dite. La clé est le paramètre du chemin, de type `Ref<T>` : l'hôte la lit et la lie, le
     * module ne la reçoit pas (elle sort de route.parametres, et un corps qui la donne est refusé). La table a un
     * champ `changed` (T020) : qui lit une ligne sait qu'elle a été réécrite. Au moins un champ (T020), jamais la clé,
     * une date, une référence, `me`, ni un champ qu'une règle `access` consulte, de cette table ou d'une autre :
     * modifier une ligne ne change jamais qui a des droits.
     */
    private Ecriture modification(InfoRoute route, InfoTable table, Modification modification, Set<String> refuses) {
        String duChemin = route.decl.parametreDeChemin();
        InfoParametre cle = route.parametres.get(modification.parametre());
        if (cle == null || !cle.nom().equals(duChemin)) {
            if (!refuses.contains(minuscules(modification.parametre()))) {
                journal.erreur(Codes.NOM_INCONNU, modification.posArgument(), "`" + table.nom() + ".update(p)` prend le paramètre que "
                        + "le chemin donne, " + Echappement.nom(duChemin) + ", déclaré par la route : `(" + duChemin + ": Ref<"
                        + table.nom() + ">, ...)`.");
            }
            return null;
        }
        if (cle.type.estErreur()) {
            return null;
        }
        if (cle.type.genre != Type.Genre.REF || !table.nom().equals(cle.type.table)) {
            journal.erreur(Codes.TYPES_INCOMPATIBLES, modification.posArgument(), "Le paramètre " + Echappement.nom(cle.nom())
                    + " donne la clé d'une ligne de " + Echappement.nom(table.nom()) + " : son type est `Ref<" + table.nom()
                    + ">`, pas " + cle.type.decrire() + ".");
            return null;
        }
        if (table.cle == null || refuserEmailOuSecret(table, modification.pos(), "modifie")) {
            return null;
        }
        if (table.changee == null) {
            journal.erreur(Codes.CHAMP_MANQUANT, modification.pos(), "La table " + Echappement.nom(table.nom()) + " n'a pas de champ "
                    + "`changed` : une ligne modifiée le dit à qui la lit. Ajoute par exemple `modifiee: Int changed`.");
            return null;
        }
        if (modification.membres().isEmpty()) {
            journal.erreur(Codes.CHAMP_MANQUANT, modification.pos(), "Cette modification ne nomme aucun champ : elle ne changerait "
                    + "rien. Écris `" + table.nom() + ".update(" + cle.nom() + ") { champ: valeur, ... }`.");
            return null;
        }
        Set<InfoChamp> consultes = champsConsultes();
        if (consultes.contains(table.changee)) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, modification.pos(), "Une règle `access` dépend de "
                    + Echappement.nom(table.changee.nom()) + ", que toute modification change : modifier une ligne ne change jamais "
                    + "qui a des droits.");
            return null;
        }
        route.parametres.remove(cle.nom());
        route.cleDuChemin = cle;
        Map<String, Membre> donnes = new HashMap<>();
        if (membres(route, table, modification.membres(), consultes, refuses, donnes)) {
            return null;
        }
        List<InfoChamp> colonnes = new java.util.ArrayList<>();
        List<InfoParametre> valeurs = new java.util.ArrayList<>();
        for (InfoChamp champ : table.champs.values()) {
            Membre m = donnes.get(champ.nom());
            if (m != null) {
                colonnes.add(champ);
                valeurs.add(route.parametres.get(m.parametre()));
            }
        }
        return new Ecriture(table, Modele.Sorte.MODIFICATION, List.copyOf(colonnes), List.copyOf(valeurs), List.of());
    }

    /** Les champs que consulte au moins une règle `access` du source, de n'importe quelle table : par un chemin, ou par `exists`. */
    private Set<InfoChamp> champsConsultes() {
        Set<InfoChamp> consultes = new HashSet<>();
        for (InfoTable table : modele.tables.values()) {
            for (Modele.InfoRegle r : table.regles) {
                langage.syntaxe.Arbre.parcourir(r.regle.condition(), e -> {
                    if (e instanceof langage.syntaxe.Arbre.Chemin c) {
                        List<InfoChamp> champs = modele.resoudreChemin(table, c, null);
                        if (champs != null) {
                            consultes.addAll(champs);
                        }
                    } else if (e instanceof langage.syntaxe.Arbre.Existe ex && modele.tables.containsKey(ex.table())) {
                        for (langage.syntaxe.Arbre.Condition c : ex.conditions()) {
                            consultes.add(modele.tables.get(ex.table()).champs.get(c.champ()));
                        }
                    }
                });
            }
        }
        return consultes;
    }

    /** Une suppression (voir resoudreUneEcriture) ; null si une faute est dite. */
    private Ecriture suppression(InfoRoute route, InfoTable table, Suppression s, Set<String> refuses) {
        InfoParametre p = route.parametres.get(s.parametre());
        if (p == null) {
            if (!refuses.contains(minuscules(s.parametre()))) {
                journal.erreur(Codes.NOM_INCONNU, s.posArgument(), Echappement.nom(s.parametre()) + " n'est pas un "
                        + "paramètre de la route " + Echappement.nom(route.nom()) + " : `" + table.nom() + ".delete(p)` "
                        + "prend le paramètre qui donne la clé de la ligne.");
            }
            return null;
        }
        if (route.parametres.size() != 1) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, route.decl.pos(), "Une route qui supprime prend un seul "
                    + "paramètre dans cette étape : la clé de la ligne (`(" + p.nom() + ": Ref<" + table.nom() + ">)`).");
            return null;
        }
        String duChemin = route.decl.parametreDeChemin();
        if (duChemin != null && !duChemin.equals(p.nom())) {
            // le chemin nomme le paramètre qu'il donne, exactement.
            journal.erreur(Codes.NOM_INCONNU, route.decl.posChemin(), Echappement.nom(duChemin) + ", le paramètre du chemin "
                    + Echappement.nom(route.decl.chemin()) + ", n'est pas un paramètre de la route : il porte le nom de la "
                    + "clé à supprimer, ici `:" + p.nom() + "`.");
            return null;
        }
        if (p.type.estErreur()) {
            return null;
        }
        if (p.type.genre != Type.Genre.REF || !table.nom().equals(p.type.table)) {
            journal.erreur(Codes.TYPES_INCOMPATIBLES, s.posArgument(), "Le paramètre " + Echappement.nom(p.nom()) + " de `"
                    + table.nom() + ".delete(" + p.nom() + ")` donne la clé d'une ligne de " + Echappement.nom(table.nom())
                    + " : son type est `Ref<" + table.nom() + ">`, pas " + p.type.decrire() + ".");
            return null;
        }
        if (table.cle == null) {
            return null;
        }
        if (duChemin == null && modele.badge != null) {
            // Le serveur d'un module à badge ne sert que `/notes/:id` : ne pas laisser déclarer une route qui répondrait toujours
            // 501. Dite en dernier : la route est juste à part cela.
            String methodeEtChemin = "DELETE " + route.decl.chemin();
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, route.decl.posChemin(), "Dans un programme qui a un bloc `badge`, une "
                    + "route `DELETE` donne la clé de la ligne par son chemin : le serveur ne servirait jamais "
                    + Echappement.nom(methodeEtChemin) + ", dont la clé est dans le corps. Écris "
                    + Echappement.nom(methodeEtChemin + "/:" + p.nom()) + ".");
            return null;
        }
        return new Ecriture(table, Modele.Sorte.SUPPRESSION, List.of(table.cle), List.of(p), List.of());
    }

    /** `Int<0..10>`, `Text<1..200>`, `Bool`, `Ref<User>` : un type résolu, bornes comprises, pour un message. */
    private static String ecrit(Type t) {
        switch (t.genre) {
            case INT:
                return t.borne ? "`Int<" + t.min + ".." + t.max + ">`" : "`Int`";
            case TEXT:
                return t.borne ? "`Text<" + t.min + ".." + t.max + ">`" : "`Text`";
            case BOOL:
                return "`Bool`";
            case REF:
                return "`Ref<" + t.table + ">`";
            default:
                return t.decrire();
        }
    }

    /** Vrai si toute valeur du type du paramètre est une valeur du type du champ (une création). */
    private static boolean tientDans(Type parametre, Type champ) {
        switch (champ.genre) {
            case INT:
                return parametre.genre == Type.Genre.INT && (!champ.borne || (parametre.borne
                        && parametre.min >= champ.min && parametre.max <= champ.max));
            case BOOL:
                return parametre.genre == Type.Genre.BOOL;
            case TEXT:
                return parametre.genre == Type.Genre.TEXT && parametre.borne && champ.borne
                        && parametre.min >= champ.min && parametre.max <= champ.max;
            case REF:
                return parametre.genre == Type.Genre.REF && champ.table.equals(parametre.table);
            default:
                return false;
        }
    }

    /**
     * une route `route GET /notes [connected] -> List<Note> { return Note.all() }`. La table lue doit exister (T017
     * sinon) ; le résultat déclaré doit être `List<` cette table `>` (T005 si la table du résultat n'existe pas, T008
     * si ce n'est pas la même, ou pas une liste) ; `connected` suppose la table `User` (T009, comme dans une règle) ;
     * les lignes, au plafond de Limites.LIGNES_PAR_LECTURE et à leurs textes les plus longs, doivent tenir dans la
     * mémoire permise à un module (B002) ; un module lit au plus Limites.MAX_TABLES_LUES tables (B002). Que la règle
     * de lecture exige un utilisateur connecté, c'est S014, avec les contrôles de sécurité.
     */
    private void resoudreUneLecture(InfoRoute route, LectureDeTable lecture, Set<String> tablesLues) {
        DeclRoute r = route.decl;
        InfoTable table = modele.tables.get(lecture.table());
        if (table == null) {
            String aide = modele.alias.containsKey(lecture.table())
                    ? Echappement.nom(lecture.table()) + " est un type, pas une table."
                    : "Aucune table ne s'appelle " + Echappement.nom(lecture.table()) + ".";
            journal.erreur(Codes.NOM_INCONNU, lecture.pos(), aide + " `.all()` lit les lignes d'une table déclarée avec "
                    + "`table`.");
        }
        boolean resultatJuste = false;
        if (r.resultat() instanceof TypeListe liste) {
            InfoTable rendue = modele.tables.get(liste.table());
            if (rendue == null) {
                String aide = modele.alias.containsKey(liste.table())
                        ? Echappement.nom(liste.table()) + " est un type, pas une table."
                        : "La table " + Echappement.nom(liste.table()) + " n'existe pas.";
                journal.erreur(Codes.REF_TABLE_INCONNUE, liste.posTable(), aide + " Dans `List<...>`, écris le nom "
                        + "d'une table déclarée.");
            } else if (table != null && rendue != table) {
                journal.erreur(Codes.TYPES_INCOMPATIBLES, lecture.pos(), "Cette route rend des lignes de la table "
                        + Echappement.nom(table.nom()) + ", mais son résultat est déclaré `" + texteDuType(r.resultat())
                        + "` : écris `-> List<" + table.nom() + ">`.");
            } else {
                resultatJuste = table != null;
            }
        } else {
            Type declare = typeDeRoute(r.resultat(), "le résultat");
            if (!declare.estErreur() && table != null) {
                journal.erreur(Codes.TYPES_INCOMPATIBLES, lecture.pos(), "Cette route rend des lignes de la table "
                        + Echappement.nom(table.nom()) + ", mais son résultat est déclaré `" + texteDuType(r.resultat())
                        + "` : une route qui lit une table rend `List<" + table.nom() + ">`.");
            }
        }
        if (r.connecte() && !modele.tables.containsKey(Modele.TABLE_DES_UTILISATEURS)) {
            journal.erreur(Codes.ME_SANS_TABLE_USER, r.posConnecte(), "`connected` veut dire « un utilisateur est "
                    + "connecté », une ligne de la table `" + Modele.TABLE_DES_UTILISATEURS + "`, mais aucune table ne "
                    + "porte ce nom. Déclare `table " + Modele.TABLE_DES_UTILISATEURS + " { id: Id ... }`.");
        }
        if (table == null) {
            return;
        }
        if (!tablesLues.contains(table.nom())) {
            if (tablesLues.size() >= Limites.MAX_TABLES_LUES) {
                journal.erreur(Codes.TROP_D_ELEMENTS, r.pos(), "La route " + Echappement.nom(r.nom()) + " lit une "
                        + (Limites.MAX_TABLES_LUES + 1) + "e table : un module en lit au plus " + Limites.MAX_TABLES_LUES
                        + " (un import chacune). Découpe le source.");
                return;
            }
            tablesLues.add(table.nom());
        }
        // Des champs en erreur (déjà signalés) n'ont pas de place connue dans un bloc : pas de calcul de mémoire.
        for (InfoChamp c : table.champs.values()) {
            if (c.type.estErreur()) {
                return;
            }
        }
        long permis = (long) Limites.MAX_PAGES_DE_MEMOIRE * Limites.PAGE;
        long octets = Modele.octetsDUneLecture(table);
        if (octets > permis) {
            journal.erreur(Codes.TROP_D_ELEMENTS, r.pos(), "Les lignes de la table " + Echappement.nom(table.nom())
                    + " lues par la route " + Echappement.nom(r.nom()) + " peuvent demander jusqu'à " + octets
                    + " octets de mémoire (" + Limites.LIGNES_PAR_LECTURE + " lignes au plus, "
                    + Limites.OCTETS_PAR_CARACTERE + " octets par caractère au plus), plus que les " + permis + " octets ("
                    + permis / (1024 * 1024) + " Mio) permis à un module dans cette étape. Réduis la borne d'un texte "
                    + "de la table.");
            return;
        }
        // Une route au résultat refusé n'est pas une lecture pour la suite (S014, le module) : sa faute est déjà dite,
        // une fois.
        if (resultatJuste) {
            if (lecture.filtre() != null) {
                route.filtre = filtre(route, table, lecture.filtre());
                if (route.filtre == null) {
                    return;
                }
            }
            route.tableLue = table;
            route.resultat = Type.liste(table.nom());
        }
    }

    /**
     * le filtre de `Table.where(champ == valeur)` ; null si une faute est dite. Le champ est une référence de la table
     * lue. La valeur est `me` (une route `connected`, sans paramètre, un champ `Ref<User>`), ou le seul paramètre de
     * la route, du même type que le champ, que son chemin donne. Un source sans bloc `badge` n'en a pas : l'hôte ne
     * sert ces lectures que par pages. Jamais la table des comptes.
     */
    private Modele.InfoFiltre filtre(InfoRoute route, InfoTable table, Filtre f) {
        DeclRoute r = route.decl;
        if (modele.badge == null || table == modele.badge.table()) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, f.pos(), modele.badge == null ? "Une lecture filtrée (`"
                    + table.nom() + ".where(...)`) n'est servie que page par page, dans un programme qui a un bloc `badge`."
                    : "La table des comptes ne se lit pas par une route, même filtrée.");
            return null;
        }
        InfoChamp champ = table.champs.get(f.champ());
        if (champ == null) {
            journal.erreur(Codes.CHAMP_INCONNU, f.pos(), "La table " + Echappement.nom(table.nom()) + " n'a pas de champ "
                    + Echappement.nom(f.champ()) + ".");
            return null;
        }
        if (champ.type.genre != Type.Genre.REF) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, f.pos(), "Un filtre porte sur un champ `Ref<...>` dans cette étape, et "
                    + Echappement.nom(champ.nom()) + " est " + champ.type.decrire() + ".");
            return null;
        }
        String duChemin = r.parametreDeChemin();
        if (f.parametre() == null) {
            if (!Modele.TABLE_DES_UTILISATEURS.equals(champ.type.table)) {
                journal.erreur(Codes.TYPES_INCOMPATIBLES, f.posValeur(), "`me` est une ligne de la table `"
                        + Modele.TABLE_DES_UTILISATEURS + "`, et " + Echappement.nom(champ.nom()) + " est " + ecrit(champ.type) + ".");
                return null;
            }
            if (!route.decl.connecte()) {
                journal.erreur(Codes.S014_REQUETE_SOUS_REGLE, f.posValeur(), "La route " + Echappement.nom(r.nom())
                        + " filtre par `me` sans `connected` : sans utilisateur, elle ne rendrait jamais rien. Écris `connected` "
                        + "après le chemin.");
                return null;
            }
            if (duChemin != null || !r.parametres().isEmpty()) {
                journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, r.posChemin(), "Une lecture filtrée par `me` ne prend aucun "
                        + "paramètre : l'utilisateur vient de sa session, jamais de la requête.");
                return null;
            }
            return new Modele.InfoFiltre(champ, null);
        }
        if (r.parametres().size() != 1 || !r.parametres().get(0).nom().equals(f.parametre()) || !f.parametre().equals(duChemin)) {
            journal.erreur(Codes.NOM_INCONNU, f.posValeur(), "La valeur du filtre, " + Echappement.nom(f.parametre()) + ", est le "
                    + "seul paramètre de la route, et son chemin la donne : `route GET /.../:" + f.parametre() + "/... ("
                    + f.parametre() + ": " + "Ref<" + champ.type.table + ">)`.");
            return null;
        }
        Parametre p = r.parametres().get(0);
        if (refuserSosie(p.nom(), p.pos()) || refuserNomPris(p)) {
            return null;
        }
        Type type = typeDeRoute(p.type(), "un paramètre", true);
        if (type.estErreur()) {
            return null;
        }
        if (type.genre != Type.Genre.REF || !champ.type.table.equals(type.table)) {
            journal.erreur(Codes.TYPES_INCOMPATIBLES, f.posValeur(), "Le paramètre " + Echappement.nom(p.nom()) + " est "
                    + ecrit(type) + ", et le champ " + Echappement.nom(champ.nom()) + " est " + ecrit(champ.type) + ".");
            return null;
        }
        InfoParametre valeur = new InfoParametre(p, 0, type);
        route.parametres.put(p.nom(), valeur);
        return new Modele.InfoFiltre(champ, valeur);
    }

    private void refuserTropDeMemoire(InfoRoute route) {
        long permis = (long) Limites.MAX_PAGES_DE_MEMOIRE * Limites.PAGE;
        long octets = route.octetsDesTextes();
        if (octets > permis) {
            journal.erreur(Codes.TROP_D_ELEMENTS, route.decl.pos(), "Les textes de la route " + Echappement.nom(route.nom())
                    + " peuvent demander jusqu'à " + octets + " octets de mémoire (" + Limites.OCTETS_PAR_CARACTERE
                    + " octets par caractère au plus), plus que les " + permis + " octets (" + permis / (1024 * 1024)
                    + " Mio) permis à un module dans cette étape. Réduis la borne d'un texte.");
        }
    }

    /** Le texte d'un type écrit, raccourci s'il est trop long pour un message. */
    private static String texteDuType(TypeSyntaxe t) {
        String texte = Afficheur.type(t);
        return texte.length() > Echappement.LONGUEUR_MAX ? texte.substring(0, Echappement.LONGUEUR_MAX) + "..." : texte;
    }

    /**
     * Un paramètre de route ne porte ni le nom d'une table, ni celui d'un alias, ni celui d'un type du langage
     * (NOMS_DU_LANGAGE), au nom exact. Au nom exact : `user` ne masque pas `User` (la casse compte dans le corps, où
     * `User` reste la table), et `age: Age` reste permis. Vrai si le nom est refusé.
     */
    private boolean refuserNomPris(Parametre p) {
        String quoi;
        if (NOMS_DU_LANGAGE.contains(p.nom())) {
            quoi = "d'un type du langage";
        } else if (modele.tables.containsKey(p.nom())) {
            quoi = "de la table déclarée ligne " + modele.tables.get(p.nom()).decl.pos().ligne();
        } else if (modele.alias.containsKey(p.nom())) {
            quoi = "du type déclaré ligne " + modele.alias.get(p.nom()).pos().ligne();
        } else {
            return false;
        }
        journal.erreur(Codes.NOM_EN_DOUBLE, p.pos(), "Le paramètre " + Echappement.nom(p.nom()) + " porte le nom " + quoi
                + " : dans le corps, il masquerait ce nom, et un relecteur lirait l'un pour l'autre. Choisis un autre nom "
                + "pour le paramètre.");
        return true;
    }

    /**
     * Tout autre type connu, `Id`, `Email`, `Secret` et les tables compris, est refusé en X001 ; un type inconnu ou
     * mal formé garde son erreur habituelle (T001, T010, T014). Un paramètre `Text` sans bornes est refusé par S004,
     * avec les champs.
     */
    private Type typeDeRoute(TypeSyntaxe t, String role) {
        return typeDeRoute(t, role, false);
    }

    /** refs, une route qui écrit ; un `Ref<Table>` y est aussi admis (la clé d'une ligne). */
    private Type typeDeRoute(TypeSyntaxe t, String role, boolean refs) {
        boolean refuseDAvance = t instanceof TypeNomme n && (n.nom().equals("Id") || modele.tables.containsKey(n.nom()));
        Type type = refuseDAvance ? null : resoudre(t, null, new LinkedHashSet<>(), false);
        if (type != null && type.estErreur()) {
            return Type.ERREUR;
        }
        if (type == null || (type.genre != Type.Genre.INT && type.genre != Type.Genre.BOOL
                && type.genre != Type.Genre.TEXT && !(refs && type.genre == Type.Genre.REF))) {
            journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, t.pos(), "Le type `" + texteDuType(t) + "` n'est pas encore "
                    + "pris en charge dans une route : " + role + " d'une route est un `Int`, un `Bool` ou un `Text` "
                    + "dans cette étape" + (refs ? ", ou un `Ref<Table>` dans une route qui écrit." : "."));
            return Type.ERREUR;
        }
        return type;
    }

    /** Le type d'un calcul du corps d'une route, ou ERREUR (déjà signalée). */
    private Type typeDuCalcul(InfoRoute route, Set<String> refuses, Calcul c) {
        if (c instanceof Litteral) {
            return Type.INT;
        }
        if (c instanceof Lecture l) {
            InfoParametre p = route.parametres.get(l.nom());
            if (p != null) {
                return p.type;
            }
            if (refuses.contains(minuscules(l.nom()))) {
                return Type.ERREUR;
            }
            if (modele.tables.containsKey(l.nom())) {
                journal.erreur(Codes.PAS_ENCORE_PRIS_EN_CHARGE, l.pos(), Echappement.nom(l.nom()) + " est une table : "
                        + "elle n'est pas une valeur dans un calcul. Pour rendre ses lignes, le corps entier de la route "
                        + "est `return " + l.nom() + ".all()`, et son résultat `List<" + l.nom() + ">`.");
                return Type.ERREUR;
            }
            String aide = " Dans le corps d'une route, un nom désigne un de ses paramètres.";
            for (InfoParametre autre : route.parametres.values()) {
                if (minuscules(autre.nom()).equals(minuscules(l.nom()))) {
                    aide = " Veux-tu dire " + Echappement.nom(autre.nom()) + " ? La casse compte.";
                }
            }
            journal.erreur(Codes.NOM_INCONNU, l.pos(), Echappement.nom(l.nom()) + " n'est pas un paramètre de la route "
                    + Echappement.nom(route.nom()) + "." + aide);
            return Type.ERREUR;
        }
        if (c instanceof Addition a) {
            return deuxEntiers(route, refuses, a.gauche(), a.droite(), a.pos(), "`+` additionne", Type.INT);
        }
        if (c instanceof Soustraction s) {
            return deuxEntiers(route, refuses, s.gauche(), s.droite(), s.pos(), "`-` soustrait", Type.INT);
        }
        if (c instanceof ComparaisonDEntiers k) {
            return deuxEntiers(route, refuses, k.gauche(), k.droite(), k.pos(),
                    "`" + k.comparateur().texte + "` compare", Type.BOOL);
        }
        if (c instanceof LectureDeTable || sorteDe(c) != null) {
            // L'analyseur ne laisse `Table.all()`, `Table.create {...}`, `Table.update(p) {...}` et `Table.delete(p)` que comme corps entier
            // d'une route (resoudreUneLecture, resoudreUneEcriture).
            throw new IllegalStateException("lecture ou écriture d'une table à l'intérieur d'un calcul");
        }
        throw new IllegalStateException("calcul inconnu : " + c.getClass());
    }

    /**
     * Une opération sur deux `Int` (`+`, `-` et les comparaisons ne portent que sur des `Int`) : rend `rendu`, ou
     * ERREUR (signalée ici, ou déjà signalée pour un opérande). Un `Bool` ou un `Text` ne peut qu'être rendu tel quel.
     */
    private Type deuxEntiers(InfoRoute route, Set<String> refuses, Calcul g, Calcul d, Position pos, String verbe,
            Type rendu) {
        Type gauche = typeDuCalcul(route, refuses, g);
        Type droite = typeDuCalcul(route, refuses, d);
        if (gauche.estErreur() || droite.estErreur()) {
            return Type.ERREUR;
        }
        if (gauche.genre != Type.Genre.INT || droite.genre != Type.Genre.INT) {
            journal.erreur(Codes.TYPES_INCOMPATIBLES, pos, verbe + " deux `Int` ; ici il reçoit " + gauche.decrire()
                    + " et " + droite.decrire() + ". Dans cette étape, un `Bool` ou un `Text` ne peut qu'être rendu "
                    + "tel quel.");
            return Type.ERREUR;
        }
        return rendu;
    }

    // ------------------------------------------------------------------ résolution d'un type écrit

    /**
     * Rend le type résolu, ou Type.ERREUR.
     *
     * @param proprietaire la table, si t est directement le type d'un champ (seul endroit où `Id` est permis)
     * @param enCours      les alias en train d'être suivis, pour détecter les cycles
     * @param silencieux   vrai dès qu'on est entré dans un alias : ses fautes sont rapportées
     *                     une seule fois, à sa propre déclaration (passe 2), pas à chaque usage
     */
    private Type resoudre(TypeSyntaxe t, InfoTable proprietaire, Set<String> enCours, boolean silencieux) {
        if (t instanceof TypeNomme n) {
            return resoudreNom(n, proprietaire, enCours, silencieux);
        }
        if (t instanceof TypeBorne b) {
            return resoudreBornes(b, silencieux);
        }
        if (t instanceof TypeRef r) {
            if (modele.tables.containsKey(r.table())) {
                return Type.ref(r.table());
            }
            String aide = modele.alias.containsKey(r.table())
                    ? Echappement.nom(r.table()) + " est un type, pas une table."
                    : "La table " + Echappement.nom(r.table()) + " n'existe pas.";
            erreur(silencieux, Codes.REF_TABLE_INCONNUE, r.pos(), aide
                    + " Dans `Ref<...>`, écris le nom d'une table déclarée.");
            return Type.ERREUR;
        }
        if (t instanceof TypeSecret s) {
            Type interne = resoudre(s.interne(), null, enCours, silencieux);
            if (interne.estErreur()) {
                return Type.ERREUR;
            }
            if (interne.genre != Type.Genre.TEXT) {
                erreur(silencieux, Codes.TYPE_MAL_EMPLOYE, s.pos(), "`Secret<...>` ne protège qu'un `Text` borné, "
                        + "par exemple `Secret<Text<15..200>>` ; ici il contient " + interne.decrire() + ".");
                return Type.ERREUR;
            }
            return Type.secret(interne);
        }
        if (t instanceof TypeListe) {
            // `List<Table>` n'est que le résultat d'une route qui lit la table (resoudreUneLecture).
            erreur(silencieux, Codes.TYPE_MAL_EMPLOYE, t.pos(), "`List<...>` s'écrit seulement comme résultat d'une route "
                    + "qui lit une table : `route GET /notes connected -> List<Note> { return Note.all() }`.");
            return Type.ERREUR;
        }
        throw new IllegalStateException("type inconnu : " + t.getClass());
    }

    private Type resoudreNom(TypeNomme n, InfoTable proprietaire, Set<String> enCours, boolean silencieux) {
        switch (n.nom()) {
            case "Id":
                if (proprietaire != null) {
                    return Type.id(proprietaire.nom());
                }
                erreur(silencieux, Codes.TYPE_MAL_EMPLOYE, n.pos(), "`Id` s'écrit seulement comme type direct "
                        + "d'un champ (`id: Id`), pas dans un alias ni dans `Secret<...>`.");
                return Type.ERREUR;
            case "Bool":
                return Type.BOOL;
            case "Int":
                return Type.INT;
            case "Text":
                return Type.TEXT;
            case "Email":
                return Type.EMAIL;
            case "Ref":
                erreur(silencieux, Codes.TYPE_MAL_EMPLOYE, n.pos(), "`Ref` attend une table : écris `Ref<Table>`.");
                return Type.ERREUR;
            case "Secret":
                erreur(silencieux, Codes.TYPE_MAL_EMPLOYE, n.pos(),
                        "`Secret` attend un type : écris par exemple `Secret<Text<15..200>>`.");
                return Type.ERREUR;
            case "List":
                erreur(silencieux, Codes.TYPE_MAL_EMPLOYE, n.pos(), "`List` attend une table : écris `List<Table>`, "
                        + "seulement comme résultat d'une route qui lit cette table.");
                return Type.ERREUR;
            default:
                break;
        }
        DeclType alias = modele.alias.get(n.nom());
        if (alias != null) {
            if (enCours.contains(n.nom())) {
                // On retombe sur un alias déjà en cours : cycle. Il n'est rapporté qu'à la
                // déclaration des alias qui en font partie (passe 2) ; ailleurs le type est
                // simplement en erreur, sans message en double.
                if (n.nom().equals(aliasDeDepart)) {
                    cycleDetecte = true;
                }
                return Type.ERREUR;
            }
            if (enCours.size() >= Limites.MAX_CHAINE_ALIAS) {
                chaineTropLongue = true;
                return Type.ERREUR;
            }
            enCours.add(n.nom());
            Type resultat = resoudre(alias.type(), null, enCours, true);
            enCours.remove(n.nom());
            return resultat;
        }
        if (modele.tables.containsKey(n.nom())) {
            erreur(silencieux, Codes.TYPE_MAL_EMPLOYE, n.pos(), Echappement.nom(n.nom())
                    + " est une table. Pour désigner une de ses lignes, écris `Ref<" + Echappement.source(n.nom())
                    + ">`.");
            return Type.ERREUR;
        }
        erreur(silencieux, Codes.TYPE_INCONNU, n.pos(), "Le type " + Echappement.nom(n.nom()) + " n'existe pas. "
                + "Types du langage : Id, Bool, Int, Text, Email, Ref<Table>, Secret<T> ; "
                + "sinon déclare-le avec `type`.");
        return Type.ERREUR;
    }

    private Type resoudreBornes(TypeBorne b, boolean silencieux) {
        boolean texte = b.base().equals("Text");
        boolean entier = b.base().equals("Int");
        if (!texte && !entier) {
            boolean connu = NOMS_DU_LANGAGE.contains(b.base()) || modele.alias.containsKey(b.base())
                    || modele.tables.containsKey(b.base());
            if (connu) {
                erreur(silencieux, Codes.TYPE_MAL_EMPLOYE, b.pos(), "Seuls `Text` et `Int` acceptent des bornes "
                        + "(`Text<1..200>`, `Int<1..100>`) ; " + Echappement.nom(b.base()) + " n'en prend pas.");
            } else {
                erreur(silencieux, Codes.TYPE_INCONNU, b.pos(), "Le type " + Echappement.nom(b.base())
                        + " n'existe pas. Seuls `Text` et `Int` acceptent des bornes.");
            }
            return Type.ERREUR;
        }
        if (b.min() > b.max()) {
            erreur(silencieux, Codes.BORNES_INVALIDES, b.pos(), "Bornes inversées : le minimum (" + b.min()
                    + ") dépasse le maximum (" + b.max() + "). Écris le plus petit d'abord.");
            return Type.ERREUR;
        }
        if (texte && b.min() < 0) {
            erreur(silencieux, Codes.BORNES_INVALIDES, b.pos(), "Une longueur de texte ne peut pas être négative ("
                    + b.min() + "). Commence à 0 ou plus.");
            return Type.ERREUR;
        }
        if (texte && b.max() > Limites.TEXTE_MAX) {
            erreur(silencieux, Codes.BORNES_INVALIDES, b.pos(), "Un Text ne dépasse pas " + Limites.TEXTE_MAX
                    + " caractères dans ce langage ; ici le maximum est " + b.max() + ". Réduis-le.");
            return Type.ERREUR;
        }
        return texte ? Type.texteBorne(b.min(), b.max()) : Type.entierBorne(b.min(), b.max());
    }

    private void erreur(boolean silencieux, String code, Position position, String message) {
        if (!silencieux) {
            journal.erreur(code, position, message);
        }
    }

    /** Refuse un nom qui ne diffère d'un mot-clé que par les majuscules (`Always`, `Me`) ; rend vrai s'il est refusé. */
    private boolean refuserSosie(String nom, Position position) {
        MotCle sosie = MotCle.sosie(nom);
        if (sosie == null) {
            return false;
        }
        journal.erreur(Codes.NOM_EN_DOUBLE, position, "Le nom " + Echappement.nom(nom) + " ne diffère du mot-clé "
                + Echappement.nom(sosie.texte) + " que par les majuscules : une règle qui l'emploie se lirait de "
                + "travers. Choisis un autre nom.");
        return true;
    }

    private static String minuscules(String nom) {
        return nom.toLowerCase(Locale.ROOT);
    }
}
