# Kids Profiles Plugin Documentation

PIN-protected child profiles, app allowlists, screen-time quotas, and Messaging Hub privacy suppression.

- **Kind:** `system_feature`
- **Platforms:** `android_tv`, `android_phone`
- **Facets:** None

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable Kids Profiles |
| `block_messaging` | `bool` | `True` | Block Messaging in Kids Mode |

## Secrets

- `parent_pin_hash`: Encrypted parent pin hash stored in the platform vault.
