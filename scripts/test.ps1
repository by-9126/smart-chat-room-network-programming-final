Set-Location (Split-Path $PSScriptRoot -Parent)
. "$PSScriptRoot/java-runtime.ps1"
Invoke-ChatMaven -B -ntp test
exit $LASTEXITCODE
