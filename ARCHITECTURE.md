# Architecture

**Smart Home Launcher** (`de.fabiseitz.launcher`, `GPL-3.0-only`) is a multi-surface **Home Control Center & Super-App Hub** — **not just a launcher** — uniting **Android TV (`TV_TONAL_GLASS`)**, **Smartphones (M3 Expressive)**, **Windows Desktop (`SmartHomeLauncher.exe`)**, **Web PWA / Telegram Mini App**, and a **supervised FastAPI + aiohttp Hub Backend (`:8198`)**.

```mermaid
flowchart LR
  TV["Android TV"] --- GW["gateway.py (:8198)"]
  Phone["Android Phone"] --- GW
  Win["Windows Desktop"] --- GW
  Web["React 19 Web PWA"] --- GW
  GW --> MH["media_hub (:8199)"]
  GW --> HH["hermes_hub (:8091)"]
  TV <-->|"MQTT · REST · WS · Cast :48640 · :8765"| Home["Home Assistant · Jellyfin · Google Home · Network"]
  Phone <-->|"MQTT · REST · WS · Cast :48640 · ADB :5555"| Home
```

## Local Modules (23 Gradle Modules + Server + Web)

| Module | Responsibility |
| --- | --- |
| `:app` | Lifecycle, `MainActivity`, `EcosystemDeepLinkRouter`, `FaserfEcosystemHost`, `FaserfOverlayHost`, `PluginRuntimeBinder` (all 58 official plugins: 38 primary + 16 notification/update sources + 4 autonomous assistants; 1 core OS, 47 default-on, 10 opt-in), `GoogleHomeHaFallback`, `FaserfConfigReceiver`, launcher aliases |
| `:core:ambilight-core` | Pure-JVM spatial color math, dynamic brightness, neutral room presets & HA light client |
| `:core:faserf-common` | Encrypted runtime config (`EcosystemConfigStore`), `TuningConfigStore`, `DeviceModeHelper`, redacted JSON logger |
| `:core:cinema-engine` | V3 native `libmpv`/Media3 engine, 13 GLSL shaders, AFR/HDR/DV output policy, ambient glow |
| `:core:video-engine` | Video bridge configuration, backend modes & state models |
| `:feature:cinema` | Multi-server Jellyfin/Emby vault, Live TV 2D EPG, Seerr, offline `WorkManager` downloads, bitrate presets |
| `:feature:media-hub-ecosystem` | Native multi-provider `Music` app, SponsorBlock, synced lyrics, `LyricsLiveWallpaperService`, Android Auto, Cast Queue |
| `:feature:video-hub` | 4-tier Video bridge (`SmartTube → Morphe YT → ReVanced YT → Official YT`), Preview Channels, native player |
| `:feature:shorts-hub` | Vertical Shorts/Reels/TikTok feed with focus/wellbeing limits |
| `:feature:streaming-hub` | Regional TMDB/Seerr watch-provider hub, `TvContractCompat` Watch-Next & persisted `MediaSession` continuity |
| `:feature:plugin-store` | Unified Store Hub (`Apps / Plugins / Audio Extensions / AI Studio`), Rhino JS persistence & `PluginFleetSyncEngine` |
| `:feature:app-store` | F-Droid (`search.f-droid.org`), GitHub Releases, multi-APK/split-APK installer, `fullFleet` `gplayapi:3.4.0` |
| `:feature:messaging-hub` | Unified WhatsApp/Telegram/Signal inbox, `READ_CONTACTS` enrichment, encrypted 50-message ring buffer, TV privacy blur |
| `:feature:google-home` | `Merged / Google Home / Home Assistant` source switcher, Matter commissioning relay & Gemini for Home |
| `:feature:antigravity` | Agent control center, Shizuku AVF onboarding, Zero-G companion & Glance widgets |
| `:feature:privatedns` | Private DNS switcher, SSID/VPN/metered auto-switch rule editor, `ConnectivityManager` monitor, QS `TileService` & widget |
| `:feature:pixel-ai` | Local/OmniRoute fallback AI engine, app predictions, suggestion bar & Android AppFunctions |
| `:feature:integrations` | All 9 connectors (`Tailscale`, `DBF`, `FinanceHub`, `MailHub`, `OpenWrt/WoL`, `ShieldDNS`, `AegisBot`, `Paperless-ngx`, `Cloud Phone`) + Share target & widgets |
| `:feature:ha-mqtt-bridge` | HA MQTT bridge, `TvCompanionServer` (`:8765`), Phone Link, Device Controls, NotificationListener, Accessibility, 3 Routine QS tiles |
| `:feature:hermes-jarvis` | `HermesSuperAppScreen`, 12 Hermes domain virtual apps, Voice Assistant, 2 DreamServices, 4 QS tiles, Glance widget |
| `:feature:launcher-ux` | VirtualApps specs, managed-icon suppression, `TvRemoteScreen`, backup sync |
| `:feature:nexscore` | Opt-in NexScore plugin (`nexscore`): tabletop scoreboards, Volleyball DVV/BVV/Beach PDF reports, AI-bot card games, party decks, Sudoku & Hub multiplayer |
| `:feature:tv-remote` | Dual-transport TV remote (`:8765` WebSocket + Wireless ADB), companion actions & Windows PC remote bridge |
| `:app-desktop` (`desktop/app`) | Compose Desktop super-app: MPV Cinema, Music, Unified Hubs, `DesktopRelayClient`, `winget`, Rhino sandbox, `PluginFleetSyncEngine`, DPAPI |
| `server/` | Supervised `gateway.py` (`:8198`), `media_hub` FastAPI (`:8199`), `hermes_hub` aiohttp (`:8091`), Node.js 24 `sandbox_host.mjs`, opt-in `switchcraft` / `morphe` / `nexscore` routes |
| `web/` | React 19 + TypeScript + Vite PWA & Telegram Mini App (`Overview`, `Media`, `SmartHome`, `RoutineStudio`, `Hermes`, `Comms`, `Antigravity`, `PluginsSync`, `SwitchCraft`, `NexScore`, `Morphe`, `PwaApps`, `Settings`) |

## Shared Packages (`FaserF/repo-template/android-packages`)

`settings.gradle.kts` auto-substitutes `../repo-template/android-packages` via `includeBuild`; standalone builds pull `de.faserf:*:11.x` (`11.2.0`/`11.3.0`) on Android and Desktop from GitHub Packages:

- **Core & Plugins:** `plugin-core` (pure-JVM **Mozilla Rhino `1.7.15`**, `PluginFleetSyncEngine`, `PluginSecretCrypto`, `PluginHttpSecurity`), `virtual-apps-core` (**25 Virtual Apps** registry), `ecosystem-core`, `network-core`, `ai-transport-core`, `integration-core`, `mini-os-kernel`, `config-backup-core`, `device-mesh-core`
- **Hub Domains:** `streaming-hub-core`, `messaging-hub-core`, `app-store-core`, `google-home-core`, `agy-core` (`AgyExecutionMode` / `AgyRelayFallback`), `privatedns-core`, `pixel-ai-core`, `shorts-core`, `wellbeing-core`, `recommendation-core`, `universal-search-core`, `nexscore-core`
- **Media & Control:** `cast-core`, `cinema-protocol-core`, `video-bridge-core`, `media-core`, `tv-remote-core`, `remote-control-core`, `remote-settings-core`, `app-control-core`, `automation-core`, `hermes-virtual-apps`, `pwa-engine-core`
- **UI & Platform:** `compose-designsystem`, `design-tokens`, `settings-ui`, `wallpaper-style-core`, `notify-core`, `notify-android`, `issue-reporter-core`, `updater-core/-ui/-shizuku/-root`
- **Desktop (`desktop-packages`):** `desktop-shell-core`, `desktop-windows-core`, `desktop-remote-agent`

## Security, Privacy & Energy Policy

- Secrets live in `EncryptedSharedPreferences`/Keystore (Android), DPAPI (Windows), and Infisical/env vars (Server). Synced plugin secrets use client-side **AES-256-GCM** with an `HKDF-SHA256` key derived from the Launcher Login token.
- Server webhook/media endpoints enforce Bearer/HMAC auth and `TRUSTED_PROXY_CIDRS` for forwarded IPs; upstream failures return real `502`/`503` responses.
- `scripts/check-privacy.py` scans for leaked credentials, private IP ranges, personal emails, and local user paths; `scripts/check-branding.py` checks forbidden legacy tokens.
- File size limit: all source, doc, and config files `<= 500` lines.

## Detailed Guides

- [Features & All 25 Virtual Apps](docs/features-and-virtual-apps.md)
- [Integrations & Interfaces](docs/integrations-and-interfaces.md)
- [Native Android Capabilities](docs/native-android-capabilities.md)
- [Web PWA & Unified Server Hub](docs/web-and-server-hub.md)
- [Cinema, Music, Video & Encrypted Cast](docs/cinema-music-video-cast.md)
- [Windows Desktop (`:app-desktop`)](docs/windows-desktop.md)
- [Plugins Standard, Rhino Sandbox & Fleet Sync](docs/plugins.md)
- [Plugins Catalog Reference](docs/reference/plugins-catalog.md)
