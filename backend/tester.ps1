# Lance tous les tests dans UN seul processus Java, puis le banc du controle des connexions (hote\base\essais-53300.ps1),
# qui ne demande ni Java ni base. A lancer apres construire.ps1. Code de retour : 0 si tout passe, 1 sinon.
# -AvecBanc : lance ensuite le banc d'essai WebAssembly (hote\banc\banc.ps1), l'hote (hote\hote.ps1) et l'accord du
# compilateur et de l'hote (hote\accord\accord.ps1). Le moteur Endive 1.3.1 se cherche dans la variable
# d'environnement LANGAGE_ENDIVE, sinon dans outils\endive-1.3.1 a cote du dossier du projet. -AvecHote : pareil.
# Une suite sautee (moteur absent) ne fait pas rendre 1 : son message commence par SAUTE, ou par son nom et SAUTE, et
# passe.ps1, elle, la compte rouge. Script en ASCII pur.
param([switch]$AvecBanc, [switch]$AvecHote)
$ErrorActionPreference = 'Stop'
$avecLeBanc = $AvecBanc -or $AvecHote
$avecLHote = $AvecBanc -or $AvecHote

$racine = Split-Path -Parent $MyInvocation.MyCommand.Path
$out = Join-Path $racine 'out'

if (-not (Test-Path -LiteralPath (Join-Path $out 'langage\tests\LanceurDeTests.class'))) {
    Write-Host 'ECHEC : le dossier "out" est absent ou incomplet. Lance d''abord construire.ps1.'
    exit 1
}
# Le Java du projet (java-du-projet.ps1) : le JDK 25 du projet en tete du PATH de ce processus s'il est la, sinon le
# Java du PATH ; les scripts lances plus bas en heritent.
. (Join-Path $racine 'java-du-projet.ps1')
Set-JavaDuProjet -Racine $racine

& java -cp "$out" langage.tests.LanceurDeTests "$racine"
$testsRouges = $LASTEXITCODE -ne 0
if ($testsRouges) { Write-Host 'ECHEC des tests.' }

# le banc du controle des connexions de base.ps1, sans Java ni base, toujours joue (une seconde environ).
$essais53300 = Join-Path $racine 'hote\base\essais-53300.ps1'
if (-not (Test-Path -LiteralPath $essais53300)) {
    Write-Host "ECHEC : $essais53300 est introuvable."
    exit 1
}
Write-Host ''
Write-Host 'Banc du controle des connexions de base.ps1 (essais-53300.ps1) :'
& powershell -NoProfile -File $essais53300 -Racine $racine
if ($LASTEXITCODE -ne 0) {
    Write-Host 'ECHEC du banc du controle des connexions.'
    exit 1
}
if ($testsRouges) {
    Write-Host 'ECHEC des tests Java (plus haut) : les suites des options ne sont pas jouees.'
    exit 1
}

$bancSaute = $false
if ($avecLeBanc) {
    $banc = Join-Path $racine 'hote\banc\banc.ps1'
    if (-not (Test-Path -LiteralPath $banc)) {
        Write-Host "ECHEC : $banc est introuvable."
        exit 1
    }
    Write-Host ''
    Write-Host 'Banc d''essai WebAssembly (banc.ps1) :'
    & powershell -NoProfile -File $banc -Racine $racine
    $code = $LASTEXITCODE
    if ($code -eq 3) {
        Write-Host 'Banc SAUTE : le moteur Endive 1.3.1 est absent (voir la ligne SAUTE ci-dessus : le donner par -Moteur ou par la variable LANGAGE_ENDIVE). Aucun cas du banc n''a ete joue.'
        $bancSaute = $true
    } elseif ($code -ne 0) {
        Write-Host 'ECHEC du banc d''essai.'
        exit 1
    }
}

if ($avecLHote) {
    if ($bancSaute) {
        Write-Host 'Hote SAUTE : le banc est saute, il n''a pas ecrit le releve que l''hote rejoue. Aucun essai de l''hote n''a ete joue.'
        exit 0
    }
    $hote = Join-Path $racine 'hote\hote.ps1'
    if (-not (Test-Path -LiteralPath $hote)) {
        Write-Host "ECHEC : $hote est introuvable."
        exit 1
    }
    Write-Host ''
    Write-Host 'Essais de l''hote minimal (hote.ps1) :'
    & powershell -NoProfile -File $hote -Racine $racine
    $code = $LASTEXITCODE
    if ($code -eq 3) {
        Write-Host 'Hote SAUTE : le moteur Endive 1.3.1 est absent. Aucun essai de l''hote n''a ete joue. Les autres tests ont reussi.'
    } elseif ($code -ne 0) {
        Write-Host 'ECHEC des essais de l''hote.'
        exit 1
    }

    $accord = Join-Path $racine 'hote\accord\accord.ps1'
    if (-not (Test-Path -LiteralPath $accord)) {
        Write-Host "ECHEC : $accord est introuvable."
        exit 1
    }
    Write-Host ''
    Write-Host 'Accord du compilateur et de l''hote (accord.ps1) :'
    & powershell -NoProfile -File $accord -Racine $racine
    $code = $LASTEXITCODE
    if ($code -eq 3) {
        Write-Host 'Accord SAUTE : le moteur Endive 1.3.1 est absent. Aucun essai de l''accord n''a ete joue.'
    } elseif ($code -ne 0) {
        Write-Host 'ECHEC de l''accord du compilateur et de l''hote.'
        exit 1
    }
}
exit 0
