# Jellyfin & Emby Plugin Documentation

Connects SmartHome Launcher's **Cinema** virtual app to one or more Jellyfin and Emby servers
using the isolated V3 `libmpv` playback engine.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `true` | Enables Cinema vault and playback integration. |
| `default_player` | `list(libmpv\|external)` | `libmpv` | Selects the isolated V3 `libmpv` engine or an external player. |
| `enable_emby` | `bool` | `true` | Allows Emby servers alongside Jellyfin in the vault. |
| `enable_live_tv` | `bool` | `true` | Enables Live TV channels and the 2D EPG grid. |
| `enable_offline_sync` | `bool` | `true` | Enables background offline downloads and auto-sync rules. |
| `enable_music_library` | `bool` | `true` | Surfaces Jellyfin/Emby music inside the native Music Hub. |
| `auto_skip_intros` | `bool` | `false` | Automatically skips detected intro segments. |
| `auto_skip_credits` | `bool` | `false` | Automatically skips detected credits and triggers next episode. |

## Secrets

- `server_tokens`: Per-server access tokens stored exclusively inside the encrypted platform vault.
