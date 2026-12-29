# Joue l'accord du compilateur et de l'hote : des programmes tires au hasard, compiles puis charges par l'hote.
# Aucune base, aucun reseau. Script en ASCII pur. Aucun changement de dossier courant : tous les chemins sont absolus.
#
# Usage :
# powershell -NoProfile -File accord.ps1 [-Racine <projet>] [-Moteur <dossier des jar d'Endive>] [-Travail <dossier>]
# [-Graine <nombre> -Programmes <nombre>]
# -Graine et -Programmes : une autre campagne, a la main (tester.ps1 ne les donne pas : sa passe est toujours la meme).
#
# Prerequis : le compilateur construit dans <projet>\out (construire.ps1). Les deux jar d'Endive 1.3.1 se trouvent
# comme pour le banc et l'hote : -Moteur, sinon la variable d'environnement LANGAGE_ENDIVE, sinon outils\endive-1.3.1
# a cote du dossier du projet ; tailles et SHA-256 verifies avant tout. Rien n'est telecharge.
#
# Processus lances : un javac (Hote.java, Base.java, Sessions.java, Etat.java, Empreintes.java, EssaisAccord.java), un java (les
# essais, sous -Xmx256m, comme ceux de l'hote). C'est la seule suite dont le classpath porte a la fois le compilateur
# (out\) et l'hote : l'hote lui-meme n'en depend pas (hote.ps1 le compile et le joue sans).
#
# Code de retour : 0 si aucun essai n'a ECHOUE, 1 si l'un d'eux a ECHOUE (le source de chaque programme en cause est dans
# le dossier de travail, ecart-<numero>.lg), 2 si les essais ne peuvent pas tourner, 3 si le moteur est absent.
#
# -Travail : un sous-dossier de out\, supprime et recree a chaque passage, par la garde commune garde-travail.ps1.
param(
    [string]$Racine = '',
    [string]$Moteur = '',
    [string]$Travail = '',
    [long]$Graine = 0,
    [int]$Programmes = 0
)
$ErrorActionPreference = 'Stop'

$ici = Split-Path -Parent $MyInvocation.MyCommand.Path
if ($Racine -eq '') {
    # hote\accord -> la racine du projet, deux niveaux plus haut
    $Racine = (Resolve-Path -LiteralPath (Join-Path $ici '..\..')).Path
}
if ($Travail -eq '') { $Travail = Join-Path $Racine 'out\accord' }
$origineDuMoteur = 'donne par -Moteur'
if ($Moteur -eq '') {
    if ($env:LANGAGE_ENDIVE) {
        $Moteur = $env:LANGAGE_ENDIVE
        $origineDuMoteur = 'donne par la variable d''environnement LANGAGE_ENDIVE'
    } else {
        $Moteur = Join-Path (Split-Path -Parent $Racine) 'outils\endive-1.3.1'
        $origineDuMoteur = 'par defaut : outils\endive-1.3.1 a cote du dossier du projet'
    }
}
$hoteDir = Split-Path -Parent $ici

$jars = @(
    @{ Nom = 'runtime-1.3.1.jar'; Taille = 196391; Sha256 = 'd9889352be59100bcdd6ecc698ee7dc0ab3a5722f370b64905f320958796741c' },
    @{ Nom = 'wasm-1.3.1.jar'; Taille = 215105; Sha256 = 'eed805eb469f3cc52d02228908a4fcccb95a6518c0bd3ad202fd0d3077a37737' }
)

function Start-Programme([string]$exe, [string[]]$arguments) {
    # Lance un programme, attend sa fin, rend son code et ses deux sorties (lues en parallele).
    $info = New-Object System.Diagnostics.ProcessStartInfo
    $info.FileName = $exe
    $info.Arguments = (($arguments | ForEach-Object {
        if ($_ -match '[\s"]') { '"' + ($_ -replace '"', '\"') + '"' } else { $_ }
    }) -join ' ')
    $info.UseShellExecute = $false
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $info.StandardOutputEncoding = [System.Text.Encoding]::UTF8
    $info.StandardErrorEncoding = [System.Text.Encoding]::UTF8
    $p = [System.Diagnostics.Process]::Start($info)
    $o = $p.StandardOutput.ReadToEndAsync()
    $e = $p.StandardError.ReadToEndAsync()
    $p.WaitForExit()
    return @{ Code = $p.ExitCode; Sortie = $o.Result; Erreurs = $e.Result }
}

# ------------------------------------------------------------------ prerequis

# La garde commune : controle avant celui du moteur, suppression apres ; aucune suppression sans moteur.
$nomTemoin = 'accord-travail.temoin'
$ligneTemoin = 'Dossier de travail de hote\accord\accord.ps1 : supprime et recree a chaque passage des essais de l''accord.'
$garde = Join-Path $ici '..\..\garde-travail.ps1'
if (-not (Test-Path -LiteralPath $garde -PathType Leaf)) {
    Write-Host "ECHEC : la garde du dossier de travail est absente ($garde). Rien n'est supprime."
    exit 2
}
. $garde
$verdict = Test-DossierDeTravail -Racine $Racine -Travail $Travail -NomTemoin $nomTemoin -LigneTemoin $ligneTemoin -Qui 'essai de l''accord'
if ($null -ne $verdict.Refus) {
    Write-Host $verdict.Refus
    exit 2
}
$Travail = $verdict.Chemin

$chemins = @()
foreach ($j in $jars) {
    $chemin = Join-Path $Moteur $j.Nom
    if (-not (Test-Path -LiteralPath $chemin -PathType Leaf)) {
        Write-Host "SAUTE : moteur absent ($chemin ; dossier $origineDuMoteur). Aucun essai joue. Donner le dossier des deux jar d'Endive 1.3.1 par -Moteur, ou par la variable d'environnement LANGAGE_ENDIVE (voir README.md)."
        exit 3
    }
    $taille = (Get-Item -LiteralPath $chemin).Length
    $empreinte = (Get-FileHash -LiteralPath $chemin -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($taille -ne $j.Taille -or $empreinte -ne $j.Sha256) {
        Write-Host "ECHEC : $chemin n'est pas le jar attendu (taille $taille, SHA-256 $empreinte). Rien n'est joue."
        exit 2
    }
    Write-Host ('Moteur : {0}, {1} octets, SHA-256 {2} : conforme' -f $j.Nom, $taille, $empreinte)
    $chemins += $chemin
}
$classpathMoteur = $chemins -join ';'

if (-not (Test-Path -LiteralPath (Join-Path $Racine 'out\langage\Main.class'))) {
    Write-Host "ECHEC : compilateur absent de $Racine\out. Lancer d'abord construire.ps1. Rien n'est joue."
    exit 2
}

# Le dossier de travail, controle plus haut : supprime, puis recree avec son temoin.
if (Test-Path -LiteralPath $Travail) { Remove-Item -LiteralPath $Travail -Recurse -Force }
New-Item -ItemType Directory -Path $Travail | Out-Null
[System.IO.File]::WriteAllText((Join-Path $Travail $nomTemoin), $ligneTemoin + "`r`n")
$classes = Join-Path $Travail 'classes'
New-Item -ItemType Directory -Path $classes | Out-Null

# ------------------------------------------------------------------ les essais

# Le Java du projet (java-du-projet.ps1, a la racine) : appele ici, juste avant le premier javac, apres les controles.
. (Join-Path $ici '..\..\java-du-projet.ps1')
Set-JavaDuProjet -Racine $Racine
$classpath = (Join-Path $Racine 'out') + ';' + $classpathMoteur
$javac = Start-Programme 'javac' @('--release', '17', '-encoding', 'UTF-8', '-Xlint:all', '-Werror', '-cp', $classpath, '-d', $classes,
    (Join-Path $hoteDir 'Hote.java'), (Join-Path $hoteDir 'Base.java'), (Join-Path $hoteDir 'Sessions.java'), (Join-Path $hoteDir 'Etat.java'),
    (Join-Path $hoteDir 'Empreintes.java'), (Join-Path $hoteDir 'Attentes.java'), (Join-Path $ici 'EssaisAccord.java'))
if ($javac.Code -ne 0) {
    Write-Host 'ECHEC : Hote.java, Base.java, Sessions.java, Etat.java, Empreintes.java ou EssaisAccord.java ne compile pas.'
    Write-Host $javac.Erreurs
    exit 2
}
$cas = Join-Path $Travail 'cas'
New-Item -ItemType Directory -Path $cas | Out-Null
$arguments = @('-Xmx256m', '-cp', ($classes + ';' + $classpath), 'EssaisAccord', $cas)
if ($Graine -ne 0 -or $Programmes -ne 0) {
    if ($Programmes -lt 1) { Write-Host 'ECHEC : -Programmes, un nombre d''au moins 1, va avec -Graine.'; exit 2 }
    $arguments += @("$Graine", "$Programmes")
}
$essais = Start-Programme 'java' $arguments
Write-Host $essais.Sortie.TrimEnd()
if ($essais.Erreurs.Trim() -ne '') { Write-Host $essais.Erreurs.TrimEnd() }
if ($essais.Code -eq 0) { exit 0 }
if ($essais.Code -eq 1) {
    Write-Host "Accord : au moins un essai ECHOUE ; les sources en cause : $cas\ecart-*.lg."
    exit 1
}
Write-Host 'ECHEC : les essais de l''accord n''ont pas pu tourner.'
exit 2
