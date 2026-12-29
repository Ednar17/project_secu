# Joue les essais du serveur HTTP, sans base.
# Script en ASCII pur. Aucun changement de dossier courant : tous les chemins sont absolus.
#
# Usage :
# powershell -NoProfile -File http.ps1 [-Racine <projet>] [-Moteur <dossier des jar d'Endive>] [-Travail <dossier>]
#
# Prerequis : le compilateur construit dans <projet>\out (construire.ps1). Les deux jar d'Endive 1.3.1 se trouvent
# comme pour le banc et l'hote : -Moteur, sinon la variable d'environnement LANGAGE_ENDIVE, sinon outils\endive-1.3.1
# a cote du dossier du projet ; tailles et SHA-256 verifies avant tout. Rien n'est telecharge. Aucune base n'est
# ouverte. Aucun reglage du systeme, du pare-feu ou du reseau n'est touche.
#
# Ecoute : les serveurs des essais n'ecoutent que sur 127.0.0.1, sur un port que le systeme choisit (port 0), et
# sont fermes avant la fin ; l'essai HT10 tente le meme port sur [::1], sur 127.0.0.2 et sur chaque adresse des
# interfaces de la machine, et attend un refus partout.
#
# Les refus de la ligne de commande (HT18 a HT18e) sont joues dans le processus des essais. Aucune base n'est ouverte.
#
# Code de retour : 0 si aucun essai n'a ECHOUE, 1 si l'un d'eux a ECHOUE, 2 si les essais ne peuvent pas tourner
# (dossier de travail refuse, compilateur absent, compilation refusee, jar different de celui attendu), 3 si le
# moteur est absent (rien n'est joue, rien n'est supprime).
#
# -Travail : un sous-dossier de out\, supprime et recree a chaque passage, par la garde commune garde-travail.ps1
# (temoin http-travail.temoin), comme le banc, les essais de l'hote et ceux de la base.
param(
    [string]$Racine = '',
    [string]$Moteur = '',
    [string]$Travail = ''
)
$ErrorActionPreference = 'Stop'

$ici = Split-Path -Parent $MyInvocation.MyCommand.Path
if ($Racine -eq '') {
    # hote\http -> la racine du projet, deux niveaux plus haut
    $Racine = (Resolve-Path -LiteralPath (Join-Path $ici '..\..')).Path
}
if ($Travail -eq '') { $Travail = Join-Path $Racine 'out\http' }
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
$nomTemoin = 'http-travail.temoin'
$ligneTemoin = 'Dossier de travail de hote\http\http.ps1 : supprime et recree a chaque passage des essais HTTP.'
$garde = Join-Path $ici '..\..\garde-travail.ps1'
if (-not (Test-Path -LiteralPath $garde -PathType Leaf)) {
    Write-Host "ECHEC : la garde du dossier de travail est absente ($garde). Rien n'est supprime."
    exit 2
}
. $garde
$verdict = Test-DossierDeTravail -Racine $Racine -Travail $Travail -NomTemoin $nomTemoin -LigneTemoin $ligneTemoin -Qui 'essai HTTP'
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

# ------------------------------------------------------------------ les modules

# Le Java du projet (java-du-projet.ps1, a la racine) : appele ici, juste avant le premier java, apres les controles.
. (Join-Path $ici '..\..\java-du-projet.ps1')
Set-JavaDuProjet -Racine $Racine
$modules = @(
    @{ Source = (Join-Path $ici 'service.lg'); Sortie = (Join-Path $Travail 'service'); Http = $true },
    @{ Source = (Join-Path $Racine 'exemples\wasm\echo.lg'); Sortie = (Join-Path $Travail 'echo'); Http = $true },
    @{ Source = (Join-Path $Racine 'exemples\wasm\oui.lg'); Sortie = (Join-Path $Travail 'oui'); Http = $true },
    @{ Source = (Join-Path $Racine 'exemples\wasm\suivant.lg'); Sortie = (Join-Path $Travail 'suivant-sans-http'); Http = $false },
    @{ Source = (Join-Path $ici 'ecrit.lg'); Sortie = (Join-Path $Travail 'ecrit'); Http = $true },
    @{ Source = (Join-Path $ici 'pages.lg'); Sortie = (Join-Path $Travail 'pages'); Http = $true },
    @{ Source = (Join-Path $ici 'pages-comptes.lg'); Sortie = (Join-Path $Travail 'pages-comptes'); Http = $true },
    @{ Source = (Join-Path $Racine 'exemples\base\notes-badge.lg'); Sortie = (Join-Path $Travail 'notes-badge'); Http = $true },
    @{ Source = (Join-Path $Racine 'exemples\unisson\critiques.lg'); Sortie = (Join-Path $Travail 'unisson'); Http = $true }
)
foreach ($m in $modules) {
    $a = @('-cp', (Join-Path $Racine 'out'), 'langage.Main', 'compiler', $m.Source, '--sortie', $m.Sortie)
    if ($m.Http) { $a += '--http' }
    $r = Start-Programme 'java' $a
    if ($r.Code -ne 0) {
        Write-Host "ECHEC : compilation refusee pour $($m.Source) (code $($r.Code)). Rien n'est joue."
        Write-Host $r.Erreurs
        exit 2
    }
    $option = 'sans --http'; if ($m.Http) { $option = 'avec --http' }
    Write-Host "Module : $($m.Source) compile $option dans $($m.Sortie)"
}

# ------------------------------------------------------------------ le serveur et ses essais

$javac = Start-Programme 'javac' @('--release', '17', '-encoding', 'UTF-8', '-Xlint:all', '-Werror', '-cp', $classpathMoteur, '-d', $classes,
    (Join-Path $hoteDir 'Hote.java'), (Join-Path $hoteDir 'Base.java'), (Join-Path $hoteDir 'Sessions.java'), (Join-Path $hoteDir 'Etat.java'),
    (Join-Path $hoteDir 'Empreintes.java'), (Join-Path $hoteDir 'Attentes.java'), (Join-Path $hoteDir 'Serveur.java'), (Join-Path $hoteDir 'Vitrine.java'), (Join-Path $hoteDir 'Catalogue.java'), (Join-Path $hoteDir 'Inscriptions.java'), (Join-Path $hoteDir 'EssaisVerrous.java'), (Join-Path $ici 'EssaisHttp.java'),
    (Join-Path $ici 'EssaisServeur.java'), (Join-Path $ici 'EssaisPages.java'), (Join-Path $ici 'EssaisPanne.java'), (Join-Path $ici 'EssaisUnisson.java'))
if ($javac.Code -ne 0) {
    Write-Host 'ECHEC : Hote.java, Base.java, Serveur.java, EssaisVerrous.java, EssaisHttp.java, EssaisServeur.java, EssaisPages.java, EssaisPanne.java ou EssaisUnisson.java ne compile pas.'
    Write-Host $javac.Erreurs
    exit 2
}
Write-Host ''
# Le serveur ne depend que des deux jar d'Endive : ni le dossier out du compilateur, ni le pilote PostgreSQL.
$classpath = $classes + ';' + $classpathMoteur
$essais = Start-Programme 'java' @('-Xmx256m', '-cp', $classpath, 'EssaisHttp',
    $modules[0].Sortie, $modules[1].Sortie, $modules[2].Sortie, $modules[3].Sortie, $classpath, $modules[4].Sortie,
    (Join-Path $hoteDir 'Serveur.java'), $modules[5].Sortie, $modules[6].Sortie, $modules[8].Sortie)
Write-Host $essais.Sortie.TrimEnd()
if ($essais.Erreurs.Trim() -ne '') { Write-Host $essais.Erreurs.TrimEnd() }
Write-Host ''
# la base lente, coupee ou absente, et la foule, dans une JVM a elle (un pilote d'essai, aucune base).
$panne = Start-Programme 'java' @('-Xmx256m', '-cp', $classpath, 'EssaisPanne', $modules[7].Sortie, $modules[8].Sortie)
Write-Host $panne.Sortie.TrimEnd()
if ($panne.Erreurs.Trim() -ne '') { Write-Host $panne.Erreurs.TrimEnd() }
Write-Host ''
if ($essais.Code -ne 0 -or $panne.Code -ne 0) {
    Write-Host 'HTTP : au moins un essai ECHOUE (ou les essais n''ont pas pu finir).'
    exit 1
}
Write-Host 'HTTP : aucun essai HTTP ECHOUE, et chaque serveur lance par les essais est ferme.'
exit 0
