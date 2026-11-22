param(
  [ValidateSet('init', 'up', 'status', 'stop', 'reset')]
  [string]$Action = 'status'
)

$ErrorActionPreference = 'Stop'
$standRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$standComposePath = Join-Path $standRoot 'compose.integration.yml'
$standEnvPath = Join-Path $standRoot '.env.integration.local'
$standProject = 'shawarma-client-integration'

if ($Action -eq 'init') {
  if (Test-Path -LiteralPath $standEnvPath) {
    Write-Output 'Integration environment already exists; credentials were preserved.'
    exit 0
  }
  $standDbBytes = [byte[]]::new(32)
  $standJwtBytes = [byte[]]::new(32)
  $standRng = [Security.Cryptography.RandomNumberGenerator]::Create()
  try {
    $standRng.GetBytes($standDbBytes)
    $standRng.GetBytes($standJwtBytes)
  } finally { $standRng.Dispose() }
  $standEnvText = 'CLIENT_INTEGRATION_DB_PASSWORD=' + ([BitConverter]::ToString($standDbBytes).Replace('-', '')) + "`n" +
    'CLIENT_INTEGRATION_JWT_SECRET=' + [Convert]::ToBase64String($standJwtBytes) + "`n"
  [IO.File]::WriteAllText($standEnvPath, $standEnvText, [Text.UTF8Encoding]::new($false))
  Write-Output 'Created ignored .env.integration.local for this isolated stand.'
  exit 0
}

if (!(Test-Path -LiteralPath $standEnvPath)) {
  throw 'Run ./scripts/integration/stand.ps1 init first.'
}

$standComposeExecutable = 'docker'
$standComposePrefix = @('compose')
if ($env:CLIENT_INTEGRATION_COMPOSE_BIN) {
  if (!(Test-Path -LiteralPath $env:CLIENT_INTEGRATION_COMPOSE_BIN -PathType Leaf)) {
    throw 'CLIENT_INTEGRATION_COMPOSE_BIN must point to an existing Compose executable.'
  }
  $standComposeExecutable = $env:CLIENT_INTEGRATION_COMPOSE_BIN
  $standComposePrefix = @()
} else {
  $standDesktopCompose = 'C:\Program Files\Docker\Docker\resources\cli-plugins\docker-compose.exe'
  if (Test-Path -LiteralPath $standDesktopCompose -PathType Leaf) {
    # Desktop can ship Compose while `docker compose` plugin registration is absent.
    $standComposeExecutable = $standDesktopCompose
    $standComposePrefix = @()
  }
}
$standComposeArgs = $standComposePrefix + @('--project-name', $standProject, '--env-file', $standEnvPath, '-f', $standComposePath)
switch ($Action) {
  'up' {
    & $standComposeExecutable @standComposeArgs config --quiet
    if ($LASTEXITCODE -ne 0) { throw 'Integration compose validation failed.' }
    & $standComposeExecutable @standComposeArgs up --detach --build --wait --wait-timeout 240
  }
  'status' { & $standComposeExecutable @standComposeArgs ps }
  'stop' { & $standComposeExecutable @standComposeArgs stop }
  'reset' {
    # Fixed project and fixed compose file limit volume deletion to this stand.
    & $standComposeExecutable @standComposeArgs down --volumes --remove-orphans
    if ($LASTEXITCODE -ne 0) { throw 'Integration stand reset failed.' }
    Write-Output 'Only shawarma-client-integration resources were reset. Run up to seed a fresh DB.'
  }
}
if ($LASTEXITCODE -ne 0) { throw "Integration stand action '$Action' failed." }
