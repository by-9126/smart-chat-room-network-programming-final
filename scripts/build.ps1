$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
& .\tools\apache-maven-3.9.9\bin\mvn.cmd -B -ntp -DskipTests package
exit $LASTEXITCODE
