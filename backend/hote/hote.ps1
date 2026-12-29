# Joue les essais de l'hote : le releve du banc, puis des modules fautifs qu'il doit refuser.
# L'hote est hors du compilateur : rien ici n'entre dans la chaine de compilation. Script en ASCII pur. Aucun changement
# de dossier courant : tous les chemins sont absolus.
#
# Usage :
# powershell -NoProfile -File hote.ps1 [-Racine <projet>] [-Moteur <dossier des jar d'Endive>] [-Travail <dossier>]
# [-Modules <dossier des modules du banc>]
#
# Prerequis : le banc a tourne juste avant (hote\banc\banc.ps1) : ses modules et son releve des cas
# (releve-des-cas.tsv) sont dans out\banc\modules, ou dans -Modules. construire.ps1 vide out\ : apres lui, relancer
# le banc. Les deux jar d'Endive 1.3.1 se trouvent comme pour le banc : -Moteur, sinon la variable d'environnement
# LANGAGE_ENDIVE, sinon outils\endive-1.3.1 a cote du dossier du projet ; tailles et SHA-256 verifies avant tout.
# Rien n'est telecharge, rien n'ecoute sur le reseau.
#
# Processus lances : un javac (Hote.java, Base.java, EssaisHote.java, EssaisManifeste.java), un java (les essais) ; il
# lance lui-meme, l'une apres l'autre, huit JVM filles au tas borne (essais P : l'etat malade vaut pour tout un
# processus). Le java des essais tourne sous -Xmx256m (troisieme point).
#
# Code de retour : 0 si aucun essai n'a ECHOUE, 1 si l'un d'eux a ECHOUE, 2 si les essais ne peuvent pas tourner
# (dossier de travail refuse, releve du banc absent, compilation refusee, jar different de celui attendu), 3 si le
# moteur est absent (rien n'est joue, rien n'est supprime).
#
# -Travail : un sous-dossier de out\, supprime et recree a chaque passage, par la garde commune garde-travail.ps1
# (temoin hote-travail.temoin), comme le banc et le rejeu de la base.
param(
    [string]$Racine = '',
    [string]$Moteur = '',
    [string]$Travail = '',
    [string]$Modules = ''
)
$ErrorActionPreference = 'Stop'

$ici = Split-Path -Parent $MyInvocation.MyCommand.Path
if ($Racine -eq '') {
    # hote -> la racine du projet, un niveau plus haut
    $Racine = (Resolve-Path -LiteralPath (Join-Path $ici '..')).Path
}
if ($Travail -eq '') { $Travail = Join-Path $Racine 'out\hote' }
if ($Modules -eq '') { $Modules = Join-Path $Racine 'out\banc\modules' }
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
$nomTemoin = 'hote-travail.temoin'
$ligneTemoin = 'Dossier de travail de hote\hote.ps1 : supprime et recree a chaque passage des essais de l''hote.'
$garde = Join-Path $ici '..\garde-travail.ps1'
if (-not (Test-Path -LiteralPath $garde -PathType Leaf)) {
    Write-Host "ECHEC : la garde du dossier de travail est absente ($garde). Rien n'est supprime."
    exit 2
}
. $garde
$verdict = Test-DossierDeTravail -Racine $Racine -Travail $Travail -NomTemoin $nomTemoin -LigneTemoin $ligneTemoin -Qui 'hote'
if ($null -ne $verdict.Refus) {
    Write-Host $verdict.Refus
    exit 2
}
$travailComplet = $verdict.Chemin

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

$releve = Join-Path $Modules 'releve-des-cas.tsv'
if (-not (Test-Path -LiteralPath $releve -PathType Leaf)) {
    Write-Host "ECHEC : releve du banc absent ($releve). Lancer d'abord hote\banc\banc.ps1 (construire.ps1 vide out\). Rien n'est joue."
    exit 2
}

# Le dossier de travail, controle plus haut : supprime, puis recree avec son temoin.
if (Test-Path -LiteralPath $travailComplet) { Remove-Item -LiteralPath $travailComplet -Recurse -Force }
$classes = Join-Path $travailComplet 'classes'
$cas = Join-Path $travailComplet 'cas'
New-Item -ItemType Directory -Path $classes | Out-Null
New-Item -ItemType Directory -Path $cas | Out-Null
[System.IO.File]::WriteAllText((Join-Path $travailComplet $nomTemoin), $ligneTemoin + "`r`n")

# ------------------------------------------------------------------ l'hote et ses essais

# Le Java du projet (java-du-projet.ps1, a la racine) : appele ici, juste avant le premier javac, apres les controles.
. (Join-Path $ici '..\java-du-projet.ps1')
Set-JavaDuProjet -Racine $Racine
$javac = Start-Programme 'javac' @('--release', '17', '-encoding', 'UTF-8', '-Xlint:all', '-Werror', '-cp', $classpathMoteur, '-d', $classes,
    (Join-Path $ici 'Hote.java'), (Join-Path $ici 'Base.java'), (Join-Path $ici 'Sessions.java'), (Join-Path $ici 'Etat.java'), (Join-Path $ici 'Empreintes.java'), (Join-Path $ici 'Attentes.java'),
    (Join-Path $ici 'EssaisHote.java'), (Join-Path $ici 'EssaisManifeste.java'), (Join-Path $ici 'EssaisBadge.java'),
    (Join-Path $ici 'EssaisVerrous.java'))
if ($javac.Code -ne 0) {
    Write-Host 'ECHEC : Hote.java, Base.java, Sessions.java, Etat.java, Empreintes.java, EssaisHote.java, EssaisManifeste.java, EssaisBadge.java ou EssaisVerrous.java ne compile pas.'
    Write-Host $javac.Erreurs
    exit 2
}
$essais = Start-Programme 'java' @('-Xmx256m', '-cp', ($classes + ';' + $classpathMoteur), 'EssaisHote', $Racine, $Modules, $cas)
Write-Host $essais.Sortie.TrimEnd()
if ($essais.Erreurs.Trim() -ne '') { Write-Host $essais.Erreurs.TrimEnd() }
if ($essais.Code -eq 2) {
    Write-Host 'ECHEC : les essais de l''hote ne peuvent pas tourner.'
    exit 2
}
$badge = Start-Programme 'java' @('-Xmx256m', '-cp', ($classes + ';' + $classpathMoteur), 'EssaisBadge', $Racine)
Write-Host ''
Write-Host $badge.Sortie.TrimEnd()
if ($badge.Erreurs.Trim() -ne '') { Write-Host $badge.Erreurs.TrimEnd() }
if ($badge.Code -eq 2) {
    Write-Host 'ECHEC : les essais du badge ne peuvent pas tourner.'
    exit 2
}
Write-Host ''
if ($essais.Code -ne 0 -or $badge.Code -ne 0) {
    Write-Host 'Hote : au moins un essai ECHOUE (hote ou badge).'
    exit 1
}
Write-Host 'Hote : aucun essai ECHOUE sur Endive 1.3.1 (hote et badge).'
exit 0
