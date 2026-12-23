# Seerr Plugin Documentation

Integrates movie and TV discovery, watchlists, and 1-click or advanced 4K / per-season requests
directly into SmartHome Launcher's **Cinema** hub.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `true` | Enables Seerr discovery and request actions. |
| `server_url` | `url` | `""` | Base URL of your Seerr instance. |
| `default_4k` | `bool` | `false` | Preselects 4K quality profiles on new requests. |
| `per_season_requests` | `bool` | `true` | Enables individual season selection for TV series. |
| `show_home_trending_shelf` | `bool` | `true` | Displays trending media on Launcher Home. |

## Secrets

- `api_key`: Seerr API key stored in the encrypted platform secret vault.
