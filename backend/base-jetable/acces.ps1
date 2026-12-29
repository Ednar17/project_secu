# L'acces a la base jetable, pour chaque script qui s'y connecte (hote\base\base.ps1 et mesures.ps1).
# Charge par un point ; ne lance rien. Script en ASCII pur.
#
# creer.ps1 a tire le mot de passe du superutilisateur et l'a ecrit dans <Base>\mot-de-passe.pgpass, que seul le compte qui l'a
# creee peut lire. Ici, son CHEMIN est donne aux programmes lances ensuite (psql, java) par la variable PGPASSFILE de ce
# processus, jamais le mot de passe : ni argument, ni affichage, ni journal.
function Set-AccesALaBase([string]$Bin) {
    # $Bin : <Base>\pgsql\bin. Rend la raison d'un refus, ou '' ; ne montre rien du contenu du fichier.
    $base = Split-Path -Parent (Split-Path -Parent ([System.IO.Path]::GetFullPath($Bin).TrimEnd('\')))
    $fichier = Join-Path $base 'mot-de-passe.pgpass'
    if (-not (Test-Path -LiteralPath $fichier -PathType Leaf)) {
        return "$fichier est absent : cette base jetable a ete creee sans mot de passe. L'arreter, renommer son dossier donnees, puis lancer base-jetable\creer.ps1."
    }
    $env:PGPASSFILE = $fichier
    # psql refuse alors une base qui ne demande rien, ou qui demande le mot de passe en clair.
    $env:PGREQUIREAUTH = 'scram-sha-256'
    return ''
}

function Get-LecteursDuMotDePasse {
    # Les comptes a qui la liste d'acces du fichier donne un droit (leurs SID), sans doublon.
    $regles = (Get-Acl -LiteralPath $env:PGPASSFILE).GetAccessRules($true, $true, [System.Security.Principal.SecurityIdentifier])
    return @($regles | ForEach-Object { $_.IdentityReference.Value } | Sort-Object -Unique)
}
