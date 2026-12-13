<#
.SYNOPSIS
  Runs the server on this computer under the project's public https address, for the release
  APK on any phone, anywhere. Windows; on macOS or Linux use start-server.sh.

.DESCRIPTION
  Needs Docker Desktop (running) and a .env file in the project folder with PUBLIC_URL and
  NGROK_AUTHTOKEN (see .env.example and the README, "Run on a phone, anywhere").

  1. Writes KEYCLOAK_URL=<PUBLIC_URL> to .env: Keycloak puts this address in every sign-in token
     and the server accepts only tokens that carry it.
  2. Creates a support team key in .env if there is none.
  3. Builds the server and starts PostgreSQL, Keycloak, the server, the proxy and the ngrok
     tunnel with docker compose (the first start takes a few minutes).
  4. Checks the server and Keycloak through the public address, as the phone reaches them.

  Only one computer can hold the public address at a time: stop it on the other one first
  (docker compose --profile public down).

.EXAMPLE
  .\scripts\start-server.ps1
#>
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$envFile = Join-Path $root '.env'

if (-not (Test-Path $envFile)) {
    throw "No .env file in $root. Copy .env.example to .env and fill in PUBLIC_URL and NGROK_AUTHTOKEN (README, 'Run on a phone, anywhere')."
}
$lines = [System.Collections.Generic.List[string]]@(Get-Content $envFile)

function Get-EnvValue([string]$name) {
    $line = $lines | Where-Object { $_ -match "^\s*$name\s*=" } | Select-Object -Last 1
    if ($line) { return ($line -replace "^\s*$name\s*=\s*", '').Trim().Trim('"') }
    return ''
}
function Set-EnvValue([string]$name, [string]$value) {
    $kept = @($lines | Where-Object { $_ -notmatch "^\s*$name\s*=" })
    $lines.Clear(); $kept | ForEach-Object { $lines.Add($_) }
    $lines.Add("$name=$value")
}

$publicUrl = Get-EnvValue 'PUBLIC_URL'
$token = Get-EnvValue 'NGROK_AUTHTOKEN'
if (-not $publicUrl -or -not $token) { throw '.env needs PUBLIC_URL and NGROK_AUTHTOKEN (README, "Run on a phone, anywhere").' }
if ($publicUrl -notmatch '^https://') { $publicUrl = "https://$publicUrl" }
$publicUrl = $publicUrl.TrimEnd('/')

Set-EnvValue 'PUBLIC_URL' $publicUrl
Set-EnvValue 'KEYCLOAK_URL' $publicUrl
$supportKey = Get-EnvValue 'SUPPORT_AGENT_KEY'
if (-not $supportKey) {
    $supportKey = -join ((48..57) + (97..122) | Get-Random -Count 20 | ForEach-Object { [char]$_ })
    Set-EnvValue 'SUPPORT_AGENT_KEY' $supportKey
}
[System.IO.File]::WriteAllLines($envFile, [string[]]$lines)
Write-Host "Public address: $publicUrl"

Write-Host 'Building the server and starting everything (the first time takes a few minutes)...'
docker compose --profile public up --build -d --wait
if ($LASTEXITCODE -ne 0) { throw 'docker compose failed; is Docker Desktop running? See: docker compose --profile public logs tunnel' }

# the public address, as the phone reaches it (the header skips ngrok's warning page for this check)
$headers = @{ 'ngrok-skip-browser-warning' = '1' }
$health = $null
for ($i = 0; $i -lt 30 -and -not $health; $i++) {
    try { $health = Invoke-RestMethod "$publicUrl/health" -Headers $headers -TimeoutSec 10 } catch { Start-Sleep -Seconds 2 }
}
if (-not $health) { throw "No answer from $publicUrl/health. See: docker compose --profile public logs tunnel" }
$realm = Invoke-RestMethod "$publicUrl/realms/drivemetrics/.well-known/openid-configuration" -Headers $headers -TimeoutSec 10
Write-Host "Server:   $publicUrl/health -> status $($health.status), database $($health.database)"
Write-Host "Keycloak: tokens are issued by $($realm.issuer)"
if ($realm.issuer -ne "$publicUrl/realms/drivemetrics") {
    throw "Keycloak still issues tokens for $($realm.issuer); run 'docker compose --profile public up -d --force-recreate keycloak server'."
}

Write-Host ''
Write-Host 'Ready. Phones with the release APK built for this address can sign in now.'
Write-Host "Support team page: $publicUrl/support   key: $supportKey"
Write-Host 'Keep this computer awake. Stop with: docker compose --profile public down'
