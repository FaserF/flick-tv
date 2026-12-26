# Finance Hub Plugin Documentation

Portfolio X-Ray, accounts, cashflow, and savings connector backed by authenticated hub endpoints.

- **Kind:** `interface`
- **Platforms:** `android_phone`, `windows`, `web`
- **Facets:** `connector_interface`, `virtual_app`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable Finance Hub |
| `endpoint_url` | `url` | `""` | Endpoint URL |

## Secrets

- `api_token`: Encrypted api token stored in the platform vault.
