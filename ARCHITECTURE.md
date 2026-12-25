# Architecture

Smart Home Launcher (`de.fabiseitz.launcher`, `GPL-3.0-only`) is a multi-module Android + Compose Desktop + FastAPI + React Web application supporting **Android TV (10-ft D-Pad, `TV_TONAL_GLASS`)**, **Smartphones (M3 Expressive)**, **Windows Desktop (`SmartHomeLauncher.exe`)**, and **Web PWA**.

## Local Modules

| Module | Responsibility |
| --- | --- |
| `:app` | Lifecycle, `MainActivity`, `EcosystemDeepLinkRouter`, `FaserfEcosystemHost`, `FaserfOverlayHost`, `PluginRuntimeBinder` (all 9 built-ins), `GoogleHomeHaFallback`, launcher aliases |
| `:core:ambilight-core` | Pure-JVM spatial color math, dynamic brightness, neutral room presets & HA light client |
| `:core:faserf-common` | Encrypted runtime config (`EcosystemConfigStore`), `TuningConfigStore`, `DeviceModeHelper`, redacted JSON logger |
| `:core:cinema-engine` | V3 native `libmpv`/Media3 engine, GLSL shaders, AFR/HDR/DV output policy, ambient glow |
| `:feature:cinema` | Multi-server Jellyfin/Emby vault, Live TV EPG, Seerr, offline downloads, network-aware bitrate presets |
| `:feature:media-hub-ecosystem` | Native multi-provider `Music` app, SponsorBlock, synced lyrics, `LyricsLiveWallpaperService`, Cast Queue |
| `:feature:video-hub` | 4-tier Video bridge (`SmartTube -> Morphe YT -> ReVanced YT -> Official YT`) |
| `:feature:plugin-store` | Unified Store Hub (`Apps / Plugins / Audio Extensions / AI Studio`), Rhino JS persistence & `PluginFleetSyncEngine` |
| `:feature:app-store` | F-Droid (`search.f-droid.org`), GitHub Releases, multi-APK/split-APK installer, `fullFleet` `gplayapi:3.4.0` |
| `:feature:streaming-hub` | Regional TMDB/Seerr watch-provider hub, `TvContractCompat` Watch-Next & persisted `MediaSession` continuity |
| `:feature:messaging-hub` | Unified WhatsApp/Telegram inbox, `READ_CONTACTS` enrichment, encrypted 50-message ring buffer, TV privacy blur |
| `:feature:google-home` | `Merged / Google Home / Home Assistant` source switcher, Matter commissioning relay & Gemini for Home |
| `:feature:antigravity` | Agent control center, Shizuku AVF onboarding, Zero-G companion |
| `:feature:privatedns` | Private DNS switcher, SSID/VPN/metered auto-switch rule editor, `ConnectivityManager` monitor, QS `TileService` |
| `:feature:pixel-ai` | Local/OmniRoute fallback AI engine, app predictions & suggestion bar |
| `:feature:integrations` | Tailscale, DBF, FinanceHub, OpenWrt, ShieldDNS, AegisBot, Paperless connectors & `hassTokens` WebView bridge |
| `:feature:ha-mqtt-bridge` | HA MQTT bridge, `TvCompanionServer` (`:8765`), `PluginRelayRouter`, `MessagingNotificationBridge`, `RemoteSettingsSyncBridge` |
| `:feature:hermes-jarvis` | `HermesSuperAppScreen`, interactive Hermes virtual apps & TV DreamService |
| `:feature:launcher-ux` | VirtualApps specs, managed-icon suppression, `TvRemoteScreen`, backup sync |
| `:app-desktop` (`desktop/app`) | Compose Desktop super-app: MPV Cinema (Jellyfin/Emby/EPG/Seerr/Downloads/Search), Music, Unified Hubs, `DesktopRelayClient`, `winget`, Rhino sandbox, `PluginFleetSyncEngine` |
| `server/` | FastAPI unified `hermes_hub` + `media_hub`, `/api/v1/launcher/plugins/sync`, Node 24 `sandbox_host.mjs` |
| `web/` | Interactive React/TypeScript SPA (`Hermes`, `Comms`, `SmartHome`, `Media`, `PluginsSync`, `Settings`) |

## Shared Packages (`FaserF/repo-template/android-packages`, `10.0.0` / `10.1.0`)

`settings.gradle.kts` auto-substitutes `../repo-template/android-packages` via `includeBuild`; standalone builds pull `de.faserf:*:10.0.0` on Android (with `app-control-core:10.1.0`) and `de.faserf:*:10.1.0` on Desktop from GitHub Packages.

- `plugin-core` (with embedded pure-JVM **Mozilla Rhino `1.7.15`**, `PluginFleetSyncEngine`, `PluginSecretCrypto`)
- `streaming-hub-core`, `messaging-hub-core`, `app-store-core`, `google-home-core`
- `cast-core`, `cinema-protocol-core`, `video-bridge-core`, `media-core`, `compose-designsystem`, `ecosystem-core`, `updater-core/-ui/-shizuku/-root`, `virtual-apps-core`, `settings-ui`, `tv-remote-core`, `hermes-virtual-apps`, `automation-core`, `agy-core`, `integration-core`, `privatedns-core`, `pixel-ai-core`

## Security, Privacy & Energy Policy

- Secrets live in `EncryptedSharedPreferences` (Android), DPAPI (Windows), and Infisical/env vars (Server). Synced plugin secrets use client-side **AES-256-GCM** wrapped with an `HKDF-SHA256` key derived from the Launcher Login token.
- Server webhook/media endpoints enforce Bearer/HMAC auth and `TRUSTED_PROXY_CIDRS` for forwarded IPs; upstream failures return real `502`/`503` responses.
- `scripts/check-privacy.py` blocks secrets, Tailscale CGNAT IPs (`100.64.*`), personal emails, and local user paths; `scripts/check-branding.py` enforces zero forbidden legacy tokens.
- File size limit: all source/doc/config files `<= 500` lines.

## Detailed Guides

- [Cinema, Music, Video & Encrypted Cast](docs/cinema-music-video-cast.md)
- [Windows Desktop (`:app-desktop`)](docs/windows-desktop.md)
- [Plugins Standard, Rhino Sandbox & Fleet Sync](docs/plugins.md)
- [Plugins Catalog Reference](docs/reference/plugins-catalog.md)
