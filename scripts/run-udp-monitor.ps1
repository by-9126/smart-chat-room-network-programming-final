$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
java -cp "target/classes;target/lib/*" com.smartchat.cli.UdpMonitor
