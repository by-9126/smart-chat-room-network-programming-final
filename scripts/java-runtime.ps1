# Prefer the portable JDK and keep JAVA_HOME changes local to the command.
$jdk = Get-ChildItem "$PSScriptRoot/../tools" -Directory -Filter 'jdk-25*' -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -match '^jdk-25(\.\d+){0,3}$' } |
    Sort-Object { [version](($_.Name.Substring(4) + '.0.0.0').Split('.')[0..3] -join '.') } -Descending |
    Select-Object -First 1
$homePath = if ($jdk) { $jdk.FullName } elseif ($env:JAVA_HOME) { $env:JAVA_HOME } else {
    Split-Path (Split-Path (Get-Command javac.exe -ErrorAction Stop).Source)
}
$java = Join-Path $homePath 'bin/java.exe'
if (!(Test-Path "$homePath/bin/javac.exe") -or !((& $java --version) -match '^(java|openjdk) 25[. ]')) {
    throw 'Install JDK 25 under tools/jdk-25 or set JAVA_HOME to JDK 25.'
}
function Invoke-ChatMaven {
    $previous = $env:JAVA_HOME
    try {
        $env:JAVA_HOME = $homePath
        & "$PSScriptRoot/../tools/apache-maven-3.9.9/bin/mvn.cmd" @args
    } finally {
        $env:JAVA_HOME = $previous
    }
}
