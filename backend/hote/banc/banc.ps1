# Joue le banc d'essai WebAssembly : les modules des exemples, dans le moteur Endive.
# Le banc est hors du compilateur : rien ici n'entre dans la chaine de compilation. Script en ASCII pur. Aucun
# changement de dossier courant : tous les chemins sont absolus.
#
# Usage :
# powershell -NoProfile -File banc.ps1 [-Racine <projet>] [-Moteur <dossier des jar d'Endive>] [-Travail <dossier>]
#
# Prerequis : le compilateur construit dans <projet>\out (construire.ps1) ; les deux jar d'Endive 1.3.1, hors du depot.
# Le dossier des jar : -Moteur s'il est donne, sinon la variable d'environnement LANGAGE_ENDIVE, sinon
# outils\endive-1.3.1 a cote du dossier du projet. Rien n'est telecharge, rien n'ecoute sur le reseau.
#
# Code de retour : 0 si tous les cas sont REUSSIS, 1 si l'un d'eux a ECHOUE,
# 2 si le banc ne peut pas tourner (compilateur absent, dossier de travail refuse, compilation refusee, jar
# different de celui attendu), 3 si le moteur est absent (rien n'est joue, rien n'est supprime).
#
# -Travail : un sous-dossier de out\, supprime et recree a chaque passage. Le banc ne supprime qu'un dossier absent,
# vide, ou marque de son temoin (banc-travail.temoin, ecrit a la creation), et dont aucun dossier du chemin, jusqu'a out
# compris, n'est un lien ou une jonction ; sinon, refus (code 2). La garde est commune au banc et au rejeu de la base :
# garde-travail.ps1, a la racine du projet.
param(
    [string]$Racine = '',
    [string]$Moteur = '',
    [string]$Travail = ''
)
$ErrorActionPreference = 'Stop'

$ici = Split-Path -Parent $MyInvocation.MyCommand.Path
if ($Racine -eq '') {
    # hote\banc -> la racine du projet, deux niveaux plus haut
    $Racine = (Resolve-Path -LiteralPath (Join-Path $ici '..\..')).Path
}
if ($Travail -eq '') { $Travail = Join-Path $Racine 'out\banc' }
# Le moteur : plus de chemin propre a une machine ecrit ici. D'ou il vient est dit s'il manque.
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
$sources = @('suivant', 'plus-un', 'borne-64', 'sortie-bornee', 'somme', 'difference', 'comparaisons', 'oui', 'echo', 'textes')

# ------------------------------------------------------------------ outils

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

function Write-Ligne([string]$etat, [string]$id, [string]$groupe, [string]$texte) {
    Write-Host ('{0,-7} {1,-5} [{2}] {3}' -f $etat, $id, $groupe, $texte)
}

# ------------------------------------------------------------------ prerequis

if (-not (Test-Path -LiteralPath (Join-Path $Racine 'out\langage\Main.class'))) {
    Write-Host "ECHEC : compilateur absent de $Racine\out. Lancer d'abord construire.ps1."
    exit 2
}

# Le dossier de travail est supprime et recree a chaque passage. Il doit etre un sous-dossier de out\ (ignore par git),
# et le banc ne supprime qu'un dossier qu'il a lui-meme cree : absent, vide, ou marque de son temoin, que le banc y
# ecrit a la creation. Tout autre (fichier, lien, jonction, dossier etranger, chemin qui passe par un lien ou une
# jonction) : refus, rien n'est supprime. La garde est celle de garde-travail.ps1, commune au banc et au rejeu. Controle
# fait avant celui du moteur, la suppression apres : aucune suppression sans moteur.
$nomTemoin = 'banc-travail.temoin'
$ligneTemoin = 'Dossier de travail de hote\banc\banc.ps1 : supprime et recree a chaque passage du banc.'
$garde = Join-Path $ici '..\..\garde-travail.ps1'
if (-not (Test-Path -LiteralPath $garde -PathType Leaf)) {
    Write-Host "ECHEC : la garde du dossier de travail est absente ($garde). Rien n'est supprime."
    exit 2
}
. $garde
$verdict = Test-DossierDeTravail -Racine $Racine -Travail $Travail -NomTemoin $nomTemoin -LigneTemoin $ligneTemoin -Qui 'banc'
if ($null -ne $verdict.Refus) {
    Write-Host $verdict.Refus
    exit 2
}
$travailComplet = $verdict.Chemin

$chemins = @()
foreach ($j in $jars) {
    $chemin = Join-Path $Moteur $j.Nom
    if (-not (Test-Path -LiteralPath $chemin -PathType Leaf)) {
        Write-Host "SAUTE : moteur absent ($chemin ; dossier $origineDuMoteur). Aucun cas joue. Donner le dossier des deux jar d'Endive 1.3.1 par -Moteur, ou par la variable d'environnement LANGAGE_ENDIVE (voir README.md)."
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

# Le dossier de travail, controle plus haut : supprime, puis recree avec son temoin.
if (Test-Path -LiteralPath $travailComplet) { Remove-Item -LiteralPath $travailComplet -Recurse -Force }
$modules = Join-Path $travailComplet 'modules'
$classes = Join-Path $travailComplet 'classes'
New-Item -ItemType Directory -Path $modules | Out-Null
New-Item -ItemType Directory -Path $classes | Out-Null
[System.IO.File]::WriteAllText((Join-Path $travailComplet $nomTemoin), $ligneTemoin + "`r`n")

# ------------------------------------------------------------------ compilation des sources (2.4, point 1)

# Le Java du projet (java-du-projet.ps1, a la racine) : appele ici, juste avant le premier java, apres les controles.
. (Join-Path $ici '..\..\java-du-projet.ps1')
Set-JavaDuProjet -Racine $Racine
$echecs = 0
$k = 0
foreach ($nom in $sources) {
    $k++
    $source = Join-Path $Racine ('exemples\wasm\' + $nom + '.lg')
    $sortie = Join-Path $modules $nom
    $r = Start-Programme 'java' @('-cp', (Join-Path $Racine 'out'), 'langage.Main', 'compiler', $source, '--sortie', $sortie)
    $vus = ''
    if (Test-Path -LiteralPath $sortie) {
        $vus = (@(Get-ChildItem -LiteralPath $sortie | ForEach-Object { $_.Name } | Sort-Object) -join ', ')
    }
    $etat = 'REUSSI'
    if ($r.Code -ne 0 -or $vus -ne 'manifeste.txt, module.wasm, module.wat, rapport-securite.md') { $etat = 'ECHOUE'; $echecs++ }
    Write-Ligne $etat ('C' + $k) $nom ('compile (code ' + $r.Code + ') : ' + $vus + ' ; aucun schema.sql attendu')
    if ($r.Code -ne 0) { Write-Host ('                ' + $r.Erreurs.Trim()) }
}
if ($echecs -gt 0) {
    Write-Host 'ECHEC : une compilation a echoue, le banc ne joue rien.'
    exit 2
}

# ------------------------------------------------------------------ le banc (Endive)

$javac = Start-Programme 'javac' @('--release', '17', '-encoding', 'UTF-8', '-Xlint:all', '-Werror', '-cp', $classpathMoteur, '-d', $classes,
    (Join-Path $ici 'Banc.java'))
if ($javac.Code -ne 0) {
    Write-Host 'ECHEC : Banc.java ne compile pas.'
    Write-Host $javac.Erreurs
    exit 2
}
# Le banc relit aussi les sources : chaque module doit avoir le type que son source declare. Il les relit avec
# l'analyseur syntaxique du compilateur, qui saute les commentaires : Banc.java se compile sans le compilateur, mais le
# dossier out du compilateur est dans le classpath du banc, a la fin.
$banc = Start-Programme 'java' @('-cp', ($classes + ';' + $classpathMoteur + ';' + (Join-Path $Racine 'out')), 'Banc',
    $modules, (Join-Path $Racine 'exemples\wasm'))
Write-Host $banc.Sortie.TrimEnd()
if ($banc.Erreurs.Trim() -ne '') { Write-Host $banc.Erreurs.TrimEnd() }
if ($banc.Code -eq 2) {
    Write-Host 'ECHEC : le banc ne peut pas tourner.'
    exit 2
}

# ------------------------------------------------------------------ temoins independants, facultatifs (2.4, point 4)

$wasmTools = Get-Command 'wasm-tools' -ErrorAction SilentlyContinue
if ($null -eq $wasmTools) {
    Write-Ligne 'NON VERIFIE' 'W1' 'temoin' 'wasm-tools validate : wasm-tools est absent de cette machine (temoin facultatif)'
} else {
    foreach ($nom in $sources) {
        $v = Start-Programme $wasmTools.Source @('validate', (Join-Path $modules ($nom + '\module.wasm')))
        $etat = 'REUSSI'
        if ($v.Code -ne 0) { $etat = 'ECHOUE'; $echecs++ }
        Write-Ligne $etat 'W1' $nom ('wasm-tools validate (code ' + $v.Code + ')')
        if ($v.Code -ne 0) { Write-Host ('                ' + $v.Erreurs.Trim()) }
    }
}
Write-Ligne 'NON VERIFIE' 'W2' 'temoin' 'second moteur : aucun n''est retenu pour l''instant (Endive seul) ; les cas n''ont tourne que sur Endive'

Write-Host ''
if ($banc.Code -ne 0 -or $echecs -gt 0) {
    Write-Host 'Banc : au moins un cas ECHOUE.'
    exit 1
}
Write-Host 'Banc : tous les cas REUSSIS sur Endive 1.3.1.'
exit 0
