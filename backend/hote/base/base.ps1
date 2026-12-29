# Joue les essais du serveur contre la base jetable : lectures, ecritures, comptes, badge, etat partage, Unisson.
# ET21 et ET26 changent pg_hba.conf de la base jetable le temps d'un essai (trois roles d'essai, sur dv_etat seule, sans mot
# de passe), puis le remettent.
# Enfin AC06 : les schema.sql de programmes tires (hote\accord\EssaisAccord.java --schemas), installes un par un dans la
# base vide dv_schemas, chacun dans sa transaction, ANNULEE a la fin. Script en ASCII pur. Aucun changement de dossier
# courant : tous les chemins sont absolus.
#
# Usage :
# powershell -NoProfile -File base.ps1 [-Racine <projet>] [-Moteur <dossier des jar d'Endive>]
# [-Pilote <dossier du pilote JDBC>] [-Bin <binaires PostgreSQL>]
# [-Port 54329] [-Travail <dossier>] [-JournalDeLaBase <fichier>]
# [-ConnexionsMin 47]
#
# Le mot de passe de la base jetable : le fichier que creer.ps1 a ecrit a cote de pgsql (base-jetable\acces.ps1), donne
# par son chemin, jamais affiche. La ligne ACCES : la base refuse une connexion sans mot de passe, sur toutes ses regles.
#
# Prerequis : le compilateur construit dans <projet>\out (construire.ps1) ; la base jetable demarree, sur 127.0.0.1
# (outils\postgresql-18.7\demarrer.ps1, port 54329). Bases et roles d'essai : dv_lecture, dv_lecture_l1 et dv_lec_*,
# dv_ecriture, dv_ecriture_s18c, dv_ecriture_s18e, dv_ecriture_valeurs et dv_ecr_*, dv_badge et dv_bdg_*, dv_etat,
# dv_etat_vide, dv_etat_gros, dv_etat_*, dv_uni, dv_uni_vide et dv_uni_*, dv_schemas et dv_sch_* (AC06) seulement,
# supprimes avant et apres les essais ; aucune autre base, aucun autre role n'est touche. Rien n'est telecharge : le
# pilote (postgresql-42.7.15.jar) et les jar d'Endive sont verifies (taille, SHA-256) avant tout.
#
# Le pilote n'est que dans le classpath du java des essais : ni javac, ni le compilateur du langage ne le voient.
#
# A la fin, le journal de la base (-JournalDeLaBase, par defaut outils\postgresql-18.7\journal.log, celui de
# demarrer.ps1) est relu depuis sa taille du debut : tout refus faute de place (SQLSTATE 53300 : too many clients
# already, remaining connection slots are reserved, too many connections for role ou database ; et le SQLSTATE lui-meme
# si log_line_prefix porte %e) rend le passage rouge, sauf ceux de l'epuisement voulu de BD85, qui nomment son role a
# lui (dv_bdg_hpl) et dont le nombre doit etre celui que BD85 annonce sur sa ligne. Sous -ConnexionsMin places (47 par
# defaut : 50, moins 3 et 0, la base jetable telle que reglee), ECHEC, avant tout essai et toute suppression, avec
# l'endroit ou les regler.
#
# Code de retour : 0 si aucun essai n'a ECHOUE, si le nettoyage est complet, si aucune connexion d'essai ne reste et si
# le controle 53300 a vu ce que BD85 annonce et aucun autre refus faute de place, 1 sinon, 2 si les essais ne peuvent
# pas tourner (dossier de travail refuse, controle-53300.ps1 ou compilateur absent, jar different de celui attendu,
# moins de -ConnexionsMin places pour un role d'essai, compilation ou installation refusee), 3 si le moteur, le pilote ou
# psql est absent, ou si la base ne repond pas (rien n'est joue, rien n'est supprime).
#
# -Travail : un sous-dossier de out\, supprime et recree a chaque passage, par la garde commune garde-travail.ps1
# (temoin base-travail.temoin), comme le banc, les essais de l'hote et le rejeu de la base.
param(
    [string]$Racine = '',
    [string]$Moteur = '',
    [string]$Pilote = '',
    [string]$Bin = '',
    [int]$Port = 54329,
    [string]$Travail = '',
    [string]$JournalDeLaBase = '',
    [int]$ConnexionsMin = 47
)
$ErrorActionPreference = 'Stop'

$ici = Split-Path -Parent $MyInvocation.MyCommand.Path
if ($Racine -eq '') {
    # hote\base -> la racine du projet, deux niveaux plus haut
    $Racine = (Resolve-Path -LiteralPath (Join-Path $ici '..\..')).Path
}
$outils = Join-Path (Split-Path -Parent $Racine) 'outils'
if ($Travail -eq '') { $Travail = Join-Path $Racine 'out\base' }
if ($Moteur -eq '') {
    if ($env:LANGAGE_ENDIVE) { $Moteur = $env:LANGAGE_ENDIVE } else { $Moteur = Join-Path $outils 'endive-1.3.1' }
}
if ($Pilote -eq '') { $Pilote = Join-Path $outils 'pgjdbc-42.7.15' }
if ($Bin -eq '') { $Bin = Join-Path $outils 'postgresql-18.7\pgsql\bin' }
if ($JournalDeLaBase -eq '') { $JournalDeLaBase = Join-Path $outils 'postgresql-18.7\journal.log' }
$psql = Join-Path $Bin 'psql.exe'
$serveur = '127.0.0.1'
$hoteDir = Split-Path -Parent $ici

$jarsMoteur = @(
    @{ Nom = 'runtime-1.3.1.jar'; Taille = 196391; Sha256 = 'd9889352be59100bcdd6ecc698ee7dc0ab3a5722f370b64905f320958796741c' },
    @{ Nom = 'wasm-1.3.1.jar'; Taille = 215105; Sha256 = 'eed805eb469f3cc52d02228908a4fcccb95a6518c0bd3ad202fd0d3077a37737' }
)
$jarPilote = @{ Nom = 'postgresql-42.7.15.jar'; Taille = 1223422; Sha256 = '9776fca62dfc84f312d5c1aff9791f6f3cf56d518a8eca4a3a8dca7a95ef8881' }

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
    $info.EnvironmentVariables['PGCLIENTENCODING'] = 'UTF8'
    $info.EnvironmentVariables['PGOPTIONS'] = '-c lc_messages=C'
    $p = [System.Diagnostics.Process]::Start($info)
    $o = $p.StandardOutput.ReadToEndAsync()
    $e = $p.StandardError.ReadToEndAsync()
    $p.WaitForExit()
    return @{ Code = $p.ExitCode; Sortie = $o.Result; Erreurs = $e.Result }
}

function Write-Fichier([string]$chemin, [string]$texte) {
    [System.IO.File]::WriteAllText($chemin, $texte.Replace("`r`n", "`n"), (New-Object System.Text.UTF8Encoding($false)))
}

function Get-Connexion([string]$base) {
    return @('-h', $serveur, '-p', "$Port", '-U', 'postgres', '-d', $base, '-X', '-q', '-A', '-t')
}

function Get-Connexions {
    # Les connexions des clients a la base (pg_stat_activity, backend_type 'client backend'), hors celle de ce
    # comptage : @(celles des roles d'essai dv_*, toutes) ; @(-1, -1) si psql echoue.
    $q = "SELECT pg_catalog.count(*) FILTER (WHERE pg_catalog.left(usename, 3) = 'dv_'), pg_catalog.count(*) FROM pg_catalog.pg_stat_activity WHERE backend_type = 'client backend' AND pid <> pg_catalog.pg_backend_pid()"
    $r = Start-Programme $psql ((Get-Connexion 'postgres') + @('-c', $q))
    if ($r.Code -ne 0) { return @(-1, -1) }
    $f = @($r.Sortie.Trim() -split '\|')
    if ($f.Count -ne 2) { return @(-1, -1) }
    return @([int]$f[0], [int]$f[1])
}

function Write-MarqueDuJournal([string]$marque) {
    # la base ecrit cette marque dans son journal (RAISE LOG).
    $r = Start-Programme $psql ((Get-Connexion 'postgres') + @('-c', (Get-RequeteDeMarque $marque)))
    if ($r.Code -ne 0) { Write-Host ('La marque du journal n''est pas ecrite : ' + $r.Erreurs.Trim()) }
}

$script:fuite = $false
function Write-Connexions([string]$suite, $avant) {
    # Apres une suite (son processus fini) : les connexions des roles d'essai reviennent a 0, 5 s au plus (la base rend
    # la place un instant apres la fermeture) ; au debut, il n'y en avait aucune. Sinon : ECHOUE.
    $apres = Get-Connexions
    $limite = [DateTime]::UtcNow.AddSeconds(5)
    while ($apres[0] -ne 0 -and [DateTime]::UtcNow -lt $limite) {
        Start-Sleep -Milliseconds 200
        $apres = Get-Connexions
    }
    $etat = 'REUSSI'
    if ($avant[0] -ne 0 -or $apres[0] -ne 0) {
        $etat = 'ECHOUE'
        $script:fuite = $true
    }
    $texte = "$suite : connexions des roles d'essai (dv_*) dans pg_stat_activity : " + $avant[0] + ' au debut, ' + $apres[0] + ' a la fin (le processus des essais fini) ; toutes celles des clients, hors celle du comptage : ' + $avant[1] + ' puis ' + $apres[1]
    Write-Host ('{0,-7} {1,-5} [{2}] {3}' -f $etat, 'CNX', 'base', $texte)
}

$script:ouverte = $false
function Write-Acces {
    # La base jetable ne laisse entrer personne sans mot de passe (essaye en superutilisateur, le fichier
    # du mot de passe retire a psql), aucune de ses regles d'acces n'est autre que SCRAM, et ce fichier n'est lisible que par
    # le compte qui lance les essais.
    $moi = [System.Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    $lecteurs = @(Get-LecteursDuMotDePasse)
    $autres = (Start-Programme $psql ((Get-Connexion 'postgres') + @('-c', "SELECT pg_catalog.count(*) FILTER (WHERE auth_method IS DISTINCT FROM 'scram-sha-256') || ' sur ' || pg_catalog.count(*) FROM pg_catalog.pg_hba_file_rules"))).Sortie.Trim()
    $fichier = $env:PGPASSFILE
    try {
        $env:PGPASSFILE = Join-Path $ici 'aucun-fichier'
        $sans = Start-Programme $psql ((Get-Connexion 'postgres') + @('-w', '-c', 'SELECT 1'))
    } finally {
        $env:PGPASSFILE = $fichier
    }
    $etat = 'REUSSI'
    if ($sans.Code -eq 0 -or -not $sans.Erreurs.Contains('no password supplied') -or $autres -cnotmatch '^0 sur [1-9]' -or $lecteurs.Count -ne 1 -or $lecteurs[0] -ne $moi) {
        $etat = 'ECHOUE'
        $script:ouverte = $true
    }
    Write-Host ('{0,-7} {1,-5} [{2}] {3}' -f $etat, 'ACCES', 'base', ("superutilisateur sans mot de passe : code " + $sans.Code + " ; regles d'acces qui ne demandent pas SCRAM : $autres ; comptes qui lisent le fichier du mot de passe : " + $lecteurs.Count + ', dont celui-ci : ' + ($lecteurs -contains $moi)))
}

function Test-Jar([string]$dossier, $jar, [string]$quoi) {
    # Rend le chemin du jar s'il est conforme ; sort en 3 s'il est absent, en 2 s'il differe.
    $chemin = Join-Path $dossier $jar.Nom
    if (-not (Test-Path -LiteralPath $chemin -PathType Leaf)) {
        Write-Host "SAUTE : $quoi absent ($chemin). Aucun essai joue, rien n'est supprime."
        exit 3
    }
    $taille = (Get-Item -LiteralPath $chemin).Length
    $empreinte = (Get-FileHash -LiteralPath $chemin -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($taille -ne $jar.Taille -or $empreinte -ne $jar.Sha256) {
        Write-Host "ECHEC : $chemin n'est pas le jar attendu (taille $taille, SHA-256 $empreinte). Rien n'est joue."
        exit 2
    }
    Write-Host ('{0} : {1}, {2} octets, SHA-256 {3} : conforme' -f $quoi, $jar.Nom, $taille, $empreinte)
    return $chemin
}

$nettoyage = @'
DROP DATABASE IF EXISTS dv_lecture WITH (FORCE);
DROP DATABASE IF EXISTS dv_lecture_l1 WITH (FORCE);
SELECT pg_catalog.format('REVOKE %I FROM %I GRANTED BY %I', g.rolname, m.rolname, d.rolname)
  FROM pg_catalog.pg_auth_members AS a
  JOIN pg_catalog.pg_roles AS g ON g.oid = a.roleid
  JOIN pg_catalog.pg_roles AS m ON m.oid = a.member
  JOIN pg_catalog.pg_roles AS d ON d.oid = a.grantor
  WHERE pg_catalog.left(g.rolname, 7) = 'dv_lec_' OR pg_catalog.left(m.rolname, 7) = 'dv_lec_'
\gexec
SELECT pg_catalog.format('DROP ROLE %I', rolname) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 7) = 'dv_lec_'
\gexec
'@

# Les bases d'abord : les droits du role applicatif disparaissent avec elles.
$nettoyageEcriture = @'
DROP DATABASE IF EXISTS dv_ecriture WITH (FORCE);
DROP DATABASE IF EXISTS dv_ecriture_s18c WITH (FORCE);
DROP DATABASE IF EXISTS dv_ecriture_s18e WITH (FORCE);
DROP DATABASE IF EXISTS dv_ecriture_valeurs WITH (FORCE);
SELECT pg_catalog.format('REVOKE %I FROM %I GRANTED BY %I', g.rolname, m.rolname, d.rolname)
  FROM pg_catalog.pg_auth_members AS a
  JOIN pg_catalog.pg_roles AS g ON g.oid = a.roleid
  JOIN pg_catalog.pg_roles AS m ON m.oid = a.member
  JOIN pg_catalog.pg_roles AS d ON d.oid = a.grantor
  WHERE pg_catalog.left(g.rolname, 7) = 'dv_ecr_' OR pg_catalog.left(m.rolname, 7) = 'dv_ecr_'
\gexec
SELECT pg_catalog.format('DROP ROLE %I', rolname) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 7) = 'dv_ecr_'
\gexec
'@

# ------------------------------------------------------------------ prerequis

# La garde commune : controle avant tout le reste, suppression seulement quand tout est la.
$nomTemoin = 'base-travail.temoin'
$ligneTemoin = 'Dossier de travail de hote\base\base.ps1 : supprime et recree a chaque passage des essais de l''etape 4.'
$garde = Join-Path $ici '..\..\garde-travail.ps1'
if (-not (Test-Path -LiteralPath $garde -PathType Leaf)) {
    Write-Host "ECHEC : la garde du dossier de travail est absente ($garde). Rien n'est supprime."
    exit 2
}
. $garde
# Le controle des connexions : ses fonctions, que leur banc joue sans base ni Java.
$controle = Join-Path $ici 'controle-53300.ps1'
if (-not (Test-Path -LiteralPath $controle -PathType Leaf)) {
    Write-Host "ECHEC : le controle des connexions est absent ($controle). Rien n'est supprime."
    exit 2
}
. $controle
$verdict = Test-DossierDeTravail -Racine $Racine -Travail $Travail -NomTemoin $nomTemoin -LigneTemoin $ligneTemoin -Qui 'essai de la base'
if ($null -ne $verdict.Refus) {
    Write-Host $verdict.Refus
    exit 2
}
$Travail = $verdict.Chemin

$cheminsMoteur = @()
foreach ($j in $jarsMoteur) { $cheminsMoteur += (Test-Jar $Moteur $j 'Moteur') }
$classpathMoteur = $cheminsMoteur -join ';'
$cheminPilote = Test-Jar $Pilote $jarPilote 'Pilote JDBC'

if (-not (Test-Path -LiteralPath (Join-Path $Racine 'out\langage\Main.class'))) {
    Write-Host "ECHEC : compilateur absent de $Racine\out. Lancer d'abord construire.ps1. Rien n'est joue."
    exit 2
}
if (-not (Test-Path -LiteralPath $psql -PathType Leaf)) {
    Write-Host "SAUTE : psql introuvable ($psql). Aucun essai joue, rien n'est supprime."
    exit 3
}
# La base et cinq de ses reglages, relus, les valeurs en vigueur (hors du depot) : la version ; max_connections,
# superuser_reserved_connections et reserved_connections, pour les places d'un role d'essai ; log_line_prefix (avec %e,
# le SQLSTATE est cherche aussi au journal) ; le fichier de configuration, pour dire ou les regler. Une ligne de sortie
# par SHOW, dans cet ordre (Get-PlacesDeLaBase les lit par leur rang).
$acces = Join-Path $ici '..\..\base-jetable\acces.ps1'
. $acces
$refus = Set-AccesALaBase $Bin
if ($refus -ne '') {
    Write-Host "ECHEC : $refus Rien n'est joue."
    exit 2
}
$essai = Start-Programme $psql ((Get-Connexion 'postgres') + @('-c', 'SHOW server_version', '-c', 'SHOW max_connections', '-c', 'SHOW log_line_prefix', '-c', 'SHOW config_file', '-c', 'SHOW superuser_reserved_connections', '-c', 'SHOW reserved_connections'))
if ($essai.Code -ne 0) {
    Write-Host "SAUTE : la base $serveur`:$Port ne repond pas (outils\postgresql-18.7\demarrer.ps1 la demarre). Aucun essai joue, rien n'est supprime."
    Write-Host ('  ' + $essai.Erreurs.Trim())
    exit 3
}
$reglages = @($essai.Sortie -split "`r?`n")
$places = Get-PlacesDeLaBase $reglages $ConnexionsMin
$prefixe = ''
if ($reglages.Count -ge 3) { $prefixe = $reglages[2] }
$avecEtat = $prefixe.Contains('%e')
$fichierDeConfiguration = ''
if ($reglages.Count -ge 4) { $fichierDeConfiguration = $reglages[3].Trim() }
$dePrefixe = "log_line_prefix '" + $prefixe + "' (sans %e : les refus faute de place cherches par leur texte anglais seulement, lc_messages = C)"
if ($avecEtat) { $dePrefixe = "log_line_prefix '" + $prefixe + "' (avec %e : le SQLSTATE 53300 cherche aussi)" }
Write-Host ('Base : PostgreSQL ' + $reglages[0].Trim() + " sur $serveur`:$Port ; " + $places.Texte + ' ; ' + $dePrefixe)
if ($places.Refus -ne '') {
    Write-Host ('ECHEC : ' + $places.Refus + ' (la marge des connexions). Le regler hors du depot, dans le fichier de configuration de la base (' + $fichierDeConfiguration + ' ; pour la base jetable du projet : outils\postgresql-18.7\donnees\postgresql.conf, sa derniere ligne max_connections, 50), puis outils\postgresql-18.7\arreter.ps1 et demarrer.ps1. Aucun essai joue, rien n''est supprime.')
    exit 2
}
Write-Acces
# Le journal de la base : sa taille d'ici, d'ou il est relu a la fin (les refus faute de place, SQLSTATE 53300), et ses
# premiers octets, relus a la fin.
$debutDuJournal = Get-DebutDuJournal $JournalDeLaBase
$marqueDuDebut = New-MarqueDuJournal 'debut'
$marqueDeLaFin = New-MarqueDuJournal 'fin'
Write-MarqueDuJournal $marqueDuDebut

# Le dossier de travail, controle plus haut : supprime, puis recree avec son temoin.
if (Test-Path -LiteralPath $Travail) { Remove-Item -LiteralPath $Travail -Recurse -Force }
New-Item -ItemType Directory -Path $Travail | Out-Null
[System.IO.File]::WriteAllText((Join-Path $Travail $nomTemoin), $ligneTemoin + "`r`n")
$module = Join-Path $Travail 'module'
$classes = Join-Path $Travail 'classes'
$essais = Join-Path $Travail 'essais'
New-Item -ItemType Directory -Path $classes | Out-Null

# ------------------------------------------------------------------ le module, la base, le schema

# Le Java du projet (java-du-projet.ps1, a la racine) : appele ici, juste avant le premier java, apres les controles.
. (Join-Path $ici '..\..\java-du-projet.ps1')
Set-JavaDuProjet -Racine $Racine
$source = Join-Path $Racine 'exemples\base\notes-lecture.lg'
$r = Start-Programme 'java' @('-cp', (Join-Path $Racine 'out'), 'langage.Main', 'compiler', $source, '--sortie', $module, '--role', 'dv_lec_app')
if ($r.Code -ne 0) {
    Write-Host "ECHEC : compilation refusee pour $source (code $($r.Code)). Rien n'est joue."
    Write-Host $r.Erreurs
    exit 2
}
Write-Host "Module : $source compile dans $module (role applicatif dv_lec_app)"

$fichierDebut = Join-Path $Travail 'debut.sql'
Write-Fichier $fichierDebut ($nettoyage + "`nCREATE DATABASE dv_lecture;`n")
$debut = Start-Programme $psql ((Get-Connexion 'postgres') + @('-v', 'ON_ERROR_STOP=1', '-f', $fichierDebut))
$installation = $null
if ($debut.Code -eq 0) {
    $installation = Start-Programme $psql ((Get-Connexion 'dv_lecture') + @('-v', 'ON_ERROR_STOP=1', '-f', (Join-Path $module 'schema.sql')))
}

# ------------------------------------------------------------------ les essais

$jeu = $null
if ($debut.Code -ne 0) {
    Write-Host "ECHEC : nettoyage ou creation de dv_lecture refuses (code $($debut.Code))."
    Write-Host $debut.Erreurs
} elseif ($installation.Code -ne 0) {
    Write-Host "ECHEC : installation du schema refusee (psql -v ON_ERROR_STOP=1 -f schema.sql : code $($installation.Code))."
    Write-Host $installation.Erreurs
} else {
    Write-Host 'Schema : installe dans dv_lecture par psql -v ON_ERROR_STOP=1 -f schema.sql (code 0)'
    $javac = Start-Programme 'javac' @('--release', '17', '-encoding', 'UTF-8', '-Xlint:all', '-Werror', '-cp', $classpathMoteur, '-d', $classes,
        (Join-Path $hoteDir 'Hote.java'), (Join-Path $hoteDir 'Base.java'), (Join-Path $hoteDir 'Sessions.java'), (Join-Path $hoteDir 'Etat.java'),
        (Join-Path $hoteDir 'Empreintes.java'), (Join-Path $hoteDir 'Attentes.java'), (Join-Path $ici 'Jetable.java'), (Join-Path $ici 'EssaisBase.java'))
    if ($javac.Code -ne 0) {
        Write-Host 'ECHEC : Hote.java, Base.java ou EssaisBase.java ne compile pas.'
        Write-Host $javac.Erreurs
    } else {
        Write-Host ''
        $avant = Get-Connexions
        $jeu = Start-Programme 'java' @('-Xmx256m', '-cp', ($classes + ';' + $classpathMoteur + ';' + $cheminPilote), 'EssaisBase', $Racine, $module, $essais, $psql, "$Port")
        Write-Host $jeu.Sortie.TrimEnd()
        if ($jeu.Erreurs.Trim() -ne '') { Write-Host $jeu.Erreurs.TrimEnd() }
        Write-Connexions 'EssaisBase' $avant
    }
}


Write-Host ''
$ecriture = Join-Path $Travail 'ecriture'
$modulesEcriture = @(
    @{ Source = (Join-Path $Racine 'exemples\base\notes-ecriture.lg'); Sortie = (Join-Path $ecriture 'notes'); Base = 'dv_ecriture' },
    @{ Source = (Join-Path $ici 'ecriture-au-nom.lg'); Sortie = (Join-Path $ecriture 'au-nom'); Base = '' },
    @{ Source = (Join-Path $Racine 'compilateur\tests\sources\admins.lg'); Sortie = (Join-Path $ecriture 's18c'); Base = 'dv_ecriture_s18c' },
    @{ Source = (Join-Path $ici 's18e.lg'); Sortie = (Join-Path $ecriture 's18e'); Base = 'dv_ecriture_s18e' },
    @{ Source = (Join-Path $ici 'valeurs.lg'); Sortie = (Join-Path $ecriture 'valeurs'); Base = 'dv_ecriture_valeurs' }
)
$jeuEcriture = $null
$pret = $true
foreach ($m in $modulesEcriture) {
    $r = Start-Programme 'java' @('-cp', (Join-Path $Racine 'out'), 'langage.Main', 'compiler', $m.Source, '--sortie', $m.Sortie, '--role', 'dv_ecr_app')
    if ($r.Code -ne 0) {
        Write-Host "ECHEC : compilation refusee pour $($m.Source) (code $($r.Code)). Rien n'est joue pour les ecritures."
        Write-Host $r.Erreurs
        $pret = $false
        break
    }
    Write-Host "Module : $($m.Source) compile dans $($m.Sortie) (role applicatif dv_ecr_app)"
}
if ($pret) {
    $fichierEcriture = Join-Path $Travail 'debut-ecriture.sql'
    Write-Fichier $fichierEcriture ($nettoyageEcriture + "`nCREATE DATABASE dv_ecriture;`nCREATE DATABASE dv_ecriture_s18c;`nCREATE DATABASE dv_ecriture_s18e;`nCREATE DATABASE dv_ecriture_valeurs;`n")
    $debutEcriture = Start-Programme $psql ((Get-Connexion 'postgres') + @('-v', 'ON_ERROR_STOP=1', '-f', $fichierEcriture))
    if ($debutEcriture.Code -ne 0) {
        Write-Host "ECHEC : nettoyage ou creation des bases dv_ecriture* refuses (code $($debutEcriture.Code))."
        Write-Host $debutEcriture.Erreurs
        $pret = $false
    }
}
if ($pret) {
    # Les quatre schemas, avant que les essais creent leurs roles de connexion (l'installation controle les membres du
    # role applicatif).
    foreach ($m in $modulesEcriture) {
        if ($m.Base -eq '') { continue }
        $r = Start-Programme $psql ((Get-Connexion $m.Base) + @('-v', 'ON_ERROR_STOP=1', '-f', (Join-Path $m.Sortie 'schema.sql')))
        if ($r.Code -ne 0) {
            Write-Host "ECHEC : installation du schema de $($m.Sortie) dans $($m.Base) refusee (psql -v ON_ERROR_STOP=1 -f schema.sql : code $($r.Code))."
            Write-Host $r.Erreurs
            $pret = $false
            break
        }
        Write-Host "Schema : installe dans $($m.Base) par psql -v ON_ERROR_STOP=1 -f schema.sql (code 0)"
    }
}
if ($pret) {
    $classesEcriture = Join-Path $Travail 'classes-ecriture'
    New-Item -ItemType Directory -Path $classesEcriture | Out-Null
    $javac = Start-Programme 'javac' @('--release', '17', '-encoding', 'UTF-8', '-Xlint:all', '-Werror', '-cp', $classpathMoteur, '-d', $classesEcriture,
        (Join-Path $hoteDir 'Hote.java'), (Join-Path $hoteDir 'Base.java'), (Join-Path $hoteDir 'Sessions.java'), (Join-Path $hoteDir 'Etat.java'),
        (Join-Path $hoteDir 'Empreintes.java'), (Join-Path $hoteDir 'Attentes.java'), (Join-Path $ici 'Jetable.java'), (Join-Path $ici 'EssaisEcriture.java'))
    if ($javac.Code -ne 0) {
        Write-Host 'ECHEC : Hote.java, Base.java ou EssaisEcriture.java ne compile pas.'
        Write-Host $javac.Erreurs
    } else {
        Write-Host ''
        $avant = Get-Connexions
        $jeuEcriture = Start-Programme 'java' @('-Xmx256m', '-cp', ($classesEcriture + ';' + $classpathMoteur + ';' + $cheminPilote), 'EssaisEcriture', $Racine, (Join-Path $ecriture 'essais'), $psql, "$Port",
            $modulesEcriture[0].Sortie, $modulesEcriture[1].Sortie, $modulesEcriture[2].Sortie, $modulesEcriture[3].Sortie,
            $modulesEcriture[4].Sortie)
        Write-Host $jeuEcriture.Sortie.TrimEnd()
        if ($jeuEcriture.Erreurs.Trim() -ne '') { Write-Host $jeuEcriture.Erreurs.TrimEnd() }
        Write-Connexions 'EssaisEcriture' $avant
    }
}


# exemples\base\notes-badge.lg, compile avec le role applicatif dv_bdg_app (le role du badge : dv_bdg_app_badge),
# installe dans la base dv_badge ; hote\base\EssaisComptes.java cree ses roles de connexion dv_bdg_web, dv_bdg_cle et
# dv_bdg_deux, et les donnees par l'hote lui-meme. dv_badge_vide : la base vide ou EssaisBadgeHttp joue la commande
# `Hote regles`, qui n'y laisse rien. Nettoyage : ces deux bases, puis les roles dv_bdg_*, rien d'autre.
$nettoyageBadge = @'
DROP DATABASE IF EXISTS dv_badge WITH (FORCE);
DROP DATABASE IF EXISTS dv_badge_vide WITH (FORCE);
SELECT pg_catalog.format('REVOKE %I FROM %I GRANTED BY %I', g.rolname, m.rolname, d.rolname)
  FROM pg_catalog.pg_auth_members AS a
  JOIN pg_catalog.pg_roles AS g ON g.oid = a.roleid
  JOIN pg_catalog.pg_roles AS m ON m.oid = a.member
  JOIN pg_catalog.pg_roles AS d ON d.oid = a.grantor
  WHERE pg_catalog.left(g.rolname, 7) = 'dv_bdg_' OR pg_catalog.left(m.rolname, 7) = 'dv_bdg_'
\gexec
SELECT pg_catalog.format('DROP ROLE %I', rolname) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 7) = 'dv_bdg_'
\gexec
'@
Write-Host ''
$badge = Join-Path $Travail 'badge'
$moduleBadge = Join-Path $badge 'module'
$sourceBadge = Join-Path $Racine 'exemples\base\notes-badge.lg'
$jeuBadge = $null
$jeuBadgeHttp = $null
$r = Start-Programme 'java' @('-cp', (Join-Path $Racine 'out'), 'langage.Main', 'compiler', $sourceBadge, '--sortie', $moduleBadge, '--role', 'dv_bdg_app')
if ($r.Code -ne 0) {
    Write-Host "ECHEC : compilation refusee pour $sourceBadge (code $($r.Code)). Rien n'est joue pour les comptes."
    Write-Host $r.Erreurs
} else {
    Write-Host "Module : $sourceBadge compile dans $moduleBadge (role applicatif dv_bdg_app)"
    # Pour SV16 (campagne 2) : les memes tables et le meme badge (donc la meme base), leurs routes remplacees par une
    # route qui calcule ; compile sans --http, puis avec. Un refus se voit : EssaisBadgeHttp ne trouve pas son module.
    $texteBadge = [IO.File]::ReadAllText($sourceBadge).Replace("`r`n", "`n")
    $sourceCalcule = Join-Path $Travail 'badge-calcule.lg'
    Write-Fichier $sourceCalcule ($texteBadge.Substring(0, $texteBadge.IndexOf("`nroute ")) + "`nroute GET /double (n: Int<0..10>) -> Int<0..20> {`n  return n + n`n}`n")
    # le meme source avec --http, ses lectures servies page par page (EssaisLectures) ; le meme schema.sql.
    $moduleBadgeHttp = Join-Path $badge 'module-http'
    $c = Start-Programme 'java' @('-cp', (Join-Path $Racine 'out'), 'langage.Main', 'compiler', $sourceBadge, '--role', 'dv_bdg_app', '--sortie', $moduleBadgeHttp, '--http')
    if ($c.Code -ne 0) { Write-Host "ECHEC : compilation refusee pour $sourceBadge avec --http (code $($c.Code))."; Write-Host $c.Erreurs }
    $moduleCalcule = Join-Path $badge 'calcule'
    $moduleCalculeHttp = Join-Path $badge 'calcule-http'
    foreach ($o in @(@($moduleCalcule), @($moduleCalculeHttp, '--http'))) {
        $c = Start-Programme 'java' (@('-cp', (Join-Path $Racine 'out'), 'langage.Main', 'compiler', $sourceCalcule, '--role', 'dv_bdg_app', '--sortie') + $o)
        if ($c.Code -ne 0) { Write-Host "ECHEC : compilation refusee pour $sourceCalcule (code $($c.Code))."; Write-Host $c.Erreurs }
    }
    $fichierBadge = Join-Path $Travail 'debut-badge.sql'
    Write-Fichier $fichierBadge ($nettoyageBadge + "`nCREATE DATABASE dv_badge;`nCREATE DATABASE dv_badge_vide;`n")
    $debutBadge = Start-Programme $psql ((Get-Connexion 'postgres') + @('-v', 'ON_ERROR_STOP=1', '-f', $fichierBadge))
    $installationBadge = $null
    if ($debutBadge.Code -eq 0) {
        $installationBadge = Start-Programme $psql ((Get-Connexion 'dv_badge') + @('-v', 'ON_ERROR_STOP=1', '-f', (Join-Path $moduleBadge 'schema.sql')))
    }
    if ($debutBadge.Code -ne 0) {
        Write-Host "ECHEC : nettoyage ou creation de dv_badge refuses (code $($debutBadge.Code))."
        Write-Host $debutBadge.Erreurs
    } elseif ($installationBadge.Code -ne 0) {
        Write-Host "ECHEC : installation du schema du badge refusee (psql -v ON_ERROR_STOP=1 -f schema.sql : code $($installationBadge.Code))."
        Write-Host $installationBadge.Erreurs
    } else {
        Write-Host 'Schema : installe dans dv_badge par psql -v ON_ERROR_STOP=1 -f schema.sql (code 0)'
        $classesBadge = Join-Path $Travail 'classes-badge'
        New-Item -ItemType Directory -Path $classesBadge | Out-Null
        $javac = Start-Programme 'javac' @('--release', '17', '-encoding', 'UTF-8', '-Xlint:all', '-Werror', '-cp', $classpathMoteur, '-d', $classesBadge,
            (Join-Path $hoteDir 'Hote.java'), (Join-Path $hoteDir 'Base.java'), (Join-Path $hoteDir 'Sessions.java'), (Join-Path $hoteDir 'Etat.java'),
            (Join-Path $hoteDir 'Empreintes.java'), (Join-Path $hoteDir 'Attentes.java'), (Join-Path $ici 'Jetable.java'), (Join-Path $ici 'EssaisComptes.java'))
        if ($javac.Code -ne 0) {
            Write-Host 'ECHEC : Hote.java, Base.java, Sessions.java, Etat.java, Empreintes.java ou EssaisComptes.java ne compile pas.'
            Write-Host $javac.Erreurs
        } else {
            Write-Host ''
            $avant = Get-Connexions
            $jeuBadge = Start-Programme 'java' @('-Xmx256m', '-cp', ($classesBadge + ';' + $classpathMoteur + ';' + $cheminPilote), 'EssaisComptes', $Racine, (Join-Path $badge 'essais'), "$Port", $moduleBadge)
            Write-Host $jeuBadge.Sortie.TrimEnd()
            if ($jeuBadge.Erreurs.Trim() -ne '') { Write-Host $jeuBadge.Erreurs.TrimEnd() }
            Write-Connexions 'EssaisComptes' $avant
        }
        $classesHttp = Join-Path $Travail 'classes-badge-http'
        New-Item -ItemType Directory -Path $classesHttp | Out-Null
        $javac = Start-Programme 'javac' @('--release', '17', '-encoding', 'UTF-8', '-Xlint:all', '-Werror', '-cp', $classpathMoteur, '-d', $classesHttp,
            (Join-Path $hoteDir 'Hote.java'), (Join-Path $hoteDir 'Base.java'), (Join-Path $hoteDir 'Sessions.java'), (Join-Path $hoteDir 'Etat.java'),
            (Join-Path $hoteDir 'Empreintes.java'), (Join-Path $hoteDir 'Attentes.java'), (Join-Path $hoteDir 'Serveur.java'), (Join-Path $hoteDir 'Vitrine.java'), (Join-Path $hoteDir 'Catalogue.java'), (Join-Path $hoteDir 'Inscriptions.java'), (Join-Path $ici 'EssaisEcriture.java'),
            (Join-Path $ici 'Jetable.java'), (Join-Path $ici 'EssaisBadgeHttp.java'), (Join-Path $ici 'EssaisLectures.java'), (Join-Path $ici 'EssaisFils.java'),
            (Join-Path $hoteDir 'EssaisVerrous.java'))
        if ($javac.Code -ne 0) {
            Write-Host 'ECHEC : Hote.java, Serveur.java, EssaisEcriture.java, EssaisBadgeHttp.java, EssaisLectures.java, EssaisFils.java ou EssaisVerrous.java ne compile pas.'
            Write-Host $javac.Erreurs
        } else {
            Write-Host ''
            $avant = Get-Connexions
            $jeuBadgeHttp = Start-Programme 'java' @('-Xmx256m', '-cp', ($classesHttp + ';' + $classpathMoteur + ';' + $cheminPilote), 'EssaisBadgeHttp', $Racine, (Join-Path $badge 'essais-http'), "$Port", $moduleBadge, $module, $moduleCalcule, $moduleCalculeHttp, $moduleBadgeHttp)
            Write-Host $jeuBadgeHttp.Sortie.TrimEnd()
            if ($jeuBadgeHttp.Erreurs.Trim() -ne '') { Write-Host $jeuBadgeHttp.Erreurs.TrimEnd() }
            Write-Connexions 'EssaisBadgeHttp' $avant
        }
    }
}


# notes-badge.lg encore, avec --http et le role applicatif dv_etat_app : sa base a lui, dv_etat, pour ne pas ajouter ses
# connexions a celles d'EssaisBadgeHttp (47 places). dv_etat_vide : la commande `Hote regles`.
$nettoyageEtat = @'
DROP DATABASE IF EXISTS dv_etat WITH (FORCE);
DROP DATABASE IF EXISTS dv_etat_vide WITH (FORCE);
DROP DATABASE IF EXISTS dv_etat_gros WITH (FORCE);
SELECT pg_catalog.format('DROP ROLE %I', rolname) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 8) = 'dv_etat_'
\gexec
'@
Write-Host ''
$jeuEtat = $null
$moduleEtat = Join-Path $Travail 'etat-module'
$moduleGros = Join-Path $Travail 'etat-gros'
$classesEtat = Join-Path $Travail 'classes-etat'
New-Item -ItemType Directory -Path $classesEtat | Out-Null
$fichierEtat = Join-Path $Travail 'debut-etat.sql'
Write-Fichier $fichierEtat ($nettoyageEtat + "`nCREATE DATABASE dv_etat;`nCREATE DATABASE dv_etat_vide;`nCREATE DATABASE dv_etat_gros;`n")
$etapes = @(
    @('java', @('-cp', (Join-Path $Racine 'out'), 'langage.Main', 'compiler', $sourceBadge, '--role', 'dv_etat_app', '--sortie', $moduleEtat, '--http')),
    @($psql, ((Get-Connexion 'postgres') + @('-v', 'ON_ERROR_STOP=1', '-f', $fichierEtat))),
    @($psql, ((Get-Connexion 'dv_etat') + @('-v', 'ON_ERROR_STOP=1', '-f', (Join-Path $moduleEtat 'schema.sql')))),
    @('java', @('-cp', (Join-Path $Racine 'out'), 'langage.Main', 'compiler', (Join-Path $ici 'gros-corps.lg'), '--role', 'dv_etat_app', '--sortie', $moduleGros, '--http')),
    @($psql, ((Get-Connexion 'dv_etat_gros') + @('-v', 'ON_ERROR_STOP=1', '-f', (Join-Path $moduleGros 'schema.sql')))),
    @('javac', @('--release', '17', '-encoding', 'UTF-8', '-Xlint:all', '-Werror', '-cp', $classpathMoteur, '-d', $classesEtat,
        (Join-Path $hoteDir 'Hote.java'), (Join-Path $hoteDir 'Base.java'), (Join-Path $hoteDir 'Sessions.java'), (Join-Path $hoteDir 'Etat.java'),
        (Join-Path $hoteDir 'Empreintes.java'), (Join-Path $hoteDir 'Attentes.java'), (Join-Path $hoteDir 'Serveur.java'),
        (Join-Path $hoteDir 'Vitrine.java'), (Join-Path $hoteDir 'Catalogue.java'), (Join-Path $hoteDir 'Inscriptions.java'), (Join-Path $hoteDir 'EssaisVerrous.java'),
        (Join-Path $ici 'EssaisEcriture.java'), (Join-Path $ici 'Jetable.java'), (Join-Path $ici 'EssaisBadgeHttp.java'), (Join-Path $ici 'EssaisLectures.java'),
        (Join-Path $ici 'EssaisFils.java'), (Join-Path $ici 'EssaisReprise.java'), (Join-Path $ici 'EssaisEtat.java'))))
$pretEtat = $true
foreach ($e in $etapes) {
    $r = Start-Programme $e[0] $e[1]
    if ($r.Code -ne 0) {
        Write-Host "ECHEC : les essais de l'etat partage ne se preparent pas ($($e[0]), code $($r.Code))."
        Write-Host $r.Erreurs
        $pretEtat = $false
        break
    }
}
if ($pretEtat) {
    $avant = Get-Connexions
    $jeuEtat = Start-Programme 'java' @('-Xmx256m', '-cp', ($classesEtat + ';' + $classpathMoteur + ';' + $cheminPilote), 'EssaisEtat', (Join-Path $Travail 'etat-essais'), "$Port", $moduleEtat, $moduleGros)
    Write-Host $jeuEtat.Sortie.TrimEnd()
    if ($jeuEtat.Erreurs.Trim() -ne '') { Write-Host $jeuEtat.Erreurs.TrimEnd() }
    Write-Connexions 'EssaisEtat' $avant
}


# exemples\unisson\critiques.lg, avec --http et le role applicatif dv_uni_app : sa base a lui, dv_uni, ou hote\chargement.sql
# cree le role de chargement du catalogue. dv_uni_vide : la commande `Hote regles`, et une installation refusee.
$nettoyageUnisson = @'
DROP DATABASE IF EXISTS dv_uni WITH (FORCE);
DROP DATABASE IF EXISTS dv_uni_vide WITH (FORCE);
SELECT pg_catalog.format('DROP ROLE %I', rolname) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 7) = 'dv_uni_'
\gexec
'@
Write-Host ''
$jeuUnisson = $null
$moduleUnisson = Join-Path $Travail 'unisson-module'
$classesUnisson = Join-Path $Travail 'classes-unisson'
New-Item -ItemType Directory -Path $classesUnisson | Out-Null
$fichierUnisson = Join-Path $Travail 'debut-unisson.sql'
Write-Fichier $fichierUnisson ($nettoyageUnisson + "`nCREATE DATABASE dv_uni;`nCREATE DATABASE dv_uni_vide;`n")
$etapes = @(
    @('java', @('-cp', (Join-Path $Racine 'out'), 'langage.Main', 'compiler', (Join-Path $Racine 'exemples\unisson\critiques.lg'), '--role', 'dv_uni_app', '--sortie', $moduleUnisson, '--http')),
    @($psql, ((Get-Connexion 'postgres') + @('-v', 'ON_ERROR_STOP=1', '-f', $fichierUnisson))),
    @($psql, ((Get-Connexion 'dv_uni') + @('-v', 'ON_ERROR_STOP=1', '-f', (Join-Path $moduleUnisson 'schema.sql')))),
    @($psql, ((Get-Connexion 'dv_uni') + @('-v', 'ON_ERROR_STOP=1', '-v', 'chargeur=dv_uni_chargeur', '-v', 'tableau=Oeuvre', '-f', (Join-Path $hoteDir 'chargement.sql')))),
    @('javac', @('--release', '17', '-encoding', 'UTF-8', '-Xlint:all', '-Werror', '-cp', $classpathMoteur, '-d', $classesUnisson,
        (Join-Path $hoteDir 'Hote.java'), (Join-Path $hoteDir 'Base.java'), (Join-Path $hoteDir 'Sessions.java'), (Join-Path $hoteDir 'Etat.java'),
        (Join-Path $hoteDir 'Empreintes.java'), (Join-Path $hoteDir 'Attentes.java'), (Join-Path $hoteDir 'Serveur.java'),
        (Join-Path $hoteDir 'Vitrine.java'), (Join-Path $hoteDir 'Catalogue.java'), (Join-Path $hoteDir 'Inscriptions.java'), (Join-Path $hoteDir 'EssaisVerrous.java'),
        (Join-Path $ici 'EssaisEcriture.java'), (Join-Path $ici 'Jetable.java'), (Join-Path $ici 'EssaisBadgeHttp.java'), (Join-Path $ici 'EssaisLectures.java'),
        (Join-Path $ici 'EssaisFils.java'), (Join-Path $ici 'EssaisCouts.java'), (Join-Path $ici 'EssaisUnissonBase.java'))))
$pretUnisson = $true
foreach ($e in $etapes) {
    $r = Start-Programme $e[0] $e[1]
    if ($r.Code -ne 0) {
        Write-Host "ECHEC : les essais d'Unisson ne se preparent pas ($($e[0]), code $($r.Code))."
        Write-Host $r.Erreurs
        $pretUnisson = $false
        break
    }
}
if ($pretUnisson) {
    $avant = Get-Connexions
    $jeuUnisson = Start-Programme 'java' @('-Xmx256m', '-cp', ($classesUnisson + ';' + $classpathMoteur + ';' + $cheminPilote), 'EssaisUnissonBase', "$Port", $moduleUnisson)
    Write-Host $jeuUnisson.Sortie.TrimEnd()
    if ($jeuUnisson.Erreurs.Trim() -ne '') { Write-Host $jeuUnisson.Erreurs.TrimEnd() }
    Write-Connexions 'EssaisUnissonBase' $avant
}

# ------------------------------------------------------------------ AC06 : les schemas de programmes tires

# Les programmes de l'accord prennent souvent des mots du SQL pour noms (select, from, order, user_, all...), et leurs
# schema.sql n'etaient installes sur aucune base. $nombreDeSchemas schemas a graine fixe : chacun s'installe tel qu'il
# est ecrit (son dernier COMMIT seul devient un compte de ses tables, puis ROLLBACK) dans la base vide dv_schemas, avec
# le role applicatif dv_sch_app, que l'annulation retire aussi. Le schema se controle lui-meme avant sa fin (droits,
# politiques, proprietaires) : une installation qui va au bout a passe ces controles. Un refus arrete psql et rend la
# ligne ECHOUE, avec le fichier et la ligne du refus.
$nettoyageSchemas = @'
DROP DATABASE IF EXISTS dv_schemas WITH (FORCE);
SELECT pg_catalog.format('DROP ROLE %I', rolname) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 7) = 'dv_sch_'
\gexec
'@
$nombreDeSchemas = 40
$etatAC06 = 'ECHOUE'
$texteAC06 = 'non joue'
$schemas = Join-Path $Travail 'schemas'
$classesAccord = Join-Path $Travail 'classes-accord'
New-Item -ItemType Directory -Path $schemas, $classesAccord | Out-Null
$outEtMoteur = (Join-Path $Racine 'out') + ';' + $classes + ';' + $classpathMoteur
$javac = Start-Programme 'javac' @('--release', '17', '-encoding', 'UTF-8', '-Xlint:all', '-Werror', '-cp', $outEtMoteur, '-d', $classesAccord,
    (Join-Path $hoteDir 'accord\EssaisAccord.java'))
$ecrits = $null
if ($javac.Code -eq 0) {
    $ecrits = Start-Programme 'java' @('-Xmx256m', '-cp', ($classesAccord + ';' + $outEtMoteur), 'EssaisAccord', '--schemas', $schemas, "$nombreDeSchemas", 'dv_sch_app')
}
if ($null -eq $ecrits -or $ecrits.Code -ne 0) {
    $texteAC06 = 'les schemas ne sont pas ecrits : ' + $javac.Erreurs.Trim() + $(if ($null -ne $ecrits) { $ecrits.Erreurs.Trim() })
} else {
    $installes = @()
    foreach ($f in @(Get-ChildItem -LiteralPath $schemas -Filter 's-*.sql' | Sort-Object Name)) {
        $texte = [System.IO.File]::ReadAllText($f.FullName)
        $fin = "`nCOMMIT;`n"
        # Le COMMIT du schema est sa derniere ligne, et le seul : sinon la transaction ne serait pas annulee, rien n'est joue.
        if (-not $texte.EndsWith($fin) -or $texte.IndexOf($fin) -ne $texte.Length - $fin.Length) { continue }
        $annule = Join-Path $schemas ('a-' + $f.Name)
        Write-Fichier $annule ($texte.Substring(0, $texte.Length - $fin.Length) + "`nSELECT 'tables ' || pg_catalog.count(*) FROM pg_catalog.pg_tables WHERE schemaname = 'public';`nROLLBACK;`n")
        $installes += @('-f', $annule)
    }
    $fichierSchemas = Join-Path $Travail 'debut-schemas.sql'
    Write-Fichier $fichierSchemas ($nettoyageSchemas + "`nCREATE DATABASE dv_schemas;`n")
    $debutSchemas = Start-Programme $psql ((Get-Connexion 'postgres') + @('-v', 'ON_ERROR_STOP=1', '-f', $fichierSchemas))
    if ($debutSchemas.Code -ne 0) {
        $texteAC06 = 'la base dv_schemas n''est pas creee : ' + $debutSchemas.Erreurs.Trim()
    } else {
        $reste = @('-c', "SELECT 'restent ' || pg_catalog.count(*) FROM pg_catalog.pg_tables WHERE schemaname = 'public'")
        $pose = Start-Programme $psql ((Get-Connexion 'dv_schemas') + @('-v', 'ON_ERROR_STOP=1') + $installes + $reste)
        $comptes = @([regex]::Matches($pose.Sortie, '(?m)^tables ([0-9]+)\r?$') | ForEach-Object { [int]$_.Groups[1].Value })
        $tables = 0
        $comptes | ForEach-Object { $tables += $_ }
        # Aucun schema sans table ; rien ne reste apres les annulations.
        if ($pose.Code -eq 0 -and $comptes.Count -eq $nombreDeSchemas -and $comptes -notcontains 0 -and $pose.Sortie -match '(?m)^restent 0\r?$') { $etatAC06 = 'REUSSI' }
        $texteAC06 = "$($comptes.Count) schemas de programmes tires sur $nombreDeSchemas installes, chacun dans une transaction annulee : $tables tables en tout, aucune ne reste"
        if ($etatAC06 -ne 'REUSSI') { $texteAC06 += ' ; code ' + $pose.Code + ' : ' + $pose.Erreurs.Trim() }
    }
}
Write-Host ''
Write-Host ('{0,-7} {1,-5} [{2}] {3}' -f $etatAC06, 'AC06', 'base', $texteAC06)

# ------------------------------------------------------------------ le nettoyage, toujours

$fichierFin = Join-Path $Travail 'fin.sql'
Write-Fichier $fichierFin ($nettoyage + "`n" + $nettoyageEcriture + "`n" + $nettoyageBadge + "`n" + $nettoyageEtat + "`n" + $nettoyageUnisson + "`n" + $nettoyageSchemas + "`n" + @'
SELECT 'roles dv_lec_ restants : ' || pg_catalog.count(*) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 7) = 'dv_lec_';
SELECT 'bases dv_lecture* restantes : ' || pg_catalog.count(*) FROM pg_catalog.pg_database WHERE pg_catalog.left(datname, 10) = 'dv_lecture';
SELECT 'roles dv_ecr_ restants : ' || pg_catalog.count(*) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 7) = 'dv_ecr_';
SELECT 'bases dv_ecriture* restantes : ' || pg_catalog.count(*) FROM pg_catalog.pg_database WHERE pg_catalog.left(datname, 11) = 'dv_ecriture';
SELECT 'roles dv_bdg_ restants : ' || pg_catalog.count(*) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 7) = 'dv_bdg_';
SELECT 'bases dv_badge* restantes : ' || pg_catalog.count(*) FROM pg_catalog.pg_database WHERE pg_catalog.left(datname, 8) = 'dv_badge';
SELECT 'roles dv_sch_ restants : ' || pg_catalog.count(*) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 7) = 'dv_sch_';
SELECT 'roles dv_etat_ restants : ' || pg_catalog.count(*) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 8) = 'dv_etat_';
SELECT 'bases dv_etat* restantes : ' || pg_catalog.count(*) FROM pg_catalog.pg_database WHERE datname IN ('dv_etat', 'dv_etat_vide', 'dv_etat_gros');
SELECT 'roles dv_uni_ restants : ' || pg_catalog.count(*) FROM pg_catalog.pg_roles WHERE pg_catalog.left(rolname, 7) = 'dv_uni_';
SELECT 'bases dv_uni* restantes : ' || pg_catalog.count(*) FROM pg_catalog.pg_database WHERE pg_catalog.left(datname, 6) = 'dv_uni';
SELECT 'bases dv_schemas restantes : ' || pg_catalog.count(*) FROM pg_catalog.pg_database WHERE datname = 'dv_schemas';
'@)
$fin = Start-Programme $psql ((Get-Connexion 'postgres') + @('-f', $fichierFin))
$restes = ($fin.Sortie -split "`r?`n" | Where-Object { $_ -match 'restant' }) -join ', '
$propre = ($fin.Code -eq 0 -and $restes -match 'roles dv_lec_ restants : 0' -and $restes -match 'bases dv_lecture\* restantes : 0' -and
    $restes -match 'roles dv_ecr_ restants : 0' -and $restes -match 'bases dv_ecriture\* restantes : 0' -and
    $restes -match 'roles dv_bdg_ restants : 0' -and $restes -match 'bases dv_badge\* restantes : 0' -and
    $restes -match 'roles dv_etat_ restants : 0' -and $restes -match 'bases dv_etat\* restantes : 0' -and
    $restes -match 'roles dv_uni_ restants : 0' -and $restes -match 'bases dv_uni\* restantes : 0' -and
    $restes -match 'roles dv_sch_ restants : 0' -and $restes -match 'bases dv_schemas restantes : 0')
$etat = 'REUSSI'; if (-not $propre) { $etat = 'ECHOUE' }
Write-Host ('{0,-7} {1,-5} [{2}] {3}' -f $etat, 'FIN', 'base', "nettoyage : $restes")
if ($fin.Erreurs.Trim() -ne '') { Write-Host $fin.Erreurs.TrimEnd() }

# La regle, et ce qu'elle ne voit pas : controle-53300.ps1 ; son banc : essais-53300.ps1.
$sortieBD85 = ''
if ($null -ne $jeuBadgeHttp) { $sortieBD85 = $jeuBadgeHttp.Sortie }
Write-MarqueDuJournal $marqueDeLaFin
$controle53300 = Get-Controle53300 $debutDuJournal $JournalDeLaBase $avecEtat $sortieBD85 $marqueDuDebut $marqueDeLaFin
Write-Host ('{0,-7} {1,-5} [{2}] {3}' -f $controle53300.Etat, '53300', 'base', $controle53300.Texte)

Write-Host ''
if ($null -eq $jeu -or $jeu.Code -eq 2) {
    Write-Host 'ECHEC : les essais des lectures n''ont pas pu tourner.'
    exit 2
}
if ($null -eq $jeuEcriture -or $jeuEcriture.Code -eq 2) {
    Write-Host 'ECHEC : les essais des ecritures n''ont pas pu tourner.'
    exit 2
}
if ($null -eq $jeuBadge -or $jeuBadge.Code -eq 2) {
    Write-Host 'ECHEC : les essais (les comptes) n''ont pas pu tourner.'
    exit 2
}
if ($null -eq $jeuBadgeHttp -or $jeuBadgeHttp.Code -eq 2) {
    Write-Host 'ECHEC : les essais (le badge par HTTP) n''ont pas pu tourner.'
    exit 2
}
if ($null -eq $jeuEtat) {
    Write-Host 'ECHEC : les essais de l''etat partage n''ont pas pu tourner.'
    exit 2
}
if ($null -eq $jeuUnisson) {
    Write-Host 'ECHEC : les essais d''Unisson par HTTP n''ont pas pu tourner.'
    exit 2
}
if (Test-PassageRouge @($jeu.Code, $jeuEcriture.Code, $jeuBadge.Code, $jeuBadgeHttp.Code, $jeuEtat.Code, $jeuUnisson.Code) $propre $script:fuite $controle53300.Etat) {
    Write-Host 'Base : au moins un essai ECHOUE (ou le nettoyage est incomplet, une connexion d''essai reste, ou le controle des refus faute de place a vu un refus hors de BD85, ou il est aveugle : la ligne 53300 dit lequel).'
    exit 1
}
if ($script:ouverte) {
    Write-Host 'ECHEC : ACCES est ECHOUE : la base jetable laisse entrer sans mot de passe, ou un autre compte lit le fichier du mot de passe.'
    exit 1
}
if ($etatAC06 -ne 'REUSSI') {
    Write-Host 'ECHEC : AC06 (les schemas de programmes tires) est ECHOUE, ou n''a pas pu etre joue : sa ligne dit pourquoi.'
    exit 1
}
Write-Host 'Base : aucun essai ECHOUE sur la base jetable, nettoyage complet, aucune connexion d''essai restante ; le journal de la base relu : les refus faute de place sont ceux que BD85 annonce, aucun autre.'
exit 0
