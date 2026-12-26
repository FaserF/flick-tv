# Native Android Capabilities & Packaging

Beyond its UI surfaces, **Smart Home Launcher** integrates directly into Android OS subsystems — Quick Settings, Home Widgets, Power Menu Device Controls, Digital Assistant, Live Wallpaper, Screensavers, Android Auto, AppFunctions, Share Sheet, Shizuku, and NFC Handoff.

> **Verified against:** `app/src/main/AndroidManifest.xml` and `feature/*/src/main/AndroidManifest.xml`.

---

## Quick Settings Tiles (8 Tiles)

| Tile Label | Service Class | Module | Function |
| :--- | :--- | :--- | :--- |
| **Routine 1** | `AutomationQuickTile1Service` | `:feature:ha-mqtt-bridge` | Trigger configurable Home Assistant / local routine slot 1 |
| **Routine 2** | `AutomationQuickTile2Service` | `:feature:ha-mqtt-bridge` | Trigger configurable routine slot 2 |
| **Routine 3** | `AutomationQuickTile3Service` | `:feature:ha-mqtt-bridge` | Trigger configurable routine slot 3 |
| **Private DNS** | `PrivateDnsTileService` | `:feature:privatedns` | Toggle / cycle Private DNS (DoT) mode with auto-switch awareness |
| **Music Recognition** | `MusicRecognitionTileService` | `:feature:hermes-jarvis` | One-tap audio recognition shortcut |
| **AOD Mode** | `AodModeTileService` | `:feature:hermes-jarvis` | Toggle charging ambient / Always-On Display mode |
| **Tailscale On-Demand** | `TailscaleOnDemandTileService` | `:feature:hermes-jarvis` | Toggle Tailscale VPN connection on demand |
| **Media Wallpaper** | `MediaWallpaperTileService` | `:feature:hermes-jarvis` | Toggle dynamic now-playing wallpaper sync |

---

## Glance Home Screen Widgets (6 Widget Providers)

| Widget | Provider / Class | Module | Displays |
| :--- | :--- | :--- | :--- |
| **Hermes Ambient Hub** | `HermesAmbientHubGlanceWidget` | `:feature:hermes-jarvis` | Ambient status, quick actions & smart-home glance |
| **Media Now Playing** | `FaserfMediaGlanceWidgetReceiver` | `:feature:media-hub-ecosystem` | Track artwork, playback state & transport controls |
| **Tailscale** | `TailscaleGlanceWidgetReceiver` | `:feature:integrations` | VPN status, tailnet summary & toggle |
| **DBF Departures** | `DbfGlanceWidgetReceiver` | `:feature:integrations` | Live transit departure board for favorite stations |
| **Private DNS** | `PrivateDnsGlanceWidgetReceiver` | `:feature:privatedns` | Active Private DNS hostname / ShieldDNS state & quick toggle |
| **Antigravity Agents** | `AgyGlanceWidgets` | `:feature:antigravity` | Agent fleet status & quota widgets |

---

## Ambient, Screensaver & Visual Surfaces

| Surface | Class | Permission / Type | Purpose |
| :--- | :--- | :--- | :--- |
| **TV Ambient Screensaver** | `HermesTvDreamService` | `BIND_DREAM_SERVICE` | Dynamic media backdrop, weather, calendar, news, QR handoff & auto-dimming |
| **Charging Ambient Screensaver** | `HermesChargingAmbientDreamService` | `BIND_DREAM_SERVICE` | Phone/tablet StandBy-style charging display with priority cards |
| **Live Lyrics Wallpaper** | `LyricsLiveWallpaperService` | `BIND_WALLPAPER` | Real-time synced lyrics & dynamic artwork backdrop |
| **Lockscreen Wallpaper Sync** | `WallpaperManager.FLAG_LOCK` | `SET_WALLPAPER` | Optional lockscreen media artwork updates |
| **Ambilight Capture** | `ScreenCaptureService` | `mediaProjection` | Spatial screen color analysis pushing updates to Home Assistant LED strips |

See [Screensaver & Dynamic Wallpapers](screensaver-and-dynamic-wallpaper.md) for dimming policies and widget configuration.

---

## OS Assistant, Device Controls & AI Hooks

| OS Integration | Service / Class | Permission | Purpose |
| :--- | :--- | :--- | :--- |
| **Digital Assistant** | `HermesVoiceInteractionService` / `HermesVoiceSessionService` | `BIND_VOICE_INTERACTION` | Replaces or complements system assistant with Hermes voice commands |
| **Device Controls (Power Menu / Lockscreen)** | `SmartHomeControlsProviderService` | `BIND_CONTROLS` | Surfaces Smart Home devices & routines in Android's native Controls panel |
| **Android AppFunctions** | `FaserfLauncherAppFunctionService` | `BIND_APP_FUNCTION_SERVICE` | Exposes launcher actions to OS-level AI / Pixel AI callers |
| **Android Auto / Media Browser** | `FaserfMediaLibraryService` + `ArtworkContentProvider` | `mediaPlayback` (`MediaLibraryService` / `MediaBrowserService`) | Native multi-provider Music Hub browsing & playback on Android Auto |
| **OS Share Sheet Target** | `PaperlessShareActivity` | `ACTION_SEND` / `SEND_MULTIPLE` (`pdf`, `image/*`) | Share PDFs or scanned photos straight into Paperless-ngx OCR archive |

---

## Background Automation, Remote & Update Services

| Component | Module | Function |
| :--- | :--- | :--- |
| `HaMqttBridgeService` | `:feature:ha-mqtt-bridge` | Persistent `specialUse` foreground service for MQTT discovery, remote & notifications |
| `LauncherNotificationListenerService` | `:feature:ha-mqtt-bridge` | Mirrors media sessions & notifications to TV/Desktop/Messaging Hub |
| `LauncherAccessibilityService` | `:feature:ha-mqtt-bridge` | Optional remote input & launcher automation helper (not required for core home use) |
| `PhoneLinkService` + `MediaProjectionConsentActivity` | `:feature:ha-mqtt-bridge` | Screen streaming, file transfer & device bridge for Desktop/Web Phone Link |
| `PhoneCastService` | `:app` | Background `mediaProjection` Cast sender for phone screen/audio |
| `NotificationService` | `:app` | Persistent notification overlay & delivery handler |
| `MqttBootReceiver` | `:feature:ha-mqtt-bridge` | Restores MQTT bridge after `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` |
| `AutomationScheduleReceiver` | `:feature:ha-mqtt-bridge` | Fires scheduled Routine Studio automations |
| `AutomationTelephonyReceiver` | `:feature:ha-mqtt-bridge` | Call/SMS triggers (`fullFleet` flavor permissions) |
| `FaserfConfigReceiver` | `:app` | `android.permission.DUMP`-guarded ADB config, diagnostics & calibration receiver |
| `CinemaPlayerActivity` (`:player` process) | `:feature:cinema` | Isolated native `libmpv` playback process protecting launcher stability |

### Privileged & System Tooling (Optional)

- **Shizuku (`rikka.shizuku.permission.API_V23`) & Root Updaters:** Silent APK/split-APK updates and Android 17 AVF node management (`updater-shizuku`, `updater-root`).
- **Private DNS Auto-Switch:** `ConnectivityManager` monitor applying SSID/VPN/metered-network DNS rules automatically.
- **NFC Handoff:** `faserf-handoff://tap` intent handler for tap-to-continue media & app transfer.

---

## Per-ABI Packaging & Build Flavors

| Artifact / Flavor | Gradle Flags | Form Factor | Details |
| :--- | :--- | :--- | :--- |
| **`SmartHomeLauncher-v*-arm64.apk`** | `-PtvOnly=false -PtargetAbi=arm64-v8a assembleStandardRelease` | **TV + Phone** (Recommended) | Full dual UI (`leanback` optional), all widgets, Android Auto, QS tiles |
| **`SmartHomeLauncher-v*-arm64-fullfleet.apk`** | `-PtvOnly=false -PtargetAbi=arm64-v8a assembleFullFleetRelease` | **TV + Phone** (Opt-in) | Adds SMS/Call fleet automation permissions & `gplayapi:3.4.0` Store backend |
| **`SmartHomeLauncher-v*-tv-armv7.apk`** | `-PtvOnly=true -PtargetAbi=armeabi-v7a assembleStandardRelease` | **Legacy 32-bit TV** | `BuildConfig.TV_ONLY = true`, `leanback required="true"`, phone-only services stripped |
| **`x86_64`** | `-PtvOnly=false -PtargetAbi=x86_64` | **Emulator / Virtual Testbed** | Full dual experience for CI and virtual Android testing |
| **Universal** | `-PtvOnly=false` | **Multi-ABI Fallback** | Broad compatibility package |

All APKs are verified in CI with `zipalign -c -P 16 -v 4` for **16 KB ELF page-size alignment** and published with `SHA256SUMS.txt`.

---

## Related Documentation

- [Features & Virtual Apps](features-and-virtual-apps.md) — All 25 Virtual Apps & deep links
- [Screensaver & Dynamic Wallpapers](screensaver-and-dynamic-wallpaper.md) — Dimming & wallpaper engine
- [ADB Settings Reference](adb-settings.md) — Full `FaserfConfigReceiver` command list
