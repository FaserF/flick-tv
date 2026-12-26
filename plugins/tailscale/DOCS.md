# Tailscale Plugin Documentation

Mesh VPN status monitor, peer overview, exit-node indicator, and on-demand toggle connector.

- **Kind:** `interface`
- **Platforms:** `android_tv`, `android_phone`, `windows`, `web`
- **Facets:** `connector_interface`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable Tailscale Connector |
| `show_offline_peers` | `bool` | `False` | Show Offline Peers |

## Secrets

- `api_key`: Encrypted tailscale api key stored in the platform vault.
