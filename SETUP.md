# Setup Guide — Smart Home Launcher

**Smart Home Launcher** (`de.fabiseitz.launcher`, `GPL-3.0-only`) runs across **Android TV / Google TV (Android 8.0+)**, **Android Phones & Tablets**, **Windows 10/11 Desktop**, and **Docker / Home Assistant Add-on** (`:8198`).

---

## 1. Install on Android TV & Smartphones

1. Download the right signed APK from [GitHub Releases](https://github.com/FaserF/smarthome-launcher/releases/latest) (verify with `SHA256SUMS.txt`):
   - `SmartHomeLauncher-v*-arm64.apk` — **Recommended**: Phones, tablets & modern 64-bit Android TV
   - `SmartHomeLauncher-v*-arm64-fullfleet.apk` — Optional: SMS/call fleet automation & `gplayapi` Store backend
   - `SmartHomeLauncher-v*-tv-armv7.apk` — Legacy 32-bit Android TV (`leanback required="true"`)
2. Install via Android's installer or ADB: `adb install SmartHomeLauncher-v*-arm64.apk`.
3. Open **Smart Home Launcher** from the app list, then select it as Android's default **Home** app.
4. Check Home, Back, app launch, and return with your remote or gestures. Keep the stock launcher installed so you can switch back anytime. Root and accessibility services are **not required**.

> Updates must use the same signing certificate as the installed app. Unsigned CI artifacts are for inspection only.

### Runtime Configuration via ADB (Zero Hardcoded Secrets)

Inject MQTT, Home Assistant, or ecosystem settings dynamically via `FaserfConfigReceiver` (protected by `android.permission.DUMP`):

```bash
adb shell am broadcast \
  -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  -a de.fabiseitz.launcher.CONFIG_CMD \
  --es cmd apply_json \
  --es json '{"mqtt_host":"<broker-ip>","mqtt_port":1883,"ha_url":"http://<ha-host>:8123"}'
```

See [ADB Settings Reference](docs/adb-settings.md) for all commands (`get`, `set`, `reset`, `list_settings`, `ambilight_*`, `eye_care_*`, `open_overlay`).

---

## 2. Install on Windows Desktop

1. Download `SmartHomeLauncher-windows-x64.exe` (Inno Setup installer registering `faserf-app://`) or `SmartHomeLauncher-windows-{x64,arm64}-portable.zip` from [Releases](https://github.com/FaserF/smarthome-launcher/releases/latest).
2. Run the app; `libmpv-2.dll` and Vulkan loader are bundled. Credentials are encrypted via Windows **DPAPI**.
3. See [Windows Desktop Guide](docs/windows-desktop.md) for HDR matching, `XInput` gamepads, hotkeys, and Cast setup.

---

## 3. Deploy the Unified Web PWA & Backend Hub (Standalone & Presets)

Smart Home Launcher runs **standalone** with no personal endpoints required. On first start, `HUB_SESSION_SECRET` is automatically generated and saved at `/data/.session_secret`.

### Friend Quickstart (Docker Compose)

```bash
mkdir -p ./data/import
cp runtime-config/server-config.example.yaml ./data/import/server-config.yaml
# Optional: edit preset / integration URLs using ${ENV_VAR} references for secrets
docker compose -f docker-compose.example.yml up -d
```

Verify health with `curl -fsS http://127.0.0.1:8198/api/health`.

### Built-in Presets

| Preset ID | Purpose |
| :--- | :--- |
| `minimal_standalone` | Lightweight launcher with local controls only; hides unconfigured integrations |
| `default` | Balanced starter with Media Hub, Smart Home, and webhooks enabled |
| `faserf_default` | Full ecosystem including Hermes AI, agents, OmniDesk, and automation templates |

Reference templates live in [`runtime-config/server-config.example.yaml`](runtime-config/server-config.example.yaml) and [`runtime-config/server-config.faserf.example.yaml`](runtime-config/server-config.faserf.example.yaml).

### One-Time Server Bootstrap Config Lifecycle

1. Place `server-config.yaml`, `server-config.yml`, or `server-config.json` in `/data/import/`.
2. On startup the Hub validates the schema, expands `${ENV_VAR}` references, and merges non-secret defaults into persistent `/data` state served via `GET /api/v1/client-bootstrap`.
3. The consumed file is moved atomically to `/data/import/processed/<stem>.<timestamp>.imported.<ext>` (or `.failed.<ext>` with a sibling `.failed.error.txt` on error).
4. Clients (Web PWA, Desktop, Android TV/Phone) also expose a dismissible **First-Run Setup Wizard**, preset switcher, and a toggle to hide unavailable features in **Settings**.

For Home Assistant Add-on deployment and all `HUB_ENABLE_*` flags, see [Web PWA & Unified Server Hub](docs/web-and-server-hub.md).

---

## 4. Build from Source

```bash
# Android unit tests & per-ABI release builds
./gradlew --no-daemon testStandardDebugUnitTest testFullFleetDebugUnitTest
./gradlew --no-daemon -PtvOnly=true -PtargetAbi=armeabi-v7a assembleStandardRelease
./gradlew --no-daemon -PtvOnly=false -PtargetAbi=arm64-v8a assembleStandardRelease assembleFullFleetRelease

# Windows / Compose Desktop
./gradlew --no-daemon :app-desktop:test :app-desktop:jar

# Web PWA & Python Hub
cd web && npm install && npx tsc --noEmit && npm run build && npm test
pytest server/tests
```

---

## 5. Core Household Setup

### Updates

Open **Settings → System & Updates** (or **Updates & About**). Downloads verify digest, package ID, version, and signing certificate before invoking Android's installer. Android will prompt you to allow **Install unknown apps** if needed.

### Home Screen & Navigation

- **TV:** Press **OK** to open an app or Continue Watching item; hold **OK** for options (**Move**, App info, Uninstall, Hide from Continue Watching). Extra favorites scroll horizontally.
- **Weather:** Search a city in **Clock & weather** (powered by Open-Meteo) and select `°C` or `°F`.
- **Continue Watching:** Enable in Home screen settings and grant TV-listings access when prompted.
- **25 Virtual Apps & Store:** Launch via the drawer, TV dock, or `faserf-app://` deep links. See [Features & Virtual Apps](docs/features-and-virtual-apps.md).

### Profiles & Kids Mode

Open **Settings → Profiles** to add people, avatars, and optional per-profile wallpapers.

1. Set a 4-digit parent PIN on every adult profile before adding a child profile.
2. Assign allowed apps to each child profile; Messaging Hub automatically blocks access for child profiles.
3. Under **On startup & wake**, pick **Ask who's watching** (recommended for families) or **Resume last profile**. Optionally monitor a Home Assistant TV standby entity if your box stays awake while the TV turns off.
4. Set content limits inside streaming apps too — launcher restrictions do not create separate Android OS users. See [Kids Profiles](docs/kids-profiles.md).

### Wallpapers & Screensaver

Open **Settings → Wallpaper & style** to pick built-in 4K wallpapers (`wallpapers/`), add photos via Android's document picker, attach a local folder (immediate JPEG/PNG/WebP up to 500 items), configure slideshow timing/dimming, or supply direct HTTP(S) image links.
For dynamic now-playing backdrops, charging ambient mode, and auto-dimming, see [Screensaver & Dynamic Wallpapers](docs/screensaver-and-dynamic-wallpaper.md).

### Home Assistant, Google Home & Connectors

- **Home Assistant (Direct REST / MQTT / WS):** Create a dedicated non-admin Home Assistant user and long-lived access token. Enter the server URL and token in **Settings → Smart Home & Devices** (stored encrypted on device). Supports lights, switches, `input_boolean`, scenes, scripts, sensors, and HLS cameras. Locks/alarms/gates are excluded from the basic TV drawer for safety.
- **TV Connection (Optional WebSocket Protocol 1):** Pair with a 6-digit code in **Settings → Home Assistant → TV connection → Pair TV** for rich TV notifications, action buttons, and header status text. See [Home Assistant Protocol](docs/home-assistant-protocol.md) and [Examples](docs/home-assistant-examples.md).
- **Other Connectors:** Configure Tailscale, OpenWrt/WoL, ShieldDNS, Private DNS, Paperless-ngx, DBF Departures, FinanceHub, MailHub, AegisBot, and Cloud Phone inside **Integrations** or **Settings**. See [Integrations & Interfaces](docs/integrations-and-interfaces.md).

### Themes, Backup & Restore

- **Themes:** Choose `Midnight`, `Graphite`, or `Warm` under **Settings → Home screen → Theme**, or import/export JSON palettes (up to 8 imports). See [Themes](docs/themes.md).
- **Backup & Restore:** Save a ZIP archive under **Settings → Device → Backup & restore** (excludes PINs, passwords, tokens, pairing keys, and Android folder grants). See [Backup Format](docs/backup.md).
- **Migrating from legacy Flick TV (`<= 0.2.32`):** Export a backup ZIP from the old app, install Smart Home Launcher, restore the ZIP, re-select photo folders, reconnect Home Assistant, and switch Android's default Home app before removing the old package.
- **Recovery:** If stored preferences become unreadable, clear app data in Android Settings and reconfigure (normal APK updates preserve data).
