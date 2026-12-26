# ShieldDNS Plugin Documentation

DNS ad-blocking status connector with 5m/15m temporary pause controls and query counter card.

- **Kind:** `interface`
- **Platforms:** `android_tv`, `android_phone`, `windows`, `web`
- **Facets:** `connector_interface`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable ShieldDNS |
| `api_url` | `url` | `""` | API URL |

## Secrets

- `api_token`: Encrypted api token stored in the platform vault.
