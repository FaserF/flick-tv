# Dynamic Media Wallpapers, Auto-Dimming & Rich Widgets

The launcher provides an opt-out (enabled by default) dynamic wallpaper engine shared across **Android TV Screensaver (`DreamService`)**, **Smartphone Lockscreen (`WallpaperManager.FLAG_LOCK`)**, **Native Android Live Wallpaper (`WallpaperService`)**, and **Quick Settings Tiles**.

Core policy logic and rich weather/calendar parsers are centralized in **`FaserF/repo-template`**:

- `de.faserf:wallpaper-style-core` (`MediaWallpaperModels`, `MediaWallpaperPolicy`, `ScreensaverDimmingConfig`)
- `de.faserf:integration-core` (`RichWeatherWarningParser`, `LiveIntegrationFormatter`)

---

## Architecture & Source Priority

| Priority | Source | Metadata / Backdrop Hint |
|---|---|---|
| 100 | Integrated Music Player | Track/artist/album + Hermes Hub `/api/v1/media/backdrop` |
| 95 | Integrated Cinema (Jellyfin) | `Items/{id}/Images/Backdrop/0` + `Primary` |
| 90 | Integrated Video Hub (YouTube) | `maxresdefault.jpg` → `sddefault.jpg` → `hqdefault.jpg` |
| 70 | Local Android `MediaSession` | URI artwork or in-memory bitmap bridge (filtered by excluded apps) |
| 40 | Home Assistant `media_player.*` | Remote room/speaker playback via Hub or direct HA `/api/states` |

### Intelligent Artwork Composition

- **Full-Bleed Fanart (`FULL_BLEED_FANART`)**: Selected when high-resolution fanart or backdrop artwork matches the target screen orientation (landscape TV or portrait phone).
- **Ambient Blur Composite (`AMBIENT_BLUR_COMPOSITE`)**: Selected for square album covers or mismatched orientations. Renders a downscaled, multi-pass blurred, palette-tinted background with a softly shadowed cover frame positioned so the lockscreen clock and TV widgets remain unobstructed.

### Grace Periods & Guardrails

- **Playing**: Overrides immediately (debounced by `3s` on rapid track skips for `FLAG_LOCK` writes).
- **Paused**: Holds artwork for `5 min` before smoothly reverting to normal ambient wallpaper or the Home Assistant WebView dashboard.
- **Stopped / Idle**: Reverts after `15 s`.
- **Battery Saver & Exclusions**: Phone `FLAG_LOCK` respects `PowerManager.isPowerSaveMode` and excludes browsers, dialers, and voice recorders by default.

---

## Backend Endpoint (`server/hermes_hub`)

`GET /api/v1/media/backdrop?artist=...&title=...&album=...&media_type=...&artwork_url=...&video_id=...`

- 6-hour in-memory TTL cache (max 512 entries).
- Resolution chain: YouTube `maxresdefault` → TheAudioDB artist fanart/wide thumb → Deezer `picture_xl` → iTunes 1200×1200 → direct `artwork_url`.

---

## Native Smartphone Integration

1. **Zero-Setup Lockscreen (`DynamicLockscreenWallpaperController`)**: Updates `WallpaperManager.FLAG_LOCK` automatically and restores `UnifiedWallpaperStore` wallpaper after grace periods expire.
2. **Native Live Wallpaper (`MediaAdaptiveLiveWallpaperService`)**: Selectable from Android's **Wallpaper & Style** picker; supports smooth Canvas crossfades, subtle Ken Burns, and `onComputeColors()` (API 27+) for native Android Lockscreen clock & Material You palette updates. Automatically suppresses `FLAG_LOCK` writes when active.
3. **Material You Accent Sync**: Syncs the extracted media accent seed color with `MaterialYouPrefsStore` while playing and restores the original seed on stop/idle.
4. **Quick Settings Tile (`MediaWallpaperTileService`)**: 1-tap opt-out toggle in Android's Control Center showing the active track title as tile subtitle (API 29+).

---

## Configurable Settings (All Opt-Out Enabled by Default)

All settings are exposed in **Settings → Media & Screensaver**, **Phone Settings**, and remote config (`EcosystemConfigKeys`):

| Key | Type | Default | Range | Description |
|---|---|---|---|---|
| `dynamic_media_wallpaper_enabled` | Bool | `true` | `true`/`false` | Master toggle for media-adaptive screensaver & lockscreen |
| `dynamic_media_lockscreen_enabled` | Bool | `true` | `true`/`false` | Enable automatic phone `FLAG_LOCK` updates |
| `dynamic_media_monet_sync_enabled` | Bool | `true` | `true`/`false` | Sync phone Material You accent seed with active cover art |
| `dynamic_media_include_ha_players` | Bool | `true` | `true`/`false` | Allow Home Assistant `media_player.*` as fallback source |
| `dynamic_media_excluded_packages` | String | browsers/dialer/recorder | CSV | Package names ignored for dynamic wallpaper |
| `screensaver_auto_dim_enabled` | Bool | `true` | `true`/`false` | Progressively dim screensaver to save power |
| `screensaver_auto_dim_start_minutes` | Int | `10` | `0–120` | Minutes before dimming starts |
| `screensaver_auto_dim_ramp_minutes` | Int | `20` | `1–120` | Fade duration to reach minimum brightness |
| `screensaver_auto_dim_min_percent` | Int | `30` | `10–80` | Minimum screensaver brightness floor (%) |
| `time_format_mode` | Enum | `24h` | `24h`, `12h`, `system` | Clock format across screensaver, launcher & live wallpapers |
| `date_format_mode` | Enum | `dd.MM.yyyy` | `dd.MM.yyyy`, `yyyy-MM-dd`, `MM/dd/yyyy`, `locale_long` | Date format across screensaver, launcher & live wallpapers |

---

## Rich Intelligent Widgets

- **Weather Warnings (`RichWeatherWarningParser`)**: Parses full DWD/MetAlarm/NWS attributes (`warning_1_level`, `warning_1_headline`, `warning_1_description`, `warning_1_instruction`, `warning_1_start`/`end`, `region_name`) and renders readable multi-line banners and cards instead of single-word labels.
- **Multi-Calendar**: Aggregates all non-utility `calendar.*` entities (filtering out workday/holiday sensors) with time range, location, description, and upcoming events.
- **Integrations**: Displays real contextual metrics (e.g., `WAN: Online`, `Clients: 14`) instead of generic `"X/Y active"` counters.

## Unified Dual-Engine Screensaver & Notification Architecture

Both the **Home Assistant Ambient Card (`ha-smarthome-launcher`)** and the **Native Android TV Fallback (`HermesTvDreamService`)** share the canonical contracts centralized in `FaserF/repo-template`:

- **Unified Notification Inbox (`UnifiedNotificationInbox` / `LauncherNotificationHub`)**: Coalesces HA WS notices, MQTT HUD alerts, ntfy wake envelopes, live appliance timers, and camera events into one persistent inbox with bi-directional dismiss/snooze sync across Overlay, `NotificationCenterDrawer`, `SmartFeedHeroRow`, Phone `SmartSpace`, and both Screensavers.
- **Instant Native-First Startup (No Skeleton Flash)**: `HermesTvDreamService` renders the full Native Liquid-Glass Screensaver at `0 ms` from the live inbox + cached snapshot/wallpaper while loading the HA WebView invisibly, then crossfades 1:1 once `faserf-ambient-ready` fires.
- **Adaptive 1-to-2 Liquid-Glass Spotlight**: Defaults to 1 curated spotlight card + max 3 quiet status pills (with optional subtle fleet pill when tasks are active; non-critical DevOps spam suppressed). Splits into 2 cards only when an urgent/live timer or camera alert is pinned alongside rotating ambient cards.
- **Living-Room Privacy & Quiet-Hours Guard**: Messaging topics redact raw text on shared TV screens (`living_room_chat_privacy = true`). During active Cinema playback or Night/DND, non-critical pop-up overlays queue silently in the inbox while urgent/critical alerts still break through.
- **D-Pad Peek Controls**: `DPAD_LEFT` / `DPAD_RIGHT` steps spotlight cards manually (pausing auto-rotate for 20s); `DPAD_CENTER` dismisses/triggers the active notice card; `BACK` / `HOME` / other keys exit cleanly.

---

## Related Documentation

- [Native Android Capabilities](native-android-capabilities.md) — All DreamServices, Live Wallpaper, QS Tiles & Glance Widgets
- [Setup Guide](../SETUP.md#wallpapers--screensaver) — Configuring photos, folders, slideshow & dimming
