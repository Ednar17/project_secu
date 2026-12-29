# Le banc du controle des connexions de hote\base\base.ps1 : hote\base\controle-53300.ps1 joue sans Java ni base, sur
# des journaux fabriques (hote\base\essais-53300\*.log), et la place de ses appels dans base.ps1. tester.ps1 le lance a
# chaque passage : un controle qui redeviendrait REUSSI a l'aveugle, ou qui compterait des places reservees, tombe ici.
# Script en ASCII pur. Aucun changement de dossier courant ; aucun processus lance ; rien n'ecoute sur le reseau.
#
# Usage :
# powershell -NoProfile -File essais-53300.ps1 [-Racine <projet>] [-Travail <dossier>]
#
# Chaque cas : le journal tel qu'il est au debut du passage (Get-DebutDuJournal), ce qui lui arrive pendant, la ligne de
# BD85, puis l'etat et le texte attendus de Get-Controle53300, et le passage rouge si et seulement si l'etat n'est pas
# REUSSI (Test-PassageRouge).
#
# Code de retour : 0 si aucun cas n'a ECHOUE, 1 si l'un d'eux a ECHOUE, 2 si le banc ne peut pas tourner.
# -Travail : un sous-dossier de out\, supprime et recree a chaque passage, par la garde commune garde-travail.ps1.
param(
    [string]$Racine = '',
    [string]$Travail = ''
)
$ErrorActionPreference = 'Stop'

$ici = Split-Path -Parent $MyInvocation.MyCommand.Path
if ($Racine -eq '') {
    # hote\base -> la racine du projet, deux niveaux plus haut
    $Racine = (Resolve-Path -LiteralPath (Join-Path $ici '..\..')).Path
}
if ($Travail -eq '') { $Travail = Join-Path $Racine 'out\essais-53300' }
$journaux = Join-Path $ici 'essais-53300'
$garde = Join-Path $ici '..\..\garde-travail.ps1'
$controle = Join-Path $ici 'controle-53300.ps1'
$scriptDeBase = Join-Path $ici 'base.ps1'
foreach ($f in @($garde, $controle, $scriptDeBase, (Join-Path $journaux 'debut.log'))) {
    if (-not (Test-Path -LiteralPath $f -PathType Leaf)) {
        Write-Host "ECHEC : $f est absent. Rien n'est joue, rien n'est supprime."
        exit 2
    }
}
. $garde
$nomTemoin = 'essais-53300.temoin'
$ligneTemoin = 'Dossier de travail de hote\base\essais-53300.ps1 : supprime et recree a chaque passage du banc du controle 53300.'
$verdict = Test-DossierDeTravail -Racine $Racine -Travail $Travail -NomTemoin $nomTemoin -LigneTemoin $ligneTemoin -Qui 'banc du controle 53300'
if ($null -ne $verdict.Refus) {
    Write-Host $verdict.Refus
    exit 2
}
$dossier = $verdict.Chemin
if (Test-Path -LiteralPath $dossier) { Remove-Item -LiteralPath $dossier -Recurse -Force }
New-Item -ItemType Directory -Path $dossier | Out-Null
[System.IO.File]::WriteAllText((Join-Path $dossier $nomTemoin), $ligneTemoin + "`r`n")
. $controle

# ------------------------------------------------------------------ les outils du banc

$script:reussis = 0
$script:echoues = 0
function Write-Ligne([string]$id, [string]$groupe, [bool]$bon, [string]$texte) {
    $etat = 'REUSSI'
    if ($bon) { $script:reussis++ } else { $etat = 'ECHOUE'; $script:echoues++ }
    Write-Host ('{0,-7} {1,-5} [{2}] {3}' -f $etat, $id, $groupe, $texte)
}

function Set-Journal([string]$chemin, [string[]]$parties, [bool]$ajouter) {
    # Ces journaux fabriques, bout a bout, a la place du journal du cas ; a sa suite si $ajouter.
    $mode = [System.IO.FileMode]::Create
    if ($ajouter) { $mode = [System.IO.FileMode]::Append }
    $flux = New-Object System.IO.FileStream($chemin, $mode, [System.IO.FileAccess]::Write)
    try {
        foreach ($p in $parties) {
            $octets = [System.IO.File]::ReadAllBytes((Join-Path $journaux $p))
            $flux.Write($octets, 0, $octets.Length)
        }
    } finally {
        $flux.Dispose()
    }
}

function New-Journal([string]$id, $parties) {
    # Le journal d'un cas au debut du passage ($null : absent ; @() : vide), et ce que base.ps1 en garde.
    $chemin = Join-Path $dossier "$id.log"
    if ($null -ne $parties) { Set-Journal $chemin $parties $false }
    return @{ Chemin = $chemin; Debut = (Get-DebutDuJournal $chemin) }
}

function Get-SortieDeLaSuite([int]$annonce) {
    # La sortie d'EssaisBadgeHttp, reduite : la ligne de BD85 et son nombre de refus voulus (-1 : pas de ligne BD85) ; un
    # nombre sur une autre ligne ne compte pas.
    $lignes = @('REUSSI  BD84  [connexions] une autre ligne ; refus voulus annonces : 2')
    if ($annonce -ge 0) { $lignes += "REUSSI  BD85  [epuisement] un role de connexion a lui (dv_bdg_hpl) ; refus voulus annonces : $annonce (le banc les compte)" }
    return (($lignes + 'BadgeHttp : 2 REUSSI, 0 ECHOUE, 0 NON VERIFIE.') -join "`r`n")
}

function Test-Cas([string]$id, [string]$quoi, $journal, [bool]$avecEtat, [string]$sortie, [string]$attendu, [string[]]$fragments) {
    $rendu = Get-Controle53300 $journal.Debut $journal.Chemin $avecEtat $sortie $marqueDuDebut $marqueDeLaFin
    $manquent = @($fragments | Where-Object { -not $rendu.Texte.Contains($_) })
    $rouge = Test-PassageRouge @(0, 0, 0, 0) $true $false $rendu.Etat
    $bon = ($rendu.Etat -ceq $attendu -and $manquent.Count -eq 0 -and $rouge -eq ($attendu -cne 'REUSSI'))
    $texte = "$quoi : rendu " + $rendu.Etat + ", passage rouge : $rouge ; " + $rendu.Texte.Replace($dossier, '<travail>')
    if (-not $bon) { $texte += " ; ATTENDU $attendu" + ' ; absents du texte : [' + ($manquent -join ' | ') + ']' }
    Write-Ligne $id 'journal' $bon $texte
}

function Test-Places([string]$id, [string]$quoi, [string[]]$reglages, [int]$places, [bool]$refuse, [string]$fragment) {
    $rendu = Get-PlacesDeLaBase $reglages $script:minimum
    $dit = $rendu.Texte
    if ($rendu.Refus -ne '') { $dit = $rendu.Refus }
    $bon = ($rendu.Places -eq $places -and ($rendu.Refus -ne '') -eq $refuse -and $dit.Contains($fragment))
    $texte = "$quoi : places " + $rendu.Places + ', refuse : ' + ($rendu.Refus -ne '') + " ; $dit"
    if (-not $bon) { $texte += " ; ATTENDU places $places, refuse : $refuse, et le texte [$fragment]" }
    Write-Ligne $id 'places' $bon $texte
}

# ------------------------------------------------------------------ les refus faute de place, relus

$deux = Get-SortieDeLaSuite 2
$tailleDeDebut = (Get-Item -LiteralPath (Join-Path $journaux 'debut.log')).Length
$long = @('ajout-sans-temoin.log') * 20
# les marques que portent marque-debut.log et marque-fin.log ; marques-journalisees.log ne porte que les requetes qui
# les font ecrire (log_statement), et marques-d-avant.log celles d'un autre passage.
$marqueDuDebut = 'langage-marque debut 00000000000000000000000000000001'
$marqueDeLaFin = 'langage-marque fin 00000000000000000000000000000002'
$md = 'marque-debut.log'
$mf = 'marque-fin.log'

# debut.log porte deux refus d'avant le passage, dont un hors de BD85 : relu de trop haut, le journal les compterait.
$j = New-Journal 'CB01' @('debut.log')
Set-Journal $j.Chemin @($md, 'ajout-ordinaire.log', $mf) $true
Test-Cas 'CB01' 'un passage ordinaire' $j $false $deux 'REUSSI' @("relu depuis l'octet $tailleDeDebut :", '(SQLSTATE 53300) : 2, dont 2 voulus', 'BD85 en annonce 2) et 0 autres')

$j = New-Journal 'CB02' $null
Test-Cas 'CB02' 'le journal absent, du debut a la fin' $j $false $deux 'ECHOUE' @('introuvable', 'aveugle')

$j = New-Journal 'CB03' $null
Set-Journal $j.Chemin @($md, 'ajout-ordinaire.log', $mf) $false
Test-Cas 'CB03' 'le journal absent au debut, la a la fin' $j $false $deux 'ECHOUE' @('introuvable', 'aveugle')

$j = New-Journal 'CB04' @('debut.log')
Remove-Item -LiteralPath $j.Chemin -Force
Test-Cas 'CB04' 'le journal supprime pendant le passage' $j $false $deux 'ECHOUE' @('introuvable', 'aveugle')

$j = New-Journal 'CB05' @('debut.log')
Set-Journal $j.Chemin @($md, 'remplacant.log', $mf) $false
Test-Cas 'CB05' 'le journal remplace par un autre, plus grand, qui a le temoin' $j $false $deux 'ECHOUE' @("$tailleDeDebut octets au debut", 'ses premiers octets changes : True', 'aveugle')

$j = New-Journal 'CB06' $long
$flux = [System.IO.File]::Open($j.Chemin, [System.IO.FileMode]::Open, [System.IO.FileAccess]::ReadWrite)
try { $flux.SetLength(4200) } finally { $flux.Dispose() }
Set-Journal $j.Chemin @($md, 'ajout-ordinaire.log', $mf) $true
Test-Cas 'CB06' 'le journal tronque, ses 4096 premiers octets gardes, puis le temoin' $j $false $deux 'ECHOUE' @("relu depuis l'octet 0 :", 'ses premiers octets changes : False', 'aveugle')

$j = New-Journal 'CB07' @('debut.log')
Set-Journal $j.Chemin @($md, 'ajout-autres.log', $mf) $true
Test-Cas 'CB07' 'les refus d''autres roles, un par message de PostgreSQL' $j $false $deux 'ECHOUE' @('(SQLSTATE 53300) : 8, dont 2 voulus', 'et 6 autres : ', 'sorry, too many clients already')

$j = New-Journal 'CB08' @('debut.log')
Set-Journal $j.Chemin @($md, 'ajout-sans-temoin.log', $mf) $true
Test-Cas 'CB08' 'le temoin absent, BD85 en annonce deux' $j $false $deux 'ECHOUE' @("le temoin de BD85 n'y est pas", 'aveugle')
Test-Cas 'CB09' 'le temoin absent, BD85 n''en annonce aucun (0 et 0 : egaux, et pourtant rien n''est vu)' $j $false (Get-SortieDeLaSuite 0) 'ECHOUE' @("le temoin de BD85 n'y est pas", 'aveugle')

$j = New-Journal 'CB10' @('debut.log')
Set-Journal $j.Chemin @($md, 'ajout-ordinaire.log', $mf) $true
Test-Cas 'CB10' 'deux refus voulus au journal, trois annonces' $j $false (Get-SortieDeLaSuite 3) 'ECHOUE' @('pas autant de refus voulus que BD85 en annonce')
Test-Cas 'CB11' 'la ligne de BD85 absente (un nombre sur une autre ligne)' $j $false (Get-SortieDeLaSuite -1) 'ECHOUE' @("BD85 n'en annonce aucun nombre")
Test-Cas 'CB12' 'la suite du badge n''a pas tourne' $j $false '' 'ECHOUE' @("BD85 n'en annonce aucun nombre")

$j = New-Journal 'CB13' @('debut.log')
Set-Journal $j.Chemin @($md, 'ajout-avec-etat.log', $mf) $true
Test-Cas 'CB13' 'log_line_prefix avec %e, un passage ordinaire (des numeros de processus qui contiennent 53300)' $j $true $deux 'REUSSI' @('(SQLSTATE 53300) : 2, dont 2 voulus', 'et 0 autres')

$j = New-Journal 'CB14' @('debut.log')
Set-Journal $j.Chemin @($md, 'ajout-avec-etat-un-autre.log', $mf) $true
Test-Cas 'CB14' 'log_line_prefix avec %e, un refus d''un autre que son code seul dit' $j $true $deux 'ECHOUE' @('(SQLSTATE 53300) : 3, dont 2 voulus', 'et 1 autres : ', 'dans une autre langue')

$j = New-Journal 'CB15' @()
Set-Journal $j.Chemin @($md, 'ajout-ordinaire.log', $mf) $true
Test-Cas 'CB15' 'le journal vide au debut, puis un passage ordinaire' $j $false $deux 'REUSSI' @("relu depuis l'octet 0 :", '(SQLSTATE 53300) : 2, dont 2 voulus')

$j = New-Journal 'CB16' @()
Set-Journal $j.Chemin @($md, 'ajout-autres.log') $true
Set-Journal $j.Chemin @('ajout-ordinaire.log', $mf) $false
Test-Cas 'CB16' 'le journal vide au debut, un refus d''un autre, puis le journal remplace' $j $false $deux 'ECHOUE' @("relu depuis l'octet 0 :", 'relues dans ce journal : [fin]', 'aveugle')

$j = New-Journal 'CB17' $long
Set-Journal $j.Chemin @($md, 'ajout-autres.log') $true
Set-Journal $j.Chemin ($long + $long + @('ajout-ordinaire.log', $mf)) $false
Test-Cas 'CB17' 'un refus d''un autre, puis une copie qui garde les 4096 premiers octets, plus grande' $j $false $deux 'ECHOUE' @(("relu depuis l'octet " + $j.Debut.Taille + ' :'), 'relues dans ce journal : [fin]', 'aveugle')

$j = New-Journal 'CB27' @('debut.log')
Set-Journal $j.Chemin @($md, 'ajout-ordinaire.log') $true
Test-Cas 'CB27' 'le temoin de BD85, puis la base ecrit dans un autre fichier : la marque de la fin n''arrive pas ici' $j $false $deux 'ECHOUE' @('et 0 autres', 'relues dans ce journal : [debut]', 'aveugle')

$j = New-Journal 'CB28' @('debut.log')
Set-Journal $j.Chemin @('refus-coupe-1.log') $true
$j.Debut = Get-DebutDuJournal $j.Chemin
Set-Journal $j.Chemin @('refus-coupe-2.log', $md, 'ajout-ordinaire.log', $mf) $true
Test-Cas 'CB28' 'un refus d''un autre coupe en deux par l''octet de depart : ecrit avant la marque du debut, il date d''avant le passage' $j $false $deux 'REUSSI' @('(SQLSTATE 53300) : 2, dont 2 voulus', 'et 0 autres')

$j = New-Journal 'CB29' @('debut.log')
Set-Journal $j.Chemin @($md, 'ajout-ordinaire.log', $mf, $md, $mf) $true
Test-Cas 'CB29' 'les marques deux fois chacune (un journal recopie a la suite de lui-meme)' $j $false $deux 'ECHOUE' @('relues dans ce journal : [debut fin debut fin]', 'aveugle')

$j = New-Journal 'CB30' @('debut.log')
Set-Journal $j.Chemin @($mf, 'ajout-ordinaire.log', $md) $true
Test-Cas 'CB30' 'les marques dans le mauvais ordre' $j $false $deux 'ECHOUE' @('relues dans ce journal : [fin debut]', 'aveugle')

$j = New-Journal 'CB31' @('debut.log')
Set-Journal $j.Chemin @('marques-journalisees.log', 'ajout-ordinaire.log') $true
Test-Cas 'CB31' 'les requetes des marques journalisees, sans la ligne qu''elles font ecrire' $j $false $deux 'ECHOUE' @('relues dans ce journal : []', 'aveugle')

$j = New-Journal 'CB32' @('debut.log')
Set-Journal $j.Chemin @('marques-d-avant.log', 'ajout-ordinaire.log') $true
Test-Cas 'CB32' 'les marques d''un autre passage' $j $false $deux 'ECHOUE' @('relues dans ce journal : []', 'aveugle')

$j = New-Journal 'CB35' @('debut.log')
Set-Journal $j.Chemin @('marques-dans-une-requete.log', 'ajout-ordinaire.log') $true
Test-Cas 'CB35' 'une requete journalisee de plusieurs lignes, dont deux FINISSENT comme une marque' $j $false $deux 'ECHOUE' @('relues dans ce journal : []', 'aveugle')

$j = New-Journal 'CB36' @('debut.log')
Set-Journal $j.Chemin @('marques-avec-etat.log', 'ajout-avec-etat.log') $true
Test-Cas 'CB36' 'les marques sous un log_line_prefix qui porte %e' $j $true $deux 'REUSSI' @('(SQLSTATE 53300) : 2, dont 2 voulus', 'et 0 autres')

$j = New-Journal 'CB34' $long
Set-Journal $j.Chemin @($md, 'ajout-ordinaire.log', 'ajout-autres.log') $true
Set-Journal $j.Chemin ($long + @($md, 'ajout-ordinaire.log', $mf)) $false
Test-Cas 'CB34' 'LIMITE : une copie prise pendant le passage, remise a la place du journal apres un refus d''un autre : ce refus est perdu, rien ne le dit' $j $false $deux 'REUSSI' @('et 0 autres')

$m1 = New-MarqueDuJournal 'debut'
$m2 = New-MarqueDuJournal 'debut'
$q = Get-RequeteDeMarque $m1
$bon = ($m1 -cmatch '^langage-marque debut [0-9a-f]{32}$' -and $m1 -cne $m2 -and $q -ceq ('DO $marque$ BEGIN RAISE LOG ''%'', ''' + $m1 + '''; END $marque$;'))
Write-Ligne 'CB33' 'marque' $bon ("deux marques tirees, differentes : " + ($m1 -cne $m2) + " ; la requete : $q")

# ------------------------------------------------------------------ base.ps1 : la place de ses appels, et son minimum

# Lu dans l'arbre de syntaxe de base.ps1 (un commentaire ou un texte n'y compte pas).
$jetons = $null
$fautes = $null
$arbre = [System.Management.Automation.Language.Parser]::ParseFile($scriptDeBase, [ref]$jetons, [ref]$fautes)
$appels = @($arbre.FindAll({ param($n) $n -is [System.Management.Automation.Language.CommandAst] }, $true))
$definies = @($arbre.FindAll({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true) | ForEach-Object { $_.Name })
$affectations = @($arbre.FindAll({ param($n) $n -is [System.Management.Automation.Language.AssignmentStatementAst] }, $true) | ForEach-Object { $_.Left.Extent.Text })
$conditions = @($arbre.FindAll({ param($n) $n -is [System.Management.Automation.Language.IfStatementAst] }, $true))
$script:minimum = -1
foreach ($p in $arbre.ParamBlock.Parameters) {
    if ($p.Name.VariablePath.UserPath -eq 'ConnexionsMin' -and $null -ne $p.DefaultValue) { $script:minimum = [int]$p.DefaultValue.Extent.Text }
}

function Get-Sortie([string]$condition) {
    # Le code de sortie du bloc que garde cette condition, mot pour mot, seule de son `if` ('' si elle n'y est pas une fois).
    $r = @($conditions | Where-Object { $_.Clauses.Count -eq 1 -and $null -eq $_.ElseClause -and $_.Clauses[0].Item1.Extent.Text -ceq $condition })
    if ($r.Count -ne 1) { return '' }
    $derniere = @($r[0].Clauses[0].Item2.Statements)[-1]
    return $derniere.Extent.Text
}

$attendus = @(
    'Get-PlacesDeLaBase $reglages $ConnexionsMin',
    'Get-DebutDuJournal $JournalDeLaBase',
    'Get-Controle53300 $debutDuJournal $JournalDeLaBase $avecEtat $sortieBD85 $marqueDuDebut $marqueDeLaFin',
    'Test-PassageRouge @($jeu.Code, $jeuEcriture.Code, $jeuBadge.Code, $jeuBadgeHttp.Code, $jeuEtat.Code, $jeuUnisson.Code) $propre $script:fuite $controle53300.Etat'
)
$ecarts = @()
if (@($fautes).Count -ne 0) { $ecarts += 'base.ps1 ne se lit pas' }
$places = @()
foreach ($a in $attendus) {
    $nom = ($a -split ' ')[0]
    $vus = @($appels | Where-Object { $_.GetCommandName() -eq $nom })
    if ($vus.Count -ne 1 -or $vus[0].Extent.Text -cne $a) { $ecarts += "$nom : " + $vus.Count + ' appel(s), pas celui attendu' } else { $places += $vus[0].Extent.StartOffset }
    if ($definies -contains $nom) { $ecarts += "$nom redefinie dans base.ps1" }
}
$premiere = @($appels | Where-Object { $_.GetCommandName() -eq 'Remove-Item' })
if ($places.Count -eq 4 -and $premiere.Count -ge 1) {
    if (-not ($places[0] -lt $places[1] -and $places[1] -lt $premiere[0].Extent.StartOffset -and $premiere[0].Extent.StartOffset -lt $places[2] -and $places[2] -lt $places[3])) { $ecarts += 'les appels ne sont pas dans l''ordre (les places, le journal, la premiere suppression, le controle, le code de retour)' }
} else {
    $ecarts += 'l''ordre des appels ne se lit pas'
}
$ecrites = @($appels | Where-Object { $_.GetCommandName() -eq 'Write-MarqueDuJournal' })
if ($places.Count -ne 4 -or $premiere.Count -lt 1 -or $ecrites.Count -ne 2 -or $ecrites[0].Extent.Text -cne 'Write-MarqueDuJournal $marqueDuDebut' -or $ecrites[1].Extent.Text -cne 'Write-MarqueDuJournal $marqueDeLaFin') {
    $ecarts += 'les deux marques ne sont pas ecrites une fois chacune'
} elseif (-not ($places[1] -lt $ecrites[0].Extent.StartOffset -and $ecrites[0].Extent.StartOffset -lt $premiere[0].Extent.StartOffset -and $ecrites[1].Extent.StartOffset -lt $places[2])) {
    $ecarts += 'les marques ne sont pas ecrites a leur place'
}
$tirees = @($appels | Where-Object { $_.GetCommandName() -eq 'New-MarqueDuJournal' } | ForEach-Object { $_.Parent.Parent.Extent.Text })
if (($tirees -join ' ; ') -cne '$marqueDuDebut = New-MarqueDuJournal ''debut'' ; $marqueDeLaFin = New-MarqueDuJournal ''fin''') { $ecarts += 'les marques tirees : ' + ($tirees -join ' ; ') }
foreach ($v in @('$places', '$debutDuJournal', '$sortieBD85', '$controle53300', '$controle', '$marqueDuDebut', '$marqueDeLaFin')) {
    $n = @($affectations | Where-Object { $_ -ceq $v -or $_.StartsWith($v + '.') }).Count
    $permis = 1
    if ($v -eq '$sortieBD85') { $permis = 2 }
    if ($n -ne $permis) { $ecarts += "$v affecte $n fois" }
}
$montres = @($arbre.FindAll({ param($n) $n -is [System.Management.Automation.Language.StringConstantExpressionAst] -and $n.Value.StartsWith('SHOW ') }, $true) | ForEach-Object { $_.Value.Substring(5) })
if (($montres -join ' ') -cne 'server_version max_connections log_line_prefix config_file superuser_reserved_connections reserved_connections') { $ecarts += 'les SHOW ne sont pas dans l''ordre que Get-PlacesDeLaBase lit : ' + ($montres -join ' ') }
if (@($appels | Where-Object { $_.Extent.Text -ceq '. $controle' }).Count -ne 1) { $ecarts += 'controle-53300.ps1 n''est pas point-source une fois (. $controle)' }
if ((Get-Sortie '$places.Refus -ne ''''') -cne 'exit 2') { $ecarts += 'un refus des places ne sort pas en 2' }
if ((Get-Sortie $attendus[3]) -cne 'exit 1') { $ecarts += 'un passage rouge ne sort pas en 1' }
Write-Ligne 'CB18' 'base' ($ecarts.Count -eq 0) ('lu dans l''arbre de syntaxe de base.ps1 : chaque fonction du controle appelee une fois, a sa place, avec ses arguments ; les six SHOW dans l''ordre lu ; un refus des places sort en 2 avant toute suppression, un passage rouge en 1 ; ecarts : [' + ($ecarts -join ' ; ') + ']')

# ------------------------------------------------------------------ les places d'un role d'essai

# Les lignes de psql, dans l'ordre des SHOW de base.ps1 : la version, max_connections, log_line_prefix, config_file,
# superuser_reserved_connections, reserved_connections. Le minimum est celui de base.ps1 (-ConnexionsMin, son defaut).
$fichier = 'C:/base/postgresql.conf'
Test-Places 'CB19' 'la base jetable telle que reglee : 50, dont 3 et 0 reservees' @('18.7', '50', '%m [%p] ', $fichier, '3', '0', '') 47 $false '47 places'
Test-Places 'CB20' 'max_connections a 49' @('18.7', '49', '%m [%p] ', $fichier, '3', '0', '') 46 $true '46 places'
Test-Places 'CB21' 'max_connections a 50, 10 places reservees aux superutilisateurs' @('18.7', '50', '%m [%p] ', $fichier, '10', '0', '') 40 $true '40 places'
Test-Places 'CB22' 'max_connections a 50, 3 et 1 reservees (reserved_connections)' @('18.7', '50', '%m [%p] ', $fichier, '3', '1', '') 46 $true '46 places'
Test-Places 'CB23' 'max_connections a 100, 3 et 5 reservees' @('18.7', '100', '', $fichier, '3', '5', '') 92 $false '92 places'
Test-Places 'CB24' 'max_connections illisible' @('18.7', 'cinquante', '%m [%p] ', $fichier, '3', '0', '') -1 $true 'illisible'
Test-Places 'CB25' 'les reserves absentes de la sortie de psql' @('18.7', '50', '%m [%p] ', $fichier, '') -1 $true 'illisible'

# ------------------------------------------------------------------ le code de retour de base.ps1

$combinaisons = @(
    @{ Dit = 'tout est vert'; Codes = @(0, 0, 0, 0); Propre = $true; Fuite = $false; Etat = 'REUSSI'; Rouge = $false },
    @{ Dit = 'la suite 1 en echec'; Codes = @(1, 0, 0, 0); Propre = $true; Fuite = $false; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'la suite 2'; Codes = @(0, 1, 0, 0); Propre = $true; Fuite = $false; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'la suite 3'; Codes = @(0, 0, 1, 0); Propre = $true; Fuite = $false; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'la suite 4'; Codes = @(0, 0, 0, 1); Propre = $true; Fuite = $false; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'la suite 5'; Codes = @(0, 0, 0, 0, 1); Propre = $true; Fuite = $false; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'la suite 6'; Codes = @(0, 0, 0, 0, 0, 1); Propre = $true; Fuite = $false; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'une JVM morte (-1)'; Codes = @(0, 0, 0, -1); Propre = $true; Fuite = $false; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'un code absent ($null)'; Codes = @($null, 0, 0, 0); Propre = $true; Fuite = $false; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'un code vide'; Codes = @(0, '', 0, 0); Propre = $true; Fuite = $false; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'un code qui n''est pas un nombre'; Codes = @(0, 0, '0', 0); Propre = $true; Fuite = $false; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'aucun code'; Codes = @(); Propre = $true; Fuite = $false; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'le nettoyage incomplet'; Codes = @(0, 0, 0, 0); Propre = $false; Fuite = $false; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'une connexion qui reste'; Codes = @(0, 0, 0, 0); Propre = $true; Fuite = $true; Etat = 'REUSSI'; Rouge = $true },
    @{ Dit = 'la ligne 53300 ECHOUE'; Codes = @(0, 0, 0, 0); Propre = $true; Fuite = $false; Etat = 'ECHOUE'; Rouge = $true },
    @{ Dit = 'la ligne 53300 sans etat'; Codes = @(0, 0, 0, 0); Propre = $true; Fuite = $false; Etat = ''; Rouge = $true }
)
$faux = @($combinaisons | Where-Object { (Test-PassageRouge $_.Codes $_.Propre $_.Fuite $_.Etat) -ne $_.Rouge } | ForEach-Object { $_.Dit })
Write-Ligne 'CB26' 'code' ($faux.Count -eq 0) ('le passage de base.ps1 est rouge pour chacune de ces raisons seule, vert sans aucune : ' + (($combinaisons | ForEach-Object { $_.Dit }) -join ', ') + ' ; faux : [' + ($faux -join ', ') + ']')

Write-Host ('Controle 53300 : ' + $script:reussis + ' REUSSI, ' + $script:echoues + ' ECHOUE.')
if ($script:echoues -ne 0) { exit 1 }
exit 0
