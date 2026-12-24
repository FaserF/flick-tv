# Architecture

Smart Home Launcher (`de.fabiseitz.launcher`, `GPL-3.0-only`) is a multi-module Android + Compose Desktop
application supporting **Android TV (10-ft D-Pad, `TV_TONAL_GLASS`)**, **Smartphones (M3 Expressive)**,
and **Windows Desktop (`SmartHomeLauncher.exe`)**.

## Local Modules

| Module | Responsibility |
| --- | --- |
| `:app` | Lifecycle, `MainActivity`, `FaserfOverlayHost`, `FaserfEcosystemHost`, Core-6 aliases, `NsdCastDiscovery`, unified Settings builders, per-ABI TV-only overlay |
| `:core:faserf-common` | Encrypted runtime config (`EcosystemConfigStore`), `TuningConfigStore`, `DeviceModeHelper`, redacted JSON logger |
| `:core:cinema-engine` | V3 native `libmpv` Android engine, GLSL shaders (Anime4K/ArtCNN/NVScaler), AFR/HDR/DV output policy, ambient glow |
| `:feature:cinema` | Multi-server Jellyfin/Emby vault, Discover/Libraries/Live TV EPG/Seerr/Downloads/Search UI, isolated `:player` process |
| `:feature:media-hub-ecosystem` | 100% native multi-provider `Music` Virtual App (Spotify, YT Music, Jellyfin/Emby, SoundCloud, Radio) + `CastItem.MusicQueue` |
| `:feature:video-hub` | Core-6 `Video` Virtual App consuming 4-tier `video-bridge-core` (SmartTube → Morphe YT → ReVanced YT → Official YT) |
| `:feature:plugin-store` | Unified **Store & Plugins** (`faserf-app://store`), bundled HA-style `plugins/`, Audio Extensions, GitHub plugins & AI Plugin Studio |
| `:feature:ha-mqtt-bridge` | Home Assistant MQTT bridge, `TvCompanionServer` (`:8765`), safety-guarded actions, notifications & frame casting |
| `:feature:hermes-jarvis` | `HermesSuperAppScreen` hosting `VirtualAppsHubGrid` + 13 interactive Hermes apps & TV DreamService |
| `:feature:launcher-ux` | `VirtualApps` Core-6 specs, `DefaultAppLayoutPolicy` managed-icon suppression, `TvRemoteScreen`, backup sync |
| `:app-desktop` (`desktop/app`) | Compose Desktop Windows super-app with JNA `libmpv-2.dll`, display matching/recovery, XInput, DPAPI, `JmDNS` Cast |

## Shared Packages (`FaserF/repo-template/android-packages`, `8.10.0`)

`settings.gradle.kts` automatically substitutes local sibling checkouts via `includeBuild("../repo-template/android-packages")`;
standalone builds pull `de.faserf:*:8.10.0` from GitHub Packages.

- `cast-core` (pure Kotlin JVM): ECDH commitment pairing, AES-256-GCM RFC-6455 WebSocket `CastReceiverServer` / `CastSenderClient`, discovery contracts
- `cinema-protocol-core` (pure Kotlin JVM): Jellyfin/Emby multi-server API, Seerr v1, ratings, ~49 `CinemaSettings`, deep links, offline sync rules
- `video-bridge-core` (Android library): 4-tier YouTube backend resolver, Preview Channels reader, search provider parser, intent builder
- `media-core`: Multi-provider Music API, synced lyrics & SponsorBlock segments
- `compose-designsystem`, `ecosystem-core`, `updater-core`, `updater-ui`, `virtual-apps-core` (Core-6 + 13), `settings-ui`, `tv-remote-core`, `hermes-virtual-apps`, `automation-core`

## Per-ABI Form-Factor Optimization

- **`-PtvOnly=true -PtargetAbi=armeabi-v7a`**: Activates `app/src/tvOnly/AndroidManifest.xml` (`android.software.leanback required="true"`, removes `PhoneCastService`, Glance widget, CarAppService, Live Wallpaper) and sets `BuildConfig.TV_ONLY = true` so R8 strips phone UI paths.
- **`-PtvOnly=false -PtargetAbi=arm64-v8a` / `x86_64` / universal**: Keeps both Android TV and Smartphone/Tablet shells (`BuildConfig.TV_ONLY = false`).

## Core-6 Aliases & Deep Links

- `.LauncherSettingsAlias` (`settings`), `.RemoteControlLauncherAlias` (`tv_remote`), `.CinemaLauncherAlias` (`cinema`), `.MusicLauncherAlias` (`music`), `.VideoLauncherAlias` (`video`), `.HermesLauncherAlias` (`hermes`).
- Deep links use `faserf-app://<id>`; legacy `faserf-app://media_hub` forwards seamlessly to `Cinema`.
- Raw YouTube/SmartTube/Spotify/YouTube Music launcher icons are automatically hidden by `DefaultAppLayoutPolicy.shouldHideManagedIcon()` when native `Video`/`Music` surfaces are active.

## Security, Zero-Brand & Energy Policy

- Credentials live in `EncryptedSharedPreferences` (Android) or DPAPI (Windows); `CastPairedPeerStore` never persists media-server tokens.
- `scripts/check-branding.py` enforces zero forbidden legacy brand strings across source, resources, workflows, and docs.
- `scripts/check-privacy.py` enforces zero private domains, tailnet IPs, or secrets in public files.
- `HermesDomainClient` honors `HermesEnergyPolicy` (`0%` background CPU while idle).

## Detailed Guides

- [Cinema, Music, Video & Encrypted Cast](docs/cinema-music-video-cast.md)
- [Windows Desktop (`:app-desktop`)](docs/windows-desktop.md)
- [Plugins Standard & AI Plugin Studio](docs/plugins.md)
