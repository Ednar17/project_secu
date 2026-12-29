# Construit le compilateur et ses tests dans le dossier "out".
# Aucune dependance : seulement javac (le code est en Java 17 ; le JDK employe est celui de java-du-projet.ps1, le
# JDK 25 du projet s'il est la, sinon celui du PATH). Script en ASCII pur.
$ErrorActionPreference = 'Stop'

$racine = Split-Path -Parent $MyInvocation.MyCommand.Path
. (Join-Path $racine 'java-du-projet.ps1')
Set-JavaDuProjet -Racine $racine
$out = Join-Path $racine 'out'
$code = Join-Path $racine 'compilateur'

if (Test-Path -LiteralPath $out) {
    Remove-Item -LiteralPath $out -Recurse -Force
}
New-Item -ItemType Directory -Path $out | Out-Null

# La liste des sources passe par un fichier d'arguments : chaque chemin y est
# entre guillemets (le chemin du projet contient des espaces).
$sources = Get-ChildItem -LiteralPath $code -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
if (-not $sources) {
    Write-Host 'ECHEC : aucun fichier .java trouve.'
    exit 1
}
$lignes = $sources | ForEach-Object { '"' + ($_ -replace '\\', '/') + '"' }
$liste = Join-Path $out 'sources.txt'
[System.IO.File]::WriteAllLines($liste, [string[]]$lignes)

& javac --release 17 -encoding UTF-8 -Xlint:all -Werror -d "$out" "@$liste"
if ($LASTEXITCODE -ne 0) {
    Write-Host 'ECHEC de la construction.'
    exit 1
}
Write-Host ('Construction reussie : ' + @($sources).Count + ' fichiers compiles dans "' + $out + '".')
exit 0
