# Windows Desktop (`SmartHomeLauncher.exe`)

Smart Home Launcher Desktop (`:app-desktop`, `desktop/app/`) is a **GPL-3.0-only** Compose Desktop Super-App for Windows (`x86_64` and `aarch64`, with Linux dev-host compatibility), targeting **JDK 17–21** and Kotlin `2.0.21` with **zero `--enable-preview` flags**.

## Architecture

- **UI shell**: Adaptive Compose Desktop Material 3 shell (`de.faserf.desktop.ui.DesktopShell`) with a persistent navigation rail, **Force 10-ft TV Mode**, customizable hotkey bindings (`DesktopHotkeyConfig`), and `XInput` controller navigation.
- **Core views**:
  - **Cinema**: Discover, Libraries, interactive **Live TV 2D EPG grid**, **Seerr 4K/per-season requests**, background **Offline Downloads queue**, **Cross-server search**, Jellyfin & Emby auth (password/API token/Quick-Connect), Cast button, and native `DesktopMpvHost` video overlay with interactive Shader/HDR/WASAPI chips.
  - **Music**: 100% native multi-provider hub (Spotify, YouTube Music, Jellyfin/Emby, SoundCloud, Radio) via `DesktopMusicApi` with Range-stream URLs, SponsorBlock auto-skip, active-line synced lyrics, Queue drawer, and Cast Queue handoff.
  - **Unified Hubs & First-Class Routes**: **Store** (Unified Apps/WinGet/Fleet + Launcher Plugins + Audio Extensions + AI Studio), **Streaming**, **Messaging** (dual-transport `DesktopRelayClient` + DPAPI 50-message ring buffer), **Google Home** (`Merged | Google Home | Home Assistant`), **Agents** (`DesktopAgentsPanel`), and **Hermes Chat** (`DesktopHermesChatView`).
  - **TV Remote**: Companion client targeting paired Android TVs on LAN port `:8765`.
  - **Hub**: Virtual Apps launcher linking directly to all core and Wave-2 surfaces.
  - **Settings**: `CinemaSettings` controls, custom `mpv.conf`, shader presets, display/HDR/WASAPI toggles, interactive hotkey rebinding (`hk.openSearch`), Cast paired devices, native file-dialog JSON import/export, `WindowsUpdater` UI, and GPL-3.0 credits.
- **Shared JVM modules**: Consumes `de.faserf:cinema-protocol-core:11.x`, `de.faserf:cast-core:11.x`, `de.faserf:plugin-core:11.x` (with **Mozilla Rhino `1.7.15`** & `PluginFleetSyncEngine`), `de.faserf:agy-core:11.x`, `de.faserf:streaming-hub-core:11.x`, `de.faserf:messaging-hub-core:11.x`, `de.faserf:app-store-core:11.x`, `de.faserf:google-home-core:11.x`, and `de.faserf:desktop-remote-agent:11.x`.
- **Store & Plugins** (`DesktopPluginHost.kt`, `DesktopPluginSyncHelper.kt`, `DesktopPluginSecretVault.kt`, `PluginStoreView.kt`, `DesktopPluginDslRenderer.kt`):
  - Loads all **9** bundled HA-style `plugins/` (`builtin: true, removable: false`) plus `plugins/audio-extensions/index.json`.
  - Unified tabs inside Store (`faserf-app://store`): **Apps & Updates (WinGet + Fleet Push)**, **Official Plugins** (dynamic options + DPAPI secrets), **Audio Extensions**, **GitHub Plugins** (fetch + 1-click install/uninstall), and **AI Plugin Studio** (Rhino sandbox execution, 1-click local install, customize existing plugin, `.zip` export), all synchronized via **Launcher Login** (`/api/v1/launcher/plugins/sync`).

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

## Native Kotlin Remote Agent (`:8000/mcp` + `:8765` Companion v2)

`SmartHomeLauncher.exe` embeds a native Kotlin remote-control plane that replaces external Python `windows-mcp` servers and SSH tunnels for day-to-day automation, diagnostics, and remote desktop control over LAN or Tailnet.

- **Streamable-HTTP MCP (`:8000/mcp`, MCP `2025-03-26`)**: Exposes structured tools, JSON-RPC 2.0 responses, and policy-checked execution directly from the Windows host process without Python or OpenSSH dependencies.
- **Companion v2 REST & WebSocket (`:8765`, `/api/v1/*` & `/ws/remote`)**:
  - `GET /api/v1/info` — device identity, protocol version `2`, capabilities, and HA connection state.
  - `POST /api/v1/pair` — 6-digit rotating PIN exchange returning a paired Bearer token.
  - `GET /api/v1/vitals` & `GET /api/v1/permissions` — RAM, battery/AC, battery saver, active window title, Focus Assist state, and Windows permission snapshot.
  - `POST /api/v1/remote/input`, `GET /api/v1/remote/frame`, `POST /api/v1/system/{action}` — policy-gated input injection, JPEG screen capture, and OS actions (`lock`, `mute`, `sleep`, `monitor_off`, etc.).
  - `/ws/remote` — low-latency bidirectional control channel for touchpad, keyboard, and live telemetry updates.
- **Web Hub Proxy**: The unified server exposes authenticated proxy routes under `/api/v1/remote/windows/{host_id}/...` (`status`, `vitals`, `screenshot`, `input`, `windows`, `processes`, `files`, `shell`, `clipboard`, `notify`, `system/{action}`, `policy`, `audit`) backed by SSRF-validated host registration and rendered via `WindowsPcRemoteCard` (`web/src/components/remote/WindowsPcRemoteCard.tsx`). Incoming Bearer tokens and `telegram_approved` flags pass through verbatim so `401`/`403` enforcement is never bypassed.

### 3-Tier Security Policy & Audit

Every remote capability is classified into one of three tiers and enforced against the host's configured mode:

| Tier | Scope | Default Mode | Allowed Modes |
| :--- | :--- | :--- | :--- |
| **`TIER_0_READ`** | Status, vitals, permissions, window list, process list, clipboard read, audit log | `PAIRED_TOKEN` | `DISABLED`, `LOCAL_PROMPT`, `PAIRED_TOKEN`, `TELEGRAM_APPROVAL` |
| **`TIER_1_INTERACTIVE`** | Notifications/Toasts, media keys, non-destructive window focus/move, remote keys | `PAIRED_TOKEN` | `DISABLED`, `LOCAL_PROMPT`, `PAIRED_TOKEN`, `TELEGRAM_APPROVAL` |
| **`TIER_2_PRIVILEGED`** | Screen capture, pointer/keyboard injection, shell execution, file writes, process kill, lock/power | `TELEGRAM_APPROVAL` | `DISABLED`, `LOCAL_PROMPT`, `PAIRED_TOKEN`, `TELEGRAM_APPROVAL` |

- Blocked `TIER_2_PRIVILEGED` calls return HTTP `403` with `{"ok": false, "blocked": true, "status": "TELEGRAM_APPROVAL_REQUIRED"}` (never silently elevated or skipped).
- Every request, policy decision, caller identity, and outcome is recorded in the local audit endpoint (`/api/v1/remote/audit`).

### 23-Tool `windows-mcp` Replacement Matrix (SSH-less Control)

| # | MCP Tool | Category | Tier | REST Proxy Counterpart |
| :--- | :--- | :--- | :--- | :--- |
| 1 | `desktop_status` | Identity & capabilities | `TIER_0_READ` | `GET /api/v1/remote/windows/{id}/status` |
| 2 | `system_vitals` | RAM, battery, AC, active window | `TIER_0_READ` | `GET /api/v1/remote/windows/{id}/vitals` |
| 3 | `screenshot` | JPEG screen capture (`approved=1`) | `TIER_2_PRIVILEGED` | `GET /api/v1/remote/windows/{id}/screenshot` |
| 4 | `ui_snapshot` | Active UI / window state summary | `TIER_0_READ` | `GET /api/v1/remote/windows/{id}/windows` |
| 5 | `mouse_move` | Move pointer coordinates | `TIER_2_PRIVILEGED` | `POST /api/v1/remote/windows/{id}/input` |
| 6 | `mouse_click` | Primary / secondary / double click | `TIER_2_PRIVILEGED` | `POST /api/v1/remote/windows/{id}/input` |
| 7 | `mouse_drag` | Drag gesture between coordinates | `TIER_2_PRIVILEGED` | `POST /api/v1/remote/windows/{id}/input` |
| 8 | `mouse_scroll` | Vertical / horizontal wheel scroll | `TIER_2_PRIVILEGED` | `POST /api/v1/remote/windows/{id}/input` |
| 9 | `keyboard_type` | Unicode text injection | `TIER_2_PRIVILEGED` | `POST /api/v1/remote/windows/{id}/input` |
| 10 | `keyboard_shortcut` | Key chord / hotkey combo | `TIER_2_PRIVILEGED` | `POST /api/v1/remote/windows/{id}/input` |
| 11 | `window_list` | Enumerate visible top-level windows | `TIER_0_READ` | `GET /api/v1/remote/windows/{id}/windows` |
| 12 | `window_focus` | Bring target window to foreground | `TIER_1_INTERACTIVE` | `POST /api/v1/remote/windows/{id}/windows` |
| 13 | `window_manage` | Minimize, maximize, resize, close | `TIER_1_INTERACTIVE` | `POST /api/v1/remote/windows/{id}/windows` |
| 14 | `process_list` | List running processes & memory | `TIER_0_READ` | `GET /api/v1/remote/windows/{id}/processes` |
| 15 | `process_launch` | Launch approved app / URI | `TIER_2_PRIVILEGED` | `POST /api/v1/remote/windows/{id}/processes` |
| 16 | `process_kill` | Terminate process by PID/name | `TIER_2_PRIVILEGED` | `POST /api/v1/remote/windows/{id}/processes` |
| 17 | `file_list` | Browse directory entries | `TIER_0_READ` | `GET /api/v1/remote/windows/{id}/files` |
| 18 | `file_read` | Read bounded text/binary slice | `TIER_0_READ` | `GET /api/v1/remote/windows/{id}/files` |
| 19 | `file_write` | Write or update target file | `TIER_2_PRIVILEGED` | `POST /api/v1/remote/windows/{id}/files` |
| 20 | `shell_exec` | Run PowerShell / command (guarded) | `TIER_2_PRIVILEGED` | `POST /api/v1/remote/windows/{id}/shell` |
| 21 | `clipboard_get_set` | Read / write system clipboard | `TIER_0_READ` / `TIER_1_INTERACTIVE` | `GET`/`POST /api/v1/remote/windows/{id}/clipboard` |
| 22 | `notify_toast` | Show native Windows Toast alert | `TIER_1_INTERACTIVE` | `POST /api/v1/remote/windows/{id}/notify` |
| 23 | `system_action` | Lock, mute, volume, sleep, monitor off | `TIER_1_INTERACTIVE` / `TIER_2_PRIVILEGED` | `POST /api/v1/remote/windows/{id}/system/{action}` |

Policy configuration and history are exposed via `GET`/`POST /api/v1/remote/windows/{id}/policy` and `GET /api/v1/remote/windows/{id}/audit`.

### Bidirectional Control Matrix

| Source → Target | Transport | Capabilities |
| :--- | :--- | :--- |
| **Windows → Android Phone / TV** | Companion WS `:8765`, Wireless ADB `:5555`, FaserF Cast `:48640` | D-Pad, touchpad, keyboard, app launcher, screenshot, screen-off audio, cast & queue control |
| **Android Phone / TV → Windows** | Companion v2 `:8765` + `/ws/remote`, Web Hub proxy, FaserF Cast `:48640` | Live vitals, Toast notifications, mute/lock, touchpad/input (policy-gated), cast receiver |
| **Home Assistant ↔ Windows** | MQTT Auto-Discovery, Companion v2 `:8765`, HA WebSocket Protocol 1 | Presence/battery/RAM/Focus Assist sensors, mute/lock/monitor controls, notifications, routines |
| **AI Agents / Hub → Windows** | Streamable-HTTP MCP `:8000/mcp` (2025-03-26) | All 23 SSH-less desktop tools with 3-tier policy gate & full audit trail |

## Windows UX Polish

- **Scrollbars & Hover**: Styled desktop scrollbars with consistent pointer hover feedback across lists, drawers, and rail navigation.
- **Context Menus & System Tray**: Native right-click context menus plus persistent tray icon (`DesktopSystemTray.kt`) for quick mute, open, remote PIN rotation, and clean exit.
- **Windows Toasts & Focus Assist**: Native toast notifications (`WindowsToastBridge`) respecting Focus Assist quiet hours (`focus_assist_busy` reported in `/api/v1/vitals`).
- **DPI Clamping & Window Placement**: Multi-monitor DPI-aware scaling clamps and crash-safe `WINDOWPLACEMENT` restoration across Aero Snap and borderless fullscreen states.
- **Keyboard Shortcuts**: Customizable global and in-window hotkeys (`DesktopHotkeyConfig`, e.g., `hk.openSearch`) with interactive rebinding inside Settings.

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

## Related Documentation

- [Features & All 25 Virtual Apps](features-and-virtual-apps.md)
- [Integrations & Interfaces](integrations-and-interfaces.md)
- [Setup Guide](../SETUP.md)
