# Choisit le Java du projet, a un seul endroit. Un script le charge puis l'appelle : ". <chemin de
# <ce fichier>", puis "Set-JavaDuProjet -Racine <racine du projet>".
#
# Si le JDK 25 Temurin range a cote du dossier du projet (outils\java25\jdk-25.0.5.1+2, hors du depot) a java.exe et
# javac.exe, son dossier bin passe en tete du PATH de CE processus seulement, donc des programmes qu'il lance. Sinon le
# Java du PATH sert tel quel (repli). Rien n'est change de facon durable : ni le PATH de l'utilisateur ou du systeme,
# ni JAVA_HOME. Le code du depot reste en Java 17 : il doit se construire sous 17 comme sous 25. Chaque javac des
# scripts (construire.ps1, hote\hote.ps1, hote\banc\banc.ps1, hote\base\base.ps1) compile donc avec "--release 17" :
# le langage ET les API de Java 17 seulement, et des classes qu'un Java 17 sait lire.
#
# La fonction affiche le Java employe : la premiere ligne de "java -version", le chemin de java.exe et son origine.
# Elle lance pour cela un seul processus (java -version) : les scripts l'appellent juste avant leur premier java ou
# javac, apres leurs propres controles (moteur, dossier de travail, base), pour ne rien lancer avant eux.
# Script en ASCII pur.

function Set-JavaDuProjet {
    param([Parameter(Mandatory = $true)][string]$Racine)
    $jdk = Join-Path (Split-Path -Parent $Racine) 'outils\java25\jdk-25.0.5.1+2'
    $bin = Join-Path $jdk 'bin'
    $origine = 'repli : le Java du PATH, le JDK du projet est absent (' + $jdk + ')'
    if ((Test-Path -LiteralPath (Join-Path $bin 'java.exe') -PathType Leaf) -and
        (Test-Path -LiteralPath (Join-Path $bin 'javac.exe') -PathType Leaf)) {
        # En tete, une seule fois : un script lance par un autre le trouve deja en tete.
        $reste = @($env:PATH -split ';' | Where-Object { $_ -ne '' -and $_ -ne $bin })
        $env:PATH = (@($bin) + $reste) -join ';'
        $origine = 'le JDK du projet, en tete du PATH de ce processus'
    }
    $java = Get-Command 'java' -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -eq $java) {
        Write-Host ('Java employe : aucun (java introuvable dans le PATH ; ' + $origine + ')')
        return
    }
    $info = New-Object System.Diagnostics.ProcessStartInfo
    $info.FileName = $java.Source
    $info.Arguments = '-version'
    $info.UseShellExecute = $false
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $p = [System.Diagnostics.Process]::Start($info)
    $o = $p.StandardOutput.ReadToEndAsync()
    $e = $p.StandardError.ReadToEndAsync()
    $p.WaitForExit()
    $premiere = (($e.Result + "`n" + $o.Result) -split "`r?`n" | Where-Object { $_.Trim() -ne '' } | Select-Object -First 1)
    Write-Host ('Java employe : ' + $premiere + ' ; ' + $java.Source + ' (' + $origine + ')')
}
