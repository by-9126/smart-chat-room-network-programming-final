$ErrorActionPreference = 'Stop'
Set-Location (Join-Path (Split-Path $PSScriptRoot -Parent) 'ai-service')
python -m uvicorn app:app --host 127.0.0.1 --port 5000
