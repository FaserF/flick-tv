# Cloud Phone Plugin Documentation

Enabled by default (`default_enabled: true`); remote virtual Android screen stream, app launcher, and notification bridge across devices.

- **Kind:** `virtual_app`
- **Platforms:** `android_tv`, `android_phone`, `windows`, `web`
- **Facets:** `virtual_app`, `connector_interface`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable Cloud Phone |
| `endpoint_url` | `url` | `""` | Endpoint URL |

## Secrets

- `auth_token`: Encrypted auth token stored in the platform vault.
