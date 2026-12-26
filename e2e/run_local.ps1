# SPDX-License-Identifier: GPL-3.0-only
<#
.SYNOPSIS
    Local E2E test runner for SmartHome Launcher (mock, docker, or live via Infisical).
.DESCRIPTION
    Executes faserf-ctl E2E flows across common, desktop, and android suites.
    In live profile, ignores Spotify (FASERF_E2E_SKIP_SPOTIFY=true), uses the
    Infisical-injected YouTube E2E account and HA Dev OIDC test user.
#>
[CmdletBinding()]
param(
    [ValidateSet("mock", "docker", "live")]
    [string]$Profile = "mock",
    [ValidateSet("desktop", "android", "all")]
    [string]$Target = "desktop",
    [string]$OutDir = "e2e/out",
    [string]$InfisicalEnv = "prod"
)

$ErrorActionPreference = "Stop"
New-Item -ItemType Directory -Path $OutDir -Force | Out-Null

$flows = @("e2e/flows/common")
if ($Target -eq "desktop" -or $Target -eq "all") { $flows += "e2e/flows/desktop" }
if ($Target -eq "android" -or $Target -eq "all") { $flows += "e2e/flows/android" }

$mockProc = $null
try {
    $haPort = if ($env:FASERF_E2E_HA_PORT) { $env:FASERF_E2E_HA_PORT } else { "18123" }
    $jellyfinPort = if ($env:FASERF_E2E_JELLYFIN_PORT) { $env:FASERF_E2E_JELLYFIN_PORT } else { "18096" }
    $hubPort = if ($env:FASERF_E2E_HUB_PORT) { $env:FASERF_E2E_HUB_PORT } else { "18198" }

    if ($Profile -eq "mock") {
        $readyFile = Join-Path $OutDir "mock_endpoints.json"
        if (Test-Path $readyFile) { Remove-Item $readyFile -Force }
        $mockProc = Start-Process -FilePath "python" -ArgumentList @(
            "-m", "e2e.fixtures.mock_servers.run_mocks",
            "--ha-port", $haPort,
            "--jellyfin-port", $jellyfinPort,
            "--hub-port", $hubPort,
            "--ready-file", $readyFile
        ) -PassThru -NoNewWindow
        $deadline = (Get-Date).AddSeconds(15)
        while (-not (Test-Path $readyFile) -and (Get-Date) -lt $deadline) {
            Start-Sleep -Milliseconds 200
        }
        if (-not (Test-Path $readyFile)) {
            throw "Mock servers failed to become ready within 15s"
        }
        $ep = Get-Content -Raw -Encoding utf8 $readyFile | ConvertFrom-Json
        $env:FASERF_E2E_PROFILE = "mock"
        $env:FASERF_E2E_HA_URL = $ep.FASERF_E2E_HA_URL
        $env:FASERF_E2E_HA_OIDC_ISSUER = $ep.FASERF_E2E_HA_OIDC_ISSUER
        $env:FASERF_E2E_JELLYFIN_URL = $ep.FASERF_E2E_JELLYFIN_URL
        $env:FASERF_E2E_HUB_URL = $ep.FASERF_E2E_HUB_URL
        $env:FASERF_E2E_SKIP_SPOTIFY = "true"
        & faserf-ctl run @flows --target $Target --out $OutDir --junit (Join-Path $OutDir "junit-$Target.xml")
        exit $LASTEXITCODE
    }

    if ($Profile -eq "docker") {
        docker compose -f e2e/fixtures/docker-compose.yml up -d --wait
        $env:FASERF_E2E_PROFILE = "docker"
        $env:FASERF_E2E_HA_URL = "http://127.0.0.1:$haPort"
        $env:FASERF_E2E_HA_OIDC_ISSUER = "http://127.0.0.1:$haPort/oidc"
        $env:FASERF_E2E_JELLYFIN_URL = "http://127.0.0.1:$jellyfinPort"
        $env:FASERF_E2E_HUB_URL = "http://127.0.0.1:$hubPort"
        $env:FASERF_E2E_SKIP_SPOTIFY = "true"
        & faserf-ctl run @flows --target $Target --out $OutDir --junit (Join-Path $OutDir "junit-$Target.xml")
        exit $LASTEXITCODE
    }

    # Live profile: inject secrets from Infisical, skip Spotify, use HA Dev OIDC + YouTube test account
    $env:FASERF_E2E_PROFILE = "live"
    $env:FASERF_E2E_SKIP_SPOTIFY = "true"
    if (-not $env:FASERF_E2E_YOUTUBE_ACCOUNT_KEY) {
        $env:FASERF_E2E_YOUTUBE_ACCOUNT_KEY = "AGX_COOKIE_ANTIGRAVITYTST"
    }
    & infisical run --env=$InfisicalEnv -- faserf-ctl run @flows --target $Target --out $OutDir --junit (Join-Path $OutDir "junit-$Target.xml")
    exit $LASTEXITCODE
} finally {
    if ($null -ne $mockProc -and -not $mockProc.HasExited) {
        Stop-Process -Id $mockProc.Id -Force -ErrorAction SilentlyContinue
    }
    if ($Profile -eq "docker") {
        docker compose -f e2e/fixtures/docker-compose.yml down -v
    }
}
