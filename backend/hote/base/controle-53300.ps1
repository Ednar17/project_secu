# Le controle des connexions de la base, au debut et a la fin de base.ps1.
# Des fonctions seulement, point-sourcees par base.ps1 et par leur banc (hote\base\essais-53300.ps1, qui les joue sans
# Java ni base sur des journaux fabriques, a chaque tester.ps1). Script en ASCII pur. Ce fichier ne lance rien, n'ecrit
# rien et ne supprime rien : il lit un journal, des reglages et la sortie d'une suite, et rend des etats et des textes ;
# base.ps1 les ecrit et choisit son code de retour.
#
# Toutes deux, une fois chacune, dans l'ordre, dans ce qui est relu : c'est bien le journal de cette base, du debut a la
# fin. Un journal remplace par une copie, vide au debut puis remplace, ou quitte en route pour un autre fichier ne les a
# pas toutes les deux. Reste (CB34, une LIMITE) : une copie prise PENDANT le passage et remise plus tard a la place du
# journal les a ; ce qui fut ecrit entre les deux est perdu sans un mot.

function New-MarqueDuJournal([string]$quoi) {
    # Une marque : 16 octets tires au hasard, en hexadecimal ; aucune ne sert deux fois.
    $octets = New-Object byte[] 16
    $alea = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $alea.GetBytes($octets) } finally { $alea.Dispose() }
    return "langage-marque $quoi " + [System.BitConverter]::ToString($octets).Replace('-', '').ToLowerInvariant()
}

function Get-RequeteDeMarque([string]$marque) {
    # La requete qui fait ecrire cette marque dans le journal de la base (RAISE LOG : ecrit quel que soit
    # log_min_messages, sauf fatal et panic).
    return 'DO $marque$ BEGIN RAISE LOG ''%'', ''' + $marque + '''; END $marque$;'
}

function Get-TeteDuJournal([string]$chemin, [int]$octets) {
    if ($octets -le 0 -or -not (Test-Path -LiteralPath $chemin -PathType Leaf)) { return '' }
    $flux = [System.IO.File]::Open($chemin, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, [System.IO.FileShare]::ReadWrite)
    try {
        $tampon = New-Object byte[] $octets
        $lus = 0
        while ($lus -lt $octets) {
            $n = $flux.Read($tampon, $lus, $octets - $lus)
            if ($n -le 0) { break }
            $lus += $n
        }
        if ($lus -eq 0) { return '' }
        return [System.BitConverter]::ToString($tampon, 0, $lus)
    } finally {
        $flux.Dispose()
    }
}

function Get-DebutDuJournal([string]$chemin) {
    # Le journal au debut du passage : sa taille, d'ou il sera relu (-1 s'il est absent), et ses premiers octets (4096 au
    # plus), relus a la fin sur la meme longueur : un journal remplace ou tronque entre-temps ne les a plus.
    $taille = -1
    if (Test-Path -LiteralPath $chemin -PathType Leaf) { $taille = (Get-Item -LiteralPath $chemin).Length }
    $longueur = [int][Math]::Min(4096, [Math]::Max(0, $taille))
    return @{ Taille = $taille; Longueur = $longueur; Tete = (Get-TeteDuJournal $chemin $longueur) }
}

function Get-PlacesDeLaBase([string[]]$reglages, [int]$minimum) {
    # les places qu'un role d'essai (ni superutilisateur, ni membre de pg_use_reserved_connections) trouve sur la base, les
    # valeurs en vigueur (hors du depot) : max_connections, moins superuser_reserved_connections, moins
    # reserved_connections. $reglages : les lignes que psql rend, une par SHOW de base.ps1, dans cet ordre : server_version,
    # max_connections, log_line_prefix, config_file, superuser_reserved_connections, reserved_connections. Rend Places (-1
    # si une valeur est illisible), Texte, pour la ligne Base, et Refus ('' si les places suffisent ; une valeur illisible
    # refuse).
    $valeurs = @()
    foreach ($rang in @(1, 4, 5)) {
        $v = -1
        if ($reglages.Count -gt $rang -and $reglages[$rang].Trim() -match '^[0-9]{1,6}$') { $v = [int]$reglages[$rang].Trim() }
        $valeurs += $v
    }
    $lues = 'max_connections ' + $valeurs[0] + ', superuser_reserved_connections ' + $valeurs[1] + ', reserved_connections ' + $valeurs[2]
    if ($valeurs -contains -1) {
        return @{ Places = -1; Texte = $lues; Refus = "un reglage de la base est illisible (-1), les places d'un role d'essai ne se comptent pas : $lues" }
    }
    $nombre = $valeurs[0] - $valeurs[1] - $valeurs[2]
    $refus = ''
    if ($nombre -lt $minimum) { $refus = "un role d'essai n'a que $nombre places sur la base jetable, il en faut $minimum : $lues" }
    return @{ Places = $nombre; Texte = "$lues : $nombre places pour un role d'essai (au moins $minimum exigees)"; Refus = $refus }
}

function Get-Controle53300($debut, [string]$chemin, [bool]$avecEtat, [string]$sortieBD85, [string]$marqueDuDebut, [string]$marqueDeLaFin) {
    # Le journal relu depuis sa taille du debut ($debut, de Get-DebutDuJournal) : tout refus faute de place (SQLSTATE 53300,
    # par son texte anglais, lc_messages = C ; le code lui-meme si log_line_prefix porte %e, $avecEtat), hors ceux de
    # l'epuisement voulu de BD85, qui nomment son role a lui (dv_bdg_hpl, CONNECTION LIMIT 1). $sortieBD85 : la sortie de la
    # suite EssaisBadgeHttp ('' si elle n'a pas tourne), ou BD85 annonce combien il en a compte. Rend Etat et Texte.
    $etatDuControle = 'ECHOUE'
    $annonces = -1
    $lu = [regex]::Match($sortieBD85, '(?m)^(REUSSI|ECHOUE)\s+BD85\s.*refus voulus annonces : ([0-9]+)')
    if ($lu.Success) { $annonces = [int]$lu.Groups[2].Value }
    $texte = "journal de la base introuvable ($chemin) : les refus faute de place (SQLSTATE 53300) ne sont pas relus, le controle est aveugle (-JournalDeLaBase nomme le journal de la base)"
    if ($debut.Taille -ge 0 -and (Test-Path -LiteralPath $chemin -PathType Leaf)) {
        $depart = $debut.Taille
        $aveugle = ''
        $tailleDeFin = (Get-Item -LiteralPath $chemin).Length
        $teteChangee = (Get-TeteDuJournal $chemin $debut.Longueur) -ne $debut.Tete
        if ($tailleDeFin -lt $debut.Taille -or $teteChangee) {
            $aveugle = 'le journal a ete remplace ou tronque pendant le passage (' + $debut.Taille + " octets au debut, $tailleDeFin a la fin ; ses premiers octets changes : " + $teteChangee + ') : il est relu depuis son debut, ce qui est perdu ne se relit pas'
            $depart = [Math]::Max(0, $tailleDeFin - 16MB)
        }
        # Avec %e dans log_line_prefix, le code lui-meme (un nombre de processus qui vaudrait 53300 rendrait la ligne
        # rouge a tort, du cote sur ; la base jetable n'a pas %e : cette branche n'est jouee que par le banc).
        $motif = 'too many clients already|remaining connection slots are reserved|too many connections for (role|database)'
        if ($avecEtat) { $motif += '|(^|[^0-9])53300([^0-9]|$)' }
        $cherche = New-Object System.Text.RegularExpressions.Regex ($motif, [System.Text.RegularExpressions.RegexOptions]::IgnoreCase)
        # La ligne LOG entiere d'une marque, ancree des deux cotes : la date, le processus entre crochets, le SQLSTATE si
        # log_line_prefix porte %e, LOG, la marque. Une requete journalisee dont une ligne finit par ce texte ne l'est pas : sa
        # premiere ligne dit STATEMENT, les suivantes commencent par une tabulation. Un autre log_line_prefix ne serait pas
        # reconnu : ECHOUE, du cote sur.
        $ligneDeMarque = '^[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9:.]+ [^ ]+ \[[0-9]+\] ([0-9A-Z]{5} )?LOG:  '
        $motifDuDebut = $ligneDeMarque + [regex]::Escape($marqueDuDebut) + '$'
        $motifDeLaFin = $ligneDeMarque + [regex]::Escape($marqueDeLaFin) + '$'
        $refus = @()
        $marques = @()
        $flux = [System.IO.File]::Open($chemin, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, [System.IO.FileShare]::ReadWrite)
        try {
            if ($flux.Length -lt $depart) { $depart = 0 }
            [void]$flux.Seek($depart, [System.IO.SeekOrigin]::Begin)
            $lecteur = New-Object System.IO.StreamReader($flux, [System.Text.Encoding]::GetEncoding(28591))
            while ($null -ne ($l = $lecteur.ReadLine())) {
                if ($cherche.IsMatch($l)) { $refus += $l }
                if ($l.Contains($marqueDuDebut) -and $l -cmatch $motifDuDebut) { $marques += 'debut' }
                if ($l.Contains($marqueDeLaFin) -and $l -cmatch $motifDeLaFin) { $marques += 'fin' }
            }
        } finally {
            $flux.Dispose()
        }
        $voulus = @($refus | Where-Object { $_ -match 'too many connections for role "dv_bdg_hpl"' })
        $nonVoulus = $refus.Count - $voulus.Count
        $deBD85 = "BD85 en annonce $annonces"
        if ($annonces -lt 0) { $deBD85 = "BD85 n'en annonce aucun nombre (sa ligne absente)" }
        $texte = "journal de la base relu depuis l'octet $depart : refus faute de place (SQLSTATE 53300) : " + $refus.Count + ', dont ' + $voulus.Count + ' voulus (BD85, le role dv_bdg_hpl ; ' + $deBD85 + ') et ' + $nonVoulus + ' autres'
        if ($nonVoulus -gt 0) {
            $texte += ' : ' + ((@($refus | Where-Object { $_ -notmatch 'too many connections for role "dv_bdg_hpl"' }) | Select-Object -First 3) -join ' | ')
        } elseif ($aveugle -ne '') {
            $texte += ' ; ' + $aveugle + ' : le controle est aveugle'
        } elseif ($marqueDuDebut -eq '' -or $marqueDeLaFin -eq '' -or ($marques -join ' ') -cne 'debut fin') {
            $texte += ' ; les marques de ce passage relues dans ce journal : [' + ($marques -join ' ') + '], attendues [debut fin] : ce n''est pas le journal de la base du debut a la fin, le controle est aveugle'
        } elseif ($voulus.Count -eq 0) {
            $texte += " ; le temoin de BD85 n'y est pas (BD85 n'a pas tourne, ou ce journal n'est pas celui de la base) : le controle est aveugle"
        } elseif ($voulus.Count -ne $annonces) {
            $texte += ' ; pas autant de refus voulus que BD85 en annonce : le controle ne sait pas les attribuer'
        } else {
            $etatDuControle = 'REUSSI'
        }
    }
    return @{ Etat = $etatDuControle; Texte = $texte }
}

function Test-PassageRouge($codes, [bool]$propre, [bool]$fuite, [string]$etat53300) {
    # Vrai si base.ps1 doit sortir en 1 : une suite dont le code n'est pas 0, un nettoyage incomplet, une connexion d'essai
    # qui reste, ou la ligne 53300 autre que REUSSI (un refus hors de BD85, ou un controle aveugle). Seul un entier egal a 0
    # est vert ; aucun code du tout est rouge.
    $lus = @($codes)
    $verts = @($lus | Where-Object { $_ -is [int] -and $_ -eq 0 })
    return ($lus.Count -eq 0 -or $verts.Count -ne $lus.Count -or -not $propre -or $fuite -or $etat53300 -cne 'REUSSI')
}
