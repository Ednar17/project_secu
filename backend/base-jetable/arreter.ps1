# Arrete la base jetable du projet : celle du dossier ou ce script est range (creer.ps1 l'y copie). Script en ASCII pur.
$r = Split-Path -Parent $MyInvocation.MyCommand.Path
& "$r\pgsql\bin\pg_ctl.exe" -D "$r\donnees" -m fast -w stop
exit $LASTEXITCODE
