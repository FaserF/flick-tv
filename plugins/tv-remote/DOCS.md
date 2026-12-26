# TV Remote Plugin Documentation

Dual-transport TV remote over companion WebSocket and Wireless ADB with D-pad, touchpad, keyboard, and app launcher.

- **Kind:** `virtual_app`
- **Platforms:** `android_phone`, `windows`, `web`
- **Facets:** `virtual_app`, `connector_interface`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable TV Remote |
| `companion_port` | `int(1024,65535)` | `8765` | Companion Port |
| `enable_adb_fallback` | `bool` | `True` | Enable ADB Fallback |

## Secrets

- `pairing_token`: Encrypted pairing token stored in the platform vault.
