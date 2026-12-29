# Les mesures et la charge du serveur, sur la base jetable demarree (-Charge, -Serveurs).
# Ce ne sont pas des essais : passe.ps1 ne les joue pas, et rien ici ne juge une duree. Script en ASCII pur.
#
# Usage (le compilateur construit par construire.ps1 ; la base jetable demarree par son demarrer.ps1) :
# powershell -NoProfile -File hote\base\mesures.ps1 [-Travail <dossier neuf ou vide>] [-Port 54329] [-Tas 256m] [-Charge | -Serveurs]
#
# -Charge : au lieu des mesures, le protocole de charge (hote\base\Charge.java ; docs\complexite.md) :
# un million de notes et 1,3 million de partages, des seuils nommes, un seuil depasse rend 1.
#
# -Serveurs : la charge a plusieurs serveurs (hote\base\ChargeServeurs.java ; meme document) : trois processus sur la meme base,
# le module d'Unisson, les places de la base epuisees, un serveur tue. Il faut 1,5 Go de memoire libre environ.
#
# -Travail : un dossier absent ou vide, que le script cree et laisse ; par defaut un dossier neuf sous out\mesures.
# Code de retour : 0 si tout est mesure, 1 sinon.
param([string]$Travail = '', [int]$Port = 54329, [string]$Tas = '256m', [switch]$Charge, [switch]$Serveurs)
$ErrorActionPreference = 'Stop'
$ici = Split-Path -Parent $MyInvocation.MyCommand.Path
$racine = (Resolve-Path -LiteralPath (Join-Path $ici '..\..')).Path
$outils = Join-Path (Split-Path -Parent $racine) 'outils'
if ($Travail -eq '') { $Travail = Join-Path $racine ('out\mesures\' + (Get-Date -Format 'yyyyMMdd-HHmmss')) }
if ((Test-Path -LiteralPath $Travail) -and @(Get-ChildItem -LiteralPath $Travail -Force).Count -ne 0) {
    Write-Host "ECHEC : $Travail n'est pas vide. Rien n'est joue."
    exit 1
}
New-Item -ItemType Directory -Force -Path $Travail | Out-Null
. (Join-Path $racine 'java-du-projet.ps1')
Set-JavaDuProjet -Racine $racine
$moteur = (Join-Path $outils 'endive-1.3.1\runtime-1.3.1.jar') + ';' + (Join-Path $outils 'endive-1.3.1\wasm-1.3.1.jar')
$pilote = Join-Path $outils 'pgjdbc-42.7.15\postgresql-42.7.15.jar'
$psql = Join-Path $outils 'postgresql-18.7\pgsql\bin\psql.exe'
. (Join-Path $racine 'base-jetable\acces.ps1')
$refus = Set-AccesALaBase (Split-Path -Parent $psql)
if ($refus -ne '') {
    Write-Host "ECHEC : $refus Rien n'est joue."
    exit 1
}

function Invoke-Ou-Arret([string]$quoi, [scriptblock]$commande) {
    $ErrorActionPreference = 'Continue'
    $global:LASTEXITCODE = $null
    $sortie = @(& $commande 2>&1 | ForEach-Object { "$_" })
    if ($LASTEXITCODE -isnot [int] -or $LASTEXITCODE -ne 0) {
        Write-Host "ECHEC : $quoi"
        $sortie | Select-Object -Last 20 | ForEach-Object { Write-Host "  $_" }
        throw $quoi
    }
    return $sortie
}
function Write-Texte([string]$nom, [string]$texte) {
    $f = Join-Path $Travail $nom
    [System.IO.File]::WriteAllText($f, $texte.Replace("`r`n", "`n"), (New-Object System.Text.UTF8Encoding($false)))
    return $f
}
function Invoke-Sql([string]$base, [string]$fichier) {
    Invoke-Ou-Arret "psql $fichier" { & $psql -h 127.0.0.1 -p $Port -U postgres -d $base -X -q -v ON_ERROR_STOP=1 -f $fichier } | Out-Null
}
$menage = @'
DROP DATABASE IF EXISTS dv_mesures WITH (FORCE);
DROP DATABASE IF EXISTS dv_mesures_vide WITH (FORCE);
DROP ROLE IF EXISTS dv_mes_tenue;
DROP ROLE IF EXISTS dv_mes_web;
DROP ROLE IF EXISTS dv_mes_cle;
DROP ROLE IF EXISTS dv_mes_app;
DROP ROLE IF EXISTS dv_mes_app_badge;
DROP ROLE IF EXISTS dv_mes_app_etat;
'@
$fichierMenage = Write-Texte 'menage.sql' $menage
$code = 1
try {
    $source = Join-Path $racine 'exemples\base\notes-badge.lg'
    $texte = [System.IO.File]::ReadAllText($source).Replace("`r`n", "`n")
    # Les memes tables, une seule route, qui calcule (comme base.ps1, SV16).
    $calcule = Write-Texte 'calcule.lg' ($texte.Substring(0, $texte.IndexOf("`nroute ")) + "`nroute GET /double (n: Int<0..10>) -> Int<0..20> {`n  return n + n`n}`n")
    if ($Serveurs) { $source = Join-Path $racine 'exemples\unisson\critiques.lg' }
    foreach ($m in @(@($source, 'pages'), @($calcule, 'calcule'))) {
        Invoke-Ou-Arret ('compilation de ' + $m[0]) { & java -cp (Join-Path $racine 'out') langage.Main compiler $m[0] --role dv_mes_app --sortie (Join-Path $Travail $m[1]) --http } | Out-Null
    }
    $classes = Join-Path $Travail 'classes'
    New-Item -ItemType Directory -Path $classes | Out-Null
    $hote = Split-Path -Parent $ici
    $sources = @('Hote', 'Base', 'Sessions', 'Etat', 'Empreintes', 'Attentes', 'Serveur', 'Vitrine', 'Catalogue', 'Inscriptions') | ForEach-Object { Join-Path $hote "$_.java" }
    Invoke-Ou-Arret 'compilation des mesures' { & javac --release 17 -encoding UTF-8 -Xlint:all -Werror -cp $moteur -d $classes @sources (Join-Path $ici 'Mesures.java') (Join-Path $ici 'Charge.java') (Join-Path $ici 'ChargeServeurs.java') (Join-Path $ici 'Jetable.java') } | Out-Null
    Invoke-Sql 'postgres' (Write-Texte 'debut.sql' ($menage + "`nCREATE DATABASE dv_mesures;`nCREATE DATABASE dv_mesures_vide;`n"))
    Invoke-Sql 'dv_mesures' (Join-Path $Travail 'pages\schema.sql')
    # Les trois roles prennent le mot de passe du superutilisateur, par son verificateur SCRAM (Jetable.ARMER, en Java).
    $armer = (@('dv_mes_web', 'dv_mes_cle', 'dv_mes_tenue') | ForEach-Object { "SELECT pg_catalog.format('ALTER ROLE $_ PASSWORD %L', rolpassword) FROM pg_catalog.pg_authid WHERE rolname = 'postgres'`n\gexec`n" }) -join ''
    Invoke-Sql 'dv_mesures' (Write-Texte 'roles.sql' ("CREATE ROLE dv_mes_web LOGIN;`nGRANT dv_mes_app TO dv_mes_web;`nCREATE ROLE dv_mes_cle LOGIN;`nGRANT dv_mes_app_badge TO dv_mes_cle;`nCREATE ROLE dv_mes_tenue LOGIN;`nGRANT dv_mes_app_etat TO dv_mes_tenue;`n" + $armer))
    $programme = if ($Serveurs) { 'ChargeServeurs' } elseif ($Charge) { 'Charge' } else { 'Mesures' }
    $arguments = if ($Serveurs) { @('dv_mesures', 'dv_mesures_vide', $Travail) } else { @((Join-Path $Travail 'calcule'), 'dv_mesures') }
    Invoke-Ou-Arret 'les mesures' { & java "-Xmx$Tas" -cp ($classes + ';' + $moteur + ';' + $pilote) $programme "$Port" (Join-Path $Travail 'pages') @arguments } | ForEach-Object { Write-Host $_ }
    $code = 0
} catch {
    Write-Host ('ECHEC : ' + $_.Exception.Message)
} finally {
    try { Invoke-Sql 'postgres' $fichierMenage } catch { Write-Host 'ECHEC : le menage de dv_mesures.'; $code = 1 }
}
exit $code
