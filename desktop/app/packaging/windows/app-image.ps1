# Dot-sourced by build-installer.ps1 and build-msix.ps1: validates packaged Windows app images
# before wrapping them into an installer, portable archive, or MSIX bundle.
#
# Expected layout produced by Gradle + jpackage:
#   <AppDir>\SmartHomeLauncher.exe
#   <AppDir>\SmartHomeLauncherCtl.exe  (console launcher, --add-launcher win-console=true)
#   <AppDir>\app\SmartHomeLauncher.cfg
#   <AppDir>\runtime\bin\server\jvm.dll
#   <AppDir>\app\resources\mpv\libmpv-2.dll + vulkan-1.dll
#   <AppDir>\app\resources\licenses\*
#   <AppDir>\app\resources\mpv\licenses\*

$PeMachines = @{ "x64" = 0x8664; "arm64" = 0xAA64 }

function Get-PeMachine {
    param([Parameter(Mandatory)][string]$Path)

    $Bytes = [System.IO.File]::ReadAllBytes($Path)
    $Header = [BitConverter]::ToInt32($Bytes, 0x3C)
    if ($Bytes[0] -ne 0x4D -or $Bytes[1] -ne 0x5A -or [BitConverter]::ToUInt32($Bytes, $Header) -ne 0x4550) {
        throw "$Path is not a PE image"
    }
    return [BitConverter]::ToUInt16($Bytes, $Header + 4)
}

function Get-AppJarManifest {
    param([Parameter(Mandatory)][string]$AppDir)

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $Found = @{}
    foreach ($Jar in Get-ChildItem -LiteralPath (Join-Path $AppDir "app") -Filter "app-desktop*.jar") {
        $Zip = [System.IO.Compression.ZipFile]::OpenRead($Jar.FullName)
        try {
            $Entry = $Zip.GetEntry("META-INF/MANIFEST.MF")
            if (-not $Entry) { continue }
            $Reader = New-Object System.IO.StreamReader($Entry.Open())
            try { $Text = $Reader.ReadToEnd() } finally { $Reader.Dispose() }
        } finally {
            $Zip.Dispose()
        }
        $Flavor = [regex]::Match($Text, '(?m)^SmartHomeLauncher-Flavor: *(\S+)\r?$')
        if ($Flavor.Success) {
            $Found[$Jar.Name] = @{
                Flavor = $Flavor.Groups[1].Value
                Version = [regex]::Match($Text, '(?m)^Implementation-Version: *(\S+)\r?$').Groups[1].Value
            }
        }
    }
    if ($Found.Count -ne 1) {
        throw "Expected one app-desktop jar with SmartHomeLauncher-Flavor manifest entry in $AppDir\app, found $($Found.Count)"
    }
    return @($Found.Values)[0]
}

function Assert-AppImage {
    param(
        [Parameter(Mandatory)][string]$AppDir,
        [Parameter(Mandatory)][ValidateSet("x64", "arm64")][string]$Architecture,
        [Parameter(Mandatory)][ValidateSet("SIDELOADED", "STORE")][string]$Flavor,
        [Parameter(Mandatory)][string]$Version,
        [Parameter(Mandatory)][string]$DesktopRoot
    )

    foreach ($Required in @("SmartHomeLauncher.exe", "app\SmartHomeLauncher.cfg", "runtime\bin\server\jvm.dll")) {
        if (-not (Test-Path -LiteralPath (Join-Path $AppDir $Required) -PathType Leaf)) {
            throw "Incomplete $Architecture app image: $AppDir has no $Required"
        }
    }
    $Libmpv = @(Get-ChildItem -LiteralPath (Join-Path $AppDir "app\resources\mpv") -Recurse -Filter "libmpv-2.dll")
    if ($Libmpv.Count -ne 1) {
        throw "Incomplete $Architecture app image: expected one libmpv-2.dll in app\resources\mpv, found $($Libmpv.Count)"
    }
    $VulkanLoader = Join-Path $Libmpv[0].DirectoryName "vulkan-1.dll"
    if (-not (Test-Path -LiteralPath $VulkanLoader -PathType Leaf)) {
        throw "Incomplete $Architecture app image: no vulkan-1.dll beside $($Libmpv[0].FullName)"
    }

    $JdkImportLibraries = @("runtime\lib\jvm.lib", "runtime\lib\jawt.lib")
    $Root = (Resolve-Path -LiteralPath $AppDir).Path.TrimEnd("\")
    $Forbidden = @(Get-ChildItem -LiteralPath $Root -Recurse -File |
        Where-Object { $_.Extension -in @(".pdb", ".lib", ".exp") } |
        ForEach-Object { $_.FullName.Substring($Root.Length + 1) } |
        Where-Object { $JdkImportLibraries -notcontains $_ -and $_ -notmatch '^app\\resources\\(mpv\\)?licenses\\' })
    if ($Forbidden.Count -gt 0) {
        throw "The $Architecture app image carries debug or link files that must not ship: $($Forbidden -join ', ')"
    }

    $BinariesToCheck = @((Join-Path $AppDir "SmartHomeLauncher.exe"), (Join-Path $AppDir "runtime\bin\server\jvm.dll"), $Libmpv[0].FullName, $VulkanLoader)
    $CtlExe = Join-Path $AppDir "SmartHomeLauncherCtl.exe"
    if (Test-Path -LiteralPath $CtlExe -PathType Leaf) {
        $BinariesToCheck += $CtlExe
    } else {
        Write-Host "Note: $Architecture app image has no optional SmartHomeLauncherCtl.exe yet" -ForegroundColor Yellow
    }
    $OmniDeskExe = Join-Path $AppDir "app\resources\omnidesk\gamakay-daemon.exe"
    if (Test-Path -LiteralPath $OmniDeskExe -PathType Leaf) {
        $BinariesToCheck += $OmniDeskExe
    } else {
        Write-Host "Note: $Architecture app image has no bundled gamakay-daemon.exe" -ForegroundColor Yellow
    }
    foreach ($Binary in $BinariesToCheck) {
        $Machine = Get-PeMachine -Path $Binary
        if ($Machine -ne $PeMachines[$Architecture]) {
            throw ("$Binary is built for PE machine 0x{0:X4}, not {1} (0x{2:X4})" -f $Machine, $Architecture, $PeMachines[$Architecture])
        }
    }

    $Manifest = Get-AppJarManifest -AppDir $AppDir
    if ($Manifest.Flavor -ne $Flavor) {
        throw "The $Architecture app image is the $($Manifest.Flavor) build; this package needs $Flavor"
    }
    if ($Manifest.Version -ne $Version) {
        throw "The $Architecture app image is version $($Manifest.Version), not $Version"
    }

    $LicensesDir = Join-Path $DesktopRoot "licenses"
    $Texts = foreach ($Group in (Get-Content -Raw -LiteralPath (Join-Path $LicensesDir "apps.json") | ConvertFrom-Json).windows) {
        $GroupRoot = (Resolve-Path (Join-Path $LicensesDir $Group)).Path
        Get-ChildItem -LiteralPath $GroupRoot -Recurse -File | ForEach-Object { $_.FullName.Substring($GroupRoot.Length + 1) }
    }
    if (-not $Texts) {
        throw "No license texts listed in licenses\apps.json"
    }
    foreach ($Text in $Texts) {
        if (-not (Test-Path -LiteralPath (Join-Path $AppDir "app\resources\licenses\$Text") -PathType Leaf)) {
            throw "Incomplete $Architecture app image: missing license text app\resources\licenses\$Text"
        }
    }
    $MpvLicenses = Join-Path $AppDir "app\resources\mpv\licenses"
    if (-not (Test-Path -LiteralPath $MpvLicenses -PathType Container) -or
        -not (Get-ChildItem -LiteralPath $MpvLicenses -Recurse -File | Where-Object { $_.Length -gt 0 })) {
        throw "Incomplete $Architecture app image: missing libmpv license texts in app\resources\mpv\licenses"
    }
    Write-Host "$Architecture app image verified: $Flavor $Version, $($Texts.Count) license texts" -ForegroundColor Green
}

function Invoke-Tool {
    param(
        [Parameter(Mandatory)][string]$Tool,
        [Parameter(Mandatory)][string[]]$Arguments
    )

    & $Tool @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$(Split-Path -Leaf $Tool) $($Arguments -join ' ') failed with exit code $LASTEXITCODE"
    }
}
