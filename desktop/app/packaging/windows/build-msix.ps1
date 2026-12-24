#!/usr/bin/env pwsh
# Builds a SmartHomeLauncher-windows.msixbundle for Microsoft Store submission or local signed testing.
#
# Usage:
#   desktop/app/packaging/windows/build-msix.ps1 -X64AppDir <image> [-Arm64AppDir <image>] -Version <X.Y.Z> [-OutputDir <dir>] [-SignCertThumbprint <sha1>]
#   desktop/app/packaging/windows/build-msix.ps1 -Version <X.Y.Z> -EmitManifestOnly [-OutputDir <dir>]

param(
    [string]$X64AppDir,
    [string]$Arm64AppDir,
    [Parameter(Mandatory)][string]$Version,
    [string]$OutputDir = ".",
    [string]$SignCertThumbprint = "",
    [switch]$UseTestCert,
    [switch]$EmitManifestOnly
)

function ConvertTo-MsixVersion {
    param([Parameter(Mandatory)][string]$Version)

    if ($Version -notmatch '^\d+\.\d+\.\d+$') {
        throw "Version must be major.minor.patch; got '$Version'"
    }
    if ($Version -match '^0+\.') {
        throw "Version $Version starts with 0, which Partner Center rejects"
    }
    return "$Version.0"
}

function New-AppxManifest {
    param(
        [Parameter(Mandatory)][string]$MsixVersion,
        [Parameter(Mandatory)][string]$Architecture
    )

    $IdentityName = "FaserF.SmartHomeLauncher"
    $Publisher = "CN=FaserF"
    $PublisherDisplayName = "FaserF"

    return @"
<?xml version="1.0" encoding="utf-8"?>
<Package xmlns="http://schemas.microsoft.com/appx/manifest/foundation/windows10"
         xmlns:uap="http://schemas.microsoft.com/appx/manifest/uap/windows10"
         xmlns:uap3="http://schemas.microsoft.com/appx/manifest/uap/windows10/3"
         xmlns:rescap="http://schemas.microsoft.com/appx/manifest/foundation/windows10/restrictedcapabilities"
         IgnorableNamespaces="uap uap3 rescap">

  <Identity Name="$IdentityName"
            Publisher="$Publisher"
            Version="$MsixVersion"
            ProcessorArchitecture="$Architecture" />

  <Properties>
    <DisplayName>Smart Home Launcher</DisplayName>
    <PublisherDisplayName>$PublisherDisplayName</PublisherDisplayName>
    <Logo>assets\StoreLogo.png</Logo>
  </Properties>

  <Resources>
    <Resource Language="en-us" />
    <Resource Language="de" />
  </Resources>

  <Dependencies>
    <TargetDeviceFamily Name="Windows.Desktop"
                        MinVersion="10.0.17763.0"
                        MaxVersionTested="10.0.26100.0" />
  </Dependencies>

  <Capabilities>
    <rescap:Capability Name="runFullTrust" />
    <Capability Name="internetClient" />
    <Capability Name="privateNetworkClientServer" />
  </Capabilities>

  <Applications>
    <Application Id="SmartHomeLauncher" Executable="SmartHomeLauncher.exe" EntryPoint="Windows.FullTrustApplication">
      <uap:VisualElements DisplayName="Smart Home Launcher"
                          Description="Unified Cinema, Music, Live TV, and Smart Home Desktop Client"
                          BackgroundColor="transparent"
                          Square150x150Logo="assets\Square150x150Logo.png"
                          Square44x44Logo="assets\Square44x44Logo.png">
        <uap:DefaultTile Wide310x150Logo="assets\Wide310x150Logo.png"
                         Square310x310Logo="assets\Square310x310Logo.png" />
        <uap:SplashScreen Image="assets\SplashScreen.png" />
      </uap:VisualElements>
      <Extensions>
        <uap3:Extension Category="windows.protocol">
          <uap3:Protocol Name="faserf-app" Parameters="&quot;%1&quot;" />
        </uap3:Extension>
      </Extensions>
    </Application>
  </Applications>
</Package>
"@
}

function Write-Utf8File {
    param(
        [Parameter(Mandatory)][string]$Path,
        [Parameter(Mandatory)][string]$Content
    )

    [System.IO.File]::WriteAllText($Path, $Content, (New-Object System.Text.UTF8Encoding($false)))
}

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$DesktopRoot = (Resolve-Path (Join-Path $ScriptDir "..\..")).Path
. (Join-Path $ScriptDir "app-image.ps1")

New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
$ResolvedOutput = (Resolve-Path $OutputDir).Path
$MsixVersion = ConvertTo-MsixVersion -Version $Version

if ($EmitManifestOnly) {
    foreach ($Architecture in @("x64", "arm64")) {
        $Emitted = Join-Path $ResolvedOutput "AppxManifest.$Architecture.xml"
        Write-Utf8File -Path $Emitted -Content (New-AppxManifest -MsixVersion $MsixVersion -Architecture $Architecture)
        Write-Host "Created: $Emitted" -ForegroundColor Green
    }
    exit 0
}

$AppDirs = [ordered]@{}
if ($X64AppDir) { $AppDirs["x64"] = (Resolve-Path -LiteralPath $X64AppDir).Path }
if ($Arm64AppDir) { $AppDirs["arm64"] = (Resolve-Path -LiteralPath $Arm64AppDir).Path }
if ($AppDirs.Count -eq 0) {
    throw "Pass -X64AppDir and/or -Arm64AppDir"
}

foreach ($Architecture in $AppDirs.Keys) {
    Assert-AppImage -AppDir $AppDirs[$Architecture] -Architecture $Architecture -Flavor STORE -Version $Version -DesktopRoot $DesktopRoot
}

$SdkRoot = "C:\Program Files (x86)\Windows Kits\10\bin"
$SdkBin = $null
if (Test-Path $SdkRoot) {
    $SdkBin = Get-ChildItem $SdkRoot -Directory |
        Where-Object { $_.Name -as [version] } |
        Sort-Object { [version]$_.Name } -Descending |
        ForEach-Object { Join-Path $_.FullName "x64" } |
        Where-Object { (Test-Path (Join-Path $_ "makeappx.exe")) -and (Test-Path (Join-Path $_ "makepri.exe")) } |
        Select-Object -First 1
}
if (-not $SdkBin) {
    throw "makeappx.exe and makepri.exe not found under $SdkRoot. Install the Windows SDK or pass -EmitManifestOnly."
}
$MakeAppx = Join-Path $SdkBin "makeappx.exe"
$MakePri = Join-Path $SdkBin "makepri.exe"

$StagingRoot = Join-Path $ResolvedOutput "staging-msix"
$PackageDir = Join-Path $StagingRoot "packages"
if (Test-Path $StagingRoot) { Remove-Item $StagingRoot -Recurse -Force }
New-Item -ItemType Directory -Path $PackageDir -Force | Out-Null

$PriConfig = Join-Path $StagingRoot "priconfig.xml"
Invoke-Tool -Tool $MakePri -Arguments @("createconfig", "/cf", $PriConfig, "/dq", "en-US", "/o")
$PriConfigXml = [xml](Get-Content $PriConfig)
$Packaging = $PriConfigXml.resources.packaging
if ($Packaging) {
    $PriConfigXml.resources.RemoveChild($Packaging) | Out-Null
    $PriConfigXml.Save($PriConfig)
}

foreach ($Architecture in $AppDirs.Keys) {
    $Staging = Join-Path $StagingRoot $Architecture
    New-Item -ItemType Directory -Path $Staging -Force | Out-Null
    Copy-Item -Path (Join-Path $AppDirs[$Architecture] "*") -Destination $Staging -Recurse
    $AssetsDir = Join-Path $ScriptDir "assets"
    if (Test-Path $AssetsDir) {
        Copy-Item -Path $AssetsDir -Destination $Staging -Recurse
    }
    Write-Utf8File -Path (Join-Path $Staging "AppxManifest.xml") `
        -Content (New-AppxManifest -MsixVersion $MsixVersion -Architecture $Architecture)
    Invoke-Tool -Tool $MakePri -Arguments @(
        "new", "/pr", $Staging, "/cf", $PriConfig, "/of", (Join-Path $Staging "resources.pri"), "/o"
    )
    Invoke-Tool -Tool $MakeAppx -Arguments @(
        "pack", "/d", $Staging, "/p", (Join-Path $PackageDir "SmartHomeLauncher-$Architecture.msix"), "/o"
    )
}

$Bundle = Join-Path $ResolvedOutput "SmartHomeLauncher-windows.msixbundle"
Invoke-Tool -Tool $MakeAppx -Arguments @("bundle", "/d", $PackageDir, "/p", $Bundle, "/bv", $MsixVersion, "/o")

$EffectiveThumbprint = $SignCertThumbprint
if (-not $EffectiveThumbprint -and $UseTestCert) {
    $TestCert = Get-ChildItem -Path Cert:\CurrentUser\My |
        Where-Object { $_.Subject -eq "CN=FaserF" -and $_.HasPrivateKey } |
        Sort-Object NotAfter -Descending |
        Select-Object -First 1
    if (-not $TestCert) {
        throw "No code-signing cert with Subject 'CN=FaserF' found in Cert:\CurrentUser\My"
    }
    $EffectiveThumbprint = $TestCert.Thumbprint
}
if ($EffectiveThumbprint) {
    $SignTool = Join-Path $SdkBin "signtool.exe"
    if (-not (Test-Path -LiteralPath $SignTool -PathType Leaf)) {
        throw "signtool.exe not found at $SignTool"
    }
    Invoke-Tool -Tool $SignTool -Arguments @("sign", "/fd", "SHA256", "/sha1", $EffectiveThumbprint, "/s", "My", $Bundle)
    Write-Host "Signed: $Bundle (thumbprint $EffectiveThumbprint)" -ForegroundColor Green
}

Remove-Item $StagingRoot -Recurse -Force
Write-Host "Created: $Bundle ($($AppDirs.Keys -join ', '))" -ForegroundColor Green
