# Contribuer

Une tâche, une branche, une demande de fusion.

1. **Ouvrez une tâche** (onglet Issues) qui dit ce que vous voulez faire et pourquoi. Attendez un accord avant de coder.
2. **Travaillez sur une branche à vous**, dans votre copie du dépôt. Personne ne pousse sur `main`.
3. **Ouvrez une demande de fusion** qui cite la tâche. L'intégration continue doit passer, et quelqu'un doit la relire.

## Ce qui est attendu d'un changement

- Un seul sujet par demande.
- Un essai qui échoue sans le changement et passe avec.
- Aucune dépendance ajoutée.
- Aucun secret, aucune donnée personnelle, aucun chemin de votre machine.
- Les essais de la partie touchée passent :

| Partie | Commande |
|---|---|
| `front/` | `npm test` dans `front/` |
| `site/` | `npm test` dans `site/` |
| `backend/` | `construire.ps1`, puis `tester.ps1` ; et `passe.ps1` si vous touchez au serveur ou à la base |

`site/front-maison/` est une copie de `front/version-figee/` : ne la retouchez pas à la main, changez `front/` d'abord.

## Sécurité

Un problème de sécurité ne se signale pas dans une tâche publique : voyez [`SECURITY.md`](SECURITY.md).

## Pour le propriétaire du dépôt

`.github/protection.json` contient les règles prévues pour `main` : intégration continue exigée, une relecture, historique linéaire, ni poussée forcée ni
suppression. Le fichier ne s'applique pas tout seul :

```
gh api -X PUT repos/{owner}/{repo}/branches/main/protection --input .github/protection.json
```

CodeQL et Scorecard ne tournent que sur un dépôt public.
