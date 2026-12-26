# Hermes AI Plugin Documentation

AI command center with chat threads, Agora council, hybrid RAG memory, news briefings, and smart queue control.

- **Kind:** `hybrid`
- **Platforms:** `android_tv`, `android_phone`, `windows`, `web`
- **Facets:** `virtual_app`, `home_shelves`, `connector_interface`, `search_provider`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable Hermes AI |
| `hub_url` | `url` | `""` | Hermes Hub URL |
| `enable_briefings` | `bool` | `True` | Enable Briefings |

## Secrets

- `api_token`: Encrypted api token stored in the platform vault.
