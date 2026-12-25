# Public Screenshots & Capture Policy

All screenshots committed to this repository are **sanitized and contain zero personal data** (no private names, emails, IP addresses, Tailscale hosts, account avatars, notifications, or live household telemetry).

## Current Screenshot Sets

### 1. Android Phone — Real MCPHub ADB Captures (`docs/assets/screenshots/phone-*.png`)

Captured directly from the unconfigured virtual Android 15 testbed (`Pixel`, `1080×2400`) running `de.fabiseitz.launcher`:

| File | Screen |
| :--- | :--- |
| `phone-home.png` | Main phone home screen (`Connect Smart Home & Hermes →`) |
| `phone-settings.png` | Material 3 Expressive Unified Settings |
| `phone-store-plugins.png` | Store Hub & Official Built-in Plugins |
| `phone-hermes-apps.png` | Hermes Apps grid (part of the 25 Virtual Apps catalog) |
| `phone-integrations.png` | Integrations Hub (Tailscale, DBF, FinanceHub, MailHub, OpenWrt, ShieldDNS) |
| `phone-tv-remote.png` | Dual-transport TV Remote (`TV Hub / Remote / Apps / Files / Tweaks`) |
| `phone-media.png` | Unified Media Hub (`For You / Cinema / Video / Stream / Live`) |
| `phone-music.png` | Native Multi-Provider Music Hub (`Discover / Library / Radio / Search`) |

### 2. Android TV — Legacy Sanitized Captures (`docs/assets/screenshots/tv-*.webp`, `docs/screenshots/*.png`)

1920×1080 TV captures rendered with fictional profiles, illustrated avatars, and sample Home Assistant / app data (upstream base `alphasixtyfive/flick-tv`, commit `c0c99c1`).

### 3. React Web Hub (`docs/assets/screenshots/web-*-dark.webp`)

2× DPR dark-mode captures rendered from synthetic demo fixture data (`web-overview-dark`, `web-media-dark`, `web-smarthome-dark`, `web-hermes-dark`, `web-settings-dark`).

## Replacing or Adding Screenshots

1. Always use an **isolated, unconfigured test device or virtual Android testbed** (never interrupt a live TV or capture personal accounts).
2. Capture via MCPHub ADB (`android-adb-adb_screenshot`) or Playwright (for Web Hub demo mode).
3. Wait for images and animations to settle before capturing.
4. **Visually inspect every image** before committing to verify crisp layout and zero private data.
5. Run `python3 scripts/check-privacy.py` and keep images referenced consistently across `README.md`, `.website.yml`, and `docs/`.
