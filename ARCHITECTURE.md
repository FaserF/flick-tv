# Architecture

Smart Home Launcher (`de.fabiseitz.launcher`) is a multi-module Android application supporting
both Smartphones (Android 16/17 M3 Expressive) and Android TV (10-ft D-Pad, `TV_TONAL_GLASS`).
Detailed ecosystem documentation lives at [https://wiki.fabiseitz.de/en/home](https://wiki.fabiseitz.de/en/home).

## Local Modules

| Module | Responsibility |
| --- | --- |
| `:app` | Lifecycle, `MainActivity`, `FaserfOverlayHost`, `FaserfEcosystemHost`, unified Settings schema builders, virtual app aliases/shortcuts, cast service/receiver |
| `:core:faserf-common` | Encrypted runtime config (`EcosystemConfigStore`), `TuningConfigStore`, `DeviceModeHelper`, redacted JSON logger |
| `:feature:ha-mqtt-bridge` | Home Assistant MQTT bridge, `TvCompanionServer` (`:8765`), `TvCompanionActions`, `TvCompanionExtendedActions` (`CastFrameHub`, screenshots, app stats), `TvCompanionWsHandler` |
| `:feature:hermes-jarvis` | `HermesSuperAppScreen` hosting `VirtualAppsHubGrid` + `HermesVirtualAppRouter` (13 interactive apps) & TV DreamService |
| `:feature:media-hub-ecosystem` | Media Hub (Revera) TV/Phone integration & `FaserfPlaybackController` |
| `:feature:launcher-ux` | `VirtualApps` dock specs, `TvRemoteScreen` hosting `TellyscopeVirtualAppScreen`, remote backup sync |

## Shared Packages (`FaserF/repo-template/android-packages`, `8.4.0`)

`settings.gradle.kts` automatically substitutes local sibling checkouts via `includeBuild("../repo-template/android-packages")`
(used in CI via dual checkout); standalone builds pull `de.faserf:*:8.4.0` from GitHub Packages.

- `compose-designsystem`, `ecosystem-core` (incl. `HermesDomainClient`), `media-core`, `updater-core`, `updater-ui`
- `virtual-apps-core` (Core 4 + 13 Hermes manifests, `ShortcutManagerCompat` + `DONT_KILL_APP` alias bridge, Phone/TV hub grids)
- `settings-ui` (Pixel 11 Pro segmented M3 Expressive + Google TV Streamer `420.dp` → 2-pane split view)
- `tv-remote-core` (clean-room MIT Tellyscope dual-transport, Safety Rule 1 debloat engine, pairing, APK inspector, shell, monitor)
- `hermes-virtual-apps` (13 real interactive adaptive Compose apps + universal router)

## Virtual Apps, Deep Links & Sub-App Shortcuts

- `AndroidManifest.xml` exposes 4 standalone `activity-alias` entrypoints (`.LauncherSettingsAlias`, `.RemoteControlLauncherAlias`, `.MediaHubLauncherAlias`, `.HermesLauncherAlias`) with distinct adaptive vector icons, leanback banners, `LAUNCHER` + `LEANBACK_LAUNCHER` filters, and `faserf.start_surface` metadata.
- `res/xml/shortcuts.xml` + `AliasIconManager.sync()` register static and dynamic `ShortcutManagerCompat` shortcuts targeting `faserf-app://<id>`.
- `FaserfEcosystemHost.handleIncomingIntent()` handles both `faserf-app://<id>` URIs and `faserf.start_surface` extras/metadata in `onCreate` and `onNewIntent`. When opened standalone via alias/shortcut, pressing Back exits cleanly back to the calling launcher (`activity.finish()`).

## Unified Adaptive Settings Routing

- Every Settings entrypoint (TV top tabs, Phone gear, `FlickScreen` `KEYCODE_SETTINGS`, `LauncherSettingsAlias`, `virtual.faserf.launcher`/`settings` tiles) routes through `FaserfOverlayHost` → `UnifiedFaserfSettingsHost` → `AdaptiveFaserfSettingsHost`.
- Builders under `app/src/main/java/app/flick/tv/settings/` map real `EcosystemConfigStore` and `TuningConfigStore` fields into the canonical 6-section order:
  1. Android OS Settings (default TV focus + quick OS chips)
  2. Launcher
  3. Remote Control (Tellyscope)
  4. Media Hub (Revera)
  5. Hermes & Virtual Apps (alias toggles + `requestPinShortcut`)
  6. Updates & About (`https://wiki.fabiseitz.de/en/home`)
- Classic TV sub-panels (`Wallpaper`, `Profiles`, `Theme`, `Weather`, `Backup`, `HomeAssistantSetup`, `Updates`) remain accessible via the Launcher section.

## Companion Server, Safety Rule 1 & Live Casting

- `TvCompanionServer` serves LAN HTTP + RFC-6455 WebSocket (`_faserf-tv._tcp` `:8765`) with bearer auth and SHA-256 device access fingerprints (`/api/v1/access`).
- `GET /api/v1/screenshot` returns PNG via loopback ADB `screencap -p` (503 when unavailable); `GET /api/v1/app_stats` returns per-app CPU/RAM/network summary.
- **Safety Rule 1:** `TvCompanionActions.uninstallApp()` delegates to `CompanionSafetyRules.evaluateUninstall()`; built-in system packages are NEVER passed to `pm uninstall --user 0` (safe debloat candidates route to `pm disable-user --user 0`, protected packages are refused).
- **Phone → TV Cast:** `PhoneCastService` (`mediaProjection` FGS) streams H.264/audio frames to `/ws/cast`, handled by `TvCompanionWsHandler` → `CastFrameHub` → `TvCastReceiverActivity` (`MediaCodec` hardware AVC decoder bound directly to a fullscreen `SurfaceView`).

## Security, Privacy & Energy Policy

- Credentials live strictly in `EncryptedSharedPreferences` backed by Android Keystore.
- Zero private IP addresses, private VPN hostnames, or hardcoded secrets in source or docs (only `127.0.0.1` loopback ADB).
- `HermesDomainClient` honors `HermesEnergyPolicy` (`0%` background CPU when backgrounded, screen off, or in Power Save).
- All logs pass through redacted `FaserfLogger`; zero empty exception handlers.
