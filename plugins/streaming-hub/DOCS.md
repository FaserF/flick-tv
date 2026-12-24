# Streaming Hub Plugin — Configuration Guide

Streaming Hub consolidates **Disney+**, **Prime Video**, and **Netflix** into one launcher view across Android TV, Android Phone, and Windows Desktop.

## Options

| Option | Default | Description |
|---|---|---|
| `enabled` | `true` | Enable or disable the Streaming Hub plugin and home shelves. |
| `enable_disney_plus` | `true` | Include Disney+ titles, Watch Next entries, and trending picks. |
| `enable_prime_video` | `true` | Include Prime Video titles, Watch Next entries, and trending picks. |
| `enable_netflix` | `true` | Include Netflix titles, Watch Next entries, and trending picks. |
| `region_code` | `"DE"` | ISO 3166-1 alpha-2 region code for watch-provider availability (e.g. `DE`, `US`, `GB`). |
| `use_seerr_proxy` | `true` | Query your configured Seerr or Media-Hub proxy first before falling back to direct TMDB requests. |
| `enable_tv_contract` | `true` | Read Android TV `watch_next_program` and `preview_program` rows when permitted. |

## Secrets

| Secret | Description |
|---|---|
| `tmdb_api_token` | Optional TMDB v3 Read Access Token used as fallback when no Seerr/Media-Hub proxy is available. |

## Deep-Link Launching

- **Android TV:** Targets `com.netflix.ninja`, `com.disney.disneyplus`, and `com.amazon.amazonvideo.livingroom`.
- **Android Phone:** Targets `com.netflix.mediaclient`, `com.disney.disneyplus`, and `com.amazon.avod.thirdpartyclient`.
- **Windows Desktop:** Opens HTTPS web/app URIs directly via the default browser handler.
