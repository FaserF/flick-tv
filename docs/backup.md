# Backup, Declarative Config & Sync (v2)

Smart Home Launcher uses the centralized **`faserf.launcher.config` v2** format (defined in `FaserF/repo-template/contracts/launcher-config-v2.schema.json`) across **Android TV**, **Android Smartphone**, **Windows Desktop**, and **Web PWA**.

## Features

- **Dual-format JSON & ZIP bundles**: Human-editable JSON (`.json`) or self-contained ZIP archives (`.zip` with `config.json` + `media/<sha256>`). Legacy `flick.backup` v1 ZIPs and raw `desktop-settings.json` files remain importable.
- **Selective section restore**: Restore `layout`, `settings`, `services`, `plugins`, and/or `wallpaper` independently with live preview counts before applying.
- **Safe secrets handling**: Tokens, API keys, passwords, and PIN hashes are stripped by default. Optional **AES-256-GCM** encryption (`PBKDF2-HMAC-SHA256`, 210,000 iterations) protects credentials inside `secretsEnc` when a passphrase is provided. `${ENV_VAR}` placeholders are preserved for Git-friendly configs.
- **24h single-latest server auto-backup**: All 4 platforms automatically upload a redacted v2 snapshot every 24 hours to `/api/v1/launcher/backups`. The server atomically retains **strictly 1 `latest` backup per `device_id`** and skips rewriting when `contentSha256` is unchanged.
- **Declarative Phone Widgets**:
  - `type: "smart_widget"` (`SmartWidgetTile`): Native M3 Expressive launcher widgets (`AT_A_GLANCE`, `WEATHER`, `DBF_DEPARTURES`, `HOME_CONTROLS`, `MEDIA_NOW_PLAYING`, `JELLYFIN_PICKS`, `HERMES_AI`, `CALENDAR`, `FINANCE_HUB`, `PAPERLESS_NGX`, `SHIELD_DNS`, `OPENWRT`, `TAILSCALE`, `LIVE_UPDATES`, `FLEET_STATUS`) requiring **zero OS permissions**.
  - `type: "widget"` (`WidgetTile`): Third-party Android OS AppWidgets identified by `provider` ComponentName. Over ADB with `--grant-widgets`, `appwidget grantbind` lets the launcher bind them automatically; otherwise a 1-tap **"Tap to bind"** placeholder keeps exact page/cell/span coordinates.

## Platform UI Locations

- **Android TV**: Settings → Device → **Backup & restore** (plus `Auto Backup to Media Hub` toggle).
- **Android Phone**: Launcher Settings → **Backup & Restore** (`PhoneBackupRestoreCard`).
- **Windows Desktop**: Settings → Launcher Settings → **Backup & Restore** (`DesktopBackupRestoreCard`).
- **Web PWA**: Settings → Launcher Settings → **Config Backup & Restore (v2)** (includes Fleet Latest Backups viewer).

## ADB & CLI Provisioning (`faserf-ctl`)

```bash
# Validate a config against the canonical v2 schema + secret-leak guard
faserf-ctl launcher-config validate runtime-config/pixel-10-pro.example.json

# Export full device state via ADB (JSON or ZIP)
faserf-ctl launcher-config export --device <serial> --out ./backup.json --format json

# Import full or selective config via ADB (hydrate ${ENV_VAR} in-memory + grant OS widget bind)
faserf-ctl launcher-config import --device <serial> --in ./pixel-10-pro.config.json \
  --sections all --mode replace --grant-widgets --hydrate-env

# Push / pull the single latest backup on the server
faserf-ctl launcher-config push-server --url https://YOUR_HUB_HOST --token "$TOKEN" \
  --device-id pixel-10-pro --platform android_phone --in ./pixel-10-pro.config.json
faserf-ctl launcher-config pull-server --url https://YOUR_HUB_HOST --token "$TOKEN" \
  --device-id pixel-10-pro --out ./latest.json
```

Direct ADB broadcast commands on `de.fabiseitz.launcher.CONFIG_CMD` (protected by `android.permission.DUMP`):

- `cmd=export_full_config` (`path`, `format=json|zip`, `include_secrets=false`, `passphrase`, `sections=all`)
- `cmd=import_full_config` (`path` | `json` | `from_server=latest`, `sections=all`, `mode=replace|merge`, `passphrase`)
- `cmd=backup_now` (triggers immediate 1-latest upload)
- `cmd=backup_status` (returns auto-backup state, last timestamp, and SHA-256)

## Server API (`/api/v1/launcher/backups`)

| Endpoint | Description |
|---|---|
| `POST /api/v1/launcher/backups` | Atomic single-latest upload (`json` or `zip`). Returns `unchanged: true` when `content_sha256` matches. |
| `GET /api/v1/launcher/backups/latest?device_id=...` | Downloads the latest snapshot with `X-Backup-Sha256` & `X-Backup-Platform`. |
| `GET /api/v1/launcher/backups/latest/meta?device_id=...` | Fetches metadata without downloading the payload. |
| `GET /api/v1/launcher/backups/devices` | Lists all clients and their latest backup metadata. |

## Reference Templates

- Phone (3-page 5×5 layout): [`runtime-config/pixel-10-pro.example.json`](../runtime-config/pixel-10-pro.example.json)
- Android TV: [`runtime-config/tv-launcher.example.json`](../runtime-config/tv-launcher.example.json)
