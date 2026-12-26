# Third-party notices

SmartHome Launcher is licensed under the **GNU General Public License v3.0 only (`GPL-3.0-only`)**.
See [`LICENSE`](LICENSE) and bundled license texts in `app/src/main/assets/licenses/`.

## Upstream Media Engine & Architecture

### Plezy V3 (`kmp-rewrite`, GPL-3.0-only)
Portions of the native mpv engine wrapper, display mode/AFR matching, HDR/Dolby Vision output policy,
pause suppression, diagnostics, ambient lighting controller, and Windows desktop display/input helpers
are adapted from [edde746/plezy](https://github.com/edde746/plezy) (V3 branch `kmp-rewrite`, `3.0.0-beta.12+`),
licensed under **GPL-3.0-only**.
License text: `app/src/main/assets/licenses/gpl/GPL-3.0.txt`.

### mpv-build (`edde746/mpv-build`, GPL-3.0-only)
Native Android AAR (`mpv-android-0575ae542b23.aar`), Windows & Linux libmpv binaries, subtitle fonts AAR
(`mpv-subtitle-fonts-1.0.0.aar`), JNI glue (`com.edde746.mpv.*`), and Kotlin engine core/Android
sources are sourced from [edde746/mpv-build](https://github.com/edde746/mpv-build)
(commit `ccd64e7aa14aa76b1c2d41ccf8d708aa56ac1484`), licensed under **GPL-3.0-only**.
Complete per-library licenses are extracted from the pinned AAR into `assets/licenses/` at build time
and mirrored under `app/src/main/assets/licenses/mpv-stack/`.

## Native Video Stack (bundled via `mpv-android` / `libmpv`)

| Component | License (SPDX) | Source |
|---|---|---|
| **libmpv / mpv** | `GPL-2.0-or-later` | <https://github.com/mpv-player/mpv> |
| **libmpv-android** | `MIT` | <https://github.com/jarnedemeulemeester/libmpv-android> |
| **FFmpeg** (`--enable-gpl --enable-version3`) | `GPL-3.0-or-later` | <https://ffmpeg.org/legal.html> |
| **libdovi** (Dolby Vision metadata) | `MIT` | <https://github.com/quietvoid/dovi_tool/tree/main/dolby_vision> |
| **libass** | `ISC` | <https://github.com/libass/libass> |
| **libplacebo** | `LGPL-2.1-or-later` | <https://code.videolan.org/videolan/libplacebo> |
| **dav1d** | `BSD-2-Clause` | <https://code.videolan.org/videolan/dav1d> |
| **FreeType** | `FTL OR GPL-2.0-or-later` | <https://freetype.org/license.html> |
| **FriBidi** | `LGPL-2.1-or-later` | <https://github.com/fribidi/fribidi> |
| **HarfBuzz** | `MIT-Modern-Variant` | <https://github.com/harfbuzz/harfbuzz> |
| **libunibreak** | `Zlib` | <https://github.com/adah1972/libunibreak> |
| **Lua** | `MIT` | <https://www.lua.org/license.html> |
| **OpenSSL** | `Apache-2.0` | <https://www.openssl.org/> |
| **LLVM libc++** | `Apache-2.0 WITH LLVM-exception` | <https://github.com/llvm/llvm-project/tree/main/libcxx> |
| **Rust standard library** | `MIT OR Apache-2.0` | <https://github.com/rust-lang/rust> |

## Bundled GLSL Video Shaders

| Shader Pack | License (SPDX) | Source | License Path |
|---|---|---|---|
| **Anime4K** (Clamp Highlights, Restore/Upscale CNN, AutoDownscalePre) | `MIT AND Unlicense` | <https://github.com/bloc97/Anime4K> | `app/src/main/assets/licenses/shaders/anime4k/` |
| **ArtCNN** (`C4F16`, `C4F32`, `_DN`, `_DS`) | `MIT` | <https://github.com/Artoriuz/ArtCNN> | `app/src/main/assets/licenses/shaders/artcnn/` |
| **NVIDIA Image Scaling (NVScaler)** | `MIT` | <https://gist.github.com/agyild/7e8951915b2bf24526a9343d951db214> | `app/src/main/assets/licenses/shaders/nvidia-image-scaling/` |

## Fonts

### Go Noto Current & Go Noto Kurrent Hangul
Bundled via `dev.edde746:mpv-subtitle-fonts:1.0.0` as fallback subtitle fonts for libass.
Distributed under the **SIL Open Font License 1.1 (`OFL-1.1`)**.
Source: <https://github.com/satbyy/go-noto-universal>.
License text: `app/src/main/assets/licenses/go-noto-current/OFL.txt`.

### Google Sans Flex TV
Unmodified Google Sans Flex TV weight-variable font, version 5.000, distributed under the
**SIL Open Font License 1.1 (`OFL-1.1`)**.
Source: <https://github.com/googlefonts/googlesans-flex/releases/tag/v5.000>.
License text: `app/src/main/assets/licenses/google-sans-flex-ofl.txt`.

## TV Debloat Schemas

Optional community Android TV / Google TV debloat package catalogs reference publicly maintained
open-source device lists (Universal Android Debloater / community TV remote projects such as
`tellyscope` community lists) solely as runtime metadata references and remain subject to their
respective upstream licenses. No trademarked branding is used in the application UI or code.

## Clean-Room UI/UX Design Inspiration & Feature Parity

The unified floating glass navigation, waveform scrubber, media showcase, DSP/beat-grid pipeline,
Watch Together relay, and TV companion layouts are original clean-room `GPL-3.0-only` implementations
inspired by the following open-source projects (zero `AGPL-3.0` code copied):

- **Revera** (`caruno-git/Revera`, GPL-3.0): 4-mode visual looks (`Liquid Glass`, `Immersive Mesh`,
  `OLED Blackout`, `Classic Expressive`), multi-scheme `theme.json`, waveform scrubber, synced lyrics,
  and offline/radio architecture.
- **Spotishit** (`obeliskbots/spotishit`, AGPL-3.0 — architectural inspiration only): clean-room
  `GPL-3.0-only` implementations of 24-scene PCM DSP, K-weighted LUFS leveling, 2048-FFT spectral
  lossless verification, beat-grid DJ transitions, Replay stats, AI DJ hooks, and podcast integration.
- **Jellyfin Android TV** (`jellyfin/jellyfin-androidtv`): ClearLogo hero spotlight, media-row hierarchy, and 10-ft D-Pad browsing ergonomics.
- **Plezy V3** (`edde746/plezy`, GPL-3.0): `relay_protocol.json` v2 Watch Together, cross-server title
  resolution, Live TV tuner open/heartbeat/close, `SubtitleLift`, preview-commit scrubbing, `UpNextPrompt`
  input-interrupt, 15s subtitle polling, Video Zoom (`50–200%`), File Info sheet, `Show Link` QR, SAF
  downloads, 4-scope sync rules, and desktop refresh-rate matching.
- **Tellyscope** (`man15h/tellyscope`, GPL-3.0): hybrid `:8765` Companion + Android 11+ Wireless ADB
  TLS/SPAKE2 pairing, MD5 fingerprint, 330+ offline `tellyscope-devices` `reports` matcher, 7 Safety
  Rules, `AXML` sideload inspector, Home launcher switcher, 2-sample CPU delta, DoT DNS rollback, and
  dual-path Screen+Audio Cast.

## Existing Application Components

### WebRTC
Camera playback uses the WebRTC Android SDK build distributed by
[webrtc-sdk/android](https://github.com/webrtc-sdk/android).
License text: `app/src/main/assets/licenses/webrtc-bsd.txt`.

### ZXing
Setup QR codes use ZXing Core 3.5.4 under the **Apache License 2.0**.
Source: <https://github.com/zxing/zxing/tree/zxing-3.5.4>.
License texts: `app/src/main/assets/licenses/zxing/` and `app/src/main/assets/licenses/apache-2.0.txt`.

### Home Assistant Logo
The Home Assistant logomark comes from the official Home Assistant assets repository and is a
trademark of the Open Home Foundation. Distributed under **CC BY-NC-SA 4.0**.
Source: <https://github.com/home-assistant/assets/tree/master/logo>.
License text: `app/src/main/assets/licenses/home-assistant-logo-license.txt`.

### JVM / Android Dependencies
AndroidX, Kotlin, kotlinx.coroutines, kotlinx.serialization, Coil, OkHttp, Okio, Public Suffix List,
Guava, and JmDNS retain their respective Apache-2.0 / MPL-2.0 / MIT licenses.

### OmniDesk Sidecar (`desktop/omnidesk/`, MIT)
The bundled Windows desktop hardware sidecar (`gamakay-daemon`, `gamakay-protocol`, and
`ry-firmware-tools`) is sourced from the archived `FaserF/OmniDesk` project under the **MIT License**.
Copyright (c) 2026 Gamakey-OpenSoft Contributors.
License texts: `desktop/omnidesk/LICENSE` and `desktop/app/licenses/windows/omnidesk-MIT.txt`.
