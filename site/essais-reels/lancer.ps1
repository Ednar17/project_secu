# Unisson entier, a une seule adresse, contre le vrai backend : la base jetable, l'hote Java du dossier backend, qui sert la page et les
# comptes, et le serveur Node du catalogue, a qui l'hote demande les lectures de /api/ (le navigateur ne le voit pas). La source "langage"
# est allumee dans une COPIE (site\reglages.js reste sur "demonstration"). Mode d'emploi : essais-reels\LISEZMOI.md.
# La base demande un mot de passe (SCRAM) a chacun. psql prend celui de postgres dans le fichier de la base jetable, par son CHEMIN
# (backend\base-jetable\acces.ps1) ; l'hote ne le recoit jamais : ses quatre roles d'essai ont chacun le leur, tire a chaque passage,
# dans secrets.txt, que seul ce compte peut lire et que la fin du passage efface.
# Script en ASCII pur. Il lit le dossier backend et n'y ecrit rien : tout se construit dans -Travail, un dossier neuf par passage.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File site\essais-reels\lancer.ps1 [-Outils <dossier>] [-Travail <dossier>]
#       [-Verrou <dossier>] [-Attendre <minutes>] [-Preparer] [-Site] [-SansNavigateur] [-Ouvert] [-Port <numero>] [-DeveloppementLocal]
#
#   -Outils              PostgreSQL, Endive, le pilote et le JDK (backend\README.md) ; par defaut outils, a la racine du depot
#   -Preparer            tout construire hors verrou, sans base ni serveur, puis s'arreter
#   -Attendre            combien de minutes attendre le verrou s'il est pris (0 : ne pas attendre)
#   -Site                ouvrir le site tout de suite, sans les essais ; Entree ou Ctrl-C l'arrete et efface la base, comptes et critiques compris
#   -Port                l'adresse du site, 8420 par defaut ; le catalogue ecoute sur le numero suivant
#   -Ouvert              laisser le site ouvert jusqu'a Entree ou Ctrl-C, apres les essais (le verrou est garde pendant ce temps)
#   -DeveloppementLocal  l'option du meme nom de l'hote : cookies sans Secure ni prefixe __Host-
#
# Ctrl-C, sous le verrou, est lu comme une touche : l'etape en cours finit, puis tout s'arrete et s'efface comme a la fin.
# Code de retour : 0 tout passe ; 1 un essai echoue, ou Ctrl-C pendant les essais ; 2 la preparation echoue ; 3 le verrou, la base ou la memoire manque.
param(
    [string]$Outils = '',
    [string]$Travail = (Join-Path ([System.IO.Path]::GetTempPath()) 'unisson-essais-reels'),
    [string]$Verrou = '',
    [int]$Attendre = 0,
    [switch]$Preparer,
    [switch]$Site,
    [switch]$SansNavigateur,
    [switch]$Ouvert,
    [ValidateRange(1024, 65534)][int]$Port = 8420,
    [switch]$DeveloppementLocal,
    [string]$Edge = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
)
$ErrorActionPreference = 'Stop'
$ici = Split-Path -Parent $MyInvocation.MyCommand.Path
$front = Split-Path -Parent $ici
$racine = Split-Path -Parent $front
$backend = Join-Path $racine 'backend'
if ($Outils -eq '') { $Outils = Join-Path $racine 'outils' }
if (-not (Test-Path -LiteralPath $Outils)) { Write-Host "ECHEC : $Outils est absent ; donner -Outils (backend\README.md dit ce qu'il contient)."; exit 2 }
$Outils = (Resolve-Path -LiteralPath $Outils).Path
if ($Verrou -eq '') { $Verrou = Join-Path (Split-Path -Parent $Outils) 'verrou-suite-lourde' }
$pg = Join-Path $Outils 'postgresql-18.7'
$psql = Join-Path $pg 'pgsql\bin\psql.exe'
$hote = Join-Path $backend 'hote'
$portDeLaBase = 54329
$portDuCatalogue = $Port + 1
$base = 'essai_unisson'
$vide = 'essai_unisson_vide'
$passage = Join-Path $Travail (Get-Date -Format 'yyyyMMdd-HHmmss')
New-Item -ItemType Directory -Path $passage | Out-Null
$secrets = Join-Path $passage 'secrets.txt'

function Invoke-Programme([string]$exe, [string[]]$arguments, [string]$quoi) {
    # Lance, attend, rend la sortie ; un code non nul arrete tout, avec ce que le programme a dit.
    $info = New-Object System.Diagnostics.ProcessStartInfo
    $info.FileName = $exe
    $info.Arguments = (($arguments | ForEach-Object { if ($_ -match '[\s"]' -or $_ -eq '') { '"' + ($_ -replace '"', '\"') + '"' } else { $_ } }) -join ' ')
    $info.UseShellExecute = $false
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $info.StandardOutputEncoding = [System.Text.Encoding]::UTF8
    $info.StandardErrorEncoding = [System.Text.Encoding]::UTF8
    $info.EnvironmentVariables['PGCLIENTENCODING'] = 'UTF8'
    $p = [System.Diagnostics.Process]::Start($info)
    $o = $p.StandardOutput.ReadToEndAsync()
    $e = $p.StandardError.ReadToEndAsync()
    $p.WaitForExit()
    if ($p.ExitCode -ne 0) { throw "$quoi : code $($p.ExitCode). $($e.Result.Trim()) $($o.Result.Trim())" }
    return $o.Result
}
function Write-Fichier([string]$chemin, [string]$texte) {
    [System.IO.File]::WriteAllText($chemin, $texte.Replace("`r`n", "`n"), (New-Object System.Text.UTF8Encoding($false)))
}
function Invoke-Sql([string]$laBase, [string[]]$suite, [string]$quoi) {
    Invoke-Programme $psql (@('-h', '127.0.0.1', '-p', "$portDeLaBase", '-U', 'postgres', '-d', $laBase, '-X', '-q', '-A', '-t', '-v', 'ON_ERROR_STOP=1') + $suite) $quoi | Out-Null
}
function New-FichierPrive([string]$chemin, [string]$texte) {
    # Un fichier neuf que seul ce compte peut lire, des sa creation (comme backend\base-jetable\creer.ps1).
    $droits = New-Object System.Security.AccessControl.FileSecurity
    $droits.SetAccessRuleProtection($true, $false)
    $droits.AddAccessRule((New-Object System.Security.AccessControl.FileSystemAccessRule ([System.Security.Principal.WindowsIdentity]::GetCurrent().User, 'FullControl', 'Allow')))
    $flux = New-Object System.IO.FileStream ($chemin, [System.IO.FileMode]::CreateNew, [System.Security.AccessControl.FileSystemRights]::Write, [System.IO.FileShare]::None, 4096, [System.IO.FileOptions]::None, $droits)
    try { $octets = [System.Text.Encoding]::ASCII.GetBytes($texte); $flux.Write($octets, 0, $octets.Length) } finally { $flux.Dispose() }
}
function New-Octets([int]$combien) {
    $o = New-Object byte[] $combien
    $tirage = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $tirage.GetBytes($o) } finally { $tirage.Dispose() }
    return , $o
}
function Get-Hmac([byte[]]$cle, [string]$texte) {
    $h = New-Object System.Security.Cryptography.HMACSHA256 (, $cle)
    try { return , $h.ComputeHash([System.Text.Encoding]::ASCII.GetBytes($texte)) } finally { $h.Dispose() }
}
function Get-Verificateur([string]$motDePasse) {
    # Le verificateur SCRAM que PostgreSQL range (RFC 5802) : le SQL ne porte que lui, le mot de passe n'est donc dans aucun journal.
    $tours = 4096
    $sel = New-Octets 16
    $d = New-Object System.Security.Cryptography.Rfc2898DeriveBytes ($motDePasse, $sel, $tours, [System.Security.Cryptography.HashAlgorithmName]::SHA256)
    try { $sale = $d.GetBytes(32) } finally { $d.Dispose() }
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try { $rangee = $sha.ComputeHash((Get-Hmac $sale 'Client Key')) } finally { $sha.Dispose() }
    return 'SCRAM-SHA-256$' + $tours + ':' + [Convert]::ToBase64String($sel) + '$' + [Convert]::ToBase64String($rangee) + ':' + [Convert]::ToBase64String((Get-Hmac $sale 'Server Key'))
}
function Read-CtrlC {
    # Vrai si Ctrl-C attend au clavier ; les autres touches sont oubliees.
    while ($script:clavier -and [Console]::KeyAvailable) {
        $touche = [Console]::ReadKey($true)
        if ($touche.Key -eq 'C' -and ($touche.Modifiers -band [ConsoleModifiers]::Control)) { return $true }
    }
    return $false
}
function Stop-SiCtrlC { if (Read-CtrlC) { throw 'arrete au clavier (Ctrl-C).' } }
function Get-Libre { [int]((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1024) }
function Get-Ecoutes([int]$lequel = $portDeLaBase) { @(Get-NetTCPConnection -LocalPort $lequel -State Listen -ErrorAction SilentlyContinue).Count }

# ------------------------------------------------------------------ hors verrou : construire
try {
    # Le JDK range dans -Outils, s'il y est, pour ce processus seulement ; sinon le Java du PATH.
    $jdk = Join-Path $Outils 'java25\jdk-25.0.5.1+2\bin'
    if (Test-Path -LiteralPath (Join-Path $jdk 'javac.exe')) { $env:PATH = $jdk + ';' + $env:PATH }
    $jars = @((Join-Path $Outils 'endive-1.3.1\runtime-1.3.1.jar'), (Join-Path $Outils 'endive-1.3.1\wasm-1.3.1.jar'), (Join-Path $Outils 'pgjdbc-42.7.15\postgresql-42.7.15.jar'))
    foreach ($f in $jars + @($psql, (Join-Path $pg 'demarrer.ps1'))) { if (-not (Test-Path -LiteralPath $f)) { throw "$f est absent." } }
    $acces = Join-Path $backend 'base-jetable\acces.ps1'
    if (-not (Test-Path -LiteralPath $acces)) { throw "$acces est absent." }
    . $acces
    $refus = Set-AccesALaBase (Split-Path -Parent $psql)
    if ($refus) { throw $refus }
    $compilateur = Join-Path $passage 'compilateur'
    $module = Join-Path $passage 'module'
    $classes = Join-Path $passage 'hote'
    $page = Join-Path $passage 'site'
    foreach ($d in @($compilateur, $classes)) { New-Item -ItemType Directory -Path $d | Out-Null }
    $sources = Join-Path $passage 'sources.txt'
    Write-Fichier $sources ((Get-ChildItem -LiteralPath (Join-Path $backend 'compilateur') -Recurse -Filter '*.java' | ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' }) -join "`n")
    Invoke-Programme 'javac' @('--release', '17', '-encoding', 'UTF-8', '-d', $compilateur, "@$sources") 'Construire le compilateur' | Out-Null
    $lg = Join-Path $backend 'exemples\unisson\critiques.lg'
    if ([System.IO.File]::ReadAllText($lg).Replace("`r`n", "`n") -cne [System.IO.File]::ReadAllText((Join-Path $front 'backend\critiques.lg')).Replace("`r`n", "`n")) {
        Write-Host 'ATTENTION : backend\critiques.lg n''est plus la copie de backend\exemples\unisson\critiques.lg : le contrat est a relire. C''est celui du backend qui est joue.'
    }
    Invoke-Programme 'java' @('-cp', $compilateur, 'langage.Main', 'compiler', $lg, '--role', 'essai_uni_app', '--sortie', $module, '--http') 'Compiler critiques.lg' | Out-Null
    Invoke-Programme 'javac' (@('--release', '17', '-encoding', 'UTF-8', '-cp', ($jars -join ';'), '-d', $classes) +
        (@('Hote', 'Base', 'Sessions', 'Etat', 'Empreintes', 'Attentes', 'Serveur', 'Vitrine', 'Inscriptions', 'Catalogue') | ForEach-Object { Join-Path $hote "$_.java" })) 'Construire l''hote' | Out-Null
    $classpath = (@($classes) + $jars) -join ';'
    $manifeste = (Get-FileHash -LiteralPath (Join-Path $module 'manifeste.txt') -Algorithm SHA256).Hash.ToLowerInvariant()

    # La page et le serveur du catalogue, qui lisent le meme reglage : l'interrupteur est leve dans cette copie seulement. Le catalogue est
    # l'echantillon du depot : ses oeuvres sont celles que la base charge.
    foreach ($d in @('site', 'serveur', 'outils')) { Copy-Item -LiteralPath (Join-Path $front $d) -Destination (Join-Path $passage $d) -Recurse }
    New-Item -ItemType Directory -Path (Join-Path $passage 'donnees') | Out-Null
    Copy-Item -LiteralPath (Join-Path $front 'donnees\echantillon') -Destination (Join-Path $passage 'donnees\echantillon') -Recurse
    Copy-Item -LiteralPath (Join-Path $front 'package.json') -Destination $passage
    $reglages = Join-Path $page 'reglages.js'
    $avant = [System.IO.File]::ReadAllText($reglages)
    $apres = $avant.Replace("SOURCE_DES_CRITIQUES = 'demonstration'", "SOURCE_DES_CRITIQUES = 'langage'")
    if ($apres -ceq $avant) { throw 'l''interrupteur SOURCE_DES_CRITIQUES est introuvable dans site\reglages.js.' }
    Write-Fichier $reglages $apres
    $oeuvres = Join-Path $passage 'oeuvres.sql'
    Write-Fichier $oeuvres (Invoke-Programme 'node' @((Join-Path $front 'outils\oeuvres-en-sql.js')) 'Ecrire le SQL des oeuvres')
    $toutes = Join-Path $passage 'toutes-les-oeuvres.sql'
    Write-Fichier $toutes (Invoke-Programme 'node' @((Join-Path $front 'outils\oeuvres-en-sql.js'), '--echantillon') 'Ecrire le SQL de l''echantillon')

    $nettoyage = @"
DROP DATABASE IF EXISTS $base WITH (FORCE);
DROP DATABASE IF EXISTS $vide WITH (FORCE);
SELECT pg_catalog.format('DROP ROLE %I', rolname) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 10) = 'essai_uni_'
\gexec
"@
    $debut = Join-Path $passage 'debut.sql'
    $fin = Join-Path $passage 'fin.sql'
    $roles = Join-Path $passage 'roles.sql'
    $masse = Join-Path $passage 'masse.sql'
    Write-Fichier $debut "$nettoyage`nCREATE DATABASE $base;`nCREATE DATABASE $vide;`n"
    Write-Fichier $fin "$nettoyage`n"
    Write-Fichier $roles @'
CREATE ROLE essai_uni_web LOGIN; GRANT essai_uni_app TO essai_uni_web;
CREATE ROLE essai_uni_cle LOGIN; GRANT essai_uni_app_badge TO essai_uni_cle;
CREATE ROLE essai_uni_tenue LOGIN; GRANT essai_uni_app_etat TO essai_uni_tenue;
CREATE ROLE essai_uni_regles LOGIN SUPERUSER;
'@
    # 25 critiques de 25 comptes sur Parasite : une fiche de deux pages, plus que la borne des inscriptions n'en laisserait ecrire.
    Write-Fichier $masse @'
INSERT INTO public."User"("id", "email", "password") SELECT ('eeeeeeee-0000-4000-8000-' || pg_catalog.lpad(n::text, 12, '0'))::uuid,
  'masse' || n || '@exemple.test', 'aucun-secret-ici' FROM pg_catalog.generate_series(1, 25) AS n;
INSERT INTO public."Critique"("oeuvre", "auteur", "saison", "note", "scenario", "interpretation", "image_son", "rythme", "pour", "contre", "texte", "divulgache")
  SELECT o."id", u."id", 0, 7, 0, 0, 0, 0, '', '', pg_catalog.repeat('Un texte pour les essais. ', 9) || 'Fin.', false
  FROM public."User" AS u, public."Oeuvre" AS o WHERE u."email" LIKE 'masse%' AND o."wikidata" = 'Q61448040';
'@
} catch {
    Write-Host "ECHEC de la preparation : $($_.Exception.Message)"
    exit 2
}
Write-Host "Pret : $passage"
if ($Preparer) { exit 0 }

# ------------------------------------------------------------------ sous verrou : la base, l'hote, les essais
$limite = (Get-Date).AddMinutes($Attendre)
$pris = $false
while (-not $pris) {
    # La memoire d'abord : prendre le verrou pour le rendre aussitot ne sert a personne.
    $manque = $null
    $libre = Get-Libre
    if ($libre -lt 2048) { $manque = "$libre Mo de memoire libre, il en faut 2048" } else {
        try { New-Item -ItemType Directory -Path $Verrou -ErrorAction Stop | Out-Null; $pris = $true } catch { $manque = "le verrou est pris ($Verrou)" }
    }
    if (-not $pris) {
        if ((Get-Date) -ge $limite) { Write-Host "$manque : rien n'est joue."; exit 3 }
        Start-Sleep -Seconds 120
    }
}
$qui = Join-Path $Verrou 'qui.txt'
$code = 1
$serveur = $null
$catalogue = $null
$demarree = $false
$clavier = $false
try {
    # Sans cela, Ctrl-C tuerait ce script avant son menage : la base, l'hote, secrets.txt et le verrou resteraient.
    if (-not [Console]::IsInputRedirected) { try { [Console]::TreatControlCAsInput = $true; $clavier = $true } catch { $clavier = $false } }
    Write-Fichier $qui ("essais-reels d'Unisson, " + (Get-Date -Format 'yyyy-MM-dd HH:mm:ss') + ", processus $PID`n")
    $libre = Get-Libre
    if ((Get-Ecoutes) -ne 0) { $code = 3; throw "le port $portDeLaBase repond deja : une base laissee ouverte par quelqu'un d'autre." }
    foreach ($p in @($Port, $portDuCatalogue)) { if ((Get-Ecoutes $p) -ne 0) { $code = 3; throw "le port $p est deja pris : en donner un autre avec -Port." } }
    if ($libre -lt 2048) { $code = 3; throw "$libre Mo de memoire libre, il en faut 2048." }
    $demarree = $true
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $pg 'demarrer.ps1') | Out-Null
    if ($LASTEXITCODE -ne 0) { $code = 3; throw 'la base ne demarre pas.' }
    Invoke-Sql 'postgres' @('-f', $debut) 'Creer la base'
    Invoke-Sql $base @('-f', (Join-Path $module 'schema.sql')) 'Installer le schema'
    Invoke-Sql $base @('-v', 'chargeur=essai_uni_chargeur', '-v', 'tableau=Oeuvre', '-f', (Join-Path $hote 'chargement.sql')) 'Creer le role de chargement'
    Invoke-Sql $base @('-c', 'SET ROLE essai_uni_chargeur', '-f', $(if ($Site) { $toutes } else { $oeuvres })) 'Charger les oeuvres'
    if (-not $Site) { Invoke-Sql $base @('-f', $masse) 'Charger les critiques de masse' }
    Invoke-Sql $base @('-f', $roles) 'Creer les roles de connexion'
    Stop-SiCtrlC
    $lignes = ''
    $armer = ''
    foreach ($r in @('essai_uni_web', 'essai_uni_cle', 'essai_uni_tenue', 'essai_uni_regles')) {
        $motDePasse = [System.BitConverter]::ToString((New-Octets 32)).Replace('-', '').ToLowerInvariant()
        $lignes += "$r $motDePasse`n"
        $armer += "ALTER ROLE $r PASSWORD '$(Get-Verificateur $motDePasse)';`n"
    }
    New-FichierPrive $secrets $lignes
    $verificateurs = Join-Path $passage 'verificateurs.sql'
    Write-Fichier $verificateurs $armer
    Invoke-Sql $base @('-f', $verificateurs) 'Donner un mot de passe aux roles de connexion'
    # Lire les regles demande d'installer le schema dans la base vide : essai_uni_regles le peut, et l'hote ne voit pas le mot de passe de postgres.
    $dit = Invoke-Programme 'java' @('-cp', $classpath, 'Hote', 'regles', $module, '--port', "$portDeLaBase", '--base', $vide, '--role', 'essai_uni_regles', '--empreinte-du-manifeste', $manifeste, '--secrets-de-la-base', $secrets) 'Lire les regles'
    $regles = ($dit.Trim() -split '\s+')[-1]

    Stop-SiCtrlC
    $journal = Join-Path $passage 'hote.txt'
    $options = @('-Xmx512m', '-cp', $classpath, 'Serveur', $module, '--empreinte-du-manifeste', $manifeste, '--port', "$Port", '--port-de-la-base', "$portDeLaBase", '--base', $base,
        '--role', 'essai_uni_web', '--role-du-badge', 'essai_uni_cle', '--role-de-l-etat', 'essai_uni_tenue', '--secrets-de-la-base', $secrets, '--empreinte-des-regles', $regles, '--page', $page, '--catalogue', "$portDuCatalogue", '--inscriptions')
    if ($DeveloppementLocal) { $options += '--developpement-local' }
    # L'hote lit des commandes sur son entree : sur la console, il prendrait les touches de ce script. Il recoit donc un fichier vide.
    $rien = Join-Path $passage 'entree-vide.txt'
    Write-Fichier $rien ''
    $serveur = Start-Process -FilePath 'java' -ArgumentList (($options | ForEach-Object { '"' + $_ + '"' }) -join ' ') -WindowStyle Hidden -PassThru `
        -RedirectStandardInput $rien -RedirectStandardOutput $journal -RedirectStandardError (Join-Path $passage 'hote-erreurs.txt')
    $adresse = $null
    for ($k = 0; $k -lt 120 -and $null -eq $adresse -and -not $serveur.HasExited; $k++) {
        Start-Sleep -Milliseconds 500
        Stop-SiCtrlC
        $m = Select-String -LiteralPath $journal -Pattern '^SERT : http://127\.0\.0\.1:([0-9]+)/' | Select-Object -First 1
        if ($m) { $adresse = $m.Matches[0].Groups[1].Value; Write-Host $m.Line }
    }
    if ($null -eq $adresse) { throw ('l''hote ne sert pas : ' + ((Get-Content -LiteralPath $journal, (Join-Path $passage 'hote-erreurs.txt')) -join ' ')) }

    # Le catalogue : lectures seulement, sur 127.0.0.1. Il relit aupres de l'hote les critiques d'une oeuvre, pour leur synthese.
    $journalDuCatalogue = Join-Path $passage 'catalogue.txt'
    $catalogue = Start-Process -FilePath 'node' -ArgumentList ('"' + (Join-Path $passage 'serveur\serveur.js') + "`" --port $portDuCatalogue --langage $adresse") -WindowStyle Hidden -PassThru `
        -RedirectStandardInput $rien -RedirectStandardOutput $journalDuCatalogue -RedirectStandardError (Join-Path $passage 'catalogue-erreurs.txt')
    $sert = $false
    for ($k = 0; $k -lt 60 -and -not $sert -and -not $catalogue.HasExited; $k++) {
        Start-Sleep -Milliseconds 500
        Stop-SiCtrlC
        $sert = [bool](Select-String -LiteralPath $journalDuCatalogue -Pattern '^Site servi sur ' -Quiet)
    }
    if (-not $sert) { throw ('le catalogue ne sert pas : ' + ((Get-Content -LiteralPath $journalDuCatalogue, (Join-Path $passage 'catalogue-erreurs.txt')) -join ' ')) }

    $code = 0
    if (-not $Site) {
        & node (Join-Path $ici 'echanges.js') $adresse
        if ($LASTEXITCODE -ne 0) { $code = 1 }
        Stop-SiCtrlC
        # Les echanges comptent les 43 oeuvres de la demonstration ; le parcours du navigateur, lui, a tout le catalogue.
        Invoke-Sql $base @('-c', 'SET ROLE essai_uni_chargeur', '-f', $toutes) 'Charger le reste des oeuvres'
    }
    if (-not $Site -and -not $SansNavigateur) {
        & node (Join-Path $ici 'navigateur.js') $adresse $Edge $passage
        if ($LASTEXITCODE -ne 0) { $code = 1 }
    }
    Stop-SiCtrlC
    if ($Ouvert -or $Site) {
        Write-Host "Unisson est ouvert : http://127.0.0.1:$adresse/ (taper 127.0.0.1, pas localhost)."
        Write-Host 'La base est jetable : les comptes et les critiques ecrits ici disparaissent a l''arret.'
        $invite = 'Entree ou Ctrl-C pour tout arreter'
        if ($clavier) {
            Write-Host $invite
            do { $touche = [Console]::ReadKey($true) } until ($touche.Key -eq 'Enter' -or ($touche.Key -eq 'C' -and ($touche.Modifiers -band [ConsoleModifiers]::Control)))
            Write-Host 'Arret en cours...'
        } else { Read-Host $invite | Out-Null }
    }
} catch {
    Write-Host "ECHEC : $($_.Exception.Message)"
    if ($code -eq 0) { $code = 1 }
} finally {
    foreach ($p in @($catalogue, $serveur)) { if ($null -ne $p -and -not $p.HasExited) { Stop-Process -Id $p.Id -Force; $p.WaitForExit() } }
    if (Test-Path -LiteralPath $secrets) {
        try { Remove-Item -LiteralPath $secrets -Force } catch { Write-Host "ATTENTION : $secrets n'est pas efface : $($_.Exception.Message)" }
    }
    if ($demarree) {
        try { Invoke-Sql 'postgres' @('-f', $fin) 'Effacer la base' } catch { Write-Host "ATTENTION : $($_.Exception.Message)" }
        & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $pg 'arreter.ps1') | Out-Null
        Write-Host "Port $portDeLaBase ouvert : $(Get-Ecoutes)"
    }
    Remove-Item -LiteralPath $qui -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $Verrou
    if ($clavier) { [Console]::TreatControlCAsInput = $false }
}
Write-Host "Traces : $passage"
exit $code
