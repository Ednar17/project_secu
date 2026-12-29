# Demarre la base jetable du projet (PostgreSQL 18.7, 127.0.0.1 seulement, avec mot de passe : creer.ps1).
# creer.ps1 copie ce script dans le dossier de la base, d'ou il se lance ; il ne touche a aucun service Windows. Jamais
# pendant que la base tourne. Script en ASCII pur.
param([long]$TailleMax = 64MB, [ValidateRange(1, 50)][int]$Gardes = 3, [int]$Port = 54329)
$r = Split-Path -Parent $MyInvocation.MyCommand.Path
if (-not (Test-Path -LiteralPath "$r\pgsql\bin\pg_ctl.exe") -or -not (Test-Path -LiteralPath "$r\donnees\postgresql.conf")) {
    "ECHEC : pas de base dans $r : lancer base-jetable\creer.ps1 d'abord."
    exit 2
}
& "$r\pgsql\bin\pg_isready.exe" -h 127.0.0.1 -p $Port | Out-Null
if ($LASTEXITCODE -eq 0) { "deja demarree"; exit 0 }
$journal = Join-Path $r 'journal.log'
if ((Test-Path -LiteralPath $journal -PathType Leaf) -and (Get-Item -LiteralPath $journal).Length -gt $TailleMax) {
    try {
        # Un journal encore tenu par un serveur (qui demarre, ou s'arrete) ne se renomme pas : il reste, et on le dit.
        Rename-Item -LiteralPath $journal -NewName ('journal-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.log') -ErrorAction Stop
        $anciens = @(Get-ChildItem -LiteralPath $r -File | Where-Object { $_.Name -cmatch '^journal-[0-9]{8}-[0-9]{6}\.log$' } | Sort-Object Name -Descending)
        if ($anciens.Count -gt $Gardes) { $anciens[$Gardes..($anciens.Count - 1)] | Remove-Item -Force -ErrorAction Stop }
        'journal tourne : ' + [Math]::Min($anciens.Count, $Gardes) + ' ancien(s) garde(s)'
    } catch { 'journal non tourne : ' + $_.Exception.Message }
}
$p = Start-Process -FilePath "$r\pgsql\bin\pg_ctl.exe" -ArgumentList @('-D', "`"$r\donnees`"", '-l', "`"$r\journal.log`"", '-w', 'start') -WindowStyle Hidden -PassThru
$p.WaitForExit()
& "$r\pgsql\bin\pg_isready.exe" -h 127.0.0.1 -p $Port
exit $LASTEXITCODE
