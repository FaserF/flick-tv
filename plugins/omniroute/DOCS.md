# OmniRoute Plugin Documentation

Configurable LLM routing gateway connector for summarization, fallback chat, and smart launcher suggestions.

- **Kind:** `interface`
- **Platforms:** `android_tv`, `android_phone`, `windows`, `web`
- **Facets:** `connector_interface`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable OmniRoute |
| `base_url` | `url` | `""` | Gateway Base URL |
| `default_model` | `str` | `auto/fast` | Default Model |

## Secrets

- `api_key`: Encrypted api key stored in the platform vault.
