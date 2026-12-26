# Cinema, Music, Video, Cast & Per-ABI Packaging

SmartHome Launcher (`GPL-3.0-only`) unifies media playback, streaming music, YouTube-family video,
cross-device casting, and smart-home control across Android TV, Android smartphones/tablets, and
Windows Desktop.

> For Windows Desktop packaging and platform specifics, see [windows-desktop.md](windows-desktop.md).
> For upstream attribution and license texts, see [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

---

## Core Media & Control Entrypoints

> Part of the full **25 Virtual Apps** catalog — see [Features & Virtual Apps](features-and-virtual-apps.md) for all 13 Core + 12 Hermes domain apps (including `Shorts`, `Store`, `Messages`, `Google Home`, `Cloud Phone`, and `Agents`).

| Virtual App | Deep Link | Activity Alias | Primary Module |
|---|---|---|---|
| **Media** (`Cinema` + `Video` + `Streaming`) | `faserf-app://cinema`, `faserf-app://media_hub`, `faserf-app://play?...` | `.CinemaLauncherAlias` | `:feature:cinema` + `:core:cinema-engine` |
| **Music** | `faserf-app://music` | `.MusicLauncherAlias` | `:feature:media-hub-ecosystem` |
| **Video** | `faserf-app://video` | `.VideoLauncherAlias` | `:feature:video-hub` |
| **TV Remote** | `faserf-app://tv_remote` | `.RemoteControlLauncherAlias` | `tv-remote-core` |
| **Hermes** | `faserf-app://hermes` | `.HermesLauncherAlias` | `:feature:hermes-jarvis` |
| **Settings** | `faserf-app://settings` | `.LauncherSettingsAlias` | `settings-ui` |

## Unified Floating Glass Pill UI vNext

All Android TV, Android Mobile, Compose Desktop, and Web clients share the unified `repo-template`
Glass Ambient Stage (`#070B14 -> #0B1220 -> #090E1A`) and Floating Liquid-Glass Pill navigation:

- **Launcher Top Bar:** Consolidated to `Start · Media · Music · Home · Hermes · Widgets` with direct
  full-screen overlays and `0.dp` dead-zone inset.
- **Music Hub (Native Clean-Room + YT Music Parity):** 5 unified tabs (`Home` w/ `3×3` Speed Dial & Supermix/My Mix, `Samples` vertical feed, `Library`, `Radio & Podcasts` w/ Dynamic Radio Tuner & RSS/Atom/OPML Podcasts, `Studio & Replay`), 4-mode `FaserfEcosystemLook` (`Liquid Glass`, `Immersive Mesh`, `OLED Blackout`, `Classic Expressive`) with `FSL1-` shareable look codes, real 24-scene PCM DSP + Karaoke + LUFS + live 2048-FFT spectral verification, beat-grid bass-swap AutoMix, inline `Song ↔ Video` toggle, 3-tab Now Playing (`Up Next` | Studio `Lyrics` + live translation/Genius | `Related` & Credits), real Desktop equal-power dual-deck crossfade/sleep timer/Together WS, and Android Auto async search.
- **Unified Media Hub & Pro Video OSD (Jellyfin/Emby V3 Parity):** ClearLogo hero spotlight, merged `Continue Watching / Next Up`, DE streaming badges, multi-source Explore (`Seerr`/`Trakt`/`AniList`/`MAL`/`Simkl`/`MDBList`), verbatim `relay_protocol.json` v2 Watch Together (`media_hub` `/v2/relay` default + `openwatch.party` federation & cross-server ID matching), Live TV tuner open/heartbeat/close + zapping, `SubtitleLift`, preview-commit D-Pad trickplay scrubbing, `UpNextPrompt` pause-freeze & input-interrupt, 15s subtitle polling, Video Zoom `50–200%`, File Info sheet, `Show Link` QR (`faserf-app://play?...`), SAF `DocumentFile` downloads + 4-scope sync rules, and desktop inline MPV sink + shader/font wiring + Windows AFR + Discord IPC.
- **TV Remote (Hybrid Companion + Wireless ADB Parity):** Zero-config `:8765` Companion fast-path (`CompanionWsTransport` + `CompanionRestClient`) fused with pure-JVM Curve25519 SPAKE2 + TLS 1.3 `A_STLS` Wireless ADB, MD5 fingerprint, 10s rescan/port-follow/WoL, hold-to-repeat + pointer/gamepad modes, 65+ streaming dock, 2s live Now Playing & 2-sample CPU delta vitals, offline `protected.json` & community device `reports` matcher, Safety Rule 1 (`pm uninstall` on user apps only), `AXML` APK inspector, fixed `HomeLauncherSwitcher` (+ 1-tap SmartHome default), DoT DNS rollback, stateful shell, and dual-path Screen+Audio Cast (`PhoneScreenAudioCaptureService` ↔ `TvCastReceiverActivity`).
- **Omnipresent Shell Integration:** `FaserfOmnipresentMiniPlayer` (`TV_TOP_PILL` / `PHONE_DOCK_ISLAND` / `OVERLAY_BAR`) merges Music, Video, Cinema IPC (`de.faserf.cinema.ACTION_PLAYBACK_STATE`), and system `MediaSession`; hoisted `FaserfHoistedTvPipHost` (live `TextureView`), `FaserfFloatingRemoteOverlay`, `UnifiedCoverAmbilightEffect`, and Web `FloatingRemoteDrawer`.

---

## Cinema (`:feature:cinema` + `:core:cinema-engine`)

Cinema is built on the native V3 `libmpv` stack (`edde746/mpv-build`, pinned in
`core/cinema-engine/mpv-native.lock.json`) and runs playback in an **isolated `:player` process**
(`CinemaPlayerActivity`) so native crashes or low-memory kills never tear down the launcher UI.

### Playback Engine & Video Pipeline

- **Pinned native artifacts:** `mpv-android-10c39b0c58d9.aar` (SHA-256 verified, 16 KB ELF LOAD
  alignment preserved on extraction) and `mpv-subtitle-fonts-1.0.0.aar` (Go Noto Current & Hangul,
  `OFL-1.1`). Bundled `assets/licenses/` entries are validated via CRC-32 by `checkLicenseTexts`.
- **Automatic Frame Rate (AFR) & TV resolution matching:** Pre-open `OutputPolicy.preOpenVideo` and
  `DecoderHoldGate` switch HDMI modes before the decoder opens. `DisplayModeSelector` supports exact
  NTSC/PAL rates, integer multiples, half-rate 25/30 -> 50/60 Hz ranking, pulldown cadence, and TV
  resolution matching (>= 720p).
- **Pause suppression & graceful HDR exit:** `PauseSuppression` ignores transient HDMI renegotiation
  pauses and noisy audio events on TV boxes (e.g., Shield, Fire TV), and `restoreMode` waits
  `HDR_EXIT_MS` (400 ms) after HDR playback before returning the display to its default mode.
- **HDR & Dolby Vision:** HDR10, HLG, and Dolby Vision Profile 5/7/8 routing (`GpuVoPolicy`,
  `dolby_vision`, `dv_p7_mode`: `auto`, `native`, `dv81`, `hevc_strip`), API 35+ SDR headroom cap
  (`SurfaceView.setDesiredHdrHeadroom(1.0f)`), and configurable HDR-to-SDR tone-mapping (`player`,
  `device`, `auto`).
- **Audio passthrough:** Live `AudioDeviceCallback` monitors HDMI/eARC route changes and updates
  mpv's `audio-spdif` (`ac3`, `eac3`, `truehd`, `dts`, `dts-hd`), with HDMI sink DTS vetting and
  channel/downmix/normalization controls (`volume-max` 100–200%).
- **GLSL Shaders & Ambient Lighting:** Bundles 13 GLSL shaders (**Anime4K**, **ArtCNN**, **NVScaler**)
  managed by `ShaderPresetManager` (automatically filters compute shaders on OpenGL ES and skips
  NVScaler on HDR), validated custom `mpv.conf` loading, and blurred letterbox glow via
  `AmbientLightingController`.
- **Subtitles:** Bundled Go Noto fallback fonts for CJK/Hangul scripts, fractional Android OSD render
  scaling, ASS style override toggle, and configurable size/color/border/position/margins.

### Library, Discovery, Live TV & Offline

- **Multi-server Vault:** Encrypted **Jellyfin + Emby** multi-server vault with LAN UDP discovery
  (`7359`), Quick Connect, PIN-protected profile switching, and concurrent failover health probing.
- **Browse & Detail:** Deduplicated Continue Watching / Next Up with multi-copy picker, collections,
  playlists, folder view, shuffle, HDR/DV/codec badges, multi-version & stream selection,
  Trickplay scrub previews, intro/credits skip markers, external ratings (MDBList, IMDb, Rotten
  Tomatoes, Metacritic, Letterboxd, TMDb), and Android TV Watch Next sync.
- **Seerr Requests:** Trending, Popular, Watchlist, catalog search matched to local items, and
  1-click or advanced 4K / per-season / server-profile requests.
- **Live TV & EPG:** 2D virtualized D-Pad/touch time-grid EPG, channel favorites, and instant tune.
- **Offline Downloads:** Background `WorkManager` (`FOREGROUND_SERVICE_DATA_SYNC`) queue with
  pause/resume/cancel, per-show auto-download rules (`SyncRuleEvaluator`, optional specials), and
  watched-state outbox synchronization.
- **Trailers:** YouTube trailers and extras launch through the 4-tier Video bridge with
  `finish_on_ended=true`, returning directly to the Cinema detail screen.

---

## Music (`:feature:media-hub-ecosystem`)

Music is a **100% native** multi-provider audio hub backed by `de.faserf:media-core:11.x` and
`de.faserf:cinema-protocol-core:11.x` across Android and Desktop. External Spotify and YouTube Music app launches are removed.

- **Unified Providers:** Filterable shelves and search across **All**, **Spotify**, **YouTube Music**,
  **Jellyfin & Emby**, **SoundCloud**, and **Radio**.
- **Media Hub & Jellyfin/Emby APIs:** Authenticated range-stream URL resolution (with token-leak
  guards scoped to the Media Hub origin), `Original`/`320`/`192`/`128 kbps` bitrate presets, Instant
  Mix, playlists, liked songs, AI mood picks, and history.
- **Playback & Enhancements:** Gapless dual-deck playback, queue reorder/remove/play-next, sleep
  timer, synced syllable/LRC lyrics with adjustable offset, and **SponsorBlock** skip segments.
- **System Surfaces:** Supports Android Auto (`FaserfMediaLibraryService`), live lyrics wallpaper
  (`LyricsLiveWallpaperService`), and home-screen Glance widget (`FaserfMediaGlanceWidget`) on
  dual TV+Phone builds.

---

## Video (`:feature:video-hub` + `de.faserf:video-bridge-core:11.x`)

Video provides a native 10-ft TV and Material 3 phone frontend over the strict **4-tier Video
Bridge** priority chain:

1. **`SMARTTUBE`** (Priority 1 — official unmodified SmartTube builds): Android TV Preview Channels
   (`Subscriptions`, `Recommended`, `History`), silent background refresh via
   `UpdateChannelsReceiver`, signed-in on-device search via exported `VideoContentProvider`,
   incognito mode, queue support, section shortcuts, and `finish_on_ended=true` auto-return.
2. **`MORPHE_YOUTUBE`** (Priority 2 — known + dynamic custom package-name discovery).
3. **`REVANCED_YOUTUBE`** (Priority 3 — known + dynamic `revanced`/`rvx`/`vanced` discovery).
4. **`OFFICIAL_YOUTUBE`** (Priority 4 — `com.google.android.youtube.tv`, phone, and kids variants).

- **Managed Icon Hiding:** Raw video backend apps, Spotify, and YouTube Music icons are hidden from
  the Launcher App Grid by default when the native Video and Music apps are active.
- **Home Shelves & Setup:** Exposes reusable `VideoHomeFeedRow` shelves for Launcher Home and a
  dynamic setup/sign-in button inside Settings naming the active installed backend.

---

## Centralized Cast (`de.faserf:cast-core:11.x`)

Cinema and Music share a single clean-room MIT Cast protocol across Android Phone, Android TV, and
Windows Desktop:

- **Discovery & Endpoint:** DNS-SD `_faserf-cast._tcp.` (Android `NsdManager` / Desktop `JmDNS`)
  plus manual IP/hostname entry; WebSocket `/cast` on TCP port `48640` with free-port fallback.
- **Security:** Ephemeral ECDH (`secp256r1` / optional `X25519`) pairing with HMAC-SHA256
  commitment, **6-digit visual SAS confirmation code**, HKDF-SHA256 directional session keys, and
  **AES-256-GCM** encrypted binary framing with replay protection. Paired peer records are stored
  atomically without persisting server access tokens on receivers.
- **Payloads & Control:** Supports `CastItem.Video`, `CastItem.LiveTv`, and `CastItem.MusicQueue`
  with bidirectional transport, track selection, queue mutation, snapshot streaming, and automatic
  reconnect backoff.

---

## Per-ABI Packaging

| Build Target | Gradle Flags | Form Factor | Manifest & Strip Behavior |
|---|---|---|---|
| **`armeabi-v7a`** | `-PtvOnly=true -PtargetAbi=armeabi-v7a` | **TV-only** | `BuildConfig.TV_ONLY = true`, `leanback` required, phone-only services/widgets/CarApp excluded |
| **`arm64-v8a`** | `-PtvOnly=false -PtargetAbi=arm64-v8a` | **TV + Phone** | Full dual experience (`leanback` not required) |
| **`x86_64`** | `-PtvOnly=false -PtargetAbi=x86_64` | **TV + Phone** | Full dual experience (emulator & virtual testbed) |
| **Universal** | `-PtvOnly=false` | **TV + Phone** | Fallback multi-ABI package |

All built APKs are verified in CI with `zipalign -c -P 16 -v 4` for **16 KB page-size alignment**,
scanned with `python3 scripts/check-branding.py`, and published with `SHA256SUMS.txt`.

## Related Documentation

- [Features & All 25 Virtual Apps](features-and-virtual-apps.md)
- [Integrations & Interfaces](integrations-and-interfaces.md)
- [Native Android Capabilities](native-android-capabilities.md)
