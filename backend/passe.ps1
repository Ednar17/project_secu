# La passe complete : construit, teste, joue la base jetable, puis le serveur HTTP.
# Un seul verdict : code 0 si chaque suite rend 0, si chacune a ecrit TOUS ses bilans, une fois chacun, sans aucun
# echec, si aucune ligne ne dit SAUTE, si la passe ne laisse rien derriere elle (port ferme, aucun postgres de cette
# base) et si elle n'a modifie aucun fichier suivi ; 1 sinon ; 2 si elle refuse de commencer. Une suite rouge n'arrete
# pas les suivantes : tout ce qui est rouge se voit en une fois ; seule une construction rouge arrete tout. Elle ne
# demarre que la base jetable, et n'arrete que la base qu'elle a demarree : si le port repond deja, elle refuse. Les
# sorties entieres sont dans out\passe. Script en ASCII pur.
param([string]$Base = '', [int]$MemoireMin = 2048, [int]$Port = 54329)
$ErrorActionPreference = 'Stop'
$racine = Split-Path -Parent $MyInvocation.MyCommand.Path
if ($Base -eq '') { $Base = Join-Path (Split-Path -Parent $racine) 'outils\postgresql-18.7' }

function Stop-AvantDeCommencer([string]$raison) { Write-Host "ECHEC : $raison Rien n'est joue."; exit 2 }
function Get-Ecoutes { @(Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue).Count }
function Get-Postgres {
    $bin = [System.IO.Path]::GetFullPath((Join-Path $Base 'pgsql\bin')) + '\'
    @(Get-Process -Name postgres -ErrorAction SilentlyContinue |
        Where-Object { $_.Path -and $_.Path.StartsWith($bin, [System.StringComparison]::OrdinalIgnoreCase) }).Count
}
function Get-Suivis {
    # Les fichiers suivis qui different de la tete, et leur contenu : une passe ne doit rien y changer.
    if (-not (Test-Path -LiteralPath (Join-Path (Split-Path -Parent $racine) '.git'))) { return '' }
    $global:LASTEXITCODE = $null
    $dit = (& git -C $racine diff HEAD -- .) -join "`n"
    if ($LASTEXITCODE -isnot [int] -or $LASTEXITCODE -ne 0) { return 'git ne repond pas ' + [guid]::NewGuid() }
    return $dit
}

foreach ($f in @('demarrer.ps1', 'arreter.ps1')) {
    if (-not (Test-Path -LiteralPath (Join-Path $Base $f))) { Stop-AvantDeCommencer "$f est introuvable dans $Base." }
}
if ((Get-Ecoutes) -ne 0) { Stop-AvantDeCommencer "le port $port repond deja : une autre passe, ou une base laissee ouverte." }
$libre = [int]((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1024)
if ($libre -lt $MemoireMin) { Stop-AvantDeCommencer "$libre Mo de memoire libre, il en faut $MemoireMin." }
$avant = Get-Suivis

$rouges = @()
$chiffres = @()
# Les bilans que chaque suite doit avoir ecrits : le debut de la ligne, puis au moins un essai et aucun echec.
$zeroEchec = ' : [1-9][0-9]* REUSSI, 0 ECHOUE[.,]'
$bilans = @{
    construire = @('Construction reussie : [1-9][0-9]* fichiers compiles')
    tester = @('Tests : [1-9][0-9]* reussis, 0 echoues,') + @(@('Controle 53300', 'Banc Endive', 'Hote', 'Badge', 'Accord') | ForEach-Object { $_ + $zeroEchec })
    base = @(@('Base', 'Ecriture', 'Comptes', 'BadgeHttp', 'Etat', 'Unisson') | ForEach-Object { $_ + $zeroEchec }) + @('REUSSI +ACCES ', 'REUSSI +AC06 ', 'REUSSI +FIN ', 'REUSSI +53300 ')
    http = @(@('Http', 'Panne') | ForEach-Object { $_ + $zeroEchec })
}
function Invoke-Suite([string]$nom, [string]$script, [string[]]$options) {
    $t = [System.Diagnostics.Stopwatch]::StartNew()
    $ErrorActionPreference = 'Continue'
    # Un lanceur introuvable ne laisse aucun code : celui d'avant ne doit pas passer pour le sien.
    $global:LASTEXITCODE = $null
    $sortie = @(& powershell -NoProfile -ExecutionPolicy Bypass -File $script @options 2>&1 | ForEach-Object { "$_" })
    $code = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    $dossier = Join-Path $racine 'out\passe'
    if (-not (Test-Path -LiteralPath $dossier)) { New-Item -ItemType Directory -Path $dossier | Out-Null }
    [System.IO.File]::WriteAllLines((Join-Path $dossier "$nom.txt"), [string[]]$sortie)
    Write-Host ('{0,-10} code {1} en {2} s' -f $nom, $code, [int]$t.Elapsed.TotalSeconds)
    # Ce qui ne se devine pas du code : les chiffres de chaque suite, et chaque ligne rouge.
    $script:chiffres += @($sortie | Where-Object { $_ -cmatch '^(Construction|Tests|Controle 53300|[A-Z][A-Za-z ]+) : ([0-9]+ (reussis|REUSSI|fichiers)|tous les scenarios)' })
    @($sortie | Where-Object { $_ -cmatch '^(ECHOUE|ECHEC)' }) | Select-Object -First 20 | ForEach-Object { Write-Host "    $_" }
    $raisons = @()
    if ($code -isnot [int] -or $code -ne 0) { $raisons += "code [$code]" }
    foreach ($b in $bilans[$nom]) {
        $n = @($sortie | Where-Object { $_ -cmatch "^$b" }).Count
        if ($n -ne 1) { $raisons += "bilan attendu $n fois au lieu d'une : $b" }
    }
    $raisons += @($sortie | Where-Object { $_ -cmatch '^([A-Z][a-z]+ )?SAUTE\b' })
    if ($raisons.Count -ne 0) {
        $script:rouges += $nom
        $raisons | ForEach-Object { Write-Host "    ROUGE : $_" }
    }
    return
}

Invoke-Suite 'construire' (Join-Path $racine 'construire.ps1') @()
if ($rouges.Count -ne 0) { Write-Host 'Passe ROUGE : rien ne se construit.'; exit 1 }
Invoke-Suite 'tester' (Join-Path $racine 'tester.ps1') @('-AvecBanc')
Invoke-Suite 'demarrer' (Join-Path $Base 'demarrer.ps1') @()
try {
    if ($rouges -notcontains 'demarrer') {
        Invoke-Suite 'base' (Join-Path $racine 'hote\base\base.ps1') @('-Bin', (Join-Path $Base 'pgsql\bin'), '-JournalDeLaBase', (Join-Path $Base 'journal.log'))
    }
} finally {
    Invoke-Suite 'arreter' (Join-Path $Base 'arreter.ps1') @()
}
Invoke-Suite 'http' (Join-Path $racine 'hote\http\http.ps1') @()

Write-Host ''
$chiffres | ForEach-Object { Write-Host $_ }
$ecoutes = Get-Ecoutes
$postgres = Get-Postgres
$propre = (Get-Suivis) -ceq $avant
Write-Host "Port $port ouvert : $ecoutes ; postgres de la base jetable : $postgres ; fichiers suivis inchanges : $propre"
if ($rouges.Count -ne 0 -or $ecoutes -ne 0 -or $postgres -ne 0 -or -not $propre) {
    Write-Host ('Passe ROUGE : ' + $(if ($rouges.Count -ne 0) { $rouges -join ', ' } else { 'quelque chose reste derriere elle.' }))
    exit 1
}
Write-Host 'Passe VERTE.'
exit 0
