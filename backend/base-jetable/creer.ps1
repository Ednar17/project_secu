# Cree la base jetable des essais, une seule fois, et pose a cote d'elle les scripts qui la demarrent et l'arretent, la ou
# passe.ps1 et hote\base\base.ps1 les cherchent. Script en ASCII pur. Il ne telecharge rien et ne cree aucun service Windows.
#
# Usage : powershell -NoProfile -File creer.ps1 [-Base <dossier>] [-Port 54329]
#   -Base : le dossier qui contient deja pgsql\ (l'archive de PostgreSQL 18.7 decompressee) ; par defaut
#           outils\postgresql-18.7 a cote du dossier du projet.
# Code de retour : 0 si la base est creee ; 1 si initdb echoue ; 2 si le script ne peut pas tourner (PostgreSQL absent, ou
# <Base>\donnees ou <Base>\mot-de-passe.pgpass existe deja : rien n'est touche).
#
# Cette base est JETABLE : elle n'ecoute que sur 127.0.0.1, et fsync est coupe (une coupure de courant peut la perdre). Jamais
# de vraies donnees dedans. Personne n'y entre sans mot de passe (SCRAM) : celui du superutilisateur est tire au hasard ici et
# ecrit dans <Base>\mot-de-passe.pgpass, que seul le compte qui lance ce script peut lire. Il n'est ni affiche ni journalise ;
# les scripts du projet le trouvent la (acces.ps1).
#
# Une base creee sans mot de passe n'a pas ce fichier : l'arreter, renommer son dossier donnees, relancer ce script.
param([string]$Base = '', [int]$Port = 54329)
$ErrorActionPreference = 'Stop'
$ici = Split-Path -Parent $MyInvocation.MyCommand.Path
if ($Base -eq '') {
    $projet = (Resolve-Path -LiteralPath (Join-Path $ici '..')).Path
    $Base = Join-Path (Split-Path -Parent $projet) 'outils\postgresql-18.7'
}
$initdb = Join-Path $Base 'pgsql\bin\initdb.exe'
$donnees = Join-Path $Base 'donnees'
if (-not (Test-Path -LiteralPath $initdb -PathType Leaf)) {
    Write-Host "ECHEC : $initdb est introuvable : decompresser d'abord l'archive de PostgreSQL 18.7 dans $Base."
    exit 2
}
if (Test-Path -LiteralPath $donnees) {
    Write-Host "ECHEC : $donnees existe deja : rien n'est touche."
    exit 2
}
$secret = Join-Path $Base 'mot-de-passe.pgpass'
if (Test-Path -LiteralPath $secret) {
    Write-Host "ECHEC : $secret existe deja, sans base a cote : le renommer ou le retirer d'abord. Rien n'est touche."
    exit 2
}
function New-FichierPrive([string]$chemin, [string]$texte) {
    # Un fichier neuf, dont la liste d'acces ne vient pas du dossier et n'admet que ce compte, des sa creation.
    $droits = New-Object System.Security.AccessControl.FileSecurity
    $droits.SetAccessRuleProtection($true, $false)
    $droits.AddAccessRule((New-Object System.Security.AccessControl.FileSystemAccessRule ([System.Security.Principal.WindowsIdentity]::GetCurrent().User, 'FullControl', 'Allow')))
    $flux = New-Object System.IO.FileStream ($chemin, [System.IO.FileMode]::CreateNew, [System.Security.AccessControl.FileSystemRights]::Write, [System.IO.FileShare]::None, 4096, [System.IO.FileOptions]::None, $droits)
    try {
        $octets = [System.Text.Encoding]::ASCII.GetBytes($texte)
        $flux.Write($octets, 0, $octets.Length)
    } finally {
        $flux.Dispose()
    }
}
$octets = New-Object byte[] 32
$tirage = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$tirage.GetBytes($octets)
$tirage.Dispose()
$motDePasse = [System.BitConverter]::ToString($octets).Replace('-', '').ToLowerInvariant()
$pourInitdb = Join-Path $Base ('initdb-' + [guid]::NewGuid().ToString('N') + '.tmp')
$code = 1
# Les messages en C : base.ps1 relit le journal de la base (hote\base\controle-53300.ps1).
try {
    New-FichierPrive $secret ("127.0.0.1:${Port}:*:*:$motDePasse`n")
    New-FichierPrive $pourInitdb ($motDePasse + "`n")
    & $initdb -D $donnees -U postgres -A scram-sha-256 "--pwfile=$pourInitdb" -E UTF8 --locale=C
    $code = $LASTEXITCODE
} finally {
    if (Test-Path -LiteralPath $pourInitdb) { Remove-Item -LiteralPath $pourInitdb -Force }
    # initdb retire son dossier quand il echoue : le mot de passe d'une base qui n'existe pas s'en va avec.
    if ($code -ne 0 -and (Test-Path -LiteralPath $secret)) { Remove-Item -LiteralPath $secret -Force }
}
if ($code -ne 0) {
    Write-Host 'ECHEC de initdb.'
    exit 1
}
$reglages = @('', '# La base jetable du projet (base-jetable\creer.ps1).', "listen_addresses = '127.0.0.1'", "port = $Port",
    'max_connections = 50', 'shared_buffers = 64MB', 'fsync = off')
[System.IO.File]::AppendAllText((Join-Path $donnees 'postgresql.conf'), (($reglages -join "`n") + "`n"))
foreach ($f in @('demarrer.ps1', 'arreter.ps1')) {
    $cible = Join-Path $Base $f
    if (Test-Path -LiteralPath $cible) { Write-Host "$cible existe deja : garde." } else { Copy-Item -LiteralPath (Join-Path $ici $f) -Destination $cible }
}
Write-Host "Base creee dans $donnees. La demarrer : powershell -NoProfile -File `"$(Join-Path $Base 'demarrer.ps1')`""
exit 0
