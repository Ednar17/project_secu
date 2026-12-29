package langage.tests;

import java.nio.charset.StandardCharsets;
import java.util.List;

import langage.Annulation;
import langage.Compilateur;
import langage.Limites;
import langage.Resultat;
import langage.diagnostic.Codes;
import langage.generation.Tampon;

/**
 * Le compilateur comme programme : ce qu'il produit est borné, le temps qu'il met aussi,
 * et une compilation qu'on abandonne s'arrête vraiment.
 */
public final class TestsBornes {

    // ------------------------------------------------------------------ taille des sorties (B006)

    /**
     * Le source qui grossit le plus : des chemins de huit segments (sept sous-requêtes chacun),
     * cent par règle, dans des règles d'écriture (recopiées trois fois dans le schéma, puis dans le rapport).
     */
    private static String amplificateur(int regles) {
        String chemin = "r.r.r.r.r.r.r.ok";
        String condition = "owner == me and (" + chemin + (" or " + chemin).repeat(Limites.MAX_OPERANDES - 1) + ")";
        StringBuilder sb = new StringBuilder(Outils.USER
                + "table A {\n id: Id\n r: Ref<A>\n ok: Bool\n owner: Ref<User>\n" + Outils.FERME + "}\n");
        for (int k = 0; k < regles; k++) {
            if (k % Limites.MAX_REGLES_PAR_TABLE == 0) {
                sb.append(k == 0 ? "" : "}\n").append("extend A {\n");
            }
            sb.append(" access write when ").append(condition).append('\n');
        }
        return sb.append("}\n").toString();
    }

    private static long octets(Resultat r) {
        return r.schemaSql().getBytes(StandardCharsets.UTF_8).length + (long) r.rapport().getBytes(StandardCharsets.UTF_8).length;
    }

    public void testLesSortiesSontBorneesAVingtMegaoctets() {
        // Témoin : dix règles donnent déjà plusieurs mégaoctets, et passent.
        String petit = amplificateur(10);
        Resultat r = Outils.accepte(petit);
        long produit = octets(r);
        Verif.vrai(produit > 100L * petit.length(), "le source grossit bien plus de cent fois (" + petit.length() + " -> " + produit + ")");
        Verif.vrai(produit <= Limites.TAILLE_MAX_SORTIES, "sous la borne");

        // Cent quatre-vingts règles : un source de moins d'un mégaoctet qui voudrait des dizaines de mégaoctets. Prouver ses
        // règles demande moins que le budget de preuve : c'est bien la borne des sorties qui l'arrête.
        String gros = amplificateur(180);
        Verif.vrai(gros.length() < Limites.TAILLE_MAX_SOURCE, "le source lui-même est dans la limite (" + gros.length() + ")");
        long debut = System.nanoTime();
        r = Outils.refuseSeul(gros, Codes.SORTIE_TROP_GROSSE, 1);
        long millis = (System.nanoTime() - debut) / 1_000_000;
        Verif.contient(r.erreurs().get(0).message(), "plus de 20 Mo", "le message donne la borne");
        Verif.vrai(millis < 20_000, "refusé sans tout produire (" + millis + " ms)");

        // Quatre cents règles (2 096 833 pas) : depuis que le budget de preuve est de 1 000 000, l'autre borne l'arrête la
        // première, avant qu'aucune sortie ne commence. Il reste refusé, plus tôt et pour une autre raison.
        String tropCher = amplificateur(400);
        Verif.vrai(tropCher.length() < Limites.TAILLE_MAX_SOURCE, "le source lui-même est dans la limite (" + tropCher.length() + ")");
        r = Outils.refuseSeul(tropCher, Codes.PREUVE_TROP_COUTEUSE, 145);
        Verif.vrai(r.schemaSql() == null && r.rapport() == null, "aucune sortie");
    }

    public void testLaBorneCompteLesDeuxSortiesEnsemble() {
        // On cherche, par dichotomie, le plus gros source accepté : ses deux sorties réunies tiennent
        // sous la borne, et une règle de plus est refusée par B006 (rien d'autre, aucune sortie).
        int bas = 10;
        int haut = 400;
        while (haut - bas > 1) {
            int milieu = (bas + haut) / 2;
            if (Outils.compiler(amplificateur(milieu)).reussie()) {
                bas = milieu;
            } else {
                haut = milieu;
            }
        }
        Resultat dernier = Outils.accepte(amplificateur(bas));
        Verif.vrai(octets(dernier) <= Limites.TAILLE_MAX_SORTIES, "le plus gros accepté tient sous la borne : " + octets(dernier));
        Verif.vrai(octets(dernier) > Limites.TAILLE_MAX_SORTIES * 9 / 10, "et il en est proche : la borne est bien celle annoncée");
        Outils.refuseSeul(amplificateur(haut), Codes.SORTIE_TROP_GROSSE, 1);
    }

    public void testLeTamponCompteEnOctetsEtPartageSonBudget() {
        Tampon.Budget budget = new Tampon.Budget(10);
        Tampon a = new Tampon(budget);
        Tampon b = new Tampon(budget);
        a.ajouter("abcd");          // 4 octets
        b.ajouter("éé");  // 2 caractères, 4 octets
        try {
            a.ajouter("€");    // 1 caractère, 3 octets : total 11, un de trop
        } catch (Tampon.SortieTropGrosse attendu) {
            return;
        }
        throw new AssertionError("le budget de 10 octets, partagé par les deux tampons, aurait dû être dépassé");
    }

    public void testLeTamponRefuseAuDela() {
        Tampon.Budget budget = new Tampon.Budget(10);
        Tampon a = new Tampon(budget);
        a.ajouter("0123456789"); // exactement le budget : accepté
        Verif.egal("0123456789", a.toString(), "le contenu est là");
        try {
            new Tampon(budget).ajouter("x");
        } catch (Tampon.SortieTropGrosse attendu) {
            return;
        }
        throw new AssertionError("un octet de trop accepté");
    }

    // ------------------------------------------------------------------ temps

    public void testLeRapportEstLineaire() {
        // Beaucoup de champs marqués et beaucoup de règles : le temps suit la taille du source.
        StringBuilder sb = new StringBuilder(Outils.USER);
        for (int t = 0; t < 100; t++) {
            sb.append("table T").append(t).append(" {\n id: Id\n owner: Ref<User>\n");
            for (int c = 0; c < 150; c++) {
                sb.append(" c").append(c).append(": Email personal\n");
            }
            sb.append(" access read when owner == me\n access write when owner == me\n access delete when owner == me\n}\n");
            for (int e = 0; e < 5; e++) {
                sb.append("extend T").append(t).append(" {\n access read when c0 == c1 and owner == me\n}\n");
            }
        }
        String source = sb.toString();
        Verif.vrai(source.length() > 300_000 && source.length() < Limites.TAILLE_MAX_SOURCE, "environ 360 Ko : " + source.length());
        long debut = System.nanoTime();
        Resultat r = Outils.accepte(source);
        long millis = (System.nanoTime() - debut) / 1_000_000;
        Verif.vrai(millis < 5_000, "15 000 champs marqués et 800 règles en " + millis + " ms (25 s avant)");
        Verif.contient(r.rapport(), "- `T99`.`c0` (personal) : lisible par quiconque passe une règle de lecture de `T99`",
                "le dernier champ est bien listé");
        Verif.egal(100 * 5 * 2, Outils.compter(r.rapport(), "  - Utilisé dans une règle : `access read` de `T"),
                "chaque usage d'un champ personnel dans une règle est noté, une fois");
    }

    // ------------------------------------------------------------------ annulation

    public void testUneCompilationInterrompueSArreteVraiment() throws InterruptedException {
        // Le fil qui compile est interrompu avant de commencer : la compilation ne rend pas un résultat,
        // elle lève, et le fil se termine. C'est ce que fait le mode lot pour un fichier hors délai.
        String source = amplificateur(50);
        Throwable[] vu = new Throwable[1];
        Resultat[] rendu = new Resultat[1];
        Thread fil = new Thread(() -> {
            Thread.currentThread().interrupt();
            try {
                rendu[0] = Compilateur.compilerTexte("x.lg", source);
            } catch (Throwable t) {
                vu[0] = t;
            }
        });
        fil.setDaemon(true);
        fil.start();
        fil.join(10_000);
        Verif.vrai(!fil.isAlive(), "le fil est terminé");
        Verif.vrai(rendu[0] == null, "aucun résultat n'est rendu : ni succès, ni erreur interne déguisée");
        Verif.vrai(vu[0] instanceof Annulation.CompilationAnnulee, "l'annulation remonte telle quelle, obtenu " + vu[0]);
    }

    public void testUneCompilationInterrompueEnRouteSArreteVite() throws InterruptedException {
        // Interrompue pendant le travail (un source lent : beaucoup de sorties à produire).
        String source = amplificateur(60);
        Throwable[] vu = new Throwable[1];
        Thread fil = new Thread(() -> {
            try {
                while (true) {
                    Compilateur.compilerTexte("x.lg", source);
                }
            } catch (Throwable t) {
                vu[0] = t;
            }
        });
        fil.setDaemon(true);
        fil.start();
        Thread.sleep(150);
        long debut = System.nanoTime();
        fil.interrupt();
        fil.join(10_000);
        long millis = (System.nanoTime() - debut) / 1_000_000;
        Verif.vrai(!fil.isAlive(), "le fil est terminé");
        Verif.vrai(vu[0] instanceof Annulation.CompilationAnnulee, "arrêté par l'annulation, obtenu " + vu[0]);
        Verif.vrai(millis < 2_000, "arrêt en " + millis + " ms");
    }

    public void testSansInterruptionRienNeChange() {
        // Garde-fou du garde-fou : un fil ordinaire compile normalement.
        Verif.egal(List.of(), Outils.codes(Outils.compiler(Outils.notes())), "aucune erreur");
    }
}
