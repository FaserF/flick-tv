# Windows Desktop (`SmartHomeLauncher.exe`)

Smart Home Launcher Desktop (`:app-desktop`, `desktop/app/`) is a **GPL-3.0-only** Compose Desktop Super-App for Windows (`x86_64` and `aarch64`, with Linux dev-host compatibility), targeting **JDK 17–21** and Kotlin `2.0.21` with **zero `--enable-preview` flags**.

## Architecture

- **UI shell**: Adaptive Compose Desktop Material 3 shell (`de.faserf.desktop.ui.DesktopShell`) with a persistent navigation rail, **Force 10-ft TV Mode**, customizable hotkey bindings (`DesktopHotkeyConfig`), and `XInput` controller navigation.
- **Core views**:
  - **Cinema**: Discover, Libraries, Live TV EPG grid, Seerr 4K/per-season requests, Offline Downloads capacity checks, Cross-server search, Cast button, and native `DesktopMpvHost` video overlay.
  - **Music**: 100% native multi-provider hub (Spotify, YouTube Music, Jellyfin/Emby, SoundCloud, Radio) via `DesktopMusicApi` with Range-stream URLs, synced lyrics, and Cast Queue handoff — zero external music app launches.
  - **TV Remote**: Companion client targeting paired Android TVs on LAN port `:8765`.
  - **Hub**: Core-6 Virtual Apps launcher (Cinema, Music, Video, TV Remote, Hermes & Rules, Settings).
  - **Settings**: `CinemaSettings` controls, custom `mpv.conf`, shader presets, display/HDR/WASAPI toggles, hotkeys, Cast paired devices, JSON export, updater, and GPL-3.0 credits.
- **Shared JVM modules**: Consumes `de.faserf:cinema-protocol-core`, `de.faserf:cast-core`, and `de.faserf:plugin-core` directly as pure JVM JARs. Android-only AAR modules (`media-core`, `virtual-apps-core`, `updater-core`) are mirrored by lightweight pure-JVM contracts inside `de.faserf.desktop`.
- **Store & Plugins** (`DesktopPluginHost.kt`, `DesktopPluginSecretVault.kt`, `PluginStoreView.kt`, `DesktopPluginDslRenderer.kt`):
  - Loads bundled HA-style `plugins/` (`media-hub`, `jellyfin`, `seerr`, `homeassistant` — all `builtin: true, removable: false`) plus `plugins/audio-extensions/index.json`.
  - Four tabs inside Settings (`faserf-app://store`): **Official Plugins** (uninstall locked, DPAPI-backed secrets, preference sync), **Audio Extensions**, **GitHub Plugins** (remote repo install/uninstall), and **AI Plugin Studio** (live Server-Driven UI preview & `.zip` export).

## Native `libmpv` & JNA Binding

- **Binding**: Pure **JNA** (`net.java.dev.jna:jna:5.15.0`, `jna-platform:5.15.0`) in `DesktopMpvHost.kt` (`LibMpvApi`) — works cleanly with both Gradle `8.11.1` and `jpackage` on JDK 17 and JDK 21 without FFM preview APIs.
- **Locked artifacts**: `desktop/app/mpv-windows.lock.json` pins SHA-256 checksums for `libmpv-windows-873c45e45159-x86_64.zip` and `libmpv-windows-873c45e45159-aarch64.zip` (plus matching symbol archives).
- **Preloading**: `LibMpvApi.load(...)` preloads the sibling `vulkan-1.dll` before `libmpv-2.dll` so machines without a driver-installed Vulkan loader still initialize cleanly.
- **Rendering & decode**: Configures `vo=gpu-next`, `gpu-api=vulkan,d3d11,auto`, and `hwdec=auto-safe` (D3D11VA/NVDEC/DXVA2 automatic selection).
- **Audio passthrough**: `setAudioPassthrough(true)` sets `audio-spdif=ac3,eac3,dts,dts-hd,truehd` for WASAPI exclusive bitstream output; disabled resets to PCM.
- **Shaders & subtitle fonts**: Resolves bundled GLSL shader chains (`Anime4K`, `ArtCNN`, `NVScaler`) from packaged resources and stages bundled Noto subtitle fonts (`go-noto-current-regular.ttf`, `go-noto-kurrent-hangul.ttf`) plus user-imported fonts into a private cache directory for `--sub-fonts-dir`.

## Display Matching, Recovery & Windowing

- **Refresh-rate & HDR matching** (`WindowsDisplay.kt`, `WindowsDisplayMatching.kt`):
  - Queries progressive modes via `EnumDisplaySettingsExW` and exact fractional rates via `QueryDisplayConfig`.
  - Toggles Windows HDR (`DISPLAYCONFIG_DEVICE_INFO_SET_HDR_STATE` on Windows 11 24H2+, legacy advanced color fallback on earlier builds) and forwards DisplayConfig SDR white level (`target-peak`).
  - Serializes all display switches, settle delays, and restores onto a single daemon thread; HDR switches before mode changes because Windows drops temporary modes on HDR transitions.
- **Crash-safe recovery** (`DisplayRecovery.kt`, `RegistryRecoveryBackend.kt`):
  - Persists original mode and HDR state under `HKCU\Software\FaserF\SmartHomeLauncher\DisplayModeOverride` with markers written **before** any OS mutation.
  - Supports dual-slot handoff staging for conflicting retries when a display was disconnected; runs automatically at startup and on display topology changes.
- **Borderless fullscreen & placement** (`WindowPlacement.kt`):
  - Stores the 44-byte Win32 `WINDOWPLACEMENT` structure under `HKCU\Software\FaserF\SmartHomeLauncher\WindowPlacement`.
  - Preserves pre-fullscreen bounds (including Aero Snap workspace coordinates) when closing from borderless fullscreen.

## Input, Security & Deep Links

- **Gamepads** (`XInputGamepads.kt`): Polls `xinput1_4.dll` via JNA at ~60 Hz while focused, maps buttons/D-Pad/left stick to TV navigation and playback commands, treats held buttons at resume as baseline state, and throttles empty slots to 1 Hz.
- **Accessibility** (`WindowsAccessibility.kt`): Reads `SPI_GETCLIENTAREAANIMATION`, `SPI_GETSCREENREADER`, and `TextScaleFactor`.
- **Deep links** (`Cli.kt`, `LinkRegistration.kt`):
  - Portable builds register `HKCU\Software\Classes\faserf-app` (skipped for MSIX under `WindowsApps` and Inno Setup installs containing `unins000.exe`).
  - `Cli.parse` requires any `faserf-app://` URI to be the **final** argument, blocking quote-splitting injection of `--mpv-opt` / `--mpv-log`.
- **Secrets** (`DesktopSecretStore.kt`): Encrypts credential blobs via Windows **DPAPI** (`Crypt32Util.cryptProtectData` / `cryptUnprotectData`) under `%APPDATA%\FaserF\SmartHomeLauncher\secrets\`; never logs plaintext tokens.
- **External players** (`DesktopPlayerApps.kt`): Optional launch fallback for VLC, mpv, MPC-HC, PotPlayer, or system default with `CommandLineToArgvW` quoting and `.bat`/`.cmd` rejection.

## Bidirectional Cast & Self-Updater

- **Cast (`DesktopCastBridge.kt`, `DesktopCastCoordinator.kt`)**:
  - Uses `JmDNS` over `_faserf-cast._tcp.local.` implementing `cast-core`'s `CastDiscovery` and `CastServiceAdvertiser`.
  - Runs **both** `CastReceiverServer` (default TCP port `48640` with fallback) and `CastSenderClient`, so Windows can cast to TV/Phone and receive Cinema/Music casts with 6-digit ECDH pairing and AES-256-GCM framing.
  - Persists paired peer keys in `cast-paired-peers.json`; never writes media-server access tokens to disk.
- **Self-Updater (`WindowsUpdater.kt`, `Appcast.kt`, `UpdateSignature.kt`)**:
  - Supports signed Ed25519 Appcast feeds (XXE/DTD-disabled XML parser, exact byte-length verification, hardcoded `/SILENT /SP-` arguments).
  - Supports GitHub Releases verified against `SHA256SUMS.txt`.

## Build, Verification & Windows Packaging

```bash
# Compile, test, and package JAR on JDK 17 or JDK 21
./gradlew :app-desktop:test :app-desktop:jar

# Static checks for Windows packaging scripts and branding
python3 desktop/app/packaging/windows/test_windows_packaging.py -v
python3 scripts/check-branding.py --root desktop
```

Windows CI (`windows-latest`) builds and packages release artifacts using `desktop/app/packaging/windows/`:

- `app-image.ps1`: Verifies `SmartHomeLauncher.exe`, `app\SmartHomeLauncher.cfg`, `runtime\bin\server\jvm.dll`, `libmpv-2.dll`, `vulkan-1.dll`, PE machine architecture, manifest flavor/version, absence of `.pdb`/`.lib`/`.exp` files, and bundled license texts (`desktop/app/licenses/`).
- `build-installer.ps1`: Produces `SmartHomeLauncher-windows-x64.exe` (Inno Setup 6 registering `faserf-app://`) and `SmartHomeLauncher-windows-{x64,arm64}-portable.zip`.
- `build-msix.ps1`: Emits unsigned `SmartHomeLauncher-windows.msixbundle` (`FaserF.SmartHomeLauncher`, `runFullTrust`, `internetClient`, `privateNetworkClientServer`, `faserf-app` protocol).

## License

Licensed under **GNU General Public License v3.0 only (`GPL-3.0-only`)**. Third-party attributions and license texts ship in `THIRD_PARTY_NOTICES.md` and `desktop/app/licenses/`.
