param([ValidateSet('start','stop','status','logs','check')][string]$Action = 'start')
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    if (-not (Test-Path .env)) { throw 'Скопируйте sre/.env.example в sre/.env и задайте DB_PASSWORD.' }
    $arguments = switch ($Action) {
        start { @('up','-d','--build','--wait','--wait-timeout','180') }
        stop { @('down') }
        status { @('ps') }
        logs { @('logs','--tail','100') }
        check { @('config','--quiet') }
    }
    & docker compose --env-file .env -f compose.yaml @arguments
    if ($LASTEXITCODE -ne 0) { throw "Docker Compose завершился с кодом $LASTEXITCODE" }
} finally { Pop-Location }
