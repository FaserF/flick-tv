# OpenWrt & WoL Plugin Documentation

Router status, LAN/Wi-Fi diagnostics, and one-tap Wake-on-LAN magic packet connector.

- **Kind:** `interface`
- **Platforms:** `android_tv`, `android_phone`, `windows`, `web`
- **Facets:** `connector_interface`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable OpenWrt Connector |
| `router_url` | `url` | `""` | Router URL |
| `wol_mac` | `str` | `""` | Default WoL MAC |

## Secrets

- `api_token`: Encrypted api token stored in the platform vault.
