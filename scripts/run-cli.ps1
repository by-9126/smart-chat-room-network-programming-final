Set-Location (Split-Path $PSScriptRoot -Parent)
. "$PSScriptRoot/java-runtime.ps1"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
& $java '-Dfile.encoding=UTF-8' '-Dstdout.encoding=UTF-8' -cp "target/classes;target/lib/*" com.smartchat.cli.ChatClient @args
