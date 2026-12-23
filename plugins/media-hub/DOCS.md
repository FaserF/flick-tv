# Media Hub Plugin Documentation

Media Hub powers the **100% native** multi-provider Music Hub inside SmartHome Launcher without
launching external Spotify or YouTube Music applications.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `true` | Enables native Music Hub and Home shelves. |
| `server_url` | `url` | `""` | Base URL of your Media Hub backend. |
| `audio_quality_kbps` | `list(original\|320\|192\|128)` | `"320"` | Preferred audio bitrate preset. |
| `enable_spotify` | `bool` | `true` | Surfaces Spotify playlists, liked tracks, and search. |
| `enable_youtube_music` | `bool` | `true` | Surfaces YouTube Music search, mixes, and playlists. |
| `enable_soundcloud` | `bool` | `true` | Includes SoundCloud tracks and sets. |
| `enable_radio` | `bool` | `true` | Enables curated live radio stations. |
| `enable_lyrics` | `bool` | `true` | Fetches word-level, LRC, and plain lyrics. |
| `enable_sponsorblock` | `bool` | `true` | Skips intro/outro/sponsor segments on music videos. |

## Secrets

- `api_token`: Stored encrypted in the platform secret vault and scoped strictly to the configured
  `server_url` origin.
