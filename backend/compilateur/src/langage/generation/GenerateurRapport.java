package langage.generation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import langage.Limites;
import langage.diagnostic.Diagnostic;
import langage.diagnostic.Echappement;
import langage.securite.ControleDeSecurite;
import langage.securite.ControlesDeSecurite;
import langage.securite.S009ChampDAutorite;
import langage.semantique.Modele;
import langage.semantique.Modele.InfoChamp;
import langage.semantique.Modele.InfoParametre;
import langage.semantique.Modele.InfoRegle;
import langage.semantique.Modele.InfoRoute;
import langage.semantique.Modele.InfoTable;
import langage.semantique.Ouverture;
import langage.semantique.Type;
import langage.syntaxe.Afficheur;
import langage.syntaxe.Arbre;
import langage.syntaxe.Arbre.Booleen;
import langage.syntaxe.Arbre.Calcul;
import langage.syntaxe.Arbre.Ceci;
import langage.syntaxe.Arbre.Chemin;
import langage.syntaxe.Arbre.Comparaison;
import langage.syntaxe.Arbre.Condition;
import langage.syntaxe.Arbre.Connecte;
import langage.syntaxe.Arbre.Et;
import langage.syntaxe.Arbre.Existe;
import langage.syntaxe.Arbre.Expr;
import langage.syntaxe.Arbre.Jamais;
import langage.syntaxe.Arbre.Moi;
import langage.syntaxe.Arbre.Non;
import langage.syntaxe.Arbre.Operation;
import langage.syntaxe.Arbre.Ou;
import langage.syntaxe.Arbre.Toujours;

/**
 * Produit rapport-securite.md : la page que l'humain relit.
 *
 * Le rapport ne dit jamais que l'application est protégée : il liste ce qui a été
 * contrôlé, ce qui ne l'a pas été, et montre chaque règle avec la politique SQL émise,
 * et chaque route avec les contrôles émis dans le module. Il porte l'empreinte de chaque sortie.
 *
 * Tout nom venu du source passe par Echappement.nom ; les expressions sont réécrites
 * depuis l'arbre (Afficheur) ; aucun HTML, aucun lien. Même source, mêmes octets en sortie.
 * Le temps de calcul est proportionnel à la taille du source : chaque règle est parcourue
 * un nombre fixe de fois. La taille est bornée par le même budget que le schéma (Tampon).
 */
public final class GenerateurRapport {

    /** Première ligne de tout rapport produit : sert à reconnaître nos propres fichiers. */
    public static final String MARQUEUR = "# Rapport de sécurité du schéma";

    private final Modele modele;
    private final GenerateurSql sql;
    private final GenerateurWasm module;
    private final Tampon sb;
    private final Map<InfoChamp, InfoRegle> autorite;

    /**
     * @param sql le générateur du schéma, ou null si le source n'a aucune table (aucun schema.sql)
     * @param module le générateur du module, ou null si le source n'a aucune route : le rapport y lit les contrôles
     *     émis dans chaque route
     */
    public GenerateurRapport(Modele modele, GenerateurSql sql, GenerateurWasm module, Tampon.Budget budget) {
        if ((module == null) != modele.routes.isEmpty()) {
            throw new IllegalStateException("rapport : un module sans route, ou des routes sans module");
        }
        this.modele = modele;
        this.sql = sql;
        this.module = module;
        this.sb = new Tampon(budget);
        this.autorite = S009ChampDAutorite.champsDAutorite(modele);
    }

    /**
     * Les parties sur les tables ne sont écrites que s'il y a un schéma, la partie « Routes » que s'il y a un module.
     *
     * @param empreinteDuSource SHA-256 des octets du fichier source, tels qu'ils ont été lus
     * @param schemaSql         le schéma, ou null (aucune table)
     * @param moduleWasm        le module, ou null (aucune route) ; son listing et son manifeste sont alors null aussi
     */
    public String generer(String version, String nomDuSource, String empreinteDuSource, String schemaSql,
            byte[] moduleWasm, String moduleWat, String manifeste, List<Diagnostic> avertissements) {
        if ((moduleWasm == null) != (manifeste == null)) {
            throw new IllegalStateException("rapport : un module sans manifeste, ou l'inverse");
        }
        boolean schema = schemaSql != null;
        boolean routes = moduleWasm != null;
        int nbRegles = 0;
        int nbSecrets = 0;
        int nbPersonnels = 0;
        for (InfoTable t : modele.tables.values()) {
            nbRegles += t.regles.size();
            for (InfoChamp c : t.champs.values()) {
                if (c.type.genre == Type.Genre.SECRET) {
                    nbSecrets++;
                }
                if (c.decl.personnel()) {
                    nbPersonnels++;
                }
            }
        }

        ligne(MARQUEUR);
        ligne("");
        ligne("Produit par le compilateur du langage, version " + Echappement.nom(version) + ", à partir de "
                + Echappement.nom(nomDuSource) + ".");
        ligne("");
        ligne("Ce rapport liste ce que le compilateur a contrôlé et ce qu'il n'a pas contrôlé. "
                + (schema ? "Il ne dit pas que les règles sont justes : c'est à un humain de les relire, ci-dessous."
                        : "Il ne dit pas que les routes calculent ce qu'il faut : c'est à un humain de les relire, "
                                + "ci-dessous."));
        ligne("");
        ligne("- Empreinte SHA-256 du fichier source (ses octets, tels quels) : `" + empreinteDuSource + "`");
        if (schema) {
            ligne("- Empreinte SHA-256 de `schema.sql` : `" + sha256(schemaSql.getBytes(StandardCharsets.UTF_8)) + "`");
        } else {
            ligne("- `schema.sql` : non produit, ce source n'a aucune table.");
        }
        if (routes) {
            ligne("- Empreinte SHA-256 de `module.wasm` : `" + sha256(moduleWasm) + "`");
            ligne("- Empreinte SHA-256 de `module.wat` : `" + sha256(moduleWat.getBytes(StandardCharsets.UTF_8)) + "`");
            ligne("- Empreinte SHA-256 de `manifeste.txt` : `" + sha256(manifeste.getBytes(StandardCharsets.UTF_8)) + "`");
        }
        ligne("- Tables : " + modele.tables.size());
        if (schema) {
            ligne("- Règles d'accès : " + nbRegles + ", traduites en " + sql.nbPolitiques() + " politiques SQL");
            int index = Bras.index(modele).size();
            ligne("- Index pour ces règles : " + Math.min(index, Limites.MAX_INDEX) + (index <= Limites.MAX_INDEX ? ""
                    : " ; " + (index - Limites.MAX_INDEX) + " de plus ne sont pas écrits (limite de " + Limites.MAX_INDEX
                    + ") : les règles qui les emploieraient répondent juste, mais parcourent toute la table"));
            ligne("- Champs `Secret` : " + nbSecrets + " ; champs `personal` : " + nbPersonnels
                    + " ; champs d'autorité : " + autorite.size());
        }
        ligne("- Routes : " + modele.routes.size());
        ligne("- Avertissements : " + avertissements.size());
        ligne("");

        if (schema) {
            conditionsDeDeploiement();
            for (InfoTable table : modele.tables.values()) {
                table(table);
            }
            champsDAutorite();
            secretsEtPersonnels();
            references();
            if (modele.badge != null) {
                badge(modele.badge);
            }
        }
        if (routes) {
            routes();
        }
        avertissements(avertissements, schema);
        controles(schema, routes);
        if (schema) {
            apresInstallation();
        }
        nonVerifie(schema, routes);
        baseDeConfiance(schema, routes);
        return sb.toString();
    }


    private void routes() {
        // L'option --http : le module a aussi un export HTTP par route qui ne lit pas la base.
        boolean http = module != null && module.http();
        List<InfoRoute> servies = GenerateurWasm.routesHttp(modele, http);
        boolean refus = GenerateurWasm.importeLeRefus(modele, http);
        boolean textes = GenerateurWasm.recoitDesTextes(modele);
        List<InfoTable> lues = modele.tablesLues();
        // les tables qu'une route rend page par page (--http et un badge).
        List<InfoTable> paginees = GenerateurWasm.tablesPaginees(modele, http);
        int pages = GenerateurWasm.pagesDeMemoire(modele, http);
        ligne("## Routes");
        ligne("");
        ligne("`module.wasm` est un module WebAssembly (format binaire, version 1, avec des fonctions à deux résultats "
                + "pour rendre un texte). Chaque route y est une fonction exportée sous le texte de la route ; un `Int` y "
                + "est un entier signé de 64 bits (`i64`), un `Bool` un `i32` qui vaut 0 ou 1, un `Text` deux `i32` : le "
                + "début et la longueur, en octets, d'une zone de sa mémoire, en UTF-8. `module.wat` en est le listing, "
                + "tiré des mêmes instructions, pour la relecture. " + (servies.isEmpty() ? modele.badge != null ? ""
                : "Aucune route n'est servie sur un réseau : il n'y a pas encore de serveur HTTP." : "Avec l'option `--http`, chaque "
                + "route qui ne lit pas la base a aussi un export `" + GenerateurWasm.PREFIXE_HTTP + "<route>`, de type "
                + "`(i32, i32) -> (i32, i32)` : l'hôte y place les octets bruts de la requête (ce qui suit `?`, au plus "
                + Limites.OCTETS_D_UNE_REQUETE_HTTP + "), et le module lit lui-même les paires `nom=valeur` (motifs 7 à "
                + "11), appelle la route, qui fait son sas, puis écrit le JSON de son résultat. L'hôte sert ces exports "
                + "sur `127.0.0.1` seulement, par sa commande `Serveur` (`Serveur <dossier> --empreinte-du-manifeste "
                + "<empreinte>`, avec l'empreinte de `manifeste.txt` donnée plus haut) ; une route qui lit la base n'y est "
                + (paginees.isEmpty() ? "pas servie à cette étape." : "servie que page par page (plus bas)."))
                + (modele.badge == null ? "" : (servies.isEmpty() ? "" : " ")
                + "Avec le bloc `badge`, le serveur local de l'hôte sert, sur `127.0.0.1`, la création d'une ligne à un "
                + "utilisateur dont la session est ouverte ; " + (supprimeParChemin() ? "de même, la suppression d'une "
                + "ligne dont le chemin donne la clé (`/notes/:id`), mais seulement quand le texte des règles de la "
                + "base a été comparé à celui que ce `schema.sql` donne (option `--empreinte-des-regles` de `Serveur`, "
                + "tirée par la commande `Hote regles`) ; " + (paginees.isEmpty() ? "une route qui lit la base, ou qui supprime par "
                + "un corps JSON, n'y est pas encore servie." : "une route qui supprime par un corps JSON n'y est pas encore "
                + "servie.") : (paginees.isEmpty() ? "une route qui lit la base ou qui en supprime une ligne" : "une route qui "
                + "supprime une ligne") + " n'y est pas encore servie.")));
        if (!paginees.isEmpty()) {
            ligne("");
            ligne("Avec le bloc `badge` et l'option `--http`, une route `connected` qui lit une table (autre que "
                    + "celle des comptes, dont la liste n'est jamais servie) a aussi un export `" + GenerateurWasm.PREFIXE_HTTP
                    + "<route>`, qui rend ses lignes page par page : au plus " + Limites.LIGNES_PAR_PAGE + " lignes, dans "
                    + "l'ordre de la clé, et au plus " + Limites.OCTETS_DES_TEXTES_D_UNE_PAGE + " octets de textes (toujours "
                    + "au moins une ligne) ; le client ne choisit ni l'un ni l'autre. La requête est vide, ou `"
                    + Limites.CURSEUR + "<clé>` : les lignes après cette clé (motifs 7 et 11 sinon). La réponse est "
                    + "`{\"lignes\":[...],\"suite\":...}`, `suite` la clé de la dernière ligne s'il en reste, `null` sinon. Le "
                    + "curseur n'est pas une autorisation : la base applique la règle de lecture à chaque page, à "
                    + "l'utilisateur de la session ; il ne fait que retirer des lignes. L'hôte lit lui-même le curseur, refait "
                    + "le JSON de la page depuis les lignes lues et ses colonnes, et n'envoie rien si celui du module en "
                    + "diffère d'un octet. Ces lectures ne sont servies que quand le texte des règles de la base a été comparé "
                    + "à celui que ce `schema.sql` donne (`--empreinte-des-regles`).");
            List<String> publiques = new ArrayList<>();
            for (InfoRoute r : modele.routes.values()) {
                if (!r.connecte() && GenerateurWasm.servieParPages(modele, r, http)) {
                    publiques.add(Echappement.nom(r.nom()));
                }
            }
            if (!publiques.isEmpty()) {
                ligne("");
                ligne("**Servies à qui n'a pas de compte** : " + String.join(", ", publiques) + ". La règle de lecture de "
                        + "leur table est `always` : tout ce que la table porte, sauf ses `Secret`, est public, les clés des comptes "
                        + "de ses `Ref<User>` comprises. L'hôte ne lit aucun cookie, pose un utilisateur vide, et ne donne à tous "
                        + "ces visiteurs ensemble qu'une part fixe de ses appels.");
            }
        }
        ligne("");
        ligne("`manifeste.txt` dit à l'hôte ce qu'il doit trouver dans le module, ni plus ni moins : ses imports et "
                + "ses exports avec leur type, sa mémoire, ses routes avec les types de leurs paramètres et de leur "
                + "résultat, et les empreintes SHA-256 du source, du module et du schéma. Il est tiré des mêmes tables que "
                + "le binaire. L'hôte minimal (`hote\\`) refuse un module qui n'est pas exactement celui-là.");
        if (!lues.isEmpty()) {
            ligne("");
            ligne("Quand une route lit la base, le manifeste donne aussi, pour chaque import de lecture, le texte "
                    + "exact de sa requête préparée, ses colonnes et leurs types, le plafond de lignes et la taille d'un "
                    + "bloc ; pour chaque route qui lit, si elle est `connected` ; et le rôle applicatif du schéma, "
                    + Echappement.nom(sql.role()) + ", dont le rôle de connexion de l'hôte doit être membre. L'hôte refait "
                    + "le texte de chaque requête depuis ses colonnes et refuse le module s'il diffère.");
        }
        List<InfoRoute> ecritures = modele.routesQuiEcrivent();
        if (!ecritures.isEmpty()) {
            ligne("");
            ligne("Quand une route écrit, le manifeste donne, pour chacune, une ligne `ecriture` : son import, "
                    + "les colonnes de sa requête et leurs types (la clé, que l'hôte tire au hasard pour une création, "
                    + "puis les colonnes que le module donne), celles que l'hôte lie lui-même à l'utilisateur de "
                    + "l'appel (`me`), le plafond de son corps JSON en octets" + (supprimeParChemin() ? " ("
                    + Limites.OCTETS_D_UN_UUID + ", la longueur d'une clé, pour une suppression dont le chemin la donne)"
                    : "") + " et le texte exact de sa requête préparée ; "
                    + "et le rôle applicatif du schéma, " + Echappement.nom(sql.role()) + ". L'hôte refait chaque requête "
                    + "depuis ces colonnes et refuse le module si elle diffère. Une route qui écrit est toujours "
                    + "`connected` (S015) : l'hôte ne l'appelle qu'avec un utilisateur, ne la sert jamais en HTTP sans "
                    + "badge, tire lui-même au hasard la clé d'une ligne créée, contrôle encore chaque valeur "
                    + "reçue du module, écrit au plus une ligne, et ne valide la transaction que si l'appel rend sa clé ; "
                    + "sinon il l'annule, et il ne rejoue jamais une écriture.");
        }
        ligne("");
        if (refus) {
            // les motifs de CE module, ceux que GenerateurWasm a vérifié émettre, et eux seuls.
            List<String> motifs = new ArrayList<>();
            for (GenerateurWasm.Motif m : GenerateurWasm.motifsDuModule(modele, http)) {
                motifs.add(m.code + ", " + m.sens);
            }
            ligne("- Import : `" + GenerateurWasm.MODULE_DE_L_HOTE + "." + GenerateurWasm.FONCTION_DE_REFUS + "`, de type "
                    + "`(i32) -> ()`, la fonction 0 du module : le module l'appelle pour refuser une entrée en donnant "
                    + "un motif, puis s'arrête sur un piège (`unreachable`), même si l'hôte lui rend la main. "
                    + "Motifs que ce module emploie : " + String.join(" ; ", motifs) + ". Une entrée qui a plusieurs "
                    + "fautes reçoit le motif de la première, dans l'ordre des contrôles de sa route (provisoire).");
        } else if (lues.isEmpty()) {
            ligne("- Import : aucun. Aucune entrée n'est à refuser : ni paramètre borné, ni `Bool`, ni `Text`.");
        }
        for (InfoTable t : lues) {
            // la requête préparée, écrite ici telle que le manifeste la donne à l'hôte.
            List<String> bloc = new ArrayList<>();
            for (InfoChamp c : Modele.colonnesLues(t)) {
                bloc.add(Echappement.nom(c.nom()) + " " + Modele.octetsDansLeBloc(c.type));
            }
            ligne("- Import : `" + GenerateurWasm.MODULE_DE_L_HOTE + "." + GenerateurWasm.importDeLecture(t) + "`, de type "
                    + "`(i32, i32) -> i32`, la fonction " + GenerateurWasm.numeroDeLImport(modele, t, http) + " du module (étape "
                    + "4) : l'hôte exécute la requête préparée `" + GenerateurWasm.requeteDeLecture(t) + "`, écrite "
                    + "par le compilateur et recopiée dans le manifeste, sous la règle de lecture de " + Echappement.nom(t.nom())
                    + " et avec l'utilisateur qu'il pose lui-même ; il écrit au plus " + Limites.LIGNES_PAR_LECTURE
                    + " lignes dans la zone (début, taille) que le module lui donne, chacune un bloc de "
                    + Modele.octetsDUnBloc(t) + " octets (" + String.join(", ", bloc) + "), leurs textes à la suite ; il "
                    + "rend leur nombre. Les colonnes `Secret` ne sont jamais lues : le rôle applicatif n'en a pas le droit.");
        }
        for (InfoRoute r : ecritures) {
            Modele.Ecriture e = r.ecriture;
            List<String> moi = new ArrayList<>();
            for (Modele.InfoChamp c : e.moi()) {
                moi.add(Echappement.nom(c.nom()));
            }
            ligne("- Import : `" + GenerateurWasm.MODULE_DE_L_HOTE + "." + GenerateurWasm.importDEcriture(e) + "`, la "
                    + "fonction " + GenerateurWasm.numeroDeLEcriture(modele, r, module.http()) + " du module : "
                    + "l'hôte exécute la requête préparée `" + GenerateurWasm.requeteDEcriture(e) + "`, sous la règle "
                    + (e.creation() ? "d'écriture" : e.modification() ? "d'écriture (avant et après)" : "de suppression") + " de " + Echappement.nom(e.table().nom())
                    + (e.creation() ? ", la clé tirée au hasard par lui" + (moi.isEmpty() ? "" : ", "
                    + String.join(", ", moi) + " lié" + (moi.size() > 1 ? "s" : "") + " par lui à l'utilisateur de "
                    + "l'appel") : e.modification() ? ", la clé, lue dans l'adresse, liée par lui : le module ne la voit pas" : "")
                    + " ; il rend la clé de la ligne " + (e.creation() ? "créée" : e.modification() ? "modifiée" : "supprimée")
                    + ", ou arrête l'appel (une ligne au plus).");
        }
        for (InfoTable t : paginees) {
            ligne("- Import : `" + GenerateurWasm.MODULE_DE_L_HOTE + "." + GenerateurWasm.importDUnePage(t) + "`, de type "
                    + "`(i32, i32, i32, i64, i64) -> (i32, i32)`, la fonction " + GenerateurWasm.numeroDeLaPage(modele, t, http)
                    + " du module : l'hôte exécute `" + GenerateurWasm.requeteDUnePage(modele, t, false) + "`, ou, après un "
                    + "curseur, `" + GenerateurWasm.requeteDUnePage(modele, t, true) + "`, sous la règle de lecture de "
                    + Echappement.nom(t.nom()) + " ; il écrit au plus " + Limites.LIGNES_PAR_PAGE + " lignes, leurs textes au "
                    + "plus " + Modele.octetsDesTextesDUnePage(t) + " octets, dans la zone (début, taille), en blocs comme "
                    + "ceux de `" + GenerateurWasm.importDeLecture(t) + "`, et rend leur nombre et s'il en reste. La ligne de "
                    + "plus que la requête demande ne sort jamais : elle dit seulement qu'il y a une suite. "
                    + (Bras.de(modele, t).isEmpty() ? "Cette règle de lecture n'a pas de bras : elle montre toutes les "
                    + "lignes à tout utilisateur connecté, ou aucune ; une page ne saute pas de ligne cachée (S016)."
                    : "Un bras par cas de la règle de lecture : une page ne parcourt pas les lignes cachées. Au plus "
                    + Bras.recherches(modele, t) + " recherches dans un index par page, quel que soit le nombre de lignes et de "
                    + "partages."));
        }
        if (pages > 0 && (!servies.isEmpty() || !paginees.isEmpty())) {
            ligne("- Mémoire : " + pages + " page(s) de " + Limites.PAGE + " octets, minimum et maximum (elle ne "
                    + "grandit pas), calculée depuis " + (textes ? "les bornes des textes reçus, " : "") + (lues.isEmpty()
                    ? "" : "la place des lignes lues, ") + "et la place d'un appel HTTP : la requête (au plus "
                    + Limites.OCTETS_D_UNE_REQUETE_HTTP + " octets), ses textes décodés et le JSON de la réponse (6 octets "
                    + "par octet d'un texte rendu, au pire) ; exportée sous `" + GenerateurWasm.NOM_DE_LA_MEMOIRE + "`. "
                    + "La fonction exportée `" + GenerateurWasm.FONCTION_DE_RESERVATION + "`, de type `(i32) -> i32`, y "
                    + "réserve la place d'un texte reçu ou de la requête ; une variable globale, `libre`, garde le début de "
                    + "la place libre. Rien n'est libéré pendant un appel : l'hôte doit créer une instance neuve à chaque "
                    + "appel.");
        } else if (pages > 0 && lues.isEmpty()) {
            ligne("- Mémoire : " + pages + " page(s) de " + Limites.PAGE + " octets, minimum et maximum (elle ne "
                    + "grandit pas), calculée depuis les bornes des textes à " + Limites.OCTETS_PAR_CARACTERE
                    + " octets par caractère au plus ; exportée "
                    + "sous `" + GenerateurWasm.NOM_DE_LA_MEMOIRE + "`, pour que l'hôte y écrive les textes reçus. La "
                    + "fonction exportée `" + GenerateurWasm.FONCTION_DE_RESERVATION + "`, de type `(i32) -> i32`, y "
                    + "réserve la place d'un texte ; une variable globale, `libre`, garde le début de la place libre. "
                    + "Rien n'est libéré pendant un appel : l'hôte doit créer une instance neuve à chaque appel.");
        } else if (pages > 0) {
            ligne("- Mémoire : " + pages + " page(s) de " + Limites.PAGE + " octets, minimum et maximum (elle ne "
                    + "grandit pas), calculée depuis " + (textes ? "les bornes des textes reçus et " : "") + "la place des "
                    + "lignes lues (" + Limites.LIGNES_PAR_LECTURE + " lignes au plus, leurs textes au plus long), à "
                    + Limites.OCTETS_PAR_CARACTERE + " octets par caractère au plus ; exportée sous `"
                    + GenerateurWasm.NOM_DE_LA_MEMOIRE + "`, pour que l'hôte y écrive " + (textes ? "les textes reçus et "
                    : "") + "les lignes lues. La zone des lignes commence au début de la mémoire."
                    + (textes ? " La fonction exportée `" + GenerateurWasm.FONCTION_DE_RESERVATION + "`, de type `(i32) -> "
                    + "i32`, réserve la place d'un texte ; une variable globale, `libre`, garde le début de la place "
                    + "libre." : "") + " Rien n'est libéré pendant un appel : l'hôte doit créer une instance neuve à "
                    + "chaque appel.");
        } else {
            ligne("- Mémoire : aucune, ni variable globale. Aucune route ne reçoit de texte.");
        }
        if (!ecritures.isEmpty()) {
            long corps = 0;
            for (InfoRoute r : ecritures) {
                corps = Math.max(corps, r.parChemin() ? 0 : r.octetsDuCorps());
            }
            if (corps > 0) {
                ligne("- Corps JSON : l'hôte place le corps d'une écriture dans la mémoire par `"
                        + GenerateurWasm.FONCTION_DE_RESERVATION + "` (" + corps + " octets au plus, la mémoire en tient "
                        + "compte), et le module y décode ses textes en place.");
            }
            if (supprimeParChemin()) {
                ligne("- Segment de chemin : pour une suppression dont le chemin donne la clé, l'hôte place de "
                        + "même le dernier segment de l'adresse, brut (ni décodé, ni mis en minuscules) ; le module "
                        + "n'admet que les " + Limites.OCTETS_D_UN_UUID + " octets d'un uuid en minuscules.");
            }
        }
        if (lues.isEmpty()) {
            ligne("- Aucune table de fonctions. Un arrêt sans motif (`unreachable` seul) n'est jamais une entrée refusée : "
                    + "c'est un dépassement, un résultat hors de ses bornes" + (pages > 0 ? ", ou une zone de texte que "
                            + "l'hôte n'a pas réservée" : "") + ", soit un bogue.");
        } else {
            boolean calculs = modele.routes.values().stream().anyMatch(r -> r.tableLue == null);
            ligne("- Aucune table de fonctions. Un arrêt sans motif (`unreachable` seul) n'est jamais une entrée refusée : "
                    + "c'est " + (calculs ? "un dépassement, un résultat hors de ses bornes, " : "") + (textes ? "une zone "
                    + "de texte que l'hôte n'a pas réservée, " : "") + (calculs || textes ? "ou " : "") + "un nombre de "
                    + "lignes rendu au-delà de " + Limites.LIGNES_PAR_LECTURE + ", soit un bogue.");
        }
        ligne("");
        int rang = 0;
        for (InfoRoute route : modele.routes.values()) {
            route(route, GenerateurWasm.numeroDeLaRoute(modele, rang++, http));
        }
    }

    private void route(InfoRoute route, int numero) {
        ligne("### Route " + Echappement.nom(route.nom()));
        ligne("");
        ligne("`" + Afficheur.signature(route.decl) + "` (ligne " + route.decl.pos().ligne() + ")");
        ligne("");
        List<String> parametres = new ArrayList<>();
        for (InfoParametre p : route.parametres.values()) {
            parametres.add(Echappement.nom(p.nom()) + " (`" + Afficheur.type(p.decl.type()) + "`)");
        }
        if (route.ecriture != null && route.parChemin()) {
            ligne("- Nom exporté : " + Echappement.nom(route.nom()) + ", sa porte de chemin, fonction "
                    + module.porteDe(route) + " du module, de type `(i32, i32) -> (i64, i64)` : elle lit le dernier segment "
                    + "de l'adresse (motif " + GenerateurWasm.Motif.VALEUR_MAL_ECRITE.code + ") et appelle la route, "
                    + "fonction " + numero + ", non exportée, de type `" + GenerateurWasm.typeDeLaRoute(route) + "`.");
        } else if (route.ecriture != null) {
            ligne("- Nom exporté : " + Echappement.nom(route.nom()) + ", sa porte JSON, fonction " + module.porteDe(route)
                    + " du module, de type `(i32, i32) -> (i64, i64)` : elle lit le corps JSON (motifs 7 à 11) et appelle "
                    + "la route, fonction " + numero + ", non exportée, de type `" + GenerateurWasm.typeDeLaRoute(route)
                    + "`.");
        } else {
            ligne("- Nom exporté : " + Echappement.nom(route.nom()) + ", fonction " + numero + " du module, de type `"
                    + GenerateurWasm.typeDeLaRoute(route) + "`.");
        }
        ligne("- Paramètres : " + (parametres.isEmpty() ? "aucun" : String.join(", ", parametres)) + ".");
        ligne("- Résultat : `" + Afficheur.type(route.decl.resultat()) + "`.");
        ligne("- Calcul rendu : `" + Afficheur.calcul(route.decl.calcul()) + "`.");
        if (route.tableLue != null) {
            ligne("- Lecture : la table " + Echappement.nom(route.tableLue.nom()) + ", par l'import `"
                    + GenerateurWasm.MODULE_DE_L_HOTE + "." + GenerateurWasm.importDeLecture(route.tableLue) + "`, dans une "
                    + "transaction par appel, annulée si l'appel s'arrête. " + (route.connecte()
                    ? "`connected` : l'hôte n'appelle la route qu'avec un utilisateur, qu'il pose lui-même dans "
                    + "`app.user_id`, local à la transaction ; le module ne le voit ni ne le change."
                    : "Sans `connected` : l'hôte pose `app.user_id` vide, aucun utilisateur ; la règle de lecture de la "
                    + "table ne dépend pas de `me` (S014)."));
        }
        if (route.filtre != null) {
            ligne("- Filtre : " + Echappement.nom(route.filtre.champ().nom()) + " égal à " + (route.filtre.parametre() == null
                    ? "l'utilisateur de la session" : "l'uuid que le chemin porte") + ". L'hôte le lie lui-même dans `"
                    + GenerateurWasm.requeteFiltree(route, true) + "` (`>=` et la plus petite clé pour la première page), et refuse "
                    + "la page si une ligne en a un autre ; le module ne le voit pas. La règle de lecture reste appliquée à chaque "
                    + "ligne, et elle montre toutes celles du filtre (S016) : une page lit un index à une place, au plus "
                    + (Limites.LIGNES_PAR_PAGE + 1) + " lignes voisines, quel que soit le nombre des autres.");
        }
        if (route.ecriture != null) {
            if (route.ecriture.modification()) {
                ligne("- Clé : le dernier segment de l'adresse, un uuid en minuscules, désigne la ligne et la route "
                        + "la modifie. L'hôte le lit et le lie lui-même ; le module ne la voit pas, et un corps qui la donne est "
                        + "refusé. Ne changent que les champs nommés ici, et la date "
                        + Echappement.nom(route.ecriture.table().changee.nom()) + ", que la politique UPDATE de la base exige égale à "
                        + "l'heure de la transaction. Aucun droit ne dépend d'un champ modifié. Une ligne absente et celle d'un "
                        + "autre donnent la même réponse.");
            }
            ligne("- Écriture : " + (route.ecriture.creation() ? "crée une ligne de " : route.ecriture.modification()
                    ? "modifie une ligne de " : "supprime une ligne de ")
                    + Echappement.nom(route.ecriture.table().nom()) + ", par l'import `" + GenerateurWasm.MODULE_DE_L_HOTE
                    + "." + GenerateurWasm.importDEcriture(route.ecriture) + "`, dans une transaction par appel, validée "
                    + "seulement si l'appel rend la clé, annulée sinon. `connected` : l'hôte pose lui-même l'utilisateur "
                    + "dans `app.user_id`, local à la transaction ; le module ne le voit ni ne le change.");
        }
        ligne("- Contrôles émis, exécutés à chaque appel, dans cet ordre (le premier qui échoue arrête l'appel) :");
        // la liste que GenerateurWasm a écrite dans le module, chaque contrôle avec son arrêt, et non une liste refaite ici
        // depuis le modèle.
        List<GenerateurWasm.Controle> controles = module.controlesDe(route);
        for (GenerateurWasm.Controle c : controles) {
            ligne(controle(c, route));
        }
        if (controles.isEmpty()) {
            ligne("  - aucun : ni paramètre à contrôler, ni `+` ni `-`, ni résultat borné.");
        }
        ligne("");
    }

    /** La ligne d'un contrôle émis : ce qu'il vérifie, et ce que fait le module s'il échoue. */
    private static String controle(GenerateurWasm.Controle c, InfoRoute route) {
        switch (c.genre()) {
            case ENTREE: {
                InfoParametre p = c.parametre();
                String nom = Echappement.nom(p.nom());
                switch (p.type.genre) {
                    case INT:
                        return "  - à l'entrée, " + nom + " entre " + p.type.min + " et " + p.type.max + ", sinon refus "
                                + c.motif().code + " (le sas).";
                    case BOOL:
                        return "  - à l'entrée, " + nom + " vaut 0 ou 1, sinon refus " + c.motif().code + " (le sas).";
                    default:
                        return "  - à l'entrée, " + nom + " : la zone dans la place réservée (sinon arrêt sans motif), au "
                                + "plus " + GenerateurWasm.plafondDOctets(p.type) + " octets, " + Limites.OCTETS_PAR_CARACTERE
                                + " par caractère permis (sinon refus " + GenerateurWasm.Motif.TEXTE_HORS_BORNES.code
                                + ", avant toute lecture), de l'UTF-8 bien formé sans NUL, lu dans l'ordre (à la première "
                                + "faute, refus " + GenerateurWasm.Motif.UTF8_INVALIDE.code + ", ou refus "
                                + GenerateurWasm.Motif.NUL.code + " si c'est un NUL), de " + p.type.min + " à " + p.type.max
                                + " caractères (sinon refus " + c.motif().code + ") (le sas).";
                }
            }
            case DEPASSEMENT:
                return "  - `" + court(c.operation()) + "` (ligne " + c.operation().pos().ligne() + ") : pas de "
                        + "dépassement des 64 bits, sinon arrêt sans motif.";
            case FILTREE:
                return "  - toujours : cet export direct s'arrête, sans motif, sans rien lire ; une lecture filtrée ne se sert que "
                        + "par son export HTTP, page par page.";
            case LIGNES:
                return "  - après la lecture, le nombre de lignes rendu par l'hôte au plus " + Limites.LIGNES_PAR_LECTURE
                        + ", sinon arrêt sans motif (le module ne croit pas l'hôte sur parole).";
            default:
                return "  - à la sortie, le résultat " + (route.resultat.genre == Type.Genre.TEXT ? "de " + route.resultat.min
                        + " à " + route.resultat.max + " caractères" : "entre " + route.resultat.min + " et "
                                + route.resultat.max) + ", sinon arrêt sans motif.";
        }
    }

    private static String court(Calcul c) {
        String texte = Afficheur.calcul(c);
        return texte.length() > Echappement.LONGUEUR_MAX ? texte.substring(0, Echappement.LONGUEUR_MAX) + "..." : texte;
    }

    // ------------------------------------------------------------------ sections

    private void conditionsDeDeploiement() {
        ligne("## Conditions de déploiement");
        ligne("");
        ligne("Les règles ci-dessous ne valent que si ces conditions sont tenues. Le compilateur ne peut pas les vérifier.");
        ligne("");
        ligne("1. " + GenerateurSql.PHRASE_ROLE + " Elle se connecte avec un rôle ordinaire, membre du rôle "
                + Echappement.nom(sql.role()) + ", sans `BYPASSRLS`. Ce rôle ne reçoit que des "
                + "droits par colonne (voir chaque table), et DELETE sur les tables. Le rôle de connexion ne doit "
                + "rien recevoir d'autre que cette appartenance : ni droit sur ces tables, ni rôle prédéfini "
                + "(`pg_read_all_data`, `pg_write_all_data`), ni propriété de la base ou du schéma `public`, ni `CREATE` "
                + "sur ce schéma, ni `SUPERUSER`, ni `BYPASSRLS`. L'installation échoue si un membre du rôle a l'un "
                + "d'eux ; ce contrôle est fait à l'installation seulement, il est à relancer après chaque changement "
                + "de rôles (requêtes 4 et 5 plus bas).");
        ligne("2. L'application pose elle-même l'utilisateur vérifié, DANS une transaction, par `SET LOCAL` : "
                + "`set_config('app.user_id', ..., true)` (le `true` final vaut `LOCAL`). Un `SET` sans `LOCAL` "
                + "garde l'identité pour toute la session, donc pour la requête suivante d'un autre utilisateur sur "
                + "la même connexion. Sans cette variable, chaque comparaison avec `me` répond "
                + "non ; une règle qui a d'autres conditions peut rester ouverte (sa classe le dit ci-dessous). "
                + "Qui peut exécuter du SQL libre peut changer cette variable.");
        ligne("3. `schema.sql` s'installe par `" + GenerateurSql.COMMANDE_D_INSTALLATION + "`, en une seule "
                + "transaction, dans une base qui ne contient pas ces tables. Sans `ON_ERROR_STOP`, psql rend 0 même "
                + "après des erreurs : la transaction unique fait que rien ne s'installe, mais le code de retour "
                + "ment. Il suppose PostgreSQL 13 ou plus et le schéma `public`. Tout droit déjà en place sur ces "
                + "tables à leur création (droits par défaut de la base, pour PUBLIC ou pour n'importe quel rôle) est "
                + "retiré, et chaque retrait est dit (NOTICE). Un bloc final fait échouer l'installation si un rôle "
                + "autre que le propriétaire et le rôle applicatif garde un droit sur une table ou une colonne, si un "
                + "droit porte une `GRANT OPTION`, si un rôle non superutilisateur peut agir avec un droit que le rôle "
                + "applicatif n'a pas (`TRUNCATE`, `REFERENCES`, `TRIGGER` compris, directement, par un rôle "
                + "intermédiaire ou par un rôle prédéfini comme `pg_read_all_data`), si le rôle peut lire une "
                + "colonne `Secret` ou écrire un champ d'autorité, et, relu en dernier (un déclencheur d'événement de "
                + "la base peut agir pendant l'installation), si une table n'a plus `ENABLE` et `FORCE ROW LEVEL "
                + "SECURITY`, n'appartient plus à celui qui installe, porte un déclencheur ou une règle de réécriture, "
                + "ou si ses politiques ne sont pas exactement celles du schéma (nom, commande, rôle). Le texte des "
                + "conditions des politiques n'est pas relu : un déclencheur d'événement actif est signalé par un "
                + "`WARNING`. Elle échoue aussi si PUBLIC peut créer des objets "
                + "dans `public` (le défaut des versions 13 et 14) : `REVOKE CREATE ON SCHEMA public FROM PUBLIC;` "
                + "avant d'installer.");
        ligne("4. Le rôle " + Echappement.nom(sql.role()) + " appartient au serveur entier, pas à "
                + "une base. Le schéma le crée s'il manque. S'il existe déjà, l'installation échoue quand il a "
                + "`LOGIN`, `SUPERUSER`, `BYPASSRLS`, `CREATEROLE`, `CREATEDB` ou `REPLICATION`, ou quand il est membre d'un "
                + "autre rôle. Elle échoue aussi quand lui ou l'un de ses membres, directs ou non, est propriétaire de "
                + "la base ou du schéma `public`, peut créer des objets dans ce schéma, ou est membre du rôle qui "
                + "installe, et quand un de ses membres a `SUPERUSER` ou `BYPASSRLS`. Un mot de passe resté sur l'un de "
                + "ces rôles sans `LOGIN` est signalé (WARNING). Sinon il est réutilisé, et deux applications "
                + "installées avec le même nom de rôle le "
                + "partagent. L'option `--role <nom>` du compilateur donne un rôle à chaque application."
                + (modele.badge == null ? "" : " Les rôles " + Echappement.nom(GenerateurSql.roleDuBadge(sql.role())) + " et "
                + Echappement.nom(GenerateurSql.roleDeLEtat(sql.role())) + ", eux, ne sont jamais partagés en silence : s'ils "
                + "existent déjà avec un membre (hors celui qui installe), l'installation échoue, sauf si la session dit `SET "
                + GenerateurSql.REGLAGE_DES_MEMBRES + " = 'admis';`, et un `WARNING` le rappelle alors. Un `--role` qui finit par "
                + "`_badge` ou `_etat` est refusé à la compilation."));
        ligne("5. Le rôle " + Echappement.nom(sql.role()) + " ne lit jamais une colonne `Secret` : `SELECT *` et "
                + "`RETURNING *` échouent sur une table qui en porte une. L'application nomme ses colonnes ; la "
                + (modele.badge == null ? "vérification d'un secret passera par une fonction de l'hôte, étape suivante."
                : "vérification du mot de passe est faite par l'hôte, sous le rôle du badge."));
        ligne("6. Le schéma généré n'a été exécuté sur aucun PostgreSQL par ce compilateur. Tant que ce n'est pas "
                + "fait, rien n'est prouvé.");
        ligne("");
    }

    private void table(InfoTable table) {
        ligne("## Table " + Echappement.nom(table.nom()));
        ligne("");
        ligne("| Champ | Type écrit | Marques |");
        ligne("|---|---|---|");
        for (InfoChamp c : table.champs.values()) {
            List<String> marques = new ArrayList<>();
            if (c.type.genre == Type.Genre.ID) {
                marques.add("clé");
            }
            if (c.type.genre == Type.Genre.REF) {
                marques.add("référence vers " + Echappement.nom(c.type.table));
            }
            if (c.type.genre == Type.Genre.SECRET) {
                marques.add("Secret");
            }
            if (c.decl.personnel()) {
                marques.add("personal");
            }
            if (autorite.containsKey(c)) {
                marques.add("champ d'autorité");
            }
            if (c.decl.date()) {
                marques.add("`now` : date posée par la base");
            }
            if (c.decl.pseudo()) {
                marques.add("`handle` : nom public, lettres latines, chiffres et séparateurs seulement");
            }
            if (c.decl.changee()) {
                marques.add("`changed` : date de la dernière modification, exigée par la base");
            }
            ligne("| " + Echappement.nom(c.nom()) + " | `" + Afficheur.type(c.decl.type()) + "` | "
                    + String.join(", ", marques) + " |");
        }
        ligne("");
        for (Modele.InfoUnicite unicite : table.unicites) {
            ligne("Unicité tenue par la base : jamais deux lignes de mêmes valeurs dans (" + noms(unicite.champs()) + "). Une création en "
                    + "double est refusée, même simultanée ; le client reçoit le même 403 que pour la règle d'écriture.");
            ligne("");
            if (unicite.champs().stream().anyMatch(c -> c.decl.pseudo())) {
                ligne("Un champ `handle` s'y compare par sa forme repliée : sans casse, sans accent, sans séparateur, `i`, `l` et `1` "
                        + "confondus, `o` et `0` aussi, `m` comme `rn`, `w` comme `vv`. Deux noms de même forme ne coexistent pas.");
                ligne("");
            }
        }
        ligne("Droits du rôle " + Echappement.nom(sql.role()) + ", colonne par colonne "
                + "(une règle choisit des lignes ; ce sont ces droits qui choisissent les colonnes) :");
        ligne("");
        ligne("- lire (SELECT) : " + noms(sql.lisibles(table)));
        ligne("- remplir à la création (INSERT) : " + noms(sql.creables(table)));
        ligne("- modifier (UPDATE) : " + noms(sql.modifiables(table)));
        ligne("");
        for (Operation operation : Operation.values()) {
            List<InfoRegle> regles = table.regles(operation);
            ligne("### " + Echappement.nom(table.nom()) + " : " + titre(operation) + " (`access "
                    + operation.motCle.texte + "`)");
            ligne("");
            regleFinale(regles);
            if (operation != Operation.READ) {
                // Dit à chaque fois, parce que c'est plus fermé que la règle écrite.
                ligne("- " + (operation == Operation.WRITE ? "Modifier" : "Supprimer") + " une ligne exige aussi de "
                        + "pouvoir la lire : la condition `USING` de la politique "
                        + (operation == Operation.WRITE ? "UPDATE" : "DELETE") + " est (règle de lecture finale de "
                        + Echappement.nom(table.nom()) + ") ET (cette règle)."
                        + (operation == Operation.WRITE ? " Créer une ligne (INSERT) ne l'exige pas." : ""));
                ligne("");
            }
            for (InfoRegle r : regles) {
                regle(table, r);
            }
        }
    }

    private static String noms(List<InfoChamp> champs) {
        if (champs.isEmpty()) {
            return "aucune colonne";
        }
        List<String> noms = new ArrayList<>();
        for (InfoChamp c : champs) {
            noms.add(Echappement.nom(c.nom()));
        }
        return String.join(", ", noms);
    }

    /**
     * Les règles d'une opération s'ajoutent (table, puis blocs `extend`) : on montre toujours
     * ce qui s'applique au bout du compte, et sa classe, avant le détail règle par règle.
     */
    private void regleFinale(List<InfoRegle> regles) {
        boolean parExtension = false;
        boolean toujours = false;
        List<Expr> utiles = new ArrayList<>();
        for (InfoRegle r : regles) {
            parExtension |= r.parExtension;
            toujours |= r.regle.condition() instanceof Toujours;
            if (!(r.regle.condition() instanceof Jamais)) {
                utiles.add(r.regle.condition());
            }
        }
        sb.ajouter("Règle finale");
        if (regles.size() > 1) {
            sb.ajouter(", après addition des " + regles.size() + " règles");
        }
        if (parExtension) {
            sb.ajouter(" (élargie par extend)");
        }
        sb.ajouter(" : `");
        if (toujours) {
            sb.ajouter("always");
        } else if (utiles.isEmpty()) {
            sb.ajouter("never");
        } else {
            for (int k = 0; k < utiles.size(); k++) {
                String source = Afficheur.source(utiles.get(k));
                sb.ajouter(k > 0 ? " or " : "").ajouter(utiles.size() > 1 ? "(" + source + ")" : source);
            }
        }
        ligne("`");
        ligne("");
        ligne("- Classe de la règle finale : " + libelle(classeFinale(regles)) + ".");
        if (regles.size() > 1) {
            ligne("- Les règles s'ajoutent : l'opération est permise dès que L'UNE d'elles dit oui. "
                    + "Aucune ne peut en restreindre une autre.");
        }
        ligne("");
    }

    private static Ouverture.Classe classeFinale(List<InfoRegle> regles) {
        Ouverture.Classe[] ordre = {Ouverture.Classe.TOUJOURS, Ouverture.Classe.OUVERTE_SANS_UTILISATEUR,
            Ouverture.Classe.CONNECTE, Ouverture.Classe.EXIGE_L_UTILISATEUR};
        Ouverture.Classe reunie = regles.isEmpty() ? null
                : regles.get(0).table.classeReunie.get(regles.get(0).regle.operation());
        for (Ouverture.Classe classe : ordre) {
            if (reunie == classe) {
                return classe;
            }
            for (InfoRegle r : regles) {
                if (r.classe == classe) {
                    return classe;
                }
            }
        }
        return Ouverture.Classe.JAMAIS;
    }

    private static String libelle(Ouverture.Classe classe) {
        switch (classe) {
            case JAMAIS:
                return "fermée à tous (`never`)";
            case TOUJOURS:
                return "ouverte à tous, même sans être connecté (`always`)";
            case CONNECTE:
                return "ouverte à tout utilisateur connecté, quelle que soit la ligne (`connected`), ou à tout "
                        + "utilisateur connecté qui remplit une condition sur lui-même (`exists User(id == me, ...)` "
                        + "sans lien avec la ligne)";
            case OUVERTE_SANS_UTILISATEUR:
                return "ouverte sans utilisateur : elle peut dire oui à quelqu'un qui n'est pas connecté "
                        + "(il existe un cas où elle est vraie alors que toutes ses conditions sur `me` sont fausses)";
            case EXIGE_L_UTILISATEUR:
                return "exige l'utilisateur : elle ne peut dire oui qu'à un utilisateur connecté "
                        + "(dans tous les cas où ses conditions sur `me` sont fausses, elle est fausse)";
            default:
                throw new IllegalStateException("classe refusée arrivée jusqu'au rapport : " + classe);
        }
    }

    private void regle(InfoTable table, InfoRegle r) {
        if (r.classe == null) {
            throw new IllegalStateException("règle non classée arrivée jusqu'au rapport");
        }
        Expr condition = r.regle.condition();
        String origine = r.parExtension ? "dans un bloc `extend`" : "dans la table";
        sb.ajouter("Règle de la ligne " + r.regle.pos().ligne() + " (" + origine + ") : `")
                .ajouter(Afficheur.source(condition));
        ligne("`");
        ligne("");
        sb.ajouter("- En clair : ");
        enClair(condition);
        ligne(".");
        ligne("- Classe : " + libelle(r.classe) + ".");
        ligne("");
        ligne("```sql");
        for (String politique : sql.politiques(r)) {
            ligne(politique);
        }
        ligne("```");
        ligne("");
    }

    private void champsDAutorite() {
        ligne("## Champs d'autorité");
        ligne("");
        ligne("Un champ de " + Echappement.nom(Modele.TABLE_DES_UTILISATEURS) + " lu par une règle d'accès donne un "
                + "droit à qui le possède. Si chacun pouvait le modifier sur sa propre ligne, chacun pourrait se "
                + "donner ce droit. Le rôle " + Echappement.nom(sql.role()) + " ne reçoit donc ni "
                + "INSERT ni UPDATE sur ces colonnes, et elles valent `false` par défaut : **seul un administrateur "
                + "de la base peut les changer.**");
        ligne("");
        if (autorite.isEmpty()) {
            ligne("Aucun champ d'autorité dans ce source.");
        }
        for (Map.Entry<InfoChamp, InfoRegle> entree : autorite.entrySet()) {
            InfoChamp c = entree.getKey();
            InfoRegle r = entree.getValue();
            ligne("- " + Echappement.nom(c.table.nom()) + "." + Echappement.nom(c.nom()) + " : lu d'abord par "
                    + "`access " + r.regle.operation().motCle.texte + "` de " + Echappement.nom(r.table.nom())
                    + ", ligne " + r.regle.pos().ligne() + ".");
        }
        ligne("");
    }

    private void secretsEtPersonnels() {
        ligne("## Champs `Secret` et données personnelles");
        ligne("");
        ligne("**Les règles filtrent des lignes, pas des colonnes.** Ce sont les droits par colonne qui cachent "
                + "une colonne : le rôle " + Echappement.nom(sql.role()) + " ne reçoit jamais "
                + "SELECT sur une colonne `Secret` (`SELECT *` et `RETURNING *` échouent donc sur ces tables : "
                + "l'application nomme ses colonnes). Un champ `personal`, lui, reste lisible par quiconque passe une règle de lecture de "
                + "sa table. " + (modele.badge == null ? "À cette étape rien n'est haché : un `Secret` est stocké tel que "
                : "Le `Secret` du badge ne reçoit que l'empreinte faite par l'hôte ; tout autre `Secret` est stocké tel que ")
                + "l'application l'envoie, et l'administrateur de la base le lit.");
        ligne("");
        Map<InfoChamp, List<String>> usages = usagesDansLesRegles();
        boolean unChamp = false;
        for (InfoTable table : modele.tables.values()) {
            for (InfoChamp c : table.champs.values()) {
                boolean secret = c.type.genre == Type.Genre.SECRET;
                if (!secret && !c.decl.personnel()) {
                    continue;
                }
                unChamp = true;
                String marque = secret && c.decl.personnel() ? "Secret, personal" : secret ? "Secret" : "personal";
                String nom = Echappement.nom(table.nom()) + "." + Echappement.nom(c.nom());
                if (secret) {
                    ligne("- " + nom + " (" + marque + ") : illisible pour le rôle applicatif (pas de droit SELECT "
                            + "sur la colonne).");
                } else {
                    List<String> lignes = new ArrayList<>();
                    for (InfoRegle r : table.regles(Operation.READ)) {
                        lignes.add(String.valueOf(r.regle.pos().ligne()));
                    }
                    ligne("- " + nom + " (" + marque + ") : lisible par quiconque passe une règle de lecture de "
                            + Echappement.nom(table.nom()) + " (ligne " + String.join(", ligne ", lignes) + ").");
                }
                for (String usage : usages.getOrDefault(c, List.of())) {
                    ligne("  - Utilisé dans une règle : " + usage + ".");
                }
            }
        }
        if (!unChamp) {
            ligne("Aucun champ `Secret` ni `personal` dans ce source.");
        }
        ligne("");
    }

    /**
     * Pour chaque champ `Secret` ou `personal`, les règles (de toutes les tables) qui le lisent.
     * Un seul parcours de toutes les règles : le coût ne dépend pas du nombre de champs marqués.
     */
    private Map<InfoChamp, List<String>> usagesDansLesRegles() {
        Map<InfoChamp, List<String>> usages = new IdentityHashMap<>();
        for (InfoTable table : modele.tables.values()) {
            for (InfoRegle r : table.regles) {
                String ici = "`access " + r.regle.operation().motCle.texte + "` de " + Echappement.nom(table.nom())
                        + ", ligne " + r.regle.pos().ligne();
                Arbre.parcourir(r.regle.condition(), e -> {
                    if (e instanceof Chemin chemin) {
                        List<InfoChamp> champs = modele.resoudreChemin(table, chemin, null);
                        if (champs != null) {
                            for (InfoChamp champ : champs) {
                                noterUsage(usages, champ, ici);
                            }
                        }
                    } else if (e instanceof Existe ex) {
                        InfoTable cible = modele.tables.get(ex.table());
                        for (Condition c : ex.conditions()) {
                            noterUsage(usages, cible == null ? null : cible.champs.get(c.champ()), ici);
                        }
                    }
                });
            }
        }
        return usages;
    }

    private static void noterUsage(Map<InfoChamp, List<String>> usages, InfoChamp champ, String ici) {
        if (champ == null || (champ.type.genre != Type.Genre.SECRET && !champ.decl.personnel())) {
            return;
        }
        List<String> liste = usages.computeIfAbsent(champ, c -> new ArrayList<>());
        // Les usages d'une même règle arrivent à la suite : comparer au dernier suffit pour ne pas répéter.
        if (liste.isEmpty() || !liste.get(liste.size() - 1).equals(ici)) {
            liste.add(ici);
        }
    }

    private void references() {
        ligne("## Références entre tables");
        ligne("");
        ligne("Une contrainte de référence ne passe pas par les règles : insérer une référence vers une ligne "
                + "réussit ou échoue selon que cette ligne existe, même si on n'a pas le droit de la lire. "
                + "Chaque référence ci-dessous révèle donc l'existence d'une ligne. Supprimer une ligne encore "
                + "référencée échoue (`ON DELETE RESTRICT`) : celui qui crée une ligne qui en désigne une autre "
                + "empêche de supprimer cette autre, même si son propriétaire ne voit pas la ligne qui le bloque.");
        ligne("");
        boolean uneReference = false;
        for (InfoTable table : modele.tables.values()) {
            for (InfoChamp c : table.champs.values()) {
                if (c.type.genre == Type.Genre.REF) {
                    uneReference = true;
                    String cible = Echappement.nom(c.type.table);
                    ligne("- " + Echappement.nom(table.nom()) + "." + Echappement.nom(c.nom()) + " vers " + cible
                            + " : révèle l'existence d'une ligne de " + cible + " ; tant qu'une ligne de "
                            + Echappement.nom(table.nom()) + " la désigne, cette ligne de " + cible
                            + " ne peut pas être supprimée.");
                }
            }
        }
        if (!uneReference) {
            ligne("Aucune référence dans ce source.");
        }
        ligne("");
    }

    /** ce que fait le badge, ses routes, ses durées, et qui lit l'empreinte. */
    private void badge(Modele.InfoBadge b) {
        String table = Echappement.nom(b.table().nom());
        String login = Echappement.nom(b.login().nom());
        String secret = Echappement.nom(b.secret().nom());
        String roleDuBadge = Echappement.nom(GenerateurSql.roleDuBadge(sql.role()));
        ligne("## Badge");
        ligne("");
        ligne("Le bloc `badge` (ligne " + b.decl().pos().ligne() + ") fait connecter des lignes de " + table + " par l'hôte :");
        ligne("");
        ligne("- Routes fixes de l'hôte : `POST /badge/login`, `POST /badge/logout`, `GET /badge`. Aucune route du source "
                + "ne peut être sous `/badge`. Le mot de passe n'entre jamais dans le module.");
        ligne("- Identifiant : " + login + " (`Email`), UNIQUE, en minuscules (l'hôte les met avant d'écrire et de "
                + "chercher), en ASCII imprimable seulement (ni espace, ni accent, ni autre écriture), le domaine non "
                + "vide ; l'hôte et la base refusent chacun une autre forme.");
        ligne("- Secret : " + secret + ", un mot de passe de " + b.minimum() + " à " + b.maximum() + " caractères, haché "
                + "par l'hôte (PBKDF2-HMAC-SHA256, sel de 16 octets, format `pbkdf2-sha256$<itérations>$<sel>$<empreinte>`)."
                + " La colonne ne reçoit que l'empreinte.");
        ligne("- Session : " + duree(b.decl().session()) + " au plus, fermée après " + duree(b.decl().inactivite())
                + " sans requête ; " + b.decl().essais() + " essais de connexion par adresse par "
                + (b.decl().fenetre() == 3_600_000L ? "heure" : "minute") + ", en plus du plafond global de l'hôte.");
        ligne("- Qui lit et écrit l'empreinte : le rôle " + roleDuBadge + " seul, sans LOGIN. Il a SELECT sur "
                + Echappement.nom(b.cle().nom()) + " et " + secret + ", INSERT sur " + Echappement.nom(b.cle().nom())
                + ", " + login + " et " + secret + " (la création d'un compte, par une commande locale de l'hôte "
                + "seulement), UPDATE sur " + secret + " (le réhachage après une connexion), rien d'autre. Ses politiques `"
                + GenerateurSql.POLITIQUE_DU_BADGE + "`, `" + GenerateurSql.POLITIQUE_DE_LA_CREATION + "` et `"
                + GenerateurSql.POLITIQUE_DU_REHACHAGE + "` ne lui donnent que la ligne de l'adresse posée par l'hôte : `"
                + GenerateurSql.conditionDuBadge(b.login()) + "`. Le bloc de fin de `schema.sql` refuse l'installation si "
                + "un rôle est à la fois du côté du rôle applicatif et de celui du badge.");
        ligne("- Le rôle applicatif ne lit jamais l'empreinte, et n'écrit ni " + login + " ni " + secret
                + " : aucune route ne crée un compte ni ne change un mot de passe ; la règle d'écriture de "
                + table + " ne s'applique pas à la création d'un compte, que fait l'hôte.");
        ligne("- L'état partagé par les serveurs d'une même base (sessions, compteurs, jetons d'appareil, clé des cookies) : "
                + "quatre tables `etat$...` écrites par `schema.sql`, que le rôle "
                + Echappement.nom(GenerateurSql.roleDeLEtat(sql.role())) + " seul lit et écrit. Elles gardent l'empreinte "
                + "SHA-256 de chaque jeton, jamais le jeton ; l'identité et les heures y sont en clair. Aucune route du "
                + "source ne peut les nommer. Qui prend ce rôle peut fabriquer une session.");
        ligne("");
    }

    /** Une durée du bloc `badge`, pour le rapport : dans la plus grande unité qui la divise. */
    private static String duree(long ms) {
        if (ms % 3_600_000L == 0) {
            return ms / 3_600_000L + " h";
        }
        if (ms % 60_000L == 0) {
            return ms / 60_000L + " min";
        }
        return ms % 1000 == 0 ? ms / 1000 + " s" : ms + " ms";
    }

    private void avertissements(List<Diagnostic> avertissements, boolean schema) {
        ligne("## Avertissements");
        ligne("");
        if (avertissements.isEmpty()) {
            ligne("Aucun avertissement. Cela ne veut pas dire que " + (schema ? "les règles sont justes." : "les routes "
                    + "calculent ce qu'il faut."));
        } else {
            ligne("Tous les avertissements sont listés (ils ne sont pas plafonnés).");
            ligne("");
            for (Diagnostic d : avertissements) {
                ligne("- " + d.code() + ", ligne " + d.position().ligne() + " : " + d.message());
            }
        }
        ligne("");
    }

    private void controles(boolean schema, boolean routes) {
        ligne("## Contrôles appliqués");
        ligne("");
        ligne("Ce source a passé ces contrôles. Pour chacun : ce qu'il vérifie exactement, et ce qu'il ne voit pas.");
        ligne("");
        if (schema) {
            for (ControleDeSecurite c : ControlesDeSecurite.TOUS) {
                ligne("- **" + c.code() + "** vérifie : " + c.verifie() + ". Il ne voit pas : " + c.neVoitPas() + ".");
            }
            ligne("");
            ligne("S'ajoutent les contrôles de noms et de types : tables, champs et types connus et sans doublon "
                    + "(même à la casse près), références vers des tables existantes, comparaisons entre types "
                    + "compatibles (une ligne de `A` ne se compare pas à une ligne de `B`), conditions booléennes, "
                    + "bornes valides, pas de cycle d'alias, aucune règle qui réponde toujours oui ou toujours non "
                    + "(table de vérité), aucun `exists` vrai par la seule clé.");
            ligne("");
        }
        if (routes) {
            ligne("Pour les routes, à la compilation : aucune route en double (même méthode et même chemin), "
                    + "paramètres sans doublon (même à la casse près), chaque nom du corps est un paramètre de la "
                    + "route, paramètres et résultat de type `Int`, `Bool` ou `Text` seulement, bornés ou non, mais "
                    + "chaque paramètre `Text` borné (S004), bornes valides, `+`, `-` et les comparaisons sur des `Int` "
                    + "seulement, un résultat du type que la route déclare, des textes qui tiennent dans 16 Mio de "
                    + "mémoire, nombres de 18 chiffres au plus (ils tiennent dans 64 bits). Ces contrôles ne voient pas "
                    + "les valeurs : ce sont les contrôles émis dans le module (partie « Routes ») qui jugent chaque "
                    + "appel.");
            ligne("");
            if (!modele.tablesLues().isEmpty()) {
                ligne("Pour une route qui lit une table : `Table.all()` est son corps entier, sans paramètre, "
                        + "la table existe, le résultat déclaré est `List<` cette table `>`, `connected` suppose la table `"
                        + Modele.TABLE_DES_UTILISATEURS + "`, ses lignes (" + Limites.LIGNES_PAR_LECTURE + " au plus, "
                        + "leurs textes au plus long) tiennent dans 16 Mio de mémoire, et un module lit au plus "
                        + Limites.MAX_TABLES_LUES + " tables ; sans `connected`, S014 ci-dessus.");
                ligne("");
            }
            if (!modele.routesQuiEcrivent().isEmpty()) {
                ligne("Pour une route qui écrit : `Table.create {...}` ou `Table.delete(p)` est son corps "
                        + "entier, dans une route `POST` ou `DELETE` ; elle porte `connected` (S015 : aucune écriture "
                        + "sans utilisateur) ; la table existe et n'est pas `" + Modele.TABLE_DES_UTILISATEURS + "` ; le "
                        + "résultat déclaré est `Ref<` cette table `>` ; une création donne chaque champ sauf la clé, une "
                        + "fois, par un paramètre dont le type tient dans celui du champ, ou par `me` pour un champ `Ref<"
                        + Modele.TABLE_DES_UTILISATEURS + ">` ; une suppression prend un seul paramètre, `Ref<` la table "
                        + "`>`" + (supprimeParChemin() ? ", celui que le chemin nomme s'il finit par `:nom` ; aucune autre "
                        + "route `DELETE` ne reconnaît la même adresse" : "") + " ; une seule route crée et une seule "
                        + "supprime dans chaque table ; le corps JSON le plus long "
                        + "tient dans 16 Mio de mémoire.");
                ligne("");
            }
            if (modifie()) {
                ligne("Pour une route qui modifie : `Table.update(p) { champ: valeur, ... }` est le corps entier d'une "
                        + "route `PATCH ... connected`, dont le chemin finit par `:p`, la clé, de type `Ref<` la table `>` ; la "
                        + "table a un champ `changed` ; au moins un champ est nommé, jamais la clé, une date, une référence, ni un "
                        + "champ qu'une règle `access` du source consulte (d'où : aucune modification ne change un droit) ; une "
                        + "seule route modifie dans chaque table.");
                ligne("");
            }
        }
    }

    private void apresInstallation() {
        ligne("## À contrôler après l'installation");
        ligne("");
        ligne("Cinq requêtes à lancer sur la base installée. Les contrôles de l'installation sont une photo : "
                + "les requêtes 3 à 5 sont à relancer après chaque changement de rôles (un `GRANT` de rôle, des droits "
                + "par défaut, un nouveau rôle de connexion). Elles n'ont pas été exécutées par ce compilateur.");
        ligne("");
        ligne("```sql");
        ligne("-- 1. Avec le rôle de connexion de l'application : les deux colonnes doivent être fausses.");
        ligne("SELECT rolname, rolsuper, rolbypassrls FROM pg_catalog.pg_roles WHERE rolname = current_user;");
        ligne("-- 2. Chaque table du schéma : les deux colonnes doivent être vraies.");
        ligne("SELECT relname, relrowsecurity, relforcerowsecurity FROM pg_catalog.pg_class");
        ligne("  WHERE relnamespace = 'public'::regnamespace AND relkind = 'r';");
        ligne("-- 3. Les droits donnés : seuls le propriétaire et le rôle " + sql.role() + " doivent apparaître.");
        ligne("SELECT grantee, table_name, privilege_type FROM information_schema.role_table_grants");
        ligne("  WHERE table_schema = 'public';");
        ligne("SELECT grantee, table_name, column_name, privilege_type FROM information_schema.role_column_grants");
        ligne("  WHERE table_schema = 'public';");
        ligne("-- 4. Les membres du rôle " + sql.role() + ", directs ou non : les deux colonnes doivent être fausses.");
        ligne("WITH RECURSIVE m(oid) AS (SELECT oid FROM pg_catalog.pg_roles WHERE rolname = '" + sql.role() + "'");
        ligne("  UNION SELECT a.member FROM pg_catalog.pg_auth_members AS a JOIN m ON a.roleid = m.oid)");
        ligne("SELECT r.rolname, r.rolsuper, r.rolbypassrls FROM m JOIN pg_catalog.pg_roles AS r ON r.oid = m.oid;");
        ligne("-- 5. Les membres directs des rôles prédéfinis qui lisent ou écrivent toutes les tables : aucune ligne.");
        ligne("SELECT r.rolname, g.rolname AS predefini FROM pg_catalog.pg_auth_members AS a");
        ligne("  JOIN pg_catalog.pg_roles AS r ON r.oid = a.member JOIN pg_catalog.pg_roles AS g ON g.oid = a.roleid");
        ligne("  WHERE g.rolname IN ('pg_read_all_data', 'pg_write_all_data');");
        ligne("```");
        ligne("");
    }

    private void nonVerifie(boolean schema, boolean routes) {
        ligne("## Ce que ce compilateur ne vérifie pas encore");
        ligne("");
        List<String> points = new ArrayList<>();
        boolean lecture = !modele.tablesLues().isEmpty();
        boolean ecriture = !modele.routesQuiEcrivent().isEmpty();
        if (schema) {
            points.addAll(List.of(POINTS_DU_SCHEMA));
        }
        if (routes) {
            points.addAll(List.of(POINTS_DES_ROUTES));
        }
        // avec un bloc `badge`, ou une route servie en HTTP, d'autres phrases ne sont plus vraies.
        boolean servie = !GenerateurWasm.routesHttp(modele, module != null && module.http()).isEmpty();
        if (servie && modele.badge == null) {
            remplacer(points, RIEN_N_EST_SERVI, "L'hôte ne sert que les routes qui ont un export `"
                    + GenerateurWasm.PREFIXE_HTTP + "<route>`, sur `127.0.0.1` : il n'y a ");
        }
        if (modele.badge != null) {
            pointsAvecLeBadge(points, lecture, ecriture, routes);
        } else if (ecriture) {
            // les mêmes phrases changent, autrement ; l'identité d'essai vaut pour les écritures.
            remplacer(points, AUCUNE_ROUTE_NE_TOUCHE_LA_BASE, "Les routes de ce module écrivent dans la base"
                    + (lecture ? " et la lisent" : "") + " ; il n'y a ni session, ni limite de débit.");
            remplacer(points, NI_UTILISATEUR, NI_UTILISATEUR_AUTHENTIFIE);
            points.add(POINTS_DES_LECTURES[0].replace(HORS_DU_BANC_LECTURE, lecture ? "Hors de ce banc, l'hôte refuse "
                    + "d'appeler une route qui lit la base ou y écrit, et il ne sert jamais en HTTP une route qui écrit."
                    : "Hors de ce banc, l'hôte refuse d'appeler une route qui écrit dans la base, et il ne la sert jamais "
                    + "en HTTP."));
            if (lecture) {
                points.addAll(List.of(POINTS_DES_LECTURES).subList(1, POINTS_DES_LECTURES.length));
            }
            points.addAll(List.of(POINTS_DES_ECRITURES));
            points.add("Les pages, les dépendances, le gardien et le badge ne sont pas encore pris en charge. Les routes "
                    + "ne le sont qu'en partie (étape 6 de WebAssembly) : un calcul sur des entiers, des `Bool` et des "
                    + "textes reçus, la lecture de toutes les lignes d'une table, la création ou la suppression d'une "
                    + "ligne, sans HTTP pour les routes qui lisent ou écrivent, sans modification d'une ligne, sans "
                    + "session vraie.");
        } else if (lecture) {
            // Deux phrases des étapes précédentes ne sont plus vraies quand une route lit la base : elles changent, et
            // chacune doit être trouvée une fois exactement (sinon un bogue, plutôt qu'un rapport faux).
            remplacer(points, AUCUNE_ROUTE_NE_TOUCHE_LA_BASE, UNE_ROUTE_LIT_LA_BASE);
            remplacer(points, NI_UTILISATEUR, NI_UTILISATEUR_AUTHENTIFIE);
            points.addAll(List.of(POINTS_DES_LECTURES));
            points.add("Les pages, les dépendances, le gardien et le badge ne sont pas encore pris en charge. Les routes "
                    + "ne le sont qu'en partie (étape 4 de WebAssembly) : un calcul sur des entiers, des `Bool` et des "
                    + "textes reçus, ou la lecture de toutes les lignes d'une table, sans HTTP" + (servie ? " pour les routes "
                    + "qui lisent" : "") + ", sans écriture ni suppression dans la base, sans session vraie.");
        } else {
            points.add("Les pages, les dépendances, le gardien et le badge ne sont pas encore pris en charge. Les routes "
                    + "ne le sont qu'en partie (étape 2 de WebAssembly) : un calcul sur des entiers, des `Bool` et des "
                    + "textes reçus, " + (servie ? "" : "sans HTTP, ") + "sans base, sans utilisateur.");
        }
        for (int k = 0; k < points.size(); k++) {
            ligne((k + 1) + ". " + points.get(k));
        }
        ligne("");
    }

    private static final String RIEN_N_EST_SERVI = "Aucune route n'est servie : il n'y a ni serveur HTTP, ";
    private static final String NI_UTILISATEUR = "ni session, ni utilisateur (`me`), ni limite de débit";

    /** les mêmes points quand le source a un bloc `badge` ; aucun ne dit qu'il n'y a pas de session. */
    private void pointsAvecLeBadge(List<String> points, boolean lecture, boolean ecriture, boolean routes) {
        remplacer(points, "`Secret` ne hache rien à cette étape, et rien n'est authentifié.",
                "Un `Secret` autre que celui du badge n'est pas haché.");
        remplacer(points, AUCUNE_ROUTE_NE_TOUCHE_LA_BASE, ecriture ? "Les routes de ce module écrivent dans la base"
                + (lecture ? " et la lisent." : ".") : lecture ? "Les routes de ce module lisent la base, sans rien y écrire."
                : "Aucune route ne touche la base.");
        if (routes) {
            remplacer(points, RIEN_N_EST_SERVI + NI_UTILISATEUR + ".", "Le serveur local de l'hôte n'écoute que sur "
                    + "`127.0.0.1`, sans chiffrement ; il limite les essais de connexion et, pour chaque utilisateur, les "
                    + (modifie() ? supprimeParChemin() ? "créations, les modifications et les suppressions, comptées ensemble"
                    : "créations et les modifications, comptées ensemble"
                    : supprimeParChemin() ? "créations et les suppressions, comptées ensemble" : "créations")
                    + (rendDesPages() ? ", et à part les lectures" : "")
                    + ", pas les autres requêtes.");
        }
        if (modele.routes.values().stream().anyMatch(InfoRoute::connecte)) {
            boolean parPages = rendDesPages();
            points.add("L'utilisateur qu'une route `connected` voit est celui de la session du badge ; dans les bancs d'essai "
                    + "de l'hôte (`hote\\base`), une identité d'essai. Hors de ces bancs, l'hôte n'appelle aucune route qui "
                    + (parPages ? "supprime " + (supprimeParChemin() ? "par un corps JSON" : "une ligne") + ", et il ne sert une "
                    + "création, " + (supprimeParChemin() ? "une suppression par chemin " : "") + "ou une lecture page par page "
                    + "qu'en HTTP, sous une session." : supprimeParChemin() ? "lit la base ou qui supprime par un corps JSON, et il ne sert une création, ou une "
                    + "suppression par chemin, qu'en HTTP, sous une session."
                    : "lit la base ou qui en supprime une ligne, et il ne sert une création qu'en HTTP, sous une session."));
        }
        if (modifie()) {
            points.add("Une modification (`PATCH`) n'est servie qu'en HTTP, sous une session, et seulement si le texte des règles de la "
                    + "base a été comparé (`--empreinte-des-regles`). Deux modifications simultanées d'une même ligne se suivent, "
                    + "et la dernière validée reste : l'hôte ne dit pas au second que la ligne a changé depuis qu'il l'a lue. Le "
                    + "texte d'avant n'est gardé nulle part ; seule la date de la dernière modification le dit.");
        }
        if (lecture) {
            points.addAll(List.of(POINTS_DES_LECTURES).subList(1, POINTS_DES_LECTURES.length));
        }
        if (rendDesPages()) {
            points.add("Une liste servie page par page n'est pas un instantané : chaque page est lue à part, telle qu'est la base "
                    + "à ce moment. Une ligne créée ou devenue lisible entre deux pages n'y est que si sa clé, tirée au hasard, "
                    + "suit le curseur ; une ligne supprimée ou devenue illisible n'y est plus. Une ligne présente et lisible du "
                    + "début à la fin y est une fois exactement.");
        }
        if (ecriture) {
            points.addAll(List.of(POINTS_DES_ECRITURES));
        }
        points.add("Les pages, les dépendances et le gardien ne sont pas encore pris en charge. Les routes ne le sont qu'en "
                + "partie : un calcul sur des entiers, des `Bool` et des textes reçus, la lecture de toutes les lignes d'une "
                + "table, la création ou la suppression d'une ligne, " + (modifie() ? "la modification des champs nommés d'une "
                + "ligne" : "sans modification d'une ligne") + " ; de celles qui touchent la "
                + "base, le serveur ne sert que les créations" + (modifie() ? ", les modifications" : "") + (rendDesPages() ? (supprimeParChemin() ? ", les suppressions par "
                + "chemin" : "") + " et les lectures page par page, " + (modele.routes.values().stream().anyMatch(r -> r.filtre != null)
                ? "sans autre filtre qu'un champ `Ref`" : "sans filtre") + ", sans autre tri que la clé, sans une ligne seule."
                : supprimeParChemin() ? " et les suppressions par chemin." : "."));
    }

    /** vrai si une route de ce module rend ses lignes page par page en HTTP. */
    private boolean rendDesPages() {
        return module != null && !GenerateurWasm.tablesPaginees(modele, module.http()).isEmpty();
    }

    /** vrai si une route supprime la ligne dont son chemin donne la clé (`/notes/:id`). */
    private boolean supprimeParChemin() {
        return modele.routesQuiEcrivent().stream().anyMatch(InfoRoute::parChemin);
    }

    /** vrai si une route modifie une ligne (`PATCH /notes/:id`). */
    private boolean modifie() {
        return modele.routesQuiEcrivent().stream().anyMatch(r -> r.ecriture.modification());
    }

    private static final String[] POINTS_DES_ROUTES = {
        "Le module n'a été chargé dans aucun moteur par ce compilateur. Le banc d'essai (`hote\\banc`) et l'hôte "
                + "minimal (`hote\\`) chargent les modules des exemples de `exemples\\wasm` dans Endive 1.3.1, appellent "
                + "leurs routes et comparent les résultats ; un module produit depuis un autre source n'a été essayé "
                + "dans aucun moteur.",
        RIEN_N_EST_SERVI + NI_UTILISATEUR + ". "
                + "Seul un programme qui charge le module peut appeler ses fonctions, avec des nombres et des zones de sa "
                + "mémoire ; l'hôte minimal pose un temps maximal à chaque appel, la limite n'est pas dans le module.",
        "`manifeste.txt` n'est pas signé : l'hôte y vérifie l'empreinte du module, ce qui arrête un module changé "
                + "seul, mais pas un module et un manifeste changés ensemble. L'empreinte du manifeste, en tête de ce "
                + "rapport, est à comparer par qui installe le module.",
        "Un motif de refus dit la sorte d'entrée refusée, pas le paramètre ; un arrêt sans motif ne dit pas lequel des "
                + "contrôles l'a causé (le banc d'essai le retrouve en suivant les instructions exécutées).",
        "Les contrôles émis supposent un moteur conforme à la norme WebAssembly, et un hôte qui donne chaque `i32` sous "
                + "sa forme canonique (entre -2147483648 et 2147483647) : Endive 1.3.1 ne la contrôle pas, et un `Bool` "
                + "reçu sous une autre forme peut passer le sas (constaté sur le banc d'essai). Un bogue du moteur, ou "
                + "de l'hôte, n'est pas vu par le compilateur.",
        "L'hôte ne doit pas croire un module sur parole : avant de se servir d'un texte rendu, il doit vérifier que sa "
                + "zone est dans la mémoire, et qu'il est de l'UTF-8 bien formé sans NUL (le banc d'essai le fait, et "
                + "refuse un module écrit à la main qui rend une zone hors de la mémoire).",
    };

    /** Les phrases qui changent quand une route lit la base, et leur nouvelle forme. */
    private static final String AUCUNE_ROUTE_NE_TOUCHE_LA_BASE = "Aucune route ne touche la base, et il n'y a ni "
            + "session, ni limite de débit.";
    private static final String UNE_ROUTE_LIT_LA_BASE = "Les routes de ce module lisent la base, sans rien y écrire ; "
            + "il n'y a ni session, ni limite de débit.";
    private static final String NI_UTILISATEUR_AUTHENTIFIE = "ni session, ni utilisateur authentifié (`me` n'est "
            + "qu'une identité d'essai, voir plus bas), ni limite de débit";

    /** Remplace une phrase dans la liste des points ; elle doit s'y trouver une fois exactement. */
    private static void remplacer(List<String> points, String ancienne, String nouvelle) {
        int trouvees = 0;
        for (int k = 0; k < points.size(); k++) {
            String p = points.get(k);
            int i = p.indexOf(ancienne);
            if (i >= 0) {
                trouvees += p.indexOf(ancienne, i + 1) >= 0 ? 2 : 1;
                points.set(k, p.replace(ancienne, nouvelle));
            }
        }
        if (trouvees != 1) {
            throw new IllegalStateException("phrase trouvée " + trouvees + " fois dans les points : " + ancienne);
        }
    }

    private static final String HORS_DU_BANC_LECTURE = "Hors de ce banc, l'hôte refuse d'appeler une route qui lit la "
            + "base.";

    /** ce qui n'est pas vérifié pour une route qui lit la base. */
    private static final String[] POINTS_DES_LECTURES = {
        "L'utilisateur qu'une route `connected` voit est une identité d'essai, donnée par le banc d'essai de l'hôte "
                + "(`hote\\base`) : il n'y a ni authentification, ni session, ni badge. " + HORS_DU_BANC_LECTURE,
        "Les lignes rendues sont celles que PostgreSQL laisse voir au rôle de connexion, sous les politiques du schéma, "
                + "avec `app.user_id` posé par l'hôte : c'est l'hôte qui vérifie au démarrage que ce rôle ne contourne "
                + "pas la RLS (ni superutilisateur, ni `BYPASSRLS`, ni propriétaire), pas le compilateur. Les essais de "
                + "l'étape 4 le comparent sur PostgreSQL 18.7 seulement.",
        "Les lignes sont rendues dans l'ordre de leur clé (`ORDER BY` la colonne `Id`) ; au-delà de "
                + Limites.LIGNES_PAR_LECTURE + " lignes lisibles, l'appel est refusé par l'hôte, rien n'est tronqué "
                + "(plafond provisoire, en attendant les limites du gardien).",
    };

    private static final String[] POINTS_DES_ECRITURES = {
        "Une écriture ne passe que par la règle de sa table, appliquée par PostgreSQL : `WITH CHECK` de la politique "
                + "INSERT pour une création, `USING` de la politique DELETE pour une suppression. Le compilateur ne sait "
                + "pas si la règle est juste ; l'hôte ne relit pas la ligne écrite (pas de `RETURNING`, qui la lirait "
                + "sous la règle de lecture). Les essais de l'étape 6 le comparent sur PostgreSQL 18.7 seulement.",
        "Une création qui désigne une autre ligne (`Ref`) passe par la contrainte de référence, hors des règles : son "
                + "échec ou son succès dit si la ligne désignée existe, même illisible ; et la ligne désignée ne peut "
                + "plus être supprimée (`ON DELETE RESTRICT`).",
        "Une écriture dont la validation (`COMMIT`) reste sans réponse a une issue inconnue : l'hôte la compte comme un "
                + "échec et ne la rejoue jamais (provisoire) ; il n'y a pas de clé d'idempotence.",
        "Modifier une ligne n'est pas encore possible ; la table `User`, et une table qui a un champ `Email` ou "
                + "`Secret`, ne se remplissent pas encore par une route.",
    };

    private static final String[] POINTS_DU_SCHEMA = {
            "Une règle fausse reste fausse. Le compilateur applique la règle ; il ne sait pas si elle est juste.",
            "Le schéma généré n'a été exécuté sur aucun PostgreSQL par ce compilateur : ni sa syntaxe, ni l'effet "
                    + "réel des politiques et des droits par colonne, ni l'absence de récursion à l'exécution "
                    + "n'ont été essayés.",
            "Les règles ne valent que si l'application se connecte avec un rôle qui n'est ni superutilisateur, "
                    + "ni `BYPASSRLS`, ni propriétaire des tables.",
            "Elles ne valent que si l'application pose `app.user_id` elle-même, dans chaque transaction, depuis "
                    + "une session vérifiée.",
            "Les règles filtrent des lignes, pas des colonnes : un champ `personal` d'une ligne lisible reste "
                    + "lisible en SQL. Seules les colonnes `Secret` sont retirées des droits de lecture.",
            "`Secret` ne hache rien à cette étape, et rien n'est authentifié. Les bornes d'un "
                    + "`Secret<Text<a..b>>` portent sur la valeur avant hachage et ne sont pas contrôlées par la "
                    + "base. Aucune route ne touche la base, et il n'y a ni session, ni limite de débit.",
            "`write` couvre la création et la modification : une même condition pour INSERT et pour UPDATE. "
                    + "On ne peut pas encore dire « tout le monde crée, seul le propriétaire modifie ».",
            "L'auto-promotion n'est refusée que dans quatre cas : un champ d'autorité de `User` (S009) ; la valeur "
                    + "d'un champ, autre qu'une référence, qu'un utilisateur sans lien avec la ligne fixe lui-même et "
                    + "qu'une règle d'une AUTRE table lit (S013) ; une ligne que seul un AUTRE utilisateur désigné, "
                    + "qu'il nomme, lui permet d'écrire (S013) ; une table en cause où une route du module crée des "
                    + "lignes (S013). Ailleurs, S013 ne fait qu'avertir : une adhésion libre par des références seules, une valeur lue par les règles de sa propre table. Son calcul "
                    + "est approché : il peut avertir, ou refuser, à tort.",
            "Modifier ou supprimer exige de pouvoir lire la ligne : la règle de lecture est ajoutée au `USING` des "
                    + "politiques UPDATE et DELETE. C'est plus fermé que la règle écrite : une table dont la lecture "
                    + "est `never` ne peut être ni modifiée ni vidée par l'application. Créer une ligne (INSERT) "
                    + "reste possible sans pouvoir la lire, et on ne peut pas encore écrire une règle `write` ou "
                    + "`delete` plus large que `read`.",
            "Une sous-requête (`exists`, chemin à travers une référence) ne voit que les lignes que "
                    + "l'utilisateur a le droit de lire dans l'autre table. Le résultat d'une règle dépend donc "
                    + "aussi des règles de lecture des tables consultées.",
            "Les contraintes de clé et de référence révèlent l'existence de lignes invisibles. Un client peut "
                    + "aussi choisir lui-même l'identifiant d'une ligne qu'il crée.",
            "TRUNCATE, les sauvegardes, les réplicas et les vues du propriétaire ne passent pas par les règles.",
            "Le classement des règles ne voit que deux liens entre leurs conditions : un `Bool` comparé à `true` et à "
                    + "`false`, et `==` suivi de proche en proche (`a == b`, `b == c`, donc `a == c`). Une règle dite "
                    + "« ouverte sans utilisateur » peut être fermée par les données, et une règle toujours vraie à cause "
                    + "d'un autre lien n'est pas reconnue.",
            "La validité d'une adresse `Email` : seule la longueur (3 à 254) et la présence d'un `@` sont contrôlées.",
            "Les canaux cachés : temps de réponse, compteurs, courses entre transactions.",
            "Tout ce qui est changé à la main dans la base après l'installation, et toute migration d'une base existante.",
    };

    private void baseDeConfiance(boolean schema, boolean routes) {
        ligne("## Base de confiance");
        ligne("");
        ligne("Ce sur quoi on s'appuie sans l'avoir écrit ni vérifié :");
        ligne("");
        ligne("- le JDK (Java 17) qui exécute le compilateur, et la machine qui compile ;");
        ligne("- le compilateur lui-même : ses tests cherchent à le casser, ils ne prouvent pas qu'il est juste ;");
        if (schema) {
            ligne("- PostgreSQL : la sécurité par lignes, les droits par colonne, les rôles, `current_setting`, "
                    + "`gen_random_uuid` (version 13 ou plus) ;");
            ligne("- l'administrateur de la base : il lit tout, `Secret` compris, et lui seul change les champs d'autorité ;");
        }
        if (routes) {
            ligne("- le moteur WebAssembly qui valide, charge et exécute `module.wasm` : sur le banc d'essai et dans "
                    + "l'hôte minimal, Endive 1.3.1 (deux jar de Maven Central, en Java), avec le même JDK ; un autre "
                    + "moteur n'a pas été essayé ;");
        }
        if (!modele.tablesLues().isEmpty()) {
            ligne("- le pilote JDBC de PostgreSQL par lequel l'hôte minimal lit la base (pgjdbc 42.7.15, un jar de Maven "
                    + "Central) ;");
        }
        if (schema) {
            ligne("- l'application et son hébergement : la connexion à la base, la pose de `app.user_id`, les sauvegardes.");
        } else {
            ligne("- le programme qui charge le module et l'appelle, et son hébergement : ce qu'il donne au module et ce "
                    + "qu'il fait du résultat.");
        }
    }

    // ------------------------------------------------------------------ une règle en clair

    private static String titre(Operation operation) {
        switch (operation) {
            case READ:
                return "lire";
            case WRITE:
                return "écrire (créer et modifier)";
            default:
                return "supprimer";
        }
    }

    private void enClair(Expr e) {
        if (e instanceof Jamais) {
            sb.ajouter("personne ; l'opération est interdite à tous");
        } else if (e instanceof Toujours) {
            sb.ajouter("tout le monde, sans condition, même sans être connecté");
        } else if (e instanceof Connecte) {
            sb.ajouter("tout utilisateur connecté, quel qu'il soit, pour toutes les lignes");
        } else {
            phrase(e);
        }
    }

    /** Écrit la condition en français, directement dans le rapport (sa taille est ainsi comptée au fur et à mesure). */
    private void phrase(Expr e) {
        if (e instanceof Chemin c) {
            valeur(c, SUJET);
            sb.ajouter(" est vrai");
        } else if (e instanceof Comparaison c) {
            valeur(c.gauche(), SUJET);
            sb.ajouter(c.egal() ? " est égal " : " est différent ");
            valeur(c.droite(), c.egal() ? APRES_A : APRES_DE);
        } else if (e instanceof Non n) {
            sb.ajouter("il est faux que (");
            phrase(n.operande());
            sb.ajouter(")");
        } else if (e instanceof Et et) {
            joindre(et.operandes(), " ET ");
        } else if (e instanceof Ou ou) {
            joindre(ou.operandes(), " OU ");
        } else if (e instanceof Existe ex) {
            // Le champ de gauche appartient à la table du exists, la valeur de droite à la ligne de la règle : on le dit.
            String table = Echappement.nom(ex.table());
            sb.ajouter("il existe une ligne de " + table + " où ");
            for (int k = 0; k < ex.conditions().size(); k++) {
                Condition c = ex.conditions().get(k);
                sb.ajouter((k > 0 ? " et où " : "") + "le champ " + Echappement.nom(c.champ()) + " de " + table
                        + " est égal ");
                valeur(c.valeur(), APRES_A);
            }
        } else {
            valeur(e, SUJET);
        }
    }

    private void joindre(List<Expr> operandes, String lien) {
        for (int k = 0; k < operandes.size(); k++) {
            Expr o = operandes.get(k);
            sb.ajouter(k > 0 ? lien : "");
            if (o instanceof Et || o instanceof Ou) {
                sb.ajouter("(");
                phrase(o);
                sb.ajouter(")");
            } else {
                phrase(o);
            }
        }
    }

    // Où la valeur se place dans la phrase : en sujet, après « égal à », après « différent de ».
    private static final int SUJET = 0;
    private static final int APRES_A = 1;
    private static final int APRES_DE = 2;

    /** Écrit une valeur, avec l'article qui convient à sa place (« le champ », « au champ », « du champ »). */
    private void valeur(Expr e, int place) {
        if (e instanceof Chemin c) {
            // Chaque nom est échappé à part : deux longs chemins ne peuvent pas être coupés au même endroit.
            sb.ajouter(new String[] {"le champ ", "au champ ", "du champ "}[place]);
            for (int k = 0; k < c.segments().size(); k++) {
                sb.ajouter((k > 0 ? "." : "") + Echappement.nom(c.segments().get(k).nom()));
            }
            sb.ajouter(" de cette ligne");
        } else if (e instanceof Moi) {
            sb.ajouter(new String[] {"", "à ", "de "}[place] + "l'utilisateur connecté");
        } else if (e instanceof Ceci) {
            sb.ajouter(new String[] {"", "à ", "de "}[place] + "cette ligne");
        } else if (e instanceof Booleen b) {
            sb.ajouter(new String[] {"", "à ", "de "}[place] + (b.valeur() ? "vrai" : "faux"));
        } else {
            sb.ajouter(new String[] {"le résultat de (", "au résultat de (", "du résultat de ("}[place]);
            phrase(e);
            sb.ajouter(")");
        }
    }

    // ------------------------------------------------------------------ outils

    private void ligne(String texte) {
        sb.ligne(texte);
    }

    public static String sha256(byte[] octets) {
        try {
            byte[] empreinte = MessageDigest.getInstance("SHA-256").digest(octets);
            StringBuilder hex = new StringBuilder();
            for (byte b : empreinte) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 absent du JDK", e);
        }
    }
}
