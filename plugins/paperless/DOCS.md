# Paperless-ngx Plugin Documentation

OCR document archive search, upload connector, and OS Share Sheet target for PDFs and images.

- **Kind:** `interface`
- **Platforms:** `android_phone`, `windows`, `web`
- **Facets:** `connector_interface`, `search_provider`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable Paperless-ngx |
| `server_url` | `url` | `""` | Server URL |

## Secrets

- `api_token`: Encrypted api token stored in the platform vault.
