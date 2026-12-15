Set-Location (Split-Path $PSScriptRoot -Parent)
java '-Dfile.encoding=UTF-8' '-Dstdout.encoding=UTF-8' -cp "target/classes;target/lib/*" com.smartchat.Main
