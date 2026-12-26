# Private DNS Plugin Documentation

Automated DNS-over-TLS switcher reacting to SSID, VPN state, and metered networks with Quick Settings tile.

- **Kind:** `hybrid`
- **Platforms:** `android_tv`, `android_phone`, `windows`
- **Facets:** `virtual_app`, `connector_interface`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable Private DNS |
| `dot_hostname` | `str` | `""` | DoT Hostname |
| `pause_on_vpn` | `bool` | `True` | Pause on VPN |

## Secrets

None.
