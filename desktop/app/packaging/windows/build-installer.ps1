#!/usr/bin/env pwsh
# Packages sideloaded SmartHomeLauncher Windows app images into:
#   SmartHomeLauncher-windows-x64-portable.zip  / SmartHomeLauncher-windows-arm64-portable.zip
#   SmartHomeLauncher-windows-x64.exe           (Inno Setup 6 installer, or multi-arch installer)
#
# Usage:
#   desktop/app/packaging/windows/build-installer.ps1 -X64AppDir <image> [-Arm64AppDir <image>] -Version <X.Y.Z> [-OutputDir <dir>]
#   desktop/app/packaging/windows/build-installer.ps1 ... -EmitScriptOnly
#
# Silent install / upgrade / uninstall (Inno Setup 6):
#   SmartHomeLauncher-windows-x64.exe /VERYSILENT /SUPPRESSMSGBOXES /CURRENTUSER /NORESTART /NORUN=1
#   unins000.exe /VERYSILENT /SUPPRESSMSGBOXES /NORESTART

param(
    [string]$X64AppDir,
    [string]$Arm64AppDir,
    [Parameter(Mandatory)][string]$Version,
    [string]$OutputDir = ".",
    [switch]$EmitScriptOnly
)

function New-InnoSetupScript {
    param(
        [Parameter(Mandatory)][string]$Version,
        [Parameter(Mandatory)][System.Collections.Specialized.OrderedDictionary]$AppDirs,
        [string]$SetupIconFile = ""
    )

    # Unique stable GUID for Smart Home Launcher Desktop uninstall/elevation tracking.
    $AppGuid = '8f3c6b21-4a92-4d17-b84e-29d7f51c04ab'
    $SetupIconLine = if ($SetupIconFile -and (Test-Path -LiteralPath $SetupIconFile -PathType Leaf)) {
        "SetupIconFile=$SetupIconFile"
    } else {
        "; SetupIconFile not present"
    }

    if ($AppDirs.Count -eq 2) {
        $ArchAllowed = 'x64compatible arm64'
        $OutputBase = 'SmartHomeLauncher-windows-installer'
        $FilesSection = @"
Source: "$($AppDirs['x64'])\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs; Check: IsX64
Source: "$($AppDirs['arm64'])\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs solidbreak; Check: IsArm64
"@
    } elseif ($AppDirs.Contains('x64')) {
        $ArchAllowed = 'x64compatible'
        $OutputBase = 'SmartHomeLauncher-windows-x64'
        $FilesSection = "Source: ""$($AppDirs['x64'])\*""; DestDir: ""{app}""; Flags: ignoreversion recursesubdirs createallsubdirs"
    } else {
        $ArchAllowed = 'arm64'
        $OutputBase = 'SmartHomeLauncher-windows-arm64'
        $FilesSection = "Source: ""$($AppDirs['arm64'])\*""; DestDir: ""{app}""; Flags: ignoreversion recursesubdirs createallsubdirs"
    }

    return @"
#define Name "Smart Home Launcher"
#define Version "$Version"
#define Publisher "FaserF"
#define ExeName "SmartHomeLauncher.exe"
#define CtlExeName "SmartHomeLauncherCtl.exe"

[Setup]
AppId={{$AppGuid}
AppName={#Name}
AppVersion={#Version}
VersionInfoVersion={#Version}
AppPublisher={#Publisher}
DefaultDirName={autopf}\{#Name}
DefaultGroupName={#Name}
AllowNoIcons=yes
OutputBaseFilename=$OutputBase
$SetupIconLine
UninstallDisplayIcon={app}\{#ExeName}
Compression=lzma
SolidCompression=yes
WizardStyle=modern
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=commandline
CloseApplications=yes
RestartApplications=no
UsePreviousTasks=no
ArchitecturesAllowed=$ArchAllowed
ArchitecturesInstallIn64BitMode=$ArchAllowed

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[CustomMessages]
ElevationRequired=Smart Home Launcher is installed in %1, which requires administrator privileges to update.%n%nRe-run this installer as administrator.

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked
Name: "autostart"; Description: "Start Smart Home Launcher minimized with Windows"; GroupDescription: "Windows Integration:"
Name: "firewall"; Description: "Allow Phone Link & Companion ports in Windows Firewall (TCP 8765/8766, UDP 5353)"; GroupDescription: "Windows Integration:"; Flags: unchecked

[InstallDelete]
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
$FilesSection

[Registry]
Root: HKA; Subkey: "Software\Classes\faserf-app"; ValueType: string; ValueName: ""; ValueData: "URL:Smart Home Launcher"; Flags: uninsdeletekey
Root: HKA; Subkey: "Software\Classes\faserf-app"; ValueType: string; ValueName: "URL Protocol"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\faserf-app\DefaultIcon"; ValueType: string; ValueName: ""; ValueData: """{app}\{#ExeName}"",0"
Root: HKA; Subkey: "Software\Classes\faserf-app\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\{#ExeName}"" ""%1"""
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "SmartHomeLauncher"; ValueData: """{app}\{#ExeName}"" --minimized"; Flags: uninsdeletevalue; Tasks: autostart

[Icons]
Name: "{group}\{#Name}"; Filename: "{app}\{#ExeName}"; AppUserModelID: "FaserF.SmartHomeLauncher"
Name: "{group}\{cm:UninstallProgram,{#Name}}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#Name}"; Filename: "{app}\{#ExeName}"; Tasks: desktopicon

[Run]
Filename: "netsh"; Parameters: "advfirewall firewall add rule name=""SmartHomeLauncher Companion 8765"" dir=in action=allow protocol=TCP localport=8765 profile=private,domain"; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "netsh"; Parameters: "advfirewall firewall add rule name=""SmartHomeLauncher PhoneLink 8766"" dir=in action=allow protocol=TCP localport=8766 profile=private,domain"; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "netsh"; Parameters: "advfirewall firewall add rule name=""SmartHomeLauncher mDNS 5353"" dir=in action=allow protocol=UDP localport=5353 profile=private,domain"; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "{app}\{#ExeName}"; Description: "{cm:LaunchProgram,{#Name}}"; Flags: nowait postinstall; Check: not IsNoRun

[Code]
const
  UninstallSubkey = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{$AppGuid}_is1';
  LegacyHermesSubkey = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{8D4F51D2-9072-4E2A-9D2B-411F5B789A1C}_is1';
  ProtocolSubkey = 'Software\Classes\faserf-app';
  WriteProbeName = 'smarthomelauncher-write-probe.tmp';

procedure UninstallLegacyHermesSuperApp;
var
  UninstallPath: String;
  ResultCode: Integer;
begin
  RegDeleteValue(HKCU, 'Software\Microsoft\Windows\CurrentVersion\Run', 'HermesSuperApp');
  if not RegQueryStringValue(HKCU, LegacyHermesSubkey, 'QuietUninstallString', UninstallPath) then
    if not RegQueryStringValue(HKCU, LegacyHermesSubkey, 'UninstallString', UninstallPath) then
      if not RegQueryStringValue(HKLM, LegacyHermesSubkey, 'QuietUninstallString', UninstallPath) then
        if not RegQueryStringValue(HKLM, LegacyHermesSubkey, 'UninstallString', UninstallPath) then
          Exit;
  UninstallPath := RemoveQuotes(UninstallPath);
  if FileExists(UninstallPath) then
    Exec(UninstallPath, '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
end;

function IsNoRun: Boolean;
begin
  Result := ExpandConstant('{param:NORUN|0}') = '1';
end;

function IsX64: Boolean;
begin
  Result := not IsArm64;
end;

function PreviousInstallDir: String;
var
  Dir: String;
begin
  Result := '';
  if RegQueryStringValue(HKCU, UninstallSubkey, 'Inno Setup: App Path', Dir) then
    Result := Dir
  else if RegQueryStringValue(HKLM, UninstallSubkey, 'Inno Setup: App Path', Dir) then
    Result := Dir;
end;

function PathIsWritable(const Path: String): Boolean;
var
  Dir, Probe: String;
begin
  Dir := RemoveBackslashUnlessRoot(Path);
  if not DirExists(Dir) then
    Dir := ExtractFileDir(Dir);
  if (Dir = '') or not DirExists(Dir) then begin
    Result := True;
    Exit;
  end;
  Probe := AddBackslash(Dir) + WriteProbeName;
  Result := SaveStringToFile(Probe, '', False);
  if Result then
    DeleteFile(Probe);
end;

function QuoteIfNeeded(const S: String): String;
begin
  if Pos(' ', S) > 0 then
    Result := '"' + S + '"'
  else
    Result := S;
end;

function ForwardedParams: String;
var
  I: Integer;
  P: String;
begin
  Result := '';
  for I := 1 to ParamCount do begin
    P := ParamStr(I);
    if (P <> '') and
       (CompareText(P, '/ALLUSERS') <> 0) and
       (CompareText(P, '/CURRENTUSER') <> 0) and
       (CompareText(Copy(P, 1, 5), '/DIR=') <> 0) then
      Result := Result + QuoteIfNeeded(P) + ' ';
  end;
end;

function InitializeSetup: Boolean;
var
  PreviousDir, Params: String;
  ErrorCode: Integer;
begin
  Result := True;
  if IsAdminInstallMode or (ExpandConstant('{param:ELEVATED|0}') = '1') then
    Exit;
  PreviousDir := PreviousInstallDir;
  if (PreviousDir = '') or PathIsWritable(PreviousDir) then
    Exit;
  Params := ForwardedParams + '/ALLUSERS /ELEVATED=1 /DIR=' +
    QuoteIfNeeded(RemoveBackslashUnlessRoot(PreviousDir));
  Result := False;
  if ShellExec('runas', ExpandConstant('{srcexe}'), Params, '', SW_SHOW, ewNoWait, ErrorCode) then
    Exit;
  SuppressibleMsgBox(FmtMessage(CustomMessage('ElevationRequired'), [PreviousDir]),
    mbCriticalError, MB_OK, IDOK);
end;

procedure CurStepChanged(CurStep: TSetupStep);
var
  PreviousDir, PreviousGroup: String;
begin
  if CurStep = ssPostInstall then
  begin
    UninstallLegacyHermesSuperApp;
    if IsAdminInstallMode then
    begin
      if RegQueryStringValue(HKCU, UninstallSubkey, 'Inno Setup: App Path', PreviousDir) and
         (CompareText(RemoveBackslashUnlessRoot(PreviousDir),
                      RemoveBackslashUnlessRoot(ExpandConstant('{app}'))) = 0) then
      begin
        if not RegQueryStringValue(HKCU, UninstallSubkey, 'Inno Setup: Icon Group', PreviousGroup) then
          PreviousGroup := '';
        RegDeleteKeyIncludingSubkeys(HKCU, UninstallSubkey);
        RegDeleteKeyIncludingSubkeys(HKCU, ProtocolSubkey);
        if PreviousGroup <> '' then
          DelTree(ExpandConstant('{userprograms}') + '\' + PreviousGroup, True, True, True);
      end;
    end;
  end;
end;
"@
}

function Find-Tool {
    param(
        [Parameter(Mandatory)][string]$Command,
        [Parameter(Mandatory)][string[]]$Paths,
        [Parameter(Mandatory)][string]$ChocoPackage
    )

    $Found = Get-Command $Command -ErrorAction SilentlyContinue
    if ($Found) { return $Found.Source }
    foreach ($Path in $Paths) {
        if (Test-Path -LiteralPath $Path -PathType Leaf) { return $Path }
    }
    if (-not (Get-Command choco -ErrorAction SilentlyContinue)) {
        throw "$Command not found in PATH or at $($Paths -join ', '), and Chocolatey is unavailable for $ChocoPackage"
    }
    Invoke-Tool -Tool "choco" -Arguments @("install", $ChocoPackage, "-y")
    foreach ($Path in $Paths) {
        if (Test-Path -LiteralPath $Path -PathType Leaf) { return $Path }
    }
    throw "$ChocoPackage installed, but $Command is not at $($Paths -join ', ')"
}

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$DesktopRoot = (Resolve-Path (Join-Path $ScriptDir "..\..")).Path
. (Join-Path $ScriptDir "app-image.ps1")

if ($Version -notmatch '^\d+\.\d+\.\d+$') {
    throw "Version must be major.minor.patch; got '$Version'"
}
$AppDirs = [ordered]@{}
if ($X64AppDir) { $AppDirs["x64"] = (Resolve-Path -LiteralPath $X64AppDir).Path }
if ($Arm64AppDir) { $AppDirs["arm64"] = (Resolve-Path -LiteralPath $Arm64AppDir).Path }
if ($AppDirs.Count -eq 0) {
    throw "Pass -X64AppDir and/or -Arm64AppDir"
}

New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
$ResolvedOutput = (Resolve-Path $OutputDir).Path
$SetupScript = Join-Path $ResolvedOutput "setup.iss"
$Utf8Bom = New-Object System.Text.UTF8Encoding($true)

$SetupIcon = Join-Path $DesktopRoot "icons\SmartHomeLauncher.ico"

if ($EmitScriptOnly) {
    [System.IO.File]::WriteAllText($SetupScript, (New-InnoSetupScript -Version $Version -AppDirs $AppDirs -SetupIconFile $SetupIcon), $Utf8Bom)
    Write-Host "Created: $SetupScript" -ForegroundColor Green
    exit 0
}

foreach ($Architecture in $AppDirs.Keys) {
    Assert-AppImage -AppDir $AppDirs[$Architecture] -Architecture $Architecture -Flavor SIDELOADED -Version $Version -DesktopRoot $DesktopRoot
}

$Iscc = Find-Tool -Command "ISCC" -Paths @(
    "C:\Program Files (x86)\Inno Setup 6\ISCC.exe",
    (Join-Path $env:LOCALAPPDATA "Programs\Inno Setup 6\ISCC.exe")
) -ChocoPackage "innosetup"

foreach ($Architecture in $AppDirs.Keys) {
    $PortableZip = Join-Path $ResolvedOutput "SmartHomeLauncher-windows-$Architecture-portable.zip"
    if (Test-Path -LiteralPath $PortableZip) { Remove-Item -LiteralPath $PortableZip -Force }
    Compress-Archive -Path (Join-Path $AppDirs[$Architecture] "*") -DestinationPath $PortableZip -CompressionLevel Optimal
    Write-Host "Created: $PortableZip" -ForegroundColor Green
}

[System.IO.File]::WriteAllText($SetupScript, (New-InnoSetupScript -Version $Version -AppDirs $AppDirs -SetupIconFile $SetupIcon), $Utf8Bom)
Invoke-Tool -Tool $Iscc -Arguments @("/Q", "/O$ResolvedOutput", $SetupScript)
Remove-Item -LiteralPath $SetupScript -Force
Write-Host "Created installer in $ResolvedOutput ($($AppDirs.Keys -join ', '))" -ForegroundColor Green
