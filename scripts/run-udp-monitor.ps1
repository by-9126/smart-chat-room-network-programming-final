$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
. "$PSScriptRoot/java-runtime.ps1"
& $java -cp "target/classes;target/lib/*" com.smartchat.cli.UdpMonitor
