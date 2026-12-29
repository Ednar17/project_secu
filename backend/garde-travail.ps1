# La garde commune du dossier de travail des bancs : dit si un dossier peut etre vide sans risque.
# Script en ASCII pur. Ce fichier ne fait que definir Test-DossierDeTravail : il ne supprime rien, n'ecrit rien, ne
# lance rien.
#
# Un dossier de travail est supprime puis recree a chaque passage du script qui l'emploie. La garde ne
# l'accepte que :
#   - s'il est un sous-dossier de <Racine>\out (le texte de son chemin complet) ;
#   - si aucun dossier de son chemin, de lui-meme jusqu'a out compris, n'est un lien ou une jonction ;
#   - s'il est absent, vide, ou marque du temoin que le script y ecrit a la creation.
#
# Rend une table : Chemin, le chemin complet du dossier, sans barre finale ; Refus, $null si le dossier est
# accepte, sinon le message a ecrire. Sur un refus, le script appelant sort avec le code 2 sans rien supprimer.

function Test-DossierDeTravail {
    param(
        [Parameter(Mandatory = $true)][string]$Racine,
        [Parameter(Mandatory = $true)][string]$Travail,
        [Parameter(Mandatory = $true)][string]$NomTemoin,
        [Parameter(Mandatory = $true)][string]$LigneTemoin,
        [Parameter(Mandatory = $true)][string]$Qui
    )
    # "du banc", "du rejeu", mais "de l'hote" (voyelle ou h muet), dans les messages de refus.
    $deQui = "du $Qui"
    if ($Qui -match '^[aeiouhAEIOUH]') { $deQui = "de l'$Qui" }
    $barres = [char[]]@('\', '/')
    try {
        $out = [System.IO.Path]::GetFullPath((Join-Path $Racine 'out')).TrimEnd($barres)
        # Sans barre finale : "out\" se lirait sinon comme un sous-dossier de out\.
        $chemin = [System.IO.Path]::GetFullPath($Travail).TrimEnd($barres)
    } catch {
        return @{ Chemin = $Travail; Refus = "ECHEC : le dossier de travail $Travail n'est pas un chemin lisible : rien n'est supprime." }
    }
    $sousOut = $out + '\'
    if (-not $chemin.StartsWith($sousOut, [System.StringComparison]::OrdinalIgnoreCase)) {
        return @{ Chemin = $chemin; Refus = "ECHEC : le dossier de travail doit etre un sous-dossier de $sousOut (il est supprime a chaque passage) : $chemin. Rien n'est supprime." }
    }

    # Chaque dossier du chemin, du dossier de travail jusqu'a out compris. GetAttributes lit l'element lui-meme
    # sans suivre un lien : un lien ou une jonction y porte l'attribut ReparsePoint. Un element absent n'a rien a
    # refuser ; un element illisible est refuse.
    $courant = $chemin
    while ($true) {
        $attributs = $null
        try {
            $attributs = [System.IO.File]::GetAttributes($courant)
        } catch {
            $cause = $_.Exception
            if ($null -ne $cause.InnerException) { $cause = $cause.InnerException }
            if (-not ($cause -is [System.IO.FileNotFoundException] -or $cause -is [System.IO.DirectoryNotFoundException])) {
                return @{ Chemin = $chemin; Refus = "ECHEC : $courant ne peut pas etre lu ($($cause.GetType().Name)) : rien n'est supprime." }
            }
        }
        if ($null -ne $attributs -and ($attributs -band [System.IO.FileAttributes]::ReparsePoint) -ne 0) {
            if ($courant -eq $chemin) {
                return @{ Chemin = $chemin; Refus = "ECHEC : le dossier de travail $chemin est un lien ou une jonction : rien n'est supprime." }
            }
            return @{ Chemin = $chemin; Refus = "ECHEC : le dossier de travail $chemin passe par un lien ou une jonction ($courant) : rien n'est supprime." }
        }
        if ($courant.Length -le $out.Length) { break }
        $courant = [System.IO.Path]::GetDirectoryName($courant)
    }

    if (-not (Test-Path -LiteralPath $chemin)) {
        return @{ Chemin = $chemin; Refus = $null }
    }
    if ((([System.IO.File]::GetAttributes($chemin)) -band [System.IO.FileAttributes]::Directory) -eq 0) {
        return @{ Chemin = $chemin; Refus = "ECHEC : le dossier de travail $chemin est un fichier, pas un dossier $deQui : rien n'est supprime." }
    }
    $contenu = @(Get-ChildItem -LiteralPath $chemin -Force)
    $temoin = Join-Path $chemin $NomTemoin
    $marque = $false
    if ((Test-Path -LiteralPath $temoin -PathType Leaf) -and (Get-Item -LiteralPath $temoin -Force).Length -le 1024) {
        $marque = ([System.IO.File]::ReadAllText($temoin).Trim() -ceq $LigneTemoin)
    }
    if ($contenu.Count -ne 0 -and -not $marque) {
        return @{ Chemin = $chemin; Refus = "ECHEC : le dossier de travail $chemin n'est pas un dossier $deQui (ni vide, ni marque de son temoin $NomTemoin) : rien n'est supprime. Le vider soi-meme, ou choisir un autre -Travail." }
    }
    return @{ Chemin = $chemin; Refus = $null }
}
